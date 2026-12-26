#!/bin/bash
set -eu
cd "$(dirname "$0")"
umask 077
mkdir -p data/backups
file="data/backups/console-$(date +%Y%m%d-%H%M%S).sql"
trap 'rm -f "$file.tmp"' EXIT
/usr/local/mysql/bin/mysqldump --defaults-file="$PWD/data/connection.cnf" --single-transaction --no-tablespaces --set-gtid-purged=OFF --hex-blob --skip-add-locks --skip-add-drop-table cert_console > "$file.tmp"
mv "$file.tmp" "$file"
echo "$file"
