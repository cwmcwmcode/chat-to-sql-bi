package com.example.chattsql.service;

import com.example.chattsql.dto.IntentDecision;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.ChatClient;
import org.springframework.ai.chat.ChatResponse;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 轻量意图路由：快速判断数据查询 / 闲聊，闲聊由大模型以 BI 分析师口吻引导，不生成 SQL。
 */
@Component
public class IntentRouter {

    private static final Logger log = LoggerFactory.getLogger(IntentRouter.class);

    /** 强数据意图关键词：命中即走 SQL 生成链路。 */
    private static final Set<String> DATA_KEYWORDS = Set.of(
            "查询", "查一下", "查下", "统计", "分析", "多少", "数量", "总数", "趋势", "排行", "排名",
            "占比", "分布", "金额", "销量", "库存", "退货", "复购", "客单", "活跃", "用户", "订单",
            "商品", "渠道", "汇总", "平均", "最大", "最小", "top", "select", "sql", "报表", "指标",
            "环比", "同比", "增长", "最近", "明细", "列表", "数据");

    private static final List<String> CHAT_MARKERS = List.of(
            "你好", "您好", "hi", "hello", "hey", "在吗", "你是谁", "你叫什么", "介绍一下",
            "谢谢", "感谢", "再见", "拜拜", "能做什么", "怎么用", "帮助", "天气", "闲聊");

    /** 追问 / 指代标记：结合上下文时优先走数据链路。 */
    private static final List<String> FOLLOW_UP_MARKERS = List.of(
            "哪个", "哪一个", "哪一", "为什么", "它", "这个", "那个", "再", "过滤", "对比",
            "第一", "第二", "上面", "刚才", "继续", "换成", "只看", "其中", "它们", "该");

    private static final String CHAT_SYSTEM_PROMPT = """
            你是「Chat-to-SQL 智能数据 BI 分析工作台」的资深数据分析师。
            用户当前输入不是数据查询。请用 2~4 句简洁、专业、友好的中文回应：
            1. 简要说明你可以把自然语言问题翻译为安全 SQL，并生成柱状图 / 折线图 / 饼图 / 明细表；
            2. 主动引导用户提出具体的数据分析问题（可给 1 个示例）；
            3. 不要编造任何数据，不要输出 SQL，不要输出 Markdown 代码块。
            """;

    private final ChatClient chatClient;

    public IntentRouter(ChatClient chatClient) {
        this.chatClient = chatClient;
    }

    public IntentDecision route(String question, boolean hasContext) {
        String normalized = question == null ? "" : question.trim();
        String lower = normalized.toLowerCase(Locale.ROOT);
        boolean hasDataIntent = DATA_KEYWORDS.stream().anyMatch(lower::contains);
        boolean chatLike = CHAT_MARKERS.stream().anyMatch(lower::contains);
        boolean followUp = FOLLOW_UP_MARKERS.stream().anyMatch(lower::contains);

        if (hasDataIntent) {
            return IntentDecision.data();
        }
        if (chatLike && !followUp) {
            return IntentDecision.chat(chatReply(normalized));
        }
        if (hasContext || followUp) {
            return IntentDecision.data();
        }
        if (normalized.length() <= 10) {
            return IntentDecision.chat(chatReply(normalized));
        }
        return IntentDecision.data();
    }

    private String chatReply(String question) {
        try {
            ChatResponse response = chatClient.call(new Prompt(List.of(
                    new SystemMessage(CHAT_SYSTEM_PROMPT),
                    new UserMessage(question))));
            String content = response.getResult() == null || response.getResult().getOutput() == null
                    ? null
                    : response.getResult().getOutput().getContent();
            if (content != null && !content.isBlank()) {
                return content.trim();
            }
        } catch (Exception e) {
            log.warn("闲聊意图大模型回复失败，使用兜底文案：{}", e.getMessage());
        }
        return "你好，我是 Chat-to-SQL 数据分析助手。我可以把自然语言问题转换为安全的只读 SQL，"
                + "执行后自动生成柱状图、折线图、饼图或明细表。"
                + "你可以试着问我：统计系统用户数、查询上个月各渠道订单金额排行。";
    }
}
