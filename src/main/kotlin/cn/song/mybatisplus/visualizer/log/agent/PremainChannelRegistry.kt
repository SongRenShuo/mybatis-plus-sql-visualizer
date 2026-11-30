package cn.song.mybatisplus.visualizer.log.agent

import cn.song.mybatisplus.visualizer.util.FatalErrors
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Disposer
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

// 同包类看不到对方 companion 成员，显式 import 引入（同 SqlLogPanelTypeFilter.kt 惯例）；
// 这样搬来的方法体可以**逐字符不变**——constant 名在正文里一个字都不用改。
import cn.song.mybatisplus.visualizer.log.agent.AgentManager.Companion.MAX_PREMAIN_CHANNELS
import cn.song.mybatisplus.visualizer.log.agent.AgentManager.Companion.MAX_PREMAIN_RECONNECTS
import cn.song.mybatisplus.visualizer.log.agent.AgentManager.Companion.PREMAIN_ACCEPT_TIMEOUT_MS
import cn.song.mybatisplus.visualizer.log.agent.AgentManager.Companion.PREMAIN_CHANNEL_TTL_MS
import cn.song.mybatisplus.visualizer.log.agent.AgentManager.Companion.PREMAIN_IDLE_TICK_MS
import cn.song.mybatisplus.visualizer.log.agent.AgentManager.Companion.PREMAIN_RESUME_JOIN_BUDGET_MS
import cn.song.mybatisplus.visualizer.log.agent.AgentManager.Companion.PREMAIN_SKIP_ATTACH_WINDOW_MS

/**
 * premain 回连通道族（D262，2026-11-27）：由 `AgentManager.kt` 同包整体搬出，**方法体逐字符搬运、
 * 零行为改动**——拆分的唯一目的是让 `AgentManager.kt` 回到 `GiantFileBudgetTest` 的 1790 行红线内
 * （形态照 D202 拆 `SqlLogPanelRefresh/Actions/TypeFilter/Diagnostics`、T-M53-II 拆
 * `AgentSessionSupport.kt`）。事实来源是拆分前的 `AgentManager.kt:943-1641` 各段。
 *
 * ## 线程契约（搬出前后逐条一致，勿改）
 *
 * - **通道表 [AgentManager.premainChannels] 仍由 [AgentManager] 持有**（`CopyOnWriteArrayList`：写侧
 *   CoW、读侧无锁遍历）。本类经 [owner] 读写**同一实例**——没有新增锁、没有改变访问线程：
 *   accept 守护线程（`mps-agent-premain-*`）写、monitor 5s 巡检写、EDT/设置线程读，与搬出前逐点相同。
 * - **[PremainChannel] 的 `@Volatile` 字段协议原样保留**：`paused` / `acceptGeneration` / `closed` /
 *   `soTimeout` 的代际让位（T-ReleasePerf8 S5 挂死修复）与有界 join 逐字符未动。
 * - **`sessionCommitLock` 的归属未动**：[AgentManager.onPremainConnected] 的提交段与该锁都留在主类，
 *   本类方法都是从那些调用点的**原线程同步调用**（[pauseOrClosePremainChannels] 就落在 `shutdownAll` 的
 *   `synchronized(sessionCommitLock)` 块内，搬出后依然如此）。
 * - **`Disposer.register(project, channel)` 的注册面未动**：仍在项目 disposable 树上
 *   （[AgentManager.registerChannelDisposable]），收口路径（运行结束 / 关开关 / dispose）不变。
 *
 * ## 与主类之间的五个转发缝（族内反向依赖，全部为直通，不引入状态与锁）
 *
 * 族内要读主类的通道表 / 时间源 / 进程存活判定 / disposable 注册 / 建会话链，五点各留一行转发，
 * 使搬来的方法体**逐字符不变**——不是为了省事，是让「搬动即改动」这条风险面在 diff 上肉眼可查。
 */
internal class PremainChannelRegistry(private val owner: AgentManager) {

    /**
     * 日志类别**仍为 `AgentManager`**（`Logger.getInstance(AgentManager::class.java)`，与搬出前同一
     * category）——族内日志落点不变，排查锚点与既有文档/现场记录对得上。
     */
    private val LOG = Logger.getInstance(AgentManager::class.java)

    // ---------- 反向依赖转发缝（全部直通；见类注释末节） ----------

    /** 通道表本体仍由 [AgentManager] 持有（并发语义见类注释「线程契约」）。 */
    private val premainChannels get() = owner.premainChannels

    /** 时间源与主类同源（测试注入假时钟时 premain 的过期/跳过窗判定必须同步看到）。 */
    private fun clockMs(): Long = owner.clockMs()

    /** 进程存活判定与 [AgentManager.sweepOffline] 的 attach 端口登记表清理共用一份实现。 */
    private fun isProcessAlive(pid: Long): Boolean = owner.isProcessAlive(pid)

    /** 通道 disposable 注册仍在主类（`resumeAttachPortIfHit` 与 `openPremainChannel` 两条路共用）。 */
    private fun registerChannelDisposable(channel: PremainChannel) = owner.registerChannelDisposable(channel)

    /** 回连建会话链仍在主类（提交段与 `sessionCommitLock` 属主类，见类注释「线程契约」）。 */
    private fun onPremainConnected(channel: PremainChannel, socket: Socket): Long =
        owner.onPremainConnected(channel, socket)

    /**
     * 端口前置协商（T-M56P2-01）：开 loopback 端口 + 起守护 accept 线程，立即返回端口。
     * 与 attach 链的 [attachAndOffer] 同一套「`ServerSocket(0, 1, loopback)` 取端口」思路，
     * 差别只在**端口生命周期前移到进程启动之前**——agent 侧 `EventBus.start(port)` 起
     * `SenderLoop` 后按 1s→5s 退避无限重连，端口先开不丢连接。
     *
     * T-AgentReconnect T-03：端口生命周期进一步延长为**绑定到本次运行**——accept 线程循环接受
     * 回连（会话被摘除后 agent 可重连同一端口），运行结束由 [onRunEnded] 关闭。
     *
     * 返回 null 的两条路径（绑定失败 / 挂起通道超上限）都只记日志：调用方回落 attach/桥。
     */
    internal fun openPremainChannel(): Int? {
        prunePremainChannels()
        if (premainChannels.size >= MAX_PREMAIN_CHANNELS) {
            LOG.warn("openPremainChannel: 挂起通道已达上限 $MAX_PREMAIN_CHANNELS——本次不注入（回落 attach/桥）")
            return null
        }
        val server = try {
            // backlog 4：暂停期 backlog 需容纳 agent 停泊重连（drainPremainBacklog 保证暂停交接时
            // 已清空，此处为长暂停期「停泊连接死亡+重拨」等罕见多连接形态留余量；Windows 下为 hint）
            ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        } catch (t: Throwable) {
            if (FatalErrors.isFatal(t)) throw t // T-FP-02：fatal 透传
            LOG.warn("openPremainChannel: 端口前置协商失败——本次不注入（回落 attach/桥）", t)
            return null
        }
        val channel = PremainChannel(server.localPort, server, clockMs())
        premainChannels.add(channel)
        registerChannelDisposable(channel)
        // T-ReleasePerf8（S5 挂死修复）：启动即取新代（0→1），后续 resume 递增取代
        val generation = ++channel.acceptGeneration
        val acceptThread = Thread({ acceptPremain(channel, generation) }, "mps-agent-premain-${channel.port}")
            .apply { isDaemon = true }
        channel.acceptThread = acceptThread
        acceptThread.start()
        LOG.info("openPremainChannel: 端口 ${channel.port} 已前置协商（挂起 ${premainChannels.size} 个）")
        return channel.port
    }

    /** premain 通道是否在场（[doAttachAsync] 跳过判据）：未认领且准备时刻在跳过窗内。 */
    internal fun hasPendingPremainChannel(): Boolean {
        val now = clockMs()
        return premainChannels.any { !it.claimed && now - it.preparedAtMs <= PREMAIN_SKIP_ATTACH_WINDOW_MS }
    }

    /**
     * 清理已失效通道（T-AgentReconnect T-03 判据更新）：此前「已认领」也算 stale（旧语义 =
     * accept 一次即摘除），现在认领只代表**开始服役**（等重连），不得 prune。现行判据三条：
     * 已关闭 / [isChannelExpired]（pid 消亡或超兜底 TTL）/ 首次回连未到且已过 [PREMAIN_ACCEPT_TIMEOUT_MS]。
     */
    private fun prunePremainChannels() {
        val stale = premainChannels.filter { isStaleChannel(it) }
        stale.forEach { closePremainChannel(it) }
    }

    private fun isStaleChannel(channel: PremainChannel): Boolean =
        channel.closed ||
            isChannelExpired(channel) ||
            (!channel.claimed && clockMs() - channel.preparedAtMs > PREMAIN_ACCEPT_TIMEOUT_MS)

    /**
     * 通道是否该回收（T-AgentReconnect T-03）：目标进程已消亡（运行结束的旁证，pid 取自 agent 自报
     * HELLO，即目标 JVM 自身 pid）或已超兜底 TTL。两条都是**不依赖运行结束钩子**的兜底——
     * 钩子漏掉时通道规模也不会随运行次数增长（[MAX_PREMAIN_CHANNELS] 不被撞到）。
     */
    private fun isChannelExpired(channel: PremainChannel): Boolean {
        val pid = channel.pid
        if (pid > 0L && !isProcessAlive(pid)) {
            LOG.info("premain 通道 ${channel.port}：目标进程 pid=$pid 已消亡——回收通道（本次运行已结束）")
            return true
        }
        val since = if (channel.claimedAtMs > 0L) channel.claimedAtMs else channel.preparedAtMs
        if (clockMs() - since > PREMAIN_CHANNEL_TTL_MS) {
            LOG.warn("premain 通道 ${channel.port} 已达兜底 TTL ${PREMAIN_CHANNEL_TTL_MS}ms（运行结束信号未到）——回收通道")
            return true
        }
        return false
    }

    /**
     * premain accept 线程体（T-AgentReconnect T-03：由「accept 一次即关通道」改为**循环 accept**）。
     *
     * 会话被摘除（心跳窗口过期/连接断开）不再等于本次运行的终局——agent 侧 `SenderLoop` 无限重连
     * 同一端口（SenderLoop.java:29-91），只要监听 socket 还在，下一次回连就能重新建会话。
     * 循环退出路径：首次回连迟迟不到（[PREMAIN_ACCEPT_TIMEOUT_MS]，该进程回落 attach/桥）、
     * 运行结束（[onRunEnded] / pid 消亡 / 兜底 TTL）、回连次数达 [MAX_PREMAIN_RECONNECTS]（防热循环）、
     * **代际失主让位**（T-ReleasePerf8 S5 挂死修复：[resumePremainChannel] 递增 [PremainChannel.acceptGeneration]
     * 后旧循环即失主——pause→resume 竞态下 `paused` 先被翻回 false，旧循环若只依赖 paused 会失去
     * 全部退出条件而无限 tick，S5 发行门禁轮实测挂 75min）。
     *
     * 退出时按代际分流收口：失主让位既不关通道也不清 backlog（监听与通道都归新代所有）；
     * 其余路径照旧走 [closePremainChannel]（关 socket + 从通道表摘除 + 释放 disposable 条目）
     * 或暂停交接（[drainPremainBacklog]）。
     */
    internal fun acceptPremain(channel: PremainChannel, generation: Int) {
        try {
            // resume 重建的循环（已 claimed）走短超时周期拍（复核过期信号），与首次等待的 120s 长超时区分
            channel.server.soTimeout =
                (if (channel.claimed) PREMAIN_IDLE_TICK_MS else PREMAIN_ACCEPT_TIMEOUT_MS).toInt()
            while (!channel.closed && !channel.paused) {
                if (channel.acceptGeneration != generation) return
                val socket = try {
                    channel.server.accept()
                } catch (e: SocketTimeoutException) {
                    if (!channel.claimed) {
                        LOG.info(
                            "premain 通道 ${channel.port} 未在 ${PREMAIN_ACCEPT_TIMEOUT_MS}ms 内收到首次回连" +
                                "——该进程回落 attach/桥（零劣化）",
                        )
                        return
                    }
                    // 已认领：本拍无重连到达，复核运行结束信号后继续等（不再无限阻塞在 accept 上）
                    if (channel.acceptGeneration != generation) return
                    if (isChannelExpired(channel)) return
                    continue
                }
                if (channel.acceptGeneration != generation) {
                    // 代际失主：本连接归新循环，弃连让位（不让位会把停泊/哑元连接误当真回连，
                    // 且旧循环失去退出条件——S5 挂死形态的另一半）
                    runCatching { socket.close() }
                    return
                }
                if (channel.paused || channel.closed) {
                    // T-PremainReattach S3：暂停唤醒哑元连接 / 暂停竞态期到达的连接——丢弃后退出循环，
                    // **监听 socket 保留**：agent 的重连此后在内核 backlog 停泊（不被 accept 即不计入
                    // agent 侧「连上即被关」计数，PORT_ABANDONED 阈值不可能被暂停期累计到），
                    // resume 后第一个 accept 即取回停泊连接。
                    runCatching { socket.close() }
                    return
                }
                val firstConnect = !channel.claimed
                channel.claimed = true
                if (firstConnect) {
                    channel.claimedAtMs = clockMs()
                    // 首次回连到达 → 转入「等重连」阶段：短超时周期性复核（[PREMAIN_IDLE_TICK_MS]）
                    channel.server.soTimeout = PREMAIN_IDLE_TICK_MS.toInt()
                }
                val round = ++channel.acceptCount
                val pid = onPremainConnected(channel, socket)
                if (pid > 0L) channel.pid = pid
                if (round >= MAX_PREMAIN_RECONNECTS) {
                    LOG.warn(
                        "premain 通道 ${channel.port} 回连次数达上限 $MAX_PREMAIN_RECONNECTS" +
                            "——关闭通道（防异常抖动热循环；该次运行后续回连需重新 Run 注入）",
                    )
                    return
                }
            }
        } catch (t: Throwable) {
            if (FatalErrors.isFatal(t)) throw t // T-FP-02：fatal 透传（accept 线程：透传即线程终止，平台记录现场）
            if (!channel.closed) {
                LOG.info(
                    "premain 通道 ${channel.port} accept 循环退出（${t.javaClass.simpleName}: ${t.message}）" +
                        "——该进程回落 attach/桥（零劣化）",
                )
            }
        } finally {
            // T-ReleasePerf8（S5 挂死修复）：代际失主的让位退出不收口——监听 socket 与通道都归新代
            // 循环所有（本代若顺手 closePremainChannel，resume 刚重建的通道会被自己人拆掉）。
            val superseded = channel.acceptGeneration != generation
            when {
                superseded && !channel.closed -> Unit
                // T-PremainReattach S1：暂停退出（paused 且未 closed）不收口——socket 与通道都保留，
                // 等 resume 重建 accept 循环；其余退出路径照旧收口。暂停中被关闭的竞态（onRunEnded /
                // dispose）也照旧收口（closeChannel 与本路径都幂等）。
                channel.closed || !channel.paused -> closePremainChannel(channel)
                else -> {
                    // 暂停退出先清空内核 backlog（哑元唤醒连接 / 暂停竞态期到达的连接——close 即弃；
                    // agent 侧至多累计 1~2 次「连上即被关」，远低于 PORT_ABANDONED 阈值）。 backlog 不清，
                    // 滞留的死连接会占满 backlog 槽位（cap=4）令暂停期 agent 重连被拒、resume 后第一个
                    // accept 吃到哑元产生 pid=0 闪断会话。清空后 resume 的第一个 accept 必是 agent 真连接。
                    drainPremainBacklog(channel)
                }
            }
        }
    }

    /**
     * 清空暂停通道的内核 backlog（[acceptPremain] 暂停退出路径专用）：短超时循环 accept+close 直到
     * 无 pending。仅 accept 线程自身在退出前调用（无并发竞争者）；通道此刻已被 closeChannel 竞态
     * 关闭时 accept 抛 SocketException，静默结束。100ms 窗口内 agent 真回连到达也会被弃（计入
     * agent 侧快速断开一次，可接受）。
     */
    private fun drainPremainBacklog(channel: PremainChannel) {
        runCatching {
            channel.server.soTimeout = 100
            // **时间有界**（500ms 封顶）：本清理只服务「暂停交接时清空 backlog」，绝不服务暂停期——
            // 若在暂停期常驻 accept+close，agent 的每次重连都会被弃（「连上即被关」计满即
            // PORT_ABANDONED，resume 永久失效）。超时（无 pending）/closed/paused 被翻回（resume
            // 已接手，共享 soTimeout 字段不得再纠缠）任一即退出；resume 侧 join 本线程后才起新循环。
            val deadlineMs = System.currentTimeMillis() + 500
            while (!channel.closed && channel.paused && System.currentTimeMillis() < deadlineMs) {
                val socket = try {
                    channel.server.accept()
                } catch (e: SocketTimeoutException) {
                    break
                }
                runCatching { socket.close() }
            }
        }
    }

    // ---------- HELLO 首帧常量（D262：随 readHelloPid 由 AgentManager companion 搬入；全仓零外部引用） ----------

    /** HELLO 首帧读取超时（agent 连上后立即发 HELLO，秒级足够；超时按「pid 未知」处理不丢会话）。 */
    private val HELLO_READ_TIMEOUT_MS = 5_000

    /** T-PS5-12：HELLO 首帧 pid 提取正则（冷路径，提常量免每次连接重编译）。 */
    private val HELLO_PID_REGEX = Regex("\"pid\"\\s*:\\s*(\\d+)")

    /**
     * 读首帧 HELLO（`{"pid":<n>}`，SenderLoop.java:39）取 agent 自报 pid；非 HELLO/超时/畸形返回 0。
     *
     * 用裸 `DataInputStream` 读且只读一帧：它不做预读缓冲，剩余字节原样留给随后构造的
     * [AgentSession]（其内部另起 `DataInputStream` 走同一 socket 输入流），不会吞掉后续帧。
     */
    internal fun readHelloPid(socket: Socket): Long = runCatching {
        socket.soTimeout = HELLO_READ_TIMEOUT_MS
        val input = DataInputStream(socket.getInputStream())
        val len = input.readInt()
        if (len <= 0 || len > AgentProtocol.MAX_FRAME_LEN) return@runCatching 0L
        val cmd = input.readUnsignedByte()
        val body = ByteArray(len)
        input.readFully(body)
        if (cmd != AgentProtocol.CMD_HELLO) return@runCatching 0L
        HELLO_PID_REGEX.find(String(body, Charsets.UTF_8))
            ?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    }.getOrElse {
        LOG.info("readHelloPid: HELLO 未取到（${it.javaClass.simpleName}: ${it.message}）——按 pid 未知继续")
        0L
    }

    /**
     * 关闭并摘除单个通道（T-AgentReconnect T-03 单一收口出口）：关监听 socket（阻塞中的 accept
     * 立即抛 SocketException 退出）→ 打断 accept 线程 → 从通道表摘除 → 释放项目 disposable 树条目。
     * 幂等（[PremainChannel.closeChannel] 与 [Disposer.dispose] 都幂等）。
     */
    private fun closePremainChannel(channel: PremainChannel) {
        channel.closeChannel()
        channel.acceptThread?.interrupt()
        premainChannels.remove(channel)
        runCatching { Disposer.dispose(channel) }
    }

    /**
     * 关闭全部待回连/服役中的通道（运行结束 [onRunEnded] / 项目 dispose 共用；关开关 [shutdownAll]
     * 改走 [pauseOrClosePremainChannels] 分流）。
     * 快照遍历——[closePremainChannel] 会改通道表。
     */
    internal fun closePremainChannels() {
        premainChannels.toList().forEach { closePremainChannel(it) }
        premainChannels.clear()
    }

    /**
     * T-PremainReattach S1：关开关时的通道分流（[shutdownAll] 专用）。判据：claimed 且 pid 已知且
     * 未过期 → [pausePremainChannel] 暂停；其余照旧 [closePremainChannel] 关闭。
     *
     * pid 未知的 claimed 通道也关闭（相比「claimed 一律暂停」收窄暂停面）：resume 查表按 pid 命中，
     * pid=0 永远无法被 resume（进程扫描拿不到 pid=0），保留监听只会驻留到兜底 TTL。
     */
    internal fun pauseOrClosePremainChannels() {
        var paused = 0
        premainChannels.toList().forEach { channel ->
            if (channel.claimed && channel.pid > 0L && !isChannelExpired(channel)) {
                pausePremainChannel(channel)
                paused++
            } else {
                closePremainChannel(channel)
            }
        }
        if (paused > 0) {
            LOG.info(
                "shutdownAll: $paused 个 premain 通道转暂停待重连（监听保留；重开增强后 resume 重建会话，" +
                    "不再重走 loadAgent）",
            )
        }
    }

    /**
     * 通道转暂停待重连：置位 + 哑元自连唤醒阻塞中的 accept（accept 收到连接即复核 paused 退出循环，
     * 监听 socket 保留）。哑元自连是必须的：claimed 通道的 accept 拍长 [PREMAIN_IDLE_TICK_MS]=30s，
     * 靠超时自醒的话，这 30s 里 agent 的重连仍会被 accept 后按「增强已关闭」丢弃（agent 侧
     * 「连上即被关」计数，SenderLoop [MAX_FAST_DROPS]=10 次即放弃端口）——唤醒窗压到毫秒级，
     * 至多损失 1 次计数，远低于放弃阈值。
     */
    private fun pausePremainChannel(channel: PremainChannel) {
        channel.paused = true
        runCatching { Socket("127.0.0.1", channel.port).close() }
        channel.acceptThread?.interrupt()
        LOG.info("premain 通道 ${channel.port} 转暂停待重连（pid=${channel.pid}，监听保留）")
    }

    /**
     * T-PremainReattach S2：恢复暂停通道（重开增强的上升沿，pid 命中暂停表时由 [doAttachAsync]
     * 调用，settings-rescan 与进程启动钩子两条路径同经该入口，单点收口）。重建 accept 循环：
     * 内核 backlog 里的停泊连接被立即 accept → HELLO 已在缓冲区 → 会话秒级重建（agent 侧
     * SenderLoop 全程无感知，无需重连竞速）。幂等：已在役（未暂停）重复触发零动作；返回 false =
     * 通道已不可恢复（暂停期间被运行结束/dispose 关闭），调用方回落既有 loadAgent 路径。
     */
    private fun resumePremainChannel(channel: PremainChannel): Boolean {
        if (channel.closed || !channel.paused) return false
        channel.paused = false
        // T-ReleasePerf8（S5 挂死修复）双防线取代原「无界 join」——原注释断言「旧线程全部退出路径有界
        //（最长数秒）」被发行门禁 S5 轮实测证伪：pause→resume 竞态下 resume 先行把 paused 翻回 false，
        // 旧 accept 循环失去 paused 退出条件，30s tick 里 isChannelExpired 恒 false（pid 活着）即无限
        // continue，Test worker 在无界 join 上挂 75min（jstack 实录，AgentManagerPremainReattachTest P4）。
        //   ① 代际让位：递增 [PremainChannel.acceptGeneration] 取新代，旧循环最迟下一拍（≤30s tick /
        //      accept 返回即刻）发现失主退出；
        //   ② join 限定预算（[PREMAIN_RESUME_JOIN_BUDGET_MS]，默认盖过 30s 拍 + 5s HELLO 读 + 余量），
        //      超时即关监听强制唤醒并判通道不可恢复（返回 false，调用方回落 attach 兜底链）——无论旧线程
        //      滞留在何种非预期停等形态，resume 都有界返回。
        val generation = ++channel.acceptGeneration
        channel.acceptThread?.let { thread ->
            runCatching { thread.join(PREMAIN_RESUME_JOIN_BUDGET_MS) }
            if (thread.isAlive) {
                LOG.warn(
                    "premain 通道 ${channel.port} 旧 accept 线程 ${PREMAIN_RESUME_JOIN_BUDGET_MS}ms 未退出" +
                        "（非预期停等形态）——关闭监听强制收口，通道判不可恢复（回落 attach 兜底链）",
                )
                runCatching { channel.server.close() }
                runCatching { thread.join(2_000) }
                closePremainChannel(channel)
                return false
            }
        }
        val acceptThread = Thread({ acceptPremain(channel, generation) }, "mps-agent-premain-${channel.port}-r")
            .apply { isDaemon = true }
        channel.acceptThread = acceptThread
        acceptThread.start()
        LOG.info(
            "premain 通道 ${channel.port} 恢复：重建 accept 循环等 agent 停泊/重连（pid=${channel.pid}）" +
                "——跳过 loadAgent（agentmain 不重入，重复挂载必失败）",
        )
        return true
    }

    /** pid 命中的暂停通道（[resumePausedPremainChannelIfHit] 判据；internal 为同模块测试缝）。 */
    internal fun findPausedPremainChannel(pid: Long): PremainChannel? =
        premainChannels.firstOrNull { it.paused && !it.closed && it.pid == pid }

    /**
     * T-PremainReattach S2 的收口入口：pid 命中暂停通道即 [resumePremainChannel] 恢复并返回 true
     * （调用方跳过 loadAgent）。internal 为同模块测试缝（测试直连，绕开 attach 兜底链的真实挂载）。
     */
    internal fun resumePausedPremainChannelIfHit(pid: Long): Boolean {
        val channel = findPausedPremainChannel(pid) ?: return false
        return resumePremainChannel(channel)
    }

    /**
     * T-PremainReattach S4：暂停通道巡检——pid 消亡 / 兜底 TTL 到期即关闭（resume 已无意义）。
     * 「未认领超时」判据天然豁免（暂停通道必已 claimed）；`shutdownAll` 分流后巡检因暂停通道驻留而
     * 保持运行，进程被外部杀掉（无运行结束信号）时由本扫兜底回收，不让 resume 撞上死进程空转，
     * 也不让通道规模随「开→关」次数增长。
     *
     * D262：原为 `AgentManager.sweepOffline` 的内联段（方法体逐字符未动）——因它读 [isChannelExpired]
     * 与 [closePremainChannel]（同族已搬出），随族搬来；调用点仍是 5s 巡检拍，线程不变。
     */
    internal fun pruneExpiredPausedChannels() {
        premainChannels.toList()
            .filter { it.paused && isChannelExpired(it) }
            .forEach { closePremainChannel(it) }
    }
}
