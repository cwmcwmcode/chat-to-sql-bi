package com.example.chattsql.service;

import com.example.chattsql.dto.AuthorizedExecutionResponse;
import com.example.chattsql.dto.GenSqlResponse;
import com.example.chattsql.dto.HistoryItem;
import com.example.chattsql.dto.SchemaTable;

import java.util.List;

/**
 * BI 核心服务：意图路由 + 多轮上下文 + Schema RAG + Text-to-SQL + AST 安全 +
 * 真实执行 + 自我纠错 + 业务洞察 + 写操作授权。
 */
public interface BiService {

    GenSqlResponse generateSql(String question, String sessionId);

    AuthorizedExecutionResponse executeAuthorized(String token);

    List<SchemaTable> getSchemaTree();

    List<HistoryItem> getHistory(int limit);

    HistoryItem.HistoryDetail getHistoryDetail(long id);
}
