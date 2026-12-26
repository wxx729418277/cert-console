// 仅使用本地构建和模拟接口，不接触真实账号、DNS 或服务器。
import { chromium } from "playwright";
import assert from "node:assert/strict";
const browser = await chromium.launch({
  executablePath: process.env.TEST_BROWSER,
});
try {
  const page = await browser.newPage();
  page.setDefaultTimeout(4000);
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.message));
  const db = {
    running: "",
    version: 1,
    monitors: {},
    catalog: {
      demo: {
        orders: { old: { domains: ["shop.example.org"], state: "已签发" } },
      },
    },
    certs: {},
    history: [],
    accounts: { demo: {} },
    clouds: { dns: { zones: ["example.org"] } },
    servers: { web: {} },
    progress: {},
    limits: {},
  };
  const calls = [];
  await page.route("**/*", async (route) => {
    const req = route.request(),
      path = new URL(req.url()).pathname;
    if (path.startsWith("/api/")) {
      calls.push(path);
      const name = path.split("/").pop();
      if (path.startsWith("/api/certs/")) db.certs[name] = req.postDataJSON();
      if (path.includes("/issueDeploy/"))
        db.progress[name] = {
          id: "abc",
          status: 2,
          txtReady: true,
          waiting: true,
          deployPending: true,
          nextPoll: Date.now() / 1000 + 600,
        };
      if (path.includes("/inspect/"))
        db.progress[name] = {
          id: name === "trial" ? "abc" : "old",
          status: 6,
          completed: [],
        };
      if (path.includes("/deploy/")) db.progress[name].completed = ["web"];
      if (path.includes("/renewDeploy/"))
        db.progress[name] = {
          id: "new",
          status: 0,
          waiting: true,
          deployPending: true,
        };
      return route.fulfill({
        json: path === "/api/session" ? { authenticated: true } : db,
      });
    }
    if (path !== "/" && !path.startsWith("/assets/")) return route.abort();
    return route.fulfill({
      path: "dist" + (path === "/" ? "/index.html" : path),
    });
  });
  await page.goto("http://localhost/");
  const click = async (name) =>
    page.getByRole("button", { name, exact: true }).first().click();
  await click("签发与部署");
  await click("创建任务");
  await page.getByLabel("任务名称").fill("trial");
  await page.getByLabel("来此加密账号").selectOption("demo");
  await page.getByLabel("证书域名").fill("test.example.org");
  await click("下一步");
  await page.getByLabel("web").check();
  await click("下一步");
  await page.getByLabel(/自动跟进订单/).check();
  await click("保存并确认申请");
  await page.getByRole("alertdialog").waitFor();
  assert(!calls.some((v) => v.includes("/tasks/")));
  await click("确认申请并部署");
  await page.getByText("等待 TXT 生效", { exact: true }).waitFor();
  assert.equal(db.certs.trial.autoPoll, true);
  await click("手动检查");
  await click("确认手动检查");
  await click("部署");
  await click("确认部署");
  await page.getByText("已部署", { exact: true }).waitFor();
  await click("重新申请");
  await page.getByLabel("本次签发后部署到服务器").check();
  await click("确认重新申请并部署");
  await page.getByText("订单创建中").waitFor();
  await click("创建任务");
  await page.getByLabel("证书来源").selectOption("existing");
  await page.getByLabel("任务名称").fill("shop");
  await page.getByLabel("来此加密账号").selectOption("demo");
  await page.getByLabel("已有证书域名").selectOption("old");
  await click("下一步");
  await page.getByLabel("web", { exact: true }).check();
  await click("下一步");
  await click("保存并查看订单");
  await click("确认手动检查");
  await page.getByText("已签发 · 待部署", { exact: true }).waitFor();
  assert.equal(db.certs.shop.order_id, "old");
  assert(!calls.some((v) => v.includes("issueDeploy/shop")));
  await page.setViewportSize({ width: 390, height: 844 });
  assert(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  );
  assert.deepEqual(errors, []);
  console.log("任务创建、验证、部署、重新申请、绑定和移动端检查通过");
} finally {
  await browser.close();
}
