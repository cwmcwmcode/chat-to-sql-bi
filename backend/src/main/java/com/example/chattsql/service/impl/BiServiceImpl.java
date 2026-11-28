package com.example.chattsql.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.chattsql.dto.AuthorizedExecutionResponse;
import com.example.chattsql.dto.GenSqlResponse;
import com.example.chattsql.dto.HistoryItem;
import com.example.chattsql.dto.IntentDecision;
import com.example.chattsql.dto.SchemaTable;
import com.example.chattsql.dto.SqlExecutionResult;
import com.example.chattsql.entity.BiChatHistory;
import com.example.chattsql.entity.BiDatabaseSchema;
import com.example.chattsql.exception.SchemaMetadataEmptyException;
import com.example.chattsql.mapper.BiChatHistoryMapper;
import com.example.chattsql.mapper.BiDatabaseSchemaMapper;
import com.example.chattsql.sandbox.SqlSecuritySandbox;
import com.example.chattsql.service.BiService;
import com.example.chattsql.service.IntentRouter;
import com.example.chattsql.service.PendingAuthRegistry;
import com.example.chattsql.service.SchemaExplorer;
import com.example.chattsql.service.SqlExecutor;
import com.example.chattsql.utils.BiSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.ChatClient;
import org.springframework.ai.chat.ChatResponse;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * BI 核心服务实现：
 * 意图路由 → Schema 召回 → 大模型生成 SQL + 图表元数据 → AST 安全沙箱 →
 * 真实 MySQL 执行 → 失败自动纠错（最多 2 次）→ 历史落库。
 */
@Service
public class BiServiceImpl implements BiService {

    private static final Logger log = LoggerFactory.getLogger(BiServiceImpl.class);

    private static final int MAX_TABLES = 5;
    private static final int MAX_COLUMNS_PER_TABLE = 40;
    private static final int MAX_RETRIES = 2;
    private static final long DEMO_USER_ID = 1L;
    private static final Set<String> CHART_TYPES = Set.of("line", "bar", "pie", "table");
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final BiDatabaseSchemaMapper schemaMapper;
    private final BiChatHistoryMapper historyMapper;
    private final SqlSecuritySandbox sandbox;
    private final ChatClient chatClient;
    private final IntentRouter intentRouter;
    private final SqlExecutor sqlExecutor;
    private final SchemaExplorer schemaExplorer;
    private final PendingAuthRegistry pendingAuthRegistry;

    public BiServiceImpl(BiDatabaseSchemaMapper schemaMapper,
                         BiChatHistoryMapper historyMapper,
                         SqlSecuritySandbox sandbox,
                         ChatClient chatClient,
                         IntentRouter intentRouter,
                         SqlExecutor sqlExecutor,
                         SchemaExplorer schemaExplorer,
                         PendingAuthRegistry pendingAuthRegistry) {
        this.schemaMapper = schemaMapper;
        this.historyMapper = historyMapper;
        this.sandbox = sandbox;
        this.chatClient = chatClient;
        this.intentRouter = intentRouter;
        this.sqlExecutor = sqlExecutor;
        this.schemaExplorer = schemaExplorer;
        this.pendingAuthRegistry = pendingAuthRegistry;
    }

    @Override
    public GenSqlResponse generateSql(String question, String sessionId) {
        String session = StrUtil.blankToDefault(sessionId, "default-session");
        List<BiChatHistory> recent = loadRecentContext(session);
        String conversationContext = buildConversationContext(recent);

        IntentDecision intent = intentRouter.route(question, !recent.isEmpty());
        if (!intent.dataQuery()) {
            return GenSqlResponse.chat(question, intent.reply(), session);
        }

        SchemaContext schema = retrieveSchema(question);
        log.info("Schema RAG 命中表：{}，degraded={}", schema.tables(), schema.degraded());

        AiPlan plan = generatePlan(question, schema.schemaText(), conversationContext);
        if ("ANSWER".equalsIgnoreCase(plan.intent())) {
            return new GenSqlResponse("ANSWER", question, plan.answer(), null, null, null, null, null,
                    List.of(), List.of(), 0, 0L, "ANSWERED", "基于最近会话结果直接回答",
                    schema.tables(), schema.degraded(), 0, null, session, null, null, null, null);
        }
        if ("WRITE".equalsIgnoreCase(plan.intent()) || isWriteSql(plan.sql())) {
            String riskLevel = assessRisk(plan.sql());
            String riskMessage = StrUtil.blankToDefault(plan.riskMessage(), defaultRiskMessage(riskLevel));
            PendingAuthRegistry.PendingWrite pending = pendingAuthRegistry.create(
                    question, plan.sql(), session, riskLevel, riskMessage);
            return new GenSqlResponse("WRITE", question, null, plan.sql(), null, null, null, null,
                    List.of(), List.of(), 0, 0L, "PENDING_AUTH",
                    "检测到写操作，已拦截并等待管理员授权：" + riskMessage,
                    schema.tables(), schema.degraded(), 0, null, session, null,
                    riskLevel, riskMessage, pending.token());
        }
        if (StrUtil.isBlank(plan.sql())) {
            throw new IllegalStateException("大模型未生成有效 SQL");
        }
        String generatedSql = plan.sql().trim();

        String safeSql = null;
        SqlExecutionResult execution = null;
        String lastError = null;
        int retries = 0;

        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            if (attempt > 0) {
                generatedSql = correctSql(question, schema.schemaText(), generatedSql, lastError);
                log.info("Self-Correction 第 {} 次，修正 SQL：{}", attempt, generatedSql);
            }
            safeSql = sandbox.checkAndModifySql(generatedSql);
            try {
                execution = sqlExecutor.execute(safeSql);
                break;
            } catch (DataAccessException e) {
                lastError = rootMessage(e);
                log.warn("SQL 执行失败（尝试 {}/{}）：{}", attempt + 1, MAX_RETRIES + 1, lastError);
                if (attempt < MAX_RETRIES) {
                    retries++;
                }
            }
        }

        String chartType = normalizeChartType(plan.chartType());
        if (chartType == null) {
            chartType = adviseChartType(safeSql);
        }

        if (execution == null) {
            Long historyId = saveHistory(question, session, safeSql, chartType, List.of(), List.of(),
                    0, 0L, null, lastError, retries);
            return new GenSqlResponse("DATA", question, null, generatedSql, safeSql, chartType,
                    null, null, List.of(), List.of(), 0, 0L, "FAILED",
                    "SQL 执行失败（已自动纠错 " + retries + " 次）：" + lastError,
                    schema.tables(), schema.degraded(), retries, historyId, session,
                    null, null, null, null);
        }

        String xAxis = resolveAxis(plan.xAxis(), execution.columns(), 0);
        String yAxis = resolveYAxis(plan.yAxis(), execution.columns());
        String insights = generateInsights(question, safeSql, execution.columns(), execution.rows());
        String message = "执行成功：返回 " + execution.rowCount() + " 行，耗时 "
                + execution.elapsedMs() + " ms"
                + (retries > 0 ? "，经 " + retries + " 次自动纠错" : "");
        Long historyId = saveHistory(question, session, safeSql, chartType, execution.columns(), execution.rows(),
                execution.rowCount(), execution.elapsedMs(), insights, null, retries);

        return new GenSqlResponse("DATA", question, null, generatedSql, safeSql, chartType,
                xAxis, yAxis, execution.columns(), execution.rows(), execution.rowCount(),
                execution.elapsedMs(), "SUCCESS", message, schema.tables(), schema.degraded(),
                retries, historyId, session, insights, null, null, null);
    }

    @Override
    public AuthorizedExecutionResponse executeAuthorized(String token) {
        PendingAuthRegistry.PendingWrite pending = pendingAuthRegistry.consume(token);
        String safeSql = sandbox.checkAuthorizedWrite(pending.sql());
        int affectedRows = sqlExecutor.executeUpdate(safeSql);
        saveHistory(pending.question(), pending.sessionId(), safeSql, null,
                List.of("affectedRows"), List.of(List.of(affectedRows)), 1, 0L,
                null, null, 0);
        log.info("管理员授权执行完成，影响 {} 行，SQL：{}", affectedRows, safeSql);
        return new AuthorizedExecutionResponse(true,
                "已授权执行，影响 " + affectedRows + " 行", affectedRows);
    }

    @Override
    public List<SchemaTable> getSchemaTree() {
        return schemaExplorer.explore();
    }

    @Override
    public List<HistoryItem> getHistory(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        List<BiChatHistory> rows = historyMapper.selectList(Wrappers.<BiChatHistory>lambdaQuery()
                .orderByDesc(BiChatHistory::getId)
                .last("LIMIT " + safeLimit));
        return rows.stream()
                .map(row -> new HistoryItem(row.getId(), row.getUserQuestion(), row.getChartType(),
                        formatTime(row.getCreateTime()), row.getSessionId()))
                .toList();
    }

    @Override
    public HistoryItem.HistoryDetail getHistoryDetail(long id) {
        BiChatHistory row = historyMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("历史记录不存在：" + id);
        }
        List<String> columns = new ArrayList<>();
        List<List<Object>> dataRows = new ArrayList<>();
        Integer rowCount = 0;
        Long elapsedMs = 0L;
        String insights = null;
        if (StrUtil.isNotBlank(row.getExecutionResult())) {
            try {
                JSONObject json = JSONUtil.parseObj(row.getExecutionResult());
                JSONArray columnArray = json.getJSONArray("columns");
                if (columnArray != null) {
                    columns = columnArray.toList(String.class);
                }
                JSONArray rowsArray = json.getJSONArray("rows");
                if (rowsArray != null) {
                    for (int i = 0; i < rowsArray.size(); i++) {
                        dataRows.add(rowsArray.getJSONArray(i).toList(Object.class));
                    }
                }
                rowCount = json.getInt("rowCount", dataRows.size());
                elapsedMs = json.getLong("elapsedMs", 0L);
                insights = json.getStr("insights");
            } catch (Exception e) {
                log.warn("历史结果 JSON 解析失败（id={}）：{}", id, e.getMessage());
            }
        }
        return new HistoryItem.HistoryDetail(row.getId(), row.getUserQuestion(), row.getGeneratedSql(),
                row.getChartType(), columns, dataRows, rowCount, elapsedMs, formatTime(row.getCreateTime()),
                row.getSessionId(), insights);
    }

    private AiPlan generatePlan(String question, String schemaText, String conversationContext) {
        ChatResponse response = chatClient.call(new Prompt(List.of(
                new SystemMessage(buildPlannerPrompt(schemaText, conversationContext)),
                new UserMessage(question))));
        String raw = contentOf(response);
        if (StrUtil.isBlank(raw)) {
            throw new IllegalStateException("大模型未返回任何内容");
        }
        JSONObject json = BiSanitizer.extractJsonObject(raw);
        if (json != null) {
            String sql = json.getStr("sql");
            String answer = json.getStr("answer");
            if (StrUtil.isNotBlank(sql) || StrUtil.isNotBlank(answer)) {
                return new AiPlan(json.getStr("intent"), sql, json.getStr("chartType"),
                        json.getStr("xAxis"), json.getStr("yAxis"), answer, json.getStr("riskMessage"));
            }
        }
        log.warn("模型未按 JSON 契约输出，回退到文本清洗");
        return new AiPlan(null, BiSanitizer.extractSql(raw), BiSanitizer.extractChartType(raw),
                null, null, null, null);
    }

    private String correctSql(String question, String schemaText, String failedSql, String error) {
        String prompt = """
                你是 MySQL 查询修复专家。下面 SQL 已通过静态安全校验，但执行时数据库报错。
                请修正后只输出一条 SELECT 查询，不要输出解释、Markdown 或代码围栏。

                规则：
                1. 只能使用给定 Schema 中的表与字段，不得臆造；
                2. 只允许 SELECT，禁止任何写操作与多语句；
                3. 必须包含 LIMIT 100。

                【可用 Schema】
                %s

                【原始问题】
                %s

                【失败 SQL】
                %s

                【数据库错误】
                %s
                """.formatted(schemaText, question, failedSql, StrUtil.blankToDefault(error, "未知错误"));

        ChatResponse response = chatClient.call(new Prompt(List.of(
                new SystemMessage(prompt),
                new UserMessage("请输出修正后的 SQL"))));
        String corrected = BiSanitizer.extractSql(contentOf(response));
        if (StrUtil.isBlank(corrected)) {
            throw new IllegalStateException("自动纠错未返回有效 SQL");
        }
        return corrected;
    }

    private String buildPlannerPrompt(String schemaText, String conversationContext) {
        return """
                你是企业级 MySQL 数据分析师与 BI 决策顾问。请结合用户问题、可用 Schema 与最近会话上下文，
                输出且仅输出一个 JSON 对象，不要输出 Markdown、解释或前后缀文字。

                JSON 契约：
                {"intent":"READ|ANSWER|WRITE","sql":"SQL 或空字符串","chartType":"line|bar|pie|table","xAxis":"类目轴字段别名","yAxis":"数值轴字段别名","answer":"直接回答或空字符串","riskMessage":"写操作风险说明"}

                规则：
                1. READ：生成单条 SELECT，必须 LIMIT 100，只能使用【可用 Schema】中的表与字段。
                2. ANSWER：当用户在追问、且可直接依据会话上下文或上一次结果回答（如“为什么它最高”“哪一个最高”）时，
                   将 sql 留空，用 answer 输出专业回答，必须引用上下文中的具体数字，不得编造。
                3. WRITE：仅当用户明确要求修改数据（新增/更新/删除）时使用；输出单条 INSERT / UPDATE / DELETE，
                   不需要 LIMIT；用 riskMessage 说明影响范围与风险；严禁 DROP / TRUNCATE / ALTER / GRANT 等 DDL。
                4. 追问必须结合上下文理解指代（它 / 哪个 / 第二个 / 过滤掉某渠道 / 再看）。
                5. 图表：趋势 line；对比排行 bar；占比 pie；明细 table。xAxis / yAxis 必须是 SELECT 别名，多指标逗号分隔。
                6. SQL 使用 MySQL 语法，禁止分号拼接多语句。

                【可用 Schema】
                %s

                【最近会话上下文】
                %s
                """.formatted(schemaText,
                StrUtil.isBlank(conversationContext) ? "（无，当前为首轮提问）" : conversationContext);
    }

    private SchemaContext retrieveSchema(String question) {
        List<BiDatabaseSchema> allRows = schemaMapper.selectList(null);
        if (CollUtil.isEmpty(allRows)) {
            throw new SchemaMetadataEmptyException("bi_database_schema 元数据为空，请先导入目标库表结构元数据");
        }

        Map<String, List<BiDatabaseSchema>> grouped = new LinkedHashMap<>();
        for (BiDatabaseSchema row : allRows) {
            if (StrUtil.isBlank(row.getTableName()) || StrUtil.isBlank(row.getColumnName())) {
                continue;
            }
            grouped.computeIfAbsent(row.getTableName(), key -> new ArrayList<>()).add(row);
        }
        if (grouped.isEmpty()) {
            throw new SchemaMetadataEmptyException("bi_database_schema 未登记有效字段，无法构建 Schema 上下文");
        }

        List<TableCandidate> candidates = grouped.entrySet().stream()
                .map(entry -> new TableCandidate(entry.getKey(), entry.getValue(),
                        scoreTable(question, entry.getKey(), entry.getValue())))
                .sorted(Comparator.comparingInt(TableCandidate::score).reversed())
                .toList();

        List<TableCandidate> selected = candidates.stream()
                .filter(candidate -> candidate.score() > 0)
                .limit(MAX_TABLES)
                .toList();
        boolean degraded = selected.isEmpty();
        if (degraded) {
            selected = candidates.stream().limit(MAX_TABLES).toList();
        }

        return new SchemaContext(buildSchemaText(selected),
                selected.stream().map(TableCandidate::tableName).toList(), degraded);
    }

    private String buildSchemaText(List<TableCandidate> tables) {
        StringBuilder builder = new StringBuilder();
        for (TableCandidate table : tables) {
            builder.append("表 ").append(table.tableName()).append("：\n");
            table.columns().stream()
                    .limit(MAX_COLUMNS_PER_TABLE)
                    .forEach(column -> builder
                            .append("  - ").append(column.getColumnName())
                            .append("（").append(StrUtil.blankToDefault(column.getComment(), "无注释")).append("）\n"));
        }
        return builder.toString();
    }

    private int scoreTable(String question, String tableName, List<BiDatabaseSchema> columns) {
        String normalizedQuestion = question.toLowerCase(Locale.ROOT);
        int score = 0;
        if (normalizedQuestion.contains(tableName.toLowerCase(Locale.ROOT))) {
            score += 10;
        }
        Set<String> grams = chineseBigrams(question);
        for (BiDatabaseSchema column : columns) {
            String columnName = StrUtil.blankToDefault(column.getColumnName(), "").toLowerCase(Locale.ROOT);
            if (!columnName.isEmpty() && normalizedQuestion.contains(columnName)) {
                score += 5;
            }
            String comment = StrUtil.blankToDefault(column.getComment(), "");
            if (comment.isEmpty() || grams.isEmpty()) {
                continue;
            }
            int hits = 0;
            for (String gram : grams) {
                if (comment.contains(gram) && ++hits >= 3) {
                    break;
                }
            }
            score += hits;
        }
        return score;
    }

    private Set<String> chineseBigrams(String text) {
        Set<String> grams = new LinkedHashSet<>();
        StringBuilder run = new StringBuilder();
        for (char ch : text.toCharArray()) {
            if (Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN) {
                run.append(ch);
            } else {
                addBigrams(run, grams);
                run.setLength(0);
            }
        }
        addBigrams(run, grams);
        return grams;
    }

    private void addBigrams(StringBuilder run, Set<String> grams) {
        for (int i = 0; i + 1 < run.length(); i++) {
            grams.add(run.substring(i, i + 2));
        }
    }

    private String normalizeChartType(String raw) {
        if (StrUtil.isBlank(raw)) {
            return null;
        }
        String type = raw.trim().toLowerCase(Locale.ROOT);
        return CHART_TYPES.contains(type) ? type : null;
    }

    private String resolveAxis(String requested, List<String> columns, int fallbackIndex) {
        if (columns.isEmpty()) {
            return null;
        }
        if (StrUtil.isNotBlank(requested)) {
            for (String part : requested.split(",")) {
                String candidate = part.trim();
                if (columns.contains(candidate)) {
                    return candidate;
                }
            }
        }
        return columns.get(Math.min(fallbackIndex, columns.size() - 1));
    }

    private String resolveYAxis(String requested, List<String> columns) {
        if (columns.isEmpty()) {
            return null;
        }
        if (StrUtil.isNotBlank(requested)) {
            List<String> valid = Arrays.stream(requested.split(","))
                    .map(String::trim)
                    .filter(columns::contains)
                    .toList();
            if (!valid.isEmpty()) {
                return String.join(",", valid);
            }
        }
        return columns.size() > 1 ? columns.get(1) : columns.get(0);
    }

    private String adviseChartType(String sql) {
        String lower = sql == null ? "" : sql.toLowerCase(Locale.ROOT);
        if (lower.contains("group by")) {
            if (lower.matches("(?s).*\\b(create_time|stat_date|dt|date|day|month|year)\\b.*")) {
                return "line";
            }
            return "bar";
        }
        return "table";
    }

    private Long saveHistory(String question, String sessionId, String safeSql, String chartType,
                             List<String> columns, List<List<Object>> rows,
                             int rowCount, long elapsedMs, String insights, String error, int retries) {
        try {
            JSONObject result = new JSONObject();
            result.set("columns", columns);
            result.set("rows", rows);
            result.set("rowCount", rowCount);
            result.set("elapsedMs", elapsedMs);
            result.set("retryCount", retries);
            if (insights != null) {
                result.set("insights", insights);
            }
            if (error != null) {
                result.set("error", error);
            }

            BiChatHistory history = new BiChatHistory();
            history.setUserId(DEMO_USER_ID);
            history.setSessionId(sessionId);
            history.setUserQuestion(question);
            history.setGeneratedSql(safeSql);
            history.setExecutionResult(result.toString());
            history.setChartType(chartType);
            history.setCreateTime(LocalDateTime.now());
            historyMapper.insert(history);
            return history.getId();
        } catch (Exception e) {
            log.warn("历史会话落库失败：{}", e.getMessage());
            return null;
        }
    }

    private List<BiChatHistory> loadRecentContext(String sessionId) {
        if (StrUtil.isBlank(sessionId)) {
            return List.of();
        }
        List<BiChatHistory> rows = historyMapper.selectList(Wrappers.<BiChatHistory>lambdaQuery()
                .eq(BiChatHistory::getSessionId, sessionId)
                .isNotNull(BiChatHistory::getGeneratedSql)
                .orderByDesc(BiChatHistory::getId)
                .last("LIMIT 4"));
        List<BiChatHistory> ordered = new ArrayList<>(rows);
        java.util.Collections.reverse(ordered);
        return ordered;
    }

    private String buildConversationContext(List<BiChatHistory> recent) {
        if (recent.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (BiChatHistory row : recent) {
            builder.append("用户：").append(row.getUserQuestion()).append('\n');
            builder.append("SQL：").append(StrUtil.blankToDefault(row.getGeneratedSql(), "（无）")).append('\n');
            if (StrUtil.isNotBlank(row.getExecutionResult())) {
                try {
                    JSONObject json = JSONUtil.parseObj(row.getExecutionResult());
                    JSONArray columns = json.getJSONArray("columns");
                    JSONArray rows = json.getJSONArray("rows");
                    if (columns != null) {
                        builder.append("结果列：").append(columns).append('\n');
                    }
                    if (rows != null && !rows.isEmpty()) {
                        int limit = Math.min(rows.size(), 5);
                        StringBuilder sample = new StringBuilder("[");
                        for (int i = 0; i < limit; i++) {
                            if (i > 0) {
                                sample.append(',');
                            }
                            sample.append(rows.get(i));
                        }
                        sample.append(']');
                        builder.append("结果前").append(limit).append("行：").append(sample).append('\n');
                    }
                } catch (Exception e) {
                    log.warn("会话上下文结果解析失败：{}", e.getMessage());
                }
            }
            builder.append('\n');
        }
        return builder.toString();
    }

    /**
     * 强制业务洞察：基于真实结果生成 3~5 条可落地建议。
     */
    private String generateInsights(String question, String sql, List<String> columns, List<List<Object>> rows) {
        if (columns.isEmpty()) {
            return null;
        }
        try {
            JSONObject data = new JSONObject();
            data.set("question", question);
            data.set("sql", sql);
            data.set("columns", columns);
            data.set("rows", rows.subList(0, Math.min(rows.size(), 20)));
            String prompt = """
                    你是资深 BI 数据分析师与经营顾问。基于下面这次真实查询结果，输出 3~5 条中文经营决策与行动建议。
                    要求：
                    1. 必须引用结果中的具体数字、占比或排名，不得编造任何未提供的数据；
                    2. 每条以“• ”开头，给出可落地的行动建议（预算、渠道、库存、用户运营等）；
                    3. 不要输出 SQL、不要重复表结构、不要使用 Markdown 标题；
                    4. 数据不足以支撑结论时明确说明局限。
                    【查询结果】
                    %s
                    """.formatted(data);
            ChatResponse response = chatClient.call(new Prompt(List.of(
                    new SystemMessage(prompt),
                    new UserMessage("请输出经营决策与行动建议"))));
            String content = contentOf(response);
            return StrUtil.isBlank(content) ? null : content.trim();
        } catch (Exception e) {
            log.warn("业务洞察生成失败：{}", e.getMessage());
            return null;
        }
    }

    private boolean isWriteSql(String sql) {
        if (StrUtil.isBlank(sql)) {
            return false;
        }
        String lower = sql.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("update ") || lower.startsWith("insert ") || lower.startsWith("delete ")
                || lower.startsWith("drop ") || lower.startsWith("truncate ") || lower.startsWith("alter ");
    }

    private String assessRisk(String sql) {
        String lower = StrUtil.blankToDefault(sql, "").trim().toLowerCase(Locale.ROOT);
        if (lower.startsWith("delete") || lower.startsWith("drop") || lower.startsWith("truncate")) {
            return "CRITICAL";
        }
        if (lower.startsWith("update")) {
            return "HIGH";
        }
        if (lower.startsWith("insert")) {
            return "MEDIUM";
        }
        return "LOW";
    }

    private String defaultRiskMessage(String riskLevel) {
        return switch (riskLevel) {
            case "CRITICAL" -> "该操作可能批量删除或销毁数据，且不可恢复，请谨慎确认";
            case "HIGH" -> "该操作将修改现有业务数据，可能影响线上口径与历史统计";
            case "MEDIUM" -> "该操作将向业务表写入新数据，请确认数据来源与唯一性约束";
            default -> "该操作将变更数据库内容，请确认影响范围";
        };
    }

    private String contentOf(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return null;
        }
        return response.getResult().getOutput().getContent();
    }

    private String rootMessage(DataAccessException e) {
        Throwable mostSpecific = e.getMostSpecificCause();
        return mostSpecific != null ? mostSpecific.getMessage() : e.getMessage();
    }

    private String formatTime(LocalDateTime time) {
        return time == null ? "" : time.format(TIME_FORMATTER);
    }

    private record AiPlan(String intent, String sql, String chartType, String xAxis, String yAxis,
                          String answer, String riskMessage) {
    }

    private record SchemaContext(String schemaText, List<String> tables, boolean degraded) {
    }

    private record TableCandidate(String tableName, List<BiDatabaseSchema> columns, int score) {
    }
}
