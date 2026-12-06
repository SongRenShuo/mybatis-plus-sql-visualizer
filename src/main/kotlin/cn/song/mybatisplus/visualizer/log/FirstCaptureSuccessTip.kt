package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.feedback.FeedbackReporting
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project

/**
 * 首次捕获成功的一次性轻提示（D317，r48 落地册 §二；r47 D275 的「首次成功反馈」半项）。
 *
 * 动机——「第一公里」缺口：`logAutoCaptureOnStart` 默认关（本项**不改**该默认值，`userArmed`
 * 兜底机制维持），新装用户第一次抓到 SQL 时窗口自动展开了，但没有任何一句话告诉他
 * 「捕获已经生效、这里能看能预览」。本提示只补这一句话：INFO 级气球 + 一个「遇到问题？」
 * 动作，动作复用既有反馈入口（[FeedbackReporting.openManualDialog]，D236 断点 C 顺带露出，
 * 不新增入口结构）。
 *
 * 防打扰约束：
 *  - **只出现一次**——[PluginSettings.State.firstCaptureSuccessTipShown] 每安装一次性，跨会话/跨项目；
 *    展示权领取与置位在同一临界区（[claimAndMark]），并发首捕只弹一条；
 *  - **老用户不弹**——本会话里用户已手动点过「捕捉」（`userArmed=true`，说明他自己已经找到并用上了
 *    面板）不弹（r48 §二红线：只服务新装第一公里）；
 *  - **本次指路已弹则不叠**——[FirstCaptureGuide] 这一条回调里发了气球就让位，不在同一时刻叠两条
 *    「看这里」；
 *  - headless（isUnitTestMode）静默（平台通知 API 测试进程降级路径，不入）。
 *
 * 挂载点：[SqlLogManager] 的缓冲 onEntryAccepted 出口，紧随 [FirstCaptureGuide]（零新增监听链）；
 * 展示决策抽 [shouldTip] 纯函数供裸 JUnit 覆盖，领取路径见 [claimAndMark]。
 */
object FirstCaptureSuccessTip {

    private const val NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview"

    /** 一次性展示权领取锁：判定与置位在同一临界区，并发首捕只有一方领取成功。 */
    private val claimLock = Any()

    /**
     * 测试缝（object 级静态；按 LESSONS L152 用例须在 tearDown 置 null）：被调到时回传决策入参。
     * headless 下通知路径静默，接线是否成立只能靠它观测（[SqlLogManager] 的 onEntryAccepted 出口
     * 摘掉本入口 → 接线用例即红）。生产路径恒 null。
     */
    @Volatile
    internal var onDecideForTest: ((alreadyShown: Boolean, userArmed: Boolean, decided: Boolean) -> Unit)? = null

    /**
     * 每次成功入队回调（[SqlLogManager] 挂载；headless 下恒静默）。
     *
     * @param guideShown 本次回调里 [FirstCaptureGuide] 是否已发指路气球——是则让位（不叠两条信号）
     * @param userArmed 本会话里用户是否已手动点过「捕捉」（[SqlLogManager.userArmed]）
     */
    fun onEntryAccepted(project: Project, buffer: SqlLogEntryBuffer, guideShown: Boolean, userArmed: Boolean) {
        val alreadyShown = PluginSettings.getInstance().state.firstCaptureSuccessTipShown
        val decided = claimAndMark(
            guideShownThisTime = guideShown,
            userArmed = userArmed,
            bufferCount = buffer.size(),
            unitTestMode = ApplicationManager.getApplication()?.isUnitTestMode == true,
        )
        onDecideForTest?.invoke(alreadyShown, userArmed, decided)
        if (!decided) return
        if (project.isDisposed) return
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            runCatching {
                val notification = NotificationGroupManager.getInstance()
                    .getNotificationGroup(NOTIFICATION_GROUP_ID)
                    .createNotification(
                        MpSqlVisualizerBundle.message("onboarding.captureSuccess.title"),
                        MpSqlVisualizerBundle.message("onboarding.captureSuccess.content"),
                        NotificationType.INFORMATION,
                    )
                notification.addAction(
                    com.intellij.notification.NotificationAction.createSimpleExpiring(
                        MpSqlVisualizerBundle.message("onboarding.captureSuccess.feedback"),
                    ) {
                        FeedbackReporting.openManualDialog(project)
                    },
                )
                notification.notify(project)
            }
        }
    }

    /**
     * 领取一次性展示权：判定与置位在同一临界区（[claimLock]）——并发首捕只有首个进入者看到
     * 「未展示」并置位，后到者在同一把锁上读到已置位即返回 false；只有领取者投递通知。
     * headless 下不置位（通知路径静默，不消耗一次性名额）。
     */
    internal fun claimAndMark(
        guideShownThisTime: Boolean,
        userArmed: Boolean,
        bufferCount: Int,
        unitTestMode: Boolean,
    ): Boolean = synchronized(claimLock) {
        val settings = PluginSettings.getInstance().state
        val decided = shouldTip(
            alreadyShown = settings.firstCaptureSuccessTipShown,
            guideShownThisTime = guideShownThisTime,
            userArmed = userArmed,
            bufferCount = bufferCount,
            unitTestMode = unitTestMode,
        )
        if (decided) settings.firstCaptureSuccessTipShown = true
        decided
    }

    /**
     * 轻提示决策（纯函数，测试缝）：未展示过 + 本会话未手动开捕（老用户）+ 本次指路没弹
     * + 缓冲恰为 1 条（本条即首条）+ 非 headless。
     */
    internal fun shouldTip(
        alreadyShown: Boolean,
        guideShownThisTime: Boolean,
        userArmed: Boolean,
        bufferCount: Int,
        unitTestMode: Boolean,
    ): Boolean = !alreadyShown && !guideShownThisTime && !userArmed &&
        bufferCount == 1 && !unitTestMode

    /** 测试复位（L152：object 级静态缝成对复位；持久化字段由用例自行设置）。 */
    internal fun resetForTest() {
        onDecideForTest = null
    }
}
