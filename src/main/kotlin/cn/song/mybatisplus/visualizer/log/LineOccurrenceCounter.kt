package cn.song.mybatisplus.visualizer.log

import java.util.concurrent.atomic.AtomicLong

/**
 * T-ConsoleLogCaptureAbsorb P2-C（C，按计划 §5 D-2 推荐）：**行文本 occurrence 只做诊断**。
 *
 * 平台 Log Capture 用「行文本 + occurrence 序号」（`LineMatchingKey`）做行身份判据，本仓**刻意不移植**
 * 那条路：
 *  - occurrence 的权威口径来自平台 `InputFilter`，本仓拿不到——只能自己数，而 rehighlight 会把整篇
 *    控制台文档重跑一遍 filter，自己数的计数天然被污染，与平台口径必然分叉；
 *  - 收益已被 P0-3（行文本指纹环）覆盖，把污染过的计数抬成判据只会把「重放行误收/流式行误丢」重新打开。
 *
 * 所以这里只保留一个**有界**读数：同一行文本第二次及以后各计一次，供零产出排障时判断
 * 「控制台是不是在反复重打同一批行」。**任何判定（重放守卫 / 重置判定 / 条目产出）都不得读它。**
 *
 * 有界性：最多记 [maxDistinct] 个不同行文本，每个只留前 [maxKeyLength] 个字符；装满即整表清空
 * （上限清空，不做 LRU——排障读数是近似量，付不起每次逐行的链表维护）。
 *
 * 线程：写入在控制台输出线程（filter 回调，多控制台可并发），读取在 EDT 诊断拍 → 写侧加锁、
 * 重复计数用 [AtomicLong] 无锁读。
 */
internal class LineOccurrenceCounter(
    private val maxDistinct: Int = DEFAULT_MAX_DISTINCT,
    private val maxKeyLength: Int = DEFAULT_MAX_KEY_LENGTH,
) {
    /** 行文本 → 已出现次数（只作「见过没有」的判据，计数上限保护不溢出）。 */
    private val seen = HashMap<String, Int>()

    /** 重复出现累计（第 2 次起各计 1）。 */
    private val duplicates = AtomicLong()

    private val lock = Any()

    /**
     * 记一行。返回 true 表示「该行文本此前已出现过」（本次计入 [duplicateCount]）。
     *
     * 空白行不入表：控制台里的空行（栈分隔、日志段落空行）重复出现是常态噪音，计进去只会淹掉信号。
     */
    fun record(line: String): Boolean {
        val key = keyOf(line) ?: return false
        synchronized(lock) {
            val before = seen[key]
            if (before != null) {
                duplicates.incrementAndGet()
                if (before < Int.MAX_VALUE) seen[key] = before + 1
                return true
            }
            if (seen.size >= maxDistinct) seen.clear()
            seen[key] = 1
            return false
        }
    }

    /** 重复出现累计（诊断读数；0 = 未观察到重复）。 */
    fun duplicateCount(): Long = duplicates.get()

    /** 当前记住的不同行文本数（测试与有界性自证用）。 */
    fun distinctCount(): Int = synchronized(lock) { seen.size }

    /** 清场（测试用）。 */
    fun reset() {
        synchronized(lock) { seen.clear() }
        duplicates.set(0L)
    }

    /** 行文本 → 记忆键：去首尾空白、截断到 [maxKeyLength]；空白行返回 null（不入表）。 */
    private fun keyOf(line: String): String? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.length <= maxKeyLength) trimmed else trimmed.substring(0, maxKeyLength)
    }

    companion object {
        /** 记住的不同行文本上限（256：风暴期一屏日志的量级，够读出「反复重打」形态）。 */
        const val DEFAULT_MAX_DISTINCT: Int = 256

        /** 单行记忆键长度上限（200 字符：日志前缀 + SQL 主体足够区分，超长拼接行只留头段）。 */
        const val DEFAULT_MAX_KEY_LENGTH: Int = 200
    }
}
