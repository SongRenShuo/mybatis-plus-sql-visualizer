package cn.song.mybatisplus.visualizer.execute

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.Logger
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JComponent
import javax.swing.JSplitPane
import javax.swing.Timer

/**
 * T-ResultAreaFlicker T2：结果区回收的**静默期去抖 + 单飞协调器**。
 *
 * 现象（用户 4.67s 录屏逐帧）：点「执行 SQL」后约 2.4s 内下半区整块消失↔出现 5 次以上，
 * 消失时长多数 ≈300ms——与旧节流常量 `RESULT_RECLAIM_MIN_INTERVAL_MS = 300L` 吻合。
 *
 * 根因链：DBN 在新建结果页签 / 会话初始化窗口内会**反复**把结果区组件 reparent 回
 * `ServiceViewComponentWrapper`；我方三条抢回路径（ContainerListener 回收守卫 300ms 节流 /
 * embedConsole 的 `ensureResultBottomMounted` 无节流 / `refreshResultsComponent` 600ms 拍 +
 * `contentAdded` 同步换入）各自立即抢回，于是形成「DBN 拿走 → 我方挂回 → DBN 再拿走」的拉锯。
 * 拉锯本身才是闪烁来源——单次抢回并不闪。
 *
 * 对策（与整控台 rehost 的 800ms 去抖同口径，见 `SqlPreviewPanel.REHOST_MIN_INTERVAL_MS`）：
 *  - **静默期**：[noteDetach] 只记时刻 + 调度**单发** Timer，窗口内的多次 detach 合并为一次回收
 *    （旧实现是「立即抢、抢不过就丢」，节流窗口内的移除直接 return 且无日志——与 rehost 曾经的
 *    「零日志黑洞」同型）；
 *  - **单飞**：[requestSwap] 同 key 的换入请求在途时合并，避免 `contentAdded` / 600ms 拍 / 回收
 *    守卫三路同时摘挂同一个组件；
 *  - **纯决策**：[decideReclaim] 不含任何 Swing 依赖，可单测（Noop / Wait(delayMs) / ReclaimNow）。
 *
 * 状态复位：共享控制台失效（`dropSharedConsole`）/ 面板释放（`releaseForPanel`）时调 [reset]。
 */
internal const val RESULT_RECLAIM_QUIET_MS = 800L

/** 回收次数上限（原 `RESULT_RECLAIM_MAX`；面板关闭后不再无限抢回，让 DBN 拿回控制台）。 */
internal const val RESULT_RECLAIM_MAX_ATTEMPTS = 60

/** T2 纯决策结果。 */
internal sealed interface ReclaimDecision {
    /** 已在位 / 达上限 —— 本次无需任何动作。 */
    object Noop : ReclaimDecision

    /** 静默窗口未到：只记时间，[delayMs] 后再判（窗口内的多次 detach 合并成这一次复查）。 */
    data class Wait(val delayMs: Long) : ReclaimDecision

    /** 距最近一次失联已过静默窗口 —— 可以回收。 */
    object ReclaimNow : ReclaimDecision
}

/**
 * T2 纯函数：此刻该不该回收结果区。
 *
 * @param nowMs          当前时刻（ms）
 * @param lastDetachAtMs 最近一次失联时刻（0 = 从未失联过，视为早已过窗）
 * @param quietMs        静默窗口（[RESULT_RECLAIM_QUIET_MS]）
 * @param mounted        结果组件当前是否已在底槽内（在位 → 恒 Noop，幂等）
 * @param attempts       已回收次数
 * @param maxAttempts    回收次数上限
 */
internal fun decideReclaim(
    nowMs: Long,
    lastDetachAtMs: Long,
    quietMs: Long,
    mounted: Boolean,
    attempts: Int,
    maxAttempts: Int,
): ReclaimDecision {
    if (mounted) return ReclaimDecision.Noop
    if (attempts >= maxAttempts) return ReclaimDecision.Noop
    val since = nowMs - lastDetachAtMs
    if (since >= quietMs) return ReclaimDecision.ReclaimNow
    return ReclaimDecision.Wait(quietMs - since)
}

/**
 * T2：回收/换入的单飞协调器（object 单例——同一时刻只有一个持久整控台）。
 *
 * 全部 Swing 操作在 EDT 上（Swing Timer 回调本就在 EDT，`requestSwap` 走 `invokeLater`）。
 */
internal object ResultReclaimCoordinator {

    /**
     * 静默窗口。生产恒为 [RESULT_RECLAIM_QUIET_MS]；测试可临时缩短以在用例内收敛
     * （[reset] 复位为默认值）。
     */
    internal var quietMs: Long = RESULT_RECLAIM_QUIET_MS

    // state[0] = 已回收次数，state[1] = 最近一次失联时刻（decideReclaim 的 lastDetachAtMs）。
    // 形态与 [DataSourceSelector.reclaimResultBottom] 的入参一致，直测路径共用同一份语义。
    private val state = LongArray(2)
    private var detachCount = 0
    private var timer: Timer? = null
    private var pendingSp: WeakReference<JSplitPane>? = null
    private var pendingCandidate: WeakReference<JComponent>? = null
    private var pendingMode: ConsoleEmbedMode? = null
    private var pendingForce = false
    private var pendingLog: Logger? = null
    private val pendingSwaps: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 已回收次数（观测/测试读数）。 */
    internal fun attemptsForTest(): Int = state[0].toInt()

    /** 已观察到的失联次数（观测/测试读数）。 */
    internal fun detachCountForTest(): Int = detachCount

    /**
     * T2：记一次「结果组件失联」（DBN reparent / 底槽被掏空 / embed 时发现不在位）。
     *
     * **不立即抢**——只刷新静默期起点并（重）排一次单发 Timer：窗口内再来 detach 时 Timer 被
     * 往后推，多次 detach 合并成窗口到期后的**一次**回收（旧实现在 300ms 内直接丢弃，
     * 既抢不回来也不留日志）。
     *
     * @param embedMode 面板侧的嵌入模式（EXECUTE/PREVIEW）；null = 回收时按结果区内容现判
     * @param force     true = 跳过 `isShowing`（面板正在嵌入/回收该控制台，控制台活着）
     * @param reason    失联原因（日志用：`componentRemoved` / `hostBottom-null` / `ensure-embed`）
     */
    internal fun noteDetach(
        sp: JSplitPane,
        candidate: JComponent,
        log: Logger,
        embedMode: ConsoleEmbedMode? = null,
        force: Boolean = false,
        reason: String = "componentRemoved",
        nowMs: Long = System.currentTimeMillis(),
    ) {
        state[1] = nowMs
        detachCount++
        pendingSp = WeakReference(sp)
        pendingCandidate = WeakReference(candidate)
        pendingMode = embedMode
        pendingForce = force
        pendingLog = log
        log.info(
            "[M36][ResultFlicker] detach reason=$reason at=$nowMs n=$detachCount " +
                "id=${System.identityHashCode(candidate)} quiet=${quietMs}ms",
        )
        schedule(quietMs)
    }

    /**
     * T2 单飞换入：同 [key] 的换入在途时合并（后来的请求只记日志，不重复排队）。
     *
     * `contentAdded` 回调（T4）、600ms 拍的 `refreshResultsComponent` 换入都走这里——两路在
     * DBN 建结果页签的同一拍里都会触发，旧实现各自同步 `swapResultIntoPersistentConsole`
     * （在 DBN 的 `ContentManagerListener` 事件内重入摘/挂组件）。
     */
    internal fun requestSwap(key: String, log: Logger, action: () -> Unit) {
        if (!pendingSwaps.add(key)) {
            log.info("[M36][ResultFlicker] swap-merge key=$key (single flight, request dropped)")
            return
        }
        // write-safe: UI-only（纯 Swing/只读，无文档写）
        ApplicationManager.getApplication().invokeLater({
            pendingSwaps.remove(key)
            runCatching { action() }.onFailure { e ->
                log.warn(
                    "[M36][ResultFlicker] swap FAILED key=$key: ${e.javaClass.simpleName}: ${e.message}",
                    e,
                )
            }
        }, ModalityState.any())
    }

    /** 复位协调器状态（共享控制台失效 / 面板释放）。 */
    internal fun reset() {
        runCatching { timer?.stop() }
        timer = null
        pendingSp = null
        pendingCandidate = null
        pendingMode = null
        pendingForce = false
        pendingLog = null
        state[0] = 0
        state[1] = 0
        detachCount = 0
        pendingSwaps.clear()
        quietMs = RESULT_RECLAIM_QUIET_MS
    }

    /** 调度单发 Timer；已有在跑的 Timer 时把它往后推（静默期去抖）。 */
    private fun schedule(delayMs: Long) {
        val delay = delayMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val existing = timer
        if (existing != null && existing.isRunning) {
            existing.initialDelay = delay
            existing.restart()
            return
        }
        timer = Timer(delay) { fire() }.apply {
            isRepeats = false
            start()
        }
    }

    /** 静默窗口到期：按 [decideReclaim] 决策（Noop / 再等 / 回收 + 复位分隔）。 */
    private fun fire() {
        val sp = pendingSp?.get()
        val candidate = pendingCandidate?.get()
        val log = pendingLog
        if (sp == null || candidate == null || log == null) {
            // 组件已回收（面板关闭 / GC）——无事可做，静默复位待执行状态（不动累计计数）
            pendingSp = null
            pendingCandidate = null
            return
        }
        val now = System.currentTimeMillis()
        val mounted = resultMountedIn(sp, candidate)
        when (val decision = decideReclaim(
            nowMs = now,
            lastDetachAtMs = state[1],
            quietMs = quietMs,
            mounted = mounted,
            attempts = state[0].toInt(),
            maxAttempts = RESULT_RECLAIM_MAX_ATTEMPTS,
        )) {
            ReclaimDecision.Noop -> log.info(
                "[M36][ResultFlicker] reclaim noop (mounted=$mounted n=${state[0]} detaches=$detachCount)",
            )
            is ReclaimDecision.Wait -> {
                // 静默期内又失联过：窗口重新计时（旧实现此处直接丢弃且零日志）
                log.info(
                    "[M36][ResultFlicker] quiet-wait delay=${decision.delayMs}ms detaches=$detachCount",
                )
                schedule(decision.delayMs)
            }
            ReclaimDecision.ReclaimNow -> {
                val ok = DataSourceSelector.reclaimResultBottom(sp, candidate, state, log, pendingForce)
                if (!ok) return
                // T3：重挂后统一复位分隔——不再依赖 componentResized 首触或 embedConsole 的
                // invokeLater 补拍（重挂后先呈 0 高折叠态 = 第二重闪烁来源）。
                val mode = pendingMode ?: currentEmbedModeForRestore()
                DataSourceSelector.restoreResultDivider(sp, mode, log)
            }
        }
    }
}
