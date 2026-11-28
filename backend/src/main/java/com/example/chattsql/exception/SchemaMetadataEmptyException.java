package com.example.chattsql.exception;

/**
 * Schema 元数据为空 / 无效，无法构建 RAG 上下文。
 */
public class SchemaMetadataEmptyException extends RuntimeException {

    public SchemaMetadataEmptyException(String message) {
        super(message);
    }
}
