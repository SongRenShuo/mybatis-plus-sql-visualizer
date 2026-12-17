package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * [PluginUpdateSourceSync] 用例（T-UpdateSource T1 / T6 / T7；T-SourceProbe262 T1 / T2 / T4）。
 *
 * <p>三组覆盖：</p>
 * <ol>
 *   <li><b>反射面注入</b>（FakeApi）：有服务 / 无服务 / 读抛 / 写抛四态 + 「已登记不重复写」；</li>
 *   <li><b>来源决策</b>（PluginUpdateSourceSync.decideHost）：表驱动——空白回落 Marketplace、自定义优先、
 *       尾斜杠归一；</li>
 *   <li><b>真实反射链</b>（ReflectiveSourceApi）：用本文件里的 fake 平台类（同名方法形态）走真反射，
 *       不依赖真实 IDE 平台服务；同时钉住「写侧方法缺失 → 不可用」与 T6 兜底的一次性语义。</li>
 * </ol>
 *
 * <p>反向验证锚点：把 ReflectiveSourceApi.setSource 里的 {@code writeMethod.invoke(...)} 注释掉，
 * 只有 {@code 反射面_真实服务形态写入后currentHost读回} 一条转红（其余用例走 fake 反射面，不受影响）。</p>
 */
public class PluginUpdateSourceSyncTest {

    /** fake 来源工厂门面类 FQN —— 由 {@code FakeModernSourceFacadeKt.java} 编译出的类。 */
    private static final String MODERN_FACADE_CLASS =
        "cn.song.mybatisplus.visualizer.update.FakeModernSourceFacadeKt";

    /**
     * 「平台连门面类都没有」的假设 FQN —— 用来造「来源工厂全无」这一态。
     * 必须是不存在的类：拿 MODERN_FACADE_CLASS 去测 FakeNoFactoryService 会命中 fake 门面里的
     * createRepository，用例就变成 Available 而假绿（首轮实现正是这么错的）。
     */
    private static final String MISSING_FACADE_CLASS = "com.example.NoSuchPluginUpdateSourceFacadeKt";

    /** T6 兜底被调用次数（单测里真实初始化器不可用，也不该真被调——用计数桩代替）。 */
    private int initializerCalls;

    private final String originalRepoHost = System.getProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY);

    @Before
    public void setUp() {
        PluginUpdateSourceSync.resetForTest();
        initializerCalls = 0;
        PluginUpdateSourceSync.setInitializerInvoker(() -> {
            initializerCalls++;
            return false;
        });
        FakePluginUpdateSourceService.getInstance().resetForTest();
        // 新形态 fake 是单例，不 reset 会让「写入恰好一条」这类计数断言被上一个用例污染
        FakeModernPluginUpdateSourceService.getInstance().resetForTest();
    }

    @After
    public void tearDown() {
        PluginUpdateSourceSync.resetForTest();
        if (originalRepoHost == null) {
            System.clearProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY);
        } else {
            System.setProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY, originalRepoHost);
        }
    }

    // ---------- 1. 反射面注入：四态 ----------

    @Test
    public void 未登记时写入Marketplace来源() {
        FakeApi api = new FakeApi(null, null, null);
        PluginUpdateSourceSync.setApiFactory(() -> new PluginUpdateSourceSync.Probe.Available(api));

        assertEquals(new PluginUpdateSourceSync.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null));
        assertEquals(List.of(PluginUpdateSourceSync.MARKETPLACE_HOST), api.writes);
        assertEquals(PluginUpdateSourceSync.MARKETPLACE_HOST, PluginUpdateSourceSync.currentHost());
    }

    @Test
    public void 已登记且与目标一致时不重复写入() {
        FakeApi api = new FakeApi(PluginUpdateSourceSync.MARKETPLACE_HOST, null, null);
        PluginUpdateSourceSync.setApiFactory(() -> new PluginUpdateSourceSync.Probe.Available(api));

        assertEquals(
            new PluginUpdateSourceSync.AlreadySet(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null));
        assertTrue("已登记就不该再写一次（平台只在值变化时落盘）: " + api.writes, api.writes.isEmpty());
    }

    @Test
    public void 自定义仓库host优先于Marketplace() {
        String custom = "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update";
        FakeApi api = new FakeApi(null, null, null);
        PluginUpdateSourceSync.setApiFactory(() -> new PluginUpdateSourceSync.Probe.Available(api));

        assertEquals(new PluginUpdateSourceSync.Applied(custom), PluginUpdateSourceSync.apply(custom));
        assertEquals(List.of(custom), api.writes);
    }

    @Test
    public void 尾斜杠与空白差异不算新来源() {
        FakeApi api = new FakeApi("https://example.com/plugins/update", null, null);
        PluginUpdateSourceSync.setApiFactory(() -> new PluginUpdateSourceSync.Probe.Available(api));

        assertEquals(
            new PluginUpdateSourceSync.AlreadySet("https://example.com/plugins/update"),
            PluginUpdateSourceSync.apply("  https://example.com/plugins/update/  "));
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void 平台无该服务时返回Unavailable且不外抛() {
        PluginUpdateSourceSync.setApiFactory(
            () -> new PluginUpdateSourceSync.Probe.Unavailable("no service in test"));

        assertEquals(PluginUpdateSourceSync.Unavailable.INSTANCE, PluginUpdateSourceSync.apply(null));
        assertNull(PluginUpdateSourceSync.currentHost());
        assertEquals("不可用要触发 T6 兜底", 1, initializerCalls);
    }

    @Test
    public void 探测抛异常时返回Unavailable() {
        PluginUpdateSourceSync.setApiFactory(() -> {
            throw new IllegalStateException("probe boom");
        });

        assertEquals(PluginUpdateSourceSync.Unavailable.INSTANCE, PluginUpdateSourceSync.apply(null));
    }

    @Test
    public void 写抛异常时返回Failed且不外抛() {
        FakeApi api = new FakeApi(null, null, new IllegalStateException("write boom"));
        PluginUpdateSourceSync.setApiFactory(() -> new PluginUpdateSourceSync.Probe.Available(api));

        PluginUpdateSourceSync.Outcome outcome = PluginUpdateSourceSync.apply(null);
        assertTrue("写失败要返回 Failed: " + outcome, outcome instanceof PluginUpdateSourceSync.Failed);
        assertEquals("write boom", ((PluginUpdateSourceSync.Failed) outcome).reason());
        assertEquals("写失败要触发 T6 兜底", 1, initializerCalls);
    }

    @Test
    public void 读抛异常时仍尝试写入() {
        FakeApi api = new FakeApi(null, new IllegalStateException("read boom"), null);
        PluginUpdateSourceSync.setApiFactory(() -> new PluginUpdateSourceSync.Probe.Available(api));

        assertEquals(new PluginUpdateSourceSync.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null));
        assertEquals(List.of(PluginUpdateSourceSync.MARKETPLACE_HOST), api.writes);
    }

    // ---------- 2. 来源决策（纯函数表驱动） ----------

    @Test
    public void 来源决策表() {
        String custom = "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update";
        List<Map.Entry<String, String>> cases = List.of(
            new java.util.AbstractMap.SimpleEntry<>(null, PluginUpdateSourceSync.MARKETPLACE_HOST),
            Map.entry("", PluginUpdateSourceSync.MARKETPLACE_HOST),
            Map.entry("   ", PluginUpdateSourceSync.MARKETPLACE_HOST),
            Map.entry("\t\n", PluginUpdateSourceSync.MARKETPLACE_HOST),
            Map.entry("https://", PluginUpdateSourceSync.MARKETPLACE_HOST),
            Map.entry(PluginUpdateSourceSync.MARKETPLACE_HOST, PluginUpdateSourceSync.MARKETPLACE_HOST),
            Map.entry(PluginUpdateSourceSync.MARKETPLACE_HOST + "/", PluginUpdateSourceSync.MARKETPLACE_HOST),
            Map.entry(custom, custom),
            Map.entry("  " + custom + "/  ", custom));
        for (Map.Entry<String, String> c : cases) {
            String input = c.getKey();
            String display = input == null ? "null" : input.replace("\t", "\\t").replace("\n", "\\n");
            assertEquals("decideHost(" + display + ")", c.getValue(), PluginUpdateSourceSync.decideHost(input));
        }
    }

    @Test
    public void configuredRepoHost空白视为未设置() {
        System.clearProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY);
        assertNull(PluginUpdateSourceSync.configuredRepoHost());

        System.setProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY, "   ");
        assertNull(PluginUpdateSourceSync.configuredRepoHost());

        System.setProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY, "  https://example.com/plugins/update  ");
        assertEquals("https://example.com/plugins/update", PluginUpdateSourceSync.configuredRepoHost());
    }

    @Test
    public void apply默认参数取系统属性配置的仓库host() {
        String custom = "https://example.com/plugins/update";
        System.setProperty(PluginUpdateSourceSync.REPO_HOST_PROPERTY, custom);
        FakeApi api = new FakeApi(null, null, null);
        PluginUpdateSourceSync.setApiFactory(() -> new PluginUpdateSourceSync.Probe.Available(api));

        assertEquals(new PluginUpdateSourceSync.Applied(custom), PluginUpdateSourceSync.apply());
        assertEquals(List.of(custom), api.writes);
    }

    // ---------- 3. T6 兜底 ----------

    @Test
    public void 兜底一个会话只尝试一次() {
        PluginUpdateSourceSync.setApiFactory(
            () -> new PluginUpdateSourceSync.Probe.Unavailable("no service in test"));

        assertEquals(PluginUpdateSourceSync.Unavailable.INSTANCE, PluginUpdateSourceSync.apply(null));
        assertEquals(1, initializerCalls);
        assertEquals(PluginUpdateSourceSync.Unavailable.INSTANCE, PluginUpdateSourceSync.apply(null));
        assertEquals("反复安装不能反复触发平台初始化", 1, initializerCalls);
        assertTrue(PluginUpdateSourceSync.initializerAttemptedForTest());
    }

    @Test
    public void 成功写入时不触发兜底() {
        PluginUpdateSourceSync.setApiFactory(() -> new PluginUpdateSourceSync.Probe.Available(new FakeApi(null, null, null)));

        assertEquals(new PluginUpdateSourceSync.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null));
        assertEquals("A 成功就不该惊动平台的初始化（会覆盖自定义仓库来源）", 0, initializerCalls);
        assertFalse(PluginUpdateSourceSync.initializerAttemptedForTest());
    }

    // ---------- 4. 真实反射链（fake 平台类，不碰真实 IDE 平台） ----------

    /** 反向验证锚点用例：唯一依赖 {@code setPluginUpdateSourceId} 真实调用的断言。 */
    @Test
    public void 反射面_真实服务形态写入后currentHost读回() {
        PluginUpdateSourceSync.setApiFactory(() -> probeOf(FakePluginUpdateSourceService.class));

        PluginUpdateSourceSync.Outcome outcome = PluginUpdateSourceSync.apply(null);
        assertEquals(new PluginUpdateSourceSync.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST), outcome);
        assertEquals(
            "写入必须真的落到平台服务上（setPluginUpdateSourceId）",
            PluginUpdateSourceSync.MARKETPLACE_HOST,
            PluginUpdateSourceSync.currentHost());
        assertEquals(
            List.of(Map.entry(UpdateSource.PLUGIN_ID, PluginUpdateSourceSync.MARKETPLACE_HOST)),
            FakePluginUpdateSourceService.getInstance().writesSnapshot());
    }

    @Test
    public void 反射面_自定义仓库来源走createCustomRepository() {
        String custom = "https://example.com/plugins/update";
        PluginUpdateSourceSync.setApiFactory(() -> probeOf(FakePluginUpdateSourceService.class));

        assertEquals(new PluginUpdateSourceSync.Applied(custom), PluginUpdateSourceSync.apply(custom));
    }

    @Test
    public void 反射面_Companion形态也能取到服务() {
        PluginUpdateSourceSync.SourceApi api = PluginUpdateSourceSync.ReflectiveSourceApi.create(
            FakeCompanionService.class.getName(),
            FakePluginId.class.getName(), PluginUpdateSourceSync.ReflectiveSourceApi.SERVICE_FACADE_CLASS);

        assertNotNull("Companion 字段形态必须能取到服务实例", api);
        assertEquals(PluginUpdateSourceSync.MARKETPLACE_HOST, api.currentHost());
    }

    @Test
    public void 反射面_写方法缺失视为不可用() {
        assertNull(
            "没有 setPluginUpdateSourceId 就该判不可用（别写出半条账）",
            PluginUpdateSourceSync.ReflectiveSourceApi.create(
                FakeNoWriteService.class.getName(), FakePluginId.class.getName(), PluginUpdateSourceSync.ReflectiveSourceApi.SERVICE_FACADE_CLASS));
    }

    @Test
    public void 反射面_服务类缺失返回null() {
        assertNull(PluginUpdateSourceSync.ReflectiveSourceApi.create(
            "com.example.NoSuchPluginUpdateSourceService", FakePluginId.class.getName(), PluginUpdateSourceSync.ReflectiveSourceApi.SERVICE_FACADE_CLASS));
    }

    @Test
    public void 反射面_初始化器缺失时兜底静默返回false() {
        assertFalse(
            "T6 兜底在无平台环境下必须静默（返回 false，不抛）",
            // 传不存在的类名：绝不在单测里调真初始化器（它会联网查 Marketplace）
            PluginUpdateSourceSync.ReflectiveSourceApi.triggerPlatformInitialization(
                "com.example.NoSuchPluginUpdateSourceInitializer"));
    }

    // ---------- 5. T-SourceProbe262 T4：来源工厂两形态契约守卫 ----------
    //
    // 这一组存在的理由：本文件此前的 fake 是**按旧契约手写**的（服务类上两个 create* 齐全），
    // 2026.2 全线把这两个方法撤掉后（逐版扫 ide-impl.jar：六个构建 0 命中），真实环境整链失效
    // 而这里全绿——假绿漏掉了真故障。现在四组 fake 各钉一种平台形态，任何一种漂移都会在这里变红。

    /**
     * 只有旧工厂（2026.3 / 263.7307.200 形态）：服务类上两个 {@code create*} 就是全部来源工厂。
     * 同时钉住「引入新形态不得打断旧形态」——263 上两种形态并存，走旧形态与历史行为逐字一致。
     */
    @Test
    public void 反射面_只有旧工厂时按旧形态绑定并写入() {
        PluginUpdateSourceSync.Probe probe = probeOf(FakePluginUpdateSourceService.class);
        assertTrue("旧形态必须探测成功（实得：" + probe + ")", probe instanceof PluginUpdateSourceSync.Probe.Available);

        PluginUpdateSourceSync.setApiFactory(() -> probeOf(FakePluginUpdateSourceService.class));
        assertEquals(
            new PluginUpdateSourceSync.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null));
        assertEquals(
            List.of(Map.entry(UpdateSource.PLUGIN_ID, PluginUpdateSourceSync.MARKETPLACE_HOST)),
            FakePluginUpdateSourceService.getInstance().writesSnapshot());
    }

    /**
     * 只有 {@code createRepository}（<b>2026.2 全线</b>形态，本单真机现场）：262.8665.258 / 262.9437.185 /
     * 262.10315.125 / 262.10968.63 / 262.11879.100 / 262.13037.15 六个构建里，服务类上两个
     * {@code create*} 逐版扫描均 <b>0 命中</b>，来源对象只能经文件门面造。
     *
     * <p>marketplace 语义<b>不靠 host 字符串比</b>：造出来的对象必须被问一次 {@code isMarketplace()}
     * （{@code marketplaceAsked > 0} 就是这条的守卫）。</p>
     */
    @Test
    public void 反射面_只有createRepository时按新形态绑定并写入() throws Exception {
        assertNotNull(
            "fake 门面类必须能加载（改名会让本组守卫静默失效）",
            Class.forName(MODERN_FACADE_CLASS));
        PluginUpdateSourceSync.Probe probe = probeOf(FakeModernPluginUpdateSourceService.class, MODERN_FACADE_CLASS);
        assertTrue("新形态必须探测成功（实得：" + probe + ")", probe instanceof PluginUpdateSourceSync.Probe.Available);

        PluginUpdateSourceSync.setApiFactory(
            () -> probeOf(FakeModernPluginUpdateSourceService.class, MODERN_FACADE_CLASS));
        assertEquals(
            new PluginUpdateSourceSync.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null));
        List<Map.Entry<String, FakePluginUpdateSourceId>> written =
            FakeModernPluginUpdateSourceService.getInstance().writesSnapshot();
        assertEquals("写入必须真的落到平台服务上（setPluginUpdateSourceId）", 1, written.size());
        assertEquals(UpdateSource.PLUGIN_ID, written.get(0).getKey());
        assertEquals(PluginUpdateSourceSync.MARKETPLACE_HOST, written.get(0).getValue().getHost());
        assertTrue(
            "新形态必须问平台 isMarketplace()（marketplace 语义不靠字符串比）",
            written.get(0).getValue().marketplaceAsked > 0);
        assertEquals(
            "写进去之后读侧要能读回同一条",
            PluginUpdateSourceSync.MARKETPLACE_HOST,
            PluginUpdateSourceSync.currentHost());
    }

    @Test
    public void 反射面_新形态自定义仓库host也走createRepository() {
        String custom = "https://example.com/plugins/update";
        PluginUpdateSourceSync.setApiFactory(
            () -> probeOf(FakeModernPluginUpdateSourceService.class, MODERN_FACADE_CLASS));

        assertEquals(new PluginUpdateSourceSync.Applied(custom), PluginUpdateSourceSync.apply(custom));
        assertEquals(
            custom,
            FakeModernPluginUpdateSourceService.getInstance().writesSnapshot().get(0).getValue().getHost());
    }

    /**
     * 门面重载消歧（T1 收口，2026-12-10 复核发现）：真门面有<b>两个</b> arity=1 的
     * {@code public static createRepository} —— {@code (String)} 与 {@code (PluginUiModel)}（262.11879.100 实测）。
     * 只按「名字 + 参数个数」取 {@code firstOrNull} 会绑到 {@code PluginUiModel} 那个，{@code invoke(null, host)}
     * 抛 {@code argument type mismatch}，在 2026.2 上表现为「来源写入随机失败」。
     *
     * <p>假门面里 {@code PluginUiModel} 那个重载故意排在前面且调用即抛：判据一旦退回「名字 + 个数」，
     * 这条必红，不依赖 {@code Class.getMethods()} 的偶然顺序。</p>
     */
    @Test
    public void 反射面_门面有两个重载时只绑String形参那个() {
        PluginUpdateSourceSync.Probe probe = probeOf(FakeModernPluginUpdateSourceService.class, MODERN_FACADE_CLASS);
        assertTrue("两个重载并存时也必须探测成功（实得：" + probe + ")", probe instanceof PluginUpdateSourceSync.Probe.Available);

        PluginUpdateSourceSync.setApiFactory(
            () -> probeOf(FakeModernPluginUpdateSourceService.class, MODERN_FACADE_CLASS));
        assertEquals(
            "绑错重载会在 invoke 时抛 argument type mismatch（实得见失败栈）",
            new PluginUpdateSourceSync.Applied(PluginUpdateSourceSync.MARKETPLACE_HOST),
            PluginUpdateSourceSync.apply(null));
    }

    /**
     * 两者皆无：服务在、读写都在，但来源工厂一个都没有（平台又改形态了）。
     * 必须报<b>探测失败</b>（带原因），不许报「平台不支持登记」——本单的假「不支持」正是这么来的。
     */
    @Test
    public void 反射面_两种来源工厂都没有时探测失败而不是不支持() {
        PluginUpdateSourceSync.Probe probe = probeOf(FakeNoFactoryService.class, MISSING_FACADE_CLASS);
        assertTrue("工厂全无应判探测失败（实得：" + probe + ")", probe instanceof PluginUpdateSourceSync.Probe.Failed);
        String reason = ((PluginUpdateSourceSync.Probe.Failed) probe).reason();
        assertTrue("原因要指到卡在哪一步（实得：" + reason + ")", reason.contains("createRepository"));
        assertTrue("原因要带上旧形态方法名（实得：" + reason + ")", reason.contains("createMarketplacePluginUpdateSourceId"));

        PluginUpdateSourceSync.setApiFactory(() -> probeOf(FakeNoFactoryService.class, MISSING_FACADE_CLASS));
        PluginUpdateSourceSync.Outcome outcome = PluginUpdateSourceSync.apply(null);
        assertTrue("必须返回 ProbeFailed（实得：" + outcome + ")", outcome instanceof PluginUpdateSourceSync.ProbeFailed);
        assertEquals(
            "原因要透到 Outcome 上（日志据此打一行有信息量的话）",
            reason,
            ((PluginUpdateSourceSync.ProbeFailed) outcome).reason());
        assertEquals("探测失败也要触发 T6 兜底", 1, initializerCalls);
        assertTrue("一个字都不该写", FakeNoFactoryService.getInstance().writesSnapshot().isEmpty());
    }

    /**
     * 能力开关 {@code isFunctionalitySupported() == false}：平台明说「本版本不支持」——
     * 与「服务类缺失」同档文案，但与探测失败分档，且<b>不尝试写</b>。
     */
    @Test
    public void 能力开关关闭时返回Unsupported且不写入() {
        PluginUpdateSourceSync.Probe probe = probeOf(FakeUnsupportedService.class);
        assertTrue("能力开关 false 应判 Unsupported（实得：" + probe + ")", probe instanceof PluginUpdateSourceSync.Probe.Unsupported);

        PluginUpdateSourceSync.setApiFactory(() -> probeOf(FakeUnsupportedService.class));
        assertEquals(PluginUpdateSourceSync.Unsupported.INSTANCE, PluginUpdateSourceSync.apply(null));
        assertTrue("平台说不支持就别写", FakeUnsupportedService.getInstance().writesSnapshot().isEmpty());
        assertEquals("平台明说不支持，惊动它的初始化器没有意义", 0, initializerCalls);
    }

    /**
     * 能力开关 {@code isFunctionalitySupported() == true}：继续探测。
     * 这条是 T2 的另一半——<b>不许</b>因为工厂方法缺失就报「不支持」（本单根因）。
     */
    @Test
    public void 能力开关开启时工厂缺失仍报探测失败() {
        PluginUpdateSourceSync.Probe probe = probeOf(FakeNoFactoryService.class, MISSING_FACADE_CLASS);
        assertFalse(
            "能力开关为 true 时工厂缺失只能是探测失败，不许报 Unsupported",
            probe instanceof PluginUpdateSourceSync.Probe.Unsupported);
        assertTrue(probe instanceof PluginUpdateSourceSync.Probe.Failed);
    }

    /** 服务类缺失（243 及更早）：真「不支持登记」档，原因带类名。 */
    @Test
    public void 服务类缺失时判Unavailable且原因带类名() {
        PluginUpdateSourceSync.Probe probe = PluginUpdateSourceSync.ReflectiveSourceApi.probe(
            "com.example.NoSuchPluginUpdateSourceService", FakePluginId.class.getName(),
            PluginUpdateSourceSync.ReflectiveSourceApi.SERVICE_FACADE_CLASS);
        assertTrue("类缺失应判 Unavailable（实得：" + probe + ")", probe instanceof PluginUpdateSourceSync.Probe.Unavailable);
        assertTrue(
            "原因要带类名（日志据此定位）：" + ((PluginUpdateSourceSync.Probe.Unavailable) probe).reason(),
            ((PluginUpdateSourceSync.Probe.Unavailable) probe).reason().contains("NoSuchPluginUpdateSourceService"));
    }

    /** marketplace 语义判定（T1）：平台自报 isMarketplace() 优先；拿不到（方法缺失）才退回 host 等价判定。 */
    @Test
    public void 新形态marketplace语义先问平台再退回host等价() {
        PluginUpdateSourceSync.SourceApi api = PluginUpdateSourceSync.ReflectiveSourceApi.create(
            FakeModernPluginUpdateSourceService.class.getName(),
            FakePluginId.class.getName(),
            MODERN_FACADE_CLASS);

        assertNotNull(api);
        String customHost = "https://example.com/plugins/update";
        assertTrue(
            "平台说 marketplace 就按平台（即使 host 是自定义仓库地址）",
            ((PluginUpdateSourceSync.ReflectiveSourceApi) api).isMarketplaceSource(
                new FakePluginUpdateSourceId(customHost, true), customHost));
        assertFalse(
            "平台说不是 marketplace 就不按 host 硬判",
            ((PluginUpdateSourceSync.ReflectiveSourceApi) api).isMarketplaceSource(
                new FakePluginUpdateSourceId(PluginUpdateSourceSync.MARKETPLACE_HOST, false),
                PluginUpdateSourceSync.MARKETPLACE_HOST));
        assertTrue(
            "没有 isMarketplace() 的老形态对象退回 host 等价判定",
            ((PluginUpdateSourceSync.ReflectiveSourceApi) api).isMarketplaceSource(
                new FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST),
                PluginUpdateSourceSync.MARKETPLACE_HOST));
    }

    /** 用 fake 平台类走<b>真实</b>反射链探测（new/old 形态、能力开关都在这里切）。 */
    private static PluginUpdateSourceSync.Probe probeOf(Class<?> serviceClass) {
        return probeOf(serviceClass, PluginUpdateSourceSync.ReflectiveSourceApi.SERVICE_FACADE_CLASS);
    }

    private static PluginUpdateSourceSync.Probe probeOf(Class<?> serviceClass, String facadeClassName) {
        return PluginUpdateSourceSync.ReflectiveSourceApi.probe(
            serviceClass.getName(), FakePluginId.class.getName(), facadeClassName);
    }

    /** 记录写入的 fake 反射面（不碰真实平台服务）。 */
    private static final class FakeApi implements PluginUpdateSourceSync.SourceApi {
        final List<String> writes = new ArrayList<>();
        private String current;
        private final RuntimeException readFailure;
        private final RuntimeException writeFailure;

        FakeApi(String current, RuntimeException readFailure, RuntimeException writeFailure) {
            this.current = current;
            this.readFailure = readFailure;
            this.writeFailure = writeFailure;
        }

        @Override
        public String currentHost() {
            if (readFailure != null) {
                throw readFailure;
            }
            return current;
        }

        @Override
        public void setSource(String host) {
            if (writeFailure != null) {
                throw writeFailure;
            }
            writes.add(host);
            current = host;
        }
    }
}

/** 测试替身：{@code PluginUpdateSource} 形状（{@code getHost()} 供反射读取）。 */
class FakePluginUpdateSource {
    final String host;

    FakePluginUpdateSource(String host) {
        this.host = host;
    }

    public String getHost() {
        return host;
    }
}

/** 测试替身：{@code PluginId} 形状（静态 {@code getId(String)}）。 */
final class FakePluginId {
    final String id;

    private FakePluginId(String id) {
        this.id = id;
    }

    public static FakePluginId getId(String id) {
        return new FakePluginId(id);
    }
}

/**
 * 测试替身：{@code PluginUpdateSourceService} 的 {@code static getInstance()} 形态（真机 263 的主形态），
 * 方法签名与平台逐字对齐（按名字 + 参数个数被反射命中）。
 */
final class FakePluginUpdateSourceService {

    private final Map<String, FakePluginUpdateSource> sources = new LinkedHashMap<>();
    private final List<Map.Entry<String, String>> writes = new ArrayList<>();

    public FakePluginUpdateSource getPluginUpdateSourceId(FakePluginId pluginId) {
        return sources.get(pluginId.id);
    }

    public void setPluginUpdateSourceId(FakePluginId pluginId, FakePluginUpdateSource source) {
        sources.put(pluginId.id, source);
        writes.add(Map.entry(pluginId.id, source.getHost()));
    }

    public FakePluginUpdateSource createMarketplacePluginUpdateSourceId() {
        return new FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST);
    }

    public FakePluginUpdateSource createCustomRepositoryPluginUpdateSourceId(String host) {
        return new FakePluginUpdateSource(host);
    }

    public List<Map.Entry<String, String>> writesSnapshot() {
        return List.copyOf(writes);
    }

    public void resetForTest() {
        sources.clear();
        writes.clear();
    }

    private static final FakePluginUpdateSourceService SHARED = new FakePluginUpdateSourceService();

    public static FakePluginUpdateSourceService getInstance() {
        return SHARED;
    }
}

/** 测试替身：{@code getInstance()} 只在 {@code Companion} 上（无 static）的形态。 */
final class FakeCompanionService {

    private FakePluginUpdateSource source =
        new FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST);

    public FakePluginUpdateSource getPluginUpdateSourceId(FakePluginId pluginId) {
        return source;
    }

    public void setPluginUpdateSourceId(FakePluginId pluginId, FakePluginUpdateSource newSource) {
        source = newSource;
    }

    public FakePluginUpdateSource createMarketplacePluginUpdateSourceId() {
        return new FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST);
    }

    public FakePluginUpdateSource createCustomRepositoryPluginUpdateSourceId(String host) {
        return new FakePluginUpdateSource(host);
    }

    private static final FakeCompanionService SHARED = new FakeCompanionService();

    public static FakeCompanionService getInstance() {
        return SHARED;
    }
}

/** 测试替身：写侧方法缺失（{@code setPluginUpdateSourceId} 不在）——能力探测必须判不可用。 */
final class FakeNoWriteService {

    public FakePluginUpdateSource getPluginUpdateSourceId(FakePluginId pluginId) {
        return null;
    }

    private static final FakeNoWriteService SHARED = new FakeNoWriteService();

    public static FakeNoWriteService getInstance() {
        return SHARED;
    }
}

/**
 * 测试替身：{@code PluginUpdateSourceId} 形状（{@code getHost()} + {@code isMarketplace()}；262.13 / 263 两个方法都在）。
 *
 * <p>{@code marketplaceAsked} 是「新形态不许靠字符串比 marketplace」这条的守卫读数。</p>
 */
class FakePluginUpdateSourceId {
    private final String host;
    private final boolean marketplace;
    int marketplaceAsked;

    FakePluginUpdateSourceId(String host, boolean marketplace) {
        this.host = host;
        this.marketplace = marketplace;
    }

    public String getHost() {
        return host;
    }

    public boolean isMarketplace() {
        marketplaceAsked++;
        return marketplace;
    }
}

/**
 * 测试替身：<b>2026.2 全线</b>的服务类形态（按 {@code IU-262.13037.15} = 2026.2.6 的方法表逐字对齐）。
 *
 * <p>读写都在、{@code isFunctionalitySupported()} 也有；{@code createMarketplacePluginUpdateSourceId} /
 * {@code createCustomRepositoryPluginUpdateSourceId} <b>整个没有</b>——来源对象只能经文件门面
 * {@code FakeModernSourceFacadeKt}（{@code createRepository(String)}）造。</p>
 */
final class FakeModernPluginUpdateSourceService {

    private final Map<String, FakePluginUpdateSourceId> sources = new LinkedHashMap<>();
    private final List<Map.Entry<String, FakePluginUpdateSourceId>> writes = new ArrayList<>();

    public FakePluginUpdateSourceId getPluginUpdateSourceId(FakePluginId pluginId) {
        return sources.get(pluginId.id);
    }

    public void setPluginUpdateSourceId(FakePluginId pluginId, FakePluginUpdateSourceId source) {
        sources.put(pluginId.id, source);
        writes.add(Map.entry(pluginId.id, source));
    }

    public List<Map.Entry<String, FakePluginUpdateSourceId>> writesSnapshot() {
        return List.copyOf(writes);
    }

    public void resetForTest() {
        sources.clear();
        writes.clear();
    }

    private static final FakeModernPluginUpdateSourceService SHARED = new FakeModernPluginUpdateSourceService();

    public static FakeModernPluginUpdateSourceService getInstance() {
        return SHARED;
    }

    public static boolean isFunctionalitySupported() {
        return true;
    }
}

/**
 * 测试替身：读写有、能力开关为 {@code true}，但<b>来源工厂一个都没有</b>（平台再改一次形态的假设形态）。
 * 用途：钉住「能力开关为 true 时工厂缺失只能是探测失败，不许报不支持」。
 */
final class FakeNoFactoryService {

    private final List<Map.Entry<String, FakePluginUpdateSource>> writes = new ArrayList<>();

    public FakePluginUpdateSource getPluginUpdateSourceId(FakePluginId pluginId) {
        return null;
    }

    public void setPluginUpdateSourceId(FakePluginId pluginId, FakePluginUpdateSource source) {
        writes.add(Map.entry(pluginId.id, source));
    }

    public List<Map.Entry<String, FakePluginUpdateSource>> writesSnapshot() {
        return List.copyOf(writes);
    }

    private static final FakeNoFactoryService SHARED = new FakeNoFactoryService();

    public static FakeNoFactoryService getInstance() {
        return SHARED;
    }

    public static boolean isFunctionalitySupported() {
        return true;
    }
}

/**
 * 测试替身：平台自报能力关闭（{@code isFunctionalitySupported() == false}），其余方法齐全。
 *
 * <p>工厂方法<b>故意保留可用</b>：这样「摘掉能力开关判据」时本用例会走到写入成功，
 * 反向验证才真的会变红（若工厂也缺，摘掉判据后仍失败，用例就假绿了）。</p>
 */
final class FakeUnsupportedService {

    private final List<Map.Entry<String, FakePluginUpdateSource>> writes = new ArrayList<>();

    public FakePluginUpdateSource getPluginUpdateSourceId(FakePluginId pluginId) {
        return null;
    }

    public void setPluginUpdateSourceId(FakePluginId pluginId, FakePluginUpdateSource source) {
        writes.add(Map.entry(pluginId.id, source));
    }

    public FakePluginUpdateSource createMarketplacePluginUpdateSourceId() {
        return new FakePluginUpdateSource(PluginUpdateSourceSync.MARKETPLACE_HOST);
    }

    public FakePluginUpdateSource createCustomRepositoryPluginUpdateSourceId(String host) {
        return new FakePluginUpdateSource(host);
    }

    public List<Map.Entry<String, FakePluginUpdateSource>> writesSnapshot() {
        return List.copyOf(writes);
    }

    private static final FakeUnsupportedService SHARED = new FakeUnsupportedService();

    public static FakeUnsupportedService getInstance() {
        return SHARED;
    }

    public static boolean isFunctionalitySupported() {
        return false;
    }
}
