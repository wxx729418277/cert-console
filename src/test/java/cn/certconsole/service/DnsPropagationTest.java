package cn.certconsole.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;

class DnsPropagationTest {
  /** 本地缓存未命中后使用公共解析器，确认完整记录后不再请求其他解析器。 */
  @Test
  void fallback() throws Exception {
    var dns = spy(new AliDns(null, "."));
    var challenge =
        new ObjectMapper()
            .readTree(
                """
      {"wanted":{"_acme-challenge.example.org":["first","second"]}}
      """);
    var wanted = challenge.path("wanted");
    doReturn(false).when(dns).matchesTxt(eq(wanted), anyString());
    doReturn(true).when(dns).matchesTxt(wanted, "223.5.5.5");
    assertTrue(dns.propagated(challenge));
    var calls = inOrder(dns);
    calls.verify(dns).matchesTxt(wanted, "system");
    calls.verify(dns).matchesTxt(wanted, "223.5.5.5");
    verify(dns, never()).matchesTxt(wanted, "119.29.29.29");
    doReturn(false).when(dns).matchesTxt(wanted, "223.5.5.5");
    assertFalse(dns.propagated(challenge));
    verify(dns).matchesTxt(wanted, "119.29.29.29");
    assertFalse(dns.propagated(new ObjectMapper().createObjectNode()));
  }
}
