package com.example.chattsql;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Chat-to-SQL 智能数据 BI 分析工作台 —— 后端启动类。
 */
@SpringBootApplication
@MapperScan("com.example.chattsql.mapper")
public class ChatToSqlBiApplication {

    public static void main(String[] args) {
        SpringApplication.run(ChatToSqlBiApplication.class, args);
    }
}
