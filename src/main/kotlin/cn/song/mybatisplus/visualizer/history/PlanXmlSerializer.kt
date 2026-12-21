package cn.song.mybatisplus.visualizer.history

import org.jdom.Attribute
import org.jdom.CDATA
import org.jdom.Comment
import org.jdom.Element
import org.jdom.EntityRef
import org.jdom.Text

/**
 * T-UsageViolations P4b：`org.jdom.output.XMLOutputter` 的替代（该类在 243/263 均标 `@Deprecated`，
 * 243 IDE lib 里没有 jdom2，故不引别的库，按 jdom1 DOM 手写序列化）。
 *
 * 只有一个用途：给 [ExplainPlanSnapshot.serializedBytes] 算「真实 XML 字节数」（配额与计费口径），
 * 不落盘、不回读。故按 XMLOutputter **缺省 Format（raw，无缩进换行）**的等价语义输出：
 *  - 元素：`<name attr="v" ...>…</name>`，无内容时自闭合 `<name />`（JDOM 默认写法，含空格）；
 *  - 属性值转义 `& < > "` 与 `\n \r \t`（后者按 `&#xA;`/`&#xD;`/`&#x9;`，与 JDOM 的 escapeAttributeEntities 同款）；
 *  - 元素文本只转义 `& < >`（元素内容里 `"` 无需转义，与 JDOM 的 escapeText 同款）；
 *  - 内容节点按类型分派：Text / CDATA / Comment / ProcessingInstruction / EntityRef。
 *
 * 字节数口径与旧实现一致到「同一份 DOM 逐字节相同」，故配额行为不变。
 */
internal object PlanXmlSerializer {

    fun outputString(root: Element): String = StringBuilder(256).also { writeElement(it, root) }.toString()

    private fun writeElement(sb: StringBuilder, element: Element) {
        sb.append('<').append(element.name)
        writeAttributes(sb, element)
        val content = element.content
        if (content.isEmpty()) {
            sb.append(" />")
            return
        }
        sb.append('>')
        content.forEach { writeContent(sb, it) }
        sb.append("</").append(element.name).append('>')
    }

    private fun writeAttributes(sb: StringBuilder, element: Element) {
        val attributes = element.attributes
        for (i in attributes.indices) {
            val attribute = attributes[i] as Attribute
            sb.append(' ').append(attribute.name).append("=\"")
            escapeAttribute(sb, attribute.value)
            sb.append('"')
        }
    }

    /** 内容节点分派（jdom1 的 CDATA 是 Text 的子类，必须先判）。
     *  `ProcessingInstruction` 分支刻意不写：该类在 243 也被标 `@Deprecated`（verifier 计数），
     *  而 `XmlSerializer.serialize` 对我们这些纯值对象不会产出 PI（只有元素/文本/属性）。 */
    private fun writeContent(sb: StringBuilder, content: Any?) {
        when (content) {
            is Element -> writeElement(sb, content)
            is CDATA -> sb.append("<![CDATA[").append(content.text).append("]]>")
            is Text -> escapeText(sb, content.text)
            is Comment -> sb.append("<!--").append(content.text).append("-->")
            is EntityRef -> sb.append('&').append(content.name).append(';')
        }
    }

    private fun escapeText(sb: StringBuilder, text: String) {
        text.forEach { c ->
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(c)
            }
        }
    }

    private fun escapeAttribute(sb: StringBuilder, text: String) {
        text.forEach { c ->
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\n' -> sb.append("&#xA;")
                '\r' -> sb.append("&#xD;")
                '\t' -> sb.append("&#x9;")
                else -> sb.append(c)
            }
        }
    }
}
