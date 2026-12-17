// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/sql/MultiValueInput.kt 整文件移植
package cn.song.mybatisplus.visualizer.sql;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FR-0052 / D332：集合类型参数值的<b>多值输入</b>统一解析（纯逻辑、无平台依赖，可纯 JUnit）。
 *
 * ## 要解决的问题
 *
 * 「一个输入框装一个集合」这件事在面板里被复制成 5 份实现（{@code renderParamValue} 的 {@code inList} 分支 /
 * {@code RuntimeSlotValues.splitList} / {@code applyXmlForEachValues} / 历史快照召回 / iBatis {@code iterate}），
 * 能力靠「各条路径历史上碰巧做过什么」决定：单引号是 LIKE 场景顺手加的（{@link PreQuotedLiteral}），
 * 换行只有运行期占位与 iBatis 认，<b>双引号 5 处全不认</b>，<b>引号内的分隔符 5 处全拆断</b>。
 * 用户从 DBX 复制一列（换行）、从 JSON 入参拷一段（双引号）、从别处拷一整段 {@code IN ('a','b')}
 * （单引号 + 外壳）三种真实形态各撞一处。
 *
 * <p>本类是这 5 处<b>唯一</b>的拆分实现：调用点只保留「拿到的项怎么渲染」，不再各自 {@code split(",")}。</p>
 *
 * ## 三个入口
 *
 * <ul>
 * <li>{@link #parse}：拆分（含外壳剥离、JSON 数组、剥引号），上限 {@link RuntimeSlotValues#MAX_LOOP_ITEMS}；</li>
 * <li>{@link #normalize}：粘贴规范化（≥2 项才改写，见下）；</li>
 * <li>{@link #warnings}：诊断（未闭合引号 / 超限 / JSON 数组回退），<b>不静默</b>。</li>
 * </ul>
 *
 * ## 判定来源（每条都写清解决哪个输入形态，便于溯源）
 *
 * <ol>
 * <li>引号感知拆分：引号内的 {@code ,} / 换行不拆（{@code 'a,b',c} → 两项）。</li>
 * <li>剥引号：整 token 被<b>同一对</b>引号完整包围才剥一层；内部 {@code ''} / {@code ""} 还原为一层。
 *     单引号这一档<b>复用</b> {@link PreQuotedLiteral}（全链唯一实现），本类不另立第二套单引号语义。</li>
 * <li>只有 token 首字符进引号态（dbx {@code sqlInListPaste.ts:106} 口径）：{@code it's} / {@code a'b} 这类词中
 *     撇号按普通文本处理，不会被判成「未闭合引号」把后文全吞掉。</li>
 * <li>双引号内 {@code \} 跳过一个字符（dbx {@code sqlParameters.ts:353} 口径）：JSON 粘过来的 {@code "a\"b"}
 *     必须能活；<b>单引号内不认 {@code \}</b>（SQL 标准靠双写，{@code \} 是 MySQL 族方言特例，属渲染层职责，
 *     见计划 §九「不做方言反斜杠双写」）。</li>
 * <li>未闭合引号：原样保留该 token + 一条 ℹ（比 dbx 的「静默当文本」严，不退回去）。</li>
 * <li>外壳剥离前置（dbx {@code stripLeadingInKeyword:78} / {@code stripOuterParentheses:157} /
 *     引号感知的 {@code hasSingleWrappingParentheses:165}）：用户从别处复制一整段 {@code IN ('a','b')}
 *     是最常见形态；括号判定必须引号感知，否则 {@code ('a)b')} 会被误剥。</li>
 * <li>粘贴闸门（dbx {@code sqlInListPaste.ts:38} 的 {@code not-list} 语义）：{@link #normalize} 解析出 <b>≥2 项</b>才改写，
 *     单值（{@code O'Reilly}、一句带逗号的普通话）原样插入——改写普通粘贴有误伤风险，只能靠这条兜。</li>
 * <li>JSON 数组整段（D332-D3）：轻量扫描，<b>不引 Jackson</b>（扫描风格与 {@code ui/ParamImportParser} 同源）。</li>
 * </ol>
 *
 * ## 明确不做（计划 §九，防止后人又抄回来）
 *
 * <ul>
 * <li>不把裸 {@code null} 猜成 SQL {@code NULL}（{@code NULL} 是渲染层 {@code ValueType.NULL} 的职责，要 NULL 请在下拉里选）；</li>
 * <li>不做方言反斜杠双写（tokenizer 只管拆与剥，{@code \} 的方言语义属 {@code ParameterReplacer.literal}）；</li>
 * <li>不做 SQL 表达式求值（{@code 'a' || ','} 这类拼接不进）。</li>
 * </ul>
 */
public final class MultiValueInput {

    private MultiValueInput() {
    }

    // ------------------------------------------------------------------
    // 对外三入口
    // ------------------------------------------------------------------

    /**
     * 拆分：引号外按 {@code ,} / {@code ，} / 换行分割；成对 {@code '…'} / {@code "…"} 剥一层；空项丢弃（引号内的空串保留）。
     *
     * <p>上限取 {@link RuntimeSlotValues#MAX_LOOP_ITEMS}：面板里一次粘贴几千项会把渲染卡死（D-7 同源理由）。
     * 需要「一项都不丢」的场景用 {@link #tokenize}（{@code RuntimeSlotValues.splitList} 与 {@link #normalize} 就是），
     * 由调用方自己按上限给<b>显式</b>提示——截断发生在解析层时，「值过多」那条提示会变成不可达代码。</p>
     */
    @NotNull
    public static List<String> parse(@NotNull String text) {
        List<String> items = tokenize(text);
        int limit = RuntimeSlotValues.MAX_LOOP_ITEMS;
        return items.size() <= limit ? items : new ArrayList<>(items.subList(0, limit));
    }

    /**
     * 规范化（粘贴用）：拆出来再按 {@code ,} 重拼，保证单行控件里也不会丢项。
     *
     * <p><b>≥2 项闸门</b>：只拆出 1 项时<b>原样返回</b>（{@code O'Reilly} 粘贴后不该变成别的东西）。单行控件上
     * 一次粘贴就是用户的一次完整输入，我们没有任何「用户想改写」的信号——dbx 的同类能力是显式
     * 命令（工具栏/菜单，快捷键默认空），正说明改写普通粘贴有误伤风险。</p>
     *
     * <p>重拼时对「会被二次拆断」的项补单引号（项内含分隔符 / 首尾空白 / 首尾是引号字符），
     * 否则 {@code 'a,b',c} 规范化成 {@code a,b,c} 再解析就变成三项——粘贴是<b>幂等</b>操作，不能引入新语义。</p>
     */
    @NotNull
    public static String normalize(@NotNull String text) {
        List<String> items = tokenize(text);
        if (items.size() < 2) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(quoteIfNeeded(items.get(i)));
        }
        return sb.toString();
    }

    /**
     * 诊断：未闭合引号、超限、JSON 数组回退按 ℹ 返回（空表 = 无需提示）。
     *
     * <p>与 {@link #parse} 分开是刻意的：拆分是每次渲染都跑的热路径，诊断只在粘贴/应用这类低频动作里取。</p>
     */
    @NotNull
    public static List<String> warnings(@NotNull String text) {
        Scan scan = scan(text);
        List<String> notes = new ArrayList<>(scan.notes);
        if (scan.items.size() > RuntimeSlotValues.MAX_LOOP_ITEMS) {
            notes.add("多值过多（" + scan.items.size() + " 项，上限 " + RuntimeSlotValues.MAX_LOOP_ITEMS
                    + "），只取前 " + RuntimeSlotValues.MAX_LOOP_ITEMS + " 项");
        }
        // distinct（保持首现序）
        LinkedHashSet<String> distinct = new LinkedHashSet<>(notes);
        return new ArrayList<>(distinct);
    }

    // ------------------------------------------------------------------
    // 拆分内核（不截断：上限判定留在调用方）
    // ------------------------------------------------------------------

    /**
     * 全量拆分（不截断）。
     *
     * <p>{@code RuntimeSlotValues.splitList} 走这里而不是 {@link #parse}：它下游有三处「超限即拒绝并提示」
     * （{@code RuntimeSlotValues.validate} / {@code ParameterReplacer.fillValueSlot} / {@code fillLoopSlot}），
     * 解析层先截断会让那三处永远不可达，「值过多」变成静默少展开。</p>
     */
    @NotNull
    public static List<String> tokenize(@NotNull String text) {
        return scan(text).items;
    }

    /** 一次扫描的产物：拆出来的项 + 诊断（诊断不含超限，超限由 {@link #warnings} 按全量项数补）。 */
    private static final class Scan {
        final List<String> items;
        final List<String> notes;

        Scan(List<String> items, List<String> notes) {
            this.items = items;
            this.notes = notes;
        }
    }

    private static Scan scan(String text) {
        List<String> notes = new ArrayList<>();
        String body = stripOuterParens(stripLeadingInKeyword(text.trim()));
        if (body.isEmpty()) {
            return new Scan(List.of(), notes);
        }
        List<String> json = jsonArrayItems(body, notes);
        if (json != null) {
            return new Scan(json, notes);
        }
        return splitTokens(body, notes);
    }

    // ------------------------------------------------------------------
    // 规则 6：外壳剥离（IN / NOT IN + 多层括号）
    // ------------------------------------------------------------------

    /**
     * 吃掉整段前置的 {@code IN} / {@code NOT IN} 关键字。
     *
     * <p>比 dbx 的 {@code /^(?:not\s+)?in\b\s*([\s\S]*)$/i} 严一档：<b>要求关键字后紧跟 {@code (}</b>。
     * dbx 那条会把值本身叫 {@code in} 的粘贴吃掉一半（{@code in,out} → {@code out}），而 {@code IN} 后面不接括号的
     * SQL 本来也不成立（{@code IN 'a'} 是语法错），故这里以「不误伤值」优先。</p>
     */
    private static String stripLeadingInKeyword(String text) {
        Matcher m = LEADING_IN_KEYWORD.matcher(text);
        if (!m.find()) {
            return text;
        }
        return text.substring(m.end()).trim();
    }

    /** 剥多层括号外壳；{@link #hasSingleWrappingParens} 保证 {@code (a),(b)} 这种「首尾是括号但不止一层」不被剥。 */
    private static String stripOuterParens(String input) {
        String text = input.trim();
        while (text.length() >= 2
                && text.charAt(0) == '('
                && text.charAt(text.length() - 1) == ')'
                && hasSingleWrappingParens(text)) {
            text = text.substring(1, text.length() - 1).trim();
        }
        return text;
    }

    /**
     * 整段是否<b>恰好</b>被一对外层括号包住（引号感知 + 深度判定）。
     *
     * <p>引号感知是必需的：{@code ('a)b')} 里的 {@code )} 是值的一部分，若按字符计数会提前把深度打到 0，
     * 于是误判「不止一层」而拒绝剥壳——用户从别处拷来的 {@code IN ('a)b','c')} 就拆不干净。</p>
     */
    private static boolean hasSingleWrappingParens(String text) {
        int depth = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\'' || c == '"') {
                i = skipQuoted(text, i);
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0 && i != text.length() - 1) {
                    return false;
                }
            }
            i++;
        }
        return depth == 0;
    }

    /**
     * 从 {@code start}（引号字符本身）跳到该引号段之后。
     *
     * <p>双写 {@code ''} / {@code ""} 吞成一段（拆分阶段保留原文，剥引号时再还原一层——与 dbx 的
     * {@code splitPasteTokens} 同口径）；双引号内的 {@code \} 跳过一个字符（规则 4）。未闭合时返回末尾，
     * 由调用方按「未闭合」处理。</p>
     */
    private static int skipQuoted(String text, int start) {
        char quote = text.charAt(start);
        int i = start + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (quote == '"' && c == '\\' && i + 1 < text.length()) {
                i += 2;
                continue;
            }
            if (c == quote) {
                if (i + 1 < text.length() && text.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return text.length();
    }

    // ------------------------------------------------------------------
    // 规则 8（D332-D3）：JSON 数组整段
    // ------------------------------------------------------------------

    /**
     * {@code ["a","b"]} 整段粘贴：轻量扫描取元素，<b>不引 Jackson</b>。
     *
     * <p>只接受「能一对一映射成值」的元素：字符串 / 数字 / {@code true} / {@code false} / {@code null}（{@code null} 按
     * <b>文本</b>保留，不猜 SQL {@code NULL}，见类头「明确不做」）。遇到嵌套对象/数组、非法标量或未闭合
     * 引号就<b>整段放弃</b>（返回 null）交回普通拆分并留一条 ℹ——半懂半猜会把用户的数据改坏。</p>
     */
    private static List<String> jsonArrayItems(String body, List<String> notes) {
        if (body.length() < 2 || body.charAt(0) != '[' || body.charAt(body.length() - 1) != ']') {
            return null;
        }
        String inner = body.substring(1, body.length() - 1);
        List<String> items = new ArrayList<>();
        int i = 0;
        while (i < inner.length()) {
            while (i < inner.length() && (Character.isWhitespace(inner.charAt(i)) || inner.charAt(i) == ',')) {
                i++;
            }
            if (i >= inner.length()) {
                break;
            }
            char c = inner.charAt(i);
            if (c == '"') {
                int end = skipQuoted(inner, i);
                if (end > inner.length() || end <= i + 1 || inner.charAt(end - 1) != '"') {
                    notes.add(JSON_FALLBACK_NOTE);
                    return null;
                }
                items.add(unescapeJson(inner.substring(i + 1, end - 1).replace("\"\"", "\"")));
                i = end;
            } else if (c == '{' || c == '[') {
                notes.add(JSON_FALLBACK_NOTE);
                return null;
            } else {
                int start = i;
                while (i < inner.length() && inner.charAt(i) != ',') {
                    i++;
                }
                String raw = inner.substring(start, i).trim();
                if (raw.isEmpty() || !JSON_SCALAR.matcher(raw).matches()) {
                    notes.add(JSON_FALLBACK_NOTE);
                    return null;
                }
                // 裸标量（数字 / true / false / null）原样作值：文本层不猜类型，交给渲染层按
                // hint 决定引号——与「不做裸 null → SQL NULL」同一口径。
                items.add(raw);
            }
        }
        return items;
    }

    // ------------------------------------------------------------------
    // 规则 1-5：引号感知拆分 + 剥引号
    // ------------------------------------------------------------------

    private static Scan splitTokens(String body, List<String> notes) {
        List<String> items = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        Character quote = null;
        int i = 0;
        while (i < body.length()) {
            char c = body.charAt(i);
            if (quote != null) {
                char open = quote;
                current.append(c);
                // 规则 4：双引号内 `\` 跳过一个字符（单引号内不认，SQL 标准靠双写）
                if (open == '"' && c == '\\' && i + 1 < body.length()) {
                    current.append(body.charAt(i + 1));
                    i += 2;
                    continue;
                }
                if (c == open) {
                    if (i + 1 < body.length() && body.charAt(i + 1) == open) {
                        current.append(open); // 双写：原文保留，剥引号时再还原一层
                        i += 2;
                        continue;
                    }
                    quote = null;
                }
                i++;
                continue;
            }
            // 规则 3：只有 token 首字符（前面只有空白）才进引号态
            if ((c == '\'' || c == '"') && current.toString().isBlank()) {
                quote = c;
                current.append(c);
                i++;
                continue;
            }
            if (isDelimiter(c)) {
                pushToken(current, items);
                i++;
                continue;
            }
            current.append(c);
            i++;
        }
        if (quote != null) {
            notes.add(UNCLOSED_QUOTE_NOTE);
        }
        pushToken(current, items);
        return new Scan(items, notes);
    }

    private static void pushToken(StringBuilder raw, List<String> sink) {
        String text = raw.toString();
        raw.setLength(0);
        if (text.isBlank()) {
            return;
        }
        sink.add(stripTokenQuotes(text.trim()));
    }

    /**
     * 规则 2：整 token 被同一对引号完整包围才剥一层，内部双写还原一层。
     *
     * <p>判据刻意取「首字符 == 末字符 == 引号」而不是「扫描器认为引号完整闭合」：{@code 'a\'b'} 在单引号
     * 不认 {@code \} 的口径下第 3 个字符就把引号段关掉了，若按扫描器判据就剥不掉外层引号，值里会留下
     * 首尾两个引号（用户看到 {@code IN ('''a\'b''')} 那种翻倍形态）。</p>
     */
    private static String stripTokenQuotes(String token) {
        if (token.length() >= 2 && token.charAt(0) == '\'' && token.charAt(token.length() - 1) == '\'') {
            // 单引号唯一实现是 PreQuotedLiteral（渲染侧同源），这里只做多 token 版复用
            return PreQuotedLiteral.stripQuotes(token).replace("''", "'");
        }
        if (token.length() >= 2 && token.charAt(0) == '"' && token.charAt(token.length() - 1) == '"') {
            return unescapeJson(token.substring(1, token.length() - 1).replace("\"\"", "\""));
        }
        return token;
    }

    /** JSON 串内转义还原（最小集，与 {@code ui/ParamImportParser.unescape} 同口径）；未知转义去反斜杠留字符。 */
    private static String unescapeJson(String inner) {
        if (inner.indexOf('\\') < 0) {
            return inner;
        }
        StringBuilder sb = new StringBuilder(inner.length());
        int i = 0;
        while (i < inner.length()) {
            char c = inner.charAt(i);
            if (c == '\\' && i + 1 < inner.length()) {
                char escaped = inner.charAt(i + 1);
                switch (escaped) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    default -> sb.append(escaped);
                }
                i += 2;
                continue;
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // 规范化重拼
    // ------------------------------------------------------------------

    /**
     * 重拼时给「会被二次拆断」的项补引号：项内含分隔符、首尾有空白、首尾是引号字符、或为空串。
     *
     * <p>反例（不补引号的后果）：{@code 'a,b',c} 解析成两项 {@code a,b} / {@code c}，直接 join 成 {@code a,b,c}，
     * 再解析就是三项——粘贴一次多出一个值，用户无从察觉。</p>
     */
    private static String quoteIfNeeded(String value) {
        boolean needsQuote = value.isEmpty()
                || value.chars().anyMatch(ch -> isDelimiter((char) ch))
                || !value.equals(value.trim())
                || value.charAt(0) == '\''
                || value.charAt(0) == '"'
                || value.charAt(value.length() - 1) == '\''
                || value.charAt(value.length() - 1) == '"';
        if (!needsQuote) {
            return value;
        }
        return "'" + value.replace("'", "''") + "'";
    }

    // ------------------------------------------------------------------
    // 常量
    // ------------------------------------------------------------------

    /** 分隔符（D332-D1 拍板：`;` 不在内——它在 SQL/存储过程语境另有含义）。 */
    private static boolean isDelimiter(char c) {
        return c == ',' || c == '，' || c == '\n' || c == '\r';
    }

    /** 整段前置 {@code IN} / {@code NOT IN}：关键字后必须紧跟 {@code (}（见 {@link #stripLeadingInKeyword} 的宽严取舍）。 */
    private static final Pattern LEADING_IN_KEYWORD =
            Pattern.compile("^(?:not\\s+)?in\\b\\s*(?=\\()", Pattern.CASE_INSENSITIVE);

    /** JSON 数组元素允许的裸标量形态（字符串走引号分支，不走这里）。 */
    private static final Pattern JSON_SCALAR =
            Pattern.compile("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?|true|false|null");

    private static final String UNCLOSED_QUOTE_NOTE = "有未闭合的引号，已按原文保留";

    private static final String JSON_FALLBACK_NOTE = "JSON 数组里有无法表示的元素，已按普通文本拆分";
}
