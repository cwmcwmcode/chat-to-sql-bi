package com.example.chattsql.service;

import com.example.chattsql.dto.SqlExecutionResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

/**
 * 真实 MySQL 只读执行器：超时 15s、最多 100 行，结果统一转为可序列化结构。
 */
@Component
public class SqlExecutor {

    private static final int QUERY_TIMEOUT_SECONDS = 15;
    private static final int MAX_ROWS = 100;

    private final JdbcTemplate jdbcTemplate;

    public SqlExecutor(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public SqlExecutionResult execute(String sql) {
        long start = System.currentTimeMillis();
        SqlExecutionResult result = jdbcTemplate.query(connection -> {
            PreparedStatement statement = connection.prepareStatement(sql);
            statement.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
            statement.setMaxRows(MAX_ROWS + 1);
            return statement;
        }, rs -> {
            ResultSetMetaData meta = rs.getMetaData();
            int columnCount = meta.getColumnCount();
            List<String> columns = new ArrayList<>(columnCount);
            for (int i = 1; i <= columnCount; i++) {
                columns.add(meta.getColumnLabel(i));
            }
            List<List<Object>> rows = new ArrayList<>();
            while (rs.next() && rows.size() < MAX_ROWS) {
                List<Object> row = new ArrayList<>(columnCount);
                for (int i = 1; i <= columnCount; i++) {
                    row.add(normalize(rs.getObject(i)));
                }
                rows.add(row);
            }
            return new SqlExecutionResult(columns, rows, 0L);
        });
        long elapsed = System.currentTimeMillis() - start;
        return new SqlExecutionResult(result.columns(), result.rows(), elapsed);
    }

    /**
     * 管理员授权后执行写操作，返回影响行数。
     */
    public int executeUpdate(String sql) {
        return jdbcTemplate.update(sql);
    }

    private Object normalize(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime().toString();
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate().toString();
        }
        if (value instanceof java.sql.Time time) {
            return time.toLocalTime().toString();
        }
        if (value instanceof byte[] bytes) {
            return "0x" + java.util.HexFormat.of().formatHex(bytes);
        }
        return value;
    }
}
