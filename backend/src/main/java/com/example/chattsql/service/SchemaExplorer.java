package com.example.chattsql.service;

import com.example.chattsql.dto.SchemaTable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 从 information_schema 读取当前库真实表结构与字段注释。
 */
@Component
public class SchemaExplorer {

    private static final String SQL = """
            SELECT c.TABLE_NAME       AS table_name,
                   t.TABLE_COMMENT    AS table_comment,
                   c.COLUMN_NAME      AS column_name,
                   c.COLUMN_TYPE      AS column_type,
                   c.COLUMN_COMMENT   AS column_comment
            FROM information_schema.COLUMNS c
            JOIN information_schema.TABLES t
              ON t.TABLE_SCHEMA = c.TABLE_SCHEMA AND t.TABLE_NAME = c.TABLE_NAME
            WHERE c.TABLE_SCHEMA = DATABASE()
            ORDER BY c.TABLE_NAME, c.ORDINAL_POSITION
            """;

    private final JdbcTemplate jdbcTemplate;

    public SchemaExplorer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<SchemaTable> explore() {
        Map<String, String> tableComments = new LinkedHashMap<>();
        Map<String, List<SchemaTable.SchemaColumn>> columns = new LinkedHashMap<>();

        jdbcTemplate.query(SQL, rs -> {
            String tableName = rs.getString("table_name");
            tableComments.putIfAbsent(tableName, rs.getString("table_comment"));
            columns.computeIfAbsent(tableName, key -> new ArrayList<>())
                    .add(new SchemaTable.SchemaColumn(
                            rs.getString("column_name"),
                            rs.getString("column_type"),
                            rs.getString("column_comment")));
        });

        List<SchemaTable> tables = new ArrayList<>(tableComments.size());
        tableComments.forEach((tableName, comment) ->
                tables.add(new SchemaTable(tableName, comment, columns.getOrDefault(tableName, List.of()))));
        return tables;
    }
}
