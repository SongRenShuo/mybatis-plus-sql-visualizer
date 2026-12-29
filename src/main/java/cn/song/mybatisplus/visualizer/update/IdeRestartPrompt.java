package cn.song.mybatisplus.visualizer.update;

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.ui.Messages;

/**
 * 「重启 IDE」的统一入口（T-UsageViolations P5）。
 *
 * <h2>为什么不再用平台的 {@code RestartDialogImpl.restartWithConfirmation()}</h2>
 *
 * <p>平台的 {@code com.intellij.util.ui.RestartDialogImpl}（含其 {@code Companion} 与
 * {@code restartWithConfirmation}）整类是 {@code @ApiStatus.Experimental}——verifyPlugin 在三个目标上
 * 各记 12 处 experimental usage，Marketplace 的 WARNINGS 因此清不掉。243（{@code util-8.jar}）与
 * 263（{@code intellij.platform.core.jar}）的
 * {@code com.intellij.openapi.application.Application.restart()} / {@code isRestartCapable()}
 * 字节码<b>无任何 {@code @Deprecated} / {@code @ApiStatus} 注解</b>（javap 实证），是同一语义的
 * 非 experimental 出口：平台那个确认框本来就是「弹一问 → {@code Application.restart()}」。</p>
 *
 * <h2>语义对齐（与原确认框一致）</h2>
 *
 * <p>原 {@code restartWithConfirmation()} = 弹「重启 IDE？」→ 用户确认 → 重启。本入口逐条照搬，只把对话框
 * 换成仓内既有的 {@code Messages.showYesNoDialog} 约定（与 {@code ParamSchemeManagerDialog} /
 * {@code SqlSuppressManagerDialog} / {@code LogToSqlPanel} 同款），文案走 bundle（不硬编码）。</p>
 *
 * <p>{@code isRestartCapable()} 为假（平台自述当前环境不能自重启，例如部分调试/受限启动）时<b>不弹框、
 * 不重启</b>，只记一条 INFO——此时弹了框也重启不了，徒增误导。</p>
 *
 * <h2>调用点</h2>
 *
 * <p>设置页「重启 IDE」按钮（{@code cn.song.mybatisplus.visualizer.config.UpdateSection.restartAction} 的
 * 默认实现，仍是可注入 seam）、热更新兜底通知动作（{@link HotUpdateSettingsGuard}）、启动更新
 * 「重启 IDE 生效」通知动作（{@link StartupUpdateCheck}）。三处都在 EDT（按钮点击 / 通知动作回调）触发。</p>
 */
public final class IdeRestartPrompt {

    public static final IdeRestartPrompt INSTANCE = new IdeRestartPrompt();

    private IdeRestartPrompt() {
    }

    private static final Logger LOG = Logger.getInstance(IdeRestartPrompt.class);

    /** 弹确认框；用户点「是」则调用 {@code Application.restart()}。 */
    public void restartWithConfirmation() {
        Application application = ApplicationManager.getApplication();
        if (application == null) return;
        if (!application.isRestartCapable()) {
            LOG.info("T-UsageViolations P5: 当前环境 isRestartCapable=false，跳过重启（不弹确认框）");
            return;
        }
        int confirmed = Messages.showYesNoDialog(
            MpSqlVisualizerBundle.message("update.restartConfirm.content"),
            MpSqlVisualizerBundle.message("update.restartConfirm.title"),
            Messages.getQuestionIcon()
        );
        if (confirmed == Messages.YES) application.restart();
    }
}
