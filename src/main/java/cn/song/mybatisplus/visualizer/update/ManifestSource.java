package cn.song.mybatisplus.visualizer.update;

/**
 * 更新清单的来源通道（T-更新通知通道文案）：同一份 {@link UpdateManifest} 由两条路径产出——
 * Gitee 清单（{@link UpdateManifest#parseManifest}，{@code update/update.json}）恒为 {@link #GITEE}；
 * 市场探测胜出时 {@code MarketplaceUpdateProbe.Release.toManifest} 置 {@link #MARKETPLACE}。
 * 通知与设置页的「通道」文案据此分流，不再把市场包误标成 Gitee 通道（2026-12-15 真机截图实证）。
 */
public enum ManifestSource {
    /** Gitee 内测/自建通道清单。 */
    GITEE,
    /** JetBrains Marketplace 探测胜出的清单。 */
    MARKETPLACE
}
