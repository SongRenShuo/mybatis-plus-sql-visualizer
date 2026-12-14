// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlReadability.kt
// （object → final class + static；private data class Break → private record）
package cn.song.mybatisplus.visualizer.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * D335 预览可读性最小补丁（纯展示层）。
 *
 * <p>{@link #softWrap} 只在预览展示位调用：按 SQL 语句结构（子句 / 逗号清单 / 动态标签）给出折行与缩进提示。
 * 它<b>只插入换行与缩进字符</b>，不改写原 SQL 的任何字符，也不参与解析、复制、执行、分享链——
 * 复制产物仍取编辑器文档里的原 SQL 字符串（见 {@code SqlPreviewPanel.copySql} /
 * {@code CopyExecutableSqlAction.assembleProduct}），因此逐字不受本展示补丁影响。</p>
 *
 * <p>不做完美排版、不新增设置项、不写项目配置：宽度是函数参数，视图侧用一个固定默认值即可。</p>
 */
public final class SqlReadability {

    /** 视图侧默认折行宽度（字符数）；调用方可按展示位实际宽度传参。 */
    public static final int DEFAULT_WIDTH = 96;

    /** 续行缩进提示（只加在展示文本上，不写回文档）。 */
    private static final String INDENT = "    ";

    private static final Pattern CLAUSE = Pattern.compile(
        "\\b(?:SELECT|FROM|WHERE|AND|OR|JOIN|ON|LEFT|RIGHT|INNER|OUTER|FULL|CROSS|"
            + "GROUP\\s+BY|ORDER\\s+BY|HAVING|LIMIT|OFFSET|SET|VALUES|WITH|"
            + "UNION(?:\\s+ALL)?|INSERT\\s+INTO|UPDATE|DELETE\\s+FROM|"
            + "CASE|WHEN|THEN|ELSE|END)\\b",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** MyBatis 动态标签：整段保护，折行只允许落在标签开始之前。 */
    private static final Pattern TAG = Pattern.compile(
        "<(?:if|foreach|choose|when|otherwise|trim|where|set|bind|include|sql)\\b",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** 折行候选点：位置 + 优先级（Kotlin private data class Break → record）。 */
    private record Break(int pos, int priority) {
    }

    private SqlReadability() {
    }

    /**
     * 按语句结构给出软折行后的<b>展示文本</b>（纯函数：不改入参、不依赖 UI）。
     *
     * <ul>
     * <li>每行本身不超过 {@code width} 时逐字返回原文（短 SQL 零变化）；</li>
     * <li>折行点优先级：子句 / 动态标签 &gt; 逗号 &gt; 空白；长词硬断兜底；</li>
     * <li>字符串字面量、{@code #{}} / {@code ${}} 占位、{@code <if>} 等动态标签、{@code --} 注释内部绝不落折行点；</li>
     * <li>输出去掉本函数插入的 {@code \n} + 缩进后与输入逐字相同。</li>
     * </ul>
     */
    public static String softWrap(String sql) {
        return softWrap(sql, DEFAULT_WIDTH);
    }

    /** Kotlin 默认参数等价重载：{@code width} 缺省 {@link #DEFAULT_WIDTH}。 */
    public static String softWrap(String sql, int width) {
        if (width <= 0 || sql.isEmpty()) return sql;
        StringBuilder out = new StringBuilder(sql.length() + 32);
        String[] lines = sql.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            if (index > 0) out.append('\n');
            out.append(wrapLine(lines[index], width));
        }
        return out.toString();
    }

    private static String wrapLine(String line, int width) {
        if (line.length() <= width) return line;
        boolean[] protectedMask = protectionMask(line);
        List<Break> candidates = breakCandidates(line, protectedMask);
        StringBuilder out = new StringBuilder();
        int start = 0;
        while (true) {
            int indentLen = start == 0 ? 0 : INDENT.length();
            int allowance = Math.max(width - indentLen, 1);
            if (line.length() - start <= allowance) break;
            int hardLimit = Math.min(start + allowance, line.length());
            Break chosen = null;
            Break structural = null;
            Break fallback = null;
            for (Break candidate : candidates) {
                if (candidate.pos() <= start || candidate.pos() > hardLimit || protectedMask[candidate.pos()]) continue;
                if (candidate.priority() >= 2) {
                    // 结构化折行点（子句 / 动态标签）优先且取窗口内最靠前者，让 FROM / WHERE / ORDER BY 各自顶格；
                    // 取靠后点会把 `updated_at FROM` 挤在同一行，违背按子句折行的语义。
                    if (structural == null || candidate.pos() < structural.pos()) structural = candidate;
                }
                if (fallback == null || candidate.pos() < fallback.pos()) fallback = candidate;
            }
            // 没有结构化点时才退到逗号、空白，绝不在受保护区段内落点。
            chosen = structural != null ? structural : fallback;
            int cut = chosen != null ? chosen.pos() : safeHardCut(line, protectedMask, start, hardLimit);
            if (cut <= start) break;
            out.append(line, start, cut);
            out.append('\n').append(INDENT);
            start = cut;
        }
        out.append(line, start, line.length());
        return out.toString();
    }

    private static List<Break> breakCandidates(String line, boolean[] protectedMask) {
        List<Break> out = new ArrayList<>();
        Matcher clauseMatcher = CLAUSE.matcher(line);
        while (clauseMatcher.find()) {
            int pos = clauseMatcher.start();
            if (pos > 0 && !protectedMask[pos]) out.add(new Break(pos, 3));
        }
        Matcher tagMatcher = TAG.matcher(line);
        while (tagMatcher.find()) {
            int pos = tagMatcher.start();
            if (pos > 0 && !protectedMask[pos]) out.add(new Break(pos, 3));
        }
        for (int i = 0; i < line.length(); i++) {
            if (protectedMask[i]) continue;
            char c = line.charAt(i);
            if (c == ',') {
                if (i + 1 < line.length()) out.add(new Break(i + 1, 2));
            } else if (c == ' ' || c == '\t') {
                if (i + 1 < line.length() && !Character.isWhitespace(line.charAt(i + 1))) out.add(new Break(i + 1, 1));
            }
        }
        return out;
    }

    /** 受保护区间掩码：字面量 / 占位符 / 动态标签 / 行注释内部为 true，F1 折行不落在这里。 */
    private static boolean[] protectionMask(String line) {
        boolean[] mask = new boolean[line.length()];
        int i = 0;
        while (i < line.length()) {
            if (line.charAt(i) == '-' && i + 1 < line.length() && line.charAt(i + 1) == '-') {
                while (i < line.length()) mask[i++] = true;
            } else if (line.charAt(i) == '\'') {
                mask[i++] = true;
                while (i < line.length()) {
                    mask[i] = true;
                    if (line.charAt(i) == '\'') {
                        if (i + 1 < line.length() && line.charAt(i + 1) == '\'') {
                            mask[++i] = true;
                            i++;
                            continue;
                        }
                        i++;
                        break;
                    }
                    i++;
                }
            } else if ((line.charAt(i) == '#' || line.charAt(i) == '$')
                && i + 1 < line.length() && line.charAt(i + 1) == '{') {
                mask[i++] = true;
                mask[i++] = true;
                int depth = 1;
                while (i < line.length() && depth > 0) {
                    mask[i] = true;
                    if (line.charAt(i) == '{') depth++;
                    else if (line.charAt(i) == '}') depth--;
                    i++;
                }
            } else if (line.charAt(i) == '<' && i + 1 < line.length()
                && (Character.isLetter(line.charAt(i + 1)) || line.charAt(i + 1) == '/')) {
                i++; // '<' 本身不保护：折行点允许落在标签开始之前，标签内容整体保护
                while (i < line.length() && line.charAt(i) != '>') mask[i++] = true;
                if (i < line.length()) mask[i++] = true;
            } else {
                i++;
            }
        }
        return mask;
    }

    /**
     * 无结构化折行点时的兜底：优先在空白/逗号后断，绝不在受保护区间内部硬断。
     * 整段受保护（如超宽动态标签）时返回 -1——宁可超宽也不切断标签，守住 D335 红线。
     */
    private static int safeHardCut(String line, boolean[] protectedMask, int start, int limit) {
        for (int i = limit; i >= start + 1; i--) {
            if (!protectedMask[i] && (Character.isWhitespace(line.charAt(i - 1)) || line.charAt(i - 1) == ',')) return i;
        }
        for (int i = limit; i >= start + 1; i--) {
            if (!protectedMask[i]) return i;
        }
        return -1;
    }
}
