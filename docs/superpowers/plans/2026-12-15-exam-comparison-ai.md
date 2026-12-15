# 两次考试对比与 AI 改进建议 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 学生端支持任意两场考试对比，并通过火山方舟 DeepSeek 生成改进建议；模型不可用时自动降级为规则建议。

**Architecture:** 后端新增纯计算 `ComparisonService` 和 `StudyAdviceService`；前者从现有 `my/sessions` 数据计算总分/得分率/排名变化，后者优先调用 Ark OpenAI 兼容接口（`deepseek-v4-1-flash-261017`），失败时使用规则生成器，并做 10 分钟内存缓存。前端在「我的成绩」新增对比卡片，展示指标、柱状图、明细表和 AI 建议按钮。

**Tech Stack:** Java 17 / Spring Boot 4.2 / Spring `RestClient` / Jackson 3 / Vue 3 / Element Plus / ECharts / Vitest

---

## 文件结构

### 后端

- Create: `backend/src/main/java/com/score/vo/ExamSnapshotVO.java`
- Create: `backend/src/main/java/com/score/vo/ComparisonSubjectVO.java`
- Create: `backend/src/main/java/com/score/vo/MyComparisonVO.java`
- Create: `backend/src/main/java/com/score/vo/StudyAdviceVO.java`
- Create: `backend/src/main/java/com/score/dto/AdviceRequest.java`
- Create: `backend/src/main/java/com/score/service/ComparisonService.java`
- Create: `backend/src/main/java/com/score/service/AdviceGenerator.java`
- Create: `backend/src/main/java/com/score/service/ArkAdviceGenerator.java`
- Create: `backend/src/main/java/com/score/service/RuleAdviceGenerator.java`
- Create: `backend/src/main/java/com/score/service/StudyAdviceService.java`
- Create: `backend/src/main/java/com/score/config/AiProperties.java`
- Modify: `backend/src/main/java/com/score/service/ScoreService.java`
- Modify: `backend/src/main/java/com/score/controller/ScoreController.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/test/resources/application-test.yml`
- Create: `backend/src/test/java/com/score/service/ComparisonServiceTest.java`
- Create: `backend/src/test/java/com/score/service/RuleAdviceGeneratorTest.java`
- Create: `backend/src/test/java/com/score/service/StudyAdviceServiceTest.java`
- Create: `backend/src/test/java/com/score/service/ArkAdviceGeneratorTest.java`
- Modify: `backend/src/test/java/com/score/ScoreIT.java`

### 前端

- Modify: `frontend/src/api/index.js`
- Create: `frontend/src/utils/comparison.js`
- Create: `frontend/src/utils/comparison.test.js`
- Modify: `frontend/src/views/MyScores.vue`

### 文档与配置

- Modify: `.gitignore`
- Modify: `README.md`

---

## Task 1: 对比计算与接口

**Files:**
- Create: `backend/src/main/java/com/score/vo/ExamSnapshotVO.java`
- Create: `backend/src/main/java/com/score/vo/ComparisonSubjectVO.java`
- Create: `backend/src/main/java/com/score/vo/MyComparisonVO.java`
- Create: `backend/src/main/java/com/score/service/ComparisonService.java`
- Modify: `backend/src/main/java/com/score/service/ScoreService.java`
- Modify: `backend/src/main/java/com/score/controller/ScoreController.java`
- Create: `backend/src/test/java/com/score/service/ComparisonServiceTest.java`
- Modify: `backend/src/test/java/com/score/ScoreIT.java`

- [ ] **Step 1: 写失败的单元测试**

创建 `backend/src/test/java/com/score/service/ComparisonServiceTest.java`：

```java
package com.score.service;

import com.score.vo.ComparisonSubjectVO;
import com.score.vo.MyComparisonVO;
import com.score.vo.MyExamResultVO;
import com.score.vo.MySubjectScoreVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ComparisonServiceTest {

    private final ComparisonService service = new ComparisonService();

    @Test
    void comparesTotalsSubjectsAndRanks() {
        MyExamResultVO base = new MyExamResultVO(10L, "2026年10月月考",
                LocalDate.of(2026, 10, 31), new BigDecimal("414.5"), 18, null,
                List.of(new MySubjectScoreVO(5L, "语文", new BigDecimal("101"), 150, 33, 214),
                        new MySubjectScoreVO(6L, "数学", new BigDecimal("73"), 150, 16, 213)));
        MyExamResultVO target = new MyExamResultVO(4L, "2026年11月月考",
                LocalDate.of(2026, 11, 30), new BigDecimal("444.5"), 10, 11,
                List.of(new MySubjectScoreVO(5L, "语文", new BigDecimal("99"), 150, 31, 201),
                        new MySubjectScoreVO(7L, "英语", new BigDecimal("84.5"), 150, 20, 90)));

        MyComparisonVO result = service.compare(base, target);

        assertThat(result.totalDelta()).isEqualByComparingTo("30.0");
        assertThat(result.classRankDelta()).isEqualTo(8);
        assertThat(result.gradeRankDelta()).isNull();
        assertThat(result.subjects()).hasSize(3);

        ComparisonSubjectVO chinese = result.subjects().get(0);
        assertThat(chinese.courseName()).isEqualTo("语文");
        assertThat(chinese.baseRate()).isEqualByComparingTo("67.3");
        assertThat(chinese.targetRate()).isEqualByComparingTo("66.0");
        assertThat(chinese.rateDelta()).isEqualByComparingTo("-1.3");
        assertThat(chinese.classRankDelta()).isEqualTo(2);
        assertThat(chinese.gradeRankDelta()).isEqualTo(13);

        ComparisonSubjectVO math = result.subjects().get(1);
        assertThat(math.courseName()).isEqualTo("数学");
        assertThat(math.targetScore()).isNull();
        assertThat(math.rateDelta()).isNull();

        ComparisonSubjectVO english = result.subjects().get(2);
        assertThat(english.courseName()).isEqualTo("英语");
        assertThat(english.baseScore()).isNull();
        assertThat(english.rateDelta()).isNull();
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=ComparisonServiceTest test`

Expected: 编译失败（`ComparisonService`、VO 不存在）。

- [ ] **Step 3: 创建 VO**

`ExamSnapshotVO.java`：

```java
package com.score.vo;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ExamSnapshotVO(Long sessionId, String examName, LocalDate examDate,
                             BigDecimal totalScore, Integer classRank, Integer gradeRank) {

    public static ExamSnapshotVO from(MyExamResultVO result) {
        return new ExamSnapshotVO(result.sessionId(), result.examName(), result.examDate(),
                result.totalScore(), result.classRank(), result.gradeRank());
    }
}
```

`ComparisonSubjectVO.java`：

```java
package com.score.vo;

import java.math.BigDecimal;

public record ComparisonSubjectVO(
        Long courseId, String courseName,
        BigDecimal baseScore, Integer baseFullScore, BigDecimal baseRate,
        BigDecimal targetScore, Integer targetFullScore, BigDecimal targetRate,
        BigDecimal rateDelta,
        Integer baseClassRank, Integer targetClassRank, Integer classRankDelta,
        Integer baseGradeRank, Integer targetGradeRank, Integer gradeRankDelta) {
}
```

`MyComparisonVO.java`：

```java
package com.score.vo;

import java.math.BigDecimal;
import java.util.List;

public record MyComparisonVO(ExamSnapshotVO base, ExamSnapshotVO target,
                             BigDecimal totalDelta, Integer classRankDelta,
                             Integer gradeRankDelta, List<ComparisonSubjectVO> subjects) {
}
```

- [ ] **Step 4: 实现 ComparisonService**

`backend/src/main/java/com/score/service/ComparisonService.java`：

```java
package com.score.service;

import com.score.vo.ComparisonSubjectVO;
import com.score.vo.ExamSnapshotVO;
import com.score.vo.MyComparisonVO;
import com.score.vo.MyExamResultVO;
import com.score.vo.MySubjectScoreVO;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ComparisonService {

    public MyComparisonVO compare(MyExamResultVO base, MyExamResultVO target) {
        Map<Long, MySubjectScoreVO> baseSubjects = base.subjects().stream()
                .collect(Collectors.toMap(MySubjectScoreVO::courseId, Function.identity(),
                        (left, right) -> left));
        Map<Long, MySubjectScoreVO> targetSubjects = target.subjects().stream()
                .collect(Collectors.toMap(MySubjectScoreVO::courseId, Function.identity(),
                        (left, right) -> left));

        Set<Long> courseIds = new TreeSet<>(baseSubjects.keySet());
        courseIds.addAll(targetSubjects.keySet());

        List<ComparisonSubjectVO> subjects = new ArrayList<>();
        for (Long courseId : courseIds) {
            MySubjectScoreVO baseSubject = baseSubjects.get(courseId);
            MySubjectScoreVO targetSubject = targetSubjects.get(courseId);
            MySubjectScoreVO any = baseSubject != null ? baseSubject : targetSubject;
            BigDecimal baseRate = rate(baseSubject);
            BigDecimal targetRate = rate(targetSubject);
            subjects.add(new ComparisonSubjectVO(
                    courseId, any.courseName(),
                    baseSubject == null ? null : baseSubject.score(),
                    baseSubject == null ? null : baseSubject.fullScore(),
                    baseRate,
                    targetSubject == null ? null : targetSubject.score(),
                    targetSubject == null ? null : targetSubject.fullScore(),
                    targetRate,
                    subtract(targetRate, baseRate),
                    baseSubject == null ? null : baseSubject.classRank(),
                    targetSubject == null ? null : targetSubject.classRank(),
                    rankDelta(baseSubject == null ? null : baseSubject.classRank(),
                            targetSubject == null ? null : targetSubject.classRank()),
                    baseSubject == null ? null : baseSubject.gradeRank(),
                    targetSubject == null ? null : targetSubject.gradeRank(),
                    rankDelta(baseSubject == null ? null : baseSubject.gradeRank(),
                            targetSubject == null ? null : targetSubject.gradeRank())));
        }

        return new MyComparisonVO(
                ExamSnapshotVO.from(base),
                ExamSnapshotVO.from(target),
                subtract(target.totalScore(), base.totalScore()),
                rankDelta(base.classRank(), target.classRank()),
                rankDelta(base.gradeRank(), target.gradeRank()),
                subjects);
    }

    private BigDecimal rate(MySubjectScoreVO subject) {
        if (subject == null || subject.score() == null || subject.fullScore() == null
                || subject.fullScore() <= 0) {
            return null;
        }
        return subject.score().multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(subject.fullScore()), 1, RoundingMode.HALF_UP);
    }

    private BigDecimal subtract(BigDecimal target, BigDecimal base) {
        if (target == null || base == null) {
            return null;
        }
        return target.subtract(base).setScale(1, RoundingMode.HALF_UP);
    }

    private Integer rankDelta(Integer base, Integer target) {
        if (base == null || target == null) {
            return null;
        }
        return base - target;
    }
}
```

- [ ] **Step 5: 修改 ScoreService**

在 `ScoreService` 中增加字段：

```java
private final ComparisonService comparisonService;
```

把现有 `mySessions()` 拆成公开/私有两个方法：

```java
public List<MyExamResultVO> mySessions() {
    return mySessions(currentStudent());
}

private List<MyExamResultVO> mySessions(Student student) {
    // 原 mySessions() 方法体，删除开头 “Student student = currentStudent();”
    ...
}
```

新增 `myComparison`（`myAdvice` 在 Task 4 加入）：

```java
public MyComparisonVO myComparison(Long baseSessionId, Long targetSessionId) {
    Student student = currentStudent();
    return myComparison(student, baseSessionId, targetSessionId);
}

private MyComparisonVO myComparison(Student student, Long baseSessionId, Long targetSessionId) {
    if (baseSessionId == null || targetSessionId == null) {
        throw new BusinessException("请选择两场考试");
    }
    if (baseSessionId.equals(targetSessionId)) {
        throw new BusinessException("请选择两场不同的考试");
    }
    List<MyExamResultVO> sessions = mySessions(student);
    MyExamResultVO base = findSession(sessions, baseSessionId);
    MyExamResultVO target = findSession(sessions, targetSessionId);
    return comparisonService.compare(base, target);
}

private MyExamResultVO findSession(List<MyExamResultVO> sessions, Long sessionId) {
    return sessions.stream()
            .filter(session -> session.sessionId().equals(sessionId))
            .findFirst()
            .orElseThrow(() -> BusinessException.notFound("考试场次不存在或不属于当前学生"));
}
```

补充 import：`MyComparisonVO`。

- [ ] **Step 6: 修改 ScoreController**

增加 import：

```java
import com.score.vo.MyComparisonVO;
```

新增端点（`/my/advice` 在 Task 4 加入）：

```java
@GetMapping("/my/comparison")
@PreAuthorize("hasRole('STUDENT')")
public Result<MyComparisonVO> myComparison(
        @RequestParam Long baseSessionId,
        @RequestParam Long targetSessionId) {
    return Result.ok(scoreService.myComparison(baseSessionId, targetSessionId));
}
```

- [ ] **Step 7: 增加集成测试**

在 `ScoreIT` 末尾增加：

```java
@Test
void studentCanCompareTwoSessions() throws Exception {
    ExamSession base = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "第一次月考"));
    ExamSession target = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "期中考试"));

    mockMvc.perform(get("/api/scores/my/comparison")
                    .param("baseSessionId", String.valueOf(base.getId()))
                    .param("targetSessionId", String.valueOf(target.getId()))
                    .header("Authorization", "Bearer " + studentToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.base.examName").value("第一次月考"))
            .andExpect(jsonPath("$.data.target.examName").value("期中考试"))
            .andExpect(jsonPath("$.data.subjects.length()").value(3))
            .andExpect(jsonPath("$.data.totalDelta").value(10.0))
            .andExpect(jsonPath("$.data.classRankDelta").value(nullValue()));
}

@Test
void comparisonRejectsSameSession() throws Exception {
    ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "期中考试"));
    mockMvc.perform(get("/api/scores/my/comparison")
                    .param("baseSessionId", String.valueOf(session.getId()))
                    .param("targetSessionId", String.valueOf(session.getId()))
                    .header("Authorization", "Bearer " + studentToken()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("请选择两场不同的考试"));
}

@Test
void comparisonRejectsUnknownSession() throws Exception {
    ExamSession target = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "期中考试"));
    mockMvc.perform(get("/api/scores/my/comparison")
                    .param("baseSessionId", "999999")
                    .param("targetSessionId", String.valueOf(target.getId()))
                    .header("Authorization", "Bearer " + studentToken()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("考试场次不存在或不属于当前学生"));
}

@Test
void adminCannotReadStudentComparison() throws Exception {
    ExamSession base = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "第一次月考"));
    ExamSession target = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "期中考试"));
    mockMvc.perform(get("/api/scores/my/comparison")
                    .param("baseSessionId", String.valueOf(base.getId()))
                    .param("targetSessionId", String.valueOf(target.getId()))
                    .header("Authorization", "Bearer " + adminToken()))
            .andExpect(status().isForbidden());
}
```

- [ ] **Step 8: 运行测试**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=ComparisonServiceTest,ScoreIT test`

Expected: PASS（`ScoreIT` 中 advice 相关测试尚未加入，现有测试仍通过）。

- [ ] **Step 9: 提交**

```bash
git add backend/src/main/java/com/score/vo/ExamSnapshotVO.java \
        backend/src/main/java/com/score/vo/ComparisonSubjectVO.java \
        backend/src/main/java/com/score/vo/MyComparisonVO.java \
        backend/src/main/java/com/score/service/ComparisonService.java \
        backend/src/main/java/com/score/service/ScoreService.java \
        backend/src/main/java/com/score/controller/ScoreController.java \
        backend/src/test/java/com/score/service/ComparisonServiceTest.java \
        backend/src/test/java/com/score/ScoreIT.java
git commit -m "feat: add student exam comparison"
```

---

## Task 2: 规则建议生成器

**Files:**
- Create: `backend/src/main/java/com/score/service/RuleAdviceGenerator.java`
- Create: `backend/src/test/java/com/score/service/RuleAdviceGeneratorTest.java`

- [ ] **Step 1: 写失败的测试**

`RuleAdviceGeneratorTest.java`：

```java
package com.score.service;

import com.score.vo.ComparisonSubjectVO;
import com.score.vo.ExamSnapshotVO;
import com.score.vo.MyComparisonVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RuleAdviceGeneratorTest {

    private final RuleAdviceGenerator generator = new RuleAdviceGenerator();

    private ComparisonSubjectVO subject(long id, String name, String baseRate,
                                        String targetRate, String rateDelta) {
        return new ComparisonSubjectVO(id, name, null, null, new BigDecimal(baseRate),
                null, null, new BigDecimal(targetRate), new BigDecimal(rateDelta),
                null, null, null, null, null, null);
    }

    private MyComparisonVO comparison(List<ComparisonSubjectVO> subjects,
                                      Integer classRankDelta, Integer gradeRankDelta) {
        return new MyComparisonVO(
                new ExamSnapshotVO(10L, "基准", null, null, null, null),
                new ExamSnapshotVO(4L, "对比", null, null, null, null),
                null, classRankDelta, gradeRankDelta, subjects);
    }

    @Test
    void picksDeclineWeakAndImprovementInPriorityOrder() {
        MyComparisonVO comparison = comparison(List.of(
                subject(6, "数学", "48.7", "33.3", "-15.3"),
                subject(7, "英语", "42.3", "56.3", "14.0"),
                subject(9, "地理", "49.0", "70.0", "21.0")), 8, null);

        List<String> advice = generator.generate(comparison);

        assertThat(advice).hasSize(3);
        assertThat(advice.get(0)).contains("数学").contains("下降");
        assertThat(advice.get(1)).contains("英语").contains("基础");
        assertThat(advice.get(2)).contains("地理").contains("提升");
    }

    @Test
    void mentionsRankDropWhenNoSubjectRule() {
        MyComparisonVO comparison = comparison(List.of(
                subject(6, "数学", "80.0", "79.0", "-1.0")), -8, -12);

        List<String> advice = generator.generate(comparison);

        assertThat(advice).hasSize(1);
        assertThat(advice.get(0)).contains("排名下滑");
    }

    @Test
    void fallsBackToStableMessage() {
        MyComparisonVO comparison = comparison(List.of(
                subject(6, "数学", "80.0", "81.0", "1.0")), 1, null);

        List<String> advice = generator.generate(comparison);

        assertThat(advice).hasSize(1);
        assertThat(advice.get(0)).contains("整体稳定");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=RuleAdviceGeneratorTest test`

Expected: 编译失败（`RuleAdviceGenerator` 不存在）。

- [ ] **Step 3: 实现 RuleAdviceGenerator**

```java
package com.score.service;

import com.score.vo.ComparisonSubjectVO;
import com.score.vo.MyComparisonVO;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class RuleAdviceGenerator {

    private static final BigDecimal FIVE = new BigDecimal("5");
    private static final BigDecimal SIXTY = new BigDecimal("60");

    public List<String> generate(MyComparisonVO comparison) {
        List<String> suggestions = new ArrayList<>();
        Set<Long> mentioned = new HashSet<>();

        comparison.subjects().stream()
                .filter(subject -> subject.rateDelta() != null
                        && subject.rateDelta().compareTo(FIVE.negate()) <= 0)
                .sorted(Comparator.comparing(ComparisonSubjectVO::rateDelta))
                .forEach(subject -> add(suggestions, mentioned, subject.courseId(),
                        decline(subject)));

        comparison.subjects().stream()
                .filter(subject -> subject.targetRate() != null
                        && subject.targetRate().compareTo(SIXTY) < 0)
                .sorted(Comparator.comparing(ComparisonSubjectVO::targetRate))
                .forEach(subject -> add(suggestions, mentioned, subject.courseId(),
                        weak(subject)));

        if (suggestions.size() < 3
                && (dropped(comparison.classRankDelta()) || dropped(comparison.gradeRankDelta()))) {
            suggestions.add("整体排名下滑，建议调整作息与复习节奏。");
        }

        comparison.subjects().stream()
                .filter(subject -> subject.rateDelta() != null
                        && subject.rateDelta().compareTo(FIVE) >= 0)
                .sorted(Comparator.comparing(ComparisonSubjectVO::rateDelta).reversed())
                .forEach(subject -> add(suggestions, mentioned, subject.courseId(),
                        improve(subject)));

        if (suggestions.isEmpty()) {
            suggestions.add("两次成绩整体稳定，建议保持节奏并关注薄弱科目。");
        }
        return suggestions.stream().limit(3).toList();
    }

    private void add(List<String> suggestions, Set<Long> mentioned, Long courseId, String text) {
        if (suggestions.size() < 3 && mentioned.add(courseId)) {
            suggestions.add(text);
        }
    }

    private boolean dropped(Integer delta) {
        return delta != null && delta <= -5;
    }

    private String decline(ComparisonSubjectVO subject) {
        return String.format("%s得分率下降 %.1f 个百分点（%.1f%% → %.1f%%），建议优先复盘错题、回归基础概念。",
                subject.courseName(), subject.rateDelta().abs().doubleValue(),
                subject.baseRate().doubleValue(), subject.targetRate().doubleValue());
    }

    private String weak(ComparisonSubjectVO subject) {
        return String.format("%s得分率 %.1f%%，基础较薄弱，建议每天固定时间补基础。",
                subject.courseName(), subject.targetRate().doubleValue());
    }

    private String improve(ComparisonSubjectVO subject) {
        return String.format("%s得分率提升 %.1f 个百分点（%.1f%% → %.1f%%），保持当前方法。",
                subject.courseName(), subject.rateDelta().doubleValue(),
                subject.baseRate().doubleValue(), subject.targetRate().doubleValue());
    }
}
```

- [ ] **Step 4: 运行测试**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=RuleAdviceGeneratorTest test`

Expected: PASS。

- [ ] **Step 5: 提交**

```bash
git add backend/src/main/java/com/score/service/RuleAdviceGenerator.java \
        backend/src/test/java/com/score/service/RuleAdviceGeneratorTest.java
git commit -m "feat: add rule-based study advice"
```

---

## Task 3: DeepSeek/Ark 调用

**Files:**
- Create: `backend/src/main/java/com/score/config/AiProperties.java`
- Create: `backend/src/main/java/com/score/service/AdviceGenerator.java`
- Create: `backend/src/main/java/com/score/service/ArkAdviceGenerator.java`
- Create: `backend/src/test/java/com/score/service/ArkAdviceGeneratorTest.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/test/resources/application-test.yml`

- [ ] **Step 1: 写失败的测试**

`ArkAdviceGeneratorTest.java`：

```java
package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.ComparisonSubjectVO;
import com.score.vo.ExamSnapshotVO;
import com.score.vo.MyComparisonVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ArkAdviceGeneratorTest {

    private final ArkAdviceGenerator generator = new ArkAdviceGenerator(new AiProperties());

    @Test
    void stripsListPrefixesAndLimitsToThree() {
        Optional<List<String>> result = generator.parseSuggestions(
                "1. 第一条建议\n- 第二条建议\n* 第三条建议\n第四条不应出现");

        assertThat(result).isPresent();
        assertThat(result.get()).containsExactly("第一条建议", "第二条建议", "第三条建议");
    }

    @Test
    void blankResponseIsEmpty() {
        assertThat(generator.parseSuggestions("  \n ")).isEmpty();
        assertThat(generator.parseSuggestions(null)).isEmpty();
    }

    @Test
    void promptContainsScoresButNoPersonalData() {
        MyComparisonVO comparison = new MyComparisonVO(
                new ExamSnapshotVO(10L, "2026年10月月考", null, new BigDecimal("414.5"), 18, null),
                new ExamSnapshotVO(4L, "2026年11月月考", null, new BigDecimal("444.5"), 10, 11),
                new BigDecimal("30.0"), 8, null,
                List.of(new ComparisonSubjectVO(5L, "语文",
                        new BigDecimal("101"), 150, new BigDecimal("67.3"),
                        new BigDecimal("99"), 150, new BigDecimal("66.0"),
                        new BigDecimal("-1.3"), 33, 31, 2, 214, 201, 13)));

        String prompt = generator.userPrompt(comparison);

        assertThat(prompt).contains("2026年10月月考").contains("语文").contains("67.3");
        assertThat(prompt).doesNotContain("韩思彤").doesNotContain("HST2026001");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=ArkAdviceGeneratorTest test`

Expected: 编译失败（类不存在）。

- [ ] **Step 3: 实现配置与生成器**

`AiProperties.java`：

```java
package com.score.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.ai")
public class AiProperties {
    private String baseUrl = "https://ark.cn-beijing.volces.com/api/v3";
    private String apiKey = "";
    private String model = "deepseek-v4-1-flash-261017";
    private int timeoutSeconds = 60;
    private int maxTokens = 600;
    private int cacheMinutes = 10;

    public boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }
}
```

`AdviceGenerator.java`：

```java
package com.score.service;

import com.score.vo.MyComparisonVO;

import java.util.List;
import java.util.Optional;

public interface AdviceGenerator {
    Optional<List<String>> generate(MyComparisonVO comparison);
}
```

`ArkAdviceGenerator.java`：

```java
package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.ComparisonSubjectVO;
import com.score.vo.MyComparisonVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ArkAdviceGenerator implements AdviceGenerator {

    private static final String SYSTEM_PROMPT = """
            你是一位高中学习规划老师。根据两次考试的各科得分率和排名变化，给出 3 条具体、可执行、按优先级排序的改进建议。
            要求：中文；每条不超过 60 字；只输出建议列表，不要寒暄；不要提及学生姓名或任何个人信息。
            """;

    private final AiProperties properties;
    private RestClient restClient;

    @Override
    public Optional<List<String>> generate(MyComparisonVO comparison) {
        if (!properties.configured()) {
            return Optional.empty();
        }
        try {
            JsonNode response = client().post()
                    .uri(properties.getBaseUrl() + "/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(requestBody(comparison))
                    .retrieve()
                    .body(JsonNode.class);
            String content = response == null ? null
                    : response.path("choices").path(0).path("message").path("content").asString();
            return parseSuggestions(content);
        } catch (RestClientResponseException e) {
            log.warn("AI advice request failed with status {}", e.getStatusCode().value());
            return Optional.empty();
        } catch (RestClientException e) {
            log.warn("AI advice request failed: {}", e.getClass().getSimpleName());
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("AI advice response unreadable: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private RestClient client() {
        if (restClient == null) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(10_000);
            factory.setReadTimeout(properties.getTimeoutSeconds() * 1000);
            restClient = RestClient.builder().requestFactory(factory).build();
        }
        return restClient;
    }

    private Map<String, Object> requestBody(MyComparisonVO comparison) {
        return Map.of(
                "model", properties.getModel(),
                "messages", List.of(
                        Map.of("role", "system", "content", SYSTEM_PROMPT),
                        Map.of("role", "user", "content", userPrompt(comparison))),
                "max_tokens", properties.getMaxTokens(),
                "thinking", Map.of("type", "disabled"),
                "stream", false);
    }

    String userPrompt(MyComparisonVO comparison) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("基准考试：").append(comparison.base().examName())
                .append("（").append(comparison.base().examDate()).append("）\n");
        prompt.append("对比考试：").append(comparison.target().examName())
                .append("（").append(comparison.target().examDate()).append("）\n");
        prompt.append("总分：").append(value(comparison.base().totalScore()))
                .append(" -> ").append(value(comparison.target().totalScore()))
                .append("（").append(signed(comparison.totalDelta())).append("）\n");
        prompt.append("班级排名：").append(value(comparison.base().classRank()))
                .append(" -> ").append(value(comparison.target().classRank()))
                .append("（").append(signed(comparison.classRankDelta())).append("）\n");
        prompt.append("年级排名：").append(value(comparison.base().gradeRank()))
                .append(" -> ").append(value(comparison.target().gradeRank()))
                .append("（").append(signed(comparison.gradeRankDelta())).append("）\n");
        prompt.append("科目数据：\n");
        for (ComparisonSubjectVO subject : comparison.subjects()) {
            prompt.append("- ").append(subject.courseName())
                    .append("：得分率 ").append(value(subject.baseRate())).append("% -> ")
                    .append(value(subject.targetRate())).append("%（")
                    .append(signed(subject.rateDelta())).append("）")
                    .append("；班级排名 ").append(value(subject.baseClassRank()))
                    .append(" -> ").append(value(subject.targetClassRank()))
                    .append("（").append(signed(subject.classRankDelta())).append("）")
                    .append("；年级排名 ").append(value(subject.baseGradeRank()))
                    .append(" -> ").append(value(subject.targetGradeRank()))
                    .append("（").append(signed(subject.gradeRankDelta())).append("）\n");
        }
        return prompt.toString();
    }

    Optional<List<String>> parseSuggestions(String content) {
        if (content == null || content.isBlank()) {
            return Optional.empty();
        }
        List<String> lines = Arrays.stream(content.split("\\R"))
                .map(String::trim)
                .map(line -> line.replaceFirst("^\\s*(?:[-*•]|\\d+[.、)])\\s*", ""))
                .filter(line -> !line.isBlank())
                .limit(3)
                .toList();
        return lines.isEmpty() ? Optional.empty() : Optional.of(lines);
    }

    private String value(Object value) {
        return value == null ? "—" : String.valueOf(value);
    }

    private String signed(Object value) {
        if (value == null) {
            return "—";
        }
        if (value instanceof Number number && number.doubleValue() > 0) {
            return "+" + value;
        }
        return String.valueOf(value);
    }
}
```

- [ ] **Step 4: 修改配置**

`backend/src/main/resources/application.yml` 的 `app:` 下增加：

```yaml
  ai:
    base-url: ${ARK_BASE_URL:https://ark.cn-beijing.volces.com/api/v3}
    api-key: ${ARK_API_KEY:}
    model: ${ARK_MODEL:deepseek-v4-1-flash-261017}
    timeout-seconds: 60
    max-tokens: 600
    cache-minutes: 10
```

`backend/src/test/resources/application-test.yml` 的 `app:` 下增加：

```yaml
  ai:
    api-key: ""
```

> 测试 profile 必须显式置空，防止开发机上的 `ARK_API_KEY` 让测试发起真实网络请求。

- [ ] **Step 5: 运行测试**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=ArkAdviceGeneratorTest test`

Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/score/config/AiProperties.java \
        backend/src/main/java/com/score/service/AdviceGenerator.java \
        backend/src/main/java/com/score/service/ArkAdviceGenerator.java \
        backend/src/main/resources/application.yml \
        backend/src/test/resources/application-test.yml \
        backend/src/test/java/com/score/service/ArkAdviceGeneratorTest.java
git commit -m "feat: integrate Ark DeepSeek advice generator"
```

---

## Task 4: 建议服务、缓存与接口

**Files:**
- Create: `backend/src/main/java/com/score/vo/StudyAdviceVO.java`
- Create: `backend/src/main/java/com/score/service/StudyAdviceService.java`
- Create: `backend/src/main/java/com/score/dto/AdviceRequest.java`
- Create: `backend/src/test/java/com/score/service/StudyAdviceServiceTest.java`
- Modify: `backend/src/main/java/com/score/service/ScoreService.java`（补齐 `myAdvice`）
- Modify: `backend/src/main/java/com/score/controller/ScoreController.java`（补齐 `/my/advice`）
- Modify: `backend/src/test/java/com/score/ScoreIT.java`

- [ ] **Step 1: 写失败的测试**

`StudyAdviceServiceTest.java`：

```java
package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.ExamSnapshotVO;
import com.score.vo.MyComparisonVO;
import com.score.vo.StudyAdviceVO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class StudyAdviceServiceTest {

    private final RuleAdviceGenerator rules = new RuleAdviceGenerator();
    private final MyComparisonVO comparison = new MyComparisonVO(
            new ExamSnapshotVO(10L, "基准", null, null, null, null),
            new ExamSnapshotVO(4L, "对比", null, null, null, null),
            null, null, null, List.of());

    @Test
    void usesAiAndCachesResult() {
        AiProperties properties = new AiProperties();
        StudyAdviceService service = new StudyAdviceService(
                c -> Optional.of(List.of("AI 建议一", "AI 建议二")), rules, properties);

        StudyAdviceVO first = service.advice(1L, comparison);
        StudyAdviceVO second = service.advice(1L, comparison);

        assertThat(first.source()).isEqualTo("AI");
        assertThat(first.cached()).isFalse();
        assertThat(second.cached()).isTrue();
        assertThat(second.suggestions()).containsExactly("AI 建议一", "AI 建议二");
    }

    @Test
    void fallsBackToRulesWhenAiEmpty() {
        AiProperties properties = new AiProperties();
        StudyAdviceService service = new StudyAdviceService(
                c -> Optional.empty(), rules, properties);

        StudyAdviceVO advice = service.advice(1L, comparison);

        assertThat(advice.source()).isEqualTo("RULE");
        assertThat(advice.suggestions()).isNotEmpty();
        assertThat(advice.note()).contains("未配置 AI");
    }

    @Test
    void fallsBackWhenGeneratorThrows() {
        AiProperties properties = new AiProperties();
        properties.setApiKey("test-key");
        StudyAdviceService service = new StudyAdviceService(
                c -> {
                    throw new IllegalStateException("boom");
                }, rules, properties);

        StudyAdviceVO advice = service.advice(1L, comparison);

        assertThat(advice.source()).isEqualTo("RULE");
        assertThat(advice.note()).contains("AI 建议暂不可用");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=StudyAdviceServiceTest test`

Expected: 编译失败（`StudyAdviceService`、`StudyAdviceVO` 不存在）。

- [ ] **Step 3: 创建 VO 与服务**

`StudyAdviceVO.java`：

```java
package com.score.vo;

import java.time.Instant;
import java.util.List;

public record StudyAdviceVO(String source, List<String> suggestions,
                            Instant generatedAt, boolean cached, String note) {
}
```

`StudyAdviceService.java`：

```java
package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.MyComparisonVO;
import com.score.vo.StudyAdviceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class StudyAdviceService {

    private final AdviceGenerator adviceGenerator;
    private final RuleAdviceGenerator ruleAdviceGenerator;
    private final AiProperties properties;
    private final Map<String, CachedAdvice> cache = new ConcurrentHashMap<>();

    public StudyAdviceVO advice(Long studentId, MyComparisonVO comparison) {
        String key = studentId + ":" + comparison.base().sessionId()
                + ":" + comparison.target().sessionId();
        Instant now = Instant.now();

        CachedAdvice cached = cache.get(key);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            StudyAdviceVO value = cached.advice();
            return new StudyAdviceVO(value.source(), value.suggestions(),
                    value.generatedAt(), true, value.note());
        }
        cache.remove(key);

        Optional<List<String>> ai;
        try {
            ai = adviceGenerator.generate(comparison);
        } catch (RuntimeException e) {
            ai = Optional.empty();
        }

        StudyAdviceVO advice;
        if (ai.isPresent()) {
            advice = new StudyAdviceVO("AI", ai.get(), now, false, null);
        } else {
            String note = properties.configured()
                    ? "AI 建议暂不可用，已使用规则建议"
                    : "未配置 AI，已使用规则建议";
            advice = new StudyAdviceVO("RULE", ruleAdviceGenerator.generate(comparison),
                    now, false, note);
        }

        cache.put(key, new CachedAdvice(advice,
                now.plus(Duration.ofMinutes(properties.getCacheMinutes()))));
        return advice;
    }

    private record CachedAdvice(StudyAdviceVO advice, Instant expiresAt) {
    }
}
```

- [ ] **Step 4: 运行单元测试**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=StudyAdviceServiceTest test`

Expected: PASS。

- [ ] **Step 5: 补齐 ScoreService / Controller**

`ScoreService` 增加字段：

```java
private final StudyAdviceService studyAdviceService;
```

增加方法：

```java
public StudyAdviceVO myAdvice(Long baseSessionId, Long targetSessionId) {
    Student student = currentStudent();
    MyComparisonVO comparison = myComparison(student, baseSessionId, targetSessionId);
    return studyAdviceService.advice(student.getId(), comparison);
}
```

补充 import：`StudyAdviceVO`。

创建 `backend/src/main/java/com/score/dto/AdviceRequest.java`：

```java
package com.score.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class AdviceRequest {
    @NotNull(message = "请选择基准考试")
    private Long baseSessionId;

    @NotNull(message = "请选择对比考试")
    private Long targetSessionId;
}
```

`ScoreController` 增加 import：

```java
import com.score.dto.AdviceRequest;
import com.score.vo.StudyAdviceVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
```

增加端点：

```java
@PostMapping("/my/advice")
@PreAuthorize("hasRole('STUDENT')")
public Result<StudyAdviceVO> myAdvice(@Valid @RequestBody AdviceRequest request) {
    return Result.ok(scoreService.myAdvice(request.getBaseSessionId(), request.getTargetSessionId()));
}
```

- [ ] **Step 6: 增加集成测试**

在 `ScoreIT` 末尾增加：

```java
@Test
void adviceFallsBackToRulesWhenAiNotConfigured() throws Exception {
    ExamSession base = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "第一次月考"));
    ExamSession target = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "期中考试"));

    String body = """
            {"baseSessionId":%d,"targetSessionId":%d}"""
            .formatted(base.getId(), target.getId());

    mockMvc.perform(post("/api/scores/my/advice")
                    .header("Authorization", "Bearer " + studentToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.source").value("RULE"))
            .andExpect(jsonPath("$.data.suggestions.length()").value(org.hamcrest.Matchers.greaterThan(0)))
            .andExpect(jsonPath("$.data.note").value("未配置 AI，已使用规则建议"));
}
```

- [ ] **Step 7: 运行集成测试**

Run: `cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -q -Dtest=ScoreIT test`

Expected: PASS（测试 profile 的 `app.ai.api-key` 为空，不发起网络请求）。

- [ ] **Step 8: 提交**

```bash
git add backend/src/main/java/com/score/vo/StudyAdviceVO.java \
        backend/src/main/java/com/score/service/StudyAdviceService.java \
        backend/src/main/java/com/score/dto/AdviceRequest.java \
        backend/src/main/java/com/score/service/ScoreService.java \
        backend/src/main/java/com/score/controller/ScoreController.java \
        backend/src/test/java/com/score/service/StudyAdviceServiceTest.java \
        backend/src/test/java/com/score/ScoreIT.java
git commit -m "feat: add cached AI study advice endpoint"
```

---

## Task 5: 前端 API 与格式化工具

**Files:**
- Modify: `frontend/src/api/index.js`
- Create: `frontend/src/utils/comparison.js`
- Create: `frontend/src/utils/comparison.test.js`

- [ ] **Step 1: 写失败的测试**

`frontend/src/utils/comparison.test.js`：

```js
import { describe, expect, it } from 'vitest'
import { deltaClass, formatDelta, formatRankDelta } from './comparison'

describe('comparison formatting', () => {
  it('formats score deltas', () => {
    expect(formatDelta(null)).toBe('—')
    expect(formatDelta(30)).toBe('+30')
    expect(formatDelta(-1.3)).toBe('-1.3')
    expect(formatDelta(0)).toBe('0')
  })

  it('formats rank deltas', () => {
    expect(formatRankDelta(null)).toBe('—')
    expect(formatRankDelta(8)).toBe('↑8')
    expect(formatRankDelta(-5)).toBe('↓5')
    expect(formatRankDelta(0)).toBe('持平')
  })

  it('classifies deltas for colors', () => {
    expect(deltaClass(1)).toBe('up')
    expect(deltaClass(-1)).toBe('down')
    expect(deltaClass(0)).toBe('flat')
    expect(deltaClass(null)).toBe('flat')
  })
})
```

- [ ] **Step 2: 运行确认失败**

Run: `cd frontend && npm test -- comparison.test.js`

Expected: FAIL（模块不存在）。

- [ ] **Step 3: 实现工具**

`frontend/src/utils/comparison.js`：

```js
/**
 * @param {number|null|undefined} value
 * @returns {string}
 */
export function formatDelta(value) {
  if (value === null || value === undefined || value === '') return '—'
  const number = Number(value)
  if (Number.isNaN(number)) return '—'
  return `${number > 0 ? '+' : ''}${number}`
}

/**
 * 排名变化：正数表示名次前进。
 * @param {number|null|undefined} value
 * @returns {string}
 */
export function formatRankDelta(value) {
  if (value === null || value === undefined || value === '') return '—'
  const number = Number(value)
  if (Number.isNaN(number)) return '—'
  if (number > 0) return `↑${number}`
  if (number < 0) return `↓${Math.abs(number)}`
  return '持平'
}

/**
 * @param {number|null|undefined} value
 * @returns {'up'|'down'|'flat'}
 */
export function deltaClass(value) {
  if (value === null || value === undefined || value === '') return 'flat'
  const number = Number(value)
  if (Number.isNaN(number) || number === 0) return 'flat'
  return number > 0 ? 'up' : 'down'
}
```

- [ ] **Step 4: 更新 API 客户端**

`frontend/src/api/index.js` 的 `scoreApi` 增加：

```js
myComparison: (baseSessionId, targetSessionId) =>
  request.get('/scores/my/comparison', { params: { baseSessionId, targetSessionId } }),
myAdvice: (baseSessionId, targetSessionId) =>
  request.post('/scores/my/advice', { baseSessionId, targetSessionId })
```

- [ ] **Step 5: 运行测试**

Run: `cd frontend && npm test`

Expected: 全部 PASS。

- [ ] **Step 6: 提交**

```bash
git add frontend/src/api/index.js frontend/src/utils/comparison.js frontend/src/utils/comparison.test.js
git commit -m "feat: add comparison formatting and APIs"
```

---

## Task 6: 学生端对比卡片

**Files:**
- Modify: `frontend/src/views/MyScores.vue`

- [ ] **Step 1: 模板增加卡片**

在「考试总分与排名」卡片之后、趋势卡片之前插入：

```html
<el-card v-if="sessions.length >= 2" class="block">
  <template #header>
    <div class="card-header">
      <span>两次考试对比</span>
      <div class="compare-controls">
        <el-select v-model="baseSessionId" style="width: 210px" @change="loadComparison">
          <el-option v-for="s in sessions" :key="s.sessionId" :label="sessionLabel(s)"
                     :value="s.sessionId" :disabled="s.sessionId === targetSessionId" />
        </el-select>
        <el-button circle @click="swap" title="交换">⇄</el-button>
        <el-select v-model="targetSessionId" style="width: 210px" @change="loadComparison">
          <el-option v-for="s in sessions" :key="s.sessionId" :label="sessionLabel(s)"
                     :value="s.sessionId" :disabled="s.sessionId === baseSessionId" />
        </el-select>
      </div>
    </div>
  </template>

  <template v-if="comparison">
    <el-row :gutter="16" justify="center">
      <el-col :span="8">
        <div class="stat">
          <span>总分变化</span>
          <strong :class="deltaClass(comparison.totalDelta)">
            {{ formatDelta(comparison.totalDelta) }}
          </strong>
        </div>
      </el-col>
      <el-col :span="8">
        <div class="stat">
          <span>班级排名变化</span>
          <strong :class="deltaClass(comparison.classRankDelta)">
            {{ formatRankDelta(comparison.classRankDelta) }}
          </strong>
        </div>
      </el-col>
      <el-col :span="8">
        <div class="stat">
          <span>年级排名变化</span>
          <strong :class="deltaClass(comparison.gradeRankDelta)">
            {{ formatRankDelta(comparison.gradeRankDelta) }}
          </strong>
        </div>
      </el-col>
    </el-row>

    <BaseChart :option="comparisonChart" height="340px" />

    <el-table :data="comparison.subjects" stripe class="subject-table">
      <el-table-column prop="courseName" label="科目" />
      <el-table-column label="基准" width="150">
        <template #default="{ row }">
          {{ row.baseScore ?? '—' }}
          <span class="muted">({{ row.baseRate ?? '—' }}%)</span>
        </template>
      </el-table-column>
      <el-table-column label="对比" width="150">
        <template #default="{ row }">
          {{ row.targetScore ?? '—' }}
          <span class="muted">({{ row.targetRate ?? '—' }}%)</span>
        </template>
      </el-table-column>
      <el-table-column label="得分率变化" width="120">
        <template #default="{ row }">
          <span :class="deltaClass(row.rateDelta)">{{ formatDelta(row.rateDelta) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="班级排名变化" width="130">
        <template #default="{ row }">{{ formatRankDelta(row.classRankDelta) }}</template>
      </el-table-column>
      <el-table-column label="年级排名变化" width="130">
        <template #default="{ row }">{{ formatRankDelta(row.gradeRankDelta) }}</template>
      </el-table-column>
    </el-table>

    <div class="advice">
      <div class="advice-header">
        <span>学习建议</span>
        <el-button type="primary" :loading="adviceLoading" @click="generateAdvice">
          生成 AI 建议
        </el-button>
      </div>
      <template v-if="advice">
        <el-tag :type="advice.source === 'AI' ? 'success' : 'info'" size="small">
          {{ advice.source === 'AI' ? 'AI 生成' : '规则生成' }}
        </el-tag>
        <el-alert v-if="advice.note" :title="advice.note" type="info"
                  :closable="false" show-icon class="advice-note" />
        <ol class="advice-list">
          <li v-for="(item, index) in advice.suggestions" :key="index">{{ item }}</li>
        </ol>
      </template>
    </div>
  </template>
</el-card>
```

- [ ] **Step 2: 脚本增加状态与逻辑**

在 `script setup` 中增加 import：

```js
import { deltaClass, formatDelta, formatRankDelta } from '../utils/comparison'
```

增加状态：

```js
const baseSessionId = ref(null)
const targetSessionId = ref(null)
const comparison = ref(null)
const advice = ref(null)
const adviceLoading = ref(false)
```

增加计算属性：

```js
const comparisonChart = computed(() => {
  const subjects = comparison.value?.subjects ?? []
  return {
    tooltip: { trigger: 'axis' },
    legend: { data: ['基准', '对比'] },
    xAxis: { type: 'category', data: subjects.map(item => item.courseName) },
    yAxis: { type: 'value', name: '得分率(%)', min: 0, max: 100 },
    series: [
      { name: '基准', type: 'bar', data: subjects.map(item => item.baseRate) },
      { name: '对比', type: 'bar', data: subjects.map(item => item.targetRate) }
    ]
  }
})
```

增加函数：

```js
async function loadComparison() {
  if (!baseSessionId.value || !targetSessionId.value
      || baseSessionId.value === targetSessionId.value) {
    comparison.value = null
    return
  }
  comparison.value = await scoreApi.myComparison(baseSessionId.value, targetSessionId.value)
  advice.value = null
}

function swap() {
  const current = baseSessionId.value
  baseSessionId.value = targetSessionId.value
  targetSessionId.value = current
  loadComparison()
}

async function generateAdvice() {
  if (!comparison.value) return
  adviceLoading.value = true
  try {
    advice.value = await scoreApi.myAdvice(baseSessionId.value, targetSessionId.value)
  } finally {
    adviceLoading.value = false
  }
}
```

在 `onMounted` 的 `sessions.value = await scoreApi.mySessions()` 之后增加：

```js
if (sessions.value.length >= 2) {
  baseSessionId.value = sessions.value[1].sessionId
  targetSessionId.value = sessions.value[0].sessionId
  await loadComparison()
}
```

- [ ] **Step 3: 增加样式**

```css
.compare-controls {
  display: flex;
  align-items: center;
  gap: 8px;
}
.muted {
  color: #909399;
  font-size: 12px;
}
.advice {
  margin-top: 20px;
}
.advice-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}
.advice-note {
  margin-top: 12px;
}
.advice-list {
  margin: 12px 0 0 20px;
  padding: 0;
  color: #303133;
  line-height: 1.8;
}
.up {
  color: #67c23a;
}
.down {
  color: #f56c6c;
}
.flat {
  color: #909399;
}
```

- [ ] **Step 4: 构建验证**

Run: `cd frontend && npm run build`

Expected: 构建成功。

- [ ] **Step 5: 提交**

```bash
git add frontend/src/views/MyScores.vue
git commit -m "feat: show exam comparison and AI advice"
```

---

## Task 7: 文档与忽略规则

**Files:**
- Modify: `.gitignore`
- Modify: `README.md`

- [ ] **Step 1: 忽略本地环境文件**

在 `.gitignore` 末尾增加：

```
.env
```

- [ ] **Step 2: README 增加 AI 配置**

在「快速开始」之后增加：

```markdown
## AI 学习建议（可选）

学生端「两次考试对比」支持调用火山方舟 DeepSeek 生成改进建议。未配置密钥时自动使用规则建议，页面功能不受影响。

```bash
export ARK_API_KEY="你的方舟 API Key"
export ARK_BASE_URL="https://ark.cn-beijing.volces.com/api/v3"   # 可选
export ARK_MODEL="deepseek-v4-1-flash-261017"                    # 可选
cd backend && ./mvnw spring-boot:run
```

- 密钥只从环境变量读取，不要写入 `application.yml` 或提交到 Git。
- 建议使用单独的 API Key，并定期轮换。
- 发送给模型的内容只有科目、得分率和排名变化，不含姓名、学号或身份证号。
```

- [ ] **Step 3: 提交**

```bash
git add .gitignore README.md
git commit -m "docs: document AI advice configuration"
```

---

## Task 8: 全量验证

**Files:** 无新增，修复验证中发现的问题。

- [ ] **Step 1: 后端全量测试**

```bash
cd backend
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw -B test
```

Expected: 全部 PASS，`BUILD SUCCESS`。

- [ ] **Step 2: 前端测试与构建**

```bash
cd frontend
npm test
npm run build
```

Expected: Vitest 全部通过；构建成功。

- [ ] **Step 3: 无密钥降级验证**

重启后端（不设置 `ARK_API_KEY`），学生登录后调用：

```bash
STOKEN=$(curl -s -X POST http://localhost:5173/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"HST2026001","password":"123456"}' \
  | python3 -c 'import sys,json; print(json.load(sys.stdin)["data"]["token"])')

curl -s http://localhost:5173/api/scores/my/comparison \
  -G --data-urlencode 'baseSessionId=10' --data-urlencode 'targetSessionId=4' \
  -H "Authorization: Bearer $STOKEN"

curl -s -X POST http://localhost:5173/api/scores/my/advice \
  -H "Authorization: Bearer $STOKEN" -H 'Content-Type: application/json' \
  -d '{"baseSessionId":10,"targetSessionId":4}'
```

Expected: 对比返回总分 +30.0、班级排名 +8、年级排名 `null`；建议返回 `source=RULE`。

- [ ] **Step 4: 有密钥 AI 验证**

```bash
export ARK_API_KEY="<你的密钥>"
cd backend && JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-20.jdk/Contents/Home ./mvnw spring-boot:run
```

再次调用上的 `/api/scores/my/advice`，Expected: `source=AI`，3 条中文建议。

- [ ] **Step 5: 浏览器验证**

打开 <http://localhost:5173>，学生 `HST2026001/123456` 登录：

1. 进入「我的成绩」，看到「两次考试对比」卡片；
2. 选择 2026年10月月考 / 2026年11月月考，检查总分 +30、班级排名 ↑8、年级排名“—”；
3. 检查各科柱状图与明细表；
4. 点击「生成 AI 建议」，确认来源标签与建议列表；
5. 截图保存。

- [ ] **Step 6: 提交**

```bash
git status --short
git add -u
git commit -m "test: verify exam comparison and AI advice"
```

---

## 自查

- **Spec 覆盖**：对比计算、两个接口、DeepSeek 接入、规则降级、缓存、前端卡片、配置文档、测试均有对应任务。
- **无占位符**：所有代码步骤均给出实际实现。
- **类型一致**：`MyComparisonVO` / `ComparisonSubjectVO` / `StudyAdviceVO` 字段在前后端任务中一致；`baseSessionId` / `targetSessionId` 均为 `Long`。
- **安全**：密钥只从 `ARK_API_KEY` 读取；测试 profile 显式置空；Prompt 不含个人信息。
