# 成绩单图片导入 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 管理员在成绩录入页一次上传多张成绩单图片，后端调用 DeepSeek 视觉模型识别，前端逐张预览编辑后批量写入成绩与总分排名。

**Architecture:** 每张图片一次 `analyze` 请求，前端并发 3；后端用共享 `ArkChatClient` 调 Ark OpenAI 兼容视觉接口，`ScoreSheetParser` 解析 JSON，`ScoreImportService` 完成场次/学生/科目匹配；前端预览确认后调用 `confirm`，后端一个事务 upsert `score` 与 `exam_result`。

**Tech Stack:** Java 25 / Spring Boot 4.2 / Spring `RestClient` / Jackson 3 / MyBatis-Plus / Vue 3 / Element Plus / Vitest

---

## 文件结构

### 后端

- Create: `backend/src/main/java/com/score/service/ArkChatClient.java`
- Modify: `backend/src/main/java/com/score/service/ArkAdviceGenerator.java`
- Create: `backend/src/main/java/com/score/service/ParsedSubject.java`
- Create: `backend/src/main/java/com/score/service/ParsedScoreSheet.java`
- Create: `backend/src/main/java/com/score/service/ScoreSheetParser.java`
- Create: `backend/src/main/java/com/score/service/ScoreImageAnalyzer.java`
- Create: `backend/src/main/java/com/score/service/ArkScoreImageAnalyzer.java`
- Create: `backend/src/main/java/com/score/service/ScoreImportService.java`
- Create: `backend/src/main/java/com/score/controller/ScoreImportController.java`
- Create: `backend/src/main/java/com/score/dto/ScoreImportConfirmRequest.java`
- Create: `backend/src/main/java/com/score/dto/ScoreImportRowRequest.java`
- Create: `backend/src/main/java/com/score/dto/ScoreImportSubjectRequest.java`
- Create: `backend/src/main/java/com/score/vo/ImportImageResultVO.java`
- Create: `backend/src/main/java/com/score/vo/ImportSubjectVO.java`
- Create: `backend/src/main/java/com/score/vo/StudentCandidateVO.java`
- Create: `backend/src/main/java/com/score/vo/ScoreImportResultVO.java`
- Create: `backend/src/main/java/com/score/vo/ExamSessionDetailVO.java`
- Create: `backend/src/main/java/com/score/vo/ExamDetailVO.java`
- Modify: `backend/src/main/java/com/score/service/ExamService.java`
- Modify: `backend/src/main/java/com/score/controller/ExamController.java`
- Modify: `backend/src/main/java/com/score/service/StudentService.java`
- Modify: `backend/src/main/resources/application.yml`
- Create: `backend/src/test/java/com/score/service/ScoreSheetParserTest.java`
- Create: `backend/src/test/java/com/score/service/ArkScoreImageAnalyzerTest.java`
- Create: `backend/src/test/java/com/score/ScoreImportIT.java`
- Modify: `backend/src/test/java/com/score/ExamIT.java`
- Modify: `backend/src/test/java/com/score/StudentIT.java`

### 前端

- Modify: `frontend/src/api/index.js`
- Create: `frontend/src/utils/scoreImport.js`
- Create: `frontend/src/utils/scoreImport.test.js`
- Create: `frontend/src/components/ScoreImageImportDialog.vue`
- Modify: `frontend/src/views/Scores.vue`

### 文档

- Modify: `README.md`

---

## Task 1: 共享 Ark 客户端

**Files:**
- Create: `backend/src/main/java/com/score/service/ArkChatClient.java`
- Modify: `backend/src/main/java/com/score/service/ArkAdviceGenerator.java`
- Modify: `backend/src/test/java/com/score/service/ArkAdviceGeneratorTest.java`

- [ ] **Step 1: 创建 ArkChatClient**

```java
package com.score.service;

import com.score.config.AiProperties;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ArkChatClient {

    private final AiProperties properties;
    private RestClient restClient;

    public Optional<String> complete(List<Map<String, Object>> messages,
                                     int maxTokens, boolean jsonMode) {
        if (!properties.configured()) {
            return Optional.empty();
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", properties.getModel());
            body.put("messages", messages);
            body.put("max_tokens", maxTokens);
            body.put("thinking", Map.of("type", "disabled"));
            body.put("stream", false);
            if (jsonMode) {
                body.put("response_format", Map.of("type", "json_object"));
            }

            JsonNode response = client().post()
                    .uri(properties.getBaseUrl() + "/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            String content = response == null ? null
                    : response.path("choices").path(0).path("message").path("content").asString();
            return content == null || content.isBlank()
                    ? Optional.empty() : Optional.of(content);
        } catch (RestClientResponseException e) {
            log.warn("Ark request failed with status {}", e.getStatusCode().value());
            return Optional.empty();
        } catch (RestClientException e) {
            log.warn("Ark request failed: {}", e.getClass().getSimpleName());
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Ark response unreadable: {}", e.getClass().getSimpleName());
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
}
```

- [ ] **Step 2: 重构 ArkAdviceGenerator**

把 `ArkAdviceGenerator` 改为：

```java
package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.ComparisonSubjectVO;
import com.score.vo.MyComparisonVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ArkAdviceGenerator implements AdviceGenerator {

    private static final String SYSTEM_PROMPT = """
            你是一位高中学习规划老师。根据两次考试的各科得分率和排名变化，给出 3 条具体、可执行、按优先级排序的改进建议。
            要求：中文；每条不超过 60 字；只输出建议列表，不要寒暄；不要提及学生姓名或任何个人信息。
            """;

    private final AiProperties properties;
    private final ArkChatClient chatClient;

    @Override
    public Optional<List<String>> generate(MyComparisonVO comparison) {
        if (!properties.configured()) {
            return Optional.empty();
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt(comparison)));
        return chatClient.complete(messages, properties.getMaxTokens(), false)
                .flatMap(this::parseSuggestions);
    }

    // userPrompt / parseSuggestions / value / signed 保持现有实现不变
}
```

保留现有的 `userPrompt`、`parseSuggestions`、`value`、`signed` 方法；删除 `restClient`、`client()`、`requestBody()` 及相关 import。

- [ ] **Step 3: 更新 ArkAdviceGeneratorTest 构造**

```java
private final AiProperties properties = new AiProperties();
private final ArkAdviceGenerator generator =
        new ArkAdviceGenerator(properties, new ArkChatClient(properties));
```

- [ ] **Step 4: 运行测试**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ArkAdviceGeneratorTest,StudyAdviceServiceTest test`

Expected: PASS。

- [ ] **Step 5: 提交**

```bash
git add backend/src/main/java/com/score/service/ArkChatClient.java \
        backend/src/main/java/com/score/service/ArkAdviceGenerator.java \
        backend/src/test/java/com/score/service/ArkAdviceGeneratorTest.java
git commit -m "refactor: share Ark chat client"
```

---

## Task 2: 成绩单解析器

**Files:**
- Create: `backend/src/main/java/com/score/service/ParsedSubject.java`
- Create: `backend/src/main/java/com/score/service/ParsedScoreSheet.java`
- Create: `backend/src/main/java/com/score/service/ScoreSheetParser.java`
- Create: `backend/src/test/java/com/score/service/ScoreSheetParserTest.java`

- [ ] **Step 1: 写失败的测试**

```java
package com.score.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ScoreSheetParserTest {

    private final ScoreSheetParser parser = new ScoreSheetParser(JsonMapper.builder().build());

    @Test
    void parsesEnglishKeys() {
        String json = """
                {"studentName":"测试学生","examName":"2026年12月月考",
                 "subjects":[{"courseName":"语文","score":88,"classRank":3,"gradeRank":12}],
                 "totalScore":259,"classRank":12,"gradeRank":45}""";
        ParsedScoreSheet sheet = parser.parse(json).orElseThrow();
        assertThat(sheet.studentName()).isEqualTo("测试学生");
        assertThat(sheet.examName()).isEqualTo("2026年12月月考");
        assertThat(sheet.totalScore()).isEqualByComparingTo("259");
        assertThat(sheet.subjects()).hasSize(1);
        assertThat(sheet.subjects().get(0).courseName()).isEqualTo("语文");
        assertThat(sheet.subjects().get(0).score()).isEqualByComparingTo("88");
    }

    @Test
    void parsesChineseKeysAndObjectSubjects() {
        String json = """
                {"姓名":"测试学生","考试名称":"2026年12月月考",
                 "各科分数":{"语文":88,"数学":"92分"},"总分":259,
                 "班级排名":12,"年级排名":45}""";
        ParsedScoreSheet sheet = parser.parse(json).orElseThrow();
        assertThat(sheet.studentName()).isEqualTo("测试学生");
        assertThat(sheet.subjects()).extracting(ParsedSubject::courseName)
                .containsExactly("语文", "数学");
        assertThat(sheet.subjects().get(1).score()).isEqualByComparingTo("92");
    }

    @Test
    void stripsCodeFenceAndNumbersWithUnits() {
        String json = """
                ```json
                {"studentName":"测试学生","subjects":[{"courseName":"英语","score":"79分"}]}
                ```""";
        ParsedScoreSheet sheet = parser.parse(json).orElseThrow();
        assertThat(sheet.subjects().get(0).score()).isEqualByComparingTo("79");
    }

    @Test
    void invalidJsonReturnsEmpty() {
        assertThat(parser.parse("not json")).isEmpty();
        assertThat(parser.parse(null)).isEmpty();
        assertThat(parser.parse("{\"studentName\":\"测试\"}")).isEmpty();
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ScoreSheetParserTest test`

Expected: 编译失败。

- [ ] **Step 3: 创建记录**

`ParsedSubject.java`：

```java
package com.score.service;

import java.math.BigDecimal;

public record ParsedSubject(String courseName, BigDecimal score,
                            Integer classRank, Integer gradeRank) {
}
```

`ParsedScoreSheet.java`：

```java
package com.score.service;

import java.math.BigDecimal;
import java.util.List;

public record ParsedScoreSheet(String studentName, String examName,
                               List<ParsedSubject> subjects,
                               BigDecimal totalScore, Integer classRank, Integer gradeRank) {
}
```

- [ ] **Step 4: 实现解析器**

```java
package com.score.service;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class ScoreSheetParser {

    private final ObjectMapper objectMapper;

    public ScoreSheetParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Optional<ParsedScoreSheet> parse(String content) {
        if (content == null || content.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(stripFences(content));
            if (root == null || !root.isObject()) {
                return Optional.empty();
            }
            List<ParsedSubject> subjects = parseSubjects(
                    first(root, "subjects", "各科分数", "科目", "scores"));
            if (subjects.isEmpty()) {
                subjects = parseFlatSubjects(root);
            }
            if (subjects.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new ParsedScoreSheet(
                    text(root, "studentName", "姓名", "name"),
                    text(root, "examName", "考试名称", "考试"),
                    subjects,
                    decimal(first(root, "totalScore", "总分", "总分-得分", "total")),
                    integer(first(root, "classRank", "班级排名", "班次", "总分-班次")),
                    integer(first(root, "gradeRank", "年级排名", "级次", "总分-级次"))));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private List<ParsedSubject> parseSubjects(JsonNode node) {
        List<ParsedSubject> subjects = new ArrayList<>();
        if (node == null || node.isNull()) {
            return subjects;
        }
        if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                ParsedSubject subject = parseSubject(node.get(i), null);
                if (subject != null) {
                    subjects.add(subject);
                }
            }
        } else if (node.isObject()) {
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                ParsedSubject subject = parseSubject(entry.getValue(), entry.getKey());
                if (subject != null) {
                    subjects.add(subject);
                }
            }
        }
        return subjects;
    }

    private ParsedSubject parseSubject(JsonNode node, String fallbackName) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber() || node.isString()) {
            BigDecimal score = decimal(node);
            return fallbackName == null || score == null
                    ? null : new ParsedSubject(fallbackName, score, null, null);
        }
        if (!node.isObject()) {
            return null;
        }
        String name = text(node, "courseName", "name", "科目", "课程");
        if (name == null) {
            name = fallbackName;
        }
        if (name == null || name.isBlank()) {
            return null;
        }
        return new ParsedSubject(name,
                decimal(first(node, "score", "得分")),
                integer(first(node, "classRank", "班级排名", "班次")),
                integer(first(node, "gradeRank", "年级排名", "级次")));
    }

    private List<ParsedSubject> parseFlatSubjects(JsonNode root) {
        List<ParsedSubject> subjects = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : root.properties()) {
            String key = entry.getKey();
            if (!key.endsWith("得分") || key.startsWith("总分")) {
                continue;
            }
            String name = key.replaceAll("[-－]?得分$", "").trim();
            BigDecimal score = decimal(entry.getValue());
            if (!name.isBlank() && score != null) {
                subjects.add(new ParsedSubject(name, score, null, null));
            }
        }
        return subjects;
    }

    private JsonNode first(JsonNode node, String... keys) {
        for (String key : keys) {
            JsonNode value = node.get(key);
            if (value != null && !value.isNull()) {
                return value;
            }
        }
        return null;
    }

    private String text(JsonNode node, String... keys) {
        JsonNode value = first(node, keys);
        if (value == null) {
            return null;
        }
        String text = value.asString();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private BigDecimal decimal(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        String text = node.asString()
                .replace("分", "")
                .replace(",", "")
                .replaceAll("[^0-9.\\-]", "")
                .trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer integer(JsonNode node) {
        BigDecimal value = decimal(node);
        return value == null ? null : value.intValue();
    }

    private String stripFences(String content) {
        String text = content.trim();
        if (text.startsWith("```")) {
            text = text.replaceFirst("^```(?:json)?\\s*", "");
            text = text.replaceFirst("\\s*```$", "");
        }
        return text.trim();
    }
}
```

- [ ] **Step 5: 运行测试**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ScoreSheetParserTest test`

Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/score/service/ParsedSubject.java \
        backend/src/main/java/com/score/service/ParsedScoreSheet.java \
        backend/src/main/java/com/score/service/ScoreSheetParser.java \
        backend/src/test/java/com/score/service/ScoreSheetParserTest.java
git commit -m "feat: parse score sheet JSON"
```

---

## Task 3: 视觉识别器

**Files:**
- Create: `backend/src/main/java/com/score/service/ScoreImageAnalyzer.java`
- Create: `backend/src/main/java/com/score/service/ArkScoreImageAnalyzer.java`
- Create: `backend/src/test/java/com/score/service/ArkScoreImageAnalyzerTest.java`

- [ ] **Step 1: 写失败的测试**

```java
package com.score.service;

import com.score.config.AiProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ArkScoreImageAnalyzerTest {

    @Test
    void sendsImageAndParsesResult() {
        AiProperties properties = new AiProperties();
        properties.setApiKey("test-key");
        ArkChatClient client = mock(ArkChatClient.class);
        String json = """
                {"studentName":"测试学生","subjects":[{"courseName":"语文","score":88}]}""";
        when(client.complete(any(), anyInt(), eq(true))).thenReturn(Optional.of(json));

        ArkScoreImageAnalyzer analyzer = new ArkScoreImageAnalyzer(
                properties, client, new ScoreSheetParser(JsonMapper.builder().build()));
        Optional<ParsedScoreSheet> result = analyzer.analyze(
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47}, "image/png");

        assertThat(result).isPresent();
        assertThat(result.get().studentName()).isEqualTo("测试学生");
        assertThat(result.get().subjects().get(0).score()).isEqualByComparingTo("88");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ArkScoreImageAnalyzerTest test`

Expected: 编译失败。

- [ ] **Step 3: 实现接口与识别器**

`ScoreImageAnalyzer.java`：

```java
package com.score.service;

import java.util.Optional;

public interface ScoreImageAnalyzer {
    Optional<ParsedScoreSheet> analyze(byte[] image, String mimeType);
}
```

`ArkScoreImageAnalyzer.java`：

```java
package com.score.service;

import com.score.config.AiProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ArkScoreImageAnalyzer implements ScoreImageAnalyzer {

    private static final String SYSTEM_PROMPT =
            "你是严谨的成绩单 OCR 助手。只提取图片中明确出现的信息，不要猜测。";
    private static final String USER_PROMPT = """
            提取 studentName、examName、subjects[{courseName,score,classRank,gradeRank}]、
            totalScore、classRank、gradeRank。只输出 JSON，缺失字段用 null。
            """;
    private static final int MAX_TOKENS = 1200;

    private final AiProperties properties;
    private final ArkChatClient chatClient;
    private final ScoreSheetParser parser;

    @Override
    public Optional<ParsedScoreSheet> analyze(byte[] image, String mimeType) {
        if (image == null || image.length == 0 || !properties.configured()) {
            return Optional.empty();
        }
        String base64 = Base64.getEncoder().encodeToString(image);
        String dataUri = "data:" + mimeType + ";base64," + base64;
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", List.of(
                        Map.of("type", "image_url",
                                "image_url", Map.of("url", dataUri)),
                        Map.of("type", "text", "text", USER_PROMPT))));
        return chatClient.complete(messages, MAX_TOKENS, true).flatMap(parser::parse);
    }
}
```

- [ ] **Step 4: 运行测试**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ArkScoreImageAnalyzerTest test`

Expected: PASS。

- [ ] **Step 5: 提交**

```bash
git add backend/src/main/java/com/score/service/ScoreImageAnalyzer.java \
        backend/src/main/java/com/score/service/ArkScoreImageAnalyzer.java \
        backend/src/test/java/com/score/service/ArkScoreImageAnalyzerTest.java
git commit -m "feat: add Ark vision score sheet analyzer"
```

---

## Task 4: 场次详情接口

**Files:**
- Create: `backend/src/main/java/com/score/vo/ExamSessionDetailVO.java`
- Create: `backend/src/main/java/com/score/vo/ExamDetailVO.java`
- Modify: `backend/src/main/java/com/score/service/ExamService.java`
- Modify: `backend/src/main/java/com/score/controller/ExamController.java`
- Modify: `backend/src/test/java/com/score/ExamIT.java`

- [ ] **Step 1: 写失败的测试**

在 `ExamIT` 增加：

```java
@Test
void sessionDetailReturnsExams() throws Exception {
    ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
            .eq(ExamSession::getName, "期中考试"));
    mockMvc.perform(get("/api/exams/sessions/" + session.getId())
                    .header("Authorization", "Bearer " + adminToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.name").value("期中考试"))
            .andExpect(jsonPath("$.data.exams.length()").value(3))
            .andExpect(jsonPath("$.data.exams[0].courseName").value("高等数学"))
            .andExpect(jsonPath("$.data.exams[0].fullScore").value(100));
}

@Test
void unknownSessionDetailReturnsNotFound() throws Exception {
    mockMvc.perform(get("/api/exams/sessions/999999")
                    .header("Authorization", "Bearer " + adminToken()))
            .andExpect(status().isNotFound());
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ExamIT test`

Expected: FAIL/编译失败。

- [ ] **Step 3: 创建 VO**

`ExamDetailVO.java`：

```java
package com.score.vo;

public record ExamDetailVO(Long examId, Long courseId, String courseName, Integer fullScore) {
}
```

`ExamSessionDetailVO.java`：

```java
package com.score.vo;

import java.time.LocalDate;
import java.util.List;

public record ExamSessionDetailVO(Long id, String name, LocalDate examDate,
                                  List<ExamDetailVO> exams) {
}
```

- [ ] **Step 4: 实现服务与接口**

`ExamService` 增加：

```java
public ExamSessionDetailVO sessionDetail(Long id) {
    ExamSession session = sessionMapper.selectById(id);
    if (session == null) {
        throw BusinessException.notFound("考试场次不存在");
    }
    List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
            .eq(Exam::getSessionId, id)
            .orderByAsc(Exam::getCourseId));
    Map<Long, Course> courses = exams.isEmpty() ? Map.of()
            : courseMapper.selectBatchIds(exams.stream().map(Exam::getCourseId).toList())
                    .stream().collect(Collectors.toMap(Course::getId, Function.identity()));
    List<ExamDetailVO> details = exams.stream()
            .filter(exam -> courses.containsKey(exam.getCourseId()))
            .map(exam -> new ExamDetailVO(exam.getId(), exam.getCourseId(),
                    courses.get(exam.getCourseId()).getName(), exam.getFullScore()))
            .toList();
    return new ExamSessionDetailVO(session.getId(), session.getName(), session.getExamDate(),
            details);
}
```

`ExamController` 增加：

```java
@GetMapping("/sessions/{id}")
@PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
public Result<ExamSessionDetailVO> sessionDetail(@PathVariable Long id) {
    return Result.ok(examService.sessionDetail(id));
}
```

补充 import：`ExamSessionDetailVO`、`ExamDetailVO`、`Function`、`Map`。

- [ ] **Step 5: 运行测试**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ExamIT test`

Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/score/vo/ExamDetailVO.java \
        backend/src/main/java/com/score/vo/ExamSessionDetailVO.java \
        backend/src/main/java/com/score/service/ExamService.java \
        backend/src/main/java/com/score/controller/ExamController.java \
        backend/src/test/java/com/score/ExamIT.java
git commit -m "feat: expose exam session detail"
```

---

## Task 5: 识别接口与匹配

**Files:**
- Create: `backend/src/main/java/com/score/vo/StudentCandidateVO.java`
- Create: `backend/src/main/java/com/score/vo/ImportSubjectVO.java`
- Create: `backend/src/main/java/com/score/vo/ImportImageResultVO.java`
- Create: `backend/src/main/java/com/score/service/ScoreImportService.java`
- Create: `backend/src/main/java/com/score/controller/ScoreImportController.java`
- Create: `backend/src/test/java/com/score/ScoreImportIT.java`

- [ ] **Step 1: 创建 VO**

`StudentCandidateVO.java`：

```java
package com.score.vo;

public record StudentCandidateVO(Long studentId, String studentNo, String name, String className) {
}
```

`ImportSubjectVO.java`：

```java
package com.score.vo;

import java.math.BigDecimal;

public record ImportSubjectVO(String courseName, Long courseId, Long examId, Integer fullScore,
                              BigDecimal score, Integer classRank, Integer gradeRank,
                              boolean matched) {
}
```

`ImportImageResultVO.java`：

```java
package com.score.vo;

import java.math.BigDecimal;
import java.util.List;

public record ImportImageResultVO(String fileName, boolean success, String error,
                                  String examName, Long sessionId, String sessionName,
                                  Long studentId, String studentName,
                                  List<StudentCandidateVO> studentCandidates,
                                  List<ImportSubjectVO> subjects,
                                  BigDecimal totalScore, Integer classRank, Integer gradeRank,
                                  List<String> warnings) {

    public static ImportImageResultVO failure(String fileName, String error) {
        return new ImportImageResultVO(fileName, false, error, null, null, null,
                null, null, List.of(), List.of(), null, null, null, List.of());
    }
}
```

- [ ] **Step 2: 实现 ScoreImportService.analyze**

```java
package com.score.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.score.common.BusinessException;
import com.score.entity.Course;
import com.score.entity.Exam;
import com.score.entity.ExamSession;
import com.score.entity.Student;
import com.score.mapper.CourseMapper;
import com.score.mapper.ExamMapper;
import com.score.mapper.ExamSessionMapper;
import com.score.mapper.StudentMapper;
import com.score.vo.ImportImageResultVO;
import com.score.vo.ImportSubjectVO;
import com.score.vo.StudentCandidateVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ScoreImportService {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final Map<String, String> COURSE_ALIASES = Map.of(
            "政治", "思想政治",
            "思政", "思想政治");

    private final ScoreImageAnalyzer analyzer;
    private final ExamSessionMapper sessionMapper;
    private final ExamMapper examMapper;
    private final CourseMapper courseMapper;
    private final StudentMapper studentMapper;

    public ImportImageResultVO analyze(MultipartFile file, Long defaultSessionId) {
        String fileName = file == null || file.getOriginalFilename() == null
                ? "image" : file.getOriginalFilename();
        byte[] bytes = validateImage(file);
        String mimeType = detectMimeType(bytes);

        Optional<ParsedScoreSheet> parsedOptional = analyzer.analyze(bytes, mimeType);
        if (parsedOptional.isEmpty()) {
            return ImportImageResultVO.failure(fileName,
                    "未能识别图片中的成绩信息，请确认图片清晰后重试");
        }
        ParsedScoreSheet parsed = parsedOptional.get();

        ExamSession session = null;
        if (StringUtils.hasText(parsed.examName())) {
            session = sessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                    .eq(ExamSession::getName, parsed.examName().trim()));
        }
        if (session == null && defaultSessionId != null) {
            session = sessionMapper.selectById(defaultSessionId);
        }

        List<Student> candidates = StringUtils.hasText(parsed.studentName())
                ? studentMapper.selectList(new LambdaQueryWrapper<Student>()
                        .eq(Student::getName, parsed.studentName().trim()))
                : List.of();
        Long studentId = candidates.size() == 1 ? candidates.get(0).getId() : null;
        String studentName = studentId != null ? candidates.get(0).getName() : parsed.studentName();

        Map<String, CourseExam> courseIndex = session == null
                ? Map.of() : loadCourseIndex(session.getId());

        List<ImportSubjectVO> subjects = new ArrayList<>();
        List<String> unmatched = new ArrayList<>();
        BigDecimal matchedSum = BigDecimal.ZERO;
        int matchedCount = 0;
        for (ParsedSubject subject : parsed.subjects()) {
            CourseExam matched = courseIndex.get(normalizeCourseName(subject.courseName()));
            if (matched == null) {
                unmatched.add(subject.courseName());
                subjects.add(new ImportSubjectVO(subject.courseName(), null, null, null,
                        subject.score(), subject.classRank(), subject.gradeRank(), false));
            } else {
                subjects.add(new ImportSubjectVO(subject.courseName(),
                        matched.course().getId(), matched.exam().getId(),
                        matched.exam().getFullScore(), subject.score(),
                        subject.classRank(), subject.gradeRank(), true));
                if (subject.score() != null) {
                    matchedSum = matchedSum.add(subject.score());
                    matchedCount++;
                }
            }
        }

        List<String> warnings = new ArrayList<>();
        if (session == null) {
            warnings.add("未匹配到考试场次，请手动选择");
        }
        if (studentId == null) {
            warnings.add(candidates.isEmpty() ? "未匹配到学生，请手动选择"
                    : "存在同名学生，请手动选择");
        }
        if (!unmatched.isEmpty()) {
            warnings.add("以下科目未在场次中找到：" + String.join("、", unmatched));
        }
        if (parsed.totalScore() == null) {
            warnings.add("图片未提供总分，导入时将使用各科之和");
        } else if (matchedCount > 0 && parsed.totalScore().compareTo(matchedSum) != 0) {
            warnings.add("总分与已匹配科目之和不一致，请核对");
        }

        List<StudentCandidateVO> candidateVOs = candidates.stream()
                .map(student -> new StudentCandidateVO(student.getId(), student.getStudentNo(),
                        student.getName(), student.getClassName()))
                .toList();

        return new ImportImageResultVO(fileName, true, null, parsed.examName(),
                session == null ? null : session.getId(),
                session == null ? null : session.getName(),
                studentId, studentName, candidateVOs, subjects,
                parsed.totalScore(), parsed.classRank(), parsed.gradeRank(), warnings);
    }

    private Map<String, CourseExam> loadCourseIndex(Long sessionId) {
        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, sessionId));
        if (exams.isEmpty()) {
            return Map.of();
        }
        Map<Long, Course> courses = courseMapper.selectBatchIds(
                        exams.stream().map(Exam::getCourseId).distinct().toList())
                .stream().collect(java.util.stream.Collectors.toMap(Course::getId,
                        java.util.function.Function.identity()));
        Map<String, CourseExam> index = new LinkedHashMap<>();
        for (Exam exam : exams) {
            Course course = courses.get(exam.getCourseId());
            if (course != null) {
                index.put(normalizeCourseName(course.getName()), new CourseExam(course, exam));
            }
        }
        return index;
    }

    private String normalizeCourseName(String name) {
        if (name == null) {
            return "";
        }
        String base = name.replaceAll("[（(].*?[）)]", "")
                .replace("得分", "")
                .replaceAll("\\s+", "")
                .trim();
        return COURSE_ALIASES.getOrDefault(base, base);
    }

    private byte[] validateImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("请选择图片");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException("单张图片不能超过 10MB");
        }
        try {
            byte[] bytes = file.getBytes();
            detectMimeType(bytes);
            return bytes;
        } catch (IOException e) {
            throw new BusinessException("图片读取失败");
        }
    }

    private String detectMimeType(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N'
                && bytes[3] == 'G' && bytes[4] == 0x0D && bytes[5] == 0x0A
                && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return "image/png";
        }
        if (bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "image/webp";
        }
        throw new BusinessException("仅支持 JPG、PNG、WebP 图片");
    }

    private record CourseExam(Course course, Exam exam) {
    }
}
```

- [ ] **Step 3: 创建控制器**

```java
package com.score.controller;

import com.score.common.Result;
import com.score.service.ScoreImportService;
import com.score.vo.ImportImageResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/scores/import")
@RequiredArgsConstructor
public class ScoreImportController {

    private final ScoreImportService importService;

    @PostMapping(value = "/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public Result<ImportImageResultVO> analyze(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) Long defaultSessionId) {
        return Result.ok(importService.analyze(file, defaultSessionId));
    }
}
```

- [ ] **Step 4: 写集成测试**

```java
package com.score;

import com.score.service.ParsedScoreSheet;
import com.score.service.ParsedSubject;
import com.score.service.ScoreImageAnalyzer;
import com.score.support.BaseIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ScoreImportIT extends BaseIntegrationTest {

    @MockitoBean
    private ScoreImageAnalyzer analyzer;

    private MockMultipartFile png() {
        return new MockMultipartFile("file", "score.png", "image/png",
                new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
    }

    @Test
    void analyzesImageAndMatchesSessionStudentCourse() throws Exception {
        ParsedScoreSheet sheet = new ParsedScoreSheet("2026001", "期中考试",
                List.of(new ParsedSubject("高等数学", new BigDecimal("99"), 1, 2)),
                new BigDecimal("99"), 1, 2);
        when(analyzer.analyze(any(), eq("image/png"))).thenReturn(Optional.of(sheet));
        Long sessionId = examSessionMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.ExamSession>()
                        .eq(com.score.entity.ExamSession::getName, "期中考试")).getId();
        Long studentId = studentMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.Student>()
                        .eq(com.score.entity.Student::getStudentNo, "2026001")).getId();

        mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.success").value(true))
                .andExpect(jsonPath("$.data.sessionId").value(sessionId))
                .andExpect(jsonPath("$.data.studentId").value(studentId))
                .andExpect(jsonPath("$.data.subjects[0].matched").value(true));
    }

    @Test
    void invalidFileRejected() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "x.png", "image/png",
                "abc".getBytes());
        mockMvc.perform(multipart("/api/scores/import/analyze").file(file)
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("仅支持 JPG、PNG、WebP 图片"));
    }

    @Test
    void teacherCannotAnalyze() throws Exception {
        mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isForbidden());
    }
}
```

- [ ] **Step 5: 运行测试**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ScoreImportIT test`

Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/score/vo/StudentCandidateVO.java \
        backend/src/main/java/com/score/vo/ImportSubjectVO.java \
        backend/src/main/java/com/score/vo/ImportImageResultVO.java \
        backend/src/main/java/com/score/service/ScoreImportService.java \
        backend/src/main/java/com/score/controller/ScoreImportController.java \
        backend/src/test/java/com/score/ScoreImportIT.java
git commit -m "feat: analyze score sheet images"
```

---

## Task 6: 确认导入与清理

**Files:**
- Create: `backend/src/main/java/com/score/dto/ScoreImportSubjectRequest.java`
- Create: `backend/src/main/java/com/score/dto/ScoreImportRowRequest.java`
- Create: `backend/src/main/java/com/score/dto/ScoreImportConfirmRequest.java`
- Create: `backend/src/main/java/com/score/vo/ScoreImportResultVO.java`
- Modify: `backend/src/main/java/com/score/service/ScoreImportService.java`
- Modify: `backend/src/main/java/com/score/controller/ScoreImportController.java`
- Modify: `backend/src/main/java/com/score/service/StudentService.java`
- Modify: `backend/src/test/java/com/score/ScoreImportIT.java`
- Modify: `backend/src/test/java/com/score/StudentIT.java`

- [ ] **Step 1: 创建 DTO/VO**

`ScoreImportSubjectRequest.java`：

```java
package com.score.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ScoreImportSubjectRequest {
    @NotNull(message = "请选择科目")
    private Long courseId;

    @NotNull(message = "分数不能为空")
    private BigDecimal score;

    private Integer classRank;
    private Integer gradeRank;
}
```

`ScoreImportRowRequest.java`：

```java
package com.score.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

@Data
public class ScoreImportRowRequest {
    @NotNull(message = "请选择考试场次")
    private Long sessionId;

    @NotNull(message = "请选择学生")
    private Long studentId;

    @Valid
    @NotEmpty(message = "至少导入一科成绩")
    private List<ScoreImportSubjectRequest> subjects;

    private BigDecimal totalScore;
    private Integer classRank;
    private Integer gradeRank;
}
```

`ScoreImportConfirmRequest.java`：

```java
package com.score.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class ScoreImportConfirmRequest {
    @Valid
    @NotEmpty(message = "没有需要导入的成绩")
    private List<ScoreImportRowRequest> rows;
}
```

`ScoreImportResultVO.java`：

```java
package com.score.vo;

import java.util.List;

public record ScoreImportResultVO(int importedRows, int importedScores, List<Long> sessionIds) {
}
```

- [ ] **Step 2: 实现 confirm**

在 `ScoreImportService` 增加依赖：

```java
private final ScoreMapper scoreMapper;
private final ExamResultMapper examResultMapper;
```

增加方法：

```java
@Transactional
public ScoreImportResultVO confirm(ScoreImportConfirmRequest request) {
    if (request.getRows() == null || request.getRows().isEmpty()) {
        throw new BusinessException("没有需要导入的成绩");
    }
    Set<String> pairs = new HashSet<>();
    Set<Long> sessionIds = new LinkedHashSet<>();
    int importedRows = 0;
    int importedScores = 0;

    for (ScoreImportRowRequest row : request.getRows()) {
        if (row.getSessionId() == null || row.getStudentId() == null) {
            throw new BusinessException("缺少场次或学生");
        }
        if (row.getSubjects() == null || row.getSubjects().isEmpty()) {
            throw new BusinessException("至少导入一科成绩");
        }
        String pairKey = row.getStudentId() + ":" + row.getSessionId();
        if (!pairs.add(pairKey)) {
            throw new BusinessException("存在重复的学生+场次");
        }
        ExamSession session = sessionMapper.selectById(row.getSessionId());
        if (session == null) {
            throw BusinessException.notFound("考试场次不存在");
        }
        if (studentMapper.selectById(row.getStudentId()) == null) {
            throw BusinessException.notFound("学生不存在");
        }
        Map<Long, Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                        .eq(Exam::getSessionId, session.getId()))
                .stream()
                .collect(java.util.stream.Collectors.toMap(Exam::getCourseId,
                        java.util.function.Function.identity()));

        Set<Long> seenCourses = new HashSet<>();
        BigDecimal sum = BigDecimal.ZERO;
        int rowScores = 0;
        for (ScoreImportSubjectRequest subject : row.getSubjects()) {
            if (subject.getCourseId() == null || subject.getScore() == null) {
                throw new BusinessException("科目或分数不能为空");
            }
            if (!seenCourses.add(subject.getCourseId())) {
                throw new BusinessException("同一科目重复");
            }
            Exam exam = exams.get(subject.getCourseId());
            if (exam == null) {
                throw new BusinessException("科目不属于该考试场次");
            }
            if (subject.getScore().compareTo(BigDecimal.ZERO) < 0
                    || subject.getScore().compareTo(BigDecimal.valueOf(exam.getFullScore())) > 0) {
                throw new BusinessException("分数不能超过满分 " + exam.getFullScore());
            }
            upsertScore(row.getStudentId(), exam.getId(), subject);
            sum = sum.add(subject.getScore());
            rowScores++;
        }
        BigDecimal total = row.getTotalScore() != null ? row.getTotalScore()
                : (rowScores > 0 ? sum : null);
        if (total == null) {
            throw new BusinessException("缺少总分");
        }
        upsertExamResult(row.getStudentId(), session.getId(), total,
                row.getClassRank(), row.getGradeRank());
        importedRows++;
        importedScores += rowScores;
        sessionIds.add(session.getId());
    }
    return new ScoreImportResultVO(importedRows, importedScores, new ArrayList<>(sessionIds));
}

private void upsertScore(Long studentId, Long examId, ScoreImportSubjectRequest subject) {
    Score existing = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
            .eq(Score::getStudentId, studentId)
            .eq(Score::getExamId, examId));
    if (existing != null) {
        scoreMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Score>()
                .eq(Score::getId, existing.getId())
                .set(Score::getScore, subject.getScore())
                .set(Score::getClassRank, subject.getClassRank())
                .set(Score::getGradeRank, subject.getGradeRank())
                .set(Score::getUpdatedAt, java.time.LocalDateTime.now()));
    } else {
        Score score = new Score();
        score.setStudentId(studentId);
        score.setExamId(examId);
        score.setScore(subject.getScore());
        score.setClassRank(subject.getClassRank());
        score.setGradeRank(subject.getGradeRank());
        score.setUpdatedAt(java.time.LocalDateTime.now());
        scoreMapper.insert(score);
    }
}

private void upsertExamResult(Long studentId, Long sessionId, BigDecimal total,
                              Integer classRank, Integer gradeRank) {
    ExamResult existing = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
            .eq(ExamResult::getStudentId, studentId)
            .eq(ExamResult::getSessionId, sessionId));
    if (existing != null) {
        examResultMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ExamResult>()
                .eq(ExamResult::getId, existing.getId())
                .set(ExamResult::getTotalScore, total)
                .set(ExamResult::getClassRank, classRank)
                .set(ExamResult::getGradeRank, gradeRank)
                .set(ExamResult::getUpdatedAt, java.time.LocalDateTime.now()));
    } else {
        ExamResult result = new ExamResult();
        result.setStudentId(studentId);
        result.setSessionId(sessionId);
        result.setTotalScore(total);
        result.setClassRank(classRank);
        result.setGradeRank(gradeRank);
        result.setUpdatedAt(java.time.LocalDateTime.now());
        examResultMapper.insert(result);
    }
}
```

补充 import：`ScoreImportConfirmRequest`、`ScoreImportRowRequest`、`ScoreImportSubjectRequest`、`ScoreImportResultVO`、`Score`、`ExamResult`、`ScoreMapper`、`ExamResultMapper`、`Transactional`、`HashSet`、`LinkedHashSet`、`Set`。

- [ ] **Step 3: 控制器增加 confirm**

```java
@PostMapping("/confirm")
@PreAuthorize("hasRole('ADMIN')")
public Result<ScoreImportResultVO> confirm(
        @Valid @RequestBody ScoreImportConfirmRequest request) {
    return Result.ok(importService.confirm(request));
}
```

- [ ] **Step 4: 学生删除清理 exam_result**

`StudentService` 注入 `ExamResultMapper`，在 `delete` 中、删除 score 后增加：

```java
examResultMapper.delete(new LambdaQueryWrapper<ExamResult>()
        .eq(ExamResult::getStudentId, id));
```

- [ ] **Step 5: 增加测试**

在 `ScoreImportIT` 增加：

```java
@Test
void confirmWritesScoreAndExamResult() throws Exception {
    Long sessionId = examSessionMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.ExamSession>()
                    .eq(com.score.entity.ExamSession::getName, "期中考试")).getId();
    Long studentId = studentMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.Student>()
                    .eq(com.score.entity.Student::getStudentNo, "2026001")).getId();
    Long courseId = courseMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.Course>()
                    .eq(com.score.entity.Course::getName, "高等数学")).getId();

    String body = """
            {"rows":[{"sessionId":%d,"studentId":%d,
             "subjects":[{"courseId":%d,"score":99,"classRank":1,"gradeRank":2}],
             "totalScore":99,"classRank":1,"gradeRank":2}]}"""
            .formatted(sessionId, studentId, courseId);

    mockMvc.perform(post("/api/scores/import/confirm")
                    .header("Authorization", "Bearer " + adminToken())
                    .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.importedRows").value(1))
            .andExpect(jsonPath("$.data.importedScores").value(1));

    com.score.entity.ExamResult result = examResultMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.ExamResult>()
                    .eq(com.score.entity.ExamResult::getStudentId, studentId)
                    .eq(com.score.entity.ExamResult::getSessionId, sessionId));
    assertThat(result.getTotalScore()).isEqualByComparingTo("99");
    assertThat(result.getClassRank()).isEqualTo(1);
    assertThat(result.getGradeRank()).isEqualTo(2);

    com.score.entity.Score score = scoreMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.Score>()
                    .eq(com.score.entity.Score::getStudentId, studentId)
                    .eq(com.score.entity.Score::getExamId,
                            examMapper.selectOne(
                                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.Exam>()
                                            .eq(com.score.entity.Exam::getSessionId, sessionId)
                                            .eq(com.score.entity.Exam::getCourseId, courseId)).getId()));
    assertThat(score.getScore()).isEqualByComparingTo("99");
    assertThat(score.getClassRank()).isEqualTo(1);
    assertThat(score.getGradeRank()).isEqualTo(2);
}

@Test
void confirmRejectsDuplicateStudentSession() throws Exception {
    Long sessionId = examSessionMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.ExamSession>()
                    .eq(com.score.entity.ExamSession::getName, "期中考试")).getId();
    Long studentId = studentMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.Student>()
                    .eq(com.score.entity.Student::getStudentNo, "2026001")).getId();
    Long courseId = courseMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.score.entity.Course>()
                    .eq(com.score.entity.Course::getName, "高等数学")).getId();
    String row = """
            {"sessionId":%d,"studentId":%d,"subjects":[{"courseId":%d,"score":99}],"totalScore":99}"""
            .formatted(sessionId, studentId, courseId);
    String body = "{\"rows\":[" + row + "," + row + "]}";

    mockMvc.perform(post("/api/scores/import/confirm")
                    .header("Authorization", "Bearer " + adminToken())
                    .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("存在重复的学生+场次"));
}

@Test
void teacherCannotConfirm() throws Exception {
    mockMvc.perform(post("/api/scores/import/confirm")
                    .header("Authorization", "Bearer " + teacher1Token())
                    .contentType(MediaType.APPLICATION_JSON).content("{\"rows\":[]}"))
            .andExpect(status().isForbidden());
}
```

`ScoreImportIT` 补充 import：`post`、`MediaType`、`assertThat`、`Score`、`Exam`、`ExamResult`、`ExamSession`、`Student`、`Course`（或继续使用全限定名）。

在 `StudentIT.deleteStudentCascadesScores` 中，删除前插入一条 `ExamResult`，删除后断言为 0：

```java
ExamSession session = examSessionMapper.selectOne(
        new LambdaQueryWrapper<ExamSession>().eq(ExamSession::getName, "期中考试"));
ExamResult result = new ExamResult();
result.setStudentId(student.getId());
result.setSessionId(session.getId());
result.setTotalScore(new BigDecimal("100"));
examResultMapper.insert(result);

mockMvc.perform(delete("/api/students/" + student.getId())...).andExpect(status().isOk());

assertThat(examResultMapper.selectCount(new LambdaQueryWrapper<ExamResult>()
        .eq(ExamResult::getStudentId, student.getId()))).isZero();
```

补充 import：`ExamSession`、`ExamResult`、`BigDecimal`、`examSessionMapper`/`examResultMapper`（由 `BaseIntegrationTest` 提供）。

- [ ] **Step 6: 运行测试**

Run: `cd backend && JAVA_HOME=/Users/mac/Library/Java/JavaVirtualMachines/jdk-25.0.2.jdk/Contents/Home ./mvnw -q -Dtest=ScoreImportIT,StudentIT test`

Expected: PASS。

- [ ] **Step 7: 提交**

```bash
git add backend/src/main/java/com/score/dto/ScoreImport*.java \
        backend/src/main/java/com/score/vo/ScoreImportResultVO.java \
        backend/src/main/java/com/score/service/ScoreImportService.java \
        backend/src/main/java/com/score/controller/ScoreImportController.java \
        backend/src/main/java/com/score/service/StudentService.java \
        backend/src/test/java/com/score/ScoreImportIT.java \
        backend/src/test/java/com/score/StudentIT.java
git commit -m "feat: confirm image score imports"
```

---

## Task 7: 前端工具与 API

**Files:**
- Modify: `frontend/src/api/index.js`
- Create: `frontend/src/utils/scoreImport.js`
- Create: `frontend/src/utils/scoreImport.test.js`

- [ ] **Step 1: 写失败的测试**

```js
import { describe, expect, it } from 'vitest'
import {
  buildConfirmRows,
  normalizeCourseName,
  remapSubjects,
  validateResult
} from './scoreImport'

describe('score import helpers', () => {
  it('normalizes course names and aliases', () => {
    expect(normalizeCourseName('语文（年级共约600人）-得分')).toBe('语文')
    expect(normalizeCourseName('政治')).toBe('思想政治')
    expect(normalizeCourseName(' 思 政 ')).toBe('思想政治')
  })

  it('remaps subjects to a session', () => {
    const result = {
      sessionId: null,
      subjects: [
        { courseName: '语文', score: 88, matched: false },
        { courseName: '物理', score: 70, matched: false }
      ]
    }
    const detail = { id: 10, name: '月考', exams: [
      { examId: 1, courseId: 5, courseName: '语文', fullScore: 150 }
    ] }
    const remapped = remapSubjects(result, detail)
    expect(remapped.sessionId).toBe(10)
    expect(remapped.subjects[0].matched).toBe(true)
    expect(remapped.subjects[0].courseId).toBe(5)
    expect(remapped.subjects[1].matched).toBe(false)
  })

  it('validates missing student or session', () => {
    expect(validateResult({ success: true, studentId: null, sessionId: 1, subjects: [] }))
      .toContain('请选择学生')
    expect(validateResult({ success: true, studentId: 1, sessionId: null, subjects: [] }))
      .toContain('请选择考试场次')
  })

  it('builds confirm rows with total fallback and skips unmatched', () => {
    const rows = buildConfirmRows([{
      success: true, studentId: 9, sessionId: 10, totalScore: null,
      classRank: 1, gradeRank: 2,
      subjects: [
        { matched: true, courseId: 5, score: 88 },
        { matched: false, courseId: null, score: 70 }
      ]
    }])
    expect(rows).toHaveLength(1)
    expect(rows[0].subjects).toEqual([
      { courseId: 5, score: 88, classRank: null, gradeRank: null }
    ])
    expect(rows[0].totalScore).toBe(88)
  })
})
```

- [ ] **Step 2: 运行确认失败**

Run: `cd frontend && npm test -- scoreImport.test.js`

Expected: FAIL（模块不存在）。

- [ ] **Step 3: 实现工具**

```js
const COURSE_ALIASES = {
  '政治': '思想政治',
  '思政': '思想政治'
}

/**
 * @param {string|null|undefined} name
 * @returns {string}
 */
export function normalizeCourseName(name) {
  if (!name) return ''
  const base = String(name)
    .replace(/[（(].*?[）)]/g, '')
    .replace(/得分/g, '')
    .replace(/\s+/g, '')
    .trim()
  return COURSE_ALIASES[base] ?? base
}

/**
 * @param {object} result
 * @param {object} sessionDetail
 * @returns {object}
 */
export function remapSubjects(result, sessionDetail) {
  const exams = sessionDetail?.exams ?? []
  const byName = new Map(exams.map(exam => [normalizeCourseName(exam.courseName), exam]))
  return {
    ...result,
    sessionId: sessionDetail?.id ?? null,
    sessionName: sessionDetail?.name ?? null,
    subjects: (result.subjects ?? []).map(subject => {
      const exam = byName.get(normalizeCourseName(subject.courseName))
      return exam
        ? {
            ...subject,
            matched: true,
            courseId: exam.courseId,
            examId: exam.examId,
            fullScore: exam.fullScore
          }
        : {
            ...subject,
            matched: false,
            courseId: null,
            examId: null,
            fullScore: null
          }
    })
  }
}

/**
 * @param {object} result
 * @returns {string[]}
 */
export function validateResult(result) {
  const errors = []
  if (!result || result.success === false) {
    errors.push(result?.error || '图片识别失败')
    return errors
  }
  if (!result.studentId) errors.push('请选择学生')
  if (!result.sessionId) errors.push('请选择考试场次')
  const subjects = (result.subjects ?? []).filter(subject => subject.matched)
  if (!subjects.length) errors.push('没有可导入的科目')
  for (const subject of subjects) {
    if (subject.score === null || subject.score === undefined || subject.score === '') {
      errors.push(`请填写${subject.courseName}分数`)
    } else if (Number(subject.score) < 0 || Number(subject.score) > Number(subject.fullScore)) {
      errors.push(`${subject.courseName}分数超出满分`)
    }
  }
  return errors
}

/**
 * @param {object[]} results
 * @returns {object[]}
 */
export function buildConfirmRows(results) {
  return results
    .filter(result => result?.success && result.studentId && result.sessionId)
    .map(result => {
      const subjects = (result.subjects ?? [])
        .filter(subject => subject.matched && subject.courseId
          && subject.score !== null && subject.score !== undefined && subject.score !== '')
        .map(subject => ({
          courseId: subject.courseId,
          score: Number(subject.score),
          classRank: subject.classRank ?? null,
          gradeRank: subject.gradeRank ?? null
        }))
      const sum = subjects.reduce((acc, subject) => acc + subject.score, 0)
      const totalScore = result.totalScore ?? (subjects.length ? Number(sum.toFixed(1)) : null)
      return {
        sessionId: result.sessionId,
        studentId: result.studentId,
        subjects,
        totalScore,
        classRank: result.classRank ?? null,
        gradeRank: result.gradeRank ?? null
      }
    })
}
```

- [ ] **Step 4: 更新 API 客户端**

`frontend/src/api/index.js`：

```js
analyzeImport: (file, defaultSessionId) => {
  const form = new FormData()
  form.append('file', file)
  if (defaultSessionId) form.append('defaultSessionId', defaultSessionId)
  return request.post('/scores/import/analyze', form)
},
confirmImport: rows => request.post('/scores/import/confirm', { rows })
```

`examApi` 增加：

```js
sessionDetail: id => request.get(`/exams/sessions/${id}`)
```

- [ ] **Step 5: 运行测试**

Run: `cd frontend && npm test`

Expected: 全部 PASS。

- [ ] **Step 6: 提交**

```bash
git add frontend/src/api/index.js frontend/src/utils/scoreImport.js frontend/src/utils/scoreImport.test.js
git commit -m "feat: add score import helpers and APIs"
```

---

## Task 8: 导入弹窗组件

**Files:**
- Create: `frontend/src/components/ScoreImageImportDialog.vue`

- [ ] **Step 1: 创建组件**

```vue
<template>
  <el-dialog :model-value="modelValue" title="导入成绩单图片" width="980px"
             @update:model-value="emit('update:modelValue', $event)" @closed="reset">
    <div class="toolbar">
      <el-select v-model="defaultSessionId" clearable placeholder="默认场次（可选）"
                 style="width: 240px" @change="applyDefaultSession">
        <el-option v-for="s in sessions" :key="s.id" :label="sessionLabel(s)" :value="s.id" />
      </el-select>
      <el-button type="primary" @click="fileInput?.click()">选择图片</el-button>
      <span class="hint">支持 JPG/PNG/WebP，单张 ≤10MB，单批 ≤20 张</span>
    </div>

    <div class="dropzone" @click="fileInput?.click()"
         @dragover.prevent @drop.prevent="onDrop">
      拖拽多张成绩单图片到这里，或点击选择
    </div>
    <input ref="fileInput" type="file" multiple hidden
           accept="image/jpeg,image/png,image/webp" @change="onFilesPicked" />

    <el-empty v-if="!entries.length" description="还没有选择图片" />

    <el-card v-for="entry in entries" :key="entry.id" class="entry" shadow="never">
      <template #header>
        <div class="entry-header">
          <span>{{ entry.fileName }}</span>
          <div class="entry-actions">
            <el-tag v-if="entry.status === 'analyzing'" type="warning">识别中</el-tag>
            <el-tag v-else-if="entry.status === 'ready'" type="success">待确认</el-tag>
            <el-tag v-else-if="entry.status === 'error'" type="danger">失败</el-tag>
            <el-button v-if="entry.status === 'error'" link type="primary"
                       @click="retry(entry)">重试</el-button>
            <el-button link type="danger" @click="remove(entry)">移除</el-button>
          </div>
        </div>
      </template>

      <el-alert v-if="entry.status === 'error'" :title="entry.error" type="error"
                :closable="false" show-icon />

      <template v-if="entry.result">
        <div class="row">
          <el-select v-model="entry.result.studentId" filterable remote clearable
                     :remote-method="searchStudents" :loading="studentLoading"
                     placeholder="选择学生" style="width: 240px">
            <el-option v-for="s in studentOptions" :key="s.id" :label="studentLabel(s)"
                       :value="s.id" />
          </el-select>
          <el-select v-model="entry.result.sessionId" placeholder="选择考试场次"
                     style="width: 240px" @change="onSessionChange(entry)">
            <el-option v-for="s in sessions" :key="s.id" :label="sessionLabel(s)" :value="s.id" />
          </el-select>
        </div>

        <el-table :data="entry.result.subjects" size="small" class="subjects">
          <el-table-column prop="courseName" label="科目" width="120" />
          <el-table-column label="满分" width="90">
            <template #default="{ row }">{{ row.fullScore ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="分数" width="140">
            <template #default="{ row }">
              <el-input-number v-model="row.score" :min="0" :max="row.fullScore ?? 100"
                               :step="0.5" :disabled="!row.matched" controls-position="right" />
            </template>
          </el-table-column>
          <el-table-column label="班级排名" width="120">
            <template #default="{ row }">
              <el-input-number v-model="row.classRank" :min="0" :disabled="!row.matched"
                               controls-position="right" />
            </template>
          </el-table-column>
          <el-table-column label="年级排名" width="120">
            <template #default="{ row }">
              <el-input-number v-model="row.gradeRank" :min="0" :disabled="!row.matched"
                               controls-position="right" />
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.matched ? 'success' : 'danger'">
                {{ row.matched ? '匹配' : '未匹配' }}
              </el-tag>
            </template>
          </el-table-column>
        </el-table>

        <div class="row">
          <span>总分</span>
          <el-input-number v-model="entry.result.totalScore" :step="0.5" />
          <span>班级排名</span>
          <el-input-number v-model="entry.result.classRank" :min="0" />
          <span>年级排名</span>
          <el-input-number v-model="entry.result.gradeRank" :min="0" />
        </div>

        <el-alert v-for="(warning, index) in entry.result.warnings" :key="index"
                  :title="warning" type="warning" :closable="false" show-icon />
      </template>
    </el-card>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="confirming" :disabled="!canConfirm"
                 @click="confirm">确认导入</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { examApi, scoreApi, studentApi } from '../api'
import { buildConfirmRows, remapSubjects, validateResult } from '../utils/scoreImport'

const props = defineProps({ modelValue: Boolean })
const emit = defineEmits(['update:modelValue', 'imported'])

const fileInput = ref()
const sessions = ref([])
const defaultSessionId = ref(null)
const entries = ref([])
const confirming = ref(false)
const studentOptions = ref([])
const studentLoading = ref(false)
const sessionCache = new Map()
const queue = []
let running = 0

const analyzing = computed(() => entries.value.some(entry => entry.status === 'analyzing'))
const readyEntries = computed(() => entries.value.filter(entry => entry.status === 'ready'))
const canConfirm = computed(() => readyEntries.value.length > 0 && !analyzing.value && !confirming.value)

function sessionLabel(session) {
  return session.examDate ? `${session.name}（${session.examDate}）` : session.name
}

function studentLabel(student) {
  return student.studentNo ? `${student.name}（${student.studentNo}）` : student.name
}

async function loadSessions() {
  sessions.value = await examApi.sessions()
}

async function searchStudents(query) {
  studentLoading.value = true
  try {
    const data = await studentApi.page({ keyword: query || '', page: 1, size: 20 })
    studentOptions.value = data.list
  } finally {
    studentLoading.value = false
  }
}

function ensureStudentOption(result) {
  if (result.studentId && !studentOptions.value.some(item => item.id === result.studentId)) {
    studentOptions.value = [
      { id: result.studentId, name: result.studentName, studentNo: '' },
      ...studentOptions.value
    ]
  }
}

function onFilesPicked(event) {
  addFiles(Array.from(event.target.files || []))
  event.target.value = ''
}

function onDrop(event) {
  addFiles(Array.from(event.dataTransfer.files || []))
}

function addFiles(files) {
  const remaining = 20 - entries.value.length
  if (remaining <= 0) {
    ElMessage.warning('单批最多 20 张图片')
    return
  }
  const accepted = files.slice(0, remaining)
  if (files.length > remaining) {
    ElMessage.warning('单批最多 20 张图片，已忽略多余文件')
  }
  for (const file of accepted) {
    if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
      ElMessage.warning(`${file.name}：仅支持 JPG/PNG/WebP`)
      continue
    }
    if (file.size > 10 * 1024 * 1024) {
      ElMessage.warning(`${file.name}：图片不能超过 10MB`)
      continue
    }
    const entry = {
      id: `${Date.now()}-${Math.random()}`,
      file,
      fileName: file.name,
      status: 'analyzing',
      result: null,
      error: ''
    }
    entries.value.push(entry)
    enqueue(entry)
  }
}

function enqueue(entry) {
  queue.push(entry)
  pump()
}

function pump() {
  while (running < 3 && queue.length) {
    const entry = queue.shift()
    running++
    analyze(entry).finally(() => {
      running--
      pump()
    })
  }
}

async function analyze(entry) {
  entry.status = 'analyzing'
  entry.error = ''
  try {
    const result = await scoreApi.analyzeImport(entry.file, defaultSessionId.value || undefined)
    if (!result.success) {
      entry.status = 'error'
      entry.error = result.error || '识别失败'
      return
    }
    entry.result = result
    ensureStudentOption(result)
    if (!result.sessionId && defaultSessionId.value) {
      const detail = await loadSessionDetail(defaultSessionId.value)
      if (detail) entry.result = remapSubjects(result, detail)
    }
    entry.status = 'ready'
  } catch (error) {
    entry.status = 'error'
    entry.error = '识别请求失败，请重试'
  }
}

async function loadSessionDetail(sessionId) {
  if (!sessionId) return null
  if (!sessionCache.has(sessionId)) {
    sessionCache.set(sessionId, examApi.sessionDetail(sessionId))
  }
  try {
    return await sessionCache.get(sessionId)
  } catch (error) {
    sessionCache.delete(sessionId)
    throw error
  }
}

async function onSessionChange(entry) {
  if (!entry.result?.sessionId) return
  try {
    const detail = await loadSessionDetail(entry.result.sessionId)
    if (detail) entry.result = remapSubjects(entry.result, detail)
  } catch (error) {
    ElMessage.error('场次详情加载失败')
  }
}

async function applyDefaultSession() {
  if (!defaultSessionId.value) return
  const detail = await loadSessionDetail(defaultSessionId.value)
  if (!detail) return
  entries.value.forEach(entry => {
    if (entry.status === 'ready' && !entry.result.sessionId) {
      entry.result = remapSubjects(entry.result, detail)
    }
  })
}

function retry(entry) {
  entry.status = 'analyzing'
  enqueue(entry)
}

function remove(entry) {
  const index = queue.indexOf(entry)
  if (index >= 0) queue.splice(index, 1)
  entries.value = entries.value.filter(item => item.id !== entry.id)
}

async function confirm() {
  if (!readyEntries.value.length) {
    ElMessage.warning('没有可导入的图片')
    return
  }
  for (const entry of readyEntries.value) {
    const errors = validateResult(entry.result)
    if (errors.length) {
      ElMessage.warning(`${entry.fileName}：${errors[0]}`)
      return
    }
  }
  const rows = buildConfirmRows(readyEntries.value.map(entry => entry.result))
  if (!rows.length) {
    ElMessage.warning('没有可导入的成绩')
    return
  }
  confirming.value = true
  try {
    const result = await scoreApi.confirmImport(rows)
    ElMessage.success(`已导入 ${result.importedRows} 名学生、${result.importedScores} 条成绩`)
    emit('imported', result.sessionIds)
    emit('update:modelValue', false)
  } finally {
    confirming.value = false
  }
}

function reset() {
  entries.value = []
  queue.length = 0
  studentOptions.value = []
}

watch(() => props.modelValue, async visible => {
  if (visible) {
    await loadSessions()
    await searchStudents('')
  }
})
</script>

<style scoped>
.toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin-bottom: 12px; }
.hint { color: #909399; font-size: 12px; }
.dropzone { border: 1px dashed #c0c4cc; border-radius: 8px; padding: 24px; text-align: center;
  color: #909399; cursor: pointer; margin-bottom: 16px; }
.entry { margin-bottom: 16px; }
.entry-header { display: flex; justify-content: space-between; align-items: center; }
.entry-actions { display: flex; align-items: center; gap: 8px; }
.row { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin: 12px 0; }
.subjects { margin-top: 12px; }
</style>
```

- [ ] **Step 2: 构建验证**

Run: `cd frontend && npm run build`

Expected: 构建成功。

- [ ] **Step 3: 提交**

```bash
git add frontend/src/components/ScoreImageImportDialog.vue
git commit -m "feat: add score image import dialog"
```

---

## Task 9: 集成到成绩录入页

**Files:**
- Modify: `frontend/src/views/Scores.vue`

- [ ] **Step 1: 增加导入按钮与弹窗**

在 `Scores.vue` 的工具栏「保存成绩」后增加：

```html
<el-button v-if="isAdmin" type="warning" @click="importVisible = true">
  导入成绩单图片
</el-button>
```

在 `</el-card>` 前增加：

```html
<ScoreImageImportDialog v-model="importVisible" @imported="onImported" />
```

- [ ] **Step 2: 脚本接入**

增加 import：

```js
import ScoreImageImportDialog from '../components/ScoreImageImportDialog.vue'
import { useAuthStore } from '../stores/auth'
```

增加状态：

```js
const auth = useAuthStore()
const isAdmin = computed(() => auth.role === 'ADMIN')
const importVisible = ref(false)
```

修改 `loadSessions` 支持指定场次：

```js
async function loadSessions(preferredSessionId) {
  sessions.value = await examApi.sessions()
  if (!sessions.value.length) {
    session.value = { sessionId: null, examName: null, exams: [], rows: [] }
    return
  }
  const preferred = preferredSessionId
    && sessions.value.some(option => option.id === preferredSessionId)
    ? preferredSessionId : sessions.value[0].id
  sessionId.value = preferred
  await loadRows()
}
```

`onMounted(loadSessions)` 改为 `onMounted(() => loadSessions())`。

增加：

```js
async function onImported(sessionIds) {
  await loadSessions(sessionIds?.[0])
}
```

- [ ] **Step 3: 构建验证**

Run: `cd frontend && npm run build`

Expected: 构建成功。

- [ ] **Step 4: 提交**

```bash
git add frontend/src/views/Scores.vue
git commit -m "feat: wire image import into score entry"
```

---

## Task 10: 配置与文档

**Files:**
- Modify: `backend/src/main/resources/application.yml`
- Modify: `README.md`

- [ ] **Step 1: multipart 配置**

在 `application.yml` 的 `spring:` 下增加：

```yaml
  servlet:
    multipart:
      max-file-size: 10MB
      max-request-size: 12MB
```

- [ ] **Step 2: README 更新**

- 功能列表增加「管理员可上传多张成绩单图片，通过 DeepSeek 视觉识别后预览确认导入」。
- 主要接口表增加：
  - `POST /api/scores/import/analyze`
  - `POST /api/scores/import/confirm`
  - `GET /api/exams/sessions/{id}`
- AI 章节补充图片会发送给火山方舟、仅管理员可用、单张 10MB/单批 20 张。

- [ ] **Step 3: 提交**

```bash
git add backend/src/main/resources/application.yml README.md
git commit -m "docs: document score image import"
```

---

## Task 11: 全量验证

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

- [ ] **Step 3: 真实视觉识别手动验证**

1. 用管理员登录，创建一个临时学生 `TEST2026001 / 测试学生`。
2. 打开「导入成绩单图片」，默认场次选 `2026年10月月考`。
3. 上传合成图片 `.playwright-mcp/synthetic-score.png`（内容：测试学生、语文88、数学92、英语79）。
4. 确认识别结果，学生选 `测试学生`，检查科目匹配与分数。
5. 确认导入，核对成绩表格出现该学生。
6. 删除临时学生，确认其 `exam_result` 也被清理。

> 不使用真实学生成绩做覆盖测试。

- [ ] **Step 4: 浏览器验证**

- 多选两张图片，确认并发识别、单张失败不影响其他。
- 切换场次，确认科目重新映射。
- 未匹配科目标红且不写入。
- 确认导入后成绩表刷新到导入场次。

- [ ] **Step 5: 提交**

```bash
git status --short
git add -u
git commit -m "test: verify score image import"
```

---

## 自查

- **Spec 覆盖**：多图上传、识别/确认接口、视觉模型、解析、匹配、覆盖写入、学生删除清理、前端弹窗、文件校验、隐私、测试均有任务。
- **无占位符**：代码步骤给出实际实现。
- **类型一致**：`ParsedScoreSheet` / `ParsedSubject`、`ImportImageResultVO`、`ScoreImportConfirmRequest`、`ScoreImportResultVO` 字段在前后端一致。
- **安全**：仅 ADMIN；密钥只读环境变量；图片不落盘；Prompt 不含身份证号。
