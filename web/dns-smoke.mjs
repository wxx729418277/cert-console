import { chromium } from "playwright";
import assert from "node:assert/strict";
const browser = await chromium.launch({
  executablePath: process.env.TEST_BROWSER,
  headless: true,
});
const p = await browser.newPage({ viewport: { width: 1360, height: 840 } });
p.setDefaultTimeout(7000);
const btn = (name) => p.getByRole("button", { name, exact: true });
try {
  await p.goto("http://127.0.0.1:18444");
  await p.getByLabel("管理员密码").fill(process.env.CERT_ADMIN_PASSWORD);
  await btn("登录").click();
  await btn("阿里云 DNS").click();
  await btn("添加账号").click();
  await p.getByLabel("配置名称").fill("testcloud");
  await p.getByLabel("AccessKey ID").fill("dummy");
  await p.getByLabel("AccessKey Secret").fill("bad");
  await btn("校验并保存").click();
  await p.getByText("凭据失效").waitFor();
  await p.getByLabel("AccessKey Secret").fill("dummy");
  await btn("校验并保存").click();
  await p.getByText("连接正常").waitFor();
  await p.getByText("2 个区域").waitFor();
  const help = p.getByRole("dialog", { name: "测试并同步说明" });
  await btn("测试并同步说明").hover();
  await help.getByText(/不会修改阿里云解析记录/).waitFor();
  await p.keyboard.press("Escape");
  await help.waitFor({ state: "hidden" });
  await btn("测试写入说明").focus();
  await p.getByText(/后缀和记录值均为随机字符串/).waitFor();
  await p.keyboard.press("Escape");
  await btn("测试写入").click();
  assert(await btn("确认测试写入").isDisabled());
  await p.getByLabel("测试区域").selectOption("example.org");
  await btn("确认测试写入").click();
  await p.getByText("通过 · example.org").waitFor();
  await btn("Nginx 服务器").click();
  await btn("添加服务器").click();
  await p.getByText(/ssh-keygen/).waitFor();
  const mobile = await browser.newPage({
    viewport: { width: 390, height: 844 },
    hasTouch: true,
    isMobile: true,
  });
  mobile.setDefaultTimeout(6000);
  await mobile.goto("http://127.0.0.1:18444");
  await mobile.getByLabel("管理员密码").fill(process.env.CERT_ADMIN_PASSWORD);
  await mobile.getByRole("button", { name: "登录" }).tap();
  await mobile.getByRole("button", { name: "阿里云 DNS" }).tap();
  await mobile.getByRole("button", { name: "测试写入说明" }).tap();
  const pop = mobile.getByRole("dialog", { name: "测试写入说明" });
  await pop.waitFor();
  const box = await pop.boundingBox();
  assert(box.x >= 0 && box.x + box.width <= 391);
  assert.equal(await mobile.getByRole("alertdialog").count(), 0);
  await mobile.touchscreen.tap(15, 35);
  await pop.waitFor({ state: "hidden" });
  console.log("DNS UI OK");
} finally {
  await browser.close();
}
