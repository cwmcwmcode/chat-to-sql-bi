package com.example.chattsql.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 大模型输出清洗器单元测试（E2E 阶段的输出脱敏 / 去 JSON 化）。
 */
class BiSanitizerTest {

    @Test
    @DisplayName("剥离 sql 代码围栏与结尾分号")
    void should_unwrap_markdown_sql_fence() {
        String raw = "```sql\nSELECT id, username FROM sys_user;\n```";

        String sql = BiSanitizer.extractSql(raw);

        assertThat(sql).isEqualTo("SELECT id, username FROM sys_user");
        assertThat(sql).doesNotContain("```");
    }

    @Test
    @DisplayName("JSON 图表配置与 SQL 混排时安全拆分")
    void should_split_json_chart_config_and_sql() {
        String raw = """
                好的，配置如下：
                ```json
                {"chartType": "bar", "title": "渠道排行"}
                ```
                ```sql
                SELECT channel_name FROM dim_channel LIMIT 100
                ```
                以上。
                """;

        assertThat(BiSanitizer.extractChartType(raw)).isEqualTo("bar");
        String sql = BiSanitizer.extractSql(raw);
        assertThat(sql).isEqualTo("SELECT channel_name FROM dim_channel LIMIT 100");
        assertThat(sql).doesNotContain("chartType", "{", "```");
    }

    @Test
    @DisplayName("兼容 chart_type 下划线字段且拒绝非法图表类型")
    void should_tolerate_snake_case_and_reject_unknown_chart_type() {
        assertThat(BiSanitizer.extractChartType("{\"chart_type\":\"LINE\"}")).isEqualTo("line");
        assertThat(BiSanitizer.extractChartType("{\"chartType\":\"radar\"}")).isNull();
        assertThat(BiSanitizer.extractChartType("no json here")).isNull();
    }

    @Test
    @DisplayName("非标准前缀与未闭合围栏仍能定位 SELECT")
    void should_extract_sql_from_nonstandard_output() {
        String prefixed = "SQL 如下： SELECT COUNT(*) FROM sys_user";
        assertThat(BiSanitizer.extractSql(prefixed)).startsWith("SELECT COUNT(*)");

        String unclosed = "```sql SELECT * FROM sys_user";
        String sql = BiSanitizer.extractSql(unclosed);
        assertThat(sql).contains("SELECT");
        assertThat(sql).doesNotContain("```");
    }

    @Test
    @DisplayName("文本清洗移除 JSON、控制字符并压缩空行")
    void should_sanitize_text_and_remove_json_block() {
        String raw = "```json\n{\"chartType\":\"pie\"}\n```\n\n\n分析结果\u0007如下";

        String text = BiSanitizer.sanitizeText(raw);

        assertThat(text).isEqualTo("分析结果如下");
        assertThat(text).doesNotContain("{", "```");
    }

    @Test
    @DisplayName("空输入与纯文本不抛异常")
    void should_handle_blank_input_gracefully() {
        assertThat(BiSanitizer.extractSql(null)).isEmpty();
        assertThat(BiSanitizer.extractSql("   ")).isEmpty();
        assertThat(BiSanitizer.sanitizeText(null)).isEmpty();
        assertThat(BiSanitizer.extractChartType(null)).isNull();
    }
}
