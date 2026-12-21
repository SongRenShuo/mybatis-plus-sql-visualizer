package cn.song.mybatisplus.visualizer.config

import cn.song.mybatisplus.visualizer.update.Copies
import cn.song.mybatisplus.visualizer.update.DevUpdateMode
import cn.song.mybatisplus.visualizer.update.IdePluginMarketplaceRoute
import cn.song.mybatisplus.visualizer.update.IdeRestartPrompt
import cn.song.mybatisplus.visualizer.update.LocalPackage
import cn.song.mybatisplus.visualizer.update.LocalPackageScanner
import cn.song.mybatisplus.visualizer.update.LocalUpdateDir
import cn.song.mybatisplus.visualizer.update.ManifestSource
import cn.song.mybatisplus.visualizer.update.PluginCopies
import cn.song.mybatisplus.visualizer.update.PluginCopy
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.CheckResult
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner.InstallResult
import cn.song.mybatisplus.visualizer.update.PluginUpdateSourceSync
import cn.song.mybatisplus.visualizer.update.PluginVersion
import cn.song.mybatisplus.visualizer.update.ScanResult
import cn.song.mybatisplus.visualizer.update.UpdateManifest
import cn.song.mybatisplus.visualizer.update.UpdateSource
import cn.song.mybatisplus.visualizer.update.UpdateSourceHosts
import cn.song.mybatisplus.visualizer.update.UpdateSourceMigration
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import cn.song.mybatisplus.visualizer.util.SafeBrowser
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.project.Project
import com.intellij.ui.components.labels.LinkLabel
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.JScrollPane

/**
 * 设置页「更新」分区（M28）：当前版本 / 启动自动检查开关 / 检查更新 / 下载并安装 /
 * 重启提示——状态机渲染（Idle→Checking→UpToDate|Available→Downloading→Installed|Failed）。
 *
 * 异步流程全部经 [PluginUpdateRunner]（check/downloadAndInstall），本类只做 UI 编排与
 * 渲染（网络/平台安装不在本类）；测试可直接调用 [renderCheck]/[renderInstall] 驱动状态
 * （仿 ShortcutEditor 的组件内嵌模式，随语言切换经 [updateTexts] 刷新）。
 */
class UpdateSection(private val settings: PluginSettings) : JPanel(GridBagLayout()) {

    /** 分区状态（internal 供测试断言；状态渲染集中 [renderState]）。 */
    internal var state: State = State.Idle
        private set

    internal enum class State {
        Idle,
        Checking,
        UpToDate,
        Available,
        Downloading,
        Installed,
        InstalledLive,

        /**
         * T-MultiCopy T2：安装被「同 id 多副本」前置门拦下——本次不卸载/不替换，什么都没装。
         * 与 [Failed] 分开：不是「装坏了」，而是「为了不装成半死态，先不装」；载荷见 [blockedCopyDirs]。
         */
        BlockedByCopies,
        Failed,
    }

    /**
     * 本次（最近一次）检查走的通道（T-DevUpdateChannel / T-LocalUpdateDir）：决定读哪个来源
     * 与状态行后缀。LOCAL = 本地安装包目录（T-LocalUpdateDir）。
     */
    internal enum class Channel { STABLE, PREVIEW, LOCAL }

    /** 最近一次检查所用通道（渲染时给状态行加「（开发版通道）」「（本地目录）」后缀）。 */
    internal var channel: Channel = Channel.STABLE
        private set

    /**
     * 平台「更新来源」记账的三态（T-ChannelBridge T5）。
     *
     * 三态是**用户决策面**，不是实现细节：平台每个插件只留一条来源、且来源之间不能串
     *（计划 §2.1/§2.7 V1），所以「来源 = 自定义仓库」意味着**市场正式版已经被排除**——这一点
     * 必须让用户看得见，否则他只会觉得「插件页怎么没有更新按钮」。
     */
    internal enum class SourceKind {
        /** Marketplace 语义（`createMarketplacePluginUpdateSourceId()`；正式版由插件页推送）。 */
        MARKETPLACE,

        /** 某个自定义仓库（我们自己写的 Gitee 内测仓库，或企业/用户自己配的仓库）。 */
        CUSTOM,

        /** 未登记（平台记账里没有这个插件 → 插件页挂「无法更新插件」黄字）。 */
        MISSING,
    }

    /**
     * T-UpdateMarketplaceViaIde L2：本次「下载并安装」已把正式版更新移交给 IDE 插件市场
     *（点了按钮但本类不下载、不安装）。用于在 [State.Available] 状态行补一句说明——
     * 否则用户点了按钮看不到任何变化（设置页不会自己关）。下次检查时清空。
     */
    private var marketplaceHandoff: Boolean = false

    private var pendingManifest: UpdateManifest? = null

    /** T-LocalUpdateDir：本地通道的待装包（[runInstall] 按通道分流取用）。 */
    internal var pendingLocalPackage: LocalPackage? = null
        private set

    private var failureReason: String? = null

    /** T-DevUpdateChannel：最近一次安装失败是否「包还没发布」（404/410，友好文案 + 发布页链接）。 */
    private var notPublished: Boolean = false

    /**
     * T-MultiCopy T2：最近一次安装被「同 id 多副本」前置门拦下时探测到的副本目录
     * （[State.BlockedByCopies] 的载荷）。enum 状态带不了数据，沿用本类既有旁路字段纪律
     * （同 [failureReason] / [notPublished]）。
     *
     * T3：这份读数是**副本表**的行来源（最多渲染 [MAX_COPY_ROWS] 条，其余折成「等 N 项」），
     * 也是「隔离并重试」只动哪几份副本的**白名单**——按钮不碰用户没被拦在这儿的目录。
     */
    internal var blockedCopyDirs: List<String> = emptyList()
        private set

    /** R62：最近一次检查失败的分类（渲染文案与兜底链接可见性分流）。 */
    private var failureKind: PluginUpdateRunner.FailureKind? = null

    /**
     * T-MultiCopy T3：最近一次「隔离并重试」失败的原因（null = 没失败过）。
     * 与 [failureReason] 分开：隔离失败时状态仍是 [State.BlockedByCopies]（副本还在原地，安装还是没做），
     * 文案要在副本表这一支里叠加显示，而不是走「更新失败」那支。
     */
    private var quarantineFailure: String? = null

    /**
     * 本次安装前自动隔离了几份副本（T-MultiCopy T3+，来自
     * [PluginUpdateRunner.InstallResult.InstalledRestartRequired.quarantinedCopies]）。
     *
     * 用途只有一件：**把「为什么还要重启」说清**。平台在启动时就把副本描述符登记进内存插件集，
     * 隔离只移动磁盘文件，所以这一场会话必然重启一次——真机 17:30 实证
     * `new plugins state did not meet expectations … was included in the module graph`。
     * 大于 0 时状态行追加一句解释，否则不改变原有文案。
     */
    private var restartQuarantinedCopies: Int = 0

    /**
     * 检查编排 seam（T-M28.1）：测试注入 fake 不触网；默认走 [PluginUpdateRunner.check] 真实实现。
     * 与按钮绑定配套——交互测试经 doClick 驱动全链路。
     *
     * T-DevUpdateChannel：入参为本通道实际读取的清单 URL（正式=update.json / 开发版=preview.update.json），
     * 测试据此断言分流；既有 `{ calls++; … }` 注入写法（忽略入参）继续有效。
     */
    internal var checkRunner: (String) -> PluginUpdateRunner.CheckResult =
        { url -> PluginUpdateRunner.check(PluginVersion.current(), url) }

    /** 下载安装编排 seam（T-M28.1：测试注入 fake；默认真实实现，indicator 驱动进度条）。 */
    internal var installRunner: (UpdateManifest, ProgressIndicator?) -> PluginUpdateRunner.InstallResult =
        { manifest, indicator -> PluginUpdateRunner.downloadAndInstall(manifest, indicator) }

    /**
     * 正式版 Marketplace 安装路由 seam（T-UpdateMarketplaceViaIde L2）：测试注入 fake 断言
     * 「市场来源点了按钮不调 [installRunner]，而是走 IDE 插件市场」；默认真实
     * [IdePluginMarketplaceRoute.route]（T1 直接触发 → T2 打开插件页）。
     *
     * 与 [installRunner] 同风格：可注入、可断言、不真调平台。
     */
    internal var marketplaceRouteRunner: (Project?, UpdateManifest) -> Unit =
        { project, manifest -> IdePluginMarketplaceRoute.route(project, manifest) }

    /** 重启回调 seam（T-M28.1：测试注入 fake 不弹重启确认框）。 */
    internal var restartAction: () -> Unit = { IdeRestartPrompt.restartWithConfirmation() }

    /**
     * 本地目录扫描编排 seam（T-LocalUpdateDir）：测试注入 fake 不触盘；默认真实扫描。
     * 入参为目录原文（[localDirField] 当前文本），产出 [ScanResult]——状态行与状态机共用同一读数。
     */
    internal var localScanRunner: (String) -> ScanResult =
        { dir -> LocalPackageScanner.scan(dir, PluginVersion.current(), LocalPackageScanner.sharedCache, platformPluginsDir()) }

    /** 本地安装编排 seam（T-LocalUpdateDir：测试注入 fake 不触平台安装；默认真实 [PluginUpdateRunner.installFromLocal]）。 */
    internal var localInstallRunner: (LocalPackage, ProgressIndicator?) -> PluginUpdateRunner.InstallResult =
        { pkg, indicator -> PluginUpdateRunner.installFromLocal(pkg, indicator) }

    /**
     * 副本体检 seam（T-MultiCopy T3）：隔离前重新取一次「当前到底有哪些同 id 副本」。
     * 默认 [PluginCopies.detect]（只读文件系统）；测试注入 fake 不触盘。
     */
    internal var copiesDetector: () -> Copies = { PluginCopies.detect() }

    /**
     * 隔离 seam（T-MultiCopy T3）：把待隔离副本移出插件根，返回隔离落点根。
     * 默认 [PluginCopies.quarantine]（真实移动，失败抛 `SecurityException`/`IOException`，
     * 由 [runQuarantineAndRetry] 转成状态行文案——**不吞异常**）；测试注入 fake 断言入参。
     */
    internal var copiesQuarantiner: (List<PluginCopy>) -> java.nio.file.Path = { others -> PluginCopies.quarantine(others) }

    /**
     * 打开目录 seam（T-LocalUpdateDir：测试注入断言）。
     *
     * 默认走平台 [com.intellij.ide.actions.RevealFileAction.openFile]——它按操作系统的
     * **文件管理器**打开路径；此前用 `BrowserUtil.open(file: URI)` 在 Windows 上是**静默无效**
     * （真机 2026-11-12 反馈「点打开没反应」：浏览器不处理目录 URI，失败也不抛）。
     */
    internal var localDirectoryOpener: (java.nio.file.Path) -> Unit = { dir ->
        com.intellij.ide.actions.RevealFileAction.openFile(dir.toFile())
    }

    private fun platformPluginsDir(): java.nio.file.Path? =
        runCatching { com.intellij.openapi.application.PathManager.getPluginsDir() }.getOrNull()

    internal val versionLabel = JBLabel()
    internal val autoCheckCheck = JCheckBox()
    internal val checkButton = JButton()

    // ------------------------------------------------------------------
    // 本地安装包目录（T-LocalUpdateDir）：控件 + 校验状态行 + 防抖
    // ------------------------------------------------------------------

    internal val localDirField = JBTextField(26)

    /** 行内标签（面板统一标签列装不下嵌套行，这里自带一个；搜索索引经同 key 配对，SettingsPanelSearchableGuardTest）。 */
    internal val localDirLabel = JBLabel()

    internal val browseLocalDirButton = JButton()
    internal val openLocalDirButton = JButton()
    internal val localCheckButton = JButton()

    /** 目录合法性/扫描状态行（EDT 单点渲染 [renderLocalDirStatus]；动态文案，不进搜索索引）。 */
    internal val localDirStatusLabel = JBLabel(" ")

    /** 最近一次扫描读数（语言切换 [updateTexts] 重渲染状态行用；null = 尚未扫过）。 */
    private var lastLocalScan: ScanResult? = null

    /** 输入防抖（EDT 单发定时器；[disposeUiResources] 必须停掉，防面板销毁后回调写 UI）。 */
    private val localDirDebounceTimer = javax.swing.Timer(LOCAL_DIR_DEBOUNCE_MS) { validateLocalDirAsync() }.apply {
        isRepeats = false
    }

    /**
     * 本地安装包目录行容器（标签 + 字段 + 浏览 + 打开 + 检测；状态行单独一行，见 [localDirStatusLabel]）。
     *
     * T-UpdateDiagnosticsLayout（方案 A）：从一行 FlowLayout 拆成「标签在上 / 输入框撑满 + 三个按钮在右」——
     * 原先 5 个控件挤一行，窗口窄一点就折行（用户截图实证 P3）。控件本身与监听不变。
     */
    internal val localDirRow = JPanel(BorderLayout(8, 2)).apply {
        isOpaque = false
        add(localDirLabel, BorderLayout.NORTH)
        add(localDirField, BorderLayout.CENTER)
        add(
            JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                add(browseLocalDirButton)
                add(openLocalDirButton)
                add(localCheckButton)
            },
            BorderLayout.EAST,
        )
    }

    /**
     * 「更新来源」行（T-UpdateSource T4 落地；T-ChannelBridge T5 升级为三态）：
     * 平台 `pluginUpdateSources.xml` 里本插件的来源记账如实显示——
     * [SourceKind.MARKETPLACE] / [SourceKind.CUSTOM]（host）/ [SourceKind.MISSING]。
     *
     * 为什么显示**平台记账**而不是我们的自定义通道：T-UpdateSource 的黄字判据就是这条账
     *（`getPluginUpdateSourceId(id) == null` → 「无法更新插件。请选择其安装来源」），与自研更新器
     * 读 `update/update.json` 是两套账。用户在这里能一眼确认「平台认为它从哪儿更新」。
     *
     * 三态而不是原样倒 URL（T5）：来源决定了**用户还能不能收到市场正式版**——平台给每个插件只留一条
     * 来源且来源之间不能串（计划 §2.1/§2.7 V1）。原样显示 `https://gitee.com/…/plugins.xml` 时用户
     * 看不出「我已经被排除在 Market 之外」，三态文案把这个后果说出来。
     */
    internal val sourceLabel = JBLabel(" ")

    /** 「修复来源」按钮（未登记时可见）：同步记账 → 就地刷新状态行，不用等平台自己自愈。 */
    internal val fixSourceButton = JButton()

    /**
     * 「改用市场更新」出口（T5，计划 §五 T5「只留一个出口」）：
     * **只在来源是我们自己写的 [UpdateSourceHosts.REPO_URL] 时可见/可用**——其它自定义 host 是
     * 用户/企业的域（计划 §八），插件不替他们决定；未登记态的出口是隔壁的 [fixSourceButton]。
     *
     * 点击调 T3 的同一个迁移函数（[UpdateSourceMigration.migrate]，幂等、只改写 REPO_URL 一个值），
     * 成功后就地刷新来源行——改来源不需要重启（计划 §2.7 V3/V4），所以不整页重建。
     *
     * 刻意**不做**「只用内测」反向出口（评审 M8）：那个场景不存在，内网/离线要锁 Gitee 用系统属性
     * `-Dmpvs.update.source=custom`（见 `update/UpdateSourcePolicy.kt`，不进 UI）。
     */
    internal val switchToMarketplaceButton = JButton()

    /** 来源行容器（标签自带，同 [localDirRow] 的内嵌标签形态）。 */
    internal val sourceRow = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
        isOpaque = false
        add(sourceLabel)
        add(fixSourceButton)
        add(switchToMarketplaceButton)
    }

    /**
     * 静默升级提示行（T5，计划 §4.1 最后一行 + §五 T5）：
     * 「来源 = Marketplace 且当前运行的是 `-beta.N`」时说明两件事——平台更新按钮给的是稳定版；
     * 开启平台自动更新时，IDE 可能**自动**把内测版换成更高的正式版，用户会某天发现「我不在内测了」。
     *
     * 为什么用不可编辑的 [JBTextArea] 而不是 JBLabel：这句话要换行才读得下去（长句 + 一条属性名），
     * 多行只读文案在仓库里的既有形态就是它（同 [copiesListLabel] / [notesArea]）；顺带也不会被
     * `SettingsPanelSearchableGuardTest` 当成「搜不到的设置项」——它不是设置，是披露。
     */
    internal val silentUpgradeHint = JBTextArea(2, 42).apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        isOpaque = false
        border = null
        isVisible = false
        // 披露文案不是正文：走平台「上下文帮助」灰（T-UiHintGray，2026-12-10 用户真机反馈），
        // 与 McpConfigurable / PluginSettingsPanelSections 的既有灰字口径一致
        foreground = UIUtil.getContextHelpForeground()
    }

    /**
     * 内测提示条的**摘要行**（T-UpdateDiagnosticsLayout 方案 A：整段三行提示横在版本行下方把页面撑散，
     * 见计划 P2）。默认只显示这一行 + 「展开全文」链接，点开后 [silentUpgradeHint] 才现身。
     *
     * 摘要只是**折叠态的入口文案**，[silentUpgradeHint] 的全文一个字都不删不改
     *（`UpdateSectionTest.testBetaHintOnlyForMarketplaceWithBetaVersion` 逐字断言它）。
     */
    internal val hintSummaryLabel = JBLabel(MpSqlVisualizerBundle.message("settings.update.hint.summary"))

    /** 「展开全文 / 收起」链接（折叠条的唯一交互入口；文案在 [renderSilentUpgradeHint] 与点击回调里切换）。 */
    internal val hintToggleLink = LinkLabel<Any>(MpSqlVisualizerBundle.message("settings.update.hint.expand"), null) { _, _ ->
        toggleHintExpanded()
    }

    /** 折叠态是否已展开（默认折叠；每次重渲染从折叠起跑，见 [renderSilentUpgradeHint]）。 */
    private var hintExpanded = false

    /** 全文容器：折叠时整块隐藏（[silentUpgradeHint] 自身的 isVisible 仍只表示「是否内测版」）。 */
    private val hintDetailPanel = JPanel(BorderLayout()).apply {
        isOpaque = false
        isVisible = false
        add(silentUpgradeHint, BorderLayout.CENTER)
    }

    /**
     * 内测提示条（浅黄底 + 细边框的整块提示条）：摘要 + 展开链接 + 可折叠全文。
     * 底色/边框取 `JBColor.namedColor`（深浅主题各一档），不写死颜色。
     */
    internal val hintBanner = JPanel(BorderLayout(0, 4)).apply {
        isOpaque = true
        background = HINT_BANNER_BACKGROUND
        border = JBUI.Borders.compound(
            JBUI.Borders.customLine(HINT_BANNER_BORDER, 1),
            JBUI.Borders.empty(6, 10),
        )
        isVisible = false
        add(
            JPanel(BorderLayout(8, 0)).apply {
                isOpaque = false
                add(hintSummaryLabel, BorderLayout.CENTER)
                add(hintToggleLink, BorderLayout.EAST)
            },
            BorderLayout.NORTH,
        )
        add(hintDetailPanel, BorderLayout.CENTER)
    }

    /**
     * 来源读取 seam（T4：测试注入 fake，不触平台内部服务）。
     * 默认读真实记账（[PluginUpdateSourceSync.currentHost]，内部 runCatching 兜底，不抛）。
     */
    internal var currentSourceHost: () -> String? = { PluginUpdateSourceSync.currentHost() }

    /** 来源修复 seam（T4：测试注入 fake 断言参数与调用次数；默认走同一套 [PluginUpdateSourceSync.apply]）。 */
    internal var sourceFixer: (String?) -> PluginUpdateSourceSync.Outcome = { host ->
        PluginUpdateSourceSync.apply(host)
    }

    /**
     * 自定义仓库可达性 seam（T4/T3：修复时决定写自定义 host 还是回落 Marketplace）。
     * 默认 [UpdateSourceHosts.reachable]（3s 超时 HEAD）；测试注入 fake 不触网。
     */
    internal var sourceReachability: (String) -> Boolean = { url -> UpdateSourceHosts.reachable(url) }

    /**
     * 「改用市场更新」出口的迁移 seam（T5）：默认调 T3 的同一个 [UpdateSourceMigration.migrate]——
     * 幂等、只改写 [UpdateSourceHosts.REPO_URL] 一个值、`custom` 策略下不动（回滚档）。
     * 测试注入 fake 断言「点一下确实走了迁移」且不触平台服务。
     */
    internal var sourceMigrator: () -> UpdateSourceMigration.Result = { UpdateSourceMigration.migrate() }

    /**
     * 运行版本 seam（T5 静默升级提示的触发判据）：默认读自身 `META-INF/plugin.xml`
     *（[PluginVersion.current]，非打包/异常环境返回 null）。测试注入 `-beta.N` 版本。
     */
    internal var runningVersion: () -> String? = { PluginVersion.current() }

    /** 最近一次读到的来源 host（null = 未登记）；语言切换 rebuild 按它重渲染，不重打平台服务。 */
    private var lastSourceHost: String? = null

    /** 来源三态判定（纯函数；null/空白 = 未登记）。host 等价口径沿用 [PluginUpdateSourceSync.sameHost]。 */
    internal fun sourceKindOf(host: String?): SourceKind {
        val trimmed = host?.trim()
        if (trimmed.isNullOrEmpty()) return SourceKind.MISSING
        return if (PluginUpdateSourceSync.sameHost(trimmed, PluginUpdateSourceSync.MARKETPLACE_HOST)) {
            SourceKind.MARKETPLACE
        } else {
            SourceKind.CUSTOM
        }
    }

    /**
     * 来源行文案（三态 → 一句人话；[renderUpdateSource] 与单测共用，纯函数）。
     *
     * 反向验证锚点（T5）：把这里改成恒返回 `settings.update.source.marketplace`（忽略 [host]）后，
     * `UpdateSectionTest.testSourceRowThreeStates` 应**恰 1 条**转红——其余来源相关用例要么只断言
     * 行为（按钮可见性/迁移 seam），要么用「点前点后文本相同」的写法，不受显示口径影响。
     */
    internal fun sourceTextOf(host: String?): String {
        val prefix = MpSqlVisualizerBundle.message("settings.update.source") + ": "
        return prefix + when (sourceKindOf(host)) {
            SourceKind.MARKETPLACE -> MpSqlVisualizerBundle.message("settings.update.source.marketplace")
            // host 已在 sourceKindOf 里判过非空白，这里 trim 只为去掉记账里可能带的尾随空白
            SourceKind.CUSTOM ->
                MpSqlVisualizerBundle.message("settings.update.source.custom", host?.trim().orEmpty())
            SourceKind.MISSING -> MpSqlVisualizerBundle.message("settings.update.source.missing")
        }
    }

    /**
     * 「检测更新（开发版）」按钮（T-DevUpdateChannel）：构造即隐藏，`DevUpdateMode.isEnabled()`
     * 为真时可见。构造之后的可见性**只由 [applyDevVisibility] 决定**（[updateTexts] 与解锁回调
     * 都走它），不在别处直接赋值——否则语言切换 rebuild 会把按钮弄丢。
     */
    internal val checkPreviewButton = JButton().apply { isVisible = false }

    internal val statusLabel = JBLabel()
    internal val progressBar = JProgressBar()
    internal val notesArea = JBTextArea(5, 42)
    internal val installButton = JButton()
    internal val installedLabel = JBLabel()
    internal val restartButton = JButton()

    // ------------------------------------------------------------------
    // 同 id 多副本（T-MultiCopy T3）：副本表 + 「隔离并重试」
    // ------------------------------------------------------------------

    /** 副本表标题（「发现 N 份同 id 插件副本，本次未执行替换」；N = [blockedCopyDirs] 条数）。 */
    internal val copiesTitleLabel = JBLabel()

    /**
     * 副本目录清单（最多 [MAX_COPY_ROWS] 行，超出折成「等 N 项」）。
     *
     * 为什么用不可编辑的 [JBTextArea] 而不是列表控件：这些路径是**读数**不是可选项——用户在这一行
     * 要看到「到底哪几个目录在捣乱」，选中/滚动都不该被引入；多行 label 在 GridBag 里会被压成一行。
     */
    internal val copiesListLabel = JBTextArea(3, 42)

    /** 「隔离并重试」按钮（[State.BlockedByCopies] 时可见、可点）。 */
    internal val quarantineCopiesButton = JButton()

    /** 副本表容器（标题 + 目录清单 + 按钮 + 隔离结果行）。 */
    internal val copiesContainer = JPanel(BorderLayout(0, 4)).apply {
        isOpaque = false
        isVisible = false
        add(copiesTitleLabel, BorderLayout.NORTH)
        add(copiesListLabel, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
            isOpaque = false
            add(quarantineCopiesButton)
        }, BorderLayout.SOUTH)
    }

    /** 变更日志标题（T-M28.4：标题行 = 左标题 + 右 Gitee 发布页链接）。 */
    internal val notesTitleLabel = JBLabel().apply { name = "notesTitle" }

    /** 变更日志 → Gitee 发布页链接（用户要求可点击跳转）。 */
    internal val giteeLink = LinkLabel<Any>(MpSqlVisualizerBundle.message("settings.update.viewOnGitee"), null) { _, _ ->
        SafeBrowser.browse(UpdateSource.GITEE_RELEASES_URL)
    }

    private val notesContainer = JPanel(BorderLayout(0, 2)).apply {
        add(JPanel(BorderLayout(8, 0)).apply {
            add(notesTitleLabel, BorderLayout.WEST)
            add(giteeLink, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(JScrollPane(notesArea).apply {
            border = UIUtil.getTextFieldBorder()
            isVisible = false
        }, BorderLayout.CENTER)
    }

    private val doneContainer = JPanel(BorderLayout(8, 0)).apply {
        add(installedLabel, BorderLayout.WEST)
        add(restartButton, BorderLayout.EAST)
    }

    /** T-ErrReport：需求池报告入口（手动形态对话框 + 需求池网页链接）。 */
    internal val reportProblemButton = JButton()

    /** 需求池网页直达链接（浏览反馈/投票/进度）。 */
    internal val feedbackPoolLink = LinkLabel<Any>("", null) { _, _ ->
        SafeBrowser.browse(cn.song.mybatisplus.visualizer.feedback.FeedbackApi.SITE_BASE + "/about/feedback")
    }

    private val feedbackContainer = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
        isOpaque = false
        add(reportProblemButton)
        add(feedbackPoolLink)
    }

    /**
     * R62：通道 404 态兜底链接行（Marketplace + Gitee Releases，SafeBrowser 打开）。
     * 仅 `Failure(CHANNEL_MISSING)` 且检查失败时可见——网络态不给（通道本身没断，
     * 给链接是误导）；常量复用 [UpdateSource.MARKETPLACE_URL]（本任务新增）与
     * [UpdateSource.GITEE_RELEASES_URL]（既有）。
     */
    internal val fallbackLinksContainer = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
        isOpaque = false
        isVisible = false
        add(
            LinkLabel<Any>(MpSqlVisualizerBundle.message("settings.update.fallback.marketplace"), null) { _, _ ->
                SafeBrowser.browse(UpdateSource.MARKETPLACE_URL)
            },
        )
        add(
            LinkLabel<Any>(MpSqlVisualizerBundle.message("settings.update.fallback.gitee"), null) { _, _ ->
                SafeBrowser.browse(UpdateSource.GITEE_RELEASES_URL)
            },
        )
    }

    /**
     * 诊断与维护卡片的内容槽（T-UpdateDiagnosticsLayout）：缓存 / 构建号 / 导入导出三行的控件都在
     * [PluginSettingsPanel] 手里（缓存计数、导入导出动作、面板级状态行），由设置面板填进来；
     * 本类只负责把它摆在卡片 2 与底部行之间。
     *
     * **声明位置有讲究**：Kotlin 属性初始化器按声明顺序执行，而 [buildLayout] 在下面的 `init` 里跑，
     * 所以槽位必须声明在 `init` 之前——放后面会在构造期取到 null（`Container.add(null)` 直接 NPE）。
     */
    internal val diagnosticsSlot = JPanel(BorderLayout()).apply { isOpaque = false }

    init {
        notesArea.isEditable = false
        notesArea.lineWrap = true
        notesArea.wrapStyleWord = true
        // T-MultiCopy T3：副本目录清单是读数（路径可能很长，自动换行 + 不可编辑 + 背景跟面板）
        copiesListLabel.isEditable = false
        copiesListLabel.lineWrap = true
        copiesListLabel.wrapStyleWord = true
        copiesListLabel.isOpaque = false
        copiesListLabel.border = null
        // T-M28.1：三按钮事件绑定（此前缺失——用户实测点击检查更新无反应；测试盲区：只测渲染未测交互）
        checkButton.addActionListener { runCheck(Channel.STABLE) }
        checkPreviewButton.addActionListener { runCheck(Channel.PREVIEW) }
        installButton.addActionListener { runInstall() }
        restartButton.addActionListener { restartIde() }
        // T-LocalUpdateDir：本地目录行交互（浏览/打开/检测 + 输入防抖校验）
        browseLocalDirButton.addActionListener { browseLocalDir() }
        openLocalDirButton.addActionListener { openLocalDir() }
        localCheckButton.addActionListener { runCheck(Channel.LOCAL) }
        // T-UpdateSource T4：未登记时的一键修复（后台同步 + 就地刷新，绝不阻塞 EDT）
        fixSourceButton.addActionListener { runFixUpdateSource() }
        // T-ChannelBridge T5：来源是我们自己写的 Gitee 时的唯一出口——改回市场更新
        switchToMarketplaceButton.addActionListener { runSwitchToMarketplace() }
        // T-MultiCopy T3：隔离多出来的副本 → 自动重跑一次安装（全程 BGT，不占 EDT）
        quarantineCopiesButton.addActionListener { runQuarantineAndRetry() }
        localDirField.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = scheduleLocalDirValidation()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = scheduleLocalDirValidation()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = scheduleLocalDirValidation()
        })
        // T-ErrReport：报告问题（手动形态，无异常预填）
        reportProblemButton.addActionListener {
            cn.song.mybatisplus.visualizer.feedback.FeedbackReporting.openManualDialog()
        }
        buildLayout()
        resetState()
        updateTexts()
    }

    /** 输入防抖入口：重置单发定时器（400ms 内连续输入只触发最后一次，计划 §3.5）。 */
    private fun scheduleLocalDirValidation() {
        localDirDebounceTimer.stop()
        localDirDebounceTimer.start()
    }

    // ------------------------------------------------------------------
    // 布局（T-UpdateDiagnosticsLayout 方案 A：三张分组卡片 + 底部一行）
    // ------------------------------------------------------------------

    private fun buildLayout() {
        val gbc = GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            anchor = GridBagConstraints.WEST
            insets = Insets(2, 0, 2, 0)
        }
        fun row(component: javax.swing.JComponent) {
            gbc.gridx = 0
            gbc.gridy++
            gbc.weightx = 1.0
            gbc.fill = GridBagConstraints.HORIZONTAL
            add(component, gbc)
        }

        // 卡片 1：版本与更新（版本行 / 来源行 / 内测提示条 / 进度 / 副本表 / 变更日志 / 安装完成 / 兜底链接）
        row(buildVersionCard())
        // 卡片 2：本地安装包（目录输入行 + 状态行）
        row(buildLocalPackageCard())
        // 卡片 3：诊断与维护（内容由设置面板填进 [diagnosticsSlot]）
        row(diagnosticsSlot)
        // 底部一行：抢先体验勾选（左）+ 报告问题/需求池（右）
        row(buildFooterRow())
        // 底部占位（与设置页整体一致：内容顶置）
        gbc.gridy++
        gbc.weighty = 1.0
        gbc.fill = GridBagConstraints.BOTH
        add(JPanel(), gbc)
    }

    /** 卡片 1「版本与更新」：两列行（左标签列 + 右控件列）与整行块混排。 */
    private fun buildVersionCard(): JPanel {
        val content = JPanel(GridBagLayout())
        val g = GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            anchor = GridBagConstraints.WEST
            insets = Insets(2, 0, 2, 0)
        }
        fun fullRow(component: JComponent) {
            g.gridx = 0
            g.gridwidth = 2
            g.weightx = 1.0
            g.fill = GridBagConstraints.HORIZONTAL
            content.add(component, g)
            g.gridy++
        }

        // 版本行：左标签列沿用「版本信息」（搜索索引 settings.update.versionInfo 那条要有真实控件
        // 可定位，否则成为「搜得到跳不到」的幽灵项）；右列 = 版本号 + 状态 + 右侧按钮。
        // versionLabel 自带「当前版本: 」前缀，故不再叠一个同义小标签。
        g.gridx = 0
        g.gridwidth = 1
        g.weightx = 0.0
        g.anchor = GridBagConstraints.NORTHWEST
        content.add(JBLabel(MpSqlVisualizerBundle.message("settings.update.versionInfo")), g)
        g.gridx = 1
        g.weightx = 1.0
        g.fill = GridBagConstraints.HORIZONTAL
        g.anchor = GridBagConstraints.WEST
        content.add(buildVersionRow(), g)
        g.gridy++
        // T-UpdateSource T4：更新来源行（版本行正下方——平台认为「从哪儿更新」与版本同读）
        fullRow(sourceRow)
        // T-ChannelBridge T5 + T-UpdateDiagnosticsLayout：静默升级提示收成一条可展开的提示条
        fullRow(hintBanner)
        fullRow(progressBar)
        // T-MultiCopy T3：同 id 多副本的副本表 + 「隔离并重试」（仅 BlockedByCopies 态可见）
        fullRow(copiesContainer)
        fullRow(notesContainer)
        fullRow(doneContainer)
        // R62：通道 404 兜底链接行（仅该态可见）
        fullRow(fallbackLinksContainer)
        // 标签列定宽：与卡片 3 的左列对齐（英文「Version info」较窄，150 逻辑像素两语都够）
        (content.layout as GridBagLayout).columnWidths = intArrayOf(JBUI.scale(150), 0)
        return updateCard("settings.update.card.version", "settings.update.card.version.sub", content)
    }

    /**
     * 版本行（当前版本号 + 状态 + 右侧按钮）。
     *
     * 用 BorderLayout 而不是单个 FlowLayout：按钮固定靠右，窗口变窄时只有中间的状态文字折行
     *（原布局是五个控件挤一个 FlowLayout，窄一点按钮就被挤到下一行，见计划 P3）。
     */
    private fun buildVersionRow(): JPanel = JPanel(BorderLayout(8, 0)).apply {
        isOpaque = false
        add(
            JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                add(versionLabel)
                add(statusLabel)
            },
            BorderLayout.CENTER,
        )
        add(
            JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
                isOpaque = false
                add(checkButton)
                add(checkPreviewButton)
                add(installButton)
            },
            BorderLayout.EAST,
        )
    }

    /** 卡片 2「本地安装包」：目录输入行 + 状态行（各自独立一行）。 */
    private fun buildLocalPackageCard(): JPanel {
        val content = JPanel(GridBagLayout())
        val g = GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            anchor = GridBagConstraints.WEST
            insets = Insets(2, 0, 2, 0)
        }
        fun fullRow(component: JComponent) {
            g.gridx = 0
            g.gridwidth = 2
            g.weightx = 1.0
            g.fill = GridBagConstraints.HORIZONTAL
            content.add(component, g)
            g.gridy++
        }
        // T-LocalUpdateDir：本地安装包目录行（输入行与状态行拆开——原布局挤在版本行下面一片）
        fullRow(localDirRow)
        fullRow(localDirStatusLabel)
        return updateCard("settings.update.card.local", "settings.update.card.local.sub", content)
    }

    /** 底部一行：抢先体验勾选（左）+ 报告问题/需求池（右，弱化链接行）。 */
    private fun buildFooterRow(): JPanel = JPanel(BorderLayout(8, 0)).apply {
        isOpaque = false
        add(autoCheckCheck, BorderLayout.WEST)
        add(feedbackContainer, BorderLayout.EAST)
    }

    // ------------------------------------------------------------------
    // 状态机渲染
    // ------------------------------------------------------------------

    /** 检查结果渲染（EDT；测试直接调用）。 */
    internal fun renderCheck(result: CheckResult) {
        notPublished = false
        // 新一次检查落地：上一次「已移交 IDE 插件市场」的说明必须清掉
        marketplaceHandoff = false
        when (result) {
            is CheckResult.Available -> {
                pendingManifest = result.manifest
                notesArea.text = renderNotes(result.manifest)
                // T-LocalUpdateDir：远端通道独占「变更日志 + Gitee 链接」表头；本地通道渲染时另设
                notesTitleLabel.text = MpSqlVisualizerBundle.message("settings.update.changelog")
                giteeLink.isVisible = true
                state = State.Available
            }
            CheckResult.UpToDate -> {
                pendingManifest = null
                state = State.UpToDate
            }
            is CheckResult.Failure -> {
                pendingManifest = null
                state = State.Failed
                failureReason = result.message
                failureKind = result.kind
            }
        }
        renderState()
    }

    /**
     * 本地扫描结果 → 状态机渲染（T-LocalUpdateDir，EDT；测试直接调用）。
     * DirInvalid/Empty/NoValidPackage/Failed 都归 [State.Failed]（failureReason 用结构化原因，
     * failureKind 置 null 走通用 checkFailed 分支）；Available 时置 [pendingLocalPackage]，
     * 日志区显示本地包详情行（无 changeNotes，不放 Gitee 链接）。
     */
    internal fun renderLocalCheck(result: ScanResult) {
        notPublished = false
        failureKind = null
        marketplaceHandoff = false
        pendingManifest = null
        pendingLocalPackage = null
        when (result) {
            ScanResult.Disabled -> {
                state = State.Idle
                renderState()
                return
            }
            is ScanResult.Available -> {
                pendingLocalPackage = result.latest
                notesArea.text = MpSqlVisualizerBundle.message(
                    "settings.update.local.package",
                    result.latest.fileName,
                    renderFileSize(result.latest.sizeBytes),
                )
                notesTitleLabel.text = MpSqlVisualizerBundle.message("settings.update.local.package.title")
                giteeLink.isVisible = false
                state = State.Available
            }
            is ScanResult.UpToDate -> state = State.UpToDate
            is ScanResult.DirInvalid -> {
                state = State.Failed
                failureReason = describeLocalDirCheck(result.check)
            }
            is ScanResult.Empty -> {
                state = State.Failed
                failureReason = MpSqlVisualizerBundle.message("settings.update.local.empty")
            }
            is ScanResult.NoValidPackage -> {
                state = State.Failed
                failureReason = MpSqlVisualizerBundle.message("settings.update.local.noValid", result.skipped)
            }
            is ScanResult.Failed -> {
                state = State.Failed
                failureReason = result.reason
            }
        }
        renderState()
    }

    /** 目录合法性/扫描状态行渲染（EDT 单点；只动 [localDirStatusLabel]，不翻状态机）。 */
    internal fun renderLocalDirStatus(result: ScanResult) {
        lastLocalScan = result
        val status: String
        when (result) {
            ScanResult.Disabled -> {
                localDirStatusLabel.text = MpSqlVisualizerBundle.message("settings.update.local.disabled")
                localDirStatusLabel.toolTipText = null
                // 「未设置（此项关闭）」是说明而非读数：同样走上下文帮助灰（T-UiHintGray）
                localDirStatusLabel.foreground = UIUtil.getContextHelpForeground()
                // T-UpdateDiagnosticsLayout：说明态不带徽章边框（从其它态切过来时清掉旧边框）
                localDirStatusLabel.border = null
                return
            }
            is ScanResult.DirInvalid -> status = describeLocalDirCheck(result.check)
            is ScanResult.Empty -> status = MpSqlVisualizerBundle.message("settings.update.local.empty")
            is ScanResult.NoValidPackage -> status = MpSqlVisualizerBundle.message("settings.update.local.noValid", result.skipped)
            is ScanResult.UpToDate -> status = MpSqlVisualizerBundle.message(
                "settings.update.local.ready.upToDate", result.total, result.latest.version,
            )
            is ScanResult.Available -> status = MpSqlVisualizerBundle.message(
                "settings.update.local.ready", result.total, result.latest.version,
            )
            is ScanResult.Failed -> status = result.reason
        }
        localDirStatusLabel.text = status
        localDirStatusLabel.toolTipText = buildLocalStatusTooltip(result)
        // 扫描读数（「已找到 N 个安装包」等）是正文，回到常规前景色——避免从 Disabled 态
        // 切过来时残留灰（T-UiHintGray）。T-UpdateDiagnosticsLayout：同时按扫描结果徽章化
        //（最新=绿、有可用包=蓝、目录/包不合格=红），文本一个字不改。
        applyStatusTone(
            localDirStatusLabel,
            when (result) {
                is ScanResult.Available -> StatusTone.INFO
                is ScanResult.UpToDate -> StatusTone.SUCCESS
                is ScanResult.DirInvalid, is ScanResult.Empty,
                is ScanResult.NoValidPackage, is ScanResult.Failed -> StatusTone.ERROR
                ScanResult.Disabled -> StatusTone.NEUTRAL
            },
        )
    }

    /** 状态行 tooltip：跳过明细 + 截断提示（计划 §3.3 规则 2「不静默吞」）。 */
    private fun buildLocalStatusTooltip(result: ScanResult): String? {
        val samples = when (result) {
            is ScanResult.NoValidPackage -> result.skippedSamples
            else -> emptyList()
        }
        val truncated = when (result) {
            is ScanResult.NoValidPackage -> result.truncated
            is ScanResult.UpToDate -> result.truncated
            is ScanResult.Available -> result.truncated
            else -> false
        }
        val parts = buildList {
            if (samples.isNotEmpty()) {
                add(MpSqlVisualizerBundle.message("settings.update.local.skippedDetail", samples.joinToString("；")))
            }
            if (truncated) {
                add(MpSqlVisualizerBundle.message("settings.update.local.truncated", LocalPackageScanner.MAX_CANDIDATES))
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** DirCheck 各态 → 面向用户的一句原因（i18n）。 */
    private fun describeLocalDirCheck(check: LocalUpdateDir.DirCheck): String = when (check) {
        LocalUpdateDir.DirCheck.Disabled ->
            MpSqlVisualizerBundle.message("settings.update.local.disabled")
        is LocalUpdateDir.DirCheck.InvalidPath ->
            MpSqlVisualizerBundle.message("settings.update.local.invalidPath", check.reason)
        LocalUpdateDir.DirCheck.EnvVarUnsupported ->
            MpSqlVisualizerBundle.message("settings.update.local.envVar")
        LocalUpdateDir.DirCheck.Relative ->
            MpSqlVisualizerBundle.message("settings.update.local.relative")
        LocalUpdateDir.DirCheck.NotFound ->
            MpSqlVisualizerBundle.message("settings.update.local.notFound")
        LocalUpdateDir.DirCheck.Inaccessible ->
            MpSqlVisualizerBundle.message("settings.update.local.inaccessible")
        LocalUpdateDir.DirCheck.NotDirectory ->
            MpSqlVisualizerBundle.message("settings.update.local.notDirectory")
        LocalUpdateDir.DirCheck.NotReadable ->
            MpSqlVisualizerBundle.message("settings.update.local.notReadable")
        LocalUpdateDir.DirCheck.InsidePluginsDir ->
            MpSqlVisualizerBundle.message("settings.update.local.insidePluginsDir")
        is LocalUpdateDir.DirCheck.Ok -> ""
    }

    /** 文件大小展示（KB/MB 一位小数；与通道无关的纯展示）。 */
    private fun renderFileSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format("%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /**
     * 输入防抖到期：BGT 跑一遍扫描（合法性 + 包发现），EDT 回渲染状态行 + **写穿持久化**
     * （T-LocalDirPersist：合法目录与删空即存，不依赖 OK/Apply——真机 2026-11-14 反馈
     * 「每次都需要调」的根因是主流程没有任何保存点）。
     * 只动 [localDirStatusLabel] 与 localUpdateDir 配置，**不翻状态机**。
     */
    private fun validateLocalDirAsync() {
        val dirRaw = localDirField.text
        com.intellij.openapi.application.ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { localScanRunner(dirRaw) }.getOrElse {
                ScanResult.Failed(it.message ?: it.toString())
            }
            // 写穿值在 BGT 决议（需要 FS 判定，禁上 EDT）；null = 错误态不写穿
            val persistValue: String? = when (result) {
                is ScanResult.DirInvalid, is ScanResult.Failed -> null
                ScanResult.Disabled -> ""
                else ->
                    // Available/UpToDate/Empty/NoValidPackage ⇒ 目录层已判 Ok；重取归一路径
                    (LocalUpdateDir.parse(dirRaw, platformPluginsDir()) as? LocalUpdateDir.DirCheck.Ok)?.dir?.toString()
            }
            com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                // 不按 isDisplayable 丢弃：面板在懒加载的配置页里可能尚未挂载，丢弃会让状态行
                // 永久停在旧读数（真机 2026-11-12 症状之一）。设置文本本身无副作用。
                renderLocalDirStatus(result)
                persistValue?.let { writeThrough(it) }
            }
        }
    }

    /**
     * 写穿持久化（T-LocalDirPersist）：换引用强制落盘（照 apply 的实证纪律——原地改可能
     * 不被 XmlSerializer 检测到），幂等（同值不触发持久化周期），并把归一值回写输入框
     * 使 `isModified` 归零（路径已落盘，无「待应用」的东西）。
     */
    private fun writeThrough(normalized: String) {
        if (normalized == settings.state.localUpdateDir) return
        settings.loadState(settings.state.copy(localUpdateDir = normalized))
        if (localDirField.text != normalized) {
            localDirField.text = normalized
        }
    }

    /** 浏览目录（照抄 browseAutoSavePath 形态：只选目录，起始 user.home）；选完立即校验，不等防抖。 */
    private fun browseLocalDir() {
        val descriptor = com.intellij.openapi.fileChooser.FileChooserDescriptor(
            false, true, false, false, false, false,
        ).withTitle(MpSqlVisualizerBundle.message("settings.update.localDir.browse.tip"))
        val baseDir = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
            .findFileByIoFile(java.io.File(System.getProperty("user.home")))
        val dir = com.intellij.openapi.fileChooser.FileChooser.chooseFile(descriptor, null, baseDir)
        if (dir != null) {
            localDirDebounceTimer.stop()
            localDirField.text = dir.path
            validateLocalDirAsync()
        }
    }

    /**
     * 打开目录（配置合法才开）。失败不再静默：异常与「平台没开成」都写回状态行，
     * 用户能区分「路径不对」与「系统没响应」。
     */
    private fun openLocalDir() {
        val check = LocalUpdateDir.parseWithPlatformPluginsDir(localDirField.text)
        if (check !is LocalUpdateDir.DirCheck.Ok) {
            renderLocalDirStatus(ScanResult.DirInvalid(check))
            return
        }
        runCatching { localDirectoryOpener(check.dir) }
            .onFailure { localDirStatusLabel.text = it.message ?: it.toString() }
    }

    /**
     * 持久化值：可解析则存归一路径（`~` 展开后、normalize 过），错误态存 trim 原文——
     * 重开页面后状态行仍能按原文报出原因（计划 §3.1）。
     */
    internal fun normalizedDirForPersist(): String {
        val raw = localDirField.text.trim()
        val check = LocalUpdateDir.parseWithPlatformPluginsDir(raw)
        return if (check is LocalUpdateDir.DirCheck.Ok) check.dir.toString() else raw
    }

    /** 面板销毁钩子（[PluginSettingsPanel.disposeResources] 调用）：停防抖定时器防销毁后回写。 */
    internal fun disposeUiResources() {
        localDirDebounceTimer.stop()
    }

    // ------------------------------------------------------------------
    // 更新来源行（T-UpdateSource T4 状态如实显示 + 一键修复；T-ChannelBridge T5 三态 + 出口 + 提示）
    // ------------------------------------------------------------------

    /** 重读平台记账并渲染来源行（[resetState] / 修复后调用；EDT）。 */
    internal fun refreshUpdateSource() {
        lastSourceHost = runCatching { currentSourceHost() }.getOrNull()
        renderUpdateSource(null)
    }

    /**
     * 来源行渲染（EDT 单点）。[outcome] 非空 = 刚跑完修复/迁移，直接采用其结果（不再重读平台服务，
     * 避免「写成功但读侧慢一拍」把状态画回旧值）；null = 按 [lastSourceHost] 缓存重渲染
     *（语言切换 [updateTexts] 走这条，与 localDirStatusLabel 的 P-3 钉子同源）。
     *
     * 三个控件都由**同一个 host 读数**驱动，不各自读一次平台服务：
     * 状态行（三态文案）、修复按钮（未登记才有）、改用市场按钮（只有我们自己写的 Gitee 才有）、
     * 静默升级提示（Marketplace + `-beta.N`）。
     */
    internal fun renderUpdateSource(outcome: PluginUpdateSourceSync.Outcome? = null) {
        val host = when (outcome) {
            is PluginUpdateSourceSync.Outcome.Applied -> outcome.host
            is PluginUpdateSourceSync.Outcome.AlreadySet -> outcome.host
            // 写失败/服务缺失/探测失败：记账仍是空的（或仍是旧值），按「未登记」如实显示并留着修复按钮
            is PluginUpdateSourceSync.Outcome.Failed -> null
            PluginUpdateSourceSync.Outcome.Unavailable -> null
            PluginUpdateSourceSync.Outcome.Unsupported -> null
            is PluginUpdateSourceSync.Outcome.ProbeFailed -> null
            null -> lastSourceHost
        }
        lastSourceHost = host
        // 服务缺失（243 等旧平台没有 PluginUpdateSourceService）时必须**说明为什么点了没变化**，
        // 否则「修复来源」看起来就是个坏按钮（2026-12-08 沙盒真机反馈）。
        // T-SourceProbe262 T3 把这句话拆两档：平台**确实**没能力（类缺失 / 能力开关关闭）才说
        // 「不支持登记」；服务在却对不上方法形态属**我们**的探测失败，说「探测失败，详见 idea.log」
        // 并保留「修复来源」可重试——旧代码把后者也打成「不支持」，把用户劝退在一个能修的故障上。
        val unsupported = outcome is PluginUpdateSourceSync.Outcome.Unavailable ||
            outcome is PluginUpdateSourceSync.Outcome.Unsupported
        val probeFailed = outcome is PluginUpdateSourceSync.Outcome.ProbeFailed
        val stateSuffix = when {
            unsupported -> " · " + MpSqlVisualizerBundle.message("settings.update.source.unsupported")
            probeFailed -> " · " + MpSqlVisualizerBundle.message("settings.update.source.probeFailed")
            else -> ""
        }
        sourceLabel.text = sourceTextOf(host) + stateSuffix
        // T-ChannelBridge T5（评审定稿）：提示按**当前态**给，一段话讲三种态会让用户读 80% 无关内容；
        // 「市场被排除」这个后果只在自定义态成立，写在别的态就是噪音（工具提示同理，别让悬停也念错）。
        sourceLabel.toolTipText = MpSqlVisualizerBundle.message(
            when {
                unsupported -> "settings.update.source.unsupported.tip"
                probeFailed -> "settings.update.source.probeFailed.tip"
                else -> when (sourceKindOf(host)) {
                    SourceKind.MARKETPLACE -> "settings.update.source.tip.marketplace"
                    SourceKind.CUSTOM -> "settings.update.source.tip.custom"
                    SourceKind.MISSING -> "settings.update.source.tip.missing"
                }
            },
        )
        fixSourceButton.isVisible = host == null
        fixSourceButton.isEnabled = host == null
        // T5 出口：只在我们自己写的 Gitee 来源上给——别人的自定义 host 不越权（计划 §八），
        // 未登记态的出口是 fixSourceButton（补一条 Marketplace），两态互斥。
        val canSwitchToMarketplace = PluginUpdateSourceSync.sameHost(host, UpdateSourceHosts.REPO_URL)
        switchToMarketplaceButton.isVisible = canSwitchToMarketplace
        switchToMarketplaceButton.isEnabled = canSwitchToMarketplace
        // T5 静默升级提示：来源已回到 Marketplace、而当前跑的是 -beta.N 时，用户随时可能被平台的
        // 自动更新换成正式版（计划 §4.1 最后一行）——这句话必须在他还没被换掉时就能看到。
        renderSilentUpgradeHint(host)
    }

    /**
     * 静默升级提示的可见性/文案（EDT；[renderUpdateSource] 末尾调用，语言切换亦经此重渲染）。
     *
     * 触发条件两个都要满足：来源 = Marketplace（否则平台压根不会推正式版）且运行版本是 `-beta.N`
     *（正式版用户没有「不在内测了」这回事，多一句只会变成噪音）。
     */
    private fun renderSilentUpgradeHint(host: String?) {
        val beta = sourceKindOf(host) == SourceKind.MARKETPLACE && isBetaChannelVersion(runningVersion())
        silentUpgradeHint.isVisible = beta
        silentUpgradeHint.text = if (beta) MpSqlVisualizerBundle.message("settings.update.source.betaHint") else ""
        // T-UpdateDiagnosticsLayout：整条提示（摘要 + 展开全文）由 [hintBanner] 承载；折叠态只显示
        // 一行摘要，全文在 [hintDetailPanel] 里。每次重渲染都从折叠起跑——否则「上次展开过，切了
        // 来源再回来还是展开的」，语言切换也不会把展开态带进新语言。
        hintBanner.isVisible = beta
        hintExpanded = false
        hintDetailPanel.isVisible = false
        hintToggleLink.text = MpSqlVisualizerBundle.message("settings.update.hint.expand")
    }

    /** 内测提示条「展开全文 / 收起」（折叠条的唯一点击入口；只动自身显隐，不碰状态机）。 */
    private fun toggleHintExpanded() {
        hintExpanded = !hintExpanded
        hintDetailPanel.isVisible = hintExpanded
        hintToggleLink.text = MpSqlVisualizerBundle.message(
            if (hintExpanded) "settings.update.hint.collapse" else "settings.update.hint.expand",
        )
        revalidate()
        repaint()
    }

    /**
     * 「改用市场更新」出口（T5）：后台线程调 T3 的同一个迁移函数，EDT 就地刷新来源行——**不整页重建**
     *（改来源不需要重启：平台文案与 `PluginUpdateSourceFilter` 的流式重算已证，计划 §2.7 V3/V4）。
     *
     * 成功（[UpdateSourceMigration.Result.Migrated]）按迁移的写入值直接渲染，不重读平台服务——
     * 与 [runFixUpdateSource] 同一条「写成功但读侧慢一拍」纪律。没改成（策略是 `custom` 的回滚档 /
     * 服务不可用 / 写失败）就如实重读一次：行上显示什么，就是账本里真实的样子，按钮保持可点可重试。
     */
    private fun runSwitchToMarketplace() {
        switchToMarketplaceButton.isEnabled = false
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { sourceMigrator() }.getOrElse { failure ->
                UpdateSourceMigration.Result.Skipped(failure.message ?: failure.toString())
            }
            ApplicationManager.getApplication().invokeLater {
                if (isDisplayable) {
                    if (result is UpdateSourceMigration.Result.Migrated) {
                        // migrate() 的写入值恒为 Marketplace 语义（apply(null)），不拼 host 字符串
                        renderUpdateSource(
                            PluginUpdateSourceSync.Outcome.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
                        )
                    } else {
                        refreshUpdateSource()
                    }
                    revalidate()
                    repaint()
                }
            }
        }
    }

    /**
     * 一键修复来源（T4）：后台线程做可达性预检 + 记账同步，EDT 回渲染——**不阻塞 EDT**
     *（预检默认 3s 超时，即便有缓存也不在 EDT 上打网络）。
     *
     * 与安装路径同一套优先级（计划 §4.1 保护 1）：自定义仓库清单可达才写它，否则回落 Marketplace。
     */
    private fun runFixUpdateSource() {
        fixSourceButton.isEnabled = false
        ApplicationManager.getApplication().executeOnPooledThread {
            val host = if (sourceReachability(UpdateSourceHosts.REPO_URL)) UpdateSourceHosts.REPO_URL else null
            val outcome = runCatching { sourceFixer(host) }.getOrElse { failure ->
                PluginUpdateSourceSync.Outcome.Failed(failure.message ?: failure.toString())
            }
            ApplicationManager.getApplication().invokeLater {
                if (isDisplayable) {
                    renderUpdateSource(outcome)
                    revalidate()
                    repaint()
                }
            }
        }
    }

    /** 日志区内容：changeNotes + 兼容性警告（sinceBuild 高于当前 IDE 构建时提示不阻塞）。 */
    private fun renderNotes(manifest: UpdateManifest): String = buildString {
        append(manifest.changeNotes ?: "—")
        val current = currentBuildMajor()
        if (manifest.warnsIncompatible(current)) {
            append("\n").append(
                MpSqlVisualizerBundle.message("settings.update.incompatible", manifest.sinceBuild, current)
            )
        }
    }

    /** 当前 IDE 构建主号（如 `243`）；读取失败返回 null。 */
    private fun currentBuildMajor(): Int? =
        Regex("^\\d+").find(ApplicationInfo.getInstance().build.asStringWithoutProductCode())
            ?.value?.toIntOrNull()

    /**
     * 安装结果渲染（EDT；测试直接调用）。五分支：热生效 / 回退重启 / 未发布（404 友好态）/
     * 多副本拦下（T-MultiCopy T2）/ 失败（保留 pendingManifest 区分文案）。
     */
    internal fun renderInstall(result: InstallResult) {
        failureReason = (result as? InstallResult.Failed)?.message
        notPublished = result is InstallResult.NotPublished
        blockedCopyDirs = (result as? InstallResult.BlockedByCopies)?.dirs.orEmpty()
        restartQuarantinedCopies = (result as? InstallResult.InstalledRestartRequired)?.quarantinedCopies ?: 0
        // 新一次安装结果落地：上一次隔离失败的痕迹必须清掉，否则重试成功后还挂着旧报错
        quarantineFailure = null
        state = when (result) {
            is InstallResult.InstalledDynamic -> State.InstalledLive
            is InstallResult.InstalledRestartRequired -> State.Installed
            is InstallResult.NotPublished -> State.Failed
            is InstallResult.BlockedByCopies -> State.BlockedByCopies
            is InstallResult.Failed -> State.Failed
        }
        renderState()
    }

    private fun renderState() {
        val s = state
        val done = s == State.Installed || s == State.InstalledLive
        checkButton.isEnabled = !done && s != State.Checking && s != State.Downloading
        checkPreviewButton.isEnabled = checkButton.isEnabled
        localCheckButton.isEnabled = checkButton.isEnabled
        installButton.isVisible = s == State.Available || s == State.Downloading
        installButton.isEnabled = s == State.Available
        restartButton.isVisible = s == State.Installed
        installedLabel.isVisible = s == State.Installed
        progressBar.isVisible = s == State.Downloading
        progressBar.isIndeterminate = true
        notesContainer.isVisible = s == State.Available
        doneContainer.isVisible = s == State.Installed
        // T-MultiCopy T3：副本表只在「本次被多副本拦下」时出现；按钮始终可点（隔离失败必须能重试）
        copiesContainer.isVisible = s == State.BlockedByCopies
        quarantineCopiesButton.isEnabled = s == State.BlockedByCopies
        if (s == State.BlockedByCopies) renderCopiesList()
        when (s) {
            State.Checking -> statusLabel.text = MpSqlVisualizerBundle.message("settings.update.checking")
            State.UpToDate -> statusLabel.text = MpSqlVisualizerBundle.message("settings.update.upToDate")
            State.Available -> statusLabel.text = buildString {
                // T-更新通知通道文案：远端载荷按来源分流通道标注（市场胜出时装的是 Marketplace 包，
                // 与 Gitee 清单载荷共用一行会重犯「市场包标 Gitee 通道」的失真）；本地包无网络来源，
                // pendingLocalPackage 分支保持原 key 不带通道标注
                append(
                    if (pendingLocalPackage == null && pendingManifest?.source == ManifestSource.MARKETPLACE) {
                        MpSqlVisualizerBundle.message("settings.update.available.marketplace", pendingVersion() ?: "?")
                    } else {
                        MpSqlVisualizerBundle.message("settings.update.available", pendingVersion() ?: "?")
                    },
                )
                // T-UpdateMarketplaceViaIde L2：点了「下载并安装」已移交给 IDE 插件市场，本页不再下载
                if (marketplaceHandoff && pendingLocalPackage == null &&
                    pendingManifest?.source == ManifestSource.MARKETPLACE
                ) {
                    append('\n').append(MpSqlVisualizerBundle.message("settings.update.marketplace.handoff"))
                }
            }
            State.Downloading -> statusLabel.text = MpSqlVisualizerBundle.message("settings.update.downloading")
            State.Installed -> statusLabel.text = buildString {
                append(MpSqlVisualizerBundle.message("settings.update.installed"))
                if (restartQuarantinedCopies > 0) {
                    append('\n').append(
                        MpSqlVisualizerBundle.message(
                            "settings.update.installed.quarantineHint",
                            restartQuarantinedCopies,
                        ),
                    )
                }
            }
            State.InstalledLive -> statusLabel.text = MpSqlVisualizerBundle.message("settings.update.installedLive")
            // T-MultiCopy T2/T3：被多副本前置门拦下——状态行只报「N 份副本、本次没替换」这一句，
            // 目录清单与一键隔离在副本表（[copiesContainer]）里；隔离失败的原因叠在这里
            // （副本还在原地、安装仍未做，所以状态仍是这一支，按钮也就还点得动）
            State.BlockedByCopies -> statusLabel.text = buildString {
                append(MpSqlVisualizerBundle.message("settings.update.copies.blocked", blockedCopyDirs.size))
                quarantineFailure?.let {
                    append('\n').append(MpSqlVisualizerBundle.message("settings.update.installFailed", it))
                }
            }
            State.Failed -> statusLabel.text = when {
                pendingManifest == null -> {
                    // R62：检查失败按 [PluginUpdateRunner.FailureKind] 分流文案（三态可诊断）；
                    // 安装失败（pendingManifest 非空）另走下面两支
                    when (failureKind) {
                        PluginUpdateRunner.FailureKind.CHANNEL_MISSING ->
                            MpSqlVisualizerBundle.message("settings.update.fail.channel404", failureReason ?: "?")
                        PluginUpdateRunner.FailureKind.NETWORK ->
                            MpSqlVisualizerBundle.message("settings.update.fail.network", failureReason ?: "?")
                        else ->
                            MpSqlVisualizerBundle.message("settings.update.checkFailed", failureReason ?: "?")
                    }
                }
                // T-DevUpdateChannel：包没发布（HTTP 404/410）不渲染异常原文，给友好文案 + 发布页链接
                notPublished -> MpSqlVisualizerBundle.message("settings.update.notPublished")
                else -> MpSqlVisualizerBundle.message("settings.update.installFailed", failureReason ?: "?")
            }
            State.Idle -> statusLabel.text = " "
        }
        // T-DevUpdateChannel / T-LocalUpdateDir：三条通道共用同一状态机，只在文案尾巴标出通道避免误读
        when (channel) {
            Channel.PREVIEW -> if (s != State.Idle) {
                statusLabel.text = statusLabel.text + MpSqlVisualizerBundle.message("settings.update.channel.preview")
            }
            Channel.LOCAL -> if (s != State.Idle) {
                statusLabel.text = statusLabel.text + MpSqlVisualizerBundle.message("settings.update.channel.local")
            }
            Channel.STABLE -> Unit
        }
        // R62：兜底链接行在「检查失败且通道缺失」或「包未发布」态可见（网络态/其他安装失败/其他态隐藏）
        fallbackLinksContainer.isVisible = s == State.Failed && (
            (pendingManifest == null && failureKind == PluginUpdateRunner.FailureKind.CHANNEL_MISSING) || notPublished
            )
        // T-UpdateDiagnosticsLayout：状态徽章化（轻量）——只上色/加细边框，文本一个字不动。
        // 成功=绿、可用更新=蓝、失败=红，其余（无状态/检查中/下载中/被多副本拦下）=默认。
        applyStatusTone(
            statusLabel,
            when (s) {
                State.UpToDate, State.Installed, State.InstalledLive -> StatusTone.SUCCESS
                State.Available -> StatusTone.INFO
                State.Failed -> StatusTone.ERROR
                else -> StatusTone.NEUTRAL
            },
        )
    }

    // ------------------------------------------------------------------
    // 同 id 多副本（T-MultiCopy T3）：副本表渲染 + 一键隔离并重试
    // ------------------------------------------------------------------

    /**
     * 副本表渲染（EDT 单点；[renderState] 在 [State.BlockedByCopies] 时调用）。
     *
     * 目录清单最多 [MAX_COPY_ROWS] 条（计划口径），超出折成「等 N 项」——真机现场通常 2~3 份，
     * 但用户手动备份可能堆到十几份，不设上限会把设置页顶出窗口。完整清单进 tooltip。
     */
    private fun renderCopiesList() {
        copiesTitleLabel.text = MpSqlVisualizerBundle.message("settings.update.copies.blocked", blockedCopyDirs.size)
        copiesTitleLabel.toolTipText = MpSqlVisualizerBundle.message("settings.update.copies.blocked.tip")
        val shown = blockedCopyDirs.take(MAX_COPY_ROWS)
        copiesListLabel.text = buildString {
            shown.forEach { append(it).append('\n') }
            val hidden = blockedCopyDirs.size - shown.size
            if (hidden > 0) {
                append(MpSqlVisualizerBundle.message("settings.update.copies.more", hidden))
            } else {
                // 末行不留空行（label 多一行会把布局拉高一格）
                setLength(length - 1)
            }
        }
        copiesListLabel.toolTipText = blockedCopyDirs.joinToString("\n").ifEmpty { null }
        quarantineCopiesButton.text = MpSqlVisualizerBundle.message("settings.update.copies.quarantine")
        quarantineCopiesButton.toolTipText = MpSqlVisualizerBundle.message("settings.update.copies.quarantine.tip")
    }

    /**
     * 一键隔离并重试（T-MultiCopy T3，全程 BGT——禁占 EDT）：
     * 1. [copiesDetector] 重新体检磁盘（旧读数里的副本可能已被用户手动挪走）；
     * 2. 只保留路径命中 [blockedCopyDirs] 的那些（这是「本次真正拦下安装」的白名单，
     *    体检新出现的副本不动——用户没被它拦住，不该替用户做决定）；体检取不到的按路径构造
     *    [PluginCopy]（`jar=null, version=""`）——[PluginCopies.quarantine] 只用 `dir`，
     *    路径本身就是从安装门的读数里来的，重建不丢信息；
     * 3. [copiesQuarantiner] 移出插件根；
     * 4. 隔离成功后**自动重跑一次安装**——复用本类既有安装 seam（按通道走
     *    [localInstallRunner] / [installRunner]），不新造网络路径；EDT 用新结果就地刷新状态。
     *
     * 失败语义：`SecurityException` / `IOException`（及其它未预期异常）都**不吞**——原因写进
     * [quarantineFailure]，[renderState] 叠到状态行上，状态仍停在 [State.BlockedByCopies]，
     * 按钮保持可点（用户可修好权限/挪走占用后再点）。
     */
    internal fun runQuarantineAndRetry() {
        if (state != State.BlockedByCopies) return
        val targets = blockedCopyDirs.toList()
        val channelSnapshot = channel
        val manifestSnapshot = pendingManifest
        val localPackageSnapshot = pendingLocalPackage
        quarantineFailure = null
        statusLabel.text = MpSqlVisualizerBundle.message("settings.update.copies.quarantining")
        quarantineCopiesButton.isEnabled = false
        ApplicationManager.getApplication().executeOnPooledThread {
            val quarantined: Result<java.nio.file.Path> = runCatching {
                val present = runCatching { copiesDetector() }.getOrNull()
                val wanted = targets.toSet()
                val fromDetect = present?.let { copies -> (listOfNotNull(copies.formal) + copies.others) }
                    .orEmpty()
                    .filter { it.dir.toString() in wanted }
                    .associateBy { it.dir.toString() }
                val others = targets.map { dir ->
                    fromDetect[dir] ?: PluginCopy(java.nio.file.Path.of(dir), null, "")
                }
                copiesQuarantiner(others)
            }
            quarantined.fold(
                onSuccess = {
                    // 隔离成功才重跑安装；失败就什么都不装（副本还在原地，装了也是半死态）
                    val installed = rerunInstallAfterQuarantine(channelSnapshot, manifestSnapshot, localPackageSnapshot)
                    ApplicationManager.getApplication().invokeLater {
                        if (isDisplayable) {
                            renderInstall(installed)
                            revalidate()
                            repaint()
                        }
                    }
                },
                onFailure = { error ->
                    ApplicationManager.getApplication().invokeLater {
                        if (isDisplayable) {
                            quarantineFailure = error.message ?: error.toString()
                            renderState()
                            revalidate()
                            repaint()
                        }
                    }
                },
            )
        }
    }

    /**
     * 隔离后的自动重装：**复用既有安装 seam**（[localInstallRunner] / [installRunner]），
     * 与 [runInstall] 同一分流口径，唯一的差别是**不经过状态机**（不回 Downloading 再回装，
     * 避免隔离刚成功又闪一次进度条）。
     *
     * 拿不到待装包（例如冷启动后的 BlockedByCopies 没有 pendingManifest）就如实报
     * [InstallResult.Failed]——不给「什么都没发生」的假成功。
     */
    private fun rerunInstallAfterQuarantine(
        channel: Channel,
        manifest: UpdateManifest?,
        localPackage: LocalPackage?,
    ): InstallResult = if (channel == Channel.LOCAL) {
        val pkg = localPackage
            ?: return PluginUpdateRunner.InstallResult.Failed(MpSqlVisualizerBundle.message("settings.update.copies.noTarget"))
        runCatching { localInstallRunner(pkg, null) }.getOrElse { error ->
            PluginUpdateRunner.InstallResult.Failed(error.message ?: error.toString())
        }
    } else {
        val target = manifest
            ?: return PluginUpdateRunner.InstallResult.Failed(MpSqlVisualizerBundle.message("settings.update.copies.noTarget"))
        runCatching { installRunner(target, null) }.getOrElse { error ->
            PluginUpdateRunner.InstallResult.Failed(error.message ?: error.toString())
        }
    }

    /** 版本行/开关/日志与按钮文本刷新（语言切换 rebuild 时调用，仿 ShortcutEditor.updateTexts）。 */
    internal fun updateTexts() {
        versionLabel.text = MpSqlVisualizerBundle.message("settings.update.currentVersion") +
            ": " + (PluginVersion.current() ?: "—")
        autoCheckCheck.text = MpSqlVisualizerBundle.message("settings.update.autoCheck")
        autoCheckCheck.toolTipText = MpSqlVisualizerBundle.message("settings.update.autoCheck.tip")
        checkButton.text = MpSqlVisualizerBundle.message("settings.update.check")
        checkButton.toolTipText = UpdateSource.manifestUrl()
        checkPreviewButton.text = MpSqlVisualizerBundle.message("settings.update.checkPreview")
        // tooltip 写实际读取的 URL：开发版对账「到底读了哪个文件」（预览清单常指向未发布版本）
        checkPreviewButton.toolTipText = UpdateSource.previewManifestUrl()
        installButton.text = MpSqlVisualizerBundle.message("settings.update.downloadInstall")
        installedLabel.text = MpSqlVisualizerBundle.message("settings.update.installed")
        restartButton.text = MpSqlVisualizerBundle.message("settings.update.restartNow")
        notesTitleLabel.text = MpSqlVisualizerBundle.message("settings.update.changelog")
        giteeLink.text = MpSqlVisualizerBundle.message("settings.update.viewOnGitee")
        reportProblemButton.text = MpSqlVisualizerBundle.message("settings.update.reportProblem")
        feedbackPoolLink.text = MpSqlVisualizerBundle.message("settings.update.feedbackPool")
        // T-LocalUpdateDir：本地目录行文案（按钮 + 状态行按最近读数重渲染）
        localDirLabel.text = MpSqlVisualizerBundle.message("settings.update.localDir")
        localDirLabel.toolTipText = MpSqlVisualizerBundle.message("settings.update.localDir.tip")
        browseLocalDirButton.text = MpSqlVisualizerBundle.message("settings.update.localDir.browse")
        browseLocalDirButton.toolTipText = MpSqlVisualizerBundle.message("settings.update.localDir.browse.tip")
        // T-UpdateSource T4：来源行按最近读数重渲染（rebuild 只重建文本，不重打平台服务）
        fixSourceButton.text = MpSqlVisualizerBundle.message("settings.update.source.fix")
        fixSourceButton.toolTipText = MpSqlVisualizerBundle.message("settings.update.source.fix.tip")
        // T-ChannelBridge T5：出口按钮文案 + 静默升级提示的可见性/文案都在 renderUpdateSource 里重算
        switchToMarketplaceButton.text = MpSqlVisualizerBundle.message("settings.update.source.switchToMarketplace")
        switchToMarketplaceButton.toolTipText =
            MpSqlVisualizerBundle.message("settings.update.source.switchToMarketplace.tip")
        renderUpdateSource(null)
        openLocalDirButton.text = MpSqlVisualizerBundle.message("settings.update.localDir.open")
        localCheckButton.text = MpSqlVisualizerBundle.message("settings.update.localDir.check")
        localCheckButton.toolTipText = MpSqlVisualizerBundle.message("settings.update.localDir.check.tip")
        val scan = lastLocalScan
        if (scan == null) {
            localDirStatusLabel.text = " "
            localDirStatusLabel.toolTipText = null
            // 空态不带徽章（T-UpdateDiagnosticsLayout：语言切换重建后不留上一轮的边框）
            applyStatusTone(localDirStatusLabel, StatusTone.NEUTRAL)
        } else {
            renderLocalDirStatus(scan)
        }
        // T-MultiCopy T3：副本表的按钮/提示文案随语言切换重建（目录清单由末尾 renderState 按读数重渲染）
        quarantineCopiesButton.text = MpSqlVisualizerBundle.message("settings.update.copies.quarantine")
        quarantineCopiesButton.toolTipText = MpSqlVisualizerBundle.message("settings.update.copies.quarantine.tip")
        // P-3 的钉子：rebuild 只重建文本，可见性必须按**当前解锁态**重算，否则切语言按钮消失
        applyDevVisibility()
        renderState()
    }

    /**
     * 按 [DevUpdateMode] 重新决定开发版按钮可见性（唯一的赋值点）。
     * 解锁回调（面板连点）与 [updateTexts] 都走这里——两处任一失守都会表现为「开发模式失效」。
     */
    internal fun applyDevVisibility() {
        checkPreviewButton.isVisible = DevUpdateMode.isEnabled()
    }

    /** 解锁当场刷新（面板连点达到阈值后调用）：补文本 + 补可见性 + 让布局重算。 */
    internal fun refreshDevModeVisibility() {
        updateTexts()
        revalidate()
        repaint()
    }

    /** 从配置加载（Settings 打开/Reset 时调用）。 */
    internal fun resetState() {
        autoCheckCheck.isSelected = settings.state.autoCheckUpdate
        pendingManifest = null
        failureReason = null
        failureKind = null
        notPublished = false
        // T-MultiCopy T3：Reset 清掉上一次的副本读数与隔离失败痕迹（副本表随之收起）
        blockedCopyDirs = emptyList()
        quarantineFailure = null
        channel = Channel.STABLE
        state = State.Idle
        // T-LocalUpdateDir：本地目录回填 + 状态行复位 + 立即校验一次（防抖 400ms 后出结果）
        localDirField.text = settings.state.localUpdateDir
        lastLocalScan = null
        pendingLocalPackage = null
        localDirStatusLabel.text = " "
        localDirStatusLabel.toolTipText = null
        // Reset 复位状态行配色/边框（T-UpdateDiagnosticsLayout：徽章不留上一轮的痕迹）
        applyStatusTone(localDirStatusLabel, StatusTone.NEUTRAL)
        // T-UpdateSource T4：来源行重读平台记账（打开设置页/Reset 时刷新一次）
        refreshUpdateSource()
        scheduleLocalDirValidation()
        applyDevVisibility()
        renderState()
    }

    // ------------------------------------------------------------------
    // 异步流程（Task.Backgroundable；回调 EDT + 判活，面板销毁则静默）
    // ------------------------------------------------------------------

    /**
     * 检查更新（防重入：Checking/Downloading 中忽略）。三个按钮共用本状态机，只有 [channel] 不同：
     * 正式通道读 `update/update.json`，开发版通道读 `update/preview.update.json`，
     * 本地通道扫 [localDirField] 当前文本（T-LocalUpdateDir——用输入框现值，不要求先点应用）。
     */
    internal fun runCheck(channel: Channel = Channel.STABLE) {
        if (state == State.Checking || state == State.Downloading) return
        this.channel = channel
        if (channel == Channel.LOCAL) {
            val dirRaw = localDirField.text
            state = State.Checking
            renderState()
            ProgressManager.getInstance().run(object : Task.Backgroundable(
                null,
                MpSqlVisualizerBundle.message("update.task.check"),
                true,
            ) {
                override fun run(indicator: ProgressIndicator) {
                    val result = runCatching { localScanRunner(dirRaw) }.getOrElse {
                        ScanResult.Failed(it.message ?: it.toString())
                    }
                    ApplicationManager.getApplication().invokeLater {
                        if (isDisplayable) {
                            renderLocalDirStatus(result)
                            renderLocalCheck(result)
                        }
                    }
                }
            })
            return
        }
        val url = if (channel == Channel.PREVIEW) UpdateSource.previewManifestUrl() else UpdateSource.manifestUrl()
        state = State.Checking
        renderState()
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            null,
            MpSqlVisualizerBundle.message("update.task.check"),
            true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                val result = checkRunner(url)
                ApplicationManager.getApplication().invokeLater {
                    if (isDisplayable) renderCheck(result)
                }
            }
        })
    }

    /** 待装版本号（远端 = 清单；本地 = 扫描出的包；状态机渲染共用）。 */
    private fun pendingVersion(): String? = pendingManifest?.version ?: pendingLocalPackage?.version

    /** 设置页打开时的项目上下文（应用级设置页没有项目 → null；平台两参入口声明为 @Nullable）。 */
    private fun currentProjectOrNull(): Project? = runCatching {
        com.intellij.openapi.project.ProjectManager.getInstance().openProjects.firstOrNull()
    }.getOrNull()

    /**
     * 下载/安装（进度条 fraction 经 [SectionProgress] 驱动；防重入：Downloading 中忽略）。
     * T-LocalUpdateDir：LOCAL 通道装 [pendingLocalPackage]（走 [localInstallRunner]），
     * 其余两通道走 [installRunner] 下载链，不改原语义。
     */
    internal fun runInstall() {
        if (state == State.Downloading) return
        if (channel == Channel.LOCAL) {
            val pkg = pendingLocalPackage ?: return
            state = State.Downloading
            renderState()
            val progress = SectionProgress(progressBar)
            ProgressManager.getInstance().run(object : Task.Backgroundable(
                null,
                MpSqlVisualizerBundle.message("update.task.download"),
                true,
            ) {
                override fun run(indicator: ProgressIndicator) {
                    val result = localInstallRunner(pkg, progress)
                    ApplicationManager.getApplication().invokeLater {
                        if (isDisplayable) renderInstall(result)
                    }
                }
            })
            return
        }
        val manifest = pendingManifest ?: return
        // T-UpdateMarketplaceViaIde L2：正式版 Marketplace 来源不自己下载——交给 IDE 自带插件市场
        // （T1 直接触发平台更新 → T2 定位插件页）。不进 Downloading、不调 installRunner。
        if (IdePluginMarketplaceRoute.routeFor(manifest.source) ==
            IdePluginMarketplaceRoute.InstallRoute.IdePluginManager
        ) {
            marketplaceRouteRunner(currentProjectOrNull(), manifest)
            marketplaceHandoff = true
            renderState()
            return
        }
        state = State.Downloading
        renderState()
        val progress = SectionProgress(progressBar)
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            null,
            MpSqlVisualizerBundle.message("update.task.download"),
            true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                val result = installRunner(manifest, progress)
                ApplicationManager.getApplication().invokeLater {
                    if (isDisplayable) renderInstall(result)
                }
            }
        })
    }

    /** 重启 IDE（IDE 原生重启确认框，可选「稍后」——用户拍板，不自动重启）。 */
    internal fun restartIde() {
        restartAction()
    }

    /** 进度条适配：下载 fraction → 确定态进度（EDT 更新）。 */
    private class SectionProgress(private val bar: JProgressBar) : ProgressIndicatorBase() {
        override fun setFraction(fraction: Double) {
            super.setFraction(fraction)
            val value = (fraction * 100).toInt().coerceIn(0, 100)
            ApplicationManager.getApplication().invokeLater {
                bar.isIndeterminate = fraction <= 0
                bar.value = value
            }
        }
    }
}

/** 本地目录输入防抖间隔（计划 §3.5：400ms 内连续输入只触发最后一次）。 */
private const val LOCAL_DIR_DEBOUNCE_MS = 400

/**
 * 内测版版本号形态（T-ChannelBridge T5）：`-beta.<数字>`，如 `2026.12.8-beta.2`。
 *
 * 只认 `-beta` 段带数字的形态——`VersionComparator` 的口径就是「`-beta.N` 低于同号正式版」，
 * 与这里「是否属于内测通道」的判定同源；正式版（`2026.12.9`）一律不匹配，避免给稳定版用户
 * 显示「你可能被换成正式版」这种莫名其妙的提示。
 */
private val BETA_VERSION = Regex("""-beta[.\-]?\d+""", RegexOption.IGNORE_CASE)

/** 当前运行版本是否内测版（null/空白/非 `-beta.N` 形态 → false；纯函数，单测直接覆盖）。 */
internal fun isBetaChannelVersion(version: String?): Boolean =
    version?.trim()?.takeIf { it.isNotEmpty() }?.let { BETA_VERSION.containsMatchIn(it) } ?: false

/**
 * T-MultiCopy T3：副本目录清单最多渲染多少条（其余折成「等 N 项」）。
 * 真机现场通常 2~3 份；用户手动备份堆到十几份时，不设上限会把设置页顶出窗口。
 */
private const val MAX_COPY_ROWS = 5

// ------------------------------------------------------------------
// T-UpdateDiagnosticsLayout（2026-12-19 用户拍板方案 A）：卡片容器 + 状态徽章化
// ------------------------------------------------------------------

/** 卡片内边距（T-UpdateDiagnosticsLayout）：标题行与内容、以及卡片自身与页面的呼吸空间。 */
private val CARD_BORDER = JBUI.Borders.compound(
    JBUI.Borders.customLine(JBColor.border(), 1),
    JBUI.Borders.empty(12, 14),
)

/** 内测提示条底色/边框：浅黄提示条，深色主题另给一档（不写死颜色）。 */
private val HINT_BANNER_BACKGROUND = JBColor.namedColor("mpvs.update.hintBanner.background", 0xFFF8E1, 0x3A3320)
private val HINT_BANNER_BORDER = JBColor.namedColor("mpvs.update.hintBanner.border", 0xE8D08A, 0x6B5A2A)

/** 状态徽章三色（成功=绿 / 可用更新=蓝 / 失败=红），深浅主题各一档。 */
private val STATUS_SUCCESS = JBColor.namedColor("mpvs.update.status.success", 0x1E8E3E, 0x5FBF7F)
private val STATUS_INFO = JBColor.namedColor("mpvs.update.status.info", 0x1A73E8, 0x6C9EF8)
private val STATUS_ERROR = JBColor.namedColor("mpvs.update.status.error", 0xC5221F, 0xF28B82)

/** 状态语义（T-UpdateDiagnosticsLayout 徽章化用；[NEUTRAL] = 默认前景色、无边框）。 */
internal enum class StatusTone { NEUTRAL, SUCCESS, INFO, ERROR }

/**
 * 状态徽章化（T-UpdateDiagnosticsLayout，**轻量**）：只改前景色 + 一圈细边框，**文本一个字不动**
 *（`UpdateSectionTest` 大量逐字断言状态行文案，且这些文案是用户排障的读数）。
 *
 * 底色刻意不填：状态行落在卡片里，填色会与卡片底色打架；一圈同色细边框 + 同色文字在
 * 深浅主题下都读得出「成功/可更新/失败」，且不需要为每种状态各造一套背景色。
 */
internal fun applyStatusTone(label: JBLabel, tone: StatusTone) {
    val color = when (tone) {
        StatusTone.SUCCESS -> STATUS_SUCCESS
        StatusTone.INFO -> STATUS_INFO
        StatusTone.ERROR -> STATUS_ERROR
        StatusTone.NEUTRAL -> null
    }
    label.foreground = color ?: UIUtil.getLabelForeground()
    label.border = if (color == null) {
        null
    } else {
        JBUI.Borders.compound(JBUI.Borders.customLine(color, 1), JBUI.Borders.empty(1, 6))
    }
}

/**
 * 卡片容器（T-UpdateDiagnosticsLayout）：标题 + 副标题同一行，下面挂内容。
 *
 * 标题用**普通 JBLabel**而不是 TitledSeparator——`PluginSettingsPanelBuildInfoTest` 逐条断言
 * 全页 12 个分隔标题及其顺序，多一个分隔线就红；视觉上的「卡片」由边框与内边距给出。
 * 底色跟面板（JPanel 默认），边框取平台 `JBColor.border()`，深浅主题都不写死颜色。
 */
internal fun updateCard(titleKey: String, subtitleKey: String, content: JComponent): JPanel {
    val card = JPanel(GridBagLayout()).apply { border = CARD_BORDER }
    val g = GridBagConstraints().apply {
        gridx = 0
        gridy = 0
        gridwidth = 2
        weightx = 1.0
        anchor = GridBagConstraints.WEST
        fill = GridBagConstraints.HORIZONTAL
        insets = Insets(0, 0, 6, 0)
    }
    card.add(
        JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
            isOpaque = false
            add(
                JBLabel(MpSqlVisualizerBundle.message(titleKey)).apply {
                    font = font.deriveFont(Font.BOLD)
                },
            )
            add(
                JBLabel(MpSqlVisualizerBundle.message(subtitleKey)).apply {
                    foreground = UIUtil.getContextHelpForeground()
                },
            )
        },
        g,
    )
    g.gridy++
    g.insets = Insets(0, 0, 0, 0)
    card.add(content, g)
    return card
}
