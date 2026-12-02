package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L39 守卫**：某回调的**全部消费点**必须都接上，且接的是**同一个处理**。
 *
 * ## 守什么（L39 原文的两半）
 *
 * L39（T-ExecPsiGate F9，2026-11-11）：「给失败原因/提示/入口接线时，不许只改我复现时走的那一条调用链。
 * 先数同一个回调在文件里有几个调用点，逐个核对，再接一条源码护栏」。真机现场：`ui/SqlPreviewPanelExecution.kt`
 * 里五个执行调用点只有两处把 `onError` 接到 `showTempFileError`，主执行路径与 EXPLAIN 链直连
 * `resultPanel.showError` ⇒「临时文件失败 → 按原因给蓝字入口」这条功能在**直接点执行**上从未生效过。
 *
 * 拆成两条可扫判据：
 *
 * 1. **[unwiredExecutionEntryCallSites]**（「都接上」）：`prepareConsole` / `executePrepared` /
 *    `selectAndExecute` 这三个执行入口的**每一个调用点**都必须显式传 `onError`——漏传即静默：失败时
 *    用户看不到任何红字，而这正是 L39 修复前四条路径的形态。
 * 2. **[rawErrorSinkWiringViolations]**（「接上同一处理」）：面板执行链（[EXECUTION_WIRING_FILES]）里
 *    `onError = { … }` 的 lambda 体必须经**统一失败处理器** `showTempFileError(...)`，不许直接调裸错误口
 *    ——旧形态 `onError = { msg -> resultPanel.showError(msg) }` 会丢掉「成因 → 蓝字入口」那一段。
 *
 * ## 不守什么
 *
 * 1. **不扫全仓的 `onError = {`**：`log/LogToSqlPanel.kt` 的 `onError = { showExecutionError(it) }` 是另一个
 *    面板的统一处理器（语义等价、名字不同）。全仓一刀切会把它判成违规——那正是「守卫只会被后来的人删掉」
 *    的形态。判据 2 的面＝登记在 [EXECUTION_WIRING_FILES] 的接线文件，理由写在登记项里。
 * 2. **不判「哪条调用链上还缺 try/catch」「失败文案写得好不好」**：语义/文案面，源码扫描认不出。
 * 3. **不判 `onErrorRich` 与 `onError` 的成对性**：`prepareConsole` 系列根本不带 `onErrorRich` 形参
 *    （分层重载），按「成对」判会大面积误报；这里只钉「有没有接上」与「接的是谁」。
 */
class CallbackConsumptionWiringGuardTest {

    /**
     * 判定内核①：执行入口的调用点全集里，**没接 `onError`** 的那些。
     *
     * 识别口径：`[接收者.]入口名(` 词边界调用点（[LessonsSourceScan.callSitesOf]），排除
     * ① 声明处（同一行往前有 `fun `）、② 函数型引用（`::executePrepared`，无实参表）。
     * 实参表用括号配平取全文（[LessonsSourceScan.callArgs]），判 `onError` 具名实参是否在场。
     */
    internal fun unwiredExecutionEntryCallSites(
        files: List<Pair<String, String>>,
        entries: List<String> = EXECUTION_ENTRIES,
    ): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            val code = LessonsSourceScan.commentFree(text)
            for (entry in entries) {
                for (at in LessonsSourceScan.callSitesOf(code, entry)) {
                    val lineStart = code.lastIndexOf('\n', at) + 1
                    val prefix = code.substring(lineStart, at)
                    if (prefix.contains("fun ")) continue // 声明处，不判
                    val args = LessonsSourceScan.callArgs(code, at)
                    if (args.isEmpty()) continue // `::entry` 引用形态，无实参表
                    val body = args.trim().removePrefix("(").removeSuffix(")")
                    if (body.isBlank()) continue
                    if (!OPAQUE_WIRING.containsMatchIn(body)) {
                        out += "$path:${LessonsSourceScan.lineOf(code, at)} 调用 `$entry(...)` 没接 `onError`——" +
                            "失败会静默（L39：同一回调的消费点必须逐个接上，不能只改复现走的那一条链）"
                    }
                }
            }
        }
        return out
    }

    /**
     * 判定内核②：面板执行链里「接了但接错处理」的接线点。
     *
     * 判据：`onError = { … }` 的 lambda 体里必须出现统一处理器 `showTempFileError(`。
     * 直接写裸错误口（`resultPanel.showError(...)` / `showErrorRich(...)`）而没有经统一处理器的，
     * 就是 F9 修复前那四条的形态。
     */
    internal fun rawErrorSinkWiringViolations(
        files: List<Pair<String, String>>,
        wiringFiles: Set<String> = EXECUTION_WIRING_FILES,
    ): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            if (path !in wiringFiles) continue
            val code = LessonsSourceScan.commentFree(text)
            for (m in ON_ERROR_WIRING.findAll(code)) {
                val braceAt = code.indexOf('{', m.range.first)
                if (braceAt < 0) continue
                val close = LessonsSourceScan.balanced(code, braceAt, '{', '}')
                if (close < 0) continue
                val body = code.substring(braceAt, close + 1)
                if (!UNIFIED_FAILURE_HANDLER.containsMatchIn(body)) {
                    out += "$path:${LessonsSourceScan.lineOf(code, m.range.first)} `onError` 接线没走统一失败" +
                        "处理器（`$UNIFIED_FAILURE_HANDLER_NAME(`）——临时文件失败的成因与蓝字入口会在这里丢掉" +
                        "（L39 现场：只有「更多 → 切换数据源」那条能看到原因）"
                }
            }
        }
        return out
    }

    @Test
    fun `执行入口的全部调用点都必须接上onError`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿，不是合规证据",
            files.size >= 400,
        )
        val callSites = files.sumOf { (_, text) ->
            val code = LessonsSourceScan.commentFree(text)
            EXECUTION_ENTRIES.sumOf { LessonsSourceScan.callSitesOf(code, it).size }
        }
        assertTrue(
            "调用点识别面异常：只认出 $callSites 个执行入口调用点（应 ≥ 6）——`callSitesOf` 失配时本判据会空转",
            callSites >= 6,
        )
        val violations = unwiredExecutionEntryCallSites(files)
        assertTrue(
            "L39：有执行入口调用点没接 `onError`（失败静默，用户端表现为「点了没反应」）。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun `面板执行链的onError接线必须走统一失败处理器`() {
        val files = LessonsSourceScan.mainTexts()
        val wiring = files.filter { it.first in EXECUTION_WIRING_FILES }
        assertTrue(
            "接线面登记失效：${EXECUTION_WIRING_FILES} 在 src/main 里一个都找不到（文件改名后本判据会静默空转）",
            wiring.isNotEmpty() && wiring.none { (_, text) -> LessonsSourceScan.commentFree(text).isBlank() },
        )
        val wiringCount = wiring.sumOf { (_, text) -> ON_ERROR_WIRING.findAll(LessonsSourceScan.commentFree(text)).count() }
        assertTrue(
            "接线点识别面异常：面板执行链里只认出 $wiringCount 个 `onError = {` 接线点（应 ≥ 5）——" +
                "识别规则退化时违规集合会静默变空",
            wiringCount >= 5,
        )
        val violations = rawErrorSinkWiringViolations(files)
        assertTrue(
            "L39：面板执行链的 `onError` 接线没走统一处理器 `$UNIFIED_FAILURE_HANDLER_NAME`。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /**
     * 自证：漏接 `onError` 必被点名 / 接了就不报 / 接线接裸错误口必被点名 / 接了统一处理器不报 /
     * 声明处与 `::引用` 不误报 / 非接线文件不进判据 2。
     */
    @Test
    fun `自证_漏接onError与接裸错误口各必被点名`() {
        val unwired = """
            internal object SyntheticCaller {
                fun go(project: Project, sql: String) {
                    DataSourceSelector.prepareConsole(project, sql, forceChoose = true)
                }
            }
        """.trimIndent()
        val bad = unwiredExecutionEntryCallSites(listOf("synthetic/Caller.kt" to unwired), entries = listOf("prepareConsole"))
        assertEquals("漏接 onError 必须被点名：$bad", 1, bad.size)
        assertTrue("命中消息要指出行号：$bad", bad[0].startsWith("synthetic/Caller.kt:3"))

        val wired = """
            internal object SyntheticCaller {
                fun go(project: Project, sql: String) {
                    DataSourceSelector.prepareConsole(project, sql, onError = { m -> handle(m) })
                    val ref = DataSourceSelector::executePrepared
                }
                private fun handle(m: String) = Unit
                fun executePrepared(onError: ((String) -> Unit)? = null) = true
            }
        """.trimIndent()
        val good = unwiredExecutionEntryCallSites(
            listOf("synthetic/Caller.kt" to wired),
            entries = listOf("prepareConsole", "executePrepared"),
        )
        assertTrue("接了 onError、声明处与 `::` 引用都不得误报：$good", good.isEmpty())

        val rawSink = """
            internal fun SqlPreviewPanel.syntheticExecute() {
                DataSourceSelector.prepareConsole(proj, sql, onError = { msg -> resultPanel.showError(msg) })
            }
        """.trimIndent()
        val badWiring = rawErrorSinkWiringViolations(
            listOf("src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelExecution.kt" to rawSink),
        )
        assertEquals("接裸错误口必须被点名：$badWiring", 1, badWiring.size)

        val unified = """
            internal fun SqlPreviewPanel.syntheticExecute() {
                DataSourceSelector.prepareConsole(proj, sql, onError = { msg -> showTempFileError(msg) })
            }
        """.trimIndent()
        assertTrue(
            "接了统一处理器不得误报：${rawErrorSinkWiringViolations(listOf("src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelExecution.kt" to unified))}",
            rawErrorSinkWiringViolations(
                listOf("src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelExecution.kt" to unified),
            ).isEmpty(),
        )

        // 别的面板有自己的统一处理器（LogToSqlPanel.showExecutionError）——不在接线面内，不进判据 2。
        val otherPanel = """
            internal object LogToSqlPanel {
                fun run() {
                    SqlExecutor.execute(proj, sql, onError = { msg -> showExecutionError(msg) })
                }
            }
        """.trimIndent()
        assertTrue(
            "非接线文件的 onError 不得进判据 2：${rawErrorSinkWiringViolations(listOf("src/main/kotlin/cn/song/mybatisplus/visualizer/log/LogToSqlPanel.kt" to otherPanel))}",
            rawErrorSinkWiringViolations(
                listOf("src/main/kotlin/cn/song/mybatisplus/visualizer/log/LogToSqlPanel.kt" to otherPanel),
            ).isEmpty(),
        )
    }

    private companion object {
        /** 执行入口（`DataSourceSelector` / `SqlExecutor` 两侧同名；按名字匹配覆盖两者）。 */
        val EXECUTION_ENTRIES = listOf("prepareConsole", "executePrepared", "selectAndExecute")

        /** `onError` 具名实参（`onError =`）或透传（`onError = onError`）。 */
        val OPAQUE_WIRING = Regex("""\bonError\s*=""")

        /** `onError = {` / `onError = { msg -> …`（接线点形态）。 */
        val ON_ERROR_WIRING = Regex("""\bonError\s*=\s*\{""")

        /** 面板执行链的统一失败处理器名（含括号，防同名前缀命中）。 */
        val UNIFIED_FAILURE_HANDLER = Regex("""\bshowTempFileError\s*\(""")
        const val UNIFIED_FAILURE_HANDLER_NAME = "showTempFileError"

        /**
         * 判据 2 的接线面：面板执行链（L39 现场文件）。
         *
         * 只登记这一个文件是**故意的收窄**：另外两处 `onError` 接线面各有自己的统一处理器
         * （`LogToSqlPanel.showExecutionError`、`SelectedTableSqlTemplateActions.notifySqlTemplateError`），
         * 全仓一刀切会把它们判成违规。
         */
        val EXECUTION_WIRING_FILES: Set<String> = setOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelExecution.kt",
        )
    }
}
