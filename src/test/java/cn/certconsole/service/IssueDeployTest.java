package cn.certconsole.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class IssueDeployTest {
  /** 模拟新域名从下单到验证完成，分别验证自动跟进、手动推进、仅检查和配置变更。 */
  @ParameterizedTest
  @ValueSource(strings = {"poll", "manual", "inspect", "changed", "cancel"})
  void newOrder(String mode) throws Exception {
    var mapper = new ObjectMapper();
    var cfg =
        (ObjectNode)
            mapper.readTree(
                """
    {"certs":{"job":{"domains":["test.example.org"],"account":"demo","order_id":"","servers":["web"],"deployPath":"/etc/test","autoPoll":true}},"servers":{"web":{"host":"first"}}}
    """);
    boolean manual = mode.equals("manual") || mode.equals("inspect");
    cfg.withObject("/certs/job").put("autoPoll", !manual);
    var state = mapper.createObjectNode();
    var api = mock(Platform.class);
    var dns = mock(AliDns.class);
    var deploy = mock(Deployment.class);
    var runner = new TaskRunner(mapper, dns, api, deploy);
    when(api.read()).thenReturn(state);
    var order = mapper.createObjectNode().put("id", "new");
    var pending = order.deepCopy().put("status", 2).put("verify_type", 0);
    pending.putArray("domains").add("test.example.org");
    var signed = pending.deepCopy().put("status", 6);
    var params =
        Map.of(
            "domain",
            "test.example.org",
            "algorithm",
            "ECC",
            "acme",
            "1",
            "mark",
            "job",
            "is_path",
            "false");
    when(api.call(cfg, state, "demo", "Order/apply", params, true)).thenReturn(order);
    when(api.call(cfg, state, "demo", "OrderDetail/info", Map.of("id", "new"), false))
        .thenReturn(pending, pending, signed);
    var entry = state.withObject("/orders/job");
    doAnswer(
            call -> {
              entry.putObject("challenge").put("selection", "12:dns-01");
              return null;
            })
        .when(dns)
        .publish(cfg, state, entry, pending);
    when(dns.propagated(any())).thenReturn(false, true);
    assertTrue(runner.execute(cfg, "issueDeploy", "job").contains("未向平台提交验证"));
    assertTrue(entry.path("deployPending").asBoolean());
    entry.put("nextPoll", 1);
    runner.execute(cfg, "poll", "demo");
    if (manual) runner.execute(cfg, "issueDeploy", "job");
    verify(api)
        .call(
            cfg,
            state,
            "demo",
            "OrderDetail/verify",
            Map.of("id", "new", "set", "12:dns-01"),
            true);
    verifyNoInteractions(deploy);
    entry.put("nextPoll", 1);
    if (mode.equals("changed")) {
      cfg.withObject("/servers/web").put("host", "another");
      assertThrows(TaskFailure.class, () -> runner.execute(cfg, "poll", "demo"));
    } else if (mode.equals("cancel")) runner.execute(cfg, "run", "job");
    else if (manual) runner.execute(cfg, mode.equals("inspect") ? "inspect" : "issueDeploy", "job");
    else runner.execute(cfg, "poll", "demo");
    verify(api).call(cfg, state, "demo", "Order/apply", params, true);
    verify(dns).cleanup(cfg, state, entry);
    assertFalse(entry.has("deployPending"));
    if (mode.equals("poll") || mode.equals("manual"))
      verify(deploy).deploy(cfg, state, "job", entry, signed);
    else verifyNoInteractions(deploy);
  }
}
