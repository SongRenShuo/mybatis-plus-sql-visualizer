package cn.song.mybatisplus.visualizer.converter.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.LikePosition
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsEntry
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsKind
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsOrder
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsPage
import cn.song.mybatisplus.visualizer.psi.jpa.MapParamsQueryModel
import cn.song.mybatisplus.visualizer.psi.jpa.MapSuffixOp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MapParamsConverter / MapParamsConditionBuilder 单元测试（T-MSW 车道 B，契约 §3.3 / §3.4）。
 *
 * 纯 JUnit（无 PSI）：手搓 [TableInfo]，`model.entityClass = null`（实体信息由定位器负责，
 * 转换器只用 [TableInfo]）。逐条钉住契约 §3.3 的语义表与 §3.4 的读转换口径。
 */
class MapParamsConverterTest {

    private val table = TableInfo(
        entityClassName = "UserEntity",
        tableName = "user",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("name", "name"),
            ColumnInfo("age", "age"),
            ColumnInfo("createTime", "create_time"),
        ),
    )

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun entry(
        rawKey: String,
        propertyPath: String,
        op: MapSuffixOp?,
        vararg values: SqlValue,
    ) = MapParamsEntry(
        rawKey = rawKey,
        propertyPath = propertyPath,
        op = op,
        values = values.toList(),
    )

    private fun model(
        kind: MapParamsKind = MapParamsKind.SELECT,
        where: List<MapParamsEntry> = emptyList(),
        orderBy: List<MapParamsOrder> = emptyList(),
        groupBy: List<String> = emptyList(),
        page: MapParamsPage? = null,
        unresolved: Boolean = false,
        reason: String? = null,
    ) = MapParamsQueryModel(
        methodName = "findAllByParams",
        kind = kind,
        entityClass = null,
        entityClassName = "UserEntity",
        whereEntries = where,
        orderBy = orderBy,
        groupBy = groupBy,
        page = page,
        unresolved = unresolved,
        unresolvedReason = reason,
    )

    /** 单条件转换的便捷入口（返回条件 + 警告）。 */
    private fun buildOne(vararg entries: MapParamsEntry): MapParamsConditionBuilder.Result =
        MapParamsConditionBuilder.build(entries.toList(), table)

    private fun literal(value: String) = SqlValue.Literal(value, value.trim('\''))

    // ------------------------------------------------------------------
    // 比较算子
    // ------------------------------------------------------------------

    @Test
    fun testComparisonOperators() {
        val cases = listOf(
            MapSuffixOp.EQ to "=",
            MapSuffixOp.NE to "<>",
            MapSuffixOp.GT to ">",
            MapSuffixOp.GE to ">=",
            MapSuffixOp.LT to "<",
            MapSuffixOp.LE to "<=",
        )
        for ((op, sqlOp) in cases) {
            val result = buildOne(entry("age_${op.name.lowercase()}", "age", op, literal("18")))
            val condition = result.conditions.single()
            assertTrue("$op 应产出 Simple", condition is Condition.Simple)
            condition as Condition.Simple
            assertEquals("age", condition.column.columnName)
            assertEquals(sqlOp, condition.op)
            assertEquals("18", (condition.value as SqlValue.Literal).raw)
            assertTrue("$op 不应有警告: ${result.warnings}", result.warnings.isEmpty())
        }
    }

    @Test
    fun testLikeFamilyPositions() {
        val anywhere = buildOne(entry("name_like", "name", MapSuffixOp.LIKE, literal("'张'"))).conditions.single()
        assertTrue(anywhere is Condition.Like)
        assertEquals(LikePosition.ANYWHERE, (anywhere as Condition.Like).position)
        assertFalse(anywhere.negated)

        val left = buildOne(entry("name_likeLeft", "name", MapSuffixOp.LIKE_LEFT, literal("'张'"))).conditions.single()
        assertEquals(LikePosition.LEFT, (left as Condition.Like).position)

        val right = buildOne(entry("name_likeRight", "name", MapSuffixOp.LIKE_RIGHT, literal("'张'"))).conditions.single()
        assertEquals(LikePosition.RIGHT, (right as Condition.Like).position)

        val exact = buildOne(entry("name_likeExact", "name", MapSuffixOp.LIKE_EXACT, literal("'张'"))).conditions.single()
        assertEquals(LikePosition.NONE, (exact as Condition.Like).position)

        val notLike = buildOne(entry("name_notLike", "name", MapSuffixOp.NOT_LIKE, literal("'张'"))).conditions.single()
        assertTrue((notLike as Condition.Like).negated)
        assertEquals(LikePosition.ANYWHERE, notLike.position)
    }

    // ------------------------------------------------------------------
    // IN / NOT IN
    // ------------------------------------------------------------------

    @Test
    fun testInWithValues() {
        val condition = buildOne(
            entry("id_in", "id", MapSuffixOp.IN, literal("1"), literal("2"), literal("3")),
        ).conditions.single()
        assertTrue(condition is Condition.In)
        condition as Condition.In
        assertFalse(condition.negated)
        assertEquals(3, condition.values.size)
    }

    @Test
    fun testNotEmptyInBecomesAlwaysFalse() {
        val result = buildOne(entry("id_in", "id", MapSuffixOp.IN))
        assertEquals(listOf<Condition>(Condition.Raw("1 = 0")), result.conditions)
        assertTrue("空 IN 应有警告: ${result.warnings}", result.warnings.any { it.contains("1 = 0") })
    }

    @Test
    fun testNotEmptyNotInBecomesAlwaysTrue() {
        val result = buildOne(entry("id_notIn", "id", MapSuffixOp.NOT_IN))
        assertEquals(listOf<Condition>(Condition.Raw("1 = 1")), result.conditions)
        assertTrue("空 NOT IN 应有警告: ${result.warnings}", result.warnings.any { it.contains("1 = 1") })
    }

    @Test
    fun testNotInWithValues() {
        val condition = buildOne(entry("id_notIn", "id", MapSuffixOp.NOT_IN, literal("1"))).conditions.single()
        assertTrue((condition as Condition.In).negated)
    }

    // ------------------------------------------------------------------
    // IS NULL / BETWEEN
    // ------------------------------------------------------------------

    @Test
    fun testNullOperators() {
        val isNull = buildOne(entry("name_isNull", "name", MapSuffixOp.IS_NULL)).conditions.single()
        assertEquals(Condition.Unary(ColumnRef(columnName = "name"), "IS NULL"), isNull)

        val isNotNull = buildOne(entry("name_isNotNull", "name", MapSuffixOp.IS_NOT_NULL)).conditions.single()
        assertEquals(Condition.Unary(ColumnRef(columnName = "name"), "IS NOT NULL"), isNotNull)
    }

    @Test
    fun testBetweenWithTwoValues() {
        val condition = buildOne(
            entry("age_between", "age", MapSuffixOp.BETWEEN, literal("18"), literal("30")),
        ).conditions.single()
        assertTrue(condition is Condition.Between)
        condition as Condition.Between
        assertFalse(condition.negated)
        assertEquals("18", (condition.lo as SqlValue.Literal).raw)
        assertEquals("30", (condition.hi as SqlValue.Literal).raw)

        val negated = buildOne(
            entry("age_notBetween", "age", MapSuffixOp.NOT_BETWEEN, literal("18"), literal("30")),
        ).conditions.single()
        assertTrue((negated as Condition.Between).negated)
    }

    @Test
    fun testBetweenWithWrongValueCountIsSkipped() {
        val result = buildOne(entry("age_between", "age", MapSuffixOp.BETWEEN, literal("18")))
        assertTrue("值数不是 2 应跳过", result.conditions.isEmpty())
        assertTrue("应有 BETWEEN 值数警告: ${result.warnings}", result.warnings.any { it.contains("BETWEEN") })
    }

    // ------------------------------------------------------------------
    // ORDER BY / GROUP BY 不进 WHERE
    // ------------------------------------------------------------------

    @Test
    fun testOrderByDoesNotEnterConditions() {
        val result = buildOne(
            entry("create_time_orderBy", "create_time", MapSuffixOp.ORDER_BY, SqlValue.Literal("'desc'", "desc")),
            entry("age_asc", "age", MapSuffixOp.ASC),
            entry("name_desc", "name", MapSuffixOp.DESC),
        )
        assertTrue("排序键不得进 WHERE: ${result.conditions}", result.conditions.isEmpty())
        assertEquals(3, result.orderBy.size)
        assertEquals("create_time", result.orderBy[0].column.columnName)
        assertFalse("orderBy 值为 desc 时应降序", result.orderBy[0].asc)
        assertTrue(result.orderBy[1].asc)
        assertFalse(result.orderBy[2].asc)
    }

    @Test
    fun testGroupByDoesNotEnterConditions() {
        val result = buildOne(entry("name_groupBy", "name", MapSuffixOp.GROUP_BY))
        assertTrue(result.conditions.isEmpty())
        assertEquals(listOf("name"), result.groupBy.map { it.columnName })
    }

    // ------------------------------------------------------------------
    // 降级：未知后缀 / 空值 / null 字面量
    // ------------------------------------------------------------------

    @Test
    fun testUnknownSuffixWarnsAndSkips() {
        val result = buildOne(
            MapParamsEntry(
                rawKey = "name_foo",
                propertyPath = "name",
                op = null,
                values = listOf(literal("'x'")),
                unsupportedSuffix = "foo",
            ),
        )
        assertTrue(result.conditions.isEmpty())
        assertTrue("应有不支持后缀警告: ${result.warnings}", result.warnings.any { it.contains("不支持的后缀: foo") })
    }

    @Test
    fun testMissingValueWarnsAndSkips() {
        val result = buildOne(entry("name_eq", "name", MapSuffixOp.EQ))
        assertTrue(result.conditions.isEmpty())
        assertTrue("应有无值警告: ${result.warnings}", result.warnings.any { it.contains("无值") })
    }

    @Test
    fun testNullLiteralSkipped() {
        val result = buildOne(entry("name_eq", "name", MapSuffixOp.EQ, SqlValue.Literal("NULL")))
        assertTrue("null 字面量必须跳过（col = NULL 恒不成立）", result.conditions.isEmpty())
        assertTrue("应有 null 跳过警告: ${result.warnings}", result.warnings.any { it.contains("null") })
    }

    // ------------------------------------------------------------------
    // 列名解析
    // ------------------------------------------------------------------

    @Test
    fun testColumnResolvedByColumnNameIgnoringCase() {
        val result = buildOne(entry("ID_eq", "ID", MapSuffixOp.EQ, literal("1")))
        assertTrue(result.warnings.isEmpty())
        assertEquals("id", (result.conditions.single() as Condition.Simple).column.columnName)
    }

    @Test
    fun testColumnResolvedByFieldName() {
        val result = buildOne(entry("createTime_ge", "createTime", MapSuffixOp.GE, SqlValue.Placeholder("start")))
        assertTrue("驼峰字段名应映射到列: ${result.warnings}", result.warnings.isEmpty())
        assertEquals("create_time", (result.conditions.single() as Condition.Simple).column.columnName)
    }

    @Test
    fun testColumnResolvedByLastSegment() {
        val result = buildOne(entry("user.name_like", "user.name", MapSuffixOp.LIKE, literal("'张'")))
        assertTrue("路径最后一段应命中列: ${result.warnings}", result.warnings.isEmpty())
        assertEquals("name", (result.conditions.single() as Condition.Like).column.columnName)
    }

    /**
     * T-JpaGenericCoreMapParams T4：`-` 是用户框架（`CoreCurdService` `split(name, "-")`）的
     * 关联路径分隔符，`user-name` 与 `user.name` 必须解析到同一个列名。
     *
     * 本版**不展开 join**（用户那边是 `path.get("name")`，谓词落在关联路径上；我们只给平表列名），
     * 故 `-` 路径命中后额外留一条 warning——这条 warning 是「已解析但语义不完整」的唯一可见信号，
     * 与 `user.name` 的静默取末段刻意不同（`.` 是既有口径，不在此车道改）。
     */
    @Test
    fun testNestedDashPathResolvesLikeDotPath() {
        val dashed = buildOne(entry("user-name_eq", "user-name", MapSuffixOp.EQ, literal("'张'")))
        val dashedColumn = (dashed.conditions.single() as Condition.Simple).column.columnName
        assertEquals("`user-name` 应解析到末段列 name", "name", dashedColumn)
        assertTrue(
            "`-` 路径应说明 join 未展开: ${dashed.warnings}",
            dashed.warnings.any { it.contains("未展开 join") && it.contains("user-name") },
        )

        val dotted = buildOne(entry("user.name_eq", "user.name", MapSuffixOp.EQ, literal("'张'")))
        assertEquals(
            "`user-name` 与 `user.name` 必须落到同一列",
            (dotted.conditions.single() as Condition.Simple).column.columnName,
            dashedColumn,
        )
        assertTrue("既有 `.` 路径行为不得变（不新增 warning）: ${dotted.warnings}", dotted.warnings.isEmpty())
    }

    /**
     * T-JpaGenericCoreMapParams T4：首段之后的 `MM` 前缀是多对多 `root.joinSet(...)` 语义。
     *
     * 静态无从还原 join，**不猜 SQL**：整条条件跳过 + 明确 warning（猜一个平表列名会把「多对多
     * 过滤」静默降级成「主表列过滤」）。`roles-MMname` 是用户框架的原生写法（`MM` 紧贴属性名），
     * `roles-MM-name` 是同一语义的另一种拼法，两者都必须命中；首段带 `MM` 不命中（用户那边它是
     * `root.get("MMroles")`，不是 joinSet）。
     */
    @Test
    fun testManyToManyPathSkippedWithWarning() {
        for (propertyPath in listOf("roles-MMname", "roles-MM-name")) {
            val rawKey = "${propertyPath}_eq"
            val result = buildOne(entry(rawKey, propertyPath, MapSuffixOp.EQ, literal("'r'")))
            assertTrue("多对多 joinSet 不得猜 SQL: $rawKey → ${result.conditions}", result.conditions.isEmpty())
            assertTrue(
                "应有 joinSet 警告: ${result.warnings}",
                result.warnings.contains("多对多 joinSet 暂不支持静态还原: $rawKey"),
            )
        }

        // 首段带 MM 不是 joinSet 语义（用户：root.get("MMroles").get("name")）→ 仍按嵌套路径解析
        val firstSegmentMm = buildOne(entry("MMroles-name_eq", "MMroles-name", MapSuffixOp.EQ, literal("'r'")))
        assertTrue(
            "首段 MM 不应被当成 joinSet 跳过: ${firstSegmentMm.warnings}",
            firstSegmentMm.conditions.isNotEmpty(),
        )
        assertTrue(
            "首段 MM 不得出 joinSet 警告: ${firstSegmentMm.warnings}",
            firstSegmentMm.warnings.none { it.contains("joinSet") },
        )
    }

    @Test
    fun testUnmatchedColumnKeepsNameAndWarns() {
        val result = buildOne(entry("nickname_eq", "nickname", MapSuffixOp.EQ, literal("'x'")))
        assertEquals("nickname", (result.conditions.single() as Condition.Simple).column.columnName)
        assertTrue("应有列名未匹配警告: ${result.warnings}", result.warnings.any { it.contains("nickname") })
    }

    // ------------------------------------------------------------------
    // 读转换：SELECT / COUNT / PAGE
    // ------------------------------------------------------------------

    @Test
    fun testSelectConversion() {
        val conversion = MapParamsConverter.convert(
            model(where = listOf(entry("name_eq", "name", MapSuffixOp.EQ, literal("'张'")))),
            table,
        )
        val statement = conversion.statement
        assertNotNull(statement)
        statement as SelectStatement
        assertEquals("user", statement.table.tableName)
        assertTrue("SELECT 空列清单 = 全列", statement.selectColumns.isEmpty())
        assertEquals(1, statement.conditions.size)
        assertNull(statement.limit)
        assertTrue("有 WHERE 时不应有全表警告: ${conversion.warnings}", conversion.warnings.isEmpty())
    }

    @Test
    fun testCountConversion() {
        val conversion = MapParamsConverter.convert(
            model(kind = MapParamsKind.COUNT, where = listOf(entry("age_ge", "age", MapSuffixOp.GE, literal("18")))),
            table,
        )
        val statement = conversion.statement as SelectStatement
        val column = statement.selectColumns.single()
        assertEquals("COUNT", column.function)
        assertEquals("*", column.columnName)
        assertEquals(1, statement.conditions.size)
    }

    @Test
    fun testPageConversionGeneratesLimits() {
        val conversion = MapParamsConverter.convert(
            model(kind = MapParamsKind.PAGE, page = MapParamsPage(page = 1, size = 10)),
            table,
        )
        val statement = conversion.statement as SelectStatement
        val limit = statement.limit
        assertNotNull(limit)
        limit!!
        // Spring Data 零基 page=1 → offset = 1 * 10
        assertEquals("10", (limit.offset as SqlValue.Literal).raw)
        assertEquals("10", (limit.count as SqlValue.Literal).raw)
    }

    @Test
    fun testFirstPageOmitsOffset() {
        val conversion = MapParamsConverter.convert(
            model(kind = MapParamsKind.PAGE, page = MapParamsPage(page = 0, size = 20)),
            table,
        )
        val limit = (conversion.statement as SelectStatement).limit
        assertNotNull(limit)
        assertNull("首页省略 OFFSET", limit!!.offset)
        assertEquals("20", (limit.count as SqlValue.Literal).raw)
    }

    @Test
    fun testPageWithoutSizeWarns() {
        val conversion = MapParamsConverter.convert(
            model(kind = MapParamsKind.PAGE, page = MapParamsPage(page = 0, size = null)),
            table,
        )
        assertNull((conversion.statement as SelectStatement).limit)
        assertTrue("应有缺 size 警告: ${conversion.warnings}", conversion.warnings.any { it.contains("size") })
    }

    @Test
    fun testEmptyWhereStillSelectsAllWithWarning() {
        val conversion = MapParamsConverter.convert(model(), table)
        assertNotNull(conversion.statement)
        assertTrue("应有全表查询警告: ${conversion.warnings}", conversion.warnings.any { it.contains("无 WHERE 条件") })
    }

    // ------------------------------------------------------------------
    // 排序来源合并 / 阻断降级 / 写种类
    // ------------------------------------------------------------------

    @Test
    fun testSortArgumentMergedIntoOrderBy() {
        val conversion = MapParamsConverter.convert(
            model(orderBy = listOf(MapParamsOrder("create_time", asc = false))),
            table,
        )
        val statement = conversion.statement as SelectStatement
        val order = statement.orderBy.single()
        assertEquals("create_time", order.column.columnName)
        assertFalse(order.asc)
        assertTrue(statement.conditions.isEmpty())
    }

    @Test
    fun testUnresolvedReturnsNoStatement() {
        val conversion = MapParamsConverter.convert(
            model(unresolved = true, reason = "Map 实参的键/值不可完全静态解析"),
            table,
        )
        assertNull(conversion.statement)
        assertEquals(listOf("Map 实参的键/值不可完全静态解析"), conversion.warnings)
    }

    @Test
    fun testNonBlockingReasonBecomesWarning() {
        val conversion = MapParamsConverter.convert(
            model(where = listOf(entry("name_eq", "name", MapSuffixOp.EQ, literal("'x'"))), reason = "分页实参不可静态解析"),
            table,
        )
        assertNotNull(conversion.statement)
        assertTrue("非阻断说明应并入 warnings: ${conversion.warnings}", conversion.warnings.any { it == "分页实参不可静态解析" })
    }

    @Test
    fun testWriteKindsAreNotConvertedHere() {
        val delete = MapParamsConverter.convert(model(kind = MapParamsKind.DELETE), table)
        assertNull(delete.statement)
        assertTrue(delete.warnings.any { it.contains("MapParamsWriteConverter") })

        val update = MapParamsConverter.convert(model(kind = MapParamsKind.UPDATE), table)
        assertNull(update.statement)
        assertTrue(update.warnings.any { it.contains("MapParamsWriteConverter") })
    }
}
