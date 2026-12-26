# Cert Console · 证书管理台

在一个自托管的 Web 后台里管理多组来此加密账号、阿里云 DNS 区域和 Nginx 服务器。你可以只跟踪证书到期时间，也可以让一张证书从申请、DNS 验证到多机部署自动完成。

**Java 21 · Spring Boot 3 · React 19 · TypeScript · MySQL 8** · [MIT License](LICENSE)

[安装配置](docs/INSTALL.md) · [开发运行](docs/RUN.md) · [Linux 部署](docs/DEPLOY.md) · [Docker](docs/DOCKER.md) · [第一次申请与部署](docs/GUIDE.md) · [运维与排错](docs/OPERATIONS.md) · [参与开发](CONTRIBUTING.md)

![签发与部署页面展示验证中、待部署和已部署三种任务](docs/images/tasks.png)

> 截图均使用模拟数据。项目通过第三方平台[来此加密](https://letsencrypt.osfipin.com/)的 API 申请和下载 Let's Encrypt 证书，平台能够接触证书私钥。项目独立维护，未直接实现 ACME 客户端。

## 你想完成什么？

| 目标 | 从哪里开始 | 需要准备 |
| --- | --- | --- |
| 只看哪些证书快过期 | 证书监控 → 添加域名 | 域名、到期时间、提前提醒天数 |
| 管理已有证书 | 来此加密 → 添加账号 | 登录标识与 API Token |
| 首次申请并部署 | 签发与部署 → 创建任务 → 申请新证书 | 平台账号、阿里云 DNS 权限、SSH 目标 |
| 部署已有证书 | 创建任务 → 从账号选择已有证书 → 查询订单 | 绑定完整域名组，确认部署目录 |
| 更换即将过期的证书 | 原任务 → 重新申请，或设置每日自动续签 | 平台允许重申，确认签发后是否部署 |

**监控、自动查询、定时续签和部署分别控制。** 开启到期提醒不会自动下单。只想跑一次完整流程时，开启自动跟进，在确认框中勾选本次签发后部署即可。

## 选择运行方式

拿到独立运行包的用户可以直接看[运行包说明](deploy/RUNTIME.md)。解压后初始化配置，使用 `java -jar console.jar` 启动，无需编译源码。

| 使用场景 | 推荐方式 | 需要准备 |
| --- | --- | --- |
| 新服务器，数据库一起安装 | [Docker Compose](docs/DOCKER.md) | Docker、Compose、Bash、OpenSSL |
| 已有 MySQL，只容器化应用 | [Docker 单容器](docs/DOCKER.md) | Docker、容器可访问的 MySQL |
| 本机体验完整后台 | [源码构建和启动](docs/INSTALL.md) | Java 21、Maven、Node.js、pnpm、MySQL |
| 开发、断点调试 | [Maven / IntelliJ IDEA / Vite](docs/RUN.md) | 开发环境及独立测试库 |
| 服务器只安装 Java 运行环境 | [独立 JAR](docs/RUN.md) | Java 21、外部构建的 JAR 和 MySQL |
| 长期运行和开机启动 | [Linux systemd](docs/DEPLOY.md) | 构建好的 JAR、Java 21、MySQL 和 systemd |
| 临时后台运行 | [nohup](docs/DEPLOY.md) | 已完成配置的脚本或 JAR |
| 从另一台电脑访问 | [SSH 隧道 / Nginx HTTPS 反向代理](docs/DEPLOY.md) | 一个已启动的管理台 |

### 快速启动 A · Docker Compose

在空白环境从源码目录执行，无需另装 JDK、Node.js 或 MySQL。首次构建需要联网。

```bash
cd deploy
./init-compose.sh      # 仅首次安装，保留生成的 .env
docker compose up -d --build
docker compose ps
```

打开 [本机管理台](http://127.0.0.1:18443/)，登录密码见 `deploy/.env` 的 `CC_ADMIN_PASSWORD`。数据库和订单状态分别写入两个命名卷。已有实例请先看[迁移和备份](docs/DOCKER.md)，不要重新初始化。

### 快速启动 B · 源码与已有 MySQL

适用于 macOS 或 Linux。准备 JDK 21、Maven、Node.js 22、pnpm 10、OpenSSL、shasum 和启用 TLS 的本机 MySQL 8。以下命令在仓库根目录执行。

1. 创建数据库，按[安装指南](docs/INSTALL.md)创建专用数据库用户。
2. 首次安装时从模板生成配置，填入应用用户的数据库密码。
3. 构建并启动，浏览器访问 [http://127.0.0.1:18443/](http://127.0.0.1:18443/)，输入本机 `.env` 中的 `CERT_ADMIN_PASSWORD`。

```bash
mysql -u root -p < create-database.sql

# 仅首次安装执行。已有 .env 时请跳过，不要重新生成主密钥。
./init-env.sh
# 此时按安装指南创建数据库用户，并编辑 .env 填写 CERT_DB_PASSWORD

./build.sh
./start.sh
```

前端已打包进 Spring Boot，日常使用只需启动 MySQL 和 Java 服务。默认只监听本机，采用单管理员、单实例模式。远端 Nginx 服务器只需可用的 SSH、SCP 和常规 Unix 命令。

## 从监控到上线

### 1. 选择要关注的域名

手动录入证书，或保存平台 Token 同步证书清单。每张证书可单独设置提醒阈值和监控开关。普通域名还可以读取公网 443 端口实际提供的证书。提醒显示在管理台内，暂不发送邮件或消息。

![证书监控页面可按账号筛选、查看剩余天数并调整提醒阈值](docs/images/monitor.png)

### 2. 创建一张证书的任务

在向导中输入域名，检查系统匹配的阿里云账号和区域，选择目标服务器、目录及重载方式。最后决定仅保存配置，还是继续确认本次申请。

![新申请向导匹配普通域名和泛域名对应的 DNS 区域](docs/images/create.png)

### 3. 跟进验证与部署

- **验证域名**　系统按需写入 TXT，检查解析生效后提交平台验证。可以自动跟进，也可以手动推进。
- **安装证书**　签发后校验证书有效期、域名和私钥，通过 SCP 上传到各目标。部署失败可在原任务重试。
- **让站点使用证书**　项目不改写站点配置。需让 Nginx 引用部署目录中的 `fullchain.pem` 和 `privkey.pem`。勾选重载后才会检查配置并执行重载命令。
- **重新申请**　在原任务中发起，先检查平台许可。新证书签发后需要重新部署。

首次使用建议选独立测试子域名和空目录，按[操作指南](docs/GUIDE.md)逐步验证，再启用每日自动化。

## 使用边界

- 自动 DNS 验证支持阿里云直接托管的区域，暂不支持 CNAME 委派。部署目标为原生 Nginx。同一任务的多台服务器使用相同目录。
- 服务需持续运行才能按计划工作。执行记录、日调用预算和排查方法见[运维手册](docs/OPERATIONS.md)。
- 请同时保护 `.env`、MySQL 备份和 `data/`。不要把管理端直接暴露到公网，也不要把密钥、真实域名清单或未脱敏日志贴到 Issue。

## 参与项目

欢迎通过 GitHub 或 Gitee 提交可复现的问题和改进建议。构建、测试及提交前检查见[贡献指南](CONTRIBUTING.md)。涉及凭据或隐私的问题请参阅[安全说明](SECURITY.md)。

## 开源许可

Cert Console 的原创代码采用 [MIT License](LICENSE)。第三方依赖保留各自的许可证。
