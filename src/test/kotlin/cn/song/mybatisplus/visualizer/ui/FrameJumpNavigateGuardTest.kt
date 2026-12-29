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
 * - 规则二：出口函数体必须含 `runInWriteIntent`（T-UsageViolations P6 起写意图语境唯一入口是
 *   `PlatformCompatApi.runInWriteIntent` 反射壳）且仍在调 `navigate`——包壳被摘掉或出口被架空
 *   都会红（反向验证口径：摘掉 `runInWriteIntent` ⇒ 本类必红）；且出口体内**不得**再出现
 *   `WriteIntentReadAction` 直调（verifier 按字节码引用计数，直调会被记一次 experimental usage）。
 * - 规则三：`executeFrameJump` 里三处 PSI 导航（`AtLine` 兜底 / `AtMethod` / `AtClass`）全部
 *   改走出口——任一处回退成裸调都会让出口形同虚设（规则一仍绿，故必须单独钉）。
 * - 规则四（T-FrameJumpReadAction S1 **第一段**，2026-12-02 补）：`planFrameJump` 内**不得直接调用**
 *   `resolveFrameTarget`，必须经后台读动作（`ReadAction.nonBlocking`）委派给专门的解析函数，并用
 *   `finishOnUiThread` 回 EDT 导航/发通知。规则一~三只管「导航在 EDT 的写意图读动作内」，管不住
 *   **解析**——`findClass` 在 EDT 上访问索引是另一条独立禁令（`Slow operations are prohibited on EDT`，
 *   2026.2.1 沙盒 **201 次**，栈为 `planFrameJump → resolveFrameTarget → findPsiClass → findClass`），
 *   包 `ReadAction.compute` 也压不住。两条禁令必须各有一条规则钉住，否则只修一条另一条照旧复发。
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
            "$EXIT_FUNCTION 丢失 $WRITE_INTENT_TOKEN 包装——裸调 navigate 会在 2026.x 抛" +
                "`Read access is allowed from inside read-action only`（平台报错原文点名 " +
                "WriteIntentReadAction），异常被 Swing 回调吞掉 ⇒ 逐帧跳转静默失效。" +
                "写意图语境唯一入口是 util/PlatformCompatApi.$WRITE_INTENT_TOKEN 反射壳",
            WRITE_INTENT_TOKEN in bodyText,
        )
        assertTrue(
            "$EXIT_FUNCTION 出现 $WIRA_TOKEN 直调——该类是 @ApiStatus.Experimental，verifier 按" +
                "**字节码引用**计数，直调会被记一次 experimental usage（243 口径 12 处清零目标）。" +
                "必须走 PlatformCompatApi.$WRITE_INTENT_TOKEN（字符串类名不进常量池，不计 usage）",
            WIRA_TOKEN !in bodyText,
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

    @Test
    fun 规则四_解析必须在后台读动作里_planFrameJump不得直调解析函数() {
        val masked = targetSource()
        val body = functionBodyRange(masked, PLAN_FUNCTION)
        assertTrue(
            "$TARGET_FILE 的 $PLAN_FUNCTION 函数体定位失败——函数改名后本守卫须同步跟进",
            body != null,
        )
        val bodyText = masked.substring(body!!.first, body.last + 1)
        assertTrue(
            "$PLAN_FUNCTION 直接调用 $RESOLVE_TOKEN —— 解析又回到 EDT 上了。$RESOLVE_TOKEN 会走 " +
                "`JavaPsiFacade.findClass` → `StubIndex` → `FileBasedIndexImpl.ensureUpToDate`，" +
                "EDT 上访问索引触发 `Slow operations are prohibited on EDT`（2026.2.1 沙盒 201 次，" +
                "栈为 planFrameJump → resolveFrameTarget → findPsiClass）。包 `ReadAction.compute` 不管用：" +
                "读动作只解决「读访问」，解决不了「EDT 上碰索引」。解析必须经 $PLAN_FUNCTION 里的 " +
                "$NB_TOKEN 派到后台（委派 $READ_FUNCTION），回 EDT 只做导航与轻通知",
            RESOLVE_TOKEN !in bodyText,
        )
        assertTrue(
            "$PLAN_FUNCTION 丢失后台读动作 $NB_TOKEN —— 解析退回 EDT 后，2026.2.1 沙盒那 201 次 " +
                "`Slow operations are prohibited on EDT`（含 findPsiClass:215）会原样复发",
            NB_TOKEN in bodyText,
        )
        assertTrue(
            "$PLAN_FUNCTION 丢失 $FINISH_TOKEN —— 异步解析的结果必须回 EDT 再导航/发通知：" +
                "导航走写意图读动作、Notification 通知，两者都是 EDT 语义",
            FINISH_TOKEN in bodyText,
        )
        assertTrue(
            "$PLAN_FUNCTION 的后台 lambda 不再委派 $READ_FUNCTION —— 解析若挪到别处，就不在这个" +
                "后台读动作的覆盖范围内了（$NB_TOKEN 成了摆设，规则四另两条也会被绕过）",
            "$READ_FUNCTION(" in bodyText,
        )
        val readBody = functionBodyRange(masked, READ_FUNCTION)
        assertTrue(
            "$TARGET_FILE 的 $READ_FUNCTION 函数体定位失败——函数改名后本守卫须同步跟进",
            readBody != null,
        )
        assertTrue(
            "$READ_FUNCTION 里没有 $RESOLVE_TOKEN —— 后台读动作的 lambda 必须真的做解析，" +
                "否则「解析在后台」只是名义上的（本守卫按花括号取函数体：若把它改写成表达式体 " +
                "`fun $READ_FUNCTION(...) = …`，守卫取不到函数体会在这里红——请改回块体）",
            RESOLVE_TOKEN in masked.substring(readBody!!.first, readBody.last + 1),
        )
    }

    @Test
    fun 规则五_写意图重载选型已收进反射壳_出口不得再带类型实参() {
        val masked = targetSource()
        val body = functionBodyRange(masked, EXIT_FUNCTION)
        assertTrue(
            "$TARGET_FILE 的 $EXIT_FUNCTION 函数体定位失败——函数改名后本守卫须同步跟进",
            body != null,
        )
        val bodyText = masked.substring(body!!.first, body.last + 1)
        assertTrue(
            "$EXIT_FUNCTION 出现带类型实参的 `$WIRA_TYPED_RUN_TOKEN…`——2026.3 的 $WIRA_TOKEN 只有 " +
                "run(Runnable) 与 runThrowable(ThrowableRunnable)，`run(ThrowableRunnable)` 自 262 起改名，" +
                "写成 `run<RuntimeException> { … }` 会让字节码引用 run(ThrowableRunnable)，在 2026.3 运行期" +
                "直接 NoSuchMethodError（被 catch(Throwable) 兜成「只打开文件、不落方法」的静默降级）",
            WIRA_TYPED_RUN_TOKEN !in bodyText,
        )
        assertTrue(
            "$EXIT_FUNCTION 又直调了 $WIRA_TOKEN——T-UsageViolations P6 起必须走 " +
                "PlatformCompatApi.$WRITE_INTENT_TOKEN 反射壳（重载选型也收在壳里：壳只反射 " +
                "243~263 四版交集的 compute(Computable)，解析不到才降级写动作）",
            WIRA_TOKEN !in bodyText,
        )
    }

    @Test
    fun 规则六_导航元素必须在后台预热_否则EDT访问索引() {
        val masked = targetSource()
        val body = functionBodyRange(masked, RESOLVE_UNDER_READ_FUNCTION)
        assertTrue(
            "$TARGET_FILE 的 $RESOLVE_UNDER_READ_FUNCTION 函数体定位失败——函数改名后本守卫须同步跟进",
            body != null,
        )
        val bodyText = masked.substring(body!!.first, body.last + 1)
        assertTrue(
            "$RESOLVE_UNDER_READ_FUNCTION 没有预热 navigationElement（应调 $WARM_FUNCTION）。" +
                "navigate() 内部的 EditSourceUtil.canNavigate 会取 getNavigationElement()，" +
                "对 jar 内 .class 那一步要查 source mirror → 加载源码 stub → 索引访问；" +
                "EDT 上做这件事会被 SlowOperations 判红并记「Plugin to blame: MyBatis SQL Visualizer」" +
                "（2026-12-02 10:51 用户沙盒实测，栈顶 FileBasedIndexImpl.ensureUpToDate）。" +
                "在后台读动作里先取一次可把结果写进 PsiDependentCache，EDT 侧命中缓存即不再碰索引",
            WARM_FUNCTION in bodyText,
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
    fun 自证_带类型实参的写意图读动作必被抓() {
        val synthetic = """
            private fun navigatePsiUnderWriteIntent(element: Navigatable?) {
                if (element == null) return
                WriteIntentReadAction.run<RuntimeException> { element.navigate(true) }
            }
        """.trimIndent()
        val masked = maskNonCode(synthetic)
        val body = functionBodyRange(masked, EXIT_FUNCTION)
        assertTrue("自证样本的 $EXIT_FUNCTION 函数体定位失败", body != null)
        val bodyText = masked.substring(body!!.first, body.last + 1)
        assertTrue(
            "自证：`$WIRA_TYPED_RUN_TOKEN…` 形态必须被规则五抓到（该重载 262 起改名 runThrowable，" +
                "2026.3 运行期 NoSuchMethodError）",
            WIRA_TYPED_RUN_TOKEN in bodyText,
        )
        assertTrue(
            "自证：带类型实参形态不得被误判成交集重载 `$WIRA_RUN_RUNNABLE_TOKEN…`",
            WIRA_RUN_RUNNABLE_TOKEN !in bodyText,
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
            "自证：出口函数体缺 $WRITE_INTENT_TOKEN 时规则二必须能判别出来（反向验证口径）",
            WRITE_INTENT_TOKEN !in masked.substring(body!!.first, body.last + 1),
        )
    }

    @Test
    fun 自证_解析留在EDT必被抓_后台读动作形态放行() {
        // 反向验证口径（T-FrameJumpReadAction S1 第一段）：把后台执行改回 EDT 直调 ⇒ 规则四必红
        val onEdt = """
            internal fun planFrameJump(project: Project?, frame: StackFrameEntry) {
                val target = resolveFrameTarget(project!!, frame)
                openFrameJump(project, buildFrameJumpPlan(frame, target))
            }
        """.trimIndent()
        val edtMasked = maskNonCode(onEdt)
        val edtBody = functionBodyRange(edtMasked, PLAN_FUNCTION)
        assertTrue("自证样本的 $PLAN_FUNCTION 函数体定位失败", edtBody != null)
        val edtText = edtMasked.substring(edtBody!!.first, edtBody.last + 1)
        assertTrue(
            "自证：EDT 直调 $RESOLVE_TOKEN 时规则四必须能判别出来（否则守卫对这次回归是瞎的）",
            RESOLVE_TOKEN in edtText,
        )
        assertTrue("自证：合成样本无 $NB_TOKEN 时必须判得出来", NB_TOKEN !in edtText)

        // 生产形态（后台解析 + 回 EDT）必须放行——否则守卫会逼人改回错误写法
        val background = """
            internal fun planFrameJump(project: Project?, frame: StackFrameEntry) {
                ReadAction.nonBlocking<FrameJumpPlan?> { planFrameJumpUnderRead(project!!, frame) }
                    .finishOnUiThread(ModalityState.any()) { plan -> deliverFrameJump(project, plan, null) }
                    .submit(AppExecutorUtil.getAppExecutorService())
            }
        """.trimIndent()
        val bgMasked = maskNonCode(background)
        val bgBody = functionBodyRange(bgMasked, PLAN_FUNCTION)
        assertTrue("自证样本的 $PLAN_FUNCTION 函数体定位失败", bgBody != null)
        val bgText = bgMasked.substring(bgBody!!.first, bgBody.last + 1)
        assertTrue("自证：后台形态不得被判成「EDT 直调解析」", RESOLVE_TOKEN !in bgText)
        assertTrue("自证：后台形态须含 $NB_TOKEN", NB_TOKEN in bgText)
        assertTrue("自证：后台形态须含 $FINISH_TOKEN", FINISH_TOKEN in bgText)
        assertTrue("自证：后台形态须委派 $READ_FUNCTION", "$READ_FUNCTION(" in bgText)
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

    /** 在掩码文本上按函数**声明**定位函数体 `{…}` 下标区间；找不到返回 null。 */
    private fun functionBodyRange(masked: String, functionName: String): IntRange? {
        // k2j 适配：生产树为 .java。必须匹配「返回类型 + 方法名(」的声明形态，
        // 不能退到「<名>(」首个出现——那会命中调用点（如 openFrameJump 里的
        // executeFrameJump(project, plan)），切出的是调用点的 if/try 块而非方法体，
        // 规则一/三会因定位错函数而误报。Kotlin 合成样本仍按 `fun <名>(` 匹配。
        val declaration = Regex(
            "(?:fun\\s+|(?:private|public|protected|static|final|internal|synchronized)\\s+" +
                "(?:[\\w<>\\[\\],?\\s]+\\s+)?)${Regex.escape(functionName)}\\s*\\(",
        )
        val at = declaration.find(masked)?.range?.first ?: return null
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
        private const val TARGET_FILE = "ui/FrameJumpAnchor.java"
        private const val NAVIGATE_TOKEN = ".navigate("
        private const val WIRA_TOKEN = "WriteIntentReadAction"

        /** T-UsageViolations P6：写意图语境唯一合法入口（`util/PlatformCompatApi` 的反射壳）。 */
        private const val WRITE_INTENT_TOKEN = "runInWriteIntent"

        /** 跨平台交集重载：2024.3.7.1 与 2026.3 都有 `run(Runnable)`；
         *  Kotlin 形态 `run(Runnable { … })`，Java 形态 `run((Runnable) () -> …)`。 */
        private const val WIRA_RUN_RUNNABLE_TOKEN = "WriteIntentReadAction.run("

        /** 带类型实参的 `run<…>` 形态：262 起该重载改名 `runThrowable`，运行期 NoSuchMethodError。 */
        private const val WIRA_TYPED_RUN_TOKEN = "WriteIntentReadAction.run<"
        private const val OFD_TOKEN = "OpenFileDescriptor"
        private const val EXIT_FUNCTION = "navigatePsiUnderWriteIntent"
        private const val EXECUTE_FUNCTION = "executeFrameJump"

        /** 规则四：跳转入口 / 它的后台解析本体 / 后台读动作与回 EDT 的两个令牌 / 解析函数令牌。 */
        private const val PLAN_FUNCTION = "planFrameJump"
        private const val READ_FUNCTION = "planFrameJumpUnderRead"
        private const val RESOLVE_TOKEN = "resolveFrameTarget("
        private const val NB_TOKEN = "ReadAction.nonBlocking"
        private const val FINISH_TOKEN = "finishOnUiThread"

        /** 规则六：后台预热导航元素的唯一出口（EDT 侧靠它的缓存避开索引访问）。 */
        private const val WARM_FUNCTION = "warmNavigationElement"

        /** 规则六的被检函数：预热发生在解析本体里（后台读动作内）。 */
        private const val RESOLVE_UNDER_READ_FUNCTION = "resolveFrameTargetUnderRead"
    }
}
