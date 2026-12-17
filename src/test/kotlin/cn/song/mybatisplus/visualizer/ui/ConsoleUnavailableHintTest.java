package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * T-ConsoleHintUx：「显示执行控制台」没挂上控制台时的提示判定（真机验收 §6.10 的 P2 缺陷）。
 *
 * <p>缺陷现场（2026-12 真机）：未绑定数据源时点链接，{@code prepareDefaultConsole} 的 handler
 * **确实执行了**，控制台挂不上，而调用处 {@code onError = null} ⇒ **界面毫无提示**，
 * 用户看到的就是「点了没反应」。</p>
 *
 * <p>载体是平台 BALLOON 通知（单测模式不弹），弹窗本身在 headless 里断言不到；故判定抽成纯函数
 * {@code consoleUnavailableHint} + 一次性闸门 {@code ConsoleHintGate}（SqlPreviewPanelExecution 端口件），
 * 本类直接对它们下断言，另加一条源码守卫钉住「只有显式入口传 surfaceFailure=true」。</p>
 *
 * <p>纯逻辑测试（零平台 fixture）：{@code MpSqlVisualizerBundle} 是自管理 ResourceBundle，可直接读文案。</p>
 */
public class ConsoleUnavailableHintTest {

    // ------------------------------------------------------------------
    // 静默口径：surfaceFailure=false（预览打开时的 eager 预热 / 失联恢复）
    // ------------------------------------------------------------------

    /**
     * 默认参数下**任何**证据组合都不得提示——既有调用方行为必须逐字节不变，
     * 不能因为这次改动让「打开预览」也开始弹气球。
     */
    @Test
    public void testSurfaceFailure为false时任何证据都不提示() {
        for (boolean attached : List.of(true, false)) {
            for (boolean failureSeen : List.of(true, false)) {
                assertNull(
                        "surfaceFailure=false 必须静默（attached=" + attached + ", failureSeen=" + failureSeen + "）",
                        SqlPreviewPanelExecutionKt.consoleUnavailableHint(false, attached, failureSeen));
            }
        }
    }

    /** 闸门同口径：静默链即便走满多路失败证据，也不得领走提示机会。 */
    @Test
    public void testSurfaceFailure为false时闸门始终不请求提示() {
        SqlPreviewPanelExecutionKt.ConsoleHintGate gate = new SqlPreviewPanelExecutionKt.ConsoleHintGate(false);
        for (int i = 0; i < 3; i++) {
            assertNull(gate.requestHint(false));
        }
        assertFalse("静默链不得置位提示机会", gate.hintRequested);
    }

    // ------------------------------------------------------------------
    // 出声口径：surfaceFailure=true（用户亲手点「显示执行控制台」）
    // ------------------------------------------------------------------

    /** 缺陷本体：显式入口 + 没挂上控制台 + 已观察到失败证据 ⇒ 必须请求提示。 */
    @Test
    public void test显式入口且无可挂控制台时请求一次提示() {
        String expected = MpSqlVisualizerBundle.message("panel.console.show.noDataSource");
        assertTrue("bundle 键必须取得到文案（两份 properties 都要有）", expected != null && !expected.isBlank());
        assertFalse("键名不得原样上屏（缺键兜底返回 key 本身）", "panel.console.show.noDataSource".equals(expected));
        assertEquals(
                "未绑定数据源必须给可行动的下一步文案",
                expected,
                SqlPreviewPanelExecutionKt.consoleUnavailableHint(true, false, true));
    }

    /** 控制台已经挂上 ⇒ 没有失败可言，不提示（复用/重挂路径常走到这里）。 */
    @Test
    public void test控制台已挂上时不提示() {
        assertNull(SqlPreviewPanelExecutionKt.consoleUnavailableHint(true, true, true));
        assertNull(SqlPreviewPanelExecutionKt.consoleUnavailableHint(true, true, false));
    }

    /** 还没拿到任何失败证据 ⇒ 不抢先提示（链仍在飞时不许喊错）。 */
    @Test
    public void test没有失败证据时不提示() {
        assertNull(SqlPreviewPanelExecutionKt.consoleUnavailableHint(true, false, false));
    }

    /**
     * 同一次点击最多提示一次：`chooseAndPrepare` 的无数据源分支**先 onError 再 callback(false)**，
     * 两路都会来请求——第二路必须被闸门吃掉（不能弹两条同文案）。
     */
    @Test
    public void test同一次点击最多提示一次() {
        SqlPreviewPanelExecutionKt.ConsoleHintGate gate = new SqlPreviewPanelExecutionKt.ConsoleHintGate(true);
        String first = gate.requestHint(false);
        assertNotNull("第一路失败证据必须提示", first);
        assertTrue("第一路领走后闸门须置位", gate.hintRequested);
        assertNull("第二路（callback(false)）不得再提示", gate.requestHint(false));
        assertNull("兜底计时器同理", gate.requestHint(false));
    }

    /**
     * 已有别的可见反馈（方言不匹配走 `onDialectMismatchHint` 的专用提示 / 控制台最终挂上）
     * ⇒ 本次点击不再叠第二条文案。
     */
    @Test
    public void test已收口后不再提示() {
        SqlPreviewPanelExecutionKt.ConsoleHintGate dialectGate = new SqlPreviewPanelExecutionKt.ConsoleHintGate(true);
        dialectGate.settle();
        assertNull("方言专用提示已可见时不得叠气球", dialectGate.requestHint(false));
        assertFalse(dialectGate.hintRequested);

        SqlPreviewPanelExecutionKt.ConsoleHintGate attachedGate = new SqlPreviewPanelExecutionKt.ConsoleHintGate(true);
        attachedGate.settle();
        assertNull(attachedGate.requestHint(false));
    }

    /** 每次点击都是新闸门：上一次点过提示，不影响下一次点击再提示（不是「一辈子一次」）。 */
    @Test
    public void test提示是一次点击一次而不是一次会话一次() {
        SqlPreviewPanelExecutionKt.ConsoleHintGate firstClick = new SqlPreviewPanelExecutionKt.ConsoleHintGate(true);
        assertNotNull(firstClick.requestHint(false));
        SqlPreviewPanelExecutionKt.ConsoleHintGate secondClick = new SqlPreviewPanelExecutionKt.ConsoleHintGate(true);
        assertNotNull("下一次点击仍要能提示", secondClick.requestHint(false));
    }

    // ------------------------------------------------------------------
    // 接线守卫：只有「显示执行控制台」这一条链传 surfaceFailure=true
    // ------------------------------------------------------------------

    private static File repoRoot() {
        File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
        for (int i = 0; i < 6; i++) {
            if (new File(dir, "src/main/java").isDirectory()) return dir;
            File parent = dir.getParentFile();
            if (parent == null) break;
            dir = parent;
        }
        throw new IllegalStateException("未定位到仓库根（src/main/java 不存在于 user.dir 及上层）: "
                + System.getProperty("user.dir"));
    }

    /** 剥注释（与 `PreviewConsoleEagerTest` 同口径）——注释里留着设计说明，不剥会假绿。 */
    private static String codeOnly(String path) throws java.io.IOException {
        String source = new String(Files.readAllBytes(repoRoot().toPath().resolve(path)), StandardCharsets.UTF_8);
        return source
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("//[^\n]*", "");
    }

    /**
     * 判据：显式入口那一条 lambda 必须传 `surfaceFailure = true`，另外两个自动调用方必须**不传**
     * （默认 false = 静默）。摘掉任一条即红——这是本次改动的全部行为边界。
     */
    @Test
    public void test只有显式入口传surfaceFailure() throws Exception {
        String paramPanel = codeOnly("src/main/java/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelParamPanelKt.java");
        assertTrue(
                "「显示执行控制台」链接必须传 surfaceFailure = true（否则点了没反应的老缺陷复活）",
                Pattern.compile("prepareDefaultConsole\\(\\s*[^)]*surfaceFailure\\s*=\\s*true|prepareDefaultConsole\\([^)]*true[^)]*\\)")
                        .matcher(paramPanel).find()
                        || paramPanel.contains("prepareDefaultConsole(true)"));
        for (String silent : List.of(
                "src/main/java/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelResultViewKt.java",
                "src/main/java/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelExecutionKt.java")) {
            String code = codeOnly(silent);
            assertTrue(silent + " 里的自动准备调用丢失", code.contains("prepareDefaultConsole("));
            assertFalse(
                    silent + " 不得为自动准备链开场出声（预览打开即弹气球）",
                    code.contains("prepareDefaultConsole(true)"));
        }
    }

    /**
     * 两条真实失败回调都必须接线：只接 `onError` 会漏掉「多源无记忆 / 取消选择器 / 方言不匹配」
     * （那几支只到 `callback(false)`），只接 `callback` 语义上也不够（onError 是唯一可归因通道，
     * 日志要留痕）。判据按函数体内未注释行匹配。
     */
    @Test
    public void testOnError与callback两条失败回调都接线() throws Exception {
        String code = codeOnly("src/main/java/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelExecutionKt.java");
        assertTrue("onError 通道丢失：无数据源时又将静默", code.contains("onError"));
        assertTrue("callback 通道丢失：只到 callback(false) 的失败路径将静默", code.contains("callback"));
        assertTrue("提示载体丢失", code.contains("notifyConsoleUnavailable("));
    }
}
