package cn.song.mybatisplus.visualizer.log.agent

import cn.song.mybatisplus.visualizer.log.CaptureProvenance
import cn.song.mybatisplus.visualizer.log.LogSqlEntry
import cn.song.mybatisplus.visualizer.log.LogSqlModelsKt
import cn.song.mybatisplus.visualizer.log.SqlSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * T-LogLaunchIdentity：启动身份纯函数测试（计划 §5.1 用例 1-4 + mergeDuplicateEntry 保留身份）。
 *
 * 纯 JUnit，无平台依赖：只覆盖 [launchIdentityLabel] / [launchMainClassSimpleName] /
 * [cleanLaunchIdentityPart] / [launchIdentityOf] 与 [mergeDuplicateEntry] 的身份补空语义。
 */
class LaunchIdentityTest {

    // ---------- 用例 1：模块与主类都有 → 模块名#简单类名 ----------

    @Test
    fun `模块与主类都有_模块名井号简单类名`() {
        assertEquals(
            "demo#JoinDemoApplication",
            LaunchIdentityKt.launchIdentityLabel("demo", "com.example.JoinDemoApplication"),
        )
    }

    // ---------- 用例 2：只有一半 / 都没有 ----------

    @Test
    fun `只有主类_只显示简单类名`() {
        assertEquals("JoinDemoApplication", LaunchIdentityKt.launchIdentityLabel(null, "com.example.JoinDemoApplication"))
    }

    @Test
    fun `只有模块_只显示模块名`() {
        assertEquals("demo", LaunchIdentityKt.launchIdentityLabel("demo", null))
    }

    @Test
    fun `都没有_返回null不占位`() {
        assertNull(LaunchIdentityKt.launchIdentityLabel(null, null))
        assertNull(LaunchIdentityKt.launchIdentityLabel("", "   "))
    }

    // ---------- 用例 3：内部类 `$` 保留；空串/空白 → null ----------

    @Test
    fun `主类FQN含内部类下划线保留OuterDollarInner`() {
        assertEquals(
            "app#Outer\$Inner",
            LaunchIdentityKt.launchIdentityLabel("app", "com.example.Outer\$Inner"),
        )
    }

    @Test
    fun `简单类名_空串空白与内部类`() {
        assertNull(LaunchIdentityKt.launchMainClassSimpleName(null))
        assertNull(LaunchIdentityKt.launchMainClassSimpleName(""))
        assertNull(LaunchIdentityKt.launchMainClassSimpleName("   "))
        assertEquals("Outer\$Inner", LaunchIdentityKt.launchMainClassSimpleName("com.example.Outer\$Inner"))
        assertEquals("Plain", LaunchIdentityKt.launchMainClassSimpleName("Plain"))
    }

    // ---------- 用例 4：首尾空白清洗；畸形输入不抛 ----------

    @Test
    fun `首尾空白清洗`() {
        assertEquals("demo", LaunchIdentityKt.cleanLaunchIdentityPart("  demo  "))
        assertNull(LaunchIdentityKt.cleanLaunchIdentityPart("   "))
        assertNull(LaunchIdentityKt.cleanLaunchIdentityPart(null))
        // label 层同样清洗
        assertEquals("demo#App", LaunchIdentityKt.launchIdentityLabel(" demo ", "  com.x.App  "))
    }

    @Test
    fun `畸形输入不抛`() {
        // 只有点 / 只有空白点等边界都不得抛，按空段降级
        assertNull(LaunchIdentityKt.launchMainClassSimpleName("."))
        assertEquals("App", LaunchIdentityKt.launchMainClassSimpleName("com..App"))
        // launchIdentityOf 两者皆空 → null；有一半 → 保留
        assertNull(LaunchIdentityKt.launchIdentityOf("  ", "  "))
        val onlyMain = LaunchIdentityKt.launchIdentityOf(null, " com.x.App ")
        assertNotNull(onlyMain)
        assertEquals("com.x.App", onlyMain!!.mainClass)
        assertNull(onlyMain.moduleName)
        val both = LaunchIdentityKt.launchIdentityOf(" m ", " com.x.App ")
        assertEquals(LaunchIdentity("m", "com.x.App"), both)
    }

    // ---------- mergeDuplicateEntry：身份只补空不覆盖 ----------

    private fun entry(
        sql: String,
        launchModuleName: String? = null,
        launchMainClass: String? = null,
    ) = LogSqlEntry(
        sql, sql, emptyList(), System.currentTimeMillis(), null, null,
        SqlSource.UNKNOWN, null, null, 0,
        emptyList(), emptyList(), null, null, 0L, null, null, null, null, null,
        null, null, CaptureProvenance.UNKNOWN, null,
        emptyList(), false, false, null, launchModuleName, launchMainClass,
    )

    @Test
    fun `去重合并_身份只补空不覆盖`() {
        // agent 先到（带身份）+ 控制台后到（无身份）→ 不得降级为空
        val agentFirst = entry("SELECT 1", "demo", "com.x.App")
        val consoleLater = entry("SELECT 1")
        val merged = LogSqlModelsKt.mergeDuplicateEntry(agentFirst, consoleLater)
        assertEquals("demo", merged.launchModuleName)
        assertEquals("com.x.App", merged.launchMainClass)
    }

    @Test
    fun `去重合并_缺失一侧从incoming补上`() {
        // existing 无身份、incoming 有身份 → 补上
        val existing = entry("SELECT 1")
        val incoming = entry("SELECT 1", "demo", "com.x.App")
        val merged = LogSqlModelsKt.mergeDuplicateEntry(existing, incoming)
        assertEquals("demo", merged.launchModuleName)
        assertEquals("com.x.App", merged.launchMainClass)
    }
}
