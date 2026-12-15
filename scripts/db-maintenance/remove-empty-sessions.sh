#!/usr/bin/env bash
# 备份后清理空考试场次（无考试且无 exam_result 汇总）。
#
# 用法：
#   ./remove-empty-sessions.sh          # 展示影响范围，输入 yes 后执行
#   ./remove-empty-sessions.sh --yes    # 跳过确认
#
# 环境变量（可选）：
#   MYSQL_BIN    mysql/mysqldump 所在目录，默认 /usr/local/opt/mysql@8.4/bin
#   DB_USER      默认 root
#   DB_NAME      默认 score_db
#   BACKUP_DIR   备份目录，默认 /tmp

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SQL_FILE="$SCRIPT_DIR/remove-empty-sessions.sql"
MYSQL_BIN=${MYSQL_BIN:-/usr/local/opt/mysql@8.4/bin}
DB_USER=${DB_USER:-root}
DB_NAME=${DB_NAME:-score_db}
BACKUP_DIR=${BACKUP_DIR:-/tmp}
ASSUME_YES=0
[ "${1:-}" = "--yes" ] && ASSUME_YES=1

MYSQL=("$MYSQL_BIN/mysql" -u"$DB_USER")
DUMP=("$MYSQL_BIN/mysqldump" -u"$DB_USER")

q() {
  "${MYSQL[@]}" -N -e "$1"
}

EMPTY_CONDITION="NOT EXISTS (SELECT 1 FROM \`$DB_NAME\`.exam e WHERE e.session_id = es.id)
  AND NOT EXISTS (SELECT 1 FROM \`$DB_NAME\`.exam_result er WHERE er.session_id = es.id)"

empty_count=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_session es WHERE $EMPTY_CONDITION;")
if [ "$empty_count" -eq 0 ]; then
  echo "没有空场次，无需清理。"
  exit 0
fi

echo "将清理数据库：$DB_NAME"
echo "  空场次：$empty_count 个"
"${MYSQL[@]}" -e "SELECT es.id, es.name, es.exam_date FROM \`$DB_NAME\`.exam_session es WHERE $EMPTY_CONDITION ORDER BY es.id;"
echo "不会删除：有考试或有 exam_result 汇总的场次。"
echo

if [ "$ASSUME_YES" -ne 1 ]; then
  read -r -p "输入 yes 继续: " answer
  [ "$answer" = "yes" ] || { echo "已取消"; exit 1; }
fi

before_sessions=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_session;")
before_exams=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam;")
before_scores=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.score;")
before_results=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_result;")

BACKUP_FILE="$BACKUP_DIR/${DB_NAME}_backup_$(date +%Y%m%d_%H%M%S).sql"
echo "==> 备份到 $BACKUP_FILE"
"${DUMP[@]}" --databases "$DB_NAME" > "$BACKUP_FILE"

echo "==> 执行清理"
"${MYSQL[@]}" "$DB_NAME" < "$SQL_FILE"

after_empty=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_session es WHERE $EMPTY_CONDITION;")
after_sessions=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_session;")
after_exams=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam;")
after_scores=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.score;")
after_results=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_result;")

fail=0
[ "$after_empty" -eq 0 ] || { echo "校验失败：仍有空场次 $after_empty 个" >&2; fail=1; }
[ "$after_sessions" -eq $((before_sessions - empty_count)) ] || { echo "校验失败：场次总数变化异常" >&2; fail=1; }
[ "$after_exams" -eq "$before_exams" ] || { echo "校验失败：考试行数发生变化" >&2; fail=1; }
[ "$after_scores" -eq "$before_scores" ] || { echo "校验失败：成绩行数发生变化" >&2; fail=1; }
[ "$after_results" -eq "$before_results" ] || { echo "校验失败：exam_result 行数发生变化" >&2; fail=1; }

if [ "$fail" -ne 0 ]; then
  echo "清理未通过校验，请使用备份恢复：$BACKUP_FILE" >&2
  exit 1
fi

echo "==> 清理完成"
echo "  场次：$before_sessions -> ${after_sessions}（删除 $empty_count 个）"
echo "  考试：$before_exams 行（未变）"
echo "  成绩：$before_scores 行（未变）"
echo "  exam_result：$before_results 行（未变）"
echo "  备份：$BACKUP_FILE"
