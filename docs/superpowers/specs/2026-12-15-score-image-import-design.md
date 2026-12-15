# 成绩单图片导入设计

日期：2026-12-15
状态：已确认，待实施

## 1. 背景

成绩录入页目前只能手工逐科录入。成绩单通常是图片（易查分截图、拍照），每张图包含一名学生的一次考试成绩。本次增加：

- 一次选择多张图片；
- 后端调用 DeepSeek 视觉模型识别姓名、考试名称、各科分数/排名、总分/排名；
- 前端逐张预览、编辑、确认后写入系统；
- 已有成绩按 student+exam 覆盖。

## 2. 目标与非目标

### 目标

- 管理员在成绩录入页上传多张成绩单图片（单张 ≤10MB，单批 ≤20 张）。
- 每张图片独立识别，单张失败不影响其他图片。
- 自动匹配考试场次（按图片中的考试名称）、学生（按姓名）、科目（按课程名）。
- 匹配不到时人工选择；未匹配科目标红并跳过。
- 预览可编辑，确认后批量写入 `score` 与 `exam_result`，已有成绩覆盖。
- 图片不落盘；模型密钥只在后端环境变量。

### 非目标

- 不做 OCR 之外的图片存档、下载或历史记录。
- 不自动创建学生、课程或考试场次。
- 不做多学生同图识别；每张图只对应一名学生。
- 不导入身份证号等敏感信息。

## 3. 使用流程

1. 管理员进入「成绩录入」，点击「导入成绩单图片」。
2. 弹窗中可拖拽/选择多张图片；可选设置「默认场次」。
3. 前端并发 3 张调用后端识别；每张图显示识别中/成功/失败。
4. 每张成功图片生成预览卡片：
   - 学生：自动匹配姓名；重名或找不到时搜索选择。
   - 场次：自动按考试名称匹配；未匹配时用默认场次或人工选择。
   - 科目表：匹配到的科目可编辑分数/排名；未匹配科目标红禁用。
   - 总分/班级排名/年级排名可编辑；总分与各科之和不一致时警告。
5. 点击「确认导入」；后端事务写入，成功后关闭弹窗并刷新成绩表。

## 4. 后端接口

### 4.1 识别单张图片

`POST /api/scores/import/analyze`（`multipart/form-data`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `file` | file | 单张图片，必填 |
| `defaultSessionId` | Long | 可选；图片未写考试名称或名称未匹配时使用 |

仅 `ADMIN`。每张图一次请求，前端并发 3。

响应（HTTP 200；模型/解析失败时 `success=false`）：

```json
{
  "fileName": "score.jpg",
  "success": true,
  "error": null,
  "examName": "2026年10月月考",
  "sessionId": 10,
  "sessionName": "2026年10月月考",
  "studentId": 9,
  "studentName": "测试学生",
  "studentCandidates": [],
  "subjects": [
    {
      "courseName": "语文",
      "courseId": 5,
      "examId": 10,
      "fullScore": 150,
      "score": 101.0,
      "classRank": 33,
      "gradeRank": 214,
      "matched": true
    }
  ],
  "totalScore": 414.5,
  "classRank": 18,
  "gradeRank": null,
  "warnings": ["图片未提供总分年级排名"]
}
```

字段规则：

- `examName`：模型识别值，可能为 `null`。
- `sessionId`：按名称精确匹配；否则使用 `defaultSessionId`；都没有则 `null`。
- `studentId`：姓名精确匹配且唯一时返回；无匹配为 `null`；重名时 `null` 且 `studentCandidates` 返回同名学生。
- `studentCandidates`：`[{studentId, studentNo, name, className}]`。
- `subjects[].matched`：课程名归一化后在场次中找到为 `true`。
- 未匹配科目仍返回 `courseName` 和原始分数，`courseId/examId/fullScore` 为 `null`。
- `warnings`：模型缺失字段、总分与各科之和不一致、未匹配科目等。
- 识别失败：`success=false`，`error` 为可读原因（不暴露模型原始错误或密钥）。

### 4.2 场次详情

`GET /api/exams/sessions/{id}`

仅 `ADMIN`/`TEACHER`。用于预览中切换场次后重新映射课程。

```json
{
  "id": 10,
  "name": "2026年10月月考",
  "examDate": "2026-10-31",
  "exams": [
    {"examId": 10, "courseId": 5, "courseName": "语文", "fullScore": 150}
  ]
}
```

### 4.3 确认导入

`POST /api/scores/import/confirm`

仅 `ADMIN`。

```json
{
  "rows": [
    {
      "sessionId": 10,
      "studentId": 9,
      "subjects": [
        {"courseId": 5, "score": 101.0, "classRank": 33, "gradeRank": 214}
      ],
      "totalScore": 414.5,
      "classRank": 18,
      "gradeRank": null
    }
  ]
}
```

响应：

```json
{"importedRows": 1, "importedScores": 6, "sessionIds": [10]}
```

校验与写入：

- 整批一个事务；任一行失败全部回滚。
- `sessionId`、`studentId` 必须存在；`courseId` 必须属于该场次；同一行内 `courseId` 不得重复。
- 同一请求中 `(studentId, sessionId)` 不得重复，否则 400「存在重复的学生+场次」。
- `score` 必须非空且 `0 ≤ score ≤ fullScore`。
- `totalScore` 为空时用该行各科分数之和；为空且无有效科目则 400。
- `score` 按 `(student_id, exam_id)` upsert，写入分数、`class_rank`、`grade_rank`、`updated_at`。
- `exam_result` 按 `(student_id, session_id)` upsert，写入总分、总分排名、`updated_at`。
- 已有记录覆盖。

### 4.4 学生删除清理（相关修复）

`StudentService.delete` 目前删除 `score` 和账号，但不删除 `exam_result`。本次一并补上：删除学生时同时删除其 `exam_result`，避免导入产生的汇总成为孤儿数据。

## 5. 模型调用

### 5.1 配置复用

复用现有：

```yaml
app.ai:
  base-url: ${ARK_BASE_URL:https://ark.cn-beijing.volces.com/api/v3}
  api-key: ${ARK_API_KEY:}
  model: ${ARK_MODEL:deepseek-v4-1-flash-261017}
  timeout-seconds: 60
```

### 5.2 请求

```json
{
  "model": "deepseek-v4-1-flash-261017",
  "messages": [
    {
      "role": "system",
      "content": "你是严谨的成绩单 OCR 助手。只提取图片中明确出现的信息，不要猜测。"
    },
    {
      "role": "user",
      "content": [
        {
          "type": "image_url",
          "image_url": {"url": "data:image/jpeg;base64,<图片>"}
        },
        {
          "type": "text",
          "text": "提取 studentName、examName、subjects[{courseName,score,classRank,gradeRank}]、totalScore、classRank、gradeRank。只输出 JSON，缺失字段用 null。"
        }
      ]
    }
  ],
  "max_tokens": 1200,
  "thinking": {"type": "disabled"},
  "response_format": {"type": "json_object"},
  "stream": false
}
```

### 5.3 共享客户端

新增 `ArkChatClient`，集中处理 baseUrl、Bearer、超时、请求构造、错误分类和日志；`ArkAdviceGenerator` 改为复用它，避免两套 HTTP 代码。

- 超时：连接 10 秒、读取 `timeout-seconds`。
- 失败只记录状态码/异常类型，不记录图片、Prompt、响应正文或密钥。
- 返回 `Optional<String>`（`choices[0].message.content`）。

新增接口与领域对象：

```java
public interface ScoreImageAnalyzer {
    Optional<ParsedScoreSheet> analyze(byte[] image, String mimeType);
}

public record ParsedScoreSheet(String studentName, String examName,
                               List<ParsedSubject> subjects,
                               BigDecimal totalScore, Integer classRank, Integer gradeRank) {
}

public record ParsedSubject(String courseName, BigDecimal score,
                            Integer classRank, Integer gradeRank) {
}
```

### 5.4 解析

新增 `ScoreSheetParser`：

- 去掉 ```` ```json ```` 围栏。
- 兼容英文字段和中文键（姓名、考试名称、各科分数、总分、班级排名、年级排名）。
- `subjects` 支持数组或 `{"语文": 88}` 对象。
- 数字字符串转为 `BigDecimal`/`Integer`；分数去掉“分”等后缀。
- 缺失字段为 `null`。
- 空科目、非法 JSON、非对象 → 返回 `Optional.empty()`。

## 6. 匹配规则

### 6.1 场次

- `examName` 去空格后与 `exam_session.name` 精确匹配。
- 未匹配时使用请求的 `defaultSessionId`。
- 都没有则 `sessionId=null`，由管理员在预览中选择。

### 6.2 学生

- 按 `student.name` 精确匹配：
  - 1 条 → `studentId`；
  - 多条 → `studentId=null`，返回候选；
  - 0 条 → `studentId=null`。
- 预览中通过学生分页接口搜索选择。

### 6.3 科目

- 课程名归一化：去空格、去括号内容、去“得分”后缀。
- 别名：`政治`/`思政` → `思想政治`。
- 与场次内课程名精确匹配；未匹配 `matched=false`，确认时跳过。

## 7. 前端

### 7.1 组件

新增 `frontend/src/components/ScoreImageImportDialog.vue`，避免 `Scores.vue` 膨胀。

- 顶部：默认场次下拉（可选）、上传区（拖拽/多选）。
- 上传：`el-upload`，`accept="image/jpeg,image/png,image/webp"`，`multiple`，`auto-upload=false`，最多 20 张。
- 每张图一张卡片：
  - 文件名、状态、移除、重试。
  - 学生搜索下拉。
  - 场次下拉；切换时调用 `GET /api/exams/sessions/{id}` 重新映射科目。
  - 科目表：科目、满分、分数、班级排名、年级排名；未匹配标红禁用。
  - 总分、班级排名、年级排名。
  - 警告列表。
- 底部：确认导入；识别中/有未选学生或场次时禁用。

### 7.2 工具

新增 `frontend/src/utils/scoreImport.js`：

- `normalizeCourseName(name)`。
- `remapSubjects(result, sessionDetail)`：按归一化课程名重新设置 `courseId/examId/fullScore/matched`。
- `validateResult(result)`：返回错误列表（未选学生/场次、无有效科目、分数越界）。
- `buildConfirmRows(results)`：只保留成功、学生/场次已选、有效分数；总分缺失时求和。

配 Vitest 测试。

### 7.3 成绩录入页

- `Scores.vue` 增加「导入成绩单图片」按钮（`v-if="isAdmin"`）。
- 打开弹窗；`@imported` 后刷新场次列表和当前表格；若当前场次不在导入结果中，切换到第一个导入场次。

### 7.4 API 客户端

```js
scoreApi.analyzeImport(file, defaultSessionId)   // multipart
scoreApi.confirmImport(rows)
examApi.sessionDetail(sessionId)
```

## 8. 文件与安全

- 允许 `image/jpeg`、`image/png`、`image/webp`；单张 ≤10MB；单批 ≤20 张。
- 校验文件头：
  - JPEG：`FF D8 FF`
  - PNG：`89 50 4E 47 0D 0A 1A 0A`
  - WebP：`RIFF` + 偏移 8 的 `WEBP`
- Spring multipart：
  ```yaml
  spring:
    servlet:
      multipart:
        max-file-size: 10MB
        max-request-size: 12MB
  ```
- 仅 ADMIN 可调用识别/确认接口。
- 图片只在请求内存中处理，不落盘、不记日志、不提供下载。
- Prompt 不要求身份证号等敏感信息。
- 图片会发送给火山方舟模型服务商；页面提示这一数据边界。

## 9. 测试

### 后端

- `ScoreSheetParserTest`：英/中字段、字符串数字、数组/对象科目、围栏、缺失字段、非法 JSON。
- `ScoreImportServiceTest`：
  - 场次精确/默认/缺失；
  - 学生唯一/重名/缺失；
  - 科目精确/别名/未匹配；
  - 确认覆盖、总分兜底、重复学生+场次拒绝、分数越界拒绝。
- `ScoreImportIT`（`@SpringBootTest` + `@MockitoBean ScoreImageAnalyzer`）：
  - `MockMultipartFile` 调 analyze，验证匹配结果；
  - confirm 写入 H2，断言 `score`/`exam_result`；
  - 教师调用 403；
  - 非法文件类型 400。
- `StudentIT`：删除学生时清理 `exam_result`。
- 现有 86 个测试保持通过。

### 前端

- `scoreImport.test.js`：归一化、重映射、校验、确认行构造。
- `npm run build` 通过。
- 浏览器手动验证：合成成绩单图片 → 识别 → 预览编辑 → 确认 → 表格刷新。

### 真实模型验证

- 使用合成成绩单图片（不含真实学生数据）调用真实 Ark 视觉接口，确认 JSON 解析。
- 不拿真实学生成绩做覆盖测试；手动导入使用临时测试学生/场次并在结束后清理。

## 10. 已知限制与风险

- OCR 可能识别错姓名/分数；预览+可编辑是主要防线。
- 成绩单经常没有考试名称；默认场次/人工选择是必要兜底。
- 科目名不一致会被跳过；预览标红提示。
- 多图并发调用模型，受 Ark 速率/延迟限制；并发 3，单张失败可重试。
- 图片含个人信息并发送给模型服务商；仅管理员可用。
- 确认导入覆盖已有成绩，不保留历史版本。

## 11. 验收标准

- [ ] 管理员可一次选择多张图片并逐张看到识别状态。
- [ ] 图片无考试名称时，可用默认场次或人工选择；学生重名时可人工选择。
- [ ] 未匹配科目标红且不写入；匹配科目可编辑分数/排名。
- [ ] 确认导入后 `score` 与 `exam_result` 正确写入，已有成绩被覆盖。
- [ ] 单张识别失败不影响其他图片；失败原因可读。
- [ ] 教师无法调用导入接口（403）。
- [ ] 非法文件类型/超大文件被拒绝。
- [ ] 后端新增测试、现有测试、前端测试与构建全部通过。
