package cn.song.mybatisplus.visualizer.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * 工具级信封单测（T-McpEnvelope / D3）：**走真实出口**（[McpToolsetSupport.audit]）而不是直调
 * 纯函数，钉住「11 个既有工具 + 第 12 个 [SqlVisualizerIndexStatsTool] 都出信封」这条接线。
 *
 * 为什么这些用例能在普通 JUnit 里跑：被选中的工具体在无项目上下文时**同步完成/同步失败**
 * （check_sql 纯逻辑、rollback_plan 纯逻辑、index_stats 直接拒绝、以及禁用门控在 audit 入口
 * 就拦），不产生真实挂起点——故 `startCoroutine` 手动驱动即可（形态照抄 McpToolGateTest；
 * 需要项目/PSI/数据源的工具只能真机覆盖，本类不假装覆盖）。
 *
 * 反向验证（做过）：把任一工具 audit 块里的 `McpEnvelope.exact/partial` 拆回裸 `String`
 * → 编译即红（audit 的块类型是 [McpEnvelope.ToolResult]），本类的源码扫描用例同时点名文件。
 */
class McpToolEnvelopeTest {

    // ---- 第 12 个工具：诚实 unsupported（D3） ----------------------------------------

    @Test
    fun `第12工具_index_stats返回unsupported失败信封`() {
        val envelope = drive { SqlVisualizerIndexStatsTool().sqlv_index_stats() }
        assertEquals(
            "{\"ok\":false,\"confidence\":\"unresolved\",\"error\":{\"code\":\"unsupported\"," +
                "\"messageKey\":\"mcp.error.unsupported\",\"detail\":\"only available in the OpenIDEA port\"," +
                "\"aliases\":[\"UNSUPPORTED\"]}}",
            envelope,
        )
    }

    @Test
    fun `第12工具_已登记进三触点清单`() {
        assertTrue("工具名清单漏登", McpToolGate.TOOL_NAMES.contains("sqlv_index_stats"))
        assertTrue(
            "动态注册器清单漏登",
            McpToolsetDynamicRegistrar.TOOL_CLASSES.contains(SqlVisualizerIndexStatsTool::class.java),
        )
        // 描述键（设置页灰字）双语在场由 McpToolGateTest 按 TOOL_NAMES 全量对账，此处只钉派生键
        assertEquals("settings.mcp.tool.desc.indexstats", McpToolsetSupport.toolDescKey("sqlv_index_stats"))
    }

    // ---- 既有工具：成功信封 + data.text 逐字 -----------------------------------------

    @Test
    fun `check_sql_成功信封且data_text与纯函数输出逐字相同`() {
        val sql = "SELECT * FROM t_user WHERE name = '张三'"
        val expectedText = SqlVisualizerCheckSqlTool().checkSql(sql)
        val envelope = drive { SqlVisualizerCheckSqlTool().sqlv_check_sql(sql) }
        assertTrue("应是成功信封：$envelope", envelope.startsWith("{\"ok\":true,"))
        assertTrue("无告警信号应 exact：$envelope", envelope.contains("\"confidence\":\"exact\""))
        assertEquals("data.text 必须与改造前逐字相同", expectedText, dataText(envelope))
    }

    @Test
    fun `rollback_plan_无主键UPDATE带warnings_置信度partial`() {
        val sql = "UPDATE t_user SET name = 'x' WHERE id = 1"
        val expectedText = SqlVisualizerRollbackPlanTool().rollbackPlan(sql, "")
        val envelope = drive { SqlVisualizerRollbackPlanTool().sqlv_rollback_plan(sql, "") }
        assertTrue("UNABLE 形态确实带 warnings 段（前提）", expectedText.contains("\nwarnings:\n"))
        assertTrue("有未推导信号 ⇒ partial，不得升格 exact：$envelope", envelope.contains("\"confidence\":\"partial\""))
        assertEquals(expectedText, dataText(envelope))
    }

    @Test
    fun `rollback_plan_主键可推导_置信度exact`() {
        val envelope = drive {
            SqlVisualizerRollbackPlanTool().sqlv_rollback_plan("INSERT INTO t_user (id, name) VALUES (1, 'Tom')", "id")
        }
        assertTrue("可完整推导 ⇒ exact：$envelope", envelope.contains("\"confidence\":\"exact\""))
    }

    /** T-Alma P0-3（上游 `toolResultCleaner.ts:297-316`：INCOMPLETE MODEL-VISIBLE OUTPUT; no complete-read claim）：
     *  `raw.truncated=true` 时正文带 `[TRUNCATED]`，信封必须 `partial`、不得升格 `exact`；`data.text` 逐字不变。 */
    @Test
    fun `explain_截断即partial_未截断exact且data_text逐字不变`() {
        val tool = SqlVisualizerExplainTool()
        val raw = McpExplainFormatter.RawResult(
            headers = listOf("id", "plan"),
            rows = listOf(listOf("1", "SIMPLE")),
            truncated = true,
        )
        val text = tool.renderExplainResponse(raw, SqlVisualizerExplainTool.ExplainRenderTarget("MySQL", 200))
        assertTrue("截断路径正文须含 [TRUNCATED]（前提）", text.contains("[TRUNCATED]"))

        val envelope = McpEnvelope.success(tool.explainEnvelope(raw, text, "MySQL"))
        assertTrue(
            "raw.truncated=true ⇒ confidence=partial，不得声称完整：$envelope",
            envelope.contains("\"confidence\":\"partial\""),
        )
        assertEquals(text, dataText(envelope))
        assertTrue("方言字段须保留", envelope.contains("\"dialect\":\"MySQL\""))

        val complete = McpEnvelope.success(tool.explainEnvelope(raw.copy(truncated = false), text, "MySQL"))
        assertTrue("未截断且无降级信号 ⇒ exact：$complete", complete.contains("\"confidence\":\"exact\""))
        assertEquals(text, dataText(complete))
    }

    /** 接线守卫：真实出口必须把 [McpExplainFormatter.RawResult.truncated] 喂给上面的判定，
     *  只钉纯函数而不钉接线会出现「实现有、出口漏」的空绿。 */
    @Test
    fun `explain_工具出口确实按raw_truncated选partial`() {
        val source = File(repoRoot(), "src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/SqlVisualizerExplainTool.kt")
            .readText()
        assertTrue("出口应调用截断置信度判定", source.contains("explainEnvelope(raw, text, target.dialectName)"))
        assertTrue("判定内核应按 truncated 选 partial/exact", source.contains("if (raw.truncated) McpEnvelope.partial("))
        assertTrue("判定内核应有 exact 分支", source.contains("else McpEnvelope.exact("))
    }

    @Test
    fun `check_sql_预期拒绝返回失败信封_code与别名对齐`() {
        val envelope = drive { SqlVisualizerCheckSqlTool().sqlv_check_sql("   ") }
        assertEquals(
            "{\"ok\":false,\"confidence\":\"unresolved\",\"error\":{\"code\":\"invalid_arguments\"," +
                "\"messageKey\":\"mcp.error.invalid_arguments\",\"detail\":\"sql is empty.\"," +
                "\"aliases\":[\"INVALID_ARGUMENT\"]}}",
            envelope,
        )
    }

    // ---- 接线守卫：12 个工具源码都必须经 McpEnvelope 出结果 ---------------------------

    @Test
    fun `十二个工具源码都经McpEnvelope出结果`() {
        val dir = File(repoRoot(), "src/main/kotlin/cn/song/mybatisplus/visualizer/mcp")
        val missing = McpToolsetDynamicRegistrar.TOOL_CLASSES
            .filterNot { toolClass ->
                val source = File(dir, toolClass.simpleName + ".kt").readText()
                // 成功结果经 McpEnvelope.exact/partial 收口；第 12 个工具是**诚实拒绝**形态，
                // 它只经 audit 的失败出口（码 UNSUPPORTED → unsupported 信封），源码里没有成功信封调用
                source.contains("McpEnvelope.") ||
                    (toolClass == SqlVisualizerIndexStatsTool::class.java &&
                        source.contains("McpToolErrors.UNSUPPORTED"))
            }
            .map { it.simpleName }
        assertTrue("以下工具没有走统一信封（散装返回旧文本）：$missing", missing.isEmpty())
        assertEquals("三触点清单条数（11 既有 + 第 12 个 index_stats）", 12, McpToolsetDynamicRegistrar.TOOL_CLASSES.size)
        assertEquals("门控清单条数", 12, McpToolGate.TOOL_NAMES.size)
    }

    // ---- helpers ------------------------------------------------------------------

    /** 同步驱动（被选工具体无真实挂起点；真有挂起则这是一条失败用例，不是静默通过）。 */
    private fun drive(call: suspend () -> String): String {
        var outcome: Result<String>? = null
        call.startCoroutine(object : Continuation<String> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<String>) { outcome = result }
        })
        return (outcome ?: error("该用例选中的工具体不应挂起")).getOrThrow()
    }

    private fun dataText(json: String): String {
        val marker = "\"text\":\""
        val start = json.lastIndexOf(marker)
        assertTrue("信封里必须有 data.text：$json", start >= 0)
        val out = StringBuilder()
        var i = start + marker.length
        while (i < json.length) {
            val ch = json[i]
            when (ch) {
                '"' -> return out.toString()
                '\\' -> {
                    i++
                    when (val esc = json[i]) {
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> {
                            out.append(json.substring(i + 1, i + 5).toInt(16).toChar())
                            i += 4
                        }
                        else -> out.append(esc)
                    }
                }
                else -> out.append(ch)
            }
            i++
        }
        error("data.text 未闭合：$json")
    }

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }
}
