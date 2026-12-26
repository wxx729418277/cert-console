package cn.certconsole.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class Platform {
  private final ObjectMapper mapper;
  private final Path file;
  private final ZoneId zone = ZoneId.of("Asia/Shanghai");
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

  /** 与现有订单文件兼容，串行执行器是唯一写入者。 */
  public Platform(ObjectMapper mapper, @Value("${console.dir:data}") String dir) {
    this.mapper = mapper;
    file = Path.of(dir, ".state.json");
  }

  /** 每次任务独立读取，未初始化时使用空状态。 */
  public ObjectNode read() throws Exception {
    return Files.exists(file)
        ? (ObjectNode) mapper.readTree(file.toFile())
        : mapper.createObjectNode();
  }

  /** 在外部调用前后原子保存订单和额度，避免半写文件。 */
  public void save(ObjectNode state) throws Exception {
    Path tmp = Files.createTempFile(file.getParent(), "orders", ".tmp");
    try {
      Files.write(tmp, mapper.writeValueAsBytes(state), StandardOpenOption.SYNC);
      Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }

  /** 解析平台北京时间和含偏移的日期。 */
  public Instant date(String text) {
    try {
      return LocalDateTime.parse(text.replace(' ', 'T')).atZone(zone).toInstant();
    } catch (Exception ignored) {
      try {
        return OffsetDateTime.parse(text).toInstant();
      } catch (Exception invalid) {
        return Instant.EPOCH;
      }
    }
  }

  /** 根据会员等级和有效期推算限额，缓存过期且无法刷新时回退普通预算。 */
  public ObjectNode limits(ObjectNode state, String account) {
    JsonNode data = state.path("members").path(account);
    long now = Instant.now().getEpochSecond();
    String tier = data.path("tier").asText("未查询");
    boolean stale = now >= data.path("checked").asLong() + 86400;
    if (!data.path("end").asText().isBlank()
        && date(data.path("end").asText()).getEpochSecond() <= now) tier = "普通";
    int cap =
        switch (tier) {
          case "VIP" -> 500;
          case "SVIP" -> 0;
          default -> 100;
        };
    int budget = stale ? 90 : cap * 9 / 10;
    int used =
        state.path("usage").path("day").asText().equals(LocalDate.now(zone).toString())
            ? state.path("usage").path("counts").path(account).asInt()
            : 0;
    return mapper
        .createObjectNode()
        .put("tier", tier)
        .put("checked", data.path("checked").asLong())
        .put("end", data.path("end").asText())
        .put("stale", stale)
        .put("cap", cap)
        .put("budget", budget)
        .put("query", budget == 0 ? 0 : budget * 5 / 6)
        .put("used", used);
  }

  /** 只缓存会员类型和有效期，不落盘平台返回的手机号、邮箱。 */
  public void membership(ObjectNode cfg, ObjectNode state, String account, boolean force)
      throws Exception {
    if (!force && !limits(state, account).path("stale").asBoolean()) return;
    JsonNode data = call(cfg, state, account, "Account/info", Map.of(), true);
    String type = data.path("user_type").asText().toUpperCase(Locale.ROOT);
    String tier = type.equals("SVIP") ? "SVIP" : type.equals("VIP") ? "VIP" : "普通";
    state
        .withObject("/members")
        .putObject(account)
        .put("tier", tier)
        .put("end", data.path(tier.equals("SVIP") ? "svip_end" : "vip_end").asText(""))
        .put("checked", Instant.now().getEpochSecond());
    save(state);
  }

  /** 分页读取全量清单，仅在所有页完整时返回。 */
  public String inventory(ObjectNode cfg, ObjectNode state, String account) throws Exception {
    ObjectNode orders = mapper.createObjectNode();
    for (int page = 1; ; page++) {
      JsonNode result =
          call(
              cfg, state, account, "Order/list", Map.of("page", "" + page, "sort", "false"), false);
      require(result.path("list").isArray(), "证书清单格式异常");
      for (JsonNode item : result.path("list")) {
        String id = item.path("id").asText();
        require(!id.isBlank() && item.path("domains").isArray(), "订单格式异常");
        Instant expiry = date(item.path("time_end").asText());
        orders
            .putObject(id)
            .put("expiry", expiry.equals(Instant.EPOCH) ? "" : expiry.toString())
            .put("status", item.path("status").asInt())
            .put("state", item.path("status_name").asText())
            .put("ca", item.path("acme").asText())
            .set("domains", item.path("domains"));
      }
      if (page >= result.path("mpage").asInt(1)) {
        require(result.path("all").asInt(orders.size()) == orders.size(), "分页期间清单有变化，请稍后重试");
        return orders.toString();
      }
    }
  }

  /** 在下单前预检，预算不足时不设置未知订单标志。 */
  public void available(ObjectNode state, String account, boolean reserved) {
    var limits = limits(state, account);
    int limit = limits.path(reserved ? "budget" : "query").asInt();
    require(
        limit == 0 || limits.path("used").asInt() < limit,
        reserved ? "今天的本地预算已用完" : "查询预算已用完，已为签发及部署保留额度");
  }

  /** 仅访问固定平台，按账号记录真实请求尝试并统一限速，不缓存订单状态。 */
  public JsonNode call(
      ObjectNode cfg,
      ObjectNode state,
      String account,
      String path,
      Map<String, String> params,
      boolean reserved)
      throws Exception {
    JsonNode credentials = cfg.path("accounts").path(account);
    String query =
        params.entrySet().stream()
            .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
            .collect(Collectors.joining("&"));
    var request =
        HttpRequest.newBuilder(
                URI.create(
                    "https://api.xwamp.com/api/user/"
                        + path
                        + (query.isBlank() ? "" : "?" + query)))
            .timeout(Duration.ofSeconds(30))
            .header(
                "Authorization",
                "Bearer "
                    + credentials.path("token").asText()
                    + ":"
                    + credentials.path("user").asText())
            .GET()
            .build();
    for (int attempt = 0; attempt < 2; attempt++) {
      long delay =
          (long) (state.path("last").asDouble() * 1000) + 1500 - System.currentTimeMillis();
      if (delay > 0) Thread.sleep(Math.min(delay, 1500));
      available(state, account, reserved);
      String day = LocalDate.now(zone).toString();
      ObjectNode usage = state.withObject("/usage");
      if (!day.equals(usage.path("day").asText())) usage.removeAll().put("day", day);
      var counts = usage.withObject("/counts");
      counts.put(account, counts.path(account).asInt() + 1);
      state.put("last", System.currentTimeMillis() / 1000.0);
      save(state);
      log.info("平台请求 {} {} 第{}次", account, path, counts.path(account));
      var response = http.send(request, HttpResponse.BodyHandlers.ofString());
      require(response.statusCode() == 200, path + " HTTP " + response.statusCode());
      var body = mapper.readTree(response.body());
      log.info("平台返回 {} {} 成功={}", account, path, body.path("isOk").asBoolean());
      if (body.path("isOk").asBoolean()) return body.path("data");
      String error = body.path("error").asText().toLowerCase(Locale.ROOT);
      require(
          attempt == 0 && (error.contains("rate limit") || error.contains("try again")),
          path + " 请求被拒绝，请检查订单、凭据和额度");
      Thread.sleep(5000);
    }
    throw new IllegalStateException();
  }

  /** 仅传播可安全展示的错误。 */
  private void require(boolean ok, String reason) {
    if (!ok) throw new TaskFailure(reason);
  }
}
