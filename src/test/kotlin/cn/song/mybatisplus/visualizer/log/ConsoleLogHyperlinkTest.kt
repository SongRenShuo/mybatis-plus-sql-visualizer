package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.testutil.AlreadyDisposedDiagnostics
import cn.song.mybatisplus.visualizer.testutil.SqlLogManagerProjectState
import com.intellij.execution.filters.Filter
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * P2-1（B）控制台日志行超链接（默认关）：EP Filter 的链接产出。
 *
 * 三条判据（对应开发计划 §4 P2-1 验收列）：
 *  - **默认关**：出厂默认 `logConsoleHyperlinkEnabled=false`，`EpLineFilter.applyFilter` 对
 *    MyBatis 行**返回 null**（现有行为逐字不变）。反向验证：把默认值改成 true → 断言一必红；
 *    去掉 `ConsoleLogHyperlink.resultFor` 的开关判断 → 「关态返回 null」必红。
 *  - **开关开**：`Preparing:` / `Parameters:` / `<==` 行返回短范围链接（关键字起点 → 行尾），
 *    非 MyBatis 行仍返回 null。
 *  - **幂等**：同一行连续调用 3 次区间完全一致——平台 `rehighlightHyperlinksAndFoldings()` 会从
 *    第 0 行重跑全部 filter，区间只由行文本与前缀决定，不看调用次数。
 *
 * 与 `SqlConsoleBridgeFilterProviderTest` 的分工：那边钉捕获通道（捕捉态守卫 / epActive 置位 /
 * 条目入 buffer），本类只钉链接通道，且**不依赖捕捉态**（链接是纯行级判定，捕捉关着也照常产出）。
 */
class ConsoleLogHyperlinkTest : BasePlatformTestCase() {

    private lateinit var manager: SqlLogManager

    /** T-TestIsolation：项目服务级共享实例——存初值供 tearDown 复位。 */
    private var serviceState: SqlLogManagerProjectState.Snapshot? = null

    /** 应用级设置（跨类共享）——同样存初值复位。 */
    private var oldHyperlinkEnabled = false

    private val preparingLine =
        "2026-12-28 10:00:00.123 DEBUG c.s.m.UserMapper.selectById - ==>  Preparing: SELECT * FROM t_user WHERE id = ?"
    private val parametersLine =
        "2026-12-28 10:00:00.124 DEBUG c.s.m.UserMapper.selectById - ==> Parameters: 1(Long)"
    private val totalLine =
        "2026-12-28 10:00:00.125 DEBUG c.s.m.UserMapper.selectById - <==      Total: 1"
    private val plainLine =
        "2026-12-28 10:00:00.126  INFO c.s.m.DemoApplication - Started DemoApplication in 1.234 seconds"

    override fun setUp() {
        super.setUp()
        manager = AlreadyDisposedDiagnostics.projectService(project, SqlLogManager::class.java, "setUp.manager")
        serviceState = SqlLogManagerProjectState.capture(manager)
        manager.entries.clear()
        manager.setCapturingForTest(false)
        SqlCaptureGate.epActive = false
        oldHyperlinkEnabled = PluginSettings.getInstance().state.logConsoleHyperlinkEnabled
    }

    override fun tearDown() {
        PluginSettings.getInstance().state.logConsoleHyperlinkEnabled = oldHyperlinkEnabled
        SqlCaptureGate.epActive = false
        manager.setCapturingForTest(false)
        manager.entries.clear()
        SqlLogManagerProjectState.restore(serviceState)
        super.tearDown()
    }

    private fun newFilter(): Filter = SqlConsoleBridgeFilterProvider().getDefaultFilters(project).single()

    private fun withHyperlinkEnabled(enabled: Boolean, body: () -> Unit) {
        PluginSettings.getInstance().state.logConsoleHyperlinkEnabled = enabled
        body()
    }

    // ------------------------------------------------------------------
    // 判据一：默认关 → applyFilter 返回 null
    // ------------------------------------------------------------------

    fun test默认关_EP通道不产超链接() {
        // 出厂默认必须是关（反向验证：把默认值改成 true → 本断言必红）
        assertFalse(
            "新开关 logConsoleHyperlinkEnabled 出厂默认必须为关（吃掉平台 Ctrl+点击属可感知行为变更）",
            PluginSettings.State().logConsoleHyperlinkEnabled,
        )
        val filter = newFilter()
        withHyperlinkEnabled(false) {
            // 反向验证：去掉 resultFor 的开关判断 → 本断言必红
            assertNull(
                "开关关时 Preparing 行必须返回 null（现有行为逐字不变）",
                filter.applyFilter(preparingLine, preparingLine.length),
            )
            assertNull(
                "开关关时 Parameters 行必须返回 null",
                filter.applyFilter(parametersLine, parametersLine.length),
            )
            assertNull(
                "开关关时 <== 结果行必须返回 null",
                filter.applyFilter(totalLine, totalLine.length),
            )
        }
    }

    // ------------------------------------------------------------------
    // 判据二：开关开 → 三类 MyBatis 行出短区间，非 MyBatis 行仍 null
    // ------------------------------------------------------------------

    fun test开关开_MyBatis三类行返回短区间() {
        val filter = newFilter()
        withHyperlinkEnabled(true) {
            val preparing = linkItem(filter, preparingLine)
            assertNotNull("Preparing 行应产出链接", preparing)
            assertEquals(
                "起点应为 Preparing: 关键字位置（短区间，不覆盖行首日志前缀）",
                preparingLine.indexOf("Preparing:"),
                preparing!!.highlightStartOffset,
            )
            assertEquals("终点应为行尾", preparingLine.length, preparing.highlightEndOffset)
            assertNotNull("应带 HyperlinkInfo（点击行为载体）", preparing.hyperlinkInfo)

            val params = linkItem(filter, parametersLine)
            assertNotNull("Parameters 行应产出链接", params)
            assertEquals(parametersLine.indexOf("Parameters:"), params!!.highlightStartOffset)
            assertEquals(parametersLine.length, params.highlightEndOffset)

            val total = linkItem(filter, totalLine)
            assertNotNull("<== 结果行应产出链接", total)
            assertEquals(totalLine.indexOf("<=="), total!!.highlightStartOffset)
            assertEquals(totalLine.length, total.highlightEndOffset)
        }
    }

    fun test开关开_非MyBatis行返回null() {
        val filter = newFilter()
        withHyperlinkEnabled(true) {
            assertNull("业务日志行不得出链接", filter.applyFilter(plainLine, plainLine.length))
            assertNull("空行不得出链接", filter.applyFilter("", 0))
            assertNull("纯前缀无内容的行不得出链接", filter.applyFilter("==>  Preparing:", 15))
        }
    }

    // ------------------------------------------------------------------
    // 判据三：幂等（rehighlight 重跑 filter 区间不变）
    // ------------------------------------------------------------------

    fun test同一行连续调用三次区间一致() {
        val filter = newFilter()
        withHyperlinkEnabled(true) {
            val state = PluginSettings.getInstance().state
            for (line in listOf(preparingLine, parametersLine, totalLine)) {
                val ranges = (1..3).map { idx ->
                    val item = linkItem(filter, line)
                    assertNotNull("第 $idx 次调用应产出链接：$line", item)
                    item!!.highlightStartOffset to item.highlightEndOffset
                }
                assertEquals("同一行连续 3 次调用区间必须一致（幂等）：$line", 1, ranges.distinct().size)
                assertEquals(
                    "区间应为 关键字起点→行尾",
                    ConsoleLogHyperlink.linkStart(line, state.logSqlPrefix, state.logParamPrefix, state.logMixedPrefix)!!
                        to line.length,
                    ranges[0],
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // 纯函数边界（前缀配置口径与解析器同源）
    // ------------------------------------------------------------------

    fun test严格模式_只认行首精确前缀() {
        assertNull(
            "mixedPrefix=false 时带日志框架前缀的行不得出链接（与解析器同口径）",
            ConsoleLogHyperlink.linkStart(preparingLine, "Preparing:", "Parameters:", false),
        )
        assertEquals(
            "mixedPrefix=false 时行首前缀起点为 0",
            0,
            ConsoleLogHyperlink.linkStart("Preparing: SELECT 1", "Preparing:", "Parameters:", false),
        )
    }

    fun test自定义前缀_链接起点随设置走() {
        val line = "==>  MY-SQL: SELECT 1"
        assertEquals(
            "自定义 SQL 前缀应定位到该前缀处",
            line.indexOf("MY-SQL:"),
            ConsoleLogHyperlink.linkStart(line, "MY-SQL:", "MY-PARAM:", true),
        )
    }

    fun test只有Preparing行带SQL文本() {
        assertEquals(
            "Preparing 行应取出 SQL 正文",
            "SELECT * FROM t_user WHERE id = ?",
            ConsoleLogHyperlink.sqlTextOf(preparingLine, "Preparing:", true),
        )
        assertNull(
            "Parameters 行自身不带 SQL（点击只给轻提示，不猜上一条语句）",
            ConsoleLogHyperlink.sqlTextOf(parametersLine, "Preparing:", true),
        )
        assertNull("结果行不带 SQL", ConsoleLogHyperlink.sqlTextOf(totalLine, "Preparing:", true))
    }

    fun test捕捉态开与关_链接区间完全一致() {
        // 幂等的另一半：捕捉态开/关不影响链接区间（链接通道与捕获通道互不依赖）
        val filter = newFilter()
        withHyperlinkEnabled(true) {
            val offCapture = linkItem(filter, preparingLine)
            manager.setCapturingForTest(true)
            val onCapture = linkItem(filter, preparingLine)
            assertTrue("捕捉态变化不得改变链接产出", offCapture != null && onCapture != null)
            assertEquals(offCapture!!.highlightStartOffset, onCapture!!.highlightStartOffset)
            assertEquals(offCapture.highlightEndOffset, onCapture.highlightEndOffset)
        }
    }

    /**
     * 取该行产出的**唯一**链接条目。走 `resultItems`（243→263 稳定且未标废弃）而不是 `Result`
     * 上的 `highlightStartOffset` / `highlightEndOffset` / `hyperlinkInfo` 单条快捷 getter——
     * 后者在 263 已标 `@Deprecated`，新代码不得引入废弃 API（T-UsageViolations 零容忍）。
     */
    private fun linkItem(filter: Filter, line: String): Filter.ResultItem? =
        filter.applyFilter(line, line.length)?.resultItems?.singleOrNull()
}
