package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.LikePosition
import cn.song.mybatisplus.visualizer.model.OrderByItem
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsEntry
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOp
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOperator
import cn.song.mybatisplus.visualizer.sql.Dialect

/**
 * Map 参数键值对 → WHERE 条件 / ORDER BY / GROUP BY（T-MSW 车道 B，契约 §3.3）。
 *
 * 后缀算子语义（**逐一实现，不得增删**）：
 *
 * | op | 产物 |
 * |---|---|
 * | EQ | `Simple(col, "=", v)` |
 * | NE | `Simple(col, "<>", v)` |
 * | GT / GE / LT / LE | `Simple(col, ">", ">=", "<", "<=", v)` |
 * | LIKE | `Like(col, false, v, ANYWHERE)` |
 * | LIKE_LEFT | `Like(col, false, v, LEFT)`（`%v`） |
 * | LIKE_RIGHT | `Like(col, false, v, RIGHT)`（`v%`） |
 * | LIKE_EXACT | `Like(col, false, v, NONE)` |
 * | NOT_LIKE | `Like(col, true, v, ANYWHERE)` |
 * | IN | `In(col, false, values)`；空 → `Raw("1 = 0")` + warning |
 * | NOT_IN | `In(col, true, values)`；空 → `Raw("1 = 1")` + warning |
 * | IS_NULL / IS_NOT_NULL | `Unary(col, "IS NULL" / "IS NOT NULL")` |
 * | BETWEEN / NOT_BETWEEN | `Between(col, negated, v0, v1)`；值数≠2 → warning + 跳过 |
 * | ORDER_BY / ASC / DESC | 进 [Result.orderBy]，**不进 conditions** |
 * | GROUP_BY | 进 [Result.groupBy]，**不进 conditions** |
 * | op=null（未知后缀） | warning「不支持的后缀: xxx」+ 跳过 |
 * | 单值算子无值 / null 字面量 | 跳过 + warning |
 *
 * 列名解析：`table.columns` 按 `columnName` 大小写不敏感匹配属性路径 → 再按 `fieldName` 匹配
 * （Map 键常写驼峰实体字段名，契约只写了 columnName 一轨，这是显式补强）→ 取路径最后一段
 * （`user.name` → `name`）重试 → 仍失败则原样用最后一段作列名 + warning。
 *
 * [Dialect] 目前不参与条件构建（列名/值都由模型层给出，标识符引用与分页由
 * `SqlGenerator` 按方言负责）；参数保留以固定跨车道签名。
 */
object MapParamsConditionBuilder {

    /**
     * 构建产物。
     *
     * @param conditions WHERE 条件（顶层 AND 连接；顺序与键值对顺序一致）
     * @param orderBy    ORDER BY 项（来自 ORDER_BY / ASC / DESC 键）
     * @param groupBy    GROUP BY 列（来自 GROUP_BY 键）
     * @param warnings   降级/跳过说明（面板红字来源）
     */
    data class Result(
        val conditions: List<Condition>,
        val orderBy: List<OrderByItem>,
        val groupBy: List<ColumnRef>,
        val warnings: List<String>,
    )

    /** 列名解析结果。 */
    private class ColumnResolution(val columnName: String, val unmatched: Boolean)

    /** 双向后缀名 → 符号的映射（`<>` 与 `!=` 取 `<>`，与契约表一致）。 */
    private val COMPARISON_OPS: Map<MapSuffixOp, String> = mapOf(
        MapSuffixOp.EQ to "=",
        MapSuffixOp.NE to "<>",
        MapSuffixOp.GT to ">",
        MapSuffixOp.GE to ">=",
        MapSuffixOp.LT to "<",
        MapSuffixOp.LE to "<=",
    )

    /** LIKE 家族（[MapSuffixOperator.likePosition] 提供位置语义）。 */
    private val LIKE_OPS: Set<MapSuffixOp> = setOf(
        MapSuffixOp.LIKE, MapSuffixOp.LIKE_LEFT, MapSuffixOp.LIKE_RIGHT, MapSuffixOp.LIKE_EXACT, MapSuffixOp.NOT_LIKE,
    )

    /** 排序类算子（进 orderBy，不进 conditions）。 */
    private val ORDER_OPS: Set<MapSuffixOp> = setOf(MapSuffixOp.ORDER_BY, MapSuffixOp.ASC, MapSuffixOp.DESC)

    /**
     * 构建条件/排序/分组。
     *
     * @param entries 键值对条目（[cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel.whereEntries]）
     * @param table   实体表信息（列名映射来源）
     * @param dialect 目标方言（当前不参与，见类注释）
     */
    fun build(entries: List<MapParamsEntry>, table: TableInfo, dialect: Dialect? = null): Result {
        val conditions = mutableListOf<Condition>()
        val orderBy = mutableListOf<OrderByItem>()
        val groupBy = mutableListOf<ColumnRef>()
        val warnings = mutableListOf<String>()

        for (entry in entries) {
            val op = entry.op
            if (op == null) {
                warnings += "不支持的后缀: ${entry.unsupportedSuffix ?: entry.rawKey}"
                continue
            }
            val resolution = resolveColumn(entry.propertyPath, table)
            if (resolution.unmatched) {
                warnings += "列名未在实体中匹配到，按原样使用: ${resolution.columnName}（键 ${entry.rawKey}）"
            }
            val column = ColumnRef(columnName = resolution.columnName)

            when {
                op in COMPARISON_OPS -> {
                    val value = singleValue(entry, warnings) ?: continue
                    conditions += Condition.Simple(column, COMPARISON_OPS.getValue(op), value)
                }

                op in LIKE_OPS -> {
                    val value = singleValue(entry, warnings) ?: continue
                    val position = MapSuffixOperator.likePosition(op) ?: LikePosition.ANYWHERE
                    conditions += Condition.Like(column, op == MapSuffixOp.NOT_LIKE, value, position)
                }

                op == MapSuffixOp.IN || op == MapSuffixOp.NOT_IN -> {
                    if (entry.values.isEmpty()) {
                        // 空 IN 恒假 / 空 NOT IN 恒真：整段落成常量条件，避免生成 `IN ()` 语法错
                        warnings += if (op == MapSuffixOp.IN) "IN 值为空，按恒假条件 1 = 0 处理: ${entry.rawKey}"
                        else "NOT IN 值为空，按恒真条件 1 = 1 处理: ${entry.rawKey}"
                        conditions += Condition.Raw(if (op == MapSuffixOp.IN) "1 = 0" else "1 = 1")
                    } else {
                        conditions += Condition.In(column, op == MapSuffixOp.NOT_IN, entry.values)
                    }
                }

                op == MapSuffixOp.IS_NULL -> conditions += Condition.Unary(column, "IS NULL")
                op == MapSuffixOp.IS_NOT_NULL -> conditions += Condition.Unary(column, "IS NOT NULL")

                op == MapSuffixOp.BETWEEN || op == MapSuffixOp.NOT_BETWEEN -> {
                    if (entry.values.size != 2) {
                        warnings += "BETWEEN 需要 2 个值，实际 ${entry.values.size} 个，已跳过: ${entry.rawKey}"
                        continue
                    }
                    if (isNullLiteral(entry.values[0]) || isNullLiteral(entry.values[1])) {
                        warnings += "BETWEEN 的值为 null 字面量，已跳过: ${entry.rawKey}"
                        continue
                    }
                    conditions += Condition.Between(
                        column = column,
                        negated = op == MapSuffixOp.NOT_BETWEEN,
                        lo = entry.values[0],
                        hi = entry.values[1],
                    )
                }

                op in ORDER_OPS -> orderBy += OrderByItem(column, asc = resolveAscending(entry, op))

                op == MapSuffixOp.GROUP_BY -> groupBy += column

                else -> warnings += "未实现的后缀算子: ${op.name}（键 ${entry.rawKey}）"
            }
        }

        return Result(
            conditions = conditions,
            orderBy = orderBy,
            groupBy = groupBy,
            warnings = warnings.distinct(),
        )
    }

    // ------------------------------------------------------------------
    // 值 / 方向
    // ------------------------------------------------------------------

    /**
     * 单值算子的取值：无值 → 跳过 + warning；`null` 字面量 → 跳过 + warning
     * （`col = NULL` 恒不成立，必须让位给 `_isNull`）；多值 → 取首个 + warning。
     */
    private fun singleValue(entry: MapParamsEntry, warnings: MutableList<String>): SqlValue? {
        val value = entry.values.firstOrNull()
        if (value == null) {
            warnings += "键无值，已跳过: ${entry.rawKey}"
            return null
        }
        if (entry.values.size > 1) {
            warnings += "单值算子出现多个值，取首个: ${entry.rawKey}"
        }
        if (isNullLiteral(value)) {
            warnings += "值为 null 字面量，已跳过（如需空值判断请用 _isNull）: ${entry.rawKey}"
            return null
        }
        return value
    }

    /**
     * 排序方向：ASC → true；DESC → false；ORDER_BY → 由值定（单值 `asc`/`desc` 字面量，
     * 其余默认升序）。值驱动的方向让 `put("create_time_orderBy", "desc")` 这类写法可读，
     * 且仍然只进 orderBy、不进 conditions（契约表要求不变）。
     */
    private fun resolveAscending(entry: MapParamsEntry, op: MapSuffixOp): Boolean = when (op) {
        MapSuffixOp.ASC -> true
        MapSuffixOp.DESC -> false
        else -> when (val text = entry.values.firstOrNull()) {
            is SqlValue.Literal -> !text.unquoted.equals("desc", ignoreCase = true)
            else -> true
        }
    }

    /** `null` 字面量判定（`ExpressionEvaluator` 把 `null` 求值成 `Literal("NULL")`）。 */
    private fun isNullLiteral(value: SqlValue): Boolean =
        value is SqlValue.Literal && value.raw.equals("NULL", ignoreCase = true)

    // ------------------------------------------------------------------
    // 列名解析
    // ------------------------------------------------------------------

    /**
     * 属性路径 → 列名（见类注释的匹配顺序）。
     *
     * 全路径先试；失败再试最后一段（`user.name` → `name`）；仍失败按最后一段原样用并标记未匹配。
     */
    private fun resolveColumn(propertyPath: String, table: TableInfo): ColumnResolution {
        matchColumn(propertyPath, table)?.let { return ColumnResolution(it, unmatched = false) }
        val lastSegment = propertyPath.substringAfterLast('.')
        if (lastSegment != propertyPath) {
            matchColumn(lastSegment, table)?.let { return ColumnResolution(it, unmatched = false) }
        }
        return ColumnResolution(lastSegment, unmatched = true)
    }

    /** 单次匹配：列名（大小写不敏感）→ 实体字段名（大小写不敏感）。 */
    private fun matchColumn(name: String, table: TableInfo): String? {
        table.columns.firstOrNull { it.columnName.equals(name, ignoreCase = true) }?.let { return it.columnName }
        table.columns.firstOrNull { it.fieldName.equals(name, ignoreCase = true) }?.let { return it.columnName }
        return null
    }
}
