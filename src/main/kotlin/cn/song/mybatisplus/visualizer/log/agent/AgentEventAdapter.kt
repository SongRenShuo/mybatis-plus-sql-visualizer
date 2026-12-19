package cn.song.mybatisplus.visualizer.log.agent

import cn.song.mybatisplus.visualizer.log.CaptureProvenance
import cn.song.mybatisplus.visualizer.log.DurationKind
import cn.song.mybatisplus.visualizer.log.LogSqlEntry
import cn.song.mybatisplus.visualizer.log.LogSqlParam
import cn.song.mybatisplus.visualizer.log.NetworkLatencyAttribution
import cn.song.mybatisplus.visualizer.log.SqlSource
import cn.song.mybatisplus.visualizer.sql.SqlDateLiteral

/**
 * AgentEvent → LogSqlEntry 纯函数适配（§4.4，M56 T-M56-02）：
 * 字段映射 + 参数还原 + dedupeKey 一致性——与桥通道同 SQL 产出同指纹，
 * 增强接管/回落切换期两通道并存时去重口径统一（SqlLogEntryBuffer.dedupeEnabled 默认开）。
 * 参数还原：按 `?` 序朴素替换（引号包裹字符串值），数量不匹配时保留原 SQL 不替换（防错位）。
 */
object AgentEventAdapter {

    /**
     * T-DevAcceptFix2 ⑤（20261006 第二轮验收）：**已收事件计数**——agent 事件到达并进入适配链的累计。
     *
     * 口径：**收到即计数**（含后续被去重/屏蔽/展示链丢弃的）——它回答的是「事件到没到」，
     * 不是「展示了多少」。面板零产出时：N=0 → 查 agent 侧（织入/门禁/传输）；N>0 → 查消费侧。
     * 此前两条通道在停采态不打点、收事件也不打点，导致现场无法分流（沙盒日志实证）。
     */
    private val receivedCount = java.util.concurrent.atomic.AtomicLong()

    /** 事件到达打点（[AgentManager] 适配前调用）。 */
    internal fun markReceived() {
        receivedCount.incrementAndGet()
        // T-CaptureCatchAll 券02：事件恢复 → 控制台桥活性回落立即解除（重新让位）。
        // 放在打点同一处：任何「事件真的到了」的路径都必然经过这里，漏挂即滞回失效。
        cn.song.mybatisplus.visualizer.log.CaptureActivityFallback.onAgentEvent()
    }

    /** 已收事件数（诊断行取数；测试可读）。 */
    fun receivedEvents(): Long = receivedCount.get()

    fun toEntry(event: AgentEvent, identity: LaunchIdentity? = null): LogSqlEntry {
        val params = event.params
            .sortedBy { it.first }
            .map { LogSqlParam(it.second, it.third) }
        // T-DateLiteralBackfill：还原期就按目标方言门禁日期族字面量（SQL Server/SQLite 回落引号），
        // 与列表显示 / 复制 / 去重键同口径——不能等面板再修。
        val dialectName = cn.song.mybatisplus.visualizer.sql.UrlSubprotocolDialects.dialectName(event.url)
        val restored = restore(event.sql, params, dialectName)
        // T-HdAbsorb D215：耗时双档 + 调试器挂起补偿——agent 计时恒为精确档（EXECUTION）；
        // 测量窗 [ts-duration, ts) 与调试器挂起区间有交集时扣减（断点挂起不再虚增耗时），
        // 无账本/无交集原值返回（诚实降级）。
        val rawDurationMs = event.durationNanos / 1_000_000L
        val durationMs = DebuggerSuspendTracker.compensatedDurationMs(event.timestamp, rawDurationMs)
        // T-SlowQueryNetAttribution T1（BB-0009）：端点键 `host:port`——网络基线归因的查询键。
        // 与 databaseName 同源（event.url）且同走 JdbcUrlDialects.targetOf（凭据解析期已剔除）；
        // 端口缺失/畸形 → null（不猜默认端口），该条目不做网络归因。
        val target = JdbcUrlDialects.targetOf(event.url)
        val networkEndpoint = NetworkLatencyAttribution.endpointKey(target?.host, target?.port)
        return LogSqlEntry(
            rawSql = event.sql,
            restoredSql = restored,
            params = params,
            timestamp = event.timestamp,
            source = SqlSource.AGENT,
            executionTimeMs = durationMs,
            durationKind = DurationKind.EXECUTION,
            sourceFile = event.sourceFile,
            sourceLine = event.sourceLine,
            // F3：前缀剔空回退标记透传（来源段据此加 ⚠已按前缀过滤，不留空也不假装没被过滤过）
            sourceFrameFallback = event.frameFallback,
            // T-AgentSourceJump：候选帧透传（IDE 侧跳转在主位置解析失败时按序回退）
            sourceCandidates = event.sourceCandidates,
            // T-SourceJumpFunnel：候选类名与栈快照透传（选帧弹层/NotFound 提示/详情面板往上追踪）
            candidateClasses = event.candidateClasses,
            // T-SourceFrameAlignment：候选方法名透传（入库期换帧据此把 `类名#方法名` 一起换掉）
            candidateMethods = event.candidateMethods,
            stackDigest = event.stackDigest,
            // T-StackBizFrame S3：线程名透传——调用栈弹层标题据此标注「这条 SQL 在哪个线程上执行」
            threadName = event.threadName,
            // T-M56-06：方法聚焦键（agent 栈帧 {Class}#{method}）——与 mapper 语句 id 同入 mapperStatement
            // 字段语义扩展由 focusMethodKey 统一承载（agent JDBC 层无 mapper id，非冲突）
            mapperStatement = event.methodKey,
            errorText = event.errorText,
            requestTag = event.requestTag,
            updateCount = event.updateCount,
            // R32 弱形态：连接 URL → 目标库标注（方言名 · 库名@host:port url 解析真值；
            // 凭据在 JdbcUrlDialects.targetOf 解析期剔除；未知/畸形 URL 为 null，面板不显示角标）
            databaseName = JdbcUrlDialects.badgeName(event.url),
            // T-DialectInferFix：同一条 URL 另存**注册方言名**（渲染命名空间）——日志/历史双击预览
            // 用它当 EXACT 方言证据；与角标显示名分开，避免 HSQL/GBASE 这类无注册方言的名字被
            // byName 静默回落 MySQL。
            dialectName = dialectName,
            // O-147 W0：通道归因打标——agent 事件适配产物恒为 AGENT
            captureProvenance = CaptureProvenance.AGENT,
            // T-SlowQueryNetAttribution T1（BB-0009）：网络基线归因端点（host:port；无端口 → null）
            networkEndpoint = networkEndpoint,
            // T-LogLaunchIdentity：会话启动身份（清洗后写入；无身份/缺一半 → null，渲染侧如实降级）
            launchModuleName = cleanLaunchIdentityPart(identity?.moduleName),
            launchMainClass = cleanLaunchIdentityPart(identity?.mainClass),
        )
    }

    /**
     * 按 `?` 序替换参数为字面量（字符串值加单引号 + 内部引号转义；null → NULL）。
     * 占位符数 != 参数数 → 原样返回（防错位误替换）；跳过引号字面量内的 `?`。
     *
     * T-DateLiteralBackfill：日期族类型标注改由 [SqlDateLiteral.renderFor] 产出 ANSI 类型字面量
     * （与 `LogSqlRestorer` 同口径）；[dialectName] 用于 SQL Server/SQLite 门禁。
     */
    internal fun restore(sql: String, params: List<LogSqlParam>, dialectName: String? = null): String {
        if (params.isEmpty()) return sql
        // 数量守卫：占位符数 != 参数数 → 原样返回（防错位误替换）
        if (countPlaceholders(sql) != params.size) return sql
        val out = StringBuilder(sql.length + 32)
        var pi = 0
        var inSingle = false
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            if (inSingle) {
                out.append(c)
                if (c == '\'') {
                    // 单引号转义（'' 成对）不终结
                    if (i + 1 < sql.length && sql[i + 1] == '\'') {
                        out.append('\''); i++
                    } else {
                        inSingle = false
                    }
                }
                i++
                continue
            }
            if (c == '\'') {
                inSingle = true
                out.append(c)
                i++
                continue
            }
            if (c == '?') {
                if (pi < params.size) {
                    out.append(renderParam(params[pi], dialectName))
                    pi++
                } else {
                    out.append(c)
                }
                i++
                continue
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    /** 占位符计数（跳过引号字面量内的 `?`；与 restore 扫描规则一致）。 */
    private fun countPlaceholders(sql: String): Int {
        var n = 0
        var inSingle = false
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            if (inSingle) {
                if (c == '\'') {
                    // 单引号转义（'' 成对）不终结
                    if (i + 1 < sql.length && sql[i + 1] == '\'') {
                        i++
                    } else {
                        inSingle = false
                    }
                }
            } else if (c == '\'') {
                inSingle = true
            } else if (c == '?') {
                n++
            }
            i++
        }
        return n
    }

    private fun renderParam(p: LogSqlParam, dialectName: String? = null): String {
        val value = p.value ?: return "NULL"
        // T-DateLiteralBackfill：日期族先产 ANSI 类型字面量（形态不匹配返回 null → 继续走既有分支）
        SqlDateLiteral.renderFor(value, p.type, dialectName)?.let { return it }
        return if (isNumericLike(value) && isNumericType(p.type)) {
            value
        } else {
            "'" + value.replace("'", "''") + "'"
        }
    }

    private fun isNumericType(type: String?): Boolean = type != null && type.matches(NUMERIC_TYPE_REGEX)

    private fun isNumericLike(v: String): Boolean = v.matches(NUMERIC_LIKE_REGEX)

    /** T-PS4-04：正则提常量（每参数两处现场编译 → object 级单例；T-PerfSweep F2 惯例）。 */
    private val NUMERIC_TYPE_REGEX =
        Regex("(Int|Integer|Long|Short|Byte|Double|Float|BigDecimal|BigInteger|Numeric|Decimal)")

    private val NUMERIC_LIKE_REGEX = Regex("-?\\d+(\\.\\d+)?")
}
