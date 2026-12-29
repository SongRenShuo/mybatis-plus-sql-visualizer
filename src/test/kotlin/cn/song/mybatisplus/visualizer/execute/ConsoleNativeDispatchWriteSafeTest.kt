package cn.song.mybatisplus.visualizer.execute

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.TransactionGuard
import com.intellij.openapi.application.WriteAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import java.io.File

/**
 * T-RegressWriteSafe：`executeOnConsole` 原生执行链派发形态的**写安全回归**用例。
 *
 * ## 守的是什么
 *
 * 2026.12.24 把 `DataSourceSelectorConsole.kt` 原生链的第二跳从
 * `TransactionGuard.submitTransactionLater(console, r)`（243/263 均标 `@Deprecated`）换成
 * `Application.invokeLater(r, ModalityState.nonModal())`。这一改动的正确性完全押在平台契约上：
 *
 * 1. **写安全不丢**：旧入口内部就是 `invokeLaterOnWriteThread(r, ctx?.modality ?: nonModal())`
 *    （243 源码 `TransactionGuardImpl.java:168-171`；263 字节码同形），而
 *    `Application.invokeLaterOnWriteThread(r, modal)` 是 `invokeLater(r, modal, getDisposed())`
 *    的 default 委托（243 `Application.java:84-86`；263 字节码同形）。故当调用点拿不到
 *    `getContextTransaction()`（本仓调用点正是在 `ModalityState.any()` 派发体内，any() 恒
 *    write-unsafe）时，新旧两条路径落到**同一个调用**。
 * 2. **`ModalityState.nonModal()` 恒 write-safe**：`TransactionGuardImpl` 构造期
 *    `myWriteSafeModalities.put(ModalityState.nonModal(), TRUE)`，`wrapLaterInvocation` 对
 *    write-safe 模态走 `runWithWritingAllowed`；`ModalityState.any()` 恒 write-unsafe
 *    （243 `TransactionGuard.assertWriteSafeContext` javadoc 逐字）。
 * 3. **旧入口的 `Disposable` 实参是死参**：243 源码与 263 字节码里
 *    `submitTransactionLater(Disposable, Runnable)` 只对 `parentDisposable` 做非空校验、
 *    之后再未使用 —— 「面板关闭即取消挂起提交」这条语义**在改动之前就没有实现过**，
 *    随旧入口退役不构成行为回退（本类断言 1 用运行期读数、断言 4 用源码锚点各守一侧）。
 *
 * ## 为什么只能这样测
 *
 * 平台写安全断言在单测环境不生效（`areAssertionsEnabled` 依赖 LoadingState + registry，
 * 见 `DocWriteContextTest` 类注释），故这里直接读 `TransactionGuard.isWritingAllowed()` ——
 * 它就是 `wrapLaterInvocation` 里 `runWithWritingAllowed` 改写的那个字段，是**可观测的判据本身**。
 *
 * 平台测试线程本身就是 EDT，投递靠 `UIUtil.dispatchAllInvocationEvents()` 泵（同
 * `DocWriteContextTest.testDeferredWriteDroppedWhenOwnerDisposed` 的既有用法）。
 */
class ConsoleNativeDispatchWriteSafeTest : BasePlatformTestCase() {

    private fun pump(rounds: Int = 4) {
        repeat(rounds) { UIUtil.dispatchAllInvocationEvents() }
    }

    /** 判据正负对照：nonModal 恒 write-safe、any 恒 write-unsafe（同一接口两个读数）。 */
    fun test模态写安全判据_正负对照() {
        val guard = TransactionGuard.getInstance()
        assertTrue(
            "ModalityState.nonModal() 必须恒 write-safe（TransactionGuardImpl 构造期登记）——" +
                "否则 executeOnConsole 新派发形态的整条原生执行链都在 write-unsafe 上下文里跑",
            guard.isWriteSafeModality(ModalityState.nonModal()),
        )
        assertFalse(
            "ModalityState.any() 必须恒 write-unsafe（TransactionGuard.assertWriteSafeContext javadoc）——" +
                "此为对照：判据若两边都返回 true，本条与上一条一起失效",
            guard.isWriteSafeModality(ModalityState.any()),
        )
    }

    /**
     * 核心回归：**外层 `invokeLater(any())` 里再排一次 `invokeLater(nonModal())`，内层必须拿到写许可**。
     *
     * 这正是改后 `DataSourceSelectorConsole.kt:798-812` 的派发形态（外层 any() + 内层 nonModal()）。
     * 内层拿不到写许可 ⇒ `doRunQueryInConsole → chooseStatements → saveAllDocuments` 的文档写
     * 落在 write-unsafe 上下文 ⇒ 真机抛 `Model changes are allowed from write-safe contexts only`。
     */
    fun test外层any派发体内_内层nonModal仍writeSafe() {
        val probe = WriteProbe()
        dispatchNested(probe)
        pump()

        assertNotNull("外层 any() 派发 + 内层 nonModal() 派发都必须被 EDT 队列泵到（未跑到＝投递形态失效）", probe.innerWriteAllowed)
        assertTrue(
            "内层 invokeLater(nonModal()) 必须在 write-safe 上下文里跑（isWritingAllowed=true）——" +
                "false ⇒ 换成 nonModal 的那次改动丢了写安全，或有人把模态改回 any()/省略模态",
            probe.innerWriteAllowed == true,
        )
        assertTrue(
            "write-safe 上下文里写动作必须成功（实际失败：${probe.innerWriteActionError}）",
            probe.innerWriteActionOk,
        )
    }

    /**
     * 嵌套派发必须放在私有方法里：Kotlin 会把 `testXxx` 里的 lambda 编成 `testXxx$lambda$N` 合成方法，
     * JUnit3 扫描「以 test 开头的 public 方法」时会把它当成测试方法判 `Test method isn't public`。
     */
    private fun dispatchNested(probe: WriteProbe) {
        val app = ApplicationManager.getApplication()
        val guard = TransactionGuard.getInstance()
        app.invokeLater({
            app.invokeLater({
                probe.innerWriteAllowed = guard.isWritingAllowed()
                try {
                    // 原生链的最小同构动作：在写动作里改模型（此处用一次空写动作代表 saveAllDocuments）
                    WriteAction.run<RuntimeException> { }
                    probe.innerWriteActionOk = true
                } catch (t: Throwable) {
                    probe.innerWriteActionError = "${t.javaClass.name}: ${t.message}"
                }
            }, ModalityState.nonModal())
        }, ModalityState.any())
    }

    private class WriteProbe {
        var innerWriteAllowed: Boolean? = null
        var innerWriteActionOk = false
        var innerWriteActionError: String? = null
    }

    /**
     * 源码锚点：生产代码里不得再出现 `TransactionGuard…submitTransactionLater(` 的**调用**。
     *
     * 该入口 243/263 均 `@Deprecated`（verifier 记 deprecated usage），且其 `Disposable` 实参在
     * 两个版本的实现里都是死参（243 源码 / 263 字节码），回到它既拿不到「面板关闭即取消」，
     * 又会丢 write-safe 模态的显式声明。注释里允许出现这个词（解释历史），故先剥注释再判。
     */
    fun test生产代码不得再调用submitTransactionLater() {
        val src = File("src/main/java/cn/song/mybatisplus/visualizer/execute/DataSourceSelectorConsoleKt.java")
        assertTrue("找不到被测源码文件：${src.absolutePath}", src.isFile)
        val code = stripComments(src.readText())
        assertFalse(
            "DataSourceSelectorConsole.kt 里仍有 TransactionGuard.submitTransactionLater( 调用" +
                "（已弃用入口，且其 Disposable 实参在 243/263 都是死参）",
            Regex("""submitTransactionLater\s*\(""").containsMatchIn(code),
        )
        assertTrue(
            "原生链第二跳必须显式声明 write-safe 模态（ModalityState.nonModal()）——" +
                "省略模态或退回 any() 都是 write-unsafe",
            Regex("""ModalityState\.nonModal\(\)""").containsMatchIn(code),
        )
    }

    /** 剥掉 `//` 行注释与 `/* */` 块注释（源码锚点判据只认真正的代码）。 */
    private fun stripComments(source: String): String {
        val noBlock = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL).replace(source, "")
        return noBlock.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0) line.substring(0, idx) else line
        }
    }
}
