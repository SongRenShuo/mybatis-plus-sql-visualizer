package cn.song.mybatisplus.visualizer.execute

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-DialectGatePassDeadChain（19 项欠账清单第 3 条）+ **P-3 定案**（2026-12-07：GaussDB 渲染 +
 * PostgreSQL 源**不判 MATCH**，见 `docs/开发计划/20261102-1344-…-开发计划.md` §七 P-3）。
 *
 * ## 本项要证明什么
 *
 * P-3 定案之后，「要不要判」已经不是问题；问题是**门禁对这两种库的身份识别与判定是否与定案一致**。
 * 三条断言：
 *  ① GaussDB 实例被识别为 GaussDB / openGauss（**不得**识别为 PostgreSQL）；
 *  ② PostgreSQL 实例识别为 PostgreSQL；
 *  ③ 「GaussDB 渲染 + PG 源」组合**不判 MATCH**（定案要求），同实例自身渲染才 MATCH（对照，防假绿）。
 *
 * ## 真机读数从哪来（2026-12-07，DBX MCP 只读通道，两条 `SELECT version()`）
 *
 * | 实例 | 连接名 | connection_id | 端口 / 库 | 原始返回串 |
 * |---|---|---|---|---|
 * | GaussDB Kernel 503 | 不大 \| GaussDB Kernel 503.1.0（2023老命名 A/B/C/PG，非生产5.x） | `11ba236d-28e2-426d-b798-74bf1e7fc72a` | 25882 / xc3_test | [GAUSSDB_VERSION] |
 * | PostgreSQL 16 | PostgreSQL 16.14 | `183a86e7-b668-4c18-93f2-60151d8d51e0` | 20033 / dbx_test | [POSTGRES_VERSION] |
 *
 * ## 识别入口吃的是「数据源身份」，不是版本串
 *
 * 门禁从数据源身份推断方言的入口是
 * [ExecutionDialectGate.fromDataSource]（`execute/ExecutionDialectGate.kt`）→
 * [ExecutionDialectGate.targetDialectName] → `UrlSubprotocolDialects.dialectName(jdbcUrl)`，
 * 兜底再走 `IdeaSqlContextBridge.pluginDialectName(platformLanguageId)`——**只读 JDBC 子协议与
 * 平台 SQL 方言 language id，全仓没有任何一处拿 `SELECT version()` 的版本串去判方言**
 * （`grep -rn "dbmsVersion|serverVersion|productVersion" src/main` 零命中）。
 *
 * 所以版本串在本项里的角色是**引擎身份证据**：它确认「25882 那台到底是什么库」，而门禁的输入是
 * 那台库在 IDE 里被连上的形态（驱动子协议）。测试照此把真机读数包成门禁吃的形态
 * （[ObservedDataSource]，只暴露 `getUrl()`，与平台 `LocalDataSource` 的最小契约同形），
 * 走**生产入口** `fromDataSource` 而不是绕到映射表里直接读常量。
 *
 * 子协议取值依据（真机事实）：DBX 里该 GaussDB 实例的 `db_type=opengauss`（列表接口实测），
 * 即经 openGauss 驱动连；华为 GaussDB 官方驱动 `gaussdbjdbc.jar` / `gsjdbc200.jar` 的前缀是
 * `jdbc:gaussdb`（见 `UrlSubprotocolDialects` 券 04 注释）。两种驱动形态都断言。
 */
class DialectGateP3GaussVsPostgresTest {

    /**
     * 真机 `SELECT version()` 原始返回串，逐字复制（未归一化、未截断）。
     * 断言里只用它做「这两台库确实是两个不同引擎」的身份守卫，见 [test真机版本串_是两台不同引擎的原始身份]。
     */
    private companion object {
        const val GAUSSDB_VERSION =
            "gaussdb (GaussDB Kernel 503.1.0 build f53b4ed8) compiled at 2023-03-27 00:43:20 " +
                "commit 5356 last mr 10743 release"

        const val POSTGRES_VERSION =
            "PostgreSQL 16.14 (Debian 16.14-1.pgdg13+1) on x86_64-pc-linux-gnu, " +
                "compiled by gcc (Debian 14.2.0-19) 14.2.0, 64-bit"

        /** GaussDB Kernel 503 实例的两种官方驱动形态（同一台库，两个产品线的 URL 前缀）。 */
        const val GAUSSDB_JDBC_URL = "jdbc:gaussdb://103.36.220.245:25882/xc3_test"
        const val OPENGAUSS_JDBC_URL = "jdbc:opengauss://103.36.220.245:25882/xc3_test"

        /** PostgreSQL 16 实例。 */
        const val POSTGRES_JDBC_URL = "jdbc:postgresql://114.66.55.245:20033/dbx_test"

        /**
         * 同一台 GaussDB 库用**原版 pgjdbc** 连的形态（现场常见配置）。
         * 子协议口径不纠正（与 HighGo 的 `hgdb-pgjdbc` 同款既有定案），故识别结果是 PostgreSQL。
         */
        const val GAUSSDB_VIA_PGJDBC_URL = "jdbc:postgresql://103.36.220.245:25882/xc3_test"
    }

    /** 平台 `LocalDataSource` 的最小契约投影：门禁经 `getUrl()` 反射取 JDBC URL。 */
    internal class ObservedDataSource(private val url: String) {
        @Suppress("unused")
        fun getUrl(): String = url
    }

    private fun identify(url: String): String? =
        ExecutionDialectGate.fromDataSource(ObservedDataSource(url)).dialectName

    private fun request(
        mode: ExecutionDialectGate.RenderMode,
        dialect: String?,
        intent: ExecutionDialectGate.Intent = ExecutionDialectGate.Intent.QUERY,
        rerender: Boolean = false,
        untouched: Boolean = false,
    ) = ExecutionDialectGate.Request(mode, dialect, intent, rerender, untouched, null)

    // ---------- ⓪ 身份守卫：两条真机版本串确实是两个不同引擎 ----------

    /**
     * 钉住真机读数本身。特别是「GaussDB 的版本串里**没有** `PostgreSQL` 字样」——它出的是
     * `gaussdb (GaussDB Kernel 503.1.0 …)`。任何「按版本串 contains(\"PostgreSQL\") 判 PG」的
     * 想法都会把 GaussDB 漏判，本断言就是这条陷阱的守卫。
     */
    @Test
    fun `test真机版本串_是两台不同引擎的原始身份`() {
        assertTrue("GaussDB 版本串应含产品名与内核版本",
            GAUSSDB_VERSION.contains("GaussDB Kernel 503.1.0"))
        assertFalse("GaussDB 版本串不含 PostgreSQL 字样——按串匹配 'PostgreSQL' 会漏判",
            GAUSSDB_VERSION.contains("PostgreSQL"))
        assertTrue("PG 版本串应以产品名+版本开头",
            POSTGRES_VERSION.startsWith("PostgreSQL 16.14"))
        assertNotEquals("两条读数必须来自不同引擎", GAUSSDB_VERSION, POSTGRES_VERSION)
    }

    // ---------- ① GaussDB 实例：识别为 GaussDB / openGauss，不得是 PostgreSQL ----------

    @Test
    fun `testGaussDB实例_官方gaussdb驱动识别为GaussDB_不是PostgreSQL`() {
        val identified = identify(GAUSSDB_JDBC_URL)
        assertEquals("jdbc:gaussdb 应识别为 GaussDB 方言", "GaussDB", identified)
        assertNotEquals("GaussDB 实例不得被识别为 PostgreSQL", "PostgreSQL", identified)
    }

    @Test
    fun `testGaussDB实例_openGauss驱动识别为openGauss_不是PostgreSQL`() {
        val identified = identify(OPENGAUSS_JDBC_URL)
        assertEquals("jdbc:opengauss 应识别为 openGauss 方言", "openGauss", identified)
        assertNotEquals("openGauss 驱动连的 GaussDB 实例也不得被识别为 PostgreSQL", "PostgreSQL", identified)
    }

    // ---------- ② PostgreSQL 实例：识别为 PostgreSQL ----------

    @Test
    fun `testPostgreSQL16实例_识别为PostgreSQL`() {
        assertEquals("jdbc:postgresql 应识别为 PostgreSQL 方言", "PostgreSQL", identify(POSTGRES_JDBC_URL))
    }

    // ---------- ③ P-3：GaussDB 渲染 + PG 源 → 不判 MATCH ----------

    /**
     * 定案本体：预览按 **GaussDB** 渲染、执行目标是 **PostgreSQL 16 真库**（识别结果取自
     * [ExecutionDialectGate.fromDataSource]，不是硬编码字符串）。
     *
     * 三处渲染实质差异是定案依据（upsert 形态 / `DELETE…LIMIT` 支持 / 保留字 130 vs 86），
     * 故任何渲染模式都不得落到 [ExecutionDialectGate.Status.MATCH]：
     *  - MANUAL（用户手选方言）→ `MANUAL_CONFLICT`；
     *  - AUTO + 可无损重渲染 + 用户文本未改 → `AUTO_RERENDER_REQUIRED`（提示重渲染，不是放行判同）；
     *  - AUTO 不可重渲染 → `RERENDER_UNAVAILABLE`。
     */
    @Test
    fun `testP3_GaussDB渲染_PG源_三种渲染模式都不判MATCH`() {
        val pgTarget = identify(POSTGRES_JDBC_URL)
        assertEquals("前提：PG 真库目标识别为 PostgreSQL", "PostgreSQL", pgTarget)

        val manual = ExecutionDialectGate.evaluate(
            request(ExecutionDialectGate.RenderMode.MANUAL, "GaussDB"), pgTarget)
        assertEquals("GaussDB 手选渲染 + PG 源应判手选冲突", ExecutionDialectGate.Status.MANUAL_CONFLICT, manual.status)
        assertNotEquals("P-3 定案：不得判 MATCH", ExecutionDialectGate.Status.MATCH, manual.status)

        val autoLossless = ExecutionDialectGate.evaluate(
            request(ExecutionDialectGate.RenderMode.AUTO, "GaussDB", rerender = true, untouched = true), pgTarget)
        assertEquals("AUTO 可无损重渲染应提示重渲染",
            ExecutionDialectGate.Status.AUTO_RERENDER_REQUIRED, autoLossless.status)

        val autoBlocked = ExecutionDialectGate.evaluate(
            request(ExecutionDialectGate.RenderMode.AUTO, "GaussDB"), pgTarget)
        assertEquals("AUTO 不可重渲染应报重渲染不可用",
            ExecutionDialectGate.Status.RERENDER_UNAVAILABLE, autoBlocked.status)

        listOf(manual, autoLossless, autoBlocked).forEach {
            assertNotEquals("GaussDB 渲染 + PG 源（${it.status}）不得判 MATCH",
                ExecutionDialectGate.Status.MATCH, it.status)
        }
    }

    /**
     * 同一台 GaussDB 库若在 IDE 里用**原版 pgjdbc**（`jdbc:postgresql`）连上——这是现场很常见的配置，
     * 也正是报障现场的形状（预览方言 GaussDB、数据源 PostgreSQL）。此时目标按子协议识别为
     * PostgreSQL，判定与上一条同形：**仍不判 MATCH**。即无论用户用哪种驱动连那台库，
     * 定案都不会被绕开。
     */
    @Test
    fun `testP3_GaussDB库经原版pgjdbc连_目标识别为PG_仍不判MATCH`() {
        val pgJdbcTarget = identify(GAUSSDB_VIA_PGJDBC_URL)
        assertEquals("原版 pgjdbc 子协议按 PostgreSQL 处理（既有定案，不纠正）", "PostgreSQL", pgJdbcTarget)
        val verdict = ExecutionDialectGate.evaluate(
            request(ExecutionDialectGate.RenderMode.MANUAL, "GaussDB"), pgJdbcTarget)
        assertEquals(ExecutionDialectGate.Status.MANUAL_CONFLICT, verdict.status)
        assertNotEquals(ExecutionDialectGate.Status.MATCH, verdict.status)
    }

    /**
     * 对称方向：预览按 **PostgreSQL** 渲染、目标却是 **GaussDB** 实例（openGauss 驱动）。
     * 同族但身份不同，同样不得判 MATCH。
     */
    @Test
    fun `testP3_PG渲染_GaussDB实例源_不判MATCH`() {
        val gaussTarget = identify(OPENGAUSS_JDBC_URL)
        assertEquals("前提：GaussDB 实例经 openGauss 驱动识别为 openGauss", "openGauss", gaussTarget)
        val verdict = ExecutionDialectGate.evaluate(
            request(ExecutionDialectGate.RenderMode.MANUAL, "PostgreSQL"), gaussTarget)
        assertEquals(ExecutionDialectGate.Status.MANUAL_CONFLICT, verdict.status)
        assertNotEquals(ExecutionDialectGate.Status.MATCH, verdict.status)
    }

    // ---------- 对照：同身份才 MATCH（防「一律不 MATCH」的假绿） ----------

    /**
     * 若门禁被改成「永远不判 MATCH」，上面几条会全绿——这条对照把那种假绿拦住：
     * 渲染方言与识别出的目标方言**同名**时必须 MATCH，两个真库各一次。
     */
    @Test
    fun `test对照_同身份渲染与目标才判MATCH`() {
        assertEquals("PG 实例自身渲染 PG 应判 MATCH",
            ExecutionDialectGate.Status.MATCH,
            ExecutionDialectGate.evaluate(
                request(ExecutionDialectGate.RenderMode.MANUAL, "PostgreSQL"), identify(POSTGRES_JDBC_URL)).status)
        assertEquals("GaussDB 实例自身渲染 GaussDB 应判 MATCH",
            ExecutionDialectGate.Status.MATCH,
            ExecutionDialectGate.evaluate(
                request(ExecutionDialectGate.RenderMode.MANUAL, "GaussDB"), identify(GAUSSDB_JDBC_URL)).status)
    }
}
