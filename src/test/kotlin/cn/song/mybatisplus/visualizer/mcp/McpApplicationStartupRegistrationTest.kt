package cn.song.mybatisplus.visualizer.mcp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T-McpLightEditRegistration（20261211）：MCP 注册入口补应用级钩子的结构钉子。
 *
 * 262 录制沙盒把单个 mapper XML 作为启动参数打开 → LightEditProject；平台 postStartupActivity
 * 不为 LightEdit 触发，插件所有项目级启动活动零日志，11 个 sqlv_ 工具一个都没注册。修复是在
 * mcp-optional.xml 增加 applicationInitializedListener（applicationActivity 是平台 allowlist-only，插件不可用），与既有 postStartupActivity 共用同一个幂等同步器。
 * 本类只做低依赖的结构断言（沿用本仓注册守卫的源码/描述符对账口径），不碰平台类。
 */
class McpApplicationStartupRegistrationTest {

    private val mcpOptional = File("src/main/resources/META-INF/mcp-optional.xml")
    private val appRegistrar = File("src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/McpApplicationStartupRegistrar.kt")
    private val projectRegistrar = File("src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/McpGateFilterRegistrar.kt")

    @Test
    fun `应用级与项目级注册入口必须同时在册`() {
        val xml = mcpOptional.readText()
        assertTrue(
            "缺应用级入口：LightEdit 下 postStartupActivity 不触发，tools/list 会零 sqlv_",
            xml.contains(
                "<applicationService serviceImplementation=\"cn.song.mybatisplus.visualizer.mcp.McpApplicationStartupRegistrar\" preload=\"true\"/>",
            ),
        )
        // T-HotUpdatePreflight（2026-12-15 真机事故）：这两个应用级 EP 平台声明为 dynamic="false"，
        // 用了它们插件就不能被动态装载——内测更新会出现「旧版卸掉、新版装不上、插件消失」。
        listOf("applicationInitializedListener", "applicationActivity").forEach { ep ->
            assertFalse(
                "应用级入口不得挂在非动态 EP <$ep> 上：平台会拒绝动态装载新版，热更新把插件卸没",
                xml.contains("<$ep "),
            )
        }
        assertTrue(
            "项目级入口必须保留：真实项目打开/重建时仍需增量同步",
            xml.contains(
                "<postStartupActivity implementation=\"cn.song.mybatisplus.visualizer.mcp.McpGateFilterRegistrar\"/>",
            ),
        )
        assertFalse(
            "toolset 仍须动态注册，XML 静态声明会重新引入 243/251 verifier 兼容问题",
            xml.contains("mcpServer.mcpToolset"),
        )
    }

    @Test
    fun `应用级入口必须复用幂等同步器而非自建注册`() {
        val src = appRegistrar.readText()
        assertTrue(
            "应用级入口必须是普通 preload 应用服务（构造期排队同步）",
            src.contains("class McpApplicationStartupRegistrar {") || src.contains("class McpApplicationStartupRegistrar("),
        )
        assertFalse(
            "不得再实现 ApplicationInitializedListener（平台对该 EP dynamic=false，用了就不能热更新）",
            src.contains(": ApplicationInitializedListener"),
        )
        assertTrue(
            "注册动作必须排到应用初始化完成之后执行（preload 期设置服务/扩展区未必就绪）",
            src.contains("getAppExecutorService") || src.contains("executeOnPooledThread"),
        )
        // 只扫**代码行**：剥掉 `//` 行注释与 KDoc 的 ` * ` 行——注释里会引用那个被否决的 API 名
        // 作为反例说明「为什么不用它」，全文扫会误红（本轮实测踩到过）。
        val codeLines = src.lines().filterNot {
            val t = it.trimStart()
            t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
        }
        assertFalse(
            "T-PerfSweep37 券02：不得再用 invokeLater——它投递的 Runnable 就在 EDT 上执行，" +
                "而注册链含 12 次字节码合成+defineClass（实测 kotlin-reflect 展开 116.6ms，首初始化再 +917ms）",
            codeLines.any { it.contains("invokeLater") },
        )
        assertTrue(
            "必须走统一幂等同步器（自建注册会与项目级入口重复挂 EP）",
            src.contains("McpGateRegistrationController.sync()"),
        )
        assertFalse("不得自行定义注册逻辑", codeLines.any { it.contains("registerExtension") })
        assertFalse("不得自行探测平台类（探测仍在统一同步器内）", codeLines.any { it.contains("Class.forName") })
    }

    @Test
    fun `项目级入口仍走同一同步器`() {
        val src = projectRegistrar.readText()
        assertTrue("项目级入口必须仍是 ProjectActivity", src.contains(": ProjectActivity"))
        assertTrue("两条入口必须共用同一个同步器", src.contains("McpGateRegistrationController.sync()"))
        assertTrue(
            "同步器必须幂等（两入口在真实项目里都会触发）",
            File("src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/McpToolsetDynamicRegistrar.kt")
                .readText().contains("if (registered.get()) return"),
        )
    }
}
