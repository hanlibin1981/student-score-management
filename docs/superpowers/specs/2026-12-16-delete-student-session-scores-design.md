# 成绩录入：删除学生场次成绩设计

日期：2026-12-16
状态：已确认，待实施

## 1. 背景

成绩录入页按「学生 × 科目」矩阵展示一个考试场次的成绩，只能录入与保存，无法删除：

- 后端已有 `DELETE /api/scores/{id}`，但矩阵接口 `GET /api/scores/session` 不返回 `score.id`，前端拿不到 id，接口实际不可用。
- 录错整场考试、学生缺考、导入错误时，没有清理入口，只能手工改库。
- 场次总分与排名存在 `exam_result`（`student_id + session_id` 唯一），与 `score` 是两张表，单条删除无法保证一致。

本次在成绩录入页增加「删除该学生在本场次的成绩」能力。

## 2. 目标与非目标

### 目标

1. 管理员、教师都能在成绩录入页删除某名学生在本场次的成绩。
2. 管理员删除整行：该生本场次全部科目的 `score` + 对应的 `exam_result`。
3. 教师删除只影响自己任教课程的 `score`，不触碰他人课程与 `exam_result`。
4. 删除前二次确认，删除后刷新矩阵。

### 非目标

- 不做单科单元格清空（用户明确选择整行删除）。
- 不重算任何排名：`score.class_rank/grade_rank`、`exam_result.class_rank/grade_rank` 仍只信任成绩单导入值。
- 不改前端矩阵接口的返回结构（不下发 `scoreId`）。
- 不删除学生档案本身，也不删除考试成绩为空的名单行。

## 3. 接口设计

```http
DELETE /api/scores/session/{sessionId}/student/{studentId}
Authorization: Bearer <token>
```

- 权限：`@PreAuthorize("hasAnyRole('ADMIN','TEACHER')")`，与成绩录入其他接口一致。
- 成功响应：

```json
{
  "code": 0,
  "message": "ok",
  "data": { "scoreCount": 3, "totalRemoved": true }
}
```

- 新增 VO：`ScoreDeleteResultVO(int scoreCount, boolean totalRemoved)`（record，与现有 VO 风格一致）。
  - `scoreCount`：删除的科目成绩条数。
  - `totalRemoved`：是否同时删除了场次总分/排名记录；教师调用恒为 `false`。

## 4. 服务层逻辑与权限

`ScoreService.deleteStudentSessionScores(Long sessionId, Long studentId)`，`@Transactional`：

1. 校验 `exam_session` 存在，否则 404「考试场次不存在」。
2. 校验学生存在，否则 404「学生不存在」。
3. 查询该场次全部 `exam`；加载对应 `Course` 后过滤出当前用户可操作的考试：
   - 管理员：全部考试。
   - 教师：仅 `course.teacherId == 当前用户` 的考试。
   - 教师过滤结果为空且场次下存在考试：403「无权删除该学生成绩」；场次本身没有考试时不报 403，按"没有成绩"处理。
4. 删除 `score`：`student_id = ? AND exam_id IN (可操作 examIds)`。
5. 仅管理员：删除 `exam_result`：`student_id = ? AND session_id = ?`。
6. 若 `scoreCount == 0` 且未删除 `exam_result`：404「该学生在本场次没有成绩」。
7. 返回 `ScoreDeleteResultVO`。

实现要点：

- 把 `sessionScores` 中「按角色过滤可操作考试」的逻辑抽成私有方法复用，避免录入页与删除接口的权限口径分叉：

```java
private List<Exam> accessibleExams(List<Exam> exams, Map<Long, Course> courses)
```

- 删除使用 `LambdaQueryWrapper` 批量删除，不逐条查询。无需新增 Mapper 方法。
- 不删除 `exam` 或课程成绩之外的任何数据；不引入级联删除。

## 5. 前端设计

### 5.1 API 封装

```js
scoreApi.removeStudentSession: (sessionId, studentId) =>
  request.delete(`/scores/session/${sessionId}/student/${studentId}`)
```

### 5.2 成绩录入页（`Scores.vue`）

- 表格最右侧新增 fixed 列「操作」（宽度 100）。
- 删除按钮：`<el-button link type="danger">删除</el-button>`，管理员与教师均可见。
- 显示条件：该行在当前可见科目中有任一成绩，或（管理员）该行有总分记录。两者都为空的行不显示按钮，避免无意义的 404 提示。
- 点击后 `ElMessageBox.confirm`，文案按角色区分：
  - 管理员：`确定删除「{姓名}」在「{场次}」的全部成绩吗？该学生的总分与排名记录会一并删除，且不可恢复。`
  - 教师：`确定删除「{姓名}」在「{场次}」由你任教科目的成绩吗？其他课程与总分记录不受影响。`
- 用户取消时静默返回（`try/catch` 只吞掉弹窗取消，不吞接口错误）。
- 确认后调用接口，成功提示按返回值拼装：
  - 有成绩且有总分记录：`已删除 3 条成绩及总分记录`
  - 只有成绩：`已删除 3 条成绩`
  - 只有总分记录：`已删除总分记录`
- 删除期间 `deleting` 为 `true`，按钮禁用，防止重复提交。
- 完成后 `loadRows()` 刷新；被删学生仍在名单中，各科为空、总分显示「—」。

## 6. 错误处理

| 场景 | 状态码 | 提示 |
| --- | --- | --- |
| 场次不存在 | 404 | 考试场次不存在 |
| 学生不存在 | 404 | 学生不存在 |
| 教师无可操作课程 | 403 | 无权删除该学生成绩 |
| 无任何可删数据 | 404 | 该学生在本场次没有成绩 |
| 学生角色调用 | 403 | 无权限执行该操作（方法级鉴权） |
| 未登录 | 401 | 未登录或登录已过期 |

失败时前端由统一 `request` 拦截器弹出后端 `message`，页面数据保持不变。

## 7. 测试

先写测试（RED），再实现（GREEN）。

### 7.1 后端集成测试（`ScoreIT`，H2）

1. `adminDeletesStudentSessionScores`：管理员删除后，该生本场次全部 `score` 消失，其他学生成绩不受影响，`scoreCount` 等于科目数。
2. `adminDeleteAlsoRemovesExamResult`：删除后该生 `exam_result` 不存在，`totalRemoved=true`。
3. `teacherDeleteOnlyRemovesOwnCourseScores`：教师 1 删除后，自己课程成绩消失、教师 2 课程成绩仍在、`exam_result` 仍在、`totalRemoved=false`。
4. `studentCannotDeleteStudentSessionScores`：学生调用 403。
5. `deleteWithoutScoresReturnsNotFound`：无成绩时 404。
6. `deleteUnknownSessionReturnsNotFound`：场次不存在时 404。
7. `adminDeleteTotalOnlyRow`：仅有 `exam_result`、无科目成绩时删除成功，`scoreCount=0`、`totalRemoved=true`。
8. `adminDeleteOnSessionWithoutExamsReturnsNotFound`：场次下没有考试时返回 404，而不是 403。
9. `teacherCannotDeleteSessionWithNoAccessibleCourse`：场次有考试但没有本人任教的课程时返回 403。

### 7.2 前端

- 无新增纯函数逻辑；`npm test`、`npm run build` 通过。
- 浏览器实操：管理员登录删除一行并确认矩阵刷新；教师登录删除一行，确认其他科目成绩仍在。

### 7.3 端到端

1. 后端重启，确认启动正常。
2. Vue 页面管理员删除一条测试成绩 → 刷新后该行科目清空、总分「—」。
3. 直接调用接口验证教师越权场景返回 403。

## 8. 已知限制

- 教师删除后，`exam_result` 中的旧总分/排名仍存在，可能与该生当前可见科目之和不一致。这是有意的：`exam_result` 是跨课程聚合，教师无权修改；管理员可删除整行来清理。
- 排名不重算，其他学生的排名不会因本次删除而变化。
- 没有撤销/审计日志；删除不可恢复，依赖确认弹窗防误触。

## 9. 修订（2026-12-16 晚）：名单语义

实施后确认：删除的目标是「该学生本场次的考试记录」，删除成功后该学生应从**本场次名单**中消失，而不是留一行空成绩。

### 9.1 名单来源

`GET /api/scores/session` 的 `rows` 改为只包含**本场次有记录的学生**：

- 管理员：本场次任一科目有 `score`，或存在 `exam_result`。
- 教师：本场次自己任教课程下任一科目有 `score`；不读取 `exam_result`。
- 没有记录的学生不再返回；`className` 过滤、按学号排序保持不变。
- 场次没有任何记录时返回空 `rows`（`exams` 照常返回）。

### 9.2 录入入口

名单缩小后，新场次没有行可录。成绩录入页工具栏新增「添加学生」：

- 点击后调用 `GET /api/students?page=1&size=1000`，排除已在表格中的学生。
- 弹窗内多选（可搜索学号/姓名）→ 确认后把这些学生作为空行追加到当前表格。
- 录入分数后点「保存成绩」，`score` 落库，刷新后学生正式出现在名单里。

### 9.3 删除后的前端行为

- 删除成功后**不再整表刷新**，直接从本地 `rows` 移除该行：该行立即消失，且不会冲掉其他行未保存的录入。
- 刷新页面后名单来自后端，被删学生不再出现。

### 9.4 新增测试

后端 `ScoreIT`：

- `sessionWithoutRecordsReturnsEmptyRows`：新建空场次 → `rows` 为空。
- `sessionListsStudentAfterScoreSaved`：批量保存一名学生成绩 → 名单只含该学生。
- `sessionIncludesTotalOnlyStudentForAdmin`：只有 `exam_result` 的学生，管理员看得到，教师看不到。
- `teacherRosterExcludesStudentsWithoutOwnCourseScores`：学生只保留大学英语成绩时，教师 1 名单不含该生，管理员名单含该生。

前端：

- `appendStudentRows(rows, students, ids)` 纯函数：追加空行、跳过已存在、不改动原数组。

## 10. 验收标准

- [ ] `DELETE /api/scores/session/{sessionId}/student/{studentId}` 可用，返回 `scoreCount` 与 `totalRemoved`。
- [ ] 管理员删除整行：全部科目成绩与 `exam_result` 一并删除。
- [ ] 教师删除：仅自己课程成绩删除，他人课程与 `exam_result` 保留。
- [ ] 学生调用返回 403；空数据与不存在的场次返回 404。
- [ ] 成绩录入页出现「操作 / 删除」列，带确认弹窗，删除后矩阵刷新。
- [ ] `./mvnw test`、`npm test`、`npm run build` 全部通过。
- [ ] README 接口表补充新接口。
- [ ] 删除后该学生从本场次名单消失，刷新后仍不出现。
- [ ] 新场次可通过「添加学生」加入学生并录入成绩。
