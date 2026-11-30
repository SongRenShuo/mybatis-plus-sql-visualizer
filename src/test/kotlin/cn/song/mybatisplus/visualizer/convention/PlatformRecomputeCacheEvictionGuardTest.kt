package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L89 守卫**：平台「重算」类 API 往往**复用旧结果**——`requestUpdate` 之外还要摘 provider 缓存。
 *
 * ## 守什么
 *
 * 反射面请平台重算 MCP 工具清单的函数（体内出现 `requestUpdate` 的），判据三条：
 *
 *  1. **必须摘缓存**：同一个函数体里必须出现 `invalidateReflectionProviders`（平台私有入口，走合成访问器
 *     `access$invalidateReflectionProviders` 调用）；
 *  2. **顺序不能倒**：摘缓存的调用必须**在**真正的重算调用（体内最后一处 `.invoke(`）之前——先摘再算；
 *  3. **找入口的地方容忍缺方法**：`getDeclaredMethod("requestUpdate", …)` 的查找结果要能被判空跳过
 *     （`?: return@…` 这类），因为 253/262 根本没有该入口——缺失属版本差异不是故障。
 *
 * ## 证据（L89，D239，2026-11-19 18:20 真机）
 *
 * 11 个壳类各自 `asTools` 都出 1 个工具、自检全绿，但 `tools/list` 恒为 1 个。原因：`requestUpdate` 走
 * `computeAllMcpTools(previous)`，**只在 previous 里缺失时才真正计算**，于是注册初期那份「只含前 1 个
 * 工具」的结果被永久沿用——连发三次重算（0s/3s/12s）读数仍只有 1 个。补
 * `invalidateReflectionProviders` 后连续三轮冷启稳定 165/11。正例读数口径：判「重算有没有生效」看
 * **聚合清单**读数，不看自己发出的请求条数。
 *
 * ## 不守什么（不扩大）
 *
 * 1. **不判「重算之后清单对不对」**：那要运行期读聚合清单，属集成验收面（真机/沙盒），源码扫描到此为止。
 * 2. **不判老版本的替代入口**（262 的 `emitMcpTools`）：253/262 无缓存，根本没有「复用旧结果」问题，
 *    强行要求它们也调 `invalidateReflectionProviders` 会造误报。
 * 3. **不判日志级别**（缺失记 INFO 不记 WARN）：日志级别是观感问题，机器判不出「该记 INFO」的边界。
 */
class PlatformRecomputeCacheEvictionGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * @param files `(显示路径, **剥注释但保留字符串**的源码)`——反射 API 名是字符串字面量，
     *              涂白后整条规则会空转。内部自己再涂一次字符串得到配平安全的结构文本（长度不变，
     *              偏移一一对应）。
     */
    internal fun recomputeEvictionViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            val shape = LessonsSourceScan.codeOnly(text)
            val fns = LessonsSourceScan.fnSites(shape)
            for (fn in fns) {
                val body = text.substring(fn.bodyRange.first, fn.bodyRange.last + 1)
                if (!body.contains(RECOMPUTE_API)) continue
                val line = fn.line
                val evictAt = body.indexOf(EVICT_API)
                if (evictAt < 0) {
                    out += "$path:$line `${fn.name}` 请求平台重算 `$RECOMPUTE_API` 却没摘 provider 缓存——" +
                        "L89：`requestUpdate` 走 `computeAllMcpTools(previous)`，只在 previous 缺失时才真算，" +
                        "注册初期那份残缺结果会被永久沿用（真机：连发三次重算，聚合清单恒 1 个）。" +
                        "先调 `$EVICT_API`（合成访问器）再重算"
                    continue
                }
                val lastInvoke = body.lastIndexOf(".invoke(")
                if (lastInvoke in 0..evictAt) {
                    out += "$path:$line `${fn.name}` 里摘缓存的调用在重算之后（`$EVICT_API` 位置 $evictAt，" +
                        "重算调用位置 $lastInvoke）——L89：必须先摘再算，顺序倒了等于没摘"
                }
                if (!NULL_TOLERANT.containsMatchIn(body)) {
                    out += "$path:$line `${fn.name}` 里 `$RECOMPUTE_API` 入口没有判空跳过——" +
                        "L89：253 无该 provider、262 有类但无缓存，按「方法在不在」分流是版本差异不是故障，" +
                        "查找结果要 `?: return@…` 这样跳过"
                }
            }
        }
        return out
    }

    /** 正对照：请求重算的站点数（0 时「零违规」不是证据——登记面已整体失联）。 */
    internal fun recomputeSites(files: List<Pair<String, String>>): List<String> =
        files.flatMap { (path, text) ->
            val shape = LessonsSourceScan.codeOnly(text)
            LessonsSourceScan.fnSites(shape)
                .filter { fn ->
                    text.substring(fn.bodyRange.first, fn.bodyRange.last + 1).contains(RECOMPUTE_API)
                }
                .map { "$path:${it.line}" }
        }

    @Test
    fun `平台重算请求必须同时摘provider缓存`() {
        val files = LessonsSourceScan.mainTextsKeepingStrings()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        val sites = recomputeSites(files)
        assertTrue(
            "扫描面异常：请求平台重算 `$RECOMPUTE_API` 的函数只找到 ${sites.size} 处（应 ≥ 1）——" +
                "函数改名/挪包后判据会静默空转，先修守卫",
            sites.isNotEmpty(),
        )
        val violations = recomputeEvictionViolations(files)
        assertTrue(
            "L89：请求平台重算却没摘 provider 缓存 / 顺序倒了 / 没容忍缺方法。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：不摘缓存必红、顺序倒置必红、不容忍缺方法必红、完整形态不误报。 */
    @Test
    fun `自证_不摘缓存与顺序倒置与不容忍缺方法各必红而完整形态不误报`() {
        val noEviction = """
            private fun requestPlatformToolsRecompute(reason: String) {
                val update = provider.javaClass.getDeclaredMethod("requestUpdate", String::class.java)
                    .apply { isAccessible = true }
                update.invoke(provider, reason)
            }
        """.trimIndent()
        val noEvictHits = recomputeEvictionViolations(listOf("syn/mcp/Reg.kt" to noEviction))
        assertEquals("不摘缓存必须被点名（实际 $noEvictHits）", 1, noEvictHits.size)
        assertTrue("命中要给出修法：$noEvictHits", noEvictHits[0].contains("invalidateReflectionProviders"))

        val reversed = """
            private fun requestPlatformToolsRecompute(reason: String) {
                val update = provider.javaClass.getDeclaredMethod("requestUpdate", String::class.java)
                    .apply { isAccessible = true }
                    ?: return
                update.invoke(provider, reason)
                runCatching { provider.javaClass.getMethod("access${'$'}invalidateReflectionProviders") }
            }
        """.trimIndent()
        val reversedHits = recomputeEvictionViolations(listOf("syn/mcp/Reg.kt" to reversed))
        assertTrue("顺序倒置必须被点名（实际 $reversedHits）", reversedHits.any { it.contains("顺序倒了") })

        val noTolerance = """
            private fun requestPlatformToolsRecompute(reason: String) {
                val update = provider.javaClass.getDeclaredMethod("requestUpdate", String::class.java)
                    .apply { isAccessible = true }
                runCatching {
                    provider.javaClass.getMethod("access${'$'}invalidateReflectionProviders").invoke(null, provider)
                }
                update.invoke(provider, reason)
            }
        """.trimIndent()
        val noToleranceHits = recomputeEvictionViolations(listOf("syn/mcp/Reg.kt" to noTolerance))
        assertEquals("入口没判空跳过必须被点名（实际 $noToleranceHits）", 1, noToleranceHits.size)
        assertTrue("命中要讲版本差异：$noToleranceHits", noToleranceHits[0].contains("版本差异"))

        val conforming = """
            private fun requestPlatformToolsRecompute(reason: String) {
                val update = runCatching {
                    provider.javaClass.getDeclaredMethod("requestUpdate", String::class.java)
                        .apply { isAccessible = true }
                }.getOrNull() ?: return
                runCatching {
                    provider.javaClass.getMethod("access${'$'}invalidateReflectionProviders")
                        .invoke(null, provider)
                }
                update.invoke(provider, reason)
            }
            private fun unrelated(text: String): String = text.trim()
        """.trimIndent()
        val ok = recomputeEvictionViolations(listOf("syn/mcp/Reg.kt" to conforming))
        assertTrue("完整形态不得误报：$ok", ok.isEmpty())
        assertEquals(
            "重算站点自检：合成样本里恰 1 个函数请求重算（另一个无关函数不进面）",
            1,
            recomputeSites(listOf("syn/mcp/Reg.kt" to conforming)).size,
        )
    }

    private companion object {
        /** 平台「会复用旧结果」的重算入口名（纯字面量，反射调用）。 */
        val RECOMPUTE_API = "requestUpdate"

        /** 平台私有缓存摘除入口（合成访问器名里含本串）。 */
        val EVICT_API = "invalidateReflectionProviders"

        /** 容忍「方法不在」的写法：elvis 提前返回 / `runCatching(…).getOrNull()` / 取到后判空分流。 */
        val NULL_TOLERANT = Regex("""(?::\s*return@|getOrNull\(\)|==\s*null)""")
    }
}
