package cn.song.mybatisplus.visualizer.config;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.config.UpdateSection;
import cn.song.mybatisplus.visualizer.update.Copies;
import cn.song.mybatisplus.visualizer.update.PluginCopy;
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner;
import cn.song.mybatisplus.visualizer.update.PluginVersion;
import cn.song.mybatisplus.visualizer.update.UpdateManifest;
import cn.song.mybatisplus.visualizer.update.UpdateSourceHosts;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import kotlin.Unit;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import javax.swing.JFrame;

/**
 * 设置页更新分区测试（T-M28-03）：
 *  - 初始态（版本行/开关默认开/安装按钮隐藏）
 *  - 状态机渲染（Available/UpToDate/检查失败/安装完成/安装失败——直接调用 render* 驱动，
 *    不触达网络与平台安装；异步任务由 runIde 沙盒端到端验证）
 */
public class UpdateSectionTest extends BasePlatformTestCase {

    private UpdateSection section;

    /** 窗口宿主（T-M28.1 交互测试）：异步回调按 isDisplayable 判活——无宿主组件
     *  displayable=false 会跳过渲染（真实设置页在对话框内无此问题），测试须放入可见窗口。 */
    private JFrame host;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        section = new UpdateSection(PluginSettings.getInstance());
        host = new JFrame();
        host.getContentPane().add(section);
        host.pack();
        host.setVisible(true);
    }

    @Override
    protected void tearDown() throws Exception {
        host.dispose();
        super.tearDown();
    }

    public void testInitialState() throws Exception {
        // 版本行展示当前插件版本（读自身 META-INF/plugin.xml）
        String cv = PluginVersion.current();
        String expected = MpSqlVisualizerBundle.message("settings.update.currentVersion")
                + ": " + (cv != null ? cv : "—");
        assertEquals(expected, section.getVersionLabel().getText());
        // 抢先体验默认关（稳定版由 Marketplace 推送）
        assertFalse(section.getAutoCheckCheck().isSelected());
        assertEquals(UpdateSection.State.Idle, section.getState());
        // 未检查前：安装按钮隐藏、重启按钮隐藏、状态空白
        assertFalse(section.getInstallButton().isVisible());
        assertFalse(section.getRestartButton().isVisible());
        assertTrue(section.getCheckButton().isEnabled());
    }

    public void testRenderAvailable() throws Exception {
        UpdateManifest manifest = new UpdateManifest("2026.8.15", "https://example.com/p.zip", "line1\nline2", null, null);
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(manifest));

        assertEquals(UpdateSection.State.Available, section.getState());
        assertTrue("发现新版后安装按钮应可见", section.getInstallButton().isVisible());
        assertTrue(section.getInstallButton().isEnabled());
        assertEquals(
                MpSqlVisualizerBundle.message("settings.update.available", "2026.8.15"),
                section.getStatusLabel().getText());
        // 变更日志文本域展示 changeNotes
        assertTrue(section.getNotesArea().getText().contains("line1"));
        assertTrue(section.getNotesArea().getText().contains("line2"));
    }

    public void testRenderUpToDate() throws Exception {
        section.renderCheck(PluginUpdateRunner.CheckResult.UpToDate.INSTANCE);
        assertEquals(UpdateSection.State.UpToDate, section.getState());
        assertEquals(MpSqlVisualizerBundle.message("settings.update.upToDate"), section.getStatusLabel().getText());
        assertFalse(section.getInstallButton().isVisible());
    }

    public void testRenderCheckFailure() throws Exception {
        // R62：失败按 FailureKind 分流文案（网络态 = fail.network）
        section.renderCheck(new PluginUpdateRunner.CheckResult.Failure(
                PluginUpdateRunner.FailureKind.NETWORK, "network unavailable"));
        assertEquals(UpdateSection.State.Failed, section.getState());
        assertEquals(
                MpSqlVisualizerBundle.message("settings.update.fail.network", "network unavailable"),
                section.getStatusLabel().getText());
        // 失败后可重试
        assertTrue(section.getCheckButton().isEnabled());
        assertFalse(section.getInstallButton().isVisible());
    }

    /** R62 三态渲染：404 态给 Marketplace + Gitee 兜底链接（master 82ee88b1 同款）。 */
    public void testRenderChannelMissing_404态_兜底链接可见() throws Exception {
        section.renderCheck(new PluginUpdateRunner.CheckResult.Failure(
                PluginUpdateRunner.FailureKind.CHANNEL_MISSING, "HTTP 404"));
        assertEquals(UpdateSection.State.Failed, section.getState());
        assertEquals(
                MpSqlVisualizerBundle.message("settings.update.fail.channel404", "HTTP 404"),
                section.getStatusLabel().getText());
        assertTrue("404 态兜底链接行应可见", fallbackLinksVisible());
        assertTrue(section.getCheckButton().isEnabled());
    }

    public void testRenderNetworkFailure_兜底链接不可见() throws Exception {
        section.renderCheck(new PluginUpdateRunner.CheckResult.Failure(
                PluginUpdateRunner.FailureKind.NETWORK, "connect timed out"));
        assertEquals(UpdateSection.State.Failed, section.getState());
        assertTrue(section.getStatusLabel().getText().isEmpty() == false);
        assertFalse("网络态不给兜底链接", fallbackLinksVisible());
    }

    public void testRenderUpToDate_三态之已最新() throws Exception {
        section.renderCheck(PluginUpdateRunner.CheckResult.UpToDate.INSTANCE);
        assertEquals(
                MpSqlVisualizerBundle.message("settings.update.upToDate"),
                section.getStatusLabel().getText());
        assertFalse(fallbackLinksVisible());
    }

    public void testRenderInstalled() throws Exception {
        UpdateManifest manifest = new UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null);
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(manifest));
        section.renderInstall(PluginUpdateRunner.InstallResult.InstalledRestartRequired.INSTANCE);

        assertEquals(UpdateSection.State.Installed, section.getState());
        assertEquals(MpSqlVisualizerBundle.message("settings.update.installed"), section.getStatusLabel().getText());
        // 重启提示与重启按钮可见；安装/检查按钮不可再操作
        assertTrue(section.getRestartButton().isVisible());
        assertFalse(section.getInstallButton().isVisible());
        assertFalse(section.getCheckButton().isEnabled());
    }

    public void testRenderInstalledLive() throws Exception {
        // T-DynUpdate：动态热替换成功 → InstalledLive 态——免重启文案，无重启按钮
        UpdateManifest manifest = new UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null);
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(manifest));
        section.renderInstall(new PluginUpdateRunner.InstallResult.InstalledDynamic("2026.9.11-beta.1"));

        assertEquals(UpdateSection.State.InstalledLive, section.getState());
        assertEquals(MpSqlVisualizerBundle.message("settings.update.installedLive"), section.getStatusLabel().getText());
        assertFalse(section.getRestartButton().isVisible());
        assertFalse(section.getInstallButton().isVisible());
        assertFalse(section.getCheckButton().isEnabled());
    }

    public void testRenderInstallFailed() throws Exception {
        UpdateManifest manifest = new UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null);
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(manifest));
        section.renderInstall(new PluginUpdateRunner.InstallResult.Failed("install rejected"));

        assertEquals(UpdateSection.State.Failed, section.getState());
        assertEquals(
                MpSqlVisualizerBundle.message("settings.update.installFailed", "install rejected"),
                section.getStatusLabel().getText());
        assertTrue(section.getCheckButton().isEnabled());
    }

    public void testAutoCheckFromState() throws Exception {
        PluginSettings.getInstance().getState().setAutoCheckUpdate(false);
        section.resetState();
        assertFalse("开关应跟随配置（取消勾选）", section.getAutoCheckCheck().isSelected());

        PluginSettings.getInstance().getState().setAutoCheckUpdate(true);
        section.resetState();
        assertTrue(section.getAutoCheckCheck().isSelected());
    }

    public void testLanguageSwitchRefreshesTexts() throws Exception {
        // updateTexts 由 rebuild 调用：切换语言后按钮文案随 bundle 刷新（同 M19.2 复选框修复模式）
        section.updateTexts();
        assertEquals(MpSqlVisualizerBundle.message("settings.update.check"), section.getCheckButton().getText());
        assertEquals(MpSqlVisualizerBundle.message("settings.update.restartNow"), section.getRestartButton().getText());
    }

    // ---------------- T-M28.1 按钮交互（此前缺失绑定——用户实测点击无反应；盲区补测） ----------------

    public void testButtonsHaveActionListeners() throws Exception {
        assertTrue("检查更新按钮应绑定事件", section.getCheckButton().getActionListeners().length > 0);
        assertTrue("下载并安装按钮应绑定事件", section.getInstallButton().getActionListeners().length > 0);
        assertTrue("重启按钮应绑定事件", section.getRestartButton().getActionListeners().length > 0);
    }

    public void testCheckButtonClickShowsCheckingThenResult() throws Exception {
        final int[] calls = {0};
        // 177 轮 A3：setCheckRunner 签名随 master 升为 Function1<String, CheckResult>（url 入参）——
        // 旧无参 lambda 补形参适配；波次 B 移植 master 版测试时以 master 原文为准。
        section.setCheckRunner(url -> {
            calls[0]++;
            return PluginUpdateRunner.CheckResult.UpToDate.INSTANCE;
        });
        section.getCheckButton().doClick();
        // 瞬态观测同 testInstallButtonClick 的调度竞态（T-CiRelease 20261024 实证：EDT 可能抢在
        // 断言前派发完成回调；master 5dfcc9a3 同款，k2j 侧 176 轮门禁暴露后补译）：Checking/UpToDate
        // 均为「点击已进入检查流程」的合法观测，对应文案两可；流程正确性由下方 calls==1 +
        // waitForState(UpToDate) 严格把关。
        if (section.getState() == UpdateSection.State.Checking) {
            assertEquals(MpSqlVisualizerBundle.message("settings.update.checking"), section.getStatusLabel().getText());
        } else {
            assertEquals(UpdateSection.State.UpToDate, section.getState());
        }
        waitForState(UpdateSection.State.UpToDate);
        assertEquals(1, calls[0]);
        assertEquals(MpSqlVisualizerBundle.message("settings.update.upToDate"), section.getStatusLabel().getText());
    }

    public void testInstallButtonClickDownloadsAndInstalls() throws Exception {
        final int[] calls = {0};
        section.setInstallRunner((manifest, indicator) -> {
            calls[0]++;
            return PluginUpdateRunner.InstallResult.InstalledRestartRequired.INSTANCE;
        });
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(
                new UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null)));
        section.getInstallButton().doClick();
        assertEquals(UpdateSection.State.Downloading, section.getState());
        waitForState(UpdateSection.State.Installed);
        assertEquals(1, calls[0]);
        assertTrue("安装完成应显示重启按钮", section.getRestartButton().isVisible());
    }

    public void testRestartButtonClickInvokesRestartAction() throws Exception {
        final int[] restarts = {0};
        section.setRestartAction(() -> {
            restarts[0]++;
            return Unit.INSTANCE;
        });
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(
                new UpdateManifest("1.0", "https://x/p.zip", null, null, null)));
        section.renderInstall(PluginUpdateRunner.InstallResult.InstalledRestartRequired.INSTANCE);
        section.getRestartButton().doClick();
        assertEquals(1, restarts[0]);
    }

    public void testGiteeLinkPresent() throws Exception {
        // T-M28.4：变更日志关联 Gitee——链接存在且文案走 bundle
        assertEquals(MpSqlVisualizerBundle.message("settings.update.viewOnGitee"), section.getGiteeLink().getText());
    }

    /** 兜底链接行可见性——k2j 侧 fallbackLinksContainer 为私有字段且无测试访问器，
     * 私有字段不可触生产码，测试以反射读取（master 侧直接读公开属性）。 */
    private boolean fallbackLinksVisible() throws Exception {
        java.lang.reflect.Field f = UpdateSection.class.getDeclaredField("fallbackLinksContainer");
        f.setAccessible(true);
        return ((java.awt.Component) f.get(section)).isVisible();
    }

    /** 轮询等待状态（EDT 派发 + 短轮询；fake seam 立即完成，正常一轮即达）。 */
    private void waitForState(UpdateSection.State target) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10000;
        while (section.getState() != target && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents();
            Thread.sleep(20);
        }
        assertEquals(target, section.getState());
    }

    // ==================================================================
    // 以下为 master 182 轮缺口补齐（gap2 清零）：48 用例移植（k2j 承载 .java，
    // 与既有 17 用例合并后 60 用例；互操作差异逐处注释——record 访问器 / 包内缝 /
    // 跨包反射 / Kotlin 具名实参→位置实参）。
    // ==================================================================

    // ---------------- T-DevUpdateChannel：开发版通道（解锁可见性 / URL 分流 / 404 友好化） ----------------

    /** 跨包清 DevUpdateMode 内存态（resetForTest 包内，config 测试反射直达；k2j 互操作适配）。 */
    private static void devUpdateModeReset() {
        try {
            java.lang.reflect.Method m = cn.song.mybatisplus.visualizer.update.DevUpdateMode.class
                .getDeclaredMethod("resetForTest");
            m.setAccessible(true);
            m.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    public void testPreviewButtonHiddenByDefault() throws Exception {
        devUpdateModeReset();
        assertFalse("默认（未解锁）不得露出开发版按钮", section.getCheckPreviewButton().isVisible());
    }

    public void testPreviewButtonVisibleAfterUnlock() throws Exception {
        devUpdateModeReset();
        cn.song.mybatisplus.visualizer.update.DevUpdateMode.unlock();
        section.updateTexts();
        assertTrue("解锁后应出现开发版按钮", section.getCheckPreviewButton().isVisible());
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.checkPreview"),
            section.getCheckPreviewButton().getText());
    }

    public void testPreviewButtonVisibilitySurvivesUpdateTexts() throws Exception {
        devUpdateModeReset();
        // P-3 的钉子：语言切换 rebuild 只重建文本，可见性必须按解锁态重算。
        // 模拟 rebuild 的方式：把可见性打回构造默认（false）后再调 updateTexts。
        cn.song.mybatisplus.visualizer.update.DevUpdateMode.unlock();
        section.updateTexts();
        assertTrue(section.getCheckPreviewButton().isVisible());

        section.getCheckPreviewButton().setVisible(false);
        section.updateTexts();
        assertTrue("updateTexts 丢失可见性恢复 → 切语言后按钮消失", section.getCheckPreviewButton().isVisible());
    }

    public void testPreviewButtonReadsPreviewManifestUrl() throws Exception {
        devUpdateModeReset();
        cn.song.mybatisplus.visualizer.update.DevUpdateMode.unlock();
        section.updateTexts();
        final String[] seen = {null};
        section.setCheckRunner(url -> {
            seen[0] = url;
            return PluginUpdateRunner.CheckResult.UpToDate.INSTANCE;
        });
        section.getCheckPreviewButton().doClick();
        waitForState(UpdateSection.State.UpToDate);
        assertTrue("开发版按钮必须读预览清单，实际=" + seen[0], seen[0].contains("preview.update.json"));
        assertEquals(UpdateSection.Channel.PREVIEW, section.getChannel());
        // 状态行标出通道，避免与正式通道读数混淆
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.upToDate")
                + MpSqlVisualizerBundle.message("settings.update.channel.preview"),
            section.getStatusLabel().getText());
    }

    public void testStableButtonStillReadsStableManifestUrl() throws Exception {
        devUpdateModeReset();
        // 回归：正式按钮一字不变（分流不得污染正式通道）
        final String[] seen = {null};
        section.setCheckRunner(url -> {
            seen[0] = url;
            return PluginUpdateRunner.CheckResult.UpToDate.INSTANCE;
        });
        section.getCheckButton().doClick();
        waitForState(UpdateSection.State.UpToDate);
        assertTrue("正式按钮应读 update/update.json，实际=" + seen[0], seen[0].endsWith("update/update.json"));
        assertFalse(seen[0].contains("preview.update.json"));
        assertEquals(UpdateSection.Channel.STABLE, section.getChannel());
        assertEquals(MpSqlVisualizerBundle.message("settings.update.upToDate"), section.getStatusLabel().getText());
    }

    public void testInstallNotPublishedShowsFriendlyTextAndLinks() throws Exception {
        // 404 友好化：不渲染异常原文，给「还没发布」+ 发布页链接
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(
            new UpdateManifest("2026.11.6-beta.3", "https://example.com/missing.zip", null, null, null)));
        section.renderInstall(new PluginUpdateRunner.InstallResult.NotPublished(404));

        assertEquals(UpdateSection.State.Failed, section.getState());
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.notPublished"),
            section.getStatusLabel().getText());
        String text = section.getStatusLabel().getText();
        assertFalse(
            "状态行不得出现异常/状态码原文：" + text,
            text.contains("HttpStatusException") || text.contains("Not Found for url"));
        assertFalse(
            "不得渲染通用「更新失败」文案",
            text.startsWith(MpSqlVisualizerBundle.message("settings.update.installFailed", "").trim()));
        assertTrue("404 态应给发布页兜底链接", fallbackLinksVisible());
        // 重试路径仍可用
        assertTrue(section.getCheckButton().isEnabled());
    }

    public void testInstallFailed500StillShowsFailure() throws Exception {
        // 反扩散：500/IO 等其余失败仍是 Failed（普通「更新失败」文案、不显示兜底链接）
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(
            new UpdateManifest("2026.11.6-beta.3", "https://example.com/missing.zip", null, null, null)));
        section.renderInstall(new PluginUpdateRunner.InstallResult.Failed("HTTP 500"));

        assertEquals(UpdateSection.State.Failed, section.getState());
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.installFailed", "HTTP 500"),
            section.getStatusLabel().getText());
        assertFalse("普通安装失败不给兜底链接", fallbackLinksVisible());
    }

    // ---------------- T-LocalUpdateDir：本地目录通道（渲染 / 分流 / 状态行 / 远端回归） ----------------

    private cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage localPkg(String version) {
        return new cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage(
            version, java.nio.file.Path.of("unused.zip"), "unused.zip", 1, 1, null);
    }

    private cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult scanAvailable(
        cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage pkg, int total) {
        return cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult.available(pkg, total, 0, false);
    }

    private cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult scanUpToDate(
        cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage pkg, int total) {
        return cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult.upToDate(pkg, total, 0, false);
    }

    public void testLocalCheckAvailableRendersAndArmsInstall() throws Exception {
        section.setLocalScanRunner(dir -> scanAvailable(localPkg("2026.11.12"), 1));
        section.getLocalCheckButton().doClick();
        waitForState(UpdateSection.State.Available);
        assertEquals(UpdateSection.Channel.LOCAL, section.getChannel());
        assertEquals("2026.11.12", section.getPendingLocalPackage().version());
        // 状态行带「（本地目录）」后缀；日志区显示本地包详情（无 Gitee 链接）
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.available", "2026.11.12")
                + MpSqlVisualizerBundle.message("settings.update.channel.local"),
            section.getStatusLabel().getText());
        assertTrue(section.getInstallButton().isVisible() && section.getInstallButton().isEnabled());
        assertFalse("本地通道不显示 Gitee 链接", section.getGiteeLink().isVisible());
    }

    public void testLocalInstallBranchGoesToLocalRunner() throws Exception {
        final int[] localCalls = {0};
        final int[] remoteCalls = {0};
        section.setLocalScanRunner(dir -> scanAvailable(localPkg("2026.11.12"), 1));
        section.setLocalInstallRunner((pkg, indicator) -> {
            localCalls[0]++;
            return new PluginUpdateRunner.InstallResult.InstalledDynamic("2026.11.12");
        });
        section.setInstallRunner((manifest, indicator) -> {
            remoteCalls[0]++;
            return PluginUpdateRunner.InstallResult.InstalledRestartRequired.INSTANCE;
        });
        section.getLocalCheckButton().doClick();
        waitForState(UpdateSection.State.Available);
        section.getInstallButton().doClick();
        waitForState(UpdateSection.State.InstalledLive);
        assertEquals("本地通道必须走 localInstallRunner", 1, localCalls[0]);
        assertEquals("本地通道不得走下载链", 0, remoteCalls[0]);
        // InstalledLive 态：安装按钮隐藏（与远端热生效态同渲染）、重启按钮也不出现
        assertFalse(section.getInstallButton().isVisible());
        assertFalse(section.getRestartButton().isVisible());
    }

    public void testLocalDirInvalidShowsReasonAndNoInstall() throws Exception {
        section.setLocalScanRunner(dir -> cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult
            .dirInvalid(cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.DirCheck.NOT_FOUND));
        section.getLocalCheckButton().doClick();
        waitForState(UpdateSection.State.Failed);
        assertEquals(
            MpSqlVisualizerBundle.message(
                "settings.update.checkFailed",
                MpSqlVisualizerBundle.message("settings.update.local.notFound"))
                + MpSqlVisualizerBundle.message("settings.update.channel.local"),
            section.getStatusLabel().getText());
        assertFalse(section.getInstallButton().isVisible());
    }

    public void testLocalNoValidPackageShowsSkipCount() throws Exception {
        section.setLocalScanRunner(dir ->
            cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult.noValidPackage(
                java.nio.file.Path.of("d"), 2, java.util.List.of("x"), false));
        section.getLocalCheckButton().doClick();
        waitForState(UpdateSection.State.Failed);
        assertEquals(
            MpSqlVisualizerBundle.message(
                "settings.update.checkFailed",
                MpSqlVisualizerBundle.message("settings.update.local.noValid", 2))
                + MpSqlVisualizerBundle.message("settings.update.channel.local"),
            section.getStatusLabel().getText());
    }

    public void testLocalUpToDateSuffixAndNoInstall() throws Exception {
        section.setLocalScanRunner(dir -> scanUpToDate(localPkg("2026.11.11"), 1));
        section.getLocalCheckButton().doClick();
        waitForState(UpdateSection.State.UpToDate);
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.upToDate")
                + MpSqlVisualizerBundle.message("settings.update.channel.local"),
            section.getStatusLabel().getText());
        assertFalse(section.getInstallButton().isVisible());
    }

    public void testLocalDirStatusRowRendersScanResult() throws Exception {
        section.renderLocalDirStatus(scanAvailable(localPkg("2026.11.12"), 3));
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.ready", 3, "2026.11.12"),
            section.localDirStatusLabel.getText());
        section.renderLocalDirStatus(cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult
            .dirInvalid(cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.DirCheck.INSIDE_PLUGINS_DIR));
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.insidePluginsDir"),
            section.localDirStatusLabel.getText());
        section.renderLocalDirStatus(cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult.DISABLED);
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.disabled"),
            section.localDirStatusLabel.getText());
    }

    public void testLocalStatusSurvivesUpdateTexts() throws Exception {
        // P-3 钉子同源：语言切换 rebuild 只重建文本，状态行必须按最近读数重渲染（不丢状态）
        section.renderLocalDirStatus(scanUpToDate(localPkg("2026.11.11"), 2));
        section.updateTexts();
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.ready.upToDate", 2, "2026.11.11"),
            section.localDirStatusLabel.getText());
    }

    public void testRemoteChannelUnpollutedAfterLocal() throws Exception {
        // 回归：本地通道用过一次后，正式通道读数与后缀不受污染
        section.setLocalScanRunner(dir -> scanUpToDate(localPkg("2026.11.12"), 1));
        section.getLocalCheckButton().doClick();
        waitForState(UpdateSection.State.UpToDate);
        section.setCheckRunner(url -> PluginUpdateRunner.CheckResult.UpToDate.INSTANCE);
        section.getCheckButton().doClick();
        waitForState(UpdateSection.State.UpToDate);
        assertEquals(UpdateSection.Channel.STABLE, section.getChannel());
        assertEquals(MpSqlVisualizerBundle.message("settings.update.upToDate"), section.getStatusLabel().getText());
    }

    // ---------------- T-LocalUpdateDir 真机反馈：输入后状态行刷新 / 打开按钮 ----------------

    private java.io.File createTempDir(String prefix) throws Exception {
        return java.nio.file.Files.createTempDirectory(prefix).toFile();
    }

    /** 造一个标准 IPGP 布局假安装包（顶层插件目录 + lib 内嵌 plugin.jar）。 */
    private static void writeFakePluginZip(java.io.File dir, String version) throws Exception {
        String xml = "<idea-plugin>\n"
            + "    <id>" + cn.song.mybatisplus.visualizer.update.UpdateSource.PLUGIN_ID + "</id>\n"
            + "    <version>" + version + "</version>\n"
            + "</idea-plugin>\n";
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream jar = new java.util.zip.ZipOutputStream(out)) {
            jar.putNextEntry(new java.util.zip.ZipEntry("META-INF/plugin.xml"));
            jar.write(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        byte[] jarBytes = out.toByteArray();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(
                new java.io.FileOutputStream(new java.io.File(dir, "pkg-" + version + ".zip")))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("mybatis-plus-sql-visualizer/lib/plugin.jar"));
            zip.write(jarBytes);
            zip.closeEntry();
        }
    }

    public void testLocalDirTypingRefreshesStatusRow() throws Exception {
        java.io.File dir = createTempDir("mpvs-ui-status-");
        try {
            // 用明确高于当前插件的版本，读数走 Available 文案（不受当前版本号变化影响）
            writeFakePluginZip(dir, "2099.1.1");
            section.localDirField.setText(dir.getAbsolutePath());
            waitForLocalStatus(MpSqlVisualizerBundle.message("settings.update.local.ready", 1, "2099.1.1"));
        } finally {
            deleteRecursively(dir);
        }
    }

    public void testOpenLocalDirInvokesOpener() throws Exception {
        java.io.File dir = createTempDir("mpvs-ui-open-");
        try {
            writeFakePluginZip(dir, "2099.1.1");
            java.util.List<java.nio.file.Path> opened = new java.util.ArrayList<>();
            section.setLocalDirectoryOpener(opened::add);
            section.localDirField.setText(dir.getAbsolutePath());
            // 防抖校验与点击存在竞态：先等一次校验落地，再点开
            waitForLocalStatusContains("已找到");
            section.openLocalDirButton.doClick();
            assertEquals("打开按钮必须调用 seam", 1, opened.size());
            assertEquals(dir.toPath().toAbsolutePath().normalize(), opened.get(0));
        } finally {
            deleteRecursively(dir);
        }
    }

    public void testOpenLocalDirOnInvalidPathShowsReason() throws Exception {
        final int[] opened = {0};
        section.setLocalDirectoryOpener(p -> opened[0]++);
        section.localDirField.setText("not-an-absolute-path");
        section.openLocalDirButton.doClick();
        assertEquals("非法路径不得打开", 0, opened[0]);
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.relative"),
            section.localDirStatusLabel.getText());
    }

    // ---------------- T-LocalDirPersist：写穿持久化（合法目录/删空即存，错误态不存） ----------------

    private java.io.File writeThroughValidDir() throws Exception {
        java.io.File dir = createTempDir("mpvs-persist-");
        writeFakePluginZip(dir, "2099.1.1");
        section.localDirField.setText(dir.getAbsolutePath());
        waitForLocalStatusContains("已找到");
        return dir;
    }

    public void testLocalDirWriteThroughOnValidDir() throws Exception {
        PluginSettings settings = PluginSettings.getInstance();
        String old = settings.getState().getLocalUpdateDir();
        try {
            settings.getState().setLocalUpdateDir("");
            section.resetState();
            java.io.File dir = writeThroughValidDir();
            String normalized = dir.toPath().toAbsolutePath().normalize().toString();
            assertEquals("合法目录必须写穿 state", normalized, settings.getState().getLocalUpdateDir());
            assertEquals("输入框应回填归一值（isModified 随之归零）", normalized, section.localDirField.getText());
        } finally {
            settings.getState().setLocalUpdateDir(old);
            section.disposeUiResources();
        }
    }

    public void testLocalDirWriteThroughOnDisabled() throws Exception {
        PluginSettings settings = PluginSettings.getInstance();
        String old = settings.getState().getLocalUpdateDir();
        try {
            settings.getState().setLocalUpdateDir("");
            section.resetState();
            writeThroughValidDir();
            section.localDirField.setText("");
            waitForLocalStatus(MpSqlVisualizerBundle.message("settings.update.local.disabled"));
            assertEquals("删空应写穿空值（显式关闭被记住）", "", settings.getState().getLocalUpdateDir());
        } finally {
            settings.getState().setLocalUpdateDir(old);
            section.disposeUiResources();
        }
    }

    public void testLocalDirErrorStateNotWriteThrough() throws Exception {
        PluginSettings settings = PluginSettings.getInstance();
        String old = settings.getState().getLocalUpdateDir();
        try {
            settings.getState().setLocalUpdateDir("");
            section.resetState();
            java.io.File dir = writeThroughValidDir();
            String persisted = settings.getState().getLocalUpdateDir();
            section.localDirField.setText("not-an-absolute-path");
            waitForLocalStatus(MpSqlVisualizerBundle.message("settings.update.local.relative"));
            assertEquals("错误态不得覆盖已写穿的合法值", persisted, settings.getState().getLocalUpdateDir());
            assertEquals("已写穿的合法值不受影响",
                dir.toPath().toAbsolutePath().normalize().toString(), persisted);
        } finally {
            settings.getState().setLocalUpdateDir(old);
            section.disposeUiResources();
        }
    }

    // ---------------- T-UpdateSource T4：来源行（如实显示平台记账）+ 一键修复 ----------------

    private String sourceText(String value) {
        return MpSqlVisualizerBundle.message("settings.update.source") + ": " + value;
    }

    public void testSourceRowThreeStates() throws Exception {
        // ① Marketplace 记账 → 说人话（不再原样倒 host URL）
        section.setCurrentSourceHost(() -> PluginUpdateSourceSync.MARKETPLACE_HOST);
        section.refreshUpdateSource();
        assertEquals(
            "Marketplace 记账应显示「JetBrains Marketplace」",
            sourceText(MpSqlVisualizerBundle.message("settings.update.source.marketplace")),
            section.sourceLabel.getText());
        // ② 自定义仓库 → 「自定义仓库（host）」：用户要能对账 pluginUpdateSources.xml 里的条目
        section.setCurrentSourceHost(() -> UpdateSourceHosts.REPO_URL);
        section.refreshUpdateSource();
        assertEquals(
            "自定义仓库应显示带 host 的「自定义仓库（…）」",
            sourceText(MpSqlVisualizerBundle.message("settings.update.source.custom", UpdateSourceHosts.REPO_URL)),
            section.sourceLabel.getText());
        // ③ 未登记 → 「未登记」（不是空行、也不是默认当成 Marketplace）
        section.setCurrentSourceHost(() -> null);
        section.refreshUpdateSource();
        assertEquals(
            "未登记应显示「未登记」而不是空行",
            sourceText(MpSqlVisualizerBundle.message("settings.update.source.missing")),
            section.sourceLabel.getText());
    }

    public void testSourceRowTooltipFollowsState() throws Exception {
        String[][] cases = {
            {"Marketplace", PluginUpdateSourceSync.MARKETPLACE_HOST, "settings.update.source.tip.marketplace"},
            {"自定义仓库", UpdateSourceHosts.REPO_URL, "settings.update.source.tip.custom"},
            {"未登记", null, "settings.update.source.tip.missing"},
        };
        for (String[] c : cases) {
            String label = c[0];
            String host = c[1];
            String key = c[2];
            section.setCurrentSourceHost(() -> host);
            section.refreshUpdateSource();
            assertEquals(
                label + " 态的工具提示必须是 " + key,
                MpSqlVisualizerBundle.message(key),
                section.sourceLabel.getToolTipText());
        }
    }

    public void testSourceRowShowsRegisteredHost() throws Exception {
        section.setCurrentSourceHost(() -> PluginUpdateSourceSync.MARKETPLACE_HOST);
        section.refreshUpdateSource();
        assertEquals(
            "已登记 Marketplace 时显示平台语义名（与 pluginUpdateSources.xml 条目一致）",
            sourceText(MpSqlVisualizerBundle.message("settings.update.source.marketplace")),
            section.sourceLabel.getText());
        assertFalse("已登记就不给「修复来源」按钮", section.fixSourceButton.isVisible());
    }

    public void testSourceRowShowsMissingWithFixButton() throws Exception {
        section.setCurrentSourceHost(() -> null);
        section.refreshUpdateSource();
        // 三态文案本体在 testSourceRowThreeStates；这里只钉「未登记态的两个按钮语义」
        assertTrue("未登记时行上必须有内容（不是空行）", !section.sourceLabel.getText().isBlank());
        assertTrue("未登记时必须给一键修复入口", section.fixSourceButton.isVisible());
        assertTrue(section.fixSourceButton.isEnabled());
        assertFalse("未登记态的出口是「修复来源」，不是「改用市场更新」", section.switchToMarketplaceButton.isVisible());
    }

    public void testSourceRowExplainsUnsupportedPlatform() throws Exception {
        // 2026-12-08 沙盒真机（243）：平台没有 PluginUpdateSourceService，点「修复来源」不会有变化。
        // 必须把「为什么没变化」写在行上，否则按钮看起来是坏的。
        section.setCurrentSourceHost(() -> null);
        section.renderUpdateSource(PluginUpdateSourceSync.Unavailable.INSTANCE);
        assertTrue(
            "服务缺失时必须给出「当前 IDE 不支持」的说明（实得：" + section.sourceLabel.getText() + "）",
            section.sourceLabel.getText().contains(
                MpSqlVisualizerBundle.message("settings.update.source.unsupported")));
        assertTrue("不支持时修复按钮仍在（用户可重试/升级 IDE）", section.fixSourceButton.isVisible());
    }

    public void testSourceRowDistinguishesProbeFailureFromUnsupported() throws Exception {
        section.setCurrentSourceHost(() -> null);
        section.renderUpdateSource(new PluginUpdateSourceSync.ProbeFailed("createRepository 缺失"));
        assertTrue(
            "探测失败必须给新文案（实得：" + section.sourceLabel.getText() + "）",
            section.sourceLabel.getText().contains(
                MpSqlVisualizerBundle.message("settings.update.source.probeFailed")));
        assertFalse(
            "探测失败**不许**说成「当前 IDE 版本不支持登记」（旧行为正是本单的故障）",
            section.sourceLabel.getText().contains(
                MpSqlVisualizerBundle.message("settings.update.source.unsupported")));
        assertEquals(
            "探测失败的工具提示要指向 idea.log",
            MpSqlVisualizerBundle.message("settings.update.source.probeFailed.tip"),
            section.sourceLabel.getToolTipText());
        assertTrue("探测失败可重试：修复按钮必须还在", section.fixSourceButton.isVisible());
        assertTrue(section.fixSourceButton.isEnabled());
    }

    public void testSourceRowTreatsUnsupportedAsPlatformLimitation() throws Exception {
        section.setCurrentSourceHost(() -> null);
        section.renderUpdateSource(PluginUpdateSourceSync.Unsupported.INSTANCE);
        assertTrue(
            "平台明说不支持时保持原文案（实得：" + section.sourceLabel.getText() + "）",
            section.sourceLabel.getText().contains(
                MpSqlVisualizerBundle.message("settings.update.source.unsupported")));
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.source.unsupported.tip"),
            section.sourceLabel.getToolTipText());
        assertTrue("仍给重试入口（升级 IDE 后再点）", section.fixSourceButton.isVisible());
    }

    public void testSourceRowSurvivesUpdateTexts() throws Exception {
        // P-3 钉子同源：rebuild 只重建文本，来源行按最近读数重渲染，且不重打平台服务。
        // 口径用「点前点后文本一致」而不是硬编码三态文案：显示口径由 testSourceRowThreeStates 独占。
        section.setCurrentSourceHost(() -> UpdateSourceHosts.REPO_URL);
        section.refreshUpdateSource();
        String before = section.sourceLabel.getText();
        section.setCurrentSourceHost(() -> null);
        section.updateTexts();
        assertEquals("语言切换不得把来源行打回未登记（缓存重渲染）", before, section.sourceLabel.getText());
    }

    public void testFixSourceButtonAppliesRepoHostWhenReachable() throws Exception {
        section.setCurrentSourceHost(() -> null);
        section.refreshUpdateSource();
        java.util.List<String> probed = new java.util.ArrayList<>();
        java.util.List<String> applied = new java.util.ArrayList<>();
        section.setSourceReachability(url -> {
            probed.add(url);
            return true;
        });
        section.setSourceFixer(host -> {
            applied.add(host);
            return new PluginUpdateSourceSync.Applied(
                host != null ? host : PluginUpdateSourceSync.MARKETPLACE_HOST);
        });
        section.fixSourceButton.doClick();
        waitForCondition(() -> !section.fixSourceButton.isVisible());
        assertEquals("修复前必须预检自定义仓库地址", java.util.List.of(UpdateSourceHosts.REPO_URL), probed);
        assertEquals("可达 → 写自定义仓库 host", java.util.List.of(UpdateSourceHosts.REPO_URL), applied);
        assertFalse("修复成功后按钮收起", section.fixSourceButton.isVisible());
        assertTrue("写进 Gitee 后「改用市场更新」出口必须出现", section.switchToMarketplaceButton.isVisible());
    }

    public void testFixSourceButtonFallsBackToMarketplaceWhenUnreachable() throws Exception {
        section.setCurrentSourceHost(() -> null);
        section.refreshUpdateSource();
        java.util.List<String> applied = new java.util.ArrayList<>();
        section.setSourceReachability(url -> false);
        section.setSourceFixer(host -> {
            applied.add(host);
            return new PluginUpdateSourceSync.Applied(
                host != null ? host : PluginUpdateSourceSync.MARKETPLACE_HOST);
        });
        section.fixSourceButton.doClick();
        // 等行为（按钮收起）而不是等文本：文本在三态下都可能先命中，等文本会抢在后台线程前面断言
        waitForCondition(() -> !section.fixSourceButton.isVisible());
        assertEquals("不可达 → 回落 Marketplace（decideHost(null) 语义）", java.util.List.of((String) null), applied);
        assertEquals(
            "不可达时行上显示 Marketplace",
            sourceText(MpSqlVisualizerBundle.message("settings.update.source.marketplace")),
            section.sourceLabel.getText());
    }

    public void testFixSourceFailureKeepsRowMissing() throws Exception {
        section.setCurrentSourceHost(() -> null);
        section.refreshUpdateSource();
        String before = section.sourceLabel.getText();
        section.setSourceReachability(url -> false);
        section.setSourceFixer(host -> new PluginUpdateSourceSync.Failed("denied by policy"));
        section.fixSourceButton.doClick();
        // 写失败后记账仍是空的：行上读数不变（仍是未登记态），按钮重新可用（可重试）
        waitForCondition(section.fixSourceButton::isEnabled);
        assertEquals("写失败后行上读数不变（如实停在未登记）", before, section.sourceLabel.getText());
        assertTrue("失败后必须能重试", section.fixSourceButton.isVisible());
    }

    // ---------------- T-ChannelBridge T5：唯一出口「改用市场更新」+ 静默升级提示 ----------------

    public void testSwitchToMarketplaceButtonOnlyForGiteeSource() throws Exception {
        section.setCurrentSourceHost(() -> UpdateSourceHosts.REPO_URL);
        section.refreshUpdateSource();
        assertTrue("来源是我们自己写的 Gitee 时必须给出口", section.switchToMarketplaceButton.isVisible());
        assertTrue(section.switchToMarketplaceButton.isEnabled());
        assertTrue("有文案才算可用按钮", !section.switchToMarketplaceButton.getText().isBlank());

        section.setCurrentSourceHost(() -> PluginUpdateSourceSync.MARKETPLACE_HOST);
        section.refreshUpdateSource();
        assertFalse("来源已是 Marketplace 就不需要出口", section.switchToMarketplaceButton.isVisible());

        section.setCurrentSourceHost(() -> null);
        section.refreshUpdateSource();
        assertFalse("未登记态不给这个按钮", section.switchToMarketplaceButton.isVisible());

        section.setCurrentSourceHost(() -> "https://plugins.example.com/internal/plugins.xml");
        section.refreshUpdateSource();
        assertFalse("企业/用户自己的仓库不越权改写", section.switchToMarketplaceButton.isVisible());
    }

    public void testSwitchToMarketplaceMigratesAndRefreshesInPlace() throws Exception {
        final int[] reads = {0};
        section.setCurrentSourceHost(() -> {
            reads[0]++;
            return UpdateSourceHosts.REPO_URL;
        });
        section.refreshUpdateSource();
        assertEquals("打开面板先读一次平台记账", 1, reads[0]);
        final int[] migrations = {0};
        section.setSourceMigrator(() -> {
            migrations[0]++;
            return UpdateSourceMigration.Result.Migrated.INSTANCE;
        });

        section.switchToMarketplaceButton.doClick();

        waitForCondition(() -> !section.switchToMarketplaceButton.isVisible());
        assertEquals("点一次只跑一次迁移", 1, migrations[0]);
        assertEquals(
            "成功后行上就地显示 Marketplace",
            sourceText(MpSqlVisualizerBundle.message("settings.update.source.marketplace")),
            section.sourceLabel.getText());
        assertEquals("就地刷新不得重读平台服务（写成功但读侧慢一拍会画回旧值）", 1, reads[0]);
        assertFalse("来源已不是 Gitee，出口自身收起", section.switchToMarketplaceButton.isVisible());
        assertFalse("已登记态不给「修复来源」", section.fixSourceButton.isVisible());
    }

    public void testSwitchToMarketplaceSkippedRefreshesFromPlatform() throws Exception {
        final int[] reads = {0};
        section.setCurrentSourceHost(() -> {
            reads[0]++;
            return UpdateSourceHosts.REPO_URL;
        });
        section.refreshUpdateSource();
        String before = section.sourceLabel.getText();
        section.setSourceMigrator(() -> new UpdateSourceMigration.Result.NoAction("up to date"));

        section.switchToMarketplaceButton.doClick();

        waitForCondition(section.switchToMarketplaceButton::isEnabled);
        assertEquals("没改成就要重读平台记账（行上显示真实状态）", 2, reads[0]);
        assertEquals("账本没变，行上读数也不该变", before, section.sourceLabel.getText());
        assertTrue("出口保持可见（用户可再试）", section.switchToMarketplaceButton.isVisible());
    }

    public void testBetaHintOnlyForMarketplaceWithBetaVersion() throws Exception {
        String beta = "2026.12.9-beta.2";
        section.setRunningVersion(() -> beta);
        section.setCurrentSourceHost(() -> PluginUpdateSourceSync.MARKETPLACE_HOST);
        section.refreshUpdateSource();
        assertTrue(
            "Marketplace + 内测版：必须提示「平台可能自动换成正式版」",
            section.silentUpgradeHint.isVisible());
        assertEquals(
            "提示文案取自 bundle（中英双份，不硬编码）",
            MpSqlVisualizerBundle.message("settings.update.source.betaHint"),
            section.silentUpgradeHint.getText());

        section.setRunningVersion(() -> "2026.12.9");
        section.refreshUpdateSource();
        assertFalse("正式版用户没有「不在内测了」这回事，不提示", section.silentUpgradeHint.isVisible());
        assertEquals("隐藏时不留在旧文案", "", section.silentUpgradeHint.getText());

        section.setRunningVersion(() -> beta);
        section.setCurrentSourceHost(() -> UpdateSourceHosts.REPO_URL);
        section.refreshUpdateSource();
        assertFalse("来源不是 Marketplace 时平台压根不推正式版，不提示", section.silentUpgradeHint.isVisible());

        section.setCurrentSourceHost(() -> null);
        section.refreshUpdateSource();
        assertFalse("未登记态先修来源，不叠加提示", section.silentUpgradeHint.isVisible());
    }

    public void testIsBetaChannelVersion() throws Exception {
        assertTrue(UpdateSection.isBetaChannelVersion("2026.12.9-beta.2"));
        assertTrue(UpdateSection.isBetaChannelVersion("2026.12.9-BETA.10"));
        assertFalse(UpdateSection.isBetaChannelVersion("2026.12.9"));
        assertFalse(UpdateSection.isBetaChannelVersion("2026.12.9-preview.1"));
        assertFalse(UpdateSection.isBetaChannelVersion(null));
        assertFalse(UpdateSection.isBetaChannelVersion("   "));
    }

    // ---------------- T-MultiCopy T3：副本表 + 一键隔离并重试 ----------------

    /** 造一份「被拦下」的安装结果，装载到 BlockedByCopies 态。 */
    private void armBlockedByCopies(java.util.List<String> dirs) {
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(
            new UpdateManifest("2026.12.1", "https://example.com/p.zip", null, null, null)));
        section.renderInstall(new PluginUpdateRunner.InstallResult.BlockedByCopies(dirs));
    }

    public void testBlockedByCopies渲染副本目录至少两条() throws Exception {
        java.util.List<String> dirs = java.util.List.of(
            "/plugins/mybatis-plus-sql-visualizer",
            "/plugins/.backup-mybatis-beta1-20261205",
            "/plugins/.backup-mybatis-beta2-20261207");
        armBlockedByCopies(dirs);

        assertEquals(UpdateSection.State.BlockedByCopies, section.getState());
        assertTrue("副本表应可见", section.copiesContainer.isVisible());
        String listText = section.copiesListLabel.getText();
        for (String dir : dirs) {
            assertTrue("副本目录清单应包含 " + dir + "，实际=「" + listText + "」", listText.contains(dir));
        }
        assertTrue(
            "标题应报出副本份数，实际=「" + section.copiesTitleLabel.getText() + "」",
            section.copiesTitleLabel.getText().contains("3"));
        assertTrue("隔离按钮应可见", section.quarantineCopiesButton.isVisible());
        assertTrue("隔离按钮此时应可点", section.quarantineCopiesButton.isEnabled());
        assertTrue(section.quarantineCopiesButton.getActionListeners().length > 0);
        // 状态行不再倒出整串目录（清单在副本表里，一行状态只要份数）
        assertFalse(
            "状态行不该再塞整串目录：" + section.getStatusLabel().getText(),
            section.getStatusLabel().getText().contains(".backup-mybatis-beta1-20261205"));
    }

    public void testBlockedByCopies超过五条显示折叠计数() throws Exception {
        java.util.List<String> dirs = new java.util.ArrayList<>();
        for (int i = 1; i <= 8; i++) dirs.add("/plugins/.backup-copy-" + i);
        armBlockedByCopies(dirs);

        String listText = section.copiesListLabel.getText();
        long shown = dirs.stream().filter(listText::contains).count();
        assertEquals("目录清单最多渲染 5 条，实际=" + shown + " 文本=「" + listText + "」", 5, shown);
        assertTrue("5 条之外要折成「等 3 项」，实际=「" + listText + "」", listText.contains("3"));
        assertFalse("第 6 条起不得出现在清单里", listText.contains("/plugins/.backup-copy-6"));
        // 完整清单仍在 tooltip 里（不丢读数）
        assertEquals(String.join("\n", dirs), section.copiesListLabel.getToolTipText());
    }

    /** Copies 为公开 record（master data class 语义；k2j 订正 public 后直构，无需反射）。 */
    private static Copies newCopies(PluginCopy formal, java.util.List<PluginCopy> others) {
        return new Copies(formal, others);
    }

    public void test隔离并重试_隔离seam收到预期路径且安装seam重跑一次() throws Exception {
        java.nio.file.Path formalDir = java.nio.file.Path.of("/plugins/mybatis-plus-sql-visualizer");
        java.nio.file.Path backupDir = java.nio.file.Path.of("/plugins/.backup-mybatis-beta1-20261205");
        armBlockedByCopies(java.util.List.of(formalDir.toString(), backupDir.toString()));

        final int[] detectCalls = {0};
        // 体检只认得其中一份（模拟另一份已被用户手动挪走）：假的那份按路径重建
        section.setCopiesDetector(() -> {
            detectCalls[0]++;
            return newCopies(
                new PluginCopy(formalDir, formalDir.resolve("lib/plugin.jar"), "2026.11.1"),
                java.util.List.of());
        });
        java.util.List<java.util.List<java.nio.file.Path>> quarantined = new java.util.ArrayList<>();
        section.setCopiesQuarantiner((others, pluginsDir) -> {
            java.util.List<java.nio.file.Path> paths = new java.util.ArrayList<>();
            for (PluginCopy c : others) paths.add(c.dir());
            quarantined.add(paths);
            return java.nio.file.Path.of("/config/mpvs-quarantine/20261208-120000");
        });
        final int[] installCalls = {0};
        section.setInstallRunner((manifest, indicator) -> {
            installCalls[0]++;
            return new PluginUpdateRunner.InstallResult.InstalledDynamic("2026.12.1");
        });
        final int[] localCalls = {0};
        section.setLocalInstallRunner((pkg, indicator) -> {
            localCalls[0]++;
            return PluginUpdateRunner.InstallResult.InstalledRestartRequired.INSTANCE;
        });

        section.quarantineCopiesButton.doClick();
        waitForState(UpdateSection.State.InstalledLive);

        assertEquals("隔离前必须重新体检一次", 1, detectCalls[0]);
        assertEquals("隔离 seam 应收到被拦下的两份副本", 1, quarantined.size());
        assertEquals(
            "只隔离被拦下的路径（顺序按 blockedCopyDirs）",
            java.util.List.of(formalDir, backupDir),
            quarantined.get(0));
        assertEquals("隔离成功后必须自动重跑一次安装", 1, installCalls[0]);
        assertEquals("远端通道不得走本地安装 seam", 0, localCalls[0]);
        assertEquals(
            "新结果就地刷新状态行",
            MpSqlVisualizerBundle.message("settings.update.installedLive"),
            section.getStatusLabel().getText());
        assertFalse("隔离成功后副本表收起", section.copiesContainer.isVisible());
    }

    public void test隔离失败_状态行给出原因且按钮仍可点() throws Exception {
        armBlockedByCopies(java.util.List.of("/plugins/.backup-mybatis-beta1-20261205"));
        section.setCopiesDetector(() -> newCopies(null, java.util.List.of()));
        section.setCopiesQuarantiner((others, pluginsDir) -> {
            throw new java.io.IOException("目标卷只读");
        });
        final int[] installCalls = {0};
        section.setInstallRunner((manifest, indicator) -> {
            installCalls[0]++;
            return new PluginUpdateRunner.InstallResult.InstalledDynamic("2026.12.1");
        });

        section.quarantineCopiesButton.doClick();

        waitForCondition(() -> section.getStatusLabel().getText().contains("目标卷只读"));
        assertTrue(
            "失败原因必须出现在状态行：" + section.getStatusLabel().getText(),
            section.getStatusLabel().getText().contains(
                MpSqlVisualizerBundle.message("settings.update.installFailed", "目标卷只读")));
        assertEquals("隔离失败不得继续安装", 0, installCalls[0]);
        assertEquals("状态仍停在被拦下（副本还在原地）", UpdateSection.State.BlockedByCopies, section.getState());
        assertTrue("失败后按钮必须还能再点", section.quarantineCopiesButton.isEnabled());
        assertTrue("副本表仍在", section.copiesContainer.isVisible());
    }

    /** ④b SecurityException 同口径（不是只有 IOException 才报）。 */
    public void test隔离安全异常_同样给出原因不静默() throws Exception {
        armBlockedByCopies(java.util.List.of("/plugins/.backup-x"));
        section.setCopiesDetector(() -> newCopies(null, java.util.List.of()));
        section.setCopiesQuarantiner((others, pluginsDir) -> {
            throw new SecurityException("越界拒绝");
        });
        section.setInstallRunner((manifest, indicator) ->
            new PluginUpdateRunner.InstallResult.InstalledDynamic("2026.12.1"));

        section.quarantineCopiesButton.doClick();

        waitForCondition(() -> section.getStatusLabel().getText().contains("越界拒绝"));
        assertTrue(section.quarantineCopiesButton.isEnabled());
    }

    public void testRenderInstalledExplainsWhyRestartWhenCopiesQuarantined() throws Exception {
        // T-MultiCopy T3+：本次自动隔离过副本 → 状态行必须说清「为什么还要重启一次」，
        // 而不是只留一句笼统的「重启 IDE 后生效」（真机 17:30 平台内存仍持副本登记）。
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(
            new UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null)));
        section.renderInstall(new PluginUpdateRunner.InstallResult.InstalledRestartRequired(2));

        assertEquals(UpdateSection.State.Installed, section.getState());
        String text = section.getStatusLabel().getText();
        assertTrue("仍要保留基础文案", text.startsWith(MpSqlVisualizerBundle.message("settings.update.installed")));
        assertTrue(
            "隔离过副本时必须追加解释（含份数），实际: " + text,
            text.contains(MpSqlVisualizerBundle.message("settings.update.installed.quarantineHint", 2)));
        assertFalse("解释里不该出现未渲染的占位符: " + text, text.contains("{0}"));
    }

    // ---------------- 轮询辅助（master waitForCondition / waitForLocalStatus* 对应形态） ----------------

    private void waitForCondition(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 8000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents();
            Thread.sleep(20);
        }
        assertTrue("等待条件超时", condition.getAsBoolean());
    }

    private void waitForLocalStatusContains(String needle) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 8000;
        while (!section.localDirStatusLabel.getText().contains(needle)
                && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents();
            Thread.sleep(20);
        }
        assertTrue(
            "状态行应包含「" + needle + "」，实际=「" + section.localDirStatusLabel.getText() + "」",
            section.localDirStatusLabel.getText().contains(needle));
    }

    private void waitForLocalStatus(String expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 8000;
        while (!section.localDirStatusLabel.getText().equals(expected)
                && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents();
            Thread.sleep(20);
        }
        assertEquals(expected, section.localDirStatusLabel.getText());
    }

    private static void deleteRecursively(java.io.File file) {
        java.io.File[] children = file.listFiles();
        if (children != null) {
            for (java.io.File c : children) deleteRecursively(c);
        }
        file.delete();
    }
}
