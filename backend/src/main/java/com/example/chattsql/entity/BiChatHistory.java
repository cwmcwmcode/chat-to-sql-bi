package com.example.chattsql.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * BI 对话历史（含 SQL、执行结果 JSON、图表建议），用于回放与审计。
 */
@Data
@TableName("bi_chat_history")
public class BiChatHistory {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private Long userId;

    @TableField("session_id")
    private String sessionId;

    @TableField("user_question")
    private String userQuestion;

    @TableField("generated_sql")
    private String generatedSql;

    /** 执行结果 JSON 字符串（列定义、数据行、行数、耗时）。 */
    @TableField("execution_result")
    private String executionResult;

    @TableField("chart_type")
    private String chartType;

    @TableField("create_time")
    private LocalDateTime createTime;
}
