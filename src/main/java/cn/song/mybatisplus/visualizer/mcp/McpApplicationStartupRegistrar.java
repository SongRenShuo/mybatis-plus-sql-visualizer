// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/McpApplicationStartupRegistrar.kt 整文件移植
package cn.song.mybatisplus.visualizer.mcp;

import com.intellij.ide.ApplicationInitializedListener;

/**
 * T-McpLightEditRegistration（20261211）：MCP 注册链的<b>应用级</b>入口。
 *
 * <p>平台 MCP Server 是应用级服务：LightEdit（把单个文件作为启动参数打开、无 project）下 server
 * 照常监听、{@code tools/list} 照常返回平台工具，但 {@code postStartupActivity}（ProjectActivity）不会为
 * LightEditProject 触发。真机 262 录制沙盒实测：本插件全部 postStartupActivity 均无
 * 日志，11 个 sqlv_ 工具一个都没注册，调用 {@code sqlv_mapper_check} 报 Tool not found。</p>
 *
 * <p>本入口挂在 mcp-optional.xml（mcpServer 在场才加载）的 {@code applicationInitializedListener}，应用启动即调用
 * 与项目级入口相同的幂等同步器 {@link McpGateRegistrationController#sync}：注册/摘除台账共用，
 * 不会重复注册；项目打开、设置变更仍由原 ProjectActivity 与设置监听负责增量同步。</p>
 */
public final class McpApplicationStartupRegistrar implements ApplicationInitializedListener {

    @Override
    public void execute() {
        McpGateRegistrationController.sync();
    }
}
