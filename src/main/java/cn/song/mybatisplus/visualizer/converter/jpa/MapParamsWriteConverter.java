package cn.song.mybatisplus.visualizer.converter.jpa;

import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.SetClause;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsEntry;
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind;
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel;
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOp;
import cn.song.mybatisplus.visualizer.sql.Dialect;

import java.util.ArrayList;
import java.util.List;

/**
 * JPA {@code Map} 参数写路径转换器（T-MSW 车道 C，契约
 * {@code docs/开发计划/20261207-1235-T-MSW-接口契约与并行分道.md} §四）。
 *
 * <p>输入是车道 B 的 {@link MapParamsQueryModel}（已由 {@code MapParamsQueryLocator} 完成方法名门控、
 * 实体推断与 SET / WHERE 分槽），输出与读路径同构的 {@link MapParamsConverter.Conversion}——
 * {@code statement} 为 {@link UpdateStatement} / {@link DeleteStatement}，{@code warnings} 为
 * 解析期降级提示（UI 并入预览警示）。
 *
 * <h2>职责边界</h2>
 *
 * <ul>
 *   <li>只做模型 → 语句模型：不拼 SQL 文本（渲染归 {@code SqlGenerator}）、不解析 PSI（归车道 B）。</li>
 *   <li>WHERE 一律复用 {@link MapParamsConditionBuilder#build}——写路径不自己实现算子语义，避免
 *       「同一条 SQL 的 WHERE 在读写两条链路里行为不一致」这类最难发现的偏差；{@code _orderBy} /
 *       {@code _groupBy} 键在 builder 里落进 orderBy / groupBy（不进 conditions），写路径无对应槽位，
 *       故只在警示里留痕。</li>
 *   <li>SET 自己产：builder 不覆盖 SET（其产物只有条件与排序/分组），SET 的列解析口径刻意与
 *       builder 一致（{@code columnName} 大小写不敏感 → 末段 → 原样 + warning），保证同一 Map 里的
 *       SET 列与 WHERE 列映射到同一套命名规则；若将来需要 {@code fieldName} 兜底，必须两侧同步改，
 *       否则会出现「WHERE 按属性名原样渲染、SET 却换成 snake 列名」的错位产物。</li>
 * </ul>
 *
 * <h2>空条件警示（写路径的底线）</h2>
 *
 * <p>读路径无 WHERE 只是扫全表，写路径无 WHERE 是改/删全表：{@code JpaCrudOperationConverter} 对
 * {@code deleteAll} 一类形态已按 {@code ⚠ [BlockAttack]} 口径警示，本转换器沿用同一文案族：
 * DELETE 且 WHERE 为空 → {@link #WARNING_NO_WHERE_DELETE}；UPDATE 且 WHERE 为空 →
 * {@link #WARNING_NO_WHERE_UPDATE}；UPDATE 且 SET 为空 → {@link #WARNING_EMPTY_SET}
 * （{@code UPDATE t WHERE ...} 是非法 SQL，不能静默产出）。
 *
 * <p>降级原则：宁可少一条 SET 并警示，也不猜值。列对列 / 函数赋值（模型中只能以
 * {@code MapParamsEntry.valueText} 表达）与多值算子（{@code IN} / {@code BETWEEN}）在 SET 位置
 * 都不成立，一律 warning + 跳过。
 *
 * <p>非阻断降级说明：{@code model.unresolved=false} 时，{@code MapParamsQueryModel.unresolvedReason}
 * 是条件可能不完整的提示（条件块/循环内 put、{@code putAll} 源不可解析、无后缀键等）。本转换器与
 * {@link MapParamsConverter} 同口径把它并入 warnings；不因此阻断语句生成。
 *
 * <p>Kotlin→Java：master 侧为 {@code object} + const，此处译为 final class + static 常量；
 * 嵌套 {@code data class ColumnResolution} → 静态嵌套 final 类。
 */
public final class MapParamsWriteConverter {

    private MapParamsWriteConverter() {
    }

    /** 空 WHERE 的 DELETE 警示（文案对齐 {@code JpaCrudOperationConverter} 的 BlockAttack 通道）。 */
    public static final String WARNING_NO_WHERE_DELETE = "⚠ [BlockAttack] 无 WHERE 全表删除！";

    /** 空 WHERE 的 UPDATE 警示（同上，改全表比删全表更隐蔽）。 */
    public static final String WARNING_NO_WHERE_UPDATE = "⚠ [BlockAttack] 无 WHERE 全表更新！";

    /** 空 SET 的 UPDATE 警示：缺 SET 的 UPDATE 语法非法，必须显式告知而非静默产出半条语句。 */
    public static final String WARNING_EMPTY_SET =
        "⚠ 无 SET 赋值：UPDATE 语句缺少 SET 子句，生成的 SQL 不可执行！";

    /** 写语句模型（UPDATE / DELETE）无 ORDER BY / GROUP BY 槽位，{@code _orderBy} / {@code _groupBy} 键只能留痕。 */
    public static final String WARNING_QUERY_LEVEL_DROPPED =
        "⚠ 写操作不支持 ORDER BY / GROUP BY，已忽略（UPDATE / DELETE 语句模型无对应槽位）";

    /**
     * Map 参数写转换入口。
     *
     * @param model   车道 B 的查询模型（kind 取 DELETE / UPDATE）
     * @param table   实体映射（列清单用于 SET 列解析）
     * @param dialect 方言（透传给 {@link MapParamsConditionBuilder}，影响关键字引用等条件侧口径）
     * @return 写方法给语句 + 警示；非写方法 / 不可解析给 null + 原因
     */
    /** Kotlin 默认参数等价重载：dialect 缺省 null（master 同形）。 */
    public static MapParamsConverter.Conversion convert(MapParamsQueryModel model, TableInfo table) {
        return convert(model, table, null);
    }

    public static MapParamsConverter.Conversion convert(
        MapParamsQueryModel model, TableInfo table, Dialect dialect) {
        if (model.isUnresolved()) {
            return new MapParamsConverter.Conversion(
                null,
                List.of(model.getUnresolvedReason() != null ? model.getUnresolvedReason() : "Map 参数不可静态解析")
            );
        }

        MapParamsConditionBuilder.Result where =
            MapParamsConditionBuilder.build(model.getWhereEntries(), table, dialect);
        List<String> warnings = new ArrayList<>(where.getWarnings());
        // 与读转换器同口径：unresolved=false 时 unresolvedReason 是非阻断降级说明
        // （条件块/循环 put、putAll 源不可解析、无后缀键等），必须并入 warnings，否则写预览会
        // 让用户误以为条件完整。unresolved=true 已在上方提前 return，不会重复。
        if (model.getUnresolvedReason() != null && !model.getUnresolvedReason().isBlank()) {
            warnings.add(model.getUnresolvedReason());
        }
        if (!where.getOrderBy().isEmpty() || !where.getGroupBy().isEmpty()) {
            warnings.add(WARNING_QUERY_LEVEL_DROPPED);
        }

        if (model.getKind() == MapParamsKind.DELETE) {
            return convertDelete(table, where.getConditions(), warnings);
        }
        if (model.getKind() == MapParamsKind.UPDATE) {
            return convertUpdate(model, table, where.getConditions(), warnings);
        }
        warnings.add("⚠ 非写方法（" + model.getKind() + "）：本入口只处理 DELETE / UPDATE，"
            + "读方法请走 MapParamsConverter.convert");
        return new MapParamsConverter.Conversion(null, List.copyOf(warnings));
    }

    // ------------------------------------------------------------------
    // DELETE
    // ------------------------------------------------------------------

    /**
     * {@code deleteByParams(...)} 一族 → {@link DeleteStatement}（单表 {@code DELETE FROM 表 [WHERE ...]}）。
     *
     * <p>空 WHERE 不是「没有条件」而是「全表清空」，因此始终附带 {@link #WARNING_NO_WHERE_DELETE}。
     */
    private static MapParamsConverter.Conversion convertDelete(
        TableInfo table, List<Condition> conditions, List<String> warnings) {
        if (conditions.isEmpty()) {
            warnings.add(WARNING_NO_WHERE_DELETE);
        }
        return new MapParamsConverter.Conversion(
            new DeleteStatement(table, conditions),
            List.copyOf(warnings)
        );
    }

    // ------------------------------------------------------------------
    // UPDATE
    // ------------------------------------------------------------------

    /**
     * {@code updateByParams(...)} 一族 → {@link UpdateStatement}（{@code UPDATE 表 SET ... [WHERE ...]}）。
     *
     * <p>SET 为空时语句非法（{@link #WARNING_EMPTY_SET}），WHERE 为空时改全表
     * （{@link #WARNING_NO_WHERE_UPDATE}）；两者可同时成立，故两个警示独立追加，不互相短路。
     */
    private static MapParamsConverter.Conversion convertUpdate(
        MapParamsQueryModel model, TableInfo table, List<Condition> conditions, List<String> warnings) {
        List<SetClause> sets = buildSetClauses(model.getSetEntries(), table, warnings);
        if (sets.isEmpty()) {
            warnings.add(WARNING_EMPTY_SET);
        }
        if (conditions.isEmpty()) {
            warnings.add(WARNING_NO_WHERE_UPDATE);
        }
        return new MapParamsConverter.Conversion(
            new UpdateStatement(table, sets, conditions, null, null, List.of(), List.of(), List.of()),
            List.copyOf(warnings)
        );
    }

    /**
     * SET 槽位的 Map 条目 → {@link SetClause} 列表（按 Map 键顺序，不排序，保持源码可读性）。
     *
     * <p>逐条守门，任一不成立即 warning + 跳过（不产生半真半假的赋值）：
     * <ol>
     *   <li>算子必须是 {@code EQ}——SET 语义只有赋值；带 {@code _like} / {@code _in} / {@code _between}
     *       这类条件算子，或带了不支持后缀（op == null）的键，语义上不成立；</li>
     *   <li>值必须恰好 1 个 {@link SqlValue}（Literal 或 Placeholder）——多值算子进不了 SET；
     *       {@code valueText} 非空表示静态解析拿到的是列引用 / 函数 / 表达式文本，
     *       本版不支持（列对列 / 函数赋值）故只留警示。</li>
     * </ol>
     */
    private static List<SetClause> buildSetClauses(
        List<MapParamsEntry> entries, TableInfo table, List<String> warnings) {
        List<SetClause> sets = new ArrayList<>(entries.size());
        for (MapParamsEntry entry : entries) {
            MapSuffixOp op = entry.getOp();
            if (op == null) {
                String suffix = entry.getUnsupportedSuffix();
                if (suffix != null) {
                    warnings.add("⚠ SET 不支持的后缀：" + entry.getRawKey() + "（" + suffix + "）——已跳过");
                } else {
                    warnings.add("⚠ SET 键无法判定算子：" + entry.getRawKey() + "——已跳过");
                }
                continue;
            }
            if (op != MapSuffixOp.EQ) {
                warnings.add("⚠ SET 只接受等值赋值：" + entry.getRawKey() + "（" + op.name() + "）——已跳过");
                continue;
            }
            SqlValue value = entry.getValues().size() == 1 ? entry.getValues().get(0) : null;
            if (value == null) {
                String text = entry.getValueText();
                if (text == null || text.isBlank()) {
                    warnings.add("⚠ SET 缺少可静态绑定的值：" + entry.getRawKey() + "——已跳过");
                } else {
                    warnings.add("⚠ SET 暂不支持列 / 函数赋值：" + entry.getRawKey() + " = " + text + "——已跳过");
                }
                continue;
            }
            ColumnResolution resolved = resolveSetColumn(entry.getPropertyPath(), table);
            if (resolved.warning != null) {
                warnings.add(resolved.warning);
            }
            sets.add(new SetClause(resolved.column, value));
        }
        return sets;
    }

    /** SET 列解析结果；warning 非空表示列名未命中实体映射、按原样渲染（与 builder 同口径留痕）。 */
    private static final class ColumnResolution {
        final ColumnRef column;
        final String warning;

        ColumnResolution(ColumnRef column, String warning) {
            this.column = column;
            this.warning = warning;
        }
    }

    /**
     * SET 属性路径 → 列引用（口径与 {@link MapParamsConditionBuilder} 的 WHERE 列解析保持一致）。
     *
     * <p>匹配轨：{@code columnName} 大小写不敏感全等 → 路径末段再比一次（{@code user.name} 这种带点
     * 路径取 {@code name}）→ 全部落空则原样用作列名并附 warning。刻意不认 {@code fieldName}——
     * WHERE 侧只认列名，若 SET 侧多认一条轨，同一个 Map 的 SET 与 WHERE 会映射到不同列名
     * （例如属性 {@code userName} 对列 {@code user_name}：WHERE 渲染 {@code userName}、
     * SET 渲染 {@code user_name}），是最难排查的错位。
     */
    private static ColumnResolution resolveSetColumn(String propertyPath, TableInfo table) {
        String matched = matchColumnName(propertyPath, table);
        if (matched != null) {
            return new ColumnResolution(new ColumnRef(matched), null);
        }

        int lastDot = propertyPath.lastIndexOf('.');
        String lastSegment = lastDot < 0 ? propertyPath : propertyPath.substring(lastDot + 1);
        if (!lastSegment.equals(propertyPath)) {
            matched = matchColumnName(lastSegment, table);
            if (matched != null) {
                return new ColumnResolution(new ColumnRef(matched), null);
            }
        }

        return new ColumnResolution(
            new ColumnRef(lastSegment),
            "⚠ SET 属性未匹配到实体列：" + propertyPath + "（按原样渲染为 " + lastSegment + "）"
        );
    }

    /** 列清单里按列名大小写不敏感查列，命中返回实体映射的规范列名（保留 {@code @Column(name=...)} 原样大小写）。 */
    private static String matchColumnName(String name, TableInfo table) {
        if (table == null || table.getColumns() == null) {
            return null;
        }
        for (cn.song.mybatisplus.visualizer.model.ColumnInfo c : table.getColumns()) {
            if (c.getColumnName().equalsIgnoreCase(name)) {
                return c.getColumnName();
            }
        }
        return null;
    }
}
