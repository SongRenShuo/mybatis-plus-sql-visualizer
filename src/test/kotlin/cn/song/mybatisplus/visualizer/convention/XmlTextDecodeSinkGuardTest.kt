package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L115 守卫**：PSI `XmlText.text` 是**源文本**（实体原样），拿它生成 SQL 必须按 XML 规则解码。
 *
 * ## 守什么
 *
 * L115（T-XmlEntityDecode，2026-11-27 用户报「XML 中转义符解析有问题」）：`<sql id>` 片段预览的 SQL 里显示
 * `WHERE o.update_time &gt;= #{fromTime}`，真机执行必然语法错误。实测 `XmlText.text` 对
 * `&lt;`/`&gt;`/`&amp;`/`&apos;`/`&#62;`/`&#x3C;` **全部原样保留**（只有 `&quot;` 被平台提前解掉），
 * `<![CDATA[ … ]]>` 也是带包裹的字面全文；而 MyBatis 运行时由 XML 解析器还原实体 ⇒「直拼 PSI 原文」的链
 * 与真机语义分叉。mapper 语句链走 DOM（`SecureXml.parse`）本来就正确，所以缺口只在**直取 PSI 文本**的那些入口。
 *
 * 判据（[rawXmlTextSinkViolations]）：`XmlText` 源文本的**直取点**（`(child as? XmlText)?.text` /
 * `filterIsInstance<XmlText>().…text` 两种形态）所在函数里，必须出现解码通道令牌
 * ——[DECODE_SINK]（`decodeXmlTextSegment(` / `directTextOf(`）。仓内合规实现
 * `xml/XmlDirectText.directTextOf` 正是「CDATA 只剥包裹、普通文本段还原实体」，其余入口一律调它。
 *
 * ## 白名单（[RAW_SINK_EXEMPTIONS]）
 *
 * 直取点若**不喂 SQL**（首词判定、变更局部性判定、注入上下文识别），解码与否不影响产物——这类必须登记理由，
 * 且两道机械闸：① 理由不得为空；② 该函数必须**仍存在直取点**（改走解码后条目自动腐烂 → 红要求删除）。
 * 这不是「豁免掉麻烦」，而是把「新增的直取点必须被裁定一次是不是喂 SQL」变成结构性要求。
 *
 * ## 不守什么
 *
 * 1. **不判走 DOM 的链**（`SecureXml` / `PagesXmlParser` / `Document.text`）：那是另一套解析器，实体已由
 *    DOM 还原，与 L115 的分叉点无关。判据只认 `XmlText` 这个 PSI 类型名。
 * 2. **不判 `unwrapCdata` 单独使用**：只剥 CDATA **不**算合规解码（L115 反例第 2 条：只剥包裹仍会把
 *    `&gt;` 带进 SQL），故它不进 [DECODE_SINK]；正因如此 `firstNonBlankTextPrefix` 必须走白名单而不是
 *    「恰好含 unwrapCdata 就放行」。
 * 3. **不判「产物里还有没有 `&gt;`」**：那是端到端行为判据（真机/集成用例的地盘），源码扫描只能钉形态。
 */
class XmlTextDecodeSinkGuardTest {

    /**
     * 判定内核：直取 `XmlText` 源文本却没经解码通道、又未登记白名单的函数点集合。
     */
    internal fun rawXmlTextSinkViolations(
        files: List<Pair<String, String>>,
        exemptions: Map<String, String> = RAW_SINK_EXEMPTIONS,
    ): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            val code = LessonsSourceScan.commentFree(text)
            val fns = LessonsSourceScan.fnSites(code)
            for (m in RAW_SINK.findAll(code)) {
                val fn = LessonsSourceScan.enclosingFn(fns, m.range.first)
                val fnName = fn?.name ?: "<顶层>"
                if (exemptions.containsKey("$path#$fnName")) continue
                val body = fn?.body ?: code
                if (DECODE_SINK.containsMatchIn(body)) continue
                out += "$path:${LessonsSourceScan.lineOf(code, m.range.first)} `$fnName` 直取 `XmlText.text`" +
                    "（PSI 源文本）却没有经解码通道（`decodeXmlTextSegment(` / `directTextOf(`）——" +
                    "`&lt;`/`&gt;`/`&#62;` 会原样进 SQL，与真机 DOM 解码语义分叉（L115）"
            }
        }
        return out
    }

    /** 白名单反腐烂：空理由、或该 `路径#函数` 已无直取点（已改走解码）都要点名。 */
    internal fun staleRawSinkExemptions(
        files: List<Pair<String, String>>,
        exemptions: Map<String, String> = RAW_SINK_EXEMPTIONS,
    ): List<String> {
        val out = ArrayList<String>()
        for ((key, reason) in exemptions) {
            if (reason.isBlank()) {
                out += "$key 的白名单没有写理由——必须说明「这里的直取点为何不喂 SQL」"
            }
            val path = key.substringBeforeLast('#')
            val fnName = key.substringAfterLast('#', "")
            val text = files.firstOrNull { it.first == path }?.second ?: ""
            val code = LessonsSourceScan.commentFree(text)
            val fns = LessonsSourceScan.fnSites(code)
            val hits = RAW_SINK.findAll(code).any {
                (LessonsSourceScan.enclosingFn(fns, it.range.first)?.name ?: "<顶层>") == fnName
            }
            if (!hits) {
                out += "$key 已登记白名单，但该函数里已无 `XmlText.text` 直取点——已改走解码通道，删掉这条白名单"
            }
        }
        return out
    }

    @Test
    fun `XmlText源文本用于生成SQL时必须按XML规则解码`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿，不是合规证据",
            files.size >= 400,
        )
        val sinkSites = files.sumOf { (_, text) ->
            RAW_SINK.findAll(LessonsSourceScan.commentFree(text)).count()
        }
        assertTrue(
            "识别面异常：全仓只认出 $sinkSites 处 `XmlText` 源文本直取点（应 ≥ 2：解码实现自身 + 首词探测）" +
                "——识别规则退化时本判据会静默空转",
            sinkSites >= 2,
        )
        val violations = rawXmlTextSinkViolations(files)
        assertTrue(
            "L115：`XmlText.text`（PSI 源文本）被直取去拼 SQL 却没过解码通道。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
        val stale = staleRawSinkExemptions(files)
        assertTrue("L115 白名单腐烂：\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    /**
     * 自证：两种直取形态各必被点名 / 走 `directTextOf` 的不报 / 同文件另有解码的仍按**函数**判（不放过）/
     * 注释里提及不误报 / 白名单两道闸。
     */
    @Test
    fun `自证_直取XmlText原文必被点名而解码通道与白名单不误报`() {
        val castSink = """
            internal object SyntheticSqlText {
                fun extractSql(tag: XmlTag): String {
                    for (child in tag.children) {
                        val text = (child as? XmlText)?.text ?: continue
                        if (text.isNotEmpty()) return text.trim()
                    }
                    return ""
                }
            }
        """.trimIndent()
        val bad = rawXmlTextSinkViolations(listOf("synthetic/Raw.kt" to castSink), exemptions = emptyMap())
        assertEquals("`(child as? XmlText)?.text` 直取必须被点名：$bad", 1, bad.size)
        assertTrue("命中消息要指出函数名与行号：$bad", bad[0].contains("extractSql") && bad[0].startsWith("synthetic/Raw.kt:4"))

        val filterSink = """
            internal object SyntheticHbmQuery {
                fun namedQueryText(tag: XmlTag): String =
                    tag.children.filterIsInstance<XmlText>().joinToString("") { it.text }
            }
        """.trimIndent()
        val bad2 = rawXmlTextSinkViolations(listOf("synthetic/Filter.kt" to filterSink), exemptions = emptyMap())
        assertEquals("`filterIsInstance<XmlText>()…text` 直取必须被点名：$bad2", 1, bad2.size)

        val decoded = """
            internal object SyntheticDecoded {
                fun extractSql(tag: XmlTag): String = directTextOf(tag)
                fun namedQueryText(tag: XmlTag): String =
                    tag.children.filterIsInstance<XmlText>().joinToString("") { decodeXmlTextSegment(it.text) }
            }
        """.trimIndent()
        assertTrue(
            "走解码通道的两种写法都不得误报：${rawXmlTextSinkViolations(listOf("synthetic/Good.kt" to decoded), exemptions = emptyMap())}",
            rawXmlTextSinkViolations(listOf("synthetic/Good.kt" to decoded), exemptions = emptyMap()).isEmpty(),
        )

        // 同一文件里另一个函数有解码，不能救这个函数——判据按函数聚合。
        val mixed = """
            internal object SyntheticMixed {
                fun good(tag: XmlTag): String = directTextOf(tag)
                fun bad(tag: XmlTag): String = (tag.children.firstOrNull() as? XmlText)?.text ?: ""
            }
        """.trimIndent()
        val mixedHits = rawXmlTextSinkViolations(listOf("synthetic/Mixed.kt" to mixed), exemptions = emptyMap())
        assertEquals("同文件另有解码不得放过本函数的直取点：$mixedHits", 1, mixedHits.size)
        assertTrue("要点名的是 bad：$mixedHits", mixedHits[0].contains("bad"))

        // KDoc 里讲「XmlText.text 是源文本」是好事，不能把解释判成违规。
        val documented = """
            /**
             * 平台 `XmlText.text` 对 CDATA 返回带包裹的字面全文——故统一走 directTextOf。
             */
            internal object SyntheticDoc {
                fun note(tag: XmlTag): String = directTextOf(tag)
            }
        """.trimIndent()
        assertTrue(
            "注释里提及 `XmlText.text` 不得误报：${rawXmlTextSinkViolations(listOf("synthetic/Doc.kt" to documented), exemptions = emptyMap())}",
            rawXmlTextSinkViolations(listOf("synthetic/Doc.kt" to documented), exemptions = emptyMap()).isEmpty(),
        )
    }

    /** 自证：白名单的两道机械闸（空理由必红、已改走解码的条目必红）。 */
    @Test
    fun `自证_白名单必须带理由且改走解码后自动腐烂`() {
        val files = listOf(
            "synthetic/Probe.kt" to """
                internal object SyntheticProbe {
                    fun firstWord(tag: XmlTag): String? = (tag.children.firstOrNull() as? XmlText)?.text?.trim()
                    fun extractSql(tag: XmlTag): String = directTextOf(tag)
                }
            """.trimIndent(),
        )
        val reason = mapOf("synthetic/Probe.kt#firstWord" to "只做首词判定，产物不是 SQL 文本")
        assertTrue(
            "带理由的白名单应放行：${rawXmlTextSinkViolations(files, reason)}",
            rawXmlTextSinkViolations(files, reason).isEmpty(),
        )
        assertTrue(
            "带理由且仍有直取点的不算腐烂：${staleRawSinkExemptions(files, reason)}",
            staleRawSinkExemptions(files, reason).isEmpty(),
        )
        assertTrue(
            "空理由的白名单必须被点名：${staleRawSinkExemptions(files, mapOf("synthetic/Probe.kt#firstWord" to " "))}",
            staleRawSinkExemptions(files, mapOf("synthetic/Probe.kt#firstWord" to " "))
                .any { it.contains("没有写理由") },
        )
        assertTrue(
            "已改走解码的函数必须让白名单腐烂：${staleRawSinkExemptions(files, mapOf("synthetic/Probe.kt#extractSql" to "曾经直取"))}",
            staleRawSinkExemptions(files, mapOf("synthetic/Probe.kt#extractSql" to "曾经直取"))
                .any { it.contains("已无") },
        )
    }

    private companion object {
        /**
         * `XmlText` 源文本直取点两种形态：
         * ① 转型后取文本（`(child as? XmlText)?.text` / `as XmlText).text`）；
         * ② 筛出文本段后取文本（`filterIsInstance<XmlText>() … .text`，紧随 220 字符内出现 `.text`）。
         */
        val RAW_SINK = Regex(
            """\bas\s*\??\s*XmlText\s*\)\s*\??\s*\.\s*(?:text|getText)\b|""" +
                """\bfilterIsInstance\s*<\s*XmlText\s*>\s*\(\s*\)[\s\S]{0,220}?\.\s*text\b""",
        )

        /**
         * 合规解码通道（L115 正例指定的实现）。
         *
         * 刻意**不含** `unwrapCdata`：只剥 CDATA 包裹不还原实体，仍会把 `&gt;` 带进 SQL。
         */
        val DECODE_SINK = Regex("""\bdecodeXmlTextSegment\s*\(|\bdirectTextOf\s*\(""")

        /**
         * 不喂 SQL 的直取点白名单：`路径#函数名 → 理由`。
         *
         * 落地时刻真实树只有这一处：`xml/XmlInlineSqlDetector.firstNonBlankTextPrefix` 取首段非空文本判
         * `SELECT`/`WITH` 首词（`extractSqlText` 另走 `directTextOf`）。
         */
        val RAW_SINK_EXEMPTIONS: Map<String, String> = mapOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/xml/XmlInlineSqlDetector.kt#firstNonBlankTextPrefix" to
                "只做首词判定（SELECT/WITH）用：产物是判据不是 SQL 文本，实体是否还原不影响首词；" +
                "同文件的 extractSqlText 走 directTextOf",
        )
    }
}
