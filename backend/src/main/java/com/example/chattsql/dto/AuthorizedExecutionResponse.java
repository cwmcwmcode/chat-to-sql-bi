package com.example.chattsql.dto;

/**
 * 管理员授权执行结果。
 */
public record AuthorizedExecutionResponse(boolean success, String message, int affectedRows) {
}
