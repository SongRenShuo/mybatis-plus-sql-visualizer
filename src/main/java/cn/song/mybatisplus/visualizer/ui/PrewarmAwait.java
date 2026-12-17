// T-SyncK2JMaster309 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/PrewarmAwait.kt 移植
// T-SyncK2JMaster115 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/PrewarmAwait.kt 移植（T-FixN1 派发通道 KDoc：模态改 defaultModalityState 的理由）
// T-SyncK2JMaster184 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/PrewarmAwait.kt 移植（T-PrewarmLateRecover F1：complete 返回交付结果 + 迟到产物通道）
// 自 master 同文件 T-DegradedPreviewUx P0 增量移植（timedOut/failure 终态 + failureOrNull/isTimedOut）
package cn.song.mybatisplus.visualizer.ui;

import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * T-PerfTail #2：预热产物等待的异步化载体（消除原 `awaitPrewarmedTempFile` 的 EDT
 * `Thread.sleep` 轮询形态）。预热线程产出本载体的完成态，消费侧两分支：
 * <ul>
 *  <li>**已就绪（热态）**：{@link #joinOrNull} 同步取产物，零等待（主路径行为不变）；</li>
 *  <li>**未就绪（冷启动）**：{@link #scheduleOnce} 注册完成回调——超时预算语义保留
 *      （{@code completeOnTimeout}，与 orTimeout 等价实现），完成/失败/超时统一经
 *      {@code dispatcher} 派发回 EDT 消费，EDT 零阻塞。超时与失败同落 onFallback
 *      （T-PreviewExecDs 三级降级链与快速降级语义保留）。</li>
 * </ul>
 *
 * 纯调度逻辑、与平台解耦（dispatcher 注入）：headless 可模拟预热线程做三分支回调时序断言。
 */
public class PrewarmAwait<T> {

    /** 超时预算毫秒（生产 = SqlPreviewPanel.PREWARM_WAIT_MS）。 */
    private final long timeoutMs;

    /**
     * 回调派发通道：生产 = EDT `invokeLater(写安全模态 defaultModalityState())`；测试 = 同步直调或记录。
     *
     * <p>T-FixN1（N1）：生产模态由 `ModalityState.any()` 改 `defaultModalityState()`——回调体（装配）
     * <b>会写文档</b>，而 `any()` 恒 write-unsafe（平台契约见 `execute/DocWriteContext` KDoc），
     * 写文档必触发 `Write-unsafe context!`。代价是模态对话框挂起期间派发推迟到模态关闭。
     */
    private final Consumer<Runnable> dispatcher;

    private final CompletableFuture<T> future = new CompletableFuture<>();

    private final AtomicBoolean scheduled = new AtomicBoolean();

    /**
     * T-DegradedPreviewUx P0：超时与失败此前都表现为 {@code joinOrNull() == null}，消费侧无法区分
     * 「产物还在路上」与「已经失败」。这里记录终态：超时位由 {@code completeOnTimeout} 的 null 完成置位，
     * 失败对象由 {@link #fail} 保存（PreviewPrewarmException 携带具体原因）。
     */
    private final AtomicBoolean timedOut = new AtomicBoolean();

    private volatile Throwable failure = null;

    /**
     * T-PrewarmLateRecover F1：迟到产物接收方——消费侧已放弃（超时以 null 完成 / 失败完成）之后
     * 产物才到达时，由 {@link #complete} 同步回调（<b>在预热线程上</b>，线程归位由登记方负责）。
     * 与 {@link #scheduleOnce} 的 onFallback 互补：onFallback 负责「先装配成降级态」，本通道负责
     * 「产物随后到了再换装」。
     */
    private volatile Consumer<T> lateProductListener = null;

    public PrewarmAwait(long timeoutMs, Consumer<Runnable> dispatcher) {
        this.timeoutMs = timeoutMs;
        this.dispatcher = dispatcher;
    }

    /**
     * 预热线程成功 → 完成。
     *
     * @return true = 本次交付给了消费侧（{@link #scheduleOnce} 的 onReady 或热态 {@link #joinOrNull}）；
     *   false = 消费侧已放弃，产物转入 {@link #onLateProduct} 通道（无人登记则丢弃，语义同改动前）。
     */
    public boolean complete(T value) {
        boolean delivered = future.complete(value);
        if (!delivered) {
            Consumer<T> listener = lateProductListener;
            if (listener != null) listener.accept(value);
        }
        return delivered;
    }

    /** 预热线程判定失败 → 快速降级（原 prewarmFailed 标志同语义）。 */
    public void fail(Throwable error) {
        this.failure = error;
        future.completeExceptionally(error);
    }

    /** T-DegradedPreviewUx P0：失败对象（成功/未完成时为 null）；用于区分超时与硬失败。 */
    @Nullable
    public Throwable failureOrNull() {
        return failure;
    }

    /** T-DegradedPreviewUx P0：是否因超时放弃（产物可能仍在途——宽限期语义的判据）。 */
    public boolean isTimedOut() {
        return timedOut.get();
    }

    /** 是否已出结果（成功或失败；区分用 {@link #joinOrNull}）。 */
    public boolean isDone() {
        return future.isDone();
    }

    /** 同步取产物：已就绪且成功 → 产物；失败 → null；未就绪 → null（不等待）。 */
    @Nullable
    public T joinOrNull() {
        if (!future.isDone()) return null;
        try {
            return future.join();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 注册异步消费回调（幂等——仅首次注册生效，重复调用不重复派发）。
     * {@code completeOnTimeout(null, timeoutMs)} 给等待加超时预算：超时后回调以 null 完成，
     * 原预热线程稍后完成不再触发二次派发（一次性语义）。
     *
     * @return 是否由本次调用注册（false = 已有先前注册在挂起）
     */
    public boolean scheduleOnce(Consumer<T> onReady, Runnable onFallback) {
        if (!scheduled.compareAndSet(false, true)) return false;
        future.completeOnTimeout(null, timeoutMs, TimeUnit.MILLISECONDS)
                .whenComplete((value, error) -> {
                    // T-DegradedPreviewUx P0：value=null 且无异常 = 超时（产物在途）；
                    // 异常 = 预热真失败。两者都走 onFallback，但消费侧可据此选文案与宽限期。
                    if (value == null && error == null) timedOut.set(true);
                    dispatcher.accept(() -> {
                        if (value != null) onReady.accept(value);
                        else onFallback.run();
                    });
                });
        return true;
    }

    /**
     * T-PrewarmLateRecover F1：登记迟到产物接收方（覆盖式——面板每发起一轮预热登记一次）。
     * 登记须在预热线程可能调用 {@link #complete} 之前完成（SqlPreviewPanel.prewarmPreviewTempFile
     * 在构造 await 之后立刻登记，早于任何超时可达时刻）。
     */
    public void onLateProduct(Consumer<T> listener) {
        this.lateProductListener = listener;
    }

    /**
     * 同步有界等待（headless 测试模式专用后门——单元测试无真实 EDT 泵，需保留
     * 「showResult 返回时编辑器即就绪」的既有测试语义；生产路径不走此方法）。
     * 超时或失败返回 null。
     */
    @Nullable
    public T awaitOrNullForTest() {
        // k2j-sync182: EDT 上同步 get 与 completeOnTimeout 调度线程互锁（headless 测试永久卡死）。
        // 测试后门语义本就是「拿不到就降级」，EDT 上直接 null 返回，不阻塞事件队列。
        com.intellij.openapi.application.Application app = com.intellij.openapi.application.ApplicationManager.getApplication();
        if (app != null && app.isDispatchThread()) { timedOut.set(true); return null; }
        // T-PrewarmLateRecover F1：测试后门同样武装超时预算——否则「超时降级后产物迟到」这一态
        // 在 headless 下不可达（`get` 超时不会完成 future，迟到产物会被判成「首次交付」），
        // 同一份代码在测试与生产上就分叉在这条通道上。语义与生产 scheduleOnce 一致。
        future.completeOnTimeout(null, timeoutMs, TimeUnit.MILLISECONDS);
        T value;
        try {
            value = future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            value = null;
        }
        // T-DegradedPreviewUx P0：测试后门与生产 scheduleOnce 同口径——null 且无失败对象即超时
        if (value == null && failure == null) timedOut.set(true);
        return value;
    }
}
