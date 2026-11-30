package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.icons.AllIcons
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

// T-GiantFileBudgetDevRed D262（2026-11-27）：SqlLogPanel 的「动态聚焦过滤页签」内聚成员，
// 以同包扩展函数形式搬出（形态照 D202 先例 SqlLogPanelRefresh/Diagnostics/TypeFilter/Actions）——
// 方法体逐字符搬运，被触及的私有成员（focusTabBar）已按需放宽为 internal。
    /** 当前开启的聚焦页签（测试断言）。 */
    internal fun SqlLogPanel.focusTabsForTest(): List<FocusTab> = focusTabs.toList()

    /** 聚焦页签栏子组件数（测试断言：页签数 = chips + 前缀标签 + 计数标签）。 */
    internal val SqlLogPanel.focusTabBarComponentCountForTest: Int get() = focusTabBar.componentCount

    /** 聚焦隐藏计数提示（测试断言显隐与文案）。 */
    internal val SqlLogPanel.focusHiddenLabelForTest: JLabel get() = focusHiddenLabel

    /** 测试驱动：等价右键「聚焦调用方方法/按请求聚焦」添加页签。 */
    internal fun SqlLogPanel.addFocusTabForTest(tab: FocusTab) = addFocusTab(tab)

    /** 测试驱动：等价页签 ✕ 关闭。 */
    internal fun SqlLogPanel.removeFocusTabForTest(tab: FocusTab) = removeFocusTab(tab)

    internal fun SqlLogPanel.addFocusTab(tab: FocusTab) {
        val next = when (tab) {
            is FocusTab.Request -> addRequestTab(focusTabs, tab.requestTag)
            is FocusTab.Method -> if (focusTabs.contains(tab)) focusTabs.toList() else focusTabs + tab
            is FocusTab.Template -> addTemplateTab(focusTabs, tab.structureKey, tab.count)
        }
        focusTabs.clear()
        focusTabs.addAll(next)
        rebuildFocusTabBar()
        refreshList()
    }

    internal fun SqlLogPanel.removeFocusTab(tab: FocusTab) {
        if (focusTabs.remove(tab)) {
            rebuildFocusTabBar()
            refreshList()
        }
    }

    /** 重建页签栏 chips（页签数 = 前缀标签 + N×chip + D235 摘要行/返回全部 + 计数标签）。 */
    internal fun SqlLogPanel.rebuildFocusTabBar() {
        focusTabBar.removeAll()
        focusTabBar.add(JLabel(MpSqlVisualizerBundle.message("log.focus.label")))
        focusTabs.forEach { focusTabBar.add(buildFocusChip(it)) }
        focusTabBar.add(focusHiddenLabel)
        focusTabBar.isVisible = focusTabs.isNotEmpty()
        focusTabBar.parent?.revalidate()
        focusTabBar.parent?.repaint()
    }

    /** 单个聚焦页签 chip：名称 + ✕ 关闭（关闭即摘除过滤器并刷新）。 */
    private fun SqlLogPanel.buildFocusChip(tab: FocusTab): JComponent {
        // 对齐纪律（2026-11-19 用户反馈「× 与页签文字错位、偏低」）：原实现是两个组件塞进
        // FlowLayout——JButton 自带边框与内边距，preferredSize 高度大于文字，行内顶部对齐后
        // 视觉中心明显下沉。改用 BoxLayout(X_AXIS) + 两件 alignmentY 统一 CENTER，关闭键改
        // JBLabel（图标 + 手型），无按钮边框干扰。
        val chip = JPanel().apply {
            layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.X_AXIS)
            isOpaque = false
        }
        chip.add(
            JBLabel(tab.label).apply {
                toolTipText = tab.label
                alignmentY = java.awt.Component.CENTER_ALIGNMENT
            },
        )
        chip.add(
            JBLabel(AllIcons.Actions.Close).apply {
                toolTipText = MpSqlVisualizerBundle.message("log.focus.close")
                cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
                alignmentY = java.awt.Component.CENTER_ALIGNMENT
                border = JBUI.Borders.empty(0, 4, 0, 2)
                addMouseListener(object : java.awt.event.MouseAdapter() {
                    override fun mouseClicked(e: java.awt.event.MouseEvent) {
                        removeFocusTab(tab)
                    }
                })
            },
        )
        return chip
    }

    /** 右键入口的聚焦页签解析（sourceFile+sourceLine → 方法行号区间页签）；解析失败返回 null。 */
    internal fun SqlLogPanel.resolveCallerMethodFocus(entry: LogSqlEntry): FocusTab.Method? {
        val range = CallerMethodRangeResolver.resolve(project, entry.sourceFile, entry.sourceLine) ?: return null
        return FocusTab.Method(range.sourceFile, range.startLine, range.endLine, range.className, range.methodName)
    }
