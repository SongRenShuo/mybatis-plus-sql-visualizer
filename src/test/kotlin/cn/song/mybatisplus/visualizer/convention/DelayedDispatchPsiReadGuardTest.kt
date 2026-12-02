package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L78 守卫**：调度器/延迟派发体读 PSI 必须自带读动作。
 *
 * ## 守什么
 *
 * L78（T-GutterWarmReadAction，2026-11-16 沙盒 `idea.log` 12:35:42 连出 3 条 SEVERE）：任何交给
 * `AppScheduledExecutorService` / 池线程的**延迟派发体**，只要摸 PSI（`isValid`、`containingFile`、
 * `getAttributeValue`…），就必须在体内自带 `runReadAction`——**不能依赖调用方上下文**：同一段逻辑从
 * 「EDT/读动作里的立即踢」搬到「池线程上的到点踢」时，读权限会静默丢失。该缺陷带病过了整轮验收与一次发行，
 * 因为**测试缝把延迟派发改成同步执行**（`syncDispatchForTest`），延迟体跑在已持读动作的测试线程里，
 * 断言永远不触发 ⇒ 验收只能靠源码扫描守卫（L78 原文的反例第 3 条）。
 *
 * 判据（[delayedDispatchPsiReadViolations]）：把「交给应用线程池的派发体」切出来，若其中出现 PSI 读令牌
 * 而没有读动作令牌 → 违规。三种派发形态都收：
 *
 * | 形态 | 仓内实例 |
 * |---|---|
 * | ① `池表达式.调度方法 { … }`（lambda 紧跟调名） | `AppExecutorUtil…submit { prewarmExecTempFileInner(…) }` |
 * | ② `池表达式.调度方法({ … }, delay, unit)`（带延迟参数） | `scheduler.schedule({ requestPlatformToolsRecompute(…) }, 3, SECONDS)` |
 * | ③ `池表达式.调度方法(namedRunnable, …)`（先声明 `val fire = Runnable { … }`） | `GutterWarmScheduler.schedule(fire, …)` |
 * | ④ `ReadAction.nonBlocking { … }.submit(池表达式)`（池是**实参**，派发体是接收链） | `EntityClassFinder` / `XmlSymbolNameIndexCache` |
 *
 * 「池表达式」= `AppExecutorUtil.getAppScheduledExecutorService()` / `getAppExecutorService()` 直接出现，
 * 或同文件里 `val X = …AppExecutorUtil…` 声明的别名（`scheduler` / `scheduleExecutor`）。
 *
 * ## 不守什么
 *
 * 1. **不把 `invokeLater` / EDT 投递算进来**：EDT 上读 PSI 本来就有读权限（平台按 EDT 放行），把它们判成
 *    违规会造一屋误报；L78 的病根明确是**池线程**。同理 `ExecutorService` 之外的 `runBackgroundableTask`
 *    等自带读动作的封装也不在面内（不在令牌面里）。
 * 2. **不判「读动作覆盖范围够不够」**：包一次 `runReadAction` 与把每处 PSI 读各包一层，源码扫描认不出
 *    优劣；L78 只要求「复检与干活都在读动作之后」这条必要条件。
 * 3. **不认 `.text` 裸令牌**：`.text` 在派发体里也常是字符串字段/文档文本，按名字扫会把
 *    `prewarmExecTempFileInner(project, sql, …)` 这类合法体判成 PSI 读。令牌面只收**确定属于 PSI** 的六个
 *    形态（见 [PSI_READ_TOKENS]），宁可漏判也不误判。
 */
class DelayedDispatchPsiReadGuardTest {

    /**
     * 判定内核：池线程派发体里读 PSI 却没自带读动作的站点。
     *
     * 池别名与 named Runnable 都从**同一份涂白源码**里取（不跨文件解析——交给池的 Runnable 一律在
     * 同一文件里声明，跨文件那种是「先取 future 再交池」的另一种形态，见「漏报面」）。
     */
    internal fun delayedDispatchPsiReadViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            val code = LessonsSourceScan.commentFree(text)
            val aliases = poolAliases(code)
            for (m in DISPATCH_CALL.findAll(code)) {
                val dot = m.range.first
                val receiver = code.substring((dot - 240).coerceAtLeast(0), dot)
                val isPoolCall = receiver.contains("AppExecutorUtil") ||
                    aliases.any { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(receiver) }
                if (!isPoolCall) continue
                val args = LessonsSourceScan.callArgs(code, dot)
                if (args.isEmpty()) continue
                val inner = args.trim().removePrefix("(").removeSuffix(")").trim()
                val line = LessonsSourceScan.lineOf(code, dot)
                if (inner.contains("AppExecutorUtil") || aliases.any { inner.startsWith(it) }) {
                    // 形态④：池是实参，派发体是接收链（ReadAction.nonBlocking { … }.submit(pool)）
                    if (READ_ACTION.containsMatchIn(receiver)) continue
                    if (!PSI_READ_TOKENS.containsMatchIn(receiver)) continue
                    out += "$path:$line 派发链（`…submit(池)` 的接收侧）读 PSI 却不见读动作——" +
                        "池线程不持读动作，把重活包进 `ReadAction.nonBlocking{}.inSmartMode(project)`"
                    continue
                }
                val body = resolveDispatchBody(code, inner, dot)
                if (body.isBlank()) continue // 解析不到派发体（外部变量/方法引用）：不猜
                if (READ_ACTION.containsMatchIn(body)) continue
                if (!PSI_READ_TOKENS.containsMatchIn(body)) continue
                out += "$path:$line 延迟派发体读 PSI 却没自带读动作（`${PSI_READ_TOKENS.find(body)?.value?.trim()}`）" +
                    "——L78：池线程不持读动作，`Read access is allowed from inside read-action only` 只在" +
                    "沙盒跑够长后才现形，单测（同步测试缝）永远抓不到"
            }
        }
        return out
    }

    /**
     * 派发体解析：内联 lambda → 花括号块；`({ … }, delay, unit)` → 花括号块；
     * 具名标识符 → 同文件 `val NAME = Runnable { … }` / `val NAME = { … }` 的右值块。解析不到返回空串。
     */
    private fun resolveDispatchBody(code: String, inner: String, argsStart: Int): String {
        val innerAt = code.indexOf(inner, argsStart.coerceAtLeast(0)).let { if (it < 0) argsStart else it }
        if (inner.startsWith("{") || inner.startsWith("({")) {
            val brace = code.indexOf('{', innerAt)
            return if (brace < 0) "" else bodyFromBraceAt(code, brace)
        }
        val name = Regex("""^([A-Za-z_][A-Za-z0-9_]*)""").find(inner)?.groupValues?.get(1) ?: return ""
        val decl = Regex("""\bval\s+${Regex.escape(name)}\s*(?::[^=\n]+)?=\s*""").find(code) ?: return ""
        val rhsStart = decl.range.last + 1
        val brace = code.indexOf('{', rhsStart)
        if (brace < 0) return ""
        val head = code.substring(rhsStart, brace)
        if (head.contains('\n')) return "" // 右值跨行到别的声明：不猜
        return if (head.isBlank() || head.contains("Runnable")) bodyFromBraceAt(code, brace) else ""
    }

    /** [brace] 处的 `{` 配平出的派发体文本（含花括号）。 */
    private fun bodyFromBraceAt(code: String, brace: Int): String {
        val close = LessonsSourceScan.balanced(code, brace, '{', '}')
        return if (close < 0) "" else code.substring(brace, close + 1)
    }

    /** 同文件里的应用线程池别名：`val X = …AppExecutorUtil…`（含 `scheduler ?: AppExecutorUtil…`）。 */
    internal fun poolAliases(code: String): List<String> =
        Regex("""\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=\n]+)?=\s*[^\n]*AppExecutorUtil""")
            .findAll(code).map { it.groupValues[1] }.toList()

    @Test
    fun `延迟派发体读PSI必须自带读动作`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿，不是合规证据",
            files.size >= 400,
        )
        val poolCalls = files.sumOf { (_, text) ->
            DISPATCH_CALL.findAll(LessonsSourceScan.commentFree(text)).count { m ->
                val code = LessonsSourceScan.commentFree(text)
                val receiver = code.substring((m.range.first - 240).coerceAtLeast(0), m.range.first)
                receiver.contains("AppExecutorUtil") || poolAliases(code).any { a ->
                    Regex("""\b${Regex.escape(a)}\b""").containsMatchIn(receiver)
                }
            }
        }
        assertTrue(
            "识别面异常：全仓只认出 $poolCalls 个应用线程池派发点（应 ≥ 4；2026-11-30 实测四种形态各一处）——以应用池为接收者的调度点，" +
                "识别规则退化时本判据会静默空转",
            poolCalls >= 4,
        )
        val violations = delayedDispatchPsiReadViolations(files)
        assertTrue(
            "L78：延迟派发体里读 PSI 却没有自带读动作（池线程不持读动作）。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /**
     * 自证：三种派发形态各必被点名（内联 lambda / 具名 Runnable / 带延迟参数），
     * 而包了读动作的、`ReadAction.nonBlocking{}.submit(pool)` 的、不摸 PSI 的都不误报。
     */
    @Test
    fun `自证_派发体读PSI缺读动作必被点名且合规形态不误报`() {
        val inlineBad = """
            internal object SyntheticScheduler {
                fun scheduleWarm(tag: XmlTag) {
                    AppExecutorUtil.getAppScheduledExecutorService().schedule({
                        val due = tag.isValid
                        if (due) kick(tag)
                    }, 5000, TimeUnit.MILLISECONDS)
                }
            }
        """.trimIndent()
        val bad1 = delayedDispatchPsiReadViolations(listOf("synthetic/BadInline.kt" to inlineBad))
        assertEquals("内联 lambda 形态必须被点名：$bad1", 1, bad1.size)
        assertTrue("命中消息要指出行号：$bad1", bad1[0].startsWith("synthetic/BadInline.kt:3"))

        val namedBad = """
            internal object SyntheticScheduler {
                fun scheduleWarm(tag: XmlTag) {
                    val fire = Runnable {
                        if (tag.containingFile != null) kick(tag)
                    }
                    AppExecutorUtil.getAppScheduledExecutorService().schedule(fire, 1, TimeUnit.SECONDS)
                }
            }
        """.trimIndent()
        val bad2 = delayedDispatchPsiReadViolations(listOf("synthetic/BadNamed.kt" to namedBad))
        assertEquals("具名 Runnable 形态必须被点名：$bad2", 1, bad2.size)

        val aliasBad = """
            internal object SyntheticScheduler {
                fun enqueue() {
                    val scheduler = AppExecutorUtil.getAppScheduledExecutorService()
                    scheduler.schedule({ tag.getAttributeValue("id") }, 3, TimeUnit.SECONDS)
                }
            }
        """.trimIndent()
        val bad3 = delayedDispatchPsiReadViolations(listOf("synthetic/BadAlias.kt" to aliasBad))
        assertEquals("池别名 + 带延迟参数形态必须被点名：$bad3", 1, bad3.size)

        val goodInline = """
            internal object SyntheticScheduler {
                fun scheduleWarm(tag: XmlTag) {
                    AppExecutorUtil.getAppScheduledExecutorService().schedule({
                        app.runReadAction(Computable { if (tag.isValid) kick(tag) })
                    }, 5000, TimeUnit.MILLISECONDS)
                }
            }
        """.trimIndent()
        assertTrue(
            "派发体自带读动作不得误报：${delayedDispatchPsiReadViolations(listOf("synthetic/GoodInline.kt" to goodInline))}",
            delayedDispatchPsiReadViolations(listOf("synthetic/GoodInline.kt" to goodInline)).isEmpty(),
        )

        val goodNonBlocking = """
            internal object SyntheticWarm {
                fun kick(project: Project, tag: XmlTag) {
                    ReadAction.nonBlocking<Unit> { tag.containingFile }
                        .inSmartMode(project)
                        .submit(AppExecutorUtil.getAppExecutorService())
                }
            }
        """.trimIndent()
        assertTrue(
            "`ReadAction.nonBlocking{}.submit(池)` 形态不得误报：" +
                "${delayedDispatchPsiReadViolations(listOf("synthetic/GoodNonBlocking.kt" to goodNonBlocking))}",
            delayedDispatchPsiReadViolations(listOf("synthetic/GoodNonBlocking.kt" to goodNonBlocking)).isEmpty(),
        )

        val noPsi = """
            internal object SyntheticPlain {
                fun submitPrewarm(project: Project, sql: String) {
                    AppExecutorUtil.getAppExecutorService().submit { prewarm(project, sql) }
                }
            }
        """.trimIndent()
        assertTrue(
            "派发体不摸 PSI 不得误报：${delayedDispatchPsiReadViolations(listOf("synthetic/GoodPlain.kt" to noPsi))}",
            delayedDispatchPsiReadViolations(listOf("synthetic/GoodPlain.kt" to noPsi)).isEmpty(),
        )
    }

    private companion object {
        /** 池调度方法（`.schedule(` / `.submit(` / `.execute(`）。 */
        val DISPATCH_CALL = Regex("""\.\s*(?:schedule|submit|execute)\s*\(""")

        /** 读动作令牌。 */
        val READ_ACTION = Regex("""\brunReadAction\b|\bReadAction\s*\.""")

        /**
         * PSI 读令牌面（只收**确定属于 PSI** 的形态；`.text` 裸令牌刻意不收，见类头「不守什么」第 3 条）。
         */
        val PSI_READ_TOKENS = Regex(
            """\bisValid\b|\bcontainingFile\b|\bgetAttributeValue\s*\(|\bparentTag\b|\brootTag\b|""" +
                """\bfindSubTags\s*\(|\bfindFirstSubTag\s*\(|\.getText\s*\(\)|\.virtualFile\b|\.children\b""",
        )
    }
}
