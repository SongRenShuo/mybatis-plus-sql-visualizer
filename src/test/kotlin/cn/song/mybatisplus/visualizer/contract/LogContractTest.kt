package cn.song.mybatisplus.visualizer.contract

import cn.song.mybatisplus.visualizer.log.CaptureProvenance
import cn.song.mybatisplus.visualizer.log.DurationKind
import cn.song.mybatisplus.visualizer.log.LogSqlEntry
import cn.song.mybatisplus.visualizer.log.LogSqlParam
import cn.song.mybatisplus.visualizer.log.SqlSource
import cn.song.mybatisplus.visualizer.log.StatementType
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * U2 日志契约适配器（`LogContract`）的定向单测：字段投影 / 枚举映射 / params 类型标注 /
 * 缺省值 / camelCase 键名 / 不变量 / 无平台类型泄漏 / 与 schema 的键集对账。
 *
 * 断言对象是**契约形状**（`contracts/log-entry.schema.json`），不是任何一侧的现状：契约是归一化
 * 形状，两侧各自的映射表见 `contracts/README.md` §5.1。
 */
class LogContractTest {

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 最小条目（只有必填三件），其余走 `LogSqlEntry` 的缺省值。 */
    private fun minimalEntry(
        rawSql: String = "SELECT ?",
        restoredSql: String = "SELECT 1",
        params: List<LogSqlParam> = listOf(LogSqlParam("1", "Integer")),
    ) = LogSqlEntry(rawSql, restoredSql, params)

    /** 全字段条目（覆盖每一个进契约的原版字段）。 */
    private fun fullEntry() = LogSqlEntry(
        "SELECT * FROM t WHERE a = ? AND b = ?",                  // rawSql
        "SELECT * FROM t WHERE a = 1 AND b = 'x'",                // restoredSql
        listOf(LogSqlParam("1", "Long"), LogSqlParam("x", null)), // params
        1000L,                                                    // timestamp
        2000L,                                                    // logTimestamp
        null,                                                     // summary（null → 构造器现算）
        SqlSource.MYBATIS,                                        // source
        12L,                                                      // executionTimeMs
        "src/main/java/com/example/mapper/UserMapper.java",       // sourceFile
        42,                                                       // sourceLine
        listOf("a/Biz.java" to 7, "a/Framework.java" to 9),       // sourceCandidates
        listOf("a.Biz"),                                          // candidateClasses
        "a.Biz#run:7 ← a.Framework#call:9",                       // stackDigest
        "nio-8080-exec-1",                                        // threadName
        7L,                                                       // sequenceNumber
        "com.example.mapper.UserMapper.selectById",               // mapperStatement
        null,                                                     // errorText
        "trace-1",                                                // requestTag
        3L,                                                       // updateCount
        "MySQL · shop@localhost:3306",                            // databaseName
        "MySQL",                                                  // dialectName
        "SELECT * FROM t_0 WHERE a = 1 AND b = 'x'",              // actualSql
        CaptureProvenance.AGENT,                                  // captureProvenance
        DurationKind.EXECUTION,                                   // durationKind
        listOf("run"),                                            // candidateMethods
        true,                                                     // sourceFrameFallback
        true,                                                     // sourceFrameJarOnly
        "localhost:3306",                                         // networkEndpoint
        null,                                                     // launchModuleName
        null,                                                     // launchMainClass
    )

    private fun jsonOf(entry: LogSqlEntry) = JsonParser.parseString(LogContract.toContract(entry)).asJsonObject

    // ------------------------------------------------------------------
    // 枚举映射
    // ------------------------------------------------------------------

    @Test
    fun testFamily映射_原版SqlSource全值收敛到契约枚举() {
        assertEquals("mybatis", LogContract.familyOf(SqlSource.MYBATIS))
        assertEquals("ibatis", LogContract.familyOf(SqlSource.IBATIS))
        assertEquals("hibernate", LogContract.familyOf(SqlSource.HIBERNATE))
        assertEquals("jdbc_template", LogContract.familyOf(SqlSource.JDBC))
        assertEquals("sharding", LogContract.familyOf(SqlSource.SHARDINGSPHERE))
        // AGENT / MCP 是「通道」不是「日志族」→ unknown（通道走 captureProvenance）
        assertEquals("unknown", LogContract.familyOf(SqlSource.AGENT))
        assertEquals("unknown", LogContract.familyOf(SqlSource.MCP))
        assertEquals("unknown", LogContract.familyOf(SqlSource.UNKNOWN))
        // 映射面必须覆盖枚举全部取值，且结果全部落在契约枚举里（新增值而不补映射会让编译红）
        val contractFamilies = setOf(
            "mybatis", "ibatis", "hibernate", "jdbc_template", "p6spy", "sharding", "unknown",
        )
        for (value in SqlSource.values()) {
            assertTrue(
                "映射结果不在契约枚举内: $value → ${LogContract.familyOf(value)}",
                contractFamilies.contains(LogContract.familyOf(value)),
            )
        }
    }

    @Test
    fun testClass映射_CREATE与DROP合为ddl() {
        assertEquals("select", LogContract.classOf(StatementType.SELECT))
        assertEquals("insert", LogContract.classOf(StatementType.INSERT))
        assertEquals("update", LogContract.classOf(StatementType.UPDATE))
        assertEquals("delete", LogContract.classOf(StatementType.DELETE))
        assertEquals("ddl", LogContract.classOf(StatementType.CREATE))
        assertEquals("ddl", LogContract.classOf(StatementType.DROP))
        assertEquals("other", LogContract.classOf(StatementType.OTHER))
    }

    @Test
    fun test通道映射_captureProvenance与durationKind() {
        assertEquals("agent", LogContract.captureProvenanceOf(CaptureProvenance.AGENT))
        assertEquals("console_ep", LogContract.captureProvenanceOf(CaptureProvenance.CONSOLE_EP))
        assertEquals("console_bridge", LogContract.captureProvenanceOf(CaptureProvenance.CONSOLE_BRIDGE))
        assertEquals("merged", LogContract.captureProvenanceOf(CaptureProvenance.MERGED))
        assertEquals("unknown", LogContract.captureProvenanceOf(CaptureProvenance.UNKNOWN))
        assertEquals("execution", LogContract.durationKindOf(DurationKind.EXECUTION))
        assertEquals("approximate", LogContract.durationKindOf(DurationKind.APPROXIMATE))
    }

    // ------------------------------------------------------------------
    // params
    // ------------------------------------------------------------------

    @Test
    fun testParams保留类型标注_无标注出null且两键恒存在() {
        val fields = LogContract.toContractFields(fullEntry())
        @Suppress("UNCHECKED_CAST")
        val params = fields["params"] as List<Map<String, Any?>>
        assertEquals(2, params.size)
        assertEquals("1", params[0]["value"])
        assertEquals("Long", params[0]["type"])
        assertEquals("x", params[1]["value"])
        assertNull("无类型标注 → null（不猜）", params[1]["type"])
        // 两键恒存在（null 是「不知道」，不是「没这个键」）
        assertTrue(params[0].containsKey("value"))
        assertTrue(params[0].containsKey("type"))
        assertTrue(params[1].containsKey("type"))

        // 原版 LogSqlParam(value=null) = SQL null 字面量 → value 出 null
        val nullParam = LogContract.paramsOf(
            LogSqlEntry("SELECT ?", "SELECT 1", listOf(LogSqlParam(null, null))),
        )
        assertEquals(1, nullParam.size)
        assertNull(nullParam[0].value)
        assertNull(nullParam[0].type)
    }

    @Test
    fun test缺省数组序列化为方括号而不是null() {
        val entry = LogSqlEntry("SELECT 1", "SELECT 1", emptyList())
        val json = LogContract.toContract(entry)
        assertTrue("params 缺省必须是 []", json.contains("\"params\":[]"))
        assertTrue("sourceCandidates 缺省必须是 []", json.contains("\"sourceCandidates\":[]"))
        assertTrue("messageKeys 缺省必须是 []", json.contains("\"messageKeys\":[]"))
        assertFalse("不许出现 null 数组", json.contains("\"params\":null"))

        val obj = JsonParser.parseString(json).asJsonObject
        assertEquals(0, obj.getAsJsonArray("params").size())
        assertEquals(0, obj.getAsJsonArray("sourceCandidates").size())
        assertEquals(0, obj.getAsJsonArray("messageKeys").size())
    }

    // ------------------------------------------------------------------
    // 字段投影
    // ------------------------------------------------------------------

    @Test
    fun test核心字段投影_原版字段名映射到契约键() {
        val fields = LogContract.toContractFields(fullEntry())

        assertEquals("SELECT * FROM t WHERE a = 1 AND b = 'x'", fields["sql"])   // restoredSql → sql
        assertEquals("SELECT * FROM t WHERE a = ? AND b = ?", fields["rawSql"])
        assertEquals("mybatis", fields["family"])                                // source → family
        assertEquals(7L, fields["lineNo"])                                       // sequenceNumber → lineNo
        assertEquals(2000L, fields["timestampMs"])                               // logTimestamp 优先
        assertEquals(12L, fields["durationMs"])                                  // executionTimeMs → durationMs
        assertEquals("execution", fields["durationKind"])
        assertEquals("select", fields["class"])
        assertEquals(3L, fields["affectedRows"])                                 // updateCount → affectedRows
        assertNull("原版无「返回行数」概念", fields["resultRows"])                 // resultRows 恒 null
        assertEquals(emptyList<String>(), fields["messageKeys"])                 // 原版无诊断键
        assertEquals("agent", fields["captureProvenance"])
        assertEquals("src/main/java/com/example/mapper/UserMapper.java", fields["sourceFile"])
        assertEquals(42, fields["sourceLine"])
        assertEquals("nio-8080-exec-1", fields["threadName"])
        assertEquals("com.example.mapper.UserMapper.selectById", fields["mapperStatement"])
        assertEquals("trace-1", fields["requestTag"])
        assertEquals("MySQL · shop@localhost:3306", fields["databaseName"])
        assertEquals("MySQL", fields["dialectName"])
        assertEquals("localhost:3306", fields["networkEndpoint"])
        assertEquals(true, fields["sourceFrameFallback"])
        assertEquals(true, fields["sourceFrameJarOnly"])
        assertEquals("SELECT * FROM t_0 WHERE a = 1 AND b = 'x'", fields["actualSql"])
        assertTrue("dedupeKey 由 core 产出，必须非空", (fields["dedupeKey"] as String).isNotEmpty())
        assertTrue("nPlusOneKey 取原版 structureKey，必须非空", (fields["nPlusOneKey"] as String).isNotEmpty())
    }

    @Test
    fun test日志时间戳缺失时回落捕获时间戳() {
        // 7 参重载（rawSql/restoredSql/params/timestamp/sourceFile/sourceLine/executionTimeMs）：
        // logTimestamp 走默认 null——与 master 具名实参 logTimestamp = null 逐字段等价。
        val entry = LogSqlEntry(
            "SELECT 1",
            "SELECT 1",
            emptyList(),
            1000L,
            null,
            0,
            null,
        )
        assertEquals(1000L, LogContract.toContractFields(entry)["timestampMs"])
    }

    @Test
    fun test候选帧合成一个数组_旧事件缺类名列逐帧null() {
        val fields = LogContract.toContractFields(fullEntry())
        @Suppress("UNCHECKED_CAST")
        val candidates = fields["sourceCandidates"] as List<Map<String, Any?>>
        assertEquals(2, candidates.size)
        assertEquals("a/Biz.java", candidates[0]["file"])
        assertEquals(7, candidates[0]["line"])
        assertEquals("a.Biz", candidates[0]["class"])
        assertEquals("run", candidates[0]["method"])
        // 第二帧：原版 candidateClasses/candidateMethods 比 sourceCandidates 短 → 逐帧 null，不补齐
        assertEquals("a/Framework.java", candidates[1]["file"])
        assertNull(candidates[1]["class"])
        assertNull(candidates[1]["method"])
    }

    // ------------------------------------------------------------------
    // confidence / 不变量
    // ------------------------------------------------------------------

    @Test
    fun test置信度派生_空SQL为unresolved且sql出空串() {
        val entry = LogSqlEntry(
            "",
            "",
            emptyList(),
            0L,
            null,
            null,
            SqlSource.UNKNOWN,
            null,
            null,
            0,
            emptyList(),
            emptyList(),
            null,
            null,
            0L,
            null,
            "java.sql.SQLSyntaxErrorException: boom",
            null,
            null,
            null,
            null,
            null,
            CaptureProvenance.UNKNOWN,
            null,
        )
        val fields = LogContract.toContractFields(entry)
        assertEquals("unresolved", fields["confidence"])
        assertEquals("", fields["sql"])          // 不变量 I1：unresolved ⇒ sql == ""
        assertEquals("error", fields["class"])   // 不变量 I3：按 errorText 给 error

        val withoutError = LogSqlEntry("", "", emptyList())
        assertEquals("other", LogContract.toContractFields(withoutError)["class"])

        // 不变量 I2：非 unresolved ⇒ sql 非空
        assertEquals("exact", LogContract.confidenceOf(minimalEntry()))
        assertTrue((LogContract.toContractFields(minimalEntry())["sql"] as String).isNotEmpty())
    }

    @Test
    fun test置信度派生_引号内的问号不算裸占位符() {
        // 字面量里的问号不是占位符
        assertEquals("exact", LogContract.confidenceOf(sqlEntry("SELECT * FROM t WHERE a = 'what?'")))
        // 单引号转义（''）不是字面量结束
        assertEquals("exact", LogContract.confidenceOf(sqlEntry("SELECT * FROM t WHERE a = 'it''s?'")))
        // 双引号标识符里的问号也不是
        assertEquals("exact", LogContract.confidenceOf(sqlEntry("SELECT \"a?b\" FROM t")))
        // 有参数没填回 → partial
        assertEquals(
            "partial",
            LogContract.confidenceOf(LogSqlEntry("SELECT ?", "SELECT 'x' AND b = ?", emptyList())),
        )
        // 只有空白 → partial（非空但没东西）
        assertEquals("partial", LogContract.confidenceOf(sqlEntry("   ")))
        // 空串 → unresolved
        assertEquals("unresolved", LogContract.confidenceOf(sqlEntry("")))
    }

    /** 还原 SQL = 入参、rawSql 同文、无参数的夹具（只关心 `confidence` 派生）。 */
    private fun sqlEntry(sql: String) = LogSqlEntry(sql, sql, emptyList())

    // ------------------------------------------------------------------
    // 键名 / 结构
    // ------------------------------------------------------------------

    @Test
    fun test出参为合法JSON且键名为camelCase_无snake_case泄漏() {
        val obj = jsonOf(fullEntry())
        val keys = obj.keySet()
        assertTrue("键数不得缩水", keys.size >= 30)
        for (key in keys) {
            assertFalse("契约键名必须 camelCase，不许出现 snake_case: $key", key.contains('_'))
        }
        // 逐条点名的键（原版字段名与契约键名不同名，这里钉死反向形态）
        for (expected in listOf(
            "family", "lineNo", "timestampMs", "durationMs", "durationKind", "sql", "rawSql", "params",
            "class", "confidence", "affectedRows", "resultRows", "errorText", "messageKeys",
            "dedupeKey", "nPlusOneKey", "sourceFile", "sourceLine", "sourceCandidates",
            "stackDigest", "threadName", "sourceFrameFallback", "sourceFrameJarOnly",
            "mapperStatement", "requestTag", "databaseName", "dialectName", "actualSql",
            "captureProvenance", "networkEndpoint",
        )) {
            assertTrue("缺契约键: $expected", keys.contains(expected))
        }
        // 原版字段名不许原样泄漏（restoredSql / executionTimeMs / updateCount / sequenceNumber / source）
        for (leaked in listOf("restoredSql", "executionTimeMs", "updateCount", "sequenceNumber", "source", "summary")) {
            assertFalse("原版字段名不许进契约: $leaked", keys.contains(leaked))
        }
    }

    @Test
    fun testJSON转义与null形态() {
        val entry = LogSqlEntry(
            "SELECT 'a\"b'",
            "SELECT 'a\"b'\n\t\\",
            emptyList(),
        )
        val json = LogContract.toContract(entry)
        // 必须能被真正的 JSON 解析器读回（转义正确的硬证据）
        val obj = JsonParser.parseString(json).asJsonObject
        assertEquals("SELECT 'a\"b'\n\t\\", obj.get("sql").asString)
        // null 值出 JSON null 而不是字符串 "null"
        assertEquals(true, obj.get("errorText").isJsonNull)
        assertTrue(json.contains("\"errorText\":null"))
    }

    // ------------------------------------------------------------------
    // 与 schema 对账
    // ------------------------------------------------------------------

    /** 从 `user.dir` 逐层向上找仓库根（与仓内既有约定测试同一口径）。 */
    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "contracts/log-entry.schema.json").isFile) return dir
            dir = dir.parentFile
        }
        throw IllegalStateException("未定位到仓库根（contracts/log-entry.schema.json 不存在）: ${System.getProperty("user.dir")}")
    }

    @Test
    fun test契约键集与schema逐键对齐() {
        val schema = JsonParser.parseString(
            File(repoRoot(), "contracts/log-entry.schema.json").readText(Charsets.UTF_8),
        ).asJsonObject
        val declared = schema.getAsJsonObject("properties").keySet()
        val emitted = LogContract.toContractFields(fullEntry()).keys

        assertEquals("适配器出参与 schema properties 必须逐键一致", declared, emitted)
        // required 必须全部落在出参里（schema 的 required 是消费方硬要求）
        for (required in schema.getAsJsonArray("required").map { it.asString }) {
            assertTrue("required 键未出参: $required", emitted.contains(required))
        }
        // 出参必须满足 additionalProperties: false
        assertFalse(schema.get("additionalProperties").asBoolean)
    }

    // ------------------------------------------------------------------
    // 无平台类型泄漏
    // ------------------------------------------------------------------

    @Test
    fun test适配器无平台类型与零JSON库依赖() {
        val source = File(
            repoRoot(),
            "src/main/java/cn/song/mybatisplus/visualizer/contract/LogContract.java",
        ).readText(Charsets.UTF_8)

        for (banned in listOf(
            "com.intellij",
            "com.google.gson",
            "com.fasterxml",
            "org.json",
            "java.awt",
            "javax.swing",
        )) {
            assertFalse("适配器不得引用 $banned（契约层必须零平台/零第三方依赖）", source.contains(banned))
        }

        // 反射面：公开 API 的签名里不得出现平台类型
        for (method in LogContract::class.java.declaredMethods) {
            val signature = method.returnType.name + " " + method.parameterTypes.joinToString(",") { it.name }
            assertFalse("方法签名泄漏平台类型: $signature", signature.contains("com.intellij"))
        }
        // 出参只有 String / Map（纯数据，可直接喂 JSON Schema 校验）
        assertEquals(
            String::class.java,
            LogContract::class.java.getMethod("toContract", LogSqlEntry::class.java).returnType,
        )
        assertEquals(
            Map::class.java,
            LogContract::class.java.getMethod("toContractFields", LogSqlEntry::class.java).returnType,
        )
    }
}
