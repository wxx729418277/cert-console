package cn.certconsole.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class ConsoleService {
  private static final Map<String, List<String>> FIELDS =
      Map.of(
          "monitors",
          List.of("domain", "expiry", "days", "online"),
          "accounts",
          List.of("user", "token"),
          "clouds",
          List.of("ak", "sk"),
          "servers",
          List.of("host", "port", "user", "mode", "fingerprint", "credential"),
          "certs",
          List.of(
              "account",
              "domains",
              "servers",
              "order_id",
              "enabled",
              "autoDeploy",
              "renewDays",
              "autoPoll",
              "deployPath",
              "reloadNginx",
              "reloadCommand"));
  private static final List<String> SECRETS = List.of("token", "ak", "sk", "credential");
  private static final Map<String, String> ACTIONS =
      Map.ofEntries(
          Map.entry("membership", "accounts"),
          Map.entry("inspect", "certs"),
          Map.entry("dnsSync", "clouds"),
          Map.entry("probe", "monitors"),
          Map.entry("deploy", "certs"),
          Map.entry("issueDeploy", "certs"),
          Map.entry("run", "certs"),
          Map.entry("test", "servers"),
          Map.entry("list", "accounts"),
          Map.entry("renew", "certs"),
          Map.entry("renewDeploy", "certs"),
          Map.entry("resume", "certs"),
          Map.entry("resumeDeploy", "certs"));
  private final ObjectMapper mapper;
  private final TaskRunner runner;
  private final Platform platform;
  private final Deployment deployment;
  private final Vault vault;
  private ObjectNode db;
  private String running = "";

  private record Result(boolean ok, String message) {}

  /** 服务启动时恢复配置与上次执行历史。 */
  public ConsoleService(
      Vault vault, ObjectMapper mapper, TaskRunner runner, Platform platform, Deployment deployment)
      throws Exception {
    this.mapper = mapper;
    this.vault = vault;
    this.runner = runner;
    this.platform = platform;
    this.deployment = deployment;
    db = vault.read();
    db.path("certs")
        .fields()
        .forEachRemaining(
            e -> {
              ObjectNode row = (ObjectNode) e.getValue();
              if (!row.has("autoPoll")) row.put("autoPoll", false);
              if (!row.has("reloadNginx")) row.put("reloadNginx", false);
              if (!row.has("reloadCommand")) row.put("reloadCommand", Deployment.DEFAULT);
              if (!row.has("deployPath"))
                row.put("deployPath", "/etc/nginx/managed/" + e.getKey() + "/current");
            });
    for (String field : List.of("monitors", "catalog", "paused"))
      if (!db.has(field)) db.putObject(field);
  }

  /** 返回脱敏快照，仅公开订单进度，不返回 DNS 验证值。 */
  public synchronized ObjectNode view() throws Exception {
    ObjectNode copy = db.deepCopy();
    for (String group : FIELDS.keySet())
      for (JsonNode row : copy.path(group)) ((ObjectNode) row).remove(SECRETS);
    copy.put("running", running);
    ObjectNode progress = copy.putObject("progress");
    ObjectNode state = platform.read();
    JsonNode orders = state.path("orders");
    ObjectNode counts = copy.putObject("usage"), limits = copy.putObject("limits");
    copy.path("accounts")
        .fieldNames()
        .forEachRemaining(
            account -> {
              var limit = platform.limits(state, account);
              counts.put(account, limit.path("used").asInt());
              limits.set(account, limit);
            });
    copy.path("certs")
        .fieldNames()
        .forEachRemaining(
            name -> {
              JsonNode entry = orders.path(name);
              ObjectNode item = progress.putObject(name);
              item.put("txtReady", entry.has("challenge"));
              item.set(
                  "completed",
                  mapper.valueToTree(deployment.completed(db, db.path("certs").path(name), entry)));
              for (String key :
                  List.of(
                      "id",
                      "status",
                      "expires",
                      "uncertain",
                      "deployPending",
                      "automatic",
                      "waiting",
                      "checked",
                      "nextPoll",
                      "submitted",
                      "verifyUnknown",
                      "started")) if (entry.has(key)) item.set(key, entry.get(key));
            });
    return copy;
  }

  /** 按版本串行保存单项配置，完整校验关联关系后一次提交。 */
  public synchronized void change(String kind, String name, long version, ObjectNode input)
      throws Exception {
    require(running.isEmpty(), "任务运行中，请稍后修改");
    require(db.path("version").asLong() == version, "配置已更新，请刷新");
    require(
        FIELDS.containsKey(kind) && name.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,47}"),
        "名称需以字母或数字开头，最多48位");
    ObjectNode next = db.deepCopy();
    ObjectNode group = (ObjectNode) next.get(kind);
    JsonNode old = group.path(name);
    JsonNode orders = platform.read().path("orders");
    if (input == null) {
      require(group.has(name), "配置不存在");
      if (kind.equals("certs"))
        require(
            !orders.path(name).path("records").isArray()
                || orders.path(name).path("records").isEmpty(),
            "仍有待清理的 DNS 记录");
      group.remove(name);
      if (kind.equals("accounts")) next.withObject("/catalog").remove(name);
      if (kind.equals("monitors")) next.withObject("/paused").remove(name);
    } else {
      ObjectNode row = group.putObject(name);
      for (String field : FIELDS.get(kind)) {
        JsonNode v = input.path(field);
        if (field.equals("reloadCommand")) {
          if (v.isMissingNode() || !input.path("reloadNginx").asBoolean() && v.asText("").isBlank())
            v = TextNode.valueOf(old.path(field).asText(Deployment.DEFAULT));
          v = TextNode.valueOf(deployment.command(v.asText("")));
        }
        if (SECRETS.contains(field) && v.asText("").isEmpty()) v = old.path(field);
        if (Set.of("domains", "servers").contains(field)) {
          require(v.isArray() && !v.isEmpty(), "请填写 " + field);
          for (JsonNode element : v)
            require(element.isTextual() && !element.asText().isBlank(), "列表不能为空");
        } else if (Set.of("enabled", "autoDeploy", "online", "autoPoll", "reloadNginx")
            .contains(field)) {
          require(v.isBoolean(), "请选择是否自动执行");
        } else if (field.equals("order_id")) {
          require(v.asText("").matches("[a-zA-Z0-9_-]{0,128}"), "订单号格式错误");
          v = TextNode.valueOf(v.asText(""));
        } else require(v.isTextual() && !v.asText().isBlank(), "请填写 " + field);
        row.set(field, v);
      }
      if (kind.equals("monitors")) {
        String domain = row.path("domain").asText();
        require(
            domain.length() <= 253
                && domain.matches("(\\*\\.)?([a-z0-9][a-z0-9-]{0,62}\\.)+[a-z]{2,63}"),
            "请输入小写域名，不含协议或路径");
        require(!domain.startsWith("*") || !row.path("online").asBoolean(), "泛域名请填写具体站点后再开启在线检测");
        for (JsonNode other : group)
          require(other == row || !other.path("domain").equals(row.get("domain")), "域名已存在");
        try {
          Instant.parse(row.path("expiry").asText());
        } catch (Exception e) {
          throw new IllegalArgumentException("请填写到期时间");
        }
        require(row.path("days").asText().matches("[0-9]{1,3}"), "提前提醒范围为0至999天");
        if (row.path("domain").equals(old.path("domain")))
          for (String k : List.of("actual", "checked", "failed"))
            if (old.has(k)) row.set(k, old.get(k));
      }
      if (kind.equals("accounts")) {
        for (JsonNode other : group)
          require(
              other == row
                  || !row.path("user")
                      .asText()
                      .trim()
                      .equalsIgnoreCase(other.path("user").asText().trim()),
              "同一登录账号不能重复配置");
      }
      if (kind.equals("certs")) {
        require(
            row.path("deployPath").asText().matches("(/[a-zA-Z0-9_-][a-zA-Z0-9_.-]*){2,}")
                && row.path("deployPath").asText().length() <= 512,
            "请填写不含空格和相对路径的绝对部署目录");
        require(row.path("renewDays").asText().matches("[1-9][0-9]?"), "续签窗口为1至99天");
        require(!row.path("autoDeploy").asBoolean() || row.path("enabled").asBoolean(), "请先开启自动签发");
      }
      if (kind.equals("certs") && orders.has(name)) {
        require(!old.isMissingNode(), "此名称已有历史订单，请使用新的任务名称");
        JsonNode identity = orders.path(name).path("identity");
        require(
            identity.path(0).equals(row.get("account"))
                && identity
                    .path(1)
                    .equals(
                        mapper.valueToTree(
                            Arrays.stream(mapper.convertValue(row.get("domains"), String[].class))
                                .sorted()
                                .toList())),
            "已绑定订单，变更账号或域名请使用新名称");
        require(
            old.isMissingNode() || old.path("order_id").equals(row.get("order_id")),
            "已绑定订单，初始订单号不可修改");
      }
      if (kind.equals("accounts") && !old.isMissingNode())
        require(row.get("user").equals(old.get("user")), "请为不同账号创建新名称");
      if (kind.equals("servers")
          && !old.isMissingNode()
          && (!row.get("fingerprint").equals(old.get("fingerprint"))
              || !row.get("mode").equals(old.get("mode"))))
        require(!input.path("credential").asText("").isBlank(), "更换指纹或登录方式时请重新填写凭据");
    }
    if (kind.equals("clouds") && input != null) {
      log.info("开始只读校验 DNS 账号 {}", name);
      Result checked = updateZones(next, name, invoke(next, "dnsSync", name));
      log.info("DNS 账号校验完成 {} ok={}", name, checked.ok());
      require(checked.ok(), checked.message());
    } else if (!kind.equals("monitors")) {
      Result check = invoke(next, "check", "");
      require(check.ok(), check.message());
    }
    if (kind.equals("accounts")
        && (input == null || !old.path("token").equals(group.path(name).path("token")))) {
      var state = platform.read();
      if (state.has("members")) {
        state.withObject("/members").remove(name);
        platform.save(state);
      }
    }
    next.put("version", version + 1);
    log.info("保存配置 {} {} v{}", kind, name, version);
    vault.write(next, db);
    db = next;
    log.info("配置已保存 {} {} v{}", kind, name, version + 1);
    if (kind.equals("accounts") && input != null && !input.path("token").asText("").isBlank())
      launch("list", List.of(name));
  }

  /** 设置单张证书监控，云端按账号与订单号隔离，不影响续签和部署。 */
  public synchronized void watch(String source, String id, long version, boolean enabled, int days)
      throws Exception {
    require(running.isEmpty(), "任务运行中，请稍后重试");
    require(version == db.path("version").asLong(), "配置已更新，请刷新");
    require(days >= 0 && days <= 999, "提前提醒范围为0至999天");
    ObjectNode next = db.deepCopy();
    if (source.equals("local")) {
      require(next.path("monitors").has(id), "监控记录不存在");
      ((ObjectNode) next.path("monitors").path(id)).put("days", String.valueOf(days));
      if (enabled) next.withObject("/paused").remove(id);
      else next.withObject("/paused").put(id, true);
    } else {
      require(source.startsWith("cloud-"), "未知来源");
      JsonNode order = next.path("catalog").path(source.substring(6)).path("orders").path(id);
      require(order.isObject(), "订单不存在，请重新同步");
      ((ObjectNode) order).put("enabled", enabled).put("days", days);
    }
    next.put("version", version + 1);
    log.info("更新监控 {} {} enabled={}", source, id, enabled);
    vault.write(next, db);
    db = next;
    log.info("监控已更新 {} {} enabled={}", source, id, enabled);
  }

  /** 仅复用当前账号半小时内的成功清单。签发、手动检查和定时轮询不读取此缓存。 */
  private boolean freshCatalog(String name) {
    JsonNode catalog = db.path("catalog").path(name);
    if (catalog.has("error") || !catalog.has("synced")) return false;
    return Instant.parse(catalog.path("synced").asText()).isAfter(Instant.now().minusSeconds(1800));
  }

  /** 仅刷新开启监控且缓存过期的账号。 */
  @Scheduled(cron = "0 30 6 * * *", zone = "Asia/Shanghai")
  public synchronized void refreshWatched() {
    List<String> names = new ArrayList<>();
    db.path("catalog")
        .fields()
        .forEachRemaining(
            e -> {
              for (JsonNode order : e.getValue().path("orders"))
                if (order.path("enabled").asBoolean() && !freshCatalog(e.getKey())) {
                  names.add(e.getKey());
                  break;
                }
            });
    if (!names.isEmpty() && running.isEmpty()) launch("list", names);
  }

  /** 手动任务只针对明确选择的资源，避免与定时任务并发。 */
  public synchronized void start(String action, String name, long version) {
    require(version == db.path("version").asLong(), "配置已更新，请刷新");
    if (action.equals("options")) {
      require(db.path("accounts").has(name), "账号不存在");
      if (freshCatalog(name) || running.equals("list / " + name)) return;
      launch("list", List.of(name));
      return;
    }
    if (action.equals("probe"))
      require(!db.path("monitors").path(name).path("domain").asText().startsWith("*"), "请选择具体站点");
    require(ACTIONS.containsKey(action) && db.path(ACTIONS.get(action)).has(name), "操作或资源不存在");
    launch(action, List.of(name));
  }

  /** 写入测试只允许用户明确确认的单个已绑定区域，普通任务入口不接受该操作。 */
  public synchronized void verifyDns(String name, String zone, long version, boolean confirmed) {
    require(confirmed, "请确认临时 TXT 写入和删除");
    require(db.path("version").asLong() == version, "配置已更新，请刷新");
    JsonNode cloud = db.path("clouds").path(name);
    require(cloud.has("synced") && !cloud.has("error"), "请先完成只读连接测试");
    require(
        cloud.path("zones").isArray()
            && mapper.convertValue(cloud.path("zones"), List.class).contains(zone),
        "区域不属于所选账号");
    launch("dnsWrite", List.of(name), zone);
  }

  /** 每小时检查本地缓存，成功查询后 24 小时内不重复请求会员信息。 */
  @Scheduled(initialDelay = 30000, fixedDelay = 3600000)
  public synchronized void refreshMembership() throws Exception {
    if (!running.isEmpty()) return;
    var state = platform.read();
    List<String> due = new ArrayList<>();
    db.path("accounts")
        .fieldNames()
        .forEachRemaining(
            name -> {
              if (platform.limits(state, name).path("stale").asBoolean()) due.add(name);
            });
    if (!due.isEmpty()) launch("membership", due);
  }

  /** 每日仅执行明确开启自动管理的证书。 */
  @Scheduled(cron = "0 10 5 * * *", zone = "Asia/Shanghai")
  public synchronized void daily() {
    List<String> names = new ArrayList<>();
    db.path("certs")
        .fields()
        .forEachRemaining(
            e -> {
              if (e.getValue().path("enabled").asBoolean()) names.add(e.getKey());
            });
    if (!names.isEmpty() && running.isEmpty()) launch("auto", names);
  }

  /** 独立检测公开站点，只记录观测值，不覆盖手填日期。 */
  @Scheduled(cron = "0 0 7,19 * * *", zone = "Asia/Shanghai")
  public synchronized void checkSites() {
    List<String> names = new ArrayList<>();
    db.path("monitors")
        .fields()
        .forEachRemaining(
            e -> {
              if (!db.path("paused").has(e.getKey()) && e.getValue().path("online").asBoolean())
                names.add(e.getKey());
            });
    if (!names.isEmpty() && running.isEmpty()) launch("probe", names);
  }

  /** 每半分钟仅扫描本地计划，按账号合并到期订单，不在等待期访问平台。 */
  @Scheduled(fixedDelay = 30000, initialDelay = 15000)
  public synchronized void pollDue() throws Exception {
    if (!running.isEmpty()) return;
    JsonNode entries = platform.read().path("orders");
    long now = Instant.now().getEpochSecond();
    Set<String> accounts = new LinkedHashSet<>();
    db.path("certs")
        .fields()
        .forEachRemaining(
            e -> {
              JsonNode job = e.getValue(), state = entries.path(e.getKey());
              double due = state.path("nextPoll").asDouble();
              if (job.path("autoPoll").asBoolean()
                  && state.path("waiting").asBoolean()
                  && !state.path("uncertain").asBoolean()
                  && due > 0
                  && due <= now) accounts.add(job.path("account").asText());
            });
    if (!accounts.isEmpty()) launch("poll", List.copyOf(accounts));
  }

  /** 校验域名归属和已有任务后才替换区域，失败时沿用上次成功的绑定。 */
  private Result updateZones(ObjectNode next, String name, Result result) throws Exception {
    if (!result.ok()) return result;
    JsonNode zones;
    try {
      zones = mapper.readTree(result.message());
    } catch (Exception e) {
      return new Result(false, "DNS 清单不完整，请重试");
    }
    if (zones == null || !zones.isArray()) return new Result(false, "DNS 清单格式错误");
    ObjectNode row = (ObjectNode) next.path("clouds").path(name);
    JsonNode previous = row.replace("zones", zones);
    Result validated = invoke(next, "check", "");
    if (!validated.ok()) {
      row.set("zones", previous);
      return validated;
    }
    row.put("synced", Instant.now().toString());
    row.remove("error");
    return new Result(true, "连接正常，已同步 " + zones.size() + " 个区域并检查 TXT 查询权限");
  }

  /** 仅完整列表替换旧清单，失败时保留最近一次成功数据和用户开关。 */
  private Result sync(ObjectNode next, String name, Result result) {
    ObjectNode account = next.withObject("/catalog").withObjectProperty(name);
    account.put("attempt", Instant.now().toString());
    if (result.ok()) {
      try {
        ObjectNode orders = (ObjectNode) mapper.readTree(result.message());
        var previous = account.path("orders");
        for (var it = orders.fields(); it.hasNext(); ) {
          var item = it.next();
          var old = previous.path(item.getKey());
          ((ObjectNode) item.getValue())
              .put("enabled", old.path("enabled").asBoolean(false))
              .put("days", old.path("days").asInt(30));
        }
        account.set("orders", orders);
        account.put("synced", Instant.now().toString()).remove("error");
        next.put("version", next.path("version").asLong() + 1);
        return new Result(true, "同步完成，共 " + orders.size() + " 张证书");
      } catch (Exception invalid) {
        result = new Result(false, "证书清单格式异常或超过大小限制，已保留旧记录");
      }
    }
    account.put("error", result.message());
    return result;
  }

  /** 普通任务无需提供写入区域。 */
  private void launch(String action, List<String> names) {
    launch(action, names, null);
  }

  /** 同批任务共享配置快照，临时 TXT 测试只传入确认过的目标。 */
  private void launch(String action, List<String> names, String zone) {
    require(running.isEmpty(), "已有任务执行中");
    running = action + " / " + names.getFirst();
    ObjectNode snapshot = db.deepCopy();
    if (zone != null) snapshot.put("targetZone", zone);
    Thread.startVirtualThread(
        () -> {
          try {
            for (String name : names) {
              synchronized (this) {
                running = action + " / " + name;
              }
              log.info("任务开始 {} {}", action, name);
              Result result;
              try {
                result = invoke(snapshot, action, name);
                if (action.equals("dnsSync")) result = updateZones(snapshot, name, result);
              } catch (Exception e) {
                result = new Result(false, "执行器异常 " + e.getClass().getSimpleName());
              }
              log.info("任务结束 {} {} ok={}", action, name, result.ok());
              synchronized (this) {
                ObjectNode next = db.deepCopy();
                if (action.equals("dnsSync")) {
                  ObjectNode cloud = (ObjectNode) next.path("clouds").path(name);
                  if (result.ok()) {
                    cloud.setAll((ObjectNode) snapshot.path("clouds").path(name));
                    cloud.remove("error");
                    next.put("version", next.path("version").asLong() + 1);
                  } else cloud.put("error", result.message());
                }
                if (action.equals("dnsWrite")) {
                  ObjectNode cloud = (ObjectNode) next.path("clouds").path(name);
                  cloud
                      .put("writeZone", zone)
                      .put("writeTime", Instant.now().toString())
                      .put("writeOk", result.ok())
                      .put("writeMessage", result.message());
                }
                if (action.equals("list")) result = sync(next, name, result);
                if (action.equals("probe")) {
                  ObjectNode row = (ObjectNode) next.path("monitors").path(name);
                  row.put("checked", Instant.now().toString()).put("failed", !result.ok());
                  if (result.ok()) row.put("actual", Instant.parse(result.message()).toString());
                }
                ArrayNode history = (ArrayNode) next.get("history");
                ObjectNode record =
                    mapper
                        .createObjectNode()
                        .put("time", Instant.now().toString())
                        .put("action", action)
                        .put("name", name)
                        .put("ok", result.ok())
                        .put("message", result.message());
                history.insert(0, record);
                if (history.size() > 150) history.remove(150);
                vault.write(next, db);
                db = next;
              }
            }
          } catch (Exception e) {
            log.error("任务历史保存失败 {}", e.getClass().getSimpleName());
          } finally {
            synchronized (this) {
              running = "";
            }
          }
        });
  }

  /** 所有任务都在 Java 进程内执行，凭据和远端原始错误不进入历史。 */
  private Result invoke(ObjectNode config, String action, String name) {
    try {
      return new Result(true, runner.execute(config, action, name));
    } catch (TaskFailure error) {
      return new Result(false, error.getMessage());
    } catch (com.aliyun.tea.TeaException e) {
      String code = String.valueOf(e.getCode()).toLowerCase(Locale.ROOT);
      return new Result(
          false,
          code.contains("forbidden") || code.contains("denied")
              ? "权限不足，请核对 RAM 授权"
              : code.contains("signature") || code.contains("accesskey")
                  ? "凭据失效，请核对 AK/SK"
                  : "阿里云接口请求失败");
    } catch (Exception e) {
      return new Result(false, "执行失败 " + e.getClass().getSimpleName());
    }
  }

  /** 配置错误只返回可公开的校验提示。 */
  private void require(boolean ok, String reason) {
    if (!ok) throw new IllegalArgumentException(reason);
  }
}
