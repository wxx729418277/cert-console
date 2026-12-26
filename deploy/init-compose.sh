#!/bin/bash
# 只为新建的 Compose 实例生成配置，不读取源码根目录的个人配置。
set -euo pipefail
cd "$(dirname "$0")"
umask 077
if [[ -e .env || -L .env ]]; then
  echo 'deploy/.env 已存在，不会覆盖。' >&2
  exit 1
fi
command -v openssl >/dev/null
db_password=$(openssl rand -hex 24)
root_password=$(openssl rand -hex 32)
master_key=$(openssl rand -base64 32)
admin_password=$(openssl rand -hex 24)
set -C
cat > .env <<CONFIG
CC_HTTP_PORT=18443
CC_MYSQL_PASSWORD=$db_password
CC_MYSQL_ROOT_PASSWORD=$root_password
CC_MASTER_KEY=$master_key
CC_ADMIN_PASSWORD=$admin_password
CONFIG
echo '已创建 deploy/.env。请保管原文件，登录密码为其中的 CC_ADMIN_PASSWORD。'
