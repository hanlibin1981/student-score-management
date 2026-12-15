# 考试场次、总分与排名设计

日期：2026-12-15
状态：已确认，待实施

## 1. 背景

现有系统只存每科原始分，排名全部按库内数据实时计算，无法表达成绩单上的：

- 总分-得分
- 总分-班次（班级排名）
- 总分-级次（年级排名）
- 每科的班次/级次

同时，系统一直用 `exam.name` 隐式聚合“考试场次”，同名考试跨课程合并。这个隐式约定没有实体承载，无法挂载场次级的总分与排名。本次引入 `exam_session` 实体，把场次显式化。

## 2. 目标与非目标

### 目标

1. 用 `exam_session` 表示一场考试，`exam` 通过 `session_id` 归属场次。
2. 存储每名学生每场考试的总分、班级排名、年级排名（`exam_result`）。
3. 存储每名学生每科成绩的班级排名、年级排名（`score.class_rank` / `score.grade_rank`）。
4. 学生表增加 `grade_name`，作为年级排名的归属依据。
5. 在学生端、成绩录入、成绩分析三处展示总分与两级排名。
6. 升级成绩导入 SQL 模板，导入时一并写入总分与排名。

### 非目标

- 不按库内数据实时计算排名；排名只来自成绩单导入。
- 不做排名分布图、百分位、成绩单导出。
- 不引入学期/学年实体；场次名称仍然全局唯一。
- 不改变现有课程总评（百分制折算平均）与趋势图口径。

## 3. 数据模型

### 3.1 新增 `exam_session`

```sql
CREATE TABLE IF NOT EXISTS exam_session (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(50) NOT NULL UNIQUE,
    exam_date DATE,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_exam_session_date (exam_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

`name` 全局唯一：同名即同一场考试。这与现有“按名称聚合场次”的语义一致。不同学年复用同名考试会冲突，列入已知限制。

### 3.2 改造 `exam`

```sql
CREATE TABLE IF NOT EXISTS exam (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    session_id BIGINT NOT NULL,
    course_id BIGINT NOT NULL,
    full_score INT NOT NULL DEFAULT 100,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_exam_session_course (session_id, course_id),
    KEY idx_exam_course (course_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

删除 `exam.name`、`exam.exam_date`。名称与日期只在 `exam_session` 保存，避免双事实源。

### 3.3 新增 `exam_result`

```sql
CREATE TABLE IF NOT EXISTS exam_result (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    student_id BIGINT NOT NULL,
    session_id BIGINT NOT NULL,
    total_score DECIMAL(6,1) NOT NULL,
    class_rank INT,
    grade_rank INT,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_exam_result_student_session (student_id, session_id),
    KEY idx_exam_result_session (session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

- `total_score` 存储成绩单总分，导入值为权威值。
- `class_rank`、`grade_rank` 允许为空：没有导入排名时为空，界面显示“—”，不实时计算。
- 展示时若没有 `exam_result`，总分可用该场次各科分数之和兜底；排名不回退计算。

### 3.4 扩展列

```sql
ALTER TABLE score
    ADD COLUMN class_rank INT NULL,
    ADD COLUMN grade_rank INT NULL;

ALTER TABLE student
    ADD COLUMN grade_name VARCHAR(20) NULL AFTER class_name;
```

`student.grade_name` 示例：`高三`、`2026级`。

### 3.5 现有数据迁移

一次性迁移脚本：`backend/src/main/resources/db/migration/2026-12-15-exam-session.sql`。

步骤：

1. 备份数据库（`mysqldump`）。
2. 创建 `exam_session`。
3. 按现有 `exam.name` 去重生成场次，日期取同名的 `MIN(exam_date)`：
   ```sql
   INSERT INTO exam_session (name, exam_date)
   SELECT name, MIN(exam_date) FROM exam GROUP BY name;
   ```
4. `exam` 增加可空 `session_id`，按名称回填：
   ```sql
   UPDATE exam e JOIN exam_session es ON es.name = e.name
   SET e.session_id = es.id;
   ```
5. 校验不存在 `session_id IS NULL` 的考试后再：
   - 删除索引 `uk_exam_course_name`
   - 删除列 `name`、`exam_date`
   - 将 `session_id` 改为 `NOT NULL`
   - 增加唯一索引 `uk_exam_session_course (session_id, course_id)`
6. 创建 `exam_result`，扩展 `score`、`student`。
7. 回填已知班级的年级：
   ```sql
   UPDATE student SET grade_name = '高三' WHERE class_name = '高三1班' AND grade_name IS NULL;
   UPDATE student SET grade_name = '2026级' WHERE class_name = '软件工程2601' AND grade_name IS NULL;
   ```

`backend/src/main/resources/schema.sql` 与 `backend/src/test/resources/schema-test.sql` 同步为最终结构；新库不再需要迁移脚本。

## 4. 后端设计

### 4.1 实体与 Mapper

- 新增 `ExamSession` 实体、`ExamSessionMapper`。
- 新增 `ExamResult` 实体、`ExamResultMapper`。
- `Exam`：`name` / `examDate` 替换为 `sessionId`。
- `Score`：增加 `classRank`、`gradeRank`。
- `Student`：增加 `gradeName`。

### 4.2 考试场次服务

`ExamService`：

- `sessions()`：查询 `exam_session`，按 `exam_date`、`id` 排序。教师只返回自己课程下有考试的场次。
- `listByCourse(courseId)`：联表场次，返回 `ExamVO`（字段与现有 JSON 兼容：`id/courseId/name/examDate/fullScore`，新增 `sessionId`）。
- `create(request)`：按 `name` find-or-create `exam_session`；若名称已存在，更新 `exam_date` 为请求日期；再插入 `exam(session_id, course_id, full_score)`。同一场次同一课程重复创建返回 409。
- `update(id, request)`：允许改场次名称/日期与满分；改名时 find-or-create 新场次并重新挂载；旧场次若无考试则删除。
- `delete(id)`：删除该考试及其成绩；若场次已无考试，删除该场次的 `exam_result` 与场次本身。

### 4.3 成绩场次查询

`GET /api/scores/session?sessionId={id}&className={可选}`

响应：

```json
{
  "sessionId": 4,
  "examName": "2026年11月月考",
  "examDate": "2026-11-30",
  "exams": [
    {"examId": 10, "courseId": 5, "courseName": "语文",
     "examDate": "2026-11-30", "fullScore": 150}
  ],
  "rows": [
    {
      "studentId": 9, "studentNo": "HST2026001", "studentName": "韩思彤",
      "className": "高三1班",
      "scores": {"10": 99.0},
      "ranks": {"10": {"classRank": 31, "gradeRank": 201}},
      "totalScore": 444.5, "classRank": 10, "gradeRank": 11
    }
  ]
}
```

- `scores` 保持 `examId -> 分数`，供录入框双向绑定。
- `ranks` 为新增字段，键同为 `examId`。
- `totalScore`：优先取 `exam_result.total_score`；缺失时取该行各科分数之和；无任何分数时为 `null`。
- 教师仍只看到自己课程对应的考试列；场次总分/排名对教师隐藏（置空），避免跨课程泄露。

### 4.4 学生本人场次

`GET /api/scores/my/sessions`

```json
[
  {
    "sessionId": 4, "examName": "2026年11月月考", "examDate": "2026-11-30",
    "totalScore": 444.5, "classRank": 10, "gradeRank": 11,
    "subjects": [
      {"courseId": 5, "courseName": "语文", "score": 99.0, "fullScore": 150,
       "classRank": 31, "gradeRank": 201}
    ]
  }
]
```

只返回当前登录学生绑定的档案；按 `exam_date` 倒序。

### 4.5 分析页场次汇总

`GET /api/analysis/session-summary?sessionId={id}&className={可选}`

- 仅 `ADMIN`。跨课程总分不应暴露给只教单科的教师。
- 响应：
  ```json
  {
    "sessionId": 4, "examName": "2026年11月月考", "examDate": "2026-11-30",
    "stats": {"studentCount": 1, "avgTotal": 444.5, "maxTotal": 444.5, "minTotal": 444.5},
    "rows": [
      {"studentNo": "HST2026001", "name": "韩思彤", "className": "高三1班",
       "totalScore": 444.5, "classRank": 10, "gradeRank": 11}
    ]
  }
  ```
- 行按 `class_rank` 升序（空值排最后），再按学号。
- 总分规则同 4.3；排名缺失返回 `null`。
- `stats.studentCount` 为有总分的考生数（参考人数），没有成绩的学生不计入。
- 场次不存在返回 404。

### 4.6 学生档案

- `StudentRequest` 增加可选 `gradeName`。
- `StudentVO` 增加 `gradeName`。
- `StudentService.apply` 写入 `gradeName`。
- `DataInitializer` 为演示学生写入 `2026级`。

## 5. 前端设计

### 5.1 学生端「我的成绩」

新增卡片「考试总分与排名」：

- 顶部场次下拉（来自 `my/sessions`）。
- 三个指标：总分、班级排名、年级排名；缺失显示“—”。
- 下方明细表：科目、得分、满分、班级排名、年级排名。
- 保留原有「课程总评与排名」和「历次考试趋势」卡片。

### 5.2 管理员「成绩录入」

- 场次下拉改用 `session.id`，调用 `scoreApi.session(sessionId, className)`。
- 表格新增三列：总分、班级排名、年级排名。
- 每个科目单元格：录入框下方小字 `班 31 · 级 201`；无排名时不显示。
- 保存逻辑不变（仍提交 `examId + score`）。

### 5.3 成绩分析

新增 Tab「总分与排名」：

- 场次下拉（`examApi.sessions()`）。
- 统计区：参考人数、平均总分、最高总分、最低总分。
- 表格：学号、姓名、班级、总分、班级排名、年级排名；缺失显示“—”。

### 5.4 学生管理

- 列表新增「年级」列。
- 新增/编辑表单增加「年级」输入框（可选）。

### 5.5 API 客户端

```js
examApi.sessions()                       // [{id,name,examDate}]
scoreApi.session(sessionId, className)
scoreApi.mySessions()
analysisApi.sessionSummary(sessionId, className)
```

移除按 `examName` 查询场次的调用。

## 6. 导入流程升级

`scripts/score-import/import-score.sql`：

- 新增参数：`@grade_name`、`@total_score`、`@class_rank`、`@grade_rank`。
- 临时表新增：每科 `class_rank`、`grade_rank`。
- 写入顺序：
  1. upsert `student`（含 `grade_name`）
  2. upsert 登录账号
  3. upsert `course`
  4. upsert `exam_session`（`name` 唯一）
  5. upsert `exam`（`session_id + course_id` 唯一）
  6. upsert `score`（含每科排名）
  7. upsert `exam_result`（含总分与总排名）
- 幂等键：`student_no`、`course_code`、`exam_session.name`、`(session_id, course_id)`、`(student_id, exam_id)`、`(student_id, session_id)`。

韩思彤 / 2026年11月月考的排名数据：

| 科目 | 得分 | 满分 | 班级排名 | 年级排名 |
|---|---:|---:|---:|---:|
| 语文 | 99 | 150 | 31 | 201 |
| 数学 | 50 | 150 | 29 | 407 |
| 英语 | 84.5 | 150 | 20 | 90 |
| 历史 | 63 | 100 | 27 | 41 |
| 地理 | 70 | 100 | 1 | 7 |
| 思想政治 | 78 | 100 | 3 | 5 |
| **总分** | **444.5** | — | **10** | **11** |

迁移后重跑 `imports/2026-11-月考-韩思彤.sql`，并更新 `scripts/score-import/README.md`、`.claude/skills/score-import/SKILL.md`。

## 7. 错误处理

- 场次不存在：404「考试场次不存在」。
- 同一场次同一课程重复创建考试：409「该场次下已存在该课程考试」。
- 无权限访问场次汇总：403。
- 学生未绑定档案：404「当前账号未绑定学生档案」。
- 排名字段为空：正常返回 `null`，前端显示“—”。

## 8. 测试

### 后端

更新并新增：

- `ExamIT`：场次创建、同名复用、同场次同课程冲突、改名/删除清理。
- `ScoreIT`：场次查询按 `sessionId`；总分与排名返回；缺失时总分兜底、排名为空；教师看不到跨课程总分。
- `AnalysisIT`：`session-summary` 管理员可访问、教师 403、空场次行为。
- `StudentIT`：`gradeName` 新增/更新/查询。
- 迁移脚本：在真实 MySQL 上手动验证（备份 → 迁移 → 启动 → 查询）。

### 前端

- `scoreSession` 工具测试保持通过。
- 新增排名格式化工具测试（`null → "—"`）。
- `npm run build` 通过。

### 端到端

1. 备份并执行迁移。
2. 重启后端，确认启动与数据库探测正常。
3. 重跑韩思彤导入脚本。
4. 学生登录验证 `my/sessions`。
5. 管理员验证场次表格与分析页。
6. 浏览器截图三个页面。

## 9. 已知限制

- 场次名称全局唯一；不同学年同名考试会冲突。
- 排名只信任导入值，系统不计算；没有导入的场次排名为空。
- 教师端不展示场次总分与年级排名（跨课程数据）。
- 迁移删除 `exam.name/exam_date`，不可逆，必须提前备份。

## 10. 验收标准

- [ ] 数据库存在 `exam_session`、`exam_result`，`exam` 通过 `session_id` 归属场次。
- [ ] `score` 有每科班级/年级排名，`student` 有 `grade_name`。
- [ ] 韩思彤场次返回总分 444.5、班次 10、级次 11，6 科排名与成绩单一致。
- [ ] 学生端、成绩录入、成绩分析三处都能看到总分与排名，缺失显示“—”。
- [ ] 导入脚本可重复执行，行数不变。
- [ ] 后端测试、前端测试与构建全部通过。
