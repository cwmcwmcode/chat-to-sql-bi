package com.example.chattsql.dto;

import java.util.List;

/**
 * 真实数据库 Schema 树节点。
 */
public record SchemaTable(String tableName, String tableComment, List<SchemaColumn> columns) {

    public record SchemaColumn(String columnName, String dataType, String comment) {
    }
}
