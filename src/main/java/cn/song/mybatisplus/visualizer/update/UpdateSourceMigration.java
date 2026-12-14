package cn.song.mybatisplus.visualizer.update;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 存量「更新来源」记账迁移（T-ChannelBridge T3，计划 §五 T3）。
 *
 * <h2>为什么必须迁移，而不是等用户重装</h2>
 *
 * <p>T-ChannelBridge 之前每一次自研安装都把来源写成 Gitee（{@link UpdateSourceHosts#REPO_URL}），而平台
 * 只在「没有登记」时才自己补账（{@code PluginUpdateSourceInitializer}：先查用户配置的自定义仓库，再查
 * Marketplace）。已经写进去的 Gitee 条目平台**不会**主动纠正——于是老用户不重装就永远收不到
 * Marketplace 的正式版（用户这台机器的 {@code pluginUpdateSources.xml} 就是实例，计划 §一）。</p>
 *
 * <p>改来源不需要重启就能生效（计划 §2.7 V3/V4：平台文案「The selected option will now be used to
 * check for updates」+ {@code PluginUpdateSourceFilter} 的 {@code sourceChanged} 流式重算），所以本类挂在启动活动
 * 里只为拿一个稳定时机，不是因为有重启门槛。</p>
 *
 * <h2>挂载点：应用级，不是项目级</h2>
 *
 * <p>入口是 {@link UpdateSourceMigrationActivity}（{@code StartupActivity.DumbAware}，一次应用启动跑一次），
 * **不读任何用户开关**。刻意不挂 {@link StartupUpdateCheck}（{@code ProjectActivity}）：那个活动的主体受
 * {@code autoCheckUpdate} 支配且每项目触发一次——用户关掉「抢先体验：启用 Gitee 更新通道」（默认就是关的）
 * 迁移就永远不跑，老用户会一辈子卡在 Gitee 来源；一个工程都不打开时更是完全不触发。
 * 迁移的触发条件只有一个：「这个 IDE 装了本插件，且账本写着我们自己写的 Gitee 来源」。</p>
 *
 * <h2>安全边界（计划 §八第二/三条，绝不能越权）</h2>
 *
 * <p>迁移只认 **{@link UpdateSourceHosts#REPO_URL} 这一个值**——那是我们自己写进去的。其它任何自定义 host
 * （企业内网镜像、用户自己配的仓库）**一律不动**：那是用户/企业的域，插件没有资格替他们决定从哪儿
 * 更新。{@code null}（未登记）才写 Marketplace，顺带治插件页黄字。</p>
 *
 * <h2>失败语义</h2>
 *
 * <p>启动活动里的附加动作：读不到平台服务（243 等旧平台没有 {@code PluginUpdateSourceService}）、写失败、
 * 平台抛异常——全部收敛成 {@link Result}，只记 {@code LOG.info}，绝不影响启动链任何环节。
 * 一个会话只跑一次（{@link #runOnce}，应用级 {@link AtomicBoolean}）：应用级活动本身已是一次，
 * 这道守卫是幂等兜底（也防未来被别处再次调用时重复写账）。</p>
 */
public final class UpdateSourceMigration {

    private static final Logger LOG = Logger.getInstance(UpdateSourceMigration.class);

    private UpdateSourceMigration() {
    }

    /** 本会话是否已跑过迁移（{@code postStartupActivity} 每项目触发，必须按会话去重）。 */
    private static final AtomicBoolean attempted = new AtomicBoolean(false);

    /**
     * 迁移决策（纯函数，表驱动单测覆盖）。
     *
     * <table border="1">
     * <tr><th>当前账本</th><th>策略</th><th>决策</th></tr>
     * <tr><td>Marketplace</td><td>任意</td><td>{@link Plan.UpToDate}</td></tr>
     * <tr><td>null（未登记）</td><td>任意</td><td>{@link Plan.WriteMarketplace}</td></tr>
     * <tr><td>{@link UpdateSourceHosts#REPO_URL}</td><td>{@code marketplace}</td><td>{@link Plan.WriteMarketplace}</td></tr>
     * <tr><td>{@link UpdateSourceHosts#REPO_URL}</td><td>{@code custom}</td><td>{@link Plan.UpToDate}（回滚档：用户就是要 Gitee）</td></tr>
     * <tr><td>其它自定义 host</td><td>任意</td><td>{@link Plan.ForeignHost}（不越权）</td></tr>
     * </table>
     */
    public sealed interface Plan permits UpToDate, ForeignHost, WriteMarketplace {
    }

    /** 账本已经是我们想要的样子，不动。 */
    public static final class UpToDate implements Plan {

        public static final UpToDate INSTANCE = new UpToDate();

        private UpToDate() {
        }
    }

    /** 账本是别人的自定义仓库，不越权改动。 */
    public static final class ForeignHost implements Plan {

        public static final ForeignHost INSTANCE = new ForeignHost();

        private ForeignHost() {
        }
    }

    /** 需要改写为 Marketplace；{@code reason()} 供日志对账。 */
    public record WriteMarketplace(@NotNull String reason) implements Plan {
    }

    /** {@link #migrate} 的结果（只用于日志与单测断言，调用方无需分支处理）。 */
    public sealed interface Result permits Result.NoAction, Result.Migrated, Result.Skipped {
    }

    /** 无需动作（已一致 / 不归我们管 / 策略是 custom）。 */
    public record NoAction(@NotNull String reason) implements Result {
    }

    /** 已改写为 Marketplace。 */
    public static final class Migrated implements Result {

        public static final Migrated INSTANCE = new Migrated();

        private Migrated() {
        }
    }

    /** 服务不可用或写失败——静默跳过（下次启动再试）。 */
    public record Skipped(@NotNull String reason) implements Result {
    }

    /** 读平台当前登记的 host seam。 */
    public interface HostReader {
        @Nullable
        String read();
    }

    /** 写来源 seam。 */
    public interface HostApplier {
        @NotNull
        PluginUpdateSourceSync.Outcome apply(@Nullable String host);
    }

    /**
     * 执行一次迁移（幂等：改写后再跑一次，{@link #plan} 会判 {@link Plan.UpToDate}）。
     *
     * @param policy 当前策略原文（默认 {@link UpdateSourcePolicy#policy()}）
     * @param readHost 读平台当前登记的 host seam（默认 {@link PluginUpdateSourceSync#currentHost()}）
     * @param apply 写来源 seam（默认 {@link PluginUpdateSourceSync#apply(String)}；传 {@code null} = Marketplace 语义，
     *     **不拼 host 字符串**——企业内网镜像靠平台的 {@code createMarketplacePluginUpdateSourceId()} 跟随）
     */
    @NotNull
    public static Result migrate(@Nullable String policy, @NotNull HostReader readHost, @NotNull HostApplier apply) {
        String current;
        try {
            current = readHost.read();
        } catch (Throwable failure) {
            return new Skipped("read update source failed — "
                + (failure.getMessage() != null ? failure.getMessage() : failure.getClass().getSimpleName()));
        }
        Plan plan = plan(current, policy);
        if (plan instanceof UpToDate) {
            LOG.info("update source migration: nothing to do (host=" + (current == null ? "<none>" : current) + ")");
            return new NoAction("up to date");
        }
        if (plan instanceof ForeignHost) {
            // 只记 info 不写账：企业/用户自己的仓库，插件没有资格替他们决定
            LOG.info("update source migration: left custom host untouched (" + current + ")");
            return new NoAction("foreign custom host");
        }
        if (plan instanceof WriteMarketplace writeMarketplace) {
            PluginUpdateSourceSync.Outcome outcome;
            try {
                outcome = apply.apply(null);
            } catch (Throwable failure) {
                outcome = new PluginUpdateSourceSync.Failed(failure.getMessage() != null
                    ? failure.getMessage() : failure.getClass().getSimpleName());
            }
            if (outcome instanceof PluginUpdateSourceSync.Applied
                || outcome instanceof PluginUpdateSourceSync.AlreadySet) {
                LOG.info("update source migration: " + writeMarketplace.reason() + " — host "
                    + (current == null ? "<none>" : current) + " -> "
                    + PluginUpdateSourceSync.MARKETPLACE_HOST + " (" + outcome + ")");
                return Migrated.INSTANCE;
            }
            if (outcome instanceof PluginUpdateSourceSync.Failed failed) {
                return new Skipped("write failed — " + failed.reason());
            }
            if (outcome instanceof PluginUpdateSourceSync.Unavailable) {
                return new Skipped("update source service unavailable");
            }
            if (outcome instanceof PluginUpdateSourceSync.Unsupported) {
                return new Skipped("update source functionality not supported by this IDE build");
            }
            if (outcome instanceof PluginUpdateSourceSync.ProbeFailed probeFailed) {
                return new Skipped("update source probe failed — " + probeFailed.reason());
            }
            return new Skipped("update source migration skipped");
        }
        return new Skipped("unknown migration plan");
    }

    /** Kotlin 默认参数等价重载（生产入口）。 */
    @NotNull
    public static Result migrate() {
        return migrate(UpdateSourcePolicy.policy(),
            PluginUpdateSourceSync::currentHost,
            host -> PluginUpdateSourceSync.apply(host));
    }

    /** {@link #migrate(String, HostReader, HostApplier)} 的只省 readHost/applier 重载。 */
    @NotNull
    public static Result migrate(@Nullable String policy) {
        return migrate(policy, PluginUpdateSourceSync::currentHost, host -> PluginUpdateSourceSync.apply(host));
    }

    /**
     * 启动入口（由 {@link UpdateSourceMigrationActivity} 无条件调用）：本会话第一次调用时在后台线程跑一次
     * {@link #migrate()}，其余调用直接返回。
     *
     * <p>放后台线程的理由：读/写平台服务可能触发落盘，不该占用启动活动所在线程；且迁移失败对用户
     * 没有任何影响（最坏结果＝维持今天的「收不到市场更新」），不值得为它拖慢启动。</p>
     */
    public static void migrateOnStartup() {
        runOnce(() -> {
            try {
                ApplicationManager.getApplication().executeOnPooledThread(() -> {
                    try {
                        migrate();
                    } catch (Throwable failure) {
                        LOG.info("update source migration failed — " + failure.getMessage());
                    }
                });
            } catch (Throwable failure) {
                // 无平台应用（纯单测环境）等极端形态：静默，绝不影响启动链
                LOG.info("update source migration skipped — " + failure.getMessage());
            }
        });
    }

    /**
     * 应用级一次性守卫：第一次调用执行 {@code action} 并返回 true，之后返回 false。
     */
    static boolean runOnce(@NotNull Runnable action) {
        if (!attempted.compareAndSet(false, true)) return false;
        action.run();
        return true;
    }

    /** 测试缝：还原一次性守卫（跨用例隔离——守卫是应用级 static 状态）。 */
    static void resetForTest() {
        attempted.set(false);
    }

    /**
     * 决策（纯函数）。
     *
     * @param currentHost 平台当前登记的来源 host（null = 未登记）
     * @param policy 策略原文（{@code custom} 时把 {@link UpdateSourceHosts#REPO_URL} 视为「用户要的」，不改）
     */
    @NotNull
    static Plan plan(@Nullable String currentHost, @Nullable String policy) {
        if (currentHost == null) return new WriteMarketplace("no update source registered");
        if (PluginUpdateSourceSync.sameHost(currentHost, PluginUpdateSourceSync.MARKETPLACE_HOST)) {
            return UpToDate.INSTANCE;
        }
        if (PluginUpdateSourceSync.sameHost(currentHost, UpdateSourceHosts.REPO_URL)) {
            return UpdateSourcePolicy.CUSTOM.equals(UpdateSourcePolicy.normalize(policy))
                ? UpToDate.INSTANCE
                : new WriteMarketplace("legacy self-installer source");
        }
        return ForeignHost.INSTANCE;
    }
}
