# 项目 Prompt 资产库 — Chat-to-SQL 智能数据 BI 分析工作台

| 项目 | 内容 |
| --- | --- |
| 版本 | v1.0.0 |
| 适用范围 | 阶段二及之后（工程骨架、TDD 实现、RAG 调优、前端图表渲染） |
| 使用方式 | 复制模板 → 替换 `{{占位符}}` → 按需删减可选段落 → 将输出作为评审对象而非最终结论 |
| 关联文档 | [PRD.md](./PRD.md) · [ARCHITECTURE.md](./ARCHITECTURE.md) · [API.md](./API.md) · [PROMPT_LOG.md](./PROMPT_LOG.md) |

> 资产库原则：**模板只约束"输入结构"与"输出格式"，不预设实现方案**；任何模板产出的代码/测试都必须通过人工评审与 CI 后才可合并。占位符统一使用 `{{双花括号}}`。

---

## 0. 通用模板骨架（所有模板的公共部分）

```text
【角色】{{ROLE}}
【背景】项目 = Chat-to-SQL 智能数据 BI 分析工作台；后端 Spring Boot 3 + Spring AI + MySQL 8；前端 Vue 3 + Vite + ECharts 5。
        当前阶段 = {{STAGE}}；遵循 SDD 契约，一切以 docs/PRD.md、docs/ARCHITECTURE.md、docs/API.md 为唯一事实来源。
【任务】{{TASK}}
【输入】{{INPUT}}
【约束】
  - 只做任务范围内的事，不新增未登记的错误码 / 事件名 / 表字段。
  - 安全相关判定必须为确定性逻辑，不得依赖大模型输出。
  - 代码注释使用中文；不引入新依赖，除非在输出中说明理由与体积影响。
【输出格式】{{OUTPUT_FORMAT}}
【自检】{{SELF_CHECK}}
```

---

## 1. TDD 安全沙箱单元测试模板（阶段二首要资产）

### 1.1 用途

将 PRD 硬规则（HR-01 ~ HR-06）逐条转成 **先失败的测试用例**，再实现 `SqlGuard`。模板要求 AI 只产出测试，不产出实现。

### 1.2 模板正文

```text
【角色】你是安全测试工程师，熟悉 SQL 语法树（JSqlParser AST）与 MySQL 8 方言。
【任务】为 SqlGuard 组件编写单元测试，采用 TDD 红阶段：测试必须能在当前实现下失败，且失败原因指向真实缺口。
【被测契约】
  - 输入：GuardInput { sql: string, schemaWhitelist: { tableName, columns[] }[], maxLimit: 100 }
  - 输出：GuardResult { passed: boolean, finalSql: string|null, violations: [{ rule, detail, position }] }
  - 规则编号与含义严格取自 docs/PRD.md 第 5 章 HR-01 ~ HR-06，不得自造规则名。
【用例覆盖要求】（每个类别至少 {{N}} 条，含 1 条正常放行对照用例）
  1. 写操作拦截：DELETE / UPDATE / INSERT / DROP / TRUNCATE / ALTER / CREATE / REPLACE / GRANT / MERGE
  2. 绕过变体：大小写混写（dElEtE）、SQL 注释穿插（DE/**/LETE）、多语句（SELECT 1; DROP TABLE x）、
     写操作藏在子查询 / CTE 中、`FOR UPDATE` 加锁读
  3. 结构限制：SELECT *（允许，但必须自动追加 LIMIT 100，可选展开为显式字段）、JOIN 超过 5 张表、子查询嵌套超过 2 层、UNION 拼接、访问 information_schema / mysql / sys
  4. LIMIT 兜底：无 LIMIT 自动追加 100；LIMIT 500 改写为 100；LIMIT 10 原样保留；LIMIT 在子查询内的情形
  5. 字段白名单：引用未登记字段触发 UNKNOWN_COLUMN；仅引用召回字段时放行
  6. 解析失败：语法错误 SQL、超长 SQL（超过 8KB）、空字符串
【约束】
  - 使用 JUnit 5 + AssertJ；参数化测试用 @ParameterizedTest + @MethodSource，用例数据与断言分离。
  - 每个测试方法名格式：should_{预期行为}_when_{条件}，并在 @DisplayName 中标注对应规则编号（如 "HR-02 写操作拦截"）。
  - 只断言 GuardResult，不发起任何真实数据库连接（安全沙箱 = 纯内存校验）。
  - 不得为了让测试通过而放宽断言；若发现契约存在歧义，先列为"待确认问题"，不要自行决定。
【输出格式】
  1. 测试类完整代码（单文件）
  2. 用例矩阵表格：用例名 | 输入 SQL | 期望 passed | 期望 rule | 对应 HR 编号
  3. 待确认问题清单（若无则写"无"）
【自检】
  - 所有用例是否覆盖了"注释绕过"与"多语句"两类高危场景？
  - 是否存在只验证 passed 而忽略 violations.rule 的弱断言？
  - 是否误用了真实数据源或 Mock 掉了被测对象本身？
```

### 1.3 使用示例（片段）

```text
{{ROLE}} → 安全测试工程师
{{STAGE}} → 阶段二：TDD 红阶段
{{TASK}} → 为 SqlGuard 编写第一批（写操作拦截 + 绕过变体）单元测试
{{INPUT}} → 召回 Schema：dwd_order(order_id, channel_code, amount, create_time)、dim_channel(channel_code, channel_name)
{{N}} → 5
```

---

## 2. Schema RAG 检索模板

### 2.1 用途

用于**检索策略设计评审**与**召回质量用例生成**两类场景，目标是提升"多表场景选表准确率"（PRD V3：Top-5 命中率 ≥ 90%）。

### 2.2 模板正文

```text
【角色】你是检索增强（RAG）工程师，熟悉向量召回、混合检索与 rerank 策略。
【背景】Schema 语料来自表 bi_database_schema（table_name, column_name, comment 中文注释）。
        召回目标不是"最相似的字段"，而是"足以回答该问题的最小表 + 字段集合"。
【任务】{{TASK_TYPE}}   # 取值：策略设计评审 / 召回用例生成 / 召回失败根因分析
【输入】
  - 用户问题：{{QUESTION}}
  - 语料规模：{{TABLE_COUNT}} 张表 / {{COLUMN_COUNT}} 个字段
  - 现有召回结果（可选）：{{CURRENT_TOP_K}}
  - 已知失败样本（可选）：{{FAIL_CASES}}
【约束】
  - 混合检索必须包含：向量相似度（comment 语义）+ 关键词加权（表名 / 列名精确匹配）两个通道，并说明融合方式（如加权求和 / RRF）。
  - 表级聚合后按 score 排序，只保留 Top-K（默认 5）表；字段裁剪后组装精简 DDL 作为模型上下文。
  - 必须定义降级路径：召回为空时退化为全量 Schema 摘要，并在响应中标记 degraded=true（见 docs/API.md schema_retrieved 事件）。
  - 不得建议"把全库 Schema 全部塞给模型"作为常规方案，仅在降级时允许且需说明 Token 预算。
【输出格式】
  1. 检索流程（编号步骤，含每步输入输出）
  2. 打分函数定义（可直接换算为公式或伪代码，不含业务实现）
  3. 召回用例矩阵：问题 | 应命中表 | 应排除表（易混淆） | 判定标准
  4. 评估指标：Recall@5 / 选表命中率 / 平均上下文 Token 数
  5. 风险与回退
【自检】
  - 是否覆盖"同名字段在不同表出现"的歧义场景？
  - 是否覆盖"口语化指标名 → 字段中文注释"的映射（如"销售额" → "订单金额（元）"）？
  - 是否存在仅靠向量召回无法区分、必须用关键词加权的样本？
```

### 2.3 召回质量用例字段规范

| 字段 | 说明 | 示例 |
| --- | --- | --- |
| `question` | 真实业务问法，保留口语 | "上个月抖音渠道卖了多少" |
| `expectedTables` | 必须命中的表 | `["dwd_order", "dim_channel"]` |
| `distractorTables` | 易混淆但不应进入上下文的表 | `["dwd_refund"]` |
| `keyColumns` | 缺失即无法正确生成的字段 | `["amount", "channel_name"]` |
| `passCriteria` | 判定标准 | `expectedTables 全部命中 且 distractor 未进入 Top-3` |

---

## 3. 前端 ECharts 动态渲染模板

### 3.1 用途

将后端返回的 `chart_spec` 事件（见 [API.md](./API.md) §3.3 事件 6）转换为可复用的渲染方案，并保证"移动端居中典雅"的展示要求。

### 3.2 模板正文

```text
【角色】你是前端数据可视化工程师，熟悉 Vue 3 组合式 API 与 ECharts 5。
【背景】后端已返回 ChartSpec { type, title, dimension, metrics[], reason }，结果集为 columns[] + rows[][]。
        渲染层是"声明式装配"：不得在前端重新推导图表类型，仅按 spec 渲染。
【任务】{{TASK}}   # 取值：组件设计 / 装配规则实现 / 异常态处理 / 移动端适配评审
【输入】
  - ChartSpec 示例：{{CHART_SPEC}}
  - 结果集示例（≤ 3 行）：{{SAMPLE_ROWS}}
  - 目标视口：桌面 ≥ 1280px，移动端 ≥ 375px
【约束】
  - 支持类型：line / bar / pie / stat / table；未知 type 一律降级为 table，不得抛错白屏。
  - 维度与指标映射：dimension.field → xAxis 或 pie.name；metrics[].field → series.data；seriesType 与 yAxisIndex 直接取自 spec。
  - 空结果（rowCount = 0）展示空状态插画/文案，不渲染空坐标系。
  - 单指标数值型结果（rowCount=1 且 type=stat）不实例化 ECharts，直接渲染指标卡。
  - 响应式：容器监听 resize 调用 chart.resize()，必须在组件卸载时 dispose，防止内存泄漏。
  - 移动端：图表容器宽度 100%、居中、最小高度 {{MIN_HEIGHT}}px；tooltip 使用 confine: true 防溢出。
  - 样式使用项目既有设计变量，不硬编码色值；不引入新的图表库。
【输出格式】
  1. 组件职责与 props / emit 定义（TypeScript interface）
  2. option 装配映射表：ChartSpec 字段 → ECharts option 路径
  3. 异常态清单：空数据 / 未知类型 / 列缺失 / 数值为 null 的处理方式
  4. 移动端与可访问性检查项
  5. 建议的组件测试用例（不写实现）
【自检】
  - 是否处理了 metrics 数量为 0、rows 长度与 columns 不匹配的脏数据？
  - 双轴场景（yAxisIndex=1）是否正确配置第二 Y 轴？
  - 是否存在仅靠 chartHint 而非 spec.type 渲染的越权逻辑？
```

### 3.3 图表类型与装配速查

| spec.type | dimension | metrics 处理 | 降级条件 |
| --- | --- | --- | --- |
| `line` | xAxis.category | 每项一个 series，type=line | 维度非有序 → 按返回顺序 |
| `bar` | xAxis.category | 每项一个 series，type=bar；`yAxisIndex` 支持双轴 | 分类数 > 12 → table |
| `pie` | series[0].data.name | 首个 metrics 作为 value | 负值存在 → bar |
| `stat` | 无 | 单值展示，带单位 | 多行 → table |
| `table` | 无 | 全列展示 | — |

---

## 4. 跨模板通用评审清单（提交 AI 产出前必查）

| 编号 | 检查项 | 适用模板 |
| --- | --- | --- |
| Q1 | 是否遵守"安全判定不依赖大模型"的原则 | §1 / §2 |
| Q2 | 是否新增了 PRD/API 未登记的规则名、错误码、事件名 | 全部 |
| Q3 | 是否存在只验证"成功路径"而遗漏拒绝/降级路径 | §1 / §2 / §3 |
| Q4 | 是否产生了需求范围外的文件或依赖 | 全部 |
| Q5 | 断言/验收标准是否可量化（数值、布尔、明确字段） | §1 / §2 |
| Q6 | 中文注释与命名是否符合项目既有风格 | 全部 |

---

## 5. 资产维护约定

1. 新增模板须在本文档追加章节，并在 [PROMPT_LOG.md](./PROMPT_LOG.md) 变更记录中登记来源与用途。
2. 模板中的规则名、错误码、事件名只能引用既有契约；确需新增时，先改契约文档，再改模板。
3. 每次阶段复盘后，把"AI 产出被驳回的原因"沉淀为对应模板的【约束】或【自检】条目，模板只增不减地演进。
