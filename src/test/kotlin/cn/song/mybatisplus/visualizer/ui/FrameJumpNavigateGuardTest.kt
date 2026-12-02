package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.convention.BannedApiScanSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 逐帧跳转的 PSI 导航守卫（T-FrameJumpReadAction S3，2026-12-02）。
 *
 * ## 要防的形态
 *
 * 在 EDT 上**裸调** `PsiElement.navigate(true)`。2026.x 的 `navigate` 内部会对编译类做
 * source-mirror 懒解析（`ClsMethodImpl.getSourceMirrorMethod` → erasure → resolve →
 * `JavaPsiFacade.findClass`），需要读访问 → `ThreadingAssertions` 抛
 * `RuntimeExceptionWithAttachments: Read access is allowed from inside read-action only`
 * → 异常落在 Swing 鼠标回调里被吞 ⇒ **点了什么都不发生**。2026-12-02 用户 2026.3 真机
 * `idea.log` 里该断言 **78 次**、`Plugin to blame: MyBatis SQL Visualizer` **19 次**、
 * 栈直指 `FrameJumpAnchorKt.openFrameJump(FrameJumpAnchor.kt:314)` **22 次**；
 * 上一轮（`711b82911`）只把类/方法**解析**包进 `ReadAction`，漏掉的正是 `navigate` 自身那次解析。
 *
 * ## 规则
 *
 * - 规则一：`ui/FrameJumpAnchor.kt` 里 `.navigate(` 只允许出现在两类位置——① 唯一出口
 *   `navigatePsiUnderWriteIntent` 的函数体内；② 接收者是 `OpenFileDescriptor(...)` 的调用
 *   （走 `OpenFileDescriptor.navigate`，不做 PSI 解析，2026.x 无断言）。
 * - 规则二：出口函数体必须含 `WriteIntentReadAction` 且仍在调 `navigate`——包壳被摘掉或出口被架空
 *   都会红（反向验证口径：摘掉 `WriteIntentReadAction.run` ⇒ 本类必红）。
 * - 规则三：`executeFrameJump` 里三处 PSI 导航（`AtLine` 兜底 / `AtMethod` / `AtClass`）全部
 *   改走出口——任一处回退成裸调都会让出口形同虚设（规则一仍绿，故必须单独钉）。
 *
 * ## 已知边界（只漏报不误报）
 *
 * 1. 只扫 `ui/FrameJumpAnchor.kt`：其它文件若也出现裸调 PSI `navigate` 不在本守卫面内
 *    （当前仓内仅本文件有该形态）。
 * 2. 判定按**掩码文本**（注释与字符串内容涂白）做，KDoc 里的 `[PsiMethod.navigate]` 之类指称
 *    不参与判定；同理，写在注释里的「反面示例」不会误报。
 * 3. 「接收者是 `OpenFileDescriptor(...)`」按**字面形态**识别：若哪天把描述符先赋给变量再
 *    `.navigate(true)`，规则一会误报——这是刻意的（宁可让人来解释，也不放过裸调 PSI 导航）。
 */
class FrameJumpNavigateGuardTest : BannedApiScanSupport() {

    // ------------------------------------------------------------------
    // 生产站点规则
    // ------------------------------------------------------------------

    @Test
    fun 规则一_裸调navigate只允许出现在写意图读动作出口内() {
        val masked = targetSource()
        val exitBody = functionBodyRange(masked, EXIT_FUNCTION)
        assertTrue(
            "$TARGET_FILE 的 $EXIT_FUNCTION 函数体定位失败——函数改名后本守卫须同步跟进",
            exitBody != null,
        )
        val offenders = navigateCallOffsets(masked).filter { offset ->
            offset !in exitBody!! && openFileDescriptorReceiverStart(masked, offset) == null
        }
        assertTrue(
            "$TARGET_FILE 出现裸调 PSI `.navigate(`（行 ${offenders.map { lineOf(masked, it) }}）。" +
                "裸调 navigate 会在 2026.x 抛读动作断言——平台在 navigate 内部解析 source mirror 时" +
                "要求读访问，异常被 Swing 回调吞掉 ⇒ 点击无反应（2026.3 用户 idea.log 78 次 " +
                "`Read access is allowed from inside read-action only`，栈直指 openFrameJump:314）。" +
                "PSI 导航必须走 $EXIT_FUNCTION（内部 WriteIntentReadAction.run）；" +
                "仅 `$OFD_TOKEN(...).navigate(true)` 允许裸调（不做 PSI 解析，无断言）",
            offenders.isEmpty(),
        )
    }

    @Test
    fun 规则二_导航出口必须包写意图读动作() {
        val masked = targetSource()
        val body = functionBodyRange(masked, EXIT_FUNCTION)
        assertTrue(
            "$TARGET_FILE 的 $EXIT_FUNCTION 函数体定位失败——函数改名后本守卫须同步跟进",
            body != null,
        )
        val bodyText = masked.substring(body!!.first, body.last + 1)
        assertTrue(
            "$EXIT_FUNCTION 丢失 $WIRA_TOKEN 包装——裸调 navigate 会在 2026.x 抛" +
                "`Read access is allowed from inside read-action only`（平台报错原文点名 " +
                "WriteIntentReadAction），异常被 Swing 回调吞掉 ⇒ 逐帧跳转静默失效",
            WIRA_TOKEN in bodyText,
        )
        assertTrue(
            "$EXIT_FUNCTION 不再调 `.navigate(`——出口被架空后规则一/规则二都会静默恒绿，" +
                "导航可能已改走别的（未包读动作的）路径",
            NAVIGATE_TOKEN in bodyText,
        )
    }

    @Test
    fun 规则三_三处PSI导航全部改走唯一出口() {
        val masked = targetSource()
        val body = functionBodyRange(masked, EXECUTE_FUNCTION)
        assertTrue(
            "$TARGET_FILE 的 $EXECUTE_FUNCTION 函数体定位失败——函数改名后本守卫须同步跟进",
            body != null,
        )
        val bodyText = masked.substring(body!!.first, body.last + 1)
        val calls = bodyText.split("$EXIT_FUNCTION(").size - 1
        assertTrue(
            "$EXECUTE_FUNCTION 里走出口的 PSI 导航只剩 $calls 处（应 ≥3：AtLine 的 psiClass 兜底 / " +
                "AtMethod / AtClass）——任一处回退成裸调 navigate，2026.x 上该档帧就又变成「点了没反应」",
            calls >= 3,
        )
    }

    // ------------------------------------------------------------------
    // 判定内核自证（合成源码直接喂判定函数）
    // ------------------------------------------------------------------

    @Test
    fun 自证_合成裸调navigate必被抓() {
        val synthetic = """
            private fun navigateTo(element: PsiElement?) {
                element?.navigate(true)
            }

            private fun navigatePsiUnderWriteIntent(element: PsiElement?) {
                if (element == null) return
                WriteIntentReadAction.run<RuntimeException> { element.navigate(true) }
            }
        """.trimIndent()
        val masked = maskNonCode(synthetic)
        val exitBody = functionBodyRange(masked, EXIT_FUNCTION)
        assertTrue("自证样本的 $EXIT_FUNCTION 函数体定位失败", exitBody != null)
        val offenders = navigateCallOffsets(masked).filter { it !in exitBody!! }
        assertEquals(
            "合成样本里出口之外的裸调 navigate 必须被抓（守卫灵敏度自证），命中行：" +
                "${offenders.map { lineOf(masked, it) }}",
            1,
            offenders.size,
        )
    }

    @Test
    fun 自证_OpenFileDescriptor形态不得误报() {
        val synthetic = """
            private fun executeFrameJump(proj: Project, plan: FrameJumpPlan) {
                OpenFileDescriptor(proj, vf, line0, 0).navigate(true)
                runCatching { OpenFileDescriptor(proj, vf).navigate(true) }
            }
        """.trimIndent()
        val masked = maskNonCode(synthetic)
        val offenders = navigateCallOffsets(masked).filter { openFileDescriptorReceiverStart(masked, it) == null }
        assertTrue(
            "OpenFileDescriptor(...).navigate(true) 不做 PSI 解析、2026.x 无断言，不得误报为裸调（命中行：" +
                "${offenders.map { lineOf(masked, it) }}）",
            offenders.isEmpty(),
        )
    }

    @Test
    fun 自证_出口缺写意图读动作必被抓() {
        val synthetic = """
            private fun navigatePsiUnderWriteIntent(element: PsiElement?) {
                if (element == null) return
                element.navigate(true)
            }
        """.trimIndent()
        val masked = maskNonCode(synthetic)
        val body = functionBodyRange(masked, EXIT_FUNCTION)
        assertTrue("自证样本的 $EXIT_FUNCTION 函数体定位失败", body != null)
        assertTrue(
            "自证：出口函数体缺 $WIRA_TOKEN 时规则二必须能判别出来（反向验证口径）",
            WIRA_TOKEN !in masked.substring(body!!.first, body.last + 1),
        )
    }

    // ------------------------------------------------------------------
    // 扫描夹具
    // ------------------------------------------------------------------

    /** `ui/FrameJumpAnchor.kt` 的**掩码**文本（注释/字符串涂白、保长保行——行号与原文一致）。 */
    private fun targetSource(): String {
        val (path, text) = rawMainSources().firstOrNull { it.first.endsWith(TARGET_FILE) }
            ?: error("未定位到 $TARGET_FILE（路径改名后本守卫须同步跟进）")
        return maskNonCode(text).also { masked ->
            assertTrue("$path 掩码后长度异常（掩码实现漂移？）", masked.isNotEmpty())
        }
    }

    /** 掩码文本里所有 `.navigate(` 的出现下标。 */
    private fun navigateCallOffsets(masked: String): List<Int> {
        val out = ArrayList<Int>()
        var idx = masked.indexOf(NAVIGATE_TOKEN)
        while (idx >= 0) {
            out.add(idx)
            idx = masked.indexOf(NAVIGATE_TOKEN, idx + NAVIGATE_TOKEN.length)
        }
        return out
    }

    /** 在掩码文本上按 `fun <名字>(` 定位函数体 `{…}` 下标区间；找不到返回 null。 */
    private fun functionBodyRange(masked: String, functionName: String): IntRange? {
        val at = masked.indexOf("fun $functionName(")
        if (at < 0) return null
        val open = masked.indexOf('{', at)
        if (open < 0) return null
        val close = matchingDelimiter(masked, open, '{', '}')
        return if (close < 0) null else open..close
    }

    /**
     * `.navigate(` 的接收者是否是 `$OFD_TOKEN(...)` 形态：是则返回接收者起始下标，否则 null。
     * 从点号向左跳过空白，要求紧邻 `)`，再向左配平到配对 `(`，取该括号前的标识符比对。
     */
    private fun openFileDescriptorReceiverStart(masked: String, dot: Int): Int? {
        var i = dot - 1
        while (i >= 0 && masked[i].isWhitespace()) i--
        if (i < 0 || masked[i] != ')') return null
        var depth = 0
        var j = i
        while (j >= 0) {
            when (masked[j]) {
                ')' -> depth++
                '(' -> {
                    depth--
                    if (depth == 0) break
                }
            }
            j--
        }
        if (j < 0) return null
        var nameStart = j
        while (nameStart > 0 && (masked[nameStart - 1].isLetterOrDigit() || masked[nameStart - 1] == '_')) {
            nameStart--
        }
        return if (masked.substring(nameStart, j) == OFD_TOKEN) nameStart else null
    }

    private companion object {
        private const val TARGET_FILE = "ui/FrameJumpAnchor.kt"
        private const val NAVIGATE_TOKEN = ".navigate("
        private const val WIRA_TOKEN = "WriteIntentReadAction"
        private const val OFD_TOKEN = "OpenFileDescriptor"
        private const val EXIT_FUNCTION = "navigatePsiUnderWriteIntent"
        private const val EXECUTE_FUNCTION = "executeFrameJump"
    }
}
