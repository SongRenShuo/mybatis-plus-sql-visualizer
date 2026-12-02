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
import cn.song.mybatisplus.visualizer.sql.placeholderPositions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D291：子语句产物的两道边界——**未识别方法名单**与**参数来源**。
 *
 * 四个子语句入口（同族里唯一补过的那个已由 D278 覆盖，此处作对照）：
 *
 * | # | 入口 | 子语句来源 | 修复前 |
 * |---|---|---|---|
 * | 1 | [QueryWrapperParser] 的 `subQueryCondition`（`in`/`eq` 子查询） | `:672` 已共享 sink | 用 `generate`，参数来源丢失 |
 * | 2 | `MPJLambdaWrapper.union` 嵌套链 | 未共享 sink | 参数已带 |
 * | 3 | `MPJLambdaWrapper.from` 嵌套链 | 未共享 sink | 用 `generate`，且返回值装不下 params |
 * | 4 | `MPJLambdaWrapper.selectSub` 嵌套链 | 未共享 sink | 用 `generate` |
 *
 * 两道缺口的后果都是**静默**的：
 *  - sink 未传：`union(w -> w.eq(...).byKeyword(...))` 里那个 `byKeyword` 不报，用户看到的
 *    `UNION (SELECT ... WHERE ...)` 少了条件却零提示；
 *  - 参数来源丢失：`Condition.Raw` / `UnionClause` / `fromSubQuery` / `ColumnRef` 的渲染点按序
 *    登记 `params`，子语句的 `?` 没进列表 → 面板参数表把子查询的占位符当成后续条件的参数，
 *    用户填值填错位置（`T-UpdateSetSqlConcat` 一族反复修过的同一类缺陷）。
 *
 * 另钉住两条**反向**性质（防止修 A5 时把正常预览变成告警）：
 *  - 子链里 MPJ 自有结构方法（`selectAll` 等）不得被报成「无法解析」；
 *  - 全部识别时清单为空。
 *
 * 注：`QueryWrapperParser` 的构造参数在本次改动里尾部追加了一个（`silentFamily`），
 * 增量编译下只改主源码会让既有测试字节码仍指向旧签名（`NoSuchMethodError`）——改完主源码
 * 须让测试也重编一次。
 */
class SubStatementBoundaryTest {

    private val mainTable = TableInfo(
        entityClassName = "OrderEntity",
        tableName = "order_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("userId", "user_id"),
            ColumnInfo("status", "status"),
        ),
    )

    private val subTable = TableInfo(
        entityClassName = "OrderItemEntity",
        tableName = "order_item_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("orderId", "order_id"),
            ColumnInfo("amount", "amount"),
        ),
    )

    // ------------------------------------------------------------------
    // 链构造助手
    // ------------------------------------------------------------------

    private fun col(name: String) = WrapperArg.ColumnArg(ColumnRef(columnName = name))

    private fun lit(value: String) = WrapperArg.ValueArg(SqlValue.Literal(value))

    private fun param(source: String) = WrapperArg.ValueArg(SqlValue.Placeholder(source))

    private fun eqCall(column: String, arg: WrapperArg) = WrapperCall("eq", listOf(col(column), arg))

    /** 子链里出现一个业务未知方法（模拟自研 wrapper 的 `byKeyword`）。 */
    private fun unknownCall(name: String) = WrapperCall(name, listOf(lit("x")))

    private fun nested(type: WrapperType, vararg calls: WrapperCall) =
        WrapperArg.NestedArg(WrapperChain(type, subTable.entityClassName, calls.toList()))

    private fun mpj(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.MPJ_LAMBDA, mainTable.entityClassName, calls.toList())

    // ------------------------------------------------------------------
    // A5：四个入口的未识别方法名单（父池共享）
    // ------------------------------------------------------------------

    /**
     * 入口 1（对照，D278 已修）：`in(col, Sub.class, w -> w.eq(...).byKeyword(...))`。
     *
     * 这一条在修复前就是绿的——把它放进本类是为了让 A5 的四个入口读数在同一条基线上可比。
     */
    @Test
    fun `A5_入口1_in子查询的未识别方法并入父清单`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_QUERY, mainTable.entityClassName,
            listOf(
                WrapperCall(
                    "in",
                    listOf(
                        col("user_id"),
                        WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", lit("1001")), unknownCall("byKeyword")),
                    ),
                ),
            ),
        )
        val statement = QueryWrapperParser(mainTable).parse(chain)
        assertTrue(
            "in 子查询里的 byKeyword 必须进父 unknownMethods，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("byKeyword(") },
        )
    }

    /** 入口 2：`union(Sub.class, w -> w.selectAll().eq(...).byKeyword())`。 */
    @Test
    fun `A5_入口2_union子查询的未识别方法并入父清单`() {
        val chain = mpj(
            eqCall("id", lit("1")),
            WrapperCall(
                "union",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(
                        WrapperType.NESTED,
                        WrapperCall("selectAll", listOf(WrapperArg.EntityRefArg(subTable))),
                        eqCall("order_id", lit("1001")),
                        unknownCall("byKeyword"),
                    ),
                ),
            ),
        )
        val statement = MpjLambdaConverter.convert(chain, mainTable)
        assertTrue(
            "union 子查询里的 byKeyword 必须进父 unknownMethods，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("byKeyword(") },
        )
    }

    /** 入口 3：`from(w -> ...byKeyword())`。 */
    @Test
    fun `A5_入口3_from子查询的未识别方法并入父清单`() {
        val chain = mpj(
            WrapperCall(
                "from",
                listOf(
                    WrapperArg.NestedArg(
                        WrapperChain(
                            WrapperType.NESTED, mainTable.entityClassName,
                            listOf(
                                WrapperCall("setAlias", listOf(lit("tb"))),
                                WrapperCall("selectAll", emptyList()),
                                eqCall("id", lit("1")),
                                unknownCall("byKeyword"),
                            ),
                        ),
                    ),
                ),
            ),
            eqCall("id", lit("1001")),
        )
        val statement = MpjLambdaConverter.convert(chain, mainTable)
        assertTrue(
            "from 子查询里的 byKeyword 必须进父 unknownMethods，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("byKeyword(") },
        )
    }

    /** 入口 4：`selectSub(Sub.class, w -> ...byKeyword(), alias)`。 */
    @Test
    fun `A5_入口4_selectSub子查询的未识别方法并入父清单`() {
        val chain = mpj(
            WrapperCall(
                "selectSub",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(WrapperType.NESTED, eqCall("order_id", lit("1001")), unknownCall("byKeyword")),
                    WrapperArg.AliasArg("refundAmount"),
                ),
            ),
            eqCall("id", lit("1001")),
        )
        val statement = MpjLambdaConverter.convert(chain, mainTable)
        assertTrue(
            "selectSub 子查询里的 byKeyword 必须进父 unknownMethods，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("byKeyword(") },
        )
    }

    /**
     * **顺序契约**（与 D278 同款）：父链先收 A、子语句收 B → 最终 `[A, B]`。
     *
     * 共享 sink 后 `parse()` 的 clear 若作用到 sink 就会把父已收集的名字抹掉。三个 MPJ 入口各钉一遍。
     */
    @Test
    fun `A5_父先收A子查询收B时两者都在且按出现顺序`() {
        val unionChain = mpj(
            unknownCall("statusEq"),
            WrapperCall(
                "union",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(WrapperType.NESTED, eqCall("order_id", lit("1001")), unknownCall("byKeyword")),
                ),
            ),
        )
        assertEquals(
            "union：父 A + 子 B（顺序按出现先后）",
            listOf("statusEq(x)", "byKeyword(x)"),
            MpjLambdaConverter.convert(unionChain, mainTable).unknownMethods,
        )

        val fromChain = mpj(
            unknownCall("statusEq"),
            WrapperCall(
                "from",
                listOf(
                    WrapperArg.NestedArg(
                        WrapperChain(
                            WrapperType.NESTED, mainTable.entityClassName,
                            listOf(eqCall("id", lit("1")), unknownCall("byKeyword")),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(
            "from：父 A + 子 B（顺序按出现先后）",
            listOf("statusEq(x)", "byKeyword(x)"),
            MpjLambdaConverter.convert(fromChain, mainTable).unknownMethods,
        )

        val selectSubChain = mpj(
            unknownCall("statusEq"),
            WrapperCall(
                "selectSub",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(WrapperType.NESTED, eqCall("order_id", lit("1001")), unknownCall("byKeyword")),
                    WrapperArg.AliasArg("refundAmount"),
                ),
            ),
        )
        assertEquals(
            "selectSub：父 A + 子 B（顺序按出现先后）",
            listOf("statusEq(x)", "byKeyword(x)"),
            MpjLambdaConverter.convert(selectSubChain, mainTable).unknownMethods,
        )
    }

    /**
     * 反向守卫：子链里 MPJ **自有**结构方法（`selectAll`）不得被报成「无法解析」。
     *
     * 子链在 PSI 层是 `WrapperType.NESTED`，而 MPJ 静默白名单按家族分区——直接共享 sink 会把
     * `selectAll` 报出来，把一条完全正常的 `union(...)` 变成告警。子解析必须按父家族判定静默。
     */
    @Test
    fun `A5_子链里的MPJ自有方法不得被误报`() {
        val chain = mpj(
            eqCall("id", lit("1")),
            WrapperCall(
                "union",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(
                        WrapperType.NESTED,
                        WrapperCall("selectAll", listOf(WrapperArg.EntityRefArg(subTable))),
                        eqCall("order_id", lit("1001")),
                    ),
                ),
            ),
        )
        assertEquals(
            "selectAll 是 MPJ 自有方法（子查询里即「全列」），报出来就是误报",
            emptyList<String>(),
            MpjLambdaConverter.convert(chain, mainTable).unknownMethods,
        )
    }

    // ------------------------------------------------------------------
    // A6：四个入口的参数来源登记（条数与位置）
    // ------------------------------------------------------------------

    /**
     * 入口 1：子查询里的 `?` 必须在它自己的位置登记。
     *
     * 文本顺序：`user_id IN (SELECT ... WHERE order_id = ?) AND status = ?`
     * → 参数表必须是 `[itemOrderId, status]`。修复前子查询的 `?` 不登记，参数表只有一条
     * `[status]`，与文本里的两个 `?` 错位。
     */
    @Test
    fun `A6_入口1_in子查询占位符按位置登记`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_QUERY, mainTable.entityClassName,
            listOf(
                WrapperCall(
                    "in",
                    listOf(
                        col("user_id"),
                        WrapperArg.EntityRefArg(subTable),
                        nested(WrapperType.NESTED, eqCall("order_id", param("itemOrderId"))),
                    ),
                ),
                eqCall("status", param("status")),
            ),
        )
        val statement = QueryWrapperParser(mainTable).parse(chain)
        val generated = SqlGenerator.generateWithParams(statement)
        assertEquals(
            "子查询占位符在前、父条件在后（文本顺序）：${generated.sql}",
            listOf("itemOrderId", "status"),
            generated.unresolvedParams,
        )
        assertEquals(
            "占位符数与来源数须一一对应：${generated.sql}",
            placeholderPositions(generated.sql).size,
            generated.unresolvedParams.size,
        )
    }

    /** 入口 2：`union` 子查询的 `?` 已在 `UnionClause.params` 里（对照，修复前即绿）。 */
    @Test
    fun `A6_入口2_union子查询占位符按位置登记`() {
        val chain = mpj(
            eqCall("id", param("outerId")),
            WrapperCall(
                "union",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(WrapperType.NESTED, eqCall("order_id", param("unionKey"))),
                ),
            ),
        )
        val generated = SqlGenerator.generateWithParams(MpjLambdaConverter.convert(chain, mainTable))
        assertEquals(
            "父条件在前、union 尾段在后（文本顺序）：${generated.sql}",
            listOf("outerId", "unionKey"),
            generated.unresolvedParams,
        )
        assertEquals(
            "占位符数与来源数须一一对应：${generated.sql}",
            placeholderPositions(generated.sql).size,
            generated.unresolvedParams.size,
        )
    }

    /**
     * 入口 3：`from` 子查询的 `?` 必须在 **FROM 位**登记。
     *
     * 文本顺序：`SELECT ... FROM (SELECT ... WHERE id = ?) t WHERE t.id = ?`
     * → 参数表必须是 `[fromId, outerId]`。修复前 `fromSubQuery` 只有 `Pair<String,String>`，
     * 装不下 params，子查询的 `?` 完全不进表。
     */
    @Test
    fun `A6_入口3_from子查询占位符按位置登记`() {
        val chain = mpj(
            WrapperCall(
                "from",
                listOf(
                    WrapperArg.NestedArg(
                        WrapperChain(
                            WrapperType.NESTED, mainTable.entityClassName,
                            listOf(
                                WrapperCall("setAlias", listOf(lit("tb"))),
                                WrapperCall("selectAll", emptyList()),
                                eqCall("id", param("fromId")),
                            ),
                        ),
                    ),
                ),
            ),
            eqCall("id", param("outerId")),
        )
        val generated = SqlGenerator.generateWithParams(MpjLambdaConverter.convert(chain, mainTable))
        assertEquals(
            "FROM 子查询在 WHERE 之前（文本顺序）：${generated.sql}",
            listOf("fromId", "outerId"),
            generated.unresolvedParams,
        )
        assertEquals(
            "占位符数与来源数须一一对应：${generated.sql}",
            placeholderPositions(generated.sql).size,
            generated.unresolvedParams.size,
        )
    }

    /**
     * 入口 4：`selectSub` 子查询的 `?` 必须在 **SELECT 列表位**登记（早于 WHERE）。
     */
    @Test
    fun `A6_入口4_selectSub子查询占位符按位置登记`() {
        val chain = mpj(
            WrapperCall(
                "selectSub",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(WrapperType.NESTED, eqCall("order_id", param("subKey"))),
                    WrapperArg.AliasArg("refundAmount"),
                ),
            ),
            eqCall("id", param("outerId")),
        )
        val generated = SqlGenerator.generateWithParams(MpjLambdaConverter.convert(chain, mainTable))
        assertEquals(
            "SELECT 列表在 WHERE 之前（文本顺序）：${generated.sql}",
            listOf("subKey", "outerId"),
            generated.unresolvedParams,
        )
        assertEquals(
            "占位符数与来源数须一一对应：${generated.sql}",
            placeholderPositions(generated.sql).size,
            generated.unresolvedParams.size,
        )
    }

    /** A6 的产物断言：子查询确实渲染成子句（不是把参数修对了却把结构丢了）。 */
    @Test
    fun `A6_子语句结构照常渲染`() {
        val unionChain = mpj(
            eqCall("id", lit("1")),
            WrapperCall(
                "union",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(WrapperType.NESTED, eqCall("order_id", param("unionKey"))),
                ),
            ),
        )
        val unionSql = SqlGenerator.generate(MpjLambdaConverter.convert(unionChain, mainTable))
        assertTrue("union 段应渲染：$unionSql", unionSql.contains("UNION (SELECT"))

        val fromChain = mpj(
            WrapperCall(
                "from",
                listOf(
                    WrapperArg.NestedArg(
                        WrapperChain(
                            WrapperType.NESTED, mainTable.entityClassName,
                            listOf(
                                WrapperCall("setAlias", listOf(lit("tb"))),
                                eqCall("id", param("fromId")),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val fromSql = SqlGenerator.generate(MpjLambdaConverter.convert(fromChain, mainTable))
        assertTrue("from 子查询应替换主表：$fromSql", fromSql.contains("FROM (SELECT"))

        val selectSubChain = mpj(
            WrapperCall(
                "selectSub",
                listOf(
                    WrapperArg.EntityRefArg(subTable),
                    nested(WrapperType.NESTED, eqCall("order_id", param("subKey"))),
                    WrapperArg.AliasArg("refundAmount"),
                ),
            ),
        )
        val subSql = SqlGenerator.generate(MpjLambdaConverter.convert(selectSubChain, mainTable))
        assertTrue("selectSub 应渲染为子查询列：$subSql", subSql.contains("(SELECT") && subSql.contains("AS refundAmount"))
        assertFalse("子查询列不得丢失：$subSql", subSql.contains("FROM order_entity t\nWHERE") && !subSql.contains("(SELECT"))
    }
}
