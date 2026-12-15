# 导入时自动创建缺失科目 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 导入成绩单图片时，场次中不存在的科目自动复用/创建课程，并在当前场次创建考试后写入成绩。

**Architecture:** 识别阶段只读：为缺失科目解析全局同名课程并推断满分，返回 `autoCreate=true`；确认阶段在一个事务内按需创建课程（`AUTO_` + 名称哈希代码）、创建场次考试，并 upsert 成绩与总分。

**Tech Stack:** Java 25 / Spring Boot 4.2 / MyBatis-Plus / Vue 3 / Element Plus / Vitest

---

## 文件结构

### 后端

- Modify: `backend/src/main/java/com/score/vo/ImportSubjectVO.java`
- Modify: `backend/src/main/java/com/score/dto/ScoreImportSubjectRequest.java`
- Modify: `backend/src/main/java/com/score/vo/ScoreImportResultVO.java`
- Modify: `backend/src/main/java/com/score/service/ScoreImportService.java`
- Modify: `backend/src/test/java/com/score/ScoreImportIT.java`

### 前端

- Modify: `frontend/src/utils/scoreImport.js`
- Modify: `frontend/src/utils/scoreImport.test.js`
- Modify: `frontend/src/components/ScoreImageImportDialog.vue`

---

## Task 1: 识别阶段返回 autoCreate

**Files:**
- Modify: `backend/src/main/java/com/score/vo/ImportSubjectVO.java`
- Modify: `backend/src/main/java/com/score/service/ScoreImportService.java`
- Modify: `backend/src/test/java/com/score/ScoreImportIT.java`

- [ ] **Step 1: 扩展 ImportSubjectVO**

```java
public record ImportSubjectVO(String courseName, Long courseId, Long examId, Integer fullScore,
                              BigDecimal score, Integer classRank, Integer gradeRank,
                              boolean matched, boolean autoCreate) {
}
```

- [ ] **Step 2: 写失败的测试**

在 `ScoreImportIT` 补充 import：`static org.hamcrest.Matchers.nullValue`（`Course`、`Exam`、`ExamSession` 等已存在）。

增加：

```java
@Test
void analyzeMarksMissingSubjectForAutoCreateWithExistingCourseAndFullScore() throws Exception {
    Course chinese = new Course();
    chinese.setCourseCode("CHN201");
    chinese.setName("语文");
    courseMapper.insert(chinese);
    ExamSession first = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "第一次月考"));
    Exam chineseExam = new Exam();
    chineseExam.setSessionId(first.getId());
    chineseExam.setCourseId(chinese.getId());
    chineseExam.setFullScore(150);
    examMapper.insert(chineseExam);

    ParsedScoreSheet sheet = new ParsedScoreSheet("张伟", "期中考试",
            List.of(new ParsedSubject("语文", new BigDecimal("99"), 31, 201)),
            new BigDecimal("99"), 12, 45);
    when(analyzer.analyze(any(), eq("image/png"))).thenReturn(Optional.of(sheet));

    mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                    .header("Authorization", "Bearer " + adminToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.subjects[0].matched").value(false))
            .andExpect(jsonPath("$.data.subjects[0].autoCreate").value(true))
            .andExpect(jsonPath("$.data.subjects[0].courseId").value(chinese.getId()))
            .andExpect(jsonPath("$.data.subjects[0].fullScore").value(150));
}

@Test
void analyzeMarksUnknownSubjectWithDefaultFullScore() throws Exception {
    ParsedScoreSheet sheet = new ParsedScoreSheet("张伟", "期中考试",
            List.of(new ParsedSubject("物理", new BigDecimal("80"), null, null)),
            new BigDecimal("80"), null, null);
    when(analyzer.analyze(any(), eq("image/png"))).thenReturn(Optional.of(sheet));

    mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                    .header("Authorization", "Bearer " + adminToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.subjects[0].autoCreate").value(true))
            .andExpect(jsonPath("$.data.subjects[0].courseId").value(nullValue()))
            .andExpect(jsonPath("$.data.subjects[0].fullScore").value(100));
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ScoreImportIT test`

Expected: 编译失败（`autoCreate` 不存在）。

- [ ] **Step 4: 修改 ScoreImportService.analyze**

在 `analyze` 中增加：

```java
Map<String, Course> globalCourses = loadGlobalCourseIndex();
BigDecimal importedSum = BigDecimal.ZERO;
int importedCount = 0;
List<String> autoCreated = new ArrayList<>();
```

把未匹配科目分支改为：

```java
Course global = globalCourses.get(normalizeCourseName(subject.courseName()));
Integer inferredFullScore = global == null ? 100 : inferFullScore(global.getId());
autoCreated.add(subject.courseName());
subjects.add(new ImportSubjectVO(subject.courseName(),
        global == null ? null : global.getId(), null, inferredFullScore,
        subject.score(), subject.classRank(), subject.gradeRank(), false, true));
if (subject.score() != null) {
    importedSum = importedSum.add(subject.score());
    importedCount++;
}
```

把 `matchedSum/matchedCount/unmatched` 替换为 `importedSum/importedCount/autoCreated`；警告改为：

```java
if (!autoCreated.isEmpty()) {
    warnings.add("以下科目将自动创建并加入场次：" + String.join("、", autoCreated));
}
```

总分之和不一致判断使用 `importedCount > 0 && parsed.totalScore().compareTo(importedSum) != 0`。

增加方法：

```java
private Map<String, Course> loadGlobalCourseIndex() {
    Map<String, Course> index = new LinkedHashMap<>();
    for (Course course : courseMapper.selectList(new LambdaQueryWrapper<Course>()
            .orderByAsc(Course::getId))) {
        index.putIfAbsent(normalizeCourseName(course.getName()), course);
    }
    return index;
}

private Integer inferFullScore(Long courseId) {
    List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
            .eq(Exam::getCourseId, courseId)
            .orderByDesc(Exam::getId));
    return exams.isEmpty() || exams.get(0).getFullScore() == null
            ? 100 : exams.get(0).getFullScore();
}
```

匹配到的科目构造 `new ImportSubjectVO(..., true, false)`。

- [ ] **Step 5: 运行测试**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ScoreImportIT test`

Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/score/vo/ImportSubjectVO.java \
        backend/src/main/java/com/score/service/ScoreImportService.java \
        backend/src/test/java/com/score/ScoreImportIT.java
git commit -m "feat: mark missing subjects for auto creation"
```

---

## Task 2: 确认阶段自动创建课程/考试

**Files:**
- Modify: `backend/src/main/java/com/score/dto/ScoreImportSubjectRequest.java`
- Modify: `backend/src/main/java/com/score/vo/ScoreImportResultVO.java`
- Modify: `backend/src/main/java/com/score/service/ScoreImportService.java`
- Modify: `backend/src/test/java/com/score/ScoreImportIT.java`

- [ ] **Step 1: 扩展 DTO / 结果 VO**

`ScoreImportSubjectRequest`：

```java
@Data
public class ScoreImportSubjectRequest {
    private Long courseId;
    private String courseName;

    @NotNull(message = "分数不能为空")
    private BigDecimal score;

    private Integer fullScore;
    private Integer classRank;
    private Integer gradeRank;
}
```

`ScoreImportResultVO`：

```java
public record ScoreImportResultVO(int importedRows, int importedScores,
                                  int createdCourses, int createdExams,
                                  List<Long> sessionIds) {
}
```

- [ ] **Step 2: 写失败的测试**

在 `ScoreImportIT` 增加：

```java
@Test
void confirmCreatesExamForExistingCourse() throws Exception {
    ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "期中考试"));
    Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
            .eq(Student::getStudentNo, "2026001"));
    Course chinese = new Course();
    chinese.setCourseCode("CHN201");
    chinese.setName("语文");
    courseMapper.insert(chinese);

    String body = """
            {"rows":[{"sessionId":%d,"studentId":%d,
             "subjects":[{"courseId":%d,"courseName":"语文","score":99,"fullScore":150}],
             "totalScore":99}]}"""
            .formatted(session.getId(), student.getId(), chinese.getId());

    mockMvc.perform(post("/api/scores/import/confirm")
                    .header("Authorization", "Bearer " + adminToken())
                    .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.createdCourses").value(0))
            .andExpect(jsonPath("$.data.createdExams").value(1));

    Exam exam = examMapper.selectOne(new LambdaQueryWrapper<Exam>()
            .eq(Exam::getSessionId, session.getId())
            .eq(Exam::getCourseId, chinese.getId()));
    assertThat(exam).isNotNull();
    assertThat(exam.getFullScore()).isEqualTo(150);
}

@Test
void confirmCreatesCourseAndExamForUnknownSubject() throws Exception {
    ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "期中考试"));
    Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
            .eq(Student::getStudentNo, "2026001"));

    String body = """
            {"rows":[{"sessionId":%d,"studentId":%d,
             "subjects":[{"courseName":"物理","score":80,"fullScore":100}],
             "totalScore":80}]}"""
            .formatted(session.getId(), student.getId());

    mockMvc.perform(post("/api/scores/import/confirm")
                    .header("Authorization", "Bearer " + adminToken())
                    .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.createdCourses").value(1))
            .andExpect(jsonPath("$.data.createdExams").value(1));

    Course physics = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
            .eq(Course::getName, "物理"));
    assertThat(physics).isNotNull();
    assertThat(physics.getCourseCode()).startsWith("AUTO_");
    Exam exam = examMapper.selectOne(new LambdaQueryWrapper<Exam>()
            .eq(Exam::getSessionId, session.getId())
            .eq(Exam::getCourseId, physics.getId()));
    assertThat(exam).isNotNull();
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ScoreImportIT test`

Expected: 编译失败（DTO 字段/结果字段不存在）。

- [ ] **Step 4: 实现确认阶段创建逻辑**

在 `ScoreImportService.confirm` 开头增加：

```java
Map<String, Course> globalCourses = loadGlobalCourseIndex();
int createdCourses = 0;
int createdExams = 0;
```

在每一行中，替换科目循环里的课程/考试解析：

```java
for (ScoreImportSubjectRequest subject : row.getSubjects()) {
    if (subject.getScore() == null) {
        throw new BusinessException("分数不能为空");
    }
    Course course;
    if (subject.getCourseId() != null) {
        course = courseMapper.selectById(subject.getCourseId());
        if (course == null) {
            throw BusinessException.notFound("课程不存在");
        }
    } else {
        if (!StringUtils.hasText(subject.getCourseName())) {
            throw new BusinessException("缺少科目名称");
        }
        CourseResolution resolution = findOrCreateCourse(subject.getCourseName(), globalCourses);
        course = resolution.course();
        if (resolution.created()) {
            createdCourses++;
        }
    }
    if (!seenCourses.add(course.getId())) {
        throw new BusinessException("同一科目重复");
    }
    ExamResolution examResolution = findOrCreateExam(
            session.getId(), course.getId(), subject.getFullScore());
    Exam exam = examResolution.exam();
    if (examResolution.created()) {
        createdExams++;
    }
    if (subject.getScore().compareTo(BigDecimal.ZERO) < 0
            || subject.getScore().compareTo(BigDecimal.valueOf(exam.getFullScore())) > 0) {
        throw new BusinessException("分数不能超过满分 " + exam.getFullScore());
    }
    upsertScore(row.getStudentId(), exam.getId(), subject);
    sum = sum.add(subject.getScore());
    rowScores++;
}
```

删除原来按场次加载 `Map<Long, Exam> exams` 的代码（不再需要）。

返回：

```java
return new ScoreImportResultVO(importedRows, importedScores,
        createdCourses, createdExams, new ArrayList<>(sessionIds));
```

增加：

```java
private CourseResolution findOrCreateCourse(String name, Map<String, Course> index) {
    String normalized = normalizeCourseName(name);
    Course existing = index.get(normalized);
    if (existing != null) {
        return new CourseResolution(existing, false);
    }
    String code = autoCourseCode(normalized);
    Course byCode = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
            .eq(Course::getCourseCode, code));
    if (byCode != null) {
        if (!normalizeCourseName(byCode.getName()).equals(normalized)) {
            throw new BusinessException("自动创建课程失败：课程代码冲突");
        }
        index.put(normalized, byCode);
        return new CourseResolution(byCode, false);
    }
    Course course = new Course();
    course.setCourseCode(code);
    course.setName(normalized);
    courseMapper.insert(course);
    index.put(normalized, course);
    return new CourseResolution(course, true);
}

private ExamResolution findOrCreateExam(Long sessionId, Long courseId,
                                        Integer requestedFullScore) {
    Exam existing = examMapper.selectOne(new LambdaQueryWrapper<Exam>()
            .eq(Exam::getSessionId, sessionId)
            .eq(Exam::getCourseId, courseId));
    if (existing != null) {
        return new ExamResolution(existing, false);
    }
    int fullScore = requestedFullScore != null && requestedFullScore > 0
            ? requestedFullScore : 100;
    Exam exam = new Exam();
    exam.setSessionId(sessionId);
    exam.setCourseId(courseId);
    exam.setFullScore(fullScore);
    examMapper.insert(exam);
    return new ExamResolution(exam, true);
}

private String autoCourseCode(String normalizedName) {
    try {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(normalizedName.getBytes(StandardCharsets.UTF_8));
        StringBuilder code = new StringBuilder("AUTO_");
        for (int i = 0; i < 6; i++) {
            code.append(String.format("%02x", hash[i] & 0xFF));
        }
        return code.toString();
    } catch (NoSuchAlgorithmException e) {
        throw new IllegalStateException("SHA-256 不可用", e);
    }
}

private record CourseResolution(Course course, boolean created) {
}

private record ExamResolution(Exam exam, boolean created) {
}
```

补充 import：`java.nio.charset.StandardCharsets`、`java.security.MessageDigest`、`java.security.NoSuchAlgorithmException`。

- [ ] **Step 5: 运行测试**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ScoreImportIT test`

Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/score/dto/ScoreImportSubjectRequest.java \
        backend/src/main/java/com/score/vo/ScoreImportResultVO.java \
        backend/src/main/java/com/score/service/ScoreImportService.java \
        backend/src/test/java/com/score/ScoreImportIT.java
git commit -m "feat: auto-create courses and exams on import"
```

---

## Task 3: 前端工具支持 autoCreate

**Files:**
- Modify: `frontend/src/utils/scoreImport.js`
- Modify: `frontend/src/utils/scoreImport.test.js`

- [ ] **Step 1: 更新测试**

在 `scoreImport.test.js` 增加：

```js
it('keeps autoCreate subjects when remapping', () => {
  const result = {
    sessionId: 2,
    subjects: [
      { courseName: '语文', courseId: 5, fullScore: 150, matched: false, autoCreate: true }
    ]
  }
  const remapped = remapSubjects(result, { id: 3, name: '期中考试', exams: [] })
  expect(remapped.subjects[0].autoCreate).toBe(true)
  expect(remapped.subjects[0].courseId).toBe(5)
  expect(remapped.subjects[0].fullScore).toBe(150)
})

it('validates autoCreate full score', () => {
  const errors = validateResult({
    success: true, studentId: 1, sessionId: 2,
    subjects: [{ courseName: '物理', matched: false, autoCreate: true, courseId: null, fullScore: 0, score: 80 }]
  })
  expect(errors.join('')).toContain('满分')
})

it('includes autoCreate subjects in confirm rows', () => {
  const rows = buildConfirmRows([{
    success: true, studentId: 1, sessionId: 2, totalScore: null,
    subjects: [
      { courseName: '语文', matched: false, autoCreate: true, courseId: 5, fullScore: 150, score: 99 },
      { courseName: '物理', matched: false, autoCreate: true, courseId: null, fullScore: 100, score: 80 }
    ]
  }])
  expect(rows[0].subjects).toEqual([
    { courseId: 5, courseName: null, score: 99, fullScore: 150, classRank: null, gradeRank: null },
    { courseId: null, courseName: '物理', score: 80, fullScore: 100, classRank: null, gradeRank: null }
  ])
  expect(rows[0].totalScore).toBe(179)
})
```

- [ ] **Step 2: 运行确认失败**

Run: `cd frontend && npm test -- scoreImport.test.js`

Expected: FAIL。

- [ ] **Step 3: 修改工具**

`remapSubjects` 的未匹配分支改为：

```js
: {
    ...subject,
    matched: false,
    autoCreate: true,
    examId: null,
    courseId: subject.courseId ?? null,
    fullScore: subject.fullScore ?? 100
  }
```

匹配分支增加 `autoCreate: false`。

`validateResult` 的科目过滤与校验改为：

```js
const subjects = (result.subjects ?? []).filter(subject => subject.matched || subject.autoCreate)
if (!subjects.length) errors.push('没有可导入的科目')
for (const subject of subjects) {
  if (subject.autoCreate && !subject.courseId && !subject.courseName) {
    errors.push('缺少科目名称')
  }
  if (subject.autoCreate && (!subject.fullScore || Number(subject.fullScore) <= 0)) {
    errors.push(`请填写${subject.courseName || '科目'}满分`)
  }
  if (subject.score === null || subject.score === undefined || subject.score === '') {
    errors.push(`请填写${subject.courseName}分数`)
  } else if (Number(subject.score) < 0 || Number(subject.score) > Number(subject.fullScore)) {
    errors.push(`${subject.courseName}分数超出满分`)
  }
}
```

`buildConfirmRows` 的过滤与映射改为：

```js
const subjects = (result.subjects ?? [])
  .filter(subject => (subject.matched || subject.autoCreate)
    && subject.score !== null && subject.score !== undefined && subject.score !== '')
  .map(subject => ({
    courseId: subject.courseId ?? null,
    courseName: subject.courseId ? null : subject.courseName,
    score: Number(subject.score),
    fullScore: subject.fullScore ?? null,
    classRank: subject.classRank ?? null,
    gradeRank: subject.gradeRank ?? null
  }))
```

- [ ] **Step 4: 运行测试**

Run: `cd frontend && npm test`

Expected: PASS。

- [ ] **Step 5: 提交**

```bash
git add frontend/src/utils/scoreImport.js frontend/src/utils/scoreImport.test.js
git commit -m "feat: support auto-created subjects in import helpers"
```

---

## Task 4: 导入弹窗展示与编辑

**Files:**
- Modify: `frontend/src/components/ScoreImageImportDialog.vue`

- [ ] **Step 1: 状态标签**

把状态列模板改为：

```html
<template #default="{ row }">
  <el-tag :type="row.matched ? 'success' : (row.autoCreate ? 'warning' : 'danger')">
    {{ row.matched ? '匹配' : (row.autoCreate ? '将自动创建' : '未匹配') }}
  </el-tag>
</template>
```

- [ ] **Step 2: 满分可编辑**

把满分列改为：

```html
<el-table-column label="满分" width="120">
  <template #default="{ row }">
    <el-input-number v-if="row.autoCreate" v-model="row.fullScore" :min="1" :max="300"
                     size="small" controls-position="right" style="width: 100px" />
    <span v-else>{{ row.fullScore ?? '—' }}</span>
  </template>
</el-table-column>
```

- [ ] **Step 3: 分数/排名输入启用**

把分数、班级排名、年级排名输入框的 `:disabled="!row.matched"` 改为：

```html
:disabled="!row.matched && !row.autoCreate"
```

- [ ] **Step 4: 确认导入提示**

在 `confirm` 成功提示中加入新增数量：

```js
const created = result.createdCourses || result.createdExams
  ? `，新增 ${result.createdCourses} 个科目、${result.createdExams} 场考试`
  : ''
ElMessage.success(`已导入 ${result.importedRows} 名学生、${result.importedScores} 条成绩${created}`)
```

- [ ] **Step 5: 构建验证**

Run: `cd frontend && npm run build`

Expected: 构建成功。

- [ ] **Step 6: 提交**

```bash
git add frontend/src/components/ScoreImageImportDialog.vue
git commit -m "feat: show auto-created subjects in import preview"
```

---

## Task 5: 全量验证

- [ ] **Step 1: 后端全量测试**

```bash
cd backend
JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -B test
```

Expected: 全部 PASS。

- [ ] **Step 2: 前端测试与构建**

```bash
cd frontend
npm test
npm run build
```

Expected: 全部 PASS，构建成功。

- [ ] **Step 3: 手动验证**

1. 管理员登录，进入「成绩录入」→「导入成绩单图片」。
2. 默认场次选「期中考试」。
3. 上传合成成绩单（测试学生 / 语文88 / 数学92 / 英语79）。
4. 预览应显示「将自动创建」，满分 150（若系统已有语数英历史满分）。
5. 选择临时测试学生，确认导入。
6. 检查成绩表格新增语文/数学/英语列，测试学生成绩正确。
7. 删除临时学生及其成绩；如测试场次不需要新增科目，清理本次创建的考试。

> 不使用真实学生成绩做覆盖测试。

- [ ] **Step 4: 提交**

```bash
git status --short
git add -u
git commit -m "test: verify auto-created subjects import"
```

---

## 自查

- **Spec 覆盖**：识别 autoCreate、同名课程复用、满分推断、确认创建课程/考试、前端状态与编辑、测试均有任务。
- **无占位符**：代码步骤给出实际实现。
- **类型一致**：`ImportSubjectVO.autoCreate`、`ScoreImportSubjectRequest.courseName/fullScore`、`ScoreImportResultVO.createdCourses/createdExams` 在后端与前端一致。
- **安全**：自动创建课程仅 ADMIN 导入接口触发；课程代码冲突时明确报错。
