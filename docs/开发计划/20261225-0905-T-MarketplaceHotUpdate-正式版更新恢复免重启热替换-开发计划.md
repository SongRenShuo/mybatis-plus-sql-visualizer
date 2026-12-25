# T-MarketplaceHotUpdate：Marketplace 正式版更新恢复免重启（改走平台 `installDynamically`）

- 立项：2026-12-25 09:05（Asia/Shanghai）
- 来源：用户 2026-12-25 08:54「有问题 为什么我日常idea2026.3 更新插件后 需要重启idea了 之前都是热更新的」→ 09:02「可以 立项 派子智能体去做」（拍板方案 A）
- 状态：🟡 已立项 · 待实施（车道 `lane/marketplace-hot-update`）
- 基线：master `8e77ddc42`（本地，未推）
- 前置：`docs/开发计划/20261218-1543-T-UpdateMarketplaceViaIde-正式版更新改走IDE插件市场-开发计划.md`（本计划是对它的增量修订）

## 一、背景与证据

2026-12-25 08:54 用户在日常 IDEA 2026.3（`IU-263.9005.84`）里把插件从 `2026.12.23-beta.1` 更新到 `2026.12.24`，插件页出现「重启 IDE」按钮，而此前多次更新都是热替换（不重启）。

`IntelliJIdea2026.3/log/idea.log` 证据链（本地时间）：

| 时间 | 行 | 内容 |
|---|---|---|
| 08:49:22 | PluginUpdateRunner | `check: gitee=594ms result=UpToDate probe=called(1997ms, release=2026.12.24) merged=Available(2026.12.24)` |
| 08:50:09 | IdePluginMarketplaceRoute | `marketplace update installed by IDE plugin manager` |
| 08:50:38 | PluginDownloader | `downloading plugin MyBatis SQL Visualizer … version 2026.12.24 from plugins.jetbrains.com/pluginManager?…updatedFrom=2026.12.23-beta.1&id=…&uuid=…` |
| 08:50:50 | PluginAutoUpdateService | `updates for plugins Air, MyBatis SQL Visualizer were downloaded (2 updates are prepared in total)` |
| 12-23 13:03:28 | DynamicInstallSupport | `dynamic install succeeded — plugin hot-reloaded to 2026.12.23-beta.1`（上一次热更新＝自研热装，走 `installFromLocal`） |

**结论**：不是 2026.3 的问题，也不是 12.24 这版的回归。2026.12.21 起 `T-UpdateMarketplaceViaIde` 把 Marketplace 来源的更新改交给 IDE 插件市场（`IdePluginMarketplaceRoute` 的 T1 路径），而该路径内部用 `StandalonePluginUpdateChecker.installPluginUpdate` → `PluginDownloader.install()`，是平台的重启安装路径。自研热装（`DynamicInstallSupport`）现在只服务 Gitee 内测通道 / 本地目录通道。

## 二、现状（代码定位）

| 位置 | 现状 |
|---|---|
| `update/IdePluginMarketplaceRoute.kt:213-235` `RouteChecker.start()` | `queueUpdateCheck { status -> … }`：命中 `PluginUpdateStatus.Update` 且 `update.pluginDescriptor.version == manifest.version` → `installPluginUpdate(update, onSuccess, onCancel, onError)`；否则 `onFallback()`（T2 打开插件页） |
| 同文件 `defaultCallbacks` / `notifyInstalled` | 成功 → `LOG.info("marketplace update installed by IDE plugin manager")` + 通知 `update.notification.installed.title/content`（文案＝「插件已更新 / 重启 IDE 后生效」） |
| `update/DynamicInstallSupport.kt` | 自研热装（反射探测能力族 → `DynamicPlugins` unload + install + load，`ModalityState.NON_MODAL` + write-safe 派发）；已有热装成功通知 key `update.notification.installedLive.title/content`（「已更新至版本 {0}，已立即生效，无需重启」） |
| `messages/MpSqlVisualizerBundle*.properties:966-970 / 927-931` | `installed.*`（重启文案）与 `installedLive.*`（热生效文案）都在 |
| `test/.../update/IdePluginMarketplaceRouteTest.kt` | 既有单测（seam：`routeInstaller` / `directTrigger` / `pluginPageOpener` / `callbacksFactory`） |

## 三、平台机制（反编译核实，2026-12-25）

编译基线 2024.3.7.1；243 读 `~/.gradle/.../ideaIU-243.28141.41-sources.jar` 源码，263 读本机 `AppData/Local/Programs/IntelliJ IDEA/lib/intellij.platform.ide.impl.jar`（`javap`）。

| 事实 | 243 | 262/263 | 备注 |
|---|---|---|---|
| `PluginDownloader.install()` | ✅ | ✅ | 重启安装（`PluginInstaller.installAfterRestartAndKeepIfNecessary`） |
| `PluginDownloader.installDynamically(JComponent): boolean` | ✅（源码 line 340） | ✅ | 动态：`DynamicPlugins.allowLoadUnloadWithoutRestart(descriptor)` && unload && `PluginInstaller.installAndLoadDynamicPlugin(file, owner, descriptor)`；**任一失败则内部回退 `install()` 并返回 false**（两代都这样，263 字节码见 `install()` 调用） |
| `PluginDownloader.prepareToInstall(ProgressIndicator): boolean` | ✅ | ✅ | 下载到临时文件（`tryDownloadPlugin` → `MarketplacePluginDownloadService.downloadPlugin(myPluginUrl)`，URL 即 pluginManager 端点含 uuid，**照样计下载量**）；返回 false 表示失败 |
| `PluginDownloader.createDownloader(IdeaPluginDescriptor, String?, BuildNumber?): PluginDownloader`（静态） | ✅ | ✅ | 243 源码：`host == null` 时走 `MarketplaceUrls.getPluginDownloadUrl(descriptor, getMarketplaceDownloadsUUID(), buildNumber)` |
| `PluginUpdateStatus.Update.getPluginDownloader()` | ❌ | ✅ | 243 的 `Update` 只有 `hostToInstallFrom` |
| `PluginUpdateStatus.Update.getPluginDescriptor()` | ✅ | ✅ | 四代都有 |
| `StandalonePluginUpdateChecker.installPluginUpdate(Update, …)` | ✅ | ✅ | 现状用的重启路径 |

`PluginDownloader` 类本身在 243 源码里**没有**类级 `@ApiStatus.Internal`；`installDynamically` 也无标注（不新增 Marketplace internal 违规）。

## 四、方案（用户拍板的方案 A）

### 4.1 主路径（把 T1 的「安装」一步换成平台热装）

`RouteChecker.start()` 命中 `Update` 且版本一致时，不再直接 `installPluginUpdate(...)`，改为走新方法 `installUpdate(update, callbacks)`：

1. **取 downloader**（两代都能拿到，不直接引用跨代 getter）：
   - 先反射 `update.javaClass.getMethod("getPluginDownloader")` → 命中（262/263）就用它；
   - 没有该方法（243）→ `PluginDownloader.createDownloader(update.pluginDescriptor, null, null)`（编译期静态调用，243/263 同签名；host 传 null 走 marketplace URL）。
2. **后台任务**（`Task.Backgroundable`，可取消，同平台 `installPluginUpdate` 的形态）：
   - `prepareToInstall(indicator)` 返回 false / 抛 `IOException` → `callbacks.onError()`（现有实现回退 T2 打开插件页）。
   - 返回 true → `installDynamically(null)`：
     - `true` → 热替换成功：`callbacks.onSuccess()`（改用热生效通知，见 4.2）；
     - `false` → 平台内部已回退 `install()`（**已装但需重启**）：走「已更新，重启生效」通知（现有 `installed.*` 文案）。**不得**再调一次 `installPluginUpdate`（会双装）。
3. **兜底**：反射拿 downloader 失败 / `installDynamically` 方法缺失（未来代删除）→ 落回 `installPluginUpdate(update, callbacks)`（现状重启路径，行为不变）。

### 4.2 回调与通知

`InstallCallbacks` 保持三回调不变，新增结果维度（枚举 `InstallOutcome { HOT, RESTART, FAILED }` 或等价 seam）：

- `HOT` → `LOG.info("marketplace update hot-installed …")` + 通知 `update.notification.installedLive.title/content`（带 version）；
- `RESTART` → `LOG.info("marketplace update installed by IDE plugin manager (restart required)")` + 现有 `installed.*`；
- `FAILED` → 现有 `onError`（回退 T2）。

通知结构/按钮不变（仍单按钮），只换文案 key。

### 4.3 seam 与可测性

把「真实安装动作」抽成可注入 seam，例如：

```kotlin
internal enum class InstallOutcome { HOT, RESTART, FAILED }
internal var dynamicInstaller: (PluginUpdateStatus.Update, InstallCallbacks) -> Unit = { u, cb -> installUpdate(u, cb) }
```

（真实实现只在真实 IDE 里跑，单测注入 fake 断言「走了热装入口 / 回退链」。）

### 4.4 红线

- 不直接引用 `getPluginDownloader` / `hostToInstallFrom`（跨代互斥），只用反射 + 存在性判定；`createDownloader` / `prepareToInstall` / `installDynamically` 是 243/263 共有签名，可编译期直调。
- 不引入任何 `@ApiStatus.Internal` 类（`PluginManagerConfigurable` 等；见 T-MarketplaceProblems）。
- 不碰 Gitee 通道 / `DynamicInstallSupport` / `UpdateApi.download` / `MarketplaceUpdateProbe` / `update/update.json`。
- 卸载发生在插件自身类加载器里 —— 先读 `docs/memory-archive/pitfalls/pitfall-inplace-plugin-update-classloader-residue.md` 与 `pitfall-hot-update-settings-apply-cnfe.md`，沿用 `DynamicInstallSupport` 已验证的派发口径（`ModalityState.NON_MODAL` + write-safe；必要时把 `installDynamically` 放到应用级调度器上跑，别在插件类加载器帧里同步等卸载）。
- `installDynamically` 返回 false 时**不许**再调 `installPluginUpdate`（平台已内部 `install()`）。
- 不写穷尽 `when (PluginUpdateStatus)`（sealed 子类数各代不同）。

### 4.5 不做

- 不把方案 B（打开插件页让用户点更新）改为主路径——保留为 T2 兜底。
- 不碰平台 `PluginAutoUpdateService` 的自动更新（那是平台行为）。
- 不改 Gitee 内测通道的热装（已工作）。

## 五、验收

### 5.1 单测（`IdePluginMarketplaceRouteTest` 增用例）

1. `Update` 命中 + 注入 fake `HOT` → 断言走了热装入口、onSuccess 被调、通知走 `installedLive` 文案、未调 `installPluginUpdate`。
2. 注入 fake `RESTART` → onSuccess + `installed` 文案（重启），不双装。
3. 注入 fake `FAILED` → onError → T2 打开插件页。
4. 版本不符 / 非 Update 状态 → T2（既有用例保持）。
5. downloader 获取：反射缺失分支（模拟 243 形态）→ 走 `createDownloader`；反射命中分支 → 走 `getPluginDownloader`。

### 5.2 反向验证（至少一条）

- 把 `installUpdate` 里的 `installDynamically` 换成 `install()`（或直接改回 `installPluginUpdate`）→ 用例 1 必红；还原后全绿，贴两次读数。

### 5.3 编译与定向

- `./gradlew compileKotlin compileTestKotlin`、`./gradlew test --tests "cn.song.mybatisplus.visualizer.update.IdePluginMarketplaceRouteTest"`（及新增类）。
- 若新增文件名含 `Guard` 或 `SourceScanTest` 结尾 → 同提交登记进 `GUARD_CLASSES`（见 `docs/LESSONS.md` L172）。
- 全量 `testShards` / `verifyGate` 不本地跑，交 CI（推送后）。

### 5.4 真机（2026.3，待实施后主控收口）

- 做法：在 2026.3 沙盒/日常装一个旧版（如 2026.12.21 的 zip），再触发插件「检查更新」→ 命中 Marketplace 2026.12.24 → 应走 `installDynamically`：日志出 `marketplace update hot-installed`、版本立即变 `2026.12.24`、插件页**不出**「重启 IDE」按钮；同时 `idea.log` 应仍出现 `PluginDownloader … pluginManager?…uuid=…` 下载行（下载量照计）。
- 环境受限/当天无新版可测时，如实记「真机项未跑 + 原因」，不得拿单测冒充实测。

## 六、车道与写集

- 车道：`lane/marketplace-hot-update`，工作树 `.worktrees/marketplace-hot-update`（基线 `8e77ddc42`）。
- 写集：`src/main/kotlin/cn/song/mybatisplus/visualizer/update/IdePluginMarketplaceRoute.kt`、`src/test/kotlin/cn/song/mybatisplus/visualizer/update/IdePluginMarketplaceRouteTest.kt`（可新增测试类）、`CHANGELOG.md` `[Unreleased]`、本计划册（回填实施记录）、`docs/索引/开发计划.md`（状态行）。
- 不动：`update/update.json`、`DynamicInstallSupport.kt`、Gitee 通道相关、其它车道。
- 红线：不 push、不合流、不建 tag。
