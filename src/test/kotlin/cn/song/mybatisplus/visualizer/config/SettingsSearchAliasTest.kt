package cn.song.mybatisplus.visualizer.config

import com.intellij.ide.ui.search.SearchableOptionProcessor
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File

/**
 * T-SettingsSearchCjkAlias：设置搜索对中文短词不命中的别名索引。
 *
 * 背景（docs/开发计划/20261217-2115-T-SettingsSearchCjkAlias-…-开发计划.md §一/§二）：
 * 沙盒真机在设置对话框全局搜索框输入「启动类」「模块名」返回 Nothing to show，而该行文案
 * 「在来源位置前显示模块名与启动类名（模块名#启动类名）」里确实含这两个词。根因是
 * **索引侧按分隔符切词**——中文长文案没有空格/标点，整句成一个词条，短词查询与之不等价；
 * 而插件页内搜索用 `contains`，所以同一句在页内能搜到 ⇒ 两套搜索语义不一致。
 *
 * 修法 = 给条目加「检索别名（alias）」通道（主 label 文案不动）：
 *  - 索引侧 `PluginSettingsSearchableOptionContributor` 把每个别名当**独立 text** 再注册一次
 *    （`hit` 仍用主 label），短词＝词条精确命中；
 *  - 页内搜索 `rebuildList` 通过 `searchEntryMatches` 把别名并入命中条件，两套搜索对齐。
 *
 * 本类三条判据（对应计划 §五 步骤 4 的 ①②③）：
 *  - ① 别名**真的存在**且含用户报障的短词：盘上双语 bundle 的 `<键>.alias` 可解析出非空清单，
 *    zh 含「启动类」「模块名」，en 含 main class / module；且**运行期条目**确实挂上了别名
 *    （全清单里有且只有该条目带别名）；
 *  - ② 命中语义正确：纯函数 `searchEntryMatches` 对「启动类」「模块名」命中该条目、对无意义词
 *    不命中；别名能独立贡献命中（只在别名里出现的词也能命中）；
 *    **索引侧真跑 Contributor**：每个别名都以 addOptions 独立注册一次，hit＝主 label；
 *  - ③ 别名清单自身干净：所有条目的别名无空白项、条目内无重复（重复注册会在索引里留同词多条）。
 *
 * **反向验证纪律**（计划 §五 步骤 5）：临时去掉 `buildSearchableFields()` 里该条目的别名注册
 * → ①②必红（别名清单空、索引里没有 alias 词条）；还原后全绿。两态读数留存于计划实施记录。
 *
 * 与既有守卫分工：`SettingsPanelSearchableGuardTest` 管「面板控件 ↔ 索引 label 配对」，
 * 本类管「索引短词通道」；`SettingsIdeSearchContributorTest` 钉主 label 的六参数注册，
 * 本类钉别名的追加注册，互补不重叠。
 */
class SettingsSearchAliasTest : BasePlatformTestCase() {

    private companion object {
        /** 本舱唯一挂别名的条目所在设置页 EP id（SQL 日志页）。 */
        const val ID_SQL_LOG = "cn.song.mybatisplus.visualizer.settings.sqlLog"

        /** 被修条目的文案键（label / tip / alias 三键前缀）。 */
        const val KEY = "settings.log.showLaunchIdentity"

        /** 用户报障的两个短词（沙盒 2026-12-17 18:26–20:34 实测 Nothign to show 的输入）。 */
        val REPORTED_SHORT_WORDS = listOf("启动类", "模块名")
    }

    /** 一次 addOptions 调用的六参数快照（与 SettingsIdeSearchContributorTest 同款语义）。 */
    private data class RecordedCall(
        val text: String,
        val path: String?,
        val hit: String?,
        val configurableId: String,
        val configurableDisplayName: String?,
        val applyStemming: Boolean,
    )

    /** 记录型 processor：把每次 addOptions 的六参数原样存下来。 */
    private class RecordingProcessor : SearchableOptionProcessor() {
        val calls = mutableListOf<RecordedCall>()

        override fun addOptions(
            text: String,
            path: String?,
            hit: String?,
            configurableId: String,
            configurableDisplayName: String?,
            applyStemming: Boolean,
        ) {
            calls += RecordedCall(text, path, hit, configurableId, configurableDisplayName, applyStemming)
        }
    }

    // ------------------------------------------------------------------
    // ① 别名存在（盘上文案 + 运行期挂载）
    // ------------------------------------------------------------------

    fun test本条目别名非空且含用户报障短词() {
        val zh = bundleValue("MpSqlVisualizerBundle_zh.properties", "$KEY.alias")
        val en = bundleValue("MpSqlVisualizerBundle.properties", "$KEY.alias")
        val zhAliases = PluginSettingsFolderConfigurable.parseAliasList(zh)
        val enAliases = PluginSettingsFolderConfigurable.parseAliasList(en)

        assertTrue("zh 别名清单不应为空（键 $KEY.alias）：\"$zh\"", zhAliases.isNotEmpty())
        assertTrue("en 别名清单不应为空（键 $KEY.alias）：\"$en\"", enAliases.isNotEmpty())
        for (word in REPORTED_SHORT_WORDS) {
            assertTrue(
                "zh 别名必须含用户报障的短词「$word」（实际：$zhAliases）——这是全局搜索命中的唯一入口",
                zhAliases.contains(word),
            )
        }
        assertTrue(
            "en 别名必须含 main class / module（实际：$enAliases）",
            enAliases.any { it.equals("main class", ignoreCase = true) } &&
                enAliases.any { it.equals("module", ignoreCase = true) },
        )
        assertEquals(
            "zh 别名按 `|` 拆分应为 5 项（计划 §三 定案清单）：$zhAliases",
            5,
            zhAliases.size,
        )
        assertEquals(
            "en 别名按 `|` 拆分应为 5 项（计划 §三 定案清单）：$enAliases",
            5,
            enAliases.size,
        )

        // 运行期挂载：别名必须真的从 bundle 流到索引条目上（否则索引侧无词条可注册）
        val withAliases = PluginSettingsFolderConfigurable.ideSearchEntries().filter { it.aliases.isNotEmpty() }
        assertEquals(
            "本轮只为 1 个条目挂别名（不为存量项批量补，计划 §二 影响面），实际挂载数：${withAliases.size}",
            1,
            withAliases.size,
        )
        val entry = withAliases.single()
        assertEquals("挂别名的条目必须指向 SQL 日志页", ID_SQL_LOG, entry.configurableId)
        assertTrue(
            "运行期别名应与盘上某一语言别名清单一致（索引清单按首次触达语言冻结）：" +
                "运行期=${entry.aliases} zh=$zhAliases en=$enAliases",
            entry.aliases == zhAliases || entry.aliases == enAliases,
        )
    }

    // ------------------------------------------------------------------
    // ② 命中语义（页内匹配纯函数 + 索引侧别名注册）
    // ------------------------------------------------------------------

    fun test匹配器对短词命中该条目而对无意义词不命中() {
        val zhLabel = bundleValue("MpSqlVisualizerBundle_zh.properties", KEY)
        val zhTip = bundleValue("MpSqlVisualizerBundle_zh.properties", "$KEY.tip")
        val zhAliases = PluginSettingsFolderConfigurable.parseAliasList(
            bundleValue("MpSqlVisualizerBundle_zh.properties", "$KEY.alias"),
        )
        for (word in REPORTED_SHORT_WORDS) {
            assertTrue(
                "页内搜索「$word」必须命中该条目（label/tip/别名任一通道）",
                PluginSettingsFolderConfigurable.searchEntryMatches(word, zhLabel, zhTip, zhAliases),
            )
        }
        assertFalse(
            "无意义词不应命中该条目",
            PluginSettingsFolderConfigurable.searchEntryMatches("不存在的词zzz", zhLabel, zhTip, zhAliases),
        )
    }

    fun test别名可独立贡献命中() {
        // 只在别名里出现、label/tip 都没有的词，必须靠别名通道命中——
        // 这是本任务对「中文长句整句成一个词条」缺口的真正补偿（而非靠 label 里本来就有那个词）
        val label = "Show module#main class before the source location"
        val tip = "On adds a fragment before the source file:line; off by default."
        val aliases = PluginSettingsFolderConfigurable.parseAliasList(
            bundleValue("MpSqlVisualizerBundle.properties", "$KEY.alias"),
        )
        val aliasOnlyWord = "launch class"
        assertFalse(
            "前置条件：该词不应出现在 label/tip 上（否则测不到别名通道）：$label / $tip",
            label.lowercase().contains(aliasOnlyWord) || tip.lowercase().contains(aliasOnlyWord),
        )
        assertFalse(
            "去掉别名后该词不应命中（反向判据：别名通道是唯一入口）",
            PluginSettingsFolderConfigurable.searchEntryMatches(aliasOnlyWord, label, tip, emptyList()),
        )
        assertTrue(
            "别名通道应让只在别名里出现的词命中（实际别名：$aliases）",
            PluginSettingsFolderConfigurable.searchEntryMatches(aliasOnlyWord, label, tip, aliases),
        )
        // 大小写与首尾空白不敏感（用户输入框原样传进来）
        assertTrue(
            "查询词应 trim + 忽略大小写",
            PluginSettingsFolderConfigurable.searchEntryMatches("  LAUNCH Class  ", label, tip, aliases),
        )
        assertFalse(
            "空查询不命中任何条目（空态由 rebuildList 单独处理）",
            PluginSettingsFolderConfigurable.searchEntryMatches("   ", label, tip, aliases),
        )
    }

    fun test索引侧逐别名独立注册且hit用主label() {
        val entry = PluginSettingsFolderConfigurable.ideSearchEntries()
            .single { it.configurableId == ID_SQL_LOG && it.aliases.isNotEmpty() }
        val processor = RecordingProcessor()
        PluginSettingsSearchableOptionContributor().processOptions(processor)

        val entries = PluginSettingsFolderConfigurable.ideSearchEntries()
        assertEquals(
            "主 label 每条一次 + 别名每个一次：总数应等于 entries.size + 别名总数",
            entries.size + entries.sumOf { it.aliases.size },
            processor.calls.size,
        )
        for (alias in entry.aliases) {
            val call = processor.calls.singleOrNull { it.text == alias }
            assertNotNull(
                "别名「$alias」必须作为**独立 text** 注册进索引（否则中文短词仍是死词）",
                call,
            )
            assertEquals(
                "别名「$alias」的 hit 必须用主 label（命中后用户要看清是哪个设置项）",
                entry.label,
                call!!.hit,
            )
            assertEquals("别名词条必须映射回本页 EP id", ID_SQL_LOG, call.configurableId)
            assertNull("path 恒 null（与主 label 注册一致）", call.path)
            assertFalse("applyStemming 恒 false（中文无词干化需求）", call.applyStemming)
        }
        // 主 label 自身的注册不得被别名挤掉或改形
        val main = processor.calls.first { it.text == entry.label }
        assertEquals("主 label 的 hit 仍是 tooltip（现状不变）", entry.tooltip, main.hit)
    }

    // ------------------------------------------------------------------
    // ③ 别名清单自身干净
    // ------------------------------------------------------------------

    fun test所有条目别名无空白项且条目内无重复() {
        for (entry in PluginSettingsFolderConfigurable.ideSearchEntries()) {
            val trimmed = entry.aliases.map { it.trim() }
            assertEquals(
                "别名不得有空串/首尾空白（条目：${entry.label}）：${entry.aliases}",
                trimmed,
                entry.aliases,
            )
            assertTrue(
                "别名不得为空串（条目：${entry.label}）：${entry.aliases}",
                entry.aliases.none { it.isEmpty() },
            )
            assertEquals(
                "同一条目内别名不得重复（重复注册会在索引里留同词多条，条目：${entry.label}）：${entry.aliases}",
                entry.aliases.distinct().size,
                entry.aliases.size,
            )
            assertTrue(
                "别名不得整串含 `|`（bundle 用 `|` 分隔，漏拆说明解析链断了，条目：${entry.label}）",
                entry.aliases.none { it.contains('|') },
            )
        }
    }

    // ------------------------------------------------------------------
    // 夹具：盘上双语 bundle 取值（语言无关，避开索引清单的语言冻结）
    // ------------------------------------------------------------------

    private fun bundleValue(file: String, key: String): String {
        val f = repoRoot().resolve("src/main/resources/messages/$file")
        check(f.isFile) { "bundle 文件应存在: $f" }
        for (raw in f.readLines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue
            val idx = line.indexOf('=')
            if (idx <= 0) continue
            if (line.substring(0, idx).trim() == key) return line.substring(idx + 1).trimStart()
        }
        error("bundle $file 缺键 $key（新增文案必须双语成对登记）")
    }

    /** 仓库根定位：测试工作目录可能是模块目录，逐级上溯找 `src/main/kotlin`。 */
    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }
}
