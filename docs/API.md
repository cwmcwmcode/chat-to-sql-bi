# Chat-to-SQL 智能数据 BI 分析工作台 — 接口契约（API）

| 项目 | 内容 |
| --- | --- |
| 文档版本 | v1.0.0（契约冻结） |
| Base URL | `https://{host}/api` |
| 传输协议 | HTTPS + JSON；流式接口使用 `text/event-stream`（SSE） |
| 关联文档 | [PRD.md](./PRD.md) · [ARCHITECTURE.md](./ARCHITECTURE.md) |

> 契约冻结后，前端 Mock、后端 DTO、测试用例均以本文件为准。字段命名统一 `camelCase`，时间统一 `yyyy-MM-dd HH:mm:ss`（东八区）。

---

## 1. 通用约定

### 1.1 请求头

| Header | 必填 | 说明 |
| --- | --- | --- |
| `Authorization` | 是（除登录） | `Bearer {JWT}` |
| `Content-Type` | POST 必填 | `application/json; charset=UTF-8` |
| `Accept` | 流式接口必填 | `text/event-stream` |
| `X-Trace-Id` | 否 | 链路追踪 ID，缺省由服务端生成并回传 |

### 1.2 统一响应体（非流式接口）

```json
{
  "code": 0,
  "message": "OK",
  "data": {},
  "traceId": "b7f1c2d3e4a5",
  "timestamp": "2026-11-28 10:15:30"
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `code` | int | `0` 表示成功，非 0 见错误码表 |
| `message` | string | 人类可读描述 |
| `data` | object \| array \| null | 业务数据 |
| `traceId` | string | 链路追踪 ID |
| `timestamp` | string | 服务端时间 |

### 1.3 错误码

| code | 常量 | HTTP | 含义 | 客户端处理 |
| --- | --- | --- | --- | --- |
| 0 | `OK` | 200 | 成功 | — |
| 1001 | `INVALID_PARAM` | 400 | 参数校验失败 | 提示并阻止提交 |
| 1002 | `UNAUTHORIZED` | 401 | 未登录或 Token 失效 | 跳转登录 |
| 1003 | `FORBIDDEN` | 403 | 无权限（含跨用户访问历史） | 提示无权限 |
| 1004 | `RATE_LIMITED` | 429 | 触发限流（单用户 10 次/分钟） | 提示稍后重试 |
| 2001 | `SCHEMA_RETRIEVAL_EMPTY` | 200 | Schema 召回为空，已降级 | 以 `warning` 形式展示 |
| 2002 | `LLM_UNAVAILABLE` | 503 | 大模型服务不可用 | 提示稍后重试 |
| 2003 | `SQL_PARSE_ERROR` | 422 | SQL 无法被解析 | 提示重新描述问题 |
| 3001 | `SQL_GUARD_REJECTED` | 422 | 安全校验总体拒绝 | 展示拒绝原因 |
| 3002 | `WRITE_OPERATION_FORBIDDEN` | 422 | 包含写操作语句 | 展示"仅支持查询" |
| 3003 | `SYSTEM_SCHEMA_FORBIDDEN` | 422 | 访问系统库 | 展示拒绝原因 |
| 3005 | `STRUCTURE_LIMIT_EXCEEDED` | 422 | 结构超限（JOIN/子查询/UNION） | 提示简化问题 |
| 3006 | `UNKNOWN_COLUMN` | 422 | 引用未登记字段（疑似幻觉） | 自动重生成 1 次，仍失败则提示 |
| 4001 | `EXECUTION_TIMEOUT` | 504 | 执行超时（> 10s） | 提示缩小范围 |
| 4002 | `EXECUTION_FAILED` | 500 | 执行失败（语法/权限/数据源） | 展示 SQL 与错误摘要 |
| 5001 | `DATABASE_UNAVAILABLE` | 503 | 平台库连接失败（凭据错误 / 库未初始化） | 提示检查 `DB_*` 配置 |
| 5002 | `SCHEMA_METADATA_EMPTY` | 422 | `bi_database_schema` 无有效元数据 | 提示导入 Schema 元数据 |
| 9001 | `INTERNAL_ERROR` | 500 | 未知异常 | 通用错误提示 |

---

## 2. 认证

### 2.1 登录 `POST /api/auth/login`

**请求体**

```json
{ "username": "analyst01", "password": "P@ssw0rd" }
```

**响应体**

```json
{
  "code": 0,
  "message": "OK",
  "data": {
    "token": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...",
    "expiresIn": 7200,
    "user": { "id": 1, "username": "analyst01" }
  },
  "traceId": "b7f1c2d3e4a5",
  "timestamp": "2026-11-28 10:15:30"
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `token` | string | JWT，放入 `Authorization: Bearer {token}` |
| `expiresIn` | int | 有效期（秒） |
| `user.id` / `user.username` | long / string | 用户标识 |

> 密码仅以 BCrypt 哈希存储与校验（见 [schema.sql](../backend/src/main/resources/schema.sql)），错误时统一返回 `1002`，不区分"用户不存在/密码错误"。

---

## 3. 核心接口：生成 SQL（SSE 流式）

### 3.1 `POST /api/bi/gen-sql`

建立 SSE 长连接，按阶段推送"召回结果 → SQL 增量 → 校验结论 → 执行结果 → 图表配置"，最终以 `done` 事件结束。

> **安全沙箱口径（阶段二定稿）**：本接口产出的所有 SQL 均经过 `SqlGuard` 校验——允许标准 `SELECT` 查询，针对无分页的查询自动追加 `LIMIT 100` 兜底，严格拦截非 `SELECT` 的写操作与分号拼接的多语句；校验拒绝时不得触达数据库。

**请求头**

```http
Accept: text/event-stream
Content-Type: application/json
Authorization: Bearer {JWT}
```

**请求体**

| 字段 | 类型 | 必填 | 约束 | 说明 |
| --- | --- | --- | --- | --- |
| `question` | string | 是 | 1 ~ 500 字符 | 用户自然语言问题 |
| `databaseId` | long | 是 | — | 目标数据源 ID |
| `chartHint` | string | 否 | `line` / `bar` / `pie` / `stat` / `table` | 用户期望图表，仅作提示，最终由服务端规则推导 |
| `conversationId` | string | 否 | ≤ 64 字符 | 多轮会话 ID（P1 启用，P0 传空） |

```json
{
  "question": "统计最近 30 天各渠道的订单金额和订单量",
  "databaseId": 1,
  "chartHint": "bar",
  "conversationId": null
}
```

**响应**：`200 OK`，`Content-Type: text/event-stream;charset=UTF-8`，`Cache-Control: no-cache`，`X-Accel-Buffering: no`。

### 3.2 SSE 事件协议

每条事件格式固定：

```text
event: {eventName}
id: {seq}
data: {json}

```

| 规则 | 说明 |
| --- | --- |
| 顺序 | `schema_retrieved` → `sql_delta`* → `sql_complete` → (`guard_passed` → `result` → `chart_spec`) 或 (`guard_rejected`) → `done` |
| 终止 | 每次连接 **有且仅有一个** `done` 事件，客户端收到后必须主动关闭连接 |
| 心跳 | 服务端每 15s 发送 `event: ping`，`data: {}`，客户端忽略 |
| 断线 | 不提供断点续传；客户端重连需重新发起请求（`id` 仅用于客户端内排序） |
| 编码 | `data` 为单行 JSON，禁止包含裸换行（换行在 JSON 内转义为 `\n`） |
| 流前错误 | 连接建立失败时返回标准 HTTP 错误码 + 统一响应体 JSON |

### 3.3 事件定义

#### 事件 1：`schema_retrieved` — Schema 召回完成

```json
{
  "matchedTables": [
    { "tableName": "dwd_order", "score": 0.91, "columns": ["order_id", "channel_code", "amount", "create_time"] },
    { "tableName": "dim_channel", "score": 0.78, "columns": ["channel_code", "channel_name"] }
  ],
  "degraded": false,
  "retrievalCostMs": 132
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `matchedTables[].tableName` | string | 命中的表名 |
| `matchedTables[].score` | number | 相关性得分（0 ~ 1） |
| `matchedTables[].columns` | string[] | 参与上下文构建的字段 |
| `degraded` | boolean | `true` 表示召回为空，已降级为全量 Schema 摘要 |

#### 事件 2：`sql_delta` — SQL 增量文本

```json
{ "delta": "SELECT channel_code, SUM(amount) AS total_amount" }
```

> 前端按 `delta` 顺序拼接渲染打字机效果；同一事件可能多次出现，序号递增。

#### 事件 3：`sql_complete` — SQL 生成完成（校验前原文）

```json
{
  "sql": "SELECT c.channel_name, SUM(o.amount) AS total_amount, COUNT(*) AS order_cnt FROM dwd_order o JOIN dim_channel c ON o.channel_code = c.channel_code WHERE o.create_time >= DATE_SUB(CURDATE(), INTERVAL 30 DAY) GROUP BY c.channel_name ORDER BY total_amount DESC",
  "explanation": "按渠道名称聚合最近 30 天的订单金额与订单量",
  "tokenUsage": { "prompt": 812, "completion": 156 }
}
```

#### 事件 4a：`guard_passed` — 安全校验通过（最终可执行 SQL）

```json
{
  "finalSql": "SELECT c.channel_name, SUM(o.amount) AS total_amount, COUNT(*) AS order_cnt FROM dwd_order o JOIN dim_channel c ON o.channel_code = c.channel_code WHERE o.create_time >= DATE_SUB(CURDATE(), INTERVAL 30 DAY) GROUP BY c.channel_name ORDER BY total_amount DESC LIMIT 100",
  "appliedRules": ["WHITELIST_SELECT", "AUTO_LIMIT_100"],
  "guardCostMs": 7
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `finalSql` | string | 校验后的最终 SQL（已保证含 `LIMIT ≤ 100`） |
| `appliedRules` | string[] | 生效规则：`WHITELIST_SELECT`、`AUTO_LIMIT_100`、`REWRITE_LIMIT_100`、`COLUMN_WHITELIST`、`FIELD_EXPANSION`（`SELECT *` 展开为显式字段） |
| `guardCostMs` | int | 校验耗时 |

#### 事件 4b：`guard_rejected` — 安全校验拒绝

```json
{
  "code": 3002,
  "message": "仅支持查询语句，检测到写操作：DELETE",
  "violations": [
    { "rule": "WRITE_OPERATION_FORBIDDEN", "detail": "statement type = DELETE", "position": "offset 0" }
  ],
  "sql": "DELETE FROM dwd_order WHERE create_time < '2026-01-01'"
}
```

> 拒绝后 **不得** 触发任何数据库访问，直接补发 `done{status:"rejected"}` 并结束。

#### 事件 5：`result` — 只读执行结果

```json
{
  "columns": [
    { "name": "channel_name", "type": "VARCHAR", "label": "渠道名称" },
    { "name": "total_amount", "type": "DECIMAL", "label": "订单金额" },
    { "name": "order_cnt", "type": "BIGINT", "label": "订单量" }
  ],
  "rows": [
    ["抖音", 182344.5, 1203],
    ["天猫", 152001.0, 987]
  ],
  "rowCount": 2,
  "truncated": false,
  "elapsedMs": 86
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `columns[].name` | string | 列名（与 SQL 别名一致） |
| `columns[].type` | string | JDBC 类型名 |
| `columns[].label` | string | 展示名（优先取元数据中文注释） |
| `rows` | array[] | 按 `columns` 顺序的行数组，最多 100 行 |
| `rowCount` | int | 实际返回行数 |
| `truncated` | boolean | 是否因 `LIMIT 100` 被截断 |
| `elapsedMs` | int | 执行耗时 |

> `result` 与 SSE 事件中的结构一致，落库至 `bi_chat_history.execution_result`（JSON）。

#### 事件 6：`chart_spec` — 图表装配描述

```json
{
  "type": "bar",
  "title": "最近 30 天各渠道订单金额",
  "dimension": { "field": "channel_name", "label": "渠道名称" },
  "metrics": [
    { "field": "total_amount", "label": "订单金额", "unit": "元", "seriesType": "bar" },
    { "field": "order_cnt", "label": "订单量", "unit": "单", "seriesType": "line", "yAxisIndex": 1 }
  ],
  "reason": "单分类维度 + 两个数值指标，分类数 2 ≤ 12，采用柱状图并叠加折线"
}
```

| 字段 | 类型 | 取值 |
| --- | --- | --- |
| `type` | string | `line` / `bar` / `pie` / `stat` / `table` |
| `dimension` | object | `field`、`label`；`stat`/`table` 可为 `null` |
| `metrics[].seriesType` | string | `bar` / `line` / `pie`（双轴场景使用） |
| `metrics[].yAxisIndex` | int | `0` 左轴、`1` 右轴，缺省 `0` |
| `reason` | string | 推导依据，前端可展示于"图表说明" |

#### 事件 7：`done` — 流结束

```json
{
  "status": "success",
  "historyId": 1024,
  "traceId": "b7f1c2d3e4a5",
  "totalCostMs": 4210
}
```

| `status` | 含义 |
| --- | --- |
| `success` | 全链路成功 |
| `rejected` | 安全校验拒绝 |
| `failed` | 生成/执行/内部异常 |

#### 事件 8：`error` — 流内异常

```json
{ "code": 4001, "message": "SQL 执行超时（10s），请缩小查询时间范围", "stage": "EXECUTION" }
```

`stage` 取值：`RETRIEVAL` / `GENERATION` / `GUARD` / `EXECUTION` / `INTERNAL`。`error` 之后仍必须发送 `done{status:"failed"}`。

### 3.4 完整示例（curl）

```bash
curl -N -X POST "https://{host}/api/bi/gen-sql" \
  -H "Authorization: Bearer {JWT}" \
  -H "Content-Type: application/json" \
  -H "Accept: text/event-stream" \
  -d '{"question":"统计最近30天各渠道的订单金额和订单量","databaseId":1,"chartHint":"bar"}'
```

```text
event: schema_retrieved
id: 1
data: {"matchedTables":[{"tableName":"dwd_order","score":0.91,"columns":["order_id","channel_code","amount","create_time"]}],"degraded":false,"retrievalCostMs":132}

event: sql_delta
id: 2
data: {"delta":"SELECT c.channel_name, "}

...

event: sql_complete
id: 9
data: {"sql":"SELECT ...","explanation":"按渠道名称聚合","tokenUsage":{"prompt":812,"completion":156}}

event: guard_passed
id: 10
data: {"finalSql":"SELECT ... LIMIT 100","appliedRules":["WHITELIST_SELECT","AUTO_LIMIT_100"],"guardCostMs":7}

event: result
id: 11
data: {"columns":[{"name":"channel_name","type":"VARCHAR","label":"渠道名称"}],"rows":[["抖音",182344.5]],"rowCount":1,"truncated":false,"elapsedMs":86}

event: chart_spec
id: 12
data: {"type":"bar","title":"最近30天各渠道订单金额","dimension":{"field":"channel_name","label":"渠道名称"},"metrics":[{"field":"total_amount","label":"订单金额","unit":"元","seriesType":"bar"}],"reason":"单分类维度 + 单数值指标"}

event: done
id: 13
data: {"status":"success","historyId":1024,"traceId":"b7f1c2d3e4a5","totalCostMs":4210}
```

### 3.5 前端接入约束

- `EventSource` 不支持自定义请求体与 `Authorization` 头，必须使用 `fetch` + `ReadableStream` 手工解析 SSE 帧。
- 必须处理"空行分隔事件""多行 `data` 拼接""`event` 缺省为 `message`"三类边界。
- 收到 `done` 后主动 `AbortController.abort()`，避免连接泄漏。

---

## 4. 历史记录

### 4.1 `GET /api/bi/history`

| 参数 | 类型 | 必填 | 默认 | 说明 |
| --- | --- | --- | --- | --- |
| `page` | int | 否 | 1 | 页码，从 1 开始 |
| `size` | int | 否 | 20 | 每页条数，最大 100 |

**响应体**

```json
{
  "code": 0,
  "message": "OK",
  "data": {
    "total": 128,
    "page": 1,
    "size": 20,
    "items": [
      {
        "id": 1024,
        "userQuestion": "统计最近30天各渠道的订单金额和订单量",
        "generatedSql": "SELECT ... LIMIT 100",
        "chartType": "bar",
        "createTime": "2026-11-28 10:15:30"
      }
    ]
  },
  "traceId": "b7f1c2d3e4a5",
  "timestamp": "2026-11-28 10:16:00"
}
```

> 仅返回当前登录用户的数据（`user_id` 隔离），越权访问他条记录返回 `1003`。

### 4.2 `GET /api/bi/history/{id}`

返回单条记录详情，`data` 结构：

```json
{
  "id": 1024,
  "userQuestion": "统计最近30天各渠道的订单金额和订单量",
  "generatedSql": "SELECT ... LIMIT 100",
  "executionResult": {
    "columns": [{ "name": "channel_name", "type": "VARCHAR", "label": "渠道名称" }],
    "rows": [["抖音", 182344.5]],
    "rowCount": 1,
    "truncated": false,
    "elapsedMs": 86
  },
  "chartType": "bar",
  "createTime": "2026-11-28 10:15:30"
}
```

---

## 5. Schema 元数据

### 5.1 `GET /api/bi/schema/tables`

查询已登记的表清单，用于前端"数据地图"展示。

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `keyword` | string | 否 | 表名或字段注释模糊匹配 |

**响应体**

```json
{
  "code": 0,
  "message": "OK",
  "data": [
    {
      "tableName": "dwd_order",
      "columnCount": 18,
      "columns": [
        { "columnName": "channel_code", "comment": "渠道编码", "createTime": "2026-11-20 09:00:00" }
      ]
    }
  ],
  "traceId": "b7f1c2d3e4a5",
  "timestamp": "2026-11-28 10:16:00"
}
```

---

## 6. 手工 SQL 复核执行（P1 预留契约）

### 6.1 `POST /api/bi/execute`

用户在前端编辑 SQL 后重新执行。**必须** 复用同一套 `SqlGuard` 校验（HR-01 无豁免路径），校验失败直接返回错误，不建立 SSE。

**请求体**

```json
{ "sql": "SELECT channel_name FROM dim_channel LIMIT 100", "databaseId": 1 }
```

**响应体**：`data` 结构同 `result` 事件；`code` 为安全类错误码时表示被拦截。

---

## 7. 契约变更管理

1. 字段新增为向后兼容变更，可直接发版；字段删除 / 重命名 / 类型变更视为破坏性变更，需升版本号并同步本文件与前端类型定义。
2. 事件名、事件顺序、`done` 唯一性属于强契约，修改须走文档评审。
3. 安全相关错误码（`3xxx`）不得复用含义，新增规则须新增码值。

---

## 8. V2 契约增量（当前实现以此节为准）

V2 已将 `gen-sql` 从"生成即返回"升级为"生成 → 校验 → 真实执行 → 自动纠错"，并新增意图路由与真实 Schema / 历史接口。与上文早期 SSE 契约冲突处，以本节同步 JSON 契约为准。

### 8.1 `POST /api/bi/gen-sql` 响应字段

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `intent` | string | `DATA` / `CHAT` |
| `reply` | string \| null | `CHAT` 意图的引导回复（不生成 SQL） |
| `generatedSql` | string \| null | 模型原始 SQL |
| `safeSql` | string \| null | AST 沙箱放行后的最终 SQL（LIMIT ≤ 100） |
| `chartType` | string \| null | `line / bar / pie / table` |
| `xAxis` / `yAxis` | string \| null | 图表类目轴 / 数值轴字段（多指标逗号分隔） |
| `columns` | string[] | 真实结果列 |
| `rows` | array[] | 真实结果行（≤ 100） |
| `rowCount` / `elapsedMs` | number | 行数与执行耗时 |
| `executionStatus` | string | `SUCCESS` / `FAILED` / `CHAT` |
| `executionMessage` | string | 成功摘要或失败原因（含纠错次数） |
| `retryCount` | number | Self-Correction 次数（0~2） |
| `historyId` | number \| null | 落库后的历史 ID |

执行约束：真实连接 `chat_to_sql_bi`；查询超时 15s；最多返回 100 行；仅执行经沙箱放行的单条 SELECT；执行抛错时携带错误信息回喂模型，最多修正 2 次。

### 8.2 `GET /api/bi/schema`

返回 `SchemaTable[]`：`tableName`、`tableComment`、`columns[{columnName, dataType, comment}]`，数据源为 `information_schema`（当前库真实结构）。对应前端侧边栏 Schema Tree。

### 8.3 `GET /api/bi/history?limit=20`

返回历史会话列表：`[{id, question, chartType, createTime}]`，按 ID 倒序；`limit` 取值 1~50。

### 8.4 `GET /api/bi/history/{id}`

返回历史详情：`{id, question, sql, chartType, columns, rows, rowCount, elapsedMs, createTime}`；不存在返回 HTTP 404 / `1004`。

### 8.5 传输方式说明

当前 `gen-sql` 为同步 JSON；`docs/API.md §3.2` 的 SSE 事件协议仍未实现，待后续阶段以独立端点（如 `/api/bi/gen-sql/stream`）落地，避免破坏现有契约。

---

## 9. V3 契约增量（多轮上下文 / 业务洞察 / 管理员授权）

### 9.1 `POST /api/bi/gen-sql` 请求

```json
{ "question": "哪一个最高", "sessionId": "new-2f1c..." }
```

`sessionId` 必填于前端（后端为空时降级为 `default-session`）。后端按 `sessionId` 读取最近 4 条含 SQL 的历史，拼入 Prompt 以支持追问指代。

### 9.2 响应新增字段

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `sessionId` | string | 本次会话 ID |
| `insights` | string \| null | 💡 经营决策与行动建议（3~5 条，引用真实数字） |
| `riskLevel` | string \| null | `LOW / MEDIUM / HIGH / CRITICAL` |
| `riskMessage` | string \| null | 写操作风险说明 |
| `authToken` | string \| null | 一次性授权凭证 |
| `intent` | string | 扩展为 `DATA / CHAT / ANSWER / WRITE` |
| `executionStatus` | string | 扩展为 `SUCCESS / FAILED / CHAT / ANSWERED / PENDING_AUTH` |

- `ANSWER`：追问可直接依据会话结果回答，`sql` 为空、`reply` 为答案；
- `PENDING_AUTH`：检测到写操作，不执行、不落历史，返回 `generatedSql + riskLevel + riskMessage + authToken`。

### 9.3 `POST /api/bi/execute-authorized`

请求：`{ "token": "e8eff55f..." }`

| 情况 | HTTP | code |
| --- | --- | --- |
| 执行成功 | 200 | 0，`data={success, message, affectedRows}` |
| 凭证无效 / 已使用 / 过期（5 分钟） | 400 | 1005 |
| 授权语句非 INSERT/UPDATE/DELETE（如 DROP/TRUNCATE/ALTER） | 403 | 3001 |
| 数据库执行失败 | 503 | 5001 |

授权白名单仅允许单条 `INSERT / UPDATE / DELETE`；DDL 即使授权也一律拒绝。凭证消费即失效，不可重放。
