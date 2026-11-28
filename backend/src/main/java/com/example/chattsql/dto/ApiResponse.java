package com.example.chattsql.dto;

import cn.hutool.core.util.IdUtil;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 统一响应体（与 docs/API.md §1.2 保持一致）。
 *
 * @param code      0 表示成功，非 0 见 API.md 错误码表
 * @param message   描述
 * @param data      业务数据
 * @param traceId   链路追踪 ID
 * @param timestamp 服务端时间
 */
public record ApiResponse<T>(int code, String message, T data, String traceId, String timestamp) {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "OK", data, nextTraceId(), now());
    }

    public static <T> ApiResponse<T> error(int code, String message) {
        return new ApiResponse<>(code, message, null, nextTraceId(), now());
    }

    private static String nextTraceId() {
        return IdUtil.fastSimpleUUID().substring(0, 12);
    }

    private static String now() {
        return LocalDateTime.now().format(FORMATTER);
    }
}
