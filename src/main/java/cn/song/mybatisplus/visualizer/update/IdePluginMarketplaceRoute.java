package cn.song.mybatisplus.visualizer.update;

import cn.song.mybatisplus.visualizer.util.EdtDispatch;
import cn.song.mybatisplus.visualizer.util.FatalErrors;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import com.intellij.icons.AllIcons;
import com.intellij.ide.plugins.PluginManagerConfigurableService;
import com.intellij.ide.plugins.PluginUpdateStatus;
import com.intellij.ide.plugins.StandalonePluginUpdateChecker;
import com.intellij.notification.NotificationGroup;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.Icon;
import javax.swing.JComponent;
import kotlin.Pair;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;
import kotlin.jvm.functions.Function3;
import org.jetbrains.annotations.Nullable;

/**
 * 正式版 Marketplace 来源的安装路由（T-UpdateMarketplaceViaIde）。
 *
 * <h2>为什么要分流</h2>
 *
 * <p>自研更新器走 {@code plugins.jetbrains.com/plugin/download?plugin=…&updateId=…} 网关下载，实测<b>不计</b>
 * Marketplace 下载量（2026-12-18 下载量实验：12 次读数恒为基线 61）；而 IDE 自带的插件市场更新
 * 走 {@code pluginManager} 端点（带 {@code uuid/build/updatedFrom/os/arch}）由平台自己记账。所以：</p>
 *
 * <ul>
 * <li><b>Gitee 内测/自建通道</b>（{@link ManifestSource#GITEE}）→ 维持自研下载安装（{@link InstallRoute#DirectInstall}）；</li>
 * <li><b>Marketplace 正式版</b>（{@link ManifestSource#MARKETPLACE}）→ 交给 IDE 自带插件市场
 * （{@link InstallRoute#IdePluginManager}），不再碰 {@code UpdateApi.download} / 网关 / 动态安装。</li>
 * </ul>
 *
 * <h2>两级兜底链</h2>
 *
 * <ol>
 * <li><b>T1（主路径）</b>：子类化 {@link StandalonePluginUpdateChecker}，在 EDT 调 {@code queueUpdateCheck}，由<b>平台自己</b>
 * 查（与插件页同源，不会出现「我们提示有新版、插件页却没更新按钮」的错位）；命中同版本
 * {@code PluginUpdateStatus.Update} 就走 {@link #onMatchedUpdate} → 平台热装（见下节）；平台热装能力不可用时
 * 才落回 {@code installPluginUpdate}（平台自带进度条 + 安装 + 重启提示）。</li>
 * <li><b>T2（回退）</b>：版本不符 / 查不到 / 失败 → {@code PluginManagerConfigurableService.showPluginConfigurableAndEnable}
 * 打开 Settings → Plugins 并定位本插件（语义是「选中并尝试启用」，本插件本来已启用，无副作用）。</li>
 * </ol>
 *
 * <h2>免重启热替换（T-MarketplaceHotUpdate 方案 A）</h2>
 *
 * <p>2026.12.21 起 T1 直接调 {@code installPluginUpdate}，它内部是 {@code PluginDownloader.install()}
 * （{@code installAfterRestartAndKeepIfNecessary}）——<b>必然要求重启</b>，2026-12-25 用户在日常 2026.3 上
 * 实测确认。故命中同版本 {@code Update} 后改走平台的动态安装面（两代同签名，反编译核实见计划册 §三）：</p>
 *
 * <ol>
 * <li>取 downloader：先反射 {@code Update.getPluginDownloader()}（262/263 有），没有（243）就反射
 * {@code PluginDownloader.createDownloader(descriptor, null, null)}（host 传 null 走 Marketplace URL）；</li>
 * <li>后台 {@code Task.Backgroundable}（可取消，形态同平台 {@code installPluginUpdate}）：
 * {@code prepareToInstall(indicator)} 下载（<b>仍走 pluginManager 端点，照样计下载量</b>）→
 * {@code installDynamically(null)}：
 * <ul>
 * <li>{@code true} → 热替换成功 → {@code installedLive.*} 文案（「已更新至版本 X，已立即生效，无需重启」）；</li>
 * <li>{@code false} → 平台内部<b>已回退 {@code install()}</b>（已装但需重启）→ 现有 {@code installed.*} 重启文案；
 * <b>绝不再调 {@code installPluginUpdate}</b>（会双装）。</li>
 * </ul></li>
 * <li>兜底：能力面反射不到（未来代删改）→ 落回 {@code installPluginUpdate}（行为与 2026.12.21 现状一致）。</li>
 * </ol>
 *
 * <p>卸载/装载由平台自己派发（{@code DynamicPlugins.unloadPlugin} + {@code PluginInstaller.installAndLoadDynamicPlugin}），
 * 本文件不重做 {@code DynamicInstallSupport} 的写安全模态编排；我们只保证热装动作跑在平台后台线程
 * （{@code Task.Backgroundable}）而不是 EDT，结果回调按 {@code ModalityState.nonModal()}（恒 write-safe，
 * 禁用 {@code ModalityState.any()}）派发回 EDT —— 与 {@code DynamicInstallSupport} 的派发口径一致。</p>
 *
 * <h2>为什么不用 {@code PluginManagerConfigurable.showPluginConfigurable}</h2>
 *
 * <p>该类是<b>类级</b> {@code @ApiStatus.Internal}（243 源码 {@code PluginManagerConfigurable.java:84}）。引它会让
 * Marketplace 把本版本判成红色 <b>Problems</b>：2026.12.21 实测 {@code internalApiUsages} 0→2，
 * {@code resultType} 从 {@code WARNINGS}（黄色 Warnings）跳到 {@code PROBLEMS}（红色 Problems）。
 * {@link PluginManagerConfigurableService} 是公开接口（无 {@code @ApiStatus} 标注），243/253/263 四代都有，
 * 且四代 verifier 的 internal 清单里都没有它。</p>
 *
 * <h2>跨版本红线（详见开发计划 §3.2 / §3.4）</h2>
 *
 * <ul>
 * <li>不覆写、不调用 {@code verifyUpdate} / {@code getLastUpdateStatus} / {@code setLastUpdateStatus} / {@code mergeWith}
 * （仅 241/243 有，262+ 已删）；不显式引用 {@code PluginUpdateStatus$Unverified}（243 之后没了）；</li>
 * <li>不<b>编译期</b>引用 {@code Update.getHostToInstallFrom()} / {@code getPluginDownloader()}（两代互斥：243 只有前者、
 * 262/263 只有后者）：{@code getPluginDownloader} 只在 {@link #acquireDownloader} 里按方法名反射探测，读版本
 * 一律用四代都有的 {@code pluginDescriptor.version}；</li>
 * <li>不写穷尽 {@code when (PluginUpdateStatus)}（sealed，各代子类数不同），只用 {@code as? PluginUpdateStatus.Update}；</li>
 * <li>不引用 {@code PluginUpdateCheckService} / {@code PluginUpdateInfo}（243 无）；</li>
 * <li>打开插件页<b>只</b>用公开的 {@code PluginManagerConfigurableService.showPluginConfigurableAndEnable(Project, String…)}，
 * 不引用 {@code PluginManagerConfigurable}（类级 {@code @ApiStatus.Internal} → Marketplace 判 PROBLEMS）。</li>
 * </ul>
 *
 * <p>所有「触发 T1 / 打开插件页 / 三个安装回调」都做成可注入 seam：单测注入 fake 断言路由，
 * 不真调平台（真机行为留 L4 沙盒验收）。</p>
 */
public final class IdePluginMarketplaceRoute {

    /** Kotlin {@code internal object} 单例等价（成员为静态，Kotlin 侧仍写 {@code IdePluginMarketplaceRoute.xxx}）。 */
    public static final IdePluginMarketplaceRoute INSTANCE = new IdePluginMarketplaceRoute();

    private IdePluginMarketplaceRoute() {
    }

    private static final Logger LOG = Logger.getInstance(IdePluginMarketplaceRoute.class);

    /** 平台 checker 构造的第二个参数（四代都是「记录检查时间的 PropertiesComponent key」）。 */
    private static final String UPDATE_TIMESTAMP_PROPERTY = "mpvs.update.marketplace.lastCheck";

    /** 通知/安装进度用的图标（仓库既有做法：用 AllIcons.Nodes.Plugin，不额外引资源）。 */
    private static final Icon PLUGIN_ICON = AllIcons.Nodes.Plugin;

    /**
     * 当前在跑的 checker（强引用防 GC）：Alarm 挂在 checker 实例上，被回收会丢回调。
     * 只在真实 IDE 的 T1 路径赋值，单测恒 null。
     */
    private static volatile StandalonePluginUpdateChecker activeChecker = null;

    /** 安装路由的值域（{@link #routeFor} 的纯函数值，表驱动单测直接覆盖）。 */
    public enum InstallRoute {
        /** Gitee 内测/自建通道：插件自己下载安装（{@code PluginUpdateRunner.downloadAndInstall}）。 */
        DirectInstall,

        /** Marketplace 正式版：交给 IDE 自带插件市场（T1 直接触发 → T2 打开插件页）。 */
        IdePluginManager,
    }

    /**
     * 路由判定（纯函数）：Gitee → 直装；Marketplace → IDE 插件市场。
     *
     * <p>只有这两条通道，{@code when} 覆盖 {@code ManifestSource} 全值域是安全的（本仓自己的枚举，与平台无关）。</p>
     */
    public static InstallRoute routeFor(ManifestSource source) {
        switch (source) {
            case GITEE:
                return InstallRoute.DirectInstall;
            case MARKETPLACE:
                return InstallRoute.IdePluginManager;
            default:
                throw new IllegalStateException("unknown ManifestSource: " + source);
        }
    }

    /**
     * 安装结果二态（T-MarketplaceHotUpdate）：{@code HOT} 免重启热替换成功、{@code RESTART} 已装但需重启。
     *
     * <p>失败不走本枚举——{@code prepareToInstall} 失败 / 抛异常直接走 {@link InstallCallbacks#onError}（回退 T2
     * 打开插件页），所以枚举里不设「失败」常量（{@code EnumReachabilityGuardTest} 会判死常量）。</p>
     */
    public enum InstallOutcome {
        /** 平台 {@code installDynamically} 返回 true：旧版卸载 + 新版动态装载成功，无需重启。 */
        HOT,

        /** 平台 {@code installDynamically} 返回 false（内部已回退 {@code install()}）或平台重启安装完成：需重启。 */
        RESTART,
    }

    /**
     * T1 的三个安装回调（success / cancel / error）。
     *
     * <p>{@code onSuccess} 带 {@link InstallOutcome}：热替换成功与「已装需重启」的用户可见文案不同（{@code installedLive.*}
     * vs {@code installed.*}），但通知结构与按钮保持不变（仍单条通知，不新增动作按钮）。</p>
     *
     * <p>单独建模是为了可注入：真机回调给出用户可见反馈，单测/sandbox 可换成 fake 而不改路由链。</p>
     */
    public static final class InstallCallbacks {

        /** 成功回调（带结果二态）。 */
        public final Function1<InstallOutcome, Unit> onSuccess;

        /** 用户取消回调。 */
        public final Function0<Unit> onCancel;

        /** 失败回调（回退打开插件页）。 */
        public final Function0<Unit> onError;

        public InstallCallbacks(Function1<InstallOutcome, Unit> onSuccess, Function0<Unit> onCancel,
                                Function0<Unit> onError) {
            this.onSuccess = onSuccess;
            this.onCancel = onCancel;
            this.onError = onError;
        }
    }

    /**
     * 顶层路由 seam（通知动作 / 设置页按钮共用）：默认走 {@link #openInIde} 的真实三级兜底链。
     * 单测注入 fake 断言「走了路由」而不是「自己下载」。
     */
    public static Function2<Project, UpdateManifest, Unit> routeInstaller =
        (project, manifest) -> {
            openInIde(project, manifest);
            return Unit.INSTANCE;
        };

    /**
     * T1 触发 seam：{@code onFallback} 是「查不到 / 版本不符 / 失败」时的回退入口（调用方接 T2）。
     * 默认真实实现（{@link #triggerDirectUpdate}）；单测注入 fake 验证回退链。
     */
    public static Function3<Project, UpdateManifest, Function0<Unit>, Unit> directTrigger =
        (project, manifest, onFallback) -> {
            triggerDirectUpdate(project, manifest, onFallback);
            return Unit.INSTANCE;
        };

    /** T2 seam：打开插件页并定位本插件。默认 {@link #showPluginPage}（真调 {@code PluginManagerConfigurableService}）。 */
    public static Function1<Project, Unit> pluginPageOpener = project -> {
        showPluginPage(project);
        return Unit.INSTANCE;
    };

    /** T1 回调工厂 seam：默认给出用户可见反馈（{@link #defaultCallbacks}）。 */
    public static Function2<Project, UpdateManifest, InstallCallbacks> callbacksFactory =
        (project, manifest) -> defaultCallbacks(project, manifest.version());

    /**
     * 平台热装动作 seam（T-MarketplaceHotUpdate 方案 A）：默认 {@link #installUpdate}（{@code prepareToInstall} +
     * {@code installDynamically}，后台任务）；{@code restartInstaller} 是「平台热装能力不可用」时的落回入口
     * （由 {@link RouteChecker} 给出，内部是现状的 {@code installPluginUpdate}）。
     *
     * <p>第一个参数用 {@code Object}：真实路径传 {@code PluginUpdateStatus.Update}，单测传 {@code null}（平台类型在单测里
     * 不可构造，且这里<b>绝不能</b>触平台）。单测注入 fake 断言路由与通知分支。</p>
     */
    public static Function3<Object, InstallCallbacks, Function0<Unit>, Unit> dynamicInstaller =
        (update, callbacks, restartInstaller) -> {
            installUpdate(update, callbacks, restartInstaller);
            return Unit.INSTANCE;
        };

    /**
     * downloader 构造 seam（243 形态：{@code Update} 没有 {@code getPluginDownloader()} 时走这条）：
     * 默认反射 {@code PluginDownloader.createDownloader(descriptor, null, null)}。单测注入 fake 断言
     * 「反射缺失分支确实走了 createDownloader」而不真构造平台对象。
     */
    public static Function1<Object, Object> downloaderFactory = descriptor -> createDownloaderReflectively(descriptor);

    /**
     * EDT 派发 seam：默认 {@link #defaultEdtRunner}（有界等 EDT）。
     * 单测注入 fake 断言「installDynamically 走的是 EDT 通道」而不触平台。
     */
    public static Function1<Function0<Unit>, Unit> edtRunner = block -> {
        defaultEdtRunner(block);
        return Unit.INSTANCE;
    };

    /**
     * 正式版安装入口（T1 → T2）。通知动作与设置页按钮都经此进入。
     *
     * @param project  打开设置页用的项目上下文（可空——应用级设置页没有项目）。
     * @param manifest 待安装的市场清单（只用于版本比对，不消费其 {@code downloadUrl}）。
     */
    public static void route(@Nullable Project project, UpdateManifest manifest) {
        routeInstaller.invoke(project, manifest);
    }

    /** 恢复全部 seam 到默认实现（单测 tearDown 用；避免静态态跨用例串味）。 */
    public static void resetForTest() {
        routeInstaller = (project, manifest) -> {
            openInIde(project, manifest);
            return Unit.INSTANCE;
        };
        directTrigger = (project, manifest, onFallback) -> {
            triggerDirectUpdate(project, manifest, onFallback);
            return Unit.INSTANCE;
        };
        pluginPageOpener = project -> {
            showPluginPage(project);
            return Unit.INSTANCE;
        };
        callbacksFactory = (project, manifest) -> defaultCallbacks(project, manifest.version());
        dynamicInstaller = (update, callbacks, restartInstaller) -> {
            installUpdate(update, callbacks, restartInstaller);
            return Unit.INSTANCE;
        };
        downloaderFactory = descriptor -> createDownloaderReflectively(descriptor);
        edtRunner = block -> {
            defaultEdtRunner(block);
            return Unit.INSTANCE;
        };
        activeChecker = null;
    }

    // ------------------------------------------------------------------
    // 命中同版本 Update 之后：平台热装（方案 A）与它的兜底
    // ------------------------------------------------------------------

    /**
     * 命中同版本 {@code PluginUpdateStatus.Update} 之后的动作（{@link RouteChecker} 调；单测直调 + 注入 fake）。
     *
     * <p>全部委托给 {@link #dynamicInstaller}：真实实现会在「平台热装能力不可用」时调用 {@code restartInstaller}
     * （＝现状的 {@code installPluginUpdate}）；热装成功 / 需重启 / 失败分别经 {@link InstallCallbacks} 出去。</p>
     */
    public static void onMatchedUpdate(Object update, InstallCallbacks callbacks, Function0<Unit> restartInstaller) {
        dynamicInstaller.invoke(update, callbacks, restartInstaller);
    }

    /**
     * {@code installDynamically} 的返回值 → 结果三态（纯函数，单测直覆盖）。
     *
     * <p>平台语义（243 源码 {@code PluginDownloader.java:340-352}；263 字节码同构）：返回 false 时平台<b>已经</b>
     * 在内部回退调过 {@code install()}（已装但需重启）——所以 false 是 {@code RESTART} 而不是失败，
     * 更不许再调一次 {@code installPluginUpdate}（会双装）。</p>
     */
    public static InstallOutcome outcomeForDynamicInstall(boolean appliedWithoutRestart) {
        return appliedWithoutRestart ? InstallOutcome.HOT : InstallOutcome.RESTART;
    }

    /**
     * 成功通知的文案 key（title / content）：{@code HOT} → {@code installedLive.*}（已生效、无需重启），
     * 其余 → {@code installed.*}（重启生效）。纯函数，单测直覆盖；通知结构与按钮不变。
     */
    public static Pair<String, String> successNotificationKeys(InstallOutcome outcome) {
        switch (outcome) {
            case HOT:
                return new Pair<>("update.notification.installedLive.title", "update.notification.installedLive.content");
            case RESTART:
            default:
                return new Pair<>("update.notification.installed.title", "update.notification.installed.content");
        }
    }

    /**
     * 取 downloader（两代形态都覆盖，<b>全反射</b>，不编译期引用跨代互斥的 getter）：
     *
     * <ol>
     * <li>{@code update.javaClass.getMethod("getPluginDownloader")} 命中（262/263）→ 用它；</li>
     * <li>没有该方法（243）→ {@link #downloaderFactory} → {@code PluginDownloader.createDownloader(descriptor, null, null)}。</li>
     * </ol>
     *
     * @param descriptor 传给 {@link #downloaderFactory} 的描述符（真实路径是 {@code update.pluginDescriptor}）。
     */
    public static Object acquireDownloader(Object update, Object descriptor) {
        Method getter = null;
        try {
            getter = update.getClass().getMethod("getPluginDownloader");
        } catch (Throwable ignored) {
            getter = null;
        }
        if (getter != null) {
            Object fromUpdate = null;
            try {
                fromUpdate = getter.invoke(update);
            } catch (Throwable ignored) {
                fromUpdate = null;
            }
            if (fromUpdate != null) return fromUpdate;
            LOG.info("marketplace hot install: Update.getPluginDownloader() returned null; creating downloader");
        }
        try {
            return downloaderFactory.invoke(descriptor);
        } catch (Throwable it) {
            LOG.info("marketplace hot install: createDownloader failed — " + it.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------
    // 真实实现（只在真实 IDE 中执行；单测全部走上面的 seam）
    // ------------------------------------------------------------------

    private static void openInIde(Project project, UpdateManifest manifest) {
        directTrigger.invoke(project, manifest, () -> {
            openPluginPageSafely(project);
            return Unit.INSTANCE;
        });
    }

    /**
     * 打开插件页的唯一入口（T2 回退 / T1 失败 / 安装失败共用）。
     *
     * <p>{@link LinkageError}（未来某代删了该方法）只记日志：公开接口 {@link PluginManagerConfigurableService} 已经是
     * 最后一个可用入口，不再有第二级兜底可降。</p>
     */
    private static void openPluginPageSafely(Project project) {
        try {
            pluginPageOpener.invoke(project);
        } catch (LinkageError e) {
            LOG.warn("PluginManagerConfigurableService.showPluginConfigurableAndEnable 不可用，无法打开插件页", e);
        }
    }

    private static void showPluginPage(Project project) {
        PluginManagerConfigurableService.getInstance()
            .showPluginConfigurableAndEnable(project, UpdateSource.PLUGIN_ID);
    }

    /**
     * T1：在 EDT 建平台自带的 checkers，经 {@code queueUpdateCheck} 由平台查询并安装。
     *
     * <p>为什么只调 {@code queueUpdateCheck}：它自己断言 EDT、再用 {@code Alarm} 延迟 2000ms 调度到后台线程，回调经
     * {@code invokeLater(ModalityState.any())} 回 EDT；262/263 的 {@code updateCheck} 内部要求后台线程（EDT 直调会
     * 触断言），243 直调则阻塞 EDT。</p>
     */
    private static void triggerDirectUpdate(Project project, UpdateManifest manifest, Function0<Unit> onFallback) {
        Application application = ApplicationManager.getApplication();
        if (application == null) {
            onFallback.invoke();
            return;
        }
        application.invokeLater(() -> {
            try {
                RouteChecker checker = new RouteChecker(
                    PluginId.getId(UpdateSource.PLUGIN_ID),
                    UPDATE_TIMESTAMP_PROPERTY,
                    notificationGroupOrNull(),
                    PLUGIN_ICON,
                    manifest,
                    onFallback,
                    callbacksFactory.invoke(project, manifest)
                );
                // 强引用到回调落地为止：Alarm 挂在 checker 上，checker 被 GC 会连带把排队的检查丢掉
                activeChecker = checker;
                checker.start();
            } catch (Throwable it) {
                LOG.warn("触发 IDE 插件市场更新失败，回退打开插件页", it);
                onFallback.invoke();
            }
        });
    }

    /** 走既有通知组（plugin.xml 已注册 {@code cn.song.mybatisplus.visualizer.updates}）；取不到则不弹平台通知。 */
    private static NotificationGroup notificationGroupOrNull() {
        try {
            return NotificationGroupManager.getInstance()
                .getNotificationGroup(StartupUpdateCheck.NOTIFICATION_GROUP_ID);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 默认回调：热替换成功 → 「已更新至版本 X，已立即生效」；已装需重启 → 「重启 IDE 后生效」；
     * 取消只记日志；失败回退打开插件页让用户手动重试。
     */
    public static InstallCallbacks defaultCallbacks(Project project, String version) {
        return new InstallCallbacks(
            outcome -> {
                if (outcome == InstallOutcome.HOT) {
                    LOG.info("marketplace update hot-installed (version=" + version + ", no restart required)");
                } else {
                    LOG.info("marketplace update installed by IDE plugin manager (restart required, version="
                        + version + ")");
                }
                notifyInstalled(project, outcome, version);
                return Unit.INSTANCE;
            },
            () -> {
                LOG.info("marketplace update cancelled by user");
                return Unit.INSTANCE;
            },
            () -> {
                LOG.warn("marketplace update failed in IDE plugin manager; falling back to plugin page");
                openPluginPageSafely(project);
                return Unit.INSTANCE;
            }
        );
    }

    /**
     * 安装结果通知（结构与按钮不变：单条 INFORMATION 通知，不加动作按钮，只换文案 key）。
     *
     * <p>{@code installedLive.*} 的 {@code {0}} 分别是插件名（title）与版本号（content），与
     * {@code StartupUpdateCheck.showInstalledLive} 同口径；{@code installed.*} 两键都无占位符，多传参被
     * {@code MessageFormat} 忽略。</p>
     */
    private static void notifyInstalled(Project project, InstallOutcome outcome, String version) {
        Pair<String, String> keys = successNotificationKeys(outcome);
        String titleKey = keys.getFirst();
        String contentKey = keys.getSecond();
        String pluginName = MpSqlVisualizerBundle.message("plugin.name");
        String versionText = version != null ? version : "";
        try {
            NotificationGroupManager.getInstance()
                .getNotificationGroup(StartupUpdateCheck.NOTIFICATION_GROUP_ID)
                .createNotification(
                    MpSqlVisualizerBundle.message(titleKey, pluginName),
                    MpSqlVisualizerBundle.message(contentKey, versionText),
                    NotificationType.INFORMATION
                )
                .notify(project);
        } catch (Throwable ignored) {
            // 通知失败不打扰用户
        }
    }

    // ------------------------------------------------------------------
    // 平台热装的真实实现（只在真实 IDE 里执行；单测全部走上面的 seam）
    // ------------------------------------------------------------------

    /**
     * 平台热装（T-MarketplaceHotUpdate 方案 A）：取 downloader → 后台任务
     * {@code prepareToInstall} → {@code installDynamically}。
     *
     * <p>能力面反射不到（未来代删改签名）/ 取不到 downloader → 落回 {@code restartInstaller}
     * （＝现状 {@code installPluginUpdate}，行为不变）。任何「已经调过 installDynamically」的分支都
     * <b>不再</b>调 {@code restartInstaller}（平台返回 false 时内部已回退 {@code install()}，再调会双装）。</p>
     */
    private static void installUpdate(Object update, InstallCallbacks callbacks, Function0<Unit> restartInstaller) {
        PluginUpdateStatus.Update platformUpdate =
            update instanceof PluginUpdateStatus.Update u ? u : null;
        Method prepare = DynamicInstallApi.prepareToInstall;
        Method installDynamically = DynamicInstallApi.installDynamically;
        if (platformUpdate == null || prepare == null || installDynamically == null) {
            LOG.info(
                "marketplace hot install unavailable"
                    + " (update=" + (platformUpdate != null)
                    + ", prepareToInstall=" + (prepare != null)
                    + ", installDynamically=" + (installDynamically != null)
                    + ") — using platform restart install");
            restartInstaller.invoke();
            return;
        }
        // 红线：只读四代都有的 pluginDescriptor；downloader 的取法见 acquireDownloader（全反射）
        Object downloader = acquireDownloader(platformUpdate, platformUpdate.getPluginDescriptor());
        if (downloader == null) {
            LOG.info("marketplace hot install unavailable: no PluginDownloader — using platform restart install");
            restartInstaller.invoke();
            return;
        }
        startBackgroundInstall(downloader, prepare, installDynamically, callbacks, restartInstaller);
    }

    /**
     * 热装后台任务（形态同平台 {@code StandalonePluginUpdateChecker.installPluginUpdate}：null project、
     * 可取消）。{@code prepareToInstall} 是后台线程方法（243 源码 {@code ThreadingAssertions.assertBackgroundThread()}），
     * {@code Task.Backgroundable} 正好提供平台池线程；<b>{@code installDynamically} 必须回到 EDT 调</b>
     * （T-MarketplaceHotUpdateHotfix：263 的 {@code PluginDownloader.installDynamically} 内部走
     * {@code runWithModalProgressBlocking} → {@code LaterInvocator.enterModal}，断言 EDT only；243 平台自己也是在
     * {@code PluginInstallOperation.java:308/378} 的 {@code invokeAndWait} 里调它）。2026-12-25 真机 263 实测：
     * 留在后台线程调会抛 {@code Access is allowed from Event Dispatch Thread (EDT) only} → 落 T2 打开插件页。
     */
    private static void startBackgroundInstall(
        Object downloader,
        Method prepare,
        Method installDynamically,
        InstallCallbacks callbacks,
        Function0<Unit> restartInstaller
    ) {
        Task.Backgroundable task = new Task.Backgroundable(
            /* project = */ null,
            /* title = */ MpSqlVisualizerBundle.message("update.task.download"),
            /* canBeCancelled = */ true
        ) {
            @Override
            public void run(ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                boolean prepared;
                try {
                    Object raw = invokeUnwrapped(prepare, downloader, indicator);
                    prepared = raw instanceof Boolean b && b;
                } catch (Throwable e) {
                    if (FatalErrors.isFatal(e)) throw sneakyThrow(e);
                    // 含 IOException（下载失败）与平台内部错误：都当「没装上」，回退 T2
                    LOG.info("marketplace hot install: prepareToInstall failed — " + e.getMessage());
                    prepared = false;
                }
                if (!prepared) {
                    dispatchToEdt(() -> {
                        callbacks.onError.invoke();
                        return Unit.INSTANCE;
                    });
                    return;
                }
                boolean applied;
                try {
                    // T-MarketplaceHotUpdateHotfix：installDynamically 必须回 EDT 调（263 断言 EDT only）
                    applied = runOnEdtAndWait(() -> {
                        Object raw = invokeUnwrapped(installDynamically, downloader, new Object[]{null});
                        return raw instanceof Boolean b && b;
                    });
                } catch (Throwable e) {
                    if (FatalErrors.isFatal(e)) throw sneakyThrow(e);
                    // 平台只在内部回退 install() 之后才可能抛（IOException 来自 install()），
                    // 即「重启安装也失败」——按失败回退 T2，绝不重试 installPluginUpdate
                    LOG.warn("marketplace hot install: installDynamically failed — " + e.getMessage(), e);
                    dispatchToEdt(() -> {
                        callbacks.onError.invoke();
                        return Unit.INSTANCE;
                    });
                    return;
                }
                LOG.info("marketplace hot install: installDynamically appliedWithoutRestart=" + applied);
                dispatchToEdt(() -> {
                    callbacks.onSuccess.invoke(outcomeForDynamicInstall(applied));
                    return Unit.INSTANCE;
                });
            }

            @Override
            public void onCancel() {
                callbacks.onCancel.invoke();
            }
        };
        try {
            ProgressManager.getInstance().run(task);
        } catch (Throwable it) {
            LOG.warn("marketplace hot install task did not start — using platform restart install", it);
            restartInstaller.invoke();
        }
    }

    /**
     * 结果回调派发：{@code ModalityState.nonModal()}（恒 write-safe），沿用 {@code DynamicInstallSupport} 的
     * 写安全派发口径（禁用 {@code ModalityState.any()}）；应用不可用时就地执行，别把结果丢掉。
     */
    private static void dispatchToEdt(Function0<Unit> block) {
        Application application = ApplicationManager.getApplication();
        if (application == null) {
            block.invoke();
            return;
        }
        try {
            application.invokeLater(() -> block.invoke(), ModalityState.nonModal());
        } catch (Throwable t) {
            block.invoke();
        }
    }

    /**
     * {@link #edtRunner} 的默认实现：<b>有界</b>等 EDT（{@code EdtDispatch.invokeLaterAndWaitBounded}）。
     *
     * <p>为什么不用无超时的阻塞等（T-UserFreezeTriage，{@code convention/EdtBoundedWaitGuardTest} 形态守卫）：
     * 新锁模型下 EDT 上的写动作要等<b>所有非 EDT 线程的读锁</b>释放，第三方插件持读锁数秒到数分钟时，
     * 无超时的等待会把调用方线程一起挂死。已在 EDT / 无应用时 EdtDispatch 就地执行。
     * 超时返回 false 时回调体仍可能稍后由 EDT 执行——故 {@link #runOnEdtAndWait} 按失败处理，绝不重试。</p>
     */
    private static void defaultEdtRunner(Function0<Unit> block) {
        EdtDispatch.invokeLaterAndWaitBounded(
            "marketplace hot install: installDynamically 回 EDT",
            () -> block.invoke()
        );
    }

    /**
     * 在 EDT 上执行并等结果（块内异常原样抛回调用方）。
     *
     * <p>为什么必须切 EDT：263 的 {@code PluginDownloader.installDynamically} 内部是
     * {@code runWithModalProgressBlocking} → {@code LaterInvocator.enterModal}，非 EDT 直接抛
     * {@code Access is allowed from Event Dispatch Thread (EDT) only}（2026-12-25 真机 263 实测）；</p>
     *
     * <p>有界等待超时（块没在预算内跑完）<b>显式判失败</b>：抛 {@link IllegalStateException}，由
     * {@link #startBackgroundInstall} 的 catch 分流到 {@code callbacks.onError()}。绝不在这里重试
     * {@code installDynamically}——按平台语义 {@code false} 已是「平台内部回退过 {@code install()}」，再调一次会双装。</p>
     */
    public static <T> T runOnEdtAndWait(Function0<T> block) {
        AtomicReference<Object> valueRef = new AtomicReference<>(null);
        AtomicReference<Throwable> errorRef = new AtomicReference<>(null);
        AtomicBoolean completed = new AtomicBoolean(false);
        edtRunner.invoke(() -> {
            try {
                valueRef.set(block.invoke());
            } catch (Throwable t) {
                errorRef.set(t);
            } finally {
                completed.set(true);
            }
            return Unit.INSTANCE;
        });
        if (!completed.get()) {
            throw new IllegalStateException(
                "marketplace hot install: EDT dispatch did not complete within the bounded wait budget");
        }
        Throwable error = errorRef.get();
        if (error != null) throw sneakyThrow(error);
        @SuppressWarnings("unchecked")
        T result = (T) valueRef.get();
        return result;
    }

    /** 反射调用并把 {@code InvocationTargetException} 拆包，让调用方能按真实异常（IOException 等）判读。 */
    private static Object invokeUnwrapped(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw sneakyThrow(e.getCause() != null ? e.getCause() : e);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    /** {@link #downloaderFactory} 的默认实现：反射 {@code PluginDownloader.createDownloader(descriptor, null, null)}。 */
    private static Object createDownloaderReflectively(Object descriptor) {
        Method factory = DynamicInstallApi.createDownloader;
        if (factory == null) return null;
        if (descriptor == null) return null;
        return invokeUnwrapped(factory, null, descriptor, null, null);
    }

    /** 受检异常透传（Kotlin 无受检异常；Java 侧保持运行时等价）。 */
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(Throwable t) throws E {
        throw (E) t;
    }

    /**
     * 平台热装能力面（<b>全反射</b>，一次解析）。
     *
     * <p>为什么不用编译期直调：{@code com.intellij.openapi.updateSettings.impl.PluginDownloader} 虽在两代都
     * 没有类级 {@code @ApiStatus.Internal}（243 源码 {@code PluginDownloader.java:44}；263 {@code javap -v} 类级无标注），
     * 但它在 {@code .impl} 包下，而 Marketplace 的 {@code internalApiUsages} 一涨就会把本版本从 Warnings 判成
     * Problems（2026-12-21 实测，见 {@link PluginManagerConfigurableService} 那段）。全反射让本仓对这张
     * 能力面<b>零编译期引用</b>，同时天然满足「方法缺失就落回 {@code installPluginUpdate}」。</p>
     *
     * <p>三个签名在 243 / 263 完全一致（243 源码 {@code 177} / {@code 340} / {@code 391}，263 {@code javap} 同名同参）：
     * {@code createDownloader(IdeaPluginDescriptor, String, BuildNumber)}、
     * {@code prepareToInstall(ProgressIndicator)}、{@code installDynamically(JComponent)}。
     * 263 另有 {@code prepareToInstall(ProgressIndicator, boolean)} 与
     * {@code createDownloader(PluginUiModel, String, BuildNumber)} 两个 {@code @ApiStatus.Internal} 重载——这里按
     * <b>参数类型</b>精确取，不会误命中。</p>
     */
    private static final class DynamicInstallApi {

        private static final String DOWNLOADER_CLASS = "com.intellij.openapi.updateSettings.impl.PluginDownloader";
        private static final String DESCRIPTOR_CLASS = "com.intellij.ide.plugins.IdeaPluginDescriptor";
        private static final String BUILD_NUMBER_CLASS = "com.intellij.openapi.util.BuildNumber";

        /** {@code PluginDownloader.createDownloader(IdeaPluginDescriptor, String?, BuildNumber?)}（静态）。 */
        static final Method createDownloader = resolveCreateDownloader();

        /** {@code PluginDownloader.prepareToInstall(ProgressIndicator)}（下载，仍走 pluginManager 端点）。 */
        static final Method prepareToInstall = resolvePrepareToInstall();

        /** {@code PluginDownloader.installDynamically(JComponent?)}（动态卸载 + 装载；false 时已内部回退 install）。 */
        static final Method installDynamically = resolveInstallDynamically();

        private static Method resolveCreateDownloader() {
            try {
                return Class.forName(DOWNLOADER_CLASS).getMethod(
                    "createDownloader",
                    Class.forName(DESCRIPTOR_CLASS),
                    String.class,
                    Class.forName(BUILD_NUMBER_CLASS)
                );
            } catch (Throwable t) {
                return null;
            }
        }

        private static Method resolvePrepareToInstall() {
            try {
                return Class.forName(DOWNLOADER_CLASS).getMethod("prepareToInstall", ProgressIndicator.class);
            } catch (Throwable t) {
                return null;
            }
        }

        private static Method resolveInstallDynamically() {
            try {
                return Class.forName(DOWNLOADER_CLASS).getMethod("installDynamically", JComponent.class);
            } catch (Throwable t) {
                return null;
            }
        }
    }

    /**
     * T1 用的平台 checker 子类：只做「起查 + 命中判定 + 转交」。
     *
     * <p>{@code queueUpdateCheck} / {@code installPluginUpdate} 在四代平台都是 final，且前者是 protected —— 必须在
     * 子类内调用，故用这个薄壳把它们暴露成 {@link #start}。子类不覆写任何有代际差异的成员。</p>
     */
    private static final class RouteChecker extends StandalonePluginUpdateChecker {

        private final UpdateManifest manifest;
        private final Function0<Unit> onFallback;
        private final InstallCallbacks callbacks;

        RouteChecker(
            PluginId pluginId,
            String updateTimestampProperty,
            NotificationGroup notificationGroup,
            Icon icon,
            UpdateManifest manifest,
            Function0<Unit> onFallback,
            InstallCallbacks callbacks
        ) {
            super(pluginId, updateTimestampProperty, notificationGroup, icon);
            this.manifest = manifest;
            this.onFallback = onFallback;
            this.callbacks = callbacks;
        }

        void start() {
            // T-MarketplaceHotUpdateHotfix2（2026-12-25 真机）：点击「立即安装」后**立刻**起一个后台任务
            // 跑平台侧更新检查（`updateCheck`，它本来就要求后台线程）。不用 `queueUpdateCheck`：那
            // 把检查挂在 `Alarm(updateDelay=2s)` 上、且要等 EDT 调度——IDE 刚启动忙的时候能把
            // 首屏拖到几十秒（真机日志：通知 12:25:39 → 平台 MarketplaceRequests 12:26:52 才发），
            // 用户侧表现成「点了没反应」。这里进度条在点击瞬间就出现，检查完再进下载任务。
            ProgressManager.getInstance().run(new Task.Backgroundable(
                /* project = */ null,
                /* title = */ MpSqlVisualizerBundle.message("update.task.check"),
                /* canBeCancelled = */ true
            ) {
                @Override
                public void run(ProgressIndicator indicator) {
                    indicator.setIndeterminate(true);
                    updateCheck(status -> {
                        // 只用「是不是 Update」这一条判定（不写穷尽 when，各代子类数不同）
                        PluginUpdateStatus.Update update =
                            status instanceof PluginUpdateStatus.Update u ? u : null;
                        if (update != null && update.getPluginDescriptor().getVersion().equals(manifest.version())) {
                            // 方案 A：命中同版本 Update → 先试平台热装（installDynamically）；
                            // 只有平台能力面不可用时才落回 installPluginUpdate（现状重启路径）。
                            onMatchedUpdate(
                                update,
                                callbacks,
                                () -> {
                                    // 平台重启安装的成功语义就是「已装，需重启」
                                    installPluginUpdate(
                                        update,
                                        () -> {
                                            callbacks.onSuccess.invoke(InstallOutcome.RESTART);
                                            return Unit.INSTANCE;
                                        },
                                        callbacks.onCancel,
                                        callbacks.onError
                                    );
                                    return Unit.INSTANCE;
                                }
                            );
                        } else {
                            // 版本不符 / 已是最新 / 检查失败 / 其它子类 —— 一律回退打开插件页
                            onFallback.invoke();
                        }
                        return false;
                    });
                }
            });
        }
    }
}
