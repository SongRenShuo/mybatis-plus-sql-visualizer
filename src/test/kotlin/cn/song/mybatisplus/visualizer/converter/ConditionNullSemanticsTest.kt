package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D292：条件族 20 余个 `return null` 的**两档语义**逐条钉住。
 *
 * 背景（计划册 §五 + 主控侦察更正）：条件族走 [QueryWrapperParser] 的 `addConditionFlagged`，
 * 返回 null 时该条件从 WHERE 里消失。null 分两档：
 *
 *  **A 档 —— 实参形态不可静态还原（真丢，必须留痕）**
 *  `apply`/`exists`/`notExists`/`applyFunc` 的纯运行期片段、`inSql`/`compareSql` 的片段位、
 *  `setEntity` 实体表无列、`simple`（eq/ne/gt/ge/lt/le）列或值还原不出、`eqOrIsNull`、`allEq`、
 *  `like` 六支、`between`、`in/notIn` 列位与空值集合（D331-D2）、`isNull/isNotNull` 列位、`and/or/nested/not/func`
 *  的实参位与「体内有调用但全失败」的组。
 *
 *  **B 档 —— 条件语义本来就为空（合法，绝不能留痕）**
 *  `and/or/nested/not/func` 体内**零调用**（`and(w -> {})`）、`apply("")`（`Condition.Raw("")`
 *  由生成层空串剔除）。
 *
 *  **D331-D2 变动**：`in/notIn` 的**空值集合**早退原本列在 B 档（V10：真实源码走不到，只有手工
 *  夹具可达）。D331-D1 让 psi 层把集合字面量逐元素展开后，空字面量展开成零个实参，该早退成为
 *  真实源码可达路径——静默省略会变成用户可见的「条件凭空消失」，故它已移入 A 档
 *  （见 `A_in空值集合省略并留痕`）。
 *
 * 两条硬约束（本类每条用例都在守）：
 *  1. 留痕**只加可见性**、不进条件列表 —— 因此 [Condition] 条数、SQL 渲染产物都不变；
 *  2. 条件丢失时 **`or()` 不得跨条件顺延**（D297/A6）：MP 的 `or()` 是立即追加 OR 关键字，
 *     早已被丢失的那条条件消耗；复位后 `eq(a).or().eq(bad).eq(c)` 产出 `a AND c`（V11 护栏）。
 */
class ConditionNullSemanticsTest {

    private val table = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "car_device_info",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
            ColumnInfo("name", "name"),
        ),
    )

    /** 无列的表（setEntity 展开不出任何 `col = ?` 的形态）。 */
    private val emptyColumnTable = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "car_device_info",
        columns = emptyList(),
    )

    private fun eqCall(column: String, value: String) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    private fun col(name: String) = WrapperArg.ColumnArg(ColumnRef(columnName = name))

    private fun lit(value: String) = WrapperArg.ValueArg(SqlValue.Literal(value))

    /** 解析期不可还原的实参：运行时占位符（既非 ColumnArg 也非字符串字面量）。 */
    private fun opaque(source: String) = WrapperArg.ValueArg(SqlValue.Placeholder(source))

    private fun nested(vararg calls: WrapperCall) =
        WrapperArg.NestedArg(WrapperChain(WrapperType.NESTED, "DeviceInfoEntity", calls.toList()))

    private fun parse(vararg calls: WrapperCall, tableInfo: TableInfo = table) =
        QueryWrapperParser(tableInfo).parse(WrapperChain(WrapperType.LAMBDA_QUERY, "DeviceInfoEntity", calls.toList()))

    private fun sqlOf(vararg calls: WrapperCall) = SqlGenerator.generate(parse(*calls))

    // ==================================================================
    // A 档（最严重）：apply / exists / notExists / applyFunc 的纯运行期片段
    // ==================================================================

    @Test
    fun `A_apply纯运行期片段留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("apply", listOf(opaque("sqlVar"))))
        assertEquals("apply 整条消失必须留痕（D299：带实参摘要）：${statement.unknownMethods}", listOf("apply(sqlVar)"), statement.unknownMethods)
        assertTrue("既有条件不受影响：${SqlGenerator.generate(statement)}", SqlGenerator.generate(statement).contains("id = 1"))
    }

    @Test
    fun `A_apply带布尔前缀的纯运行期片段留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("apply", listOf(WrapperArg.ValueArg(SqlValue.Literal("true")), opaque("sqlVar"))),
        )
        assertEquals(listOf("apply(true, sqlVar)"), statement.unknownMethods)
    }

    @Test
    fun `A_exists纯运行期片段留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("exists", listOf(WrapperArg.ValueArg(SqlValue.Literal("true")), opaque("sqlVar"))),
        )
        assertEquals("exists 整条消失必须留痕（D299：带实参摘要）", listOf("exists(true, sqlVar)"), statement.unknownMethods)
    }

    @Test
    fun `A_notExists纯运行期片段留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("notExists", listOf(WrapperArg.ValueArg(SqlValue.Literal("true")), opaque("sqlVar"))),
        )
        assertEquals(listOf("notExists(true, sqlVar)"), statement.unknownMethods)
    }

    @Test
    fun `A_applyFunc列数不足留痕`() {
        // 模板有两个 %s 但 accept 只给一列 → parseApplyFunc 的 `sql.contains("%s")` 早退
        val funcArg = WrapperArg.FuncArg(
            columns = listOf(ColumnRef(columnName = "name")),
            values = emptyList(),
        )
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("applyFunc", listOf(lit("concat(%s,%s) is not null"), funcArg)),
        )
        assertEquals("applyFunc 渲染不出来必须留痕（D299：带实参摘要）", listOf("applyFunc(concat(%s,%s) is not null, …)"), statement.unknownMethods)
    }

    @Test
    fun `A_applyLiteral片段正常不留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("apply", listOf(lit("1 = 1"))))
        assertEquals("字面量片段是合法形态，不得留痕", emptyList<String>(), statement.unknownMethods)
    }

    @Test
    fun `A_apply空字符串是合法空语义不留痕`() {
        // apply("") → Condition.Raw("")（非 null），生成层空串剔除 → 属 B 档
        val statement = parse(eqCall("id", "1"), WrapperCall("apply", listOf(lit(""))))
        assertEquals("apply(\"\") 走 Condition.Raw(\"\")，由生成层剔除，不是解析失败", emptyList<String>(), statement.unknownMethods)
    }

    // ==================================================================
    // A 档：inSql / compareSql 的片段位
    // ==================================================================

    @Test
    fun `A_inSql片段位不可还原留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("inSql", listOf(col("id"), opaque("subSqlVar"))))
        assertEquals("inSql 整条 `id IN (子查询)` 消失必须留痕（D299：带实参摘要）", listOf("inSql(id, subSqlVar)"), statement.unknownMethods)
        assertTrue("不得凭空产出 IN：${SqlGenerator.generate(statement)}", !SqlGenerator.generate(statement).contains(" IN "))
    }

    @Test
    fun `A_notInSql片段位不可还原留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("notInSql", listOf(col("id"), opaque("subSqlVar"))))
        assertEquals(listOf("notInSql(id, subSqlVar)"), statement.unknownMethods)
    }

    @Test
    fun `A_compareSql片段位不可还原留痕`() {
        listOf("eqSql", "gtSql", "geSql", "ltSql", "leSql").forEach { method ->
            val statement = parse(eqCall("id", "1"), WrapperCall(method, listOf(col("status"), opaque("subSqlVar"))))
            assertEquals("$method 片段位不可还原必须留痕（D299：带实参摘要）", listOf("$method(status, subSqlVar)"), statement.unknownMethods)
        }
    }

    @Test
    fun `A_inSql字面量片段正常不留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("inSql", listOf(col("id"), lit("SELECT id FROM t WHERE x = 1"))))
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("IN (SELECT id FROM t WHERE x = 1)"))
    }

    // ==================================================================
    // A 档：setEntity 实体表无列
    // ==================================================================

    @Test
    fun `A_setEntity实体表无列留痕`() {
        val statement = parse(
            WrapperCall("setEntity", listOf(opaque("query"))),
            eqCall("id", "1"),
            tableInfo = emptyColumnTable,
        )
        assertEquals("setEntity 一条都没展开必须留痕（否则用户只看得到 BlockAttack；D299：带实参摘要）", listOf("setEntity(query)"), statement.unknownMethods)
    }

    @Test
    fun `A_setEntity有列时正常不留痕`() {
        val statement = parse(WrapperCall("setEntity", listOf(opaque("query"))), eqCall("id", "1"))
        assertEquals(emptyList<String>(), statement.unknownMethods)
    }

    // ==================================================================
    // A 档：simple（eq/ne/gt/ge/lt/le）列 / 值不可还原
    // ==================================================================

    @Test
    fun `A_simple列不可还原留痕`() {
        val statement = parse(WrapperCall("eq", listOf(opaque("colVar"), lit("1"))))
        assertEquals("首参不是列 → 条件消失，必须留痕（D299：带实参摘要）", listOf("eq(colVar, 1)"), statement.unknownMethods)
        assertEquals("不得凭空产出条件", 0, statement.conditions.size)
    }

    @Test
    fun `A_simple值不可还原留痕`() {
        // 第二参既非 ValueArg 也非 ColumnArg（NestedArg 但不到 3 参 → 不走子查询分支）
        val statement = parse(WrapperCall("ne", listOf(col("id"), nested(eqCall("id", "1")))))
        assertEquals("右值形态不可还原 → 条件消失，必须留痕（D299：带实参摘要，嵌套体内省略号）", listOf("ne(id, …)"), statement.unknownMethods)
    }

    @Test
    fun `A_simple六个比较符各自留痕`() {
        listOf("eq" to "=", "ne" to "<>", "gt" to ">", "ge" to ">=", "lt" to "<", "le" to "<=").forEach { (method, _) ->
            val statement = parse(WrapperCall(method, listOf(opaque("colVar"), lit("1"))))
            assertEquals("$method 列不可还原必须留痕（D299：带实参摘要）", listOf("$method(colVar, 1)"), statement.unknownMethods)
        }
    }

    @Test
    fun `A_eqOrIsNull列不可还原留痕`() {
        val statement = parse(WrapperCall("eqOrIsNull", listOf(opaque("colVar"), lit("1"))))
        assertEquals(listOf("eqOrIsNull(colVar, 1)"), statement.unknownMethods)
    }

    @Test
    fun `A_eqOrIsNull值不可还原留痕`() {
        val statement = parse(WrapperCall("eqOrIsNull", listOf(col("id"), nested(eqCall("id", "1")))))
        assertEquals(listOf("eqOrIsNull(id, …)"), statement.unknownMethods)
    }

    @Test
    fun `A_allEq无Map实参留痕`() {
        val statement = parse(WrapperCall("allEq", listOf(opaque("mapVar"))))
        assertEquals("allEq 拿不到 MapArg → 一条条件都展不开，必须留痕（D299：带实参摘要）", listOf("allEq(mapVar)"), statement.unknownMethods)
    }

    @Test
    fun `A_allEq变量Map走占位语义不留痕`() {
        // MapArg 在（entries 空）= Map 变量，渲染可读占位 → 有意为之的近似，不是解析失败
        val statement = parse(WrapperCall("allEq", listOf(WrapperArg.MapArg(emptyList(), null2IsNull = false))))
        assertEquals(emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("Map 等值条件"))
    }

    // ==================================================================
    // A 档：like 六支 / between / in 列位 / isNull / isNotNull
    // ==================================================================

    @Test
    fun `A_like列不可还原留痕`() {
        listOf("like", "notLike", "likeLeft", "likeRight", "notLikeLeft", "notLikeRight").forEach { method ->
            val statement = parse(WrapperCall(method, listOf(opaque("colVar"), lit("x"))))
            assertEquals("$method 列不可还原必须留痕（D299：带实参摘要）", listOf("$method(colVar, x)"), statement.unknownMethods)
        }
    }

    @Test
    fun `A_like值不可还原留痕`() {
        val statement = parse(WrapperCall("like", listOf(col("name"), nested(eqCall("id", "1")))))
        assertEquals(listOf("like(name, …)"), statement.unknownMethods)
    }

    @Test
    fun `A_between端点缺失留痕`() {
        // 少第三参（hi 缺失）
        val statement = parse(WrapperCall("between", listOf(col("id"), lit("1"))))
        assertEquals("between 少端点 → 条件消失，必须留痕（D299：带实参摘要）", listOf("between(id, 1)"), statement.unknownMethods)
    }

    @Test
    fun `A_between列不可还原留痕`() {
        val statement = parse(WrapperCall("notBetween", listOf(opaque("colVar"), lit("1"), lit("2"))))
        // D299：带实参摘要。注意首参是运行期占位符时会被**既有布尔前缀启发式**剥掉
        // （`analyzeFlag`，属条件解析口径、不在 D299 改动范围），故摘要是剥离后的实参
        assertEquals(listOf("notBetween(1, 2)"), statement.unknownMethods)
    }

    @Test
    fun `A_in列不可还原留痕`() {
        val statement = parse(WrapperCall("in", listOf(opaque("colVar"), lit("1"))))
        assertEquals("in 列不可还原必须留痕（D299：带实参摘要）", listOf("in(colVar, 1)"), statement.unknownMethods)
    }

    @Test
    fun `A_notIn列不可还原留痕`() {
        val statement = parse(WrapperCall("notIn", listOf(opaque("colVar"), lit("1"))))
        assertEquals(listOf("notIn(colVar, 1)"), statement.unknownMethods)
    }

    @Test
    fun `A_isNull列不可还原留痕`() {
        val statement = parse(WrapperCall("isNull", listOf(opaque("colVar"))))
        assertEquals("isNull 列不可还原 → 不限空值的全表，必须留痕（D299：带实参摘要）", listOf("isNull(colVar)"), statement.unknownMethods)
    }

    @Test
    fun `A_isNotNull列不可还原留痕`() {
        val statement = parse(WrapperCall("isNotNull", listOf(opaque("colVar"))))
        assertEquals(listOf("isNotNull(colVar)"), statement.unknownMethods)
    }

    // ==================================================================
    // A 档：嵌套组的实参位 / 「体内有调用但全失败」
    // ==================================================================

    @Test
    fun `A_and首参不是lambda留痕`() {
        val statement = parse(WrapperCall("and", listOf(opaque("wrapperVar"))))
        assertEquals("and 拿不到嵌套链 → 整组消失，必须留痕（D299：摘要；首参占位符被既有布尔前缀启发式剥掉 → and()）", listOf("and()"), statement.unknownMethods)
    }

    @Test
    fun `A_nested首参不是lambda留痕`() {
        val statement = parse(WrapperCall("nested", listOf(opaque("wrapperVar"))))
        assertEquals(listOf("nested()"), statement.unknownMethods)
    }

    @Test
    fun `A_not首参不是lambda留痕`() {
        val statement = parse(WrapperCall("not", listOf(opaque("wrapperVar"))))
        assertEquals(listOf("not()"), statement.unknownMethods)
    }

    @Test
    fun `A_and体内有调用但全失败留痕`() {
        // and(w -> w.eq(badCol, 1))：体内**有一条调用**，但它解析失败 → 组空 = 真丢
        val statement = parse(
            eqCall("id", "9"),
            WrapperCall("and", listOf(nested(WrapperCall("eq", listOf(opaque("colVar"), lit("1")))))),
        )
        assertTrue(
            "体内有调用但全失败必须留痕（D299：标签形如 `and(…)`；实际=${statement.unknownMethods}）",
            statement.unknownMethods.any { it.startsWith("and(") },
        )
    }

    @Test
    fun `A_not体内有调用但全失败留痕`() {
        val statement = parse(
            eqCall("id", "9"),
            WrapperCall("not", listOf(nested(WrapperCall("eq", listOf(opaque("colVar"), lit("1")))))),
        )
        assertTrue(
            "not 体内有调用但全失败必须留痕（D299：标签形如 `not(…)`；实际=${statement.unknownMethods}）",
            statement.unknownMethods.any { it.startsWith("not(") },
        )
    }

    @Test
    fun `A_or有参但体内全失败留痕`() {
        // or(w -> w.eq(badCol, 1))：此前 group == null 时连分支都不进 → 完全无痕
        val statement = parse(
            eqCall("id", "9"),
            WrapperCall("or", listOf(nested(WrapperCall("eq", listOf(opaque("colVar"), lit("1")))))),
        )
        assertTrue(
            "or(带参) 体内有调用但全失败必须留痕（D299：标签形如 `or(…)`；实际=${statement.unknownMethods}）",
            statement.unknownMethods.any { it.startsWith("or(") },
        )
    }

    @Test
    fun `A_func首参不是lambda留痕`() {
        val statement = parse(WrapperCall("func", listOf(opaque("someVar"))))
        assertEquals(listOf("func(someVar)"), statement.unknownMethods)
    }

    @Test
    fun `A_func布尔重载体内全失败留痕`() {
        val statement = parse(
            eqCall("id", "9"),
            WrapperCall("func", listOf(
                WrapperArg.ValueArg(SqlValue.Placeholder("condVar")),
                nested(WrapperCall("eq", listOf(opaque("colVar"), lit("1")))),
            )),
        )
        assertTrue("func 布尔重载体内全失败必须留痕（D299：标签形如 `func(…)`；实际=${statement.unknownMethods}）", statement.unknownMethods.any { it.startsWith("func(") })
    }

    // ==================================================================
    // B 档：条件语义本来就为空 —— 断言**不**留痕
    // ==================================================================

    @Test
    fun `B_and体内零调用不留痕`() {
        // and(w -> {})：MP 自身也会拼出非法 `AND ()`，省略更安全 → 合法空语义
        val statement = parse(eqCall("id", "1"), WrapperCall("and", listOf(nested())))
        assertEquals("空组是合法空语义，不得留痕：${statement.unknownMethods}", emptyList<String>(), statement.unknownMethods)
        assertTrue(SqlGenerator.generate(statement).contains("WHERE id = 1"))
    }

    @Test
    fun `B_nested体内零调用不留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("nested", listOf(nested())))
        assertEquals(emptyList<String>(), statement.unknownMethods)
    }

    @Test
    fun `B_not体内零调用不留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("not", listOf(nested())))
        assertEquals("not(w -> {}) 空组是合法空语义，不得留痕", emptyList<String>(), statement.unknownMethods)
    }

    @Test
    fun `B_or有参体内零调用不留痕`() {
        val statement = parse(eqCall("id", "1"), WrapperCall("or", listOf(nested())))
        assertEquals("空 or 组是合法空语义，不得留痕", emptyList<String>(), statement.unknownMethods)
    }

    @Test
    fun `A_in空值集合省略并留痕`() {
        // D331-D2 翻转：D292 V10 时 `in(col, List.of())` 经 psi 层是
        // ValueArg(Placeholder("List.of()"))（非空）→ 渲染 IN (?)，本早退「仅手工夹具可达」，
        // 故当时不留痕（B 档）。D331-D1 让 psi 层把集合字面量逐元素展开后，空字面量变成
        // **零个实参**，本早退成为真实源码可达路径——静默省略就是用户可见的「条件凭空消失」，
        // 因此它现在是 A 档：条件仍省略（IN () 多数方言语法错），但必须留痕。
        val statement = parse(eqCall("id", "1"), WrapperCall("in", listOf(col("status"))))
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

    @Test
    fun `B_in不可静态求值的集合值渲染为IN占位符`() {
        // 钉住 psi 层**展开不了**的形态：值位是整段不可静态求值的表达式（集合变量、方法调用等）
        // → 仍是一个非空占位值 → `IN (?)`，用户可在值框里填。
        // 注：D331 起真实源码的集合**字面量**（List.of / Arrays.asList …）已被 psi 层展开，
        // 走不到本形态；本用例守的是「展开判据不得误伤非字面量表达式」。
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("in", listOf(col("status"), opaque("List.of()"))),
        )
        assertEquals("不可静态求值的集合值不是「空集合」，不得留痕", emptyList<String>(), statement.unknownMethods)
        assertTrue(
            "应渲染 IN (?)：${SqlGenerator.generate(statement)}",
            SqlGenerator.generate(statement).contains("status IN (?)"),
        )
    }

    @Test
    fun `B_selectFilter过滤零列不留痕`() {
        // 上一册 §9.1 已论证：过滤出零列是合法结论（select(i -> false) 语义）
        val statement = parse(
            WrapperCall("select", listOf(
                WrapperArg.EntityRefArg(table),
                WrapperArg.PredicateArg(include = listOf("no_such_column"), exclude = emptyList()),
            )),
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
    }

    @Test
    fun `B_全部正常条件不留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("likeLeft", listOf(col("name"), lit("张"))),
            WrapperCall("between", listOf(col("status"), lit("1"), lit("2"))),
            WrapperCall("in", listOf(col("status"), lit("1"), lit("2"))),
            WrapperCall("isNull", listOf(col("name"))),
            WrapperCall("apply", listOf(lit("1 = 1"))),
        )
        assertEquals("全部识别成功时不得有留痕：${statement.unknownMethods}", emptyList<String>(), statement.unknownMethods)
        assertEquals(6, statement.conditions.size)
    }

    // ==================================================================
    // A/B 分档的分界：`and(w -> {})` vs `and(w -> w.eq(bad, 1))`
    // ==================================================================

    @Test
    fun `AB分界_同一分支按体内有无调用分档`() {
        val empty = parse(eqCall("id", "1"), WrapperCall("and", listOf(nested())))
        val failed = parse(
            eqCall("id", "1"),
            WrapperCall("and", listOf(nested(WrapperCall("eq", listOf(opaque("colVar"), lit("1")))))),
        )
        assertEquals("体内零调用 = B 档，不留痕", emptyList<String>(), empty.unknownMethods)
        assertTrue("体内有调用但全失败 = A 档，必须留痕", failed.unknownMethods.any { it.startsWith("and(") })
    }

    // ==================================================================
    // V11 护栏：orPending 状态机不被留痕影响
    // ==================================================================

    @Test
    fun `V11_or后紧跟失败条件_orPending被复位不再顺延`() {
        // D297（A6）：MP 的 or() 是立即追加 OR 关键字（AbstractWrapper.java:255-257），已被这条
        // 丢失的条件消耗掉，不得顺延给下一条好条件——MP 产出 `a = 1 OR bad = ? AND c = 2`，
        // 本仓复位后产出其子集 `a = 1 AND c = 2`（对 SELECT 偏窄、对写族偏安全）。
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("or", emptyList()),
            WrapperCall("eq", listOf(opaque("badCol"), lit("x"))),
            eqCall("id", "2"),
        )
        assertEquals("失败条件不加入，orPending 也不得顺延（两条真实条件各自落位）", 2, statement.conditions.size)
        assertEquals(
            """
            SELECT id, status, name
            FROM car_device_info
            WHERE id = 1
                AND id = 2
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("失败的那条仍要留痕（D299：带实参摘要）", listOf("eq(badCol, x)"), statement.unknownMethods)
    }

    @Test
fun `V11_连续两个失败条件各留带实参标签且分组复位`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("or", emptyList()),
            WrapperCall("eq", listOf(opaque("bad1"), lit("x"))),
            WrapperCall("like", listOf(opaque("bad2"), lit("y"))),
            eqCall("id", "2"),
        )
        assertEquals(
            """
            SELECT id, status, name
            FROM car_device_info
            WHERE id = 1
                AND id = 2
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals("按出现顺序、带实参摘要（D299）", listOf("eq(bad1, x)", "like(bad2, y)"), statement.unknownMethods)
    }

    @Test
    fun `V11_orPending在条件成功加入后被消费`() {
        // 对照组：没有失败条件时 orPending 正常被消费（证明护栏用例不是因为 or 坏了才绿）
        val statement = parse(eqCall("id", "1"), WrapperCall("or", emptyList()), eqCall("id", "2"))
        assertEquals(
            """
            SELECT id, status, name
            FROM car_device_info
            WHERE (id = 1 OR id = 2)
            """.trimIndent(),
            SqlGenerator.generate(statement),
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
    }

    /**
     * `eq(a).or().eq(bad).eq(c)`：D297（A6）后产出 `a AND c`——**仍不插占位条件**，也不产生任何
     * Group（or() 已被丢失的那条条件消耗，不跨条件存续）。复位前的旧产物是 `(a OR c)`，即
     * `a OR (bad AND c)` 的真超集（写族 = 多删多改）。
     */
    @Test
    fun `V11_失败条件不插入占位_复位后只剩真实条件`() {
        val statement = parse(
            eqCall("status", "1"),
            WrapperCall("or", emptyList()),
            WrapperCall("eq", listOf(opaque("badCol"), lit("x"))),
            eqCall("status", "2"),
        )
        assertEquals("只应有两个真实条件（不组成 OR 组）", 2, statement.conditions.size)
        assertTrue("不得插入占位节点（Raw/Group）", statement.conditions.all { it is Condition.Simple })
        assertEquals("失败的那条仍要留痕（D299：带实参摘要）", listOf("eq(badCol, x)"), statement.unknownMethods)
    }

    // ==================================================================
    // 与既有留痕同池、去重、不误伤
    // ==================================================================

    /**
     * D299 改变了这里的期望：旧断言是 `listOf("eq", "groupBy", "isNull")`——两条不同的 `eq`
     * 被合并成一条，正是本任务要消灭的「假消失」。新粒度下两个 `eq`（实参不同）各留一条。
     */
    @Test
    fun `A_条件族与结构分支同池_不同实参各自留痕`() {
        val statement = parse(
            eqCall("id", "1"),
            WrapperCall("eq", listOf(opaque("bad1"), lit("x"))),
            WrapperCall("eq", listOf(opaque("bad2"), lit("y"))),
            WrapperCall("groupBy", listOf(opaque("colVar"))),
            WrapperCall("isNull", listOf(opaque("bad3"))),
        )
        assertEquals(
            "按出现顺序、带实参摘要区分两处 eq（旧行为 eq 两条只留一条）",
            listOf("eq(bad1, x)", "eq(bad2, y)", "groupBy(colVar)", "isNull(bad3)"),
            statement.unknownMethods,
        )
    }

    @Test
    fun `A_留痕不改渲染产物`() {
        // 留痕只加可见性：失败条件消失后的 SQL 与「条件从未写过」完全一致
        val withFailed = parse(eqCall("id", "1"), WrapperCall("eq", listOf(opaque("badCol"), lit("x"))))
        val withoutFailed = parse(eqCall("id", "1"))
        assertEquals(
            "留痕不得改变渲染产物",
            SqlGenerator.generate(withoutFailed),
            SqlGenerator.generate(withFailed),
        )
        assertNotNull("但必须留痕", withFailed.unknownMethods.firstOrNull())
        assertNull("对照组不留痕", withoutFailed.unknownMethods.firstOrNull())
    }

    // ==================================================================
    // A 档写族同样可见（unknownMethods 上提基类，UPDATE/DELETE 不只靠 BlockAttack）
    // ==================================================================

    @Test
    fun `A_删除族条件失败同样留痕`() {
        val statement = LambdaDeleteConverter.convert(
            WrapperChain(
                WrapperType.LAMBDA_DELETE, "DeviceInfoEntity",
                listOf(WrapperCall("eq", listOf(opaque("badCol"), lit("x")))),
            ),
            table,
            null,
        )
        assertEquals("DELETE 上唯一条件失败必须留痕（否则只有 BlockAttack 归因错；D299：带实参摘要）", listOf("eq(badCol, x)"), statement.unknownMethods)
    }
}
