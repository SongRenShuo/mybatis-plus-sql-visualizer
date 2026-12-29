package cn.song.mybatisplus.visualizer.update;

import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.TransactionGuard;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.util.BuildNumber;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import javax.swing.JComponent;
import kotlin.Unit;
import kotlin.jvm.functions.Function2;

/**
 * 动态安装门面（T-DynUpdate）：下载包先尝试平台动态热替换——卸载旧版 → 解压新版 → 动态装载，
 * 任一步不满足或失败都回退 [PlatformPluginInstaller.installRestartScript] 启动脚本路径
 * （重启生效，M28 原行为），全程无中间死态。
 *
 * <p>平台 API 全走反射探测（243/262/263 三版 jar 实测，签名与语义已对齐；263 的入口替换见 T-DynUpdate263）：
 * <ul>
 * <li>{@code PluginDescriptorLoader.loadDescriptorFromArtifact(Path, BuildNumber)}：从发行 zip 读新版描述（两平台 public）；</li>
 * <li>卸载可行性预检按<b>能力族</b>解析（T-DynUpdate263），<b>旧入口优先</b>（243/262 与改动前逐字同路径）：
 *   {@code allowLoadUnloadWithoutRestart(descriptor): Boolean}（243/262）→ 缺失时用
 *   {@code validateCanUnloadWithoutRestart(descriptor): String?}（非空=不可卸载原因）或
 *   {@code checkCanUnloadWithoutRestart(descriptor): Boolean}（262/263）。243 的 check 同名但返回
 *   <b>String</b>，故解析必须连返回类型一起判，见 {@link #resolveUnloadGate}。预检同时覆盖
 *   {@code ide.dynamicPluginVetoer} 与依赖插件图；
 *
 *   <p>⚠️ <b>EP dynamic 属性本身会挡住热卸载（2026-11-06 实证）</b>：本插件在
 *   {@code META-INF/database-optional.xml} 里为四个自注册方言（DM / GaussDB / HighGo / Vastbase）
 *   扩展了 {@code com.intellij.sql.dialect}，该 EP 在 <b>243 上非动态</b>（253/263 起平台才标
 *   {@code dynamic="true"}）。于是 243 上平台必然拒绝卸载本插件：日志里 {@code DynamicPlugins} 会写
 *   {@code is not unload-safe because of extension to non-dynamic EP …}，更新只能走「重启生效」。
 *   事实表、取证方法与平台版本分界见 PlatformEpDynamism；本仓描述文件的静态守卫见
 *   {@code DynamicEpComplianceGuardTest}。</p></li>
 * <li>{@code DynamicPlugins.unloadPlugin(descriptor)}：运行期卸载旧版（两平台 public，内部走 EDT write action）；</li>
 * <li>{@code PluginInstaller.installAndLoadDynamicPlugin(Path, JComponent?, descriptor)}：解包 + 动态装载新版
 * （两平台 public；双端反编译实证 descriptor 参数仅用于进度标题/日志/fireState，解包布局由 zip
 * 顶层目录名决定，传新版描述即可）；</li>
 * <li>{@code PluginManagerCore.findPlugin(PluginId)}：取当前已装描述（两平台 public）；</li>
 * <li>{@code DynamicPlugins.validateCanLoadWithoutRestart(descriptor)} / {@code checkCanLoadWithoutRestart(descriptor)}
 * （262/263 有，243 无）：<b>装载前预检</b>（T-HotUpdatePreflight）。「能不能动态装载新版」与
 * 「能不能动态卸载旧版」是<b>两套</b>判据——新版描述里的非 dynamic EP 只有前者看得见。缺了这条就会
 * 出现「旧版已卸、新版被拒、插件在运行期消失，只能重启」的形态（2026-12-15 真机事故：
 * {@code mcp-optional.xml} 的 {@code applicationInitializedListener} 在 2026.3 上 {@code dynamic="false"}）。</li>
 * </ul>
 *
 * <p>installFromDisk 复用路线 F0 否决：243 包私有 + {@code File} 参数 + 6 参，262 public + {@code Path} + 7 参，
 * 且两条平台流程都不卸载已加载旧版（{@code installAndLoadDynamicPlugin} 在旧版仍加载时直接返回 false），
 * 热更新必失败——故手工编排 unload → install 序列。
 *
 * <p>自更新的特殊处境：[install] 的调用栈运行在将被卸载的旧 classloader 上——卸载/装载回调内只触达
 * 平台 API 与纯函数，返回后由调用方（UI 层）经平台通知报告结果，不再触达自身服务。
 *
 * <p>派发模态（T-DynUpdateWriteSafe，2026-09-22）：卸载/装载一律以 {@link #dispatchModalityForUnload}
 * 解析出的写安全模态派发，禁用 {@code ModalityState.any()}——平台卸载会压入
 * {@code Unloading of <plugin>} ad-hoc 模态，其写安全资格取「派发时刻」快照，{@code any()} 下恒 false，
 * 卸载窗口内平台自身的模型改动会记 {@code Write-unsafe context!}（真机日志实锤）。
 * 根因链见 {@link #dispatchModalityForUnload} KDoc。
 */
public final class DynamicInstallSupport {

    public static final DynamicInstallSupport INSTANCE = new DynamicInstallSupport();
    private DynamicInstallSupport() {}

    private static final Logger LOG = Logger.getInstance(DynamicInstallSupport.class);

    /**
     * 测试缝（T-UpdateSource T2）：安装成功收尾的「更新来源」记账同步。
     *
     * <p>默认真实 {@link PluginUpdateSourceSync#apply}；单测注入 fake，断言「成功路径调用一次、失败路径不调用、
     * 参数为预检后的 host」（{@link #syncUpdateSource}）。</p>
     */
    private static volatile SyncHook syncHook = PluginUpdateSourceSync::apply;

    /** 来源同步函数形态（Kotlin {@code (String?) -> PluginUpdateSourceSync.Outcome} 的 Java 对应）。 */
    interface SyncHook {
        @NotNull
        PluginUpdateSourceSync.Outcome apply(@Nullable String host);
    }

    /** 测试缝（包内）：注入来源同步 hook。 */
    static void setSyncHook(@NotNull SyncHook hook) {
        syncHook = hook;
    }

    /**
     * 安装成功后的来源记账同步（T-UpdateSource T2/T3，计划 §五 T2/T3、§4.1 保护 1）。
     *
     * <p>**只在成功分支调用**（{@link #doInstall} 返回 {@code InstalledDynamic} 之前；
     * 失败分支与回退路径由 {@link PlatformPluginInstaller#installRestartScript} 自己的收尾负责，故一次成功
     * 安装恰好同步一次）。调用方都在后台线程（{@link PluginUpdateRunner} 的 {@code Task.Backgroundable}），
     * 本函数不做 EDT 判定、不碰 UI。</p>
     *
     * <p>host 决策交给 {@link UpdateSourcePolicy#targetHostForInstall}（T-ChannelBridge T2）：默认策略返回 null
     * （{@link PluginUpdateSourceSync#decideHost} 落 Marketplace），**默认路径不发任何网络请求**；只有显式
     * {@code custom} 策略才走 {@link UpdateSourceHosts#reachable} 预检（回滚档）。
     * 结果只记日志：**绝不影响安装返回值**——来源记账失败的唯一后果是插件页黄字多留一会儿，
     * 不能把一次成功的安装判失败（计划 T2-3 失败语义）。</p>
     */
    static PluginUpdateSourceSync.Outcome syncUpdateSource() {
        String host = UpdateSourcePolicy.targetHostForInstall();
        PluginUpdateSourceSync.Outcome outcome;
        try {
            outcome = syncHook.apply(host);
        } catch (Throwable failure) {
            outcome = new PluginUpdateSourceSync.Failed(
                failure.getMessage() != null ? failure.getMessage() : failure.toString());
        }
        LOG.info("update source sync after dynamic install: " + outcome
            + " (preferred=" + (host == null ? "marketplace" : host) + ")");
        return outcome;
    }

    /**
     * 安装入口：zip 前置校验 → 开发态守卫 → 平台能力探测 → 卸载预检 → EDT 卸载旧版 + 装载新版；
     * 任何失败回退启动脚本路径。全链 runCatching 兜底——崩溃也不劣化 M28 行为。
     */
    public static PluginUpdateRunner.InstallResult install(Path zip) {
        try {
            return doInstall(zip);
        } catch (Throwable error) {
            LOG.warn("dynamic install crashed — falling back to restart script: " + error.getMessage(), error);
            return fallbackToRestartScript(zip, "dynamic install crashed: " + error.getMessage());
        }
    }

    private static PluginUpdateRunner.InstallResult doInstall(Path zip) {
        lastQuarantinedCopies = 0;
        // 1. zip 前置校验（纯函数）：防半截包/错包进入热替换（快速失败，不触平台）
        ArtifactCheck artifact = validateArtifact(zip);
        if (artifact instanceof ArtifactCheck.Invalid invalid) {
            return fallbackToRestartScript(zip, "artifact check failed: " + invalid.reason());
        }
        String version = ((ArtifactCheck.Ok) artifact).version();

        // 2. 开发态守卫（runIde/测试从 build/classes 加载，卸载/替换会误删构建产物）
        PluginUpdateRunner.InstallResult.Failed guard = PlatformPluginInstaller.devGuardOrFailure();
        if (guard != null) return guard;

        // 2.4 跨通道单调守卫（T-ChannelBridge T6）：待装版本低于当前版本就不装（同版本放行，见 monotonicGate）。
        //     排在副本门之前——版本不单调时连隔离动作都不必做（不产生副作用）；
        //     排在开发态守卫之后——开发态的拒绝文案更具体，不该被版本判据抢走。
        PluginUpdateRunner.InstallResult.Failed blocked = monotonicGate(version);
        if (blocked != null) {
            LOG.info("dynamic install skipped by monotonic gate — " + blocked.message());
            return blocked;
        }

        // 2.5 副本前置门（T-MultiCopy T2）：plugins/ 下存在多份同 id 副本时**不做卸载/替换**。
        //     平台动态卸载只排掉一份描述符，后置校验（new plugins state did not meet expectations）
        //     必否决 → 恒回退重启，这正是「热更新退化成必须重启」的假象来源（计划 §2.1）。
        //     所以先体检再决定：命中即返回 BlockedByCopies（带副本清单，供 UI 一键隔离），
        //     **不静默回退重启脚本**——回退重启会把多副本现场一次次装回来（真机版本打乒乓）。
        //     放在能力探测之前：多副本与平台能力无关，早拦早省钱，也避免探测日志掩盖真因。
        PluginUpdateRunner.InstallResult.BlockedByCopies copiesBlocked = copiesGate();
        if (copiesBlocked != null) {
            logCopiesBlocked("dynamic install", copiesBlocked);
            return copiesBlocked;
        }

        // 3. 平台能力探测：任一入口缺失（未来版本签名漂移/裁剪发行版）即回退；缺失项全量进日志
        PlatformApi api = PlatformApis.probe();
        if (api == null) {
            return fallbackToRestartScript(zip, "platform dynamic-install APIs unavailable");
        }

        // 4. 当前描述缺失（未安装/已禁用态）→ 无法 unload 旧版，走脚本路径原样覆盖
        Object current = api.findPlugin(UpdateSource.PLUGIN_ID);
        if (current == null) {
            return fallbackToRestartScript(zip, "current plugin descriptor not found");
        }

        // 5. 卸载可行性预检：本插件注册的 EP 全部落在平台 dynamic 点位（DynamicEpComplianceGuardTest 守卫），
        //    此处主要防 vetoer/依赖图否决；Validate 族会给出平台原话，直接进日志（T-DynUpdate263）
        GateDecision gate = api.evaluateUnloadGate(current);
        if (!gate.allowed()) {
            return fallbackToRestartScript(zip, describeUnloadRefusal(api.unloadGateFamily(), gate.reason()));
        }

        // 6. 新版描述 + **装载前预检**（T-HotUpdatePreflight，2026-12-15 真机事故后加）。
        //
        //    平台对「能不能动态装载新版」与「能不能动态卸载旧版」是两套判据：新版描述里只要有一个
        //    EP 落在非 dynamic 点位，平台就拒绝装载（`is not unload-safe because of extension to
        //    non-dynamic EP …`），而卸载预检（第 5 步）对此**一无所知**。于是「先卸后装」在
        //    2026-12-15 真机上演成：旧版卸载成功 → 新版装载被拒 → 运行中的 IDE 里插件消失，
        //    只能重启（`idea.log` 实录，见 CHANGELOG / LESSONS「先卸后装必须做装载前预检」）。
        //
        //    修法：描述取不到、或平台明说不能动态装载 ⇒ **不碰运行中的旧版**，直接回退重启脚本。
        //    最坏结果从「插件消失」降到「重启后生效」。243 无该 API（回退 null）时维持原行为——
        //    243 本来就被 `com.intellij.sql.dialect` 非动态 EP 挡在卸载预检处，到不了这里。
        Object newDescriptor = api.loadDescriptorFromArtifact(zip);
        if (newDescriptor == null) {
            return fallbackToRestartScript(zip, "new plugin descriptor could not be read from artifact");
        }
        String cannotLoadReason = api.validateCanLoad(newDescriptor);
        if (cannotLoadReason != null) {
            LOG.info("dynamic install skipped — new version is not dynamically loadable: " + cannotLoadReason);
            return fallbackToRestartScript(zip, "new version is not dynamically loadable: " + cannotLoadReason);
        }

        // 7. EDT 串行执行：卸载旧版 → 解压并动态装载新版
        UnloadInstallResult outcome = api.unloadAndInstallOnEdt(current, zip, newDescriptor);
        if (outcome.installed()) {
            LOG.info("dynamic install succeeded — plugin hot-reloaded to " + version + " (zip=" + zip + ")");
            // T-UpdateSource T2：装完立刻补「更新来源」记账（后台线程、失败只记日志、不影响安装结果）
            syncUpdateSource();
            return new PluginUpdateRunner.InstallResult.InstalledDynamic(version);
        }
        String reason = outcome.unloaded() ? "old version unloaded but dynamic load failed" : "dynamic unload failed";
        return fallbackToRestartScript(zip, reason);
    }

    /** 卸载/装载二态（Kotlin Pair&lt;Boolean, Boolean&gt; 等价，命名可读）。 */
    private record UnloadInstallResult(boolean unloaded, boolean installed) {}

    /** 兜底：调度启动脚本替换（M28 路径），失败原因记日志供 idea.log 排查。 */
    private static PluginUpdateRunner.InstallResult fallbackToRestartScript(Path zip, String reason) {
        LOG.info("dynamic install not applicable — falling back to restart script: " + reason);
        PluginUpdateRunner.InstallResult result = PlatformPluginInstaller.installRestartScript(zip);
        if (result instanceof PluginUpdateRunner.InstallResult.InstalledRestartRequired restart
            && lastQuarantinedCopies > 0) {
            LOG.info(
                "restart is required partly because " + lastQuarantinedCopies + " quarantined copies are still "
                    + "registered in the platform's in-memory plugin set — one restart clears them");
            return restart.copy(lastQuarantinedCopies);
        }
        return result;
    }

    // ------------------------------------------------------------------
    // 同 id 多副本前置门（T-MultiCopy T2）
    // ------------------------------------------------------------------

    /**
     * 安装前置门（纯入口，单测直接调用；两条安装路径共用同一个判据）。
     *
     * <p>判据（{@link Copies} 的两个现场特征任一命中即拦）：</p>
     * <ul>
     * - {@link Copies#hasDuplicates()}（{@code others} 非空）——正式目录在不在都算，凡是同 id 的
     *   第二份目录都足以让平台后置校验否决卸载；
     * - {@link Copies#formalMissingButOthersPresent()}——正式目录已消失、插件却还在跑，
     *   说明加载来源就是那些副本（真机 13:04/13:16 两次加载），此时重启只会把副本装回来。
     * </ul>
     *
     * <p>返回值：{@link PluginUpdateRunner.InstallResult.BlockedByCopies}（{@code dirs} 取 {@code others} 的目录绝对路径
     * 字符串，顺序即 {@link PluginCopies#detect} 的稳定排序）；不命中返回 null。</p>
     *
     * <p>异常一律收敛（要求 4）：{@link PluginCopies#detect} 抛异常时**不**阻断安装——回落既有行为并记
     * {@code LOG.warn}。体检只是「提前拦下必败的卸载」，它自己坏掉不能把本来正常的安装搞挂。</p>
     *
     * @param pluginsDir 插件根目录（默认平台 {@code PathManager.getPluginsDir()}；单测注入临时目录）。
     */
    static PluginUpdateRunner.InstallResult.BlockedByCopies copiesGate(Path pluginsDir) {
        Copies copies;
        try {
            copies = PluginCopies.detect(pluginsDir);
        } catch (Exception e) {
            LOG.warn("copies gate skipped — plugin copy scan failed ("
                + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
            return null;
        }
        if (!copies.hasDuplicates() && !copies.formalMissingButOthersPresent()) return null;

        // T-MultiCopy T4（自动隔离）：用户点「安装」即已授权改动插件目录，而副本只是**移出**
        // （不删除，落 `<config>/mpvs-quarantine/<stamp>`，可手动移回）——所以能移就直接移完放行，
        // 不让用户为一件必然要做的事多点一次「隔离并重试」；只有移不动（jar 被占用 / 权限不足）
        // 才退回手动态，把清单交给 UI。
        List<String> dirs = new ArrayList<>();
        for (PluginCopy copy : copies.others()) {
            dirs.add(copy.dir().toString());
        }
        Path quarantined;
        try {
            quarantined = copiesQuarantiner.quarantine(copies.others(), pluginsDir);
        } catch (Exception e) {
            LOG.warn(
                "auto-quarantine of " + copies.others().size() + " duplicate plugin copies failed ("
                    + e.getClass().getSimpleName() + ": " + e.getMessage() + ") — fall back to manual retry",
                e);
            return new PluginUpdateRunner.InstallResult.BlockedByCopies(dirs);
        }
        LOG.info(
            "auto-quarantined " + copies.others().size() + " duplicate plugin copies -> " + quarantined
                + " — install continues");
        for (String dir : dirs) {
            LOG.info("auto-quarantined duplicate copy: " + dir);
        }
        lastQuarantinedCopies = copies.others().size();
        return null;
    }

    /** Kotlin 默认参数等价重载（平台插件根）。 */
    static PluginUpdateRunner.InstallResult.BlockedByCopies copiesGate() {
        return copiesGate(com.intellij.openapi.application.PathManager.getPluginsDir());
    }

    /**
     * 本次安装前自动隔离了几份副本（0 = 没隔离）。由 {@link #copiesGate} 写、{@link #doInstall} 清零——
     * 隔离只移动磁盘文件，平台内存插件集里那份描述符要**重启一次**才消失，所以回退重启时把它
     * 带进 {@code InstalledRestartRequired}，让 UI 能说清「为什么还要重启」。
     */
    private static volatile int lastQuarantinedCopies = 0;

    /** 包内只读入口（测试断言用）。 */
    static int getLastQuarantinedCopies() {
        return lastQuarantinedCopies;
    }

    /** 自动隔离动作 seam（T4；单测注入假实现，避免用例往真实配置目录写盘）。 */
    private static volatile CopiesQuarantiner copiesQuarantiner = PluginCopies::quarantine;

    /** 隔离函数形态（Kotlin {@code (List<PluginCopy>, Path) -> Path} 的 Java 对应）。 */
    interface CopiesQuarantiner {
        @NotNull
        Path quarantine(@NotNull List<PluginCopy> others, @NotNull Path pluginsDir) throws Exception;
    }

    /** 测试缝（包内）：注入隔离动作。 */
    static void setCopiesQuarantiner(@NotNull CopiesQuarantiner quarantiner) {
        copiesQuarantiner = quarantiner;
    }

    /**
     * 把「被副本拦下」翻成中文可操作句并逐条打印副本清单（计划 §四 T2 日志要求）：
     * 用户/我们 grep idea.log 时能直接看到是哪几份目录、各是什么版本、下一步该干什么。
     */
    static void logCopiesBlocked(String path, PluginUpdateRunner.InstallResult.BlockedByCopies blocked) {
        LOG.warn(
            path + " blocked by duplicate plugin copies: 发现 " + blocked.dirs().size()
                + " 份同 id 插件副本，卸载会被平台否决；先隔离再重试");
        for (String dir : blocked.dirs()) {
            LOG.warn(path + " blocked — duplicate copy: " + dir);
        }
    }

    // ------------------------------------------------------------------
    // 跨通道单调守卫（T-ChannelBridge T6）
    // ------------------------------------------------------------------

    /**
     * 安装前置门之二：待装版本**低于**当前版本就不装（防跨通道版本回退/乒乓，计划 §2.5）。
     *
     * <p>为什么需要：来源改成 Marketplace 后，平台会把内测用户升到正式版；此后若自研更新器又拿到
     * 一个**更低**的 {@code -beta.N}（内测通道先发 beta、正式版号更大时极易出现），用户就会在两条通道
     * 之间来回跳版本——平台升上去、自研降回来，插件目录与平台内存插件集每轮都要重装一次。
     * 平台比较器认 {@code -beta} 预发布段（{@code VersionComparator} 委托 {@code VersionComparatorUtil}：{@code beta.N < 正式版}，
     * 数值段仍按数字比），所以「版本号只升不降」这一条约束就是防乒乓的充分条件。</p>
     *
     * <p>**同版本必须放行**（判据是 {@code < 0} 而非 {@code <= 0}）：仓库里有「同版本重装」的正当场次——
     * 多副本隔离后重装同一版本（T-MultiCopy 的「隔离并重试」）、热替换把当前版本重装一遍修掉半死态、
     * 用户拿同一个包再装一次。这些都不是乒乓，拦下来等于把修复路径一起关死。同版本只记一条 info
     * 日志（对账时能看出「这是一次同版本重装」），返回放行。</p>
     *
     * <p>**判不出就放行**（任一版本不可识别时不拦）：开发态（runIde/未打包 classes）当前版本读不到，
     * 此时拦下来等于让更新永久失效——与既有守卫「无法判断时不得误拒」
     * （见 {@link PlatformPluginInstaller#isDevInstallation}）同一条纪律。</p>
     *
     * @param incoming 待装包版本（zip 内 {@code plugin.xml} 的 {@code <version>}）
     * @param current 当前已装版本（默认 {@link PluginVersion#current}）
     * @return 拦下时返回 {@code InstallResult.Failed}（带面向用户的解释），放行返回 null
     */
    static PluginUpdateRunner.InstallResult.Failed monotonicGate(@Nullable String incoming, @Nullable String current) {
        if (!VersionComparator.INSTANCE.isRecognizable(incoming)
            || !VersionComparator.INSTANCE.isRecognizable(current)) {
            return null;
        }
        int order = VersionComparator.INSTANCE.compare(incoming, current);
        if (order == 0) {
            LOG.info("install gate: same version " + current
                + " — allowed (reinstall/repair path, not a channel ping-pong)");
            return null;
        }
        if (order > 0) return null;
        LOG.info("install skipped — incoming version " + incoming + " is lower than current " + current);
        return new PluginUpdateRunner.InstallResult.Failed(
            "安装包版本 " + incoming + " 低于当前版本 " + current + "，已跳过安装（避免内测/正式通道来回降版本）");
    }

    /** Kotlin 默认参数等价重载（current 取 PluginVersion.current）。 */
    static PluginUpdateRunner.InstallResult.Failed monotonicGate(@Nullable String incoming) {
        return monotonicGate(incoming, PluginVersion.current());
    }

    /**
     * {@link #monotonicGate(String, String)} 的 zip 入口（启动脚本路径用）：从包里读版本再判。
     *
     * <p>读不出包（{@link ArtifactCheck.Invalid}）时**放行**——校验本身由各路径自己负责（动态路径在
     * {@link #doInstall} 第 1 步就拒绝了坏包；脚本路径的历史行为是把坏包交给持久化/解压环节去失败），
     * 守卫只负责「版本不单调」这一条，不在这里抢别人的职责。</p>
     */
    static PluginUpdateRunner.InstallResult.Failed monotonicGate(Path zip) {
        return monotonicGate(validateArtifact(zip) instanceof ArtifactCheck.Ok ok ? ok.version() : null);
    }

    /**
     * 把「平台拒绝卸载」翻译成<b>可查</b>原因。
     *
     * <p>VALIDATE 族会带平台原话，直接采用；ALLOW/CHECK 族只返回 boolean、平台不给原因字符串——
     * 这时用 PlatformEpDynamism 的确定事实补位（非动态 EP + 平台版本分界），再不命中才回落
     * 「平台未给原因 + idea.log 指路」。<b>不再写「platform gave no reason」了事</b>：2026-11-06 真机里
     * 平台上一行就写了确切 EP（{@code is not unload-safe because of extension to non-dynamic EP …}），
     * 我们却把它丢了，定位多绕了一轮。</p>
     */
    static String describeUnloadRefusal(String family, String platformReason) {
        String explicit = platformReason != null && !platformReason.isBlank() ? platformReason : null;
        String known = platformEpDynamismExplanation();
        String head = "dynamic unload rejected by platform (family=" + family + ")";
        if (explicit != null) {
            return head + ": " + explicit + (known != null ? "；另：" + known : "");
        }
        if (known != null) {
            return head + ": 平台未返回原因，已定位到确定原因——" + known
                + "（平台在同一次 idea.log 里会打 `is not unload-safe because of extension to non-dynamic EP …`）";
        }
        return head + ": 平台未返回原因；在 idea.log 里 grep `is not unload-safe` 可拿到确切项"
            + "（本插件声明的 EP 与平台版本分界见 PlatformEpDynamism）";
    }

    /**
     * k2j 翻译注：master 侧此处直呼 {@code PlatformEpDynamism.refusalExplanation(baselineVersion)}
     * （同包新件）。该件不在本波次写集——先以反射探达，落位后本调用自动生效；未落位期间按
     * 「无确定事实」回落 idea.log 指引分支（master 的 runCatching 兜 null 同语义）。
     */
    private static String platformEpDynamismExplanation() {
        try {
            Class<?> cls = Class.forName("cn.song.mybatisplus.visualizer.update.PlatformEpDynamism");
            java.lang.reflect.Method m = cls.getMethod("refusalExplanation", int.class);
            Object result = m.invoke(null,
                com.intellij.openapi.application.ApplicationInfo.getInstance().getBuild().getBaselineVersion());
            return result instanceof String s ? s : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // zip 前置校验（纯 java.util.zip，单测直接覆盖）
    // ------------------------------------------------------------------

    /** 校验结果：Ok 携带从 plugin.xml 读出的 id/version；Invalid 携带面向日志的原因。 */
    sealed interface ArtifactCheck {
        record Ok(String id, String version) implements ArtifactCheck {}

        record Invalid(String reason) implements ArtifactCheck {}
    }

    /**
     * 校验下载包：zip 可打开、能定位 plugin.xml、{@code <id>} 与 [UpdateSource.PLUGIN_ID] 一致、
     * {@code <version>} 非空。plugin.xml 查找顺序：zip 内直属 {@code META-INF/plugin.xml}（解包态布局）
     * → 内层 lib 目录下插件 jar 的 {@code META-INF/plugin.xml}（IPGP buildPlugin 布局）。
     *
     * <p>T-UpdateZipBounds：plugin.xml 读取有界（{@link #MAX_DESCRIPTOR_XML_BYTES}，实测 KB 级 ×100
     * 余量）——谎报头的巨量条目不进字符串。
     */
    static ArtifactCheck validateArtifact(Path zip) {
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            ZipEntry direct = zf.getEntry("META-INF/plugin.xml");
            if (direct != null) {
                return checkDescriptorXml(readDescriptorBounded(zf.getInputStream(direct)));
            }
            List<ZipEntry> collected = new ArrayList<>();
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (!e.isDirectory() && e.getName().endsWith(".jar") && e.getName().contains("/lib/")) {
                    collected.add(e);
                }
            }
            for (ZipEntry entry : collected) {
                try (ZipInputStream inner = new ZipInputStream(
                        new java.io.BufferedInputStream(zf.getInputStream(entry)))) {
                    ZipEntry next = inner.getNextEntry();
                    int scanned = 0;
                    while (next != null && scanned < MAX_INNER_ENTRIES) {
                        if (next.getName().equalsIgnoreCase("META-INF/plugin.xml")) {
                            return checkDescriptorXml(readDescriptorBounded(inner));
                        }
                        next = inner.getNextEntry();
                        scanned++;
                    }
                }
            }
            return new ArtifactCheck.Invalid("META-INF/plugin.xml not found in artifact (direct or lib/*.jar)");
        } catch (Throwable t) {
            return new ArtifactCheck.Invalid("artifact not readable: " + t.getMessage());
        }
    }

    /**
     * plugin.xml 有界读取（超限判 Invalid——KB 级文件读出 MB 级即异常包）。
     * 包内可见：PluginPackageOwnershipKt 的 since-build 顺带读取复用同一实现
     * （T-LocalUpdateDir，只放宽可见性不改语义/签名）。
     */
    static String readDescriptorBounded(java.io.InputStream stream) {
        byte[] buf = new byte[64 * 1024];
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        long read = 0L;
        try (java.io.InputStream it = stream) {
            while (true) {
                int n = it.read(buf);
                if (n < 0) break;
                read += n;
                if (read > MAX_DESCRIPTOR_XML_BYTES) {
                    throw new IllegalStateException("plugin.xml implausibly large (> " + MAX_DESCRIPTOR_XML_BYTES + " bytes)");
                }
                out.write(buf, 0, n);
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** plugin.xml 文本 → id/version 校验（regex 提取，无 XML 依赖）。 */
    private static ArtifactCheck checkDescriptorXml(String xml) {
        String idValue = trimOrNull(extractTag(xml, "id"));
        String versionValue = trimOrNull(extractTag(xml, "version"));
        if (idValue == null) {
            return new ArtifactCheck.Invalid("plugin.xml has no <id>");
        }
        if (!idValue.equals(UpdateSource.PLUGIN_ID)) {
            return new ArtifactCheck.Invalid("plugin.xml id mismatch: expected " + UpdateSource.PLUGIN_ID + ", got " + idValue);
        }
        if (versionValue == null || versionValue.isEmpty()) {
            return new ArtifactCheck.Invalid("plugin.xml has no <version>");
        }
        return new ArtifactCheck.Ok(idValue, versionValue);
    }

    /** 提取首个 {@code <tag>…</tag>} 文本（DOTALL，容忍跨行）。 */
    private static String extractTag(String xml, String tag) {
        Pattern p = Pattern.compile("<" + tag + ">(.*?)</" + tag + ">", Pattern.DOTALL);
        Matcher m = p.matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    private static String trimOrNull(String s) {
        if (s == null) return null;
        return s.trim();
    }

    /** lib 目录下插件 jar 内嵌描述符扫描的条目上限（包内可见：PluginPackageOwnershipKt 同序扫描复用）。 */
    static final int MAX_INNER_ENTRIES = 2000;

    /** plugin.xml 读取上限（实测 KB 级，×100 余量；超限即异常包）。 */
    public static final int MAX_DESCRIPTOR_XML_BYTES = 1024 * 1024;

    // ------------------------------------------------------------------
    // 平台反射门面（F0 实证的五入口；探测一次缓存，缺失整体降级）
    // ------------------------------------------------------------------

    /** 入口齐备才可用（卸载预检按能力族，三族任一即可）；任一缺失 = 平台签名漂移/裁剪发行版 → 整体回退脚本路径。 */
    static final class PlatformApi {

        private final Object dynamicPlugins;
        /** 卸载可行性预检入口（能力族，T-DynUpdate263）。 */
        private final UnloadGate unloadGate;
        private final Method unloadPluginMethod;
        /** 双参 unloadPlugin 形态时的默认 UnloadPluginOptions 实例（单参形态为 null）。 */
        private final Object unloadPluginOptions;
        private final Method installAndLoadMethod;
        private final Method loadFromArtifactMethod;
        private final Method findPluginMethod;
        /**
         * 装载前预检入口（T-HotUpdatePreflight）：262/263 的
         * {@code DynamicPlugins.validateCanLoadWithoutRestart} / {@code checkCanLoadWithoutRestart}；
         * 243 没有这两个方法 ⇒ null（预检跳过，维持原行为）。
         */
        private final Method validateCanLoadMethod;
        /** {@link #validateCanLoadMethod} 的返回形态：true = String（不可装载原因），false = Boolean。 */
        private final boolean validateCanLoadReturnsReason;

        PlatformApi(
            Object dynamicPlugins,
            UnloadGate unloadGate,
            Method unloadPluginMethod,
            Object unloadPluginOptions,
            Method installAndLoadMethod,
            Method loadFromArtifactMethod,
            Method findPluginMethod,
            Method validateCanLoadMethod,
            boolean validateCanLoadReturnsReason
        ) {
            this.dynamicPlugins = dynamicPlugins;
            this.unloadGate = unloadGate;
            this.unloadPluginMethod = unloadPluginMethod;
            this.unloadPluginOptions = unloadPluginOptions;
            this.installAndLoadMethod = installAndLoadMethod;
            this.loadFromArtifactMethod = loadFromArtifactMethod;
            this.findPluginMethod = findPluginMethod;
            this.validateCanLoadMethod = validateCanLoadMethod;
            this.validateCanLoadReturnsReason = validateCanLoadReturnsReason;
        }

        /** 命中的预检能力族（validate/check/legacy），供日志取证。 */
        String unloadGateFamily() {
            return unloadGate.family().id();
        }

        /** 当前已装插件描述（未安装/描述缺失返回 null）。 */
        Object findPlugin(String pluginId) {
            try {
                return invokePlatform(findPluginMethod, null, PluginId.getId(pluginId));
            } catch (Throwable t) {
                LOG.warn("findPlugin reflective call failed: " + t.getMessage());
                return null;
            }
        }

        /** 卸载可行性预检；{@link GateDecision#reason()} 是平台原话（Validate 族才有，其余族为 null）。 */
        GateDecision evaluateUnloadGate(Object currentDescriptor) {
            return unloadGate.evaluate(dynamicPlugins, currentDescriptor);
        }

        /** 从发行 zip 读新版描述（失败返回 null——不阻断流程，装载仍可进行）。 */
        Object loadDescriptorFromArtifact(Path zip) {
            try {
                return invokePlatform(loadFromArtifactMethod, null, zip, null);
            } catch (Throwable t) {
                LOG.warn("loadDescriptorFromArtifact reflective call failed: " + t.getMessage());
                return null;
            }
        }

        /**
         * 装载前预检（T-HotUpdatePreflight）：<b>在卸载旧版之前</b>问平台「这版能动态装载吗」。
         *
         * <p>返回 null = 平台未表态（243 无该 API / 反射失败 / 参数形态对不上）⇒ 调用方按原行为继续，
         * 不因为预检自己坏掉而把能装的包拦下；非 null = 不可装载的原因（平台原话，Boolean 族则给出
         * 固定文案）⇒ 调用方必须走重启脚本，<b>不得先卸载旧版</b>。</p>
         *
         * <p>为什么必须单独判：{@code checkCanUnloadWithoutRestart} 只看<b>当前</b>描述，
         * 新版描述里的非 dynamic EP（如 2026-12-15 的 {@code applicationInitializedListener}）只有这条
         * 装载判据看得见——先卸后装时它会让插件在运行期直接消失。</p>
         */
        String validateCanLoad(Object newDescriptor) {
            Method method = validateCanLoadMethod;
            if (method == null) return null;
            Class<?>[] paramTypes = method.getParameterTypes();
            if (paramTypes.length == 0) return null;
            Class<?> param = paramTypes[0];
            // 描述符类型跨版本漂移（243 IdeaPluginDescriptorImpl / 262+ PluginMainDescriptor），
            // 预检方法只认子类时传错类型会抛 IllegalArgumentException —— 先自查再调用。
            if (!param.isInstance(newDescriptor)) {
                LOG.info("dynamic install preflight skipped — descriptor "
                    + newDescriptor.getClass().getSimpleName() + " is not a " + param.getSimpleName());
                return null;
            }
            try {
                Object raw = invokePlatform(method, dynamicPlugins, newDescriptor);
                if (validateCanLoadReturnsReason) {
                    if (raw instanceof String s && !s.isBlank()) return s;
                    return null;
                } else {
                    boolean allowed = raw instanceof Boolean b && b;
                    return allowed
                        ? null
                        : "platform refused dynamic load (checkCanLoadWithoutRestart returned false)";
                }
            } catch (Throwable t) {
                LOG.warn("validateCanLoadWithoutRestart reflective call failed: " + t.getMessage());
                return null;
            }
        }

        /**
         * EDT 串行：卸载旧版 → 解压并动态装载新版。返回 (旧版是否卸载成功, 新版是否装载成功)。
         * 卸载失败则不尝试装载（插件保持运行原版）；卸载成功而装载失败由调用方回退脚本路径修复。
         *
         * <p>T-DynUpdateWriteSafe：派发模态走
         * {@link DynamicInstallSupport#dispatchModalityForUnload}（写安全），不再用 {@code any()}
         * ——平台卸载会在该模态下压入 {@code Unloading of <plugin>} 实体，窗口内平台自身的
         * commit/落盘/dispose 都按这个模态的写安全资格判定（根因与源码链见
         * {@link DynamicInstallSupport#dispatchModalityForUnload} KDoc）。
         */
        UnloadInstallResult unloadAndInstallOnEdt(Object currentDescriptor, Path zip, Object newDescriptor) {
            boolean[] unloaded = {false};
            boolean[] installed = {false};
            ModalityState modality = DynamicInstallSupport.dispatchModalityForUnload();
            LOG.info(
                "dynamic update: dispatch modality=" + modality
                    + " writeSafe=" + DynamicInstallSupport.isWriteSafeDispatch(modality)
                    + " (T-DynUpdateWriteSafe)");
            DynamicInstallSupport.edtDispatcher.invoke(modality, () -> {
                try {
                    Object[] args = unloadPluginOptions != null
                        ? new Object[]{currentDescriptor, unloadPluginOptions}
                        : new Object[]{currentDescriptor};
                    unloaded[0] = (Boolean) invokePlatform(unloadPluginMethod, dynamicPlugins, args);
                } catch (Throwable t) {
                    LOG.warn("unloadPlugin reflective call failed: " + t.getMessage());
                    unloaded[0] = false;
                }
                LOG.info("dynamic update: old version unloaded=" + unloaded[0]);
                if (unloaded[0] && newDescriptor != null) {
                    try {
                        installed[0] = (Boolean) invokePlatform(installAndLoadMethod, null, zip, null, newDescriptor);
                    } catch (Throwable t) {
                        LOG.warn("installAndLoadDynamicPlugin reflective call failed: " + t.getMessage());
                        installed[0] = false;
                    }
                    LOG.info("dynamic update: new version installed=" + installed[0]);
                }
            });
            return new UnloadInstallResult(unloaded[0], installed[0]);
        }
    }

    // ------------------------------------------------------------------
    // 卸载/装载的派发模态（T-DynUpdateWriteSafe）
    // ------------------------------------------------------------------

    /**
     * 卸载/装载派发模态：在 EDT 上读<strong>当前模态实例</strong>并交给 {@link #chooseDispatchModality} 决策。
     *
     * <p>为什么不能再用 {@code ModalityState.any()}（T-DynUpdateWriteSafe 根因，262 源码实证）：
     * 写模型/落盘/PSI commit 的合法性由「这次 EDT 活动是否 write-safe」决定，判定读的是
     * {@code TransactionGuardImpl.myWriteSafeModalities[模态实例]}，该表在<strong>模态进入时快照</strong>
     * {@code myWritingAllowed}（{@code LaterInvocator.enterModal:204-207} → {@code enteredModality:199-201}）。
     * 平台卸载会压入一个 ad-hoc 模态（{@code DynamicPluginsLegacyImpl:509} 的
     * {@code inModalContext(sentinel("Unloading of <plugin>"))}），其资格就是<strong>派发时刻</strong>的快照；
     * {@code any()} 排出的是 posted runnable，一律走 {@code performActivity(false, …)}
     * （{@code IdeEventQueue:1106-1122} 只把输入/Item/Focus 事件算用户活动），{@code wrapLaterInvocation}
     * 对非写安全模态也不套 {@code runWithWritingAllowed}（{@code TransactionGuardImpl:203-220}）→ 快照恒 false
     * → 卸载窗口内平台自身的 commit/落盘/dispose 全部记 {@code Write-unsafe context!}（真机日志模态串
     * {@code [设置对话框, Unloading of SQL Visualizer]} 即此形态）。
     *
     * <p>{@code ModalityState.current()} 是 {@code @RequiresEdt}，而本函数从后台任务线程调用，
     * 故先用一次只读跳板把它取回 EDT（回调体只读模态，无任何模型改动）。
     */
    static ModalityState dispatchModalityForUnload() {
        Application app = ApplicationManager.getApplication();
        if (app == null) return ModalityState.nonModal();
        AtomicReference<ModalityState> captured = new AtomicReference<>();
        // T-UserFreezeTriage：跳板有界——EDT 被第三方长读锁占住时，无超时的 invokeAndWait 会把
        // 安装线程一起挂死；超时 captured 为 null，chooseDispatchModality 既有分支退 nonModal。
        cn.song.mybatisplus.visualizer.util.EdtDispatch.invokeLaterAndWaitBounded(
                "dynamic unload modality probe",
                // write-safe: UI-only（只读当前模态，无文档/模型写；any() 保证模态弹窗存续期跳板照常执行）
                ModalityState.any(),
                () -> captured.set(ModalityState.current()));
        return chooseDispatchModality(captured.get());
    }

    /**
     * 派发模态决策（纯函数，单测直覆盖）：写安全 → 原样用；取不到或非写安全 → {@code nonModal}。
     *
     * <p>取「当前模态实例」而非别的形态的理由：{@code ModalityStateEx.accepts} 的 trivial 分支
     * （{@code requested == this}）保证它<strong>立即执行</strong>，不会被模态弹窗推迟——设置页点安装时
     * 正是这个场景。非写安全时退 {@code nonModal} 而不是硬上：{@code nonModal} 恒 write-safe，
     * 是平台文档（{@code TransactionGuard} 类注释「When in doubt, use ModalityState#nonModal()」）
     * 与仓内 {@code DocWriteContext} 的既有口径（延迟到弹窗关闭是正确语义，非退化）。
     */
    static ModalityState chooseDispatchModality(ModalityState captured) {
        return captured != null && isWriteSafeDispatch(captured) ? captured : ModalityState.nonModal();
    }

    /** 模态写安全判定（平台谓词直读，供 {@link #chooseDispatchModality} 与派发日志取证；异常即 false）。 */
    static boolean isWriteSafeDispatch(ModalityState modality) {
        try {
            return TransactionGuard.getInstance().isWriteSafeModality(modality);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 测试缝：EDT 派发器（默认平台 {@code invokeAndWait}；测试注入以观察实际派发模态）。 */
    static Function2<ModalityState, Runnable, Unit> edtDispatcher =
        (modality, body) -> {
            ApplicationManager.getApplication().invokeAndWait(body, modality);
            return Unit.INSTANCE;
        };

    /** 五入口反射探测与缓存（Kotlin internal object → 同包静态工具形态）。 */
    static final class PlatformApis {

        private PlatformApis() {}

        private static volatile PlatformApi cached;
        private static volatile boolean probed = false;

        /** 探测入口（首次后缓存）；任一缺失返回 null——缺失项全量列进日志（T-DynUpdate263）。 */
        static PlatformApi probe() {
            if (probed) return cached;
            synchronized (PlatformApis.class) {
                if (!probed) {
                    try {
                        cached = buildApi();
                    } catch (Throwable t) {
                        LOG.info("dynamic-install platform APIs unavailable: " + t.getMessage());
                        cached = null;
                    }
                    if (cached != null) {
                        LOG.info("dynamic-install api family=" + cached.unloadGateFamily());
                    }
                    probed = true;
                }
                return cached;
            }
        }

        private static PlatformApi buildApi() throws Exception {
            ClassLoader loader = DynamicInstallSupport.class.getClassLoader();
            Class<?> dpClass = Class.forName("com.intellij.ide.plugins.DynamicPlugins", true, loader);
            Object dynamicPlugins = dpClass.getField("INSTANCE").get(null);
            Class<?> descriptorClass = Class.forName("com.intellij.ide.plugins.IdeaPluginDescriptorImpl", true, loader);
            Class<?> installerClass = Class.forName("com.intellij.ide.plugins.PluginInstaller", true, loader);
            Class<?> descriptorLoaderClass = Class.forName("com.intellij.ide.plugins.PluginDescriptorLoader", true, loader);
            Class<?> coreClass = Class.forName("com.intellij.ide.plugins.PluginManagerCore", true, loader);

            // 缺失项累计后一次性报：原先首个缺失即抛，用户日志里只看到一个名字（263 漂移时就只报了旧入口）
            java.util.List<String> missing = new java.util.ArrayList<>();

            // unloadPlugin 首参类型跨版本漂移：243=IdeaPluginDescriptorImpl、262=其子类
            // PluginMainDescriptor（262 反编译实证）——精确匹配会探测失败回退重启（实测）。
            // 弹性匹配：首参与描述类互为可赋值即可，优先最少参数；双参形态构造 options 无参实例。
            Method unload = resolveMethodByFirstParam(dpClass, "unloadPlugin", descriptorClass);
            if (unload == null) {
                missing.add("unloadPlugin(<descriptor>)");
            } else {
                unload.setAccessible(true);
            }
            Object unloadOptions = null;
            if (unload != null && unload.getParameterTypes().length >= 2) {
                try {
                    java.lang.reflect.Constructor<?> ctor = unload.getParameterTypes()[1].getDeclaredConstructor();
                    ctor.setAccessible(true);
                    unloadOptions = ctor.newInstance();
                } catch (Throwable t) {
                    missing.add("unloadPlugin options no-arg ctor (" + t.getMessage() + ")");
                    unloadOptions = null;
                }
            }

            // 卸载预检能力族（T-DynUpdate263）：263 移除 allowLoadUnloadWithoutRestart，
            // 262/263 改用 validate/check——三族全缺才判平台失去动态卸载能力
            UnloadGate unloadGate = resolveUnloadGate(dpClass, descriptorClass);
            if (unloadGate == null) {
                missing.add("unload gate (validateCanUnloadWithoutRestart|checkCanUnloadWithoutRestart|"
                    + "allowLoadUnloadWithoutRestart)");
            }

            Method installAndLoad = exactMethodOrNull(installerClass, "installAndLoadDynamicPlugin",
                Path.class, JComponent.class, descriptorClass);
            if (installAndLoad == null) {
                missing.add("installAndLoadDynamicPlugin(" + simpleNames(new Class<?>[]{Path.class, JComponent.class, descriptorClass}) + ")");
            }
            Method loadFromArtifact = exactMethodOrNull(descriptorLoaderClass, "loadDescriptorFromArtifact",
                Path.class, BuildNumber.class);
            if (loadFromArtifact == null) {
                missing.add("loadDescriptorFromArtifact(" + simpleNames(new Class<?>[]{Path.class, BuildNumber.class}) + ")");
            }
            Method findPlugin = exactMethodOrNull(coreClass, "findPlugin", PluginId.class);
            if (findPlugin == null) {
                missing.add("findPlugin(" + simpleNames(new Class<?>[]{PluginId.class}) + ")");
            }

            // T-HotUpdatePreflight：装载前预检（**可选**能力，不进 missing——243 没有这两个方法，
            // 缺了就跳过预检、维持原行为；把可选能力写进 missing 会让 243 整体回退脚本路径）。
            // 优先 String 返回的 validate 族（带平台原话），退 Boolean 的 check 族。
            Method validateCanLoadReason = resolveMethodByFirstParam(dpClass, "validateCanLoadWithoutRestart", descriptorClass);
            if (validateCanLoadReason != null && validateCanLoadReason.getReturnType() != String.class) {
                validateCanLoadReason = null;
            }
            Method checkCanLoad = resolveMethodByFirstParam(dpClass, "checkCanLoadWithoutRestart", descriptorClass);
            if (checkCanLoad != null && checkCanLoad.getReturnType() != boolean.class) {
                checkCanLoad = null;
            }
            Method canLoadMethod = validateCanLoadReason != null ? validateCanLoadReason : checkCanLoad;
            if (canLoadMethod != null) {
                canLoadMethod.setAccessible(true);
            }

            if (!missing.isEmpty()) {
                throw new IllegalStateException("missing platform entries: " + String.join(", ", missing));
            }

            return new PlatformApi(
                dynamicPlugins,
                unloadGate,
                unload,
                unloadOptions,
                installAndLoad,
                loadFromArtifact,
                findPlugin,
                canLoadMethod,
                validateCanLoadReason != null
            );
        }

        /** 精确签名解析（exactMethod 的缺失可累计形态）：命中即 setAccessible，缺失返回 null（登记调用方负责）。 */
        private static Method exactMethodOrNull(Class<?> clazz, String name, Class<?>... params) {
            Method best = null;
            for (Method m : clazz.getMethods()) {
                if (!m.getName().equals(name) || !java.util.Arrays.equals(m.getParameterTypes(), params)) continue;
                boolean isStatic = Modifier.isStatic(m.getModifiers());
                if (best == null || (isStatic && !Modifier.isStatic(best.getModifiers()))) {
                    best = m;
                }
            }
            if (best != null) {
                best.setAccessible(true);
            }
            return best;
        }

        private static String simpleNames(Class<?>[] params) {
            StringBuilder sb = new StringBuilder();
            for (Class<?> p : params) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(p.getSimpleName());
            }
            return sb.toString();
        }
    }

    /**
     * 按方法名 + 首参兼容性解析（纯函数，单测直接覆盖）：首参与 firstParamBase
     * 互为可赋值（任一方向）即命中，优先参数最少者。unloadPlugin 的参数类型在
     * 243/262 间漂移（IdeaPluginDescriptorImpl → PluginMainDescriptor 子类），
     * 精确签名匹配在 262 实测探测失败。
     */
    static Method resolveMethodByFirstParam(Class<?> clazz, String name, Class<?> firstParamBase) {
        Method best = null;
        for (Method m : clazz.getMethods()) {
            if (!m.getName().equals(name) || m.getParameterTypes().length == 0) continue;
            Class<?> first = m.getParameterTypes()[0];
            boolean compatible = firstParamBase.isAssignableFrom(first) || first.isAssignableFrom(firstParamBase);
            if (!compatible) continue;
            if (best == null || m.getParameterTypes().length < best.getParameterTypes().length) {
                best = m;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------
    // 卸载预检能力族（T-DynUpdate263：263 移除了 allowLoadUnloadWithoutRestart）
    // ------------------------------------------------------------------

    /** 卸载预检能力族；id 直接进日志，便于跨版本排查命中的是哪一条。 */
    enum UnloadGateFamily {
        /**
         * 返回 String：null/空白=可卸载，非空=不可卸载原因。
         * 263 是 {@code validateCanUnloadWithoutRestart}；243 的 {@code checkCanUnloadWithoutRestart} 同名但同样返回 String。
         */
        VALIDATE("validate"),

        /** 返回 boolean 的 {@code checkCanUnloadWithoutRestart}（262/263）。 */
        CHECK("check"),

        /** 返回 boolean 的旧入口 {@code allowLoadUnloadWithoutRestart}（243/262）。 */
        LEGACY("legacy");

        private final String id;

        UnloadGateFamily(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }
    }

    /** 预检结论：reason 是平台原话，仅 Validate 族有（其余族平台只给布尔）。 */
    static final class GateDecision {
        public final boolean allowed;
        public final String reason;

        GateDecision(boolean allowed, String reason) {
            this.allowed = allowed;
            this.reason = reason;
        }

        public boolean allowed() {
            return allowed;
        }

        public String reason() {
            return reason;
        }

        @Override
        public String toString() {
            return allowed ? "allowed" : "rejected(" + (reason != null ? reason : "no reason") + ")";
        }
    }

    /** 卸载预检入口：族 + 已解析方法；evaluate 把三族语义收敛成同一个结论。 */
    static final class UnloadGate {
        public final UnloadGateFamily family;
        public final Method method;

        UnloadGate(UnloadGateFamily family, Method method) {
            this.family = family;
            this.method = method;
        }

        public UnloadGateFamily family() {
            return family;
        }

        GateDecision evaluate(Object receiver, Object descriptor) {
            try {
                Object raw = invokePlatform(method, receiver, descriptor);
                if (family == UnloadGateFamily.VALIDATE) {
                    String reason = raw instanceof String s ? s : null;
                    return new GateDecision(reason == null || reason.isBlank(), reason);
                }
                return new GateDecision(raw instanceof Boolean b && b, null);
            } catch (Throwable t) {
                return new GateDecision(false, "reflective call failed: " + t.getMessage());
            }
        }
    }

    /**
     * 解析卸载预检入口（纯函数，单测直覆盖）：按「方法名 + 返回类型」绑能力族，
     * 优先级 <b>Legacy &gt; Validate &gt; Check</b>。
     *
     * <p>为什么旧入口优先：243/262 上必须与本次改动前<b>逐字同一条路径</b>——
     * 243 的 {@code allowLoadUnloadWithoutRestart} 源码就是 {@code checkCanUnloadWithoutRestart(...) == null}
     * 的布尔包装；262 的旧入口走 {@code validateDynamicReconfigurationPossible(newState)}（整组重配置预演），
     * 与单插件的 {@code validateCanUnloadWithoutRestart}（{@code pretendDisabled} 单点校验）不是同一套判定。
     * 老版本维持旧入口，只有 263（旧入口已删除）才落到新族，行为差异被限制在「原本就不工作」的那一版。</p>
     *
     * <p>为什么必须看返回类型：243 的 {@code checkCanUnloadWithoutRestart(<descriptor>)} 返回 <b>String</b>
     * （不可卸载原因，null=可卸载），262/263 同名方法返回 boolean。只按名字匹配会把 243 的原因串
     * 当布尔用（ClassCastException → 一律判不可卸载 → 永远回退重启）。</p>
     */
    static UnloadGate resolveUnloadGate(Class<?> clazz, Class<?> descriptorClass) {
        Method validate = resolveMethodByFirstParam(clazz, "validateCanUnloadWithoutRestart", descriptorClass);
        if (validate != null && validate.getReturnType() != String.class) validate = null;
        Method checkAsReason = resolveMethodByFirstParam(clazz, "checkCanUnloadWithoutRestart", descriptorClass);
        if (checkAsReason != null && checkAsReason.getReturnType() != String.class) checkAsReason = null;
        Method checkAsBoolean = resolveMethodByFirstParam(clazz, "checkCanUnloadWithoutRestart", descriptorClass);
        if (checkAsBoolean != null && checkAsBoolean.getReturnType() != boolean.class) checkAsBoolean = null;
        Method legacy = resolveMethodByFirstParam(clazz, "allowLoadUnloadWithoutRestart", descriptorClass);
        if (legacy != null && legacy.getReturnType() != boolean.class) legacy = null;

        if (legacy != null) return gate(UnloadGateFamily.LEGACY, legacy);
        if (validate != null) return gate(UnloadGateFamily.VALIDATE, validate);
        if (checkAsReason != null) return gate(UnloadGateFamily.VALIDATE, checkAsReason);
        if (checkAsBoolean != null) return gate(UnloadGateFamily.CHECK, checkAsBoolean);
        return null;
    }

    private static UnloadGate gate(UnloadGateFamily family, Method method) {
        method.setAccessible(true);
        return new UnloadGate(family, method);
    }

    /** 反射调用统一入口：静态方法 null receiver，实例方法传对象单例。 */
    static Object invokePlatform(Method method, Object receiver, Object... args) throws Exception {
        if (Modifier.isStatic(method.getModifiers())) {
            return method.invoke(null, args);
        }
        return method.invoke(receiver, args);
    }
}
