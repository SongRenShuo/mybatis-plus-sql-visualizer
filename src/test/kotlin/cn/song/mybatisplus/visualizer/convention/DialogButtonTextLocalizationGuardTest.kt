package cn.song.mybatisplus.visualizer.convention

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对话框按钮文案本地化守卫（2026-12-15，用户再次报障「弹窗右下角两个按钮是英文，而插件语言是中文」）。
 *
 * ## 要解决的问题
 *
 * 插件的界面语言由 `MpSqlVisualizerBundle` 决定，**独立于 IDE 语言**。但 `DialogWrapper` 的默认
 * `okAction` / `cancelAction` 文案来自平台 bundle（跟随 IDE 语言）——只要子类不显式覆盖：
 *  - 不覆盖 `createActions` 的子类（默认 OK + Cancel）：必须同时调 `setOKButtonText(...)` 与
 *    `setCancelButtonText(...)`，且文案取自 `MpSqlVisualizerBundle.message(...)`；
 *  - 覆盖了 `createActions` 的子类：凡是把平台 `okAction` / `cancelAction` 放进返回数组的，
 *    必须给对应动作设插件 bundle 文案（`setXxxButtonText` 或 `xxxAction.apply { putValue(Action.NAME, …) }`）。
 *
 * 这个缺陷已复发多次（最近一次：`MultiValuePasteDialog` 等 7 个对话框全部漏设，中文插件下按钮显示
 * OK / Cancel；`WarningDetailDialog` 的 `cancelAction` 同样漏设）。此前只靠人工逐个审，没有结构性
 * 断言 → 本守卫把判据钉在源码上。
 *
 * ## 判据（返回违规点集合，空集 = 合规）
 *
 * 对每个声明了 `: DialogWrapper(` 的 `src/main/kotlin` 源文件（注释已由扫描快照剥离）：
 *  1. 未覆盖 `createActions` → 必须同时含 `setOKButtonText(MpSqlVisualizerBundle.message(` 与
 *     `setCancelButtonText(MpSqlVisualizerBundle.message(`；
 *  2. 覆盖了 `createActions` → 源码里出现 `okAction`（词边界）则 OK 必须本地化，出现 `cancelAction`
 *     则 Cancel 必须本地化。本地化形态 = `setXxxButtonText(MpSqlVisualizerBundle.message(` 或
 *     `xxxAction.apply { putValue(Action.NAME, MpSqlVisualizerBundle.message(`（`ShareDialog` 形态）。
 *
 * ## 已知漏报面
 *
 * 只认类级 `: DialogWrapper(` 声明与上述两种本地化形态；自定义 `DialogWrapperAction(message)` 的
 * 文案不在此守卫面（它们通常本就取自 bundle，且无默认文案问题）。注释剥除由 [mainSources] 完成。
 */
class DialogButtonTextLocalizationGuardTest : BannedApiScanSupport() {

    /** 判定内核：返回未按插件 bundle 本地化默认按钮文案的对话框源文件清单。 */
    internal fun dialogButtonViolations(sources: List<Pair<String, String>>): List<String> {
        val out = mutableListOf<String>()
        for ((path, code) in sources) {
            if (!code.contains(": DialogWrapper(")) continue
            val overridesCreateActions = code.contains("override fun createActions")
            if (!overridesCreateActions) {
                val okLocalized = code.contains("setOKButtonText(MpSqlVisualizerBundle.message(")
                val cancelLocalized = code.contains("setCancelButtonText(MpSqlVisualizerBundle.message(")
                if (!okLocalized) out += "$path：未覆盖 createActions 且缺 setOKButtonText(MpSqlVisualizerBundle.message(…)"
                if (!cancelLocalized) out += "$path：未覆盖 createActions 且缺 setCancelButtonText(MpSqlVisualizerBundle.message(…)"
                continue
            }
            val usesOk = Regex("\\bokAction\\b").containsMatchIn(code)
            val usesCancel = Regex("\\bcancelAction\\b").containsMatchIn(code)
            if (usesOk && !okLocalizedInCreateActions(code)) {
                out += "$path：createActions 使用了平台 okAction 但未按插件 bundle 设文案"
            }
            if (usesCancel && !cancelLocalizedInCreateActions(code)) {
                out += "$path：createActions 使用了平台 cancelAction 但未按插件 bundle 设文案"
            }
        }
        return out
    }

    /** OK 按钮的本地化形态：`setOKButtonText(bundle)` 或 `okAction.apply { putValue(Action.NAME, bundle) }`。 */
    private fun okLocalizedInCreateActions(code: String): Boolean =
        code.contains("setOKButtonText(MpSqlVisualizerBundle.message(") ||
            Regex("okAction\\s*\\.\\s*apply\\s*\\{[^}]*putValue\\(\\s*Action\\.NAME\\s*,\\s*MpSqlVisualizerBundle\\.message\\(")
                .containsMatchIn(code)

    /** Cancel 按钮的本地化形态：`setCancelButtonText(bundle)` 或 `cancelAction.apply { putValue(Action.NAME, bundle) }`。 */
    private fun cancelLocalizedInCreateActions(code: String): Boolean =
        code.contains("setCancelButtonText(MpSqlVisualizerBundle.message(") ||
            Regex("cancelAction\\s*\\.\\s*apply\\s*\\{[^}]*putValue\\(\\s*Action\\.NAME\\s*,\\s*MpSqlVisualizerBundle\\.message\\(")
                .containsMatchIn(code)

    @Test
    fun `全仓对话框默认按钮文案必须跟随插件语言`() {
        val violations = dialogButtonViolations(mainSources())
        assertTrue(
            "以下 DialogWrapper 子类的默认 OK/Cancel 按钮文案未走 MpSqlVisualizerBundle（中文插件下会显示英文）：\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /**
     * 自证：① 默认 createActions 且未设文案的对话框被点名；② 补上两处 setXxxButtonText 后放行；
     * ③ 覆盖 createActions 却直接用平台 cancelAction 的形态被点名；④ ShareDialog 的 putValue 形态放行。
     */
    @Test
    fun test_对话框按钮文案守卫灵敏度自证() {
        val defaultBad = """
            internal class DemoDialog(project: Project?) : DialogWrapper(project, true) {
                init {
                    title = MpSqlVisualizerBundle.message("demo.title")
                    init()
                }
            }
        """.trimIndent()
        val badHits = dialogButtonViolations(listOf("ui/DemoDialog.kt" to defaultBad))
        assertTrue("默认 OK/Cancel 且未设文案的对话框必须被点名，实际=$badHits", badHits.size == 2)

        val defaultGood = defaultBad.replace(
            "        init()\n",
            "        setOKButtonText(MpSqlVisualizerBundle.message(\"dialog.ok\"))\n" +
                "        setCancelButtonText(MpSqlVisualizerBundle.message(\"dialog.preview.cancel\"))\n" +
                "        init()\n",
        )
        assertTrue(
            "设了两处按钮文案后必须放行，实际=${dialogButtonViolations(listOf("ui/DemoDialog.kt" to defaultGood))}",
            dialogButtonViolations(listOf("ui/DemoDialog.kt" to defaultGood)).isEmpty(),
        )

        val customCancelBad = """
            internal class DemoDialog(project: Project?) : DialogWrapper(project, true) {
                init {
                    title = MpSqlVisualizerBundle.message("demo.title")
                    init()
                }
                override fun createActions(): Array<Action> = arrayOf(cancelAction)
            }
        """.trimIndent()
        val customBadHits = dialogButtonViolations(listOf("ui/DemoDialog.kt" to customCancelBad))
        assertTrue("覆盖 createActions 却用平台 cancelAction 必须被点名，实际=$customBadHits", customBadHits.size == 1)

        val shareForm = """
            internal class DemoDialog(project: Project?) : DialogWrapper(project, true) {
                init {
                    title = MpSqlVisualizerBundle.message("demo.title")
                    init()
                }
                override fun createActions(): Array<Action> = arrayOf(
                    okAction.apply { putValue(Action.NAME, MpSqlVisualizerBundle.message("dialog.ok")) },
                    cancelAction.apply { putValue(Action.NAME, MpSqlVisualizerBundle.message("share.dialog.cancel")) },
                )
            }
        """.trimIndent()
        assertTrue(
            "ShareDialog 的 putValue 形态必须放行，实际=${dialogButtonViolations(listOf("ui/DemoDialog.kt" to shareForm))}",
            dialogButtonViolations(listOf("ui/DemoDialog.kt" to shareForm)).isEmpty(),
        )
    }
}
