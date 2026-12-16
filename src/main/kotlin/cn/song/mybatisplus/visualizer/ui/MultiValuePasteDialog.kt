package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.sql.MultiValueInput
import cn.song.mybatisplus.visualizer.sql.RuntimeSlotValues
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.KeyStroke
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
 * - 初值 = **调用方传入的值框当前文本**（D333-D1：值框为空就是空串）；**不读系统剪贴板**——
 *   没有粘贴动作时去读用户剪贴板属越界（里面可能是密码/令牌），且旧口径正是「打开对话框看到的
 *   不是我填的东西」这个报障的成因。用户要粘贴时 `Ctrl+V` 进文本域是平台标准动作；
 * - 标题自适应（D333）：空框「粘贴多个值」/ 非空「编辑多个值」——有内容时它确实是在编辑；
 * - 光标置末尾、**不选中**（D333-D3）：回显是为了续写/微调，全选会让「随手一敲」清空全部值；
 * - 底部灰字实时显示「已识别 N 项」，超 [RuntimeSlotValues.MAX_LOOP_ITEMS] 时改说「仅取前 N 项」
 *   ——顺带补上 `MultiValueInput.parse` 截断的可见性；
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
        // D333-D3：光标钉在末尾且不选中——回显是「在现有内容上续写/微调」，不是「整体替换」
        caretPosition = text.length
    }

    /** 底部灰字读数（「已识别 N 项」/「仅取前 N 项」），随文本域内容实时刷新。 */
    private val countLabel = JBLabel().apply {
        foreground = UIUtil.getContextHelpForeground()
        putClientProperty("html.disable", true)
    }

    init {
        // D333：标题自适应——空框是在「粘贴」，有内容是在「编辑」（回显上线后的常态）
        title = MpSqlVisualizerBundle.message(
            if (initialText.isBlank()) "panel.multiValue.paste.title" else "panel.multiValue.edit.title",
        )
        // 插件语言独立于 IDE 语言：平台默认 OK/Cancel 文案跟随 IDE（英文 IDE 下显示英文），
        // 必须按插件 bundle 覆盖（同 SqlPreviewDialog / ExplainPlanDialog 的既有做法）。
        setOKButtonText(MpSqlVisualizerBundle.message("dialog.ok"))
        setCancelButtonText(MpSqlVisualizerBundle.message("dialog.preview.cancel"))
        init()
        // D333 真机走查补充：文本域里 Enter 是**换行**（「一行一个值」的输入模型要求如此），
        // 于是 DialogWrapper 的默认按钮吃不到 Enter——用户会以为「敲回车就能确定」。补 Ctrl+Enter。
        textArea.inputMap.put(KeyStroke.getKeyStroke("ctrl ENTER"), "multiValueConfirm")
        textArea.actionMap.put(
            "multiValueConfirm",
            object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent?) {
                    if (isOKActionEnabled) doOKAction()
                }
            },
        )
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
            add(countLabel, BorderLayout.SOUTH)
        }
    }

    override fun getPreferredFocusedComponent(): JComponent = textArea

    /** 确定按钮可用性 + 底部读数：解析出 ≥1 项才可点（空白 / 纯分隔符 ⇒ 禁用）。 */
    private fun refreshOkState() {
        val total = MultiValueInput.tokenize(textArea.text).size
        isOKActionEnabled = total > 0
        countLabel.text = countText(total)
    }

    /**
     * 底部灰字读数。
     *
     * 按**全量**项数（[MultiValueInput.tokenize]）判超限，而不是拿 [MultiValueInput.parse] 的返回
     * 长度比上限——`parse` 已截断到 [RuntimeSlotValues.MAX_LOOP_ITEMS]，比上限永远不成立，用户就
     * 看不到「后面还有 N 项被丢了」这条唯一提示（面板层仍无 ℹ 通道）。
     */
    private fun countText(total: Int): String =
        if (total > RuntimeSlotValues.MAX_LOOP_ITEMS) {
            MpSqlVisualizerBundle.message(
                "panel.multiValue.paste.count.truncated",
                RuntimeSlotValues.MAX_LOOP_ITEMS,
                total,
            )
        } else {
            MpSqlVisualizerBundle.message("panel.multiValue.paste.count", total)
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

    /** 测试访问器：Ctrl+Enter 的确认动作（Enter 在文本域里是换行，见 init 里的绑定说明）。 */
    internal fun confirmActionForTest(): javax.swing.Action? = textArea.actionMap.get("multiValueConfirm")

    /** 打开瞬间的光标位置（D333-D3：应为文本长度，且无选中）。 */
    internal fun caretForTest(): Int = textArea.caretPosition

    /** 打开瞬间的选中文本（D333-D3：必须为空串——全选会让「随手一敲」清空全部值）。 */
    internal fun selectionForTest(): String = textArea.selectedText.orEmpty()

    /** 测试访问器：OK 按钮文案（断言插件语言绑定，不受 IDE 语言影响）。 */
    internal fun okButtonTextForTest(): String = getButtonMap()[okAction]?.text ?: ""

    /** 测试访问器：Cancel 按钮文案（断言插件语言绑定，不受 IDE 语言影响）。 */
    internal fun cancelButtonTextForTest(): String = getButtonMap()[cancelAction]?.text ?: ""

    /** 底部灰字读数（「已识别 N 项」/「仅取前 N 项」）。 */
    internal fun countTextForTest(): String = countLabel.text

    companion object {
        /** 文本域行数（约 8 行高，够看一列几十个值）。 */
        private const val ROWS = 8

        private const val COLUMNS = 40

        private const val DIALOG_WIDTH = 420

        private const val DIALOG_HEIGHT = 170
    }
}
