# T-ChannelBridge：内测渠道用户收不到 Marketplace 正式版更新——更新来源记账的通道合流

> 立项时间：2026-12-09 13:20（Asia/Shanghai）
> 任务源：用户真机报障 + 明确诉求「内测渠道的可以正常接收插件市场的版本更新，这是 bug 需要解决」
> 状态：**执行级验证已完成（2026-12-09 13:35），待实施**
> 关联：`20261208-1350-T-UpdateSource-…`（来源记账本体，本单是它的**语义修正**）、`20261208-1325-T-MultiCopy-…`、T-DynUpdate、T-LocalUpdateDir、`plugins.jetbrains.com/plugin/33633-mybatis-sql-visualizer`

---

## 零、结论（30 秒版）

1. **不是缓存、不是比较器、不是市场审核**。是平台的一条硬规则：**每个插件只有一条更新来源记账，且来源之间不能串**（`PluginUpdateSource.canInstallUpdatesFrom`：`marketplace↔marketplace`、`nightly↔nightly`、**同一自定义 host↔同一 host**）。
2. 我们的自研安装器装完把来源写成了 **Gitee 自定义仓库**（T-UpdateSource T3 的优先级：自定义 host 可达就用它）。于是平台认死「这个插件从 Gitee 更新」，Marketplace 的 2026.12.9 **在平台眼里不是"优先级低"，是"不合法来源"**，永远不会被选中。
3. 更要命的是：平台自己的「来源初始化」**永远写 Marketplace**（真机 2026-12-08 13:42:59 日志实证）。也就是说 **旧行为是在跟平台自愈对着干**——平台想写成 Marketplace，我们每次装完又把它改回 Gitee。
4. 治法：**来源恒写 Marketplace**（必须走 `createMarketplacePluginUpdateSourceId()`，这样内网镜像也自动跟随），正式版交给平台推、beta 交给自研更新器；再加一条自研侧的「市场版本兜底探测」，让插件自己的「检查更新」也能拿到正式版。四案对比见 §四，推荐 **A + C**。
5. **已执行级验证**（拿你 IDE 里那份平台 jar 真跑出来的真值表，见 §2.7）：来源=Gitee 时市场更新**判定为不允许**，来源=Marketplace 时**允许**；且平台自带「改完立刻用于更新检查」的文案，**改来源不需要重装**。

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

### 2.6 四个 Registry 键（全部取证到名字）

| 键 | 作用（按命名） |
|---|---|
| `platform.enable.plugin.update.source.feature` | 来源特性总开关 |
| `platform.limit.plugin.update.source.by.configured.one` | 限制为「用户已配置的那一个来源」 |
| `platform.make.plugin.update.source.visible.in.ui` | 来源在 UI 可见 |
| `platform.disable.plugin.update.sources.ui.and.filtering.for.internal.users` | 内部用户关掉整套 UI + 过滤 |

> 现状：**过滤当前是启用状态**（本次真机 A/B + §2.7 真值表共同证明），默认值待 §十一 P-2 用 Registry UI 读一次。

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

**V2 过滤发生在"更新检查"层，不只是 UI**——`intellij.platform.ide.updateChecker.jar` 的 `UpdateChecker.getInternalPluginUpdates` 里调用了
`PluginUpdateSourceService.isPluginUpdateFilteredAgainstPluginUpdateSource` / `getMatchingPluginUpdateSource`。
⇒ 就算绕开插件页，平台也不会把市场更新算进「可用更新」。

**V3 改来源不需要重装**——平台自带文案（`IdeBundle.properties`）：
- `plugins.configurable.update.source.success.banner = The selected option will now be used to check for updates.`
- `plugin.update.source.settings.label = Updates from:`
- `plugins.configurable.unknown.update.source.action.text = Choose where to get updates from`

**V4 UI 侧是响应式的**——`com.intellij.ide.plugins.newui.PluginUpdateSourceFilter` 用 `MutableStateFlow` + `sourceChanged` + `flowCombine`，把更新分成 `enabledUpdates` / `disabledUpdates` 两桶，来源一变就重算。⇒ **改来源后不用重启**（P-1 闭合）。

**V5 市场侧取数可用**（今日实测）：`/api/plugins/33633/updates` 返回 `2026.12.9`（`since=243.0`、`until` 空、`channel` 空）；`downloads.marketplace.jetbrains.com/files/33633/1234554/…zip` 可下载 8,963,298 字节，包内 `plugin.xml` 的 `id`/`version` 与市场一致，顶层目录 `mybatis-plus-sql-visualizer/` 与现有安装链兼容。

---

## 三、根因

| # | 根因 | 证据 |
|---|---|---|
| R1 | **来源语义选错**：把「内测通道」写成了平台级的唯一更新来源 | §2.1 + §2.7 V1 |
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

---

## 五、实施方案（T1 ~ T7）

### T1 来源策略与决策（纯函数）

- 落点：新 `update/UpdateSourcePolicy.kt`；`PluginSettings.state` 新增 `updateSourcePolicy: String = "marketplace"`。
- 语义：
  - `marketplace`（默认）：目标 host = Marketplace 语义（**不写字符串**，走 `createMarketplacePluginUpdateSourceId()`）
  - `custom`：目标 host = `UpdateSourceHosts.REPO_URL`（**仅当可达**，否则回落 Marketplace）
  - 系统属性 `mpvs.update.source` 覆盖（沙盒/验证用，与既有 `mpvs.update.*` 惯例一致）
- 决策函数 `decide(policy, reachable): Target`，`Target = Marketplace | Custom(host)`，表驱动单测。
- **不动** `PluginUpdateSourceSync.decideHost` 的既有语义（它只管「host 字符串 → 用哪个 create 方法」），新策略在调用侧收敛。

### T2 两处安装收尾改默认 Marketplace

- 落点：`PlatformPluginInstaller.syncUpdateSource()`、`DynamicInstallSupport.syncUpdateSource()`。
- 改法：`val host = UpdateSourcePolicy.targetHostForInstall()`（默认返回 null → `decideHost` 落 Marketplace）。
- **默认路径不再发任何网络请求**（旧实现每次安装都 HEAD 一次 Gitee）——单测断言 `UpdateSourceHosts.probe` 未被调用。
- `custom` 模式才走 `reachable` 预检，行为与今天一致。

### T3 存量迁移（关键：老用户不能靠重装）

- 落点：新 `update/UpdateSourceMigration.kt`，由 `StartupUpdateCheck.execute`（postStartupActivity）挂后台一次，应用级 `AtomicBoolean` 守卫。
- 逻辑（读 `PluginUpdateSourceSync.currentHost()`）：

| 当前账本 | 策略 | 动作 |
|---|---|---|
| Marketplace | 任意 | 什么都不做 |
| null（未登记） | 任意 | 写 Marketplace（顺带治黄字） |
| `REPO_URL`（**我们自己写的那个**） | marketplace | 改写 Marketplace + `LOG.info` |
| 其它自定义 host | 任意 | **不动**（可能是用户/企业自己配的仓库，不越权） |

- 幂等、失败静默、只记一次日志；与 T2 共用 `PluginUpdateSourceSync`。
- **安全边界**：迁移只认 `UpdateSourceHosts.REPO_URL` 这一个值，绝不批量改别人的来源。
- §2.7 V3/V4 已证「改来源立即用于更新检查、UI 响应式重算」⇒ 迁移**不需要重启**即可生效，放启动活动只为拿到一个稳定的执行时机。

### T4 自研更新器双源探测（方案 C）

- 落点：新 `update/MarketplaceUpdateProbe.kt`；`PluginUpdateRunner.check` 增加可选合并。
- 市场侧取数：`GET https://plugins.jetbrains.com/api/plugins/33633/updates?size=20`
  - 过滤：`channel` 为空（默认通道）、`since` ≤ 当前 IDE 构建号、`until` 为空或 ≥ 当前构建号
  - 取版本最高的一条；下载地址 `https://downloads.marketplace.jetbrains.com/files/33633/<updateId>/<file>`
  - **今日已实证**（§2.7 V5）：该 URL 可下载 8,963,298 字节的 `2026.12.9` 包，包内 `plugin.xml` 的 `id`/`version` 与本插件一致，顶层目录名 `mybatis-plus-sql-visualizer/` 与现有安装链兼容（无需改解压逻辑）
- 合并规则：`max(市场最高, Gitee 清单最高)`，用 `VersionComparator` 比；市场胜出 → 走既有 `UpdateZipGuard` + 安装链（来源仍写 Marketplace）；相等 → `UpToDate`
- 失败语义：市场侧超时/非 2xx/解析失败 → **静默降级为只用 Gitee**，不改现有行为（不新增失败态）
- 开关：`PluginSettings.state.marketplaceProbeEnabled = true`（默认开；企业内网可关）

### T5 关于页「更新来源」行 + 出口

- 现有只读行升级为：`更新来源：JetBrains Marketplace / 自定义仓库（host）/ 未登记`
- 当来源是 `REPO_URL` 时给按钮「改用市场更新」→ 调 T3 的同一迁移函数 → 就地刷新
- 当「来源 = Marketplace 且当前版本是 `-beta.N`」时补一行说明：平台更新按钮给的是稳定版，内测请用本页更新器（承接 T-UpdateSource T4 的串台提示）
- 中英双份 key（`BundleParityGuardTest` 口径）

### T6 防乒乓守卫

- 安装前置门补一条：`VersionComparator.compare(待装版本, 当前版本) <= 0` → 不装（热替换/重启脚本两条路径都过）
- 记录 `lastInstallSource`（`marketplace` / `gitee` / `local`）到设置，只用于诊断展示
- 反向验证：把守卫改成恒放行 → 用例恰红

### T7 守卫与测试

- `UpdateSourcePolicyTest`（决策表 6 组）、`UpdateSourceMigrationTest`（四态 + 幂等 + 不越权）、`MarketplaceUpdateProbeTest`（fake HTTP：市场更高 / 内测更高 / 相等 / 市场不可达 / 构建号不兼容）、`PluginUpdateRunnerTest` 补双源合并
- 静态守卫：安装收尾必须调用来源同步（沿用 T-UpdateSource 既有断言），新增「默认策略下不得发网络预检」断言

---

## 六、验收

| # | 判据 | 取数方式 |
|---|---|---|
| A1 | 自研更新器装完 beta 后，`pluginUpdateSources.xml` 里本插件 = `https://plugins.jetbrains.com/pluginManager` | 真机文件行号 |
| A2 | 该状态下插件页**无**黄字 | 真机截图 |
| A3 | 该状态下市场有更高正式版时，插件页**出现更新按钮**且能升上去 | 真机（复现 13:10 那次，但这次不用 Install from Disk） |
| A4 | 老用户（账本已是 Gitee）**不重装**，重启后来源被迁移成 Marketplace | 真机 + `LOG.info` |
| A5 | 系统属性切 `custom` 后，来源仍写 Gitee；`REPO_URL` 不可达时回落 Marketplace | 沙盒两种现场 |
| A6 | 市场 API 不可达/超时时，自研「检查更新」仍按 Gitee 清单正常工作（不劣化、不报新错） | 断网/改 host 单测 + 真机 |
| A7 | 市场版本更高时，自研「检查更新」能发现并安装市场包 | 沙盒（可用旧版 + 市场新版对照） |
| A8 | 门禁：`compileKotlin`/`compileTestKotlin` + 定向用例绿；CI `push-test` 绿 | 本地 + CI |

---

## 七、反向验证

| 探针 | 改坏点 | 期望 |
|---|---|---|
| Rv1 | `UpdateSourcePolicy` 恒返回 `Custom(REPO_URL)` | `UpdateSourcePolicyTest` 恰 1 红 |
| Rv2 | 摘掉迁移调用 | `UpdateSourceMigrationTest` 恰 1 红 |
| Rv3 | 市场探测结果恒丢弃 | `MarketplaceUpdateProbeTest` 恰 1 红 |
| Rv4 | 版本单调守卫恒放行 | 安装前置门用例恰 1 红 |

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
| 迁移把企业用户来源改错 | 只迁移 `REPO_URL` 一个值（§T3 表），其它 host 一律不动 |
| 市场 API 变更/限流 | T4 失败静默降级，退回纯 Gitee 通道（等价今天的行为） |
| 平台把内测用户升到正式版后用户"少了一个 beta" | 这是诉求本身；版本号单调即自然回归，T6 守卫防乒乓 |
| Registry 灰度开关行为变化 | §2.6 四个键已取证，§十一 P-2 补默认值读数 |

回滚：T1/T2 一行开关切回 `custom` 即恢复旧行为；T3/T4 可整类下线（无外部依赖）。

---

## 十、索引登记

- `docs/索引/开发计划.md` 顶部已登记（2026-12-09 13:16）。
- 实施完成后回填：改动文件表、正向读数、反向验证读数、`git log --oneline -1`。

---

## 十一、待取证（P 表）

| # | 问题 | 状态 |
|---|---|---|
| P-1 | 真机上把来源从 Gitee 直接改成 Marketplace，平台是否接受？更新按钮是否**不重启**就出现？ | **已闭合**（§2.7 V3/V4：平台文案「The selected option will now be used to check for updates」+ `PluginUpdateSourceFilter` 的 `sourceChanged` 流式重算） |
| P-2 | 四个 Registry 键的**默认值**（尤其 `platform.limit.plugin.update.source.by.configured.one`、`platform.enable.plugin.update.source.feature`） | 键名已取证（§2.6）；默认值待 Settings → Registry 读一次（现状已证过滤是启用态） |
| P-3 | 市场 API `since`/`until` 口径与包内 `plugin.xml` 的 `<idea-version>` 是否逐字一致 | 待对照：2026.12.9 的 `since=243.0` / `until` 空 vs 包内 `since-build="243"`（当前看一致，只差 `.0` 后缀，需确认比较口径） |

---

## 附：一句话回答「为什么会这样」

平台给每个插件只留**一条**更新来源，且来源之间不能串。我们把这条账写成了 Gitee，等于亲手把 Marketplace 从候选集里踢掉；而平台自己补账时写的是 Marketplace——所以每次自研安装都在把平台刚写好的账改回去。修法不是"让平台兼容两条通道"（它不支持），而是**把来源还给 Marketplace**，让平台管正式版、自研管 beta，两边各管一段。
