package cn.song.mybatisplus.visualizer.converter.jpa;

import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsEntry;
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind;
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsPage;
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel;
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOp;
import cn.song.mybatisplus.visualizer.sql.Dialect;

import java.util.ArrayList;
import java.util.List;

/**
 * Map 参数查询 → 读语句模型（T-MSW 车道 B，契约 §3.4）。
 *
 * <ul>
 *   <li>{@link MapParamsKind#SELECT} → {@code SELECT} 全列 + WHERE/ORDER BY/GROUP BY</li>
 *   <li>{@link MapParamsKind#COUNT} → {@code SELECT COUNT(*)}（同 WHERE 等子句）</li>
 *   <li>{@link MapParamsKind#PAGE} → 同 SELECT，并只生成 {@link LimitClause} 模型（不拼方言 SQL，
 *       方言分页由 {@code SqlGenerator} 经 {@code Dialect.appendOrWrapLimit} 负责，含 Oracle 包装形态）</li>
 *   <li>{@link MapParamsKind#DELETE} / {@link MapParamsKind#UPDATE} → 返回 null + 说明，写语句归
 *       {@code MapParamsWriteConverter}（车道 C）</li>
 * </ul>
 *
 * <p>降级口径：
 * <ul>
 *   <li>{@code model.unresolved=true} → {@code Conversion(null, listOf(reason))}（路由层只提示、不出 SQL）</li>
 *   <li>{@code model.unresolvedReason} 非空但 {@code unresolved=false} → 作为警告并入
 *       {@code Conversion.warnings}（见 {@code MapParamsQueryModel.unresolvedReason} 的语义约定）</li>
 *   <li>无 WHERE 条件 → 仍出全表 SELECT，附加「无 WHERE 条件」警告</li>
 * </ul>
 *
 * <p>Kotlin→Java：master 侧为 {@code object} + 嵌套 {@code data class Conversion}，
 * 此处译为 final class + static，Conversion 译为静态嵌套 final 类。
 */
public final class MapParamsConverter {

    private MapParamsConverter() {
    }

    /** 转换产物。 */
    public static final class Conversion {
        private final SqlStatement statement;
        private final List<String> warnings;

        public Conversion(SqlStatement statement, List<String> warnings) {
            this.statement = statement;
            this.warnings = warnings;
        }

        /** 语句模型；null = 不出 SQL（阻断性降级，或写语句种类）。 */
        public SqlStatement getStatement() {
            return statement;
        }

        /** 降级/跳过说明（面板红字来源）。 */
        public List<String> getWarnings() {
            return warnings;
        }
    }

    /**
     * 转换模型为读语句。
     *
     * @param model   定位器输出的中间模型
     * @param table   实体表信息（列名映射来源）
     * @param dialect 目标方言（本转换器只产模型，方言在渲染层生效；参数保留以固定跨车道签名）
     */
    /** Kotlin 默认参数等价重载：dialect 缺省 null（master 同形）。 */
    public static Conversion convert(MapParamsQueryModel model, TableInfo table) {
        return convert(model, table, null);
    }

    public static Conversion convert(MapParamsQueryModel model, TableInfo table, Dialect dialect) {
        if (model.isUnresolved()) {
            return new Conversion(null,
                List.of(model.getUnresolvedReason() != null ? model.getUnresolvedReason() : "Map 实参的键/值不可静态解析"));
        }

        List<String> warnings = new ArrayList<>();
        if (model.getUnresolvedReason() != null) {
            warnings.add(model.getUnresolvedReason());
        }

        MapParamsConditionBuilder.Result built =
            MapParamsConditionBuilder.build(buildEntries(model), table, dialect);
        warnings.addAll(built.getWarnings());

        if (model.getKind() == MapParamsKind.DELETE || model.getKind() == MapParamsKind.UPDATE) {
            warnings.add("写语句（DELETE/UPDATE）由 MapParamsWriteConverter 生成，读转换器不出 SQL");
            return new Conversion(null, warnings);
        }

        if (built.getConditions().isEmpty()) {
            warnings.add("无 WHERE 条件：本次预览为全表查询");
        }

        LimitClause limit = model.getKind() == MapParamsKind.PAGE ? pageLimit(model.getPage(), warnings) : null;
        SelectStatement statement = new SelectStatement(
            table,
            selectColumns(model.getKind()),
            null,
            List.of(),
            false,
            built.getConditions(),
            built.getGroupBy(),
            null,
            built.getOrderBy(),
            limit,
            null, null, null, null,
            null, null, null, null
        );
        return new Conversion(statement, warnings);
    }

    // ------------------------------------------------------------------
    // SELECT 列
    // ------------------------------------------------------------------

    /** SELECT 列表：COUNT 走 {@code COUNT(*)}，其余空表 = 全列（生成器展开）。 */
    private static List<ColumnRef> selectColumns(MapParamsKind kind) {
        if (kind == MapParamsKind.COUNT) {
            return List.of(new ColumnRef(null, "*", null, "COUNT"));
        }
        return List.of();
    }

    // ------------------------------------------------------------------
    // 条件条目的来源合并
    // ------------------------------------------------------------------

    /**
     * 汇总所有条件条目：{@code MapParamsQueryModel.whereEntries} + 排序项 + 分组项。
     *
     * <p>{@code Sort} 实参（{@code MapParamsQueryModel.orderBy}）与非 Map 来源的分组列
     * （{@code MapParamsQueryModel.groupBy}）被折叠成 ASC/DESC/GROUP_BY 伪条目，好处是
     * 列名解析与警告只在一处（{@link MapParamsConditionBuilder}），不会出现两套解析口径分叉。
     * 排序顺序：键值对里的 {@code _orderBy} 在前，{@code Sort} 实参追加在后。
     */
    private static List<MapParamsEntry> buildEntries(MapParamsQueryModel model) {
        if (model.getOrderBy().isEmpty() && model.getGroupBy().isEmpty()) {
            return model.getWhereEntries();
        }
        List<MapParamsEntry> entries = new ArrayList<>();
        entries.addAll(model.getWhereEntries());
        for (MapParamsOrder_ order : asOrders(model)) {
            entries.add(new MapParamsEntry(
                order.propertyPath(),
                order.propertyPath(),
                order.asc() ? MapSuffixOp.ASC : MapSuffixOp.DESC,
                List.of()
            ));
        }
        for (String property : model.getGroupBy()) {
            entries.add(new MapParamsEntry(
                property,
                property,
                MapSuffixOp.GROUP_BY,
                List.of()
            ));
        }
        return entries;
    }

    private record MapParamsOrder_(String propertyPath, boolean asc) {
    }

    private static List<MapParamsOrder_> asOrders(MapParamsQueryModel model) {
        List<MapParamsOrder_> out = new ArrayList<>();
        if (model.getOrderBy() != null) {
            for (cn.song.mybatisplus.visualizer.psi.jpa.MapParamsOrder o : model.getOrderBy()) {
                out.add(new MapParamsOrder_(o.getPropertyPath(), o.isAsc()));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 分页
    // ------------------------------------------------------------------

    /**
     * 分页参数 → {@link LimitClause}（Spring Data 语义：{@code page} 零基，{@code size} 每页条数）。
     *
     * <p>{@code offset = page * size}；{@code page=0} 时省略 OFFSET（{@code LIMIT size} 与
     * {@code LIMIT size OFFSET 0} 等价，前者更贴近人工书写形态）。{@code size} 缺失 → 不生成 LIMIT + warning。
     */
    private static LimitClause pageLimit(MapParamsPage page, List<String> warnings) {
        Integer size = page != null ? page.getSize() : null;
        if (size == null) {
            warnings.add("分页参数缺 size：未生成 LIMIT");
            return null;
        }
        Integer pageNo = page.getPage();
        SqlValue offset = (pageNo != null && pageNo > 0)
            ? new SqlValue.Literal(String.valueOf((long) pageNo * size))
            : null;
        return new LimitClause(offset, new SqlValue.Literal(String.valueOf(size)));
    }
}
