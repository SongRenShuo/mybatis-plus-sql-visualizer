// T-SyncK2JMaster183 自 master util/ChooseOptionDialog.kt 私有类移植
package cn.song.mybatisplus.visualizer.util;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;

/**
 * {@link ChooseOptionDialogKt#chooseOptionIndex} 的对话框实现体（master 侧为同文件私有类）。
 *
 * <p>不可编辑 {@code ComboBox} + 消息行；默认 OK/Cancel 按钮文案走插件 bundle。</p>
 */
public class ChooseOptionDialog extends DialogWrapper {

    private final String message;
    private final Icon icon;
    private final ComboBox<String> combo;

    public ChooseOptionDialog(@Nullable Project project,
                              @NotNull String message,
                              @NotNull String title,
                              @Nullable Icon icon,
                              @NotNull String[] options,
                              @NotNull String defaultOption) {
        super(project, true);
        this.message = message;
        this.icon = icon;
        this.combo = new ComboBox<>(options);

        setTitle(title);
        combo.setSelectedItem(defaultOption);
        // DialogButtonTextLocalizationGuardTest：默认 OK/Cancel 必须走插件 bundle
        // （否则中文插件下按钮显示平台英文文案）。
        setOKButtonText(MpSqlVisualizerBundle.message("dialog.ok"));
        setCancelButtonText(MpSqlVisualizerBundle.message("dialog.preview.cancel"));
        init();
    }

    public int getSelectedIndex() {
        return combo.getSelectedIndex();
    }

    @Override
    protected JComponent createCenterPanel() {
        JPanel textLine = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        if (icon != null) textLine.add(new JLabel(icon), BorderLayout.WEST);
        textLine.add(new JLabel(message), BorderLayout.CENTER);
        JPanel panel = new JPanel(new BorderLayout(JBUI.scale(8), JBUI.scale(8)));
        panel.add(textLine, BorderLayout.NORTH);
        panel.add(combo, BorderLayout.CENTER);
        return panel;
    }
}
