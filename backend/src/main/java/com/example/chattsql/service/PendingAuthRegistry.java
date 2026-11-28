package com.example.chattsql.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 写操作待授权登记表：一次性凭证，5 分钟有效，消费即失效。
 */
@Component
public class PendingAuthRegistry {

    private static final long TTL_MILLIS = 5 * 60 * 1000L;

    private final Map<String, PendingWrite> store = new ConcurrentHashMap<>();

    public PendingWrite create(String question, String sql, String sessionId,
                               String riskLevel, String riskMessage) {
        String token = UUID.randomUUID().toString().replace("-", "");
        PendingWrite pending = new PendingWrite(token, question, sql, sessionId,
                riskLevel, riskMessage, System.currentTimeMillis());
        store.put(token, pending);
        return pending;
    }

    /**
     * 校验并消费凭证；无效或过期抛出 IllegalArgumentException。
     */
    public PendingWrite consume(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("授权凭证不能为空");
        }
        PendingWrite pending = store.remove(token);
        if (pending == null) {
            throw new IllegalArgumentException("授权凭证无效或已被使用");
        }
        if (System.currentTimeMillis() - pending.createdAt() > TTL_MILLIS) {
            throw new IllegalArgumentException("授权凭证已过期，请重新发起请求");
        }
        return pending;
    }

    public record PendingWrite(String token, String question, String sql, String sessionId,
                               String riskLevel, String riskMessage, long createdAt) {
    }
}
