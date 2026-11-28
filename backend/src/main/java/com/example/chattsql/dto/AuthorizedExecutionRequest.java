package com.example.chattsql.dto;

/**
 * 管理员授权执行请求：携带一次性授权凭证。
 */
public record AuthorizedExecutionRequest(String token) {
}
