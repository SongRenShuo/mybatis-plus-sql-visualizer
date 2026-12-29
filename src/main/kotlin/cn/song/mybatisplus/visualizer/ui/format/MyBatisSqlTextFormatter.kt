package cn.song.mybatisplus.visualizer.ui.format

import cn.song.mybatisplus.visualizer.ui.highlight.SqlFormatter
import cn.song.mybatisplus.visualizer.xml.SecureXml
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * MyBatis 源码 SQL 文本格式化器（FR-0068）：语句体文本 → 重排文本，供「就地格式化」写回。
 *
 * 与 [SqlFormatter]（预览侧）的分工：本类只负责 **MyBatis 动态标签骨架保持**——
 * `<if>/<foreach>/<where>/<trim>/<set>/<choose>/<bind>` 等标签行原样保留（含属性与相对顺序），
 * 只重排标签**之间**与标签**内部**的 SQL 文本段（走既有 [SqlFormatter.format] 内核，
 * `#{}`/`${}` 占位原子段保护随内核生效——`${}` 内空白经原文切片修复后逐字节保留）。
 *
 * ## 红线（`docs/调研报告/20261229-1816-MyBatis解析层空白安全边界-调研报告.md` §5，全实测证据）
 *
 * - **R1/L-1**：`${…}` 内部空白逐字节原样——格式化前后 `${}` 占位符原文序列一致（[placeholdersOf]），
 *   不一致即拒绝写回（[safetyCheck] 拦截）；
 * - **R2/L-11**：`<where>`/`<trim prefixOverrides>` 内容**首个 `AND`/`OR` 与其后第一个空白字符**
 *   保持原形态——`WhereSqlNode.prefixList` 硬编码 8 项 `AND␠/AND\n/AND\r/AND\t`，删空（B5）或
 *   改形态都可能不命中；`<trim>` 的 overrides 是用户写的、无换行兜底（B11）；实现：这类段内
 *   首个 `AND`/`OR` 与下一 token 的间距原样带出（[protectWhereAnd]）；
 * - **R3/K3**：`<set>`/`<trim suffixOverrides>` 内**逗号只能在行尾**——检测到 leading-comma 风格
 *   （`,` 在行首）的段**整段不重排**（B10 实测：leading-comma 让 `endsWith(",")` 判定失败）；
 * - **R4/L-6**：`<script>` 精确 `startsWith("<script>")`（多一个空格整段漏进 SQL）——本类不处理
 *   `<script>` 外壳（action 层负责，见 [FormatSourceSqlAction]），但对外壳形态提供校验（[scriptShellIssue]）；
 * - **R5/K9**：不产生跨 SqlNode 边界的 token 拆分——文本段内 token 不跨段是输入保证（MyBatis 侧
 *   语义），本类的安全闸门（[safetyCheck]）用占位符序列 + 折叠空白 SQL 对比兜底。
 *
 * ## 安全闸门（调研报告 §6.2，用户拍板采纳）
 *
 * [safetyCheck]：格式化前后各解析一遍（XML 动态形态），比较四元指纹——
 * ① 占位符原文序列（`#{}`/`${}` 内容逐字节，兜 R1/L-1/L-2）；
 * ② 动态标签骨架（元素名+属性名值对+父子路径，文档序，兜 L-5）；
 * ③ 归一化 SQL（折叠空白后的非占位文本，等价于报告的「折叠指纹」，忽略允许动的空白）；
 * ④ `<where>`/`<set>`/`<trim>` 的 overrides 命中长度（用仓内 [cn.song.mybatisplus.visualizer.xml.TrimSqlNode]
 *    同构逻辑，兜 K3/K4/K5）。
 * 任一不一致 → 放弃写回（action 层不落任何字符）。
 *
 * 纯函数（无 PSI / 无平台依赖），输入即语句体原文，输出即写回文本；缩进基线由调用方
 * （action 层）负责——本类产出「0 基线」文本，调用方再统一加行首缩进。
 */
object MyBatisSqlTextFormatter {

    /** MyBatis 动态 SQL 标签集合（对齐 XmlScriptBuilder 分派面 + trim 族 + bind）。 */
    private val DYNAMIC_TAGS = setOf(
        "if", "foreach", "where", "set", "trim", "choose", "when", "otherwise", "bind",
    )

    /** prefixOverrides 语义标签（内容首部 overrides 匹配敏感——R2/L-12）。 */
    private val PREFIX_OVERRIDE_TAGS = setOf("where", "trim")

    /** suffixOverrides 语义标签（内容尾部逗号匹配敏感——R3/K3）。 */
    private val SUFFIX_OVERRIDE_TAGS = setOf("set", "trim")

    /**
     * 格式化语句体文本。
     *
     * @param text 语句体原文（XML 语句体 / 注解 `<script>` 内文本，实体已按原样保留）
     * @return 重排后文本（0 缩进基线；空文本原样返回）
     */
    fun format(text: String): String {
        if (text.isBlank()) return text
        // 语句体在源码里天然整体内移一层（XML 语句体缩进）——先剥公共缩进，产出真正的 0 基线文本，
        // 外层缩进由调用方统一加回；否则段内缩进会与调用方缩进叠加成双倍
        val normalized = dedent(text)
        // 不含 `<` 的纯文本 → 整段走内核（最常见形态零 DOM 开销）
        if (!normalized.contains('<')) return SqlFormatter.format(normalized).trim()
        // 含 `<` 但不是动态块（如 `a < b` 的比较谓词）→ 解析失败回落，不猜
        val wrapped = wrap(normalized)
        val document = runCatching { SecureXml.parse(wrapped) }.getOrNull() ?: return fallback(normalized)
        val root = document.documentElement ?: return fallback(normalized)
        // 标签原文提取的基准：包装文本与原文本的偏移恒定（前缀长度），解析成功后按偏移映射
        val sourceStart = wrapped.indexOf(normalized)
        anchorSourceOffsets(document, wrapped, sourceStart)
        sbSource.set(document to wrapped)
        try {
            val sb = StringBuilder(normalized.length + 64)
            appendNode(root, sb, FormatContext())
            val result = sb.toString().trim()
            if (result.isEmpty()) return fallback(normalized)
            // 安全闸门：指纹不一致 → 放弃（返回**剥公共缩进后的原文**，绝不静默改语义）。
            // 必须 trim：调用方按 `dedent(body).trim()` 做「已是最简」判定，返回未 trim 的
            // 文本会被判成「有变化」→ 产生只有空白变化的假写回，且每次再格式化都多一行空行
            // （真机红线反例 `<where>AND(...)` 实测：写回后空行无限增长、不幂等）
            if (!safetyCheck(normalized, result)) return normalized.trim()
            return result
        } finally {
            sbSource.remove()
        }
    }

    private fun fallback(text: String): String = SqlFormatter.format(text).trim()

    /**
     * 剥掉**公共缩进**（所有非空行的最小前导空白）：让 [format] 的输入输出都以 0 列为基线。
     * 调用方（action 层）负责把外层缩进加回；「已是最简形态」判定也按本函数的形态比。
     */
    internal fun dedent(text: String): String {
        val lines = text.lines()
        val base = lines.filter { it.isNotBlank() }
            .map { line -> line.takeWhile { it == ' ' || it == '\t' }.length }
            .minOrNull() ?: return text
        if (base == 0) return text
        return lines.joinToString("\n") { line -> line.drop(minOf(base, line.length)) }
    }

    /**
     * 包一层根元素供 DOM 解析：语句体本身可能是片段（多个文本段 + 多个动态标签并列），
     * XML 要求单根。包装标签用不会与 MyBatis 标签撞名的占位名（**根标签必须自带闭合 `>`**，
     * 否则首段文本会被解析器并入标签名 → 全部回落）；解析后只取其子节点。
     */
    private fun wrap(text: String): String = "<__mpsv_fmt__>$text</__mpsv_fmt__>"

    // ------------------------------------------------------------------
    // 标签原文提取（骨架逐字节保持的元数据）
    // ------------------------------------------------------------------

    /** 元素源起点（`<` 偏移，锚在包装文本坐标系）的 UserData 键。 */
    private const val KEY_SOURCE_START = "mpsv.fmt.sourceStart"

    /** 当前格式化会话的（Document → 源文本）绑定；线程内会话，[format] 入口/出口配对。 */
    private val sbSource = ThreadLocal<Pair<Document, String>?>()

    private fun sourceText(doc: Document): String? = sbSource.get()?.takeIf { it.first === doc }?.second

    /**
     * 按文本扫描锚定每个元素的 `<` 源偏移：顺序走一遍包装文本，
     * 每个 `<name`（非 `</`、非 `<!--`、非 `<?`）按文档序对应一个元素起始；
     * DOM 元素按 `documentElement` 深度优先遍历也是文档序——两边按序配对写 UserData。
     * （不做字符级 XML 语法重建，只认「标签开符」；合法性已由 [SecureXml] 校验。）
     */
    private fun anchorSourceOffsets(document: Document, source: String, offsetInSource: Int) {
        val order = mutableListOf<Element>()
        // 根元素（__mpsv_fmt__ 包装层）也是文档序里第一个「标签开符」，必须一并入列配对
        collectElements(document, order)
        var i = 0
        for (element in order) {
            // 从上一个锚点向后找下一个「标签开符」（跳过结束标签/注释/CDATA/PI）
            while (i < source.length) {
                if (source[i] == '<' && i + 1 < source.length) {
                    val next = source[i + 1]
                    val isStartTag = next != '/' && next != '!' && next != '?'
                    if (isStartTag) {
                        element.setUserData(KEY_SOURCE_START, i, null)
                        i += 1
                        break
                    }
                }
                i++
            }
            if (i >= source.length) break
        }
        // offsetInSource 仅用于校验包装前缀恒定（防御性；当前 wrap 实现前缀固定）
        check(offsetInSource >= 0)
    }

    /** 文档序深度优先收集全部元素（含根与嵌套；Document 节点本身不是元素不入列）。 */
    private fun collectElements(node: Node, out: MutableList<Element>) {
        if (node is Element) out += node
        val children = node.childNodes
        for (i in 0 until children.length) {
            collectElements(children.item(i), out)
        }
    }

    // ------------------------------------------------------------------
    // 展开（文本段重排 + 骨架保持），带上下文红线
    // ------------------------------------------------------------------

    /** 展开上下文：当前所在动态标签的 overrides 敏感面（R2/R3 的作用域）。 */
    private class FormatContext {
        /** 是否处于 `<where>`/`<trim prefixOverrides>` 内（首个 AND/OR 边界敏感）。 */
        var prefixSensitive = false
        /** 是否处于 `<set>`/`<trim suffixOverrides>` 内（逗号行尾敏感）。 */
        var suffixSensitive = false
        /** prefix 敏感域内「首个 AND/OR 已处理」标记（只护首个）。 */
        var leadingAndOrSeen = false
    }

    /** 递归展开：动态元素行原样保留；文本段走内核；混合时按行缩进拼接。 */
    private fun appendNode(node: Node, sb: StringBuilder, ctx: FormatContext) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when {
                // TEXT_NODE / CDATA_SECTION_NODE 是 Short 常量，按 nodeType 判定（不能用 `is` 比较常量）
                child.nodeType == Node.TEXT_NODE || child.nodeType == Node.CDATA_SECTION_NODE ->
                    appendText(child.nodeValue.orEmpty(), sb, ctx)
                child is Element -> appendElement(child, sb, ctx)
                else -> Unit // 注释/处理指令：语句体内不出现，不重排不丢弃（保持域外）
            }
        }
    }

    /** 动态标签行：起始标签原文 + 递归内部 + 结束标签原文，骨架逐字节保留。 */
    private fun appendElement(element: Element, sb: StringBuilder, parentCtx: FormatContext) {
        if (element.tagName !in DYNAMIC_TAGS) {
            // 非动态标签（用户自定义/未知）：骨架原样保留（不猜语义）
            appendRaw(element, sb, parentCtx)
            return
        }
        newlineIfNeeded(sb)
        sb.append(startTagSource(element))
        // R2/R3 作用域进入：overrides 敏感面只对**直接内容**生效（嵌套标签重置为自身敏感面）
        val ctx = FormatContext()
        ctx.prefixSensitive = (element.tagName == "where" || element.tagName == "trim") && hasPrefixOverrides(element)
        ctx.suffixSensitive = element.tagName == "set" || element.tagName == "trim"
        val inner = StringBuilder()
        appendNode(element, inner, ctx)
        val innerText = inner.toString()
        if (innerText.isNotEmpty()) {
            sb.append(innerText)
            if (!innerText.endsWith("\n")) sb.append('\n')
        }
        appendIndentOf(element, sb)
        sb.append("</").append(element.tagName).append('>')
        sb.append('\n')
    }

    /** `<trim>` 是否带 prefixOverrides（带 → 内容首部 AND/OR 边界敏感；不带 → 只有 suffix 面敏感）。 */
    private fun hasPrefixOverrides(element: Element): Boolean =
        if (element.tagName == "where") true
        else element.getAttribute("prefixOverrides").isNotBlank()

    /** 未知标签：起始到结束整段原文保留（DOM 不保原文，按属性重建对齐常用形态）。 */
    private fun appendRaw(element: Element, sb: StringBuilder, ctx: FormatContext) {
        newlineIfNeeded(sb)
        sb.append(startTagSource(element))
        val inner = StringBuilder()
        appendNode(element, inner, ctx)
        if (inner.isNotEmpty()) {
            sb.append(inner)
            if (!inner.endsWith("\n")) sb.append('\n')
            appendIndentOf(element, sb)
        }
        sb.append("</").append(element.tagName).append('>')
        sb.append('\n')
    }

    /**
     * 起始标签**原文提取**（不走 DOM 重建）：DOM 不保留属性间空白/引号形态，
     * 重建会改写用户源码（如 `collection='userIds'` 单引号 → 双引号、属性间空白归一），
     * 违反「骨架逐字节保留」红线。改为按原文本扫描：从该元素的源起点向后找闭合 `>`
     *（引号域内的 `>` 不算——MyBatis `test="a > b"` 合法且常见），返回原文切片。
     * 扫描只在已通过 [SecureXml] 合法性校验的文本上进行，必能找到闭合（否则解析已失败回落）。
     */
    private fun startTagSource(element: Element): String {
        val source = element.ownerDocument?.let { sourceText(it) } ?: return rebuild(element)
        val start = element.getUserData(KEY_SOURCE_START) as? Int ?: return rebuild(element)
        val end = scanTagEnd(source, start) ?: return rebuild(element)
        return source.substring(start, end)
    }

    /** DOM 重建兜底（仅当原文提取元数据缺失时；正常路径不达）。 */
    private fun rebuild(element: Element): String {
        val sb = StringBuilder("<").append(element.tagName)
        val attrs = element.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            sb.append(' ').append(attr.nodeName).append("=\"").append(escapeAttr(attr.nodeValue.orEmpty())).append('"')
        }
        sb.append('>')
        return sb.toString()
    }

    /**
     * 从 `start`（指向 `<`）扫描到本起始标记的闭合 `>` 之后：
     * 引号域（`'`/`"`）内的字符不参与判定——属性值里的 `>`（`test="a > b"`）不提前闭合。
     */
    private fun scanTagEnd(source: String, start: Int): Int? {
        var i = start
        var quote: Char? = null
        while (i < source.length) {
            val c = source[i]
            val q = quote
            when {
                q != null -> if (c == q) quote = null
                c == '\'' || c == '"' -> quote = c
                c == '>' -> return i + 1
            }
            i++
        }
        return null
    }

    private fun escapeAttr(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace("\"", "&quot;")
        .replace("\n", "&#10;")
        .replace("\r", "&#13;")
        .replace("\t", "&#9;")

    // ------------------------------------------------------------------
    // 文本段重排（红线 R2/R3 的落点）
    // ------------------------------------------------------------------

    /**
     * 文本段：走 [SqlFormatter.format] 内核并按段首行缩进对齐（基线取原段首行缩进）。
     *
     * 红线落点：
     * - **R3**：suffix 敏感域（`<set>`/`<trim suffixOverrides>`）内检测 leading-comma
     *   （`,` 位于行首非空白）→ **整段原样保留**（B10：leading-comma 让 `endsWith(",")` 失配，
     *   重排后逗号仍删不掉且排版已变，风险大于收益）；
     * - **R2**：prefix 敏感域且本段是域内**首个**非空段、原文以 `AND`/`OR` 开头 → 保留 `AND`/`OR`
     *   与下一 token 之间的**原文空白形态**（B1-B5/B11：`AND␠/AND\n/AND\r/AND\t` 才命中）——
     *   实现为「该空白原样插回内核产物的对应位置」（内核会把它压成单空格，需手工还原）。
     */
    private fun appendText(text: String, sb: StringBuilder, ctx: FormatContext) {
        if (text.isBlank()) {
            // 空白段只保留一个换行语义（排版域），不累积空行
            return
        }
        val indent = text.lineSequence().firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' }?.length ?: 0
        val trimmed = text.trim()

        // R3：suffix 敏感域 + leading-comma → 整段不重排（原样带出，仅剥段间空行）
        if (ctx.suffixSensitive && hasLeadingComma(trimmed)) {
            emitRawLines(trimmed, indent, sb)
            return
        }

        // R2：prefix 敏感域首段的 AND/OR 边界空白形态
        val whereBoundary = if (ctx.prefixSensitive && !ctx.leadingAndOrSeen) {
            val m = Regex("^(AND|OR)(\\s)", RegexOption.IGNORE_CASE).find(trimmed)
            if (m != null) {
                ctx.leadingAndOrSeen = true
                m.groupValues[2] // 原文空白字符（␠/\n/\r/\t）
            } else null
        } else null

        val formatted = SqlFormatter.format(trimmed).trim()
        if (formatted.isEmpty()) return
        newlineIfNeeded(sb)
        if (whereBoundary != null) {
            // 重建 AND/OR + 原空白 + 余下内容：内核产物里首个换行/空格形态可能被归一，
            // 按原文空白字符切回（`AND` 后跟原文空白再跟内核对余文的产物）
            emitWithWhereBoundary(trimmed, whereBoundary, indent, sb)
        } else {
            formatted.lineSequence().forEachIndexed { index, line ->
                if (index > 0) sb.append('\n')
                if (line.isEmpty()) return@forEachIndexed
                repeat(indent) { sb.append(' ') }
                sb.append(line)
            }
        }
        sb.append('\n')
    }

    /** leading-comma 判定：任一行剥去缩进后以 `,` 开头（B10 形态）。 */
    private fun hasLeadingComma(text: String): Boolean =
        text.lineSequence().drop(1).any { line -> line.trimStart().startsWith(',') }

    /** 整段原样带出（R3 fallback；不重排、只按原文行输出，剥段间空行）。[indentWidth] = 段首行缩进列数。 */
    private fun emitRawLines(text: String, indentWidth: Int, sb: StringBuilder) {
        newlineIfNeeded(sb)
        text.lineSequence().forEachIndexed { index, line ->
            if (index > 0) sb.append('\n')
            if (line.isBlank()) return@forEachIndexed
            repeat(indentWidth) { sb.append(' ') }
            sb.append(line)
        }
        sb.append('\n')
    }

    /**
     * R2 落点：`AND|OR + 原文空白 + 余文` 三段拼回。余文重排仍走内核（对 `AND` 后的余文
     * 整体 `SqlFormatter.format`），`AND` 与余文首 token 之间插入**原文空白字符**——
     * 保住 `WhereSqlNode` 的 8 项硬编码匹配（B1-B5）与 `<trim>` 用户 overrides（B11）。
     */
    private fun emitWithWhereBoundary(trimmed: String, boundaryWs: String, indentWidth: Int, sb: StringBuilder) {
        val m = Regex("^(AND|OR)(\\s)(.*)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(trimmed) ?: return
        val lead = m.groupValues[1]
        val rest = m.groupValues[3]
        val restFormatted = if (rest.isBlank()) "" else SqlFormatter.format(rest).trim()
        repeat(indentWidth) { sb.append(' ') }
        sb.append(lead)
        sb.append(boundaryWs)
        if (restFormatted.isNotEmpty()) {
            // boundaryWs 为空格时同行续排；为 \n/\r/\t 时按行接（\n 后直接余文行）
            if (boundaryWs == "\n") {
                val pad = " ".repeat(indentWidth + 2)
                sb.append(restFormatted.lineSequence().joinToString("\n") { line -> if (line.isEmpty()) line else pad + line })
            } else {
                sb.append(restFormatted)
            }
        }
    }

    private fun newlineIfNeeded(sb: StringBuilder) {
        if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
    }

    /** 元素在结果里的缩进：按 DOM 层级不好还原原文缩进——动态标签行顶格，内部文本段自带段首缩进。 */
    private fun appendIndentOf(@Suppress("UNUSED_PARAMETER") element: Element, sb: StringBuilder) {
        // 顶格口径：动态标签与闭合标签不追加缩进；文本段缩进由 appendText 按原文段首行带出
    }

    // ------------------------------------------------------------------
    // 安全闸门（调研报告 §6.2；指纹不一致 → 放弃写回）
    // ------------------------------------------------------------------

    /**
     * 格式化前后结构指纹对比：① 占位符原文序列 ② 动态标签骨架 ③ 折叠空白 SQL ④ overrides 命中长度。
     * 解析失败（动态形态回落纯文本后解析不出骨架）按纯文本口径只比 ①③④。
     */
    private fun safetyCheck(before: String, after: String): Boolean {
        // ① 占位符原文序列（含 `${}`/`#{}` 内容逐字节——R1/L-1/L-2 的机器兜底）
        if (placeholdersOf(before) != placeholdersOf(after)) return false
        // ③ 折叠空白 SQL（占位符摘除后折叠；允许动的空白全部归一，只看 token 序列）
        if (collapsedSql(before) != collapsedSql(after)) return false
        // ②④ 动态骨架 + overrides：双方都能解析出骨架时才比（纯文本形态跳过）
        val beforeSkeleton = skeletonOf(before) ?: return true
        val afterSkeleton = skeletonOf(after) ?: return false
        if (beforeSkeleton != afterSkeleton) return false
        // ④ overrides 命中长度（用仓内 TrimSqlNode 同构的 applyPrefix/applySuffix 语义）
        if (overrideMetrics(before) != overrideMetrics(after)) return false
        return true
    }

    /** 占位符原文序列：`#{…}`/`${…}` 内容逐字节抽出（与 MyBatis GenericTokenParser 同词法：第一个未转义 `}` 闭合、`\\` 转义跳过）。 */
    internal fun placeholdersOf(text: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            val two = if (i + 1 < text.length) text.substring(i, i + 2) else ""
            if (two == "#{" || two == "\${") {
                if (i > 0 && text[i - 1] == '\\') { i += 2; continue } // 转义：跳过（L-10）
                val close = text.indexOf('}', i + 2)
                if (close == -1) break // 未闭合：MyBatis 原样保留，不视作占位符
                out += text.substring(i + 2, close)
                i = close + 1
            } else {
                i++
            }
        }
        return out
    }

    /**
     * 折叠指纹：占位符替换为 `\u0000` 哨兵后把空白 run 折叠成单空格、整串大写化
     * （忽略允许动的空白；大写化是因内核会把关键字变大写——SqlFormatter 的 token 级
     * 「字面量/标识符原文保留」已由其单测兜住，折叠指纹只看语义 token 序列）。
     */
    internal fun collapsedSql(text: String): String {
        val guarded = buildString {
            var i = 0
            while (i < text.length) {
                val two = if (i + 1 < text.length) text.substring(i, i + 2) else ""
                if (two == "#{" || two == "\${") {
                    if (i > 0 && text[i - 1] == '\\') { append(text[i]); i++; continue }
                    val close = text.indexOf('}', i + 2)
                    if (close == -1) { append(text.substring(i)); break }
                    append("\u0000")
                    i = close + 1
                } else {
                    append(text[i]); i++
                }
            }
        }
        // 标签边界旁的空白归一（§5.2：文本节点首尾空白可自由动——重排产物在标签旁的
        // 段尾空格/换行不得触发误拦，如 `… = #{x} </if>` ↔ `… = #{x}</if>`）；再折叠全部
        // 空白 run、大写化。
        val boundaryNormalized = guarded
            .replace(Regex("\\s+<"), "<")
            .replace(Regex(">\\s+"), ">")
        return boundaryNormalized.replace(Regex("\\s+"), " ").trim().uppercase()
    }

    /** 动态骨架指纹：元素名+属性名值对+父子路径（文档序）；解析失败返回 null。 */
    private fun skeletonOf(text: String): String? {
        if (!text.contains('<')) return null
        val document = runCatching { SecureXml.parse(wrap(text)) }.getOrNull() ?: return null
        val root = document.documentElement ?: return null
        val sb = StringBuilder()
        skeletonWalk(root, "", sb)
        return sb.toString()
    }

    private fun skeletonWalk(node: Node, path: String, sb: StringBuilder) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                val here = "$path/${child.tagName}"
                sb.append(here)
                val attrs = child.attributes
                for (j in 0 until attrs.length) {
                    val attr = attrs.item(j)
                    sb.append(' ').append(attr.nodeName).append('=').append(attr.nodeValue.orEmpty())
                }
                sb.append('\n')
                skeletonWalk(child, here, sb)
            }
        }
    }

    /**
     * overrides 命中度量（R2/R3 机器兜底，与 [cn.song.mybatisplus.visualizer.xml.TrimSqlNode] 同构）：
     * 对每个 `<where>`/`<set>`/`<trim>` 节点的**整体文本**跑 applyPrefix/applySuffix，
     * 记录「被删字符数」（prefix+suffix）；格式化前后必须一致。
     */
    private fun overrideMetrics(text: String): String {
        val document = runCatching { SecureXml.parse(wrap(text)) }.getOrNull() ?: return ""
        val root = document.documentElement ?: return ""
        val out = StringBuilder()
        metricWalk(root, out)
        return out.toString()
    }

    private fun metricWalk(node: Node, out: StringBuilder) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                if (child.tagName in PREFIX_OVERRIDE_TAGS || child.tagName in SUFFIX_OVERRIDE_TAGS) {
                    // 取该节点的纯文本（子标签内文本拼连），按 TrimSqlNode.applyAll 口径 trim 后匹配
                    val body = child.textContent.trim()
                    val upper = body.uppercase()
                    var removed = 0
                    val prefixes: List<String> = when (child.tagName) {
                        "where" -> PREFIX_LIST_WHERE
                        "trim" -> child.getAttribute("prefixOverrides").split('|').filter { it.isNotEmpty() }
                        else -> emptyList()
                    }
                    val suffixes: List<String> = when (child.tagName) {
                        "set" -> listOf(",")
                        "trim" -> child.getAttribute("suffixOverrides").split('|').filter { it.isNotEmpty() }
                        else -> emptyList()
                    }
                    if (upper.isNotEmpty()) {
                        for (toRemove in prefixes) {
                            if (upper.startsWith(toRemove.uppercase())) { removed += toRemove.trim().length; break }
                        }
                        for (toRemove in suffixes) {
                            if (upper.endsWith(toRemove.uppercase()) || upper.endsWith(toRemove.trim().uppercase())) {
                                removed += toRemove.trim().length
                                break
                            }
                        }
                    }
                    out.append(child.tagName).append(':').append(removed).append(';')
                }
                metricWalk(child, out)
            }
        }
    }

    /** WhereSqlNode 8 项硬编码（与 TrimSqlNode.kt:175 一致，此处只读常量副本做度量）。 */
    private val PREFIX_LIST_WHERE = listOf("AND ", "OR ", "AND\n", "OR\n", "AND\r", "OR\r", "AND\t", "OR\t")

    // ------------------------------------------------------------------
    // R4：`<script>` 外壳校验（action 层写回前调用）
    // ------------------------------------------------------------------

    /**
     * `<script>` 外壳问题诊断（null = 无问题）：
     * - trim 后必须 `startsWith("<script>")`（**精确 8 字符**——`<script >` 整段漏进 SQL，F11 实测）；
     * - `</script>` 必须是 trim 后结尾（其后不得有任何字符，F12 实测 SAXParseException）。
     */
    internal fun scriptShellIssue(trimmedText: String): String? {
        val t = trimmedText.trim()
        if (t.startsWith("<script>")) {
            if (!t.endsWith("</script>")) return "script.tail"
            return null
        }
        // 非 script 外壳：注解纯文本，无外壳问题（R4 只管 script 形态）
        if (t.startsWith("<script") || t.lowercase().startsWith("<script")) return "script.spell"
        return null
    }
}
