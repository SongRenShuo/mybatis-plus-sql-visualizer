package cn.song.mybatisplus.visualizer.contract

import cn.song.mybatisplus.visualizer.model.ConsumptionKind
import cn.song.mybatisplus.visualizer.model.LikePosition
import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.PreviewResult
import cn.song.mybatisplus.visualizer.model.PreviewRerenderInput
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.WrapperType
import cn.song.mybatisplus.visualizer.sql.Dialect
import cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine
import cn.song.mybatisplus.visualizer.sql.DialectRegistry
import cn.song.mybatisplus.visualizer.sql.ParamHint
import cn.song.mybatisplus.visualizer.sql.perf.PerfSeverity
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * U1 渲染契约投影器纯逻辑单测（`contracts/render-result.schema.json` + `contracts/vocabulary.json`）。
 *
 * 钉住的七件事（缺一件就是空绿）：
 *  1. **三档渲染置信度**：exact / partial / unresolved，且推导规则与 C 报告 §U1 逐字一致；
 *  2. **两个置信度轴分离**：`renderConfidence` 与 `dialectConfidence` 各答各的问题，
 *     `FALLBACK` **不**把渲染置信度拉成 `partial`（反之亦然）；
 *  3. **告警 args 与严重度**：`perfWarnings` 的 `messageArgs` 进 `args[]`（移植仓丢过它）、
 *     `line = -1` 照实透传、`warning` 散文按既有横幅键落 `kind:"render"`；
 *  4. **`${}` 直替字段**：`hasDollarRawSegments` / `dollarRawCount` 两字段**不同源**、互不推导；
 *  5. **分页三元组**：`countSql` / `limitLine` / `limitClause`（字面量与 `?` 占位）；
 *  6. **finding kind 归一化**：`MISSING_WHERE` → `missing_where`，且投影器里的表与
 *     `contracts/vocabulary.json` 的登记表**逐条一致**（防两处各写一份静默分叉）→ 见「登记表与代码映射一致」用例；
 *  7. **平台回调不进契约**：`rerender` / `statementTypeSwitch` / `retryWhenIndexReady` / `m2AwaitKey`
 *     一个都不出现，且闭包一次都不被调用（投影器是纯数据投影，不是渲染器）。
 *
 * 另有一条把真实输出落盘（`build/render-result-samples/` 下的 3 份 `.json`）供 `python jsonschema` 校验——
 * Kotlin 侧没有 JSON Schema 库（本仓运行时第三方依赖为 0），故 schema 机检走 python，
 * 本仓单测只钉「schema 表达不了的那几条不变量」（集合等式、字段在场与否）。
 * 落盘是幂等的，重复跑结果逐字节相同。
 */
class RenderContractTest {

    // ------------------------------------------------------------------
    // 1. 三档渲染置信度
    // ------------------------------------------------------------------

    @Test
    fun `exact_全解析无告警`() {
        val result = RenderContract.project(
            preview(
                sql = "SELECT id, user_name\nFROM sys_user\nWHERE status = ?",
                compactSql = "SELECT id, user_name FROM sys_user WHERE status = ?",
                tableName = "sys_user",
            ),
        )
        assertEquals(RenderContract.EXACT, result.renderConfidence)
        assertTrue(result.ok)
        assertNull(result.error)
        // 第二个轴没有证据 ⇒ 恒出 null（不是省略，也不是 EXACT）
        assertNull(result.dialectConfidence)
        assertTrue(result.warnings.isEmpty())
        assertTrue(result.messageKeys.isEmpty())
    }

    @Test
    fun `partial_有未解析参数`() {
        val result = RenderContract.project(
            preview(
                sql = "SELECT id FROM sys_user WHERE status = ? AND name LIKE ?",
                unresolvedParams = listOf("status", "keyword"),
                paramHints = listOf(ParamHint(false), ParamHint(null, LIKE_HINT)),
            ),
        )
        assertEquals(RenderContract.PARTIAL, result.renderConfidence)
        assertTrue(result.ok)
        assertEquals(2, result.params.size)
        assertEquals("status", result.params[0].source)
        assertTrue("原版 unresolvedParams 链的条目恒是待填来源", result.params[0].unresolved)
        // quote=false 不是「引号提示」，也不是别的提示 ⇒ 不带 hint（不猜）
        assertNull(result.params[0].hint)
        assertEquals("like", result.params[1].hint)
    }

    @Test
    fun `partial_有warning散文`() {
        val result = RenderContract.project(preview(sql = "SELECT 1", warning = "⚠ 预览未完整还原（OGNL 求值失败）"))
        assertEquals(RenderContract.PARTIAL, result.renderConfidence)
    }

    @Test
    fun `unresolved_空白SQL_无sql且带错误`() {
        val result = RenderContract.project(preview(sql = "   \n  ", warning = null))
        assertEquals(RenderContract.UNRESOLVED, result.renderConfidence)
        assertFalse(result.ok)
        assertNull(result.sql)
        assertEquals(RenderContract.ERROR_CODE_RENDER_UNRESOLVED, result.error?.code)
        assertEquals(RenderContract.KEY_BANNER_RENDER_FAILED, result.error?.messageKey)
        val json = RenderContract.toJson(result)
        // schema 不变量 1/2：unresolved ⇒ "sql":null；ok:false ⇒ 有 error 且 sql 为 null
        assertTrue(json.contains("\"sql\":null"))
        assertTrue(json.contains("\"ok\":false"))
        assertTrue(json.contains("\"error\":{"))
        assertFalse("unresolved 不许带 compactSql", json.contains("\"compactSql\""))
    }

    // ------------------------------------------------------------------
    // 2. 两个置信度轴
    // ------------------------------------------------------------------

    @Test
    fun `两个轴分离_FALLBACK不映射成partial`() {
        val decision = DialectDecisionEngine.Decision(
            DialectDecisionEngine.Status.RESOLVED,
            "MySQL",
            DialectDecisionEngine.Confidence.FALLBACK,
            DialectDecisionEngine.Source.SQL_SYNTAX,
            emptyList(),
            listOf(DialectDecisionEngine.Source.SQL_SYNTAX),
            "MySQL",
        )
        val result = RenderContract.project(
            preview(
                sql = "SELECT id FROM sys_user",
                renderedDialect = DialectRegistry.INSTANCE.byName("MySQL"),
                dialectDecision = decision,
            ),
        )
        // 渲染置信度只看「SQL 还原完整度」——方言是兜底猜的，与它无关
        assertEquals(RenderContract.EXACT, result.renderConfidence)
        // 方言置信度逐字透传（大写四档）
        assertEquals("FALLBACK", result.dialectConfidence)
        assertEquals("FALLBACK", result.dialectDecision?.confidence)
        assertEquals("RESOLVED", result.dialectDecision?.status)
        assertEquals("SQL_SYNTAX", result.dialectDecision?.source)
        assertEquals("MySQL", result.dialect)
        val json = RenderContract.toJson(result)
        assertTrue(json.contains("\"dialectConfidence\":\"FALLBACK\""))
        assertTrue(json.contains("\"renderConfidence\":\"exact\""))
    }

    @Test
    fun `四个方言置信度逐值透传`() {
        DialectDecisionEngine.Confidence.values().forEach { confidence ->
            val decision = DialectDecisionEngine.Decision(
                DialectDecisionEngine.Status.RESOLVED,
                "MySQL",
                confidence,
                DialectDecisionEngine.Source.MANUAL,
                emptyList(),
                emptyList(),
                null,
            )
            val result = RenderContract.project(preview(sql = "SELECT 1", dialectDecision = decision))
            assertEquals(confidence.name, result.dialectConfidence)
        }
    }

    // ------------------------------------------------------------------
    // 3. 告警：args / 行号 / 顺序 / 派生 messageKeys
    // ------------------------------------------------------------------

    @Test
    fun `perf告警_args与未知行号照实透传`() {
        val result = RenderContract.project(
            preview(
                sql = "SELECT * FROM sys_user",
                perfWarnings = listOf(
                    PerfWarning(
                        "select_star",
                        PerfSeverity.INFO,
                        "perf.select_star",
                        listOf("sys_user"),
                        3,
                    ),
                    PerfWarning(
                        "missing_where",
                        PerfSeverity.ERROR,
                        "perf.missing_where",
                        emptyList(),
                        -1,
                    ),
                ),
            ),
        )
        assertEquals(RenderContract.EXACT, result.renderConfidence)
        assertEquals(2, result.warnings.size)
        val first = result.warnings[0]
        assertEquals(RenderContract.KIND_PERF, first.kind)
        assertEquals("select_star", first.ruleId)
        assertEquals("perf.select_star", first.messageKey)
        // 移植仓丢掉的 args 必须回来
        assertEquals(listOf("sys_user"), first.args)
        assertEquals("info", first.severity)
        assertEquals(3, first.line)
        // -1 是「明确说不知道行号」，不得改写成 null / 0
        assertEquals(-1, result.warnings[1].line)
        assertEquals("error", result.warnings[1].severity)
        // messageKeys 是派生字段：= warnings 的 messageKey 去重（保持首次出现顺序）
        assertEquals(listOf("perf.select_star", "perf.missing_where"), result.messageKeys)
    }

    @Test
    fun `messageKeys是去重派生_重复键只留一次`() {
        val repeated = PerfWarning("missing_where", PerfSeverity.ERROR, "perf.missing_where", emptyList(), 1)
        val result = RenderContract.project(
            preview(
                sql = "DELETE FROM t",
                perfWarnings = listOf(repeated, PerfWarning("missing_where", PerfSeverity.ERROR, "perf.missing_where", emptyList(), 2)),
            ),
        )
        assertEquals(listOf("perf.missing_where"), result.messageKeys)
    }

    @Test
    fun `warning散文走render横幅键_panel_banner_renderFailed`() {
        val prose = "⚠ 无 WHERE 条件，将删除全表数据！"
        val result = RenderContract.project(preview(sql = "DELETE FROM sys_user", warning = prose))
        val banner = result.warnings.single()
        assertEquals(RenderContract.KIND_RENDER, banner.kind)
        assertEquals("warn", banner.severity)
        assertEquals(RenderContract.KEY_BANNER_RENDER_FAILED, banner.messageKey)
        // 原版 warning 是已本地化散文（不是 key）⇒ 进 args[0]，对上横幅键的 {0} 占位
        assertEquals(listOf(prose), banner.args)
        assertNull("render 族不带 ruleId", banner.ruleId)
        assertEquals(listOf(RenderContract.KEY_BANNER_RENDER_FAILED), result.messageKeys)
    }

    @Test
    fun `信息级warning用renderNote且不升格为exact`() {
        val result = RenderContract.project(
            preview(sql = "SELECT 1", warning = "ℹ iterate 未供值，按待填值降级", informationalWarning = true),
        )
        val banner = result.warnings.single()
        assertEquals("info", banner.severity)
        assertEquals(RenderContract.KEY_BANNER_RENDER_NOTE, banner.messageKey)
        // ℹ 只是严重度差别，不把 partial 升回 exact（只降不升的铁律）
        assertEquals(RenderContract.PARTIAL, result.renderConfidence)
    }

    @Test
    fun `banner在perf之前_顺序固定`() {
        val result = RenderContract.project(
            preview(
                sql = "DELETE FROM t",
                warning = "⚠ 预览未完整还原",
                perfWarnings = listOf(PerfWarning("missing_where", PerfSeverity.ERROR, "perf.missing_where")),
            ),
        )
        assertEquals(listOf(RenderContract.KIND_RENDER, RenderContract.KIND_PERF), result.warnings.map { it.kind })
        assertEquals(
            listOf(RenderContract.KEY_BANNER_RENDER_FAILED, "perf.missing_where"),
            result.messageKeys,
        )
    }

    // ------------------------------------------------------------------
    // 4. `${}` 直替字段（不同源，互不推导）
    // ------------------------------------------------------------------

    @Test
    fun `dollar字段两路不同源`() {
        val xmlChain = RenderContract.project(
            preview(sql = "SELECT id FROM t WHERE name = 'x'", hasDollarRawSegments = true, dollarRawCount = 0),
        )
        assertTrue(xmlChain.hasDollarRawSegments)
        assertEquals(0, xmlChain.dollarRawCount)

        val bareSqlChain = RenderContract.project(
            preview(sql = "SELECT id FROM t WHERE name = 'x'", hasDollarRawSegments = false, dollarRawCount = 3),
        )
        assertFalse(bareSqlChain.hasDollarRawSegments)
        assertEquals(3, bareSqlChain.dollarRawCount)

        val json = RenderContract.toJson(bareSqlChain)
        assertTrue(json.contains("\"hasDollarRawSegments\":false"))
        assertTrue(json.contains("\"dollarRawCount\":3"))
    }

    // ------------------------------------------------------------------
    // 5. 分页
    // ------------------------------------------------------------------

    @Test
    fun `分页三件套_字面量与占位`() {
        val result = RenderContract.project(
            preview(
                sql = "SELECT id FROM sys_user\nLIMIT ?, ?",
                countSql = "SELECT COUNT(*) FROM (SELECT id FROM sys_user) TOTAL",
                paginationLimitLine = "LIMIT ?, ?",
                paginationLimitClause = LimitClause(
                    SqlValue.Placeholder("offset"),
                    SqlValue.Literal("10", "10"),
                ),
                paginationParamSources = listOf("offset", "pageSize"),
            ),
        )
        val pagination = result.pagination
        assertEquals("SELECT COUNT(*) FROM (SELECT id FROM sys_user) TOTAL", pagination?.countSql)
        assertEquals("LIMIT ?, ?", pagination?.limitLine)
        // 运行期值渲染成 ?，字面量取 raw
        assertEquals("?", pagination?.limitClause?.offset)
        assertEquals("10", pagination?.limitClause?.count)
        assertEquals(listOf("offset", "pageSize"), pagination?.paramSources)
        val json = RenderContract.toJson(result)
        assertTrue(json.contains("\"limitClause\":{\"offset\":\"?\",\"count\":\"10\"}"))
    }

    @Test
    fun `无分页时不出现pagination节点`() {
        val result = RenderContract.project(preview(sql = "SELECT 1"))
        assertNull(result.pagination)
        assertFalse(RenderContract.toJson(result).contains("\"pagination\""))
    }

    // ------------------------------------------------------------------
    // 6. finding kind 归一化 + 登记表一致
    // ------------------------------------------------------------------

    @Test
    fun `findingKind归一化_七种映射逐一钉住`() {
        assertEquals("missing_where", RenderContract.normalizeFindingKind("MISSING_WHERE"))
        assertEquals("unbounded_always_true", RenderContract.normalizeFindingKind("TAUTOLOGY"))
        assertEquals("unbounded_or_true", RenderContract.normalizeFindingKind("OR_TAUTOLOGY"))
        assertEquals("unbounded_like_wildcard", RenderContract.normalizeFindingKind("LIKE_WILDCARD"))
        assertEquals("unbounded_no_column", RenderContract.normalizeFindingKind("NO_COLUMN_REF"))
        assertEquals("unbounded_subquery_only", RenderContract.normalizeFindingKind("SUBQUERY"))
        assertEquals("unbounded_parse_failure", RenderContract.normalizeFindingKind("PARSE_FAILED"))
    }

    @Test
    fun `findingKind归一化_幂等且未登记项小写化`() {
        // 已是契约 id 的入参原样回来（幂等：投影器与使用方可以反复归一）
        RenderContract.FINDING_KIND_RULE_IDS.values.forEach { ruleId ->
            assertEquals(ruleId, RenderContract.normalizeFindingKind(ruleId))
        }
        // 未登记的新 kind 也得到稳定小写形态，不会把 UpperSnake 混进 ruleId 命名空间
        assertEquals("brand_new_kind", RenderContract.normalizeFindingKind("BRAND_NEW_KIND"))
    }

    @Test
    fun `登记表与代码映射一致集`() {
        val vocabulary = File("contracts/vocabulary.json")
        assertTrue("词汇表文件不在：${vocabulary.absolutePath}", vocabulary.isFile)
        val text = vocabulary.readText()
        // 逐条：代码表里的每个 (upperSnake → ruleId) 都必须在登记表里原样出现
        RenderContract.FINDING_KIND_RULE_IDS.forEach { (upperSnake, ruleId) ->
            assertTrue(
                "vocabulary.json 缺登记：$upperSnake → $ruleId",
                text.contains("\"upperSnake\": \"$upperSnake\"") || text.contains("\"upperSnake\":\"$upperSnake\""),
            )
            assertTrue("vocabulary.json 里 $upperSnake 的映射与代码不一致", text.contains("\"ruleId\": \"$ruleId\"") || text.contains("\"ruleId\":\"$ruleId\""))
            // 映射目标必须是被登记的 ruleId
            assertTrue("ruleId 未在 ruleIds 里登记：$ruleId", text.contains("{ \"id\": \"$ruleId\""))
        }
        // 误差兜底：登记表里出现的 upperSnake 不得多于代码表（防「登记了但代码不认」）
        val registered = Regex("\"upperSnake\"\\s*:\\s*\"([A-Z_]+)\"").findAll(text).map { it.groupValues[1] }.toSet()
        assertEquals(RenderContract.FINDING_KIND_RULE_IDS.keys, registered)
    }

    // ------------------------------------------------------------------
    // 7. 平台回调不进契约
    // ------------------------------------------------------------------

    @Test
    fun `平台回调不进契约且一次都不被调用`() {
        var callbackCalls = 0
        fun neverCalled(): Nothing {
            callbackCalls++
            throw AssertionError("投影器是纯数据投影，不许调用平台回调")
        }
        val result = RenderContract.project(
            preview(
                sql = "SELECT id FROM sys_user",
                rerender = { neverCalled() },
                statementTypeSwitch = { neverCalled() },
                retryWhenIndexReady = { neverCalled() },
                m2AwaitKey = "await-1",
            ),
        )
        val json = RenderContract.toJson(result)
        listOf("rerender", "statementTypeSwitch", "retryWhenIndexReady", "m2AwaitKey").forEach { banned ->
            assertFalse("平台回调/就绪键 $banned 不得进契约", json.contains(banned))
        }
        // 面板重渲染模型与宿主壳状态同样不进契约
        listOf("previewModel", "batchModel", "xmlModel", "historyEntryId", "originScopeKey", "paramTable").forEach { banned ->
            assertFalse("宿主壳字段 $banned 不得进契约", json.contains(banned))
        }
        assertEquals("投影器是纯数据投影，不许调用闭包", 0, callbackCalls)
    }

    @Test
    fun `同一个输入投影两次结果逐字节相同`() {
        val input = preview(
            sql = "SELECT 1",
            warning = "⚠ 说明",
            perfWarnings = listOf(PerfWarning("select_star", PerfSeverity.INFO, "perf.select_star")),
        )
        assertEquals(RenderContract.toContract(input), RenderContract.toContract(input))
    }

    @Test
    fun `JSON转义_引号反斜杠换行与中文`() {
        val result = RenderContract.project(
            preview(sql = "SELECT \"a\"\nFROM t -- 中文 \\ 路径"),
        )
        val json = RenderContract.toJson(result)
        assertTrue(json.contains("\\\"a\\\""))
        assertTrue(json.contains("\\n"))
        assertTrue(json.contains("\\\\ 路径"))
        assertTrue("中文原样 UTF-8，不做 \\u 转义", json.contains("中文"))
    }

    // ------------------------------------------------------------------
    // 8. schema 表达不了的不变量（集合等式 / 字段在场）
    // ------------------------------------------------------------------

    @Test
    fun `不变量_样本集合等式与字段在场`() {
        val samples = linkedMapOf(
            "exact" to preview(
                sql = "SELECT id FROM sys_user WHERE id = ?",
                compactSql = "SELECT id FROM sys_user WHERE id = ?",
                tableName = "sys_user",
                wrapperType = WrapperType.LAMBDA_QUERY,
                renderedDialect = DialectRegistry.INSTANCE.byName("MySQL"),
                perfWarnings = listOf(
                    PerfWarning("select_star", PerfSeverity.INFO, "perf.select_star", listOf("sys_user"), 1),
                ),
            ),
            "partial" to preview(
                sql = "SELECT id FROM sys_user WHERE status = ?",
                unresolvedParams = listOf("status"),
                paramHints = listOf(ParamHint(true)),
                warning = "⚠ 预览未完整还原",
                hasDollarRawSegments = true,
                dollarRawCount = 2,
                paginationLimitLine = "LIMIT ?, ?",
                paginationParamSources = listOf("pageSize"),
                renderedDialect = DialectRegistry.INSTANCE.byName("MySQL"),
                dialectDecision = DialectDecisionEngine.Decision(
                    DialectDecisionEngine.Status.RESOLVED,
                    "MySQL",
                    DialectDecisionEngine.Confidence.STRONG,
                    DialectDecisionEngine.Source.BOUND_DATASOURCE,
                    listOf("ds-1"),
                    listOf(
                        DialectDecisionEngine.Source.BOUND_DATASOURCE,
                        DialectDecisionEngine.Source.CAPTURED_URL,
                    ),
                    null,
                ),
            ),
            "unresolved" to preview(
                sql = "",
                warning = "OGNL 求值失败：`status != null`",
                unresolvedParams = listOf("status"),
            ),
        )

        val outDir = File("build/render-result-samples")
        outDir.mkdirs()
        samples.forEach { (name, input) ->
            val contract = RenderContract.project(input)
            val json = RenderContract.toJson(contract)
            // 落盘供 python jsonschema 校验（幂等；文件名即场景名）
            File(outDir, "$name.json").writeText(json)

            // 不变量 1：unresolved ⇒ sql 为 null
            if (contract.renderConfidence == RenderContract.UNRESOLVED) {
                assertNull("$name: unresolved 必须无 sql", contract.sql)
                assertTrue("$name: unresolved 的 JSON 必须是 \"sql\":null", json.contains("\"sql\":null"))
            } else {
                assertTrue("$name: 非 unresolved 必须有非空 sql", !contract.sql.isNullOrBlank())
                assertTrue("$name: JSON 里 sql 必须是字符串", json.contains("\"sql\":\""))
            }
            // 不变量 2/3：ok 与 error 互斥且一致
            assertEquals("$name: ok ⇔ 有 sql", contract.sql != null, contract.ok)
            assertEquals("$name: error 只在 ok:false 时出现", !contract.ok, contract.error != null)
            assertTrue("$name: ok 必须显式在场", json.contains("\"ok\":"))
            // 派生字段集合等式：messageKeys == warnings.messageKey 去重
            assertEquals(
                "$name: messageKeys 必须等于 warnings 的 messageKey 去重",
                contract.warnings.map { it.messageKey }.distinct(),
                contract.messageKeys,
            )
            assertTrue("$name: 两个轴恒在场（可为 null）", json.contains("\"dialectConfidence\":"))
            // 数组永不写 null
            listOf("\"params\":null", "\"warnings\":null", "\"notes\":null", "\"messageKeys\":null").forEach { bad ->
                assertFalse("$name: 数组不得写成 null（$bad）", json.contains(bad))
            }
        }
        assertEquals(3, outDir.listFiles { file -> file.extension == "json" }?.size)
    }

    @Test
    fun `投影器零平台依赖_源码里没有intellij与第三方JSON`() {
        val source = File("src/main/java/cn/song/mybatisplus/visualizer/contract/RenderContract.java")
        assertTrue("投影器源文件不在：${source.absolutePath}", source.isFile)
        val text = source.readText()
        // 纯逻辑纪律：一旦有人引平台类型或 JSON 库，「可在 headless 直测 / 移植仓可移植」两个前提同时失效
        listOf(
            "import com.intellij",
            "import org.json",
            "import com.google.gson",
            "import kotlinx.serialization",
        ).forEach { banned -> assertFalse("RenderContract.java 不得含 $banned", text.contains(banned)) }
        // 平台类的裸引用（不是 import 而是全限定名调用）也不许——注释里提到 `com.intellij.*` 是说明，不算
        val code = text.lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") || it.trimStart().startsWith("//") }
        assertFalse("代码行里不得出现 com.intellij", code.any { it.contains("com.intellij") })
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 只带本次断言用得到的字段；其余一律默认（默认值即「该链不产出该字段」）。 */
    private fun preview(
        sql: String,
        compactSql: String = sql.replace('\n', ' '),
        unresolvedParams: List<String> = emptyList(),
        paramHints: List<ParamHint> = emptyList(),
        paramTable: String? = null,
        wrapperType: WrapperType? = null,
        tableName: String? = null,
        warning: String? = null,
        informationalWarning: Boolean = false,
        perfWarnings: List<PerfWarning>? = null,
        hasDollarRawSegments: Boolean = false,
        dollarRawCount: Int = 0,
        countSql: String? = null,
        paginationLimitLine: String? = null,
        paginationLimitClause: LimitClause? = null,
        paginationParamSources: List<String> = emptyList(),
        renderedDialect: Dialect? = null,
        dialectDecision: DialectDecisionEngine.Decision? = null,
        rerender: ((PreviewRerenderInput) -> PreviewResult)? = null,
        statementTypeSwitch: ((ConsumptionKind) -> PreviewResult?)? = null,
        retryWhenIndexReady: (() -> PreviewResult?)? = null,
        m2AwaitKey: String? = null,
    ): PreviewResult = PreviewResult(
        sql,                        // 1  sql
        compactSql,                 // 2  compactSql
        unresolvedParams,           // 3  unresolvedParams
        paramTable,                 // 4  paramTable
        wrapperType,                // 5  wrapperType
        tableName,                  // 6  tableName
        warning,                    // 7  warning
        emptyList(),                // 8  columns
        emptyMap(),                 // 9  columnComments
        null,                       // 10 tableComment
        null,                       // 11 previewModel
        paramHints,                 // 12 paramHints
        emptyList(),                // 13 candidateTables
        null,                       // 14 batchModel
        null,                       // 15 xmlModel
        emptyMap(),                 // 16 initialParamValues
        perfWarnings,               // 17 perfWarnings
        null,                       // 18 fillClauses
        null,                       // 19 previousSql
        null,                       // 20 pagesColumns
        emptyMap(),                 // 21 namedParamHints
        null,                       // 22 stackDigest
        null,                       // 23 threadName
        hasDollarRawSegments,       // 24 hasDollarRawSegments
        countSql,                   // 25 countSql
        paginationLimitLine,        // 26 paginationLimitLine
        emptyList(),                // 27 placeholderParamNames
        emptySet(),                 // 28 duplicateParamNames
        null,                       // 29 diagramStatement
        null,                       // 30 historyFingerprintSeed
        paginationParamSources,     // 31 paginationParamSources
        renderedDialect,            // 32 renderedDialect
        dialectDecision,            // 33 dialectDecision
        null,                       // 34 historyEntryId
        null,                       // 35 actualSql
        null,                       // 36 sourceLanguage
        null,                       // 37 originalSql
        emptyList(),                // 38 degradations
        emptyList(),                // 39 runtimeSlots
        // 平台回调：逐字按 PreviewResult 的类型声明构造（投影器必须一个都不读）
        retryWhenIndexReady,        // 40 retryWhenIndexReady
        m2AwaitKey,                 // 41 m2AwaitKey
        informationalWarning,       // 42 informationalWarning
        null,                       // 43 ibatisParamModel
        rerender,                   // 44 rerender
        null,                       // 45 decidingConsumption
        emptyList(),                // 46 otherConsumptions
        emptyList(),                // 47 statementTypeOptions
        statementTypeSwitch,        // 48 statementTypeSwitch
        dollarRawCount,             // 49 dollarRawCount
        emptyList(),                // 50 missingFragmentIds
        paginationLimitClause,      // 51 paginationLimitClause
        null,                       // 52 ewFragmentSource
        null,                       // 53 entityOrigin
    )

    private companion object {
        /** `ParamHint.likePosition` 需要一个真实值（只用于「非空即 like 提示」的断言）。 */
        val LIKE_HINT: LikePosition = LikePosition.ANYWHERE
    }
}
