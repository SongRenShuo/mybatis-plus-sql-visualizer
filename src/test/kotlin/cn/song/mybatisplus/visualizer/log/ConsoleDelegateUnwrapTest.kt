package cn.song.mybatisplus.visualizer.log

import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.HyperlinkInfo
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.actionSystem.AnAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import javax.swing.JComponent

/**
 * T-ConsoleLogCaptureAbsorb P0-2（A）：控制台装饰件解包（[unwrapConsoleDelegate]）与
 * [SqlLogConsoleBridge.attachReplayGuard] 的取编辑器路径。
 *
 * 问题形态：Debug 会话下平台用装饰件包住 ConsoleView（Log Capture 那类装饰件把活转发给内层），
 * 装饰件上的 `getEditor()` 取不到真编辑器 → 重放守卫反射链断链 → 整会话降级停用（平台 rehighlight
 * 重跑 filter 时历史行被当新行重复入库）。修法：按方法名 `getDelegate` 逐层解包到内层控制台再取
 * 编辑器；解包不可得（2026.2 及以下无该方法）/内层取不到编辑器 → 回落原 console。
 *
 * 反向验证（S2，2026-12-28 实跑）：把 `attachReplayGuard` 的 `editorOf(target)` 改回 `editorOf(console)`
 * → `getEditor取自解包后的内层控制台` 必红（读到装饰件的诱饵 stamp 999 而非内层 7）；恢复后全绿。
 */
class ConsoleDelegateUnwrapTest {

    /** 实现平台 ConsoleView 接口的桩控制台（成员清单对齐 243 平台接口），可挂 `getEditor()`。 */
    private open class BaseConsole(private val editorRef: Any?) : JComponent(), ConsoleView {
        override fun addMessageFilter(filter: Filter) {}

        override fun getComponent(): JComponent = this

        override fun getPreferredFocusableComponent(): JComponent = this

        override fun dispose() {}

        override fun print(text: String, contentType: ConsoleViewContentType) {}

        override fun clear() {}

        override fun scrollTo(offset: Int) {}

        override fun attachToProcess(processHandler: ProcessHandler) {}

        override fun setOutputPaused(value: Boolean) {}

        override fun isOutputPaused(): Boolean = false

        override fun hasDeferredOutput(): Boolean = false

        override fun performWhenNoDeferredOutput(runnable: Runnable) {}

        override fun setHelpId(helpId: String) {}

        override fun printHyperlink(hyperlinkText: String, hyperlinkInfo: HyperlinkInfo?) {}

        override fun getContentSize(): Int = 0

        override fun canPause(): Boolean = false

        override fun createConsoleActions(): Array<AnAction> = AnAction.EMPTY_ARRAY

        override fun allowHeavyFilters() {}

        @Suppress("unused")
        fun getEditor(): Any? = editorRef
    }

    /**
     * 带 `getDelegate()` 的装饰件形态（2026.3+ 的装饰控制台；方法名与平台装饰件一致）。
     * 委托用 lambda 而非直接引用：环（自环/互指）与深度链都靠它构造。
     */
    private class DelegateConsole(editorRef: Any?, private val delegateRef: () -> Any?) : BaseConsole(editorRef) {
        @Suppress("unused")
        fun getDelegate(): Any? = delegateRef()
    }

    /** 无 `getDelegate()` 的老形态（2026.2 及以下）。 */
    private class PlainConsole(editorRef: Any?) : BaseConsole(editorRef)

    // ---------- 反射桩：方法名对齐 attachReplayGuard 的反射解析面 ----------

    private class StubDoc(private val stamp: Long, private val text: String) {
        @Suppress("unused")
        fun getModificationStamp(): Long = stamp

        @Suppress("unused")
        fun getCharsSequence(): CharSequence = text
    }

    private class StubEditor(private val doc: StubDoc) {
        @Suppress("unused")
        fun getDocument(): Any = doc
    }

    private fun attachReplayGuard(console: Any): BridgeLineContext {
        val bridge = SqlLogConsoleBridge(SqlLogEntryBuffer())
        val cfg = ParserConfig("Preparing:", "Parameters:", true, 20000)
        val ctx = BridgeLineContext(
            myBatisParser = MyBatisLogParser(
                sqlPrefix = cfg.sqlPrefix,
                paramPrefix = cfg.paramPrefix,
                mixedPrefix = cfg.mixedPrefix,
                maxParseLength = cfg.maxParseLength,
            ),
            hibernateParser = HibernateLogParser(
                sqlPrefix = cfg.hibernateSqlPrefix,
                paramPrefix = cfg.hibernateParamPrefix,
                mixedPrefix = cfg.mixedPrefix,
                maxParseLength = cfg.maxParseLength,
            ),
            jdbcParser = JdbcTemplateLogParser(enabled = cfg.jdbcEnabled, maxParseLength = cfg.maxParseLength),
            configProvider = { cfg },
            hibernateEnabled = cfg.hibernateEnabled,
        )
        bridge.attachReplayGuard(console, ctx)
        return ctx
    }

    // ---------- 解包纯逻辑面 ----------

    @Test
    fun `有getDelegate且内层实现ConsoleView_解包到内层`() {
        val inner = PlainConsole(editorRef = null)
        val outer = DelegateConsole(editorRef = null) { inner }
        assertSame("装饰件必须解包到内层控制台", inner, unwrapConsoleDelegate(outer))
    }

    @Test
    fun `无getDelegate方法_原样返回入参`() {
        val console = PlainConsole(editorRef = null)
        assertSame("2026.2 及以下无 getDelegate：行为与改前一致", console, unwrapConsoleDelegate(console))
        val arbitrary = Any()
        assertSame("任意对象亦原样返回", arbitrary, unwrapConsoleDelegate(arbitrary))
    }

    @Test
    fun `getDelegate返回非ConsoleView对象_不解包`() {
        val outer = DelegateConsole(editorRef = null) { "不是控制台" }
        assertSame("内层不实现 ConsoleView 接口时不继续解包", outer, unwrapConsoleDelegate(outer))
        val nullDelegate = DelegateConsole(editorRef = null) { null }
        assertSame("getDelegate 返回 null 时原样返回", nullDelegate, unwrapConsoleDelegate(nullDelegate))
    }

    @Test
    fun `自环getDelegate不死循环`() {
        var selfRef: Any? = null
        val loop = DelegateConsole(editorRef = null) { selfRef }
        selfRef = loop
        assertSame("自环装饰件必须原样返回且不挂死", loop, unwrapConsoleDelegate(loop))
    }

    @Test
    fun `互指环与深度上限都收敛`() {
        // 互指：a.getDelegate → b，b.getDelegate → a。解到 b 后下一步回到已见的 a → 停在 b
        var aRef: Any? = null
        val b = DelegateConsole(editorRef = null) { aRef }
        val a = DelegateConsole(editorRef = null) { b }
        aRef = a
        assertSame("互指环必须收敛在 b", b, unwrapConsoleDelegate(a))

        // 深度上限：6 层装饰链，默认 maxDepth=4 → 只解 4 步
        val innermost = PlainConsole(editorRef = null)
        var current: Any = innermost
        val chain = ArrayList<Any>()
        chain += innermost
        repeat(6) {
            val prev = current
            current = DelegateConsole(editorRef = null) { prev }
            chain += current
        }
        val top = chain[6]
        assertSame("默认 maxDepth=4：解到第 4 层为止", chain[6 - 4], unwrapConsoleDelegate(top))
        assertSame("maxDepth 可调：1 只解一步", chain[6 - 1], unwrapConsoleDelegate(top, maxDepth = 1))
    }

    // ---------- attachReplayGuard 取编辑器路径（P0-2 的行为面） ----------

    @Test
    fun `getEditor取自解包后的内层控制台`() {
        // 内层控制台带真编辑器（stamp 7）；装饰件带诱饵编辑器（stamp 999）
        val innerEditor = StubEditor(StubDoc(7L, "inner-first\ninner-second"))
        val outerEditor = StubEditor(StubDoc(999L, "decoy-first\ndecoy-second"))
        val inner = PlainConsole(editorRef = innerEditor)
        val outer = DelegateConsole(editorRef = outerEditor) { inner }

        val ctx = attachReplayGuard(outer)
        assertEquals("守卫必须读内层控制台的文档 stamp（读装饰件的 999 即回退成断链）", 7L, ctx.docStampReader?.invoke())
        assertEquals("行 0 读取同样来自内层控制台", "inner-first", ctx.line0Reader?.invoke())
        assertEquals(
            "文档长度读同样来自内层控制台",
            "inner-first\ninner-second".length,
            ctx.docLengthReader?.invoke(),
        )
    }

    @Test
    fun `无getDelegate的老形态行为不变`() {
        val editor = StubEditor(StubDoc(3L, "plain-first"))
        val ctx = attachReplayGuard(PlainConsole(editorRef = editor))
        assertEquals("老形态（2026.2 及以下）照旧从原 console 取编辑器", 3L, ctx.docStampReader?.invoke())
        assertEquals("plain-first", ctx.line0Reader?.invoke())
    }

    @Test
    fun `内层取不到编辑器时回落原console`() {
        // 装饰件有编辑器、内层没有 → 解包后取不到编辑器，回落原 console（守卫不因解包而失效）
        val outerEditor = StubEditor(StubDoc(11L, "outer-first"))
        val inner = PlainConsole(editorRef = null)
        val outer = DelegateConsole(editorRef = outerEditor) { inner }
        val ctx = attachReplayGuard(outer)
        assertEquals("内层无编辑器 → 回落原 console 的编辑器", 11L, ctx.docStampReader?.invoke())
    }
}
