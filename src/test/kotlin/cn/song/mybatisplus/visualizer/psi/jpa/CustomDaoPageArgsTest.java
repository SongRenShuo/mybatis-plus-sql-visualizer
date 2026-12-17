// T-SyncK2JMaster182 自 master src/test/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/CustomDaoPageArgsTest.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.config.ProjectPluginSettings;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.PreviewResult;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.sql.Dialect;
import cn.song.mybatisplus.visualizer.sql.H2Dialect;
import cn.song.mybatisplus.visualizer.sql.MySqlDialect;
import cn.song.mybatisplus.visualizer.sql.OracleDialect;
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewServiceEnhancementsKt;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 自定义 DAO 分页实参 → 预览分页行（T-CustomDaoPageArgs）。
 *
 * ## 覆盖（计划册 §五 五条）
 *
 *  1. 字面量 `(0, 10)` 三方言：MySQL / H2 → `LIMIT 10`；SQL Server → `OFFSET … FETCH`（此处夹具无
 *     ORDER BY，顺带钉住 `ORDER BY (SELECT NULL)` 补位）；Oracle → `FETCH FIRST 10 ROWS ONLY`；
 *  2. 字面量 `(10, 10)` → offset 形态（MySQL `LIMIT 10, 10` / Oracle·SQL Server `OFFSET 10 ROWS …`），
 *     且查询内已有 ORDER BY 时 SQL Server 不补 `ORDER BY (SELECT NULL)`；
 *  3. 变量实参 `(start, max)` → 两个 `?` + 参数行含两个占位名（D-3）；
 *  4. `max <= 0` → 不出分页段（计划册 §三 已登记语义边界）；
 *  5. `findByQuery`（无分页形参）→ 产物逐字不变（不回归）；
 *  6. 查询内自己已带 `limit` 时以查询内为准、不重复追加（与 `applyJpaMethodEnhancements` 同口径）。
 *
 * ## 为什么走 `previewCustomDaoHql` 而不是只看 Locator 模型
 *
 * 判据是**用户看到的 SQL**：模型层带上 `LimitClause` 而预览链没接线，用户侧与修复前毫无差别。
 * 故本类从调用表达式一路走到 {@link SqlPreviewService#previewCustomDaoHql}，反向验证「摘掉分页接线」
 * 时才会真红（计划册 §五-2）。
 *
 * ## 结构约束
 *
 * {@link BasePlatformTestCase}（Light 桶）+ 同文件 `interface CommonDao` 声明：
 *  - Light 桶：工作树冷沙箱跑 Heavy 会在 `waitUntilIndexesAreReady` 卡死（实测 10 分钟无进展）；
 *  - 同文件接口：`PsiMethodCallExpression.resolveMethod()` 是本功能的唯一入口条件（解析不到即
 *    fail-open 维持现状），夹具必须让被调方法真的能解析。
 */
public class CustomDaoPageArgsTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        // O-97 / T-TestPerf15：进态恢复出厂默认，截断跨类全局设置态泄漏
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
        // project-state: 对齐 master 的 project.service<ProjectPluginSettings>().loadState(State())；
        // 写入的是全新出厂默认 State（幂等），tearDown 同样走 resetToFactoryDefaults。
        // k2j 的 getService(Class) 形态被 T-ST-02d 绑定面识别，故显式标注非泄漏写。
        getProject().getService(ProjectPluginSettings.class)
                .loadState(new ProjectPluginSettings.State());
    }

    @Override
    protected void tearDown() throws Exception {
        PluginSettingsTestSupport.INSTANCE.resetToFactoryDefaults();
        super.tearDown();
    }

    // ------------------------------------------------------------------
    // §五-1：字面量 (0, 10) 三方言
    // ------------------------------------------------------------------

    public void test字面量首行0_MySQL与H2出LIMIT10() {
        configureNoOrderByFixture("0, 10");
        for (String dialectName : List.of("MySQL", "H2")) {
            withDialect(dialectName, () -> {
                String sql = preview(null).getSql();
                assertTrue(dialectName + " 首行 0 应只出行数限制，实际：" + sql, sql.contains("LIMIT 10"));
                assertFalse(dialectName + " 首行 0 不应出 offset 形态，实际：" + sql, sql.contains("LIMIT 0,"));
            });
        }
    }

    public void test字面量首行0_SqlServer出OFFSETFETCH并补ORDER_BY() {
        configureNoOrderByFixture("0, 10");
        withDialect("SQL Server", () -> {
            String sql = preview(null).getSql();
            assertTrue("SQL Server 应出 OFFSET…FETCH 分页行，实际：" + sql,
                    sql.contains("OFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY"));
            assertTrue(
                    "SQL Server 的 OFFSET…FETCH 必须跟 ORDER BY（T-SqlServerLimitOrder）——夹具无排序时应补中性排序，实际："
                            + sql,
                    sql.contains("ORDER BY (SELECT NULL)"));
        });
    }

    public void test字面量首行0_Oracle出FETCH_FIRST() {
        configureNoOrderByFixture("0, 10");
        withDialect("Oracle", () -> {
            String sql = preview(null).getSql();
            assertTrue("Oracle 无 offset 时应出 FETCH FIRST，实际：" + sql,
                    sql.contains("FETCH FIRST 10 ROWS ONLY"));
        });
    }

    // ------------------------------------------------------------------
    // §五-2：字面量 (10, 10) → offset 形态
    // ------------------------------------------------------------------

    public void test字面量首行10_MySQL出offset形态() {
        configureOrderedFixture("10, 10");
        withDialect("MySQL", () -> {
            String sql = preview(null).getSql();
            assertTrue("MySQL offset 形态应为 LIMIT 10, 10，实际：" + sql, sql.contains("LIMIT 10, 10"));
        });
    }

    public void test字面量首行10_Oracle与SqlServer出OFFSET_ROWS() {
        configureOrderedFixture("10, 10");
        for (String dialectName : List.of("Oracle", "SQL Server")) {
            withDialect(dialectName, () -> {
                String sql = preview(null).getSql();
                assertTrue(
                        dialectName + " offset 形态应为 OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY，实际：" + sql,
                        sql.contains("OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY"));
                assertFalse(
                        dialectName + " 查询内已有 ORDER BY 时不得再补中性排序，实际：" + sql,
                        sql.contains("ORDER BY (SELECT NULL)"));
            });
        }
    }

    // ------------------------------------------------------------------
    // §五-3：变量实参 → 两个 `?` + 参数行（D-3）
    // ------------------------------------------------------------------

    public void test变量实参_两个占位符加参数行() {
        configureFixture("""
                public java.util.List listPage(CommonDao commonDao, int start, int max) {
                    return commonDao.findByQueryMaxNum(
                        "select i from WmsInventory i where i.status = :status",
                        new String[]{"status"}, new Object[]{"A"}, start, max);
                }
                """);
        withDialect("MySQL", () -> {
            PreviewResult result = preview(null);
            String sql = result.getSql();
            assertTrue("非字面量分页实参应渲成两个 ? 的分页行，实际：" + sql, sql.contains("LIMIT ?, ?"));
            assertEquals(
                    "参数行应按 SQL 中 ? 顺序给出 HQL 参数名 + 分页占位名（offset 在前），实际："
                            + result.getUnresolvedParams(),
                    List.of("status", "start", "max"),
                    result.getUnresolvedParams());
            assertEquals(
                    "`?` 个数必须等于参数行条目数（L9：每个 ? 都有来源槽），实际：" + sql,
                    result.getUnresolvedParams().size(),
                    sql.chars().filter(c -> c == '?').count());
            assertTrue(
                    "分页 `?` 混入后不再是「全部来自命名参数替换」→ 按名回填应置空回退按序，实际："
                            + result.getPlaceholderParamNames(),
                    result.getPlaceholderParamNames().isEmpty());
        });
    }

    // ------------------------------------------------------------------
    // §五-4：max <= 0 → 不出分页段
    // ------------------------------------------------------------------

    public void test_max非正_不出分页段() {
        configureNoOrderByFixture("0, 0");
        withDialect("MySQL", () -> {
            PreviewResult result = preview(null);
            String sql = result.getSql();
            assertFalse("max<=0 按「不设」处理，不得出现分页行，实际：" + sql, sql.contains("LIMIT"));
            assertFalse("max<=0 不得出现 OFFSET，实际：" + sql, sql.contains("OFFSET"));
            assertEquals(
                    "max<=0 时参数行不应混入分页占位名，实际：" + result.getUnresolvedParams(),
                    List.of("status"),
                    result.getUnresolvedParams());
        });
    }

    // ------------------------------------------------------------------
    // §五-5：findByQuery（无分页形参）产物逐字不变
    // ------------------------------------------------------------------

    public void test_findByQuery逐字不回归() {
        configureFixture("""
                public java.util.List listAll(CommonDao commonDao) {
                    return commonDao.findByQuery(
                        "select i from WmsInventory i where i.status = :status order by i.id desc",
                        new String[]{"status"}, new Object[]{"A"});
                }
                """);
        withDialect("MySQL", () -> {
            PreviewResult result = preview("findByQuery");
            assertEquals(
                    "无分页形参的 findByQuery 产物必须逐字不变（本任务零改动面）：夹具无实体类，"
                            + "故转换器按「实体不可解析」降级 —— 这一串含降级注释的形态就是基线",
                    "select i.* /* 实体不可解析，降级为 i.* */ from unknown_table i "
                            + "where i.status = ? order by i.id desc",
                    result.getSql());
            assertEquals(List.of("status"), result.getUnresolvedParams());
        });
    }

    // ------------------------------------------------------------------
    // 查询内已含分页子句 → 以查询内为准，不重复追加
    // ------------------------------------------------------------------

    public void test_查询内已含limit_不重复追加() {
        configureFixture("""
                public java.util.List listAll(CommonDao commonDao) {
                    return commonDao.findByQueryMaxNum(
                        "select i from WmsInventory i where i.status = :status limit 5",
                        new String[]{"status"}, new Object[]{"A"}, 0, 10);
                }
                """);
        withDialect("MySQL", () -> {
            PreviewResult result = preview(null);
            String sql = result.getSql();
            assertFalse("查询内已有 limit，不得再追加分页行，实际：" + sql, sql.contains("LIMIT 10"));
            assertEquals("查询内已有 limit 时不得把分页实参混进参数行", 1,
                    sql.chars().filter(c -> c == '?').count());
            assertEquals(List.of("status"), result.getUnresolvedParams());
        });
    }

    // ------------------------------------------------------------------
    // T-OracleLimitShape：Oracle 分页形态的 Hibernate 版本边界提示
    //
    // 真机读数（hibernate-core 5.6.4 的 LimitHandler 实跑）：Oracle 8i/9i/10g/12c 方言一律把分页包成
    // ROWNUM 子查询（max only → `select * from ( <sql> ) where rownum <= ?`），**5.x 对 Oracle 从不输出
    // FETCH FIRST**；只有 6.x 的 OracleDialect（12c+）才用 OFFSET…FETCH。故本仓 `FETCH FIRST` /
    // `OFFSET … FETCH NEXT` 渲染是 12c+ 合法形态，11g 及以前语法非法——预览必须说出来。
    //
    // 断言口径：只断关键短语（`ROWNUM` / `11g`），不断整句——文案微调不应把用例打红。
    // ------------------------------------------------------------------

    public void test_Oracle分页_警示含ROWNUM与11g() {
        configureNoOrderByFixture("0, 10");
        withDialect("Oracle", () -> {
            PreviewResult result = preview(null);
            String warning = result.getWarning();
            assertNotNull(
                    "Oracle + 分页应追加 Hibernate 版本边界提示，实际 warning=null；SQL=" + result.getSql(),
                    warning);
            assertTrue("提示应点明 5.x 的 ROWNUM 包装形态，实际：" + warning, warning.contains("ROWNUM"));
            assertTrue("提示应点明 11g 及以前不支持 FETCH 语法，实际：" + warning, warning.contains("11g"));
            assertTrue(
                    "该提示是信息级说明（渲染完整、SQL 可执行），不应冒充「预览未完整还原」，实际："
                            + result.isInformationalWarning(),
                    result.isInformationalWarning());
        });
    }

    public void test_MySQL与H2分页_无Oracle分页形态警示() {
        configureNoOrderByFixture("0, 10");
        for (String dialectName : List.of("MySQL", "H2")) {
            withDialect(dialectName, () -> {
                PreviewResult result = preview(null);
                assertEquals(
                        dialectName + " 分页与 Hibernate 版本边界无关，不得出该提示，实际：" + result.getWarning(),
                        null,
                        result.getWarning());
                assertFalse(dialectName + " 不应标信息级警示", result.isInformationalWarning());
            });
        }
    }

    public void test_Oracle无分页_无该警示() {
        // findByQuery：无分页形参 → 产物无分页子句 → 不出提示（判据是「顶层分页子句」而非方言本身）
        configureFixture("""
                public java.util.List listAll(CommonDao commonDao) {
                    return commonDao.findByQuery(
                        "select i from WmsInventory i where i.status = :status",
                        new String[]{"status"}, new Object[]{"A"});
                }
                """);
        withDialect("Oracle", () -> {
            PreviewResult result = preview("findByQuery");
            assertFalse("产物无分页子句，实际：" + result.getSql(), result.getSql().contains("FETCH"));
            assertEquals("Oracle 但无分页 → 不得出该提示，实际：" + result.getWarning(), null, result.getWarning());
        });
    }

    /**
     * 「追加」不是「覆盖」：既有 BlockAttack 警示（DELETE 无 WHERE）必须原样保留。
     *
     * 走 `buildJpaPreviewResult` 直调而不是 PSI 夹具——自定义 DAO 链只解析 SELECT 形态的 HQL，
     * 造不出「无 WHERE 的 bulk DELETE」；本用例的判据是构建器对两条 warning 的拼接口径。
     * 反向验证口径：整段 Oracle 提示逻辑摘掉后本用例仍绿（原警示本就还在），变红只可能是
     * 有人把 `warning = baseWarning` 改成了覆盖式赋值。
     */
    public void test_既有警示不被Oracle分页提示覆盖() {
        TableInfo table = new TableInfo("WmsInventory", "wms_inventory", List.of());
        PreviewResult result = SqlPreviewServiceEnhancementsKt.buildJpaPreviewResult(
                new SqlPreviewService(getProject()),
                new DeleteStatement(table, List.of()),
                "delete from wms_inventory\nOFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY",
                table.getTableName(),
                List.of(),
                null,
                java.util.Set.of(),
                OracleDialect.INSTANCE);
        String warning = result.getWarning();
        assertNotNull("无 WHERE 的 DELETE 应有 BlockAttack 警示", warning);
        assertTrue("既有 BlockAttack 警示不得被 Oracle 提示覆盖，实际：" + warning,
                warning.contains("BlockAttack"));
        assertTrue("BlockAttack 警示正文不得被截断，实际：" + warning, warning.contains("将删除全表数据"));
    }

    // ------------------------------------------------------------------
    // T-RownumWarn：Hibernate 5.x 的 ROWNUM 包装形态也必须触发同一条横幅
    //
    // 缺陷（真机验收 #17 判据③）：横幅前置只认 `LIMIT|OFFSET|FETCH`，而 5.x 对 Oracle 一律包成
    // `SELECT * FROM ( … ) WHERE ROWNUM <= ?`——**文案描述的形态反而不触发**。拍板：纳入 ROWNUM，
    // 文案不改。故本组用例正面钉 5.x 触发、背面钉 6.x 不回退 / 非 Oracle 不误报 / 列名干扰串不误报。
    // ------------------------------------------------------------------

    /** 横幅判据直调：{@link #bannerFor} 只吃方言 + SQL 文本，无需 PSI 夹具（同上方用例口径）。 */
    private PreviewResult bannerFor(Dialect dialect, String sql) {
        TableInfo table = new TableInfo("WmsInventory", "wms_inventory", List.of());
        return SqlPreviewServiceEnhancementsKt.buildJpaPreviewResult(
                new SqlPreviewService(getProject()),
                new SelectStatement(table),
                sql,
                table.getTableName(),
                List.of(),
                null,
                java.util.Set.of(),
                dialect);
    }

    public void test_Oracle5x的ROWNUM包装形态_出该警示() {
        // Hibernate 5.x max only 的真机同形（hibernate-core 5.6.4 探针）：`select * from ( <sql> ) where rownum <= ?`
        PreviewResult result = bannerFor(
                OracleDialect.INSTANCE,
                "SELECT * FROM (SELECT id FROM user ORDER BY id) WHERE ROWNUM <= 10");
        String warning = result.getWarning();
        assertNotNull(
                "5.x 的 ROWNUM 包装形态必须触发 Hibernate 版本边界提示（文案本身就解释 5.x），"
                        + "实际 warning=null；SQL=" + result.getSql(),
                warning);
        assertTrue("提示应点明 5.x 的 ROWNUM 包装形态，实际：" + warning, warning.contains("ROWNUM"));
        assertTrue("提示应点明 11g 及以前不支持 FETCH 语法，实际：" + warning, warning.contains("11g"));
        assertTrue(
                "该提示仍是信息级说明（渲染完整、SQL 可执行），实际：" + result.isInformationalWarning(),
                result.isInformationalWarning());
    }

    public void test_Oracle6x的FETCH形态_仍出该警示() {
        // 纳入 ROWNUM 不得挤掉既有 6.x 判据（FETCH / OFFSET 族逐形都还在）
        List<String> sixXShapes = List.of(
                "select i.* from wms_inventory i order by i.id desc FETCH FIRST 10 ROWS ONLY",
                "select i.* from wms_inventory i order by i.id desc OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY",
                "select i.* from wms_inventory i order by i.id desc OFFSET 1 ROWS");
        for (String sql : sixXShapes) {
            String warning = bannerFor(OracleDialect.INSTANCE, sql).getWarning();
            assertNotNull("6.x 的 FETCH/OFFSET 形态不得因本次改动丢失提示，实际 warning=null；SQL=" + sql,
                    warning);
            assertTrue("提示文案不改（仍点明 ROWNUM 与 11g），实际：" + warning, warning.contains("ROWNUM"));
        }
    }

    public void test_非Oracle方言的ROWNUM形态_无该警示() {
        String rownumShape = "SELECT * FROM (SELECT id FROM user ORDER BY id) WHERE ROWNUM <= 10";
        for (Dialect dialect : List.of(MySqlDialect.INSTANCE, H2Dialect.INSTANCE)) {
            PreviewResult result = bannerFor(dialect, rownumShape);
            assertEquals(
                    dialect.getName() + " 与 Hibernate 版本边界无关，不得出该提示，实际：" + result.getWarning(),
                    null,
                    result.getWarning());
            assertFalse(dialect.getName() + " 不应标信息级警示", result.isInformationalWarning());
        }
    }

    public void test_列名含ROWNUM字样_不出该警示() {
        // 干扰串：列名里出现 ROWNUM 字样（`rownum_flag` / `is_rownum`）——词边界 `\bROWNUM\b` 必须挡住
        PreviewResult result = bannerFor(
                OracleDialect.INSTANCE,
                "select i.rownum_flag, i.is_rownum from wms_inventory i where i.id = ?");
        assertEquals("列名里的 ROWNUM 字样不是分页形态，不得出该提示，实际：" + result.getWarning(),
                null, result.getWarning());
        assertFalse("列名干扰串不应标信息级警示", result.isInformationalWarning());
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 无 ORDER BY 的调用（钉 SQL Server 的 `ORDER BY (SELECT NULL)` 补位）。 */
    private void configureNoOrderByFixture(String pagingArgs) {
        configureFixture("""
                public java.util.List listAll(CommonDao commonDao) {
                    return commonDao.findByQueryMaxNum(
                        "select i from WmsInventory i where i.status = :status",
                        new String[]{"status"}, new Object[]{"A"}, %s);
                }
                """.formatted(pagingArgs));
    }

    /** 已带 ORDER BY 的调用（钉「已有排序不补中性排序」）。 */
    private void configureOrderedFixture(String pagingArgs) {
        configureFixture("""
                public java.util.List listAll(CommonDao commonDao) {
                    return commonDao.findByQueryMaxNum(
                        "select i from WmsInventory i where i.status = :status order by i.id desc",
                        new String[]{"status"}, new Object[]{"A"}, %s);
                }
                """.formatted(pagingArgs));
    }

    /**
     * 装载测试片段：`CommonDao` 与被调方法**同文件声明**（否则 `resolveMethod` 解析不到，
     * 功能按 fail-open 静默不生效——那会让本类全绿而毫无信息量）。
     */
    private void configureFixture(String serviceMethod) {
        myFixture.configureByText("WmsQueryService.java", """
                public class WmsQueryService {
                %s
                }

                interface CommonDao {
                    java.util.List findByQueryMaxNum(
                        String hql, String[] names, Object[] values, int start, int max);
                    java.util.List findByQuery(
                        String hql, String[] names, Object[] values);
                }
                """.formatted(serviceMethod.stripIndent()));
    }

    /** 夹具里的 DAO 调用 → 走真实预览链。 */
    private PreviewResult preview(String callName) {
        String name = callName == null ? "findByQueryMaxNum" : callName;
        PsiMethodCallExpression call =
                PsiTreeUtil.collectElementsOfType(myFixture.getFile(), PsiMethodCallExpression.class)
                        .stream()
                        .filter(c -> name.equals(c.getMethodExpression().getReferenceName()))
                        .findFirst()
                        .orElseThrow();
        PreviewResult result = new SqlPreviewService(getProject()).previewCustomDaoHql(call);
        assertNotNull(name + " 调用应被认领并产出预览", result);
        return result;
    }

    /** 以指定方言执行断言块（全局设置快照/回放，避免跨类泄漏——T-TestPerf15 / O-97 惯例）。 */
    private void withDialect(String dialectName, Runnable block) {
        PluginSettings settings = PluginSettings.getInstance();
        PluginSettings.State snapshot = settings.getState().copy();
        try {
            settings.getState().setDialectAuto(false);
            settings.getState().setDialect(dialectName);
            block.run();
        } finally {
            settings.loadState(snapshot);
        }
    }
}
