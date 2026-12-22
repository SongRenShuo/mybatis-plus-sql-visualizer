package cn.song.mybatisplus.visualizer.ui

import com.intellij.ui.components.JBPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.panel
import java.awt.BorderLayout
import javax.swing.JComponent

/**
 * T-UsageViolations P4c：可折叠分区（标题 + 可折叠内容区）。
 *
 * **为什么需要它**：此前两处折叠件（预设方案行 / 分片路由行）用的是
 * `com.intellij.ui.HideableTitledPanel`，该**类**在 243 起标 `@Deprecated`
 * （`@deprecated Use Kotlin UI DSL 2, see Panel#collapsibleGroup`），verifier 按类引用计数。
 * 平台指定的替代就是 Kotlin UI DSL 2 的 `Panel.collapsibleGroup`（243 ✓，非 deprecated）。
 *
 * **形态**：DSL 的 `collapsibleGroup` 只能在 `panel { }` 里用、且返回的是 DSL 的
 * [CollapsibleRow]（不是 Component），而调用点要的是「能塞进 `paramPanel`（BoxLayout Y_AXIS）
 * 的组件 + 可读写的展开态」。本类把两者合成一个 JBPanel：
 *  - 对外是普通组件（可 `add` 进 paramPanel、可 `name =` 锚点、可被 `getAncestorOfClass` 找到）；
 *  - 折叠态读写走 [isExpanded]，委托给 DSL 的 `CollapsibleRow.expanded`（243/253/263 三版本均在）。
 *
 * **折叠语义与 HideableTitledPanel 对齐**（243 源码逐条比对）：缺省状态由调用点给（`expanded`），
 * 折叠时内容区组件 `setVisible(false)`（DSL 的 `Panel.visible(false)` → 单元格
 * `viewComponent.setVisible(false)`，不占竖向空间），标题行保留且可点；`packWindowHeight`
 * 保持 DSL 缺省 false —— 等价于原调用点显式传的 `adjustWindow=false`（预览面板嵌在弹窗/工具窗
 * 内容区，折叠/展开不得改祖先 Window 尺寸）。
 */
internal class CollapsibleSection(
    title: String,
    expanded: Boolean,
    content: JComponent,
) : JBPanel<CollapsibleSection>(BorderLayout()) {

    /** DSL 折叠行句柄（构造期由 `collapsibleGroup` 返回，之后只读写它的 expanded）。 */
    private val foldRow: CollapsibleRow

    init {
        var captured: CollapsibleRow? = null
        val dsl = panel {
            // 243 的 collapsibleGroup(title, indent, init)：第二参是 indent（无 expanded 参数，
            // 平台固定建为折叠态）——展开态由下面显式赋值，跨版本语义一致。
            captured = collapsibleGroup(title, false) {
                row {
                    cell(content).align(AlignX.FILL)
                }
            }
        }
        foldRow = captured ?: throw IllegalStateException("collapsibleGroup 未返回折叠行（平台契约变化）")
        add(dsl, BorderLayout.CENTER)
        foldRow.expanded = expanded
    }

    /** 当前展开态（true=展开，内容可见）。等价原 `HideableTitledPanel.isExpanded()`。 */
    var isExpanded: Boolean
        get() = foldRow.expanded
        set(value) {
            foldRow.expanded = value
        }
}
