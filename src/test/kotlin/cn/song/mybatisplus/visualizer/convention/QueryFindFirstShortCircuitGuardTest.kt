package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L44 守卫**：引用检索链上禁用 `findFirst()` 当短路。
 *
 * ## 守什么
 *
 * `src/main/kotlin` 全域（涂白注释/字符串后）不得出现 `.findFirst(` 形态。
 *
 * L44 的真机证据（2026-11-12，cust-big-demo 大工程）：`ReferencesSearch.search(...).findFirst()`
 * 稳定返回 null——同一方法 `Find Usages` 有 253 处引用、索引健康检查也干净。于是「检索拿不到 →
 * 静默返回 null → 上游退回占位骨架」，面板产物停在 `WHERE ( {{ criterion.condition }} ? )`。
 * 正确写法是 `forEach { hit = it; false }`：语义等价、同样提前终止，且不把结果收成 List。
 *
 * ## 不守什么（写清楚，免得这条守卫被当成万灵药）
 *
 * 1. **只钉形态，不钉语义**：`forEach` 写法里把 `false` 写成 `true`（不再提前终止）不红——
 *    那是性能面而不是本条规则面。
 * 2. **不判「检索失败要有诊断读数」**（L44 的正例后半句：空结果要打 `totalRefs` 之类埋点）。
 *    埋点是局部实现选择，源码扫描认不出「该不该在这里埋」，硬扫只会造误报。
 * 3. **不认自定义的 `findFirst(...)`**：仓内 `findFirstCallLiteral` / `findFirstSubTag` 是另一族
 *    API（`XmlTag.findFirstSubTag` 是 XML 子标签查找），词边界判据（`.findFirst(` 后必须紧跟左括号）
 *    天然不命中它们；反过来，将来真有一个自有函数叫 `findFirst`，它也会被点名——按 L44 的
 *    「宁可换个名字」处理，不要给守卫加特例。
 *
 * ## 豁免白名单（[FIND_FIRST_EXEMPTIONS]）
 *
 * 形状守卫一律留一个显式豁免口：`路径 → 理由`。两条机械判据把豁免钉住——
 * ①**理由不得为空**（空理由＝没有理由，直接点名）；
 * ②**豁免项必须仍在命中**（违规被修掉后豁免自动腐烂 → 红，要求删条目）。
 * 当前白名单为空：仓内零命中。
 */
class QueryFindFirstShortCircuitGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * @param files `(显示路径, 涂白后源码)`；主用例喂真实树，自证用例喂合成样本。
     * @param exemptions 豁免表（路径 → 理由）。豁免只在**命中确实存在**时才有意义（见 [staleExemptions]）。
     */
    internal fun findFirstViolations(
        files: List<Pair<String, String>>,
        exemptions: Map<String, String> = FIND_FIRST_EXEMPTIONS,
    ): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            if (exemptions.containsKey(path)) continue
            for (m in FIND_FIRST.findAll(code)) {
                out += "$path:${LessonsSourceScan.lineOf(code, m.range.first)} " +
                    "出现 `.findFirst(`——检索链短路会在大工程上稳定拿空（改用 forEach 提前终止）"
            }
        }
        return out
    }

    /** 豁免表反腐烂：空理由、或路径已不再命中（=违规已修，条目该删）都要点名。 */
    internal fun staleExemptions(
        files: List<Pair<String, String>>,
        exemptions: Map<String, String> = FIND_FIRST_EXEMPTIONS,
    ): List<String> {
        val hitsByPath = files.associate { (path, code) -> path to FIND_FIRST.findAll(code).count() }
        val out = ArrayList<String>()
        for ((path, reason) in exemptions) {
            if (reason.isBlank()) {
                out += "$path 的豁免没有写理由——豁免必须写明「为什么这里的 findFirst 不会短路失效」"
            }
            if ((hitsByPath[path] ?: 0) == 0) {
                out += "$path 已被登记豁免，但文件里已无 `.findFirst(`——违规已修，删掉这条豁免"
            }
        }
        return out
    }

    @Test
    fun `检索链不得用findFirst当短路`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿，不是合规证据",
            files.size >= 400,
        )
        val violations = findFirstViolations(files)
        assertTrue(
            "L44：引用检索链上出现 `findFirst()` 短路（真机大工程上它会稳定返回 null，上游于是静默退回占位骨架）。" +
                "改用 `search(...).forEach { hit = it; false }`，并在拿不到时留一条诊断读数。" +
                "违规 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
        val stale = staleExemptions(files)
        assertTrue("L44 豁免表腐烂：\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    /**
     * 自证：真实缺陷形态必被点名、合规写法与同族邻名不误报。
     *
     * 合成样本刻意用**真机那两条语句**（`ReferencesSearch.search(...).findFirst()` 与
     * `forEach { …; false }`），而不是「随便一个 findFirst」——S2 口径：合成样本只证规则看得见
     * 我造的形态，所以造的必须是生产里真会出现的形态。
     */
    @Test
    fun `自证_检索链findFirst必被点名且forEach与邻族API不误报`() {
        val bad = """
            class SyntheticTest {
                fun probe(target: PsiMethod): PsiReference? =
                    ReferencesSearch.search(target).findFirst()
            }
        """.trimIndent()
        val badHits = findFirstViolations(listOf("synthetic/Bad.kt" to LessonsSourceScan.codeOnly(bad)))
        assertEquals(
            "引用检索链上的 findFirst 必须被点名（实际 $badHits）",
            1,
            badHits.size,
        )
        assertTrue("命中消息要指出行号与写法：$badHits", badHits[0].startsWith("synthetic/Bad.kt:3"))

        val good = """
            class SyntheticTest {
                fun probe(target: PsiMethod): PsiReference? {
                    var hit: PsiReference? = null
                    ReferencesSearch.search(target).forEach { ref -> hit = ref; false }
                    return hit
                }
                fun tags(root: XmlTag): XmlTag? = root.findFirstSubTag("plugins")
                fun literal(project: Project) = IbatisJavaCallSites.findFirstCallLiteral(project, "ns", "id")
            }
        """.trimIndent()
        val goodHits = findFirstViolations(listOf("synthetic/Good.kt" to LessonsSourceScan.codeOnly(good)))
        assertTrue(
            "合规 forEach 写法与 `findFirstSubTag` / `findFirstCallLiteral` 这两个邻族 API 不得误报：$goodHits",
            goodHits.isEmpty(),
        )

        // 注释/KDoc 里「提」findFirst 不算违规——仓内 MbgExampleCallResolver 的 KDoc 就是这么写教训的。
        val documented = """
            class SyntheticTest {
                /** 历史上这里用 `search(...).findFirst()`，真机上恒空，故改 forEach。 */
                fun probe() = Unit
            }
        """.trimIndent()
        assertTrue(
            "KDoc 里解释 findFirst 教训不得被判违规：${findFirstViolations(listOf("synthetic/Doc.kt" to LessonsSourceScan.codeOnly(documented)))}",
            findFirstViolations(listOf("synthetic/Doc.kt" to LessonsSourceScan.codeOnly(documented))).isEmpty(),
        )
    }

    /** 自证：豁免机制本身有两道机械闸（空理由必红、已修掉的豁免必红）。 */
    @Test
    fun `自证_豁免必须带理由且失效豁免被点名`() {
        val files = listOf(
            "synthetic/Bad.kt" to LessonsSourceScan.codeOnly(
                """
                class SyntheticTest {
                    fun probe(t: PsiMethod) = ReferencesSearch.search(t).findFirst()
                }
                """.trimIndent(),
            ),
            "synthetic/Clean.kt" to LessonsSourceScan.codeOnly("class SyntheticTest { fun probe() = Unit }"),
        )
        // 有理由的豁免：放行，且不算腐烂
        val withReason = mapOf("synthetic/Bad.kt" to "该处是字节码常量池探测，不读引用索引")
        assertTrue(
            "带理由的豁免应放行：${findFirstViolations(files, withReason)}",
            findFirstViolations(files, withReason).isEmpty(),
        )
        assertTrue(
            "带理由且仍在命中的豁免不算腐烂：${staleExemptions(files, withReason)}",
            staleExemptions(files, withReason).isEmpty(),
        )
        // 空理由：必须点名
        val blankReason = mapOf("synthetic/Bad.kt" to "   ")
        assertTrue(
            "空理由的豁免必须被点名：${staleExemptions(files, blankReason)}",
            staleExemptions(files, blankReason).any { it.contains("没有写理由") },
        )
        // 违规已修掉的豁免：必须点名要求删除
        val fixed = mapOf("synthetic/Clean.kt" to "曾经违规，现已改成 forEach")
        assertTrue(
            "豁免指向的文件已无命中时必须点名（否则条目永久腐烂）：${staleExemptions(files, fixed)}",
            staleExemptions(files, fixed).any { it.contains("已无") },
        )
    }

    private companion object {
        /**
         * 命中形态：`.findFirst(`（词边界靠「点 + 紧跟左括号」保证）。
         *
         * 尾随 `\s*\(` 而不是 `()`：真机上写过 `findFirst ()` 这种空格的也存在；
         * 而 `findFirstSubTag(` / `findFirstCallLiteral(` 在 `findFirst` 之后是字母，天然不命中。
         */
        val FIND_FIRST = Regex("""\.findFirst\s*\(""")

        /** 豁免白名单：`src/main/kotlin/...` 相对路径 → 理由（非空，且必须仍命中）。当前为空。 */
        val FIND_FIRST_EXEMPTIONS: Map<String, String> = emptyMap()
    }
}
