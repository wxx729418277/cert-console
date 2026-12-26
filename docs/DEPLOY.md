# 把管理台部署到服务器

[返回首页](../README.md) · [本地运行](RUN.md) · [容器部署](DOCKER.md) · [备份与排错](OPERATIONS.md)

本页部署的是管理台本身。把签发的证书传到业务服务器，请看[证书部署指南](GUIDE.md)。

## 部署前先确定三件事

1. **数据库**　应用使用 MySQL 8 的 `cert_console` 库，要求 TLS。按[安装指南](INSTALL.md)准备专用账号和授权。数据库不在本机时设置 `CERT_DB_HOST`、`CERT_DB_PORT`，并按管理台实际来源地址授权。默认的 127.0.0.1 授权只适合本机。默认 JDBC 参数 `sslMode=REQUIRED` 要求加密连接，不校验数据库主机身份。
2. **访问入口**　管理台默认使用本机 HTTP 18443。建议保留回环监听并使用 SSH 隧道。即使部署在云服务器，也不需要将 18443 开放到公网。
3. **持久化**　保留数据库、环境配置和完整状态目录。首次部署用新配置；迁移时恢复原主密钥、订单和 TXT 状态。只有一套后端应在运行。

## 方案 A · Linux systemd 常驻运行

适合使用 systemd 的 Linux 主机。构建机执行 `./build.sh`，向服务器传送 `target/cert-console-1.0.0.jar` 和 [cert-console.service](../deploy/cert-console.service)。服务器只需 Java 21 运行环境和可达的 MySQL。

以下示例从服务器上的源码根目录执行。若只上传成品，请把两个源文件路径改成实际位置。首次安装前准备好生产专用的 `.env`，不要复制个人开发凭据。服务模板使用 `/usr/bin/java` 和 `/opt/cert-console/console.jar`。

```bash
/usr/bin/java -version
# 首次安装时创建专用系统用户。已有同名用户时先检查其用途。
sudo useradd --system --user-group --home-dir /var/lib/cert-console --shell /usr/sbin/nologin cert-console
sudo install -d -m 0755 /opt/cert-console
sudo install -d -m 0700 /etc/cert-console
sudo install -m 0600 .env /etc/cert-console/console.env
sudo install -m 0644 target/cert-console-1.0.0.jar /opt/cert-console/console.jar
sudo install -m 0644 deploy/cert-console.service /etc/systemd/system/cert-console.service
sudo systemd-analyze verify /etc/systemd/system/cert-console.service
sudo systemctl daemon-reload
sudo systemctl enable --now cert-console
```

根据发行版调整 `nologin` 和 Java 路径。systemd 从 `/etc/cert-console/console.env` 注入环境变量，自动创建 `/var/lib/cert-console` 作为状态目录。迁移旧实例时应在首次启动前将原 `data/` 的**内容**连同隐藏文件放入该目录，并将目录和文件交给服务用户管理。

```bash
sudo systemctl status cert-console --no-pager
sudo journalctl -u cert-console -n 80 --no-pager
curl -fsS http://127.0.0.1:18443/api/session
```

| 操作 | 命令 |
| --- | --- |
| 持续查看日志 | `sudo journalctl -fu cert-console` |
| 更新环境变量后重启 | `sudo systemctl restart cert-console` |
| 停止运行 | `sudo systemctl stop cert-console` |
| 再次启动 | `sudo systemctl start cert-console` |
| 停止并取消开机启动 | `sudo systemctl disable --now cert-console` |

修改服务文件后先执行 `sudo systemctl daemon-reload` 再重启。修改环境文件无需重装 JAR。

## 方案 B · nohup 临时后台运行

适合短期演示，不提供开机启动或故障拉起。以下命令在已构建的源码根目录执行，先确保没有其他实例在运行。

```bash
umask 077
mkdir -p data
nohup ./start.sh >>data/console.log 2>&1 </dev/null &
echo "$!" > data/console.pid
tail -n 50 data/console.log
curl -fsS http://127.0.0.1:18443/api/session
```

仅上传了 JAR 时，在运行目录把启动行改为 `nohup java -jar console.jar >>data/console.log 2>&1 </dev/null &`。停服先运行 `ps -p "$(cat data/console.pid)" -o pid=,args=`，确认 PID 仍属于本项目，再执行 `kill -TERM "$(cat data/console.pid)"`。等进程退出后再启动。日志文件需自行轮转。

## 远程访问方式一 · SSH 本地转发

在自己的电脑上执行，替换为有权登录管理台主机的账号和地址。保持该终端运行。

```bash
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:19443:127.0.0.1:18443 ops@your-server
```

浏览器打开 [http://127.0.0.1:19443/](http://127.0.0.1:19443/)。关闭隧道不会停止后台、定时任务或数据库。若宿主机端口已改动，请修改转发目标。

## 远程访问方式二 · Nginx HTTPS 反向代理

[示例配置](../deploy/nginx.conf.example)适用于 Nginx 与管理台在同一主机，代理整个根路径，包含 React 资源、`/api/`、`/login` 和 `/logout`。默认只监听 127.0.0.1:18444，使用已有的可信证书。需要团队内网访问时，按实际情况改为受控的内网地址，搭配 VPN 或来源访问限制。请勿直接向公网开放管理端。

1. 把示例中的域名、证书和私钥路径改成真实值，确保客户端能将该域名解析到入口地址。首次部署先准备可用证书，避免管理台依赖自身尚未签发的证书才能访问。
2. 将配置放到 Nginx 的 `http` 上下文，例如已被包含的 `/etc/nginx/conf.d/cert-console.conf`。上游地址与实际应用端口一致。
3. 仅使用 HTTPS 访问时，在应用环境文件中设置 `SERVER_SERVLET_SESSION_COOKIE_SECURE=true` 并重启后端。直接用 JAR 可追加 `--server.servlet.session.cookie.secure=true`。启用后请通过 HTTPS 登录。
4. 执行 `sudo nginx -t && sudo systemctl reload nginx`。从代理主机验证示例地址，务必替换域名。

```bash
curl --resolve console.example.org:18444:127.0.0.1 https://console.example.org:18444/api/session
```

浏览器使用相同的 HTTPS 域名访问首页并测试登录。若出现 502，先在代理主机验证上游会话接口。若登录反复跳转，请检查来源域名、协议和 Cookie 设置。

## 更新与回退

等待正在执行的任务完成，停掉旧实例，按[备份手册](OPERATIONS.md)保存数据库、配置、状态目录和旧 JAR。用构建机生成的新 JAR 替换运行文件，保留原配置及主密钥，再启动并检查日志、登录和任务清单。systemd 用户只需重复安装 JAR 和启动服务的命令，不需要重新创建用户或覆盖配置。

若升级进行了不兼容的 Flyway 迁移，回退时需同时恢复升级前的数据库及状态快照。避免新旧实例同时调度，恢复后先与平台核对等待中的订单。
