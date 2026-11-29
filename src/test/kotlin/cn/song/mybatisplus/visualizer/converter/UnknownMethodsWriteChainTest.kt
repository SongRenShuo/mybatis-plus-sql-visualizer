package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.UpdateStatement
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.SqlGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D278 缺口 C：`unknownMethods` 上提到 [SqlStatement] 基类后，UPDATE / DELETE 全族都要能带出
 * 未识别的链方法名——此前只有 SELECT 有该字段，写族少一条 WHERE 时完全静默。
 *
 * 这里锁定两件事：
 *  1. 四个写族 converter（LambdaUpdate / UpdateJoin / LambdaDelete / DeleteJoin）把解析器的
 *     未识别方法名接进语句模型（model 层可见性）；
 *  2. [cn.song.mybatisplus.visualizer.ui.SqlPreviewService.buildWarning] 对写族也产出红字
 *     （产物级可见性，不只是字段非空）。
 */
class UnknownMethodsWriteChainTest {

    private val table = TableInfo(
        entityClassName = "DeviceInfoEntity",
        tableName = "car_device_info",
        columns = listOf(
            ColumnInfo("id", "id", isId = true),
            ColumnInfo("status", "status"),
        ),
    )

    private fun eqCall(column: String, value: String) = WrapperCall(
        "eq",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    /** 自研 wrapper 的语义化链方法（收集层能过、解析层不认）。 */
    private fun customFilterCall() = WrapperCall(
        "someCustomFilter",
        listOf(WrapperArg.ValueArg(SqlValue.Literal("x"))),
    )

    private fun setCall(column: String, value: String) = WrapperCall(
        "set",
        listOf(WrapperArg.ColumnArg(ColumnRef(columnName = column)), WrapperArg.ValueArg(SqlValue.Literal(value))),
    )

    // ------------------------------------------------------------------
    // model 层：四个写族 converter 都带出未识别方法名
    // ------------------------------------------------------------------

    @Test
    fun `缺口C_LambdaUpdate未识别方法带出`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_UPDATE, "DeviceInfoEntity",
            listOf(setCall("status", "1"), eqCall("id", "1"), customFilterCall()),
        )
        val statement = LambdaUpdateConverter.convert(chain, table)
        assertTrue("应是 UpdateStatement", statement is UpdateStatement)
        assertEquals(
            "未识别的 someCustomFilter 必须随 UPDATE 带出",
            listOf("someCustomFilter(x)"),
            statement.unknownMethods,
        )
    }

    @Test
    fun `缺口C_UpdateJoin未识别方法带出`() {
        val chain = WrapperChain(
            WrapperType.UPDATE_JOIN, "DeviceInfoEntity",
            listOf(setCall("status", "1"), eqCall("id", "1"), customFilterCall()),
        )
        val statement = UpdateJoinConverter.convert(chain, table)
        assertEquals(
            "联表 UPDATE 同样要带出未识别方法",
            listOf("someCustomFilter(x)"),
            statement.unknownMethods,
        )
    }

    @Test
    fun `缺口C_LambdaDelete未识别方法带出`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_DELETE, "DeviceInfoEntity",
            listOf(eqCall("id", "1"), customFilterCall()),
        )
        val statement = LambdaDeleteConverter.convert(chain, table)
        assertTrue("应是 DeleteStatement", statement is DeleteStatement)
        assertEquals(
            "未识别的 someCustomFilter 必须随 DELETE 带出",
            listOf("someCustomFilter(x)"),
            statement.unknownMethods,
        )
    }

    @Test
    fun `缺口C_DeleteJoin未识别方法带出`() {
        val chain = WrapperChain(
            WrapperType.DELETE_JOIN, "DeviceInfoEntity",
            listOf(eqCall("id", "1"), customFilterCall()),
        )
        val statement = DeleteJoinConverter.convert(chain, table)
        assertEquals(
            "联表 DELETE 同样要带出未识别方法",
            listOf("someCustomFilter(x)"),
            statement.unknownMethods,
        )
    }

    /** 全部识别时写族清单为空（避免把正常预览变成告警）。 */
    @Test
    fun `缺口C_写族全部识别时清单为空`() {
        val updateChain = WrapperChain(
            WrapperType.LAMBDA_UPDATE, "DeviceInfoEntity",
            listOf(setCall("status", "1"), eqCall("id", "1")),
        )
        assertEquals(emptyList<String>(), LambdaUpdateConverter.convert(updateChain, table).unknownMethods)

        val deleteChain = WrapperChain(
            WrapperType.LAMBDA_DELETE, "DeviceInfoEntity", listOf(eqCall("id", "1")),
        )
        assertEquals(emptyList<String>(), LambdaDeleteConverter.convert(deleteChain, table).unknownMethods)
    }

    // ------------------------------------------------------------------
    // 产物级：写族语句模型确实少了条件（渲染语义未变，只是现在留了痕）
    // ------------------------------------------------------------------
    // 「面板红字」的端到端断言见 ui 包 UnknownMethodsWriteChainPreviewTest（需 PSI 环境）；
    // 这里只钉 model 层：SQL 产物不被可见性改造改变。

    @Test
    fun `缺口C_UPDATE渲染产物不变只多留痕`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_UPDATE, "DeviceInfoEntity",
            listOf(setCall("status", "1"), eqCall("id", "1"), customFilterCall()),
        )
        val statement = LambdaUpdateConverter.convert(chain, table)
        val sql = SqlGenerator.generate(statement)
        assertTrue("条件应保留：$sql", sql.contains("WHERE id = 1"))
        assertTrue("未识别方法不得凭空变条件：$sql", !sql.contains("someCustomFilter"))
        assertTrue("SET 应保留：$sql", sql.contains("SET status = 1"))
    }

    @Test
    fun `缺口C_DELETE渲染产物不变只多留痕`() {
        val chain = WrapperChain(
            WrapperType.LAMBDA_DELETE, "DeviceInfoEntity",
            listOf(eqCall("id", "1"), customFilterCall()),
        )
        val statement = LambdaDeleteConverter.convert(chain, table)
        val sql = SqlGenerator.generate(statement)
        assertTrue("条件应保留：$sql", sql.contains("WHERE id = 1"))
        assertTrue("未识别方法不得凭空变条件：$sql", !sql.contains("someCustomFilter"))
    }
}
