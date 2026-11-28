# Prompt 归档日志 — 阶段一：SDD 数据建模与契约设计

| 项目 | 内容 |
| --- | --- |
| 归档编号 | `PL-20261128-01` |
| 阶段 | 阶段一：SDD 数据建模与契约设计（规范先行，不写业务代码） |
| 交互时间 | 2026-11-28 |
| 参与方 | 用户（产品/架构决策） · AI（资深企业级架构师角色） |
| 产出物 | `docs/PRD.md`、`docs/ARCHITECTURE.md`、`docs/API.md`、`backend/src/main/resources/schema.sql` |
| 归档目的 | 可追溯：保留原始指令、设计意图与 AI 行为边界，作为后续阶段（工程骨架、TDD 实现）的输入依据 |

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

## 6. 变更记录

| 日期 | 版本 | 变更内容 | 变更人 |
| --- | --- | --- | --- |
| 2026-11-28 | v1.0.0 | 阶段一规范初始归档 | 用户 + AI |
