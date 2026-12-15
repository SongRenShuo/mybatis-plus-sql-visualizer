package cn.song.mybatisplus.visualizer.update

import com.google.gson.Gson
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.diagnostic.Logger
import com.intellij.util.io.HttpRequests

/**
 * Marketplace 正式版兜底探测（T-ChannelBridge T4 / 方案 C，计划 §五 T4）。
 *
 * ## 为什么自研更新器还要问市场
 *
 * 自研更新器（[PluginUpdateRunner.check]）只认 Gitee 清单 `update/update.json`，那份清单是
 * **内测通道**——它推 `-beta.N`，正式版由 Marketplace 托管。于是「平台不推（节流/被关/来源被
 * 过滤）+ 用户点检查更新」这个组合下，我们自己也不知道市场有没有更高的正式版（计划 §三 R4）。
 * 本类补的就是这一条读数：问市场要「当前 IDE 装得上的最高正式版」。
 *
 * 注意分工：来源记账恒写 Marketplace（[UpdateSourcePolicy]），正式版的**自动**更新由平台负责；
 * 本类只服务**自研入口**（设置页「检查更新」/启动静默检查），让它也能发现正式版。
 *
 * ## 取数口径（2026-12-09 实测，计划 §2.7 V5）
 *
 * `GET https://plugins.jetbrains.com/api/plugins/33633/updates?size=20` 返回 JSON 数组，
 * 元素字段含 `id`（updateId）/ `version` / `since` / `until` / `channel` / `file` / `size`。
 * 实测 `2026.12.9` 那条：`since=243.0`、`until` 空、`channel` 空；下载地址
 * `https://downloads.marketplace.jetbrains.com/files/33633/1234554/…-2026.12.9.zip` 可下载
 * 8,963,298 字节，包内 `plugin.xml` 的 id/version 与本插件一致、**顶层目录与自研包同构**
 * ——所以拿到地址后直接进既有 [UpdateZipGuard] + 安装链，无需改解压/校验逻辑。
 *
 * 过滤三条件（缺一不可）：
 * 1. `channel` 为空 —— 非空是 JetBrains 的 eap/beta 通道（本插件不走平台 beta 通道，
 *    内测走自研 Gitee 清单，混进来会把用户拉到别人的通道语义里）；
 * 2. `since` ≤ 当前 IDE 构建号 —— 高于本机就是「这个包要求更新的 IDE」，装上即坏；
 * 3. `until` 为空或 ≥ 当前 IDE 构建号 —— 低于本机是「这个包只支持老 IDE」。
 *
 * 构建号取法与仓库既有代码一致（`ApplicationInfo.build.baselineVersion`，见
 * [PluginUpdateRunner.installFromLocal] 的 D-5 兼容性门），比较粒度是**主构建号**
 *（`243.0` / `243.*` 一律取 `243`；计划 §十一 P-3 记录的正是这个 `.0` 后缀口径）。
 *
 * ## 失败语义：一律 null，绝不抛、绝不记 error
 *
 * 这是计划 §五 T4 的硬要求（验收 A6）：市场侧超时/非 2xx/解析失败/构建号读不到 →
 * **静默降级为「只有 Gitee 清单」**，即今天的行为。理由是市场 API 是**附加**读数，
 * 它挂了不该让「检查更新」变红——Gitee 清单仍然可达，用户仍能收到内测版。
 * 故本类全程 `runCatching`，失败只留一条 `LOG.info`（诊断「为什么没探到」用，不进告警面）。
 *
 * 超时也要有界（[CONNECT_TIMEOUT_MS] / [READ_TIMEOUT_MS]）：检查更新跑在后台任务里，
 * 但用户可能连续点按钮；沿用 [UpdateApi] 的 15s/30s 会把一次点击拖成半分钟。
 *
 * ## 测试缝
 *
 * [probe] 的两个入参都可注入（构建号与 fetch 文本），单测不触网；默认实现分别是
 * [currentIdeBaseline] 与 [fetchText]。
 *
 * **踩过的坑（2026-12-09 实测，勿删）**：原以为「纯单测环境读不到构建号，探针自然返回 null」，
 * 实测不成立——测试 JVM 里 `ApplicationInfo` 是读得到构建号的，不注入假探针的既有用例真的打到了
 * `plugins.jetbrains.com`，市场 `2026.12.9` 把 4 个「清单已最新」用例顶红。故 [isEnabledBySettings]
 * 另加一道「真实 IDE」闸（无应用 / `isUnitTestMode` 一律不探测），且既有单源用例显式注入
 * `probe = { null }`（见 `PluginUpdateRunnerTest` 类头）。
 */
object MarketplaceUpdateProbe {

    private val LOG = Logger.getInstance(MarketplaceUpdateProbe::class.java)

    /**
     * Marketplace 数值插件 id（`plugins.jetbrains.com/plugin/33633-…` 的那个 33633）。
     *
     * 刻意单列常量而不是从 [UpdateSource.MARKETPLACE_URL] 里正则抠：后者是人读的展示 URL，
     * 改 slug 就会崩。两者同源由用例钉住（`MarketplaceUpdateProbeTest` 断言该 id 出现在
     * [UpdateSource.MARKETPLACE_URL] 中），防止两处漂移。
     */
    const val PLUGIN_NUMERIC_ID = "33633"

    /** 更新元数据接口（`size=20`：一次取够近 20 个版本，正式版发布节奏远低于此）。 */
    const val UPDATES_URL = "https://plugins.jetbrains.com/api/plugins/$PLUGIN_NUMERIC_ID/updates?size=20"

    /**
     * 包下载根（`downloads.marketplace.jetbrains.com/files/`）。
     *
     * **实测口径（2026-12-09 直连接口复核）**：响应里的 `file` 字段本身就是**相对 `/files/` 的路径**
     * ——`"file":"33633/1234554/…-2026.12.9.zip"`，即 `id` 与文件名都在里面。故地址 =
     * [FILES_BASE] + `file`；计划 §2.7 V5 记录的
     * `…/files/33633/1234554/…zip` 与它逐字等价（同一串，只是拆开看像「插件 id/updateId/文件名」）。
     */
    const val FILES_BASE = "https://downloads.marketplace.jetbrains.com/files"

    /**
     * 市场下载网关（`plugins.jetbrains.com/plugin/download`）——[downloadUrlOf] 的**首选**形态。
     *
     * ## 为什么不用裸 CDN 直链（2026-12-15 实验背景，勿删）
     *
     * 2026-12-15 实测（8 次完整下载 + 5 分钟观察）：裸 CDN 直链
     * （[FILES_BASE]/…，即接口 `file` 字段拼出的地址）**不计入 Marketplace 下载量**——
     * 统计口径在市场侧网关，不在 CDN。而市场网页「Download」按钮走的是网关 URL：
     *
     * ```
     * plugin/download?plugin=<数值 id>&updateId=<条目 id>
     * ```
     *
     * 它 302 到 CDN 且带 `updateId` / `pluginId` / `family=INTELLIJ` 全套参数——这是**最可能
     * 被市场统计记账**的入口（同样不保证：网关可能也不计数、统计或有聚合延迟）。
     *
     * ## 取舍：与裸 CDN 相比无任何损失
     *
     * 即便网关也不计数，本次改动的损失面为零：**同一包**（网关只是 302 到同一条 CDN 地址），
     * **同一重定向链**（[UpdateApi.download] 的 `HttpRequests` 默认跟随 redirect，Gitee
     * Release 附件跳 CDN 已实证），下载端行为不变。赌的是「记账概率从 0 变非 0」。
     *
     * @see downloadUrlOf
     */
    const val DOWNLOAD_GATEWAY_URL = "https://plugins.jetbrains.com/plugin/download"

    /** 连接超时：市场接口在境外，短超时换「不拖死检查更新」（失败只是降级，代价可控）。 */
    private const val CONNECT_TIMEOUT_MS = 3_000

    /** 读取超时（响应体是几十 KB 的 JSON）。 */
    private const val READ_TIMEOUT_MS = 5_000

    /**
     * 探测结果（计划 §五 T4 要求的最小字段集）。
     *
     * @param version 市场版本号（`YYYY.M.D`，与自研清单同一套 [VersionComparator] 口径）
     * @param downloadUrl 市场包下载地址（首选 [DOWNLOAD_GATEWAY_URL] 网关形态，302 到
     *   `downloads.marketplace.jetbrains.com` 的包；`id` 缺失时回落 [FILES_BASE] 直链）
     * @param updateId 平台更新条目 id（对账用：包内 `plugin.xml` 与页面元数据都按它索引）
     * @param since 条目声明的最低 IDE 构建（原文，如 `243.0`）；null = 未声明
     * @param until 条目声明的最高 IDE 构建（原文）；null = 未声明（无上限）
     */
    data class Release(
        val version: String,
        val downloadUrl: String,
        val updateId: Long,
        val since: String?,
        val until: String?,
    ) {
        /**
         * 转成编排层通用的 [UpdateManifest]（[PluginUpdateRunner.CheckResult.Available] 的载荷）。
         *
         * `changeNotes`/`publishDate` 留 null：市场这个接口不返回变更日志（页面上的 changelog 是
         * 另一个接口），而**编造文案比留空更糟**——设置页对 null 的既有渲染是 `—`，
         * 通知正文也已有空态分支（[StartupUpdateCheck] 的 `changeNotesHtml` 兜底）。
         * `sinceBuild` 用条目原文（已过兼容性过滤，不会再触发「要求更高 IDE」的警告）。
         * `source` 置 MARKETPLACE：市场胜出时用户装的就是 downloads.marketplace.jetbrains.com
         * 的包，通知/设置页的「通道」文案据此分流（此前一律标「Gitee 通道」，文案失真）。
         */
        fun toManifest(): UpdateManifest = UpdateManifest(
            version = version,
            downloadUrl = downloadUrl,
            changeNotes = null,
            publishDate = null,
            sinceBuild = since,
            source = ManifestSource.MARKETPLACE,
        )
    }

    /**
     * 探测「当前 IDE 装得上的最高市场正式版」。
     *
     * @param currentBuild 当前 IDE 主构建号 seam（默认 [currentIdeBaseline]；**读不到即返回 null**，
     *   不做任何猜测——判不了兼容性就不该推荐包）
     * @param fetch 取数 seam（入参 URL，返回响应体文本；null = 网络/HTTP 失败）。单测注入假实现不触网。
     * @return 最高可用版本；任何失败返回 null（见类 KDoc「失败语义」）
     */
    fun probe(
        currentBuild: () -> Int? = { currentIdeBaseline() },
        fetch: (String) -> String? = { fetchText(it) },
    ): Release? {
        val baseline = runCatching { currentBuild() }.getOrNull()
        if (baseline == null) {
            // 构建号读不到（无 IDE 构建信息 / 平台 API 变化）⇒ 无法判定 since/until 兼容性
            LOG.info("marketplace probe skipped: IDE build number unavailable")
            return null
        }
        val json = runCatching { fetch(UPDATES_URL) }.getOrNull()
        if (json.isNullOrBlank()) {
            LOG.info("marketplace probe: no response from $UPDATES_URL")
            return null
        }
        val entries = runCatching { Gson().fromJson(json, Array<MarketEntry>::class.java) }.getOrNull()
        if (entries == null) {
            LOG.info("marketplace probe: response is not a JSON array")
            return null
        }
        val best = entries
            .filter { it.isCompatibleWith(baseline) }
            // 版本比较一律委托 [VersionComparator]（= 平台 VersionComparatorUtil）：`-beta.N < 正式版`
            // 与数值段比较都按平台口径，自己写点分比较会重犯 T-VersionUtil 的倒挂缺陷
            .maxWithOrNull(Comparator { a, b -> VersionComparator.compare(a.version, b.version) })
        if (best == null) {
            LOG.info("marketplace probe: no compatible release for IDE build $baseline (of ${entries.size})")
            return null
        }
        // isCompatibleWith 已保证三者非空；此处再判一次是为了不写 `!!`（缺字段就是 null，静默降级）
        val version = best.version ?: return null
        val updateId = best.id ?: return null
        return Release(
            version = version,
            downloadUrl = downloadUrlOf(best),
            updateId = updateId,
            since = best.since?.takeIf { it.isNotBlank() },
            until = best.until?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * 单条元数据是否可用（[probe] 的过滤条件，抽成函数便于表驱动自证）。
     *
     * 字段侧：`version`/`id`/`file` 三者缺一不可——它们是构造下载地址与对账的最小集，缺了只能丢弃
     * （不知道下什么，也不知道下的是哪一条）；`channel` 非空一律丢（见类 KDoc 第 1 条）。
     * 兼容性侧：`since`/`until` 见 [sinceAllows] / [untilAllows]。
     */
    internal fun MarketEntry.isCompatibleWith(baseline: Int): Boolean {
        if (version.isNullOrBlank() || id == null || file.isNullOrBlank()) return false
        if (!channel.isNullOrBlank()) return false
        return sinceAllows(since, baseline) && untilAllows(until, baseline)
    }

    /** `since` 是否放行：空=不限制；非空必须能解析出主构建号且 ≤ 本机（解析不出按不放行，保守）。 */
    internal fun sinceAllows(since: String?, baseline: Int): Boolean {
        val text = since?.trim()
        if (text.isNullOrEmpty()) return true
        val required = baselineOf(text) ?: return false
        return required <= baseline
    }

    /** `until` 是否放行：空=无上限；非空必须能解析出主构建号且 ≥ 本机（解析不出按不放行，保守）。 */
    internal fun untilAllows(until: String?, baseline: Int): Boolean {
        val text = until?.trim()
        if (text.isNullOrEmpty()) return true
        val limit = baselineOf(text) ?: return false
        return limit >= baseline
    }

    /**
     * 构建号原文 → 主构建号：`243.0` / `243.*` / `243.12345.7` 都取 `243`。
     *
     * 与计划 §十一 P-3 的对照口径一致（市场 `since=243.0` vs 包内 `since-build="243"`）。
     */
    internal fun baselineOf(build: String?): Int? =
        build?.trim()?.substringBefore('.')?.takeIf { it.isNotEmpty() }?.toIntOrNull()

    /**
     * 探测开关（系统属性 `mpvs.update.probe`，默认开；企业内网可关）**并且**只在真实 IDE 里成立。
     *
     * 为什么是系统属性而不是设置项：它和 `mpvs.update.source` 服务同一类部署场景，那个已经是属性了；
     * 给用户再加一个 checkbox，等于用两套机制表达同一件事（计划 §十二 M8 同一口径）。
     *
     * ## 为什么还要一道「真实 IDE」闸
     *
     * 2026-12-09 实施本单时实测：纯单测 JVM 里 `ApplicationInfo` 是**读得到**构建号的，于是不注入
     * 假探针的既有用例真的去打了 `plugins.jetbrains.com`，市场当时是 `2026.12.9` ⇒ 4 个「清单已最新」
     * 类用例直接变红。这类红与本机能不能上网、市场当前发到哪一版绑在一起，是纯粹的读数污染
     *（CI 离线时绿、联网时红，最坏的形态）。
     *
     * 所以默认探针在**无平台应用**或**平台测试模式**下一律不探测：真实 IDE 里
     * `getApplication() != null` 且 `isUnitTestMode == false`，行为不变；测试里恒为「不探测」，
     * 与既有 `SafeBrowser` 的 fail-safe 守卫同口径（无 Application 环境恒短路）。
     * 需要走合并逻辑的用例自己注入 `probe` / `probeEnabled`（[PluginUpdateRunner.check] 的 seam）。
     */
    internal fun isEnabledBySettings(): Boolean {
        if (!isRealIde()) return false
        return runCatching { UpdateSourcePolicy.probeEnabled() }.getOrDefault(true)
    }

    /**
     * 是否真实 IDE（非平台测试模式且有应用实例）。
     *
     * 读应用失败按 `false` 收口：探测是**附加**读数，宁可少探一次，也不要在不确定的环境里发请求。
     */
    internal fun isRealIde(): Boolean =
        runCatching { com.intellij.openapi.application.ApplicationManager.getApplication()?.isUnitTestMode == false }
            .getOrDefault(false)

    /** 当前 IDE 主构建号（与仓库既有 D-5 兼容性门同一取法）；读不到返回 null，不抛。 */
    internal fun currentIdeBaseline(): Int? =
        runCatching { ApplicationInfo.getInstance().build.baselineVersion }.getOrNull()

    /**
     * 下载地址拼装：**首选网关 URL**（[DOWNLOAD_GATEWAY_URL]，市场网页 Download 按钮同款
     * 入口，取数口径见该常量 KDoc）；`entry.id` 拿不到时回落 [FILES_BASE] 直链拼法。
     *
     * 兜底分支只防「某天接口只给文件名」这一种形态（此时用插件 id + updateId 补路径），
     * 两种形态拼出的地址都指向真实对象，不会拼出一条 404 的假地址。
     */
    internal fun downloadUrlOf(entry: MarketEntry): String {
        val id = entry.id
        if (id != null) return "$DOWNLOAD_GATEWAY_URL?plugin=$PLUGIN_NUMERIC_ID&updateId=$id"
        val path = entry.file.orEmpty().trim().trimStart('/')
        return if (path.contains('/')) "$FILES_BASE/$path" else "$FILES_BASE/$PLUGIN_NUMERIC_ID/${entry.id}/$path"
    }

    /**
     * 真实取数：平台内置 [HttpRequests]（尊重 IDE 代理设置），零第三方依赖，超时有界。
     * 任何失败（超时/非 2xx/连接异常）返回 null——**不记 error/warn**（计划 §五 T4 失败语义）。
     */
    private fun fetchText(url: String): String? = runCatching {
        HttpRequests.request(url)
            .connectTimeout(CONNECT_TIMEOUT_MS)
            .readTimeout(READ_TIMEOUT_MS)
            .productNameAsUserAgent()
            .throwStatusCodeException(true)
            .readString(null)
    }.getOrNull()

    /**
     * 市场接口的单条更新元数据（**只声明本类用得到的字段**；Gson 按字段名映射，缺字段留 null）。
     *
     * 全部可空是刻意的：Gson 走 Unsafe 构造、不执行 Kotlin 默认值，声明成非空只会在缺字段时
     * 变成「看起来非空实则 null」的定时炸弹。过滤在 [isCompatibleWith] 里显式判空。
     */
    internal data class MarketEntry(
        /** 平台更新条目 id（下载地址的第二段）。 */
        val id: Long? = null,
        /** 版本号原文。 */
        val version: String? = null,
        /** 最低 IDE 构建（如 `243.0`）。 */
        val since: String? = null,
        /** 最高 IDE 构建（如 `251.*`）；空 = 无上限。 */
        val until: String? = null,
        /** 通道：空 = 默认通道；非空（eap/beta）不参与本插件更新。 */
        val channel: String? = null,
        /** 包文件名（下载地址的第三段，含 `.zip`）。 */
        val file: String? = null,
    )
}
