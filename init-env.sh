#!/bin/bash
# 仅初始化空白安装，拒绝覆盖已有配置或为已有运行目录生成另一把主密钥。
set -euo pipefail
cd "$(dirname "$0")"
umask 077
if [[ -e .env || -L .env || -e data ]]; then
  echo '检测到 .env 或 data，请检查并恢复原配置。仅新安装可初始化。' >&2
  exit 1
fi
master=$(openssl rand -base64 32)
admin=$(openssl rand -hex 24)
set -C
sed -e "s|^CERT_MASTER_KEY=$|CERT_MASTER_KEY=$master|" \
    -e "s|^CERT_ADMIN_PASSWORD=$|CERT_ADMIN_PASSWORD=$admin|" .env.example > .env
echo '已创建 .env。请填写 CERT_DB_PASSWORD，妥善保管主密钥和管理员密码。'
