# Cert Console · 独立运行包

适合不在服务器上编译源码的部署。运行包内含打好前端资源的 `console.jar`、初始化脚本、建库 SQL、环境变量模板及 Linux 服务和 Nginx 示例。源码仓库用户可用 `./build.sh` 生成 JAR，复制到独立运行目录后改名为 `console.jar`。

## 首次安装

使用 macOS 或 Linux，准备 Java 21、Bash、OpenSSL 和支持 TLS 的 MySQL 8。无需 Maven、Node.js、pnpm 或 Docker。下列命令均在解压后的 `cert-console/` 目录执行。已有安装请跳过初始化，按下方升级流程操作。

1. 确认 `java -version` 为 21。由数据库管理员执行 `mysql -u root -p < create-database.sql` 创建数据库。
2. 通过 `openssl rand -hex 24` 生成随机数据库密码并妥善保存，使用数据库管理员在 MySQL 中执行下列语句。替换密码占位符。远程数据库需把用户来源改为管理台实际地址。

```sql
CREATE USER 'cert_console'@'127.0.0.1' IDENTIFIED BY 'REPLACE_WITH_RANDOM_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES
ON cert_console.* TO 'cert_console'@'127.0.0.1';
```

3. 执行 `bash init-env.sh`。编辑生成的 `.env`，填写 `CERT_DB_PASSWORD`。MySQL 默认在 127.0.0.1:3306，可通过 `CERT_DB_HOST`、`CERT_DB_PORT` 修改。备份主密钥，不要提交或分发配置文件。
4. 在运行目录启动服务。

```bash
umask 077
java -jar console.jar
```

5. 在另一终端执行 `curl -fsS http://127.0.0.1:18443/api/session`。返回会话 JSON 后访问 [管理台](http://127.0.0.1:18443/)，输入 `.env` 内的 `CERT_ADMIN_PASSWORD`。前台运行按 Ctrl+C 停止。
6. 远程访问可从自己的电脑执行 `ssh -N -L 127.0.0.1:19443:127.0.0.1:18443 ops@your-server`，替换账号与主机地址，再访问 [转发入口](http://127.0.0.1:19443/)。

## 后台运行和升级

临时后台运行使用 `nohup java -jar console.jar >>console.log 2>&1 </dev/null &`，保留进程号，停止时确认进程后发送 TERM。长期运行可使用 `deploy/cert-console.service`，其工作目录是 `/opt/cert-console`，环境文件是 `/etc/cert-console/console.env`，状态目录为 `/var/lib/cert-console`。详细安装步骤见源码仓库的 `docs/DEPLOY.md`，将其中的 JAR 来源改成解压后的 `console.jar`。

升级前等待任务完成并停止原实例。备份 MySQL、原配置及完整状态目录（默认 `data/`，包括隐藏文件），保留旧版 JAR。用新 JAR 替换运行文件，然后用原工作目录和原配置启动。不要同时启动多个实例，也不要在已有数据上重建密钥。
