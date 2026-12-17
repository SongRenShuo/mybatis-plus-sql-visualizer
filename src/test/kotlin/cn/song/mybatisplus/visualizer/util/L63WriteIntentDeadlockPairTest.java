package cn.song.mybatisplus.visualizer.util;

import com.intellij.openapi.application.ModalityState;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import kotlin.Unit;
import kotlin.jvm.functions.Function2;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * LESSONS L63 的<b>行为</b>执行者：后台阻塞读 × EDT 写意图升级是<b>锁对</b>，两侧各自的栈都「像在正常干活」。
 *
 * <h3>判据（规则原文）</h3>
 *
 * <ol>
 *   <li>索引检索不得在阻塞读动作里跑（读者身份不得跨越「等 EDT」）；</li>
 *   <li>EDT 不得在写意图上下文里就地升级写锁——写体走<b>投递 + 有界等待</b>；</li>
 *   <li>「BGT 等 EDT、EDT 永不反向阻塞」是对偶；<b>改了投递形态不等于解冻</b>——只有把「对立面的长读者」
 *       拆掉才真正解除。</li>
 * </ol>
 *
 * <h3>本类测什么（等价夹具，如实标注）</h3>
 *
 * <ul>
 *   <li>死锁对的<b>互等关系</b>用 {@link ReentrantReadWriteLock} 建模：读者持锁 ⟺ 后台阻塞读
 *       （{@code ReferencesSearch} 在 {@code ReadAction.compute} 里），写者申请 ⟺ EDT 的写意图升级。
 *       平台 {@code ReadWriteLockManager} 的语义就是「写要等所有读者释放」，两者在<b>许可互斥</b>这一点上同构。</li>
 *   <li>有界派发一侧用的是<b>生产件</b> {@link EdtDispatch#invokeLaterAndWaitBounded}
 *       （{@code invokeLaterOverride} 是它自带的测试缝，把回调体扔到一条受控线程上＝模拟 EDT），
 *       不是本类另造一套。</li>
 * </ul>
 *
 * <h3>不覆盖面（别拿本类当「冻结已复现」）</h3>
 *
 * <ul>
 *   <li>不覆盖真平台索引检索、{@code DumbService} smart-mode 同步等待、真实 EDT 事件队列与模态状态；</li>
 *   <li>不覆盖 {@code ReferencesSearch} / {@code PsiSearchHelper} 内部行为，也不复现 2026-11-13 那份 8 帧 dump 的时序；</li>
 *   <li>「索引检索必须走 {@code ReadAction.nonBlocking{}.inSmartMode()}」这半边由源码守卫
 *       {@code convention/SyncRefreshWriteIntentGuardTest} 钉住，本类只钉<b>锁对的可观察行为</b>。</li>
 * </ul>
 */
public class L63WriteIntentDeadlockPairTest extends BasePlatformTestCase {

    /** setUp 时保存的 invokeLaterOverride 快照（tearDown 还原，防泄漏进其他用例）。 */
    private record EdtDispatchOverrideSnapshot(
        Function2<ModalityState, Runnable, Unit> value) {
    }

    private EdtDispatchOverrideSnapshot savedOverride;

    /** 受控「EDT」：单线程 daemon 池，避免测试 JVM 因残留线程挂住退出。 */
    private ExecutorService fakeEdt;

    /** 受控「BGT」：后台侧。 */
    private ExecutorService fakeBgt;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        savedOverride = new EdtDispatchOverrideSnapshot(EdtDispatch.invokeLaterOverride);
        fakeEdt = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "l63-fake-edt");
            t.setDaemon(true);
            return t;
        });
        fakeBgt = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "l63-fake-bgt");
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            EdtDispatch.invokeLaterOverride = savedOverride.value();
            fakeEdt.shutdownNow();
            fakeBgt.shutdownNow();
        } finally {
            super.tearDown();
        }
    }

    /**
     * 锁对自证：读者在场 ⇒ 写升级拿不到许可；<b>拆掉读者</b> ⇒ 同一写升级立刻成功。
     *
     * <p>后半段是本条的判别力所在：若写升级只是「慢」而不是「被读者挡住」，拆读者不会让它立刻成功。
     * 这也是「只看 EDT 栈判『插件在 EDT 干了重活』」的反证——卡点不在 EDT 的活有多重，而在对立面的读者。</p>
     */
    public void testReaderHoldingLockBlocksWriteUpgradeAndReleaseUnblocksIt() throws Exception {
        scenarioReaderBlocksWriteUpgrade();
    }

    /**
     * 纪律②③正例：BGT <b>不持读者身份</b>地等 EDT，且等待有界（生产件 EdtDispatch）⇒ 双方都推进。
     */
    public void testBoundedDispatchWithoutHoldingReaderLetsBothSidesProgress() throws Exception {
        scenarioBoundedDispatchProgresses();
    }

    /**
     * 纪律③后半句（本次事故的核心）：<b>改了投递形态不等于解冻</b>。
     *
     * <p>派发本身按期完成（有界等待生效、不挂死），但只要对立面的长读者还在，写体就拿不到写许可；
     * 把长读者拆掉之后，同一条写体立刻拿到许可。</p>
     */
    public void testBoundedWaitAloneDoesNotUnblockWriteWhileLongReaderStillHolds() throws Exception {
        scenarioBoundedWaitDoesNotUnblockWhileReaderHolds();
    }

    // ------------------------------------------------------------------
    // 场景实现
    // ------------------------------------------------------------------

    private void scenarioReaderBlocksWriteUpgrade() throws Exception {
        ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
        CountDownLatch readerHolds = new CountDownLatch(1);
        CountDownLatch releaseReader = new CountDownLatch(1);

        // BGT 侧老形态：持阻塞读的同时等 EDT（读者身份跨越等待 —— 纪律①要禁的形态）
        fakeBgt.execute(() -> {
            lock.readLock().lock();
            try {
                readerHolds.countDown();
                releaseReader.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.readLock().unlock();
            }
        });
        assertTrue("前置：后台侧应已持有读许可", readerHolds.await(5, TimeUnit.SECONDS));

        AtomicBoolean upgradedWhileReaderHolds = new AtomicBoolean(false);
        fakeEdt.submit(() -> {
            upgradedWhileReaderHolds.set(lock.writeLock().tryLock(400, TimeUnit.MILLISECONDS));
            if (upgradedWhileReaderHolds.get()) {
                lock.writeLock().unlock();
            }
            return null;
        }).get(10, TimeUnit.SECONDS);
        assertFalse(
            "读者在场时写意图升级必须拿不到许可——这就是死锁对的一侧（EDT 等读者、BGT 等 EDT）",
            upgradedWhileReaderHolds.get());

        // 拆掉长读者：单线程池串行保证 reader 任务先结束，再看写升级
        releaseReader.countDown();
        fakeBgt.submit(() -> null).get(10, TimeUnit.SECONDS);

        boolean upgradedAfterRelease = lock.writeLock().tryLock(2, TimeUnit.SECONDS);
        try {
            assertTrue(
                "拆掉对立面的长读者后写升级必须立刻成功——卡的来源是读者，不是「EDT 干了重活」",
                upgradedAfterRelease);
        } finally {
            if (upgradedAfterRelease) {
                lock.writeLock().unlock();
            }
        }
    }

    private void scenarioBoundedDispatchProgresses() throws Exception {
        ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
        EdtDispatch.invokeLaterOverride = (modality, r) -> {
            fakeEdt.execute(r);
            return Unit.INSTANCE;
        };
        AtomicBoolean wrote = new AtomicBoolean(false);

        Boolean dispatched = fakeBgt.submit(() -> {
            EdtDispatch.invokeLaterAndWaitBounded("l63-write-body", 3_000L, () -> {
                lock.writeLock().lock();
                try {
                    wrote.set(true);
                } finally {
                    lock.writeLock().unlock();
                }
            });
            return true;
        }).get(15, TimeUnit.SECONDS);

        assertTrue("有界派发应在预算内完成（BGT 等 EDT 不得无界）", dispatched);
        assertTrue("写体必须真的执行（返回 true 不许是空承诺）", wrote.get());
    }

    private void scenarioBoundedWaitDoesNotUnblockWhileReaderHolds() throws Exception {
        ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
        CountDownLatch readerHolds = new CountDownLatch(1);
        CountDownLatch releaseReader = new CountDownLatch(1);
        Thread longReader = new Thread(() -> {
            lock.readLock().lock();
            try {
                readerHolds.countDown();
                releaseReader.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.readLock().unlock();
            }
        }, "l63-long-reader");
        longReader.setDaemon(true);
        longReader.start();
        assertTrue("前置：长读者应已持读许可", readerHolds.await(5, TimeUnit.SECONDS));

        EdtDispatch.invokeLaterOverride = (modality, r) -> {
            fakeEdt.execute(r);
            return Unit.INSTANCE;
        };
        AtomicBoolean writeUpgraded = new AtomicBoolean(false);
        Boolean dispatched = fakeBgt.submit(() -> {
            EdtDispatch.invokeLaterAndWaitBounded("l63-write-blocked", 3_000L, () -> {
                try {
                    writeUpgraded.set(lock.writeLock().tryLock(200, TimeUnit.MILLISECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    writeUpgraded.set(false);
                }
                if (writeUpgraded.get()) {
                    lock.writeLock().unlock();
                }
            });
            return true;
        }).get(15, TimeUnit.SECONDS);

        assertTrue("派发本身按期完成：有界等待保证的是「不挂死」，不是「写成功」", dispatched);
        assertFalse(
            "长读者仍在场时写体拿不到写许可——投递形态改了，冻结点不变",
            writeUpgraded.get());

        // 拆掉对立面的长读者：同一条写体立刻成功
        releaseReader.countDown();
        longReader.join(5_000);
        Boolean dispatchedAfterRelease = fakeBgt.submit(() -> {
            EdtDispatch.invokeLaterAndWaitBounded("l63-write-after-release", 3_000L, () -> {
                try {
                    writeUpgraded.set(lock.writeLock().tryLock(1_000, TimeUnit.MILLISECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    writeUpgraded.set(false);
                }
                if (writeUpgraded.get()) {
                    lock.writeLock().unlock();
                }
            });
            return true;
        }).get(15, TimeUnit.SECONDS);
        assertTrue(dispatchedAfterRelease);
        assertTrue("拆掉长读者后写必须成功（这才是真解除）", writeUpgraded.get());
    }
}
