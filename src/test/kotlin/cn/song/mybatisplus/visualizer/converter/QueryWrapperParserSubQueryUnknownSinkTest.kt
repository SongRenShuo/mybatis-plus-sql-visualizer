package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D278 缺口 B：子查询链的未识别方法名必须并回父实例。
 *
 * 根因：`subQueryCondition` 此前 `new` 了独立解析器实例，其 `unknownMethodNames` 与主实例互不
 * 相通 → 子查询里未建模的链方法（`w.eq(...).byKeyword(...)`）既不报也不留痕。
 *
 * 本类先钉住计划册 §二修 B 点名的**最容易写错的地方**：「父先收 A、子查询收 B → 最终 [A, B]」
 * （共享 sink 后 `parse()` 里的 clear 若清 sink 就会把父已收集的名字抹掉）。
 */
class QueryWrapperParserSubQueryUnknownSinkTest {

    private val mainTable = TableInfo(
        entityClassName = "OrderEntity",
        tableName = "order_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("userId", "user_id"),
        ),
    )

    private val subTable = TableInfo(
        entityClassName = "OrderItemEntity",
        tableName = "order_item_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("orderId", "order_id"),
        ),
    )

    private fun unknownCall(name: String) = WrapperCall(
        name,
        listOf(WrapperArg.ValueArg(SqlValue.Literal("x"))),
    )

    private fun eqCall(column: String, value: String) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    /** `in(col, Sub.class, w -> w.eq(...).byKeyword(...))` 的子查询条件调用。 */
    private fun subQueryInCall(subCalls: List<WrapperCall>) = WrapperCall(
        "in",
        listOf(
            WrapperArg.ColumnArg(ColumnRef(columnName = "user_id")),
            WrapperArg.EntityRefArg(subTable),
            WrapperArg.NestedArg(WrapperChain(WrapperType.NESTED, subTable.entityClassName, subCalls)),
        ),
    )

    /**
     * 计划册 §二修 B 的核心契约：**父先收 A + 子查询收 B → 最终 [A, B]**。
     *
     * 父链的未识别方法出现在子查询**之前**，所以共享 sink 后若 `parse()` 无条件
     * `unknownMethodNames.clear()`，A 会被抹掉——正是这一条防住。
     */
    @Test
    fun `缺口B_父先收A子查询收B最终两者都在`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_QUERY, "OrderEntity",
            listOf(
                unknownCall("statusEq"),           // A：主链先收
                subQueryInCall(listOf(             // 子查询里收 B
                    eqCall("order_id", "1001"),
                    unknownCall("byKeyword"),
                )),
            ),
        )
        val statement = QueryWrapperParser(mainTable).parse(chain)
        assertEquals(
            "父 A + 子 B 都要在（顺序按出现先后；D299：带实参摘要）",
            listOf("statusEq(x)", "byKeyword(x)"),
            statement.unknownMethods,
        )
    }

    /** 子查询里的未识别方法必须真的出现（修复前恒为空）。 */
    @Test
    fun `缺口B_仅子查询有未识别方法时也要留痕`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_QUERY, "OrderEntity",
            listOf(subQueryInCall(listOf(eqCall("order_id", "1001"), unknownCall("byKeyword")))),
        )
        val statement = QueryWrapperParser(mainTable).parse(chain)
        assertEquals(listOf("byKeyword(x)"), statement.unknownMethods)
    }

    /** 子查询条件本身照常渲染（可见性改造不得动 SQL 产物）。 */
    @Test
    fun `缺口B_子查询渲染产物不变`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_QUERY, "OrderEntity",
            listOf(subQueryInCall(listOf(eqCall("order_id", "1001")))),
        )
        val sql = cn.song.mybatisplus.visualizer.sql.SqlGenerator.generate(QueryWrapperParser(mainTable).parse(chain))
        assertTrue("子查询应渲染：$sql", sql.contains("IN (SELECT"))
        assertTrue("子查询条件应保留：$sql", sql.contains("order_id = 1001"))
    }

    /** 子查询全部识别时清单为空（不得凭空留痕）。 */
    @Test
    fun `缺口B_子查询全部识别时清单为空`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_QUERY, "OrderEntity",
            listOf(subQueryInCall(listOf(eqCall("order_id", "1001")))),
        )
        assertEquals(emptyList<String>(), QueryWrapperParser(mainTable).parse(chain).unknownMethods)
    }
}
