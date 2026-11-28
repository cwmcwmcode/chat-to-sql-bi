package com.example.chattsql;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import com.example.chattsql.dto.GenSqlResponse;
import com.example.chattsql.dto.SqlExecutionResult;
import com.example.chattsql.entity.BiDatabaseSchema;
import com.example.chattsql.mapper.BiChatHistoryMapper;
import com.example.chattsql.mapper.BiDatabaseSchemaMapper;
import com.example.chattsql.sandbox.SqlSecuritySandbox;
import com.example.chattsql.service.BiService;
import com.example.chattsql.service.IntentRouter;
import com.example.chattsql.service.PendingAuthRegistry;
import com.example.chattsql.service.SchemaExplorer;
import com.example.chattsql.service.SqlExecutor;
import com.example.chattsql.service.impl.BiServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.OpenAiChatClient;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DeepSeek 真实连通性集成测试。
 *
 * <p>不启动 Spring 容器、不依赖 MySQL：Schema 元数据用 Mock 提供，
 * 大模型走真实的 DeepSeek（OpenAI 兼容协议）调用，验证全链路
 * "Schema RAG → 模型生成 SQL → AST 安全沙箱 → LIMIT 兜底"。</p>
 *
 * <p>密钥来源优先级：backend/.env &gt; 系统环境变量。</p>
 */
class DeepSeekIntegrationTest {

    private static final String QUESTION = "统计系统用户数";
    private static final Pattern LIMIT_PATTERN = Pattern.compile("(?i)\\blimit\\s+(\\d+)");

    @Test
    @DisplayName("DeepSeek 连通性：生成 SQL 并通过 AST 沙箱（自动 LIMIT 兜底）")
    void should_generate_sql_via_deepseek_and_pass_sandbox() {
        Map<String, String> localConfig = loadLocalConfig();
        String apiKey = firstNonBlank(localConfig.get("LLM_API_KEY"), System.getenv("LLM_API_KEY"));
        String baseUrl = firstNonBlank(localConfig.get("LLM_BASE_URL"), System.getenv("LLM_BASE_URL"),
                "https://api.deepseek.com");
        String model = firstNonBlank(localConfig.get("LLM_MODEL"), System.getenv("LLM_MODEL"), "deepseek-chat");

        assertThat(apiKey).as("未在 backend/.env 或环境变量中配置 LLM_API_KEY").isNotBlank();
        assertThat(apiKey).as("仍是占位密钥，请填写真实 DeepSeek API Key").doesNotStartWith("sk-dummy");

        BiDatabaseSchemaMapper schemaMapper = mock(BiDatabaseSchemaMapper.class);
        when(schemaMapper.selectList(any())).thenReturn(sysUserSchema());

        OpenAiApi openAiApi = new OpenAiApi(baseUrl, apiKey);
        OpenAiChatClient chatClient = new OpenAiChatClient(openAiApi,
                OpenAiChatOptions.builder().withModel(model).withTemperature(0.0f).build());

        BiChatHistoryMapper historyMapper = mock(BiChatHistoryMapper.class);
        when(historyMapper.selectList(any())).thenReturn(List.of());
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        when(sqlExecutor.execute(anyString()))
                .thenReturn(new SqlExecutionResult(List.of("total"), List.of(List.of(5L)), 3L));
        BiService biService = new BiServiceImpl(schemaMapper, historyMapper, new SqlSecuritySandbox(),
                chatClient, new IntentRouter(chatClient), sqlExecutor, mock(SchemaExplorer.class),
                new PendingAuthRegistry());

        GenSqlResponse response = biService.generateSql(QUESTION, "test-session");

        System.out.println("========== DeepSeek 连通性自测 ==========");
        System.out.println("提问             : " + QUESTION);
        System.out.println("模型服务         : " + baseUrl + " / " + model);
        System.out.println("命中 Schema 表   : " + response.matchedTables());
        System.out.println("模型原始 SQL     : " + response.generatedSql());
        System.out.println("沙箱校验后 SQL   : " + response.safeSql());
        System.out.println("图表类型建议     : " + response.chartType());
        System.out.println("执行状态         : " + response.executionStatus());
        System.out.println("执行说明         : " + response.executionMessage());
        System.out.println("========================================");

        assertThat(response.generatedSql()).as("模型应返回非空 SQL").isNotBlank();
        assertThat(response.safeSql()).as("沙箱应放行只读查询").isNotBlank();
        assertThat(response.safeSql().toUpperCase()).doesNotContain("DELETE", "DROP", "UPDATE", "INSERT");
        assertThat(response.matchedTables()).as("应召回 sys_user 表").contains("sys_user");
        assertThat(response.schemaDegraded()).isFalse();

        Matcher matcher = LIMIT_PATTERN.matcher(response.safeSql());
        assertThat(matcher.find()).as("最终 SQL 必须包含 LIMIT 兜底").isTrue();
        assertThat(Integer.parseInt(matcher.group(1))).as("LIMIT 不得超过 100").isLessThanOrEqualTo(100);
    }

    private List<BiDatabaseSchema> sysUserSchema() {
        return List.of(
                schema("sys_user", "id", "用户ID"),
                schema("sys_user", "username", "登录用户名"),
                schema("sys_user", "password", "登录密码（BCrypt 哈希）"),
                schema("sys_user", "create_time", "创建时间"));
    }

    private BiDatabaseSchema schema(String tableName, String columnName, String comment) {
        BiDatabaseSchema row = new BiDatabaseSchema();
        row.setTableName(tableName);
        row.setColumnName(columnName);
        row.setComment(comment);
        return row;
    }

    /**
     * 读取 backend/.env（Maven 工作目录即 backend），解析 key=value。
     */
    private Map<String, String> loadLocalConfig() {
        Map<String, String> config = new LinkedHashMap<>();
        File envFile = new File(".env");
        if (!envFile.isFile()) {
            return config;
        }
        for (String line : FileUtil.readUtf8String(envFile).split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int separator = trimmed.indexOf('=');
            if (separator <= 0) {
                continue;
            }
            config.put(trimmed.substring(0, separator).trim(), trimmed.substring(separator + 1).trim());
        }
        return config;
    }

    private String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (StrUtil.isNotBlank(candidate)) {
                return candidate.trim();
            }
        }
        return null;
    }
}
