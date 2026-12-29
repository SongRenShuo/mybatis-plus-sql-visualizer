// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format/MyBatisSqlTextFormatter.kt 移植
// （Kotlin `object` → 全静态工具类；`internal` → public；Kotlin `String.lines()`/`trim()`/`takeWhile` 等
//  扩展函数按语义逐个落到 Java 等价物，`lines()` 单独实现以保「\r\n|\n|\r 分隔且保留尾空行」的平台语义）
package cn.song.mybatisplus.visualizer.ui.format;

import cn.song.mybatisplus.visualizer.ui.highlight.SqlFormatter;
import cn.song.mybatisplus.visualizer.xml.SecureXml;
import kotlin.Pair;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MyBatis 源码 SQL 文本格式化器（FR-0068）：语句体文本 → 重排文本，供「就地格式化」写回。
 *
 * <p>与 {@link SqlFormatter}（预览侧）的分工：本类只负责 <b>MyBatis 动态标签骨架保持</b>——
 * {@code <if>/<foreach>/<where>/<trim>/<set>/<choose>/<bind>} 等标签行原样保留（含属性与相对顺序），
 * 只重排标签<b>之间</b>与标签<b>内部</b>的 SQL 文本段（走既有 {@link SqlFormatter#format(String)} 内核，
 * {@code #{}}/{@code ${}} 占位原子段保护随内核生效——{@code ${}} 内空白经原文切片修复后逐字节保留）。</p>
 *
 * <h2>红线（{@code docs/调研报告/20261229-1816-MyBatis解析层空白安全边界-调研报告.md} §5，全实测证据）</h2>
 * <ul>
 * <li><b>R1/L-1</b>：{@code ${…}} 内部空白逐字节原样——格式化前后 {@code ${}} 占位符原文序列一致
 * （{@link #placeholdersOf}），不一致即拒绝写回（{@link #safetyCheck} 拦截）；</li>
 * <li><b>R2/L-11</b>：{@code <where>}/{@code <trim prefixOverrides>} 内容<b>首个 {@code AND}/{@code OR}
 * 与其后第一个空白字符</b>保持原形态——{@code WhereSqlNode.prefixList} 硬编码 8 项
 * {@code AND␠/AND\n/AND\r/AND\t}，删空（B5）或改形态都可能不命中；{@code <trim>} 的 overrides 是用户写的、
 * 无换行兜底（B11）；实现：这类段内首个 {@code AND}/{@code OR} 与下一 token 的间距原样带出
 * （{@link #emitWithWhereBoundary}）；</li>
 * <li><b>R3/K3</b>：{@code <set>}/{@code <trim suffixOverrides>} 内<b>逗号只能在行尾</b>——检测到
 * leading-comma 风格（{@code ,} 在行首）的段<b>整段不重排</b>（B10 实测：leading-comma 让
 * {@code endsWith(",")} 判定失败）；</li>
 * <li><b>R4/L-6</b>：{@code <script>} 精确 {@code startsWith("<script>")}（多一个空格整段漏进 SQL）——
 * 本类不处理 {@code <script>} 外壳（action 层负责，见 {@link FormatSourceSqlAction}），但对外壳形态提供校验
 * （{@link #scriptShellIssue}）；</li>
 * <li><b>R5/K9</b>：不产生跨 SqlNode 边界的 token 拆分——文本段内 token 不跨段是输入保证（MyBatis 侧语义），
 * 本类的安全闸门（{@link #safetyCheck}）用占位符序列 + 折叠空白 SQL 对比兜底。</li>
 * </ul>
 *
 * <h2>安全闸门（调研报告 §6.2，用户拍板采纳）</h2>
 *
 * <p>{@link #safetyCheck}：格式化前后各解析一遍（XML 动态形态），比较四元指纹——
 * ① 占位符原文序列（{@code #{}}/{@code ${}} 内容逐字节，兜 R1/L-1/L-2）；
 * ② 动态标签骨架（元素名+属性名值对+父子路径，文档序，兜 L-5）；
 * ③ 归一化 SQL（折叠空白后的非占位文本，等价于报告的「折叠指纹」，忽略允许动的空白）；
 * ④ {@code <where>}/{@code <set>}/{@code <trim>} 的 overrides 命中长度（用仓内
 * {@code cn.song.mybatisplus.visualizer.xml.TrimSqlNode} 同构逻辑，兜 K3/K4/K5）。
 * 任一不一致 → 放弃写回（action 层不落任何字符）。</p>
 *
 * <p>纯函数（无 PSI / 无平台依赖），输入即语句体原文，输出即写回文本；缩进基线由调用方
 * （action 层）负责——本类产出「0 基线」文本，调用方再统一加行首缩进。</p>
 */
public final class MyBatisSqlTextFormatter {

    private MyBatisSqlTextFormatter() {
    }

    /** MyBatis 动态 SQL 标签集合（对齐 XmlScriptBuilder 分派面 + trim 族 + bind）。 */
    private static final Set<String> DYNAMIC_TAGS = Set.of(
            "if", "foreach", "where", "set", "trim", "choose", "when", "otherwise", "bind");

    /** prefixOverrides 语义标签（内容首部 overrides 匹配敏感——R2/L-12）。 */
    private static final Set<String> PREFIX_OVERRIDE_TAGS = Set.of("where", "trim");

    /** suffixOverrides 语义标签（内容尾部逗号匹配敏感——R3/K3）。 */
    private static final Set<String> SUFFIX_OVERRIDE_TAGS = Set.of("set", "trim");

    /** R2 的 `AND|OR + 空白` 前缀探针（只取首部的那个空白字符）。 */
    private static final Pattern LEADING_AND_OR_WS =
            Pattern.compile("^(AND|OR)(\\s)", Pattern.CASE_INSENSITIVE);

    /** R2 落点：`AND|OR + 空白 + 余文` 三段拆分（DOTALL 让余文可含换行）。 */
    private static final Pattern LEADING_AND_OR_REST =
            Pattern.compile("^(AND|OR)(\\s)(.*)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /** 折叠指纹用：标签边界旁的空白归一（§5.2：文本节点首尾空白可自由动）。 */
    private static final Pattern WS_BEFORE_LT = Pattern.compile("\\s+<");

    /** 折叠指纹用：`>` 之后的空白归一。 */
    private static final Pattern WS_AFTER_GT = Pattern.compile(">\\s+");

    /** 折叠指纹用：其余空白 run 折叠成单空格。 */
    private static final Pattern WS_RUN = Pattern.compile("\\s+");

    /**
     * 格式化语句体文本。
     *
     * @param text 语句体原文（XML 语句体 / 注解 {@code <script>} 内文本，实体已按原样保留）
     * @return 重排后文本（0 缩进基线；空文本原样返回）
     */
    public static String format(String text) {
        if (text.isBlank()) return text;
        // 语句体在源码里天然整体内移一层（XML 语句体缩进）——先剥公共缩进，产出真正的 0 基线文本，
        // 外层缩进由调用方统一加回；否则段内缩进会与调用方缩进叠加成双倍
        String normalized = dedent(text);
        // 不含 `<` 的纯文本 → 整段走内核（最常见形态零 DOM 开销）
        if (!normalized.contains("<")) return SqlFormatter.format(normalized).trim();
        // 含 `<` 但不是动态块（如 `a < b` 的比较谓词）→ 解析失败回落，不猜
        String wrapped = wrap(normalized);
        Document document = tryParse(wrapped);
        if (document == null) return fallback(normalized);
        Element root = document.getDocumentElement();
        if (root == null) return fallback(normalized);
        // 标签原文提取的基准：包装文本与原文本的偏移恒定（前缀长度），解析成功后按偏移映射
        int sourceStart = wrapped.indexOf(normalized);
        anchorSourceOffsets(document, wrapped, sourceStart);
        sbSource.set(new Pair<>(document, wrapped));
        try {
            StringBuilder sb = new StringBuilder(normalized.length() + 64);
            appendNode(root, sb, new FormatContext());
            String result = sb.toString().trim();
            if (result.isEmpty()) return fallback(normalized);
            // 安全闸门：指纹不一致 → 放弃（返回**剥公共缩进后的原文**，绝不静默改语义）。
            // 必须 trim：调用方按 `dedent(body).trim()` 做「已是最简」判定，返回未 trim 的
            // 文本会被判成「有变化」→ 产生只有空白变化的假写回，且每次再格式化都多一行空行
            // （真机红线反例 `<where>AND(...)` 实测：写回后空行无限增长、不幂等）
            if (!safetyCheck(normalized, result)) return normalized.trim();
            return result;
        } finally {
            sbSource.remove();
        }
    }

    private static String fallback(String text) {
        return SqlFormatter.format(text).trim();
    }

    /**
     * 剥掉<b>公共缩进</b>（所有非空行的最小前导空白）：让 {@link #format} 的输入输出都以 0 列为基线。
     * 调用方（action 层）负责把外层缩进加回；「已是最简形态」判定也按本函数的形态比。
     */
    public static String dedent(String text) {
        List<String> lines = lines(text);
        int base = Integer.MAX_VALUE;
        boolean seen = false;
        for (String line : lines) {
            if (line.isBlank()) continue;
            seen = true;
            int width = leadingWidth(line);
            if (width < base) base = width;
        }
        if (!seen) return text; // Kotlin `minOrNull() ?: return text`
        if (base == 0) return text;
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append('\n');
            String line = lines.get(i);
            sb.append(line.substring(Math.min(base, line.length())));
        }
        return sb.toString();
    }

    /**
     * 包一层根元素供 DOM 解析：语句体本身可能是片段（多个文本段 + 多个动态标签并列），
     * XML 要求单根。包装标签用不会与 MyBatis 标签撞名的占位名（<b>根标签必须自带闭合 {@code >}</b>，
     * 否则首段文本会被解析器并入标签名 → 全部回落）；解析后只取其子节点。
     */
    private static String wrap(String text) {
        return "<__mpsv_fmt__>" + text + "</__mpsv_fmt__>";
    }

    // ------------------------------------------------------------------
    // 标签原文提取（骨架逐字节保持的元数据）
    // ------------------------------------------------------------------

    /** 元素源起点（{@code <} 偏移，锚在包装文本坐标系）的 UserData 键。 */
    private static final String KEY_SOURCE_START = "mpsv.fmt.sourceStart";

    /** 当前格式化会话的（Document → 源文本）绑定；线程内会话，{@link #format} 入口/出口配对。 */
    private static final ThreadLocal<Pair<Document, String>> sbSource = new ThreadLocal<>();

    private static String sourceText(Document doc) {
        Pair<Document, String> binding = sbSource.get();
        if (binding == null) return null;
        // Kotlin `it.first === doc`：引用同一性比较
        return binding.getFirst() == doc ? binding.getSecond() : null;
    }

    /**
     * 按文本扫描锚定每个元素的 {@code <} 源偏移：顺序走一遍包装文本，
     * 每个 {@code <name}（非 {@code </}、非 {@code <!--}、非 {@code <?}）按文档序对应一个元素起始；
     * DOM 元素按 {@code documentElement} 深度优先遍历也是文档序——两边按序配对写 UserData。
     * （不做字符级 XML 语法重建，只认「标签开符」；合法性已由 {@link SecureXml} 校验。）
     */
    private static void anchorSourceOffsets(Document document, String source, int offsetInSource) {
        List<Element> order = new ArrayList<>();
        // 根元素（__mpsv_fmt__ 包装层）也是文档序里第一个「标签开符」，必须一并入列配对
        collectElements(document, order);
        int i = 0;
        for (Element element : order) {
            // 从上一个锚点向后找下一个「标签开符」（跳过结束标签/注释/CDATA/PI）
            while (i < source.length()) {
                if (source.charAt(i) == '<' && i + 1 < source.length()) {
                    char next = source.charAt(i + 1);
                    boolean isStartTag = next != '/' && next != '!' && next != '?';
                    if (isStartTag) {
                        element.setUserData(KEY_SOURCE_START, i, null);
                        i += 1;
                        break;
                    }
                }
                i++;
            }
            if (i >= source.length()) break;
        }
        // offsetInSource 仅用于校验包装前缀恒定（防御性；当前 wrap 实现前缀固定）
        if (offsetInSource < 0) {
            throw new IllegalStateException("包装文本前缀偏移非法: " + offsetInSource);
        }
    }

    /** 文档序深度优先收集全部元素（含根与嵌套；Document 节点本身不是元素不入列）。 */
    private static void collectElements(Node node, List<Element> out) {
        if (node instanceof Element element) out.add(element);
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            collectElements(children.item(i), out);
        }
    }

    // ------------------------------------------------------------------
    // 展开（文本段重排 + 骨架保持），带上下文红线
    // ------------------------------------------------------------------

    /** 展开上下文：当前所在动态标签的 overrides 敏感面（R2/R3 的作用域）。 */
    private static final class FormatContext {
        /** 是否处于 {@code <where>}/{@code <trim prefixOverrides>} 内（首个 AND/OR 边界敏感）。 */
        boolean prefixSensitive;
        /** 是否处于 {@code <set>}/{@code <trim suffixOverrides>} 内（逗号行尾敏感）。 */
        boolean suffixSensitive;
        /** prefix 敏感域内「首个 AND/OR 已处理」标记（只护首个）。 */
        boolean leadingAndOrSeen;
    }

    /** 递归展开：动态元素行原样保留；文本段走内核；混合时按行缩进拼接。 */
    private static void appendNode(Node node, StringBuilder sb, FormatContext ctx) {
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            // TEXT_NODE / CDATA_SECTION_NODE 是 Short 常量，按 nodeType 判定（不能用 `is` 比较常量）
            short type = child.getNodeType();
            if (type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE) {
                String value = child.getNodeValue();
                appendText(value == null ? "" : value, sb, ctx);
            } else if (child instanceof Element element) {
                appendElement(element, sb, ctx);
            }
            // 注释/处理指令：语句体内不出现，不重排不丢弃（保持域外）
        }
    }

    /** 动态标签行：起始标签原文 + 递归内部 + 结束标签原文，骨架逐字节保留。 */
    private static void appendElement(Element element, StringBuilder sb, FormatContext parentCtx) {
        String tagName = element.getTagName();
        if (!DYNAMIC_TAGS.contains(tagName)) {
            // 非动态标签（用户自定义/未知）：骨架原样保留（不猜语义）
            appendRaw(element, sb, parentCtx);
            return;
        }
        newlineIfNeeded(sb);
        sb.append(startTagSource(element));
        // R2/R3 作用域进入：overrides 敏感面只对**直接内容**生效（嵌套标签重置为自身敏感面）
        FormatContext ctx = new FormatContext();
        ctx.prefixSensitive = ("where".equals(tagName) || "trim".equals(tagName)) && hasPrefixOverrides(element);
        ctx.suffixSensitive = "set".equals(tagName) || "trim".equals(tagName);
        StringBuilder inner = new StringBuilder();
        appendNode(element, inner, ctx);
        String innerText = inner.toString();
        if (!innerText.isEmpty()) {
            sb.append(innerText);
            if (!innerText.endsWith("\n")) sb.append('\n');
        }
        appendIndentOf(element, sb);
        sb.append("</").append(tagName).append('>');
        sb.append('\n');
    }

    /** {@code <trim>} 是否带 prefixOverrides（带 → 内容首部 AND/OR 边界敏感；不带 → 只有 suffix 面敏感）。 */
    private static boolean hasPrefixOverrides(Element element) {
        if ("where".equals(element.getTagName())) return true;
        return !element.getAttribute("prefixOverrides").isBlank();
    }

    /** 未知标签：起始到结束整段原文保留（DOM 不保原文，按属性重建对齐常用形态）。 */
    private static void appendRaw(Element element, StringBuilder sb, FormatContext ctx) {
        newlineIfNeeded(sb);
        sb.append(startTagSource(element));
        StringBuilder inner = new StringBuilder();
        appendNode(element, inner, ctx);
        if (inner.length() > 0) {
            sb.append(inner);
            if (!endsWith(inner, '\n')) sb.append('\n');
            appendIndentOf(element, sb);
        }
        sb.append("</").append(element.getTagName()).append('>');
        sb.append('\n');
    }

    /**
     * 起始标签<b>原文提取</b>（不走 DOM 重建）：DOM 不保留属性间空白/引号形态，
     * 重建会改写用户源码（如 {@code collection='userIds'} 单引号 → 双引号、属性间空白归一），
     * 违反「骨架逐字节保留」红线。改为按原文本扫描：从该元素的源起点向后找闭合 {@code >}
     *（引号域内的 {@code >} 不算——MyBatis {@code test="a > b"} 合法且常见），返回原文切片。
     * 扫描只在已通过 {@link SecureXml} 合法性校验的文本上进行，必能找到闭合（否则解析已失败回落）。
     */
    private static String startTagSource(Element element) {
        Document owner = element.getOwnerDocument();
        String source = owner == null ? null : sourceText(owner);
        if (source == null) return rebuild(element);
        Object anchor = element.getUserData(KEY_SOURCE_START);
        if (!(anchor instanceof Integer)) return rebuild(element);
        int start = (Integer) anchor;
        Integer end = scanTagEnd(source, start);
        if (end == null) return rebuild(element);
        return source.substring(start, end);
    }

    /** DOM 重建兜底（仅当原文提取元数据缺失时；正常路径不达）。 */
    private static String rebuild(Element element) {
        StringBuilder sb = new StringBuilder("<").append(element.getTagName());
        NamedNodeMap attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String value = attr.getNodeValue();
            sb.append(' ').append(attr.getNodeName()).append("=\"")
                    .append(escapeAttr(value == null ? "" : value)).append('"');
        }
        sb.append('>');
        return sb.toString();
    }

    /**
     * 从 {@code start}（指向 {@code <}）扫描到本起始标记的闭合 {@code >} 之后：
     * 引号域（{@code '}/{@code "}）内的字符不参与判定——属性值里的 {@code >}
     *（{@code test="a > b"}）不提前闭合。
     */
    private static Integer scanTagEnd(String source, int start) {
        int i = start;
        Character quote = null;
        while (i < source.length()) {
            char c = source.charAt(i);
            Character q = quote;
            if (q != null) {
                if (c == q.charValue()) quote = null;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '>') {
                return i + 1;
            }
            i++;
        }
        return null;
    }

    private static String escapeAttr(String text) {
        return text
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace("\"", "&quot;")
                .replace("\n", "&#10;")
                .replace("\r", "&#13;")
                .replace("\t", "&#9;");
    }

    // ------------------------------------------------------------------
    // 文本段重排（红线 R2/R3 的落点）
    // ------------------------------------------------------------------

    /**
     * 文本段：走 {@link SqlFormatter#format} 内核并按段首行缩进对齐（基线取原段首行缩进）。
     *
     * <p>红线落点：</p>
     * <ul>
     * <li><b>R3</b>：suffix 敏感域（{@code <set>}/{@code <trim suffixOverrides>}）内检测 leading-comma
     * （{@code ,} 位于行首非空白）→ <b>整段原样保留</b>（B10：leading-comma 让 {@code endsWith(",")} 失配，
     * 重排后逗号仍删不掉且排版已变，风险大于收益）；</li>
     * <li><b>R2</b>：prefix 敏感域且本段是域内<b>首个</b>非空段、原文以 {@code AND}/{@code OR} 开头 →
     * 保留 {@code AND}/{@code OR} 与下一 token 之间的<b>原文空白形态</b>（B1-B5/B11：
     * {@code AND␠/AND\n/AND\r/AND\t} 才命中）——实现为「该空白原样插回内核产物的对应位置」
     * （内核会把它压成单空格，需手工还原）。</li>
     * </ul>
     */
    private static void appendText(String text, StringBuilder sb, FormatContext ctx) {
        if (text.isBlank()) {
            // 空白段只保留一个换行语义（排版域），不累积空行
            return;
        }
        int indent = 0;
        for (String line : lines(text)) {
            if (!line.isBlank()) {
                indent = leadingSpaces(line);
                break;
            }
        }
        String trimmed = text.trim();

        // R3：suffix 敏感域 + leading-comma → 整段不重排（原样带出，仅剥段间空行）
        if (ctx.suffixSensitive && hasLeadingComma(trimmed)) {
            emitRawLines(trimmed, indent, sb);
            return;
        }

        // R2：prefix 敏感域首段的 AND/OR 边界空白形态
        String whereBoundary = null;
        if (ctx.prefixSensitive && !ctx.leadingAndOrSeen) {
            Matcher m = LEADING_AND_OR_WS.matcher(trimmed);
            if (m.find()) {
                ctx.leadingAndOrSeen = true;
                whereBoundary = m.group(2); // 原文空白字符（␠/\n/\r/\t）
            }
        }

        String formatted = SqlFormatter.format(trimmed).trim();
        if (formatted.isEmpty()) return;
        newlineIfNeeded(sb);
        if (whereBoundary != null) {
            // 重建 AND/OR + 原空白 + 余下内容：内核产物里首个换行/空格形态可能被归一，
            // 按原文空白字符切回（`AND` 后跟原文空白再跟内核对余文的产物）
            emitWithWhereBoundary(trimmed, whereBoundary, indent, sb);
        } else {
            List<String> outLines = lines(formatted);
            for (int index = 0; index < outLines.size(); index++) {
                if (index > 0) sb.append('\n');
                String line = outLines.get(index);
                if (line.isEmpty()) continue;
                repeat(sb, ' ', indent);
                sb.append(line);
            }
        }
        sb.append('\n');
    }

    /** leading-comma 判定：任一行剥去缩进后以 {@code ,} 开头（B10 形态）。 */
    private static boolean hasLeadingComma(String text) {
        List<String> ls = lines(text);
        for (int i = 1; i < ls.size(); i++) {
            if (ls.get(i).stripLeading().startsWith(",")) return true;
        }
        return false;
    }

    /** 整段原样带出（R3 fallback；不重排、只按原文行输出，剥段间空行）。{@code indentWidth} = 段首行缩进列数。 */
    private static void emitRawLines(String text, int indentWidth, StringBuilder sb) {
        newlineIfNeeded(sb);
        List<String> ls = lines(text);
        for (int index = 0; index < ls.size(); index++) {
            if (index > 0) sb.append('\n');
            String line = ls.get(index);
            if (line.isBlank()) continue;
            repeat(sb, ' ', indentWidth);
            sb.append(line);
        }
        sb.append('\n');
    }

    /**
     * R2 落点：{@code AND|OR + 原文空白 + 余文} 三段拼回。余文重排仍走内核（对 {@code AND} 后的余文
     * 整体 {@code SqlFormatter.format}），{@code AND} 与余文首 token 之间插入<b>原文空白字符</b>——
     * 保住 {@code WhereSqlNode} 的 8 项硬编码匹配（B1-B5）与 {@code <trim>} 用户 overrides（B11）。
     */
    private static void emitWithWhereBoundary(String trimmed, String boundaryWs, int indentWidth, StringBuilder sb) {
        Matcher m = LEADING_AND_OR_REST.matcher(trimmed);
        if (!m.find()) return;
        String lead = m.group(1);
        String rest = m.group(3);
        String restFormatted = rest.isBlank() ? "" : SqlFormatter.format(rest).trim();
        repeat(sb, ' ', indentWidth);
        sb.append(lead);
        sb.append(boundaryWs);
        if (!restFormatted.isEmpty()) {
            // boundaryWs 为空格时同行续排；为 \n/\r/\t 时按行接（\n 后直接余文行）
            if ("\n".equals(boundaryWs)) {
                String pad = " ".repeat(indentWidth + 2);
                List<String> restLines = lines(restFormatted);
                for (int i = 0; i < restLines.size(); i++) {
                    if (i > 0) sb.append('\n');
                    String line = restLines.get(i);
                    sb.append(line.isEmpty() ? line : pad + line);
                }
            } else {
                sb.append(restFormatted);
            }
        }
    }

    private static void newlineIfNeeded(StringBuilder sb) {
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') sb.append('\n');
    }

    /** 元素在结果里的缩进：按 DOM 层级不好还原原文缩进——动态标签行顶格，内部文本段自带段首缩进。 */
    @SuppressWarnings("unused")
    private static void appendIndentOf(Element element, StringBuilder sb) {
        // 顶格口径：动态标签与闭合标签不追加缩进；文本段缩进由 appendText 按原文段首行带出
    }

    // ------------------------------------------------------------------
    // 安全闸门（调研报告 §6.2；指纹不一致 → 放弃写回）
    // ------------------------------------------------------------------

    /**
     * 格式化前后结构指纹对比：① 占位符原文序列 ② 动态标签骨架 ③ 折叠空白 SQL ④ overrides 命中长度。
     * 解析失败（动态形态回落纯文本后解析不出骨架）按纯文本口径只比 ①③④。
     */
    private static boolean safetyCheck(String before, String after) {
        // ① 占位符原文序列（含 `${}`/`#{}` 内容逐字节——R1/L-1/L-2 的机器兜底）
        if (!placeholdersOf(before).equals(placeholdersOf(after))) return false;
        // ③ 折叠空白 SQL（占位符摘除后折叠；允许动的空白全部归一，只看 token 序列）
        if (!collapsedSql(before).equals(collapsedSql(after))) return false;
        // ②④ 动态骨架 + overrides：双方都能解析出骨架时才比（纯文本形态跳过）
        String beforeSkeleton = skeletonOf(before);
        if (beforeSkeleton == null) return true;
        String afterSkeleton = skeletonOf(after);
        if (afterSkeleton == null) return false;
        if (!beforeSkeleton.equals(afterSkeleton)) return false;
        // ④ overrides 命中长度（用仓内 TrimSqlNode 同构的 applyPrefix/applySuffix 语义）
        if (!overrideMetrics(before).equals(overrideMetrics(after))) return false;
        return true;
    }

    /** 占位符原文序列：{@code #{…}}/{@code ${…}} 内容逐字节抽出（与 MyBatis GenericTokenParser 同词法：第一个未转义 {@code }} 闭合、{@code \\} 转义跳过）。 */
    public static List<String> placeholdersOf(String text) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            String two = i + 1 < text.length() ? text.substring(i, i + 2) : "";
            if ("#{".equals(two) || "${".equals(two)) {
                if (i > 0 && text.charAt(i - 1) == '\\') { // 转义：跳过（L-10）
                    i += 2;
                    continue;
                }
                int close = text.indexOf('}', i + 2);
                if (close == -1) break; // 未闭合：MyBatis 原样保留，不视作占位符
                out.add(text.substring(i + 2, close));
                i = close + 1;
            } else {
                i++;
            }
        }
        return out;
    }

    /**
     * 折叠指纹：占位符替换为 {@code \u0000} 哨兵后把空白 run 折叠成单空格、整串大写化
     * （忽略允许动的空白；大写化是因内核会把关键字变大写——SqlFormatter 的 token 级
     * 「字面量/标识符原文保留」已由其单测兜住，折叠指纹只看语义 token 序列）。
     */
    public static String collapsedSql(String text) {
        StringBuilder guarded = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            String two = i + 1 < text.length() ? text.substring(i, i + 2) : "";
            if ("#{".equals(two) || "${".equals(two)) {
                if (i > 0 && text.charAt(i - 1) == '\\') {
                    guarded.append(text.charAt(i));
                    i++;
                    continue;
                }
                int close = text.indexOf('}', i + 2);
                if (close == -1) {
                    guarded.append(text.substring(i));
                    break;
                }
                guarded.append('\u0000');
                i = close + 1;
            } else {
                guarded.append(text.charAt(i));
                i++;
            }
        }
        // 标签边界旁的空白归一（§5.2：文本节点首尾空白可自由动——重排产物在标签旁的
        // 段尾空格/换行不得触发误拦，如 `… = #{x} </if>` ↔ `… = #{x}</if>`）；再折叠全部
        // 空白 run、大写化。
        String boundaryNormalized = WS_BEFORE_LT.matcher(guarded.toString()).replaceAll("<");
        boundaryNormalized = WS_AFTER_GT.matcher(boundaryNormalized).replaceAll(">");
        return WS_RUN.matcher(boundaryNormalized).replaceAll(" ").trim().toUpperCase(Locale.ROOT);
    }

    /** 动态骨架指纹：元素名+属性名值对+父子路径（文档序）；解析失败返回 null。 */
    private static String skeletonOf(String text) {
        if (!text.contains("<")) return null;
        Document document = tryParse(wrap(text));
        if (document == null) return null;
        Element root = document.getDocumentElement();
        if (root == null) return null;
        StringBuilder sb = new StringBuilder();
        skeletonWalk(root, "", sb);
        return sb.toString();
    }

    private static void skeletonWalk(Node node, String path, StringBuilder sb) {
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element element) {
                String here = path + "/" + element.getTagName();
                sb.append(here);
                NamedNodeMap attrs = element.getAttributes();
                for (int j = 0; j < attrs.getLength(); j++) {
                    Node attr = attrs.item(j);
                    String value = attr.getNodeValue();
                    sb.append(' ').append(attr.getNodeName()).append('=')
                            .append(value == null ? "" : value);
                }
                sb.append('\n');
                skeletonWalk(element, here, sb);
            }
        }
    }

    /**
     * overrides 命中度量（R2/R3 机器兜底，与 {@code cn.song.mybatisplus.visualizer.xml.TrimSqlNode} 同构）：
     * 对每个 {@code <where>}/{@code <set>}/{@code <trim>} 节点的<b>整体文本</b>跑 applyPrefix/applySuffix，
     * 记录「被删字符数」（prefix+suffix）；格式化前后必须一致。
     */
    private static String overrideMetrics(String text) {
        Document document = tryParse(wrap(text));
        if (document == null) return "";
        Element root = document.getDocumentElement();
        if (root == null) return "";
        StringBuilder out = new StringBuilder();
        metricWalk(root, out);
        return out.toString();
    }

    private static void metricWalk(Node node, StringBuilder out) {
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element element) {
                String tagName = element.getTagName();
                if (PREFIX_OVERRIDE_TAGS.contains(tagName) || SUFFIX_OVERRIDE_TAGS.contains(tagName)) {
                    // 取该节点的纯文本（子标签内文本拼连），按 TrimSqlNode.applyAll 口径 trim 后匹配
                    String body = element.getTextContent().trim();
                    String upper = body.toUpperCase(Locale.ROOT);
                    int removed = 0;
                    List<String> prefixes;
                    if ("where".equals(tagName)) {
                        prefixes = PREFIX_LIST_WHERE;
                    } else if ("trim".equals(tagName)) {
                        prefixes = splitOverrides(element.getAttribute("prefixOverrides"));
                    } else {
                        prefixes = List.of();
                    }
                    List<String> suffixes;
                    if ("set".equals(tagName)) {
                        suffixes = List.of(",");
                    } else if ("trim".equals(tagName)) {
                        suffixes = splitOverrides(element.getAttribute("suffixOverrides"));
                    } else {
                        suffixes = List.of();
                    }
                    if (!upper.isEmpty()) {
                        for (String toRemove : prefixes) {
                            if (upper.startsWith(toRemove.toUpperCase(Locale.ROOT))) {
                                removed += toRemove.trim().length();
                                break;
                            }
                        }
                        for (String toRemove : suffixes) {
                            if (upper.endsWith(toRemove.toUpperCase(Locale.ROOT))
                                    || upper.endsWith(toRemove.trim().toUpperCase(Locale.ROOT))) {
                                removed += toRemove.trim().length();
                                break;
                            }
                        }
                    }
                    out.append(tagName).append(':').append(removed).append(';');
                }
                metricWalk(element, out);
            }
        }
    }

    /** WhereSqlNode 8 项硬编码（与 TrimSqlNode.kt:175 一致，此处只读常量副本做度量）。 */
    private static final List<String> PREFIX_LIST_WHERE =
            List.of("AND ", "OR ", "AND\n", "OR\n", "AND\r", "OR\r", "AND\t", "OR\t");

    // ------------------------------------------------------------------
    // R4：`<script>` 外壳校验（action 层写回前调用）
    // ------------------------------------------------------------------

    /**
     * {@code <script>} 外壳问题诊断（null = 无问题）：
     * <ul>
     * <li>trim 后必须 {@code startsWith("<script>")}（<b>精确 8 字符</b>——{@code <script >} 整段漏进 SQL，
     * F11 实测）；</li>
     * <li>{@code </script>} 必须是 trim 后结尾（其后不得有任何字符，F12 实测 SAXParseException）。</li>
     * </ul>
     */
    public static String scriptShellIssue(String trimmedText) {
        String t = trimmedText.trim();
        if (t.startsWith("<script>")) {
            if (!t.endsWith("</script>")) return "script.tail";
            return null;
        }
        // 非 script 外壳：注解纯文本，无外壳问题（R4 只管 script 形态）
        if (t.startsWith("<script") || t.toLowerCase(Locale.ROOT).startsWith("<script")) return "script.spell";
        return null;
    }

    // ------------------------------------------------------------------
    // Kotlin stdlib 等价辅助
    // ------------------------------------------------------------------

    /** Kotlin {@code CharSequence.lines()}：按 {@code \r\n|\n|\r} 切分，<b>保留</b>尾部空行。 */
    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        int len = text.length();
        int start = 0;
        int i = 0;
        while (i < len) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                out.add(text.substring(start, i));
                if (c == '\r' && i + 1 < len && text.charAt(i + 1) == '\n') i++;
                i++;
                start = i;
            } else {
                i++;
            }
        }
        out.add(text.substring(start));
        return out;
    }

    /** Kotlin {@code takeWhile { it == ' ' || it == '\t' }.length}：前导空格/制表符宽度。 */
    private static int leadingWidth(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) i++;
        return i;
    }

    /** Kotlin {@code takeWhile { it == ' ' }.length}：前导空格宽度（不含制表符，用于段缩进）。 */
    private static int leadingSpaces(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') i++;
        return i;
    }

    /** Kotlin {@code repeat(n) { sb.append(c) }}。 */
    private static void repeat(StringBuilder sb, char c, int count) {
        for (int i = 0; i < count; i++) sb.append(c);
    }

    private static boolean endsWith(CharSequence cs, char c) {
        return cs.length() > 0 && cs.charAt(cs.length() - 1) == c;
    }

    /** Kotlin {@code getAttribute(...).split('|').filter { it.isNotEmpty() }}。 */
    private static List<String> splitOverrides(String raw) {
        List<String> out = new ArrayList<>();
        for (String part : raw.split("\\|", -1)) {
            if (!part.isEmpty()) out.add(part);
        }
        return out;
    }

    /** Kotlin {@code runCatching { SecureXml.parse(...) }.getOrNull()}（捕获 Throwable，失败即 null）。 */
    private static Document tryParse(String text) {
        try {
            return SecureXml.parse(text);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
