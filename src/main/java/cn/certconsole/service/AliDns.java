package cn.certconsole.service;

import com.aliyun.alidns20150109.Client;
import com.aliyun.alidns20150109.models.*;
import com.aliyun.teaopenapi.models.Config;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.IDN;
import java.nio.file.*;
import java.util.*;
import javax.naming.directory.InitialDirContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class AliDns {
  private final Platform platform;
  private final Path dir;

  /** 使用与订单相同的私有目录保存临时测试标记。 */
  public AliDns(Platform platform, @Value("${console.dir:data}") String dir) {
    this.platform = platform;
    this.dir = Path.of(dir);
  }

  /** 仅查询账号区域和 TXT 读取权限，完整分页后返回。 */
  public Set<String> zones(JsonNode cloud) throws Exception {
    Client client = client(cloud);
    Set<String> zones = new TreeSet<>();
    for (long page = 1; ; page++) {
      var data =
          client.describeDomains(new DescribeDomainsRequest().setPageSize(100L).setPageNumber(page))
              .body;
      if (data.domains != null && data.domains.domain != null)
        for (var item : data.domains.domain) {
          String zone =
              IDN.toASCII(
                      item.punyCode == null || item.punyCode.isBlank()
                          ? item.domainName
                          : item.punyCode)
                  .toLowerCase(Locale.ROOT);
          zones.add(zone);
        }
      if (zones.size() == data.totalCount) break;
      if (page * 100 >= data.totalCount) throw new TaskFailure("DNS 清单不完整，请稍后重试");
    }
    for (String zone : zones) {
      records(client, zone, "_acme-challenge." + zone);
      if (zones.size() > 1) Thread.sleep(120);
    }
    return zones;
  }

  /** 仅在用户确认的区域测试，远程异常时保留回查标识。 */
  public String test(JsonNode cloud, String name, String zone) throws Exception {
    var client = client(cloud);
    String rr = "_cert-console-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    String value = UUID.randomUUID().toString(), fqdn = rr + "." + zone;
    Path marker = dir.resolve("dns-check-" + name + "-" + rr + ".json");
    var record = JsonNodeFactory.instance.objectNode().put("fqdn", fqdn).put("value", value);
    Files.writeString(marker, record.toString(), StandardOpenOption.CREATE_NEW);
    try {
      String id = add(client, zone, rr, value);
      record.put("id", id);
      Files.writeString(marker, record.toString());
      remove(client, id, fqdn, value);
    } catch (Exception e) {
      throw new TaskFailure("测试失败，请核查临时 TXT " + fqdn + "，记录 ID " + record.path("id").asText("未知"));
    }
    Files.deleteIfExists(marker);
    return zone + " · TXT 新增、回读和删除均成功";
  }

  /** 按最长完整后缀选择唯一的 DNS 区域。 */
  public String zone(JsonNode cfg, String domain) {
    String best = "";
    for (JsonNode cloud : cfg.path("clouds"))
      for (JsonNode item : cloud.path("zones")) {
        String zone = item.asText();
        if ((domain.equals(zone) || domain.endsWith("." + zone)) && zone.length() > best.length())
          best = zone;
      }
    if (best.isEmpty()) throw new TaskFailure("未绑定 DNS 区域 " + domain);
    return best;
  }

  /** 核对验证名称，合并同名 TXT，仅保存本次创建的记录 ID。 */
  public void publish(ObjectNode cfg, ObjectNode state, ObjectNode entry, JsonNode info)
      throws Exception {
    var challenge = JsonNodeFactory.instance.objectNode();
    var wanted = challenge.putObject("wanted");
    List<String> ids = new ArrayList<>();
    for (var item : info.path("verify_data")) {
      JsonNode check = item.path("check").path("dns-01");
      if (check.path("status").asText().equals("valid")) continue;
      String domain = item.path("domain").asText().replaceFirst("^\\*\\.", "");
      String fqdn = check.path("dns").asText().replaceFirst("\\.$", "").toLowerCase(Locale.ROOT);
      boolean allowed = false;
      for (var d : info.path("domains"))
        if (d.asText().replaceFirst("^\\*\\.", "").equals(domain)) allowed = true;
      if (!allowed
          || !fqdn.equals("_acme-challenge." + domain)
          || check.path("txt").asText().isBlank()
          || !item.path("id").asText().matches("[0-9]+")) throw new TaskFailure("DNS 验证数据与证书不匹配");
      wanted.withArrayProperty(fqdn).add(check.path("txt").asText());
      ids.add(item.path("id").asText() + ":dns-01");
    }
    if (ids.isEmpty()) throw new TaskFailure("没有待验证的 DNS 记录");
    for (var it = wanted.fields(); it.hasNext(); ) {
      var pair = it.next();
      String fqdn = pair.getKey(), zone = zone(cfg, fqdn.substring(16));
      String alias = null;
      for (var clouds = cfg.path("clouds").fields(); clouds.hasNext(); ) {
        var cloud = clouds.next();
        for (var z : cloud.getValue().path("zones"))
          if (z.asText().equals(zone)) alias = cloud.getKey();
      }
      Client client = client(cfg.path("clouds").path(alias));
      var existing = records(client, zone, fqdn);
      for (var value : pair.getValue())
        if (existing.add(value.asText())) {
          String id =
              add(
                  client,
                  zone,
                  fqdn.substring(0, fqdn.length() - zone.length() - 1),
                  value.asText());
          entry.withArray("records").addArray().add(alias).add(id).add(fqdn).add(value.asText());
          platform.save(state);
        }
    }
    challenge.put("selection", String.join(";", ids));
    entry.set("challenge", challenge);
    platform.save(state);
  }

  /** 本机解析未命中时用公共 DNS 复核。必须有同一解析器返回全部挑战值，查询只发送公开记录名。 */
  public boolean propagated(JsonNode challenge) {
    JsonNode wanted = challenge.path("wanted");
    if (!wanted.isObject() || wanted.isEmpty()) return false;
    for (JsonNode values : wanted) {
      if (!values.isArray() || values.isEmpty()) return false;
      for (var value : values) if (value.asText("").isBlank()) return false;
    }
    for (String resolver : List.of("system", "223.5.5.5", "119.29.29.29")) {
      if (matchesTxt(wanted, resolver)) {
        log.info("TXT 校验通过 resolver={} names={}", resolver, wanted.size());
        return true;
      }
    }
    return false;
  }

  /** 每个解析器独立查询，避免拼接不同缓存中的部分记录。超时或解析异常不代表验证已通过。 */
  boolean matchesTxt(JsonNode wanted, String resolver) {
    var env = new Hashtable<String, String>();
    if (!resolver.equals("system"))
      env.put(javax.naming.Context.PROVIDER_URL, "dns://" + resolver + "/");
    env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
    env.put("com.sun.jndi.dns.timeout.initial", "2500");
    env.put("com.sun.jndi.dns.timeout.retries", "2");
    try {
      var ctx = new InitialDirContext(env);
      try {
        for (var it = wanted.fields(); it.hasNext(); ) {
          var pair = it.next();
          var txt = ctx.getAttributes(pair.getKey() + ".", new String[] {"TXT"}).get("TXT");
          if (txt == null) return false;
          Set<String> values = new HashSet<>();
          for (int i = 0; i < txt.size(); i++) values.add(txt.get(i).toString().replace("\"", ""));
          for (var v : pair.getValue()) if (!values.contains(v.asText())) return false;
        }
        return true;
      } finally {
        ctx.close();
      }
    } catch (javax.naming.NamingException e) {
      log.debug("TXT 查询失败 resolver={} reason={}", resolver, e.getClass().getSimpleName());
      return false;
    }
  }

  /** 每条清理成功即保存进度，避免删除第三方同名 TXT。 */
  public void cleanup(JsonNode cfg, ObjectNode state, ObjectNode entry) throws Exception {
    ArrayNode rows = entry.withArray("records");
    while (!rows.isEmpty()) {
      var r = rows.get(0);
      remove(
          client(cfg.path("clouds").path(r.get(0).asText())),
          r.get(1).asText(),
          r.get(2).asText(),
          r.get(3).asText());
      rows.remove(0);
      platform.save(state);
    }
  }

  /** 固定阿里云服务端点并限制连接等待。 */
  private Client client(JsonNode c) throws Exception {
    return new Client(
        new Config()
            .setAccessKeyId(c.path("ak").asText())
            .setAccessKeySecret(c.path("sk").asText())
            .setEndpoint("alidns.aliyuncs.com")
            .setConnectTimeout(6000)
            .setReadTimeout(15000));
  }

  /** 精确读取指定域名已有 TXT。 */
  private Set<String> records(Client client, String zone, String fqdn) throws Exception {
    var data =
        client.describeSubDomainRecords(
                new DescribeSubDomainRecordsRequest()
                    .setDomainName(zone)
                    .setSubDomain(fqdn)
                    .setType("TXT")
                    .setPageSize(100L))
            .body;
    if (data.totalCount > 100) throw new TaskFailure("TXT 记录过多");
    Set<String> values = new HashSet<>();
    if (data.domainRecords != null && data.domainRecords.record != null)
      for (var r : data.domainRecords.record) values.add(r.value);
    return values;
  }

  /** 新增 DNS 记录，仅记录域名与结果标识。 */
  private String add(Client client, String zone, String rr, String value) throws Exception {
    log.info("准备新增 TXT {}.{}", rr, zone);
    String id =
        client.addDomainRecord(
                new AddDomainRecordRequest()
                    .setDomainName(zone)
                    .setRR(rr)
                    .setType("TXT")
                    .setValue(value))
            .body
            .recordId;
    if (id == null || id.isBlank()) throw new TaskFailure("添加 TXT 未返回记录号，请检查 " + rr + "." + zone);
    log.info("已新增 TXT {}.{} {}", rr, zone, id);
    return id;
  }

  /** 删除前重新确认记录号、类型、域名及内容。 */
  private void remove(Client client, String id, String fqdn, String value) throws Exception {
    var record =
        client.describeDomainRecordInfo(new DescribeDomainRecordInfoRequest().setRecordId(id)).body;
    if (!id.equals(record.recordId)
        || !"TXT".equals(record.type)
        || !fqdn.equals(record.RR + "." + record.domainName)
        || !value.equals(record.value)) throw new TaskFailure("TXT 已变化，保留记录 " + id);
    log.info("准备删除 TXT {} {}", fqdn, id);
    if (!id.equals(
        client.deleteDomainRecord(new DeleteDomainRecordRequest().setRecordId(id)).body.recordId))
      throw new TaskFailure("TXT 清理结果未知 " + id);
    log.info("已删除 TXT {} {}", fqdn, id);
  }
}
