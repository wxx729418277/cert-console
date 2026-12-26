# 参与 Cert Console

可以在 GitHub 或 Gitee 提交 Issue 和合并请求。若同一问题已在另一平台讨论，请附原讨论链接，避免重复跟踪。敏感问题请先看[安全说明](SECURITY.md)。

## 报告问题

请提供操作系统、JDK、Node.js、MySQL 版本，操作步骤、预期结果和实际结果。说明发生在申请、TXT 写入、平台验证、下载、SCP 还是重载阶段，并注明自动查询与部署开关状态。用 `example.org`、虚构账号和订单替换业务数据。

## 代码入口

| 路径 | 说明 |
| --- | --- |
| [Java 后端](src/main/java/cn/certconsole/) | controller 处理请求，service 负责任务、外部接口与持久化，config 配置登录 |
| [数据库迁移](src/main/resources/db/migration/) | Flyway 脚本，已发布的迁移请勿直接改写 |
| [前端](web/src/) | React 页面、组件、数据模型及样式 |
| [后端测试](src/test/java/cn/certconsole/) | JUnit、Mockito 和测试用 H2 |

## 开发与验证

按[安装指南](docs/INSTALL.md)准备独立开发环境。在仓库根目录执行以下命令。

```bash
# 修改 Java 或 pom.xml 后先格式化
mvn -B -ntp -q spotless:apply
# 完整构建，包含前端类型检查、后端测试及格式检查
./build.sh
```

前端开发时，先启动本地后端，再在另一个终端运行以下命令。Vite 默认通过本机 18443 端口代理登录和 API。

```bash
cd web
pnpm install --frozen-lockfile
pnpm exec vite
```

提交前可独立运行前端检查。以下命令在 `web/` 执行，浏览器测试使用模拟接口。

```bash
pnpm build
pnpm exec playwright install chromium
node flow-smoke.mjs
```

如已有浏览器可执行文件，可设置 `TEST_BROWSER`。其他历史 smoke 脚本依赖特定测试服务，部分会向实际后端写入数据，请勿对生产环境运行。

## 提交前

- 每次变更聚焦一个问题，附简短说明和验证结果。界面变更请提供模拟数据截图。
- 新增外部接口的测试应使用模拟服务。请覆盖重试、超时、重复提交和部分失败等相关场景。
- 保留手动确认边界，区分仅查询与写入。不要为方便测试而跳过 SSH 主机指纹或证书校验。
- 使用 `git diff --cached --stat` 核对暂存清单，确认没有凭据、运行目录、私钥和真实订单数据。
