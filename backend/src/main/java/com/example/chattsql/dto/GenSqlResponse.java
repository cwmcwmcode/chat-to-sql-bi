package com.example.chattsql.dto;

import java.util.List;

/**
 * 生成 SQL 结果。
 *
 * @param question         原始问题
 * @param generatedSql     大模型生成的原始 SQL
 * @param safeSql          经 AST 安全沙箱校验并完成 LIMIT 兜底后的 SQL
 * @param chartType        图表类型建议：line / bar / pie / stat / table
 * @param executionStatus  执行状态：SIMULATED（阶段三为模拟执行）
 * @param executionMessage 执行说明
 * @param matchedTables    命中的表（Schema RAG 召回结果）
 * @param schemaDegraded   是否因召回为空而退化为全量表结构
 */
public record GenSqlResponse(
        String question,
        String generatedSql,
        String safeSql,
        String chartType,
        String executionStatus,
        String executionMessage,
        List<String> matchedTables,
        boolean schemaDegraded) {
}
