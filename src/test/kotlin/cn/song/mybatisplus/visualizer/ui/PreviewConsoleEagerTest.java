package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.Assert;
import org.junit.Test;

/**
 * T-PreviewExecWriteDefer：{@link PreviewConsoleEager} 的口径开关。
 *
 * <p>背景（用户 2026-11-14 00:10 A/B）：预览打开「准备控制台」会写 {@code mpsql-exec.sql}，该文件带方言映射 ⇒
 * 平台重算语言替换 + 推文件属性 ⇒ 工程进 dumb（第 1 次写→dumb；第 2 次不写→无 dumb）。惰性口径把
 * 这一步挪到「首次执行」，执行链自己会准备 + 同步 exec 文件。</p>
 *
 * <p>k2j 适配：接线守卫扫描面为 Java 端口 {@code SqlPreviewPanelParamPanelKt.java}；
 * {@code deferredCount} 伴生属性改 {@link PreviewConsoleEager#DEFERRED_COUNT}；
 * {@code Mode.values()} 改 {@code Mode.values()}（Java 枚举同形态）。</p>
 */
public class PreviewConsoleEagerTest extends com.intellij.testFramework.fixtures.BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PreviewConsoleEager.resetForTest();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            PreviewConsoleEager.resetForTest();
        } finally {
            super.tearDown();
        }
    }

    public void test单测口径默认走旧行为() {
        // 单测里默认 eager：既有用例按「打开即准备控制台」写，不能因此大面积改测试
        Assert.assertTrue("单测默认 eager（旧行为）", PreviewConsoleEager.enabled());
    }

    public void test显式置惰性时不准备控制台() {
        PreviewConsoleEager.enabledForTest = false;
        Assert.assertFalse(PreviewConsoleEager.enabled());
        PreviewConsoleEager.recordDeferred();
        Assert.assertEquals("延后计数用于守卫", 1, PreviewConsoleEager.DEFERRED_COUNT.get());
    }

    public void test显式置旧行为() {
        PreviewConsoleEager.enabledForTest = true;
        Assert.assertTrue(PreviewConsoleEager.enabled());
    }

    /**
     * 接线守卫：bind-state 行必须提供「显示执行控制台」链接，且**惰性口径下才显示**。
     *
     * <p>为什么在这里守：惰性口径下控制台不在打开时创建，而换数据源只能走控制台自带的 Data Sources 菜单
     * （仓内 W12 定案：不自建换源 UI）——没有这个链接，用户就没有「先看控制台/先换源」的入口。</p>
     */
    public void test显示控制台入口仍在且受惰性口径控制() {
        List<File> candidates = List.of(
                new File("src/main/java/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelParamPanelKt.java"),
                new File("../src/main/java/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelParamPanelKt.java"));
        File found = candidates.stream().filter(File::isFile).findFirst().orElse(null);
        Assert.assertNotNull("找不到 SqlPreviewPanelParamPanelKt.java（SqlPreviewPanelParamPanel.kt 的 Java 端口）", found);
        String source;
        try {
            source = new String(java.nio.file.Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        String codeOnly = source
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("//[^\n]*", "");
        Assert.assertTrue("bind-state 行必须有「显示执行控制台」链接", codeOnly.contains("panel.console.show"));
        // T-ConsoleHintUx：显式入口现在带实参（surfaceFailure = true，没挂上控制台要出声），
        // 判据从「字面量带空参」放成「调用同名函数」——守卫意图（点击必须触发准备链）不变。
        Assert.assertTrue(
                "链接点击必须触发 prepareDefaultConsole",
                Pattern.compile("prepareDefaultConsole\\s*\\(").matcher(codeOnly).find());
        Assert.assertTrue(
                "链接可见性必须受三档口径控制（否则 eager/SILENT 下会多出一个没用的入口）",
                codeOnly.contains("PreviewConsoleEager.showShowConsoleEntry()"));
    }

    public void test三档口径的判定矩阵() {
        // LAZY（默认）：不 eager，且给「显示执行控制台」入口
        PreviewConsoleEager.modeForTest = PreviewConsoleEager.Mode.LAZY;
        PreviewConsoleEager.enabledForTest = false;
        Assert.assertFalse("LAZY 不得 eager", PreviewConsoleEager.enabled());
        Assert.assertTrue("LAZY 必须给入口", PreviewConsoleEager.showShowConsoleEntry());

        // LAZY_SILENT：不 eager，也不给入口
        PreviewConsoleEager.modeForTest = PreviewConsoleEager.Mode.LAZY_SILENT;
        Assert.assertFalse(PreviewConsoleEager.enabled());
        Assert.assertFalse("LAZY_SILENT 不得给入口", PreviewConsoleEager.showShowConsoleEntry());

        // EAGER：回到旧行为（打开即准备），入口无意义
        PreviewConsoleEager.modeForTest = PreviewConsoleEager.Mode.EAGER;
        PreviewConsoleEager.enabledForTest = null;
        Assert.assertTrue("EAGER 必须 eager", PreviewConsoleEager.enabled());
        Assert.assertFalse("EAGER 下不显示入口", PreviewConsoleEager.showShowConsoleEntry());
    }

    public void test设置页默认档是惰性带入口() {
        PluginSettings.State state = new PluginSettings.State();
        Assert.assertEquals("新装/未设置时应为 LAZY（惰性 + 入口）", "LAZY", state.getConsolePrepMode());
    }

    public void test三档枚举名与存档值一致() {
        // 设置页选项由枚举名派生（见 consolePrepOptions），落盘值也存枚举名——
        // 改名即等于改存档格式，必须有守卫提醒。
        Assert.assertEquals(
                List.of("LAZY", "LAZY_SILENT", "EAGER"),
                java.util.Arrays.stream(PreviewConsoleEager.Mode.values()).map(Enum::name).toList());
    }
}
