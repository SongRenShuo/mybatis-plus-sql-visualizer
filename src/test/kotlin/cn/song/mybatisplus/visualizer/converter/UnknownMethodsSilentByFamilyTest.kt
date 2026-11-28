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
 * D278 缺口 D：静默白名单必须按 `WrapperType` 家族分区，不能按方法名全局共享。
 *
 * 根因：`SILENT_METHOD_NAMES` 是单个全局集合，含 `fullJoin` / `union` / `fill` / `from` / `around`
 * 这类只有 MPJ lambda 族有渲染实现的名字。它们落到**没有实现**的家族时命中白名单 → 不报警，
 * 而 JOIN / UNION 真的从 SQL 里消失了。
 *
 * ⚠ 关键前提 V4 实测：`fullJoin` 在 `MpjLambdaConverter` / `MpjJoinSupport`（联表写族）里**确有**
 * 渲染实现，但字符串版 [MpjQueryConverter.JOIN_METHODS] 只有三个 —— 因此分区必须细到
 * 「每个 WrapperType」，家族级（isMpjFamily）判定修不掉 `MPJQueryWrapper.fullJoin` 这个头号案例。
 */
class UnknownMethodsSilentByFamilyTest {

    private val table = TableInfo(
        entityClassName = "OrderEntity",
        tableName = "order_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
        ),
    )

    private fun eqCall(column: String, value: String) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    private fun call(name: String) = WrapperCall(name, listOf(WrapperArg.ValueArg(SqlValue.Literal("x"))))

    private fun parse(type: WrapperType, vararg calls: WrapperCall) =
        QueryWrapperParser(table).parse(WrapperChain(type, "OrderEntity", calls.toList()))

    // ------------------------------------------------------------------
    // 头号案例：字符串版 MPJ 的 fullJoin / union 必须报出来
    // ------------------------------------------------------------------

    @Test
    fun `缺口D_字符串版MPJ的fullJoin必须报出`() {
        val statement = parse(WrapperType.MPJ_QUERY, eqCall("id", "1"), call("fullJoin"))
        assertEquals(
            "MPJQueryConverter 没有 fullJoin 渲染实现，JOIN 会真的消失——必须报出",
            listOf("fullJoin"),
            statement.unknownMethods,
        )
    }

    @Test
    fun `缺口D_字符串版MPJ的union必须报出`() {
        val statement = parse(WrapperType.MPJ_QUERY, eqCall("id", "1"), call("union"))
        assertEquals(listOf("union"), statement.unknownMethods)
    }

    @Test
    fun `缺口D_字符串版MPJ的fill与from与around必须报出`() {
        val statement = parse(
            WrapperType.MPJ_QUERY,
            eqCall("id", "1"),
            call("fill"), call("from"), call("around"),
        )
        assertEquals(listOf("fill", "from", "around"), statement.unknownMethods)
    }

    /** 字符串版 MPJ 真正处理过的三个 join 仍静默（不得把正常预览变告警）。 */
    @Test
    fun `缺口D_字符串版MPJ的三个join仍静默`() {
        val statement = parse(
            WrapperType.MPJ_QUERY,
            call("leftJoin"), call("innerJoin"), call("rightJoin"), eqCall("id", "1"),
        )
        assertEquals(emptyList<String>(), statement.unknownMethods)
    }

    // ------------------------------------------------------------------
    // MPJ lambda 族：fullJoin 确有渲染实现 → 仍静默（不得误报）
    // ------------------------------------------------------------------

    @Test
    fun `缺口D_MPJlambda族的fullJoin仍静默`() {
        val statement = parse(WrapperType.MPJ_LAMBDA, call("fullJoin"), eqCall("id", "1"))
        assertEquals(
            "MpjLambdaConverter 有 fullJoin→JoinType.FULL 实现，报出来就是误报",
            emptyList<String>(),
            statement.unknownMethods,
        )
    }

    @Test
    fun `缺口D_MPJ联表写族的fullJoin仍静默`() {
        assertEquals(emptyList<String>(), parse(WrapperType.UPDATE_JOIN, call("fullJoin")).unknownMethods)
        assertEquals(emptyList<String>(), parse(WrapperType.DELETE_JOIN, call("fullJoin")).unknownMethods)
    }

    @Test
    fun `缺口D_DeleteJoin的deleteAll仍静默`() {
        assertEquals(emptyList<String>(), parse(WrapperType.DELETE_JOIN, call("deleteAll")).unknownMethods)
    }

    // ------------------------------------------------------------------
    // 非 MPJ 家族：收到 MPJ 专属名字必须报出（MPJ 专属豁免不跨家族）
    // ------------------------------------------------------------------

    @Test
    fun `缺口D_普通LambdaQuery收到leftJoin必须报出`() {
        val statement = parse(WrapperType.LAMBDA_QUERY, eqCall("id", "1"), call("leftJoin"))
        assertEquals(
            "LambdaQueryWrapper 没有 join 语义，leftJoin 从这里消失必须可见",
            listOf("leftJoin"),
            statement.unknownMethods,
        )
    }

    @Test
    fun `缺口D_普通LambdaQuery收到union必须报出`() {
        assertEquals(listOf("union"), parse(WrapperType.LAMBDA_QUERY, call("union")).unknownMethods)
    }

    // ------------------------------------------------------------------
    // 全族通用静默项不得因分区而失效
    // ------------------------------------------------------------------

    @Test
    fun `缺口D_全族通用静默项在非MPJ家族仍静默`() {
        val statement = parse(
            WrapperType.LAMBDA_QUERY,
            call("lambda"), call("stringQuery"), call("set"), eqCall("id", "1"),
        )
        assertEquals(
            "lambda/stringQuery/set 是全族通用的静默项（类型互转 / SET 来源）",
            emptyList<String>(),
            statement.unknownMethods,
        )
    }

    @Test
    fun `缺口D_逻辑删除控制方法在任何家族都静默`() {
        val statement = parse(
            WrapperType.MPJ_LAMBDA,
            call("disableLogicDel"), call("logicDelToWhere"), eqCall("id", "1"),
        )
        assertEquals(
            "逻辑删除控制方法语义已知，任何家族都不该被报成「无法解析」",
            emptyList<String>(),
            statement.unknownMethods,
        )
        val inLambda = parse(WrapperType.LAMBDA_QUERY, call("disableLogicDel"), eqCall("id", "1"))
        assertEquals(emptyList<String>(), inLambda.unknownMethods)
    }

    /** 业务未知方法在任何家族都要报（分区不得把 else 分支收窄成「只报 MPJ」）。 */
    @Test
    fun `缺口D_业务未知方法在任何家族都报出`() {
        listOf(
            WrapperType.LAMBDA_QUERY, WrapperType.MPJ_LAMBDA, WrapperType.MPJ_QUERY,
            WrapperType.MPJ_LAMBDA_QUERY, WrapperType.LAMBDA_UPDATE, WrapperType.LAMBDA_DELETE,
            WrapperType.UPDATE_JOIN, WrapperType.DELETE_JOIN,
        ).forEach { type ->
            val statement = parse(type, eqCall("id", "1"), call("statusEq"))
            assertTrue(
                "$type 下 statusEq 必须报出，实际=${statement.unknownMethods}",
                statement.unknownMethods.contains("statusEq"),
            )
        }
    }
}
