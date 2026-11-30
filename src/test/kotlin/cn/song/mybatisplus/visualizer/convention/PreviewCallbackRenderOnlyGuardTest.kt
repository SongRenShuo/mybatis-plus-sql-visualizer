package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L110 守卫**：预览回调（EDT）只许渲染，索引/PSI 解析必须在 `previewAsync` 的 compute 块里预解析。
 *
 * ## 「回调」在本类里的**可扫定义**（先把判据说死，免得各人理解不同）
 *
 * `SqlPreviewService.previewAsync(project, compute, onResult)` 的**第三个实参**，取两种书写形态：
 *
 *  1. 尾随 lambda：`previewAsync(project, { …compute… }) { result -> … }` → 取 `)` 之后那个 `{…}`；
 *  2. 命名实参：`previewAsync(project, compute, onResult = { result -> … })` → 取 `onResult =` 之后那个 `{…}`。
 *
 * 「回调体」＝该 lambda 的 `{ … }`（按大括号配平，涂白注释/字符串后取），**只认字面体**。
 *
 * ## 守什么
 *
 * 回调体里不得出现两类东西：
 *
 *  - **索引/VFS/PSI 取用令牌**（[EDT_BANNED_TOKENS]）：`FileBasedIndex` / `ProjectFileIndex` /
 *    `MapperNamespaceIndex` / `FilenameIndex` / `PsiManager` / `PsiDocumentManager` /
 *    `PsiShortNamesCache` / `JavaPsiFacade`；
 *  - **已登记的解析入口调用**（[PARSE_ENTRYPOINTS]）：这些函数的内部本来就查索引/读盘，
 *    在回调里调它们与直接写 `FileBasedIndex` 等价。真机事故就长这样：
 *    `ConvertToSqlAction.tryMapperXmlMethodFallback` → `MapperNavigationTargets.statementTagsFor`
 *    → `MapperNamespaceIndex.getMapperXmlFiles` → `FileBasedIndex.getContainingFiles`，
 *    入口是 `previewAsync$lambda$0$2`（`invokeLater`）。
 *
 * L110 证据（2026-11-26 真机 runIde）：两条 `SEVERE - #c.i.u.SlowOperations`
 * （`Plugin to blame: MyBatis SQL Visualizer version: 2026.11.26-beta.2`、`Last Action: …ConvertToSqlAction`）。
 * 修复提交 `c5685aee8`；单文件钉子见 `ConvertToSqlActionTest.testMapperXml兜底锚点解析不在EDT回调链`，
 * 本类把它推广到**全部** `previewAsync` 调用点（同一根因在 `ConvertToSqlAction` 里有 42 个回调）。
 *
 * ## 不守什么（写清边界，别把本守卫当全量 EDT 审计）
 *
 * 1. **只追一层调用**：回调体**字面** + 回调体直接调用的那个辅助函数（[callbackCalleesOf] 建的函数体索引，
 *    同名先本文件、再全集）。**不追第二层以上**——再往下走，「回调 → 展示函数 → 定位函数 → PSI」这种
 *    正常渲染链会一片红，守卫上线当天就会被加豁免。代价：三层以上的「回调 → 包装 → 包装 → 查索引」
 *    漏报，那半边靠 `ConvertToSqlActionTest` 的单文件接线断言与真机 log 兜。
 *    （一层深度不是凑数：2026-11-26 真机事故正是**两级**——回调 → `tryMapperXmlMethodFallback` →
 *    `MapperNavigationTargets.statementTagsFor` → `FileBasedIndex.getContainingFiles`，只扫字面会漏掉它。）
 * 2. **不判 compute 块里**是否真的做了预解析：`compute` 里什么都不做也绿。理由同 L110 正例——
 *    「解析放进 compute 块，连 compute 抛错的异常分支也备料」是接线问题，源码扫描认不出「该不该在这里备料」。
 * 3. **不覆盖其他异步回调**（`ReadAction.nonBlocking(...).finishOnUiThread`、`invokeLater` 裸派发）：
 *    本条只按 L110 原文的 `previewAsync` 面写；把面扩到所有 `invokeLater` 会造大量误报（渲染本身就在 EDT）。
 *
 * ## 入口登记表会腐烂吗
 *
 * [PARSE_ENTRYPOINTS] 里的函数名若从仓里消失（改名/删除），[staleParseEntrypoints] 会红并要求同步——
 * 否则「登记了但早已不存在」的入口会让这条守卫静默失去一半判别力。
 */
class PreviewCallbackRenderOnlyGuardTest {

    /** 一处回调体（起始行号 + 涂白后的 lambda 体文本）。 */
    internal data class CallbackSite(val line: Int, val body: String)

    /**
     * 从涂白源码里取出全部 `previewAsync` 回调体（见类 KDoc 的可扫定义）。
     *
     * 括号/大括号都按配平取，不用固定窗口——窗口写法会把相邻函数的调用算进回调，误报的来源。
     */
    internal fun previewCallbacks(code: String): List<CallbackSite> {
        val out = ArrayList<CallbackSite>()
        for (call in PREVIEW_ASYNC.findAll(code)) {
            // 跳过 previewAsync 自己的**声明**（`fun previewAsync(project, compute, onResult)`）：
            // 它的「函数体」是实现本身，不是回调体——把实现体当回调会误报，也会把读数虚高。
            val prefix = code.substring(0, call.range.first).trimEnd()
            if (prefix.endsWith("fun")) continue
            val open = call.range.last // `previewAsync(` 末尾的左括号
            val close = LessonsSourceScan.balanced(code, open, '(', ')')
            if (close < 0) continue
            val args = code.substring(open + 1, close)
            // 形态 2：命名实参 onResult = { … }
            val named = NAMED_ON_RESULT.find(args)
            if (named != null) {
                val brace = open + 1 + named.range.last // `=` 之后
                val body = LessonsSourceScan.braceBodyFrom(code, brace)
                if (body != null) out += CallbackSite(LessonsSourceScan.lineOf(code, body.first), code.substring(body))
                continue
            }
            // 形态 1：尾随 lambda（`)` 之后的首个 `{`）
            var i = close + 1
            while (i < code.length && code[i].isWhitespace()) i++
            if (i < code.length && code[i] == '{') {
                val body = LessonsSourceScan.braceBodyFrom(code, i)
                if (body != null) out += CallbackSite(LessonsSourceScan.lineOf(code, body.first), code.substring(body))
            }
        }
        return out
    }

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * 三条判据（都在回调体这一层判，见类 KDoc 的可扫定义）：
     * ① 回调体字面出现索引/VFS/PSI 令牌；
     * ② 回调体字面调用已登记的解析入口；
     * ③ 回调体直接调用的辅助函数**体内**出现 ① 或 ②（一层深度，同名函数先本文件、再全集）。
     *
     * @param files `(显示路径, 涂白后源码)`。
     * @param entrypoints 解析入口登记表（非空校验由 [staleParseEntrypoints] 负责）。
     */
    internal fun callbackParseViolations(
        files: List<Pair<String, String>>,
        entrypoints: List<String> = PARSE_ENTRYPOINTS,
    ): List<String> {
        val out = ArrayList<String>()
        val callees = callbackCalleesOf(files)
        for ((path, code) in files) {
            for (site in previewCallbacks(code)) {
                for (token in EDT_BANNED_TOKENS) {
                    val hit = Regex("""\b${Regex.escape(token)}""").find(site.body)
                    if (hit != null) {
                        out += "$path:${lineInSite(site, hit.range.first)} 预览回调（EDT）里出现 `$token`——" +
                            "索引/VFS/PSI 取用必须挪进 compute 块预解析，回调只消费结果（真机会打 SlowOperations SEVERE）"
                    }
                }
                for (entry in entrypoints) {
                    val hit = Regex("""\b${Regex.escape(entry)}\s*\(""").find(site.body)
                    if (hit != null) {
                        out += "$path:${lineInSite(site, hit.range.first)} 预览回调（EDT）里调用了解析入口 " +
                            "`$entry(`——该入口内部查索引/读盘，与直接写 FileBasedIndex 等价；" +
                            "挪进 compute 块、用 holder 传给回调"
                    }
                }
                // 一层深度：回调直接调用的辅助函数体内若查索引，等价于在回调里查
                for (call in BARE_CALL.findAll(site.body)) {
                    val name = call.groupValues[1]
                    val decls = callees[name] ?: continue
                    val sameFile = decls.filter { it.first == path }
                    val candidates = if (sameFile.isNotEmpty()) sameFile else decls
                    for ((declPath, body) in candidates) {
                        val why = bannedWhy(body, entrypoints) ?: continue
                        out += "$path:${lineInSite(site, call.range.first)} 预览回调（EDT）调用 `$name(`，" +
                            "而它的实现体（$declPath）里有$why——回调 → 辅助函数 → 查索引 的形态同样违反 L110：" +
                            "解析要么进 compute 块预解析，要么把该辅助函数改成只消费预解析结果"
                    }
                }
            }
        }
        return out
    }

    /** 函数名 → `(声明所在文件, 函数体)`；只看 `src/main` 里真实存在的 `fun name(` 声明。 */
    internal fun callbackCalleesOf(files: List<Pair<String, String>>): Map<String, List<Pair<String, String>>> {
        val out = HashMap<String, MutableList<Pair<String, String>>>()
        for ((path, code) in files) {
            for (decl in FUN_DECL.findAll(code)) {
                val body = LessonsSourceScan.braceBodyFrom(code, decl.range.first) ?: continue
                // 表达式体函数（`fun x() = …`）没有函数体大括号：首个 `{` 会抓到下一个声明，
                // 那样算出来的「实现体」是别人的——一律跳过（这类函数体内不会有索引调用）。
                if (code.substring(decl.range.last, body.first).contains('=')) continue
                out.getOrPut(decl.groupValues[1]) { ArrayList() } += path to code.substring(body)
            }
        }
        return out
    }

    /** 体内若有索引令牌或登记入口，返回给人看的说明；没有返回 null。 */
    private fun bannedWhy(body: String, entrypoints: List<String>): String? {
        for (token in EDT_BANNED_TOKENS) {
            if (Regex("""\b${Regex.escape(token)}""").containsMatchIn(body)) return " `$token`"
        }
        for (entry in entrypoints) {
            if (Regex("""\b${Regex.escape(entry)}\s*\(""").containsMatchIn(body)) return " 解析入口 `$entry(`"
        }
        return null
    }

    /** 回调体内部下标 → 全文行号（[CallbackSite.line] 是 lambda 左大括号所在行）。 */
    private fun lineInSite(site: CallbackSite, indexInBody: Int): Int =
        site.line + LessonsSourceScan.lineOf(site.body, indexInBody) - 1

    /** 登记表反腐烂：入口名必须在 `src/main/kotlin` 里仍有声明，否则条目该删/改名同步。 */
    internal fun staleParseEntrypoints(
        files: List<Pair<String, String>>,
        entrypoints: List<String> = PARSE_ENTRYPOINTS,
    ): List<String> {
        val all = files.joinToString("\n") { it.second }
        return entrypoints.filter { name ->
            !Regex("""\bfun\s+${Regex.escape(name)}\s*\(""").containsMatchIn(all)
        }.map { name ->
            "解析入口 `$name` 在 src/main/kotlin 里已找不到 `fun $name(` 声明——改名/删除了就把登记表同步掉，" +
                "否则这条守卫的一半判别力静默失效"
        }
    }

    @Test
    fun `预览回调只许渲染_解析不得出现在回调体里`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        // 扫描面必须真的取到回调体：取不到就等于「没有回调 ⇒ 没有违规」的假绿。
        val callbacks = files.sumOf { (_, code) -> previewCallbacks(code).size }
        assertTrue(
            "回调提取面异常：全部 src/main 只取到 $callbacks 个 previewAsync 回调体（应 ≥ 30）——" +
                "调用形态变了（例如回调改成传函数引用）就必须同步本类的可扫定义，否则整条守卫空转",
            callbacks >= 30,
        )
        val violations = callbackParseViolations(files)
        assertTrue(
            "L110：`previewAsync` 的 onResult 在 EDT 上执行，只能分发与渲染；索引/PSI 解析要在 compute 块预解析。" +
                "违规 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
        val stale = staleParseEntrypoints(files)
        assertTrue("L110 解析入口登记表腐烂：\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    /**
     * 自证：真机那两条形态（索引令牌 / 解析入口调用）必被点名；compute 块预解析 + 回调只消费不误报。
     *
     * 合成样本照 2026-11-26 真机的调用链写（`FileBasedIndex.getContainingFiles` 与
     * `MapperNavigationTargets.statementTagsFor`），不是「随便一个慢调用」。
     */
    @Test
    fun `自证_回调里查索引必被点名而compute预解析不误报`() {
        val indexInCallback = """
            internal object Synthetic {
                fun run(project: Project) {
                    SqlPreviewService.previewAsync(project, {
                        service.preview(element)
                    }) { result ->
                        if (result != null) showResult(project, result)
                        else FileBasedIndex.getContainingFiles("ns", "ns", scope(project))
                    }
                }
            }
        """.trimIndent()
        val indexHits = callbackParseViolations(listOf("synthetic/Index.kt" to LessonsSourceScan.codeOnly(indexInCallback)))
        assertEquals("回调体里的索引取用必须被点名（实际 $indexHits）", 1, indexHits.size)
        assertTrue("命中要带行号与修法：$indexHits", indexHits[0].startsWith("synthetic/Index.kt:7") && indexHits[0].contains("compute"))

        // 2026-11-26 真机的**两级**形态：回调里不写 FileBasedIndex，而是调一个「内部查索引」的辅助函数
        // （真机链路：回调 → tryMapperXmlMethodFallback → MapperNavigationTargets.statementTagsFor
        // → MapperNamespaceIndex.getMapperXmlFiles → FileBasedIndex.getContainingFiles）。
        val entryInCallback = """
            internal object Synthetic {
                fun run(project: Project, element: PsiElement) {
                    SqlPreviewService.previewAsync(project, {
                        service.preview(element)
                    }) { result ->
                        if (result == null) tryMapperXmlMethodFallback(project, element, null)
                    }
                }

                private fun tryMapperXmlMethodFallback(project: Project, element: PsiElement, loc: Any?): Boolean {
                    val tags = MapperNavigationTargets.statementTagsFor(element)
                    return tags.isNotEmpty()
                }
            }
        """.trimIndent()
        val entryHits = callbackParseViolations(listOf("synthetic/Entry.kt" to LessonsSourceScan.codeOnly(entryInCallback)))
        assertEquals("回调体里调解析入口必须被点名（实际 $entryHits）", 1, entryHits.size)
        assertTrue("命中要指出入口名：$entryHits", entryHits[0].contains("statementTagsFor"))

        // 合规：compute 块预解析 + 回调只消费 holder；辅助函数体内查索引不在面内
        val conforming = """
            internal object Synthetic {
                fun run(project: Project, element: PsiElement) {
                    val tags = AtomicReference<List<XmlTag>?>(null)
                    SqlPreviewService.previewAsync(project, {
                        tags.set(MapperNavigationTargets.statementTagsFor(element))
                        service.preview(element)
                    }) { result ->
                        if (result == null) tryMapperXmlMethodFallback(project, tags.get())
                    }
                }

                private fun tryMapperXmlMethodFallback(project: Project, tags: List<XmlTag>?): Boolean =
                    tags?.isNotEmpty() == true
            }
        """.trimIndent()
        assertTrue(
            "解析放进 compute 块、回调消费预解析结果不得误报：" +
                "${callbackParseViolations(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(conforming)))}",
            callbackParseViolations(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(conforming))).isEmpty(),
        )

        // 命名实参形态也必须被同一判据覆盖（否则换个写法就绕过守卫）
        val namedArg = """
            internal object Synthetic {
                fun run(project: Project) {
                    SqlPreviewService.previewAsync(
                        project,
                        { service.preview(element) },
                        onResult = { result -> PsiManager.getInstance(project).findFile(vf) },
                    )
                }
            }
        """.trimIndent()
        val namedHits = callbackParseViolations(listOf("synthetic/Named.kt" to LessonsSourceScan.codeOnly(namedArg)))
        assertEquals("命名实参 onResult 的回调体同样要被判（实际 $namedHits）", 1, namedHits.size)
        assertTrue("命中要指出令牌：$namedHits", namedHits[0].contains("PsiManager"))

        // KDoc 里解释这条规则不算违规（L110 的注释里就写着 FileBasedIndex）
        val documented = """
            internal object Synthetic {
                /** 回调里**不许**查 `FileBasedIndex`；解析要在 compute 块。 */
                fun run(project: Project) {
                    SqlPreviewService.previewAsync(project, { service.preview(element) }) { result ->
                        showResult(project, result)
                    }
                }
            }
        """.trimIndent()
        assertTrue(
            "KDoc 里提 FileBasedIndex 不得判违规：${callbackParseViolations(listOf("synthetic/Doc.kt" to LessonsSourceScan.codeOnly(documented)))}",
            callbackParseViolations(listOf("synthetic/Doc.kt" to LessonsSourceScan.codeOnly(documented))).isEmpty(),
        )
    }

    /** 自证：入口登记表的反腐烂方向——登记名不存在时必须点名。 */
    @Test
    fun `自证_解析入口登记表腐烂必被点名`() {
        val files = listOf(
            "synthetic/Helper.kt" to LessonsSourceScan.codeOnly(
                """
                internal object Synthetic {
                    private fun statementTagsFor(element: PsiElement): List<XmlTag> = emptyList()
                }
                """.trimIndent(),
            ),
        )
        assertTrue(
            "登记了真实存在的入口不得报腐烂：${staleParseEntrypoints(files, listOf("statementTagsFor"))}",
            staleParseEntrypoints(files, listOf("statementTagsFor")).isEmpty(),
        )
        assertTrue(
            "登记了已不存在的入口必须点名：${staleParseEntrypoints(files, listOf("goneParseEntry"))}",
            staleParseEntrypoints(files, listOf("goneParseEntry")).any { it.contains("goneParseEntry") },
        )
    }

    private companion object {
        /** `previewAsync(` 调用点（`range.last` 是左括号下标）。 */
        val PREVIEW_ASYNC = Regex("""\bpreviewAsync\s*\(""")

        /** 命名实参形态：`onResult = {`（`range.last` 是 `=` 的下标）。 */
        val NAMED_ON_RESULT = Regex("""\bonResult\s*=""")

        /** 裸调用：`name(`（`(?<![\w.])` 排除 `obj.method(` 与标识符中段，捕获组是函数名）。 */
        val BARE_CALL = Regex("""(?<![\w.])([A-Za-z_]\w*)\s*\(""")

        /** 函数声明：`fun name(`（捕获组是函数名）。 */
        val FUN_DECL = Regex("""\bfun\s+([A-Za-z_]\w*)\s*\(""")

        /**
         * EDT 回调体里被禁的索引/VFS/PSI 取用令牌。
         *
         * 只收「在 EDT 上一出现就必然是慢操作/索引查询」的门面类，不收宽泛的 `Psi` 前缀
         * （`PreviewResult` / `PsiElement` 这类**引用**在回调里合法：渲染需要它们做定位）。
         */
        val EDT_BANNED_TOKENS = listOf(
            "FileBasedIndex",
            "ProjectFileIndex",
            "MapperNamespaceIndex",
            "FilenameIndex",
            "PsiManager",
            "PsiDocumentManager",
            "PsiShortNamesCache",
            "JavaPsiFacade",
        )

        /**
         * 解析入口登记表：函数内部查索引/读盘，回调里调用它们与直接写索引令牌等价。
         *
         * 每加一条都要能在 `src/main/kotlin` 找到 `fun <名字>(` 声明（[staleParseEntrypoints] 校验）。
         */
        val PARSE_ENTRYPOINTS = listOf(
            "statementTagsFor", // MapperNavigationTargets：Mapper XML 语句锚点（FileBasedIndex）
            "previewRepositoryDeclaration", // Repository 声明行兜底（FilenameIndex + readText，会记历史）
        )
    }
}
