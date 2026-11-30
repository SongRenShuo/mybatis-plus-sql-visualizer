package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L73 守卫（2026-11-30 收窄）**：文本扫描旁路必须随**内容来源**扩域——片段文本与整文件同源。
 *
 * ## 守什么
 *
 * 仓里有一类「扫原文 + 查 PSI/索引」的预解析旁路，它把**SQL 文本**喂给一个注入表：最典型的是
 * `XmlPreviewService.resolveStaticFields(…)`（`@类@字段` 静态常量 → 字面量注入表）。这类旁路的判据是
 * **渲染域 == 扫描域**，机械表述为两条**调用点面**判据：
 *
 *  1. **实参里已经写了片段来源就必须展开**：`resolveStaticFields(…)` 的实参出现 `crossNamespace` /
 *     `fragments` 时，实参里必须同时出现 `.values` 展开（`crossNamespace.fragments.values`）。把来源对象
 *     整个塞进去＝没扩域，喂进去的仍不是片段**文本**。
 *  2. **同源面：只喂「本文件那一段文本」时，那一段文本必须不是片段来源的解析输入**：同一函数里出现
 *     `crossNamespace… = <解析器>.resolve(<文本标识>, …)` 绑定，而调用点只喂 `<文本标识>`（实参里既无片段
 *     来源、也无 `.values` 展开）→ 漏域。这是 D264/L73 的原始形态：片段在**另一个文件**里，只扫当前文件
 *     时片段内的 `<bind value="@类@字段"/>` 会漏出注入表。
 *
 * ## 为什么收窄（2026-11-30）
 *
 * 收窄前判据 2 是「**调用点所在函数体**里出现 `crossNamespace` / `fragments` 字样，就要求该函数里**每个**
 * 旁路调用点都喂片段」。函数体是整片词袋：函数里另有一个同名局部、把片段表透传给别的服务、注释剥完只剩
 * 一个 `fragments` 参数名，都会把**合法的单文本调用**判红——误报面大且修法只能是加豁免（L126 口径：不把
 * 合法调用逼成加豁免）。收窄后触发面从「函数体词袋」降到「实参与那次 `resolve(<文本标识>, …)` 的**同一个
 * 标识符**」：只有「这段文本既是片段来源的输入、又是旁路唯一的输入」才判红，这正是漏域的充要形态。
 *
 * ## 证据（L73，T-BindStaticRefCrossNs，2026-11-16 用户 `cyzc-platform` / IDEA 2026.3）
 *
 * `T-IC-02` 加跨命名空间 include 后，`XmlPreviewService.preview` 的静态常量扫描仍只传 `fileText`；
 * 片段内 `<bind value="@com.cyzc...DicConstants@DIC_VALUE_STATION_CATEGORY_BIKE"/>` 因此漏出注入表 →
 * `Ognl` 按 `类@字段` 键取到 null 且不报错 → 出现「求值为空」红条。同一条语句里**本地**写的
 * `@…DIC_VALUE_BIKE_ORDER_END` 正常回填——这种**差分形态**就是漏域现场。修法（`ad1deacb0`）＝多文本入口
 * (`buildList { add(fileText); addAll(crossNamespace.fragments.values) }`)。
 *
 * ## 不守什么（不扩大）
 *
 * 1. **不判其它旁路**（`resolveEwPlaceholders`、参数类型解析）：它们按语句/签名取，不吃整段文本，
 *    本条只钉登记的**文本扫描旁路**（[TEXT_SCAN_BYPASSES]）。要扩就扩登记表，别靠猜。
 * 2. **不判 `findFieldByName(…, checkBases=)`**：那是运行时反射对齐（同轮的另一半修复），与文本域无关。
 * 3. **不要求每个调用点都带片段**：无 project / 无片段时 `crossNamespace.fragments` 为空表，行为与改动前
 *    一致；只喂单文本、且该文本不是片段来源的解析输入时，本条不判。
 */
class TextScanDomainParityGuardTest {

    /** 判定内核：返回 `路径:行号` 的违规点集合。 */
    internal fun scanDomainViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            val fns = LessonsSourceScan.fnSites(code)
            for (bypass in TEXT_SCAN_BYPASSES) {
                for (site in LessonsSourceScan.callSitesOf(code, bypass)) {
                    val args = LessonsSourceScan.callArgs(code, site)
                    val at = "$path:${LessonsSourceScan.lineOf(code, site)} `$bypass(…)`"
                    if (FRAGMENT_SOURCE.containsMatchIn(args)) {
                        // 判据 1：实参里写了片段来源，就必须展开成 `…fragments.values`
                        if (!FRAGMENT_EXPANSION.containsMatchIn(args)) {
                            out += "$at 的实参里出现了片段来源却没有展开——L73：喂进去的必须是片段**文本**" +
                                "（`crossNamespace.fragments.values`），把来源对象整个塞进去等于没扩域，" +
                                "片段内的写法照样漏出注入表"
                        }
                        continue
                    }
                    // 判据 2：只喂「本文件那一段文本」，而这段文本正是片段来源的解析输入 → 漏域
                    val owner = LessonsSourceScan.enclosingFn(fns, site) ?: continue
                    val sameText = FRAGMENT_BINDING.findAll(owner.body)
                        .map { it.groupValues[1] }
                        .filter { Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(args) }
                        .toList()
                    if (sameText.isEmpty()) continue
                    out += "$at 只喂了本文件文本（${sameText.joinToString()}），而 ${owner.name} 里 " +
                        "`crossNamespace` 正是从同一段文本解析出来的——L73：文本扫描旁路必须随内容来源扩域" +
                        "（渲染域 == 扫描域）；片段在**另一个文件**里，只扫当前文件时片段内的写法会漏出注入表" +
                        "（表现：同一条语句里本地写法生效、片段里的同样写法求值为空）。实参里要带上 " +
                        "`crossNamespace.fragments.values`"
                }
            }
        }
        return out
    }

    /** 正对照：真正把片段文本喂进旁路的调用点（数量为 0 时「零违规」不是证据）。 */
    internal fun fragmentFedCallSites(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            for (bypass in TEXT_SCAN_BYPASSES) {
                for (site in LessonsSourceScan.callSitesOf(code, bypass)) {
                    if (FRAGMENT_EXPANSION.containsMatchIn(LessonsSourceScan.callArgs(code, site))) {
                        out += "$path:${LessonsSourceScan.lineOf(code, site)}"
                    }
                }
            }
        }
        return out
    }

    /** 扫描面自检：旁路调用点总数（登记表腐烂 / 函数改名后这里会掉到 0）。 */
    internal fun bypassCallSites(files: List<Pair<String, String>>): List<String> =
        files.flatMap { (path, code) ->
            TEXT_SCAN_BYPASSES.flatMap { bypass ->
                LessonsSourceScan.callSitesOf(code, bypass).map { "$path:${LessonsSourceScan.lineOf(code, it)}" }
            }
        }

    @Test
    fun `文本扫描旁路的实参必须含片段文本`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        val sites = bypassCallSites(files)
        assertTrue(
            "扫描面异常：登记的文本扫描旁路只找到 ${sites.size} 个调用点（应 ≥ 3）——" +
                "函数改名/挪包后判据会静默空转，先修登记表",
            sites.size >= 3,
        )
        val fed = fragmentFedCallSites(files)
        assertTrue(
            "正对照失败：没有一个调用点把片段文本喂进旁路（应 ≥ 1）——扫描器失准，「零违规」不能当合规证据",
            fed.isNotEmpty(),
        )
        val violations = scanDomainViolations(files)
        assertTrue(
            "L73：文本扫描旁路没随内容来源扩域。违规 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：同源单文本必红 / 塞来源对象必红 / 双源不误报 / 只提字样与单源合法调用不误报。 */
    @Test
    fun `自证_同源单文本与塞来源对象各必红而双源与无绑定不误报`() {
        val missed = """
            internal fun preview(fileText: String, project: Any?) {
                val crossNamespace = XmlCrossNsFragmentResolver.resolve(fileText, project)
                val warnings = mutableListOf<String>()
                val staticValues = resolveStaticFields(listOf(fileText), project, warnings)
                consume(staticValues)
            }
        """.trimIndent()
        val missedHits = scanDomainViolations(listOf("synthetic/ui/XmlPreviewService.kt" to LessonsSourceScan.codeOnly(missed)))
        assertEquals("同源单文本必须被点名（实际 $missedHits）", 1, missedHits.size)
        assertTrue("命中要给出修法：$missedHits", missedHits[0].contains("crossNamespace.fragments.values"))

        // 判据 1：把来源对象整个塞进实参（没 `.values` 展开）同样是漏域，必须点名
        val halfWired = """
            internal fun preview(fileText: String, project: Any?) {
                val crossNamespace = XmlCrossNsFragmentResolver.resolve(fileText, project)
                val warnings = mutableListOf<String>()
                val staticValues = resolveStaticFields(crossNamespace, project, warnings)
                consume(staticValues)
            }
        """.trimIndent()
        val halfHits = scanDomainViolations(listOf("synthetic/ui/XmlPreviewService.kt" to LessonsSourceScan.codeOnly(halfWired)))
        assertEquals("塞来源对象没展开必须被点名（实际 $halfHits）", 1, halfHits.size)
        assertTrue("命中要指出「没展开」：$halfHits", halfHits[0].contains("没有展开"))

        val covered = """
            internal fun preview(fileText: String, project: Any?) {
                val crossNamespace = XmlCrossNsFragmentResolver.resolve(fileText, project)
                val warnings = mutableListOf<String>()
                val staticValues = resolveStaticFields(
                    buildList {
                        add(fileText)
                        addAll(crossNamespace.fragments.values)
                    },
                    project,
                    warnings,
                )
                consume(staticValues)
            }
        """.trimIndent()
        val coveredHits = scanDomainViolations(listOf("synthetic/ui/XmlPreviewService.kt" to LessonsSourceScan.codeOnly(covered)))
        assertTrue("双源实参不得误报：$coveredHits", coveredHits.isEmpty())
        assertEquals(
            "正对照必须数得到这个片段来源调用点",
            1,
            fragmentFedCallSites(listOf("synthetic/ui/XmlPreviewService.kt" to LessonsSourceScan.codeOnly(covered))).size,
        )

        // 收窄掉的误报面：函数里出现 `fragments` 字样（这里是入参名），但没有 `crossNamespace = …resolve(<文本>,`
        // 绑定 → 合法的单文本调用，不得判红（收窄前这条会红，只能靠加豁免）。
        val mentionsOnly = """
            internal fun preview(fileText: String, project: Any?, fragments: List<String>) {
                val warnings = mutableListOf<String>()
                val staticValues = resolveStaticFields(fileText, project, warnings)
                consume(staticValues, fragments)
            }
        """.trimIndent()
        assertTrue(
            "只提字样、没有同源绑定不得误报：${
                scanDomainViolations(listOf("synthetic/ui/XmlPreviewService.kt" to LessonsSourceScan.codeOnly(mentionsOnly)))
            }",
            scanDomainViolations(
                listOf("synthetic/ui/XmlPreviewService.kt" to LessonsSourceScan.codeOnly(mentionsOnly)),
            ).isEmpty(),
        )

        // 注解 SQL 预览：没有片段来源（单文本域本来就对），不得误报
        val singleSource = """
            internal fun previewAnnotation(sql: String, project: Any?) {
                val warnings = mutableListOf<String>()
                val staticValues = XmlPreviewService.resolveStaticFields(sql, project, warnings)
                consume(staticValues)
            }
        """.trimIndent()
        assertTrue(
            "无片段来源的单文本调用不得误报：${
                scanDomainViolations(listOf("synthetic/ui/AnnotationSqlPreviewService.kt" to LessonsSourceScan.codeOnly(singleSource)))
            }",
            scanDomainViolations(
                listOf("synthetic/ui/AnnotationSqlPreviewService.kt" to LessonsSourceScan.codeOnly(singleSource)),
            ).isEmpty(),
        )
        assertEquals(
            "旁路调用点自检：双源与单源两例各 1 个调用点",
            2,
            bypassCallSites(
                listOf(
                    "synthetic/ui/XmlPreviewService.kt" to LessonsSourceScan.codeOnly(covered),
                    "synthetic/ui/AnnotationSqlPreviewService.kt" to LessonsSourceScan.codeOnly(singleSource),
                ),
            ).size,
        )
    }

    private companion object {
        /** 登记的**文本扫描旁路**（吃整段 SQL 文本 → 注入表）。扩面就扩这里。 */
        val TEXT_SCAN_BYPASSES = listOf("resolveStaticFields")

        /** 「函数/实参里已经拿到了跨命名空间片段」的机械标记。 */
        val FRAGMENT_SOURCE = Regex("""\b(crossNamespace\w*|fragments)\b""")

        /** 片段文本的**展开**形态（把片段表展开成文本集合）；判据 1 要求它出现在实参里。 */
        val FRAGMENT_EXPANSION = Regex("""\bfragments\s*\.\s*values\b|\.\s*values\b""")

        /** 同源绑定：`crossNamespace… = <解析器>.resolve(<文本标识>, …)`，捕获那段文本的标识符。 */
        val FRAGMENT_BINDING = Regex("""(?m)\bcrossNamespace\w*\s*=\s*[^\n(]*\(\s*([A-Za-z_]\w*)\s*,""")
    }
}
