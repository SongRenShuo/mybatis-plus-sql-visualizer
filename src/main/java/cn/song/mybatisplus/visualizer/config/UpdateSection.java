package cn.song.mybatisplus.visualizer.config;

import cn.song.mybatisplus.visualizer.feedback.FeedbackApi;
import cn.song.mybatisplus.visualizer.feedback.FeedbackReporting;
import cn.song.mybatisplus.visualizer.update.Copies;
import cn.song.mybatisplus.visualizer.update.DevUpdateMode;
import cn.song.mybatisplus.visualizer.update.IdePluginMarketplaceRoute;
import cn.song.mybatisplus.visualizer.update.IdeRestartPrompt;
import cn.song.mybatisplus.visualizer.update.ManifestSource;
import cn.song.mybatisplus.visualizer.update.PluginCopies;
import cn.song.mybatisplus.visualizer.update.PluginCopy;
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner;
import cn.song.mybatisplus.visualizer.update.PluginUpdateSourceSync;
import cn.song.mybatisplus.visualizer.update.PluginVersion;
import cn.song.mybatisplus.visualizer.update.UpdateManifest;
import cn.song.mybatisplus.visualizer.update.UpdateSource;
import cn.song.mybatisplus.visualizer.update.UpdateSourceHosts;
import cn.song.mybatisplus.visualizer.update.UpdateSourceMigration;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import cn.song.mybatisplus.visualizer.util.SafeBrowser;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.progress.util.ProgressIndicatorBase;
import com.intellij.openapi.project.Project;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.labels.LinkLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import kotlin.Unit;
import java.util.List;
import java.util.function.Function;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

/**
 * 设置页「更新」分区（M28）：当前版本 / 启动自动检查开关 / 检查更新 / 下载并安装 /
 * 重启提示——状态机渲染（Idle→Checking→UpToDate|Available→Downloading→Installed|Failed）。
 *
 * 异步流程全部经 {@link PluginUpdateRunner}（check/downloadAndInstall），本类只做 UI 编排与
 * 渲染（网络/平台安装不在本类）；测试可直接调用 {@link #renderCheck} / {@link #renderInstall}
 * 驱动状态（仿 ShortcutEditor 的组件内嵌模式，随语言切换经 {@link #updateTexts} 刷新）。
 */
public class UpdateSection extends JPanel {

    /** 分区状态（internal 供测试断言；状态渲染集中 {@link #renderState}）。 */
    private State state = State.Idle;

    public enum State {
        Idle,
        Checking,
        UpToDate,
        Available,
        Downloading,
        Installed,
        InstalledLive,

        /**
         * T-MultiCopy T2：安装被「同 id 多副本」前置门拦下——本次不卸载/不替换，什么都没装。
         * 与 {@link #Failed} 分开：不是「装坏了」，而是「为了不装成半死态，先不装」；载荷见 {@link #blockedCopyDirs}。
         */
        BlockedByCopies,
        Failed,
    }

    /**
     * 平台「更新来源」记账的三态（T-ChannelBridge T5）。
     *
     * <p>三态是**用户决策面**，不是实现细节：平台每个插件只留一条来源、且来源之间不能串
     * （计划 §2.1/§2.7 V1），所以「来源 = 自定义仓库」意味着**市场正式版已经被排除**——这一点
     * 必须让用户看得见，否则他只会觉得「插件页怎么没有更新按钮」。</p>
     */
    public enum SourceKind {
        /** Marketplace 语义（{@code createMarketplacePluginUpdateSourceId()}；正式版由插件页推送）。 */
        MARKETPLACE,

        /** 某个自定义仓库（我们自己写的 Gitee 内测仓库，或企业/用户自己配的仓库）。 */
        CUSTOM,

        /** 未登记（平台记账里没有这个插件 → 插件页挂「无法更新插件」黄字）。 */
        MISSING,
    }

    /**
     * 本次（最近一次）检查走的通道（T-DevUpdateChannel / T-LocalUpdateDir）：决定读哪个来源
     * 与状态行后缀。LOCAL = 本地安装包目录（T-LocalUpdateDir）。
     */
    public enum Channel { STABLE, PREVIEW, LOCAL }

    /** 最近一次检查所用通道（渲染时给状态行加「（开发版通道）」「（本地目录）」后缀）。 */
    private Channel channel = Channel.STABLE;

    /**
     * T-UpdateMarketplaceViaIde L2：本次「下载并安装」已把正式版更新移交给 IDE 插件市场
     * （点了按钮但本类不下载、不安装）。用于在 {@link State#Available} 状态行补一句说明——
     * 否则用户点了按钮看不到任何变化（设置页不会自己关）。下次检查时清空。
     */
    private boolean marketplaceHandoff = false;

    private UpdateManifest pendingManifest = null;

    /** T-LocalUpdateDir：本地通道的待装包（runInstall 按通道分流取用）。 */
    private cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage pendingLocalPackage = null;

    public cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage getPendingLocalPackage() {
        return pendingLocalPackage;
    }

    private String failureReason = null;

    /** T-DevUpdateChannel：最近一次安装失败是否「包还没发布」（404/410，友好文案 + 发布页链接）。 */
    private boolean notPublished = false;

    /**
     * T-MultiCopy T2：最近一次安装被「同 id 多副本」前置门拦下时探测到的副本目录
     * （{@link State#BlockedByCopies} 的载荷）。enum 状态带不了数据，沿用本类既有旁路字段纪律
     * （同 {@link #failureReason} / {@code notPublished}）。
     *
     * <p>T3：这份读数是**副本表**的行来源（最多渲染 {@link #MAX_COPY_ROWS} 条，其余折成「等 N 项」），
     * 也是「隔离并重试」只动哪几份副本的**白名单**——按钮不碰用户没被拦在这儿的目录。</p>
     */
    private java.util.List<String> blockedCopyDirs = java.util.List.of();

    public java.util.List<String> getBlockedCopyDirs() {
        return blockedCopyDirs;
    }

    /** R62：最近一次检查失败的分类（渲染文案与兜底链接可见性分流）。 */
    private PluginUpdateRunner.FailureKind failureKind = null;

    /**
     * T-MultiCopy T3：最近一次「隔离并重试」失败的原因（null = 没失败过）。
     * 与 {@link #failureReason} 分开：隔离失败时状态仍是 {@link State#BlockedByCopies}（副本还在原地，安装还是没做），
     * 文案要在副本表这一支里叠加显示，而不是走「更新失败」那支。
     */
    private String quarantineFailure = null;

    /**
     * 本次安装前自动隔离了几份副本（T-MultiCopy T3+，来自
     * {@code InstallResult.InstalledRestartRequired.quarantinedCopies()}）。
     *
     * <p>用途只有一件：**把「为什么还要重启」说清**。平台在启动时就把副本描述符登记进内存插件集，
     * 隔离只移动磁盘文件，所以这一场会话必然重启一次——真机 17:30 实证
     * {@code new plugins state did not meet expectations … was included in the module graph}。
     * 大于 0 时状态行追加一句解释，否则不改变原有文案。</p>
     */
    private int restartQuarantinedCopies = 0;

    /**
     * 检查编排 seam（T-M28.1）：测试注入 fake 不触网；默认走 {@link PluginUpdateRunner#check} 真实实现。
     * 与按钮绑定配套——交互测试经 doClick 驱动全链路。
     *
     * <p>T-DevUpdateChannel：入参为本通道实际读取的清单 URL（正式=update.json / 开发版=preview.update.json），
     * 测试据此断言分流；既有「忽略入参」的注入写法继续有效。</p>
     */
    private Function1<String, PluginUpdateRunner.CheckResult> checkRunner =
        url -> PluginUpdateRunner.check(PluginVersion.current(), url);

    /** 下载安装编排 seam（T-M28.1：测试注入 fake；默认真实实现，indicator 驱动进度条）。 */
    private Function2<UpdateManifest, ProgressIndicator, PluginUpdateRunner.InstallResult> installRunner =
        (manifest, indicator) -> PluginUpdateRunner.downloadAndInstall(manifest, indicator);

    /**
     * 正式版 Marketplace 安装路由 seam（T-UpdateMarketplaceViaIde L2）：测试注入 fake 断言
     * 「市场来源点了按钮不调 {@link #installRunner}，而是走 IDE 插件市场」；默认真实
     * {@link IdePluginMarketplaceRoute#route}（T1 直接触发 → T2 打开插件页）。
     *
     * <p>与 {@link #installRunner} 同风格：可注入、可断言、不真调平台。</p>
     */
    private Function2<Project, UpdateManifest, Unit> marketplaceRouteRunner =
        (project, manifest) -> {
            IdePluginMarketplaceRoute.route(project, manifest);
            return Unit.INSTANCE;
        };

    /** 重启回调 seam（T-M28.1：测试注入 fake 不弹重启确认框）。 */
    private Function0<Unit> restartAction = () -> {
        IdeRestartPrompt.INSTANCE.restartWithConfirmation();
        return Unit.INSTANCE;
    };

    private final JBLabel versionLabel = new JBLabel();
    private final JCheckBox autoCheckCheck = new JCheckBox();
    private final JButton checkButton = new JButton();

    /**
     * 「检测更新（开发版）」按钮（T-DevUpdateChannel）：构造即隐藏，{@code DevUpdateMode.isEnabled()}
     * 为真时可见。构造之后的可见性<b>只由 {@link #applyDevVisibility()} 决定</b>（{@link #updateTexts()} 与解锁回调
     * 都走它），不在别处直接赋值——否则语言切换 rebuild 会把按钮弄丢。
     */
    private final JButton checkPreviewButton = new JButton();

    private final JBLabel statusLabel = new JBLabel();
    private final JProgressBar progressBar = new JProgressBar();
    private final JBTextArea notesArea = new JBTextArea(5, 42);
    private final JButton installButton = new JButton();
    private final JBLabel installedLabel = new JBLabel();
    private final JButton restartButton = new JButton();

    /** 变更日志标题（T-M28.4：标题行 = 左标题 + 右 Gitee 发布页链接）。 */
    private final JBLabel notesTitleLabel = new JBLabel();

    /** 变更日志 → Gitee 发布页链接（用户要求可点击跳转）。 */
    private final LinkLabel<Object> giteeLink = new LinkLabel<>(
        MpSqlVisualizerBundle.message("settings.update.viewOnGitee"),
        null,
        (link, data) -> SafeBrowser.browse(UpdateSource.GITEE_RELEASES_URL));

    private final JPanel notesContainer;
    private final JPanel doneContainer;

    /** T-ErrReport：需求池报告入口（手动形态对话框 + 需求池网页链接）。 */
    private final JButton reportProblemButton = new JButton();

    /** 需求池网页直达链接（浏览反馈/投票/进度）。 */
    private final LinkLabel<Object> feedbackPoolLink = new LinkLabel<>("", null,
        (link, data) -> SafeBrowser.browse(FeedbackApi.SITE_BASE + "/about/feedback"));

    private final JPanel feedbackContainer;

    // ------------------------------------------------------------------
    // 本地安装包目录（T-LocalUpdateDir）：控件 + 校验状态行 + 防抖
    // ------------------------------------------------------------------

    /** 本地目录扫描编排 seam（T-LocalUpdateDir）：测试注入 fake 不触盘；默认真实扫描。 */
    private Function<String, cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult> localScanRunner =
        dir -> cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.scan(dir,
                cn.song.mybatisplus.visualizer.update.PluginVersion.current(),
                cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.SHARED_CACHE,
                platformPluginsDir());

    public void setLocalScanRunner(
            Function<String, cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult> runner) {
        this.localScanRunner = runner;
    }

    /** 本地安装编排 seam（T-LocalUpdateDir：测试注入 fake 不触平台安装；默认真实 installFromLocal）。 */
    private java.util.function.BiFunction<cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage,
            ProgressIndicator, PluginUpdateRunner.InstallResult> localInstallRunner =
        (pkg, indicator) -> PluginUpdateRunner.installFromLocal(pkg, indicator);

    public void setLocalInstallRunner(
            java.util.function.BiFunction<cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage,
                    ProgressIndicator, PluginUpdateRunner.InstallResult> runner) {
        this.localInstallRunner = runner;
    }

    /**
     * 副本体检 seam（T-MultiCopy T3）：隔离前重新取一次「当前到底有哪些同 id 副本」。
     * 默认 {@link PluginCopies#detect()}（只读文件系统）；测试注入 fake 不触盘。
     */
    private java.util.function.Supplier<Copies> copiesDetector = () -> {
        try {
            return PluginCopies.detect();
        } catch (Throwable e) {
            return new Copies(null, java.util.List.of());
        }
    };

    /** 测试缝（包内）：注入副本体检实现。 */
    void setCopiesDetector(java.util.function.Supplier<Copies> detector) {
        this.copiesDetector = detector;
    }

    /**
     * 隔离 seam（T-MultiCopy T3）：把待隔离副本移出插件根，返回隔离落点根。
     * 默认 {@link PluginCopies#quarantine}（真实移动，失败抛 {@code SecurityException}/{@code IOException}，
     * 由 {@link #runQuarantineAndRetry} 转成状态行文案——**不吞异常**）；测试注入 fake 断言入参。
     */
    private java.util.function.BiFunction<List<PluginCopy>, java.nio.file.Path, java.nio.file.Path> copiesQuarantiner =
        (others, pluginsDir) -> {
            try {
                return PluginCopies.quarantine(others, pluginsDir);
            } catch (java.io.IOException e) {
                // BiFunction 不允许 checked 异常；Kotlin 函数类型本就允许抛（master 同语义：不吞，
                // 由 runQuarantineAndRetry 的 catch 兜住转状态行文案）。这里解包成 unchecked 上抛。
                throw new java.io.UncheckedIOException(e);
            }
        };

    /** 测试缝（包内）：注入隔离动作。 */
    void setCopiesQuarantiner(
        java.util.function.BiFunction<List<PluginCopy>, java.nio.file.Path, java.nio.file.Path> quarantiner) {
        this.copiesQuarantiner = quarantiner;
    }

    /**
     * 打开目录 seam（T-LocalUpdateDir：测试注入断言）。默认走平台 RevealFileAction.openFile——
     * 它按操作系统的<b>文件管理器</b>打开路径；此前用 BrowserUtil.open(URI) 在 Windows 上是
     * <b>静默无效</b>（真机 2026-11-12 反馈「点打开没反应」：浏览器不处理目录 URI，失败也不抛）。
     */
    private java.util.function.Consumer<java.nio.file.Path> localDirectoryOpener = dir ->
        com.intellij.ide.actions.RevealFileAction.openFile(dir.toFile());

    public void setLocalDirectoryOpener(java.util.function.Consumer<java.nio.file.Path> opener) {
        this.localDirectoryOpener = opener;
    }

    private static java.nio.file.Path platformPluginsDir() {
        try {
            return com.intellij.openapi.application.PathManager.getPluginsDir();
        } catch (Throwable t) {
            return null;
        }
    }

    public final javax.swing.JTextField localDirField = new com.intellij.ui.components.JBTextField(26);

    // ------------------------------------------------------------------
    // 更新来源行（T-UpdateSource T4 落地；T-ChannelBridge T5 升级为三态）
    // ------------------------------------------------------------------

    /**
     * 「更新来源」行（T-UpdateSource T4 落地；T-ChannelBridge T5 升级为三态）：
     * 平台 {@code pluginUpdateSources.xml} 里本插件的来源记账如实显示——
     * {@link SourceKind#MARKETPLACE} / {@link SourceKind#CUSTOM}（host）/ {@link SourceKind#MISSING}。
     *
     * <p>为什么显示**平台记账**而不是我们的自定义通道：T-UpdateSource 的黄字判据就是这条账
     * （{@code getPluginUpdateSourceId(id) == null} → 「无法更新插件。请选择其安装来源」），与自研更新器
     * 读 {@code update/update.json} 是两套账。用户在这里能一眼确认「平台认为它从哪儿更新」。</p>
     *
     * <p>三态而不是原样倒 URL（T5）：来源决定了**用户还能不能收到市场正式版**——平台给每个插件只留一条
     * 来源且来源之间不能串（计划 §2.1/§2.7 V1）。原样显示 {@code https://gitee.com/…/plugins.xml} 时用户
     * 看不出「我已经被排除在 Market 之外」，三态文案把这个后果说出来。</p>
     */
    public final JBLabel sourceLabel = new JBLabel(" ");

    /** 「修复来源」按钮（未登记时可见）：同步记账 → 就地刷新状态行，不用等平台自己自愈。 */
    public final JButton fixSourceButton = new JButton();

    /**
     * 「改用市场更新」出口（T5，计划 §五 T5「只留一个出口」）：
     * **只在来源是我们自己写的 {@link UpdateSourceHosts#REPO_URL} 时可见/可用**——其它自定义 host 是
     * 用户/企业的域（计划 §八），插件不替他们决定；未登记态的出口是隔壁的 {@link #fixSourceButton}。
     *
     * <p>点击调 T3 的同一个迁移函数（{@link UpdateSourceMigration#migrate()}，幂等、只改写 REPO_URL 一个值），
     * 成功后就地刷新来源行——改来源不需要重启（计划 §2.7 V3/V4），所以不整页重建。</p>
     *
     * <p>刻意**不做**「只用内测」反向出口（评审 M8）：那个场景不存在，内网/离线要锁 Gitee 用系统属性
     * {@code -Dmpvs.update.source=custom}（见 {@code update/UpdateSourcePolicy}，不进 UI）。</p>
     */
    public final JButton switchToMarketplaceButton = new JButton();

    /** 来源行容器（标签自带，同 {@link #localDirRow} 的内嵌标签形态）。 */
    public final JPanel sourceRow = buildSourceRow();

    private JPanel buildSourceRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        row.add(sourceLabel);
        row.add(fixSourceButton);
        row.add(switchToMarketplaceButton);
        return row;
    }

    /**
     * 静默升级提示行（T5，计划 §4.1 最后一行 + §五 T5）：
     * 「来源 = Marketplace 且当前运行的是 {@code -beta.N}」时说明两件事——平台更新按钮给的是稳定版；
     * 开启平台自动更新时，IDE 可能**自动**把内测版换成更高的正式版，用户会某天发现「我不在内测了」。
     *
     * <p>为什么用不可编辑的 {@link JBTextArea} 而不是 JBLabel：这句话要换行才读得下去（长句 + 一条属性名），
     * 多行只读文案在仓库里的既有形态就是它（同 {@link #copiesListLabel} / {@code notesArea}）；顺带也不会被
     * {@code SettingsPanelSearchableGuardTest} 当成「搜不到的设置项」——它不是设置，是披露。</p>
     */
    public final JBTextArea silentUpgradeHint = buildSilentUpgradeHint();

    private JBTextArea buildSilentUpgradeHint() {
        JBTextArea area = new JBTextArea(2, 42);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setBorder(null);
        area.setVisible(false);
        // 披露文案不是正文：走平台「上下文帮助」灰（T-UiHintGray，2026-12-10 用户真机反馈），
        // 与 McpConfigurable / PluginSettingsPanelSections 的既有灰字口径一致
        area.setForeground(UIUtil.getContextHelpForeground());
        return area;
    }

    /**
     * 内测提示条的<b>摘要行</b>（T-UpdateDiagnosticsLayout 方案 A：整段三行提示横在版本行下方把页面撑散，
     * 见计划 P2）。默认只显示这一行 + 「展开全文」链接，点开后 {@link #silentUpgradeHint} 才现身。
     *
     * <p>摘要只是<b>折叠态的入口文案</b>，{@link #silentUpgradeHint} 的全文一个字都不删不改
     * （{@code UpdateSectionTest.testBetaHintOnlyForMarketplaceWithBetaVersion} 逐字断言它）。</p>
     */
    public final JBLabel hintSummaryLabel = new JBLabel(MpSqlVisualizerBundle.message("settings.update.hint.summary"));

    /** 「展开全文 / 收起」链接（折叠条的唯一交互入口；文案在 {@link #renderSilentUpgradeHint} 与点击回调里切换）。 */
    public final LinkLabel<Object> hintToggleLink = new LinkLabel<>(
        MpSqlVisualizerBundle.message("settings.update.hint.expand"), null,
        (link, data) -> toggleHintExpanded());

    /** 折叠态是否已展开（默认折叠；每次重渲染从折叠起跑，见 {@link #renderSilentUpgradeHint}）。 */
    private boolean hintExpanded = false;

    /** 全文容器：折叠时整块隐藏（{@link #silentUpgradeHint} 自身的可见性仍只表示「是否内测版」）。 */
    private final JPanel hintDetailPanel = buildHintDetailPanel();

    private JPanel buildHintDetailPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        panel.setVisible(false);
        panel.add(silentUpgradeHint, BorderLayout.CENTER);
        return panel;
    }

    /**
     * 内测提示条（浅黄底 + 细边框的整块提示条）：摘要 + 展开链接 + 可折叠全文。
     * 底色/边框取 {@code JBColor.namedColor}（深浅主题各一档），不写死颜色。
     */
    public final JPanel hintBanner = buildHintBanner();

    private JPanel buildHintBanner() {
        JPanel banner = new JPanel(new BorderLayout(0, 4));
        banner.setOpaque(true);
        banner.setBackground(HINT_BANNER_BACKGROUND);
        banner.setBorder(JBUI.Borders.compound(
            JBUI.Borders.customLine(HINT_BANNER_BORDER, 1),
            JBUI.Borders.empty(6, 10)));
        banner.setVisible(false);
        JPanel summaryRow = new JPanel(new BorderLayout(8, 0));
        summaryRow.setOpaque(false);
        summaryRow.add(hintSummaryLabel, BorderLayout.CENTER);
        summaryRow.add(hintToggleLink, BorderLayout.EAST);
        banner.add(summaryRow, BorderLayout.NORTH);
        banner.add(hintDetailPanel, BorderLayout.CENTER);
        return banner;
    }

    /**
     * 诊断与维护卡片的内容槽（T-UpdateDiagnosticsLayout）：缓存 / 构建号 / 导入导出三行的控件都在
     * {@code PluginSettingsPanel} 手里（缓存计数、导入导出动作、面板级状态行），由设置面板填进来；
     * 本类只负责把它摆在卡片 2 与底部行之间。
     *
     * <p><b>声明位置有讲究</b>：Java 实例字段初始化器按声明顺序执行，而 {@link #buildLayout} 在构造器里跑，
     * 所以槽位必须在构造器之前（作为字段初始化）就位——晚于它会是 null（{@code Container.add(null)} 直接 NPE）。</p>
     */
    public final JPanel diagnosticsSlot = buildDiagnosticsSlot();

    private JPanel buildDiagnosticsSlot() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        return panel;
    }

    /** 来源读取 seam（T4：测试注入 fake，不触平台内部服务）。默认读真实记账（不抛）。 */
    private java.util.function.Supplier<String> currentSourceHost = () -> {
        try {
            return PluginUpdateSourceSync.currentHost();
        } catch (Throwable e) {
            return null;
        }
    };

    /** 测试缝（包内）：注入来源读取。 */
    void setCurrentSourceHost(java.util.function.Supplier<String> reader) {
        this.currentSourceHost = reader;
    }

    /** 来源修复 seam（T4：测试注入 fake 断言参数与调用次数；默认走同一套 {@link PluginUpdateSourceSync#apply}）。 */
    private java.util.function.Function<String, PluginUpdateSourceSync.Outcome> sourceFixer =
        host -> PluginUpdateSourceSync.apply(host);

    /** 测试缝（包内）：注入来源修复。 */
    void setSourceFixer(java.util.function.Function<String, PluginUpdateSourceSync.Outcome> fixer) {
        this.sourceFixer = fixer;
    }

    /**
     * 自定义仓库可达性 seam（T4/T3：修复时决定写自定义 host 还是回落 Marketplace）。
     * 默认 {@link UpdateSourceHosts#reachable}（3s 超时 HEAD）；测试注入 fake 不触网。
     */
    private java.util.function.Predicate<String> sourceReachability = url -> UpdateSourceHosts.reachable(url);

    /** 测试缝（包内）：注入可达性预检。 */
    void setSourceReachability(java.util.function.Predicate<String> reachability) {
        this.sourceReachability = reachability;
    }

    /**
     * 「改用市场更新」出口的迁移 seam（T5）：默认调 T3 的同一个 {@link UpdateSourceMigration#migrate()}——
     * 幂等、只改写 {@link UpdateSourceHosts#REPO_URL} 一个值、{@code custom} 策略下不动（回滚档）。
     */
    private java.util.function.Supplier<UpdateSourceMigration.Result> sourceMigrator =
        UpdateSourceMigration::migrate;

    /** 测试缝（包内）：注入迁移动作。 */
    void setSourceMigrator(java.util.function.Supplier<UpdateSourceMigration.Result> migrator) {
        this.sourceMigrator = migrator;
    }

    /**
     * 运行版本 seam（T5 静默升级提示的触发判据）：默认读自身 {@code META-INF/plugin.xml}
     * （{@link PluginVersion#current()}，非打包/异常环境返回 null）。测试注入 {@code -beta.N} 版本。
     */
    private java.util.function.Supplier<String> runningVersion = PluginVersion::current;

    /** 测试缝（包内）：注入运行版本。 */
    void setRunningVersion(java.util.function.Supplier<String> version) {
        this.runningVersion = version;
    }

    /** 最近一次读到的来源 host（null = 未登记）；语言切换 rebuild 按它重渲染，不重打平台服务。 */
    private String lastSourceHost = null;

    /** 来源三态判定（纯函数；null/空白 = 未登记）。host 等价口径沿用 {@link PluginUpdateSourceSync#sameHost}。 */
    SourceKind sourceKindOf(String host) {
        String trimmed = host == null ? null : host.trim();
        if (trimmed == null || trimmed.isEmpty()) return SourceKind.MISSING;
        return PluginUpdateSourceSync.sameHost(trimmed, PluginUpdateSourceSync.MARKETPLACE_HOST)
            ? SourceKind.MARKETPLACE
            : SourceKind.CUSTOM;
    }

    /**
     * 来源行文案（三态 → 一句人话；{@link #renderUpdateSource} 与单测共用，纯函数）。
     *
     * <p>反向验证锚点（T5）：把这里改成恒返回 {@code settings.update.source.marketplace}（忽略 host）后，
     * {@code UpdateSectionTest.testSourceRowThreeStates} 应**恰 1 条**转红——其余来源相关用例要么只断言
     * 行为（按钮可见性/迁移 seam），要么用「点前点后文本相同」的写法，不受显示口径影响。</p>
     */
    String sourceTextOf(String host) {
        String prefix = MpSqlVisualizerBundle.message("settings.update.source") + ": ";
        return switch (sourceKindOf(host)) {
            case MARKETPLACE -> prefix + MpSqlVisualizerBundle.message("settings.update.source.marketplace");
            // host 已在 sourceKindOf 里判过非空白，这里 trim 只为去掉记账里可能带的尾随空白
            case CUSTOM -> prefix + MpSqlVisualizerBundle.message(
                "settings.update.source.custom", host == null ? "" : host.trim());
            case MISSING -> prefix + MpSqlVisualizerBundle.message("settings.update.source.missing");
        };
    }

    /** 行内标签（面板统一标签列装不下嵌套行，这里自带一个；搜索索引经同 key 配对）。 */
    public final JBLabel localDirLabel = new JBLabel();

    public final JButton browseLocalDirButton = new JButton();
    public final JButton openLocalDirButton = new JButton();
    public final JButton localCheckButton = new JButton();

    /** 目录合法性/扫描状态行（EDT 单点渲染 renderLocalDirStatus；动态文案，不进搜索索引）。 */
    public final JBLabel localDirStatusLabel = new JBLabel(" ");

    /** 最近一次扫描读数（语言切换 updateTexts 重渲染状态行用；null = 尚未扫过）。 */
    private cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult lastLocalScan = null;

    /** 输入防抖（EDT 单发定时器；disposeUiResources 必须停掉，防面板销毁后回调写 UI）。 */
    private final javax.swing.Timer localDirDebounceTimer;

    /**
     * 本地安装包目录行容器（标签 + 字段 + 浏览 + 打开 + 检测；状态行单独一行）。
     *
     * <p>T-UpdateDiagnosticsLayout（方案 A）：从一行 FlowLayout 拆成「标签在上 / 输入框撑满 + 三个按钮在右」——
     * 原先 5 个控件挤一行，窗口窄一点就折行（用户截图实证 P3）。控件本身与监听不变。</p>
     */
    public final JPanel localDirRow;

    // ------------------------------------------------------------------
    // 同 id 多副本（T-MultiCopy T3）：副本表 + 「隔离并重试」
    // ------------------------------------------------------------------

    /** 副本表标题（「发现 N 份同 id 插件副本，本次未执行替换」；N = {@link #blockedCopyDirs} 条数）。 */
    public final JBLabel copiesTitleLabel = new JBLabel();

    /**
     * 副本目录清单（最多 {@link #MAX_COPY_ROWS} 行，超出折成「等 N 项」）。
     *
     * <p>为什么用不可编辑的 {@link JBTextArea} 而不是列表控件：这些路径是**读数**不是可选项——用户在这一行
     * 要看到「到底哪几个目录在捣乱」，选中/滚动都不该被引入；多行 label 在 GridBag 里会被压成一行。</p>
     */
    public final JBTextArea copiesListLabel = new JBTextArea(3, 42);

    /** 「隔离并重试」按钮（{@link State#BlockedByCopies} 时可见、可点）。 */
    public final JButton quarantineCopiesButton = new JButton();

    /** 副本表容器（标题 + 目录清单 + 按钮）。 */
    public final JPanel copiesContainer = buildCopiesContainer();

    private JPanel buildCopiesContainer() {
        JPanel container = new JPanel(new BorderLayout(0, 4));
        container.setOpaque(false);
        container.setVisible(false);
        container.add(copiesTitleLabel, BorderLayout.NORTH);
        container.add(copiesListLabel, BorderLayout.CENTER);
        JPanel buttonRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttonRow.setOpaque(false);
        buttonRow.add(quarantineCopiesButton);
        container.add(buttonRow, BorderLayout.SOUTH);
        return container;
    }


    /** R62：兜底链接行（Marketplace + Gitee 双源）——只在「检查失败且通道缺失」态可见。 */
    private final JPanel fallbackLinksContainer = buildFallbackLinks();

    private JPanel buildFallbackLinks() {
        JPanel row = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        row.setVisible(false);
        LinkLabel<Object> marketplace = new LinkLabel<>(
            MpSqlVisualizerBundle.message("settings.update.fallback.marketplace"), null,
            (link, data) -> SafeBrowser.browse(UpdateSource.MARKETPLACE_URL));
        LinkLabel<Object> gitee = new LinkLabel<>(
            MpSqlVisualizerBundle.message("settings.update.fallback.gitee"), null,
            (link, data) -> SafeBrowser.browse(UpdateSource.GITEE_RELEASES_URL));
        row.add(marketplace);
        row.add(gitee);
        return row;
    }

    private final PluginSettings settings;

    public UpdateSection(PluginSettings settings) {
        super(new GridBagLayout());
        this.settings = settings;
        notesTitleLabel.setName("notesTitle");

        // 变更日志容器：标题行（左标题 + 右链接）+ 滚动日志区（初始隐藏）
        notesContainer = new JPanel(new BorderLayout(0, 2));
        JPanel notesTitleRow = new JPanel(new BorderLayout(8, 0));
        notesTitleRow.add(notesTitleLabel, BorderLayout.WEST);
        notesTitleRow.add(giteeLink, BorderLayout.EAST);
        notesContainer.add(notesTitleRow, BorderLayout.NORTH);
        JScrollPane notesScroll = new JScrollPane(notesArea);
        notesScroll.setBorder(UIUtil.getTextFieldBorder());
        notesScroll.setVisible(false);
        notesContainer.add(notesScroll, BorderLayout.CENTER);

        // 安装完成容器：左「已安装」标签 + 右「立即重启」按钮
        doneContainer = new JPanel(new BorderLayout(8, 0));
        doneContainer.add(installedLabel, BorderLayout.WEST);
        doneContainer.add(restartButton, BorderLayout.EAST);

        // T-ErrReport：需求池报告容器（报告问题按钮 + 需求池网页链接）
        feedbackContainer = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        feedbackContainer.setOpaque(false);
        feedbackContainer.add(reportProblemButton);
        feedbackContainer.add(feedbackPoolLink);

        notesArea.setEditable(false);
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        // T-MultiCopy T3：副本目录清单是读数（路径可能很长，自动换行 + 不可编辑 + 背景跟面板）
        copiesListLabel.setEditable(false);
        copiesListLabel.setLineWrap(true);
        copiesListLabel.setWrapStyleWord(true);
        copiesListLabel.setOpaque(false);
        copiesListLabel.setBorder(null);
        // T-M28.1：三按钮事件绑定（此前缺失——用户实测点击检查更新无反应；测试盲区：只测渲染未测交互）
        checkButton.addActionListener(e -> runCheck(Channel.STABLE));
        checkPreviewButton.addActionListener(e -> runCheck(Channel.PREVIEW));
        checkPreviewButton.setVisible(false);
        installButton.addActionListener(e -> runInstall());
        restartButton.addActionListener(e -> restartIde());
        // T-UpdateSource T4：未登记时的一键修复（后台同步 + 就地刷新，绝不阻塞 EDT）
        fixSourceButton.addActionListener(e -> runFixUpdateSource());
        // T-ChannelBridge T5：来源是我们自己写的 Gitee 时的唯一出口——改回市场更新
        switchToMarketplaceButton.addActionListener(e -> runSwitchToMarketplace());
        // T-MultiCopy T3：隔离多出来的副本 → 自动重跑一次安装（全程 BGT，不占 EDT）
        quarantineCopiesButton.addActionListener(e -> runQuarantineAndRetry());
        // T-ErrReport：报告问题（手动形态，无异常预填）
        reportProblemButton.addActionListener(e -> FeedbackReporting.openManualDialog());
        // T-LocalUpdateDir：本地目录行控件编排 + 交互绑定（浏览/打开/检测 + 输入防抖校验）
        localDirRow = new JPanel(new BorderLayout(8, 2));
        localDirRow.setOpaque(false);
        localDirRow.add(localDirLabel, BorderLayout.NORTH);
        localDirRow.add(localDirField, BorderLayout.CENTER);
        JPanel localDirButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        localDirButtons.setOpaque(false);
        localDirButtons.add(browseLocalDirButton);
        localDirButtons.add(openLocalDirButton);
        localDirButtons.add(localCheckButton);
        localDirRow.add(localDirButtons, BorderLayout.EAST);
        localDirDebounceTimer = new javax.swing.Timer(LOCAL_DIR_DEBOUNCE_MS, e -> validateLocalDirAsync());
        localDirDebounceTimer.setRepeats(false);
        browseLocalDirButton.addActionListener(e -> browseLocalDir());
        openLocalDirButton.addActionListener(e -> openLocalDir());
        localCheckButton.addActionListener(e -> runCheck(Channel.LOCAL));
        localDirField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) { scheduleLocalDirValidation(); }
            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) { scheduleLocalDirValidation(); }
            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) { scheduleLocalDirValidation(); }
        });
        buildLayout();
        resetState();
        updateTexts();
    }

    // ------------------------------------------------------------------
    // 布局（T-UpdateDiagnosticsLayout 方案 A：三张分组卡片 + 底部一行）
    // ------------------------------------------------------------------

    private void buildLayout() {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.anchor = GridBagConstraints.WEST;
        gbc.insets = new Insets(2, 0, 2, 0);

        // 卡片 1：版本与更新（版本行 / 来源行 / 内测提示条 / 进度 / 副本表 / 变更日志 / 安装完成 / 兜底链接）
        addRow(buildVersionCard(), gbc);
        // 卡片 2：本地安装包（目录输入行 + 状态行）
        addRow(buildLocalPackageCard(), gbc);
        // 卡片 3：诊断与维护（内容由设置面板填进 diagnosticsSlot）
        addRow(diagnosticsSlot, gbc);
        // 底部一行：抢先体验勾选（左）+ 报告问题/需求池（右）
        addRow(buildFooterRow(), gbc);
        // 底部占位（与设置页整体一致：内容顶置）
        gbc.gridy++;
        gbc.weighty = 1.0;
        gbc.fill = GridBagConstraints.BOTH;
        add(new JPanel(), gbc);
    }

    /** 卡片 1「版本与更新」：两列行（左标签列 + 右控件列）与整行块混排。 */
    private JPanel buildVersionCard() {
        JPanel content = new JPanel(new GridBagLayout());
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = 0;
        g.anchor = GridBagConstraints.WEST;
        g.insets = new Insets(2, 0, 2, 0);

        // 版本行：左标签列沿用「版本信息」（搜索索引 settings.update.versionInfo 那条要有真实控件
        // 可定位，否则成为「搜得到跳不到」的幽灵项）；右列 = 版本号 + 状态 + 右侧按钮。
        // versionLabel 自带「当前版本: 」前缀，故不再叠一个同义小标签。
        g.gridx = 0;
        g.gridwidth = 1;
        g.weightx = 0.0;
        g.anchor = GridBagConstraints.NORTHWEST;
        content.add(new JBLabel(MpSqlVisualizerBundle.message("settings.update.versionInfo")), g);
        g.gridx = 1;
        g.weightx = 1.0;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.anchor = GridBagConstraints.WEST;
        content.add(buildVersionRow(), g);
        g.gridy++;
        // T-UpdateSource T4：更新来源行（版本行正下方——平台认为「从哪儿更新」与版本同读）
        fullRow(content, g, sourceRow);
        // T-ChannelBridge T5 + T-UpdateDiagnosticsLayout：静默升级提示收成一条可展开的提示条
        fullRow(content, g, hintBanner);
        fullRow(content, g, progressBar);
        // T-MultiCopy T3：同 id 多副本的副本表 + 「隔离并重试」（仅 BlockedByCopies 态可见）
        fullRow(content, g, copiesContainer);
        fullRow(content, g, notesContainer);
        fullRow(content, g, doneContainer);
        // R62：通道 404 兜底链接行（仅该态可见）
        fullRow(content, g, fallbackLinksContainer);
        // 标签列定宽：与卡片 3 的左列对齐（英文「Version info」较窄，150 逻辑像素两语都够）
        ((GridBagLayout) content.getLayout()).columnWidths = new int[]{JBUI.scale(150), 0};
        return updateCard("settings.update.card.version", "settings.update.card.version.sub", content);
    }

    /** 卡片内「整行块」：跨两列、撑满横向。 */
    private static void fullRow(JPanel content, GridBagConstraints g, JComponent component) {
        g.gridx = 0;
        g.gridwidth = 2;
        g.weightx = 1.0;
        g.fill = GridBagConstraints.HORIZONTAL;
        content.add(component, g);
        g.gridy++;
    }

    /**
     * 版本行（当前版本号 + 状态 + 右侧按钮）。
     *
     * <p>用 BorderLayout 而不是单个 FlowLayout：按钮固定靠右，窗口变窄时只有中间的状态文字折行
     * （原布局是五个控件挤一个 FlowLayout，窄一点按钮就被挤到下一行，见计划 P3）。</p>
     */
    private JPanel buildVersionRow() {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        left.add(versionLabel);
        left.add(statusLabel);
        row.add(left, BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.add(checkButton);
        right.add(checkPreviewButton);
        right.add(installButton);
        row.add(right, BorderLayout.EAST);
        return row;
    }

    /** 卡片 2「本地安装包」：目录输入行 + 状态行（各自独立一行）。 */
    private JPanel buildLocalPackageCard() {
        JPanel content = new JPanel(new GridBagLayout());
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = 0;
        g.anchor = GridBagConstraints.WEST;
        g.insets = new Insets(2, 0, 2, 0);
        // T-LocalUpdateDir：本地安装包目录行（输入行与状态行拆开——原布局挤在版本行下面一片）
        fullRow(content, g, localDirRow);
        fullRow(content, g, localDirStatusLabel);
        return updateCard("settings.update.card.local", "settings.update.card.local.sub", content);
    }

    /** 底部一行：抢先体验勾选（左）+ 报告问题/需求池（右，弱化链接行）。 */
    private JPanel buildFooterRow() {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(autoCheckCheck, BorderLayout.WEST);
        row.add(feedbackContainer, BorderLayout.EAST);
        return row;
    }

    private void addRow(javax.swing.JComponent component, GridBagConstraints gbc) {
        gbc.gridx = 0;
        gbc.gridy++;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        add(component, gbc);
    }

    // ------------------------------------------------------------------
    // 状态机渲染
    // ------------------------------------------------------------------

    /** 检查结果渲染（EDT；测试直接调用）。 */
    public void renderCheck(PluginUpdateRunner.CheckResult result) {
        notPublished = false;
        // 新一次检查落地：上一次「已移交 IDE 插件市场」的说明必须清掉
        marketplaceHandoff = false;
        // T-LocalUpdateDir：远端通道独占「变更日志 + Gitee 链接」表头；本地通道渲染时另设
        notesTitleLabel.setText(MpSqlVisualizerBundle.message("settings.update.changelog"));
        giteeLink.setVisible(true);
        if (result instanceof PluginUpdateRunner.CheckResult.Available a) {
            pendingManifest = a.manifest();
            notesArea.setText(renderNotes(a.manifest()));
            state = State.Available;
        } else if (result instanceof PluginUpdateRunner.CheckResult.UpToDate) {
            pendingManifest = null;
            failureKind = null;
            state = State.UpToDate;
        } else if (result instanceof PluginUpdateRunner.CheckResult.Failure f) {
            pendingManifest = null;
            state = State.Failed;
            failureReason = f.message();
            failureKind = f.kind();
        } else {
            failureKind = null;
        }
        renderState();
    }

    // ------------------------------------------------------------------
    // 更新来源行（T-UpdateSource T4 状态如实显示 + 一键修复；T-ChannelBridge T5 三态 + 出口 + 提示）
    // ------------------------------------------------------------------

    /** 重读平台记账并渲染来源行（{@link #resetState} / 修复后调用；EDT）。 */
    void refreshUpdateSource() {
        try {
            lastSourceHost = currentSourceHost.get();
        } catch (Throwable e) {
            lastSourceHost = null;
        }
        renderUpdateSource(null);
    }

    /**
     * 来源行渲染（EDT 单点）。{@code outcome} 非空 = 刚跑完修复/迁移，直接采用其结果（不再重读平台服务，
     * 避免「写成功但读侧慢一拍」把状态画回旧值）；null = 按 {@link #lastSourceHost} 缓存重渲染
     * （语言切换 {@link #updateTexts} 走这条，与 localDirStatusLabel 的 P-3 钉子同源）。
     *
     * <p>三个控件都由**同一个 host 读数**驱动，不各自读一次平台服务：
     * 状态行（三态文案）、修复按钮（未登记才有）、改用市场按钮（只有我们自己写的 Gitee 才有）、
     * 静默升级提示（Marketplace + {@code -beta.N}）。</p>
     */
    void renderUpdateSource(PluginUpdateSourceSync.Outcome outcome) {
        String host;
        if (outcome instanceof PluginUpdateSourceSync.Applied applied) {
            host = applied.host();
        } else if (outcome instanceof PluginUpdateSourceSync.AlreadySet alreadySet) {
            host = alreadySet.host();
        } else if (outcome == null) {
            host = lastSourceHost;
        } else {
            // 写失败/服务缺失/探测失败：记账仍是空的（或仍是旧值），按「未登记」如实显示并留着修复按钮
            host = null;
        }
        lastSourceHost = host;
        // 服务缺失（243 等旧平台没有 PluginUpdateSourceService）时必须**说明为什么点了没变化**，
        // 否则「修复来源」看起来就是个坏按钮（2026-12-08 沙盒真机反馈）。
        // T-SourceProbe262 T3 把这句话拆两档：平台**确实**没能力（类缺失 / 能力开关关闭）才说
        // 「不支持登记」；服务在却对不上方法形态属**我们**的探测失败，说「探测失败，详见 idea.log」
        // 并保留「修复来源」可重试——旧代码把后者也打成「不支持」，把用户劝退在一个能修的故障上。
        boolean unsupported = outcome instanceof PluginUpdateSourceSync.Unavailable
            || outcome instanceof PluginUpdateSourceSync.Unsupported;
        boolean probeFailed = outcome instanceof PluginUpdateSourceSync.ProbeFailed;
        String stateSuffix = unsupported
            ? " · " + MpSqlVisualizerBundle.message("settings.update.source.unsupported")
            : probeFailed
                ? " · " + MpSqlVisualizerBundle.message("settings.update.source.probeFailed")
                : "";
        sourceLabel.setText(sourceTextOf(host) + stateSuffix);
        // T-ChannelBridge T5（评审定稿）：提示按**当前态**给，一段话讲三种态会让用户读 80% 无关内容；
        // 「市场被排除」这个后果只在自定义态成立，写在别的态就是噪音（工具提示同理，别让悬停也念错）。
        sourceLabel.setToolTipText(MpSqlVisualizerBundle.message(
            unsupported ? "settings.update.source.unsupported.tip"
                : probeFailed ? "settings.update.source.probeFailed.tip"
                : switch (sourceKindOf(host)) {
                    case MARKETPLACE -> "settings.update.source.tip.marketplace";
                    case CUSTOM -> "settings.update.source.tip.custom";
                    case MISSING -> "settings.update.source.tip.missing";
                }));
        fixSourceButton.setVisible(host == null);
        fixSourceButton.setEnabled(host == null);
        // T5 出口：只在我们自己写的 Gitee 来源上给——别人的自定义 host 不越权（计划 §八），
        // 未登记态的出口是 fixSourceButton（补一条 Marketplace），两态互斥。
        boolean canSwitchToMarketplace = PluginUpdateSourceSync.sameHost(host, UpdateSourceHosts.REPO_URL);
        switchToMarketplaceButton.setVisible(canSwitchToMarketplace);
        switchToMarketplaceButton.setEnabled(canSwitchToMarketplace);
        // T5 静默升级提示：来源已回到 Marketplace、而当前跑的是 -beta.N 时，用户随时可能被平台的
        // 自动更新换成正式版（计划 §4.1 最后一行）——这句话必须在他还没被换掉时就能看到。
        renderSilentUpgradeHint(host);
    }

    /**
     * 静默升级提示的可见性/文案（EDT；{@link #renderUpdateSource} 末尾调用，语言切换亦经此重渲染）。
     *
     * <p>触发条件两个都要满足：来源 = Marketplace（否则平台压根不会推正式版）且运行版本是 {@code -beta.N}
     * （正式版用户没有「不在内测了」这回事，多一句只会变成噪音）。</p>
     */
    private void renderSilentUpgradeHint(String host) {
        boolean beta = sourceKindOf(host) == SourceKind.MARKETPLACE
            && isBetaChannelVersion(runningVersion.get());
        silentUpgradeHint.setVisible(beta);
        silentUpgradeHint.setText(beta ? MpSqlVisualizerBundle.message("settings.update.source.betaHint") : "");
        // T-UpdateDiagnosticsLayout：整条提示（摘要 + 展开全文）由 hintBanner 承载；折叠态只显示
        // 一行摘要，全文在 hintDetailPanel 里。每次重渲染都从折叠起跑——否则「上次展开过，切了
        // 来源再回来还是展开的」，语言切换也不会把展开态带进新语言。
        hintBanner.setVisible(beta);
        hintExpanded = false;
        hintDetailPanel.setVisible(false);
        hintToggleLink.setText(MpSqlVisualizerBundle.message("settings.update.hint.expand"));
    }

    /** 内测提示条「展开全文 / 收起」（折叠条的唯一点击入口；只动自身显隐，不碰状态机）。 */
    private void toggleHintExpanded() {
        hintExpanded = !hintExpanded;
        hintDetailPanel.setVisible(hintExpanded);
        hintToggleLink.setText(MpSqlVisualizerBundle.message(
            hintExpanded ? "settings.update.hint.collapse" : "settings.update.hint.expand"));
        revalidate();
        repaint();
    }

    /**
     * 「改用市场更新」出口（T5）：后台线程调 T3 的同一个迁移函数，EDT 就地刷新来源行——**不整页重建**
     * （改来源不需要重启：平台文案与 {@code PluginUpdateSourceFilter} 的流式重算已证，计划 §2.7 V3/V4）。
     *
     * <p>成功（{@code UpdateSourceMigration.Result.Migrated}）按迁移的写入值直接渲染，不重读平台服务——
     * 与 {@link #runFixUpdateSource} 同一条「写成功但读侧慢一拍」纪律。没改成（策略是 {@code custom} 的回滚档 /
     * 服务不可用 / 写失败）就如实重读一次：行上显示什么，就是账本里真实的样子，按钮保持可点可重试。</p>
     */
    private void runSwitchToMarketplace() {
        switchToMarketplaceButton.setEnabled(false);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            UpdateSourceMigration.Result result;
            try {
                result = sourceMigrator.get();
            } catch (Throwable failure) {
                result = new UpdateSourceMigration.Skipped(
                    failure.getMessage() != null ? failure.getMessage() : failure.toString());
            }
            UpdateSourceMigration.Result resultFinal = result;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (isDisplayable()) {
                    if (resultFinal instanceof UpdateSourceMigration.Migrated) {
                        // migrate() 的写入值恒为 Marketplace 语义（apply(null)），不拼 host 字符串
                        renderUpdateSource(
                            new PluginUpdateSourceSync.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST));
                    } else {
                        refreshUpdateSource();
                    }
                    revalidate();
                    repaint();
                }
            });
        });
    }

    /**
     * 一键修复来源（T4）：后台线程做可达性预检 + 记账同步，EDT 回渲染——**不阻塞 EDT**
     * （预检默认 3s 超时，即便有缓存也不在 EDT 上打网络）。
     *
     * <p>与安装路径同一套优先级（计划 §4.1 保护 1）：自定义仓库清单可达才写它，否则回落 Marketplace。</p>
     */
    private void runFixUpdateSource() {
        fixSourceButton.setEnabled(false);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            String host = sourceReachability.test(UpdateSourceHosts.REPO_URL) ? UpdateSourceHosts.REPO_URL : null;
            PluginUpdateSourceSync.Outcome outcome;
            try {
                outcome = sourceFixer.apply(host);
            } catch (Throwable failure) {
                outcome = new PluginUpdateSourceSync.Failed(
                    failure.getMessage() != null ? failure.getMessage() : failure.toString());
            }
            PluginUpdateSourceSync.Outcome outcomeFinal = outcome;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (isDisplayable()) {
                    renderUpdateSource(outcomeFinal);
                    revalidate();
                    repaint();
                }
            });
        });
    }

    /** 日志区内容：changeNotes + 兼容性警告（sinceBuild 高于当前 IDE 构建时提示不阻塞）。 */
    private String renderNotes(UpdateManifest manifest) {
        StringBuilder sb = new StringBuilder();
        sb.append(manifest.changeNotes() != null ? manifest.changeNotes() : "—");
        Integer current = currentBuildMajor();
        if (manifest.warnsIncompatible(current)) {
            sb.append("\n").append(
                MpSqlVisualizerBundle.message("settings.update.incompatible", manifest.sinceBuild(), current));
        }
        return sb.toString();
    }

    /** 当前 IDE 构建主号（如 `243`）；读取失败返回 null。 */
    private Integer currentBuildMajor() {
        String build = ApplicationInfo.getInstance().getBuild().asStringWithoutProductCode();
        if (build == null) return null;
        Matcher m = Pattern.compile("^\\d+").matcher(build);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * 安装结果渲染（EDT；测试直接调用）。五分支：热生效 / 回退重启 / 未发布（404 友好态）/
     * 多副本拦下（T-MultiCopy T2）/ 失败（保留 pendingManifest 区分文案）。
     */
    public void renderInstall(PluginUpdateRunner.InstallResult result) {
        failureReason = result instanceof PluginUpdateRunner.InstallResult.Failed f ? f.message() : null;
        notPublished = result instanceof PluginUpdateRunner.InstallResult.NotPublished;
        blockedCopyDirs = result instanceof PluginUpdateRunner.InstallResult.BlockedByCopies blocked
            ? blocked.dirs()
            : java.util.List.of();
        restartQuarantinedCopies =
            result instanceof PluginUpdateRunner.InstallResult.InstalledRestartRequired restart
                ? restart.quarantinedCopies()
                : 0;
        // 新一次安装结果落地：上一次隔离失败的痕迹必须清掉，否则重试成功后还挂着旧报错
        quarantineFailure = null;
        if (result instanceof PluginUpdateRunner.InstallResult.InstalledDynamic) {
            state = State.InstalledLive;
        } else if (result instanceof PluginUpdateRunner.InstallResult.InstalledRestartRequired) {
            state = State.Installed;
        } else if (result instanceof PluginUpdateRunner.InstallResult.BlockedByCopies) {
            state = State.BlockedByCopies;
        } else if (result instanceof PluginUpdateRunner.InstallResult.NotPublished) {
            state = State.Failed;
        } else {
            state = State.Failed;
        }
        renderState();
    }

    private void renderState() {
        State s = state;
        boolean done = s == State.Installed || s == State.InstalledLive;
        checkButton.setEnabled(!done && s != State.Checking && s != State.Downloading);
        checkPreviewButton.setEnabled(checkButton.isEnabled());
        installButton.setVisible(s == State.Available || s == State.Downloading);
        installButton.setEnabled(s == State.Available);
        restartButton.setVisible(s == State.Installed);
        installedLabel.setVisible(s == State.Installed);
        progressBar.setVisible(s == State.Downloading);
        progressBar.setIndeterminate(true);
        notesContainer.setVisible(s == State.Available);
        doneContainer.setVisible(s == State.Installed);
        // T-MultiCopy T3：副本表只在「本次被多副本拦下」时出现；按钮始终可点（隔离失败必须能重试）
        copiesContainer.setVisible(s == State.BlockedByCopies);
        quarantineCopiesButton.setEnabled(s == State.BlockedByCopies);
        if (s == State.BlockedByCopies) renderCopiesList();
        // R62：兜底链接行在「检查失败且通道缺失」或「包未发布」态可见（网络态/其他安装失败/其他态隐藏）
        fallbackLinksContainer.setVisible(s == State.Failed && (
            (pendingManifest == null && failureKind == PluginUpdateRunner.FailureKind.CHANNEL_MISSING) || notPublished
        ));
        // T-UpdateDiagnosticsLayout：状态徽章化（轻量）——只上色/加细边框，文本一个字不动。
        // 成功=绿、可用更新=蓝、失败=红，其余（无状态/检查中/下载中/被多副本拦下）=默认。
        StatusTone tone = StatusTone.NEUTRAL;
        switch (s) {
            case UpToDate, Installed, InstalledLive -> tone = StatusTone.SUCCESS;
            case Available -> tone = StatusTone.INFO;
            case Failed -> tone = StatusTone.ERROR;
            default -> tone = StatusTone.NEUTRAL;
        }
        applyStatusTone(statusLabel, tone);
        switch (s) {
            case Checking -> statusLabel.setText(MpSqlVisualizerBundle.message("settings.update.checking"));
            case UpToDate -> statusLabel.setText(MpSqlVisualizerBundle.message("settings.update.upToDate"));
            case Available -> {
                // T-更新通知通道文案：远端载荷按来源分流通道标注（市场胜出时装的是 Marketplace 包，
                // 与 Gitee 清单载荷共用一行会重犯「市场包标 Gitee 通道」的失真）；本地包无网络来源，
                // pendingLocalPackage 分支保持原 key 不带通道标注
                StringBuilder text = new StringBuilder();
                if (pendingLocalPackage == null && pendingManifest != null
                    && pendingManifest.source() == ManifestSource.MARKETPLACE) {
                    text.append(MpSqlVisualizerBundle.message(
                        "settings.update.available.marketplace", pendingVersion() != null ? pendingVersion() : "?"));
                } else {
                    text.append(MpSqlVisualizerBundle.message(
                        "settings.update.available", pendingVersion() != null ? pendingVersion() : "?"));
                }
                // T-UpdateMarketplaceViaIde L2：点了「下载并安装」已移交给 IDE 插件市场，本页不再下载
                if (marketplaceHandoff && pendingLocalPackage == null
                    && pendingManifest != null && pendingManifest.source() == ManifestSource.MARKETPLACE) {
                    text.append('\n').append(MpSqlVisualizerBundle.message("settings.update.marketplace.handoff"));
                }
                statusLabel.setText(text.toString());
            }
            case Downloading -> statusLabel.setText(MpSqlVisualizerBundle.message("settings.update.downloading"));
            case Installed -> {
                statusLabel.setText(MpSqlVisualizerBundle.message("settings.update.installed"));
                if (restartQuarantinedCopies > 0) {
                    statusLabel.setText(statusLabel.getText() + "\n" + MpSqlVisualizerBundle.message(
                        "settings.update.installed.quarantineHint", restartQuarantinedCopies));
                }
            }
            case InstalledLive -> statusLabel.setText(MpSqlVisualizerBundle.message("settings.update.installedLive"));
            // T-MultiCopy T2/T3：被多副本前置门拦下——状态行只报「N 份副本、本次没替换」这一句，
            // 目录清单与一键隔离在副本表（{@link #copiesContainer}）里；隔离失败的原因叠在这里
            // （副本还在原地、安装仍未做，所以状态仍是这一支，按钮也就还点得动）
            case BlockedByCopies -> {
                statusLabel.setText(MpSqlVisualizerBundle.message(
                    "settings.update.copies.blocked", blockedCopyDirs.size()));
                if (quarantineFailure != null) {
                    statusLabel.setText(statusLabel.getText() + "\n" + MpSqlVisualizerBundle.message(
                        "settings.update.installFailed", quarantineFailure));
                }
            }
            case Failed -> {
                // R62：检查失败按 FailureKind 分流文案（三态可诊断）；安装失败（pendingManifest 非空）另走下面两支
                if (pendingManifest == null && failureKind != null) {
                    statusLabel.setText(MpSqlVisualizerBundle.message(
                        failureKind == PluginUpdateRunner.FailureKind.CHANNEL_MISSING
                            ? "settings.update.fail.channel404"
                            : "settings.update.fail.network",
                        failureReason != null ? failureReason : "?"));
                } else if (notPublished) {
                    // T-DevUpdateChannel：包没发布（HTTP 404/410）不渲染异常原文，给友好文案 + 发布页链接
                    statusLabel.setText(MpSqlVisualizerBundle.message("settings.update.notPublished"));
                } else {
                    statusLabel.setText(MpSqlVisualizerBundle.message(
                        "settings.update." + (pendingManifest == null ? "checkFailed" : "installFailed"),
                        failureReason != null ? failureReason : "?"));
                }
            }
            case Idle -> statusLabel.setText(" ");
        }
        // T-DevUpdateChannel / T-LocalUpdateDir：三条通道共用同一状态机，只在文案尾巴标出通道避免误读
        if (channel == Channel.PREVIEW && s != State.Idle) {
            statusLabel.setText(statusLabel.getText() + MpSqlVisualizerBundle.message("settings.update.channel.preview"));
        }
        if (channel == Channel.LOCAL && s != State.Idle) {
            statusLabel.setText(statusLabel.getText() + MpSqlVisualizerBundle.message("settings.update.channel.local"));
        }
    }

    /** 待装版本号（远端 = 清单；本地 = 扫描出的包；状态机渲染共用）。 */
    private String pendingVersion() {
        if (pendingManifest != null) return pendingManifest.version();
        return pendingLocalPackage != null ? pendingLocalPackage.version() : null;
    }

    /** 设置页打开时的项目上下文（应用级设置页没有项目 → null；平台两参入口声明为可空）。 */
    private Project currentProjectOrNull() {
        try {
            return com.intellij.openapi.project.ProjectManager.getInstance()
                .getOpenProjects().length > 0
                ? com.intellij.openapi.project.ProjectManager.getInstance().getOpenProjects()[0]
                : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // 同 id 多副本（T-MultiCopy T3）：副本表渲染 + 一键隔离并重试
    // ------------------------------------------------------------------

    /**
     * 副本表渲染（EDT 单点；{@link #renderState} 在 {@link State#BlockedByCopies} 时调用）。
     *
     * <p>目录清单最多 {@link #MAX_COPY_ROWS} 条（计划口径），超出折成「等 N 项」——真机现场通常 2~3 份，
     * 但用户手动备份可能堆到十几份，不设上限会把设置页顶出窗口。完整清单进 tooltip。</p>
     */
    private void renderCopiesList() {
        copiesTitleLabel.setText(MpSqlVisualizerBundle.message(
            "settings.update.copies.blocked", blockedCopyDirs.size()));
        copiesTitleLabel.setToolTipText(MpSqlVisualizerBundle.message("settings.update.copies.blocked.tip"));
        int shownCount = Math.min(MAX_COPY_ROWS, blockedCopyDirs.size());
        StringBuilder sb = new StringBuilder();
        for (String dir : blockedCopyDirs.subList(0, shownCount)) {
            sb.append(dir).append('\n');
        }
        int hidden = blockedCopyDirs.size() - shownCount;
        if (hidden > 0) {
            sb.append(MpSqlVisualizerBundle.message("settings.update.copies.more", hidden));
        } else if (sb.length() > 0) {
            // 末行不留空行（label 多一行会把布局拉高一格）
            sb.setLength(sb.length() - 1);
        }
        copiesListLabel.setText(sb.toString());
        copiesListLabel.setToolTipText(
            blockedCopyDirs.isEmpty() ? null : String.join("\n", blockedCopyDirs));
        quarantineCopiesButton.setText(MpSqlVisualizerBundle.message("settings.update.copies.quarantine"));
        quarantineCopiesButton.setToolTipText(MpSqlVisualizerBundle.message("settings.update.copies.quarantine.tip"));
    }

    /**
     * 一键隔离并重试（T-MultiCopy T3，全程 BGT——禁占 EDT）：
     * 1. {@link #copiesDetector} 重新体检磁盘（旧读数里的副本可能已被用户手动挪走）；
     * 2. 只保留路径命中 {@link #blockedCopyDirs} 的那些（这是「本次真正拦下安装」的白名单，
     *    体检新出现的副本不动——用户没被它拦住，不该替用户做决定）；体检取不到的按路径构造
     *    {@link PluginCopy}（{@code jar=null, version=""}）——{@link PluginCopies#quarantine} 只用 {@code dir()}，
     *    路径本身就是从安装门的读数里来的，重建不丢信息；
     * 3. {@link #copiesQuarantiner} 移出插件根；
     * 4. 隔离成功后**自动重跑一次安装**——复用本类既有安装 seam（按通道走
     *    {@link #localInstallRunner} / {@code installRunner}），不新造网络路径；EDT 用新结果就地刷新状态。
     *
     * <p>失败语义：{@code SecurityException} / {@code IOException}（及其它未预期异常）都**不吞**——原因写进
     * {@link #quarantineFailure}，{@link #renderState} 叠到状态行上，状态仍停在 {@link State#BlockedByCopies}，
     * 按钮保持可点（用户可修好权限/挪走占用后再点）。</p>
     */
    void runQuarantineAndRetry() {
        if (state != State.BlockedByCopies) return;
        List<String> targets = new java.util.ArrayList<>(blockedCopyDirs);
        Channel channelSnapshot = channel;
        UpdateManifest manifestSnapshot = pendingManifest;
        cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage localPackageSnapshot =
            pendingLocalPackage;
        quarantineFailure = null;
        statusLabel.setText(MpSqlVisualizerBundle.message("settings.update.copies.quarantining"));
        quarantineCopiesButton.setEnabled(false);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            java.nio.file.Path quarantinedPath = null;
            String failureMessage = null;
            try {
                Copies present = null;
                try {
                    present = copiesDetector.get();
                } catch (Throwable ignored) {
                    // 体检取不到就按路径重建（见方法 KDoc 第 2 步）
                }
                java.util.Set<String> wanted = new java.util.HashSet<>(targets);
                java.util.Map<String, PluginCopy> fromDetect = new java.util.HashMap<>();
                if (present != null) {
                    List<PluginCopy> all = new java.util.ArrayList<>();
                    if (present.formal() != null) all.add(present.formal());
                    all.addAll(present.others());
                    for (PluginCopy copy : all) {
                        if (wanted.contains(copy.dir().toString())) {
                            fromDetect.put(copy.dir().toString(), copy);
                        }
                    }
                }
                List<PluginCopy> others = new java.util.ArrayList<>();
                for (String dir : targets) {
                    PluginCopy detected = fromDetect.get(dir);
                    others.add(detected != null
                        ? detected
                        : new PluginCopy(java.nio.file.Path.of(dir), null, ""));
                }
                quarantinedPath = copiesQuarantiner.apply(others, null);
            } catch (Throwable error) {
                failureMessage = error.getMessage() != null ? error.getMessage() : error.toString();
            }
            final boolean success = failureMessage == null;
            final String failureMessageFinal = failureMessage;
            if (success) {
                // 隔离成功才重跑安装；失败就什么都不装（副本还在原地，装了也是半死态）
                PluginUpdateRunner.InstallResult installed =
                    rerunInstallAfterQuarantine(channelSnapshot, manifestSnapshot, localPackageSnapshot);
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (isDisplayable()) {
                        renderInstall(installed);
                        revalidate();
                        repaint();
                    }
                });
            } else {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (isDisplayable()) {
                        quarantineFailure = failureMessageFinal;
                        renderState();
                        revalidate();
                        repaint();
                    }
                });
            }
        });
    }

    /**
     * 隔离后的自动重装：**复用既有安装 seam**（{@link #localInstallRunner} / {@code installRunner}），
     * 与 {@link #runInstall} 同一分流口径，唯一的差别是**不经过状态机**（不回 Downloading 再回装，
     * 避免隔离刚成功又闪一次进度条）。
     *
     * <p>拿不到待装包（例如冷启动后的 BlockedByCopies 没有 pendingManifest）就如实报
     * {@code InstallResult.Failed}——不给「什么都没发生」的假成功。</p>
     */
    private PluginUpdateRunner.InstallResult rerunInstallAfterQuarantine(
        Channel channel,
        UpdateManifest manifest,
        cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage localPackage) {
        if (channel == Channel.LOCAL) {
            if (localPackage == null) {
                return new PluginUpdateRunner.InstallResult.Failed(
                    MpSqlVisualizerBundle.message("settings.update.copies.noTarget"));
            }
            try {
                return localInstallRunner.apply(localPackage, null);
            } catch (Throwable error) {
                return new PluginUpdateRunner.InstallResult.Failed(
                    error.getMessage() != null ? error.getMessage() : error.toString());
            }
        }
        if (manifest == null) {
            return new PluginUpdateRunner.InstallResult.Failed(
                MpSqlVisualizerBundle.message("settings.update.copies.noTarget"));
        }
        try {
            return installRunner.invoke(manifest, null);
        } catch (Throwable error) {
            return new PluginUpdateRunner.InstallResult.Failed(
                error.getMessage() != null ? error.getMessage() : error.toString());
        }
    }

    /** 版本行/开关/日志与按钮文本刷新（语言切换 rebuild 时调用，仿 ShortcutEditor.updateTexts）。 */
    public void updateTexts() {
        String cv = PluginVersion.current();
        versionLabel.setText(MpSqlVisualizerBundle.message("settings.update.currentVersion")
            + ": " + (cv != null ? cv : "—"));
        autoCheckCheck.setText(MpSqlVisualizerBundle.message("settings.update.autoCheck"));
        autoCheckCheck.setToolTipText(MpSqlVisualizerBundle.message("settings.update.autoCheck.tip"));
        checkButton.setText(MpSqlVisualizerBundle.message("settings.update.check"));
        checkButton.setToolTipText(UpdateSource.INSTANCE.manifestUrl());
        checkPreviewButton.setText(MpSqlVisualizerBundle.message("settings.update.checkPreview"));
        // tooltip 写实际读取的 URL：开发版对账「到底读了哪个文件」（预览清单常指向未发布版本）
        checkPreviewButton.setToolTipText(UpdateSource.INSTANCE.previewManifestUrl());
        installButton.setText(MpSqlVisualizerBundle.message("settings.update.downloadInstall"));
        installedLabel.setText(MpSqlVisualizerBundle.message("settings.update.installed"));
        restartButton.setText(MpSqlVisualizerBundle.message("settings.update.restartNow"));
        notesTitleLabel.setText(MpSqlVisualizerBundle.message("settings.update.changelog"));
        giteeLink.setText(MpSqlVisualizerBundle.message("settings.update.viewOnGitee"));
        reportProblemButton.setText(MpSqlVisualizerBundle.message("settings.update.reportProblem"));
        feedbackPoolLink.setText(MpSqlVisualizerBundle.message("settings.update.feedbackPool"));
        // T-LocalUpdateDir：本地目录行文案（按钮 + 状态行按最近读数重渲染）
        localDirLabel.setText(MpSqlVisualizerBundle.message("settings.update.localDir"));
        localDirLabel.setToolTipText(MpSqlVisualizerBundle.message("settings.update.localDir.tip"));
        browseLocalDirButton.setText(MpSqlVisualizerBundle.message("settings.update.localDir.browse"));
        browseLocalDirButton.setToolTipText(MpSqlVisualizerBundle.message("settings.update.localDir.browse.tip"));
        // T-UpdateSource T4：来源行按最近读数重渲染（rebuild 只重建文本，不重打平台服务）
        fixSourceButton.setText(MpSqlVisualizerBundle.message("settings.update.source.fix"));
        fixSourceButton.setToolTipText(MpSqlVisualizerBundle.message("settings.update.source.fix.tip"));
        // T-ChannelBridge T5：出口按钮文案 + 静默升级提示的可见性/文案都在 renderUpdateSource 里重算
        switchToMarketplaceButton.setText(MpSqlVisualizerBundle.message("settings.update.source.switchToMarketplace"));
        switchToMarketplaceButton.setToolTipText(
            MpSqlVisualizerBundle.message("settings.update.source.switchToMarketplace.tip"));
        renderUpdateSource(null);
        openLocalDirButton.setText(MpSqlVisualizerBundle.message("settings.update.localDir.open"));
        localCheckButton.setText(MpSqlVisualizerBundle.message("settings.update.localDir.check"));
        localCheckButton.setToolTipText(MpSqlVisualizerBundle.message("settings.update.localDir.check.tip"));
        localCheckButton.setEnabled(checkButton.isEnabled());
        if (lastLocalScan == null) {
            localDirStatusLabel.setText(" ");
            localDirStatusLabel.setToolTipText(null);
            // 空态不带徽章（T-UpdateDiagnosticsLayout：语言切换重建后不留上一轮的边框）
            applyStatusTone(localDirStatusLabel, StatusTone.NEUTRAL);
        } else {
            renderLocalDirStatus(lastLocalScan);
        }
        // T-MultiCopy T3：副本表的按钮/提示文案随语言切换重建（目录清单由末尾 renderState 按读数重渲染）
        quarantineCopiesButton.setText(MpSqlVisualizerBundle.message("settings.update.copies.quarantine"));
        quarantineCopiesButton.setToolTipText(MpSqlVisualizerBundle.message("settings.update.copies.quarantine.tip"));
        // P-3 的钉子：rebuild 只重建文本，可见性必须按**当前解锁态**重算，否则切语言按钮消失
        applyDevVisibility();
        renderState();
    }

    /** 输入防抖入口：重置单发定时器（400ms 内连续输入只触发最后一次，计划 §3.5）。 */
    private void scheduleLocalDirValidation() {
        localDirDebounceTimer.stop();
        localDirDebounceTimer.start();
    }

    /**
     * 输入防抖到期：BGT 跑一遍扫描（合法性 + 包发现），EDT 回渲染状态行 + <b>写穿持久化</b>
     * （T-LocalDirPersist：合法目录与删空即存，不依赖 OK/Apply）。只动 localDirStatusLabel
     * 与 localUpdateDir 配置，<b>不翻状态机</b>。
     */
    private void validateLocalDirAsync() {
        final String dirRaw = localDirField.getText();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult result;
            try {
                result = localScanRunner.apply(dirRaw);
            } catch (Throwable t) {
                result = cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult.failed(
                        t.getMessage() != null ? t.getMessage() : t.toString());
            }
            final cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult resultFinal = result;
            // 写穿值在 BGT 决议（需要 FS 判定，禁上 EDT）；null = 错误态不写穿
            String persistValue;
            if (result.isDirInvalid() || result.isFailed()) {
                persistValue = null;
            } else if (result.isDisabled()) {
                persistValue = "";
            } else {
                // Available/UpToDate/Empty/NoValidPackage ⇒ 目录层已判 Ok；重取归一路径
                cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.DirCheck check =
                        cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.parse(dirRaw, platformPluginsDir());
                persistValue = check.isOk() ? check.getDir().toString() : dirRaw;
            }
            final String persistValueFinal = persistValue;
            ApplicationManager.getApplication().invokeLater(() -> {
                // 不按 isDisplayable 丢弃：懒加载配置页可能尚未挂载，丢弃会让状态行永久停在旧读数
                renderLocalDirStatus(resultFinal);
                if (persistValueFinal != null) {
                    writeThrough(persistValueFinal);
                }
            });
        });
    }

    /**
     * 写穿持久化（T-LocalDirPersist）：换引用强制落盘（照 apply 的实证纪律——原地改可能
     * 不被 XmlSerializer 检测到），幂等（同值不触发持久化周期），并把归一值回写输入框
     * 使 {@code isModified} 归零（路径已落盘，无「待应用」的东西）。
     */
    private void writeThrough(String normalized) {
        if (normalized.equals(settings.getState().getLocalUpdateDir())) return;
        PluginSettings.State fresh = settings.getState().copy();
        fresh.setLocalUpdateDir(normalized);
        settings.loadState(fresh);
        if (!localDirField.getText().equals(normalized)) {
            localDirField.setText(normalized);
        }
    }

    /** 浏览目录（照抄 browseAutoSavePath 形态：只选目录，起始 user.home）；选完立即校验，不等防抖。 */
    private void browseLocalDir() {
        com.intellij.openapi.fileChooser.FileChooserDescriptor descriptor =
                new com.intellij.openapi.fileChooser.FileChooserDescriptor(
                    false, true, false, false, false, false)
                    .withTitle(MpSqlVisualizerBundle.message("settings.update.localDir.browse.tip"));
        com.intellij.openapi.vfs.VirtualFile baseDir = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
                .findFileByIoFile(new java.io.File(System.getProperty("user.home")));
        com.intellij.openapi.vfs.VirtualFile dir =
                com.intellij.openapi.fileChooser.FileChooser.chooseFile(descriptor, null, baseDir);
        if (dir != null) {
            localDirDebounceTimer.stop();
            localDirField.setText(dir.getPath());
            validateLocalDirAsync();
        }
    }

    /**
     * 打开目录（配置合法才开）。失败不再静默：异常与「平台没开成」都写回状态行，
     * 用户能区分「路径不对」与「系统没响应」。
     */
    private void openLocalDir() {
        cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.DirCheck check =
                cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.parseWithPlatformPluginsDir(
                        localDirField.getText());
        if (!check.isOk()) {
            renderLocalDirStatus(
                    cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult.dirInvalid(check));
            return;
        }
        try {
            localDirectoryOpener.accept(check.getDir());
        } catch (Throwable t) {
            localDirStatusLabel.setText(t.getMessage() != null ? t.getMessage() : t.toString());
        }
    }

    /** DirCheck 各态 → 面向用户的一句原因（i18n）。 */
    private String describeLocalDirCheck(cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.DirCheck check) {
        String kind = check.getKind();
        switch (kind) {
            case "Disabled": return MpSqlVisualizerBundle.message("settings.update.local.disabled");
            case "InvalidPath": return MpSqlVisualizerBundle.message("settings.update.local.invalidPath",
                    check.getReason() != null ? check.getReason() : "");
            case "EnvVarUnsupported": return MpSqlVisualizerBundle.message("settings.update.local.envVar");
            case "Relative": return MpSqlVisualizerBundle.message("settings.update.local.relative");
            case "NotFound": return MpSqlVisualizerBundle.message("settings.update.local.notFound");
            case "Inaccessible": return MpSqlVisualizerBundle.message("settings.update.local.inaccessible");
            case "NotDirectory": return MpSqlVisualizerBundle.message("settings.update.local.notDirectory");
            case "NotReadable": return MpSqlVisualizerBundle.message("settings.update.local.notReadable");
            case "InsidePluginsDir": return MpSqlVisualizerBundle.message("settings.update.local.insidePluginsDir");
            default: return "";
        }
    }

    /** 文件大小展示（KB/MB 一位小数；与通道无关的纯展示）。 */
    private static String renderFileSize(long bytes) {
        if (bytes >= 1024 * 1024) return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
        if (bytes >= 1024) return String.format("%.0f KB", bytes / 1024.0);
        return bytes + " B";
    }

    /**
     * 本地扫描结果 → 状态机渲染（T-LocalUpdateDir，EDT；测试直接调用）。
     * DirInvalid/Empty/NoValidPackage/Failed 都归 State.Failed；Available 时置 pendingLocalPackage，
     * 日志区显示本地包详情行（无 changeNotes，不放 Gitee 链接）。
     */
    public void renderLocalCheck(cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult result) {
        notPublished = false;
        failureKind = null;
        marketplaceHandoff = false;
        pendingManifest = null;
        pendingLocalPackage = null;
        if (result.isDisabled()) {
            state = State.Idle;
            renderState();
            return;
        }
        if (result.isAvailable()) {
            pendingLocalPackage = result.getLatest();
            notesArea.setText(MpSqlVisualizerBundle.message(
                "settings.update.local.package",
                result.getLatest().fileName(),
                renderFileSize(result.getLatest().sizeBytes())));
            notesTitleLabel.setText(MpSqlVisualizerBundle.message("settings.update.local.package.title"));
            giteeLink.setVisible(false);
            state = State.Available;
        } else if (result.isUpToDate()) {
            state = State.UpToDate;
        } else if (result.isDirInvalid()) {
            state = State.Failed;
            failureReason = describeLocalDirCheck(result.getCheck());
        } else if (result.isEmpty()) {
            state = State.Failed;
            failureReason = MpSqlVisualizerBundle.message("settings.update.local.empty");
        } else if (result.isNoValidPackage()) {
            state = State.Failed;
            failureReason = MpSqlVisualizerBundle.message("settings.update.local.noValid", result.getSkipped());
        } else if (result.isFailed()) {
            state = State.Failed;
            failureReason = result.getReason();
        }
        renderState();
    }

    /** 目录合法性/扫描状态行渲染（EDT 单点；只动 localDirStatusLabel，不翻状态机）。 */
    public void renderLocalDirStatus(cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult result) {
        lastLocalScan = result;
        String status;
        if (result.isDisabled()) {
            localDirStatusLabel.setText(MpSqlVisualizerBundle.message("settings.update.local.disabled"));
            localDirStatusLabel.setToolTipText(null);
            // 「未设置（此项关闭）」是说明而非读数：同样走上下文帮助灰（T-UiHintGray）
            localDirStatusLabel.setForeground(UIUtil.getContextHelpForeground());
            // T-UpdateDiagnosticsLayout：说明态不带徽章边框（从其它态切过来时清掉旧边框）
            localDirStatusLabel.setBorder(null);
            return;
        }
        if (result.isDirInvalid()) {
            status = describeLocalDirCheck(result.getCheck());
        } else if (result.isEmpty()) {
            status = MpSqlVisualizerBundle.message("settings.update.local.empty");
        } else if (result.isNoValidPackage()) {
            status = MpSqlVisualizerBundle.message("settings.update.local.noValid", result.getSkipped());
        } else if (result.isUpToDate()) {
            status = MpSqlVisualizerBundle.message(
                "settings.update.local.ready.upToDate", result.getTotal(), result.getLatest().version());
        } else if (result.isAvailable()) {
            status = MpSqlVisualizerBundle.message(
                "settings.update.local.ready", result.getTotal(), result.getLatest().version());
        } else {
            status = result.getReason();
        }
        localDirStatusLabel.setText(status);
        localDirStatusLabel.setToolTipText(buildLocalStatusTooltip(result));
        // 扫描读数（「已找到 N 个安装包」等）是正文，回到常规前景色——避免从 Disabled 态
        // 切过来时残留灰（T-UiHintGray）。T-UpdateDiagnosticsLayout：同时按扫描结果徽章化
        // （最新=绿、有可用包=蓝、目录/包不合格=红），文本一个字不改。
        StatusTone localTone;
        if (result.isAvailable()) {
            localTone = StatusTone.INFO;
        } else if (result.isUpToDate()) {
            localTone = StatusTone.SUCCESS;
        } else if (result.isDirInvalid() || result.isEmpty() || result.isNoValidPackage() || result.isFailed()) {
            localTone = StatusTone.ERROR;
        } else {
            localTone = StatusTone.NEUTRAL;
        }
        applyStatusTone(localDirStatusLabel, localTone);
    }

    /** 状态行 tooltip：跳过明细 + 截断提示（计划 §3.3 规则 2「不静默吞」）。 */
    private String buildLocalStatusTooltip(cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult result) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (result.isNoValidPackage() && !result.getSkippedSamples().isEmpty()) {
            parts.add(MpSqlVisualizerBundle.message("settings.update.local.skippedDetail",
                    String.join("；", result.getSkippedSamples())));
        }
        if (result.isNoValidPackage() || result.isUpToDate() || result.isAvailable()) {
            if (result.isTruncated()) {
                parts.add(MpSqlVisualizerBundle.message("settings.update.local.truncated",
                        cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.MAX_CANDIDATES));
            }
        }
        return parts.isEmpty() ? null : String.join("\n", parts);
    }

    /** 持久化值：可解析则存归一路径，错误态存 trim 原文（重开页面后状态行仍能按原文报原因）。 */
    public String normalizedDirForPersist() {
        String raw = localDirField.getText().trim();
        cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.DirCheck check =
                cn.song.mybatisplus.visualizer.update.LocalUpdateDirKt.parseWithPlatformPluginsDir(raw);
        return check.isOk() ? check.getDir().toString() : raw;
    }

    /** 面板销毁钩子（PluginSettingsPanel.disposeResources 调用）：停防抖定时器防销毁后回写。 */
    public void disposeUiResources() {
        localDirDebounceTimer.stop();
    }

    /**
     * 按 {@link DevUpdateMode} 重新决定开发版按钮可见性（唯一的赋值点）。
     * 解锁回调（面板连点）与 {@link #updateTexts()} 都走这里——两处任一失守都会表现为「开发模式失效」。
     */
    public void applyDevVisibility() {
        checkPreviewButton.setVisible(DevUpdateMode.isEnabled());
    }

    /** 解锁当场刷新（面板连点达到阈值后调用）：补文本 + 补可见性 + 让布局重算。 */
    public void refreshDevModeVisibility() {
        updateTexts();
        revalidate();
        repaint();
    }

    /** 从配置加载（Settings 打开/Reset 时调用）。 */
    public void resetState() {
        autoCheckCheck.setSelected(settings.getState().getAutoCheckUpdate());
        pendingManifest = null;
        failureReason = null;
        failureKind = null;
        notPublished = false;
        // T-MultiCopy T3：Reset 清掉上一次的副本读数与隔离失败痕迹（副本表随之收起）
        blockedCopyDirs = java.util.List.of();
        quarantineFailure = null;
        channel = Channel.STABLE;
        state = State.Idle;
        applyDevVisibility();
        renderState();
        // T-LocalUpdateDir：本地目录回填 + 状态行复位 + 立即校验一次（防抖 400ms 后出结果）
        localDirField.setText(settings.getState().getLocalUpdateDir() != null
                ? settings.getState().getLocalUpdateDir() : "");
        lastLocalScan = null;
        pendingLocalPackage = null;
        localDirStatusLabel.setText(" ");
        localDirStatusLabel.setToolTipText(null);
        // Reset 复位状态行配色/边框（T-UpdateDiagnosticsLayout：徽章不留上一轮的痕迹）
        applyStatusTone(localDirStatusLabel, StatusTone.NEUTRAL);
        // T-UpdateSource T4：来源行重读平台记账（打开设置页/Reset 时刷新一次）
        refreshUpdateSource();
        scheduleLocalDirValidation();
    }

    // ------------------------------------------------------------------
    // 异步流程（Task.Backgroundable；回调 EDT + 判活，面板销毁则静默）
    // ------------------------------------------------------------------

    /** 检查更新（正式通道形态；Kotlin 默认实参的等价重载）。 */
    public void runCheck() {
        runCheck(Channel.STABLE);
    }

    /**
     * 检查更新（防重入：Checking/Downloading 中忽略）。两个按钮共用本状态机，只有 channel 不同：
     * 正式通道读 {@code update/update.json}，开发版通道读 {@code update/preview.update.json}。
     */
    public void runCheck(Channel channel) {
        if (state == State.Checking || state == State.Downloading) return;
        this.channel = channel;
        // T-LocalUpdateDir：本地通道扫 localDirField 当前文本（用输入框现值，不要求先点应用）
        if (channel == Channel.LOCAL) {
            final String dirRaw = localDirField.getText();
            state = State.Checking;
            renderState();
            ProgressManager.getInstance().run(new Task.Backgroundable(
                null,
                MpSqlVisualizerBundle.message("update.task.check"),
                true) {
                @Override
                public void run(ProgressIndicator indicator) {
                    cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult result;
                    try {
                        result = localScanRunner.apply(dirRaw);
                    } catch (Throwable t) {
                        result = cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult.failed(
                                t.getMessage() != null ? t.getMessage() : t.toString());
                    }
                    final cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.ScanResult resultFinal = result;
                    ApplicationManager.getApplication().invokeLater(() -> {
                        // 不按 isDisplayable 丢弃：懒加载配置页可能尚未挂载，丢弃会让状态行停在旧读数
                        renderLocalDirStatus(resultFinal);
                        renderLocalCheck(resultFinal);
                    });
                }
            });
            return;
        }
        String url = channel == Channel.PREVIEW
                ? UpdateSource.INSTANCE.previewManifestUrl()
                : UpdateSource.INSTANCE.manifestUrl();
        state = State.Checking;
        renderState();
        ProgressManager.getInstance().run(new Task.Backgroundable(
            null,
            MpSqlVisualizerBundle.message("update.task.check"),
            true) {
            @Override
            public void run(ProgressIndicator indicator) {
                PluginUpdateRunner.CheckResult result = checkRunner.invoke(url);
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (isDisplayable()) renderCheck(result);
                });
            }
        });
    }

    /**
     * 下载/安装（进度条 fraction 经 {@link SectionProgress} 驱动；防重入：Downloading 中忽略）。
     * T-LocalUpdateDir：LOCAL 通道装 pendingLocalPackage（走 localInstallRunner），
     * 其余两通道走 installRunner 下载链，不改原语义。
     */
    public void runInstall() {
        if (channel == Channel.LOCAL) {
            cn.song.mybatisplus.visualizer.update.LocalPackageScannerKt.LocalPackage pkg = pendingLocalPackage;
            if (pkg == null) return;
            state = State.Downloading;
            renderState();
            SectionProgress progress = new SectionProgress(progressBar);
            ProgressManager.getInstance().run(new Task.Backgroundable(
                null,
                MpSqlVisualizerBundle.message("update.task.download"),
                true) {
                @Override
                public void run(ProgressIndicator indicator) {
                    PluginUpdateRunner.InstallResult result = localInstallRunner.apply(pkg, progress);
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (isDisplayable()) renderInstall(result);
                    });
                }
            });
            return;
        }
        UpdateManifest manifest = pendingManifest;
        if (manifest == null) return;
        if (state == State.Downloading) return;
        // T-UpdateMarketplaceViaIde L2：正式版 Marketplace 来源不自己下载——交给 IDE 自带插件市场
        // （T1 直接触发平台更新 → T2 定位插件页）。不进 Downloading、不调 installRunner。
        if (IdePluginMarketplaceRoute.routeFor(manifest.source())
            == IdePluginMarketplaceRoute.InstallRoute.IdePluginManager) {
            marketplaceRouteRunner.invoke(currentProjectOrNull(), manifest);
            marketplaceHandoff = true;
            renderState();
            return;
        }
        state = State.Downloading;
        renderState();
        SectionProgress progress = new SectionProgress(progressBar);
        ProgressManager.getInstance().run(new Task.Backgroundable(
            null,
            MpSqlVisualizerBundle.message("update.task.download"),
            true) {
            @Override
            public void run(ProgressIndicator indicator) {
                PluginUpdateRunner.InstallResult result = installRunner.invoke(manifest, progress);
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (isDisplayable()) renderInstall(result);
                });
            }
        });
    }

    /** 重启 IDE（IDE 原生重启确认框，可选「稍后」——用户拍板，不自动重启）。 */
    public void restartIde() {
        restartAction.invoke();
    }

    // ------------------------------------------------------------------
    // 访问器（供测试与外层设置页访问组件）
    // ------------------------------------------------------------------

    public State getState() {
        return state;
    }

    /** 最近一次检查所用通道（T-DevUpdateChannel；测试断言分流用）。 */
    public Channel getChannel() {
        return channel;
    }

    /** 「检测更新（开发版）」按钮（T-DevUpdateChannel；测试断言可见性/使能用）。 */
    public JButton getCheckPreviewButton() {
        return checkPreviewButton;
    }

    public JBLabel getVersionLabel() {
        return versionLabel;
    }

    public JCheckBox getAutoCheckCheck() {
        return autoCheckCheck;
    }

    public JButton getCheckButton() {
        return checkButton;
    }

    public JBLabel getStatusLabel() {
        return statusLabel;
    }

    public JProgressBar getProgressBar() {
        return progressBar;
    }

    public JBTextArea getNotesArea() {
        return notesArea;
    }

    public JButton getInstallButton() {
        return installButton;
    }

    public JBLabel getInstalledLabel() {
        return installedLabel;
    }

    public JButton getRestartButton() {
        return restartButton;
    }

    public LinkLabel<Object> getGiteeLink() {
        return giteeLink;
    }

    public JButton getReportProblemButton() {
        return reportProblemButton;
    }

    public LinkLabel<Object> getFeedbackPoolLink() {
        return feedbackPoolLink;
    }

    public void setCheckRunner(Function1<String, PluginUpdateRunner.CheckResult> checkRunner) {
        this.checkRunner = checkRunner;
    }

    public void setInstallRunner(Function2<UpdateManifest, ProgressIndicator, PluginUpdateRunner.InstallResult> installRunner) {
        this.installRunner = installRunner;
    }

    public void setRestartAction(Function0<Unit> restartAction) {
        this.restartAction = restartAction;
    }

    /** 进度条适配：下载 fraction → 确定态进度（EDT 更新）。 */
    private static final class SectionProgress extends ProgressIndicatorBase {
        private final JProgressBar bar;

        SectionProgress(JProgressBar bar) {
            this.bar = bar;
        }

        @Override
        public void setFraction(double fraction) {
            super.setFraction(fraction);
            int value = (int) (fraction * 100);
            if (value < 0) value = 0;
            if (value > 100) value = 100;
            final int finalValue = value;
            ApplicationManager.getApplication().invokeLater(() -> {
                bar.setIndeterminate(fraction <= 0);
                bar.setValue(finalValue);
            });
        }
    }

    /** 本地目录输入防抖间隔（计划 §3.5：400ms 内连续输入只触发最后一次）。 */
    private static final int LOCAL_DIR_DEBOUNCE_MS = 400;

    /**
     * 内测版版本号形态（T-ChannelBridge T5）：{@code -beta.<数字>}，如 {@code 2026.12.8-beta.2}。
     *
     * <p>只认 {@code -beta} 段带数字的形态——{@code VersionComparator} 的口径就是「{@code -beta.N} 低于同号正式版」，
     * 与这里「是否属于内测通道」的判定同源；正式版（{@code 2026.12.9}）一律不匹配，避免给稳定版用户
     * 显示「你可能被换成正式版」这种莫名其妙的提示。</p>
     */
    private static final Pattern BETA_VERSION = Pattern.compile("-beta[.\\-]?\\d+", Pattern.CASE_INSENSITIVE);

    /** 当前运行版本是否内测版（null/空白/非 {@code -beta.N} 形态 → false；纯函数，单测直接覆盖）。 */
    public static boolean isBetaChannelVersion(String version) {
        if (version == null) return false;
        String trimmed = version.trim();
        if (trimmed.isEmpty()) return false;
        return BETA_VERSION.matcher(trimmed).find();
    }

    /**
     * T-MultiCopy T3：副本目录清单最多渲染多少条（其余折成「等 N 项」）。
     * 真机现场通常 2~3 份；用户手动备份堆到十几份时，不设上限会把设置页顶出窗口。
     */
    private static final int MAX_COPY_ROWS = 5;

    // ------------------------------------------------------------------
    // T-UpdateDiagnosticsLayout（2026-12-19 用户拍板方案 A）：卡片容器 + 状态徽章化
    // ------------------------------------------------------------------

    /** 卡片内边距（T-UpdateDiagnosticsLayout）：标题行与内容、以及卡片自身与页面的呼吸空间。 */
    private static final javax.swing.border.Border CARD_BORDER = JBUI.Borders.compound(
        JBUI.Borders.customLine(JBColor.border(), 1),
        JBUI.Borders.empty(12, 14));

    /** 内测提示条底色/边框：浅黄提示条，深色主题另给一档（不写死颜色）。 */
    private static final java.awt.Color HINT_BANNER_BACKGROUND =
        JBColor.namedColor("mpvs.update.hintBanner.background", 0xFFF8E1, 0x3A3320);
    private static final java.awt.Color HINT_BANNER_BORDER =
        JBColor.namedColor("mpvs.update.hintBanner.border", 0xE8D08A, 0x6B5A2A);

    /** 状态徽章三色（成功=绿 / 可用更新=蓝 / 失败=红），深浅主题各一档。 */
    private static final java.awt.Color STATUS_SUCCESS =
        JBColor.namedColor("mpvs.update.status.success", 0x1E8E3E, 0x5FBF7F);
    private static final java.awt.Color STATUS_INFO =
        JBColor.namedColor("mpvs.update.status.info", 0x1A73E8, 0x6C9EF8);
    private static final java.awt.Color STATUS_ERROR =
        JBColor.namedColor("mpvs.update.status.error", 0xC5221F, 0xF28B82);

    /** 状态语义（T-UpdateDiagnosticsLayout 徽章化用；{@link #NEUTRAL} = 默认前景色、无边框）。 */
    public enum StatusTone { NEUTRAL, SUCCESS, INFO, ERROR }

    /**
     * 状态徽章化（T-UpdateDiagnosticsLayout，<b>轻量</b>）：只改前景色 + 一圈细边框，<b>文本一个字不动</b>
     * （{@code UpdateSectionTest} 大量逐字断言状态行文案，且这些文案是用户排障的读数）。
     *
     * <p>底色刻意不填：状态行落在卡片里，填色会与卡片底色打架；一圈同色细边框 + 同色文字在
     * 深浅主题下都读得出「成功/可更新/失败」，且不需要为每种状态各造一套背景色。</p>
     */
    public static void applyStatusTone(JBLabel label, StatusTone tone) {
        java.awt.Color color = null;
        switch (tone) {
            case SUCCESS -> color = STATUS_SUCCESS;
            case INFO -> color = STATUS_INFO;
            case ERROR -> color = STATUS_ERROR;
            default -> color = null;
        }
        label.setForeground(color != null ? color : UIUtil.getLabelForeground());
        label.setBorder(color == null
            ? null
            : JBUI.Borders.compound(JBUI.Borders.customLine(color, 1), JBUI.Borders.empty(1, 6)));
    }

    /**
     * 卡片容器（T-UpdateDiagnosticsLayout）：标题 + 副标题同一行，下面挂内容。
     *
     * <p>标题用<b>普通 JBLabel</b>而不是 TitledSeparator——{@code PluginSettingsPanelBuildInfoTest} 逐条断言
     * 全页 12 个分隔标题及其顺序，多一个分隔线就红；视觉上的「卡片」由边框与内边距给出。
     * 底色跟面板（JPanel 默认），边框取平台 {@code JBColor.border()}，深浅主题都不写死颜色。</p>
     */
    public static JPanel updateCard(String titleKey, String subtitleKey, JComponent content) {
        JPanel card = new JPanel(new GridBagLayout());
        card.setBorder(CARD_BORDER);
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = 0;
        g.gridwidth = 2;
        g.weightx = 1.0;
        g.anchor = GridBagConstraints.WEST;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(0, 0, 6, 0);
        JPanel titleRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        titleRow.setOpaque(false);
        JBLabel title = new JBLabel(MpSqlVisualizerBundle.message(titleKey));
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        titleRow.add(title);
        JBLabel subtitle = new JBLabel(MpSqlVisualizerBundle.message(subtitleKey));
        subtitle.setForeground(UIUtil.getContextHelpForeground());
        titleRow.add(subtitle);
        card.add(titleRow, g);
        g.gridy++;
        g.insets = new Insets(0, 0, 0, 0);
        card.add(content, g);
        return card;
    }
}
