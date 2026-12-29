// T-SyncK2JMaster183 自 master util/ChooseOptionDialog.kt 顶层函数移植
package cn.song.mybatisplus.visualizer.util;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * T-UsageViolations P4b：{@code Messages.showChooseDialog(...)} 的自建替代。
 *
 * <p>{@code Messages.showChooseDialog} 的两个重载（带/不带 Project）在 243/253/263 均标
 * {@code @Deprecated}；平台给的活口是 {@code Messages.showEditableChooseDialog}——那是<b>可编辑</b>
 * 输入框（用户能敲任意文本，需要 {@code InputValidator} 拦），与本处「从固定格式清单里四选一」的语义
 * 不符（且丢了 Project 父窗口，模态归属变差）。故按 DialogWrapper + 不可编辑 {@code ComboBox} 自建，
 * 参数顺序与旧调用逐位对齐，返回值口径不变：<b>选中下标，取消 -1</b>。</p>
 *
 * <p>只在真机/沙盒的交互路径上走（单测不触达），故不引测试缝。</p>
 *
 * <p>Kotlin 顶层函数 {@code chooseOptionIndex} 的 Java 承载（{@code internal} → {@code public}）。</p>
 */
public final class ChooseOptionDialogKt {

    private ChooseOptionDialogKt() {
    }

    /**
     * 弹「固定清单四选一」模态对话框。
     *
     * @return 选中下标；取消返回 -1
     */
    public static int chooseOptionIndex(@Nullable Project project,
                                        @NotNull String message,
                                        @NotNull String title,
                                        @Nullable Icon icon,
                                        @NotNull String[] options,
                                        @NotNull String defaultOption) {
        ChooseOptionDialog dialog = new ChooseOptionDialog(project, message, title, icon, options, defaultOption);
        return dialog.showAndGet() ? dialog.getSelectedIndex() : -1;
    }
}
