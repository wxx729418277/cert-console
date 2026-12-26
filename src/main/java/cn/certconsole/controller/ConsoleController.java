package cn.certconsole.controller;

import cn.certconsole.service.ConsoleService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ConsoleController {
  private final ConsoleService service;

  /** 登录前后均使用当前会话的防伪令牌。 */
  @GetMapping("/session")
  public Map<String, Object> session(CsrfToken token, Principal principal) {
    return Map.of("csrf", token.getToken(), "authenticated", principal != null);
  }

  /** 查询配置和任务进度，不包含凭据。 */
  @GetMapping("/console")
  public ObjectNode view() throws Exception {
    return service.view();
  }

  /** 编辑配置时必须匹配当前版本。 */
  @PutMapping("/{kind}/{name}")
  public void save(
      @PathVariable String kind,
      @PathVariable String name,
      @RequestParam long version,
      @RequestBody ObjectNode input)
      throws Exception {
    service.change(kind, name, version, input);
  }

  /** 删除仅作用于本地配置。 */
  @DeleteMapping("/{kind}/{name}")
  public void delete(
      @PathVariable String kind, @PathVariable String name, @RequestParam long version)
      throws Exception {
    service.change(kind, name, version, null);
  }

  /** 提交监控开关和提前提醒天数，禁止通过此接口修改平台订单。 */
  @PutMapping("/watch/{source}/{id}")
  public void watch(
      @PathVariable String source,
      @PathVariable String id,
      @RequestParam long version,
      @RequestParam boolean enabled,
      @RequestParam int days)
      throws Exception {
    service.watch(source, id, version, enabled, days);
  }

  /** 仅在显式确认后对指定区域测试临时 TXT 的创建和清理。 */
  @PostMapping("/dns/{name}/verify")
  public void verifyDns(
      @PathVariable String name,
      @RequestParam String zone,
      @RequestParam long version,
      @RequestParam boolean confirmed) {
    service.verifyDns(name, zone, version, confirmed);
  }

  /** 启动指定任务，不阻塞 HTTP 连接。 */
  @PostMapping("/tasks/{action}/{name}")
  public void run(
      @PathVariable String action, @PathVariable String name, @RequestParam long version) {
    service.start(action, name, version);
  }

  /** 仅暴露业务校验错误。 */
  @ExceptionHandler(IllegalArgumentException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public Map<String, String> error(IllegalArgumentException e) {
    return Map.of("message", e.getMessage());
  }
}
