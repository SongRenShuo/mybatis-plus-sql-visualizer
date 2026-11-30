package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L79 守卫**：按名字找目标（语句 id / 资源名 / 配置键）时必须锚定**声明的命名空间**，禁「容错尾缀匹配」。
 *
 * ## 守什么
 *
 * 身份判定面上（文件里出现 `statementId` / `refid` / `namespace` 这类身份词的文件），禁止两种
 * 「任意前缀 + 同名尾段」的落笔形态：
 *
 *  - `endsWith(".$xxx")`——点号开头的**插值**尾缀（`value.endsWith(".\$statementId")`）；
 *  - `endsWith("." + xxx)`——同样的东西用拼接写。
 *
 * 判据成立的理由是引擎侧语义：多命名空间语料里「同名 id 的另一条语句」是**另一条语句**，尾缀匹配会把它
 * 认成同一条。放宽匹配必须能说出引擎的等价语义（如 iBatis 的 `namespace + "." + id`），说不出就不该放宽。
 *
 * 不放宽成「所有 `endsWith`」：静态扩展名判定（`.class` / `.jar`）与身份无关，**不在**被禁形态里
 * （正则要求点号后面跟插值/拼接，静态字面量进不来）。
 *
 * ## 证据（L79，T-IbatisXmlArrowNamespace，2026-11-16 用户沙盒第三轮报障）
 *
 * `sqlmap/User.xml:62` 的 `<select id="selectById">` 点箭头跳到 `cust-big-demo` 的
 * `OdLogistics60233DaoImpl.java:37`。`IbatisJavaCallSites.matches` 自券 B（`d04033aad`）起有第三条子句
 * `value.endsWith(".\$statementId") && value.length > statementId.length + 1`；词索引按词（`selectById`）
 * 取候选，而 demo 的 `cust-order` 里遍地 `Od*.selectById`，`limit=1` 直接返回第一个命中 ⇒ 跨命名空间误跳。
 * 修法（`2eecbdcba`）＝只认「裸 `id`」与「本文件 `namespace.` + `id`」两种**精确**形态：
 * `value == statementId || value == "$namespace.$statementId"`。反向把尾缀子句加回恰 1 红。
 *
 * ## 不守什么（不扩大）
 *
 * 1. **不判 `==` / `startsWith`**：精确比较是正路；`startsWith` 在身份面上少用且不构成「同名尾段」。
 * 2. **不判正则里的通配**：`Regex(".*\\.$name")` 这类形态仓内零实例，凭空禁会造误报（L126）。
 * 3. **不判身份词本身的取值**（`namespace` 是否为空、`id` 是否带点）：那是解析侧语义，另有解析用例覆盖。
 */
class IdentityNamespaceAnchorGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * 基线（[IDENTITY_SUFFIX_BASELINE]）：`路径#被禁形态文本` → 允许处数 + 理由。命中里前
     * [SuffixBaseline.maxHits] 处放行（既有红如实登记，不改 `src/main` 凑绿），第 N+1 处起报红。
     * **只许收缩**：修掉一处就把上限减一，减到 0 时删条目——[staleSuffixBaseline] 两方向都钉。
     */
    internal fun toleranceSuffixViolations(
        files: List<Pair<String, String>>,
        baseline: Map<String, SuffixBaseline> = IDENTITY_SUFFIX_BASELINE,
    ): List<String> {
        val out = ArrayList<String>()
        for ((key, sites) in suffixHits(files)) {
            val allowed = baseline[key]?.maxHits ?: 0
            val form = key.substringAfter('#')
            for ((path, line) in sites.drop(allowed)) {
                out += "$path:$line 身份判定用了容错尾缀 `$form`——" +
                    "L79：多命名空间语料里「同名 id 是另一条语句」，尾缀匹配会跨域认领" +
                    "（真机：`User.xml` 的 `selectById` 跳到了 `OdLogistics60233DaoImpl`）。" +
                    "只认裸 `id` 与本文件 `namespace + \".\" + id` 两种**精确**形态；" +
                    "放宽必须能说出引擎侧等价语义，说不出就不该放宽"
            }
        }
        return out
    }

    /**
     * 基线反腐烂（两方向）：① 条目必须仍在命中——修掉之后条目要删（否则基线永久腐烂）；② 命中数不得
     * 超出登记上限（超了说明新增了同一形态的违规，必须改代码，**不许抬高上限**）。
     */
    internal fun staleSuffixBaseline(
        files: List<Pair<String, String>>,
        baseline: Map<String, SuffixBaseline> = IDENTITY_SUFFIX_BASELINE,
    ): List<String> {
        val out = ArrayList<String>()
        val hits = suffixHits(files)
        for ((key, base) in baseline) {
            if (base.reason.isBlank()) out += "$key 的基线没有写理由——必须说明「为什么这里的尾缀匹配不是跨域认领」"
            val n = hits[key]?.size ?: 0
            when {
                n == 0 -> out += "$key 已登记基线，但该处已无容错尾缀——已修，删掉这条基线"
                n > base.maxHits -> out += "$key 基线登记上限 ${base.maxHits} 处，实际命中 $n 处——" +
                    "新增的同形态违规必须改代码，不许抬高基线上限"
            }
        }
        return out
    }

    /** 全部命中：`路径#被禁形态文本` → 命中点清单（基线判定与反腐烂共用同一份读数）。 */
    internal fun suffixHits(files: List<Pair<String, String>>): Map<String, List<Pair<String, Int>>> {
        val hits = LinkedHashMap<String, MutableList<Pair<String, Int>>>()
        for ((path, code) in files) {
            if (!IDENTITY_VOCAB.containsMatchIn(code)) continue
            for (re in TOLERANT_SUFFIX_FORMS) {
                for (m in re.findAll(code)) {
                    hits.getOrPut("$path#${m.value.trim()}") { ArrayList() }
                        .add(path to LessonsSourceScan.lineOf(code, m.range.first))
                }
            }
        }
        return hits
    }

    /** 一条基线：允许处数 + 理由（理由为空即红）。 */
    internal data class SuffixBaseline(val maxHits: Int, val reason: String)

    /** 正对照：身份面上的**精确**比较处数（`== <身份变量>` 形态），证明扫描器看得见正路写法。 */
    internal fun exactIdentityComparisons(files: List<Pair<String, String>>): Int =
        files.sumOf { (_, code) ->
            if (!IDENTITY_VOCAB.containsMatchIn(code)) 0
            else EXACT_COMPARISON.findAll(code).count()
        }

    /** 扫描面自检：身份判定面的文件清单（面塌了这条守卫就整体空转）。 */
    internal fun identityFiles(files: List<Pair<String, String>>): List<String> =
        files.filter { (_, code) -> IDENTITY_VOCAB.containsMatchIn(code) }.map { it.first }

    @Test
    fun `身份判定不得用容错尾缀匹配`() {
        // 被禁形态**写在字符串字面量里**（`endsWith(".\$statementId")`），故用 commentFree（剥注释、留字符串）
        val files = LessonsSourceScan.mainTextsKeepingStrings()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        val surface = identityFiles(files)
        assertTrue(
            "扫描面异常：只认出 ${surface.size} 个身份判定文件（应 ≥ 30）——面塌了就整体空转",
            surface.size >= 30,
        )
        // 正对照（L14 口径）：精确比较必须数得到，否则「零违规」与「扫描器瞎了」读数相同
        val exact = exactIdentityComparisons(files)
        assertTrue(
            "正对照失败：身份面上的精确比较只数到 $exact 处（应 ≥ 10）——扫描器失准",
            exact >= 10,
        )
        // 基线只许收缩：登记上限之和就是「此刻容忍的既有红总数」，多一处即红（新增违规改代码，不改基线）
        val tolerated = IDENTITY_SUFFIX_BASELINE.values.sumOf { it.maxHits }
        assertTrue(
            "L79 基线被抬高：登记上限之和 $tolerated 处（只许收缩，≤ 4）——新增同形态违规必须改代码，不许扩基线",
            tolerated <= 4,
        )
        val violations = toleranceSuffixViolations(files)
        assertTrue(
            "L79：身份判定用了容错尾缀（超出基线登记上限的部分）。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
        val stale = staleSuffixBaseline(files)
        assertTrue("L79 基线腐烂：\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    /** 自证：插值尾缀与拼接尾缀各必红；精确形态与静态扩展名判定不误报。 */
    @Test
    fun `自证_插值与拼接尾缀各必红而精确比较与扩展名判定不误报`() {
        val interpolated = """
            internal object Synthetic {
                fun matches(value: String, statementId: String): Boolean =
                    value.endsWith("." + statementId) || value.endsWith("." + "$" + "statementId")
            }
        """.trimIndent()
        val hits = toleranceSuffixViolations(listOf("synthetic/nav/Matcher.kt" to LessonsSourceScan.commentFree(interpolated)))
        assertEquals("插值尾缀与拼接尾缀各算一处（实际 $hits）", 2, hits.size)
        assertTrue("命中要指命名空间锚定：$hits", hits[0].contains("namespace"))

        val conforming = """
            internal object Synthetic {
                fun matches(value: String, namespace: String?, statementId: String): Boolean {
                    if (value == statementId) return true
                    return namespace != null && value == "${'$'}namespace.${'$'}statementId"
                }
                fun isClass(name: String): Boolean = name.endsWith(".class") || name.endsWith(".jar")
            }
        """.trimIndent()
        val ok = toleranceSuffixViolations(listOf("synthetic/nav/Matcher.kt" to LessonsSourceScan.commentFree(conforming)))
        assertTrue("精确比较与静态扩展名判定都不得误报：$ok", ok.isEmpty())
        assertTrue(
            "正对照必须数得到精确比较",
            exactIdentityComparisons(listOf("synthetic/nav/Matcher.kt" to LessonsSourceScan.commentFree(conforming))) >= 2,
        )
        assertEquals(
            "身份面准入自检：带身份词的文件进面、扩展名判定文件不进面",
            listOf("synthetic/nav/Matcher.kt"),
            identityFiles(
                listOf(
                    "synthetic/nav/Matcher.kt" to LessonsSourceScan.commentFree(conforming),
                    "synthetic/io/FileKind.kt" to LessonsSourceScan.commentFree("fun k(n: String) = n.endsWith(\".jar\")"),
                ),
            ).filter { it.startsWith("synthetic/") },
        )
    }

    /**
     * 自证基线机制：登记处放行、超出上限必红、修掉后条目必红（两方向反腐烂）、空理由必红。
     *
     * 基线不是「不判了」——同一条判据仍在跑，只是把**落地时刻已存在的**那几处按处数钉住：新增一处
     * 立刻红，修掉一处也必须同步把上限减一，条目本身会因此变红要求删除。
     */
    @Test
    fun `自证_基线按处数放行而超限与修掉与空理由各必红`() {
        val sample = """
            internal object SyntheticBaseline {
                fun matches(ref: String?, statementId: String): Boolean {
                    val refid = ref ?: return false
                    return refid == statementId || refid.endsWith(".${'$'}statementId")
                }
            }
        """.trimIndent()
        val files = listOf("synthetic/nav/Baseline.kt" to LessonsSourceScan.commentFree(sample))
        val key = "synthetic/nav/Baseline.kt#refid.endsWith(\".${'$'}"
        val registered = mapOf(key to SuffixBaseline(1, "合成样本：登记一处既有红"))
        assertTrue(
            "登记在基线里的那一处必须放行：${toleranceSuffixViolations(files, registered)}",
            toleranceSuffixViolations(files, registered).isEmpty(),
        )
        assertTrue(
            "仍在命中的基线不算腐烂：${staleSuffixBaseline(files, registered)}",
            staleSuffixBaseline(files, registered).isEmpty(),
        )
        // 同一键（同一文件 + 同一形态）出现两处：基线只放行 1 处，第二处必红
        val twice = """
            internal object SyntheticBaseline {
                fun matches(ref: String?, statementId: String): Boolean {
                    val refid = ref ?: return false
                    if (refid.endsWith(".${'$'}statementId")) return true
                    return refid.endsWith(".${'$'}statementId")
                }
            }
        """.trimIndent()
        val doubled = listOf("synthetic/nav/Baseline.kt" to LessonsSourceScan.commentFree(twice))
        assertEquals(
            "基线按**处数**放行：第二处同形态命中必须报红（不许靠「同一形态」无限豁免）",
            1,
            toleranceSuffixViolations(doubled, registered).size,
        )
        assertTrue(
            "超出登记上限时反腐烂也要点名：${staleSuffixBaseline(doubled, registered)}",
            staleSuffixBaseline(doubled, registered).any { it.contains("不许抬高基线上限") },
        )
        val fixed = mapOf(key to SuffixBaseline(1, "曾经有一处"))
        assertTrue(
            "已修掉的基线必须点名要求删除：${staleSuffixBaseline(listOf("synthetic/nav/Baseline.kt" to ""), fixed)}",
            staleSuffixBaseline(listOf("synthetic/nav/Baseline.kt" to ""), fixed).any { it.contains("已修") },
        )
        val blankReason = mapOf(key to SuffixBaseline(1, "  "))
        assertTrue(
            "空理由的基线必须点名：${staleSuffixBaseline(files, blankReason)}",
            staleSuffixBaseline(files, blankReason).any { it.contains("没有写理由") },
        )
    }

    private companion object {
        /** 「身份判定面」：文件里出现这些身份词才进面（扩展名判定等与身份无关的 `endsWith` 不入面）。 */
        val IDENTITY_VOCAB = Regex("""\b(statementId|refid|refId|namespace)\b""")

        /** 被禁的四种落笔形态：插值尾缀 / 拼接尾缀（`endsWith`、`removeSuffix`、`suffix =` 三种载体）。 */
        val TOLERANT_SUFFIX_FORMS = listOf(
            Regex("""\b\w+\.endsWith\s*\(\s*"\.[^"\n]*\$"""),
            Regex("""\b\w+\.endsWith\s*\(\s*"\."\s*\+"""),
            Regex("""\b\w+\.removeSuffix\s*\(\s*"\.[^"\n]*\$"""),
        )

        /** 精确比较：`== <身份变量>` / `== "$namespace.…"` 之类。 */
        val EXACT_COMPARISON = Regex("""==\s*(\w*(?:statementId|refid|refId|namespace)\w*|")""")

        /**
         * 既有红基线：`路径#被禁形态文本 → 处数上限 + 理由`。**只许收缩**。
         *
         * 落地时刻（2026-11-30）真实树有 4 处，按「既有红如实登记、不改 `src/main` 凑绿」口径登记：
         *
         * 1. `ui/highlight/OgnlVariableSources.refidMatches`——`ref == sqlId || ref.endsWith(".$sqlId")`，
         *    与 L79 事故同形（尾缀认领）。修法：按本文件 `namespace + "." + id` 精确比较，或先把 refid
         *    解析成（namespace, id）再比。修掉后把本条上限减到 0 并删条目。
         * 2. `xml/XmlPreviewModel` 三处（`isKindBranchId` / `realKindPreferredBranch` /
         *    `kindDrivenConditionIds`）——MBG Criterion 的分支 id 是 `<criterion 表达式>.singleValue`，
         *    这三处按 kind 尾段认领「任意 criterion 的同 kind 分支」，属同形态但语义是**本文件内**
         *    的分支族归组（不跨命名空间找语句），故登记而不改代码。修法：给分支 id 建立显式索引
         *    （表达式 → kind → 分支 id）再精确查。
         */
        val IDENTITY_SUFFIX_BASELINE: Map<String, SuffixBaseline> = linkedMapOf(
            "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/highlight/OgnlVariableSources.kt" +
                "#ref.endsWith(\".\$" to SuffixBaseline(
                maxHits = 1,
                reason = "既有红（登记基线）：`refidMatches` 用 `ref.endsWith(\".\$sqlId\")` 做容错尾缀，" +
                    "与 L79 事故（User.xml 的 selectById 跳到 OdLogistics60233DaoImpl）同形——多命名空间" +
                    "语料下会把别的 namespace 的同名 id 认成本文件的。修法：只认裸 id 与本文件 " +
                    "`namespace + \".\" + id` 精确形态（另立缺陷），修完把上限减到 0 并删本条",
            ),
            "src/main/kotlin/cn/song/mybatisplus/visualizer/xml/XmlPreviewModel.kt" +
                "#id.endsWith(\".\$" to SuffixBaseline(
                maxHits = 2,
                reason = "既有红（登记基线）：`isKindBranchId` 与 `kindDrivenConditionIds` 按 " +
                    "`<criterion 表达式>.<kind>` 的 kind 尾段认领分支 id。语义是**本文件内**的 MBG " +
                    "分支族归组（不跨命名空间找语句），但形态与 L79 被禁形态相同，故按既有红登记。" +
                    "修法：建「表达式 → kind → 分支 id」显式索引后精确查，修完删本条",
            ),
            "src/main/kotlin/cn/song/mybatisplus/visualizer/xml/XmlPreviewModel.kt" +
                "#it.endsWith(\".\$" to SuffixBaseline(
                maxHits = 1,
                reason = "既有红（登记基线）：`realKindPreferredBranch` 用 `it.endsWith(\".\$best\")` 从" +
                    "组内分支 id 里挑 kind 命中者，同上一族。修法同上（显式索引后精确查），修完删本条",
            ),
        )
    }
}
