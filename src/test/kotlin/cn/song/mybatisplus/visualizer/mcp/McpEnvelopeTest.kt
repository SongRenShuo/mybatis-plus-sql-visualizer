package cn.song.mybatisplus.visualizer.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/**
 * MCP 信封纯逻辑单测（T-McpEnvelope / D3 = ①立即双端统一；调研报告 §5.3、§4.7、§8.2 D3）。
 *
 * 钉住的四件事（缺一件就是空绿）：
 *  1. **形状**：成功 `{"ok":true,"confidence":…,"data":{…,"text":…}}`（camelCase、`data.text` 恒在最后）；
 *     失败 `{"ok":false,"confidence":"unresolved","error":{code,messageKey,detail,aliases}}` 且**无 data**。
 *  2. **旧文本逐字**：`data.text` 是改造前的返回文本，JSON 转义可逆（引号/换行/制表/控制字符逐一钉住）。
 *  3. **错误码映射**：旧大写码逐条 → 契约小写码 + `mcp.error.*` 消息键 + `aliases` 装旧码；
 *     未知码落 `unknown_tool`、无码文本落 `invalid_arguments`（两个兜底都测，防止自由发挥）。
 *  4. **confidence 规则**：失败恒 `unresolved`；`partial` 不得当 `exact`（[McpEnvelope.ToolResult]
 *     只降不升、非法值直接拒绝）；i18n 消息键中英双语在场。
 */
class McpEnvelopeTest {

    // ---- 1. 形状 -------------------------------------------------------------------

    @Test
    fun `成功信封_shape_data_text在最后`() {
        val json = McpEnvelope.success(
            McpEnvelope.exact("hello", linkedMapOf("sql" to "SELECT 1", "warnings" to listOf("w1"))),
        )
        assertEquals(
            "{\"ok\":true,\"confidence\":\"exact\",\"data\":{\"sql\":\"SELECT 1\",\"warnings\":[\"w1\"]," +
                "\"text\":\"hello\"}}",
            json,
        )
    }

    @Test
    fun `成功信封_无结构化字段时只剩data_text`() {
        assertEquals(
            "{\"ok\":true,\"confidence\":\"partial\",\"data\":{\"text\":\"t\"}}",
            McpEnvelope.success(McpEnvelope.partial("t")),
        )
    }

    @Test
    fun `data里的null值被略过而不是写成null`() {
        // §4.7 第 4 条：可选字段缺省不写 null（消除 perfWarnings: List? 那类二义）
        val json = McpEnvelope.success(McpEnvelope.exact("t", mapOf("sql" to null, "table" to "t_user")))
        assertEquals("{\"ok\":true,\"confidence\":\"exact\",\"data\":{\"table\":\"t_user\",\"text\":\"t\"}}", json)
    }

    @Test
    fun `失败信封_shape_恒unresolved且无data`() {
        val json = McpEnvelope.failure(McpToolErrors.READ_ONLY, "not a select")
        assertEquals(
            "{\"ok\":false,\"confidence\":\"unresolved\",\"error\":{\"code\":\"read_only\"," +
                "\"messageKey\":\"mcp.error.read_only\",\"detail\":\"not a select\"," +
                "\"aliases\":[\"MCP_READ_ONLY\"]}}",
            json,
        )
        assertFalse("失败信封不得带 data", json.contains("\"data\""))
    }

    // ---- 2. 旧返回文本逐字（JSON 转义可逆） -----------------------------------------

    @Test
    fun `data_text逐字_引号换行制表与控制字符转义`() {
        val text = "line1 \"q\" \\ slash\n\ttab\rcr\u0001ctrl"
        val json = McpEnvelope.success(McpEnvelope.exact(text))
        // 期望值逐字符手写（不调用被测的转义函数）：这就是「逐字相同」的机器读数
        assertEquals(
            "{\"ok\":true,\"confidence\":\"exact\",\"data\":{\"text\":" +
                "\"line1 \\\"q\\\" \\\\ slash\\n\\ttab\\rcr\\u0001ctrl\"}}",
            json,
        )
        assertEquals("解码后必须与旧文本逐字相同", text, decodeDataText(json))
    }

    @Test
    fun `data_text逐字_中文与多行SQL原样保留`() {
        val text = "SELECT * FROM t_user\nWHERE name = '张三' -- 备注"
        assertEquals(text, decodeDataText(McpEnvelope.success(McpEnvelope.exact(text))))
    }

    // ---- 3. 错误码映射 -------------------------------------------------------------

    @Test
    fun `十一个旧大写码逐条映射到小写码与消息键`() {
        val expected = mapOf(
            "MCP_READ_ONLY" to "read_only",
            "SQL_BLOCKED" to "sql_blocked",
            "INVALID_ARGUMENT" to "invalid_arguments",
            "DATASOURCE_NOT_FOUND" to "datasource_not_found",
            "DATASOURCE_UNREACHABLE" to "datasource_unreachable",
            "SCHEMA_NOT_AVAILABLE" to "schema_not_available",
            "DIALECT_UNSUPPORTED" to "dialect_unsupported",
            "SOURCE_NOT_FOUND" to "source_not_found",
            "TOOL_DISABLED" to "tool_disabled",
            "PROJECT_NOT_READY" to "project_not_ready",
            "UNSUPPORTED" to "unsupported",
        )
        assertEquals("码表条数（McpToolErrors 常量 11 条）", expected.size, McpEnvelope.CODE_TABLE.size)
        expected.forEach { (legacy, contract) ->
            val spec = McpEnvelope.errorCodeOf(legacy)
            assertEquals("$legacy → 小写码", contract, spec.code)
            assertEquals("$legacy → 消息键", "mcp.error.$contract", spec.messageKey)
            assertEquals("$legacy → 别名", listOf(legacy), spec.aliases)
            assertTrue("契约码必须是小写下划线形态：${spec.code}", Regex("[a-z][a-z0-9_]*").matches(spec.code))
        }
    }

    @Test
    fun `未登记的大写码落unknown_tool兜底`() {
        val spec = McpEnvelope.errorCodeOf("SOME_UNREGISTERED_CODE")
        assertEquals("unknown_tool", spec.code)
        assertEquals("mcp.error.unknown_tool", spec.messageKey)
        assertEquals("原码必须进别名（不丢证据）", listOf("SOME_UNREGISTERED_CODE"), spec.aliases)
    }

    @Test
    fun `无CODE前缀的文本落invalid_arguments兜底`() {
        val json = McpEnvelope.failureFromText("something went wrong")
        assertTrue(json, json.contains("\"code\":\"invalid_arguments\""))
        assertTrue(json, json.contains("\"messageKey\":\"mcp.error.invalid_arguments\""))
        assertTrue(json, json.contains("\"detail\":\"something went wrong\""))
        assertTrue("没有旧码就没有别名", json.contains("\"aliases\":[]"))
    }

    @Test
    fun `failureFromText除去CODE前缀只留原因且保留换行`() {
        val json = McpEnvelope.failureFromText(
            McpToolErrors.code(McpToolErrors.DATASOURCE_UNREACHABLE, "EXPLAIN failed: ERROR: x\nerrorPosition: line 3"),
        )
        assertTrue(json, json.contains("\"code\":\"datasource_unreachable\""))
        assertTrue(json, json.contains("\"detail\":\"EXPLAIN failed: ERROR: x\\nerrorPosition: line 3\""))
    }

    @Test
    fun `failureOrNull只收业务性拒绝_程序错误照旧抛出`() {
        val expected = McpEnvelope.failureOrNull(SqlvExpectedToolException(McpToolErrors.code(McpToolErrors.SQL_BLOCKED, "no")))
        assertTrue("预期拒绝应转失败信封：$expected", expected!!.contains("\"code\":\"sql_blocked\""))
        assertNull("非业务异常不得被信封吞掉（平台记 Internal error）", McpEnvelope.failureOrNull(IllegalStateException("boom")))
    }

    // ---- 4. confidence 规则 ---------------------------------------------------------

    @Test
    fun `confidence_失败恒unresolved_partial不升格exact`() {
        assertTrue(McpEnvelope.failure(McpToolErrors.INVALID_ARGUMENT, "x").contains("\"confidence\":\"unresolved\""))
        assertEquals(McpEnvelope.EXACT, McpEnvelope.exact("t").confidence)
        assertEquals(McpEnvelope.PARTIAL, McpEnvelope.partial("t").confidence)
        assertEquals(McpEnvelope.UNRESOLVED, McpEnvelope.unresolved("t").confidence)
        // 信封装配不按文本内容猜置信度：partial 输入原样输出（只降不升）
        assertTrue(McpEnvelope.success(McpEnvelope.partial("warnings: x")).contains("\"confidence\":\"partial\""))
    }

    @Test
    fun `confidence_非法值直接拒绝构造`() {
        val error = runCatching { McpEnvelope.ToolResult("t", confidence = "EXACT") }.exceptionOrNull()
        assertTrue("大小写/未登记值都不得混进契约", error is IllegalArgumentException)
        assertTrue(McpEnvelope.CONFIDENCES.containsAll(listOf("exact", "partial", "unresolved")))
    }

    // ---- i18n 消息键（中英双语横幅约定：两份 properties 都要有） ----------------------

    @Test
    fun `每个消息键在中英两份bundle里都在场且不相同`() {
        val en = bundle("MpSqlVisualizerBundle.properties")
        val zh = bundle("MpSqlVisualizerBundle_zh.properties")
        McpEnvelope.CODE_TABLE.values.forEach { spec ->
            val enText = en.getProperty(spec.messageKey)
            val zhText = zh.getProperty(spec.messageKey)
            assertTrue("英文 bundle 缺键 ${spec.messageKey}", !enText.isNullOrBlank())
            assertTrue("中文 bundle 缺键 ${spec.messageKey}", !zhText.isNullOrBlank())
            assertFalse("键 ${spec.messageKey} 双语未铺（两侧文案相同）", enText == zhText)
        }
        // 两个兜底也有键
        listOf(McpEnvelope.unknownCode("X").messageKey, McpEnvelope.NO_CODE.messageKey).forEach { key ->
            assertTrue("兜底键 $key 英文在场", !en.getProperty(key).isNullOrBlank())
            assertTrue("兜底键 $key 中文在场", !zh.getProperty(key).isNullOrBlank())
        }
    }

    /** 直接读源树文件（不依赖测试 classpath 里 resources 的装配形态）。 */
    private fun bundle(resource: String): Properties = Properties().apply {
        File(repoRoot(), "src/main/resources/messages/$resource").bufferedReader(Charsets.UTF_8).use { load(it) }
    }

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (File(dir, "src/main/kotlin").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("未定位到仓库根（src/main/kotlin 不存在于 user.dir 及上层）: ${System.getProperty("user.dir")}")
    }

    // ---- 极简 JSON 取键（只服务「data.text 逐字」断言，避免为测试引第三方解析器） --------

    private fun decodeDataText(json: String): String {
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
}
