package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L61 守卫**：「平台能否加载这份状态」不许拿宽松解析器的成败当判据。
 *
 * ## 守什么
 *
 * L61（T-WorkspaceHeal，2026-11-13）：`Json.parseToJsonElement` 对**未加引号的值是宽松的**
 * （`{"k": 8d6c2a1b}` 解析成非字符串 `JsonPrimitive` 而不抛错），平台走的却是
 * `BasePropertyService.MyState`（`Map<String, String>`）的流式严格解码，遇裸值直接
 * `JsonDecodingException: Expected quotation mark '"'`。判据不一致的后果不是「多修」而是**「永远不修」**：
 * 真机损坏形态被判成健康，自愈逻辑全程空转（首版三条测试红即此）。
 *
 * 两条可扫判据：
 *
 * 1. **[looseParseVerdictViolations]**：`runCatching { … Json.parseToJsonElement(…) … }`
 *    后面直接接成败判定（`.isSuccess` / `.isFailure` / `.getOrDefault(true|false)`），而 lambda 体里
 *    **没有**任何「按平台类型要求」的校验令牌（`isString` / `keyToString` / `isStringArray` / `JsonPrimitive`）。
 *    这就是 L61 反例的逐字形态。
 * 2. **[untypedLoadabilityVerdictViolations]**：名字就写着「能不能加载」的函数（`isPlatformLoadable` /
 *    `canLoad…` / `…loadable`）里出现 `parseToJsonElement`，却没有上述类型校验令牌——判据跑在函数粒度上，
 *    兜住「elvis/`return@runCatching` 换了个尾巴」这类改写。
 *
 * ## 不守什么
 *
 * 1. **不判「用了 `parseToJsonElement` 就违规」**：合法用法就是「先用它拿结构、再按平台类型要求逐项校验」
 *    （`xml/WorkspaceJsonPropertyRepair.isPlatformLoadable` 正是合规形态）。把所用用法一刀切会逼人绕开
 *    它，反而失去 L61 想要的「对齐消费方解析器」。
 * 2. **不判 JSON 之外的宽松判据**（`Document.text` 能否被 `XxxParser` 吃下这类）：没有统一令牌面，
 *    硬扫会造一屋误报。L61 的通用化那一句仍要靠人读。
 */
class JsonLoadabilityVerdictGuardTest {

    /**
     * 判定内核①：`runCatching { … parseToJsonElement … }.成败` 且体内无类型校验。
     *
     * 实现：定位 `runCatching` 的 lambda 体（括号/花括号配平），体内含 `parseToJsonElement` 且**不含**
     * [PLATFORM_TYPE_CHECK] 时，看紧随其后的收尾是成败判定（[VERDICT_TAIL]）→ 违规。
     */
    internal fun looseParseVerdictViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            val code = LessonsSourceScan.commentFree(text)
            for (m in RUN_CATCHING.findAll(code)) {
                val braceAt = code.indexOf('{', m.range.first)
                if (braceAt < 0) continue
                val close = LessonsSourceScan.balanced(code, braceAt, '{', '}')
                if (close < 0) continue
                val body = code.substring(braceAt, close + 1)
                if (!body.contains("parseToJsonElement")) continue
                if (PLATFORM_TYPE_CHECK.containsMatchIn(body)) continue
                val tail = code.substring(close + 1, (close + 80).coerceAtMost(code.length)).trimStart()
                if (!VERDICT_TAIL.containsMatchIn(tail)) continue
                out += "$path:${LessonsSourceScan.lineOf(code, m.range.first)} `runCatching { Json.parseToJsonElement… }`" +
                    " 的成败被直接当「可加载」判据——宽松解析器会放过裸值（`{\"k\": 8d6c2a1b}`），平台却会抛" +
                    " `JsonDecodingException`。按平台类型要求校验（`keyToString` 的值必须是 JSON 字符串）"
            }
        }
        return out
    }

    /**
     * 判定内核②：函数粒度的兜底——「可加载」判定函数用了宽松解析器却没做类型校验。
     */
    internal fun untypedLoadabilityVerdictViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, text) in files) {
            val code = LessonsSourceScan.commentFree(text)
            val fns = LessonsSourceScan.fnSites(code)
            for (fn in fns) {
                if (!LOADABILITY_NAME.containsMatchIn(fn.name)) continue
                if (!fn.body.contains("parseToJsonElement")) continue
                if (PLATFORM_TYPE_CHECK.containsMatchIn(fn.body)) continue
                out += "$path:${fn.line} `fun ${fn.name}` 拿 `parseToJsonElement` 的成败判「能不能加载」，" +
                    "却没有按平台 serializable 的类型要求校验——真机损坏形态会被判成健康，自愈逻辑空转"
            }
        }
        return out
    }

    @Test
    fun `可加载性判据不得用宽松解析器的成败`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿，不是合规证据",
            files.size >= 400,
        )
        val loose = looseParseVerdictViolations(files)
        assertTrue(
            "L61：`runCatching { Json.parseToJsonElement(…) }.isSuccess` 形态又出现了（宽松解析器对裸值不抛错，" +
                "平台严格解码会抛 ⇒ 自愈永远不触发）。违规 ${loose.size} 处：\n" + loose.joinToString("\n"),
            loose.isEmpty(),
        )
        val untyped = untypedLoadabilityVerdictViolations(files)
        assertTrue(
            "L61：「能否加载」判定函数里只用了宽松解析器、没按平台类型校验。违规 ${untyped.size} 处：\n" +
                untyped.joinToString("\n"),
            untyped.isEmpty(),
        )
    }

    /**
     * 自证：L61 反例逐字形态必被点名 / 合规形态（解析 + 类型校验）不报 / 非成败判据的用法不报 /
     * 函数粒度兜底面独立生效。
     */
    @Test
    fun `自证_宽松成败判据必被点名而类型校验形态不报`() {
        val bad = """
            internal fun syntheticCanLoad(text: String): Boolean =
                runCatching { Json.parseToJsonElement(text) }.isSuccess
        """.trimIndent()
        val badHits = looseParseVerdictViolations(listOf("synthetic/Bad.kt" to bad))
        assertEquals("L61 反例形态必须被点名：$badHits", 1, badHits.size)
        assertTrue("命中消息要指出行号：$badHits", badHits[0].startsWith("synthetic/Bad.kt:2"))
        assertEquals(
            "函数粒度兜底同样要点名「可加载」判定函数：${untypedLoadabilityVerdictViolations(listOf("synthetic/Bad.kt" to bad))}",
            1,
            untypedLoadabilityVerdictViolations(listOf("synthetic/Bad.kt" to bad)).size,
        )

        // 合规形态：先用宽松解析器拿结构，再按平台类型要求逐项校验（仓内 isPlatformLoadable 的原样）。
        val good = """
            internal fun syntheticPlatformLoadable(text: String): Boolean = runCatching {
                val root = Json.parseToJsonElement(text) as? JsonObject ?: return@runCatching false
                val strings = root["keyToString"] ?: return@runCatching true
                val stringsObj = strings as? JsonObject ?: return@runCatching false
                stringsObj.values.all { (it as? JsonPrimitive)?.isString == true }
            }.getOrDefault(false)
        """.trimIndent()
        assertTrue(
            "解析 + 类型校验的合规形态不得误报：${looseParseVerdictViolations(listOf("synthetic/Good.kt" to good))}",
            looseParseVerdictViolations(listOf("synthetic/Good.kt" to good)).isEmpty(),
        )
        assertTrue(
            "函数粒度判据同样不得误报合规形态：${untypedLoadabilityVerdictViolations(listOf("synthetic/Good.kt" to good))}",
            untypedLoadabilityVerdictViolations(listOf("synthetic/Good.kt" to good)).isEmpty(),
        )

        // 拿 JsonElement 当解析结果的中间步骤（不是「能否加载」判据）不报。
        val intermediate = """
            internal fun syntheticDecode(payload: String): String =
                Json.decodeFromJsonElement(SomeSerializer, Json.parseToJsonElement(payload)).value
        """.trimIndent()
        assertTrue(
            "解析中间结果（不看成败）不得误报：${looseParseVerdictViolations(listOf("synthetic/Mid.kt" to intermediate))}",
            looseParseVerdictViolations(listOf("synthetic/Mid.kt" to intermediate)).isEmpty(),
        )
        assertTrue(
            "非「可加载」命名的函数不进函数粒度判据：${untypedLoadabilityVerdictViolations(listOf("synthetic/Mid.kt" to intermediate))}",
            untypedLoadabilityVerdictViolations(listOf("synthetic/Mid.kt" to intermediate)).isEmpty(),
        )
    }

    private companion object {
        /** `runCatching`（可选 `{` 之间的空白/换行）。 */
        val RUN_CATCHING = Regex("""\brunCatching\s*\{""")

        /**
         * 「按平台 serializable 的类型要求」的校验令牌。
         *
         * 刻意只收**类型**判据：`isString`（值必须是 JSON 字符串）、`isStringArray`、`keyToString`（平台
         * `MyState` 的字段名）、`JsonPrimitive`（取原始值再判类型）。它们任一在场即说明不是「只看成败」。
         */
        val PLATFORM_TYPE_CHECK = Regex("""\bisString\b|\bisStringArray\b|\bkeyToString\b|\bJsonPrimitive\b""")

        /** 收尾即「成败判定」的形态。 */
        val VERDICT_TAIL = Regex("""^\.\s*(isSuccess|isFailure|getOrDefault\s*\()""")

        /** 名字即「能不能加载」的判定函数（函数粒度兜底面）。 */
        val LOADABILITY_NAME = Regex("""(?i)loadable|canload|canBeLoaded""")
    }
}
