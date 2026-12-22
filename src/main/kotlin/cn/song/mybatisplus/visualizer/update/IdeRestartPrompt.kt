package cn.song.mybatisplus.visualizer.update

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.ui.Messages

/**
 * 「重启 IDE」的统一入口（T-UsageViolations P5）。
 *
 * ## 为什么不再用平台的 `RestartDialogImpl.restartWithConfirmation()`
 *
 * 平台的 `com.intellij.util.ui.RestartDialogImpl`（含其 `Companion` 与 `restartWithConfirmation`）
 * 整类是 `@ApiStatus.Experimental`——verifyPlugin 在三个目标上各记 12 处 experimental usage，
 * Marketplace 的 WARNINGS 因此清不掉。243（`util-8.jar`）与 263（`intellij.platform.core.jar`）
 * 的 `com.intellij.openapi.application.Application.restart()` / `isRestartCapable()` 字节码
 * **无任何 `@Deprecated` / `@ApiStatus` 注解**（javap 实证），是同一语义的非 experimental 出口：
 * 平台那个确认框本来就是「弹一问 → `Application.restart()`」。
 *
 * ## 语义对齐（与原确认框一致）
 *
 * 原 `restartWithConfirmation()` = 弹「重启 IDE？」→ 用户确认 → 重启。本入口逐条照搬，只把对话框
 * 换成仓内既有的 `Messages.showYesNoDialog` 约定（与 `ParamSchemeManagerDialog` /
 * `SqlSuppressManagerDialog` / `LogToSqlPanel` 同款），文案走 bundle（不硬编码）。
 *
 * `isRestartCapable()` 为假（平台自述当前环境不能自重启，例如部分调试/受限启动）时**不弹框、
 * 不重启**，只记一条 INFO——此时弹了框也重启不了，徒增误导。
 *
 * ## 调用点
 *
 * 设置页「重启 IDE」按钮（[cn.song.mybatisplus.visualizer.config.UpdateSection.restartAction] 的
 * 默认实现，仍是可注入 seam）、热更新兜底通知动作（[HotUpdateSettingsGuard]）、启动更新
 * 「重启 IDE 生效」通知动作（[StartupUpdateCheck]）。三处都在 EDT（按钮点击 / 通知动作回调）触发。
 */
internal object IdeRestartPrompt {

    private val LOG = Logger.getInstance(IdeRestartPrompt::class.java)

    /** 弹确认框；用户点「是」则调用 [com.intellij.openapi.application.Application.restart]。 */
    fun restartWithConfirmation() {
        val application = ApplicationManager.getApplication() ?: return
        if (!application.isRestartCapable) {
            LOG.info("T-UsageViolations P5: 当前环境 isRestartCapable=false，跳过重启（不弹确认框）")
            return
        }
        val confirmed = Messages.showYesNoDialog(
            MpSqlVisualizerBundle.message("update.restartConfirm.content"),
            MpSqlVisualizerBundle.message("update.restartConfirm.title"),
            Messages.getQuestionIcon(),
        )
        if (confirmed == Messages.YES) application.restart()
    }
}
