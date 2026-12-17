// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/xml/XmlDirectText.kt 移植
package cn.song.mybatisplus.visualizer.xml;

import com.intellij.psi.PsiElement;
import com.intellij.psi.xml.XmlTag;
import com.intellij.psi.xml.XmlText;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/*
 * XML 直属文本段提取、CDATA 剥离与实体还原（O-72 延伸修复：hbm 命名查询链同口径缺口；
 * T-XmlEntityDecode：PSI 源文本实体未还原）。
 *
 * 实测（O-72 判别性读数）：本平台 XmlText.text 对 CDATA 返回带 `<![CDATA[ ... ]]>`
 * 包裹的字面全文，并非展开内容——裸拼接会把包裹原样带进 SQL/HQL 转换。
 * 统一剥包裹后再拼（混排文本/多 CDATA 段均安全）。
 *
 * T-XmlEntityDecode（用户报障：`<sql>` 片段预览把 `&gt;=` 带进 SQL）：XmlText.text 同时是
 * PSI 源文本，标准实体/字符引用原样保留（平台只对 `&quot;` 提前解掉）。MyBatis 运行时由
 * XML 解析器还原实体（真机 SQL 得到 `>=`），预览链若直拼原文就与真机语义分叉。故拼接口径改为
 * decodeXmlTextSegment：普通文本段还原实体，CDATA 段只剥包裹、绝不解码（与 DOM 链
 * PagesXmlParser「CDATA 内文本为字面量」及 MyBatis 行为一致）。
 */
public final class XmlDirectText {

    private static final String CDATA_START = "<![CDATA[";
    private static final String CDATA_END = "]]>";
    private static final Pattern CDATA_WRAPPER = Pattern.compile("(?s)<!\\[CDATA\\[(.*?)]]>");

    private XmlDirectText() {
    }

    /** 纯 CDATA 包裹剥离（首词判定等「只需去掉标记、不需要实体语义」的场景）。 */
    public static String unwrapCdata(String text) {
        Matcher matcher = CDATA_WRAPPER.matcher(text);
        return matcher.replaceAll("$1");
    }

    /** 直属 XmlText 拼接提取（CDATA 剥包裹 + 普通文本实体还原，trim）；排除子标签内容（调用方按需）。 */
    public static String directTextOf(XmlTag tag) {
        StringBuilder sb = new StringBuilder();
        for (PsiElement child : tag.getChildren()) {
            if (child instanceof XmlText text) {
                sb.append(decodeXmlTextSegment(text.getText()));
            }
        }
        return sb.toString().trim();
    }

    /**
     * CDATA 感知的文本段还原（T-XmlEntityDecode）：
     * <ul>
     *   <li>{@code <![CDATA[ … ]]>} 区间内<b>原样保留</b>（字面量，含 {@code &}，绝不解码）；</li>
     *   <li>区间外按 XML 规则还原：五个标准实体 + {@code &#nn;} / {@code &#xNN;} 字符引用；</li>
     *   <li>未闭合的 {@code <![CDATA[} → 其后内容原样（PSI 容错文本，不猜）；</li>
     *   <li>只解码一次：{@code &amp;gt;} → {@code &gt;}（单趟扫描，命中即替换，不做二次重扫）；</li>
     *   <li>未知实体（{@code &nbsp;}）与非法字符引用保留原文，不抛异常。</li>
     * </ul>
     */
    public static String decodeXmlTextSegment(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        int i = 0;
        while (i < raw.length()) {
            int cdataStart = raw.indexOf(CDATA_START, i);
            if (cdataStart < 0) {
                appendEntityDecoded(sb, raw, i, raw.length());
                break;
            }
            appendEntityDecoded(sb, raw, i, cdataStart);
            int contentStart = cdataStart + CDATA_START.length();
            int closeIdx = raw.indexOf(CDATA_END, contentStart);
            if (closeIdx < 0) {
                sb.append(raw, contentStart, raw.length());
                break;
            }
            sb.append(raw, contentStart, closeIdx);
            i = closeIdx + CDATA_END.length();
        }
        return sb.toString();
    }

    /** 把 {@code [from, to)} 区间按 XML 实体规则解码后追加（区间内不得含 CDATA 区间）。 */
    private static void appendEntityDecoded(StringBuilder sb, String text, int from, int to) {
        int i = from;
        while (i < to) {
            int amp = text.indexOf('&', i);
            if (amp < 0 || amp >= to) {
                sb.append(text, i, to);
                return;
            }
            sb.append(text, i, amp);
            int semi = text.indexOf(';', amp + 1);
            if (semi < 0 || semi >= to) {
                // 无配对分号的 `&`：按字面保留（可能是 SQL 位运算/拼接符，不猜）
                sb.append(text, amp, to);
                return;
            }
            String entity = text.substring(amp + 1, semi);
            String decoded = decodeEntity(entity);
            if (decoded != null) {
                sb.append(decoded);
            } else {
                sb.append(text, amp, semi + 1);
            }
            i = semi + 1;
        }
    }

    /** 单个实体/字符引用 → 字面字符；无法识别返回 null（调用方保留原文）。 */
    private static String decodeEntity(String entity) {
        return switch (entity) {
            case "lt" -> "<";
            case "gt" -> ">";
            case "amp" -> "&";
            case "quot" -> "\"";
            case "apos" -> "'";
            default -> decodeCharReference(entity);
        };
    }

    /**
     * {@code &#nn;}（十进制）/ {@code &#xNN;}（十六进制，x 大小写均可）→ 字符。
     * 非法输入（空、非数字、0、除代理区、超出 Unicode 上限）返回 null。
     */
    private static String decodeCharReference(String entity) {
        if (entity.length() < 2 || entity.charAt(0) != '#') return null;
        boolean hex = entity.charAt(1) == 'x' || entity.charAt(1) == 'X';
        String digits = hex ? entity.substring(2) : entity.substring(1);
        if (digits.isEmpty()) return null;
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            boolean valid = hex
                    ? Character.isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')
                    : Character.isDigit(c);
            if (!valid) return null;
        }
        int code;
        try {
            code = Integer.parseInt(digits, hex ? 16 : 10);
        } catch (NumberFormatException e) {
            return null;
        }
        if (code <= 0 || code > Character.MAX_CODE_POINT) return null;
        // 代理区码点单独不是合法字符（XML 规范要求成对代理，字符引用不得指向半个代理）
        if (code >= 0xD800 && code <= 0xDFFF) return null;
        return new String(Character.toChars(code));
    }
}
