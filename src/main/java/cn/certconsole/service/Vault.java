package cn.certconsole.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
public class Vault {
  private final ObjectMapper mapper;
  private final SecretKeySpec key;
  private final JdbcTemplate jdbc;
  private final SecureRandom random = new SecureRandom();

  /** 主密钥由外部提供，执行器状态目录仅允许服务账号访问。 */
  public Vault(
      ObjectMapper mapper,
      JdbcTemplate jdbc,
      @Value("${CERT_MASTER_KEY}") String secret,
      @Value("${console.dir:data}") String dir)
      throws Exception {
    this.mapper = mapper;
    this.jdbc = jdbc;
    byte[] bytes = Base64.getDecoder().decode(secret);
    if (bytes.length != 32) throw new IllegalArgumentException("需要32字节主密钥");
    key = new SecretKeySpec(bytes, "AES");
    Path path = Files.createDirectories(Path.of(dir));
    Files.setPosixFilePermissions(
        path, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
  }

  /** 一致读取监控记录与加密配置，认证失败时拒绝覆盖。 */
  @Transactional(readOnly = true)
  public ObjectNode read() throws Exception {
    ObjectNode root = mapper.createObjectNode();
    for (String k : List.of("accounts", "clouds", "servers", "certs")) root.putObject(k);
    root.putArray("history");
    root.put("version", 0);
    var rows =
        jdbc.query("select encrypted from console_vault where id=1", (rs, i) -> rs.getBytes(1));
    if (!rows.isEmpty()) {
      byte[] data = rows.getFirst();
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, data, 0, 12));
      root.setAll((ObjectNode) mapper.readTree(cipher.doFinal(data, 12, data.length - 12)));
    }
    ObjectNode monitors = root.putObject("monitors");
    jdbc.query(
        "select * from certificate_monitor order by domain_name",
        (RowCallbackHandler)
            rs -> {
              ObjectNode row = monitors.putObject(rs.getString("monitor_id"));
              row.put("domain", rs.getString("domain_name"))
                  .put("expiry", rs.getString("expires_at"))
                  .put("days", rs.getString("warning_days"))
                  .put("online", rs.getBoolean("online_check"))
                  .put("failed", rs.getBoolean("check_failed"));
              if (rs.getString("checked_at") != null)
                row.put("checked", rs.getString("checked_at"));
              if (rs.getString("observed_expiry") != null)
                row.put("actual", rs.getString("observed_expiry"));
            });
    return root;
  }

  /** 单实例快照事务，监控和凭据任一写入失败均回滚。 */
  @Transactional(rollbackFor = Exception.class)
  public void write(ObjectNode root, ObjectNode previous) throws Exception {
    ObjectNode payload = root.deepCopy();
    JsonNode monitors = payload.remove("monitors");
    byte[] nonce = new byte[12];
    random.nextBytes(nonce);
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
    byte[] encrypted = cipher.doFinal(mapper.writeValueAsBytes(payload));
    byte[] data = Arrays.copyOf(nonce, 12 + encrypted.length);
    System.arraycopy(encrypted, 0, data, 12, encrypted.length);
    log.info("更新控制台 v{} 监控数 {}", root.path("version"), monitors.size());
    if (jdbc.update("update console_vault set encrypted=? where id=1", data) == 0)
      jdbc.update("insert into console_vault(id,encrypted) values(1,?)", data);
    JsonNode before = previous.path("monitors");
    for (var ids = before.fieldNames(); ids.hasNext(); ) {
      String id = ids.next();
      if (!monitors.has(id)) jdbc.update("delete from certificate_monitor where monitor_id=?", id);
    }
    for (var iter = monitors.fields(); iter.hasNext(); ) {
      var pair = iter.next();
      var row = pair.getValue();
      if (row.equals(before.path(pair.getKey()))) continue;
      if (before.has(pair.getKey())) {
        jdbc.update(
            "update certificate_monitor set domain_name=?,expires_at=?,warning_days=?,online_check=?,observed_expiry=?,checked_at=?,check_failed=? where monitor_id=?",
            row.path("domain").asText(),
            row.path("expiry").asText(),
            row.path("days").asInt(),
            row.path("online").asBoolean(),
            row.path("actual").asText(null),
            row.path("checked").asText(null),
            row.path("failed").asBoolean(),
            pair.getKey());
      } else
        jdbc.update(
            "insert into certificate_monitor(monitor_id,domain_name,expires_at,warning_days,online_check,observed_expiry,checked_at,check_failed) values(?,?,?,?,?,?,?,?)",
            pair.getKey(),
            row.path("domain").asText(),
            row.path("expiry").asText(),
            row.path("days").asInt(),
            row.path("online").asBoolean(),
            row.path("actual").asText(null),
            row.path("checked").asText(null),
            row.path("failed").asBoolean());
    }
    log.info("控制台写入完成 v{} 监控数 {}", root.path("version"), monitors.size());
  }
}
