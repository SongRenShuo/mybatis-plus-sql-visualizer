package cn.song.mybatisplus.visualizer.converter.jpa;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jetbrains.annotations.Nullable;

/**
 * HQL/JPQL <b>FROM 子句表引用</b>解析器（T-JpaCommaFromJoin 内核）。
 *
 * <p>缺陷背景：{@link JpaAliasTableResolver} 的 `FROM|JOIN &lt;实体&gt;` 扫描与
 * {@link JpaFromEntityMapper} 的同款扫描都只认<b>关键字位置</b>的表引用，于是<b>逗号式内连接</b>
 * （`from WmsA a, WmsB b`，隐式 JOIN）里第二个及以后的表项从来不被当成表引用：副表实体名不换表名、
 * 副表别名不进别名作用域（属性映射回落到根表列清单——根表有同名属性时给出「看似对其实来源错」的列名，
 * 没有时报「未映射」保留原文）、`SELECT b` 无从展开。本对象把「一句 HQL 引用了哪些表」
 * 收口成<b>唯一一份</b>实现，供上述两处消费方共用，避免口径再次分叉。</p>
 *
 * <p>解析口径（保守优先，「解析不出就不猜」）：
 * <ul>
 *  <li><b>字面量掩码</b>：单引号字面量内的 `from WmsB b` 不是表引用（复用
 *      {@link JpaSqlLiteralMasking}，与实体名替换端同一份掩码口径）；</li>
 *  <li><b>顶层 FROM 区段</b>：取<b>括号深度 0</b> 的首个 `FROM`（CTE / 标量子查询内的 FROM 不抢占，
 *      与 {@code psi.jpa.HqlEntityNameExtractor} 同款判据），区段到顶层
 *      `WHERE` / `GROUP BY` / `ORDER BY` / `HAVING` / `UNION` / `INTERSECT` / `EXCEPT` / `SET` /
 *      `LIMIT` / `OFFSET`、顶层 `)` 或语句末尾止；</li>
 *  <li><b>顶层逗号切分</b>：括号内的逗号（函数参数、子查询列清单）不切；</li>
 *  <li><b>逗号项</b>：`实体 [AS] 别名`，实体允许全限定名（`a.b.C`）与 `$`（内部类）；别名不能是
 *      {@link JpaAliasTableResolver#CLAUSE_KEYWORDS} 里的词（`from WmsA where ...` 的 `where` 不是别名），
 *      可缺省为 null。以 `(` 开头的项（派生表）与以 JOIN 族 / `LATERAL` 开头的项<b>跳过</b>——
 *      JOIN 项由下面的全 SQL 扫描覆盖，派生表刻意不动；</li>
 *  <li><b>JOIN 项</b>：保持既有 `FROM|JOIN &lt;实体&gt; [AS] 别名` 的语义与覆盖面（<b>全 SQL 扫描</b>，
 *      含括号内子查询的 `JOIN &lt;实体&gt;` 与 `DELETE FROM &lt;实体&gt;`），别名捕获规则与原正则一致
 *      （`AS` 形态优先，缺省形态的下一词若是子句关键字则视为无别名）；</li>
 *  <li><b>去重</b>：同一 `(实体, 别名, 是否 JOIN)` 只出一条，保留首次出现。FROM 区段项在前，
 *      故整体顺序仍等于 FROM 子句的书写序，{@link JpaAliasTableResolver} 的「先到先得」不受影响。</li>
 * </ul>
 *
 * <p>刻意不做（与开发计划 §3.3 一致）：不解析派生表 `from (select ...) x`、`LATERAL`、
 * `CROSS APPLY`；不解析关联路径 JOIN（`JOIN 根别名.关联属性 副表别名`，其副表别名仍走
 * {@link JpaAliasTableResolver} 的既有兜底）；不把 CTE 名当表引用。</p>
 *
 * <p>无状态单例，纯函数逻辑，可独立单测。</p>
 */
public final class JpaFromClauseParser {

    /** 单例实例（兼容 Kotlin object 调用形式）。 */
    public static final JpaFromClauseParser INSTANCE = new JpaFromClauseParser();

    private JpaFromClauseParser() {
    }

    /**
     * FROM 子句里的一个表引用。
     *
     * @param entityName 实体标识符原文（保留全限定名，如 `model.WmsA`）；调用方按需取简单名
     * @param alias 表别名；无别名（`from WmsA where ...`）时为 null
     * @param isJoin 是否来自 `JOIN` 关键字；`FROM` 关键字项与逗号项均为 false
     * @param raw 该项（掩码文本中）的原文，仅供诊断
     */
    public record TableRef(String entityName, @Nullable String alias, boolean isJoin, String raw) {

        /** 无诊断原文的三参重载（Kotlin 默认参 `raw: String = ""` 的等价形态）。 */
        public TableRef(String entityName, @Nullable String alias, boolean isJoin) {
            this(entityName, alias, isJoin, "");
        }
    }

    /**
     * `FROM|JOIN &lt;标识符&gt; [AS] &lt;别名&gt;`——全 SQL 扫描（含子查询、`DELETE FROM`）。
     *
     * <p>大小写不敏感只作用于关键字（`(?i:...)` 不包裹标识符）；别名捕获组缺省（两个组都空）
     * 表示该表无从属别名，此时下一个词可能是子句关键字（`FROM UserEntity WHERE ...`），
     * 由 {@link JpaAliasTableResolver#CLAUSE_KEYWORDS} 排除，不能当别名。</p>
     */
    private static final Pattern KEYWORD_REFERENCE = Pattern.compile(
            "(?i:\\b(FROM|JOIN)\\s+)([a-zA-Z_][a-zA-Z0-9_.$]*)" +
                    "(?:\\s+AS\\s+([a-zA-Z_][a-zA-Z0-9_]*)|\\s+([a-zA-Z_][a-zA-Z0-9_]*))?");

    /** 逗号项<b>项首</b>的 `实体 [AS] 别名`（锚定项首，项内其余文本忽略）。 */
    private static final Pattern ITEM_REFERENCE = Pattern.compile(
            "^([a-zA-Z_][a-zA-Z0-9_.$]*)(?:\\s+AS\\s+([a-zA-Z_][a-zA-Z0-9_]*)|\\s+([a-zA-Z_][a-zA-Z0-9_]*))?");

    private static final Pattern FROM_KEYWORD = Pattern.compile("(?i)\\bFROM\\b");

    /** FROM 区段的顶层终止词（`GROUP BY` / `ORDER BY` 两词形态由 {@link #isFromClauseEnd} 判定）。 */
    private static final Set<String> FROM_END_WORDS = Set.of(
            "WHERE", "HAVING", "UNION", "INTERSECT", "EXCEPT", "SET", "LIMIT", "OFFSET");

    /** 逗号项里「不是实体名」的开头词：JOIN 族 + 派生表关键字。 */
    private static final Set<String> NON_ENTITY_LEADERS = Set.of(
            "JOIN", "INNER", "LEFT", "RIGHT", "OUTER", "CROSS", "FULL", "NATURAL", "FETCH", "LATERAL");

    /**
     * 解析 SQL 中的全部表引用（FROM 子句的逗号项 + 全 SQL 的 `FROM|JOIN` 项）。
     *
     * @param sql 原始 HQL/JPQL（或转换中途的 SQL 文本）；单引号字面量内不参与
     * @return 表引用清单，顺序 = FROM 子句书写序在前、其余 `FROM|JOIN` 出现序在后，已去重；
     *         解析不出时返回空表（不猜）
     */
    public static List<TableRef> parse(String sql) {
        String masked = JpaSqlLiteralMasking.mask(sql).text();
        Map<String, TableRef> refs = new LinkedHashMap<>();
        List<TableRef> all = new ArrayList<>(fromClauseRefs(masked));
        all.addAll(keywordRefs(masked));
        for (TableRef ref : all) {
            String key = ref.entityName() + "|" + (ref.alias() == null ? "" : ref.alias()) + "|" + ref.isJoin();
            if (!refs.containsKey(key)) refs.put(key, ref);
        }
        return new ArrayList<>(refs.values());
    }

    // ------------------------------------------------------------------
    // FROM 区段的逗号项
    // ------------------------------------------------------------------

    /** FROM 区段按顶层逗号切分后的表引用（派生表 / JOIN 族项跳过）。 */
    private static List<TableRef> fromClauseRefs(String masked) {
        Integer start = topLevelFromEnd(masked);
        if (start == null) return List.of();
        List<TableRef> result = new ArrayList<>();
        for (String item : splitTopLevelCommas(fromClauseSegment(masked, start))) {
            TableRef ref = itemRef(item);
            if (ref != null) result.add(ref);
        }
        return result;
    }

    /**
     * 首个<b>括号深度 0</b> 的 `FROM` 关键字<b>结束位置</b>（区段起点）；CTE / 子查询内的 FROM 不抢占。
     *
     * <p>未配对的 `)` 把深度夹在 0（不产生负深度），否则后续顶层 FROM 会被误判成子查询内。</p>
     */
    @Nullable
    private static Integer topLevelFromEnd(String masked) {
        int depth = 0;
        int index = 0;
        Matcher matcher = FROM_KEYWORD.matcher(masked);
        while (matcher.find()) {
            while (index < matcher.start()) {
                char c = masked.charAt(index++);
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    if (depth > 0) depth--;
                }
            }
            if (depth == 0) return matcher.end();
        }
        return null;
    }

    /**
     * FROM 区段：自 {@code start} 起到顶层终止词 / 顶层 `)` / 语句末尾。
     *
     * <p>顶层 `)` 收尾是为了 `EXISTS (select 1 from A a, B b)` 这类子查询——区段不能越过外层括号
     * 把后面的文本卷进来；而 `from (select ...) x, B b` 里子查询自身的 `)` 在深度 1 处闭合
     * （深度回到 0 但不触发收尾），故派生表之后的逗号项照常解析。</p>
     */
    private static String fromClauseSegment(String masked, int start) {
        int depth = 0;
        int index = start;
        while (index < masked.length()) {
            if (masked.charAt(index) == '(') {
                depth++;
            } else if (masked.charAt(index) == ')') {
                if (depth == 0) return masked.substring(start, index);
                depth--;
            } else if (depth == 0 && isFromClauseEnd(masked, index)) {
                return masked.substring(start, index);
            }
            index++;
        }
        return masked.substring(start);
    }

    /** {@code index} 处是否为 FROM 区段的顶层终止词（整词匹配；`GROUP BY` / `ORDER BY` 判两词）。 */
    private static boolean isFromClauseEnd(String text, int index) {
        if (index > 0 && isIdentifierChar(text.charAt(index - 1))) return false;
        String word = wordAt(text, index);
        if (word == null) return false;
        String upper = word.toUpperCase(Locale.ROOT);
        if (FROM_END_WORDS.contains(upper)) return true;
        if (!"GROUP".equals(upper) && !"ORDER".equals(upper)) return false;
        int next = index + word.length();
        while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
        String by = wordAt(text, next);
        return by != null && "BY".equals(by.toUpperCase(Locale.ROOT));
    }

    /** 顶层逗号切分（括号内的逗号不切）；空项保留，由 {@link #itemRef} 跳过。 */
    private static List<String> splitTopLevelCommas(String text) {
        List<String> items = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                if (depth > 0) depth--;
            } else if (c == ',') {
                if (depth == 0) {
                    items.add(text.substring(start, index));
                    start = index + 1;
                }
            }
        }
        items.add(text.substring(start));
        return items;
    }

    /** 逗号项 → 表引用；派生表（`(` 开头）、JOIN 族 / `LATERAL` 开头、非标识符开头一律跳过。 */
    @Nullable
    private static TableRef itemRef(String item) {
        String text = item.trim();
        if (text.isEmpty() || text.startsWith("(")) return null;
        String leader = wordAt(text, 0);
        if (leader == null) return null;
        String leaderUpper = leader.toUpperCase(Locale.ROOT);
        if (NON_ENTITY_LEADERS.contains(leaderUpper)
                || JpaAliasTableResolver.CLAUSE_KEYWORDS.contains(leaderUpper)) {
            return null;
        }
        Matcher match = ITEM_REFERENCE.matcher(text);
        if (!match.find()) return null;
        return tableRef(
                match.group(1),
                nonNull(match.group(2)),
                nonNull(match.group(3)),
                false,
                text);
    }

    // ------------------------------------------------------------------
    // 全 SQL 的 FROM|JOIN 关键字项
    // ------------------------------------------------------------------

    /**
     * 全 SQL 的 `FROM|JOIN &lt;实体&gt; [AS] 别名` 扫描——覆盖面与既有 `TABLE_REFERENCE` 逐字一致
     * （含括号内子查询的 `JOIN &lt;实体&gt;` 与 `DELETE FROM &lt;实体&gt;`）。
     */
    private static List<TableRef> keywordRefs(String masked) {
        List<TableRef> result = new ArrayList<>();
        Matcher matcher = KEYWORD_REFERENCE.matcher(masked);
        while (matcher.find()) {
            TableRef ref = tableRef(
                    matcher.group(2),
                    nonNull(matcher.group(3)),
                    nonNull(matcher.group(4)),
                    "JOIN".equalsIgnoreCase(matcher.group(1)),
                    matcher.group());
            if (ref != null) result.add(ref);
        }
        return result;
    }

    // ------------------------------------------------------------------
    // 公共小工具
    // ------------------------------------------------------------------

    /**
     * 组装表引用：实体位落在子句关键字上时丢弃（`FROM WHERE` 之类不是表引用），
     * 别名捕获组取 `AS` 形态优先，落在 {@link JpaAliasTableResolver#CLAUSE_KEYWORDS} 上的词不算别名。
     */
    @Nullable
    private static TableRef tableRef(String entityName, String asAlias, String plainAlias,
                                     boolean isJoin, String raw) {
        if (JpaAliasTableResolver.CLAUSE_KEYWORDS.contains(entityName.toUpperCase(Locale.ROOT))) return null;
        String captured = asAlias.isEmpty() ? plainAlias : asAlias;
        String alias = !captured.isEmpty()
                && !JpaAliasTableResolver.CLAUSE_KEYWORDS.contains(captured.toUpperCase(Locale.ROOT))
                ? captured : null;
        return new TableRef(entityName, alias, isJoin, raw);
    }

    /** 读 {@code index} 起的标识符词（ASCII，与各正则的字符集一致）；不在标识符起首时返回 null。 */
    @Nullable
    private static String wordAt(String text, int index) {
        if (index >= text.length() || !isIdentifierStart(text.charAt(index))) return null;
        int end = index + 1;
        while (end < text.length() && isIdentifierChar(text.charAt(end))) end++;
        return text.substring(index, end);
    }

    private static boolean isIdentifierStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isIdentifierChar(char c) {
        return isIdentifierStart(c) || (c >= '0' && c <= '9');
    }

    /** Matcher 未命中捕获组时返回空串（Kotlin `groupValues[i]` 对未参与组给空串）。 */
    private static String nonNull(@Nullable String group) {
        return group == null ? "" : group;
    }
}
