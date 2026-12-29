package cn.song.mybatisplus.visualizer.log;

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 「日志转 SQL」tab 面板行为测试（T-M38）。
 *
 * 转换为 EDT 同步纯函数（文本解析，无 PSI/实体查找异步路径）——直测无需轮询；
 * 状态文案断言用 bundle key 解析（语言无关，防中英文环境差异）。
 */
public class LogToSqlPanelTest extends BasePlatformTestCase {

    private LogToSqlPanel panel;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        panel = new LogToSqlPanel(getProject());
    }

    @Override
    protected void tearDown() throws Exception {
        panel.dispose();
        super.tearDown();
    }

    @Test
    public void testConvertSingleStatementReplacesParams() throws Exception {
        panel.setInputForTest(
            "==>  Preparing: SELECT * FROM user WHERE id = ? AND name = ?\n" +
                "==> Parameters: 1(Long), 张三(String)");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("id = 1"));
        assertTrue(result, result.contains("name = '张三'"));
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest());
    }

    @Test
    public void testConvertNullParamRendersNull() throws Exception {
        panel.setInputForTest("Preparing: SELECT * FROM t WHERE a = ?\nParameters: null");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("a = NULL"));
    }

    @Test
    public void testConvertMultipleStatementsGrouped() throws Exception {
        panel.setInputForTest(
            "==>  Preparing: SELECT * FROM a WHERE id = ?\n" +
                "==> Parameters: 1(Long)\n" +
                "==>  Preparing: UPDATE b SET x = ? WHERE id = ?\n" +
                "==> Parameters: 2(String), 3(Long)");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("-- " + MpSqlVisualizerBundle.message("logToSql.status.group", 1)));
        assertTrue(result, result.contains("-- " + MpSqlVisualizerBundle.message("logToSql.status.group", 2)));
        assertTrue(result, result.contains("id = 1"));
        assertTrue(result, result.contains("x = '2'"));
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 2),
            panel.statusForTest());
    }

    @Test
    public void testConvertNoLogLinesShowsError() throws Exception {
        panel.setInputForTest("hello world 业务日志");
        panel.convertForTest();
        assertEquals("", panel.resultTextForTest());
        assertEquals(MpSqlVisualizerBundle.message("logToSql.panel.noEntry"), panel.statusForTest());
    }

    @Test
    public void testConvertBlankInputShowsError() throws Exception {
        panel.setInputForTest("");
        panel.convertForTest();
        assertEquals("", panel.resultTextForTest());
        assertEquals(MpSqlVisualizerBundle.message("logToSql.panel.empty"), panel.statusForTest());
    }

    @Test
    public void testConvertMissingParamsKeepsPlaceholderAndWarns() throws Exception {
        panel.setInputForTest(
            "==>  Preparing: SELECT * FROM t WHERE a = ? AND b = ?\n" +
                "==> Parameters: 1(Long)");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("a = 1"));
        assertTrue(result, result.contains("b = ?"));
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.unresolved", 1),
            panel.statusForTest());
    }

    @Test
    public void testDefaultMultiLineAndToggleToSingleLine() throws Exception {
        panel.setInputForTest("==>  Preparing: SELECT * FROM user WHERE id = ?\n==> Parameters: 1(Long)");
panel.convertForTest();
        String multi = panel.resultTextForTest();
        assertTrue("默认多行格式化", multi.contains("\n"));
        assertTrue(multi, multi.contains("id = 1"));
        // 切换单行 → 重转
        panel.toggleFormatForTest();
        panel.convertForTest();
        String single = panel.resultTextForTest();
        assertTrue("单行形态", !single.contains("\n"));
        assertTrue(single, single.contains("SELECT * FROM user WHERE id = 1;"));
        // 切回多行
        panel.toggleFormatForTest();
        panel.convertForTest();
        assertTrue(panel.resultTextForTest().contains("\n"));
    }

    @Test
    public void testLoadFromEntryRoundTrip() throws Exception {
        LogSqlEntry entry = new LogSqlEntry(
            "SELECT * FROM t WHERE id = ? AND name = ?",
            "SELECT * FROM t WHERE id = 1 AND name = '张三'",
            List.of(new LogSqlParam("1", "Long"), new LogSqlParam("张三", "String")));
        panel.loadFromEntryForTest(entry);
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("id = 1"));
        assertTrue(result, result.contains("name = '张三'"));
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest());
    }

    // ---------- Hibernate 日志格式支持 ----------

    @Test
    public void testConvertHibernateFormatWithParams() throws Exception {
        panel.setInputForTest(
            "Hibernate: select user0_.id as id1_0_0_, user0_.name as name2_0_0_ from users user0_ where user0_.id=?\n" +
                "binding parameter [1] as [BIGINT] - [1]");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        // 默认多行格式化（= 两侧有空格）
        assertTrue(result, result.contains("user0_.id = 1"));
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest());
    }

    @Test
    public void testConvertHibernateFormatNullParam() throws Exception {
        panel.setInputForTest(
            "Hibernate: select * from users where email=?\n" +
                "binding parameter [1] as [VARCHAR] - [null]");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("email = NULL"));
    }

    @Test
    public void testConvertHibernateLogFormattedToMultiline() throws Exception {
        // 验证 Hibernate 日志转换后 SQL 格式化为多行（面板需正确渲染多行输出）
        panel.setInputForTest(
            "Hibernate: select user0_.id as id1_0_0_, user0_.name as name2_0_0_, user0_.email as email3_0_0_ from users user0_ where user0_.id=? and user0_.name=?\n" +
                "binding parameter [1] as [BIGINT] - [42]\n" +
                "binding parameter [2] as [VARCHAR] - [Alice]");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        // SqlFormatter 格式化为多行输出
        assertTrue("应格式化为多行", result.contains("\n"));
        assertTrue(result, result.contains("user0_.id = 42"));
        assertTrue(result, result.contains("user0_.name = 'Alice'"));
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest());
    }

    @Test
    public void testConvertHibernateCommentPrefix() throws Exception {
        panel.setInputForTest(
            "/* load com.example.User */ select user0_.id from users user0_ where user0_.name=?\n" +
                "binding parameter [1] as [VARCHAR] - [Alice]");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("name = 'Alice'"));
    }

    // ---------- JdbcTemplate 日志格式支持（M47） ----------

    @Test
    public void testConvertJdbcTemplateFormatWithParams() throws Exception {
        panel.setInputForTest(
            "Executing prepared SQL statement [SELECT * FROM users WHERE id = ? AND name = ?]\n" +
                "Setting SQL statement parameter value: column index 1, parameter value [42], value class [java.lang.Integer], SQL type unknown\n" +
                "Setting SQL statement parameter value: column index 2, parameter value [Alice], value class [java.lang.String], SQL type unknown");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("id = 42"));
        assertTrue(result, result.contains("name = 'Alice'"));
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
            panel.statusForTest());
    }

    @Test
    public void testConvertJdbcTemplateNullParam() throws Exception {
        panel.setInputForTest(
            "Executing prepared SQL statement [SELECT * FROM users WHERE deleted = ?]\n" +
                "Setting SQL statement parameter value: column index 1, parameter value [null], value class [null], SQL type unknown");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("deleted = NULL"));
    }

    @Test
    public void testConvertMixedMyBatisAndHibernate() throws Exception {
        panel.setInputForTest(
            "==>  Preparing: SELECT * FROM config WHERE key = ?\n" +
                "==> Parameters: timeout(Integer)\n" +
                "Hibernate: select user0_.id from users user0_ where user0_.id=?\n" +
                "binding parameter [1] as [BIGINT] - [42]");
        panel.convertForTest();
        String result = panel.resultTextForTest();
        assertTrue(result, result.contains("KEY = timeout"));
        assertTrue(result, result.contains("user0_.id = 42"));
        assertEquals(
            MpSqlVisualizerBundle.message("logToSql.status.converted", 2),
            panel.statusForTest());
    }

    @Test
    public void testPanelDisposeReleasesEditors() throws Exception {
        panel.dispose();
        panel.dispose();
    }

    @Test
    public void testBundleKeysPresent() throws Exception {
        assertTrue(MpSqlVisualizerBundle.message("log.tab.logToSql").isBlank() == false);
        assertTrue(MpSqlVisualizerBundle.message("logToSql.panel.convert").isBlank() == false);
        assertTrue(MpSqlVisualizerBundle.message("logToSql.panel.copy").isBlank() == false);
        assertTrue(MpSqlVisualizerBundle.message("logToSql.panel.toggleFormat").isBlank() == false);
        assertTrue(MpSqlVisualizerBundle.message("logToSql.sendTo").isBlank() == false);
    }

    /**
     * T-UiNative T-UN-14：空态提示迁编辑器原生 placeholder（EditorEx.setPlaceholder）——
     * 显隐由编辑器随空文档/焦点原生管理，自摆 hintLabel 已删除；
     * 断言两区 placeholder 均接线既有文案键（语义保持：空态有引导文案）。
     */
    @Test
    public void testPlaceholderTextsWiredToBundleKeys() throws Exception {
        assertEquals(
            MpSqlVisualizerBundle.message("log.panel.hint.input"),
            panel.inputPlaceholderForTest());
        assertEquals(
            MpSqlVisualizerBundle.message("log.panel.hint.result"),
            panel.resultPlaceholderForTest());
    }

    // ---------- T-AutoFold F4-c：转换产出后结果区程序性折叠 ----------

    private void withAutoFold(boolean enabled, Runnable block) {
        cn.song.mybatisplus.visualizer.config.PluginSettings.State state =
                cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().getState();
        boolean oldEnabled = state.getAutoFoldEnabled();
        int oldThreshold = state.getAutoFoldFieldThreshold();
        try {
            state.setAutoFoldEnabled(enabled);
            state.setAutoFoldFieldThreshold(3);
            block.run();
        } finally {
            state.setAutoFoldEnabled(oldEnabled);
            state.setAutoFoldFieldThreshold(oldThreshold);
        }
    }

    @Test
    public void test开启自动折叠后转换产出含折叠区域() throws Exception {
        withAutoFold(true, () -> {
            panel.setInputForTest(
                "==>  Preparing: SELECT a1, a2, a3, a4 FROM user WHERE id = ?\n" +
                    "==> Parameters: 1(Long)");
            panel.convertForTest();
            // 结果经 SqlFormatter.format 多行缩进 → 列清单跨多行，达阈值折叠
            long regions = java.util.Arrays.stream(panel.resultEditorForTest().getFoldingModel().getAllFoldRegions())
                .filter(it -> it.getPlaceholderText().startsWith("…"))
                .count();
            assertTrue("转换产出后结果区应有折叠区域", regions > 0);
        });
    }

    // ---------- O-92：从剪贴板读取（粘贴还原低门槛入口，剪贴板按钮先行） ----------

    @Test
    public void test从剪贴板读取_填入输入区并立即转换() throws Exception {
        String logText = "==>  Preparing: SELECT * FROM user WHERE id = ?\n" +
            "==> Parameters: 1(Long)";
        cn.song.mybatisplus.visualizer.util.UiTextClipboard.copy(logText);
        panel.readClipboardForTest();
        assertEquals("剪贴板文本应原样填入输入区", logText, panel.inputTextForTest());
        String result = panel.resultTextForTest();
        assertTrue("填入后应立即转换出 SQL（loadFromEntry 同款填入即转链路）：" + result, result.contains("id = 1"));
    }

    @Test
    public void test从剪贴板读取_空剪贴板轻提示且零写入() throws Exception {
        cn.song.mybatisplus.visualizer.util.UiTextClipboard.copy("   ");
        panel.readClipboardForTest();
        assertEquals(
            "剪贴板空应给状态行轻提示（非红字错误路径）",
            MpSqlVisualizerBundle.message("logToSql.clipboard.empty"),
            panel.statusForTest());
        assertEquals("剪贴板空不得改写输入区", "", panel.inputTextForTest());
        assertEquals("剪贴板空不得改写结果区", "", panel.resultTextForTest());
    }

    // ---------- FR-0066：输入变更后防抖自动转换（提示文案「粘贴后自动还原」的行为兑现） ----------

    /**
     * FR-0066 调度记录器：钉住「(延迟 ms, 动作)」而不钉墙钟——同 {@code SqlLogManagerFlushWindowTest}
     * 的记录器口径（docs/LESSONS.md 2026-11-07 条：延迟化改动必须可注入 + 机制另由专项用例覆盖）。
     */
    private static final class AutoConvertRecorder {
        final List<Long> delays = new ArrayList<>();
        Function0<Unit> pending = null;
        int scheduledCount = 0;
        int cancelCount = 0;

        void install(LogToSqlPanel panel) {
            panel.autoConvertScheduler = (delayMs, action) -> {
                delays.add(delayMs);
                if (action == null) {
                    cancelCount++;
                    pending = null;
                } else {
                    scheduledCount++;
                    pending = action;
                }
                return Unit.INSTANCE;
            };
        }

        /** 模拟防抖到期：跑挂起的那一拍；无挂起返回 false。 */
        boolean fire() {
            Function0<Unit> task = pending;
            if (task == null) return false;
            pending = null;
            task.invoke();
            return true;
        }
    }

    private static final String JDBC_LOG =
        "Executing prepared SQL statement [SELECT * FROM users WHERE id = ? AND name = ?]\n" +
            "Setting SQL statement parameter value: column index 1, parameter value [42], " +
            "value class [java.lang.Integer], SQL type unknown\n" +
            "Setting SQL statement parameter value: column index 2, parameter value [Alice], " +
            "value class [java.lang.String], SQL type unknown";

    private static final String MYBATIS_LOG = "==>  Preparing: SELECT * FROM user WHERE id = ?\n" +
        "==> Parameters: 1(Long)";

    /**
     * FR-0066 主锚（反向验证锚）：反馈现场＝粘贴一段合法日志后「结果区一直为空，必须再点转换按钮」。
     * 修复前监听体只切灰字提示显隐、从不挂转换 → 本用例（粘贴后不点按钮）结果区恒空、恰红。
     */
    @Test
    public void testFR0066粘贴日志后防抖自动转换() throws Exception {
        AutoConvertRecorder recorder = new AutoConvertRecorder();
        recorder.install(panel);
        panel.setInputForTest(JDBC_LOG);
        assertEquals("防抖窗内不得同步转换（先取消再挂新拍）", "", panel.resultTextForTest());
        assertEquals("防抖延迟应取统一常量",
                List.of(LogToSqlPanel.AUTO_CONVERT_DELAY_MS), recorder.delays);
        assertTrue(
                "防抖窗应落在反馈建议的 300-500ms 区间：" + LogToSqlPanel.AUTO_CONVERT_DELAY_MS,
                LogToSqlPanel.AUTO_CONVERT_DELAY_MS >= 300L && LogToSqlPanel.AUTO_CONVERT_DELAY_MS <= 500L);
        assertTrue("粘贴后应挂起一拍自动转换", recorder.fire());
        String result = panel.resultTextForTest();
        assertTrue("粘贴后自动还原出 SQL：" + result, result.contains("id = 42"));
        assertTrue(result, result.contains("name = 'Alice'"));
        assertEquals(
                MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
                panel.statusForTest());
    }

    @Test
    public void testFR0066输入清空取消在途自动转换() throws Exception {
        AutoConvertRecorder recorder = new AutoConvertRecorder();
        recorder.install(panel);
        panel.setInputForTest(MYBATIS_LOG);
        assertEquals("粘贴后应有在途自动转换", 1, recorder.scheduledCount);
        panel.setInputForTest("");
        assertEquals("清空输入应取消在途请求", 1, recorder.cancelCount);
        assertEquals("清空后不得留挂起拍", null, recorder.pending);
        assertTrue("空输入不触发自动转换", !recorder.fire());
        assertEquals("空输入不得写结果区", "", panel.resultTextForTest());
    }

    /**
     * FR-0066：自动拍打在无识别条目的半成品输入上（正在打字/粘贴途中）——不刷红字状态行、
     * 不弹诚实降级横幅；手动点转换按钮的响亮度由既有 {@code testConvertNoLogLinesShowsError} 钉住。
     */
    @Test
    public void testFR0066半成品输入无识别条目时静默不刷红字() throws Exception {
        AutoConvertRecorder recorder = new AutoConvertRecorder();
        recorder.install(panel);
        panel.setInputForTest("hello world 业务日志");
        assertTrue(recorder.fire());
        assertEquals("自动拍不得写结果区", "", panel.resultTextForTest());
        assertEquals("自动拍不得刷红字状态行（状态行保持初始空白）", " ", panel.statusForTest());
        assertTrue("自动拍不得弹降级横幅", !panel.degradationBannerForTest().isVisible());
    }

    /**
     * FR-0066 去重锚：手动点「转换」已按当前输入转过 → 同文本的自动拍跳过。
     * 探针＝只翻格式开关不重转：若自动拍重转一次，结果会变单行。
     */
    @Test
    public void testFR0066手动转换后同一输入不被自动拍重复转换() throws Exception {
        AutoConvertRecorder recorder = new AutoConvertRecorder();
        recorder.install(panel);
        panel.setInputForTest(MYBATIS_LOG);
        panel.convertForTest();
        String multiLine = panel.resultTextForTest();
        assertTrue("默认多行格式化：" + multiLine, multiLine.contains("\n"));
        panel.toggleFormatForTest();
        assertTrue(recorder.fire());
        assertEquals("同一份输入已转过——自动拍不得重转", multiLine, panel.resultTextForTest());
    }

    @Test
    public void testFR0066剪贴板填入与列表发送后自动拍不重复转换() throws Exception {
        AutoConvertRecorder recorder = new AutoConvertRecorder();
        recorder.install(panel);
        cn.song.mybatisplus.visualizer.util.UiTextClipboard.copy(MYBATIS_LOG);
        panel.readClipboardForTest();
        String fromClipboard = panel.resultTextForTest();
        assertTrue(fromClipboard.contains("id = 1"));
        panel.toggleFormatForTest();
        assertTrue(recorder.fire());
        assertEquals("剪贴板填入已转过——自动拍不得重转", fromClipboard, panel.resultTextForTest());

        // 列表「发送到日志转 SQL」同链路（loadFromEntry 填入即转）
        panel.toggleFormatForTest(); // 复原多行
        LogSqlEntry entry = new LogSqlEntry(
                "SELECT * FROM t WHERE id = ?",
                "SELECT * FROM t WHERE id = 7",
                List.of(new LogSqlParam("7", "Long")));
        panel.loadFromEntryForTest(entry);
        String fromEntry = panel.resultTextForTest();
        assertTrue(fromEntry, fromEntry.contains("id = 7"));
        panel.toggleFormatForTest();
        assertTrue(recorder.fire());
        assertEquals("列表发送已转过——自动拍不得重转", fromEntry, panel.resultTextForTest());
    }

    /**
     * FR-0066 机制专项：默认调度器＝真 {@code Alarm}（POOLED_THREAD，parent=面板）——粘贴后确有在途请求，
     * 用平台测试专用 {@code drainRequestsInTest()} 模拟防抖到期（零墙钟等待）。
     */
    @Test
    public void testFR0066默认调度器_真Alarm到点后自动转换() throws Exception {
        // 防抖窗拉长到 60s：1ms 在 Linux 上会在 drainRequestsInTest 之前就被池化线程跑到点，
        // 动作落到 invokeLater 队列里（EDT 正被本用例占着，跑不到）⇒ 结果区为空。
        // drainRequestsInTest 只排空仍在途的请求，延迟取值不影响「到期动作」本身。
        panel.autoConvertDelayMs = 60_000;
        panel.setInputForTest(MYBATIS_LOG);
        com.intellij.util.Alarm alarm = panel.autoConvertAlarmForTest();
        assertTrue("粘贴后 Alarm 应有在途请求", !alarm.isEmpty());
        alarm.drainRequestsInTest();
        String result = panel.resultTextForTest();
        assertTrue("真 Alarm 到点后应自动还原出 SQL：" + result, result.contains("id = 1"));
        assertEquals(
                MpSqlVisualizerBundle.message("logToSql.status.converted", 1),
                panel.statusForTest());
    }

    @Test
    public void testFR0066面板销毁后在途自动转换被摘除() throws Exception {
        AutoConvertRecorder recorder = new AutoConvertRecorder();
        recorder.install(panel);
        panel.setInputForTest(MYBATIS_LOG);
        Function0<Unit> pendingTask = recorder.pending;
        assertTrue(pendingTask != null);
        panel.dispose();
        // 注入缝绕过真实 Alarm 的取消——直接跑掉那拍，销毁守卫必须挡住（销毁后零写入）
        pendingTask.invoke();
        assertEquals("面板销毁后自动拍不得写结果区", "", panel.resultTextForTest());
    }
}
