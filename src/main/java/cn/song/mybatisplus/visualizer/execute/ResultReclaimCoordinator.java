// T-SyncK2JMaster183 自 execute/ResultReclaimCoordinator.kt 移植
package cn.song.mybatisplus.visualizer.execute;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JSplitPane;
import javax.swing.Timer;
import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * T-ResultAreaFlicker T2：结果区回收的<b>静默期去抖 + 单飞协调器</b>。
 *
 * <p>现象（用户 4.67s 录屏逐帧）：点「执行 SQL」后约 2.4s 内下半区整块消失↔出现 5 次以上，
 * 消失时长多数 ≈300ms——与旧节流常量 {@code RESULT_RECLAIM_MIN_INTERVAL_MS = 300L} 吻合。</p>
 *
 * <p>根因链：DBN 在新建结果页签 / 会话初始化窗口内会<b>反复</b>把结果区组件 reparent 回
 * {@code ServiceViewComponentWrapper}；我方三条抢回路径（ContainerListener 回收守卫 300ms 节流 /
 * embedConsole 的 {@code ensureResultBottomMounted} 无节流 / {@code refreshResultsComponent} 600ms 拍 +
 * {@code contentAdded} 同步换入）各自立即抢回，于是形成「DBN 拿走 → 我方挂回 → DBN 再拿走」的拉锯。
 * 拉锯本身才是闪烁来源——单次抢回并不闪。</p>
 *
 * <p>对策（与整控台 rehost 的 800ms 去抖同口径，见 {@code SqlPreviewPanel.REHOST_MIN_INTERVAL_MS}）：</p>
 * <ul>
 *   <li><b>静默期</b>：{@link #noteDetach} 只记时刻 + 调度<b>单发</b> Timer，窗口内的多次 detach 合并为一次回收
 *       （旧实现是「立即抢、抢不过就丢」，节流窗口内的移除直接 return 且无日志——与 rehost 曾经的
 *       「零日志黑洞」同型）；</li>
 *   <li><b>单飞</b>：{@link #requestSwap} 同 key 的换入请求在途时合并，避免 {@code contentAdded} / 600ms 拍 /
 *       回收守卫三路同时摘挂同一个组件；</li>
 *   <li><b>纯决策</b>：{@link #decideReclaim} 不含任何 Swing 依赖，可单测（Noop / Wait(delayMs) / ReclaimNow）。</li>
 * </ul>
 *
 * <p>状态复位：共享控制台失效（{@code dropSharedConsole}）/ 面板释放（{@code releaseForPanel}）时调 {@link #reset}。</p>
 *
 * <p>Kotlin 侧为 {@code internal object} + 文件级顶层声明（常量 / sealed 决策 / 纯函数）；
 * Java 侧统一并入本宿主类（全 static，调用形态与 Kotlin 的 {@code ResultReclaimCoordinator.reset()} 逐字一致）。</p>
 */
public final class ResultReclaimCoordinator {

    private ResultReclaimCoordinator() {
    }

    /** 静默窗口（ms）——Kotlin 顶层 {@code RESULT_RECLAIM_QUIET_MS}。 */
    public static final long RESULT_RECLAIM_QUIET_MS = 800L;

    /** 回收次数上限（原 {@code RESULT_RECLAIM_MAX}；面板关闭后不再无限抢回，让 DBN 拿回控制台）。 */
    public static final int RESULT_RECLAIM_MAX_ATTEMPTS = 60;

    /** T2 纯决策结果（Kotlin {@code internal sealed interface ReclaimDecision}）。 */
    public sealed interface ReclaimDecision
            permits ReclaimDecision.Noop, ReclaimDecision.Wait, ReclaimDecision.ReclaimNow {

        /** 已在位 / 达上限 —— 本次无需任何动作。 */
        final class Noop implements ReclaimDecision {
            /** Kotlin {@code object Noop} 单例。 */
            public static final Noop INSTANCE = new Noop();

            private Noop() {
            }
        }

        /**
         * 静默窗口未到：只记时间，{@code delayMs} 后再判（窗口内的多次 detach 合并成这一次复查）。
         *
         * @param delayMs 还需等待的毫秒数
         */
        record Wait(long delayMs) implements ReclaimDecision {
        }

        /** 距最近一次失联已过静默窗口 —— 可以回收。 */
        final class ReclaimNow implements ReclaimDecision {
            /** Kotlin {@code object ReclaimNow} 单例。 */
            public static final ReclaimNow INSTANCE = new ReclaimNow();

            private ReclaimNow() {
            }
        }
    }

    /**
     * T2 纯函数：此刻该不该回收结果区。
     *
     * @param nowMs          当前时刻（ms）
     * @param lastDetachAtMs 最近一次失联时刻（0 = 从未失联过，视为早已过窗）
     * @param quietMs        静默窗口（{@link #RESULT_RECLAIM_QUIET_MS}）
     * @param mounted        结果组件当前是否已在底槽内（在位 → 恒 Noop，幂等）
     * @param attempts       已回收次数
     * @param maxAttempts    回收次数上限
     * @return 决策结果
     */
    public static @NotNull ReclaimDecision decideReclaim(
            long nowMs,
            long lastDetachAtMs,
            long quietMs,
            boolean mounted,
            int attempts,
            int maxAttempts) {
        if (mounted) return ReclaimDecision.Noop.INSTANCE;
        if (attempts >= maxAttempts) return ReclaimDecision.Noop.INSTANCE;
        long since = nowMs - lastDetachAtMs;
        if (since >= quietMs) return ReclaimDecision.ReclaimNow.INSTANCE;
        return new ReclaimDecision.Wait(quietMs - since);
    }

    // ------------------------------------------------------------------
    // 单飞协调器状态（同一时刻只有一个持久整控台）
    // ------------------------------------------------------------------

    /**
     * 静默窗口。生产恒为 {@link #RESULT_RECLAIM_QUIET_MS}；测试可临时缩短以在用例内收敛
     * （{@link #reset} 复位为默认值）。
     */
    public static volatile long quietMs = RESULT_RECLAIM_QUIET_MS;

    // state[0] = 已回收次数，state[1] = 最近一次失联时刻（decideReclaim 的 lastDetachAtMs）。
    // 形态与 DataSourceSelectorResultsKt.reclaimResultBottom 的入参一致，直测路径共用同一份语义。
    private static final long[] state = new long[2];
    private static volatile int detachCount = 0;
    private static volatile Timer timer = null;
    private static volatile WeakReference<JSplitPane> pendingSp = null;
    private static volatile WeakReference<JComponent> pendingCandidate = null;
    private static volatile ConsoleEmbedMode pendingMode = null;
    private static volatile boolean pendingForce = false;
    private static volatile Logger pendingLog = null;
    private static final Set<String> pendingSwaps = ConcurrentHashMap.newKeySet();

    /** 已回收次数（观测/测试读数）。 */
    public static int attemptsForTest() {
        return (int) state[0];
    }

    /** 已观察到的失联次数（观测/测试读数）。 */
    public static int detachCountForTest() {
        return detachCount;
    }

    /**
     * T2：记一次「结果组件失联」（DBN reparent / 底槽被掏空 / embed 时发现不在位）。
     *
     * <p><b>不立即抢</b>——只刷新静默期起点并（重）排一次单发 Timer：窗口内再来 detach 时 Timer 被
     * 往后推，多次 detach 合并成窗口到期后的<b>一次</b>回收（旧实现在 300ms 内直接丢弃，
     * 既抢不回来也不留日志）。</p>
     *
     * @param embedMode 面板侧的嵌入模式（EXECUTE/PREVIEW）；null = 回收时按结果区内容现判
     * @param force     true = 跳过 {@code isShowing}（面板正在嵌入/回收该控制台，控制台活着）
     * @param reason    失联原因（日志用：{@code componentRemoved} / {@code hostBottom-null} / {@code ensure-embed}）
     */
    public static void noteDetach(
            @NotNull JSplitPane sp,
            @NotNull JComponent candidate,
            @NotNull Logger log,
            @Nullable ConsoleEmbedMode embedMode,
            boolean force,
            @NotNull String reason,
            long nowMs) {
        state[1] = nowMs;
        detachCount++;
        pendingSp = new WeakReference<>(sp);
        pendingCandidate = new WeakReference<>(candidate);
        pendingMode = embedMode;
        pendingForce = force;
        pendingLog = log;
        log.info("[M36][ResultFlicker] detach reason=" + reason + " at=" + nowMs + " n=" + detachCount
                + " id=" + System.identityHashCode(candidate) + " quiet=" + quietMs + "ms");
        schedule(quietMs);
    }

    /** {@link #noteDetach} 的默认参重载（{@code embedMode = null} / {@code force = false} / 原因 = componentRemoved）。 */
    public static void noteDetach(@NotNull JSplitPane sp, @NotNull JComponent candidate, @NotNull Logger log) {
        noteDetach(sp, candidate, log, null, false, "componentRemoved", System.currentTimeMillis());
    }

    /** {@link #noteDetach} 的默认参重载（{@code force = false} / 原因 = componentRemoved）。 */
    public static void noteDetach(
            @NotNull JSplitPane sp,
            @NotNull JComponent candidate,
            @NotNull Logger log,
            @Nullable ConsoleEmbedMode embedMode) {
        noteDetach(sp, candidate, log, embedMode, false, "componentRemoved", System.currentTimeMillis());
    }

    /** {@link #noteDetach} 的默认参重载（原因 = componentRemoved）。 */
    public static void noteDetach(
            @NotNull JSplitPane sp,
            @NotNull JComponent candidate,
            @NotNull Logger log,
            @Nullable ConsoleEmbedMode embedMode,
            boolean force) {
        noteDetach(sp, candidate, log, embedMode, force, "componentRemoved", System.currentTimeMillis());
    }

    /**
     * T2 单飞换入：同 {@code key} 的换入在途时合并（后来的请求只记日志，不重复排队）。
     *
     * <p>{@code contentAdded} 回调（T4）、600ms 拍的 {@code refreshResultsComponent} 换入都走这里——
     * 两路在 DBN 建结果页签的同一拍里都会触发，旧实现各自同步 {@code swapResultIntoPersistentConsole}
     * （在 DBN 的 {@code ContentManagerListener} 事件内重入摘/挂组件）。</p>
     */
    public static void requestSwap(@NotNull String key, @NotNull Logger log, @NotNull Runnable action) {
        if (!pendingSwaps.add(key)) {
            log.info("[M36][ResultFlicker] swap-merge key=" + key + " (single flight, request dropped)");
            return;
        }
        // write-safe: UI-only（纯 Swing/只读，无文档写）
        ApplicationManager.getApplication().invokeLater(() -> {
            pendingSwaps.remove(key);
            try {
                action.run();
            } catch (Throwable e) {
                log.warn("[M36][ResultFlicker] swap FAILED key=" + key + ": "
                        + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
            }
        }, ModalityState.any());
    }

    /** 复位协调器状态（共享控制台失效 / 面板释放）。 */
    public static void reset() {
        try {
            Timer existing = timer;
            if (existing != null) existing.stop();
        } catch (Throwable ignored) {
            // runCatching 等价：Timer 停止失败不影响复位主链
        }
        timer = null;
        pendingSp = null;
        pendingCandidate = null;
        pendingMode = null;
        pendingForce = false;
        pendingLog = null;
        state[0] = 0;
        state[1] = 0;
        detachCount = 0;
        pendingSwaps.clear();
        quietMs = RESULT_RECLAIM_QUIET_MS;
    }

    /** 调度单发 Timer；已有在跑的 Timer 时把它往后推（静默期去抖）。 */
    private static void schedule(long delayMs) {
        int delay = (int) Math.max(0L, Math.min(delayMs, (long) Integer.MAX_VALUE));
        Timer existing = timer;
        if (existing != null && existing.isRunning()) {
            existing.setInitialDelay(delay);
            existing.restart();
            return;
        }
        Timer created = new Timer(delay, e -> fire());
        created.setRepeats(false);
        created.start();
        timer = created;
    }

    /** 静默窗口到期：按 {@link #decideReclaim} 决策（Noop / 再等 / 回收 + 复位分隔）。 */
    private static void fire() {
        WeakReference<JSplitPane> spRef = pendingSp;
        WeakReference<JComponent> candidateRef = pendingCandidate;
        Logger log = pendingLog;
        JSplitPane sp = spRef != null ? spRef.get() : null;
        JComponent candidate = candidateRef != null ? candidateRef.get() : null;
        if (sp == null || candidate == null || log == null) {
            // 组件已回收（面板关闭 / GC）——无事可做，静默复位待执行状态（不动累计计数）
            pendingSp = null;
            pendingCandidate = null;
            return;
        }
        long now = System.currentTimeMillis();
        boolean mounted = DataSourceSelectorResultsKt.resultMountedIn(sp, candidate);
        ReclaimDecision decision = decideReclaim(
                now, state[1], quietMs, mounted, (int) state[0], RESULT_RECLAIM_MAX_ATTEMPTS);
        if (decision instanceof ReclaimDecision.Wait wait) {
            // 静默期内又失联过：窗口重新计时（旧实现此处直接丢弃且零日志）
            log.info("[M36][ResultFlicker] quiet-wait delay=" + wait.delayMs() + "ms detaches=" + detachCount);
            schedule(wait.delayMs());
            return;
        }
        if (decision instanceof ReclaimDecision.ReclaimNow) {
            boolean ok = DataSourceSelectorResultsKt.reclaimResultBottom(sp, candidate, state, log, pendingForce);
            if (!ok) return;
            // T3：重挂后统一复位分隔——不再依赖 componentResized 首触或 embedConsole 的
            // invokeLater 补拍（重挂后先呈 0 高折叠态 = 第二重闪烁来源）。
            ConsoleEmbedMode mode = pendingMode != null ? pendingMode : currentEmbedModeForRestore();
            DataSourceSelectorResultsKt.restoreResultDivider(sp, mode, log);
            return;
        }
        // ReclaimDecision.Noop
        log.info("[M36][ResultFlicker] reclaim noop (mounted=" + mounted + " n=" + state[0]
                + " detaches=" + detachCount + ")");
    }

    /**
     * 结果区当前嵌入模式（回收后复位分隔用）。
     *
     * <p>master 侧为 {@code DataSourceSelector.currentEmbedModeForRestore()}（private）——
     * k2j 的承载在 {@code DataSourceSelectorResultsKt}（与 {@code restoreResultDivider} 同源），
     * 由该件的翻译一并落地。</p>
     */
    private static @Nullable ConsoleEmbedMode currentEmbedModeForRestore() {
        return DataSourceSelectorResultsKt.currentEmbedModeForRestore();
    }
}
