package cn.song.mybatisplus.visualizer.update

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * [UpdateSourceHosts] 用例（T-UpdateSource T3）+ 安装收尾接线的守卫（T2）。
 *
 * 三组覆盖：
 * 1. **登记地址口径**：登记的是 `plugins.xml` 文件本身（lane B 实证平台原样请求、不补路径）；
 * 2. **可达性预检**（[UpdateSourceHosts.reachable]）：可达/非 2xx/异常/空白 host 四态 +
 *    进程内只探测一次（避免每次安装都打网络）+ 默认 3s 超时可覆盖；
 * 3. **T2 接线**（[InstallSourceSyncWiringTest]）：动态热替换与启动脚本两条路径各自的收尾函数
 *    ——成功态「恰好同步一次、参数为预检后的 host」，失败态「一次都不调用」；另有源码静态断言
 *    钉住「成功分支必须调用同步」（防重构把这一行摘掉）。
 *
 * 反向验证锚点：[InstallSourceSyncWiringTest.test成功分支必须调用来源同步]——把
 * `DynamicInstallSupport.doInstall` 成功分支里的 `syncUpdateSource()` 注释掉，本文件恰 1 条转红。
 */
class UpdateSourceHostsTest {

    @Before
    fun setUp() {
        UpdateSourceHosts.resetForTest()
    }

    @After
    fun tearDown() {
        UpdateSourceHosts.resetForTest()
    }

    @Test
    fun `仓库URL登记的是清单文件本身`() {
        // 平台原样请求登记 URL、不自动补 /plugins.xml（lane B 实证）——登记目录等于悬空来源
        assertTrue(
            "应指向 update/plugins.xml：${UpdateSourceHosts.REPO_URL}",
            UpdateSourceHosts.REPO_URL.endsWith("/update/plugins.xml"),
        )
        assertTrue(
            "必须是 HTTPS（Gitee raw）：${UpdateSourceHosts.REPO_URL}",
            UpdateSourceHosts.REPO_URL.startsWith("https://"),
        )
        assertFalse("不得以目录形态登记（平台不补文件名）", UpdateSourceHosts.REPO_URL.endsWith("/"))
    }

    @Test
    fun `可达时返回true且进程内只探测一次`() {
        var calls = 0
        UpdateSourceHosts.probe = { _, _ -> calls++; true }

        assertTrue(UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL))
        assertTrue(UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL))
        assertEquals("同一 host 只打一次网络（每次安装都探测会拖慢安装）", 1, calls)
    }

    @Test
    fun `非2xx判定不可达`() {
        UpdateSourceHosts.probe = { _, _ -> false }
        assertFalse(UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL))
    }

    @Test
    fun `探测异常按不可达收口不外抛`() {
        UpdateSourceHosts.probe = { _, _ -> throw java.net.SocketTimeoutException("timed out") }
        assertFalse("超时/异常一律 false，不外抛（安装收尾不能让网络把安装判失败）", UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL))
    }

    @Test
    fun `空白host不探测直接false`() {
        var calls = 0
        UpdateSourceHosts.probe = { _, _ -> calls++; true }

        assertFalse(UpdateSourceHosts.reachable(null))
        assertFalse(UpdateSourceHosts.reachable(""))
        assertFalse(UpdateSourceHosts.reachable("   "))
        assertEquals("空 host 不是可达仓库，不该白打网络", 0, calls)
    }

    @Test
    fun `默认超时3秒且可覆盖`() {
        val seen = ArrayList<Long>()
        UpdateSourceHosts.probe = { _, timeoutMs -> seen += timeoutMs; true }

        UpdateSourceHosts.reachable("https://example.com/a/plugins.xml")
        UpdateSourceHosts.reachable("https://example.com/b/plugins.xml", 500)
        assertEquals(3000L, UpdateSourceHosts.DEFAULT_TIMEOUT_MS)
        assertEquals(listOf(3000L, 500L), seen)
    }

    @Test
    fun `首尾空白不算另一个host`() {
        var calls = 0
        UpdateSourceHosts.probe = { _, _ -> calls++; true }

        assertTrue(UpdateSourceHosts.reachable("  ${UpdateSourceHosts.REPO_URL}  "))
        assertTrue(UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL))
        assertEquals("归一化后应命中同一份缓存", 1, calls)
    }

    @Test
    fun `非法url经真实实现也不抛`() {
        // 真实 HEAD 实现：畸形 URL 在 URI 解析期就抛，必须被收成 false（不打网络）
        UpdateSourceHosts.resetForTest()
        assertFalse(UpdateSourceHosts.reachable("not-a-url"))
    }
}

/**
 * T2 安装收尾接线守卫：两条安装成功路径的来源同步（`DynamicInstallSupport` / `PlatformPluginInstaller`）。
 *
 * 成功态走**收尾函数**直接驱动（动态热替换与启动脚本的成功分支都要求真实平台服务/可解压的发行包，
 * 单测打不到，见 [DynamicInstallSupport] 类 KDoc）；失败态走真实
 * [DynamicInstallSupport.install] / `PlatformPluginInstaller.installRestartScript`（坏包/不存在的包）
 * ——「一次都不调用」由此断言；「成功分支确实调用了收尾函数」由源码静态断言兜住（成功分支不可达，
 * 否则「接线被摘掉」这条回归在单测里看不见）。
 *
 * T-ChannelBridge T2 之后这里盯的是**新语义**：默认策略（`marketplace`）下入参是 `null`
 *（= `decideHost` 的 Marketplace 语义）且**一次网络都不打**；只有显式 `custom` 策略才走可达性预检，
 * 行为与改动前逐字一致（回滚档）。
 */
class InstallSourceSyncWiringTest : BasePlatformTestCase() {

    private var savedDynamicHook: ((String?) -> PluginUpdateSourceSync.Outcome)? = null
    private var savedRestartHook: ((String?) -> PluginUpdateSourceSync.Outcome)? = null
    private var savedPolicyProperty: String? = null

    override fun setUp() {
        super.setUp()
        savedDynamicHook = DynamicInstallSupport.syncHook
        savedRestartHook = PlatformPluginInstaller.syncHook
        savedPolicyProperty = System.getProperty(UpdateSourcePolicy.POLICY_PROPERTY)
        System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY)
        UpdateSourceHosts.resetForTest()
    }

    override fun tearDown() {
        try {
            savedDynamicHook?.let { DynamicInstallSupport.syncHook = it }
            savedRestartHook?.let { PlatformPluginInstaller.syncHook = it }
            if (savedPolicyProperty == null) {
                System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY)
            } else {
                System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, savedPolicyProperty!!)
            }
            UpdateSourceHosts.resetForTest()
        } finally {
            super.tearDown()
        }
    }

    /** 记录注入 hook 的入参（null = Marketplace 语义 → `decideHost(null)`）。 */
    private fun recordingHook(seen: MutableList<String?>): (String?) -> PluginUpdateSourceSync.Outcome = { host ->
        seen += host
        PluginUpdateSourceSync.Outcome.Applied(host ?: PluginUpdateSourceSync.MARKETPLACE_HOST)
    }

    // ---------- 成功态：默认策略写 Marketplace，且不探测网络 ----------

    fun test动态安装收尾_默认策略写Marketplace且不探测网络() {
        var probes = 0
        UpdateSourceHosts.probe = { _, _ -> probes++; true }
        val seen = ArrayList<String?>()
        DynamicInstallSupport.syncHook = recordingHook(seen)

        val outcome = DynamicInstallSupport.syncUpdateSource()

        assertEquals("默认策略必须写 Marketplace（null = decideHost 的 Marketplace 语义）", listOf<String?>(null), seen)
        assertEquals("默认路径不得发任何网络请求（旧实现每次安装都 HEAD 一次 Gitee）", 0, probes)
        assertEquals(
            PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            outcome,
        )
    }

    fun test重启脚本收尾_默认策略写Marketplace且不探测网络() {
        var probes = 0
        UpdateSourceHosts.probe = { _, _ -> probes++; true }
        val seen = ArrayList<String?>()
        PlatformPluginInstaller.syncHook = recordingHook(seen)

        val outcome = PlatformPluginInstaller.syncUpdateSource()

        assertEquals(listOf<String?>(null), seen)
        assertEquals(0, probes)
        assertEquals(PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), outcome)
    }

    // ---------- 回滚档（custom）：行为与改动前逐字一致 ----------

    fun test动态安装收尾_custom策略可达时写自定义仓库host() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM)
        UpdateSourceHosts.probe = { _, _ -> true }
        val seen = ArrayList<String?>()
        DynamicInstallSupport.syncHook = recordingHook(seen)

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(UpdateSourceHosts.REPO_URL), DynamicInstallSupport.syncUpdateSource())
        assertEquals("custom 档参数仍是预检通过的仓库地址", listOf(UpdateSourceHosts.REPO_URL), seen)
    }

    fun test动态安装收尾_custom策略不可达时回落Marketplace() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM)
        UpdateSourceHosts.probe = { _, _ -> false }
        val seen = ArrayList<String?>()
        DynamicInstallSupport.syncHook = recordingHook(seen)

        assertEquals(
            PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            DynamicInstallSupport.syncUpdateSource(),
        )
        assertEquals("不可达必须回落 Marketplace（decideHost(null) 语义）", listOf<String?>(null), seen)
    }

    fun test重启脚本收尾_custom策略可达时写自定义仓库host() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM)
        UpdateSourceHosts.probe = { _, _ -> true }
        val seen = ArrayList<String?>()
        PlatformPluginInstaller.syncHook = recordingHook(seen)

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(UpdateSourceHosts.REPO_URL), PlatformPluginInstaller.syncUpdateSource())
        assertEquals(listOf(UpdateSourceHosts.REPO_URL), seen)
    }

    fun test重启脚本收尾_custom策略不可达时回落Marketplace() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM)
        UpdateSourceHosts.probe = { _, _ -> false }
        val seen = ArrayList<String?>()
        PlatformPluginInstaller.syncHook = recordingHook(seen)

        assertEquals(
            PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PlatformPluginInstaller.syncUpdateSource(),
        )
        assertEquals(listOf<String?>(null), seen)
    }

    // ---------- 收尾同步不得影响安装返回值 ----------

    fun test同步抛异常也不改变安装收尾返回值() {
        DynamicInstallSupport.syncHook = { throw IllegalStateException("sync boom") }

        val outcome = DynamicInstallSupport.syncUpdateSource()

        assertTrue("hook 抛异常应收成 Failed（不外抛）: $outcome", outcome is PluginUpdateSourceSync.Outcome.Failed)
        assertEquals("sync boom", (outcome as PluginUpdateSourceSync.Outcome.Failed).reason)
    }

    // ---------- 失败态：一次都不调用 ----------

    fun test动态安装失败路径不同步来源() {
        val seen = ArrayList<String?>()
        DynamicInstallSupport.syncHook = recordingHook(seen)
        UpdateSourceHosts.probe = { _, _ -> true }

        val dir = java.nio.file.Files.createTempDirectory("mpvs-wiring-")
        try {
            // 不存在的包：zip 校验失败 → 回退启动脚本 → 持久化也失败（两段失败路径都不许写来源）
            val result = DynamicInstallSupport.install(dir.resolve("not-a-zip.zip"))
            assertTrue("坏包必须判失败（回退链也失败）: $result", result is PluginUpdateRunner.InstallResult.Failed)
            assertTrue("安装失败不得写来源记账: $seen", seen.isEmpty())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    fun test启动脚本失败路径不同步来源() {
        val seen = ArrayList<String?>()
        PlatformPluginInstaller.syncHook = recordingHook(seen)
        UpdateSourceHosts.probe = { _, _ -> true }

        val dir = java.nio.file.Files.createTempDirectory("mpvs-wiring-")
        try {
            // 下载包不存在 → 持久化步骤抛错 → Failed（失败态必须在调度命令之前返回，故不会写来源）
            val result = PlatformPluginInstaller.installRestartScript(dir.resolve("ghost.zip"))
            assertTrue("包不存在必须判失败: $result", result is PluginUpdateRunner.InstallResult.Failed)
            assertTrue("安装失败不得写来源记账: $seen", seen.isEmpty())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    // ---------- 源码静态断言：成功分支必须调用同步（反转验证锚点） ----------

    fun test成功分支必须调用来源同步() {
        assertSuccessBranchSyncs(
            relativePath = "src/main/kotlin/cn/song/mybatisplus/visualizer/update/DynamicInstallSupport.kt",
            from = "dynamic install succeeded",
            to = "PluginUpdateRunner.InstallResult.InstalledDynamic(version)",
            label = "动态热替换成功分支",
        )
        assertSuccessBranchSyncs(
            relativePath = "src/main/kotlin/cn/song/mybatisplus/visualizer/update/PlatformPluginInstaller.kt",
            from = "commands scheduled successfully",
            // 锚点必须带全限定：日志那行文本里也含 InstalledRestartRequired，只按短名会把区域截在日志行内
            to = "PluginUpdateRunner.InstallResult.InstalledRestartRequired",
            label = "启动脚本调度成功分支",
        )
    }

    /** 断言 [from] 锚点到其后的 [to] 锚点之间存在 `syncUpdateSource()` 调用（成功分支收尾）。 */
    private fun assertSuccessBranchSyncs(relativePath: String, from: String, to: String, label: String) {
        val source = stripComments(repoRoot().resolve(relativePath).readText())
        val start = source.indexOf(from)
        assertTrue("$label：源码里找不到锚点「$from」", start >= 0)
        val end = source.indexOf(to, start + from.length)
        assertTrue("$label：锚点「$from」之后找不到「$to」", end > start)
        assertTrue(
            "$label：成功分支必须调用 syncUpdateSource()（T-UpdateSource T2 接线被摘掉？）",
            source.substring(start, end).contains("syncUpdateSource()"),
        )
    }

    /**
     * 剥注释（块注释替等量空白、行注释整段切掉）：注释里出现 `syncUpdateSource()` 不算接线——
     * 否则「注释掉这行」就能把本守卫骗绿（T-Fix-SettingsScope 的同型假绿形态）。
     */
    private fun stripComments(source: String): String =
        Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
            .replace(source) { m -> m.value.map { c -> if (c == '\n' || c == '\r') c else ' ' }.joinToString("") }
            .lineSequence()
            .joinToString("\n") { it.substringBefore("//") }

    /** 从 user.dir 逐级上溯定位仓库根（本仓守卫惯例，见 BundleParityGuardTest）。 */
    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }
}