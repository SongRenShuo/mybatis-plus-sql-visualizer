// K2J-Sync182 遗留（发行态，不硬修）：update/update.json 仍指 2026.10.31-beta.2，
// 内测清单已推进 2026.12.12-beta.1；两份清单需由发行流程同步生成，禁止测试侧代改。
package cn.song.mybatisplus.visualizer.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 内测通道两份清单的同步守卫。
 *
 * 两个文件各自服务一条装机路径，必须指向同一个内测版：
 *  - `update/plugins.xml`：自定义插件仓库清单（IDE 里登记的仓库地址，动态装机走它）；
 *  - `update/update.json`：设置页「更新」分区读的清单。
 *
 * 2026-12-13 实测过一次脱节：清单停在 2026.12.10-beta.1，update.json 已经是 2026.12.12-beta.1，
 * 而 `dev-support/repo/validate-plugins-xml.py` 当时对这一档只打 [INFO]，发版时没人察觉。
 * 校验器只在发行清单 RC-R3b 里人工跑，这里把同一条判据做成测试，随每次推送都跑。
 *
 * 判据与校验器第 5 段一致：清单**最新条目**（按语义序）的版本等于 update.json 的 version；
 * 相等时再比下载地址。读不出内容（坏 JSON / 坏 XML / 没有条目）同样算违规，不静默放行。
 *
 * 反向验证锚点：本文件「自证_」用例把事故形态（清单落后一个内测版）喂进
 * [channelDriftViolations]，必须恰好报一条并点名两个版本。
 */
class UpdateChannelSyncGuardTest {

    /**
     * 判定内核：两份清单不同步时返回违规说明，空列表表示同步。
     *
     * 「最新」按生成器 `gen-plugins-xml.py` 的 `semver_key` 取（见 [compareVersions]），
     * 不看书写顺序——平台从仓库清单里挑的是可用的最高版本。
     */
    internal fun channelDriftViolations(pluginsXml: String, updateJson: String): List<String> {
        val out = mutableListOf<String>()
        val manifest = UpdateManifest.parseManifest(updateJson)
        if (manifest == null) {
            out += "update/update.json 不是合法 JSON，或缺必填的 version / downloadUrl"
        }
        val entries = runCatching { pluginEntries(pluginsXml) }
            .getOrElse { e ->
                out += "update/plugins.xml 不是合法 XML：${e.message}"
                emptyList()
            }
        if (entries.isEmpty() && out.isEmpty()) {
            out += "update/plugins.xml 里一个 <plugin> 条目都没有"
        }
        val newest = entries.maxWithOrNull { a, b -> compareVersions(a.version, b.version) }
        if (manifest != null && newest != null) {
            if (newest.version != manifest.version()) {
                out += "内测清单最新条目是 ${newest.version}，update/update.json 是 ${manifest.version()}" +
                    "（两份要一起推进：先改 update/update.json，再对最新内测包重跑生成器，见发行清单 RC-R3b）"
            } else if (newest.url != manifest.downloadUrl()) {
                out += "版本同为 ${manifest.version()}，下载地址不一致：" +
                    "清单 ${newest.url} / update.json ${manifest.downloadUrl()}"
            }
        }
        return out
    }

    private data class PluginEntry(val version: String, val url: String)

    /** 清单条目：`<plugin id url version size>` 的属性布局（平台 RepositoryContentHandler 读的那几个）。 */
    private fun pluginEntries(pluginsXml: String): List<PluginEntry> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        // 清单不该带 DTD；带了就不联网去取，直接判非法
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.isExpandEntityReferences = false
        val doc: Document = factory.newDocumentBuilder().parse(InputSource(StringReader(pluginsXml)))
        val nodes = doc.getElementsByTagName("plugin")
        return (0 until nodes.length).mapNotNull { i ->
            val attrs = nodes.item(i).attributes
            val version = attrs.getNamedItem("version")?.nodeValue?.trim().orEmpty()
            if (version.isEmpty()) null
            else PluginEntry(version, attrs.getNamedItem("url")?.nodeValue?.trim().orEmpty())
        }
    }

    /**
     * 与生成器 `semver_key` 同口径的版本比较：主版本各段按数值（非数字段记 0、缺段补 0），
     * 同一主版本下带 pre-release 的小于正式版，pre-release 各段数字按数值、其余按字典序。
     */
    private fun compareVersions(a: String, b: String): Int {
        val (mainA, preA) = splitPre(a)
        val (mainB, preB) = splitPre(b)
        val partsA = mainParts(mainA)
        val partsB = mainParts(mainB)
        for (i in 0 until maxOf(partsA.size, partsB.size)) {
            val x = partsA.getOrElse(i) { 0 }
            val y = partsB.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        val releaseA = if (preA.isEmpty()) 1 else 0
        val releaseB = if (preB.isEmpty()) 1 else 0
        if (releaseA != releaseB) return releaseA.compareTo(releaseB)
        val tokensA = preParts(preA)
        val tokensB = preParts(preB)
        for (i in 0 until minOf(tokensA.size, tokensB.size)) {
            val c = comparePreToken(tokensA[i], tokensB[i])
            if (c != 0) return c
        }
        return tokensA.size.compareTo(tokensB.size)
    }

    private fun splitPre(version: String): Pair<String, String> =
        version.split("-", limit = 2).let { it[0] to it.getOrElse(1) { "" } }

    private fun mainParts(main: String): List<Int> =
        main.split(".").map { token ->
            if (token.isNotEmpty() && token.all { it.isDigit() }) token.toIntOrNull() ?: 0 else 0
        }

    /** pre-release 各段：数字段记 (1, 数值)，其余记 (0, 原文)——数字段与文字段先比第一元。 */
    private fun preParts(pre: String): List<Pair<Int, Any>> =
        pre.split(".").filter { it.isNotEmpty() }.map { token ->
            token.toIntOrNull()?.let { 1 to it } ?: (0 to token)
        }

    private fun comparePreToken(x: Pair<Int, Any>, y: Pair<Int, Any>): Int {
        if (x.first != y.first) return x.first.compareTo(y.first)
        return if (x.first == 1) {
            (x.second as Int).compareTo(y.second as Int)
        } else {
            (x.second as String).compareTo(y.second as String)
        }
    }

    /** 从 user.dir 逐级上溯定位仓库根（本仓守卫惯例，见 BundleParityGuardTest）。 */
    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    // ------------------------------------------------------------------
    // 仓库现状
    // ------------------------------------------------------------------

    @Test
    fun `仓库内测清单最新条目与updateJson同版同址`() {
        val root = repoRoot()
        val violations = channelDriftViolations(
            root.resolve("update/plugins.xml").readText(Charsets.UTF_8),
            root.resolve("update/update.json").readText(Charsets.UTF_8),
        )
        assertTrue(
            "内测通道两份清单不同步：\n" + violations.joinToString("\n") { "  - $it" },
            violations.isEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // 自证：合成样本喂进同一个判定内核
    // ------------------------------------------------------------------

    /** 一条清单条目，属性布局与真实清单一致。 */
    private fun entry(version: String, url: String = "https://example.invalid/$version.zip") =
        """  <plugin id="cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer" url="$url" version="$version" size="9130995">
    <idea-version since-build="243" until-build="*" />
    <name>MyBatis SQL Visualizer</name>
  </plugin>"""

    private fun pluginsXml(vararg entries: String) =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<plugins>\n${entries.joinToString("\n")}\n</plugins>\n"

    private fun manifest(version: String, url: String = "https://example.invalid/$version.zip") =
        """{"version": "$version", "downloadUrl": "$url", "publishDate": "2026-12-11", "sinceBuild": "243"}"""

    @Test
    fun `自证_事故形态_清单落后一个内测版必报`() {
        val violations = channelDriftViolations(
            pluginsXml(entry("2026.12.10-beta.1", "https://example.invalid/old.zip")),
            manifest("2026.12.12-beta.1", "https://example.invalid/new.zip"),
        )
        assertEquals(1, violations.size)
        assertTrue(violations.single(), violations.single().contains("2026.12.10-beta.1"))
        assertTrue(violations.single(), violations.single().contains("2026.12.12-beta.1"))
    }

    @Test
    fun `自证_清单比updateJson新同样算不同步`() {
        val violations = channelDriftViolations(
            pluginsXml(entry("2026.12.12-beta.1")),
            manifest("2026.12.10-beta.1"),
        )
        assertEquals(1, violations.size)
    }

    @Test
    fun `自证_同版同址零违规`() {
        val violations = channelDriftViolations(pluginsXml(entry("2026.12.12-beta.1")), manifest("2026.12.12-beta.1"))
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun `自证_同版不同址必报`() {
        val violations = channelDriftViolations(
            pluginsXml(entry("2026.12.12-beta.1", "https://example.invalid/a.zip")),
            manifest("2026.12.12-beta.1", "https://example.invalid/b.zip"),
        )
        assertEquals(1, violations.size)
        assertTrue(violations.single(), violations.single().contains("https://example.invalid/a.zip"))
        assertTrue(violations.single(), violations.single().contains("https://example.invalid/b.zip"))
    }

    @Test
    fun `自证_多条目按语义序取最新_不看书写顺序`() {
        // 最新的写在最前，末尾是最旧的内测版，中间夹一个旧正式版
        val xml = pluginsXml(entry("2026.12.12-beta.1"), entry("2026.12.3"), entry("2026.12.10-beta.1"))
        assertEquals(emptyList<String>(), channelDriftViolations(xml, manifest("2026.12.12-beta.1")))
        assertEquals(1, channelDriftViolations(xml, manifest("2026.12.10-beta.1")).size)
        assertEquals(1, channelDriftViolations(xml, manifest("2026.12.3")).size)
    }

    @Test
    fun `自证_正式版高于同号内测版`() {
        val xml = pluginsXml(entry("2026.12.10-beta.1"), entry("2026.12.10"))
        assertEquals(emptyList<String>(), channelDriftViolations(xml, manifest("2026.12.10")))
        assertEquals(1, channelDriftViolations(xml, manifest("2026.12.10-beta.1")).size)
    }

    @Test
    fun `自证_内测序号按数值比_beta10高于beta2`() {
        val xml = pluginsXml(entry("2026.12.10-beta.2"), entry("2026.12.10-beta.10"))
        assertEquals(emptyList<String>(), channelDriftViolations(xml, manifest("2026.12.10-beta.10")))
        assertEquals(1, channelDriftViolations(xml, manifest("2026.12.10-beta.2")).size)
    }

    @Test
    fun `自证_描述里的仿冒条目不算数`() {
        // 描述的 CDATA 里出现形似条目的文字：按标签名正则抓 version 的做法会把它当成 2099.1.1
        val url = "https://example.invalid/2026.12.12-beta.1.zip"
        val xml = pluginsXml(
            """  <plugin id="cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer" url="$url" version="2026.12.12-beta.1" size="1">
    <description><![CDATA[手把手：<plugin id="fake" url="https://evil.invalid/x.zip" version="2099.1.1" size="1"> 这样写会被正则当成条目]]></description>
  </plugin>""",
        )
        assertEquals(emptyList<String>(), channelDriftViolations(xml, manifest("2026.12.12-beta.1", url)))
    }

    @Test
    fun `自证_坏输入不得静默放行`() {
        val good = pluginsXml(entry("2026.12.12-beta.1"))
        assertTrue(channelDriftViolations(good, "not json").isNotEmpty())
        assertTrue(channelDriftViolations(good, """{"version":"2026.12.12-beta.1"}""").isNotEmpty())
        assertTrue(channelDriftViolations("<plugins></plugins>", manifest("2026.12.12-beta.1")).isNotEmpty())
        assertTrue(channelDriftViolations("<plugins>", manifest("2026.12.12-beta.1")).isNotEmpty())
        assertTrue(channelDriftViolations("", manifest("2026.12.12-beta.1")).isNotEmpty())
    }
}
