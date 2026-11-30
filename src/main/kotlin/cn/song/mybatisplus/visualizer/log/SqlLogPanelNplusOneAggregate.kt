package cn.song.mybatisplus.visualizer.log

import com.intellij.ui.components.JBLabel
import javax.swing.JLabel

// T-GiantFileBudgetDevRed D262（2026-11-27）：SqlLogPanel 的 N+1 聚合过滤态内聚成员（D235），
// 以同包扩展函数形式搬出（形态同 SqlLogPanelFocusTabs.kt / D202 四个拆件）——方法体逐字符
// 搬运，被触及的私有成员（nplusOneActiveKey / nplusOneSummary* / nplusOneBackLink）按需放宽为 internal。
    /** D235 测试断言：聚合摘要标签（红）与详情（灰）的显隐与文案。 */
    internal val SqlLogPanel.nplusOneSummaryBadgeForTest: JLabel get() = nplusOneSummaryBadge
    internal val SqlLogPanel.nplusOneSummaryLabelForTest: JLabel get() = nplusOneSummaryLabel

    /** D235 测试驱动：等价点击「返回全部」链接（JBLabel 无 doClick，直连同一退出动作）。 */
    internal fun SqlLogPanel.clickNplusOneBackForTest() = exitNplusOneAggregate()

    /** D235 测试断言：「返回全部」链接显隐。 */
    internal val SqlLogPanel.nplusOneBackLinkForTest: JBLabel get() = nplusOneBackLink

    /**
     * T-Nplus1Aggregate D235（master 对齐轮并入）：聚合摘要行随刷新拍更新。
     *
     * 过滤态判定＝[nplusOneActiveKey] 命中的同结构页签（**进入时记录的键**，不是「当前嫌疑集」）。
     * 2026-11-19 修正：原判据是「页签键 ∈ 当前嫌疑集」，而嫌疑集按 60 秒滑动窗算——用户点徽标
     * 进入聚合后几十秒，窗口一过键就移出嫌疑集，**摘要行当场自己消失**（真机截图复现：只剩
     * 「聚焦：同结构 5 条」而 N+1 摘要不见了）。聚合态是用户主动进入的状态，不该被判定窗中途撤掉。
     *
     * 摘要条数取**完整快照**该键条目数（不随过滤/搜索波动——「组内条目数==完整列表该键条目数」）。
     * 回退开关关 / 无活跃聚合键 / 页签已被关掉 → 隐藏。每拍接线在 [SqlLogPanelRefresh.refreshCountMaps]
     * （dev 拆分文件），本函数留在面板主体（读写面板成员字段）。
     */
    internal fun SqlLogPanel.updateNplusOneAggregateSummary(snapshot: List<LogSqlEntry>) {
        val activeKey = nplusOneActiveKey
        val tab = if (NplusOneAggregate.enabledProvider() && activeKey != null) {
            focusTabs.filterIsInstance<FocusTab.Template>().firstOrNull { it.structureKey == activeKey }
        } else {
            null
        }
        // 页签已被关掉（用户点 chip 的 ×）：同步清掉活跃键，避免残留态让下一轮摘要误显
        if (tab == null && activeKey != null) nplusOneActiveKey = null
        val summary = tab?.let { buildNplusOneAggregateSummary(snapshot, it.structureKey) }
        val shouldShow = summary != null
        val visibilityChanged = nplusOneSummaryBar.isVisible != shouldShow
        // 三段分色（2026-11-19 样式重排）：红只给短标签，详情走次要灰，退出口链接化
        nplusOneSummaryBadge.text = if (shouldShow) formatNplusOneAggregateSummaryLabel() else ""
        nplusOneSummaryLabel.text = summary?.let { formatNplusOneAggregateSummary(it) } ?: ""
        nplusOneSummaryBadge.isVisible = shouldShow
        nplusOneSummaryLabel.isVisible = shouldShow
        nplusOneBackLink.isVisible = shouldShow
        nplusOneSummaryBar.isVisible = shouldShow
        // 显隐翻转才 revalidate（每拍重排会放大流式灌入期的布局成本；文本更新不需要重排）
        if (visibilityChanged) nplusOneSummaryBar.parent?.revalidate()
    }

    /**
     * T-Nplus1Aggregate D235（master 对齐轮并入）：点击红色 N+1 嫌疑徽章 → 进入聚合过滤态。过滤形态复用既有
     * [FocusTab.Template]（O-90「只看同结构」——与右键入口同一过滤器，AND 叠加 / 页签 ✕
     * 关闭恢复全部 / 与类型搜索过滤并存全部免费获得，计划册 §二.3「跟既有形态走」）。
     * 回退开关关＝点击无效（徽章纯行级）。命中并进入返回 true（调用方让过单击预览）；
     * 未命中返回 false。
     *
     * 反向验证锚点：摘掉 [tryEnterNplusOneAggregate] 内的 addFocusTab 接线（或 buildListPane
     * mouseClicked 的调用行），SqlLogPanelNplusOneAggregateTest 点击用例必红。
     */
    internal fun SqlLogPanel.tryEnterNplusOneAggregate(e: java.awt.event.MouseEvent): Boolean {
        if (!NplusOneAggregate.enabledProvider()) return false
        val suspects = entryCellRenderer.nplusOneSuspects ?: return false
        if (suspects.isEmpty()) return false
        val entry = nplusOneBadgeEntryAt(list, entryCellRenderer, e.point, suspects) ?: return false
        val n = templateCounts[entry.structureKey] ?: return false
        nplusOneActiveKey = entry.structureKey
        addFocusTab(FocusTab.Template(entry.structureKey, n))
        return true
    }

    /**
     * T-Nplus1Aggregate D235（master 对齐轮并入）：退出聚合过滤态（「返回全部」按钮 / Esc 同效）——关闭全部同结构
     * 聚焦页签，列表恢复原状（方法/请求页签不受影响）。无过滤态时 no-op（Esc 不吃既有通道）。
     */
    internal fun SqlLogPanel.exitNplusOneAggregate() {
        nplusOneActiveKey = null
        val hadTemplateTabs = focusTabs.removeAll { it is FocusTab.Template }
        if (hadTemplateTabs) {
            rebuildFocusTabBar()
            refreshList()
        }
    }
