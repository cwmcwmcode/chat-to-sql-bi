package com.example.chattsql.dto;

/**
 * 生成 SQL 请求。
 *
 * @param question 用户自然语言提问
 */
public record GenSqlRequest(String question) {
}
