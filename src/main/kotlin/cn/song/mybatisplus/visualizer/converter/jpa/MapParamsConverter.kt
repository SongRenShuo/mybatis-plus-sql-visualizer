package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsEntry
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsPage
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOp
import cn.song.mybatisplus.visualizer.sql.Dialect

/**
 * Map 参数查询 → 读语句模型（T-MSW 车道 B，契约 §3.4）。
 *
 * - [MapParamsKind.SELECT] → `SELECT` 全列 + WHERE/ORDER BY/GROUP BY
 * - [MapParamsKind.COUNT] → `SELECT COUNT(*)`（同 WHERE 等子句）
 * - [MapParamsKind.PAGE] → 同 SELECT，并**只生成** [LimitClause] 模型（不拼方言 SQL，
 *   方言分页由 `SqlGenerator` 经 [Dialect.appendOrWrapLimit] 负责，含 Oracle 包装形态）
 * - [MapParamsKind.DELETE] / [MapParamsKind.UPDATE] → 返回 null + 说明，写语句归
 *   `MapParamsWriteConverter`（车道 C）
 *
 * 降级口径：
 * - `model.unresolved=true` → `Conversion(null, listOf(reason))`（路由层只提示、不出 SQL）
 * - `model.unresolvedReason` 非空但 `unresolved=false` → 作为**警告**并入 `Conversion.warnings`
 *   （见 [MapParamsQueryModel.unresolvedReason] 的语义约定）
 * - 无 WHERE 条件 → 仍出全表 SELECT，附加「无 WHERE 条件」警告
 */
object MapParamsConverter {

    /**
     * 转换产物。
     *
     * @param statement 语句模型；null = 不出 SQL（阻断性降级，或写语句种类）
     * @param warnings  降级/跳过说明（面板红字来源）
     */
    data class Conversion(val statement: SqlStatement?, val warnings: List<String>)

    /**
     * 转换模型为读语句。
     *
     * @param model   定位器输出的中间模型
     * @param table   实体表信息（列名映射来源）
     * @param dialect 目标方言（本转换器只产模型，方言在渲染层生效；参数保留以固定跨车道签名）
     */
    fun convert(model: MapParamsQueryModel, table: TableInfo, dialect: Dialect? = null): Conversion {
        if (model.unresolved) {
            return Conversion(null, listOf(model.unresolvedReason ?: "Map 实参的键/值不可静态解析"))
        }

        val warnings = mutableListOf<String>()
        model.unresolvedReason?.let { warnings += it }

        val built = MapParamsConditionBuilder.build(buildEntries(model), table, dialect)
        warnings += built.warnings

        if (model.kind == MapParamsKind.DELETE || model.kind == MapParamsKind.UPDATE) {
            return Conversion(null, warnings + "写语句（DELETE/UPDATE）由 MapParamsWriteConverter 生成，读转换器不出 SQL")
        }

        if (built.conditions.isEmpty()) {
            warnings += "无 WHERE 条件：本次预览为全表查询"
        }

        val limit = if (model.kind == MapParamsKind.PAGE) pageLimit(model.page, warnings) else null
        val statement = SelectStatement(
            table = table,
            selectColumns = selectColumns(model.kind),
            conditions = built.conditions,
            orderBy = built.orderBy,
            groupBy = built.groupBy,
            limit = limit,
        )
        return Conversion(statement, warnings)
    }

    // ------------------------------------------------------------------
    // SELECT 列
    // ------------------------------------------------------------------

    /** SELECT 列表：COUNT 走 `COUNT(*)`，其余空表 = 全列（生成器展开）。 */
    private fun selectColumns(kind: MapParamsKind): List<ColumnRef> = when (kind) {
        MapParamsKind.COUNT -> listOf(ColumnRef(function = "COUNT", columnName = "*"))
        else -> emptyList()
    }

    // ------------------------------------------------------------------
    // 条件条目的来源合并
    // ------------------------------------------------------------------

    /**
     * 汇总所有条件条目：[MapParamsQueryModel.whereEntries] + 排序项 + 分组项。
     *
     * `Sort` 实参（[MapParamsQueryModel.orderBy]）与非 Map 来源的分组列
     * （[MapParamsQueryModel.groupBy]）被折叠成 ASC/DESC/GROUP_BY 伪条目，好处是
     * **列名解析与警告只在一处**（[MapParamsConditionBuilder]），不会出现两套解析口径分叉。
     * 排序顺序：键值对里的 `_orderBy` 在前，`Sort` 实参追加在后。
     */
    private fun buildEntries(model: MapParamsQueryModel): List<MapParamsEntry> {
        if (model.orderBy.isEmpty() && model.groupBy.isEmpty()) return model.whereEntries
        val entries = mutableListOf<MapParamsEntry>()
        entries += model.whereEntries
        for (order in model.orderBy) {
            entries += MapParamsEntry(
                rawKey = order.propertyPath,
                propertyPath = order.propertyPath,
                op = if (order.asc) MapSuffixOp.ASC else MapSuffixOp.DESC,
                values = emptyList(),
            )
        }
        for (property in model.groupBy) {
            entries += MapParamsEntry(
                rawKey = property,
                propertyPath = property,
                op = MapSuffixOp.GROUP_BY,
                values = emptyList(),
            )
        }
        return entries
    }

    // ------------------------------------------------------------------
    // 分页
    // ------------------------------------------------------------------

    /**
     * 分页参数 → [LimitClause]（Spring Data 语义：`page` 零基，`size` 每页条数）。
     *
     * `offset = page * size`；`page=0` 时省略 OFFSET（`LIMIT size` 与 `LIMIT size OFFSET 0` 等价，
     * 前者更贴近人工书写形态）。`size` 缺失 → 不生成 LIMIT + warning。
     */
    private fun pageLimit(page: MapParamsPage?, warnings: MutableList<String>): LimitClause? {
        val size = page?.size
        if (size == null) {
            warnings += "分页参数缺 size：未生成 LIMIT"
            return null
        }
        val offset = page.page?.takeIf { it > 0 }?.let { SqlValue.Literal((it * size).toString()) }
        return LimitClause(offset = offset, count = SqlValue.Literal(size.toString()))
    }
}
