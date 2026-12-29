package cn.song.mybatisplus.visualizer.log

import cn.song.mybatisplus.visualizer.config.PluginSettings
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * T-LogLaunchIdentity：来源位置**之前**的「模块名#启动类名」片段。
 *
 * 覆盖三类判据（计划 §5.1 用例 11-16）：
 *  - 开关门控：默认关时不产出新段（存量形态逐字节不变），打开后才追加；
 *  - 组合顺序：`[模块名#启动类名] [文件.java:行号] [类名#方法名]`（来源前 → 来源 → 来源后）；
 *  - 半信息 / 无身份降级：只有一半显示已知的一半，都没有不占位；
 *  - `metadata()`（「最近执行」弹窗）与渲染器同一口径。
 *
 * 缓存键切换（用例 17）在 [HeaderFragmentCacheTest]、历史页跟随（用例 18）在
 * [HistoryCellRendererTest]，各自钉住「设置改了立即生效」的另两条路径。
 */
class LogLaunchIdentityFragmentTest : BasePlatformTestCase() {

    private fun entry(
        launchModuleName: String? = null,
        launchMainClass: String? = null,
        mapperStatement: String? = null,
        sourceFile: String? = "src/main/java/com/example/mapper/UserMapper.java",
        sourceLine: Int = 41,
    ) = LogSqlEntry(
        "SELECT 1", "SELECT 1", emptyList(), 1_700_000_000_000L, null, null, SqlSource.UNKNOWN,
        null, sourceFile, sourceLine, emptyList(), emptyList(), null, null, 0L, mapperStatement,
        null, null, null, null, null, null, CaptureProvenance.UNKNOWN, null,
        emptyList(), false, false, null, launchModuleName, launchMainClass,
    )

    private fun <T> withShowLaunchIdentity(enabled: Boolean, block: () -> T): T {
        val settings = PluginSettings.getInstance()
        val snapshot = settings.state.copy()
        try {
            settings.state.showLaunchIdentityInLogList = enabled
            return block()
        } finally {
            settings.loadState(snapshot)
        }
    }

    // ---------------- 用例 11：默认关 ----------------

    fun test开关关闭时不产出身份片段() {
        val fragments = withShowLaunchIdentity(false) {
            SqlEntryPresentation.headerSourceFragments(
                entry(launchModuleName = "mybatis-plus-join-demo", launchMainClass = "com.example.JoinDemoApplication"),
            )
        }
        assertEquals("默认关闭时只有来源片段（存量形态与现状逐字节一致）", 1, fragments.size)
        assertEquals("[UserMapper.java:41] ", fragments[0].text)
    }

    // ---------------- 用例 12：两字段齐全 → 顺序 ----------------

    fun test开关打开时身份段在来源段之前() {
        val fragments = withShowLaunchIdentity(true) {
            SqlEntryPresentation.headerSourceFragments(
                entry(launchModuleName = "mybatis-plus-join-demo", launchMainClass = "com.example.JoinDemoApplication"),
            )
        }
        assertEquals("身份段 + 来源段两段", 2, fragments.size)
        assertEquals("[mybatis-plus-join-demo#JoinDemoApplication] ", fragments[0].text)
        assertEquals("[UserMapper.java:41] ", fragments[1].text)
    }

    // ---------------- 用例 13：再加 mapperStatement → 三段顺序 ----------------

    fun test三段顺序为身份段来源段方法名段() {
        val fragments = withShowLaunchIdentity(true) {
            val settings = PluginSettings.getInstance()
            settings.state.showMethodInLogList = true
            SqlEntryPresentation.headerSourceFragments(
                entry(
                    launchModuleName = "mybatis-plus-join-demo",
                    launchMainClass = "com.example.JoinDemoApplication",
                    mapperStatement = "com.example.mapper.UserMapper.selectById",
                ),
            )
        }
        assertEquals("身份 + 来源 + 方法名三段", 3, fragments.size)
        assertEquals("[mybatis-plus-join-demo#JoinDemoApplication] ", fragments[0].text)
        assertEquals("[UserMapper.java:41] ", fragments[1].text)
        assertEquals("[UserMapper#selectById] ", fragments[2].text)
    }

    // ---------------- 用例 14：无身份不占位 ----------------

    fun test无启动身份时不占位() {
        val fragments = withShowLaunchIdentity(true) {
            SqlEntryPresentation.headerSourceFragments(entry())
        }
        assertEquals("控制台桥 / 旧条目没有启动身份，保持原样、不占位", 1, fragments.size)
        assertEquals("[UserMapper.java:41] ", fragments[0].text)
    }

    // ---------------- 用例 15：只有一半信息 ----------------

    fun test仅主类时只显示主类简名() {
        val fragments = withShowLaunchIdentity(true) {
            SqlEntryPresentation.headerSourceFragments(entry(launchMainClass = "com.example.JoinDemoApplication"))
        }
        assertEquals(2, fragments.size)
        assertEquals("[JoinDemoApplication] ", fragments[0].text)
        assertEquals("[UserMapper.java:41] ", fragments[1].text)
    }

    fun test仅模块时只显示模块名() {
        val fragments = withShowLaunchIdentity(true) {
            SqlEntryPresentation.headerSourceFragments(entry(launchModuleName = "mybatis-plus-join-demo"))
        }
        assertEquals(2, fragments.size)
        assertEquals("[mybatis-plus-join-demo] ", fragments[0].text)
        assertEquals("[UserMapper.java:41] ", fragments[1].text)
    }

    // ---------------- 用例 16：metadata() 同序 ----------------

    fun testmetadata口径与渲染器一致() {
        val texts = withShowLaunchIdentity(true) {
            val settings = PluginSettings.getInstance()
            settings.state.showMethodInLogList = true
            SqlEntryPresentation.metadata(
                entry(
                    launchModuleName = "mybatis-plus-join-demo",
                    launchMainClass = "com.example.JoinDemoApplication",
                    mapperStatement = "com.example.mapper.UserMapper.selectById",
                ),
                false,
                false,
                emptyMap(),
            ).map { it.text }
        }
        val identityIdx = texts.indexOf("[mybatis-plus-join-demo#JoinDemoApplication] ")
        val sourceIdx = texts.indexOf("[UserMapper.java:41] ")
        val methodIdx = texts.indexOf("[UserMapper#selectById] ")
        assertTrue("身份片段应在场: $texts", identityIdx >= 0)
        assertTrue("来源片段应在场: $texts", sourceIdx >= 0)
        assertTrue("方法名片段应在场: $texts", methodIdx >= 0)
        assertEquals("身份段必须紧跟来源段之前: $texts", identityIdx + 1, sourceIdx)
        assertEquals("方法名段必须紧跟来源段之后: $texts", sourceIdx + 1, methodIdx)
    }
}
