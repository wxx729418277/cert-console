import { chromium } from "playwright";
import assert from "node:assert/strict";
const browser = await chromium.launch({
  executablePath: process.env.TEST_BROWSER,
  headless: true,
});
const p = await browser.newPage({ viewport: { width: 1440, height: 900 } });
p.setDefaultTimeout(5000);
const btn = (name) => p.getByRole("button", { name, exact: true });
const click = (name) => btn(name).click();
const fill = (name, val) => p.getByLabel(name, { exact: true }).fill(val);
const snapshot = () =>
  p.evaluate(() => fetch("/api/console").then((r) => r.json()));
try {
  await p.goto("http://127.0.0.1:18444");
  await fill("管理员密码", process.env.CERT_ADMIN_PASSWORD);
  await click("登录");
  await click("来此加密");
  await click("添加账号");
  await fill("配置名称", "demo");
  await fill("注册邮箱或手机号", "demo@example.org");
  await fill("API Token", "fake");
  await click("保存配置");
  await p
    .getByText(/test.example.com,/)
    .first()
    .waitFor();
  await click("Nginx 服务器");
  await click("添加服务器");
  await fill("配置名称", "web1");
  await fill("主机地址", "example.org");
  await fill("SSH 用户", "deploy");
  await p
    .locator('input[placeholder="SHA256:…"]')
    .fill("SHA256:" + "a".repeat(43));
  await fill("登录密码", "fake");
  await click("保存配置");
  await p.getByText("deploy@example.org:22").waitFor();
  await click("签发与部署");
  await click("创建任务");
  await fill("配置名称", "shop");
  await p.getByLabel("来此加密账号").selectOption("demo");
  await p.getByLabel("已有证书域名").selectOption("abc");
  await click("手动输入");
  await fill("证书域名", "abc.example.com");
  await click("从账号选择");
  await p.getByLabel("已有证书域名").selectOption("abc");
  await p.getByLabel("web1").check();
  await p.getByPlaceholder("/etc/nginx/ssl/shop").fill("/etc/nginx/ssl/demo");
  assert.equal(await p.getByPlaceholder("systemctl reload nginx").count(), 0);
  await p.getByLabel(/部署后检查/).check();
  await p.getByPlaceholder("systemctl reload nginx").fill("nginx -s reload");
  await p.getByLabel(/自动轮询待处理/).check();
  await click("保存配置");
  await p.getByText("/etc/nginx/ssl/demo").waitFor();
  const d = await snapshot();
  assert.equal(d.history.filter((x) => x.action === "list").length, 1);
  assert.equal(d.certs.shop.reloadCommand, "nginx -s reload");
  assert.equal(d.certs.shop.order_id, "abc");
  assert.equal(d.certs.shop.domains.length, 2);
  assert(d.certs.shop.reloadNginx && d.certs.shop.autoPoll);
  await p.getByRole("switch").click();
  await p.waitForFunction(
    () =>
      document.querySelector("[role=switch]")?.getAttribute("aria-checked") ===
      "false",
  );
  await click("手动检查");
  await p.getByText(/查询一次平台订单状态/).waitFor();
  await click("取消");
  await click("部署");
  await p.getByText(/\/etc\/nginx\/ssl\/demo，检查配置并重载/).waitFor();
  await click("取消");
  console.log("poll UI OK");
} catch (e) {
  console.error((await p.locator("body").innerText()).slice(-530));
  throw e;
} finally {
  await browser.close();
}
