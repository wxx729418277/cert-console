package cn.certconsole.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NativeTest {
  @TempDir Path dir;
  private final ObjectMapper mapper = new ObjectMapper();

  /** 各账号独立缓存，并在 24 小时后更新，VIP 到期后降级。 */
  @Test
  void quota() throws Exception {
    var p = spy(new Platform(mapper, dir.toString()));
    var cfg = mapper.createObjectNode();
    var state = p.read();
    JsonNode vip =
        mapper.createObjectNode().put("user_type", "VIP").put("vip_end", "2099-01-01 00:00:00");
    doReturn(vip).when(p).call(cfg, state, "test", "Account/info", Map.of(), true);
    p.membership(cfg, state, "test", false);
    p.membership(cfg, state, "test", false);
    verify(p, times(1)).call(cfg, state, "test", "Account/info", Map.of(), true);
    assertEquals(450, p.limits(state, "test").path("budget").asInt());
    assertEquals(90, p.limits(state, "other").path("budget").asInt());
    state
        .withObject("/members/test")
        .put("checked", Instant.now().minusSeconds(86401).getEpochSecond());
    p.membership(cfg, state, "test", false);
    verify(p, times(2)).call(cfg, state, "test", "Account/info", Map.of(), true);
    state.withObject("/members/test").put("end", "2020-01-01 00:00:00");
    assertEquals(100, p.limits(state, "test").path("cap").asInt());
  }

  /** 禁止拼接命令并验证关闭重载时不执行 Nginx 命令。 */
  @Test
  void commands() {
    var deploy = new Deployment(null);
    assertEquals("nginx -s reload", deploy.command("nginx -s reload"));
    assertEquals("sudo -n systemctl reload nginx", deploy.command("sudo systemctl reload nginx"));
    assertThrows(TaskFailure.class, () -> deploy.command("nginx -s reload; echo no"));
    assertThrows(TaskFailure.class, () -> deploy.command("systemctl reload sshd"));
    assertFalse(deploy.installScript("/a/b", "/a/b/c", "", "nginx -t").contains("nginx -t"));
  }

  /** 验证域名路由优先选最长后缀。 */
  @Test
  void zones() throws Exception {
    var dns = new AliDns(null, dir.toString());
    var cfg =
        mapper.readTree("{\"clouds\":{\"one\":{\"zones\":[\"example.org\",\"a.example.org\"]}}}");
    assertEquals("a.example.org", dns.zone(cfg, "b.a.example.org"));
    assertThrows(TaskFailure.class, () -> dns.zone(cfg, "badexample.org"));
  }

  /** 只读检测不下单，待处理订单不会重复提交验证。 */
  @Test
  void checkAndPoll() throws Exception {
    var cfg =
        (ObjectNode)
            mapper.readTree(
                "{\"certs\":{\"job\":{\"domains\":[\"example.org\"],\"account\":\"demo\",\"order_id\":\"oid\",\"autoPoll\":true}}}");
    var state = mapper.createObjectNode();
    var api = mock(Platform.class);
    when(api.read()).thenReturn(state);
    var data = mapper.readTree("{\"domains\":[\"example.org\"],\"id\":\"oid\",\"status\":2}");
    when(api.call(cfg, state, "demo", "OrderDetail/info", Map.of("id", "oid"), false))
        .thenReturn(data);
    var runner = new TaskRunner(mapper, mock(AliDns.class), api, mock(Deployment.class));
    runner.execute(cfg, "inspect", "job");
    var entry = state.withObject("/orders/job");
    assertFalse(entry.has("waiting"));
    entry.put("submitted", 1).put("waiting", true).put("nextPoll", 1);
    runner.execute(cfg, "poll", "demo");
    assertTrue(entry.path("nextPoll").asLong() > 1);
    verify(api, times(2)).call(cfg, state, "demo", "OrderDetail/info", Map.of("id", "oid"), false);
    verify(api, never()).call(any(), any(), any(), eq("OrderDetail/verify"), any(), anyBoolean());
  }
}
