package cn.song.mybatisplus.visualizer.update

import cn.song.mybatisplus.visualizer.config.PluginSettings
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import com.intellij.notification.BrowseNotificationAction
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.util.ui.RestartDialogImpl

/**
 * 启动自动检查（M28 → 内测通道改造）：`com.intellij.postStartupActivity`（每项目触发，应用级单次守卫）——
 *
 * 开关开（[PluginSettings.state.autoCheckUpdate]，默认关——稳定版由 Marketplace 推送）时**静默**
 * 后台检查 Gitee 更新通道：网络失败/清单异常/已是最新/已忽略版本一律不打扰，
 * 仅发现未忽略的可用更新弹通知——`[立即安装]` 后台下载安装（状态栏进度），结果分叉
 * （T-DynUpdate）：动态热替换成功通知「已更新并立即生效」（免重启）；回退脚本路径通知
 * 「重启 IDE 生效」（`[重启 IDE]` 动作 → [RestartDialogImpl.restartWithConfirmation]）；
 * `[忽略此版本]` 写入配置（仅抑制自动通知，手动检查不受影响）；`[稍后]` 关闭通知。
 *
 * 与设置页手动检查共用 [PluginUpdateRunner]（check/downloadAndInstall 同一编排）。
 */
class StartupUpdateCheck : ProjectActivity {

    override suspend fun execute(project: Project) {
        // T-HotUpdateSettingsGuard：借启动活动把热更新兜底服务拉起来（应用级单例，重复取无副作用）——
        // 动态装载时平台会对已开工程重跑启动活动，新代际据此订阅 DynamicPluginListener 并补做一次代际比对。
        runCatching { HotUpdateSettingsGuard.getInstance() }
        val settings = PluginSettings.getInstance()
        // 忽略版本快照：远端与本地两通道共用同一份（启动时定格，避免检查途中配置漂移）
        ignoredVersions = settings.state.ignoredUpdateVersions
        // 远端通道（M28 既有：autoCheckUpdate 门）
        if (shouldStartupCheck(settings.state.autoCheckUpdate, alreadyChecked)) {
            alreadyChecked = true
            ApplicationManager.getApplication().invokeLater {
                checkAndNotify(project)
            }
        }
        // 本地目录通道（T-LocalUpdateDir，D-2：配置目录即 opt-in；与远端并行独立，
        // autoCheckUpdate 关闭不影响本地检测）
        val localDir = settings.state.localUpdateDir
        if (shouldStartupCheckLocal(localDir, alreadyCheckedLocal)) {
            alreadyCheckedLocal = true
            ApplicationManager.getApplication().invokeLater {
                checkLocalAndNotify(project, localDir)
            }
        }
    }

    /**
     * 本地目录静默检测（T-LocalUpdateDir）：仅 Available 且版本未被忽略时弹通知；
     * 目录非法/为空/全是旧版本/列举失败一律静默（页面状态行承载原因，启动链不打扰）。
     */
    private fun checkLocalAndNotify(project: Project, dirRaw: String) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            null,
            MpSqlVisualizerBundle.message("update.task.check"),
            true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                val result = LocalPackageScanner.scan(
                    dirRaw,
                    PluginVersion.current(),
                    LocalPackageScanner.sharedCache,
                    runCatching { com.intellij.openapi.application.PathManager.getPluginsDir() }.getOrNull(),
                )
                if (result !is ScanResult.Available) return
                // 忽略守卫：该版本已被用户忽略 → 静默（与远端共用 ignoredUpdateVersions，D-7）
                if (isVersionIgnored(result.latest.version, ignoredVersions)) return
                ApplicationManager.getApplication().invokeLater {
                    // T-Perf-21：后台检查完成时项目可能已关闭——不向 disposed project 弹通知
                    if (project.isDisposed) return@invokeLater
                    showLocalAvailable(project, result.latest)
                }
            }
        })
    }

    /**
     * 「本地目录发现可用更新」通知（T-LocalUpdateDir）：立即安装（装本地文件，不走下载）/
     * 忽略此版本 / 稍后；无「查看发布页」动作（与网络来源无关）。
     */
    private fun showLocalAvailable(project: Project, pkg: LocalPackage) {
        val pluginName = MpSqlVisualizerBundle.message("plugin.name")
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                MpSqlVisualizerBundle.message("update.notification.title", pluginName),
                MpSqlVisualizerBundle.message("update.notification.local.content", pkg.version, pkg.fileName),
                NotificationType.INFORMATION,
            )
        // 点击先过期本通知：动作闭包持有旧 classloader 强引用（与远端 showAvailable 同纪律，T-DynUpdate）
        notification.addAction(NotificationAction.createSimple(MpSqlVisualizerBundle.message("update.notification.installNow")) {
            notification.expire()
            installLocalNow(project, pkg)
        })
        notification.addAction(NotificationAction.createSimple(MpSqlVisualizerBundle.message("update.notification.ignore")) {
            PluginSettings.getInstance().loadState(
                PluginSettings.getInstance().state.copy(
                    ignoredUpdateVersions = ignoreVersion(pkg.version, ignoredVersions),
                )
            )
            notification.expire()
        })
        notification.addAction(
            NotificationAction.createSimpleExpiring(MpSqlVisualizerBundle.message("update.notification.later")) { }
        )
        runCatching { notification.notify(project) }
    }

    /** 本地包后台安装（无下载段；三态收尾复用远端通道的完成/重启/失败通知）。 */
    private fun installLocalNow(project: Project, pkg: LocalPackage) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            null,
            MpSqlVisualizerBundle.message("update.task.download"),
            true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                val result = PluginUpdateRunner.installFromLocal(pkg, indicator)
                ApplicationManager.getApplication().invokeLater {
                    when (result) {
                        is PluginUpdateRunner.InstallResult.InstalledDynamic ->
                            showInstalledLive(project, result.version)
                        is PluginUpdateRunner.InstallResult.InstalledRestartRequired -> showInstalled(project)
                        is PluginUpdateRunner.InstallResult.Failed -> showInstallFailed(project, result.message)
                        // 本地通道不存在「包未发布」态（无 HTTP）——sealed 全覆盖占位
                        is PluginUpdateRunner.InstallResult.NotPublished -> Unit
                        // T-MultiCopy T2：同 id 多副本前置门拦下——本地通道同样只报警，不装作「已装」
                        is PluginUpdateRunner.InstallResult.BlockedByCopies -> showBlockedByCopies(project, result.dirs)
                    }
                }
            }
        })
    }

    /** 静默检查：仅 Available 且未被忽略时弹通知（UpToDate/Failure/忽略 → 静默）。 */
    private fun checkAndNotify(project: Project) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            null,
            MpSqlVisualizerBundle.message("update.task.check"),
            true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                val result = PluginUpdateRunner.check(PluginVersion.current())
                if (result !is PluginUpdateRunner.CheckResult.Available) return
                // 忽略守卫：该版本已被用户忽略 → 静默（仅抑制自动通知，手动检查不受影响）
                if (isVersionIgnored(result.manifest.version, ignoredVersions)) return
                ApplicationManager.getApplication().invokeLater {
                    // T-Perf-21：后台检查完成时项目可能已关闭——不向 disposed project 弹通知
                    if (project.isDisposed) return@invokeLater
                    showAvailable(project, result.manifest)
                }
            }
        })
    }

    /** 「发现可用更新」通知：标题带插件名（不含版本号，版本号放正文第一行）；立即安装 / 忽略此版本 / 稍后。 */
    private fun showAvailable(project: Project, manifest: UpdateManifest) {
        val pluginName = MpSqlVisualizerBundle.message("plugin.name")
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                // 标题只带插件名，不含版本号（版本号移到正文第一行）
                MpSqlVisualizerBundle.message("update.notification.title", pluginName),
                notificationContent(manifest),
                NotificationType.INFORMATION,
            )
        // T-DynUpdate：点击先过期本通知——动作闭包持有本类实例（旧 classloader），且通知在事件
        // 日志常驻；动态热替换后平台 GCWatcher 观察旧类加载器是否释放，这条强引用不摘，
        // 「插件未完全卸载」警告大概率被触发（实测）
        notification.addAction(NotificationAction.createSimple(MpSqlVisualizerBundle.message("update.notification.installNow")) {
            notification.expire()
            // T-UpdateMarketplaceViaIde：单一「立即安装」按钮按来源分流——Gitee 直装、正式版交 IDE 市场
            dispatchInstall(project, manifest)
        })
        notification.addAction(NotificationAction.createSimple(MpSqlVisualizerBundle.message("update.notification.ignore")) {
            // 忽略此版本：写入配置，仅抑制自动通知，手动检查不受影响
            PluginSettings.getInstance().loadState(
                PluginSettings.getInstance().state.copy(
                    ignoredUpdateVersions = ignoreVersion(manifest.version, ignoredVersions)
                )
            )
            notification.expire()
        })
        notification.addAction(
            NotificationAction.createSimpleExpiring(MpSqlVisualizerBundle.message("update.notification.later")) { }
        )
        // T-M28.4 → T-DynUpdate：Gitee 入口收敛为动作行「查看发布页」一个——正文末尾原内嵌
        // 同名链接与动作行重复（用户实测），正文链接已移除。
        // T-DepApi：setListener(URL_OPENING_LISTENER) 全平台标 deprecated——BrowseNotificationAction
        // （java.net.URL 构造，BrowsURLAction 语义封装）为现代等价物，243/253/262 javap 实证无弃用标记。
        notification.addAction(
            BrowseNotificationAction(
                MpSqlVisualizerBundle.message("update.notification.viewGitee"),
                UpdateSource.GITEE_RELEASES_URL,
            ),
        )
        runCatching { notification.notify(project) }
    }

    /**
     * 「立即安装」分发（T-UpdateMarketplaceViaIde，纯路由）：按清单来源决定安装通道——
     *
     * - [ManifestSource.GITEE] → [directInstallRunner]（自研下载安装，原行为不变）；
     * - [ManifestSource.MARKETPLACE] → [IdePluginMarketplaceRoute.route]（T1 直接触发 IDE 更新 →
     *   T2 打开插件页），**不再**走 `downloadAndInstall`（不碰网关下载 / 动态安装）。
     *
     * internal 供单测直接驱动（通知动作只是它的一个调用点，action 闭包需要真实平台通知）。
     */
    internal fun dispatchInstall(project: Project?, manifest: UpdateManifest) {
        when (IdePluginMarketplaceRoute.routeFor(manifest.source)) {
            IdePluginMarketplaceRoute.InstallRoute.DirectInstall -> directInstallRunner(project, manifest)
            IdePluginMarketplaceRoute.InstallRoute.IdePluginManager ->
                IdePluginMarketplaceRoute.route(project, manifest)
        }
    }

    /**
     * 直装通道 seam（T-UpdateMarketplaceViaIde）：默认走 [installDirect]（后台下载安装）；
     * 单测注入 fake 断言「Gitee 清单仍走下载安装」「市场清单一次都不调它」。
     */
    internal var directInstallRunner: (Project?, UpdateManifest) -> Unit =
        { project, manifest -> installDirect(project, manifest) }

    /** 后台下载安装（状态栏进度）；热生效 → 免重启通知，回退 → 重启通知，失败 → 错误通知。 */
    private fun installDirect(project: Project?, manifest: UpdateManifest) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            null,
            MpSqlVisualizerBundle.message("update.task.download"),
            true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                val result = PluginUpdateRunner.downloadAndInstall(manifest, indicator)
                ApplicationManager.getApplication().invokeLater {
                    when (result) {
                        is PluginUpdateRunner.InstallResult.InstalledDynamic ->
                            showInstalledLive(project, result.version)
                        is PluginUpdateRunner.InstallResult.InstalledRestartRequired -> showInstalled(project)
                        is PluginUpdateRunner.InstallResult.Failed -> showInstallFailed(project, result.message)
                        // T-DevUpdateChannel：sealed 新增 NotPublished（404/410）——启动通道同样不许甩异常原文。
                        // 沿用 WARNING 通知，正文重写友好文案；尾冒号是设置页链接行的引导符，通知里没有
                        // 后续链接行，去掉。
                        is PluginUpdateRunner.InstallResult.NotPublished -> showInstallFailed(
                            project,
                            MpSqlVisualizerBundle.message("settings.update.notPublished").trimEnd('：', ':'),
                        )
                        // T-MultiCopy T2：同 id 多副本前置门拦下（本次不卸载、不替换）——必须报警
                        // 而非静默（「装没装进去」正是 R3 的假象来源）
                        is PluginUpdateRunner.InstallResult.BlockedByCopies -> showBlockedByCopies(project, result.dirs)
                    }
                }
            }
        })
    }

    /** 「已更新并立即生效」通知（T-DynUpdate：动态热替换成功，无需重启）。 */
    private fun showInstalledLive(project: Project?, version: String) {
        val pluginName = MpSqlVisualizerBundle.message("plugin.name")
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                MpSqlVisualizerBundle.message("update.notification.installedLive.title", pluginName),
                MpSqlVisualizerBundle.message("update.notification.installedLive.content", version),
                NotificationType.INFORMATION,
            )
        runCatching { notification.notify(project) }
    }

    /** 「更新完成，重启生效」通知（动态链回退脚本路径时）：重启 IDE 动作（IDE 原生确认框，可选稍后）。 */
    private fun showInstalled(project: Project?) {
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                MpSqlVisualizerBundle.message("update.notification.installed.title"),
                MpSqlVisualizerBundle.message("update.notification.installed.content"),
                NotificationType.INFORMATION,
            )
            .addAction(NotificationAction.createSimple(MpSqlVisualizerBundle.message("update.notification.restart")) {
                RestartDialogImpl.restartWithConfirmation()
            })
        runCatching { notification.notify(project) }
    }

    /**
     * 「安装被同 id 多副本拦下」提示（T-MultiCopy T2）：前置门刻意不做卸载/替换（避免平台卸载
     * 被否决的半死态），所以本次**什么都没装**——必须让用户看见，不许静默。
     *
     * 两级出口：① [LOG] WARN 逐条打印副本目录（真机对账靠这条，日志里能直接抄路径去隔离）；
     * ② 走既有「安装失败」通用提示（复用 `settings.update.installFailed`，不新增 i18n key），
     * 正文带上副本目录清单，用户可据此手动移出 `plugins/` 后重试。副本表与「隔离并重试」按钮
     * 属 T3 车道，本批不加控件。
     */
    private fun showBlockedByCopies(project: Project?, dirs: List<String>) {
        LOG.warn(
            "dynamic install blocked by same-id plugin copies (count=${dirs.size}): " +
                dirs.joinToString(", "),
        )
        showInstallFailed(project, dirs.joinToString(", "))
    }

    private fun showInstallFailed(project: Project?, message: String) {
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                MpSqlVisualizerBundle.message("update.notification.failed.title"),
                MpSqlVisualizerBundle.message("settings.update.installFailed", message),
                // T-Perf-20：ERROR 红色 balloon 降 WARNING（全项目唯一 ERROR 通知清零；
                // 更新页 Failed 态渲染仍承载失败详情，用户主动重试入口不变）
                NotificationType.WARNING,
            )
        runCatching { notification.notify(project) }
    }

    companion object {
        const val NOTIFICATION_GROUP_ID = "cn.song.mybatisplus.visualizer.updates"

        private val LOG = Logger.getInstance(StartupUpdateCheck::class.java)

        /** 应用级单次守卫（postStartupActivity 每项目触发——一个会话只检查一次）。 */
        @Volatile
        private var alreadyChecked = false

        /** 本地目录通道的应用级单次守卫（T-LocalUpdateDir：会话内只检测一次）。 */
        @Volatile
        private var alreadyCheckedLocal = false

        /** 启动时读取的忽略版本列表快照（避免检查过程中配置被修改导致不一致）。 */
        @Volatile
        private var ignoredVersions: String = ""

        /** 启动检查决策（纯函数，单测覆盖）：开关关或本会话已检查 → 跳过。 */
        internal fun shouldStartupCheck(autoCheck: Boolean, alreadyChecked: Boolean): Boolean =
            autoCheck && !alreadyChecked

        /**
         * 启动本地检测决策（纯函数，T-LocalUpdateDir）：目录未配置或本会话已检测 → 跳过。
         * D-2：配置目录即视为开启（无独立开关）；远端 autoCheckUpdate 与此互不影响。
         */
        internal fun shouldStartupCheckLocal(dirRaw: String, alreadyCheckedLocal: Boolean): Boolean =
            dirRaw.isNotBlank() && !alreadyCheckedLocal

        /**
         * 通知内容：第一行版本号（`版本 2026.8.22-beta.1（Gitee 通道）`，市场胜出的载荷则标
         * `（Marketplace 通道）`——通道后缀必须与 [UpdateManifest.source] 对得上，见 T-更新通知通道文案），
         * 随后变更日志有序列表。T-DynUpdate：Gitee 入口收敛为动作行按钮，
         * 正文末尾原内嵌「查看 Gitee 发布页」链接与动作行重复已移除。纯函数（单测直接覆盖）。
         *
         * @param manifest 可用更新的清单（版本号 + 变更日志 + 来源通道）。
         */
        internal fun notificationContent(manifest: UpdateManifest): String {
            val versionLineKey = when (manifest.source) {
                ManifestSource.MARKETPLACE -> "update.notification.versionLine.marketplace"
                ManifestSource.GITEE -> "update.notification.versionLine"
            }
            val versionLine = MpSqlVisualizerBundle.message(versionLineKey, manifest.version)
            val titles = manifest.changeNotes?.lineSequence()
                ?.map { stripVersionPrefix(it.trim()) }
                ?.filter { it.isNotEmpty() }
                ?.toList()
                .orEmpty()
            val changeNotesHtml = if (titles.isEmpty()) {
                ""
            } else {
                "<ol>" + titles.take(maxTitleVersions).joinToString("") { item ->
                    val title = if (item.length > maxTitleLength) item.take(maxTitleLength) + "…" else item
                    "<li>" + title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</li>"
                } + "</ol>"
            }
            return versionLine + "<br>" + changeNotesHtml
        }

        /** 剥离行首版本号前缀（`v2026.8.15：` / `2026.8.15:`，容忍有无 v 与中英文冒号）。 */
        internal fun stripVersionPrefix(line: String): String =
            VERSION_PREFIX_REGEX.replace(line, "")

        private val VERSION_PREFIX_REGEX = Regex("""^v?\d{4}(\.\d{1,2}){1,3}\s*[:：]\s*""")

        private val maxTitleVersions = 8
        private val maxTitleLength = 60
    }
}
