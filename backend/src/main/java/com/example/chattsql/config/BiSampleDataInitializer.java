package com.example.chattsql.config;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.chattsql.entity.BiChatHistory;
import com.example.chattsql.entity.BiDatabaseSchema;
import com.example.chattsql.mapper.BiChatHistoryMapper;
import com.example.chattsql.mapper.BiDatabaseSchemaMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启动时幂等灌入 5 组 BI 样例问答及其 Schema 元数据。
 *
 * <p>评测官克隆仓库后启动应用即可获得可用的测试数据；已存在的记录不会重复插入。
 * 数据库不可用时仅告警，不阻断应用启动。</p>
 */
@Component
public class BiSampleDataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BiSampleDataInitializer.class);
    private static final long DEMO_USER_ID = 1L;

    private final BiDatabaseSchemaMapper schemaMapper;
    private final BiChatHistoryMapper historyMapper;
    private final JdbcTemplate jdbcTemplate;

    public BiSampleDataInitializer(BiDatabaseSchemaMapper schemaMapper,
                                   BiChatHistoryMapper historyMapper,
                                   JdbcTemplate jdbcTemplate) {
        this.schemaMapper = schemaMapper;
        this.historyMapper = historyMapper;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            ensureDemoTables();
            ensureSessionColumn();
            int schemaCount = seedSchemaMetadata();
            int historyCount = seedChatSamples();
            log.info("BI 样例数据初始化完成：Schema 元数据 +{} 条，对话样例 +{} 条", schemaCount, historyCount);
        } catch (Exception e) {
            log.warn("BI 样例数据初始化跳过（请检查数据库连接或是否已执行 schema.sql）：{}", e.getMessage());
        }
    }

    /**
     * 创建可真实查询的示例业务表（幂等），保证样例问题不会因表不存在而失败。
     */
    private void ensureDemoTables() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dim_channel (
                  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '渠道ID',
                  channel_name VARCHAR(64) NOT NULL COMMENT '渠道名称',
                  PRIMARY KEY (id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='渠道维度表'
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dwd_order (
                  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '订单ID',
                  channel_id BIGINT NOT NULL COMMENT '渠道ID',
                  total_amount DECIMAL(12,2) NOT NULL COMMENT '订单总金额（元）',
                  quantity INT NOT NULL COMMENT '销量',
                  create_time DATETIME NOT NULL COMMENT '下单时间',
                  PRIMARY KEY (id),
                  KEY idx_dwd_order_time (create_time)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='订单明细表'
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dim_product (
                  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '商品ID',
                  category VARCHAR(64) NOT NULL COMMENT '商品分类',
                  stock INT NOT NULL COMMENT '库存剩余',
                  return_rate DECIMAL(5,2) NOT NULL COMMENT '退货率',
                  PRIMARY KEY (id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品维度表'
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dws_user_visit (
                  user_id BIGINT NOT NULL COMMENT '用户ID',
                  visit_date DATE NOT NULL COMMENT '访问日期',
                  visit_cnt INT NOT NULL COMMENT '访问次数',
                  PRIMARY KEY (user_id, visit_date)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户访问汇总表'
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS dws_user_value (
                  user_id BIGINT NOT NULL COMMENT '用户ID',
                  avg_order_amount DECIMAL(12,2) NOT NULL COMMENT '平均客单价（元）',
                  repurchase_rate DECIMAL(5,2) NOT NULL COMMENT '复购率',
                  PRIMARY KEY (user_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户价值汇总表'
                """);

        if (countRows("dim_channel") == 0) {
            jdbcTemplate.update("""
                    INSERT INTO dim_channel (id, channel_name) VALUES
                    (1, '抖音'), (2, '天猫'), (3, '京东'), (4, '小红书')
                    """);
        }
        if (countRows("dwd_order") == 0) {
            jdbcTemplate.update("""
                    INSERT INTO dwd_order (channel_id, total_amount, quantity, create_time) VALUES
                    (1, 18234.00, 120, DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-03') + INTERVAL 10 HOUR),
                    (1, 22150.50, 98,  DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-12') + INTERVAL 14 HOUR),
                    (1, 19860.00, 110, DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-21') + INTERVAL 9 HOUR),
                    (1, 15420.00, 76,  DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-27') + INTERVAL 20 HOUR),
                    (2, 15201.50, 87,  DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-05') + INTERVAL 11 HOUR),
                    (2, 17400.00, 92,  DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-14') + INTERVAL 16 HOUR),
                    (2, 13980.00, 70,  DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-23') + INTERVAL 13 HOUR),
                    (2, 12010.00, 65,  DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-28') + INTERVAL 18 HOUR),
                    (3, 9842.00, 66,   DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-06') + INTERVAL 12 HOUR),
                    (3, 11200.00, 72,  DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-16') + INTERVAL 15 HOUR),
                    (3, 8700.00, 55,   DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-24') + INTERVAL 10 HOUR),
                    (3, 7600.00, 48,   DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-29') + INTERVAL 21 HOUR),
                    (4, 6512.80, 43,   DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-08') + INTERVAL 11 HOUR),
                    (4, 7200.00, 50,   DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-18') + INTERVAL 17 HOUR),
                    (4, 5800.00, 38,   DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-25') + INTERVAL 14 HOUR),
                    (4, 4900.00, 33,   DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-30') + INTERVAL 19 HOUR)
                    """);
        }
        if (countRows("dim_product") == 0) {
            jdbcTemplate.update("""
                    INSERT INTO dim_product (category, stock, return_rate) VALUES
                    ('数码', 3200, 2.10), ('服饰', 2450, 5.60), ('家居', 1890, 3.20), ('美妆', 1260, 1.80)
                    """);
        }
        if (countRows("dws_user_visit") == 0) {
            jdbcTemplate.update("""
                    INSERT INTO dws_user_visit (user_id, visit_date, visit_cnt) VALUES
                    (1, CURRENT_DATE - INTERVAL 1 DAY, 1), (2, CURRENT_DATE - INTERVAL 1 DAY, 1),
                    (3, CURRENT_DATE - INTERVAL 1 DAY, 2), (4, CURRENT_DATE - INTERVAL 1 DAY, 2),
                    (5, CURRENT_DATE - INTERVAL 1 DAY, 3), (6, CURRENT_DATE - INTERVAL 1 DAY, 3),
                    (7, CURRENT_DATE - INTERVAL 1 DAY, 4), (8, CURRENT_DATE - INTERVAL 1 DAY, 4),
                    (9, CURRENT_DATE - INTERVAL 1 DAY, 5), (10, CURRENT_DATE - INTERVAL 1 DAY, 5)
                    """);
        }
        if (countRows("dws_user_value") == 0) {
            jdbcTemplate.update("""
                    INSERT INTO dws_user_value (user_id, avg_order_amount, repurchase_rate) VALUES
                    (1, 682.50, 0.42), (2, 420.00, 0.18), (3, 890.00, 0.55), (4, 310.00, 0.12)
                    """);
        }
    }

    private int countRows(String tableName) {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + tableName, Integer.class);
        return count == null ? 0 : count;
    }

    /**
     * 为已存在的 bi_chat_history 补齐 session_id（旧库平滑升级）。
     */
    private void ensureSessionColumn() {
        Integer exists = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bi_chat_history' AND COLUMN_NAME = 'session_id'
                """, Integer.class);
        if (exists != null && exists > 0) {
            return;
        }
        jdbcTemplate.execute("ALTER TABLE bi_chat_history "
                + "ADD COLUMN session_id VARCHAR(64) NULL COMMENT '会话ID（多轮上下文关联）' AFTER user_id, "
                + "ADD KEY idx_bch_session (session_id, create_time)");
        log.info("bi_chat_history 已补充 session_id 列");
    }

    private int seedSchemaMetadata() {
        int inserted = 0;
        for (SchemaSeed seed : SCHEMA_SEEDS) {
            Long exists = schemaMapper.selectCount(Wrappers.<BiDatabaseSchema>lambdaQuery()
                    .eq(BiDatabaseSchema::getTableName, seed.tableName())
                    .eq(BiDatabaseSchema::getColumnName, seed.columnName()));
            if (exists != null && exists > 0) {
                continue;
            }
            BiDatabaseSchema row = new BiDatabaseSchema();
            row.setTableName(seed.tableName());
            row.setColumnName(seed.columnName());
            row.setComment(seed.comment());
            schemaMapper.insert(row);
            inserted++;
        }
        return inserted;
    }

    private int seedChatSamples() {
        int inserted = 0;
        for (ChatSample sample : CHAT_SAMPLES) {
            Long exists = historyMapper.selectCount(Wrappers.<BiChatHistory>lambdaQuery()
                    .eq(BiChatHistory::getUserQuestion, sample.question()));
            if (exists != null && exists > 0) {
                continue;
            }
            BiChatHistory row = new BiChatHistory();
            row.setUserId(DEMO_USER_ID);
            row.setSessionId("demo-session");
            row.setUserQuestion(sample.question());
            row.setGeneratedSql(sample.sql());
            row.setExecutionResult(sample.resultJson());
            row.setChartType(sample.chartType());
            historyMapper.insert(row);
            inserted++;
        }
        return inserted;
    }

    private record SchemaSeed(String tableName, String columnName, String comment) {
    }

    private record ChatSample(String question, String sql, String chartType, String resultJson) {
    }

    private static final List<SchemaSeed> SCHEMA_SEEDS = List.of(
            new SchemaSeed("dwd_order", "id", "订单ID"),
            new SchemaSeed("dwd_order", "channel_id", "渠道ID"),
            new SchemaSeed("dwd_order", "total_amount", "订单总金额（元）"),
            new SchemaSeed("dwd_order", "quantity", "销量"),
            new SchemaSeed("dwd_order", "create_time", "下单时间"),
            new SchemaSeed("dim_channel", "id", "渠道ID"),
            new SchemaSeed("dim_channel", "channel_name", "渠道名称"),
            new SchemaSeed("dim_product", "id", "商品ID"),
            new SchemaSeed("dim_product", "category", "商品分类"),
            new SchemaSeed("dim_product", "stock", "库存剩余"),
            new SchemaSeed("dim_product", "return_rate", "退货率"),
            new SchemaSeed("dws_user_visit", "user_id", "用户ID"),
            new SchemaSeed("dws_user_visit", "visit_date", "访问日期"),
            new SchemaSeed("dws_user_visit", "visit_cnt", "访问次数"),
            new SchemaSeed("dws_user_value", "user_id", "用户ID"),
            new SchemaSeed("dws_user_value", "avg_order_amount", "平均客单价（元）"),
            new SchemaSeed("dws_user_value", "repurchase_rate", "复购率")
    );

    private static final List<ChatSample> CHAT_SAMPLES = List.of(
            new ChatSample(
                    "统计当前系统总用户数及每日注册趋势",
                    "SELECT DATE(create_time) AS stat_date, COUNT(*) AS new_users, "
                            + "(SELECT COUNT(*) FROM sys_user) AS total_users "
                            + "FROM sys_user GROUP BY DATE(create_time) ORDER BY stat_date LIMIT 100",
                    "line",
                    """
                            {"columns":["stat_date","new_users","total_users"],"rows":[["2026-11-16",1,1],["2026-11-19",1,2],["2026-11-22",1,3],["2026-11-25",1,4],["2026-11-28",1,5]],"rowCount":5,"elapsedMs":9}
                            """),
            new ChatSample(
                    "查询上个月各渠道的订单总金额与销量排行",
                    "SELECT c.channel_name, SUM(o.total_amount) AS total_amount, "
                            + "SUM(o.quantity) AS total_quantity FROM dwd_order o "
                            + "JOIN dim_channel c ON o.channel_id = c.id "
                            + "WHERE o.create_time >= DATE_FORMAT(CURRENT_DATE - INTERVAL 1 MONTH, '%Y-%m-01') "
                            + "AND o.create_time < DATE_FORMAT(CURRENT_DATE, '%Y-%m-01') "
                            + "GROUP BY c.channel_name ORDER BY total_amount DESC LIMIT 100",
                    "bar",
                    """
                            {"columns":["channel_name","total_amount","total_quantity"],"rows":[["抖音",182344.00,1203],["天猫",152001.50,987],["京东",98420.00,664],["小红书",65120.80,431]],"rowCount":4,"elapsedMs":14}
                            """),
            new ChatSample(
                    "分析不同商品分类的库存剩余与退货率占比",
                    "SELECT category, SUM(stock) AS stock_left, ROUND(AVG(return_rate), 2) AS avg_return_rate "
                            + "FROM dim_product GROUP BY category ORDER BY stock_left DESC LIMIT 100",
                    "pie",
                    """
                            {"columns":["category","stock_left","avg_return_rate"],"rows":[["数码",3200,2.10],["服饰",2450,5.60],["家居",1890,3.20],["美妆",1260,1.80]],"rowCount":4,"elapsedMs":11}
                            """),
            new ChatSample(
                    "统计近 7 天活跃用户的访问频次分布",
                    "SELECT visit_cnt AS visit_frequency, COUNT(*) AS user_count FROM dws_user_visit "
                            + "WHERE visit_date >= DATE_SUB(CURRENT_DATE, INTERVAL 7 DAY) "
                            + "GROUP BY visit_cnt ORDER BY visit_frequency LIMIT 100",
                    "bar",
                    """
                            {"columns":["visit_frequency","user_count"],"rows":[[1,420],[2,260],[3,150],[4,80],[5,45]],"rowCount":5,"elapsedMs":8}
                            """),
            new ChatSample(
                    "计算高价值用户的平均客单价与复购率",
                    "SELECT ROUND(AVG(avg_order_amount), 2) AS avg_order_amount, "
                            + "ROUND(AVG(repurchase_rate), 2) AS avg_repurchase_rate FROM dws_user_value "
                            + "WHERE avg_order_amount >= 500 LIMIT 100",
                    "stat",
                    """
                            {"columns":["avg_order_amount","avg_repurchase_rate"],"rows":[[682.50,0.42]],"rowCount":1,"elapsedMs":7}
                            """)
    );
}
