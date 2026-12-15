#!/usr/bin/env bash
# 备份后清理三门演示课程及其考试、成绩。
#
# 用法：
#   ./remove-demo-courses.sh          # 先展示影响范围，输入 yes 后执行
#   ./remove-demo-courses.sh --yes    # 跳过确认（自动化）
#
# 环境变量（可选）：
#   MYSQL_BIN    mysql/mysqldump 所在目录，默认 /usr/local/opt/mysql@8.4/bin
#   DB_USER      默认 root
#   DB_NAME      默认 score_db
#   BACKUP_DIR   备份目录，默认 /tmp

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SQL_FILE="$SCRIPT_DIR/remove-demo-courses.sql"
MYSQL_BIN=${MYSQL_BIN:-/usr/local/opt/mysql@8.4/bin}
DB_USER=${DB_USER:-root}
DB_NAME=${DB_NAME:-score_db}
BACKUP_DIR=${BACKUP_DIR:-/tmp}
ASSUME_YES=0
[ "${1:-}" = "--yes" ] && ASSUME_YES=1

TARGET_PAIRS="(('CS101','高等数学'),('CS102','数据结构'),('EN101','大学英语'))"
MYSQL=("$MYSQL_BIN/mysql" -u"$DB_USER")
DUMP=("$MYSQL_BIN/mysqldump" -u"$DB_USER")

q() {
  "${MYSQL[@]}" -N -e "$1"
}

course_count=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.course WHERE (course_code,name) IN $TARGET_PAIRS;")
if [ "$course_count" -eq 0 ]; then
  echo "三门课程已不存在，无需清理。"
  exit 0
fi
if [ "$course_count" -ne 3 ]; then
  echo "预期的三门课程只找到 $course_count 门；为避免部分删除，已停止。" >&2
  echo "请检查课程代码与名称是否仍为 CS101/高等数学、CS102/数据结构、EN101/大学英语。" >&2
  exit 1
fi

target_exams=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam e JOIN \`$DB_NAME\`.course c ON c.id=e.course_id WHERE (c.course_code,c.name) IN $TARGET_PAIRS;")
target_scores=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.score sc JOIN \`$DB_NAME\`.exam e ON e.id=sc.exam_id JOIN \`$DB_NAME\`.course c ON c.id=e.course_id WHERE (c.course_code,c.name) IN $TARGET_PAIRS;")
before_courses=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.course;")
before_scores=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.score;")
before_exam_results=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_result;")
before_sessions=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_session;")

echo "将清理数据库：$DB_NAME"
echo "  课程：$course_count 门（CS101/高等数学、CS102/数据结构、EN101/大学英语）"
echo "  考试：$target_exams 场"
echo "  成绩：$target_scores 条"
echo "不会删除：exam_session、exam_result、学生、账号、其他课程与成绩。"
echo

if [ "$ASSUME_YES" -ne 1 ]; then
  read -r -p "输入 yes 继续: " answer
  [ "$answer" = "yes" ] || { echo "已取消"; exit 1; }
fi

BACKUP_FILE="$BACKUP_DIR/${DB_NAME}_backup_$(date +%Y%m%d_%H%M%S).sql"
echo "==> 备份到 $BACKUP_FILE"
"${DUMP[@]}" --databases "$DB_NAME" > "$BACKUP_FILE"

echo "==> 执行清理"
"${MYSQL[@]}" "$DB_NAME" < "$SQL_FILE"

remaining_courses=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.course WHERE (course_code,name) IN $TARGET_PAIRS;")
remaining_exams=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam e JOIN \`$DB_NAME\`.course c ON c.id=e.course_id WHERE (c.course_code,c.name) IN $TARGET_PAIRS;")
remaining_scores=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.score sc JOIN \`$DB_NAME\`.exam e ON e.id=sc.exam_id JOIN \`$DB_NAME\`.course c ON c.id=e.course_id WHERE (c.course_code,c.name) IN $TARGET_PAIRS;")
after_courses=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.course;")
after_scores=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.score;")
after_exam_results=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_result;")
after_sessions=$(q "SELECT COUNT(*) FROM \`$DB_NAME\`.exam_session;")

fail=0
[ "$remaining_courses" -eq 0 ] || { echo "校验失败：仍有目标课程 $remaining_courses 门" >&2; fail=1; }
[ "$remaining_exams" -eq 0 ] || { echo "校验失败：仍有目标考试 $remaining_exams 场" >&2; fail=1; }
[ "$remaining_scores" -eq 0 ] || { echo "校验失败：仍有目标成绩 $remaining_scores 条" >&2; fail=1; }
[ "$after_courses" -eq $((before_courses - 3)) ] || { echo "校验失败：课程总数变化异常" >&2; fail=1; }
[ "$after_scores" -eq $((before_scores - target_scores)) ] || { echo "校验失败：成绩总数变化异常" >&2; fail=1; }
[ "$after_exam_results" -eq "$before_exam_results" ] || { echo "校验失败：exam_result 行数发生变化" >&2; fail=1; }
[ "$after_sessions" -eq "$before_sessions" ] || { echo "校验失败：exam_session 行数发生变化" >&2; fail=1; }

if [ "$fail" -ne 0 ]; then
  echo "清理未通过校验，请使用备份恢复：$BACKUP_FILE" >&2
  exit 1
fi

echo "==> 清理完成"
echo "  课程：$before_courses -> $after_courses"
echo "  成绩：$before_scores -> ${after_scores}（删除 $target_scores 条）"
echo "  exam_result：$before_exam_results 行（未变）"
echo "  exam_session：$before_sessions 行（未变）"
echo "  备份：$BACKUP_FILE"
echo
echo "提示：exam_session 保留；如果某些场次已没有考试，会继续出现在场次列表中，可按需手动清理。"
