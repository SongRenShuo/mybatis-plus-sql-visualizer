package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.List;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * LESSONS L66 的**行为**执行者：组件释放不能只挂 {@code removeNotify} 一条路径。
 *
 * <p>规则原文：编辑器 / 监听器 / {@code Disposer.newDisposable()}（无父件＝挂在 ROOT）这类资源的释放，
 * **宿主 dispose（面板/DialogWrapper 关闭、IDE 退出）是另一条独立路径**，两条都要能收口；
 * 且收口动作必须**幂等**（先到者做完、后到者零动作）。</p>
 *
 * <p>判据（真机形态）：只挂 {@code removeNotify} 时，IDE 直接退出 → {@code ObjectTree} 报
 * {@code Memory leak detected: 'SqlPreviewPanel.autoPopup' … Plugin to blame}，编辑器还会连带报
 * {@code CaretModelImpl} / {@code EditorView}。</p>
 *
 * <p>分工：{@code SqlPreviewPanelDocLifecycleTest.testDisposeReleasesPreviewEditorAndAutoPopupListener}
 * 钉「{@code dispose()} 里那两行兜底存在」；本类钉**两条路径各自可独立收口 + 先后到达时幂等**：
 * 路径 A（组件移除）：{@code removeNotify()} → 资源释放；路径 B（宿主销毁）：**不经过 removeNotify**，
 * 直接 {@code Disposer.dispose(panel)} → 资源释放；路径 A→B 顺序到达：第二条路径零动作、不抛、状态保持已释放。</p>
 *
 * <p>等价性与不覆盖面：{@code Disposer.dispose(panel)} 就是平台「宿主 dispose」的入口
 * （{@code DialogWrapper.dispose} / 工具窗工厂 / 项目级 disposable 级联都是它），因此路径 B 用真实平台调用
 * 而不是反射直调 {@code dispose()}。不覆盖：真实 IDE 退出时 ObjectTree 的泄漏记账（headless 下不会跑
 * ObjectTree 的泄漏检测）、编辑器 {@code CaretModelImpl}/{@code EditorView} 子件的平台侧回收、
 * 真实 {@code DialogWrapper} 关闭时序。</p>
 */
public class L66PreviewPanelHostDisposePathTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
    }

    private PreviewResult result() {
        return new PreviewResult(
                "select id, name from t where id = 1",
                "select id,name from t where id=1",
                List.of(),
                null,
                WrapperType.LAMBDA_QUERY,
                "t",
                null,
                List.of("id", "name"),
                java.util.Map.of(),
                null,
                null,
                List.of(),
                List.of(),
                null,
                null,
                java.util.Map.of(),
                null,
                null,
                null,
                null);
    }

    /** 装好预览编辑器 + autopopup 监听的面板（两条路径的前置一致）。 */
    private SqlPreviewPanel panelWithEditor() {
        SqlPreviewPanel panel = new SqlPreviewPanel(getProject());
        SqlPreviewPanelResultViewKt.showResult(panel, result());
        assertNotNull("前置：应已装配预览编辑器", panel.editorForTest());
        assertNotNull("前置：应已挂 autopopup 的 ROOT 级 disposable", panel.autoPopupDisposable);
        return panel;
    }

    /** 路径 A：组件移除（`removeNotify`）单独也能收口。 */
    public void testRemoveNotifyReleasesPreviewEditorAndAutoPopupListener() {
        SqlPreviewPanel panel = panelWithEditor();
        try {
            panel.removeNotify();
            assertNull("removeNotify 路径必须释放预览编辑器", panel.editorForTest());
            assertNull("removeNotify 路径必须一并释放 autopopup disposable", panel.autoPopupDisposable);
        } finally {
            try {
                Disposer.dispose(panel);
            } catch (RuntimeException ignored) {
                // 幂等收口：已释放不得抛出阻塞用例
            }
        }
    }

    /**
     * 路径 B（L66 的核心）：**跳过 removeNotify**，只走宿主销毁。
     *
     * <p>IDE 直接退出 / 窗口已隐藏时 removeNotify 不必然到达；把 {@code dispose()} 里那两行兜底删掉，本用例必红。</p>
     */
    public void testHostDisposeWithoutRemoveNotifyReleasesBoth() {
        SqlPreviewPanel panel = panelWithEditor();
        // 故意不调 removeNotify：模拟「IDE 退出，组件移除路径没走到」
        Disposer.dispose(panel);

        assertNull("宿主销毁路径必须释放预览编辑器（只挂 removeNotify 时这里残留）", panel.editorForTest());
        assertNull("宿主销毁路径必须释放 autopopup disposable（只挂 removeNotify 时这里残留）", panel.autoPopupDisposable);
    }

    /** 幂等：路径 A 先到、路径 B 后到 ⇒ 第二条零动作、不抛、状态保持已释放。 */
    public void testRemoveNotifyThenHostDisposeIsIdempotent() {
        SqlPreviewPanel panel = panelWithEditor();
        panel.removeNotify();
        assertNull("先到者（removeNotify）应已释放编辑器", panel.editorForTest());
        assertNull("先到者（removeNotify）应已释放 autopopup", panel.autoPopupDisposable);

        // 后到者：宿主销毁。收口动作必须幂等——不得因「已释放」而抛或复活引用。
        Disposer.dispose(panel);
        assertNull("后到者不得复活编辑器引用", panel.editorForTest());
        assertNull("后到者不得复活 autopopup 引用", panel.autoPopupDisposable);
    }

    /** 反向顺序（宿主销毁先到、组件移除后到）同样幂等：面板已 dispose 后 removeNotify 不得抛。 */
    public void testHostDisposeThenRemoveNotifyIsIdempotent() {
        SqlPreviewPanel panel = panelWithEditor();
        Disposer.dispose(panel);
        assertNull(panel.editorForTest());
        assertNull(panel.autoPopupDisposable);

        panel.removeNotify(); // 不得抛
        assertNull("反向顺序同样不得复活引用", panel.editorForTest());
        assertNull("反向顺序同样不得复活引用", panel.autoPopupDisposable);
    }
}
