package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import javax.swing.JLabel

/**
 * FR-0067 T-PreviewTabReattachRestore 的行为执行者：**页签切回**（组件重新进入显示层级）后，
 * 已解析过的预览结果必须仍在——`removeNotify` → `releaseEditor` 释放掉的编辑器要被重建回来。
 *
 * 真机现象（官网反馈 FR-0067，插件 v2026.12.28 + IDEA 2026.3）：SQL Visualizer 工具窗口的
 * 「SQL 预览」工作台页签解析出结果后切到其它页签再切回，结果区变成一整块主题面板底色
 * （报告者本机 `UIUtil.getPanelBackground()` 解析成 #80FF80 亮绿），原预览 SQL 消失，必须再点
 * 一次「解析预览」。
 *
 * ## 覆盖的行为
 *
 *  - 路径 A（核心）：`showResult` → `removeNotify`（模拟切走，编辑器被释放）→ `addNotify`
 *    （模拟切回）⇒ 编辑器回来、文档文本与切走前逐字一致、`editorHolder` 非空置（不再是整块底色）；
 *  - 路径 B（幂等）：编辑器在位时再来 `addNotify` ⇒ 同一个编辑器实例，不重建、不抢编辑现场；
 *  - 路径 C（无预览结果）：从未解析过的面板切回 ⇒ 不无中生有造编辑器；
 *  - 路径 D（控制台槽位）：`embeddedConsole` 在位（含执行结果视图）⇒ 不重建，不得把控制台顶掉。
 *
 * ## 不覆盖面
 *
 * - 真实 `JBTabs` 页签切换的组件层级时序（headless 下直接调 `removeNotify`/`addNotify` 等价替代，
 *   两者正是平台在组件出/入显示层级时调的那一对钩子）；
 * - 真机主题把 `Panel.background` 解析成亮绿这件事本身（LAF 侧取值，代码层不可坐实）；
 * - 用户手改预览编辑器文本后切页签的还原（重建按当前模型态重渲染，手改文本不保留——见验收文档
 *   的遗留项）。
 */
class SqlPreviewPanelTabReattachRestoreTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    private fun result() = PreviewResult(
        "select id, name from t where id = 1",
        "select id,name from t where id=1",
        emptyList(),
        null,
        WrapperType.LAMBDA_QUERY,
        "t",
        null,
        listOf("id", "name"),
        emptyMap(),
        null,
        null,
        emptyList(),
        emptyList(),
        null,
        null,
        emptyMap(),
        null,
        null,
        null,
        null,
    )

    /**
     * 模拟「页签切回」：驱动真实的 `addNotify` 钩子。
     *
     * headless 下 `super.addNotify()` 会走到子件 `OnePixelDivider.addNotify` → `IdeGlassPaneUtil.find`，
     * 组件不在可见窗口层级里即抛 `IllegalArgumentException`（真机不存在：组件确实挂在可见窗口上）。
     * 面板侧的重建放在 `finally`，所以这条平台异常不影响判据——这里吞掉它、只断言重建结果。
     */
    private fun reattach(panel: SqlPreviewPanel) {
        runCatching { panel.addNotify() }
    }

    /** 路径 A（核心）：切走 → 切回后预览结果仍在（编辑器回来 + 文本逐字一致 + 结果区不空置）。 */
    fun testTabSwitchBackRestoresPreviewEditor() {
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, result())
            val before = panel.editorForTest()
            assertNotNull("前置：解析后应有预览编辑器", before)
            val beforeText = before!!.document.text
            assertTrue("前置：文档应有渲染内容", beforeText.isNotBlank())

            // 切走：平台把组件移出显示层级 → removeNotify → releaseEditor
            panel.removeNotify()
            assertNull("切走后编辑器应被释放（缺陷前置态）", panel.editorForTest())

            // 切回：组件重新进入显示层级 → addNotify
            reattach(panel)

            val after = panel.editorForTest()
            assertNotNull("切回 SQL 预览页签后必须重建预览编辑器（原实现这里空白 → 露主题底色绿块）", after)
            assertEquals("切回后文档文本应与切走前逐字一致", beforeText, after!!.document.text)
            assertTrue(
                "结果区不得空置（空置 + editorHolder 不透明底色 = 整块主题底色）",
                panel.editorHolderForTest().componentCount > 0,
            )
        } finally {
            runCatching { Disposer.dispose(panel) }
        }
    }

    /** 路径 B（幂等）：编辑器已在位时 `addNotify` 零动作——不换编辑器、不抢用户编辑现场。 */
    fun testReattachWithEditorPresentIsNoOp() {
        val panel = SqlPreviewPanel(project)
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, result())
            val before = panel.editorForTest()
            assertNotNull("前置：解析后应有预览编辑器", before)

            reattach(panel)

            assertSame("已有编辑器时 addNotify 不得重建（幂等）", before, panel.editorForTest())
        } finally {
            runCatching { Disposer.dispose(panel) }
        }
    }

    /** 路径 C（负向守卫）：从未解析过的面板切回，不得无中生有造编辑器。 */
    fun testReattachWithoutPreviewResultDoesNotBuildEditor() {
        val panel = SqlPreviewPanel(project)
        try {
            assertNull("前置：新建面板无预览结果", panel.current)
            panel.removeNotify()
            reattach(panel)
            assertNull("无最近预览结果时 addNotify 不得造编辑器", panel.editorForTest())
            assertNull("无最近预览结果时不得产生渲染文本", panel.lastRenderedSqlForTest())
        } finally {
            runCatching { Disposer.dispose(panel) }
        }
    }

    /** 路径 D（负向守卫）：内嵌控制台在位（含执行结果视图）时不得被预览编辑器顶掉槽位。 */
    fun testReattachDoesNotStealEmbeddedConsoleSlot() {
        val panel = SqlPreviewPanel(project)
        val fakeConsole = JLabel("console")
        try {
            SqlPreviewPanelResultViewKt.showResult(panel, result())
            panel.removeNotify()
            assertNull("前置：切走后编辑器已释放", panel.editorForTest())

            // 模拟「控制台已嵌入」（执行结果视图同在 consoleHost 槽位里）
            panel.embeddedConsole = fakeConsole
            reattach(panel)

            assertNull("控制台在位时 addNotify 不得重建预览编辑器（否则顶掉控制台槽位）", panel.editorForTest())
        } finally {
            panel.embeddedConsole = null
            runCatching { Disposer.dispose(panel) }
        }
    }
}
