#!/usr/bin/env bash
# 备份 score_db 后执行指定的导入 SQL 文件。
# 用法：
#   ./run-import.sh imports/2026-11-月考-韩思彤.sql
# 环境变量（可选）：
#   MYSQL_BIN   mysql/mysqldump 所在目录，默认 /usr/local/opt/mysql@8.4/bin
#   DB_USER     默认 root
#   DB_NAME     默认 score_db

set -euo pipefail

if [[ $# -ne 1 ]]; then
  echo "用法: $0 <导入SQL文件>" >&2
  exit 2
fi

SQL_FILE=$1
if [[ ! -f "$SQL_FILE" ]]; then
  echo "文件不存在: $SQL_FILE" >&2
  exit 2
fi

MYSQL_BIN=${MYSQL_BIN:-/usr/local/opt/mysql@8.4/bin}
DB_USER=${DB_USER:-root}
DB_NAME=${DB_NAME:-score_db}
BACKUP_DIR=${BACKUP_DIR:-/tmp}
BACKUP_FILE="$BACKUP_DIR/${DB_NAME}_backup_$(date +%Y%m%d_%H%M%S).sql"

echo "==> 备份 $DB_NAME 到 $BACKUP_FILE"
"$MYSQL_BIN/mysqldump" -u"$DB_USER" --databases "$DB_NAME" > "$BACKUP_FILE"

echo "==> 执行 $SQL_FILE"
"$MYSQL_BIN/mysql" -u"$DB_USER" --default-character-set=utf8mb4 < "$SQL_FILE"

echo "==> 完成。备份文件：$BACKUP_FILE"
