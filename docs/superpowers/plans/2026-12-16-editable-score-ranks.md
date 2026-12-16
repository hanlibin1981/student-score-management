# 成绩与排名全量可编辑 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 成绩录入页支持编辑各科分数与排名、总分与总分排名，并在一次保存中提交。

**Architecture:** 扩展 `POST /api/scores/batch` 的 DTO（items 增加排名、新增 results），Service 用 `LambdaUpdateWrapper` 显式写入可空字段；前端在科目单元格内嵌排名输入、总分与总分排名改为输入框（仅管理员），保存时一次性提交。

**Tech Stack:** Java 25、Spring Boot 4、MyBatis-Plus、JUnit 5 + MockMvc + H2、Vue 3 + Element Plus、Vitest。

---

## 文件结构

| 文件 | 动作 |
| --- | --- |
| `backend/src/main/java/com/score/dto/ScoreItem.java` | 增加 `classRank`、`gradeRank` |
| `backend/src/main/java/com/score/dto/ScoreResultItem.java` | 新建 |
| `backend/src/main/java/com/score/dto/ScoreBatchRequest.java` | 增加 `results` |
| `backend/src/main/java/com/score/service/ScoreService.java` | upsert 写入排名；新增 `saveResults`、`sumStudentSessionScores` |
| `backend/src/test/java/com/score/ScoreIT.java` | 6 个新测试 |
| `frontend/src/utils/scoreSession.js` | 新增 `normalizeRankCells`、`toResultItems`；扩展 `toScoreItems` |
| `frontend/src/utils/scoreSession.test.js` | 更新/新增用例 |
| `frontend/src/api/index.js` | `saveBatch(items, results)` |
| `frontend/src/views/Scores.vue` | 排名/总分输入框、保存逻辑 |
| `README.md` | 已知取舍措辞 |

---

### Task 1: 后端失败测试

**Files:** Modify `backend/src/test/java/com/score/ScoreIT.java`

- [ ] 在 `batchSaveUpdatesExistingScore` 前追加 6 个测试：

```java
    @Test
    void batchSaveStoresSubjectRanks() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        Student student = student("2026001");

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[{"studentId":%d,"examId":%d,"score":95,
                                "classRank":2,"gradeRank":8}]}"""
                                .formatted(student.getId(), exam.getId())))
                .andExpect(status().isOk());

        Score saved = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        assertThat(saved.getClassRank()).isEqualTo(2);
        assertThat(saved.getGradeRank()).isEqualTo(8);
    }

    @Test
    void batchSaveClearsSubjectRanksWhenNull() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        Student student = student("2026001");
        Score existing = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        existing.setClassRank(3);
        existing.setGradeRank(9);
        scoreMapper.updateById(existing);

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody(student.getId(), exam.getId(), "91")))
                .andExpect(status().isOk());

        Score saved = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        assertThat(saved.getClassRank()).isNull();
        assertThat(saved.getGradeRank()).isNull();
    }

    @Test
    void adminBatchSavesTotalAndRanks() throws Exception {
        Student student = student("2026001");

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[],"results":[{"studentId":%d,"sessionId":%d,
                                "totalScore":444.5,"classRank":10,"gradeRank":11}]}"""
                                .formatted(student.getId(), midtermId())))
                .andExpect(status().isOk());

        ExamResult result = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()));
        assertThat(result.getTotalScore()).isEqualByComparingTo("444.5");
        assertThat(result.getClassRank()).isEqualTo(10);

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].totalScore").value(444.5))
                .andExpect(jsonPath("$.data.rows[0].classRank").value(10));
    }
```

```java
    @Test
    void resultTotalFallsBackToScoreSum() throws Exception {
        Student student = student("2026001");
        BigDecimal sum = scoreMapper.selectList(new LambdaQueryWrapper<Score>()
                        .eq(Score::getStudentId, student.getId())
                        .in(Score::getExamId, sessionExamIds(midtermId())))
                .stream().map(Score::getScore).reduce(BigDecimal.ZERO, BigDecimal::add);

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[],"results":[{"studentId":%d,"sessionId":%d,
                                "classRank":10}]}"""
                                .formatted(student.getId(), midtermId())))
                .andExpect(status().isOk());

        ExamResult result = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()));
        assertThat(result.getTotalScore()).isEqualByComparingTo(sum);
    }

    @Test
    void teacherCannotSaveResults() throws Exception {
        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + teacher1Token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[],"results":[{"studentId":1,"sessionId":%d,
                                "totalScore":400}]}"""
                                .formatted(midtermId())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权修改总分与排名"));
    }

    @Test
    void resultWithoutTotalOrScoresRejected() throws Exception {
        ExamSession fresh = session("总分缺失场次");
        Exam newExam = createExam("大学英语", fresh.getId());

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[],"results":[{"studentId":%d,"sessionId":%d,
                                "classRank":5}]}"""
                                .formatted(student("2026001").getId(), fresh.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("缺少总分"));
        assertThat(newExam.getId()).isNotNull();
    }
```

- [ ] 运行 `cd backend && ./mvnw -q test -Dtest=ScoreIT`，确认新测试失败（DTO 缺字段 → 分数/排名断言失败或 400）。

---

### Task 2: 后端实现

**Files:** `ScoreItem.java`、新建 `ScoreResultItem.java`、`ScoreBatchRequest.java`、`ScoreService.java`

- [ ] `ScoreItem` 增加：

```java
    @Min(value = 1, message = "班级排名不能小于 1")
    private Integer classRank;

    @Min(value = 1, message = "年级排名不能小于 1")
    private Integer gradeRank;
```

（import `jakarta.validation.constraints.Min`）

- [ ] 新建 `ScoreResultItem`：

```java
package com.score.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ScoreResultItem {
    @NotNull(message = "学生不能为空")
    private Long studentId;

    @NotNull(message = "考试场次不能为空")
    private Long sessionId;

    @DecimalMin(value = "0", message = "总分不能为负数")
    private BigDecimal totalScore;

    @Min(value = 1, message = "班级排名不能小于 1")
    private Integer classRank;

    @Min(value = 1, message = "年级排名不能小于 1")
    private Integer gradeRank;
}
```

- [ ] `ScoreBatchRequest` 增加：

```java
    @Valid
    private List<ScoreResultItem> results;
```

- [ ] `ScoreService.saveBatch` 中 upsert 改为显式写排名：

```java
            if (existing != null) {
                scoreMapper.update(null, new LambdaUpdateWrapper<Score>()
                        .eq(Score::getId, existing.getId())
                        .set(Score::getScore, item.getScore())
                        .set(Score::getClassRank, item.getClassRank())
                        .set(Score::getGradeRank, item.getGradeRank())
                        .set(Score::getUpdatedAt, LocalDateTime.now()));
            } else {
                Score score = new Score();
                score.setStudentId(item.getStudentId());
                score.setExamId(item.getExamId());
                score.setScore(item.getScore());
                score.setClassRank(item.getClassRank());
                score.setGradeRank(item.getGradeRank());
                score.setUpdatedAt(LocalDateTime.now());
                scoreMapper.insert(score);
            }
```

并在 `items` 循环后调用 `saveResults(request.getResults());`。

- [ ] 新增私有方法：

```java
    private void saveResults(List<ScoreResultItem> results) {
        if (results == null || results.isEmpty()) {
            return;
        }
        if (!SecurityUtils.isAdmin()) {
            throw BusinessException.forbidden("无权修改总分与排名");
        }
        for (ScoreResultItem item : results) {
            if (sessionMapper.selectById(item.getSessionId()) == null) {
                throw BusinessException.notFound("考试场次不存在");
            }
            if (studentMapper.selectById(item.getStudentId()) == null) {
                throw BusinessException.notFound("学生不存在");
            }
            BigDecimal total = item.getTotalScore() != null ? item.getTotalScore()
                    : sumStudentSessionScores(item.getStudentId(), item.getSessionId());
            if (total == null) {
                throw new BusinessException("缺少总分");
            }
            ExamResult existing = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
                    .eq(ExamResult::getStudentId, item.getStudentId())
                    .eq(ExamResult::getSessionId, item.getSessionId()));
            if (existing == null) {
                ExamResult result = new ExamResult();
                result.setStudentId(item.getStudentId());
                result.setSessionId(item.getSessionId());
                result.setTotalScore(total);
                result.setClassRank(item.getClassRank());
                result.setGradeRank(item.getGradeRank());
                result.setCreatedAt(LocalDateTime.now());
                result.setUpdatedAt(LocalDateTime.now());
                examResultMapper.insert(result);
            } else {
                examResultMapper.update(null, new LambdaUpdateWrapper<ExamResult>()
                        .eq(ExamResult::getId, existing.getId())
                        .set(ExamResult::getTotalScore, total)
                        .set(ExamResult::getClassRank, item.getClassRank())
                        .set(ExamResult::getGradeRank, item.getGradeRank())
                        .set(ExamResult::getUpdatedAt, LocalDateTime.now()));
            }
        }
    }

    private BigDecimal sumStudentSessionScores(Long studentId, Long sessionId) {
        List<Long> examIds = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                        .eq(Exam::getSessionId, sessionId))
                .stream().map(Exam::getId).toList();
        if (examIds.isEmpty()) {
            return null;
        }
        List<Score> scores = scoreMapper.selectList(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, studentId)
                .in(Score::getExamId, examIds));
        if (scores.isEmpty()) {
            return null;
        }
        return scores.stream().map(Score::getScore)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
```

（import `com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper`、`com.score.dto.ScoreResultItem`）

- [ ] `items` 空校验调整：允许「只有 results」的请求：

```java
        List<ScoreItem> items = request.getItems() == null ? List.of() : request.getItems();
        boolean hasResults = request.getResults() != null && !request.getResults().isEmpty();
        if (items.isEmpty() && !hasResults) {
            throw new BusinessException("没有需要保存的成绩");
        }
```

同时把 `ScoreBatchRequest.items` 的 `@NotEmpty` 改为 `@Valid`（可空）。

- [ ] 运行 `./mvnw -q test -Dtest=ScoreIT`，确认全绿。

---

### Task 3: 前端纯函数

**Files:** `frontend/src/utils/scoreSession.js`、`.test.js`

- [ ] 测试先行：更新 `toScoreItems` 断言加入 `classRank: null, gradeRank: null`；新增：

```js
describe('normalizeRankCells', () => {
  const exams = [{ examId: 1 }, { examId: 2 }]

  it('fills missing rank cells for every visible exam', () => {
    expect(normalizeRankCells([{ studentId: 9 }], exams)).toEqual([
      { studentId: 9, ranks: { 1: { classRank: null, gradeRank: null }, 2: { classRank: null, gradeRank: null } } }
    ])
  })

  it('keeps existing ranks', () => {
    const rows = [{ studentId: 9, ranks: { 1: { classRank: 3, gradeRank: 8 } } }]
    expect(normalizeRankCells(rows, exams)[0].ranks[1]).toEqual({ classRank: 3, gradeRank: 8 })
  })
})

describe('toResultItems', () => {
  it('keeps rows with a total or any total rank', () => {
    expect(toResultItems([
      { studentId: 1, totalScore: 400, classRank: null, gradeRank: null },
      { studentId: 2, totalScore: null, classRank: 5, gradeRank: null },
      { studentId: 3, totalScore: null, classRank: null, gradeRank: null }
    ], 7)).toEqual([
      { studentId: 1, sessionId: 7, totalScore: 400, classRank: null, gradeRank: null },
      { studentId: 2, sessionId: 7, totalScore: null, classRank: 5, gradeRank: null }
    ])
  })

  it('normalizes empty strings to null', () => {
    expect(toResultItems([{ studentId: 1, totalScore: '', classRank: '', gradeRank: 3 }], 7))
      .toEqual([{ studentId: 1, sessionId: 7, totalScore: null, classRank: null, gradeRank: 3 }])
  })
})
```

- [ ] 实现：

```js
export function normalizeRankCells(rows, exams) {
  return rows.map(row => {
    const ranks = { ...(row.ranks ?? {}) }
    for (const exam of exams) {
      const rank = ranks[exam.examId]
      ranks[exam.examId] = {
        classRank: rank?.classRank ?? null,
        gradeRank: rank?.gradeRank ?? null
      }
    }
    return { ...row, ranks }
  })
}

export function toResultItems(rows, sessionId) {
  const normalize = value => (value === '' || value === undefined ? null : value)
  return rows
    .map(row => ({
      studentId: row.studentId,
      sessionId,
      totalScore: normalize(row.totalScore),
      classRank: normalize(row.classRank),
      gradeRank: normalize(row.gradeRank)
    }))
    .filter(item => item.totalScore !== null || item.classRank !== null || item.gradeRank !== null)
}
```

`toScoreItems` 的 map 改为：

```js
      .map(exam => ({
        studentId: row.studentId,
        examId: exam.examId,
        score: row.scores?.[exam.examId],
        classRank: row.ranks?.[exam.examId]?.classRank ?? null,
        gradeRank: row.ranks?.[exam.examId]?.gradeRank ?? null
      }))
```

---

### Task 4: 前端页面

**Files:** `frontend/src/api/index.js`、`frontend/src/views/Scores.vue`

- [ ] API：

```js
  saveBatch: (items, results) => request.post('/scores/batch', { items, results }),
```

- [ ] 科目单元格：

```html
        <template #default="{ row }">
          <el-input-number v-model="row.scores[exam.examId]" :min="0" :max="exam.fullScore"
                           :step="0.5" controls-position="right" style="width: 130px" />
          <div class="subject-ranks">
            <el-input-number v-model="row.ranks[exam.examId].classRank" :min="1" :step="1"
                             size="small" controls-position="right" placeholder="班排名"
                             style="width: 84px" />
            <el-input-number v-model="row.ranks[exam.examId].gradeRank" :min="1" :step="1"
                             size="small" controls-position="right" placeholder="级排名"
                             style="width: 84px" />
          </div>
        </template>
```

- [ ] 总分/排名列（替换原只读三列）：

```html
      <el-table-column v-if="isAdmin" label="总分" width="120">
        <template #default="{ row }">
          <el-input-number v-model="row.totalScore" :min="0" :step="0.5"
                           controls-position="right" style="width: 96px" />
        </template>
      </el-table-column>
      <el-table-column v-if="isAdmin" label="班级排名" width="110">
        <template #default="{ row }">
          <el-input-number v-model="row.classRank" :min="1" :step="1"
                           controls-position="right" style="width: 88px" />
        </template>
      </el-table-column>
      <el-table-column v-if="isAdmin" label="年级排名" width="110">
        <template #default="{ row }">
          <el-input-number v-model="row.gradeRank" :min="1" :step="1"
                           controls-position="right" style="width: 88px" />
        </template>
      </el-table-column>
```

- [ ] 加载与添加学生时补齐排名单元格：

```js
      rows: normalizeRankCells((data.rows ?? []).map(row => ({
        ...row,
        scores: row.scores ?? {}
      })), data.exams ?? [])
```

```js
  session.value = {
    ...session.value,
    rows: normalizeRankCells(
      appendStudentRows(rows.value, addCandidates.value, addIds.value),
      exams.value)
  }
```

- [ ] 保存：

```js
  const items = toScoreItems(rows.value, exams.value)
  if (!items.length && !results.length) { ... }
  const results = isAdmin.value ? toResultItems(rows.value, session.value.sessionId) : []
  ...
  await scoreApi.saveBatch(items, results)
  ElMessage.success(results.length
    ? `已保存 ${items.length} 条成绩、${results.length} 组总分排名`
    : `已保存 ${items.length} 条成绩`)
```

- [ ] 样式：`.subject-ranks { display: flex; gap: 4px; margin-top: 4px; }`；删除 `.subject-rank` 与 `formatRank` 相关代码。

---

### Task 5: 文档与验证

- [ ] README「已知取舍」：

```markdown
- 总分与排名以最近一次导入或手工录入为准，系统不会自动重算。
```

- [ ] 全量验证：`./mvnw test`、`npm test`、`npm run build`。
- [ ] 浏览器实操：改一科分数+排名、改总分+排名 → 保存 → 刷新确认；清空排名 → 保存 → 刷新确认清空；教师端确认无总分列、科目排名可改。
- [ ] 提交并合并。
