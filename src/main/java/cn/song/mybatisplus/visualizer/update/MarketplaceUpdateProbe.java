package cn.song.mybatisplus.visualizer.update;

import com.google.gson.Gson;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.util.io.HttpRequests;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Marketplace 正式版兜底探测（T-ChannelBridge T4 / 方案 C，计划 §五 T4）。
 *
 * <h2>为什么自研更新器还要问市场</h2>
 *
 * <p>自研更新器（{@link PluginUpdateRunner#check}）只认 Gitee 清单 {@code update/update.json}，那份清单是
 * **内测通道**——它推 {@code -beta.N}，正式版由 Marketplace 托管。于是「平台不推（节流/被关/来源被
 * 过滤）+ 用户点检查更新」这个组合下，我们自己也不知道市场有没有更高的正式版（计划 §三 R4）。
 * 本类补的就是这一条读数：问市场要「当前 IDE 装得上的最高正式版」。</p>
 *
 * <p>注意分工：来源记账恒写 Marketplace（{@link UpdateSourcePolicy}），正式版的**自动**更新由平台负责；
 * 本类只服务**自研入口**（设置页「检查更新」/启动静默检查），让它也能发现正式版。</p>
 *
 * <h2>取数口径（2026-12-09 实测，计划 §2.7 V5）</h2>
 *
 * <p>{@code GET https://plugins.jetbrains.com/api/plugins/33633/updates?size=20} 返回 JSON 数组，
 * 元素字段含 {@code id}（updateId）/ {@code version} / {@code since} / {@code until} / {@code channel} / {@code file} / {@code size}。
 * 实测 {@code 2026.12.9} 那条：{@code since=243.0}、{@code until} 空、{@code channel} 空；下载地址
 * {@code https://downloads.marketplace.jetbrains.com/files/33633/1234554/…-2026.12.9.zip} 可下载
 * 8,963,298 字节，包内 {@code plugin.xml} 的 id/version 与本插件一致、**顶层目录与自研包同构**
 * ——所以拿到地址后直接进既有 {@link UpdateZipGuard} + 安装链，无需改解压/校验逻辑。</p>
 *
 * <p>过滤三条件（缺一不可）：</p>
 * <ol>
 * 1. {@code channel} 为空 —— 非空是 JetBrains 的 eap/beta 通道（本插件不走平台 beta 通道，
 *    内测走自研 Gitee 清单，混进来会把用户拉到别人的通道语义里）；
 * 2. {@code since} ≤ 当前 IDE 构建号 —— 高于本机就是「这个包要求更新的 IDE」，装上即坏；
 * 3. {@code until} 为空或 ≥ 当前 IDE 构建号 —— 低于本机是「这个包只支持老 IDE」。
 * </ol>
 *
 * <p>构建号取法与仓库既有代码一致（{@code ApplicationInfo.build.baselineVersion}，见
 * {@link PluginUpdateRunner#installFromLocal} 的 D-5 兼容性门），比较粒度是**主构建号**
 * （{@code 243.0} / {@code 243.*} 一律取 {@code 243}；计划 §十一 P-3 记录的正是这个 {@code .0} 后缀口径）。</p>
 *
 * <h2>失败语义：一律 null，绝不抛、绝不记 error</h2>
 *
 * <p>这是计划 §五 T4 的硬要求（验收 A6）：市场侧超时/非 2xx/解析失败/构建号读不到 →
 * **静默降级为「只有 Gitee 清单」**，即今天的行为。理由是市场 API 是**附加**读数，
 * 它挂了不该让「检查更新」变红——Gitee 清单仍然可达，用户仍能收到内测版。
 * 故本类全程 try-catch 收口，失败只留一条 {@code LOG.info}（诊断「为什么没探到」用，不进告警面）。</p>
 *
 * <p>超时也要有界（{@link #CONNECT_TIMEOUT_MS} / {@link #READ_TIMEOUT_MS}）：检查更新跑在后台任务里，
 * 但用户可能连续点按钮；沿用 {@link UpdateApi} 的 15s/30s 会把一次点击拖成半分钟。</p>
 *
 * <h2>测试缝</h2>
 *
 * <p>{@link #probe(BaselineSupplier, Fetcher)} 的两个入参都可注入（构建号与 fetch 文本），单测不触网；默认实现分别是
 * {@link #currentIdeBaseline()} 与 {@link #fetchText}。</p>
 *
 * <p><b>踩过的坑（2026-12-09 实测，勿删）</b>：原以为「纯单测环境读不到构建号，探针自然返回 null」，
 * 实测不成立——测试 JVM 里 {@code ApplicationInfo} 是读得到构建号的，不注入假探针的既有用例真的打到了
 * {@code plugins.jetbrains.com}，市场 {@code 2026.12.9} 把 4 个「清单已最新」用例顶红。故 {@link #isEnabledBySettings()}
 * 另加一道「真实 IDE」闸（无应用 / {@code isUnitTestMode} 一律不探测），且既有单源用例显式注入
 * {@code probe = () -> null}（见 {@code PluginUpdateRunnerTest} 类头）。</p>
 */
public final class MarketplaceUpdateProbe {

    private static final Logger LOG = Logger.getInstance(MarketplaceUpdateProbe.class);

    private MarketplaceUpdateProbe() {
    }

    /**
     * Marketplace 数值插件 id（{@code plugins.jetbrains.com/plugin/33633-…} 的那个 33633）。
     *
     * <p>刻意单列常量而不是从 {@link UpdateSource#MARKETPLACE_URL} 里正则抠：后者是人读的展示 URL，
     * 改 slug 就会崩。两者同源由用例钉住（{@code MarketplaceUpdateProbeTest} 断言该 id 出现在
     * {@link UpdateSource#MARKETPLACE_URL} 中），防止两处漂移。</p>
     */
    public static final String PLUGIN_NUMERIC_ID = "33633";

    /** 更新元数据接口（{@code size=20}：一次取够近 20 个版本，正式版发布节奏远低于此）。 */
    public static final String UPDATES_URL =
        "https://plugins.jetbrains.com/api/plugins/" + PLUGIN_NUMERIC_ID + "/updates?size=20";

    /**
     * 包下载根（{@code downloads.marketplace.jetbrains.com/files/}）。
     *
     * <p><b>实测口径（2026-12-09 直连接口复核）</b>：响应里的 {@code file} 字段本身就是**相对 {@code /files/} 的路径**
     * ——{@code "file":"33633/1234554/…-2026.12.9.zip"}，即 {@code id} 与文件名都在里面。故地址 =
     * {@link #FILES_BASE} + {@code file}；计划 §2.7 V5 记录的
     * {@code …/files/33633/1234554/…zip} 与它逐字等价（同一串，只是拆开看像「插件 id/updateId/文件名」）。</p>
     */
    public static final String FILES_BASE = "https://downloads.marketplace.jetbrains.com/files";

    /** 连接超时：市场接口在境外，短超时换「不拖死检查更新」（失败只是降级，代价可控）。 */
    private static final int CONNECT_TIMEOUT_MS = 3_000;

    /** 读取超时（响应体是几十 KB 的 JSON）。 */
    private static final int READ_TIMEOUT_MS = 5_000;

    /** 当前 IDE 主构建号 seam（Kotlin {@code () -> Int?} 的 Java 对应）。 */
    public interface BaselineSupplier {
        @Nullable
        Integer get();
    }

    /** 取数 seam（Kotlin {@code (String) -> String?} 的 Java 对应）。 */
    public interface Fetcher {
        @Nullable
        String fetch(@NotNull String url);
    }

    /**
     * 探测结果（计划 §五 T4 要求的最小字段集）。
     *
     * @param version 市场版本号（{@code YYYY.M.D}，与自研清单同一套 {@link VersionComparator} 口径）
     * @param downloadUrl 市场包下载地址（{@code downloads.marketplace.jetbrains.com}）
     * @param updateId 平台更新条目 id（对账用：包内 {@code plugin.xml} 与页面元数据都按它索引）
     * @param since 条目声明的最低 IDE 构建（原文，如 {@code 243.0}）；null = 未声明
     * @param until 条目声明的最高 IDE 构建（原文）；null = 未声明（无上限）
     */
    public record Release(
        @NotNull String version,
        @NotNull String downloadUrl,
        long updateId,
        @Nullable String since,
        @Nullable String until
    ) {

        /**
         * 转成编排层通用的 {@link UpdateManifest}（{@code PluginUpdateRunner.CheckResult.Available} 的载荷）。
         *
         * <p>{@code changeNotes}/{@code publishDate} 留 null：市场这个接口不返回变更日志（页面上的 changelog 是
         * 另一个接口），而**编造文案比留空更糟**——设置页对 null 的既有渲染是 {@code —}，
         * 通知正文也已有空态分支（{@code StartupUpdateCheck} 的 {@code changeNotesHtml} 兜底）。
         * {@code sinceBuild} 用条目原文（已过兼容性过滤，不会再触发「要求更高 IDE」的警告）。</p>
         */
        @NotNull
        public UpdateManifest toManifest() {
            return new UpdateManifest(version, downloadUrl, null, null, since);
        }
    }

    /**
     * 探测「当前 IDE 装得上的最高市场正式版」。
     *
     * @param currentBuild 当前 IDE 主构建号 seam（默认 {@link #currentIdeBaseline()}；**读不到即返回 null**，
     *     不做任何猜测——判不了兼容性就不该推荐包）
     * @param fetch 取数 seam（入参 URL，返回响应体文本；null = 网络/HTTP 失败）。单测注入假实现不触网。
     * @return 最高可用版本；任何失败返回 null（见类 KDoc「失败语义」）
     */
    @Nullable
    public static Release probe(@NotNull BaselineSupplier currentBuild, @NotNull Fetcher fetch) {
        Integer baseline;
        try {
            baseline = currentBuild.get();
        } catch (Throwable e) {
            baseline = null;
        }
        if (baseline == null) {
            // 构建号读不到（无 IDE 构建信息 / 平台 API 变化）⇒ 无法判定 since/until 兼容性
            LOG.info("marketplace probe skipped: IDE build number unavailable");
            return null;
        }
        String json;
        try {
            json = fetch.fetch(UPDATES_URL);
        } catch (Throwable e) {
            json = null;
        }
        if (json == null || json.isBlank()) {
            LOG.info("marketplace probe: no response from " + UPDATES_URL);
            return null;
        }
        MarketEntry[] entries;
        try {
            entries = new Gson().fromJson(json, MarketEntry[].class);
        } catch (Throwable e) {
            entries = null;
        }
        if (entries == null) {
            LOG.info("marketplace probe: response is not a JSON array");
            return null;
        }
        MarketEntry best = null;
        for (MarketEntry entry : entries) {
            if (!isCompatibleWith(entry, baseline)) continue;
            // 版本比较一律委托 VersionComparator（= 平台 VersionComparatorUtil）：`-beta.N < 正式版`
            // 与数值段比较都按平台口径，自己写点分比较会重犯 T-VersionUtil 的倒挂缺陷
            if (best == null || VersionComparator.INSTANCE.compare(entry.version(), best.version()) > 0) {
                best = entry;
            }
        }
        if (best == null) {
            LOG.info("marketplace probe: no compatible release for IDE build " + baseline + " (of " + entries.length + ")");
            return null;
        }
        // isCompatibleWith 已保证三者非空；此处再判一次是为了不写强转断言（缺字段就是 null，静默降级）
        String version = best.version();
        if (version == null) return null;
        Long updateId = best.id();
        if (updateId == null) return null;
        return new Release(
            version,
            downloadUrlOf(best),
            updateId,
            blankToNull(best.since()),
            blankToNull(best.until())
        );
    }

    /** Kotlin 默认参数等价重载（生产入口）。 */
    @Nullable
    public static Release probe() {
        return probe(MarketplaceUpdateProbe::currentIdeBaseline, MarketplaceUpdateProbe::fetchText);
    }

    /**
     * 单条元数据是否可用（{@link #probe} 的过滤条件，抽成函数便于表驱动自证）。
     *
     * <p>字段侧：{@code version}/{@code id}/{@code file} 三者缺一不可——它们是构造下载地址与对账的最小集，缺了只能丢弃
     * （不知道下什么，也不知道下的是哪一条）；{@code channel} 非空一律丢（见类 KDoc 第 1 条）。
     * 兼容性侧：{@code since}/{@code until} 见 {@link #sinceAllows} / {@link #untilAllows}。</p>
     */
    static boolean isCompatibleWith(@Nullable MarketEntry entry, int baseline) {
        if (entry == null) return false;
        if (isNullOrBlank(entry.version()) || entry.id() == null || isNullOrBlank(entry.file())) return false;
        if (!isNullOrBlank(entry.channel())) return false;
        return sinceAllows(entry.since(), baseline) && untilAllows(entry.until(), baseline);
    }

    /** {@code since} 是否放行：空=不限制；非空必须能解析出主构建号且 ≤ 本机（解析不出按不放行，保守）。 */
    static boolean sinceAllows(@Nullable String since, int baseline) {
        String text = since == null ? null : since.trim();
        if (text == null || text.isEmpty()) return true;
        Integer required = baselineOf(text);
        if (required == null) return false;
        return required <= baseline;
    }

    /** {@code until} 是否放行：空=无上限；非空必须能解析出主构建号且 ≥ 本机（解析不出按不放行，保守）。 */
    static boolean untilAllows(@Nullable String until, int baseline) {
        String text = until == null ? null : until.trim();
        if (text == null || text.isEmpty()) return true;
        Integer limit = baselineOf(text);
        if (limit == null) return false;
        return limit >= baseline;
    }

    /**
     * 构建号原文 → 主构建号：{@code 243.0} / {@code 243.*} / {@code 243.12345.7} 都取 {@code 243}。
     *
     * <p>与计划 §十一 P-3 的对照口径一致（市场 {@code since=243.0} vs 包内 {@code since-build="243"}）。</p>
     */
    @Nullable
    static Integer baselineOf(@Nullable String build) {
        if (build == null) return null;
        String trimmed = build.trim();
        int dot = trimmed.indexOf('.');
        String head = dot >= 0 ? trimmed.substring(0, dot) : trimmed;
        if (head.isEmpty()) return null;
        try {
            return Integer.parseInt(head);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 探测开关（系统属性 {@code mpvs.update.probe}，默认开；企业内网可关）**并且**只在真实 IDE 里成立。
     *
     * <p>为什么是系统属性而不是设置项：它和 {@code mpvs.update.source} 服务同一类部署场景，那个已经是属性了；
     * 给用户再加一个 checkbox，等于用两套机制表达同一件事（计划 §十二 M8 同一口径）。</p>
     *
     * <h2>为什么还要一道「真实 IDE」闸</h2>
     *
     * <p>2026-12-09 实施本单时实测：纯单测 JVM 里 {@code ApplicationInfo} 是**读得到**构建号的，于是不注入
     * 假探针的既有用例真的去打了 {@code plugins.jetbrains.com}，市场当时是 {@code 2026.12.9} ⇒ 4 个「清单已最新」
     * 类用例直接变红。这类红与本机能不能上网、市场当前发到哪一版绑在一起，是纯粹的读数污染
     * （CI 离线时绿、联网时红，最坏的形态）。</p>
     *
     * <p>所以默认探针在**无平台应用**或**平台测试模式**下一律不探测：真实 IDE 里
     * {@code getApplication() != null} 且 {@code isUnitTestMode == false}，行为不变；测试里恒为「不探测」，
     * 与既有 {@code SafeBrowser} 的 fail-safe 守卫同口径（无 Application 环境恒短路）。
     * 需要走合并逻辑的用例自己注入 {@code probe} / {@code probeEnabled}（{@link PluginUpdateRunner#check} 的 seam）。</p>
     */
    static boolean isEnabledBySettings() {
        if (!isRealIde()) return false;
        try {
            return UpdateSourcePolicy.probeEnabled();
        } catch (Throwable e) {
            return true;
        }
    }

    /**
     * 是否真实 IDE（非平台测试模式且有应用实例）。
     *
     * <p>读应用失败按 {@code false} 收口：探测是**附加**读数，宁可少探一次，也不要在不确定的环境里发请求。</p>
     */
    static boolean isRealIde() {
        try {
            com.intellij.openapi.application.Application application =
                com.intellij.openapi.application.ApplicationManager.getApplication();
            return application != null && !application.isUnitTestMode();
        } catch (Throwable e) {
            return false;
        }
    }

    /** 当前 IDE 主构建号（与仓库既有 D-5 兼容性门同一取法）；读不到返回 null，不抛。 */
    @Nullable
    static Integer currentIdeBaseline() {
        try {
            return ApplicationInfo.getInstance().getBuild().getBaselineVersion();
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 下载地址拼装：{@code file} 已是相对 {@code /files/} 的完整路径（实测 {@code 33633/1234554/…zip}），直接拼。
     *
     * <p>兜底分支只防「某天接口只给文件名」这一种形态（此时用插件 id + updateId 补路径），
     * 两种形态拼出的地址都指向真实对象，不会拼出一条 404 的假地址。</p>
     */
    @NotNull
    static String downloadUrlOf(@NotNull MarketEntry entry) {
        String raw = entry.file() == null ? "" : entry.file().trim();
        String path = raw.startsWith("/") ? raw.substring(1) : raw;
        if (path.contains("/")) {
            return FILES_BASE + "/" + path;
        }
        return FILES_BASE + "/" + PLUGIN_NUMERIC_ID + "/" + entry.id() + "/" + path;
    }

    /**
     * 真实取数：平台内置 {@link HttpRequests}（尊重 IDE 代理设置），零第三方依赖，超时有界。
     * 任何失败（超时/非 2xx/连接异常）返回 null——**不记 error/warn**（计划 §五 T4 失败语义）。
     */
    @Nullable
    private static String fetchText(@NotNull String url) {
        try {
            return HttpRequests.request(url)
                .connectTimeout(CONNECT_TIMEOUT_MS)
                .readTimeout(READ_TIMEOUT_MS)
                .productNameAsUserAgent()
                .throwStatusCodeException(true)
                .readString(null);
        } catch (Throwable e) {
            return null;
        }
    }

    @Nullable
    private static String blankToNull(@Nullable String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static boolean isNullOrBlank(@Nullable String s) {
        return s == null || s.isBlank();
    }

    /**
     * 市场接口的单条更新元数据（**只声明本类用得到的字段**；Gson 按字段名映射，缺字段留 null）。
     *
     * <p>全部可空是刻意的：Gson 走 Unsafe 构造、不执行 Kotlin 默认值，声明成非空只会在缺字段时
     * 变成「看起来非空实则 null」的定时炸弹。过滤在 {@link #isCompatibleWith} 里显式判空。</p>
     */
    record MarketEntry(
        /** 平台更新条目 id（下载地址的第二段）。 */
        @Nullable Long id,
        /** 版本号原文。 */
        @Nullable String version,
        /** 最低 IDE 构建（如 {@code 243.0}）。 */
        @Nullable String since,
        /** 最高 IDE 构建（如 {@code 251.*}）；空 = 无上限。 */
        @Nullable String until,
        /** 通道：空 = 默认通道；非空（eap/beta）不参与本插件更新。 */
        @Nullable String channel,
        /** 包文件名（下载地址的第三段，含 {@code .zip}）。 */
        @Nullable String file
    ) {
    }
}
