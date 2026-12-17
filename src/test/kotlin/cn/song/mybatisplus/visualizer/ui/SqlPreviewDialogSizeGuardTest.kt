package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.convention.BannedApiScanSupport
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 预览弹窗默认尺寸守卫（T-PreviewDialogInitialSize，2026-12-02）。
 *
 * ## 要防的形态
 *
 * `SqlPreviewDialog.initialSize()` 是纯函数，**删掉它的调用点不会编译失败、不会报错、不会有日志**——
 * 弹窗只是静默退回 `DialogWrapper` 的「按内容 pack」。而本弹窗的内容首选宽度被两处撑大：meta 行的
 * 长调用栈串（`方言: MySQL… 调用栈: …SqlSessionInterceptor#invoke:425<-…`）与工具栏一排按钮
 * （压缩 / 格式化 / 关键字换行 / 竖向排列 / 执行计划 / 刷新 / 更多）⇒ 首次打开横向铺满、居中后
 * **右侧按钮被屏幕边缘裁掉**。
 *
 * 因为 `getDimensionServiceKey()` 非空，平台从第二次起用 `DimensionService` 记住的尺寸，**只有首次**
 * 出问题——所以「手动开一次就好」的复现方式看不出缺陷，这正是它被顺手删掉还活了这么久的原因：
 * `894563511`（T-M14-01~06 弹窗自适应）新增了调用，`4504bc0d8`（T-DialogPasteReparse）删掉了实现，
 * **注释「弹窗默认尺寸（按屏幕比例自适应）」留在原地**，读代码的人看不出这里少了两行。
 *
 * ## 规则
 *
 * - 规则一：`SqlPreviewDialog.kt` 里 `initialSize(` 的出现次数 **≥ 2**（1 处定义 + 至少 1 处调用）；
 *   只有定义＝纯函数成了死代码。
 * - 规则二：`init { }` 块里必须同时出现 `initialSize(` 与 `setSize(`——算出来的尺寸要真的应用到弹窗上。
 *   刻意不校验 `setSize(size.width, size.height)` 的字面形态（换个变量名就误报），只钉「同一个初始化
 *   块里算了也用了」这条结构关系。
 *
 * ## 已知边界（只漏报不误报）
 *
 * 1. 判定跑在**掩码文本**（注释与字符串内容涂白）上：KDoc 与 `//` 注释里写「弹窗默认尺寸（按屏幕
 *    比例自适应）」这类说明不算数——`4504bc0d8` 的残留恰恰只有注释，规则必须看不见它。
 * 2. 只扫 `init { }` 块：把尺寸挪到别处（如 `createCenterPanel` 里）会红，届时按新位置改本守卫即可
 *    ——宁可让人来解释，也不放过「默认尺寸没人用」。
 */
class SqlPreviewDialogSizeGuardTest : BannedApiScanSupport() {

    @Test
    fun 弹窗默认尺寸必须真的应用到弹窗上() {
        val masked = dialogSource()
        val problems = sizeApplicationViolations(masked)
        assertTrue(
            "$TARGET_FILE 的默认尺寸应用链断了：\n" + problems.joinToString("\n") { "  - $it" } +
                "\n$SIZE_FN 是纯函数——删掉调用点不会编译失败、不会报错，弹窗只是静默退回 DialogWrapper " +
                "的「按内容 pack」，meta 行的长调用栈与工具栏一排按钮会把首次打开撑到超屏、右侧按钮被裁；" +
                "二次起走 DimensionService 记忆值，所以只有首次出问题（用户 2026-12-02 报障形态）。" +
                "修法：在 `init { }` 里补回 `val size = $SIZE_FN()` + `setSize(size.width, size.height)`",
            problems.isEmpty(),
        )
    }

    /** K2J：生产类是 Java——尺寸应用落在构造器体（无 Kotlin `init {`）；先找 init 块，退而找构造器。 */
    private fun initializationBodyRange(masked: String): IntRange? {
        // 合成样本沿用 Kotlin `init {`（自证用例的语料形态）
        val initAt = masked.indexOf("init {")
        if (initAt >= 0) {
            val initOpen = masked.indexOf('{', initAt)
            val initClose = matchingDelimiter(masked, initOpen, '{', '}')
            if (initClose > initOpen) return initOpen..initClose
        }
        initBlockRange(masked)?.let { return it }
        val at = masked.indexOf("public SqlPreviewDialog(")
        if (at < 0) return null
        val open = masked.indexOf('{', at)
        if (open < 0) return null
        val close = matchingDelimiter(masked, open, '{', '}')
        return if (close < 0) null else open..close
    }

    /**
     * 判定内核：`SqlPreviewDialog.kt` 掩码文本 → 违规说明集合（空 = 通过）。
     *
     * 可注入合成源码，故主用例与灵敏度自证共用同一实现（守卫自身的空绿只能靠自证钉住）。
     */
    private fun sizeApplicationViolations(masked: String): List<String> {
        val problems = ArrayList<String>()
        val calls = occurrenceCount(masked, "$SIZE_FN(")
        if (calls < 2) {
            problems.add(
                "$SIZE_FN( 只出现 $calls 处（应 ≥2：1 处定义 + 至少 1 处调用）——" +
                    "纯函数成了死代码，默认尺寸没人算",
            )
        }
        val body = initializationBodyRange(masked)
        if (body == null) {
            problems.add("定位不到 `init {` 块（初始化块改写后本守卫须同步跟进，否则它会静默空转）")
            return problems
        }
        val bodyText = masked.substring(body.first, body.last + 1)
        if ("$SIZE_FN(" !in bodyText) {
            problems.add("`init {` 块（第 ${lineOf(masked, body.first)} 行起）里没有 `$SIZE_FN(` ——默认尺寸没被算出来")
        }
        if ("$SET_SIZE(" !in bodyText) {
            problems.add(
                "`init {` 块（第 ${lineOf(masked, body.first)} 行起）里没有 `$SET_SIZE(` ——" +
                    "算出来的默认尺寸没有应用到弹窗上",
            )
        }
        return problems
    }

    // ------------------------------------------------------------------
    // 灵敏度自证（合成源码直接喂判定内核）
    // ------------------------------------------------------------------

    @Test
    fun 自证_删掉setSize必被抓_只留注释不算数() {
        // 反向验证口径（T-PreviewDialogInitialSize S3）：把 setSize 那行删掉 ⇒ 本类必红
        val missingApply = """
            class SyntheticDialog {
                init {
                    val size = initialSize()
                    if (autoParseOnPaste) armPasteReparse()
                }

                companion object {
                    internal fun initialSize(): Dimension = Dimension(1, 1)
                }
            }
        """.trimIndent()
        val problems = sizeApplicationViolations(maskNonCode(missingApply))
        assertTrue(
            "自证：`$SET_SIZE` 那行被删掉时必须判得出来（否则本次回归守卫是瞎的），实得：$problems",
            problems.any { SET_SIZE in it },
        )

        // 只留注释（`4504bc0d8` 的残留形态）：注释被掩码，规则必须看不见它
        val commentOnly = """
            class SyntheticDialog {
                init {
                    // 弹窗默认尺寸（按屏幕比例自适应；环境异常兜底）
                    if (autoParseOnPaste) armPasteReparse()
                }
            }
        """.trimIndent()
        val commentProblems = sizeApplicationViolations(maskNonCode(commentOnly))
        assertTrue(
            "自证：只剩注释时必须判出「$SIZE_FN 成了死代码」与「`init { }` 里没有 $SET_SIZE(」，实得：$commentProblems",
            commentProblems.any { "$SIZE_FN(" in it } && commentProblems.any { SET_SIZE in it },
        )

        // 生产形态必须放行——否则守卫会逼人改回错误写法
        val correct = """
            class SyntheticDialog {
                init {
                    val size = initialSize()
                    setSize(size.width, size.height)
                }

                companion object {
                    internal fun initialSize(): Dimension = Dimension(1, 1)
                }
            }
        """.trimIndent()
        assertTrue(
            "自证：生产形态（算了也用了）不得报违规，实得：${sizeApplicationViolations(maskNonCode(correct))}",
            sizeApplicationViolations(maskNonCode(correct)).isEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // 扫描夹具
    // ------------------------------------------------------------------

    /** `ui/SqlPreviewDialog.kt` 的**掩码**文本（注释/字符串涂白、保长保行——行号与原文一致）。 */
    private fun dialogSource(): String {
        val (path, text) = rawMainSources().firstOrNull { it.first.endsWith(TARGET_FILE) }
            ?: error("未定位到 $TARGET_FILE（路径改名后本守卫须同步跟进）")
        return maskNonCode(text).also { masked ->
            assertTrue("$path 掩码后长度异常（掩码实现漂移？）", masked.isNotEmpty())
        }
    }

    /** 掩码文本里 [token] 的出现次数。 */
    private fun occurrenceCount(masked: String, token: String): Int {
        var count = 0
        var idx = masked.indexOf(token)
        while (idx >= 0) {
            count++
            idx = masked.indexOf(token, idx + token.length)
        }
        return count
    }

    /**
     * 初始化块 `{ … }` 的 `{`…`}` 下标区间；找不到返回 null。
     *
     * k2j 适配：生产树为 .java——Kotlin `init { }` 不存在，且 `SqlPreviewDialog` 是**构造器链**
     * （5 层委托，`initialSize()`/`setSize(...)` 落在最末的**全参构造器体**里）。
     * 故锚取全参构造器签名尾部 `autoParseOnPaste, @Nullable String sourceText)`——委托层都不含它；
     * 若生产重构了参数名，本守卫红后按新形态同步本 token（宁误报不静默）。
     */
    private fun initBlockRange(masked: String): IntRange? {
        val at = masked.lastIndexOf(INIT_TOKEN)
        if (at < 0) return null
        val open = masked.indexOf('{', at)
        if (open < 0) return null
        val close = matchingDelimiter(masked, open, '{', '}')
        return if (close < 0) null else open..close
    }

    private companion object {
        private const val TARGET_FILE = "ui/SqlPreviewDialog.java"
        private const val SIZE_FN = "initialSize"
        private const val SET_SIZE = "setSize"
        private const val INIT_TOKEN = "String sourceText)"
    }
}
