package com.example.chattsql.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.example.chattsql.dto.GenSqlResponse;
import com.example.chattsql.entity.BiDatabaseSchema;
import com.example.chattsql.exception.SchemaMetadataEmptyException;
import com.example.chattsql.mapper.BiDatabaseSchemaMapper;
import com.example.chattsql.sandbox.SqlSecuritySandbox;
import com.example.chattsql.service.BiService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.ChatClient;
import org.springframework.ai.chat.ChatResponse;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * BI 核心服务实现：Schema 召回 → Prompt 组装 → 大模型生成 → AST 安全校验 → 结果装配。
 *
 * <p>阶段三采用关键词 + 中文二元组匹配的轻量 RAG（语料来自 bi_database_schema），
 * 不引入外部向量库；后续可平滑替换为混合向量检索，接口保持不变。</p>
 */
@Service
public class BiServiceImpl implements BiService {

    private static final Logger log = LoggerFactory.getLogger(BiServiceImpl.class);

    /** 单次召回最多携带的表数量，控制 Prompt 体积。 */
    private static final int MAX_TABLES = 5;
    /** 单表最多携带的字段数量。 */
    private static final int MAX_COLUMNS_PER_TABLE = 40;

    private final BiDatabaseSchemaMapper schemaMapper;
    private final SqlSecuritySandbox sandbox;
    private final ChatClient chatClient;

    public BiServiceImpl(BiDatabaseSchemaMapper schemaMapper, SqlSecuritySandbox sandbox, ChatClient chatClient) {
        this.schemaMapper = schemaMapper;
        this.sandbox = sandbox;
        this.chatClient = chatClient;
    }

    @Override
    public GenSqlResponse generateSql(String question) {
        SchemaContext schemaContext = retrieveSchema(question);
        log.info("Schema RAG 命中表：{}，degraded={}", schemaContext.tables(), schemaContext.degraded());

        ChatResponse response = chatClient.call(new Prompt(List.of(
                new SystemMessage(buildSystemPrompt(schemaContext.schemaText())),
                new UserMessage("用户问题：" + question))));
        String rawAnswer = response.getResult() == null || response.getResult().getOutput() == null
                ? null
                : response.getResult().getOutput().getContent();
        if (StrUtil.isBlank(rawAnswer)) {
            throw new IllegalStateException("大模型未返回任何内容");
        }

        String generatedSql = extractSql(rawAnswer);
        // 安全闭环：任何模型输出都必须经过 AST 沙箱，不安全直接抛 SecurityException
        String safeSql = sandbox.checkAndModifySql(generatedSql);
        String chartType = adviseChartType(safeSql);
        log.info("SQL 安全校验通过，最终 SQL：{}", safeSql);

        return new GenSqlResponse(
                question,
                generatedSql,
                safeSql,
                chartType,
                "SIMULATED",
                "已通过 AST 安全校验并完成 LIMIT 兜底；阶段三为模拟执行，未连接业务数据源",
                schemaContext.tables(),
                schemaContext.degraded());
    }

    /**
     * Schema 召回：先读取元数据语料，再按问题相关性给表打分并裁剪字段。
     */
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
                .map(entry -> new TableCandidate(
                        entry.getKey(),
                        entry.getValue(),
                        scoreTable(question, entry.getKey(), entry.getValue())))
                .sorted(Comparator.comparingInt(TableCandidate::score).reversed())
                .toList();

        List<TableCandidate> selected = candidates.stream()
                .filter(candidate -> candidate.score() > 0)
                .limit(MAX_TABLES)
                .toList();
        boolean degraded = selected.isEmpty();
        if (degraded) {
            // 降级：召回为空时携带全量摘要（受 MAX_TABLES 限制），并显式标记
            selected = candidates.stream().limit(MAX_TABLES).toList();
        }

        return new SchemaContext(
                buildSchemaText(selected),
                selected.stream().map(TableCandidate::tableName).toList(),
                degraded);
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

    /**
     * 表相关性打分：表名命中 > 字段名命中 > 中文注释二元组命中。
     */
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

    /**
     * 提取问题中的中文二元组，用于匹配字段中文注释（如"总用户数" → "用户"）。
     */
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

    /**
     * 强约束 System Prompt：把安全规则前置到生成阶段，减少无效生成。
     */
    private String buildSystemPrompt(String schemaText) {
        return """
                你是企业级 MySQL 数据分析师，负责把自然语言问题翻译为可执行 SQL。

                必须严格遵守以下规则：
                1. 只输出一条 SELECT 查询语句；严禁 INSERT / UPDATE / DELETE / DROP / TRUNCATE / ALTER / CREATE / REPLACE / GRANT 等写操作。
                2. 禁止使用分号拼接多语句，禁止 SELECT ... INTO OUTFILE，禁止 FOR UPDATE。
                3. 只能使用【可用 Schema】中列出的表与字段，不得臆造表名或字段名；中文字段含义以括号内注释为准。
                4. 查询必须包含 LIMIT 100，最多返回 100 行。
                5. 只输出 SQL 本身，不要输出 Markdown 代码块、解释、注释或任何前后缀文字。

                【可用 Schema】
                %s
                """.formatted(schemaText);
    }

    /**
     * 清洗模型输出：去除代码块围栏、前置说明与结尾分号。
     */
    private String extractSql(String rawAnswer) {
        String sql = rawAnswer.trim()
                .replaceAll("(?is)^```[a-z]*\\s*", "")
                .replaceAll("(?is)```$", "")
                .trim();
        int selectIndex = sql.toLowerCase(Locale.ROOT).indexOf("select");
        if (selectIndex > 0) {
            sql = sql.substring(selectIndex);
        }
        while (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).trim();
        }
        return sql;
    }

    /**
     * 基于结果形态的确定性图表建议（模型不参与最终决策）。
     */
    private String adviseChartType(String sql) {
        String lower = sql.toLowerCase(Locale.ROOT);
        if (lower.contains("group by")) {
            if (lower.matches("(?s).*\\b(create_time|stat_date|dt|date|day|month|year)\\b.*")) {
                return "line";
            }
            return "bar";
        }
        if (lower.matches("(?s).*\\b(count|sum|avg|max|min)\\s*\\(.*")) {
            return "stat";
        }
        return "table";
    }

    private record SchemaContext(String schemaText, List<String> tables, boolean degraded) {
    }

    private record TableCandidate(String tableName, List<BiDatabaseSchema> columns, int score) {
    }
}
