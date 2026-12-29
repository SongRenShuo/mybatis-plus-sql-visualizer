package cn.song.mybatisplus.visualizer.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-UpdateCheckPerf 用例（D338）：检查更新双源探测耗时收口。
 *
 * 覆盖四组：
 * 1. **Gitee 优先短路**（#1）：清单 `Available` ⇒ `probe` **不被调用**，展示 Gitee 版本与 Gitee 包地址；
 * 2. **双源兜底不被破坏**：清单 `UpToDate` + 市场更高 ⇒ 仍探测并合并且市场胜出（保住「正式版已发、
 *    清单落后、市场更高」这一档）；清单 `Failure` ⇒ 不探测；
 * 3. **探测分档**（#4）：`size=5` 首页有可兼容条目 ⇒ 只打一次；首页全不兼容 ⇒ 补打 `size=20` 兜底；
 * 4. **超时收紧口径**（#3）：清单 5s/8s、探测 read 3s / 总预算 4s / 首选页 5。
 *
 * 全部注入 seam，**不触网、不启平台应用**（同 `MarketplaceUpdateProbeTest` 口径）。
 */
class PluginUpdateRunnerCheckPerfTest {

    // ------------------------------------------------------------------
    // 1. Gitee 优先短路（#1）
    // ------------------------------------------------------------------

    @Test
    fun `Gitee已Available时短路_不探测市场且展示Gitee版本`() {
        var probed = 0
        // 市场探针故意给一个比清单更高的版本——若没短路，它会胜出把结果变成市场包；
        // 短路后 probe 连调都不调，结果必是 Gitee 的 2026.12.15-beta.1（Gitee 优先）。
        val market = MarketplaceUpdateProbe.Release(
            version = "2026.12.16",
            downloadUrl = "https://plugins.jetbrains.com/plugin/download?plugin=33633&updateId=999",
            updateId = 999,
            since = "243.0",
            until = null,
        )
        val result = PluginUpdateRunner.check(
            currentVersion = "2026.12.14",
            policy = { UpdateSourcePolicy.MARKETPLACE },
            probeEnabled = { true },
            probe = { probed++; market },
            fetch = {
                UpdateApi.FetchOutcome.Success(
                    """{"version":"2026.12.15-beta.1","downloadUrl":"https://gitee.example/mpvs-2026.12.15-beta.1.zip"}""",
                )
            },
        )
        val available = result as PluginUpdateRunner.CheckResult.Available
        assertEquals("Gitee 优先：展示 Gitee 版本", "2026.12.15-beta.1", available.manifest.version)
        assertEquals(
            "Gitee 优先：下载地址指向 Gitee 包",
            "https://gitee.example/mpvs-2026.12.15-beta.1.zip",
            available.manifest.downloadUrl,
        )
        assertEquals("Gitee 优先：来源仍为 GITEE", ManifestSource.GITEE, available.manifest.source)
        assertEquals("清单已 Available ⇒ 短路：不探测市场", 0, probed)
    }

    // ------------------------------------------------------------------
    // 2. 双源兜底（不破坏「正式版已发、清单落后、市场更高」）
    // ------------------------------------------------------------------

    @Test
    fun `Gitee无更新时仍探测市场_市场更高则合并胜出`() {
        var probed = 0
        val market = MarketplaceUpdateProbe.Release(
            version = "2026.12.15",
            downloadUrl = "https://plugins.jetbrains.com/plugin/download?plugin=33633&updateId=1234554",
            updateId = 1234554,
            since = "243.0",
            until = null,
        )
        // current=2026.12.13 > 清单 2026.12.12 ⇒ 清单 UpToDate（未给出高于当前的新版）⇒ 仍探测市场
        val result = PluginUpdateRunner.check(
            currentVersion = "2026.12.13",
            policy = { UpdateSourcePolicy.MARKETPLACE },
            probeEnabled = { true },
            probe = { probed++; market },
            fetch = {
                UpdateApi.FetchOutcome.Success(
                    """{"version":"2026.12.12","downloadUrl":"https://gitee.example/mpvs-2026.12.12.zip"}""",
                )
            },
        )
        val available = result as PluginUpdateRunner.CheckResult.Available
        assertEquals("清单已最新（<=当前）时仍探测市场一次", 1, probed)
        assertEquals("市场更高版本胜出", "2026.12.15", available.manifest.version)
        assertEquals("市场胜出载荷标 MARKETPLACE", ManifestSource.MARKETPLACE, available.manifest.source)
    }

    @Test
    fun `Gitee无更新且市场不更高时保持UpToDate`() {
        var probed = 0
        val result = PluginUpdateRunner.check(
            currentVersion = "2026.12.13",
            policy = { UpdateSourcePolicy.MARKETPLACE },
            probeEnabled = { true },
            probe = {
                probed++
                MarketplaceUpdateProbe.Release(
                    version = "2026.12.13",
                    downloadUrl = "https://plugins.jetbrains.com/plugin/download?plugin=33633&updateId=1234554",
                    updateId = 1234554,
                    since = "243.0",
                    until = null,
                )
            },
            fetch = {
                UpdateApi.FetchOutcome.Success(
                    """{"version":"2026.12.12","downloadUrl":"https://gitee.example/mpvs-2026.12.12.zip"}""",
                )
            },
        )
        assertTrue(result is PluginUpdateRunner.CheckResult.UpToDate)
        assertEquals("清单无更新时要探测一次市场", 1, probed)
    }

    @Test
    fun `Gitee失败时不探测市场`() {
        var probed = 0
        val result = PluginUpdateRunner.check(
            currentVersion = "2026.12.13",
            policy = { UpdateSourcePolicy.MARKETPLACE },
            probeEnabled = { true },
            probe = { probed++; null },
            fetch = { UpdateApi.FetchOutcome.HttpError(404) },
        )
        assertEquals(
            PluginUpdateRunner.FailureKind.CHANNEL_MISSING,
            (result as PluginUpdateRunner.CheckResult.Failure).kind,
        )
        assertEquals("清单失败不改写且不探测市场", 0, probed)
    }

    // ------------------------------------------------------------------
    // 3. 探测分档（#4）
    // ------------------------------------------------------------------

    @Test
    fun `探测分档_首页有兼容条目只打size5一次`() {
        val urls = mutableListOf<String>()
        val json =
            """[{"id":222,"version":"2026.12.9","since":"243.0","until":"","channel":"","file":"33633/222/mpvs-2026.12.9.zip"}]"""
        val release = MarketplaceUpdateProbe.probe(
            currentBuild = { 243 },
            fetch = { url -> urls += url; json },
        )
        assertEquals("2026.12.9", release?.version)
        assertEquals(
            "首页有可兼容条目 ⇒ 只打一次 size=5",
            listOf(MarketplaceUpdateProbe.updatesUrl(5)),
            urls,
        )
    }

    @Test
    fun `探测分档_首页全不兼容时补打size20兜底`() {
        val urls = mutableListOf<String>()
        val incompatible =
            """[{"id":333,"version":"2027.1.1","since":"251.0","until":"","channel":"","file":"33633/333/x.zip"}]"""
        val compatible =
            """[{"id":222,"version":"2026.12.9","since":"243.0","until":"","channel":"","file":"33633/222/mpvs-2026.12.9.zip"}]"""
        val release = MarketplaceUpdateProbe.probe(
            currentBuild = { 243 },
            fetch = { url ->
                urls += url
                if (url == MarketplaceUpdateProbe.UPDATES_URL) compatible else incompatible
            },
        )
        assertEquals("补打 size=20 后取到兼容最高版", "2026.12.9", release?.version)
        assertEquals(
            "先 size=5（无兼容）再 size=20（兜底）",
            listOf(MarketplaceUpdateProbe.updatesUrl(5), MarketplaceUpdateProbe.UPDATES_URL),
            urls,
        )
    }

    // ------------------------------------------------------------------
    // 4. 超时收紧口径（#3）
    // ------------------------------------------------------------------

    @Test
    fun `超时收紧口径`() {
        assertEquals("清单 connect 收紧到 5s", 5_000L, UpdateApi.MANIFEST_CONNECT_TIMEOUT_MS.toLong())
        assertEquals("清单 read 收紧到 8s", 8_000L, UpdateApi.MANIFEST_READ_TIMEOUT_MS.toLong())
        assertEquals("探测 read 空闲超时收紧到 3s", 3_000L, MarketplaceUpdateProbe.READ_TIMEOUT_MS.toLong())
        assertEquals("探测总预算 4s（硬上界）", 4_000L, MarketplaceUpdateProbe.TOTAL_BUDGET_MS)
        assertEquals("探测首选页大小 5", 5L, MarketplaceUpdateProbe.PROBE_PAGE_SIZE_PRIMARY.toLong())
        assertEquals(
            "updatesUrl(20) 与既有 UPDATES_URL 逐字一致（防常量漂移）",
            "https://plugins.jetbrains.com/api/plugins/33633/updates?size=20",
            MarketplaceUpdateProbe.updatesUrl(20),
        )
        assertEquals(MarketplaceUpdateProbe.UPDATES_URL, MarketplaceUpdateProbe.updatesUrl(20))
    }
}
