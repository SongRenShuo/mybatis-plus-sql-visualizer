package cn.song.mybatisplus.visualizer.update;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.StartupActivity;
import org.jetbrains.annotations.NotNull;

/**
 * 存量「更新来源」迁移的启动挂载点（T-ChannelBridge T3）。
 *
 * <h2>为什么不挂在 {@link StartupUpdateCheck}（ProjectActivity）上</h2>
 *
 * <p>{@link StartupUpdateCheck} 是 {@code ProjectActivity}，主体受
 * {@code cn.song.mybatisplus.visualizer.config.PluginSettings.State.autoCheckUpdate} 支配，而那个开关
 * **默认是关的**（稳定版由 Marketplace 推，见该字段 KDoc）。把迁移挂在那儿等于：用户没勾「抢先体验：
 * 启用 Gitee 更新通道」→ 迁移永远不跑 → 老用户一辈子卡在 Gitee 来源、永远收不到市场正式版，
 * 正是本单要修的那个 bug。迁移的触发条件只有一条：「账本写着我们自己写的 Gitee 来源」，与用户开不开
 * 自动检查、开几个工程都无关，所以本类**不读任何用户开关**，无条件执行。</p>
 *
 * <h2>形态为什么是 {@code StartupActivity.DumbAware} + 自己的会话守卫</h2>
 *
 * <p>平台侧取证（IU-243 源码）：</p>
 * <ul>
 * - {@code com.intellij.ide.ApplicationActivity} 是 **allowlist-only**，源码注释写明「Do not use this
 *   extension point」，且**单测模式不执行**——插件用不了；
 * - {@code com.intellij.ide.AppLifecycleListener.appStarted()} 标 {@code @ApiStatus.Internal}，注释直接要求
 *   「Plugins must use ProjectActivity and track successful once-per-application run instead」；
 * - {@code StartupManagerImpl.doRunPostStartupActivities} 对 {@code com.intellij.postStartupActivity} 里**所有**
 *   条目按项目逐个 {@code runOldActivity}（旧式 {@code StartupActivity} 与 {@code ProjectActivity} 同一批派发）。
 * </ul>
 *
 * <p>也就是说：平台没有给插件留「应用级只跑一次」的专用点位，官方口径就是「活动 + 自己跟踪
 * once-per-application」。所以本类只做两件事——无条件调用一次
 * {@link UpdateSourceMigration#migrateOnStartup()}（内部应用级 {@code AtomicBoolean} 保证一会话一次 + 后台线程 +
 * 失败静默），以及留一条 info 日志说明它确实被平台调起过（真机对账用）。</p>
 *
 * <p>选 {@code DumbAware} 而非 {@code StartupActivity.Background}：读写的是平台的一条 XML 记账，与索引无关，不必等
 * 索引就绪；迁移的耗时动作本身已经在后台线程上。</p>
 *
 * <p>本类刻意薄，薄到「摘掉这一行就等于关掉迁移」——源码守卫据此断言
 * （见 {@code UpdateSourceMigrationTest} 的接线用例）。</p>
 */
public class UpdateSourceMigrationActivity implements StartupActivity.DumbAware {

    private static final Logger LOG = Logger.getInstance(UpdateSourceMigrationActivity.class);

    @Override
    public void runActivity(@NotNull Project project) {
        LOG.info("update source migration activity started");
        UpdateSourceMigration.migrateOnStartup();
    }
}
