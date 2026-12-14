package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * R62（T-LaneB，V114 三态）：更新检查失败可诊断化——check 层三态映射与 UpdateApi 取数分层。
 *
 * <p>三态＝网络不通（NETWORK）/ 通道 404（CHANNEL_MISSING）/ 已最新（UpToDate）；
 * V114③ 已 javap 实证 243 基线 HttpRequests$HttpStatusException.getStatusCode() 可得，
 * 故无需降级。fetch seam 注入 FetchOutcome（不触网）。</p>
 *
 * <p><b>移植注记（T-SyncK2JMaster181 车道E，NONE 件裁决）</b>：master 侧本类自 178 轮起存在，k2j 侧
 * 只命中 StartupUpdateCheckTest（不同件：启动检查开关/通知文案纯函数，零 FailureKind 断言）；
 * PluginUpdateRunnerTest.java 只断 {@code instanceof Failure}，不断 kind；UpdateSectionTest.java
 * 断的是 UI 渲染层按 kind 分流文案，不覆盖 check 层的 kind 映射与非 404 HTTP 降级语义。
 * 故判定为真覆盖缺口，按 master 形态新建。</p>
 *
 * <p>互操作适配（kotlin 测试 → k2j Java 生产）：</p>
 * <ul>
 *   <li>record 访问器无 get 前缀：{@code failure.kind()} / {@code failure.message()}；</li>
 *   <li>fetch seam 是 {@code java.util.function.Function}，尾随 lambda 走 SAM 转换即可（无具名实参）。</li>
 * </ul>
 *
 * <p>T-ChannelBridge T4（master 182 增量）：{@code check} 多了「与市场最高正式版合并」一步
 * （默认接线 = 真探测）。本文件考的是<b>单源三态映射</b>，故凡是会走到合并那一步的用例
 * （清单取数成功）都显式注入 {@code probe → null}——否则读数会取决于本机网络与市场当前版本，
 * 属环境依赖（同 PluginUpdateRunnerTest 类头说明）。</p>
 */
public class UpdateCheckDiagnosisTest {

    /** 市场侧「不可用」的探针替身（单源语义用例专用，不触网）——与 PluginUpdateRunnerTest 同口径。 */
    private static final java.util.function.Supplier<MarketplaceUpdateProbe.Release> NO_MARKETPLACE = () -> null;

    private final String newerManifest =
        "{\"version\":\"2026.8.15\",\"downloadUrl\":\"https://example.com/plugin.zip\"}";
    private final String sameManifest =
        "{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://example.com/plugin.zip\"}";

    /** 单源 check 便捷形态：probe 注入 NO_MARKETPLACE，不触网。 */
    private PluginUpdateRunner.CheckResult checkSingle(String currentVersion,
            java.util.function.Function<String, UpdateApi.FetchOutcome> fetch) {
        return PluginUpdateRunner.check(currentVersion,
            UpdateSource.INSTANCE.manifestUrl(),
            UpdateSourcePolicy::policy,
            () -> true,
            NO_MARKETPLACE,
            fetch);
    }

    // ---------- 三态各一例（V121.3） ----------

    @Test
    public void 网络不通_网络态() {
        PluginUpdateRunner.CheckResult result = PluginUpdateRunner.check("2026.8.14", s ->
            new UpdateApi.FetchOutcome.NetworkError("connect timed out"));
        assertTrue(result instanceof PluginUpdateRunner.CheckResult.Failure);
        assertEquals(
            PluginUpdateRunner.FailureKind.NETWORK,
            ((PluginUpdateRunner.CheckResult.Failure) result).kind());
    }

    @Test
    public void 通道404_通道缺失态() {
        PluginUpdateRunner.CheckResult result = PluginUpdateRunner.check("2026.8.14", s ->
            new UpdateApi.FetchOutcome.HttpError(404));
        assertTrue(result instanceof PluginUpdateRunner.CheckResult.Failure);
        assertEquals(
            PluginUpdateRunner.FailureKind.CHANNEL_MISSING,
            ((PluginUpdateRunner.CheckResult.Failure) result).kind());
    }

    @Test
    public void 清单同版_已最新态() {
        PluginUpdateRunner.CheckResult result = checkSingle("2026.8.14", s ->
            new UpdateApi.FetchOutcome.Success(sameManifest));
        assertTrue(result instanceof PluginUpdateRunner.CheckResult.UpToDate);
    }

    // ---------- 辅助态（诚实降级面） ----------

    @Test
    public void 清单损坏_解析态() {
        PluginUpdateRunner.CheckResult result = PluginUpdateRunner.check("2026.8.14", s ->
            new UpdateApi.FetchOutcome.Success("not json"));
        assertEquals(
            PluginUpdateRunner.FailureKind.MANIFEST_MALFORMED,
            ((PluginUpdateRunner.CheckResult.Failure) result).kind());
    }

    @Test
    public void 当前版本不可读_版本态() {
        PluginUpdateRunner.CheckResult result = PluginUpdateRunner.check(null, s -> {
            throw new AssertionError("fetch must not be called");
        });
        assertEquals(
            PluginUpdateRunner.FailureKind.VERSION_UNREADABLE,
            ((PluginUpdateRunner.CheckResult.Failure) result).kind());
    }

    @Test
    public void 非404HTTP错误_网络态带状态描述() {
        PluginUpdateRunner.CheckResult result = PluginUpdateRunner.check("2026.8.14", s ->
            new UpdateApi.FetchOutcome.HttpError(503));
        PluginUpdateRunner.CheckResult.Failure failure = (PluginUpdateRunner.CheckResult.Failure) result;
        assertEquals(PluginUpdateRunner.FailureKind.NETWORK, failure.kind());
        assertTrue("非 404 HTTP 错误按网络态降级且消息带状态码", failure.message().contains("503"));
    }

    @Test
    public void 更新可用态不受影响() {
        PluginUpdateRunner.CheckResult result = checkSingle("2026.8.14", s ->
            new UpdateApi.FetchOutcome.Success(newerManifest));
        assertTrue(result instanceof PluginUpdateRunner.CheckResult.Available);
    }

    // ---------- UpdateSource 兜底常量（V114②） ----------

    @Test
    public void Marketplace兜底链接常量存在_与发行页同值() {
        assertEquals(
            "https://plugins.jetbrains.com/plugin/33633-mybatis-sql-visualizer",
            UpdateSource.MARKETPLACE_URL);
        assertEquals(
            "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/releases",
            UpdateSource.GITEE_RELEASES_URL);
    }
}
