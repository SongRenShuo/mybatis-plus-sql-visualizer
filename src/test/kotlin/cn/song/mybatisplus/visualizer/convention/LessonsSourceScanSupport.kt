package cn.song.mybatisplus.visualizer.convention

import java.io.File

/**
 * LESSONS 源码扫描型守卫的**共用夹具**（批次 K1：L44 / L64 / L69 / L81 / L99 / L110）。
 *
 * ## 为什么单列成支持文件
 *
 * 六条守卫要的是同一套机械能力：定位仓库根、遍历 `src/main/kotlin`、把注释/字符串涂白、
 * 按大括号配平取函数体、逐行定位。抄六份等于同一件事维护六处（一处改漏就有一族守卫静默失准）。
 * 本文件**只提供「怎么读源码」，不含任何判定**——判定函数一律留在各个守卫类里，
 * 这样元守卫（`GuardSelfTestCoverageMetaGuardTest`）才能逐条登记并要求自证语料。
 * 因此本文件刻意不进 `GUARD_CLASSES`：文件名既不含 `Guard` 也不以 `SourceScanTest` 结尾，
 * 不落元守卫的文件名闭包；这里也没有 `*Offenders`/`*Sites`/`*Violations` 形状的函数。
 *
 * ## 涂白（[codeOnly]）的口径
 *
 * **一遍扫描**同时处理块注释、行注释、字符串（含 `"""` 原样串与字符字面量），被吃掉的字符一律
 * 换成空格、换行原样保留——于是「涂白后的文本」与原文**长度、行号、括号/大括号配平完全一致**：
 * 守卫既能按行报点，也能在涂白文本上做结构配平，不需要两套坐标。
 *
 * 为什么要涂白而不是直接搜原文：这些规则里被禁的形态，KDoc 里**几乎必然**被举例提到
 * （仓内 `MbgExampleCallResolver` 的 KDoc 就写着 `findFirst()` 为何不可靠、`ChooseDataSourceTakeover`
 * 的注释写着 `templatePresentation.setEnabled` 为何被平台点名）。不涂白就等于把「解释规则的文字」
 * 判成「违反规则的代码」——那种守卫只会被后来的人删掉。
 *
 * 零平台依赖（不 import 平台包，也不写出平台包名）：本族守卫按源码文本划桶，落 `testFast` 快桶。
 */
internal object LessonsSourceScan {

    /** 仓库根：从 `user.dir` 逐级上溯找 `src/main/kotlin`（与同包既有守卫同口径）。 */
    fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(8) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    /** `src/main/kotlin` 下全部 `.kt`（路径排序，读数可复现）。 */
    fun mainSources(): List<File> {
        val main = File(repoRoot(), "src/main/kotlin")
        check(main.isDirectory) { "src/main/kotlin 不存在：${main.absolutePath}" }
        return main.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .toList()
    }

    /** 显示用相对路径：`src/main/kotlin/cn/...`（断言消息里可直接跳文件）。 */
    fun display(file: File): String =
        file.relativeTo(repoRoot()).path.replace('\\', '/').let { if (it.startsWith("src/")) it else "src/main/kotlin/$it" }

    /** 全量扫描面：`(显示路径, 涂白后源码)`。判定一律吃这个形态，便于自证时换成合成样本。 */
    fun mainTexts(): List<Pair<String, String>> = mainSources().map { display(it) to codeOnly(it.readText()) }

    /** 涂白后的单文件文本（按显示路径取）。 */
    fun textOf(relPath: String): String = codeOnly(File(repoRoot(), relPath).readText())

    /**
     * 涂白：注释与字符串字面量内容换成空格，换行保留 ⇒ 长度与行号与原文一致。
     *
     * 单遍状态机（不是三段正则）——先剥字符串再剥注释会互相咬：`"http://x"` 里的 `//`
     * 会被当成行注释起点，而未闭合的注释里的一个引号会让后续整段文本被误判成字符串。
     */
    fun codeOnly(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        val n = src.length
        fun blank(from: Int, to: Int) {
            for (k in from until to) out.append(if (src[k] == '\n') '\n' else ' ')
        }
        while (i < n) {
            val c = src[i]
            when {
                // 块注释（含 KDoc）
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    val close = src.indexOf("*/", i + 2)
                    val end = if (close < 0) n else close + 2
                    blank(i, end)
                    i = end
                }
                // 行注释
                c == '/' && i + 1 < n && src[i + 1] == '/' -> {
                    val close = src.indexOf('\n', i)
                    val end = if (close < 0) n else close
                    blank(i, end)
                    i = end
                }
                // 原样串（"""…"""）：内部不转义，遇到下一个三引号为止
                src.startsWith("\"\"\"", i) -> {
                    val close = src.indexOf("\"\"\"", i + 3)
                    val end = if (close < 0) n else close + 3
                    blank(i, end)
                    i = end
                }
                // 普通字符串
                c == '"' -> {
                    var j = i + 1
                    while (j < n) {
                        val d = src[j]
                        if (d == '\\') {
                            j += 2
                            continue
                        }
                        if (d == '"' || d == '\n') {
                            j++
                            break
                        }
                        j++
                    }
                    blank(i, j)
                    i = j
                }
                // 字符字面量
                c == '\'' -> {
                    var j = i + 1
                    while (j < n) {
                        val d = src[j]
                        if (d == '\\') {
                            j += 2
                            continue
                        }
                        if (d == '\'' || d == '\n') {
                            j++
                            break
                        }
                        j++
                    }
                    blank(i, j)
                    i = j
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    /** 下标 → 行号（1 基）。涂白不改长度，故对涂白文本算出的行号就是原文行号。 */
    fun lineOf(text: String, index: Int): Int {
        if (index <= 0) return 1
        var line = 1
        var i = 0
        val end = minOf(index, text.length)
        while (i < end) {
            if (text[i] == '\n') line++
            i++
        }
        return line
    }

    /**
     * 括号配平：[src] 的 [start] 处应是 [open]，返回与之配对的 [close] 下标（含）；配不上返回 -1。
     *
     * 只跑在涂白文本上（字符串/注释已涂白），所以括号计数不会被字面量里的括号带偏。
     */
    fun balanced(src: String, start: Int, open: Char, close: Char): Int {
        if (start >= src.length || src[start] != open) return -1
        var depth = 0
        var i = start
        while (i < src.length) {
            when (src[i]) {
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    /** [from] 之后首个 `{` 起的配平区间（含两端的 `{`/`}`）；没有函数体返回 null。 */
    fun braceBodyFrom(src: String, from: Int): IntRange? {
        val open = src.indexOf('{', from)
        if (open < 0) return null
        val close = balanced(src, open, '{', '}')
        return if (close < 0) null else open..close
    }
}
