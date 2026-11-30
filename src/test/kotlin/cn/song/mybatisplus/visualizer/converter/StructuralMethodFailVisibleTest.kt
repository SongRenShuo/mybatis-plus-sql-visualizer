package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D290：converter 里**结构方法**的解析失败必须留痕（与 D285 的 join 失败同一条通道）。
 *
 * ## 缺口
 *
 * `SILENT_MPJ_LAMBDA` 白名单的判据是「converter **有处理实现**」，不是「converter **处理成功**」。
 * 于是这五个方法在失败时零提示——SQL 照常合法、面板上看不出「这一段没了」：
 *
 * | 方法 | 丢的东西 |
 * |---|---|
 * | `selectCollection` | 整张 collection 子查询 JOIN（少一张表 → 字段全 null） |
 * | `union` / `unionAll` | UNION 段整段（结果集少一半） |
 * | `from` | 主表替换失效（FROM 退回原表，子查询整个没了） |
 * | `around` | SQL 首尾片段 |
 * | `fill` | 附加查询 |
 *
 * ## V4/V5 实测结论（本类钉住）
 *
 * - **V4**：五个方法的 `null` 里只有 `fill` 有一档**合法空语义**——第 4 参为 `false` 字面量
 *   （`fill(..., false)`「被条件禁用」）。`union(Class, boolean brackets, Consumer)` 的 3 参形态
 *   与 `around(boolean, ...)` 的布尔前缀**不会**走到 null 分支（实参形态不同），因此不影响留痕口径。
 *   `fill` 的 condition=false 走本类的 `fill_condition_false是合法跳过_不留痕`。
 * - **V5**：`selectCollection` 的 free 形态（首参 VO 方法引用）是**结果映射标记**、不产生 SQL 是
 *   文档化边界，不是失败 → 由 `freeForm` 用例反向钉住。该形态靠**同一判据**在 converter 里
 *   被剔出处理集与留痕集（`isFreeFormCollection`，L117 单点）。
 * - **V6**：既有 `MpjFillConverterTest` / `MpjJoinExtConverterTest` 的「解析失败不崩溃」用例只断言
 *   结构字段（`fillClauses` / `joins`）为 null，**没有**断言 `unknownMethods` 为空 → 加留痕不让它们变红；
 *   本类的 condition=false 用例额外钉住「合法跳过不留痕」，防止把静默当契约。
 *
 * 留痕名字带实参原文（`union(RefundEntity)`），与 D285 的 `leftJoin(address t1)` 同一形态、同一实现
 * （`callSummaryLabel`）。
 */
class StructuralMethodFailVisibleTest {

    private val table = TableInfo(
        entityClassName = "OrderEntity",
        tableName = "order_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
        ),
    )

    private val stationTable = TableInfo(
        entityClassName = "StationEntity",
        tableName = "station",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("stationName", "station_name"),
        ),
    )

    private fun lit(v: String) = WrapperArg.ValueArg(SqlValue.Literal(v))
    private fun col(c: String, alias: String? = null) =
        WrapperArg.ColumnArg(ColumnRef(tableAlias = alias, columnName = c))

    private fun mpj(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.MPJ_LAMBDA, "OrderEntity", calls.toList())

    private fun convert(vararg calls: WrapperCall) =
        MpjLambdaConverter.convert(mpj(*calls), table) as SelectStatement

    /** 断言留痕池里出现了该方法的一条带实参摘要的名字（`name(` 前缀形态）。 */
    private fun assertTraced(statement: SelectStatement, name: String) {
        assertTrue(
            "$name 解析失败必须留痕（带实参原文便于定位），实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("$name(") },
        )
    }

    // ------------------------------------------------------------------
    // A3：五个结构方法各一例 —— 造失败 → unknownMethods 含该名字
    // ------------------------------------------------------------------

    @Test
    fun `结构方法_selectCollection解析失败留痕`() {
        // 首参是运行期变量（既非类参也非 VO 方法引用）→ 子表类名不可知 → 子查询整段消失
        val statement = convert(
            WrapperCall(
                "selectCollection",
                listOf(WrapperArg.ValueArg(SqlValue.Placeholder("dtoFieldVar")), WrapperArg.AliasArg("consumptions")),
            ),
        )
        assertTraced(statement, "selectCollection")
        assertTrue(
            "失败时不得产出 JOIN（否则这条用例就不是在验失败分支）",
            statement.joins.isEmpty(),
        )
    }

    @Test
    fun `结构方法_union解析失败留痕`() {
        // 缺 lambda 体（第二参不是 NestedArg）→ UNION 段整段消失
        val statement = convert(WrapperCall("union", listOf(lit("RefundEntity"))))
        assertTraced(statement, "union")
        assertTrue("失败时不得产出 UNION 段", statement.unions.isEmpty())
    }

    @Test
    fun `结构方法_unionAll解析失败留痕`() {
        val statement = convert(WrapperCall("unionAll", listOf(lit("RefundEntity"))))
        assertTraced(statement, "unionAll")
        assertTrue(statement.unions.isEmpty())
    }

    @Test
    fun `结构方法_from解析失败留痕`() {
        // 第一参不是 lambda 体 → 主表替换失效，FROM 退回原表
        val statement = convert(
            WrapperCall("from", listOf(lit("subQueryVar"))),
            WrapperCall("eq", listOf(col("id"), lit("1"))),
        )
        assertTraced(statement, "from")
        assertNull("失败时 fromSubQuery 必须为 null", statement.fromSubQuery)
        assertTrue("条件仍要正常产出", SqlGenerator.generate(statement).contains("id = 1"))
    }

    @Test
    fun `结构方法_around解析失败留痕`() {
        // 首参是纯运行期变量（无静态片段）→ around 首尾片段整段消失
        val statement = convert(
            WrapperCall("around", listOf(WrapperArg.ValueArg(SqlValue.Placeholder("aroundVar")))),
            WrapperCall("eq", listOf(col("id"), lit("1"))),
        )
        assertTraced(statement, "around")
        assertNull("失败时 rawAround 必须为 null", statement.rawAround)
    }

    @Test
    fun `结构方法_fill解析失败留痕`() {
        // 无 join 上下文 → 关联表别名查不到 TableInfo → fill 附加查询静默消失
        val statement = convert(
            WrapperCall(
                "fill",
                listOf(col("status", "t"), col("id", "s")),
            ),
            WrapperCall("eq", listOf(col("id"), lit("1"))),
        )
        assertTraced(statement, "fill")
        assertNull("失败时 fillClauses 必须为 null", statement.fillClauses)
    }

    // ------------------------------------------------------------------
    // A4：合法空语义**不**留痕（防误报）
    // ------------------------------------------------------------------

    @Test
    fun `结构方法_selectCollection_free形态是合法跳过_不留痕`() {
        // free 形态（首参 VO 方法引用）：结果映射标记，子表不可知 → 不产生 SQL 是文档化边界
        val statement = convert(
            WrapperCall(
                "selectCollection",
                listOf(
                    WrapperArg.AliasArg("consumptions"),
                    WrapperArg.NestedArg(
                        WrapperChain(
                            WrapperType.NESTED, null,
                            listOf(WrapperCall("id", listOf(col("id")))),
                        ),
                    ),
                ),
            ),
            WrapperCall("eq", listOf(col("id"), lit("1"))),
        )
        assertEquals(
            "free 形态不是失败，留痕就是误报：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
        assertTrue("free 形态不得产出 LEFT JOIN", statement.joins.isEmpty())
    }

    @Test
    fun `结构方法_fill_condition_false是合法跳过_不留痕`() {
        // fill(..., false)：MPJ 语义里「被条件禁用」——与 join 的 isSkippedJoin 同档，不是失败
        val statement = MpjLambdaConverter.convert(
            WrapperChain(
                WrapperType.MPJ_LAMBDA, "OrderEntity",
                listOf(
                    WrapperCall(
                        "leftJoin",
                        listOf(
                            WrapperArg.EntityRefArg(stationTable),
                            lit("s"),
                            col("status", "t"),
                            col("id", "s"),
                        ),
                    ),
                    WrapperCall(
                        "fill",
                        listOf(col("status", "t"), col("id", "s"), lit("id"), lit("false")),
                    ),
                    WrapperCall("eq", listOf(col("id"), lit("1"))),
                ),
            ),
            table,
        ) as SelectStatement
        assertNull("condition=false 时 fillClauses 为 null（既有口径）", statement.fillClauses)
        assertEquals(
            "condition=false 是合法跳过，留痕即误报：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
    }

    @Test
    fun `结构方法_解析成功不留痕`() {
        // 反向守卫：五个方法都成功时留痕池必须空（防止把正常预览变告警）
        val statement = MpjLambdaConverter.convert(
            WrapperChain(
                WrapperType.MPJ_LAMBDA, "OrderEntity",
                listOf(
                    WrapperCall(
                        "union",
                        listOf(
                            WrapperArg.EntityRefArg(stationTable),
                            WrapperArg.NestedArg(
                                WrapperChain(
                                    WrapperType.NESTED, "StationEntity",
                                    listOf(WrapperCall("selectAll", emptyList())),
                                ),
                            ),
                        ),
                    ),
                    WrapperCall(
                        "from",
                        listOf(
                            WrapperArg.NestedArg(
                                WrapperChain(
                                    WrapperType.NESTED, "OrderEntity",
                                    listOf(WrapperCall("selectAll", emptyList())),
                                ),
                            ),
                        ),
                    ),
                    WrapperCall("around", listOf(lit("/* hint */"), lit("FOR UPDATE"))),
                    WrapperCall(
                        "leftJoin",
                        listOf(
                            WrapperArg.EntityRefArg(stationTable),
                            lit("s"),
                            col("status", "t"),
                            col("id", "s"),
                        ),
                    ),
                    WrapperCall("fill", listOf(col("status", "t"), col("id", "s"))),
                ),
            ),
            table,
        ) as SelectStatement
        assertEquals(
            "解析成功不得留痕：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
        assertEquals("union 段应产出", 1, statement.unions.size)
        assertEquals("fill 段应产出", 1, statement.fillClauses?.size)
    }

    @Test
    fun `结构方法_around条件前缀false是合法跳过_不留痕`() {
        // V4 实测：MPJ 1.5.9 `Join.around(boolean condition, firstSql, lastSql)`，
        // false 时内部 first(condition)/last(condition) 都不执行——正确的空语义，与 join 同类
        val statement = convert(
            WrapperCall("around", listOf(lit("false"), lit("/* a */"), lit("FOR UPDATE"))),
            WrapperCall("eq", listOf(col("id"), lit("1"))),
        )
        assertEquals(
            "around(false, ...) 是合法跳过，留痕即误报：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
        assertNull("被条件关掉时不得产 rawAround", statement.rawAround)
        assertNull("被条件关掉时不得产 rawFirst", statement.rawFirst)
    }

    @Test
    fun `结构方法_around首参是字符串false不当条件前缀`() {
        // 反向守卫：`around("false", "FOR UPDATE")` 首参是**字符串片段**（不是布尔），
        // 不能按「首参 false 字面量」泛判成条件前缀——否则片段被吞、SQL 静默少一段
        val statement = convert(
            WrapperCall("around", listOf(lit("false"), lit("FOR UPDATE"))),
            WrapperCall("eq", listOf(col("id"), lit("1"))),
        )
        assertEquals(
            "两参形态是片段形态，不该被当条件前缀：${statement.unknownMethods}",
            emptyList<String>(),
            statement.unknownMethods,
        )
        assertEquals("第二参片段必须渲染", "FOR UPDATE", statement.rawAround)
    }

    @Test
    fun `结构方法_union的brackets布尔不是条件前缀_但该形态未支持仍留痕`() {
        // 反向守卫 V4：`union(Class, boolean brackets, Consumer)` 的布尔是**括号开关**，
        // false 只表示「不加括号」，UNION 本身照常拼接——绝不能按条件前缀判成「合法跳过」。
        // 本 converter 目前只认 2 参形态（类 + Consumer），3 参 brackets 形态解析不出 →
        // UNION 段**真的丢了**，所以正确行为是留痕（可见的未支持形态），而不是静默当空语义。
        val statement = convert(
            WrapperCall(
                "union",
                listOf(
                    WrapperArg.EntityRefArg(stationTable),
                    lit("false"),
                    WrapperArg.NestedArg(
                        WrapperChain(
                            WrapperType.NESTED, "StationEntity",
                            listOf(WrapperCall("selectAll", emptyList())),
                        ),
                    ),
                ),
            ),
            WrapperCall("eq", listOf(col("id"), lit("1"))),
        )
        assertTraced(statement, "union")
        assertTrue("brackets 形态当前解析不出，UNION 段确实缺失", statement.unions.isEmpty())
    }

    // ------------------------------------------------------------------
    // 同族：XbatisConverter.parseConditions 只取 conditions、丢 unknownMethods
    // ------------------------------------------------------------------

    @Test
    fun `xbatis_删除链未识别方法进unknownMethods`() {
        val chain = WrapperChain(
            WrapperType.XBATIS, "OrderEntity",
            listOf(
                WrapperCall("eq", listOf(col("id"), lit("1"))),
                // xbatis 自研链方法：parser 不认识，必须可见（DELETE 少条件 = 清表）
                WrapperCall("byKeyword", listOf(lit("abc"))),
            ),
            deleteConsumed = true,
        )
        val statement = XbatisConverter.convert(chain, table) as DeleteStatement
        assertTrue(
            "DELETE 链上未识别方法必须进 unknownMethods，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("byKeyword(") },
        )
        assertEquals("已识别条件仍要产出", 1, statement.conditions.size)
        assertTrue(SqlGenerator.generate(statement).contains("WHERE id = 1"))
    }

    @Test
    fun `xbatis_更新链未识别方法进unknownMethods`() {
        val chain = WrapperChain(
            WrapperType.XBATIS, "OrderEntity",
            listOf(
                WrapperCall("set", listOf(col("status"), lit("1"))),
                WrapperCall("eq", listOf(col("id"), lit("1"))),
                WrapperCall("byKeyword", listOf(lit("abc"))),
            ),
        )
        val statement = XbatisConverter.convert(chain, table) as UpdateStatement
        assertTrue(
            "UPDATE 链上未识别方法必须进 unknownMethods（少条件的 UPDATE 命中行更多），实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("byKeyword(") },
        )
        assertEquals("SET 仍要产出", 1, statement.sets.size)
    }
}
