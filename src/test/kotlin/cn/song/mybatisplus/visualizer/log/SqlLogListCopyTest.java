package cn.song.mybatisplus.visualizer.log;

import cn.song.mybatisplus.visualizer.config.PluginSettings;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import cn.song.mybatisplus.visualizer.util.UiTextClipboard;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

import javax.swing.DefaultListModel;
import java.util.ArrayList;
import java.util.List;

/**
 * 日志列表 Ctrl+C 复制纯 SQL（T-M42）：JBList 内置复制链路调 `itemToText(index, element)`
 * （默认返回 cellRenderer 渲染文本 = HTML 源码，用户实测缺陷）——[SqlEntryList] 覆写后
 * 复制输出 `restoredSql + ";"` 纯文本（多选逐条换行拼接、CopyPasteManager 写入由平台
 * 既有链路承担，此处按计划 §4.4 以单条断言 + 拼接语义覆盖）。
 */
public class SqlLogListCopyTest extends BasePlatformTestCase {

    /** itemToText 为 protected 钩子——测试经子类公开访问（生产覆写路径不变）。 */
    private static class ExposedSqlEntryList extends SqlEntryList {
        public ExposedSqlEntryList() {
            super(new DefaultListModel<LogSqlEntry>());
        }

        public String textFor(int index, LogSqlEntry element) {
            return itemToText(index, element);
        }
    }

    private static LogSqlEntry entry(String restoredSql, String rawSql) {
        return new LogSqlEntry(rawSql, restoredSql, List.<LogSqlParam>of());
    }

    @Test
    public void testItemToTextReturnsPureSqlWithTerminator() throws Exception {
        ExposedSqlEntryList list = new ExposedSqlEntryList();
        LogSqlEntry e = entry("SELECT * FROM t WHERE username = 'admin'", "SELECT * FROM t WHERE username = 'admin'");
        String text = list.textFor(0, e);
        assertEquals("应等于还原 SQL + 分号", "SELECT * FROM t WHERE username = 'admin';", text);
        assertFalse("不应含 HTML 片段", text.contains("<html"));
        assertFalse("不应含 span 标签", text.contains("<span"));
        assertFalse("不应含时间戳前缀", text.contains("["));
    }

    @Test
    public void testItemToTextDoesNotDuplicateExistingSemicolon() throws Exception {
        ExposedSqlEntryList list = new ExposedSqlEntryList();
        LogSqlEntry e = entry("SELECT 1;", "SELECT 1;");
        assertEquals("已有分号不重复追加", "SELECT 1;", list.textFor(0, e));
    }

    @Test
    public void testItemToTextEmptySqlNoTerminator() throws Exception {
        ExposedSqlEntryList list = new ExposedSqlEntryList();
        LogSqlEntry e = entry("", "");
        assertEquals("空 SQL 不追加分号", "", list.textFor(0, e));
    }

    @Test
    public void testItemToTextMultiSelectionJoinSemantics() throws Exception {
        // 平台 doCopyToClipboardAction 对选中项逐条调 itemToText 后 StringUtil.join("\n")——
        // 断言各条输出与拼接形态（多选换行拼接链路为平台既有行为）
        ExposedSqlEntryList list = new ExposedSqlEntryList();
        String first = list.textFor(0, entry("SELECT * FROM t WHERE id = 1", "SELECT * FROM t WHERE id = 1"));
        String second = list.textFor(1, entry("UPDATE t SET name = 'a' WHERE id = 2", "UPDATE t SET name = 'a' WHERE id = 2"));
        String joined = String.join("\n", first, second);
        assertEquals("SELECT * FROM t WHERE id = 1;\nUPDATE t SET name = 'a' WHERE id = 2;", joined);
        assertTrue("拼接后仍为纯文本", !joined.contains("<html"));
    }

    @Test
    public void testItemToTextUsesRestoredSqlNotRawSql() throws Exception {
        // 复制内容应为值内联的还原 SQL（与右键「复制」一致），而非含 `?` 的 Preparing 原文
        ExposedSqlEntryList list = new ExposedSqlEntryList();
        LogSqlEntry e = entry(
            "SELECT * FROM t WHERE id = 10",
            "SELECT * FROM t WHERE id = ?"
        );
        assertEquals("SELECT * FROM t WHERE id = 10;", list.textFor(0, e));
    }

    // ---------- T-ListPreviewCopy：右键批量复制 + 右键选中收敛 ----------

    @Test
    public void testBatchCopySql多选拼接与内置CtrlC同构() throws Exception {
        List<LogSqlEntry> entries = List.of(
            entry("SELECT * FROM t WHERE id = 1", "SELECT * FROM t WHERE id = 1"),
            entry("UPDATE t SET name = 'a' WHERE id = 2", "UPDATE t SET name = 'a' WHERE id = 2"));
        String joined = SqlLogPanelKt.batchCopySql(entries);
        assertEquals("多条换行拼接、逐条分号收尾", "SELECT * FROM t WHERE id = 1;\nUPDATE t SET name = 'a' WHERE id = 2;", joined);
        assertTrue("拼接后仍为纯文本", !joined.contains("<html"));
    }

    @Test
    public void testBatchCopySql单条与分号不重复() throws Exception {
        assertEquals("SELECT 1;", SqlLogPanelKt.batchCopySql(List.of(entry("SELECT 1", "SELECT 1"))));
        assertEquals("已有分号不重复追加", "SELECT 1;", SqlLogPanelKt.batchCopySql(List.of(entry("SELECT 1;", "SELECT 1;"))));
        assertEquals("空列表空串", "", SqlLogPanelKt.batchCopySql(List.of()));
    }

    @Test
    public void testResolveContextMenuSelection命中行在多选内保留多选() throws Exception {
        int[] kept = SqlLogPanelKt.resolveContextMenuSelection(new int[]{0, 2, 5}, 2);
        assertTrue("命中行在集合内应保留原多选（复制项=批量复制）", java.util.Arrays.equals(new int[]{0, 2, 5}, kept));
    }

    @Test
    public void testResolveContextMenuSelection命中行不在集合内收敛为该行() throws Exception {
        int[] collapsed = SqlLogPanelKt.resolveContextMenuSelection(new int[]{0, 2, 5}, 4);
        assertTrue("命中行不在集合内应收敛为该行（右键=切换操作目标）", java.util.Arrays.equals(new int[]{4}, collapsed));
        int[] single = SqlLogPanelKt.resolveContextMenuSelection(new int[]{1}, 1);
        assertTrue("单选右键自身保持单选", java.util.Arrays.equals(new int[]{1}, single));
    }

    // ---------- T-CopySqlDisplayMode（FR-0054 方案 A）：新增菜单项「复制 SQL（按显示模式）」 ----------
    //
    // 验收口径见计划 §六：E1 三档产物各不相同且 SINGLE_LINE 档不截断、E2 旧签名逐字节不变、
    // E3 多选逐条分号收尾、E4 Ctrl+C 与旧入口仍逐字节一致。
    // 三条用例刻意走**真实菜单接线**（历史页 buildSqlContextMenu / 日志页 CopySqlByDisplayModeAction）
    // 并落真实剪贴板，而不是只直调 batchCopySql(entries, mode)——这样「把菜单项接回旧 batchCopySql」
    // 与「SINGLE_LINE 档换成 displaySqlForList」两条反向探针都能把用例打红。

    /** 三档共用的样例 SQL（单行、字母小写，三档分别重排：原样 / 主子句换行 / 全展开）。 */
    private static final String SAMPLE_SQL =
            "select id,name from t_user where id = 10 and status = 1 order by id desc";

    /** 历史页右键菜单里的「复制 SQL（按显示模式）」动作（从真实菜单组里取，缺失即接线失败）。 */
    private HistorySqlLogPanel.CopySqlByDisplayModeAction historyCopyByDisplayModeAction(
            HistorySqlLogPanel panel,
            List<LogSqlEntry> entries) {
        for (AnAction child : panel.buildSqlContextMenu(entries.get(0), entries)
                .getChildren(com.intellij.openapi.actionSystem.ActionManager.getInstance())) {
            if (child instanceof HistorySqlLogPanel.CopySqlByDisplayModeAction) {
                return (HistorySqlLogPanel.CopySqlByDisplayModeAction) child;
            }
        }
        throw new AssertionError("历史页右键菜单缺少「复制 SQL（按显示模式）」动作（T-CopySqlDisplayMode 接线断言失败）");
    }

    /** 触发动作并读回剪贴板（走真实复制链路：动作 → UiTextClipboard → CopyPasteManager）。 */
    private String performedPayload(AnAction action) {
        action.actionPerformed(AnActionEvent.createFromAnAction(action, null, "test", DataContext.EMPTY_CONTEXT));
        String text = UiTextClipboard.readText();
        if (text == null) throw new AssertionError("复制动作未写入剪贴板");
        return text;
    }

    /** 临时切到指定显示模式并触发动作，读回剪贴板产物（用完恢复设置）。 */
    private String performedPayloadUnderMode(AnAction action, SqlListDisplayMode mode) {
        PluginSettings.State state = PluginSettings.getInstance().getState();
        String saved = state.getLogListSqlDisplayMode();
        try {
            state.setLogListSqlDisplayMode(mode.name());
            return performedPayload(action);
        } finally {
            state.setLogListSqlDisplayMode(saved);
        }
    }

    @Test
    public void test复制按显示模式_三档产物各不相同() throws Exception {
        List<LogSqlEntry> entries = List.of(entry(SAMPLE_SQL, SAMPLE_SQL));
        HistorySqlLogPanel panel = new HistorySqlLogPanel(getProject());
        try {
            HistorySqlLogPanel.CopySqlByDisplayModeAction action =
                    historyCopyByDisplayModeAction(panel, entries);
            String single = action.copyText(SqlListDisplayMode.SINGLE_LINE);
            String keyword = action.copyText(SqlListDisplayMode.KEYWORD_WRAP);
            String formatted = action.copyText(SqlListDisplayMode.FORMATTED);

            assertEquals("SINGLE_LINE 档应原样保留全文（只补分号）", SAMPLE_SQL + ";", single);
            assertNotEquals("SINGLE_LINE 与 KEYWORD_WRAP 产物必须不同（新入口须真的按模式重排）", single, keyword);
            assertNotEquals("KEYWORD_WRAP 与 FORMATTED 产物必须不同", keyword, formatted);
            assertNotEquals("SINGLE_LINE 与 FORMATTED 产物必须不同", single, formatted);

            assertTrue("KEYWORD_WRAP 档应为多行", keyword.contains("\n"));
            assertTrue("KEYWORD_WRAP 档应关键字大写 + 主子句换行",
                    keyword.startsWith("SELECT ") && keyword.contains("\nFROM "));
            assertTrue(
                    "FORMATTED 档应比 KEYWORD_WRAP 展开更多行",
                    formatted.split("\n", -1).length > keyword.split("\n", -1).length);

            // 剪贴板链路（按当前设置档）+ 菜单文案
            AnActionEvent event =
                    AnActionEvent.createFromAnAction(action, null, "test", DataContext.EMPTY_CONTEXT);
            action.update(event);
            assertEquals(
                    "菜单文案应取 log.history.copyByDisplayMode",
                    MpSqlVisualizerBundle.message("log.history.copyByDisplayMode"),
                    event.getPresentation().getText());
        } finally {
            panel.dispose();
        }
    }

    @Test
    public void test复制按显示模式_单行档等于全文不截断() throws Exception {
        // 超过摘要长度（160）的长 SQL：displaySqlForList 的 SINGLE_LINE 档会返回「160 字 + …」，
        // 复制出来不可执行——本用例专钉这条坑（误用 displaySqlForList 时恰红）
        StringBuilder cols = new StringBuilder();
        for (int i = 1; i <= 40; i++) {
            if (i > 1) cols.append(',');
            cols.append("column_name_").append(i);
        }
        String longSql = "select " + cols + " from t_wide_table where id = 10";
        assertTrue("前提：样例必须超过摘要长度 160", longSql.length() > 300);

        List<LogSqlEntry> entries = List.of(entry(longSql, longSql));
        HistorySqlLogPanel panel = new HistorySqlLogPanel(getProject());
        try {
            HistorySqlLogPanel.CopySqlByDisplayModeAction action =
                    historyCopyByDisplayModeAction(panel, entries);
            String single = action.copyText(SqlListDisplayMode.SINGLE_LINE);
            assertEquals("SINGLE_LINE 档必须等于全文 + 分号（不得截断）", longSql + ";", single);
            assertFalse("产物不得出现摘要省略号（说明误用了 displaySqlForList）", single.contains("…"));
            assertEquals("长度必须留全（截断会短于原文）", longSql.length() + 1, single.length());
            // 剪贴板里的产物同样不得截断
            assertEquals("剪贴板产物不得截断", longSql + ";",
                    performedPayloadUnderMode(action, SqlListDisplayMode.SINGLE_LINE));
        } finally {
            panel.dispose();
        }
    }

    @Test
    public void test旧签名产物逐字节不变() throws Exception {
        List<LogSqlEntry> entries = List.of(
                entry(SAMPLE_SQL, SAMPLE_SQL),
                entry("update t_user set name = 'a' where id = 2", "update t_user set name = 'a' where id = 2"));
        String expected = SAMPLE_SQL + ";\nupdate t_user set name = 'a' where id = 2;";
        assertEquals("旧签名 batchCopySql(entries) 产物必须逐字节不变（A 案：旧入口零变化）",
                expected, SqlLogPanelKt.batchCopySql(entries));

        // 且与设置里的显示模式无关——默认档 KEYWORD_WRAP 也不跟随（否则全体用户复制产物突变多行）
        PluginSettings.State state = PluginSettings.getInstance().getState();
        String saved = state.getLogListSqlDisplayMode();
        try {
            for (SqlListDisplayMode mode : SqlListDisplayMode.values()) {
                state.setLogListSqlDisplayMode(mode.name());
                assertEquals("显示模式=" + mode + " 时旧入口仍恒原始 SQL",
                        expected, SqlLogPanelKt.batchCopySql(entries));
            }
        } finally {
            state.setLogListSqlDisplayMode(saved);
        }
    }

    @Test
    public void test复制按显示模式_多选逐条分号收尾且条数可辨() throws Exception {
        List<LogSqlEntry> entries = List.of(
                entry("select id,name from t_user where id = 10", "select id,name from t_user where id = 10"),
                entry("update t_user set name = 'a' where id = 2", "update t_user set name = 'a' where id = 2"));
        HistorySqlLogPanel panel = new HistorySqlLogPanel(getProject());
        try {
            HistorySqlLogPanel.CopySqlByDisplayModeAction action =
                    historyCopyByDisplayModeAction(panel, entries);
            for (SqlListDisplayMode mode : SqlListDisplayMode.values()) {
                String text = action.copyText(mode);
                int semicolons = 0;
                for (int i = 0; i < text.length(); i++) {
                    if (text.charAt(i) == ';') semicolons++;
                }
                assertEquals("模式=" + mode + "：两条语句应各带一个分号收尾（条数可辨）", 2, semicolons);
                List<String> statements = new java.util.ArrayList<>();
                for (String piece : text.split(";")) {
                    String trimmed = piece.trim();
                    if (!trimmed.isEmpty()) statements.add(trimmed);
                }
                assertEquals("模式=" + mode + "：按分号切分应得两条语句", 2, statements.size());
                assertTrue(
                        "模式=" + mode + "：第一条应是 SELECT",
                        statements.get(0).toUpperCase().startsWith("SELECT"));
                assertTrue(
                        "模式=" + mode + "：第二条应是 UPDATE",
                        statements.get(1).toUpperCase().startsWith("UPDATE"));
            }
            assertTrue(
                    "KEYWORD_WRAP 档多选应逐条展开为多行",
                    action.copyText(SqlListDisplayMode.KEYWORD_WRAP).split("\n", -1).length >= 6);
        } finally {
            panel.dispose();
        }
    }

    @Test
    public void test复制按显示模式_日志页菜单动作跟随当前设置并落剪贴板() throws Exception {
        List<LogSqlEntry> entries = List.of(entry(SAMPLE_SQL, SAMPLE_SQL));
        PluginSettings.State state = PluginSettings.getInstance().getState();
        String saved = state.getLogListSqlDisplayMode();
        SqlLogPanel panel = new SqlLogPanel(getProject(), new SqlLogManager(getProject()));
        try {
            state.setLogListSqlDisplayMode(SqlListDisplayMode.KEYWORD_WRAP.name());
            AnAction action = panel.new CopySqlByDisplayModeAction(entries);

            AnActionEvent event =
                    AnActionEvent.createFromAnAction(action, null, "test", DataContext.EMPTY_CONTEXT);
            action.update(event);
            assertEquals(
                    "菜单文案应取 log.panel.copyByDisplayMode",
                    MpSqlVisualizerBundle.message("log.panel.copyByDisplayMode"),
                    event.getPresentation().getText());

            String payload = performedPayload(action);
            assertEquals(
                    "日志页菜单项产物必须跟随当前显示模式设置",
                    SqlLogPanelKt.batchCopySql(entries, SqlListDisplayMode.KEYWORD_WRAP),
                    payload);
            assertNotEquals("且与旧入口产物不同（KEYWORD_WRAP 会重排）",
                    SqlLogPanelKt.batchCopySql(entries), payload);
        } finally {
            state.setLogListSqlDisplayMode(saved);
            panel.dispose();
        }
    }

    @Test
    public void testCtrlC与旧右键入口产物仍逐字节一致() throws Exception {
        List<LogSqlEntry> entries = List.of(
                entry(SAMPLE_SQL, SAMPLE_SQL),
                entry("select 1", "select 1"));
        ExposedSqlEntryList list = new ExposedSqlEntryList();
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) joined.append('\n');
            joined.append(list.textFor(i, entries.get(i)));
        }
        String viaCtrlC = joined.toString();
        assertEquals(
                "Ctrl+C 多选拼接与旧右键复制产物必须逐字节一致（T-ListPreviewCopy 契约）",
                SqlLogPanelKt.batchCopySql(entries),
                viaCtrlC);
        assertEquals("Ctrl+C 恒原始 SQL，不跟随显示模式（默认档 KEYWORD_WRAP）",
                SAMPLE_SQL + ";\nselect 1;", viaCtrlC);
    }
}
