package cn.certconsole.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.xfer.InMemorySourceFile;
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo;
import org.bouncycastle.openssl.*;
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class Deployment {
  public static final String DEFAULT = "systemctl reload nginx";
  private final Platform platform;

  /** 限制为单条 Nginx 重载指令，不允许拼接 Shell 或输入其他服务名。 */
  public String command(String input) {
    String cmd = input.trim().replaceAll(" +", " ");
    if (!cmd.matches(
        "(sudo (-n )?)?(((/usr)?/bin/)?systemctl reload nginx(\\.service)?|(/usr/sbin/)?service nginx reload|((/[A-Za-z0-9_-][A-Za-z0-9_.-]*)+/)?nginx -s reload)"))
      throw new TaskFailure(
          "请填写 systemctl reload nginx、service nginx reload 或 nginx -s reload，可使用 Nginx 绝对路径");
    return cmd.replaceFirst("^sudo (?!-n )", "sudo -n ");
  }

  /** 仅验证主机密钥与 SSH 身份，不修改远端。 */
  public String test(JsonNode server) throws Exception {
    try (var ssh = connect(server)) {
      return "SSH 主机指纹和身份验证通过";
    }
  }

  /** 每台服务器独立保存结果，重复调用只推送变化或上次失败的目标。 */
  public String deploy(
      ObjectNode cfg, ObjectNode state, String name, ObjectNode entry, JsonNode info)
      throws Exception {
    var job = cfg.path("certs").path(name);
    String path = job.path("deployPath").asText();
    String cmd =
        job.path("reloadNginx").asBoolean()
            ? command(job.path("reloadCommand").asText(DEFAULT))
            : "";
    var deployed = entry.withObject("/deployed");
    Map<String, String> hosts = new LinkedHashMap<>();
    for (JsonNode host : job.path("servers")) {
      String version = version(cfg, entry, path, cmd, host.asText());
      if (!version.equals(deployed.path(host.asText()).asText())) hosts.put(host.asText(), version);
    }
    if (hosts.isEmpty()) return "所选目标已使用相同证书和部署配置";
    JsonNode bundle =
        platform.call(
            cfg,
            state,
            job.path("account").asText(),
            "OrderDetail/down",
            Map.of("id", entry.path("id").asText(), "type", "json", "day", "0"),
            true);
    String cert = bundle.path("cert").asText(), key = bundle.path("key").asText();
    verify(job, cert, key);
    List<String> failed = new ArrayList<>();
    for (var host : hosts.entrySet()) {
      log.info("准备 SCP 部署 {} {}", name, host.getKey());
      try (var ssh = connect(cfg.path("servers").path(host.getKey()))) {
        transfer(ssh, path, cmd, cert, key);
        deployed.put(host.getKey(), host.getValue());
        platform.save(state);
        log.info("部署完成 {} {} reload={}", name, host.getKey(), !cmd.isEmpty());
      } catch (Exception e) {
        log.warn("部署失败 {} {} {}", name, host.getKey(), e.getClass().getSimpleName());
        failed.add(
            host.getKey()
                + " "
                + (e instanceof TaskFailure ? e.getMessage() : "请检查 SSH、SCP、写入权限及目标目录"));
      }
    }
    if (!failed.isEmpty()) throw new TaskFailure(String.join("，", failed));
    return "部署完成 " + path + (cmd.isBlank() ? "，未重载" : "，已执行 " + cmd);
  }

  /** 只向页面公开与当前订单、路径、命令和主机均匹配的已部署目标名称。 */
  public List<String> completed(ObjectNode cfg, JsonNode job, JsonNode entry) {
    List<String> result = new ArrayList<>();
    if (entry.path("status").asInt() != 6) return result;
    String cmd =
        job.path("reloadNginx").asBoolean()
            ? command(job.path("reloadCommand").asText(DEFAULT))
            : "";
    for (var host : job.path("servers")) {
      String name = host.asText();
      if (version(cfg, entry, job.path("deployPath").asText(), cmd, name)
          .equals(entry.path("deployed").path(name).asText())) result.add(name);
    }
    return result;
  }

  /** 验证有效期、域名及密钥配对。解析与签名使用同一提供者，避免 JDK 拒绝 BC 的 ECDSA 密钥。 */
  void verify(JsonNode job, String cert, String key) throws Exception {
    var leaf =
        (X509Certificate)
            CertificateFactory.getInstance("X.509")
                .generateCertificate(
                    new ByteArrayInputStream(cert.getBytes(StandardCharsets.US_ASCII)));
    leaf.checkValidity();
    Set<String> expected = new HashSet<>(), actual = new HashSet<>();
    job.path("domains").forEach(d -> expected.add(d.asText().toLowerCase(Locale.ROOT)));
    for (var item : leaf.getSubjectAlternativeNames())
      if (item.get(0).equals(2)) actual.add(item.get(1).toString().toLowerCase(Locale.ROOT));
    if (!expected.equals(actual)) throw new TaskFailure("证书域名与任务不匹配");
    try (var parser = new PEMParser(new StringReader(key))) {
      Object pem = parser.readObject();
      var provider = new org.bouncycastle.jce.provider.BouncyCastleProvider();
      var converter = new JcaPEMKeyConverter().setProvider(provider);
      PrivateKey privateKey =
          converter.getPrivateKey(
              pem instanceof PEMKeyPair pair ? pair.getPrivateKeyInfo() : (PrivateKeyInfo) pem);
      Signature signature =
          Signature.getInstance(
              leaf.getPublicKey().getAlgorithm().equals("RSA")
                  ? "SHA256withRSA"
                  : "SHA256withECDSA",
              provider);
      byte[] challenge = new SecureRandom().generateSeed(32);
      signature.initSign(privateKey);
      signature.update(challenge);
      byte[] signed = signature.sign();
      signature.initVerify(leaf.getPublicKey());
      signature.update(challenge);
      if (!signature.verify(signed)) throw new TaskFailure("证书与私钥不匹配");
    }
  }

  /** 保持旧部署记录的版本格式，供任务展示及增量部署共用，不含 SSH 凭据。 */
  private String version(ObjectNode cfg, JsonNode entry, String path, String cmd, String host) {
    var server = (ObjectNode) cfg.path("servers").path(host).deepCopy();
    server.remove("credential");
    return List.of(
            entry.path("id").asText(), entry.path("expires").asText(), path, cmd, server.toString())
        .toString();
  }

  /** 使用固定 SHA256 主机指纹，凭据不进入进程参数。 */
  private SSHClient connect(JsonNode server) throws Exception {
    SSHClient ssh = new SSHClient();
    try {
      ssh.setConnectTimeout(10000);
      ssh.setTimeout(60000);
      ssh.addHostKeyVerifier(server.path("fingerprint").asText());
      ssh.connect(server.path("host").asText(), server.path("port").asInt());
      String user = server.path("user").asText(), secret = server.path("credential").asText();
      if (server.path("mode").asText().equals("key"))
        ssh.authPublickey(user, ssh.loadKeys(secret, null, null));
      else ssh.authPassword(user, secret);
      return ssh;
    } catch (Exception e) {
      ssh.close();
      throw new TaskFailure("SSH 连接失败，请核对地址、指纹及凭据");
    }
  }

  /** 在目标目录内暂存，文件替换或重载失败时用本次备份恢复原文件。 */
  private void transfer(SSHClient ssh, String path, String cmd, String cert, String key)
      throws Exception {
    if (!path.matches("(/[a-zA-Z0-9_-][a-zA-Z0-9_.-]*){2,}")) throw new TaskFailure("部署目录格式无效");
    String stage = path + "/.cert-" + UUID.randomUUID();
    exec(ssh, "umask 077; mkdir -p '" + path + "' && mkdir '" + stage + "'", "无法创建部署目录，请检查登录用户写权限");
    boolean switching = false;
    try {
      ssh.newSCPFileTransfer()
          .upload(new MemoryFile("fullchain.pem", cert), stage + "/fullchain.pem");
      ssh.newSCPFileTransfer().upload(new MemoryFile("privkey.pem", key), stage + "/privkey.pem");
      String test = "nginx -t";
      if (!cmd.isBlank()) {
        if (cmd.endsWith(" -s reload"))
          test = cmd.substring(0, cmd.length() - " -s reload".length()) + " -t";
        else if (cmd.startsWith("sudo -n ")) test = "sudo -n nginx -t";
      }
      String script = installScript(path, stage, cmd, test);
      switching = true;
      exec(ssh, script, "部署或重载失败，请核对证书路径和 Nginx 状态，备份目录 " + stage);
    } finally {
      if (!switching)
        exec(
            ssh,
            "rm -f '"
                + stage
                + "/fullchain.pem' '"
                + stage
                + "/privkey.pem'; rmdir '"
                + stage
                + "'",
            "暂存清理失败 " + stage);
    }
  }

  /** 固定路径参数经白名单限制，失败保留备份，关闭重载时不调用 Nginx。 */
  String installScript(String path, String stage, String cmd, String test) {
    return """
 set -eu
 umask 077
 cd '%s'
 tmp='%s'
 for f in fullchain.pem privkey.pem; do
   test -s "$tmp/$f"
   chmod 600 "$tmp/$f"
   test ! -L "$f"
   if test -e "$f"; then test -f "$f"; cp -p "$f" "$tmp/$f.old"; fi
 done
 restore() {
   trap - EXIT
   for f in fullchain.pem privkey.pem; do
     if test -f "$tmp/$f.old"; then cp -p "$tmp/$f.old" "$f"; else rm -f "$f"; fi
   done
 }
 trap restore EXIT
 mv -f "$tmp/fullchain.pem" fullchain.pem
 mv -f "$tmp/privkey.pem" privkey.pem
 %s
 trap - EXIT
 rm -f "$tmp/fullchain.pem.old" "$tmp/privkey.pem.old"
 rmdir "$tmp"
 """
        .formatted(path, stage, cmd.isEmpty() ? ":" : test + "\n" + cmd);
  }

  /** 远端命令必须在超时前正常退出，不回传远端敏感输出。 */
  private void exec(SSHClient ssh, String script, String failure) throws Exception {
    try (var session = ssh.startSession();
        var proc = session.exec(script)) {
      proc.join(60, TimeUnit.SECONDS);
      if (!Integer.valueOf(0).equals(proc.getExitStatus())) throw new TaskFailure(failure);
    }
  }

  private static final class MemoryFile extends InMemorySourceFile {
    private final String name;
    private final byte[] bytes;

    /** 文件名固定，内容不写本机磁盘。 */
    MemoryFile(String name, String value) {
      this.name = name;
      this.bytes = value.getBytes(StandardCharsets.US_ASCII);
    }

    /** 仅传递文件名。 */
    public String getName() {
      return name;
    }

    /** 按实际字节长度上传。 */
    public long getLength() {
      return bytes.length;
    }

    /** 独立输入流用于 SCP 发送。 */
    public InputStream getInputStream() {
      return new ByteArrayInputStream(bytes);
    }

    /** 暂存证书和私钥只允许文件所有者访问。 */
    public int getPermissions() {
      return 0600;
    }
  }
}
