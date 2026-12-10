package cn.song.mybatisplus.visualizer.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * fake 来源工厂门面类 FQN —— 由测试源文件 `FakeModernSourceFacade.kt` 编译出的文件门面类。
 *
 * 用字符串而不是 `FooKt::class`：Kotlin 源码里引用不了文件门面类（它在 Java 视角才是类），
 * 而被测代码也是按 FQN 反射找它，字符串恰好是同一入口。用例开头会 `Class.forName` 一次，
 * 所以改文件名不会让这一组守卫静默失效（假绿正是本单要防的东西）。
 */
private const val MODERN_FACADE_CLASS = "cn.song.mybatisplus.visualizer.update.FakeModernSourceFacadeKt"

/**
 * 「平台连门面类都没有」的假设 FQN —— 用来造「来源工厂全无」这一态。
 *
 * 必须是不存在的类：拿 [MODERN_FACADE_CLASS] 去测 FakeNoFactoryService 会命中 fake 门面里的
 * `createRepository`，用例就变成 Available 而假绿（首轮实现正是这么错的）。
 */
private const val MISSING_FACADE_CLASS = "com.example.NoSuchPluginUpdateSourceFacadeKt"

/**
 * [PluginUpdateSourceSync] 用例（T-UpdateSource T1 / T6 / T7；T-SourceProbe262 T1 / T2 / T4）。
 *
 * 三组覆盖：
 * 1. **反射面注入**（[FakeApi]）：有服务 / 无服务 / 读抛 / 写抛四态 + 「已登记不重复写」；
 * 2. **来源决策**（[PluginUpdateSourceSync.decideHost]）：表驱动——空白回落 Marketplace、自定义优先、
 *    尾斜杠归一；
 * 3. **真实反射链**（[ReflectiveSourceApi]）：用本文件里的 fake 平台类（同名方法形态）走真反射，
 *    不依赖真实 IDE 平台服务；同时钉住「写侧方法缺失 → 不可用」与 T6 兜底的一次性语义。
 *
 * 反向验证锚点：把 [ReflectiveSourceApi.setSource] 里的 `writeMethod.invoke(...)` 注释掉，
 * 只有 `反射面_真实服务形态写入后currentHost读回` 一条转红（其余用例走 fake 反射面，不受影响）。
 */
class PluginUpdateSourceSyncTest {

    /** T6 兜底被调用次数（单测里真实初始化器不可用，也不该真被调——用计数桩代替）。 */
    private var initializerCalls = 0

    private val originalRepoHost = System.getProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY)

    @Before
    fun setUp() {
        PluginUpdateSourceSync.resetForTest()
        initializerCalls = 0
        PluginUpdateSourceSync.initializerInvoker = {
            initializerCalls++
            false
        }
        FakePluginUpdateSourceService.getInstance().resetForTest()
        // 新形态 fake 是单例，不 reset 会让「写入恰好一条」这类计数断言被上一个用例污染
        FakeModernPluginUpdateSourceService.getInstance().resetForTest()
    }

    @After
    fun tearDown() {
        PluginUpdateSourceSync.resetForTest()
        if (originalRepoHost == null) {
            System.clearProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY)
        } else {
            System.setProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY, originalRepoHost)
        }
    }

    // ---------- 1. 反射面注入：四态 ----------

    @Test
    fun `未登记时写入Marketplace来源`() {
        val api = FakeApi()
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(api) }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), PluginUpdateSourceSync.apply(null))
        assertEquals(listOf(PluginUpdateSourceSync.MARKETPLACE_HOST), api.writes)
        assertEquals(PluginUpdateSourceSync.MARKETPLACE_HOST, PluginUpdateSourceSync.currentHost())
    }

    @Test
    fun `已登记且与目标一致时不重复写入`() {
        val api = FakeApi(current = PluginUpdateSourceSync.MARKETPLACE_HOST)
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(api) }

        assertEquals(
            PluginUpdateSourceSync.Outcome.AlreadySet(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null),
        )
        assertTrue("已登记就不该再写一次（平台只在值变化时落盘）: ${api.writes}", api.writes.isEmpty())
    }

    @Test
    fun `自定义仓库host优先于Marketplace`() {
        val custom = "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update"
        val api = FakeApi()
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(api) }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(custom), PluginUpdateSourceSync.apply(custom))
        assertEquals(listOf(custom), api.writes)
    }

    @Test
    fun `尾斜杠与空白差异不算新来源`() {
        val api = FakeApi(current = "https://example.com/plugins/update")
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(api) }

        assertEquals(
            PluginUpdateSourceSync.Outcome.AlreadySet("https://example.com/plugins/update"),
            PluginUpdateSourceSync.apply("  https://example.com/plugins/update/  "),
        )
        assertTrue(api.writes.isEmpty())
    }

    @Test
    fun `平台无该服务时返回Unavailable且不外抛`() {
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Unavailable("no service in test") }

        assertEquals(PluginUpdateSourceSync.Outcome.Unavailable, PluginUpdateSourceSync.apply(null))
        assertNull(PluginUpdateSourceSync.currentHost())
        assertEquals("不可用要触发 T6 兜底", 1, initializerCalls)
    }

    @Test
    fun `探测抛异常时返回Unavailable`() {
        PluginUpdateSourceSync.apiFactory = { throw IllegalStateException("probe boom") }

        assertEquals(PluginUpdateSourceSync.Outcome.Unavailable, PluginUpdateSourceSync.apply(null))
    }

    @Test
    fun `写抛异常时返回Failed且不外抛`() {
        val api = FakeApi(writeFailure = IllegalStateException("write boom"))
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(api) }

        val outcome = PluginUpdateSourceSync.apply(null)
        assertTrue("写失败要返回 Failed: $outcome", outcome is PluginUpdateSourceSync.Outcome.Failed)
        assertEquals("write boom", (outcome as PluginUpdateSourceSync.Outcome.Failed).reason)
        assertEquals("写失败要触发 T6 兜底", 1, initializerCalls)
    }

    @Test
    fun `读抛异常时仍尝试写入`() {
        val api = FakeApi(readFailure = IllegalStateException("read boom"))
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(api) }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), PluginUpdateSourceSync.apply(null))
        assertEquals(listOf(PluginUpdateSourceSync.MARKETPLACE_HOST), api.writes)
    }

    // ---------- 2. 来源决策（纯函数表驱动） ----------

    @Test
    fun `来源决策表`() {
        val custom = "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update"
        val cases = listOf(
            null to PluginUpdateSourceSync.MARKETPLACE_HOST,
            "" to PluginUpdateSourceSync.MARKETPLACE_HOST,
            "   " to PluginUpdateSourceSync.MARKETPLACE_HOST,
            "\t\n" to PluginUpdateSourceSync.MARKETPLACE_HOST,
            "https://" to PluginUpdateSourceSync.MARKETPLACE_HOST,
            PluginUpdateSourceSync.MARKETPLACE_HOST to PluginUpdateSourceSync.MARKETPLACE_HOST,
            "${PluginUpdateSourceSync.MARKETPLACE_HOST}/" to PluginUpdateSourceSync.MARKETPLACE_HOST,
            custom to custom,
            "  $custom/  " to custom,
        )
        cases.forEach { (input, expected) ->
            assertEquals("decideHost(${input?.replace("\t", "\\t")?.replace("\n", "\\n")})", expected, PluginUpdateSourceSync.decideHost(input))
        }
    }

    @Test
    fun `configuredRepoHost空白视为未设置`() {
        System.clearProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY)
        assertNull(PluginUpdateSourceSync.configuredRepoHost())

        System.setProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY, "   ")
        assertNull(PluginUpdateSourceSync.configuredRepoHost())

        System.setProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY, "  https://example.com/plugins/update  ")
        assertEquals("https://example.com/plugins/update", PluginUpdateSourceSync.configuredRepoHost())
    }

    @Test
    fun `apply默认参数取系统属性配置的仓库host`() {
        val custom = "https://example.com/plugins/update"
        System.setProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY, custom)
        val api = FakeApi()
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(api) }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(custom), PluginUpdateSourceSync.apply())
        assertEquals(listOf(custom), api.writes)
    }

    // ---------- 3. T6 兜底 ----------

    @Test
    fun `兜底一个会话只尝试一次`() {
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Unavailable("no service in test") }

        assertEquals(PluginUpdateSourceSync.Outcome.Unavailable, PluginUpdateSourceSync.apply(null))
        assertEquals(1, initializerCalls)
        assertEquals(PluginUpdateSourceSync.Outcome.Unavailable, PluginUpdateSourceSync.apply(null))
        assertEquals("反复安装不能反复触发平台初始化", 1, initializerCalls)
        assertTrue(PluginUpdateSourceSync.initializerAttemptedForTest())
    }

    @Test
    fun `成功写入时不触发兜底`() {
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(FakeApi()) }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), PluginUpdateSourceSync.apply(null))
        assertEquals("A 成功就不该惊动平台的初始化（会覆盖自定义仓库来源）", 0, initializerCalls)
        assertFalse(PluginUpdateSourceSync.initializerAttemptedForTest())
    }

    // ---------- 4. 真实反射链（fake 平台类，不碰真实 IDE 平台） ----------

    /** 反向验证锚点用例：唯一依赖 `setPluginUpdateSourceId` 真实调用的断言。 */
    @Test
    fun `反射面_真实服务形态写入后currentHost读回`() {
        PluginUpdateSourceSync.apiFactory = { probeOf(FakePluginUpdateSourceService::class.java) }

        val outcome = PluginUpdateSourceSync.apply(null)
        assertEquals(PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), outcome)
        assertEquals(
            "写入必须真的落到平台服务上（setPluginUpdateSourceId）",
            PluginUpdateSourceSync.MARKETPLACE_HOST,
            PluginUpdateSourceSync.currentHost(),
        )
        assertEquals(
            listOf(UpdateSource.PLUGIN_ID to PluginUpdateSourceSync.MARKETPLACE_HOST),
            FakePluginUpdateSourceService.getInstance().writesSnapshot(),
        )
    }

    @Test
    fun `反射面_自定义仓库来源走createCustomRepository`() {
        val custom = "https://example.com/plugins/update"
        PluginUpdateSourceSync.apiFactory = { probeOf(FakePluginUpdateSourceService::class.java) }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(custom), PluginUpdateSourceSync.apply(custom))
    }

    @Test
    fun `反射面_Companion形态也能取到服务`() {
        val api = ReflectiveSourceApi.create(
            FakeCompanionService::class.java.name,
            FakePluginId::class.java.name,
        )

        assertNotNull("Companion 字段形态必须能取到服务实例", api)
        assertEquals(PluginUpdateSourceSync.MARKETPLACE_HOST, api!!.currentHost())
    }

    @Test
    fun `反射面_写方法缺失视为不可用`() {
        assertNull(
            "没有 setPluginUpdateSourceId 就该判不可用（别写出半条账）",
            ReflectiveSourceApi.create(FakeNoWriteService::class.java.name, FakePluginId::class.java.name),
        )
    }

    @Test
    fun `反射面_服务类缺失返回null`() {
        assertNull(ReflectiveSourceApi.create("com.example.NoSuchPluginUpdateSourceService", FakePluginId::class.java.name))
    }

    @Test
    fun `反射面_初始化器缺失时兜底静默返回false`() {
        assertFalse(
            "T6 兜底在无平台环境下必须静默（返回 false，不抛）",
            // 传不存在的类名：绝不在单测里调真初始化器（它会联网查 Marketplace）
            ReflectiveSourceApi.triggerPlatformInitialization("com.example.NoSuchPluginUpdateSourceInitializer"),
        )
    }

    // ---------- 5. T-SourceProbe262 T4：来源工厂两形态契约守卫 ----------
    //
    // 这一组存在的理由：本文件此前的 fake 是**按旧契约手写**的（服务类上两个 create* 齐全），
    // 2026.2 全线把这两个方法撤掉后（逐版扫 ide-impl.jar：六个构建 0 命中），真实环境整链失效
    // 而这里全绿——假绿漏掉了真故障。现在四组 fake 各钉一种平台形态，任何一种漂移都会在这里变红。

    /**
     * 只有旧工厂（2026.3 / 263.7307.200 形态）：服务类上两个 `create*` 就是全部来源工厂。
     *
     * 同时钉住「引入新形态不得打断旧形态」——263 上两种形态并存，走旧形态与历史行为逐字一致。
     */
    @Test
    fun `反射面_只有旧工厂时按旧形态绑定并写入`() {
        val probe = probeOf(FakePluginUpdateSourceService::class.java)
        assertTrue("旧形态必须探测成功（实得：$probe）", probe is PluginUpdateSourceSync.Probe.Available)

        PluginUpdateSourceSync.apiFactory = { probeOf(FakePluginUpdateSourceService::class.java) }
        assertEquals(
            PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null),
        )
        assertEquals(
            listOf(UpdateSource.PLUGIN_ID to PluginUpdateSourceSync.MARKETPLACE_HOST),
            FakePluginUpdateSourceService.getInstance().writesSnapshot(),
        )
    }

    /**
     * 只有 `createRepository`（**2026.2 全线**形态，本单真机现场）：262.8665.258 / 262.9437.185 /
     * 262.10315.125 / 262.10968.63 / 262.11879.100 / 262.13037.15 六个构建里，服务类上两个
     * `create*` 逐版扫描均 **0 命中**，来源对象只能经文件门面造。
     *
     * marketplace 语义**不靠 host 字符串比**：造出来的对象必须被问一次 `isMarketplace()`
     *（`marketplaceAsked > 0` 就是这条的守卫）。
     */
    @Test
    fun `反射面_只有createRepository时按新形态绑定并写入`() {
        assertNotNull(
            "fake 门面类必须能加载（改名会让本组守卫静默失效）",
            Class.forName(MODERN_FACADE_CLASS),
        )
        val probe = probeOf(FakeModernPluginUpdateSourceService::class.java, MODERN_FACADE_CLASS)
        assertTrue("新形态必须探测成功（实得：$probe）", probe is PluginUpdateSourceSync.Probe.Available)

        PluginUpdateSourceSync.apiFactory = {
            probeOf(FakeModernPluginUpdateSourceService::class.java, MODERN_FACADE_CLASS)
        }
        assertEquals(
            PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null),
        )
        val written = FakeModernPluginUpdateSourceService.getInstance().writesSnapshot()
        assertEquals("写入必须真的落到平台服务上（setPluginUpdateSourceId）", 1, written.size)
        assertEquals(UpdateSource.PLUGIN_ID, written.single().first)
        assertEquals(PluginUpdateSourceSync.MARKETPLACE_HOST, written.single().second.getHost())
        assertTrue(
            "新形态必须问平台 isMarketplace()（marketplace 语义不靠字符串比）",
            written.single().second.marketplaceAsked > 0,
        )
        assertEquals(
            "写进去之后读侧要能读回同一条",
            PluginUpdateSourceSync.MARKETPLACE_HOST,
            PluginUpdateSourceSync.currentHost(),
        )
    }

    @Test
    fun `反射面_新形态自定义仓库host也走createRepository`() {
        val custom = "https://example.com/plugins/update"
        PluginUpdateSourceSync.apiFactory = {
            probeOf(FakeModernPluginUpdateSourceService::class.java, MODERN_FACADE_CLASS)
        }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(custom), PluginUpdateSourceSync.apply(custom))
        assertEquals(
            custom,
            FakeModernPluginUpdateSourceService.getInstance().writesSnapshot().single().second.getHost(),
        )
    }

    /**
     * 门面重载消歧（T1 收口，2026-12-10 复核发现）：真门面有**两个** arity=1 的
     * `public static createRepository` —— `(String)` 与 `(PluginUiModel)`（262.11879.100 实测）。
     * 只按「名字 + 参数个数」取 `firstOrNull` 会绑到 `PluginUiModel` 那个，`invoke(null, host)`
     * 抛 `argument type mismatch`，在 2026.2 上表现为「来源写入随机失败」。
     *
     * 假门面里 `PluginUiModel` 那个重载故意排在前面且调用即抛：判据一旦退回「名字 + 个数」，
     * 这条必红，不依赖 `Class.getMethods()` 的偶然顺序。
     */
    @Test
    fun `反射面_门面有两个重载时只绑String形参那个`() {
        val probe = probeOf(FakeModernPluginUpdateSourceService::class.java, MODERN_FACADE_CLASS)
        assertTrue("两个重载并存时也必须探测成功（实得：$probe）", probe is PluginUpdateSourceSync.Probe.Available)

        PluginUpdateSourceSync.apiFactory = {
            probeOf(FakeModernPluginUpdateSourceService::class.java, MODERN_FACADE_CLASS)
        }
        assertEquals(
            "绑错重载会在 invoke 时抛 argument type mismatch（实得见失败栈）",
            PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null),
        )
        assertEquals(
            PluginUpdateSourceSync.MARKETPLACE_HOST,
            FakeModernPluginUpdateSourceService.getInstance().writesSnapshot().single().second.getHost(),
        )
    }

    /**
     * marketplace 语义判定（T1）：平台自报 `isMarketplace()` 优先；拿不到（方法缺失）才退回
     * host 等价判定——字符串兜底只允许是退路，不许是主判据。
     */
    @Test
    fun `新形态marketplace语义先问平台再退回host等价`() {
        val api = ReflectiveSourceApi.create(
            FakeModernPluginUpdateSourceService::class.java.name,
            FakePluginId::class.java.name,
            MODERN_FACADE_CLASS,
        ) as ReflectiveSourceApi

        val customHost = "https://example.com/plugins/update"
        assertTrue(
            "平台说 marketplace 就按平台（即使 host 是自定义仓库地址）",
            api.isMarketplaceSource(FakePluginUpdateSourceId(customHost, marketplace = true), customHost),
        )
        assertFalse(
            "平台说不是 marketplace 就不按 host 硬判",
            api.isMarketplaceSource(FakePluginUpdateSourceId(PluginUpdateSourceSync.MARKETPLACE_HOST, false), PluginUpdateSourceSync.MARKETPLACE_HOST),
        )
        assertTrue(
            "没有 isMarketplace() 的老形态对象退回 host 等价判定",
            api.isMarketplaceSource(FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST), PluginUpdateSourceSync.MARKETPLACE_HOST),
        )
    }

    /**
     * 两者皆无：服务在、读写都在，但来源工厂一个都没有（平台又改形态了）。
     *
     * 必须报**探测失败**（带原因），不许报「平台不支持登记」——本单的假「不支持」正是这么来的。
     */
    @Test
    fun `反射面_两种来源工厂都没有时探测失败而不是不支持`() {
        val probe = probeOf(FakeNoFactoryService::class.java, MISSING_FACADE_CLASS)
        assertTrue("工厂全无应判探测失败（实得：$probe）", probe is PluginUpdateSourceSync.Probe.Failed)
        val reason = (probe as PluginUpdateSourceSync.Probe.Failed).reason
        assertTrue("原因要指到卡在哪一步（实得：$reason）", reason.contains("createRepository"))
        assertTrue("原因要带上旧形态方法名（实得：$reason）", reason.contains("createMarketplacePluginUpdateSourceId"))

        PluginUpdateSourceSync.apiFactory = { probeOf(FakeNoFactoryService::class.java, MISSING_FACADE_CLASS) }
        val outcome = PluginUpdateSourceSync.apply(null)
        assertTrue("必须返回 ProbeFailed（实得：$outcome）", outcome is PluginUpdateSourceSync.Outcome.ProbeFailed)
        assertEquals(
            "原因要透到 Outcome 上（日志据此打一行有信息量的话）",
            reason,
            (outcome as PluginUpdateSourceSync.Outcome.ProbeFailed).reason,
        )
        assertEquals("探测失败也要触发 T6 兜底", 1, initializerCalls)
        assertTrue("一个字都不该写", FakeNoFactoryService.getInstance().writesSnapshot().isEmpty())
    }

    /**
     * 能力开关 `isFunctionalitySupported() == false`：平台明说「本版本不支持」——
     * 与「服务类缺失」同档文案，但与探测失败分档，且**不尝试写**。
     */
    @Test
    fun `能力开关关闭时返回Unsupported且不写入`() {
        val probe = probeOf(FakeUnsupportedService::class.java)
        assertTrue("能力开关 false 应判 Unsupported（实得：$probe）", probe is PluginUpdateSourceSync.Probe.Unsupported)

        PluginUpdateSourceSync.apiFactory = { probeOf(FakeUnsupportedService::class.java) }
        assertEquals(PluginUpdateSourceSync.Outcome.Unsupported, PluginUpdateSourceSync.apply(null))
        assertTrue("平台说不支持就别写", FakeUnsupportedService.getInstance().writesSnapshot().isEmpty())
        assertEquals("平台明说不支持，惊动它的初始化器没有意义", 0, initializerCalls)
    }

    /**
     * 能力开关 `isFunctionalitySupported() == true`：继续探测。
     *
     * 这条是 T2 的另一半——**不许**因为工厂方法缺失就报「不支持」（本单根因）。
     */
    @Test
    fun `能力开关开启时工厂缺失仍报探测失败`() {
        val probe = probeOf(FakeNoFactoryService::class.java, MISSING_FACADE_CLASS)
        assertFalse(
            "能力开关为 true 时工厂缺失只能是探测失败，不许报 Unsupported",
            probe is PluginUpdateSourceSync.Probe.Unsupported,
        )
        assertTrue(probe is PluginUpdateSourceSync.Probe.Failed)
    }

    /** 服务类缺失（243 及更早）：真「不支持登记」档，原因带类名。 */
    @Test
    fun `服务类缺失时判Unavailable且原因带类名`() {
        val probe = ReflectiveSourceApi.probe("com.example.NoSuchPluginUpdateSourceService", FakePluginId::class.java.name)
        assertTrue("类缺失应判 Unavailable（实得：$probe）", probe is PluginUpdateSourceSync.Probe.Unavailable)
        assertTrue(
            "原因要带类名（日志据此定位）：${(probe as PluginUpdateSourceSync.Probe.Unavailable).reason}",
            probe.reason.contains("NoSuchPluginUpdateSourceService"),
        )
    }

    /** 用 fake 平台类走**真实**反射链探测（new/old 形态、能力开关都在这里切）。 */
    private fun probeOf(
        serviceClass: Class<*>,
        facadeClassName: String = ReflectiveSourceApi.SERVICE_FACADE_CLASS,
    ): PluginUpdateSourceSync.Probe =
        ReflectiveSourceApi.probe(serviceClass.name, FakePluginId::class.java.name, facadeClassName)

    /** 记录写入的 fake 反射面（不碰真实平台服务）。 */
    private class FakeApi(
        var current: String? = null,
        private val readFailure: RuntimeException? = null,
        private val writeFailure: RuntimeException? = null,
    ) : PluginUpdateSourceSync.SourceApi {

        val writes = ArrayList<String>()

        override fun currentHost(): String? {
            readFailure?.let { throw it }
            return current
        }

        override fun setSource(host: String) {
            writeFailure?.let { throw it }
            writes += host
            current = host
        }
    }
}

/** 测试替身：`PluginUpdateSource` 形状（`getHost()` 供反射读取）。 */
class FakePluginUpdateSource(val host: String)

/** 测试替身：`PluginId` 形状（静态 `getId(String)`）。 */
class FakePluginId private constructor(val id: String) {
    companion object {
        @JvmStatic
        fun getId(id: String): FakePluginId = FakePluginId(id)
    }
}

/**
 * 测试替身：`PluginUpdateSourceService` 的 `@JvmStatic getInstance()` 形态（真机 263 的主形态），
 * 方法签名与平台逐字对齐（按名字 + 参数个数被反射命中）。
 */
class FakePluginUpdateSourceService private constructor() {

    private val sources = LinkedHashMap<String, FakePluginUpdateSource>()
    private val writes = ArrayList<Pair<String, String>>()

    fun getPluginUpdateSourceId(pluginId: FakePluginId): FakePluginUpdateSource? = sources[pluginId.id]

    fun setPluginUpdateSourceId(pluginId: FakePluginId, source: FakePluginUpdateSource) {
        sources[pluginId.id] = source
        writes += pluginId.id to source.host
    }

    fun createMarketplacePluginUpdateSourceId(): FakePluginUpdateSource =
        FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST)

    fun createCustomRepositoryPluginUpdateSourceId(host: String): FakePluginUpdateSource =
        FakePluginUpdateSource(host)

    fun writesSnapshot(): List<Pair<String, String>> = writes.toList()

    fun resetForTest() {
        sources.clear()
        writes.clear()
    }

    companion object {
        private val shared = FakePluginUpdateSourceService()

        @JvmStatic
        fun getInstance(): FakePluginUpdateSourceService = shared
    }
}

/** 测试替身：`getInstance()` 只在 `Companion` 上（无 `@JvmStatic`）的形态。 */
class FakeCompanionService private constructor() {

    private var source: FakePluginUpdateSource? = FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST)

    fun getPluginUpdateSourceId(pluginId: FakePluginId): FakePluginUpdateSource? = source

    fun setPluginUpdateSourceId(pluginId: FakePluginId, newSource: FakePluginUpdateSource) {
        source = newSource
    }

    fun createMarketplacePluginUpdateSourceId(): FakePluginUpdateSource =
        FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST)

    fun createCustomRepositoryPluginUpdateSourceId(host: String): FakePluginUpdateSource =
        FakePluginUpdateSource(host)

    companion object {
        private val shared = FakeCompanionService()

        fun getInstance(): FakeCompanionService = shared
    }
}

/** 测试替身：写侧方法缺失（`setPluginUpdateSourceId` 不在）——能力探测必须判不可用。 */
class FakeNoWriteService private constructor() {

    fun getPluginUpdateSourceId(pluginId: FakePluginId): FakePluginUpdateSource? = null

    companion object {
        @JvmStatic
        fun getInstance(): FakeNoWriteService = FakeNoWriteService()
    }
}

/**
 * 测试替身：`PluginUpdateSourceId` 形状（`getHost()` + `isMarketplace()`；262.13 / 263 两个方法都在）。
 *
 * [marketplaceAsked] 是「新形态不许靠字符串比 marketplace」这条的守卫读数。
 */
class FakePluginUpdateSourceId(private val host: String, private val marketplace: Boolean) {

    var marketplaceAsked = 0
        private set

    fun getHost(): String = host

    fun isMarketplace(): Boolean {
        marketplaceAsked++
        return marketplace
    }
}

/**
 * 测试替身：**2026.2 全线**的服务类形态（按 `IU-262.13037.15` = 2026.2.6 的方法表逐字对齐）。
 *
 * 读写都在、`isFunctionalitySupported()` 也有；`createMarketplacePluginUpdateSourceId` /
 * `createCustomRepositoryPluginUpdateSourceId` **整个没有**——来源对象只能经文件门面
 * [FakeModernSourceFacadeKt]（`createRepository(String)`）造。
 */
class FakeModernPluginUpdateSourceService private constructor() {

    private val sources = LinkedHashMap<String, FakePluginUpdateSourceId>()
    private val writes = ArrayList<Pair<String, FakePluginUpdateSourceId>>()

    fun getPluginUpdateSourceId(pluginId: FakePluginId): FakePluginUpdateSourceId? = sources[pluginId.id]

    fun setPluginUpdateSourceId(pluginId: FakePluginId, source: FakePluginUpdateSourceId) {
        sources[pluginId.id] = source
        writes += pluginId.id to source
    }

    fun writesSnapshot(): List<Pair<String, FakePluginUpdateSourceId>> = writes.toList()

    fun resetForTest() {
        sources.clear()
        writes.clear()
    }

    companion object {
        private val shared = FakeModernPluginUpdateSourceService()

        @JvmStatic
        fun getInstance(): FakeModernPluginUpdateSourceService = shared

        @JvmStatic
        fun isFunctionalitySupported(): Boolean = true
    }
}

/**
 * 测试替身：读写有、能力开关为 `true`，但**来源工厂一个都没有**（平台再改一次形态的假设形态）。
 *
 * 用途：钉住「能力开关为 true 时工厂缺失只能是探测失败，不许报不支持」。
 */
class FakeNoFactoryService private constructor() {

    private val writes = ArrayList<Pair<String, FakePluginUpdateSource>>()

    fun getPluginUpdateSourceId(pluginId: FakePluginId): FakePluginUpdateSource? = null

    fun setPluginUpdateSourceId(pluginId: FakePluginId, source: FakePluginUpdateSource) {
        writes += pluginId.id to source
    }

    fun writesSnapshot(): List<Pair<String, FakePluginUpdateSource>> = writes.toList()

    companion object {
        private val shared = FakeNoFactoryService()

        @JvmStatic
        fun getInstance(): FakeNoFactoryService = shared

        @JvmStatic
        fun isFunctionalitySupported(): Boolean = true
    }
}

/**
 * 测试替身：平台自报能力关闭（`isFunctionalitySupported() == false`），其余方法齐全。
 *
 * 工厂方法**故意保留可用**：这样「摘掉能力开关判据」时本用例会走到写入成功，
 * 反向验证才真的会变红（若工厂也缺，摘掉判据后仍失败，用例就假绿了）。
 */
class FakeUnsupportedService private constructor() {

    private val writes = ArrayList<Pair<String, FakePluginUpdateSource>>()

    fun getPluginUpdateSourceId(pluginId: FakePluginId): FakePluginUpdateSource? = null

    fun setPluginUpdateSourceId(pluginId: FakePluginId, source: FakePluginUpdateSource) {
        writes += pluginId.id to source
    }

    fun createMarketplacePluginUpdateSourceId(): FakePluginUpdateSource =
        FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST)

    fun createCustomRepositoryPluginUpdateSourceId(host: String): FakePluginUpdateSource =
        FakePluginUpdateSource(host)

    fun writesSnapshot(): List<Pair<String, FakePluginUpdateSource>> = writes.toList()

    companion object {
        private val shared = FakeUnsupportedService()

        @JvmStatic
        fun getInstance(): FakeUnsupportedService = shared

        @JvmStatic
        fun isFunctionalitySupported(): Boolean = false
    }
}
