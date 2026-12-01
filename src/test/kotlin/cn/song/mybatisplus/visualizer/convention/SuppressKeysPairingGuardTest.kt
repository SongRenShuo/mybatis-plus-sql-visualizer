package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * F20 配对写源码扫描守卫（T-PerfSweep16 F44，仿 BannedApiSourceScanTest 范式）。
 *
 * 背景：SqlLogEntryBuffer 的结构键快查（`@Volatile var hasStructureKeys` 门控位，F20 修复）
 * 依赖一条**手工不变量**——SqlLogManager 里每处 `buffer.suppressKeys = …` 生产写点都必须配对
 * 刷写 `hasStructureKeys`（提交时 3 处：规则变更监听 / init 初始同步 / dispose 清零兜底）。
 * 漏配对编译照过、既有测试难红——结构口径键会被静默降级为「不查 structureKey」，结构类抑制
 * 规则静默失效。本守卫把该不变量从「人记」变为「机查」。
 *
 * ## 判据＝作用域单元粒度（2026-11-30 收窄，此前是「同行或紧随 1~3 行」的相邻窗口）
 *
 * 收窄前判据是**相邻窗口**（`pairingWindowLines = 3`）：每处 `suppressKeys =` 赋值，其同行或紧随
 * 1~3 行内必须出现 `hasStructureKeys =`。窗口大小只是对**当前写法**的描述（生产 3 处恰好都是
 * 紧随 1 行），不是不变量本身。后果实测（三种等价重构全红、全无回归）：
 *  - 先写门控位再写 `suppressKeys`（顺序更安全的写法）→ 红；
 *  - 把配对**整体**抽进函数体长于 3 行的 `applySuppressKeys()` 小函数 → 红；
 *  - 同一函数内两处赋值隔 5 行（中间加了取值/日志）→ 红。
 *
 * 收窄后：**同一作用域单元内两处赋值都在即可，顺序与距离无关**。
 *
 * ### 「作用域单元」不是「`fun` 体」——生产 3 处里 2 处不在 `fun` 里
 *
 * 实测（`src/main/kotlin/…/log/SqlLogManager.kt`）：写点分别在 ① `private val suppressRuleListener:
 * () -> Unit = { … }` 的**属性初始化器 lambda** 里（`:70` 起）、② `init { … }` 块里（`:222` 起）、
 * ③ `override fun dispose()` 里（`:717` 起）。若判据只认 `fun` 体，①②会直接报红——那等于把
 * 「相邻窗口」换成了「必须写在 fun 里」另一种写法，同一条毛病。故单元口径为：
 *  - **`fun` 体**（[LessonsSourceScan.fnSites]，复用既有扫描夹具，不另写一套）；
 *  - **`init` 块**；
 *  - **属性初始化器 lambda**（`val/var … = { … }`，`{` 前的代码以 `=` 收尾）。
 *
 * 刻意**不把 class/object 体当单元**：那样两个兄弟函数会共享 class 体而互相「配对」，守卫整体空转。
 *
 * ### 配对与检测力
 *
 *  - 配对＝写点与门控点**有共同单元**（[ScopeBlock.range] 交集）。写点与门控同在 `fun` 体内、
 *    或门控抽进 `fun` 体内的局部函数，都算配对；
 *  - 写点落在**兄弟函数**里（`syncRules()` 写 keys、另一个 `refreshGate()` 刷门控）**不算**配对，必红——
 *    收窄前的窗口判据在「兄弟函数紧邻」形态下反而是绿的（真漏报），这条是**收紧**不是放宽；
 *  - 写点不在任何单元里 → 直接算未配对（宁可误红，方向是「不漏报」）；
 *  - 行距降级为 [pairingHintLines] **提示信息**，只出现在失败消息里（「最近一处门控写点隔 N 行」），
 *    不参与判定。
 *
 * 扫描范围限 src/main 的 SqlLogManager.kt 单文件——测试夹具里的 suppressKeys 置位
 * （4d51056 先例：测试侧与生产同步置位门控位）不在扫描范围。
 *
 * 防空绿双保险：
 *  1. 合成样本自证——「suppressKeys 赋值无配对」必报红、「配对样本」必放行、**等价重构三形态**
 *     （换顺序 / 配对整体抽小函数且体内隔 5 行 / 同单元内隔 5 行）必放行、**兄弟函数拆开配对**必红、
 *     门控键改名必红、注释里的门控不算配对；
 *  2. 扫描面保鲜——SqlLogManager.kt 缺失 / 读失败 / 一处赋值都没找到 / 写点落不到任何单元 = 红
 *     （防改名搬移与作用域解析失效后恒 0 空绿）。
 *
 * ## 不守什么（已知漏报面）
 *
 * 1. **门控「单抽」到兄弟函数**（写点留原地、只把门控搬走）不算配对，必红。这是刻意收紧：那种写法
 *    让门控刷新与写点脱钩，正是本守卫要抓的形态。若将来生产真要用，应先补「写点所在单元**传递调用**
 *    含门控的单元」的判据，而不是把窗口加宽。
 * 2. **顺序不判**：先写门控后写 keys（门控基于旧 keys 计算）不会被抓——顺序的语义正确性属运行时，
 *    源码文本面判不了。
 * 3. **单元边界靠文本括号配对**（[LessonsSourceScan.balanced]）：字符串内容已涂白，故字符串里的花括号
 *    不会干扰；但多行参数表里默认值 lambda 这类异形态会被当成独立单元（本仓无此形态）。
 */
class SuppressKeysPairingGuardTest {

    /**
     * 配对**提示**窗口（行）：只用于失败消息里给出「最近一处门控写点隔了几行」。
     *
     * **不参与判定**——判定是作用域单元粒度（见类头）。保留它是因为生产形态就是紧随 1 行，失败消息里
     * 带上行距能让人一眼看出「这次是抽远了还是真漏了」。
     */
    private val pairingHintLines = 3

    /**
     * 一处 `suppressKeys =` 写点。
     *
     * @param unit 所在作用域单元（`函数 syncRules` / `init 块` / `属性初始化器 lambda` / `<顶层>`）。
     * @param line 写点行号（1 基，供失败消息定位）。
     * @param paired 同一单元内是否也有门控写点（**判定字段**）。
     * @param nearestGateGap 全文件最近一处门控写点的行距；全文件没有则为 null。**只是提示**。
     */
    internal data class SuppressWriteSite(
        val unit: String,
        val line: Int,
        val paired: Boolean,
        val nearestGateGap: Int?,
    )

    /** 作用域单元：`fun` 体 / `init` 块 / 属性初始化器 lambda 体（class/object 体刻意不算）。 */
    private data class ScopeBlock(val range: IntRange, val label: String)

    /** 赋值判别：`token =`（排除 `==` 比较；标识符边界排除 `suppressedKeys` 等前缀粘连）。 */
    private fun isAssignmentTo(token: String, line: String): Boolean =
        Regex("""(?<![A-Za-z0-9_])$token\s*=(?!=)""").containsMatchIn(line)

    /**
     * 站点提取器：单文件全部 `suppressKeys =` 写点（含所在单元与配对结果）。
     *
     * 独立成函数供合成样本自证（规则「看不见真实形态」的空绿只能靠合成样本钉住——
     * BannedApiSourceScanTest 同款理由）。
     *
     * @param source 源码原文（内部先涂白：注释里记载的 `suppressKeys = …` 不是写点，字符串里的花括号
     *   不参与单元配对）。
     */
    internal fun suppressWritePoints(source: String): List<SuppressWriteSite> {
        val code = LessonsSourceScan.codeOnly(source)
        val lines = code.lines()
        val starts = lineStarts(code)
        val scopes = scopeBlocks(code)
        val gateLines = lines.indices.filter { isAssignmentTo(GATE_KEY, lines[it]) }
        val out = ArrayList<SuppressWriteSite>()
        lines.indices.forEach { i ->
            if (!isAssignmentTo(SUPPRESS_KEYS, lines[i])) return@forEach
            val chain = scopes.filter { starts[i] in it.range }
            // 配对＝写点与门控点落在同一个作用域单元里（顺序、距离都不参与）
            val paired = gateLines.any { g ->
                val gateChain = scopes.filter { starts[g] in it.range }
                gateChain.any { gate -> chain.any { it.range == gate.range } }
            }
            out += SuppressWriteSite(
                unit = chain.minByOrNull { it.range.last - it.range.first }?.label ?: TOP_LEVEL,
                line = i + 1,
                paired = paired,
                nearestGateGap = gateLines.minOfOrNull { abs(it - i) },
            )
        }
        return out
    }

    /** 判定内核：未配对的 `suppressKeys =` 写点行号（作用域单元粒度，顺序与距离无关）。 */
    private fun unpairedSuppressKeyLines(source: String): List<Int> =
        suppressWritePoints(source).filterNot { it.paired }.map { it.line }

    /** 扫描面保鲜计数：涂白后 `suppressKeys =` 赋值行数（生产当前 3 处）。 */
    private fun countSuppressKeyAssignments(source: String): Int =
        LessonsSourceScan.codeOnly(source).lines().count { isAssignmentTo(SUPPRESS_KEYS, it) }

    /** 每行起始下标（1 基行号 = 下标 + 1），供「行 → 字符偏移」互查。 */
    private fun lineStarts(code: String): List<Int> {
        val out = ArrayList<Int>()
        out += 0
        code.forEachIndexed { i, c -> if (c == '\n') out += i + 1 }
        return out
    }

    /** 全部作用域单元：`fun` 体 + 非 `fun` 的成员级体（`init` 块 / 属性初始化器 lambda）。 */
    private fun scopeBlocks(code: String): List<ScopeBlock> {
        val out = ArrayList<ScopeBlock>()
        LessonsSourceScan.fnSites(code).forEach { out += ScopeBlock(it.bodyRange, "函数 ${it.name}") }
        out += memberBlocks(code)
        return out
    }

    /**
     * 非 `fun` 的成员级体：`{` 前的代码以 `init` 收尾（init 块）或以 `=` 收尾（属性初始化器 lambda）。
     *
     * 其余花括号块（`if` / `when` / `run` / `forEach` 等控制流与普通 lambda 实参）不算单元——它们可能
     * 只包住两处赋值中的一处，当成单元会把「同一个函数里 keys 在 if 内、门控在 if 外」误判成未配对。
     */
    private fun memberBlocks(code: String): List<ScopeBlock> {
        val out = ArrayList<ScopeBlock>()
        var i = 0
        while (i < code.length) {
            if (code[i] != '{') {
                i++
                continue
            }
            val close = LessonsSourceScan.balanced(code, i, '{', '}')
            if (close < 0) break
            val prefix = code.substring(code.lastIndexOf('\n', i - 1) + 1, i).trim()
            val label = when {
                prefix.endsWith("init") -> "init 块"
                prefix.endsWith("=") -> "属性初始化器 lambda"
                else -> null
            }
            if (label != null) out += ScopeBlock(i..close, label)
            i++
        }
        return out
    }

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    private fun readSqlLogManagerSource(): String {
        val file = repoRoot().resolve("src/main/kotlin/cn/song/mybatisplus/visualizer/log/SqlLogManager.kt")
        assertTrue(
            "扫描对象缺失：$file 不存在——SqlLogManager 被改名/搬移后本守卫即失去对象，" +
                "更新扫描路径而非删除守卫",
            file.isFile,
        )
        return runCatching { file.readText() }.getOrElse {
            throw AssertionError("SqlLogManager.kt 读取失败（IO/编码）：${it.message}", it)
        }
    }

    // ------------------------------------------------------------------
    // 生产扫描面
    // ------------------------------------------------------------------

    @Test
    fun `SqlLogManager生产写点suppressKeys全部配对刷写hasStructureKeys`() {
        val source = readSqlLogManagerSource()
        val points = suppressWritePoints(source)
        assertTrue(
            "扫描面保鲜失败：SqlLogManager.kt 中一处 suppressKeys = 赋值都没找到（提交时 3 处）——" +
                "写点形态改名会让本守卫静默架空成恒 0 空绿，须同步更新扫描令牌而非删守卫",
            points.size >= 1,
        )
        assertEquals(
            "扫描面保鲜失败：剥注释后 suppressKeys = 赋值行数与写点清单不一致（扫描器自相矛盾）：" +
                "${points.map { it.line }}",
            countSuppressKeyAssignments(source),
            points.size,
        )
        assertTrue(
            "作用域解析失败：这些写点没落进任何作用域单元（$TOP_LEVEL）——判据会退化成「全文件找一处门控」" +
                "的空绿，须先修单元识别而非放宽判据：${points.filter { it.unit == TOP_LEVEL }.map { it.line }}",
            points.none { it.unit == TOP_LEVEL },
        )
        val offenders = points.filterNot { it.paired }
        assertTrue(
            "SqlLogManager.kt 存在未配对刷写 $GATE_KEY 的 suppressKeys 赋值（${offenders.size} 处）：\n" +
                offenders.joinToString("\n") { site ->
                    val hint = site.nearestGateGap
                        ?.let { "全文件最近一处 $GATE_KEY = 写点隔 $it 行，但不在同一作用域单元内" }
                        ?: "全文件没有 $GATE_KEY = 写点"
                    "  - 第 ${site.line} 行，单元 ${site.unit}：$hint（提示窗口 $pairingHintLines 行）"
                } +
                "\nF20 手工不变量：每处 buffer.suppressKeys = … 所在作用域单元（fun 体 / init 块 / 属性初始化器" +
                " lambda）内必须同时出现 buffer.$GATE_KEY = …（同步口径用 " +
                "suppressRuleManager.suppressedKeysContainStructure，清零兜底用 false）。" +
                "**顺序与距离不限**——判据是单元粒度，不是相邻窗口；漏配对会让结构口径键静默退化为" +
                "「不查 structureKey」",
            offenders.isEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // 合成样本自证（防空绿双保险之一）
    // ------------------------------------------------------------------

    @Test
    fun `守卫自证_无配对合成样本必红`() {
        val violating = """
            class Buf {
                fun apply() {
                    buffer.suppressKeys = ruleManager.suppressedKeys
                    notifyUi()
                }
            }
        """.trimIndent()
        val offenders = unpairedSuppressKeyLines(violating)
        assertTrue(
            "「suppressKeys 赋值无配对」合成样本必须被命中（规则看不见即空绿）：$offenders",
            offenders.size == 1,
        )
    }

    @Test
    fun `守卫自证_配对合成样本放行`() {
        val paired = """
            class Buf {
                fun apply() {
                    buffer.suppressKeys = ruleManager.suppressedKeys
                    buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                }
            }
        """.trimIndent()
        assertTrue(
            "紧随 1 行配对的合成样本必须放行：${unpairedSuppressKeyLines(paired)}",
            unpairedSuppressKeyLines(paired).isEmpty(),
        )
    }

    /**
     * 自证（本轮收窄的核心语料）：**等价重构必须放行**。
     *
     * 四条在收窄前全部报红（窗口判据只认「同行或紧随 1~3 行」），且都没有任何回归——正是「把不变量换成
     * 写法」的实证。收窄后判定是单元粒度，四条都必须绿。
     */
    @Test
    fun `守卫自证_等价重构不报红_换顺序抽小函数与同单元内隔多行都放行`() {
        // ① 先写门控位再写 suppressKeys（顺序更安全的写法）
        val gateFirst = """
            class Buf {
                fun apply() {
                    buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                    buffer.suppressKeys = ruleManager.suppressedKeys
                }
            }
        """.trimIndent()
        assertTrue(
            "先门控后 suppressKeys 是同单元内配对，必须放行：${unpairedSuppressKeyLines(gateFirst)}",
            unpairedSuppressKeyLines(gateFirst).isEmpty(),
        )

        // ② 配对整体抽进小函数，且函数体内两处赋值隔 5 行（旧窗口 3 行之外）
        val extracted = """
            class Buf {
                fun syncRules() {
                    applySuppressKeys(ruleManager.suppressedKeys)
                }

                /** 配对整体抽进来：体内隔 5 行，旧窗口判据在这里必红。 */
                private fun applySuppressKeys(keys: Set<String>) {
                    logDebug("refresh keys")
                    buffer.suppressKeys = keys
                    logDebug("keep gate in the same unit")
                    logDebug("preamble 1")
                    logDebug("preamble 2")
                    logDebug("preamble 3")
                    buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                }
            }
        """.trimIndent()
        val extractedPoints = suppressWritePoints(extracted)
        assertEquals(
            "抽进小函数后写点只应剩一处（旧的 syncRules 里已无写点）：$extractedPoints",
            1,
            extractedPoints.size,
        )
        assertEquals("写点要能定位到抽出来的那个单元", "函数 applySuppressKeys", extractedPoints.single().unit)
        assertTrue(
            "配对整体抽进函数体长于旧窗口的小函数，必须放行：${unpairedSuppressKeyLines(extracted)}",
            unpairedSuppressKeyLines(extracted).isEmpty(),
        )

        // ③ 同一单元内两处赋值隔 5 行（中间插取值/日志），顺序照旧
        val farApart = """
            class Buf {
                fun apply() {
                    buffer.suppressKeys = ruleManager.suppressedKeys
                    logDebug("1")
                    logDebug("2")
                    logDebug("3")
                    logDebug("4")
                    logDebug("5")
                    buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                }
            }
        """.trimIndent()
        assertTrue(
            "同一函数体内隔 5 行（旧窗口外）仍属配对，必须放行：${unpairedSuppressKeyLines(farApart)}",
            unpairedSuppressKeyLines(farApart).isEmpty(),
        )

        // ④ 门控抽进函数体内的局部小函数（写点在外层函数里）
        val localHelper = """
            class Buf {
                fun syncRules() {
                    fun applyGate() {
                        buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                    }
                    buffer.suppressKeys = ruleManager.suppressedKeys
                    applyGate()
                }
            }
        """.trimIndent()
        assertTrue(
            "门控抽进体内局部函数仍属同一单元链，必须放行：${unpairedSuppressKeyLines(localHelper)}",
            unpairedSuppressKeyLines(localHelper).isEmpty(),
        )

        // ⑤ 生产形态：属性初始化器 lambda / init 块里的配对（单元不是 fun 体，判据必须照样认）
        val memberForms = """
            class Buf {
                private val listener: () -> Unit = {
                    buffer.suppressKeys = ruleManager.suppressedKeys
                    buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                    notifyUi()
                }

                init {
                    buffer.suppressKeys = emptySet()
                    buffer.hasStructureKeys = false
                }
            }
        """.trimIndent()
        val memberPoints = suppressWritePoints(memberForms)
        assertEquals("属性初始化器 lambda 与 init 块各一处写点：$memberPoints", 2, memberPoints.size)
        assertEquals(
            "属性初始化器 lambda 要认成单元（生产 3 处里 2 处就这种形态）",
            listOf("属性初始化器 lambda", "init 块"),
            memberPoints.map { it.unit },
        )
        assertTrue(
            "属性初始化器 lambda / init 块里的配对必须放行：${unpairedSuppressKeyLines(memberForms)}",
            unpairedSuppressKeyLines(memberForms).isEmpty(),
        )
    }

    /**
     * 自证（检测力不许放宽）：**真正缺配对的形态仍然必红**。
     *
     * 四条各对应一种「看起来像配了、其实没配」的形态：拆到兄弟函数、门控键改名、只有注释提到门控、
     * 属性初始化器 lambda 里的门控写到了另一个单元。收窄只许让等价重构变绿，这些必须继续红。
     */
    @Test
    fun `守卫自证_兄弟函数拆开或门控键改名或只有注释仍必红`() {
        // ① 写点在 syncRules()、门控在兄弟函数 refreshGate()（收窄前的窗口判据在这里反而是绿的）
        val siblingFns = """
            class Buf {
                fun syncRules() {
                    buffer.suppressKeys = ruleManager.suppressedKeys
                }
                private fun refreshGate() {
                    buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                }
            }
        """.trimIndent()
        val siblingPoints = suppressWritePoints(siblingFns)
        assertEquals("兄弟函数拆开配对必须报红：$siblingPoints", 1, siblingPoints.count { !it.paired })
        assertEquals("未配对写点要能定位到单元名", "函数 syncRules", siblingPoints.single().unit)
        assertEquals(
            "提示字段要给出最近门控写点的行距（隔 3 行，属提示不属判定）",
            3,
            siblingPoints.single().nearestGateGap,
        )

        // ② 门控键改名（hasStructureKey 少个 s）＝门控位根本没刷
        val renamedGateKey = """
            class Buf {
                fun apply() {
                    buffer.suppressKeys = ruleManager.suppressedKeys
                    buffer.hasStructureKey = ruleManager.suppressedKeysContainStructure
                }
            }
        """.trimIndent()
        assertTrue(
            "门控键改名后必须报红（键名写错等于没刷）：${unpairedSuppressKeyLines(renamedGateKey)}",
            unpairedSuppressKeyLines(renamedGateKey).size == 1,
        )

        // ③ 门控只出现在注释里（注释不是写点）
        val commentOnlyGate = """
            class Buf {
                fun apply() {
                    buffer.suppressKeys = ruleManager.suppressedKeys
                    // 这里本该有 buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                }
            }
        """.trimIndent()
        assertTrue(
            "注释里提到的门控不算配对：${unpairedSuppressKeyLines(commentOnlyGate)}",
            unpairedSuppressKeyLines(commentOnlyGate).size == 1,
        )

        // ④ 属性初始化器 lambda 里的写点，门控写到了 init 块（不同单元）
        val splitAcrossMembers = """
            class Buf {
                private val listener: () -> Unit = {
                    buffer.suppressKeys = ruleManager.suppressedKeys
                }

                init {
                    buffer.hasStructureKeys = ruleManager.suppressedKeysContainStructure
                }
            }
        """.trimIndent()
        val splitPoints = suppressWritePoints(splitAcrossMembers)
        assertEquals(
            "属性初始化器 lambda 与 init 块是两个单元，拆开写必须报红：$splitPoints",
            1,
            splitPoints.count { !it.paired },
        )
        assertEquals("属性初始化器 lambda", splitPoints.single().unit)
    }

    @Test
    fun `守卫自证_注释与比较不算赋值`() {
        val commentsAndComparisons = """
            class Buf {
                /** 文档里提到 buffer.suppressKeys = … 与 hasStructureKeys == true 不算写点。 */
                fun apply() {
                    // buffer.suppressKeys = oldHistory 注释掉的旧写法不算写点
                    if (buffer.suppressKeys == ruleManager.suppressedKeys) return
                    val keys = buffer.suppressKeys
                }
            }
        """.trimIndent()
        assertTrue(
            "注释记载与 == 比较不得计为赋值写点（误报会淹没问题）：${unpairedSuppressKeyLines(commentsAndComparisons)}",
            unpairedSuppressKeyLines(commentsAndComparisons).isEmpty(),
        )
    }

    private companion object {
        /** 写点令牌：结构口径键集合。 */
        const val SUPPRESS_KEYS = "suppressKeys"

        /** 门控位令牌：结构键快查开关。 */
        const val GATE_KEY = "hasStructureKeys"

        /** 写点不在任何作用域单元里时的展示名（类体顶层 / 无法识别的形态）。 */
        const val TOP_LEVEL = "<顶层>"
    }
}
