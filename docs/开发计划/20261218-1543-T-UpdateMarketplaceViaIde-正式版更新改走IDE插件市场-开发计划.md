# T-UpdateMarketplaceViaIde：正式版「立即安装」改走 IDE 自带插件市场（内测版维持自装）

- 立项：2026-12-18 15:39（Asia/Shanghai）
- 来源：用户 2026-12-18 15:39 决策「立即安装我认为保留这一个按钮就可以了 内测版就是直接装 而正式版就打开 idea 的插件市场只显示我们自己的插件 如果能直接触发更新会更合适」
- 状态：🟡 已立项 · 待实施（仅计划，未动代码）
- 基线：master `d86dc8f`（本地提交，未推）

## 一、背景

1. **下载量实验（2026-12-18）**：用网关 `plugins.jetbrains.com/plugin/download?plugin=33633&updateId=1234940` 对旧版 2026.12.10 下载 3 次（基线 downloads=61），14:13–15:09 共 12 次读数恒为 61 → 自研更新器的网关下载链路**不计** Marketplace 下载量。
2. **反编译 IDEA 2026.3（IU-262.13037.15，子智能体 researcher）**：IDE 自己的插件市场更新走
   `https://plugins.jetbrains.com/pluginManager/?id=<xmlId>&build=<build>&uuid=<MarketplaceDownloads 持久 UUID>&updatedFrom=<已装版本>&os=Windows&arch=x86_64`
   （301 到 CDN 时带 `uuid/updatedFrom/code/build`），检查更新走 `/api/search/updates/compatible?build&os&arch&mid&pluginXmlId…`（带 ETag 缓存）；我们走 `/plugin/download?plugin=33633&updateId=`，UA 相同（`productNameAsUserAgent()`）但缺 `uuid/build/updatedFrom/os/arch`。
3. **用户决策**：
   - 通知只保留一个安装动作按钮「立即安装」（不加第二个「去插件市场」按钮）；
   - **内测版（Gitee 来源）** → 维持现状，直接下载安装；
   - **正式版（Marketplace 来源）** → 打开 IDE 自带插件市场并只显示本插件；**能直接触发 IDE 自己的更新更好**。
4. **参考（DebugTools 调研，2026-12-18 15:24 子智能体）**：DebugTools 的解法是「不自己下载、只开入口」——`ShowSettingsUtil.showSettingsDialog(project, predicate: ConfigurableWithId id == "preferences.pluginManager")` 打开设置→插件页 + 浏览器打开市场页；另配「每日一次 + 每版本只通知一次」闸门。其自建 API / 活跃上报那套不采用。

## 二、现状（代码定位）

| 位置 | 现状 |
|---|---|
| `update/StartupUpdateCheck.kt:165-205` `showAvailable` | 通知动作 `update.notification.installNow` → `installNow(project, manifest)`（:208）→ `PluginUpdateRunner.downloadAndInstall(manifest, indicator)`；另有 忽略此版本 / 稍后 / 查看 Gitee 发布页 |
| `update/PluginUpdateRunner.kt:250` `downloadAndInstall` | `UpdateApi.download(manifest.downloadUrl)` → `UpdateZipGuard.check` → `DynamicInstallSupport.install` |
| `update/MarketplaceUpdateProbe.kt:347` `downloadUrlOf` | 市场探测结果拼 gateway URL（`plugins.jetbrains.com/plugin/download?plugin=33633&updateId=<id>`） |
| `update/UpdateManifest.kt` | `ManifestSource { GITEE, MARKETPLACE }`；市场胜出时 `source = MARKETPLACE` |
| `config/UpdateSection.kt:159` `installRunner` / `:1339` `runInstall` | 设置页「下载并安装」→ `installRunner(manifest, progress)` → 默认 `PluginUpdateRunner.downloadAndInstall`；`:1010` 已按 `pendingManifest?.source == ManifestSource.MARKETPLACE` 分流状态行文案 |

## 三、可行性核实（本机反编译：2024.3.7.1 编译基线 + 2026.3 实装）

### 3.1 打开插件市场并定位本插件（两版都有）

- 2024.3.7.1 `app-client.jar`：`com.intellij.ide.plugins.PluginManagerConfigurable` 静态方法
  `showPluginConfigurable(Project, Collection<PluginId>)`（另有 `IdeaPluginDescriptor...` 重载、`showPluginConfigurableAndEnable`）。
- 2026.3 `intellij.platform.ide.impl.jar`：`PluginManagerConfigurable$Companion.showPluginConfigurable(Project, Collection<PluginId>)`，同签名。
- 调用：`PluginManagerConfigurable.showPluginConfigurable(project, listOf(PluginId.getId("cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer")))`
  → 打开 Settings → Plugins 并定位到本插件（只呈现我们自己的插件详情）。
- 编译基线 2024.3 可编、2026.3 可调。

### 3.2 直接触发 IDE 自己的更新：`com.intellij.ide.plugins.StandalonePluginUpdateChecker`（两版都有）

- 构造：`StandalonePluginUpdateChecker(pluginId: PluginId, currentVersion: String, notificationGroup: NotificationGroup, icon: Icon)`。
- 方法（两版同签名）：
  - `protected final void queueUpdateCheck(cb: (PluginUpdateStatus) -> Boolean)`（Alarm 延迟 2000ms 调度）
  - `protected final void updateCheck(cb: (PluginUpdateStatus) -> Boolean)`
  - `public final void installPluginUpdate(update: PluginUpdateStatus.Update, success: () -> Unit, cancel: () -> Unit, error: () -> Unit)`
  - `public boolean skipUpdateCheck()`（2026.3 恒 false，可被子类覆盖）
- 内部行为：
  - 2026.3：`updateCheck` → `PluginUpdateCheckService.getPluginUpdate(pluginId)` → `PluginUpdateStatus.Update(descriptor, PluginDownloader)`；`installPluginUpdate` → `PluginDownloader`（IDE 自己的下载器 = pluginManager 端点 + uuid）→ `ProgressManager` 任务（`plugin.updater.downloading`）→ 安装 + 重启提示。
  - 2024.3：`updateCheck` → `checkUpdatesInMainRepository()` + 自定义仓库 host 循环（`RepositoryHelper.getCustomPluginRepositoryHosts()`）`mergeWith` → `PluginUpdateStatus.Update(descriptor, host: String)`；`installPluginUpdate` → `PluginDownloader.createDownloader(descriptor, host, build)` → 同上进度任务。
- **跨版本差异（必须绕开）**：`PluginUpdateStatus$Update` 构造器 2024.3 是 `(descriptor, String host)`、2026.3 是 `(descriptor, PluginDownloader)`；getter 也是各有一半（`getHostToInstallFrom()` 仅 2024.3、`getPluginDownloader()` 仅 2026.3）。→ **我们只透传回调给的 `Update` 实例给 `installPluginUpdate`，不直接调这些 getter**；要读版本用 `getPluginDescriptor().getVersion()`（两版都有）。
- 回调在 EDT（`invokeLater(ModalityState.any)`）；`queueUpdateCheck` 需在 EDT 调用。

### 3.3 「插件页没有更新按钮」的延迟问题

- 我们通知里的版本来自 `plugins.jetbrains.com/api/plugins/33633/updates`；IDE 自带检查走 `/api/search/updates/compatible` 且带 ETag 缓存、非实时。
- 走 3.2 的 `StandalonePluginUpdateChecker` 是由**平台自己**查（与插件页同源），不会出现「我们提示有新版、插件页却没更新按钮」的不一致；查不到/失败时回退 3.1 打开插件页。

## 四、方案

### 推荐：按 `ManifestSource` 分流的单按钮方案

新增 `update/IdePluginMarketplaceRoute.kt`（名称实施时可调），提供两个动作：

- **T1 直接触发 IDE 更新（主路径）**：子类化 `StandalonePluginUpdateChecker`（暴露 `updateCheck` / `queueUpdateCheck`），在 EDT 调 `queueUpdateCheck { status -> … }`：
  - `status is PluginUpdateStatus.Update` → `installPluginUpdate(status, onSuccess, onCancel, onError)`（平台自带进度条 + 安装 + 重启提示）；
  - 其它（`LatestVersionInstalled` / `CheckFailed` / verify 失败）→ 回退 T2。
- **T2 打开插件页定位本插件（回退）**：`PluginManagerConfigurable.showPluginConfigurable(project, listOf(PluginId.getId(PLUGIN_XML_ID)))`。

接线：

- **通知（`StartupUpdateCheck`）**：`update.notification.installNow` 仍是唯一安装按钮。
  - `manifest.source == GITEE` → 现状：`installNow` → `PluginUpdateRunner.downloadAndInstall`。
  - `manifest.source == MARKETPLACE` → 走 T1，失败回退 T2；**不再**调用 `downloadAndInstall`（不碰 `UpdateApi.download` / gateway / `DynamicInstallSupport`）。
  - 忽略此版本 / 稍后 / 查看 Gitee 发布页 动作不变。
- **设置页（`UpdateSection.runInstall`）**：`pendingManifest?.source == MARKETPLACE` 时走同一路由，不进 `State.Downloading` / `installRunner`（状态保持 `State.Available` 或加一行「已打开插件市场/正在更新」说明）；GITEE / 本地目录通道不变。
- **不改**：`MarketplaceUpdateProbe`（仍负责「市场最高正式版」探测，只用于版本比较；`downloadUrlOf` 保留但不再用于安装）、`UpdateApi.download`（Gitee 仍用）、`DynamicInstallSupport`、`VersionIgnore` / 忽略此版本、Gitee 内测通道、`update/update.json`（用户手改）。

### 备选 B：只做 T2（打开插件页，不直接触发）

- 零版本兼容风险；代价是用户要在插件页自己点「更新」，且可能撞上 IDE 检查缓存延迟（要等/点检查更新/重启）。
- 若 T1 真机验收不过（见 §六 R1），降级为只走 T2（可用一个常量开关切换，默认 T1+T2）。

### 不做

- 不改用 `pluginManager` 端点自下载、不引入 uuid 依赖。
- 不加第二个按钮、不改通知文案结构。
- 不引入 DebugTools 的自建 API / 每日活跃上报。

## 五、验收

- 单测：
  - 路由纯函数 `routeFor(source)` 表驱动（GITEE → DirectInstall，MARKETPLACE → IdePluginManager）；
  - `StartupUpdateCheckTest`：MARKETPLACE 清单的「立即安装」不调 `downloadAndInstall`（注入 seam 断言 0 次、路由 1 次）；GITEE 清单仍调 `downloadAndInstall`；
  - `UpdateSection` 交互测试：MARKETPLACE 态点「下载并安装」→ 不调 `installRunner`、调路由 seam；
  - 既有 `StartupUpdateCheckTest` / `BundleParityGuardTest` / `UpdateSectionTest` 全绿；新增含 `Guard` 的测试类须同提交登记 `GuardSelfTestCoverageMetaGuardTest`。
- 真机（IDEA 2026.3 沙盒）：
  - U1 Marketplace 来源通知 → 点「立即安装」→ T1：平台自己的下载进度完成安装（或失败回退 T2 打开插件页并定位本插件）；
  - U2 Gitee 来源通知 → 点「立即安装」→ 原直接安装流程不变；
  - U3 设置页 Marketplace Available → 点按钮 → 同路由；
  - 可选读数：走 T1 安装后看该版本 downloads 是否入账（有延迟）。

## 六、风险 / 待拍板

- **R1** `StandalonePluginUpdateChecker` 非 `@ApiStatus.Internal` 标注但属平台内部实现，2024.3 ↔ 2026.3 的 `PluginUpdateStatus$Update` 签名已变（见 §3.2）。规避：只透传回调对象；若后续版本再变，反射兜底或退回 T2。
- **R2** 2024.3 的 `updateCheck` 会同时查自定义仓库（若用户注册了 Gitee 内测仓库，返回的 Update 可能来自自定义仓库）→ 安装交给平台自己做即可；如需只接受 Marketplace 来源，在回调里用 `status.pluginDescriptor.version` 与 `manifest.version` 比对（两版都有）。
- **R3** 构造 `StandalonePluginUpdateChecker` 需要 `NotificationGroup` 与 `Icon`：用现有通知组 `cn.song.mybatisplus.visualizer.updates` + 插件图标（实施时取 `PluginManagerCore`/插件 icon 资源）。
- **R4** 设置页是否同步改（建议一起改，避免设置页仍走 gateway）；若暂不改，设置页需提示「正式版请到插件市场更新」。
- **R5** T1 必须 EDT 调用；`queueUpdateCheck` 自带 2s 延迟；回调在 EDT。

## 七、实施拆分（建议车道）

- L1 路由核心 `IdePluginMarketplaceRoute` + 通知接线（`StartupUpdateCheck`）。
- L2 设置页 `UpdateSection` 接线。
- L3 测试（路由纯函数 / 通知 / 设置页交互 / 守卫登记）。
- L4 真机验收（IDEA 2026.3 沙盒，U1–U3）。
