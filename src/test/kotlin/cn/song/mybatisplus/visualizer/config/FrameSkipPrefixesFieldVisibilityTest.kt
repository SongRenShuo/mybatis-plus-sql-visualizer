package cn.song.mybatisplus.visualizer.config

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import javax.swing.JComponent
import javax.swing.JTextArea

/**
 * T-FramePrefixVisibility 守卫：源码捕获帧过滤前缀输入框必须在「SQL 日志」子页面组件树中
 * 在位且可见高度不塌缩（真机实证：GridBag fill=NONE + 外层高度不足时 JBTextArea 被压成
 * 一条细线，标签可见、框不可见——preferredSize 高度保底修复后以本测试锁定）。
 */
class FrameSkipPrefixesFieldVisibilityTest : BasePlatformTestCase() {

    /** 承载「源码位置捕获」分组的真实子页（与用户设置页同一路径）。 */
    private fun newConfigurable(): SectionConfigurable = SqlLogConfigurable()

    private fun findAll(container: java.awt.Container, type: Class<JTextArea>, out: MutableList<JTextArea>) {
        for (c in container.components) {
            when {
                type.isInstance(c) -> out.add(type.cast(c))
                c is java.awt.Container -> findAll(c, type, out)
            }
        }
    }

    fun test测试帧过滤前缀输入框在组件树中且高度不塌缩() {
        val configurable = newConfigurable()
        configurable.createComponent()
        val root = configurable.panelForTest().getRoot()

        val areas = mutableListOf<JTextArea>()
        findAll(root, JTextArea::class.java, areas)
        assertTrue("SQL 日志页组件树中应存在帧过滤前缀多行输入框（JBTextArea）", areas.isNotEmpty())

        // F2-3：按字段身份取框，不取 areas.first()（遍历顺序一变就会静默测到错的控件）
        val field = configurable.panelForTest().frameSkipPrefixesField
        val label = MpSqlVisualizerBundle.message("settings.sourceFrameSkipPrefixes")
        // 高度保底：可见框（F2 起为滚动容器，文本框首选高随内容增长）不得低于 60px 塌缩下限
        val mount = mountOf(field)
        assertNotNull("前缀框须装进滚动容器（F2）", mount)
        assertTrue(
            "可见框首选高度应 ≥60px（防 GridBag 压扁，实为 ${mount!!.preferredSize.height}）",
            mount.preferredSize.height >= 60,
        )
        assertTrue(
            "文本框最小高度应 ≥60px（分栏拖拽下限，实为 ${field.minimumSize.height}）",
            field.minimumSize.height >= 60,
        )
        assertTrue(
            "行标签应为带说明的完整文案（含「一行一个」引导），实为 $label",
            label.contains("一行一个") || label.contains("one per line"),
        )
        // reset 灌入后空态（state 默认空串）→ emptyText 可见语义成立
        assertTrue("根面板应包含该输入框", isInTree(root, field))
    }

    /**
     * T-FramePrefixResize 守卫：两前缀框必须置入垂直 OnePixelSplitter（拖拽中缝重分配两框高度
     * + 比例记忆），且默认加大（首选高 ≥100px）、保留 60px 拖拽下限（minimumSize）。
     */
    fun test测试两前缀框置入垂直分栏且默认加大() {
        val configurable = newConfigurable()
        configurable.createComponent()
        val root = configurable.panelForTest().getRoot()

        val splitters = mutableListOf<com.intellij.ui.OnePixelSplitter>()
        findAllOfType(root, com.intellij.ui.OnePixelSplitter::class.java, splitters)
        assertTrue("SQL 日志页组件树中应存在两前缀框的分栏（OnePixelSplitter）", splitters.isNotEmpty())
        val splitter = splitters.first()
        assertTrue("分栏应为垂直方向（上下两框、中缝横向拖拽）", splitter.orientation)

        val areas = mutableListOf<JTextArea>()
        findAll(root, JTextArea::class.java, areas)
        assertTrue("分栏两侧应各有一个前缀多行输入框，实为 ${areas.size}", areas.size >= 2)
        // F2-3：两框按身份取（skip / biz），不靠遍历顺序
        val panel = configurable.panelForTest()
        for (field in listOf(panel.frameSkipPrefixesField, panel.bizJarPrefixesField)) {
            // F2 起「默认加大」度量在可见框（滚动容器）上：文本框首选高改为随内容增长（钉死即裁内容）
            val mount = mountOf(field)
            assertNotNull("两前缀框都须装进滚动容器（F2）", mount)
            assertTrue(
                "可见框默认首选高度应 ≥100px（T-FramePrefixResize 默认加大，实为 ${mount!!.preferredSize.height}）",
                mount.preferredSize.height >= 100,
            )
            assertTrue(
                "文本框最小高度应 ≥60px（分栏拖拽下限，实为 ${field.minimumSize.height}）",
                field.minimumSize.height >= 60,
            )
        }
    }

    private fun <T : java.awt.Container> findAllOfType(container: java.awt.Container, type: Class<T>, out: MutableList<T>) {
        for (c in container.components) {
            when {
                type.isInstance(c) -> out.add(type.cast(c))
                c is java.awt.Container -> findAllOfType(c, type, out)
            }
        }
    }

    // ---------------- F2（T-FramePrefixDisplay）：标签完整 / 20 行末行可达 / 定位不依赖遍历顺序 ----------------

    /** 真实布局：以默认 Settings 内容宽度（880px，口径同 [StorageRowLayoutTest]）铺一次组件树。 */
    private fun laidOutRoot(hostWidth: Int = 880, hostHeight: Int = 742): Pair<JComponent, PluginSettingsPanel> {
        val configurable = newConfigurable()
        val root = configurable.createComponent()!!
        val scroll = com.intellij.ui.components.JBScrollPane(root)
        scroll.setSize(hostWidth, hostHeight)
        repeat(4) { layoutTree(scroll) }
        return root to configurable.panelForTest()
    }

    private fun layoutTree(component: java.awt.Component) {
        if (component is java.awt.Container) {
            component.doLayout()
            component.components.forEach(::layoutTree)
        }
    }

    /** 按文本定位标签（不依赖组件遍历顺序）。 */
    private fun labelWithText(root: java.awt.Container, text: String): javax.swing.JLabel? {
        val labels = mutableListOf<javax.swing.JLabel>()
        findAllOfType(root, javax.swing.JLabel::class.java, labels)
        return labels.firstOrNull { it.text == text }
    }

    /**
     * F2-1 标签完整（真机截图实证：`源码捕获帧过滤前缀（一行一…` 被省略号截断，用户既看不到
     * 「一行一个」的单位提示，也不知道该填什么）。判据取「布局后实际分配宽度 ≥ 文本渲染宽度」——
     * 不是「标签存在」，也不是字符串里含关键字（截断时字符串仍是完整的，只有屏幕上不是）。
     */
    fun test帧过滤前缀标签完整不被省略号截断() {
        val (root, _) = laidOutRoot()
        val text = MpSqlVisualizerBundle.message("settings.sourceFrameSkipPrefixes")
        val label = labelWithText(root, text)
        assertNotNull("SQL 日志页应存在帧过滤前缀标签（文案：$text）", label)
        val need = label!!.getFontMetrics(label.font).stringWidth(label.text)
        assertTrue(
            "标签布局后宽度须容得下全文（分配 ${label.width}px < 文本 ${need}px ⇒ 会渲染成省略号，用户看不到完整提示）",
            label.width >= need,
        )
        // 余量判据（缺陷本体）：旧实现取「文本自然宽」直接当列宽 ⇒ 零余量，字体/DPI 差一点即截断
        assertTrue(
            "标签列宽须留字体差异余量（分配 ${label.width}px - 文本 ${need}px = ${label.width - need}px，" +
                "要求 ≥${PluginSettingsPanel.FRAME_PREFIX_LABEL_SLACK}px）",
            label.width - need >= PluginSettingsPanel.FRAME_PREFIX_LABEL_SLACK,
        )
        assertFalse("标签文案不得含省略号截断痕迹", label.text.contains("…"))
        assertTrue("标签须含「一行一个」单位提示（用户据此知道每行一个前缀）", label.text.contains("一行一个"))
        // 极端缩放兜底：即使仍被截断，悬停也能读到全文
        assertEquals("标签须挂全文 tooltip（截断时的诚实兜底）", text, label.toolTipText)
    }

    /**
     * F2-2 灌 20 行时末行可达（第二缺陷：前缀框无滚动容器，可见区恒 5 行 / 高度保底 100px，
     * 超出部分用户既看不到也点不到）。判据：框必须包在滚动容器里，且滚到底后末行落在视口内。
     */
    fun test帧过滤前缀灌20行时末行可达() {
        val (_, panel) = laidOutRoot()
        val field = panel.frameSkipPrefixesField
        // 短前缀（不触发 lineWrap 折行），20 行内容高 ≈ 20 × 行高
        field.text = (1..20).joinToString("\n") { "com.corp.p$it." }
        val scroll = mountOf(field)
        assertNotNull(
            "帧过滤前缀框须包在滚动容器（JBScrollPane，且该容器的 view 就是本框）里——" +
                "否则 20 行输入的第 6 行以后不可见、不可达",
            scroll,
        )
        scroll!!.setSize(320, 100)
        repeat(4) { layoutTree(scroll) }
        val bar = scroll.verticalScrollBar
        val lineHeight = field.getFontMetrics(field.font).height
        assertTrue(
            "内容高（20 行 ≈ ${lineHeight * 20}px）超出视口时滚动条须可滚（max=${bar.maximum}, 可见=${bar.visibleAmount}）",
            bar.maximum > bar.visibleAmount,
        )
        bar.value = bar.maximum
        layoutTree(scroll)
        val lastLineTop = lineHeight * 19 - scroll.viewport.viewPosition.y
        assertTrue(
            "滚到底后末行须落在视口内（末行顶 y=$lastLineTop，视口高=${scroll.viewport.extentSize.height}）",
            lastLineTop >= 0 && lastLineTop + lineHeight <= scroll.viewport.extentSize.height,
        )
    }

    /**
     * F2-3 定位不依赖遍历顺序（既有用例取 `areas.first()`——组件树里再加一个多行框（如后续新增
     * 设置项）就会静默测到错的控件，守卫失去它要防的站点）。判据：两框各自可按身份取到且在树中，
     * 且互不相同、占位文案互不相同。
     */
    fun test帧过滤前缀两框按身份定位不依赖遍历顺序() {
        val (root, panel) = laidOutRoot()
        val skip = panel.frameSkipPrefixesField
        val biz = panel.bizJarPrefixesField
        assertTrue("帧过滤前缀框应在组件树中（按字段身份定位）", isInTree(root, skip))
        assertTrue("JAR 业务帧反向名单框应在组件树中（按字段身份定位）", isInTree(root, biz))
        assertNotSame("两框不得是同一实例（否则一处输入会同时改两个语义相反的名单）", skip, biz)
        val skipPlaceholder = MpSqlVisualizerBundle.message("settings.sourceFrameSkipPrefixes.placeholder")
        val bizPlaceholder = MpSqlVisualizerBundle.message("settings.sourceFrameBizJarPrefixes.placeholder")
        assertEquals("按身份取到的框须是「帧过滤前缀」框（占位文案对得上）", skipPlaceholder, skip.emptyText.text)
        assertEquals("按身份取到的框须是「JAR 业务帧反向名单」框（占位文案对得上）", bizPlaceholder, biz.emptyText.text)
        assertFalse("两框占位文案不得相同（否则用户分不清哪个是跳过、哪个是反向名单）", skipPlaceholder == bizPlaceholder)
    }

    /**
     * 取该文本框的**直接滚动宿主**：祖先里 view 恰为本框的 JBScrollPane。
     *
     * 判据必须这样写——先祖里随便一个 JBScrollPane 都不算（整页本身就在设置对话框的滚动视口里，
     * 它滚的是页面而不是框内文本；按「有祖先 scroll」判会得到永远为真的空绿）。
     */
    private fun mountOf(field: JComponent): com.intellij.ui.components.JBScrollPane? {
        var current: java.awt.Component? = field.parent
        while (current != null) {
            val scroll = current as? com.intellij.ui.components.JBScrollPane
            if (scroll != null && scroll.viewport.view === field) return scroll
            current = current.parent
        }
        return null
    }

    private fun isInTree(root: java.awt.Container, target: JComponent): Boolean {
        if (root === target) return true
        for (c in root.components) {
            if (c is java.awt.Container && isInTree(c, target)) return true
        }
        return false
    }

    // ---------------- P1-4 摩擦 #3：帧前缀入口指向说明行 ----------------

    fun test帧前缀指向说明行在本子页在场() {
        // P1-4 摩擦 #3：设置项本体留在「源码位置捕获」组末（与 JAR 业务帧反向名单同域成对，
        // SearchableField 已按域索引，搬动即拆散配对），页首组加零交互指向说明提级入口——
        // 说明行被误删本用例转红。
        val configurable = newConfigurable()
        configurable.createComponent()
        val root = configurable.panelForTest().getRoot()
        val hint = MpSqlVisualizerBundle.message("settings.sourceFrameSkipPrefixes.hint")
        val labels = mutableListOf<com.intellij.ui.components.JBLabel>()
        collectLabels(root, labels)
        assertTrue(
            "SQL 日志子页应存在帧前缀指向说明行（P1-4 提级入口，摘掉即红）：hint=$hint",
            labels.any { it.text.contains(hint.take(12)) },
        )
    }

    private fun collectLabels(
        root: java.awt.Container,
        out: MutableList<com.intellij.ui.components.JBLabel>,
    ) {
        for (c in root.components) {
            when {
                c is com.intellij.ui.components.JBLabel -> out.add(c)
                c is java.awt.Container -> collectLabels(c, out)
            }
        }
    }
}
