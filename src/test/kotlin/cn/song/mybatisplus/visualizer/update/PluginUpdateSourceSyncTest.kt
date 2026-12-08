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
 * [PluginUpdateSourceSync] 用例（T-UpdateSource T1 / T6 / T7）。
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
        PluginUpdateSourceSync.apiFactory = { api }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), PluginUpdateSourceSync.apply(null))
        assertEquals(listOf(PluginUpdateSourceSync.MARKETPLACE_HOST), api.writes)
        assertEquals(PluginUpdateSourceSync.MARKETPLACE_HOST, PluginUpdateSourceSync.currentHost())
    }

    @Test
    fun `已登记且与目标一致时不重复写入`() {
        val api = FakeApi(current = PluginUpdateSourceSync.MARKETPLACE_HOST)
        PluginUpdateSourceSync.apiFactory = { api }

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
        PluginUpdateSourceSync.apiFactory = { api }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(custom), PluginUpdateSourceSync.apply(custom))
        assertEquals(listOf(custom), api.writes)
    }

    @Test
    fun `尾斜杠与空白差异不算新来源`() {
        val api = FakeApi(current = "https://example.com/plugins/update")
        PluginUpdateSourceSync.apiFactory = { api }

        assertEquals(
            PluginUpdateSourceSync.Outcome.AlreadySet("https://example.com/plugins/update"),
            PluginUpdateSourceSync.apply("  https://example.com/plugins/update/  "),
        )
        assertTrue(api.writes.isEmpty())
    }

    @Test
    fun `平台无该服务时返回Unavailable且不外抛`() {
        PluginUpdateSourceSync.apiFactory = { null }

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
        PluginUpdateSourceSync.apiFactory = { api }

        val outcome = PluginUpdateSourceSync.apply(null)
        assertTrue("写失败要返回 Failed: $outcome", outcome is PluginUpdateSourceSync.Outcome.Failed)
        assertEquals("write boom", (outcome as PluginUpdateSourceSync.Outcome.Failed).reason)
        assertEquals("写失败要触发 T6 兜底", 1, initializerCalls)
    }

    @Test
    fun `读抛异常时仍尝试写入`() {
        val api = FakeApi(readFailure = IllegalStateException("read boom"))
        PluginUpdateSourceSync.apiFactory = { api }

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
        PluginUpdateSourceSync.apiFactory = { api }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(custom), PluginUpdateSourceSync.apply())
        assertEquals(listOf(custom), api.writes)
    }

    // ---------- 3. T6 兜底 ----------

    @Test
    fun `兜底一个会话只尝试一次`() {
        PluginUpdateSourceSync.apiFactory = { null }

        assertEquals(PluginUpdateSourceSync.Outcome.Unavailable, PluginUpdateSourceSync.apply(null))
        assertEquals(1, initializerCalls)
        assertEquals(PluginUpdateSourceSync.Outcome.Unavailable, PluginUpdateSourceSync.apply(null))
        assertEquals("反复安装不能反复触发平台初始化", 1, initializerCalls)
        assertTrue(PluginUpdateSourceSync.initializerAttemptedForTest())
    }

    @Test
    fun `成功写入时不触发兜底`() {
        PluginUpdateSourceSync.apiFactory = { FakeApi() }

        assertEquals(PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), PluginUpdateSourceSync.apply(null))
        assertEquals("A 成功就不该惊动平台的初始化（会覆盖自定义仓库来源）", 0, initializerCalls)
        assertFalse(PluginUpdateSourceSync.initializerAttemptedForTest())
    }

    // ---------- 4. 真实反射链（fake 平台类，不碰真实 IDE 平台） ----------

    /** 反向验证锚点用例：唯一依赖 `setPluginUpdateSourceId` 真实调用的断言。 */
    @Test
    fun `反射面_真实服务形态写入后currentHost读回`() {
        PluginUpdateSourceSync.apiFactory = {
            ReflectiveSourceApi.create(
                FakePluginUpdateSourceService::class.java.name,
                FakePluginId::class.java.name,
            )
        }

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
        PluginUpdateSourceSync.apiFactory = {
            ReflectiveSourceApi.create(
                FakePluginUpdateSourceService::class.java.name,
                FakePluginId::class.java.name,
            )
        }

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
