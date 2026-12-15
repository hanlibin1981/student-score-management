# 两次考试对比与 AI 改进建议设计

日期：2026-12-15
状态：已确认，待实施

## 1. 背景

学生端目前能看单场考试的总分、排名和各科明细，也能看单科趋势，但没有“两次考试横向对比”，也不会给出下一步学习建议。本次增加：

1. 任意两场考试的对比：总分、各科得分率、班级/年级排名变化。
2. 基于对比结果的学习改进建议：优先调用 DeepSeek（火山方舟），失败时自动降级为规则建议。

## 2. 目标与非目标

### 目标

- 学生端新增「两次考试对比」卡片，默认最近两次，可任选两场。
- 展示总分变化、班级排名变化、年级排名变化、各科得分率对比图表与明细表。
- 点击按钮调用 DeepSeek 生成最多 3 条中文改进建议，并标注来源（AI / 规则）。
- 模型不可用、超时、限流或返回为空时，自动降级为规则建议，页面不报错。
- 密钥只从环境变量读取，不进入代码、配置、日志或 Git。

### 非目标

- 不做跨学生对比、班级排名分布或教师端视图。
- 不做多轮对话、历史建议记录或建议收藏。
- 不修改现有成绩表结构；对比数据全部由现有 `score` / `exam_result` 派生。
- 不把姓名、学号、身份证号发送给模型。

## 3. 数据来源

复用现有学生场次数据：

- `GET /api/scores/my/sessions` 已经返回每场考试的总分、班级排名、年级排名、各科分数/满分/排名。
- 对比服务在服务端重新读取当前学生的场次，校验两场都属于该学生。
- 不新增数据库表；建议结果只做内存缓存。

## 4. 后端设计

### 4.1 对比计算

新增 `ComparisonService`（纯计算，便于单元测试）：

输入两场 `MyExamResultVO`，输出 `MyComparisonVO`。

计算规则：

- 总分变化：`target.totalScore - base.totalScore`，任一为空则 `null`。
- 班级排名变化：`base.classRank - target.classRank`，正数表示名次前进；任一为空则 `null`。
- 年级排名变化：同上，使用 `gradeRank`。
- 科目取两场的并集，按 `courseId` 升序：
  - 得分率：`score / fullScore * 100`，保留 1 位小数。
  - 得分率变化：`targetRate - baseRate`。
  - 排名变化：`baseRank - targetRank`。
  - 任一侧缺少该科目时，对应字段为 `null`，变化也为 `null`。
- 所有小数使用 `BigDecimal`，`HALF_UP` 保留 1 位。

### 4.2 接口

#### `GET /api/scores/my/comparison?baseSessionId=&targetSessionId=`

仅 `STUDENT`。校验两个场次都属于当前学生，否则 404「考试场次不存在或不属于当前学生」；两场相同返回 400「请选择两场不同的考试」。

响应：

```json
{
  "base": {
    "sessionId": 10, "examName": "2026年10月月考", "examDate": "2026-10-31",
    "totalScore": 414.5, "classRank": 18, "gradeRank": null
  },
  "target": {
    "sessionId": 4, "examName": "2026年11月月考", "examDate": "2026-11-30",
    "totalScore": 444.5, "classRank": 10, "gradeRank": 11
  },
  "totalDelta": 30.0,
  "classRankDelta": 8,
  "gradeRankDelta": null,
  "subjects": [
    {
      "courseId": 5, "courseName": "语文",
      "baseScore": 101, "baseFullScore": 150, "baseRate": 67.3,
      "targetScore": 99, "targetFullScore": 150, "targetRate": 66.0,
      "rateDelta": -1.3,
      "baseClassRank": 33, "targetClassRank": 31, "classRankDelta": 2,
      "baseGradeRank": 214, "targetGradeRank": 201, "gradeRankDelta": 13
    }
  ]
}
```

#### `POST /api/scores/my/advice`

仅 `STUDENT`。请求体：

```json
{"baseSessionId": 10, "targetSessionId": 4}
```

响应：

```json
{
  "source": "AI",
  "suggestions": ["...", "...", "..."],
  "generatedAt": "2026-12-15T11:20:00Z",
  "cached": false,
  "note": null
}
```

- `source`：`AI` 或 `RULE`。
- AI 失败时 `source=RULE`，`note` 为「AI 建议暂不可用，已使用规则建议」，不暴露具体错误。
- 缓存命中时 `cached=true`。

### 4.3 复用学生场次

`ScoreService` 新增：

- `myComparison(Long baseSessionId, Long targetSessionId)`：调用现有 `mySessions()`，按 sessionId 找到两场，交给 `ComparisonService`。
- `myAdvice(Long baseSessionId, Long targetSessionId)`：调用 `myComparison`，再交给 `StudyAdviceService`。

`mySessions()` 已包含总分兜底（缺少 `exam_result` 时用各科之和）与排名 `null` 处理，对比逻辑直接复用，不重复查询。

### 4.4 AI 接入（火山方舟 DeepSeek）

配置类 `AiProperties`（`@ConfigurationProperties(prefix = "app.ai")`）：

```yaml
app:
  ai:
    base-url: ${ARK_BASE_URL:https://ark.cn-beijing.volces.com/api/v3}
    api-key: ${ARK_API_KEY:}
    model: ${ARK_MODEL:deepseek-v4-1-flash-261017}
    timeout-seconds: 60
    max-tokens: 600
    cache-minutes: 10
```

- 只有 `api-key` 非空时才启用 AI；为空直接走规则建议。
- 使用 Spring `RestClient`，POST `{base-url}/chat/completions`。
- 请求头：`Authorization: Bearer <api-key>`、`Content-Type: application/json`。
- 请求体（最小字段）：

```json
{
  "model": "deepseek-v4-1-flash-261017",
  "messages": [
    {"role": "system", "content": "<系统提示>"},
    {"role": "user", "content": "<脱敏对比摘要>"}
  ],
  "max_tokens": 600,
  "thinking": {"type": "disabled"},
  "stream": false
}
```

- 超时：连接 10 秒、读取 `timeout-seconds`。
- 响应解析：`choices[0].message.content`；按行拆分，去掉 `-`、`*`、`1.` 等前缀，过滤空行，最多取 3 条；为空视为失败。
- 异常（401/429/5xx/超时/解析失败）记录状态码或异常类型，不记录 prompt、响应正文或密钥，然后降级。

#### Prompt 约束

系统提示：

```
你是一位高中学习规划老师。根据两次考试的各科得分率和排名变化，给出 3 条具体、可执行、按优先级排序的改进建议。
要求：中文；每条不超过 60 字；只输出建议列表，不要寒暄；不要提及学生姓名或任何个人信息。
```

用户内容只包含：

- 基准/对比考试名称与日期；
- 总分及变化、班级/年级排名及变化；
- 每科得分率及变化、班级/年级排名及变化。

不包含姓名、学号、身份证号、班级名称。

### 4.5 规则建议（降级与兜底）

新增 `RuleAdviceGenerator`，输入 `MyComparisonVO`，按优先级生成最多 3 条：

1. **明显下滑**：某科 `rateDelta <= -5` → 「<科目>得分率下降 X 个百分点，建议优先复盘错题、回归基础概念。」
2. **薄弱科目**：本次得分率 `< 60` → 「<科目>得分率 X%，基础较薄弱，建议每天固定时间补基础。」
3. **排名后退**：`classRankDelta <= -5` 或 `gradeRankDelta <= -5` → 「整体排名下滑，建议调整作息与复习节奏。」
4. **进步明显**：某科 `rateDelta >= 5` 或排名前进 `>= 5` → 「<科目>进步明显，保持当前方法。」
5. 无以上情况 → 「两次成绩整体稳定，建议保持节奏并关注薄弱科目。」

- 同一科目只出现一次，优先命中优先级高的规则。
- 规则建议文案固定，便于测试。

### 4.6 缓存

- `StudyAdviceService` 使用 `ConcurrentHashMap<String, CachedAdvice>`。
- Key：`studentId:baseSessionId:targetSessionId`。
- TTL：`cache-minutes`（默认 10 分钟）。
- 命中直接返回，`cached=true`。
- 过期条目在读取时清理；不引入外部缓存依赖。

### 4.7 权限与隐私

- 两个接口都使用 `@PreAuthorize("hasRole('STUDENT')")`。
- 服务层通过 `mySessions()` 只取当前登录学生的数据，天然隔离。
- 归属校验失败返回 404，避免泄露其他学生场次是否存在。
- 日志只记录 `source`、耗时、状态码/异常类型；不记录密钥、Prompt、模型响应。

## 5. 前端设计

### 5.1 新卡片

在 `MyScores.vue` 的「考试总分与排名」之后新增「两次考试对比」卡片：

- 两个场次下拉（基准考试 / 对比考试）；默认 `sessions[1]`（较早）与 `sessions[0]`（最新）。
- 「交换」按钮，交换两个场次。
- 不足两场时显示空状态「至少需要两场考试才能对比」。

### 5.2 展示

1. 三个指标：总分变化、班级排名变化、年级排名变化。
   - 分数：正数绿色 +，负数红色 -。
   - 排名：正数表示前进（绿色），负数表示后退（红色）。
   - `null` 显示「—」。
2. 分组柱状图：各科得分率，两组柱子（基准 / 对比），Y 轴 0–100。
3. 明细表：科目、基准得分（得分率）、对比得分（得分率）、得分率变化、班级排名变化、年级排名变化。
4. 建议区：
   - 「生成 AI 建议」按钮；loading 时禁用。
   - 建议列表 + 来源标签「AI 生成」/「规则生成」。
   - `note` 非空时显示灰色提示。

### 5.3 API 客户端

```js
scoreApi.myComparison(baseSessionId, targetSessionId)
scoreApi.myAdvice(baseSessionId, targetSessionId)
```

### 5.4 格式化工具

新增 `frontend/src/utils/comparison.js`：

- `formatDelta(value)`：`null → '—'`；正数 `+X`；负数 `X`。
- `formatRankDelta(value)`：`null → '—'`；正数 `↑X`；负数 `↓X`。
- `deltaClass(value)`：返回 `'up' | 'down' | 'flat'`，用于颜色。

配 Vitest 测试。

## 6. 配置与文档

- `README.md` 增加「AI 学习建议」章节：
  - 设置 `ARK_API_KEY`（必填，缺失时自动使用规则建议）。
  - 可选 `ARK_BASE_URL`、`ARK_MODEL`（默认 `deepseek-v4-1-flash-261017`）。
  - 说明密钥只从环境变量读取，不要提交。
- `.gitignore` 增加 `.env`，避免本地密钥文件被提交。
- 不新增 `.env.example` 中的真实值，只写占位符。

## 7. 测试

### 后端

- `ComparisonServiceTest`：
  - 正常两场：总分/排名/各科变化方向正确。
  - 缺科目：该科字段与变化为 `null`。
  - 缺排名：排名变化为 `null`。
  - 小数保留 1 位。
- `RuleAdviceGeneratorTest`：
  - 下滑、薄弱、排名后退、进步、稳定五类。
  - 最多 3 条、同科不重复。
- `StudyAdviceServiceTest`：
  - fake AI 成功 → `source=AI`。
  - fake AI 抛异常/返回空 → `source=RULE`。
  - 第二次调用命中缓存 → `cached=true`。
- `ScoreIT`：
  - `GET /my/comparison` 学生可访问，数据正确；其他学生场次返回 404。
  - `POST /my/advice` 在 `app.ai.api-key` 为空时返回 `source=RULE`（测试环境不配置真实密钥，不发起网络调用）。
- 现有 71 个测试保持通过。

### 前端

- `comparison.test.js`：`formatDelta`、`formatRankDelta`、`deltaClass`。
- `npm run build` 通过。
- 手动浏览器验证：选择 10 月/11 月，检查图表、表格、建议来源。

### 真实模型验证

- 用 `ARK_API_KEY` 启动后端，点击「生成 AI 建议」，确认 `source=AI` 且建议为 3 条中文。
- 不配置 `ARK_API_KEY` 启动，确认 `source=RULE` 且页面正常。
- 测试模型：`deepseek-v4-1-flash-261017`，关闭思考，`max_tokens=600`。

## 8. 已知限制与风险

- 当前 Ark 密钥已在开发会话中出现过，开发完成后建议在控制台轮换。
- Ark 接口延迟通常几秒；超时上限 60 秒，前端用 loading 提示。
- AI 建议质量取决于模型；解析失败时使用规则建议，不影响数据展示。
- 缓存 10 分钟，期间成绩被修改不会立即反映到建议中。
- 不包含姓名等个人信息，但仍会把学科分数/排名发送给模型服务商。

## 9. 验收标准

- [ ] 学生端能任选两场考试并看到总分、班级/年级排名变化。
- [ ] 各科得分率对比图与明细表正确，缺失值显示「—」。
- [ ] 点击按钮后，配置了 `ARK_API_KEY` 时返回 `source=AI`；未配置或失败时返回 `source=RULE`。
- [ ] 10 月 vs 11 月数据：总分 +30.0，班级排名 +8，年级排名 `null`；各科变化与成绩单一致。
- [ ] 后端新增测试通过，现有 71 个测试不回归；前端测试与构建通过。
- [ ] 密钥不出现在代码、配置、日志或 Git 历史中。
