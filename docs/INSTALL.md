# 安装与启动

[返回首页](../README.md) · [首次使用](GUIDE.md) · [运维与排错](OPERATIONS.md)

本页用于本机源码安装。使用容器时请直接阅读 [Docker 部署](DOCKER.md)。已具备运行环境可跳转至 [IDEA、Maven 或独立 JAR](RUN.md) 和 [systemd、nohup 与远程访问](DEPLOY.md)。

## 准备环境

从 GitHub 或 Gitee 的仓库页面复制克隆地址，克隆后进入包含 `pom.xml` 的目录。也可下载源码压缩包，解压后执行 `chmod +x init-env.sh build.sh start.sh backup.sh`。

| 环境 | 用途 |
| --- | --- |
| macOS 或 Linux、Bash、OpenSSL、shasum | 启动脚本、生成随机配置、计算构建包摘要。数据目录需要 POSIX 权限支持 |
| JDK 21、Maven 3.9 | 编译、测试、启动服务 |
| Node.js 22、pnpm 10 | 编译 Web 前端，运行成品不需要 Node.js |
| 本机 MySQL 8、mysql 客户端 | 保存业务配置，JDBC 连接要求 MySQL 开启 TLS |

先确认工具在 PATH 中。Maven 输出中的 Java 版本也应指向 JDK 21。

```bash
java -version
mvn -version
node -v
pnpm -v
mysql --version
command -v openssl shasum
```

## 1. 创建数据库和应用用户

使用有建库权限的账号执行仓库中的建库脚本。它只创建名为 `cert_console` 的库，应用启动时由 Flyway 维护表结构。

```bash
mysql -u root -p < create-database.sql
mysql -u root -p
```

以下 SQL 适用于首次创建专用用户。用 `openssl rand -hex 24` 在本机生成独立的随机密码，替换占位文本，保存至密码管理器。已有用户时先确认授权，勿覆盖其他应用的账号。

```sql
CREATE USER 'cert_console'@'127.0.0.1' IDENTIFIED BY 'REPLACE_WITH_RANDOM_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES
  ON cert_console.* TO 'cert_console'@'127.0.0.1';
EXIT;
```

验证本机 TCP 和 TLS 连接。自定义端口需同步修改此处及配置文件。

```bash
mysql -h 127.0.0.1 -P 3306 -u cert_console -p --ssl-mode=REQUIRED cert_console -e 'SELECT 1'
```

## 2. 初始化配置

仅在新数据库、新目录下执行。迁移已有安装时，先恢复原来的 `.env` 和 `data/`，详见[恢复说明](OPERATIONS.md)。

```bash
./init-env.sh
```

脚本使用 [.env.example](../.env.example) 创建仅当前用户可读写的 `.env`，不会打印管理员密码。编辑生成的文件，将上一步的数据库密码填到 `CERT_DB_PASSWORD=` 后。请保留已生成的两项随机值。

| 变量 | 填写说明 |
| --- | --- |
| `CERT_DB_HOST` | 数据库地址，默认 127.0.0.1。外部 MySQL 需授权实际来源 |
| `CERT_DB_PORT` | 数据库端口，默认 3306 |
| `CERT_DB_USER` | 专用数据库用户，示例为 cert_console |
| `CERT_DB_PASSWORD` | 与创建用户时设置的密码一致。推荐十六进制随机字符串 |
| `CERT_ADMIN_PASSWORD` | 登录密码。至少 16 个字符，最多 72 个 UTF-8 字节 |
| `CERT_MASTER_KEY` | 32 字节随机数据的 Base64 编码，解密已有配置必须使用原值 |

`start.sh` 会用 Bash 加载配置，Spring Boot 也会按 properties 读取它。不要执行来源不明的配置文件。使用无空格、无引号的单行值，避免 Shell 特殊字符。更改登录密码只需改管理员密码并重启，切勿同时更换主密钥。

## 3. 构建与运行

```bash
./build.sh
./start.sh
```

`build.sh` 安装锁定的前端依赖、编译 React、运行后端测试并打包。首次下载依赖可能需要几分钟。启动脚本只运行应用，不管理 MySQL。终端保持运行，另开窗口访问 [本机管理台](http://127.0.0.1:18443/)。管理员为 `admin`，页面只需输入 `CERT_ADMIN_PASSWORD` 的值。

登录后先到「证书监控 → 添加域名」录入一个测试条目，刷新页面确认记录仍在。只做手动监控可以到这里结束。需要申请真实证书时继续阅读[配置与操作指南](GUIDE.md)。

前台运行按 Ctrl+C 停止。再次启动执行 `./start.sh` 即可。更新源码前先备份并停服，重新构建后再启动。同一个数据库及状态目录只运行一个实例。
