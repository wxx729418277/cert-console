# 本地运行与开发调试

[返回首页](../README.md) · [初始化 MySQL](INSTALL.md) · [Linux 常驻部署](DEPLOY.md) · [Docker](DOCKER.md)

本页命令适用于 macOS、Linux 或带 Linux 文件系统的 WSL 2。Java 代码会设置 POSIX 目录权限，Windows 用户建议用 Docker Desktop 或在 WSL 的 Linux 目录内开发。WSL 中的 127.0.0.1 是否能连接宿主机 MySQL 需按实际网络验证。

先按[安装指南](INSTALL.md)准备独立的 MySQL 数据库及根目录 `.env`。除前端开发外，各节是不同的启动选择，任选一种即可。**不要用两个后端同时管理相同数据库、订单或状态目录。** 调试时建议使用空白开发库，避免触发生产定时任务。

## 方式一 · 源码构建，一条命令启动

在含 `pom.xml` 的根目录运行。首次安装和修改源码后需要构建，平时只运行第二条。

```bash
./build.sh
./start.sh
```

访问 [管理后台](http://127.0.0.1:18443/)。脚本会将带前端资源的 JAR 按摘要复制到 `.runtime/`，然后用 Java 启动。前台按 Ctrl+C 停止。要临时换端口，停服后执行 `./start.sh --server.port=19443`。

如果提示找不到 JAR，请检查构建是否成功。只改 React 时也要重新打包才能从 18443 端口看到新页面。

## 方式二 · Maven 运行 Spring Boot

直接调试 Java 时可跳过前端构建，配合下方 Vite 使用。希望在 18443 上直接查看完整管理台时，先生成静态资源。

```bash
(cd web && pnpm install --frozen-lockfile && pnpm build)
mvn -B -ntp spring-boot:run
```

自定义端口示例为 `mvn -B -ntp spring-boot:run -Dspring-boot.run.arguments=--server.port=19443`。停止用 Ctrl+C，修改 Java 后重新运行。

## 方式三 · IntelliJ IDEA 断点调试

1. 打开项目根目录，以 Maven 项目导入 `pom.xml`。项目 SDK 与 Maven 运行环境选择 JDK 21。
2. 新建 Application 或 Spring Boot 运行配置，主类选 `cn.certconsole.Application`，工作目录选包含 `.env` 的项目根目录。
3. 启动 MySQL。Spring Boot 会从工作目录加载 `.env`，无需把密码写入可共享的运行配置。
4. 如需后端直接提供页面，先执行 `./build.sh`，并确保 IDEA 使用 Maven 处理资源。若只运行后端，可用下一节的 Vite 访问前端。
5. 点击 Run 或 Debug。检查下方会话接口，停止时使用 IDEA 的 Stop。换端口可在 Program arguments 填写 `--server.port=19443`。

若后端接口正常但首页 404，检查 `web/dist/index.html` 和 `target/classes/static/index.html`，或者使用 Vite。断点可能让定时任务延迟，真实签发期间不要暂停服务。

## 方式四 · React 与后端分开开发

保持一个后端在 127.0.0.1:18443 运行。另开终端，在项目根目录执行以下命令。

```bash
cd web
pnpm install --frozen-lockfile
pnpm exec vite --host 127.0.0.1 --port 5173 --strictPort
```

访问 [Vite 开发页面](http://127.0.0.1:5173/)。[/api、/login、/logout 的代理配置](../web/vite.config.js)均指向本机 18443。若后端换了端口，三个代理地址都要同步修改并重启 Vite。直接访问 18443 看到的是打包版本。

```bash
curl -fsS http://127.0.0.1:5173/api/session
```

前端终端按 Ctrl+C 只停止 Vite，后端仍会运行。发布前在仓库根目录重新执行 `./build.sh`。

## 方式五 · 直接运行 JAR

已有可信构建产物时，只需要 Java 21 运行环境、数据库和配置，不需要 Maven、Node.js 或 pnpm。将以下文件放入单独运行目录，JAR 可由构建机生成。复制前确认目录属于服务用户且不会覆盖已有配置。

```text
cert-console/
├── console.jar    从 target/cert-console-1.0.0.jar 复制并改名
├── .env           运行环境的数据库连接、原主密钥和管理员密码
└── data/          首次启动自动创建，迁移时要恢复原目录
```

```bash
# 进入上述运行目录
umask 077
chmod 600 .env
java -jar console.jar
```

前台按 Ctrl+C 停止。也可在源码根目录直接运行 `java -jar target/cert-console-1.0.0.jar`。请勿使用 `.jar.original`。定制路径示例为 `java -jar console.jar --console.dir=/srv/cert-console/data --server.port=19443`，需保证目录可写且由运行用户所有。已有实例先迁移原状态。

## 启动后怎么验收

各方式的后端验证相同。端口有调整时替换示例中的 18443。

```bash
curl -fsS -o /dev/null -w 'HTTP %{http_code}\\n' http://127.0.0.1:18443/
curl -fsS http://127.0.0.1:18443/api/session
```

完整构建的首页应返回 200。新会话应返回含 `authenticated: false` 和 `csrf` 字段的 JSON。请勿分享完整响应。浏览器输入 `CERT_ADMIN_PASSWORD` 后确认能查看证书监控页。只做后端调试时检查会话接口即可。
