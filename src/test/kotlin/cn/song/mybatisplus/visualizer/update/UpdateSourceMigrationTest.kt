package cn.song.mybatisplus.visualizer.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * [UpdateSourceMigration] 用例（T-ChannelBridge T3/T7）。
 *
 * 四态决策（Marketplace / 未登记 / 旧 Gitee / 别人的自定义 host）+ 幂等 + 不越权 + 服务不可用静默，
 * 外加一条**接线守卫**：应用级活动必须调用迁移且必须被 `plugin.xml` 注册（源码静态断言）。
 *
 * 迁移本体走**真实反射面**（[PluginUpdateSourceSync.apiFactory] 注入 fake 平台服务，与
 * `PluginUpdateSourceSyncTest` 同一手法）——这样「写进去之后读回来是什么」也一并被覆盖，而不是只
 * 断言一个 lambda 被调用过。
 *
 * 反向验证锚点：[应用级活动必须调用迁移且必须注册]——把
 * [UpdateSourceMigrationActivity.runActivity] 里的 `UpdateSourceMigration.migrateOnStartup()` 摘掉
 *（或把 `plugin.xml` 的注册行删掉），本文件**恰 1 条**转红（其余用例直接调
 * [UpdateSourceMigration.migrate]，不经过活动）。
 */
class UpdateSourceMigrationTest {

    private val originalPolicyProperty = System.getProperty(UpdateSourcePolicy.POLICY_PROPERTY)

    @Before
    fun setUp() {
        System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY)
        UpdateSourceHosts.resetForTest()
        PluginUpdateSourceSync.resetForTest()
        UpdateSourceMigration.resetForTest()
        // 绝不在单测里触发平台自己的来源初始化（它会联网查 Marketplace）
        PluginUpdateSourceSync.initializerInvoker = { false }
    }

    @After
    fun tearDown() {
        if (originalPolicyProperty == null) {
            System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY)
        } else {
            System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, originalPolicyProperty)
        }
        UpdateSourceHosts.resetForTest()
        PluginUpdateSourceSync.resetForTest()
        UpdateSourceMigration.resetForTest()
    }

    /** 走真实反射面：读当前 host、写来源都落在这个 fake 平台上。 */
    private fun useFakePlatform(current: String? = null): FakeSourceApi {
        val api = FakeSourceApi(current)
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Available(api) }
        return api
    }

    private fun migrate(policy: String): UpdateSourceMigration.Result = UpdateSourceMigration.migrate(policy = policy)

    // ---------- 四态 ----------

    @Test
    fun `已登记Marketplace时不动`() {
        val api = useFakePlatform(PluginUpdateSourceSync.MARKETPLACE_HOST)

        val result = migrate(UpdateSourcePolicy.MARKETPLACE)

        assertTrue("已是目标态就不该再写: $result", result is UpdateSourceMigration.Result.NoAction)
        assertTrue("已登记且一致时不得重复写入: ${api.writes}", api.writes.isEmpty())
    }

    @Test
    fun `未登记时写Marketplace`() {
        val api = useFakePlatform(null)

        assertEquals(UpdateSourceMigration.Result.Migrated, migrate(UpdateSourcePolicy.MARKETPLACE))
        assertEquals(
            "未登记要补一条 Marketplace（顺带治插件页黄字）",
            listOf(PluginUpdateSourceSync.MARKETPLACE_HOST),
            api.writes,
        )
    }

    @Test
    fun `旧Gitee来源在marketplace策略下改写Marketplace`() {
        val api = useFakePlatform(UpdateSourceHosts.REPO_URL)

        assertEquals(UpdateSourceMigration.Result.Migrated, migrate(UpdateSourcePolicy.MARKETPLACE))
        assertEquals(
            "旧自研安装器写的 Gitee 来源必须被纠正，否则老用户不重装就收不到市场更新",
            listOf(PluginUpdateSourceSync.MARKETPLACE_HOST),
            api.writes,
        )
        assertEquals(PluginUpdateSourceSync.MARKETPLACE_HOST, PluginUpdateSourceSync.currentHost())
    }

    @Test
    fun `旧Gitee来源在custom策略下不动`() {
        val api = useFakePlatform(UpdateSourceHosts.REPO_URL)

        val result = migrate(UpdateSourcePolicy.CUSTOM)

        assertTrue("回滚档下 Gitee 就是用户要的，不改: $result", result is UpdateSourceMigration.Result.NoAction)
        assertTrue("custom 策略不得改写来源: ${api.writes}", api.writes.isEmpty())
    }

    @Test
    fun `其它自定义host一律不动`() {
        val foreign = "https://plugins.corp.example.com/mpvs/plugins.xml"
        val api = useFakePlatform(foreign)

        val result = migrate(UpdateSourcePolicy.MARKETPLACE)

        assertTrue("别人的仓库不归我们管: $result", result is UpdateSourceMigration.Result.NoAction)
        assertTrue("绝不批量改其它自定义 host（企业/用户自己的域）: ${api.writes}", api.writes.isEmpty())
        assertEquals("来源必须保持原样", foreign, PluginUpdateSourceSync.currentHost())
    }

    // ---------- 幂等 ----------

    @Test
    fun `幂等_改写后第二次不写`() {
        val api = useFakePlatform(UpdateSourceHosts.REPO_URL)

        assertEquals(UpdateSourceMigration.Result.Migrated, migrate(UpdateSourcePolicy.MARKETPLACE))
        val second = migrate(UpdateSourcePolicy.MARKETPLACE)

        assertTrue("第二次应判无需动作: $second", second is UpdateSourceMigration.Result.NoAction)
        assertEquals("只写一次: ${api.writes}", 1, api.writes.size)
    }

    @Test
    fun `一会话只跑一次`() {
        var runs = 0
        assertTrue(UpdateSourceMigration.runOnce { runs++ })
        assertTrue("第二次必须被会话守卫挡下", !UpdateSourceMigration.runOnce { runs++ })
        assertEquals(1, runs)
    }

    // ---------- 服务不可用：静默 ----------

    @Test
    fun `服务不可用时静默`() {
        PluginUpdateSourceSync.apiFactory = { PluginUpdateSourceSync.Probe.Unavailable("no service in test") }

        val result = migrate(UpdateSourcePolicy.MARKETPLACE)

        assertTrue("服务缺失只记一条 info，不抛不闹: $result", result is UpdateSourceMigration.Result.Skipped)
        assertTrue(
            "原因要说清是服务不可用（对账用）",
            (result as UpdateSourceMigration.Result.Skipped).reason.contains("unavailable"),
        )
    }

    // ---------- 接线守卫：应用级活动必须调用迁移 + 必须被注册（反向验证锚点） ----------

    /**
     * 两条都断言，因为它们都会让迁移静默失效：
     * ① 活动里不调 [UpdateSourceMigration.migrateOnStartup] → 逻辑永不被触发；
     * ② `plugin.xml` 不注册该活动 → 平台永不调用它（代码在、效果无）。
     */
    @Test
    fun `应用级活动必须调用迁移且必须注册`() {
        // k2j 端口：生产活动在 src/main/java（.java）；master 的 .kt 路径留作回退（双语树兼容）。
        // 断言形态按各自语言适配：Kotlin `: StartupActivity.DumbAware` / Java `implements ...DumbAware`。
        val javaActivity = repoRoot().resolve(
            "src/main/java/cn/song/mybatisplus/visualizer/update/UpdateSourceMigrationActivity.java")
        val ktActivity = repoRoot().resolve(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/update/UpdateSourceMigrationActivity.kt")
        val source = stripComments(
            when {
                javaActivity.exists() -> javaActivity.readText()
                ktActivity.exists() -> ktActivity.readText()
                else -> error("UpdateSourceMigrationActivity 源文件既不在 src/main/java 也不在 src/main/kotlin")
            },
        )
        assertTrue(
            "UpdateSourceMigrationActivity 必须实现 StartupActivity（应用级，非 ProjectActivity）",
            source.contains("implements StartupActivity.DumbAware") || source.contains(": StartupActivity.DumbAware"),
        )
        val start = listOf(
            source.indexOf("public void runActivity(@NotNull Project project)"),
            source.indexOf("public void runActivity(@NonNull Project project)"),
            source.indexOf("override fun runActivity(project: Project)"),
        ).filter { it >= 0 }.minOrNull() ?: -1
        assertTrue("活动里找不到 runActivity 入口（改名/搬家后守卫须同步跟进）", start >= 0)
        assertTrue(
            "runActivity 必须调用 UpdateSourceMigration.migrateOnStartup()" +
                "（摘掉它老用户就永远收不到市场正式版——T-ChannelBridge T3）",
            source.substring(start).contains("UpdateSourceMigration.migrateOnStartup()"),
        )

        val pluginXml = repoRoot().resolve("src/main/resources/META-INF/plugin.xml").readText()
        assertTrue(
            "plugin.xml 的 postStartupActivity 必须注册 UpdateSourceMigrationActivity（不注册＝永不执行）",
            pluginXml.contains(
                "<postStartupActivity implementation=\"cn.song.mybatisplus.visualizer.update.UpdateSourceMigrationActivity\"/>",
            ),
        )
    }

    /** 剥注释（块注释替等量空白、行注释整段切掉）：注释里出现调用不算接线。 */
    private fun stripComments(source: String): String =
        Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
            .replace(source) { m -> m.value.map { c -> if (c == '\n' || c == '\r') c else ' ' }.joinToString("") }
            .lineSequence()
            .joinToString("\n") { it.substringBefore("//") }

    /** 从 user.dir 逐级上溯定位仓库根（本仓守卫惯例，见 BundleParityGuardTest）。 */
    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/java").isDirectory || File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    /** 记录写入的 fake 反射面（与 PluginUpdateSourceSyncTest 同款，本文件独立一份避免可见性耦合）。 */
    private class FakeSourceApi(var current: String? = null) : PluginUpdateSourceSync.SourceApi {

        val writes = ArrayList<String>()

        override fun currentHost(): String? = current

        override fun setSource(host: String) {
            writes += host
            current = host
        }
    }
}
