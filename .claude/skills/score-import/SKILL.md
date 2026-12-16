---
name: score-import
description: 把学生成绩单（图片/表格/口述分数）导入本项目的 MySQL 数据库，含总分、班级排名、年级排名与每科排名。当用户要求导入、补录、更新某学生某场考试的各科成绩时使用。
---

# 成绩导入

项目根目录下的 `scripts/score-import/` 是这套流程的唯一事实来源，先读 `README.md`。

## 流程

1. **读取成绩单**：从图片/表格提取姓名、各科分数，以及“总分/班次/级次”和每科的“班次/级次”；若用户口述则记录原文。
2. **先确认再落库**（用 AskUserQuestion）：学号、班级、年级、考试名称、考试日期、各科满分、是否开通学生账号。
   - 截图通常没有满分；不要猜，问用户。
   - 各科分数之和必须等于成绩单总分，不一致先停下核对。
   - 排名缺失就填 `NULL`，不要用库内数据计算。
3. **备份**：`scripts/score-import/run-import.sh` 会自动 `mysqldump`；不要跳过。
4. **生成脚本**：复制 `scripts/score-import/import-score.sql` 到 `imports/<考试>-<学生>.sql`，改学生字段、场次字段、总分/总排名，以及 `tmp_score_import` 的每行（分数、满分、班次、级次）。
5. **执行**：`cd scripts/score-import && ./run-import.sh imports/<文件>.sql`。
6. **验证**：
   - `exam_result.total_score` 与成绩单一致，总分与各科排名正确；
   - 再执行一次，`student/sys_user/course/exam_session/exam/score/exam_result` 行数不变；
   - 学生登录后 `GET /api/scores/my/sessions` 应返回该场次总分、班次、级次与各科明细；
   - 管理员 `GET /api/scores/session?sessionId=...&className=...` 应有一行、多列，并带每科排名。
7. **记录**：把本次考试追加到 README 的「本次导入记录」。

## 硬约束

- `exam_session.name` 相同即同一场次，同场考试所有科目必须同名。
- `course_code` 是课程幂等键；同一科目历次考试复用，不要新建重复课程。
- `exam.full_score` 必须准确：分析页按 `score/full_score` 折算百分比。
- 排名只信任导入值；缺失显示“—”，不要按库内学生实时计算。
- 临时表必须显式 `DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci`，否则 JOIN 会报 collation 冲突。
- 学生端「我的成绩」的课程总评按原始分算术平均（`AVG(score)`），不做满分折算；考试明细本身也是原始分。
- 学生已存在时脚本不覆盖 `class_name`，避免把手工修正的班级改回去。
- 真实姓名、分数属于个人信息；提交到 git 前先确认用户是否要公开。

## 已知数据（截至 2026-12-15）

- 韩思彤：学号 `HST2026001`，班级 `高三12班`，年级 `高三`，账号已开通（密码 123456）。
- 已导入场次：
  - `2026年11月月考`（2026-11-30），6 科，总分 444.5，班级排名 10，年级排名 11。
  - `2026年10月月考`（2026-10-31），6 科，总分 414.5，班级排名 18，年级排名未提供（NULL）。
