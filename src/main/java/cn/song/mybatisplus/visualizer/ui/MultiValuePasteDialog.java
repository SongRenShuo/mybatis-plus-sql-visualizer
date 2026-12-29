// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/MultiValuePasteDialog.kt
// （internal class : DialogWrapper → package-private final class；依赖 sql/MultiValueInput.java
//  由车道E 落地，跨车道新类可直接 import）
package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.sql.MultiValueInput;
import cn.song.mybatisplus.visualizer.sql.RuntimeSlotValues;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.Nullable;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * FR-0052 / D332-D4（改方案）：多值粘贴的<b>显式命令</b>对话框。
 *
 * <h2>为什么是对话框，而不是粘贴拦截（真机走查结论，勿再退回旧方案）</h2>
 *
 * <p>单行 {@code JBTextField} 把 {@code \n} 换成空格发生在<b>粘贴进入文档之前</b>，四种挂法全部实测无效
 * （{@code TransferHandler} 新旧两个 {@code importData} / 字段级 {@code InputMap} / AWT {@code KeyEventDispatcher} /
 * {@code JBTextField} 子类重写 {@code paste()}，读数一律是 {@code 1 2 3} 而不是 {@code 1\n2\n3}）。旧实现
 * {@code installMultiValuePaste()} 因此是死代码，已删除（说明留在 {@code SqlPreviewPanelParamPanelKt} 的
 * {@code applyMultiValuePasteText} 段头）。</p>
 *
 * <p>改成显式命令后语义反而更干净：用户点「粘贴多值…」= 明确表达「这一段是多个值」，
 * 于是 {@link MultiValueInput#normalize} 的结果写回单行框，等价于用户自己手输了一遍单行形态。</p>
 *
 * <h2>交互口径</h2>
 * <ul>
 * <li>初值 = <b>调用方传入的值框当前文本</b>（D333-D1：值框为空就是空串）；<b>不读系统剪贴板</b>——
 *   没有粘贴动作时去读用户剪贴板属越界（里面可能是密码/令牌），且旧口径正是「打开对话框看到的
 *   不是我填的东西」这个报障的成因。用户要粘贴时 {@code Ctrl+V} 进文本域是平台标准动作；</li>
 * <li>标题自适应（D333）：空框「粘贴多个值」/ 非空「编辑多个值」——有内容时它确实是在编辑；</li>
 * <li>光标置末尾、<b>不选中</b>（D333-D3）：回显是为了续写/微调，全选会让「随手一敲」清空全部值；</li>
 * <li>底部灰字实时显示「已识别 N 项」，超 {@link RuntimeSlotValues#MAX_LOOP_ITEMS} 时改说「仅取前 N 项」
 *   ——顺带补上 {@code MultiValueInput.parse} 截断的可见性；</li>
 * <li>确定按钮的可用性 = 「{@link MultiValueInput#parse} 能解析出 ≥1 项」（空白 / 只有分隔符时禁用）；</li>
 * <li><b>只解析出 1 项也允许写回</b>：{@link MultiValueInput#normalize} 在 1 项时原样返回，写回去与用户
 *   手输逐字相同——这里的 ≥2 项闸门是<b>误伤防护</b>（拦普通 Ctrl+V），而本对话框是用户的显式动作，
 *   没有误伤场景。闸门仍在 {@code MultiValueInput} 里，没有被删掉。</li>
 * </ul>
 */
class MultiValuePasteDialog extends DialogWrapper {

    /** 文本域行数（约 8 行高，够看一列几十个值）。 */
    private static final int ROWS = 8;

    private static final int COLUMNS = 40;

    private static final int DIALOG_WIDTH = 420;

    private static final int DIALOG_HEIGHT = 170;

    /** 多行文本域（约 8 行高；换行不折词，保证「一行 = 一个值」的视觉对应）。 */
    private final JBTextArea textArea;

    /** 底部灰字读数（「已识别 N 项」/「仅取前 N 项」），随文本域内容实时刷新。 */
    private final JBLabel countLabel;

    MultiValuePasteDialog(@Nullable Project project, String initialText) {
        super(project, true);

        textArea = new JBTextArea(initialText, ROWS, COLUMNS);
        textArea.setLineWrap(true);
        textArea.setWrapStyleWord(false);
        // D333-D3：光标钉在末尾且不选中——回显是「在现有内容上续写/微调」，不是「整体替换」
        textArea.setCaretPosition(textArea.getText().length());

        countLabel = new JBLabel();
        countLabel.setForeground(UIUtil.getContextHelpForeground());
        countLabel.putClientProperty("html.disable", true);

        // D333：标题自适应——空框是在「粘贴」，有内容是在「编辑」（回显上线后的常态）
        setTitle(MpSqlVisualizerBundle.message(
            initialText.isBlank() ? "panel.multiValue.paste.title" : "panel.multiValue.edit.title"));
        // 插件语言独立于 IDE 语言：平台默认 OK/Cancel 文案跟随 IDE（英文 IDE 下显示英文），
        // 必须按插件 bundle 覆盖（同 SqlPreviewDialog / ExplainPlanDialog 的既有做法）。
        setOKButtonText(MpSqlVisualizerBundle.message("dialog.ok"));
        setCancelButtonText(MpSqlVisualizerBundle.message("dialog.preview.cancel"));
        init();
        // D333 真机走查补充：文本域里 Enter 是**换行**（「一行一个值」的输入模型要求如此），
        // 于是 DialogWrapper 的默认按钮吃不到 Enter——用户会以为「敲回车就能确定」。补 Ctrl+Enter。
        textArea.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, java.awt.event.InputEvent.CTRL_DOWN_MASK),
            "multiValueConfirm");
        textArea.getActionMap().put("multiValueConfirm", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (isOKActionEnabled()) doOKAction();
            }
        });
        textArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refreshOkState();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refreshOkState();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refreshOkState();
            }
        });
        refreshOkState();
    }

    @Override
    protected JComponent createCenterPanel() {
        JBLabel hint = new JBLabel(MpSqlVisualizerBundle.message("panel.multiValue.paste.hint"));
        hint.setForeground(UIUtil.getContextHelpForeground());
        hint.putClientProperty("html.disable", true);
        hint.setBorder(JBUI.Borders.emptyBottom(6));
        JBScrollPane scroll = new JBScrollPane(textArea);
        scroll.setPreferredSize(new Dimension(JBUI.scale(DIALOG_WIDTH), JBUI.scale(DIALOG_HEIGHT)));
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(JBUI.Borders.empty(10, 12));
        panel.add(hint, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(countLabel, BorderLayout.SOUTH);
        return panel;
    }

    @Override
    public JComponent getPreferredFocusedComponent() {
        return textArea;
    }

    /** 确定按钮可用性 + 底部读数：解析出 ≥1 项才可点（空白 / 纯分隔符 ⇒ 禁用）。 */
    private void refreshOkState() {
        int total = MultiValueInput.tokenize(textArea.getText()).size();
        setOKActionEnabled(total > 0);
        countLabel.setText(countText(total));
    }

    /**
     * 底部灰字读数。
     *
     * <p>按<b>全量</b>项数（{@link MultiValueInput#tokenize}）判超限，而不是拿 {@link MultiValueInput#parse} 的返回
     * 长度比上限——{@code parse} 已截断到 {@link RuntimeSlotValues#MAX_LOOP_ITEMS}，比上限永远不成立，用户就
     * 看不到「后面还有 N 项被丢了」这条唯一提示（面板层仍无 ℹ 通道）。</p>
     */
    private String countText(int total) {
        if (total > RuntimeSlotValues.MAX_LOOP_ITEMS) {
            return MpSqlVisualizerBundle.message(
                "panel.multiValue.paste.count.truncated",
                RuntimeSlotValues.MAX_LOOP_ITEMS,
                total);
        }
        return MpSqlVisualizerBundle.message("panel.multiValue.paste.count", total);
    }

    /** 用户确认的文本（原文，未规范化——规范化由 {@code applyMultiValuePasteText} 单点负责）。 */
    String pastedText() {
        return textArea.getText();
    }

    // ------------------------------------------------------------------
    // 测试访问器
    // ------------------------------------------------------------------

    void setTextForTest(String text) {
        textArea.setText(text);
    }

    boolean okEnabledForTest() {
        return isOKActionEnabled();
    }

    /** 测试访问器：Ctrl+Enter 的确认动作（Enter 在文本域里是换行，见构造器里的绑定说明）。 */
    @Nullable
    Action confirmActionForTest() {
        return textArea.getActionMap().get("multiValueConfirm");
    }

    /** 打开瞬间的光标位置（D333-D3：应为文本长度，且无选中）。 */
    int caretForTest() {
        return textArea.getCaretPosition();
    }

    /** 打开瞬间的选中文本（D333-D3：必须为空串——全选会让「随手一敲」清空全部值）。 */
    String selectionForTest() {
        String selected = textArea.getSelectedText();
        return selected != null ? selected : "";
    }

    /** 测试访问器：OK 按钮文案（断言插件语言绑定，不受 IDE 语言影响）。 */
    String okButtonTextForTest() {
        javax.swing.JButton button = getButton(getOKAction());
        return button != null && button.getText() != null ? button.getText() : "";
    }

    /** 测试访问器：Cancel 按钮文案（断言插件语言绑定，不受 IDE 语言影响）。 */
    String cancelButtonTextForTest() {
        javax.swing.JButton button = getButton(getCancelAction());
        return button != null && button.getText() != null ? button.getText() : "";
    }

    /** 底部灰字读数（「已识别 N 项」/「仅取前 N 项」）。 */
    String countTextForTest() {
        return countLabel.getText();
    }
}
