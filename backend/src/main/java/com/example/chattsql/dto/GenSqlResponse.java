package com.example.chattsql.dto;

import java.util.List;

/**
 * 生成 / 执行结果。
 *
 * @param intent          DATA / CHAT / ANSWER / WRITE
 * @param question        原始问题
 * @param reply           CHAT / ANSWER 意图的文本回复
 * @param generatedSql    大模型生成的原始 SQL
 * @param safeSql         经 AST 沙箱校验并完成 LIMIT 兜底的 SQL
 * @param chartType       图表类型：line / bar / pie / table
 * @param xAxis           类目轴字段
 * @param yAxis           数值轴字段（多个以英文逗号分隔）
 * @param columns         真实结果列
 * @param rows            真实结果行（最多 100）
 * @param rowCount        行数
 * @param elapsedMs       执行耗时
 * @param executionStatus SUCCESS / FAILED / CHAT / ANSWERED / PENDING_AUTH
 * @param executionMessage 执行说明（失败原因 / 纠错次数 / 风险提示）
 * @param matchedTables   Schema RAG 命中的表
 * @param schemaDegraded  是否降级为全量 Schema
 * @param retryCount      Self-Correction 重试次数（0~2）
 * @param historyId       落库后的历史记录 ID
 * @param sessionId       会话 ID
 * @param insights        💡 经营决策与行动建议
 * @param riskLevel       写操作风险等级：LOW / MEDIUM / HIGH / CRITICAL
 * @param riskMessage     风险说明
 * @param authToken       待授权执行的一次性凭证
 */
public record GenSqlResponse(
        String intent,
        String question,
        String reply,
        String generatedSql,
        String safeSql,
        String chartType,
        String xAxis,
        String yAxis,
        List<String> columns,
        List<List<Object>> rows,
        Integer rowCount,
        Long elapsedMs,
        String executionStatus,
        String executionMessage,
        List<String> matchedTables,
        boolean schemaDegraded,
        int retryCount,
        Long historyId,
        String sessionId,
        String insights,
        String riskLevel,
        String riskMessage,
        String authToken) {

    public static GenSqlResponse chat(String question, String reply, String sessionId) {
        return new GenSqlResponse("CHAT", question, reply, null, null, null, null, null,
                List.of(), List.of(), 0, 0L, "CHAT", "非数据查询，已由 BI 助手引导",
                List.of(), false, 0, null, sessionId, null, null, null, null);
    }
}
