package cn.song.mybatisplus.visualizer.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 副本体检与一键隔离单测（T-MultiCopy T1 + T3 隔离动作，计划 §四/§五 A1）。
 *
 * 现场造法照真机（计划 §2.3）：`plugins/` 下除正式目录外还有携带同一 `<id>` 的 `.backup-*` 目录，
 * 平台照样把它们当插件加载（263 的目录枚举没有点号过滤），于是动态卸载只排掉一份描述符 →
 * 后置校验否决 → 恒回退重启。所以「点号目录也要被认出来」是本册的核心判据。
 *
 * 反向验证纪律（计划 §六 Rv1 口径「恰 1 红」）：**只有** [detectsFormalAndDotBackups] 依赖
 * 「扫点号目录」这一行为，其余用例的副本目录刻意用非点号名——这样把 `detect` 的点号目录跳过后
 * 恰好 1 红（其余用例仍各自独立），不会出现「一处改坏、多红互相遮蔽」的假读数。
 * id 判据由 [ignoresOtherPlugins] 与 [formalDirNameAloneIsNotEnough] 两个用例独立把守
 * （把 id 判定改成恒 true 时应有多红）。
 *
 * 体检/隔离都只吃参数注入的临时插件根；隔离落点根按契约固定为
 * `PathManager.getConfigDir()/mpvs-quarantine`（插件根之外），故每个用例用唯一 [stamp]
 * 落盘并在 [cleanQuarantine] 里清掉，互不踩。
 */
class PluginCopiesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val ourId = UpdateSource.PLUGIN_ID

    /** 本用例内已用过的隔离 stamp（@After 清理，避免污染测试沙盒配置目录）。 */
    private val usedStamps = mutableListOf<String>()

    /** 每个用例独立的临时插件根（TemporaryFolder 每方法一份）。 */
    private val pluginsRoot: Path
        get() = Files.createDirectories(tmp.root.toPath().resolve("plugins"))

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 真实 plugin.xml 形态（只保留判据用到的 id/version）。 */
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
            zip.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
            zip.write("Manifest-Version: 1.0\r\n".toByteArray())
            zip.closeEntry()
        }
    }

    /** 标准安装形态：`<dir>/lib/<jar>`，描述符在 jar 内。返回副本目录。 */
    private fun pluginDir(
        root: Path,
        dirName: String,
        version: String,
        id: String = ourId,
    ): Path {
        val dir = Files.createDirectories(root.resolve(dirName))
        writeJar(dir.resolve("lib").resolve("mybatis-plus-sql-visualizer-$version.jar"), pluginXml(id, version))
        return dir
    }

    private fun uniqueStamp(): String = "test-${UUID.randomUUID().toString().take(8)}".also { usedStamps.add(it) }

    @After
    fun cleanQuarantine() {
        val root = runCatching { PluginCopies.defaultQuarantineRoot() }.getOrNull() ?: return
        for (stamp in usedStamps) {
            runCatching { deleteRecursively(root.resolve(stamp)) }
        }
        usedStamps.clear()
    }

    private fun deleteRecursively(path: Path) {
        if (!Files.exists(path)) return
        Files.walk(path).use { stream -> stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }

    // ------------------------------------------------------------------
    // ① 1 正式 + 2 个点号备份（真机现场）
    // ------------------------------------------------------------------

    @Test
    fun detectsFormalAndDotBackups() {
        val plugins = pluginsRoot
        val formal = pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1")
        val backupBeta1 = pluginDir(plugins, ".backup-mybatis-beta1-20261205", "2026.12.5-beta.1")
        val backupBeta2 = pluginDir(plugins, ".backup-mybatis-beta2-20261205", "2026.12.5-beta.2")

        val copies = PluginCopies.detect(plugins)

        // 正式目录按「目录名恰为 INSTALL_DIR_NAME」认领
        assertEquals(formal, copies.formal?.dir)
        assertEquals("2026.12.7-beta.1", copies.formal?.version)
        assertTrue("lib/*.jar 布局应记下携带描述符的 jar", copies.formal?.jar != null)
        // 点号备份必须被认出来（本题关键：平台不跳过点号目录，我们也不能跳）
        assertEquals(listOf(backupBeta1, backupBeta2), copies.others.map { it.dir })
        assertEquals(listOf("2026.12.5-beta.1", "2026.12.5-beta.2"), copies.others.map { it.version })
        assertTrue(copies.others.all { it.jar != null })
        assertTrue(copies.hasDuplicates)
        assertFalse(copies.formalMissingButOthersPresent)
    }

    // ------------------------------------------------------------------
    // ② 只有备份、无正式目录
    // ------------------------------------------------------------------

    @Test
    fun detectsCopiesWhenFormalDirMissing() {
        val plugins = pluginsRoot
        val copy = pluginDir(plugins, "mpvs-copy-20261205", "2026.12.5-beta.2")

        val copies = PluginCopies.detect(plugins)

        assertNull("正式目录缺失", copies.formal)
        assertEquals(listOf(copy), copies.others.map { it.dir })
        assertTrue(copies.hasDuplicates)
        assertTrue("正式目录缺失但插件仍在跑（真机 13:04/13:16 那种）", copies.formalMissingButOthersPresent)
    }

    // ------------------------------------------------------------------
    // ③ 只有别人家插件（id 不匹配，应忽略）
    // ------------------------------------------------------------------

    @Test
    fun ignoresOtherPlugins() {
        val plugins = pluginsRoot
        pluginDir(plugins, "some-other-plugin", "1.0.0", id = "com.example.other")
        // 前缀相似但不等：逐字比较才不误判
        pluginDir(plugins, "mpvs-copy-similar", "2.0.0", id = "$ourId-extra")

        val copies = PluginCopies.detect(plugins)

        assertNull(copies.formal)
        assertTrue("别人家插件不算本插件副本: ${copies.others}", copies.others.isEmpty())
        assertFalse(copies.hasDuplicates)
        assertFalse(copies.formalMissingButOthersPresent)
    }

    /** 目录名恰是正式目录名、但描述符 id 是别人家 → 不算本插件（判据是 id 不是名字）。 */
    @Test
    fun formalDirNameAloneIsNotEnough() {
        val plugins = pluginsRoot
        pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "1.0.0", id = "com.example.other")

        val copies = PluginCopies.detect(plugins)

        assertNull(copies.formal)
        assertTrue(copies.others.isEmpty())
    }

    // ------------------------------------------------------------------
    // ④ 根级 META-INF/plugin.xml 布局
    // ------------------------------------------------------------------

    @Test
    fun detectsRootLevelDescriptor() {
        val plugins = pluginsRoot
        val dir = Files.createDirectories(plugins.resolve("mpvs-flat-20261205").resolve("META-INF"))
        Files.write(dir.resolve("plugin.xml"), pluginXml(version = "2026.11.17").toByteArray())

        val copies = PluginCopies.detect(plugins)

        assertNull(copies.formal)
        val copy = copies.others.single()
        assertEquals("mpvs-flat-20261205", copy.dir.fileName.toString())
        assertEquals("2026.11.17", copy.version)
        assertNull("描述符来自目录根，没有携带它的 jar", copy.jar)
    }

    // ------------------------------------------------------------------
    // ⑤ 损坏 zip 跳过不抛
    // ------------------------------------------------------------------

    @Test
    fun skipsCorruptJarWithoutThrowing() {
        val plugins = pluginsRoot
        val brokenLib = Files.createDirectories(plugins.resolve("mpvs-broken-20261205").resolve("lib"))
        Files.write(brokenLib.resolve("broken.jar"), byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x00, 0x01))
        // 同现场还有一份正常副本：坏 jar 不得中断整次扫描
        pluginDir(plugins, "mpvs-copy-ok-20261205", "2026.12.5-beta.2")

        val copies = PluginCopies.detect(plugins)

        assertEquals(listOf("mpvs-copy-ok-20261205"), copies.others.map { it.dir.fileName.toString() })
    }

    // ------------------------------------------------------------------
    // ⑥ 隔离：源没了、目标在、plugins 里不再有该 id 副本
    // ------------------------------------------------------------------

    @Test
    fun quarantineMovesCopiesOutOfPluginsDir() {
        val plugins = pluginsRoot
        val formal = pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1")
        val copyA = pluginDir(plugins, "mpvs-copy-a", "2026.12.5-beta.1")
        val copyB = pluginDir(plugins, "mpvs-copy-b", "2026.12.5-beta.2")
        val stamp = uniqueStamp()
        val before = PluginCopies.detect(plugins)
        assertEquals(2, before.others.size)

        val root = PluginCopies.quarantine(before.others, plugins, stamp)

        // 落点根 = <config>/mpvs-quarantine/<stamp>（插件根之外）
        assertEquals(
            PluginCopies.defaultQuarantineRoot().resolve(stamp).toAbsolutePath().normalize(),
            root.toAbsolutePath().normalize(),
        )
        assertFalse("落点根不能落在插件目录里", root.toAbsolutePath().normalize().startsWith(plugins.toAbsolutePath().normalize()))
        // 源目录已移走，目标目录带原目录名与内容
        assertFalse(Files.exists(copyA))
        assertFalse(Files.exists(copyB))
        assertTrue(Files.isDirectory(root.resolve("mpvs-copy-a").resolve("lib")))
        assertTrue(Files.isDirectory(root.resolve("mpvs-copy-b").resolve("lib")))
        // 正式目录原地不动（只隔离 others）
        assertTrue(Files.isDirectory(formal))
        // 复检：plugins 里不再有该 id 的其他副本
        val after = PluginCopies.detect(plugins)
        assertTrue("隔离后不应再有同 id 副本: ${after.others}", after.others.isEmpty())
        assertEquals(formal, after.formal?.dir)
    }

    // ------------------------------------------------------------------
    // ⑦ 越界目录被拒绝
    // ------------------------------------------------------------------

    @Test
    fun quarantineRejectsSourceOutsidePluginsDir() {
        val plugins = pluginsRoot
        val outsideDir = Files.createDirectories(tmp.root.toPath().resolve("outside-copy"))
        val outsideJar = outsideDir.resolve("lib").resolve("x.jar")
        writeJar(outsideJar, pluginXml(version = "2026.12.5-beta.1"))
        val rogue = PluginCopy(outsideDir, outsideJar, "2026.12.5-beta.1")
        val stamp = uniqueStamp()

        try {
            PluginCopies.quarantine(listOf(rogue), plugins, stamp)
            fail("插件根之外的目录必须被拒绝")
        } catch (expected: SecurityException) {
            // 期望：越界拒绝
        }

        assertTrue("越界时原目录一个都不能动", Files.isDirectory(outsideDir))
        assertTrue(Files.isRegularFile(outsideJar))
        assertFalse(
            "越界拒绝时不得留下落点根",
            Files.exists(PluginCopies.defaultQuarantineRoot().resolve(stamp)),
        )
    }

    // ------------------------------------------------------------------
    // 干净现场：单份正式副本不算多副本
    // ------------------------------------------------------------------

    @Test
    fun singleFormalCopyHasNoDuplicates() {
        val plugins = pluginsRoot
        val formal = pluginDir(plugins, UpdateSource.INSTALL_DIR_NAME, "2026.12.7-beta.1")

        val copies = PluginCopies.detect(plugins)

        assertEquals(formal, copies.formal?.dir)
        assertTrue(copies.others.isEmpty())
        assertFalse(copies.hasDuplicates)
        assertFalse(copies.formalMissingButOthersPresent)
    }

    // ------------------------------------------------------------------
    // 真机形态：描述符本身就超过 64KB（Marketplace 全量描述写在 plugin.xml 里）
    // ------------------------------------------------------------------

    /**
     * 2026-12-08 沙盒真机回归：真实 `plugin.xml` 实测 **114,676 字节**，而早期上限是 64KB
     * → `readBounded` 直接返回 null → 一个副本都认不出来 → 前置门形同不存在（安装仍落到「重启生效」）。
     *
     * 本用例把描述符撑到 120KB 复现真机形态：只要 id 在，就必须被认出来。
     * **这是本轮真因的回归判据**——把 [PluginCopies.MAX_DESCRIPTOR_BYTES] 改回 64KB 时本用例必红。
     */
    @Test
    fun detectsDescriptorLargerThan64Kb() {
        val plugins = pluginsRoot
        val big = pluginXml().replace(
            "</idea-plugin>",
            "<description>${"x".repeat(120 * 1024)}</description>\n</idea-plugin>",
        )
        assertTrue(
            "夹具描述符必须真的超过 64KB，否则用例失去判别力（实得 ${big.toByteArray().size} B）",
            big.toByteArray().size > 64 * 1024,
        )

        val formal = Files.createDirectories(plugins.resolve(UpdateSource.INSTALL_DIR_NAME))
        writeJar(formal.resolve("lib").resolve("mybatis-plus-sql-visualizer-2026.12.7-beta.1.jar"), big)
        val backup = Files.createDirectories(plugins.resolve(".backup-mybatis-beta1-20261208"))
        writeJar(backup.resolve("lib").resolve("mybatis-plus-sql-visualizer-2026.12.7-beta.1.jar"), big)

        val copies = PluginCopies.detect(plugins)

        assertEquals(formal, copies.formal?.dir)
        assertEquals(listOf(backup), copies.others.map { it.dir })
        assertTrue("大描述符现场必须判定为多副本（前置门的触发条件）", copies.hasDuplicates)
    }

    /** 阈值一致性：副本体检与安装包校验读的是同一种文件，上限漂移会把门悄悄关掉（本轮真因）。 */
    @Test
    fun descriptorBoundMatchesInstallValidation() {
        assertEquals(DynamicInstallSupport.MAX_DESCRIPTOR_XML_BYTES, PluginCopies.MAX_DESCRIPTOR_BYTES)
        assertTrue(
            "上限必须容得下真实描述符（2026-12-08 实测 114,676 B）",
            PluginCopies.MAX_DESCRIPTOR_BYTES >= 200 * 1024,
        )
    }
}
