package cn.certconsole.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TaskFlowTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final Platform api = mock(Platform.class);
  private final Deployment deployment = mock(Deployment.class);
  private final TaskRunner runner = new TaskRunner(mapper, mock(AliDns.class), api, deployment);
  private final ObjectNode state = mapper.createObjectNode();
  private final ObjectNode cfg = mapper.createObjectNode();
  private final ObjectNode entry = state.withObject("/orders/demo");
  private final ObjectNode info =
      mapper.createObjectNode().put("id", "old").put("status", 6).put("can_renew", true);

  /** 使用已绑定订单，所有外部操作均替换为模拟服务。 */
  TaskFlowTest() throws Exception {
    cfg.withObject("/certs/demo")
        .put("account", "account")
        .put("autoPoll", true)
        .put("order_id", "old")
        .putArray("domains")
        .add("example.org");
    info.putArray("domains").add("example.org");
    when(api.read()).thenReturn(state);
    when(api.call(cfg, state, "account", "OrderDetail/info", Map.of("id", "old"), false))
        .thenReturn(info);
  }

  /** 手动重新申请先检查实时许可，申请后仅保留这次明确选择的部署方式。 */
  @ParameterizedTest
  @ValueSource(strings = {"renew", "renewDeploy"})
  void renew(String action) throws Exception {
    info.put("can_renew", false);
    assertThrows(TaskFailure.class, () -> runner.execute(cfg, action, "demo"));
    verify(api, never()).call(any(), any(), any(), eq("OrderDetail/renew"), any(), anyBoolean());
    info.put("can_renew", true);
    when(api.call(
            cfg,
            state,
            "account",
            "OrderDetail/renew",
            Map.of("id", "old", "is_path", "false"),
            true))
        .thenReturn(mapper.createObjectNode().put("id", "new"));
    runner.execute(cfg, action, "demo");
    assertEquals("new", entry.path("id").asText());
    assertEquals(action.equals("renewDeploy"), entry.path("deployPending").asBoolean());
    assertTrue(entry.path("waiting").asBoolean());
    verifyNoInteractions(deployment);
  }

  /** 手动检查已签发的订单不提前部署，仍保留用户确认的下轮自动部署。 */
  @Test
  void inspectKeepsPlan() throws Exception {
    info.put("status", 3);
    runner.execute(cfg, "resumeDeploy", "demo");
    info.put("status", 6);
    runner.execute(cfg, "inspect", "demo");
    verifyNoInteractions(deployment);
    assertTrue(entry.path("deployPending").asBoolean());
    entry.put("nextPoll", 1);
    runner.execute(cfg, "poll", "account");
    verify(deployment).deploy(cfg, state, "demo", entry, info);
    assertFalse(entry.path("waiting").asBoolean());
  }

  /** 继续验证不会误触发重新申请，即使原证书已经过期。 */
  @Test
  void resumeOnly() {
    info.put("status", 8);
    assertThrows(TaskFailure.class, () -> runner.execute(cfg, "resume", "demo"));
    verifyNoInteractions(deployment);
    assertFalse(entry.path("uncertain").asBoolean());
  }

  /** 目标配置或订单更新后不再显示旧部署结果。 */
  @Test
  void completed() {
    var job = cfg.withObject("/certs/demo").put("deployPath", "/a/b");
    job.putArray("servers").add("web");
    cfg.withObject("/servers/web").put("credential", "dummy");
    entry
        .put("id", "old")
        .put("expires", "end")
        .put("status", 6)
        .putObject("deployed")
        .put("web", "[old, end, /a/b, , {}]");
    var d = new Deployment(api);
    assertEquals(List.of("web"), d.completed(cfg, job, entry));
    job.put("deployPath", "/a/new");
    assertTrue(d.completed(cfg, job, entry).isEmpty());
  }
}
