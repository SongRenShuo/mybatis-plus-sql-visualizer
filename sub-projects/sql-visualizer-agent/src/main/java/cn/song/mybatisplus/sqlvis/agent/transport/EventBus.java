package cn.song.mybatisplus.sqlvis.agent.transport;

import cn.song.mybatisplus.sqlvis.agent.model.SqlEvent;
import cn.song.mybatisplus.sqlvis.agent.util.Jsons;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 事件总线（§4.3 线程模型）：采集线程只入队（有界 2048，满则降精度保全、账本兜底——丢线程不丢事件），
 * 单发送线程消费（连接/重连/心跳/入站 CONFIG）。IO 与业务分离。
 *
 * <p>T-SqlListCatchup 券 I（溢出聚合账本）：队列满时被逐出的事件不再直接计丢弃——其
 * 「模板 → 累计执行次数」先记进一个**有界溢出账本**（{@link #OVERFLOW}，键数封顶
 * {@link #OVERFLOW_MAP_CAPACITY}），发送线程每轮排空队列后把账本转成聚合事件发出
 * （复用协议键 {@code c}，协议零改动）。真丢失只剩「账本也满了收不下新模板」这一种，
 * {@link #droppedCount()} 语义随之收窄为「连计数都未能保全的真丢失」（见该方法 KDoc）。
 *
 * <p>T-AgentOverflowAggregateFacts：账本值 = 「累计次数 + **代表事件**」不可变持有者
 * （{@link LedgerEntry}）。券 I 起账本只记次数、出账事件只填 {@code sql/timestamp/c}，
 * 聚合行因此丢来源（{@code sf/sl/cands}）、调用栈（{@code sd}）、方法键（{@code mk}）、
 * 线程名（{@code th}）、目标库（{@code url}）与参数（{@code p}）；现在入账时**只存首次被逐
 * 事件的引用**（不拷贝、不新增阻塞，宿主线程红线不变），出账时以它为底覆盖
 * {@code sql/timestamp/aggregatedCount} 三个账本自有字段，其余字段原样带出——协议零改动
 * （不新增 JSON 键、{@code c} 语义不变、聚合键仍是 sql 模板）。
 *
 * <p>账本淘汰策略取舍（二选一定案）：**不再收新键**（账本满后新模板直接计真丢失，
 * 已有键照常合并）——不选「随机逐一键给新键让位」的近似 LRU：让位需要在宿主采集线程上
 * 做驱逐决策并可能把「热模板」换成「冷模板」，省下的几个冷模板计数抵不上复杂度与
 * 误逐风险；且 512 键 × 模板串长度的内存上界 &lt;1MB，宁可少量真丢失也不加宿主线程成本。
 *
 * <p>宿主线程红线（与 {@code offer()} 同级）：入账路径只允许
 * {@link ConcurrentHashMap#compute}（分段锁、纳秒级、无 sleep/无显式锁等待），
 * 任何异常回落丢弃计数——绝不外抛、绝不阻塞宿主调用帧。
 */
public final class EventBus {

    public static final int CMD_EVENT = 1;
    public static final int CMD_HEARTBEAT = 2;
    public static final int CMD_CONFIG = 3;
    public static final int CMD_HELLO = 4;
    /**
     * CONFIG 回执（T-AgentConfigChannel T-02）：应用侧成功应用 CONFIG 后回给 IDE 一帧，
     * body 严格为 {@code {"disabled":…,"desensitize":…,"skipPrefixes":n,"bizJarPrefixes":n}}
     * （键序固定、无空格、布尔小写字面量；bizJarPrefixes=T-ToolSiteBizFrame 追加的 JAR 业务帧
     * 反向名单生效条数）——IDE 侧按同一字面契约解析，字段名与形态不得单侧改动。
     * 旧版 IDE 忽略未知 cmd 天然兼容。
     */
    public static final int CMD_CONFIG_ACK = 5;

    private static final int QUEUE_CAPACITY = 2048;
    private static final BlockingQueue<SqlEvent> QUEUE = new ArrayBlockingQueue<SqlEvent>(QUEUE_CAPACITY);
    private static final AtomicLong DROPPED = new AtomicLong();
    private static final AtomicLong CLEARED = new AtomicLong();

    /**
     * 溢出账本容量（模板键数封顶，券 I）：超限时不再收新键（策略取舍见类 KDoc）。
     * 内存上界 ≈512 × 模板串长度（典型 SQL 模板 &lt;2KB）&lt;1MB；同模板事件无论账本是否满
     * 永远合并进已有键（满只挡新键，不挡合并）。
     */
    static final int OVERFLOW_MAP_CAPACITY = 512;

    /**
     * 溢出账本条目（T-AgentOverflowAggregateFacts）：不可变持有者 = 「累计执行次数 + 代表事件」。
     *
     * <p>{@code representative} 是**首次**入账的那条被逐事件（该事件已离开队列、不再被任何
     * 队列路径改写），出账时作为聚合事件的底稿——来源 / 调用栈 / 方法键 / 线程 / URL / 参数
     * 全部沿用它的字段。只存引用不拷贝：宿主采集线程的入账路径零新增分配（新建本持有者除外）、
     * 零新增阻塞。
     */
    static final class LedgerEntry {
        /** 该模板「被逐出且尚未发出」的累计执行次数（≥1）。 */
        final long count;
        /** 首次入账的被逐事件（聚合事件底稿；出账时只覆盖 sql/timestamp/aggregatedCount）。 */
        final SqlEvent representative;

        LedgerEntry(long count, SqlEvent representative) {
            this.count = count;
            this.representative = representative;
        }
    }

    /**
     * 溢出账本（券 I + T-AgentOverflowAggregateFacts）：键 = 模板 sql，
     * 值 = 该模板「被逐出且尚未发出」的累计执行次数 + 代表事件（{@link LedgerEntry}）。
     * 写入方 = 宿主采集线程（{@link #recordEvicted}，仅 {@code compute} 非阻塞）；
     * 移除方 = 唯一发送线程（{@link #drainOverflow}，出账成功才真正离开账本——失败回账下轮重试）。
     */
    private static final ConcurrentHashMap<String, LedgerEntry> OVERFLOW =
            new ConcurrentHashMap<String, LedgerEntry>();

    private static volatile boolean started = false;
    private static volatile int port = 0;

    /**
     * 传输层绑定完成后的回调（T-PortWindow；目前只有 ws 传输会回调，TCP 路径不调用——TCP 是
     * agent 拨 IDE，没有「本端监听端口」这个概念）。
     *
     * <p>为什么需要：{@link #start(int, String)} 起的发送线程是异步的，绑定结果要晚一步才知道；而
     * {@code AgentMain} 在调用 {@code start} 之后立刻写 {@code sqlvis.agent.active} 标记，那时
     * 只可能写「请求端口」。ws 顺延后该值会与真实监听端口不符（标记说 17890、实际 17891），
     * 于是由发送线程回填。
     */
    private static volatile java.util.function.IntConsumer boundListener;

    /** 注册绑定完成回调（后注册覆盖先注册；仅诊断用途，不是事件总线语义的一部分）。 */
    public static void onTransportBound(java.util.function.IntConsumer listener) {
        boundListener = listener;
    }

    /**
     * 由传输层在绑定成功后调用（{@link WsSenderLoop} 的 {@code bindInWindow()}）。
     * 回调异常一律吞掉：诊断出口失败绝不影响采集。
     */
    static void noteTransportBound(int boundPort) {
        final java.util.function.IntConsumer listener = boundListener;
        if (listener == null) {
            return;
        }
        try {
            listener.accept(boundPort);
        } catch (Throwable ignore) {
            // 回调失败不影响采集
        }
    }

    /**
     * 启动发送线程（SEC-01 起带每会话握手 token）。
     *
     * @param serverPort IDE 侧监听端口（premain/attach 前置协商；ws 传输时为 agent 本端监听起点）
     * @param token      每会话握手 token（来自 args 的 {@code token} 键），由发送线程在 HELLO 帧回带；
     *                   空串 = 未下发（手工兜底调试场景）——IDE 侧一律判握手失败，不做「无 token 放行」
     */
    public static synchronized void start(int serverPort, String token) {
        if (started) {
            return;
        }
        port = serverPort;
        started = true;
        final String sessionToken = token == null ? "" : token;
        // T4-1：传输旁路（默认 TCP，零语义变化）。ws 时 agent 在 loopback 监听 WebSocket
        // 供 OpenIDEA 插件（只支持 WebSocket::connect）连入；事件帧/入站 CONFIG 语义不变。
        final Runnable loop = CaptureTransportMode.isWebSocket()
                ? new WsSenderLoop(serverPort, sessionToken)
                : new SenderLoop(serverPort, sessionToken);
        final Thread sender = new Thread(loop, "sqlvis-agent-sender");
        sender.setDaemon(true);
        sender.start();
    }

    /**
     * 采集线程入口：非阻塞入队（红线：绝不阻塞宿主线程），满则丢事件（计数）不阻塞业务线程。
     *
     * <p>T-SqlListCatchup 券 F2b：队列满时的「降精度不丢信号」两步——
     * ① **同模板聚合**：同模板（同 sql，PreparedStatement 占位符文本即模板）事件在队内只保留
     * 最新一条并累加聚合计数（{@link SqlEvent#aggregatedCount}），「执行了 N 次」的事实经协议键
     * {@code c} 带给 IDE，不再整段盲丢；
     * ② **异模板逐旧**：无同模板候选时逐出**最旧**事件给新模板腾位（保最新弃最旧——最新事实
     * 价值高于最旧），被逐出者经 {@link #recordEvicted} 入溢出账本保全部数（券 I），发送线程
     * 排空队列后补发聚合事件；只有账本也满收不下时才计真丢弃（{@link #droppedCount()} 语义）。
     * 两步任何竞争失败回落原语义：计数丢弃，绝不重试阻塞。
     */
    public static void offer(SqlEvent event) {
        if (event == null) {
            DROPPED.incrementAndGet();
            return;
        }
        if (QUEUE.offer(event)) {
            return;
        }
        if (!tryAggregateOnFull(event) && !evictOldestAndOffer(event)) {
            DROPPED.incrementAndGet();
        }
    }

    /**
     * 队列满时的同模板聚合（F2b 第①步）：在队内找一条同模板事件，移除后把它的聚合计数并入
     * **最新**事件（即本次入队件，时间戳最新——保留最新不丢最新事实）再重投。非阻塞：全程只用
     * {@code offer}/{@code remove}，任何竞争失败立即返回 false 交由逐旧步/丢弃计数兜底。
     *
     * <p>单次 offer 只折叠一对（队列内可能还有多条同模板存量——风暴期同模板持续到店会随
     * 后续 offer 逐次继续折叠收敛）；迭代为弱一致性快照，与消费线程并发安全（无 CME 面）。
     *
     * @return true = 已聚合入队（本次未丢事件）；false = 无同模板候选或竞争失败
     */
    private static boolean tryAggregateOnFull(SqlEvent event) {
        try {
            final String template = event.sql;
            if (template == null) {
                return false;
            }
            for (SqlEvent queued : QUEUE) {
                if (queued != null && template.equals(queued.sql) && QUEUE.remove(queued)) {
                    event.aggregatedCount = queued.aggregatedCount + 1;
                    return QUEUE.offer(event);
                }
            }
        } catch (Throwable t) {
            // 采集线程红线：聚合路径任何异常不外抛（回落逐旧/丢弃计数，不影响宿主）
        }
        return false;
    }

    /**
     * 队列满且无同模板候选时的逐旧腾位（F2b 第②步）：逐出**最旧**事件（队头）给新模板让位。
     * 券 I 起被逐出者不再直接计丢弃——先经 {@link #recordEvicted} 入溢出账本（模板计数保全，
     * 发送线程后续补发聚合事件），只有「账本满收不下新模板」或入账异常才转 {@code DROPPED}
     * （真丢失，语义收窄见 {@link #droppedCount()}）。非阻塞：poll/offer 竞争失败立即重试一轮
     * （poll 到空说明消费线程刚排空，下一轮 offer 必成功），任何异常回落丢弃。
     *
     * @return true = 新事件已入队（最旧者被逐出并入账本）；false = 异常兜底（调用方按丢弃计数）
     */
    private static boolean evictOldestAndOffer(SqlEvent event) {
        try {
            while (true) {
                if (QUEUE.offer(event)) {
                    return true;
                }
                final SqlEvent oldest = QUEUE.poll();
                if (oldest != null) {
                    recordEvicted(oldest);
                }
            }
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 被逐事件入账（券 I，宿主采集线程调用——红线内）：把被逐者的累计执行次数
     * （{@code aggregatedCount} ≥1，含聚合代表自身）按模板累入 {@link #OVERFLOW}，
     * 并把**首次**入账的那个被逐事件存为账本代表（T-AgentOverflowAggregateFacts：
     * 只存引用、不拷贝事件对象，出账时靠它把来源/栈/线程/URL/参数带给 IDE）。
     * 同模板优先级：账本已有同模板键 → 直接合并次数、**保留原代表**（同一模板的次数永远合并，
     * 无论队列里有没有它）；新键仅在账本未满时创建（值为 {@code (n, evicted)}），满则计真丢失。
     * 全程只有 {@code compute}（分段锁、非阻塞、无 sleep/无锁等待）且只做常量工作
     * （新建不可变持有者 / 引用赋值），任何异常回落丢弃计数——绝不外抛、绝不阻塞宿主。
     */
    private static void recordEvicted(SqlEvent evicted) {
        try {
            final String template = evicted.sql;
            if (template == null) {
                DROPPED.incrementAndGet();
                return;
            }
            final long n = Math.max(1L, (long) evicted.aggregatedCount);
            OVERFLOW.compute(template, (k, v) -> {
                if (v != null) {
                    return new LedgerEntry(v.count + n, v.representative);
                }
                if (OVERFLOW.size() >= OVERFLOW_MAP_CAPACITY) {
                    DROPPED.incrementAndGet();
                    return null;
                }
                return new LedgerEntry(n, evicted);
            });
        } catch (Throwable t) {
            // 宿主线程红线：入账任何异常不外抛（该事件转真丢失计数，绝不影响宿主调用帧）
            DROPPED.incrementAndGet();
        }
    }

    /** 账本出账口（券 I）：发送线程注入写帧函数；IOException = 连接已死，账本条目回账待重连后重试。 */
    interface OverflowSink {
        void accept(SqlEvent aggregatedEvent) throws IOException;
    }

    /**
     * 账本出账（券 I，发送线程每轮排空队列后调用）：逐条把「模板 → 累计次数 + 代表事件」
     * 转成聚合事件写出。时间戳取**出账时刻**（不记首入时刻——省每键第二份状态；这些本是风暴期
     * 溢出事件，时间精度降级到「出账批次」可接受，换取宿主线程入账路径最简）。出账事件不走队列
     * （直接写帧，不再受 2048 容量约束），协议零改动（聚合计数经既有键 {@code c} 带出）。
     *
     * <p>T-AgentOverflowAggregateFacts：出账事件**以代表事件为底**，只覆盖账本自有的三个字段
     * （{@code sql = 模板}、{@code aggregatedCount = 累计次数}、{@code timestamp = 出账时刻}），
     * 其余字段（{@code sf/sl/cands/sd/mk/ff/rt/th/url/p/u/err/dn}）原样沿用代表事件——聚合行
     * 因此重新带上来源 / 调用栈 / 线程 / 目标库 / 参数（IDE 侧读取链零改动）。
     *
     * <p>竞争安全：出账 = 先按键原子摘除整条 {@link LedgerEntry}（{@code compute} 置 null 捕获
     * 最终值——与宿主 {@code compute} 入账在同一键上分段锁串行，无丢失更新），后写帧；写帧
     * IOException = 连接死，条目**回账**（{@link #restoreCount} 无条件并入，含代表事件，下轮重试）
     * 后上抛走重连——「发出成功才离开账本」的语义以「失败必回账」等价达成。非 IO 异常（编码缺陷）
     * 该帧按帧语义计真丢失并继续，不让毒条目卡死出账循环。键集迭代为弱一致快照：出账期间新入账
     * 的键本轮漏发、下轮补发，无丢失面。
     *
     * @return 本轮成功写出的聚合事件帧数（0 = 账本空）
     */
    static int drainOverflow(OverflowSink sink) throws IOException {
        if (OVERFLOW.isEmpty()) {
            return 0; // 空闲热路径（发送循环每轮都调）：账本空时零分配直接返回
        }
        int flushed = 0;
        final String[] keys = OVERFLOW.keySet().toArray(new String[0]);
        for (String key : keys) {
            final LedgerEntry entry = removeEntry(key);
            if (entry == null || entry.count <= 0L) {
                continue;
            }
            final SqlEvent agg = aggregateEvent(key, entry);
            try {
                sink.accept(agg);
                flushed++;
            } catch (IOException io) {
                restoreCount(key, entry.count, entry.representative);
                throw io;
            } catch (Throwable t) {
                // 编码层缺陷：该聚合帧转真丢失（按帧计），继续出账不让毒条目卡循环
                DROPPED.incrementAndGet();
            }
        }
        return flushed;
    }

    /**
     * 把一条账本条目转成聚合事件（T-AgentOverflowAggregateFacts）：以代表事件为底**原地**覆盖
     * 账本自有的三个字段，其余字段不动。
     *
     * <p>为什么可以原地改写：代表事件入账时已离开队列（{@code poll} 摘除），此后只有发送线程
     * （本方法）与回账路径持有它——出账前整条条目已被原子摘除，摘除与改写之间不存在其它读者，
     * 故零拷贝零分配。代表事件缺失（理论边界：账本值不可变、新建条目必带代表）时回落空事件，
     * 退化成券 I 前的 {sql, ts, c} 形态。
     */
    private static SqlEvent aggregateEvent(String template, LedgerEntry entry) {
        final SqlEvent agg = entry.representative != null ? entry.representative : new SqlEvent();
        agg.sql = template;
        agg.timestamp = System.currentTimeMillis();
        agg.aggregatedCount = (int) Math.min(entry.count, (long) Integer.MAX_VALUE);
        return agg;
    }

    /** 按键原子摘除账本条目（计数 + 代表事件一起取出；与宿主 compute 入账同键串行，无丢失更新）。 */
    private static LedgerEntry removeEntry(String template) {
        final LedgerEntry[] box = new LedgerEntry[1];
        OVERFLOW.compute(template, (k, v) -> {
            box[0] = v;
            return null;
        });
        return box[0];
    }

    /**
     * 出账失败回账（发送线程）：无条件并入（不受容量闸限制——这是复原不是新入账）。
     * 计数累加；代表事件**保留账本已有的那个**（更早入账 = 更贴近首次溢出），账本无该键时
     * 用回账带上来的代表事件复原——回账后下次出账的聚合事件仍带来源/栈/线程/URL/参数。
     */
    private static void restoreCount(String template, long n, SqlEvent representative) {
        try {
            OVERFLOW.compute(template, (k, v) -> {
                if (v != null) {
                    return new LedgerEntry(v.count + n,
                            v.representative != null ? v.representative : representative);
                }
                return new LedgerEntry(n, representative);
            });
        } catch (Throwable t) {
            // 回账失败（理论边界）：计数放弃（发送线程非宿主，宁可少记不多记）
        }
    }

    /**
     * 累计**真丢失**事件数（券 I 语义收窄）。
     *
     * <p>券 I 前＝「未能完好到达 IDE 的事件数」（队列满即丢、逐旧即丢）；券 I 起队列满时的
     * 被逐事件先入溢出账本保全部数（{@link #drainOverflow} 补发聚合事件），只剩两种情况才计
     * 丢弃：①账本满（512 模板键）收不下**新模板**；②入账/出账路径异常兜底。即「连计数都
     * 未能保全的真丢失」。IDE 状态栏「已丢弃 N 条」（心跳键 {@code dropped}）读数含义随之收窄：
     * 读数 &gt;0 = 风暴已超出「聚合 + 账本」两级保全容量，属于强告警；读数 = 0 不再意味着
     * 「队列从未满过」（满过但全部保全时读数也为 0）。键本身与上报链路不变。
     */
    public static long droppedCount() {
        return DROPPED.get();
    }

    /**
     * 停采下降沿清空已排队事件与溢出账本（T-AgentConfigChannel T-01b）：返回本次清空条数
     * （队列条数 + 账本代表的执行次数），累计条数经 {@link #clearedCount()} 可观测。
     *
     * <p>为什么必须清：队列在「未连接 / 未收到 CONFIG」期间照常入队，连接建立后
     * {@link SenderLoop} 会先尽出队列——不清就会把开关关闭期间采集的存量事件补投到面板，
     * 表现为「点停之后还冒条目」。券 I 起账本同语义：停采后不补投，账本条目**不发出**、
     * 其代表的执行次数一并转入 CLEARED 计数（停采语义不回破）。
     */
    public static int clearQueued() {
        int cleared = 0;
        while (QUEUE.poll() != null) {
            cleared++;
        }
        cleared += clearOverflowLedger();
        if (cleared > 0) {
            CLEARED.addAndGet(cleared);
        }
        return cleared;
    }

    /** 清空溢出账本（停采下降沿）：条目不发出，返回账本代表的执行次数（转入 CLEARED 口径）。 */
    private static int clearOverflowLedger() {
        int events = 0;
        final String[] keys = OVERFLOW.keySet().toArray(new String[0]);
        for (String key : keys) {
            final LedgerEntry entry = removeEntry(key);
            if (entry != null && entry.count > 0L) {
                events += (int) Math.min(entry.count, (long) Integer.MAX_VALUE);
            }
        }
        return events;
    }

    /** 累计被停采下降沿清空的排队事件数（T-AgentConfigChannel T-01b 可观测计数）。 */
    public static long clearedCount() {
        return CLEARED.get();
    }

    /**
     * 当前排队事件数（T-AgentConfigChannel T-01b 测试观测）：用于证明停采期间「队列非空却未写出」，
     * 而不是「队列本来就是空的所以没写出」。
     */
    static int queuedCount() {
        return QUEUE.size();
    }

    /** 溢出账本当前模板键数（券 I 测试观测；生产可观测面仍走心跳 dropped 键，不加新键）。 */
    static int overflowTemplateCount() {
        return OVERFLOW.size();
    }

    /** 溢出账本当前代表的累计执行次数（券 I 测试观测：保全总量断言用；= 各条目 count 之和）。 */
    static long overflowEventTotal() {
        long total = 0L;
        for (LedgerEntry v : OVERFLOW.values()) {
            total += v.count;
        }
        return total;
    }

    static boolean pollEvent(SqlEvent[] out, long timeoutMs) throws InterruptedException {
        final SqlEvent e = QUEUE.poll(timeoutMs, TimeUnit.MILLISECONDS);
        if (e == null) {
            return false;
        }
        out[0] = e;
        return true;
    }

    static String encodeEvent(SqlEvent event) {
        return Jsons.writeEvent(event);
    }

    private EventBus() {
    }
}
