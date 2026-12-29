package cn.song.mybatisplus.visualizer.log

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * T-LogLaunchIdentity：按启动类筛选的纯函数 + 面板弹窗用例（开发计划 §5.1 用例 19-24）。
 *
 * 分两层：
 *  - 纯函数层（[filterByLaunchClass] / [launchClassFilterOptions] / [launchClassFilterLabels]）直接注入条目断言；
 *  - 面板层经 [SqlLogPanel.buildTypeFilterContentForTest]（headless 下不走 `popup.show`，沿用
 *    SqlLogPanelTypePopupToggleTest 的构建方式）驱动弹窗勾选框，断言 `visibleEntries` 与选项保留行为。
 */
class LogLaunchClassFilterTest : BasePlatformTestCase() {

    private lateinit var manager: SqlLogManager

    override fun setUp() {
        super.setUp()
        manager = SqlLogManager(project)
        // 本类要用多条不同 SQL 做筛选断言，关闭去重避免相同 SQL 被丢弃
        manager.entries.dedupeEnabled = false
    }

    override fun tearDown() {
        manager.dispose()
        super.tearDown()
    }

    private fun waitForEdt() = com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents()

    /** 构造条目：可带启动身份（模块名 / 启动类 FQN）。 */
    private fun entry(
        sql: String,
        mainClass: String? = null,
        module: String? = null,
        ts: Long = 0L,
    ) = LogSqlEntry(
        sql, sql, emptyList(), ts, null, null, SqlSource.UNKNOWN, null, null, 0,
        emptyList(), emptyList(), null, null, 0L, null, null, null, null, null,
        null, null, CaptureProvenance.UNKNOWN, null,
        emptyList(), false, false, null, module, mainClass,
    )

    // ---------- 用例 19：active 为空 → 原样透传（含无身份条目） ----------

    fun test空激活集_原样透传含无身份条目() {
        val entries = listOf(
            entry("SELECT 1", "com.demo.AppA", "mod-a"),
            entry("SELECT 2"), // 控制台桥/旧条目的形态：无启动身份
        )
        assertEquals(entries, SqlLogPanelKt.filterByLaunchClass(entries, emptySet()))
        assertEquals(2, SqlLogPanelKt.filterByLaunchClass(entries, emptySet()).size)
    }

    // ---------- 用例 20：active 非空 → 只留命中，无身份条目被滤掉 ----------

    fun test非空激活集_只保留命中且无身份条目被滤掉() {
        val entries = listOf(
            entry("SELECT 1", "com.demo.AppA", "mod-a"),
            entry("SELECT 2", "com.demo.AppB", "mod-b"),
            entry("SELECT 3"), // 无启动类名：不算命中、直接滤掉（与 filterBySlowOnly 对未知耗时同口径）
        )
        val filtered = SqlLogPanelKt.filterByLaunchClass(entries, setOf("com.demo.AppA"))
        assertEquals(listOf("SELECT 1"), filtered.map { it.restoredSql })
    }

    // ---------- 用例 21：与 filterByType 组合取交集 ----------

    fun test与类型过滤组合取交集() {
        val entries = listOf(
            entry("SELECT 1", "com.demo.AppA", "mod-a"),
            entry("SELECT 2", "com.demo.AppB", "mod-b"),
            entry("UPDATE t SET a = 1", "com.demo.AppA", "mod-a"),
            entry("SELECT 3"), // 无身份
        )
        // 与 refreshList 管线同序：先类型、后启动类
        val filtered = SqlLogPanelKt.filterByLaunchClass(SqlLogPanelKt.filterByType(entries, setOf(StatementType.SELECT)), setOf("com.demo.AppA"))
        assertEquals(listOf("SELECT 1"), filtered.map { it.restoredSql })
    }

    // ---------- 用例 22：面板弹窗从快照出复选框、勾选过滤、全部取消恢复 ----------

    fun test面板弹窗_按快照出勾选框_勾选过滤_全部取消恢复() {
        val panel = SqlLogPanel(project, manager)
        try {
            manager.entries.addEntry(entry("SELECT a", "com.demo.AppA", "mod-a", ts = 100L))
            manager.entries.addEntry(entry("SELECT b", "com.demo.AppB", "mod-b", ts = 200L))
            waitForEdt()
            assertEquals("默认不过滤：两条都在", 2, panel.visibleEntries.size)

            panel.buildTypeFilterContentForTest()
            val boxes = panel.launchFilterCheckBoxesForTest
            assertEquals("快照里 2 个不同启动类 → 2 个勾选框", 2, boxes.size)
            assertEquals(
                "标签取简单类名",
                listOf("AppA", "AppB"),
                boxes.map { it.second.text },
            )
            assertTrue("默认全部未勾选（不勾选 = 不过滤）", boxes.none { it.second.isSelected })

            // 勾选 AppA → 只剩该类的条目
            boxes.first { it.first == "com.demo.AppA" }.second.doClick()
            waitForEdt()
            assertEquals(listOf("SELECT a"), panel.visibleEntries)

            // 全部取消 → 恢复全部
            boxes.forEach { (_, cb) -> if (cb.isSelected) cb.doClick() }
            waitForEdt()
            assertEquals("全部取消后恢复全部", 2, panel.visibleEntries.size)
            assertEquals(emptySet<String>(), panel.launchClassFilterForTest)
        } finally {
            panel.dispose()
        }
    }

    fun test无启动类条目时不出启动类小节() {
        val panel = SqlLogPanel(project, manager)
        try {
            manager.entries.addEntry(entry("SELECT a", ts = 100L)) // 无身份（控制台桥形态）
            waitForEdt()
            panel.buildTypeFilterContentForTest()
            assertTrue("没有任何启动类时整节不渲染", panel.launchFilterCheckBoxesForTest.isEmpty())
        } finally {
            panel.dispose()
        }
    }

    fun test激活后类型按钮tooltip追加启动类标签而文本不变() {
        val panel = SqlLogPanel(project, manager)
        try {
            manager.entries.addEntry(entry("SELECT a", "com.demo.AppA", "mod-a", ts = 100L))
            waitForEdt()
            val textBefore = panel.typeFilterButtonForTest.text
            val tooltipBefore = panel.typeFilterButtonForTest.toolTipText

            panel.launchClassFilterForTest = setOf("com.demo.AppA")
            waitForEdt()

            assertEquals("按钮文本不改（宽度预算锁）", textBefore, panel.typeFilterButtonForTest.text)
            val tooltip = panel.typeFilterButtonForTest.toolTipText
            assertTrue("tooltip 原全文保留", tooltip.startsWith(tooltipBefore))
            assertTrue("tooltip 末尾追加启动类显示标签", tooltip.endsWith("AppA"))

            panel.launchClassFilterForTest = emptySet()
            assertEquals("取消后 tooltip 逐字节回到激活前", tooltipBefore, panel.typeFilterButtonForTest.toolTipText)
        } finally {
            panel.dispose()
        }
    }

    // ---------- 用例 23：同名不同包碰撞 → 标签不重复 ----------

    fun test同名不同包碰撞_两个选项标签不重复() {
        val panel = SqlLogPanel(project, manager)
        try {
            manager.entries.addEntry(entry("SELECT 1", "com.a.JoinApp", "mod-a", ts = 100L))
            manager.entries.addEntry(entry("SELECT 2", "com.b.JoinApp", "mod-b", ts = 200L))
            waitForEdt()
            panel.buildTypeFilterContentForTest()
            val labels = panel.launchFilterCheckBoxesForTest.map { it.second.text }
            assertEquals("两个 FQN → 两个选项", 2, labels.size)
            assertEquals("标签不得重复（否则会把两个类混成一个选项）", labels.size, labels.toSet().size)
            assertEquals("简单名碰撞退化为 模块名#简单名", listOf("mod-a#JoinApp", "mod-b#JoinApp"), labels)
        } finally {
            panel.dispose()
        }
    }

    fun test同名同模块碰撞_标签退化为FQN() {
        val fqns = listOf("com.a.JoinApp", "com.b.JoinApp")
        // 同模块（或模块名缺失无法区分）→ 退化为 FQN，绝不合并
        val sameModule = SqlLogPanelKt.launchClassFilterLabels(fqns, mapOf("com.a.JoinApp" to "mod", "com.b.JoinApp" to "mod"))
        assertEquals("com.a.JoinApp", sameModule["com.a.JoinApp"])
        assertEquals("com.b.JoinApp", sameModule["com.b.JoinApp"])

        // 无模块信息 → 同样退化为 FQN
        val noModule = SqlLogPanelKt.launchClassFilterLabels(fqns, emptyMap())
        assertEquals(fqns.toSet(), noModule.values.toSet())

        // 不碰撞时保持简单名（默认口径）
        val distinct = SqlLogPanelKt.launchClassFilterLabels(listOf("com.a.AppA", "com.b.AppB"), emptyMap())
        assertEquals("AppA", distinct["com.a.AppA"])
        assertEquals("AppB", distinct["com.b.AppB"])
    }

    fun test选项按标签排序且并集含已选值() {
        val entries = listOf(
            entry("SELECT 1", "com.demo.Zeta", "mod"),
            entry("SELECT 2", "com.demo.Alpha", "mod"),
        )
        val options = SqlLogPanelKt.launchClassFilterOptions(entries, setOf("com.gone.OldApp"))
        assertEquals(
            "按显示标签升序；已选值即使快照里没有条目也保留（便于取消）",
            listOf("Alpha", "OldApp", "Zeta"),
            options.map { it.second },
        )
        assertEquals(
            listOf("com.demo.Alpha", "com.gone.OldApp", "com.demo.Zeta"),
            options.map { it.first },
        )
    }

    // ---------- 用例 24：已选值暂时消失仍保留选项可取消 ----------

    fun test已选值暂时消失_选项仍保留且可取消() {
        val panel = SqlLogPanel(project, manager)
        try {
            manager.entries.addEntry(entry("SELECT a", "com.demo.AppA", "mod-a", ts = 100L))
            waitForEdt()
            // 该启动类的条目已不在快照里（缓冲淘汰/应用已停），但筛选仍锁在它上面
            panel.launchClassFilterForTest = setOf("com.demo.GoneApp")
            waitForEdt()
            assertEquals("无条目命中 → 列表为空", 0, panel.visibleEntries.size)

            panel.buildTypeFilterContentForTest()
            val boxes = panel.launchFilterCheckBoxesForTest
            assertEquals("快照里的 AppA + 已选值 GoneApp 都应出选项", 2, boxes.size)
            val gone = boxes.first { it.first == "com.demo.GoneApp" }
            assertTrue("已选值应显示为勾选态", gone.second.isSelected)

            gone.second.doClick() // 取消勾选 → 解除锁定
            waitForEdt()
            assertEquals(emptySet<String>(), panel.launchClassFilterForTest)
            assertEquals("取消后恢复全部条目", listOf("SELECT a"), panel.visibleEntries)
        } finally {
            panel.dispose()
        }
    }
}
