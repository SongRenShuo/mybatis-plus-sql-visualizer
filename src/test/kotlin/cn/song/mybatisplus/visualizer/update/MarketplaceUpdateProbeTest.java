package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 市场正式版兜底探测 + 双源合并用例（T-ChannelBridge T4 / 方案 C，计划 §五 T4、§七 Rv3）。
 *
 * <p>覆盖四组：</p>
 * <ol>
 *   <li><b>探测表</b>（MarketplaceUpdateProbe.probe）：通道过滤、{@code since}/{@code until} 与当前
 *       构建号的兼容性过滤、取版本最高一条、下载地址拼装——<b>一行 JSON 里同时放六种该被丢掉的条目</b>，
 *       让「过滤条件少写一条」必然红（分开放会让漏判的条目刚好不在场，形成空绿）；</li>
 *   <li><b>失败一律 null</b>（计划验收 A6）：不可达/非 2xx/非数组 JSON/构建号读不到 → null，且
 *       <b>构建号读不到时连请求都不发</b>；</li>
 *   <li><b>双源合并表</b>（PluginUpdateRunner.check + 市场读数）：市场更高（清单最新时）/ <b>Gitee 优先
 *       短路</b>（清单已 Available ⇒ 不探测市场、以 Gitee 为准，T-UpdateCheckPerf #1）/ 相等 / 市场更低 /
 *       市场不可达——这是反向验证 Rv3 的<b>唯一红线</b>（把合并结果恒丢弃应恰红这一条）；</li>
 *   <li><b>probe 关闭与 custom 策略一次请求都不发</b>（计划 §十二 M3）：{@code custom} 档若还去问市场，
 *       「用户/企业选了只走内测」这条语义就形同虚设。</li>
 * </ol>
 *
 * <p>全部注入 seam，<b>不触网、不启平台应用</b>：{@code fetch}/{@code currentBuild} 直接喂假数据；
 * PluginUpdateRunner.check 的默认探针在无平台应用时读不到构建号 → 直接返回 null（见
 * MarketplaceUpdateProbe 类注释），所以既有 PluginUpdateRunnerTest 用例不必逐个注入。</p>
 */
public class MarketplaceUpdateProbeTest {

    // ------------------------------------------------------------------
    // 1. 探测表
    // ------------------------------------------------------------------

    @Test
    public void 探测表_通道与构建号过滤后取版本最高() {
        // 本机主构建号固定 243（与计划 §2.7 V5 实测的 since=243.0 同档）；
        // file 一律按接口真实形态给（相对 /files/ 的完整路径，2026-12-09 直连复核）
        String json = """
            [
              {"id":111,"version":"2026.11.1","since":"243.0","until":"","channel":"","file":"33633/111/mpvs-2026.11.1.zip"},
              {"id":222,"version":"2026.12.9","since":"243.0","until":"","channel":"","file":"33633/222/mpvs-2026.12.9.zip"},
              {"id":333,"version":"2027.1.1","since":"251.0","until":"","channel":"","file":"33633/333/mpvs-2027.1.1.zip"},
              {"id":444,"version":"2027.2.1","since":"243.0","until":"231.*","channel":"","file":"33633/444/mpvs-2027.2.1.zip"},
              {"id":555,"version":"2027.3.1","since":"243.0","until":"","channel":"eap","file":"33633/555/mpvs-2027.3.1.zip"},
              {"id":666,"version":"2027.4.1","since":"243.0","until":"","channel":"","file":null},
              {"id":777,"version":"2026.10.1","since":"243.0","until":"243.*","channel":null,"file":"33633/777/mpvs-2026.10.1.zip"}
            ]
            """;

        MarketplaceUpdateProbe.Release release = MarketplaceUpdateProbe.probe(() -> 243, url -> json);

        // 333（since 高于本机）、444（until 低于本机）、555（非默认通道）、666（缺 file）全被丢掉；
        // 777 的 until=243.* 与本机相等必须**放行**（计划口径：until ≥ 当前构建号即可）；
        // 剩下 111/222/777 里取版本最高 → 222
        assertEquals(
            new MarketplaceUpdateProbe.Release(
                "2026.12.9",
                marketUrl("2026.12.9", 222L),
                222L,
                "243.0",
                null),
            release);
    }

    @Test
    public void 下载地址拼装_网关优先且id缺失回落直链() {
        // 常规形态（id + 相对路径齐全）⇒ 网关 URL：市场网页 Download 按钮同款入口，
        // 参数口径 plugin=<数值 id>（33633）&updateId=<条目 id>（2026-12-15 实验，见
        // DOWNLOAD_GATEWAY_URL KDoc；裸 CDN 直链不计下载量，网关是最可能记账的入口）
        assertEquals(
            "https://plugins.jetbrains.com/plugin/download?plugin=33633&updateId=1234554",
            MarketplaceUpdateProbe.downloadUrlOf(new MarketplaceUpdateProbe.MarketEntry(
                1234554L,
                null, null, null, null,
                "33633/1234554/mybatis-plus-sql-visualizer-2026.12.9.zip")));

        // id 缺失 ⇒ 回落 FILES_BASE 直链（保留原逻辑做兜底，别删——两形态都指向真实对象）
        assertEquals(
            "https://downloads.marketplace.jetbrains.com/files/33633/1234554/mybatis-plus-sql-visualizer-2026.12.9.zip",
            MarketplaceUpdateProbe.downloadUrlOf(new MarketplaceUpdateProbe.MarketEntry(
                null,
                null, null, null, null,
                "33633/1234554/mybatis-plus-sql-visualizer-2026.12.9.zip")));

        // 回落直链的兜底形态一并钉住：只给文件名 → 用插件 id 补路径（id 为 null 时该形态
        // 拼不出 updateId 段，只能靠这条断言防「兜底被顺手删掉」）
        assertEquals(
            "https://downloads.marketplace.jetbrains.com/files/33633/null/mpvs-2026.12.9.zip",
            MarketplaceUpdateProbe.downloadUrlOf(new MarketplaceUpdateProbe.MarketEntry(
                null,
                null, null, null, null,
                "mpvs-2026.12.9.zip")));
    }

    @Test
    public void 构建号解析_点分段一律取主构建号() {
        // 计划 §十一 P-3 的对照口径：市场 since=243.0 vs 包内 since-build=243
        assertEquals(Integer.valueOf(243), MarketplaceUpdateProbe.baselineOf("243.0"));
        assertEquals(Integer.valueOf(243), MarketplaceUpdateProbe.baselineOf("243.*"));
        assertEquals(Integer.valueOf(243), MarketplaceUpdateProbe.baselineOf(" 243.12345.7 "));
        assertNull(MarketplaceUpdateProbe.baselineOf(null));
        assertNull(MarketplaceUpdateProbe.baselineOf(""));
        // 非数字主段（`243-rc` / `eap`）解析不出 ⇒ 调用方按「不放行」丢条目（保守）
        assertNull(MarketplaceUpdateProbe.baselineOf("243-rc"));
        assertNull(MarketplaceUpdateProbe.baselineOf("eap"));
        // 年份式写法能解析成整数段（2024 > 243 ⇒ 判不兼容被丢），这是保守方向，不必特判
        assertEquals(Integer.valueOf(2024), MarketplaceUpdateProbe.baselineOf("2024.1"));
    }

    /** 市场接口常量与展示 URL/网关 URL 同源（防多处漂移）。 */
    @Test
    public void 市场接口常量与插件页同源() {
        // 数值 id 单列常量后必须与展示 URL 保持一致（防两处漂移）
        assertTrue(
            "UpdateSource.MARKETPLACE_URL 应含数值 id " + MarketplaceUpdateProbe.PLUGIN_NUMERIC_ID,
            UpdateSource.MARKETPLACE_URL.contains(MarketplaceUpdateProbe.PLUGIN_NUMERIC_ID));
        assertEquals(
            "https://plugins.jetbrains.com/api/plugins/33633/updates?size=20",
            MarketplaceUpdateProbe.UPDATES_URL);
        assertEquals(
            "https://downloads.marketplace.jetbrains.com/files",
            MarketplaceUpdateProbe.FILES_BASE);
        // 网关 URL（2026-12-15 改动的首选下载形态）host/路径钉死：市场网页 Download 按钮同款
        assertEquals(
            "https://plugins.jetbrains.com/plugin/download",
            MarketplaceUpdateProbe.DOWNLOAD_GATEWAY_URL);
    }

    // ------------------------------------------------------------------
    // 2. 失败一律 null（验收 A6：不劣化、不抛、不记 error）
    // ------------------------------------------------------------------

    @Test
    public void 失败一律null_不抛且构建号缺失时不发请求() {
        // 连接层失败
        assertNull(
            "fetch 抛异常（超时/拒绝连接）必须降级为 null",
            MarketplaceUpdateProbe.probe(() -> 243, url -> {
                throw new RuntimeException(new java.net.SocketTimeoutException());
            }));
        // 非 2xx（真实实现里 throwStatusCodeException 会抛；seam 层等价于拿到空响应）
        assertNull(MarketplaceUpdateProbe.probe(() -> 243, url -> null));
        assertNull(MarketplaceUpdateProbe.probe(() -> 243, url -> ""));
        // 解析失败：不是 JSON 数组（错误页 / 单个对象）
        assertNull(MarketplaceUpdateProbe.probe(() -> 243, url -> "<html>503</html>"));
        assertNull(MarketplaceUpdateProbe.probe(() -> 243, url -> "{\"id\":1}"));
        // 响应里没有任何兼容条目
        assertNull(MarketplaceUpdateProbe.probe(() -> 243, url ->
            "[{\"id\":1,\"version\":\"2027.1.1\",\"since\":\"251.0\",\"file\":\"x.zip\"}]"));

        // 构建号读不到：判不了兼容性 ⇒ null，且**一个请求都不发**（纯单测/平台 API 变化时的兜底）
        int[] fetches = {0};
        assertNull(
            MarketplaceUpdateProbe.probe(
                () -> null,
                url -> {
                    fetches[0]++;
                    return "[{\"id\":1,\"version\":\"2026.12.9\",\"since\":\"243.0\",\"file\":\"x.zip\"}]";
                }));
        assertEquals("构建号读不到时不得发请求", 0, fetches[0]);

        // 构建号读取本身抛异常同样收敛为 null
        assertNull(
            MarketplaceUpdateProbe.probe(
                () -> {
                    throw new IllegalStateException("no application");
                },
                url -> {
                    fetches[0]++;
                    return "[]";
                }));
        assertEquals(0, fetches[0]);
    }

    @Test
    public void 测试环境默认探针必须关闭() {
        // 环境闸自证：本文件跑在测试 JVM 里，默认接线必须判「不探测」——否则任何用默认 seam 调
        // PluginUpdateRunner.check 的用例都会真打市场接口，读数随本机网络与市场当前版本漂移
        //（2026-12-09 实测：不注入时 4 个既有用例因市场 2026.12.9 而红）。
        assertFalse("测试/无应用环境默认探针必须关闭", MarketplaceUpdateProbe.isEnabledBySettings());
        assertFalse("无真实 IDE 环境不得探测", MarketplaceUpdateProbe.isRealIde());
    }

    @Test
    public void 探测开关默认开_显式关才关() {
        // 默认（属性未设置）必须开：内测用户看不到正式版才是真问题
        assertTrue("未设置时必须默认开", UpdateSourcePolicy.probeEnabled());

        // 显式关闭的四种写法都认（内网/离线部署的写法习惯不一）
        for (String off : new String[] {"false", "FALSE", "0", "off", "no"}) {
            System.setProperty(UpdateSourcePolicy.PROBE_PROPERTY, off);
            try {
                assertFalse("显式 " + off + " 必须关", UpdateSourcePolicy.probeEnabled());
            } finally {
                System.clearProperty(UpdateSourcePolicy.PROBE_PROPERTY);
            }
        }

        // 空白与未知值一律按开（保守方向：探测可用，失败会静默降级成纯 Gitee 通道）
        for (String on : new String[] {"", "  ", "true", "1", "yes", "whatever"}) {
            System.setProperty(UpdateSourcePolicy.PROBE_PROPERTY, on);
            try {
                assertTrue("值 '" + on + "' 必须按开处理", UpdateSourcePolicy.probeEnabled());
            } finally {
                System.clearProperty(UpdateSourcePolicy.PROBE_PROPERTY);
            }
        }
        assertTrue("清理后必须回到默认开", UpdateSourcePolicy.probeEnabled());
    }

    // ------------------------------------------------------------------
    // 3. 双源合并表（Rv3 唯一红线）
    // ------------------------------------------------------------------

    @Test
    public void 双源合并表() {
        int[] probed = {0};

        // ① 市场更高 + 清单已最新 ⇒ 市场胜出，载荷指向市场包地址
        PluginUpdateRunner.CheckResult marketWins =
            checkWith(giteeSame, market("2026.12.9"), UpdateSourcePolicy.MARKETPLACE, true, () -> probed[0]++);
        assertMarketWon(marketWins, "2026.12.9");
        assertEquals("默认档（marketplace + 开关开）必须真的探测一次", 1, probed[0]);

        // ② 清单已 Available（高于当前）+ 市场更高 ⇒ T-UpdateCheckPerf #1 Gitee 优先短路：
        // 用户确认「检查更新应优先 Gitee」⇒ **不探测市场**，以 Gitee 版本为准（市场更高也不再抢）。
        // 旧行为是「取 max（市场）」，已被本单反转——此处钉住新语义。
        int[] priorityProbed = {0};
        PluginUpdateRunner.CheckResult giteePriority =
            checkWith(giteeNewer, market("2026.12.9"), UpdateSourcePolicy.MARKETPLACE, true, () -> priorityProbed[0]++);
        PluginUpdateRunner.CheckResult.Available priorityAvailable =
            (PluginUpdateRunner.CheckResult.Available) giteePriority;
        assertEquals("Gitee 已 Available ⇒ 以 Gitee 版本为准", "2026.8.15", priorityAvailable.manifest().version());
        assertEquals(
            "Gitee 优先：下载地址指向 Gitee 包",
            "https://gitee.example/mpvs-2026.8.15.zip",
            priorityAvailable.manifest().downloadUrl());
        assertEquals("Gitee 优先：来源仍为 GITEE", ManifestSource.GITEE, priorityAvailable.manifest().source());
        assertEquals("Gitee 已 Available ⇒ 短路不探测市场", 0, priorityProbed[0]);

        // ③ 清单更高 ⇒ 维持清单结果（版本、下载地址与来源都不许被市场侧替换）
        PluginUpdateRunner.CheckResult giteeWins =
            checkWith(giteeHighest, market("2026.8.15"), UpdateSourcePolicy.MARKETPLACE, true, null);
        PluginUpdateRunner.CheckResult.Available giteeAvailable =
            (PluginUpdateRunner.CheckResult.Available) giteeWins;
        assertEquals("2026.12.9", giteeAvailable.manifest().version());
        assertEquals(
            "清单更高时必须仍用清单包地址",
            "https://gitee.example/mpvs-2026.12.9.zip",
            giteeAvailable.manifest().downloadUrl());
        assertEquals(
            "清单胜出时来源必须仍是 GITEE（通道文案按它分流）",
            ManifestSource.GITEE,
            giteeAvailable.manifest().source());

        // ④ 相等 ⇒ 维持原结果（同版本不打扰：不因市场也有同版就改换下载源）
        PluginUpdateRunner.CheckResult tie =
            checkWith(giteeHighest, market("2026.12.9"), UpdateSourcePolicy.MARKETPLACE, true, null);
        assertEquals(
            "同版本时保持清单结果",
            "https://gitee.example/mpvs-2026.12.9.zip",
            ((PluginUpdateRunner.CheckResult.Available) tie).manifest().downloadUrl());

        // ⑤ 市场更低 + 清单已最新 ⇒ UpToDate（市场侧不得凭空造出「有更新」）
        assertTrue(checkWith(giteeSame, market("2026.8.1"), UpdateSourcePolicy.MARKETPLACE, true, null)
            instanceof PluginUpdateRunner.CheckResult.UpToDate);

        // ⑥ 市场不可达（探针 null）⇒ 完全退回今天的行为
        assertTrue(checkWith(giteeSame, null, UpdateSourcePolicy.MARKETPLACE, true, null)
            instanceof PluginUpdateRunner.CheckResult.UpToDate);
        assertEquals(
            "2026.8.15",
            ((PluginUpdateRunner.CheckResult.Available) checkWith(giteeNewer, null,
                UpdateSourcePolicy.MARKETPLACE, true, null)).manifest().version());
    }

    // ------------------------------------------------------------------
    // 4. probe 关闭 / custom 策略：一次市场请求都不发
    // ------------------------------------------------------------------

    @Test
    public void probe关闭与custom策略不发市场请求() {
        // 非空绿：上一组 ① 已断言默认档确实探测一次（probed == 1），所以下面的 0 是真实拦截
        int[] probed = {0};
        MarketplaceUpdateProbe.Release release = market("2026.12.9");

        // 企业内网关掉探测
        PluginUpdateRunner.CheckResult off =
            checkWith(giteeSame, release, UpdateSourcePolicy.MARKETPLACE, false, () -> probed[0]++);
        assertTrue(off instanceof PluginUpdateRunner.CheckResult.UpToDate);
        assertEquals("probe 关闭时一个市场请求都不许发", 0, probed[0]);

        // custom 策略（内网/回滚档：用户/企业明确只走内测）
        PluginUpdateRunner.CheckResult custom =
            checkWith(giteeSame, release, UpdateSourcePolicy.CUSTOM, true, () -> probed[0]++);
        assertTrue(custom instanceof PluginUpdateRunner.CheckResult.UpToDate);
        assertEquals("custom 档一次市场请求都不许发（否则 policy 形同虚设）", 0, probed[0]);

        // 未知取值按 marketplace 处理（与 UpdateSourcePolicy.decide 同口径，不另立判定）：
        // 本组只断言「有没有探测」，结果形态归上一组考——这样反向验证 Rv3（合并结果恒丢弃）
        // 只会红那一条，读数才说得清守卫盯住了什么
        checkWith(giteeSame, release, "whatever", true, () -> probed[0]++);
        assertEquals("未知策略值按默认档处理，仍应探测", 1, probed[0]);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private final String giteeSame =
        "{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://gitee.example/mpvs-2026.8.14.zip\"}";
    private final String giteeNewer =
        "{\"version\":\"2026.8.15\",\"downloadUrl\":\"https://gitee.example/mpvs-2026.8.15.zip\"}";
    private final String giteeHighest =
        "{\"version\":\"2026.12.9\",\"downloadUrl\":\"https://gitee.example/mpvs-2026.12.9.zip\"}";

    /** 当前插件版本（固定值，市场侧比较基线）。 */
    private final String currentVersion = "2026.8.14";

    /** 市场探针读数（updateId 用计划 §2.7 V5 实测的 1234554，便于对账真实地址形态）。 */
    private static MarketplaceUpdateProbe.Release market(String version) {
        return new MarketplaceUpdateProbe.Release(
            version,
            marketUrl(version),
            1234554L,
            "243.0",
            null);
    }

    /**
     * 市场包地址（{@link MarketplaceUpdateProbe#downloadUrlOf} 的产出形态）：
     * {@code updateId} 非空时是网关 URL（2026-12-15 改动：裸 CDN 直链不计下载量），缺失时回落直链。
     */
    private static String marketUrl(String version, Long updateId) {
        if (updateId != null) {
            return MarketplaceUpdateProbe.DOWNLOAD_GATEWAY_URL
                + "?plugin=" + MarketplaceUpdateProbe.PLUGIN_NUMERIC_ID
                + "&updateId=" + updateId;
        }
        return MarketplaceUpdateProbe.FILES_BASE + "/33633/1234554/mpvs-" + version + ".zip";
    }

    /** 默认 updateId = 1234554（计划 §2.7 V5 实测值）的 {@link #marketUrl(String, Long)}。 */
    private static String marketUrl(String version) {
        return marketUrl(version, 1234554L);
    }

    /** 只换市场侧/策略侧读数，清单侧固定喂给定 JSON（onProbe 可空）。 */
    private PluginUpdateRunner.CheckResult checkWith(
        String giteeJson,
        MarketplaceUpdateProbe.Release market,
        String policy,
        boolean probeEnabled,
        Runnable onProbe) {
        return PluginUpdateRunner.check(
            currentVersion,
            UpdateSource.INSTANCE.manifestUrl(),
            () -> policy,
            () -> probeEnabled,
            () -> {
                if (onProbe != null) {
                    onProbe.run();
                }
                return market;
            },
            url -> new UpdateApi.FetchOutcome.Success(giteeJson));
    }

    /** 断言「市场胜出」的载荷形态：版本、市场包地址、无编造变更日志、since 透传、来源 = MARKETPLACE。 */
    private static void assertMarketWon(PluginUpdateRunner.CheckResult result, String expectedVersion) {
        PluginUpdateRunner.CheckResult.Available available = (PluginUpdateRunner.CheckResult.Available) result;
        assertEquals(expectedVersion, available.manifest().version());
        assertEquals(
            "市场胜出时下载地址必须指向市场包",
            marketUrl(expectedVersion),
            available.manifest().downloadUrl());
        assertNull("市场接口不返回变更日志——不编造文案", available.manifest().changeNotes());
        assertEquals("since 原文透传（已过兼容性过滤）", "243.0", available.manifest().sinceBuild());
        // T-更新通知通道文案：市场胜出的载荷必须带 MARKETPLACE 来源，通知/设置页据此标通道
        assertEquals(
            "市场胜出时来源必须标记为 MARKETPLACE（否则通道文案失真）",
            ManifestSource.MARKETPLACE,
            available.manifest().source());
    }
}
