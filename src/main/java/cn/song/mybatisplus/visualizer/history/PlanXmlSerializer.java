// T-SyncK2JMaster183 新建翻译自 master src/main/kotlin/cn/song/mybatisplus/visualizer/history/PlanXmlSerializer.kt
package cn.song.mybatisplus.visualizer.history;

import org.jdom.Attribute;
import org.jdom.CDATA;
import org.jdom.Comment;
import org.jdom.Element;
import org.jdom.EntityRef;
import org.jdom.Text;

import java.util.List;

/**
 * T-UsageViolations P4b：{@code org.jdom.output.XMLOutputter} 的替代（该类在 243/263 均标
 * {@code @Deprecated}，243 IDE lib 里没有 jdom2，故不引别的库，按 jdom1 DOM 手写序列化）。
 *
 * <p>只有一个用途：给 {@link ExplainPlanSnapshot#serializedBytes()} 算「真实 XML 字节数」（配额与计费口径），
 * 不落盘、不回读。故按 XMLOutputter <b>缺省 Format（raw，无缩进换行）</b>的等价语义输出：</p>
 * <ul>
 *   <li>元素：{@code <name attr="v" ...>…</name>}，无内容时自闭合 {@code <name />}
 *       （JDOM 默认写法，含空格）；</li>
 *   <li>属性值转义 {@code & < > "} 与 {@code \n \r \t}（后者按 {@code &#xA;}/{@code &#xD;}/{@code &#x9;}，
 *       与 JDOM 的 escapeAttributeEntities 同款）；</li>
 *   <li>元素文本只转义 {@code & < >}（元素内容里 {@code "} 无需转义，与 JDOM 的 escapeText 同款）；</li>
 *   <li>内容节点按类型分派：Text / CDATA / Comment / ProcessingInstruction / EntityRef。</li>
 * </ul>
 *
 * <p>字节数口径与旧实现一致到「同一份 DOM 逐字节相同」，故配额行为不变。</p>
 *
 * <p>移植注记：master 的 {@code internal object PlanXmlSerializer} 落 Java 全 static（{@code internal} 升 public）。</p>
 */
public final class PlanXmlSerializer {

    private PlanXmlSerializer() {
    }

    public static String outputString(Element root) {
        StringBuilder sb = new StringBuilder(256);
        writeElement(sb, root);
        return sb.toString();
    }

    private static void writeElement(StringBuilder sb, Element element) {
        sb.append('<').append(element.getName());
        writeAttributes(sb, element);
        List<?> content = element.getContent();
        if (content.isEmpty()) {
            sb.append(" />");
            return;
        }
        sb.append('>');
        for (Object node : content) {
            writeContent(sb, node);
        }
        sb.append("</").append(element.getName()).append('>');
    }

    private static void writeAttributes(StringBuilder sb, Element element) {
        List<?> attributes = element.getAttributes();
        for (int i = 0; i < attributes.size(); i++) {
            Attribute attribute = (Attribute) attributes.get(i);
            sb.append(' ').append(attribute.getName()).append("=\"");
            escapeAttribute(sb, attribute.getValue());
            sb.append('"');
        }
    }

    /**
     * 内容节点分派（jdom1 的 CDATA 是 Text 的子类，必须先判）。
     * {@code ProcessingInstruction} 分支刻意不写：该类在 243 也被标 {@code @Deprecated}（verifier 计数），
     * 而 {@code XmlSerializer.serialize} 对我们这些纯值对象不会产出 PI（只有元素/文本/属性）。
     */
    private static void writeContent(StringBuilder sb, Object content) {
        if (content instanceof Element element) {
            writeElement(sb, element);
        } else if (content instanceof CDATA cdata) {
            sb.append("<![CDATA[").append(cdata.getText()).append("]]>");
        } else if (content instanceof Text text) {
            escapeText(sb, text.getText());
        } else if (content instanceof Comment comment) {
            sb.append("<!--").append(comment.getText()).append("-->");
        } else if (content instanceof EntityRef entityRef) {
            sb.append('&').append(entityRef.getName()).append(';');
        }
    }

    private static void escapeText(StringBuilder sb, String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                default -> sb.append(c);
            }
        }
    }

    private static void escapeAttribute(StringBuilder sb, String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\n' -> sb.append("&#xA;");
                case '\r' -> sb.append("&#xD;");
                case '\t' -> sb.append("&#x9;");
                default -> sb.append(c);
            }
        }
    }
}
