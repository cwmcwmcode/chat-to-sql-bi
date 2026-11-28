package com.example.chattsql.service;

import com.example.chattsql.dto.GenSqlResponse;

/**
 * BI 核心服务：Schema RAG 召回 + Text-to-SQL 编排 + 安全沙箱闭环。
 */
public interface BiService {

    /**
     * 将自然语言问题转换为安全可执行的 SQL。
     *
     * @param question 用户问题
     * @return 生成结果（含安全 SQL、图表类型建议、执行状态）
     */
    GenSqlResponse generateSql(String question);
}
