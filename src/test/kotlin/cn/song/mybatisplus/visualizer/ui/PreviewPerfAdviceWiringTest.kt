package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.sql.perf.PerfSeverity
import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-PreviewPerfAdviceWiring（UI-1202-01）：性能建议接线的端到端验收。
 *
 * ## 为什么要一个平台用例类（而不是纯 JVM）
 *
 * 三条链的入口形态各不相同，逐个说清：
 *  - **注解链**：唯一入口是 [AnnotationSqlPreviewService.preview] 的 `PsiAnnotation` 实参——没有 PSI
 *    就没有「一段注解 SQL」，纯 JVM 根本无法进入这条链；
 *  - **方言**：本缺陷的核心风险是「面板写 Oracle、分析按 MySQL」（D272），而方言事实来自
 *    [PluginSettings] 这个**应用级 service**（手动档 `dialectAuto=false` + `dialect=Oracle`）。
 *    纯 JUnit 里 `PluginSettings.getInstance()` 拿不到服务，只能走 `runCatching` 兜底成 MySQL，
 *    于是「Oracle 1001 项必报 ERROR」这条断言在纯 JVM 里根本无法成立（这正是缺陷的现场形态）。
 *
 * 选 [BasePlatformTestCase]（Light 夹具）而不是 `HeavyPlatformTestCase`：本类**不做任何跨文件
 * 索引检索**——注解与 SQL 都写在同一个 `Mapper.java` 文本里，XML/iBatis/pages 三条链是纯文本入口。
 * Heavy 只是为「短名 → 类」这类索引 resolve 才需要（见 `EntityClassFinderHeavyTest` 的说明）。
 *
 * ## 断言口径（真断言，不是凑数）
 *
 *  - 正例四条链（注解 / XML / iBatis / pages）：`perfWarnings` 必须含 `param_limit_exceeded`、
 *    severity=ERROR、`messageArgs` = [实际 1001 项, Oracle, 1000]；
 *  - 负例（方言同源）：同一 SQL 换 MySQL → **不得**出现 `param_limit_exceeded`（MySQL 无 IN 硬限）；
 *  - 负例（不误报）：MySQL 档的小规模 IN → `perfWarnings` 为 null（空建议不占位）；
 *  - 边界（不放宽）：UPDATE + Oracle + 1001 项 → `perfWarnings` 仍为 null。
 *
 * 反向验证（读数见开发计划 §五）：摘掉注解链 / XML 链的 `.withPerfAdvice(...)` 各恰红 1 例；
 * 摘掉扩展里的 SELECT 判定 → 本类 UPDATE 边界用例恰红。
 */
class PreviewPerfAdviceWiringTest : BasePlatformTestCase() {

    private lateinit var settingsSnapshot: PluginSettings.State

    override fun setUp() {
        super.setUp()
        val settings = PluginSettings.getInstance()
        settingsSnapshot = settings.state.copy()
        // D272 现场：项目级/全局方言手动指定 Oracle（auto=false 才不会被推断链改写）
        settings.state.dialectAuto = false
        settings.state.dialect = "Oracle"
    }

    override fun tearDown() {
        try {
            PluginSettings.getInstance().loadState(settingsSnapshot)
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 正例：三条文本框链 + 注解链
    // ------------------------------------------------------------------

    fun testAnnotationSelectOracleHugeInReportsParamLimit() {
        val result = previewAnnotation("Select", hugeInSelect(1001))
        assertEquals("注解链的渲染方言必须是面板那一档（同源）", "Oracle", result.effectiveDialect?.name)
        assertParamLimitExceeded("注解链", result)
    }

    fun testMapperXmlSelectOracleHugeInReportsParamLimit() {
        val result = XmlPreviewService.preview(
            mapperXml("select", hugeInSelect(1001)),
            "q1",
            project = project,
        )
        assertEquals("XML 链的渲染方言必须是面板那一档（同源）", "Oracle", result.effectiveDialect?.name)
        assertParamLimitExceeded("XML（MyBatis mapper）链", result)
    }

    fun testIbatisSelectOracleHugeInReportsParamLimit() {
        val xml = """<sqlMap namespace="Inv"><select id="q1">${hugeInSelect(1001)}</select></sqlMap>"""
        val result = IbatisXmlPreviewService.preview(xml, "q1", "select")
        assertParamLimitExceeded("iBatis 链", result)
    }

    fun testPagesSelectOracleHugeInReportsParamLimit() {
        val result = PagesXmlPreviewService.preview(pagesXml(hugeInSelect(1001)), "q1")
        assertParamLimitExceeded("pages 链", result)
    }

    // ------------------------------------------------------------------
    // 负例：方言同源（同一 SQL 换 MySQL 不得按 Oracle 硬限报）
    // ------------------------------------------------------------------

    fun testAnnotationSelectMySqlHugeInDoesNotReportParamLimit() {
        PluginSettings.getInstance().state.dialect = "MySQL"
        val result = previewAnnotation("Select", hugeInSelect(1001))
        val ruleIds = perfRuleIds(result)
        assertFalse(
            "MySQL 无 IN 列表硬限，不得报 param_limit_exceeded（实际：$ruleIds）",
            "param_limit_exceeded" in ruleIds,
        )
        // 同一份语料在 MySQL 档仍命中既有软规则（阈值 100，与方言无关）——证明「分析在跑」，
        // 只是方言判定真的换了档，而不是整块 perfWarnings 被关掉（那是另一种假绿）。
        assertTrue(
            "1001 项应仍命中既有 in_clause_overflow（分析在跑、只是不按 Oracle 硬限判），实际：$ruleIds",
            "in_clause_overflow" in ruleIds,
        )
    }

    fun testAnnotationSelectMySqlSmallInHasNoPerfAdvice() {
        PluginSettings.getInstance().state.dialect = "MySQL"
        val result = previewAnnotation("Select", "select id from t_user where id in (1, 2, 3)")
        assertNull(
            "无任何建议时必须为 null（空建议不占位，与既有 F-2 口径一致）：${perfRuleIds(result)}",
            result.perfWarnings,
        )
    }

    // ------------------------------------------------------------------
    // 边界：UPDATE 不跑性能分析（本轮不放宽语义）
    // ------------------------------------------------------------------

    fun testAnnotationUpdateOracleHugeInKeepsPerfAdviceEmpty() {
        val result = previewAnnotation(
            "Update",
            "update wms_inventory set id = 1 where id in (${(1..1001).joinToString(", ")})",
        )
        assertTrue("UPDATE 语句必须仍产出 UPDATE 形态（前置校验）", result.sql.lowercase().startsWith("update"))
        assertNull(
            "UPDATE 不跑性能建议（边界不放宽）：perfWarnings 必须为 null，实际：${perfRuleIds(result)}",
            result.perfWarnings,
        )
    }

    // ------------------------------------------------------------------
    // JPA 链（previewHql → buildJpaPreviewResult）：HQL IN 越 Oracle 硬限 → 与面板同源报 ERROR
    // ------------------------------------------------------------------

    /**
     * JPA 链专项断言（补 UI-1202-01 第五格）：`previewHql` → [buildJpaPreviewResult] 末尾的
     * `.withPerfAdvice(project, anchor = method, statement = statement, dialectOf = { _, _, _ -> dialect })`
     * 是否真把方言与 SQL 喂进分析器——不是「回归不红」冒充覆盖，而是直接钉住 `param_limit_exceeded` 三档读数。
     *
     * **方言读取层级（实证，不是猜）**：`previewHql` 走 `jpaSourceDecision(method)` →
     * `DialectRegistry.decision(project, …)`（`Dialect.kt:1460`）——先取**项目级**
     * [cn.song.mybatisplus.visualizer.config.ProjectPluginSettings] 的 `effectiveDialectAuto`/`effectiveDialect`，
     * 项目设置未启用时回落**全局** [PluginSettings.State.dialect]（`Dialect.kt:1466`
     * `manualName = projectManualDialectName(project) ?: settings?.dialect`）。本类 [setUp] 已在全局层置
     * `dialectAuto=false` + `dialect="Oracle"`，测试项目默认 `useProjectSettings=false` → 生效即 Oracle。
     * （注：`buildJpaPreviewResult` 自身 `dialectOverride ?: currentDialect()` 中 previewHql 已透传
     * `dialectOverride`，故不落到 `currentDialect()`；两者最终同源于 `DialectRegistry` 同一条决定链。）
     *
     * 反向对照（**同一方法内**，与另四条链同族）：同一 HQL 换 **MySQL** → 无 IN 列表硬限，**不得**报
     * `param_limit_exceeded`；但 1001 项仍应命中方言无关的 `in_clause_overflow`（阈值 100）——故意不断言
     * `perfWarnings == null`，以证明「分析在跑、只是方言换了档」，而非整块建议被关掉的另一种假绿。
     */
    fun testJpaHqlSelectOracleHugeInReportsParamLimit() {
        val service = project.getService(SqlPreviewService::class.java)
            ?: SqlPreviewService(project)

        // —— 主格：Oracle + 1001 项 IN → param_limit_exceeded（AST 路径 = ERROR，args=[1001, Oracle, 1000]）——
        val oracle = service.previewHql(jpaHugeInCall(1001))
        assertNotNull("JPA 链（previewHql）应识别 createQuery 并产出预览", oracle)
        assertEquals(
            "JPA 链的渲染方言必须与面板同源（全局手动 Oracle）",
            "Oracle",
            oracle!!.effectiveDialect?.name,
        )
        assertParamLimitExceeded("JPA 链", oracle)

        // —— 反向对照：同 HQL 换 MySQL → 不报硬限；仍命中方言无关的 in_clause_overflow ——
        PluginSettings.getInstance().state.dialect = "MySQL"
        val mysql = service.previewHql(jpaHugeInCall(1001))
        assertNotNull("MySQL 档 JPA 链仍应产出预览", mysql)
        val mysqlRuleIds = perfRuleIds(mysql!!)
        assertFalse(
            "MySQL 无 IN 列表硬限，不得报 param_limit_exceeded（实际：$mysqlRuleIds）",
            "param_limit_exceeded" in mysqlRuleIds,
        )
        assertTrue(
            "1001 项应仍命中方言无关的 in_clause_overflow（分析在跑、只是不按 Oracle 硬限判），实际：$mysqlRuleIds",
            "in_clause_overflow" in mysqlRuleIds,
        )
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    /** 断言 `param_limit_exceeded` 命中且三档读数齐（项数 / 方言 / 上限）。 */
    private fun assertParamLimitExceeded(chain: String, result: PreviewResult) {
        val warning = result.perfWarnings?.firstOrNull { it.ruleId == "param_limit_exceeded" }
        assertNotNull(
            "$chain 的 SELECT 必须带性能建议（perfWarnings=${perfRuleIds(result)}；null=接线没接上）",
            warning,
        )
        assertEquals("$chain 的严重度（AST 路径 + 已真机取证的方言 = ERROR）", PerfSeverity.ERROR, warning!!.severity)
        assertEquals("$chain 的文案键", "perf.param_limit_exceeded", warning.messageKey)
        assertEquals("$chain 的项数", "1001", warning.messageArgs[0])
        assertEquals("$chain 的方言名（未真机取证的方言会降档并换键）", "Oracle", warning.messageArgs[1])
        assertEquals("$chain 的方言上限", "1000", warning.messageArgs[2])
    }

    private fun perfRuleIds(result: PreviewResult): List<String> = result.perfWarnings?.map { it.ruleId }.orEmpty()

    /** `1000 + 1` 项 IN 列表（正好越过 Oracle 的 1000 硬限，D272 语料形态）。 */
    private fun hugeInSelect(count: Int): String =
        "select id from wms_inventory where id in (${(1..count).joinToString(", ")})"

    /**
     * JPA 链语料：内联 `@Entity class DemoEntity { @Id Long id; }` + `em.createQuery("from DemoEntity d
     * where d.id in (1, …, count)", DemoEntity.class)`，返回 `createQuery` 的 [PsiMethodCallExpression]，
     * 供 `service.previewHql(anchor)` 进入 `buildJpaPreviewResult`。
     *
     * 每次调用都会 `configureByText` **重写同一个虚拟文件**（反向对照要在 Oracle/MySQL 两档各取一次锚点），
     * 上一条调用返回的预览结果是纯数据对象、不持有 PSI，故重配不会污染前一次断言。
     * 1001 个整数字面量用代码拼串生成（不手敲），HQL 转换只替换 `:name`/`IN ?`，字面量列表原样保留。
     */
    private fun jpaHugeInCall(count: Int): PsiMethodCallExpression {
        val items = (1..count).joinToString(", ")
        myFixture.configureByText(
            "DemoDao.java",
            """
            public class DemoDao {
                public java.util.List<DemoEntity> load(EntityManager em) {
                    return em.createQuery(
                            "from DemoEntity d where d.id in ($items)", DemoEntity.class)
                        .getResultList();
                }
                interface EntityManager { Query createQuery(String ql, Class resultClass); }
                interface Query {
                    Query setParameter(String name, Object value);
                    java.util.List getResultList();
                }
                @Entity
                class DemoEntity {
                    @Id Long id;
                }
            }
            """.trimIndent(),
        )
        val calls = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
        return calls.firstOrNull { it.methodExpression.referenceName == "createQuery" }
            ?: error("测试文件缺少 createQuery 调用")
    }

    private fun mapperXml(tag: String, sql: String): String =
        "<mapper namespace=\"n\"><$tag id=\"q1\" resultType=\"map\">$sql</$tag></mapper>"

    private fun pagesXml(sql: String): String =
        "<pages><maintainPage id=\"q1\" title=\"q1\"><datasource><![CDATA[$sql]]></datasource></maintainPage></pages>"

    /**
     * 注解链端到端：`@Select/@Update(...)` 字面量 → [AnnotationSqlPreviewService.preview]。
     *
     * 注解类型在同一个 Java 文本里声明（`@interface`），走的是与生产完全相同的常量求值路径
     * （`constantEvaluationHelper`），不是测试专用旁路。
     */
    private fun previewAnnotation(shortName: String, sql: String): PreviewResult {
        myFixture.configureByText(
            "Mapper.java",
            """
            @interface Select { String value(); }
            @interface Update { String value(); }
            @interface Insert { String value(); }
            @interface Delete { String value(); }
            interface Mapper {
                @$shortName("$sql")
                Object run(Object p);
            }
            """.trimIndent(),
        )
        val annotation = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiAnnotation::class.java)
            .first { it.qualifiedName?.substringAfterLast('.') == shortName }
        return AnnotationSqlPreviewService.preview(annotation, project)
    }
}