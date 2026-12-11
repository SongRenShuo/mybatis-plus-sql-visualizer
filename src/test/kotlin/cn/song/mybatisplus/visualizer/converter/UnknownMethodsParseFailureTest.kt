package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D278 缺口 E：`when` 里**已识别**的方法解析失败时也要留痕（此前「识别了就赋值，赋值函数返回
 * null 就无声丢弃」）。
 *
 * 首批只改三个**已确认为解析失败**的分支：`last` 的非 limit 文本、`having`、`orderByStr`。
 * 其余分支返回 null 属正确空语义（`select()` 无参等），不动。
 *
 * 关键约束（计划册 §一 缺口 E）：既有契约 `EdgeCaseTest.last非法片段_安全忽略` 断言的是
 * 「不影响其他条件、不产出 LIMIT」，**没有**断言「不进 unknownMethods」——所以加留痕不会让它变红；
 * 若变红说明改到了渲染行为。本类额外按「limit 前缀」区分两层语义。
 */
class UnknownMethodsParseFailureTest {

    private val table = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "car_device_info",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
        ),
    )

    private fun eqCall(column: String, value: String) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    private fun parse(vararg calls: WrapperCall) =
        QueryWrapperParser(table).parse(WrapperChain(WrapperType.LAMBDA_QUERY, "DeviceInfoEntity", calls.toList()))

    // ------------------------------------------------------------------
    // last：非 limit 文本 = 解析失败（留痕）；limit 前缀但形态非法 = 既有安全口径（不留痕）
    // ------------------------------------------------------------------

    @Test
    fun `缺口E_last非limit文本留痕`() {
        // MP 的 last("AND flag = 1") 是原生尾缀透传；SELECT 链渲不出来 → 真的丢了
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("AND flag = 1")))),
        )
        // D299：留痕粒度 = 方法名 + 实参摘要（旧期望 `listOf("last")`）
        assertEquals(listOf("last(AND flag = 1)"), statement.unknownMethods)
        // 渲染行为不变（既有契约）
        val sql = SqlGenerator.generate(statement)
        assertTrue("条件应保留：$sql", sql.contains("id = 1"))
        assertTrue("非法尾缀不得拼进 SQL：$sql", !sql.contains("flag"))
        assertTrue("不产出 LIMIT：$sql", !sql.contains("LIMIT"))
    }

    @Test
    fun `缺口E_last为limit前缀但形态非法不留痕`() {
        // `limit abc`：意图是 LIMIT 位，形态不合法 → 既有安全口径「不产 LIMIT」，不算「丢东西」
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("limit abc")))),
        )
        assertEquals(
            "limit 前缀的非法形态属既有安全忽略口径，留痕会变成噪音红字",
            emptyList<String>(),
            statement.unknownMethods,
        )
    }

    @Test
    fun `缺口E_last合法limit不留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("limit 10")))),
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("LIMIT 10"))
    }

    // ------------------------------------------------------------------
    // having：解析失败留痕，成功不留痕
    // ------------------------------------------------------------------

    @Test
    fun `缺口E_having无可用实参留痕`() {
        // 实参既不是可透传字符串、也不是 NestedArg（此处是 null 值）→ HAVING 消失
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("having", listOf(WrapperArg.ValueArg(SqlValue.Placeholder("someVar")))),
        )
        // D299：带实参摘要（旧期望 `listOf("having")`）
        assertEquals(listOf("having(someVar)"), statement.unknownMethods)
    }

    @Test
    fun `缺口E_having空字符串留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("having", listOf(WrapperArg.ValueArg(SqlValue.Literal("   ")))),
        )
        // D299：带实参摘要（旧期望 `listOf("having")`）；空白实参原样保留在摘要里
        assertEquals(listOf("having(   )"), statement.unknownMethods)
    }

    @Test
    fun `缺口E_having字符串版成功不留痕`() {
        val statement = parse(
            WrapperCall("having", listOf(WrapperArg.ValueArg(SqlValue.Literal("count(*) > 3")))),
        )
        assertEquals(
            "解析成功不得留痕（否则正常预览变告警）",
            emptyList<String>(),
            statement.unknownMethods,
        )
        assertTrue(SqlGenerator.generate(statement).contains("HAVING count(*) > 3"))
    }

    // ------------------------------------------------------------------
    // orderByStr：零产出留痕
    // ------------------------------------------------------------------

    @Test
    fun `缺口E_orderByStr零产出留痕`() {
        // 实参不是可用列（占位符既非 ColumnArg 也非字符串字面量）
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("orderByStr", listOf(WrapperArg.ValueArg(SqlValue.Placeholder("sortVar")))),
        )
        // D299：带实参摘要（旧期望 `listOf("orderByStr")`）
        assertEquals(listOf("orderByStr(sortVar)"), statement.unknownMethods)
        assertTrue("不得凭空产出 ORDER BY：${SqlGenerator.generate(statement)}", !SqlGenerator.generate(statement).contains("ORDER BY"))
    }

    @Test
    fun `缺口E_orderByStr正常列不留痕`() {
        val statement = parse(
            WrapperCall("orderByStr", listOf(WrapperArg.ValueArg(SqlValue.Literal("t.create_time")))),
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("ORDER BY t.create_time ASC"))
    }

    // ------------------------------------------------------------------
    // 与既有契约 / 既有分支的边界
    // ------------------------------------------------------------------

    /** 计划册点名的既有契约：加留痕不得改变 SQL 产物。 */
    @Test
    fun `缺口E_非法last与非法limit共存的既有产物不变`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("order by name")))),
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("limit abc")))),
        )
        val sql = SqlGenerator.generate(statement)
        assertTrue("条件应保留", sql.contains("WHERE id = 1"))
        assertTrue("非法 limit 不输出", !sql.contains("LIMIT"))
        assertEquals("只有非 limit 的那条留痕（D299：带实参摘要）", listOf("last(order by name)"), statement.unknownMethods)
    }

    /**
     * 空语义分支不得被误当成失败（`select()` 无参保持零留痕）。
     *
     * D331-D2 变动：`in()` **空值集合**原本也在本用例里（D292 V10 口径：真实源码走不到，只手工
     * 夹具可达，故静默是安全的）。D331-D1 让 psi 层逐元素展开集合字面量后，`in(col, List.of())`
     * 会真的产出「零个值」，静默省略就成了用户可见的「条件凭空消失」——它已移入 A 档留痕，
     * 断言随之拆到 [缺口E_in空值集合留痕]。
     */
    @Test
    fun `缺口E_空语义分支不留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("select", emptyList()),
        )
        assertEquals(
            "select() 返回 null 是正确的空语义（合法全列），不得留痕：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
    }

    /**
     * D331-D2：`in` / `notIn` 的**空值集合**必须留痕（条件仍省略，但不许静默）。
     *
     * 与 [缺口E_空语义分支不留痕] 成对：同一个「零产出」结果，`select()` 是合法空语义、
     * `in(空集合)` 是用户写下的条件凭空消失——两者的可见性口径必须相反。
     */
    @Test
    fun `缺口E_in空值集合留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("in", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))),
        )
        assertEquals(
            "in 空值集合必须留痕（D331-D2）：${statement.unknownMethods}",
            listOf("in(status)"),
            statement.unknownMethods,
        )
        assertTrue(
            "条件仍应省略（不产出 IN ()）：${SqlGenerator.generate(statement)}",
            !SqlGenerator.generate(statement).contains("IN"),
        )
    }

    /**
     * D299 推翻的旧契约：同一个方法名多次失败只留一条。
     *
     * 旧粒度按**方法名**去重，两条实参不同的 `last(...)` 被合并成一条，改掉一条后红字消失、
     * 另一条仍丢却不再提示。新契约是「方法 + 实参原文」相同才合并——本用例改为钉住这一点，
     * 与 [未知方法_同一实参重复失败只留一条] 成对（不同实参 → 两条；相同实参 → 一条）。
     */
    @Test
    fun `缺口E_同一方法名不同实参各留一条`() {
        val statement = parse(
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("AND a = 1")))),
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("AND b = 2")))),
        )
        assertEquals(
            "两处丢失不同实参 → 必须是两条可区分标签（旧行为只留一条 `last`）",
            listOf("last(AND a = 1)", "last(AND b = 2)"),
            statement.unknownMethods,
        )
    }

    /** D299：方法 + 实参原文**完全相同**的两次失败仍只留一条（降噪语义保留）。 */
    @Test
    fun `未知方法_同一实参重复失败只留一条`() {
        val statement = parse(
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("AND a = 1")))),
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("AND a = 1")))),
        )
        assertEquals(listOf("last(AND a = 1)"), statement.unknownMethods)
    }
}
