package cn.song.mybatisplus.visualizer.config

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * T-CallSitePreview T5（车道 C）：调用处上一层预览 SQL 图标开关的接线测试。
 *
 * 覆盖面（照 [EditorShowWhitespacesSettingBindingTest] 形态，三类历史事故各一条）：
 *  - **出厂默认关**：`State.callSiteSqlPreviewEnabled = false`（D4「单总开关」定案；默认关的
 *    理由＝反查多一次方法解析 + 一个方法多条语句时图标含义不唯一）。用**新实例**读默认值，
 *    不经应用级服务实例，避免被其它用例的写入污染。
 *  - **isModified / apply 接线**：勾选 → 检测到变化 → apply 写回 state。漏挂 isModified 是
 *    「勾了但 Apply 不启用」的既有复发形态；漏挂 apply 是「改了不生效」。
 *  - **reset 回填**：state 改过之后重开设置页（reset 读 state）→ 表单与配置一致、无变化。
 *    漏挂 reset 是「重置回不来 / 重开丢勾选」。
 *
 * 文案键的存在性另由 `SettingsPanelSearchableGuardTest`（面板文本 ↔ 搜索索引配对）与
 * `BundleParityGuardTest`（中英键集合全等 + 源码引用键必存在）覆盖，本类不重复。
 */
class CallSiteSqlPreviewSettingBindingTest : BasePlatformTestCase() {

    fun `test出厂默认关闭`() {
        assertFalse(
            "T-CallSitePreview D4：调用处预览默认关闭（新装状态不产出调用行图标）",
            PluginSettings.State().callSiteSqlPreviewEnabled,
        )
    }

    fun `test勾选_检测到变化且apply写回`() {
        val settings = PluginSettings.getInstance()
        val old = settings.state.callSiteSqlPreviewEnabled
        try {
            settings.state.callSiteSqlPreviewEnabled = false
            val configurable = AllSectionsConfigurable()
            configurable.createComponent()
            val panel = configurable.panelForTest()

            configurable.reset()
            assertFalse("reset 后表单与配置一致（无变化）", configurable.isModified())

            panel.setCallSiteSqlPreviewCheck(true)
            assertTrue(
                "仅勾选调用处预览开关也应检测到变化（漏挂 isModified → Apply 不启用）",
                configurable.isModified(),
            )
            configurable.apply()
            assertTrue(
                "apply 后 state.callSiteSqlPreviewEnabled 应写回 true",
                settings.state.callSiteSqlPreviewEnabled,
            )

            panel.setCallSiteSqlPreviewCheck(false)
            assertTrue("取消勾选同样应检测到变化", configurable.isModified())
            configurable.apply()
            assertFalse("apply 后 state 应回 false", settings.state.callSiteSqlPreviewEnabled)

            configurable.reset()
            assertFalse("reset 后应回到与配置一致（无变化）", configurable.isModified())
        } finally {
            settings.state.callSiteSqlPreviewEnabled = old
        }
    }

    fun `testreset回填state_重开不丢勾选`() {
        // 「勾选 → apply → 重开设置页（reset 读 state）→ 仍勾选」：漏挂 reset 时勾选会回滚成默认关
        val settings = PluginSettings.getInstance()
        val old = settings.state.callSiteSqlPreviewEnabled
        try {
            settings.state.callSiteSqlPreviewEnabled = true
            val reopened = AllSectionsConfigurable()
            reopened.createComponent()
            reopened.reset()
            assertFalse("重开设置页后表单应与 state 一致（reset 漏挂 → 勾选回滚）", reopened.isModified())

            // reset 确实把 state 的 true 回填进控件：此后 apply 不应把 state 改回 false
            reopened.panelForTest().apply()
            assertTrue(
                "reset 回填后再 apply 不应把 state 改回 false（reset 漏挂 → 控件仍是默认未勾选）",
                settings.state.callSiteSqlPreviewEnabled,
            )
        } finally {
            settings.state.callSiteSqlPreviewEnabled = old
        }
    }

    fun `test开关文案与提示已接线`() {
        val settings = PluginSettings.getInstance()
        val old = settings.state.language
        try {
            settings.state.language = "zh"
            val panel = PluginSettingsPanel(settings)
            assertEquals(
                "复选框文案应取 settings.callSitePreview",
                MpSqlVisualizerBundle.message("settings.callSitePreview"),
                panel.callSiteSqlPreviewCheck.text,
            )
            assertEquals(
                "tooltip 应取 settings.callSitePreview.tip",
                MpSqlVisualizerBundle.message("settings.callSitePreview.tip"),
                panel.callSiteSqlPreviewCheck.toolTipText,
            )
            assertTrue(
                "文案应写明「上一层」语义（否则用户看不出该开关的作用）",
                panel.callSiteSqlPreviewCheck.text.contains("上一层"),
            )
        } finally {
            settings.state.language = old
        }
    }
}
