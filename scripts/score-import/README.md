# 成绩导入流程

把一张成绩单（截图 / 表格）导入 `score_db`，按「考试场次」聚合多科成绩，并自动开通学生登录账号。

## 目录

```
scripts/score-import/
├── import-score.sql                 # 参数化模板（复制后填写）
├── run-import.sh                    # 自动备份 + 执行
├── imports/
│   └── 2026-11-月考-韩思彤.sql       # 已导入的示例（韩思彤 / 2026年11月月考）
└── README.md
```

## 数据模型约定

| 概念 | 表 | 幂等键 | 说明 |
|---|---|---|---|
| 学生 | `student` | `student_no` | 学号唯一；`class_name` 用于筛选，`grade_name` 用于年级排名 |
| 账号 | `sys_user` | `username` | 用户名 = 学号，初始密码 123456 |
| 课程 | `course` | `course_code` | **同一科目历次考试复用同一个 course_code** |
| 考试场次 | `exam_session` | `name` | 名称唯一；所有科目的名称必须完全一致 |
| 考试 | `exam` | `(session_id, course_id)` | 一场考试中每门课一条，`full_score` 为该科满分 |
| 成绩 | `score` | `(student_id, exam_id)` | 原始分 + 单科 `class_rank` / `grade_rank` |
| 场次总分 | `exam_result` | `(student_id, session_id)` | 总分 + 总分 `class_rank` / `grade_rank` |

> 分析页、及格率、分数段都按 `score / full_score` 折算百分比，**满分必须填对**。
> 学生端「我的成绩」显示的是折算后的百分制分数（例如 99/150 → 66.0），原始分在「成绩录入 / 成绩分析」中查看。
> 排名只信任成绩单导入值；没有导入时显示“—”，系统不实时计算。

## 操作步骤

### 1. 从成绩单提取字段

| 字段 | 来源 | 本次示例 |
|---|---|---|
| 姓名 | 成绩单 | 韩思彤 |
| 考试名称 | 成绩单标题 / 用户说明 | 2026年11月月考 |
| 考试日期 | 用户说明；取该月内即可 | 2026-11-30 |
| 各科分数 | 成绩单逐科 | 语文99、数学50、英语84.5、历史63、地理70、思想政治78 |
| 各科满分 | 用户确认（截图通常没有） | 语数英150，其余100 |
| 各科班次 / 级次 | 成绩单逐科 | 语31/201、数29/407、英20/90、史27/41、地1/7、政3/5 |
| 总分 / 总分班次 / 总分级次 | 成绩单“总分”三行 | 444.5 / 10 / 11 |
| 学号 / 班级 / 年级 | 用户确认 | HST2026001 / 高三12班 / 高三 |
| 是否开账号 | 用户确认 | 是 |

**先做一致性校验**：各科分数之和必须等于成绩单上的总分（本次 444.5 = 99+50+84.5+63+70+78）。

### 2. 复制模板并填写

```bash
cp scripts/score-import/import-score.sql \
   scripts/score-import/imports/2026-12-月考-韩思彤.sql
```

只改四处：

1. 顶部 `@student_no`、`@student_name`、`@class_name`、`@grade_name`；
2. `@exam_name`、`@exam_date`、`@semester`；
3. `@total_score`、`@total_class_rank`、`@total_grade_rank`；
4. `tmp_score_import` 的 `VALUES` 列表（一门课一行，含分数、满分、班次、级次）。

> 同一场考试的**所有科目必须使用完全相同的 `@exam_name`**，否则不会聚合成一个场次。
> `course_code` 首次确定后不要改；新科目才新增代码（建议：学科缩写 + 序号，如 `CHN201`）。
> 学生已存在时脚本不会覆盖 `class_name`，页面上手工修正过的班级不会被导入改回去。

### 3. 执行（自动备份）

```bash
cd scripts/score-import
./run-import.sh imports/2026-12-月考-韩思彤.sql
```

脚本会先 `mysqldump` 备份到 `/tmp/score_db_backup_<时间>.sql`，再执行导入。
也可以手动执行：

```bash
mysql -uroot --default-character-set=utf8mb4 < imports/2026-12-月考-韩思彤.sql
```

### 4. 核对

SQL 输出应满足：

- `exam_result.total_score` 与成绩单总分一致，`class_rank` / `grade_rank` 正确；
- 每科 `full_score`、`score`、`class_rank`、`grade_rank` 正确；
- 各科之和等于总分；
- 重复执行后 `student / sys_user / course / exam_session / exam / score / exam_result` 行数不变（幂等）。

应用内验证（需后端 8080、前端 5173 已启动）：

```bash
# 学生登录（用户名=学号，密码 123456）
curl -s -X POST http://localhost:5173/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"HST2026001","password":"123456"}'

# 场次成绩网格（管理员 token，sessionId 从 /api/exams/sessions 获取）
curl -s -G http://localhost:5173/api/scores/session \
  --data-urlencode 'sessionId=4' \
  --data-urlencode 'className=高三12班' \
  -H "Authorization: Bearer <ADMIN_TOKEN>"

# 学生本人场次总分与排名
curl -s http://localhost:5173/api/scores/my/sessions \
  -H "Authorization: Bearer <STUDENT_TOKEN>"
```

浏览器打开 <http://localhost:5173>，管理员在「成绩录入」选择场次即可看到该行；学生登录后在「我的成绩」看到各科与趋势。

## 回滚

只撤销某个学生某场考试：

```sql
DELETE sc FROM score sc
JOIN exam e ON sc.exam_id = e.id
JOIN exam_session es ON e.session_id = es.id
JOIN student s ON sc.student_id = s.id
WHERE s.student_no = 'HST2026001'
  AND es.name = '2026年11月月考';

DELETE er FROM exam_result er
JOIN exam_session es ON er.session_id = es.id
JOIN student s ON er.student_id = s.id
WHERE s.student_no = 'HST2026001'
  AND es.name = '2026年11月月考';
```

整库恢复：

```bash
mysql -uroot < /tmp/score_db_backup_20261215_102445.sql
```

## 常见坑

- **Collation 不一致**：`schema.sql` 建表用 `DEFAULT CHARSET=utf8mb4`（MySQL 8 默认 `utf8mb4_0900_ai_ci`），临时表若继承库默认的 `utf8mb4_unicode_ci`，JOIN 会报 `Illegal mix of collations`。模板已显式声明排序规则；换库时先查：
  ```sql
  SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES
  WHERE TABLE_SCHEMA = 'score_db';
  ```
- **考试日期**：趋势图按 `exam_session.exam_date` 排序，日期要落在真实月份。
- **同名考试会合并**：不同学校/不同月份的考试不要复用同一个 `@exam_name`。
- **排名可以为空**：成绩单没有提供的班次/级次填 `NULL`，界面显示“—”，不要猜。
- **编辑考试组成会使汇总失效**：管理员在页面上把某门考试移到别的场次时，旧场次的 `exam_result` 会被删除，需要重新导入。
- **不要提交真实个人信息**：`imports/` 与原始成绩单图片包含学生姓名/分数，推送到公开仓库前先确认。

## 本次导入记录

- 学生：韩思彤（HST2026001 / 高三12班 / 高三），账号已开通

### 2026年11月月考（2026-11-30）

- 科目、分数与排名：语文 99/150（班31/级201）、数学 50/150（29/407）、英语 84.5/150（20/90）、历史 63/100（27/41）、地理 70/100（1/7）、思想政治 78/100（3/5）
- 总分：444.5，班级排名 10，年级排名 11
- 脚本：`imports/2026-11-月考-韩思彤.sql`

### 2026年10月月考（2026-10-31）

- 科目、分数与排名：语文 101/150（班33/级214）、数学 73/150（16/213）、英语 63.5/150（25/164）、历史 64/100（22/31）、地理 49/100（24/91）、思想政治 64/100（11/18）
- 总分：414.5，班级排名 18，年级排名未提供（NULL）
- 脚本：`imports/2026-10-月考-韩思彤.sql`
