package cn.song.mybatisplus.visualizer.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * 正式版 Marketplace 安装路由单测（T-UpdateMarketplaceViaIde L3 + T-MarketplaceHotUpdate L3）。
 *
 * 只覆盖**可注入 seam + 纯函数**：路由判定表驱动、T1 未命中 → T2 回退、T2 抛 `LinkageError` 时
 * 只记日志不外抛（T-MarketplaceProblems 起打开插件页只剩一个入口）、以及 T-MarketplaceHotUpdate
 * 的热装路由（HOT / RESTART / 失败走 onError / 能力面不可用 / downloader 两条取法）。真实平台调用
 * （`StandalonePluginUpdateChecker` / `PluginManagerConfigurableService` / `PluginDownloader`）
 * 留 runIde 沙盒真机验收（L4）；这里注入 fake，绝不触平台。
 */
class IdePluginMarketplaceRouteTest {

    @Before
    fun setUp() {
        IdePluginMarketplaceRoute.resetForTest()
    }

    @After
    fun tearDown() {
        IdePluginMarketplaceRoute.resetForTest()
    }

    private fun marketplaceManifest() = UpdateManifest(
        "2026.12.12",
        "https://downloads.marketplace.jetbrains.com/files/33633/x.zip",
        null, null, null,
        ManifestSource.MARKETPLACE,
    )

    // ---------------- 路由纯函数（表驱动） ----------------

    @Test
    fun routeForGiteeIsDirectInstall() {
        assertEquals(
            IdePluginMarketplaceRoute.InstallRoute.DirectInstall,
            IdePluginMarketplaceRoute.routeFor(ManifestSource.GITEE),
        )
    }

    @Test
    fun routeForMarketplaceIsIdePluginManager() {
        assertEquals(
            IdePluginMarketplaceRoute.InstallRoute.IdePluginManager,
            IdePluginMarketplaceRoute.routeFor(ManifestSource.MARKETPLACE),
        )
    }

    @Test
    fun routeForCoversEverySource() {
        // 表驱动：每个来源都有明确路由，且两条路由互不相同（防止将来加来源时静默落到同一支）
        val table = listOf(
            ManifestSource.GITEE to IdePluginMarketplaceRoute.InstallRoute.DirectInstall,
            ManifestSource.MARKETPLACE to IdePluginMarketplaceRoute.InstallRoute.IdePluginManager,
        )
        assertEquals(ManifestSource.values().toSet(), table.map { it.first }.toSet())
        for ((source, expected) in table) {
            assertEquals("来源 $source 的路由不符", expected, IdePluginMarketplaceRoute.routeFor(source))
        }
        assertEquals(2, table.map { it.second }.toSet().size)
    }

    // ---------------- 三级兜底链（注入 fake，不触平台） ----------------

    @Test
    fun routeGoesThroughRouteInstallerSeam() {
        var routed = 0
        IdePluginMarketplaceRoute.routeInstaller = { _, _ -> routed++ }
        IdePluginMarketplaceRoute.route(null, marketplaceManifest())
        assertEquals("route() 必须经 routeInstaller seam（通知/设置页共用入口）", 1, routed)
    }

    @Test
    fun directTriggerMissFallsBackToPluginPage() {
        val opened = mutableListOf<String>()
        // T1 未命中（版本不符 / 已是最新 / 失败）→ 回调 onFallback
        IdePluginMarketplaceRoute.directTrigger = { _, _, onFallback -> onFallback() }
        IdePluginMarketplaceRoute.pluginPageOpener = { opened += "pluginPage" }
        IdePluginMarketplaceRoute.route(null, marketplaceManifest())
        assertEquals(listOf("pluginPage"), opened)
    }

    @Test
    fun pluginPageLinkageErrorIsSwallowedWithoutSecondEntry() {
        // 打开插件页只剩一个入口（公开接口 PluginManagerConfigurableService）：LinkageError 只记日志，
        // 不再有第二级兜底可降，也绝不能把异常抛回通知动作 / 设置页按钮的调用方。
        var calls = 0
        IdePluginMarketplaceRoute.directTrigger = { _, _, onFallback -> onFallback() }
        IdePluginMarketplaceRoute.pluginPageOpener = {
            calls++
            throw LinkageError("showPluginConfigurableAndEnable removed")
        }
        IdePluginMarketplaceRoute.route(null, marketplaceManifest())
        assertEquals("LinkageError 后不得重试第二入口", 1, calls)
    }

    @Test
    fun directTriggerSuccessDoesNotOpenPluginPage() {
        // T1 命中并安装成功时不得再打开插件页（避免「装完又弹设置页」）
        val opened = mutableListOf<String>()
        IdePluginMarketplaceRoute.directTrigger = { _, _, _ -> /* 命中：不回退 */ }
        IdePluginMarketplaceRoute.pluginPageOpener = { opened += "pluginPage" }
        IdePluginMarketplaceRoute.route(null, marketplaceManifest())
        assertEquals(emptyList<String>(), opened)
    }

    // ---------------- 热装路由（T-MarketplaceHotUpdate 方案 A） ----------------

    /** 记录型回调：断言「哪个分支把什么结果交回给 UI」。 */
    private class RecordingCallbacks {
        val outcomes = mutableListOf<IdePluginMarketplaceRoute.InstallOutcome>()
        val cancels = mutableListOf<String>()
        val errors = mutableListOf<String>()

        val callbacks = IdePluginMarketplaceRoute.InstallCallbacks(
            onSuccess = { outcomes += it },
            onCancel = { cancels += "cancel" },
            onError = { errors += "error" },
        )
    }

    @Test
    fun hotInstallTakesDynamicPathAndSkipsPlatformRestartInstall() {
        // 方案 A 主路径：命中同版本 Update → 走热装入口 → installDynamically 返回 true → HOT
        val recording = RecordingCallbacks()
        var restartInstalls = 0
        IdePluginMarketplaceRoute.dynamicInstaller = { _, cb, _ ->
            cb.onSuccess(IdePluginMarketplaceRoute.outcomeForDynamicInstall(true))
        }
        IdePluginMarketplaceRoute.onMatchedUpdate(null, recording.callbacks) { restartInstalls++ }
        assertEquals(listOf(IdePluginMarketplaceRoute.InstallOutcome.HOT), recording.outcomes)
        assertEquals("热装成功后不得再调平台 installPluginUpdate（会双装）", 0, restartInstalls)
        assertTrue("热装不得走 onError", recording.errors.isEmpty())
    }

    @Test
    fun hotInstallNotifiesInstalledLiveText() {
        // 通知文案：HOT → installedLive.*（「已立即生效，无需重启」），且不弹插件页
        assertEquals(
            "update.notification.installedLive.title" to "update.notification.installedLive.content",
            IdePluginMarketplaceRoute.successNotificationKeys(IdePluginMarketplaceRoute.InstallOutcome.HOT),
        )
        val opened = mutableListOf<String>()
        IdePluginMarketplaceRoute.pluginPageOpener = { opened += "pluginPage" }
        IdePluginMarketplaceRoute.dynamicInstaller = { _, cb, _ ->
            cb.onSuccess(IdePluginMarketplaceRoute.outcomeForDynamicInstall(true))
        }
        // 真实默认回调走一遍：单测环境取不到 NotificationGroupManager，通知被 runCatching 吞掉，不许抛
        IdePluginMarketplaceRoute.onMatchedUpdate(
            null,
            IdePluginMarketplaceRoute.defaultCallbacks(null, marketplaceManifest().version),
            restartInstaller = {},
        )
        assertEquals("热装成功不得打开插件页", emptyList<String>(), opened)
    }

    @Test
    fun restartOutcomeNotifiesRestartAndNeverDoubleInstalls() {
        // installDynamically 返回 false ⇒ 平台内部已回退 install()（已装需重启）：
        // 走 installed.* 重启文案，且**不许**再调 installPluginUpdate（会双装）
        val recording = RecordingCallbacks()
        var restartInstalls = 0
        IdePluginMarketplaceRoute.dynamicInstaller = { _, cb, _ ->
            cb.onSuccess(IdePluginMarketplaceRoute.outcomeForDynamicInstall(false))
        }
        IdePluginMarketplaceRoute.onMatchedUpdate(null, recording.callbacks) { restartInstalls++ }
        assertEquals(listOf(IdePluginMarketplaceRoute.InstallOutcome.RESTART), recording.outcomes)
        assertEquals("RESTART 分支不得再调 installPluginUpdate（平台已装）", 0, restartInstalls)
        assertEquals(
            "update.notification.installed.title" to "update.notification.installed.content",
            IdePluginMarketplaceRoute.successNotificationKeys(IdePluginMarketplaceRoute.InstallOutcome.RESTART),
        )
    }

    @Test
    fun failedInstallOpensPluginPageViaDefaultCallbacks() {
        // prepareToInstall false / 抛 IOException ⇒ onError ⇒ T2 打开插件页（现状兜底）
        val opened = mutableListOf<String>()
        var restartInstalls = 0
        IdePluginMarketplaceRoute.pluginPageOpener = { opened += "pluginPage" }
        IdePluginMarketplaceRoute.dynamicInstaller = { _, cb, _ -> cb.onError() }
        IdePluginMarketplaceRoute.onMatchedUpdate(
            null,
            IdePluginMarketplaceRoute.defaultCallbacks(null, marketplaceManifest().version),
        ) { restartInstalls++ }
        assertEquals(listOf("pluginPage"), opened)
        assertEquals("失败分支不得回退成平台重启安装（onError 已接 T2）", 0, restartInstalls)
    }

    @Test
    fun unavailablePlatformHotInstallFallsBackToRestartInstall() {
        // 兜底：能力面反射不到（未来代删改）→ 落回 installPluginUpdate（现状重启路径，行为不变）
        val recording = RecordingCallbacks()
        var restartInstalls = 0
        IdePluginMarketplaceRoute.dynamicInstaller = { _, _, restartInstaller -> restartInstaller() }
        IdePluginMarketplaceRoute.onMatchedUpdate(null, recording.callbacks) { restartInstalls++ }
        assertEquals("能力面不可用必须落回平台重启安装", 1, restartInstalls)
        assertTrue("落回后不应自行报成功", recording.outcomes.isEmpty())
        assertTrue("落回不等于失败", recording.errors.isEmpty())
    }

    @Test
    fun outcomeForDynamicInstallMapsPlatformReturnValue() {
        // 平台语义：true = 热替换成功；false = 内部已回退 install()（需重启）
        assertEquals(
            IdePluginMarketplaceRoute.InstallOutcome.HOT,
            IdePluginMarketplaceRoute.outcomeForDynamicInstall(true),
        )
        assertEquals(
            IdePluginMarketplaceRoute.InstallOutcome.RESTART,
            IdePluginMarketplaceRoute.outcomeForDynamicInstall(false),
        )
    }

    @Test
    fun downloaderComesFromUpdateGetterWhenPresent() {
        // 262/263 形态：Update 有 getPluginDownloader() → 直接用它，不新建
        var factoryCalls = 0
        IdePluginMarketplaceRoute.downloaderFactory = { factoryCalls++; "created" }
        val downloader = IdePluginMarketplaceRoute.acquireDownloader(
            FakeUpdateWithDownloader("fromUpdate"),
            "descriptor",
        )
        assertEquals("fromUpdate", downloader)
        assertEquals("有 getter 时不得再走 createDownloader", 0, factoryCalls)
    }

    @Test
    fun downloaderIsCreatedWhenUpdateHasNoGetter() {
        // 243 形态：Update 没有 getPluginDownloader() → 走 createDownloader(descriptor, null, null)
        val seen = mutableListOf<Any?>()
        IdePluginMarketplaceRoute.downloaderFactory = { descriptor ->
            seen += descriptor
            "created"
        }
        val downloader = IdePluginMarketplaceRoute.acquireDownloader(Any(), "descriptor")
        assertEquals("created", downloader)
        assertEquals("createDownloader 必须拿到 update.pluginDescriptor", listOf<Any?>("descriptor"), seen)
    }

    @Test
    fun downloaderCreationFailureYieldsNullSoCallerFallsBack() {
        // createDownloader 抛（描述符不可用 / 平台类缺失）→ 返回 null，由调用方落回 installPluginUpdate
        IdePluginMarketplaceRoute.downloaderFactory = { throw IllegalStateException("no platform class") }
        assertNull(IdePluginMarketplaceRoute.acquireDownloader(Any(), "descriptor"))
    }

    // ---------------- T-MarketplaceHotUpdateHotfix：installDynamically 必须回 EDT ----------------

    @Test
    fun runOnEdtAndWaitDispatchesThroughEdtRunnerSeam() {
        var dispatches = 0
        IdePluginMarketplaceRoute.edtRunner = { block -> dispatches++; block() }
        val value = IdePluginMarketplaceRoute.runOnEdtAndWait { "ok" }
        assertEquals("ok", value)
        assertEquals("runOnEdtAndWait 必须经 edtRunner seam（默认走 EdtDispatch 有界派发）", 1, dispatches)
    }

    @Test
    fun runOnEdtAndWaitFailsWhenBoundedWaitTimesOut() {
        // 有界等待超时（块没在预算内跑完）：显式判失败，交由 startBackgroundInstall 的 catch 分流到
        // callbacks.onError()；绝不在这里重试 installDynamically（平台 false 已是「内部回退过
        // install()」，再调一次会双装）
        IdePluginMarketplaceRoute.edtRunner = { /* 超时：块未被 EDT 执行 */ }
        val thrown = runCatching { IdePluginMarketplaceRoute.runOnEdtAndWait { "never" } }
        assertTrue(
            "EDT 派发超时必须以 IllegalStateException 显式失败（不得静默返回或重试）",
            thrown.exceptionOrNull() is IllegalStateException,
        )
    }

    @Test
    fun runOnEdtAndWaitPropagatesFailure() {
        IdePluginMarketplaceRoute.edtRunner = { block -> block() }
        val thrown = runCatching { IdePluginMarketplaceRoute.runOnEdtAndWait<Unit> { throw IllegalStateException("boom") } }
        assertTrue("EDT 块抛出的异常必须原样抛回调用方（由调用方按 FatalErrors 分流）", thrown.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun routeCheckerRunsPlatformCheckInImmediateBackgroundTask() {
        // 真机 2026.3：点击「立即安装」后 queueUpdateCheck 的 2s Alarm + EDT 调度把首屏拖了几十秒
        // （通知 12:25:39 → 平台 MarketplaceRequests 12:26:52）；改为立即起的 Task.Backgroundable 里直接调 updateCheck
        val src = File("src/main/kotlin/cn/song/mybatisplus/visualizer/update/IdePluginMarketplaceRoute.kt").readText()
        val startIdx = src.indexOf("fun start() {")
        assertTrue("找不到 RouteChecker.start()", startIdx > 0)
        val window = src.substring(startIdx, minOf(src.length, startIdx + 1600))
            .lines().filterNot { it.trim().startsWith("//") }.joinToString("\n")
        assertTrue("start() 必须在 Task.Backgroundable 里跑平台检查", window.contains("Task.Backgroundable"))
        assertTrue("start() 必须直接调 updateCheck（不再走 queueUpdateCheck 的 Alarm 延迟）", window.contains("updateCheck {"))
        assertTrue("start() 不得再调用 queueUpdateCheck", !window.contains("queueUpdateCheck"))
    }

    @Test
    fun installDynamicallyCallSiteIsWrappedInEdtDispatch() {
        // 263 的 PluginDownloader.installDynamically 内部 runWithModalProgressBlocking → 断言 EDT only；
        // 留在后台线程调会抛 "Access is allowed from Event Dispatch Thread (EDT) only"（2026-12-25 真机实测）
        val src = File("src/main/kotlin/cn/song/mybatisplus/visualizer/update/IdePluginMarketplaceRoute.kt").readText()
        val idx = src.indexOf("invokeUnwrapped(installDynamically")
        assertTrue("源码里找不到 installDynamically 调用点", idx > 0)
        val window = src.substring(maxOf(0, idx - 240), idx)
        assertTrue("installDynamically 调用必须包在 runOnEdtAndWait 里", window.contains("runOnEdtAndWait"))
    }
}

/** 262/263 形态的假 `PluginUpdateStatus.Update`：带 `getPluginDownloader()`（不构造平台类型）。 */
private class FakeUpdateWithDownloader(private val downloader: Any) {
    fun getPluginDownloader(): Any = downloader
}
