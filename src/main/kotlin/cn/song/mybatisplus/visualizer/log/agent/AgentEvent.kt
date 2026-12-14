package cn.song.mybatisplus.visualizer.log.agent

import com.google.gson.JsonParser

/**
 * agent 事件模型 + JSON 解析（IDE 侧；与 agent 侧 util/Jsons.writeEvent 键位契约一一对应）。
 * 全字段可选容错：缺失/形态异常 → null/默认（协议演进向前兼容）。
 */
data class AgentEvent(
    /** SQL 文本（PreparedStatement 为 prepare 时 SQL，Statement 为 execute 参数，批为拼接）。 */
    val sql: String,
    /** 采集时间戳（毫秒）。 */
    val timestamp: Long,
    /** 精确耗时（纳秒）。 */
    val durationNanos: Long,
    /** 影响行数（查询 null）。 */
    val updateCount: Long?,
    /** 执行报错（类名: 消息；成功 null）。 */
    val errorText: String?,
    /** 调用栈过滤后的源文件（相对路径）。 */
    val sourceFile: String?,
    /** 行号（0 未知）。 */
    val sourceLine: Int,
    /** T-AgentSourceJump：源码位置候选（栈序 [file, line]；旧版 agent 无此键 → 空列表，跳转回退主位置）。 */
    val sourceCandidates: List<Pair<String, Int>> = emptyList(),
    /** T-SourceJumpFunnel：候选帧类名（与 sourceCandidates 栈序对齐，可能少于候选数——旧 agent 无类名列）。 */
    val candidateClasses: List<String> = emptyList(),
    /**
     * T-SourceFrameAlignment：候选帧方法名（协议 `cands` 第 4 列；与 [candidateClasses] 同口径栈序对齐，
     * 旧 agent 缺列时为空）。
     *
     * <p>消费方只有一个：入库期换帧（`log/SourceFrameAlignment`）换掉主位置后，`类名#方法名` 必须跟着换，
     * 否则列表里会出现「业务文件 + 框架方法」的第三种误导。**展示性字段**，不入去重指纹。
     */
    val candidateMethods: List<String> = emptyList(),
    /** 方法聚焦键 {SimpleClass}#{method}。 */
    val methodKey: String?,
    /**
     * F3（T-FramePrefixDisplay）：[sourceFile] 是否来自「前缀剔空后的回退位置」——agent 侧整条栈被用户登记的
     * 过滤前缀剔空时（框架自己发起 SQL 的形态），它回退到剔除前的原始主位置并置位本标记，IDE 侧据此在
     * 来源段追加 `⚠框架帧（已按前缀过滤）`，避免用户把「被自己的前缀剔空」误读成「没抓到来源」。
     *
     * 协议键 `ff`（仅 true 时写出）：旧 agent 无此键 → false，与修复前行为一致（来源段照旧为空）。
     */
    val frameFallback: Boolean = false,
    /** 请求聚合标签。 */
    val requestTag: String?,
    /** T-SourceJumpFunnel P2-2：调用栈快照「类#方法:行 ← …」（栈顶在左；旧版 agent 无此键 → null）。 */
    val stackDigest: String? = null,
    /** 参数快照 [index, valueText|null, type|null]（agent 侧已过脱敏层）。 */
    val params: List<Triple<Int, String?, String?>>,
    /** 执行线程名。 */
    val threadName: String?,
    /** connect 时连接 URL（T-AgentDialectLoop；旧版 agent 无此键 → null 容错）。 */
    val url: String? = null,
    /**
     * T-SqlListCatchup 券 F2b：聚合计数——agent 侧事件队列满时同模板（同 sql）事件聚合为一条，
     * 本字段是该条代表的执行次数（agent 心跳之外的事件 JSON `c` 键，仅 >1 时写出）。
     * 旧版 agent 无此键 → 1（按单次执行计），协议双向兼容。
     * 口径说明：「已收事件」计数（[AgentEventAdapter.markReceived]）按帧计 1，不受本字段影响。
     */
    val aggregatedCount: Int = 1,
) {
    companion object {
        /** 解析 EVENT 帧 body；结构不符返回 null（丢弃并计数，不断流）。 */
        fun parse(body: String): AgentEvent? = runCatching {
            val o = JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val sql = o.get("sql")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                ?: return null
            val params = mutableListOf<Triple<Int, String?, String?>>()
            o.get("p")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
                val arr = el.takeIf { it.isJsonArray }?.asJsonArray ?: return@forEach
                if (arr.size() >= 1 && arr.get(0).isJsonPrimitive) {
                    params.add(
                        Triple(
                            arr.get(0).asInt,
                            arr.getOrNull(1)?.takeIf { it.isJsonPrimitive }?.asString,
                            arr.getOrNull(2)?.takeIf { it.isJsonPrimitive }?.asString,
                        ),
                    )
                }
            }
            // T-PS4-14①：同一 JSON 数组只解析一遍（原 parseCandidates + 两处 parseCandidateRows 共三遍）
            val cands = parseCandidateRows(o.get("cands"))
            AgentEvent(
                sql = sql,
                timestamp = o.get("ts")?.asLong ?: System.currentTimeMillis(),
                durationNanos = o.get("dn")?.asLong ?: 0L,
                updateCount = o.get("u")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong,
                errorText = o.get("err")?.takeIf { it.isJsonPrimitive }?.asString,
                sourceFile = o.get("sf")?.takeIf { it.isJsonPrimitive }?.asString,
                sourceLine = o.get("sl")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0,
                sourceCandidates = cands.map { it.file to it.line },
                candidateClasses = cands.mapNotNull { it.className },
                candidateMethods = cands.mapNotNull { it.method },
                methodKey = o.get("mk")?.takeIf { it.isJsonPrimitive }?.asString,
                // F3：前缀剔空回退标记（agent 侧仅在 true 时写 `ff`；缺失/畸形一律按 false——与修复前行为一致）
                frameFallback = (o.get("ff")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asInt ?: 0) > 0,
                requestTag = o.get("rt")?.takeIf { it.isJsonPrimitive }?.asString,
                stackDigest = o.get("sd")?.takeIf { it.isJsonPrimitive }?.asString,
                params = params,
                threadName = o.get("th")?.takeIf { it.isJsonPrimitive }?.asString,
                url = o.get("url")?.takeIf { it.isJsonPrimitive }?.asString,
                // T-SqlListCatchup 券 F2b：聚合计数（旧版 agent 无此键按 1；畸形值回落 1）
                aggregatedCount = o.get("c")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asInt?.takeIf { it > 1 } ?: 1,
            )
        }.getOrNull()

        /**
         * T-SourceJumpFunnel：`cands` 数组解析（[file, line, className, method] 四列；畸形项跳过——协议演进容错）。
         * T-PS4-14①：sourceCandidates/candidateClasses/candidateMethods 共用本次解析派生，不再各调一遍。
         * T-SourceFrameAlignment：第 4 列 method **恢复消费**——入库期换帧要把 `类名#方法名` 一起换掉
         * （agent 侧 `Jsons.writeEvent` 一直按四列写，`StackLocator.buildFrame` 也一直造四列，只有 IDE 侧
         * 曾把第 4 列丢掉；恢复解析不需要改 agent、不需要升协议版本）。旧事件缺列 → 该项为 null。
         */
        private fun parseCandidateRows(el: com.google.gson.JsonElement?): List<CandidateRow> {
            val arr = el?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
            val out = mutableListOf<CandidateRow>()
            arr.forEach { item ->
                val pair = item.takeIf { it.isJsonArray }?.asJsonArray ?: return@forEach
                val file = pair.getOrNull(0)?.takeIf { it.isJsonPrimitive }?.asString
                if (file.isNullOrBlank()) return@forEach
                val line = pair.getOrNull(1)?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
                val cn = pair.getOrNull(2)?.takeIf { it.isJsonPrimitive }?.asString
                val method = pair.getOrNull(3)?.takeIf { it.isJsonPrimitive }?.asString
                out.add(CandidateRow(file, maxOf(line, 0), cn, method))
            }
            return out
        }

        /** 候选行（T-SourceJumpFunnel）：file/line 必有，className/method 旧 agent 缺省（第 3/4 列可缺）。 */
        internal data class CandidateRow(
            val file: String,
            val line: Int,
            val className: String?,
            val method: String? = null,
        )

        private fun com.google.gson.JsonArray.getOrNull(i: Int) =
            if (size() > i) get(i) else null
    }
}
