package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * 「日志转 SQL」tab 面板行为测试（T-M38）。
 *
 * 转换为 EDT 同步纯函数（文本解析，无 PSI/实体查找异步路径）——直测无需轮询；
 * 状态文案断言用 bundle key 解析（语言无关，防中英文环境差异）。
 */
class LogToSqlPanelTest : BasePlatformTestCase() {

    private lateinit var panel: LogToSqlPanel

    override fun setUp() {
        super.setUp()
        panel = LogToSqlPanel(project)
    }

    override fun tearDown() {
        panel.dispose()
        super.tearDown()
    }

    fun testConvertSingleStatementReplacesParams() {
        panel.setInputForTest(
            "==>  Preparing: SELECT * FROM user WHERE id = ? AND name = ?\n" +
                "==> Parameters: 1(Long), 张三(String)",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("id = 1"))
        assertTrue(result, result.contains("name = '张三'"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest(),
        )
    }

    fun testConvertNullParamRendersNull() {
        panel.setInputForTest("Preparing: SELECT * FROM t WHERE a = ?\nParameters: null")
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("a = NULL"))
    }

    fun testConvertMultipleStatementsGrouped() {
        panel.setInputForTest(
            "==>  Preparing: SELECT * FROM a WHERE id = ?\n" +
                "==> Parameters: 1(Long)\n" +
                "==>  Preparing: UPDATE b SET x = ? WHERE id = ?\n" +
                "==> Parameters: 2(String), 3(Long)",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("-- " + MpSqlVisualizerBundle.message("logToSql.status.group", 1)))
        assertTrue(result, result.contains("-- " + MpSqlVisualizerBundle.message("logToSql.status.group", 2)))
        assertTrue(result, result.contains("id = 1"))
        assertTrue(result, result.contains("x = '2'"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 2),
            panel.statusForTest(),
        )
    }

    fun testConvertNoLogLinesShowsError() {
        panel.setInputForTest("hello world 业务日志")
        panel.convertForTest()
        assertEquals("", panel.resultTextForTest())
        assertEquals(MpSqlVisualizerBundle.message("logToSql.panel.noEntry"), panel.statusForTest())
    }

    fun testConvertBlankInputShowsError() {
        panel.setInputForTest("")
        panel.convertForTest()
        assertEquals("", panel.resultTextForTest())
        assertEquals(MpSqlVisualizerBundle.message("logToSql.panel.empty"), panel.statusForTest())
    }

    fun testConvertMissingParamsKeepsPlaceholderAndWarns() {
        panel.setInputForTest(
            "==>  Preparing: SELECT * FROM t WHERE a = ? AND b = ?\n" +
                "==> Parameters: 1(Long)",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("a = 1"))
        assertTrue(result, result.contains("b = ?"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.unresolved", 1),
            panel.statusForTest(),
        )
    }

    fun testDefaultMultiLineAndToggleToSingleLine() {
        panel.setInputForTest("==>  Preparing: SELECT * FROM user WHERE id = ?\n==> Parameters: 1(Long)")
        panel.convertForTest()
        val multi = panel.resultTextForTest()
        assertTrue("默认多行格式化", multi.contains("\n"))
        assertTrue(multi, multi.contains("id = 1"))
        // 切换单行 → 重转
        panel.toggleFormatForTest()
        panel.convertForTest()
        val single = panel.resultTextForTest()
        assertTrue("单行形态", !single.contains("\n"))
        assertTrue(single, single.contains("SELECT * FROM user WHERE id = 1;"))
        // 切回多行
        panel.toggleFormatForTest()
        panel.convertForTest()
        assertTrue(panel.resultTextForTest().contains("\n"))
    }

    fun testLoadFromEntryRoundTrip() {
        val entry = LogSqlEntry(
            rawSql = "SELECT * FROM t WHERE id = ? AND name = ?",
            restoredSql = "SELECT * FROM t WHERE id = 1 AND name = '张三'",
            params = listOf(LogSqlParam("1", "Long"), LogSqlParam("张三", "String")),
        )
        panel.loadFromEntryForTest(entry)
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("id = 1"))
        assertTrue(result, result.contains("name = '张三'"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest(),
        )
    }

    // ---------- Hibernate 日志格式支持 ----------

    fun testConvertHibernateFormatWithParams() {
        panel.setInputForTest(
            "Hibernate: select user0_.id as id1_0_0_, user0_.name as name2_0_0_ from users user0_ where user0_.id=?\n" +
                "binding parameter [1] as [BIGINT] - [1]",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        // 默认多行格式化（= 两侧有空格）
        assertTrue(result, result.contains("user0_.id = 1"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest(),
        )
    }

    fun testConvertHibernateFormatNullParam() {
        panel.setInputForTest(
            "Hibernate: select * from users where email=?\n" +
                "binding parameter [1] as [VARCHAR] - [null]",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("email = NULL"))
    }

    fun testConvertHibernateLogFormattedToMultiline() {
        // 验证 Hibernate 日志转换后 SQL 格式化为多行（面板需正确渲染多行输出）
        panel.setInputForTest(
            "Hibernate: select user0_.id as id1_0_0_, user0_.name as name2_0_0_, user0_.email as email3_0_0_ from users user0_ where user0_.id=? and user0_.name=?\n" +
                "binding parameter [1] as [BIGINT] - [42]\n" +
                "binding parameter [2] as [VARCHAR] - [Alice]",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        // SqlFormatter 格式化为多行输出
        assertTrue("应格式化为多行", result.contains("\n"))
        assertTrue(result, result.contains("user0_.id = 42"))
        assertTrue(result, result.contains("user0_.name = 'Alice'"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest(),
        )
    }

    fun testConvertHibernateCommentPrefix() {
        panel.setInputForTest(
            "/* load com.example.User */ select user0_.id from users user0_ where user0_.name=?\n" +
                "binding parameter [1] as [VARCHAR] - [Alice]",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("name = 'Alice'"))
    }

    // ---------- JdbcTemplate 日志格式支持（M47） ----------

    fun testConvertJdbcTemplateFormatWithParams() {
        panel.setInputForTest(
            "Executing prepared SQL statement [SELECT * FROM users WHERE id = ? AND name = ?]\n" +
                "Setting SQL statement parameter value: column index 1, parameter value [42], value class [java.lang.Integer], SQL type unknown\n" +
                "Setting SQL statement parameter value: column index 2, parameter value [Alice], value class [java.lang.String], SQL type unknown",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("id = 42"))
        assertTrue(result, result.contains("name = 'Alice'"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest(),
        )
    }

    fun testConvertJdbcTemplateNullParam() {
        panel.setInputForTest(
            "Executing prepared SQL statement [SELECT * FROM users WHERE deleted = ?]\n" +
                "Setting SQL statement parameter value: column index 1, parameter value [null], value class [null], SQL type unknown",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("deleted = NULL"))
    }

    fun testConvertMixedMyBatisAndHibernate() {
        panel.setInputForTest(
            "==>  Preparing: SELECT * FROM config WHERE key = ?\n" +
                "==> Parameters: timeout(Integer)\n" +
                "Hibernate: select user0_.id from users user0_ where user0_.id=?\n" +
                "binding parameter [1] as [BIGINT] - [42]",
        )
        panel.convertForTest()
        val result = panel.resultTextForTest()
        assertTrue(result, result.contains("KEY = timeout"))
        assertTrue(result, result.contains("user0_.id = 42"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 2),
            panel.statusForTest(),
        )
    }

    fun testPanelDisposeReleasesEditors() {
        panel.dispose()
        panel.dispose()
    }

    fun testBundleKeysPresent() {
        assertTrue(MpSqlVisualizerBundle.message("log.tab.logToSql").isNotBlank())
        assertTrue(MpSqlVisualizerBundle.message("logToSql.panel.convert").isNotBlank())
        assertTrue(MpSqlVisualizerBundle.message("logToSql.panel.copy").isNotBlank())
        assertTrue(MpSqlVisualizerBundle.message("logToSql.panel.toggleFormat").isNotBlank())
        assertTrue(MpSqlVisualizerBundle.message("logToSql.sendTo").isNotBlank())
    }

    /**
     * T-UiNative T-UN-14：空态提示迁编辑器原生 placeholder（EditorEx.setPlaceholder）——
     * 显隐由编辑器随空文档/焦点原生管理，自摆 hintLabel 已删除；
     * 断言两区 placeholder 均接线既有文案键（语义保持：空态有引导文案）。
     */
    fun testPlaceholderTextsWiredToBundleKeys() {
        assertEquals(
            MpSqlVisualizerBundle.message("log.panel.hint.input"),
            panel.inputPlaceholderForTest(),
        )
        assertEquals(
            MpSqlVisualizerBundle.message("log.panel.hint.result"),
            panel.resultPlaceholderForTest(),
        )
    }

    // ---------- T-AutoFold F4-c：转换产出后结果区程序性折叠 ----------

    private fun withAutoFold(enabled: Boolean, block: () -> Unit) {
        val state = cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().state
        val oldEnabled = state.autoFoldEnabled
        val oldThreshold = state.autoFoldFieldThreshold
        try {
            state.autoFoldEnabled = enabled
            state.autoFoldFieldThreshold = 3
            block()
        } finally {
            state.autoFoldEnabled = oldEnabled
            state.autoFoldFieldThreshold = oldThreshold
        }
    }

    fun test开启自动折叠后转换产出含折叠区域() {
        withAutoFold(enabled = true) {
            panel.setInputForTest(
                "==>  Preparing: SELECT a1, a2, a3, a4 FROM user WHERE id = ?\n" +
                    "==> Parameters: 1(Long)",
            )
            panel.convertForTest()
            // 结果经 SqlFormatter.format 多行缩进 → 列清单跨多行，达阈值折叠
            val regions = panel.resultEditorForTest().foldingModel.allFoldRegions
                .filter { it.placeholderText.startsWith("…") }
            assertTrue("转换产出后结果区应有折叠区域", regions.isNotEmpty())
        }
    }

    // ---------- O-92：从剪贴板读取（粘贴还原低门槛入口，剪贴板按钮先行） ----------

    fun test从剪贴板读取_填入输入区并立即转换() {
        val logText = "==>  Preparing: SELECT * FROM user WHERE id = ?\n" +
            "==> Parameters: 1(Long)"
        cn.song.mybatisplus.visualizer.util.UiTextClipboard.copy(logText)
        panel.readClipboardForTest()
        assertEquals("剪贴板文本应原样填入输入区", logText, panel.inputTextForTest())
        val result = panel.resultTextForTest()
        assertTrue("填入后应立即转换出 SQL（loadFromEntry 同款填入即转链路）：$result", result.contains("id = 1"))
    }

    fun test从剪贴板读取_空剪贴板轻提示且零写入() {
        cn.song.mybatisplus.visualizer.util.UiTextClipboard.copy("   ")
        panel.readClipboardForTest()
        assertEquals(
            "剪贴板空应给状态行轻提示（非红字错误路径）",
            MpSqlVisualizerBundle.message("logToSql.clipboard.empty"),
            panel.statusForTest(),
        )
        assertEquals("剪贴板空不得改写输入区", "", panel.inputTextForTest())
        assertEquals("剪贴板空不得改写结果区", "", panel.resultTextForTest())
    }

    // ---------- FR-0066：输入变更后防抖自动转换（提示文案「粘贴后自动还原」的行为兑现） ----------

    /**
     * FR-0066 调度记录器：钉住「(延迟 ms, 动作)」而不钉墙钟——同 `SqlLogManagerFlushWindowTest`
     * 的记录器口径（docs/LESSONS.md 2026-11-07 条：延迟化改动必须可注入 + 机制另由专项用例覆盖）。
     */
    private class AutoConvertRecorder {
        val delays = ArrayList<Long>()
        var pending: (() -> Unit)? = null
        var scheduledCount = 0
        var cancelCount = 0

        fun install(panel: LogToSqlPanel) {
            panel.autoConvertScheduler = { delayMs, action ->
                delays += delayMs
                if (action == null) {
                    cancelCount++
                    pending = null
                } else {
                    scheduledCount++
                    pending = action
                }
            }
        }

        /** 模拟防抖到期：跑挂起的那一拍；无挂起返回 false。 */
        fun fire(): Boolean {
            val task = pending ?: return false
            pending = null
            task()
            return true
        }
    }

    private val jdbcLog = "Executing prepared SQL statement [SELECT * FROM users WHERE id = ? AND name = ?]\n" +
        "Setting SQL statement parameter value: column index 1, parameter value [42], " +
        "value class [java.lang.Integer], SQL type unknown\n" +
        "Setting SQL statement parameter value: column index 2, parameter value [Alice], " +
        "value class [java.lang.String], SQL type unknown"

    private val myBatisLog = "==>  Preparing: SELECT * FROM user WHERE id = ?\n" +
        "==> Parameters: 1(Long)"

    /**
     * FR-0066 主锚（反向验证锚）：反馈现场＝粘贴一段合法日志后「结果区一直为空，必须再点转换按钮」。
     * 修复前监听体只切灰字提示显隐、从不挂转换 → 本用例（粘贴后不点按钮）结果区恒空、恰红。
     */
    fun testFR0066粘贴日志后防抖自动转换() {
        val recorder = AutoConvertRecorder().also { it.install(panel) }
        panel.setInputForTest(jdbcLog)
        assertEquals("防抖窗内不得同步转换（先取消再挂新拍）", "", panel.resultTextForTest())
        assertEquals("防抖延迟应取统一常量", listOf(LogToSqlPanel.AUTO_CONVERT_DELAY_MS), recorder.delays)
        assertTrue(
            "防抖窗应落在反馈建议的 300-500ms 区间：${LogToSqlPanel.AUTO_CONVERT_DELAY_MS}",
            LogToSqlPanel.AUTO_CONVERT_DELAY_MS in 300L..500L,
        )
        assertTrue("粘贴后应挂起一拍自动转换", recorder.fire())
        val result = panel.resultTextForTest()
        assertTrue("粘贴后自动还原出 SQL：$result", result.contains("id = 42"))
        assertTrue(result, result.contains("name = 'Alice'"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest(),
        )
    }

    fun testFR0066输入清空取消在途自动转换() {
        val recorder = AutoConvertRecorder().also { it.install(panel) }
        panel.setInputForTest(myBatisLog)
        assertEquals("粘贴后应有在途自动转换", 1, recorder.scheduledCount)
        panel.setInputForTest("")
        assertEquals("清空输入应取消在途请求", 1, recorder.cancelCount)
        assertEquals("清空后不得留挂起拍", null, recorder.pending)
        assertTrue("空输入不触发自动转换", !recorder.fire())
        assertEquals("空输入不得写结果区", "", panel.resultTextForTest())
    }

    /**
     * FR-0066：自动拍打在无识别条目的半成品输入上（正在打字/粘贴途中）——不刷红字状态行、
     * 不弹诚实降级横幅；手动点转换按钮的响亮度由既有 [testConvertNoLogLinesShowsError] 钉住。
     */
    fun testFR0066半成品输入无识别条目时静默不刷红字() {
        val recorder = AutoConvertRecorder().also { it.install(panel) }
        panel.setInputForTest("hello world 业务日志")
        assertTrue(recorder.fire())
        assertEquals("自动拍不得写结果区", "", panel.resultTextForTest())
        assertEquals("自动拍不得刷红字状态行（状态行保持初始空白）", " ", panel.statusForTest())
        assertTrue("自动拍不得弹降级横幅", !panel.degradationBannerForTest().isVisible)
    }

    /**
     * FR-0066 去重锚：手动点「转换」已按当前输入转过 → 同文本的自动拍跳过。
     * 探针＝只翻格式开关不重转：若自动拍重转一次，结果会变单行。
     */
    fun testFR0066手动转换后同一输入不被自动拍重复转换() {
        val recorder = AutoConvertRecorder().also { it.install(panel) }
        panel.setInputForTest(myBatisLog)
        panel.convertForTest()
        val multiLine = panel.resultTextForTest()
        assertTrue("默认多行格式化：$multiLine", multiLine.contains("\n"))
        panel.toggleFormatForTest()
        assertTrue(recorder.fire())
        assertEquals("同一份输入已转过——自动拍不得重转", multiLine, panel.resultTextForTest())
    }

    fun testFR0066剪贴板填入与列表发送后自动拍不重复转换() {
        val recorder = AutoConvertRecorder().also { it.install(panel) }
        cn.song.mybatisplus.visualizer.util.UiTextClipboard.copy(myBatisLog)
        panel.readClipboardForTest()
        val fromClipboard = panel.resultTextForTest()
        assertTrue(fromClipboard.contains("id = 1"))
        panel.toggleFormatForTest()
        assertTrue(recorder.fire())
        assertEquals("剪贴板填入已转过——自动拍不得重转", fromClipboard, panel.resultTextForTest())

        // 列表「发送到日志转 SQL」同链路（loadFromEntry 填入即转）
        panel.toggleFormatForTest() // 复原多行
        val entry = LogSqlEntry(
            rawSql = "SELECT * FROM t WHERE id = ?",
            restoredSql = "SELECT * FROM t WHERE id = 7",
            params = listOf(LogSqlParam("7", "Long")),
        )
        panel.loadFromEntryForTest(entry)
        val fromEntry = panel.resultTextForTest()
        assertTrue(fromEntry, fromEntry.contains("id = 7"))
        panel.toggleFormatForTest()
        assertTrue(recorder.fire())
        assertEquals("列表发送已转过——自动拍不得重转", fromEntry, panel.resultTextForTest())
    }

    /**
     * FR-0066 机制专项：默认调度器＝真 `Alarm`（POOLED_THREAD，parent=面板）——粘贴后确有在途请求，
     * 用平台测试专用 `drainRequestsInTest()` 模拟防抖到期（零墙钟等待）。
     */
    fun testFR0066默认调度器_真Alarm到点后自动转换() {
        // 防抖窗拉长到 60s：1ms 在 Linux 上会在 drainRequestsInTest 之前就被池化线程跑到点，
        // 动作落到 invokeLater 队列里（EDT 正被本用例占着，跑不到）⇒ 结果区为空。
        // drainRequestsInTest 只排空仍在途的请求，延迟取值不影响「到期动作」本身。
        panel.autoConvertDelayMs = 60_000
        panel.setInputForTest(myBatisLog)
        val alarm = panel.autoConvertAlarmForTest()
        assertTrue("粘贴后 Alarm 应有在途请求", !alarm.isEmpty)
        alarm.drainRequestsInTest()
        val result = panel.resultTextForTest()
        assertTrue("真 Alarm 到点后应自动还原出 SQL：$result", result.contains("id = 1"))
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest(),
        )
    }

    fun testFR0066面板销毁后在途自动转换被摘除() {
        val recorder = AutoConvertRecorder().also { it.install(panel) }
        panel.setInputForTest(myBatisLog)
        val pendingTask = recorder.pending
        assertTrue(pendingTask != null)
        panel.dispose()
        // 注入缝绕过真实 Alarm 的取消——直接跑掉那拍，销毁守卫必须挡住（销毁后零写入）
        pendingTask!!.invoke()
        assertEquals("面板销毁后自动拍不得写结果区", "", panel.resultTextForTest())
    }

    // ---------- F64（T-PerfSweep18）：删 update 探针——按钮常 enabled、零 EDT 读剪贴板 ----------

    /**
     * 反向验证锚：修复前 update 内 `isEnabled = !UiTextClipboard.readText().isNullOrBlank()`
     * 对空白剪贴板置灰 → 本用例红；修复后 update 只设图标/文案，enabled 维持默认 true，
     * 空剪贴板的轻提示改由点击路径（readFromClipboard）承接（上一用例已覆盖）。
     */
    fun testF64剪贴板按钮常enabled_空剪贴板不置灰() {
        cn.song.mybatisplus.visualizer.util.UiTextClipboard.copy("   ")
        val action = panel.readClipboardActionForTest()
        val event = com.intellij.openapi.actionSystem.AnActionEvent.createFromAnAction(
            action,
            null,
            com.intellij.openapi.actionSystem.ActionPlaces.TOOLBAR,
            com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT,
        )
        action.update(event)
        assertTrue("F64：update 不得探测剪贴板，按钮须常 enabled", event.presentation.isEnabled)
        assertTrue("图标/文案照设（O-92 形态不变）", event.presentation.text.isNotEmpty())
    }
}
