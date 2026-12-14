package cn.song.mybatisplus.visualizer.xml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * mapper 文件解析器（T-M24-01）：JDK DOM 解析（安全配置唯一落点 {@link SecureXml}——官方 DTD 放行、
 * 外部实体拦死、内联子集膨胀预扫），提取 <mapper> 下的 select/insert/update/delete 语句。
 *
 * <p>T-IC-02：入参 {@link CrossNamespaceFragments} 为跨命名空间片段表（由 psi 层
 * {@code cn.song.mybatisplus.visualizer.psi.XmlCrossNsFragmentResolver} 提供；无 project 的纯文本链传空表，
 * 行为与改动前逐字节一致）。</p>
 */
public class XmlMapperParser {

    /** 语句标签集合。 */
    public static final Set<String> STATEMENT_TAGS = Set.of("select", "insert", "update", "delete");

    /**
     * include 标签起始字面量（T-PreviewParseOnce / T1 预筛判据）。
     * XML 标签的 {@code <} 与元素名之间不允许空白 ⇒ 「文本含 include 元素」必然蕴含「文本含本字面量」。
     */
    private static final String INCLUDE_TAG_OPEN = "<include";

    /**
     * T-PreviewParseOnce（T1）预筛判据的唯一出口：文本里可能出现 {@code <include} 吗。
     *
     * <p>必要条件筛——假阳性可以接受（多付一次本来就要付的解析/走树），假阴性不可接受（真有 include
     * 元素却被判成没有）。两处共用同一判据：{@link #scanIncludes(String)} 用来省掉整份 DOM；
     * 预览链（ui 层 XmlPreviewService）用来省掉「DOM 已有但文件里根本没有 include」时的那趟全树走查。</p>
     */
    public static boolean containsIncludeTag(String fileText) {
        return fileText.contains(INCLUDE_TAG_OPEN);
    }

    /**
     * 文本入口（旧签名，<b>行为逐字不变</b>）：解析文本为 DOM 后委托 {@link #parse(Document, CrossNamespaceFragments)}。
     *
     * <p>T-PreviewParseOnce（T2）：调用方已有 DOM 时改用 Document 重载，避免为同一份文本建两次树。</p>
     */
    public XmlMapperModel parse(String fileText, CrossNamespaceFragments crossNamespace) {
        return parse(parseDocument(fileText), crossNamespace);
    }

    /** Kotlin 默认参数等价重载：crossNamespace 缺省为空表（不做跨命名空间解析）。 */
    public XmlMapperModel parse(String fileText) {
        return parse(fileText, CrossNamespaceFragments.EMPTY);
    }

    /**
     * DOM 入口（T-PreviewParseOnce / T2）：在<b>调用方已建好的</b> {@link Document} 上建语句模型，
     * 不再解析文本——与 {@link #parse(String, CrossNamespaceFragments)} 的字符串重载逐字同源
     * （后者只是「解析 + 委托本方法」）。
     *
     * <p><b>{@code Document} 是一次性消耗品</b>：本方法会经 {@link XmlIncludeExpander#expand}
     * <b>就地改写</b>传入的 DOM（include 元素被片段内容原地替换），同一 {@code Document}
     * <b>不得二次建模</b>（第二次建模读到的是已展开的内容，rawText / 错误汇总都会失真）。
     * 需要两份模型就解析两份 DOM。</p>
     *
     * <p><b>顺序硬约束</b>：调用方若还要扫描 include（{@link #scanIncludes(Document)}），
     * <b>必须先扫后建模</b>——expand 会移除 include 元素，建模后再扫就扫不到任何 refid
     * （跨命名空间片段表因此必为空）。</p>
     */
    XmlMapperModel parse(Document document, CrossNamespaceFragments crossNamespace) {
        Element root = document.getDocumentElement();
        if (root == null) {
            throw new XmlParseException("XML 文档为空。");
        }
        if (!root.getTagName().equals("mapper")) {
            throw new XmlParseException("不是 MyBatis mapper 文件：根元素为 <" + root.getTagName() + ">（期望 <mapper>）。");
        }
        List<String> errors = new ArrayList<>();
        String namespaceRaw = root.getAttribute("namespace");
        String namespace = namespaceRaw.isEmpty() ? null : namespaceRaw;

        List<Element> fragmentElements = new ArrayList<>();
        for (Element it : childElements(root)) {
            if (it.getTagName().equals("sql") && !it.getAttribute("id").isEmpty()) {
                fragmentElements.add(it);
            }
        }
        Map<String, Element> fragments = new LinkedHashMap<>();
        for (Element it : fragmentElements) {
            // D330：`<sql>` 片段体内的 `<selectKey>` 是 DTD 非法位（`sql` 内容模型不含 selectKey）——
            // 真机在 `Error creating document instance` 阶段就整份 mapper 加载失败。必须在 include 展开
            // 之前摘掉：展开会把片段子节点整段拷进语句，之后 selectKey 的父元素就变成 `insert`
            // （看着像合法位），既丢不掉也不报，位置诊断还会指错父元素。
            errors.addAll(XmlSelectKeyKt.stripSelectKeys(it, null, new ArrayList<>(), null));
            fragments.put(it.getAttribute("id"), it);
        }

        List<XmlStatement> statements = childElements(root).stream()
                .filter(it -> STATEMENT_TAGS.contains(it.getTagName()))
                .map(element -> {
                    XmlStatementKind kind = kindOf(element.getTagName());
                    String databaseId = element.getAttribute("databaseId").isEmpty() ? null : element.getAttribute("databaseId");
                    XmlIncludeExpander.expand(element, fragments, errors, crossNamespace);
                    // D330（＝引擎 XMLStatementBuilder 的 removeSelectKeyNodes:126-131）：include 展开
                    // 之后、语句体解析之前摘除 selectKey——合法位（insert/update 直接子级）收集进
                    // selectKeys，非法位照样摘下但产出结构化 warning（主 SQL 仍能渲染，不整条判死）。
                    List<XmlSelectKey> selectKeys = XmlSelectKeyKt.stripSelectKeys(element, kind, errors, databaseId);
                    return new XmlStatement(
                            element.getAttribute("id"),
                            kind,
                            new XmlScriptBuilder().parse(element),
                            element.getAttribute("parameterType").isEmpty() ? null : element.getAttribute("parameterType"),
                            // O-77 T-EwStatementScope：语句原文（include 展开后的 textContent，实体已解码）
                            element.getTextContent(),
                            databaseId,
                            selectKeys
                    );
                })
                .toList();
        return new XmlMapperModel(namespace, statements, errors);
    }

    /**
     * T-IC-01：轻量片段收集——只扫顶层 {@code <sql id>} 片段（id → 片段内部 XML 文本），
     * <b>不建语句树、不展开 include、零 PSI 依赖</b>（跨命名空间解析的目标文件侧入口）。
     *
     * <p>根元素非 {@code <mapper>} 或文本非良构 → 空表（调用方按「未找到」降级，绝不抛出）。
     * 同名 id 取后声明者（对齐 MyBatis {@code configuration.sqlFragments.put} 覆盖语义）。</p>
     */
    public Map<String, String> collectFragments(String fileText) {
        XmlMapperFragments collected = collectMapperFragments(fileText);
        return collected != null ? collected.fragments() : Map.of();
    }

    /** 与 {@link #collectFragments} 同一次解析：额外返回根 namespace（跨命名空间按 namespace 匹配目标文件）。 */
    public XmlMapperFragments collectMapperFragments(String fileText) {
        Element root;
        try {
            root = parseDocument(fileText).getDocumentElement();
        } catch (Throwable e) { // Kotlin runCatching.getOrNull() 语义
            return null;
        }
        if (root == null || !root.getTagName().equals("mapper")) return null;
        Map<String, String> fragments = new LinkedHashMap<>();
        for (Element it : childElements(root)) {
            if (it.getTagName().equals("sql") && !it.getAttribute("id").isEmpty()) {
                fragments.put(it.getAttribute("id"), serializeChildren(it));
            }
        }
        return new XmlMapperFragments(root.getAttribute("namespace").isEmpty() ? null : root.getAttribute("namespace"), fragments);
    }

    /**
     * T-IC-02：扫描当前 mapper 文本——根 namespace、顶层片段 id 集、<b>含 {@code .} 且本文件无同名片段的</b>
     * include refid 集（refid 中的 {@code ${name}} 已按 include 自带 property 静态替换，与展开期同语义）。
     *
     * <p>根元素非 {@code <mapper>} 或文本非良构 → null（调用方不做跨命名空间收集，沿用既有降级）。</p>
     *
     * <p><b>必要条件预筛（T-PreviewParseOnce / T1）</b>：文本里连字面量 {@code <include} 都不出现时直接返回
     * null，不建 DOM。完备性论证（<b>别当多余优化删掉</b>）：
     * {@code collectDottedRefIds}（现 DOM 重载里的名字检索）只认 {@code tagName == "include"} 的元素节点；
     * XML 标签必然以字面量 {@code <include} 开头（{@code <} 与元素名之间不允许空白）⇒ 文本不含
     * {@code <include} ⇒ 不存在 include 元素 ⇒ {@code dottedRefIds} 必空。返回 null 与既有两条 null 出口
     * （根不是 {@code <mapper>} / 文本非良构）结果完全等价：调用方一律把 null 当
     * {@code CrossNamespaceFragments.EMPTY}，而零 include 时扫描结果本来就是
     * 「零 dotted refid ⇒ EMPTY」。判据是必要条件筛：允许假阳性（注释/文本/属性值里出现 {@code <include}
     * 时照旧解析，只多付一次本来就要付的解析），禁止假阴性（真有 include 元素的文件必须继续解析）。</p>
     */
    public XmlIncludeScan scanIncludes(String fileText) {
        if (!containsIncludeTag(fileText)) return null;
        Document document;
        try {
            document = parseDocument(fileText);
        } catch (Throwable e) { // Kotlin runCatching.getOrNull() 语义
            return null;
        }
        return scanIncludes(document);
    }

    /**
     * DOM 入口（T-PreviewParseOnce / T2）：在已建好的 {@link Document} 上做 include 扫描，
     * <b>不解析文本</b>——预览链因此可与语句建模共用同一份 DOM（只有一次整份解析）。
     *
     * <p><b>顺序硬约束</b>：本方法必须在 {@link #parse(Document, CrossNamespaceFragments)} <b>之前</b>调用。
     * 后者经 {@link XmlIncludeExpander#expand} 就地改写 DOM（include 元素被展开内容替换/移除），
     * 先建模后扫描会扫不到任何 refid，跨命名空间片段表静默变空（预览不报错、只是 SQL 少了一段，
     * 反向验证 R3 钉这条）。</p>
     *
     * <p>根元素不是 {@code <mapper>} → null（与文本重载同义）。</p>
     */
    XmlIncludeScan scanIncludes(Document document) {
        Element root = document.getDocumentElement();
        if (root == null || !root.getTagName().equals("mapper")) return null;
        Set<String> localIds = new java.util.LinkedHashSet<>();
        for (Element it : childElements(root)) {
            if (it.getTagName().equals("sql") && !it.getAttribute("id").isEmpty()) {
                localIds.add(it.getAttribute("id"));
            }
        }
        Set<String> dotted = new java.util.LinkedHashSet<>();
        // 只取 include 元素（平台 DOM 的名字检索，顺序无关——结果是 Set）：旧实现是逐节点递归，
        // 每个文本节点/非 include 元素都要过一次函数调用；10k 行级 mapper 上这段走树实测 2~4 ms，
        // 占了「解析次数已降到 1」之后剩下的全部扫描开销。两者取值集合完全相同：旧实现在全树里找
        // tagName == "include" 的元素，这里找全树里同名的元素，且扫描期不写 DOM。
        NodeList includes = document.getElementsByTagName("include");
        for (int i = 0; i < includes.getLength(); i++) {
            if (!(includes.item(i) instanceof Element include)) continue;
            String refid = XmlIncludeExpander.resolveRefid(
                    include.getAttribute("refid"),
                    XmlIncludeExpander.propertyMap(include)
            );
            if (refid.contains(".") && !localIds.contains(refid)) dotted.add(refid);
        }
        return new XmlIncludeScan(root.getAttribute("namespace").isEmpty() ? null : root.getAttribute("namespace"), localIds, dotted);
    }

    /**
     * 片段内部 XML 文本序列化（T-IC-01）：保留子标签/属性/CDATA/注释，文本与属性值按 XML 规则转义，
     * 供跨命名空间传递后重新解析（平台 LSSerializer 对独立 CDATA 节点不写闭合 {@code ]]>}，故手写）。
     */
    private static String serializeChildren(Element element) {
        StringBuilder sb = new StringBuilder();
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            appendNode(sb, children.item(i));
        }
        return sb.toString();
    }

    private static void appendNode(StringBuilder sb, Node node) {
        switch (node.getNodeType()) {
            case Node.ELEMENT_NODE -> {
                Element element = (Element) node;
                sb.append('<').append(element.getTagName());
                var attrs = element.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    var attr = attrs.item(i);
                    sb.append(' ').append(attr.getNodeName()).append("=\"").append(escapeAttr(attr.getNodeValue())).append('"');
                }
                NodeList children = element.getChildNodes();
                if (children.getLength() == 0) {
                    sb.append("/>");
                } else {
                    sb.append('>');
                    for (int i = 0; i < children.getLength(); i++) {
                        appendNode(sb, children.item(i));
                    }
                    sb.append("</").append(element.getTagName()).append('>');
                }
            }
            case Node.TEXT_NODE -> sb.append(escapeText(node.getNodeValue()));
            case Node.CDATA_SECTION_NODE -> sb.append("<![CDATA[")
                    .append(orEmpty(node.getNodeValue()).replace("]]>", "]]]]><![CDATA[>")).append("]]>");
            case Node.COMMENT_NODE -> sb.append("<!--").append(orEmpty(node.getNodeValue())).append("-->");
            default -> { /* 处理指令等 mapper 片段不出现的节点类型：忽略 */ }
        }
    }

    private static String orEmpty(String text) {
        return text == null ? "" : text;
    }

    private static String escapeText(String text) {
        return orEmpty(text)
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String escapeAttr(String text) {
        return orEmpty(text)
                .replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
                .replace("\n", "&#10;").replace("\r", "&#13;").replace("\t", "&#9;");
    }

    /**
     * 解析 XML 文本为 DOM（安全配置见 {@link SecureXml}：T-XDH-01 配置收敛 + T-XDH-03 内联 DTD 膨胀预扫）。
     * 注解 <script> 等片段解析复用（T-M25-02）。
     */
    Document parseDocument(String fileText) {
        try {
            return SecureXml.parse(fileText);
        } catch (Throwable t) {
            throw new XmlParseException("XML 解析失败：" + t.getMessage());
        }
    }

    private static List<Element> childElements(Element element) {
        List<Element> result = new ArrayList<>();
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element e) {
                result.add(e);
            }
        }
        return result;
    }

    private static XmlStatementKind kindOf(String tagName) {
        return switch (tagName) {
            case "select" -> XmlStatementKind.SELECT;
            case "insert" -> XmlStatementKind.INSERT;
            case "update" -> XmlStatementKind.UPDATE;
            default -> XmlStatementKind.DELETE;
        };
    }
}
