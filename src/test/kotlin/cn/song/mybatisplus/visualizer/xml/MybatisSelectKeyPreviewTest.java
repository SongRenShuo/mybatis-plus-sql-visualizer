// T-SyncK2JMaster182 自 master src/test/kotlin/cn/song/mybatisplus/visualizer/xml/MybatisSelectKeyPreviewTest.kt 移植
package cn.song.mybatisplus.visualizer.xml;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.ui.XmlPreviewService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * D330 T-MybatisSelectKey —— MyBatis 链 `<selectKey>` 摘除与位置诊断（E1–E6）。
 *
 * ## 背景（实测，非推断）
 * 真引擎 `XMLStatementBuilder` 的顺序是 `applyIncludes`（:73-75）→ `evalNodes("selectKey")` +
 * `removeSelectKeyNodes`（:126-131）→ `createSqlSource`（:98）。插件此前缺中间那一步，
 * 于是 `<selectKey>` 直落 {@link XmlScriptBuilder} 的未知标签兜底分支 → `Unknown element <selectKey>`
 * → `XmlPreviewService.emptyResult` → 整条语句预览全空（假阳性 P0）。
 *
 * DTD 事实（`mybatis-3-mapper.dtd`，3.5.19 jar 内）：只有 `insert`（:190）/ `update`（:215）的内容模型
 * 含 `selectKey`；`select`（:170）/ `delete`（:230）/ `sql`（:255）/ `trim` / `where` / `set` /
 * `foreach` / `choose` / `when` / `otherwise` / `if` 一律不允许 → 真机在
 * `Error creating document instance` 阶段**整份 mapper 加载失败**。
 *
 * ## 断言面
 *  - 合法位（`<insert>` / `<update>` 直接子级）：主 SQL 逐字节对齐真引擎（E1/E2/E3），
 *    `selectKeys` 收下并留 ℹ 档说明（E6），**不再**出现 `Unknown element`；
 *  - 非法位（`<sql>` 片段内 / `<if>` 内 / `<select>` 直接子级）：主 SQL 仍渲染（不整条判死），
 *    warning 是**失败档**（`informationalWarning == false`）且点名实际父元素（E4）；
 *  - 真机对照（E5）：`RealEngineDriver` 同一批夹具——合法三例 OK 且与插件逐字节一致，
 *    非法两例在真机上就是 `BuilderException: Error creating document instance`。
 *
 * 真机侧只做「事实基线」，**不为让真机通过而改夹具**（E4 的降级渲染是插件侧的有意超集）。
 */
public class MybatisSelectKeyPreviewTest {

    // ------------------------------------------------------------------
    // 夹具装载（缺件显式失败，不静默跳过）
    // ------------------------------------------------------------------

    private String fixture(String name) {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("fixtures/selectkey/" + name)) {
            if (in == null) {
                throw new IllegalStateException("夹具缺失：src/test/resources/fixtures/selectkey/" + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("夹具读取失败：" + name, e);
        }
    }

    private String compact(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    /** 去掉文本里的 `<selectKey>` 块（「去掉 selectKey 后的语句」对照用）。 */
    private String withoutSelectKey(String xml) {
        return Pattern.compile("[ \\t]*<selectKey\\b[\\s\\S]*?</selectKey>").matcher(xml).replaceAll("");
    }

    private PreviewResult preview(String name, String statementId) {
        return new XmlPreviewService().preview(fixture(name), statementId);
    }

    // ------------------------------------------------------------------
    // 合法位：E1 / E2 / E3（C / D / E3 夹具）
    // ------------------------------------------------------------------

    /**
     * E1：`<insert>` + 直接 `<selectKey>`（标准写法）。真机读数（tmp/repro-selectkey-include/out.txt）：
     * `insert into mem_member_account (ID, TENANT_ID) values (?, ?)`，参数 `[id, tenantId]`。
     */
    @Test
    public void E1_insert直接子级selectKey_主SQL逐字节对齐真机且不再UnknownElement() {
        PreviewResult result = preview("C-directSelectKeyInsert.xml", "insertWithDirectSelectKey");
        assertEquals("insert into mem_member_account (ID, TENANT_ID) values (?, ?)", result.getCompactSql());
        assertEquals(List.of("id", "tenantId"), result.getUnresolvedParams());
        assertFalse("合法位不得再报 Unknown element",
                result.getWarning() == null ? false : result.getWarning().contains("Unknown element"));

        List<XmlSelectKey> collected = result.getXmlModel() == null
                ? List.of() : result.getXmlModel().getSelectKeys();
        assertEquals("合法位的 selectKey 必须收进 XmlStatement.selectKeys", 1, collected.size());
        XmlSelectKey selectKey = collected.get(0);
        assertEquals("insertWithDirectSelectKey!selectKey", selectKey.id());
        assertEquals("id", selectKey.keyProperty());
        assertEquals("BEFORE", selectKey.order());
        assertTrue(selectKey.runBefore());
        assertEquals("java.lang.Long", selectKey.resultType());
        assertEquals(null, selectKey.statementType());
    }

    /** E2：`<selectKey>` 体内 `<include>`（片段展开发生在摘除之前，体内文本随元素一起摘下）。 */
    @Test
    public void E2_selectKey体内include_主SQL与E1一致() {
        PreviewResult result = preview("D-includeInSelectKey.xml", "insertWithIncludeInSelectKey");
        assertEquals("insert into mem_member_account (ID, TENANT_ID) values (?, ?)", result.getCompactSql());
        assertEquals(List.of("id", "tenantId"), result.getUnresolvedParams());
        assertFalse(result.getWarning() == null ? false : result.getWarning().contains("Unknown element"));
        assertEquals(1, result.getXmlModel().getSelectKeys().size());
        // 片段体（序列查询）不属主语句：主 SQL 里不得残留
        assertFalse("selectKey 体不得混入主 SQL", result.getSql().contains("NEXT_ID"));
    }

    /** E3：`<update>` + `<selectKey>`（DTD 另一个合法位），`order=AFTER` → `runBefore == false`。 */
    @Test
    public void E3_update直接子级selectKey_合法位且orderAFTER() {
        PreviewResult result = preview("E3-updateWithSelectKey.xml", "updateWithSelectKey");
        assertEquals("update mem_member_account set STATUS = ? where ID = ?", result.getCompactSql());
        assertEquals(List.of("status", "id"), result.getUnresolvedParams());
        assertEquals(1, result.getXmlModel().getSelectKeys().size());
        XmlSelectKey selectKey = result.getXmlModel().getSelectKeys().get(0);
        assertEquals("updateWithSelectKey!selectKey", selectKey.id());
        assertEquals("AFTER", selectKey.order());
        assertFalse(selectKey.runBefore());
    }

    // ------------------------------------------------------------------
    // E6：合法摘除后的 ℹ 说明（拍板 2 / 拍板 3）
    // ------------------------------------------------------------------

    @Test
    public void E6_合法摘除留痕_信息级说明含子语句id与order语义() {
        PreviewResult result = preview("C-directSelectKeyInsert.xml", "insertWithDirectSelectKey");
        assertEquals("摘除合法位 selectKey 必须是信息级（ℹ）", true, result.isInformationalWarning());
        String warning = result.getWarning() == null ? "" : result.getWarning();
        assertTrue("说明需点名子语句 id（<语句id>!selectKey）：" + warning, warning.contains("!selectKey"));
        assertTrue("说明需回显 order 原文：" + warning, warning.contains("order=BEFORE"));
        assertTrue("说明需给出引擎语义：" + warning,
                warning.contains("主语句之前") || warning.toLowerCase(java.util.Locale.ROOT).contains("before"));
    }

    @Test
    public void E6_order缺省_说明写order未写按AFTER() {
        PreviewResult result = preview("F-selectKeyNoOrderInsert.xml", "insertWithDefaultOrderSelectKey");
        String warning = result.getWarning() == null ? "" : result.getWarning();
        assertTrue("缺省 order 需明说（不许抄 iBatis 的位置推断）：" + warning,
                warning.contains("order 未写（按 AFTER）"));
        assertTrue(result.isInformationalWarning());
        assertEquals(false, result.getXmlModel().getSelectKeys().get(0).runBefore());
    }

    // ------------------------------------------------------------------
    // 非法位：E4（A / E / G / S 夹具）——降级渲染 + 失败档诊断
    // ------------------------------------------------------------------

    /**
     * E4（用户报障形态）：`<selectKey>` 在 `<sql>` 片段内，被 `<select>` include。
     *
     * 真机在这份 mapper 上**整份加载失败**（`BuilderException: Error creating document instance`），
     * 但插件按拍板 1 降级渲染主 SQL——用户那条 select 只有一个片段坏，判死会连能看的 90% 一起吞掉。
     */
    @Test
    public void E4_selectKey在sql片段内被select引用_主SQL非空且warning点名sql() {
        String xml = fixture("A-selectKeyInSqlFragment.xml");
        PreviewResult result = new XmlPreviewService().preview(xml, "findOneBaseInfoByMem");
        assertTrue("非法位也必须渲染主 SQL（不许再走 emptyResult）：'" + result.getSql() + "'",
                !result.getSql().isBlank());
        assertTrue(result.getUnresolvedParams().contains("subSubject"));
        // 「SQL 等于去掉 selectKey 后的语句」：空白归一后与「同一份文本删掉 selectKey 块」的渲染逐字节相等。
        // 只比 compact 不比原文——原文的差异仅是**文本节点切分**：DOM 里摘掉元素后留下两个相邻空白文本段，
        // 渲染器（同引擎 `DynamicContext.appendSql` 的 `StringJoiner(" ")`）段间补一个空格；而文本删块后
        // 是连成**一个**文本节点。空白归一把这处差异抹掉，token 与 `?` 位点不受影响。
        PreviewResult reference = new XmlPreviewService().preview(withoutSelectKey(xml), "findOneBaseInfoByMem");
        assertEquals(reference.getCompactSql(), result.getCompactSql());
        assertEquals(
                "选中的这段 select 必须完整渲染成「去掉 selectKey 后的语句」",
                "select MI.ID, MI.ID_TYPE, MI.IDENTITY, MI.STATUS , BI.CUST_ID, BI.CUST_NAME , MN.MEM_NO "
                        + "from mem_member_account MA LEFT join mem_info MI on MI.ID = MA.ID "
                        + "where MA.tenant_id = ? and BI.CUST_ID = ?",
                result.getCompactSql());
        assertFalse("selectKey 体不得混入主 SQL", result.getSql().contains("SYS_GUID"));

        String warning = result.getWarning() == null ? "" : result.getWarning();
        assertTrue("必须点明 DTD 不允许该位置：" + warning, warning.contains("DTD"));
        assertTrue("必须点名实际父元素（sql 片段）：" + warning, warning.contains("<sql id=\"memAccountColumn\">"));
        assertTrue("必须点明真机会整份加载失败：" + warning,
                warning.contains("整份") || warning.contains("whole mapper"));
        assertFalse("不得再塌缩成 Unknown element：" + warning, warning.contains("Unknown element <selectKey>"));
        assertEquals("非法位是失败档，不是 ℹ 说明", false, result.isInformationalWarning());
    }

    /** E4（insert 也一样的 DTD 事实：只看文档嵌套，与「谁 include 谁」无关）。 */
    @Test
    public void E4_selectKey在sql片段内被insert引用_主SQL非空且不收进selectKeys() {
        PreviewResult result = preview("E-selectKeyInSqlFragmentIncludedByInsert.xml", "insertWithIncludeSelectKey");
        assertTrue("非法位也必须渲染主 SQL：'" + result.getSql() + "'", !result.getSql().isBlank());
        assertTrue(result.getCompactSql().startsWith("insert into mem_member_account (ID, TENANT_ID) values (?, ?)"));
        assertTrue(result.getUnresolvedParams().containsAll(List.of("id", "tenantId")));
        assertFalse(result.getSql().contains("SYS_GUID"));
        assertEquals("非法位不得混进合法 selectKeys", List.of(),
                result.getXmlModel() == null ? List.of() : result.getXmlModel().getSelectKeys());
        String warning = result.getWarning() == null ? "" : result.getWarning();
        assertTrue(warning.contains("DTD"));
        assertTrue("父元素来自实际位置：" + warning, warning.contains("<sql id=\"memAccountColumn\">"));
        assertFalse(warning.contains("Unknown element <selectKey>"));
        assertEquals(false, result.isInformationalWarning());
    }

    /** `select` 直接挂 selectKey——DTD 同样非法（内容模型不含 selectKey）：父元素名必须是 `select`。 */
    @Test
    public void E4_select直接子级selectKey_属非法位且父元素名来自实际位置() {
        PreviewResult result = preview("S-selectKeyInSelect.xml", "selectWithDirectSelectKey");
        assertTrue(!result.getSql().isBlank());
        assertEquals("select MI.ID from mem_member_account MI where MI.ID = ?", result.getCompactSql());
        assertEquals(List.of(),
                result.getXmlModel() == null ? List.of() : result.getXmlModel().getSelectKeys());
        String warning = result.getWarning() == null ? "" : result.getWarning();
        assertTrue("父元素名必须来自实际位置（select）：" + warning,
                warning.contains("<select id=\"selectWithDirectSelectKey\">"));
        assertEquals(false, result.isInformationalWarning());
    }

    /** `<if>` 内的 selectKey：父元素名取 `if`（R4 —— 文案里的位置不许写成常量 `sql`）。 */
    @Test
    public void E4_selectKey在if内_父元素名取if() {
        PreviewResult result = preview("G-selectKeyNestedInIf.xml", "insertNestedSelectKey");
        assertTrue(!result.getSql().isBlank());
        assertTrue("if 段默认展开，主 SQL 仍完整：" + result.getCompactSql(),
                result.getCompactSql().startsWith("insert into mem_member_account"));
        String warning = result.getWarning() == null ? "" : result.getWarning();
        assertTrue("父元素名必须是 if：" + warning, warning.contains("<if"));
        assertFalse("位置文案不得是常量 sql：" + warning, warning.contains("<sql"));
        assertFalse(warning.contains("Unknown element <selectKey>"));
        assertEquals(false, result.isInformationalWarning());
    }

    // ------------------------------------------------------------------
    // databaseId 对齐引擎两趟过滤（拍板外的引擎口径，见 XmlSelectKey KDoc）
    // ------------------------------------------------------------------

    @Test
    public void databaseId不同的selectKey不与语句配对() {
        XmlMapperModel parsed = new XmlMapperParser().parse(fixture("H-databaseIdSelectKey.xml"));
        XmlStatement variant = parsed.statements().stream()
                .filter(s -> "insertVariant".equals(s.getId())).findFirst().orElseThrow();
        XmlStatement defaultStmt = parsed.statements().stream()
                .filter(s -> "insertDefault".equals(s.getId())).findFirst().orElseThrow();
        assertEquals("同方言变体才收集", List.of("insertVariant!selectKey"),
                variant.getSelectKeys().stream().map(XmlSelectKey::id).toList());
        assertEquals("默认版语句不得挂 mysql 变体的 key SQL", List.of(), defaultStmt.getSelectKeys());
        assertTrue("databaseId 不匹配不是错误（引擎静默跳过）", parsed.errors().isEmpty());
        assertEquals("insert into mem_member_account (ID) values (?)",
                preview("H-databaseIdSelectKey.xml", "insertVariant").getCompactSql());
    }
}
