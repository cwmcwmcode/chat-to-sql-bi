package com.example.chattsql.utils;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 大模型输出清洗器：去 Markdown 围栏、剥离 JSON 配置、收敛为可执行 SQL。
 *
 * <p>模型常见非标准输出：</p>
 * <ul>
 *   <li>```sql SELECT ... ``` 代码块；</li>
 *   <li>```json {"chartType":"bar", ...} ``` 图表配置与 SQL 混排；</li>
 *   <li>"SQL如下：SELECT ..." 等前后缀说明；</li>
 *   <li>零宽字符、BOM、控制字符。</li>
 * </ul>
 *
 * <p>所有方法均为纯函数且不抛异常，异常输入降级为空串或原文，交由安全沙箱兜底。</p>
 */
public final class BiSanitizer {

    private static final Set<String> CHART_TYPES = Set.of("line", "bar", "pie", "stat", "table");
    private static final Pattern FENCE_PATTERN = Pattern.compile("(?is)```([a-zA-Z]*)\\s*(.*?)```");
    private static final Pattern SELECT_PATTERN = Pattern.compile("(?i)\\bselect\\b");
    private static final Pattern CONTROL_CHARS =
            Pattern.compile("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]");

    private BiSanitizer() {
    }

    /**
     * 提取可执行 SQL：优先取含 SELECT 的代码块，其次全文定位 SELECT，并剥离 JSON 配置。
     */
    public static String extractSql(String raw) {
        if (StrUtil.isBlank(raw)) {
            return "";
        }
        String text = stripBom(raw);
        String fencedSql = null;
        StringBuilder fenceContents = new StringBuilder();

        Matcher fenceMatcher = FENCE_PATTERN.matcher(text);
        while (fenceMatcher.find()) {
            String content = fenceMatcher.group(2).trim();
            if (!content.isEmpty()) {
                if (fencedSql == null && containsSelect(content)) {
                    fencedSql = content;
                }
                fenceContents.append(content).append('\n');
            }
        }

        String candidate = fencedSql != null
                ? fencedSql
                : (fenceContents.length() > 0 ? fenceContents.toString() : text);
        candidate = removeJsonObjects(candidate);

        Matcher selectMatcher = SELECT_PATTERN.matcher(candidate);
        if (selectMatcher.find()) {
            candidate = candidate.substring(selectMatcher.start());
        }
        return normalizeSql(candidate);
    }

    /**
     * 从模型输出中提取 JSON 图表配置的 chartType（兼容 chart_type），非法时返回 null。
     */
    public static String extractChartType(String raw) {
        if (StrUtil.isBlank(raw)) {
            return null;
        }
        String json = findJsonWithChartType(stripBom(raw));
        if (json == null) {
            return null;
        }
        try {
            JSONObject object = JSONUtil.parseObj(json);
            Object value = object.getObj("chartType") != null ? object.getObj("chartType") : object.getObj("chart_type");
            if (value == null) {
                return null;
            }
            String type = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
            return CHART_TYPES.contains(type) ? type : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 提取模型输出中的第一个合法 JSON 对象（用于 SQL + 图表元数据契约）。
     */
    public static JSONObject extractJsonObject(String raw) {
        if (StrUtil.isBlank(raw)) {
            return null;
        }
        String text = stripBom(raw);
        int index = text.indexOf('{');
        while (index >= 0) {
            int end = matchBrace(text, index);
            if (end < 0) {
                return null;
            }
            try {
                return JSONUtil.parseObj(text.substring(index, end + 1));
            } catch (Exception ignored) {
                index = text.indexOf('{', index + 1);
            }
        }
        return null;
    }

    /**
     * 通用文本清洗：展开代码围栏、移除 JSON 对象、清理控制字符与多余空行。
     */
    public static String sanitizeText(String raw) {
        if (StrUtil.isBlank(raw)) {
            return "";
        }
        String text = unwrapFences(stripBom(raw));
        text = removeJsonObjects(text);
        text = CONTROL_CHARS.matcher(text).replaceAll("");
        text = text.replaceAll("[ \\t]{2,}", " ");
        text = text.replaceAll("\\n{3,}", "\n\n");
        return text.trim();
    }

    private static String unwrapFences(String text) {
        Matcher matcher = FENCE_PATTERN.matcher(text);
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(buffer, Matcher.quoteReplacement(matcher.group(2).trim()));
        }
        matcher.appendTail(buffer);
        return buffer.toString();
    }

    private static boolean containsSelect(String text) {
        return SELECT_PATTERN.matcher(text).find();
    }

    /**
     * 扫描并移除所有可被解析为 JSON 对象的片段（字符串内的花括号会被正确跳过）。
     */
    private static String removeJsonObjects(String text) {
        String result = text;
        int index = result.indexOf('{');
        while (index >= 0) {
            int end = matchBrace(result, index);
            if (end < 0) {
                break;
            }
            String candidate = result.substring(index, end + 1);
            boolean json = false;
            try {
                JSONUtil.parseObj(candidate);
                json = true;
            } catch (Exception ignored) {
                // 非 JSON，保留原文
            }
            if (!json) {
                break;
            }
            result = result.substring(0, index) + ' ' + result.substring(end + 1);
            index = result.indexOf('{');
        }
        return result;
    }

    /**
     * 查找第一个包含 chartType / chart_type 的 JSON 对象。
     */
    private static String findJsonWithChartType(String text) {
        int index = text.indexOf('{');
        while (index >= 0) {
            int end = matchBrace(text, index);
            if (end < 0) {
                return null;
            }
            String candidate = text.substring(index, end + 1);
            try {
                JSONObject object = JSONUtil.parseObj(candidate);
                if (object.containsKey("chartType") || object.containsKey("chart_type")) {
                    return candidate;
                }
            } catch (Exception ignored) {
                // 继续尝试下一个 '{'
            }
            index = text.indexOf('{', index + 1);
        }
        return null;
    }

    /**
     * 返回与起始 '{' 匹配的 '}' 下标，跳过字符串内容与转义字符；不匹配返回 -1。
     */
    private static int matchBrace(String text, int start) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String normalizeSql(String sql) {
        String cleaned = CONTROL_CHARS.matcher(sql).replaceAll("").trim();
        while (cleaned.endsWith(";")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        return cleaned;
    }

    private static String stripBom(String text) {
        return text.replace("\uFEFF", "");
    }
}
