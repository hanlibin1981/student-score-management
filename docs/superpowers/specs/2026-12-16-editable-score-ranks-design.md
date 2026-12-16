# 成绩录入：成绩与排名全量可编辑设计

日期：2026-12-16
状态：已确认，待实施

## 1. 背景

成绩录入页目前只能修改各科分数：

- 单科的班级排名/年级排名是只读小字（来自成绩单导入）。
- 总分、总分的班级/年级排名是只读展示。

需要支持教师/管理员直接在录入页修正：各科分数、各科排名、总分、总分排名。

## 2. 目标与非目标

### 目标

1. 科目单元格可同时编辑分数、班级排名、年级排名。
2. 管理员可编辑总分、总分的班级排名、年级排名。
3. 一次「保存成绩」在同一个事务里提交科目成绩与总分记录。
4. 留空表示清除该排名；总分留空时用本场次各科之和兜底。

### 非目标

- 不自动重算排名（仍以人工/导入值为准）。
- 不新增独立的排名维护页面。
- 教师不可修改总分与总分排名（跨课程数据，界面也不展示）。

## 3. 接口

### 3.1 扩展 `POST /api/scores/batch`

```json
{
  "items": [
    { "studentId": 1, "examId": 10, "score": 88.5, "classRank": 12, "gradeRank": 45 }
  ],
  "results": [
    { "studentId": 1, "sessionId": 4, "totalScore": 444.5, "classRank": 10, "gradeRank": 11 }
  ]
}
```

- `items`：必填、非空，行为不变；新增可选 `classRank`、`gradeRank`（≥1）。
- `results`：可选；仅管理员。字段 `studentId`、`sessionId` 必填，`totalScore`（≥0）、`classRank`、`gradeRank` 可选。
- 传 `null` 的排名/总分意为「清除/不提供」：
  - 科目排名 `null` → 清空该科排名。
  - 总分 `null` → 用该生本场次各科成绩之和；没有成绩则 400「缺少总分」。

### 3.2 错误

| 场景 | 状态码 | 提示 |
| --- | --- | --- |
| 教师传 `results` | 403 | 无权修改总分与排名 |
| 场次不存在 | 404 | 考试场次不存在 |
| 学生不存在 | 404 | 学生不存在 |
| 总分与成绩都缺失 | 400 | 缺少总分 |

## 4. 后端实现

### 4.1 DTO

- `ScoreItem` 增加 `Integer classRank`、`Integer gradeRank`（`@Min(1)`，允许 null）。
- 新增 `ScoreResultItem`：`Long studentId`、`Long sessionId`（`@NotNull`），`BigDecimal totalScore`（`@DecimalMin("0")`）、`Integer classRank`、`Integer gradeRank`（`@Min(1)`）。
- `ScoreBatchRequest` 增加 `@Valid List<ScoreResultItem> results`。

### 4.2 `ScoreService.saveBatch`

- 科目成绩 upsert 改用 `LambdaUpdateWrapper`，显式 `set` 分数与两个排名（含 null），避免 MyBatis-Plus `updateById` 忽略 null 导致无法清空。
- 新增私有方法 `saveResults(List<ScoreResultItem>)`：
  1. 非空时校验管理员身份，否则 403。
  2. 校验场次、学生存在。
  3. `total = item.totalScore ?? sumStudentSessionScores(studentId, sessionId)`；都为 null → 400。
  4. 按 `(studentId, sessionId)` upsert `exam_result`，同样用 `LambdaUpdateWrapper` 显式写排名。
- 整体仍在一个 `@Transactional` 内。

## 5. 前端实现

### 5.1 录入表格

- 科目列（min-width 200）：
  - 分数 `el-input-number`（原有）。
  - 下方并排两个 small 号 `el-input-number`：班排名、级排名（`min=1`，留空即 null）。
- 总分列：`el-input-number`（`min=0`，step 0.5），仅管理员可见。
- 班级排名 / 年级排名列：`el-input-number`（`min=1`），仅管理员可见。
- 教师端隐藏这三列（数据本来就是 null）。

### 5.2 工具函数（`utils/scoreSession.js`）

- `normalizeRankCells(rows, exams)`：保证每个可见科目都有 `{classRank, gradeRank}` 对象，供 `v-model` 绑定。
- `toScoreItems`：每项增加 `classRank`、`gradeRank`。
- `toResultItems(rows, sessionId)`：只输出「总分或任一总分排名有值」的行；空字符串归一为 null。

### 5.3 保存

```js
const items = toScoreItems(rows.value, exams.value)
const results = isAdmin.value ? toResultItems(rows.value, session.value.sessionId) : []
await scoreApi.saveBatch(items, results)
```

提示文案：有结果时 `已保存 3 条成绩、2 组总分排名`，否则 `已保存 3 条成绩`。

## 6. 测试

后端 `ScoreIT`：

1. `batchSaveStoresSubjectRanks`：保存分数+排名后 `score` 行排名正确。
2. `batchSaveClearsSubjectRanksWhenNull`：先有排名，再只传分数 → 排名被清空。
3. `adminBatchSavesTotalAndRanks`：`results` 创建 `exam_result`，矩阵返回新的总分/排名。
4. `resultTotalFallsBackToScoreSum`：`totalScore` 为 null 时用各科之和。
5. `teacherCannotSaveResults`：教师传 `results` → 403。
6. `resultWithoutTotalOrScoresRejected`：无总分无成绩 → 400「缺少总分」。

前端 Vitest：

- `normalizeRankCells`：补齐缺失单元格、保留已有值。
- `toScoreItems`：携带排名，空分数跳过（更新原有用例）。
- `toResultItems`：只输出有值的行、空串归一为 null。

## 7. 文档

- README「已知取舍」：把「总分与排名只信任成绩单导入值」改为「以最近一次导入或手工录入为准」。

## 8. 验收标准

- [ ] 科目单元格可编辑分数与两级排名，保存后刷新仍存在。
- [ ] 管理员可编辑总分与两级排名，保存后矩阵与「成绩分析」一致。
- [ ] 清空排名输入并保存后，排名变为空（显示占位符）。
- [ ] 教师界面不出现总分/总分排名列；教师传 `results` 被 403 拒绝。
- [ ] 后端测试、前端测试与构建全部通过。
