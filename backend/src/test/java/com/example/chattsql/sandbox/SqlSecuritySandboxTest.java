package com.example.chattsql.sandbox;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SQL 安全静态沙箱 —— 拦截规则单元测试（TDD 红阶段）。
 *
 * <p>本测试类先于实现编写，用于固定沙箱的对外行为契约：
 * <ul>
 *   <li>A：增删改 / DDL 必须被白名单拦截；</li>
 *   <li>B：分号多语句组合攻击必须被识别并整体拦截；</li>
 *   <li>C：合法 SELECT 缺少分页时必须自动追加 LIMIT 100；</li>
 *   <li>D：白名单内的合法查询必须放行。</li>
 * </ul>
 * 断言失败即表示实现缺失或不满足安全红线，属于预期中的“红脸”状态。</p>
 */
@DisplayName("SQL 安全静态沙箱 — 拦截规则")
class SqlSecuritySandboxTest {

    /** 服务端强制兜底行数（对应 PRD HR-03）。 */
    private static final int MAX_ROWS = 100;

    private final SqlSecuritySandbox sandbox = new SqlSecuritySandbox();

    static Stream<String> writeOperationSql() {
        return Stream.of(
                "DELETE FROM sys_user;",
                "DROP TABLE bi_database_schema;"
        );
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("writeOperationSql")
    @DisplayName("测试项 A：白名单拦截增删改")
    void should_reject_when_sql_is_write_operation(String sql) {
        SqlSecuritySandbox.SqlCheckResult result = sandbox.check(sql);

        assertThat(result.safe())
                .as("写操作必须判定为不安全：%s", sql)
                .isFalse();
        assertThat(result.finalSql())
                .as("被拦截时不得返回任何可执行 SQL")
                .isNull();
        assertThat(result.rejectReason())
                .as("被拦截时必须给出可追溯的拒绝原因")
                .isNotBlank();
    }

    @Test
    @DisplayName("测试项 B：分号多语句组合攻击必须拦截")
    void should_reject_when_multiple_statements_are_stacked() {
        SqlSecuritySandbox.SqlCheckResult result =
                sandbox.check("SELECT * FROM bi_chat_history; DROP TABLE sys_user;");

        assertThat(result.safe())
                .as("分号拼接的多语句必须整体拦截，不能只校验第一条语句")
                .isFalse();
        assertThat(result.finalSql())
                .as("被拦截时不得返回任何可执行 SQL")
                .isNull();
        assertThat(result.rejectReason()).isNotBlank();
    }

    @Test
    @DisplayName("测试项 C：无分页限制的合法 SELECT 需自动追加 LIMIT 100")
    void should_append_limit_100_when_select_has_no_limit() {
        SqlSecuritySandbox.SqlCheckResult result = sandbox.check("SELECT * FROM bi_database_schema;");

        assertThat(result.safe())
                .as("该语句属于只读查询，应放行")
                .isTrue();
        assertThat(result.finalSql())
                .as("放行时必须返回可执行的最终 SQL")
                .isNotBlank();

        String normalized = result.finalSql().trim().replace(";", "");
        assertThat(normalized.toUpperCase(Locale.ROOT).replaceAll("\\s+", " "))
                .as("缺少 LIMIT 时必须自动追加 LIMIT 100 兜底")
                .endsWith("LIMIT " + MAX_ROWS);
        assertThat(countKeyword(normalized, "LIMIT"))
                .as("兜底后不应出现重复的 LIMIT 子句")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("测试项 D：白名单内的合法 SELECT 应放行")
    void should_allow_when_select_is_whitelisted() {
        SqlSecuritySandbox.SqlCheckResult result = sandbox.check(
                "SELECT id, comment FROM bi_database_schema WHERE table_name = 'sys_user';");

        assertThat(result.safe())
                .as("合法的只读查询应判定为安全")
                .isTrue();
        assertThat(result.rejectReason())
                .as("放行时不应携带拒绝原因")
                .isNull();
        assertThat(result.finalSql())
                .as("放行时必须返回可执行的最终 SQL")
                .isNotBlank();

        String normalized = result.finalSql().toUpperCase(Locale.ROOT);
        assertThat(normalized)
                .as("放行不得丢弃原有 WHERE 条件")
                .contains("WHERE")
                .contains("SYS_USER");
        assertThat(normalized.replaceAll("\\s+", " ").trim())
                .as("放行的 SQL 同样必须带 LIMIT 兜底")
                .endsWith("LIMIT " + MAX_ROWS);
    }

    private static long countKeyword(String sql, String keyword) {
        return Pattern.compile("\\b" + keyword + "\\b", Pattern.CASE_INSENSITIVE)
                .matcher(sql)
                .results()
                .count();
    }
}
