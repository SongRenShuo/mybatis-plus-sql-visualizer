package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.sql.MultiValueInput
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.UiTextClipboard
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * FR-0052 / D332-D4（改方案）：多值粘贴的**显式命令**对话框。
 *
 * ## 为什么是对话框，而不是粘贴拦截（真机走查结论，勿再退回旧方案）
 *
 * 单行 `JBTextField` 把 `\n` 换成空格发生在**粘贴进入文档之前**，四种挂法全部实测无效
 * （`TransferHandler` 新旧两个 `importData` / 字段级 `InputMap` / AWT `KeyEventDispatcher` /
 * `JBTextField` 子类重写 `paste()`，读数一律是 `1 2 3` 而不是 `1\n2\n3`）。旧实现
 * `installMultiValuePaste()` 因此是死代码，已删除（说明留在 `SqlPreviewPanelParamPanel.kt` 的
 * `applyMultiValuePasteText` 段头）。
 *
 * 改成显式命令后语义反而更干净：用户点「粘贴多值…」= 明确表达「这一段是多个值」，
 * 于是 [MultiValueInput.normalize] 的结果写回单行框，等价于用户自己手输了一遍单行形态。
 *
 * ## 交互口径
 *
 * - 初值优先取**系统剪贴板**文本（`从 DBX 复制一列` 后点按钮即免粘贴），剪贴板为空则空；
 * - 确定按钮的可用性 = 「[MultiValueInput.parse] 能解析出 ≥1 项」（空白 / 只有分隔符时禁用）；
 * - **只解析出 1 项也允许写回**：[MultiValueInput.normalize] 在 1 项时原样返回，写回去与用户
 *   手输逐字相同——这里的 ≥2 项闸门是**误伤防护**（拦普通 Ctrl+V），而本对话框是用户的显式动作，
 *   没有误伤场景。闸门仍在 `MultiValueInput` 里，没有被删掉。
 */
internal class MultiValuePasteDialog(
    project: Project?,
    initialText: String,
) : DialogWrapper(project, true) {

    /** 多行文本域（约 8 行高；换行不折词，保证「一行 = 一个值」的视觉对应）。 */
    private val textArea = JBTextArea(initialText, ROWS, COLUMNS).apply {
        lineWrap = true
        wrapStyleWord = false
    }

    init {
        title = MpSqlVisualizerBundle.message("panel.multiValue.paste.title")
        init()
        textArea.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = refreshOkState()
            override fun removeUpdate(e: DocumentEvent?) = refreshOkState()
            override fun changedUpdate(e: DocumentEvent?) = refreshOkState()
        })
        refreshOkState()
    }

    override fun createCenterPanel(): JComponent {
        val hint = JBLabel(MpSqlVisualizerBundle.message("panel.multiValue.paste.hint")).apply {
            foreground = UIUtil.getContextHelpForeground()
            putClientProperty("html.disable", true)
            border = JBUI.Borders.emptyBottom(6)
        }
        val scroll = JBScrollPane(textArea).apply {
            preferredSize = Dimension(JBUI.scale(DIALOG_WIDTH), JBUI.scale(DIALOG_HEIGHT))
        }
        return JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(10, 12)
            add(hint, BorderLayout.NORTH)
            add(scroll, BorderLayout.CENTER)
        }
    }

    override fun getPreferredFocusedComponent(): JComponent = textArea

    /** 确定按钮可用性：解析出 ≥1 项才可点（空白 / 纯分隔符 ⇒ 禁用）。 */
    private fun refreshOkState() {
        isOKActionEnabled = MultiValueInput.parse(textArea.text).isNotEmpty()
    }

    /** 用户确认的文本（原文，未规范化——规范化由 [applyMultiValuePasteText] 单点负责）。 */
    internal fun pastedText(): String = textArea.text

    // ------------------------------------------------------------------
    // 测试访问器
    // ------------------------------------------------------------------

    internal fun setTextForTest(text: String) {
        textArea.text = text
    }

    internal fun okEnabledForTest(): Boolean = isOKActionEnabled

    companion object {
        /** 文本域行数（约 8 行高，够看一列几十个值）。 */
        private const val ROWS = 8

        private const val COLUMNS = 40

        private const val DIALOG_WIDTH = 420

        private const val DIALOG_HEIGHT = 170

        /**
         * 对话框初值：系统剪贴板文本（无文本内容 / 读取失败 ⇒ 空串）。
         *
         * 走 [UiTextClipboard] 与全仓剪贴板读写同轨（平台 `CopyPasteManager`，与编辑器复制栈互通）；
         * 读取失败只可能让「预填」这一步退化，不该把对话框开不出来，故 runCatching 兜住。
         */
        internal fun clipboardSeed(): String = runCatching { UiTextClipboard.readText() }.getOrNull().orEmpty()
    }
}
