// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/log/FirstCaptureSuccessTip.kt 整文件移植
package cn.song.mybatisplus.visualizer.log;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.feedback.FeedbackReporting;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;

import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 首次捕获成功的一次性轻提示（D317，r48 落地册 §二；r47 D275 的「首次成功反馈」半项）。
 *
 * <p>动机——「第一公里」缺口：{@code logAutoCaptureOnStart} 默认关（本项<b>不改</b>该默认值，
 * {@code userArmed} 兜底机制维持），新装用户第一次抓到 SQL 时窗口自动展开了，但没有任何一句话告诉他
 * 「捕获已经生效、这里能看能预览」。本提示只补这一句话：INFO 级气球 + 一个「遇到问题？」
 * 动作，动作复用既有反馈入口（{@link FeedbackReporting#openManualDialog(java.awt.Component)}，D236 断点 C
 * 顺带露出，不新增入口结构）。</p>
 *
 * <p>防打扰约束：</p>
 * <ul>
 * <li><b>只出现一次</b>——{@code PluginSettings.State.firstCaptureSuccessTipShown} 每安装一次性，跨会话/跨项目；
 *     展示权领取与置位在同一临界区（{@link #claimAndMark}），并发首捕只弹一条；</li>
 * <li><b>老用户不弹</b>——本会话里用户已手动点过「捕捉」（{@code userArmed=true}，说明他自己已经找到并用上了
 *     面板）不弹（r48 §二红线：只服务新装第一公里）；</li>
 * <li><b>本次指路已弹则不叠</b>——{@link FirstCaptureGuide} 这一条回调里发了气球就让位，不在同一时刻叠两条
 *     「看这里」；</li>
 * <li>headless（isUnitTestMode）静默（平台通知 API 测试进程降级路径，不入）。</li>
 * </ul>
 *
 * <p>挂载点：{@link SqlLogManager} 的缓冲 onEntryAccepted 出口，紧随 {@link FirstCaptureGuide}（零新增监听链）；
 * 展示决策抽 {@link #shouldTip} 纯函数供裸 JUnit 覆盖，领取路径见 {@link #claimAndMark}。</p>
 */
public final class FirstCaptureSuccessTip {

    private static final String NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.preview";

    /** 一次性展示权领取锁：判定与置位在同一临界区，并发首捕只有一方领取成功。 */
    private static final Object CLAIM_LOCK = new Object();

    /**
     * 测试缝（object 级静态；按 LESSONS L152 用例须在 tearDown 置 null）：被调到时回传决策入参。
     * headless 下通知路径静默，接线是否成立只能靠它观测（{@code SqlLogManager} 的 onEntryAccepted 出口
     * 摘掉本入口 → 接线用例即红）。生产路径恒 null。
     */
    public static volatile @Nullable DecideListener onDecideForTest;

    /** 测试缝回调签名（Kotlin {@code (Boolean, Boolean, Boolean) -> Unit} 的 Java 形态）。 */
    @FunctionalInterface
    public interface DecideListener {
        void onDecide(boolean alreadyShown, boolean userArmed, boolean decided);
    }

    private FirstCaptureSuccessTip() {
    }

    /**
     * 每次成功入队回调（{@link SqlLogManager} 挂载；headless 下恒静默）。
     *
     * @param guideShown 本次回调里 {@link FirstCaptureGuide} 是否已发指路气球——是则让位（不叠两条信号）
     * @param userArmed  本会话里用户是否已手动点过「捕捉」（{@code SqlLogManager.userArmed}）
     */
    public static void onEntryAccepted(@NotNull Project project, @NotNull SqlLogEntryBuffer buffer,
                                       boolean guideShown, boolean userArmed) {
        boolean alreadyShown = PluginSettings.getInstance().getState().getFirstCaptureSuccessTipShown();
        boolean decided = claimAndMark(
                guideShown,
                userArmed,
                buffer.size(),
                ApplicationManager.getApplication() != null
                        && ApplicationManager.getApplication().isUnitTestMode());
        DecideListener listener = onDecideForTest;
        if (listener != null) listener.onDecide(alreadyShown, userArmed, decided);
        if (!decided) return;
        if (project.isDisposed()) return;
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) return;
            try {
                com.intellij.notification.Notification notification = NotificationGroupManager.getInstance()
                        .getNotificationGroup(NOTIFICATION_GROUP_ID)
                        .createNotification(
                                MpSqlVisualizerBundle.message("onboarding.captureSuccess.title"),
                                MpSqlVisualizerBundle.message("onboarding.captureSuccess.content"),
                                NotificationType.INFORMATION);
                notification.addAction(NotificationAction.createSimpleExpiring(
                        MpSqlVisualizerBundle.message("onboarding.captureSuccess.feedback"),
                        () -> FeedbackReporting.openManualDialog(project)));
                notification.notify(project);
            } catch (Throwable ignored) {
                // runCatching 等价：通知链路任何失败静默
            }
        });
    }

    /**
     * 领取一次性展示权：判定与置位在同一临界区（{@link #CLAIM_LOCK}）——并发首捕只有首个进入者看到
     * 「未展示」并置位，后到者在同一把锁上读到已置位即返回 false；只有领取者投递通知。
     * headless 下不置位（通知路径静默，不消耗一次性名额）。
     */
    static boolean claimAndMark(boolean guideShownThisTime, boolean userArmed,
                                int bufferCount, boolean unitTestMode) {
        synchronized (CLAIM_LOCK) {
            PluginSettings.State settings = PluginSettings.getInstance().getState();
            boolean decided = shouldTip(
                    settings.getFirstCaptureSuccessTipShown(),
                    guideShownThisTime,
                    userArmed,
                    bufferCount,
                    unitTestMode);
            if (decided) settings.setFirstCaptureSuccessTipShown(true);
            return decided;
        }
    }

    /**
     * 轻提示决策（纯函数，测试缝）：未展示过 + 本会话未手动开捕（老用户）+ 本次指路没弹
     * + 缓冲恰为 1 条（本条即首条）+ 非 headless。
     */
    static boolean shouldTip(boolean alreadyShown, boolean guideShownThisTime, boolean userArmed,
                             int bufferCount, boolean unitTestMode) {
        return !alreadyShown && !guideShownThisTime && !userArmed
                && bufferCount == 1 && !unitTestMode;
    }

    /** 测试复位（L152：object 级静态缝成对复位；持久化字段由用例自行设置）。 */
    static void resetForTest() {
        onDecideForTest = null;
    }
}
