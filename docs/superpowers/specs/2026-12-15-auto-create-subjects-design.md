# 导入时自动创建缺失科目设计

日期：2026-12-15
状态：已确认，待实施

## 1. 背景

成绩单图片导入目前只识别场次里已有的科目；如果图片科目不在该场次（例如「期中考试」只有高等数学/数据结构/大学英语，而成绩单是语文/数学/英语/历史/地理/思想政治），这些科目会显示“未匹配”并被跳过。

本次改为：

- 场次缺少的科目自动加入场次；
- 如果系统里已有同名课程，复用该课程，只新增当前场次的考试；
- 如果系统里没有同名课程，自动创建课程；
- 满分优先沿用该科目历史考试的满分，没有历史则默认 100；
- 识别阶段只读，确认导入时才创建课程/考试。

## 2. 目标与非目标

### 目标

- 管理员导入图片时，不再因为场次缺科目而无法导入。
- 同名课程复用，避免重复建课导致统计分散。
- 自动创建的考试满分与历史口径一致（如语文 150）。
- 预览中可编辑自动创建科目的满分和分数。
- 确认导入一个事务内完成课程/考试创建、成绩写入。

### 非目标

- 不自动创建学生或考试场次。
- 不自动分配任课教师（`teacher_id` 留空）。
- 不修改已有考试的满分。
- 不改变现有手工录入流程。

## 3. 识别阶段（analyze）

### 3.1 匹配顺序

对每个识别出的科目：

1. 场次内已有该课程（归一化名称匹配）→ `matched=true`、`autoCreate=false`，沿用现有 `examId/fullScore`。
2. 场次内没有，但系统里存在同名课程 → `matched=false`、`autoCreate=true`：
   - `courseId` = 该全局课程 id；
   - `examId=null`；
   - `fullScore` = 该课程最近一次考试的 `full_score`；没有历史考试则为 100。
3. 系统里也没有同名课程 → `matched=false`、`autoCreate=true`：
   - `courseId=null`；
   - `examId=null`；
   - `fullScore=100`。

课程名归一化沿用现有规则：去空格、去括号内容、去“得分”后缀、首尾连字符清理、政治/思政 → 思想政治。

### 3.2 响应变化

`ImportSubjectVO` 增加 `autoCreate` 字段：

```json
{
  "courseName": "语文",
  "courseId": 5,
  "examId": null,
  "fullScore": 150,
  "score": 99,
  "classRank": 31,
  "gradeRank": 201,
  "matched": false,
  "autoCreate": true
}
```

`warnings` 把“以下科目未在场次中找到”改为：

```
以下科目将自动创建并加入场次：语文、数学、英语、历史、地理、思想政治
```

## 4. 确认导入（confirm）

### 4.1 请求变化

`ScoreImportSubjectRequest`：

- `courseId` 可空；
- 新增 `courseName`（可空）；
- 新增 `fullScore`（可空）；
- `score` 仍必填；
- `classRank/gradeRank` 可空。

规则：

- `courseId` 非空：以它为准，课程必须存在。
- `courseId` 为空：`courseName` 必填；按归一化名称查找全局课程，找不到则创建。
- 同一行内按**解析后的 courseId** 去重；重复报“同一科目重复”。

### 4.2 课程解析/创建

新增 `findOrCreateCourse(String name)`：

1. 归一化名称；
2. 在全局课程中查找同名课程，找到则复用；
3. 找不到则创建：
   - `course_code = "AUTO_" + SHA-256(归一化名称) 前 12 位十六进制`（17 字符）；
   - `name` = 归一化后的课程名（去括号、去“得分”后缀、去首尾连字符，保证与匹配口径一致）；
   - `semester`、`teacher_id`、`credit` 留空；
   - 插入并加入本次内存索引；新课程会出现在课程管理中，可后续补充教师和学期。

同名课程有多个时，按 `id` 升序取第一个（保持稳定）。

### 4.3 考试解析/创建

新增 `findOrCreateExam(sessionId, courseId, requestedFullScore)`：

1. 查询 `(session_id, course_id)`；
2. 存在则直接使用，校验用考试自身的 `full_score`；
3. 不存在则创建：
   - `full_score = requestedFullScore != null && > 0 ? requestedFullScore : 100`；
   - 插入 `exam`。

> 已有考试的满分不会被请求值覆盖。

### 4.4 成绩写入

- `score` 按 `(student_id, exam_id)` upsert，写分数与两级排名；
- `exam_result` 按 `(student_id, session_id)` upsert，写总分与总排名；
- 总分缺失时用各科之和；
- 整批一个事务；任一行失败全部回滚。

### 4.5 响应变化

`ScoreImportResultVO` 增加：

```json
{"importedRows": 1, "importedScores": 6,
 "createdCourses": 0, "createdExams": 6, "sessionIds": [2]}
```

- `createdCourses`：本次新创建的课程数；
- `createdExams`：本次新创建的考试数。

## 5. 前端

### 5.1 预览

- 状态标签：`匹配` / `将自动创建`。
- `autoCreate` 行的满分改为可编辑 `el-input-number`（默认值来自后端推断）。
- `autoCreate` 行的分数/排名输入启用（原来 `!matched` 会禁用）。
- 警告文案使用后端 `warnings`。

### 5.2 工具

`frontend/src/utils/scoreImport.js`：

- `remapSubjects(result, sessionDetail)`：
  - 新场次有该课程 → `matched=true`、`autoCreate=false`；
  - 新场次没有 → `matched=false`、`autoCreate=true`，保留原 `courseId/fullScore`（没有则 `courseId=null`、`fullScore=100`）。
- `validateResult(result)`：
  - `matched` 或 `autoCreate` 的科目都参与校验；
  - `autoCreate` 且 `courseId` 为空时，`courseName` 必须存在；
  - 满分必须 >0，分数 0..满分。
- `buildConfirmRows(results)`：
  - 包含 `matched || autoCreate` 的科目；
  - 发送 `courseId`、`courseName`、`score`、`fullScore`、排名。

### 5.3 成绩录入页

- 导入完成后刷新场次/表格；新增的科目列会出现在当前场次的成绩表格中。
- 其他学生这些新科目的成绩为空，管理员可后续手工补录。

## 6. 测试

### 后端

- `ScoreImportIT` 新增：
  - analyze：场次缺语文、全局有语文课程 → `autoCreate=true`、复用课程、满分取历史 150；
  - confirm：`autoCreate` 科目 → 创建考试、写入成绩；已有课程不被重复创建；
  - confirm：全新科目（如“物理”）→ 创建课程（`AUTO_` 前缀）与考试，写入成绩；
  - 已有考试时忽略请求满分，使用考试自身满分校验；
  - 重复科目（政治 + 思想政治）被拒绝。
- 现有 101 个测试保持通过。

### 前端

- `scoreImport.test.js` 增加：
  - `remapSubjects` 保留 autoCreate 信息；
  - `validateResult` 校验 autoCreate 满分；
  - `buildConfirmRows` 包含 autoCreate 科目。
- `npm run build` 通过。

### 手动

- 用合成成绩单（测试学生 + 语文/数学/英语）导入到没有这些科目的场次（如期中考试），确认：
  - 预览显示“将自动创建”；
  - 确认后场次新增科目列与成绩；
  - 不产生重复课程。

## 7. 已知限制与风险

- 自动创建课程没有任课教师和学期信息，需要管理员后续维护。
- 同名课程有多个时按 id 取第一个，可能与期望的课程不一致；可在课程管理中合并。
- 自动创建的考试满分来自历史最近一次考试；历史口径变化时需要预览中手动调整。
- 自动新增科目会让场次列变多；其他学生这些科目为空。
- 课程代码使用名称哈希，重名课程不会重复创建；哈希冲突概率极低，冲突时报错。

## 8. 验收标准

- [ ] 场次缺少图片中的科目时，预览显示“将自动创建”，不再标红跳过。
- [ ] 同名课程被复用，不产生重复课程。
- [ ] 自动创建考试的满分优先取该科历史满分，否则 100。
- [ ] 确认导入后场次新增科目列与成绩，`score`/`exam_result` 正确。
- [ ] 全新科目会创建课程（`AUTO_` 代码）和考试。
- [ ] 已有考试的满分不被请求值覆盖。
- [ ] 后端新增测试、现有测试、前端测试与构建全部通过。
