package cn.song.mybatisplus.visualizer.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 安装前置门单测（T-MultiCopy T2，计划 §四/§五 A1）。
 *
 * 被测入口是 [DynamicInstallSupport.copiesGate]——两条安装路径（动态热替换
 * [DynamicInstallSupport.install] 与回退重启脚本 [PlatformPluginInstaller.installRestartScript]）
 * 共用的**同一个**判据，本身只吃参数注入的临时插件根、不触平台 API、不调度任何启动脚本，
 * 故可直接单测。
 *
 * 现场造法照真机（计划 §2.3/§十）：`plugins/` 下除正式目录外还有携带同一 `<id>` 的 `.backup-*`
 * 目录，263 平台扫目录时**没有点号过滤**，于是这些副本照样被加载——它们必须在安装被放行前先被拦下。
 *
 * T4 之后门的行为分两段：命中副本先**自动隔离**（[DynamicInstallSupport.copiesQuarantiner]），
 * 移得动就放行让安装继续（不再要求用户点「隔离并重试」），移不动才返回 `BlockedByCopies`。
 * 用例里默认把接缝换成「抛异常」＝模拟副本被占用，所以「应拦」用例断言的正是**回退路径**；
 * [autoQuarantinesThenAllowsInstall] 用假接缝断言自动路径。
 *
 * 反向验证纪律（计划 §六 Rv2 口径）：把 [DynamicInstallSupport.copiesGate] 改成恒返回 null 后，
 * [blocksFormalPlusTwoDotCopies] / [blocksDotCopiesWithoutFormalDir] 两条「应拦」用例会红；
 * 把自动隔离那段删掉（直接返回 BlockedByCopies）后，[autoQuarantinesThenAllowsInstall] 会红。
 */
class PluginCopiesGateTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val ourId = UpdateSource.PLUGIN_ID

    /** 用例跑完把接缝还原成生产实现，免得污染同 JVM 的其他用例。 */
    private lateinit var productionQuarantiner: (List<PluginCopy>, Path) -> Path

    @Before
    fun stubQuarantineAsLocked() {
        productionQuarantiner = DynamicInstallSupport.copiesQuarantiner
        // 默认模拟「副本被占用、移不动」：这样既不会让用例往真实配置目录写盘，
        // 也让所有「应拦」用例稳定走回退路径。
        DynamicInstallSupport.copiesQuarantiner = { _, _ -> throw IOException("用例内不移动目录") }
    }

    @After
    fun restoreQuarantiner() {
        DynamicInstallSupport.copiesQuarantiner = productionQuarantiner
    }

    /** 每个用例独立的临时插件根。 */
    private val pluginsRoot: Path
        get() = Files.createDirectories(tmp.root.toPath().resolve("plugins"))

    // ------------------------------------------------------------------
    // 夹具（与 PluginCopiesTest 同形：真实 plugin.xml + lib/*.jar 布局）
    // ------------------------------------------------------------------

    private fun pluginXml(id: String = ourId, version: String = "2026.12.5-beta.1"): String = """
        <idea-plugin>
            <id>$id</id>
            <name>MyBatis SQL Visualizer</name>
            <version>$version</version>
            <idea-version since-build="243.*"/>
        </idea-plugin>
    """.trimIndent()

    /** jar 内写一份 `META-INF/plugin.xml`（IPGP buildPlugin 布局的内层形态）。 */
    private fun writeJar(target: Path, xml: String) {
        target.parent?.let { Files.createDirectories(it) }
        ZipOutputStream(Files.newOutputStream(target)).use { zip ->
            zip.putNextEntry(ZipEntry("META-INF/plugin.xml"))
            zip.write(xml.toByteArray())
            zip.closeEntry()
        }
    }

    /** 标准安装形态：`<dir>/lib/x.jar`，描述符在 jar 内。返回插件目录。 */
    private fun pluginDir(
        root: Path,
        dirName: String,
        version: String,
        id: String = ourId,
    ): Path {
        val dir = Files.createDirectories(root.resolve(dirName))
        writeJar(dir.resolve("lib").resolve("x.jar"), pluginXml(id, version))
        return dir
    }

    // ------------------------------------------------------------------
    // ① 正式目录 + 两个点号副本（真机现场）→ 必须拦
    // ------------------------------------------------------------------

    @Test
    fun blocksFormalPlusTwoDotCopies() {
        val plugins = pluginsRoot
        pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1")
        val backupBeta1 = pluginDir(plugins, ".backup-mybatis-beta1-20261205", "2026.12.5-beta.1")
        val backupBeta2 = pluginDir(plugins, ".backup-mybatis-beta2-20261205", "2026.12.5-beta.2")

        val blocked = DynamicInstallSupport.copiesGate(plugins)

        assertNotNull("正式目录 + 点号副本必须被前置门拦下（平台卸载只排一份描述符）", blocked)
        // 正式目录不在清单里——只报需要隔离的副本
        assertEquals(listOf(backupBeta1.toString(), backupBeta2.toString()), blocked!!.dirs)
    }

    // ------------------------------------------------------------------
    // ② 只有正式目录 → 放行
    // ------------------------------------------------------------------

    @Test
    fun allowsFormalDirAlone() {
        pluginDir(pluginsRoot, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1")

        assertNull("单份正式安装是正常现场，门必须放行", DynamicInstallSupport.copiesGate(pluginsRoot))
    }

    // ------------------------------------------------------------------
    // ③ 只有点号副本、无正式目录 → 必须拦（重启只会把副本装回来）
    // ------------------------------------------------------------------

    @Test
    fun blocksDotCopiesWithoutFormalDir() {
        val plugins = pluginsRoot
        val copy = pluginDir(plugins, ".backup-mybatis-beta2-20261205", "2026.12.5-beta.2")

        val blocked = DynamicInstallSupport.copiesGate(plugins)

        assertNotNull("正式目录缺失但副本还在跑 = formalMissingButOthersPresent，必须拦", blocked)
        assertEquals(listOf(copy.toString()), blocked!!.dirs)
    }

    // ------------------------------------------------------------------
    // ④ 只有别人家插件 → 放行
    // ------------------------------------------------------------------

    @Test
    fun allowsOtherPluginsOnly() {
        val plugins = pluginsRoot
        pluginDir(plugins, "some-other-plugin", "1.0.0", id = "com.example.other")
        // 前缀相似但 id 不等：逐字比较才不误判（判据是描述符 id，不是目录名）
        pluginDir(plugins, "mpvs-copy-similar", "2.0.0", id = "$ourId-extra")

        assertNull("别人家插件不算本插件副本", DynamicInstallSupport.copiesGate(plugins))
    }

    // ------------------------------------------------------------------
    // ⑤ 不可读 / 损坏 zip → 放行且不抛（门不能把正常安装搞挂）
    // ------------------------------------------------------------------

    @Test
    fun corruptOrUnreadableDirDoesNotBlockOrThrow() {
        val plugins = pluginsRoot
        // 损坏 zip：看似本插件目录，但 jar 内容不是 zip
        val brokenLib = Files.createDirectories(plugins.resolve(".backup-broken-20261205").resolve("lib"))
        Files.write(brokenLib.resolve("x.jar"), byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x00, 0x01))
        // 描述符不可读（目录冒充 plugin.xml）
        val weird = Files.createDirectories(plugins.resolve(".backup-weird-20261205").resolve("META-INF"))
        Files.createDirectories(weird.resolve("plugin.xml"))

        val blocked = runCatching { DynamicInstallSupport.copiesGate(plugins) }

        assertTrue("体检异常必须收敛成不阻断，不得抛出: $blocked", blocked.isSuccess)
        assertNull("认不出本插件副本 ⇒ 回落既有安装行为", blocked.getOrNull())
    }

    /** 接缝独立于调用方：插件根整个不存在（首次安装/沙盒）时同样不抛、不拦。 */
    @Test
    fun missingPluginsRootDoesNotBlockOrThrow() {
        val absent = tmp.root.toPath().resolve("no-such-plugins-root")

        val blocked = runCatching { DynamicInstallSupport.copiesGate(absent) }

        assertTrue("插件根不存在时不得抛出: $blocked", blocked.isSuccess)
        assertNull(blocked.getOrNull())
    }

    // ------------------------------------------------------------------
    // ⑥ T4 自动隔离：移得动就直接放行，不让用户再点一次「隔离并重试」
    // ------------------------------------------------------------------

    @Test
    fun autoQuarantinesThenAllowsInstall() {
        val plugins = pluginsRoot
        pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1")
        val backup = pluginDir(plugins, ".backup-mybatis-beta1-20261208", "2026.12.7-beta.1")

        val moved = mutableListOf<String>()
        DynamicInstallSupport.copiesQuarantiner = { others, _ ->
            moved += others.map { it.dir.toString() }
            tmp.root.toPath().resolve("quarantine/20261208-171139")
        }

        val blocked = DynamicInstallSupport.copiesGate(plugins)

        assertNull("自动隔离成功就该直接放行安装，不该再拦", blocked)
        assertEquals("自动隔离必须把副本清单整份交给隔离动作，不得漏项", listOf(backup.toString()), moved)
    }

    /** 只有副本、正式目录缺失时同样自动隔离后放行（否则重启只会把副本装回来）。 */
    @Test
    fun autoQuarantinesWhenFormalDirMissing() {
        val plugins = pluginsRoot
        val copy = pluginDir(plugins, ".backup-mybatis-beta2-20261205", "2026.12.5-beta.2")

        val moved = mutableListOf<String>()
        DynamicInstallSupport.copiesQuarantiner = { others, _ ->
            moved += others.map { it.dir.toString() }
            tmp.root.toPath().resolve("quarantine/20261208-171200")
        }

        assertNull(DynamicInstallSupport.copiesGate(plugins))
        assertEquals(listOf(copy.toString()), moved)
    }

    /** 单份正式安装不该触发隔离动作（别为正常现场白建隔离目录）。 */
    @Test
    fun normalInstallNeverCallsQuarantiner() {
        pluginDir(pluginsRoot, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1")

        var called = false
        DynamicInstallSupport.copiesQuarantiner = { _, _ ->
            called = true
            tmp.root.toPath()
        }

        assertNull(DynamicInstallSupport.copiesGate(pluginsRoot))
        assertTrue("正常现场不该调用隔离动作", !called)
    }
}
