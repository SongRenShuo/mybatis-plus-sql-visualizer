package cn.song.mybatisplus.visualizer.contract

import cn.song.mybatisplus.visualizer.log.CaptureProvenance
import cn.song.mybatisplus.visualizer.log.DurationKind
import cn.song.mybatisplus.visualizer.log.LogSqlEntry
import cn.song.mybatisplus.visualizer.log.SqlSource
import cn.song.mybatisplus.visualizer.log.StatementType

/**
 * U2 日志契约的**原版侧投影**（纯函数适配器）：`LogSqlEntry` → `contracts/log-entry.schema.json`。
 *
 * <p>契约（唯一真相）：`contracts/log-entry.schema.json` + `contracts/log-event.schema.json`，
 * 调研依据 = `C-unified-interface.md` §U2（三层 `LogEvent` → **`LogEntry`** → `LogRow`，只有前两层进契约）。
 *
 * ## 边界（零平台依赖，可被 parity runner 直接调用）
 *
 * - 本对象**只做投影**：不解析日志、不连库、不读配置、不碰 PSI/索引、不取当前时刻；
 * - 入参 [LogSqlEntry] 本身是纯 Kotlin data class（`log/LogSqlModels.kt` 零 import），
 *   故本文件不引入任何平台类型——JSON 序列化也是手写的（**零 Gson/Jackson**，与
 *   `contracts/render.schema.json` 描述的手写序列化同口径，插件运行时第三方依赖仍为 0）；
 * - `LogSqlEntry` 里**带平台依赖**的部分一概不投影：`cachedListLineFragments` /
 *   `cachedListLineFragmentsMode`（EDT 渲染缓存，缓存类型 `SqlSemanticFragment` 属 UI 层）、
 *   `statementType` 只取其枚举**结果**（`LogStatementClassifier.classify` 是纯正则分类），
 *   `suppressKey` / `structureKey` 里只有 `structureKey` 进契约（= `nPlusOneKey`）；
 * - `summary`（列表展示截断文本）与面板行字段（`LogRow`）**不进契约**——属宿主壳。
 *
 * ## 契约键名 = camelCase，与原版字段名不同名（映射见 `contracts/README.md` §5 表）
 *
 * 例：`restoredSql → sql`、`executionTimeMs → durationMs`、`updateCount → affectedRows`、
 * `sequenceNumber → lineNo`、`source → family`、`logTimestamp ?: timestamp → timestampMs`。
 *
 * ## 派生字段（原版 `LogSqlEntry` 没有这些字段，由本适配器按可机检规则算出）
 *
 * - `confidence`：见 [confidenceOf]（`unresolved ⇒ sql == ""` 硬不变量）；
 * - `class`：见 [classOf]（原版 `StatementType.CREATE/DROP` 合为契约 `ddl`；unresolved 时按
 *   `errorText` 给 `error`/`other`）；
 * - `messageKeys`：原版**无诊断键** → 恒出 `[]`（派生键必须先登记进 i18n 契约，见 C §U1，
 *   不许在这里现编 key）；
 * - `resultRows`：原版只有 `updateCount`（= `affectedRows`），**没有**「返回给调用方的行数」
 *   → 恒出 `null`（移植仓把 `<== Updates:` 与 `<== Total:` 分开，本契约取两字段形态）。
 */
object LogContract {

    // ------------------------------------------------------------------
    // 枚举映射（两侧各一张表；本表 = 原版侧）
    // ------------------------------------------------------------------

    /**
     * `SqlSource` → 契约 `family`（C §U2 收敛枚举）。
     *
     * `AGENT` / `MCP` 是**通道**不是日志族（原版枚举把两件事放在了一个 enum 里）→ 一律 `unknown`，
     * 通道信息由 [captureProvenanceOf] 单独表达。`when` 无 `else` 分支：枚举新增值会编译失败，
     * 强制回来补映射（不留静默兜底）。
     */
    fun familyOf(source: SqlSource): String = when (source) {
        SqlSource.MYBATIS -> "mybatis"
        SqlSource.IBATIS -> "ibatis"
        SqlSource.HIBERNATE -> "hibernate"
        SqlSource.JDBC -> "jdbc_template"
        SqlSource.SHARDINGSPHERE -> "sharding"
        SqlSource.AGENT, SqlSource.MCP, SqlSource.UNKNOWN -> "unknown"
    }

    /** `StatementType` → 契约 `class`（移植仓 `EntryClass` 同值域；`CREATE`/`DROP` 合为 `ddl`）。 */
    fun classOf(type: StatementType): String = when (type) {
        StatementType.SELECT -> "select"
        StatementType.INSERT -> "insert"
        StatementType.UPDATE -> "update"
        StatementType.DELETE -> "delete"
        StatementType.CREATE, StatementType.DROP -> "ddl"
        StatementType.OTHER -> "other"
    }

    /** `CaptureProvenance` → 契约 `captureProvenance`（枚举名小写；与 `family` 正交的通道轴）。 */
    fun captureProvenanceOf(provenance: CaptureProvenance): String = when (provenance) {
        CaptureProvenance.AGENT -> "agent"
        CaptureProvenance.CONSOLE_EP -> "console_ep"
        CaptureProvenance.CONSOLE_BRIDGE -> "console_bridge"
        CaptureProvenance.MERGED -> "merged"
        CaptureProvenance.UNKNOWN -> "unknown"
    }

    /** `DurationKind` → 契约 `durationKind`（枚举名小写）。 */
    fun durationKindOf(kind: DurationKind): String = when (kind) {
        DurationKind.EXECUTION -> "execution"
        DurationKind.APPROXIMATE -> "approximate"
    }

    // ------------------------------------------------------------------
    // 派生字段
    // ------------------------------------------------------------------

    /**
     * 置信度（`exact | partial | unresolved`）——原版 `LogSqlEntry` **没有**这个字段，故按可机检规则派生：
     *
     *  - `restoredSql` 为**空串** → `unresolved`（对应契约不变量 I1：`unresolved ⇒ sql == ""`；
     *    错误行/无可执行 SQL 的条目）；
     *  - `restoredSql` 非空但只有空白，或含**未被引号包裹的裸 `?`** → `partial`（还有参数没填回）；
     *  - 其余 → `exact`。
     *
     * 裸占位符判定**跳过**单引号字面量（`''` 转义）与双引号标识符——`'what?'` 里的问号不是占位符；
     * 未闭合字面量按「判不出来」处理（返回 false，不猜 partial）。扫描手写、不建 `Regex`
     * （仓内 `InFunctionRegexSourceScanTest` 禁止函数内现编 Pattern）。
     */
    fun confidenceOf(entry: LogSqlEntry): String {
        val sql = entry.restoredSql
        if (sql.isEmpty()) return "unresolved"
        if (sql.isBlank()) return "partial"
        return if (hasBarePlaceholder(sql)) "partial" else "exact"
    }

    /** 契约 `class`：unresolved 条目按 `errorText` 给 `error`/`other`，其余取 `statementType` 的映射。 */
    fun contractClassOf(entry: LogSqlEntry): String {
        if (confidenceOf(entry) == "unresolved") return if (entry.errorText != null) "error" else "other"
        return classOf(entry.statementType)
    }

    /** 单个参数（契约 `params` 元素）：`value` 为 null = SQL null 字面量；`type` 为 null = 无类型标注（不猜）。 */
    data class ContractParam(val value: String?, val type: String?)

    /** 原版 `LogSqlParam(value, type)` 原样投影——**保留 type**（移植仓 `Vec<String>` 只有值）。 */
    fun paramsOf(entry: LogSqlEntry): List<ContractParam> =
        entry.params.map { ContractParam(it.value, it.type) }

    // ------------------------------------------------------------------
    // 投影
    // ------------------------------------------------------------------

    /**
     * 投影成契约字段表（键 = `contracts/log-entry.schema.json` 的 `properties`，**逐键对齐**；
     * 单测会拿 schema 的键集对账，多键少键都红）。数组缺省一律 `[]`（不是 `null`）。
     */
    fun toContractFields(entry: LogSqlEntry): Map<String, Any?> {
        val fields = linkedMapOf<String, Any?>()
        fields["family"] = familyOf(entry.source)
        fields["lineNo"] = entry.sequenceNumber
        fields["timestampMs"] = entry.logTimestamp ?: entry.timestamp
        fields["durationMs"] = entry.executionTimeMs
        fields["durationKind"] = entry.durationKind?.let { durationKindOf(it) }
        fields["sql"] = entry.restoredSql
        fields["rawSql"] = entry.rawSql
        fields["params"] = paramsOf(entry).map { paramJson(it) }
        fields["class"] = contractClassOf(entry)
        fields["confidence"] = confidenceOf(entry)
        fields["affectedRows"] = entry.updateCount
        fields["resultRows"] = null
        fields["errorText"] = entry.errorText
        fields["messageKeys"] = emptyList<String>()
        fields["dedupeKey"] = entry.dedupeKey
        fields["nPlusOneKey"] = entry.structureKey
        fields["sourceFile"] = entry.sourceFile
        fields["sourceLine"] = entry.sourceLine
        fields["sourceCandidates"] = candidateJson(entry)
        fields["stackDigest"] = entry.stackDigest
        fields["threadName"] = entry.threadName
        fields["sourceFrameFallback"] = entry.sourceFrameFallback
        fields["sourceFrameJarOnly"] = entry.sourceFrameJarOnly
        fields["mapperStatement"] = entry.mapperStatement
        fields["requestTag"] = entry.requestTag
        fields["databaseName"] = entry.databaseName
        fields["dialectName"] = entry.dialectName
        fields["actualSql"] = entry.actualSql
        fields["captureProvenance"] = captureProvenanceOf(entry.captureProvenance)
        fields["networkEndpoint"] = entry.networkEndpoint
        return fields
    }

    /**
     * 契约 JSON 文本（手写序列化，零依赖）。
     *
     * 出参可直接喂 `contracts/log-entry.schema.json` 校验，也是两端对拍的载体
     * （移植仓 `LogEntry` 侧做同样投影后逐字段 diff）。
     */
    fun toContract(entry: LogSqlEntry): String = Json.write(toContractFields(entry))

    // ------------------------------------------------------------------
    // 内部：契约子对象
    // ------------------------------------------------------------------

    private fun paramJson(param: ContractParam): Map<String, Any?> =
        linkedMapOf("value" to param.value, "type" to param.type)

    /**
     * 候选帧：原版 `sourceCandidates: List<Pair<String,Int>>` + `candidateClasses` + `candidateMethods`
     * 三列同栈序 → 契约合成**一个**数组 `[{file, line, class?, method?}]`（agent 协议 `cands` 的四列）。
     * 旧 agent 事件缺类名/方法列 → 该帧 `class`/`method` 为 `null`（`getOrNull` 逐帧取，不猜、不补齐）。
     */
    private fun candidateJson(entry: LogSqlEntry): List<Map<String, Any?>> =
        entry.sourceCandidates.mapIndexed { index, candidate ->
            linkedMapOf(
                "file" to candidate.first,
                "line" to candidate.second,
                "class" to entry.candidateClasses.getOrNull(index),
                "method" to entry.candidateMethods.getOrNull(index),
            )
        }

    // ------------------------------------------------------------------
    // 内部：裸占位符扫描
    // ------------------------------------------------------------------

    /** 是否有未被引号包裹的 `?`。手写扫描，不建 `Regex`。 */
    private fun hasBarePlaceholder(sql: String): Boolean {
        val n = sql.length
        var i = 0
        while (i < n) {
            when (sql[i]) {
                '\'' -> {
                    i++
                    var closed = false
                    while (i < n) {
                        if (sql[i] == '\'') {
                            if (i + 1 < n && sql[i + 1] == '\'') {
                                i += 2
                                continue
                            }
                            closed = true
                            break
                        }
                        i++
                    }
                    if (!closed) return false // 未闭合字面量：判不出来，不猜 partial
                    i++
                }

                '"' -> {
                    i++
                    var closed = false
                    while (i < n) {
                        if (sql[i] == '"') {
                            closed = true
                            break
                        }
                        i++
                    }
                    if (!closed) return false
                    i++
                }

                '?' -> return true
                else -> i++
            }
        }
        return false
    }

    // ------------------------------------------------------------------
    // 内部：手写 JSON 序列化（零依赖）
    // ------------------------------------------------------------------

    /** 最小 JSON 写出器：只服务契约字段表（String/Boolean/整型/浮点/null/List/Map）。 */
    private object Json {

        fun write(value: Any?): String {
            val out = StringBuilder(512)
            append(out, value)
            return out.toString()
        }

        private fun append(out: StringBuilder, value: Any?) {
            when (value) {
                null -> out.append("null")
                is String -> appendString(out, value)
                is Boolean -> out.append(if (value) "true" else "false")
                is Int -> out.append(value.toString())
                is Long -> out.append(value.toString())
                is Double -> out.append(if (value.isFinite()) value.toString() else "null")
                is Float -> out.append(if (value.isFinite()) value.toString() else "null")
                is Map<*, *> -> {
                    out.append('{')
                    var first = true
                    for ((key, item) in value) {
                        if (!first) out.append(',')
                        first = false
                        appendString(out, key?.toString() ?: "null")
                        out.append(':')
                        append(out, item)
                    }
                    out.append('}')
                }

                is Iterable<*> -> {
                    out.append('[')
                    var first = true
                    for (item in value) {
                        if (!first) out.append(',')
                        first = false
                        append(out, item)
                    }
                    out.append(']')
                }

                else -> appendString(out, value.toString())
            }
        }

        private fun appendString(out: StringBuilder, text: String) {
            out.append('"')
            for (i in text.indices) {
                when (val c = text[i]) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    '\b' -> out.append("\\b")
                    '\u000C' -> out.append("\\f")
                    else -> if (c < ' ') {
                        out.append("\\u")
                        val hex = c.code.toString(16).padStart(4, '0')
                        out.append(hex)
                    } else {
                        out.append(c)
                    }
                }
            }
            out.append('"')
        }
    }
}
