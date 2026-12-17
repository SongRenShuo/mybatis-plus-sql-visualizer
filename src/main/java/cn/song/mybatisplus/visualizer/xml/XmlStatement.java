// T-SyncK2JMaster187 增量（O-77 T-EwStatementScope）：新增 rawText 组件
package cn.song.mybatisplus.visualizer.xml;

import java.util.List;

/**
 * 解析出的语句（id + SqlNode 树 + parameterType 元信息）。
 *
 * @param id             语句 id
 * @param kind           语句类型
 * @param node           SqlNode 树
 * @param parameterType parameterType（可能为 null）
 * @param rawText        O-77 T-EwStatementScope：语句原文（include 展开后的 element.textContent，实体已解码，
 *                       不含标签/属性/注释）——MP 占位按语句域扫描用。null＝非 mapper 解析链构造
 *                       （注解 {@code <script>} 等），调用方回落文件全文
 * @param databaseId     T-PreviewDatabaseIdAnchored（A5）：{@code databaseId} 属性值（多方言变体，如
 *                       {@code mysql}）；无该属性 → null（默认版）。同一 {@code id} 可有多条语句、
 *                       靠此属性区分（MyBatis {@code databaseId} 语义）
 * @param selectKeys     D330：语句<b>合法位</b>（{@code <insert>} / {@code <update>} 直接子级）上的
 *                       {@code <selectKey>}——引擎在 {@code removeSelectKeyNodes} 后把它们注册成独立的
 *                       {@code <语句id>!selectKey} 语句，不参与主 SQL 渲染。默认空表：既有构造点
 *                       （含注解 {@code <script>} 链）零影响
 */
public record XmlStatement(
        String id,
        XmlStatementKind kind,
        SqlNode node,
        String parameterType,
        String rawText,
        String databaseId,
        List<XmlSelectKey> selectKeys
) {

    /** Kotlin 默认参数等价重载：{@code rawText} 缺省为 {@code null}（非 mapper 解析链构造）。 */
    public XmlStatement(String id, XmlStatementKind kind, SqlNode node, String parameterType) {
        this(id, kind, node, parameterType, null);
    }

    /** Kotlin 默认参数等价重载：{@code rawText} 缺省 null + {@code databaseId}/{@code selectKeys} 缺省空。 */
    public XmlStatement(String id, XmlStatementKind kind, SqlNode node, String parameterType, String rawText) {
        this(id, kind, node, parameterType, rawText, null, List.of());
    }
}
