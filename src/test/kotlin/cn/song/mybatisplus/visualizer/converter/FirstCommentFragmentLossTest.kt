package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D293 补充：`first` / `comment` 的 `?.let {}` 无 else —— 纯运行期片段时整条静默丢失。
 *
 * ## 根因
 *
 * `QueryWrapperParser.kt` 的 `when` 里：
 *
 * ```kotlin
 * "first" -> call.args.firstOrNull().asSqlFragment()?.let {
 *     rawFirst = it.text
 *     rawFirstParams = it.params
 * }
 * "comment" -> comment = call.args.firstOrNull().asSqlFragment()?.text
 * ```
 *
 * `asSqlFragment()`（`WrapperConverter.kt:114-121`）对「实参是 `SqlValue.Placeholder` 且
 * `fragment == null`」（纯运行期片段，如 `first(hintVar)` 的变量）返回 null → `let` 块不执行 →
 * `first` / `comment` 整条丢失，且**不经过任何留痕通道**（分支被命中了，所以也不进 `unknownMethods`）。
 *
 * 这与 D286 修的「赋值函数返回空集合」不同形：这里连赋值都没发生，不是「返回空」而是「没返回」。
 * 上一册 §9.3 已登记此条并交主控裁决，本册接手。
 *
 * ## 行为约定（本类钉住）
 *
 * - `first` 丢失 → **留痕**（SQL 最前片段丢了，如 hint 或分页前缀，后果明确）
 * - `comment` 丢失 → **不留痕**（注释丢失无害，留痕会变成噪音红字）；但结构上也不该靠 `let` 隐式跳过
 */
class FirstCommentFragmentLossTest {

    private val table = TableInfo(
        entityClassName = "UserEntity",
        tableName = "user_entity",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
        ),
    )

    private fun lit(v: String) = cn.song.mybatisplus.visualizer.model.WrapperArg.ValueArg(SqlValue.Literal(v))

    /** 纯运行期片段：Placeholder 且 fragment 为 null（PSI 层的 `first(sqlVar)`）。 */
    private fun runtimeFragmentArg() =
        cn.song.mybatisplus.visualizer.model.WrapperArg.ValueArg(SqlValue.Placeholder("sqlVar", null))

    private fun chain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.LAMBDA_QUERY, "UserEntity", calls.toList())

    private fun parse(calls: List<WrapperCall>) = QueryWrapperParser(table).parse(chain(*calls.toTypedArray()))

    // ------------------------------------------------------------------
    // 判据 1：first 纯运行期片段丢失必须留痕
    // ------------------------------------------------------------------
    @Test
    fun `D293_first纯运行期片段丢失必须留痕`() {
        val statement = parse(listOf(WrapperCall("first", listOf(runtimeFragmentArg()))))
        assertNull("片段不可静态还原，rawFirst 应为 null", statement.rawFirst)
        assertTrue(
            "first 整条丢失必须留痕（D299：标签形如 first(…)），实际=${statement.unknownMethods}",
            statement.unknownMethods.any { it.startsWith("first(") },
        )
    }

    // ------------------------------------------------------------------
    // 判据 2：first 字面量正常透传（回归护栏）
    // ------------------------------------------------------------------
    @Test
    fun `D293_first字面量正常透传`() {
        val statement = parse(listOf(WrapperCall("first", listOf(lit("/*+ INDEX(t idx) */")))))
        assertEquals("字面量片段应原样透传", "/*+ INDEX(t idx) */", statement.rawFirst)
        assertTrue("正常透传不该留痕", statement.unknownMethods.isEmpty())
    }

    // ------------------------------------------------------------------
    // 判据 3：comment 纯运行期片段丢失**不**留痕（注释丢失无害，避免噪音）
    // ------------------------------------------------------------------
    @Test
    fun `D293_comment纯运行期片段丢失不留痕`() {
        val statement = parse(listOf(WrapperCall("comment", listOf(runtimeFragmentArg()))))
        assertNull("片段不可静态还原，comment 应为 null", statement.comment)
        assertTrue(
            "comment 丢失不报红字（注释无害，留痕会变噪音），实际=${statement.unknownMethods}",
            // D299：标签形如 `comment(…)`；按前缀判，避免精确串在新粒度下变成空绿
            statement.unknownMethods.none { it.startsWith("comment") },
        )
    }

    // ------------------------------------------------------------------
    // 判据 4：comment 字面量正常透传（回归护栏）
    // ------------------------------------------------------------------
    @Test
    fun `D293_comment字面量正常透传`() {
        val statement = parse(listOf(WrapperCall("comment", listOf(lit("/* audit */")))))
        assertEquals("字面量注释应原样透传", "/* audit */", statement.comment)
    }
}
