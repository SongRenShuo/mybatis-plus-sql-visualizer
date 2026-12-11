package cn.song.mybatisplus.visualizer.mcp

import com.intellij.ide.ApplicationInitializedListener

/**
 * T-McpLightEditRegistration（20261211）：MCP 注册链的**应用级**入口。
 *
 * 平台 MCP Server 是应用级服务：LightEdit（把单个文件作为启动参数打开、无 project）下 server
 * 照常监听、`tools/list` 照常返回平台工具，但 `postStartupActivity`（ProjectActivity）不会为
 * LightEditProject 触发。真机 262 录制沙盒实测：本插件全部 postStartupActivity 均无
 * 日志，11 个 sqlv_ 工具一个都没注册，调用 `sqlv_mapper_check` 报 Tool not found。
 *
 * 本入口挂在 mcp-optional.xml（mcpServer 在场才加载）的 `applicationInitializedListener`，应用启动即调用
 * 与项目级入口相同的幂等同步器 [McpGateRegistrationController.sync]：注册/摘除台账共用，
 * 不会重复注册；项目打开、设置变更仍由原 ProjectActivity 与设置监听负责增量同步。
 */
class McpApplicationStartupRegistrar : ApplicationInitializedListener {
    override suspend fun execute() {
        McpGateRegistrationController.sync()
    }
}
