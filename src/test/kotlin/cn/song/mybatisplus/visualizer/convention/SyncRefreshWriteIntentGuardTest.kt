package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BGT 同步 VFS 刷新不得持有写意向锁；EDT 冷路径的 refresh 段必须裸调。
 *
 * ## 规则
 *
 * - 规则一：`prewarmExecTempFileInner`（BGT 预热链本体）函数体内不得再现 `WriteIntentReadAction`；
 * - 规则二：`createTempPsiFile`（**EDT 冷路径**）的 refresh 段必须**裸调**（不得再包 WIRA）且
 *   仍含 `refreshAndFindFileByIoFile`——T-UsageViolations P6 去锁后两支同形：`RefreshSessionImpl`
 *   的同步 refresh 自己会在 EDT 上开写动作（字节码实证），原 WIRA 包装只为拿一个
 *   `@ApiStatus.Experimental` 的类（verifier 按字节码引用计数，会记一次 experimental usage）；
 * - 规则三（全量扫描面）：全仓 main 源码中 WIRA `.compute` 块内含同步 refresh 的站点必须为 0
 *   （P6 前白名单只有 `execute/DataSourceSelectorResultsKt.java` 的 `createTempPsiFile`，现已随去锁清零）；
 * - 规则四（T-UsageViolations P6 新增）：全仓 main 源码**不得直调** `WriteIntentReadAction`——
 *   verifier 按字节码引用计数，直调（哪怕只是 243~263 交集重载）会被记一次 **experimental usage**。
 *   写意图语境一律经 `util/PlatformCompatApi.runInWriteIntent` 反射壳。
 *
 * 已知漏报边界（只漏报不误报）：`WriteIntentReadAction.run { }` 等非 `.compute` 形态不进规则三的
 * 扫描面（`.compute` 是 Computable 重载的唯一入口，T-Wia262 定例）；规则四不看形态，只看令牌，
 * 故「直调」无论哪种重载都被它抓住。
 *
 * k2j 注记：生产树为 `.java`（Kotlin 默认参翻译成「委托重载 + 实现重载」），故函数体定位按
 * **重载族**口径（[functionBodyRanges]）取全部同名方法体，而非 master 的单一 `fun` 声明定位。
 */
class SyncRefreshWriteIntentGuardTest : BannedApiScanSupport() {
    internal data class WilRefreshOffender(val path: String, val line: Int)

    /**
     * 全量扫描：WIRA `.compute` 块内含同步 refresh 的站点（涂白注释/字符串后判定）。
     *
     * 无白名单（T-UsageViolations P6 起 `createTempPsiFile` 的 EDT 冷路径也已去锁，全仓 0 站点）。
     */
    internal fun syncRefreshInsideWiraOffenders(sources: List<Pair<String, String>>): List<WilRefreshOffender> {
        val out = ArrayList<WilRefreshOffender>()
        for ((path, source) in sources) {
            val masked = maskNonCode(source)
            var idx = masked.indexOf(WIRA_TOKEN)
            while (idx >= 0) {
                val open = wiraComputeBlockStart(masked, idx)
                if (open != null) {
                    val close = matchingDelimiter(masked, open, '(', ')')
                    if (close > open && masked.substring(open, close + 1).contains(SYNC_REFRESH_TOKEN)) {
                        out.add(WilRefreshOffender(path, lineOf(masked, idx)))
                    }
                }
                idx = masked.indexOf(WIRA_TOKEN, idx + WIRA_TOKEN.length)
            }
        }
        return out
    }

    /**
     * 全量扫描：main 源码里**直调** `WriteIntentReadAction` 的站点（涂白注释 + 字符串字面量后判定）。
     *
     * 字符串要涂白：反射壳 `PlatformCompatApi` 里那行 `Class.forName("…WriteIntentReadAction")`
     * 的类名是**字符串常量**，不进常量池的方法引用、verifier 不计数——但它含同样的令牌，不涂白会
     * 把反射壳自己误报成直调。涂白后剩下的命中才是真的字节码引用。
     */
    internal fun directWriteIntentRefs(sources: List<Pair<String, String>>): List<WilRefreshOffender> {
        val out = ArrayList<WilRefreshOffender>()
        for ((path, source) in sources) {
            val masked = maskNonCode(source)
            var idx = masked.indexOf(WIRA_TOKEN)
            while (idx >= 0) {
                out.add(WilRefreshOffender(path, lineOf(masked, idx)))
                idx = masked.indexOf(WIRA_TOKEN, idx + WIRA_TOKEN.length)
            }
        }
        return out
    }

    /** Java 显式类型参数在方法名前；括号区间同时覆盖块 lambda、表达式 lambda 和 Computable 强转。 */
    internal fun wiraComputeBlockStart(masked: String, tokenStart: Int): Int? {
        var i = tokenStart + WIRA_TOKEN.length
        while (i < masked.length && masked[i].isWhitespace()) i++
        if (i >= masked.length || masked[i] != '.') return null
        i++
        while (i < masked.length && masked[i].isWhitespace()) i++
        if (i < masked.length && masked[i] == '<') {
            val end = matchingDelimiter(masked, i, '<', '>')
            if (end < 0) return null
            i = end + 1
            while (i < masked.length && masked[i].isWhitespace()) i++
        }
        if (!masked.regionMatches(i, "compute", 0, 7)) return null
        i += 7
        while (i < masked.length && masked[i].isWhitespace()) i++
        return if (i < masked.length && masked[i] == '(') i else null
    }

    /**
     * 只接受带 Java 可见性修饰符的方法声明，不能让普通调用后的块扩大白名单范围。
     *
     * k2j 重载族适配：同名方法的**全部**声明各提一个方法体（Kotlin 单一定义 + 默认参数翻译
     * 成委托/实现重载后，真实链落在实现重载体内）。
     */
    internal fun functionBodyRanges(masked: String, functionName: String): List<IntRange> {
        val declaration = Regex(
            "(?m)^\\h*(?:public|protected|private)\\h+(?:(?:static|final|synchronized)\\h+)*" +
                "[\\w.$<>?,\\[\\] ]+\\h+" + Regex.escape(functionName) + "\\s*\\("
        )
        val out = ArrayList<IntRange>()
        for (match in declaration.findAll(masked)) {
            val paramsOpen = match.range.last
            val paramsClose = matchingDelimiter(masked, paramsOpen, '(', ')')
            if (paramsClose < 0) continue
            val bodyOpen = masked.indexOf('{', paramsClose + 1)
            if (bodyOpen < 0) continue
            val terminator = masked.indexOf(';', paramsClose + 1)
            if (terminator in (paramsClose + 1) until bodyOpen) continue
            val bodyClose = matchingDelimiter(masked, bodyOpen, '{', '}')
            if (bodyClose > bodyOpen) out.add(bodyOpen..bodyClose)
        }
        return out
    }

    /** 单一定义函数（无重载）的定位：恰好一个方法体；零个或多个都算守卫定位失败（null）。 */
    internal fun functionBodyRange(masked: String, functionName: String): IntRange? =
        functionBodyRanges(masked, functionName).singleOrNull()

    private fun productionSource(): Pair<String, String> =
        mainSources().single { it.first.replace('\\', '/').endsWith(COLD_PATH_FILE) }

    @Test
    fun 规则一_BGT预热链不得再现WIRA包装() {
        val source = maskNonCode(productionSource().second)
        // T-SyncK2JMaster82：prewarmExecTempFileInner 现为「3 参委托 + 4 参实现」重载族
        // （Kotlin 默认参 → Java 重载惯例），改按重载族口径锚定含同步 refresh 的实现体。
        val impl = functionBodyRanges(source, PREWARM_FUNCTION)
            .map { source.substring(it.first, it.last + 1) }
            .firstOrNull { SYNC_REFRESH_TOKEN in it }
        assertNotNull("Java 预热实现重载（含同步 refresh）必须被定位，不能空扫描", impl)
        assertTrue(WIRA_TOKEN !in impl!!)
        assertTrue(SYNC_REFRESH_TOKEN in impl)
    }

    @Test
    fun 规则二_EDT冷路径refresh必须裸调不得再包WIRA() {
        val source = maskNonCode(productionSource().second)
        val bodies = functionBodyRanges(source, COLD_PATH_FUNCTION)
        assertTrue("Java 冷路径必须被定位（重载族至少一个方法体），不能空扫描", bodies.isNotEmpty())
        // 重载族中必须有一个方法体（实现重载）承载同步 refresh，且**不得**再包 WIRA：
        // T-UsageViolations P6 去锁后该段必须裸调——RefreshSessionImpl 的同步 refresh 自己会在
        // EDT 上开写动作（字节码实证），包 WIRA 既不必要（写动作不可嵌套），而 WIRA 是
        // @ApiStatus.Experimental，直调会被 verifier 按字节码引用记一次 experimental usage。
        val coldPath = bodies.firstOrNull { SYNC_REFRESH_TOKEN in source.substring(it.first, it.last + 1) }
        assertNotNull(
            "$COLD_PATH_FUNCTION 重载族中没有任何方法体含同步 refresh——refresh 方式变更后须重新评审本守卫",
            coldPath,
        )
        val bodyText = source.substring(coldPath!!.first, coldPath.last + 1)
        assertTrue(
            "$COLD_PATH_FUNCTION（EDT 冷路径）又包上了 WriteIntentReadAction——T-UsageViolations P6 去锁后" +
                "该段必须裸调：RefreshSessionImpl 的同步 refresh 自己会在 EDT 上开写动作（字节码实证），" +
                "包 WIRA 既不必要（也不合法，写动作不可嵌套），而 WIRA 是 @ApiStatus.Experimental，" +
                "直调会被 verifier 按字节码引用记一次 experimental usage",
            WIRA_TOKEN !in bodyText,
        )
    }

    @Test
    fun 规则四_main源码不得直调WriteIntentReadAction() {
        val offenders = directWriteIntentRefs(mainSources())
        assertTrue(
            "src/main 出现 WriteIntentReadAction 直调（${offenders.size} 处：$offenders）。" +
                "该类是 @ApiStatus.Experimental，verifier 按**字节码引用**计数——源码里留直调" +
                "（哪怕只是 243~263 交集重载 compute(Computable) / run(Runnable)）就会被记一次 " +
                "experimental usage。写意图语境一律经 util/PlatformCompatApi.runInWriteIntent 反射壳" +
                "（字符串类名不进常量池，不计 usage）",
            offenders.isEmpty(),
        )
    }

    @Test
    fun 规则四_反射壳在场且自带降级() {
        val (_, source) = mainSources().first { it.first.replace('\\', '/').endsWith(COMPAT_FILE) }
        val masked = maskNonCode(source)
        assertTrue(
            "$COMPAT_FILE 缺 runInWriteIntent —— 规则四禁掉直调后，写意图语境就没有合法入口了",
            "runInWriteIntent" in masked,
        )
        assertTrue(
            "$COMPAT_FILE 缺反射查找（Class.forName）—— runInWriteIntent 必须反射拿平台类，" +
                "直调 WriteIntentReadAction 会被 verifier 记 experimental usage",
            "Class.forName" in masked,
        )
        assertTrue(
            "$COMPAT_FILE 缺降级路径（runWriteAction）—— 反射解析失败（平台契约变化）时须降级到写动作：" +
                "写许可（write permit）是写意图锁的超集（isWriteIntentLocked() = hasWrite || hasWriteIntent）",
            "runWriteAction" in masked,
        )
        assertTrue(
            "$COMPAT_FILE 里出现 WriteIntentReadAction 令牌（涂白字符串后仍在）——" +
                "说明它被当**类型/方法引用**用了，而不是当字符串反射，verifier 会记 experimental usage",
            WIRA_TOKEN !in masked,
        )
    }

    @Test
    fun 规则三_全仓同步refresh不得包WIRA() {
        val sources = mainSources()
        assertTrue("扫描面必须包含 Java 生产文件", sources.any { it.first.endsWith(".java") })
        val offenders = syncRefreshInsideWiraOffenders(sources)
        assertTrue(
            "同步 VFS refresh 不得包在 WriteIntentReadAction 内（BGT 持 WIL 等会话推进 = WIL/EDT 自锁，" +
                "T-PrewarmWilDeadlock；EDT 冷路径去锁后全仓已无合规站点，白名单已随 T-UsageViolations P6 清零）。" +
                "违规 ${offenders.size} 处：$offenders",
            offenders.isEmpty(),
        )
    }

    @Test
    fun 自证_Java泛型强转和表达式lambda均检出() {
        val calls = listOf(
            "WriteIntentReadAction.compute(() -> { return fs.refreshAndFindFileByIoFile(file); });",
            "WriteIntentReadAction.<VirtualFile>compute(() -> fs.refreshAndFindFileByIoFile(file));",
            "WriteIntentReadAction.compute((Computable<VirtualFile>) () -> fs.refreshAndFindFileByIoFile(file));"
        )
        calls.forEach { call ->
            assertEquals(call, 1, syncRefreshInsideWiraOffenders(listOf("fake/Bgt.java" to call)).size)
        }
    }

    @Test
    fun 自证_EDT冷路径合成WIRA站点必被抓() {
        // 反向验证口径（T-UsageViolations P6）：把 createTempPsiFile 的 WIRA 包装放回去 ⇒ 规则三必红
        // （白名单已随去锁清零，所以同形站点现在也进违规清单——这就是 P6 的判据）。
        val source = """
            public class Example {
                public static TempPsiFile createTempPsiFile(Project project, String sql) {
                    return WriteIntentReadAction.compute(() -> fs.refreshAndFindFileByIoFile(file));
                }
            }
        """.trimIndent()
        assertEquals(
            "合成 EDT 冷路径 WIRA×refresh 站点必须被抓（白名单已清零，无豁免）",
            1, syncRefreshInsideWiraOffenders(listOf(COLD_PATH_FILE to source)).size,
        )
    }

    @Test
    fun 自证_反射壳的字符串类名不得误报成直调() {
        // 正向验证口径：PlatformCompatApi 里 `Class.forName("…WriteIntentReadAction")` 的类名是
        // 字符串常量（不进常量池方法引用、verifier 不计数），directWriteIntentRefs 涂白字符串后不得报它。
        val source = """
            public final class PlatformCompatApi {
                private static Method compute() {
                    Class<?> cls = Class.forName("com.intellij.openapi.application.WriteIntentReadAction");
                    return cls.getMethod("compute", Object.class);
                }
            }
        """.trimIndent()
        assertEquals(
            "反射壳的字符串类名不是字节码引用，规则四不得误报",
            0, directWriteIntentRefs(listOf(COMPAT_FILE to source)).size,
        )
        // 反向：真直调（类型引用）必被抓
        val direct = """
            public final class Direct {
                public void f(Navigatable x) {
                    WriteIntentReadAction.run(() -> x.navigate(true));
                }
            }
        """.trimIndent()
        assertEquals(
            "合成直调 WriteIntentReadAction 必被规则四抓到（守卫灵敏度自证）",
            1, directWriteIntentRefs(listOf("fake/Direct.java" to direct)).size,
        )
    }

    @Test
    fun 自证_裸调和注释不报() {
        val source = """
            import com.intellij.openapi.application.WriteIntentReadAction;
            public class Example {
                public void prewarm() {
                    // WriteIntentReadAction.compute(() -> fs.refreshAndFindFileByIoFile(file));
                    fs.refreshAndFindFileByIoFile(file);
                }
            }
        """.trimIndent()
        assertTrue(syncRefreshInsideWiraOffenders(listOf("fake/Bare.java" to source)).isEmpty())
    }

    @Test
    fun 反向_真实预热站点还原WIRA必须变红() {
        val (path, original) = productionSource()
        val maskedOriginal = maskNonCode(original)
        // T-SyncK2JMaster82：重载族口径——锚定含同步 refresh 的实现体重载
        val implRange = functionBodyRanges(maskedOriginal, PREWARM_FUNCTION)
            .firstOrNull { SYNC_REFRESH_TOKEN in maskedOriginal.substring(it.first, it.last + 1) }
            ?: error("$PREWARM_FUNCTION 实现重载定位失败——文件/函数改名后本守卫须同步跟进")
        val bodyText = original.substring(implRange.first, implRange.last + 1)
        val bare = "vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile);"
        assertTrue("反向探针必须命中真实修改点", bodyText.contains(bare))
        val broken = original.replaceRange(implRange, bodyText.replace(bare,
            "vf = WriteIntentReadAction.compute((com.intellij.openapi.util.Computable<VirtualFile>) () -> " +
                "LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile));"))
        assertTrue("原始形态必须全仓零违规", syncRefreshInsideWiraOffenders(listOf(path to original)).isEmpty())
        assertEquals("恢复真实旧形态后必须恰好报一个后台站点", 1,
            syncRefreshInsideWiraOffenders(listOf(path to broken)).size)
    }

    @Test
    fun 预热预算必须取消并清理在途状态() {
        val source = mainSources().single { it.first.replace('\\', '/').endsWith("execute/DataSourceSelector.java") }.second
        val masked = maskNonCode(source)
        val bodies = functionBodyRanges(masked, "prewarmExecTempFile")
        assertTrue("prewarmExecTempFile 重载族必须被定位（委托 + 实现两重载）", bodies.isNotEmpty())
        // 预算/取消/清理链在实现重载体内；按重载族并集文本断言
        val text = bodies.joinToString("\n") { masked.substring(it.first, it.last + 1) }
        assertTrue("预热必须以有界预算等待后台链", text.contains("prewarmFuture.get(EXEC_PREWARM_BUDGET_MS"))
        assertTrue("预算超时必须取消后台链", text.contains("prewarmFuture.cancel(true)"))
        assertTrue("等待中断必须复位中断标记", text.contains("Thread.currentThread().interrupt()"))
        assertTrue("内层 fatal 必须原对象上浮（不被 Future 包装吞掉）", text.contains("FatalErrors.isFatal(cause)"))
        assertTrue("在途标记必须在 finally 清理", text.contains("finally"))
        assertTrue("在途标记清理语句必须在场", text.contains("execPrewarmInFlight.set(false)"))
    }

    private companion object {
        private const val WIRA_TOKEN = "WriteIntentReadAction"
        private const val SYNC_REFRESH_TOKEN = "refreshAndFindFileBy"

        /** EDT 冷路径宿主（T-ExecCopyFix F2b 的宿主文件，P6 去锁后须裸调）。 */
        private const val COLD_PATH_FILE = "execute/DataSourceSelectorResultsKt.java"
        private const val COLD_PATH_FUNCTION = "createTempPsiFile"
        private const val PREWARM_FUNCTION = "prewarmExecTempFileInner"

        /** 写意图反射壳（规则四的正向面：直调被禁后唯一合法入口）。 */
        private const val COMPAT_FILE = "util/PlatformCompatApi.java"
    }
}
