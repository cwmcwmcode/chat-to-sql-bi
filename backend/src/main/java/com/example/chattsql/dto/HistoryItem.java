package com.example.chattsql.dto;

import java.util.List;

/**
 * 历史会话列表项 / 详情。
 */
public record HistoryItem(Long id, String question, String chartType, String createTime, String sessionId) {

    public record HistoryDetail(
            Long id,
            String question,
            String sql,
            String chartType,
            List<String> columns,
            List<List<Object>> rows,
            Integer rowCount,
            Long elapsedMs,
            String createTime,
            String sessionId,
            String insights) {
    }
}
