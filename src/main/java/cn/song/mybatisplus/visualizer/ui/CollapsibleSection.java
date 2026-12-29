// T-SyncK2JMaster183 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/CollapsibleSection.kt 移植
// （internal class → package-private final class；Kotlin UI DSL 2 的 panel { } / collapsibleGroup 从 Java 侧按
//  Function1 直调平台门面 BuilderKt.panel / Panel.collapsibleGroup）
package cn.song.mybatisplus.visualizer.ui;

import com.intellij.openapi.ui.DialogPanel;
import com.intellij.ui.components.JBPanel;
// 注：master 侧 `AlignX.FILL` 是 AlignX 的嵌套 object（水平填充）。Java 里 `AlignX.FILL` 会被解析成
// 从 Align 继承来的同名静态字段（AlignBoth，水平+垂直都填充），故此处单类型导入嵌套类本体再取 INSTANCE。
import com.intellij.ui.dsl.builder.AlignX.FILL;
import com.intellij.ui.dsl.builder.BuilderKt;
import com.intellij.ui.dsl.builder.CollapsibleRow;
import kotlin.Unit;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.BorderLayout;

/**
 * T-UsageViolations P4c：可折叠分区（标题 + 可折叠内容区）。
 *
 * <p><b>为什么需要它</b>：此前两处折叠件（预设方案行 / 分片路由行）用的是
 * {@code com.intellij.ui.HideableTitledPanel}，该<b>类</b>在 243 起标 {@code @Deprecated}
 * （{@code @deprecated Use Kotlin UI DSL 2, see Panel#collapsibleGroup}），verifier 按类引用计数。
 * 平台指定的替代就是 Kotlin UI DSL 2 的 {@code Panel.collapsibleGroup}（243 ✓，非 deprecated）。</p>
 *
 * <p><b>形态</b>：DSL 的 {@code collapsibleGroup} 只能在 {@code panel { }} 里用、且返回的是 DSL 的
 * {@link CollapsibleRow}（不是 Component），而调用点要的是「能塞进 {@code paramPanel}（BoxLayout Y_AXIS）
 * 的组件 + 可读写的展开态」。本类把两者合成一个 JBPanel：</p>
 * <ul>
 * <li>对外是普通组件（可 {@code add} 进 paramPanel、可 {@code name =} 锚点、可被 {@code getAncestorOfClass} 找到）；</li>
 * <li>折叠态读写走 {@link #isExpanded()}，委托给 DSL 的 {@code CollapsibleRow.expanded}（243/253/263 三版本均在）。</li>
 * </ul>
 *
 * <p><b>折叠语义与 HideableTitledPanel 对齐</b>（243 源码逐条比对）：缺省状态由调用点给（{@code expanded}），
 * 折叠时内容区组件 {@code setVisible(false)}（DSL 的 {@code Panel.visible(false)} → 单元格
 * {@code viewComponent.setVisible(false)}，不占竖向空间），标题行保留且可点；{@code packWindowHeight}
 * 保持 DSL 缺省 false —— 等价于原调用点显式传的 {@code adjustWindow=false}（预览面板嵌在弹窗/工具窗
 * 内容区，折叠/展开不得改祖先 Window 尺寸）。</p>
 */
final class CollapsibleSection extends JBPanel<CollapsibleSection> {

    /** DSL 折叠行句柄（构造期由 {@code collapsibleGroup} 返回，之后只读写它的 expanded）。 */
    private final CollapsibleRow foldRow;

    CollapsibleSection(String title, boolean expanded, JComponent content) {
        super(new BorderLayout());
        // Kotlin 的局部 var captured 在 lambda 内赋值 → Java 用单元素数组承接（等价的「闭包写外部变量」）。
        CollapsibleRow[] captured = new CollapsibleRow[1];
        DialogPanel dsl = BuilderKt.panel(panel -> {
            // 243 的 collapsibleGroup(title, indent, init)：第二参是 indent（无 expanded 参数，
            // 平台固定建为折叠态）——展开态由下面显式赋值，跨版本语义一致。
            captured[0] = panel.collapsibleGroup(title, false, groupPanel -> {
                groupPanel.row((JLabel) null, row -> {
                    row.cell(content).align(FILL.INSTANCE);
                    return Unit.INSTANCE;
                });
                return Unit.INSTANCE;
            });
            return Unit.INSTANCE;
        });
        CollapsibleRow row = captured[0];
        if (row == null) {
            throw new IllegalStateException("collapsibleGroup 未返回折叠行（平台契约变化）");
        }
        foldRow = row;
        add(dsl, BorderLayout.CENTER);
        foldRow.setExpanded(expanded);
    }

    /** 当前展开态（true=展开，内容可见）。等价原 {@code HideableTitledPanel.isExpanded()}。 */
    public boolean isExpanded() {
        return foldRow.getExpanded();
    }

    public void setExpanded(boolean value) {
        foldRow.setExpanded(value);
    }
}
