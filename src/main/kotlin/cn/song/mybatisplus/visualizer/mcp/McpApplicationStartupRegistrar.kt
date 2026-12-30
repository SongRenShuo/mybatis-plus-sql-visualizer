package cn.song.mybatisplus.visualizer.mcp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.util.concurrency.AppExecutorUtil

/**
 * T-McpLightEditRegistration（20261211）+ T-HotUpdatePreflight（20261215）+ T-PerfSweep37 券02：MCP 注册链的**应用级**入口。
 *
 * 平台 MCP Server 是应用级服务：LightEdit（把单个文件作为启动参数打开、无 project）下 server
 * 照常监听、`tools/list` 照常返回平台工具，但 `postStartupActivity`（ProjectActivity）不会为
 * LightEditProject 触发。真机 262 录制沙盒实测：本插件全部 postStartupActivity 均无日志，
 * 11 个 sqlv_ 工具一个都没注册，调用 `sqlv_mapper_check` 报 Tool not found。
 *
 * ## 为什么是「preload 的应用服务」而不是应用级监听器（2026-12-15 真机事故）
 *
 * 原实现挂在 `mcp-optional.xml` 的 `applicationInitializedListener`（更早是 `applicationActivity`），
 * 这两个 EP 在平台上都是 `dynamic="false"`——插件因此**不能被动态装载**。2026-12-15 用户日常
 * 2026.3 从 2026.12.12 更到 2026.12.15-beta.1：旧版卸载成功、新版被平台以
 * `<depends> config 'mcp-optional.xml' … non-dynamic extension point
 * 'com.intellij.applicationInitializedListener'` 拒绝装载，运行中的 IDE 里插件直接消失，只能重启。
 *
 * 改挂 `applicationService preload="true"`：该 EP 在 243/253/262/263 一律 `dynamic="true"`，
 * 热更新恢复；preload 服务在应用启动阶段实例化（LightEdit 也算），语义与原来的应用级监听器等价。
 * 注册/摘除台账共用，不会重复注册；项目打开、设置变更仍由原 postStartupActivity 与设置监听负责增量同步。
 *
 * ## 为什么**不是** `invokeLater`（T-PerfSweep37 券02，2026-12-30）
 *
 * 本入口曾写成 `application.invokeLater { sync() }`，理由是「排到 EDT 队列之后执行」——
 * 这个口径是错的：`invokeLater` 投递的 Runnable **就在 EDT 上执行**。而 `sync()` →
 * `McpToolsetDynamicRegistrar.registerOnce()` 是一次真实的重活：
 * 12 个工具 × 手写字节码合成（`TinyClassFileWriter`）+ `defineClass` + 到 mcpToolset EP 注册。
 *
 * 实测（性能分析第十二期 §5.1，`tmp/ReflectCost2.java`，JDK 24，本仓真实 class）：
 *  - kotlin-reflect 首初始化（若平台尚未初始化过）：**≈917 ms**
 *  - 12 个 toolset 类 `declaredFunctions` 展开：**≈116.6 ms**（9.72 ms/类）
 * 全段跑在 EDT 上意味着启动末期用户的点击/输入要排队等这几百毫秒～1 秒。
 *
 * **P-1 已证（2026-12-30，四版本字节码核）**：`ExtensionPoint.registerExtension(T)` 在
 * 243 / 253（`IU-253.33514.17`）/ 2026.2.1 / 2026.3 的 `ExtensionPointImpl` 里**全类零
 * `assertIsDispatchThread`**（`javap -c` 计数为 0），即 EP 注册不要求 EDT、无写许可断言。
 * 故整段可挪后台。
 *
 * 现做法：`AppExecutorUtil.getAppExecutorService().execute { sync() }` —— 不占 EDT、
 * 不新建线程池（复用平台应用级池，与仓库既有 `executeOnPooledThread` 口径一致）。
 * 幂等与失败降级语义完全不变（`registerOnce()` 内部 `registered` 守卫 + 整体 `runCatching`）。
 *
 * 守卫：`PluginXmlExtensionPointResolutionTest` 的「插件注册的EP均落在平台dynamic点位上」——
 * `restartOnlyEps` 已清空，再往描述文件里写非动态 EP 会直接红。
 * `McpApplicationStartupRegistrationTest` 同时禁两件事：**回挂非动态应用级 EP**、
 * **在 EDT 上跑注册**（见该测试的「不得在 EDT 上执行注册」断言）。
 */
class McpApplicationStartupRegistrar {

    init {
        val application = ApplicationManager.getApplication()
        if (application == null) {
            // 纯单测/无应用上下文：没有扩展区可注册，静默跳过（真机不会走到）
            LOG.info("MCP application-level registration skipped — no application")
        } else {
            // preload 服务在应用初始化早期实例化：此刻插件设置服务/扩展区未必就绪，
            // 故仍**不直调**，改成排到应用级后台池（T-PerfSweep37 券02：这里原本是 invokeLater=EDT）。
            // 后台执行时应用已完成初始化，行为与原先的 ApplicationInitializedListener 对齐。
            // 只用平台池、不自建 executor：MCP 历史上「无自建线程池」的读数口径保持不变。
            AppExecutorUtil.getAppExecutorService().execute {
                runCatching { McpGateRegistrationController.sync() }.onFailure {
                    LOG.warn("MCP application-level registration failed", it)
                }
            }
        }
    }

    private companion object {
        private val LOG = Logger.getInstance(McpApplicationStartupRegistrar::class.java)
    }
}
