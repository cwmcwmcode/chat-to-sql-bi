package com.example.chattsql.dto;

/**
 * 意图路由结果：数据查询 or 闲聊引导。
 */
public record IntentDecision(boolean dataQuery, String reply) {

    public static IntentDecision data() {
        return new IntentDecision(true, null);
    }

    public static IntentDecision chat(String reply) {
        return new IntentDecision(false, reply);
    }
}
