package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.net.SocketTimeoutException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * UpdateSourcePolicy 用例（T-ChannelBridge T1/T7）。
 *
 * <p>覆盖三件事：</p>
 * <ol>
 *   <li><b>决策表</b>（decide + targetHostForInstall）：marketplace / custom 可达 / custom 不可达 /
 *       预检抛异常 / 未知取值——且<b>默认档一次网络都不打</b>；</li>
 *   <li><b>策略解析</b>（policy）：系统属性覆盖、空白视为未设置、大小写不敏感；</li>
 *   <li><b>安装收尾入参</b>：marketplace → {@code null}（= PluginUpdateSourceSync.decideHost 的
 *       Marketplace 语义，不拼 host 字符串）、custom 可达 → {@link UpdateSourceHosts#REPO_URL}。</li>
 * </ol>
 *
 * <p>纯单测（不启平台应用）：UpdateSourcePolicy 读设置项那一步包了 runCatching，无应用时自然回落
 * 默认档——这正是它必须能在纯环境求值的原因（安装收尾不该依赖应用服务是否就绪）。</p>
 *
 * <p><b>为什么决策表只放一个用例</b>：所有 decide 派生的断言集中在 {@link #决策表} 里，是为了让反向验证
 * 「把 decide 改成恒返回 Custom(REPO_URL)」<b>恰 1 条转红</b>（另两条用例只碰 policy()/normalize，
 * 与决策无关）。拆成多个用例会让同一次改动红出 3 条，读数就说不清「守卫到底盯住了什么」。</p>
 */
public class UpdateSourcePolicyTest {

    private final String originalPolicyProperty = System.getProperty(UpdateSourcePolicy.POLICY_PROPERTY);

    @Before
    public void setUp() {
        System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY);
        UpdateSourceHosts.resetForTest();
    }

    @After
    public void tearDown() {
        if (originalPolicyProperty == null) {
            System.clearProperty(UpdateSourcePolicy.POLICY_PROPERTY);
        } else {
            System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, originalPolicyProperty);
        }
        UpdateSourceHosts.resetForTest();
    }

    // ---------- 1. 决策表 ----------

    @Test
    public void 决策表() {
        int[] probes = {0};
        java.util.function.Predicate<String> reachable = url -> {
            probes[0]++;
            return true;
        };

        // --- marketplace 档与未知取值：一律 Marketplace，且不探测网络 ---
        assertEquals(UpdateSourcePolicy.Marketplace.INSTANCE, UpdateSourcePolicy.decide(null, reachable));
        assertEquals(UpdateSourcePolicy.Marketplace.INSTANCE, UpdateSourcePolicy.decide("", reachable));
        assertEquals(UpdateSourcePolicy.Marketplace.INSTANCE, UpdateSourcePolicy.decide("   ", reachable));
        assertEquals(UpdateSourcePolicy.Marketplace.INSTANCE, UpdateSourcePolicy.decide("marketplace", reachable));
        assertEquals(
            "大小写/空白不敏感",
            UpdateSourcePolicy.Marketplace.INSTANCE,
            UpdateSourcePolicy.decide("  MARKETPLACE ", reachable));
        assertEquals(
            "未知取值按默认档处理（保守：不会把用户锁进排他通道）",
            UpdateSourcePolicy.Marketplace.INSTANCE,
            UpdateSourcePolicy.decide("nightly", reachable));
        assertEquals("默认档不得探测网络", 0, probes[0]);

        // --- custom 档：可达才用它 ---
        assertEquals(
            new UpdateSourcePolicy.Custom(UpdateSourceHosts.REPO_URL),
            UpdateSourcePolicy.decide("custom", url -> true));
        assertEquals(
            new UpdateSourcePolicy.Custom(UpdateSourceHosts.REPO_URL),
            UpdateSourcePolicy.decide("  CUSTOM ", url -> true));
        // custom 不可达 → 回落 Marketplace（写一条平台查不到的来源行为未取证）
        assertEquals(UpdateSourcePolicy.Marketplace.INSTANCE, UpdateSourcePolicy.decide("custom", url -> false));
        // 预检自己抛异常也按不可达收口（不能让一次 HEAD 把安装判失败）
        assertEquals(
            UpdateSourcePolicy.Marketplace.INSTANCE,
            UpdateSourcePolicy.decide("custom", url -> {
                throw new RuntimeException(new SocketTimeoutException("timed out"));
            }));

        // --- 安装收尾入参：走真实可达性 seam（UpdateSourceHosts.probe），默认档零网络 ---
        int[] hostProbes = {0};
        UpdateSourceHosts.setProbe((url, timeoutMs) -> {
            hostProbes[0]++;
            return true;
        });
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.MARKETPLACE);
        assertNull(
            "null = decideHost 的 Marketplace 语义（不拼 host 字符串）",
            UpdateSourcePolicy.targetHostForInstall());
        assertEquals("默认路径不得发任何网络请求（旧实现每次安装都 HEAD 一次 Gitee）", 0, hostProbes[0]);

        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, UpdateSourcePolicy.CUSTOM);
        assertEquals(UpdateSourceHosts.REPO_URL, UpdateSourcePolicy.targetHostForInstall());
        assertEquals(1, hostProbes[0]);

        // custom 但仓库不可达 → 回落 Marketplace（null），安装收尾照常写账
        UpdateSourceHosts.resetForTest();
        UpdateSourceHosts.setProbe((url, timeoutMs) -> false);
        assertNull(UpdateSourcePolicy.targetHostForInstall());
    }

    // ---------- 2. 策略解析（与决策无关，反向验证时保持绿） ----------

    @Test
    public void 系统属性覆盖策略() {
        assertEquals(
            "无属性时取设置项；纯单测环境无应用服务 → 回落默认档",
            UpdateSourcePolicy.MARKETPLACE,
            UpdateSourcePolicy.policy());

        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, "custom");
        assertEquals(UpdateSourcePolicy.CUSTOM, UpdateSourcePolicy.policy());

        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, "  CUSTOM  ");
        assertEquals("归一化后是小写去空白", UpdateSourcePolicy.CUSTOM, UpdateSourcePolicy.policy());

        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, "nightly");
        assertEquals("未知取值原样返回，由 decide 落默认档", "nightly", UpdateSourcePolicy.policy());
    }

    @Test
    public void 空白属性视为未设置() {
        System.setProperty(UpdateSourcePolicy.POLICY_PROPERTY, "   ");
        assertEquals(UpdateSourcePolicy.MARKETPLACE, UpdateSourcePolicy.policy());
        assertNull(UpdateSourcePolicy.normalize("  "));
        assertNull(UpdateSourcePolicy.normalize(null));
    }
}
