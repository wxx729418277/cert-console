#!/bin/bash
set -eu
cd "$(dirname "$0")"
umask 077
if [ -d /Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home ]; then
 export JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home
 export PATH="$JAVA_HOME/bin:$PATH"
fi
if [ ! -e .env ]; then
 if [ -e data/console.mv.db ] || [ -f data/connection.cnf ]; then echo '请恢复原有 .env'; exit 1; fi
 printf 'CERT_MASTER_KEY=%s\nCERT_ADMIN_PASSWORD=%s\n' "$(openssl rand -base64 32)" "$(openssl rand -hex 16)" > .env
fi
set -a
source .env
set +a
: "${CERT_DB_USER:?请配置 MySQL 用户}" "${CERT_DB_PASSWORD:?请配置 MySQL 密码}"
mkdir -p .runtime
jar=target/cert-console-1.0.0.jar
release=".runtime/$(shasum -a 256 "$jar" | cut -d' ' -f1).jar"
if [ ! -f "$release" ]; then
 cp "$jar" "$release.tmp.$$"
 mv "$release.tmp.$$" "$release"
fi
exec java -jar "$release" "$@"
