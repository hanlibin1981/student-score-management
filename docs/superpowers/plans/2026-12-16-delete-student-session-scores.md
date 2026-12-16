# 成绩录入：删除学生场次成绩 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在成绩录入页增加「删除某学生在本场次的成绩」：管理员删除整行（科目成绩 + 总分记录），教师只删除自己任教科目的成绩。

**Architecture:** 后端新增一个行级删除接口 `DELETE /api/scores/session/{sessionId}/student/{studentId}`，在 `ScoreService` 内按角色过滤可操作考试后批量删除，管理员额外删除 `exam_result`；前端在矩阵表格右侧加「删除」列，复用 `ElMessageBox.confirm` + 刷新模式。

**Tech Stack:** Java 25、Spring Boot 4、MyBatis-Plus、JUnit 5 + MockMvc + H2、Vue 3 + Element Plus、Vitest。

---

## 文件结构

| 文件 | 动作 | 职责 |
| --- | --- | --- |
| `backend/src/main/java/com/score/vo/ScoreDeleteResultVO.java` | 新建 | 删除结果：`scoreCount`、`totalRemoved` |
| `backend/src/main/java/com/score/service/ScoreService.java` | 修改 | 抽取可操作考试过滤，新增 `deleteStudentSessionScores` |
| `backend/src/main/java/com/score/controller/ScoreController.java` | 修改 | 暴露行级删除接口 |
| `backend/src/test/java/com/score/ScoreIT.java` | 修改 | 9 个集成测试 |
| `frontend/src/utils/scoreSession.js` | 修改 | 新增 `rowHasAnyScore`、`deleteSuccessMessage` 纯函数 |
| `frontend/src/utils/scoreSession.test.js` | 修改 | 纯函数测试 |
| `frontend/src/api/index.js` | 修改 | `scoreApi.removeStudentSession` |
| `frontend/src/views/Scores.vue` | 修改 | 删除列、确认弹窗、刷新 |
| `README.md` | 修改 | 接口表与已知取舍 |

---

### Task 1: 后端失败测试

**Files:**
- Modify: `backend/src/test/java/com/score/ScoreIT.java`

- [ ] **Step 1: 补充 import 与测试辅助方法**

在 `ScoreIT.java` 顶部的 import 区加入：

```java
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
```

在 `midtermId()` 方法后加入：

```java
    private List<Long> sessionExamIds(Long sessionId) {
        return examMapper.selectList(new LambdaQueryWrapper<Exam>()
                        .eq(Exam::getSessionId, sessionId))
                .stream().map(Exam::getId).toList();
    }

    private ExamResult examResult(Long studentId, Long sessionId, String total) {
        ExamResult result = new ExamResult();
        result.setStudentId(studentId);
        result.setSessionId(sessionId);
        result.setTotalScore(new BigDecimal(total));
        result.setClassRank(10);
        result.setGradeRank(11);
        return result;
    }
```

- [ ] **Step 2: 追加 9 个测试（放在 `batchSaveUpdatesExistingScore` 之前）**

```java
    @Test
    void adminDeletesAllScoresOfStudentInSession() throws Exception {
        Student student = student("2026001");
        Student other = student("2026002");
        List<Long> examIds = sessionExamIds(midtermId());

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scoreCount").value(examIds.size()))
                .andExpect(jsonPath("$.data.totalRemoved").value(false));

        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .in(Score::getExamId, examIds))).isZero();
        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, other.getId())
                .in(Score::getExamId, examIds))).isEqualTo(examIds.size());
    }

    @Test
    void adminDeleteAlsoRemovesExamResult() throws Exception {
        Student student = student("2026001");
        examResultMapper.insert(examResult(student.getId(), midtermId(), "444.5"));

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scoreCount").value(3))
                .andExpect(jsonPath("$.data.totalRemoved").value(true));

        assertThat(examResultMapper.selectCount(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()))).isZero();
    }

    @Test
    void teacherDeleteOnlyRemovesOwnCourseScores() throws Exception {
        Student student = student("2026001");
        Exam english = exam("大学英语", "期中考试");
        examResultMapper.insert(examResult(student.getId(), midtermId(), "444.5"));

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student.getId())
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scoreCount").value(2))
                .andExpect(jsonPath("$.data.totalRemoved").value(false));

        assertThat(scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, english.getId()))).isNotNull();
        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .in(Score::getExamId, sessionExamIds(midtermId())))).isEqualTo(1);
        assertThat(examResultMapper.selectCount(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()))).isEqualTo(1);
    }

    @Test
    void studentCannotDeleteStudentSessionScores() throws Exception {
        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student("2026001").getId())
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void deleteUnknownSessionReturnsNotFound() throws Exception {
        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        999999L, student("2026001").getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("考试场次不存在"));
    }

    @Test
    void adminDeleteWithoutScoresReturnsNotFound() throws Exception {
        ExamSession fresh = new ExamSession();
        fresh.setName("无成绩场次");
        examSessionMapper.insert(fresh);

        Exam newExam = new Exam();
        newExam.setSessionId(fresh.getId());
        newExam.setCourseId(courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "大学英语")).getId());
        newExam.setFullScore(100);
        examMapper.insert(newExam);

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        fresh.getId(), student("2026001").getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("该学生在本场次没有成绩"));
    }

    @Test
    void adminDeleteOnSessionWithoutExamsReturnsNotFound() throws Exception {
        ExamSession empty = new ExamSession();
        empty.setName("空场次");
        examSessionMapper.insert(empty);

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        empty.getId(), student("2026001").getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("该学生在本场次没有成绩"));
    }

    @Test
    void teacherCannotDeleteSessionWithNoAccessibleCourse() throws Exception {
        ExamSession englishOnly = new ExamSession();
        englishOnly.setName("英语单独场次");
        examSessionMapper.insert(englishOnly);

        Exam englishExam = new Exam();
        englishExam.setSessionId(englishOnly.getId());
        englishExam.setCourseId(courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "大学英语")).getId());
        englishExam.setFullScore(100);
        examMapper.insert(englishExam);

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        englishOnly.getId(), student("2026001").getId())
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权删除该学生成绩"));
    }

    @Test
    void adminDeleteTotalOnlyRow() throws Exception {
        Student student = student("2026001");
        List<Long> examIds = sessionExamIds(midtermId());
        scoreMapper.delete(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .in(Score::getExamId, examIds));
        examResultMapper.insert(examResult(student.getId(), midtermId(), "444.5"));

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scoreCount").value(0))
                .andExpect(jsonPath("$.data.totalRemoved").value(true));

        assertThat(examResultMapper.selectCount(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()))).isZero();
    }
```

- [ ] **Step 3: 运行测试，确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ScoreIT`

Expected: 编译通过，9 个新测试失败（接口不存在，返回 404 或 405，`scoreCount`/`totalRemoved` 为 null）。

- [ ] **Step 4: 不提交**

测试此时是红的，按 TDD 与 Task 2 的实现一起提交。

---

### Task 2: 后端实现

**Files:**
- Create: `backend/src/main/java/com/score/vo/ScoreDeleteResultVO.java`
- Modify: `backend/src/main/java/com/score/service/ScoreService.java`
- Modify: `backend/src/main/java/com/score/controller/ScoreController.java`

- [ ] **Step 1: 新建结果 VO**

`backend/src/main/java/com/score/vo/ScoreDeleteResultVO.java`：

```java
package com.score.vo;

public record ScoreDeleteResultVO(int scoreCount, boolean totalRemoved) {
}
```

- [ ] **Step 2: 抽取可操作考试过滤（`ScoreService`）**

把 `sessionScores` 中的这段：

```java
        Map<Long, Course> courses = courseMapper.selectBatchIds(
                        exams.stream().map(Exam::getCourseId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(Course::getId, Function.identity()));

        boolean admin = SecurityUtils.isAdmin();
        Long currentUserId = admin ? null : SecurityUtils.currentUserId();
        List<Exam> accessibleExams = exams.stream()
                .filter(exam -> courses.containsKey(exam.getCourseId()))
                .filter(exam -> admin || Objects.equals(
                        courses.get(exam.getCourseId()).getTeacherId(), currentUserId))
                .toList();
```

替换为：

```java
        Map<Long, Course> courses = coursesOf(exams);
        boolean admin = SecurityUtils.isAdmin();
        List<Exam> accessibleExams = accessibleExams(exams, courses);
```

在 `sessionScores` 方法之后新增两个私有方法：

```java
    private Map<Long, Course> coursesOf(List<Exam> exams) {
        List<Long> courseIds = exams.stream().map(Exam::getCourseId).distinct().toList();
        if (courseIds.isEmpty()) {
            return Map.of();
        }
        return courseMapper.selectBatchIds(courseIds).stream()
                .collect(Collectors.toMap(Course::getId, Function.identity()));
    }

    private List<Exam> accessibleExams(List<Exam> exams, Map<Long, Course> courses) {
        boolean admin = SecurityUtils.isAdmin();
        Long currentUserId = admin ? null : SecurityUtils.currentUserId();
        return exams.stream()
                .filter(exam -> courses.containsKey(exam.getCourseId()))
                .filter(exam -> admin || Objects.equals(
                        courses.get(exam.getCourseId()).getTeacherId(), currentUserId))
                .toList();
    }
```

- [ ] **Step 3: 新增删除方法（`ScoreService`，放在现有 `delete(Long id)` 之后）**

```java
    /**
     * 删除某学生在某场次的成绩。管理员删除全部科目成绩与场次总分记录；
     * 教师只删除自己任教课程的科目成绩，不触碰 exam_result。
     */
    @Transactional
    public ScoreDeleteResultVO deleteStudentSessionScores(Long sessionId, Long studentId) {
        ExamSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw BusinessException.notFound("考试场次不存在");
        }
        if (studentMapper.selectById(studentId) == null) {
            throw BusinessException.notFound("学生不存在");
        }

        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, sessionId));
        List<Exam> accessible = accessibleExams(exams, coursesOf(exams));
        boolean admin = SecurityUtils.isAdmin();
        if (!admin && accessible.isEmpty() && !exams.isEmpty()) {
            throw BusinessException.forbidden("无权删除该学生成绩");
        }

        int scoreCount = 0;
        if (!accessible.isEmpty()) {
            scoreCount = scoreMapper.delete(new LambdaQueryWrapper<Score>()
                    .eq(Score::getStudentId, studentId)
                    .in(Score::getExamId,
                            accessible.stream().map(Exam::getId).toList()));
        }
        boolean totalRemoved = admin && examResultMapper.delete(
                new LambdaQueryWrapper<ExamResult>()
                        .eq(ExamResult::getStudentId, studentId)
                        .eq(ExamResult::getSessionId, sessionId)) > 0;

        if (scoreCount == 0 && !totalRemoved) {
            throw BusinessException.notFound("该学生在本场次没有成绩");
        }
        return new ScoreDeleteResultVO(scoreCount, totalRemoved);
    }
```

在 `ScoreService` 的 import 区加入：

```java
import com.score.vo.ScoreDeleteResultVO;
```

同时在 `ScoreController` 顶部加入同一 import：

```java
import com.score.vo.ScoreDeleteResultVO;
```

- [ ] **Step 4: 暴露接口（`ScoreController`，放在现有 `delete` 方法之后）**

```java
    @DeleteMapping("/session/{sessionId}/student/{studentId}")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<ScoreDeleteResultVO> deleteStudentSessionScores(
            @PathVariable Long sessionId,
            @PathVariable Long studentId) {
        return Result.ok(scoreService.deleteStudentSessionScores(sessionId, studentId));
    }
```

- [ ] **Step 5: 运行测试，确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ScoreIT`

Expected: `BUILD SUCCESS`，`ScoreIT` 全部测试通过（含原有 24 个 + 新增 9 个）。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/score/vo/ScoreDeleteResultVO.java \
        backend/src/main/java/com/score/service/ScoreService.java \
        backend/src/main/java/com/score/controller/ScoreController.java \
        backend/src/test/java/com/score/ScoreIT.java
git commit -m "feat: delete a student's scores in one exam session"
```

---

### Task 3: 前端纯函数（TDD）

**Files:**
- Modify: `frontend/src/utils/scoreSession.js`
- Test: `frontend/src/utils/scoreSession.test.js`

- [ ] **Step 1: 先写失败测试**

在 `frontend/src/utils/scoreSession.test.js` 顶部改为：

```js
import { describe, expect, it } from 'vitest'
import { deleteSuccessMessage, rowHasAnyScore, toScoreItems } from './scoreSession'
```

在文件末尾追加：

```js
describe('rowHasAnyScore', () => {
  const exams = [{ examId: 1 }, { examId: 2 }]

  it('is true when any visible subject has a score', () => {
    expect(rowHasAnyScore({ scores: { 1: null, 2: 0 } }, exams)).toBe(true)
  })

  it('is false when every visible subject is empty', () => {
    expect(rowHasAnyScore({ scores: {} }, exams)).toBe(false)
    expect(rowHasAnyScore({}, exams)).toBe(false)
    expect(rowHasAnyScore({ scores: { 1: '', 2: undefined } }, exams)).toBe(false)
  })

  it('ignores subjects outside the visible columns', () => {
    expect(rowHasAnyScore({ scores: { 3: 90 } }, exams)).toBe(false)
  })
})

describe('deleteSuccessMessage', () => {
  it('mentions both when scores and total were removed', () => {
    expect(deleteSuccessMessage({ scoreCount: 3, totalRemoved: true }))
      .toBe('已删除 3 条成绩及总分记录')
  })

  it('mentions only scores', () => {
    expect(deleteSuccessMessage({ scoreCount: 2, totalRemoved: false }))
      .toBe('已删除 2 条成绩')
  })

  it('mentions the total record only', () => {
    expect(deleteSuccessMessage({ scoreCount: 0, totalRemoved: true }))
      .toBe('已删除总分记录')
  })

  it('handles a missing payload', () => {
    expect(deleteSuccessMessage(null)).toBe('没有删除任何成绩')
  })
})
```

- [ ] **Step 2: 运行测试，确认失败**

Run: `cd frontend && npm test -- src/utils/scoreSession.test.js`

Expected: FAIL，报 `does not provide an export named 'rowHasAnyScore'`（或 `deleteSuccessMessage`）。

- [ ] **Step 3: 实现纯函数**

在 `frontend/src/utils/scoreSession.js` 末尾追加：

```js
/**
 * Whether a matrix row has at least one score in the visible subject columns.
 * @param {{ scores?: Record<string, number|null> }} row
 * @param {Array<{ examId: number }>} exams
 * @returns {boolean}
 */
export function rowHasAnyScore(row, exams) {
  return exams.some(exam => {
    const value = row.scores?.[exam.examId]
    return value !== null && value !== undefined && value !== ''
  })
}

/**
 * Build the toast shown after deleting a student's scores in one session.
 * @param {{ scoreCount?: number, totalRemoved?: boolean } | null | undefined} result
 * @returns {string}
 */
export function deleteSuccessMessage(result) {
  const scoreCount = result?.scoreCount ?? 0
  const totalRemoved = Boolean(result?.totalRemoved)
  if (scoreCount > 0 && totalRemoved) {
    return `已删除 ${scoreCount} 条成绩及总分记录`
  }
  if (scoreCount > 0) {
    return `已删除 ${scoreCount} 条成绩`
  }
  return totalRemoved ? '已删除总分记录' : '没有删除任何成绩'
}
```

- [ ] **Step 4: 运行测试，确认通过**

Run: `cd frontend && npm test -- src/utils/scoreSession.test.js`

Expected: PASS，7 个测试（3 个 `toScoreItems` + 3 个 `rowHasAnyScore` + 4 个 `deleteSuccessMessage`）。

- [ ] **Step 5: 提交**

```bash
git add frontend/src/utils/scoreSession.js frontend/src/utils/scoreSession.test.js
git commit -m "feat: add score row delete helpers"
```

---

### Task 4: 前端页面接入

**Files:**
- Modify: `frontend/src/api/index.js`
- Modify: `frontend/src/views/Scores.vue`

- [ ] **Step 1: 新增 API 封装**

在 `frontend/src/api/index.js` 的 `scoreApi` 中，`saveBatch` 之后加入：

```js
  removeStudentSession: (sessionId, studentId) =>
    request.delete(`/scores/session/${sessionId}/student/${studentId}`),
```

- [ ] **Step 2: 表格新增删除列（`Scores.vue`，放在「年级排名」列之后、`</el-table>` 之前）**

```html
      <el-table-column label="操作" width="100" fixed="right">
        <template #default="{ row }">
          <el-button v-if="canDelete(row)" link type="danger"
                     :loading="deletingStudentId === row.studentId"
                     :disabled="deletingStudentId !== null"
                     @click="removeRow(row)">
            删除
          </el-button>
        </template>
      </el-table-column>
```

- [ ] **Step 3: 脚本接入**

把 `Scores.vue` 的 import 区改为：

```js
import { ElMessage, ElMessageBox } from 'element-plus'
import { examApi, scoreApi } from '../api'
import { deleteSuccessMessage, rowHasAnyScore, toScoreItems } from '../utils/scoreSession'
```

在 `const saving = ref(false)` 之后加入：

```js
const deletingStudentId = ref(null)
```

在 `save()` 函数之前加入：

```js
function canDelete(row) {
  return rowHasAnyScore(row, exams.value) || (isAdmin.value && row.totalScore != null)
}

async function removeRow(row) {
  const message = isAdmin.value
    ? `确定删除「${row.studentName}」在「${session.value.examName}」的全部成绩吗？该学生的总分与排名记录会一并删除，且不可恢复。`
    : `确定删除「${row.studentName}」在「${session.value.examName}」由你任教科目的成绩吗？其他课程与总分记录不受影响。`
  try {
    await ElMessageBox.confirm(message, '警告', { type: 'warning' })
  } catch {
    return
  }
  deletingStudentId.value = row.studentId
  try {
    const result = await scoreApi.removeStudentSession(sessionId.value, row.studentId)
    ElMessage.success(deleteSuccessMessage(result))
    await loadRows()
  } finally {
    deletingStudentId.value = null
  }
}
```

- [ ] **Step 4: 构建校验**

Run: `cd frontend && npm run build`

Expected: `✓ built`，无未使用变量或语法错误。

- [ ] **Step 5: 提交**

```bash
git add frontend/src/api/index.js frontend/src/views/Scores.vue
git commit -m "feat: add delete action to score entry table"
```

---

### Task 5: 文档更新

**Files:**
- Modify: `README.md`

- [ ] **Step 1: 接口表新增一行**

在 `README.md` 的「主要接口」表中，`POST /api/scores/import/confirm` 之前插入：

```markdown
| DELETE | /api/scores/session/{sessionId}/student/{studentId} | 删除学生本场次成绩（管理员含总分记录，教师仅本人课程） |
```

- [ ] **Step 2: 已知取舍补一条**

在「已知取舍」列表末尾追加：

```markdown
- 删除学生场次成绩时，教师只删除自己课程的科目成绩，`exam_result` 的旧总分与排名保留；需要一并清理时由管理员删除整行。
```

- [ ] **Step 3: 提交**

```bash
git add README.md
git commit -m "docs: document score delete endpoint"
```

---

### Task 6: 全量验证与端到端

**Files:** 无代码改动

- [ ] **Step 1: 后端全量测试**

Run: `cd backend && ./mvnw -q test`

Expected: `BUILD SUCCESS`，所有 IT/单元测试通过（H2，不依赖 MySQL）。

- [ ] **Step 2: 前端测试与构建**

Run: `cd frontend && npm test && npm run build`

Expected: Vitest 全部通过；构建成功。

- [ ] **Step 3: 重启后端**

```bash
lsof -ti tcp:8080 | xargs -r kill
cd backend && ./mvnw spring-boot:run > /tmp/score-backend.log 2>&1 &
```

Expected: 日志出现 `Started ScoreApplication` 与「已存在且已完成初始化，跳过初始化」。

- [ ] **Step 4: 接口级往返验证（不改动演示数据）**

```bash
python3 - <<'PY'
import json, urllib.request
BASE = 'http://localhost:8080/api'

def call(method, path, token=None, body=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header('Content-Type', 'application/json')
    if token:
        req.add_header('Authorization', 'Bearer ' + token)
    data = json.dumps(body).encode() if body is not None else None
    with urllib.request.urlopen(req, data) as resp:
        return json.load(resp)

admin = call('POST', '/auth/login', body={'username': 'admin', 'password': '123456'})['data']['token']
sessions = call('GET', '/exams/sessions', admin)['data']
sid = next(s['id'] for s in sessions if s['name'] == '期末考试')
matrix = call('GET', f'/scores/session?sessionId={sid}', admin)['data']
row = next(r for r in matrix['rows'] if r['studentNo'] == '2026001')
items = [{'studentId': row['studentId'], 'examId': int(exam_id), 'score': score}
         for exam_id, score in row['scores'].items()]
print('before:', items)
print('delete:', call('DELETE', f"/scores/session/{sid}/student/{row['studentId']}", admin))
after = call('GET', f'/scores/session?sessionId={sid}', admin)['data']
restored_row = next(r for r in after['rows'] if r['studentNo'] == '2026001')
print('after delete:', restored_row['scores'], restored_row['totalScore'])
call('POST', '/scores/batch', admin, {'items': items})
check = call('GET', f'/scores/session?sessionId={sid}', admin)['data']
print('restored:', next(r for r in check['rows'] if r['studentNo'] == '2026001')['scores'])
PY
```

Expected：`delete:` 输出 `{'code': 0, ..., 'data': {'scoreCount': 3, 'totalRemoved': False}}`；`after delete:` 为空字典且总分 `None`；`restored:` 与 `before` 的分数一致。

- [ ] **Step 5: 权限负向验证**

```bash
STUDENT_TOKEN=$(curl -s -X POST http://localhost:8080/api/auth/login -H 'Content-Type: application/json' -d '{"username":"2026001","password":"123456"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')
curl -s -o /dev/null -w "student delete -> %{http_code}\n" -X DELETE http://localhost:8080/api/scores/session/1/student/9 -H "Authorization: Bearer $STUDENT_TOKEN"
ADMIN_TOKEN=$(curl -s -X POST http://localhost:8080/api/auth/login -H 'Content-Type: application/json' -d '{"username":"admin","password":"123456"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')
curl -s -X DELETE http://localhost:8080/api/scores/session/999999/student/9 -H "Authorization: Bearer $ADMIN_TOKEN"
```

Expected：第一行输出 `student delete -> 403`；第二条返回 `{"code":404,...}` 且 `message` 为「考试场次不存在」。

- [ ] **Step 6: 浏览器实操**

1. 打开 http://localhost:5173 ，用 `admin / 123456` 登录 → 成绩录入 → 选「期末考试」。
2. 任选一行，点「删除」→ 确认弹窗出现 → 取消，数据不变。
3. 再次点「删除」→ 确认 → 提示「已删除 3 条成绩」，该行各科清空、总分「—」、删除按钮消失。
4. 刷新页面，确认删除结果持久化。
5. 退出，用 `teacher1 / 123456` 登录 → 成绩录入 → 选「期末考试」：只有「高等数学」「数据结构」两列；删除某行后两列清空、按钮消失。
6. 用 Task 6 Step 4 的脚本把演示数据补回。

Expected：以上行为全部符合；控制台无报错。

- [ ] **Step 7: 如全部通过，无需额外提交**

验证不产生代码改动；若发现偏差，回到对应 Task 修复后重新验证。

---

## 自检记录

- **Spec 覆盖**：接口契约（Task 2）、服务逻辑与权限（Task 2）、前端交互（Task 3/4）、错误处理（Task 1/2 测试）、测试（Task 1/3/6）、README（Task 5）均有对应任务。
- **占位符**：无 TBD/TODO；每个代码步骤都是完整代码。
- **类型一致性**：`ScoreDeleteResultVO(scoreCount, totalRemoved)` 在 Service、Controller、前端 `deleteSuccessMessage`、测试断言中字段名一致；`removeStudentSession(sessionId, studentId)` 在 API 封装与页面调用中参数顺序一致。
