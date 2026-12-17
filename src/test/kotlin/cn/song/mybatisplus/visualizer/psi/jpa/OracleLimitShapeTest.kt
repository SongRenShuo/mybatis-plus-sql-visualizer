package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.config.ProjectPluginSettings
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.sql.DialectRegistry
import cn.song.mybatisplus.visualizer.sql.HibernateMajor
import cn.song.mybatisplus.visualizer.sql.LimitShapeSource
import cn.song.mybatisplus.visualizer.sql.OracleDialect
import cn.song.mybatisplus.visualizer.sql.OracleLimitShape
import cn.song.mybatisplus.visualizer.sql.OracleLimitShapeProbe
import cn.song.mybatisplus.visualizer.sql.OracleServerVersion
import cn.song.mybatisplus.visualizer.sql.ProjectDialectEvidence
import cn.song.mybatisplus.visualizer.testutil.PluginSettingsTestSupport
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService
import com.intellij.openapi.components.service
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File

/**
 * Oracle 分页形态按 Hibernate 大版本决策（T-OracleLimitShape **第二步**：契约扩展 + 形态决策）。
 *
 * ## 覆盖
 *
 *  - **矩阵逐格**（计划册 §三-3）：5.x × 任意 → ROWNUM 包装（单层 `ROWNUM <= n` / 双层 `row_`+`rownum_`）；
 *    6.x+ × 12c → `FETCH`；6.x+ × ≤11g → ROWNUM（`FETCH` 语法不存在）；全未知 → `FETCH`（D-3）。
 *  - **字面量内联 / 非字面量 `?`**（与 `Pageable` 占位口径一致）：`(0,10)` `(10,10)` `(start,max)` 三档。
 *  - **其余 14 方言逐字不变**（红线）：`appendOrWrapLimit` 的尾段产物与旧写法
 *    `sql + sep + renderLimit(limit)` **逐字节相等**，14 个方言全覆盖。
 *  - **探测档位实况**：① `hibernate-core` 库条目版本（真实挂库验证）/ ③ `hibernate.dialect` 配置
 *    （点分键、XML 属性、YAML 嵌套三种写法 + 纯函数单测）；单测模式下真实探测闸关闭 → 未知。
 *  - **预览链路**：从 DAO 调用表达式一路走到 [SqlPreviewService.previewCustomDaoHql]（只断 Dialect 层
 *    会漏掉「接线没落」的形态，与 `CustomDaoPageArgsTest` 同理由）。
 *
 * ## 结构约束
 *
 * [BasePlatformTestCase] + 同文件 `interface CommonDao`（`resolveMethod()` 是分页识别唯一入口，
 * 解析不到即 fail-open；夹具必须让被调方法真的能解析）。
 */
class OracleLimitShapeTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        PluginSettingsTestSupport.resetToFactoryDefaults()
        project.service<ProjectPluginSettings>().loadState(ProjectPluginSettings.State())
        OracleLimitShapeProbe.resetForTest()
        // Light 桶的 module 在同一个测试类内**跨用例复用**：上一个用例挂的 hibernate-core 库会留到
        // 下一个用例（实测「5.x 用例先跑 → 6.x 用例看到两个版本 → 按混搭判 null」），故每次先清干净
        clearHibernateLibraries()
    }

    override fun tearDown() {
        try {
            clearHibernateLibraries()
            PluginSettingsTestSupport.resetToFactoryDefaults()
            OracleLimitShapeProbe.resetForTest()
        } finally {
            super.tearDown()
        }
    }

    // ------------------------------------------------------------------
    // 一、矩阵逐格（Dialect 层）
    // ------------------------------------------------------------------

    fun test5x档_字面量0行10_单层ROWNUM包装() {
        val shape = OracleLimitShape(HibernateMajor.H5, LimitShapeSource.HIBERNATE_LIBRARY, null, LimitShapeSource.UNKNOWN)
        val sql = withShape(shape) {
            OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", LimitClause(0L, 10L))
        }
        assertEquals(
            "5.x max-only 应为单层包装（与 hibernate-core 5.6.4 同形，字面量内联）",
            "SELECT * FROM (\nSELECT * FROM t\n) WHERE ROWNUM <= 10",
            sql,
        )
    }

    fun test5x档_字面量10行10_双层ROWNUM包装() {
        val shape = OracleLimitShape(HibernateMajor.H5, LimitShapeSource.HIBERNATE_LIBRARY, null, LimitShapeSource.UNKNOWN)
        val sql = withShape(shape) {
            OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", LimitClause(10L, 10L))
        }
        assertEquals(
            "5.x offset+max 应为双层包装，内层界 = offset + count（Hibernate bindLimitParameters 顺序）",
            "SELECT * FROM (\nSELECT row_.*, ROWNUM rownum_ FROM (\nSELECT * FROM t\n) row_" +
                " WHERE ROWNUM <= 20\n) WHERE rownum_ > 10",
            sql,
        )
    }

    fun test6x档_12c_维持FETCH() {
        val shape = OracleLimitShape(
            HibernateMajor.H6, LimitShapeSource.HIBERNATE_LIBRARY,
            OracleServerVersion.AT_LEAST_12C, LimitShapeSource.DIALECT_CONFIG,
        )
        val noOffset = withShape(shape) { OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", LimitClause(null, 10L)) }
        val withOffset = withShape(shape) { OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", LimitClause(10L, 10L)) }
        assertEquals("6.x + 12c 应维持 FETCH 尾段", "SELECT * FROM t\nFETCH FIRST 10 ROWS ONLY", noOffset)
        assertEquals(
            "6.x + 12c 带 offset 应维持 OFFSET…FETCH 尾段",
            "SELECT * FROM t\nOFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY",
            withOffset,
        )
    }

    fun test6x档_11g_ROWNUM包装() {
        val shape = OracleLimitShape(
            HibernateMajor.H6, LimitShapeSource.HIBERNATE_LIBRARY,
            OracleServerVersion.AT_MOST_11G, LimitShapeSource.DIALECT_CONFIG,
        )
        val sql = withShape(shape) { OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", LimitClause(null, 10L)) }
        assertEquals(
            "11g 没有 FETCH 语法，与 Hibernate 大版本无关 → 一律 ROWNUM 包装",
            "SELECT * FROM (\nSELECT * FROM t\n) WHERE ROWNUM <= 10",
            sql,
        )
        assertFalse("11g 档不得残留 FETCH", sql.contains("FETCH"))
    }

    fun test未知Hibernate但已知11g_ROWNUM包装() {
        val shape = OracleLimitShape(null, LimitShapeSource.UNKNOWN, OracleServerVersion.AT_MOST_11G, LimitShapeSource.DIALECT_CONFIG)
        val sql = withShape(shape) { OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", LimitClause(null, 5L)) }
        assertEquals(
            "配置写明 11g 时，Hibernate 版本未知也要包装（FETCH 语法不存在）",
            "SELECT * FROM (\nSELECT * FROM t\n) WHERE ROWNUM <= 5",
            sql,
        )
    }

    fun test全未知_维持FETCH现行为() {
        val noOffset = withShape(OracleLimitShape.UNKNOWN) {
            OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", LimitClause(null, 10L))
        }
        val withOffset = withShape(OracleLimitShape.UNKNOWN) {
            OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", LimitClause(10L, 10L))
        }
        assertEquals("D-3：探测不到 → 维持 FETCH（不默认 ROWNUM）", "SELECT * FROM t\nFETCH FIRST 10 ROWS ONLY", noOffset)
        assertEquals(
            "D-3：探测不到 + offset → 维持 OFFSET…FETCH",
            "SELECT * FROM t\nOFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY",
            withOffset,
        )
    }

    fun test非字面量_问号占位与参数序() {
        val shape = OracleLimitShape(HibernateMajor.H5, LimitShapeSource.HIBERNATE_LIBRARY, null, LimitShapeSource.UNKNOWN)
        val limit = LimitClause(SqlValue.Placeholder("start"), SqlValue.Placeholder("max"))
        val sql = withShape(shape) { OracleDialect.INSTANCE.appendOrWrapLimit("SELECT * FROM t", limit) }
        assertEquals("非字面量一律 `?`（与 Pageable 占位口径一致）", 2, sql.count { it == '?' })
        assertEquals(
            "占位符档走双层包装，`?` 序 = 内层界（offset+count）→ offset",
            "SELECT * FROM (\nSELECT row_.*, ROWNUM rownum_ FROM (\nSELECT * FROM t\n) row_" +
                " WHERE ROWNUM <= ?\n) WHERE rownum_ > ?",
            sql,
        )
    }

    // ------------------------------------------------------------------
    // 二、红线：其余方言（含 Oracle 未探测档）产物逐字不变
    // ------------------------------------------------------------------

    fun test其余方言尾段产物逐字不变() {
        val cases = listOf(
            LimitClause(null, 10L),
            LimitClause(5L, 10L),
            LimitClause(SqlValue.Placeholder("start"), SqlValue.Placeholder("max")),
        )
        var checked = 0
        for (dialect in DialectRegistry.INSTANCE.dialects) {
            for (limit in cases) {
                val old = DIAGNOSTIC_SQL + "\n" + dialect.renderLimit(limit)
                // Oracle 在**形态未知**下必须与旧写法逐字相等（其余方言没有形态维度）
                val new = if (dialect === OracleDialect.INSTANCE) {
                    withShape(OracleLimitShape.UNKNOWN) { dialect.appendOrWrapLimit(DIAGNOSTIC_SQL, limit) }
                } else {
                    dialect.appendOrWrapLimit(DIAGNOSTIC_SQL, limit)
                }
                assertEquals("${dialect.name} 的尾段产物必须逐字不变（limit=$limit）", old, new)
                checked++
            }
        }
        assertTrue("方言矩阵应覆盖多个方言（实际断言 $checked 组）", checked >= 30)
    }

    fun test压缩分隔符不改变尾段产物() {
        // 压缩/模板内联场景传 " "：尾段分支必须等于旧写法 `sql + " " + renderLimit`
        for (dialect in DialectRegistry.INSTANCE.dialects) {
            val limit = LimitClause(null, 10L)
            val expected = "SELECT * FROM t " + dialect.renderLimit(limit)
            val actual = dialect.appendOrWrapLimit("SELECT * FROM t", limit, " ")
            assertEquals("${dialect.name} 单空格分隔的尾段必须逐字不变", expected, actual)
        }
    }

    /**
     * 计划册 §五-3「调用点一致」的静态守卫：`Dialect.renderLimit` 只在 `sql/Dialect.kt` 里被碰。
     *
     * ## 判据为什么是「**限定**调用」（`.renderLimit(`）而不是裸 `renderLimit(`
     *
     * 调用点要自己拼尾段，手上必然有一个 `Dialect` 实例（`dialect.renderLimit(…)`）——限定调用正是
     * 「调用点」这个概念的机器形态。裸名字会误伤两处**不同符号**：`Dialect` 接口自身的声明与 15 个
     * `override`，以及 `reverse/JavaCodeGenerator` 的**私有** `renderLimit`（只产 MySQL 形态的
     * `.last("LIMIT …")`，计划册 §4.1 明示不在本契约内）。按裸名字判会逼着给守卫开例外，而例外正是
     * 这类守卫烂掉的起点（见 `GuardSelfTestCoverageMetaGuardTest` 判据 6 的口径）。
     *
     * ## 为什么这条必须存在
     *
     * 8 处调用点任何一处自己拼尾段，Oracle 就会「一条链包装、另一条链尾段」分叉（与 T-PreviewChainNoise
     * 同型坑），而**其余 14 个方言的产物完全正常**——不会有任何功能用例变红。这条守卫是那个分叉唯一
     * 的机器闸门（计划册 §五-3 反向验证 ③ 的靶子）。
     */
    fun test调用点一致性守卫_限定renderLimit只在Dialect内出现() {
        // K2J：生产承载树为 src/main/java；判据不变，扫根与后缀适配 Java
        val mainRoot = File(repoRoot(), "src/main/java")
        val qualifiedCall = Regex("""\.renderLimit\s*\(""")
        val offenders = mainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "java" }
            .filter { it.name != "Dialect.java" }
            .flatMap { file ->
                file.readLines().withIndex()
                    .filter { (_, line) -> qualifiedCall.containsMatchIn(line) }
                    .map { (index, line) -> "${file.name}:${index + 1}: ${line.trim()}" }
            }
            .toList()
        assertEquals(
            "调用点不得自己拼尾段——分页渲染一律经 Dialect.appendOrWrapLimit" +
                "（取「一行尾段」载体请用 Dialect.limitTailLine）；违规点：$offenders",
            emptyList<String>(),
            offenders,
        )
        // 反面自证：守卫不是空壳——同一个判据必须在 Dialect.java 里命中声明
        val dialectSource = File(mainRoot, "cn/song/mybatisplus/visualizer/sql/Dialect.java").readText()
        assertTrue(
            "守卫的判据应能在 Dialect.java 里命中 renderLimit 的声明，否则本用例是空绿",
            dialectSource.contains("String renderLimit(LimitClause limit);"),
        )
    }

    // ------------------------------------------------------------------
    // 三、探测档位实况
    // ------------------------------------------------------------------

    fun test探测档1_hibernateCore5库条目() {
        attachHibernateCore("Maven: org.hibernate:hibernate-core:5.6.4.Final")
        OracleLimitShapeProbe.enabled = true
        val shape = OracleLimitShapeProbe.resolve(project)
        assertEquals("库条目名里的 hibernate-core 版本是最强信号", HibernateMajor.H5, shape.hibernateMajor)
        assertEquals(LimitShapeSource.HIBERNATE_LIBRARY, shape.hibernateSource)
        assertTrue("5.x → ROWNUM 包装", shape.usesRownumWrapper())
    }

    fun test探测档1_hibernateCore6库条目() {
        attachHibernateCore("Maven: org.hibernate:hibernate-core:6.3.1.Final")
        OracleLimitShapeProbe.enabled = true
        val shape = OracleLimitShapeProbe.resolve(project)
        assertEquals(HibernateMajor.H6, shape.hibernateMajor)
        assertEquals(LimitShapeSource.HIBERNATE_LIBRARY, shape.hibernateSource)
        assertEquals(
            "6.x 且 Oracle 版本未知 → 维持 FETCH（D-3：12c+ 是主流，不猜 ROWNUM）",
            false,
            shape.usesRownumWrapper(),
        )
    }

    fun test探测档1_多处大版本冲突_不猜() {
        attachHibernateCore("Maven: org.hibernate:hibernate-core:5.6.4.Final")
        attachHibernateCore("Maven: org.hibernate:hibernate-core:6.3.1.Final")
        OracleLimitShapeProbe.enabled = true
        assertNull("同工程同时挂 5.x/6.x 属混搭，不猜（交下一档/未知）", OracleLimitShapeProbe.resolve(project).hibernateMajor)
    }

    fun test探测档3_dialect配置给Oracle版本维度() {
        attachHibernateCore("Maven: org.hibernate:hibernate-core:6.3.1.Final")
        OracleLimitShapeProbe.enabled = true
        OracleLimitShapeProbe.configFilesForTest = {
            listOf(
                ProjectDialectEvidence.ConfigFile(
                    "application.yml",
                    "spring:\n  jpa:\n    properties:\n      hibernate:\n" +
                        "        dialect: org.hibernate.dialect.Oracle10gDialect\n",
                ),
            )
        }
        val shape = OracleLimitShapeProbe.resolve(project)
        assertEquals(HibernateMajor.H6, shape.hibernateMajor)
        assertEquals(OracleServerVersion.AT_MOST_11G, shape.oracleVersion)
        assertEquals(LimitShapeSource.DIALECT_CONFIG, shape.oracleSource)
        assertTrue("6.x + 10g 方言 → ROWNUM（FETCH 语法不存在）", shape.usesRownumWrapper())
    }

    fun test探测闸关闭_一律未知() {
        attachHibernateCore("Maven: org.hibernate:hibernate-core:5.6.4.Final")
        OracleLimitShapeProbe.enabled = false
        val shape = OracleLimitShapeProbe.resolve(project)
        assertEquals(
            "单测模式的 classpath 不是用户工程 → 一律不猜（生产环境 enabled=true）",
            OracleLimitShape.UNKNOWN,
            shape,
        )
    }

    fun test配置文本三种写法都能取到dialect类名() {
        assertEquals(
            "点分键（properties / application.yml 扁平写法）",
            "org.hibernate.dialect.Oracle12cDialect",
            OracleLimitShapeProbe.hibernateDialectClassIn(
                "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.Oracle12cDialect\n",
            ),
        )
        assertEquals(
            "persistence.xml 属性写法",
            "org.hibernate.dialect.Oracle10gDialect",
            OracleLimitShapeProbe.hibernateDialectClassIn(
                """<property name="hibernate.dialect" value="org.hibernate.dialect.Oracle10gDialect"/>""",
            ),
        )
        assertEquals(
            "YAML 嵌套块写法",
            "org.hibernate.dialect.Oracle12cDialect",
            OracleLimitShapeProbe.hibernateDialectClassIn(
                "spring:\n  jpa:\n    properties:\n      hibernate:\n" +
                    "        dialect: org.hibernate.dialect.Oracle12cDialect\n",
            ),
        )
        assertNull(
            "被注释掉的配置不算生效配置",
            OracleLimitShapeProbe.hibernateDialectClassIn(
                "# hibernate.dialect: org.hibernate.dialect.Oracle10gDialect\n",
            ),
        )
    }

    fun test版本号与方言类名的档位映射() {
        assertEquals(HibernateMajor.H5, OracleLimitShapeProbe.hibernateMajorOf("5.6.4.Final"))
        assertEquals(HibernateMajor.H6, OracleLimitShapeProbe.hibernateMajorOf("6.3.1.Final"))
        assertEquals(HibernateMajor.H6, OracleLimitShapeProbe.hibernateMajorOf("7.0.0.Final"))
        assertNull("4.x 及更早的 ROWNUM 形态本册不猜", OracleLimitShapeProbe.hibernateMajorOf("4.3.11.Final"))
        assertNull(OracleLimitShapeProbe.hibernateMajorOf(null))

        assertEquals(
            OracleServerVersion.AT_MOST_11G,
            OracleLimitShapeProbe.oracleVersionOf("org.hibernate.dialect.Oracle10gDialect"),
        )
        assertEquals(
            OracleServerVersion.AT_MOST_11G,
            OracleLimitShapeProbe.oracleVersionOf("org.hibernate.dialect.Oracle8iDialect"),
        )
        assertEquals(
            OracleServerVersion.AT_LEAST_12C,
            OracleLimitShapeProbe.oracleVersionOf("org.hibernate.dialect.Oracle12cDialect"),
        )
        assertEquals(
            OracleServerVersion.AT_LEAST_12C,
            OracleLimitShapeProbe.oracleVersionOf("org.hibernate.dialect.OracleDialect"),
        )
        assertNull(
            "非 Oracle 方言不给 Oracle 版本维度",
            OracleLimitShapeProbe.oracleVersionOf("org.hibernate.dialect.MySQLDialect"),
        )
    }

    // ------------------------------------------------------------------
    // 四、预览链路（DAO 分页实参 → 预览 SQL）
    // ------------------------------------------------------------------

    fun test链路5x_首行0_单层包装() {
        forceShape(OracleLimitShape(HibernateMajor.H5, LimitShapeSource.HIBERNATE_LIBRARY, null, LimitShapeSource.UNKNOWN))
        configureNoOrderByFixture("0, 10")
        withDialect("Oracle") {
            val sql = preview().sql
            assertTrue("5.x 应包成 ROWNUM 子查询，实际：$sql", sql.contains("ROWNUM <= 10"))
            assertTrue("包装应包住整条语句，实际：$sql", sql.trimStart().startsWith("SELECT * FROM ("))
            assertFalse("5.x 不得残留 FETCH，实际：$sql", sql.contains("FETCH FIRST"))
        }
    }

    fun test链路5x_首行10_双层包装() {
        forceShape(OracleLimitShape(HibernateMajor.H5, LimitShapeSource.HIBERNATE_LIBRARY, null, LimitShapeSource.UNKNOWN))
        configureOrderedFixture("10, 10")
        withDialect("Oracle") {
            val sql = preview().sql
            assertTrue("双层包装应出现 rownum_ 别名，实际：$sql", sql.contains("ROWNUM rownum_"))
            assertTrue("外层界应为 offset，实际：$sql", sql.contains("rownum_ > 10"))
            assertTrue("内层界应为 offset+count，实际：$sql", sql.contains("ROWNUM <= 20"))
            assertFalse("5.x 不得残留 OFFSET…FETCH，实际：$sql", sql.contains("FETCH NEXT"))
        }
    }

    fun test链路6x12c_维持FETCH() {
        forceShape(
            OracleLimitShape(
                HibernateMajor.H6, LimitShapeSource.HIBERNATE_LIBRARY,
                OracleServerVersion.AT_LEAST_12C, LimitShapeSource.DIALECT_CONFIG,
            ),
        )
        configureNoOrderByFixture("0, 10")
        withDialect("Oracle") {
            val sql = preview().sql
            assertTrue("6.x + 12c 应维持现行为，实际：$sql", sql.contains("FETCH FIRST 10 ROWS ONLY"))
            assertFalse("FETCH 档不得出现 ROWNUM，实际：$sql", sql.contains("ROWNUM"))
        }
    }

    fun test链路6x11g_包成ROWNUM() {
        forceShape(
            OracleLimitShape(
                HibernateMajor.H6, LimitShapeSource.HIBERNATE_LIBRARY,
                OracleServerVersion.AT_MOST_11G, LimitShapeSource.DIALECT_CONFIG,
            ),
        )
        configureNoOrderByFixture("0, 10")
        withDialect("Oracle") {
            val sql = preview().sql
            assertTrue("6.x + 11g 应包成 ROWNUM（语法不存在），实际：$sql", sql.contains("ROWNUM <= 10"))
            assertFalse("11g 档不得残留 FETCH，实际：$sql", sql.contains("FETCH"))
        }
    }

    fun test链路形态未知_维持FETCH且警示仍在() {
        forceShape(OracleLimitShape.UNKNOWN)
        configureNoOrderByFixture("0, 10")
        withDialect("Oracle") {
            val result = preview()
            assertTrue("未知档应维持 FETCH，实际：${result.sql}", result.sql.contains("FETCH FIRST 10 ROWS ONLY"))
            val warning = result.warning ?: ""
            assertTrue("既有信息级警示必须仍在（含 ROWNUM 口径），实际：$warning", warning.contains("ROWNUM"))
            assertTrue("既有信息级警示必须仍在（含 11g 口径），实际：$warning", warning.contains("11g"))
            assertTrue("这条提示是信息级（渲染本身完整）", result.isInformationalWarning())
        }
    }

    fun test链路非字面量_问号与参数行() {
        forceShape(OracleLimitShape(HibernateMajor.H5, LimitShapeSource.HIBERNATE_LIBRARY, null, LimitShapeSource.UNKNOWN))
        configureOrderedFixture("start, max")
        withDialect("Oracle") {
            val result = preview()
            assertEquals("两个实参 → 两个 `?`", 3, result.sql.count { it == '?' }) // status 命名参数 + 内层 + 外层
            assertTrue("内层界占位", result.sql.contains("ROWNUM <= ?"))
            assertTrue("外层界占位", result.sql.contains("rownum_ > ?"))
            // 参数行按 `?` 出现序：既有命名参数之后是「内层界（offset+count 合成）→ offset」
            assertEquals(
                "参数行顺序应与 `?` 出现序一致（包装形态与尾段形态相反）",
                listOf("status", "max", "start"),
                result.unresolvedParams,
            )
        }
    }

    fun test链路XML_5x包装且D5改为携带模型() {
        forceShape(OracleLimitShape(HibernateMajor.H5, LimitShapeSource.HIBERNATE_LIBRARY, null, LimitShapeSource.UNKNOWN))
        // k2j：PreviewResult 是 Java 类（无命名参数），用全参位置构造（未列字段取默认）
        val base = PreviewResult(
            "SELECT id\nFROM t_user\nWHERE id > 0",
            "SELECT id FROM t_user WHERE id > 0",
            emptyList(),
            null,
            null,
            "t_user",
            null,
            emptyList(),
            java.util.Map.of(),
            null,
            null,
            emptyList(),
            emptyList(),
            null,
            null,
            java.util.Map.of(),
            emptyList(),
            emptyList(),
            null,
            emptyList(),
            java.util.Map.of(),
            null,
            null,
            false,
            null,
            null,
            emptyList(),
            java.util.Set.of(),
            null,
            null,
            emptyList(),
            OracleDialect.INSTANCE,
            null,
            null,
            null,
            cn.song.mybatisplus.visualizer.model.SourceLanguage.SQL,
            null,
            emptyList(),
            emptyList(),
        )
        val result = cn.song.mybatisplus.visualizer.ui.XmlPreviewService.applyPaginationShared(
            base,
            project,
            "page",
            cn.song.mybatisplus.visualizer.xml.XmlStatementKind.SELECT,
        )
        assertTrue("XML 链 Oracle 5.x 应包成 ROWNUM，实际：${result.sql}", result.sql.contains("ROWNUM <= ?"))
        assertNull("D-5：包装形态没有「一行尾段」可带回", result.paginationLimitLine)
        assertNotNull("D-5：改由分页模型承载，面板重渲染", result.paginationLimitClause)
        assertTrue("面板判据收敛到 hasPaginationLimit", result.isHasPaginationLimit())
        // `?` 出现序 = 内层界（offset+count）→ offset，参数来源跟着换序
        assertEquals(
            listOf("page.size", "(page.current - 1) * page.size"),
            result.paginationParamSources,
        )
        assertTrue("压缩视图同样走包装（内联）", result.compactSql.startsWith("SELECT * FROM ("))
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 当前线程内装形态（等价于预览入口 `withResolvedLimitShape` 的效果）。 */
    private fun <T> withShape(shape: OracleLimitShape, body: () -> T): T =
        cn.song.mybatisplus.visualizer.sql.OracleLimitShapeContext.withShape(shape, body)

    /** 仓库根（静态守卫要读 `src/main` 源码；口径同 `ExecutionDialectGateTest.repoRoot`）。 */
    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "src/main/java").isDirectory) return dir
            dir = dir.parentFile
        }
        error("repository root not found")
    }

    /** 探测缝：直接指定形态（绕过三档；单测 classpath 不是用户工程，真实探测闸默认关闭）。 */
    private fun forceShape(shape: OracleLimitShape) {
        OracleLimitShapeProbe.resetForTest()
        OracleLimitShapeProbe.shapeForTest = { shape }
    }

    private fun attachHibernateCore(libraryName: String) {
        ModuleRootModificationUtil.addModuleLibrary(myFixture.module, libraryName, emptyList<String>(), emptyList<String>())
    }

    /** 摘掉本类挂过的 hibernate-core 库条目（module 跨用例复用，见 [setUp] 说明）。 */
    private fun clearHibernateLibraries() {
        ModuleRootModificationUtil.updateModel(myFixture.module) { model ->
            model.orderEntries
                .filterIsInstance<LibraryOrderEntry>()
                .filter { (it.libraryName ?: "").contains("hibernate-core") }
                .forEach { model.removeOrderEntry(it) }
        }
    }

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
            }
            """.trimIndent(),
        )
    }

    private fun preview(callName: String = "findByQueryMaxNum"): PreviewResult {
        val call = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiMethodCallExpression::class.java)
            .first { it.methodExpression.referenceName == callName }
        val result = SqlPreviewService(project).previewCustomDaoHql(call)
        assertNotNull("$callName 调用应被认领并产出预览", result)
        return result!!
    }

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

    private companion object {
        /** 红线对照用语句（不含分页）。 */
        const val DIAGNOSTIC_SQL = "SELECT id, name\nFROM demo_table\nWHERE id > 0"
    }
}
