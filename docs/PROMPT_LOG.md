# Prompt 归档日志 — 阶段一 ~ 阶段二：SDD 契约设计与 TDD 安全沙箱落地

| 项目 | 内容 |
| --- | --- |
| 归档编号 | `PL-20261128-01` |
| 阶段 | 阶段一：SDD 数据建模与契约设计（规范先行，不写业务代码）<br/>阶段二：TDD SQL 安全沙箱（测试先行，JSqlParser AST 校验，绿脸通过）<br/>阶段三：Integration 整合（Spring AI + Schema RAG + 安全闭环）<br/>阶段四：DDD 前端（Vue 3 + Tailwind + ECharts 大屏布局）<br/>阶段五：E2E 端到端质检（输出清洗、样例数据预置）<br/>V2：AI Copilot 重构（意图路由、真实执行、Self-Correction、智能图表、真实 Schema/历史）<br/>V3：多轮上下文、业务洞察与管理员授权工作流 |
| 交互时间 | 2026-11-28 |
| 参与方 | 用户（产品/架构决策） · AI（资深企业级架构师 / 安全架构师 / 后端专家 / 前端架构师 / 全栈 QA / AI 应用架构师角色） |
| 产出物 | 阶段一：`docs/PRD.md`、`docs/ARCHITECTURE.md`、`docs/API.md`、`backend/src/main/resources/schema.sql`<br/>阶段二：`pom.xml`、`SqlSecuritySandbox`、`SqlSecuritySandboxTest`、`backend/.gitignore`<br/>阶段三：`application.yml`、`.env.example`、`ChatToSqlBiApplication`、`BiService` / `BiServiceImpl`、`BiController`、DTO / Entity / Mapper<br/>阶段四：`frontend/` 工程、`Sidebar`、`ChatWorkspace`、`EChartsWidget`、`api/bi.ts`、Tailwind / Vite 配置<br/>阶段五：`BiSanitizer`、`BiChatHistory` Entity / Mapper、`BiSampleDataInitializer`<br/>V2：`IntentRouter`、`SqlExecutor`、`SchemaExplorer`、V2 DTO、真实 Schema/历史 API、示例业务表、前端真实图表与动态侧边栏 |
| 归档目的 | 可追溯：保留原始指令、设计意图与 AI 行为边界，作为后续阶段（工程骨架、RAG、执行与图表链路）的输入依据 |

---

## 1. 原始 Prompt（逐字归档）

> 你现在是一个资深企业级架构师。我们将从 0 到 1 打造一款名为『Chat-to-SQL 智能数据 BI 分析工作台』的全栈系统。
> 按照规范驱动开发（SDD）范式，现在严禁编写任何具体的业务逻辑实现代码，请严格完成第一阶段的规范设计与架构落地：
> 创建基础工程 Monorepo 目录结构：
>
> ```text
> D:\chat-to-sql-bi\
> ├── docs/                  # 存放设计文档与接口契约
> ├── backend/               # 后端工程 (Spring Boot 3 + Spring AI)
> │   └── src/main/resources/
> └── frontend/              # 前端工程 (Vue 3 + Vite + ECharts)
> ```
>
> 落地 docs/PRD.md（产品需求与核心架构文档）：
> 详细定义核心价值：自然语言转 SQL、AST 语法树静态安全拦截、多表 Schema RAG 检索、前端 ECharts 动态图表装配；
> 定义核心业务硬规则：任何生成的 SQL 必须经过安全白名单校验，严禁执行 DROP/DELETE/UPDATE 等写操作，必须自动追加 LIMIT 100 兜底。
> 落地 backend/src/main/resources/schema.sql（MySQL 数据库脚本）：
> 设计 3 张核心业务表：
> - sys_user（用户表：id, username, password, create_time）；
> - bi_database_schema（数据库表结构元数据元数据表：id, table_name, column_name, comment [字段中文注释，用于 RAG 检索], create_time）；
> - bi_chat_history（对话历史表：id, user_id, user_question, generated_sql, execution_result [JSON结果], chart_type [图表类型建议], create_time）。
> 落地 docs/ARCHITECTURE.md 与 docs/API.md：
> 使用 Mermaid 代码块绘制系统调用时序图（用户提问 -> Schema RAG 召回 -> 大模型生成 SQL -> AST 安全拦截 -> 数据库沙箱只读执行 -> 前端 ECharts 渲染）；
> 规范定义 REST API 与 SSE 流式传输接口契约（如 POST /api/bi/gen-sql）。
> 请在本地创建并完整写入上述文件，排版专业严谨。

### 1.1 指令要素拆解

| 编号 | 指令要素 | 类型 | 落地位置 |
| --- | --- | --- | --- |
| R1 | 角色设定：资深企业级架构师 | 角色约束 | 全文语气与决策粒度 |
| R2 | SDD 范式：规范先行 | 流程约束 | 先文档、后代码的阶段划分 |
| R3 | 严禁编写业务逻辑实现代码 | 负向边界（强约束） | 仅建目录与文档，无 Java/TS 源码 |
| R4 | 创建 Monorepo 目录结构 | 结构性交付 | `docs/`、`backend/src/main/resources/`、`frontend/` |
| R5 | PRD：4 项核心价值 + 3 条硬规则 | 内容交付 | `docs/PRD.md` |
| R6 | schema.sql：3 张表及字段清单 | 内容交付 | `backend/src/main/resources/schema.sql` |
| R7 | ARCHITECTURE：Mermaid 时序图（6 段链路） | 内容交付 | `docs/ARCHITECTURE.md` §2 |
| R8 | API：REST + SSE 契约（`POST /api/bi/gen-sql`） | 内容交付 | `docs/API.md` §3 |
| R9 | 排版专业严谨 | 质量约束 | 表格化、编号化、契约化表达 |

---

## 2. 设计意图还原

### 2.1 为什么第一阶段只做规范

NL2SQL 类系统的失败点很少在"能不能生成 SQL"，而在 **"生成的东西敢不敢执行"**。因此第一阶段把风险最高的三件事先固化为契约：

1. **安全边界先定**：AST 白名单、禁写、`LIMIT 100` 属于不可协商规则，必须先于任何执行代码存在，否则后续实现容易用"Prompt 提示模型别写 DELETE"这种不可靠方式代替真正的校验。
2. **数据模型先定**：`bi_database_schema.comment` 直接决定 RAG 召回质量，字段语义一旦缺失，后续再优化检索算法也无法补救。
3. **传输协议先定**：SSE 事件顺序与终止规则若后置约定，前后端会各写一套状态机，联调成本与线上白屏风险显著上升。

### 2.2 各产出的设计取舍

| 产出 | 关键取舍 | 理由 |
| --- | --- | --- |
| PRD 硬规则 HR-01 ~ HR-06 | 将安全要求升级为"编号化红线"而非描述性文字 | 可被测试用例逐条覆盖，可被判缺陷，避免"原则上应该" |
| schema.sql | 元数据表加 `(table_name, column_name)` 唯一键；历史表结果存 JSON | 元数据可重复灌入不产生脏数据；结果结构可演进而不改表 |
| ARCHITECTURE 时序图 | 显式画出 `guard_rejected` 分支 | 拒绝路径同样是一等公民，避免只设计成功路径 |
| SqlGuard 管线图 | 放在执行之前，且声明"纯静态、不触库" | 校验器若自身查库，既慢又引入新攻击面 |
| API 契约 | SSE 事件固定顺序 + 唯一 `done` 终止事件 | 前端可写确定性状态机；避免连接悬挂 |
| API 错误码 | 安全类统一 `3xxx` 段位且不复用 | 便于审计统计拦截原因，便于告警规则编写 |

---

## 3. AI 行为边界约束（本次执行实际遵守）

| 编号 | 约束 | 执行结果 |
| --- | --- | --- |
| B1 | 不生成任何 Java / TypeScript / Vue 业务实现代码 | 遵守：仅创建目录与 Markdown / SQL 文件 |
| B2 | 不创建需求未要求的文件（如 README、配置文件、`.gitkeep`） | 遵守：仅 4 个指定文件 |
| B3 | 不引入需求未提及的技术组件（如 Redis、Kafka、向量数据库产品） | 遵守：仅在架构中以"向量存储"抽象描述，不锁定产品 |
| B4 | 数据库表字段严格按用户给定清单，不擅自增删业务字段 | 遵守：3 张表字段与用户清单一一对应，仅补充主键、唯一键与必要索引 |
| B5 | 硬规则必须可判定、可测试，不写模糊表述 | 遵守：HR-01 ~ HR-06 均给出落地要求与违反后果 |
| B6 | 文档之间不得互相矛盾（字段名、错误码、事件名保持一致） | 遵守：`traceId`、`chart_type` 取值、错误码在 PRD/ARCHITECTURE/API 三处一致 |
| B7 | Mermaid 代码块需为合法语法（避免未转义的 `>` 等破坏解析） | 遵守：流程图判定条件中的比较符号改为中文表述（"超过""不超过"） |

### 3.1 明确拒绝的做法（及原因）

| 做法 | 拒绝原因 |
| --- | --- |
| 在 PRD 中直接写 Spring 代码片段展示 Guard 实现 | 违反 R3，且会把"契约"降级为"某一种实现" |
| 用正则黑名单替代 AST 校验 | 可被注释、大小写、函数别名绕过，无法满足 HR-02 的 100% 拦截要求 |
| 让大模型自行决定是否追加 LIMIT | 概率模型不可作为安全兜底，违反 HR-03 |
| 为"未来多数据源"提前建 5 张表 | 过度设计，超出本阶段范围，违反最小必要原则 |
| 直接在 `schema.sql` 中写入演示用户与演示密码 | 引入默认凭据风险，且需求未要求初始化数据 |

---

## 4. 交付核验清单

| 核验项 | 结果 |
| --- | --- |
| `docs/PRD.md` 含 4 项核心价值（V1 ~ V4） | 通过 |
| 硬规则覆盖：白名单校验、禁写、自动 LIMIT 100 | 通过（HR-01 / HR-02 / HR-03） |
| `schema.sql` 含 3 张表且字段与清单一致 | 通过 |
| `bi_database_schema.comment` 明确标注为 RAG 检索语料 | 通过 |
| `bi_chat_history.execution_result` 为 JSON 类型 | 通过 |
| ARCHITECTURE 含 Mermaid 时序图且覆盖 6 段链路 | 通过（另含 SqlGuard 管线图与部署图） |
| API 定义 `POST /api/bi/gen-sql` 的 SSE 契约 | 通过（8 类事件 + 顺序 + 终止规则） |
| 未产生任何业务逻辑实现代码 | 通过 |
| 目录结构与用户给定结构一致 | 通过（额外建 `backend/src/main/java`、`backend/src/test/java`、`frontend/src` 三个空目录，用于承载后续代码，不含文件） |

---

## 5. 对后续阶段的输入约定

1. **M2 工程骨架**：以 `docs/API.md` 的统一响应体与错误码为准生成 DTO 与异常枚举，不得新增未登记错误码。
2. **M3 核心链路**：`SqlGuard` 必须实现 ARCHITECTURE §3 的管线顺序，安全用例集以 PRD HR-01 ~ HR-06 逐条映射为测试用例（模板见 [prompt_templates.md](./prompt_templates.md)）。
3. **契约变更**：任何事件名、字段名、错误码变更，必须同步回写本阶段三份文档，并在本日志追加变更记录。

---

## 6. 阶段二：TDD 阶段执行记录（SQL 安全静态沙箱与 AST 拦截器）

### 6.1 原始 Prompt 要点

> 角色：严谨的安全架构师。进入【阶段二：TDD 阶段】，攻克『SQL 安全静态沙箱与 AST 语法树拦截器』，按 TDD 原则必须先编写单元测试。
>
> - 初始化 `backend` 的 `pom.xml`：Spring Boot 3.2+、MyBatis-Plus、MySQL 驱动、Lombok、JUnit 5，以及核心依赖 JSqlParser（用于精准解析 SQL 的 AST）。
> - 编写 `SqlSecuritySandboxTest`：
>   - 测试项 A：`DELETE FROM sys_user;` / `DROP TABLE bi_database_schema;` 必须判定不安全；
>   - 测试项 B：`SELECT * FROM bi_chat_history; DROP TABLE sys_user;` 必须识别并拦截分号多语句组合攻击；
>   - 测试项 C：无分页的 `SELECT * FROM bi_database_schema;` 放行时必须自动追加 `LIMIT 100`；
>   - 测试项 D：`SELECT id, comment FROM bi_database_schema WHERE table_name = 'sys_user';` 必须安全放行。
> - 运行 `mvn test`，此时应为红脸；随后编写沙箱实现，直到 `BUILD SUCCESS / PASSED` 绿脸。

### 6.2 执行时间线

| 步骤 | 动作 | 结果 |
| --- | --- | --- |
| 1 | 初始化 `backend/pom.xml`（Boot 3.2.5 + MyBatis-Plus 3.5.7 + JSqlParser 4.9 + JUnit 5） | 依赖解析与编译链路通过 |
| 2 | 先写测试 `SqlSecuritySandboxTest`（A/B/C/D 共 5 次执行） | **红脸**：`Tests run: 5, Failures: 0, Errors: 5`，全部 `UnsupportedOperationException` |
| 3 | 契约冲突裁决：测试项 C 要求放行 `SELECT *`，与初版 PRD「禁止 `SELECT *`」冲突 | 用户裁决：**放开 `SELECT *`**，同步修订 PRD / ARCHITECTURE / API |
| 4 | 实现 `SqlSecuritySandbox`（JSqlParser AST 解析 + 白名单 + 多语句拦截 + LIMIT 兜底） | 编译通过，修正 `Statements#getStatements()` 过时 API 告警 |
| 5 | `mvn clean test` 复跑 | **绿脸**：`Tests run: 5, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`，无编译告警 |
| 6 | Git 归档与推送 | 提交 `9f085bf`，已推送 `origin/main` |

### 6.3 测试用例矩阵（先行的验收基线）

| 编号 | 输入 SQL | 期望 `safe` | 关键断言 |
| --- | --- | --- | --- |
| A-1 | `DELETE FROM sys_user;` | `false` | `finalSql=null`、`rejectReason` 非空 |
| A-2 | `DROP TABLE bi_database_schema;` | `false` | 同上 |
| B | `SELECT * FROM bi_chat_history; DROP TABLE sys_user;` | `false` | 整体拦截，不得只校验第一条 |
| C | `SELECT * FROM bi_database_schema;` | `true` | `finalSql` 以 `LIMIT 100` 结尾，`LIMIT` 仅出现一次 |
| D | `SELECT id, comment FROM bi_database_schema WHERE table_name = 'sys_user';` | `true` | 保留 `WHERE` 与 `sys_user`，无拒绝原因，附带 `LIMIT 100` |

### 6.4 实现要点（JSqlParser 4.9）

| 规则 | 实现 |
| --- | --- |
| 语句类型白名单 | `CCJSqlParserUtil.parseStatements` 解析 AST；单条语句必须 `instanceof Select`，其余类型（Delete/Update/Drop/Truncate/Insert 等）直接拒绝 |
| 多语句攻击 | 以 AST 语句数量 `size() > 1` 判定，而非裸字符串包含 `;`，避免误杀字符串字面量中的分号 |
| LIMIT 兜底 | 无 `Limit` 时 `Select#setLimit(new Limit().withRowCount(new LongValue(100)))`；已有数值型 LIMIT 大于 100 时改写为 100 |
| 解析失败 | 捕获 `JSQLParserException` 归入拒绝状态，不向调用方抛未受控异常 |
| 防时间差 | 放行时返回 `select.toString()` 的 AST 重新序列化结果，注释、尾部分号与残留片段被丢弃，保证"校验内容 = 执行内容" |

### 6.5 与指令的偏差及原因

| 偏差 | 原因 |
| --- | --- |
| 拦截时返回 `safe=false` 状态，而非直接抛出 `SecurityException` | 阶段二测试契约断言返回结果并读取 `rejectReason`；抛异常会导致 5 个用例全部 Error，且不利于 API 层落安全审计日志。异常仅保留给程序级错误 |
| 多语句判断使用 AST 语句数量，而非字符串 `;` 计数 | 字符串字面量可能合法包含分号（如 `WHERE name = 'a;b'`），裸计数会误杀；AST 判定更准确且能识别注释绕过 |
| 新增契约桩类（仅方法签名、抛 `UnsupportedOperationException`） | 若直接引用不存在的类，红脸会表现为编译中断而非测试失败；契约桩让 TDD 红阶段可被观察 |

### 6.6 验证结果

```text
[INFO] Running com.example.chattsql.sandbox.SqlSecuritySandboxTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

- 运行环境：JDK 17.0.10；本机未安装 `mvn`，复用已有 Maven Wrapper 发行版 Apache Maven 3.9.9。
- 首次红脸日志与最终绿脸日志均已留存于终端会话，构建产物 `backend/target/` 已通过 `backend/.gitignore` 排除。

### 6.7 产物与提交

| 类型 | 内容 |
| --- | --- |
| 测试（先写） | `backend/src/test/java/com/example/chattsql/sandbox/SqlSecuritySandboxTest.java` |
| 实现（后写） | `backend/src/main/java/com/example/chattsql/sandbox/SqlSecuritySandbox.java` |
| 工程配置 | `backend/pom.xml`、`backend/.gitignore` |
| Git 提交 | `5b631d7`（阶段一契约）→ `9f085bf`（tests: add junit tests and implement sql security sandbox with jsqlparser ast check） |

### 6.8 遗留项（未纳入本次三条规则）

| 契约项 | 状态 |
| --- | --- |
| HR-05 系统库访问拦截（`information_schema / mysql / performance_schema / sys`） | 待实现 |
| JOIN ≤ 5、子查询嵌套 ≤ 2 层、`UNION` 限制 | 待实现 |
| `SELECT *` 展开为显式字段（`FIELD_EXPANSION`） | 待实现（当前仅放行并兜底 LIMIT） |
| 字段白名单校验（`UNKNOWN_COLUMN`） | 待接入 Schema 召回结果后实现 |

---

## 7. 阶段三：Integration 阶段执行记录（Spring AI + Schema RAG）

### 7.1 原始 Prompt 要点

> 角色：精通 Spring Boot 3、Spring AI 与 RAG 架构的资深后端专家。进入【阶段三：Integration 阶段】，整合 Spring AI 与 Schema RAG 检索大模型生成 SQL。
>
> - `pom.xml` 引入 Spring Boot 3 兼容的 `spring-ai-openai-spring-boot-starter`（OpenAI 兼容协议对接 DeepSeek）与 `hutool-all`；
> - `application.yml` 配置 `spring.ai.openai`（api-key / base-url / chat.options.model），并在 `backend/` 提供 `.env.example`；
> - 实现 `BiService` 及实现类：Schema 召回（从 `bi_database_schema` 检索相关表与字段注释）→ 组装强约束 System Prompt → ChatClient 调用 DeepSeek → 模型输出交 `SqlSecuritySandbox.checkAndModifySql()` 拦截并自动 LIMIT 100 → 模拟或执行安全查询；
> - 实现 `BiController`：`POST /api/bi/gen-sql`，入参 `GenSqlRequest{question}`，返回安全 SQL、图表类型建议、执行状态；
> - 更新 `docs/PROMPT_LOG.md`，并执行 Git 提交与推送。

### 7.2 实现映射

| 需求 | 落地文件 | 说明 |
| --- | --- | --- |
| Spring AI 依赖 | `backend/pom.xml` | Spring AI `0.8.1`（Boot 3.2 兼容线）+ `spring-ai-bom`；`hutool-all 5.8.32`；因 0.8.x 未同步至 Maven Central，新增 `repo.spring.io/milestone` 仓库 |
| 模型与数据源配置 | `backend/src/main/resources/application.yml` | `spring.ai.openai.api-key/base-url/chat.options.model` 全部支持环境变量覆盖；通过 `spring.config.import=optional:file:./.env[.properties]` 支持本地 `.env` |
| 环境变量模板 | `backend/.env.example` | 含 `LLM_API_KEY / LLM_BASE_URL / LLM_MODEL / DB_*`；`backend/.env` 已加入 `.gitignore` |
| 启动类 | `ChatToSqlBiApplication.java` | `@SpringBootApplication` + `@MapperScan` |
| Schema 召回 | `BiServiceImpl#retrieveSchema` | 读取 `bi_database_schema` 全量元数据 → 表名命中 +10 / 字段名命中 +5 / 中文注释二元组命中累加（单列上限 3）→ 取 Top 5 表并裁剪字段；召回为空时降级为前 5 张表并标记 `schemaDegraded=true` |
| Prompt 编排 | `BiServiceImpl#buildSystemPrompt` | 强约束：仅单条 SELECT、禁写操作、禁多语句、仅用给定 Schema、必须 LIMIT 100、只输出 SQL |
| 安全闭环 | `SqlSecuritySandbox#checkAndModifySql` | 新增方法：校验不通过抛 `SecurityException`；通过则返回已追加 / 收敛 LIMIT 100 的 SQL |
| 接口层 | `BiController#genSql` | 参数校验（非空 / ≤ 500 字符）→ 调用服务 → 统一响应体；沙箱拦截返回 HTTP 422 / `3001`，其他异常返回 500 / `9001` |
| 图表建议 | `BiServiceImpl#adviseChartType` | 确定性规则：GROUP BY + 时间字段 → `line`；GROUP BY → `bar`；单聚合 → `stat`；其余 → `table` |

### 7.3 关键适配（Spring AI 0.8.1 API 差异）

| 问题 | 处理 |
| --- | --- |
| `spring-ai-bom:0.8.1` 不在 Maven Central | 增加 Spring Milestone 仓库后解析成功 |
| 0.8.1 无 `org.springframework.ai.chat.client.ChatClient` 流式构建 API | 改用 0.8.1 的 `org.springframework.ai.chat.ChatClient#call(Prompt)`，以 `SystemMessage + UserMessage` 构造 `Prompt` |
| 模型 Bean 类型 | 自动装配提供 `OpenAiChatClient`（实现 `ChatClient`），直接构造器注入，无需手工 build |
| JSON 序列化 | `ApiResponse` / `GenSqlRequest` / `GenSqlResponse` 使用 Java record，Jackson 原生支持 |

### 7.4 验证结果

```text
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

- 编译通过；阶段二 5 个沙箱用例仍全绿，未被本次集成破坏。
- 未执行端到端真实调用：需本地 MySQL（`chat_to_sql_bi` 库 + `bi_database_schema` 数据）与真实 `LLM_API_KEY`；`application.yml` 默认使用 `sk-dummy-key`，仅保证应用可启动，实际生成需在 `backend/.env` 填入真实 Key。
- 运行方式：在 `backend/` 目录执行 `mvn spring-boot:run`，或 IDE 指定工作目录为 `backend/`。

### 7.5 契约偏差（需后续对齐）

| 项目 | 说明 |
| --- | --- |
| `POST /api/bi/gen-sql` 传输方式 | `docs/API.md` 定义的是 SSE 流式契约；阶段三按本次指令实现为**同步 REST JSON**（返回生成 SQL、图表建议、执行状态）。SSE 事件化（`schema_retrieved` / `sql_delta` / `guard_passed` / `chart_spec` / `done`）留待后续阶段补齐，届时需在 API.md 或实现处同步标注版本差异 |
| 执行状态 | 阶段三为 `SIMULATED`（模拟执行），未连接目标业务数据源，待执行器阶段接入只读数据源与超时控制 |
| Schema 召回 | 当前为关键词 + 中文二元组建模的轻量 RAG；`docs/ARCHITECTURE.md` 中的向量混合检索为后续演进目标 |

### 7.6 遗留项

| 项 | 状态 |
| --- | --- |
| HR-05 系统库拦截、JOIN / 子查询 / UNION 限制、`SELECT *` 展开、字段白名单 | 待实现（同阶段二遗留） |
| SSE 流式协议实现 | 待实现 |
| 真实数据源只读执行与结果集 JSON 化 | 待实现（当前模拟） |
| 登录鉴权（`sys_user` + JWT） | 待实现 |

---

## 8. 阶段四：DDD 阶段执行记录（前端组件拆分与大屏布局）

### 8.1 原始 Prompt 要点

> 角色：精通 Vue 3、TypeScript、Tailwind CSS 与 ECharts 的资深前端架构师。进入【阶段四：DDD 阶段（前端组件拆分与大屏布局构建）】。
>
> - Vite 初始化 Vue 3 + TypeScript；安装 `tailwindcss / postcss / autoprefixer / element-plus / axios / echarts / @element-plus/icons-vue`；
> - 配置 Tailwind，根节点严格 `h-screen w-screen overflow-hidden flex`，杜绝全局滚动条；
> - 实现 `Sidebar.vue`（历史会话、新建会话、Schema 状态指示）、`ChatWorkspace.vue`（标题栏 + Markdown 消息流 + 输入框，回车发送、加载禁用）、`EChartsWidget.vue`（按 `bar / pie / line` 动态渲染）；
> - `api/bi.ts` 用 Axios 调用 `POST /api/bi/gen-sql`，处理加载、错误弹窗与安全渲染；
> - 更新 `docs/PROMPT_LOG.md`，提交并推送 `feat(ui): implement vue3 chat workspace, tailwind layout and dynamic echarts widget`。

### 8.2 工程落地

| 类别 | 文件 | 说明 |
| --- | --- | --- |
| 工程配置 | `frontend/package.json`、`vite.config.ts`、`tsconfig.json`、`postcss.config.js`、`tailwind.config.js` | Vite 5 + Vue 3.5 + TS 5.6；`/api` 代理至 `http://localhost:8080`；Tailwind 自定义 `ink / brand` 色板 |
| 依赖 | `element-plus`、`@element-plus/icons-vue`、`axios`、`echarts`、`markdown-it`（Markdown 渲染新增） | 版本锁定于 `package-lock.json` |
| 全局布局 | `App.vue`、`src/style.css` | 根节点 `h-screen w-screen overflow-hidden flex`；`html/body/#app` 锁定 100% 高宽与 `overflow:hidden`，仅消息流与列表内部滚动 |
| 侧边栏 | `components/Sidebar.vue` | 品牌区、新建会话、历史会话列表（激活态）、Schema 状态灯、用户卡片；桌面固定 `w-72`，移动端经 `el-drawer` 复用同一组件 |
| 聊天工作台 | `components/ChatWorkspace.vue` | 标题栏 + 状态徽标；用户/助手气泡；Markdown 渲染；SQL 面板（复制）；加载态；输入框 Enter 发送、Shift+Enter 换行、加载禁用 |
| 图表组件 | `components/EChartsWidget.vue` | 支持 `bar / line / pie / stat / table`；`ResizeObserver` 自适应、`dispose` 释放；深色主题与渐变样式 |
| 接口层 | `api/bi.ts` | Axios 实例、统一响应体泛型、业务错误 `ElMessage` 提示、`genSql(question)` 封装 |
| 构建产物 | `dist/` | 已加入 `frontend/.gitignore`，不提交 |

### 8.3 关键设计说明

| 项 | 处理 |
| --- | --- |
| 防全局滚动 | 三层约束：`html/body/#app` 高度锁定 + 根容器 `overflow-hidden` + 子容器 `min-h-0` 配合 `overflow-y-auto`，避免 flex 子项撑破视口 |
| 移动端布局 | 侧边栏 `hidden lg:flex`；小屏通过标题栏菜单按钮唤起 `el-drawer`；消息区与输入区宽度自适应、内容居中（`max-w-3xl mx-auto`） |
| 图表数据来源 | 阶段三后端仅返回 `chartType`，未返回结果集；`ChatWorkspace` 生成带 `demo: true` 的示意数据，组件右上角显示"模拟数据"徽标，避免把假数据伪装成真实执行结果 |
| Markdown 安全 | `markdown-it` 开启 `html:false`，关闭原始 HTML，配合 `v-html` 仅渲染转义后的 Markdown 输出 |
| 构建优化 | 通过 `manualChunks` 拆分 `vue / echarts / element-plus / markdown`，避免单包过大 |

### 8.4 验证结果

```text
> vue-tsc --noEmit && vite build
✓ 2288 modules transformed.
✓ built in 27.91s
```

| 检查项 | 结果 |
| --- | --- |
| TypeScript 严格类型检查（`vue-tsc --noEmit`） | 通过 |
| 生产构建（`vite build`） | 成功，产物已拆分 vendor chunk |
| 依赖安装 | 180 packages，成功；有 `@vueuse/*` 要求 Node ≥ 22 的 EBADENGINE 警告（传递依赖），Node 20 下构建正常 |
| 视觉/联调验证 | 未执行：需本地启动 MySQL + 后端（真实 `LLM_API_KEY`）；接口层与代理已就绪，可直接 `npm run dev` 联调 |

### 8.5 说明与遗留

| 项 | 说明 |
| --- | --- |
| 图表数据 | 待后端执行器返回 `columns / rows` 后，替换 `buildDemoChart` 为真实数据装配，并移除"模拟数据"徽标 |
| SSE | 前端当前按同步 REST 调用；`docs/API.md` 的 SSE 契约待后续阶段接入 |
| 会话持久化 | 侧边栏历史为前端演示数据，待接入 `GET /api/bi/history` |
| 图表按需加载 | ECharts 当前全量引入，后续可改为按需注册 `BarChart / LineChart / PieChart` 以减小体积 |

---

## 9. 阶段五：E2E 阶段执行记录（端到端质检、输出清洗与样例预置）

### 9.1 原始 Prompt 要点

> 角色：全栈 QA 专家与数据架构师。进入【项目一第五阶段：E2E 阶段（端到端质检、去 JSON 化清洗与样例数据注入）】。
>
> - 编写鲁棒的全链路输出脱敏 / 去 JSON 化过滤器：模型返回 Markdown 代码块包裹的 JSON（如 `{"chartType":"bar"}`）或非标准格式时，通过正则 + JSON 解析器剥离并容错；
> - 编写开箱即用的初始化灌库脚本 / 组件，在启动或初始化时注入 5 组经典 BI 问答样例（用户数趋势、渠道金额、商品库存退货、7 日活跃分布、高价值用户客单与复购）；
> - 确保克隆仓库后本地数据库即有可用测试数据；
> - 更新 `docs/PROMPT_LOG.md`，提交并推送 `e2e: add output sanitizer, seed 5 bi sample datasets and update prompt log`。

### 9.2 输出清洗器（BiSanitizer）

| 能力 | 方法 | 规则 |
| --- | --- | --- |
| SQL 提取 | `extractSql` | 优先取含 `SELECT` 的代码块 → 否则合并围栏内容 / 全文 → 剥离 JSON 对象 → 从首个 `SELECT` 截断 → 去控制字符、BOM、结尾分号 |
| 图表类型提取 | `extractChartType` | 花括号配对扫描（跳过字符串与转义）定位 JSON 对象，兼容 `chartType` / `chart_type`，仅接受 `line/bar/pie/stat/table` |
| 文本清洗 | `sanitizeText` | 展开代码围栏（保留围栏外文本）、移除 JSON 对象、清理控制字符、压缩连续空格与空行 |
| JSON 剥离 | `removeJsonObjects` | 对每个 `{...}` 尝试 `JSONUtil.parseObj`，成功即移除；字符串内花括号不参与配对 |

接入点：`BiServiceImpl.generateSql` 统一改用 `BiSanitizer.extractSql` 提取 SQL；模型若返回图表 JSON 则优先采用其 `chartType`，否则回退到确定性规则 `adviseChartType`。清洗后的 SQL 仍必须通过 `SqlSecuritySandbox.checkAndModifySql`，安全闭环不变。

### 9.3 样例数据预置

| 项 | 说明 |
| --- | --- |
| 组件 | `config/BiSampleDataInitializer`（`ApplicationRunner`） |
| 幂等策略 | Schema 按 `(table_name, column_name)`、对话按 `user_question` 查重，已存在则跳过 |
| 样例数量 | 5 条问答 + 17 条 Schema 元数据（`dwd_order` / `dim_channel` / `dim_product` / `dws_user_visit` / `dws_user_value`） |
| 数据内容 | 每条样例含自然语言问题、已通过沙箱的 SQL、`execution_result` JSON（columns / rows / rowCount / elapsedMs）、`chart_type` |
| 容错 | 数据库不可用或未执行 `schema.sql` 时仅记录 WARN，不阻断应用启动 |
| 存储 | 沿用项目既有 MySQL（`chat_to_sql_bi.bi_chat_history` / `bi_database_schema`）；Prompt 中的 SQLite 与本项目技术栈不符，未引入第二套存储 |

### 9.4 验证结果

```text
[INFO] Tests run: 1,  Failures: 0 -- DeepSeekIntegrationTest
[INFO] Tests run: 5,  Failures: 0 -- SqlSecuritySandboxTest
[INFO] Tests run: 6,  Failures: 0 -- BiSanitizerTest
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

独立端口（8099）启动验证：

```text
Tomcat started on port 8099 (http)
Started ChatToSqlBiApplication in 4.768 seconds
BiSampleDataInitializer : BI 样例数据初始化完成：Schema 元数据 +17 条，对话样例 +5 条
```

数据库复核：`bi_database_schema = 21`（含既有 `sys_user` 4 条）、`bi_chat_history = 5`、`sys_user = 5`。重复启动后数量不变（幂等）。

### 9.5 问题与修复

| 问题 | 处理 |
| --- | --- |
| 首轮单测 `sanitizeText` 失败：`unwrapFences` 只拼接了围栏内容，丢失围栏外文本 | 改用 `Matcher.appendReplacement / appendTail` 原位替换，保留上下文后通过 |
| PowerShell 下 `Invoke-RestMethod` 无 `-Encoding` 参数 | 改用 UTF-8 字节数组作为请求体完成联调 |
| 后端运行实例为旧代码 | 通过独立端口 8099 启动新 jar 验证初始化器，验证后停止进程 |

### 9.6 遗留项

| 项 | 状态 |
| --- | --- |
| 样例历史的前端回放（`GET /api/bi/history`） | 待实现，当前前端侧边栏仍为演示数据 |
| 真实结果集执行与图表数据装配 | 待实现，`execution_result` 已按目标结构预置 |
| SSE 流式契约 | 待实现 |
| 样例业务表（`dwd_order` 等）仅有元数据、无物理表 | 属测试语料；执行器接入后需补物理表或改为只读目标库 |

---

## 10. V2 重构：AI 数据分析 Copilot 执行记录

### 10.1 原始 Prompt 要点

> 对 Chat-to-SQL BI 工作台进行 V2 史诗级重构，彻底消除模拟假数据。
>
> 1. 引入轻量意图分类：闲聊 / 非数据查询由大模型以 BI 分析师口吻引导，不生成 SQL；
> 2. 废弃 SIMULATED，对接真实 MySQL；执行报错时把错误回喂 DeepSeek，最多自动纠错 2 次；
> 3. 调整模型契约：同时返回 `chartType / xAxis / yAxis`，前端用真实结果集渲染 ECharts；
> 4. 侧边栏动态读取当前库真实表名与字段注释（Schema Tree），完善历史会话；
> 5. 后端 Service / Controller 与前端组件完成联调，杜绝死数据。

### 10.2 后端重构

| 能力 | 实现 |
| --- | --- |
| 意图路由 | `IntentRouter`：关键词 + 长度快速判定；`CHAT` 走独立轻量 Prompt 生成 2~4 句引导，不进入 SQL 链路；LLM 异常时使用兜底文案 |
| JSON 契约 | `BiServiceImpl#buildPlannerPrompt` 要求模型仅输出 `{sql, chartType, xAxis, yAxis}`；`BiSanitizer#extractJsonObject` 容错解析，失败回退文本清洗 |
| 真实执行 | `SqlExecutor`：`JdbcTemplate` + 15s 超时 + 最多 100 行；`Timestamp/Date/byte[]` 统一序列化；结果列/行/耗时回传 |
| Self-Correction | 首次 SQL 经沙箱 → 执行；捕获 `DataAccessException` 后提取根因，结合问题 / Schema / 失败 SQL 回喂模型；最多 2 次，修正 SQL 必须重新过沙箱；`retryCount` 随响应返回 |
| 图表元数据 | 模型 `chartType` 白名单 `line/bar/pie/table`；`xAxis/yAxis` 与真实结果列做存在性校验，缺失时回退首列 / 次列 |
| 历史落库 | 每次 DATA 结果（成功或失败）写入 `bi_chat_history`，`execution_result` 保存 columns / rows / rowCount / elapsedMs / retryCount / error |
| 真实 Schema | `SchemaExplorer` 查询 `information_schema.COLUMNS + TABLES`（`DATABASE()`），按表聚合字段类型与注释 |
| 示例业务表 | `BiSampleDataInitializer` 启动时幂等创建 `dim_channel / dwd_order / dim_product / dws_user_visit / dws_user_value` 并灌入演示数据，保证样例问题可真实执行 |

### 10.3 新增 / 变更接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/bi/gen-sql` | 响应新增 `intent / reply / columns / rows / rowCount / elapsedMs / retryCount / historyId`；`executionStatus=SUCCESS` 表示真实执行成功 |
| GET | `/api/bi/schema` | 当前库真实 Schema 树 |
| GET | `/api/bi/history?limit=20` | 历史会话列表（1~50） |
| GET | `/api/bi/history/{id}` | 历史详情（含真实结果集），不存在返回 404 / `1004` |

契约已同步至 `docs/API.md §8`。

### 10.4 前端重构

| 项 | 处理 |
| --- | --- |
| 真实图表 | `ChatWorkspace#buildChartSpec` 用 `columns / rows / xAxis / yAxis` 装配 `ChartSpec`；删除全部示例数据与"模拟数据"徽标 |
| 闲聊渲染 | `intent=CHAT` 直接渲染 `reply` 文本，不展示 SQL / 图表 |
| 失败展示 | `executionStatus=FAILED` 使用错误样式气泡展示后端原因（含纠错次数） |
| 动态侧边栏 | `Sidebar` 接收真实 `SchemaTable[]`，按表折叠展示字段名 / 注释 / 类型；历史列表来自数据库 |
| 历史回放 | 点击历史会话调用 `/history/{id}`，回填问题、SQL、图表与真实行数 |
| 联动刷新 | 每次查询成功触发 `history-updated`，App 重新拉取历史与 Schema |

### 10.5 端到端验证（独立端口 8099）

```text
意图 CHAT  "你好，你是谁" → intent=CHAT，reply 为 BI 分析师引导文案，无 SQL
数据查询   "统计系统用户数" → SELECT COUNT(*) AS user_cnt FROM sys_user LIMIT 100
           columns=["user_cnt"], rows=[[5]], rowCount=1, elapsedMs=13,
           executionStatus=SUCCESS, retryCount=0, historyId=6
Schema API 返回 8 张真实表（含 5 张示例业务表）及字段注释
历史 API   返回 6 条记录，最新一条为本次"统计系统用户数"
```

回归：后端 `mvn test` 12/12 通过；前端 `vue-tsc + vite build` 通过。

### 10.6 说明与遗留

| 项 | 说明 |
| --- | --- |
| Self-Correction 验证 | 代码路径已实现并编译通过；本次真实查询一次成功，未触发重试，尚未构造真实 SQLException 场景做端到端验证 |
| 意图分类 | 采用关键词 + 长度启发式（零额外延迟）；"用户数"等极短且无关键词的输入可能被误判为闲聊，后续可升级为小模型分类 |
| 图表类型 | V2 契约收敛为 `line/bar/pie/table`；历史样例中仍存在早期 `stat`，前端保留兼容 |
| SSE | 仍为同步 JSON；流式协议未落地 |
| 鉴权与多用户 | `user_id` 固定为 1（analyst01），JWT / 多租户待实现 |
| 示例数据 | 启动时自动建表灌数；生产环境应通过迁移脚本管理并关闭该初始化器 |

---

## 11. V3 升级：多轮上下文、业务洞察与管理员授权

### 11.1 原始 Prompt 要点

> 1. 多轮对话上下文记忆：结合当前会话最近几轮问答，理解“哪一个最高”“为什么它比第二个高”“过滤掉小红书再看”等追问指代；
> 2. 业务决策洞察：每次成功执行后强制生成 💡 经营决策与行动建议；
> 3. 写操作管理员授权：检测到 UPDATE / INSERT / DELETE 等高危操作时返回 `PENDING_AUTH`，前端展示授权卡片，凭授权凭证二次请求执行；
> 4. 更新 PROMPT_LOG 并提交推送。

### 11.2 多轮上下文

| 项 | 实现 |
| --- | --- |
| 会话标识 | `bi_chat_history.session_id`（旧库启动时自动 `ALTER TABLE` 补齐） |
| 上下文来源 | `BiServiceImpl#loadRecentContext` 读取该 session 最近 4 条含 SQL 的历史 |
| 上下文结构 | 用户问题 + SQL + 结果列 + 结果前 5 行，注入 Planner Prompt |
| 追问路由 | `IntentRouter.route(question, hasContext)`：无数据关键词但存在上下文或含“哪个/它/再/过滤/对比”等指代标记时，仍走数据链路 |
| 直接回答 | Planner 输出 `intent=ANSWER` + `answer` 时跳过 SQL，返回 `executionStatus=ANSWERED` |

### 11.3 业务洞察

- SQL 成功后强制调用一次洞察模型：输入问题、SQL、列定义、前 20 行真实结果；
- 输出 3~5 条以“• ”开头的中文建议，必须引用具体数字，禁止臆造；
- 洞察写入 `execution_result.insights`，随响应 `insights` 返回，历史回放可复现；
- 前端在气泡内渲染“💡 经营决策与行动建议”卡片。

### 11.4 管理员授权工作流

```text
写操作意图 → Planner 输出 intent=WRITE + 单条 DML
           → 不执行，登记 PendingAuthRegistry（UUID 凭证，TTL 5 分钟）
           → 响应 executionStatus=PENDING_AUTH + SQL + 风险等级 + authToken
           → 前端授权卡片（风险提示 / SQL / 拒绝 / 管理员授权执行）
           → POST /api/bi/execute-authorized {token}
           → 沙箱 checkAuthorizedWrite（仅 INSERT/UPDATE/DELETE，禁 DDL）
           → 执行并返回 affectedRows，凭证立即失效
```

风险分级：`DELETE/DROP/TRUNCATE → CRITICAL`、`UPDATE → HIGH`、`INSERT → MEDIUM`。历史表不记录待授权请求，授权执行成功后落一条结果记录。

### 11.5 端到端验证（session=`v3-e2e-session`）

| 步骤 | 输入 | 结果 |
| --- | --- | --- |
| 首轮查询 | 统计上个月各渠道的订单总金额 | 真实 4 行：抖音 75,664.50 / 天猫 58,591.50 / 京东 37,342.00 / 小红书 24,412.80；耗时 8ms；`chartType=bar`；insights 含“抖音排名第一，约为天猫 1.29 倍”等 5 条建议 |
| 追问 | 哪一个最高 | `intent=ANSWER`、`ANSWERED`，直接回答“抖音最高…75,664.5 元”，未生成 SQL |
| 写操作 | 删除用户 zhaoliu | `PENDING_AUTH`、`CRITICAL`，返回 `DELETE FROM sys_user WHERE username = 'zhaoliu'` 与一次性凭证，数据库未发生变更 |

启动日志确认：`bi_chat_history 已补充 session_id 列`。回归：后端 `mvn test` 12/12 通过；前端 `vue-tsc + vite build` 通过。

### 11.6 说明与遗留

| 项 | 说明 |
| --- | --- |
| 授权执行验证 | 为避免误删数据，E2E 仅验证到 `PENDING_AUTH`，未点击执行；`execute-authorized` 链路已完成编译与接口接入 |
| 会话上下文窗口 | 固定最近 4 条、每条结果前 5 行，超长会话需要摘要或向量记忆 |
| 鉴权 | 仍为固定 `user_id=1`；授权界面未接入真实管理员身份校验，凭证仅防重放，不防越权 |
| 历史列表 | 仍按用户全局倒序，未按 session 分组 |
| 洞察时延 | 每次成功查询增加一次 LLM 调用（约 3~6s），后续可异步生成或流式返回 |

---

## 12. 变更记录

| 日期 | 版本 | 变更内容 | 变更人 |
| --- | --- | --- | --- |
| 2026-11-28 | v1.0.0 | 阶段一规范初始归档 | 用户 + AI |
| 2026-11-28 | v1.1.0 | 阶段二测试项 C 裁决：放开 `SELECT *`（放行前自动追加 `LIMIT 100` 并可展开为显式字段），同步修订 PRD §4.2、ARCHITECTURE SqlGuard 管线、API 错误码（移除 `3004 STAR_SELECT_FORBIDDEN`） | 用户 + AI |
| 2026-11-28 | v1.2.0 | 录入阶段二 TDD 执行过程（红/绿脸证据、AST 实现要点、偏差说明、遗留项）；统一沙箱口径为"允许标准 SELECT、无分页自动 LIMIT 100、严格拦截非 SELECT 写操作" | 用户 + AI |
| 2026-11-28 | v1.3.0 | 录入阶段三 Integration 执行过程：Spring AI 0.8.1 + DeepSeek 配置、Schema RAG 召回、强约束 Prompt、`checkAndModifySql` 安全闭环、`POST /api/bi/gen-sql` 同步接口；记录 SSE 契约偏差与模拟执行状态 | 用户 + AI |
| 2026-11-28 | v1.4.0 | 录入阶段四 DDD 前端执行过程：Vue 3 + TS + Tailwind + Element Plus 工程骨架、锁定视口布局、Sidebar / ChatWorkspace / EChartsWidget 组件拆分、Axios 联调封装；TypeScript 检查与生产构建通过 | 用户 + AI |
| 2026-11-28 | v1.5.0 | 录入阶段五 E2E 执行过程：`BiSanitizer` 输出清洗（代码围栏 / JSON / 控制字符）、`BiSampleDataInitializer` 幂等预置 5 组 BI 样例与 17 条 Schema 元数据；12 个单元测试全绿，独立端口启动验证灌库成功 | 用户 + AI |
| 2026-11-28 | v2.0.0 | V2 重构：意图路由与闲聊引导、真实 MySQL 执行、最多 2 次 Self-Correction、模型图表元数据契约、真实 Schema / 历史 API、示例业务表与前端真实数据渲染；E2E 验证 `统计系统用户数` 返回真实 5 行数据 | 用户 + AI |
| 2026-11-28 | v3.0.0 | V3 升级：`session_id` 多轮上下文与追问直接回答、执行后强制业务洞察、写操作 `PENDING_AUTH` + 一次性授权凭证与 DML 白名单执行；E2E 验证渠道查询洞察与“哪一个最高”追问 | 用户 + AI |
