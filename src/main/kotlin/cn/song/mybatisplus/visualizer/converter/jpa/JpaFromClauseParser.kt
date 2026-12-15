package cn.song.mybatisplus.visualizer.converter.jpa

/**
 * HQL/JPQL **FROM 子句表引用**解析器（T-JpaCommaFromJoin 内核）。
 *
 * 缺陷背景：`JpaAliasTableResolver` 的 `FROM|JOIN <实体>` 扫描与 [JpaFromEntityMapper] 的同款扫描
 * 都只认**关键字位置**的表引用，于是**逗号式内连接**（`from WmsA a, WmsB b`，隐式 JOIN）里
 * 第二个及以后的表项从来不被当成表引用：副表实体名不换表名、副表别名不进别名作用域
 * （属性映射回落到根表列清单——根表有同名属性时给出「看似对其实来源错」的列名，
 * 没有时报「未映射」保留原文）、`SELECT b` 无从展开。本对象把「一句 HQL 引用了哪些表」
 * 收口成**唯一一份**实现，供上述两处消费方共用，避免口径再次分叉。
 *
 * 解析口径（保守优先，「解析不出就不猜」）：
 *  - **字面量掩码**：单引号字面量内的 `from WmsB b` 不是表引用（复用 [JpaSqlLiteralMasking]，
 *    与实体名替换端同一份掩码口径）；
 *  - **顶层 FROM 区段**：取**括号深度 0** 的首个 `FROM`（CTE / 标量子查询内的 FROM 不抢占，
 *    与 [cn.song.mybatisplus.visualizer.psi.jpa.HqlEntityNameExtractor] 同款判据），区段到顶层
 *    `WHERE` / `GROUP BY` / `ORDER BY` / `HAVING` / `UNION` / `INTERSECT` / `EXCEPT` / `SET` /
 *    `LIMIT` / `OFFSET`、顶层 `)` 或语句末尾止；
 *  - **顶层逗号切分**：括号内的逗号（函数参数、子查询列清单）不切；
 *  - **逗号项**：`实体 [AS] 别名`，实体允许全限定名（`a.b.C`）与 `$`（内部类）；别名不能是
 *    [CLAUSE_KEYWORDS] 里的词（`from WmsA where ...` 的 `where` 不是别名），可缺省为 null。
 *    以 `(` 开头的项（派生表）与以 JOIN 族 / `LATERAL` 开头的项**跳过**——JOIN 项由下面
 *    的全 SQL 扫描覆盖，派生表刻意不动；
 *  - **JOIN 项**：保持既有 `FROM|JOIN <实体> [AS] 别名` 的语义与覆盖面（**全 SQL 扫描**，
 *    含括号内子查询的 `JOIN <实体>` 与 `DELETE FROM <实体>`），别名捕获规则与原正则一致
 *    （`AS` 形态优先，缺省形态的下一词若是子句关键字则视为无别名）；
 *  - **去重**：同一 `(实体, 别名, 是否 JOIN)` 只出一条，保留首次出现。FROM 区段项在前，
 *    故整体顺序仍等于 FROM 子句的书写序，[JpaAliasTableResolver] 的「先到先得」不受影响。
 *
 * 刻意不做（与开发计划 §3.3 一致）：不解析派生表 `from (select ...) x`、`LATERAL`、
 * `CROSS APPLY`；不解析关联路径 JOIN（`JOIN 根别名.关联属性 副表别名`，其副表别名仍走
 * [JpaAliasTableResolver] 的既有兜底）；不把 CTE 名当表引用。
 *
 * 无状态单例，纯函数逻辑，可独立单测。
 */
internal object JpaFromClauseParser {

    /**
     * FROM 子句里的一个表引用。
     *
     * @param entityName 实体标识符原文（保留全限定名，如 `model.WmsA`）；调用方按需取简单名
     * @param alias 表别名；无别名（`from WmsA where ...`）时为 null
     * @param isJoin 是否来自 `JOIN` 关键字；`FROM` 关键字项与逗号项均为 false
     * @param raw 该项（掩码文本中）的原文，仅供诊断
     */
    internal data class TableRef(
        val entityName: String,
        val alias: String?,
        val isJoin: Boolean,
        val raw: String = "",
    )

    /**
     * `FROM|JOIN <标识符> [AS] <别名>`——全 SQL 扫描（含子查询、`DELETE FROM`）。
     *
     * 大小写不敏感只作用于关键字（`(?i:...)` 不包裹标识符）；别名捕获组缺省（两个组都空）
     * 表示该表无从属别名，此时下一个词可能是子句关键字（`FROM UserEntity WHERE ...`），
     * 由 [CLAUSE_KEYWORDS] 排除，不能当别名。
     */
    private val KEYWORD_REFERENCE = Regex(
        "(?i:\\b(FROM|JOIN)\\s+)([a-zA-Z_][a-zA-Z0-9_.\$]*)" +
            "(?:\\s+AS\\s+([a-zA-Z_][a-zA-Z0-9_]*)|\\s+([a-zA-Z_][a-zA-Z0-9_]*))?",
    )

    /** 逗号项**项首**的 `实体 [AS] 别名`（锚定项首，项内其余文本忽略）。 */
    private val ITEM_REFERENCE = Regex(
        "^([a-zA-Z_][a-zA-Z0-9_.\$]*)(?:\\s+AS\\s+([a-zA-Z_][a-zA-Z0-9_]*)|\\s+([a-zA-Z_][a-zA-Z0-9_]*))?",
    )

    private val FROM_KEYWORD = Regex("(?i)\\bFROM\\b")

    /** FROM 区段的顶层终止词（`GROUP BY` / `ORDER BY` 两词形态由 [isFromClauseEnd] 判定）。 */
    private val FROM_END_WORDS = setOf(
        "WHERE", "HAVING", "UNION", "INTERSECT", "EXCEPT", "SET", "LIMIT", "OFFSET",
    )

    /** 逗号项里「不是实体名」的开头词：JOIN 族 + 派生表关键字。 */
    private val NON_ENTITY_LEADERS = setOf(
        "JOIN", "INNER", "LEFT", "RIGHT", "OUTER", "CROSS", "FULL", "NATURAL", "FETCH", "LATERAL",
    )

    /**
     * 解析 SQL 中的全部表引用（FROM 子句的逗号项 + 全 SQL 的 `FROM|JOIN` 项）。
     *
     * @param sql 原始 HQL/JPQL（或转换中途的 SQL 文本）；单引号字面量内不参与
     * @return 表引用清单，顺序 = FROM 子句书写序在前、其余 `FROM|JOIN` 出现序在后，已去重；
     *         解析不出时返回空表（不猜）
     */
    fun parse(sql: String): List<TableRef> {
        val masked = JpaSqlLiteralMasking.mask(sql).first
        val refs = LinkedHashMap<String, TableRef>()
        for (ref in fromClauseRefs(masked) + keywordRefs(masked)) {
            val key = "${ref.entityName}|${ref.alias.orEmpty()}|${ref.isJoin}"
            if (!refs.containsKey(key)) refs[key] = ref
        }
        return refs.values.toList()
    }

    // ------------------------------------------------------------------
    // FROM 区段的逗号项
    // ------------------------------------------------------------------

    /** FROM 区段按顶层逗号切分后的表引用（派生表 / JOIN 族项跳过）。 */
    private fun fromClauseRefs(masked: String): List<TableRef> {
        val start = topLevelFromEnd(masked) ?: return emptyList()
        return splitTopLevelCommas(fromClauseSegment(masked, start)).mapNotNull(::itemRef)
    }

    /**
     * 首个**括号深度 0** 的 `FROM` 关键字**结束位置**（区段起点）；CTE / 子查询内的 FROM 不抢占。
     *
     * 未配对的 `)` 把深度夹在 0（不产生负深度），否则后续顶层 FROM 会被误判成子查询内。
     */
    private fun topLevelFromEnd(masked: String): Int? {
        var depth = 0
        var index = 0
        for (match in FROM_KEYWORD.findAll(masked)) {
            while (index < match.range.first) {
                when (masked[index++]) {
                    '(' -> depth++
                    ')' -> if (depth > 0) depth--
                }
            }
            if (depth == 0) return match.range.last + 1
        }
        return null
    }

    /**
     * FROM 区段：自 [start] 起到顶层终止词 / 顶层 `)` / 语句末尾。
     *
     * 顶层 `)` 收尾是为了 `EXISTS (select 1 from A a, B b)` 这类子查询——区段不能越过外层括号
     * 把后面的文本卷进来；而 `from (select ...) x, B b` 里子查询自身的 `)` 在深度 1 处闭合
     * （深度回到 0 但不触发收尾），故派生表之后的逗号项照常解析。
     */
    private fun fromClauseSegment(masked: String, start: Int): String {
        var depth = 0
        var index = start
        while (index < masked.length) {
            when {
                masked[index] == '(' -> depth++
                masked[index] == ')' -> {
                    if (depth == 0) return masked.substring(start, index)
                    depth--
                }
                depth == 0 && isFromClauseEnd(masked, index) -> return masked.substring(start, index)
            }
            index++
        }
        return masked.substring(start)
    }

    /** [index] 处是否为 FROM 区段的顶层终止词（整词匹配；`GROUP BY` / `ORDER BY` 判两词）。 */
    private fun isFromClauseEnd(text: String, index: Int): Boolean {
        if (index > 0 && isIdentifierChar(text[index - 1])) return false
        val word = wordAt(text, index) ?: return false
        val upper = word.uppercase()
        if (upper in FROM_END_WORDS) return true
        if (upper != "GROUP" && upper != "ORDER") return false
        var next = index + word.length
        while (next < text.length && text[next].isWhitespace()) next++
        return wordAt(text, next)?.uppercase() == "BY"
    }

    /** 顶层逗号切分（括号内的逗号不切）；空项保留，由 [itemRef] 跳过。 */
    private fun splitTopLevelCommas(text: String): List<String> {
        val items = ArrayList<String>()
        var depth = 0
        var start = 0
        for (index in text.indices) {
            when (text[index]) {
                '(' -> depth++
                ')' -> if (depth > 0) depth--
                ',' -> if (depth == 0) {
                    items += text.substring(start, index)
                    start = index + 1
                }
            }
        }
        items += text.substring(start)
        return items
    }

    /** 逗号项 → 表引用；派生表（`(` 开头）、JOIN 族 / `LATERAL` 开头、非标识符开头一律跳过。 */
    private fun itemRef(item: String): TableRef? {
        val text = item.trim()
        if (text.isEmpty() || text.startsWith("(")) return null
        val leader = wordAt(text, 0) ?: return null
        val leaderUpper = leader.uppercase()
        if (leaderUpper in NON_ENTITY_LEADERS || leaderUpper in CLAUSE_KEYWORDS) return null
        val match = ITEM_REFERENCE.find(text) ?: return null
        return tableRef(
            entityName = match.groupValues[1],
            asAlias = match.groupValues[2],
            plainAlias = match.groupValues[3],
            isJoin = false,
            raw = text,
        )
    }

    // ------------------------------------------------------------------
    // 全 SQL 的 FROM|JOIN 关键字项
    // ------------------------------------------------------------------

    /**
     * 全 SQL 的 `FROM|JOIN <实体> [AS] 别名` 扫描——覆盖面与既有 `TABLE_REFERENCE` 逐字一致
     * （含括号内子查询的 `JOIN <实体>` 与 `DELETE FROM <实体>`）。
     */
    private fun keywordRefs(masked: String): List<TableRef> =
        KEYWORD_REFERENCE.findAll(masked).mapNotNull { match ->
            tableRef(
                entityName = match.groupValues[2],
                asAlias = match.groupValues[3],
                plainAlias = match.groupValues[4],
                isJoin = match.groupValues[1].equals("JOIN", ignoreCase = true),
                raw = match.value,
            )
        }.toList()

    // ------------------------------------------------------------------
    // 公共小工具
    // ------------------------------------------------------------------

    /**
     * 组装表引用：实体位落在子句关键字上时丢弃（`FROM WHERE` 之类不是表引用），
     * 别名捕获组取 `AS` 形态优先，落在 [CLAUSE_KEYWORDS] 上的词不算别名。
     */
    private fun tableRef(
        entityName: String,
        asAlias: String,
        plainAlias: String,
        isJoin: Boolean,
        raw: String,
    ): TableRef? {
        if (entityName.uppercase() in CLAUSE_KEYWORDS) return null
        val captured = asAlias.ifEmpty { plainAlias }
        val alias = captured.takeIf { it.isNotEmpty() && it.uppercase() !in CLAUSE_KEYWORDS }
        return TableRef(entityName, alias, isJoin, raw)
    }

    /** 读 [index] 起的标识符词（ASCII，与各正则的字符集一致）；不在标识符起首时返回 null。 */
    private fun wordAt(text: String, index: Int): String? {
        if (index >= text.length || !isIdentifierStart(text[index])) return null
        var end = index + 1
        while (end < text.length && isIdentifierChar(text[end])) end++
        return text.substring(index, end)
    }

    private fun isIdentifierStart(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c == '_'

    private fun isIdentifierChar(c: Char): Boolean = isIdentifierStart(c) || c in '0'..'9'
}
