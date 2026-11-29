package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-EmitLossResidual 合并态交互探针（主控加，八路合并验证用）。
 *
 * ## 为什么需要
 *
 * 本轮八条修复里有三条会**同时影响同一条链的同一个决策**：
 *
 * | 任务 | 影响面 |
 * |---|---|
 * | D295 | 零条件 + 有未识别项 → **拒绝产出**（新闸门） |
 * | D299 | 留痕粒度从方法名升级为 `方法名(实参摘要)` |
 * | D301/D302 | 把 `groupBy`/`having`/`join`/`union` 等**结构性**段名也写进留痕池 |
 *
 * D295 的闸门判据是 `conditions.isEmpty() && unknownMethods.isNotEmpty()`。若 D301/D302 把
 * 结构段名写进同一个池子，那么**「零 WHERE 的合法聚合查询」会被误判成「条件全丢了」而拒绝产出**。
 * 这是本轮唯一的跨任务功能回归面，单分支测试都看不出来。
 *
 * 另外 D297 的 OR 挂载点复位（`a AND c` 而非 `a OR c`）与 D299 的粒度升级改的是同一个函数
 * 的两个方面，也要确认互不覆盖。
 */
class EmitLossResidualInteractionProbeTest {

    private val table = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "device_info",
        columns = listOf(
            cn.song.mybatisplus.visualizer.model.ColumnInfo("id", "id", isId = true),
            cn.song.mybatisplus.visualizer.model.ColumnInfo("status", "status"),
            cn.song.mybatisplus.visualizer.model.ColumnInfo("name", "name"),
        ),
    )

    private fun parse(vararg calls: cn.song.mybatisplus.visualizer.model.WrapperCall) =
        QueryWrapperParser(table).parse(
            WrapperChain(WrapperType.LAMBDA_QUERY, "DeviceInfoEntity", calls.toList()),
        )

    private fun lit(v: String) = cn.song.mybatisplus.visualizer.model.WrapperArg.ValueArg(
        cn.song.mybatisplus.visualizer.model.SqlValue.Literal(v),
    )

    private fun opaque(v: String) = cn.song.mybatisplus.visualizer.model.WrapperArg.ValueArg(
        cn.song.mybatisplus.visualizer.model.SqlValue.Placeholder(v),
    )

    private fun call(name: String, vararg args: cn.song.mybatisplus.visualizer.model.WrapperArg) =
        cn.song.mybatisplus.visualizer.model.WrapperCall(name, args.toList())

    // ------------------------------------------------------------------
    // 探针 1：D299 粒度 × D297 OR 复位，同一链上互不覆盖
    //   两个失败条件各自带实参标签（D299），且 SQL 分组按复位语义（D297）。
    // ------------------------------------------------------------------
    @Test
    fun `合并态_粒度升级与OR复位同时生效`() {
        val statement = parse(
            call("eq", lit("id"), lit("1")),
            call("or"),
            call("eq", opaque("bad1"), lit("x")),
            call("like", opaque("bad2"), lit("y")),
            call("eq", lit("id"), lit("2")),
        )
        val sql = cn.song.mybatisplus.visualizer.sql.SqlGenerator.generate(statement, compact = true)
        assertTrue("D297：or 被丢失条件消耗后应复位，产出 AND 而非 OR，实际=$sql", sql.contains("id = 1 AND id = 2"))
        assertFalse("不该出现 OR 分组，实际=$sql", sql.contains(" OR "))
        assertEquals(
            "D299：两个失败条件各带实参摘要、按出现顺序",
            listOf("eq(bad1, x)", "like(bad2, y)"),
            statement.unknownMethods,
        )
    }

    // ------------------------------------------------------------------
    // 探针 2：D295 闸门的判据边界——**零条件但无留痕**必须放行
    //   （用户就是查全表；这是本轮最容易误伤的一条）
    // ------------------------------------------------------------------
    @Test
    fun `合并态_零条件且无留痕不触发拒绝判据`() {
        val statement = parse(call("orderByAsc", lit("id")))
        assertTrue("零条件", statement.conditions.isEmpty())
        assertTrue("无留痕则闸门不该触发，实际=${statement.unknownMethods}", statement.unknownMethods.isEmpty())
        assertFalse(
            "shouldRefuseConditionless 必须为 false（否则合法全表查询被拒）",
            cn.song.mybatisplus.visualizer.converter.shouldRefuseConditionless(statement),
        )
    }

    // ------------------------------------------------------------------
    // 探针 3：D295 闸门该触发的形态仍然触发
    //   零条件 + 有未识别条件 → 拒绝（避免输出缺 WHERE 的全表 SQL）
    // ------------------------------------------------------------------
    @Test
    fun `合并态_零条件且有留痕触发拒绝判据`() {
        val statement = parse(call("eq", opaque("badCol"), lit("x")))
        assertTrue("条件应全丢", statement.conditions.isEmpty())
        assertTrue("应留痕，实际=${statement.unknownMethods}", statement.unknownMethods.isNotEmpty())
        assertTrue(
            "shouldRefuseConditionless 应为 true",
            cn.song.mybatisplus.visualizer.converter.shouldRefuseConditionless(statement),
        )
        val refusal = cn.song.mybatisplus.visualizer.converter.conditionlessUnknownsRefusal(
            "TestFamily", statement.unknownMethods,
        )
        assertNotNull(refusal)
        assertTrue("拒绝文案要说明「不提供预览」，实际=$refusal", refusal.contains("不提供预览"))
    }

    // ------------------------------------------------------------------
    // 探针 4：D297 删除族尾缀 × D299 粒度——尾缀渲染后不留痕（不留 `last(...)`）
    // ------------------------------------------------------------------
    @Test
    fun `合并态_删除族尾缀渲染后不残留last标签`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_DELETE, "DeviceInfoEntity",
            listOf(call("eq", lit("1")), call("last", lit("AND flag = 1"))),
        )
        val statement = LambdaDeleteConverter.convert(chain, table, null) as
            cn.song.mybatisplus.visualizer.model.DeleteStatement
        assertEquals("尾缀应被搬进 rawTail", "AND flag = 1", statement.rawTail)
        assertFalse(
            "尾缀已渲染，不该再留 last 标签，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("last") },
        )
    }

    // ------------------------------------------------------------------
    // 探针 5：D296 的 Str 族展开 × D299 的粒度——正常链零留痕
    // ------------------------------------------------------------------
    @Test
    fun `合并态_Str族正常解析不留痕`() {
        val statement = QueryWrapperParser(table).parse(
            WrapperChain(
                WrapperType.MPJ_LAMBDA_QUERY, "DeviceInfoEntity",
                listOf(
                    call("groupByStr", lit("status"), lit("name")),
                    call("orderByDescStr", lit("status")),
                ),
            ),
        ) as cn.song.mybatisplus.visualizer.model.SelectStatement
        assertEquals(listOf("status", "name"), statement.groupBy.map { it.columnName })
        assertTrue(
            "正常链不该有留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.isEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // 探针 6：闸门只认「条件族」留痕——只有结构族丢失的零条件查询必须放行
    //   （Querydsl Q7 实证：`selectFrom(x).groupBy(bad)` 本来就没有 WHERE，
    //    拿分组列的失败当「条件全丢」的证据会把整条查询拒掉）
    // ------------------------------------------------------------------
    @Test
    fun `合并态_只有结构族留痕不得拒绝查询`() {
        val statement = parse(
            call("groupBy", opaque("badGroup")),
            call("orderBy", opaque("sortVar")),
        )
        assertTrue("零条件", statement.conditions.isEmpty())
        assertTrue(
            "留痕应全是结构族，实际=${statement.unknownMethods}",
            statement.unknownMethods.isNotEmpty(),
        )
        assertFalse(
            "只有结构族丢失时不得拒绝（否则合法的无过滤查询整条被拒）",
            shouldRefuseConditionless(statement),
        )
    }

    // ------------------------------------------------------------------
    // 探针 7：闸门只对 SELECT 生效——写语句条件全丢也要照常渲染 + 红字
    //   （MDS `deleteFrom(t).where(cond)`：整段拒绝会让用户连语句都看不到，
    //     Wrapper 路径对写语句的既有口径也是「渲染 + BlockAttack 红字」）
    // ------------------------------------------------------------------
    @Test
    fun `合并态_写语句条件全丢不拒绝产出`() {
        val statement = LambdaDeleteConverter.convert(
            WrapperChain(
                WrapperType.LAMBDA_DELETE, "DeviceInfoEntity",
                listOf(call("eq", opaque("badCol"), lit("x"))),
            ),
            table,
            null,
        )
        assertTrue("条件应全丢", statement.conditions.isEmpty())
        assertTrue("应有条件族留痕，实际=${statement.unknownMethods}", statement.unknownMethods.isNotEmpty())
        assertFalse(
            "写语句不走拒绝闸门（与 BlockAttack 口径一致：渲染 + 红字）",
            shouldRefuseConditionless(statement),
        )
    }
}