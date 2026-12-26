# GitHub 与 Gitee 仓库发布资料

[项目首页](../README.md) · [安装指南](INSTALL.md) · [贡献指南](../CONTRIBUTING.md)

## 仓库信息

| 字段 | 建议值 |
| --- | --- |
| 仓库名 | `cert-console` |
| 展示标题 | Cert Console · SSL 证书管理台 |
| 主要语言 | Java、TypeScript |
| 首页文档 | 根目录 README.md |
| 预览图 | [签发与部署](images/tasks.png)、[证书监控](images/monitor.png) |

**GitHub 简介**

Self-hosted SSL certificate dashboard for Let's Encrypt via 来此加密. Monitor expiry, automate Aliyun DNS validation and deploy to Nginx over SSH/SCP. Built with Spring Boot and React.

**Gitee 简介**

自托管 SSL 证书管理台，支持来此加密多账号、到期监控、阿里云 DNS 验证、自动续签和多台 Nginx 服务器部署。基于 Spring Boot、React 和 MySQL，目标机无需安装代理程序。

**主题标签**

```text
ssl tls letsencrypt certificate-management certificate-monitoring
dns-01 aliyun nginx ssh scp spring-boot react typescript mysql self-hosted
```

## 首版发布说明草稿

**Cert Console 1.0.0 · 证书监控、签发与 Nginx 部署**

把散落在多个账号里的证书放到同一张清单中。可以只开启到期提醒，也可以选择一个测试域名，从申请开始，逐步确认 DNS 验证、证书签发和服务器部署。

- 按账号同步证书，逐张设置监控开关和提前天数。
- 绑定已有订单或申请新证书，自动匹配阿里云区域，提交 DNS 验证并清理本次 TXT。
- 分开控制手动检查、自动跟进、定时续签及签发后部署。
- 通过 SSH 和 SCP 推送到多台 Nginx 服务器，支持配置目录和重载命令，按服务器记录部署结果。

可使用 Docker Compose 同时启动应用与 MySQL，也可以使用独立 JAR、Linux systemd 或源码运行。源码安装要求为 JDK 21、Maven、Node.js 22、pnpm 10、MySQL 8 和支持 Bash 的类 Unix 环境。管理端默认仅在本机提供服务。申请使用第三方平台 API，使用前请了解证书私钥托管方式。

## 发布前检查

- [x] 项目采用 [MIT License](../LICENSE)，两端均使用仓库根目录的许可文件。
- [ ] 确定主要维护平台、问题反馈入口和安全联系渠道。两个平台使用同一份源码和发布标签。
- [ ] 在干净目录执行构建、模拟测试及首次启动检查。使用全新的演示环境，避免连接生产账号。
- [ ] 核对 `git diff --cached --stat` 与 `git ls-files`。仅上传版本控制中的源码和文档，勿打包工作目录、旧 JAR、数据库备份、IDE 配置或会话记录。
- [ ] 核对仓库页面中的相对链接、图片和代码块。发布说明中的 1.0.0 对应当前 POM 版本，实际发布时按最终版本调整。
- [ ] 如需发布二进制制品，从清洁源码重新构建，检查包内配置，确认没有本地凭据和历史构建残留。
