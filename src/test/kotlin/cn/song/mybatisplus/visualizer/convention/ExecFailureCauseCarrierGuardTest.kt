package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L40 守卫**：一次性元数据（失败成因 / 诊断快照 / 提示级别）必须**随载体走**，不得挂在共享可变字段上。
 *
 * ## 守什么
 *
 * 执行链把「建不出临时 PSI 文件」的成因传出去，载体是**失败文案本身**（` [hint=XXX]` 标记），不是
 * object 字段。这条通道上一共两个共享可变字段（`lastTempFileFailure` 阶段串、`lastTempFileHintRecord`
 * 阶段+成因对），判据四条：
 *
 *  1. **写点必须编码成因**：赋给 `lastTempFileFailure` 的右值只能是 `withExecHint(…)` 或 `null`
 *     （清空）；赋给 `lastTempFileHintRecord` 的右值只能是 `TempFileHintRecord(…)` 或 `null`。
 *     直接写裸阶段串＝F8 之前的形态（成因与文案各走各的，任一方丢失就归因错）。
 *  2. **只有造它的那个入口能写**：允许写这两个字段的函数只有 `createTempPsiFile`（失败现场的唯一
 *     写方）与 `*ForTest` 测试触点。预热链 / 读方 / 渲染侧一律不得写——F3 的「预热入口清空」
 *     与 F7 的「读一次就清」都是从这里长出来的。判据按**整条外层函数链**认写方（不是只看最内层）：
 *     失败现场的落笔处在 `createTempPsiFile` 里的局部 `fun fail(stage) { … }`，它的写权来自外层入口；
 *     只看最内层会把每一处合法写入都误判成「越界写入」。
 *  3. **读方不清空**：由判据 2 机械保证（读方函数名既不是写入口也不是测试触点）。
 *  4. **编解码两端都在**：`withExecHint(`（写侧编码）与 `parseExecHintMessage(`（读侧解码）在
 *     `ExecPsiFailureHint.kt` 之外各至少有 1 个调用点——光有函数没人用，等于通道断在半路
 *     （用户看到 `[hint=…]` 原样字样，或读侧继续读共享字段）。
 *
 * ## 证据（L40，T-ExecPsiGate F3→F8，2026-11-11 五轮同一病根犯四次）
 *
 * ① 预热链入口清空 `lastTempFileFailure` → 文案退化 `unknown`；② 并发失败覆盖 → 归因错；③「读一次就
 * 清」被同一次失败的第二次渲染清掉；④ 才改成把成因编码进文案（`withExecHint` / `parseExecHintMessage`），
 * 至此跨线程 / 跨渲染 / 跨类加载器全部免疫。复现口径：把成因编码退回旧行为 + 共享字段置空 ⇒ 恰 2 红。
 *
 * ## 不守什么（不扩大）
 *
 * 1. **不禁止「共享可变字段」本身**：L40 原文说「共享字段只配当兜底层」——`lastTempFileFailure` /
 *    `lastTempFileHintRecord` 留在原地当兜底是允许的，守卫只钉「成因别只活在这里」。
 * 2. **不判字段的 `@Volatile`**：线程可见性与本条是两件事。
 * 3. **不要求其它模块也这么写**：本条钉的是执行失败成因这条**已被真机打穿过四次**的通道；
 *    全仓按同一形状禁共享字段会造大量误报（L126：判据贴生产契约）。
 */
class ExecFailureCauseCarrierGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * @param files `(显示路径, 涂白后源码)`。
     */
    internal fun sharedFieldCarrierViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            for ((field, allowedPrefixes) in CARRIED_FIELDS) {
                for (m in assignmentRegex(field).findAll(code)) {
                    val line = LessonsSourceScan.lineOf(code, m.range.first)
                    val rhs = code.substring(m.range.last + 1).lineSequence().first().trim()
                    val fns = LessonsSourceScan.fnSites(code)
                    // 写权看**整条外层链**：失败现场入口里的局部 `fun fail(stage) { … }` 是实际落笔处，
                    // 但它的写权来自包着它的 createTempPsiFile。只看最内层会把每一处合法写入都判成越界。
                    val owners = LessonsSourceScan.enclosingFns(fns, m.range.first)
                    val ownerName = owners.firstOrNull()?.name ?: "<顶层>"
                    val allowedWriter = owners.any { it.name in CAUSE_WRITERS || it.name.endsWith("ForTest") }
                    if (!allowedWriter) {
                        out += "$path:$line `$field` 被 `$ownerName` 写入——L40：一次性元数据随载体走，" +
                            "共享字段只配当兜底层，写它的只能是失败现场那个入口（${CAUSE_WRITERS.joinToString("/")}）" +
                            "或 `*ForTest`；预热链/读方/渲染侧一写，就会把别人的成因清掉或覆盖" +
                            "（F3 入口清空 / F5 并发覆盖 / F7 读一次就清，三种打法都出自这里）"
                        continue
                    }
                    if (allowedPrefixes.none { rhs.startsWith(it) }) {
                        out += "$path:$line `$field` 的右值 `$rhs` 没编码成因——L40：只能是 " +
                            allowedPrefixes.joinToString(" 或 ") +
                            "（`withExecHint` 把成因编进文案、`TempFileHintRecord` 让成因绑住它所属的阶段；" +
                            "裸串写入＝F8 之前的形态：文案与成因各走各的，任一方丢失就归因错）"
                    }
                }
            }
        }
        return out
    }

    /** 正对照：编解码两端在声明文件之外的调用点数（`withExecHint` / `parseExecHintMessage`）。 */
    internal fun carrierCodecCallSites(files: List<Pair<String, String>>, fnName: String): List<String> =
        files.filter { (_, code) -> !code.contains("fun $fnName(") }
            .flatMap { (path, code) ->
                LessonsSourceScan.callSitesOf(code, fnName).map { path to LessonsSourceScan.lineOf(code, it) }
            }
            .map { (path, line) -> "$path:$line" }

    /** 扫描面自检：共享字段的声明处清单（面塌了这条守卫就整体空转）。 */
    internal fun sharedFieldDeclarations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            for (field in CARRIED_FIELDS.keys) {
                if (Regex("""\bvar\s+$field\b""").containsMatchIn(code)) out += "$path#$field"
            }
        }
        return out
    }

    private fun assignmentRegex(field: String): Regex = Regex("""\b$field\s*=(?!=)""")

    @Test
    fun `一次性失败成因必须随文案走而不能只挂在共享字段上`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        val decls = sharedFieldDeclarations(files)
        assertEquals(
            "共享字段声明面异常：应恰好是 lastTempFileFailure / lastTempFileHintRecord 两处，实际 $decls" +
                "——字段改名/挪走后本条守卫会静默空转，必须同步改判据",
            2,
            decls.size,
        )
        // 正对照（L14 口径）：编解码两端都得有人用，否则「零违规」与「通道断了」读数是同一个
        val encode = carrierCodecCallSites(files, "withExecHint")
        val decode = carrierCodecCallSites(files, "parseExecHintMessage")
        assertTrue("正对照失败：`withExecHint(` 在声明文件之外零调用（编码端没人用）", encode.isNotEmpty())
        assertTrue("正对照失败：`parseExecHintMessage(` 在声明文件之外零调用（解码端没人用）", decode.isNotEmpty())
        val violations = sharedFieldCarrierViolations(files)
        assertTrue(
            "L40：一次性失败成因挂了共享可变字段 / 写点没编码成因。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：裸串写入必红、预热链清空必红、读方清空必红、编码写入不误报。 */
    @Test
    fun `自证_共享字段裸写与预热清空与读方清空各必红而编码写入不误报`() {
        val bareWrite = """
            internal fun SyntheticSelector.createTempPsiFile(): Pair<Any?, Any?>? {
                fun fail(stage: String): Nothing? {
                    lastTempFileFailure = stage
                    return null
                }
                fail("findPsi")
                return null
            }
        """.trimIndent()
        val bareHits = sharedFieldCarrierViolations(listOf("syn/Writer.kt" to LessonsSourceScan.codeOnly(bareWrite)))
        assertEquals("裸阶段串写入必须被点名（实际 $bareHits）", 1, bareHits.size)
        assertTrue("命中要指出编码缺失：$bareHits", bareHits[0].contains("withExecHint"))

        val prewarmClear = """
            internal fun SyntheticSelector.prewarmExecTempFileInner() {
                lastTempFileFailure = null
            }
        """.trimIndent()
        val prewarmHits = sharedFieldCarrierViolations(listOf("syn/Prewarm.kt" to LessonsSourceScan.codeOnly(prewarmClear)))
        assertEquals("预热链清空共享字段必须被点名（F3 形态，实际 $prewarmHits）", 1, prewarmHits.size)
        assertTrue("命中要指出写方越界：$prewarmHits", prewarmHits[0].contains("prewarmExecTempFileInner"))

        val readerClear = """
            internal fun SyntheticSelector.consumeTempFileHintFor(errorMsg: String): Any? {
                val rec = lastTempFileHintRecord ?: return null
                lastTempFileHintRecord = null
                return rec
            }
        """.trimIndent()
        val readerHits = sharedFieldCarrierViolations(listOf("syn/Reader.kt" to LessonsSourceScan.codeOnly(readerClear)))
        assertEquals("读方清空必须被点名（F7 形态，实际 $readerHits）", 1, readerHits.size)

        val conforming = """
            internal fun SyntheticSelector.createTempPsiFile(): Pair<Any?, Any?>? {
                fun fail(stage: String, hint: Any? = null): Nothing? {
                    lastTempFileFailure = withExecHint(stage, hint)
                    if (hint != null) lastTempFileHintRecord = TempFileHintRecord(stage, hint)
                    return null
                }
                lastTempFileFailure = null
                return fail("findPsi")
            }
            internal fun SyntheticSelector.resetForTest() {
                lastTempFileFailure = null
            }
        """.trimIndent()
        val conformingHits = sharedFieldCarrierViolations(listOf("syn/Good.kt" to LessonsSourceScan.codeOnly(conforming)))
        assertTrue(
            "编码写入 / 写入口清空 / 测试触点复位都不得误报：$conformingHits",
            conformingHits.isEmpty(),
        )
        val good = listOf("syn/Good.kt" to LessonsSourceScan.codeOnly(conforming))
        assertEquals(
            "共享字段声明面自检：两个字段各一处",
            2,
            sharedFieldDeclarations(
                listOf(
                    "syn/Fields.kt" to LessonsSourceScan.codeOnly(
                        "internal class Syn {\n    internal var lastTempFileFailure: String? = null\n" +
                            "    internal var lastTempFileHintRecord: Any? = null\n}",
                    ),
                ),
            ).size,
        )
        assertEquals(
            "编解码调用点自检：合成样本里两处载体都该被数到（写侧 withExecHint）",
            1,
            carrierCodecCallSites(good, "withExecHint").size,
        )
    }

    private companion object {
        /** 字段 → 允许的右值前缀（`null` 表清空，写入口清空是合法复位）。 */
        val CARRIED_FIELDS: Map<String, List<String>> = linkedMapOf(
            "lastTempFileFailure" to listOf("withExecHint(", "null"),
            "lastTempFileHintRecord" to listOf("TempFileHintRecord(", "null"),
        )

        /** 失败现场的唯一写入口（清空/写入都在这里发生）。 */
        val CAUSE_WRITERS = setOf("createTempPsiFile")
    }
}
