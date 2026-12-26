package cn.certconsole;

import static org.junit.jupiter.api.Assertions.*;

import cn.certconsole.service.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(
    properties = {
      "CERT_MASTER_KEY=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
      "CERT_ADMIN_PASSWORD=test-only-password-123",
      "spring.datasource.username=sa",
      "spring.datasource.password=test-only",
      "spring.datasource.url=jdbc:h2:mem:tests;MODE=MySQL",
      "console.dir=target/testdata"
    })
class ConsoleTest {
  @org.springframework.test.context.bean.override.mockito.MockitoBean TaskRunner runner;
  @Autowired ConsoleService console;
  @Autowired Vault vault;
  @Autowired ObjectMapper json;
  @Autowired JdbcTemplate jdbc;

  /** 验证监控独立保存、版本冲突防护、凭据脱敏及事务回滚。 */
  @Test
  void monitorAndSecrets() throws Exception {
    org.mockito.Mockito.when(
            runner.execute(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(
            call -> {
              JsonNode cfg = call.getArgument(0);
              String action = call.getArgument(1);
              if (action.equals("list")) {
                if (cfg.at("/accounts/team/token").asText().equals("bad"))
                  throw new IllegalStateException();
                return "{\"abc\":{\"domains\":[\"example.com\"]}}";
              }
              if (action.equals("dnsSync")) {
                if (cfg.at("/clouds/ali/sk").asText().equals("bad"))
                  throw new IllegalStateException();
                return "[\"example.org\",\"test.example.org\"]";
              }
              return "";
            });
    var row =
        json.createObjectNode()
            .put("domain", "example.com")
            .put("expiry", "2027-01-01T00:00:00Z")
            .put("days", "10")
            .put("online", false);
    console.change("monitors", "sample", 0, row);
    assertEquals(row.get("expiry"), vault.read().at("/monitors/sample/expiry"));
    assertThrows(
        IllegalArgumentException.class, () -> console.change("monitors", "sample", 0, null));
    assertThrows(IllegalArgumentException.class, () -> console.change("monitors", "dup", 1, row));
    console.change(
        "accounts",
        "team",
        1,
        json.createObjectNode().put("user", "example").put("token", "private-token"));
    waitForSync();
    assertFalse(console.view().at("/catalog/team/orders/abc/enabled").asBoolean(true));
    console.start("options", "team", 3);
    assertTrue(console.view().path("running").asText().isEmpty());
    console.watch("cloud-team", "abc", 3, true, 12);
    console.start("list", "team", 4);
    waitForSync();
    assertTrue(vault.read().at("/catalog/team/orders/abc/enabled").asBoolean());
    assertEquals(12, vault.read().at("/catalog/team/orders/abc/days").asInt());
    assertFalse(console.view().toString().contains("private-token"));
    assertEquals("private-token", vault.read().at("/accounts/team/token").asText());
    var copy = vault.read();
    copy.put("version", 5);
    copy.withObject("/monitors").set("other", row);
    assertThrows(
        org.springframework.dao.DataIntegrityViolationException.class,
        () -> vault.write(copy, console.view()));
    assertEquals(5, vault.read().path("version").asInt());
    assertEquals(1, jdbc.queryForObject("select count(*) from certificate_monitor", Integer.class));
    console.watch("local", "sample", 5, false, 10);
    assertTrue(vault.read().at("/paused/sample").asBoolean());
    console.change("monitors", "sample", 6, null);
    console.change(
        "accounts", "team", 7, json.createObjectNode().put("user", "example").put("token", "bad"));
    waitForSync();
    assertTrue(console.view().at("/catalog/team/orders/abc/enabled").asBoolean());
    assertTrue(console.view().at("/catalog/team/error").isTextual());
    assertTrue(vault.read().path("monitors").isEmpty());
    var cloud = json.createObjectNode().put("ak", "mock-ak").put("sk", "mock-sk");
    long version = console.view().path("version").asLong();
    console.change("clouds", "ali", version, cloud);
    assertEquals(2, console.view().at("/clouds/ali/zones").size());
    assertFalse(console.view().toString().contains("mock-sk"));
    assertThrows(
        IllegalArgumentException.class,
        () -> console.change("clouds", "ali", version + 1, cloud.put("sk", "bad")));
    assertEquals("mock-sk", vault.read().at("/clouds/ali/sk").asText());
    assertThrows(
        IllegalArgumentException.class, () -> console.start("dnsWrite", "ali", version + 1));
    assertThrows(
        IllegalArgumentException.class,
        () -> console.verifyDns("ali", "example.org", version + 1, false));
    assertThrows(
        IllegalArgumentException.class,
        () -> console.verifyDns("ali", "outside.org", version + 1, true));
    console.start("dnsSync", "ali", version + 1);
    waitForSync();
    console.verifyDns("ali", "example.org", version + 2, true);
    waitForSync();
    assertTrue(console.view().at("/clouds/ali/writeOk").asBoolean());
  }

  /** 等待模拟执行器完成，超时则测试失败。 */
  private void waitForSync() throws Exception {
    for (int i = 0; i < 100; i++) {
      if (console.view().path("running").asText().isEmpty()) return;
      Thread.sleep(50);
    }
    fail("同步超时");
  }
}
