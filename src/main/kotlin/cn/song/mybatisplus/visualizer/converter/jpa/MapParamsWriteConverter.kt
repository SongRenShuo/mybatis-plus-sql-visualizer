package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SetClause
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsEntry
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOp
import cn.song.mybatisplus.visualizer.sql.Dialect

/**
 * JPA `Map` 参数**写路径**转换器（T-MSW 车道 C，契约
 * `docs/开发计划/20261207-1235-T-MSW-接口契约与并行分道.md` §四）。
 *
 * 输入是车道 B 的 [MapParamsQueryModel]（已由 `MapParamsQueryLocator` 完成方法名门控、实体推断与
 * SET / WHERE 分槽），输出与读路径同构的 [MapParamsConverter.Conversion]——`statement` 为
 * [UpdateStatement] / [DeleteStatement]，`warnings` 为解析期降级提示（UI 并入预览警示）。
 *
 * ## 职责边界
 *
 *  - **只做模型 → 语句模型**：不拼 SQL 文本（渲染归 [cn.song.mybatisplus.visualizer.sql.SqlGenerator]）、
 *    不解析 PSI（归车道 B）。
 *  - **WHERE 一律复用** [MapParamsConditionBuilder.build]——写路径不自己实现算子语义，避免
 *    「同一条 SQL 的 WHERE 在读写两条链路里行为不一致」这类最难发现的偏差；`_orderBy` / `_groupBy`
 *    键在 builder 里落进 `orderBy` / `groupBy`（不进 conditions），写路径无对应槽位，故只在警示里留痕。
 *  - **SET 自己产**：builder 不覆盖 SET（其产物只有条件与排序/分组），SET 的列解析口径**刻意与
 *    builder 一致**（`columnName` 大小写不敏感 → 末段 → 原样 + warning），保证同一 Map 里的
 *    SET 列与 WHERE 列映射到同一套命名规则；若将来需要 `fieldName` 兜底，必须两侧同步改，
 *    否则会出现「WHERE 按属性名原样渲染、SET 却换成 snake 列名」的错位产物。
 *
 * ## 空条件警示（写路径的底线）
 *
 * 读路径无 WHERE 只是扫全表，写路径无 WHERE 是**改/删全表**：[JpaCrudOperationConverter] 对
 * `deleteAll` 一类形态已按 `⚠ [BlockAttack]` 口径警示，本转换器沿用同一文案族：
 *  - `DELETE` 且 WHERE 为空 → [WARNING_NO_WHERE_DELETE]；
 *  - `UPDATE` 且 WHERE 为空 → [WARNING_NO_WHERE_UPDATE]；
 *  - `UPDATE` 且 SET 为空 → [WARNING_EMPTY_SET]（`UPDATE t WHERE ...` 是非法 SQL，不能静默产出）。
 *
 * 降级原则：**宁可少一条 SET 并警示，也不猜值**。列对列 / 函数赋值（模型中只能以
 * [MapParamsEntry.valueText] 表达）与多值算子（`IN` / `BETWEEN`）在 SET 位置都不成立，
 * 一律 warning + 跳过。
 *
 * 非阻断降级说明：`model.unresolved=false` 时，[MapParamsQueryModel.unresolvedReason] 是
 * 条件可能不完整的提示（条件块/循环内 put、`putAll` 源不可解析、无后缀键等）。本转换器与
 * [MapParamsConverter] 同口径把它并入 `warnings`；**不**因此阻断语句生成。
 */
object MapParamsWriteConverter {

    /** 空 WHERE 的 DELETE 警示（文案对齐 [JpaCrudOperationConverter] 的 BlockAttack 通道）。 */
    const val WARNING_NO_WHERE_DELETE: String = "⚠ [BlockAttack] 无 WHERE 全表删除！"

    /** 空 WHERE 的 UPDATE 警示（同上，改全表比删全表更隐蔽）。 */
    const val WARNING_NO_WHERE_UPDATE: String = "⚠ [BlockAttack] 无 WHERE 全表更新！"

    /** 空 SET 的 UPDATE 警示：缺 SET 的 UPDATE 语法非法，必须显式告知而非静默产出半条语句。 */
    const val WARNING_EMPTY_SET: String =
        "⚠ 无 SET 赋值：UPDATE 语句缺少 SET 子句，生成的 SQL 不可执行！"

    /** 写语句模型（UPDATE / DELETE）无 ORDER BY / GROUP BY 槽位，`_orderBy` / `_groupBy` 键只能留痕。 */
    const val WARNING_QUERY_LEVEL_DROPPED: String =
        "⚠ 写操作不支持 ORDER BY / GROUP BY，已忽略（UPDATE / DELETE 语句模型无对应槽位）"

    /**
     * Map 参数写转换入口。
     *
     * @param model   车道 B 的查询模型（`kind` 取 [MapParamsKind.DELETE] / [MapParamsKind.UPDATE]）
     * @param table   实体映射（列清单用于 SET 列解析）
     * @param dialect 方言（透传给 [MapParamsConditionBuilder]，影响关键字引用等条件侧口径）
     * @return [MapParamsConverter.Conversion]：写方法给语句 + 警示；非写方法 / 不可解析给 `null` + 原因
     */
    fun convert(
        model: MapParamsQueryModel,
        table: TableInfo,
        dialect: Dialect? = null,
    ): MapParamsConverter.Conversion {
        if (model.unresolved) {
            return MapParamsConverter.Conversion(
                statement = null,
                warnings = listOf(model.unresolvedReason ?: "Map 参数不可静态解析"),
            )
        }

        val where = MapParamsConditionBuilder.build(model.whereEntries, table, dialect)
        val warnings = where.warnings.toMutableList()
        // 与读转换器同口径：unresolved=false 时 unresolvedReason 是**非阻断**降级说明
        // （条件块/循环 put、putAll 源不可解析、无后缀键等），必须并入 warnings，否则写预览会
        // 让用户误以为条件完整。unresolved=true 已在上方提前 return，不会重复。
        model.unresolvedReason?.takeIf { it.isNotBlank() }?.let { warnings += it }
        if (where.orderBy.isNotEmpty() || where.groupBy.isNotEmpty()) {
            warnings += WARNING_QUERY_LEVEL_DROPPED
        }

        return when (model.kind) {
            MapParamsKind.DELETE -> convertDelete(table, where.conditions, warnings)
            MapParamsKind.UPDATE -> convertUpdate(model, table, where.conditions, warnings)
            else -> {
                warnings += "⚠ 非写方法（${model.kind}）：本入口只处理 DELETE / UPDATE，" +
                    "读方法请走 MapParamsConverter.convert"
                MapParamsConverter.Conversion(statement = null, warnings = warnings.toList())
            }
        }
    }

    // ------------------------------------------------------------------
    // DELETE
    // ------------------------------------------------------------------

    /**
     * `deleteByParams(...)` 一族 → [DeleteStatement]（单表 `DELETE FROM 表 [WHERE ...]`）。
     *
     * 空 WHERE 不是「没有条件」而是「全表清空」，因此始终附带 [WARNING_NO_WHERE_DELETE]。
     */
    private fun convertDelete(
        table: TableInfo,
        conditions: List<Condition>,
        warnings: MutableList<String>,
    ): MapParamsConverter.Conversion {
        if (conditions.isEmpty()) {
            warnings += WARNING_NO_WHERE_DELETE
        }
        return MapParamsConverter.Conversion(
            statement = DeleteStatement(table = table, conditions = conditions),
            warnings = warnings.toList(),
        )
    }

    // ------------------------------------------------------------------
    // UPDATE
    // ------------------------------------------------------------------

    /**
     * `updateByParams(...)` 一族 → [UpdateStatement]（`UPDATE 表 SET ... [WHERE ...]`）。
     *
     * SET 为空时语句非法（[WARNING_EMPTY_SET]），WHERE 为空时改全表（[WARNING_NO_WHERE_UPDATE]）；
     * 两者可同时成立，故两个警示独立追加，不互相短路。
     */
    private fun convertUpdate(
        model: MapParamsQueryModel,
        table: TableInfo,
        conditions: List<Condition>,
        warnings: MutableList<String>,
    ): MapParamsConverter.Conversion {
        val sets = buildSetClauses(model.setEntries, table, warnings)
        if (sets.isEmpty()) {
            warnings += WARNING_EMPTY_SET
        }
        if (conditions.isEmpty()) {
            warnings += WARNING_NO_WHERE_UPDATE
        }
        return MapParamsConverter.Conversion(
            statement = UpdateStatement(table = table, sets = sets, conditions = conditions),
            warnings = warnings.toList(),
        )
    }

    /**
     * SET 槽位的 Map 条目 → [SetClause] 列表（按 Map 键顺序，不排序，保持源码可读性）。
     *
     * 逐条守门，任一不成立即 warning + 跳过（不产生半真半假的赋值）：
     *  1. 算子必须是 `EQ`——`SET` 语义只有赋值；带 `_like` / `_in` / `_between` 这类条件算子，
     *     或带了不支持后缀（`op == null`）的键，语义上不成立；
     *  2. 值必须恰好 1 个 [SqlValue]（[SqlValue.Literal] 或 [SqlValue.Placeholder]）——
     *     多值算子进不了 SET；`valueText` 非空表示静态解析拿到的是列引用 / 函数 / 表达式文本，
     *     本版不支持（列对列 / 函数赋值）故只留警示。
     */
    private fun buildSetClauses(
        entries: List<MapParamsEntry>,
        table: TableInfo,
        warnings: MutableList<String>,
    ): List<SetClause> {
        val sets = ArrayList<SetClause>(entries.size)
        for (entry in entries) {
            val op = entry.op
            if (op == null) {
                val suffix = entry.unsupportedSuffix
                warnings += if (suffix != null) {
                    "⚠ SET 不支持的后缀：${entry.rawKey}（$suffix）——已跳过"
                } else {
                    "⚠ SET 键无法判定算子：${entry.rawKey}——已跳过"
                }
                continue
            }
            if (op != MapSuffixOp.EQ) {
                warnings += "⚠ SET 只接受等值赋值：${entry.rawKey}（${op.name}）——已跳过"
                continue
            }
            val value: SqlValue? = entry.values.singleOrNull()
            if (value == null) {
                val text = entry.valueText
                warnings += if (text.isNullOrBlank()) {
                    "⚠ SET 缺少可静态绑定的值：${entry.rawKey}——已跳过"
                } else {
                    "⚠ SET 暂不支持列 / 函数赋值：${entry.rawKey} = $text——已跳过"
                }
                continue
            }
            val resolved = resolveSetColumn(entry.propertyPath, table)
            resolved.warning?.let { warnings += it }
            sets += SetClause(column = resolved.column, value = value)
        }
        return sets
    }

    /** SET 列解析结果；[warning] 非空表示列名未命中实体映射、按原样渲染（与 builder 同口径留痕）。 */
    private data class ColumnResolution(val column: ColumnRef, val warning: String?)

    /**
     * SET 属性路径 → 列引用（口径与 [MapParamsConditionBuilder] 的 WHERE 列解析保持一致）。
     *
     * 匹配轨：`columnName` 大小写不敏感全等 → 路径末段再比一次（`user.name` 这种带点路径取 `name`）
     * → 全部落空则原样用作列名并附 warning。**刻意不认 `fieldName`**——WHERE 侧只认列名，
     * 若 SET 侧多认一条轨，同一个 Map 的 SET 与 WHERE 会映射到不同列名（例如属性 `userName`
     * 对列 `user_name`：WHERE 渲染 `userName`、SET 渲染 `user_name`），是最难排查的错位。
     */
    private fun resolveSetColumn(propertyPath: String, table: TableInfo): ColumnResolution {
        matchColumnName(propertyPath, table)?.let { return ColumnResolution(ColumnRef(columnName = it), null) }

        val lastSegment = propertyPath.substringAfterLast('.')
        if (lastSegment != propertyPath) {
            matchColumnName(lastSegment, table)?.let { return ColumnResolution(ColumnRef(columnName = it), null) }
        }

        return ColumnResolution(
            column = ColumnRef(columnName = lastSegment),
            warning = "⚠ SET 属性未匹配到实体列：$propertyPath（按原样渲染为 $lastSegment）",
        )
    }

    /** 列清单里按列名大小写不敏感查列，命中返回实体映射的规范列名（保留 `@Column(name=...)` 原样大小写）。 */
    private fun matchColumnName(name: String, table: TableInfo): String? =
        table.columns.firstOrNull { it.columnName.equals(name, ignoreCase = true) }?.columnName
}