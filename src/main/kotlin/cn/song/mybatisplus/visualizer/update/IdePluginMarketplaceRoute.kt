package cn.song.mybatisplus.visualizer.update

import com.intellij.icons.AllIcons
import com.intellij.ide.plugins.PluginManagerConfigurableService
import com.intellij.ide.plugins.PluginUpdateStatus
import com.intellij.ide.plugins.StandalonePluginUpdateChecker
import com.intellij.notification.NotificationGroup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import cn.song.mybatisplus.visualizer.util.EdtDispatch
import cn.song.mybatisplus.visualizer.util.FatalErrors
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicReference
import javax.swing.Icon
import javax.swing.JComponent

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
 * ## 两级兜底链
 *
 * 1. **T1（主路径）**：子类化 [StandalonePluginUpdateChecker]，在 EDT 调 `queueUpdateCheck`，由**平台自己**
 *    查（与插件页同源，不会出现「我们提示有新版、插件页却没更新按钮」的错位）；命中同版本
 *    `PluginUpdateStatus.Update` 就走 [onMatchedUpdate] → 平台热装（见下节）；平台热装能力不可用时
 *    才落回 `installPluginUpdate`（平台自带进度条 + 安装 + 重启提示）。
 * 2. **T2（回退）**：版本不符 / 查不到 / 失败 → [PluginManagerConfigurableService.showPluginConfigurableAndEnable]
 *    打开 Settings → Plugins 并定位本插件（语义是「选中并尝试启用」，本插件本来已启用，无副作用）。
 *
 * ## 免重启热替换（T-MarketplaceHotUpdate 方案 A）
 *
 * 2026.12.21 起 T1 直接调 `installPluginUpdate`，它内部是 `PluginDownloader.install()`
 * （`installAfterRestartAndKeepIfNecessary`）——**必然要求重启**，2026-12-25 用户在日常 2026.3 上
 * 实测确认。故命中同版本 `Update` 后改走平台的动态安装面（两代同签名，反编译核实见计划册 §三）：
 *
 * 1. 取 downloader：先反射 `Update.getPluginDownloader()`（262/263 有），没有（243）就反射
 *    `PluginDownloader.createDownloader(descriptor, null, null)`（host 传 null 走 Marketplace URL）；
 * 2. 后台 `Task.Backgroundable`（可取消，形态同平台 `installPluginUpdate`）：
 *    `prepareToInstall(indicator)` 下载（**仍走 pluginManager 端点，照样计下载量**）→
 *    `installDynamically(null)`：
 *    - `true` → 热替换成功 → `installedLive.*` 文案（「已更新至版本 X，已立即生效，无需重启」）；
 *    - `false` → 平台内部**已回退 `install()`**（已装但需重启）→ 现有 `installed.*` 重启文案；
 *      **绝不再调 `installPluginUpdate`**（会双装）。
 * 3. 兜底：能力面反射不到（未来代删改）→ 落回 `installPluginUpdate`（行为与 2026.12.21 现状一致）。
 *
 * 卸载/装载由平台自己派发（`DynamicPlugins.unloadPlugin` + `PluginInstaller.installAndLoadDynamicPlugin`），
 * 本文件不重做 `DynamicInstallSupport` 的写安全模态编排；我们只保证热装动作跑在平台后台线程
 * （`Task.Backgroundable`）而不是 EDT，结果回调按 `ModalityState.nonModal()`（恒 write-safe，
 * 禁用 `ModalityState.any()`）派发回 EDT —— 与 `DynamicInstallSupport` 的派发口径一致。
 *
 * ## 为什么不用 `PluginManagerConfigurable.showPluginConfigurable`
 *
 * 该类是**类级** `@ApiStatus.Internal`（243 源码 `PluginManagerConfigurable.java:84`）。引它会让
 * Marketplace 把本版本判成红色 **Problems**：2026.12.21 实测 `internalApiUsages` 0→2，
 * `resultType` 从 `WARNINGS`（黄色 Warnings）跳到 `PROBLEMS`（红色 Problems）。
 * [PluginManagerConfigurableService] 是公开接口（无 `@ApiStatus` 标注），243/253/263 四代都有，
 * 且四代 verifier 的 internal 清单里都没有它。
 *
 * ## 跨版本红线（详见开发计划 §3.2 / §3.4）
 *
 * - 不覆写、不调用 `verifyUpdate` / `getLastUpdateStatus` / `setLastUpdateStatus` / `mergeWith`
 *   （仅 241/243 有，262+ 已删）；不显式引用 `PluginUpdateStatus$Unverified`（243 之后没了）；
 * - 不**编译期**引用 `Update.getHostToInstallFrom()` / `getPluginDownloader()`（两代互斥：243 只有前者、
 *   262/263 只有后者）：`getPluginDownloader` 只在 [acquireDownloader] 里按方法名反射探测，读版本
 *   一律用四代都有的 `pluginDescriptor.version`；
 * - 不写穷尽 `when (PluginUpdateStatus)`（sealed，各代子类数不同），只用 `as? PluginUpdateStatus.Update`；
 * - 不引用 `PluginUpdateCheckService` / `PluginUpdateInfo`（243 无）；
 * - 打开插件页**只**用公开的 `PluginManagerConfigurableService.showPluginConfigurableAndEnable(Project, String…)`，
 *   不引用 `PluginManagerConfigurable`（类级 `@ApiStatus.Internal` → Marketplace 判 PROBLEMS）。
 *
 * 所有「触发 T1 / 打开插件页 / 三个安装回调」都做成可注入 seam：单测注入 fake 断言路由，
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
     * 安装结果二态（T-MarketplaceHotUpdate）：`HOT` 免重启热替换成功、`RESTART` 已装但需重启。
     *
     * 失败不走本枚举——`prepareToInstall` 失败 / 抛异常直接走 [InstallCallbacks.onError]（回退 T2
     * 打开插件页），所以枚举里不设「失败」常量（`EnumReachabilityGuardTest` 会判死常量）。
     */
    internal enum class InstallOutcome {
        /** 平台 `installDynamically` 返回 true：旧版卸载 + 新版动态装载成功，无需重启。 */
        HOT,

        /** 平台 `installDynamically` 返回 false（内部已回退 `install()`）或平台重启安装完成：需重启。 */
        RESTART,
    }

    /**
     * T1 的三个安装回调（success / cancel / error）。
     *
     * `onSuccess` 带 [InstallOutcome]：热替换成功与「已装需重启」的用户可见文案不同（`installedLive.*`
     * vs `installed.*`），但通知结构与按钮保持不变（仍单条通知，不新增动作按钮）。
     *
     * 单独建模是为了可注入：真机回调给出用户可见反馈，单测/sandbox 可换成 fake 而不改路由链。
     */
    internal class InstallCallbacks(
        val onSuccess: (InstallOutcome) -> Unit,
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

    /** T2 seam：打开插件页并定位本插件。默认 [showPluginPage]（真调 [PluginManagerConfigurableService]）。 */
    internal var pluginPageOpener: (Project?) -> Unit = { project -> showPluginPage(project) }

    /** T1 回调工厂 seam：默认给出用户可见反馈（[defaultCallbacks]）。 */
    internal var callbacksFactory: (Project?, UpdateManifest) -> InstallCallbacks =
        { project, manifest -> defaultCallbacks(project, manifest.version) }

    /**
     * 平台热装动作 seam（T-MarketplaceHotUpdate 方案 A）：默认 [installUpdate]（`prepareToInstall` +
     * `installDynamically`，后台任务）；`restartInstaller` 是「平台热装能力不可用」时的落回入口
     * （由 [RouteChecker] 给出，内部是现状的 `installPluginUpdate`）。
     *
     * 第一个参数用 `Any?`：真实路径传 `PluginUpdateStatus.Update`，单测传 `null`（平台类型在单测里
     * 不可构造，且这里**绝不能**触平台）。单测注入 fake 断言路由与通知分支。
     */
    internal var dynamicInstaller: (Any?, InstallCallbacks, () -> Unit) -> Unit =
        { update, callbacks, restartInstaller -> installUpdate(update, callbacks, restartInstaller) }

    /**
     * downloader 构造 seam（243 形态：`Update` 没有 `getPluginDownloader()` 时走这条）：
     * 默认反射 `PluginDownloader.createDownloader(descriptor, null, null)`。单测注入 fake 断言
     * 「反射缺失分支确实走了 createDownloader」而不真构造平台对象。
     */
    internal var downloaderFactory: (Any?) -> Any? = { descriptor -> createDownloaderReflectively(descriptor) }

    /**
     * 正式版安装入口（T1 → T2）。通知动作与设置页按钮都经此进入。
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
        callbacksFactory = { project, manifest -> defaultCallbacks(project, manifest.version) }
        dynamicInstaller = { update, callbacks, restartInstaller -> installUpdate(update, callbacks, restartInstaller) }
        downloaderFactory = { descriptor -> createDownloaderReflectively(descriptor) }
        edtRunner = { block -> defaultEdtRunner(block) }
        activeChecker = null
    }

    // ------------------------------------------------------------------
    // 命中同版本 Update 之后：平台热装（方案 A）与它的兜底
    // ------------------------------------------------------------------

    /**
     * 命中同版本 `PluginUpdateStatus.Update` 之后的动作（[RouteChecker] 调；单测直调 + 注入 fake）。
     *
     * 全部委托给 [dynamicInstaller]：真实实现会在「平台热装能力不可用」时调用 `restartInstaller`
     * （＝现状的 `installPluginUpdate`）；热装成功 / 需重启 / 失败分别经 [InstallCallbacks] 出去。
     */
    internal fun onMatchedUpdate(update: Any?, callbacks: InstallCallbacks, restartInstaller: () -> Unit) {
        dynamicInstaller(update, callbacks, restartInstaller)
    }

    /**
     * `installDynamically` 的返回值 → 结果三态（纯函数，单测直覆盖）。
     *
     * 平台语义（243 源码 `PluginDownloader.java:340-352`；263 字节码同构）：返回 false 时平台**已经**
     * 在内部回退调过 `install()`（已装但需重启）——所以 false 是 `RESTART` 而不是失败，
     * 更不许再调一次 `installPluginUpdate`（会双装）。
     */
    internal fun outcomeForDynamicInstall(appliedWithoutRestart: Boolean): InstallOutcome =
        if (appliedWithoutRestart) InstallOutcome.HOT else InstallOutcome.RESTART

    /**
     * 成功通知的文案 key（title / content）：`HOT` → `installedLive.*`（已生效、无需重启），
     * 其余 → `installed.*`（重启生效）。纯函数，单测直覆盖；通知结构与按钮不变。
     */
    internal fun successNotificationKeys(outcome: InstallOutcome): Pair<String, String> = when (outcome) {
        InstallOutcome.HOT -> "update.notification.installedLive.title" to "update.notification.installedLive.content"
        InstallOutcome.RESTART ->
            "update.notification.installed.title" to "update.notification.installed.content"
    }

    /**
     * 取 downloader（两代形态都覆盖，**全反射**，不编译期引用跨代互斥的 getter）：
     *
     * 1. `update.javaClass.getMethod("getPluginDownloader")` 命中（262/263）→ 用它；
     * 2. 没有该方法（243）→ [downloaderFactory] → `PluginDownloader.createDownloader(descriptor, null, null)`。
     *
     * @param descriptor 传给 [downloaderFactory] 的描述符（真实路径是 `update.pluginDescriptor`）。
     */
    internal fun acquireDownloader(update: Any, descriptor: Any?): Any? {
        val getter = runCatching { update.javaClass.getMethod("getPluginDownloader") }.getOrNull()
        if (getter != null) {
            val fromUpdate = runCatching { getter.invoke(update) }.getOrNull()
            if (fromUpdate != null) return fromUpdate
            LOG.info("marketplace hot install: Update.getPluginDownloader() returned null; creating downloader")
        }
        return runCatching { downloaderFactory(descriptor) }.onFailure {
            LOG.info("marketplace hot install: createDownloader failed — ${it.message}")
        }.getOrNull()
    }

    // ------------------------------------------------------------------
    // 真实实现（只在真实 IDE 中执行；单测全部走上面的 seam）
    // ------------------------------------------------------------------

    private fun openInIde(project: Project?, manifest: UpdateManifest) {
        directTrigger(project, manifest) { openPluginPageSafely(project) }
    }

    /**
     * 打开插件页的唯一入口（T2 回退 / T1 失败 / 安装失败共用）。
     *
     * [LinkageError]（未来某代删了该方法）只记日志：公开接口 [PluginManagerConfigurableService] 已经是
     * 最后一个可用入口，不再有第二级兜底可降。
     */
    private fun openPluginPageSafely(project: Project?) {
        try {
            pluginPageOpener(project)
        } catch (e: LinkageError) {
            LOG.warn("PluginManagerConfigurableService.showPluginConfigurableAndEnable 不可用，无法打开插件页", e)
        }
    }

    private fun showPluginPage(project: Project?) {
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

    /**
     * 默认回调：热替换成功 → 「已更新至版本 X，已立即生效」；已装需重启 → 「重启 IDE 后生效」；
     * 取消只记日志；失败回退打开插件页让用户手动重试。
     */
    internal fun defaultCallbacks(project: Project?, version: String?): InstallCallbacks = InstallCallbacks(
        onSuccess = { outcome ->
            if (outcome == InstallOutcome.HOT) {
                LOG.info("marketplace update hot-installed (version=$version, no restart required)")
            } else {
                LOG.info("marketplace update installed by IDE plugin manager (restart required, version=$version)")
            }
            notifyInstalled(project, outcome, version)
        },
        onCancel = { LOG.info("marketplace update cancelled by user") },
        onError = {
            LOG.warn("marketplace update failed in IDE plugin manager; falling back to plugin page")
            openPluginPageSafely(project)
        },
    )

    /**
     * 安装结果通知（结构与按钮不变：单条 INFORMATION 通知，不加动作按钮，只换文案 key）。
     *
     * `installedLive.*` 的 `{0}` 分别是插件名（title）与版本号（content），与
     * [StartupUpdateCheck.showInstalledLive] 同口径；`installed.*` 两键都无占位符，多传参被
     * `MessageFormat` 忽略。
     */
    private fun notifyInstalled(project: Project?, outcome: InstallOutcome, version: String?) {
        val (titleKey, contentKey) = successNotificationKeys(outcome)
        val pluginName = MpSqlVisualizerBundle.message("plugin.name")
        val versionText = version ?: ""
        runCatching {
            NotificationGroupManager.getInstance()
                .getNotificationGroup(StartupUpdateCheck.NOTIFICATION_GROUP_ID)
                .createNotification(
                    MpSqlVisualizerBundle.message(titleKey, pluginName),
                    MpSqlVisualizerBundle.message(contentKey, versionText),
                    NotificationType.INFORMATION,
                )
                .notify(project)
        }
    }

    // ------------------------------------------------------------------
    // 平台热装的真实实现（只在真实 IDE 里执行；单测全部走上面的 seam）
    // ------------------------------------------------------------------

    /**
     * 平台热装（T-MarketplaceHotUpdate 方案 A）：取 downloader → 后台任务
     * `prepareToInstall` → `installDynamically`。
     *
     * 能力面反射不到（未来代删改签名）/ 取不到 downloader → 落回 `restartInstaller`
     * （＝现状 `installPluginUpdate`，行为不变）。任何「已经调过 installDynamically」的分支都
     * **不再**调 `restartInstaller`（平台返回 false 时内部已回退 `install()`，再调会双装）。
     */
    private fun installUpdate(update: Any?, callbacks: InstallCallbacks, restartInstaller: () -> Unit) {
        val platformUpdate = update as? PluginUpdateStatus.Update
        val prepare = DynamicInstallApi.prepareToInstall
        val installDynamically = DynamicInstallApi.installDynamically
        if (platformUpdate == null || prepare == null || installDynamically == null) {
            LOG.info(
                "marketplace hot install unavailable" +
                    " (update=${platformUpdate != null}, prepareToInstall=${prepare != null}," +
                    " installDynamically=${installDynamically != null}) — using platform restart install",
            )
            restartInstaller()
            return
        }
        // 红线：只读四代都有的 pluginDescriptor；downloader 的取法见 acquireDownloader（全反射）
        val downloader = acquireDownloader(platformUpdate, platformUpdate.pluginDescriptor)
        if (downloader == null) {
            LOG.info("marketplace hot install unavailable: no PluginDownloader — using platform restart install")
            restartInstaller()
            return
        }
        startBackgroundInstall(downloader, prepare, installDynamically, callbacks, restartInstaller)
    }

    /**
     * 热装后台任务（形态同平台 `StandalonePluginUpdateChecker.installPluginUpdate`：null project、
     * 可取消）。`prepareToInstall` 是后台线程方法（243 源码 `ThreadingAssertions.assertBackgroundThread()`），
     * `Task.Backgroundable` 正好提供平台池线程；**`installDynamically` 必须回到 EDT 调**
     * （T-MarketplaceHotUpdateHotfix：263 的 `PluginDownloader.installDynamically` 内部走
     * `runWithModalProgressBlocking` → `LaterInvocator.enterModal`，断言 EDT only；243 平台自己也是在
     * `PluginInstallOperation.java:308/378` 的 `invokeAndWait` 里调它）。2026-12-25 真机 263 实测：
     * 留在后台线程调会抛 `Access is allowed from Event Dispatch Thread (EDT) only` → 落 T2 打开插件页。
     */
    private fun startBackgroundInstall(
        downloader: Any,
        prepare: Method,
        installDynamically: Method,
        callbacks: InstallCallbacks,
        restartInstaller: () -> Unit,
    ) {
        val task = object : Task.Backgroundable(
            /* project = */ null,
            /* title = */ MpSqlVisualizerBundle.message("update.task.download"),
            /* canBeCancelled = */ true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                indicator.isIndeterminate = true
                val prepared = try {
                    invokeUnwrapped(prepare, downloader, indicator) as? Boolean ?: false
                } catch (e: Throwable) {
                    if (FatalErrors.isFatal(e)) throw e
                    // 含 IOException（下载失败）与平台内部错误：都当「没装上」，回退 T2
                    LOG.info("marketplace hot install: prepareToInstall failed — ${e.message}")
                    false
                }
                if (!prepared) {
                    dispatchToEdt { callbacks.onError() }
                    return
                }
                val applied = try {
                    // T-MarketplaceHotUpdateHotfix：installDynamically 必须回 EDT 调（263 断言 EDT only）
                    runOnEdtAndWait {
                        invokeUnwrapped(installDynamically, downloader, null as JComponent?) as? Boolean ?: false
                    }
                } catch (e: Throwable) {
                    if (FatalErrors.isFatal(e)) throw e
                    // 平台只在内部回退 install() 之后才可能抛（IOException 来自 install()），
                    // 即「重启安装也失败」——按失败回退 T2，绝不重试 installPluginUpdate
                    LOG.warn("marketplace hot install: installDynamically failed — ${e.message}", e)
                    dispatchToEdt { callbacks.onError() }
                    return
                }
                LOG.info("marketplace hot install: installDynamically appliedWithoutRestart=$applied")
                dispatchToEdt { callbacks.onSuccess(outcomeForDynamicInstall(applied)) }
            }

            override fun onCancel() = callbacks.onCancel()
        }
        runCatching { ProgressManager.getInstance().run(task) }.onFailure {
            LOG.warn("marketplace hot install task did not start — using platform restart install", it)
            restartInstaller()
        }
    }

    /**
     * 结果回调派发：`ModalityState.nonModal()`（恒 write-safe），沿用 `DynamicInstallSupport` 的
     * 写安全派发口径（禁用 `ModalityState.any()`）；应用不可用时就地执行，别把结果丢掉。
     */
    private fun dispatchToEdt(block: () -> Unit) {
        val application = ApplicationManager.getApplication()
        if (application == null) {
            block()
            return
        }
        runCatching { application.invokeLater(Runnable { block() }, ModalityState.nonModal()) }
            .onFailure { block() }
    }

    /**
     * [edtRunner] 的默认实现：**有界**等 EDT（[EdtDispatch.invokeLaterAndWaitBounded]）。
     *
     * 为什么不用无超时的阻塞等（T-UserFreezeTriage，`convention/EdtBoundedWaitGuardTest` 形态守卫）：
     * 新锁模型下 EDT 上的写动作要等**所有非 EDT 线程的读锁**释放，第三方插件持读锁数秒到数分钟时，
     * 无超时的等待会把调用方线程一起挂死。已在 EDT / 无应用时 EdtDispatch 就地执行。
     * 超时返回 false 时回调体仍可能稍后由 EDT 执行——故 [runOnEdtAndWait] 按失败处理，绝不重试。
     */
    private fun defaultEdtRunner(block: () -> Unit) {
        EdtDispatch.invokeLaterAndWaitBounded(
            reason = "marketplace hot install: installDynamically 回 EDT",
            block = block,
        )
    }

    /**
     * EDT 派发 seam：默认 [defaultEdtRunner]（有界等 EDT）。
     * 单测注入 fake 断言「installDynamically 走的是 EDT 通道」而不触平台。
     */
    internal var edtRunner: ((() -> Unit) -> Unit) = { block -> defaultEdtRunner(block) }

    /**
     * 在 EDT 上执行并等结果（块内异常原样抛回调用方）。
     *
     * 为什么必须切 EDT：263 的 `PluginDownloader.installDynamically` 内部是
     * `runWithModalProgressBlocking` → `LaterInvocator.enterModal`，非 EDT 直接抛
     * `Access is allowed from Event Dispatch Thread (EDT) only`（2026-12-25 真机 263 实测）；
     * 243 平台自己也是在 `PluginInstallOperation.java:308/378` 的 `invokeAndWait` 里调它。
     *
     * 有界等待超时（块没在预算内跑完）**显式判失败**：抛 [IllegalStateException]，由
     * [startBackgroundInstall] 的 catch 分流到 `callbacks.onError()`。绝不在这里重试
     * `installDynamically`——按平台语义 `false` 已是「平台内部回退过 `install()`」，再调一次会双装。
     */
    internal fun <T> runOnEdtAndWait(block: () -> T): T {
        val holder = AtomicReference<Result<T>?>(null)
        edtRunner { holder.set(runCatching(block)) }
        val result = holder.get()
            ?: throw IllegalStateException(
                "marketplace hot install: EDT dispatch did not complete within the bounded wait budget",
            )
        return result.getOrThrow()
    }

    /** 反射调用并把 `InvocationTargetException` 拆包，让调用方能按真实异常（IOException 等）判读。 */
    private fun invokeUnwrapped(method: Method, target: Any?, vararg args: Any?): Any? = try {
        method.invoke(target, *args)
    } catch (e: java.lang.reflect.InvocationTargetException) {
        throw e.cause ?: e
    }

    /** [downloaderFactory] 的默认实现：反射 `PluginDownloader.createDownloader(descriptor, null, null)`。 */
    private fun createDownloaderReflectively(descriptor: Any?): Any? {
        val factory = DynamicInstallApi.createDownloader ?: return null
        if (descriptor == null) return null
        return invokeUnwrapped(factory, null, descriptor, null, null)
    }

    /**
     * 平台热装能力面（**全反射**，一次解析）。
     *
     * 为什么不用编译期直调：`com.intellij.openapi.updateSettings.impl.PluginDownloader` 虽在两代都
     * 没有类级 `@ApiStatus.Internal`（243 源码 `PluginDownloader.java:44`；263 `javap -v` 类级无标注），
     * 但它在 `.impl` 包下，而 Marketplace 的 `internalApiUsages` 一涨就会把本版本从 Warnings 判成
     * Problems（2026-12-21 实测，见 [PluginManagerConfigurableService] 那段）。全反射让本仓对这张
     * 能力面**零编译期引用**，同时天然满足「方法缺失就落回 `installPluginUpdate`」。
     *
     * 三个签名在 243 / 263 完全一致（243 源码 `177` / `340` / `391`，263 `javap` 同名同参）：
     * `createDownloader(IdeaPluginDescriptor, String, BuildNumber)`、
     * `prepareToInstall(ProgressIndicator)`、`installDynamically(JComponent)`。
     * 263 另有 `prepareToInstall(ProgressIndicator, boolean)` 与
     * `createDownloader(PluginUiModel, String, BuildNumber)` 两个 `@ApiStatus.Internal` 重载——这里按
     * **参数类型**精确取，不会误命中。
     */
    private object DynamicInstallApi {

        private const val DOWNLOADER_CLASS = "com.intellij.openapi.updateSettings.impl.PluginDownloader"
        private const val DESCRIPTOR_CLASS = "com.intellij.ide.plugins.IdeaPluginDescriptor"
        private const val BUILD_NUMBER_CLASS = "com.intellij.openapi.util.BuildNumber"

        /** `PluginDownloader.createDownloader(IdeaPluginDescriptor, String?, BuildNumber?)`（静态）。 */
        val createDownloader: Method? = runCatching {
            Class.forName(DOWNLOADER_CLASS).getMethod(
                "createDownloader",
                Class.forName(DESCRIPTOR_CLASS),
                String::class.java,
                Class.forName(BUILD_NUMBER_CLASS),
            )
        }.getOrNull()

        /** `PluginDownloader.prepareToInstall(ProgressIndicator)`（下载，仍走 pluginManager 端点）。 */
        val prepareToInstall: Method? = runCatching {
            Class.forName(DOWNLOADER_CLASS).getMethod("prepareToInstall", ProgressIndicator::class.java)
        }.getOrNull()

        /** `PluginDownloader.installDynamically(JComponent?)`（动态卸载 + 装载；false 时已内部回退 install）。 */
        val installDynamically: Method? = runCatching {
            Class.forName(DOWNLOADER_CLASS).getMethod("installDynamically", JComponent::class.java)
        }.getOrNull()
    }

    /**
     * T1 用的平台 checker 子类：只做「起查 + 命中判定 + 转交」。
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
            // T-MarketplaceHotUpdateHotfix2（2026-12-25 真机）：点击「立即安装」后**立刻**起一个后台任务
            // 跑平台侧更新检查（`updateCheck`，它本来就要求后台线程）。不用 `queueUpdateCheck`：
            // 那把检查挂在 `Alarm(updateDelay=2s)` 上、且要等 EDT 调度——IDE 刚启动忙的时候能把
            // 首屏拖到几十秒（真机日志：通知 12:25:39 → 平台 MarketplaceRequests 12:26:52 才发），
            // 用户侧表现成「点了没反应」。这里进度条在点击瞬间就出现，检查完再进下载任务。
            ProgressManager.getInstance().run(object : Task.Backgroundable(
                /* project = */ null,
                /* title = */ MpSqlVisualizerBundle.message("update.task.check"),
                /* canBeCancelled = */ true,
            ) {
                override fun run(indicator: ProgressIndicator) {
                    indicator.isIndeterminate = true
                    updateCheck { status ->
                        // 只用「是不是 Update」这一条判定（不写穷尽 when，各代子类数不同）
                        val update = status as? PluginUpdateStatus.Update
                        if (update != null && update.pluginDescriptor.version == manifest.version) {
                            // 方案 A：命中同版本 Update → 先试平台热装（installDynamically）；
                            // 只有平台能力面不可用时才落回 installPluginUpdate（现状重启路径）。
                            onMatchedUpdate(
                                update = update,
                                callbacks = callbacks,
                                restartInstaller = {
                                    // 平台重启安装的成功语义就是「已装，需重启」
                                    installPluginUpdate(
                                        update,
                                        { callbacks.onSuccess(InstallOutcome.RESTART) },
                                        callbacks.onCancel,
                                        callbacks.onError,
                                    )
                                },
                            )
                        } else {
                            // 版本不符 / 已是最新 / 检查失败 / 其它子类 —— 一律回退打开插件页
                            onFallback()
                        }
                        false
                    }
                }
            })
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
