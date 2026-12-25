package cn.song.mybatisplus.visualizer.update

import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.util.io.FileUtil
import com.intellij.util.io.HttpRequests
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * 更新编排（M28 → T-DynUpdate）：检查（fetch seam）与下载安装（download/install seam）的编排层。
 *
 * 网络（[UpdateApi]）与平台安装（[DynamicInstallSupport] 动态热替换优先、
 * [PlatformPluginInstaller] 脚本兜底）不在此类——所有外部动作
 * 经**函数参数注入**，单测以 fake seam 全分支覆盖；UI 层（设置页/启动通知）只与
 * 本类交互，不在 UI 类里写网络/文件逻辑。
 */
object PluginUpdateRunner {

    private val LOG = Logger.getInstance(PluginUpdateRunner::class.java)

    /** 检查结果。 */
    sealed interface CheckResult {
        /** 已是最新（清单获取/解析成功且版本不高于当前）。 */
        data object UpToDate : CheckResult

        /** 发现新版本。 */
        data class Available(val manifest: UpdateManifest) : CheckResult

        /**
         * 明确失败（R62 三态可诊断化）：[kind] 区分网络不通 / 通道 404 / 清单损坏 / 版本不可读，
         * [message] 面向用户展示（网络态含原始描述或 HTTP 状态码）。
         */
        data class Failure(val kind: FailureKind, val message: String) : CheckResult
    }

    /**
     * 失败分类（R62，V121.3）：NETWORK=网络不通（含非 404 HTTP 错误的诚实降级，消息带状态码）；
     * CHANNEL_MISSING=更新通道缺失（HTTP 404/410——清单 URL 断链，用户应走兜底链接手动下载）；
     * MANIFEST_MALFORMED=取到响应但清单解析失败；VERSION_UNREADABLE=当前插件版本不可读。
     */
    enum class FailureKind { NETWORK, CHANNEL_MISSING, MANIFEST_MALFORMED, VERSION_UNREADABLE }

    /** 安装结果（T-DynUpdate 扩容：热生效 / 回退重启 / 失败三分支）。 */
    sealed interface InstallResult {
        /** 已动态热生效：旧版已卸载、新版已装载，无需重启（T-DynUpdate 主路径成功）。 */
        data class InstalledDynamic(val version: String) : InstallResult

        /**
         * 已调度启动脚本替换（平台否决/动态链失败回退——重启生效，M28 原行为）。
         *
         * [quarantinedCopies]：本次安装前自动隔离的同 id 副本份数（0 = 没隔离过）。平台把启动时
         * 扫到的副本描述符登记在内存插件集里，隔离只移动磁盘文件，所以**这一场会话仍必须重启一次**
         * 才能把它忘掉；UI 据此把「为什么还要重启」说给用户（2026-12-08 真机实证：
         * `new plugins state did not meet expectations … was included in the module graph`）。
         */
        data class InstalledRestartRequired(val quarantinedCopies: Int = 0) : InstallResult

        /**
         * 更新包尚未发布（T-DevUpdateChannel，HTTP 404/410）：清单已指向某版本，但 Release 附件
         * 还不存在（预览清单最常撞上）。与 [Failed] 分开——不是「插件坏了」，不该把
         * `HttpStatusException` 原文甩给用户；UI 给友好文案 + 发布页兜底链接。
         * [status] 保留原始状态码（日志对账/文案不依赖它）。
         */
        data class NotPublished(val status: Int) : InstallResult

        /**
         * 安装被「同 id 多副本」前置门拦下（T-MultiCopy T2）：为避免平台卸载被否决导致半死态，
         * 本次不做卸载/替换；[dirs] 是探测到的非正式副本目录绝对路径（含点号目录），供 UI 一键隔离。
         */
        data class BlockedByCopies(val dirs: List<String>) : InstallResult

        data class Failed(val message: String) : InstallResult
    }

    /**
     * 检查更新：拉取清单 → 解析 → 与当前版本比较 →（可选）与市场最高正式版合并取高者。
     *
     * R62：fetch seam 改 [UpdateApi.FetchOutcome]（网络/HTTP 状态分层），失败按 [FailureKind]
     * 映射——404/410 → CHANNEL_MISSING（通道缺失，设置页给兜底链接），其余 HTTP 错误 →
     * NETWORK（消息带状态码，诚实降级不冒充通道缺失）。
     *
     * T-ChannelBridge T4（方案 C）：内测清单只推 `-beta.N`，正式版在 Marketplace——平台不推时
     * 我们自己也得能发现正式版，故在清单结果之上再合并一次 [MarketplaceUpdateProbe] 的读数
     *（规则见 [mergeWithMarketplace]）。**这一步完全受 [UpdateSourcePolicy] 约束**：`custom` 档
     * 一次市场请求都不发（用户/企业明确选了只走内测，不能反手把他升到正式版，计划 §十二 M3）。
     *
     * T-UpdateCheckPerf #1（**Gitee 优先短路**）：清单已得出 [CheckResult.Available]（高于当前的新版）
     * 时**直接返回、不探测市场**——用户确认「检查更新应优先 Gitee」，且此时市场探测纯属白跑
     *（常见场景清单已是新 beta、市场最高反而更低）。`UpToDate` 仍探测（交叉核对正式版，保住
     *「正式版已发、清单落后、市场更高」这一档的双源兜底）；`Failure` 也不探测。耗时与短路与否
     * 由 `LOG.info` 埋点记下（#2）。
     *
     * @param currentVersion 当前插件版本（[PluginVersion.current]）；不可读视为失败。
     * @param manifestUrl 本次读取的清单地址（T-DevUpdateChannel：开发版通道传
     *   [UpdateSource.previewManifestUrl]）。**刻意排在 `fetch` 之前**——Kotlin 的尾随 lambda
     *   绑定最后一个形参，放在末尾会让既有 `check(x) { … }` 全部编译失败（P-1 实证结论）。
     *   新增的三个市场侧 seam 同样插在 `fetch` 之前，理由相同。
     * @param policy 当前更新来源策略 seam（默认 [UpdateSourcePolicy.policy]，只读系统属性）
     * @param probeEnabled 市场探测开关 seam（默认 [UpdateSourcePolicy.probeEnabled]，读系统属性
     *   `mpvs.update.probe`，默认开；企业内网可关）。**在调用 `probe` 之前判定**——关掉时一个请求都不发。
     * @param probe 市场探测 seam（默认 [MarketplaceUpdateProbe.probe]；返回 null = 不可用/不可达）
     * @param fetch 清单获取 seam（默认 [UpdateApi.fetchOutcome]）。
     */
    fun check(
        currentVersion: String?,
        manifestUrl: String = UpdateSource.manifestUrl(),
        policy: () -> String = { UpdateSourcePolicy.policy() },
        probeEnabled: () -> Boolean = { MarketplaceUpdateProbe.isEnabledBySettings() },
        probe: () -> MarketplaceUpdateProbe.Release? = { MarketplaceUpdateProbe.probe() },
        fetch: (String) -> UpdateApi.FetchOutcome = { UpdateApi.fetchOutcome(it) },
    ): CheckResult {
        if (!VersionComparator.isRecognizable(currentVersion)) {
            return CheckResult.Failure(FailureKind.VERSION_UNREADABLE, "current version unavailable")
        }
        val url = manifestUrl
        UpdateSource.logOverrideIfAny(url)
        val checkStart = System.nanoTime()
        val giteeStart = System.nanoTime()
        val single = when (val outcome = fetch(url)) {
            is UpdateApi.FetchOutcome.NetworkError ->
                CheckResult.Failure(FailureKind.NETWORK, outcome.description)
            is UpdateApi.FetchOutcome.HttpError ->
                if (outcome.status == 404 || outcome.status == 410) {
                    CheckResult.Failure(FailureKind.CHANNEL_MISSING, "HTTP ${outcome.status}")
                } else {
                    CheckResult.Failure(FailureKind.NETWORK, "HTTP ${outcome.status}")
                }
            is UpdateApi.FetchOutcome.Success -> {
                val manifest = parseManifest(outcome.text)
                    ?: return CheckResult.Failure(FailureKind.MANIFEST_MALFORMED, "manifest malformed")
                if (VersionComparator.compare(manifest.version, currentVersion) > 0) {
                    CheckResult.Available(manifest)
                } else {
                    CheckResult.UpToDate
                }
            }
        }
        val giteeMs = elapsedMs(giteeStart)
        // T-UpdateCheckPerf #1（Gitee 优先短路）：清单已给出「高于当前的新版」⇒ 直接以 Gitee 为准，
        // **不再探测市场**。此前 `probe()` 在版本比较之前无条件执行（每次「检查更新」都多一条
        // 195KB / ≈6s 的外网请求），而常见场景清单已是新 beta、市场最高反而更低——探测纯属白跑。
        // 只短路 `Available`：`UpToDate` 仍走探测，保住「正式版已发、清单落后、市场更高」这一档的
        // 双源兜底；`Failure` 也不探测（清单侧失败如实报错，不被市场读数盖掉）。
        if (single is CheckResult.Available) {
            val totalMs = elapsedMs(checkStart)
            LOG.info(
                "check: gitee=${giteeMs}ms result=Available(${single.manifest.version}) " +
                    "shortCircuit=true probe=skipped total=${totalMs}ms",
            )
            return single
        }
        // T-UpdateCheckPerf #2：成功/合并路径此前零日志——给探针套一层计时，记下 probe ms 与结果
        var probeCalled = false
        var probeMs = -1L
        var probeRelease: MarketplaceUpdateProbe.Release? = null
        val timedProbe: () -> MarketplaceUpdateProbe.Release? = {
            probeCalled = true
            val probeStart = System.nanoTime()
            try {
                probe().also { probeRelease = it }
            } finally {
                probeMs = elapsedMs(probeStart)
            }
        }
        val merged = mergeWithMarketplace(single, currentVersion, policy, probeEnabled, timedProbe)
        val totalMs = elapsedMs(checkStart)
        val probeDesc = if (!probeCalled) {
            "skipped"
        } else {
            "called(${probeMs}ms, release=${probeRelease?.version ?: "null"})"
        }
        LOG.info(
            "check: gitee=${giteeMs}ms result=${describe(single)} probe=$probeDesc " +
                "merged=${describe(merged)} shortCircuit=false total=${totalMs}ms",
        )
        return merged
    }

    /** 耗时毫秒（T-UpdateCheckPerf #2 埋点用）：`nanoTime` 差值取整毫秒。 */
    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000

    /** 检查结果的一行摘要（T-UpdateCheckPerf #2 耗时日志用）。 */
    private fun describe(result: CheckResult): String = when (result) {
        is CheckResult.Available -> "Available(${result.manifest.version})"
        CheckResult.UpToDate -> "UpToDate"
        is CheckResult.Failure -> "Failure(${result.kind})"
    }

    /**
     * 双源合并（T-ChannelBridge T4，计划 §五 T4 + §十二 M3）：`policy = marketplace` 时取
     * `max(市场最高, 内测清单最高)`，市场胜出则返回**市场包地址**的 [CheckResult.Available]。
     *
     * T-UpdateCheckPerf #1：Gitee 优先——[check] 在调用本函数**之前**已对 [CheckResult.Available]
     * 短路（不探测市场），故本函数实际只会收到 `UpToDate` / `Failure`（`Available` 分支的 baseline
     * 逻辑保留作防御与「同版本 Gitee 胜」口径）。Gitee 有更新时永远以 Gitee 为准。
     *
     * 逐条对齐计划口径：
     * - **相等或市场更低 → 维持原结果**（`UpToDate` / 原 `Available`）——「同版本不打扰」是既有
     *   `check` 的语义，市场侧不得把它变成「有更新」；
     * - **`custom` 档只读内测清单，不查市场**（M3）：否则用户/企业选了「只走内测」也会被强行
     *   升到正式版，策略形同虚设。`normalize` 后的未知取值按 marketplace 处理——与
     *   [UpdateSourcePolicy.decide] 的「空白/未知 → Marketplace」完全同口径，不另立一套判定；
     * - **市场侧任何失败 → 完全退回今天的行为**：`probe` 返回 null 即原样返回 `single`，
     *   不新增失败态、不改 [FailureKind] 语义（验收 A6：市场 API 挂了，检查更新照旧只读 Gitee）；
     * - **清单侧失败（[CheckResult.Failure]）不合并**：Gitee 通道 404/断网时今天会如实报错，
     *   市场侧读数不该把「你的内测通道断了」这个事实盖掉。这是计划未覆盖的取舍，取最保守的一支
     *   （不改变任何既有用户可见行为）；若将来要「Gitee 挂了就用市场兜底」，改动点只在这一行。
     *
     * @param single 仅内测清单得出的结果
     * @param currentVersion 当前版本（`UpToDate` 分支的比较基线；此处必非空，见 [check] 前置校验）
     */
    private fun mergeWithMarketplace(
        single: CheckResult,
        currentVersion: String?,
        policy: () -> String,
        probeEnabled: () -> Boolean,
        probe: () -> MarketplaceUpdateProbe.Release?,
    ): CheckResult {
        if (single is CheckResult.Failure) return single
        if (UpdateSourcePolicy.normalize(policy()) == UpdateSourcePolicy.CUSTOM) return single
        // 开关判定在读设置失败时按「开」处理（附加读数的开关，取默认值比取环境相关值可预测）；
        // 真正的网络动作还有构建号那道闸——纯单测环境无应用 ⇒ 探针直接返回 null，不触网
        if (!runCatching { probeEnabled() }.getOrDefault(true)) return single
        val release = runCatching { probe() }.getOrNull() ?: return single
        val baseline = when (single) {
            is CheckResult.Available -> single.manifest.version
            else -> currentVersion
        }
        if (VersionComparator.compare(release.version, baseline) <= 0) return single
        LOG.info(
            "check: marketplace release ${release.version} (updateId=${release.updateId}) " +
                "beats manifest $baseline — offering marketplace package",
        )
        return CheckResult.Available(release.toManifest())
    }

    /**
     * 下载并安装：下载到临时目录 → zip 校验（存在/非空/可打开）→ sha256 比对（SEC-04）→
     * zip 有界守卫 → install seam → 无论成败清理临时下载文件（动态热替换或脚本调度均由
     * 安装层自行持久化/解压）。
     *
     * SEC-04 sha256 口径：清单声明了 `sha256`（64 位 hex）则下载完成后实算 zip 摘要比对，
     * 不匹配即拒装（面向用户可读的失败信息，不触 install）；清单未声明（null——旧清单/市场
     * 包）跳过校验并 WARN 留痕，行为与历史版本一致。
     *
     * @param indicator 进度（下载 fraction）；可 null。
     * @param download 下载 seam（默认 [UpdateApi.download]）。
     * @param install 安装 seam（默认 [DynamicInstallSupport.install]——动态热替换优先、
     *   脚本兜底；**单测不触达**，注入 fake 全分支覆盖）。
     */
    fun downloadAndInstall(        manifest: UpdateManifest,
        indicator: ProgressIndicator?,
        download: (String, Path) -> Unit = { url, target -> UpdateApi.download(url, target, indicator) },
        install: (Path) -> InstallResult = { DynamicInstallSupport.install(it) },
    ): InstallResult {
        val temp: File = try {
            FileUtil.createTempFile("mpvs-update-", ".zip", false)
        } catch (e: Exception) {
            return InstallResult.Failed(e.message ?: e.toString())
        }
        return try {
            LOG.info("downloadAndInstall: downloading ${manifest.downloadUrl}")
            download(manifest.downloadUrl, temp.toPath())
            LOG.info("downloadAndInstall: downloaded to $temp (${temp.length()} bytes)")
            if (!isValidZip(temp)) {
                InstallResult.Failed("download is not a valid plugin archive")
            } else {
                // SEC-04：清单声明了 sha256 才比对；缺失走 WARN 放行（旧清单/市场包兼容面）。
                // 摘要不匹配/摘要不可算 → 不触有界守卫与 install（拒装即终态，语义同守卫拒绝）
                when (val digest = verifySha256(temp.toPath(), manifest.sha256)) {
                    is DigestCheck.Mismatch -> {
                        LOG.warn("downloadAndInstall: sha256 mismatch — rejected (url=${manifest.downloadUrl})")
                        return InstallResult.Failed(
                            "更新包校验失败：下载内容与更新清单声明的 SHA-256 不一致，已拒绝安装",
                        )
                    }
                    is DigestCheck.Unavailable -> {
                        LOG.warn("downloadAndInstall: sha256 computation failed — rejected: ${digest.reason}")
                        return InstallResult.Failed(
                            "更新包校验失败：无法计算下载内容的 SHA-256（${digest.reason}），已拒绝安装",
                        )
                    }
                    is DigestCheck.Missing -> LOG.warn(
                        "downloadAndInstall: manifest declares no sha256 for version ${manifest.version} " +
                            "— integrity check skipped (url=${manifest.downloadUrl})",
                    )
                    is DigestCheck.Ok -> Unit
                }
                // SEC-10：清单声明了 signature 才验签；缺失走 WARN 放行（旧清单/市场包兼容面）。
                // 签名不符/不可验/内置公钥坏 → 拒装——这是来源真实性层，与 sha256 并存双保险；
                // 任一「声明了却对不上」都不触有界守卫与 install（拒装即终态，语义同 sha256）。
                when (val sig = verify(temp.toPath(), manifest.signature)) {
                    is SigCheck.Mismatch -> {
                        LOG.warn("downloadAndInstall: signature mismatch — rejected (url=${manifest.downloadUrl})")
                        return InstallResult.Failed(
                            "更新包签名校验失败：下载内容与更新清单声明的签名不一致，已拒绝安装",
                        )
                    }
                    is SigCheck.Unavailable -> {
                        LOG.warn("downloadAndInstall: signature verification failed — rejected: ${sig.reason}")
                        return InstallResult.Failed(
                            "更新包签名校验失败：无法完成签名校验（${sig.reason}），已拒绝安装",
                        )
                    }
                    is SigCheck.InvalidKey -> {
                        LOG.warn("downloadAndInstall: built-in public key invalid — rejected: ${sig.reason}")
                        return InstallResult.Failed(
                            "更新包签名校验失败：内置公钥无法解析（${sig.reason}），已拒绝安装",
                        )
                    }
                    is SigCheck.Missing -> LOG.warn(
                        "downloadAndInstall: manifest declares no signature for version ${manifest.version} " +
                            "— signature check skipped (url=${manifest.downloadUrl})",
                    )
                    is SigCheck.Ok -> Unit
                }
                // T-UpdateZipBounds（O-29）：有界守卫——条目数/单条目/总量三重上限 + 头谎报
                // 截断检测 + SEC-04 条目名安全（绝对路径/.. /反斜杠/盘符/保留名/尾随点空格），
                // 异常包（zip bomb/谎报头/zip-slip）拦在平台解压器之前（快失败不触平台安装）
                when (val guard = UpdateZipGuard.check(temp.toPath())) {
                    is UpdateZipGuard.GuardResult.Reject ->
                        InstallResult.Failed("update package rejected: ${guard.reason}")
                    UpdateZipGuard.GuardResult.Ok -> {
                        LOG.info("downloadAndInstall: zip valid, calling install")
                        install(temp.toPath())
                    }
                }
            }
        } catch (e: Exception) {
            // T-DevUpdateChannel：404/410 = 「包还没发布」，不是插件坏了。预览清单的 downloadUrl
            // 常指向尚未建仓的 Release 附件；旧口径把 HttpStatusException 原文塞进 Failed，
            // 用户看到一串 HTTP 文本。这里分流成 NotPublished（UI 给友好文案 + 发布页链接），
            // 其余异常（网络不通/非法 zip/安装失败）仍走 Failed，不扩散。
            val status = httpStatusOf(e)
            if (status == 404 || status == 410) {
                LOG.info("downloadAndInstall: package not published — url=${manifest.downloadUrl} status=$status")
                InstallResult.NotPublished(status)
            } else {
                LOG.warn("downloadAndInstall: failed — ${e.message}", e)
                InstallResult.Failed(e.message ?: e.toString())
            }
        } finally {
            FileUtil.delete(temp)
        }
    }

    /**
     * 安装本地包（T-LocalUpdateDir 计划 §3.4）：与下载链平级的入口，不改现有方法签名。
     *
     * 顺序刻意如此（计划 §3.4 步骤 1-6）：
     * 1. **归属、布局与兼容性复核（G1+G2+D-5）在复制之前**——先否掉「根本不该装」的包，
     *    不去碰用户目录里的可疑文件；**不复用扫描期缓存结论**（扫描到点击之间共享盘文件可能被换）；
     * 2. 复制到临时副本（之后的校验/安装只用副本，网络盘抖动/杀软占用不牵连安装过程）；
     * 3. 副本过 zip 有界守卫；
     * 4. install seam（[DynamicInstallSupport.install]——热生效优先、重启脚本兜底）；
     * 5. finally 删**临时副本**，用户目录里的源包一律不动（与 `downloadAndInstall` 删下载件的
     *    生命周期同源；直连源文件会让回退链的二次复制出现两处不一致）。
     *
     * @param verify 归属复核 seam（默认 [PluginPackageOwnership.verify]；测试注入）。
     * @param currentIdeBaseline 当前 IDE baseline 主版本 seam（D-5；默认读 [ApplicationInfo]，测试注入固定值）。
     * @param install 安装 seam（默认 [DynamicInstallSupport.install]；**单测不触达**，注入 fake 全分支覆盖）。
     */
    internal fun installFromLocal(
        pkg: LocalPackage,
        indicator: ProgressIndicator? = null,
        verify: (Path) -> Ownership = { PluginPackageOwnership.verify(it) },
        currentIdeBaseline: () -> Int? = {
            runCatching { ApplicationInfo.getInstance().build.baselineVersion }.getOrNull()
        },
        install: (Path) -> InstallResult = { DynamicInstallSupport.install(it) },
    ): InstallResult {
        // 1. 归属 + 布局（G1/G2）
        when (val ownership = verify(pkg.path)) {
            is Ownership.NotOurs -> {
                LOG.info("installFromLocal: not our package — ${ownership.reason}")
                return InstallResult.Failed("不是本插件的安装包，已拒绝: ${ownership.reason}")
            }
            is Ownership.Tainted -> {
                LOG.info("installFromLocal: tainted package — ${ownership.reason}")
                return InstallResult.Failed("安装包内含其他内容，已拒绝安装: ${ownership.reason}")
            }
            is Ownership.Ours -> Unit
        }
        // D-5 兼容性：包要求更高 IDE baseline ⇒ 阻止（共享盘里可能是给别的 IDE 打的包，装上即坏）
        val baseline = currentIdeBaseline()
        if (PluginPackageOwnership.isSinceBuildIncompatible(pkg.sinceBuildBaseline, baseline)) {
            LOG.info("installFromLocal: since-build ${pkg.sinceBuildBaseline} > current $baseline — rejected")
            return InstallResult.Failed(
                "该安装包要求 IDE 构建 ≥ ${pkg.sinceBuildBaseline}，当前为 $baseline；请改用与当前 IDE 匹配的包"
            )
        }
        // 2. 临时副本（源包不动）
        val temp: File = try {
            FileUtil.createTempFile("mpvs-local-", ".zip", false)
        } catch (e: Exception) {
            return InstallResult.Failed(e.message ?: e.toString())
        }
        return try {
            try {
                Files.copy(pkg.path, temp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (e: Exception) {
                LOG.info("installFromLocal: copy failed — ${e.message}")
                return InstallResult.Failed("无法读取本地安装包「${pkg.fileName}」: ${e.message ?: e.toString()}")
            }
            LOG.info("installFromLocal: copied ${pkg.path} -> $temp (${temp.length()} bytes)")
            // 3. 副本校验（防复制窗口内被替换的极小代价）
            if (!isValidZip(temp)) {
                InstallResult.Failed("本地安装包不是有效的插件压缩包: ${pkg.fileName}")
            } else {
                when (val guard = UpdateZipGuard.check(temp.toPath())) {
                    is UpdateZipGuard.GuardResult.Reject ->
                        InstallResult.Failed("本地安装包未通过安全校验: ${guard.reason}")
                    UpdateZipGuard.GuardResult.Ok -> {
                        LOG.info("installFromLocal: guards passed, calling install (source=${pkg.path})")
                        // 4. 安装（热生效 / 重启脚本，三态透传）
                        install(temp.toPath())
                    }
                }
            }
        } finally {
            FileUtil.delete(temp)
        }
    }

    /**
     * 挖异常链上的 HTTP 状态码（0 层 HttpStatusException + 被包一层的 IOException 都认）；
     * 非 HTTP 异常返回 null。深度设上限防自引用链。
     */
    private fun httpStatusOf(error: Throwable): Int? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            (current as? HttpRequests.HttpStatusException)?.let { return it.statusCode }
            current = current.cause
            depth++
        }
        return null
    }

    /** zip 校验：存在、非空、可被 ZipFile 打开（防下载中断/HTML 错误页落盘）。 */
    internal fun isValidZip(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() == 0L) return false
        ZipFile(file).use { true }
    }.getOrDefault(false)

    /**
     * 下载包摘要校验结论（SEC-04）。[Ok] = 声明了 sha256 且实算一致；[Mismatch] = 声明了
     * 但不一致（拒装）；[Unavailable] = 声明了但实算失败（拒装，宁可误拒不可漏放）；
     * [Missing] = 清单未声明（跳过校验并 WARN，兼容旧清单与市场包）。
     */
    internal sealed interface DigestCheck {
        data object Ok : DigestCheck
        data class Mismatch(val expected: String, val actual: String) : DigestCheck
        data class Unavailable(val reason: String) : DigestCheck
        data object Missing : DigestCheck
    }

    /**
     * 下载包 sha256 校验（SEC-04）：[file] 为下载完成的 zip，[expectedSha256] 为清单声明的
     * 摘要（null/空白 = 未声明）。比对前双端小写归一（发布口径恒小写 hex，这里对大写清单值
     * 容错）；声明值不是 64 位 hex 视为摘要格式坏 → [Mismatch]（安装期拒装，解析层不设卡）。
     * 实算走流式读取（更新包 10MB 级，一次性缓冲无必要）。
     */
    internal fun verifySha256(file: Path, expectedSha256: String?): DigestCheck {
        val expected = expectedSha256?.trim()?.takeIf { it.isNotEmpty() } ?: return DigestCheck.Missing
        val actual = runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.toFile().inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrElse {
            return DigestCheck.Unavailable(it.message ?: it.toString())
        }
        return if (actual == expected.lowercase()) {
            DigestCheck.Ok
        } else {
            DigestCheck.Mismatch(expected = expected, actual = actual)
        }
    }
}
