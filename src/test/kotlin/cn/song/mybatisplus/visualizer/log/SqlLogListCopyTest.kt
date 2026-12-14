package cn.song.mybatisplus.visualizer.log

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.UiTextClipboard
import javax.swing.DefaultListModel

/**
 * 日志列表 Ctrl+C 复制纯 SQL（T-M42）：JBList 内置复制链路调 `itemToText(index, element)`
 * （默认返回 cellRenderer 渲染文本 = HTML 源码，用户实测缺陷）——[SqlEntryList] 覆写后
 * 复制输出 `restoredSql + ";"` 纯文本（多选逐条换行拼接、CopyPasteManager 写入由平台
 * 既有链路承担，此处按计划 §4.4 以单条断言 + 拼接语义覆盖）。
 */
class SqlLogListCopyTest : BasePlatformTestCase() {

    /** itemToText 为 protected 钩子——测试经子类公开访问（生产覆写路径不变）。 */
    private class ExposedSqlEntryList : SqlEntryList(DefaultListModel<LogSqlEntry>()) {
        fun textFor(index: Int, element: LogSqlEntry): String = itemToText(index, element)
    }

    private fun entry(restoredSql: String, rawSql: String = restoredSql) =
        LogSqlEntry(rawSql = rawSql, restoredSql = restoredSql, params = emptyList())

    fun testItemToTextReturnsPureSqlWithTerminator() {
        val list = ExposedSqlEntryList()
        val e = entry(restoredSql = "SELECT * FROM t WHERE username = 'admin'")
        val text = list.textFor(0, e)
        assertEquals("应等于还原 SQL + 分号", "SELECT * FROM t WHERE username = 'admin';", text)
        assertFalse("不应含 HTML 片段", text.contains("<html"))
        assertFalse("不应含 span 标签", text.contains("<span"))
        assertFalse("不应含时间戳前缀", text.contains("["))
    }

    fun testItemToTextDoesNotDuplicateExistingSemicolon() {
        val list = ExposedSqlEntryList()
        val e = entry(restoredSql = "SELECT 1;")
        assertEquals("已有分号不重复追加", "SELECT 1;", list.textFor(0, e))
    }

    fun testItemToTextEmptySqlNoTerminator() {
        val list = ExposedSqlEntryList()
        val e = entry(restoredSql = "")
        assertEquals("空 SQL 不追加分号", "", list.textFor(0, e))
    }

    fun testItemToTextMultiSelectionJoinSemantics() {
        // 平台 doCopyToClipboardAction 对选中项逐条调 itemToText 后 StringUtil.join("\n")——
        // 断言各条输出与拼接形态（多选换行拼接链路为平台既有行为）
        val list = ExposedSqlEntryList()
        val first = list.textFor(0, entry(restoredSql = "SELECT * FROM t WHERE id = 1"))
        val second = list.textFor(1, entry(restoredSql = "UPDATE t SET name = 'a' WHERE id = 2"))
        val joined = listOf(first, second).joinToString("\n")
        assertEquals("SELECT * FROM t WHERE id = 1;\nUPDATE t SET name = 'a' WHERE id = 2;", joined)
        assertTrue("拼接后仍为纯文本", !joined.contains("<html"))
    }

    fun testItemToTextUsesRestoredSqlNotRawSql() {
        // 复制内容应为值内联的还原 SQL（与右键「复制」一致），而非含 `?` 的 Preparing 原文
        val list = ExposedSqlEntryList()
        val e = entry(
            restoredSql = "SELECT * FROM t WHERE id = 10",
            rawSql = "SELECT * FROM t WHERE id = ?",
        )
        assertEquals("SELECT * FROM t WHERE id = 10;", list.textFor(0, e))
    }

    // ---------- T-ListPreviewCopy：右键批量复制 + 右键选中收敛 ----------

    fun testBatchCopySql多选拼接与内置CtrlC同构() {
        val entries = listOf(
            entry(restoredSql = "SELECT * FROM t WHERE id = 1"),
            entry(restoredSql = "UPDATE t SET name = 'a' WHERE id = 2"),
        )
        val joined = batchCopySql(entries)
        assertEquals("多条换行拼接、逐条分号收尾", "SELECT * FROM t WHERE id = 1;\nUPDATE t SET name = 'a' WHERE id = 2;", joined)
        assertTrue("拼接后仍为纯文本", !joined.contains("<html"))
    }

    fun testBatchCopySql单条与分号不重复() {
        assertEquals("SELECT 1;", batchCopySql(listOf(entry(restoredSql = "SELECT 1"))))
        assertEquals("已有分号不重复追加", "SELECT 1;", batchCopySql(listOf(entry(restoredSql = "SELECT 1;"))))
        assertEquals("空列表空串", "", batchCopySql(emptyList()))
    }

    fun testResolveContextMenuSelection命中行在多选内保留多选() {
        val kept = resolveContextMenuSelection(intArrayOf(0, 2, 5), hitIndex = 2)
        assertTrue("命中行在集合内应保留原多选（复制项=批量复制）", kept.contentEquals(intArrayOf(0, 2, 5)))
    }

    fun testResolveContextMenuSelection命中行不在集合内收敛为该行() {
        val collapsed = resolveContextMenuSelection(intArrayOf(0, 2, 5), hitIndex = 4)
        assertTrue("命中行不在集合内应收敛为该行（右键=切换操作目标）", collapsed.contentEquals(intArrayOf(4)))
        val single = resolveContextMenuSelection(intArrayOf(1), hitIndex = 1)
        assertTrue("单选右键自身保持单选", single.contentEquals(intArrayOf(1)))
    }

    // ---------- T-CopySqlDisplayMode（FR-0054 方案 A）：新增菜单项「复制 SQL（按显示模式）」 ----------
    //
    // 验收口径见计划 §六：E1 三档产物各不相同且 SINGLE_LINE 档不截断、E2 旧签名逐字节不变、
    // E3 多选逐条分号收尾、E4 Ctrl+C 与旧入口仍逐字节一致。
    // 三条用例刻意走**真实菜单接线**（历史页 buildSqlContextMenu / 日志页 CopySqlByDisplayModeAction）
    // 并落真实剪贴板，而不是只直调 batchCopySql(entries, mode)——这样「把菜单项接回旧 batchCopySql」
    // 与「SINGLE_LINE 档换成 displaySqlForList」两条反向探针都能把用例打红。

    /** 三档共用的样例 SQL（单行、字母小写，三档分别重排：原样 / 主子句换行 / 全展开）。 */
    private val sampleSql = "select id,name from t_user where id = 10 and status = 1 order by id desc"

    /** 历史页右键菜单里的「复制 SQL（按显示模式）」动作（从真实菜单组里取，缺失即接线失败）。 */
    private fun historyCopyByDisplayModeAction(
        panel: HistorySqlLogPanel,
        entries: List<LogSqlEntry>,
    ): HistorySqlLogPanel.CopySqlByDisplayModeAction =
        panel.buildSqlContextMenu(entries.first(), entries)
            .getChildren(null)
            .filterIsInstance<HistorySqlLogPanel.CopySqlByDisplayModeAction>()
            .firstOrNull()
            ?: throw AssertionError("历史页右键菜单缺少「复制 SQL（按显示模式）」动作（T-CopySqlDisplayMode 接线断言失败）")

    /** 触发动作并读回剪贴板（走真实复制链路：动作 → UiTextClipboard → CopyPasteManager）。 */
    private fun performedPayload(action: AnAction): String {
        action.actionPerformed(AnActionEvent.createFromAnAction(action, null, "test", DataContext.EMPTY_CONTEXT))
        return UiTextClipboard.readText() ?: throw AssertionError("复制动作未写入剪贴板")
    }

    fun test复制按显示模式_三档产物各不相同() {
        val entries = listOf(entry(restoredSql = sampleSql))
        val panel = HistorySqlLogPanel(project)
        try {
            val action = historyCopyByDisplayModeAction(panel, entries)
            val single = action.copyText(SqlListDisplayMode.SINGLE_LINE)
            val keyword = action.copyText(SqlListDisplayMode.KEYWORD_WRAP)
            val formatted = action.copyText(SqlListDisplayMode.FORMATTED)

            assertEquals("SINGLE_LINE 档应原样保留全文（只补分号）", sampleSql + ";", single)
            assertNotEquals("SINGLE_LINE 与 KEYWORD_WRAP 产物必须不同（新入口须真的按模式重排）", single, keyword)
            assertNotEquals("KEYWORD_WRAP 与 FORMATTED 产物必须不同", keyword, formatted)
            assertNotEquals("SINGLE_LINE 与 FORMATTED 产物必须不同", single, formatted)

            assertTrue("KEYWORD_WRAP 档应为多行", keyword.contains("\n"))
            assertTrue("KEYWORD_WRAP 档应关键字大写 + 主子句换行", keyword.startsWith("SELECT ") && keyword.contains("\nFROM "))
            assertTrue(
                "FORMATTED 档应比 KEYWORD_WRAP 展开更多行",
                formatted.lines().size > keyword.lines().size,
            )

            // 剪贴板链路（按当前设置档）+ 菜单文案
            val event = AnActionEvent.createFromAnAction(action, null, "test", DataContext.EMPTY_CONTEXT)
            action.update(event)
            assertEquals(
                "菜单文案应取 log.history.copyByDisplayMode",
                MpSqlVisualizerBundle.message("log.history.copyByDisplayMode"),
                event.presentation.text,
            )
        } finally {
            panel.dispose()
        }
    }

    fun test复制按显示模式_单行档等于全文不截断() {
        // 超过摘要长度（160）的长 SQL：displaySqlForList 的 SINGLE_LINE 档会返回「160 字 + …」，
        // 复制出来不可执行——本用例专钉这条坑（误用 displaySqlForList 时恰红）
        val longSql = "select " + (1..40).joinToString(",") { "column_name_$it" } +
            " from t_wide_table where id = 10"
        assertTrue("前提：样例必须超过摘要长度 160", longSql.length > 300)

        val entries = listOf(entry(restoredSql = longSql))
        val panel = HistorySqlLogPanel(project)
        try {
            val action = historyCopyByDisplayModeAction(panel, entries)
            val single = action.copyText(SqlListDisplayMode.SINGLE_LINE)
            assertEquals("SINGLE_LINE 档必须等于全文 + 分号（不得截断）", longSql + ";", single)
            assertFalse("产物不得出现摘要省略号（说明误用了 displaySqlForList）", single.contains("…"))
            assertEquals("长度必须留全（截断会短于原文）", longSql.length + 1, single.length)
            // 剪贴板里的产物同样不得截断
            assertEquals("剪贴板产物不得截断", longSql + ";", performedPayloadUnderMode(action, SqlListDisplayMode.SINGLE_LINE))
        } finally {
            panel.dispose()
        }
    }

    /** 临时切到指定显示模式并触发动作，读回剪贴板产物（用完恢复设置）。 */
    private fun performedPayloadUnderMode(action: AnAction, mode: SqlListDisplayMode): String {
        val state = PluginSettings.getInstance().state
        val saved = state.logListSqlDisplayMode
        try {
            state.logListSqlDisplayMode = mode.name
            return performedPayload(action)
        } finally {
            state.logListSqlDisplayMode = saved
        }
    }

    fun test旧签名产物逐字节不变() {
        val entries = listOf(
            entry(restoredSql = sampleSql),
            entry(restoredSql = "update t_user set name = 'a' where id = 2"),
        )
        val expected = sampleSql + ";\nupdate t_user set name = 'a' where id = 2;"
        assertEquals("旧签名 batchCopySql(entries) 产物必须逐字节不变（A 案：旧入口零变化）", expected, batchCopySql(entries))

        // 且与设置里的显示模式无关——默认档 KEYWORD_WRAP 也不跟随（否则全体用户复制产物突变多行）
        val state = PluginSettings.getInstance().state
        val saved = state.logListSqlDisplayMode
        try {
            for (mode in SqlListDisplayMode.values()) {
                state.logListSqlDisplayMode = mode.name
                assertEquals("显示模式=$mode 时旧入口仍恒原始 SQL", expected, batchCopySql(entries))
            }
        } finally {
            state.logListSqlDisplayMode = saved
        }
    }

    fun test复制按显示模式_多选逐条分号收尾且条数可辨() {
        val entries = listOf(
            entry(restoredSql = "select id,name from t_user where id = 10"),
            entry(restoredSql = "update t_user set name = 'a' where id = 2"),
        )
        val panel = HistorySqlLogPanel(project)
        try {
            val action = historyCopyByDisplayModeAction(panel, entries)
            for (mode in SqlListDisplayMode.values()) {
                val text = action.copyText(mode)
                assertEquals("模式=$mode：两条语句应各带一个分号收尾（条数可辨）", 2, text.count { it == ';' })
                val statements = text.split(";").map { it.trim() }.filter { it.isNotEmpty() }
                assertEquals("模式=$mode：按分号切分应得两条语句", 2, statements.size)
                assertTrue(
                    "模式=$mode：第一条应是 SELECT",
                    statements[0].uppercase().startsWith("SELECT"),
                )
                assertTrue(
                    "模式=$mode：第二条应是 UPDATE",
                    statements[1].uppercase().startsWith("UPDATE"),
                )
            }
            assertTrue(
                "KEYWORD_WRAP 档多选应逐条展开为多行",
                action.copyText(SqlListDisplayMode.KEYWORD_WRAP).lines().size >= 6,
            )
        } finally {
            panel.dispose()
        }
    }

    fun test复制按显示模式_日志页菜单动作跟随当前设置并落剪贴板() {
        val entries = listOf(entry(restoredSql = sampleSql))
        val state = PluginSettings.getInstance().state
        val saved = state.logListSqlDisplayMode
        val panel = SqlLogPanel(project, SqlLogManager(project))
        try {
            state.logListSqlDisplayMode = SqlListDisplayMode.KEYWORD_WRAP.name
            val action = panel.CopySqlByDisplayModeAction(entries)

            val event = AnActionEvent.createFromAnAction(action, null, "test", DataContext.EMPTY_CONTEXT)
            action.update(event)
            assertEquals(
                "菜单文案应取 log.panel.copyByDisplayMode",
                MpSqlVisualizerBundle.message("log.panel.copyByDisplayMode"),
                event.presentation.text,
            )

            val payload = performedPayload(action)
            assertEquals(
                "日志页菜单项产物必须跟随当前显示模式设置",
                batchCopySql(entries, SqlListDisplayMode.KEYWORD_WRAP),
                payload,
            )
            assertNotEquals("且与旧入口产物不同（KEYWORD_WRAP 会重排）", batchCopySql(entries), payload)
        } finally {
            state.logListSqlDisplayMode = saved
            panel.dispose()
        }
    }

    fun testCtrlC与旧右键入口产物仍逐字节一致() {
        val entries = listOf(entry(restoredSql = sampleSql), entry(restoredSql = "select 1"))
        val list = ExposedSqlEntryList()
        val viaCtrlC = entries.mapIndexed { index, e -> list.textFor(index, e) }.joinToString("\n")
        assertEquals(
            "Ctrl+C 多选拼接与旧右键复制产物必须逐字节一致（T-ListPreviewCopy 契约）",
            batchCopySql(entries),
            viaCtrlC,
        )
        assertEquals("Ctrl+C 恒原始 SQL，不跟随显示模式（默认档 KEYWORD_WRAP）", sampleSql + ";\nselect 1;", viaCtrlC)
    }
}
