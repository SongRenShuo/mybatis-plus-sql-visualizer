package cn.song.mybatisplus.visualizer.convention

import java.io.File

/**
 * LESSONS convention \u5B88\u536B\u5171\u7528\u7684\u6E90\u7801\u626B\u63CF\u5939\u5177\u3002
 *
 * \u53EA\u505A\u6587\u672C\u5C42\u7684\u4E8B\uFF1A\u5B9A\u4F4D\u4ED3\u5E93\u3001\u8BFB\u6E90\u7801\u3001\u6D82\u767D\u6CE8\u91CA\u4E0E\u5B57\u7B26\u4E32\u3001\u914D\u5E73\u62EC\u53F7\u3001\u679A\u4E3E\u51FD\u6570\u4E0E\u8C03\u7528\u70B9\u3002
 * \u4E0D\u4F9D\u8D56\u5E73\u53F0 API\uFF0C\u56E0\u6B64\u5728\u6700\u5C0F\u6D4B\u8BD5\u6876\u91CC\u4E5F\u80FD\u8DD1\u3002
 *
 * \u5168\u90E8\u51FD\u6570\u7684\u5171\u540C\u7EA6\u5B9A\uFF1A\u8FD4\u56DE\u7684\u6587\u672C\u4E0E\u539F\u6587\u7B49\u957F\u3001\u884C\u53F7\u4E0D\u53D8\uFF0C\u8C03\u7528\u65B9\u53EF\u4EE5\u6309\u540C\u4E00\u504F\u79FB\u4E92\u67E5\u3002
 */
internal object LessonsSourceScan {

    /** \u4E00\u5904\u51FD\u6570\u58F0\u660E\uFF1A\u540D\u5B57\u3001\u58F0\u660E\u6240\u5728\u884C\uFF081 \u57FA\uFF09\u3001\u58F0\u660E\u8D77\u70B9\u3001\u4F53\u533A\u95F4\uFF08\u542B\u4E24\u7AEF\u82B1\u62EC\u53F7\uFF1B\u65E0\u4F53\u65F6\u9000\u5316\u4E3A\u58F0\u660E\u884C\uFF09\u3001\u4F53\u6587\u672C\u3002 */
    data class FnSite(
        val name: String,
        val line: Int,
        val declStart: Int,
        val bodyRange: IntRange,
        val body: String,
    )

    /** \u4ED3\u5E93\u6839\uFF1A\u4ECE user.dir \u9010\u7EA7\u4E0A\u6EAF\u627E src/main/kotlin\u3002 */
    fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile
        }
        error("\u627E\u4E0D\u5230\u4ED3\u5E93\u6839\uFF1A\u4ECE user.dir \u4E0A\u6EAF\u672A\u89C1 src/main/kotlin")
    }

    /** src/main/kotlin \u4E0B\u5168\u90E8 kt \u6587\u4EF6\uFF08\u8DEF\u5F84\u6392\u5E8F\uFF0C\u8BFB\u6570\u53EF\u590D\u73B0\uFF09\u3002 */
    fun mainSources(): List<File> {
        val main = File(repoRoot(), "src/main/kotlin")
        return main.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .toList()
    }

    /** \u663E\u793A\u7528\u76F8\u5BF9\u8DEF\u5F84\uFF08\u76F8\u5BF9\u4ED3\u5E93\u6839\uFF0C\u6B63\u659C\u6760\uFF09\u3002 */
    fun display(file: File): String = file.relativeTo(repoRoot()).path.replace('\\', '/')

    /** \u540C display\uFF0C\u7ED9\u626B\u63CF\u9762\u8D8A\u51FA src/main \u65F6\u7528\u3002 */
    fun relPath(file: File): String = display(file)

    /** \u4ED3\u5E93\u6839\u4E0B\u7684\u6587\u4EF6\uFF08\u6309\u76F8\u5BF9\u8DEF\u5F84\uFF09\uFF1B\u4E0D\u5B58\u5728\u8FD4\u56DE null\u3002 */
    fun repoFile(relPath: String): File? =
        File(repoRoot(), relPath.replace('/', File.separatorChar)).takeIf { it.isFile }

    /** \u5168\u91CF\u626B\u63CF\u9762\uFF1A(\u663E\u793A\u8DEF\u5F84, \u6D82\u767D\u540E\u6E90\u7801)\u3002 */
    fun mainTexts(): List<Pair<String, String>> = mainSources().map { display(it) to codeOnly(it.readText()) }

    /** \u5168\u91CF\u626B\u63CF\u9762\uFF1A(\u663E\u793A\u8DEF\u5F84, \u5265\u6CE8\u91CA\u4F46\u4FDD\u7559\u5B57\u7B26\u4E32\u7684\u6E90\u7801)\u2014\u2014\u7ED9\u300C\u88AB\u7981\u5F62\u6001\u5199\u5728\u5B57\u7B26\u4E32\u91CC\u300D\u7684\u5224\u636E\u7528\u3002 */
    fun mainTextsKeepingStrings(): List<Pair<String, String>> =
        mainSources().map { display(it) to commentFree(it.readText()) }

    /** \u6D82\u767D\u540E\u7684\u5355\u6587\u4EF6\u6587\u672C\u3002 */
    fun textOf(relPath: String): String =
        codeOnly(File(repoRoot(), relPath.replace('/', File.separatorChar)).readText())

    /** \u6D82\u767D\uFF1A\u6CE8\u91CA\u4E0E\u5B57\u7B26\u4E32\u5185\u5BB9\u6362\u6210\u7A7A\u683C\uFF0C\u6362\u884C\u4FDD\u7559\u3002 */
    fun codeOnly(src: String): String = scrub(src, blankStrings = true)

    /** \u53EA\u5265\u6CE8\u91CA\u3001\u4FDD\u7559\u5B57\u7B26\u4E32\u5185\u5BB9\uFF1B\u6362\u884C\u4FDD\u7559\u3002 */
    fun commentFree(src: String): String = scrub(src, blankStrings = false)

    private fun scrub(src: String, blankStrings: Boolean): String {
        val out = src.toCharArray()
        val n = src.length
        fun blank(from: Int, to: Int) {
            var k = from
            while (k < to && k < n) {
                if (out[k] != '\n') out[k] = ' '
                k++
            }
        }
        var i = 0
        while (i < n) {
            val c = src[i]
            when {
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    val close = src.indexOf("*/", i + 2)
                    val end = if (close < 0) n else close + 2
                    blank(i, end)
                    i = end
                }
                c == '/' && i + 1 < n && src[i + 1] == '/' -> {
                    val eol = src.indexOf('\n', i)
                    val end = if (eol < 0) n else eol
                    blank(i, end)
                    i = end
                }
                c == '"' && i + 2 < n && src[i + 1] == '"' && src[i + 2] == '"' -> {
                    val close = src.indexOf("\"\"\"", i + 3)
                    val end = if (close < 0) n else close + 3
                    if (blankStrings) blank(i + 3, if (end - 3 > i + 3) end - 3 else i + 3)
                    i = end
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < n) {
                        val d = src[j]
                        if (d == '\\') { j += 2; continue }
                        if (d == '"' || d == '\n') { j++; break }
                        j++
                    }
                    if (blankStrings) blank(i + 1, if (j - 1 > i + 1) j - 1 else i + 1)
                    i = j
                }
                c == '\'' -> {
                    var j = i + 1
                    while (j < n) {
                        val d = src[j]
                        if (d == '\\') { j += 2; continue }
                        if (d == '\'' || d == '\n') { j++; break }
                        j++
                    }
                    if (blankStrings) blank(i + 1, if (j - 1 > i + 1) j - 1 else i + 1)
                    i = j
                }
                else -> i++
            }
        }
        return String(out)
    }

    /** \u4E0B\u6807\u5230\u884C\u53F7\uFF081 \u57FA\uFF09\u3002 */
    fun lineOf(text: String, index: Int): Int {
        var line = 1
        val end = if (index > text.length) text.length else index
        for (k in 0 until end) if (text[k] == '\n') line++
        return line
    }

    /** \u4ECE start\uFF08\u8BE5\u5904\u5E94\u4E3A open\uFF09\u8D77\u914D\u5E73\uFF0C\u8FD4\u56DE\u914D\u5BF9\u4E0B\u6807\uFF1B\u914D\u4E0D\u4E0A\u8FD4\u56DE -1\u3002 */
    fun balanced(src: String, start: Int, open: Char, close: Char): Int {
        if (start < 0 || start >= src.length || src[start] != open) return -1
        var depth = 0
        var i = start
        while (i < src.length) {
            val c = src[i]
            when {
                c == '\\' -> { i += 2; continue }
                c == open -> depth++
                c == close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    /** from \u4E4B\u540E\u9996\u4E2A\u5DE6\u82B1\u62EC\u53F7\u8D77\u7684\u4F53\u533A\u95F4\uFF08\u542B\u4E24\u7AEF\uFF09\uFF1B\u6CA1\u6709\u4F53\u8FD4\u56DE null\u3002 */
    fun braceBodyFrom(src: String, from: Int): IntRange? {
        val open = src.indexOf('{', from)
        if (open < 0) return null
        val close = balanced(src, open, '{', '}')
        return if (close < 0) null else open..close
    }

    /**
     * 枚举函数声明（含嵌套与局部函数）。
     *
     * 三条口径（2026-11-30 修，此前三种形态都会把「函数体」判错，导致下游 `enclosingFn` 一律返回
     * `<顶层>` 或只认到声明行）：
     *
     *  1. **名字取接收者之后的那个标识符**：`fun Foo.bar()` 的名字是 `bar`（扩展函数），不是接收者
     *     `Foo`——否则「按名字找函数」的判据（如 `renderSql` / `createTempPsiFile`）整体找不到目标。
     *  2. **体起点跳过返回类型**：`fun fail(...): Nothing? { … }` 的 `{` 在返回类型之后，签名里
     *     可能还有 `Map<String, () -> Unit>` 这种带括号/尖括号/花括号的类型——扫到**深度 0** 的
     *     `{` 才是体，`=` 才是表达式体（深度 0 的 `=` 出现在默认参数值里的情况已被参数括号吃掉）。
     *  3. **表达式体**（`fun x() = expr`）的体从声明行延伸到表达式结束：连续行按「下一行缩进不深于
     *     声明行即结束」判定，空行也结束。此前一律只取声明行，`fun x(): Boolean = runCatching { … }`
     *     这种形态的体内一个令牌都看不见。
     *
     * 无体形态（接口/抽象成员 `fun foo(): Int`）仍是「声明行到行尾」——`None` 分支与旧行为一致。
     */
    fun fnSites(src: String): List<FnSite> {
        val out = ArrayList<FnSite>()
        for (m in FN_DECL.findAll(src)) {
            val name = m.groupValues[1].trim { it == '\u0060' }
            val paren = src.indexOf('(', m.range.first)
            val declLine = lineOf(src, m.range.first)
            if (paren < 0) {
                out += FnSite(name, declLine, m.range.first, m.range.first..m.range.last, m.value)
                continue
            }
            val closeParen = balanced(src, paren, '(', ')')
            if (closeParen < 0) continue
            when (val start = bodyStartAfterSignature(src, closeParen + 1, declIndentOf(src, m.range.first))) {
                is BodyStart.Block -> {
                    val closeBody = balanced(src, start.open, '{', '}')
                    if (closeBody < 0) continue
                    out += FnSite(
                        name, declLine, m.range.first,
                        start.open..closeBody, src.substring(start.open, closeBody + 1),
                    )
                }
                is BodyStart.Expr -> {
                    val end = expressionBodyEnd(src, start.eq, declIndentOf(src, m.range.first))
                    out += FnSite(
                        name, declLine, m.range.first,
                        m.range.first..end, src.substring(m.range.first, end + 1),
                    )
                }
                BodyStart.None -> {
                    val eolRaw = src.indexOf('\n', m.range.first)
                    val eol = if (eolRaw < 0) src.length - 1 else eolRaw
                    out += FnSite(
                        name, declLine, m.range.first,
                        m.range.first..eol, src.substring(m.range.first, eol + 1),
                    )
                }
            }
        }
        return out
    }

    /** 签名之后的体起点（块体 `{` / 表达式体 `=` / 无体）。 */
    private sealed interface BodyStart {
        data class Block(val open: Int) : BodyStart
        data class Expr(val eq: Int) : BodyStart
        data object None : BodyStart
    }

    /**
     * 声明行的缩进列数（续行/表达式体结束判定的基准）。
     *
     * 注意 [declStart] 是**行首**（`FN_DECL` 的 `^[ \t]*` 把缩进一起吃了），所以这里数的是整行的
     * 前导空白，不能拿 `declStart` 当上界——那样恒为 0，表达式体就会一路吞到下一个零缩进行。
     */
    private fun declIndentOf(src: String, declStart: Int): Int {
        val lineStart = src.lastIndexOf('\n', declStart - 1) + 1
        var i = lineStart
        while (i < src.length && (src[i] == ' ' || src[i] == '\t')) i++
        return i - lineStart
    }

    /**
     * 从参数表闭合括号之后找体起点：深度 0 的 `{` 是块体、`=` 是表达式体；遇到「下一非空行缩进不深于
     * 声明行」的新行说明本声明没有体（接口/抽象成员），返回 [BodyStart.None]。
     */
    private fun bodyStartAfterSignature(src: String, from: Int, declIndent: Int): BodyStart {
        var depth = 0
        var i = from
        while (i < src.length) {
            when (src[i]) {
                '<', '(', '[' -> depth++
                '>', ')', ']' -> if (depth > 0) depth--
                '{' -> if (depth == 0) return BodyStart.Block(i)
                '=' -> if (depth == 0) return BodyStart.Expr(i)
                '\n' -> if (depth == 0) {
                    val next = nextNonBlankLineIndent(src, i + 1)
                    if (next != null && next <= declIndent) return BodyStart.None
                }
            }
            i++
        }
        return BodyStart.None
    }

    /** [from] 之后首个非空行的缩进；没有非空行返回 null。 */
    private fun nextNonBlankLineIndent(src: String, from: Int): Int? {
        var lineStart = from
        while (lineStart < src.length) {
            var i = lineStart
            while (i < src.length && (src[i] == ' ' || src[i] == '\t')) i++
            if (i < src.length && src[i] != '\n' && src[i] != '\r') return i - lineStart
            val eol = src.indexOf('\n', lineStart)
            if (eol < 0) return null
            lineStart = eol + 1
        }
        return null
    }

    /**
     * 表达式体的结束下标：从 `=` 起按括号深度扫，深度 0 的换行处看下一非空行缩进——不深于声明行即结束。
     */
    private fun expressionBodyEnd(src: String, eqAt: Int, declIndent: Int): Int {
        var depth = 0
        var i = eqAt + 1
        while (i < src.length) {
            when (src[i]) {
                '\\' -> { i += 2; continue }
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (depth > 0) depth--
                '\n' -> if (depth == 0) {
                    val next = nextNonBlankLineIndent(src, i + 1)
                    if (next == null || next <= declIndent) return (i - 1).coerceAtLeast(eqAt)
                }
            }
            i++
        }
        return src.length - 1
    }

    /** index \u5904\u6700\u5185\u5C42\u51FD\u6570\uFF1B\u4E0D\u5728\u4EFB\u4F55\u51FD\u6570\u91CC\u8FD4\u56DE null\u3002 */
    fun enclosingFn(fns: List<FnSite>, index: Int): FnSite? = enclosingFns(fns, index).firstOrNull()

    /**
     * index 处**全部**外层函数，由内到外（局部函数 → 所属函数 → 外层函数）。
     *
     * `enclosingFn` 只给最内层，够用于「这句话在哪个函数里」；但「谁有权写这个字段」这类判据必须看
     * 整条链：`createTempPsiFile` 里的局部 `fun fail(stage) { lastTempFileFailure = … }` 的最内层是
     * `fail`，而写权属于包着它的那个入口。
     */
    fun enclosingFns(fns: List<FnSite>, index: Int): List<FnSite> =
        fns.filter { index in it.bodyRange }.sortedBy { it.bodyRange.last - it.bodyRange.first }

    /**
     * 字符串字面量清单：`(内容起点下标, 内容文本)`；普通串、三引号串、字符字面量都收，转义按 `\x` 跳过。
     *
     * 为什么不用正则：`\"((?:[^\"\\]|\\.)*)\"` 这种「交替 + 星号」在大文件上会灾难性回溯（实测整个
     * `src/main/kotlin` 的一个文件就把栈打爆成 `StackOverflowError`）。这里用一次线性扫描，
     * 代价 O(n)。配 [commentFree] 用（注释已剥、字符串还在）就是「按字面量判」的扫描面。
     */
    fun stringLiterals(src: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var i = 0
        while (i < src.length) {
            if (src.startsWith("\"\"\"", i)) {
                val close = src.indexOf("\"\"\"", i + 3)
                val end = if (close < 0) src.length else close
                out += (i + 3) to src.substring(i + 3, end)
                i = if (close < 0) src.length else close + 3
            } else if (src[i] == '"' || src[i] == '\'') {
                val quote = src[i]
                var j = i + 1
                while (j < src.length) {
                    val c = src[j]
                    if (c == '\\') { j += 2; continue }
                    if (c == quote || c == '\n') break
                    j++
                }
                if (quote == '"') out += (i + 1) to src.substring(i + 1, minOf(j, src.length))
                i = j + 1
            } else {
                i++
            }
        }
        return out
    }

    /** callee \u7684\u8C03\u7528\u70B9\uFF08\u8BCD\u8FB9\u754C\u5339\u914D\uFF0C\u542B Xxx.callee( \u5F62\u6001\uFF09\u3002 */
    fun callSitesOf(src: String, callee: String): List<Int> =
        Regex("\\b" + Regex.escape(callee) + "\\s*\\(").findAll(src).map { it.range.first }.toList()

    /** openParen\uFF08\u6216\u5176\u540E\u9996\u4E2A\u5DE6\u62EC\u53F7\uFF09\u5BF9\u5E94\u7684\u5B9E\u53C2\u6587\u672C\uFF08\u542B\u4E24\u4FA7\u62EC\u53F7\uFF09\uFF1B\u914D\u4E0D\u4E0A\u8FD4\u56DE\u7A7A\u4E32\u3002 */
    fun callArgs(src: String, openParen: Int): String {
        val paren = if (src.getOrNull(openParen) == '(') openParen else src.indexOf('(', openParen)
        if (paren < 0) return ""
        val close = balanced(src, paren, '(', ')')
        return if (close < 0) "" else src.substring(paren, close + 1)
    }

    /** \u9876\u5C42 when \u7684\u5206\u652F\u4F53\u6E05\u5355\uFF08\u6309\u6DF1\u5EA6 0 \u7684\u7BAD\u5934\u5207\u5206\uFF09\u3002 */
    fun whenBranchBodies(src: String, whenKeywordStart: Int): List<String> =
        whenBranchRanges(src, whenKeywordStart).map { src.substring(it.first, it.last + 1) }

    /**
     * 顶层 `when` 的分支体**绝对下标区间**（由内到外：`->` 之后到下一个深度 0 的 `->` 之前）。
     *
     * 与 [whenBranchBodies] 同一份切分，只是带上位置——「同一分支里还喂了谁」这类判据必须按分支取域：
     * 同一个函数里别的分支复用同名变量（`val base = …` 在四个分支里各有一份）时，按整个函数体取域会把
     * 无关分支的实参算到本分支头上（2026-11-30 实测：`renderSql` 的 XML 分支判风险用 `base`，而「旧文本」
     * 分支也把另一个 `base` 喂给 `showSql`，于是正确写法被误判成「取了回填后产物」）。
     */
    fun whenBranchRanges(src: String, whenKeywordStart: Int): List<IntRange> {
        val open = src.indexOf('{', whenKeywordStart)
        if (open < 0) return emptyList()
        val close = balanced(src, open, '{', '}')
        if (close < 0) return emptyList()
        val inner = src.substring(open + 1, close)
        val cuts = ArrayList<Int>()
        var depth = 0
        var i = 0
        while (i < inner.length) {
            when (inner[i]) {
                '{', '(', '[' -> depth++
                '}', ')', ']' -> depth--
                '-' -> if (depth == 0 && i + 1 < inner.length && inner[i + 1] == '>') {
                    cuts += i
                    i++
                }
            }
            i++
        }
        if (cuts.isEmpty()) return emptyList()
        return cuts.mapIndexed { idx, cut ->
            val from = open + 1 + cut + 2
            val to = open + (if (idx + 1 < cuts.size) cuts[idx + 1] else inner.length)
            if (to <= from) from until from else from..to
        }
    }

    /**
     * 函数声明（`fun` + 可选类型参数 + 可选**接收者** + 名字）。
     *
     * 接收者段（`Foo.` / `Foo<T>.` / `a.b.C.`）是刻意不捕获的：扩展函数的名字是最后那个标识符
     * （`internal fun SqlPreviewPanel.renderSql()` 的名字是 `renderSql`）。此前只捕获 `fun` 之后第一个
     * 标识符，扩展函数一律被命名成接收者名，按名字找函数的判据整条落空。
     */
    private val FN_DECL = Regex(
        "(?m)^[ \\t]*(?:(?:private|internal|public|protected|override|suspend|inline|operator|open|abstract|final|tailrec|external|infix|const)\\s+)*fun\\s+(?:<[^>\\n]*>\\s*)?" +
            "(?:[A-Za-z_][A-Za-z0-9_]*(?:\\s*<[^>\\n]*>)?\\s*\\.\\s*)*" +
            "(\\u0060[^\\u0060\\n]+\\u0060|[A-Za-z_][A-Za-z0-9_]*)",
    )

    /** 自证语料：fnSites 夹具退化（名字/体区间解析失真）时，下游守卫会静默空绿，这里最小样本钉住解析面。 */
    fun testFnSitesSelfTest() {
        val sites = fnSites("fun alpha() { return 1 }\nfun beta() {}\n")
        check(sites.map { it.name } == listOf("alpha", "beta")) { "实得：${sites.map { it.name }}" }
    }
}
