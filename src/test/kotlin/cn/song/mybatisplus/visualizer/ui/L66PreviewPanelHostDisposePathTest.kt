package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

/**
 * LESSONS L66 的**行为**执行者：组件释放不能只挂 `removeNotify` 一条路径。
 *
 * 规则原文：编辑器 / 监听器 / `Disposer.newDisposable()`（无父件＝挂在 ROOT）这类资源的释放，
 * **宿主 dispose（面板/DialogWrapper 关闭、IDE 退出）是另一条独立路径**，两条都要能收口；
 * 且收口动作必须**幂等**（先到者做完、后到者零动作）。
 *
 * 判据（真机形态）：只挂 `removeNotify` 时，IDE 直接退出 → `ObjectTree` 报
 * `Memory leak detected: 'SqlPreviewPanel.autoPopup' … Plugin to blame`，编辑器还会连带报
 * `CaretModelImpl` / `EditorView`。
 *
 * ## 本类与既有用例的分工
 *
 * `SqlPreviewPanelDocLifecycleTest.testDisposeReleasesPreviewEditorAndAutoPopupListener` 钉的是
 * 「`dispose()` 里那两行兜底存在」；本类钉**两条路径各自可独立收口 + 先后到达时幂等**：
 *  - 路径 A（组件移除）：`removeNotify()` → 资源释放；
 *  - 路径 B（宿主销毁）：**不经过 removeNotify**，直接 `Disposer.dispose(panel)` → 资源释放；
 *  - 路径 A→B 顺序到达：第二条路径零动作、不抛、状态保持已释放。
 *
 * ## 等价性与不覆盖面
 *
 * - `Disposer.dispose(panel)` 就是平台「宿主 dispose」的入口（`DialogWrapper.dispose` /
 *   工具窗工厂 / 项目级 disposable 级联都是它），因此路径 B 用真实平台调用而不是反射直调 `dispose()`。
 * - 不覆盖：真实 IDE 退出时 ObjectTree 的泄漏记账（headless 下不会跑 `ObjectTree` 的泄漏检测）、
 *   编辑器 `CaretModelImpl`/`EditorView` 子件的平台侧回收、真实 `DialogWrapper` 关闭时序。
 */
class L66PreviewPanelHostDisposePathTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
    }

    private fun result() = PreviewResult(
        sql = "select id, name from t where id = 1",
        compactSql = "select id,name from t where id=1",
        unresolvedParams = emptyList(),
        paramTable = null,
        wrapperType = WrapperType.LAMBDA_QUERY,
        tableName = "t",
        columns = listOf("id", "name"),
        candidateTables = emptyList(),
    )

    /** 装好预览编辑器 + autopopup 监听的面板（两条路径的前置一致）。 */
    private fun panelWithEditor(): SqlPreviewPanel {
        val panel = SqlPreviewPanel(project)
        panel.showResult(result())
        assertNotNull("前置：应已装配预览编辑器", panel.editorForTest())
        assertNotNull("前置：应已挂 autopopup 的 ROOT 级 disposable", panel.autoPopupDisposable)
        return panel
    }

    /** 路径 A：组件移除（`removeNotify`）单独也能收口。 */
    fun testRemoveNotifyReleasesPreviewEditorAndAutoPopupListener() {
        val panel = panelWithEditor()
        try {
            panel.removeNotify()
            assertNull("removeNotify 路径必须释放预览编辑器", panel.editorForTest())
            assertNull("removeNotify 路径必须一并释放 autopopup disposable", panel.autoPopupDisposable)
        } finally {
            runCatching { Disposer.dispose(panel) }
        }
    }

    /**
     * 路径 B（L66 的核心）：**跳过 removeNotify**，只走宿主销毁。
     *
     * IDE 直接退出 / 窗口已隐藏时 removeNotify 不必然到达；把 `dispose()` 里那两行兜底删掉，本用例必红。
     */
    fun testHostDisposeWithoutRemoveNotifyReleasesBoth() {
        val panel = panelWithEditor()
        // 故意不调 removeNotify：模拟「IDE 退出，组件移除路径没走到」
        Disposer.dispose(panel)

        assertNull("宿主销毁路径必须释放预览编辑器（只挂 removeNotify 时这里残留）", panel.editorForTest())
        assertNull("宿主销毁路径必须释放 autopopup disposable（只挂 removeNotify 时这里残留）", panel.autoPopupDisposable)
    }

    /** 幂等：路径 A 先到、路径 B 后到 ⇒ 第二条零动作、不抛、状态保持已释放。 */
    fun testRemoveNotifyThenHostDisposeIsIdempotent() {
        val panel = panelWithEditor()
        panel.removeNotify()
        assertNull("先到者（removeNotify）应已释放编辑器", panel.editorForTest())
        assertNull("先到者（removeNotify）应已释放 autopopup", panel.autoPopupDisposable)

        // 后到者：宿主销毁。收口动作必须幂等——不得因「已释放」而抛或复活引用。
        Disposer.dispose(panel)
        assertNull("后到者不得复活编辑器引用", panel.editorForTest())
        assertNull("后到者不得复活 autopopup 引用", panel.autoPopupDisposable)
    }

    /** 反向顺序（宿主销毁先到、组件移除后到）同样幂等：面板已 dispose 后 removeNotify 不得抛。 */
    fun testHostDisposeThenRemoveNotifyIsIdempotent() {
        val panel = panelWithEditor()
        Disposer.dispose(panel)
        assertNull(panel.editorForTest())
        assertNull(panel.autoPopupDisposable)

        panel.removeNotify() // 不得抛
        assertNull("反向顺序同样不得复活引用", panel.editorForTest())
        assertNull("反向顺序同样不得复活引用", panel.autoPopupDisposable)
    }
}
