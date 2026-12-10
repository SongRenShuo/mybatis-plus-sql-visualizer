package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.ConditionToggle
import cn.song.mybatisplus.visualizer.model.ConditionView
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlPreviewModel
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.MySqlDialect
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBScrollPane
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.awt.Container

/**
 * D324（T-ConditionRowWidthBudget）：**带值输入框**的条件行在窄视口下不得撑出横向滚动条。
 *
 * S0 取证（500px 分栏 → 视口 250，`station_id is not null and station_id = ?` 一条条件 + 1 个值输入框）：
 * ```
 * condRow preferredSize.w = 300   （> 视口 250 ⇒ 横向滚动条）
 * insets 8+8 = 16 ; FlowLayout hgap 4 × 2 间隔 = 8
 * Σ child pref = 268 : JCheckBox 124 + JBLabel 52 + JBTextField 92
 * 旧预算 checkBoxMaxWidth() = 250 − 56 = 194（只覆盖 insets + 图标带，值输入框 92 与 hgap 8 没进预算）
 * ```
 * 把预算改成「视口 − 行内实测固定开销」（A 案）后，标签被压进剩余空间，行宽落回视口内。
 *
 * **装置口径**（照抄 `SqlPreviewPanelFixedScopeTest#testFixedScopeLayoutAt500PxSplit`，实测能在
 * 构建期拿到真实视口）：`setSize → doLayout → proportion → doLayout → 左栏 doLayout` 之后才
 * `showResult`。少了这三步，构建期 `viewport.width` 仍是 0，`checkBoxMaxWidth` 只能走
 * `CHECKBOX_BUDGET_FALLBACK_PX`（280）兜底——测到的就不是视口口径下的预算。
 *
 * 本文件是 D324 唯一用例落点，不改既有测试。
 */
class SqlPreviewPanelConditionRowWidthTest : BasePlatformTestCase() {

    /**
     * 正：500px 分栏（视口 250）+ 带值输入框的**长标签**条件行 ⇒ 行 preferred 宽 ≤ 视口，
     * 且标签仍 ≥ [SqlPreviewPanel.MIN_CHECKBOX_TEXT_WIDTH]。
     *
     * 标签用 216px 的长文案（不是 76px 的短文案）：短文案永远撞不到预算上限，
     * 用例就退回成「测常量」（旧 `viewport - 56` 下短文案恰好 249 ≤ 250，是绿的红线盲区）。
     */
    fun testValueFieldConditionRowFitsViewportAt500PxSplit() {
        val panel = SqlPreviewPanel(project)
        val split = panel.splitPaneForTest()!!
        split.setSize(500, 160)
        split.doLayout()
        split.proportion = 0.5f
        split.doLayout()
        (split.firstComponent as JBScrollPane).doLayout()

        panel.showResult(conditionResult())
        val scroll = split.firstComponent as JBScrollPane
        val viewport = scroll.viewport
        split.doLayout()
        layoutTree(scroll)
        // 真实链路：首帧构建期视口可能未布局，视口尺寸落地后由防抖重排按实测预算重算标签
        panel.relabelParamLabels()

        val condRow = panel.conditionCheckboxForTest(0)!!.parent as Container
        val rowPref = condRow.preferredSize.width
        assertTrue(
            "500px 分栏下条件行不应撑出横向滚动条（rowPref=$rowPref, viewport=${viewport.width}）",
            rowPref <= viewport.width,
        )
        // 标签保底可读：预算下限仍是 MIN_CHECKBOX_TEXT_WIDTH
        val checkBox = panel.conditionCheckboxForTest(0)!!
        assertTrue(
            "标签不应被压到保底宽度以下（cbPref=${checkBox.preferredSize.width}）",
            checkBox.preferredSize.width >= SqlPreviewPanel.MIN_CHECKBOX_TEXT_WIDTH,
        )
        assertTrue("标签应有可读文本", !checkBox.text.isNullOrEmpty())
        panel.clear()
    }

    /**
     * 正：同样形态在 800px 分栏（视口 400）下标签**不被截断**——证明预算没被整体改小。
     *
     * 断言「复选框文本 == 完整标签」而非「不含省略号」：`ellipsize` 中段省略用的是单字符 `…`，
     * 它可能落在一对 surrogate 之间断言不到全貌，直接比字符串全文最实。
     */
    fun testValueFieldConditionRowNotTruncatedAt800PxSplit() {
        val panel = SqlPreviewPanel(project)
        val split = panel.splitPaneForTest()!!
        split.setSize(800, 160)
        split.doLayout()
        split.proportion = 0.5f
        split.doLayout()
        (split.firstComponent as JBScrollPane).doLayout()

        panel.showResult(conditionResult())
        val scroll = split.firstComponent as JBScrollPane
        split.doLayout()
        layoutTree(scroll)
        panel.relabelParamLabels()

        val checkBox = panel.conditionCheckboxForTest(0)!!
        assertEquals("800px 分栏下标签应完整可见，不得截断", FULL_LABEL, checkBox.text)
        panel.clear()
    }

    /** 夹具：一条带单值输入框的动态条件，标签 216px（长到能撞上 500px 分栏的预算上限）。 */
    private fun conditionResult(): PreviewResult {
        val view = ConditionView(
            "c0", FULL_LABEL, "StringUtils.isNotBlank(param1)", true,
            "param1", listOf("param1"),
        )
        return PreviewResult(
            sql = "SELECT id, station_id, name\nFROM car_device_info",
            compactSql = "SELECT id, station_id, name FROM car_device_info",
            unresolvedParams = emptyList(),
            paramTable = null,
            wrapperType = WrapperType.LAMBDA_QUERY,
            tableName = "car_device_info",
            columns = listOf("id", "station_id", "name"),
            previewModel = SqlPreviewModel(
                SelectStatement(
                    table = TableInfo(
                        entityClassName = "DeviceInfoEntity",
                        tableName = "car_device_info",
                        columns = listOf(
                            ColumnInfo("id", "id", isId = true, fieldType = "java.lang.Long"),
                            ColumnInfo("stationId", "station_id", fieldType = "java.lang.Long"),
                            ColumnInfo("name", "name", fieldType = "java.lang.String"),
                        ),
                    ),
                    conditions = listOf(
                        Condition.Simple(
                            ColumnRef(columnName = "station_id"), "=", SqlValue.Placeholder("param1"),
                            toggle = ConditionToggle(
                                "c0", "StringUtils.isNotBlank(param1)", true,
                                FULL_LABEL, "param1", listOf("param1"),
                            ),
                        ),
                    ),
                ),
                MySqlDialect,
                formatSql = true,
                conditionViews = listOf(view),
            ),
        )
    }

    /** headless 未显示组件 validate() 不布局（peer 为 null）——同步 doLayout 递归布局组件树。 */
    private fun layoutTree(container: Container) {
        container.doLayout()
        container.components.filterIsInstance<Container>().forEach { layoutTree(it) }
    }

    private companion object {
        /** 216px @ Dialog bold 12 —— 足够长到撞上 500px 分栏（视口 250）的预算上限。 */
        const val FULL_LABEL = "station_id is not null and station_id = ? and status = 1"
    }
}
