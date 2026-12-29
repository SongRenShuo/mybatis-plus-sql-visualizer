# T-UpdateMarketplaceViaIde：正式版「立即安装」改走 IDE 自带插件市场（内测版维持自装）

- 立项：2026-12-18 15:39（Asia/Shanghai）
- 来源：用户 2026-12-18 15:39 决策「立即安装我认为保留这一个按钮就可以了 内测版就是直接装 而正式版就打开 idea 的插件市场只显示我们自己的插件 如果能直接触发更新会更合适」
- 状态：✅ 已实施（L1–L3 已在车道 `lane/update-marketplace-via-ide` 本地提交；L4 真机验收留主控，见 §八）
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

## 三、可行性核实（本机反编译：编译基线 2024.3.7.1 + 跨版本核对 241 / 243 / 262 / 263）

> 版本口径：本机 `IU-262.13037.15` 是 **2026.2.6**（不是 2026.3）；真正的 2026.3 是 263 分支，用本机 DataGrip `DB-263.8311.197` / PyCharm `PY-263.8311.194`（2026.3.1）复核。2024.1（IU-241.19416.15）低于 `since-build=243`，不在支持区间，仅作参照。四代逐类比对矩阵见 §3.4。

### 3.1 打开插件市场并定位本插件（四代都有）

- `com.intellij.ide.plugins.PluginManagerConfigurable.showPluginConfigurable(Project, Collection<PluginId>)`：
  - 2024.3 `app-client.jar`：Java 静态方法；2026.2/2026.3 `intellij.platform.ide.impl.jar`：Kotlin 类上的 `@JvmStatic` 真静态方法。
  - **四代 descriptor 完全一致**：`(Lcom/intellij/openapi/project/Project;Ljava/util/Collection;)V` → 按 2024.3 编译的 `invokestatic` 在 262/263 能解析，**不需要反射**。
  - 行为：`new PluginManagerConfigurable()` → `ShowSettingsUtil.editConfigurable(project, configurable, { select(collection) })`，各代同构。
- 调用：`PluginManagerConfigurable.showPluginConfigurable(project, listOf(PluginId.getId("cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer")))` → 打开 Settings → Plugins 并定位到本插件（只呈现我们自己的插件详情）。
- 禁用 / 注意：
  - `showPluginConfigurable(Component, Project, Collection<PluginId>)` 在 **263 已删除** → 禁止使用，只用两参版；
  - `showPluginConfigurable(Project, IdeaPluginDescriptor...)` 全代 `@Deprecated`；
  - `PluginManagerConfigurable` 自 243 起**类级 `@ApiStatus.Internal`** → Plugin Verifier 可能告警（非硬失败）；备选入口 `PluginManagerConfigurableService.getInstance().showPluginConfigurableAndEnable(project, xmlId)`（四代均无 ApiStatus 标注，但语义是「打开 + 选中 + 尝试启用」而非定位详情卡）。

### 3.2 直接触发 IDE 自己的更新：`com.intellij.ide.plugins.StandalonePluginUpdateChecker`（四代都有，入口签名一致）

- 构造：`StandalonePluginUpdateChecker(pluginId: PluginId, updateTimestampProperty: String, notificationGroup: NotificationGroup, icon: Icon)` —— 四代 descriptor 一致。第二参是「记录检查时间的 `PropertiesComponent` key」（不是当前版本号；版本走 `open getCurrentVersion()`），实施时传常量 `mpvs.update.marketplace.lastCheck`。
- 入口方法（四代签名逐字节一致）：
  - `protected final void queueUpdateCheck(cb: (PluginUpdateStatus) -> Boolean)`（EDT 断言 + Alarm 延迟 2000ms 调度）
  - `protected final void updateCheck(cb: (PluginUpdateStatus) -> Boolean)`
  - `public final void installPluginUpdate(update: PluginUpdateStatus.Update, success: () -> Unit, cancel: () -> Unit, error: () -> Unit)`（含 `$default`）
  - `public boolean skipUpdateCheck()`（262/263 恒 false，可覆盖）
- 内部行为：
  - 2026.2/2026.3：`updateCheck` → `PluginUpdateCheckService.getPluginUpdate(pluginId)`（`@RequiresBackgroundThread`）→ `PluginUpdateStatus.Update(descriptor, PluginDownloader)`；`installPluginUpdate` → `PluginDownloader`（IDE 自己的下载器 = pluginManager 端点 + uuid）→ `ProgressManager` 任务 → 安装 + 重启提示。
  - 2024.3：`updateCheck` → `checkUpdatesInMainRepository()` + 自定义仓库 host 循环（`RepositoryHelper.getCustomPluginRepositoryHosts()`）`mergeWith` → `PluginUpdateStatus.Update(descriptor, host: String)`；`installPluginUpdate` → `PluginDownloader.createDownloader(descriptor, host, build)` → 同一进度任务。
  - **线程**：262/263 的 `updateCheck` 内部要求后台线程 → **一律只调 `queueUpdateCheck`**（它自己断言 EDT，回调经 `invokeLater(ModalityState.any)` 回 EDT）；不要在 EDT 直接调 `updateCheck`。
- **周边成员跨版本有差异 → 红线（禁止触碰）**：
  - `verifyUpdate` / `getLastUpdateStatus` / `setLastUpdateStatus`：仅 241/243 有，262+ 无；
  - `PluginUpdateStatus.mergeWith`：仅 241/243；
  - `PluginUpdateStatus$Unverified`：仅 241/243（`PluginUpdateStatus` 是 sealed，243 允许 4 子类、262+ 只 3 个）→ **禁止穷尽 `when`**，只用 `if (status is PluginUpdateStatus.Update) … else …`；
  - `Update` 构造器 / getter 两套：243 `(descriptor, String host)` + `getHostToInstallFrom()`；262+ `(descriptor, PluginDownloader)` + `getPluginDownloader()` → **只透传回调给的 `Update` 实例给 `installPluginUpdate`**，要读版本用 `pluginDescriptor.version`（四代都有）；
  - `PluginUpdateCheckService` / `PluginUpdateInfo` 在 `com.intellij.openapi.updateSettings`（243 没有这两个类）；`PluginDownloader` 在 `...updateSettings.impl`；
  - `PluginUpdateStatus$LatestVersionInstalled` 在 262+ 标 `@ApiStatus.Internal` → 不显式引用，靠 `else` 兜底。

### 3.3 「插件页没有更新按钮」的延迟问题

- 我们通知里的版本来自 `plugins.jetbrains.com/api/plugins/33633/updates`；IDE 自带检查走 `/api/search/updates/compatible` 且带 ETag 缓存、非实时。
- 走 3.2 的 `StandalonePluginUpdateChecker` 是由**平台自己**查（与插件页同源），不会出现「我们提示有新版、插件页却没更新按钮」的不一致；查不到/失败时回退 3.1 打开插件页。

### 3.4 跨版本兼容矩阵（2026-12-18 16:15 子智能体逐版本核对 241 / 243 / 262 / 263）

| 调用（按 2024.3.7.1 编译） | 243 | 262 | 263 | 判定 |
|---|---|---|---|---|
| `invokestatic PluginManagerConfigurable.showPluginConfigurable(Project, Collection)V` | ✅ | ✅ | ✅ | 能，无需反射 |
| `new StandalonePluginUpdateChecker(PluginId, String, NotificationGroup, Icon)` | ✅ | ✅ | ✅ | 能 |
| 子类化 + `queueUpdateCheck(Function1)` / `installPluginUpdate(Update, Function0×3)` | ✅ | ✅ | ✅ | 能 |
| `instanceof PluginUpdateStatus$Update` + `getPluginDescriptor()` | ✅ | ✅ | ✅ | 能 |
| `PluginManagerConfigurableService.getInstance().showPluginConfigurableAndEnable(Project, String[])` | ✅ | ✅ | ✅ | 能（四代无 ApiStatus 标注） |
| `verifyUpdate` / `getLastUpdateStatus` / `mergeWith` / `PluginUpdateStatus$Unverified` | ✅ | ❌ | ❌ | 红线：禁止触碰 |
| `Update(descriptor, host)` / `getHostToInstallFrom()` | ✅ | ❌ | ❌ | 红线 |
| `Update(descriptor, downloader)` / `getPluginDownloader()` | ❌ | ✅ | ✅ | 红线（反向） |
| `showPluginConfigurable(Component, Project, Collection)` | ✅ | ✅ | ❌ | 红线（263 已删） |
| 直接引用 `PluginUpdateCheckService` / `PluginUpdateInfo` | ❌ | ✅ | ✅ | 红线（243 无） |

## 四、方案

### 推荐：按 `ManifestSource` 分流的单按钮方案

新增 `update/IdePluginMarketplaceRoute.kt`（名称实施时可调），提供两个动作：

- **T1 直接触发 IDE 更新（主路径）**：子类化 `StandalonePluginUpdateChecker`（暴露 `queueUpdateCheck`），在 EDT 调 `queueUpdateCheck { status -> … }`：
  - `status is PluginUpdateStatus.Update` 且 `status.pluginDescriptor.version == manifest.version` → `installPluginUpdate(status, onSuccess, onCancel, onError)`（平台自带进度条 + 安装 + 重启提示）；
  - 其它（版本不符 / `LatestVersionInstalled` / `CheckFailed` / 其它子类）→ 回退 T2；
  - 红线：不覆写 `verifyUpdate`、不碰 `getHostToInstallFrom` / `getPluginDownloader` / `mergeWith`、不提 `Unverified`、不写穷尽 `when`（见 §3.2 红线清单与 §3.4 矩阵）。
- **T2 打开插件页定位本插件（回退）**：`PluginManagerConfigurable.showPluginConfigurable(project, listOf(PluginId.getId(PLUGIN_XML_ID)))`；若抛 `LinkageError`（如未来版本删了该签名）→ 降级 `PluginManagerConfigurableService.getInstance().showPluginConfigurableAndEnable(project, PLUGIN_XML_ID)`。
- **三级兜底链**：T1 →（失败/查不到）T2 →（LinkageError）Service 入口。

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

- **R1（跨版本核对后修订）** 入口签名跨版本稳定：`PluginManagerConfigurable.showPluginConfigurable(Project, Collection)` 与 `StandalonePluginUpdateChecker` 的构造 / `queueUpdateCheck` / `installPluginUpdate` 在 243/262/263 四代逐字节一致 → **直编 + `try/catch (LinkageError)` 兜底，不需要反射**。差异全在周边成员（见 §3.2 红线清单 / §3.4 矩阵）：`verifyUpdate`、`getLastUpdateStatus`、`mergeWith`、`PluginUpdateStatus$Unverified`、`Update` 的 host/downloader getter、`showPluginConfigurable(Component, …)` 一律不碰；`PluginUpdateStatus` 禁穷尽 `when`。
- **R2** 2024.3 的 `updateCheck` 会同时查自定义仓库（若用户注册了 Gitee 内测仓库，返回的 Update 可能来自自定义仓库）→ 回调里用 `status.pluginDescriptor.version == manifest.version` 比对，不一致回退 T2（四代都有 `getPluginDescriptor()`）。
- **R3** 构造 `StandalonePluginUpdateChecker` 需要 `NotificationGroup` 与 `Icon`：用现有通知组 `cn.song.mybatisplus.visualizer.updates` + 插件图标（实施时取 `PluginManagerCore`/插件 icon 资源）。
- **R4** 设置页是否同步改（建议一起改，避免设置页仍走 gateway）；若暂不改，设置页需提示「正式版请到插件市场更新」。
- **R5** T1 只能走 `queueUpdateCheck`（EDT 调用；262/263 的 `updateCheck` 内部要求后台线程，EDT 直调会触发断言；243 直调会阻塞 EDT）；自带 2s 延迟；回调在 EDT。
- **R6** `PluginManagerConfigurable` 自 243 起类级 `@ApiStatus.Internal` → Plugin Verifier 可能报 internal API 告警（非硬失败）；备选入口 `PluginManagerConfigurableService.showPluginConfigurableAndEnable(project, xmlId)`（四代无标注，语义是打开+选中+尝试启用）。
- **R7** 262/263 的 `updateCheck` 内部走 `PluginUpdates.getAllEnabled()`（只覆盖已启用插件）→ 插件被禁用的极端场景 T1 查不到更新 → 回退 T2；243 走旧端点 `/plugins/list?...`（不是 `/api/search/updates/compatible`），243 上「我们提示有新版、T1 查不到」的概率比 262+ 高 → 同样靠回退 T2 兜住。

## 七、实施拆分（建议车道）

- L1 路由核心 `IdePluginMarketplaceRoute` + 通知接线（`StartupUpdateCheck`）。
- L2 设置页 `UpdateSection` 接线。
- L3 测试（路由纯函数 / 通知 / 设置页交互 / 守卫登记）。
- L4 真机验收（IDEA 2026.3 沙盒，U1–U3）。

## 八、实施记录（2026-12-18，L1–L3）

- **分支/worktree**：`lane/update-marketplace-via-ide`，独立工作树 `.worktrees/lane-update-marketplace-via-ide`，基线 `1fe517f48`（未 push、未合 master、未改 `update/update.json`、未启动 IDE）。
- **改动文件**：
  1. 新增 `src/main/kotlin/cn/song/mybatisplus/visualizer/update/IdePluginMarketplaceRoute.kt`（T1/T2/Service 三级路由 + 纯函数 `routeFor` + 可注入 seam）。
  2. `src/main/kotlin/cn/song/mybatisplus/visualizer/update/StartupUpdateCheck.kt`：`update.notification.installNow` 唯一安装按钮改为 `dispatchInstall(project, manifest)` 按 `ManifestSource` 分流；原 `installNow` 更名 `installDirect`（Gitee 直装路径逻辑未改）；新增 seam `directInstallRunner`；`showInstalled*` / `showInstallFailed` / `showBlockedByCopies` 的 `Project` 放宽为 `Project?`（通知动作与单测共用，`notify(project)` 本就接受可空）。
  3. `src/main/kotlin/cn/song/mybatisplus/visualizer/config/UpdateSection.kt`：`runInstall()` 在 `ManifestSource.MARKETPLACE` 时早退（不进 `State.Downloading`、不调 `installRunner`），走新增 seam `marketplaceRouteRunner`；`Available` 状态行在移交后追加一句说明（`marketplaceHandoff`，检查/本地扫描时清空）。
  4. `src/main/resources/messages/MpSqlVisualizerBundle.properties` / `MpSqlVisualizerBundle_zh.properties`：成对新增 `settings.update.marketplace.handoff`（正文无占位符）。
  5. 新增 `src/test/kotlin/.../update/IdePluginMarketplaceRouteTest.kt`（7 例：路由表驱动 3 + seam/兜底 4）。
  6. `src/test/kotlin/.../update/StartupUpdateCheckTest.kt`：+2 例（MARKETPLACE 直装 seam 0 次 / 路由 seam 1 次；GITEE 仍直装 1 次 / 路由 0 次）。
  7. `src/test/kotlin/.../config/UpdateSectionTest.kt`：+1 例（MARKETPLACE 态点「下载并安装」→ `installRunner` 0 次、路由 seam 1 次、状态停 `Available`、状态行含移交说明）。
- **关键决策**：
  - **红线全部按计划执行**：不覆写/不调用 `verifyUpdate`/`getLastUpdateStatus`/`setLastUpdateStatus`/`mergeWith`；不引用 `PluginUpdateStatus$Unverified`（编译产物逐类 `grep` 核验：0 命中）；不调 `getHostToInstallFrom()`/`getPluginDownloader()`（`Update` 实例原样透传给 `installPluginUpdate`）；`PluginUpdateStatus` 只用 `as? PluginUpdateStatus.Update`，无穷尽 `when`；不引用 `PluginUpdateCheckService`/`PluginUpdateInfo`；T2 只用两参 `showPluginConfigurable(Project, Collection<PluginId>)`。
  - 只走 `queueUpdateCheck`（EDT 内 `ApplicationManager.invokeLater` → `queueUpdateCheck`，回调回到 EDT），不直接调 `updateCheck`；checker 实例用 `activeChecker` 强引用到回调落地（`Alarm` 挂在它上面，GC 会丢回调）。
  - 三级兜底：T1 未命中 → `openPluginPageSafely`（T2）→ 捕获 `LinkageError` → `PluginManagerConfigurableService.showPluginConfigurableAndEnable`。T1 的 error 回调也回退 T2（用户可直接在插件页重试）；success 复用既有「已更新，重启生效」通知；cancel 只记日志。
  - 通知组沿用 `cn.song.mybatisplus.visualizer.updates`，图标用仓库既有 `AllIcons.Nodes.Plugin`（不新增资源）。
- **与计划的偏差（1 处，命名/语义口径）**：计划 §3.2 写构造为 `(PluginId, currentVersion: String, NotificationGroup, Icon)`；实机核对 243 源码（`ideaIU-2024.3.7.1-sources.jar`）与 263 javap（`IU-263.8311.190` 的 `intellij.platform.ide.impl.jar`）后确认：第二参在**四代都是 `updateTimestampProperty`**（`PropertiesComponent` 里记录检查时间的 key，字段名 javap 可见），`currentVersion` 是 `open val getCurrentVersion()`（默认读已装版本）。descriptor 一致（都是 `String`），故直接编不影响兼容；实施按真名传常量 `mpvs.update.marketplace.lastCheck`，版本比对仍按计划用 `pluginDescriptor.version == manifest.version`。
  - 另核对 263 javap：`Update` 只有 `getPluginDescriptor()/getPluginDownloader()`，`PluginUpdateStatus` 只剩 3 个子类（无 Unverified），`verifyUpdate` 已不在类上 —— 与 §3.4 矩阵一致。
- **测试读数（全部在车道 worktree）**：
  - 编译：`./gradlew compileKotlin compileTestKotlin` → **BUILD SUCCESSFUL**（4m25s）。
  - 定向：`./gradlew :test --tests "cn.song.mybatisplus.visualizer.update.*" --tests "cn.song.mybatisplus.visualizer.config.UpdateSectionTest" --tests "cn.song.mybatisplus.visualizer.i18n.BundleParityGuardTest"` → **BUILD SUCCESSFUL 1m20s**；`build/test-results/test/` 该批 **33 个类 / 403 tests / 0 failed / 0 errors / 0 skipped**（新增 `IdePluginMarketplaceRouteTest` 7、`StartupUpdateCheckTest` 14、`UpdateSectionTest` 63、`BundleParityGuardTest` 5 均全绿；`update` 包既有 30 类全绿）。
  - i18n/邻近守卫：`./gradlew :test --tests "cn.song.mybatisplus.visualizer.i18n.*" --tests "...convention.BundlePlaceholderArityTest" --tests "...convention.GuardSelfTestCoverageMetaGuardTest" --tests "...config.SettingsPanelSearchableGuardTest" --tests "...config.SettingsRealityGuardTest" --tests "...config.PluginXmlStructureGuardTest"` → **BUILD SUCCESSFUL 1m13s**，**53 tests / 0 failed**。
  - 未新增含 `Guard` 或以 `SourceScanTest` 结尾的测试类（`IdePluginMarketplaceRouteTest` 不在 `GuardSelfTestCoverageMetaGuardTest.GUARD_CLASSES` 登记范围，元守卫自测 8 例仍全绿）。
- **未做项 / 遗留**：
  - **L4 真机验收**（IDEA 2026.3 沙盒 U1–U3：Marketplace 通知点「立即安装」是否走平台自装/正确回退插件页；Gitee 通知原流程不变；设置页 Marketplace Available 点按钮同路由；可选：走 T1 后看该版本 downloads 是否入账）留主控，本次未启 IDE。
  - `PluginManagerConfigurable` 类级 `@ApiStatus.Internal`（243+）→ Plugin Verifier 可能报 internal API 告警（非硬失败，R6 已记）；若将来某代删掉两参签名，`LinkageError` 兜底到 Service 入口已就位。
  - 备选 B 的常量开关（T1 失败现场降级为只走 T2）未做——按计划默认 T1+T2，真机不过时再加。

## 九、合流 / 推送 / CI（2026-12-18 17:0x）

- **合流**：`--no-ff` 合入 master `a6c6ffe22`（车道 4 提交：`37ec787a0` 实现、`d91bd3b29` 测试、`5a9b79d2c` 实施记录、`6e1437c7e` 参数名修正）；索引状态回填 `da7110adc`。
- **主控独立复核**：逐文件看 diff；红线 grep 生产代码 0 命中；车道内 `./gradlew :test`（update.* + UpdateSectionTest + BundleParityGuardTest + 元守卫）**411 tests / 0 failed**、`testFast` **542 类 / 6074 tests / 0 failed / 8 skipped**。
- **推送**：Gitee、GitHub 均 `b1272031b..da7110adc`；三端 HEAD 一致 `da7110adc`。
- **CI**：push-test run `50263482107`（head `da7110adc`）**success**，8 job 全绿（nightly-nudge + fast(1)(2) + test(1)–(5)）。
- **清理**：车道 worktree `.worktrees/lane-update-marketplace-via-ide` 与分支 `lane/update-marketplace-via-ide` 已删除。
- **仍未做**：L4 真机验收（沙盒 U1–U3）。

## 十、L4 真机验收（2026-12-18 17:41–18:06，沙盒 MPSV-ACCEPT-UPDMARKET / IU-2024.3.7.1 / 插件构建版本 2026.12.1）

- **结论**：U1 **PASS**（Marketplace 通知「立即安装」→ 平台 `PluginDownloader` 走 `pluginManager?id=…&uuid=…&updatedFrom=…` 下载 2026.12.18 并安装 → 「插件已更新 / 重启 IDE 后生效」+ 平台重启提示）；U3 **PASS**（设置页 About → 更新与诊断 → 检查更新 → `Available(2026.12.18)` → 下载并安装 → 平台下载器，自研 `downloadAndInstall` 日志 0 条）；T1 失败（平台「Another update … pending installation」）→ error 回调回退 T2 打开 Plugins 页（Installed 显示插件 + Restart IDE）**PASS**；U2（Gitee 直装）**单测收口未真机**（同会话已有 pending 更新，代码未改动）。
- **明细**：`docs/验收文档/20261218-1806-T-UpdateMarketplaceViaIde-L4真机验收文档.md`。
- **观察**：设置页首次「检查更新」撞上探测 4s 总预算超时（`probe=called(4001ms, release=null)` → UpToDate），再点一次成功（2199ms）——既有 `TOTAL_BUDGET_MS` 语义，非本次引入。
