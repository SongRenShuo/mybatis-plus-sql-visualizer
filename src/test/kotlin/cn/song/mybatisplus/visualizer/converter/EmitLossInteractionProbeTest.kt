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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-EmitLossSweep 合并态交互探针（主控加，六路合并验证用）。
 *
 * ## 为什么需要
 *
 * 本轮六条修复都往同一个池子（`unknownMethods`）里写名字，但**入口与判据各不相同**：
 *
 * | 任务 | 写入机制 |
 * |---|---|
 * | D290 | converter 侧「结构方法解析失败」（`parseFailures` + `callSummaryLabel`） |
 * | D292 | parser 侧「条件族实参不可还原」（A 档留痕，走名字池） |
 * | D294 | converter 侧「`selectAll` 解析失败」+ 白名单移除后的可见性 |
 * | D293 | parser 侧「`first` 片段丢失」 |
 *
 * 单分支测试各管一段，看不出叠加后会不会互相覆盖（同一名字被去重、或某条路径把另一条
 * 的留痕提前短路）。本探针钉三条**只在合并态才成立**的性质。
 */
class EmitLossInteractionProbeTest {

    private val table = TableInfo(
        entityClassName = "OrderEntity",
        tableName = "order_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("stationId", "station_id"),
        ),
    )

    private fun lit(v: String) = WrapperArg.ValueArg(SqlValue.Literal(v))
    private fun col(c: String) = WrapperArg.ColumnArg(ColumnRef(columnName = c))
    private fun call(name: String, vararg args: WrapperArg) = WrapperCall(name, args.toList())

    // ------------------------------------------------------------------
    // 探针 1：D290 的结构失败 与 D292 的条件失败 同链共存，各自都报
    // ------------------------------------------------------------------
    @Test
    fun `合并态_结构方法失败与条件族失败同池互不掩盖`() {
        val statement = MpjLambdaConverter.convert(
            WrapperChain(
                WrapperType.MPJ_LAMBDA, "OrderEntity",
                listOf(
                    // D290：union 首参不是实体引用 → 整段 UNION 消失 → 留痕
                    call("union", lit("not-a-class")),
                    // D292：eq 列不可还原（AliasArg）→ 条件消失 → 留痕
                    call("eq", WrapperArg.AliasArg("not-a-column"), lit("1")),
                ),
            ),
            table, null,
        ) as cn.song.mybatisplus.visualizer.model.SelectStatement

        assertTrue(
            "D290 的 union 失败必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("union") },
        )
        assertTrue(
            "D292 的 eq 条件失败必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("eq") },
        )
        assertEquals(
            "同池去重后不重复，实际=${statement.unknownMethods}",
            statement.unknownMethods.size, statement.unknownMethods.distinct().size,
        )
    }

    // ------------------------------------------------------------------
    // 探针 2：D294 的 selectAll 实现 与 D292 的条件留痕 互不干扰
    //   （selectAll 走了新分支，不能把条件族的结果吃掉）
    // ------------------------------------------------------------------
    @Test
    fun `合并态_selectAll实现不影响条件族留痕`() {
        val address = TableInfo("AddressEntity", "address_entity", listOf(ColumnInfo("city", "city")))
        val statement = MpjLambdaQueryConverter.convert(
            WrapperChain(
                WrapperType.MPJ_LAMBDA_QUERY, "OrderEntity",
                listOf(
                    call("selectAll", WrapperArg.EntityRefArg(address), lit("a")),
                    call("like", WrapperArg.AliasArg("not-a-column"), lit("x")),
                ),
            ),
            table, null,
        ) as cn.song.mybatisplus.visualizer.model.SelectStatement

        assertEquals(
            "D294 的 selectAll 必须真的展开出 1 列（a.city），实际=${statement.selectColumns}",
            1, statement.selectColumns.size,
        )
        assertTrue(
            "D292 的 like 条件失败必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("like") },
        )
        assertFalse(
            "selectAll 已实现，不该出现在 unknownMethods，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("selectAll") },
        )
    }

    // ------------------------------------------------------------------
    // 探针 3：D293 的 first 留痕 与 D290 的 fill 留痕 同链共存
    // ------------------------------------------------------------------
    @Test
    fun `合并态_first片段丢失与fill失败同链各自留痕`() {
        val statement = MpjLambdaConverter.convert(
            WrapperChain(
                WrapperType.MPJ_LAMBDA, "OrderEntity",
                listOf(
                    // D293：first 实参是纯运行期片段（Placeholder 无 fragment）→ 整条丢 → 留痕
                    call("first", WrapperArg.ValueArg(SqlValue.Placeholder("sqlVar", null))),
                    // D290：fill 参数不足（只有 1 参）→ 解析失败 → 留痕
                    call("fill", col("station_id")),
                ),
            ),
            table, null,
        ) as cn.song.mybatisplus.visualizer.model.SelectStatement

        assertNotNull("unknownMethods 不该是 null", statement.unknownMethods)
        assertTrue(
            "D293 的 first 丢失必须留痕（D299：标签形如 first(…)），实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("first(") },
        )
        assertTrue(
            "D290 的 fill 失败必须留痕，实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("fill") },
        )
    }
}
