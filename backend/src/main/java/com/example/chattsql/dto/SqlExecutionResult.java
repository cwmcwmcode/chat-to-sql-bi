package com.example.chattsql.dto;

import java.util.List;

/**
 * SQL 真实执行结果（最多 100 行）。
 */
public record SqlExecutionResult(List<String> columns, List<List<Object>> rows, long elapsedMs) {

    public int rowCount() {
        return rows.size();
    }
}
