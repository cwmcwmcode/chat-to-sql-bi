package com.example.chattsql.dto;

/**
 * 生成 SQL 请求。
 *
 * @param question  用户自然语言提问
 * @param sessionId 会话 ID（用于多轮上下文）
 */
public record GenSqlRequest(String question, String sessionId) {
}
