package cn.song.mybatisplus.visualizer.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * 正式版 Marketplace 安装路由单测（T-UpdateMarketplaceViaIde L3）。
 *
 * 只覆盖**可注入 seam + 纯函数**：路由判定表驱动、T1 未命中 → T2 回退、T2 抛 `LinkageError` 时
 * 只记日志不外抛（T-MarketplaceProblems 起打开插件页只剩一个入口）。真实平台调用
 * （`StandalonePluginUpdateChecker` / `PluginManagerConfigurableService`）留 runIde 沙盒真机验收
 * （L4）；这里注入 fake，绝不触平台。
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
}
