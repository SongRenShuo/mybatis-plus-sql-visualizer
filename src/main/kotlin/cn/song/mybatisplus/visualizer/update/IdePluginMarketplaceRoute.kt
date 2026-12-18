package cn.song.mybatisplus.visualizer.update

import com.intellij.icons.AllIcons
import com.intellij.ide.plugins.PluginManagerConfigurable
import com.intellij.ide.plugins.PluginManagerConfigurableService
import com.intellij.ide.plugins.PluginUpdateStatus
import com.intellij.ide.plugins.StandalonePluginUpdateChecker
import com.intellij.notification.NotificationGroup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.project.Project
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import javax.swing.Icon

/**
 * 正式版 Marketplace 来源的安装路由（T-UpdateMarketplaceViaIde）。
 *
 * ## 为什么要分流
 *
 * 自研更新器走 `plugins.jetbrains.com/plugin/download?plugin=…&updateId=…` 网关下载，实测**不计**
 * Marketplace 下载量（2026-12-18 下载量实验：12 次读数恒为基线 61）；而 IDE 自带的插件市场更新
 * 走 `pluginManager` 端点（带 `uuid/build/updatedFrom/os/arch`）由平台自己记账。所以：
 *
 * - **Gitee 内测/自建通道**（[ManifestSource.GITEE]）→ 维持自研下载安装（[InstallRoute.DirectInstall]）；
 * - **Marketplace 正式版**（[ManifestSource.MARKETPLACE]）→ 交给 IDE 自带插件市场
 *   （[InstallRoute.IdePluginManager]），不再碰 `UpdateApi.download` / 网关 / 动态安装。
 *
 * ## 三级兜底链
 *
 * 1. **T1（主路径）**：子类化 [StandalonePluginUpdateChecker]，在 EDT 调 `queueUpdateCheck`，由**平台自己**
 *    查（与插件页同源，不会出现「我们提示有新版、插件页却没更新按钮」的错位）；命中同版本
 *    `PluginUpdateStatus.Update` 就调 `installPluginUpdate`（平台自带进度条 + 安装 + 重启提示）。
 * 2. **T2（回退）**：版本不符 / 查不到 / 失败 → [PluginManagerConfigurable.showPluginConfigurable]
 *    打开 Settings → Plugins 并定位本插件。
 * 3. **Service（LinkageError 兜底）**：[PluginManagerConfigurableService.showPluginConfigurableAndEnable]
 *    —— 未来某代把 T2 的两参签名删掉时接住（263 已删的是三参 `(Component, Project, Collection)` 版）。
 *
 * ## 跨版本红线（详见开发计划 §3.2 / §3.4）
 *
 * - 不覆写、不调用 `verifyUpdate` / `getLastUpdateStatus` / `setLastUpdateStatus` / `mergeWith`
 *   （仅 241/243 有，262+ 已删）；不显式引用 `PluginUpdateStatus$Unverified`（243 之后没了）；
 * - 不碰 `Update.getHostToInstallFrom()` / `getPluginDownloader()`：只把回调给的 `Update` 实例原样
 *   透传给 `installPluginUpdate`，要读版本用四代都有的 `pluginDescriptor.version`；
 * - 不写穷尽 `when (PluginUpdateStatus)`（sealed，各代子类数不同），只用 `as? PluginUpdateStatus.Update`；
 * - 不引用 `PluginUpdateCheckService` / `PluginUpdateInfo`（243 无）；
 * - 只用 `showPluginConfigurable(Project, Collection<PluginId>)` 两参版。
 *
 * 所有「触发 T1 / 打开 T2 / Service 兜底 / 三个安装回调」都做成可注入 seam：单测注入 fake 断言路由，
 * 不真调平台（真机行为留 L4 沙盒验收）。
 */
object IdePluginMarketplaceRoute {

    /** 安装路由的值域（[routeFor] 的纯函数值，表驱动单测直接覆盖）。 */
    enum class InstallRoute {
        /** Gitee 内测/自建通道：插件自己下载安装（[PluginUpdateRunner.downloadAndInstall]）。 */
        DirectInstall,

        /** Marketplace 正式版：交给 IDE 自带插件市场（T1 直接触发 → T2 打开插件页）。 */
        IdePluginManager,
    }

    /**
     * 路由判定（纯函数）：Gitee → 直装；Marketplace → IDE 插件市场。
     *
     * 只有这两条通道，`when` 覆盖 `ManifestSource` 全值域是安全的（本仓自己的枚举，与平台无关）。
     */
    fun routeFor(source: ManifestSource): InstallRoute = when (source) {
        ManifestSource.GITEE -> InstallRoute.DirectInstall
        ManifestSource.MARKETPLACE -> InstallRoute.IdePluginManager
    }

    /**
     * T1 的三个安装回调（success / cancel / error）。
     *
     * 单独建模是为了可注入：真机回调给出用户可见反馈，单测/sandbox 可换成 fake 而不改路由链。
     */
    internal class InstallCallbacks(
        val onSuccess: () -> Unit,
        val onCancel: () -> Unit,
        val onError: () -> Unit,
    )

    /**
     * 顶层路由 seam（通知动作 / 设置页按钮共用）：默认走 [openInIde] 的真实三级兜底链。
     * 单测注入 fake 断言「走了路由」而不是「自己下载」。
     */
    internal var routeInstaller: (Project?, UpdateManifest) -> Unit =
        { project, manifest -> openInIde(project, manifest) }

    /**
     * T1 触发 seam：`onFallback` 是「查不到 / 版本不符 / 失败」时的回退入口（调用方接 T2）。
     * 默认真实实现（[triggerDirectUpdate]）；单测注入 fake 验证回退链。
     */
    internal var directTrigger: (Project?, UpdateManifest, () -> Unit) -> Unit =
        { project, manifest, onFallback -> triggerDirectUpdate(project, manifest, onFallback) }

    /** T2 seam：打开插件页并定位本插件。默认 [showPluginPage]（真调 [PluginManagerConfigurable]）。 */
    internal var pluginPageOpener: (Project?) -> Unit = { project -> showPluginPage(project) }

    /** Service 兜底 seam：默认 [showPluginPageViaService]。 */
    internal var serviceOpener: (Project?) -> Unit = { project -> showPluginPageViaService(project) }

    /** T1 回调工厂 seam：默认给出用户可见反馈（[defaultCallbacks]）。 */
    internal var callbacksFactory: (Project?, UpdateManifest) -> InstallCallbacks =
        { project, _ -> defaultCallbacks(project) }

    /**
     * 正式版安装入口（T1 → T2 → Service）。通知动作与设置页按钮都经此进入。
     *
     * @param project 打开设置页用的项目上下文（可空——应用级设置页没有项目）。
     * @param manifest 待安装的市场清单（只用于版本比对，不消费其 `downloadUrl`）。
     */
    fun route(project: Project?, manifest: UpdateManifest) = routeInstaller(project, manifest)

    /** 恢复全部 seam 到默认实现（单测 tearDown 用；避免静态态跨用例串味）。 */
    internal fun resetForTest() {
        routeInstaller = { project, manifest -> openInIde(project, manifest) }
        directTrigger = { project, manifest, onFallback -> triggerDirectUpdate(project, manifest, onFallback) }
        pluginPageOpener = { project -> showPluginPage(project) }
        serviceOpener = { project -> showPluginPageViaService(project) }
        callbacksFactory = { project, _ -> defaultCallbacks(project) }
        activeChecker = null
    }

    // ------------------------------------------------------------------
    // 真实实现（只在真实 IDE 中执行；单测全部走上面的 seam）
    // ------------------------------------------------------------------

    private fun openInIde(project: Project?, manifest: UpdateManifest) {
        directTrigger(project, manifest) { openPluginPageSafely(project) }
    }

    /** T2 打开插件页；[LinkageError]（未来某代删了该签名）→ Service 入口。 */
    private fun openPluginPageSafely(project: Project?) {
        try {
            pluginPageOpener(project)
        } catch (e: LinkageError) {
            LOG.warn("PluginManagerConfigurable.showPluginConfigurable 不可用，降级 PluginManagerConfigurableService", e)
            serviceOpener(project)
        }
    }

    private fun showPluginPage(project: Project?) {
        PluginManagerConfigurable.showPluginConfigurable(
            project,
            listOf(PluginId.getId(UpdateSource.PLUGIN_ID)),
        )
    }

    private fun showPluginPageViaService(project: Project?) {
        PluginManagerConfigurableService.getInstance()
            .showPluginConfigurableAndEnable(project, UpdateSource.PLUGIN_ID)
    }

    /**
     * T1：在 EDT 建平台自带的 checkers，经 `queueUpdateCheck` 由平台查询并安装。
     *
     * 为什么只调 `queueUpdateCheck`：它自己断言 EDT、再用 `Alarm` 延迟 2000ms 调度到后台线程，回调经
     * `invokeLater(ModalityState.any())` 回 EDT；262/263 的 `updateCheck` 内部要求后台线程（EDT 直调会
     * 触断言），243 直调则阻塞 EDT。
     */
    private fun triggerDirectUpdate(project: Project?, manifest: UpdateManifest, onFallback: () -> Unit) {
        val application = ApplicationManager.getApplication()
        if (application == null) {
            onFallback()
            return
        }
        application.invokeLater {
            runCatching {
                val checker = RouteChecker(
                    pluginId = PluginId.getId(UpdateSource.PLUGIN_ID),
                    updateTimestampProperty = UPDATE_TIMESTAMP_PROPERTY,
                    notificationGroup = notificationGroupOrNull(),
                    icon = PLUGIN_ICON,
                    manifest = manifest,
                    onFallback = onFallback,
                    callbacks = callbacksFactory(project, manifest),
                )
                // 强引用到回调落地为止：Alarm 挂在 checker 上，checker 被 GC 会连带把排队的检查丢掉
                activeChecker = checker
                checker.start()
            }.onFailure {
                LOG.warn("触发 IDE 插件市场更新失败，回退打开插件页", it)
                onFallback()
            }
        }
    }

    /** 走既有通知组（plugin.xml 已注册 `cn.song.mybatisplus.visualizer.updates`）；取不到则不弹平台通知。 */
    private fun notificationGroupOrNull(): NotificationGroup? = runCatching {
        NotificationGroupManager.getInstance().getNotificationGroup(StartupUpdateCheck.NOTIFICATION_GROUP_ID)
    }.getOrNull()

    /** 默认回调：成功给「已更新，重启生效」提示；取消只记日志；失败回退打开插件页让用户手动重试。 */
    private fun defaultCallbacks(project: Project?): InstallCallbacks = InstallCallbacks(
        onSuccess = {
            LOG.info("marketplace update installed by IDE plugin manager")
            notifyInstalled(project)
        },
        onCancel = { LOG.info("marketplace update cancelled by user") },
        onError = {
            LOG.warn("marketplace update failed in IDE plugin manager; falling back to plugin page")
            openPluginPageSafely(project)
        },
    )

    private fun notifyInstalled(project: Project?) {
        runCatching {
            NotificationGroupManager.getInstance()
                .getNotificationGroup(StartupUpdateCheck.NOTIFICATION_GROUP_ID)
                .createNotification(
                    MpSqlVisualizerBundle.message("update.notification.installed.title"),
                    MpSqlVisualizerBundle.message("update.notification.installed.content"),
                    NotificationType.INFORMATION,
                )
                .notify(project)
        }
    }

    /**
     * T1 用的平台 checker 子类：只做「起查 + 命中判定 + 透传 Update」。
     *
     * `queueUpdateCheck` / `installPluginUpdate` 在四代平台都是 final，且前者是 protected —— 必须在
     * 子类内调用，故用这个薄壳把它们暴露成 [start]。子类不覆写任何有代际差异的成员。
     */
    private class RouteChecker(
        pluginId: PluginId,
        updateTimestampProperty: String,
        notificationGroup: NotificationGroup?,
        icon: Icon,
        private val manifest: UpdateManifest,
        private val onFallback: () -> Unit,
        private val callbacks: InstallCallbacks,
    ) : StandalonePluginUpdateChecker(pluginId, updateTimestampProperty, notificationGroup, icon) {

        fun start() {
            queueUpdateCheck { status ->
                // 只用「是不是 Update」这一条判定（不写穷尽 when，各代子类数不同）
                val update = status as? PluginUpdateStatus.Update
                if (update != null && update.pluginDescriptor.version == manifest.version) {
                    // 红线：只透传回调给的 Update 实例，不读 host/downloader getter
                    installPluginUpdate(update, callbacks.onSuccess, callbacks.onCancel, callbacks.onError)
                } else {
                    // 版本不符 / 已是最新 / 检查失败 / 其它子类 —— 一律回退打开插件页
                    onFallback()
                }
                false
            }
        }
    }

    private val LOG = Logger.getInstance(IdePluginMarketplaceRoute::class.java)

    /** 平台 checker 构造的第二个参数（四代都是「记录检查时间的 PropertiesComponent key」）。 */
    private const val UPDATE_TIMESTAMP_PROPERTY = "mpvs.update.marketplace.lastCheck"

    /** 通知/安装进度用的图标（仓库既有做法：用 AllIcons.Nodes.Plugin，不额外引资源）。 */
    private val PLUGIN_ICON: Icon = AllIcons.Nodes.Plugin

    /**
     * 当前在跑的 checker（强引用防 GC）：Alarm 挂在 checker 实例上，被回收会丢回调。
     * 只在真实 IDE 的 T1 路径赋值，单测恒 null。
     */
    @Volatile
    private var activeChecker: StandalonePluginUpdateChecker? = null
}
