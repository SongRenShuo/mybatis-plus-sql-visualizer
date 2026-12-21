package cn.song.mybatisplus.visualizer.util

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * T-UsageViolations P4b：`Messages.showChooseDialog(...)` 的自建替代。
 *
 * `Messages.showChooseDialog` 的两个重载（带/不带 Project）在 243/253/263 均标 `@Deprecated`；
 * 平台给的活口是 `Messages.showEditableChooseDialog`——那是**可编辑**输入框（用户能敲任意文本，
 * 需要 `InputValidator` 拦），与本处「从固定格式清单里四选一」的语义不符（且丢了 Project 父窗口，
 * 模态归属变差）。故按 DialogWrapper + 不可编辑 `ComboBox` 自建，参数顺序与旧调用逐位对齐，
 * 返回值口径不变：**选中下标，取消 -1**。
 *
 * 只在真机/沙盒的交互路径上走（单测不触达），故不引测试缝。
 */
internal fun chooseOptionIndex(
    project: Project?,
    message: String,
    title: String,
    icon: Icon?,
    options: Array<String>,
    defaultOption: String,
): Int {
    val dialog = ChooseOptionDialog(project, message, title, icon, options, defaultOption)
    return if (dialog.showAndGet()) dialog.selectedIndex else -1
}

private class ChooseOptionDialog(
    project: Project?,
    private val message: String,
    title: String,
    private val icon: Icon?,
    options: Array<String>,
    defaultOption: String,
) : DialogWrapper(project, true) {

    private val combo = ComboBox(options)

    init {
        setTitle(title)
        combo.selectedItem = defaultOption
        // DialogButtonTextLocalizationGuardTest：默认 OK/Cancel 必须走插件 bundle
        // （否则中文插件下按钮显示平台英文文案）。
        setOKButtonText(MpSqlVisualizerBundle.message("dialog.ok"))
        setCancelButtonText(MpSqlVisualizerBundle.message("dialog.preview.cancel"))
        init()
    }

    val selectedIndex: Int get() = combo.selectedIndex

    override fun createCenterPanel(): JComponent {
        val textLine = JPanel(BorderLayout(JBUI.scale(8), 0))
        if (icon != null) textLine.add(JLabel(icon), BorderLayout.WEST)
        textLine.add(JLabel(message), BorderLayout.CENTER)
        return JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(8))).apply {
            add(textLine, BorderLayout.NORTH)
            add(combo, BorderLayout.CENTER)
        }
    }
}
