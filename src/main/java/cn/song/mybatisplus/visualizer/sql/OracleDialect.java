package cn.song.mybatisplus.visualizer.sql;

import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.SqlValue;

import java.util.Set;

/**
 * Oracle 方言（12c+）：{@code OFFSET n ROWS FETCH NEXT m ROWS ONLY}。
 * UPSERT 无原生简洁形态（仅 MERGE INTO）→ null 降级纯 INSERT。
 */
public final class OracleDialect implements Dialect {

    public static final OracleDialect INSTANCE = new OracleDialect();

    private OracleDialect() {}

    @Override
    public String getName() {
        return "Oracle";
    }

    /** R36 判无（<b>显式声明</b>，非遗漏）：`BEGIN` 在 Oracle 是 PL/SQL 块起始而非事务语句，
     * SQL Reference 无 `BEGIN [TRANSACTION]` 形态——脚本里写 `BEGIN;` 必语法错误，
     * 故回放脚本不包裹、UI 禁用该选项（证据三档见 Dialect#getTransactionBegin）。 */
    @Override
    public String getTransactionBegin() {
        return null;
    }

    @Override
    public String renderLimit(LimitClause limit) {
        if (limit.getOffset() != null) {
            return "OFFSET " + Dialect.renderLimitValue(limit.getOffset()) + " ROWS FETCH NEXT " +
                    Dialect.renderLimitValue(limit.getCount()) + " ROWS ONLY";
        }
        return "FETCH FIRST " + Dialect.renderLimitValue(limit.getCount()) + " ROWS ONLY";
    }

    /**
     * T-OracleLimitShape 第二步：ROWNUM 包装通道（形态由 {@link OracleLimitShapeContext} 决定）。
     *
     * <p>形态取自 hibernate-core <b>5.6.4</b> {@code LimitHandler} 的实测产物（计划册 §一；探针
     * {@code tmp/oracle-limit-probe/} 可复跑）——<b>与真机同形</b>是这一步的唯一目的：</p>
     *
     * <table border=1><tr><th>档</th><th>5.6.4 产物（下方为本类输出，仅大小写/换行不同）</th></tr>
     * <tr><td>max only</td><td>{@code select * from ( <sql> ) where rownum <= ?}</td></tr>
     * <tr><td>offset + max</td><td>{@code select * from ( select row_.*, rownum rownum_ from ( <sql> ) row_ where rownum <= ? ) where rownum_ > ?}</td></tr></table>
     *
     * <p><b>字面量内联、非字面量 {@code ?}</b>（与 {@code Pageable}/{@code page} 的占位口径一致，见 {@code renderLimitValue}）：
     * 双层包装的内层界是 Hibernate 的 {@code offset + max}（{@code bindLimitParameters} 先绑合成值、再绑 offset）——
     * 两个实参都是字面量时直接算成 {@code rownum <= 20}，任一是占位符时输出 {@code ?}（参数行按 {@code ?} 出现序对齐，
     * 「内层 {@code ?} 实为 offset+count」这一差异已在计划册 §七 登记，<b>不假装与真机逐字一致</b>）。</p>
     *
     * <p>{@code offset} 缺省或字面量 ≤ 0 → 单层（Hibernate 的 {@code RowSelection#getFirstRow() > 0} 判据）；
     * 占位符 offset 判不出正负 → 双层（否则 {@code ?} 个数与上游登记的参数对不上）。</p>
     */
    @Override
    public String renderWrappedLimit(String sql, LimitClause limit, String separator) {
        if (!OracleLimitShapeContext.current().usesRownumWrapper()) return null;
        SqlValue offsetValue = limit.getOffset();
        Long offsetLiteral = null;
        if (offsetValue instanceof SqlValue.Literal literal) {
            try { offsetLiteral = Long.parseLong(literal.getRaw().trim()); } catch (NumberFormatException ignored) { }
        }
        if (offsetValue == null || (offsetLiteral != null && offsetLiteral <= 0)) {
            return "SELECT * FROM (" + separator + sql + separator + ") WHERE ROWNUM <= "
                    + Dialect.renderLimitValue(limit.getCount());
        }
        String inclusiveBound;
        if (offsetLiteral == null) {
            inclusiveBound = "?"; // 占位符 offset：内层界是 offset+count，静态不可算
        } else {
            Long countLiteral = null;
            if (limit.getCount() instanceof SqlValue.Literal literal) {
                try { countLiteral = Long.parseLong(literal.getRaw().trim()); } catch (NumberFormatException ignored) { }
            }
            inclusiveBound = countLiteral != null ? String.valueOf(offsetLiteral + countLiteral) : "?";
        }
        return "SELECT * FROM (" + separator + "SELECT row_.*, ROWNUM rownum_ FROM (" + separator + sql + separator + ") row_"
                + " WHERE ROWNUM <= " + inclusiveBound + separator + ") WHERE rownum_ > " + Dialect.renderLimitValue(offsetValue);
    }

    @Override
    public String quoteIdentifier(String identifier) {
        return "\"" + identifier + "\"";
    }

    @Override
    public Set<Character> getIdentifierQuotes() {
        return Set.of('"');
    }

    /**
     * O-42 的「含小写字母即加引号」规则自 O-51 起由接口按族实现（{@link Dialect#quoteIfNeeded}），
     * 本类<b>不再覆写</b>该方法——只声明族归属，判据落在 {@link IdentifierFolding#UPPER} 分支。
     *
     * <p>真库依据（Oracle Free 23 / FREEPDB1，DBX MCP 实测）：</p>
     * <ul>
     *   <li>{@code SELECT COUNT(*) FROM dbx_test.issue_new} → {@code ORA-00942: table or view
     *       "DBX_TEST"."ISSUE_NEW" does not exist}（裸写折叠成大写，命不中以引号创建的小写表）；</li>
     *   <li>{@code SELECT COUNT(*) FROM dbx_test."issue_new"} → 成功（100 行）；</li>
     *   <li>{@code SELECT COUNT(*) FROM dual} → 1，{@code FROM "dual"} → {@code ORA-00942}
     *       （裸写折叠为 DUAL）。</li>
     * </ul>
     */
    @Override
    public IdentifierFolding getIdentifierFolding() {
        return IdentifierFolding.UPPER;
    }

    @Override
    public Set<String> getReservedWords() {
        return SqlKeywords.ORACLE_RESERVED;
    }
}
