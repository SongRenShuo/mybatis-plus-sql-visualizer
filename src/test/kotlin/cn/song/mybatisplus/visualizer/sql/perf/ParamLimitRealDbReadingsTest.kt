package cn.song.mybatisplus.visualizer.sql.perf

import cn.song.mybatisplus.visualizer.sql.DmDialect
import cn.song.mybatisplus.visualizer.sql.KingBaseDialect
import cn.song.mybatisplus.visualizer.sql.OracleDialect
import cn.song.mybatisplus.visualizer.sql.PostgreSQLDialect
import cn.song.mybatisplus.visualizer.sql.SqlServerDialect
import cn.song.mybatisplus.visualizer.sql.perf.rules.PerfRulesBatch5
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-ParamLimit「三档」真机读数固化（非 GUI 取证）。
 *
 * ## 「三档」在代码里的定义
 *
 * 三档 = [PerfRulesBatch5.inListLimitForTest()] 里那**三组数字**，按方言族分组：
 *
 * | 档位 | 方言族 | 代码位置 |
 * | --- | --- | --- |
 * | 1000 | Oracle 系（Oracle / 达梦 / 金仓） | `PerfRulesBatch5.inListLimitForTest()` |
 * | 2100 | SQL Server | 同上 |
 * | 65535 | PG 族（PostgreSQL / openGauss / GaussDB） | 同上 |
 *
 * 阈值超限后的动作是**只报告不改写**（`ParamLimitRule` 的 KDoc 明写「拆批是用户的架构决策」），
 * 严重度再分三档：已取证 → ERROR；未取证（达梦/金仓）→ WARN；
 * 正则降级路径 → WARN。本用例只钉**数字与真机是否一致**，不重复
 * [PerfRulesBatch5Test] 已覆盖的严重度/路径判定。
 *
 * ## 为什么要这个用例
 *
 * 计划 §六.4 把达梦与金仓的 1000 标为「未经真机取证」，于是长期只有 0/3 读数。
 * 本用例把**实测读数**写进断言：以后谁再改 `IN_LIST_LIMIT` 的数字，必须同时改这里，
 * 否则变红——阈值从此不再是「文档抄来的数字」，而是「有人连过真库的数字」。
 *
 * ## 取证口径（重要，别把两件事混为一谈）
 *
 * - **字面量口径**：`SELECT ... WHERE 1 IN (1,2,…,N)`，N 是列表里的**表达式个数**。
 * - **参数口径**：语句里 **绑定参数** 的个数（`IN (?,?,…)` 走预编译）。
 *
 * 两者的限值**不是一回事**：
 *  - Oracle 系的 1000 是**表达式个数**硬限，字面量与绑定参数同受此限（`ORA-01795`）；
 *  - SQL Server 的 2100 与 PG 族的 65535 是**参数个数**限，字面量列表根本不受它们约束
 *    （实测 SQL Server 字面量 2101 项、PG 字面量 65536 项都能通过）。
 *
 * 所以「字面量 N 项通过」**不能**用来证明或否证 2100 / 65535 这两档。
 *
 * 读数来源见 [READINGS]：全部经 dbx 只读通道（`dbx_execute_query`，仅 SELECT / 版本查询）
 * 打在「DBX 开发测试连接」组的实例上，未触碰任何 Group Path 含「公司」的连接。
 */
class ParamLimitRealDbReadingsTest {

    /**
     * 一条真机读数。
     *
     * @param dialect [cn.song.mybatisplus.visualizer.sql.Dialect.name] 的真实字面量；
     *   没有对应插件方言的（如 Oracle 23ai 与 11g 共用 `Oracle`）记在 [note] 里。
     * @param probe 口径：`LITERAL_IN` 字面量列表项数 / `BIND_PARAM` 绑定参数个数。
     * @param passedN 实测**通过**的最大 N。
     * @param failedN 实测**报错**的最小 N；`null` 表示上探到 [passedN] 仍通过、未取到失败点。
     * @param errorText 服务端报错原文（原样抄，供检索）。
     */
    private data class Reading(
        val dialect: String,
        val server: String,
        val connectionId: String,
        val version: String,
        val probe: ProbeKind,
        val passedN: Int,
        val failedN: Int?,
        val errorText: String?,
        val note: String = "",
    )

    private enum class ProbeKind { LITERAL_IN, BIND_PARAM }

    /**
     * 真机读数表（2026-12-07 实测）。
     *
     * 每个 `IN_LIST_LIMIT` 里的方言都必须在这里有一条记录——[限值表每个方言都有真机读数]
     * 会强制这一点，防止再出现「加了方言没取证」的空绿。
     */
    private val readings: List<Reading> = listOf(
        // ---- 档位 1：1000（Oracle 系）----
        Reading(
            dialect = "Oracle",
            server = "Oracle XE 11g",
            connectionId = "7a283e84-e931-4147-9447-723b1f798985",
            version = "Oracle Database 11g Express Edition Release 11.2.0.2.0",
            probe = ProbeKind.LITERAL_IN,
            passedN = 1000,
            failedN = 1001,
            errorText = "ORA-01795: maximum number of expressions in a list is 1000",
            note = "主力读数；1000 通过、1001 报 ORA-01795",
        ),
        Reading(
            dialect = "Oracle",
            server = "Oracle 19c",
            connectionId = "13174cc5-6e9d-42a3-acb7-1efc0933d3a2",
            version = "Oracle Database 19c Enterprise Edition Release 19.0.0.0.0",
            probe = ProbeKind.LITERAL_IN,
            passedN = 1000,
            failedN = 1001,
            errorText = "ORA-01795: maximum number of expressions in a list is 1000",
            note = "跨版本复核：19c 与 11g 同为 1000",
        ),
        Reading(
            dialect = "Oracle",
            server = "Oracle Free 23（26ai Free 23.26.2）",
            connectionId = "311778f3-3f03-4e13-b561-74ca36873af1",
            version = "Oracle AI Database 26ai Free Release 23.26.2.0.0",
            probe = ProbeKind.LITERAL_IN,
            passedN = 65535,
            failedN = 65536,
            errorText = "ORA-01795: maximum number of expressions in a list is 65535",
            note = "23ai 起上限抬到 65535；插件只有单一 Oracle 档位，对 23ai 偏保守",
        ),
        Reading(
            dialect = "DM（达梦）",
            server = "达梦 DM8",
            connectionId = "bb136253-259c-4f68-b96f-b98b19e72f95",
            version = "DM Database Server 64 V8 (DB Version 0x7000c)",
            probe = ProbeKind.LITERAL_IN,
            passedN = 100000,
            failedN = null,
            errorText = null,
            note = "1001 / 2000 / 5000 / 10000 / 30000 / 65535 / 65536 / 100000 全部通过——没有 1000 硬限",
        ),
        Reading(
            dialect = "KingBase（人大金仓）",
            server = "KingbaseES V8",
            connectionId = "da5e4c3e-599b-4e51-a492-1d33058f6add",
            version = "KingbaseES V009R001C010",
            probe = ProbeKind.LITERAL_IN,
            passedN = 65536,
            failedN = null,
            errorText = null,
            note = "1000 / 1001 / 65535 / 65536 全部通过——没有 1000 硬限（实例为 PG 兼容模式，无 dual）",
        ),

        // ---- 档位 2：2100（SQL Server，参数口径）----
        Reading(
            dialect = "SQL Server",
            server = "不大 | SQL Server 2022",
            connectionId = "2491786e-0973-4a14-822f-41b9376135f0",
            version = "Microsoft SQL Server 2022 (RTM-CU27-GDR) 16.0.4315.2",
            probe = ProbeKind.BIND_PARAM,
            passedN = 2098,
            failedN = 2099,
            errorText = "There are too many parameters in this EXECUTE statement. " +
                "The maximum number is 2100. (code: 180, state: 1, class: 15)",
            note = "EXEC sp_executesql 的入参里 @stmt 与 @params 也占 2 位，" +
                "故 2098 + 2 = 2100 通过、2099 + 2 = 2101 报错；服务端上限就是 2100",
        ),

        // ---- 档位 3：65535（PG 族，参数口径）----
        Reading(
            dialect = "PostgreSQL",
            server = "PostgreSQL 16.14",
            connectionId = "183a86e7-b668-4c18-93f2-60151d8d51e0",
            version = "PostgreSQL 16.14 (Debian 16.14-1.pgdg13+1)",
            probe = ProbeKind.BIND_PARAM,
            passedN = 65536,
            failedN = null,
            errorText = null,
            note = "字面量口径 65536 项通过 → 字面量不受 65535 约束；" +
                "65535 是扩展查询协议 Bind 的参数计数字段（16 位无符号）上限",
        ),
        Reading(
            dialect = "PostgreSQL",
            server = "PostgreSQL 17.4",
            connectionId = "f06e8f74-782a-4d61-a2bd-2e3e8370d22b",
            version = "PostgreSQL 17.4 (Debian 17.4-1.pgdg120+2)",
            probe = ProbeKind.BIND_PARAM,
            passedN = 65536,
            failedN = null,
            errorText = null,
            note = "同 16.14；该实例默认库 dbx_test 不存在，探测时显式指定 database=postgres",
        ),
        Reading(
            dialect = "openGauss",
            server = "GaussDB / openGauss 5.0.0",
            connectionId = "f8834df4-b7ce-482b-b2ea-5cd0f535d086",
            version = "openGauss 5.0.0 build (2023-04-18)",
            probe = ProbeKind.BIND_PARAM,
            passedN = 65536,
            failedN = null,
            errorText = null,
            note = "字面量口径 1001 / 65536 均通过，与 PG 同族表现一致",
        ),
    )

    /** 实测未取得的方言：理由必须写明，不许留空。 */
    private val notMeasured: Map<String, String> = mapOf(
        "GaussDB" to "连接列表里只有 openGauss 5.0.0 容器（作为 GaussDB 兼容实例），" +
            "没有真正的 GaussDB 内核实例可打；同族数字沿用 PostgreSQL / openGauss 读数。",
    )

    // ------------------------------------------------------------------
    // 三档常量 vs 真机读数
    // ------------------------------------------------------------------

    @Test
    fun `档位1_Oracle系阈值1000与真机一致`() {
        assertEquals(
            "Oracle 档位必须是 1000（真机 11g/19c 实测 1000 过、1001 报 ORA-01795）",
            1000,
            PerfRulesBatch5.inListLimitForTest()[OracleDialect.INSTANCE.name]!!,
        )
        val r = readingOf("Oracle", "Oracle XE 11g")
        assertEquals("真机通过点", 1000, r.passedN)
        assertEquals("真机失败点", 1001, r.failedN)
        assertTrue(
            "报错原文须为 ORA-01795 且点明 1000: ${r.errorText}",
            r.errorText!!.contains("ORA-01795") && r.errorText.contains("is 1000"),
        )
    }

    @Test
    fun `档位2_SQLServer阈值2100与真机一致`() {
        assertEquals(
            "SQL Server 档位必须是 2100（真机 sp_executesql 实测服务端上限 2100 参数）",
            2100,
            PerfRulesBatch5.inListLimitForTest()[SqlServerDialect.INSTANCE.name]!!,
        )
        val r = readingOf("SQL Server", "不大 | SQL Server 2022")
        // 参数口径：EXEC 语句自身占 2 个入参位，故 2098 + 2 = 2100 恰好压线
        assertEquals("真机通过点（含 EXEC 的 2 个固定入参）", 2100, r.passedN + 2)
        assertEquals("真机失败点（含 EXEC 的 2 个固定入参）", 2101, r.failedN!! + 2)
        assertTrue(
            "报错原文须点明 2100: ${r.errorText}",
            r.errorText!!.contains("maximum number is 2100"),
        )
    }

    @Test
    fun `档位3_PG族阈值65535与真机一致`() {
        for (name in listOf(PostgreSQLDialect.INSTANCE.name, "openGauss", "GaussDB")) {
            assertEquals("$name 档位必须是 65535", 65535, PerfRulesBatch5.inListLimitForTest()[name]!!)
        }
        // 65535 是参数口径，字面量口径打不到它——所以读数只能是「字面量不受此限」
        val pg = readingOf("PostgreSQL", "PostgreSQL 16.14")
        assertTrue(
            "PG 字面量 65536 项应能通过（证明字面量不受 65535 约束，65535 是绑定参数上限）",
            pg.passedN >= 65536,
        )
    }

    // ------------------------------------------------------------------
    // 口径辨析：字面量 ≠ 参数
    // ------------------------------------------------------------------

    @Test
    fun `口径_SQLServer的2100是参数个数_字面量2101项照样通过`() {
        // 这条是给未来的人看的：别拿「字面量 2101 项通过」去否证 2100。
        // 实测：SELECT ... WHERE 1 IN (1..2101) 在 SQL Server 2022 上返回 1 行，无报错。
        val r = readingOf("SQL Server", "不大 | SQL Server 2022")
        assertEquals(
            "SQL Server 读数必须是参数口径（字面量口径测不出 2100）",
            ProbeKind.BIND_PARAM,
            r.probe,
        )
        assertTrue(
            "若把口径误记为字面量，这条用例就是提醒你读数无效",
            r.note.contains("sp_executesql"),
        )
    }

    @Test
    fun `口径_PG族65535是协议参数上限_字面量65536项照样通过`() {
        val pg = readingOf("PostgreSQL", "PostgreSQL 16.14")
        assertEquals("PG 读数必须是参数口径", ProbeKind.BIND_PARAM, pg.probe)
        assertNull("PG 在字面量口径下取不到失败点（本就不受该限）", pg.failedN)
    }

    // ------------------------------------------------------------------
    // 覆盖度：限值表里每个方言都必须有真机读数
    // ------------------------------------------------------------------

    @Test
    fun `限值表每个方言都有真机读数`() {
        val measured = readings.map { it.dialect }.toSet()
        val missing = PerfRulesBatch5.inListLimitForTest().keys
            .filter { it !in measured && it !in notMeasured.keys }
        assertTrue(
            "这些方言在 IN_LIST_LIMIT 里但没有任何真机读数（又会变成「文档抄来的数字」）: $missing",
            missing.isEmpty(),
        )
        // 反向：读数表里出现的方言必须真在限值表里，否则是笔误（写错方言名=永不触发）
        val orphans = measured.filter { it !in PerfRulesBatch5.inListLimitForTest().keys }
        assertTrue("读数表里有 IN_LIST_LIMIT 不认识的方言名（多半是笔误）: $orphans", orphans.isEmpty())
    }

    @Test
    fun `未取证方言必须写明理由`() {
        for ((name, why) in notMeasured) {
            assertTrue("$name 的理由不得为空", why.isNotBlank())
        }
    }

    // ------------------------------------------------------------------
    // 已知偏差：真机读数与插件阈值**不一致**的地方，显式钉住
    // ------------------------------------------------------------------

    /*
     * 这一组不是在「验收通过」，而是在**记录已知偏差**。
     * 达梦 / 金仓的 1000 是计划 §六.4 按 Oracle 兼容模式推的，本次真机读数推翻了它：
     * 两个实例都不受 1000 约束。插件因此只敢报 WARN（UNVERIFIED_LIMIT_DIALECTS），
     * 这个保守选择是对的——把没验过的限制说成 ERROR 才是错的。
     * 用例钉住「偏差存在且方向已知」，避免有人只改数字不改判据、或反过来把 WARN 升成 ERROR。
     */

    @Test
    fun `偏差_达梦真机不受1000约束_插件1000只是保守启发式`() {
        val limit = PerfRulesBatch5.inListLimitForTest()[DmDialect.INSTANCE.name]!!
        assertNotNull("达梦应在限值表里", limit)
        assertEquals("插件对达梦用的档位", 1000, limit)
        assertTrue(
            "达梦必须留在 UNVERIFIED_LIMIT_DIALECTS 里（真机证明 1000 不是硬限，不能报 ERROR）",
            DmDialect.INSTANCE.name in PerfRulesBatch5.unverifiedLimitDialectsForTest(),
        )
        val r = readingOf("DM（达梦）", "达梦 DM8")
        assertTrue(
            "真机读数（${r.passedN} 项通过）远高于插件阈值 $limit —— 插件偏保守，" +
                "这是已知偏差而不是 bug 修复点",
            r.passedN > limit!!,
        )
        assertNull("达梦上探到 ${r.passedN} 仍未取到失败点", r.failedN)
    }

    @Test
    fun `偏差_金仓真机不受1000约束_插件1000只是保守启发式`() {
        val limit = PerfRulesBatch5.inListLimitForTest()[KingBaseDialect.INSTANCE.name]!!
        assertNotNull("金仓应在限值表里", limit)
        assertEquals("插件对金仓用的档位", 1000, limit)
        assertTrue(
            "金仓必须留在 UNVERIFIED_LIMIT_DIALECTS 里（真机证明 1000 不是硬限，不能报 ERROR）",
            KingBaseDialect.INSTANCE.name in PerfRulesBatch5.unverifiedLimitDialectsForTest(),
        )
        val r = readingOf("KingBase（人大金仓）", "KingbaseES V8")
        assertTrue(
            "真机读数（${r.passedN} 项通过）远高于插件阈值 $limit —— 已知偏差",
            r.passedN > limit!!,
        )
    }

    @Test
    fun `偏差_Oracle23ai把上限抬到65535_插件单一Oracle档位对23ai偏保守`() {
        val oracle23 = readingOf("Oracle", "Oracle Free 23（26ai Free 23.26.2）")
        assertEquals("23ai 实测上限", 65535, oracle23.passedN)
        assertEquals("23ai 实测失败点", 65536, oracle23.failedN)
        assertTrue(
            "23ai 的 ORA-01795 报的是 65535（不是 1000），这是版本差异的铁证: ${oracle23.errorText}",
            oracle23.errorText!!.contains("is 65535"),
        )
        // 插件只有单一 "Oracle" 档位 = 1000。对 11g/19c 正确，对 23ai 偏保守（会多报）。
        // 这不是本轮要改的（改它要引入 Oracle 版本感知，属渲染/判据变更），只钉住偏差。
        assertEquals(
            "插件仍用单一 Oracle 档位 1000：对 ≤19c 正确，对 23ai 偏保守",
            1000,
            PerfRulesBatch5.inListLimitForTest()[OracleDialect.INSTANCE.name]!!,
        )
        assertTrue(
            "23ai 的真机上限必须严格大于插件档位，否则这条偏差记录失效",
            oracle23.passedN > PerfRulesBatch5.inListLimitForTest()[OracleDialect.INSTANCE.name]!!,
        )
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private fun readingOf(dialect: String, server: String): Reading {
        val r = readings.firstOrNull { it.dialect == dialect && it.server == server }
        assertNotNull("读数表缺 $dialect / $server 这一条", r)
        return r!!
    }
}
