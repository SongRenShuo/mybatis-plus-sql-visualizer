package cn.song.mybatisplus.visualizer.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException

/**
 * [UpdateSourcePolicy] 用例（T-ChannelBridge T1/T7）。
 *
 * 覆盖三件事：
 * 1. **决策表**（[UpdateSourcePolicy.decide] + [UpdateSourcePolicy.targetHostForInstall]）：
 *    marketplace / custom 可达 / custom 不可达 / 预检抛异常 / 未知取值——且**默认档一次网络都不打**；
 * 2. **策略解析**（[UpdateSourcePolicy.policy]）：系统属性覆盖、空白视为未设置、大小写不敏感；
 * 3. **安装收尾入参**：marketplace → `null`（= [PluginUpdateSourceSync.decideHost] 的 Marketplace
 *    语义，不拼 host 字符串）、custom 可达 → [UpdateSourceHosts.REPO_URL]。
 *
 * 纯单测（不启平台应用）：[UpdateSourcePolicy] 读设置项那一步包了 `runCatching`，无应用时自然回落
 * 默认档——这正是它必须能在纯环境求值的原因（安装收尾不该依赖应用服务是否就绪）。
 *
 * **为什么决策表只放一个用例**：所有 `decide` 派生的断言集中在 [决策表] 里，是为了让反向验证
 * 「把 decide 改成恒返回 Custom(REPO_URL)」**恰 1 条转红**（另两条用例只碰 `policy()`/`normalize`，
 * 与决策无关）。拆成多个用例会让同一次改动红出 3 条，读数就说不清「守卫到底盯住了什么」。
 */
class UpdateSourcePolicyTest {

    private val originalPolicyProperty = System.getProperty(UpdateSourcePolicy.POLICY_PROPERTY)

    @Before
    fun setUp() {
        System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY)
        UpdateSourceHosts.resetForTest()
    }

    @After
    fun tearDown() {
        if (originalPolicyProperty == null) {
            System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY)
        } else {
            System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, originalPolicyProperty)
        }
        UpdateSourceHosts.resetForTest()
    }

    // ---------- 1. 决策表 ----------

    @Test
    fun `决策表`() {
        var probes = 0
        val reachable: (String) -> Boolean = { probes++; true }

        // --- marketplace 档与未知取值：一律 Marketplace，且不探测网络 ---
        assertEquals(UpdateSourcePolicy.Target.Marketplace, UpdateSourcePolicy.decide(null, reachable))
        assertEquals(UpdateSourcePolicy.Target.Marketplace, UpdateSourcePolicy.decide("", reachable))
        assertEquals(UpdateSourcePolicy.Target.Marketplace, UpdateSourcePolicy.decide("   ", reachable))
        assertEquals(UpdateSourcePolicy.Target.Marketplace, UpdateSourcePolicy.decide("marketplace", reachable))
        assertEquals(
            "大小写/空白不敏感",
            UpdateSourcePolicy.Target.Marketplace,
            UpdateSourcePolicy.decide("  MARKETPLACE ", reachable),
        )
        assertEquals(
            "未知取值按默认档处理（保守：不会把用户锁进排他通道）",
            UpdateSourcePolicy.Target.Marketplace,
            UpdateSourcePolicy.decide("nightly", reachable),
        )
        assertEquals("默认档不得探测网络", 0, probes)

        // --- custom 档：可达才用它 ---
        assertEquals(
            UpdateSourcePolicy.Target.Custom(UpdateSourceHosts.REPO_URL),
            UpdateSourcePolicy.decide("custom") { true },
        )
        assertEquals(
            UpdateSourcePolicy.Target.Custom(UpdateSourceHosts.REPO_URL),
            UpdateSourcePolicy.decide("  CUSTOM ") { true },
        )
        // custom 不可达 → 回落 Marketplace（写一条平台查不到的来源行为未取证）
        assertEquals(UpdateSourcePolicy.Target.Marketplace, UpdateSourcePolicy.decide("custom") { false })
        // 预检自己抛异常也按不可达收口（不能让一次 HEAD 把安装判失败）
        assertEquals(
            UpdateSourcePolicy.Target.Marketplace,
            UpdateSourcePolicy.decide("custom") { throw SocketTimeoutException("timed out") },
        )

        // --- 安装收尾入参：走真实可达性 seam（UpdateSourceHosts.probe），默认档零网络 ---
        var hostProbes = 0
        UpdateSourceHosts.probe = { _, _ -> hostProbes++; true }
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.MARKETPLACE)
        assertNull(
            "null = decideHost 的 Marketplace 语义（不拼 host 字符串）",
            UpdateSourcePolicy.targetHostForInstall(),
        )
        assertEquals("默认路径不得发任何网络请求（旧实现每次安装都 HEAD 一次 Gitee）", 0, hostProbes)

        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM)
        assertEquals(UpdateSourceHosts.REPO_URL, UpdateSourcePolicy.targetHostForInstall())
        assertEquals(1, hostProbes)

        // custom 但仓库不可达 → 回落 Marketplace（null），安装收尾照常写账
        UpdateSourceHosts.resetForTest()
        UpdateSourceHosts.probe = { _, _ -> false }
        assertNull(UpdateSourcePolicy.targetHostForInstall())
    }

    // ---------- 2. 策略解析（与决策无关，反向验证时保持绿） ----------

    @Test
    fun `系统属性覆盖策略`() {
        assertEquals(
            "无属性时取设置项；纯单测环境无应用服务 → 回落默认档",
            UpdateSourcePolicy.MARKETPLACE,
            UpdateSourcePolicy.policy(),
        )

        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, "custom")
        assertEquals(UpdateSourcePolicy.CUSTOM, UpdateSourcePolicy.policy())

        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, "  CUSTOM  ")
        assertEquals("归一化后是小写去空白", UpdateSourcePolicy.CUSTOM, UpdateSourcePolicy.policy())

        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, "nightly")
        assertEquals("未知取值原样返回，由 decide 落默认档", "nightly", UpdateSourcePolicy.policy())
    }

    @Test
    fun `空白属性视为未设置`() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, "   ")
        assertEquals(UpdateSourcePolicy.MARKETPLACE, UpdateSourcePolicy.policy())
        assertNull(UpdateSourcePolicy.normalize("  "))
        assertNull(UpdateSourcePolicy.normalize(null))
    }
}
