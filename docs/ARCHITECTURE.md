# Chat-to-SQL 智能数据 BI 分析工作台 — 系统架构设计（ARCHITECTURE）

| 项目 | 内容 |
| --- | --- |
| 文档版本 | v1.0.0 |
| 文档状态 | 已定稿（第一阶段：架构落地） |
| 关联文档 | [PRD.md](./PRD.md) · [API.md](./API.md) · [schema.sql](../backend/src/main/resources/schema.sql) |
| 更新日期 | 2026-11-28 |

> 本文档定义系统分层、组件职责、关键链路时序、安全校验管线与架构决策记录（ADR），是后续编码阶段的架构基线。文中不包含业务实现代码。

---

## 1. 架构总览

系统采用 **前后端分离 + 单后端分层** 架构：前端负责对话交互与图表渲染，后端负责 AI 编排与安全执行，数据侧分为"平台自身库"与"被分析的目标数据源"两类。

**核心设计原则**

1. **安全与智能解耦**：模型只负责"生成建议"，安全由确定性的 AST 校验器兜底，不依赖 Prompt 自律。
2. **只读执行**：目标数据源仅提供只读账号，权限是最后一道防线。
3. **流式优先**：SQL 与结论以 SSE 增量推送，降低等待感。
4. **可审计**：每次问答形成完整链路记录（问题、SQL、校验结论、结果、耗时）。

```mermaid
flowchart LR
    subgraph FE["前端 Vue 3 + Vite"]
        A1["对话面板"]
        A2["SQL 高亮展示"]
        A3["EChartsRenderer"]
        A4["历史会话"]
    end

    subgraph BE["后端 Spring Boot 3"]
        B1["BiController<br/>(REST + SSE)"]
        B2["BiOrchestrationService"]
        B3["SchemaRetriever"]
        B4["SqlGenerator<br/>(Spring AI)"]
        B5["SqlGuard<br/>(AST 白名单)"]
        B6["SqlExecutor<br/>(只读 + 超时)"]
        B7["ChartAdvisor"]
        B8["ChatHistoryRepository"]
    end

    subgraph DATA["数据与模型"]
        C1[("平台库 chat_to_sql_bi<br/>sys_user / bi_database_schema / bi_chat_history")]
        C2[("目标数据源<br/>只读账号 / 从库")]
        C3["大模型服务<br/>Chat + Embedding"]
    end

    A1 -->|"POST /api/bi/gen-sql (SSE)"| B1
    A2 --> B1
    A4 -->|"GET /api/bi/history"| B1
    B1 --> B2
    B2 --> B3
    B2 --> B4
    B2 --> B5
    B2 --> B6
    B2 --> B7
    B2 --> B8
    B3 --> C3
    B3 --> C1
    B4 --> C3
    B6 --> C2
    B8 --> C1
    B1 -.->|"chart_spec / result 事件"| A3
```

### 1.1 分层职责

| 层次 | 组件 | 职责 | 禁止事项 |
| --- | --- | --- | --- |
| 接入层 | `BiController` | 参数校验、鉴权上下文注入、建立 SSE 通道、错误码映射 | 不写业务逻辑，不直接访问数据源 |
| 编排层 | `BiOrchestrationService` | 串接召回 → 生成 → 校验 → 执行 → 图表推导，控制重试与降级 | 不绕过 `SqlGuard` |
| 能力层 | `SchemaRetriever` / `SqlGenerator` / `SqlGuard` / `SqlExecutor` / `ChartAdvisor` | 单一职责的领域能力组件 | 组件间不得反向依赖编排层 |
| 持久层 | `*Repository` | 元数据查询、历史落库、用户查询 | 不承载安全判定逻辑 |

---

## 2. 核心链路时序图

> 覆盖需求规定的完整链路：用户提问 → Schema RAG 召回 → 大模型生成 SQL → AST 安全拦截 → 数据库沙箱只读执行 → 前端 ECharts 渲染。

```mermaid
sequenceDiagram
    autonumber
    actor U as 用户
    participant FE as 前端 (Vue 3)
    participant CT as BiController
    participant OR as 编排服务
    participant RAG as SchemaRetriever
    participant VDB as 元数据库 (bi_database_schema)
    participant LLM as 大模型 / Embedding
    participant GD as SqlGuard (AST)
    participant DB as 目标库 (只读沙箱)
    participant ECharts as EChartsRenderer

    U->>FE: 输入自然语言问题并提交
    FE->>CT: POST /api/bi/gen-sql (Accept: text/event-stream)
    CT->>CT: 校验 JWT 与入参，生成 trace_id
    CT-->>FE: SSE 连接建立

    CT->>OR: ask(question, userId, databaseId)
    OR->>RAG: retrieve(question, topK=5)
    RAG->>LLM: 问题向量化 (Embedding)
    LLM-->>RAG: 向量
    RAG->>VDB: 向量召回 + 关键词加权，按表聚合
    VDB-->>RAG: 候选表与字段中文注释
    RAG-->>OR: Schema 上下文（精简 DDL）
    OR-->>FE: event: schema_retrieved (命中表、召回置信度)

    OR->>LLM: 组装 Prompt，请求生成 SQL
    loop 流式生成
        LLM-->>OR: SQL token 增量
        OR-->>FE: event: sql_delta (增量文本)
    end
    LLM-->>OR: 生成完成（distinct, 单条 SELECT）
    OR-->>FE: event: sql_complete (完整 SQL)

    OR->>GD: validate(sql)
    alt 校验通过
        GD->>GD: AST 白名单校验 + 追加/改写 LIMIT 100
        GD-->>OR: 安全 SQL
        OR-->>FE: event: guard_passed (最终 SQL)

        OR->>DB: executeReadOnly(sql, timeout=10s)
        DB-->>OR: ResultSet (≤ 100 行)
        OR->>OR: 结果序列化为列定义 + 数据行

        OR->>OR: ChartAdvisor 推导图表类型
        OR->>OR: 异步落库 bi_chat_history
        OR-->>FE: event: result (列定义、数据行、耗时、行数)
        OR-->>FE: event: chart_spec (类型、维度、指标)
        OR-->>FE: event: done
        FE->>ECharts: 按 ChartSpec 装配 option 并渲染
        ECharts-->>U: 展示可交互图表 + SQL + 数据明细
    else 校验未通过
        GD-->>OR: 拒绝原因 (违规类型、位置)
        OR->>OR: 记录安全审计日志（不执行任何 SQL）
        OR-->>FE: event: guard_rejected (code, message)
        OR-->>FE: event: done (status=failed)
        FE-->>U: 展示"语句不安全，已拦截"及原因
    end
```

---

## 3. SQL 安全校验管线（SqlGuard）

> **统一口径（阶段二定稿）**：允许标准 `SELECT` 查询，但针对无分页的查询自动追加 `LIMIT 100` 兜底，严格拦截非 `SELECT` 的写操作。以下管线为该口径的完整展开，校验器为纯静态（不触库），任何执行路径均不可绕过。

```mermaid
flowchart TD
    S["候选 SQL"] --> N0{"空值 / 长度超过 8KB?"}
    N0 -->|是| R0["拒绝: SQL_INVALID"]
    N0 -->|否| N1["去除 Markdown 代码块与注释"]
    N1 --> N2{"解析 AST 成功?"}
    N2 -->|否| R1["拒绝: SQL_PARSE_ERROR"]
    N2 -->|是| N3{"语句数量 = 1 且类型 = SELECT?"}
    N3 -->|否| R2["拒绝: WRITE_OPERATION_FORBIDDEN<br/>(DROP/DELETE/UPDATE/INSERT/...)"]
    N3 -->|是| N4{"访问系统库?<br/>information_schema / mysql / sys"}
    N4 -->|是| R3["拒绝: SYSTEM_SCHEMA_FORBIDDEN"]
    N4 -->|否| N5{"是否为 SELECT * ?"}
    N5 -->|是| A0["标记 FIELD_EXPANSION<br/>（放行前展开为显式字段，不阻断）"]
    N5 -->|否| N6{"结构约束超限?<br/>JOIN 超过 5 / 子查询超过 2 层 / UNION / FOR UPDATE"}
    A0 --> N6
    N6 -->|是| R5["拒绝: STRUCTURE_LIMIT_EXCEEDED"]
    N6 -->|否| N7{"引用字段是否在召回 Schema 内?"}
    N7 -->|否| R6["拒绝: UNKNOWN_COLUMN<br/>→ 触发一次重新生成"]
    N7 -->|是| N8{"存在 LIMIT?"}
    N8 -->|无| A1["追加 LIMIT 100"]
    N8 -->|有且超过 100| A2["改写为 LIMIT 100"]
    N8 -->|有且不超过 100| A3["保留"]
    A1 --> OK["放行: 只读执行"]
    A2 --> OK
    A3 --> OK
    R0 --> LOG["写安全审计日志并结束"]
    R1 --> LOG
    R2 --> LOG
    R3 --> LOG
    R5 --> LOG
    R6 --> LOG
```

**校验器契约**：输入 `sql` + 召回 Schema 白名单，输出 `GuardResult{ passed, finalSql, violations[] }`。校验器必须是**纯静态**（不触库），性能目标 P99 < 20ms。

---

## 4. 部署视图

```mermaid
flowchart TB
    subgraph Client["用户侧"]
        BR["浏览器 (桌面 / 移动)"]
    end

    subgraph Server["应用服务器"]
        NG["Nginx / 网关<br/>HTTPS · 静态资源 · SSE 缓冲关闭"]
        APP["Spring Boot 应用<br/>api / ai-orchestration"]
    end

    subgraph Middleware["中间件"]
        MYSQL[("MySQL 8<br/>平台库 chat_to_sql_bi")]
        TARGET[("目标数据源<br/>只读账号 / 只读从库")]
        VEC[("向量存储<br/>Schema 嵌入索引")]
        MODEL["大模型服务<br/>(Chat / Embedding)"]
    end

    BR -->|HTTPS + SSE| NG
    NG -->|proxy_buffering off| APP
    APP --> MYSQL
    APP --> TARGET
    APP --> VEC
    APP --> MODEL
```

**部署要点**

- 网关必须对 SSE 关闭响应缓冲（`proxy_buffering off; proxy_read_timeout 120s`），否则前端会"一次性收到全部内容"。
- 目标数据源连接池独立配置，`readOnly=true`，`statement_timeout` / `socketTimeout` 与业务超时（10s）对齐。
- 平台库与目标库物理隔离，禁止使用同一账号。

---

## 5. 关键架构决策（ADR）

| 编号 | 决策 | 备选方案 | 结论与理由 |
| --- | --- | --- | --- |
| ADR-01 | 使用 AST 白名单校验而非正则/关键字黑名单 | 正则关键词过滤 | 正则易被注释、大小写、函数别名绕过；AST 判定语句类型与结构，语义级可靠 |
| ADR-02 | LIMIT 100 在服务端强制改写 | 前端截断 / 完全依赖模型 | 前端截断已消耗数据库与网络资源；模型不可信；服务端改写是唯一有效兜底 |
| ADR-03 | SSE 替代 WebSocket | WebSocket / 长轮询 | 链路是单向"服务端推、客户端收"，SSE 基于 HTTP 更易穿透网关、实现与调试成本低 |
| ADR-04 | 混合检索（向量 + 关键词） | 仅向量检索 | 表名、英文列名是强信号，纯向量在专有名词上召回不稳 |
| ADR-05 | 图表类型由规则推导，模型仅提供建议 | 完全信任模型给出的 chart_type | 规则可解释、可测试；模型建议作为提示参与排序 |
| ADR-06 | 生成 SQL 落列 `generated_sql`，结果落 JSON 列 | 全部塞 JSON | 便于按 SQL 审计与检索，同时保留结构化结果 |
| ADR-07 | 单后端分层，组件化能力层 | 微服务拆分 | 当前规模下过度拆分增加运维成本；能力层以接口隔离，后续可按 `SqlGuard`、RAG 独立拆出 |

---

## 6. 工程目录结构

```text
D:\chat-to-sql-bi\
├── docs/                          # 设计文档与接口契约
│   ├── PRD.md                     # 产品需求与核心架构
│   ├── ARCHITECTURE.md            # 架构设计与时序图（本文）
│   └── API.md                     # REST / SSE 接口契约
├── backend/                       # 后端工程（Spring Boot 3 + Spring AI）
│   ├── src/main/java/             # 应用代码（分层：controller / service / guard / retriever / repository）
│   ├── src/main/resources/
│   │   └── schema.sql             # MySQL 初始化脚本（3 张核心表）
│   └── src/test/java/             # 单元测试与集成测试（含安全用例集）
└── frontend/                      # 前端工程（Vue 3 + Vite + ECharts）
    └── src/                       # 视图、组件、API 封装、图表装配
```

**后续编码阶段的落地约定**

- 后端包结构：`com.chattosql.bi` 下按 `controller → service → ai → guard → execution → chart → repository` 分包，`guard` 与 `execution` 独立成包，便于单独测试与审计。
- 安全用例集作为独立测试套件维护（用例见 PRD HR-01 ~ HR-06），任何改动必须保证用例全绿。
- 前端 API 层统一封装 SSE 解析（基于 `fetch` + `ReadableStream`，因 `EventSource` 不支持 POST 请求体）。

---

## 7. 扩展性设计

| 扩展点 | 设计方式 |
| --- | --- |
| 多数据源 | `databaseId` 贯穿召回与执行，`DataSourceRegistry` 按 ID 路由；Schema 元数据按源分组 |
| 多模型供应商 | 依赖 Spring AI `ChatModel` / `EmbeddingModel` 抽象，按配置切换，业务层不感知 |
| 安全策略演进 | `SqlGuard` 以规则链实现（`List<GuardRule>`），新增规则即插即用，不修改编排流程 |
| 图表类型扩展 | `ChartAdvisor` 输出 `ChartSpec`，前端渲染器按 `type` 注册，新增类型不影响既有逻辑 |
| 指标语义层 | 预留"指标定义 → SQL 片段"映射，后续可将常见问法直译为受控 SQL 模板，减少模型调用 |
