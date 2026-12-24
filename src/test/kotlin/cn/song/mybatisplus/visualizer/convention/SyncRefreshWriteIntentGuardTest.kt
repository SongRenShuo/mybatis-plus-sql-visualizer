package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 同步 VFS refresh × WriteIntentReadAction 死锁守卫（T-PrewarmWilDeadlock，2026-10-15）。
 *
 * ## 要防的形态
 *
 * **后台线程**上以 `WriteIntentReadAction.compute { LocalFileSystem.refreshAndFindFileBy*(…) }`
 * 同步刷新 VFS：调用线程持写意向锁阻塞在 `RefreshSessionImpl.waitFor`，而刷新会话推进需要
 * WIL 空闲/EDT——持锁者等会话、会话等持锁者，互等成环。2026.2 真机实证
 * （threadDump-20261015-181620）：`prewarmExecTempFileInner` 正是这一形态，池线程永驻 + EDT
 * （预览编辑器 mousePressed 排队等 WIL）全 IDE「not responding」。
 *
 * ## 规则
 *
 * - 规则一：`prewarmExecTempFileInner`（BGT 预热链本体）函数体内不得再现 `WriteIntentReadAction`；
 * - 规则二：`createTempPsiFile`（**EDT 冷路径**）的 refresh 段必须**裸调**（不得再包 WIRA）且
 *   仍含 `refreshAndFindFileByIoFile`——T-UsageViolations P6 去锁后两支同形：`RefreshSessionImpl`
 *   的同步 refresh 自己会在 EDT 上开写动作（字节码实证），原 WIRA 包装只为拿一个
 *   `@ApiStatus.Experimental` 的类（verifier 按字节码引用计数，会记一次 experimental usage）；
 * - 规则三（全量扫描面）：全仓 main 源码中 WIRA `.compute` 块内含同步 refresh 的站点必须为 0
 *   （P6 前白名单只有 DataSourceSelectorResults.kt 的 `createTempPsiFile`，现已随去锁清零）；
 * - 规则四（T-UsageViolations P6 新增）：全仓 main 源码**不得直调** `WriteIntentReadAction`——
 *   verifier 按字节码引用计数，直调（哪怕只是 243~263 交集重载）会被记一次 **experimental usage**，
 *   243 口径 12 处清零目标要求 0。写意图语境一律经 `PlatformCompatApi.runInWriteIntent` 反射壳。
 *
 * 已知漏报边界（只漏报不误报）：`WriteIntentReadAction.run { }` 等非 `.compute` 形态不进规则三的
 * 扫描面（`.compute` 是 Computable 重载的唯一入口，T-Wia262 定例）；规则四不看形态，只看令牌，
 * 故「直调」无论哪种重载都被它抓住。
 */
class SyncRefreshWriteIntentGuardTest : BannedApiScanSupport() {

    // ------------------------------------------------------------------
    // 判定内核（元守卫登记：syncRefreshInsideWiraOffenders）
    // ------------------------------------------------------------------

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
                    val close = matchingDelimiter(masked, open, '{', '}')
                    val block = if (close > open) masked.substring(open, close + 1) else ""
                    if (block.contains(SYNC_REFRESH_TOKEN)) {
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

    /**
     * WIRA 令牌后是否直接接 `.compute`（容忍泛型实参与空白），返回 lambda `{` 下标；否则 null。
     * `.compute` 紧邻要求同时排掉 import 行误配（其后最近的 `{` 可能是无关类体）。
     */
    internal fun wiraComputeBlockStart(masked: String, tokenStart: Int): Int? {
        var i = tokenStart + WIRA_TOKEN.length
        while (i < masked.length && masked[i].isWhitespace()) i++
        if (!masked.regionMatches(i, ".compute", 0, ".compute".length)) return null
        i += ".compute".length
        while (i < masked.length && masked[i].isWhitespace()) i++
        if (i < masked.length && masked[i] == '<') {
            // 泛型实参（可嵌套 <>）：跳到配对 '>'
            var depth = 0
            while (i < masked.length) {
                val c = masked[i]
                i++
                when (c) {
                    '<' -> depth++
                    '>' -> {
                        depth--
                        if (depth == 0) break
                    }
                }
            }
            while (i < masked.length && masked[i].isWhitespace()) i++
        }
        return if (i < masked.length && masked[i] == '{') i else null
    }

    /**
     * 在涂白文本上按函数名定位函数体 `{…}` 下标区间：名字出现点向左回走标识符/接收者链，
     * 仅当紧邻（隔空白）是 `fun` 关键字才认定声明——普通调用点（`val t = foo(`、`x.foo(`）不命中。
     * 找不到返回 null。
     */
    internal fun functionBodyRange(masked: String, functionName: String): IntRange? {
        val marker = "$functionName("
        var at = masked.indexOf(marker)
        while (at > 0) {
            var back = at
            while (back > 0 && (masked[back - 1].isLetterOrDigit() || masked[back - 1] == '.' || masked[back - 1] == '_')) {
                back--
            }
            var s = back
            while (s > 0 && masked[s - 1] == ' ') s--
            val isDeclaration = s >= 3 &&
                masked.regionMatches(s - 3, "fun", 0, 3) &&
                (s - 4 < 0 || !(masked[s - 4].isLetterOrDigit() || masked[s - 4] == '_'))
            if (isDeclaration) {
                val open = masked.indexOf('{', at)
                if (open < 0) return null
                val close = matchingDelimiter(masked, open, '{', '}')
                if (close < 0) return null
                return open..close
            }
            at = masked.indexOf(marker, at + marker.length)
        }
        return null
    }

    // ------------------------------------------------------------------
    // 生产站点规则
    // ------------------------------------------------------------------

    @Test
    fun 规则一_BGT预热链不得再现WIRA包装() {
        val (_, source) = mainSources().first { it.first.endsWith(EXEC_PREWARM_FILE) }
        val masked = maskNonCode(source)
        val body = functionBodyRange(masked, PREWARM_FUNCTION)
        assertTrue(
            "$EXEC_PREWARM_FILE 的 $PREWARM_FUNCTION 函数体定位失败——文件/函数改名后本守卫须同步跟进",
            body != null,
        )
        val bodyText = masked.substring(body!!.first, body.last + 1)
        assertTrue(
            "$PREWARM_FUNCTION（BGT 预热链）函数体出现 WriteIntentReadAction——同步 VFS refresh 包 WIRA " +
                "在后台线程即「持 WIL 等需要 WIL/EDT 的刷新会话」自锁（T-PrewarmWilDeadlock，" +
                "threadDump-20261015-181620 全 IDE 冻结实证），refresh 段必须裸调",
            WIRA_TOKEN !in bodyText,
        )
    }

    @Test
    fun 规则二_EDT冷路径refresh必须裸调不得再包WIRA() {
        val (_, source) = mainSources().first { it.first.endsWith(COLD_PATH_FILE) }
        val masked = maskNonCode(source)
        val body = functionBodyRange(masked, COLD_PATH_FUNCTION)
        assertTrue(
            "$COLD_PATH_FILE 的 $COLD_PATH_FUNCTION 函数体定位失败——文件/函数改名后本守卫须同步跟进",
            body != null,
        )
        val bodyText = masked.substring(body!!.first, body.last + 1)
        assertTrue(
            "$COLD_PATH_FUNCTION（EDT 冷路径）又包上了 WriteIntentReadAction——T-UsageViolations P6 去锁后" +
                "该段必须裸调：RefreshSessionImpl 的同步 refresh 自己会在 EDT 上开写动作（字节码实证），" +
                "包 WIRA 既不必要（也不合法，写动作不可嵌套），而 WIRA 是 @ApiStatus.Experimental，" +
                "直调会被 verifier 按字节码引用记一次 experimental usage",
            WIRA_TOKEN !in bodyText,
        )
        assertTrue(
            "$COLD_PATH_FUNCTION 不再含同步 refresh——refresh 方式变更后须重新评审本守卫",
            SYNC_REFRESH_TOKEN in bodyText,
        )
    }

    @Test
    fun 规则四_main源码不得直调WriteIntentReadAction() {
        val offenders = directWriteIntentRefs(mainSources())
        assertTrue(
            "src/main 出现 WriteIntentReadAction 直调（${offenders.size} 处：$offenders）。" +
                "该类是 @ApiStatus.Experimental，verifier 按**字节码引用**计数——源码里留直调" +
                "（哪怕只是 243~263 交集重载 compute(Computable) / run(Runnable)）就会被记一次 " +
                "experimental usage（243 口径 12 处清零目标）。写意图语境一律经 " +
                "util/PlatformCompatApi.runInWriteIntent 反射壳（字符串类名不进常量池，不计 usage）",
            offenders.isEmpty(),
        )
    }

    @Test
    fun 规则四_反射壳在场且自带降级() {
        val (_, source) = mainSources().first { it.first.endsWith(COMPAT_FILE) }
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
        val offenders = syncRefreshInsideWiraOffenders(mainSources())
        assertTrue(
            "同步 VFS refresh 不得包在 WriteIntentReadAction 内（BGT 持 WIL 等会话推进 = WIL/EDT 自锁，" +
                "T-PrewarmWilDeadlock；EDT 冷路径去锁后全仓已无合规站点，白名单已随 T-UsageViolations P6 清零）。" +
                "违规 ${offenders.size} 处：$offenders",
            offenders.isEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // 判定内核自证（合成样本直接喂判定函数）
    // ------------------------------------------------------------------

    @Test
    fun 自证_合成BGT包装站点必被抓() {
        val synthetic = listOf(
            "fake/BgtChain.kt" to """
                class Fake {
                    fun prewarmInner() {
                        val vf = WriteIntentReadAction.compute<VirtualFile?> {
                            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile)
                        }
                    }
                }
            """.trimIndent(),
        )
        val offenders = syncRefreshInsideWiraOffenders(synthetic)
        assertEquals("合成 BGT WIRA×同步 refresh 站点必须被抓（守卫灵敏度自证）", 1, offenders.size)
        assertEquals("fake/BgtChain.kt", offenders[0].path)
    }

    @Test
    fun 自证_EDT冷路径合成WIRA站点必被抓() {
        // 反向验证口径（T-UsageViolations P6）：把 createTempPsiFile 的 WIRA 包装放回去 ⇒ 规则三必红
        // （白名单已随去锁清零，所以同形站点现在也进违规清单——这就是 P6 的判据）。
        val synthetic = listOf(
            COLD_PATH_FILE to """
                internal fun DataSourceSelector.createTempPsiFile(project: Project): Pair<VirtualFile, PsiFile>? {
                    val vf = WriteIntentReadAction.compute<VirtualFile?> {
                        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile)
                    }
                    return null
                }
            """.trimIndent(),
        )
        assertEquals(
            "合成 EDT 冷路径 WIRA×refresh 站点必须被抓（白名单已清零，无豁免）",
            1,
            syncRefreshInsideWiraOffenders(synthetic).size,
        )
    }

    @Test
    fun 自证_反射壳的字符串类名不得误报成直调() {
        // 正向验证口径：PlatformCompatApi 里 `Class.forName("…WriteIntentReadAction")` 的类名是
        // 字符串常量（不进常量池方法引用、verifier 不计数），directWriteIntentRefs 涂白字符串后不得报它。
        val synthetic = listOf(
            COMPAT_FILE to """
                internal object PlatformCompatApi {
                    private val m: Method? by lazy {
                        val cls = Class.forName("com.intellij.openapi.application.WriteIntentReadAction")
                        cls.methods.firstOrNull { it.name == "compute" }
                    }
                }
            """.trimIndent(),
        )
        assertEquals(
            "反射壳的字符串类名不是字节码引用，规则四不得误报",
            0,
            directWriteIntentRefs(synthetic).size,
        )
        // 反向：真直调（类型引用）必被抓
        val direct = listOf(
            "fake/Direct.kt" to """
                internal fun f(x: Navigatable) {
                    WriteIntentReadAction.run(Runnable { x.navigate(true) })
                }
            """.trimIndent(),
        )
        assertEquals(
            "合成直调 WriteIntentReadAction 必被规则四抓到（守卫灵敏度自证）",
            1,
            directWriteIntentRefs(direct).size,
        )
    }

    @Test
    fun 自证_裸调refresh不报() {
        val synthetic = listOf(
            "fake/Bare.kt" to """
                class Fake {
                    fun prewarmInner() {
                        val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile)
                    }
                }
            """.trimIndent(),
        )
        assertEquals("BGT 裸调（合规形态）不应报违规", 0, syncRefreshInsideWiraOffenders(synthetic).size)
    }

    @Test
    fun 自证_规则一灵敏度_预热链合成WIRA必检出() {
        val synthetic = """
            internal fun DataSourceSelector.prewarmExecTempFileInner(project: Project) {
                val vf = WriteIntentReadAction.compute<VirtualFile?> {
                    LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile)
                }
            }
        """.trimIndent()
        val masked = maskNonCode(synthetic)
        val body = functionBodyRange(masked, PREWARM_FUNCTION)
        assertTrue("自证样本的 $PREWARM_FUNCTION 函数体定位失败", body != null)
        assertTrue(
            "规则一灵敏度自证：预热链函数体内的 WIRA 必须被检出",
            WIRA_TOKEN in masked.substring(body!!.first, body.last + 1),
        )
    }

    private companion object {
        private const val WIRA_TOKEN = "WriteIntentReadAction"
        private const val SYNC_REFRESH_TOKEN = "refreshAndFindFileBy"
        private const val EXEC_PREWARM_FILE = "execute/DataSourceSelectorResults.kt"
        private const val PREWARM_FUNCTION = "prewarmExecTempFileInner"

        /** EDT 冷路径（T-ExecCopyFix F2b 的宿主函数，P6 去锁后须裸调）。 */
        private const val COLD_PATH_FILE = "execute/DataSourceSelectorResults.kt"
        private const val COLD_PATH_FUNCTION = "createTempPsiFile"

        /** 写意图反射壳（规则四的正向面：直调被禁后唯一合法入口）。 */
        private const val COMPAT_FILE = "util/PlatformCompatApi.kt"
    }
}
