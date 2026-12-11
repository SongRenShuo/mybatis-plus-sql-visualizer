package cn.song.mybatisplus.visualizer.xml

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import org.w3c.dom.Element

/**
 * MyBatis `<selectKey>`（D330）：引擎里它是**独立 MappedStatement**（id = `<语句id>!selectKey`，
 * `SelectKeyGenerator.SELECT_KEY_SUFFIX`），不属主语句的 SqlNode 树。
 *
 * 为什么必须单独建模：真引擎 `XMLStatementBuilder` 的顺序是
 * `applyIncludes`（:73-75）→ `evalNodes("selectKey")` + `removeSelectKeyNodes`（:126-131）→
 * `createSqlSource`（:98）。插件此前缺「摘除」这一层，`<selectKey>` 直落
 * [XmlScriptBuilder] 的未知标签兜底分支 → 整条语句预览全空（假阳性）。
 *
 * @param id             `<语句id>!selectKey`（[SELECT_KEY_SUFFIX] 语义；不含 namespace）
 * @param keyProperty    回写目标属性（`keyProperty` 原文，缺省 null）
 * @param order          `order` 属性原文（`BEFORE` / `AFTER` / 其它；缺省 null）
 * @param runBefore      是否在主语句之前执行 = `"BEFORE" == order`；缺省按 AFTER
 *                       （引擎 `XMLStatementBuilder:153` 的确定映射，**不做** iBatis 那种位置推断）
 * @param resultType     `resultType` 原文（缺省 null）
 * @param statementType  `statementType` 原文（缺省 null）
 * @param body           子语句体（复用 [XmlScriptBuilder] 解析；体内 `<include>` 由展开器先展开）
 */
data class XmlSelectKey(
    val id: String,
    val keyProperty: String?,
    val order: String?,
    val runBefore: Boolean,
    val resultType: String?,
    val statementType: String?,
    val body: SqlNode,
)

/** `org.apache.ibatis.mapping.SelectKeyGenerator.SELECT_KEY_SUFFIX`（真引擎常量，逐字对齐）。 */
const val SELECT_KEY_SUFFIX: String = "!selectKey"

/**
 * 摘除 `element` 子树里的全部 `<selectKey>`（D330 ＝ 引擎 `removeSelectKeyNodes` 的复刻）。
 *
 * **必须在 include 展开之后调用**：引擎同样是 `applyIncludes` → selectKey 摘除 → `createSqlSource`，
 * 故「语句里有没有 selectKey」按**展开后**的 DOM 判（片段体内的 selectKey 会被拷贝进语句）。
 *
 * 位置矩阵（`mybatis-3-mapper.dtd`，见计划册 §1.3）：
 *  - 父元素就是语句元素、且语句是 `insert` / `update`（[XmlStatementKind.INSERT] / [XmlStatementKind.UPDATE]）
 *    ⇒ **合法位**：摘除并收集进返回表，不产生 warning；
 *  - 其它任何父元素（`sql` / `trim` / `where` / `set` / `foreach` / `choose` / `when` / `otherwise` /
 *    `if` / `select` / `delete` / `selectKey`）⇒ **非法位**：同样摘除（主 SQL 必须仍能渲染，
 *    不走「整条语句判死」），并向 [errors] 推一条结构化 warning（点名实际父元素 + DTD 不允许 +
 *    真机整份 mapper 加载失败 + 改法）。
 *
 * 非法位的 warning 是**失败档**（不是 ℹ 说明）：真机在这份 mapper 上根本跑不起来，
 * 措辞必须点破这点（`docs/LESSONS.md` L163 同族：别把结构性错误表述成「参数没选好」）。
 *
 * @param element    语句元素（`select` / `insert` / `update` / `delete`），或 `<sql>` 片段元素
 * @param kind       语句类型；**null ＝ 非语句元素**（`<sql>` 片段预扫用），此时一律按非法位处理
 * @param errors     解析期 warning 收集表（透传到 [XmlPreviewModel.from] 的 `errors`）
 * @param databaseId 当前语句的 `databaseId` 属性（多方言变体；见下方过滤口径）
 * @return 合法位上摘下的 `<selectKey>`（文档序）；非法位与 `databaseId` 不匹配的一律不进表
 */
internal fun stripSelectKeys(
    element: Element,
    kind: XmlStatementKind?,
    errors: MutableList<String>,
    databaseId: String? = null,
): List<XmlSelectKey> {
    val found = mutableListOf<Element>()
    collectSelectKeys(element, found)
    if (found.isEmpty()) return emptyList()

    val legal = mutableListOf<Element>()
    val legalInsideClause = kind == XmlStatementKind.INSERT || kind == XmlStatementKind.UPDATE
    for (node in found) {
        // 父元素在**摘除前**取：摘除会连带 detach 整棵子树，之后再判位置就取不到了。
        val parent = node.parentNode as? Element
        val legalPosition = legalInsideClause && parent === element
        if (legalPosition) legal += node else errors += illegalPositionWarning(parent)
    }
    // 先全部摘下再解析体：体内若还有嵌套 selectKey（父元素 != 语句元素 ⇒ 上面已判非法），
    // 必须在解析体之前摘掉，否则 XmlScriptBuilder 会在体中报 Unknown element（与非法位 warning 重复）。
    found.forEach { node -> node.parentNode?.removeChild(node) }

    // databaseId 对齐引擎 `parseSelectKeyNodes:126-131` 的两趟过滤：无 `databaseId` 的（默认 selectKey）
    // 恒收集，带 `databaseId` 的只在与语句同方言变体时收集——否则 `databaseId="mysql"` 的 key SQL
    // 会被挂到默认版语句上（同 id 多方言变体的既有锚点口径见 [XmlStatementAnchor]）。
    return legal.mapNotNull { node -> buildSelectKey(node, element, databaseId) }
}

/** 收集子树中的全部 `<selectKey>`（文档序；[element] 自身命中时不收集）。 */
private fun collectSelectKeys(element: Element, out: MutableList<Element>) {
    val children = element.childNodes
    for (i in 0 until children.length) {
        val child = children.item(i) as? Element ?: continue
        if (child.tagName == "selectKey") out += child
        collectSelectKeys(child, out)
    }
}

/** 合法位上的 `<selectKey>` → [XmlSelectKey]；`databaseId` 与语句不同方言 ⇒ null（引擎同样跳过）。 */
private fun buildSelectKey(node: Element, statement: Element, databaseId: String?): XmlSelectKey? {
    val keyDatabaseId = node.getAttribute("databaseId").ifEmpty { null }
    if (keyDatabaseId != null && keyDatabaseId != databaseId) return null
    val order = node.getAttribute("order").ifEmpty { null }
    return XmlSelectKey(
        id = statement.getAttribute("id") + SELECT_KEY_SUFFIX,
        keyProperty = node.getAttribute("keyProperty").ifEmpty { null },
        order = order,
        runBefore = order == "BEFORE",
        resultType = node.getAttribute("resultType").ifEmpty { null },
        statementType = node.getAttribute("statementType").ifEmpty { null },
        body = XmlScriptBuilder().parse(node),
    )
}

/**
 * 非法位 warning（中英各一条 bundle key：`xml.preview.selectKeyIllegalPosition.warning`）。
 *
 * 点名**实际父元素**（不是常量 `sql`）：父元素带 `id` 时一并回显（`<sql id="memAccountColumn">`），
 * 用户能直接对上文件里的那一段。
 */
private fun illegalPositionWarning(parent: Element?): String {
    val parentTag = parent?.tagName ?: "mapper"
    val parentId = parent?.getAttribute("id").orEmpty()
    val label = if (parentId.isNotEmpty()) "$parentTag id=\"$parentId\"" else parentTag
    return MpSqlVisualizerBundle.message("xml.preview.selectKeyIllegalPosition.warning", label)
}