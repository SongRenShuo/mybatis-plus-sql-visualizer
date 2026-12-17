// T-SyncK2JMaster182 自 master src/test/kotlin/cn/song/mybatisplus/visualizer/xml/MybatisSelectKeyBoundaryTest.kt 移植
package cn.song.mybatisplus.visualizer.xml;

import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.ui.XmlPreviewService;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import org.junit.Test;
import org.w3c.dom.Element;

/**
 * D330 边界守卫（纯测试，Lane B）：MyBatis 链对 `<selectKey>` 的「Unknown element」只允许在
 * **语句建树层** {@link XmlScriptBuilder} 保持，摘除必须发生在解析层 `XmlMapperParser`——
 * 注解 `<script>` 链与建树层本身都不许被顺手「修好」。
 *
 * **守什么 / 反向意义**：D330 要修的是「合法位置的 `<selectKey>`（`<insert>`/`<update>` 直接子级，
 * MyBatis DTD 允许的位置）被判成未知标签，导致整条语句预览全空」。正确修法只有一条：复刻
 * 引擎 `XMLStatementBuilder.processSelectKeyNodes` 的**前置摘除**——在 `XmlMapperParser`
 * 展开 include 之后、建树之前把直接子级 `selectKey` 摘掉。一旦有人图省事改在别处，本类立刻变红：
 *  - 把 `selectKey` 加进 {@link XmlScriptBuilder} 的标签分派表（或让它「识别后静默忽略」）：
 *    注解 `<script>` 链与 XML 链共用**同一个**建树层，而真机 `XMLLanguageDriver` 不走
 *    `XMLStatementBuilder`（`<script>` 里写 `selectKey` 真机同样报 Unknown element）——
 *    建树层放行就等于注解链跑在真机前面，制造第二处「我以为我支持」的假阳性；
 *  - 摘除下探进 `<if>` 等位置：那些位置 DTD 内容模型本就不含 `selectKey`（真机是整份 mapper
 *    加载失败），插件该报的仍是 Unknown element，不该被「顺手兼容」掩盖。
 * ⇒ 本类是 D330 的**反向守卫**：它不验修复，只验「修复不许越界」，修复落地后应逐字节保持全绿。
 *
 * **注解链入口（实测形态，非猜）**：`xml/AnnotationSqlParser.parse(sqlText, kind, paramNames, …)`
 * 是纯文本公开入口（`paramNames` 为 mock 参数名），内部按 `startsWith("<script>")` 分派：
 * 是则包 DOM 走 {@link XmlScriptBuilder}，否则整段当 `TextSqlNode`。它**不需要 IntelliJ Project**
 * （PSI 提取在 `ui/AnnotationSqlPreviewService`，本类不碰），故此处直接调用真实注解链入口，
 * 不必退化成 {@link XmlScriptBuilder} 直调。
 */
public class MybatisSelectKeyBoundaryTest {

    /** 判据字符串：与引擎 `XMLScriptBuilder.parseDynamicTags` 的兜底分支同形。 */
    private static final String UNKNOWN_SELECT_KEY = "Unknown element <selectKey> in SQL statement.";

    private Element element(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .getDocumentElement();
    }

    // ---------- 1. 建树层：selectKey 直连 insert（合法位置）依旧未知元素 ----------

    @Test
    public void 直连insert的selectKey_建树抛未知元素() throws Exception {
        // 真机这条语句是**合法**的（DTD 允许 insert 直接子级 selectKey，引擎先摘除再建树），
        // 即：D330 要修的正是这个位置。但修法只能在解析层摘除——建树层若自己认了 selectKey，
        // 注解 `<script>` 链（下一条用例）会一起被放行。
        Element insert = element(
                "<insert id=\"insertUser\">INSERT INTO t_user (id, name) VALUES (#{id}, #{name})"
                        + "<selectKey keyProperty=\"id\" resultType=\"long\" order=\"AFTER\">SELECT LAST_INSERT_ID()</selectKey>"
                        + "</insert>");
        XmlScriptException ex = assertThrows(XmlScriptException.class, () -> new XmlScriptBuilder().parse(insert));
        assertEquals(UNKNOWN_SELECT_KEY, ex.getMessage());
    }

    @Test
    public void if内selectKey_建树抛未知元素() throws Exception {
        // 位置边界：`<if>` 内容模型不含 selectKey（真机在这一层就被 DTD 拒、整份 mapper 加载失败），
        // 因此 D330 的摘除矩阵**不许下探**到 if/片段等非法位置——下探会把「你写错了（结构非法）」
        // 静默成「能渲染」，正是 D330 要治的错误归因换个方向复发。
        Element insert = element(
                "<insert id=\"insertUserGen\">INSERT INTO t_user (name) VALUES (#{name})"
                        + "<if test=\"genId\">"
                        + "<selectKey keyProperty=\"id\" resultType=\"long\" order=\"BEFORE\">SELECT 1</selectKey>"
                        + "</if></insert>");
        XmlScriptException ex = assertThrows(XmlScriptException.class, () -> new XmlScriptBuilder().parse(insert));
        assertEquals(UNKNOWN_SELECT_KEY, ex.getMessage());
    }

    // ---------- 2. 注解 `<script>` 链：与建树层同源（真机同形） ----------

    @Test
    public void 注解script链的selectKey_同源抛未知元素() {
        AnnotationSqlParser parser = new AnnotationSqlParser();
        String script = "<script>INSERT INTO t_user (id, name) VALUES (#{id}, #{name})"
                + "<selectKey keyProperty=\"id\" resultType=\"long\" order=\"AFTER\">SELECT LAST_INSERT_ID()</selectKey>"
                + "</script>";

        // 同源判据：同一个异常类型 + 同一句话（真机 XMLLanguageDriver 不走 XMLStatementBuilder ⇒ 同形）。
        XmlScriptException ex = assertThrows(XmlScriptException.class,
                () -> parser.parse(script, XmlStatementKind.INSERT, List.of("id", "name")));
        assertEquals(UNKNOWN_SELECT_KEY, ex.getMessage());

        // 对照 1：把 selectKey 拿掉，同一条 script 立刻正常渲染——证明上面那一抛确实归因于 selectKey，
        // 而不是链本身坏了（否则守卫就变成「钉一个假现象」）。
        XmlPreviewModel withoutSelectKey = parser.parse(
                "<script>INSERT INTO t_user (id, name) VALUES (#{id}, #{name})"
                        + "<if test=\"name != null\"> AND x = 1</if></script>",
                XmlStatementKind.INSERT,
                List.of("id", "name"));
        assertEquals("INSERT INTO t_user (id, name) VALUES (?, ?)  AND x = 1",
                withoutSelectKey.renderSql().sql());

        // 对照 2：非 `<script>` 的纯文本注解分支根本不解释标签——`<selectKey>` 在那儿只是字面量文本，
        // 既不该报错也不该被摘除（守卫的边界只覆盖 DOM 建树路径，别把它扩散成全文扫描）。
        XmlPreviewModel plainText = parser.parse(
                "INSERT INTO t VALUES (1) /* <selectKey> */",
                XmlStatementKind.INSERT,
                List.of());
        assertEquals("INSERT INTO t VALUES (1) /* <selectKey> */", plainText.renderSql().sql());
    }

    // ---------- 3. 零回归：不含 selectKey 的 mapper 预览逐字节不变 ----------

    /**
     * 零回归夹具（含 include + `<if>` + `<foreach>` + `<where>`，**不含** selectKey）：
     * D330 的摘除逻辑与诊断文案都不得碰到这条路径——判定标准是 `preview()` 产物逐字节相等。
     */
    private static final String MAPPER_WITHOUT_SELECT_KEY = """
            <mapper namespace="com.example.OrderMapper">
              <sql id="baseColumns">id, name, status</sql>
              <select id="selectByCondition" resultType="map">
                SELECT <include refid="baseColumns"/>
                FROM t_order
                <where>
                  <if test="name != null">AND name = #{name}</if>
                  <if test="ids != null">AND id IN
                    <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                  </if>
                </where>
                ORDER BY id
              </select>
            </mapper>
            """;

    @Test
    public void 无selectKey的mapper预览_逐字节零回归() {
        PreviewResult result = XmlPreviewService.INSTANCE
                .preview(MAPPER_WITHOUT_SELECT_KEY, "selectByCondition");

        // 逐字节期望：行内双空格（`SELECT  id` / `WHERE  name`）与行首缩进都是「保留原文空白 + 标签
        // 拼缝」的真实形态，照抄实测，不是排版笔误——D330 前后必须一模一样。
        assertEquals(
                "SELECT  id, name, status \n"
                        + "    FROM t_order\n"
                        + "     WHERE  name = ?\n"
                        + "      AND id IN\n"
                        + "        (?,?) \n"
                        + "    ORDER BY id",
                result.getSql());
        assertEquals(
                "SELECT id, name, status FROM t_order WHERE name = ? AND id IN (?,?) ORDER BY id",
                result.getCompactSql());
        // include 展开列名与 foreach 默认 2 次展开各自的参数位点（`__frch_` 前缀是引擎同款命名）
        assertEquals(List.of("name", "__frch_id_0", "__frch_id_1"), result.getUnresolvedParams());
        // 无解析/渲染错误：D330 新增的诊断（非法位置、摘除后 ℹ 说明）都不该出现在这条干净语句上
        assertNull(result.getWarning());
        XmlPreviewModel model = result.getXmlModel();
        assertEquals("selectByCondition", model.getStatementId());
        assertEquals(List.of("name != null", "ids != null"),
                model.getConditionViews().stream().map(XmlConditionView::label).toList());

        // 条件全关：`<where>` 整体不产出（TrimSqlNode 空内容不拼 WHERE 关键字）——摘除逻辑不得让
        // 任何空分支残留成空行以外的产物。
        XmlPreviewState allOff = new XmlPreviewState(Set.of(), model.defaultState().forEachCounts(),
                model.defaultState().forEachNulls(), model.defaultState().bindOverrides());
        assertEquals(
                "SELECT  id, name, status \n"
                        + "    FROM t_order\n"
                        + "     \n"
                        + "    ORDER BY id",
                model.renderSql(allOff).sql());

        // 只开第一个条件：foreach 分支关闭后 WHERE 只剩 name 占位（IN 片段整段消失）。
        XmlPreviewState onlyName = new XmlPreviewState(
                Set.of(model.getConditionViews().get(0).id()),
                model.defaultState().forEachCounts(),
                model.defaultState().forEachNulls(),
                model.defaultState().bindOverrides());
        assertEquals(
                "SELECT  id, name, status \n"
                        + "    FROM t_order\n"
                        + "     WHERE  name = ? \n"
                        + "    ORDER BY id",
                model.renderSql(onlyName).sql());
    }
}
