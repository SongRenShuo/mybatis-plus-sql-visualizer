package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 守卫自证覆盖率元守卫（T-GuardSelfTestCoverage T-GSC-01，O-50 / 第十轮报告 §7.2 Z-30）。
 *
 * ## 要解决的问题
 *
 * 我方守卫**已有**自证能力（合成源码样本喂进判定函数、`BannedApiSourceScanTest.kt:610` 的设计意图原文），
 * 缺的是**约束力**：新加一条守卫规则而不写自证语料，没有任何测试会红——仓内已三次实证的失败形态
 * （守卫绿灯下失效、空扫描面空绿）正是从这条缝里长出来的。本元守卫把「判定函数必须配自证语料」
 * 从人工仪式变成结构性断言。
 *
 * ## 判据
 *
 * 1. **覆盖率**：`GUARD_CLASSES` 登记的每个判定函数，必须在本类源码的**自证语料**函数体内被引用
 *    （词边界匹配，且**先剥注释**）；否则红并点名，或在登记项登记豁免——豁免必须带机器可校验的
 *    `via` 指称物（见判据 6），**散文理由单独不再生效**。
 * 2. **登记表不得腐烂**：登记的函数名必须真实存在于该类源码（函数改名/删除后登记表会静默空转）。
 * 3. **豁免不得腐烂**：`exempt` 说明非空、`via` 指称物齐备，且该函数**仍未**获得自证引用（一旦补上
 *    自证语料即红，提示删除豁免条目——同 `EnumReachabilityGuardTest` 的 `WHITELIST` 反腐烂口径）。
 *    这条同时是「缺口不得固化成受保护的豁免」的执行机制：把缺口补上自证语料，豁免条目自己就会红。
 * 4. **扫描面不得整体脱离**：① 磁盘上文件名含 `Guard` 或以 `SourceScanTest` 结尾的测试类必须登记；
 *    ② 任何测试文件里出现类级（4 空格缩进）判定形状函数（`*Offenders` / `*Sites` / `*Violations` /
 *    `*Hits` / `*Functions`）而其文件未登记 → 红；③ 已登记类里出现未逐条登记的判定形状函数 → 红。
 * 5. **元守卫自身灵敏度自证**：合成源码喂进同一判定实现（见末个用例）。
 *
 * ## 独立复核㉗ 的两条补强（2026-09-22）
 *
 * 复核㉗ 指出两条结构性问题，本轮按「机器可校验」口径补上：
 *
 * 6. **豁免必须机器可校验**：`exempt` 不再是豁免依据、只是给人看的说明——每条豁免必须写 `via`
 *    （本函数被哪些**同类函数**引用），逐条校验：① 被点名的函数真实存在；② 其函数体（**剥注释后**）
 *    真的引用本函数——即**转发调用边**。复核点名的「5 条豁免的理由是散文（转发调用边无机器校验，
 *    重构后豁免仍静默有效）」正是缺这一条；③ 站点/违规内核类（SITES/VIOLATIONS）豁免的 `via` **链**
 *    必须走得到**已登记未豁免**的函数（该函数自身已被自证语料直接引用），防「豁免背书豁免」的空心链。
 *    HELPER（断言助手/夹具）只校验调用点存在——它本来就不主张自证覆盖。
 * 7. **登记粒度跨类一致**：已登记守卫类里的**类级 Boolean 返回**函数（形态判定/谓词）必须逐条登记。
 *    此前 `PluginXmlStructureGuardTest` 以空 `decisionFns` 登记，而它同样有判定函数
 *    （`actionBlockHasKeyboardShortcut` / `actionBlockExists`）与同性质助手（`tagsOf` 站点提取器、
 *    `assertHolds` 断言助手）——`BannedApiSourceScanTest` 里同性质的 `invokeLaterSites`/`assertNoHits`
 *    是逐条登记的，两个类口径不一致。
 *
 * 复核㉗ 的另一半「3 处真实覆盖缺口固化成受机器保护的豁免」（`edtReadContractOffenders` /
 * `checkRequiredEnv` / `checkHealthcheck`）**不以豁免收口，而是补合成样本把缺口关掉**（三条用例：
 * `TEDTRC自证_…` / `漂移自证_缺必填环境变量被抓` / `漂移自证_缺healthcheck被抓`），豁免条目随之删除——
 * 按判据 3，缺口一旦补上自证语料，豁免条目会自己变红要求删除。
 *
 * ## 自证语料的识别判据
 *
 * 函数是**测试函数**（紧邻上方有 `@Test`，或函数名以 `test` 开头），且满足其一：
 *  - 函数名含 `自证` / `自检` / `selftest`（大小写不敏感）；或
 *  - 声明行上方**紧邻的注解/注释块**含上述关键词（允许中间夹空行与 `//` 分隔线，遇首个代码行即停）。
 *
 * ## 漏报面（已知，勿当「已覆盖」）
 *
 * 1. **命名兜底面认不全判定函数**：本仓既有判定函数命名发散——`DialogWrapperInitOrderGuardTest:178`
 *    与 `EnumReachabilityGuardTest:206` 都叫 `scan`、`DmlAliasGuardTest:42` 叫 `dmlTargetsHaveNoAlias`、
 *    `DockerComposeLabConsistencyTest:147/:159` 是 `internal fun checkXxx`。故**登记表是主识别面**，
 *    命名形状只在第 4 条里当「新函数兜底提示」用。
 * 2. **文件名闭包只认 `Guard` / `SourceScanTest`**：非此命名且不含判定形状函数的守卫类不会被发现
 *    （实测两例已手工登记：`convention/BundlePlaceholderArityTest.kt`、`sql/verify/DockerComposeLabConsistencyTest.kt`）。
 * 3. **只认类级成员（4 空格缩进）**：嵌套类/局部函数里的同名后缀方法不在扫描面
 *    （实测 `ui/SqlPreviewPanelPrewarmWriteSafeTest.kt:86` 的 `writeUnsafeHits` 在嵌套 `RecordingProcessor` 内）。
 * 4. **无判定内核的守卫无约束力**：本仓守卫类里只有 5 个暴露可注入合成样本的判定内核，其余
 *    断言直接内联在 `@Test` 里（登记项 `decisionFns` 为空并写明依据）——这类守卫的规则漂移仍只能靠人工。
 * 5. **自证语料只在同文件内匹配**：跨文件引用的自证不被识别。
 * 6. **函数体界定按大括号收尾**：表达式体函数（`fun x() = …`）会延伸到下一个同类缩进 `}`，只可能放宽
 *    不会收紧；本仓自证语料全为块体。
 * 7. **`via` 只钉「调用边存在 + 链不自背书」**：不主张转发链一路传递到自证语料的**整条**路径——那会
 *    要求把全部夹具/助手也登记成 `via` 链节点（本仓 20 余个守卫类的夹具近百个），登记表会退化成一
 *    份源码目录。传递性由「`via` 至少一项是已登记未豁免项」+「未豁免项必须被自证语料直接引用」两级
 *    合起来保证：链的上游要么被语料直接打到，要么本身还要再举证。
 * 8. **Boolean 粒度规则只认同行的返回类型**：多行参数表（返回类型落到下一行）的类级函数不被本规则
 *    兜住——这是兜底面，登记表仍是主识别面。
 *
 * ## 过报面（已知，已按 kind 分列登记，勿误判为缺陷）
 *
 * 1. **站点提取器与断言助手会命中命名形状**：`invokeLaterSites`（返回 `Site` 集合，不是违规点）、
 *    `assertNoHits`（断言助手）都被 `*Sites` / `*Hits` 兜底形状抓进来——已用 `FnKind.SITES` /
 *    `FnKind.HELPER` 与 `FnKind.VIOLATIONS` 分列登记，语义不混。
 * 2. **判定函数自身 KDoc 里的「自证」字样不算语料**：`BannedApiSourceScanTest.kt:610` 的 KDoc 明写
 *    「让规则本身可自证」，若按「附近有自证字样」宽泛匹配，会把判定函数自己当语料 → 故自证识别
 *    只认**测试函数**（有 `@Test` 或 `test` 前缀），非测试函数一律不看。
 * 3. **任何测试文件里的 `*Offenders` 类函数都会要求登记**：这是刻意的三振出局式提示，不是精度缺陷；
 *    确非判定内核时登记为 `HELPER` 并写依据即可。
 *
 * 本守卫是**测试基建**，不改产品代码、不改既有守卫逻辑；零平台依赖（源码无平台包引用，
 * 故进 `testFast` 快桶——该桶按「源码文本是否出现平台包名」划桶，故本 KDoc 也不得写出那个包名）。
 */
class GuardSelfTestCoverageMetaGuardTest {

    // ------------------------------------------------------------------
    // 仓库定位与源码读取（与同包既有守卫同形态）
    // ------------------------------------------------------------------

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    private fun testRoot(): File = repoRoot().resolve("src/test/kotlin")

    /** 登记表路径是 `cn/song/mybatisplus/visualizer/` 之后的包相对路径（如 `convention/XxxTest.kt`）。 */
    private fun sourceOf(entryPath: String): String = File(testRoot(), TEST_PKG + entryPath).readText()

    /** 全量测试源码（包相对路径 → 文本）；登记表与命名兜底面共用。 */
    private fun allTestSources(): List<Pair<String, String>> =
        testRoot().walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { file ->
                val full = file.relativeTo(testRoot()).path.replace('\\', '/')
                val rel = if (full.startsWith(TEST_PKG)) full.removePrefix(TEST_PKG) else full
                rel to file.readText()
            }
            .toList()

    // ------------------------------------------------------------------
    // 判定实现（可注入源码：主用例与灵敏度自证共用同一实现）
    // ------------------------------------------------------------------

    /** 类级成员函数声明（4 空格缩进；`internal`/`override` 等修饰符与反引号函数名都收）。 */
    private fun fnDecls(source: String): List<FnDecl> {
        val lines = source.split('\n')
        val out = mutableListOf<FnDecl>()
        lines.forEachIndexed { idx, line ->
            val m = FUN_DECL.find(line) ?: return@forEachIndexed
            val name = m.groupValues[1].trim('`')
            out += FnDecl(name, idx + 1, isSelfTest(lines, idx, name), bodyOf(lines, idx), returnTypeOf(line))
        }
        return out
    }

    /** 自证语料：函数名 + 函数体文本（[fnDecls] 里 `selfTest = true` 的那些）。 */
    private fun selfTestFns(source: String): List<Pair<String, String>> =
        fnDecls(source).filter { it.selfTest }.map { it.name to it.body }

    /** 命名兜底面命中的类级函数：名 + 行号。 */
    private fun decisionShapedDecls(source: String): List<Pair<String, Int>> =
        fnDecls(source).filter { DECISION_SHAPE.containsMatchIn(it.name) }.map { it.name to it.line }

    /** 纯判定：源码里「无自证语料引用且未登记豁免」的判定函数名。 */
    private fun uncoveredNames(source: String, declared: List<DecisionFn>): List<String> {
        val selfTests = selfTestFns(source)
        return declared
            .filter { it.exempt == null }
            .filter { fn -> selfTests.none { (_, body) -> references(body, fn.name) } }
            .map { it.name }
    }

    /** 自证语料里对该函数名的引用（词边界，避免 `foo` 命中 `fooBar`）。 */
    private fun references(body: String, name: String): Boolean =
        Regex("\\b" + Regex.escape(name) + "\\b").containsMatchIn(body)

    /**
     * 是否自证语料：先必须是**测试函数**（紧邻上方有 `@Test`，或函数名以 `test` 开头），再看关键词。
     *
     * 只认测试函数是刻意的——判定函数自身 KDoc 常写「可自证」（`BannedApiSourceScanTest.kt:610`），
     * 不设这道门会把判定函数自己当语料，覆盖率检查整体空转。
     */
    private fun isSelfTest(lines: List<String>, declIdx: Int, name: String): Boolean {
        val above = annotationRun(lines, declIdx)
        val isTest = name.startsWith("test") || above.any { it.startsWith("@Test") }
        if (!isTest) return false
        if (SELF_TEST_MARK.containsMatchIn(name)) return true
        return above.any { SELF_TEST_MARK.containsMatchIn(it) }
    }

    /** 声明行上方紧邻的注解/注释块（遇首个代码行即停；空行与 `//` 分隔线允许夹在中间）。 */
    private fun annotationRun(lines: List<String>, declIdx: Int): List<String> {
        val out = mutableListOf<String>()
        var i = declIdx - 1
        while (i >= 0) {
            val s = lines[i].trim()
            if (s.startsWith("@") || s.startsWith("//") || s.startsWith("*") || s.startsWith("/*") || s.isEmpty()) {
                out += s
                i--
                continue
            }
            break
        }
        return out
    }

    /** 函数体：声明行到首个「缩进不深于声明行且以 `}` 开头」的行（含）；找不到则到文件尾。**注释已剥离**。 */
    private fun bodyOf(lines: List<String>, declIdx: Int): String {
        val declIndent = indentOf(lines[declIdx])
        var i = declIdx + 1
        while (i < lines.size) {
            val line = lines[i]
            if (line.trimStart().startsWith("}") && indentOf(line) <= declIndent) {
                return stripComments(lines.subList(declIdx, i + 1).joinToString("\n"))
            }
            i++
        }
        return stripComments(lines.subList(declIdx, lines.size).joinToString("\n"))
    }

    /**
     * 声明行上的返回类型（取参数表**闭合括号之后**的 `: Type`；多行参数表返回 null，见类头漏报面第 8 条）。
     *
     * 用于判据 7 的「类级 Boolean 判定函数」兜底面——Kotlin 的形态谓词（`isXxx`/`xxxAt`/`xxxExists`）
     * 不命中任何命名形状，只能从返回类型上认。
     */
    private fun returnTypeOf(declLine: String): String? =
        RETURN_TYPE.find(declLine)?.groupValues?.get(1)?.trim()

    /**
     * 剥离行注释与块注释：**一切「引用」判据都跑在剥离后的文本上**。
     *
     * 复核㉗ 的教训——豁免/覆盖若在**原文**上匹配函数名，函数体里一句 KDoc/`//` 交叉引用（`[fooOffenders]`）
     * 就能把「缺自证」洗成「有自证」、把「转发边不存在」洗成「存在」。机器校验的指称物必须是**代码里的
     * 调用边**，不是散文里的名字。本仓现存登记项在剥离前后读数一致（2026-09-22 实测全表对照），
     * 故本改动不改变既有判定结果，只堵住新形态。
     */
    private fun stripComments(text: String): String =
        text.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("//[^\n]*"), "")

    private fun indentOf(line: String): Int = line.length - line.trimStart().length

    /** 文件名闭包：含 `Guard` 或以 `SourceScanTest` 结尾（指南守卫族全清单的机器可读口径）。 */
    // ===== 跨文件解析面（T-M53-II 登记模型扩展）=====
    // via 调用边**先本文件、再注册面全集**解析（判定内核与其调用用例允许分处两文件）；同名函数以本文件为准，
    // 避免各守卫共有的 scan/stripComments 张冠李戴；边仍须真实存在（改名/删除照旧报红）。
    // **语料刻意不跨文件解析**：实测同名函数会把 A 文件的用法算到 B 文件头上（误报），故「自证语料与判定内核
    // 同文件」是硬约束——这正是 BannedApiSourceScanTest 必须按规则族拆分的依据。
    private val allRegisteredDecls: List<FnDecl> by lazy {
        GUARD_CLASSES.flatMap { fnDecls(sourceOf(it.path)) }
    }

    private val allRegisteredByName: Map<String, FnDecl> by lazy {
        allRegisteredDecls.associateBy { it.name }
    }

    private fun isGuardFile(fileName: String): Boolean {
        val base = fileName.removeSuffix(".kt")
        return "Guard" in base || base.endsWith("SourceScanTest")
    }

    // ------------------------------------------------------------------
    // 覆盖率检查
    // ------------------------------------------------------------------

    @Test
    fun `每个守卫判定函数必须有自证语料或登记豁免`() {
        val missing = mutableListOf<String>()
        GUARD_CLASSES.forEach { entry ->
            val source = sourceOf(entry.path)
            uncoveredNames(source, entry.decisionFns).forEach { name ->
                val kind = entry.decisionFns.first { it.name == name }.kind
                missing += "${entry.path} :: $name（$kind）"
            }
        }
        assertTrue(
            "守卫判定函数缺自证语料（合成样本喂不进去 = 「规则看不见某形态」的空绿只能靠人工改线上代码才发现）：\n" +
                missing.joinToString("\n") { "  - $it" } +
                "\n修法二选一：① 补一个自证用例（测试函数名含 `自证`/`自检`/`selftest`，或紧邻注释标注）；" +
                "② 在 GUARD_CLASSES 对应项登记 exempt 理由（理由不得为空）。" +
                "约定原文见 docs/架构设计/03-开发与测试指南.md 守卫章节。",
            missing.isEmpty(),
        )
    }

    @Test
    fun `登记表不得腐烂_登记的函数必须真实存在于该类源码`() {
        val stale = GUARD_CLASSES.flatMap { entry ->
            val names = fnDecls(sourceOf(entry.path)).map { it.name }.toSet()
            entry.decisionFns.filter { it.name !in names }.map { "${entry.path} :: ${it.name}" }
        }
        assertTrue(
            "登记表条目在源码里已不存在（函数改名/删除后本元守卫对该项静默空转）：\n" +
                stale.joinToString("\n") { "  - $it" } + "\n修法：同步改名或删除该条目",
            stale.isEmpty(),
        )
    }

    @Test
    fun `豁免条目不得腐烂_理由非空且仍无自证语料`() {
        val problems = mutableListOf<String>()
        GUARD_CLASSES.forEach { entry ->
            if (entry.note.isBlank()) problems += "${entry.path} 登记说明为空（须写清该类为何无判定内核或为何登记）"
            val selfTests = selfTestFns(sourceOf(entry.path))
            entry.decisionFns.filter { it.exempt != null }.forEach { fn ->
                if (fn.exempt!!.isBlank()) problems += "${entry.path} :: ${fn.name} 豁免理由为空"
                val refs = selfTests.filter { (_, body) -> references(body, fn.name) }.map { it.first }
                if (refs.isNotEmpty()) {
                    problems += "${entry.path} :: ${fn.name} 已获自证语料（${refs.joinToString()}）——请删除该豁免条目"
                }
            }
        }
        assertTrue(
            "豁免表/登记表腐烂（豁免条目必须随语料补齐而删除，同 EnumReachabilityGuardTest 的 WHITELIST 口径）：\n" +
                problems.joinToString("\n") { "  - $it" },
            problems.isEmpty(),
        )
    }

    /**
     * 独立复核㉗ 的补强：**豁免必须带机器可校验的指称物**（判据 6）。
     *
     * `exempt` 只是给人看的说明，不是豁免依据——真正的依据是 `via`（本函数被哪些同类函数引用）。
     * 三条校验各自对应一种「重构后豁免仍静默有效」的形态：函数改名（via 指向不存在）、转发边被删
     * （函数体里不再引用本函数）、链自我背书（via 全指向豁免项 → 自证语料其实到不了本函数）。
     */
    @Test
    fun `豁免必须机器可校验_转发调用边与调用点真实存在`() {
        val problems = mutableListOf<String>()
        GUARD_CLASSES.forEach { entry ->
            val ownByName = fnDecls(sourceOf(entry.path)).associateBy { it.name }
            // T-M53-II：先本文件、再注册面全集（口径见 allRegisteredByName）。
            val byName = allRegisteredByName
            entry.decisionFns.filter { it.exempt != null }.forEach { fn ->
                if (fn.via.isEmpty()) {
                    problems += "${entry.path} :: ${fn.name} 豁免只有散文理由（无 via 调用边）——" +
                        "重构后该豁免仍会静默有效，机器看不见"
                    return@forEach
                }
                fn.via.forEach { caller ->
                    val target = ownByName[caller] ?: allRegisteredByName[caller]
                    if (target == null) {
                        problems += "${entry.path} :: ${fn.name} 的 via 指向本类不存在的函数 '$caller'（改名/删除后豁免静默空转）"
                    } else if (!references(target.body, fn.name)) {
                        problems += "${entry.path} :: ${fn.name} 的 via '$caller' 函数体里并不引用它——" +
                            "转发调用边不存在（机器校验的正是这条边）"
                    }
                }
                if (fn.kind != FnKind.HELPER && !reachesDirectCoverage(entry, fn, HashSet())) {
                    problems += "${entry.path} :: ${fn.name}（${fn.kind}）的 via 链走不到「已登记未豁免」的函数，" +
                        "无一项自身被自证语料直接引用——豁免链自我背书，自证语料并未经转发到达本函数"
                }
            }
        }
        assertTrue(
            "豁免缺少机器可校验的指称物（`exempt` 只是说明，豁免依据必须是 via 调用边）：\n" +
                problems.joinToString("\n") { "  - $it" } +
                "\n修法：① 该函数确被某个已自证的内核转发调用 → 在 via 写明内核函数名（HELPER 类可写调用它的用例名）；" +
                "② 确实没有指称物 → 补一个合成样本自证用例，把缺口关掉（缺口不得固化成受保护的豁免）。",
            problems.isEmpty(),
        )
    }

    /**
     * 豁免链是否接到「已登记**未**豁免」的登记项——那类函数自身被自证语料直接引用（判据 1 已保证）。
     *
     * 递归而非只看一层：共享内核常有两级转发（`invokeLaterSites` ← `invokeLaterWriteOffenders` ←
     * `anyModalityWriteOffenders`/`defaultModalityWriteOffenders`），只看一层会把合法的两级链误判成
     * 「自我背书」。环由 [visited] 兜住（via 互为引用时不死循环）；via 指向非登记项（用例名/夹具）时
     * 不构成终点——终点必须是登记表里的判定面函数，否则「链接到自证语料」这句话就没有机器含义。
     */
    private fun reachesDirectCoverage(
        entry: GuardEntry,
        fn: DecisionFn,
        visited: MutableSet<String>,
    ): Boolean = fn.via.any { caller ->
        val target = entry.decisionFns.firstOrNull { it.name == caller } ?: return@any false
        if (target.exempt == null) return@any true
        visited.add(caller) && reachesDirectCoverage(entry, target, visited)
    }

    /**
     * 独立复核㉗ 的补强：**登记粒度跨类一致**（判据 7）。
     *
     * 类级 Boolean 返回函数是「形态判定/谓词」，与 `*Offenders` 同属判定面，只是不命中命名形状
     * （`actionBlockHasKeyboardShortcut`/`isProduction`/`writesAt` 一个都不沾）。已登记类里出现未登记的
     * 这类函数 → 红：这正是复核点名的「`PluginXmlStructureGuardTest` 以空 decisionFns 登记、同性质助手
     * 完全不登记」的复发形态。
     */
    @Test
    fun `已登记守卫类里的Boolean判定函数必须逐条登记`() {
        val undeclared = GUARD_CLASSES.flatMap { entry ->
            val declared = entry.decisionFns.map { it.name }.toSet()
            fnDecls(sourceOf(entry.path))
                .filter { it.returnType?.startsWith("Boolean") == true && it.name !in declared }
                .map { "${entry.path}:${it.line} ${it.name}(): ${it.returnType}" }
        }
        assertTrue(
            "已登记守卫类里存在未逐条登记的 Boolean 判定函数（形态谓词脱离覆盖率约束——" +
                "BannedApiSourceScanTest 逐条登记站点提取器，其余类不得以空 decisionFns 整体豁免）：\n" +
                undeclared.joinToString("\n") { "  - $it" } +
                "\n修法：登记进该类 decisionFns（确是判定面给 VIOLATIONS/SITES 并配自证语料；" +
                "只是夹具/助手给 HELPER 并写明 via 调用点）",
            undeclared.isEmpty(),
        )
    }

    @Test
    fun `磁盘守卫类必须全部登记_防新守卫类整体脱离扫描面`() {
        val registered = GUARD_CLASSES.map { it.path }.toSet()
        val unregistered = allTestSources()
            .filter { (path, _) -> isGuardFile(path.substringAfterLast('/')) && path !in registered }
            .map { it.first }
            .sorted()
        assertTrue(
            "磁盘上存在未登记的守卫类（整体脱离自证覆盖率扫描面）：$unregistered。" +
                "修法：在 GUARD_CLASSES 登记（无「返回违规点/站点集合」的判定内核时 decisionFns 留空并写明依据）",
            unregistered.isEmpty(),
        )
    }

    @Test
    fun `命名兜底面命中的判定形状函数必须全部登记`() {
        val registered = GUARD_CLASSES.map { it.path }.toSet()
        val unregisteredFiles = allTestSources()
            .filter { (path, source) -> path !in registered && decisionShapedDecls(source).isNotEmpty() }
            .map { (path, source) ->
                "$path -> " + decisionShapedDecls(source).joinToString { "${it.first}:${it.second}" }
            }
        assertTrue(
            "存在未登记却声明了判定形状函数（*Offenders/*Sites/*Violations/*Hits/*Functions）的测试文件：\n" +
                unregisteredFiles.joinToString("\n") { "  - $it" } +
                "\n修法：确是守卫判定内核则登记进 GUARD_CLASSES 并配自证语料；否则登记为 HELPER 类豁免并写明依据",
            unregisteredFiles.isEmpty(),
        )

        val undeclared = GUARD_CLASSES.flatMap { entry ->
            val declared = entry.decisionFns.map { it.name }.toSet()
            decisionShapedDecls(sourceOf(entry.path))
                .filter { (name, _) -> name !in declared }
                .map { (name, line) -> "${entry.path}:$line $name" }
        }
        assertTrue(
            "已登记守卫类里出现未逐条登记的判定形状函数（新判定函数脱离覆盖率约束）：\n" +
                undeclared.joinToString("\n") { "  - $it" },
            undeclared.isEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // 元守卫自身灵敏度自证（合成源码喂进同一判定实现）
    // ------------------------------------------------------------------

    /**
     * 元守卫自身的红绿语料：三种形态喂给 [uncoveredNames] / [decisionShapedDecls] / [selfTestFns]，
     * 断言各自落位——否则本元守卫自己也可能是「扫描面失效仍全绿」的那一个。
     */
    @Test
    fun `元守卫灵敏度自证_未自证的判定函数必红_自证与KDoc边界各归其位`() {
        // ① 未自证：判定函数存在，唯一的 @Test 不是自证语料 → 必须被点名
        val uncovered = """
            class SyntheticUncoveredTest {
                private fun syntheticOffenders(code: String): List<String> = emptyList()

                @Test
                fun `主用例_全仓零违规`() {
                    assertTrue(syntheticOffenders("x").isEmpty())
                }
            }
        """.trimIndent()
        assertTrue(
            "判定形状函数必须被识别：${decisionShapedDecls(uncovered)}",
            decisionShapedDecls(uncovered).any { it.first == "syntheticOffenders" },
        )
        assertTrue(
            "非自证的 @Test 不得算语料（否则覆盖率检查整体空转）：${selfTestFns(uncovered).map { it.first }}",
            selfTestFns(uncovered).isEmpty(),
        )
        assertTrue(
            "缺自证的判定函数必须被点名：${uncoveredNames(uncovered, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS)))}",
            uncoveredNames(uncovered, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS))) ==
                listOf("syntheticOffenders"),
        )

        // ② 已自证：自证用例函数体内引用判定函数 → 放行
        val covered = """
            class SyntheticCoveredTest {
                private fun syntheticOffenders(code: String): List<String> = emptyList()

                /** 合成样本自证：注入违规形态必报。 */
                @Test
                fun `合成样本自证_注入必报`() {
                    assertTrue(syntheticOffenders("bad").isNotEmpty())
                }
            }
        """.trimIndent()
        assertTrue(
            "自证用例（名字含关键词）必须被识别：${selfTestFns(covered).map { it.first }}",
            selfTestFns(covered).any { it.first.contains("自证") },
        )
        assertTrue(
            "被自证用例引用的判定函数不得报缺自证：${uncoveredNames(covered, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS)))}",
            uncoveredNames(covered, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS))).isEmpty(),
        )

        // ③ KDoc 边界：判定函数自身 KDoc 含「自证」字样 + 主用例引用它 → 仍必须报缺自证
        //    （BannedApiSourceScanTest.kt:610 的真实形态：设计说明写「让规则本身可自证」）
        val kdocOnly = """
            class SyntheticKdocOnlyTest {
                /**
                 * 单独成函数（而非内联进 @Test）是为了让规则本身可自证：合成源码样本能直接喂进来。
                 */
                private fun syntheticOffenders(code: String): List<String> = emptyList()

                @Test
                fun `主用例_全仓零违规`() {
                    assertTrue(syntheticOffenders("x").isEmpty())
                }
            }
        """.trimIndent()
        assertTrue(
            "判定函数自身 KDoc 里的「自证」字样不得被当语料（否则 :610 形态会洗绿整个检查）：" +
                "${selfTestFns(kdocOnly).map { it.first }}",
            selfTestFns(kdocOnly).isEmpty(),
        )
        assertTrue(
            "KDoc 含「自证」的判定函数仍必须报缺自证：${uncoveredNames(kdocOnly, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS)))}",
            uncoveredNames(kdocOnly, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS))) ==
                listOf("syntheticOffenders"),
        )

        // ④ 注释标注形态（DmlAliasGuardTest.kt:121 的真实形态：`//` 注释与 @Test 之间夹 `// ----` 与空行）
        val commentMarked = """
            class SyntheticCommentMarkedTest {
                private fun syntheticOffenders(code: String): List<String> = emptyList()

                // ---- 守卫有效性自证：注入违规形态必红（防止守卫自身空转）----
                // ----
                @Test
                fun injectedFormsAreDetected() {
                    assertTrue(syntheticOffenders("bad").isNotEmpty())
                }
            }
        """.trimIndent()
        assertTrue(
            "紧邻 `//` 注释标注的自证用例必须被识别（允许夹 `//` 分隔线与空行）：${selfTestFns(commentMarked).map { it.first }}",
            selfTestFns(commentMarked).any { it.first == "injectedFormsAreDetected" },
        )
        assertTrue(
            "注释标注的自证用例应覆盖其引用的判定函数：${uncoveredNames(commentMarked, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS)))}",
            uncoveredNames(commentMarked, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS))).isEmpty(),
        )

        // ⑤ 中文函数名（无反引号）形态：`test_扫描器灵敏度与豁免自证()` 是仓内真实形态
        //    （DialogWrapperInitOrderGuardTest:363 / EnumReachabilityGuardTest:267）。Java 正则的 `\w`
        //    只认 ASCII，函数名匹配写成 `[A-Za-z_]\w*` 会在中文首字符处断掉、整条声明静默漏识别，
        //    把这两个类的 `scan` 误报成「缺自证」——2026-09-22 首次实跑即栽在此。
        val cjkNamed = """
            class SyntheticCjkNamedTest {
                private fun syntheticOffenders(code: String): List<String> = emptyList()

                @Test
                fun test_扫描器灵敏度与豁免自证() {
                    assertTrue(syntheticOffenders("bad").isNotEmpty())
                }
            }
        """.trimIndent()
        assertTrue(
            "中文函数名的自证用例必须被识别（Java 正则 `\\w` 只认 ASCII，写成 `[A-Za-z_]\\w*` 会整条漏）：" +
                "${selfTestFns(cjkNamed).map { it.first }}",
            selfTestFns(cjkNamed).any { it.first.startsWith("test_扫描器") },
        )
        assertTrue(
            "中文函数名自证用例应覆盖其引用的判定函数：${uncoveredNames(cjkNamed, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS)))}",
            uncoveredNames(cjkNamed, listOf(DecisionFn("syntheticOffenders", FnKind.VIOLATIONS))).isEmpty(),
        )
    }

    private data class FnDecl(
        val name: String,
        val line: Int,
        val selfTest: Boolean,
        val body: String,
        /** 声明行上的返回类型（多行参数表为 null，见类头漏报面第 8 条）。 */
        val returnType: String?,
    )

    private enum class FnKind {
        /** 返回违规点集合的判定内核（`List<String>` 形态），本元守卫的主要约束对象。 */
        VIOLATIONS,

        /** 返回站点集合的提取器（`List<XxxSite>` 形态），违规点内核的输入。 */
        SITES,

        /** 命名形状偶然命中的断言助手/夹具，不是判定内核。 */
        HELPER,
    }

    /**
     * 一个判定函数登记项。
     *
     * [exempt] 非空即豁免——但**它只是给人看的说明，不是豁免依据**：机器只认 [via]（见判据 6），
     * 且该函数须保持「无自证语料」（补上自证后本元守卫会红并要求删除豁免）。
     *
     * [via] 是豁免的**机器可校验指称物**：本函数被哪些同类函数引用。校验①该函数存在、②其函数体
     * （剥注释后）真的引用本函数、③ SITES/VIOLATIONS 类至少一项指向已登记未豁免的函数（防自我背书）。
     */
    private data class DecisionFn(
        val name: String,
        val kind: FnKind,
        val exempt: String? = null,
        val via: List<String> = emptyList(),
    )

    /**
     * 一个守卫类登记项。
     *
     * [decisionFns] 为空表示该类没有「返回违规点/站点集合」的判定内核（断言直接内联在 `@Test` 里），
     * 此时 [note] 必须写清依据。注意：类级 **Boolean 返回**函数也算判定面（判据 7），有它就不得留空。
     */
    private data class GuardEntry(val path: String, val decisionFns: List<DecisionFn>, val note: String)

    private companion object {
        const val TEST_PKG = "cn/song/mybatisplus/visualizer/"

        /**
         * 类级成员函数声明（4 空格缩进；反引号函数名与常见修饰符都收）。
         *
         * 标识符用 `[\p{L}_][\p{L}\p{N}_]*` 而非 `[A-Za-z_]\w*`：Java 正则的 `\w` **只认 ASCII**，
         * 而本仓自证用例大量用「无反引号的 `test_扫描器灵敏度与豁免自证()`」这种**中文函数名**形态——
         * 用 `\w` 会在中文首字符处断掉、`\s*\(` 随即失配，整条声明**静默不被识别**，进而把
         * `DialogWrapperInitOrderGuardTest.scan` / `EnumReachabilityGuardTest.scan` 误报成「缺自证」
         * （2026-09-22 首次实跑实证：本元守卫自身先栽在这条上）。
         */
        val FUN_DECL = Regex(
            "^ {4}(?:(?:private|internal|public|protected|override|suspend|inline|operator|open|tailrec)\\s+)*" +
                "fun\\s+(`[^`]+`|[\\p{L}_][\\p{L}\\p{N}_]*)\\s*\\(",
        )

        /**
         * 声明行上的返回类型（参数表闭合括号之后的 `: Type`）。
         *
         * 取**首个**能匹配上的 `): Type`——参数里带 lambda 类型（`(Int) -> Unit`）时首括号后不是冒号，
         * 正则自然跳到参数表真正的闭合括号；多行参数表则整条失配（返回 null，见类头漏报面第 8 条）。
         */
        val RETURN_TYPE = Regex("""\)\s*:\s*([^={]+?)\s*(?:=|\{|$)""")

        /**
         * 判定函数的命名兜底形状（计划约定的 `*Offenders`/`*Sites` 加同性质后缀）。
         *
         * 尾锚用 `\z` 而非 `$`：Kotlin 普通字符串里 `$` 是模板起始符（同 `EnumReachabilityGuardTest`
         * 的 `tailMatches` 教训），写 `"...Functions)$"` 有被词法层吃掉的风险。
         */
        val DECISION_SHAPE = Regex("(Offenders|Sites|Violations|Hits|Functions)\\z")

        /** 自证语料关键词（大小写不敏感）。 */
        val SELF_TEST_MARK = Regex("自证|自检|selftest", RegexOption.IGNORE_CASE)

        /**
         * 守卫类登记表（**主识别面**：命名约定认不全本仓的判定函数，见类头「漏报面」第 1 条）。
         *
         * 基线扫描（2026-09-22，master 树）实测：文件名闭包内的守卫类中，仅 5 个暴露可注入合成
         * 样本的判定内核（`BannedApiSourceScanTest` / `DialogWrapperInitOrderGuardTest` /
         * `EnumReachabilityGuardTest` / `DmlAliasGuardTest` / `PluginXmlStructureGuardTest`），另两例手工扩展登记
         * （`BundlePlaceholderArityTest` / `DockerComposeLabConsistencyTest`）。
         *
         * 独立复核㉗ 后：本表**不再接受散文豁免**——`exempt` 只是说明，豁免依据必须是 `via` 调用边
         * （判据 6）；已登记类里的类级 Boolean 判定函数也必须逐条登记（判据 7）。
         */
        val GUARD_CLASSES = listOf(
            GuardEntry(
                "xml/XmlPreviewParseOnceGuardTest.kt",
                emptyList(),
                "T-PreviewParseOnce 守卫（2026-12-11）：IDE 预览链每次预览只做一次整份 XML 解析——" +
                    "①`scanIncludes(fileText)` 的零 include 文本必要条件预筛（返回 null 且 " +
                    "`SecureXml.parseInvocationCount` 增量为 0；同形态带 include 的增量 1，证明没有假阴性）；" +
                    "②`scanIncludes(Document)` / `parse(Document,…)` 让跨命名空间扫描与语句建模共用调用方已建的 " +
                    "DOM（旧字符串签名纯委托）；③四形态 include 夹具（本地 / 跨命名空间 / 循环 / 缺片段）" +
                    "新旧两条扫描路径的 fragments / failures 逐字相等；④IDE 路径每次 `preview` 的整份解析次数 = 1" +
                    "（基线 2）。断言全部内联在 `@Test` 里，类中没有 Boolean 返回的形态谓词、也没有" +
                    "「返回违规点/站点集合」的具名判定内核，故 decisionFns 留空。灵敏度（均实跑、见计划 §10.4）：" +
                    "撤掉预筛 → E1 恰 1 红；预览链恢复两次 `parseDocument` → psi 平台例 1 红" +
                    "（`expected:<1> but was:<2>`）；把 `scanIncludes(document)` 挪到 expand 之后 → " +
                    "跨命名空间 12 例红（片段表静默变空）。",
            ),
            GuardEntry(
                "convention/PsiConditionWhitelistCoverageGuardTest.kt",
                listOf(
                    DecisionFn("uncoveredSettMethods", FnKind.VIOLATIONS),
                    DecisionFn("variantSuffixDrift", FnKind.VIOLATIONS),
                ),
                "D264 守卫（2026-11-28 CI 实证）：伪条件白名单 CONDITION_CHAIN_METHOD_NAMES 必须覆盖 " +
                    "converter 的赋值方法面。修 4 的 isPseudoConditionCall 会剔掉白名单外的方法名，而白名单与 " +
                    "converter 能力面会漂移——本轮两次实证：车道 A 漏 setSql/setIncrBy 等，CI 分片 1 实测 " +
                    "S58 期望 `SET status = 2, updated_at = now()` 只剩 `SET status = 2`；车道 B 漏逻辑删除" +
                    "六方法与 on(...)，产生假警告。判定内核 uncoveredSettMethods 返回「converter 支持但白名单" +
                    "缺失」的方法名集合（对照 LambdaUpdateConverter / UpdateJoinConverter 的 SET 常量）。" +
                    "第二个判定内核 variantSuffixDrift 管另一半漂移：解析侧 QueryWrapperParser 用 " +
                    "endsWith(IfExists/IfNotEmpty) 归一化变体名，收集侧 stripConditionVariantSuffix 必须同源，" +
                    "否则 eqIfExists 这类方法会被当伪条件剔除（集成期实测 WHERE 少两条 AND）。" +
                    "自证=缺 setSql 必被点名 / 齐备时放行 / 白名单整体缺失时不空转 / 仅解析侧有后缀必被点名 / " +
                    "两侧同源时放行 / 收集侧函数缺失时不空转 六态。",
            ),
            GuardEntry(
                "ui/gutter/MapperPreviewProviderOrderGuardTest.kt",
                emptyList(),
                "T-MapperPreviewOrder 守卫（2026-11-26）：同一方法行的两枚图标左右序由 provider 收集顺序决定" +
                    "（LineMarkersPass.queryProviders 慢趟外层遍历 providers），预览 provider 必须在 " +
                    "plugin.xml 与平台 getMarkerProviders(Java) 里都排在跳转之前。判定面是「平台解析出的" +
                    "provider 列表顺序」与「plugin.xml 注册段顺序」两处有序性断言，没有「返回违规点/站点集合」" +
                    "的判定内核，故 decisionFns 留空；自证=两个注册元素对调后两条用例各红一次" +
                    "（反向读数见计划 §九）。",
            ),
            GuardEntry(
                "convention/EdtBoundedWaitGuardTest.kt",
                listOf(DecisionFn("unboundedWaitOffenders", FnKind.VIOLATIONS)),
                "T-UserFreezeTriage 守卫（2026-11-19 用户线程转储）：后台线程等 EDT 一律有界——src/main 除 " +
                    "util/EdtDispatch.kt（派发器本体）与 update/DynamicInstallSupport.kt（一次性安装的同步卸载）" +
                    "外不得出现 invokeAndWait。判定内核 unboundedWaitOffenders 返回命中文件清单；" +
                    "自证语料=自证_裸invokeAndWait必被点名（裸调必报 / 白名单放行 / 空树不报三态），" +
                    "另有「有界派发器必须真被接线」一条防空绿（接线被撤时不得静默恒绿）。",
            ),
            GuardEntry(
                "convention/ShareExportOffEdtGuardTest.kt",
                listOf(DecisionFn("offendersOf", FnKind.VIOLATIONS)),
                "T-PerfSweep30 04a 守卫（T-PerfSweep31 券03 自 dev 移植）：ShareDialog 的 HTML 落盘必须在 " +
                    "Task.Backgroundable.run 内、BrowserUtil.open 必须在 onSuccess 后。判定内核 offendersOf " +
                    "返回违规说明集合（saveHtmlReport 出现多次 / 不在 run 内 / 打开不在 onSuccess 内）。" +
                    "自证语料=testGuardCatchesEdtDirectWrite 用「落盘挪回 EDT 回调」的合成源码直接断言内核报出该形态。",
            ),
            GuardEntry(
                "convention/MapperNavCacheKeyProjectIdentityGuardTest.kt",
                listOf(DecisionFn("violationsIn", FnKind.VIOLATIONS)),
                "T-PerfSweep32 券02 守卫（性能分析第九期 §5.2 P3）：resolvedStatementKeys（Mapper 双向导航" +
                    "共享正缓存）的键必须带 project.locationHash 前缀——判定内核 violationsIn 返回违规说明" +
                    "集合（缺统一 cacheKey 构造 / 函数体无 locationHash / 裸键旧形态 \"\$namespace# 残留 / " +
                    "cacheKey(project, 调用点不足 2 处）。自证=含旧形态合成样本必被抓出 + 干净样本放行两用例。",
            ),
            GuardEntry(
                "convention/TestClassVisibilityGuardTest.kt",
                listOf(DecisionFn("violationsIn", FnKind.VIOLATIONS)),
                "T-PerfSweep32 收口轮元守卫：测试类「有 test 方法却 JUnit3/JUnit4 双扫描器均不可见」的静默" +
                    "零执行形态（IbatisTypeAliasResolverHotPathTest 三方法缺 @Test 且无 TestCase 血统，" +
                    "守卫死了一整轮直到反向验证跑不红才暴露）——判定内核 violationsIn 返回违规说明集合。" +
                    "自证=无注解无血统合成样本必被抓出 + 带 @Test / TestCase 血统样本放行两用例。",
            ),
            GuardEntry(
                "update/HotUpdateSettingsGuardTest.kt",
                emptyList(),
                "T-HotUpdateSettingsGuard 守卫：热更新（动态装载）后设置页「确定」无反应的兜底判定——" +
                    "处理条件必须是「isUpdate 且本插件」、设置窗口按类名后缀 SettingsDialog 收口、" +
                    "PLUGIN_ID 与 plugin.xml 的 <id> 一字不差。判定内核是三个纯函数，用例直接断言，" +
                    "无「返回违规点集合」的具名判定函数，故 decisionFns 留空；" +
                    "灵敏度=把 shouldHandle 的插件 id 改成别的、或 isSettingsDialogClass 改成正向 contains，" +
                    "对应用例必红（实施轮以「反向探针」口径核过同类判定）。",
            ),
            GuardEntry(
                "ui/XmlSqlCompletionContextResolverIndexKeySourceScanTest.kt",
                emptyList(),
                "L65 守卫（2026-11-13）：`JavaAnnotationIndex` 的键是**注解简单名**（243 字节码实证：" +
                    "`JavaAnnotationElementType.indexStub` 先 indexOf('(') 截断再取短类名），" +
                    "按 FQN 查恒空——`XmlSqlCompletionContextResolver` 的兜底分支曾如此。判定内核＝剥注释后" +
                    "扫 `getAnnotations(` 的实参是否为简单名常量 + 常量值是否等于 TableName，无返回违规点集合的" +
                    "具名判定函数，故 decisionFns 留空；灵敏度=把实参改回 FQN → 本类恰 1 红（实施轮实测）。",
            ),
            GuardEntry(
                "convention/VerifierCliVersionGuardTest.kt",
                emptyList(),
                "T-CiMarketSplit verifier-cli 版本钉子守卫：判定内核内联于用例——读 " +
                    "dev-support/verifier-cli-version.txt 与本机 gradle 缓存里 verifier-cli-*-all.jar 的版本集合" +
                    "比对，不一致即红（CI 的 verify/marketplace 腿按钉子版本从 Maven Central 取 jar，" +
                    "IPGP 升级后不更新钉子会让门禁静默用旧版 verifier）。无「返回违规点集合」的具名判定函数，" +
                    "故 decisionFns 留空；灵敏度=把钉子改成 9.999 后本机跑必红（缓存里存在 jar 时）。",
            ),
            GuardEntry(
                "convention/SqlDialectParserDefinitionPairingGuardTest.kt",
                emptyList(),
                "T-PreviewPsiDialect 根因守卫：database-optional.xml 里每个 <sql.dialect> 必须有同名 " +
                    "<lang.parserDefinition>（缺了平台会回落到基语言 SQL 的 parser definition，其 file node " +
                    "type 绑基类 SqlLanguage，SqlParserDefinitionBase.createFile 强转 SqlLanguageDialect " +
                    "抛 CCE → 预览 PSI 建不出来、预热降级）。判定内核为纯文本扫描" +
                    "（dialectClasses / parserDefinitionLanguages 两个提取器 + 数量与配对断言），" +
                    "无返回违规点集合的 Boolean 判定函数，故 decisionFns 留空；" +
                    "灵敏度=摘掉一条 lang.parserDefinition 注册必红（实施轮实测）。",
            ),
            GuardEntry(
                "convention/DynamicEpComplianceGuardTest.kt",
                emptyList(),
                "T-HotSwapUnloadSafety 守卫：本插件扩展的**非动态 EP**必须登记在 PlatformEpDynamism 里，" +
                    "且只许落在可选依赖描述文件（主 plugin.xml 无条件加载，DatabaseTools 缺席时 " +
                    "NoClassDefFoundError）。判定内核＝extendedEps 文本解析（剥注释后取 " +
                    "<extensions defaultExtensionNs> 的子元素与 point= 属性）+ 三条断言，无「返回违规点集合」" +
                    "的具名判定函数，故 decisionFns 留空。灵敏度实测（2026-11-06）：①把登记表置空 → " +
                    "PlatformEpDynamismTest 3 红 + 本类 1 红；②把一条 <sql.dialect> 搬进主 plugin.xml → " +
                    "「只允许落在可选依赖描述文件」红；两次还原后均转绿。首轮还因 EP 名解析字符类漏掉「.」" +
                    "（<sql.dialect> 整条匹配不上）假红一次，已在源码注释留痕。",
            ),
            GuardEntry(
                "log/EmptyTextLinkApiGuardTest.kt",
                emptyList(),
                "空态链接 API 守卫（T-SettingsFocusFromLink 二修）：判定内核内联于用例——行级扫描 " +
                    "src/main/kotlin 全量 .kt，剥行首 `//`/`*`/`/*` 注释行后断言无 " +
                    "appendSecondaryText 实际调用（平台该 API 固定写 row=1 会叠印空态链接）。" +
                    "无独立「返回违规点集合」的具名判定函数，故 decisionFns 留空；" +
                    "灵敏度=探针（临时插入真调用）必红已实测于实施轮。",
            ),
            GuardEntry(
                "ui/inject/SqlMapperKeywordCoverageGuardTest.kt",
                emptyList(),
                "mapper 注入语言关键字集一致性守卫（T-XmlGap W3）：判定内核内联于用例——断言 " +
                    "SqlLexer.KEYWORDS（补全链）⊆ SqlMapperLanguage.KEYWORDS（高亮链）、方言保留字在集内，" +
                    "并用内部调研报告 §0.9 的**真实差集**（25 词 + 9 个函数名）作判别位（非合成样本）。" +
                    "无独立「返回违规点集合」的具名判定函数（差集在用例内联计算），故 decisionFns 留空；" +
                    "灵敏度=把 KEYWORDS 改回旧 41 词平集必红，已实测于实施轮（4 例红，含逐词差集原文）。",
            ),
            GuardEntry(
                "psi/FullScanCancelGuardTest.kt",
                emptyList(),
                "全量短名扫描的「有界 + 可取消」守卫（T-JarEmbedded，补 20261008 T-GutterDupFreeze 冻结形态的缺口）：" +
                    "判定内核内联于两个用例——扫 src/main/kotlin 全量 .kt（先剥注释），断言" +
                    "「每个 getAllClassNames() 所在成员函数体含 checkCanceled( 或委派 EntityAliasSweep」" +
                    "与「库扫描 runLibrarySweepNow 不得出现 inferDecoratedTableName」。" +
                    "offenders 列表在用例内联累积，无独立「返回违规点集合」的具名判定函数，故 decisionFns 留空；" +
                    "灵敏度=按用例内合成样本自证（含合法/违规两向样本），实施轮已实测。",
            ),
            GuardEntry(
                "psi/BatchOperationJoinGuardTest.kt",
                emptyList(),
                "D256-M3 守卫（MPJ join 消费族错误 SQL）：判定内核在**生产代码** " +
                    "BatchOperationConverter.isJoinFamilyRejected（测试侧不可注入合成样本），用例只断言 " +
                    "convert() 的产出为 null / 非 null——无「返回违规点集合」的测试侧判定函数，故 decisionFns 留空；" +
                    "灵敏度=摘掉守卫分支并临时把 join 族登记进 BATCH_OPERATIONS（本守卫要防的将来形态）后 " +
                    "三条拒绝用例转红，还原复绿（实施轮实测，读数见提交信息）。",
            ),
            GuardEntry(
                "convention/EnhancedCaptureDefaultOnGuardTest.kt",
                emptyList(),
                "增强捕获默认开启/确认流删除守卫（T-EnhancedCaptureDefaultOn）：判定内核内联于三个用例——" +
                    "扫 src/main 全量 .kt/.java（先剥注释）断言确认流符号零命中；扫中英 bundle 断言确认/" +
                    "重新授权/未授权键零命中且 enableDone/tip 键在场；断言默认值与 loadState 归一在场。" +
                    "无独立「返回违规点集合」的具名判定函数，故 decisionFns 留空；" +
                    "灵敏度=反向三组各恰 1 红（恢复 confirmed 闸门 / 恢复 requestReauthorization 符号 / " +
                    "摘 loadState 归一）已实测。",
            ),
            // ---- T-PerfSweep27-03：机械优化结构静检守卫（2026-10-27） ----
            GuardEntry(
                "convention/PerfSweep27StaticGuardTest.kt",
                emptyList(),
                "券03 机械优化源码结构钉（T-PerfSweep27-03）：判定内核内联于两个用例——" +
                    "读 SqlCompletionContributor.kt 源码断言 isDebugEnabled 块门控存在且 " +
                    "editor 等急切读取落入门控内；读 HqlGutterLineMarkerProvider.kt 断言 " +
                    "showGutterIcon 开关判定行先于 hasStringFirstArgument 调用行（关闸不付 resolve）。" +
                    "无独立「返回违规点集合」的具名判定函数，故 decisionFns 留空；" +
                    "灵敏度=反向探针（摘门控改 run{ / 开关判定后置）两断言各恰 1 红，实施轮已实测。",
            ),
            GuardEntry(
                "convention/ExplainAskPasswordChannelGuardTest.kt",
                emptyList(),
                "结构化执行计划三通道 askPassword 表态守卫（T-ExplainPwdPrompt）：判定内核内联于三个用例——" +
                    "扫 ExplainDialog/预估行数与 EXPLAIN 旁路/MCP 工具三处源码，断言 askPassword 按" +
                    "通道强制表态（UI 两通道 true、MCP 通道 false），漏表态即红。无独立「返回违规点集合」" +
                    "的具名判定函数，故 decisionFns 留空。master 侧 4bccd331 加守卫时漏登（该侧元守卫" +
                    "潜伏红灯），合并轮补登。",
            ),
            // ---- T-DialectInferFix 券 06：方言兜底反向守卫（2026-10-29） ----
            GuardEntry(
                "convention/DialectInferFallbackGuardTest.kt",
                listOf(
                    DecisionFn(
                        "insideString",
                        FnKind.HELPER,
                        "注释剥离助手（返回 Boolean，不是判定内核）：判断行内 `//` 是否落在字符串字面量里，" +
                            "供 stripComments 决定是否截断；被 stripComments 的 map 分支调用。",
                        via = listOf("stripComments"),
                    ),
                ),
                "方言兜底反向守卫（T-DialectInferFix 券 06）：判定内核内联于四个用例——" +
                    "读 SqlPreviewPanelEditorLifecycle 断言不再出现 MySQL 硬兜底符号" +
                    "（MYSQL_LANGUAGE_ID / setMySqlOnEdt）且走继承入口 inheritedLanguageId；" +
                    "读 PreviewSourceContext 断言无「声明了没人读」的精确 URL/数据源字段；" +
                    "读日志识别通道断言 capturedDialect 在场；另有用例以合成样本自证危险形态必红。" +
                    "无独立「返回违规点集合」的具名判定函数，故 decisionFns 留空。",
            ),
            // ---- changeNotes 守卫（2026-10-30 评分引导句；2026-11-10 补裸 @ 提及） ----
            GuardEntry(
                "convention/ChangeNotesRatingLineGuardTest.kt",
                emptyList(),
                "changeNotes 守卫：判定内核内联于三个用例——数 gradle/plugin-change-notes.html " +
                    "里「好用的话，欢迎到 Marketplace 页评分留言」的出现次数须恰为 1；断言该行落在第一个 <h2> 块内；" +
                    "并断言剥掉 <code>…</code> 后全文没有裸 @ 紧跟 ASCII 字母（GitHub 会解析成 @用户 提及，" +
                    "发行版 Contributors 冒出无关账号，注解名须写成 <code>@Query</code>）。" +
                    "无独立「返回违规点集合」的具名判定函数，故 decisionFns 留空；" +
                    "灵敏度＝把该行复制到第二块必红、只留历史块必红、把 <code>@X</code> 拆成裸 @X 必红，三向已实测。",
            ),
            // ---- 判定内核类（有可注入合成样本的判定函数） ----
            GuardEntry(
                "convention/BannedApiScanSupport.kt",
                listOf(
                    DecisionFn(
                        "assertNoHits",
                        FnKind.HELPER,
                        "断言助手（返回 Unit，不返回违规点集合），命名偶然命中 *Hits 兜底形状；" +
                            "其行为由下列主用例的断言直接覆盖（via 即这三个调用点）",
                        via = listOf(
                            "禁用ActionToolbar旧式刷新API与反射强改按钮hack",
                            "禁用IPGP发行版裁剪平台类",
                            "剪贴板写入只允许收口与白名单直用",
                        ),
                    ),
                ),
                "T-M53-II 拆出的扫描支撑基类：判定面只剩断言助手 assertNoHits（豁免；via 指向三个调用用例，用例在同批拆出的测试类中，经注册面全集解析）。",
            ),
            GuardEntry(
                "convention/BannedApiSourceScanTest.kt",
                listOf(
                ),
                "T-M53-II 拆出的「禁用 API 与结构锚点」测试类：断言内联在用例里，无独立判定内核，故 decisionFns 留空。",
            ),            GuardEntry(
                "convention/BannedApiScanRuleTest.kt",
                listOf(
                    DecisionFn(
                        "invokeLaterSites",
                        FnKind.SITES,
                        "站点提取器（invokeLater 调用点），被共享内核 invokeLaterWriteOffenders 调用；自证经该转发边到达",
                        via = listOf("invokeLaterWriteOffenders"),
                    ),
                    DecisionFn(
                        "invokeLaterWriteOffenders",
                        FnKind.VIOLATIONS,
                        "共享内核，被两个已自证的模态规则转发调用；自证经这两条边到达（无独立合成样本用例）",
                        via = listOf("anyModalityWriteOffenders", "defaultModalityWriteOffenders"),
                    ),
                    DecisionFn("anyModalityWriteOffenders", FnKind.VIOLATIONS),
                    DecisionFn("defaultModalityWriteOffenders", FnKind.VIOLATIONS),
                    DecisionFn(
                        "throwableCatchSites",
                        FnKind.SITES,
                        "站点提取器（catch (…: Throwable) 站点），被 fatalPassthroughOffenders 调用；自证经该转发边到达",
                        via = listOf("fatalPassthroughOffenders"),
                    ),
                    DecisionFn("fatalPassthroughOffenders", FnKind.VIOLATIONS),
                    DecisionFn("pooledThreadSites", FnKind.SITES),
                    DecisionFn("psiCaptureOffenders", FnKind.VIOLATIONS),
                    DecisionFn("edtReadContractOffenders", FnKind.VIOLATIONS),
                    // T-VerifierDeprecation（2026-12-31）：裸 ReadAction.compute 禁用规则。
                    // 自证语料＝同文件的 `自证_裸ReadAction_compute必红_封装与WriteIntent放行`
                    // （四态：裸调用红 / computeReadAction 放行 / WriteIntentReadAction 放行 / 注释误判净空）。
                    DecisionFn("bareReadActionComputeOffenders", FnKind.VIOLATIONS),
                    DecisionFn("anyModalityInUpdatePackageOffenders", FnKind.VIOLATIONS),
                ),
                "T-M53-II 拆出的四族规则类（写安全·模态 / catch(Throwable) 致命 / 池化线程读 PSI / 跳转族读权限）：判定内核与其自证用例同文件。",
            ),
            GuardEntry(
                "convention/BannedApiScanServiceStateTest.kt",
                listOf(
                    DecisionFn("initEntrySites", FnKind.SITES),
                    DecisionFn(
                        "serviceWriteHits",
                        FnKind.SITES,
                        "站点提取器（项目服务写站点），被 projectServiceStateOffenders 调用；自证经该转发边到达",
                        via = listOf("projectServiceStateOffenders"),
                    ),
                    DecisionFn("projectServiceStateOffenders", FnKind.VIOLATIONS),
                    DecisionFn(
                        "entrySites",
                        FnKind.SITES,
                        "站点提取器（初始化/收尾入口站点），被 initEntrySites/teardownEntrySites 转发调用；" +
                            "自证经这两条边到达（无直接合成样本用例）",
                        via = listOf("initEntrySites", "teardownEntrySites"),
                    ),
                    DecisionFn("teardownEntrySites", FnKind.SITES),
                    DecisionFn("teardownServiceLookupOffenders", FnKind.VIOLATIONS),
                ),
                "T-M53-II 拆出的项目服务状态规则族：判定内核与其自证用例同文件。",
            ),
            // ---- T-TestGapSpeed T2：BrowserUtil 泄漏收敛扫描守卫（2026-11-04） ----
            GuardEntry(
                "convention/BrowserUtilConvergenceGuardTest.kt",
                listOf(
                    DecisionFn("browserUtilCallSites", FnKind.SITES),
                    DecisionFn("unconvergedBrowserUtilSites", FnKind.VIOLATIONS),
                    DecisionFn(
                        "headerOpensBody",
                        FnKind.HELPER,
                        "fun 头形态谓词（Boolean）：界定「可配平出块体」的函数头，是 browserUtilCallSites " +
                            "经 functionBodies 的输入谓词；自证经该转发边到达",
                        via = listOf("functionBodies"),
                    ),
                ),
                "T-TestGapSpeed T2 BrowserUtil 泄漏收敛守卫：src/main 的 browse/open 调用点须处 " +
                    "isUnitTestMode 收敛分支（围合函数体可见收敛标记）或登记豁免（豁免表反腐烂），" +
                    "调用面期望计数同步防扫面失明空绿。判定内核与自证用例同文件：" +
                    "`守卫自证_未收敛调用点必红_收敛豁免与注释形态各归其位`（六组合成样本双向判别）。",
            ),
            // ---- T-SyncK2JMaster180：CI 关键测试腿接线契约（2026-11-20） ----
            GuardEntry(
                "convention/CiWorkflowCoverageGuardTest.kt",
                listOf(DecisionFn("violationsIn", FnKind.VIOLATIONS)),
                "CI 关键测试腿接线契约守卫：build-plugin gate 必须有独立 agenttest job 跑 " +
                    ":sql-visualizer-agent:test（且打包命令行不得串入该腿，防回退拖长关键路径）、nightly 必须" +
                    "有 :sql-visualizer-agent:test 与 :testExternal、push-test 必须有 :testShard，凡跑 agent 腿" +
                    "的命令行必须带 -PagentTestExclude（真库用例剔除口径一致）。判定内核 violationsIn 返回" +
                    "违规说明集合；自证=缺腿与串行回退的合成样本必被抓出 + 完整样本放行两用例。",
            ),

            GuardEntry(
                "convention/DialogWrapperInitOrderGuardTest.kt",
                listOf(
                    DecisionFn("scan", FnKind.VIOLATIONS),
                    // 独立复核㉗ 判据 7 补登记：Boolean 形态谓词此前完全不在登记面内
                    DecisionFn(
                        "writesAt",
                        FnKind.HELPER,
                        "纯赋值形态谓词（`name = expr`，排除 `==`/`+=`），是判定内核 scan 的输入谓词；自证经该转发边到达",
                        via = listOf("scan"),
                    ),
                ),
                "判定函数名不命中命名形状（叫 scan，:178）——正是「登记表为主识别面」的实证；自证 :363",
            ),
            GuardEntry(
                "convention/ManualButtonPaintGuardTest.kt",
                listOf(
                    DecisionFn("scan", FnKind.VIOLATIONS),
                    DecisionFn(
                        "isRendererFile",
                        FnKind.HELPER,
                        "渲染器文件判定（Boolean 形态谓词），是判定内核 scan 的豁免输入；自证经该转发边到达",
                        via = listOf("scan"),
                    ),
                ),
                "按钮手工铺底色形态守卫（UI-043）：判定内核 scan 返回命中集合，自证用例 test_扫描器灵敏度与豁免自证 " +
                    "喂合成源码（isOpaque/自选色必红、命名色与渲染器必走豁免）。",
            ),
            GuardEntry(
                "log/SqlLogToolbarUpdateThreadGuardTest.kt",
                emptyList(),
                "SQL 日志工具栏 BGT 声明守卫（T-SqlLogToolbarEdt W4）：判定内核内联于四个用例——" +
                    "扫 SqlLogPanel 源码断言组与组内每个覆写 update 的动作都声明 BGT、BGT 常量类型为 BGT、" +
                    "排序文案查表覆盖全部模式。offenders 在用例内累积，无独立「返回违规点集合」的具名判定函数，" +
                    "故 decisionFns 留空；灵敏度=删一个动作的 BGT 声明恰 1 红已实测（并修掉首版正则剥 Action " +
                    "后缀致 filter 全程跳过的假绿）。",
            ),
            GuardEntry(
                "ui/ExplainStructuredDefaultOffGuardTest.kt",
                emptyList(),
                "结构化执行计划默认关守卫（T-ExplainConsoleFirst W6）：判定内核内联于三个用例——" +
                    "断言 explainStructuredRender 默认值为 false、「启用结构化并重试」推荐只提示一次、" +
                    "设置页仍保留显式开关。断言直接内联，无独立「返回违规点集合」的具名判定函数，故 decisionFns 留空；" +
                    "灵敏度=把默认值改回 true 或去掉一次性标记必红。",
            ),
            GuardEntry(
                "config/SettingsPanelSearchableGuardTest.kt",
                listOf(
                    DecisionFn(
                        "isDescendantOf",
                        FnKind.HELPER,
                        "组件归属谓词（Boolean 形态），服务于断言一的动态豁免组件过滤；" +
                            "本类用例名与上方注释均无「自证」关键词、不构成自证语料，故按豁免+via 登记" +
                            "（HELPER 类可写调用它的用例名）",
                        via = listOf("test面板输入型文本均能在搜索索引命中或列白名单"),
                    ),
                ),
                "设置页内搜索面板-索引配对守卫（T-SettingsSearchB）：判定内核内联于四个用例（真实面板文本经 " +
                    "双语 bundle 反解回键逐条配对索引、四关键词真实搜索链路命中），无独立判定函数；" +
                    "decisionFns 仅登记 Boolean 形态谓词（判据 7）。",
            ),
            GuardEntry(
                "convention/LastUsedWriteOnEdtGuardTest.kt",
                listOf(
                    DecisionFn("offendersOf", FnKind.VIOLATIONS),
                ),
                "last-used 写入 EDT 归位守卫（T-LastUsedEdt 守卫）：项目级 PropertiesComponent 写入必须在 EDT——"
                    + "`rememberRunner` 曾由 Database 插件 runner session 回调（非 EDT）直行，与平台保存竞争后把"
                    + "用户 `.idea/workspace.xml` 的 `mpsql.visualizer.last.runner.id` 值写坏（丢开头引号，"
                    + "每次启动 JsonDecodingException 且平台不重写该条目）。判定内核扫三个写入口函数体前 1200 字符"
                    + "是否含 isDispatchThread + invokeLater；headless 下行为测试测不出竞争，形态守卫是唯一可机器化判据。"
                    + "自证语料=「缺归位的三个入口都被点名」与「带归位的合规形态不误报」两例。",
            ),
            GuardEntry(
                "convention/EnumReachabilityGuardTest.kt",
                listOf(
                    DecisionFn("scan", FnKind.VIOLATIONS),
                    DecisionFn(
                        "tailMatches",
                        FnKind.HELPER,
                        "尾锚匹配谓词（`$` 会被词法层吃掉，故单独成函数），判定内核 scan 的输入；自证经该转发边到达",
                        via = listOf("scan"),
                    ),
                    DecisionFn(
                        "isProduction",
                        FnKind.HELPER,
                        "引用点是否产出点谓词，判定内核 scan 的输入；自证经该转发边到达",
                        via = listOf("scan"),
                    ),
                ),
                "判定函数叫 scan（:206）；自证 :267；WHITELIST 反腐烂口径被本元守卫的豁免检查沿用",
            ),
            GuardEntry(
                "generator/DmlAliasGuardTest.kt",
                listOf(DecisionFn("dmlTargetsHaveNoAlias", FnKind.VIOLATIONS)),
                "判定函数名不命中命名形状（:42）；自证用例靠 `//` 行注释标注（:121）+ 函数名不含关键词（:125）",
            ),
            GuardEntry(
                "sql/verify/DialectDocTableGuardTest.kt",
                listOf(
                    DecisionFn("docTableViolations", FnKind.VIOLATIONS),
                    DecisionFn("classifyPagination", FnKind.SITES),
                    DecisionFn("classifyUpsert", FnKind.SITES),
                    // T-DialectDocGuardTiering：分档写法谓词，只被 classifyPagination 转发调用（判定面仍是
                    // classifyPagination）；自证语料 `漂移自证_Oracle分档写法归分档族且与实现一致` /
                    // `漂移自证_分档判定不给无措辞的混写放行` 经该转发边到达。返回 String 的
                    // oracleImplementationFamily / oracleTieringSummary 不是集合/Boolean 形态，不在本表约束内。
                    DecisionFn(
                        "isVersionTiered",
                        FnKind.HELPER,
                        "分档写法谓词（ROWNUM 与 FETCH 同在且带分档措辞），判定内核 classifyPagination 的输入；自证经该转发边到达",
                        via = listOf("classifyPagination"),
                    ),
                ),
                "文档站方言表 ↔ Dialect 实现的族一致性守卫（T-DialectDocDrift，2026-10-26 三处已上线错误倒查所得）；" +
                    "两个 classify 是族归类器（文档与实现共用同一实现，族判定的唯一事实源），docTableViolations 是比对内核；" +
                    "自证语料：`漂移自证_分页族归错被抓` / `漂移自证_ROWNUM写法被抓` / `漂移自证_漏方言被抓` / " +
                    "`漂移自证_upsert族归错被抓`（后者同时覆盖两个 classify 的归类灵敏度）；" +
                    "T-DialectDocGuardTiering 追加 `漂移自证_Oracle分档写法归分档族且与实现一致` / " +
                    "`漂移自证_Oracle只写OFFSET_FETCH未分档被抓` / `漂移自证_分档判定不给无措辞的混写放行`。" +
                    "文档站不在场时四个文档表用例显式绿跳（外部贡献者只 clone 插件仓），但表格在场却解析不出内容必红。",
            ),
            GuardEntry(
                "sql/verify/DockerComposeLabConsistencyTest.kt",
                listOf(
                    DecisionFn("checkImagePinning", FnKind.VIOLATIONS),
                    DecisionFn("checkPorts", FnKind.VIOLATIONS),
                    // 独立复核㉗：两条「真缺口」豁免（无合成样本）已由 `漂移自证_缺必填环境变量被抓` /
                    // `漂移自证_缺healthcheck被抓` 关闭，豁免条目删除。
                    DecisionFn("checkRequiredEnv", FnKind.VIOLATIONS),
                    DecisionFn("checkHealthcheck", FnKind.VIOLATIONS),
                ),
                "手工扩展登记（文件名不含 Guard / SourceScanTest，文件名闭包发现不到）；判定函数是 internal fun checkXxx；" +
                    "四条检查各配一个漂移自证用例（:93/:105/:123 + 缺必填项/缺 healthcheck 两条）",
            ),
            GuardEntry(
                "convention/BundlePlaceholderArityTest.kt",
                listOf(DecisionFn("warningSites", FnKind.SITES)),
                "手工扩展登记（文件名不含 Guard，靠命名兜底面发现）；扫描自检 :129 覆盖 warningSites",
            ),
            GuardEntry(
                "ui/PreviewRenderSlowOpsGuardTest.kt",
                listOf(DecisionFn("slowOpDirectCallHits", FnKind.VIOLATIONS)),
                "T-PreviewEdtGuard S1：预览重渲染链宿主文件（SqlPreviewPanel/SqlAutoFolding）禁直调慢操作 " +
                    "API 族（getSyntaxHighlighter/findFileByUrl/findFileByPath——2026-09-24 沙盒实栈：" +
                    "SQL 方言映射 ensureStateLoaded→VFS findChild→FSRecords 慢操作门控）；" +
                    "自证 `test自证_慢操作API族判定内核可判别`（三令牌逐一必中+干净源零误报）",
            ),
            // ---- 无判定内核的守卫类（断言直接内联在 @Test；登记以关闭文件名闭包） ----
            GuardEntry(
                "acp/AcpTransportScopeSourceScanTest.kt",
                emptyList(),
                "断言直接内联在 @Test；repoRoot/stripComments/stripStrings/mainSources/stripXmlComments 为夹具",
            ),
            GuardEntry(
                "ui/FrameJumpNavigateGuardTest.kt",
                emptyList(),
                "T-FrameJumpReadAction 守卫（2026-12-02）：ui/FrameJumpAnchor.kt 的 PSI 导航必须走" +
                    "navigatePsiUnderWriteIntent（内部经 PlatformCompatApi.runInWriteIntent 反射壳拿写意图锁——" +
                    "T-UsageViolations P6 起不得直调 WriteIntentReadAction，verifier 按字节码引用计数会记 " +
                    "experimental usage）——裸调 navigate 在 2026.x " +
                    "会抛「Read access is allowed from inside read-action only」，异常被 Swing 回调吞掉 ⇒ " +
                    "逐帧跳转点了没反应（用户 2026.3 idea.log 78 次、栈直指 openFrameJump:314）。" +
                    "规则四（同日补，S1 第一段）：planFrameJump 不得直调 resolveFrameTarget——" +
                    "findClass 在 EDT 上访问索引是另一条独立禁令（2026.2.1 沙盒 Slow operations on EDT 201 次），" +
                    "解析必须经 ReadAction.nonBlocking 委派 planFrameJumpUnderRead、finishOnUiThread 回 EDT。" +
                    "断言直接内联在 @Test；targetSource/navigateCallOffsets/functionBodyRange/" +
                    "openFileDescriptorReceiverStart 为夹具（均非 Boolean 谓词、非违规点集合形态），" +
                    "自证=合成裸调 navigate 必被抓 / OpenFileDescriptor 形态不误报 / 出口缺写意图入口可判别 / " +
                    "EDT 直调解析必被抓且后台读动作形态放行",
            ),
            GuardEntry(
                "ui/SqlPreviewDialogSizeGuardTest.kt",
                listOf(DecisionFn("sizeApplicationViolations", FnKind.VIOLATIONS)),
                "T-PreviewDialogInitialSize 守卫（2026-12-02）：SqlPreviewDialog 的 initialSize() 是纯函数，" +
                    "删掉调用点不编译失败也不报错，弹窗只是静默退回 DialogWrapper 的「按内容 pack」⇒ 首次打开" +
                    "超屏、右侧按钮被裁（4504bc0d8 就这样删过一次，注释留在原地）。判定内核 " +
                    "sizeApplicationViolations 返回违规说明集合（initialSize( 出现 <2 处 / init { } 块里缺 " +
                    "initialSize( / init { } 块里缺 setSize(），跑在掩码文本上故注释里的说明不算数；" +
                    "自证=删 setSize 那行必被抓 / 只剩注释必被抓 / 生产形态放行三态。",
            ),
            GuardEntry(
                "config/PluginXmlStructureGuardTest.kt",
                listOf(
                    // 独立复核㉗：这三个此前完全不进登记面（该类以空 decisionFns 登记）。它们被下面的
                    // 扫描自检用例直接调用，故**不是豁免**——直接进自证语料覆盖（判据 1 即可满足）。
                    DecisionFn("strippedXmls", FnKind.HELPER),
                    DecisionFn("tagsOf", FnKind.SITES),
                    DecisionFn("assertHolds", FnKind.HELPER),
                    DecisionFn("actionBlockHasKeyboardShortcut", FnKind.VIOLATIONS),
                    DecisionFn("actionBlockExists", FnKind.VIOLATIONS),
                ),
                "独立复核㉗ 前以空 decisionFns 登记（判定函数与同性质助手整体不进登记面，与 BannedApiSourceScanTest " +
                    "逐条登记站点提取器的口径不一致）；现逐条登记，语料为 `自证_合成XML带键位必报_自闭合动作不得误判` " +
                    "+ `扫描自检_资源夹具健全且剥注释无残留`",
            ),
            GuardEntry(
                "config/SettingsRealityGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；mainSources/nonConfigSources 为夹具",
            ),
            GuardEntry(
                "execute/ExecutionTimeoutGuardTest.kt",
                emptyList(),
                "表驱动纯逻辑断言直接内联在 @Test；无复用判定函数",
            ),
            GuardEntry(
                "execute/SessionIdentityGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；memory(:63) 为夹具",
            ),
            GuardEntry(
                "i18n/BundleParityGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；loadBundle/repoRoot/mainSources/metaInfXml 为夹具",
            ),
            GuardEntry(
                "i18n/DegradedBannerWordingGuardTest.kt",
                emptyList(),
                "扫描自检 :52 直接内联 bannerEntries(:40) 断言，无独立判定函数",
            ),
            GuardEntry(
                "log/ConsoleReplayGuardTest.kt",
                emptyList(),
                "判定内核 decide(:14) 返回重放/流式决策（非违规点集合），不在本元守卫面内；8 个用例为合成状态注入式",
            ),
            GuardEntry(
                "log/LogRouterHotPathRegexGuardTest.kt",
                emptyList(),
                "单用例断言直接内联",
            ),
            GuardEntry(
                "log/ReplayGuardLine0ReadTest.kt",
                emptyList(),
                "断言直接内联在 @Test；attach(:65) 为夹具",
            ),
            GuardEntry(
                "log/ReplayGuardStormVerdictTest.kt",
                emptyList(),
                "断言直接内联在 @Test；newArmedFilter/stmt/feedStream/feedReplay/settle 均为夹具，无 Boolean 判定函数",
            ),
            GuardEntry(
                "log/SqlLogAutoSaverPruneGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；tempDir/makeFile/namesOf/entryOf 为夹具",
            ),
            GuardEntry(
                "log/SqlLogListFreezeGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；effectiveRenderer/allLists/withSingleLineMode 为夹具",
            ),
            GuardEntry(
                "log/SqlLogPanelSearchWiringGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test（T-SearchToggleNativeLook 搜索框 DocumentListener 接线守卫）；repoRoot 为夹具",
            ),
            GuardEntry(
                "log/agent/AgentUrlDecoupleGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；source(:38) 为夹具",
            ),
            GuardEntry(
                "log/agent/StatementWeaveWiringGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test（T-StatementWeave 接线源码守卫，跨仓直读 agent 子项目源码）；" +
                    "agentSrc/stripComments 为夹具",
            ),
            GuardEntry(
                "mcp/McpScopeSourceScanTest.kt",
                emptyList(),
                "断言直接内联在 @Test；repoRoot/stripComments/stripStrings/stripXmlComments 为夹具",
            ),
            GuardEntry(
                "mcp/McpGateFilterRegistrationGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test（O-68 注册结构三条：单 depends、过滤 EP 禁直宣、探测与桥在册；T-MarketCompatProxy 代理形态后判据不变）",
            ),
            GuardEntry(
                "mcp/McpSelectGuardTest.kt",
                emptyList(),
                "断言经 assertDenied(:17)/assertAllowed(:24) 助手内联在 @Test",
            ),
            GuardEntry(
                "update/UpdateChannelSyncGuardTest.kt",
                listOf(DecisionFn("channelDriftViolations", FnKind.VIOLATIONS)),
                "内测通道两份清单同步守卫（2026-12-13）：update/plugins.xml（自定义插件仓库清单）最新条目与 " +
                    "update/update.json 必须同版同址——实测清单停在 2026.12.10-beta.1 而 update.json 已是 " +
                    "2026.12.12-beta.1，当时校验器只打 [INFO]。判定内核 channelDriftViolations 返回违规说明集合；" +
                    "自证语料为同文件的「自证_」用例（事故形态 / 清单更新 / 同版不同址 / 语义序取最新 / " +
                    "描述里的仿冒条目 / 坏输入不放行）。",
            ),
            GuardEntry(
                "update/UpdateZipGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；withTempZip/manualZip/concatManualZips 为夹具",
            ),
            // ---- 2026-09-22 合并 master 后补登记（master 侧 O-48/O-49 批次新增的守卫类） ----
            GuardEntry(
                "convention/SqlLogManagerLookupGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；repoRoot/stripComments/mainSources 为夹具（T-AgentResiduals R2 配套守卫）",
            ),
            GuardEntry(
                "execute/ErrorPositionWiringGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；repoRoot/readArguments/lineOf 为夹具（T-ELU-03 接线守卫）",
            ),
            GuardEntry(
                "database/CatalogCrudDialectWiringGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test；repoRoot/isInsideComment/readArguments/lineOf 为夹具" +
                    "（2026-09-23 真机走查配套：目录来源 CRUD 必须按表所属项目解析方言）",
            ),
            // ---- 2026-09-23 合并 dev 后补登记（master 侧 O-68 批次新增的守卫类，基线红收口） ----
            GuardEntry(
                "mcp/McpGateFilterRegistrationGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test（O-68 注册结构守卫：mcpServer optional depends 恰一条 / " +
                    "mcp-optional.xml 禁直宣 mcpToolFilterProvider / 探测式 registrar 与桥类在册防改名漂移）",
            ),
            // ---- O-64/T-RollbackIdentityParse 新增守卫（2026-09-23） ----
            GuardEntry(
                "sql/IdentityWholeScriptWiringGuardTest.kt",
                listOf(
                    DecisionFn(
                        "argSpan",
                        FnKind.HELPER,
                        "括号配对实参提取器，被 callsWithin 调用（via 即该调用边）",
                        via = listOf("callsWithin"),
                    ),
                    DecisionFn(
                        "argSpanBody",
                        FnKind.HELPER,
                        "花括号配对函数体提取器，被 callsWithin 调用（via 即该调用边）",
                        via = listOf("callsWithin"),
                    ),
                    // 裸条目：callsWithin 由本类自证语料 `自证_合成源码缺旗标被守卫抓到` 直接引用（勿加描述=豁免）
                    DecisionFn("callsWithin", FnKind.SITES),
                ),
                "O-64 wholeScriptExec 接线守卫：生产链每个转发点必传旗标（P19 批次默认执行缺口的防复发面）；" +
                    "callsWithin 的自证语料为合成源码直接喂入",
            ),
            // ---- T-PerfSweep16 新增守卫补登记（2026-09-29 合并 dev 后收口门禁基线红，防整体脱离扫描面） ----
            GuardEntry(
                "convention/SuppressKeysPairingGuardTest.kt",
                listOf(
                    // 裸条目：判定内核由本类 5 个 `守卫自证_` 合成样本用例直接引用（勿加描述=豁免）
                    DecisionFn("unpairedSuppressKeyLines", FnKind.VIOLATIONS),
                    // 裸条目：站点提取器同样被自证语料直接引用（等价重构/跨函数拆开两组用例都拿它看单元名）
                    DecisionFn("suppressWritePoints", FnKind.SITES),
                    DecisionFn(
                        "isAssignmentTo",
                        FnKind.HELPER,
                        "赋值判别谓词（`token =` 形态，排除 `==` 比较与前缀粘连），是站点提取器 suppressWritePoints " +
                            "与扫描面保鲜计数 countSuppressKeyAssignments 的共同输入；自证语料经该转发边到达",
                        via = listOf("suppressWritePoints"),
                    ),
                ),
                "T-PerfSweep16 F44 suppressKeys 配对写源码守卫（2026-11-30 判据收窄）：判据从「同行或紧随 " +
                    "1~3 行的相邻窗口」改为**作用域单元粒度**——同一 `fun` 体 / `init` 块 / 属性初始化器 lambda " +
                    "内两处赋值都在即可，顺序与距离无关，行距降级为失败消息里的提示。收窄理由（三条等价重构全红" +
                    "且无回归）：先写门控后写 keys / 配对整体抽进函数体长于 3 行的小函数 / 同函数内隔 5 行。" +
                    "单元口径必须包含 init 块与属性初始化器 lambda：生产 3 处写点里 2 处不在 fun 里" +
                    "（SqlLogManager.kt:70 的规则监听 lambda、:222 的 init 块），只认 fun 体会把「相邻窗口」换成" +
                    "「必须写在 fun 里」另一种写法。class/object 体刻意不算单元（否则兄弟函数互相配对、守卫空转）。" +
                    "扫描面保鲜计数与 lineStarts/scopeBlocks/memberBlocks/repoRoot/readSqlLogManagerSource 为夹具。" +
                    "自证=无配对必红 / 配对放行 / 等价重构四形态（换顺序、抽小函数、同单元隔 5 行、门控抽进体内" +
                    "局部函数）放行 / 生产成员形态（lambda 与 init 块）放行 / 兄弟函数拆开必红 / 门控键改名必红 / " +
                    "注释与比较不算赋值。",
            ),
            GuardEntry(
                "ui/gutter/GutterProviderSingleLookupGuardTest.kt",
                listOf(
                    // 裸条目：判定内核由 `守卫自证_合成样本双读必报单读放行` 直接引用
                    DecisionFn("fastPathLookupCount", FnKind.VIOLATIONS),
                ),
                "T-PerfSweep16 F36 gutter provider 单次查找守卫：providerFiles/extractBracedBody/countToken/" +
                    "stripComments/repoRoot 为夹具",
            ),
            // ---- R33 EXPLAIN 结构化渲染接线守卫（2026-10-01 批次 9 门禁第一轮修复补登记） ----
            GuardEntry(
                "ui/ExplainPanelWiringGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test（R33 接线四断言：ExplainPanelChannel.decide 可达/submitExplainDirect 直送链单函数收敛/" +
                    "ExplainPlanDialog/showExplainDialog 非模态展示不替换编辑器/ExplainIndexAdvisor.advise 面板侧建议接入）",
            ),
            GuardEntry(
                "ui/DialectStatusRefreshWiringGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test（T-DialectStatusLiveRefresh 两断言：embedConsole 钩子与绑定行刷新同拍调用 " +
                    "refreshDialectStatusRow / rerenderForExecutionTarget 在 renderSql 前升级 currentDialectDecision）",
            ),
            // ---- O-93 全局手动方言残值泄漏守卫（2026-10-02 T-BatchTestLeak 补登记——漏登记由 R33 修复轮元守卫红抓出） ----
            GuardEntry(
                "sql/DialectStaleManualLeakGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test（O-93 三断言：effective(project=null) auto 态忽略手动残值回退 MySQL/" +
                    "手动模式语义不变对照/saveOrUpdate 批量预览 upsert+反引号不受残值污染）；" +
                    "私有 leakStaleManualDialect 为污染动作夹具非判定函数",
            ),
            // ---- T-PerfSweep24 F84 新增守卫补登记（2026-10-08 收口门禁红抓出：整体脱离自证覆盖率扫描面） ----
            GuardEntry(
                "convention/InFunctionRegexSourceScanTest.kt",
                emptyList(),
                "断言直接内联在 @Test（受守卫文件零函数体现场 Regex 构造 + 判定器自证两用例）；" +
                    "repoRoot/stripComments/guardedFiles 为夹具（F59/F60/F84 提常量的源码形态守卫）",
            ),
            // ---- T-PrewarmWilDeadlock：同步 VFS refresh × WIRA 死锁守卫（2026-10-15） ----
            // T-UsageViolations P6 补：EDT 冷路径去锁后白名单清零，另加规则四（main 源码不得直调 WIRA）。
            GuardEntry(
                "convention/SyncRefreshWriteIntentGuardTest.kt",
                listOf(
                    DecisionFn("syncRefreshInsideWiraOffenders", FnKind.VIOLATIONS),
                    DecisionFn("directWriteIntentRefs", FnKind.VIOLATIONS),
                ),
                "同步 VFS refresh × WriteIntentReadAction 死锁守卫：BGT 持 WIL 等刷新会话（会话推进需 " +
                    "WIL/EDT）自锁，2026.2 真机 threadDump 全 IDE 冻结实证；P6 起 EDT 冷路径 createTempPsiFile " +
                    "也已去锁，白名单清零（规则二反向钉「不得再包 WIRA」）。规则四（P6 新增，内核 " +
                    "directWriteIntentRefs）：main 源码不得直调 WriteIntentReadAction——verifier 按字节码引用" +
                    "计数，直调会被记一次 experimental usage；字符串类名（反射壳 PlatformCompatApi）涂白后不算。 " +
                    "判定内核配同文件合成样本自证（BGT 站点必抓 / EDT 冷路径站点必抓 / 裸调不报 / " +
                    "反射壳字符串类名不误报而真直调必抓）。",
            ),
            // ---- T-ThreadFix：执行链三类线程契约守卫（2026-11-04 真机 243 沙盒） ----
            GuardEntry(
                "convention/TakeoverUpdateThreadGuardTest.kt",
                listOf(DecisionFn("takeoverUpdateThreadOffenders", FnKind.VIOLATIONS)),
                "T-ThreadFix A：控制台数据源下拉接管组的 update 线程契约守卫。真机 SEVERE：" +
                    "`'psi.File' is requested on EDT by ChooseDataSourceTakeoverGroup#presentation` + " +
                    "同链 9 条 SlowOperations（findFile → findDirectory → isUnderIgnored）。根因是本类覆写了 " +
                    "update/displayTextInToolbar，`ActionClassMetaData.isDefaultUpdate` 为 false → 平台默认落 " +
                    "EDT，而它委托的原生 ChooseDataSourceAction javap 实证是 BGT。判据两条：必须显式声明 " +
                    "ActionUpdateThread.BGT；update 体内不得出现 PSI/Swing/EDT-only 令牌。自证语料=" +
                    "「未声明 BGT 与 update 体触 PSI 各必被点名」+「合规形态不误报」。",
            ),
            // ---- T-GutterFirstOpenDelay F1：XML→Java 跳转图标「解析失败不摘图标」接线守卫（2026-11-14） ----
            GuardEntry(
                "ui/gutter/MapperXmlSlowResolveFailGuardTest.kt",
                listOf(
                    // 判定谓词（Boolean? 形态）：读 createMarker 配平方法体，判「解析失败分支上是否先查
                    // 正缓存（resolvedStatementKeys）再 dumb 乐观产出」。自证语料同文件——
                    // 「F1守卫自证_修复后形态放行修复前形态必红」「F1守卫自证_Java侧…」以合成样本
                    // 直接调用（放行/必红/先缓存后解析/空体四向），故不登记豁免。
                    DecisionFn("failureBranchWiring", FnKind.HELPER),
                    DecisionFn("javaFailureBranchWiring", FnKind.HELPER),
                ),
                "T-GutterFirstOpenDelay F1/F1' 接线守卫：钉住双向跳转两个 provider 的 createMarker" +
                    "「解析失败不摘图标」接线——失败分支必须先查正缓存再 dumb 乐观产出，防接线漂移（判定先于" +
                    "解析/漏缓存查询）让冷打开 S2 图标闪没/缺席回归。CI fast(1) 红的教训：新增 Guard 族文件落在 " +
                    "ui/gutter（非 convention）也会被文件名闭包扫到，漏登即红——按文件名含 Guard 全清单登记。",
            ),
            // ---- T-IbatisGutterPerf P2：iBatis 调用行图标「解析失败不摘图标」接线守卫（2026-11-16） ----
            GuardEntry(
                "ui/gutter/IbatisGutterFailBranchGuardTest.kt",
                listOf(
                    // 判定谓词（Boolean? 形态）：读 createMarkers 配平方法体，判「dumb 门在索引查询之前
                    // + 正缓存命中分支在解析之后」。自证语料同文件——「P2守卫自证_修复后形态放行…」
                    // 以合成样本直接调用（放行/必红/dumb 门错位/缓存先于解析/空体五向），故不登记豁免。
                    DecisionFn("failureBranchWiring", FnKind.HELPER),
                ),
                "T-IbatisGutterPerf P2 接线守卫：钉住 iBatis Java→XML provider 的 createMarkers" +
                    "「dumb 乐观产出 + 正缓存命中仍产出」接线——dumb 门必须在索引查询之前（dumb 期查索引" +
                    "抛 IndexNotReadyException），缓存分支必须在解析失败分支上。",
            ),
            GuardEntry(
                "convention/ConsolePsiWarmGuardTest.kt",
                listOf(
                    DecisionFn("psiWarmChainOffenders", FnKind.VIOLATIONS),
                    DecisionFn(
                        "isDeclarationAt",
                        FnKind.HELPER,
                        "调用点/声明点判别谓词（Boolean 形态）：判断某 token 出现处前面是否为 `fun`，" +
                            "供 psiWarmChainOffenders 只统计真实调用点；自证经该调用边到达",
                        via = listOf("psiWarmChainOffenders"),
                    ),
                ),
                "T-ThreadFix B：控制台 PSI 预暖线程契约守卫。真机 SEVERE：`prepareAfterEditorResolved:78` 的 " +
                    "`console.getScriptModel()` 内部 `PsiUtilCore.getPsiFile` 首次实例化 PSI → " +
                    "`FileManagerImpl.findDirectory` → WorkspaceFileIndex `ensureIsUpToDate`（EDT 慢操作，一次点击 9 条）。" +
                    "判据：warmConsolePsiThen 必须是「isDispatchThread + executeOnPooledThread + ReadAction/PsiManager + " +
                    "invokeLater(nonModal)」三段式，且 prepareAfterEditorResolved 的每个调用点都落在其续接 lambda 作用域内。" +
                    "自证语料=「预暖缺段与续接点裸调必被点名」+「合规预暖形态不误报」。",
            ),
            GuardEntry(
                "convention/ExecWriteSafeDispatchGuardTest.kt",
                listOf(DecisionFn("writeSafeDispatchOffenders", FnKind.VIOLATIONS)),
                "T-ThreadFix C：执行入口/方言映射派发的 write-safe 投递守卫。真机 3 条 " +
                    "`TransactionGuardImpl Write-unsafe context`：执行链入口（submitExplainDirectConsole）用 " +
                    "ModalityState.any() 投递，链内 reuseSharedConsole 的 document.setText 与 executeOnConsole 的 " +
                    "writeVfTextViaDocument 全部无写资格；方言预映射从 BGT 用省略模态派发 setMapping，平台内部 " +
                    "reparseFiles + requestReparsing 两拍写动作同样无写资格。判据：作用域内不得有 any()、每个 " +
                    "invokeLater 实参区必须含 nonModal、且至少有一处派发（防空绿）。自证语料=「any 与省略模态必被" +
                    "点名」「无派发必红」「nonModal 不误报」。",
            ),
            // ---- T-ExecSlowOps-BP：执行临时文件构建移出 EDT（2026-11-04 回 port dev ba314f42） ----
            GuardEntry(
                "convention/ExecTempFileEdtGuardTest.kt",
                listOf(DecisionFn("tempPsiEdtOffenders", FnKind.VIOLATIONS)),
                "T-ExecSlowOps-BP：执行临时文件构建的 EDT 慢操作守卫（master 真机一轮 36 条 " +
                    "`Slow operations are prohibited on EDT`，栈 chooseAndPrepare → createTempPsiFile → " +
                    "PsiManager.findFile → WorkspaceFileIndex.ensureIsUpToDate）。判据六条：chooseAndPrepare " +
                    "不得直接调 createTempPsiFile（必须经 createTempPsiFileAsync）；async 三段式 + nonModal + " +
                    "revalidateOnEdt 兜底；revalidate 两处 PSI 判定包 ReadAction；慢段 refresh 必须裸调" +
                    "（T-UsageViolations P6 去锁后 BGT/EDT 两支同形，不得再包 WIRA——BGT 自锁 + verifier " +
                    "按字节码引用记 experimental usage）；续接链保留 failPrepareRequests 与迟到守卫 isPrepareActive。" +
                    "自证语料=「同步直调/any 投递/refresh 再包 WIRA/丢收口必被点名」+「合规形态不误报」。",
            ),
            // ---- T-UiFixGate9：exec 预暖链/文档写项目 dispose 生命周期守卫（2026-10-18 门禁补登记） ----
            GuardEntry(
                "execute/ExecDocPrewarmDisposeGuardTest.kt",
                emptyList(),
                "断言直接内联在 @Test（四用例：prewarmChainAbandonedOnDisposedProject/" +
                    "prewarmRawCreateRefusedOnDisposedProject/docWriteOnceRefusedOnDisposedProject/" +
                    "writeVfTextViaDocumentNoopOnDisposedProject——项目 dispose 后预热链与文档写全链拒绝写）；" +
                    "disposedProjectProxy/refreshVf 为夹具非判定函数",
            ),
            // ---- T-LicenseCompliance：分发包许可合规守卫（20261021） ----
            GuardEntry(
                "convention/DistributionComplianceGuardTest.kt",
                emptyList(),
                "断言直接内联在三个 @Test（根目录 LICENSE/NOTICES 在场、NOTICES 覆盖 JetBrains 图标/" +
                    "JSqlParser/ASM 关键词、build.gradle.kts 的 jsqlparser 排除 jmh-core——防打包泄漏回潮）；" +
                    "零平台引用，进 testFast 快桶；反向=删 NOTICES/改名关键词/摘 exclude 必红",
            ),
            GuardEntry(
                "convention/SqlDialectEdtSourceScanTest.kt",
                listOf(DecisionFn("syntaxHighlighterFactorySites", FnKind.VIOLATIONS)),
                "平台 SQL 高亮器直取守卫（T-SqlDialectPrewarm）：该调用会触发 SqlDialectMappings 的" +
                    "一次性延迟加载（逐条 VirtualFileManager.findFileByUrl → FSRecordsImpl.update），" +
                    "落 EDT 即平台慢操作断言并把本插件归为 blame。允许清单只有预热助手一处，且断言取" +
                    "**等值**而非子集——助手不再直取时清单变空即红，防失效豁免（同 WHITELIST 反腐烂口径）。" +
                    "自证语料：`自证_裸调用与跨行全限定调用均被抓`（含真实历史跨行形态）/ " +
                    "`自证_JavaSyntaxHighlighterFactory与自研EP类不得误伤`（判错面的负例）/ " +
                    "`自证_注释里的调用不算`。",
            ),
            // ---- T-Junit4Migration P2.5：JUnit3 语义守卫（2026-11-05） ----
            GuardEntry(
                "convention/Junit3SemanticsGuardTest.kt",
                listOf(
                    DecisionFn("junit3Violations", FnKind.VIOLATIONS),
                    DecisionFn("annotationViolations", FnKind.VIOLATIONS),
                    DecisionFn("assumeViolations", FnKind.VIOLATIONS),
                    DecisionFn("namingViolations", FnKind.VIOLATIONS),
                ),
                "JUnit3 语义守卫（T-Junit4Migration P2.5）：扫 src/test/kotlin 里继承 JUnit3 基类" +
                    "（含中转基类，简单类名固定点传播）的类，断言 ① 无 @Test/@Before/@After/@Rule/@RunWith/@Ignore" +
                    "（JUnit38ClassRunner 只按 test* 方法名收集，注解无效）；② 无 Assume.assume* 调用/import" +
                    "（AssumptionViolatedException 被记为 failed，P1 反向实验实测 failures=1）；" +
                    "③ 反引号方法名以 test 开头（否则永不执行，P0 实测 tests= 23→28）。" +
                    "四条规则各自有合成样本自证（违规必红 + 合规必绿），另有中转基类与字符串字面量两个边界用例。",
            ),
            // ---- 本元守卫自身 ----
            GuardEntry(
                "convention/GuardSelfTestCoverageMetaGuardTest.kt",
                listOf(
                    // 三个 Boolean 谓词与剥注释夹具由判据 7 兜底进来；四个集合返回的判定内核/提取器
                    // 按「登记表为主识别面」逐条登记（原名 note 已声明它们是判定内核，故一并入表）。
                    DecisionFn("uncoveredNames", FnKind.VIOLATIONS),
                    DecisionFn("decisionShapedDecls", FnKind.SITES),
                    DecisionFn("selfTestFns", FnKind.SITES),
                    DecisionFn("fnDecls", FnKind.SITES),
                    DecisionFn("references", FnKind.HELPER),
                    DecisionFn(
                        "isSelfTest",
                        FnKind.HELPER,
                        "自证语料识别谓词，是 fnDecls 的零件（无独立合成样本用例）；via 即该调用边",
                        via = listOf("fnDecls"),
                    ),
                    DecisionFn(
                        "isGuardFile",
                        FnKind.HELPER,
                        "文件名闭包谓词，被扫描面用例直接调用（via 即该调用点）",
                        via = listOf("磁盘守卫类必须全部登记_防新守卫类整体脱离扫描面"),
                    ),
                    DecisionFn(
                        "stripComments",
                        FnKind.HELPER,
                        "剥注释夹具（判据一律跑在剥离后的文本上），被 bodyOf 调用（via 即该调用边）",
                        via = listOf("bodyOf"),
                    ),
                ),
                "本元守卫自身：判定内核为纯函数（fnDecls/selfTestFns/decisionShapedDecls/uncoveredNames），" +
                    "灵敏度由 `元守卫灵敏度自证_未自证的判定函数必红_自证与KDoc边界各归其位` 用例钉住",
            ),
            // ---- T-SqlPreviewStandalone 装配守卫（2026-11-14） ----
            GuardEntry(
                "ui/standalone/StandaloneTabRegistryGuardTest.kt",
                emptyList(),
                "T-SqlPreviewStandalone 装配守卫：判定内核内联于五个用例——registry 键常量与 " +
                    "plugin.xml `<registryKey>` 同名（改名只改一处即静默失效）、消费点必须用带默认值 " +
                    "的 Registry.`is`(key,true) 重载（缺键显式兜底）、action 注册面（ToolsMenu+键位）、" +
                    "bundle 双语 standalone 族键位 parity、解析器/面板/通道三处接线在场。" +
                    "无「返回违规点集合」的具名判定函数，故 decisionFns 留空；" +
                    "灵敏度=删掉 plugin.xml 的 registryKey 或改键名、把消费点改成无参重载、" +
                    "删 en 或 zh 任一侧 standalone 键，对应用例必红。",
            ),
            GuardEntry(
                "config/GutterYieldRefreshScopeGuardTest.kt",
                emptyList(),
                "T-PerfSweep34 券02 守卫（2026-11-26）：切换「同类插件共存让位」后触发的 gutter 重算" +
                    "不得退回**无参** `DaemonCodeAnalyzer.restart()`——那是全项目全量重分析（inspection / " +
                    "annotator / 高亮全部重跑），而触发它的只是一个图标显示开关，成本与意图明显错配。" +
                    "判据是把 `refreshGutterLineMarkers` 的**方法体**切出来（不是全文扫，避免误伤平台/别处的" +
                    "合法无参 restart），断方法体内无参 restart 命中为 0、且必须有带实参的 restart 调用。" +
                    "无「返回违规点集合」的具名判定函数（`bareRestartCount` 返回 Int、`refreshBody` 返回 String），" +
                    "故 decisionFns 留空；灵敏度=把实现退回无参 restart() → 本类恰 1 红（实施轮实测），" +
                    "另有合成样本自证用例双向钉住判据（旧形态被识别、修复形态放行）。",
            ),
            // ---- 批次 K1：LESSONS 六条源码扫描型守卫（2026-11-30） ----
            GuardEntry(
                "convention/QueryFindFirstShortCircuitGuardTest.kt",
                listOf(
                    DecisionFn("findFirstViolations", FnKind.VIOLATIONS),
                    DecisionFn("staleExemptions", FnKind.VIOLATIONS),
                ),
                "L44 守卫：引用检索链禁 `.findFirst(` 短路（真机大工程上恒空 ⇒ 上游静默退回占位骨架）。" +
                    "判定内核 findFirstViolations 返回 `路径:行号` 违规点；staleExemptions 管豁免反腐烂" +
                    "（空理由 / 已无命中都要点名）。扫描面=src/main/kotlin 全域涂白文本，天然不命中邻族 API" +
                    "`findFirstSubTag` / `findFirstCallLiteral`。自证=引用检索形态必被点名 / forEach 与邻族不误报 /" +
                    "KDoc 提及不误报 / 豁免两道机械闸（空理由、已修掉的豁免）各必红。",
            ),
            GuardEntry(
                "convention/CacheInvalidationStampGuardTest.kt",
                listOf(
                    DecisionFn("psiStampViolations", FnKind.VIOLATIONS),
                    DecisionFn("newPsiStampViolations", FnKind.VIOLATIONS),
                    DecisionFn("stalePsiStampSites", FnKind.VIOLATIONS),
                ),
                "L64 守卫：反查/索引类缓存的失效基准不得挂 PSI 版本（`PsiModificationTracker`）——" +
                    "插件自己的 PSI 写入会把它顶掉，缓存退化成「每次打开都重扫」（真机同 session 2ms/3994ms 冷热交替）。" +
                    "判定内核 psiStampViolations 返回缓存载体文件里的违规点全集（`import` 行不计）；" +
                    "落地时刻真实树有 4 个文件、共 5 个命中点的既有违规（psi/jpa 三个文件 4 点 + ui/highlight 一处），按派活单「既有红→另立缺陷」" +
                    "口径登记成 KNOWN_PSI_STAMP_SITES 基线，主用例做双向等值：新增违规必红、修掉未核销也必红。" +
                    "自证=PSI 版本必被点名 / 结构版本+TTL 不误报 / 非缓存用法不误报 / 只 import 不算违规 /" +
                    "基线「多一处必红、少一处必红」两方向。",
            ),
            GuardEntry(
                "convention/ActionTemplatePresentationGuardTest.kt",
                listOf(
                    DecisionFn("templateWriteViolations", FnKind.VIOLATIONS),
                    DecisionFn(
                        "isActionFile",
                        FnKind.HELPER,
                        "扫描面准入谓词（文件名 *Action.kt 或声明了 *Action 类），无独立合成样本用例；via 即调用边",
                        via = listOf("templateWriteViolations"),
                    ),
                ),
                "L69 守卫：`*Action` 类里模板呈现的 enabled/visible 不得直写——243 的" +
                    "`Presentation.assertNotTemplatePresentation` 每轮 update 打两条 WARN（263 有升级为 error 风险），" +
                    "合规通道是 `templatePresentation.copyFrom(e.presentation)`。判据只收方法语法与属性语法两种" +
                    "等价写法（`setEnabled(`/`setVisible(`/`isEnabled =`/`isVisible =`），L69 明文放行的 " +
                    "setText/setIcon/setPerformGroup 不在面内（不扩大）。自证=两种语法各必红 / copyFrom 与放行 setter" +
                    "不误报 / 非 *Action 文件不进面 / KDoc 提及不误报。",
            ),
            GuardEntry(
                "convention/RegistryIsBacktickGuardTest.kt",
                listOf(
                    DecisionFn("bareRegistryIsViolations", FnKind.VIOLATIONS),
                    DecisionFn("legalRegistryIsCount", FnKind.VIOLATIONS),
                ),
                "L81 守卫：读 Registry 必须写 `Registry.`is`(…)`——裸 `.is(` 是 `Cannot infer type for type " +
                    "parameter 'R'` / `Syntax error: Call has no callee`，报错指向不像那行，人容易去补泛型。" +
                    "判定内核 bareRegistryIsViolations 返回 `路径:行号` 违规点；legalRegistryIsCount 是正对照" +
                    "（L14 口径：判「没有」之前先证明扫描器看得见合法写法，当前 16 处）。" +
                    "自证=裸形态必被点名 / 反引号形态不误报且正对照数得到 / 注释与字符串里提及不误报。",
            ),
            GuardEntry(
                "convention/PlatformPropertySyntaxGuardTest.kt",
                listOf(
                    DecisionFn("getterSyntaxViolations", FnKind.VIOLATIONS),
                    DecisionFn("propertySyntaxCount", FnKind.VIOLATIONS),
                ),
                "L99 守卫：平台 Kotlin 属性型 API 用属性语法取值，禁 `getToolWindowIds()` / " +
                    "`getToolWindowIdSet()` 这类 getter 方法语法（243 基线 Unresolved reference，一轮 :compileKotlin 白跑；" +
                    "javap 里 getter 确实在，别据此怀疑 API）。判据刻意只钉 L99 原文两个靶子，不扩成「所有平台 getter」" +
                    "（平台里大量类仍是 Java 用法，按名字形状一网打尽会造误报）。propertySyntaxCount 是正对照" +
                    "（仓内 `.toolWindowIdSet` 合法用法）。自证=两种 getter 各必红 / 属性语法与 Java 侧 getter 不误报。",
            ),
            GuardEntry(
                "convention/PreviewCallbackRenderOnlyGuardTest.kt",
                listOf(
                    DecisionFn("callbackParseViolations", FnKind.VIOLATIONS),
                    DecisionFn("staleParseEntrypoints", FnKind.VIOLATIONS),
                ),
                "L110 守卫：`previewAsync` 的 onResult 在 EDT 上执行，只许渲染——索引/PSI 解析必须在 compute 块预解析。" +
                    "「回调」的可扫定义写进类 KDoc（尾随 lambda 与 `onResult = {}` 两种形态，按配平取体，跳过声明处）。" +
                    "判据=回调体不得出现索引/VFS/PSI 令牌（FileBasedIndex 等八个门面）+ 不得调用已登记的解析入口" +
                    "（statementTagsFor / previewRepositoryDeclaration）+ **一层深度**：回调直接调用的辅助函数" +
                    "体内同样不得出现上述两者（2026-11-26 真机事故正是两级：回调 → tryMapperXmlMethodFallback → " +
                    "statementTagsFor → FileBasedIndex；只扫字面会漏掉它）。staleParseEntrypoints 管入口登记表反腐烂。" +
                    "自证=索引令牌必被点名 / 真机两级形态必被点名 / compute 预解析不误报 /" +
                    "命名实参形态同样覆盖 / KDoc 提及不误报 / 入口登记腐烂必点名。",
            ),
            // ---- 批次 K3：LESSONS 八条源码扫描型守卫（2026-11-30） ----
            GuardEntry(
                "convention/OptionalDependencyThrowableGuardTest.kt",
                listOf(
                    DecisionFn("swallowedLinkageViolations", FnKind.VIOLATIONS),
                    DecisionFn("throwableCatchCount", FnKind.VIOLATIONS),
                    DecisionFn("optionalDependencyFiles", FnKind.SITES),
                ),
                "L7 守卫：可选依赖的类加载边界上兜底必须 `catch (…: Throwable)`——可选插件缺席时抛的是 " +
                    "NoClassDefFoundError（LinkageError，不是 Exception），`catch (e: Exception)` 接不住，" +
                    "功能以「没反应」的形式静默坏掉（T-JRebelPremainCrash：三层兜底产物都在仍 FATAL）。" +
                    "扫描面与可选包清单都从描述文件反推（plugin.xml 的 optional depends），不手抄。" +
                    "判据两条：try 体直接引用可选依赖包 / try 体调用同文件里会触达可选包的一级助手；" +
                    "catch 体里有 `throw`（不吞）的不在面内。自证=直接触达必红 / 门面→助手两级必红 / " +
                    "Throwable 兜底与 rethrow 与不触达三段不误报。",
            ),
            GuardEntry(
                "convention/ExecFailureCauseCarrierGuardTest.kt",
                listOf(
                    DecisionFn("sharedFieldCarrierViolations", FnKind.VIOLATIONS),
                    DecisionFn("carrierCodecCallSites", FnKind.SITES),
                    DecisionFn("sharedFieldDeclarations", FnKind.SITES),
                ),
                "L40 守卫：一次性元数据（失败成因）必须随载体走，不能只挂在共享可变字段上。" +
                    "字段表=执行失败通道那两个共享字段（lastTempFileFailure / lastTempFileHintRecord）；" +
                    "判据四条：① 写点的右值必须编码成因（withExecHint(…) / TempFileHintRecord(…) 或 null）；" +
                    "② 只有失败现场入口（createTempPsiFile）与 *ForTest 能写；③ 读方不清空（由②机械保证）；" +
                    "④ 编解码两端在声明文件之外都有人用。证据＝T-ExecPsiGate F3→F8 五轮同一病根犯四次" +
                    "（预热入口清空 / 并发覆盖 / 读一次就清）。自证=裸串写入必红 / 预热链清空必红 / " +
                    "读方清空必红 / 编码写入与测试触点复位不误报。",
            ),
            GuardEntry(
                "convention/PreviewBannerRerenderGuardTest.kt",
                listOf(
                    DecisionFn("rerenderBranchViolations", FnKind.VIOLATIONS),
                    DecisionFn(
                        "backfilledRiskViolations",
                        FnKind.VIOLATIONS,
                        "判据 2 的子内核（风险判据是否取了回填后产物），由 rerenderBranchViolations 在每个" +
                            "分支上转发调用——自证语料打的是转发它的那个内核（合成的回填形态必红、合规形态不报）",
                        via = listOf("rerenderBranchViolations"),
                    ),
                    DecisionFn("bannerRefreshCallSites", FnKind.SITES),
                    DecisionFn("renderBranches", FnKind.SITES),
                ),
                "L49 守卫：横幅/告警必须在**重渲染**路径内重算，且风险判据取**未回填**产物。" +
                    "扫描面=`SqlPreviewPanel.renderSql()` 的 when 顶层分支（按深度 0 的 `->` 切分）；" +
                    "判据=① 分支里改了 updateMeta 消费的呈现态（xmlErrors / ibatisRenderWarnings / " +
                    "writeRiskWarning）就必须调 updateMeta；② fullTableWriteRisk(…) 的实参不得是同一函数里" +
                    "喂给 showSql(…) 的那份（回填后的）文本。证据＝2026-11-12 真机两症状同因（横幅停在上一轮/" +
                    "全表 DELETE 无风险提示）。自证=漏 updateMeta 必红 / 回填产物判风险必红 / 批量分支不误报。",
            ),
            GuardEntry(
                "convention/TextScanDomainParityGuardTest.kt",
                listOf(
                    DecisionFn("scanDomainViolations", FnKind.VIOLATIONS),
                    DecisionFn("fragmentFedCallSites", FnKind.SITES),
                    DecisionFn("bypassCallSites", FnKind.SITES),
                ),
                "L73 守卫（2026-11-30 判据收窄）：文本扫描旁路必须随内容来源扩域（渲染域 == 扫描域）。" +
                    "登记表=resolveStaticFields（静态常量注入表）；两条判据都跑在**调用点**上：① 实参里出现" +
                    "片段来源（crossNamespace/fragments）却没展开成 `.values` → 红（把来源对象整个塞进去等于" +
                    "没扩域）；② 同一函数里有 `crossNamespace… = <解析器>.resolve(<文本标识>, …)` 绑定、而调用点" +
                    "只喂这个 `<文本标识>` → 红（片段在另一个文件里，只扫当前文件时片段内的写法漏出注入表）。" +
                    "收窄掉的是「函数体出现 fragments 字样就要求每个旁路调用点都喂片段」那条词袋判据——它的" +
                    "误报面是合法单文本调用（函数里另有同名局部/入参/透传），修法只能加豁免（L126 口径）。" +
                    "自证=同源单文本必红 / 塞来源对象没展开必红 / 双源不误报 / 只提字样与无片段来源的单源调用" +
                    "不误报。",
            ),
            GuardEntry(
                "convention/IdentityNamespaceAnchorGuardTest.kt",
                listOf(
                    DecisionFn("toleranceSuffixViolations", FnKind.VIOLATIONS),
                    DecisionFn(
                        "suffixHits",
                        FnKind.SITES,
                        "命中点提取器（`路径#被禁形态文本` → 命中清单），基线判定与反腐烂共用同一份读数——" +
                            "自证语料打的是转发它的那两个内核（基线放行 / 超限必红 / 修掉必红 / 空理由必红）",
                        via = listOf("toleranceSuffixViolations"),
                    ),
                    DecisionFn("exactIdentityComparisons", FnKind.VIOLATIONS),
                    DecisionFn("identityFiles", FnKind.SITES),
                ),
                "L79 守卫：身份判定必须锚定声明的命名空间，禁容错尾缀。扫描面=出现身份词" +
                    "（statementId/refid/namespace）的文件，且用**剥注释保留字符串**的文本（被禁形态写在字面量里，" +
                    "涂白后规则会空转）；被禁形态=endsWith(\".\$xxx\") / endsWith(\".\" + x) / removeSuffix(\".\$xxx\")。" +
                    "证据＝T-IbatisXmlArrowNamespace（User.xml 的 selectById 跳到 OdLogistics60233DaoImpl）；" +
                    "精确扩展名判定（.class/.jar）不在被禁形态里。落地时刻真实树有 4 处既有红，按「既有红如实" +
                    "登记、不改 src/main 凑绿」口径落 IDENTITY_SUFFIX_BASELINE（按处数、只许收缩，两方向反腐烂）。" +
                    "自证=插值与拼接尾缀各必红 / 精确比较与扩展名判定不误报 / 基线放行 / 超限必红 / 修掉必红 / " +
                    "空理由必红。",
            ),
            GuardEntry(
                "convention/PlatformRecomputeCacheEvictionGuardTest.kt",
                listOf(
                    DecisionFn("recomputeEvictionViolations", FnKind.VIOLATIONS),
                    DecisionFn("recomputeSites", FnKind.SITES),
                ),
                "L89 守卫：平台「重算」类 API 往往复用旧结果——请求 requestUpdate 必须同时摘 provider 缓存。" +
                    "判据三条：① 体内出现 requestUpdate 的函数必须出现 invalidateReflectionProviders；" +
                    "② 摘缓存必须在体内最后一处 .invoke( 之前（先摘再算）；③ 入口查找要容忍「方法不在」" +
                    "（253/262 无该入口，属版本差异）。证据＝D239 真机 tools/list 恒 1 个、补摘缓存后稳定 165/11。" +
                    "用剥注释保留字符串的文本（API 名是反射字面量）。自证=不摘缓存必红 / 顺序倒置必红 / " +
                    "不容忍缺方法必红 / 完整形态不误报。",
            ),
            GuardEntry(
                "convention/WrapperFactoryRoleNarrowingGuardTest.kt",
                listOf(
                    DecisionFn("roleNarrowingViolations", FnKind.VIOLATIONS),
                    DecisionFn("roleNarrowingMarkers", FnKind.VIOLATIONS),
                    DecisionFn(
                        "declared",
                        FnKind.HELPER,
                        "四段白名单的「声明形态」谓词（不是判定内核）：只回答 `val X: Set<String>` 在不在，" +
                            "由 roleNarrowingViolations / roleNarrowingMarkers 转发调用——自证语料打的是那两个" +
                            "内核（缺一段声明必红 / 四段齐备不误报）",
                        via = listOf("roleNarrowingViolations"),
                    ),
                    DecisionFn(
                        "usedAsFilter",
                        FnKind.HELPER,
                        "四段白名单的「真被用作过滤」谓词（不是判定内核）：只回答 `in X` / `X.contains(` / " +
                            "`X.any` 出现过没有，由 roleNarrowingViolations / roleNarrowingMarkers 转发调用——" +
                            "自证语料打的是那两个内核（常量成死代码必红）",
                        via = listOf("roleNarrowingViolations"),
                    ),
                ),
                "L116 守卫（2026-11-30 判据收窄）：放宽「找链起点」的候选必须同步收窄候选角色。" +
                    "扫描面=psi/WrapperLocator.kt；判据=① 四段名字白名单（条件/联表/MPJ 结构/终结点）各自" +
                    "声明成 `val X: Set<String>`；② 每段都必须真被用作过滤（`in X` / `X.contains(` / `X.any`）——" +
                    "常量留着没人引用＝收窄不在判据里而守卫静默变绿。证据＝D264 集成 " +
                    "`ChainWrappers.lambdaQueryChain(m).eq(...).one()` 的 WHERE 整条消失。收窄前是单个函数实现的" +
                    "快照（要求四段出现在 isWrapperReturningToolCall 体内、qualifier 早于 call.type、入口不碰" +
                    "返回类型），等价重构即整片变红；顺序面退出机器判据的实测依据：chainTerminalMethodNames 在" +
                    "WrapperLocator.kt:403 就被用掉，早于谓词里的 CONDITION_CHAIN_METHOD_NAMES（:611），文本面" +
                    "判先后必须重新依赖函数体结构。先后语义移交 WrapperLocator 的平台无关行为用例。" +
                    "自证=缺一段常量声明必红 / 常量成死代码必红 / 四段齐备且都被用作过滤不误报。",
            ),
            GuardEntry(
                "convention/OrmNamingStrategyDomainGuardTest.kt",
                listOf(
                    DecisionFn("mpCaliberSites", FnKind.VIOLATIONS),
                    DecisionFn("staleBaselineSites", FnKind.VIOLATIONS),
                    DecisionFn("hibernateCaliberSites", FnKind.SITES),
                    // 扫描面准入谓词（converter/jpa 与 psi/jpa 两个目录）。此前以 HELPER + via 豁免登记，
                    // 2026-11-30 起它的自证语料已经写在 `自证_JPA域借用MP口径必被点名而MP域与枢纽转换器不误报`
                    // 里（判据 3：豁免必须随语料补齐而删除），故按普通 HELPER 逐条登记。
                    DecisionFn("isJpaDomainPath", FnKind.HELPER),
                ),
                "L123 守卫（2026-11-30 判据收窄）：跨 ORM 域借用命名策略——JPA 域不得用 MP 口径 toSnakeCase" +
                    "（`URL → u_r_l` 是 MyBatis-Plus camelToUnderline），必须用 hibernateSnakeCase（`URL → url`）。" +
                    "落地时刻真实树有 2 处既有红（psi/jpa/JpaEntityResolver.kt 的表名推断与 unknown 兜底），" +
                    "按「既有红如实登记、不改 src/main 凑绿」口径落 KNOWN_MP_CALIBER_SITES 基线，主用例做双向等值" +
                    "（多一处必红、少一处即核销也必红）。**基线键＝文件 + 所在函数名 + 被禁口径那一行的代码原文" +
                    "（trim），行号只是 MpCaliberSite.line 展示字段、不参与判定**：收窄前键是 `file:line` 字符串，" +
                    "在 461 行之上插一行注释/import 就让旧条目全 stale、新站点全 extra 而红，却没有回归——判据量的是" +
                    "「代码在第几行」而不是「JPA 域借没借 MP 口径」。函数名与行原文经 LessonsSourceScan 取" +
                    "（fnSites/enclosingFn/codeOnly/commentFree，复用既有扫描夹具）；判定用涂白文本、键用只剥注释" +
                    "的文本。自证=JPA 域 MP 口径必被点名 / MP 域与命名策略本体不误报 / 注释里的口径不计 / " +
                    "行号平移与函数内插语句不误报且行号确实变了 / 同函数新增口径必红 / 换口径与换函数两个方向都" +
                    "提示核销 / 基线反腐烂两方向。",
            ),
            GuardEntry(
                "convention/BuildScriptEnvCheckPhaseGuardTest.kt",
                listOf(DecisionFn("configTimeEnvCheckViolations", FnKind.VIOLATIONS)),
                "L94 守卫：构建脚本的「环境硬校验」不得写在任务配置期——IDE Gradle 同步会遍历全部任务触发" +
                    "惰性创建，任一任务配置期抛异常即整树同步失败（runIde 沙盒与全部 Gradle 驱动能力不可用）。" +
                    "判据四条：① 硬失败语句不在执行期 lambda / 不在脚本 `fun` 体内；② ±6 行内有环境/产物探测令牌；" +
                    "③ ±12 行内没有命令行任务名门控；④ ±12 行内没有显式 `-P` 属性门控。门控窗口在**保留字符串**" +
                    "的文本上判（属性名就在字符串里，涂白文本上 `\"[^\"]+\"` 永不匹配 → 每一处 -P 门控都被误判）。" +
                    "自证=配置期 `?: error(...)` 必红 / doFirst 内不报 / 任务名门控不报 / -P 门控不报 / " +
                    "elvis 默认值不报 / fun 体内不报。",
            ),
            GuardEntry(
                "convention/CallbackConsumptionWiringGuardTest.kt",
                listOf(
                    DecisionFn("unwiredExecutionEntryCallSites", FnKind.SITES),
                    DecisionFn("rawErrorSinkWiringViolations", FnKind.VIOLATIONS),
                ),
                "L64 守卫：执行入口的每一个调用点都必须把 onError 接上统一失败处理器——漏接的那条路径出错时" +
                    "面板停在旧结果、错误无处可去（真机表现为「点了没反应」）。判据分两层：站点提取器列出执行入口" +
                    "的全部调用点，违规内核只对「既没传 onError、也没走统一失败处理器」的站点报红。" +
                    "自证=漏接 onError 必红 / 接裸错误口必红 / 合规接线不误报。",
            ),
            GuardEntry(
                "convention/DelayedDispatchPsiReadGuardTest.kt",
                listOf(DecisionFn("delayedDispatchPsiReadViolations", FnKind.VIOLATIONS)),
                "L86 守卫：延迟派发体（invokeLater/queue/后台池）里读 PSI 必须自带读动作——派发体在别的线程/" +
                    "另一拍执行，平台读权限不会自动跟过去，裸读会撞 `Read access is allowed from inside read-action`" +
                    " 或读到失效元素。判据=派发体解析后，体内出现 PSI 读取形态却没有 ReadAction/runReadAction/" +
                    "compute 包裹即报红。自证=缺读动作必红 / 合规包裹不误报。",
            ),
            GuardEntry(
                "convention/JsonLoadabilityVerdictGuardTest.kt",
                listOf(DecisionFn("looseParseVerdictViolations", FnKind.VIOLATIONS)),
                "L61 守卫（2026-11-30 判据收窄）：「平台能否加载这份状态」不许拿宽松解析器的成败当判据——" +
                    "`Json.parseToJsonElement` 放过裸值（`{\"k\": 8d6c2a1b}`），平台走的 `Map<String, String>` 严格" +
                    "解码却抛 JsonDecodingException，判据不一致的后果是自愈逻辑永远不触发（真机损坏形态被判成" +
                    "健康）。唯一内核：`runCatching { … parseToJsonElement … }.成败` 且体内无按平台类型的校验令牌。" +
                    "收窄掉的第二条是「按函数名识别 loadable」的函数粒度兜底——它按名字认判定面，误报面落在名字" +
                    "碰巧带 loadable 的助手/文案函数上，而它想兜的「换尾巴」形态本来就落在同一个 runCatching 上" +
                    "（VERDICT_TAIL 照样覆盖 getOrDefault/onSuccess 一类收尾）。删后真树仍 0 命中；识别面下限不设" +
                    "`≥N`——真树零命中是合规态，灵敏度由合成反例自证。自证=反例逐字形态必红 / 解析+类型校验不" +
                    "误报 / 中间结果不误报。",
            ),
            GuardEntry(
                "convention/MechanismReplacementParallelSweepGuardTest.kt",
                listOf(
                    DecisionFn("legacyMechanismSweepViolations", FnKind.VIOLATIONS),
                    DecisionFn("singleSlotTtlFingerprintViolations", FnKind.VIOLATIONS),
                ),
                "L70/L71 守卫：老机制被替换后不得留下同形态的平行实现（全扫 + 吞取消），也不得留下单槽 TTL " +
                    "指纹这类「换汤不换药」的旧写法——两套实现并存时读数由谁赢取决于调用序，真机表现为" +
                    "「改了没生效」。两条内核各管一族形态，另有既有老形态的豁免表（带理由 + 迁移后自动腐烂）。" +
                    "自证=全扫加吞取消必红 / 单一形态不误报 / 老形态豁免必须带理由且迁移后腐烂。",
            ),
            GuardEntry(
                "convention/PlatformImplNameAnchorGuardTest.kt",
                listOf(
                    DecisionFn("platformImplChainSites", FnKind.SITES),
                    DecisionFn("strayPlatformImplNameViolations", FnKind.VIOLATIONS),
                ),
                "L31 守卫：平台实现类名只允许出现在候选链声明文件里——探「平台有没有某能力」锚实现类名，" +
                    "平台一次搬家就静默落空，而用户看到的是「IDEA 版本不够」（真机：MCP 设置页搬进新 content " +
                    "module 并换包名）。内核①列出候选链声明点（元素为平台实现类 FQN）；内核②只在**字符串字面量**" +
                    "里找链外重复（import 与静态引用是编译期契约，平台搬动时编译就红，不是本条的失败形态）。" +
                    "自证=候选链被认出 / 链外写字面量必被点名 / import 与类型位置不误报 / 业务 FQN 清单不进面 / " +
                    "注释提及不误报 / 豁免两道机械闸。",
            ),
            GuardEntry(
                "convention/PremainEntryClassVersionGuardTest.kt",
                listOf(DecisionFn("premainEntryVersionViolations", FnKind.VIOLATIONS)),
                "L7/L57 守卫：premain 入口类与闸门常量必须被 agent jar 的字节钉住——agent 编译目标与插件侧" +
                    "闸门常量不一致时，premain 在更老的 JVM 上加载即 `UnsupportedClassVersionError`，整个 agent " +
                    "静默不生效（T-JRebelPremainCrash 同族）。判据=从 jar 读入口类的 major 版本，与插件侧声明的" +
                    "闸门常量、构建脚本的编译目标三方对齐。自证=入口类与 major 不一致各必被点名 / 全对齐不报。",
            ),
            GuardEntry(
                "convention/XmlTextDecodeSinkGuardTest.kt",
                listOf(DecisionFn("rawXmlTextSinkViolations", FnKind.VIOLATIONS)),
                "L115 守卫：PSI `XmlText.text` 是**源文本**（实体原样），拿它生成 SQL 必须按 XML 规则解码——" +
                    "真机 `<sql>` 片段预览里显示 `WHERE o.update_time &gt;= #{fromTime}`，执行必然语法错误。" +
                    "判据=直取点（`(child as? XmlText)?.text` / `filterIsInstance<XmlText>()…text`）所在函数里必须" +
                    "出现解码通道令牌（decodeXmlTextSegment( / directTextOf(）；不喂 SQL 的直取点走白名单（带理由 +" +
                    "改走解码后自动腐烂）。`unwrapCdata` 刻意不算合规解码（只剥包裹不还原实体）。" +
                    "自证=两种直取形态各必红 / 解码通道不误报 / 同文件另有解码不得放过本函数 / 白名单两道闸。",
            ),
            GuardEntry(
                "convention/LessonsSourceScanSupport.kt",
                listOf(
                    DecisionFn(
                        "fnSites",
                        FnKind.HELPER,
                        "共享夹具的源码解析工具（不是任何守卫的判定内核）：枚举函数声明与其体区间，" +
                            "供各守卫的「这句话落在哪个函数里」判据使用。夹具自身没有 @Test，也不该有——" +
                            "它的正确性由各守卫的自证用例反证（解析错一次，下游判据立刻报红：2026-11-30 " +
                            "实测「扩展函数名字被认成接收者」「返回类型在 `{` 之前导致体只认到声明行」两种" +
                            "缺陷各让 4 条守卫同时报红）。",
                        via = listOf("sharedFieldCarrierViolations"),
                    ),
                ),
                "共享夹具（非守卫类，按命名兜底面 `*Sites` 形状登记）：只做文本层的仓库定位、源码读取、" +
                    "涂白注释与字符串、配平括号、枚举函数与调用点。登记目的是让「谁在用哪个夹具函数」" +
                    "与夹具本身进入同一张表——它退化成空转时（认不出函数/认错体区间）下游判据会静默变空。" +
                    "fnSites 的 via 指向直接消费它的判定内核 sharedFieldCarrierViolations（转发调用边真实存在）。",
            ),
            GuardEntry(
                "log/DiagnosticsTickAgentLookupGuardTest.kt",
                emptyList(),
                "T-PerfSweep35 券04 守卫（2026-12-07）：SQL 日志面板诊断拍的两个取数点" +
                    "（syncDiagnosticsImpl / syncCaptureStatusBar）不得为状态栏实例化 AgentManager，" +
                    "须经 getServiceIfCreated 只读已建实例。判据是按方法体切片后先剥注释再数" +
                    "（全文扫会误伤同文件暂停动作等用户主动入口的合法 getInstance）。" +
                    "无「返回违规点集合」的具名判定函数（eagerCount / lazyCount 返回 Int、bodyOf / stripComments " +
                    "返回 String，均无 Boolean 返回），故 decisionFns 留空；灵敏度=把任一取数点改回 " +
                    "AgentManager.getInstance → 本类恰 1 红；另有合成样本自证用例钉住判据" +
                    "（旧形态被识别、注释留痕不误报、签名缺失切片为空）。",
            ),
            GuardEntry(
                "ui/highlight/SqlCompletionContributorContainerSyncGuardTest.kt",
                emptyList(),
                "T-PerfSweep35 券05d 守卫（2026-12-07）：SqlCompletionContributor 伴生对象的 documentContexts / " +
                    "completionLogBudget 两张弱键表必须是 Collections.synchronizedMap 包装、补全日志预算的" +
                    "读-改-写整段持锁——registerContext 在 EDT 写、addCompletions 在补全线程读。" +
                    "无「返回违规点集合」的具名判定函数（bareDeclCount / wrappedDeclCount 返回 Int、" +
                    "budgetBlock / stripComments 返回 String，均无 Boolean 返回），故 decisionFns 留空；" +
                    "灵敏度=把任一声明改回裸 WeakHashMap 或拆掉 synchronized 块 → 本类恰 1 红；" +
                    "另有合成样本自证用例钉住判据（旧形态被识别、修复形态放行）。",
            ),
            GuardEntry(
                "converter/InCollectionLiteralExpandGuardTest.kt",
                emptyList(),
                "D331（FR-0051）守卫（2026-12-11）：`in`/`notIn` 值位集合字面量必须逐元素展开" +
                    "（`Arrays.asList(\"a\",\"b\")` → `IN ('a', 'b')`、无值框），空集合字面量必须" +
                    "省略条件**且留痕**，变参/集合变量/子查询/inSql 四种形态零变化，" +
                    "raw Wrapper（无实体泛型）必须给出可见归因而不是静默 return null。" +
                    "全部断言走真实 PSI 链路（configureByText → WrapperLocator → SqlPreviewService.preview），" +
                    "类中没有 Boolean 返回的形态谓词、也没有「返回违规点/站点集合」的具名判定内核，" +
                    "故 decisionFns 留空。灵敏度（均实跑）：把展开判据改成 `if (false && …)` → " +
                    "Arrays.asList 展开例、notIn 展开例、变量元素例恰红（SQL/参数各 1）；" +
                    "把 SqlPreviewService 的无表分支还原成 `return null` → raw Wrapper 归因例恰红。",
            ),
            GuardEntry(
                "sql/MultiValueInputGuardTest.kt",
                emptyList(),
                "FR-0052 / D332 守卫（2026-12-11）：集合类型参数值的多值输入解析（`sql/MultiValueInput.kt`）——" +
                    "面板里同语义的「多值拆分」原有 5 份各自实现（`renderParamValue` 的 inList 分支 / " +
                    "`RuntimeSlotValues.splitList` / `applyXmlForEachValues` / 历史快照召回 / iBatis iterate），" +
                    "能力互不相同：双引号 5 处全不认、引号内分隔符 5 处全拆断、换行只有 2 处认。本守卫钉住统一后的" +
                    "18 条输入→值序矩阵（含 `IN (...)` 外壳剥离、`it's` 词中撇号不进引号态、双引号内 `\\` 跳过、" +
                    "JSON 数组整段）+ 粘贴规范化的 ≥2 项闸门与往返安全 + `splitList` 委派后的上限语义。" +
                    "断言全部内联在 `@Test` 里（无 Boolean 形态谓词、无「返回违规点/站点集合」的具名判定内核），" +
                    "故 decisionFns 留空。灵敏度（四组反向探针均实跑，读数见计划实施记录）：" +
                    "①`parse` 换回 `split(\",\")` → 15 例红（矩阵 2/3/4/6/7/8/9/10/13/14/16/17/18 + JSON + 规范化往返）；" +
                    "②「只有 token 首字符进引号态」改回「任意引号即进引号态」→ 恰 1 例红（矩阵 15 `it's,ok`）；" +
                    "③去掉外壳剥离 → 3 例红（矩阵 7 的带括号形态 + 13 + 14）；" +
                    "④去掉粘贴闸门（1 项也改写）→ 面板级「单值不改写」恰 1 例红（`'abc'` 那条；`O'Reilly` 两种口径同结果）。",

            ),
            GuardEntry(
                "convention/TestClassNamingDiscoveryGuardTest.kt",
                emptyList(),
                "T-PerfSweep37（2026-12-30）：钉子——测试类文件名必须以 `Test.kt` / `Test.java` 结尾。" +
                    "`buildSrc/.../mpv-testing.gradle.kts:389` 的类发现只认这两种后缀，`fastBucketClasses`(:419)" +
                    "与 `discoveredTestClasses`(:837) 都从它派生，故不合规命名的测试类会**同时掉出快桶与 5 个分片**，" +
                    "本地照常绿、CI 一次都不跑且不报错。本轮实测：`PositiveCacheCapGuardTest2.kt` 因" +
                    "`endswith(\"Test.kt\")==false` 被静默排除，CI run 52782054209 八 job 全 success 但 artifact 核对" +
                    "647(分片)+546(快桶)=1193 恰等于权重表类数，我的类不在其中；改名 `PositiveCacheCapFamilyGuardTest` 修正。" +
                    "判据＝扫 src/test/kotlin 含 `@Test` 却不以 Test.(kt|java) 结尾的文件；断言全部内联在 @Test、" +
                    "无 Boolean 形态谓词与违规点集合内核，故 decisionFns 留空。" +
                    "灵敏度＝把任一合规测试类改名为 `...TestX.kt` → 本用例恰红（已实测）。",
            ),
            GuardEntry(
                "ui/gutter/PositiveCacheCapFamilyGuardTest.kt",
                emptyList(),
                "T-PerfSweep37 券01+券03 定向单测（2026-12-30）：承 T-PerfSweep36 券01，补齐同族四个漏网成员" +
                    "（IbatisXmlToJava.resolvedIbatisCallKeys、IbatisJavaToXml.resolvedIbatisKeys / optimisticLoggedKeys、" +
                    "IbatisXmlStatementTargets.perfLoggedKeys）+ 券03 的 LaunchIdentityResolver 模块缓存与 " +
                    "NetworkLatencyService.dispose 清 rings。**判据分两层**：层1 走平台夹具直驱生产写入边（resolvedCallSiteKeys " +
                    "同型），层2 对无直调通道的 private 写入函数（logOptimisticOnce / logPerf / resolveModuleName）" +
                    "扫源码断言「帽常量 + size>=MAX_ENTRIES→clear()」，后者是确定性判据。断言全部内联在 @Test、" +
                    "bootstrapping 的 extractFunction 是文本助手（返回 String 非违规点集合），故 decisionFns 留空；" +
                    "灵敏度=删掉任一写入边的超帽清空行 → 对应层2 用例恰红；删掉 Absent 的 remove → 收回语义用例恰红。" +
                    "**如实标注**：NetworkLatencyService.dispose 清 rings 无运行期反向观测量（对象随即回收），" +
                    "仅以源码形态钉住，已在用例 KDoc 说明。",
            ),
            GuardEntry(
                "ui/gutter/PositiveCacheCapGuardTest.kt",
                emptyList(),
                "T-PerfSweep36 券01 定向单测（2026-12-14）：应用级 locationHash 正缓存家族（IbatisCallSitePreview " +
                    "的 resolvedCallSiteKeys / densityLoggedKeys / projectGateCache、IbatisCallSiteTargets.budgetLoggedKeys、" +
                    "MapperNav 两侧 resolvedClassKeys / resolvedMapperClassKeys）的帽语义——超帽整包清空 + " +
                    "projectGateCache 同 locationHash 旧 rootModCount 键清除。断言全部内联在 @Test（平台夹具直驱生产写入边），" +
                    "无 Boolean 形态谓词、无「返回违规点/站点集合」的具名判定内核，故 decisionFns 留空；" +
                    "灵敏度=删掉任一写入边的超帽清空行 → resolvedCallSiteKeys 经生产写入边用例恰红；" +
                    "删掉 gateCachePut 的同工程旧键清除 → 旧键残留断言恰红。",
            ),
            GuardEntry(
                "convention/DialogButtonTextLocalizationGuardTest.kt",
                listOf(
                    DecisionFn("dialogButtonViolations", FnKind.VIOLATIONS),
                    DecisionFn(
                        "okLocalizedInCreateActions",
                        FnKind.HELPER,
                        "形态谓词（返回 Boolean，不是判定内核）：判断覆盖 createActions 的子类是否按插件 bundle " +
                            "设了 OK 按钮文案；被 dialogButtonViolations 调用。",
                        via = listOf("dialogButtonViolations"),
                    ),
                    DecisionFn(
                        "cancelLocalizedInCreateActions",
                        FnKind.HELPER,
                        "形态谓词（返回 Boolean，不是判定内核）：判断覆盖 createActions 的子类是否按插件 bundle " +
                            "设了 Cancel 按钮文案；被 dialogButtonViolations 调用。",
                        via = listOf("dialogButtonViolations"),
                    ),
                ),
                "对话框按钮文案本地化守卫（2026-12-15，用户再次报障「弹窗右下角两个按钮是英文」）：" +
                    "扫描声明 `: DialogWrapper(` 的 src/main 源文件——未覆盖 createActions 的须同时设 " +
                    "setOKButtonText/setCancelButtonText（插件 bundle）；覆盖了 createActions 且用到平台 " +
                    "okAction/cancelAction 的须本地化（setXxxButtonText 或 putValue(Action.NAME, bundle)）。" +
                    "判定内核 dialogButtonViolations 返回违规点清单；两个 Boolean 谓词登记为 HELPER。" +
                    "自证（test_对话框按钮文案守卫灵敏度自证）四态：默认且未设文案必点名（2 条）、补两处 " +
                    "set 后放行、覆盖 createActions 用平台 cancelAction 必点名（1 条）、ShareDialog 的 putValue 形态放行。",
            ),
        )
    }
}
