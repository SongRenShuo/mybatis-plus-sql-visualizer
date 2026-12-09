# T-ChannelBridge：内测渠道用户收不到 Marketplace 正式版更新——更新来源记账的通道合流

> 立项时间：2026-12-09 13:20（Asia/Shanghai）
> 任务源：用户真机报障 + 明确诉求「内测渠道的可以正常接收插件市场的版本更新，这是 bug 需要解决」
> 状态：**执行级验证已完成 + 并行会话评审已并入（13:45 修订 4 处），T1/T2/T3/T6/T7 实施中（车道 `lane/channelbridge`）**
> 关联：`20261208-1350-T-UpdateSource-…`（来源记账本体，本单是它的**语义修正**）、`20261208-1325-T-MultiCopy-…`、T-DynUpdate、T-LocalUpdateDir、`plugins.jetbrains.com/plugin/33633-mybatis-sql-visualizer`

---

## 零、结论（30 秒版）

1. **不是缓存、不是比较器、不是市场审核**。是平台的一条硬规则：**每个插件只有一条更新来源记账，且来源之间不能串**（`PluginUpdateSource.canInstallUpdatesFrom`：`marketplace↔marketplace`、`nightly↔nightly`、**同一自定义 host↔同一 host**）。
2. 我们的自研安装器装完把来源写成了 **Gitee 自定义仓库**（T-UpdateSource T3 的优先级：自定义 host 可达就用它）。于是平台认死「这个插件从 Gitee 更新」，Marketplace 的 2026.12.9 **在平台眼里不是"优先级低"，是"不合法来源"**，永远不会被选中。
3. 更要命的是：平台自己的「来源初始化」**永远写 Marketplace**（真机 2026-12-08 13:42:59 日志实证）。也就是说 **旧行为是在跟平台自愈对着干**——平台想写成 Marketplace，我们每次装完又把它改回 Gitee。
4. 治法：**来源恒写 Marketplace**（必须走 `createMarketplacePluginUpdateSourceId()`，这样内网镜像也自动跟随），正式版交给平台推、beta 交给自研更新器；再加一条自研侧的「市场版本兜底探测」，让插件自己的「检查更新」也能拿到正式版。四案对比见 §四，推荐 **A + C**。
5. **已执行级验证**（拿你 IDE 里那份平台 jar 真跑出来的真值表，见 §2.7）：来源=Gitee 时市场更新**判定为不允许**，来源=Marketplace 时**允许**；且平台自带「改完立刻用于更新检查」的文案，**改来源不需要重装**。
6. **过滤不是灰度，是 263 的默认行为**：四个 Registry 键 `defaultValue="true"`（§2.6 实测）。任何 2026.3 用户来源写成 Gitee 就等于**永久**拿不到市场更新，不是概率问题。

---

## 一、现象与真机时间线（2026-12-09）

| 时刻 | 事件 | 读数 |
|---|---|---|
| 12:37 | 插件页：已装 `2026.12.8-beta.2`，市场 2026.12.9 **无更新按钮** | 用户截图 |
| 12:07 | IDE 缓存了 2026.12.9 的更新元数据 | `plugins/update-meta/1234554.json`（mtime 12:07） |
| 12:06 / 12:27 | 平台发起过「Looking for the last compatible plugin updates for: …」，本插件 id **在列表里** | `idea.log:18028/20722/22328` |
| 13:10 | 用户把同一个包用 **Install from Disk** 又装了一遍 → 更新按钮**立刻出现**，升级 2026.12.9 成功 | 用户截图 + `pluginUpdateSources.xml` |
| 13:13 | 账本当前条目 = `host="https://plugins.jetbrains.com/pluginManager"` | 平台自己写的 |

> 对照组本身就是结论：**同一个插件包、同一台机器、同一个 IDE**，只有"谁装的"不同，行为就相反。

---

## 二、平台机制取证（IDEA 2026.3 / IU-263.7307.200）

### 2.1 一条来源 = 一个通道（决定性事实）

`PluginUpdateSource.canInstallUpdatesFrom(other)` 只放行三种组合：

```
marketplace  ↔ marketplace
nightly      ↔ nightly
自定义 host  ↔ 同一个自定义 host
```

→ 来源 = Gitee 时，Marketplace 更新**根本不在候选集里**。这不是"建议"层面的偏好，是判定层面的排除。**执行级真值表见 §2.7。**

### 2.2 我们的写入点（问题的来源）

`PlatformPluginInstaller.syncUpdateSource()` / `DynamicInstallSupport.syncUpdateSource()`：

```kotlin
val host = if (UpdateSourceHosts.reachable(UpdateSourceHosts.REPO_URL)) UpdateSourceHosts.REPO_URL else null
```

`REPO_URL = https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update/plugins.xml`。
Gitee 公开仓库**当然可达** ⇒ 每一次自研安装都**必然**写 Gitee ⇒ 内测用户**必然**收不到市场更新。不是偶发，是设计使然。

### 2.3 平台自己怎么补这条账

`PluginUpdateSourceInitializer`：先拿 `RepositoryHelper.getCustomPluginRepositoryHosts()`（用户配的自定义仓库），再查 Marketplace。我们没让用户配仓库（T-UpdateSource B 案只发了 `plugins.xml`，没自动改用户全局配置）⇒ 候选集为空 ⇒ **只能落 Marketplace**。

与 §2.1 合起来看：**平台的方向是 Marketplace，我们的方向是 Gitee，两边在打架**，而每次自研安装都是我们赢。

### 2.4 为什么 Install from Disk 立刻生效

平台自己的安装流程会写来源（Marketplace），且 §2.1 允许 marketplace→marketplace。所以"装完就有更新按钮"。

### 2.5 隐藏风险：版本乒乓

来源改成 Marketplace 后，平台会把内测用户升级到正式版；如果之后发的 beta 版本号**低于**当时正式版，自研更新器又会把他拉回 beta —— 来回跳。
`VersionComparator` 已委托平台比较器（`-beta.N < 正式版`，数值段仍按数字比），所以**只要版本号单调递增就不乒乓**；需要在安装前置门补一条跨通道单调守卫（T6）。

### 2.6 四个 Registry 键：`defaultValue` 全是 `true`（不是灰度）

`intellij.platform.ide.core.impl.jar!/intellij.platform.ide.core.impl.xml` 与 `intellij.idea.ultimate.customization.jar!/META-INF/plugin.xml` 两份描述符读数一致：

| 键 | defaultValue | description |
|---|---|---|
| `platform.enable.plugin.update.source.feature` | **true** | Enables plugin update sources feature (IJPL-171317) |
| `platform.limit.plugin.update.source.by.configured.one` | **true** | Restricts updating plugins to the configured source (IJPL-171317) |
| `platform.make.plugin.update.source.visible.in.ui` | **true** | Makes plugin update sources visible in UI (IJPL-171317) |
| `platform.disable.plugin.update.sources.ui.and.filtering.for.internal.users` | **true** | Hides plugin update sources in the UI and disables plugin update source filtering for internal users |

**结论**：过滤是 263 的**默认行为**，不是灰度期侥幸。第四个键只对 JetBrains 内部用户关掉过滤，与我们无关。
（修订：立项时沿用了「默认关闭、属灰度期侥幸」的旧结论，该结论对 263 发行版**错误**，以本表为准。）

### 2.7 验证读数（2026-12-09 13:25–13:35，执行级，不是推理）

**V1 来源兼容性真值表**——直接加载你 IDE 里的 `intellij.platform.ide.impl.jar`，反射构造 `Repository(host, isMarketplace, isNightly)` 并调用 `canInstallUpdatesFrom`（JBR 21 实跑）：

```
行 = 插件已登记的来源    列 = 更新包来自哪里    YES = 允许从该处安装
                 MARKETPLACE    GITEE(ours)    OTHER-CUSTOM   NIGHTLY
MARKETPLACE      YES            -              -              YES
GITEE(ours)      -              YES            -              -
OTHER-CUSTOM     -              -              YES            -
NIGHTLY          YES            -              -              YES

MARKETPLACE : semanticPriority=2 | name=JetBrains Marketplace | isMarketplace=true
GITEE(ours) : semanticPriority=0 | name=<host 原样>            | isMarketplace=false
NIGHTLY     : semanticPriority=3 | name=JetBrains Marketplace
```

三条读数直接决定设计：
- **GITEE 行只有自己那一列 YES** ⇒ 市场更新被排除，根因坐实。
- **MARKETPLACE 行对 NIGHTLY 也 YES** ⇒ 来源选市场不会挡掉 nightly 用户。
- `semanticPriority`：`NIGHTLY 3 > MARKETPLACE 2 > CUSTOM 0`。

**V2 过滤发生在"更新检查"层，不只是 UI**——`intellij.platform.ide.updateChecker.jar` 的 `UpdateChecker.getInternalPluginUpdates` 常量池同时引用
`PluginUpdateSourceService.isPluginUpdateFilteredAgainstPluginUpdateSource` 与 `PluginUpdateSourceService.getPluginUpdateSourceId`；
另有一个**同名但不同归属**的 `getMatchingPluginUpdateSource`，它是 `UpdateChecker` 自己的私有方法，**不在** `PluginUpdateSourceService` 接口上（该接口成员实测只有 `getPluginUpdateSourceId` / `setPluginUpdateSourceId` / `erasePluginUpdateSourceId` / `getAllSources` / `isMissingPluginUpdateSource` / `isUpdateable` 六个业务成员）。
⇒ 就算绕开插件页，平台也不会把市场更新算进「可用更新」。

**V3 改来源不需要重装**——平台自带文案（`IdeBundle.properties`）：
- `plugins.configurable.update.source.success.banner = The selected option will now be used to check for updates.`
- `plugin.update.source.settings.label = Updates from:`
- `plugins.configurable.unknown.update.source.action.text = Choose where to get updates from`

**V4 UI 侧是响应式的**——`com.intellij.ide.plugins.newui.PluginUpdateSourceFilter` 用 `MutableStateFlow` + `sourceChanged` + `flowCombine`，把更新分成 `enabledUpdates` / `disabledUpdates` 两桶，来源一变就重算。⇒ **改来源后不用重启**（P-1 闭合）。

**V5 市场侧取数可用**（今日实测）：`/api/plugins/33633/updates` 返回 `2026.12.9`（`since=243.0`、`until` 空、`channel` 空）；`downloads.marketplace.jetbrains.com/files/33633/1234554/…zip` 可下载 8,963,298 字节，包内 `plugin.xml` 的 `id`/`version` 与市场一致，顶层目录 `mybatis-plus-sql-visualizer/` 与现有安装链兼容。

**V6 版本比较前提**（复核方独立实跑）：`2026.12.9-beta.2` vs `2026.12.9` → **-1**；`beta.10` vs `beta.9` → **1**。T6 的前提成立。

---

## 三、根因

| # | 根因 | 证据 |
|---|---|---|
| R1 | **来源语义选错**：把「内测通道」写成了平台级的唯一更新来源 | §2.1 + §2.7 V1 + §2.6（默认启用） |
| R2 | 决策函数只看「Gitee 可达吗」，没有「内测用户也要能升正式版」这条约束 | `UpdateSourceHosts.reachable` 是唯一判据 |
| R3 | **没有迁移**：已经写进账本的老用户不会被纠正，除非重装 | 用户这台机器就是实例 |
| R4 | 自研更新器只认 Gitee 清单，**不知道市场有没有更高正式版**，所以平台不推时我们自己也拿不到 | `PluginUpdateRunner.check` 只读 `update.json` |
| R5 | 没有可视化/开关：用户不知道自己被锁在哪个通道，也没有出口 | 关于页只有一行只读状态 |

**一句话**：我们把「内测通道」实现成了「排他通道」。平台的模型是「一个插件一个来源」，而我们的产品需求是「两条通道都要能到」，两者必须靠**来源选市场 + 自研补 beta** 来调和。

---

## 四、方案对比

| 案 | 做法 | 成本 | 效果 | 风险 |
|---|---|---|---|---|
| **A（推荐，必做）** | 来源**恒写 Marketplace**（`createMarketplacePluginUpdateSourceId()`）；正式版由平台推，beta 由自研更新器 | 低（改决策函数 + 迁移 + 开关） | 内测用户正常收到市场正式版；黄字不回来；内网镜像自动跟随 | 平台更新按钮不再指向内测通道（自研入口仍在） |
| **B（备选）** | 来源仍写 Gitee，把**正式版也镜像进 `plugins.xml`** | 中 | 平台更新按钮对内测用户可用，来源语义自洽 | 正式版要靠 Gitee raw 分发（CDN/可达性/统计都差）；两套包两套口径 |
| **C（推荐，配套）** | A 之上，自研「检查更新」**双源探测**：Gitee 清单 + 市场 API 取高者；市场胜出就下载市场包安装（来源仍是 Marketplace） | 中 | 即使平台检查被节流/被关，用户点检查也能拿到正式版；不依赖平台内部行为 | 多一条网络依赖，需失败静默降级 |
| D（长期） | 发行全交平台仓库，不再自研安装 | 高 | 最干净 | 要改发行流程 + 全量验收 |

**推荐组合：A + C，B 记备选，D 记长期。**

### 4.1 方案 A 的连带影响（逐项对账，避免"改完才发现"）

| 维度 | 改前（来源 = Gitee） | 改后（来源 = Marketplace） |
|---|---|---|
| 内测用户收到市场正式版 | ❌ 永远收不到 | ✅ 平台正常推 |
| 平台「更新」按钮指向 | 内测通道（`plugins.xml`） | 市场稳定版 |
| 插件页黄字 | 有条目 → 无 | 有条目 → 无（不变） |
| beta 推送 | 平台 + 自研都可 | **只自研**（平台看不到 beta） |
| 企业内网镜像 | 写死 Gitee host，与镜像无关 | `createMarketplacePluginUpdateSourceId()` 自动跟随平台 marketplace 配置 |
| 与平台自愈方向 | **相反**（互相覆盖） | **一致**（都写 Marketplace） |
| 版本乒乓 | 无 | 有 → 由 T6 守卫兜住 |
| **beta 用户被静默换成正式版** | 不会（平台根本不看市场） | **会**：`PLUGINS_AUTO_UPDATE=true` 时平台自动装正式版，用户可能某天打开 IDE 发现自己已经不在内测了，且**没有专门提示** |

> 最后一行是方案 A 的必然副作用，必须在 T5 与自研更新器通知里说清楚（见 T5）。

---

## 五、实施方案（T1 ~ T7）

### T1 来源策略与决策（纯函数）

- 落点：新 `update/UpdateSourcePolicy.kt`。**不做设置项、不做持久化、不进 UI**（评审修订 M8）——没有用户会去选「只用内测」，这个场景不存在。
- 策略只从系统属性 `mpvs.update.source` 读（空白/非法值/读异常 → `marketplace`，与 `mpvs.update.manifest.url` 的「空白视为未设置」口径一致）：
  - `marketplace`（默认）：目标 host = Marketplace 语义（**不写字符串**，走 `createMarketplacePluginUpdateSourceId()`）
  - `custom`：目标 host = `UpdateSourceHosts.REPO_URL`（**仅当可达**，否则回落 Marketplace）；只服务内网/离线部署与沙盒验证，普通用户碰不到
- 决策函数 `decide(policy, reachable): Target`，`Target = Marketplace | Custom(host)`，表驱动单测。
- **不动** `PluginUpdateSourceSync.decideHost` 的既有语义（它只管「host 字符串 → 用哪个 create 方法」），新策略在调用侧收敛。

### T2 两处安装收尾改默认 Marketplace

- 落点：`PlatformPluginInstaller.syncUpdateSource()`、`DynamicInstallSupport.syncUpdateSource()`。
- 改法：`val host = UpdateSourcePolicy.targetHostForInstall()`（默认返回 null → `decideHost` 落 Marketplace）。
- **默认路径不再发任何网络请求**（旧实现每次安装都 HEAD 一次 Gitee）——单测断言 `UpdateSourceHosts.probe` 未被调用。
- 只有系统属性显式指定 `custom` 时才走 `reachable` 预检，行为与今天一致。

### T3 存量迁移（关键：老用户不能靠重装）

- 落点：新 `update/UpdateSourceMigration.kt` + 新 `update/UpdateSourceMigrationActivity.kt`。
- **挂载点：应用级启动活动**（`StartupActivity.DumbAware` / `ApplicationActivity`），后台线程跑一次，应用级 `AtomicBoolean` 守卫。
  **不许挂在 `StartupUpdateCheck.execute` 上**——那是 `ProjectActivity`（每项目一次）且整段被 `autoCheckUpdate` 开关语义包着，用户一关自动检查，存量迁移就永远不跑，老用户一辈子卡在 Gitee。迁移是**无条件的账本纠正**，不读任何用户开关。
- 逻辑（读 `PluginUpdateSourceSync.currentHost()`）：

| 当前账本 | 策略 | 动作 |
|---|---|---|
| Marketplace | 任意 | 什么都不做 |
| null（未登记） | 任意 | 写 Marketplace（顺带治黄字） |
| `REPO_URL`（**我们自己写的那个**） | 非 `custom`（默认） | 改写 Marketplace + `LOG.info` |
| 其它自定义 host | 任意 | **不动**（可能是用户/企业自己配的仓库，不越权） |

- 幂等、失败静默、只记一次日志；与 T2 共用 `PluginUpdateSourceSync`。
- **安全边界**：迁移只认 `UpdateSourceHosts.REPO_URL` 这一个值，绝不批量改别人的来源。
- §2.7 V3/V4 已证「改来源立即用于更新检查、UI 响应式重算」⇒ 迁移**不需要重启**即可生效。

### T4 自研更新器双源探测（方案 C）——**第二批**

- 落点：新 `update/MarketplaceUpdateProbe.kt`；`PluginUpdateRunner.check` 增加可选合并。
- 市场侧取数：`GET https://plugins.jetbrains.com/api/plugins/33633/updates?size=20`
  - 过滤：`channel` 为空（默认通道）、`since` ≤ 当前 IDE 构建号、`until` 为空或 ≥ 当前构建号
  - 取版本最高的一条；下载地址 `https://downloads.marketplace.jetbrains.com/files/33633/<updateId>/<file>`
  - **今日已实证**（§2.7 V5）：该 URL 可下载 8,963,298 字节的 `2026.12.9` 包，包内 `plugin.xml` 的 `id`/`version` 与本插件一致，顶层目录名 `mybatis-plus-sql-visualizer/` 与现有安装链兼容（无需改解压逻辑）
- **合并规则必须受 T1 的 policy 约束**（评审修订）：
  - `policy = marketplace` → `max(市场最高, Gitee 清单最高)`，市场胜出则走 `UpdateZipGuard` + 既有安装链
  - `policy = custom` → **只读 Gitee 清单**，不查市场（否则用户选了「留在内测」也会被强行升到正式版，policy 形同虚设）
  - 相等 → `UpToDate`
- 失败语义：市场侧超时/非 2xx/解析失败 → **静默降级为只用 Gitee**，不改现有行为（不新增失败态）
- 开关：`PluginSettings.state.marketplaceProbeEnabled = true`（默认开；企业内网可关）

### T5 关于页「更新来源」行 + 出口（第二批）

- 现有只读行升级为：`更新来源：JetBrains Marketplace / 自定义仓库（host）/ 未登记`
- **只留一个出口**（评审修订 M8）：来源是 `REPO_URL` 时给「改用市场更新」→ 调 T3 同一迁移函数。
  不做「只用内测」按钮——那个场景不存在；内网/离线要锁 Gitee 用系统属性 `-Dmpvs.update.source=custom`，写进文档、不进 UI。
- **默认状态就是「共存」**：不点任何出口时 `policy=marketplace`，平台推正式版、自研推 beta，两条通道同时活着（自动/手动各有一条）。
  三种状态对照：`marketplace + autoCheckUpdate 开` = 两条全自动；`marketplace + 关` = 市场自动 + 内测仅手动「检查更新」；`custom`（系统属性）= 只走内测，市场通道关闭。
- 当「来源 = Marketplace 且当前版本是 `-beta.N`」时补一行说明：平台更新按钮给的是稳定版，内测请用本页更新器
- **静默升级提示**（评审补充）：`PLUGINS_AUTO_UPDATE` 打开时平台会**自动**把 beta 用户换成正式版。自研更新器的通知文案与设置页说明里都要写一句「平台可能自动升级到正式版，如需锁定内测通道见文档 `-Dmpvs.update.source=custom`」，不能让用户某天莫名其妙发现自己不在内测了。
- 中英双份 key（`BundleParityGuardTest` 口径）

### T6 防乒乓守卫

- 安装前置门补一条：`VersionComparator.compare(待装版本, 当前版本) < 0` → 不装。
  **`== 0` 必须放行**（评审修订）：仓库里有 Install from Disk 修复、热替换重装这类「同版本重装」场景，`<= 0` 会把它们全拦死。`== 0` 只记一条 info 日志（同版本重装），不返回拦截结果。
- 记录 `lastInstallSource`（`marketplace` / `gitee` / `local`）到设置，只用于诊断展示
- 反向验证：把守卫改成恒放行 → 用例恰红

### T7 守卫与测试

- `UpdateSourcePolicyTest`（决策表 6 组）、`UpdateSourceMigrationTest`（四态 + 幂等 + 不越权 + 服务不可用静默）、`MarketplaceUpdateProbeTest`（第二批）、`PluginUpdateRunnerTest` 补双源合并（第二批）
- 静态守卫：
  - 安装收尾必须调用来源同步（沿用 T-UpdateSource 既有断言）
  - **启动路径必须调用迁移**（新增；这条同时是 Rv2 的判据）
  - 默认策略下不得发网络预检

---

## 六、验收

| # | 判据 | 取数方式 |
|---|---|---|
| A1 | 自研更新器装完 beta 后，`pluginUpdateSources.xml` 里本插件 = `https://plugins.jetbrains.com/pluginManager` | 真机文件行号 |
| A2 | 该状态下插件页**无**黄字 | 真机截图 |
| A3 | 该状态下市场有更高正式版时，插件页**出现更新按钮**且能升上去 | 真机（复现 13:10 那次，但这次不用 Install from Disk） |
| A4 | 老用户（账本已是 Gitee）**不重装**，重启后来源被迁移成 Marketplace | 真机 + `LOG.info` |
| A4b | **关掉「自动检查更新」** 后重启，迁移照样执行 | 真机（评审补充：防止挂错入口） |
| A5 | 系统属性切 `custom` 后，来源仍写 Gitee；`REPO_URL` 不可达时回落 Marketplace | 沙盒两种现场 |
| A6 | 市场 API 不可达/超时时，自研「检查更新」仍按 Gitee 清单正常工作（不劣化、不报新错） | 断网/改 host 单测 + 真机 |
| A7 | 市场版本更高时，自研「检查更新」能发现并安装市场包 | 沙盒（可用旧版 + 市场新版对照） |
| A8 | 同版本重装（Install from Disk / 热替换）不被守卫拦 | 单测 + 真机 |
| A9 | 门禁：`compileKotlin`/`compileTestKotlin` + 定向用例绿；CI `push-test` 绿 | 本地 + CI |

---

## 七、反向验证

| 探针 | 改坏点 | 期望 |
|---|---|---|
| Rv1 | `UpdateSourcePolicy` 恒返回 `Custom(REPO_URL)` | `UpdateSourcePolicyTest` 恰 1 红 |
| Rv2 | **摘掉启动活动里的迁移调用**（不是注释迁移函数体——单测直接调函数，摘函数体不会红） | 「启动路径必须调用迁移」静态守卫用例恰 1 红 |
| Rv3 | 市场探测结果恒丢弃（第二批） | `MarketplaceUpdateProbeTest` 恰 1 红 |
| Rv4 | 版本单调守卫恒放行 | 安装前置门用例恰 1 红 |
| Rv5 | 迁移改成「所有自定义 host 都改写」 | 「不越权」用例恰 1 红 |

---

## 八、不做什么

- **不写死 host 字符串**写 Marketplace —— 必须 `createMarketplacePluginUpdateSourceId()`，否则企业内网镜像（`idea.plugins.host`）会指向错误地址。
- **不动用户全局仓库配置**（`options/updates.xml`）——那是用户/企业的域。
- **不批量改写**别人的自定义来源，迁移只认 `UpdateSourceHosts.REPO_URL` 这一个值。
- 不伪造 Marketplace 元数据、不改 `update/update.json`（用户专属文件）、不改 `plugins.xml` 发布流程。
- 不 push、不发版、不动 Marketplace 上传（对外动作等用户点名）。

---

## 九、风险与回滚

| 风险 | 处置 |
|---|---|
| 平台内部 API 改签名（263 → 264） | 反射全链已收敛在 `PluginUpdateSourceSync`，改一处即可；失败静默不影响安装 |
| 迁移把企业用户来源改错 | 只迁移 `REPO_URL` 一个值（§T3 表），其它 host 一律不动；Rv5 专测这条 |
| 迁移挂错入口被开关挡住 | 用应用级启动活动，不读任何用户开关；A4b 专测这条 |
| 市场 API 变更/限流 | T4 失败静默降级，退回纯 Gitee 通道（等价今天的行为） |
| 平台把内测用户静默升到正式版 | 这是方案 A 的必然副作用；T5 双向出口 + 通知文案显式告知 |
| Registry 默认值变化（263 全 true） | §2.6 已取证；若未来默认关闭，行为只会更宽松（过滤消失），不会更严 |

回滚：T1/T2 一行开关切回 `custom` 即恢复旧行为；T3/T4 可整类下线（无外部依赖）。

---

## 十、索引登记

- `docs/索引/开发计划.md` 顶部已登记（2026-12-09 13:16）。
- 实施完成后回填：改动文件表、正向读数、反向验证读数、`git log --oneline -1` —— **已于 2026-12-09 15:20 回填，见 §十三**。

---

## 十一、待取证（P 表）

| # | 问题 | 状态 |
|---|---|---|
| P-1 | 真机上把来源从 Gitee 直接改成 Marketplace，平台是否接受？更新按钮是否**不重启**就出现？ | **已闭合**（§2.7 V3/V4） |
| P-2 | 四个 Registry 键的默认值 | **已闭合**（§2.6：全部 `defaultValue="true"`，过滤是 263 默认行为） |
| P-3 | 市场 API `since`/`until` 口径与包内 `plugin.xml` 的 `<idea-version>` 是否逐字一致 | **已闭合**（T4 实施口径：两边都取主构建号 `substringBefore('.')` 再比，`243.0` 与 `243` 等价；见 `MarketplaceUpdateProbe.baselineOf`） |

---

## 十二、评审修订记录（2026-12-09 13:45，并行会话复核 + 本册独立复验）

| # | 原表述 | 修订后 | 依据 |
|---|---|---|---|
| M1 | 「调用了 `PluginUpdateSourceService.isPluginUpdateFilteredAgainstPluginUpdateSource` / `getMatchingPluginUpdateSource`」 | `getMatchingPluginUpdateSource` 是 `UpdateChecker` 私有方法，不在服务接口上 | 反射枚举服务接口成员（§2.7 V2） |
| M2 | T6「`<= 0` 不装」 | 改成 `< 0` 才拦，`== 0` 放行（同版本重装场景） | 仓库既有 Install from Disk 修复 / 热替换重装 |
| M3 | T4 无条件 `max(市场, Gitee)` | 合并规则受 T1 的 policy 约束：`custom` 只读 Gitee | policy 语义自洽 |
| M4 | T3 挂 `StartupUpdateCheck.execute` | 改应用级启动活动，不读用户开关 | 该入口是 ProjectActivity 且带 `autoCheckUpdate` 语义 |
| M5 | Rv2「摘掉迁移调用 → 迁移单测红」 | 改为「摘掉启动活动里的调用 → 静态守卫用例红」 | 单测直接调函数，摘调用不会红 |
| M6 | §4.1 未写静默升级 | 补「beta 用户被静默换成正式版」一行 + T5 双向出口与通知文案 | `PLUGINS_AUTO_UPDATE=true` |
| M7 | §2.6「灰度期侥幸」 | 四个键 `defaultValue="true"`，过滤是默认行为 | 两份模块描述符读数 |
| M8 | T1 用 `PluginSettings.state.updateSourcePolicy` 做用户设置项；T5 给两个出口 | 取消设置项与持久化，策略只读系统属性 `mpvs.update.source`；T5 只留「改用市场更新」 | 没有用户会选「只用内测」，该场景不存在；内网/离线用 `-D` 属性即可 |


---

## 十三、实施记录（2026-12-09 15:20 回填）

### 13.1 提交

| 分支 | 提交 | 内容 |
|---|---|---|
| `lane/channelbridge` | `733cebe40` | 第一批：T1 策略 / T2 安装收尾 / T3 迁移 + 启动活动 / T6 单调守卫 / T7 守卫 |
| `lane/cb-t4` | `0e9bcea23` | T4：`MarketplaceUpdateProbe` 市场正式版探针 + `PluginUpdateRunner.mergeWithMarketplace` 双源合并 |
| `lane/cb-t4` | `dbcc740a5` | T4 修订：探测开关由 `PluginSettings` 字段改为系统属性 `mpvs.update.probe` |
| `lane/cb-t5` | `4fc6859a5` | T5：来源三态 + 「改用市场更新」出口 + 静默升级提示 |
| `lane/cb-t5` | `aa0bf0c43` | T5 修订：来源提示按态给（三个短键） |
| `lane/channelbridge` | `ec4b7959f` / `42a207482` | 合流（`--no-ff`，零冲突；两条车道文件零重叠） |

### 13.2 改动文件（20 个，`git diff --name-only ddc17a0c2..HEAD`）

| 任务 | 文件 |
|---|---|
| T1 | `update/UpdateSourcePolicy.kt`（新）、`update/UpdateSourcePolicyTest.kt`（新） |
| T2 | `update/PlatformPluginInstaller.kt`、`update/PluginUpdateRunner.kt` |
| T3 | `update/UpdateSourceMigration.kt`（新）、`update/UpdateSourceMigrationActivity.kt`（新）、`META-INF/plugin.xml` |
| T4 | `update/MarketplaceUpdateProbe.kt`（新）、`update/PluginUpdateRunner.kt`、`update/MarketplaceUpdateProbeTest.kt`（新）、`PluginUpdateRunnerTest`、`UpdateCheckDiagnosisTest`、`heavy/UpdateFlowHeavyTest` |
| T5 | `config/UpdateSection.kt`、`messages/MpSqlVisualizerBundle.properties`、`messages/MpSqlVisualizerBundle_zh.properties`、`config/UpdateSectionTest.kt` |
| T6 | `update/DynamicInstallSupport.kt`、`update/DynamicInstallSupportTest.kt` |
| T7 | `update/UpdateSourceHostsTest.kt`、`update/UpdateSourceMigrationTest.kt`（含启动路径静态守卫） |

> `config/PluginSettings.kt` 在 T4 首版加过 `marketplaceProbeEnabled`，13.6-2 改属性后**净改动为零**，故不在上表。

### 13.3 正向读数（本地，2026-12-09）

| 阶段 | 范围 | tests / skipped / failures / errors |
|---|---|---|
| 第一批 | 定向 6 类 | 74 / 0 / 0 / 0 |
| 第一批 | `update` 包全量（27 类） | 282 / 0 / 0 / 0 |
| T4 车道 | `update.*` + 持久化 + heavy（30 类） | 314 / 0 / 0 / 0 |
| T5 车道 | `config.*` + bundle 对账 + 迁移（30 类） | 287 / 0 / 0 / 0 |
| **合流后** | `update.*` + `config.*` + bundle + heavy（58 类） | **572 / 0 / 0 / 0** |

### 13.4 反向验证读数（全部「恰 1 红 → 还原复绿」）

| 探针 | 改坏点 | 实测 |
|---|---|---|
| Rv1 | `UpdateSourcePolicy` 恒返回 `Custom(REPO_URL)` | 3 中 1 红 |
| Rv2 | 摘掉启动活动里的迁移调用 | 9 中 1 红 |
| Rv3 | `mergeWithMarketplace` 末尾恒 `return single`（丢弃市场结果） | 恰 1 红（双源合并表） |
| Rv3b | `UpdateSourcePolicy.probeEnabled()` 恒 `true` | 恰 1 红（探测开关默认开_显式关才关） |
| Rv5 | T5 `sourceTextOf` 恒返回 marketplace 键 | 恰 1 红（testSourceRowThreeStates） |
| Rv5b | T5 tooltip 恒用 marketplace 键 | 恰 1 红（testSourceRowTooltipFollowsState） |

### 13.5 真机验收读数（本机 IU-263.7307.200，合流构建 `2026.12.9`）

| # | 判据 | 结果 |
|---|---|---|
| A4 | 老用户账本 = Gitee，不重装、重启后迁移 | ✅ `15:18:32,784 UpdateSourceMigrationActivity - update source migration activity started`；`15:19:04,867 UpdateSourceMigration - … gitee… -> https://plugins.jetbrains.com/pluginManager (Applied(…))` |
| A4b | 关掉「自动检查更新」后照样迁移 | ✅ 同上（当时 `autoCheckUpdate` 为关） |
| A1（内存态） | 平台记账被写成 marketplace | ✅ `15:19:04,856 PluginUpdateSourceSync - plugin update source set: https://plugins.jetbrains.com/pluginManager (previous=…gitee…)` |
| A1（落盘） | 正常退出后 `pluginUpdateSources.xml` = marketplace | ✅ 文件 `15:20:22` 重写，条目为 `host="https://plugins.jetbrains.com/pluginManager"`（Alt+F4 正常退出，非强杀） |
| A2 | 该状态下插件页无黄字 | ✅ 关于页「更新来源: https://plugins.jetbrains.com/pluginManager」，插件页无「无法更新插件」 |
| A3 | 市场有更高正式版时插件页出现更新按钮 | ✅ 装 `2026.12.8` + 迁移成 marketplace → 插件页本插件行出现「更新」按钮（14:41 截图），`14:32:18` 平台紧接着跑了 `MarketplaceRequests - Looking for the last compatible plugin updates` |
| A5a | `-Dmpvs.update.source=custom` 时来源仍写 Gitee | ✅ **真机闭合**（`IDEA_VM_OPTIONS` 注入属性，装 `2026.12.9` 车道构建 + 本地包 `2026.12.10` 触发一次热装）：`15:49:01,911 UpdateSourceMigration - nothing to do (host=…/pluginManager)`（custom 档迁移不动）→ `15:54:43,591 dynamic install succeeded — plugin hot-reloaded to 2026.12.10` → `15:54:44,108 PluginUpdateSourceSync - plugin update source set: https://gitee.com/… (Applied)` → 正常退出后 `16:02:14` 文件落盘 `host="https://gitee.com/…/plugins.xml" isMarketplace="false"` |
| A5b | `REPO_URL` 不可达时回落 Marketplace | 单测覆盖（`UpdateSourcePolicyTest` 注入 `reachable = { false }` → `Target.Marketplace`）；真机需断 gitee 可达性，未做 |
| A6 | 市场 API 不可达时自研检查更新不劣化 | **未做真机**：`MarketplaceUpdateProbe.UPDATES_URL` 是硬编码常量，没有运行期覆写缝，真机只能靠 hosts/防火墙屏蔽域名（需管理员）。由 `MarketplaceUpdateProbeTest`（失败一律 `null`、不发请求、不改写清单结果）+ `PluginUpdateRunnerTest`（清单侧失败不被市场改写）覆盖 |
| A7 | 市场版本更高时自研「检查更新」发现并安装市场包 | ✅ **全链闭合**（合流构建，装 `2026.12.8` 起）：`15:30:45,738 PluginUpdateRunner - check: marketplace release 2026.12.9 (updateId=1234554) beats manifest 2026.12.8 — offering marketplace package`（内测清单最高只到 `2026.12.7-beta.1`，所以这个 `2026.12.9` 只能来自市场探针）；关于页出现「发现可用更新 2026.12.9」+「下载并安装」→ 点击后 `15:37:20` 插件目录变成 `…-2026.12.9.jar`，且该 jar 内**不含** `MarketplaceUpdateProbe`/`UpdateSourcePolicy`/`UpdateSourceMigration` ⇒ 装的是市场包，不是本地构建 |
| A8 | 同版本重装不被守卫拦 | 单测覆盖 |

| A4（合流构建复验） | 合流后重新走一遍老用户链路 | ✅ `15:18:32,784` activity started → `15:19:04,867` `Applied(…)`；`15:30:34,135` 再启动时 `nothing to do (host=…/pluginManager)`（幂等，不会反复重写） |

### 13.6 偏差与遗留

1. **A1 的「内存态」与「落盘」必须分开取数**：平台记账是 `PersistentStateComponent`，XML 只在正常退出/设置保存时刷盘。第一轮以强杀收尾时文件仍是 Gitee（迁移只在内存生效），容易误判成「迁移没生效」；本轮改用 Alt+F4 正常退出后闭合。
2. **探测开关不是设置项**：T4 原计划给 `PluginSettings` 加字段，按评审口径（M8 同源）改成系统属性 `mpvs.update.probe`——只有显式 `false/0/off/no` 才关，空白与未知值按开。
3. **来源提示是 tooltip，不是可见行**：`settings.update.source.tip` 拆成 `.tip.marketplace/.tip.custom/.tip.missing` 三个短键；「市场正式版被排除」这个后果只写在它成立的自定义态里。
4. **市场下载地址拼法**：接口 `file` 字段本身是相对 `/files/` 的完整路径（`33633/1234554/…zip`），实现为 `FILES_BASE + "/" + file`，与 §2.7 V5 的示例地址逐字等价。
5. **自研更新器通知文案未改**：T5 边界不碰 `PluginUpdateRunner`，M6 要求的「通知里也说一句可能被静默升级」目前只落在设置页。留作后续。
6. **单测环境闸**：`MarketplaceUpdateProbe.isEnabledBySettings()` 要求 `getApplication() != null && !isUnitTestMode`。不闸时测试 JVM 读得到构建号，会真打 `plugins.jetbrains.com`，读数随网络与市场当前版本漂移（实测：不注入时 4 个既有用例因市场 `2026.12.9` 而红）。
7. **改 `PluginSettings.State` 构造参数后测试类不重编会炸**：表现为 20 条 `NoSuchMethodError`（Kotlin 增量编译陈旧类）。取读数前须 `rm -rf build/classes/kotlin/test`。

---

## 附：一句话回答「为什么会这样」

平台给每个插件只留**一条**更新来源，且来源之间不能串。我们把这条账写成了 Gitee，等于亲手把 Marketplace 从候选集里踢掉；而平台自己补账时写的是 Marketplace——所以每次自研安装都在把平台刚写好的账改回去。修法不是"让平台兼容两条通道"（它不支持），而是**把来源还给 Marketplace**，让平台管正式版、自研管 beta，两边各管一段。
