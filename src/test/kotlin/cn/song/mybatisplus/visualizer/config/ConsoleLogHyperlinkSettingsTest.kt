package cn.song.mybatisplus.visualizer.config

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * P2-1（B）控制台日志行超链接开关的设置侧契约（`logConsoleHyperlinkEnabled`）。
 *
 * 三条：
 *  - **出厂默认关**：`PluginSettings.State()` 默认值必须 false——开启即吃掉平台 Ctrl+点击，
 *    属可感知行为变更（开发计划 §5 D-1）。
 *  - **持久化往返**：显式开启值随 `getState`/`loadState` 往返保持（O-58 同款契约）。
 *  - **设置页四处联动**：控件在 `isModified` / `apply` / `reset` 都挂上（漏挂 isModified → 勾了
 *    点 Apply 不生效；漏挂 reset → 重开设置页勾选回滚，均为本仓历史事故形态）。
 */
class ConsoleLogHyperlinkSettingsTest : BasePlatformTestCase() {

    fun `test出厂默认关`() {
        assertFalse(
            "logConsoleHyperlinkEnabled 出厂默认必须为关（开启后该行 Ctrl+点击改由本插件接管）",
            PluginSettings.State().logConsoleHyperlinkEnabled,
        )
    }

    fun `test持久化往返保持显式开启值`() {
        val settings = PluginSettings.getInstance()
        val snapshot = settings.getState().copy()
        try {
            settings.state.logConsoleHyperlinkEnabled = true
            val saved = settings.getState().copy()          // 模拟落盘快照
            settings.loadState(PluginSettings.State())       // 清成出厂默认（false）
            assertFalse("清空后应为出厂默认 false", settings.state.logConsoleHyperlinkEnabled)
            settings.loadState(saved)                        // 模拟重启重载
            assertTrue("往返后显式开启值应保持 true", settings.state.logConsoleHyperlinkEnabled)
        } finally {
            settings.loadState(snapshot)
        }
    }

    fun `test设置页勾选_检测到变化且apply写回`() {
        val settings = PluginSettings.getInstance()
        val oldEnabled = settings.state.logConsoleHyperlinkEnabled
        try {
            settings.state.logConsoleHyperlinkEnabled = false
            val configurable = AllSectionsConfigurable()
            configurable.createComponent()
            val panel = configurable.panelForTest()

            configurable.reset()
            assertFalse("reset 后表单与配置一致（无变化）", configurable.isModified())
            assertFalse(
                "默认关时复选框应为未勾选（reset 漏挂 → 勾选回滚）",
                panel.logConsoleHyperlinkCheck.isSelected,
            )

            panel.logConsoleHyperlinkCheck.isSelected = true
            assertTrue("仅勾选控制台超链接开关也应检测到变化（漏挂 isModified → Apply 不启用）", configurable.isModified())
            configurable.apply()
            assertTrue("apply 后 state.logConsoleHyperlinkEnabled 应写回 true", settings.state.logConsoleHyperlinkEnabled)

            panel.logConsoleHyperlinkCheck.isSelected = false
            assertTrue("取消勾选同样应检测到变化", configurable.isModified())
            configurable.apply()
            assertFalse("apply 后 state 应回 false", settings.state.logConsoleHyperlinkEnabled)

            configurable.reset()
            assertFalse("reset 后应回到与配置一致（无变化）", configurable.isModified())
        } finally {
            settings.state.logConsoleHyperlinkEnabled = oldEnabled
        }
    }

    fun `test勾选后重开设置页_开关保持勾选_不回滚`() {
        val settings = PluginSettings.getInstance()
        val oldEnabled = settings.state.logConsoleHyperlinkEnabled
        try {
            settings.state.logConsoleHyperlinkEnabled = false
            val first = AllSectionsConfigurable()
            first.createComponent()
            first.reset()
            first.panelForTest().logConsoleHyperlinkCheck.isSelected = true
            first.apply()

            val reopened = AllSectionsConfigurable()
            reopened.createComponent()
            reopened.reset()
            assertTrue(
                "重开设置页后开关应保持勾选（reset 读 state）",
                reopened.panelForTest().logConsoleHyperlinkCheck.isSelected,
            )
            assertFalse("reset 后直接 apply 不应再判为有改动", reopened.isModified())
        } finally {
            settings.state.logConsoleHyperlinkEnabled = oldEnabled
        }
    }
}
