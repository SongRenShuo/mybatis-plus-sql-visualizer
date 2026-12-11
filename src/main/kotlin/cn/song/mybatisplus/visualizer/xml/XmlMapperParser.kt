package cn.song.mybatisplus.visualizer.xml

import org.w3c.dom.Element
import org.w3c.dom.Node

/** 语句类型（mapper 文件中的 select/insert/update/delete 元素）。 */
enum class XmlStatementKind { SELECT, INSERT, UPDATE, DELETE }

/** 解析出的语句（id + SqlNode 树 + parameterType 元信息）。 */
data class XmlStatement(
    val id: String,
    val kind: XmlStatementKind,
    val node: SqlNode,
    val parameterType: String?,
    /**
     * O-77 T-EwStatementScope：语句原文（include 展开后的 element.textContent，实体已解码，
     * 不含标签/属性/注释）——MP 占位按语句域扫描用。null＝非 mapper 解析链构造（注解 `<script>` 等），
     * 调用方回落文件全文。
     */
    val rawText: String? = null,
    /**
     * T-PreviewDatabaseIdAnchored（A5）：`databaseId` 属性值（多方言变体，如 `mysql`）；
     * 无该属性 → null（默认版）。同一 `id` 可有多条语句、靠此属性区分（MyBatis `databaseId` 语义）。
     */
    val databaseId: String? = null,
    /**
     * D330：语句**合法位**（`<insert>` / `<update>` 直接子级）上的 `<selectKey>`——引擎在
     * `removeSelectKeyNodes` 后把它们注册成独立的 `<语句id>!selectKey` 语句，不参与主 SQL 渲染。
     * 默认空表：既有构造点（含注解 `<script>` 链）零影响。
     */
    val selectKeys: List<XmlSelectKey> = emptyList(),
)

/**
 * 语句锚点（T-PreviewDatabaseIdAnchored / A5 任务 B）：把「用户**选中的是哪一个 tag**」带进
 * [cn.song.mybatisplus.visualizer.ui.XmlPreviewService.preview] 这条纯文本链。
 *
 * 背景（真缺陷）：此前 gutter / 动作只把 `id`（字符串）传下去，[XmlPreviewService] 再
 * 「按 id 取首条」——同 `id` 的多方言变体（`<select id="x">` + `<select id="x" databaseId="mysql">`）
 * 因此永远渲染文档序第一条（默认版），用户选了 `[mysql]` 也看不到变体正文。
 *
 * 判据取 `id + databaseId` 而非行号：行号在纯文本链（[XmlMapperParser] 走 DOM，无 offset）
 * 取不到；而同 `id` 的方言变体在 MyBatis 里本就由 `databaseId` 唯一区分，`databaseId == null`
 * 即「默认版」，足够精确定位（同 id 同 databaseId 的非法配置按文档序首条处理）。
 */
data class XmlStatementAnchor(val id: String?, val databaseId: String?)

/** mapper 文件解析结果（语句清单 + 解析期错误）。 */
data class XmlMapperModel(
    val namespace: String?,
    val statements: List<XmlStatement>,
    val errors: List<String>,
)

/** 解析失败（非良构 XML / 根元素不是 mapper）。 */
class XmlParseException(message: String) : RuntimeException(message)

/** mapper 文件轻量片段扫描结果（T-IC-01）：根 namespace + 顶层 `<sql id>` 片段内部 XML 文本。 */
data class XmlMapperFragments(
    val namespace: String?,
    val fragments: Map<String, String>,
)

/** 当前 mapper 文本的 include 扫描结果（T-IC-02）：根 namespace + 本文件片段 id + 待跨命名空间解析的 refid。 */
data class XmlIncludeScan(
    val namespace: String?,
    val localFragmentIds: Set<String>,
    val dottedRefIds: Set<String>,
)

/**
 * mapper 文件解析器（T-M24-01）：JDK DOM 解析（安全配置唯一落点 [SecureXml]——官方 DTD 放行、
 * 外部实体拦死、内联子集膨胀预扫），提取 `<mapper>` 下的 select/insert/update/delete 语句。
 *
 * - 先收集 `<sql id>` 片段供 include 展开（[XmlIncludeExpander]，同文件）；
 * - 语句解析前展开 include（就地修改 DOM）；
 * - D330：展开后摘除 `<selectKey>`（[stripSelectKeys]＝引擎 `removeSelectKeyNodes` 复刻）——
 *   合法位（insert/update 直接子级）收集进 [XmlStatement.selectKeys]，非法位照样摘下并给 DTD 诊断；
 * - 根元素非 `<mapper>` → [XmlParseException]；非良构 XML → 异常带解析器错误信息。
 *
 * T-IC-02：入参 [CrossNamespaceFragments] 为跨命名空间片段表（由 psi 层
 * [cn.song.mybatisplus.visualizer.psi.XmlCrossNsFragmentResolver] 提供；无 project 的纯文本链传空表，
 * 行为与改动前逐字节一致）。
 */
class XmlMapperParser {

    /**
     * 文本入口（旧签名，**行为逐字不变**）：解析文本为 DOM 后委托 [parse]（Document 重载）。
     *
     * T-PreviewParseOnce（T2）：调用方已有 DOM 时改用 Document 重载，避免为同一份文本建两次树。
     */
    fun parse(fileText: String, crossNamespace: CrossNamespaceFragments = CrossNamespaceFragments.EMPTY): XmlMapperModel =
        parse(parseDocument(fileText), crossNamespace)

    /**
     * DOM 入口（T-PreviewParseOnce / T2）：在**调用方已建好的** [org.w3c.dom.Document] 上建语句模型，
     * 不再解析文本——与 [parse] 的字符串重载逐字同源（后者只是「解析 + 委托本方法」）。
     *
     * **`Document` 是一次性消耗品**：本方法会经 [XmlIncludeExpander.expand] **就地改写**传入的 DOM
     * （include 元素被片段内容原地替换），同一 `Document` **不得二次建模**（第二次建模读到的是已展开
     * 的内容，rawText / 错误汇总都会失真）。需要两份模型就解析两份 DOM。
     *
     * **顺序硬约束**：调用方若还要扫描 include（[scanIncludes] 的 Document 重载），**必须先扫后建模**——
     * expand 会移除 include 元素，建模后再扫就扫不到任何 refid（跨命名空间片段表因此必为空）。
     */
    internal fun parse(
        document: org.w3c.dom.Document,
        crossNamespace: CrossNamespaceFragments = CrossNamespaceFragments.EMPTY,
    ): XmlMapperModel {
        val root: Element = document.documentElement ?: throw XmlParseException("XML 文档为空。")
        if (root.tagName != "mapper") {
            throw XmlParseException("不是 MyBatis mapper 文件：根元素为 <${root.tagName}>（期望 <mapper>）。")
        }
        val errors = mutableListOf<String>()
        val namespaceRaw: String = root.getAttribute("namespace")
        val namespace = namespaceRaw.ifEmpty { null }

        val fragments: Map<String, Element> = childElements(root)
            .filter { it.tagName == "sql" && it.getAttribute("id").isNotEmpty() }
            // D330：`<sql>` 片段体内的 `<selectKey>` 是 DTD 非法位（`sql` 内容模型不含 selectKey，
            // `mybatis-3-mapper.dtd:255`）——真机在 `Error creating document instance` 阶段就整份 mapper
            // 加载失败。必须在 include 展开**之前**摘掉：展开会把片段子节点整段拷进语句，之后 selectKey
            // 的父元素就变成 `insert`（看着像合法位），既丢不掉也不报，位置诊断还会指错父元素。
            .onEach { stripSelectKeys(it, null, errors) }
            .associateBy { it.getAttribute("id") }

        val statements = childElements(root)
            .filter { it.tagName in STATEMENT_TAGS }
            .map { element ->
                val kind = kindOf(element.tagName)
                val databaseId = element.getAttribute("databaseId").ifEmpty { null }
                XmlIncludeExpander.expand(element, fragments, errors, crossNamespace)
                // D330（＝引擎 `XMLStatementBuilder` 的 `removeSelectKeyNodes:126-131`）：include 展开**之后**、
                // 语句体解析**之前**摘除 selectKey——合法位（insert/update 直接子级）收集进 selectKeys，
                // 非法位照样摘下但产出结构化 warning（主 SQL 仍能渲染，不整条判死）。
                val selectKeys = stripSelectKeys(element, kind, errors, databaseId)
                XmlStatement(
                    id = element.getAttribute("id"),
                    kind = kind,
                    node = XmlScriptBuilder().parse(element),
                    parameterType = element.getAttribute("parameterType").ifEmpty { null },
                    rawText = element.textContent,
                    databaseId = databaseId,
                    selectKeys = selectKeys,
                )
            }
        return XmlMapperModel(namespace, statements, errors)
    }

    /**
     * T-IC-01：轻量片段收集——只扫顶层 `<sql id>` 片段（id → 片段内部 XML 文本），
     * **不建语句树、不展开 include、零 PSI 依赖**（跨命名空间解析的目标文件侧入口）。
     *
     * 根元素非 `<mapper>` 或文本非良构 → 空表（调用方按「未找到」降级，绝不抛出）。
     * 同名 id 取后声明者（对齐 MyBatis `configuration.sqlFragments.put` 覆盖语义）。
     */
    fun collectFragments(fileText: String): Map<String, String> =
        collectMapperFragments(fileText)?.fragments ?: emptyMap()

    /** 与 [collectFragments] 同一次解析：额外返回根 namespace（跨命名空间按 namespace 匹配目标文件）。 */
    internal fun collectMapperFragments(fileText: String): XmlMapperFragments? {
        val root = runCatching { parseDocument(fileText).documentElement }.getOrNull() ?: return null
        if (root.tagName != "mapper") return null
        val fragments = childElements(root)
            .filter { it.tagName == "sql" && it.getAttribute("id").isNotEmpty() }
            .associate { it.getAttribute("id") to serializeChildren(it) }
        return XmlMapperFragments(root.getAttribute("namespace").ifEmpty { null }, fragments)
    }

    /**
     * T-IC-02：扫描当前 mapper 文本——根 namespace、顶层片段 id 集、**含 `.` 且本文件无同名片段的**
     * include refid 集（refid 中的 `${name}` 已按 include 自带 property 静态替换，与展开期同语义）。
     *
     * 根元素非 `<mapper>` 或文本非良构 → null（调用方不做跨命名空间收集，沿用既有降级）。
     *
     * **必要条件预筛（T-PreviewParseOnce / T1）**：文本里连字面量 `<include` 都不出现时直接返回 null，
     * 不建 DOM。完备性论证（**别当多余优化删掉**）：
     *  - [collectDottedRefIds] 只认 `child.tagName == "include"` 的**元素节点**；XML 标签必然以字面量
     *    `<include` 开头（`<` 与元素名之间不允许空白）⇒ 文本不含 `<include` ⇒ 不存在 include 元素
     *    ⇒ `dottedRefIds` 必空（更不可能有带 `.` 的 refid）。
     *  - 返回 null 与既有两条 null 出口（根不是 `<mapper>` / 文本非良构）**结果完全等价**：调用方
     *    （[cn.song.mybatisplus.visualizer.psi.XmlCrossNsFragmentResolver.resolve]）一律把 null 当
     *    `CrossNamespaceFragments.EMPTY`，而零 include 时扫描结果本来就是「零 dotted refid ⇒ EMPTY」。
     *  - 判据是**必要条件筛**：允许假阳性（注释/文本/属性值里出现 `<include` 时照旧解析，只多付一次
     *    本来就要付的解析），**禁止假阴性**（真有 include 元素的文件必须继续解析）。
     */
    internal fun scanIncludes(fileText: String): XmlIncludeScan? {
        if (!containsIncludeTag(fileText)) return null
        val document = runCatching { parseDocument(fileText) }.getOrNull() ?: return null
        return scanIncludes(document)
    }

    /**
     * DOM 入口（T-PreviewParseOnce / T2）：在已建好的 [org.w3c.dom.Document] 上做 include 扫描，
     * **不解析文本**——预览链因此可与语句建模共用同一份 DOM（只有一次整份解析）。
     *
     * **顺序硬约束**：本方法必须在 [parse]（Document 重载）**之前**调用。后者经
     * [XmlIncludeExpander.expand] 就地改写 DOM（include 元素被展开内容替换/移除），先建模后扫描会扫不到
     * 任何 refid，跨命名空间片段表静默变空（预览不报错、只是 SQL 少了一段，反向验证 R3 钉这条）。
     *
     * 根元素不是 `<mapper>` → null（与文本重载同义）。
     */
    internal fun scanIncludes(document: org.w3c.dom.Document): XmlIncludeScan? {
        val root = document.documentElement ?: return null
        if (root.tagName != "mapper") return null
        val localIds = childElements(root)
            .filter { it.tagName == "sql" && it.getAttribute("id").isNotEmpty() }
            .mapTo(mutableSetOf()) { it.getAttribute("id") }
        val dotted = mutableSetOf<String>()
        // 只取 include 元素（平台 DOM 的名字检索，顺序无关——结果是 Set）：旧实现是逐节点递归，
        // 每个文本节点/非 include 元素都要过一次 Kotlin 函数调用；10k 行级 mapper 上这段走树实测
        // 2~4 ms，占了「解析次数已降到 1」之后剩下的全部扫描开销。两者**取值集合完全相同**：
        // 旧实现在全树里找 `tagName == "include"` 的元素，这里找全树里同名的元素，且扫描期不写 DOM。
        val includes = document.getElementsByTagName("include")
        for (i in 0 until includes.length) {
            val include = includes.item(i) as? Element ?: continue
            val refid = XmlIncludeExpander.resolveRefid(
                include.getAttribute("refid"),
                XmlIncludeExpander.propertyMap(include),
            )
            if (refid.contains('.') && refid !in localIds) dotted += refid
        }
        return XmlIncludeScan(root.getAttribute("namespace").ifEmpty { null }, localIds, dotted)
    }

    /**
     * 片段内部 XML 文本序列化（T-IC-01）：保留子标签/属性/CDATA/注释，文本与属性值按 XML 规则转义，
     * 供跨命名空间传递后重新解析（平台 LSSerializer 对独立 CDATA 节点不写闭合 `]]>`，故手写）。
     */
    private fun serializeChildren(element: Element): String {
        val sb = StringBuilder()
        val children = element.childNodes
        for (i in 0 until children.length) appendNode(sb, children.item(i))
        return sb.toString()
    }

    private fun appendNode(sb: StringBuilder, node: Node) {
        when (node.nodeType) {
            Node.ELEMENT_NODE -> {
                val element = node as Element
                sb.append('<').append(element.tagName)
                val attrs = element.attributes
                for (i in 0 until attrs.length) {
                    val attr = attrs.item(i)
                    sb.append(' ').append(attr.nodeName).append("=\"").append(escapeAttr(attr.nodeValue)).append('"')
                }
                val children = element.childNodes
                if (children.length == 0) {
                    sb.append("/>")
                } else {
                    sb.append('>')
                    for (i in 0 until children.length) appendNode(sb, children.item(i))
                    sb.append("</").append(element.tagName).append('>')
                }
            }
            Node.TEXT_NODE -> sb.append(escapeText(node.nodeValue))
            Node.CDATA_SECTION_NODE ->
                sb.append("<![CDATA[").append(node.nodeValue.orEmpty().replace("]]>", "]]]]><![CDATA[>")).append("]]>")
            Node.COMMENT_NODE -> sb.append("<!--").append(node.nodeValue.orEmpty()).append("-->")
            else -> Unit // 处理指令等 mapper 片段不出现的节点类型：忽略
        }
    }

    private fun escapeText(text: String?): String = text.orEmpty()
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun escapeAttr(text: String?): String = text.orEmpty()
        .replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        .replace("\n", "&#10;").replace("\r", "&#13;").replace("\t", "&#9;")

    /**
     * 解析 XML 文本为 DOM（安全配置见 [SecureXml]：T-XDH-01 配置收敛 + T-XDH-03 内联 DTD 膨胀预扫）。
     * 注解 `<script>` 等片段解析复用（T-M25-02）。
     */
    internal fun parseDocument(fileText: String): org.w3c.dom.Document =
        runCatching { SecureXml.parse(fileText) }
            .getOrElse { throw XmlParseException("XML 解析失败：${it.message}") }

    private fun childElements(element: Element): List<Element> {
        val result = mutableListOf<Element>()
        val children = element.childNodes
        for (i in 0 until children.length) {
            (children.item(i) as? Element)?.let { result += it }
        }
        return result
    }

    private fun kindOf(tagName: String): XmlStatementKind = when (tagName) {
        "select" -> XmlStatementKind.SELECT
        "insert" -> XmlStatementKind.INSERT
        "update" -> XmlStatementKind.UPDATE
        else -> XmlStatementKind.DELETE
    }

    companion object {
        val STATEMENT_TAGS = setOf("select", "insert", "update", "delete")

        /**
         * include 标签起始字面量（T-PreviewParseOnce / T1 预筛判据）。
         * XML 标签的 `<` 与元素名之间不允许空白 ⇒ 「文本含 include 元素」必然蕴含「文本含本字面量」。
         */
        private const val INCLUDE_TAG_OPEN = "<include"

        /**
         * T-PreviewParseOnce（T1）预筛判据的**唯一出口**：文本里可能出现 `<include` 吗。
         *
         * 必要条件筛——假阳性可以接受（多付一次本来就要付的解析/走树），假阴性不可接受（真有 include
         * 元素却被判成没有）。完备性论证见 [scanIncludes]（文本重载）的 KDoc。
         *
         * 两处共用同一判据：`scanIncludes(fileText)` 用来省掉整份 DOM；预览链（[XmlPreviewService]）
         * 用来省掉「DOM 已有但文件里根本没有 include」时的那趟全树走查。
         */
        internal fun containsIncludeTag(fileText: String): Boolean = fileText.contains(INCLUDE_TAG_OPEN)
    }
}
