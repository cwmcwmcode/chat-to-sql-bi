-- =============================================================================
-- Chat-to-SQL 智能数据 BI 分析工作台 — 数据库初始化脚本
-- -----------------------------------------------------------------------------
-- 数据库 : MySQL 8.0+ / InnoDB / utf8mb4
-- 版本   : v1.0.0
-- 说明   : 本脚本仅创建平台自身的业务库对象，不包含任何目标数据源的执行逻辑。
--          业务流程中生成的目标 SQL 仅允许在只读账号下执行（见 HR-01 ~ HR-06）。
-- 执行   : mysql -u<user> -p < schema.sql
-- =============================================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

CREATE DATABASE IF NOT EXISTS `chat_to_sql_bi`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_0900_ai_ci;

USE `chat_to_sql_bi`;

-- -----------------------------------------------------------------------------
-- 1. sys_user 用户表
--    职责：平台登录鉴权。密码仅存储 BCrypt 加盐哈希，禁止明文。
-- -----------------------------------------------------------------------------
DROP TABLE IF EXISTS `sys_user`;
CREATE TABLE `sys_user`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `username`    VARCHAR(64)  NOT NULL COMMENT '登录用户名（唯一）',
    `password`    VARCHAR(255) NOT NULL COMMENT '登录密码（BCrypt 加盐哈希，禁止明文存储）',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_sys_user_username` (`username`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='系统用户表';

-- -----------------------------------------------------------------------------
-- 2. bi_database_schema 表结构元数据表
--    职责：登记目标数据源的表 / 字段 / 中文字段注释，作为多表 Schema RAG 的检索语料。
--    说明：comment 为语义检索的核心主体，必须填写中文业务含义（如“订单金额（元）”）。
--          (table_name, column_name) 唯一，保证元数据可重复灌入而不产生脏数据。
-- -----------------------------------------------------------------------------
DROP TABLE IF EXISTS `bi_database_schema`;
CREATE TABLE `bi_database_schema`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `table_name`  VARCHAR(128) NOT NULL COMMENT '目标数据源表名',
    `column_name` VARCHAR(128) NOT NULL COMMENT '目标数据源字段名',
    `comment`     VARCHAR(512) NOT NULL DEFAULT '' COMMENT '字段中文注释（业务含义，用于 RAG 语义检索）',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bds_table_column` (`table_name`, `column_name`),
    KEY `idx_bds_table_name` (`table_name`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='数据库表结构元数据表（Schema RAG 语料）';

-- -----------------------------------------------------------------------------
-- 3. bi_chat_history 对话历史表
--    职责：记录每一次问答的输入、生成 SQL、执行结果与图表建议，支持回放与审计。
--    说明：execution_result 以 JSON 保存结果集与元信息（列定义、行数据、耗时、行数）；
--          chart_type 为图表类型建议（line / bar / pie / stat / table）。
--          历史数据按 user_id 做数据隔离；user_id 逻辑关联 sys_user.id（不建外键，便于分库与解耦）。
-- -----------------------------------------------------------------------------
DROP TABLE IF EXISTS `bi_chat_history`;
CREATE TABLE `bi_chat_history`
(
    `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id`          BIGINT       NOT NULL COMMENT '提问用户ID（逻辑关联 sys_user.id）',
    `session_id`       VARCHAR(64)  NULL COMMENT '会话ID（多轮上下文关联）',
    `user_question`    VARCHAR(500) NOT NULL COMMENT '用户自然语言问题',
    `generated_sql`    TEXT         NULL COMMENT '大模型生成的 SQL（已通过 SqlGuard 安全校验）',
    `execution_result` JSON         NULL COMMENT 'SQL 执行结果（JSON：列定义、数据行、行数、耗时）',
    `chart_type`       VARCHAR(32)  NULL COMMENT '图表类型建议（line/bar/pie/stat/table）',
    `create_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_bch_user_time` (`user_id`, `create_time`),
    KEY `idx_bch_session` (`session_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='BI 对话历史表';

SET FOREIGN_KEY_CHECKS = 1;
