package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **L116 守卫**：给「找 X」放宽候选时，必须同步收窄**候选角色**——只按结构特征判，链上每个方法都会被
 * 认成链的起点。
 *
 * ## 守什么
 *
 * `psi/WrapperLocator.kt` 的 `findWrapperFactoryCall` 找的是**链的起点**，它的候选集从「静态工厂」放宽
 * 到了 `isWrapperFactoryCall(it) || isWrapperReturningToolCall(it)`。放宽之后，返回类型这个结构特征对链上
 * **每个**方法都成立（`eq` 返回 `LambdaQueryChainWrapper`），所以角色收窄必须留在
 * `isWrapperReturningToolCall` 里，判据三条：
 *
 *  1. **名字白名单四段都在**：条件 / 联表 / MPJ 结构 / 终结点四族方法名必须先被排除
 *     （`CONDITION_CHAIN_METHOD_NAMES` / `JOIN_CHAIN_METHOD_NAMES` / `MPJ_STRUCTURE_METHOD_NAMES` /
 *     `chainTerminalMethodNames`）；
 *  2. **qualifier 静态类型判链延续**：`qualifierExpression` 的类型认作 Wrapper 即判「链延续」
 *     （自研链方法名千变万化，名字白名单挡不住这条）；
 *  3. **返回类型是最后一道**：`call.type` 的结构判定必须排在 qualifier 判定**之后**——顺序倒了等于
 *     结构特征优先，正是 D264 的病因。
 *
 * 反向面：`findWrapperFactoryCall` 自己不得直接看返回类型/`detectWrapperTypeDeep(…)`——候选必须经那两个
 * 谓词过一道（否则「收窄」被绕过）。
 *
 * ## 证据（L116，2026-11-28 D264 集成期）
 *
 * `findWrapperFactoryCall` 被放宽成 `isWrapperFactoryCall(it) || isWrapperReturningToolCall(it)`，后者当时
 * 只有「不是工厂方法 + 返回类型是 Wrapper」两条。`ChainWrappers.lambdaQueryChain(m).eq(...).one()` 在
 * master 上绿了几百天，集成后 `WHERE id = 1001` **整条消失**。锚点位决定读数这点最迷惑人：锚点落链首
 * 得到 `[eq]`，落 `eq`/`one` 得到 `[]`——读数差异由锚点位置而非代码语义决定。
 *
 * ## 不守什么（不扩大）
 *
 * 1. **不判白名单内容是否完备**（`eq` 漏没漏、`one` 算不算终点）：那是语义，靠 `WrapperLocator` 的
 *    平台无关用例（`testPlainMethodChainNotMisdetected` 等）覆盖。
 * 2. **不判 `isSqlCandidate` / `isChainHeadCall`**：L116 的修复刻意**不动**那四个入口（计划 §六之二 高区），
 *    本条只钉被放宽的这条预览路径。
 */
class WrapperFactoryRoleNarrowingGuardTest {

    /** 判定内核：返回 `路径:行号` 的违规点集合。 */
    internal fun roleNarrowingViolations(files: List<Pair<String, String>>): List<String> {
        val out = ArrayList<String>()
        for ((path, code) in files) {
            if (!path.endsWith(LOCATOR_FILE)) continue
            val fns = LessonsSourceScan.fnSites(code)
            val widening = fns.firstOrNull { it.name == "isWrapperReturningToolCall" }
            if (widening == null) {
                out += "$path:1 找不到 `isWrapperReturningToolCall`——候选角色收窄的唯一落点没了，" +
                    "先修守卫（函数改名/挪走后这条判据会静默空转）"
                continue
            }
            val body = widening.body
            val missing = ROLE_NARROWING.filterNot { body.contains(it) }
            if (missing.isNotEmpty()) {
                out += "$path:${widening.line} `isWrapperReturningToolCall` 少了角色收窄：${missing.joinToString("/")}——" +
                    "L116：「返回 Wrapper」这个结构特征对链上**每个**方法都成立（`eq` 也返回 " +
                    "`LambdaQueryChainWrapper`），不收窄就会把链中间/末端认成起点，" +
                    "`ChainWrappers.lambdaQueryChain(m).eq(...).one()` 的 WHERE 会整条消失"
            }
            val qualifierAt = body.indexOf("qualifierExpression")
            val returnTypeAt = body.indexOf("call.type")
            if (qualifierAt < 0 || returnTypeAt < 0) {
                out += "$path:${widening.line} `isWrapperReturningToolCall` 的判据顺序看不出来" +
                    "（qualifier=$qualifierAt / call.type=$returnTypeAt）——L116：先 qualifier 静态类型、" +
                    "返回类型只能是最后一道，顺序倒了等于结构特征优先"
            } else if (returnTypeAt < qualifierAt) {
                out += "$path:${widening.line} `isWrapperReturningToolCall` 先判返回类型再判 qualifier " +
                    "($returnTypeAt < $qualifierAt)——L116：顺序倒了，链延续会被结构特征抢先认领"
            }
            val finder = fns.firstOrNull { it.name == "findWrapperFactoryCall" }
            if (finder == null) {
                out += "$path:1 找不到 `findWrapperFactoryCall`——放宽的入口改名了，先修守卫"
            } else if (finder.body.contains("detectWrapperTypeDeep(") || finder.body.contains("call.type")) {
                out += "$path:${finder.line} `findWrapperFactoryCall` 自己看返回类型/`detectWrapperTypeDeep(…)`——" +
                    "L116：放宽的候选必须经 `isWrapperFactoryCall` / `isWrapperReturningToolCall` 过角色收窄，" +
                    "入口自己判结构等于绕过收窄"
            }
        }
        return out
    }

    /** 正对照：四段名字白名单在收窄函里真实出现的处数（0 时「零违规」不是证据）。 */
    internal fun roleNarrowingMarkers(files: List<Pair<String, String>>): Int =
        files.filter { it.first.endsWith(LOCATOR_FILE) }.sumOf { (_, code) ->
            val body = LessonsSourceScan.fnSites(code).firstOrNull { it.name == "isWrapperReturningToolCall" }?.body ?: ""
            ROLE_NARROWING.count { body.contains(it) }
        }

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
            "正对照失败：角色收窄的四段标记只数到 ${roleNarrowingMarkers(files)} 处（应 = 4）——扫描器失准",
            roleNarrowingMarkers(files) == ROLE_NARROWING.size,
        )
        val violations = roleNarrowingViolations(files)
        assertTrue(
            "L116：放宽了「找链起点」的候选却没同步收窄角色。违规 ${violations.size} 处：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 自证：缺一段名字白名单必红、顺序倒置必红、入口自己看结构必红、完整形态不误报。 */
    @Test
    fun `自证_缺名字白名单与顺序倒置与入口绕过各必红而完整形态不误报`() {
        val full = """
            private fun isWrapperReturningToolCall(call: PsiMethodCallExpression): Boolean {
                if (isWrapperFactoryCall(call)) return false
                val name = call.methodExpression.referenceName ?: return false
                if (name in CONDITION_CHAIN_METHOD_NAMES) return false
                if (name in JOIN_CHAIN_METHOD_NAMES) return false
                if (name in MPJ_STRUCTURE_METHOD_NAMES) return false
                if (name in chainTerminalMethodNames) return false
                val qualifier = call.methodExpression.qualifierExpression
                if (qualifier != null && detectWrapperTypeDeep(qualifier.type) != null) return false
                val returnType = call.type ?: return false
                return detectWrapperTypeDeep(returnType) != null
            }

            private fun findWrapperFactoryCall(anchor: PsiElement): PsiMethodCallExpression? {
                return collect(anchor).firstOrNull { isWrapperFactoryCall(it) || isWrapperReturningToolCall(it) }
            }
        """.trimIndent()
        assertTrue(
            "完整形态不得误报：${roleNarrowingViolations(listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(full)))}",
            roleNarrowingViolations(listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(full))).isEmpty(),
        )
        assertEquals(
            "正对照必须数得到四段名字白名单",
            ROLE_NARROWING.size,
            roleNarrowingMarkers(listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(full))),
        )

        val missingTerminal = full.replace("if (name in chainTerminalMethodNames) return false", "")
        val missingHits = roleNarrowingViolations(
            listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(missingTerminal)),
        )
        assertEquals("缺终结点白名单必须被点名（实际 $missingHits）", 1, missingHits.size)
        assertTrue("命中要指出缺哪一段：$missingHits", missingHits[0].contains("chainTerminalMethodNames"))

        // 样本按 `trimIndent()` 之后的真实缩进改（函数体 4 空格、体内 8 空格）：缩进写错时 replace 静默
        // 不生效，样本原封不动，于是「顺序倒置必红」这条断言测的是完整形态——2026-11-30 实测踩过。
        val reversed = full
            .replace(
                "    val qualifier = call.methodExpression.qualifierExpression\n" +
                    "    if (qualifier != null && detectWrapperTypeDeep(qualifier.type) != null) return false\n" +
                    "    val returnType = call.type ?: return false",
                "    val returnType = call.type ?: return false\n" +
                    "    val qualifier = call.methodExpression.qualifierExpression",
            )
        assertTrue("样本构造失效：顺序倒置的样本没改到（replace 未命中）", reversed != full)
        val reversedHits = roleNarrowingViolations(listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(reversed)))
        assertTrue("顺序倒置必须被点名（实际 $reversedHits）", reversedHits.any { it.contains("顺序倒了") })

        val bypass = full.replace(
            "firstOrNull { isWrapperFactoryCall(it) || isWrapperReturningToolCall(it) }",
            "firstOrNull { detectWrapperTypeDeep(it.type) != null }",
        )
        val bypassHits = roleNarrowingViolations(listOf("syn/psi/$LOCATOR_FILE" to LessonsSourceScan.codeOnly(bypass)))
        assertTrue("入口自己判结构必须被点名（实际 $bypassHits）", bypassHits.any { it.contains("绕过") })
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
