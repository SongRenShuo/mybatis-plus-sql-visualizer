package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L49 守卫**：横幅 / 告警必须在**重渲染**路径内重算，且风险判据取**未回填**的本轮产物。
 *
 * ## 守什么
 *
 * `SqlPreviewPanel.renderSql()` 是勾选/参数变更后的重渲染入口：同一份产物有两条更新路径——「开窗」
 * （`showResult`）与「勾选后重渲染」（`renderSql`）。由产物派生的呈现态（告警横幅、风险提示、缺失片段
 * 说明）只有 `updateMeta(result)` 会重算，而它消费的输入就是那三个字段：`xmlErrors` /
 * `ibatisRenderWarnings` / `writeRiskWarning`。判据两条：
 *
 *  1. **写这三个字段的分支必须收在 `updateMeta(` 上**——`when` 的每个顶层分支里,只要本分支给上述任一
 *     字段赋过值（＝本轮产物的呈现态变了），分支内就必须出现 `updateMeta(`。
 *     只写字段不刷 `updateMeta`＝横幅停在上一轮的判定（真机两处症状同因，见下）。
 *  2. **风险判据不得取回填后的产物**——`fullTableWriteRisk(…)` 的实参不得是**同一 `when` 分支里**喂给
 *     `showSql(…)` 的那份文本（回填会把参数值当字面量填进 SQL，值里出现 `where` 就会污染关键词判定）。
 *     取域按分支、不按整个函数体：四个分支各有一份同名 `base`，按函数体取域会把别的分支的实参算到本分支
 *     头上（2026-11-30 实测：XML 分支「判风险取 `base`、喂 showSql 的是 `filledMain`」这写法本身正确，
 *     却被「旧文本」分支的 `showSql(… base …)` 连带判红）。
 *
 * ## 证据（L49，2026-11-12 真机）
 *
 * `deleteByExample` 取消勾选 `_parameter != null` 后产物已从 `delete from CUST_ADDRESS WHERE ( {{…}} ? )`
 * 变成 `delete from CUST_ADDRESS`，面板上「预览未完整还原」照挂；反过来产物变成无 WHERE 的全表 DELETE
 * 时也**没有任何风险提示**。两个症状同因：`xmlErrors` 确实按帧刷新，但消费它的 `updateMeta` 只有
 * iBatis 分支调（XML 分支不调）。修法（T-PreviewBannerLiveRefresh）＝XML 分支结尾同样
 * `updateMeta(result)`，风险判据取 `base`（未回填）而不是 `filledMain`。
 *
 * ## 不守什么（不扩大）
 *
 * 1. **不要求每个分支都调 `updateMeta`**：批量/模型/旧文本三条分支不产生上面的三个字段（`batch` 链没有
 *    `xmlModel`，`writeRisk` 恒 null），强迫它们重算 meta 是「比规则更严」（L126）。
 * 2. **不判横幅文案本身**：文案与优先级由 `buildPreviewWarningLine` 等纯函数与平台 UI 测试覆盖。
 * 3. **不覆盖别的面板**：本条钉的是 `renderSql` 这条被真机打穿的重渲染路径；`showResult`/`showSql`
 *    不在此面（它们是开窗与写入，不是「勾选后重渲染」）。
 */
class PreviewBannerRerenderGuardTest {

    /** 判定内核：返回 `路径:行号` 的违规点集合。 */
    internal fun rerenderBranchViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            if (!path.endsWith(RENDER_FILE)) continue
            val fn = LessonsSourceScan.fnSites(code).firstOrNull { it.name == "renderSql" } ?: continue
            val whenIdx = Regex("""\bwhen\b""").find(fn.body)?.range?.first
            val fnsLine = fn.line
            if (whenIdx == null) {
                out += "$path:$fnsLine `renderSql` 里找不到 `when`——判据失效（重渲染分支结构变了），先修守卫"
                continue
            }
            val branches = LessonsSourceScan.whenBranchBodies(fn.body, whenIdx)
            if (branches.isEmpty()) {
                out += "$path:$fnsLine `renderSql` 的 `when` 解析不出任何分支——判据失效，先修守卫"
                continue
            }
            for (branch in branches) {
                val touched = PRESENTATION_FIELDS.filter { field ->
                    Regex("""\b$field\s*=(?!=)""").containsMatchIn(branch)
                }
                if (touched.isEmpty()) continue
                if (branch.contains("updateMeta(")) continue
                val line = LessonsSourceScan.lineOf(code, fn.bodyRange.first + whenIdx)
                out += "$path:$line `renderSql` 的分支改了 ${touched.joinToString("/")} 却没调 `updateMeta(…)`——" +
                    "L49：横幅/告警只在这条路径上重算，漏调就停在上一轮的判定" +
                    "（产物里的占位已没了「预览未完整还原」还挂着；产物变成全表 DELETE 也没有风险提示）"
            }
            out += backfilledRiskViolations(path, code, fn)
        }
        return out
    }

    /**
     * 判据 2：`fullTableWriteRisk(…)` 的实参不得是**同一分支里**喂给 `showSql(…)` 的那份（回填后的）文本。
     *
     * 取域必须按 `when` 分支而不是整个函数体：`renderSql` 的四个分支各自声明 `val base = …`，而
     * `showSql(…)` 在四个分支里喂的是四份**不同的**文本。按函数体取域会把「旧文本」分支的 `base`
     * 算到 XML 分支头上，把正确写法（XML 分支判风险取未回填的 `base`、喂给 showSql 的是 `filledMain`）
     * 判成违规——2026-11-30 实测的真形态。分支外（`when` 之前/之后）的调用仍按整个函数体取域。
     */
    private fun backfilledRiskViolations(path: String, code: String, fn: LessonsSourceScan.FnSite): List<String> {
        val body = fn.body
        val whenIdx = Regex("""\bwhen\b""").find(body)?.range?.first
        val branches = if (whenIdx == null) emptyList() else LessonsSourceScan.whenBranchRanges(body, whenIdx)
        val out = ArrayList<String>()
        for (site in LessonsSourceScan.callSitesOf(body, "fullTableWriteRisk")) {
            val scope = branches.firstOrNull { site in it }?.let { body.substring(it.first, it.last + 1) } ?: body
            val shownNames = LessonsSourceScan.callSitesOf(scope, "showSql")
                .map { LessonsSourceScan.callArgs(scope, it) }
                .joinToString("\n")
                .let { shown -> IDENT.findAll(shown).map { it.value }.toSet() }
            val args = LessonsSourceScan.callArgs(body, site)
            val lead = IDENT.find(args.trimStart('(', ' '))?.value ?: continue
            if (lead !in shownNames) continue
            val line = LessonsSourceScan.lineOf(code, fn.bodyRange.first + site)
            out += "$path:$line `fullTableWriteRisk($lead)` 取的是回填后产物（同一分支里同一份文本也喂给了" +
                " `showSql(…)`）——L49：风险判据必须取**未回填**的本轮产物，参数值里的 `where` 这类词会污染关键词判定"
        }
        return out
    }

    /** 正对照：`renderSql` 里确实有分支在调 `updateMeta`（扫描面/解析器活着）。 */
    internal fun bannerRefreshCallSites(files: List<Pair<String, String>>): List<String> =
        files.filter { it.first.endsWith(RENDER_FILE) }.flatMap { (path, code) ->
            val fn = LessonsSourceScan.fnSites(code).firstOrNull { it.name == "renderSql" } ?: return@flatMap emptyList()
            val whenIdx = Regex("""\bwhen\b""").find(fn.body)?.range?.first ?: return@flatMap emptyList()
            LessonsSourceScan.whenBranchBodies(fn.body, whenIdx)
                .filter { it.contains("updateMeta(") }
                .map { "$path 分支#${LessonsSourceScan.whenBranchBodies(fn.body, whenIdx).indexOf(it)}" }
        }

    /** 扫描面自检：`renderSql` 的 `when` 顶层分支数（面塌了这条守卫就整体空转）。 */
    internal fun renderBranches(files: List<Pair<String, String>>): List<String> =
        files.filter { it.first.endsWith(RENDER_FILE) }.flatMap { (path, code) ->
            val fn = LessonsSourceScan.fnSites(code).firstOrNull { it.name == "renderSql" } ?: return@flatMap emptyList()
            val whenIdx = Regex("""\bwhen\b""").find(fn.body)?.range?.first ?: return@flatMap emptyList()
            LessonsSourceScan.whenBranchBodies(fn.body, whenIdx).mapIndexed { i, b -> "$path 分支#$i ${b.length}B" }
        }

    @Test
    fun `重渲染分支必须重算横幅且风险判据取未回填产物`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        val branches = renderBranches(files)
        assertTrue(
            "扫描面异常：`renderSql` 的 when 只解析出 ${branches.size} 个分支（应 ≥ 4）——面塌了就整体空转",
            branches.size >= 4,
        )
        // 正对照（L14 口径）：确实有分支在刷 updateMeta，否则「零违规」可能是解析器看不见分支
        val refresh = bannerRefreshCallSites(files)
        assertTrue(
            "正对照失败：`renderSql` 里没有一个分支调 `updateMeta(…)`（应 ≥ 2）——扫描器失准",
            refresh.size >= 2,
        )
        val violations = rerenderBranchViolations(files)
        assertTrue(
            "L49：重渲染分支漏刷横幅 / 风险判据取了回填后产物。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：只刷字段不调 updateMeta 必红、风险判据取回填产物必红、合规形态不误报。 */
    @Test
    fun `自证_漏刷updateMeta与回填产物判风险各必红而合规形态不误报`() {
        val missingRefresh = """
            internal fun SqlPreviewPanel.renderSql() {
                val result = current ?: return
                val xml = result.xmlModel
                when {
                    xml != null -> {
                        val rendered = xml.renderSql(XmlPreviewState())
                        xmlErrors = rendered.errors
                        writeRiskWarning = fullTableWriteRisk(rendered.sql)
                        val shown = applyDisplayMode(rendered.sql)
                        showSql(shown)
                    }
                    else -> {
                        showSql(result.sql)
                    }
                }
            }
        """.trimIndent()
        val missing = rerenderBranchViolations(listOf("synthetic/ui/$RENDER_FILE" to LessonsSourceScan.codeOnly(missingRefresh)))
        assertEquals("改了呈现态却没调 updateMeta 必须被点名（实际 $missing）", 1, missing.size)
        assertTrue("命中要指出漏的是哪条判据：$missing", missing[0].contains("updateMeta"))

        val backfilled = """
            internal fun SqlPreviewPanel.renderSql() {
                val result = current ?: return
                val xml = result.xmlModel
                when {
                    xml != null -> {
                        xmlErrors = emptyList()
                        val filledMain = backfillParamsBySource(base, sources, hints)
                        showSql(filledMain)
                        writeRiskWarning = fullTableWriteRisk(filledMain)
                        updateMeta(result)
                    }
                }
            }
        """.trimIndent()
        val back = rerenderBranchViolations(listOf("synthetic/ui/$RENDER_FILE" to LessonsSourceScan.codeOnly(backfilled)))
        assertEquals("风险判据取回填产物必须被点名（实际 $back）", 1, back.size)
        assertTrue("命中要讲清污染机制：$back", back[0].contains("未回填"))

        val conforming = """
            internal fun SqlPreviewPanel.renderSql() {
                val result = current ?: return
                val xml = result.xmlModel
                val batch = result.batchModel
                when {
                    xml != null -> {
                        val rendered = xml.renderSql(XmlPreviewState())
                        xmlErrors = rendered.errors
                        val filledMain = backfillParamsBySource(rendered.sql, sources, hints)
                        showSql(filledMain)
                        writeRiskWarning = fullTableWriteRisk(rendered.sql)
                        updateMeta(result)
                    }
                    batch != null -> {
                        showSql(batch.renderSql(emptySet()))
                    }
                }
            }
        """.trimIndent()
        val ok = rerenderBranchViolations(listOf("synthetic/ui/$RENDER_FILE" to LessonsSourceScan.codeOnly(conforming)))
        assertTrue("合规形态（updateMeta 在场 + 风险判据取未回填 SQL + 批量分支不管横幅）不得误报：$ok", ok.isEmpty())

        val sample = listOf("synthetic/ui/$RENDER_FILE" to LessonsSourceScan.codeOnly(conforming))
        assertEquals("分支解析自检：合规样本应解析出 2 个 when 分支", 2, renderBranches(sample).size)
        assertEquals(
            "刷横幅调用点自检：合规样本里恰 1 个分支调 updateMeta",
            1,
            bannerRefreshCallSites(sample).size,
        )
    }

    private companion object {
        val RENDER_FILE = "ui/SqlPreviewPanelSqlView.kt"

        /** `updateMeta` 消费的「本轮产物派生态」——判据 1 就是对着这三者写的。 */
        val PRESENTATION_FIELDS = listOf("xmlErrors", "ibatisRenderWarnings", "writeRiskWarning")

        val IDENT = Regex("""[A-Za-z_]\w*""")
    }
}
