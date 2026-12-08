package cn.song.mybatisplus.visualizer.config

import cn.song.mybatisplus.visualizer.update.DevUpdateMode
import cn.song.mybatisplus.visualizer.update.LocalPackage
import cn.song.mybatisplus.visualizer.update.LocalUpdateDir
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.CheckResult
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.InstallResult
import cn.song.mybatisplus.visualizer.update.PluginUpdateSourceSync
import cn.song.mybatisplus.visualizer.update.PluginVersion
import cn.song.mybatisplus.visualizer.update.ScanResult
import cn.song.mybatisplus.visualizer.update.UpdateManifest
import cn.song.mybatisplus.visualizer.update.UpdateSourceHosts
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil

/**
 * 设置页更新分区测试（T-M28-03）：
 *  - 初始态（版本行/开关默认开/安装按钮隐藏）
 *  - 状态机渲染（Available/UpToDate/检查失败/安装完成/安装失败——直接调用 render* 驱动，
 *    不触达网络与平台安装；异步任务由 runIde 沙盒端到端验证）
 */
class UpdateSectionTest : BasePlatformTestCase() {

    private lateinit var section: UpdateSection

    /** 窗口宿主（T-M28.1 交互测试）：异步回调按 `isDisplayable` 判活——无宿主组件
     *  displayable=false 会跳过渲染（真实设置页在对话框内无此问题），测试须放入可见窗口。 */
    private lateinit var host: javax.swing.JFrame

    override fun setUp() {
        super.setUp()
        // T-DevUpdateChannel：解锁态是进程级内存态，跨用例会串味——每个用例从「未解锁」起跑
        cn.song.mybatisplus.visualizer.update.DevUpdateMode.resetForTest()
        section = UpdateSection(PluginSettings.getInstance())
        host = javax.swing.JFrame()
        host.contentPane.add(section)
        host.pack()
        host.isVisible = true
    }

    override fun tearDown() {
        DevUpdateMode.resetForTest()
        host.dispose()
        super.tearDown()
    }

    fun testInitialState() {
        // 版本行展示当前插件版本（读自身 META-INF/plugin.xml）
        val expected = MpSqlVisualizerBundle.message("settings.update.currentVersion") +
            ": " + (PluginVersion.current() ?: "—")
        assertEquals(expected, section.versionLabel.text)
        // 抢先体验默认关（稳定版由 Marketplace 推送）
        assertFalse(section.autoCheckCheck.isSelected)
        assertEquals(UpdateSection.State.Idle, section.state)
        // 未检查前：安装按钮隐藏、重启按钮隐藏、状态空白
        assertFalse(section.installButton.isVisible)
        assertFalse(section.restartButton.isVisible)
        assertTrue(section.checkButton.isEnabled)
    }

    fun testRenderAvailable() {
        val manifest = UpdateManifest("2026.8.15", "https://example.com/p.zip", "line1\nline2", null, null)
        section.renderCheck(CheckResult.Available(manifest))

        assertEquals(UpdateSection.State.Available, section.state)
        assertTrue("发现新版后安装按钮应可见", section.installButton.isVisible)
        assertTrue(section.installButton.isEnabled)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.available", "2026.8.15"),
            section.statusLabel.text,
        )
        // 变更日志文本域展示 changeNotes
        assertTrue(section.notesArea.text.contains("line1"))
        assertTrue(section.notesArea.text.contains("line2"))
    }

    fun testRenderUpToDate() {
        section.renderCheck(CheckResult.UpToDate)
        assertEquals(UpdateSection.State.UpToDate, section.state)
        assertEquals(MpSqlVisualizerBundle.message("settings.update.upToDate"), section.statusLabel.text)
        assertFalse(section.installButton.isVisible)
    }

    fun testRenderCheckFailure() {
        section.renderCheck(
            CheckResult.Failure(cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.FailureKind.NETWORK, "network unavailable"),
        )
        assertEquals(UpdateSection.State.Failed, section.state)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.fail.network", "network unavailable"),
            section.statusLabel.text,
        )
        // 失败后可重试
        assertTrue(section.checkButton.isEnabled)
        assertFalse(section.installButton.isVisible)
    }

    // ---------- R62（T-LaneB，V121.3）：三态渲染——404 态给 Marketplace+Gitee 兜底链接 ----------

    fun testRenderChannelMissing_404态_兜底链接可见() {
        section.renderCheck(
            CheckResult.Failure(cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.FailureKind.CHANNEL_MISSING, "HTTP 404"),
        )
        assertEquals(UpdateSection.State.Failed, section.state)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.fail.channel404", "HTTP 404"),
            section.statusLabel.text,
        )
        assertTrue("404 态兜底链接行应可见", section.fallbackLinksContainer.isVisible)
        assertTrue(section.checkButton.isEnabled)
    }

    fun testRenderNetworkFailure_兜底链接不可见() {
        section.renderCheck(
            CheckResult.Failure(cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.FailureKind.NETWORK, "connect timed out"),
        )
        assertEquals(UpdateSection.State.Failed, section.state)
        assertTrue(section.statusLabel.text.isNotEmpty())
        assertFalse("网络态不给兜底链接", section.fallbackLinksContainer.isVisible)
    }

    fun testRenderUpToDate_三态之已最新() {
        section.renderCheck(CheckResult.UpToDate)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.upToDate"),
            section.statusLabel.text,
        )
        assertFalse(section.fallbackLinksContainer.isVisible)
    }

    fun testRenderInstalled() {
        val manifest = UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null)
        section.renderCheck(CheckResult.Available(manifest))
        section.renderInstall(InstallResult.InstalledRestartRequired())

        assertEquals(UpdateSection.State.Installed, section.state)
        assertEquals(MpSqlVisualizerBundle.message("settings.update.installed"), section.statusLabel.text)
        // 重启提示与重启按钮可见；安装/检查按钮不可再操作
        assertTrue(section.restartButton.isVisible)
        assertFalse(section.installButton.isVisible)
        assertFalse(section.checkButton.isEnabled)
    }

    fun testRenderInstalledExplainsWhyRestartWhenCopiesQuarantined() {
        // T-MultiCopy T3+：本次自动隔离过副本 → 状态行必须说清「为什么还要重启一次」，
        // 而不是只留一句笼统的「重启 IDE 后生效」（真机 17:30 平台内存仍持副本登记）。
        val manifest = UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null)
        section.renderCheck(CheckResult.Available(manifest))
        section.renderInstall(InstallResult.InstalledRestartRequired(quarantinedCopies = 2))

        assertEquals(UpdateSection.State.Installed, section.state)
        val text = section.statusLabel.text
        assertTrue("仍要保留基础文案", text.startsWith(MpSqlVisualizerBundle.message("settings.update.installed")))
        assertTrue(
            "隔离过副本时必须追加解释（含份数），实际: $text",
            text.contains(MpSqlVisualizerBundle.message("settings.update.installed.quarantineHint", 2)),
        )
        assertFalse("解释里不该出现未渲染的占位符: $text", text.contains("{0}"))
    }

    fun testRenderInstalledLive() {
        // T-DynUpdate：动态热替换成功 → InstalledLive 态——免重启文案，无重启按钮
        val manifest = UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null)
        section.renderCheck(CheckResult.Available(manifest))
        section.renderInstall(InstallResult.InstalledDynamic("2026.9.11-beta.1"))

        assertEquals(UpdateSection.State.InstalledLive, section.state)
        assertEquals(MpSqlVisualizerBundle.message("settings.update.installedLive"), section.statusLabel.text)
        assertFalse(section.restartButton.isVisible)
        assertFalse(section.installButton.isVisible)
        assertFalse(section.checkButton.isEnabled)
    }

    fun testRenderInstallFailed() {
        val manifest = UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null)
        section.renderCheck(CheckResult.Available(manifest))
        section.renderInstall(InstallResult.Failed("install rejected"))

        assertEquals(UpdateSection.State.Failed, section.state)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.installFailed", "install rejected"),
            section.statusLabel.text,
        )
        assertTrue(section.checkButton.isEnabled)
    }

    fun testAutoCheckFromState() {
        PluginSettings.getInstance().state.autoCheckUpdate = false
        section.resetState()
        assertFalse("开关应跟随配置（取消勾选）", section.autoCheckCheck.isSelected)

        PluginSettings.getInstance().state.autoCheckUpdate = true
        section.resetState()
        assertTrue(section.autoCheckCheck.isSelected)
    }

    fun testLanguageSwitchRefreshesTexts() {
        // updateTexts 由 rebuild 调用：切换语言后按钮文案随 bundle 刷新（同 M19.2 复选框修复模式）
        section.updateTexts()
        assertEquals(MpSqlVisualizerBundle.message("settings.update.check"), section.checkButton.text)
        assertEquals(MpSqlVisualizerBundle.message("settings.update.restartNow"), section.restartButton.text)
    }

    // ---------------- T-M28.1 按钮交互（此前缺失绑定——用户实测点击无反应；盲区补测） ----------------

    fun testButtonsHaveActionListeners() {
        assertTrue("检查更新按钮应绑定事件", section.checkButton.actionListeners.isNotEmpty())
        assertTrue("下载并安装按钮应绑定事件", section.installButton.actionListeners.isNotEmpty())
        assertTrue("重启按钮应绑定事件", section.restartButton.actionListeners.isNotEmpty())
    }

    fun testCheckButtonClickShowsCheckingThenResult() {
        var calls = 0
        section.checkRunner = { calls++; CheckResult.UpToDate }
        section.checkButton.doClick()
        // 瞬态观测同 testInstallButtonClick 的调度竞态（T-CiRelease 20261024 实证：EDT 可能抢在
        // 断言前派发完成回调）：Checking/UpToDate 均为「点击已进入检查流程」的合法观测，
        // 对应文案两可；流程正确性由下方 calls==1 + waitForState(UpToDate) 严格把关。
        if (section.state == UpdateSection.State.Checking) {
            assertEquals(MpSqlVisualizerBundle.message("settings.update.checking"), section.statusLabel.text)
        } else {
            assertEquals(UpdateSection.State.UpToDate, section.state)
        }
        waitForState(UpdateSection.State.UpToDate)
        assertEquals(1, calls)
        assertEquals(MpSqlVisualizerBundle.message("settings.update.upToDate"), section.statusLabel.text)
    }

    fun testInstallButtonClickDownloadsAndInstalls() {
        var calls = 0
        section.installRunner = { _, _ -> calls++; InstallResult.InstalledRestartRequired() }
        section.renderCheck(CheckResult.Available(UpdateManifest("2026.8.15", "https://example.com/p.zip", null, null, null)))
        section.installButton.doClick()
        // 瞬态观测存在调度竞态：EDT 线程可能在本断言前已派发 invokeLater 的 renderInstall
        //（CI 20261024 实测偶发，本机测试线程几乎总赢）。Downloading/Installed 均为「点击已
        // 进入安装流程」的合法观测；流程正确性由下方 calls==1 + waitForState(Installed) 严格把关。
        assertTrue(
            "点击后应立即进入安装流程（Downloading 或已完成 Installed），实际 ${section.state}",
            section.state == UpdateSection.State.Downloading || section.state == UpdateSection.State.Installed,
        )
        waitForState(UpdateSection.State.Installed)
        assertEquals(1, calls)
        assertTrue("安装完成应显示重启按钮", section.restartButton.isVisible)
    }

    fun testRestartButtonClickInvokesRestartAction() {
        var restarts = 0
        section.restartAction = { restarts++ }
        section.renderCheck(CheckResult.Available(UpdateManifest("1.0", "https://x/p.zip", null, null, null)))
        section.renderInstall(InstallResult.InstalledRestartRequired())
        section.restartButton.doClick()
        assertEquals(1, restarts)
    }

    fun testGiteeLinkPresent() {
        // T-M28.4：变更日志关联 Gitee——链接存在且文案走 bundle
        assertEquals(MpSqlVisualizerBundle.message("settings.update.viewOnGitee"), section.giteeLink.text)
    }

    // ------------------------------------------------------------------
    // T-DevUpdateChannel：开发版通道（解锁可见性 / URL 分流 / 渲染保持 / 404 友好化）
    // ------------------------------------------------------------------

    fun testPreviewButtonHiddenByDefault() {
        assertFalse("默认（未解锁）不得露出开发版按钮", section.checkPreviewButton.isVisible)
    }

    fun testPreviewButtonVisibleAfterUnlock() {
        DevUpdateMode.unlock()
        section.updateTexts()
        assertTrue("解锁后应出现开发版按钮", section.checkPreviewButton.isVisible)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.checkPreview"),
            section.checkPreviewButton.text,
        )
    }

    fun testPreviewButtonVisibilitySurvivesUpdateTexts() {
        // P-3 的钉子：语言切换 rebuild 只重建文本，可见性必须按解锁态重算。
        // 模拟 rebuild 的方式：把可见性打回构造默认（false）后再调 updateTexts。
        DevUpdateMode.unlock()
        section.updateTexts()
        assertTrue(section.checkPreviewButton.isVisible)

        section.checkPreviewButton.isVisible = false
        section.updateTexts()
        assertTrue("updateTexts 丢失可见性恢复 → 切语言后按钮消失", section.checkPreviewButton.isVisible)
    }

    fun testPreviewButtonReadsPreviewManifestUrl() {
        DevUpdateMode.unlock()
        section.updateTexts()
        var seen: String? = null
        section.checkRunner = { url -> seen = url; CheckResult.UpToDate }
        section.checkPreviewButton.doClick()
        waitForState(UpdateSection.State.UpToDate)
        assertTrue("开发版按钮必须读预览清单，实际=$seen", seen!!.contains("preview.update.json"))
        assertEquals(UpdateSection.Channel.PREVIEW, section.channel)
        // 状态行标出通道，避免与正式通道读数混淆
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.upToDate") +
                MpSqlVisualizerBundle.message("settings.update.channel.preview"),
            section.statusLabel.text,
        )
    }

    fun testStableButtonStillReadsStableManifestUrl() {
        // 回归：正式按钮一字不变（分流不得污染正式通道）
        var seen: String? = null
        section.checkRunner = { url -> seen = url; CheckResult.UpToDate }
        section.checkButton.doClick()
        waitForState(UpdateSection.State.UpToDate)
        assertTrue("正式按钮应读 update/update.json，实际=$seen", seen!!.endsWith("update/update.json"))
        assertFalse(seen!!.contains("preview.update.json"))
        assertEquals(UpdateSection.Channel.STABLE, section.channel)
        assertEquals(MpSqlVisualizerBundle.message("settings.update.upToDate"), section.statusLabel.text)
    }

    fun testInstallNotPublishedShowsFriendlyTextAndLinks() {
        // 404 友好化：不渲染异常原文，给「还没发布」+ 发布页链接
        val manifest = UpdateManifest("2026.11.6-beta.3", "https://example.com/missing.zip", null, null, null)
        section.renderCheck(CheckResult.Available(manifest))
        section.renderInstall(InstallResult.NotPublished(404))

        assertEquals(UpdateSection.State.Failed, section.state)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.notPublished"),
            section.statusLabel.text,
        )
        assertFalse(
            "状态行不得出现异常/状态码原文：${section.statusLabel.text}",
            section.statusLabel.text.contains("HttpStatusException") ||
                section.statusLabel.text.contains("Not Found for url"),
        )
        assertFalse(
            "不得渲染通用「更新失败」文案",
            section.statusLabel.text.startsWith(MpSqlVisualizerBundle.message("settings.update.installFailed", "").trimEnd()),
        )
        assertTrue("404 态应给发布页兜底链接", section.fallbackLinksContainer.isVisible)
        // 重试路径仍可用
        assertTrue(section.checkButton.isEnabled)
    }

    fun testInstallFailed500StillShowsFailure() {
        // 反扩散：500/IO 等其余失败仍是 Failed（普通「更新失败」文案、不显示兜底链接）
        val manifest = UpdateManifest("2026.11.6-beta.3", "https://example.com/missing.zip", null, null, null)
        section.renderCheck(CheckResult.Available(manifest))
        section.renderInstall(InstallResult.Failed("HTTP 500"))

        assertEquals(UpdateSection.State.Failed, section.state)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.installFailed", "HTTP 500"),
            section.statusLabel.text,
        )
        assertFalse("普通安装失败不给兜底链接", section.fallbackLinksContainer.isVisible)
    }

    // ------------------------------------------------------------------
    // T-LocalUpdateDir：本地目录通道（渲染 / 分流 / 状态行 / 远端回归）
    // ------------------------------------------------------------------

    private fun localPkg(version: String = "2026.11.12"): LocalPackage =
        LocalPackage(version, java.nio.file.Path.of("unused.zip"), "unused.zip", 1, 1, null)

    fun testLocalCheckAvailableRendersAndArmsInstall() {
        section.localScanRunner = { ScanResult.Available(localPkg(), total = 1, skipped = 0) }
        section.localCheckButton.doClick()
        waitForState(UpdateSection.State.Available)
        assertEquals(UpdateSection.Channel.LOCAL, section.channel)
        assertEquals("2026.11.12", section.pendingLocalPackage?.version)
        // 状态行带「（本地目录）」后缀；日志区显示本地包详情（无 Gitee 链接）
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.available", "2026.11.12") +
                MpSqlVisualizerBundle.message("settings.update.channel.local"),
            section.statusLabel.text,
        )
        assertTrue(section.installButton.isVisible && section.installButton.isEnabled)
        assertFalse("本地通道不显示 Gitee 链接", section.giteeLink.isVisible)
    }

    fun testLocalInstallBranchGoesToLocalRunner() {
        var localCalls = 0
        var remoteCalls = 0
        section.localScanRunner = { ScanResult.Available(localPkg(), total = 1, skipped = 0) }
        section.localInstallRunner = { _, _ -> localCalls++; InstallResult.InstalledDynamic("2026.11.12") }
        section.installRunner = { _, _ -> remoteCalls++; InstallResult.InstalledRestartRequired() }
        section.localCheckButton.doClick()
        waitForState(UpdateSection.State.Available)
        section.installButton.doClick()
        waitForState(UpdateSection.State.InstalledLive)
        assertEquals("本地通道必须走 localInstallRunner", 1, localCalls)
        assertEquals("本地通道不得走下载链", 0, remoteCalls)
        // InstalledLive 态：安装按钮隐藏（与远端热生效态同渲染）、重启按钮也不出现
        assertFalse(section.installButton.isVisible)
        assertFalse(section.restartButton.isVisible)
    }

    fun testLocalDirInvalidShowsReasonAndNoInstall() {
        section.localScanRunner = { ScanResult.DirInvalid(LocalUpdateDir.DirCheck.NotFound) }
        section.localCheckButton.doClick()
        waitForState(UpdateSection.State.Failed)
        assertEquals(
            MpSqlVisualizerBundle.message(
                "settings.update.checkFailed",
                MpSqlVisualizerBundle.message("settings.update.local.notFound"),
            ) + MpSqlVisualizerBundle.message("settings.update.channel.local"),
            section.statusLabel.text,
        )
        assertFalse(section.installButton.isVisible)
    }

    fun testLocalNoValidPackageShowsSkipCount() {
        section.localScanRunner = {
            ScanResult.NoValidPackage(java.nio.file.Path.of("d"), skipped = 2, skippedSamples = listOf("x"), truncated = false)
        }
        section.localCheckButton.doClick()
        waitForState(UpdateSection.State.Failed)
        assertEquals(
            MpSqlVisualizerBundle.message(
                "settings.update.checkFailed",
                MpSqlVisualizerBundle.message("settings.update.local.noValid", 2),
            ) + MpSqlVisualizerBundle.message("settings.update.channel.local"),
            section.statusLabel.text,
        )
    }

    fun testLocalUpToDateSuffixAndNoInstall() {
        section.localScanRunner = { ScanResult.UpToDate(localPkg("2026.11.11"), total = 1, skipped = 0) }
        section.localCheckButton.doClick()
        waitForState(UpdateSection.State.UpToDate)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.upToDate") +
                MpSqlVisualizerBundle.message("settings.update.channel.local"),
            section.statusLabel.text,
        )
        assertFalse(section.installButton.isVisible)
    }

    fun testLocalDirStatusRowRendersScanResult() {
        section.renderLocalDirStatus(ScanResult.Available(localPkg(), total = 3, skipped = 1))
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.ready", 3, "2026.11.12"),
            section.localDirStatusLabel.text,
        )
        section.renderLocalDirStatus(ScanResult.DirInvalid(LocalUpdateDir.DirCheck.InsidePluginsDir))
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.insidePluginsDir"),
            section.localDirStatusLabel.text,
        )
        section.renderLocalDirStatus(ScanResult.Disabled)
        assertEquals(MpSqlVisualizerBundle.message("settings.update.local.disabled"), section.localDirStatusLabel.text)
    }

    fun testLocalStatusSurvivesUpdateTexts() {
        // P-3 钉子同源：语言切换 rebuild 只重建文本，状态行必须按最近读数重渲染（不丢状态）
        section.renderLocalDirStatus(ScanResult.UpToDate(localPkg("2026.11.11"), total = 2, skipped = 0))
        section.updateTexts()
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.ready.upToDate", 2, "2026.11.11"),
            section.localDirStatusLabel.text,
        )
    }

    fun testRemoteChannelUnpollutedAfterLocal() {
        // 回归：本地通道用过一次后，正式通道读数与后缀不受污染
        section.localScanRunner = { ScanResult.UpToDate(localPkg(), total = 1, skipped = 0) }
        section.localCheckButton.doClick()
        waitForState(UpdateSection.State.UpToDate)
        section.checkRunner = { CheckResult.UpToDate }
        section.checkButton.doClick()
        waitForState(UpdateSection.State.UpToDate)
        assertEquals(UpdateSection.Channel.STABLE, section.channel)
        assertEquals(MpSqlVisualizerBundle.message("settings.update.upToDate"), section.statusLabel.text)
    }

    // ------------------------------------------------------------------
    // T-LocalUpdateDir 真机反馈（2026-11-12）：输入路径后状态行不刷新 / 点「打开」无反应
    // ------------------------------------------------------------------

    /**
     * 输入后防抖校验必须把状态行刷成实际读数（真机症状：填了路径，状态行仍停在
     * 「未设置（此项关闭）」——说明输入后的扫描没跑到或结果没回渲染）。
     */
    fun testLocalDirTypingRefreshesStatusRow() {
        val dir = createTempDir("mpvs-ui-status-")
        try {
            // 用明确高于当前插件的版本，读数走 Available 文案（不受当前版本号变化影响）
            writeFakePluginZip(dir, "2099.1.1")
            section.localDirField.text = dir.absolutePath
            waitForLocalStatus(MpSqlVisualizerBundle.message("settings.update.local.ready", 1, "2099.1.1"))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** 点「打开」必须真的调用打开 seam（真机症状：点按钮毫无反应）。 */
    fun testOpenLocalDirInvokesOpener() {
        val dir = createTempDir("mpvs-ui-open-")
        try {
            writeFakePluginZip(dir, "2099.1.1")
            val opened = mutableListOf<java.nio.file.Path>()
            section.localDirectoryOpener = { opened.add(it) }
            section.localDirField.text = dir.absolutePath
            // 防抖校验与点击存在竞态：先等一次校验落地，再点开
            waitForLocalStatusContains("已找到")
            section.openLocalDirButton.doClick()
            assertEquals("打开按钮必须调用 seam", 1, opened.size)
            assertEquals(dir.toPath().toAbsolutePath().normalize(), opened.single())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** 路径非法时点「打开」不调 seam，且状态行给出原因（不静默、不弹窗）。 */
    fun testOpenLocalDirOnInvalidPathShowsReason() {
        var opened = 0
        section.localDirectoryOpener = { opened++ }
        section.localDirField.text = "not-an-absolute-path"
        section.openLocalDirButton.doClick()
        assertEquals("非法路径不得打开", 0, opened)
        assertEquals(
            MpSqlVisualizerBundle.message("settings.update.local.relative"),
            section.localDirStatusLabel.text,
        )
    }

    // ------------------------------------------------------------------
    // T-LocalDirPersist：写穿持久化（合法目录/删空即存，错误态不存）
    // ------------------------------------------------------------------

    private fun writeThroughValidDir(): java.io.File {
        val dir = createTempDir("mpvs-persist-")
        writeFakePluginZip(dir, "2099.1.1")
        section.localDirField.text = dir.absolutePath
        waitForLocalStatusContains("已找到")
        return dir
    }

    /** 合法目录：防抖校验落地后必须已写穿 state（不依赖 OK/Apply），且字段回填归一值。 */
    fun testLocalDirWriteThroughOnValidDir() {
        val settings = PluginSettings.getInstance()
        val old = settings.state.localUpdateDir
        try {
            settings.state.localUpdateDir = ""
            section.resetState()
            val dir = writeThroughValidDir()
            val normalized = dir.toPath().toAbsolutePath().normalize().toString()
            assertEquals("合法目录必须写穿 state", normalized, settings.state.localUpdateDir)
            assertEquals("输入框应回填归一值（isModified 随之归零）", normalized, section.localDirField.text)
        } finally {
            settings.state.localUpdateDir = old
            section.disposeUiResources()
        }
    }

    /** 删空输入框＝显式关闭：Disabled 态允许写穿空值（D-4）。 */
    fun testLocalDirWriteThroughOnDisabled() {
        val settings = PluginSettings.getInstance()
        val old = settings.state.localUpdateDir
        try {
            settings.state.localUpdateDir = ""
            section.resetState()
            writeThroughValidDir()
            section.localDirField.text = ""
            waitForLocalStatus(MpSqlVisualizerBundle.message("settings.update.local.disabled"))
            assertEquals("删空应写穿空值（显式关闭被记住）", "", settings.state.localUpdateDir)
        } finally {
            settings.state.localUpdateDir = old
            section.disposeUiResources()
        }
    }

    /** 错误态不写穿：已有合法值不被中间错误路径覆盖（D-2）。 */
    fun testLocalDirErrorStateNotWriteThrough() {
        val settings = PluginSettings.getInstance()
        val old = settings.state.localUpdateDir
        try {
            settings.state.localUpdateDir = ""
            section.resetState()
            val dir = writeThroughValidDir()
            val persisted = settings.state.localUpdateDir
            section.localDirField.text = "not-an-absolute-path"
            waitForLocalStatus(MpSqlVisualizerBundle.message("settings.update.local.relative"))
            assertEquals("错误态不得覆盖已写穿的合法值", persisted, settings.state.localUpdateDir)
            assertEquals("已写穿的合法值不受影响", dir.toPath().toAbsolutePath().normalize().toString(), persisted)
        } finally {
            settings.state.localUpdateDir = old
            section.disposeUiResources()
        }
    }

    // ------------------------------------------------------------------
    // T-UpdateSource T4：更新来源行（如实显示平台记账）+ 一键修复
    // ------------------------------------------------------------------

    private fun sourceText(value: String): String =
        MpSqlVisualizerBundle.message("settings.update.source") + ": " + value

    fun testSourceRowShowsRegisteredHost() {
        section.currentSourceHost = { PluginUpdateSourceSync.MARKETPLACE_HOST }
        section.refreshUpdateSource()
        assertEquals(
            "已登记时如实显示平台记账的 host（与 pluginUpdateSources.xml 条目一致）",
            sourceText(PluginUpdateSourceSync.MARKETPLACE_HOST),
            section.sourceLabel.text,
        )
        assertFalse("已登记就不给「修复来源」按钮", section.fixSourceButton.isVisible)
    }

    fun testSourceRowShowsMissingWithFixButton() {
        section.currentSourceHost = { null }
        section.refreshUpdateSource()
        assertEquals(
            "未登记时显示「未登记」而不是空行",
            sourceText(MpSqlVisualizerBundle.message("settings.update.source.missing")),
            section.sourceLabel.text,
        )
        assertTrue("未登记时必须给一键修复入口", section.fixSourceButton.isVisible)
        assertTrue(section.fixSourceButton.isEnabled)
    }

    fun testSourceRowExplainsUnsupportedPlatform() {
        // 2026-12-08 沙盒真机（243）：平台没有 PluginUpdateSourceService，点「修复来源」不会有变化。
        // 必须把「为什么没变化」写在行上，否则按钮看起来是坏的。
        section.currentSourceHost = { null }
        section.renderUpdateSource(PluginUpdateSourceSync.Outcome.Unavailable)
        assertTrue(
            "服务缺失时必须给出「当前 IDE 不支持」的说明（实得：${section.sourceLabel.text}）",
            section.sourceLabel.text.contains(
                MpSqlVisualizerBundle.message("settings.update.source.unsupported"),
            ),
        )
        assertTrue("不支持时修复按钮仍在（用户可重试/升级 IDE）", section.fixSourceButton.isVisible)
    }

    fun testSourceRowSurvivesUpdateTexts() {
        // P-3 钉子同源：rebuild 只重建文本，来源行按最近读数重渲染，且不重打平台服务
        section.currentSourceHost = { UpdateSourceHosts.REPO_URL }
        section.refreshUpdateSource()
        section.currentSourceHost = { null }
        section.updateTexts()
        assertEquals(
            "语言切换不得把来源行打回未登记（缓存重渲染）",
            sourceText(UpdateSourceHosts.REPO_URL),
            section.sourceLabel.text,
        )
    }

    fun testFixSourceButtonAppliesRepoHostWhenReachable() {
        section.currentSourceHost = { null }
        section.refreshUpdateSource()
        val probed = ArrayList<String>()
        val applied = ArrayList<String?>()
        section.sourceReachability = { url -> probed += url; true }
        section.sourceFixer = { host ->
            applied += host
            PluginUpdateSourceSync.Outcome.Applied(host ?: PluginUpdateSourceSync.MARKETPLACE_HOST)
        }
        section.fixSourceButton.doClick()
        waitForSourceText(sourceText(UpdateSourceHosts.REPO_URL))
        assertEquals("修复前必须预检自定义仓库地址", listOf(UpdateSourceHosts.REPO_URL), probed)
        assertEquals("可达 → 写自定义仓库 host", listOf<String?>(UpdateSourceHosts.REPO_URL), applied)
        assertFalse("修复成功后按钮收起", section.fixSourceButton.isVisible)
    }

    fun testFixSourceButtonFallsBackToMarketplaceWhenUnreachable() {
        section.currentSourceHost = { null }
        section.refreshUpdateSource()
        val applied = ArrayList<String?>()
        section.sourceReachability = { false }
        section.sourceFixer = { host ->
            applied += host
            PluginUpdateSourceSync.Outcome.Applied(host ?: PluginUpdateSourceSync.MARKETPLACE_HOST)
        }
        section.fixSourceButton.doClick()
        waitForSourceText(sourceText(PluginUpdateSourceSync.MARKETPLACE_HOST))
        assertEquals("不可达 → 回落 Marketplace（decideHost(null) 语义）", listOf<String?>(null), applied)
    }

    fun testFixSourceFailureKeepsRowMissing() {
        section.currentSourceHost = { null }
        section.refreshUpdateSource()
        section.sourceReachability = { false }
        section.sourceFixer = { PluginUpdateSourceSync.Outcome.Failed("denied by policy") }
        section.fixSourceButton.doClick()
        // 写失败后记账仍是空的：如实停在「未登记」，按钮重新可用（可重试）
        waitForCondition { section.fixSourceButton.isEnabled }
        assertEquals(
            sourceText(MpSqlVisualizerBundle.message("settings.update.source.missing")),
            section.sourceLabel.text,
        )
        assertTrue("失败后必须能重试", section.fixSourceButton.isVisible)
    }

    // ------------------------------------------------------------------
    // T-MultiCopy T3：副本表 + 一键隔离并重试
    // ------------------------------------------------------------------

    /** 造一份「被拦下」的安装结果，装载到 BlockedByCopies 态。 */
    private fun armBlockedByCopies(dirs: List<String>): Unit {
        section.renderCheck(
            CheckResult.Available(UpdateManifest("2026.12.1", "https://example.com/p.zip", null, null, null)),
        )
        section.renderInstall(InstallResult.BlockedByCopies(dirs))
    }

    /** ① 渲染出副本目录（≥2 条）+ 标题含份数 + 按钮可见可点。 */
    fun testBlockedByCopies渲染副本目录至少两条() {
        val dirs = listOf(
            "/plugins/mybatis-plus-sql-visualizer",
            "/plugins/.backup-mybatis-beta1-20261205",
            "/plugins/.backup-mybatis-beta2-20261207",
        )
        armBlockedByCopies(dirs)

        assertEquals(UpdateSection.State.BlockedByCopies, section.state)
        assertTrue("副本表应可见", section.copiesContainer.isVisible)
        val listText = section.copiesListLabel.text
        for (dir in dirs) {
            assertTrue("副本目录清单应包含 $dir，实际=「$listText」", listText.contains(dir))
        }
        assertTrue(
            "标题应报出副本份数，实际=「${section.copiesTitleLabel.text}」",
            section.copiesTitleLabel.text.contains("3"),
        )
        assertTrue("隔离按钮应可见", section.quarantineCopiesButton.isVisible)
        assertTrue("隔离按钮此时应可点", section.quarantineCopiesButton.isEnabled)
        assertTrue(section.quarantineCopiesButton.actionListeners.isNotEmpty())
        // 状态行不再倒出整串目录（清单在副本表里，一行状态只要份数）
        assertFalse(
            "状态行不该再塞整串目录：${section.statusLabel.text}",
            section.statusLabel.text.contains(".backup-mybatis-beta1-20261205"),
        )
    }

    /** ② 超过 5 条只渲染 5 条，其余折成「等 N 项」。 */
    fun testBlockedByCopies超过五条显示折叠计数() {
        val dirs = (1..8).map { "/plugins/.backup-copy-$it" }
        armBlockedByCopies(dirs)

        val listText = section.copiesListLabel.text
        val shown = dirs.count { listText.contains(it) }
        assertEquals("目录清单最多渲染 5 条，实际=$shown 文本=「$listText」", 5, shown)
        assertTrue("5 条之外要折成「等 3 项」，实际=「$listText」", listText.contains("3"))
        assertFalse("第 6 条起不得出现在清单里", listText.contains("/plugins/.backup-copy-6"))
        // 完整清单仍在 tooltip 里（不丢读数）
        assertEquals(dirs.joinToString("\n"), section.copiesListLabel.toolTipText)
    }

    /** ③ 点「隔离并重试」：隔离 seam 收到被拦下的路径 + 安装 seam 被再调用一次并就地刷新。 */
    fun test隔离并重试_隔离seam收到预期路径且安装seam重跑一次() {
        val formalDir = java.nio.file.Path.of("/plugins/mybatis-plus-sql-visualizer")
        val backupDir = java.nio.file.Path.of("/plugins/.backup-mybatis-beta1-20261205")
        armBlockedByCopies(listOf(formalDir.toString(), backupDir.toString()))

        var detectCalls = 0
        // 体检只认得其中一份（模拟另一份已被用户手动挪走）：假的那份按路径重建
        section.copiesDetector = {
            detectCalls++
            cn.song.mybatisplus.visualizer.update.Copies(
                cn.song.mybatisplus.visualizer.update.PluginCopy(formalDir, formalDir.resolve("lib/plugin.jar"), "2026.11.1"),
                emptyList(),
            )
        }
        val quarantined = ArrayList<List<java.nio.file.Path>>()
        section.copiesQuarantiner = { others ->
            quarantined += others.map { it.dir }
            java.nio.file.Path.of("/config/mpvs-quarantine/20261208-120000")
        }
        var installCalls = 0
        section.installRunner = { _, _ -> installCalls++; InstallResult.InstalledDynamic("2026.12.1") }
        var localCalls = 0
        section.localInstallRunner = { _, _ -> localCalls++; InstallResult.InstalledRestartRequired() }

        section.quarantineCopiesButton.doClick()
        waitForState(UpdateSection.State.InstalledLive)

        assertEquals("隔离前必须重新体检一次", 1, detectCalls)
        assertEquals("隔离 seam 应收到被拦下的两份副本", 1, quarantined.size)
        assertEquals(
            "只隔离被拦下的路径（顺序按 blockedCopyDirs）",
            listOf(formalDir, backupDir),
            quarantined.single(),
        )
        assertEquals("隔离成功后必须自动重跑一次安装", 1, installCalls)
        assertEquals("远端通道不得走本地安装 seam", 0, localCalls)
        assertEquals(
            "新结果就地刷新状态行",
            MpSqlVisualizerBundle.message("settings.update.installedLive"),
            section.statusLabel.text,
        )
        assertFalse("隔离成功后副本表收起", section.copiesContainer.isVisible)
    }

    /** ④ 隔离抛异常：状态行给失败文案，按钮仍可点（不吞异常）。 */
    fun test隔离失败_状态行给出原因且按钮仍可点() {
        armBlockedByCopies(listOf("/plugins/.backup-mybatis-beta1-20261205"))
        section.copiesDetector = { cn.song.mybatisplus.visualizer.update.Copies(null, emptyList()) }
        section.copiesQuarantiner = { throw java.io.IOException("目标卷只读") }
        var installCalls = 0
        section.installRunner = { _, _ -> installCalls++; InstallResult.InstalledDynamic("2026.12.1") }

        section.quarantineCopiesButton.doClick()

        waitForCondition { section.statusLabel.text.contains("目标卷只读") }
        assertTrue(
            "失败原因必须出现在状态行：${section.statusLabel.text}",
            section.statusLabel.text.contains(MpSqlVisualizerBundle.message("settings.update.installFailed", "目标卷只读")),
        )
        assertEquals("隔离失败不得继续安装", 0, installCalls)
        assertEquals("状态仍停在被拦下（副本还在原地）", UpdateSection.State.BlockedByCopies, section.state)
        assertTrue("失败后按钮必须还能再点", section.quarantineCopiesButton.isEnabled)
        assertTrue("副本表仍在", section.copiesContainer.isVisible)
    }

    /** ④b SecurityException 同口径（不是只有 IOException 才报）。 */
    fun test隔离安全异常_同样给出原因不静默() {
        armBlockedByCopies(listOf("/plugins/.backup-x"))
        section.copiesDetector = { cn.song.mybatisplus.visualizer.update.Copies(null, emptyList()) }
        section.copiesQuarantiner = { throw SecurityException("越界拒绝") }
        section.installRunner = { _, _ -> InstallResult.InstalledDynamic("2026.12.1") }

        section.quarantineCopiesButton.doClick()

        waitForCondition { section.statusLabel.text.contains("越界拒绝") }
        assertTrue(section.quarantineCopiesButton.isEnabled)
    }

    private fun waitForSourceText(expected: String) {
        val deadline = System.currentTimeMillis() + 8_000
        while (section.sourceLabel.text != expected && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents()
            Thread.sleep(20)
        }
        assertEquals(expected, section.sourceLabel.text)
    }

    private fun waitForCondition(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 8_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents()
            Thread.sleep(20)
        }
        assertTrue("等待条件超时", condition())
    }

    private fun waitForLocalStatusContains(needle: String) {
        val deadline = System.currentTimeMillis() + 8_000
        while (!section.localDirStatusLabel.text.contains(needle) && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents()
            Thread.sleep(20)
        }
        assertTrue(
            "状态行应包含「$needle」，实际=「${section.localDirStatusLabel.text}」",
            section.localDirStatusLabel.text.contains(needle),
        )
    }

    private fun waitForLocalStatus(expected: String) {
        val deadline = System.currentTimeMillis() + 8_000
        while (section.localDirStatusLabel.text != expected && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents()
            Thread.sleep(20)
        }
        assertEquals(expected, section.localDirStatusLabel.text)
    }

    private fun createTempDir(prefix: String): java.io.File =
        java.nio.file.Files.createTempDirectory(prefix).toFile()

    /** 造一个标准 IPGP 布局假安装包（顶层插件目录 + lib 内嵌 plugin.xml）。 */
    private fun writeFakePluginZip(dir: java.io.File, version: String) {
        val xml = """
            <idea-plugin>
                <id>${cn.song.mybatisplus.visualizer.update.UpdateSource.PLUGIN_ID}</id>
                <version>$version</version>
            </idea-plugin>
        """.trimIndent()
        val jarBytes = java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { jar ->
                jar.putNextEntry(java.util.zip.ZipEntry("META-INF/plugin.xml"))
                jar.write(xml.toByteArray())
                jar.closeEntry()
            }
        }.toByteArray()
        java.util.zip.ZipOutputStream(java.io.FileOutputStream(java.io.File(dir, "pkg-$version.zip"))).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("mybatis-plus-sql-visualizer/lib/plugin.jar"))
            zip.write(jarBytes)
            zip.closeEntry()
        }
    }

    /** 轮询等待状态（EDT 派发 + 短轮询；fake seam 立即完成，正常一轮即达）。 */
    private fun waitForState(target: UpdateSection.State) {
        val deadline = System.currentTimeMillis() + 10_000
        while (section.state != target && System.currentTimeMillis() < deadline) {
            UIUtil.dispatchAllInvocationEvents()
            Thread.sleep(20)
        }
        assertEquals(target, section.state)
    }
}
