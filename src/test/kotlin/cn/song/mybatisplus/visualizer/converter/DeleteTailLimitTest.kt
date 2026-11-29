package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.MySqlDialect
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D287：删除族尾段（`last`）不再静默丢内容。
 *
 * 取证结论（改前实测，见计划册 §实施记录）：
 *  - 非 limit 尾缀 `last("AND flag = 1")` 改前只由 D278 缺口 E 捕获（`unknownMethods` 非空）、
 *    **尾缀本身不渲染**；D297 起删除族补 `rawTail`（MP 的 DELETE 模板同样拼 LAST_SQL_SEGMENT，
 *    `AbstractMethod.java:249`），尾缀渲染进 SQL 且解析期那条「last 无法解析」不再出（假红字）；
 *  - 真正未捕获的是**合法 LIMIT**：`LambdaDeleteWrapper` 路径下 `last("LIMIT 10")` 解析成功，
 *    但 `LambdaDeleteConverter` 没把 `parsed.limit` 交给语句模型 → 预览产出无 LIMIT 的 DELETE。
 *    这是本任务实际修掉的头号缺口（比「解析失败静默」更危险：解析成功却整段丢弃）。
 *  - `last("LIMIT abc")`（limit 前缀但形态非法）保持既有安全口径「不产 LIMIT」，且按 D278
 *    的既有判定**不留痕**（`UnknownMethodsParseFailureTest.缺口E_last为limit前缀但形态非法不留痕`
 *    对 SELECT 同样是零留痕）。本类钉住删除族与 SELECT 同口径，避免同一语义两侧分叉。
 */
class DeleteTailLimitTest {

    private val table = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "device_info",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
        ),
    )

    private fun eqCall(column: String, value: String) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    private fun lastCall(text: String) =
        WrapperCall("last", listOf(WrapperArg.ValueArg(SqlValue.Literal(text))))

    private fun deleteChain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.LAMBDA_DELETE, "DeviceInfoEntity", calls.toList())

    private fun deleteStatement(vararg calls: WrapperCall): DeleteStatement =
        LambdaDeleteConverter.convert(deleteChain(*calls), table) as DeleteStatement

    // ------------------------------------------------------------------
    // 头号缺口：合法 LIMIT 解析成功却被整段丢弃
    // ------------------------------------------------------------------

    @Test
    fun `D287_合法LIMIT带进语句模型`() {
        val statement = deleteStatement(eqCall("id", "1"), lastCall("LIMIT 10"))
        assertNotNull("last(\"LIMIT 10\") 解析成功，limit 必须进语句模型（改前为 null）", statement.limit)
    }

    @Test
    fun `D287_合法LIMIT渲染进DELETE`() {
        val statement = deleteStatement(eqCall("id", "1"), lastCall("LIMIT 10"))
        val sql = SqlGenerator.generate(statement, compact = true, dialect = MySqlDialect)
        assertEquals("DELETE FROM device_info WHERE id = 1 LIMIT 10", sql)
    }

    @Test
    fun `D287_offset形态LIMIT同样渲染`() {
        val statement = deleteStatement(eqCall("id", "1"), lastCall("limit 5, 10"))
        val sql = SqlGenerator.generate(statement, compact = true, dialect = MySqlDialect)
        assertEquals("DELETE FROM device_info WHERE id = 1 LIMIT 5, 10", sql)
    }

    /** 无 `last` 时 limit 仍为空（避免把所有 DELETE 都当成分页语句）。 */
    @Test
    fun `D287_无last时limit为空`() {
        val statement = deleteStatement(eqCall("id", "1"))
        assertNull(statement.limit)
        assertEquals(
            "DELETE FROM device_info WHERE id = 1",
            SqlGenerator.generate(statement, compact = true, dialect = MySqlDialect),
        )
    }

    // ------------------------------------------------------------------
    // 与 D278 既有口径的衔接（本任务不改这三条语义，只钉住删除族一致）
    // ------------------------------------------------------------------

    @Test
    fun `D287_非limit尾缀渲染进DELETE且不再报假红字`() {
        // D297：MP 的 DELETE 模板同样拼 LAST_SQL_SEGMENT（AbstractMethod.java:249），非 limit 尾缀
        // 是真会生效的。改前只留痕不渲染 → 预览显示删得更多（「面板窄、实际宽」的反向）。
        val statement = deleteStatement(eqCall("id", "1"), lastCall("AND flag = 1"))
// D297 之后删除族会渲染非 limit 尾缀，尾缀已在 SQL 里 → 不再留痕。
        // （D278 时代那条 `last(AND flag = 1)` 留痕在 D297 补上 rawTail 渲染后已不成立；
        //  D299 的实参摘要粒度对「仍然留痕」的分支生效，本例属已渲染故取空。）
        assertEquals("尾缀已渲染，不得再报「last 无法解析」", emptyList<String>(), statement.unknownMethods)
        val sql = SqlGenerator.generate(statement, compact = true, dialect = MySqlDialect)
        assertEquals("DELETE FROM device_info WHERE id = 1 AND flag = 1", sql)
        assertTrue("不产出 LIMIT：$sql", !sql.contains("LIMIT"))
    }

    @Test
    fun `D287_limit前缀非法形态与SELECT同口径不留痕`() {
        val statement = deleteStatement(eqCall("id", "1"), lastCall("LIMIT abc"))
        assertNull("非法 LIMIT 不产出 limit 子句", statement.limit)
        assertEquals(
            "与 SELECT 侧同口径（D278 判定为安全忽略、非丢内容），删除族不得单边分叉",
            emptyList<String>(),
            statement.unknownMethods,
        )
    }

    /** 方言不支持 DELETE LIMIT 时静默省略（既有方言策略），limit 字段仍在模型里。 */
    @Test
    fun `D287_非MySQL方言不渲染DELETE_LIMIT`() {
        val statement = deleteStatement(eqCall("id", "1"), lastCall("LIMIT 10"))
        val sql = SqlGenerator.generate(
            statement, compact = true,
            dialect = cn.song.mybatisplus.visualizer.sql.PostgreSQLDialect,
        )
        assertEquals("DELETE FROM device_info WHERE id = 1", sql)
        assertNotNull("模型层仍保留 limit（方言只决定渲染与否）", statement.limit)
    }

    // ------------------------------------------------------------------
    // 同族缺口（主控复核时发现；仓内纪律「同类缺陷全仓一起修」）
    //
    // DeleteJoinConverter 与 LambdaDeleteConverter 是同一缺陷形态：两者都调
    // QueryWrapperParser.parse()，都取了 conditions / unknownMethods，但都没取 parsed.limit。
    // 即 `JoinWrappers.delete(...).last("LIMIT n")` 的 LIMIT 同样静默消失。
    // ------------------------------------------------------------------

    private fun deleteJoinChain(vararg calls: WrapperCall) =
        WrapperChain(WrapperType.DELETE_JOIN, "DeviceInfoEntity", calls.toList())

    private fun deleteJoinStatement(vararg calls: WrapperCall): DeleteStatement =
        DeleteJoinConverter.convert(deleteJoinChain(*calls), table) as DeleteStatement

    @Test
    fun `D287同族_联表DELETE的合法LIMIT带进语句模型`() {
        val statement = deleteJoinStatement(eqCall("id", "1"), lastCall("LIMIT 10"))
        assertNotNull(
            "联表 DELETE 的 last(\"LIMIT 10\") 解析成功，limit 必须进语句模型（改前为 null）",
            statement.limit,
        )
    }

    @Test
    fun `D287同族_联表DELETE渲染LIMIT`() {
        val statement = deleteJoinStatement(eqCall("id", "1"), lastCall("LIMIT 10"))
        val sql = SqlGenerator.generate(statement, compact = true, dialect = MySqlDialect)
        assertTrue("联表 DELETE 必须带 LIMIT：$sql", sql.contains("LIMIT 10"))
    }
}
