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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.awt.Container

/**
 * D324（T-ConditionRowWidthBudget）：**带值输入框**的条件行在窄视口下不得撑出横向滚动条。
 *
 * S0 取证（500px 分栏 → 视口 250，`station_id = ?` 一条条件 + 1 个值输入框）：
 * ```
 * condRow preferredSize.w = 277   （> 视口 250 ⇒ 横向滚动条）
 * insets 8+8 = 16 ; FlowLayout hgap 4 × 2 间隔 = 8
 * Σ child pref = 245 : JCheckBox 101 + JBLabel 52 + JBTextField 92
 * 旧预算 checkBoxMaxWidth() = 250 − 56 = 194（只覆盖 insets + 图标带，值输入框 92 与 hgap 8 没进预算）
 * ```
 * 把预算改成「视口 − 行内实测固定开销」（A 案）后，标签被压进剩余空间，行宽落回视口内。
 *
 * 本文件是 D324 唯一用例落点，不改既有测试。
 */
class SqlPreviewPanelConditionRowWidthTest : BasePlatformTestCase() {

    /**
     * 正：500px 分栏（视口 250）+ 带值输入框的长标签条件行 ⇒ 行 preferred 宽 ≤ 视口，
     * 且标签仍 ≥ [SqlPreviewPanel.MIN_CHECKBOX_TEXT_WIDTH]。
     */
    fun testValueFieldConditionRowFitsViewportAt500PxSplit() {
        val panel = SqlPreviewPanel(project)
        val split = panel.splitPaneForTest()!!
        split.setSize(500, 400)
        split.doLayout()
        split.proportion = 0.5f
        split.doLayout()
        (split.firstComponent as JBScrollPane).doLayout()

        panel.showResult(conditionResult(longLabel = true))
        val scroll = split.firstComponent as JBScrollPane
        val viewport = scroll.viewport
        split.doLayout()
        layoutTree(scroll)

        val condRow = panel.conditionCheckboxForTest(0)!!.parent as Container
        val rowPref = condRow.preferredSize.width
        assertTrue(
            "500px 分栏下条件行不应撑出横向滚动条（rowPref=$rowPref, viewport=${viewport.width}）",
            rowPref <= viewport.width,
        )
        // 标签保底可读：预算下限仍是 MIN_CHECKBOX_TEXT_WIDTH
        val checkBox = panel.conditionCheckboxForTest(0)!!
        val metrics = checkBox.getFontMetrics(checkBox.font)
        assertTrue(
            "标签不应被压到 0（text='${checkBox.text}'）",
            checkBox.preferredSize.width >= SqlPreviewPanel.MIN_CHECKBOX_TEXT_WIDTH,
        )
        assertTrue("标签应有可读文本", metrics.stringWidth(checkBox.text ?: "") > 0)
        panel.clear()
    }

    /**
     * 正：同样形态在 800px 分栏（视口 400）下标签**不被截断**——证明预算没被整体改小。
     */
    fun testValueFieldConditionRowNotTruncatedAt800PxSplit() {
        val panel = SqlPreviewPanel(project)
        val split = panel.splitPaneForTest()!!
        split.setSize(800, 400)
        split.doLayout()
        split.proportion = 0.5f
        split.doLayout()
        (split.firstComponent as JBScrollPane).doLayout()

        panel.showResult(conditionResult(longLabel = true))
        val scroll = split.firstComponent as JBScrollPane
        split.doLayout()
        layoutTree(scroll)

        val checkBox = panel.conditionCheckboxForTest(0)!!
        // 800px 分栏（视口 400）固定开销 ~144 ⇒ 预算 ~256，短标签必须完整可见
        assertFalse(
            "宽面板下标签不应被截断（text='${checkBox.text}'）",
            (checkBox.text ?: "").contains("…"),
        )
        panel.clear()
    }

    /** 夹具：一条带单值输入框的动态条件，标签长短可切换。 */
    private fun conditionResult(longLabel: Boolean): PreviewResult {
        val label = if (longLabel) {
            "station_id is not null and station_id = ?"
        } else {
            "station_id = ?"
        }
        val view = ConditionView(
            "c0", label, "StringUtils.isNotBlank(param1)", true,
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
                                label, "param1", listOf("param1"),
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
}
