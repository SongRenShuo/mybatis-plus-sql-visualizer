// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/McpApplicationStartupRegistrar.kt 整文件移植
// T-SyncK2JMaster183 跟随 master 增量：改挂 applicationService preload（不再 implements ApplicationInitializedListener）
package cn.song.mybatisplus.visualizer.mcp;

import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;

/**
 * T-McpLightEditRegistration（20261211）+ T-HotUpdatePreflight（20261215）：MCP 注册链的<b>应用级</b>入口。
 *
 * <p>平台 MCP Server 是应用级服务：LightEdit（把单个文件作为启动参数打开、无 project）下 server
 * 照常监听、{@code tools/list} 照常返回平台工具，但 {@code postStartupActivity}（ProjectActivity）不会为
 * LightEditProject 触发。真机 262 录制沙盒实测：本插件全部 postStartupActivity 均无日志，
 * 11 个 sqlv_ 工具一个都没注册，调用 {@code sqlv_mapper_check} 报 Tool not found。</p>
 *
 * <h2>为什么是「preload 的应用服务」而不是应用级监听器（2026-12-15 真机事故）</h2>
 *
 * <p>原实现挂在 {@code mcp-optional.xml} 的 {@code applicationInitializedListener}（更早是
 * {@code applicationActivity}），这两个 EP 在平台上都是 {@code dynamic="false"}——插件因此<b>不能被动态
 * 装载</b>。2026-12-15 用户日常 2026.3 从 2026.12.12 更到 2026.12.15-beta.1：旧版卸载成功、新版被平台以
 * {@code <depends> config 'mcp-optional.xml' … non-dynamic extension point
 * 'com.intellij.applicationInitializedListener'} 拒绝装载，运行中的 IDE 里插件直接消失，只能重启。</p>
 *
 * <p>改挂 {@code applicationService preload="true"}：该 EP 在 243/253/262/263 一律 {@code dynamic="true"}，
 * 热更新恢复；preload 服务在应用启动阶段实例化（LightEdit 也算），语义与原来的应用级监听器等价。
 * 构造期只做一件事——把与项目级入口<b>同一个</b>幂等同步器 {@link McpGateRegistrationController#sync}
 * 排到 EDT 队列之后执行。注册/摘除台账共用，不会重复注册；项目打开、设置变更仍由原
 * postStartupActivity 与设置监听负责增量同步。</p>
 *
 * <p>守卫：{@code PluginXmlExtensionPointResolutionTest} 的「插件注册的EP均落在平台dynamic点位上」——
 * {@code restartOnlyEps} 已清空，再往描述文件里写非动态 EP 会直接红。</p>
 *
 * <p>移植注记：master 的 {@code init { … }} 落 Java 构造器；{@code runCatching{…}.onFailure{ LOG.warn(…, it) }}
 * 落 {@code try/catch (Throwable)}（master 侧即降级路径，不吞 fatal 之外的差异）。</p>
 */
public final class McpApplicationStartupRegistrar {

    private static final Logger LOG = Logger.getInstance(McpApplicationStartupRegistrar.class);

    public McpApplicationStartupRegistrar() {
        Application application = ApplicationManager.getApplication();
        if (application == null) {
            // 纯单测/无应用上下文：没有扩展区可注册，静默跳过（真机不会走到）
            LOG.info("MCP application-level registration skipped — no application");
        } else {
            // preload 服务在应用初始化早期实例化，此刻插件设置服务/扩展区未必就绪、注册动作还要落 EDT，
            // 所以只排队不直调：队列执行时应用已完成初始化，行为与原先的 ApplicationInitializedListener 对齐。
            application.invokeLater(() -> {
                try {
                    McpGateRegistrationController.sync();
                } catch (Throwable failure) {
                    LOG.warn("MCP application-level registration failed", failure);
                }
            });
        }
    }
}
