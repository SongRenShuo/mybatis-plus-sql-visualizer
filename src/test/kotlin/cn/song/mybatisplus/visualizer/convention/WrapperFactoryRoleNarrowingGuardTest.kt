package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L116 守卫（2026-11-30 收窄）**：给「找 X」放宽候选时，必须同步收窄**候选角色**——只按结构特征判，
 * 链上每个方法都会被认成链的起点。
 *
 * ## 守什么
 *
 * `psi/WrapperLocator.kt` 的 `findWrapperFactoryCall` 把候选集从「静态工厂」放宽到
 * `isWrapperFactoryCall(it) || isWrapperReturningToolCall(it)`。放宽之后，「返回类型是 Wrapper」这个结构特征
 * 对链上**每个**方法都成立（`eq` 返回 `LambdaQueryChainWrapper`），角色收窄因此必须落在**四段名字白名单**
 * 上：条件 / 联表 / MPJ 结构 / 终结点四族方法名先被排除。本守卫只钉两件可注入合成源码的事：
 *
 *  1. **四段常量必须存在**：四段名字在 `WrapperLocator.kt` 里各自声明成 `val X: Set<String>`；
 *  2. **每段必须真被用作过滤**：文件里出现 `in X` / `X.contains(` / `X.any` 之一。常量留着却没人引用＝
 *     收窄已经不在判据里，而守卫会静默变绿——这条是「存在」的反向面。
 *
 * ## 为什么收窄（2026-11-30）
 *
 * 收窄前本守卫是**单个函数实现的快照**：要求四段名字出现在 `isWrapperReturningToolCall` 的**函数体**里、
 * 要求 `qualifierExpression` 出现在 `call.type` 之前、要求 `findWrapperFactoryCall` 不碰返回类型。三条都
 * 依赖「这一个函数的语句顺序与写法」，一次等价重构（`when (name) { in … -> }`、把判据抽成小函数、谓词
 * 改名）就整片变红，而真正的回归（某段白名单被删）与重构在读数上分不开——这就是「判据质量存疑」的来源。
 *
 * **顺序面退出了机器判据**（本仓实测）：四段名字在文件里的**首次使用序**不是固定序——
 * `chainTerminalMethodNames` 在 `WrapperLocator.kt:403` 就被用掉，早于收窄谓词里的
 * `CONDITION_CHAIN_METHOD_NAMES`（`:611`）。要在文本面判「谓词里的先后」就必须重新依赖函数体结构，那正是
 * 本轮要拆掉的东西。故按「收窄而不删」的兜底口径落成「常量集合存在 + 真被用作过滤」，先后语义移交
 * `WrapperLocator` 的平台无关行为用例：顺序倒了 `ChainWrappers.lambdaQueryChain(m).eq(…).one()` 的 WHERE
 * 整条消失，行为面必红。
 *
 * ## 证据（L116，2026-11-28 D264 集成期）
 *
 * `ChainWrappers.lambdaQueryChain(m).eq(...).one()` 在 master 上绿了几百天，集成后 `WHERE id = 1001`
 * **整条消失**。锚点位决定读数这点最迷惑人：锚点落链首得到 `[eq]`，落 `eq`/`one` 得到 `[]`——读数差异由
 * 锚点位置而非代码语义决定。
 *
 * ## 不守什么（不扩大）
 *
 * 1. **不判白名单内容是否完备**（`eq` 漏没漏、`one` 算不算终点）：那是语义，靠 `WrapperLocator` 的平台
 *    无关用例（`testPlainMethodChainNotMisdetected` 等）覆盖。
 * 2. **不判 `isSqlCandidate` / `isChainHeadCall`**：L116 的修复刻意**不动**那四个入口（计划 §六之二 高区）。
 * 3. **不判收窄谓词的函数名与语句顺序**：改名或抽函数不该红，见「为什么收窄」。
 */
class WrapperFactoryRoleNarrowingGuardTest {

    /** 判定内核：返回 `路径:行号` 的违规点集合（四段常量缺声明 / 常量成死代码）。 */
    internal fun roleNarrowingViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            if (!path.endsWith(LOCATOR_FILE)) continue
            for (name in ROLE_NARROWING) {
                if (!declared(code, name)) {
                    out += "$path:1 四段名字白名单缺「$name」的常量声明——候选角色收窄少一段，" +
                        "「返回 Wrapper」这个结构特征就会把链中段/末端认成起点（L116：`eq` 也返回 " +
                        "`LambdaQueryChainWrapper`），`ChainWrappers.lambdaQueryChain(m).eq(…).one()` 的 WHERE 会整条消失"
                } else if (!usedAsFilter(code, name)) {
                    out += "$path:1 四段名字白名单里的「$name」声明着却没人引用（无 `in $name` / " +
                        "`$name.contains(` / `$name.any`）——收窄已经不在判据里，这条守卫会静默变绿：" +
                        "要么把这段接回过滤，要么删掉它并同步本登记表"
                }
            }
        }
        return out
    }

    /** 正对照：四段里既**声明了**、也**真被用作过滤**的段数（< 4 时「零违规」不是证据）。 */
    internal fun roleNarrowingMarkers(files: List<Pair<String, String>>): Int =
        files.filter { it.first.endsWith(LOCATOR_FILE) }.sumOf { (_, code) ->
            ROLE_NARROWING.count { declared(code, it) && usedAsFilter(code, it) }
        }

    /** 四段白名单的常量声明形态（`val X: Set<String>`，修饰符可有可无）。 */
    private fun declared(code: String, name: String): Boolean =
        Regex("""(?m)^[ \t]*(?:(?:private|internal|public|protected)\s+)?val\s+$name\s*:\s*Set<String>""")
            .containsMatchIn(code)

    /** 「真被用作过滤」的三种形态；声明行本身不命中任何一种。 */
    private fun usedAsFilter(code: String, name: String): Boolean =
        Regex("""\bin\s+$name\b|\b$name\s*\.\s*(?:contains|any|none|all)\b""").containsMatchIn(code)

    @Test
    fun `放宽工厂候选必须同步收窄候选角色`() {
        val files = LessonsSourceScan.mainTexts()
        assertTrue(
            "扫描面异常：只读到 ${files.size} 个源文件（应 ≥ 400）——空扫描面下的 0 命中是空绿",
            files.size >= 400,
        )
        assertTrue(
            "扫描面异常：`$LOCATOR_FILE` 不在扫描面里——判据整体空转",
            files.any { it.first.endsWith(LOCATOR_FILE) },
        )
        assertTrue(
            "正对照失败：四段名字白名单只数到 ${roleNarrowingMarkers(files)} 段（应 = ${ROLE_NARROWING.size}）——扫描器失准",
            roleNarrowingMarkers(files) == ROLE_NARROWING.size,
        )
        val violations = roleNarrowingViolations(files)
        assertTrue(
            "L116：四段名字白名单缺段/成死代码。违规 ${violations.size} 处：\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：缺一段常量声明必红、常量声明着却没人用必红、四段齐备且都被用作过滤不误报。 */
    @Test
    fun `自证_缺常量声明与常量成死代码各必红而四段齐备不误报`() {
        val full = """
            private fun isWrapperReturningToolCall(call: PsiMethodCallExpression): Boolean {
                val name = call.methodExpression.referenceName ?: return false
                if (name in CONDITION_CHAIN_METHOD_NAMES) return false
                if (name in JOIN_CHAIN_METHOD_NAMES) return false
                if (name in MPJ_STRUCTURE_METHOD_NAMES) return false
                if (name in chainTerminalMethodNames) return false
                return true
            }

            private val MPJ_STRUCTURE_METHOD_NAMES: Set<String> = setOf("join")
            private val chainTerminalMethodNames: Set<String> = setOf("one")
            private val JOIN_CHAIN_METHOD_NAMES: Set<String> = setOf("leftJoin")
            private val CONDITION_CHAIN_METHOD_NAMES: Set<String> = setOf("eq")
        """.trimIndent()
        val sample = listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(full))
        assertTrue("四段齐备且都被用作过滤不得误报：${roleNarrowingViolations(sample)}", roleNarrowingViolations(sample).isEmpty())
        assertEquals(
            "正对照必须数得到四段（声明 + 真被用）",
            ROLE_NARROWING.size,
            roleNarrowingMarkers(sample),
        )

        // 样本按 `trimIndent()` 之后的真实缩进改（类外声明 0 空格、谓词体内 4 空格）：缩进写错时 replace
        // 静默不生效、样本原封不动，于是「缺声明必红」测的其实是完整形态（2026-11-30 实测踩过同类坑）。
        val missing = full.replace("private val chainTerminalMethodNames: Set<String> = setOf(\"one\")\n", "")
        assertTrue("样本构造失效：缺声明样本没改到", missing != full)
        val missingHits = roleNarrowingViolations(listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(missing)))
        assertEquals("缺一段常量声明必须被点名（实际 $missingHits）", 1, missingHits.size)
        assertTrue("命中要指出缺哪一段：$missingHits", missingHits[0].contains("chainTerminalMethodNames"))

        val dead = full.replace("    if (name in chainTerminalMethodNames) return false\n", "")
        assertTrue("样本构造失效：死代码样本没改到", dead != full)
        val deadHits = roleNarrowingViolations(listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(dead)))
        assertEquals("声明着却没人用必须被点名（实际 $deadHits）", 1, deadHits.size)
        assertTrue("命中要指出哪一段成了死代码：$deadHits", deadHits[0].contains("没人引用"))
    }

    private companion object {
        val LOCATOR_FILE = "psi/WrapperLocator.kt"

        /** 角色收窄的四段名字白名单（缺一即把链中段认成起点）。 */
        val ROLE_NARROWING = listOf(
            "CONDITION_CHAIN_METHOD_NAMES",
            "JOIN_CHAIN_METHOD_NAMES",
            "MPJ_STRUCTURE_METHOD_NAMES",
            "chainTerminalMethodNames",
        )
    }
}
