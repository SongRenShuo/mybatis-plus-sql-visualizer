package cn.song.mybatisplus.visualizer.util

import com.intellij.openapi.application.ModalityState
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * LESSONS L63 的**行为**执行者：后台阻塞读 × EDT 写意图升级是**锁对**，两侧各自的栈都「像在正常干活」。
 *
 * ## 判据（规则原文）
 *
 * ① 索引检索不得在阻塞读动作里跑（读者身份不得跨越「等 EDT」）；
 * ② EDT 不得在写意图上下文里就地升级写锁——写体走**投递 + 有界等待**；
 * ③ 「BGT 等 EDT、EDT 永不反向阻塞」是对偶；**改了投递形态不等于解冻**——只有把「对立面的长读者」
 *    拆掉才真正解除。
 *
 * ## 本类测什么（等价夹具，如实标注）
 *
 * - 死锁对的**互等关系**用 `ReentrantReadWriteLock` 建模：读者持锁 ⟺ 后台阻塞读（`ReferencesSearch`
 *   在 `ReadAction.compute` 里），写者申请 ⟺ EDT 的写意图升级（`prepareWriteFromWriteIntentBlocking`）。
 *   平台 `ReadWriteLockManager` 的语义就是「写要等所有读者释放」，两者在**许可互斥**这一点上同构。
 * - 有界派发一侧用的是**生产件** [EdtDispatch.invokeLaterAndWaitBounded]（`invokeLaterOverride` 是它
 *   自带的测试缝，把回调体扔到一条受控线程上＝模拟 EDT），不是本类另造一套。
 *
 * ## 不覆盖面（别拿本类当「冻结已复现」）
 *
 * - 不覆盖真平台索引检索、`DumbService` smart-mode 同步等待、真实 EDT 事件队列与模态状态；
 * - 不覆盖 `ReferencesSearch` / `PsiSearchHelper` 内部行为，也不复现 2026-11-13 那份 8 帧 dump 的时序；
 * - 「索引检索必须走 `ReadAction.nonBlocking{}.inSmartMode()`」这半边由源码守卫
 *   `convention/SyncRefreshWriteIntentGuardTest` 钉住，本类只钉**锁对的可观察行为**。
 *
 * ## 写法约定
 *
 * 用例体一律拆到私有 `scenario*` 函数里：JUnit3（`TestCase`）会把「名字以 test 开头但不是 public」的
 * 方法当成坏测试方法报 warning，而 Kotlin 为测试方法里的 lambda 生成的合成方法名是
 * `<测试方法名>$lambda$N`——直接用 lambda 写用例体就会撞上这条。
 */
class L63WriteIntentDeadlockPairTest : BasePlatformTestCase() {

    private var savedOverride: ((ModalityState, Runnable) -> Unit)? = null

    /** 受控「EDT」：单线程 daemon 池，避免测试 JVM 因残留线程挂住退出。 */
    private val fakeEdt = Executors.newSingleThreadExecutor { r ->
        Thread(r, "l63-fake-edt").apply { isDaemon = true }
    }

    /** 受控「BGT」：后台侧。 */
    private val fakeBgt = Executors.newSingleThreadExecutor { r ->
        Thread(r, "l63-fake-bgt").apply { isDaemon = true }
    }

    override fun setUp() {
        super.setUp()
        savedOverride = EdtDispatch.invokeLaterOverride
    }

    override fun tearDown() {
        try {
            EdtDispatch.invokeLaterOverride = savedOverride
            fakeEdt.shutdownNow()
            fakeBgt.shutdownNow()
        } finally {
            super.tearDown()
        }
    }

    /**
     * 锁对自证：读者在场 ⇒ 写升级拿不到许可；**拆掉读者** ⇒ 同一写升级立刻成功。
     *
     * 后半段是本条的判别力所在：若写升级只是「慢」而不是「被读者挡住」，拆读者不会让它立刻成功。
     * 这也是「只看 EDT 栈判『插件在 EDT 干了重活』」的反证——卡点不在 EDT 的活有多重，而在对立面的读者。
     */
    fun testReaderHoldingLockBlocksWriteUpgradeAndReleaseUnblocksIt() {
        scenarioReaderBlocksWriteUpgrade()
    }

    /**
     * 纪律②③正例：BGT **不持读者身份**地等 EDT，且等待有界（生产件 [EdtDispatch]）⇒ 双方都推进。
     */
    fun testBoundedDispatchWithoutHoldingReaderLetsBothSidesProgress() {
        scenarioBoundedDispatchProgresses()
    }

    /**
     * 纪律③后半句（本次事故的核心）：**改了投递形态不等于解冻**。
     *
     * 派发本身按期完成（有界等待生效、不挂死），但只要对立面的长读者还在，写体就拿不到写许可；
     * 把长读者拆掉之后，同一条写体立刻拿到许可。
     */
    fun testBoundedWaitAloneDoesNotUnblockWriteWhileLongReaderStillHolds() {
        scenarioBoundedWaitDoesNotUnblockWhileReaderHolds()
    }

    // ------------------------------------------------------------------
    // 场景实现（lambda 都在这里，名字不以 test 开头）
    // ------------------------------------------------------------------

    private fun scenarioReaderBlocksWriteUpgrade() {
        val lock = ReentrantReadWriteLock(true)
        val readerHolds = CountDownLatch(1)
        val releaseReader = CountDownLatch(1)

        // BGT 侧老形态：持阻塞读的同时等 EDT（读者身份跨越等待 —— 纪律①要禁的形态）
        fakeBgt.execute {
            lock.readLock().lock()
            try {
                readerHolds.countDown()
                releaseReader.await(5, TimeUnit.SECONDS)
            } finally {
                lock.readLock().unlock()
            }
        }
        assertTrue("前置：后台侧应已持有读许可", readerHolds.await(5, TimeUnit.SECONDS))

        val upgradedWhileReaderHolds = AtomicBoolean(false)
        fakeEdt.submit {
            upgradedWhileReaderHolds.set(lock.writeLock().tryLock(400, TimeUnit.MILLISECONDS))
            if (upgradedWhileReaderHolds.get()) lock.writeLock().unlock()
        }.get(10, TimeUnit.SECONDS)
        assertFalse(
            "读者在场时写意图升级必须拿不到许可——这就是死锁对的一侧（EDT 等读者、BGT 等 EDT）",
            upgradedWhileReaderHolds.get(),
        )

        // 拆掉长读者：单线程池串行保证 reader 任务先结束，再看写升级
        releaseReader.countDown()
        fakeBgt.submit { }.get(10, TimeUnit.SECONDS)

        val upgradedAfterRelease = lock.writeLock().tryLock(2, TimeUnit.SECONDS)
        try {
            assertTrue(
                "拆掉对立面的长读者后写升级必须立刻成功——卡的来源是读者，不是「EDT 干了重活」",
                upgradedAfterRelease,
            )
        } finally {
            if (upgradedAfterRelease) lock.writeLock().unlock()
        }
    }

    private fun scenarioBoundedDispatchProgresses() {
        val lock = ReentrantReadWriteLock(true)
        EdtDispatch.invokeLaterOverride = { _, r -> fakeEdt.execute(r) }
        val wrote = AtomicBoolean(false)

        val dispatched = fakeBgt.submit<Boolean> {
            EdtDispatch.invokeLaterAndWaitBounded(reason = "l63-write-body", budgetMs = 3_000L) {
                lock.writeLock().lock()
                try {
                    wrote.set(true)
                } finally {
                    lock.writeLock().unlock()
                }
            }
        }.get(15, TimeUnit.SECONDS)

        assertTrue("有界派发应在预算内完成（BGT 等 EDT 不得无界）", dispatched)
        assertTrue("写体必须真的执行（返回 true 不许是空承诺）", wrote.get())
    }

    private fun scenarioBoundedWaitDoesNotUnblockWhileReaderHolds() {
        val lock = ReentrantReadWriteLock(true)
        val readerHolds = CountDownLatch(1)
        val releaseReader = CountDownLatch(1)
        val longReader = Thread({
            lock.readLock().lock()
            try {
                readerHolds.countDown()
                releaseReader.await(10, TimeUnit.SECONDS)
            } finally {
                lock.readLock().unlock()
            }
        }, "l63-long-reader").apply { isDaemon = true; start() }
        assertTrue("前置：长读者应已持读许可", readerHolds.await(5, TimeUnit.SECONDS))

        EdtDispatch.invokeLaterOverride = { _, r -> fakeEdt.execute(r) }
        val writeUpgraded = AtomicBoolean(false)
        val dispatched = fakeBgt.submit<Boolean> {
            EdtDispatch.invokeLaterAndWaitBounded(reason = "l63-write-blocked", budgetMs = 3_000L) {
                writeUpgraded.set(lock.writeLock().tryLock(200, TimeUnit.MILLISECONDS))
                if (writeUpgraded.get()) lock.writeLock().unlock()
            }
        }.get(15, TimeUnit.SECONDS)

        assertTrue("派发本身按期完成：有界等待保证的是「不挂死」，不是「写成功」", dispatched)
        assertFalse(
            "长读者仍在场时写体拿不到写许可——投递形态改了，冻结点不变",
            writeUpgraded.get(),
        )

        // 拆掉对立面的长读者：同一条写体立刻成功
        releaseReader.countDown()
        longReader.join(5_000)
        val dispatchedAfterRelease = fakeBgt.submit<Boolean> {
            EdtDispatch.invokeLaterAndWaitBounded(reason = "l63-write-after-release", budgetMs = 3_000L) {
                writeUpgraded.set(lock.writeLock().tryLock(1_000, TimeUnit.MILLISECONDS))
                if (writeUpgraded.get()) lock.writeLock().unlock()
            }
        }.get(15, TimeUnit.SECONDS)
        assertTrue(dispatchedAfterRelease)
        assertTrue("拆掉长读者后写必须成功（这才是真解除）", writeUpgraded.get())
    }
}
