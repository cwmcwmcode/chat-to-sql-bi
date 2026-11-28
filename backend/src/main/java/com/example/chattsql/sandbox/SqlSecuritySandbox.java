package com.example.chattsql.sandbox;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.update.Update;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * SQL 安全静态沙箱：基于 JSqlParser 的 AST 白名单校验。
 *
 * <p>安全策略（对应 PRD HR-01 ~ HR-03）：
 * <ol>
 *   <li>语句类型白名单：仅允许 {@link Select}，DELETE / UPDATE / DROP / TRUNCATE / INSERT 等一律拦截；</li>
 *   <li>多语句拦截：借助 AST 语句数量判断是否被分号截断拼接，命中即整体拒绝；</li>
 *   <li>LIMIT 兜底：无 LIMIT 时挂载 {@code LIMIT 100}，已有数值型 LIMIT 且大于 100 时改写为 100。</li>
 * </ol>
 *
 * <p>注意：放行时返回的是 AST 重新序列化后的 SQL，注释与尾部分号会被丢弃，
 * 从而避免"AST 只校验首句、实际执行仍带残留片段"的时间差攻击。</p>
 */
@Component
public class SqlSecuritySandbox {

    /** 单次查询允许返回的最大行数（PRD HR-03）。 */
    public static final int MAX_ROWS = 100;

    /**
     * 校验并规整 SQL。
     *
     * <p>实现上以"返回拦截状态"而非抛出异常的方式表达拒绝，原因是阶段二测试契约
     * 要求调用方拿到 {@code safe=false} 与拒绝原因以便审计记录；异常仅用于不可恢复的程序错误。</p>
     *
     * @param sql 待校验的原始 SQL
     * @return 校验结果，永不为 {@code null}
     */
    public SqlCheckResult check(String sql) {
        if (sql == null || sql.isBlank()) {
            return SqlCheckResult.rejected("SQL 为空，拒绝执行");
        }

        final Statements statements;
        try {
            statements = CCJSqlParserUtil.parseStatements(sql);
        } catch (JSQLParserException e) {
            return SqlCheckResult.rejected("SQL 解析失败：" + e.getMessage());
        }

        List<Statement> statementList = statements;
        if (statementList == null || statementList.isEmpty()) {
            return SqlCheckResult.rejected("未解析到有效 SQL 语句");
        }

        // 规则二：分号拼接的多语句攻击，哪怕第一条是合法 SELECT 也整体拒绝
        if (statementList.size() > 1) {
            return SqlCheckResult.rejected(
                    "检测到分号拼接的多语句（共 " + statementList.size() + " 条），已整体拦截");
        }

        Statement statement = statementList.get(0);

        // 规则一：AST 类型白名单，只放行纯查询语句
        if (!(statement instanceof Select select)) {
            return SqlCheckResult.rejected(
                    "仅允许 SELECT 查询语句，检测到非法语句类型：" + statement.getClass().getSimpleName());
        }

        // 规则三：LIMIT 兜底，防止无分页查询拖垮数据源
        applyLimitGuard(select);

        return SqlCheckResult.allowed(select.toString());
    }

    /**
     * 校验并返回最终可执行 SQL（拦截时抛出异常）。
     *
     * @param sql 待校验的原始 SQL
     * @return 已追加 / 收敛 LIMIT 的最终 SQL
     * @throws SecurityException 语句不安全时抛出，消息即拒绝原因
     */
    public String checkAndModifySql(String sql) {
        SqlCheckResult result = check(sql);
        if (!result.safe()) {
            throw new SecurityException(result.rejectReason());
        }
        return result.finalSql();
    }

    /**
     * 管理员授权后的写操作校验：仅允许单条 INSERT / UPDATE / DELETE。
     *
     * <p>DROP / TRUNCATE / ALTER / GRANT 等高危 DDL 即使授权也一律拒绝。</p>
     *
     * @param sql 待执行的写 SQL
     * @return AST 重新序列化后的 SQL
     * @throws SecurityException 非授权白名单语句时抛出
     */
    public String checkAuthorizedWrite(String sql) {
        try {
            Statements statements = CCJSqlParserUtil.parseStatements(sql);
            if (statements.size() != 1) {
                throw new SecurityException("授权执行仅允许单条语句");
            }
            Statement statement = statements.get(0);
            boolean allowed = statement instanceof Insert
                    || statement instanceof Update
                    || statement instanceof Delete;
            if (!allowed) {
                throw new SecurityException("授权白名单仅允许 INSERT / UPDATE / DELETE，"
                        + "实际类型：" + statement.getClass().getSimpleName());
            }
            return statement.toString();
        } catch (JSQLParserException e) {
            throw new SecurityException("SQL 解析失败，无法授权执行：" + e.getMessage());
        }
    }

    /**
     * 为查询挂载或收敛 LIMIT。
     *
     * @param select 已确认类型的查询语句
     */
    private void applyLimitGuard(Select select) {
        Limit limit = select.getLimit();
        if (limit == null) {
            select.setLimit(new Limit().withRowCount(new LongValue(MAX_ROWS)));
            return;
        }

        Expression rowCount = limit.getRowCount();
        if (rowCount instanceof LongValue longValue && longValue.getValue() > MAX_ROWS) {
            longValue.setValue(MAX_ROWS);
        }
    }

    /**
     * 校验结果。
     *
     * @param safe         是否安全放行
     * @param finalSql     放行时返回的最终 SQL（已追加 LIMIT 兜底）；拒绝时为 null
     * @param rejectReason 拒绝原因；放行时为 null
     */
    public record SqlCheckResult(boolean safe, String finalSql, String rejectReason) {

        public static SqlCheckResult allowed(String finalSql) {
            return new SqlCheckResult(true, finalSql, null);
        }

        public static SqlCheckResult rejected(String rejectReason) {
            return new SqlCheckResult(false, null, rejectReason);
        }
    }
}
