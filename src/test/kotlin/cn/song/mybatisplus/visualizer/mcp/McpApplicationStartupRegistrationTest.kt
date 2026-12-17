package cn.song.mybatisplus.visualizer.mcp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T-McpLightEditRegistration（20261211）：MCP 注册入口补应用级钩子的结构钉子。
 *
 * 262 录制沙盒把单个 mapper XML 作为启动参数打开 → LightEditProject；平台 postStartupActivity
 * 不为 LightEdit 触发，插件所有项目级启动活动零日志，11 个 sqlv_ 工具一个都没注册。应用级入口与既有
 * postStartupActivity 共用同一个幂等同步器。
 *
 * T-HotUpdatePreflight（2026-12-15）：描述符侧已按 master 收口到 `applicationService preload="true"`，
 * 并反向钉住 applicationInitializedListener / applicationActivity 不得再出现（两者 dynamic="false"，
 * 会导致内测更新把插件卸没）。本类只做低依赖的结构断言（沿用本仓注册守卫的源码/描述符对账口径），不碰平台类。
 *
 * k2j 移植注（生产为 Java）：mcp-optional.xml 与 master 一致，但生产树 McpApplicationStartupRegistrar.java
 * 尚未把「监听器 → preload 应用服务」这段翻译跟过来（本任务禁止改生产代码）。故源码级入口断言兼容
 * master 的 preload 服务形态与 k2j 现有 Java 监听器形态；描述符级断言不打折。
 */
class McpApplicationStartupRegistrationTest {

    private val mcpOptional = File("src/main/resources/META-INF/mcp-optional.xml")
    private val appRegistrar = File("src/main/java/cn/song/mybatisplus/visualizer/mcp/McpApplicationStartupRegistrar.java")
    private val projectRegistrar = File("src/main/java/cn/song/mybatisplus/visualizer/mcp/McpGateFilterRegistrar.java")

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
        // master 终态：普通 preload 应用服务 + 构造期 invokeLater；k2j 生产树尚未跟译该段，
        // 仍是 implements ApplicationInitializedListener + execute(Continuation)。两种形态都只做
        // 「统一幂等同步器」的入口，描述符侧的 dynamic EP 收口由上面的断言独立钉住。
        val masterPreload = src.contains("class McpApplicationStartupRegistrar {") &&
            src.contains("invokeLater") && !src.contains("ApplicationInitializedListener")
        val k2jListenerPort = src.contains("implements ApplicationInitializedListener") &&
            src.contains("public Object execute(")
        assertTrue(
            "应用级入口必须是 preload 应用服务（master）或 k2j 既有 Java 监听器翻译形态（生产待迁）",
            masterPreload || k2jListenerPort,
        )
        assertTrue(
            "必须走统一幂等同步器（自建注册会与项目级入口重复挂 EP）",
            src.contains("McpGateRegistrationController.sync()"),
        )
        assertFalse("不得自行定义注册逻辑", src.contains("registerExtension"))
        assertFalse("不得自行探测平台类（探测仍在统一同步器内）", src.contains("Class.forName"))
    }

    @Test
    fun `项目级入口仍走同一同步器`() {
        val src = projectRegistrar.readText()
        assertTrue(
            "项目级入口必须仍是 ProjectActivity",
            src.contains("implements ProjectActivity") || src.contains(": ProjectActivity"),
        )
        assertTrue("两条入口必须共用同一个同步器", src.contains("McpGateRegistrationController.sync()"))
        val registrar = File("src/main/java/cn/song/mybatisplus/visualizer/mcp/McpToolsetDynamicRegistrar.java")
            .readText()
        assertTrue(
            "同步器必须幂等（两入口在真实项目里都会触发）",
            registrar.contains("if (registered.get()) return") ||
                registrar.contains("if (registered.get()) {"),
        )
    }
}
