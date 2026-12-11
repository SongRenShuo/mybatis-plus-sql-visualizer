package cn.song.mybatisplus.visualizer.ui

/**
 * D332 预览可读性最小补丁（纯展示层）。
 *
 * [softWrap] 只在预览展示位调用：按 SQL 语句结构（子句 / 逗号清单 / 动态标签）给出折行与缩进提示。
 * 它**只插入换行与缩进字符**，不改写原 SQL 的任何字符，也不参与解析、复制、执行、分享链——
 * 复制产物仍取编辑器文档里的原 SQL 字符串（见 `SqlPreviewPanel.copySql` /
 * `CopyExecutableSqlAction.assembleProduct`），因此逐字不受本展示补丁影响。
 *
 * 不做完美排版、不新增设置项、不写项目配置：宽度是函数参数，视图侧用一个固定默认值即可。
 */
object SqlReadability {

    /** 视图侧默认折行宽度（字符数）；调用方可按展示位实际宽度传参。 */
    const val DEFAULT_WIDTH = 96

    /** 续行缩进提示（只加在展示文本上，不写回文档）。 */
    private const val INDENT = "    "

    private val CLAUSE = Regex(
        "\\b(?:SELECT|FROM|WHERE|AND|OR|JOIN|ON|LEFT|RIGHT|INNER|OUTER|FULL|CROSS|" +
            "GROUP\\s+BY|ORDER\\s+BY|HAVING|LIMIT|OFFSET|SET|VALUES|WITH|" +
            "UNION(?:\\s+ALL)?|INSERT\\s+INTO|UPDATE|DELETE\\s+FROM|" +
            "CASE|WHEN|THEN|ELSE|END)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** MyBatis 动态标签：整段保护，折行只允许落在标签开始之前。 */
    private val TAG = Regex(
        "<(?:if|foreach|choose|when|otherwise|trim|where|set|bind|include|sql)\\b",
        RegexOption.IGNORE_CASE,
    )

    private data class Break(val pos: Int, val priority: Int)

    /**
     * 按语句结构给出软折行后的**展示文本**（纯函数：不改入参、不依赖 UI）。
     *
     * - 每行本身不超过 [width] 时逐字返回原文（短 SQL 零变化）；
     * - 折行点优先级：子句 / 动态标签 > 逗号 > 空白；长词硬断兜底；
     * - 字符串字面量、`#{}` / `${}` 占位、`<if>` 等动态标签、`--` 注释内部绝不落折行点；
     * - 输出去掉本函数插入的 `\n` + 缩进后与输入逐字相同。
     */
    fun softWrap(sql: String, width: Int = DEFAULT_WIDTH): String {
        if (width <= 0 || sql.isEmpty()) return sql
        return buildString {
            sql.split('\n').forEachIndexed { index, line ->
                if (index > 0) append('\n')
                append(wrapLine(line, width))
            }
        }
    }

    private fun wrapLine(line: String, width: Int): String {
        if (line.length <= width) return line
        val protected = protectionMask(line)
        val candidates = breakCandidates(line, protected)
        val out = StringBuilder()
        var start = 0
        while (true) {
            val indentLen = if (start == 0) 0 else INDENT.length
            val allowance = (width - indentLen).coerceAtLeast(1)
            if (line.length - start <= allowance) break
            val hardLimit = (start + allowance).coerceAtMost(line.length)
            val inRange = candidates.filter {
                it.pos > start && it.pos <= hardLimit && !protected[it.pos]
            }
            // 结构化折行点（子句 / 动态标签）优先且取窗口内最靠前者，让 FROM / WHERE / ORDER BY 各自顶格；
            // 取靠后点会把 `updated_at FROM` 挤在同一行，违背按子句折行的语义。
            // 没有结构化点时才退到逗号、空白，绝不在受保护区段内落点。
            val chosen = inRange.filter { it.priority >= 2 }.minByOrNull { it.pos }
                ?: inRange.minByOrNull { it.pos }
            val cut = chosen?.pos ?: safeHardCut(line, protected, start, hardLimit)
            if (cut <= start) break
            out.append(line, start, cut)
            out.append('\n').append(INDENT)
            start = cut
        }
        out.append(line, start, line.length)
        return out.toString()
    }

    private fun breakCandidates(line: String, protected: BooleanArray): List<Break> = buildList {
        for (match in CLAUSE.findAll(line)) {
            val pos = match.range.first
            if (pos > 0 && !protected[pos]) add(Break(pos, 3))
        }
        for (match in TAG.findAll(line)) {
            val pos = match.range.first
            if (pos > 0 && !protected[pos]) add(Break(pos, 3))
        }
        for (i in line.indices) {
            if (protected[i]) continue
            when (line[i]) {
                ',' -> if (i + 1 < line.length) add(Break(i + 1, 2))
                ' ', '\t' -> if (i + 1 < line.length && !line[i + 1].isWhitespace()) add(Break(i + 1, 1))
            }
        }
    }

    /** 受保护区间掩码：字面量 / 占位符 / 动态标签 / 行注释内部为 true，F1 折行不落在这里。 */
    private fun protectionMask(line: String): BooleanArray {
        val mask = BooleanArray(line.length)
        var i = 0
        while (i < line.length) {
            when {
                line[i] == '-' && i + 1 < line.length && line[i + 1] == '-' -> {
                    while (i < line.length) mask[i++] = true
                }
                line[i] == '\'' -> {
                    mask[i++] = true
                    while (i < line.length) {
                        mask[i] = true
                        if (line[i] == '\'') {
                            if (i + 1 < line.length && line[i + 1] == '\'') {
                                mask[++i] = true
                                i++
                                continue
                            }
                            i++
                            break
                        }
                        i++
                    }
                }
                (line[i] == '#' || line[i] == '$') && i + 1 < line.length && line[i + 1] == '{' -> {
                    mask[i++] = true
                    mask[i++] = true
                    var depth = 1
                    while (i < line.length && depth > 0) {
                        mask[i] = true
                        if (line[i] == '{') depth++ else if (line[i] == '}') depth--
                        i++
                    }
                }
                line[i] == '<' && i + 1 < line.length &&
                    (line[i + 1].isLetter() || line[i + 1] == '/') -> {
                    i++ // '<' 本身不保护：折行点允许落在标签开始之前，标签内容整体保护
                    while (i < line.length && line[i] != '>') mask[i++] = true
                    if (i < line.length) mask[i++] = true
                }
                else -> i++
            }
        }
        return mask
    }

    /**
     * 无结构化折行点时的兜底：优先在空白/逗号后断，绝不在受保护区间内部硬断。
     * 整段受保护（如超宽动态标签）时返回 -1——宁可超宽也不切断标签，守住 D332 红线。
     */
    private fun safeHardCut(line: String, protected: BooleanArray, start: Int, limit: Int): Int {
        for (i in limit downTo start + 1) {
            if (!protected[i] && (line[i - 1].isWhitespace() || line[i - 1] == ',')) return i
        }
        for (i in limit downTo start + 1) if (!protected[i]) return i
        return -1
    }
}
