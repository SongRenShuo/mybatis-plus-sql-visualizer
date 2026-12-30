package cn.song.mybatisplus.visualizer.ui.format

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.replaceActionSilently
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.AnActionWrapper
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.Key

/**
 * ReformatCode 有条件接管（FR-0068 第二笔，主控拍板「按建议来」方案 A；依据
 * `docs/调研报告/20261229-1810-注解XML-SQL格式化快捷键条件接管-调研报告.md`）。
 *
 * 机制（243 `IdeKeyEventDispatcher.kt:810-832` 实锤）：同键位多 action 的裁决是
 * 「第一个 update() 启用者赢、禁用即让位、无歧义弹窗」。把全局 `ReformatCode` 用
 * [replaceActionSilently] 换成 [FormatSourceSqlAction]（[AnActionWrapper] 委托型接管件）：
 * - 光标落在插件认定的 SQL 区域（注解串接 / XML 语句 tag，[FormatSourceSqlAction.targetOf] 判定）→
 *   启用并执行就地 SQL 格式化（文案「格式化 SQL」）；
 * - 其余任何位置 → 逐字节委托平台原动作（update/actionPerformed 双向，零行为差异）。
 *
 * **键位跟随是免费的**（报告 §2，硬约束达成路径）：`replaceAction` 后平台对每次注册都回填
 * `ProxyShortcutSet(actionId)`，按活动 keymap **惰性解析**——用户自定义键位/多键位自动跟随，
 * 不需要 setShortcutSet（平台 `@Internal` + verifyPlugin 打红）、不需要 keymap 监听、不写死键位。
 *
 * 作用域＝**编辑器 userData 打标 + 引用计数**（复制 `EditorCommentShortcuts` 同构先例，
 * T-CommentShortcutKeymap 已在 243 真机跑通）：打标编辑器（mapper XML / 含注解 SQL 的 Java）
 * 首个出现时换入，最后一个卸载时换回原动作。换回仅在 `getAction(id) === 本接管件` 时执行
 * （防覆盖第三方在期间的替换）。
 *
 * 风险对表（报告 §7）：
 * ① update 是按键裁决点：判定复用 [FormatSourceSqlAction.targetOf] 的 O(1) PSI 锚点
 *    （getParentOfType 上爬，无 resolve / 无索引查询 / 无全文扫描），线程经 [AnActionWrapper]
 *    继承原动作的 BGT（`ReformatCodeAction.getActionUpdateThread() = BGT`，报告 §3）；
 * ② 全局性：非打标路径逐字节委托；禁直接 setShortcutSet（一律走 [replaceActionSilently]
 *    的 EMPTY-豁免协议）；
 * ③ dumb mode：[AnActionWrapper.isDumbAware] 递归委托原动作（平台 ReformatCodeAction 自身
 *    DumbAware），update 判定只做 PSI 结构上爬（dumb 态安全），不做 resolve。
 *
 * 安装时机：项目启动（[ReformatCodeTakeoverActivity]）注册编辑器工厂监听，对 mapper XML /
 * Java 文件的编辑器打标（文件级判定 O(1)：扩展名 + 文件名 pattern），全部编辑器关闭时换回。
 */
internal object ReformatCodeTakeover {

    /**
     * 平台 ReformatCode 动作 id。注：本平台版本的 `IdeActions` 无 ReformatCode 常量
     * （先例 SqlPreviewPanelSqlView.reformatShortcuts 同口径），用 id 字符串。
     */
    internal const val ACTION_REFORMAT_CODE = "ReformatCode"

    /** 打标 Key：userData 在场 = 该编辑器走本接管（Ctrl+Alt+L 有条件判 SQL 区域）。 */
    private val MARKER = Key.create<Boolean>("mpsv.editor.reformatSqlTakeover")

    private var installedAction: FormatSourceSqlAction? = null
    private var refCount = 0

    /** 给 [editor] 打标并确保全局动作已换入（幂等：重复打标不重复计数）。 */
    @Synchronized
    fun install(editor: Editor) {
        if (editor.getUserData(MARKER) == true) return
        editor.putUserData(MARKER, true)
        if (installedAction == null) {
            val manager = ActionManager.getInstance()
            val original = manager.getAction(ACTION_REFORMAT_CODE) ?: return
            val replacement = FormatSourceSqlAction(original)
            manager.replaceActionSilently(ACTION_REFORMAT_CODE, replacement)
            installedAction = replacement
            refCount = 0
        }
        refCount++
    }

    /** 摘除 [editor] 打标；最后一个打标编辑器卸载时换回原动作（幂等：未打标零动作）。 */
    @Synchronized
    fun uninstall(editor: Editor) {
        if (editor.getUserData(MARKER) != true) return
        editor.putUserData(MARKER, null)
        refCount--
        if (refCount <= 0) {
            installedAction?.let { replacement ->
                val manager = ActionManager.getInstance()
                // 只在当前在位的仍是本接管件时换回（防覆盖别的组件在期间的替换）
                if (manager.getAction(ACTION_REFORMAT_CODE) === replacement) {
                    manager.replaceActionSilently(ACTION_REFORMAT_CODE, replacement.reformatDelegate!!)
                }
            }
            installedAction = null
            refCount = 0
        }
    }

    /** 该编辑器是否已被本接管打标（判定与动作内一致；测试与排障用）。 */
    internal fun isMarked(editor: Editor): Boolean = editor.getUserData(MARKER) == true

    /**
     * 文件是否**值得打标**（零成本的扩展名预筛）。
     *
     * T-PerfSweep37 券04：本函数**只做扩展名预筛、不再是最终裁决**——`.xml` 在这里是宽口径
     * （pom.xml / AndroidManifest / 任意 spring 配置都会命中），因为「是不是 mapper XML」
     * 需要 rootTag 名，属 PSI 读取、不能塞进这个纯字符串 O(1) 判定（调用点在校程工作线程
     * 与 EDT 两处，加 PSI 读会引入读动作纪律与启动期成本）。
     *
     * 真正的裁决在 [FormatSourceSqlAction.update]：光标不在 MyBatis SQL 区域时逐字节委托
     * 平台原动作，非 mapper XML 上 Ctrl+Alt+L 行为与原版**完全一致**（只多一次 O(1) PSI 上爬）。
     * 见 `ReformatCodeTakeoverActivity.isCandidate` 的 rootTag 二次收窄——它已在读动作内。
     */
    internal fun isCandidateFile(fileName: String): Boolean =
        fileName.endsWith(".xml") || fileName.endsWith(".java")
}
