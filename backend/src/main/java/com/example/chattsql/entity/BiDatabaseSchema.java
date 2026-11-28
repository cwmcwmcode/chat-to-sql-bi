package com.example.chattsql.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 数据库表结构元数据（Schema RAG 语料）。
 */
@Data
@TableName("bi_database_schema")
public class BiDatabaseSchema {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("table_name")
    private String tableName;

    @TableField("column_name")
    private String columnName;

    /** 字段中文注释，RAG 语义检索的核心主体。 */
    @TableField("comment")
    private String comment;

    @TableField("create_time")
    private LocalDateTime createTime;
}
