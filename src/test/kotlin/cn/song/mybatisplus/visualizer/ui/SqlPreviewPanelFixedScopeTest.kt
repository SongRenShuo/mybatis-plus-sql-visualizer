package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.Condition
import cn.song.mybatisplus.visualizer.model.ConditionToggle
import cn.song.mybatisplus.visualizer.model.ConditionView
import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.ColumnRef
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.SelectStatement
import cn.song.mybatisplus.visualizer.model.SqlPreviewModel
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.MySqlDialect
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBScrollPane
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import javax.swing.SwingUtilities

/**
 * D322（FR-0049 / 计划册 §五 T1-A ~ T1-I）：Wrapper **固定条件**（`qw.eq("status", 1)` 这类
 * 没有判断条件的条件）不参与批量全选/全不选的作用域。
 *
 * 判据是 [ConditionView.fixed] / [ConditionToggle.fixed]（无判断条件 ⇒ 默认 true），
 * 面板侧只在**当前作用域内**批量切；「含固定」复选框显式放开作用域（用户对外说的
 * 「全不选这种模式还是要保留」），勾选态走会话级 [PreviewUiState]（跨预览粘住、不落盘）。
 *
 * 红线：不改既有测试文件——本文件是 T1 唯一的用例落点，含被加固后的布局守卫 T1-G。
 */
class SqlPreviewPanelFixedScopeTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        // 会话态会跨预览粘住（这是 D7 的诉求），用例之间必须显式复位到默认不勾
        resetBulkScope(false)
    }

    override fun tearDown() {
        try {
            resetBulkScope(false)
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // T1-A：点「全不选」时固定条件留下、动态条件消失
    // ------------------------------------------------------------------

    fun testFixedConditionSurvivesSelectNone() {
        val panel = SqlPreviewPanel(project)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelResultViewKt.showResult(panel, 
            dynamicResult(
                // `qw.eq(StringUtils.isNotBlank(param1), "id", param1)` → 动态条件
                // `qw.eq("status", 1)` → 固定条件（flagSource == null）
                conditions = listOf(
                    Condition.Simple(
                        ColumnRef(columnName = "id"), "=", SqlValue.Placeholder("param1"),
                        toggle = ConditionToggle("c0", "StringUtils.isNotBlank(param1)", true, "id = ?", "param1", listOf("param1")),
                    ),
                    Condition.Simple(
                        ColumnRef(columnName = "status"), "=", SqlValue.Literal("1"),
                        toggle = ConditionToggle("c1", null, true, "status = 1"),
                    ),
                ),
                views = listOf(
                    ConditionView("c0", "id = ?", "StringUtils.isNotBlank(param1)", true, "param1", listOf("param1")),
                    ConditionView("c1", "status = 1", null, true, null),
                ),
            ),
        )
        // 前提：两行都在，固定条件行有专属 tooltip、动态条件行有 flag 提示
        assertTrue("默认全部勾选（固定条件行也在）", panel.conditionCheckboxForTest(1)!!.isSelected)
        assertEquals(
            MpSqlVisualizerBundle.message("panel.condition.fixed.tooltip"),
            panel.conditionCheckboxForTest(1)!!.toolTipText,
        )
        assertEquals(
            MpSqlVisualizerBundle.message("panel.condition.flag", "StringUtils.isNotBlank(param1)"),
            panel.conditionCheckboxForTest(0)!!.toolTipText,
        )
        // 初始态：全部勾选 ⇒ 按钮文案「全不选」
        val toggle = panel.toggleSelectButtonForTest()!!
        assertEquals(MpSqlVisualizerBundle.message("panel.condition.selectNone"), toggle.text)

        toggle.doClick()

        // T1-A 核心：status 固定条件仍在产物里，id 动态条件已被关掉
        val sql = panel.editorForTest()!!.document.text
        assertTrue("固定条件必须留下：$sql", sql.contains("status = 1"))
        assertFalse("动态条件应被全不选关掉：$sql", sql.contains("id = "))
        // 勾选态：固定条件保持勾选 / 动态条件取消
        assertFalse(panel.conditionCheckboxForTest(0)!!.isSelected)
        assertTrue("固定条件复选框应保持勾选", panel.conditionCheckboxForTest(1)!!.isSelected)
        // 文案回到「全选」（作用域内可批量项已全部未勾，固定条件不计入判定）
        assertEquals(MpSqlVisualizerBundle.message("panel.condition.selectAll"), toggle.text)

        // 再点一次「全选」：动态条件回来，固定条件本来就在（不重复、不丢）
        toggle.doClick()
        val sql2 = panel.editorForTest()!!.document.text
        assertTrue(sql2.contains("status = 1"))
        assertTrue(sql2.contains("id = ?").or(sql2.contains("id = ")))
        assertTrue(panel.conditionCheckboxForTest(0)!!.isSelected)
        assertTrue(panel.conditionCheckboxForTest(1)!!.isSelected)
        assertEquals(MpSqlVisualizerBundle.message("panel.condition.selectNone"), toggle.text)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelSqlViewKt.clear(panel)
    }

    // ------------------------------------------------------------------
    // T1-B：全部条件都是固定条件 ⇒ 整套批量组（按钮 + 复选框）不出现
    // ------------------------------------------------------------------

    fun testAllFixedConditionsHideToggleButton() {
        val panel = SqlPreviewPanel(project)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelResultViewKt.showResult(panel, 
            dynamicResult(
                conditions = listOf(
                    Condition.Simple(
                        ColumnRef(columnName = "status"), "=", SqlValue.Literal("1"),
                        toggle = ConditionToggle("c0", null, true, "status = 1"),
                    ),
                    Condition.Simple(
                        ColumnRef(columnName = "type"), "=", SqlValue.Literal("2"),
                        toggle = ConditionToggle("c1", null, true, "type = 2"),
                    ),
                ),
                views = listOf(
                    ConditionView("c0", "status = 1", null, true, null),
                    ConditionView("c1", "type = 2", null, true, null),
                ),
            ),
        )
        // 条件行照建（单条仍可点，M19.6 探针能力不丢）
        assertEquals(2, panel.conditionCheckBoxCountForTest())
        // 批量组整体不挂：切换按钮、清除按钮、「含固定」复选框三者皆 null
        assertNull("全 fixed 时不应有全选/全不选按钮", panel.toggleSelectButtonForTest())
        assertNull("全 fixed 时不应有清除按钮（空转）", panel.clearButtonForTest())
        assertNull("全 fixed 时不应有含固定复选框", panel.fixedScopeCheckBoxForTest())
        // 标题行仍在（只是右侧没有控件）
        assertNotNull("条件分区标题行应保留", panel.conditionSectionHeaderForTest())
        // 单条仍可手动关掉，产物随之变化（探针能力保留的实证）
        panel.conditionCheckboxForTest(0)!!.doClick()
        val sql = panel.editorForTest()!!.document.text
        assertFalse("手动关掉的固定条件应从产物消失：$sql", sql.contains("status = 1"))
        assertTrue(sql.contains("type = 2"))
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelSqlViewKt.clear(panel)
    }

    // ------------------------------------------------------------------
    // T1-C：手点取消固定条件 + 点「全选」⇒ 不被加回来（保留用户手动选择）
    // ------------------------------------------------------------------

    fun testSelectAllKeepsManuallyDisabledFixedCondition() {
        val panel = SqlPreviewPanel(project)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelResultViewKt.showResult(panel, mixedResult())
        // 手动取消固定条件行
        panel.conditionCheckboxForTest(1)!!.doClick()
        assertFalse(panel.conditionCheckboxForTest(1)!!.isSelected)
        assertFalse(panel.editorForTest()!!.document.text.contains("status = 1"))

        // 再点「全不选」（此时动态条件仍勾着 ⇒ 文案是「全不选」）——再点「全选」
        val toggle = panel.toggleSelectButtonForTest()!!
        toggle.doClick() // 全不选：动态条件关
        assertFalse(panel.conditionCheckboxForTest(0)!!.isSelected)
        assertEquals(MpSqlVisualizerBundle.message("panel.condition.selectAll"), toggle.text)
        toggle.doClick() // 全选：动态条件回，固定条件**不**被加回来
        assertTrue(panel.conditionCheckboxForTest(0)!!.isSelected)
        assertFalse("手点取消的固定条件不应被全选加回来", panel.conditionCheckboxForTest(1)!!.isSelected)
        val sql = panel.editorForTest()!!.document.text
        assertFalse("固定条件仍应由用户的手动选择决定（关）：$sql", sql.contains("status = 1"))
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelSqlViewKt.clear(panel)
    }

    // ------------------------------------------------------------------
    // T1-D：勾上「含固定」⇒ 全不选/全选连固定条件一起关、一起回
    // ------------------------------------------------------------------

    fun testIncludeFixedScopeTogglesFixedTogether() {
        val panel = SqlPreviewPanel(project)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelResultViewKt.showResult(panel, mixedResult())
        val scope = panel.fixedScopeCheckBoxForTest()!!
        val toggle = panel.toggleSelectButtonForTest()!!
        // 默认不勾（安全默认；未勾时批量只切动态条件）
        assertFalse("含固定默认不勾", scope.isSelected)
        scope.doClick()
        assertTrue(scope.isSelected)
        assertEquals(
            MpSqlVisualizerBundle.message("panel.condition.includeFixed.tooltip"),
            scope.toolTipText,
        )

        // 全不选：连固定条件一起关
        toggle.doClick()
        assertFalse(panel.conditionCheckboxForTest(0)!!.isSelected)
        assertFalse("勾上含固定后全不选应连固定条件一起关", panel.conditionCheckboxForTest(1)!!.isSelected)
        val sql = panel.editorForTest()!!.document.text
        assertFalse("固定条件应被关掉：$sql", sql.contains("status = 1"))
        // 作用域＝全量 ⇒ 全部未勾 ⇒ 文案「全选」
        assertEquals(MpSqlVisualizerBundle.message("panel.condition.selectAll"), toggle.text)

        // 全选：连固定条件一起回（全关路径可用，探针能力不丢）
        toggle.doClick()
        assertTrue(panel.conditionCheckboxForTest(0)!!.isSelected)
        assertTrue("勾上含固定后全选应连固定条件一起回", panel.conditionCheckboxForTest(1)!!.isSelected)
        val sql2 = panel.editorForTest()!!.document.text
        assertTrue("固定条件应回来：$sql2", sql2.contains("status = 1"))
        assertEquals(MpSqlVisualizerBundle.message("panel.condition.selectNone"), toggle.text)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelSqlViewKt.clear(panel)
    }

    // ------------------------------------------------------------------
    // T1-E：老场景（只有动态条件）⇒ 不出现「含固定」复选框，标题行与产物同今天
    // ------------------------------------------------------------------

    fun testLegacyDynamicOnlyHasNoFixedScopeCheckBox() {
        val panel = SqlPreviewPanel(project)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelResultViewKt.showResult(panel, 
            dynamicResult(
                conditions = listOf(
                    Condition.Simple(
                        ColumnRef(columnName = "id"), "=", SqlValue.Placeholder("param1"),
                        toggle = ConditionToggle("c0", "StringUtils.isNotBlank(param1)", true, "id = ?", "param1", listOf("param1")),
                    ),
                ),
                views = listOf(
                    ConditionView("c0", "id = ?", "StringUtils.isNotBlank(param1)", true, "param1", listOf("param1")),
                ),
            ),
        )
        assertNull("老场景不应出现含固定复选框", panel.fixedScopeCheckBoxForTest())
        // 批量组照旧在位（两个按钮都在）
        val toggle = panel.toggleSelectButtonForTest()!!
        assertNotNull(panel.clearButtonForTest())
        assertEquals(MpSqlVisualizerBundle.message("panel.condition.selectNone"), toggle.text)
        // 产物与批量动作行为逐字节同今天：全不选 → WHERE 段消失，全选 → 回来
        toggle.doClick()
        assertFalse(panel.editorForTest()!!.document.text.contains("id = "))
        toggle.doClick()
        assertTrue(panel.editorForTest()!!.document.text.contains("id = ?").or(
            panel.editorForTest()!!.document.text.contains("id = "),
        ))
        // 作用域控件缺席 ⇒ 不该因为「这次没固定条件」把会话态悄悄改掉（仍为默认 false）
        assertFalse(bulkIncludeFixedState())
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelSqlViewKt.clear(panel)
    }

    // ------------------------------------------------------------------
    // T1-G：500px 分栏布局回归——按钮**右缘**在视口内 + 标题至少 2 字宽
    // ------------------------------------------------------------------

    fun testFixedScopeLayoutAt500PxSplit() {
        val panel = SqlPreviewPanel(project)
        val split = panel.splitPaneForTest()!!
        // 与 SqlPreviewPanelDynamicBatchTest#testSelectAllButtonsOnConditionSectionHeader 同口径：
        // 先布局再 showResult（截断上限按视口宽度计算）
        split.setSize(500, 120)
        split.doLayout()
        split.proportion = 0.5f
        split.doLayout()
        (split.firstComponent as JBScrollPane).doLayout()
        // 固定条件 + 动态条件（两条都 checkbox-only，不带值输入框）：让**标题行**成为最宽子件，
        // 这样断言量到的就是标题行本身的宽度预算。带值输入框的条件行在 500px 下另有 1px 级的既有溢出
        // （标签截断预算 = 视口-56，量到 251），与本条要钉的「标题行不越界」不是同一件事，不能混在一起判。
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelResultViewKt.showResult(panel, 
            dynamicResult(
                conditions = listOf(
                    Condition.Simple(
                        ColumnRef(columnName = "station_id"), "=", SqlValue.Literal("1"),
                        toggle = ConditionToggle("c0", "true", true, "station_id = 1"),
                    ),
                    Condition.Simple(
                        ColumnRef(columnName = "status"), "=", SqlValue.Literal("1"),
                        toggle = ConditionToggle("c1", null, true, "status = 1"),
                    ),
                ),
                views = listOf(
                    ConditionView("c0", "station_id = 1", "true", true, null),
                    ConditionView("c1", "status = 1", null, true, null),
                ),
            ),
        )
        val scroll = split.firstComponent as JBScrollPane
        val viewport = scroll.viewport
        val toggle = panel.toggleSelectButtonForTest()!!
        val clear = panel.clearButtonForTest()!!
        val scope = panel.fixedScopeCheckBoxForTest()!!
        // 三者都在参数面板内（随列表滚动，不是固定视口外）
        assertTrue(SwingUtilities.isDescendingFrom(scope, viewport.view))
        assertTrue(SwingUtilities.isDescendingFrom(toggle, viewport.view))
        // 逐层布局后**右缘**在视口内（旧守卫只看左缘，按钮被裁一半也绿）
        split.doLayout()
        layoutTree(scroll)
        for ((name, button) in listOf("含固定" to scope, "全不选" to toggle, "清除" to clear)) {
            val right = SwingUtilities.convertPoint(button, button.width, 0, viewport.view).x
            assertTrue("$name 右缘应位于视口内（right=$right, viewport=${viewport.width}）", right <= viewport.width)
            val left = SwingUtilities.convertPoint(button, 0, 0, viewport.view).x
            assertTrue("$name 左缘应位于视口内（left=$left）", left >= 0)
        }
        // 标题「动态条件」至少露出 2 个字宽（标题行宽度是既有事故点）
        val title = findTitleSeparator(panel)
        assertNotNull("应能找到动态条件分区的 TitledSeparator", title)
        val titleWidth = title!!.preferredSize.width
        val twoCharWidth = title.getFontMetrics(title.font).stringWidth(
            MpSqlVisualizerBundle.message("panel.condition.section").take(2),
        )
        assertTrue(
            "标题至少应露出 2 字宽（width=$titleWidth, 2字=$twoCharWidth）",
            titleWidth >= twoCharWidth && titleWidth > 0,
        )
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelSqlViewKt.clear(panel)
        // 更窄视口（420 → 视口 ~210）：整组放不下 ⇒ 换到第二行（标题独占一行），按钮仍不越界。
        // 这条钉的是 D322 的布局降级：不砍控件、不砍标签，只换行。
        val narrow = SqlPreviewPanel(project)
        val narrowSplit = narrow.splitPaneForTest()!!
        narrowSplit.setSize(420, 160)
        narrowSplit.doLayout()
        narrowSplit.proportion = 0.5f
        narrowSplit.doLayout()
        (narrowSplit.firstComponent as JBScrollPane).doLayout()
        narrow.showResult(
            dynamicResult(
                // 必须同时有固定条件与动态条件：全 fixed 时整组批量控件按 D3 不挂（那是另一条用例的判据）
                conditions = listOf(
                    Condition.Simple(
                        ColumnRef(columnName = "status"), "=", SqlValue.Literal("1"),
                        toggle = ConditionToggle("c0", null, true, "status = 1"),
                    ),
                    Condition.Simple(
                        ColumnRef(columnName = "station_id"), "=", SqlValue.Literal("1"),
                        toggle = ConditionToggle("c1", "true", true, "station_id = 1"),
                    ),
                ),
                views = listOf(
                    ConditionView("c0", "status = 1", null, true, null),
                    ConditionView("c1", "station_id = 1", "true", true, null),
                ),
            ),
        )
        val narrowScroll = narrowSplit.firstComponent as JBScrollPane
        val narrowViewport = narrowScroll.viewport
        narrowSplit.doLayout()
        layoutTree(narrowScroll)
        val narrowScope = narrow.fixedScopeCheckBoxForTest()!!
        val narrowToggle = narrow.toggleSelectButtonForTest()!!
        val narrowClear = narrow.clearButtonForTest()!!
        for ((name, button) in listOf("含固定" to narrowScope, "全不选" to narrowToggle, "清除" to narrowClear)) {
            val right = SwingUtilities.convertPoint(button, button.width, 0, narrowViewport.view).x
            assertTrue("$name 右缘应在窄视口内（right=$right, viewport=${narrowViewport.width}）", right <= narrowViewport.width)
        }
        val narrowTitle = findTitleSeparator(narrow)
        assertNotNull("窄视口下仍应有标题", narrowTitle)
        val titleBottom = SwingUtilities.convertPoint(narrowTitle!!, 0, narrowTitle.height, narrowViewport.view).y
        val scopeTop = SwingUtilities.convertPoint(narrowScope, 0, 0, narrowViewport.view).y
        assertTrue(
            "窄视口下操作组应换到标题下方（titleBottom=$titleBottom, scopeTop=$scopeTop）",
            scopeTop >= titleBottom,
        )
        narrow.clear()
    }

    // ------------------------------------------------------------------
    // T1-H：面板 A 勾上「含固定」→ 关闭 → 同会话新开面板 B ⇒ 勾选态沿用且生效
    // ------------------------------------------------------------------

    fun testIncludeFixedScopeSticksAcrossPanels() {
        val panelA = SqlPreviewPanel(project)
        panelA.showResult(mixedResult())
        panelA.fixedScopeCheckBoxForTest()!!.doClick()
        assertTrue(panelA.fixedScopeCheckBoxForTest()!!.isSelected)
        assertTrue("勾选态应写回会话服务", bulkIncludeFixedState())
        panelA.clear()

        // 同一会话里新开一份预览（另一份含固定条件的面板 B）
        val panelB = SqlPreviewPanel(project)
        panelB.showResult(mixedResult())
        val scopeB = panelB.fixedScopeCheckBoxForTest()!!
        assertTrue("新面板的含固定复选框应为勾选态", scopeB.isSelected)
        // 点一次「全不选」⇒ 连固定条件一起关
        panelB.toggleSelectButtonForTest()!!.doClick()
        assertFalse(panelB.conditionCheckboxForTest(0)!!.isSelected)
        assertFalse("含固定沿用后全不选应连固定条件一起关", panelB.conditionCheckboxForTest(1)!!.isSelected)
        val sql = panelB.editorForTest()!!.document.text
        assertFalse("固定条件应被关掉：$sql", sql.contains("status = 1"))
        panelB.clear()
    }

    // ------------------------------------------------------------------
    // T1-I：PreviewUiState 默认值 / 不写 PluginSettings / 无固定条件的预览不改写会话态
    // ------------------------------------------------------------------

    fun testPreviewUiStateDefaultAndNoPersistence() {
        // 新会话默认不勾
        assertFalse("PreviewUiState 默认应为不勾", PreviewUiState().bulkIncludesFixedConditions)
        // 服务是 APP 级（跨预览共享，且不是 PluginSettings 的持久化字段）
        val app = ApplicationManager.getApplication()
        assertNotNull("测试沙盒应有 Application", app)
        val service = app.getService(PreviewUiState::class.java)
        assertNotNull("PreviewUiState 应能作为 APP 服务取到", service)
        assertFalse(service!!.bulkIncludesFixedConditions)

        // 无固定条件的预览不建控件，也不改写会话态（不能因为「这次没固定条件」把勾选悄悄清掉）
        service.bulkIncludesFixedConditions = true
        val panel = SqlPreviewPanel(project)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelResultViewKt.showResult(panel, 
            dynamicResult(
                conditions = listOf(
                    Condition.Simple(
                        ColumnRef(columnName = "id"), "=", SqlValue.Placeholder("param1"),
                        toggle = ConditionToggle("c0", "StringUtils.isNotBlank(param1)", true, "id = ?", "param1", listOf("param1")),
                    ),
                ),
                views = listOf(
                    ConditionView("c0", "id = ?", "StringUtils.isNotBlank(param1)", true, "param1", listOf("param1")),
                ),
            ),
        )
        assertNull("无固定条件的预览不建该控件", panel.fixedScopeCheckBoxForTest())
        assertTrue("无固定条件的预览不应改写会话态", service.bulkIncludesFixedConditions)
        cn.song.mybatisplus.visualizer.ui.SqlPreviewPanelSqlViewKt.clear(panel)
        // 清空面板也不清会话态（跨预览粘住）
        assertTrue(service.bulkIncludesFixedConditions)
        // 换预览不重置：含固定条件的预览读到的仍是 true
        val panel2 = SqlPreviewPanel(project)
        panel2.showResult(mixedResult())
        assertTrue(panel2.fixedScopeCheckBoxForTest()!!.isSelected)
        panel2.clear()
        resetBulkScope(false)
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 典型混合场景：一条动态条件（c0）+ 一条固定条件（c1，`qw.eq("status", 1)`）。 */
    private fun mixedResult(): PreviewResult = dynamicResult(
        conditions = listOf(
            Condition.Simple(
                ColumnRef(columnName = "id"), "=", SqlValue.Placeholder("param1"),
                toggle = ConditionToggle("c0", "StringUtils.isNotBlank(param1)", true, "id = ?", "param1", listOf("param1")),
            ),
            Condition.Simple(
                ColumnRef(columnName = "status"), "=", SqlValue.Literal("1"),
                toggle = ConditionToggle("c1", null, true, "status = 1"),
            ),
        ),
        views = listOf(
            ConditionView("c0", "id = ?", "StringUtils.isNotBlank(param1)", true, "param1", listOf("param1")),
            ConditionView("c1", "status = 1", null, true, null),
        ),
        params = emptyList(),
    )

    /** 构造带动态条件模型的预览结果（面板走模型级重生成路径）。 */
    private fun dynamicResult(
        conditions: List<Condition>,
        views: List<ConditionView>,
        params: List<String> = emptyList(),
    ): PreviewResult {
        val statement = SelectStatement(table = tableInfo(), conditions = conditions)
        val model = SqlPreviewModel(statement, MySqlDialect, formatSql = true, conditionViews = views)
        // k2j：PreviewResult 是 Java 类（无命名参数），全参位置构造
        return PreviewResult(
            "SELECT id, station_id, name\nFROM car_device_info",
            "SELECT id, station_id, name FROM car_device_info",
            params,
            if (params.isEmpty()) null else "-- 参数对照: [${params.joinToString(", ") { "$it=?" }}]",
            WrapperType.LAMBDA_QUERY,
            "car_device_info",
            null,
            listOf("id", "station_id", "name"),
            java.util.Map.of(),
            null,
            model,
            emptyList(),
            emptyList(),
            null,
            null,
            java.util.Map.of(),
            emptyList(),
            emptyList(),
            null,
            emptyList(),
        )
    }

    private fun tableInfo() = TableInfo(
        "DeviceInfoEntity",
        "car_device_info",
        listOf(
            ColumnInfo("id", "id", true, false, "java.lang.Long"),
            ColumnInfo("stationId", "station_id", false, false, "java.lang.Long"),
            ColumnInfo("name", "name", false, false, "java.lang.String"),
        ),
    )

    /** 会话态复位（用例间隔离；测试沙盒有 Application，直接取 APP 服务写）。 */
    private fun resetBulkScope(value: Boolean) {
        runCatching {
            ApplicationManager.getApplication()?.getService(PreviewUiState::class.java)
                ?.bulkIncludesFixedConditions = value
        }
    }

    /** 递归找面板里的动态条件分区 TitledSeparator（按标题文案匹配）。 */
    private fun findTitleSeparator(container: java.awt.Container): TitledSeparator? {
        val expected = MpSqlVisualizerBundle.message("panel.condition.section")
        val found = container.components.filterIsInstance<TitledSeparator>()
            .firstOrNull { it.text == expected }
        if (found != null) return found
        for (child in container.components.filterIsInstance<java.awt.Container>()) {
            findTitleSeparator(child)?.let { return it }
        }
        return null
    }

    /** headless 未显示组件 validate() 不布局（peer 为 null）——同步 doLayout 递归布局组件树。 */
    private fun layoutTree(container: java.awt.Container) {
        container.doLayout()
        container.components.filterIsInstance<java.awt.Container>().forEach { layoutTree(it) }
    }
}
