package cn.song.mybatisplus.visualizer.model;

import java.util.List;
import java.util.Objects;
/**
 * DELETE 语句模型（F-10，LambdaDeleteWrapper 转换产物）。
 *
 * @param table          目标表信息
 * @param conditions     WHERE 条件（为空表示全表删除，UI 层需红色警示）
 * @param deleteTargets  删除目标表别名列表（T-M21-08：DeleteJoinWrapper 的 delete(Class...)/delete(String...)/
 *                       deleteAll() 控制删除哪些表，如 listOf("t", "t1") → DELETE t, t1 FROM ...；空列表走既有
 *                       DELETE FROM 表名 形态，单表删除不受影响）
 * @param tableAlias     主表别名（T-M21-08：DeleteJoinWrapper 渲染 DELETE t FROM 表名 t，FROM 后带主表别名；
 *                       单表删除为 null）
 * @param joins          联表子句（T-M21-08：DeleteJoinWrapper 渲染于 FROM 之后、WHERE 之前）
 * @param limit          尾段（O-8 缺陷 C，T-StrWrapperDeleteWhere）：删除 wrapper 上 `last("LIMIT n")` 的
 *                       parseLimit 产物——MP 语义 MySQL `DELETE ... LIMIT n`；渲染与否由方言
 *                       （{@link cn.song.mybatisplus.visualizer.sql.Dialect#supportsDeleteLimit}）决定，
 *                       不支持的方言静默省略（与分页方言策略一致）
 * @param rawTail 语句尾部原生透传（D297）：删除 wrapper 上 {@code last("AND version = 1")} 等非 limit 形态，
 *              原样追加到 WHERE 之后——MP 的 DELETE 模板同样拼 {@code LAST_SQL_SEGMENT}
 *              （{@code AbstractMethod.java:249}），此前删除族只留红字、尾缀整条不渲染。
 *              与 {@link #limit} 互斥（MP 的 lastSql 是单槽，末条为 limit 形态时本字段为 null）
 * @param rawTailParams {@code rawTail} 中占位符 {@code ?} 的来源（按出现顺序）：渲染点按序登记进参数表
 * @param unknownMethods D278 缺口 C：解析期未识别的链方法名。DELETE 少条件的面比 WHERE 缺失更危险
 *              （{@code DELETE FROM t} 无 WHERE 直接清表），必须可见。默认空表，既有构造点零改动。
 */
public final class DeleteStatement extends SqlStatement {
    private final TableInfo table;
    private final List<Condition> conditions;
    private final List<String> deleteTargets;
    private final String tableAlias;
    private final List<JoinClause> joins;
    private final LimitClause limit;
    /**
     * D297：语句尾部原生透传——删除 wrapper 上 {@code last("AND version = 1")} 等非 limit 形态，
     * 原样追加到 WHERE 之后（MP 的 DELETE 模板同样拼 LAST_SQL_SEGMENT，AbstractMethod.java:249）。
     * 与 limit 互斥（MP 的 lastSql 是单槽，末条为 limit 形态时本字段为 null）。
     */
    private final String rawTail;
    /** D297：rawTail 中占位符 {@code ?} 的来源（按出现顺序）：渲染点按序登记进参数表。 */
    private final List<String> rawTailParams;
    /** D278 缺口 C：解析期未识别的链方法名。DELETE 少条件的面比 WHERE 缺失更危险（清表）。 */
    private final List<String> unknownMethods;

    public DeleteStatement(TableInfo table, List<Condition> conditions, List<String> deleteTargets, String tableAlias,
                           List<JoinClause> joins) {
        this(table, conditions, deleteTargets, tableAlias, joins, null);
    }

    public DeleteStatement(TableInfo table, List<Condition> conditions, List<String> deleteTargets, String tableAlias,
                           List<JoinClause> joins, LimitClause limit) {
        this(table, conditions, deleteTargets, tableAlias, joins, limit, null, List.of(), List.of());
    }

    /** D297 + D278 缺口 C 主构造（master 侧末位追加默认参数，既有构造点零改动）。 */
    public DeleteStatement(TableInfo table, List<Condition> conditions, List<String> deleteTargets, String tableAlias,
                           List<JoinClause> joins, LimitClause limit, String rawTail, List<String> rawTailParams,
                           List<String> unknownMethods) {
        this.table = table;
        this.conditions = conditions;
        this.deleteTargets = deleteTargets;
        this.tableAlias = tableAlias;
        this.joins = joins;
        this.limit = limit;
        this.rawTail = rawTail;
        this.rawTailParams = rawTailParams == null ? List.of() : List.copyOf(rawTailParams);
        this.unknownMethods = unknownMethods == null ? List.of() : List.copyOf(unknownMethods);
    }

    public DeleteStatement(TableInfo table) {
        this(table, List.of(), List.of(), null, List.of(), null);
    }

    public DeleteStatement(TableInfo table,
                           List<Condition> conditions) {
        this(table, conditions, List.of(), null, List.of(), null);
    }

    @Override
    public TableInfo getTable() {
        return table;
    }

    @Override
    public List<Condition> getConditions() {
        return conditions;
    }

    public List<String> getDeleteTargets() {
        return deleteTargets;
    }

    public String getTableAlias() {
        return tableAlias;
    }

    public List<JoinClause> getJoins() {
        return joins;
    }

    public LimitClause getLimit() {
        return limit;
    }

    public String getRawTail() {
        return rawTail;
    }

    public List<String> getRawTailParams() {
        return rawTailParams;
    }

    @Override
    public List<String> getUnknownMethods() {
        return unknownMethods;
    }

    public DeleteStatement copy(TableInfo table, List<Condition> conditions, List<String> deleteTargets,
                                String tableAlias, List<JoinClause> joins) {
        return new DeleteStatement(table, conditions, deleteTargets, tableAlias, joins, limit, rawTail, rawTailParams, unknownMethods);
    }

    public DeleteStatement copy(TableInfo table, List<Condition> conditions, List<String> deleteTargets,
                                String tableAlias, List<JoinClause> joins, LimitClause limit) {
        return new DeleteStatement(table, conditions, deleteTargets, tableAlias, joins, limit, rawTail,
                rawTailParams, unknownMethods);
    }

    /** D297/D278：全字段 copy（带 rawTail/rawTailParams/unknownMethods）。 */
    public DeleteStatement copy(TableInfo table, List<Condition> conditions, List<String> deleteTargets,
                                String tableAlias, List<JoinClause> joins, LimitClause limit, String rawTail,
                                List<String> rawTailParams, List<String> unknownMethods) {
        return new DeleteStatement(table, conditions, deleteTargets, tableAlias, joins, limit, rawTail,
                rawTailParams, unknownMethods);
    }

    public DeleteStatement copy(List<Condition> conditions) {
        return new DeleteStatement(table, conditions, deleteTargets, tableAlias, joins, limit, rawTail, rawTailParams, unknownMethods);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DeleteStatement)) {
            return false;
        }
        DeleteStatement that = (DeleteStatement) o;
        return Objects.equals(table, that.table)
                && Objects.equals(conditions, that.conditions)
                && Objects.equals(deleteTargets, that.deleteTargets)
                && Objects.equals(tableAlias, that.tableAlias)
                && Objects.equals(joins, that.joins)
                && Objects.equals(limit, that.limit)
                && Objects.equals(rawTail, that.rawTail)
                && Objects.equals(rawTailParams, that.rawTailParams)
                && Objects.equals(unknownMethods, that.unknownMethods);
    }

    @Override
    public int hashCode() {
        return Objects.hash(table, conditions, deleteTargets, tableAlias, joins, limit,
                rawTail, rawTailParams, unknownMethods);
    }

    @Override
    public String toString() {
        return "DeleteStatement(table=" + table + ", conditions=" + conditions + ", deleteTargets=" + deleteTargets
                + ", tableAlias=" + tableAlias + ", joins=" + joins + ", limit=" + limit
                + ", rawTail=" + rawTail + ", rawTailParams=" + rawTailParams
                + ", unknownMethods=" + unknownMethods + ")";
    }
}
