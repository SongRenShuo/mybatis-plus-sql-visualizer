package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.config.ProjectPluginSettings
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.openapi.components.service
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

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
 * 故本类从调用表达式一路走到 [SqlPreviewService.previewCustomDaoHql]，反向验证「摘掉分页接线」
 * 时才会真红（计划册 §五-2）。
 *
 * ## 结构约束
 *
 * [BasePlatformTestCase]（Light 桶）+ 同文件 `interface CommonDao` 声明：
 *  - Light 桶：工作树冷沙箱跑 Heavy 会在 `waitUntilIndexesAreReady` 卡死（实测 10 分钟无进展）；
 *  - 同文件接口：`PsiMethodCallExpression.resolveMethod()` 是本功能的唯一入口条件（解析不到即
 *    fail-open 维持现状），夹具必须让被调方法真的能解析。
 */
class CustomDaoPageArgsTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        // O-97 / T-TestPerf15：进态恢复出厂默认，截断跨类全局设置态泄漏
        PluginSettingsTestSupport.resetToFactoryDefaults()
        project.service<ProjectPluginSettings>().loadState(ProjectPluginSettings.State())
    }

    override fun tearDown() {
        PluginSettingsTestSupport.resetToFactoryDefaults()
        super.tearDown()
    }

    // ------------------------------------------------------------------
    // §五-1：字面量 (0, 10) 三方言
    // ------------------------------------------------------------------

    fun test字面量首行0_MySQL与H2出LIMIT10() {
        configureNoOrderByFixture("0, 10")
        for (dialectName in listOf("MySQL", "H2")) {
            withDialect(dialectName) {
                val sql = preview().sql
                assertTrue("$dialectName 首行 0 应只出行数限制，实际：$sql", sql.contains("LIMIT 10"))
                assertFalse("$dialectName 首行 0 不应出 offset 形态，实际：$sql", sql.contains("LIMIT 0,"))
            }
        }
    }

    fun test字面量首行0_SqlServer出OFFSETFETCH并补ORDER_BY() {
        configureNoOrderByFixture("0, 10")
        withDialect("SQL Server") {
            val sql = preview().sql
            assertTrue("SQL Server 应出 OFFSET…FETCH 分页行，实际：$sql", sql.contains("OFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY"))
            assertTrue(
                "SQL Server 的 OFFSET…FETCH 必须跟 ORDER BY（T-SqlServerLimitOrder）——夹具无排序时应补中性排序，实际：$sql",
                sql.contains("ORDER BY (SELECT NULL)"),
            )
        }
    }

    fun test字面量首行0_Oracle出FETCH_FIRST() {
        configureNoOrderByFixture("0, 10")
        withDialect("Oracle") {
            val sql = preview().sql
            assertTrue("Oracle 无 offset 时应出 FETCH FIRST，实际：$sql", sql.contains("FETCH FIRST 10 ROWS ONLY"))
        }
    }

    // ------------------------------------------------------------------
    // §五-2：字面量 (10, 10) → offset 形态
    // ------------------------------------------------------------------

    fun test字面量首行10_MySQL出offset形态() {
        configureOrderedFixture("10, 10")
        withDialect("MySQL") {
            val sql = preview().sql
            assertTrue("MySQL offset 形态应为 LIMIT 10, 10，实际：$sql", sql.contains("LIMIT 10, 10"))
        }
    }

    fun test字面量首行10_Oracle与SqlServer出OFFSET_ROWS() {
        configureOrderedFixture("10, 10")
        for (dialectName in listOf("Oracle", "SQL Server")) {
            withDialect(dialectName) {
                val sql = preview().sql
                assertTrue(
                    "$dialectName offset 形态应为 OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY，实际：$sql",
                    sql.contains("OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY"),
                )
                assertFalse(
                    "$dialectName 查询内已有 ORDER BY 时不得再补中性排序，实际：$sql",
                    sql.contains("ORDER BY (SELECT NULL)"),
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // §五-3：变量实参 → 两个 `?` + 参数行（D-3）
    // ------------------------------------------------------------------

    fun test变量实参_两个占位符加参数行() {
        configureFixture(
            """
            public java.util.List listPage(CommonDao commonDao, int start, int max) {
                return commonDao.findByQueryMaxNum(
                    "select i from WmsInventory i where i.status = :status",
                    new String[]{"status"}, new Object[]{"A"}, start, max);
            }
            """,
        )
        withDialect("MySQL") {
            val result = preview()
            val sql = result.sql
            assertTrue("非字面量分页实参应渲成两个 ? 的分页行，实际：$sql", sql.contains("LIMIT ?, ?"))
            assertEquals(
                "参数行应按 SQL 中 ? 顺序给出 HQL 参数名 + 分页占位名（offset 在前），实际：${result.unresolvedParams}",
                listOf("status", "start", "max"),
                result.unresolvedParams,
            )
            assertEquals(
                "`?` 个数必须等于参数行条目数（L9：每个 ? 都有来源槽），实际：$sql",
                result.unresolvedParams.size,
                sql.count { it == '?' },
            )
            assertTrue(
                "分页 `?` 混入后不再是「全部来自命名参数替换」→ 按名回填应置空回退按序，实际：${result.placeholderParamNames}",
                result.placeholderParamNames.isEmpty(),
            )
        }
    }

    // ------------------------------------------------------------------
    // §五-4：max <= 0 → 不出分页段
    // ------------------------------------------------------------------

    fun test_max非正_不出分页段() {
        configureNoOrderByFixture("0, 0")
        withDialect("MySQL") {
            val result = preview()
            val sql = result.sql
            assertFalse("max<=0 按「不设」处理，不得出现分页行，实际：$sql", sql.contains("LIMIT"))
            assertFalse("max<=0 不得出现 OFFSET，实际：$sql", sql.contains("OFFSET"))
            assertEquals(
                "max<=0 时参数行不应混入分页占位名，实际：${result.unresolvedParams}",
                listOf("status"),
                result.unresolvedParams,
            )
        }
    }

    // ------------------------------------------------------------------
    // §五-5：findByQuery（无分页形参）产物逐字不变
    // ------------------------------------------------------------------

    fun test_findByQuery逐字不回归() {
        configureFixture(
            """
            public java.util.List listAll(CommonDao commonDao) {
                return commonDao.findByQuery(
                    "select i from WmsInventory i where i.status = :status order by i.id desc",
                    new String[]{"status"}, new Object[]{"A"});
            }
            """,
        )
        withDialect("MySQL") {
            val result = preview("findByQuery")
            assertEquals(
                "无分页形参的 findByQuery 产物必须逐字不变（本任务零改动面）：夹具无实体类，" +
                    "故转换器按「实体不可解析」降级 —— 这一串含降级注释的形态就是基线",
                "select i.* /* 实体不可解析，降级为 i.* */ from unknown_table i " +
                    "where i.status = ? order by i.id desc",
                result.sql,
            )
            assertEquals(listOf("status"), result.unresolvedParams)
        }
    }

    // ------------------------------------------------------------------
    // 查询内已含分页子句 → 以查询内为准，不重复追加
    // ------------------------------------------------------------------

    fun test_查询内已含limit_不重复追加() {
        configureFixture(
            """
            public java.util.List listAll(CommonDao commonDao) {
                return commonDao.findByQueryMaxNum(
                    "select i from WmsInventory i where i.status = :status limit 5",
                    new String[]{"status"}, new Object[]{"A"}, 0, 10);
            }
            """,
        )
        withDialect("MySQL") {
            val result = preview()
            val sql = result.sql
            assertFalse("查询内已有 limit，不得再追加分页行，实际：$sql", sql.contains("LIMIT 10"))
            assertEquals("查询内已有 limit 时不得把分页实参混进参数行", 1, sql.count { it == '?' })
            assertEquals(listOf("status"), result.unresolvedParams)
        }
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 无 ORDER BY 的调用（钉 SQL Server 的 `ORDER BY (SELECT NULL)` 补位）。 */
    private fun configureNoOrderByFixture(pagingArgs: String) {
        configureFixture(
            """
            public java.util.List listAll(CommonDao commonDao) {
                return commonDao.findByQueryMaxNum(
                    "select i from WmsInventory i where i.status = :status",
                    new String[]{"status"}, new Object[]{"A"}, $pagingArgs);
            }
            """,
        )
    }

    /** 已带 ORDER BY 的调用（钉「已有排序不补中性排序」）。 */
    private fun configureOrderedFixture(pagingArgs: String) {
        configureFixture(
            """
            public java.util.List listAll(CommonDao commonDao) {
                return commonDao.findByQueryMaxNum(
                    "select i from WmsInventory i where i.status = :status order by i.id desc",
                    new String[]{"status"}, new Object[]{"A"}, $pagingArgs);
            }
            """,
        )
    }

    /**
     * 装载测试片段：`CommonDao` 与被调方法**同文件声明**（否则 `resolveMethod` 解析不到，
     * 功能按 fail-open 静默不生效——那会让本类全绿而毫无信息量）。
     */
    private fun configureFixture(serviceMethod: String) {
        myFixture.configureByText(
            "WmsQueryService.java",
            """
            public class WmsQueryService {
            $serviceMethod
            }

            interface CommonDao {
                java.util.List findByQueryMaxNum(
                    String hql, String[] names, Object[] values, int start, int max);
                java.util.List findByQuery(
                    String hql, String[] names, Object[] values);
            }
            """.trimIndent(),
        )
    }

    /** 夹具里的 DAO 调用 → 走真实预览链。 */
    private fun preview(callName: String = "findByQueryMaxNum"): PreviewResult {
        val call = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == callName }
        val result = SqlPreviewService(project).previewCustomDaoHql(call)
        assertNotNull("$callName 调用应被认领并产出预览", result)
        return result!!
    }

    /** 以指定方言执行断言块（全局设置快照/回放，避免跨类泄漏——T-TestPerf15 / O-97 惯例）。 */
    private fun withDialect(dialectName: String, block: () -> Unit) {
        val settings = PluginSettings.getInstance()
        val snapshot = settings.state.copy()
        try {
            settings.state.dialectAuto = false
            settings.state.dialect = dialectName
            block()
        } finally {
            settings.loadState(snapshot)
        }
    }
}
