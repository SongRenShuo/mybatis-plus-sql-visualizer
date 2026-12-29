package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue

/**
 * 券01（T-PerfSweep27-01）头部行静态片段条目级缓存守卫。
 *
 * 存在理由：`bindHeaderLine` 每次**可见格重绘**（滚动/选中变化/流式灌入 refresh）都重跑
 * 静态段构建（时间格式化 + 子串切割 + 字符串拼接），两万条流式灌入期反复 repaint 时是
 * 列表渲染链上唯一的每帧重复计算——静态段只依赖条目不可变字段，应按条目缓存一次。
 *
 * 三条判据各防一类假绿：
 *  - 静态段只算一次（计数缝；修复前每次渲染 +1，先红）；
 *  - 动态徽章不被缓存吞（templateCounts 是会话级可变输入，进缓存会吞更新）；
 *  - 设置变更键失效（缓存键含设置值——「显示格式严格跟随设置」红线）。
 *
 * k2j 适配：条目构造经 20 参位置构造器（Java record 无具名默认参），工厂封装同 FocusTabFilterTest 先例。
 * 判据①预热条目改用不同 SQL：k2j 侧头部缓存为 WeakHashMap 侧表（record **值相等**为键，
 * master 是 data class 体属性=实例级），值相等的两个实例共享缓存——预热与新条目值相等时
 * 首算会被预热吃掉（count=0），判据「重复渲染不重算」本身不受影响，预热换条目即恢复原读数。
 */
class HeaderFragmentCacheTest : BasePlatformTestCase() {

    private fun entry(sql: String = "SELECT * FROM user WHERE id = 1") = LogSqlEntry(
        sql,
        "SELECT * FROM user WHERE id = 1",
        emptyList(),
        1_700_000_000_000L,
        1_700_000_000_000L,
        null,
        SqlSource.UNKNOWN,
        33L,
        "src/main/java/UserMapper.java",
        41,
        emptyList(),
        emptyList(),
        null,
        42L,
        null,
        null,
        null,
        3L,
        "MySQL · db@localhost:3306",
    )

    private fun list() = javax.swing.JList<Any>().apply { setSize(600, 400) }

    private fun renderOnce(r: RailCellRendererBase, l: javax.swing.JList<Any>, e: LogSqlEntry, selected: Boolean = false) {
        r.getListCellRendererComponent(l, e, 0, selected, false)
    }

    /** 判据①：同一条目连续 N 次渲染，静态段只计算一次（修复前每次渲染都算，先红）。 */
    fun test同条目重复渲染_静态段只计算一次() {
        val renderer = LogEntryListCellRenderer()
        val l = list()
        // 预热：走通 renderer 首渲染路径（类加载/字体等一次性成本）。
        // k2j 侧缓存按 record 值相等共享，预热条目必须与被测条目**值不同**，否则首算被预热吃掉。
        renderOnce(renderer, l, entry("SELECT 1 AS warmup"))
        SqlEntryPresentation.headerCoreComputeCount = 0
        // 新条目渲染 5 次：第 1 次未命中计算（+1），后 4 次命中缓存（+0）
        val e = entry()
        repeat(5) { renderOnce(renderer, l, e) }
        assertEquals(
            "头部行静态段应按条目缓存（5 次重绘只算 1 次）；=0 说明渲染未走静态段，=N 说明缓存失效回退",
            1,
            SqlEntryPresentation.headerCoreComputeCount,
        )
    }

    /** 判据②：⨉去重/×N 同结构徽章不进缓存——面板快照变化后下一次渲染立即生效。 */
    fun test徽章计数不缓存_快照更新即生效() {
        val renderer = LogEntryListCellRenderer()
        val l = list()
        val e = entry()
        renderer.templateCounts = emptyMap()
        renderer.dedupeCounts = emptyMap()
        renderOnce(renderer, l, e)
        val withoutBadge = renderer.metaTextForTest

        val badgeText = MpSqlVisualizerBundle.message("log.panel.templateBadge", 4)
        renderer.templateCounts = mapOf(e.structureKey to 4)
        renderer.dedupeCounts = mapOf(e.dedupeKey to 2)
        renderOnce(renderer, l, e)
        val withBadge = renderer.metaTextForTest

        assertNotEquals("徽章快照变化后头部行必须更新（缓存不得吞动态徽章）", withoutBadge, withBadge)
        assertTrue("应含同结构徽章「$badgeText」: $withBadge", withBadge.contains(badgeText.trim()))
        assertTrue("应含去重徽章 ⨉2: $withBadge", withBadge.contains("⨉2"))
    }

    /** 判据③：设置变更（键维度）后静态段失效重算——显示格式严格跟随设置。 */
    fun test设置变更后缓存键失效重算() {
        val settings = PluginSettings.getInstance()
        val snapshot = settings.state.copy()
        try {
            val renderer = LogEntryListCellRenderer()
            val l = list()
            val e = entry()
            renderOnce(renderer, l, e)
            SqlEntryPresentation.headerCoreComputeCount = 0

            settings.state.slowQueryThresholdMs = 1L // 33ms 由「正常绿」变「慢红」（颜色档位，文本不变）
            renderOnce(renderer, l, e)
            assertEquals(
                "设置（缓存键维度）变更后静态段必须重算",
                1,
                SqlEntryPresentation.headerCoreComputeCount,
            )
        } finally {
            settings.loadState(snapshot)
        }
    }

    /** 判据④：选中态渲染不另起「一套」缓存——选中/非选中共用同一份非选中态片段（绑定层统一着色）。 */
    fun test选中态与非选中态共用缓存() {
        val renderer = LogEntryListCellRenderer()
        val l = list()
        val e = entry()
        renderOnce(renderer, l, e)
        val unselected = renderer.metaTextForTest
        SqlEntryPresentation.headerCoreComputeCount = 0
        renderOnce(renderer, l, e, selected = true)
        assertEquals(
            "选中态渲染应复用非选中态片段（着色由绑定层 selectedAttributes 覆盖）",
            0,
            SqlEntryPresentation.headerCoreComputeCount,
        )
        assertEquals("选中/非选中的头部行文本内容一致（仅颜色差异，颜色不进 metaTextForTest）", unselected, renderer.metaTextForTest)
    }

    /**
     * 判据⑤（T-LogMethodName）：来源段缓存键含「来源后方法名」开关——切换后必须重算。
     *
     * 断言走文本变化而不是计数缝：来源段与静态段共用 `cachedHeaderKey`，
     * 键缺这一维时开关切换会一直复用旧片段（用户视角＝「设置改了没反应」）。
     *
     * k2j 形态：条目构造走 19 参位置构造器（Java record 无具名默认参），
     * 第 15 位即 `mapperStatement`。
     */
    fun test来源后方法名开关切换后缓存失效重算() {
        val settings = PluginSettings.getInstance()
        val snapshot = settings.state.copy()
        try {
            // 关掉时间戳与耗时，把头部压到最短——避免 600px 列表把末尾方法名段裁掉造成假红
            settings.state.logTimestampEnabled = false
            settings.state.showDurationInLogList = false
            settings.state.showMethodInLogList = false
            val renderer = LogEntryListCellRenderer()
            val l = list()
            val e = LogSqlEntry(
                "SELECT 1",
                "SELECT 1",
                emptyList(),
                1_700_000_000_000L,
                1_700_000_000_000L,
                null,
                SqlSource.UNKNOWN,
                33L,
                "src/main/java/UserMapper.java",
                41,
                emptyList(),
                emptyList(),
                null,
                42L,
                "com.example.mapper.UserMapper.selectById",
                null,
                null,
                3L,
                "MySQL · db@localhost:3306",
            )
            renderOnce(renderer, l, e)
            val off = renderer.metaTextForTest
            assertFalse("关闭态不得含方法名片段: $off", off.contains("UserMapper#selectById"))

            settings.state.showMethodInLogList = true
            renderOnce(renderer, l, e)
            val on = renderer.metaTextForTest
            assertTrue("打开后必须重算并显示方法名片段（缓存键缺这一维就会一直是 $off）: $on", on.contains("[UserMapper#selectById]"))
            assertTrue("来源位置仍在: $on", on.contains("[UserMapper.java:41]"))
        } finally {
            settings.loadState(snapshot)
        }
    }

    /**
     * 判据⑥（T-LogLaunchIdentity）：来源段缓存键含「来源前模块#启动类名」开关——切换后必须重算。
     *
     * 与判据⑤ 同理：来源段与静态段共用 `cachedHeaderKey`，键缺 `launchIdentityInSource`
     * 这一维时开关切换会一直复用旧片段（用户视角＝「设置改了没反应」）。
     *
     * k2j 形态：`launchModuleName` / `launchMainClass` 是 record 尾部追加的两个组件，
     * 只能走 30 参规范构造器（无具名参）。
     */
    fun test来源前启动身份开关切换后缓存失效重算() {
        val settings = PluginSettings.getInstance()
        val snapshot = settings.state.copy()
        try {
            // 关掉时间戳与耗时，把头部压到最短——避免 600px 列表把末尾来源段裁掉造成假红
            settings.state.logTimestampEnabled = false
            settings.state.showDurationInLogList = false
            settings.state.showLaunchIdentityInLogList = false
            val renderer = LogEntryListCellRenderer()
            val l = list()
            val e = LogSqlEntry(
                "SELECT 1",
                "SELECT 1",
                emptyList(),
                1_700_000_000_000L,
                1_700_000_000_000L,
                null,
                SqlSource.UNKNOWN,
                null,
                "src/main/java/UserMapper.java",
                41,
                emptyList(),
                emptyList(),
                null,
                null,
                42L,
                null,
                null,
                null,
                null,
                "MySQL · db@localhost:3306",
                null,
                null,
                CaptureProvenance.UNKNOWN,
                null,
                emptyList(),
                false,
                false,
                null,
                "mybatis-plus-join-demo",
                "com.example.JoinDemoApplication",
            )
            renderOnce(renderer, l, e)
            val off = renderer.metaTextForTest
            assertFalse("关闭态不得含身份片段: $off", off.contains("JoinDemoApplication"))

            settings.state.showLaunchIdentityInLogList = true
            renderOnce(renderer, l, e)
            val on = renderer.metaTextForTest
            assertTrue(
                "打开后必须重算并显示身份片段（缓存键缺这一维就会一直是 $off）: $on",
                on.contains("[mybatis-plus-join-demo#JoinDemoApplication]"),
            )
            assertTrue("来源位置仍在: $on", on.contains("[UserMapper.java:41]"))
        } finally {
            settings.loadState(snapshot)
        }
    }
}
