# T-MarketplaceHotUpdate：Marketplace 正式版更新恢复免重启（改走平台 `installDynamically`）

- 立项：2026-12-25 09:05（Asia/Shanghai）
- 来源：用户 2026-12-25 08:54「有问题 为什么我日常idea2026.3 更新插件后 需要重启idea了 之前都是热更新的」→ 09:02「可以 立项 派子智能体去做」（拍板方案 A）
- 状态：🟢 已实施（`614acbdde`）· 待主控真机收口（车道 `lane/marketplace-hot-update`）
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

## 七、实施记录（2026-12-25，车道 `lane/marketplace-hot-update`）

### 7.1 落地形态（提交 `614acbdde`）

- `RouteChecker.start()` 命中 `PluginUpdateStatus.Update` 且 `update.pluginDescriptor.version == manifest.version` 后不再直接 `installPluginUpdate`，改调 `onMatchedUpdate(update, callbacks, restartInstaller)` → `dynamicInstaller` seam（默认 `installUpdate`）。
- `installUpdate`：反射解析能力面（`DynamicInstallApi`：`createDownloader(IdeaPluginDescriptor,String,BuildNumber)` / `prepareToInstall(ProgressIndicator)` / `installDynamically(JComponent)`，**一次缓存、零编译期引用** `com.intellij.openapi.updateSettings.impl.PluginDownloader`）→ `acquireDownloader`（先反射 `Update.getPluginDownloader()`，无则 `createDownloader(descriptor, null, null)`）→ 后台 `Task.Backgroundable(null, update.task.download, 可取消)`。
- 结果映射：`prepareToInstall` false/抛异常 → `onError`（T2 打开插件页）；`installDynamically` true → `InstallOutcome.HOT`（`installedLive.*`，title 传插件名、content 传版本号）；false → `InstallOutcome.RESTART`（`installed.*` 重启文案），**不再调 `installPluginUpdate`**；`installDynamically` 抛异常（平台只在回退 `install()` 后才抛 IOException）→ `onError`。
- 兜底：`update` 非 `PluginUpdateStatus.Update` / 能力面任一方法缺失 / downloader 取不到 → `restartInstaller()`（＝现状 `installPluginUpdate`，其 success 映射为 `RESTART`）。
- 派发：热装动作在 `Task.Backgroundable` 的平台池线程上跑（不进 EDT）；结果回调经 `invokeLater(..., ModalityState.nonModal())`（恒 write-safe，禁用 `any()`）；卸载/装载由平台自己派发，不重做 `DynamicInstallSupport` 的模态编排。
- 新增 seam：`dynamicInstaller` / `downloaderFactory` / `defaultCallbacks`（internal 可见）+ 纯函数 `outcomeForDynamicInstall` / `successNotificationKeys`；`resetForTest()` 一并复位。
- 未新增 bundle key（复用 `update.task.download` 与 `installed.*` / `installedLive.*`）；通知结构与按钮不变（单条 INFORMATION，无动作按钮）。

### 7.2 读数

- `./gradlew compileKotlin compileTestKotlin`：BUILD SUCCESSFUL（冷工作树首轮约 16 分钟）。
- `./gradlew :test --tests "cn.song.mybatisplus.visualizer.update.IdePluginMarketplaceRouteTest"`：**16-0-0-0**（tests=16 skipped=0 failures=0 errors=0，XML `build/test-results/test/TEST-…IdePluginMarketplaceRouteTest.xml`）。注意必须写 `:test`（裸 `test` 会在 `:engine-jar:test` 等子项目上因 `--tests` 过滤不到而失败）。
- 反向验证（手工摘除，`outcomeForDynamicInstall` 改为恒返回 `RESTART`，等价「走平台 `install()` 重启路径」）：**16-2-0-0**（`hotInstallTakesDynamicPathAndSkipsPlatformRestartInstall` 与 `outcomeForDynamicInstallMapsPlatformReturnValue` 转红）；`git checkout` 还原后复跑 **16-0-0-0**。
- 未跑：`testShards` / `verifyGate` / `verifyPlugin`（交 CI）；真机（2026.3 从旧版热更新到 2026.12.24）**未跑，交主控**。

### 7.3 遗留风险（真机收口要看的两条）

1. **243 上 `installDynamically` 大概率退化成 RESTART**：243 的 `PluginDownloader.unloadDescriptorById` 显式 `.withWaitForClassloaderUnload(true)`（`PluginDownloader.java:363-372`）→ `unloadClassLoader` 走 `GCWatcher.tryCollect(5000ms)` 强制 GC 等 classloader 被回收；而本路径的调用栈里必然有插件自身 classloader 的帧（插件发起的自更新），classloader 收不掉 → 返回 false → 平台回退 `install()`（行为等同现状，不劣化，但拿不到热替换）。**263（用户日常 2026.3）不同**：`PluginDownloader$Companion.access$unloadDescriptorById` 调的是单参 `DynamicPlugins.unloadPlugin(PluginMainDescriptor)`（默认 `waitForClassloaderUnload=false` → 超时 0 → 直接置空 classloader 即返回 true），所以 263 上热替换可达。真机验证必须盯 `idea.log` 的 `marketplace hot install: installDynamically appliedWithoutRestart=` 一行。
2. **263 的 `installDynamically` 内部用 `TasksKt.runWithModalProgressBlocking`**（javap 字节码实证）——它会在后台线程弹一个模态进度框；若当时已有模态对话框，可能被推迟。真机上若看到「点了没反应/进度框没出」，先查这一条。

### 7.4 与计划原文的偏差（已评估，均为收紧）

- 计划 §4.3 的 seam 签名 `(Update, InstallCallbacks) -> Unit` 改为 `(Any?, InstallCallbacks, () -> Unit) -> Unit`：多出的第三个参数是 `restartInstaller`（兜底要在 `RouteChecker` 内调 `installPluginUpdate`，那是 checker 的 protected 成员）；第一个参数用 `Any?` 是为了单测不构造平台 `Update`（单测传 `null`）。
- `InstallCallbacks.onSuccess` 由 `() -> Unit` 改成 `(InstallOutcome) -> Unit`：HOT/RESTART 文案不同，且通知结构不变。
- `InstallOutcome` 只有 `HOT` / `RESTART` / `FAILED` 三值；「能力面不可用 → 落回 `installPluginUpdate`」不进枚举，由 `restartInstaller` 回调直接承接（避免把「不适用」混进结果值域）。**合流门禁修正 `0da6c9603` 已删 `FAILED`**（`EnumReachabilityGuardTest` 判死常量：失败路径直接走 `onError`，`FAILED` 无产出点），现为二值 `HOT` / `RESTART`。

## 八、真机回执与热修（2026-12-25，T-MarketplaceHotUpdateHotfix）

- **真机（用户日常 IDEA 2026.3，IU-263.9005.84；插件 2026.12.19）**：10:56:49 检查更新命中 `2026.12.21 (MARKETPLACE)` → 10:57:24 `PluginDownloader` 经 `pluginManager?...` 下载成功（`prepareToInstall` true）→ 10:57:57 `IdePluginMarketplaceRoute - marketplace hot install: installDynamically failed — Access is allowed from Event Dispatch Thread (EDT) only`（栈：`PluginDownloader.installDynamically(PluginDownloader.kt:305)` → `runWithModalProgressBlocking` → `LaterInvocator.enterModal`）→ 走 `onError` 回退 T2 打开插件页。
- **根因**：263 的 `PluginDownloader.installDynamically` 内部走 `runWithModalProgressBlocking`，`LaterInvocator.enterModal` 断言 **EDT only**；我们的热装任务在 `Task.Backgroundable` 池线程上调它。243 平台自己也是在 `PluginInstallOperation.java:308/378` 的 `invokeAndWait` 里调它（`PluginInstaller.installAndLoadDynamicPlugin`）。
- **修复（`dc15a9f90`）**：新增 `edtRunner` seam（默认 `Application.invokeAndWait`，已在 EDT / 无应用时就地执行）+ `internal fun runOnEdtAndWait`（异常原样抛回，调用方仍按 `FatalErrors` 分流）；`installDynamically` 的反射调用包进 `runOnEdtAndWait`；`resetForTest` 复位 seam；KDoc 订正（`prepareToInstall` 后台线程 / `installDynamically` 必须 EDT）。
- **读数**：`:test --tests IdePluginMarketplaceRouteTest --tests BannedApiScanRuleTest --tests GuardSelfTestCoverageMetaGuardTest` **39-0-0-0**（路由 19＝原 16＋新增 3：`edtRunner` seam 派发 / 失败原样抛回 / 源码锚点「`installDynamically` 调用必须包在 `runOnEdtAndWait` 里」）；反向探针把 `runOnEdtAndWait {` 改 `run {` → 恰红 1 例（`installDynamicallyCallSiteIsWrappedInEdtDispatch`）→ 还原复绿。
- **待办**：重打测试包（`deed.67.f5`）让用户在 263 上重测；真机通过后回填本节的 `appliedWithoutRestart=true` 读数。

## 九、真机通过 + 首屏延迟热修（2026-12-25 12:2x，T-MarketplaceHotUpdateHotfix2）

- **真机读数（日常 IDEA 2026.3，IU-263.9005.84；插件 deed.67.f5 → 2026.12.21）**：`12:25:39` `PluginUpdateRunner check … merged=Available(2026.12.21)` → 通知「SQL Visualizer: 发现可用更新 / 版本 2026.12.21（Marketplace 通道）」→ `12:26:59` `PluginDownloader - downloading … 2026.12.21 from https://plugins.jetbrains.com/pluginManager?…` → `12:27:35` **`marketplace hot install: installDynamically appliedWithoutRestart=true`** → `marketplace update hot-installed (version=2026.12.21, no restart required)` → 通知「SQL Visualizer 已更新 / 已更新至版本 2026.12.21，已立即生效，无需重启。」。**263 热替换链路真机 PASS**（无重启、无插件页跳转）。
- **新问题（用户 12:28）**：点「立即安装」后要等很久才出现「正在下载插件更新」进度条。日志：通知 12:25:39 出现 → 平台 `MarketplaceRequests - Looking for the last compatible plugin updates` 到 `12:26:52` 才发（首屏被拖了几十秒）。
- **根因**：`RouteChecker.start()` 用 `queueUpdateCheck`——它把检查挂在 `Alarm(updateDelay=2s)` 上且要等 EDT 调度；IDE 刚启动/建索引忙时被推后几十秒，用户侧＝「点了没反应」。检查本身（平台 Marketplace 搜索）只要 ~6s。
- **修复（`7664db73d`）**：`start()` 改为点击瞬间起 `Task.Backgroundable(title = update.task.check)`，在后台线程直接调 `updateCheck`（平台本来就要求后台线程）；进度条点击即出，检查完回调再进下载任务。单测加源码锚点 `routeCheckerRunsPlatformCheckInImmediateBackgroundTask`（必须 `Task.Backgroundable` + `updateCheck {`、不得再 `queueUpdateCheck`）。
- **读数**：`IdePluginMarketplaceRouteTest` **20-0-0-0**、`BannedApiScanRuleTest` 12-0-0-0；反向探针把 `updateCheck {` 改回 `queueUpdateCheck {` → 恰红 1 例 → 还原复绿。
- **待办**：重打测试包（`deed.67.f6`）复测首屏延迟。

### 9.1 复测读数（2026-12-25 12:36，`deed.67.f6` → 2026.12.21，用户日常 IDEA 2026.3 / IU-263.9005.84）

- `12:36:12` `check: gitee=250ms result=UpToDate probe=called(2616ms, release=2026.12.21) merged=Available(2026.12.21)` → 通知「版本 2026.12.21（Marketplace 通道）」。
- `12:36:24.508` 平台 `MarketplaceRequests - Looking for the last compatible plugin updates`（点击「立即安装」后立刻发，不再等 2s Alarm / EDT 调度）→ `12:36:29.108` `PluginDownloader - downloading … 2026.12.21 from https://plugins.jetbrains.com/pluginManager?…`（检查 ~4.6s）→ `12:37:16.287` **`marketplace hot install: installDynamically appliedWithoutRestart=true`** → `12:37:16.353` `marketplace update hot-installed (version=2026.12.21, no restart required)`。
- 用户确认「正常了」（点击后进度条即时出现）。
- 附注（平台侧噪声，非本仓）：`12:36:39` 平台 blockmap 差量下载回退整包——`MarketplacePluginDownloadService - 无法通过块映射下载插件` / `NoSuchAlgorithmException: MessageDigest not available`（平台自身告警），随后改走整包下载并成功。
- **真机验收闭环**：263（2026.3）Marketplace 正式版更新 → 免重启热替换 + 首屏即时进度，两项均 PASS。

