package cn.certconsole.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.*;
import java.security.cert.X509Certificate;
import java.time.*;
import java.util.*;
import javax.net.ssl.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class TaskRunner {
  private final ObjectMapper mapper;
  private final AliDns dns;
  private final Platform api;
  private final Deployment deployment;

  /** Java 任务入口，校验和只读测试不触发签发或部署。 */
  public String execute(ObjectNode cfg, String action, String name) throws Exception {
    switch (action) {
      case "check":
        validate(cfg);
        return "";
      case "dnsSync":
        return mapper.writeValueAsString(dns.zones(cfg.path("clouds").path(name)));
      case "dnsWrite":
        return dns.test(cfg.path("clouds").path(name), name, cfg.path("targetZone").asText());
      case "probe":
        return probe(cfg.path("monitors").path(name).path("domain").asText());
      case "test":
        return deployment.test(cfg.path("servers").path(name));
      default:
        break;
    }
    ObjectNode state = api.read();
    String account =
        Set.of("poll", "list", "membership").contains(action)
            ? name
            : cfg.path("certs").path(name).path("account").asText();
    if (action.equals("membership")) {
      api.membership(cfg, state, account, true);
      return "已刷新会员等级 " + api.limits(state, account).path("tier").asText();
    }
    try {
      api.membership(cfg, state, account, false);
    } catch (Exception error) {
      log.warn("会员信息暂不可用 {}，采用保守预算", account);
    }
    return switch (action) {
      case "list" -> api.inventory(cfg, state, account);
      case "poll" -> poll(cfg, state, account);
      case "auto",
          "run",
          "issueDeploy",
          "resume",
          "resumeDeploy",
          "renew",
          "renewDeploy",
          "inspect",
          "deploy" ->
          process(cfg, state, name, action, null);
      default -> throw new TaskFailure("未知任务");
    };
  }

  /** 校验所有资源引用，避免 DNS 账号冲突和部署路径重叠。 */
  private void validate(ObjectNode cfg) {
    Set<String> zones = new HashSet<>(), domains = new HashSet<>(), targets = new HashSet<>();
    for (JsonNode cloud : cfg.path("clouds"))
      for (JsonNode zone : cloud.path("zones"))
        require(zones.add(zone.asText()), "DNS 区域重复 " + zone.asText());
    for (JsonNode server : cfg.path("servers")) {
      require(server.path("port").asInt() > 0 && server.path("port").asInt() <= 65535, "SSH 端口无效");
      require(
          server.path("fingerprint").asText().matches("SHA256:[A-Za-z0-9+/]{43}"),
          "需要 SHA256 主机指纹");
      require(Set.of("password", "key").contains(server.path("mode").asText()), "登录方式错误");
    }
    for (JsonNode job : cfg.path("certs")) {
      require(cfg.path("accounts").has(job.path("account").asText()), "账号不存在或仍被引用");
      for (var server : job.path("servers")) {
        require(cfg.path("servers").has(server.asText()), "服务器不存在或仍被引用");
        require(
            targets.add(server.asText() + ":" + job.path("deployPath").asText()), "同一服务器部署路径重复");
      }
      for (var d : job.path("domains")) {
        String plain = d.asText().replaceFirst("^\\*\\.", "");
        require(
            plain.length() <= 253
                && plain.contains(".")
                && Arrays.stream(plain.split("\\.", -1))
                    .allMatch(s -> s.matches("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")),
            "请填写小写 ASCII 域名");
        require(domains.add(d.asText()), "域名重复 " + d.asText());
        dns.zone(cfg, plain);
      }
    }
  }

  /** 公网地址校验后使用固定地址连接并检查主机名及系统信任链。 */
  private String probe(String domain) throws Exception {
    for (var ip : InetAddress.getAllByName(domain)) {
      if (ip.isAnyLocalAddress()
          || ip.isLoopbackAddress()
          || ip.isLinkLocalAddress()
          || ip.isSiteLocalAddress()
          || ip.isMulticastAddress()) continue;
      byte[] bytes = ip.getAddress();
      if (bytes.length == 16 && (bytes[0] & 224) != 32) continue;
      if (bytes.length == 4
          && ((bytes[0] & 255) >= 224
              || bytes[0] == 0
              || bytes[0] == 100 && (bytes[1] & 192) == 64)) continue;
      try (var raw = new Socket()) {
        raw.connect(new InetSocketAddress(ip, 443), 6000);
        raw.setSoTimeout(6000);
        try (var tls =
            (SSLSocket)
                ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(raw, domain, 443, true)) {
          var settings = tls.getSSLParameters();
          settings.setEndpointIdentificationAlgorithm("HTTPS");
          tls.setSSLParameters(settings);
          tls.startHandshake();
          return ((X509Certificate) tls.getSession().getPeerCertificates()[0])
              .getNotAfter()
              .toInstant()
              .toString();
        }
      } catch (java.io.IOException ignored) {
      }
    }
    throw new TaskFailure("无法读取可信的公网 HTTPS 证书");
  }

  /** 同账号共享实时列表，缺失或待验证订单读取详情，逐条标记失败以区分批次内的任务。 */
  private String poll(ObjectNode cfg, ObjectNode state, String account) throws Exception {
    Map<String, ObjectNode> due = new LinkedHashMap<>();
    for (var it = cfg.path("certs").fields(); it.hasNext(); ) {
      var pair = it.next();
      var job = pair.getValue();
      var entry = state.path("orders").path(pair.getKey());
      double next = entry.path("nextPoll").asDouble();
      if (account.equals(job.path("account").asText())
          && job.path("autoPoll").asBoolean()
          && entry.path("waiting").asBoolean()
          && !entry.path("uncertain").asBoolean()
          && next > 0
          && next <= Instant.now().getEpochSecond()) {
        due.put(pair.getKey(), (ObjectNode) entry);
        schedule((ObjectNode) entry, false);
      }
    }
    api.save(state);
    Map<String, JsonNode> cache = new HashMap<>();
    for (int i = 1; i < due.size(); i++) {
      var page =
          api.call(
              cfg, state, account, "Order/list", Map.of("page", "" + i, "sort", "false"), false);
      for (JsonNode item : page.path("list")) cache.put(item.path("id").asText(), item);
      if (i >= page.path("mpage").asInt(1)
          || due.values().stream().allMatch(e -> cache.containsKey(e.path("id").asText()))) break;
    }
    List<String> messages = new ArrayList<>();
    boolean failed = false;
    for (var pair : due.entrySet()) {
      try {
        var item = cache.get(pair.getValue().path("id").asText());
        if (item != null && item.path("status").asInt() == 2 && !submitted(pair.getValue()))
          item = null;
        messages.add(pair.getKey() + " " + process(cfg, state, pair.getKey(), "poll", item));
      } catch (Exception e) {
        failed = true;
        messages.add(
            pair.getKey()
                + " 失败 · "
                + (e instanceof TaskFailure ? e.getMessage() : e.getClass().getSimpleName()));
      }
    }
    String result = String.join("\n", messages);
    if (failed) throw new TaskFailure(result);
    return result;
  }

  /** 按执行来源推进一轮订单，手动检查只跟踪状态，一次部署授权仅适用于本次申请和已确认的目标。 */
  private String process(
      ObjectNode cfg, ObjectNode state, String name, String action, JsonNode shared)
      throws Exception {
    var job = cfg.path("certs").path(name);
    var entry = state.withObject("/orders").withObjectProperty(name);
    String account = job.path("account").asText();
    boolean renew = action.equals("renew") || action.equals("renewDeploy"),
        resume = action.equals("resume") || action.equals("resumeDeploy"),
        once = action.equals("issueDeploy") || action.equals("resumeDeploy"),
        auto = action.equals("auto"),
        inspect = action.equals("inspect"),
        deploy = action.equals("deploy");
    require(!entry.path("uncertain").asBoolean(), "上次下单结果未知，请先核对平台订单");
    if (auto && entry.path("waiting").asBoolean()) return "已有待处理订单，遵循轮询设置";
    var identity =
        mapper
            .createArrayNode()
            .add(account)
            .add((JsonNode) mapper.valueToTree(sorted(job.path("domains"))));
    require(!entry.has("identity") || entry.get("identity").equals(identity), "任务身份与已有订单不符");
    entry.set("identity", identity);
    if (!entry.has("id") && !job.path("order_id").asText().isBlank())
      entry.put("id", job.path("order_id").asText());
    if (renew || resume) require(entry.has("id"), "请先申请或绑定证书");
    if (once) {
      require(resume || job.path("order_id").asText("").isBlank(), "已有订单请使用继续验证或部署");
      entry.put("deployPending", true).put("target", target(cfg, job)).put("automatic", false);
    } else if (action.equals("run") || action.equals("resume")) {
      entry.remove(List.of("deployPending", "target"));
      entry.put("automatic", false);
      api.save(state);
    }
    if (!entry.has("id")) {
      require(once || auto || action.equals("run"), "请先申请或绑定证书");
      order(cfg, state, name, entry, auto, false);
    }
    String id = entry.path("id").asText();
    JsonNode info =
        shared == null
            ? api.call(cfg, state, account, "OrderDetail/info", Map.of("id", id), deploy)
            : shared;
    require(
        id.equals(info.path("id").asText())
            && sorted(job.path("domains")).equals(sorted(info.path("domains"))),
        "订单号或域名不匹配");
    int status = info.path("status").asInt(-1);
    require(Set.of(0, 2, 3, 4, 5, 6, 8).contains(status), "未知订单状态");
    boolean waiting = entry.path("waiting").asBoolean();
    boolean pending = entry.path("deployPending").asBoolean();
    if (status != 2 && status != 0) entry.remove("verifyUnknown");
    entry
        .put("status", status)
        .put("expires", info.path("time_end").asText())
        .put("checked", Instant.now().getEpochSecond());
    api.save(state);
    String message = "订单 " + id + " 状态 " + status;
    if (renew) {
      require(!waiting && (status == 6 || status == 8), "原订单仍在处理中，请先查看订单状态");
      require(info.path("can_renew").asBoolean(), "平台当前不允许重新申请，原订单保持不变");
    }
    if (status == 6 || status == 8) {
      boolean approved = pending && entry.path("target").asText().equals(target(cfg, job));
      dns.cleanup(cfg, state, entry);
      if (inspect
          && status == 6
          && waiting
          && job.path("autoPoll").asBoolean()
          && entry.path("nextPoll").asLong() > 0
          && (pending
              || (entry.path("automatic").asBoolean()
                  && job.path("enabled").asBoolean()
                  && job.path("autoDeploy").asBoolean()))) {
        entry.remove("challenge");
        entry.put("submitted", false);
        api.save(state);
        return message + "，已签发，保留下一轮自动部署计划";
      }
      entry.remove(List.of("deployPending", "target"));
      entry
          .put("waiting", false)
          .put("submitted", false)
          .put("started", 0)
          .put("nextPoll", 0)
          .remove("challenge");
      api.save(state);
      if (inspect) return message + (pending && status == 6 ? "，请手动部署" : "");
      if (pending && action.equals("poll") && !approved) throw new TaskFailure("部署配置已变更，请核对后手动部署");
      if (renew) {
        if (action.equals("renewDeploy"))
          entry.put("deployPending", true).put("target", target(cfg, job));
        order(cfg, state, name, entry, false, true);
        return "已重新申请，订单 " + entry.path("id").asText();
      }
      if (!waiting
          && auto
          && (status == 8
              || api.date(info.path("time_end").asText())
                  .isBefore(
                      Instant.now().plus(Duration.ofDays(job.path("renewDays").asInt(20)))))) {
        if (info.path("can_renew").asBoolean()) {
          order(cfg, state, name, entry, auto, true);
          return "已提交续签 " + entry.path("id").asText();
        }
      }
      require(status == 6, "订单已失效，请检查平台续签权限");
      if (deploy
          || once
          || (approved && action.equals("poll"))
          || ((auto || action.equals("poll") && entry.path("automatic").asBoolean())
              && job.path("enabled").asBoolean()
              && job.path("autoDeploy").asBoolean()))
        return deployment.deploy(cfg, state, name, entry, info);
      return message + " 已签发";
    }
    require(!deploy, "订单尚未完成，不能部署");
    if (inspect) return message;
    if (!action.equals("poll")) {
      entry.put("automatic", auto);
      schedule(entry, !waiting || entry.path("nextPoll").asLong() == 0);
      api.save(state);
    }
    if (status == 2 && !submitted(entry)) {
      if (info.path("verify_type").asInt(-1) != 0) {
        api.call(
            cfg, state, account, "OrderDetail/setVerfyType", Map.of("id", id, "type", "0"), true);
        return "已切换到手动验证";
      }
      if (!entry.has("challenge")) dns.publish(cfg, state, entry, info);
      if (!dns.propagated(entry.path("challenge"))) {
        log.info("TXT 尚未匹配 task={} order={}", name, id);
        return "本机及公共 DNS 尚未查到完整 TXT，未向平台提交验证。已保留记录，"
            + (job.path("autoPoll").asBoolean() && entry.path("nextPoll").asLong() > 0
                ? "等待下次自动检查"
                : "请手动继续任务");
      }
      api.available(state, account, true);
      log.info("准备提交 DNS 验证 task={} order={}", name, id);
      entry.put("submitted", Instant.now().getEpochSecond()).put("verifyUnknown", true);
      schedule(entry, true);
      api.save(state);
      try {
        api.call(
            cfg,
            state,
            account,
            "OrderDetail/verify",
            Map.of("id", id, "set", entry.path("challenge").path("selection").asText()),
            true);
      } catch (TaskFailure failure) {
        if (failure.getMessage().contains("请求被拒绝")) {
          entry.put("submitted", false).remove("verifyUnknown");
          api.save(state);
        }
        log.warn("DNS 验证请求未确认 task={} order={} uncertain={}", name, id, submitted(entry));
        throw failure;
      }
      entry.remove("verifyUnknown");
      api.save(state);
      log.info("平台已接受 DNS 验证 task={} order={}", name, id);
      return "已向来此加密提交 DNS 验证";
    }
    if (status == 2 && entry.path("verifyUnknown").asBoolean())
      return message + "，验证提交结果未知，请核对平台，暂不重复提交";
    return message + (entry.path("nextPoll").asLong() > 0 ? "，等待签发" : "，已暂停，请手动检查");
  }

  /** 固定一次授权的目标，避免等待 DNS 时配置变化导致误部署。只保存非凭据字段的摘要。 */
  private String target(ObjectNode cfg, JsonNode job) throws Exception {
    var data = mapper.createArrayNode();
    for (String key : List.of("servers", "deployPath", "reloadNginx", "reloadCommand"))
      data.add(job.path(key));
    for (var alias : job.path("servers")) {
      var server = cfg.path("servers").path(alias.asText());
      for (String key : List.of("host", "port", "user", "mode", "fingerprint"))
        data.add(server.path(key));
    }
    return HexFormat.of()
        .formatHex(
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(mapper.writeValueAsBytes(data)));
  }

  /** 创建或续签前记录不确定状态，断线后禁止重复下单。 */
  private void order(
      ObjectNode cfg,
      ObjectNode state,
      String name,
      ObjectNode entry,
      boolean automatic,
      boolean renew)
      throws Exception {
    var job = cfg.path("certs").path(name);
    String account = job.path("account").asText();
    api.available(state, account, false);
    entry.put("uncertain", true);
    api.save(state);
    Map<String, String> params = new HashMap<>();
    params.put("is_path", "false");
    if (renew) params.put("id", entry.path("id").asText());
    else {
      params.put("acme", "1");
      params.put("algorithm", "ECC");
      params.put("mark", name);
      params.put(
          "domain", String.join(",", mapper.convertValue(job.path("domains"), String[].class)));
    }
    JsonNode data;
    log.info("开始下单 task={} renew={}", name, renew);
    try {
      data =
          api.call(cfg, state, account, renew ? "OrderDetail/renew" : "Order/apply", params, true);
    } catch (TaskFailure error) {
      if (error.getMessage().contains("请求被拒绝")) {
        entry.put("uncertain", false);
        entry.remove(List.of("deployPending", "target"));
        api.save(state);
      }
      log.warn("下单失败 task={} uncertain={}", name, entry.path("uncertain").asBoolean());
      throw error;
    }
    require(!data.path("id").asText().isBlank(), "订单号为空");
    entry.remove(List.of("verifyUnknown", "checked"));
    entry
        .put("id", data.path("id").asText())
        .put("uncertain", false)
        .put("submitted", false)
        .put("automatic", automatic)
        .put("status", 0)
        .put("expires", "")
        .remove("challenge");
    schedule(entry, true);
    api.save(state);
    log.info("下单成功 task={} order={}", name, entry.path("id").asText());
  }

  /** 轮询使用固定时间点，24 小时后暂停。 */
  private void schedule(ObjectNode entry, boolean reset) {
    long now = Instant.now().getEpochSecond(), start = entry.path("started").asLong();
    if (reset || start == 0) start = now;
    long next = 0;
    for (int m : new int[] {1, 5, 15, 30, 60, 120, 240, 480, 720, 1440})
      if (start + m * 60 > now) {
        next = start + m * 60;
        break;
      }
    entry.put("waiting", true).put("started", start).put("nextPoll", next);
  }

  /** 兼容既有时间戳与空标记。 */
  private boolean submitted(JsonNode entry) {
    return entry.path("submitted").asDouble() > 0 || entry.path("submitted").asBoolean();
  }

  /** 域名排序后核验整组 SAN。 */
  private List<String> sorted(JsonNode domains) {
    return Arrays.stream(mapper.convertValue(domains, String[].class)).sorted().toList();
  }

  /** 限制外部返回的错误内容。 */
  private void require(boolean ok, String message) {
    if (!ok) throw new TaskFailure(message);
  }
}
