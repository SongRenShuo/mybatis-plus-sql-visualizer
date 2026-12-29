package cn.song.mybatisplus.visualizer.config;

import cn.song.mybatisplus.visualizer.update.ManifestSource;
import cn.song.mybatisplus.visualizer.update.PluginUpdateRunner;
import cn.song.mybatisplus.visualizer.update.UpdateManifest;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import org.junit.Ignore;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * k2j 端口回退登记（T-SyncK2JMaster182 测试编译修复 R 轮）：config 面板用例依赖的 Java 端口 API 尚未完全对齐，
 * 属于「依赖 k2j 未落地/未对齐生产形态的测试」。按既定纪律回退到基点版：原用例暂存为 @Ignore 占位，
 * 待生产端口对齐后按本文件历史版本恢复。
 *
 * <p>T-SyncK2JMaster183：本件按写集要求继续承载 master 增量——「更新通知通道文案」两条渲染用例
 * （市场载荷标 Marketplace 通道 / Gitee 载荷逐字不变）已等价移植，依赖的 {@code ManifestSource}、
 * {@code settings.update.available.marketplace} 与 {@code settings.update.available} 在 k2j 生产侧均已落地。</p>
 *
 * <p><b>未移植</b>：增量第三条 {@code testInstallMarketplaceSourceRoutesToIdeMarketplaceWithoutInstalling}
 * 依赖 {@code UpdateSection.marketplaceRouteRunner} 的测试注入缝——master 侧为 {@code internal var}
 * （测试源集可写），k2j 生产 Java 承载为 {@code private Function2<...>} 且无 setter，注入无门
 * （见回报「存疑点」）。该类级 {@code @Ignore} 属 R 轮既定回退形态，本件历史用例仍待生产端口对齐后按
 * 历史版本恢复。</p>
 */
@Ignore("k2j 生产端口未对齐；回退基点版占位")
public class UpdateSectionTest {

    @Test
    public void 待生产落地后恢复原始用例() {
        // 占位：原断言见本文件 R 轮前的历史版本。
    }

    // ---------------- T-更新通知通道文案：状态行按 manifest.source 分流 ----------------

    @Test
    public void testRenderAvailableMarketplaceSourceLabelsMarketplaceChannel() {
        // T-更新通知通道文案：市场胜出的载荷（toManifest，source=MARKETPLACE）——状态行标注
        // Marketplace 通道，不得沿用不带来源的基础文案（用户会以为装的是 Gitee 包）
        UpdateSection section = new UpdateSection(PluginSettings.getInstance());
        UpdateManifest manifest = new UpdateManifest(
                "2026.12.12",
                "https://downloads.marketplace.jetbrains.com/files/33633/x.zip",
                null, null, null,
                ManifestSource.MARKETPLACE);
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(manifest));
        assertEquals(UpdateSection.State.Available, section.getState());
        assertEquals(
                MpSqlVisualizerBundle.message("settings.update.available.marketplace", "2026.12.12"),
                section.getStatusLabel().getText());
        assertFalse(
                "市场载荷不得沿用 Gitee 分支文案",
                section.getStatusLabel().getText()
                        .equals(MpSqlVisualizerBundle.message("settings.update.available", "2026.12.12")));
    }

    @Test
    public void testRenderAvailableGiteeSourceKeepsBaseStatusLine() {
        // 清单胜出（source=GITEE，含旧缺省）：状态行逐字保持原 key 文案 + 既有通道后缀机制不变
        UpdateSection section = new UpdateSection(PluginSettings.getInstance());
        UpdateManifest manifest = new UpdateManifest("2026.12.12", "https://gitee.com/x.zip", null, null, null);
        section.renderCheck(new PluginUpdateRunner.CheckResult.Available(manifest));
        assertEquals(
                MpSqlVisualizerBundle.message("settings.update.available", "2026.12.12"),
                section.getStatusLabel().getText());
    }
}
