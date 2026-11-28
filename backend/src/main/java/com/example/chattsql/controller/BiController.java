package com.example.chattsql.controller;

import cn.hutool.core.util.StrUtil;
import com.example.chattsql.dto.ApiResponse;
import com.example.chattsql.dto.GenSqlRequest;
import com.example.chattsql.dto.GenSqlResponse;
import com.example.chattsql.service.BiService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * BI 对外接口。
 */
@RestController
@RequestMapping("/api/bi")
public class BiController {

    private static final Logger log = LoggerFactory.getLogger(BiController.class);
    private static final int MAX_QUESTION_LENGTH = 500;

    private final BiService biService;

    public BiController(BiService biService) {
        this.biService = biService;
    }

    /**
     * 自然语言 → 安全 SQL。
     *
     * <p>链路：Schema RAG 召回 → 大模型生成 → AST 安全沙箱校验（自动 LIMIT 100）→ 组装返回。</p>
     */
    @PostMapping("/gen-sql")
    public ResponseEntity<ApiResponse<GenSqlResponse>> genSql(@RequestBody(required = false) GenSqlRequest request) {
        if (request == null || StrUtil.isBlank(request.question())) {
            return ResponseEntity.badRequest().body(ApiResponse.error(1001, "question 不能为空"));
        }

        String question = request.question().trim();
        if (question.length() > MAX_QUESTION_LENGTH) {
            return ResponseEntity.badRequest()
                    .body(ApiResponse.error(1001, "question 长度不能超过 500 字符"));
        }

        try {
            return ResponseEntity.ok(ApiResponse.ok(biService.generateSql(question)));
        } catch (SecurityException e) {
            log.warn("SQL 被安全沙箱拦截：{}", e.getMessage());
            return ResponseEntity.unprocessableEntity()
                    .body(ApiResponse.error(3001, "SQL 安全校验拦截：" + e.getMessage()));
        } catch (Exception e) {
            log.error("生成 SQL 失败", e);
            return ResponseEntity.internalServerError()
                    .body(ApiResponse.error(9001, "生成 SQL 失败：" + e.getMessage()));
        }
    }
}
