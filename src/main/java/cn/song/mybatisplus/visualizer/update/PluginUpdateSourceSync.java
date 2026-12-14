package cn.song.mybatisplus.visualizer.update;

import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 平台「插件更新来源」记账同步（T-UpdateSource T1 / T6，计划 §2.2、§2.4、§五）。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>IDEA 2025+ 给「每个插件从哪儿更新」立了一条显式记账，落盘在 {@code <config>/options/pluginUpdateSources.xml}。
 * 插件页的黄字「无法更新插件。请选择其安装来源以接收更新」只有**一个**判据
 * （{@code PluginUpdateSourceService.isMissingPluginUpdateSource} → {@code PluginUtils.isUpdateable && getPluginUpdateSourceId(id) == null}）：
 * 该文件里没有这个 pluginId 的条目。</p>
 *
 * <p>平台只在两个时机补记：启动时的「来源初始化」活动（{@code PluginUpdateSourceInitializer}），以及它自己发起的
 * 更新检查（查到 Marketplace 有这个 id 才补）。本插件的自研安装器直接往 {@code plugins/} 写目录，**绕过平台的
 * 安装流程**，所以装完那一刻账本是空的 → 黄字出现，直到平台某次自愈（真机时间线：13:17 黄字 →
 * 13:42:59 平台自己写条目 → 13:44:22 落盘，见计划 §2.5）。</p>
 *
 * <p>本类把「补账」变成安装收尾的一步：装完立刻写，不等平台时机（A 案）。写失败/服务缺失时再反射触发
 * 平台自己的初始化（C 案，T6）——两条都失败也不影响安装，只是回到「等平台自愈」。</p>
 *
 * <h2>反射面收敛</h2>
 *
 * <p>{@code PluginUpdateSourceService} 在 {@code intellij.platform.ide.impl.jar} 且标 {@code @ApiStatus.Internal}——没有稳定
 * API，只能在 {@link ReflectiveSourceApi} 里全链反射：</p>
 * <ul>
 * - {@code getInstance()}：{@code @JvmStatic} 静态形态与 Kotlin {@code Companion} 字段形态都试（再退 {@code INSTANCE} 字段）；
 * - {@code PluginId}：{@code PluginId.getId(String)}（同为静态/Companion 两形态，末位退 {@code PluginId(String)} 构造器）；
 * - **造来源对象两形态并存**（T-SourceProbe262 T1）：旧形态是服务类上的
 *   {@code createMarketplacePluginUpdateSourceId()} / {@code createCustomRepositoryPluginUpdateSourceId(String)}；
 *   新形态是文件级门面 {@code PluginUpdateSourceServiceImplKt.createRepository(String)}（{@code public static}）。
 *   版本边界（逐版扫 {@code ide-impl.jar} 实测，非文档推断）：**2026.2 全线**服务类上两个 {@code create*} 都是
 *   **0 命中**，来源对象只由门面造；**2026.3**（263.7307.200）两种都在；**243** 连服务类都没有。
 *   **两者都要支持**，顺序是「旧 → 新 → 都没有才算无能力」——只认新形态会打断 263 与 243~262.1x，
 *   只认旧形态正是本单在 2026.2 全线失效的原因；
 * - {@code setPluginUpdateSourceId(PluginId, PluginUpdateSource)} 写；{@code getPluginUpdateSourceId(PluginId)} 读。
 * </ul>
 *
 * <p>方法按**名字 + 参数个数**查找，不解析参数类型（{@code PluginId} / {@code PluginUpdateSource} 跨版本是类还是接口
 * 不必知道）。**服务类缺失 / 能力开关关闭 → {@link Outcome.Unavailable} / {@link Outcome.Unsupported}**；
 * 类在但对不上方法形态 → {@link Outcome.ProbeFailed}（带原因，见下）。读侧与写侧同为必需项
 * （{@code getPluginUpdateSourceId} 缺失时 {@code currentHost()} 恒 null，无法判「已登记」，等于每次安装都重写）。</p>
 *
 * <h2>失败语义</h2>
 *
 * <p>本类是**安装收尾的附加动作**：任何异常都收敛成 {@link Outcome}，绝不外抛（T2 的调用方据此不把安装判失败）。
 * 反射链的 {@code NoClassDefFoundError}（LinkageError）也在此收口——243 平台上「服务缺失」正是这个形态，
 * 让它逃出去会把「来源记账不支持」升级成「安装失败」。失败只记 {@code LOG.info}，同类失败一个会话只记一条
 * （{@link #logOnce}），避免每次安装刷屏。</p>
 *
 * <h2>测试缝</h2>
 *
 * <p>{@link #apiFactory}（反射面探测，返回 {@link Probe}）与 {@link #initializerInvoker}（T6 兜底）可注入，单测**不依赖真实
 * IDE 平台**：fake 探测覆盖「有服务 / 无服务 / 读抛 / 写抛」四态，另有 fake 平台类走真实反射链——
 * 其中包括**新旧两种来源工厂形态**、两者皆无、能力开关关闭四组契约守卫（T-SourceProbe262 T4）。
 * 调用方放后台线程即可（本类不做 EDT 判定，也不读写 UI）。</p>
 */
public final class PluginUpdateSourceSync {

    private static final Logger LOG = Logger.getInstance(PluginUpdateSourceSync.class);

    private PluginUpdateSourceSync() {
    }

    /**
     * Marketplace 的更新来源 host：平台 {@code Repository(host=…)} 的原值（无尾斜杠，真机
     * {@code pluginUpdateSources.xml} 逐字如此）。未配自定义仓库时来源落这里（计划 §4.1）。
     */
    public static final String MARKETPLACE_HOST = "https://plugins.jetbrains.com/pluginManager";

    /** 自定义插件仓库 host 的系统属性（沙盒/内测仓库验证用；空白视为未设置）。 */
    public static final String REPO_HOST_PROPERTY = "mpvs.update.repo.host";

    /** {@link #apply} 的结果：调用方按态分流（成功 → 无黄字；不可用/不支持/探测失败 → T6 兜底已尝试过）。 */
    public sealed interface Outcome permits Outcome.Applied, Outcome.AlreadySet, Outcome.Unavailable,
        Outcome.Unsupported, Outcome.ProbeFailed, Outcome.Failed {
    }

    /** 本次写入了来源记账，{@code host()} 为写入值。 */
    public record Applied(@NotNull String host) implements Outcome {
    }

    /** 已有登记且与目标一致，未重复写入（平台只在值变化时落盘）。 */
    public record AlreadySet(@NotNull String host) implements Outcome {
    }

    /** 平台没有该服务（类缺失，如 243 及更早），无从记账——真「这个 IDE 版本不支持登记」。 */
    public static final class Unavailable implements Outcome {

        public static final Unavailable INSTANCE = new Unavailable();

        private Unavailable() {
        }
    }

    /**
     * 服务在，但平台自报能力关闭（静态 {@code isFunctionalitySupported()} 返回 false，T-SourceProbe262 T2）。
     */
    public static final class Unsupported implements Outcome {

        public static final Unsupported INSTANCE = new Unsupported();

        private Unsupported() {
        }
    }

    /**
     * 服务在、能力开关没关，但反射面绑不上（实例 / {@code PluginId} / 读写方法 / 来源工厂对不上，
     * T-SourceProbe262 T1、T3）。
     */
    public record ProbeFailed(@NotNull String reason) implements Outcome {
    }

    /** 平台有服务但读写失败（只记一条 info 日志，不影响安装）。 */
    public record Failed(@NotNull String reason) implements Outcome {
    }

    /**
     * 反射面探测结果（T-SourceProbe262 T1 / T2）：把「卡在哪一步」带出来。
     */
    sealed interface Probe permits Probe.Available, Probe.Unavailable, Probe.Unsupported, Probe.Failed {
    }

    /** 绑定成功。 */
    record Available(SourceApi api) implements Probe {
    }

    /** 服务类缺失（{@code reason} 说明缺哪个类/为什么加载不到）。 */
    record Unavailable(String reason) implements Probe {
    }

    /** 平台自报能力关闭（{@code reason} 带方法名与返回值）。 */
    record Unsupported(String reason) implements Probe {
    }

    /** 绑定失败（{@code reason} 说明卡在哪一步）。 */
    record Failed(String reason) implements Probe {
    }

    /**
     * 来源记账的反射面：生产实现是 {@link ReflectiveSourceApi}（真反射），单测注入 fake。
     */
    interface SourceApi {

        /** 已登记来源的 host；未登记或读不到 → null。 */
        @Nullable
        String currentHost();

        /** 写入来源：host 等于 {@link #MARKETPLACE_HOST} 时用 Marketplace 来源，否则用自定义仓库来源。 */
        void setSource(@NotNull String host);
    }

    /** 测试缝：反射面探测（返回 {@code Unavailable} = 平台无该服务）。 */
    private static volatile ProbeFactory apiFactory = ReflectiveSourceApi::probe;

    /** 探测函数形态。 */
    public interface ProbeFactory {
        @NotNull
        Probe probe();
    }

    /** 测试缝：T6 兜底的实际动作（返回是否真的触发了平台初始化）。 */
    private static volatile java.util.function.BooleanSupplier initializerInvoker =
        () -> ReflectiveSourceApi.triggerPlatformInitialization();

    /** 一个会话内各类失败只记一条 info 的分类键。 */
    private static final Set<String> loggedCategories = ConcurrentHashMap.newKeySet();

    /** T6 兜底一个会话只尝试一次（写失败可能反复发生，反复触发平台初始化会真的刷屏）。 */
    private static final AtomicBoolean initializerAttempted = new AtomicBoolean(false);

    private static final String KEY_PROBE = "probe";
    private static final String KEY_UNAVAILABLE = "unavailable";
    private static final String KEY_UNSUPPORTED = "unsupported";
    private static final String KEY_PROBE_FAILED = "probe-failed";
    private static final String KEY_READ = "read";
    private static final String KEY_WRITE = "write";
    private static final String KEY_APPLY = "apply";
    private static final String KEY_INITIALIZER = "initializer";
    private static final String KEY_INITIALIZER_MISSING = "initializer-missing";

    /** 测试缝（包内）：注入探测实现。 */
    static void setApiFactory(@NotNull ProbeFactory factory) {
        apiFactory = factory;
    }

    /** 测试缝（包内）：注入 T6 兜底动作。 */
    static void setInitializerInvoker(@NotNull java.util.function.BooleanSupplier invoker) {
        initializerInvoker = invoker;
    }

    /** 测试缝：还原默认反射面与一次性状态（跨用例隔离）。 */
    static void resetForTest() {
        apiFactory = ReflectiveSourceApi::probe;
        initializerInvoker = () -> ReflectiveSourceApi.triggerPlatformInitialization();
        loggedCategories.clear();
        initializerAttempted.set(false);
    }

    /** 测试缝：T6 兜底是否已被本会话尝试过。 */
    static boolean initializerAttemptedForTest() {
        return initializerAttempted.get();
    }

    /**
     * 把本插件的更新来源记账同步到平台（安装收尾调用，放后台线程）。
     *
     * @param preferredHost 目标 host；null/空白 → {@link #MARKETPLACE_HOST}。默认取
     *     {@link #configuredRepoHost()}（系统属性 {@code mpvs.update.repo.host}）。
     * @return 各态之一；**不抛异常**。得到 {@code Unavailable} / {@code ProbeFailed} /
     *     {@code Failed} 时已顺手尝试 T6 兜底（反射触发平台自己的来源初始化），但返回值仍是原语义，
     *     不因兜底成功而变成成功——兜底是异步联网动作，成功与否无从在调用点判定。
     *     {@code Unsupported} 不触发兜底：平台自报能力关闭，惊动它的初始化器只会多一条无意义日志。
     */
    @NotNull
    public static Outcome apply(@Nullable String preferredHost) {
        return apply(preferredHost, configuredRepoHost());
    }

    /** Kotlin 默认参数等价重载：preferredHost 缺省 {@link #configuredRepoHost()}。 */
    @NotNull
    public static Outcome apply() {
        return apply(configuredRepoHost());
    }

    /** 重载形态：显式拆分 preferredHost 与默认值求值时机（对齐 Kotlin 默认参数语义）。 */
    @NotNull
    private static Outcome apply(@Nullable String preferredHost, @Nullable String ignoredDefault) {
        String target = decideHost(preferredHost);
        Outcome outcome;
        try {
            outcome = sync(target);
        } catch (Throwable failure) {
            logOnce(KEY_APPLY, "plugin update source sync failed — " + reasonOf(failure));
            outcome = new Failed(reasonOf(failure));
        }
        if (outcome instanceof Failed || outcome instanceof Unavailable || outcome instanceof ProbeFailed) {
            enforcePlatformInitialization();
        }
        return outcome;
    }

    /** 平台当前登记的来源 host（未登记/服务缺失/读失败 → null）。 */
    @Nullable
    public static String currentHost() {
        Probe probe;
        try {
            probe = apiFactory.probe();
        } catch (Throwable failure) {
            logOnce(KEY_PROBE, "plugin update source service probe failed — " + reasonOf(failure));
            return null;
        }
        if (!(probe instanceof Available available)) return null;
        try {
            return available.api().currentHost();
        } catch (Throwable failure) {
            logOnce(KEY_READ, "read plugin update source failed — " + reasonOf(failure));
            return null;
        }
    }

    /**
     * 来源决策（纯函数，计划 T3）：自定义仓库 host 优先，空白回落 {@link #MARKETPLACE_HOST}。
     *
     * <p>归一化只做两件事——去首尾空白、去尾斜杠：平台条目里 Marketplace 那条就是无尾斜杠形态，
     * 两边口径统一后「已登记」判定才不会因为用户多打一个 {@code /} 而每次重写。</p>
     *
     * <p>**保守策略（计划 §4.1）**：没配自定义仓库时不硬造 host，直接落 Marketplace——写一条平台
     * 查不到的来源，行为未取证（计划 P-1）。</p>
     */
    @NotNull
    static String decideHost(@Nullable String preferredHost) {
        String raw = preferredHost == null ? "" : preferredHost.trim();
        if (raw.isEmpty()) return MARKETPLACE_HOST;
        String stripped = stripTrailing(raw, '/');
        // 只剩 scheme 的畸形值（如 "https://"）当空白处理，别把 "https:" 写进账本
        if (stripped.isEmpty() || stripped.endsWith(":")) return MARKETPLACE_HOST;
        return stripped;
    }

    /** 自定义仓库 host（系统属性覆盖；空白/读取失败 → null = 未配置）。 */
    @Nullable
    static String configuredRepoHost() {
        try {
            String value = System.getProperty(REPO_HOST_PROPERTY);
            if (value == null) return null;
            String trimmed = value.trim();
            return trimmed.isEmpty() ? null : trimmed;
        } catch (Throwable e) {
            return null;
        }
    }

    /** host 等价判定（首尾空白/尾斜杠不计差异）；两侧都为空视为等价。 */
    static boolean sameHost(@Nullable String left, @Nullable String right) {
        String l = normalizeHost(left);
        String r = normalizeHost(right);
        return l == null ? r == null : l.equals(r);
    }

    /**
     * T6 兜底：反射触发平台自己的来源初始化（{@code PluginUpdateSourceInitializer.initialize()} /
     * {@code enforceInitialization()}）。类缺失/方法缺失一律静默；一个会话只尝试一次。
     *
     * @return 是否真的调到了平台方法（单测在无平台环境下恒为 false，属预期）。
     */
    static boolean enforcePlatformInitialization() {
        if (!initializerAttempted.compareAndSet(false, true)) return false;
        boolean triggered;
        try {
            triggered = initializerInvoker.getAsBoolean();
        } catch (Throwable failure) {
            logOnce(KEY_INITIALIZER, "platform update source initialization failed — " + reasonOf(failure));
            triggered = false;
        }
        if (triggered) {
            LOG.info("platform update source initialization triggered as fallback");
        } else {
            logOnce(KEY_INITIALIZER_MISSING,
                "platform update source initializer unavailable — leave bookkeeping to the platform");
        }
        return triggered;
    }

    // ---------- 内部实现 ----------

    @NotNull
    private static Outcome sync(@NotNull String target) {
        // 探测本身炸了（反射面实现缺陷，不该发生）：按「拿不到服务」收口，但原因照旧进日志
        Probe probe;
        try {
            probe = apiFactory.probe();
        } catch (Throwable failure) {
            probe = new Probe.Unavailable(reasonOf(failure));
        }
        SourceApi api;
        if (probe instanceof Available available) {
            api = available.api();
        } else if (probe instanceof Probe.Unavailable unavailable) {
            logOnce(KEY_UNAVAILABLE,
                "plugin update source service unavailable — " + unavailable.reason() + " — skip update source bookkeeping");
            return Unavailable.INSTANCE;
        } else if (probe instanceof Probe.Unsupported unsupported) {
            logOnce(KEY_UNSUPPORTED,
                "plugin update source functionality not supported by this IDE build — " + unsupported.reason()
                    + " — skip update source bookkeeping");
            return Unsupported.INSTANCE;
        } else if (probe instanceof Probe.Failed failed) {
            // 这条是 T-SourceProbe262 的现场：平台把来源工厂撤了/换了形态时，
            // 日志必须说清卡在哪一步（此前这里只有一句无 detail 的 info）
            logOnce(KEY_PROBE_FAILED,
                "plugin update source probe failed — " + failed.reason() + " — skip update source bookkeeping");
            return new ProbeFailed(failed.reason());
        } else {
            return Unavailable.INSTANCE;
        }

        String current;
        try {
            current = api.currentHost();
        } catch (Throwable failure) {
            // 读不到就当「未登记」：宁可多写一次，也不要因为读侧坏了留着黄字
            logOnce(KEY_READ, "read plugin update source failed — " + reasonOf(failure));
            current = null;
        }
        if (current != null && sameHost(current, target)) {
            LOG.info("plugin update source already set: " + target);
            return new AlreadySet(target);
        }

        try {
            api.setSource(target);
            LOG.info("plugin update source set: " + target + " (previous=" + (current == null ? "<none>" : current) + ")");
            return new Applied(target);
        } catch (Throwable failure) {
            logOnce(KEY_WRITE, "set plugin update source failed — " + reasonOf(failure));
            return new Failed(reasonOf(failure));
        }
    }

    @Nullable
    private static String normalizeHost(@Nullable String host) {
        if (host == null) return null;
        return stripTrailing(host.trim(), '/');
    }

    /** 去掉尾部的指定字符（等价 Kotlin {@code trimEnd(char)}）。 */
    @NotNull
    private static String stripTrailing(@NotNull String s, char c) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == c) {
            end--;
        }
        return s.substring(0, end);
    }

    /** 异常 → 一行原因（反射链先解包 {@code InvocationTargetException}，否则只剩一句 "null"）。 */
    @NotNull
    private static String reasonOf(@NotNull Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof InvocationTargetException ite && ite.getTargetException() != null) {
            cause = ite.getTargetException();
        }
        String message = cause.getMessage();
        return message != null && !message.isBlank() ? message : cause.getClass().getSimpleName();
    }

    /** 同类失败一个会话只记一条（安装收尾会被反复调用，逐次 info 会刷屏）。 */
    private static void logOnce(@NotNull String category, @NotNull String message) {
        if (loggedCategories.add(category)) LOG.info(message);
    }

    /**
     * {@link SourceApi} 的反射实现（平台内部 API 唯一收口点，计划 T1）。
     *
     * <p>平台类/方法全按 FQN 与「名字 + 参数个数」查找，**不** import 任何
     * {@code com.intellij.openapi.updateSettings.impl.*} 类型——263 与后续版本的签名差异只需改本类一处。</p>
     */
    static final class ReflectiveSourceApi implements SourceApi {

        private static final Logger LOG = Logger.getInstance(ReflectiveSourceApi.class);

        /** 平台来源服务（{@code intellij.platform.ide.impl.jar}，{@code @ApiStatus.Internal}）。 */
        static final String SERVICE_CLASS = "com.intellij.openapi.updateSettings.impl.PluginUpdateSourceService";

        /**
         * 来源工厂门面（2026.2 全线的**唯一**来源工厂形态，{@code public static createRepository(String)}）。
         */
        static final String SERVICE_FACADE_CLASS =
            "com.intellij.openapi.updateSettings.impl.PluginUpdateSourceServiceImplKt";

        /** 插件 id 类型（{@code PluginId.getId(String)} 造实例）。 */
        static final String PLUGIN_ID_CLASS = "com.intellij.openapi.extensions.PluginId";

        /** 平台自己的来源初始化活动（T6 兜底）。 */
        static final String INITIALIZER_CLASS =
            "com.intellij.openapi.updateSettings.impl.PluginUpdateSourceInitializer";

        /** 真机日志里 {@code Repository(host=…)} 的 toString 形态（{@code hostOf} 末位兜底）。 */
        private static final Pattern HOST_IN_TO_STRING = Pattern.compile("host=([^,)\\s]+)");

        /** {@code initialize} 优先（幂等、平台常规入口），{@code enforceInitialization} 兜底。 */
        private static final List<String> INITIALIZER_METHODS = List.of("initialize", "enforceInitialization");

        private final Object service;
        private final Object pluginId;
        private final Method readMethod;
        private final Method writeMethod;
        private final SourceFactory sourceFactory;

        private ReflectiveSourceApi(Object service, Object pluginId, Method readMethod, Method writeMethod,
                                    SourceFactory sourceFactory) {
            this.service = service;
            this.pluginId = pluginId;
            this.readMethod = readMethod;
            this.writeMethod = writeMethod;
            this.sourceFactory = sourceFactory;
        }

        @Override
        @Nullable
        public String currentHost() {
            Object source;
            try {
                source = readMethod.invoke(service, pluginId);
            } catch (Throwable e) {
                throw wrap(e);
            }
            if (source == null) return null;
            return hostOf(source);
        }

        @Override
        public void setSource(@NotNull String host) {
            Object source;
            try {
                source = sourceFactory.create(service, host);
            } catch (Throwable e) {
                throw wrap(e);
            }
            if (source == null) {
                throw new IllegalStateException("平台未返回 PluginUpdateSource 实例（host=" + host + "）");
            }
            // 新形态只有一个工厂（createRepository(String)），marketplace 语义**不靠 host 字符串断言**：
            // 造出来先问平台（isMarketplace()），问不到才退回 host 等价判定（零劣化）。
            if (sourceFactory instanceof SourceFactory.Repository) {
                boolean byHost = sameHost(host, MARKETPLACE_HOST);
                Boolean byPlatform = marketplaceVerdictOf(source);
                if (byPlatform != null && byPlatform != byHost) {
                    LOG.info(
                        "plugin update source shape mismatch: host=" + host + " platformSaysMarketplace=" + byPlatform
                            + " hostSaysMarketplace=" + byHost + " — writing anyway");
                }
            }
            try {
                writeMethod.invoke(service, pluginId, source);
            } catch (Throwable e) {
                throw wrap(e);
            }
        }

        /** 反射异常统一转成 RuntimeException，让上层 runCatching 收口。 */
        private static RuntimeException wrap(Throwable e) {
            Throwable cause = e;
            if (e instanceof InvocationTargetException ite && ite.getTargetException() != null) {
                cause = ite.getTargetException();
            }
            return cause instanceof RuntimeException re ? re : new RuntimeException(cause);
        }

        /**
         * marketplace 语义判定（T1）：平台自报 {@code isMarketplace()} 优先，拿不到（方法缺失/抛异常）
         * 退回 {@link #sameHost} 的 host 等价判定。
         */
        boolean isMarketplaceSource(@NotNull Object source, @NotNull String host) {
            Boolean verdict = marketplaceVerdictOf(source);
            return verdict != null ? verdict : sameHost(host, MARKETPLACE_HOST);
        }

        /** 平台自报的 marketplace 语义；方法缺失/抛异常 → null（= 平台没这条信息）。 */
        @Nullable
        private static Boolean marketplaceVerdictOf(@NotNull Object source) {
            try {
                Object result = source.getClass().getMethod("isMarketplace").invoke(source);
                return result instanceof Boolean b ? b : null;
            } catch (Throwable e) {
                return null;
            }
        }

        /** 来源对象的 host：优先 {@code getHost()}，退 {@code host} 字段，末位解析 toString。 */
        @Nullable
        private static String hostOf(@NotNull Object source) {
            try {
                Object result = source.getClass().getMethod("getHost").invoke(source);
                if (result instanceof String s) return s;
            } catch (Throwable ignored) {
                // 走下一条路径
            }
            try {
                Field field = source.getClass().getDeclaredField("host");
                field.setAccessible(true);
                Object result = field.get(source);
                if (result instanceof String s) return s;
            } catch (Throwable ignored) {
                // 走下一条路径
            }
            Matcher matcher = HOST_IN_TO_STRING.matcher(source.toString());
            return matcher.find() ? matcher.group(1) : null;
        }

        /**
         * 造来源对象的平台形态（T-SourceProbe262 T1，两版并存）。
         */
        private sealed interface SourceFactory {
            /** 按目标 host 造来源对象；返回 null = 平台没返回实例。 */
            @Nullable
            Object create(@NotNull Object service, @NotNull String host) throws Exception;

            /** 旧形态：两个 {@code create*} 都在服务类上。 */
            final class Legacy implements SourceFactory {
                private final Method createMarketplace;
                private final Method createCustomRepository;

                Legacy(Method createMarketplace, Method createCustomRepository) {
                    this.createMarketplace = createMarketplace;
                    this.createCustomRepository = createCustomRepository;
                }

                @Override
                public Object create(@NotNull Object service, @NotNull String host) throws Exception {
                    if (sameHost(host, MARKETPLACE_HOST)) {
                        return createMarketplace.invoke(service);
                    }
                    return createCustomRepository.invoke(service, host);
                }
            }

            /** 新形态：文件门面 {@code createRepository(String)}。 */
            final class Repository implements SourceFactory {
                private final Method createRepository;

                Repository(Method createRepository) {
                    this.createRepository = createRepository;
                }

                @Override
                public Object create(@NotNull Object service, @NotNull String host) throws Exception {
                    return createRepository.invoke(null, host);
                }
            }
        }

        /**
         * 探测并绑定平台服务（T-SourceProbe262 T1 / T2），失败原因随结果带出。
         */
        @NotNull
        static Probe probe(@NotNull String serviceClassName, @NotNull String pluginIdClassName,
                           @NotNull String facadeClassName) {
            ClassLoader loader = ReflectiveSourceApi.class.getClassLoader();
            Class<?> serviceClass;
            try {
                serviceClass = Class.forName(serviceClassName, false, loader);
            } catch (Throwable failure) {
                // 类缺失 = 平台真没有这个服务（243 及更早，或 FQN 变了）——「不支持登记」档
                return new Probe.Unavailable(serviceClassName + " 加载不到（" + describe(failure) + "）");
            }
            // 平台自报的能力开关（262.13 / 263 有）：false 就是平台明说不行，别再猜方法形态；
            // true 或缺失都继续往下探——**绝不许**因为工厂方法缺失在这里报「不支持」。
            if (Boolean.FALSE.equals(functionalitySupported(serviceClass))) {
                return new Probe.Unsupported(serviceClassName + ".isFunctionalitySupported() == false");
            }
            Object service;
            try {
                service = instanceOf(serviceClass);
            } catch (Throwable failure) {
                return new Probe.Failed(serviceClassName + " 取不到服务实例（" + describe(failure) + "）");
            }
            if (service == null) {
                return new Probe.Failed(serviceClassName + " 取不到服务实例（无静态 getInstance()/Companion/INSTANCE 字段）");
            }
            Object pluginId;
            try {
                pluginId = pluginIdOf(pluginIdClassName, UpdateSource.PLUGIN_ID, loader);
            } catch (Throwable failure) {
                return new Probe.Failed(pluginIdClassName + " 造不出插件 id（" + describe(failure) + "）");
            }
            if (pluginId == null) {
                return new Probe.Failed(pluginIdClassName + " 造不出插件 id（无静态 getId(String)，也无 (String) 构造器）");
            }
            // 读写两件套同为必需项：读侧缺失就无法判「已登记」，等于每次安装都重写一遍
            Method writeMethod = methodOf(serviceClass, "setPluginUpdateSourceId", 2, false);
            if (writeMethod == null) {
                return new Probe.Failed(serviceClassName + " 缺 setPluginUpdateSourceId/2");
            }
            Method readMethod = methodOf(serviceClass, "getPluginUpdateSourceId", 1, false);
            if (readMethod == null) {
                return new Probe.Failed(serviceClassName + " 缺 getPluginUpdateSourceId/1");
            }
            SourceFactory factory = sourceFactoryOf(serviceClass, facadeClassName);
            if (factory == null) {
                return new Probe.Failed(
                    serviceClassName + " 上无 createMarketplacePluginUpdateSourceId /"
                        + " createCustomRepositoryPluginUpdateSourceId，" + facadeClassName + " 上也无"
                        + " createRepository(String) — 平台改过来源工厂形态，本插件这一版还不认识");
            }
            return new Available(new ReflectiveSourceApi(service, pluginId, readMethod, writeMethod, factory));
        }

        /** Kotlin 默认参数等价重载（生产入口）。 */
        @NotNull
        static Probe probe() {
            return probe(SERVICE_CLASS, PLUGIN_ID_CLASS, SERVICE_FACADE_CLASS);
        }

        /**
         * 探测并绑定平台服务（兼容入口：只取成功态）。
         *
         * @return null = 拿不到反射面（真无能力**或**探测失败）；需要原因时用 {@link #probe()}
         */
        @Nullable
        static SourceApi create(@NotNull String serviceClassName, @NotNull String pluginIdClassName,
                                @NotNull String facadeClassName) {
            Probe result = probe(serviceClassName, pluginIdClassName, facadeClassName);
            return result instanceof Available available ? available.api() : null;
        }

        /**
         * T6 兜底：调用平台自己的来源初始化。先试静态 {@code initialize()} / {@code enforceInitialization()}，
         * 再试 {@code Companion} / {@code INSTANCE} 上的同名实例方法。类或方法缺失 → false（静默）。
         */
        static boolean triggerPlatformInitialization(@NotNull String initializerClassName) {
            try {
                ClassLoader loader = ReflectiveSourceApi.class.getClassLoader();
                Class<?> initializerClass = Class.forName(initializerClassName, false, loader);
                Object instance = instanceOf(initializerClass);
                for (String name : INITIALIZER_METHODS) {
                    Method staticMethod = methodOf(initializerClass, name, 0, true);
                    if (staticMethod != null) {
                        staticMethod.invoke(null);
                        return true;
                    }
                    if (instance == null) continue;
                    Method instanceMethod = methodOf(instance.getClass(), name, 0, false);
                    if (instanceMethod != null) {
                        instanceMethod.invoke(instance);
                        return true;
                    }
                }
                return false;
            } catch (Throwable e) {
                return false;
            }
        }

        /** Kotlin 默认参数等价重载。 */
        static boolean triggerPlatformInitialization() {
            return triggerPlatformInitialization(INITIALIZER_CLASS);
        }

        /** 按名字 + 参数个数找方法（不解析参数类型，跨版本类/接口形态都能命中）。 */
        @Nullable
        private static Method methodOf(@NotNull Class<?> clazz, @NotNull String name, int arity, boolean staticOnly) {
            for (Method candidate : clazz.getMethods()) {
                if (candidate.getName().equals(name) && candidate.getParameterCount() == arity
                    && (!staticOnly || Modifier.isStatic(candidate.getModifiers()))) {
                    return candidate;
                }
            }
            return null;
        }

        /**
         * 平台能力开关（静态 {@code isFunctionalitySupported()}，262.13 / 263 实测有）。
         *
         * @return null = 平台没这个方法或调用失败（= 未知，继续按方法形态探测）
         */
        @Nullable
        private static Boolean functionalitySupported(@NotNull Class<?> serviceClass) {
            try {
                Method method = methodOf(serviceClass, "isFunctionalitySupported", 0, true);
                if (method == null) return null;
                Object result = method.invoke(null);
                return result instanceof Boolean b ? b : null;
            } catch (Throwable e) {
                return null;
            }
        }

        /**
         * 来源工厂探测（T1，顺序固定）：旧形态 → 新形态 → null（真没有）。
         */
        @Nullable
        private static SourceFactory sourceFactoryOf(@NotNull Class<?> serviceClass, @NotNull String facadeClassName) {
            Method legacyMarketplace = methodOf(serviceClass, "createMarketplacePluginUpdateSourceId", 0, false);
            Method legacyCustom = methodOf(serviceClass, "createCustomRepositoryPluginUpdateSourceId", 1, false);
            if (legacyMarketplace != null && legacyCustom != null) {
                return new SourceFactory.Legacy(legacyMarketplace, legacyCustom);
            }
            Class<?> facade;
            try {
                facade = Class.forName(facadeClassName, false, ReflectiveSourceApi.class.getClassLoader());
            } catch (Throwable e) {
                return null;
            }
            Method createRepository = stringRepositoryFactory(facade);
            return createRepository != null ? new SourceFactory.Repository(createRepository) : null;
        }

        /**
         * 门面上的 {@code createRepository} —— **必须按参数类型挑 String 那个**，不能只按名字 + 个数。
         */
        @Nullable
        private static Method stringRepositoryFactory(@NotNull Class<?> facade) {
            for (Method candidate : facade.getMethods()) {
                if (candidate.getName().equals("createRepository")
                    && candidate.getParameterCount() == 1
                    && Modifier.isStatic(candidate.getModifiers())
                    && candidate.getParameterTypes()[0].isAssignableFrom(String.class)) {
                    return candidate;
                }
            }
            return null;
        }

        /** 异常 → 一行原因（反射链先解包 {@code InvocationTargetException}，否则只剩一句 "null"）。 */
        @NotNull
        private static String describe(@NotNull Throwable failure) {
            Throwable cause = failure;
            while (cause instanceof InvocationTargetException ite && ite.getTargetException() != null) {
                cause = ite.getTargetException();
            }
            String message = cause.getMessage();
            return message != null && !message.isBlank() ? message : cause.getClass().getSimpleName();
        }

        /** 服务/初始化器实例：静态 {@code getInstance()} → {@code Companion.getInstance()} → {@code INSTANCE} 字段。 */
        @Nullable
        private static Object instanceOf(@NotNull Class<?> clazz) throws Exception {
            Method getInstance = methodOf(clazz, "getInstance", 0, true);
            if (getInstance != null) {
                return getInstance.invoke(null);
            }
            for (Field field : clazz.getFields()) {
                if (field.getName().equals("Companion") && Modifier.isStatic(field.getModifiers())) {
                    Object companion = field.get(null);
                    if (companion == null) return null;
                    Method companionGetter = methodOf(companion.getClass(), "getInstance", 0, false);
                    if (companionGetter != null) {
                        return companionGetter.invoke(companion);
                    }
                }
            }
            for (Field field : clazz.getFields()) {
                if (field.getName().equals("INSTANCE") && Modifier.isStatic(field.getModifiers())) {
                    return field.get(null);
                }
            }
            return null;
        }

        /** {@code PluginId.getId(String)}：静态形态 → {@code Companion} 形态 → {@code PluginId(String)} 构造器。 */
        @Nullable
        private static Object pluginIdOf(@NotNull String className, @NotNull String pluginId,
                                         @Nullable ClassLoader loader) throws Exception {
            Class<?> clazz = Class.forName(className, false, loader);
            Method getId = methodOf(clazz, "getId", 1, true);
            if (getId != null) {
                return getId.invoke(null, pluginId);
            }
            for (Field field : clazz.getFields()) {
                if (field.getName().equals("Companion") && Modifier.isStatic(field.getModifiers())) {
                    Object companion = field.get(null);
                    if (companion == null) return null;
                    Method companionGetId = methodOf(companion.getClass(), "getId", 1, false);
                    if (companionGetId != null) {
                        return companionGetId.invoke(companion, pluginId);
                    }
                }
            }
            for (Constructor<?> constructor : clazz.getConstructors()) {
                if (constructor.getParameterCount() == 1 && constructor.getParameterTypes()[0] == String.class) {
                    return constructor.newInstance(pluginId);
                }
            }
            return null;
        }
    }
}
