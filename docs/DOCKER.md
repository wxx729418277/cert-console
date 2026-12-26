# Docker 部署

[返回首页](../README.md) · [非容器部署](DEPLOY.md) · [使用指南](GUIDE.md)

镜像从仓库源码构建，内含 React 前端和 Spring Boot 应用，无需单独启动前端容器。准备 Docker Engine 或 Docker Desktop、支持 Compose V2 语法的 `docker compose`、Bash 和 OpenSSL。构建时需能拉取基础镜像及 npm、Maven 依赖。

| 方式 | 合适的环境 | 数据库 | 应用状态 |
| --- | --- | --- | --- |
| A · Docker Compose | 新安装，希望数据库也由容器管理 | 独立 MySQL 8.4，未发布宿主机端口 | 命名卷 `console-data` |
| B · docker run | 已有 MySQL，只运行应用容器 | 自行提供 | 命名卷 `cert-console-state` |

两种方式任选一种。不要启动多个实例指向同一组账号和数据。管理端只向宿主机回环地址发布，远程访问见 [SSH 隧道和 HTTPS 代理](DEPLOY.md)。

## A · Compose 同时启动管理台和 MySQL

在源码根目录执行以下命令。**仅全新部署运行初始化脚本。** 它会创建独立的 `deploy/.env`，不读取或继承根目录安装的 MySQL 数据。已有 Compose 数据卷时请恢复原配置。

```bash
docker version
docker compose version
cd deploy
./init-compose.sh
docker compose config -q
docker compose up -d --build
docker compose ps
docker compose logs --tail=60 console
```

[Compose 配置](../deploy/compose.yaml)从上级目录构建镜像，在容器网络内以服务名 `db` 访问 MySQL。首次启动等待数据库初始化及健康检查通过，然后由 Flyway 创建应用表。容器内监听 18443，宿主机默认仅映射到 127.0.0.1:18443。

```bash
curl -fsS http://127.0.0.1:18443/api/session
```

返回会话 JSON 后，打开 [管理台](http://127.0.0.1:18443/)，输入 `deploy/.env` 中的 `CC_ADMIN_PASSWORD`。请勿公开配置文件、完整的 `docker compose config` 输出或容器环境变量。

| deploy/.env 变量 | 用途 |
| --- | --- |
| `CC_HTTP_PORT` | 宿主机端口。若冲突，可改为 19443，重新执行 `docker compose up -d` |
| `CC_ADMIN_PASSWORD` | 管理台登录密码 |
| `CC_MASTER_KEY` | 应用加密主密钥，恢复原库时必须一致 |
| `CC_MYSQL_PASSWORD` | 数据库应用用户密码 |
| `CC_MYSQL_ROOT_PASSWORD` | 仅提供给数据库容器的管理员密码 |

初始化生成的密码仅用于新库。已存在数据卷时，修改环境文件不会替换数据库中原有的用户密码。请勿在 Shell 中导出同名的旧 `CC_*` 变量，以免覆盖文件配置。

### 日常管理

以下命令均在 `deploy/` 下执行。

| 操作 | 命令 |
| --- | --- |
| 检查状态 | `docker compose ps -a` |
| 观察应用日志 | `docker compose logs -f --tail=100 console` |
| 排查数据库未就绪 | `docker compose logs --tail=80 db` |
| 临时停止或恢复 | `docker compose stop`、`docker compose start` |
| 修改配置后重建容器 | `docker compose up -d` |
| 停止并移除容器，保留命名卷 | `docker compose down` |

**请勿在需要保留数据时追加 `-v`。** 数据库卷 `mysql-data` 和应用状态卷 `console-data` 必须一起保留。首次使用时也请单独备份 `deploy/.env`。

### 备份、升级和恢复

等待执行中的任务结束。在 `deploy/` 下执行，先停应用，保留数据库容器运行。以下备份放在仓库之外。

```bash
set -e
umask 077
backup="$HOME/cert-console-$(date +%Y%m%d-%H%M%S)"
mkdir -m 700 "$backup"
docker compose stop console
docker compose exec -T db sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump --single-transaction --no-tablespaces --set-gtid-purged=OFF --hex-blob --skip-add-locks --skip-add-drop-table -u "$MYSQL_USER" cert_console' > "$backup/console.sql"
docker compose cp console:/app/data "$backup/data"
test -s "$backup/console.sql"
ls -la "$backup/data"
```

核对备份完整性，并通过受控渠道另外保存原配置。只做备份时执行 `docker compose start console`。升级时先更新源码，在 `deploy/` 执行 `docker compose up -d --build`，再验收登录、订单状态和部署记录。

恢复时使用独立空环境和原 `deploy/.env`，先运行 `docker compose up -d db`，等待健康检查成功。以下命令假设 `backup` 已指向原备份目录，且数据库中尚未创建业务表。核对目标后执行。

```bash
docker compose exec -T db sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u "$MYSQL_USER" cert_console' < "$backup/console.sql"
docker compose build console
docker compose run --rm --no-deps --user 0:0 --entrypoint sh \
  -v "$backup/data:/restore:ro" console \
  -c 'cp -a /restore/. /app/data/ && chown -R 10001:10001 /app/data && chmod 700 /app/data'
docker compose up -d console
```

确认旧实例已停机，再启动恢复的应用。应用正常运行时使用 UID 10001，若使用宿主机挂载目录，确保该用户拥有状态目录并能设置 POSIX 权限。

## B · 只运行应用容器，连接已有 MySQL

从源码根目录构建，参考[安装指南](INSTALL.md)准备根目录 `.env`。生成配置只需 `./init-env.sh`，不需要执行本机构建脚本。此方式使用 `CERT_*` 配置，不使用方案 A 的 `CC_*` 配置。

```bash
docker build -t cert-console:local .
docker volume create cert-console-state
```

### 已有 MySQL 在独立服务器上

将根目录 `.env` 中的 `CERT_DB_HOST` 设为容器可达的数据库内网地址或 DNS 名，填写端口与专用用户。确认此用户获准从实际来源连接，MySQL 支持 TLS。容器内的 127.0.0.1 指向容器自身。Docker Desktop 可选择 `host.docker.internal` 访问宿主机提供的数据库，是否可用还取决于监听地址、网络和授权。

```bash
docker run -d --name cert-console --restart unless-stopped \
  --env-file .env -e SERVER_ADDRESS=0.0.0.0 \
  -p 127.0.0.1:18443:18443 \
  -v cert-console-state:/app/data cert-console:local
```

### Linux 宿主机的 MySQL 只监听回环地址

若采用原生 Linux Docker Engine，可单独选用以下启动方式。它共享宿主机网络，不使用端口映射。应用和数据库都绑定或连接 127.0.0.1。请先核实 18443 没有被占用。

```bash
docker run -d --name cert-console --restart unless-stopped \
  --network host --env-file .env \
  -e CERT_DB_HOST=127.0.0.1 -e SERVER_ADDRESS=127.0.0.1 \
  -v cert-console-state:/app/data cert-console:local
```

### 检查、停机和升级

```bash
docker logs --tail=80 cert-console
curl -fsS http://127.0.0.1:18443/api/session
docker stop -t 60 cert-console
docker start cert-console
```

升级前备份外部 MySQL、根目录 `.env` 和状态卷。停机后可用 `docker cp cert-console:/app/data /path/to/backup/data` 复制状态。重新构建镜像，停止并移除旧容器后，用相同命名卷和更新后的镜像重新执行所选启动命令。不要移除状态卷。外部数据库与应用状态应按同一时间点恢复。
