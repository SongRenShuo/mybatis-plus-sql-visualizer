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
 * D286（缺口 E 剩余分支）：`when` 里**其余**「识别了就赋值、赋值函数返回空就无声丢弃」的分支
 * 逐个审定 null 语义。
 *
 * D278 只改了首批三支（`last` 非 limit 文本 / `having` / `orderByStr`）。本类覆盖剩余**确认为
 * 解析失败**的分支：
 *  - `groupBy` / `groupByStr`：一个列都解析不出来 → GROUP BY 整条消失
 *  - `orderByAsc` / `orderByDesc` / `orderBy`：一个排序项都解析不出来 → 排序消失
 *  - `selectMax/Sum/Min/Avg/Len/Count`：聚合列解析不出来 → SELECT 列表少一列
 *  - `selectFunc`：模板/枚举/列任意一处还原不了 → 聚合列消失
 *
 * **明确不改**（合法空语义，改了就是用户可见的假告警）：
 *  - `select()`：MP `select()` 无实参 == 不指定列 == 全列，是**正常语义**（`Query.select(R...)`
 *    默认重载 → `select(true, columns)` → `doSelect` 判 `isNotEmpty(columns)` 才写 sqlSelect，
 *    空数组等于不写 → 全列）。加留痕会让一条完全正常的预览出现「无法解析 select」。
 *  - `in()` / `notIn()`：空集合在 MP 侧渲染成 `IN ()`（`inExpression` 对空集合返回 `"()"`），
 *    本仓渲染为省略该条件（安全口径）。**D331-D2 起这条不再静默**：psi 层逐元素展开集合字面量后，
 *    `in(col, List.of())` 真的产出零个值，静默省略就是用户可见的「条件凭空消失」，故改为
 *    「省略 + 留痕」（A 档，见 `缺口E_in空集合省略条件但留痕`）。渲染产物仍不变。
 *
 * 关键约束：加留痕**只加可见性**，不得改渲染产物——每条用例都断言 SQL 不变。
 */
class UnknownMethodsStructuralBranchTest {

    private val table = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "car_device_info",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
            ColumnInfo("name", "name"),
        ),
    )

    private fun eqCall(column: String, value: String) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    /** 解析期不可还原的实参：运行时占位符（既非 ColumnArg 也非字符串字面量）。 */
    private fun opaqueArg(source: String) = WrapperArg.ValueArg(SqlValue.Placeholder(source))

    private fun parse(vararg calls: WrapperCall) =
        QueryWrapperParser(table).parse(WrapperChain(WrapperType.LAMBDA_QUERY, "DeviceInfoEntity", calls.toList()))

    private fun sqlOf(vararg calls: WrapperCall) = SqlGenerator.generate(parse(*calls))

    // ==================================================================
    // groupBy / groupByStr
    // ==================================================================

    @Test
    fun `缺口E_groupBy零产出留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("groupBy", listOf(opaqueArg("colVar"))))
        assertEquals("GROUP BY 整条丢，必须留痕（D299：带实参摘要）", listOf("groupBy(colVar)"), statement.unknownMethods)
        assertTrue(
            "不得凭空产出 GROUP BY：${SqlGenerator.generate(statement)}",
            !SqlGenerator.generate(statement).contains("GROUP BY"),
        )
        assertTrue("既有条件不受影响", SqlGenerator.generate(statement).contains("WHERE id = 1"))
    }

    @Test
    fun `缺口E_groupBy正常列不留痕`() {
        val statement = parse(WrapperCall("groupBy", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))))
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("GROUP BY status"))
    }

    @Test
    fun `缺口E_groupByStr零产出留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("groupByStr", listOf(opaqueArg("sortVar"))))
        assertEquals(listOf("groupByStr(sortVar)"), statement.unknownMethods)
        assertTrue(!SqlGenerator.generate(statement).contains("GROUP BY"))
    }

    @Test
    fun `缺口E_groupByStr正常字符串列不留痕`() {
        val statement = parse(WrapperCall("groupByStr", listOf(WrapperArg.ValueArg(SqlValue.Literal("t.status")))))
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("GROUP BY t.status"))
    }

    // ==================================================================
    // orderByAsc / orderByDesc / orderBy
    // ==================================================================

    @Test
    fun `缺口E_orderByAsc零产出留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("orderByAsc", listOf(opaqueArg("sortVar"))))
        assertEquals("排序整条丢，必须留痕（D299：带实参摘要）", listOf("orderByAsc(sortVar)"), statement.unknownMethods)
        assertTrue("不得凭空产出 ORDER BY", !SqlGenerator.generate(statement).contains("ORDER BY"))
    }

    @Test
    fun `缺口E_orderByDesc零产出留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("orderByDesc", listOf(opaqueArg("sortVar"))))
        assertEquals(listOf("orderByDesc(sortVar)"), statement.unknownMethods)
        assertTrue(!SqlGenerator.generate(statement).contains("ORDER BY"))
    }

    @Test
    fun `缺口E_orderBy零产出留痕`() {
        // orderBy(isAsc 占位/字面量, 不可还原列)：asc 判定后列仍解析不出
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("orderBy", listOf(
                WrapperArg.ValueArg(SqlValue.Literal("true")),
                WrapperArg.ValueArg(SqlValue.Placeholder("sortVar")),
            )),
        )
        assertEquals(listOf("orderBy(true, sortVar)"), statement.unknownMethods)
        assertTrue(!SqlGenerator.generate(statement).contains("ORDER BY"))
    }

    @Test
    fun `缺口E_orderByAsc正常列不留痕`() {
        val statement = parse(WrapperCall("orderByAsc", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))))
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("ORDER BY status ASC"))
    }

    @Test
    fun `缺口E_orderByDesc正常列不留痕`() {
        val statement = parse(WrapperCall("orderByDesc", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))))
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("ORDER BY status DESC"))
    }

    /**
     * MPJ 别名形态 `orderByAsc("alias", Entity::getX)` 本身产出非空（别名 + 列），不得留痕。
     * 这是 `orderItems` 的第一条返回路径，不能被「零产出」判据误伤。
     */
    @Test
    fun `缺口E_orderByAsc别名形态不留痕`() {
        val statement = parse(
            WrapperCall("orderByAsc", listOf(
                WrapperArg.ValueArg(SqlValue.Literal("st")),
                WrapperArg.ColumnArg(ColumnRef(columnName = "station_id")),
            )),
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("ORDER BY st.station_id ASC"))
    }

    /**
     * 别名形态下**列一个都没解析出来**（`orderByAsc("alias", 运行时值)`）——同样零产出，要留痕。
     * 这是 `orderItems` 的第一条返回路径上的早退，容易被漏掉。
     */
    @Test
    fun `缺口E_orderByAsc别名形态但零列留痕`() {
        val statement = parse(
            WrapperCall("orderByAsc", listOf(
                WrapperArg.ValueArg(SqlValue.Literal("st")),
                opaqueArg("colVar"),
            )),
        )
        assertEquals(listOf("orderByAsc(st, colVar)"), statement.unknownMethods)
        assertTrue(!SqlGenerator.generate(statement).contains("ORDER BY"))
    }

    // ==================================================================
    // selectMax / selectSum / selectMin / selectAvg / selectLen / selectCount
    // ==================================================================

    @Test
    fun `缺口E_六个聚合列零产出留痕`() {
        val names = listOf("selectMax", "selectSum", "selectMin", "selectAvg", "selectLen", "selectCount")
        names.forEach { name ->
            val statement = parse(eqCall("id", "1"), WrapperCall(name, listOf(opaqueArg("colVar"))))
            assertEquals("$name 聚合列丢必须留痕（D299：带实参摘要）", listOf("$name(colVar)"), statement.unknownMethods)
            assertTrue(
                "$name 不得凭空产出聚合列：${SqlGenerator.generate(statement)}",
                !SqlGenerator.generate(statement).contains("("),
            )
        }
    }

    @Test
    fun `缺口E_聚合列正常列不留痕`() {
        listOf("selectMax", "selectSum", "selectMin", "selectAvg", "selectLen", "selectCount").forEach { name ->
            val statement = parse(WrapperCall(name, listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))))
            assertEquals("$name 正常列不得留痕：${statement.unknownMethods}", emptyList<String>(), statement.unknownMethods)
        }
    }

    // ==================================================================
    // selectFunc
    // ==================================================================

    @Test
    fun `缺口E_selectFunc缺FuncArg留痕`() {
        // 第二参不是 FuncArg（异常/降级形态）→ parseSelectFunc 首行早退
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("selectFunc", listOf(
                WrapperArg.ValueArg(SqlValue.Literal("COUNT(%s)")),
                opaqueArg("funcVar"),
            )),
        )
        assertEquals(listOf("selectFunc(COUNT(%s), funcVar)"), statement.unknownMethods)
    }

    @Test
    fun `缺口E_selectFunc未知枚举留痕`() {
        // 枚举映射表外 → enumFunctionOf 返回 null（既有契约：忽略该列不崩溃，现在额外可见）
        val statement = parse(
            WrapperCall("selectFunc", listOf(
                WrapperArg.ValueArg(SqlValue.Placeholder("DefaultFuncEnum.UNKNOWN_FUNC")),
                WrapperArg.FuncArg(columns = listOf(ColumnRef(columnName = "id")), values = emptyList()),
                WrapperArg.ValueArg(SqlValue.Literal("x")),
            )),
        )
        assertEquals(listOf("selectFunc(DefaultFuncEnum.UNKNOWN_FUNC, …, x)"), statement.unknownMethods)
    }

    @Test
    fun `缺口E_selectFunc列数不足留痕`() {
        // 模板两个 %s 但只 accept 一列 → 无法完整渲染
        val statement = parse(
            WrapperCall("selectFunc", listOf(
                WrapperArg.ValueArg(SqlValue.Literal("CONCAT(%s, %s)")),
                WrapperArg.FuncArg(columns = listOf(ColumnRef(columnName = "name")), values = emptyList()),
                WrapperArg.ValueArg(SqlValue.Literal("c")),
            )),
        )
        assertEquals(listOf("selectFunc(CONCAT(%s, %s), …, c)"), statement.unknownMethods)
        assertTrue(!SqlGenerator.generate(statement).contains("LENGTH("))
    }

    @Test
    fun `缺口E_selectFunc正常模板不留痕`() {
        val statement = parse(
            WrapperCall("selectFunc", listOf(
                WrapperArg.ValueArg(SqlValue.Literal("COUNT(%s)")),
                WrapperArg.FuncArg(columns = listOf(ColumnRef(columnName = "id")), values = emptyList()),
                WrapperArg.ValueArg(SqlValue.Literal("total")),
            )),
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("COUNT(id) AS total"))
    }

    // ==================================================================
    // 明确不改的分支（合法空语义）——反向守卫，防后人「顺手补上」
    // ==================================================================

    /**
     * `select()` 无实参 = MP 的「不指定列」= 全列。这是**正常语义**：
     * `Query.select(R... columns)` → `select(true, columns)` → `doSelect` 判
     * `CollectionUtils.isNotEmpty(columns)` 才写 sqlSelect；空数组等于不写 → 全列。
     *
     * 加留痕会让一条完全正常的预览出现「无法解析 select」——直接的用户可见回归。
     */
    @Test
    fun `缺口E_select空实参是合法空语义不留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("select", emptyList()))
        assertEquals(
            "select() 无实参表示全列，是合法语义，不得留痕：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
        assertTrue("全列照常渲染", SqlGenerator.generate(statement).contains("SELECT id, status, name"))
    }

    /**
     * `in()` / `notIn()` 空集合：MP 渲染 `IN ()`（`inExpression` 对空集合返回 `"()"`，多数方言
     * 语法错），本仓渲染为**省略该条件**（安全口径）——这一点不变。
     *
     * D331-D2 翻转的是**可见性**：D292 V10 时这条早退「仅手工夹具可达」（真实源码
     * `in(col, List.of())` 在 psi 层是 `ValueArg(Placeholder("List.of()"))`，非空），所以静默是安全的；
     * D331-D1 让 psi 层把集合字面量逐元素展开后，空字面量真的产出零个实参，静默省略就成了用户
     * 可见的「我写的 in 条件凭空消失了」。故现在条件仍省略、但必须留痕（A 档）。
     */
    @Test
    fun `缺口E_in空集合省略条件但留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("in", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))),
            WrapperCall("notIn", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))),
        )
        assertEquals(
            "in/notIn 空集合必须留痕（D331-D2）：${statement.unknownMethods}",
            listOf("in(status)", "notIn(status)"),
            statement.unknownMethods,
        )
        val sql = SqlGenerator.generate(statement)
        assertTrue("条件仍应省略（不产出 IN ()）：$sql", !sql.contains("IN"))
        assertTrue("其余条件照常渲染：$sql", sql.contains("WHERE id = 1"))
    }

    /**
     * `select(Class, Predicate)` 谓词过滤命中零列：**过滤结果为空是合法结论**（例如
     * `select(i -> false)` 只要主键），不是解析失败。`selectColumnsByPredicate` 返回空且
     * `select` 分支由此走「全列」——这是既有语义，不留痕。
     */
    @Test
    fun `缺口E_select谓词过滤命中零列不留痕`() {
        val statement = parse(
            WrapperCall("select", listOf(
                WrapperArg.EntityRefArg(table),
                WrapperArg.PredicateArg(include = listOf("no_such_column"), exclude = emptyList()),
            )),
        )
        assertEquals(
            "谓词过滤出零列是合法结论（select(i -> false) 语义），不得留痕：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
    }

    // ==================================================================
    // 与既有留痕同池、去重、不误伤其他分支
    // ==================================================================

    /**
     * D299 改变了这里的期望：旧断言是 `listOf("groupBy", "orderByAsc")`——两对方法名各合并成一条，
     * 正是「假消失」的形态。新粒度下实参不同即不同丢失，四条各留一条、按出现顺序。
     * 「完全相同才合并」由 [缺口E_结构分支同一实参重复失败只留一条] 钉住。
     */
    @Test
    fun `缺口E_结构分支不同实参各自留痕`() {
        val statement = parse(
            WrapperCall("groupBy", listOf(opaqueArg("a"))),
            WrapperCall("groupBy", listOf(opaqueArg("b"))),
            WrapperCall("orderByAsc", listOf(opaqueArg("c"))),
            WrapperCall("orderByAsc", listOf(opaqueArg("d"))),
        )
        assertEquals(
            listOf("groupBy(a)", "groupBy(b)", "orderByAsc(c)", "orderByAsc(d)"),
            statement.unknownMethods,
        )
    }

    /** D299：方法 + 实参原文完全相同的重复失败仍只留一条（降噪语义保留）。 */
    @Test
    fun `缺口E_结构分支同一实参重复失败只留一条`() {
        val statement = parse(
            WrapperCall("groupBy", listOf(opaqueArg("a"))),
            WrapperCall("groupBy", listOf(opaqueArg("a"))),
            WrapperCall("orderByAsc", listOf(opaqueArg("c"))),
        )
        assertEquals(listOf("groupBy(a)", "orderByAsc(c)"), statement.unknownMethods)
    }

    @Test
    fun `缺口E_结构分支与D278既有三支并存`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("groupBy", listOf(opaqueArg("a"))),
            WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal("AND flag = 1")))),
            WrapperCall("having", listOf(opaqueArg("h"))),
        )
        assertEquals(
            listOf("groupBy(a)", "last(AND flag = 1)", "having(h)"),
            statement.unknownMethods,
        )
    }

    /** 全部结构方法都正常时清单为空（不得把正常预览变告警）。 */
    @Test
    fun `缺口E_结构方法全部正常时不留痕`() {
        val statement = parse(
            WrapperCall("select", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))),
            WrapperCall("selectMax", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "id")))),
            WrapperCall("groupBy", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))),
            WrapperCall("orderByDesc", listOf(WrapperArg.ColumnArg(ColumnRef(columnName = "status")))),
            eqCall("id", "1"),
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
    }
}
