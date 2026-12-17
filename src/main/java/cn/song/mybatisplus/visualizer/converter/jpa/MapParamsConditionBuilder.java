package cn.song.mybatisplus.visualizer.converter.jpa;

import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.LikePosition;
import cn.song.mybatisplus.visualizer.model.OrderByItem;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsEntry;
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOp;
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOperator;
import cn.song.mybatisplus.visualizer.sql.Dialect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Map 参数键值对 → WHERE 条件 / ORDER BY / GROUP BY（T-MSW 车道 B，契约 §3.3）。
 *
 * <p>后缀算子语义（逐一实现，不得增删）：
 * <table summary="后缀算子语义">
 * <tr><td>EQ</td><td>{@code Simple(col, "=", v)}</td></tr>
 * <tr><td>NE</td><td>{@code Simple(col, "<>", v)}</td></tr>
 * <tr><td>GT / GE / LT / LE</td><td>{@code Simple(col, ">", ">=", "<", "<=", v)}</td></tr>
 * <tr><td>LIKE</td><td>{@code Like(col, false, v, ANYWHERE)}</td></tr>
 * <tr><td>LIKE_LEFT</td><td>{@code Like(col, false, v, LEFT)}（{@code %v}）</td></tr>
 * <tr><td>LIKE_RIGHT</td><td>{@code Like(col, false, v, RIGHT)}（{@code v%}）</td></tr>
 * <tr><td>LIKE_EXACT</td><td>{@code Like(col, false, v, NONE)}</td></tr>
 * <tr><td>NOT_LIKE</td><td>{@code Like(col, true, v, ANYWHERE)}</td></tr>
 * <tr><td>IN</td><td>{@code In(col, false, values)}；空 → {@code Raw("1 = 0")} + warning</td></tr>
 * <tr><td>NOT_IN</td><td>{@code In(col, true, values)}；空 → {@code Raw("1 = 1")} + warning</td></tr>
 * <tr><td>IS_NULL / IS_NOT_NULL</td><td>{@code Unary(col, "IS NULL" / "IS NOT NULL")}</td></tr>
 * <tr><td>BETWEEN / NOT_BETWEEN</td><td>{@code Between(col, negated, v0, v1)}；值数≠2 → warning + 跳过</td></tr>
 * <tr><td>ORDER_BY / ASC / DESC</td><td>进 {@link Result#getOrderBy()}，不进 conditions</td></tr>
 * <tr><td>GROUP_BY</td><td>进 {@link Result#getGroupBy()}，不进 conditions</td></tr>
 * <tr><td>op=null（未知后缀）</td><td>warning「不支持的后缀: xxx」+ 跳过</td></tr>
 * <tr><td>单值算子无值 / null 字面量</td><td>跳过 + warning</td></tr>
 * </table>
 *
 * <p>列名解析：{@code table.columns} 按 {@code columnName} 大小写不敏感匹配属性路径 → 再按
 * {@code fieldName} 匹配（Map 键常写驼峰实体字段名，契约只写了 columnName 一轨，这是显式补强）
 * → 取路径最后一段（{@code user.name} → {@code name}）重试 → 仍失败则原样用最后一段作列名 + warning。
 *
 * <p>嵌套路径（T-JpaGenericCoreMapParams T4，对齐用户 {@code CoreCurdService} 的 key 口径）：
 * <ul>
 *   <li>{@code -} 是关联路径分隔符（用户 {@code split(name, "-")}）：{@code user-name} 与
 *       {@code user.name} 同义，先整段（{@code user.name}）试匹配、再退末段（{@code name}）。
 *       本版只解析列名、不展开 join，故命中后补一条 warning 说明 join 未展开
 *       （避免用户以为拿到了关联表的限定列）；</li>
 *   <li>首段之后的段以 {@code MM} 开头是多对多 {@code root.joinSet(...)} 语义
 *       （{@code roles-MMname} / {@code roles-MM-name}）：join 展开不在本版能力面，不猜 SQL——
 *       整条条件跳过 + warning「多对多 joinSet 暂不支持静态还原: &lt;rawKey&gt;」。</li>
 * </ul>
 *
 * <p>{@link Dialect} 目前不参与条件构建（列名/值都由模型层给出，标识符引用与分页由
 * {@code SqlGenerator} 按方言负责）；参数保留以固定跨车道签名。
 *
 * <p>Kotlin→Java：master 侧为 {@code object}，此处译为 final class + static；嵌套
 * {@code data class Result} → 静态嵌套 final 类（携带 getter），私有 {@code ColumnResolution} → 静态嵌套类。
 */
public final class MapParamsConditionBuilder {

    private MapParamsConditionBuilder() {
    }

    /**
     * 构建产物。
     */
    public static final class Result {
        private final List<Condition> conditions;
        private final List<OrderByItem> orderBy;
        private final List<ColumnRef> groupBy;
        private final List<String> warnings;

        public Result(List<Condition> conditions, List<OrderByItem> orderBy,
                      List<ColumnRef> groupBy, List<String> warnings) {
            this.conditions = conditions;
            this.orderBy = orderBy;
            this.groupBy = groupBy;
            this.warnings = warnings;
        }

        /** WHERE 条件（顶层 AND 连接；顺序与键值对顺序一致）。 */
        public List<Condition> getConditions() {
            return conditions;
        }

        /** ORDER BY 项（来自 ORDER_BY / ASC / DESC 键）。 */
        public List<OrderByItem> getOrderBy() {
            return orderBy;
        }

        /** GROUP BY 列（来自 GROUP_BY 键）。 */
        public List<ColumnRef> getGroupBy() {
            return groupBy;
        }

        /** 降级/跳过说明（面板红字来源）。 */
        public List<String> getWarnings() {
            return warnings;
        }
    }

    /** 列名解析结果。 */
    private static final class ColumnResolution {
        final String columnName;
        final boolean unmatched;
        final List<String> warnings;

        ColumnResolution(String columnName, boolean unmatched) {
            this(columnName, unmatched, List.of());
        }

        ColumnResolution(String columnName, boolean unmatched, List<String> warnings) {
            this.columnName = columnName;
            this.unmatched = unmatched;
            this.warnings = warnings;
        }
    }

    /** 用户 {@code CoreCurdService} 的嵌套关联分隔符：{@code user-name} 等价 {@code user.name}（{@code split(name, "-")}）。 */
    private static final char NESTED_SEPARATOR = '-';

    /** 用户 {@code CoreCurdService.MANY_TO_MANY_SPLIT}：嵌套段以它开头即 {@code root.joinSet(...)}。 */
    private static final String MANY_TO_MANY_PREFIX = "MM";

    /** 双向后缀名 → 符号的映射（{@code <>} 与 {@code !=} 取 {@code <>}，与契约表一致）。 */
    private static final Map<MapSuffixOp, String> COMPARISON_OPS;

    static {
        Map<MapSuffixOp, String> ops = new LinkedHashMap<>();
        ops.put(MapSuffixOp.EQ, "=");
        ops.put(MapSuffixOp.NE, "<>");
        ops.put(MapSuffixOp.GT, ">");
        ops.put(MapSuffixOp.GE, ">=");
        ops.put(MapSuffixOp.LT, "<");
        ops.put(MapSuffixOp.LE, "<=");
        COMPARISON_OPS = ops;
    }

    /** LIKE 家族（{@link MapSuffixOperator#likePosition} 提供位置语义）。 */
    private static final Set<MapSuffixOp> LIKE_OPS = Set.of(
        MapSuffixOp.LIKE, MapSuffixOp.LIKE_LEFT, MapSuffixOp.LIKE_RIGHT, MapSuffixOp.LIKE_EXACT, MapSuffixOp.NOT_LIKE
    );

    /** 排序类算子（进 orderBy，不进 conditions）。 */
    private static final Set<MapSuffixOp> ORDER_OPS = Set.of(
        MapSuffixOp.ORDER_BY, MapSuffixOp.ASC, MapSuffixOp.DESC
    );

    /**
     * 构建条件/排序/分组。
     *
     * @param entries 键值对条目（{@code MapParamsQueryModel.whereEntries}）
     * @param table   实体表信息（列名映射来源）
     * @param dialect 目标方言（当前不参与，见类注释）
     */
    /** Kotlin 默认参数等价重载：dialect 缺省 null（master 同形）。 */
    public static Result build(List<MapParamsEntry> entries, TableInfo table) {
        return build(entries, table, null);
    }

    public static Result build(List<MapParamsEntry> entries, TableInfo table, Dialect dialect) {
        List<Condition> conditions = new ArrayList<>();
        List<OrderByItem> orderBy = new ArrayList<>();
        List<ColumnRef> groupBy = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        for (MapParamsEntry entry : entries) {
            MapSuffixOp op = entry.getOp();
            if (op == null) {
                warnings.add("不支持的后缀: "
                    + (entry.getUnsupportedSuffix() != null ? entry.getUnsupportedSuffix() : entry.getRawKey()));
                continue;
            }
            // 多对多 joinSet（用户 `root.joinSet(...)` 语义）：静态无从还原 join，不猜 SQL → 整条跳过
            if (isManyToManyPath(entry.getPropertyPath())) {
                warnings.add("多对多 joinSet 暂不支持静态还原: " + entry.getRawKey());
                continue;
            }
            ColumnResolution resolution = resolveColumn(entry.getPropertyPath(), table);
            warnings.addAll(resolution.warnings);
            if (resolution.unmatched) {
                warnings.add("列名未在实体中匹配到，按原样使用: " + resolution.columnName + "（键 " + entry.getRawKey() + "）");
            }
            ColumnRef column = new ColumnRef(resolution.columnName);

            if (COMPARISON_OPS.containsKey(op)) {
                SqlValue value = singleValue(entry, warnings);
                if (value == null) {
                    continue;
                }
                conditions.add(new Condition.Simple(column, COMPARISON_OPS.get(op), value, null));
            } else if (LIKE_OPS.contains(op)) {
                SqlValue value = singleValue(entry, warnings);
                if (value == null) {
                    continue;
                }
                LikePosition position = MapSuffixOperator.likePosition(op) != null
                    ? MapSuffixOperator.likePosition(op) : LikePosition.ANYWHERE;
                conditions.add(new Condition.Like(column, op == MapSuffixOp.NOT_LIKE, value, position, null));
            } else if (op == MapSuffixOp.IN || op == MapSuffixOp.NOT_IN) {
                if (entry.getValues().isEmpty()) {
                    // 空 IN 恒假 / 空 NOT IN 恒真：整段落成常量条件，避免生成 `IN ()` 语法错
                    if (op == MapSuffixOp.IN) {
                        warnings.add("IN 值为空，按恒假条件 1 = 0 处理: " + entry.getRawKey());
                        conditions.add(new Condition.Raw("1 = 0"));
                    } else {
                        warnings.add("NOT IN 值为空，按恒真条件 1 = 1 处理: " + entry.getRawKey());
                        conditions.add(new Condition.Raw("1 = 1"));
                    }
                } else {
                    conditions.add(new Condition.In(column, op == MapSuffixOp.NOT_IN, entry.getValues(), null));
                }
            } else if (op == MapSuffixOp.IS_NULL) {
                conditions.add(new Condition.Unary(column, "IS NULL", null));
            } else if (op == MapSuffixOp.IS_NOT_NULL) {
                conditions.add(new Condition.Unary(column, "IS NOT NULL", null));
            } else if (op == MapSuffixOp.BETWEEN || op == MapSuffixOp.NOT_BETWEEN) {
                if (entry.getValues().size() != 2) {
                    warnings.add("BETWEEN 需要 2 个值，实际 " + entry.getValues().size() + " 个，已跳过: " + entry.getRawKey());
                    continue;
                }
                if (isNullLiteral(entry.getValues().get(0)) || isNullLiteral(entry.getValues().get(1))) {
                    warnings.add("BETWEEN 的值为 null 字面量，已跳过: " + entry.getRawKey());
                    continue;
                }
                conditions.add(new Condition.Between(
                    column,
                    op == MapSuffixOp.NOT_BETWEEN,
                    entry.getValues().get(0),
                    entry.getValues().get(1),
                    null
                ));
            } else if (ORDER_OPS.contains(op)) {
                orderBy.add(new OrderByItem(column, resolveAscending(entry, op)));
            } else if (op == MapSuffixOp.GROUP_BY) {
                groupBy.add(column);
            } else {
                warnings.add("未实现的后缀算子: " + op.name() + "（键 " + entry.getRawKey() + "）");
            }
        }

        return new Result(
            conditions,
            orderBy,
            groupBy,
            new ArrayList<>(new LinkedHashSet<>(warnings))
        );
    }

    // ------------------------------------------------------------------
    // 值 / 方向
    // ------------------------------------------------------------------

    /**
     * 单值算子的取值：无值 → 跳过 + warning；{@code null} 字面量 → 跳过 + warning
     * （{@code col = NULL} 恒不成立，必须让位给 {@code _isNull}）；多值 → 取首个 + warning。
     */
    private static SqlValue singleValue(MapParamsEntry entry, List<String> warnings) {
        SqlValue value = entry.getValues().isEmpty() ? null : entry.getValues().get(0);
        if (value == null) {
            warnings.add("键无值，已跳过: " + entry.getRawKey());
            return null;
        }
        if (entry.getValues().size() > 1) {
            warnings.add("单值算子出现多个值，取首个: " + entry.getRawKey());
        }
        if (isNullLiteral(value)) {
            warnings.add("值为 null 字面量，已跳过（如需空值判断请用 _isNull）: " + entry.getRawKey());
            return null;
        }
        return value;
    }

    /**
     * 排序方向：ASC → true；DESC → false；ORDER_BY → 由值定（单值 {@code asc}/{@code desc} 字面量，
     * 其余默认升序）。值驱动的方向让 {@code put("create_time_orderBy", "desc")} 这类写法可读，
     * 且仍然只进 orderBy、不进 conditions（契约表要求不变）。
     */
    private static boolean resolveAscending(MapParamsEntry entry, MapSuffixOp op) {
        if (op == MapSuffixOp.ASC) {
            return true;
        }
        if (op == MapSuffixOp.DESC) {
            return false;
        }
        SqlValue text = entry.getValues().isEmpty() ? null : entry.getValues().get(0);
        if (text instanceof SqlValue.Literal) {
            return !"desc".equalsIgnoreCase(((SqlValue.Literal) text).getUnquoted());
        }
        return true;
    }

    /** {@code null} 字面量判定（{@code ExpressionEvaluator} 把 {@code null} 求值成 {@code Literal("NULL")}）。 */
    private static boolean isNullLiteral(SqlValue value) {
        return value instanceof SqlValue.Literal && "NULL".equalsIgnoreCase(((SqlValue.Literal) value).getRaw());
    }

    // ------------------------------------------------------------------
    // 列名解析
    // ------------------------------------------------------------------

    /**
     * 属性路径 → 列名（见类注释的匹配顺序）。
     *
     * <p>全路径先试；{@code -} 关联路径按 {@code user.name} 再试一次（用户 {@code split(name, "-")} 口径）；
     * 失败再试最后一段（{@code user.name} / {@code user-name} → {@code name}）；仍失败按最后一段原样用
     * 并标记未匹配。
     *
     * <p>不展开 join：{@code user-name} 只是列名解析（用户那边是 {@code path.get("name")}，等价于取
     * 关联对象的属性；本版不生成 join，故按末段列名还原并留一条 warning，见 {@link #nestedPathWarning}）。
     */
    private static ColumnResolution resolveColumn(String propertyPath, TableInfo table) {
        String matched = matchColumn(propertyPath, table);
        if (matched != null) {
            return new ColumnResolution(matched, false);
        }

        String nestedPath = propertyPath.replace(NESTED_SEPARATOR, '.');
        boolean hasNestedSeparator = !nestedPath.equals(propertyPath);
        if (hasNestedSeparator) {
            matched = matchColumn(nestedPath, table);
            if (matched != null) {
                return new ColumnResolution(matched, false);
            }
        }
        int lastDot = nestedPath.lastIndexOf('.');
        String lastSegment = lastDot < 0 ? nestedPath : nestedPath.substring(lastDot + 1);
        if (!lastSegment.equals(propertyPath)) {
            matched = matchColumn(lastSegment, table);
            if (matched != null) {
                return new ColumnResolution(matched, false, nestedPathWarning(propertyPath, matched));
            }
        }
        return new ColumnResolution(
            lastSegment,
            true,
            nestedPathWarning(propertyPath, lastSegment)
        );
    }

    /**
     * 嵌套路径（{@code -} 分隔）命中时的说明：本版只解析列名、不展开 join。
     *
     * <p>用户 {@code CoreCurdService} 对 {@code names[1]} 走 {@code path.get(names[1])}，生成的是
     * 关联路径上的谓词；我们只能给出一条平表列名，两者在关联列名与主表列名不一致时会产出错 SQL，
     * 因此这里显式留痕，而不是静默当成普通列。
     */
    private static List<String> nestedPathWarning(String propertyPath, String columnName) {
        if (propertyPath.indexOf(NESTED_SEPARATOR) < 0) {
            return List.of();
        }
        return List.of("嵌套关联路径未展开 join（- 分隔），按末段列名还原: " + propertyPath + " → " + columnName);
    }

    /**
     * 多对多路径判定：{@code -} 切分后首段之后的任一段以 {@link #MANY_TO_MANY_PREFIX} 开头
     * （与用户实现同口径 {@code names[1].startsWith("MM")} → {@code root.joinSet(names[0]).get(去掉 MM 的段)}）。
     *
     * <p>命中即代表用户要的是集合关联上的属性，本版不做 join 展开，故调用方整条跳过——猜一个平表
     * 列名会把「多对多过滤」静默降级成「主表列过滤」，是最坏的一类错 SQL。
     * {@code MMroles-name} 这类首段带 {@code MM} 的写法不命中（用户那边它是 {@code root.get("MMroles")}）。
     */
    private static boolean isManyToManyPath(String propertyPath) {
        String[] segments = propertyPath.split("-");
        if (segments.length <= 1) {
            return false;
        }
        for (int i = 1; i < segments.length; i++) {
            if (segments[i].startsWith(MANY_TO_MANY_PREFIX)) {
                return true;
            }
        }
        return false;
    }

    /** 单次匹配：列名（大小写不敏感）→ 实体字段名（大小写不敏感）。 */
    private static String matchColumn(String name, TableInfo table) {
        for (ColumnInfo_ c : asColumns(table)) {
            if (c.columnName().equalsIgnoreCase(name)) {
                return c.columnName();
            }
        }
        for (ColumnInfo_ c : asColumns(table)) {
            if (c.fieldName().equalsIgnoreCase(name)) {
                return c.columnName();
            }
        }
        return null;
    }

    private record ColumnInfo_(String columnName, String fieldName) {
    }

    private static List<ColumnInfo_> asColumns(TableInfo table) {
        List<ColumnInfo_> out = new ArrayList<>();
        if (table != null && table.getColumns() != null) {
            for (cn.song.mybatisplus.visualizer.model.ColumnInfo c : table.getColumns()) {
                out.add(new ColumnInfo_(c.getColumnName(), c.getFieldName()));
            }
        }
        return out;
    }
}
