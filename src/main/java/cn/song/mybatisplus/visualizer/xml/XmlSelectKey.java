// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/xml/XmlSelectKey.kt 移植（D330）
package cn.song.mybatisplus.visualizer.xml;

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import java.util.ArrayList;
import java.util.List;
import org.w3c.dom.Element;

/**
 * MyBatis {@code <selectKey>}（D330）：引擎里它是<b>独立 MappedStatement</b>（id =
 * {@code <语句id>!selectKey}，{@code SelectKeyGenerator.SELECT_KEY_SUFFIX}），不属主语句的 SqlNode 树。
 *
 * <p>为什么必须单独建模：真引擎 {@code XMLStatementBuilder} 的顺序是
 * {@code applyIncludes}（:73-75）→ {@code evalNodes("selectKey")} + {@code removeSelectKeyNodes}（:126-131）→
 * {@code createSqlSource}（:98）。插件此前缺「摘除」这一层，{@code <selectKey>} 直落
 * {@link XmlScriptBuilder} 的未知标签兜底分支 → 整条语句预览全空（假阳性）。</p>
 *
 * @param id             {@code <语句id>!selectKey}（{@link #SELECT_KEY_SUFFIX} 语义；不含 namespace）
 * @param keyProperty    回写目标属性（{@code keyProperty} 原文，缺省 null）
 * @param order          {@code order} 属性原文（{@code BEFORE} / {@code AFTER} / 其它；缺省 null）
 * @param runBefore      是否在主语句之前执行 = {@code "BEFORE".equals(order)}；缺省按 AFTER
 *                       （引擎 {@code XMLStatementBuilder:153} 的确定映射，不做 iBatis 那种位置推断）
 * @param resultType     {@code resultType} 原文（缺省 null）
 * @param statementType  {@code statementType} 原文（缺省 null）
 * @param body           子语句体（复用 {@link XmlScriptBuilder} 解析；体内 {@code <include>} 由展开器先展开）
 */
public record XmlSelectKey(
        String id,
        String keyProperty,
        String order,
        boolean runBefore,
        String resultType,
        String statementType,
        SqlNode body
) {
}

/** 纯静态工具域（Kotlin 文件内并列顶层声明 → 同名门面类的静态成员）。 */
final class XmlSelectKeyKt {

    /** {@code org.apache.ibatis.mapping.SelectKeyGenerator.SELECT_KEY_SUFFIX}（真引擎常量，逐字对齐）。 */
    static final String SELECT_KEY_SUFFIX = "!selectKey";

    private XmlSelectKeyKt() {
    }

    /**
     * 摘除 {@code element} 子树里的全部 {@code <selectKey>}（D330 ＝ 引擎 {@code removeSelectKeyNodes} 的复刻）。
     *
     * <p><b>必须在 include 展开之后调用</b>：引擎同样是 {@code applyIncludes} → selectKey 摘除 →
     * {@code createSqlSource}，故「语句里有没有 selectKey」按<b>展开后</b>的 DOM 判
     * （片段体内的 selectKey 会被拷贝进语句）。</p>
     *
     * <p>位置矩阵（{@code mybatis-3-mapper.dtd}）：
     * 父元素就是语句元素、且语句是 {@code insert} / {@code update}（{@link XmlStatementKind#INSERT} /
     * {@link XmlStatementKind#UPDATE}）⇒ <b>合法位</b>：摘除并收集进返回表，不产生 warning；
     * 其它任何父元素（{@code sql} / {@code trim} / {@code where} / {@code set} / {@code foreach} /
     * {@code choose} / {@code when} / {@code otherwise} / {@code if} / {@code select} / {@code delete} /
     * {@code selectKey}）⇒ <b>非法位</b>：同样摘除（主 SQL 必须仍能渲染，不走「整条语句判死」），
     * 并向 {@code errors} 推一条结构化 warning（点名实际父元素 + DTD 不允许 + 真机整份 mapper 加载失败 +
     * 改法）。非法位的 warning 是<b>失败档</b>（不是 ℹ 说明）：真机在这份 mapper 上根本跑不起来。</p>
     *
     * @param element    语句元素（{@code select} / {@code insert} / {@code update} / {@code delete}），
     *                   或 {@code <sql>} 片段元素
     * @param kind       语句类型；<b>null ＝ 非语句元素</b>（{@code <sql>} 片段预扫用），此时一律按非法位处理
     * @param errors     解析期 warning 收集表（透传到 {@code XmlPreviewModel.from} 的 {@code errors}）
     * @param databaseId 当前语句的 {@code databaseId} 属性（多方言变体）
     * @return 合法位上摘下的 {@code <selectKey>}（文档序）；非法位与 {@code databaseId} 不匹配的一律不进表
     */
    static List<XmlSelectKey> stripSelectKeys(Element element, XmlStatementKind kind, List<String> errors, String databaseId) {
        List<Element> found = new ArrayList<>();
        collectSelectKeys(element, found);
        if (found.isEmpty()) return List.of();

        List<Element> legal = new ArrayList<>();
        boolean legalInsideClause = kind == XmlStatementKind.INSERT || kind == XmlStatementKind.UPDATE;
        for (Element node : found) {
            // 父元素在摘除前取：摘除会连带 detach 整棵子树，之后再判位置就取不到了。
            Element parent = node.getParentNode() instanceof Element p ? p : null;
            boolean legalPosition = legalInsideClause && parent == element;
            if (legalPosition) {
                legal.add(node);
            } else {
                errors.add(illegalPositionWarning(parent));
            }
        }
        // 先全部摘下再解析体：体内若还有嵌套 selectKey（父元素 != 语句元素 ⇒ 上面已判非法），
        // 必须在解析体之前摘掉，否则 XmlScriptBuilder 会在体中报 Unknown element（与非法位 warning 重复）。
        for (Element node : found) {
            if (node.getParentNode() != null) {
                node.getParentNode().removeChild(node);
            }
        }

        // databaseId 对齐引擎 parseSelectKeyNodes:126-131 的两趟过滤：无 databaseId 的（默认 selectKey）
        // 恒收集，带 databaseId 的只在与语句同方言变体时收集——否则 databaseId="mysql" 的 key SQL
        // 会被挂到默认版语句上。
        List<XmlSelectKey> result = new ArrayList<>(legal.size());
        for (Element node : legal) {
            XmlSelectKey built = buildSelectKey(node, element, databaseId);
            if (built != null) result.add(built);
        }
        return List.copyOf(result);
    }

    /** 收集子树中的全部 {@code <selectKey>}（文档序；{@code element} 自身命中时不收集）。 */
    private static void collectSelectKeys(Element element, List<Element> out) {
        var children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (!(children.item(i) instanceof Element child)) continue;
            if (child.getTagName().equals("selectKey")) out.add(child);
            collectSelectKeys(child, out);
        }
    }

    /** 合法位上的 {@code <selectKey>} → {@link XmlSelectKey}；{@code databaseId} 与语句不同方言 ⇒ null（引擎同样跳过）。 */
    private static XmlSelectKey buildSelectKey(Element node, Element statement, String databaseId) {
        String keyDatabaseId = ifEmpty(node.getAttribute("databaseId"));
        if (keyDatabaseId != null && !keyDatabaseId.equals(databaseId)) return null;
        String order = ifEmpty(node.getAttribute("order"));
        return new XmlSelectKey(
                statement.getAttribute("id") + SELECT_KEY_SUFFIX,
                ifEmpty(node.getAttribute("keyProperty")),
                order,
                "BEFORE".equals(order),
                ifEmpty(node.getAttribute("resultType")),
                ifEmpty(node.getAttribute("statementType")),
                new XmlScriptBuilder().parse(node)
        );
    }

    /**
     * 非法位 warning（中英各一条 bundle key：{@code xml.preview.selectKeyIllegalPosition.warning}）。
     *
     * <p>点名<b>实际父元素</b>（不是常量 {@code sql}）：父元素带 {@code id} 时一并回显
     * （{@code <sql id="memAccountColumn">}），用户能直接对上文件里的那一段。</p>
     */
    private static String illegalPositionWarning(Element parent) {
        String parentTag = parent != null ? parent.getTagName() : "mapper";
        String parentId = parent != null ? parent.getAttribute("id") : "";
        String label = parentId.isEmpty() ? parentTag : parentTag + " id=\"" + parentId + "\"";
        return MpSqlVisualizerBundle.message("xml.preview.selectKeyIllegalPosition.warning", label);
    }

    /** Kotlin {@code ifEmpty { null }}：空串归一为 null。 */
    private static String ifEmpty(String value) {
        return value.isEmpty() ? null : value;
    }
}
