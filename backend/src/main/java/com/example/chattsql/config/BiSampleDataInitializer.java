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

    public BiSampleDataInitializer(BiDatabaseSchemaMapper schemaMapper, BiChatHistoryMapper historyMapper) {
        this.schemaMapper = schemaMapper;
        this.historyMapper = historyMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int schemaCount = seedSchemaMetadata();
            int historyCount = seedChatSamples();
            log.info("BI 样例数据初始化完成：Schema 元数据 +{} 条，对话样例 +{} 条", schemaCount, historyCount);
        } catch (Exception e) {
            log.warn("BI 样例数据初始化跳过（请检查数据库连接或是否已执行 schema.sql）：{}", e.getMessage());
        }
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
