package cn.song.mybatisplus.visualizer.sql

/**
 * FR-0052 / D332：集合类型参数值的**多值输入**统一解析（纯逻辑、无平台依赖，可纯 JUnit）。
 *
 * ## 要解决的问题
 *
 * 「一个输入框装一个集合」这件事在面板里被复制成 5 份实现（`renderParamValue` 的 `inList` 分支 /
 * `RuntimeSlotValues.splitList` / `applyXmlForEachValues` / 历史快照召回 / iBatis `iterate`），
 * 能力靠「各条路径历史上碰巧做过什么」决定：单引号是 LIKE 场景顺手加的（[PreQuotedLiteral]），
 * 换行只有运行期占位与 iBatis 认，**双引号 5 处全不认**，**引号内的分隔符 5 处全拆断**。
 * 用户从 DBX 复制一列（换行）、从 JSON 入参拷一段（双引号）、从别处拷一整段 `IN ('a','b')`
 * （单引号 + 外壳）三种真实形态各撞一处。
 *
 * 本对象是这 5 处**唯一**的拆分实现：调用点只保留「拿到的项怎么渲染」，不再各自 `split(",")`。
 *
 * ## 三个入口
 *
 * - [parse]：拆分（含外壳剥离、JSON 数组、剥引号），上限 [RuntimeSlotValues.MAX_LOOP_ITEMS]；
 * - [normalize]：粘贴规范化（≥2 项才改写，见下）；
 * - [warnings]：诊断（未闭合引号 / 超限 / JSON 数组回退），**不静默**。
 *
 * ## 判定来源（每条都写清解决哪个输入形态，便于溯源）
 *
 * 1. 引号感知拆分：引号内的 `,` / 换行不拆（`'a,b',c` → 两项）。
 * 2. 剥引号：整 token 被**同一对**引号完整包围才剥一层；内部 `''` / `""` 还原为一层。
 *    单引号这一档**复用** [PreQuotedLiteral]（全链唯一实现），本对象不另立第二套单引号语义。
 * 3. 只有 token 首字符进引号态（dbx `sqlInListPaste.ts:106` 口径）：`it's` / `a'b` 这类词中
 *    撇号按普通文本处理，不会被判成「未闭合引号」把后文全吞掉。
 * 4. 双引号内 `\` 跳过一个字符（dbx `sqlParameters.ts:353` 口径）：JSON 粘过来的 `"a\"b"`
 *    必须能活；**单引号内不认 `\`**（SQL 标准靠双写，`\` 是 MySQL 族方言特例，属渲染层职责，
 *    见计划 §九「不做方言反斜杠双写」）。
 * 5. 未闭合引号：原样保留该 token + 一条 ℹ（比 dbx 的「静默当文本」严，不退回去）。
 * 6. 外壳剥离前置（dbx `stripLeadingInKeyword:78` / `stripOuterParentheses:157` /
 *    引号感知的 `hasSingleWrappingParentheses:165`）：用户从别处复制一整段 `IN ('a','b')`
 *    是最常见形态；括号判定必须引号感知，否则 `('a)b')` 会被误剥。
 * 7. 粘贴闸门（dbx `sqlInListPaste.ts:38` 的 `not-list` 语义）：[normalize] 解析出 **≥2 项**才改写，
 *    单值（`O'Reilly`、一句带逗号的普通话）原样插入——改写普通粘贴有误伤风险，只能靠这条兜。
 * 8. JSON 数组整段（D332-D3）：轻量扫描，**不引 Jackson**（扫描风格与 `ui/ParamImportParser` 同源）。
 *
 * ## 明确不做（计划 §九，防止后人又抄回来）
 *
 * - 不把裸 `null` 猜成 SQL `NULL`（`NULL` 是渲染层 `ValueType.NULL` 的职责，要 NULL 请在下拉里选）；
 * - 不做方言反斜杠双写（tokenizer 只管拆与剥，`\` 的方言语义属 `ParameterReplacer.literal`）；
 * - 不做 SQL 表达式求值（`'a' || ','` 这类拼接不进）。
 */
object MultiValueInput {

    // ------------------------------------------------------------------
    // 对外三入口
    // ------------------------------------------------------------------

    /**
     * 拆分：引号外按 `,` / `，` / 换行分割；成对 `'…'` / `"…"` 剥一层；空项丢弃（引号内的空串保留）。
     *
     * 上限取 [RuntimeSlotValues.MAX_LOOP_ITEMS]：面板里一次粘贴几千项会把渲染卡死（D-7 同源理由）。
     * 需要「一项都不丢」的场景用 [tokenize]（[RuntimeSlotValues.splitList] 与 [normalize] 就是），
     * 由调用方自己按上限给**显式**提示——截断发生在解析层时，「值过多」那条提示会变成不可达代码。
     */
    fun parse(text: String): List<String> = tokenize(text).take(RuntimeSlotValues.MAX_LOOP_ITEMS)

    /**
     * 规范化（粘贴用）：拆出来再按 `,` 重拼，保证单行控件里也不会丢项。
     *
     * **≥2 项闸门**：只拆出 1 项时**原样返回**（`O'Reilly` 粘贴后不该变成别的东西）。单行控件上
     * 一次粘贴就是用户的一次完整输入，我们没有任何「用户想改写」的信号——dbx 的同类能力是显式
     * 命令（工具栏/菜单，快捷键默认空），正说明改写普通粘贴有误伤风险。
     *
     * 重拼时对「会被二次拆断」的项补单引号（项内含分隔符 / 首尾空白 / 首尾是引号字符），
     * 否则 `'a,b',c` 规范化成 `a,b,c` 再解析就变成三项——粘贴是**幂等**操作，不能引入新语义。
     */
    fun normalize(text: String): String {
        val items = tokenize(text)
        if (items.size < 2) return text
        return items.joinToString(",") { quoteIfNeeded(it) }
    }

    /**
     * 诊断：未闭合引号、超限、JSON 数组回退按 ℹ 返回（空表 = 无需提示）。
     *
     * 与 [parse] 分开是刻意的：拆分是每次渲染都跑的热路径，诊断只在粘贴/应用这类低频动作里取。
     */
    fun warnings(text: String): List<String> {
        val scan = scan(text)
        val notes = scan.notes.toMutableList()
        if (scan.items.size > RuntimeSlotValues.MAX_LOOP_ITEMS) {
            notes += "多值过多（${scan.items.size} 项，上限 ${RuntimeSlotValues.MAX_LOOP_ITEMS}），只取前 " +
                "${RuntimeSlotValues.MAX_LOOP_ITEMS} 项"
        }
        return notes.distinct()
    }

    // ------------------------------------------------------------------
    // 拆分内核（不截断：上限判定留在调用方）
    // ------------------------------------------------------------------

    /**
     * 全量拆分（不截断）。
     *
     * [RuntimeSlotValues.splitList] 走这里而不是 [parse]：它下游有三处「超限即拒绝并提示」
     * （`RuntimeSlotValues.validate` / `ParameterReplacer.fillValueSlot` / `fillLoopSlot`），
     * 解析层先截断会让那三处永远不可达，「值过多」变成静默少展开。
     */
    internal fun tokenize(text: String): List<String> = scan(text).items

    /** 一次扫描的产物：拆出来的项 + 诊断（诊断不含超限，超限由 [warnings] 按全量项数补）。 */
    private class Scan(val items: List<String>, val notes: List<String>)

    private fun scan(text: String): Scan {
        val notes = mutableListOf<String>()
        val body = stripOuterParens(stripLeadingInKeyword(text.trim()))
        if (body.isEmpty()) return Scan(emptyList(), notes)
        jsonArrayItems(body, notes)?.let { return Scan(it, notes) }
        return splitTokens(body, notes)
    }

    // ------------------------------------------------------------------
    // 规则 6：外壳剥离（IN / NOT IN + 多层括号）
    // ------------------------------------------------------------------

    /**
     * 吃掉整段前置的 `IN` / `NOT IN` 关键字。
     *
     * 比 dbx 的 `/^(?:not\s+)?in\b\s*([\s\S]*)$/i` 严一档：**要求关键字后紧跟 `(`**。
     * dbx 那条会把值本身叫 `in` 的粘贴吃掉一半（`in,out` → `out`），而 `IN` 后面不接括号的
     * SQL 本来也不成立（`IN 'a'` 是语法错），故这里以「不误伤值」优先。
     */
    private fun stripLeadingInKeyword(text: String): String {
        val match = LEADING_IN_KEYWORD.find(text) ?: return text
        return text.substring(match.range.last + 1).trim()
    }

    /** 剥多层括号外壳；[hasSingleWrappingParens] 保证 `(a),(b)` 这种「首尾是括号但不止一层」不被剥。 */
    private fun stripOuterParens(input: String): String {
        var text = input.trim()
        while (text.length >= 2 && text.first() == '(' && text.last() == ')' && hasSingleWrappingParens(text)) {
            text = text.substring(1, text.length - 1).trim()
        }
        return text
    }

    /**
     * 整段是否**恰好**被一对外层括号包住（引号感知 + 深度判定）。
     *
     * 引号感知是必需的：`('a)b')` 里的 `)` 是值的一部分，若按字符计数会提前把深度打到 0，
     * 于是误判「不止一层」而拒绝剥壳——用户从别处拷来的 `IN ('a)b','c')` 就拆不干净。
     */
    private fun hasSingleWrappingParens(text: String): Boolean {
        var depth = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\'' || c == '"') {
                i = skipQuoted(text, i)
                continue
            }
            when (c) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0 && i != text.length - 1) return false
                }
            }
            i++
        }
        return depth == 0
    }

    /**
     * 从 [start]（引号字符本身）跳到该引号段之后。
     *
     * 双写 `''` / `""` 吞成一段（拆分阶段保留原文，剥引号时再还原一层——与 dbx 的
     * `splitPasteTokens` 同口径）；双引号内的 `\` 跳过一个字符（规则 4）。未闭合时返回末尾，
     * 由调用方按「未闭合」处理。
     */
    private fun skipQuoted(text: String, start: Int): Int {
        val quote = text[start]
        var i = start + 1
        while (i < text.length) {
            val c = text[i]
            if (quote == '"' && c == '\\' && i + 1 < text.length) {
                i += 2
                continue
            }
            if (c == quote) {
                if (i + 1 < text.length && text[i + 1] == quote) {
                    i += 2
                    continue
                }
                return i + 1
            }
            i++
        }
        return text.length
    }

    // ------------------------------------------------------------------
    // 规则 8（D332-D3）：JSON 数组整段
    // ------------------------------------------------------------------

    /**
     * `["a","b"]` 整段粘贴：轻量扫描取元素，**不引 Jackson**。
     *
     * 只接受「能一对一映射成值」的元素：字符串 / 数字 / `true` / `false` / `null`（`null` 按
     * **文本**保留，不猜 SQL `NULL`，见类头「明确不做」）。遇到嵌套对象/数组、非法标量或未闭合
     * 引号就**整段放弃**（返回 null）交回普通拆分并留一条 ℹ——半懂半猜会把用户的数据改坏。
     */
    private fun jsonArrayItems(body: String, notes: MutableList<String>): List<String>? {
        if (body.length < 2 || body.first() != '[' || body.last() != ']') return null
        val inner = body.substring(1, body.length - 1)
        val items = mutableListOf<String>()
        var i = 0
        while (i < inner.length) {
            while (i < inner.length && (inner[i].isWhitespace() || inner[i] == ',')) i++
            if (i >= inner.length) break
            when (val c = inner[i]) {
                '"' -> {
                    val end = skipQuoted(inner, i)
                    if (end > inner.length || end <= i + 1 || inner[end - 1] != '"') {
                        notes += JSON_FALLBACK_NOTE
                        return null
                    }
                    items += unescapeJson(inner.substring(i + 1, end - 1).replace("\"\"", "\""))
                    i = end
                }
                '{', '[' -> {
                    notes += JSON_FALLBACK_NOTE
                    return null
                }
                else -> {
                    val start = i
                    while (i < inner.length && inner[i] != ',') i++
                    val raw = inner.substring(start, i).trim()
                    if (raw.isEmpty() || !JSON_SCALAR.matches(raw)) {
                        notes += JSON_FALLBACK_NOTE
                        return null
                    }
                    // 裸标量（数字 / true / false / null）原样作值：文本层不猜类型，交给渲染层按
                    // hint 决定引号——与「不做裸 null → SQL NULL」同一口径。
                    items += raw
                }
            }
        }
        return items
    }

    // ------------------------------------------------------------------
    // 规则 1-5：引号感知拆分 + 剥引号
    // ------------------------------------------------------------------

    private fun splitTokens(body: String, notes: MutableList<String>): Scan {
        val items = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var i = 0
        while (i < body.length) {
            val c = body[i]
            val open = quote
            if (open != null) {
                current.append(c)
                // 规则 4：双引号内 `\` 跳过一个字符（单引号内不认，SQL 标准靠双写）
                if (open == '"' && c == '\\' && i + 1 < body.length) {
                    current.append(body[i + 1])
                    i += 2
                    continue
                }
                if (c == open) {
                    if (i + 1 < body.length && body[i + 1] == open) {
                        current.append(open) // 双写：原文保留，剥引号时再还原一层
                        i += 2
                        continue
                    }
                    quote = null
                }
                i++
                continue
            }
            // 规则 3：只有 token 首字符（前面只有空白）才进引号态
            if ((c == '\'' || c == '"') && current.isBlank()) {
                quote = c
                current.append(c)
                i++
                continue
            }
            if (isDelimiter(c)) {
                pushToken(current, items)
                i++
                continue
            }
            current.append(c)
            i++
        }
        if (quote != null) notes += UNCLOSED_QUOTE_NOTE
        pushToken(current, items)
        return Scan(items, notes)
    }

    private fun pushToken(raw: StringBuilder, sink: MutableList<String>) {
        val text = raw.toString()
        raw.setLength(0)
        if (text.isBlank()) return
        sink += stripTokenQuotes(text.trim())
    }

    /**
     * 规则 2：整 token 被同一对引号完整包围才剥一层，内部双写还原一层。
     *
     * 判据刻意取「首字符 == 末字符 == 引号」而不是「扫描器认为引号完整闭合」：`'a\'b'` 在单引号
     * 不认 `\` 的口径下第 3 个字符就把引号段关掉了，若按扫描器判据就剥不掉外层引号，值里会留下
     * 首尾两个引号（用户看到 `IN ('''a\'b''')` 那种翻倍形态）。
     */
    private fun stripTokenQuotes(token: String): String {
        if (token.length >= 2 && token.first() == '\'' && token.last() == '\'') {
            // 单引号唯一实现是 PreQuotedLiteral（渲染侧同源），这里只做多 token 版复用
            return PreQuotedLiteral.stripQuotes(token).replace("''", "'")
        }
        if (token.length >= 2 && token.first() == '"' && token.last() == '"') {
            return unescapeJson(token.substring(1, token.length - 1).replace("\"\"", "\""))
        }
        return token
    }

    /** JSON 串内转义还原（最小集，与 `ui/ParamImportParser.unescape` 同口径）；未知转义去反斜杠留字符。 */
    private fun unescapeJson(inner: String): String {
        if (inner.indexOf('\\') < 0) return inner
        val sb = StringBuilder(inner.length)
        var i = 0
        while (i < inner.length) {
            val c = inner[i]
            if (c == '\\' && i + 1 < inner.length) {
                sb.append(
                    when (val escaped = inner[i + 1]) {
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'b' -> '\u0008'
                        'f' -> '\u000c'
                        else -> escaped
                    },
                )
                i += 2
                continue
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------
    // 规范化重拼
    // ------------------------------------------------------------------

    /**
     * 重拼时给「会被二次拆断」的项补引号：项内含分隔符、首尾有空白、首尾是引号字符、或为空串。
     *
     * 反例（不补引号的后果）：`'a,b',c` 解析成两项 `a,b` / `c`，直接 join 成 `a,b,c`，
     * 再解析就是三项——粘贴一次多出一个值，用户无从察觉。
     */
    private fun quoteIfNeeded(value: String): String {
        val needsQuote = value.isEmpty() ||
            value.any { isDelimiter(it) } ||
            value != value.trim() ||
            value.first() == '\'' || value.first() == '"' ||
            value.last() == '\'' || value.last() == '"'
        if (!needsQuote) return value
        return "'" + value.replace("'", "''") + "'"
    }

    // ------------------------------------------------------------------
    // 常量
    // ------------------------------------------------------------------

    /** 分隔符（D332-D1 拍板：`;` 不在内——它在 SQL/存储过程语境另有含义）。 */
    private fun isDelimiter(c: Char): Boolean = c == ',' || c == '，' || c == '\n' || c == '\r'

    /** 整段前置 `IN` / `NOT IN`：关键字后必须紧跟 `(`（见 [stripLeadingInKeyword] 的宽严取舍）。 */
    private val LEADING_IN_KEYWORD = Regex("""^(?:not\s+)?in\b\s*(?=\()""", RegexOption.IGNORE_CASE)

    /** JSON 数组元素允许的裸标量形态（字符串走引号分支，不走这里）。 */
    private val JSON_SCALAR = Regex("""-?\d+(\.\d+)?([eE][+-]?\d+)?|true|false|null""")

    private const val UNCLOSED_QUOTE_NOTE = "有未闭合的引号，已按原文保留"

    private const val JSON_FALLBACK_NOTE = "JSON 数组里有无法表示的元素，已按普通文本拆分"
}
