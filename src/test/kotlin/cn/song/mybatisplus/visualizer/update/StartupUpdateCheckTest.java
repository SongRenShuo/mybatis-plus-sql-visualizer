package cn.song.mybatisplus.visualizer.update;

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * 启动自动检查决策单测（T-M28-05）：开关联动 + 单次守卫（纯函数；
 * 通知 UI 与真实检查链路由 runIde 沙盒端到端验证）。
 *
 * <p>T-M28.3/28.6 追加：通知内容纯函数（版本号行 + 变更日志有序列表）。
 * 内测通道改造追加：忽略版本守卫 + 忽略操作纯函数测试。</p>
 */
public class StartupUpdateCheckTest {

    @Test
    public void checkEnabledAndNotCheckedRuns() {
        assertTrue(StartupUpdateCheck.shouldStartupCheck(true, false));
    }

    @Test
    public void checkDisabledSkips() {
        assertFalse(StartupUpdateCheck.shouldStartupCheck(false, false));
        assertFalse(StartupUpdateCheck.shouldStartupCheck(false, true));
    }

    @Test
    public void alreadyCheckedSkips() {
        assertFalse(StartupUpdateCheck.shouldStartupCheck(true, true));
    }

    // ---------------- 通知内容（版本号行 + 变更日志有序列表） ----------------

    @Test
    public void notificationContentShowsVersionLineThenChangeNotes() {
        // 第一行：版本号行；随后：变更日志有序列表
        UpdateManifest manifest = new UpdateManifest(
            "2026.8.22-beta.1",
            "https://example.com/p.zip",
            "v2026.8.22：JPA 预览支持\nSQL 日志捕获\n",
            null, null);
        String content = StartupUpdateCheck.notificationContent(manifest);
        String expectedVersionLine = MpSqlVisualizerBundle.message("update.notification.versionLine", "2026.8.22-beta.1");
        assertTrue("应以版本号行开头", content.startsWith(expectedVersionLine));
        assertTrue("版本号行后应跟 <br>", content.contains(expectedVersionLine + "<br>"));
        assertTrue("应渲染有序列表", content.contains("<ol><li>JPA 预览支持</li><li>SQL 日志捕获</li>"));
        assertTrue("列表应以 </ol> 结尾", content.contains("</ol>"));
    }

    @Test
    public void notificationContentWithNoChangeNotesShowsVersionLineWithoutLink() {
        // 无变更日志时：只显示版本号行（无空 <ol>）；T-DynUpdate：正文不再内嵌 Gitee 链接——
        // Gitee 入口收敛为动作行「查看 Gitee 发布页」按钮，正文内嵌链接与动作行重复（用户实测）
        UpdateManifest manifest = new UpdateManifest("2026.8.22", "https://example.com/p.zip", null, null, null);
        String content = StartupUpdateCheck.notificationContent(manifest);
        String expectedVersionLine = MpSqlVisualizerBundle.message("update.notification.versionLine", "2026.8.22");
        assertTrue("应以版本号行开头", content.startsWith(expectedVersionLine));
        assertFalse("无变更日志时不应渲染空列表", content.contains("<ol>"));
        assertFalse("正文不应再内嵌 Gitee 链接（动作行已有）", content.contains("href="));
    }

    @Test
    public void notificationContentEscapesHtml() {
        UpdateManifest manifest = new UpdateManifest("1.0", "https://x/p.zip", "v1：<if test=\"x & y\">", null, null);
        String content = StartupUpdateCheck.notificationContent(manifest);
        assertTrue("应 HTML 转义", content.contains("&lt;if test=\"x &amp; y\"&gt;"));
    }

    @Test
    public void notificationContentCarriesBetaHintOnlyWhenBetaOnMarketplace() {
        // 评审 M6：内测版 + 平台来源 Marketplace 时，平台可能在后台把它换成正式版。
        // 这句只在这种情况下出现——正式版用户没有「被换成正式版」这回事。
        UpdateManifest manifest = new UpdateManifest("2026.12.10", "https://example.com/p.zip", "v2026.12.10：修复", null, null);
        String hint = MpSqlVisualizerBundle.message("update.notification.betaOnMarketplace");

        assertFalse(
            "默认（非内测版或来源非 Marketplace）不得出现静默升级提示",
            StartupUpdateCheck.notificationContent(manifest).contains(hint));
        String withHint = StartupUpdateCheck.notificationContent(manifest, true);
        assertTrue("内测版 + Marketplace 来源时必须带上静默升级提示", withHint.contains(hint));
        assertTrue("提示应接在正文之后", withHint.endsWith(hint));
    }

    @Test
    public void stripVersionPrefixVariants() {
        assertEquals("功能A", StartupUpdateCheck.stripVersionPrefix("v2026.8.15：功能A"));
        assertEquals("功能A", StartupUpdateCheck.stripVersionPrefix("2026.8.15: 功能A"));
        assertEquals("功能A", StartupUpdateCheck.stripVersionPrefix("功能A"));
        assertEquals("", StartupUpdateCheck.stripVersionPrefix("v2026.8.15："));
    }

    // ---------------- 忽略版本（纯函数全分支覆盖见 VersionIgnoreTest） ----------------
}
