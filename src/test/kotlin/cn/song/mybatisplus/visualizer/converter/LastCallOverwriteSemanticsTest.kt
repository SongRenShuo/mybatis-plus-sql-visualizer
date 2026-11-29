package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * D293：多次 `last()` 时取哪一条（`firstOrNull` → `lastOrNull`）。
 *
 * ## 根因
 *
 * MP 源码实证（`mybatis-plus-core-3.5.17-sources.jar` 的 `AbstractWrapper.java:264-269`）：
 *
 * ```java
 * public Children last(boolean condition, String lastSql) {
 *     if (condition) {
 *         this.lastSql.setStringValue(StringPool.SPACE + lastSql);
 *     }
 *     return typedThis;
 * }
 * ```
 *
 * `SharedString.setStringValue` 是覆盖语义——**多次 `last()` 只有最后一次生效**。
 *
 * 我方 `LambdaUpdateConverter` / `UpdateJoinConverter` 用 `firstOrNull { !it.text.startsWith("limit") }`
 * 取**第一条**非 limit 尾缀，恰好取反：链上两次 `last(...)` 时，预览渲染的是**用户实际不执行的那条**。
 *
 * 这不是「丢弃」（少渲染一条），是「产出错误内容」——面板上看着完全正常，比丢弃更难察觉。
 *
 * ## 本类的两条判据
 *
 * 1. 多次调用取**最后**一条（与 MP 覆盖语义一致）；
 * 2. 只有一次调用时行为不变（回归护栏）。
 *
 * ## 明确不在本类范围
 *
 * `limit` 与非 `limit` 混合链（`last("limit 10")` + `last("AND x = 1")`）在 MP 里最终只剩后者
 * （LIMIT 也丢了）——我方把两条分开渲染（limit 走 `parseLimit`、非 limit 走 `rawTail`），
 * 这**也偏离 MP**。但这条牵涉「照抄覆盖语义 vs 保留增强行为」的产品决策，本类只钉非 limit 的
 * 多次调用，混合链另见计划册 §三 V13。
 */
class LastCallOverwriteSemanticsTest {

    private val table = TableInfo(
        entityClassName = "CouponEntity",
        tableName = "coupon",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("useTotal", "use_total"),
        ),
    )

    private fun lit(v: String) = WrapperArg.ValueArg(SqlValue.Literal(v))
    private fun col(c: String) = WrapperArg.ColumnArg(ColumnRef(columnName = c))

    private fun lastCall(text: String) = WrapperCall("last", listOf(lit(text)))
    private fun eqCall(name: String, v: String) = WrapperCall("eq", listOf(col(name), lit(v)))
    private fun setCall(name: String, v: String) = WrapperCall("set", listOf(col(name), lit(v)))

    private fun updateChain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.LAMBDA_UPDATE, "CouponEntity", calls.toList())

    private fun convert(calls: List<WrapperCall>): UpdateStatement =
        LambdaUpdateConverter.convert(updateChain(*calls.toTypedArray()), table, null) as UpdateStatement

    // ------------------------------------------------------------------
    // 判据 1：多次 last 取最后一条（MP 覆盖语义）
    // ------------------------------------------------------------------
    @Test
    fun `D293_多次last取最后一条_与MP覆盖语义一致`() {
        val statement = convert(
            listOf(
                setCall("useTotal", "1"),
                eqCall("id", "5"),
                lastCall("AND version_flag = 0"),
                lastCall("AND last_total - 1 >= 0"),   // ← MP 只保留这条
            ),
        )
        assertEquals(
            "多次 last() 只有最后一次生效（MP SharedString 覆盖语义），实际=${statement.rawTail}",
            "AND last_total - 1 >= 0",
            statement.rawTail,
        )
    }

    // ------------------------------------------------------------------
    // 判据 2：单次 last 行为不变（回归护栏）
    // ------------------------------------------------------------------
    @Test
    fun `D293_单次last行为不变`() {
        val statement = convert(
            listOf(setCall("useTotal", "1"), eqCall("id", "5"), lastCall("AND flag = 1")),
        )
        assertEquals("单次 last 照原样透传", "AND flag = 1", statement.rawTail)
    }

    // ------------------------------------------------------------------
    // 判据 3：没有 last 时 rawTail 为 null（防误赋）
    // ------------------------------------------------------------------
    @Test
    fun `D293_无last时rawTail为空`() {
        val statement = convert(listOf(setCall("useTotal", "1"), eqCall("id", "5")))
        assertNull("没有 last 调用时 rawTail 必须为 null", statement.rawTail)
    }

    // ------------------------------------------------------------------
    // 判据 4：UpdateJoin 同款（同缺陷第二份实现，L117 要求同源）
    // ------------------------------------------------------------------
    @Test
    fun `D293_UpdateJoin同样取最后一条`() {
        val statement = UpdateJoinConverter.convert(
            WrapperChain(
                WrapperType.UPDATE_JOIN, "CouponEntity",
                listOf(
                    setCall("useTotal", "1"),
                    eqCall("id", "5"),
                    lastCall("AND a = 1"),
                    lastCall("AND b = 2"),   // ← MP 只保留这条
                ),
            ),
            table, null,
        ) as UpdateStatement
        assertEquals(
            "联表 UPDATE 的多次 last 同样只有最后一次生效，实际=${statement.rawTail}",
            "AND b = 2",
            statement.rawTail,
        )
    }
}
