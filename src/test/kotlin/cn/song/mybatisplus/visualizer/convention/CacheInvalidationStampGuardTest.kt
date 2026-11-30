package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L64 守卫**：反查/索引类缓存的失效基准不得挂 PSI 版本（`PsiModificationTracker`）。
 *
 * ## 守什么
 *
 * 扫描面＝`src/main/kotlin` 全域中的**缓存载体文件**（[CACHE_CARRIER] 命中：`Key.create(…)` 注册的
 * project 级 userData 缓存、`ConcurrentHashMap<…>` 缓存字段、`LookupCache` / `Cached` 这类缓存条目类）。
 * 在这个面里出现 `PsiModificationTracker` 即违规。
 *
 * L64 的机制（2026-11-13 真机 `cust-big-demo` 16804 类）：预览/执行/补全链**自己会写 PSI**
 * （写执行文件、建临时 PsiFile、在对话框改文档），每一次都递增 `PsiModificationTracker.modificationCount`，
 * 于是「版本相等」判据在**每次用户操作之后**都失配，缓存退化成「每次重扫」。同 session 冷热交替读数：
 * `18:52:59 resolve=2ms`（缓存热）→ 自己写 exec 文件 → `19:00:08 resolve=3994ms`、`19:00:44 resolve=3737ms`。
 * 正确基准是**项目结构版本**（`ProjectRootModificationTracker`：文件增删/依赖/模块根变化才涨）
 * **或**结构版本 + TTL，照 `LibrarySweepCache` / `ReverseLookupCache` 抄基准。
 *
 * ## 为什么「出现即红」还留一个既有违规登记表（[KNOWN_PSI_STAMP_SITES]）
 *
 * 本守卫按 L64 原文实现，判据**不放宽**；但落地时刻的真实树上有 **4 个文件、共 5 个命中点**的
 * **既有违规**（见下表；口径＝[psiStampSitesByPath] 的逐文件计数，注释/KDoc 里的提及已涂白不计）。
 * 处置：按派活单「既有红 → 另立缺陷」的口径，这 4 个文件 5 个点登记成基线并在主用例里做**双向等值**判定——
 *  - 出现登记表之外的违规（新增一处）→ **红**（守卫的判别力就在这条上）；
 *  - 登记项被修掉而条目没删 → **红**（要求同批核销基线，禁止「修好了也留着豁免」）。
 *
 * 于是守卫既能真红也能真绿，同时把这 5 个命中点钉住不许扩散。**修法（另立缺陷，不在本批）**：
 * 每修掉一处就把对应行从 [KNOWN_PSI_STAMP_SITES] 删掉，主用例应保持绿——这条读数就是该缺陷
 * 「已修」的证明（§二 第 8 条：登记缺陷时就要写明哪条读数将证明它已修）。
 *
 * | 既有违规站点 | 现状 |
 * |---|---|
 * | `psi/jpa/EntityAliasSweep.kt`（2 处） | 别名反查缓存 `LookupCache(psiStamp, rootStamp)`，仍靠 PSI 版本失效 |
 * | `psi/jpa/HbmXmlEntityResolver.kt`（1 处） | 同名 `LookupCache(psiStamp, rootStamp, generation)` |
 * | `psi/jpa/HibernateNamingConfigProbe.kt`（1 处） | 全工程命名策略判定缓存，`Cached(stamp, …)` 只认 PSI 版本 |
 * | `ui/highlight/XmlCompletionSymbols.kt`（1 处） | `legacyConfigPropertyKeys` 现扫实现（Registry 回退通道专用，注释自称下一版删除） |
 *
 * ## 不守什么
 *
 * 1. **不守非缓存用途**：形状门（[CACHE_CARRIER]）把扫描面收在「缓存载体文件」上——平台里
 *    `PsiModificationTracker` 的正当用法（例如给 `CachedValue` 声明 PSI 依赖）不在本条规则面内，
 *    硬扫全域会把合法写法判成违规。代价：把缓存写在**没有**上述任一载体的文件里（例如纯 `data class` +
 *    外部持有 map）会漏掉——本仓现状无此形态。
 * 2. **不判 TTL 是否够短、结构版本是否真的接了**：这两件事只能由各缓存自己的用例与真机读数证
 *    （`EntityClassFinder` 的 `ReverseLookupCache` 就有专测）。源码扫描只认「挂没挂 PSI 版本」。
 * 3. **不追间接引用**：`import` 只作提示（不计违规点），把 token 藏在别处再反射调用不在面内。
 */
class CacheInvalidationStampGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点全集（**不**做基线过滤）。
     *
     * 违规点＝缓存载体文件里**代码**中的 `PsiModificationTracker`（`import` 行不计：导入本身不构成
     * 失效基准，且 import + 用点会把一处违规数成两处）。
     */
    internal fun psiStampViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            if (!CACHE_CARRIER.containsMatchIn(code)) continue
            for (m in PSI_STAMP.findAll(code)) {
                val line = LessonsSourceScan.lineOf(code, m.range.first)
                val lineText = code.lineSequence().elementAtOrNull(line - 1).orEmpty()
                if (lineText.trimStart().startsWith("import ")) continue
                out += "$path:$line 反查/索引缓存挂了 PSI 版本（改用项目结构版本 ProjectRootModificationTracker，或结构版本 + TTL）"
            }
        }
        return out
    }

    /** 按「路径 → 违规站点数」汇总，与登记表同形。 */
    internal fun psiStampSitesByPath(files: List<Pair<String, String>>): Map<String, Int> =
        psiStampViolations(files)
            .map { it.substringBefore(':') }
            .groupingBy { it }
            .eachCount()

    /** 基线外的新增违规（路径没登记，或登记数少于实际数）。 */
    internal fun newPsiStampViolations(
        files: List<Pair<String, String>>,
        known: Map<String, Int> = KNOWN_PSI_STAMP_SITES,
    ): List<String> {
        val actual = psiStampSitesByPath(files)
        val out = ArrayList<String>()
        for ((path, count) in actual) {
            val expected = known[path] ?: 0
            if (count > expected) {
                out += "$path 实测 $count 处，登记表只有 $expected 处——新缓存挂了 PSI 版本基准，" +
                    "照 LibrarySweepCache / ReverseLookupCache 抄（结构版本 + TTL），别默认挂 PSI 版本"
            }
        }
        return out
    }

    /** 基线反腐烂：登记项已消失或站点数变少 ⇒ 说明缺陷被修掉了，条目必须同批核销。 */
    internal fun stalePsiStampSites(
        files: List<Pair<String, String>>,
        known: Map<String, Int> = KNOWN_PSI_STAMP_SITES,
    ): List<String> {
        val actual = psiStampSitesByPath(files)
        val out = ArrayList<String>()
        for ((path, expected) in known) {
            val count = actual[path] ?: 0
            if (count < expected) {
                out += "$path 登记 $expected 处 PSI 版本基准，实测只剩 $count 处——缺陷已修，" +
                    "把这条从 KNOWN_PSI_STAMP_SITES 删掉并核销"
            }
        }
        return out
    }

    @Test
    fun `反查与索引缓存不得挂PSI版本基准`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        // 形状门也要防静默失效：缓存载体文件若一个都识别不出来，判定面就整体空转。
        val carriers = files.filter { (_, code) -> CACHE_CARRIER.containsMatchIn(code) }.map { it.first }
        assertTrue(
            "缓存载体识别面异常：只认出 ${carriers.size} 个（应 ≥ 4：LookupCache×2 / Cached / Key.create 缓存）。" +
                "形状门静默失效会让整条守卫空绿",
            carriers.size >= 4,
        )
        val fresh = newPsiStampViolations(files)
        assertTrue(
            "L64：反查/索引类缓存挂了 `PsiModificationTracker`（插件自己的 PSI 写入会把它顶掉 ⇒ 每次打开都重扫）。" +
                "新增违规 ${fresh.size} 处：\n" + fresh.joinToString("\n"),
            fresh.isEmpty(),
        )
        val stale = stalePsiStampSites(files)
        assertTrue("L64 既有违规基线腐烂（缺陷已修但条目没核销）：\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    /**
     * 自证：真机那两种挂法必被点名、合规基准（结构版本 / TTL）不误报、非缓存用法不误报。
     *
     * 合成样本照真实形态写：`Key.create<LookupCache>(…)` + `psuStamp` 双版本判据（EntityAliasSweep 的形态）
     * 与 `ConcurrentHashMap<String, Cached>` + `Cached(stamp, value)`（HibernateNamingConfigProbe 的形态）。
     */
    @Test
    fun `自证_挂PSI版本必被点名而结构版本与非缓存用法不误报`() {
        val psiCached = """
            internal object SyntheticSweep {
                private class LookupCache(val psiStamp: Long, val rootStamp: Long)
                private val CACHE_KEY = Key.create<LookupCache>("synthetic.lookup")

                fun resolve(project: Project): Any? {
                    val stamp = PsiModificationTracker.getInstance(project).modificationCount
                    val roots = ProjectRootModificationTracker.getInstance(project).modificationCount
                    val cached = project.getUserData(CACHE_KEY)
                    return if (cached != null && cached.psiStamp == stamp && cached.rootStamp == roots) cached else null
                }
            }
        """.trimIndent()
        val bad = psiStampViolations(listOf("synthetic/Sweep.kt" to LessonsSourceScan.codeOnly(psiCached)))
        assertEquals("挂 PSI 版本的缓存载体必须被点名（实际 $bad）", 1, bad.size)
        assertTrue("命中要带行号与修法：$bad", bad[0].startsWith("synthetic/Sweep.kt:6") && bad[0].contains("结构版本"))

        val conforming = """
            internal object SyntheticSweep {
                private class LookupCache(val rootStamp: Long, val builtAt: Long)
                private val CACHE_KEY = Key.create<LookupCache>("synthetic.lookup")

                fun resolve(project: Project): Any? {
                    val roots = ProjectRootModificationTracker.getInstance(project).modificationCount
                    val cached = project.getUserData(CACHE_KEY) ?: return null
                    val fresh = System.currentTimeMillis() - cached.builtAt < 300_000
                    return if (fresh && cached.rootStamp == roots) cached else null
                }
            }
        """.trimIndent()
        assertTrue(
            "结构版本 + TTL 的合规基准不得误报：${psiStampViolations(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(conforming)))}",
            psiStampViolations(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(conforming))).isEmpty(),
        )

        val notACache = """
            internal object SyntheticIndexUsage {
                fun stampOf(project: Project): Long = PsiModificationTracker.getInstance(project).modificationCount
            }
        """.trimIndent()
        assertTrue(
            "非缓存载体的文件不在本条扫描面（形状门），不得误报：" +
                "${psiStampViolations(listOf("synthetic/NotCache.kt" to LessonsSourceScan.codeOnly(notACache)))}",
            psiStampViolations(listOf("synthetic/NotCache.kt" to LessonsSourceScan.codeOnly(notACache))).isEmpty(),
        )

        // import 行不算违规点（导入本身不是失效基准）
        val importOnly = """
            import com.intellij.psi.util.PsiModificationTracker

            internal object SyntheticSweep {
                private val CACHE_KEY = Key.create<Long>("synthetic.import")
                fun use(project: Project) = 0L
            }
        """.trimIndent()
        assertTrue(
            "只有 import 不算违规：${psiStampViolations(listOf("synthetic/Import.kt" to LessonsSourceScan.codeOnly(importOnly)))}",
            psiStampViolations(listOf("synthetic/Import.kt" to LessonsSourceScan.codeOnly(importOnly))).isEmpty(),
        )
    }

    /** 自证：基线表的两个方向——多一处必红、少一处也必红（禁止把缺口固化成受保护的豁免）。 */
    @Test
    fun `自证_基线多一处必红少一处也必红`() {
        val oneSite = listOf(
            "synthetic/Sweep.kt" to LessonsSourceScan.codeOnly(
                """
                internal object SyntheticSweep {
                    private val CACHE_KEY = Key.create<Long>("synthetic.a")
                    fun use(project: Project) = PsiModificationTracker.getInstance(project).modificationCount
                }
                """.trimIndent(),
            ),
        )
        // 未登记 → 新增违规必红
        assertTrue(
            "未登记的既有形态必须报「新增违规」：${newPsiStampViolations(oneSite, emptyMap())}",
            newPsiStampViolations(oneSite, emptyMap()).any { it.contains("实测 1 处") },
        )
        // 已按 1 处登记 → 不再报新增
        assertTrue(
            "登记 1 处时不得再报新增：${newPsiStampViolations(oneSite, mapOf("synthetic/Sweep.kt" to 1))}",
            newPsiStampViolations(oneSite, mapOf("synthetic/Sweep.kt" to 1)).isEmpty(),
        )
        // 登记 2 处但实际 1 处 → 基线腐烂必红（缺陷已修却没核销）
        assertTrue(
            "登记数多于实测数必须报基线腐烂：${stalePsiStampSites(oneSite, mapOf("synthetic/Sweep.kt" to 2))}",
            stalePsiStampSites(oneSite, mapOf("synthetic/Sweep.kt" to 2)).any { it.contains("缺陷已修") },
        )
    }

    private companion object {
        /**
         * 缓存载体形状（扫描面准入）：project 级 userData 缓存键、内存 map 缓存字段、缓存条目类名。
         *
         * 刻意只认「缓存怎么落地」这几种实形态，不按类名猜（`EntityClassFinder` / `HbmXmlEntityResolver`
         * 这类名字里根本没有 Cache 的也都是缓存）。
         */
        val CACHE_CARRIER = Regex(
            """(Key\.create\s*[<(]|ConcurrentHashMap\s*<|LookupCache|[Cc]achedValueProvider|data class \w*Cached\b|\bval cache\b)""",
        )

        /** 被禁的失效基准 token（只认 PSI 版本；`ProjectRootModificationTracker` 不含这个前缀）。 */
        val PSI_STAMP = Regex("""PsiModificationTracker""")

        /**
         * 既有违规基线：`src/main/kotlin/...` 相对路径 → 站点数。
         *
         * 这 4 个文件是 2026-11-30 落地时的真实读数（判据不放宽，见类 KDoc「既有违规」一节）。
         * 每修一处就把计数减 1 并核销；全部清空后本表应为空表，主用例保持绿。
         */
        val KNOWN_PSI_STAMP_SITES: Map<String, Int> = mapOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/EntityAliasSweep.kt" to 2,
            "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/HbmXmlEntityResolver.kt" to 1,
            "src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/HibernateNamingConfigProbe.kt" to 1,
            "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/highlight/XmlCompletionSymbols.kt" to 1,
        )
    }
}
