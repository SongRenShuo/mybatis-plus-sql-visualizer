package cn.song.mybatisplus.visualizer.update;

import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.util.io.FileUtil;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Path;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.zip.ZipFile;

/**
 * 更新编排（M28 → T-DynUpdate）：检查（fetch seam）与下载安装（download/install seam）的编排层。
 *
 * 网络（UpdateApi）与平台安装（DynamicInstallSupport 动态热替换优先、PlatformPluginInstaller
 * 脚本兜底）不在此类——所有外部动作经**函数参数注入**，单测以 fake seam 全分支覆盖；
 * UI 层（设置页/启动通知）只与本类交互，不在 UI 类里写网络/文件逻辑。
 */
public final class PluginUpdateRunner {

    public static final PluginUpdateRunner INSTANCE = new PluginUpdateRunner();
    private PluginUpdateRunner() {}

    private static final Logger LOG = Logger.getInstance(PluginUpdateRunner.class);

    /** 检查结果。 */
    public sealed interface CheckResult {
        /** 已是最新（清单获取/解析成功且版本不高于当前）。 */
        public static final class UpToDate implements CheckResult {
            public static final UpToDate INSTANCE = new UpToDate();
            private UpToDate() {}
        }

        /** 发现新版本。 */
        public record Available(UpdateManifest manifest) implements CheckResult {}

        /**
         * 明确失败（R62 三态可诊断化）：kind 区分网络不通 / 通道 404 / 清单损坏 / 版本不可读，
         * message 面向用户展示（网络态含原始描述或 HTTP 状态码）。
         */
        public record Failure(FailureKind kind, String message) implements CheckResult {
            /** k2j 旧测试兼容：单参形态默认按网络失败分类（message 面向用户展示）。 */
            public Failure(String message) {
                this(FailureKind.NETWORK, message);
            }
        }
    }

    /**
     * 失败分类（R62，V121.3）：NETWORK=网络不通（含非 404 HTTP 错误的诚实降级，消息带状态码）；
     * CHANNEL_MISSING=更新通道缺失（HTTP 404/410——清单 URL 断链，用户应走兜底链接手动下载）；
     * MANIFEST_MALFORMED=取到响应但清单解析失败；VERSION_UNREADABLE=当前插件版本不可读。
     */
    public enum FailureKind {
        NETWORK, CHANNEL_MISSING, MANIFEST_MALFORMED, VERSION_UNREADABLE
    }

    /** 安装结果（T-DynUpdate 扩容：热生效 / 回退重启 / 未发布 / 多副本拦下 / 失败五分支）。 */
    public sealed interface InstallResult {
        /** 已动态热生效：旧版已卸载、新版已装载，无需重启（T-DynUpdate 主路径成功）。 */
        public record InstalledDynamic(String version) implements InstallResult {}

        /**
         * 已调度启动脚本替换（平台否决/动态链失败回退——重启生效，M28 原行为）。
         *
         * <p>{@code quarantinedCopies}：本次安装前自动隔离的同 id 副本份数（0 = 没隔离过）。平台把启动时
         * 扫到的副本描述符登记在内存插件集里，隔离只移动磁盘文件，所以**这一场会话仍必须重启一次**
         * 才能把它忘掉；UI 据此把「为什么还要重启」说给用户（2026-12-08 真机实证：
         * {@code new plugins state did not meet expectations … was included in the module graph}）。</p>
         */
        public record InstalledRestartRequired(int quarantinedCopies) implements InstallResult {
            /** Kotlin 默认参数等价构造（quarantinedCopies 缺省 0）。 */
            public InstalledRestartRequired() {
                this(0);
            }

            /** 带副本份数的 copy 等价方法（对齐 Kotlin data class copy）。 */
            public InstalledRestartRequired copy(int quarantinedCopies) {
                return new InstalledRestartRequired(quarantinedCopies);
            }
        }

        /**
         * 更新包尚未发布（T-DevUpdateChannel，HTTP 404/410）：清单已指向某版本，但 Release 附件
         * 还不存在（预览清单最常撞上）。与 {@link Failed} 分开——不是「插件坏了」，不该把
         * {@code HttpStatusException} 原文甩给用户；UI 给友好文案 + 发布页兜底链接。
         * {@code status} 保留原始状态码（日志对账/文案不依赖它）。
         */
        public record NotPublished(int status) implements InstallResult {}

        /**
         * 安装被「同 id 多副本」前置门拦下（T-MultiCopy T2）：为避免平台卸载被否决导致半死态，
         * 本次不做卸载/替换；{@code dirs} 是探测到的非正式副本目录绝对路径（含点号目录），供 UI 一键隔离。
         */
        public record BlockedByCopies(java.util.List<String> dirs) implements InstallResult {}

        public record Failed(String message) implements InstallResult {}
    }

    /**
     * 检查更新：拉取清单 → 解析 → 与当前版本比较（使用默认 fetch seam）。
     *
     * @param currentVersion 当前插件版本（PluginVersion.current）；不可读视为失败。
     */
    public static CheckResult check(String currentVersion) {
        return check(currentVersion, UpdateApi.INSTANCE::fetchOutcome);
    }

    /**
     * 检查更新（指定清单地址形态；fetch 默认——Kotlin {@code check(currentVersion, manifestUrl)} 具名默认参形态的
     * 等价重载，UpdateSection 默认 checkRunner 与开发版通道走它）。
     */
    public static CheckResult check(String currentVersion, String manifestUrl) {
        return check(currentVersion, manifestUrl, UpdateApi.INSTANCE::fetchOutcome);
    }

    /**
     * 检查更新：拉取清单 → 解析 → 与当前版本比较。
     *
     * <p>R62：fetch seam 改 {@link UpdateApi.FetchOutcome}（网络/HTTP 状态分层），失败按 {@link FailureKind}
     * 映射——404/410 → CHANNEL_MISSING（通道缺失，设置页给兜底链接），其余 HTTP 错误 →
     * NETWORK（消息带状态码，诚实降级不冒充通道缺失）。</p>
     *
     * @param currentVersion 当前插件版本（PluginVersion.current）；不可读视为失败。
     * @param fetch 清单获取 seam（默认 {@link UpdateApi#fetchOutcome}）。
     */
    public static CheckResult check(String currentVersion, Function<String, UpdateApi.FetchOutcome> fetch) {
        return check(currentVersion, UpdateSource.INSTANCE.manifestUrl(), fetch);
    }

    /**
     * 检查更新全参形态。
     *
     * @param manifestUrl 本次读取的清单地址（T-DevUpdateChannel：开发版通道传
     *   {@code UpdateSource.previewManifestUrl()}）。
     * @param fetch 清单获取 seam（默认 {@link UpdateApi#fetchOutcome}）。
     */
    public static CheckResult check(String currentVersion, String manifestUrl,
            Function<String, UpdateApi.FetchOutcome> fetch) {
        return check(currentVersion, manifestUrl,
            UpdateSourcePolicy::policy,
            MarketplaceUpdateProbe::isEnabledBySettings,
            MarketplaceUpdateProbe::probe,
            fetch);
    }

    /**
     * 检查更新：拉取清单 → 解析 → 与当前版本比较 →（可选）与市场最高正式版合并取高者。
     *
     * <p>R62：fetch seam 改 {@link UpdateApi.FetchOutcome}（网络/HTTP 状态分层），失败按 {@link FailureKind}
     * 映射——404/410 → CHANNEL_MISSING（通道缺失，设置页给兜底链接），其余 HTTP 错误 →
     * NETWORK（消息带状态码，诚实降级不冒充通道缺失）。</p>
     *
     * <p>T-ChannelBridge T4（方案 C）：内测清单只推 {@code -beta.N}，正式版在 Marketplace——平台不推时
     * 我们自己也得能发现正式版，故在清单结果之上再合并一次 {@link MarketplaceUpdateProbe} 的读数
     * （规则见 {@link #mergeWithMarketplace}）。**这一步完全受 {@link UpdateSourcePolicy} 约束**：{@code custom} 档
     * 一次市场请求都不发（用户/企业明确选了只走内测，不能反手把他升到正式版，计划 §十二 M3）。</p>
     *
     * <p>T-UpdateCheckPerf #1（<b>Gitee 优先短路</b>）：清单已得出 {@link CheckResult.Available}（高于当前的新版）
     * 时<b>直接返回、不探测市场</b>——用户确认「检查更新应优先 Gitee」，且此时市场探测纯属白跑
     * （常见场景清单已是新 beta、市场最高反而更低）。{@code UpToDate} 仍探测（交叉核对正式版，保住
     * 「正式版已发、清单落后、市场更高」这一档的双源兜底）；{@code Failure} 也不探测。耗时与短路与否
     * 由 {@code LOG.info} 埋点记下（#2）。</p>
     *
     * @param currentVersion 当前插件版本（PluginVersion.current）；不可读视为失败。
     * @param manifestUrl 本次读取的清单地址（T-DevUpdateChannel：开发版通道传
     *   {@code UpdateSource.previewManifestUrl()}）。**刻意排在 {@code fetch} 之前**——Kotlin 的尾随 lambda
     *   绑定最后一个形参，放在末尾会让既有 {@code check(x) { … }} 全部编译失败（P-1 实证结论）。
     *   新增的三个市场侧 seam 同样插在 {@code fetch} 之前，理由相同。
     * @param policy 当前更新来源策略 seam（默认 {@link UpdateSourcePolicy#policy()}，只读系统属性）
     * @param probeEnabled 市场探测开关 seam（默认 {@link UpdateSourcePolicy#probeEnabled()}，读系统属性
     *   {@code mpvs.update.probe}，默认开；企业内网可关）。**在调用 {@code probe} 之前判定**——关掉时一个请求都不发。
     * @param probe 市场探测 seam（默认 {@link MarketplaceUpdateProbe#probe()}；返回 null = 不可用/不可达）
     * @param fetch 清单获取 seam（默认 {@link UpdateApi#fetchOutcome}）。
     */
    public static CheckResult check(String currentVersion,
                                    String manifestUrl,
                                    Supplier<String> policy,
                                    Supplier<Boolean> probeEnabled,
                                    Supplier<MarketplaceUpdateProbe.Release> probe,
                                    Function<String, UpdateApi.FetchOutcome> fetch) {
        if (!VersionComparator.INSTANCE.isRecognizable(currentVersion)) {
            return new CheckResult.Failure(FailureKind.VERSION_UNREADABLE, "current version unavailable");
        }
        String url = manifestUrl;
        UpdateSource.logOverrideIfAny(url);
        long checkStart = System.nanoTime();
        long giteeStart = System.nanoTime();
        CheckResult single;
        UpdateApi.FetchOutcome outcome = fetch.apply(url);
        if (outcome instanceof UpdateApi.FetchOutcome.NetworkError networkError) {
            single = new CheckResult.Failure(FailureKind.NETWORK, networkError.description());
        } else if (outcome instanceof UpdateApi.FetchOutcome.HttpError httpError) {
            if (httpError.status() == 404 || httpError.status() == 410) {
                single = new CheckResult.Failure(FailureKind.CHANNEL_MISSING, "HTTP " + httpError.status());
            } else {
                single = new CheckResult.Failure(FailureKind.NETWORK, "HTTP " + httpError.status());
            }
        } else {
            UpdateManifest manifest = UpdateManifest.parseManifest(((UpdateApi.FetchOutcome.Success) outcome).text());
            if (manifest == null) {
                single = new CheckResult.Failure(FailureKind.MANIFEST_MALFORMED, "manifest malformed");
            } else if (VersionComparator.INSTANCE.compare(manifest.version(), currentVersion) > 0) {
                single = new CheckResult.Available(manifest);
            } else {
                single = CheckResult.UpToDate.INSTANCE;
            }
        }
        long giteeMs = elapsedMs(giteeStart);
        // T-UpdateCheckPerf #1（Gitee 优先短路）：清单已给出「高于当前的新版」⇒ 直接以 Gitee 为准，
        // **不再探测市场**。此前 `probe()` 在版本比较之前无条件执行（每次「检查更新」都多一条
        // 195KB / ≈6s 的外网请求），而常见场景清单已是新 beta、市场最高反而更低——探测纯属白跑。
        // 只短路 `Available`：`UpToDate` 仍走探测，保住「正式版已发、清单落后、市场更高」这一档的
        // 双源兜底；`Failure` 也不探测（清单侧失败如实报错，不被市场读数盖掉）。
        if (single instanceof CheckResult.Available availableSingle) {
            long totalMs = elapsedMs(checkStart);
            LOG.info(
                "check: gitee=" + giteeMs + "ms result=Available(" + availableSingle.manifest().version() + ") "
                    + "shortCircuit=true probe=skipped total=" + totalMs + "ms");
            return single;
        }
        // T-UpdateCheckPerf #2：成功/合并路径此前零日志——给探针套一层计时，记下 probe ms 与结果
        boolean[] probeCalled = {false};
        long[] probeMs = {-1L};
        MarketplaceUpdateProbe.Release[] probeRelease = {null};
        Supplier<MarketplaceUpdateProbe.Release> timedProbe = () -> {
            probeCalled[0] = true;
            long probeStart = System.nanoTime();
            try {
                MarketplaceUpdateProbe.Release release = probe.get();
                probeRelease[0] = release;
                return release;
            } finally {
                probeMs[0] = elapsedMs(probeStart);
            }
        };
        CheckResult merged = mergeWithMarketplace(single, currentVersion, policy, probeEnabled, timedProbe);
        long totalMs = elapsedMs(checkStart);
        String probeDesc;
        if (!probeCalled[0]) {
            probeDesc = "skipped";
        } else {
            probeDesc = "called(" + probeMs[0] + "ms, release="
                + (probeRelease[0] != null ? probeRelease[0].version() : "null") + ")";
        }
        LOG.info(
            "check: gitee=" + giteeMs + "ms result=" + describe(single) + " probe=" + probeDesc
                + " merged=" + describe(merged) + " shortCircuit=false total=" + totalMs + "ms");
        return merged;
    }

    /** 耗时毫秒（T-UpdateCheckPerf #2 埋点用）：{@code nanoTime} 差值取整毫秒。 */
    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** 检查结果的一行摘要（T-UpdateCheckPerf #2 耗时日志用）。 */
    private static String describe(CheckResult result) {
        if (result instanceof CheckResult.Available available) return "Available(" + available.manifest().version() + ")";
        if (result instanceof CheckResult.Failure failure) return "Failure(" + failure.kind() + ")";
        return "UpToDate";
    }

    /**
     * 双源合并（T-ChannelBridge T4，计划 §五 T4 + §十二 M3）：{@code policy = marketplace} 时取
     * {@code max(市场最高, 内测清单最高)}，市场胜出则返回**市场包地址**的 {@link CheckResult.Available}。
     *
     * <p>T-UpdateCheckPerf #1：Gitee 优先——{@link #check} 在调用本函数<b>之前</b>已对 {@link CheckResult.Available}
     * 短路（不探测市场），故本函数实际只会收到 {@code UpToDate} / {@code Failure}（{@code Available} 分支的 baseline
     * 逻辑保留作防御与「同版本 Gitee 胜」口径）。Gitee 有更新时永远以 Gitee 为准。</p>
     *
     * <p>逐条对齐计划口径：</p>
     * <ul>
     * - **相等或市场更低 → 维持原结果**（{@code UpToDate} / 原 {@code Available}）——「同版本不打扰」是既有
     *   {@code check} 的语义，市场侧不得把它变成「有更新」；
     * - **{@code custom} 档只读内测清单，不查市场**（M3）：否则用户/企业选了「只走内测」也会被强行
     *   升到正式版，策略形同虚设。{@code normalize} 后的未知取值按 marketplace 处理——与
     *   {@link UpdateSourcePolicy#decide} 的「空白/未知 → Marketplace」完全同口径，不另立一套判定；
     * - **市场侧任何失败 → 完全退回今天的行为**：{@code probe} 返回 null 即原样返回 {@code single}，
     *   不新增失败态、不改 {@link FailureKind} 语义（验收 A6：市场 API 挂了，检查更新照旧只读 Gitee）；
     * - **清单侧失败（{@link CheckResult.Failure}）不合并**：Gitee 通道 404/断网时今天会如实报错，
     *   市场侧读数不该把「你的内测通道断了」这个事实盖掉。这是计划未覆盖的取舍，取最保守的一支
     *   （不改变任何既有用户可见行为）；若将来要「Gitee 挂了就用市场兜底」，改动点只在这一行。
     * </ul>
     *
     * @param single 仅内测清单得出的结果
     * @param currentVersion 当前版本（{@code UpToDate} 分支的比较基线；此处必非空，见 {@code check} 前置校验）
     */
    private static CheckResult mergeWithMarketplace(CheckResult single,
                                                    @Nullable String currentVersion,
                                                    Supplier<String> policy,
                                                    Supplier<Boolean> probeEnabled,
                                                    Supplier<MarketplaceUpdateProbe.Release> probe) {
        if (single instanceof CheckResult.Failure failure) return failure;
        if (UpdateSourcePolicy.CUSTOM.equals(UpdateSourcePolicy.normalize(policy.get()))) return single;
        // 开关判定在读设置失败时按「开」处理（附加读数的开关，取默认值比取环境相关值可预测）；
        // 真正的网络动作还有构建号那道闸——纯单测环境无应用 ⇒ 探针直接返回 null，不触网
        boolean enabled;
        try {
            enabled = probeEnabled.get();
        } catch (Throwable e) {
            enabled = true;
        }
        if (!enabled) return single;
        MarketplaceUpdateProbe.Release release;
        try {
            release = probe.get();
        } catch (Throwable e) {
            release = null;
        }
        if (release == null) return single;
        String baseline = single instanceof CheckResult.Available available
            ? available.manifest().version()
            : currentVersion;
        if (VersionComparator.INSTANCE.compare(release.version(), baseline) <= 0) return single;
        LOG.info(
            "check: marketplace release " + release.version() + " (updateId=" + release.updateId() + ") "
                + "beats manifest " + baseline + " — offering marketplace package");
        return new CheckResult.Available(release.toManifest());
    }

    /**
     * 下载并安装（使用默认 download/install seam）。
     *
     * @param indicator 进度（下载 fraction）；可 null。
     */
    public static InstallResult downloadAndInstall(UpdateManifest manifest, ProgressIndicator indicator) {
        return downloadAndInstall(manifest, indicator,
            (url, target) -> {
                try {
                    UpdateApi.INSTANCE.download(url, target, indicator);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            },
            (path) -> DynamicInstallSupport.INSTANCE.install(path));
    }

    /**
     * 下载并安装：下载到临时目录 → zip 校验（存在/非空/可打开）→ sha256 比对（SEC-04）→
     * zip 有界守卫 → install seam → 无论成败清理临时下载文件（动态热替换或脚本调度均由
     * 安装层自行持久化/解压）。
     *
     * <p>SEC-04 sha256 口径：清单声明了 {@code sha256}（64 位 hex）则下载完成后实算 zip 摘要比对，
     * 不匹配即拒装（面向用户可读的失败信息，不触 install）；清单未声明（null——旧清单/市场
     * 包）跳过校验并 WARN 留痕，行为与历史版本一致。</p>
     *
     * @param indicator 进度（下载 fraction）；可 null。
     * @param download 下载 seam（默认 UpdateApi.download）。
     * @param install 安装 seam（默认 DynamicInstallSupport.install——动态热替换优先、
     *   脚本兜底；**单测不触达**，注入 fake 全分支覆盖）。
     */
    public static InstallResult downloadAndInstall(
        UpdateManifest manifest,
        ProgressIndicator indicator,
        BiConsumer<String, Path> download,
        Function<Path, InstallResult> install
    ) {
        File temp;
        try {
            temp = FileUtil.createTempFile("mpvs-update-", ".zip", false);
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.toString();
            return new InstallResult.Failed(msg);
        }
        try {
            LOG.info("downloadAndInstall: downloading " + manifest.downloadUrl());
            download.accept(manifest.downloadUrl(), temp.toPath());
            LOG.info("downloadAndInstall: downloaded to " + temp + " (" + temp.length() + " bytes)");
            if (!isValidZip(temp)) {
                return new InstallResult.Failed("download is not a valid plugin archive");
            } else {
                // SEC-04：清单声明了 sha256 才比对；缺失走 WARN 放行（旧清单/市场包兼容面）。
                // 摘要不匹配/摘要不可算 → 不触有界守卫与 install（拒装即终态，语义同守卫拒绝）
                DigestCheck digest = verifySha256(temp.toPath(), manifest.sha256());
                if (digest instanceof DigestCheck.Mismatch) {
                    LOG.warn("downloadAndInstall: sha256 mismatch — rejected (url=" + manifest.downloadUrl() + ")");
                    return new InstallResult.Failed(
                        "更新包校验失败：下载内容与更新清单声明的 SHA-256 不一致，已拒绝安装");
                } else if (digest instanceof DigestCheck.Unavailable unavailable) {
                    LOG.warn("downloadAndInstall: sha256 computation failed — rejected: " + unavailable.reason());
                    return new InstallResult.Failed(
                        "更新包校验失败：无法计算下载内容的 SHA-256（" + unavailable.reason() + "），已拒绝安装");
                } else if (digest instanceof DigestCheck.Missing) {
                    LOG.warn(
                        "downloadAndInstall: manifest declares no sha256 for version " + manifest.version()
                            + " — integrity check skipped (url=" + manifest.downloadUrl() + ")");
                }
                // SEC-10：清单声明了 signature 才验签；缺失走 WARN 放行（旧清单/市场包兼容面）。
                // 签名不符/不可验/内置公钥坏 → 拒装——这是来源真实性层，与 sha256 并存双保险；
                // 任一「声明了却对不上」都不触有界守卫与 install（拒装即终态，语义同 sha256）。
                UpdateSignatureKt.SigCheck sig = UpdateSignatureKt.verify(temp.toPath(), manifest.signature());
                if (sig instanceof UpdateSignatureKt.SigCheck.Mismatch) {
                    LOG.warn("downloadAndInstall: signature mismatch — rejected (url=" + manifest.downloadUrl() + ")");
                    return new InstallResult.Failed(
                        "更新包签名校验失败：下载内容与更新清单声明的签名不一致，已拒绝安装");
                } else if (sig instanceof UpdateSignatureKt.SigCheck.Unavailable unavailable) {
                    LOG.warn("downloadAndInstall: signature verification failed — rejected: " + unavailable.reason());
                    return new InstallResult.Failed(
                        "更新包签名校验失败：无法完成签名校验（" + unavailable.reason() + "），已拒绝安装");
                } else if (sig instanceof UpdateSignatureKt.SigCheck.InvalidKey invalidKey) {
                    LOG.warn("downloadAndInstall: built-in public key invalid — rejected: " + invalidKey.reason());
                    return new InstallResult.Failed(
                        "更新包签名校验失败：内置公钥无法解析（" + invalidKey.reason() + "），已拒绝安装");
                } else if (sig instanceof UpdateSignatureKt.SigCheck.Missing) {
                    LOG.warn(
                        "downloadAndInstall: manifest declares no signature for version " + manifest.version()
                            + " — signature check skipped (url=" + manifest.downloadUrl() + ")");
                }
                // T-UpdateZipBounds（O-29）：有界守卫——条目数/单条目/总量三重上限 + 头谎报
                // 截断检测 + SEC-04 条目名安全（绝对路径/.. /反斜杠/盘符/保留名/尾随点空格），
                // 异常包（zip bomb/谎报头/zip-slip）拦在平台解压器之前（快失败不触平台安装）
                UpdateZipGuard.GuardResult guard = UpdateZipGuard.check(temp.toPath());
                if (guard instanceof UpdateZipGuard.GuardResult.Reject reject) {
                    return new InstallResult.Failed("update package rejected: " + reject.reason());
                } else {
                    LOG.info("downloadAndInstall: zip valid, calling install");
                    return install.apply(temp.toPath());
                }
            }
        } catch (Exception e) {
            // T-DevUpdateChannel：404/410 = 「包还没发布」，不是插件坏了。预览清单的 downloadUrl
            // 常指向尚未建仓的 Release 附件；旧口径把 HttpStatusException 原文塞进 Failed，
            // 用户看到一串 HTTP 文本。这里分流成 NotPublished（UI 给友好文案 + 发布页链接），
            // 其余异常（网络不通/非法 zip/安装失败）仍走 Failed，不扩散。
            Integer status = httpStatusOf(e);
            if (status != null && (status == 404 || status == 410)) {
                LOG.info("downloadAndInstall: package not published — url=" + manifest.downloadUrl() + " status=" + status);
                return new InstallResult.NotPublished(status);
            }
            LOG.warn("downloadAndInstall: failed — " + e.getMessage(), e);
            String msg = e.getMessage() != null ? e.getMessage() : e.toString();
            return new InstallResult.Failed(msg);
        } finally {
            FileUtil.delete(temp);
        }
    }

    /**
     * 挖异常链上的 HTTP 状态码（0 层 HttpStatusException + 被包一层的 IOException 都认）；
     * 非 HTTP 异常返回 null。深度设上限防自引用链。
     */
    private static Integer httpStatusOf(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 8) {
            if (current instanceof com.intellij.util.io.HttpRequests.HttpStatusException httpStatus) {
                return httpStatus.getStatusCode();
            }
            current = current.getCause();
            depth++;
        }
        return null;
    }

    /** zip 校验：存在、非空、可被 ZipFile 打开（防下载中断/HTML 错误页落盘）。 */
    public static boolean isValidZip(File file) {
        try {
            if (!file.isFile() || file.length() == 0L) return false;
            try (ZipFile zf = new ZipFile(file)) {
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 安装本地包（T-LocalUpdateDir 计划 §3.4）：与下载链平级的入口，不改现有方法签名。
     *
     * <p>顺序刻意如此（计划 §3.4 步骤 1-6）：① 归属、布局与兼容性复核（G1+G2+D-5）在复制之前
     * ——先否掉「根本不该装」的包，不去碰用户目录里的可疑文件；<b>不复用扫描期缓存结论</b>
     * （扫描到点击之间共享盘文件可能被换）；② 复制到临时副本（之后的校验/安装只用副本，
     * 网络盘抖动/杀软占用不牵连安装过程）；③ 副本过 zip 有界守卫；④ install seam
     * （DynamicInstallSupport.install——热生效优先、重启脚本兜底）；⑤ finally 删<b>临时副本</b>，
     * 用户目录里的源包一律不动（与 downloadAndInstall 删下载件的生命周期同源）。</p>
     */
    public static InstallResult installFromLocal(@NotNull LocalPackageScannerKt.LocalPackage pkg,
                                                 @Nullable ProgressIndicator indicator) {
        return installFromLocal(pkg, indicator,
                PluginPackageOwnershipKt::verify,
                () -> {
                    try {
                        return com.intellij.openapi.application.ApplicationInfo.getInstance()
                                .getBuild().getBaselineVersion();
                    } catch (Throwable t) {
                        return null;
                    }
                },
                (path) -> DynamicInstallSupport.INSTANCE.install(path));
    }

    /** installFromLocal 全参形态（seam 注入；单测不触平台）。 */
    public static InstallResult installFromLocal(@NotNull LocalPackageScannerKt.LocalPackage pkg,
                                                 @Nullable ProgressIndicator indicator,
                                                 @NotNull Function<Path, PluginPackageOwnershipKt.Ownership> verify,
                                                 @NotNull Supplier<Integer> currentIdeBaseline,
                                                 @NotNull Function<Path, InstallResult> install) {
        LOG.info("installFromLocal: package=" + pkg.path() + " version=" + pkg.version());
        // 1. 归属 + 布局（G1/G2）
        PluginPackageOwnershipKt.Ownership ownership = verify.apply(pkg.path());
        if (ownership.isTainted()) {
            LOG.info("installFromLocal: tainted package — " + ownership.getReason());
            return new InstallResult.Failed("安装包内含其他内容，已拒绝安装: " + ownership.getReason());
        }
        if (!ownership.isOurs()) {
            LOG.info("installFromLocal: not our package — " + ownership.getReason());
            return new InstallResult.Failed("不是本插件的安装包，已拒绝: " + ownership.getReason());
        }
        // D-5 兼容性：包要求更高 IDE baseline ⇒ 阻止（共享盘里可能是给别的 IDE 打的包，装上即坏）
        Integer baseline = currentIdeBaseline.get();
        if (PluginPackageOwnershipKt.isSinceBuildIncompatible(pkg.sinceBuildBaseline(), baseline)) {
            LOG.info("installFromLocal: since-build " + pkg.sinceBuildBaseline() + " > current " + baseline + " — rejected");
            return new InstallResult.Failed("该安装包要求 IDE 构建 ≥ " + pkg.sinceBuildBaseline()
                    + "，当前为 " + baseline + "；请改用与当前 IDE 匹配的包");
        }
        // 2. 临时副本（源包不动）
        File temp;
        try {
            temp = FileUtil.createTempFile("mpvs-local-", ".zip", false);
        } catch (Exception e) {
            return new InstallResult.Failed(e.getMessage() != null ? e.getMessage() : e.toString());
        }
        try {
            try {
                Files.copy(pkg.path(), temp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception e) {
                LOG.info("installFromLocal: copy failed — " + e.getMessage());
                return new InstallResult.Failed("无法读取本地安装包「" + pkg.fileName() + "】: "
                        + (e.getMessage() != null ? e.getMessage() : e.toString()));
            }
            LOG.info("installFromLocal: copied " + pkg.path() + " -> " + temp + " (" + temp.length() + " bytes)");
            // 3. 副本校验（防复制窗口内被替换的极小代价）
            if (!isValidZip(temp)) {
                return new InstallResult.Failed("本地安装包不是有效的插件压缩包: " + pkg.fileName());
            }
            UpdateZipGuard.GuardResult guard = UpdateZipGuard.check(temp.toPath());
            if (guard instanceof UpdateZipGuard.GuardResult.Reject reject) {
                return new InstallResult.Failed("本地安装包未通过安全校验: " + reject.reason());
            }
            LOG.info("installFromLocal: guards passed, calling install (source=" + pkg.path() + ")");
            // 4. 安装（热生效 / 重启脚本，三态透传）
            return install.apply(temp.toPath());
        } finally {
            FileUtil.delete(temp);
        }
    }

    /**
     * 下载包摘要校验结论（SEC-04）。{@link Ok} = 声明了 sha256 且实算一致；{@link Mismatch} = 声明了
     * 但不一致（拒装）；{@link Unavailable} = 声明了但实算失败（拒装，宁可误拒不可漏放）；
     * {@link Missing} = 清单未声明（跳过校验并 WARN，兼容旧清单与市场包）。
     */
    public sealed interface DigestCheck {

        /** 声明了 sha256 且实算一致。 */
        record Ok() implements DigestCheck {
            /** 单例（Kotlin {@code data object Ok}）。 */
            public static final Ok INSTANCE = new Ok();
        }

        /**
         * 声明了 sha256 但与实算不一致（拒装）。
         *
         * @param expected 清单声明的摘要（原文）
         * @param actual   实算摘要（小写 hex）
         */
        record Mismatch(String expected, String actual) implements DigestCheck {
        }

        /**
         * 声明了 sha256 但实算失败（拒装）。
         *
         * @param reason 实算失败原因
         */
        record Unavailable(String reason) implements DigestCheck {
        }

        /** 清单未声明 sha256（跳过校验并 WARN 放行）。 */
        record Missing() implements DigestCheck {
            /** 单例（Kotlin {@code data object Missing}）。 */
            public static final Missing INSTANCE = new Missing();
        }
    }

    /**
     * 下载包 sha256 校验（SEC-04）：{@code file} 为下载完成的 zip，{@code expectedSha256} 为清单声明的
     * 摘要（null/空白 = 未声明）。比对前双端小写归一（发布口径恒小写 hex，这里对大写清单值
     * 容错）；声明值不是 64 位 hex 视为摘要格式坏 → {@link DigestCheck.Mismatch}（安装期拒装，解析层不设卡）。
     * 实算走流式读取（更新包 10MB 级，一次性缓冲无必要）。
     */
    public static DigestCheck verifySha256(Path file, @Nullable String expectedSha256) {
        String expected = expectedSha256 != null ? expectedSha256.trim() : null;
        if (expected == null || expected.isEmpty()) return DigestCheck.Missing.INSTANCE;
        String actual;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buf = new byte[64 * 1024];
                while (true) {
                    int n = input.read(buf);
                    if (n < 0) break;
                    digest.update(buf, 0, n);
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(String.format("%02x", b & 0xff));
            }
            actual = hex.toString();
        } catch (Throwable it) {
            return new DigestCheck.Unavailable(it.getMessage() != null ? it.getMessage() : it.toString());
        }
        if (actual.equals(expected.toLowerCase(java.util.Locale.ROOT))) {
            return DigestCheck.Ok.INSTANCE;
        }
        return new DigestCheck.Mismatch(expected, actual);
    }
}
