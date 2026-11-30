package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L81 守卫**：读 Registry 必须写 ``Registry.`is`(…)``（`is` 是 Kotlin 关键字，漏反引号编不过）。
 *
 * ## 守什么
 *
 * `src/main/kotlin` 全域（涂白注释/字符串后）不得出现裸 `Registry.is(`——即 `Registry` 后面接一个点、
 * 再接**没有反引号**的 `is`、再接左括号。
 *
 * L81 的证据（2026-11-19，`cc8b2d960`）：子代理写的 `NplusOneAggregate.kt` 漏反引号，
 * `compileKotlin` 直接失败（37s 白跑）。更贵的是**报错不像样**：它不指向调用行，而是
 * `Cannot infer type for type parameter 'R'` / `Syntax error: Call has no callee` 三条叠在同一表达式上，
 * 看着像类型推断问题——于是人会去补泛型、翻依赖版本，而不是补两个反引号。
 *
 * ## 为什么要有「源码扫描」而不是靠编译
 *
 * 编译当然会红，但它是**全局失败**：`compileKotlin` 停在第一个错误上，其余车道这轮就全堵了
 * （L11 的同族代价）。这条守卫把代价压到「定向用例秒级红 + 指名到文件行 + 直接给修法」。
 * 同时它是**正向写法**的压舱石：仓内既有 Registry 读取全带反引号，本类用正对照（[LEGAL_FORM]）
 * 证明扫描器看得见合法的写法，避免「0 命中＝空绿」。
 *
 * ## 不守什么
 *
 * 1. **不认字符串/注释里的 `Registry.is`**：涂白后不计——KDoc 里解释这条坑是好事
 *    （`ExecPsiFailureHint` 的 `@param` 就写着这个键，`IbatisXmlToJavaLineMarkerProvider` 注释里写着
 *    「`is` 是 Kotlin 关键字」），不能把解释判成违规。
 * 2. **不扩展到 `in` / `object` 这些别的软/硬关键字**：L81 的靶子是 `Registry.is`；别的关键字形态
 *    目前零实例，凭空禁会造误报。
 * 3. **不判键名是否登记**：Registry 键是否在白名单/是否被平台识别是另一件事，本条只管语法。
 */
class RegistryIsBacktickGuardTest {

    /**
     * 判定内核：返回 `路径:行号` 的违规点集合。
     *
     * @param files `(显示路径, 涂白后源码)`。
     */
    internal fun bareRegistryIsViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            for (m in BARE_IS.findAll(code)) {
                val line = LessonsSourceScan.lineOf(code, m.range.first)
                out += "$path:$line `Registry.is(` 少了反引号——`is` 是 Kotlin 关键字，" +
                    "写成 Registry.`is`(key, default)（否则 compileKotlin 报 Cannot infer type for 'R' / " +
                    "Syntax error: Call has no callee，指向也不像这行）"
            }
        }
        return out
    }

    /** 正对照：合法写法（反引号）的命中数——用于证明扫描器不是瞎的。 */
    internal fun legalRegistryIsCount(files: List<Pair<String, String>>): Int =
        files.sumOf { (_, code) -> LEGAL_FORM.findAll(code).count() }

    @Test
    fun `读Registry的is必须加反引号`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        // 正对照（L14 口径：判「没有」之前先证明接口是好的）：合法的反引号写法必须看得见。
        val legal = legalRegistryIsCount(files)
        assertTrue(
            "正对照失败：合法的 `Registry.`is`(…)` 只数到 $legal 处（应 ≥ 5）——" +
                "扫描器自身失准时，「零违规」不能当合规证据",
            legal >= 5,
        )
        val violations = bareRegistryIsViolations(files)
        assertTrue(
            "L81：Registry 读取漏了反引号（`is` 是关键字，编译报错指向不像这行）。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：裸形态必红、反引号形态不误报、字符串/KDoc 里提及不误报。 */
    @Test
    fun `自证_裸Registry点is必被点名而反引号与注释不误报`() {
        val bare = """
            internal object Synthetic {
                fun enabled(): Boolean = Registry.is("synthetic.key", true)
            }
        """.trimIndent()
        val bad = bareRegistryIsViolations(listOf("synthetic/Bare.kt" to LessonsSourceScan.codeOnly(bare)))
        assertEquals("裸 `.is(` 必须被点名（实际 $bad）", 1, bad.size)
        assertTrue("命中要指出行号与修法：$bad", bad[0].startsWith("synthetic/Bare.kt:2") && bad[0].contains("反引号"))

        val backticked = """
            internal object Synthetic {
                fun enabled(): Boolean = runCatching { Registry.`is`("synthetic.key", true) }.getOrDefault(true)
            }
        """.trimIndent()
        assertTrue(
            "反引号写法不得误报：${bareRegistryIsViolations(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(backticked)))}",
            bareRegistryIsViolations(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(backticked))).isEmpty(),
        )
        assertEquals(
            "正对照必须数得到这一处合法写法",
            1,
            legalRegistryIsCount(listOf("synthetic/Ok.kt" to LessonsSourceScan.codeOnly(backticked))),
        )

        // 注释与字符串里提及 API 不算违规（仓内 KDoc 就是这么写教训的）
        val mentioned = """
            internal object Synthetic {
                /** 测试缝：总开关（生产＝`Registry.is(KEY, true)`）。 */
                private const val HINT = "Registry.is(KEY, true)"
                fun enabled(): Boolean = true
            }
        """.trimIndent()
        assertTrue(
            "KDoc / 字符串里提及 Registry.is 不得判违规：" +
                "${bareRegistryIsViolations(listOf("synthetic/Mention.kt" to LessonsSourceScan.codeOnly(mentioned)))}",
            bareRegistryIsViolations(listOf("synthetic/Mention.kt" to LessonsSourceScan.codeOnly(mentioned))).isEmpty(),
        )
    }

    private companion object {
        /** 违规形态：`Registry` + 点 + **无**反引号的 `is` + 左括号。 */
        val BARE_IS = Regex("""\bRegistry\s*\.\s*is\s*\(""")

        /** 合法形态（正对照用）：`Registry.`is`(`（允许多余空白）。 */
        val LEGAL_FORM = Regex("""\bRegistry\s*\.\s*`is`\s*\(""")
    }
}
