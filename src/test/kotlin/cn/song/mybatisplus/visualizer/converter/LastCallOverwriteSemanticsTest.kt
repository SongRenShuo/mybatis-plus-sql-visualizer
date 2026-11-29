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
 * ## D297 起的混合链口径
 *
 * `limit` 与非 `limit` 共用 MP 的同一个 lastSql 槽（单槽覆盖）：末条是 limit 形态 → 走 `limit`
 * 字段、`rawTail` 为 null；末条是非 limit → 进 `rawTail`。写族的 **LIMIT 形态末条仍不渲染**
 * （UpdateStatement 无 limit 字段，MySQL `UPDATE ... LIMIT n` 未建模）——已知残留，见计划册 §四。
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

    // ------------------------------------------------------------------
    // 判据 5（D297）：混合链——limit 与非 limit 共用 MP 的同一个 lastSql 槽
    // ------------------------------------------------------------------
    @Test
    fun `D297_末条为limit形态_不渲染被覆盖的非limit尾缀`() {
        val statement = convert(
            listOf(
                setCall("useTotal", "1"),
                eqCall("id", "5"),
                lastCall("AND flag = 1"),   // ← MP 被覆盖掉，不执行
                lastCall("limit 10"),
            ),
        )
        assertNull(
            "末条是 limit 形态：被覆盖的非 limit 那条不得渲染（MP 只保留最后一条），实际=${statement.rawTail}",
            statement.rawTail,
        )
    }

    @Test
    fun `D297_前导空白的LIMIT同样按limit判`() {
        // L117 判据同源：rawTailFragment 与 QueryWrapperParser.isLimitPrefixed 都走 isLimitTail（trimStart）
        val statement = convert(
            listOf(setCall("useTotal", "1"), eqCall("id", "5"), lastCall("  LIMIT 10")),
        )
        assertNull("`  LIMIT 10` 是 LIMIT 语义位，不得当尾缀渲染", statement.rawTail)
    }
}
