# T-UpdateSource：插件页「无法更新插件。请选择其安装来源」——平台更新来源记账缺失的彻底解法

> 立项时间：2026-12-08 13:50（Asia/Shanghai）
> 任务源：用户真机报障（插件页黄字截图）+ 「怎么彻底解决，详细说下，可以先生成开发计划文件」
> 状态：调研完成，待实施
> 关联：`20261208-1325-T-MultiCopy-…`（同批真机的多副本问题）、T-LocalUpdateDir、T-DynUpdate、`plugins.jetbrains.com/plugin/33633-mybatis-sql-visualizer`

---

## 零、结论（30 秒版）

1. 这句黄字**不是插件发的**，是 IDEA 插件页自己发的：判据只有一个——**`<config>/options/pluginUpdateSources.xml` 里没有这个 pluginId 的条目**（`PluginUpdateSourceService.isMissingPluginUpdateSource(descriptor)` → `PluginUtils.isUpdateable && getPluginUpdateSourceId(id) == null`）。
2. 平台只在两个时机补这条记账：**启动时的「来源初始化」活动**，以及**它自己发起的更新检查**（查到 Marketplace 有这个 id 才补）。我们的自研安装器直接往 `plugins/` 写目录，**完全绕过平台的安装流程**，所以装完那一刻记账是空的 → 黄字出现，直到平台某次自愈。
3. 真机读数证明「会自愈但滞后」：13:17 截图还是黄字；13:42:59 平台自己写了一条 `Set PluginUpdateSourceId of cn.song.… to Repository(host=https://plugins.jetbrains.com/pluginManager)`；13:44:22 `pluginUpdateSources.xml` 落盘，我们的条目在文件末尾（469-471 行）。
4. **彻底解法**＝把「来源记账」变成安装流程的一部分（装完立刻写），再配一个**自定义插件仓库**把来源语义弄对（内测通道），平台原生更新也能用。四案对比见 §四。

---

## 一、现象

插件页「已安装」列表：

```
MyBatis SQL Visualizer
2026.12.5-beta.1  SongRenShuo
无法更新插件。请选择其安装来源以接收更新        ← 黄字（可点）
```

点进去是「选择从何处获取更新」的下拉；选择后黄字消失。但自研更新器每次安装后又会重新出现。

---

## 二、平台机制取证（IDEA 2026.3 / IU-263.7307.200，反编译 + 真机文件）

### 2.1 状态文件：`options/pluginUpdateSources.xml`

```xml
<application>
  <component name="PluginUpdateSources">
    <sources>
      <entry pluginId="com.jetbrains.gateway">
        <updateSource host="https://plugins.jetbrains.com/pluginManager" />
      </entry>
      …
      <entry pluginId="cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer">   ← 第 469-471 行
        <updateSource host="https://plugins.jetbrains.com/pluginManager" />
      </entry>
    </sources>
  </component>
</application>
```

- 156 条条目，全部是 Marketplace host；本插件条目在**文件末尾**（最后写入的）。
- 落点：`PluginUpdateSourceServiceImpl$State`，`@XMap(propertyElementName="sources", entryTagName="entry", keyAttributeName="pluginId")`，值类型 `XmlSerializableRepository`。
- 模型：`Repository(host: String, isMarketplace: Boolean, isNightlyRepository: Boolean) : PluginUpdateSource`；`getPresentableName()` 的 Marketplace 文案取 `plugin.update.source.presentable.name.marketplace`。

### 2.2 服务面：`PluginUpdateSourceService`（`intellij.platform.ide.impl.jar`，`@ApiStatus.Internal`）

```
getPluginUpdateSourceId(PluginId): PluginUpdateSource?      // 读
setPluginUpdateSourceId(PluginId, PluginUpdateSource)       // 写（会落盘）
erasePluginUpdateSourceId(PluginId)                         // 清
createMarketplacePluginUpdateSourceId(): PluginUpdateSource // host=https://plugins.jetbrains.com/pluginManager
createCustomRepositoryPluginUpdateSourceId(host: String)     // 自定义仓库
isMissingPluginUpdateSource(PluginDescriptor): Boolean       // 黄字的判据
getAllSources(): List<PluginUpdateSource>
```

### 2.3 黄字判据与文案

- `IdeBundle.properties`（`intellij.platform.ide.jar`）：
  - `plugins.configurable.plugin.list.unknown.update.source.warning=Cannot update plugin. Choose where it was installed from to receive updates`
  - `notification.missing.plugin.update.source.message=Unable to identify where {0} was installed from. …`
- 使用方：`com/intellij/ide/plugins/newui/UpdateSourceBanner`、`ListPluginComponent`、`com/intellij/openapi/updateSettings/impl/PluginsMissingUpdateSourceNotifier`。
- 判据链：`PluginUtils.isUpdateable(plugin) && PluginUpdateSourceService.getPluginUpdateSourceId(id) == null`。

### 2.4 平台什么时候补这条记账

`com/intellij/openapi/updateSettings/impl/PluginUpdateSourceInitializer`：

```
hasInitializationHappened()  → PropertiesComponent "initialize.plugin.update.sources"
initialize() / enforceInitialization()
  · 先拿 RepositoryHelper.getCustomPluginRepositoryHosts()（自定义仓库）
  · 再逐个 loadPluginModels(host…) 命中 id 的，写 createCustomRepositoryPluginUpdateSourceId(host)
  · 都未命中 → 走 Marketplace 查询（日志里的 MarketplaceRequests「Looking for the last compatible plugin updates for:」）
Registry: update.source.initialization.enabled    // 总开关
```

配套动作：`InitializeMissingPluginUpdateSourcesAction`、`PluginUpdateSourcesReinitializeAction`、`PluginUpdateSourcesResetAction`（Settings → Plugins → ⚙ 里有入口）。

**关键限制**：初始化是「一次性 + 需要联网 + 需要能在某个仓库里查到该 id」。自研安装不触发它，所以安装到下一次平台自愈之间是空窗期——这正是用户看到的黄字。

### 2.5 真机时间线（同一台机器）

| 时刻 | 事件 |
|---|---|
| 13:17（截图） | 插件页黄字：无来源条目 |
| 13:42:59 | `PluginUpdateSourceServiceImpl - Set PluginUpdateSourceId of cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer to Repository(host=https://plugins.jetbrains.com/pluginManager)` |
| 13:44:22 | `options/pluginUpdateSources.xml` 落盘（mtime），条目在末尾 |

→ 平台确实会自愈，但**时机不由我们控制**，且依赖 Marketplace 可查。

### 2.6 自定义仓库的现状

- `options/updates.xml` 里**没有**任何自定义仓库配置（只有 `UPDATES_CONFIGURABLE` 的几个开关）。
- 平台侧读取入口：`RepositoryHelper.getCustomPluginRepositoryHosts()`（`RepositoryHelper$CustomPluginRepositorySource` 读 `STORED_SETTINGS`，即 `updates.xml` 的 repositories）+ 系统属性 `IDEA_PLUGIN_HOSTS_PROPERTY` / `CUSTOM_BUILT_IN_REPOSITORY_PROPERTY`。
- 查询侧：`CustomPluginRepositoryService`（按 host 拉插件列表、按版本比较）。
- **没有公开的「加仓库」API**；UI 入口是 Settings → Plugins → ⚙ → Manage Plugin Repositories（写 `updates.xml`，重启后全量生效）。
- **登记 URL 就是 `plugins.xml` 文件本身**（2026-12-08 反编译实证，修正此前「URL 指目录、平台自动补 `/plugins.xml`」的假设）：`RepositoryHelper#loadPluginModels` 的非 Marketplace 分支是 `Urls.newFromEncoded(host)` → `addParameters({build, os, arch})` → 原样请求，**不会追加 `/plugins.xml`**。清单解析器是 `com/intellij/ide/plugins/marketplace/RepositoryContentHandler`（SAX）：`<plugin>` 读 `id`/`url`/`version`/`size`/`downloads`/`date`，`<idea-version>` 读 `since-build`/`until-build`，`<name>`/`<description>`/`<change-notes>`/`<vendor>` 取文本；根元素名不校验（`<plugins>` 是约定）。取证方法与逐元素对照见 `dev-support/repo/README.md` §二。

---

## 三、根因

| # | 根因 | 证据 |
|---|---|---|
| S1 | 自研安装器直接写 `plugins/<dir>`，不经过平台安装流程，**不写来源记账** | `PlatformPluginInstaller` / `DynamicInstallSupport` 全链无任何 `PluginUpdateSource*` 调用；13:17 告警 = 条目缺失 |
| S2 | 平台补记账的时机不可控（启动活动 / 自身更新检查），且依赖联网 + Marketplace 可查 | §2.4 类结构 + 13:42:59 自愈日志 |
| S3 | 即使补上，来源是 **Marketplace**（不是我们的 Gitee 内测通道），语义上「平台会建议你去 Marketplace 装稳定版」，与「插件自己更新 beta」两套通道并存但没说清 | `updates.xml` 无自定义仓库 → 初始化只能落 Marketplace |
| S4 | 崩溃/断网/被墙时初始化失败，黄字会长期挂着；我们没有任何可操作提示 | `PluginUpdateSourceInitializer$Result$Failure` 分支 |

**一句话**：这不是「插件坏了」，是「插件绕过了平台的记账，平台只在它自己愿意的时候补记，而且补的是 Marketplace」。

---

## 四、四案对比

| 案 | 做法 | 成本 | 效果 | 风险 |
|---|---|---|---|---|
| **A（推荐，必做）** | 安装收尾时主动写来源：反射 `PluginUpdateSourceService.setPluginUpdateSourceId`，来源优先「自定义仓库 host」，否则 Marketplace | 低（1 个新类 + 两处调用） | 装完**立刻**没有黄字，不依赖平台时机 | 内部 API，需反射 + 版本守卫；平台改签名要跟着改 |
| **B（推荐，配套）** | 发布 `update/plugins.xml` 自定义仓库，来源指向它；用户一次性在 Manage Plugin Repositories 里加（或我们引导） | 中（生成 plugins.xml、Gitee raw 稳定性、HTTPS） | 语义正确：平台「更新」按钮指向我们的 beta 通道，原生更新可用 | 仓库没加时来源只能落 Marketplace；加仓库要重启生效 |
| C（兜底） | 装完触发平台自己的初始化：反射 `PluginUpdateSourceInitializer.initialize()/enforceInitialization()` 或 `ActionManager` 执行 `InitializeMissingPluginUpdateSourcesAction` | 低-中 | 把「补记账」交给平台，行为最接近原生 | 仍要联网查 Marketplace；可能覆盖我们已设的自定义来源 |
| D（长期） | 发行彻底交给平台仓库：不再自研安装，平台负责下载/安装/动态装载 | 高 | 最干净（来源、卸载、热更新全归平台） | 要改发行流程 + 全量验收；Gitee 仓库稳定性要评估 |

**推荐组合：A + B，C 作失败兜底，D 记长期。** 理由：A 解决「立刻不报」；B 解决「报的时候指向对的地方」；两者都不改现有自研更新链路。

### 4.1 补充：如果用户**没有配置**自定义仓库（B 不做 / 没加），会怎样

先说结论：**不会坏，也不会阻断自研更新**——自研更新器读的是 `update/update.json`，与平台仓库完全无关。但会少一条「语义正确」的通道，并多一个「通道串台」的风险。

| 维度 | 未配置自定义仓库时 | 说明 |
|---|---|---|
| 自研更新（热替换/重启脚本） | 不受影响 | 走 `UpdateSource.manifestUrl()`，与平台仓库无关；13:44:41 的 `dynamic install succeeded — plugin hot-reloaded to 2026.12.7-beta.1` 就是这条链 |
| 黄字（无法更新插件） | 由 A 补记后消失；A 失败则回到「等平台自愈」 | 平台自愈要联网 + Marketplace 能查到该 id；离线/企业禁用 Marketplace 时黄字常驻 |
| 来源落点 | **只能落 Marketplace**（`PluginUpdateSourceInitializer` 的自定义仓库候选集为空，只剩 Marketplace 分支） | 于是平台认为「这个插件应该从 Marketplace 更新」 |
| 平台「更新」按钮 | 指向 Marketplace 的**稳定版**通道；用户在插件页看不到 beta | 内测通道在平台 UI 里不可见（自研更新器仍然可见可用） |
| 通道串台风险 | 若 Marketplace 上有比当前 beta 更新的稳定版，用户在插件页点更新 → 装成稳定版，**把 beta 覆盖掉** | 这是不做 B 最实际的副作用；需要 UI 提示或版本策略兜住 |
| 未注册的 host 硬写进来源 | 不推荐：来源会显示成该 host，但平台更新检查会去请求它，行为未验证（计划 P-1） | 保守策略：**没注册就不写自定义 host**，回落 Marketplace |
| 维护成本 | 少维护一份 `plugins.xml` | B 的代价：XML 格式、Gitee raw 稳定性、HTTPS 可达性 |

**因此计划里的两条保护**（已并入 T3/T5）：
1. `T3` 的优先级里加一条硬约束：自定义 host 只有在「已注册/可达」时才写入来源，否则回落 Marketplace，避免写出一条平台查不到的来源；
2. `T4` 的关于页加一条状态说明：当「来源 = Marketplace」且「当前运行版本是 `-beta.N`」时，明确写「平台更新按钮指向稳定版，内测请用本页更新器」，把串台讲清楚。

**待真机验证（P-1）**：把来源写成未注册的自定义 host 后，平台插件页是否还显示黄字、更新检查是否报错。这条只影响「要不要放宽 T3 的硬约束」，不影响 A/B 的取舍。


---

## 五、实施方案（T1 ~ T7）

### T1 新类 `PluginUpdateSourceSync`（反射面收敛在此）

- 落点：`src/main/kotlin/cn/song/mybatisplus/visualizer/update/PluginUpdateSourceSync.kt`
- 能力探测（类缺失/方法缺失 → 返回 null，**只记一次日志**，不抛）：
  - `Class.forName("com.intellij.openapi.updateSettings.impl.PluginUpdateSourceService")`
  - `Companion.getInstance()`（`@JvmStatic` 形态与 `Companion` 字段形态都试）
  - `createMarketplacePluginUpdateSourceId()` / `createCustomRepositoryPluginUpdateSourceId(String)`
  - `setPluginUpdateSourceId(PluginId, PluginUpdateSource)`
  - `getPluginUpdateSourceId(PluginId)`（读，用于「已经是目标值就不写」）
- 纯函数部分（来源决策 `decideSource(preferredHost)`）与反射部分分离，单测覆盖纯函数。

### T2 两处安装收尾接入

1. `DynamicInstallSupport.doInstall()`：`InstalledDynamic` 返回前调用（EDT 外、后台线程即可）。
2. `PlatformPluginInstaller.installRestartScript()`：调度完成后调用（它改的是磁盘，重启后平台读到的就是新版本）。
3. 失败语义：**绝不因为写来源失败而把安装判失败**——只 `LOG.info` + 关于页状态行降级显示。

### T3 来源优先级

```
自定义仓库 host（若已配置/已注册）
  → 否则 Marketplace host
  → 否则不写（保留现状，交给 C 兜底）
```
host 来源：系统属性 `mpvs.update.repo.host`（新增，沙盒验证用）→ 常量（发布后填 Gitee 仓库 URL）→ 空。

### T4 关于页「更新来源」可视化 + 一键修复

- 「更新与诊断」新增一行：`更新来源：JetBrains Marketplace / 自定义仓库（host）/ 未登记`
- 未登记时给「修复来源」按钮，走同一 `PluginUpdateSourceSync` 逻辑，成功后就地刷新。

### T5 发布 `update/plugins.xml`（自定义仓库）

- 格式：JetBrains 自定义仓库清单 `plugins.xml`，每条 `<plugin id url version size>` + `<idea-version since-build until-build>` + `<name>/<description>/<change-notes>/<vendor>`；由 `dev-support/repo/gen-plugins-xml.py` 从 `build/distributions` 的真实包生成（版本/id 一律从包内 `plugin.xml` 读，不手写），`dev-support/repo/validate-plugins-xml.py` 做 19 条判据校验（含本地 HTTP 真取）。
- 发布位置：`https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update/plugins.xml`（与 `update.json` 同目录）——**登记的就是这个文件 URL 本身**，平台原样请求、不补路径（§2.6 实证）。
- 一次性引导：README + 关于页「如何添加内测仓库」；**不自动改用户全局仓库配置**（命令 A-1）。

### T6 兜底 C：装完触发平台初始化

- 反射调 `PluginUpdateSourceInitializer.initialize()`（或 `enforceInitialization()`）；失败静默。
- 仅在 A 写失败时尝试，避免覆盖自定义仓库来源。

### T7 守卫与测试

- `PluginUpdateSourceSyncTest`：fake 反射面（有服务 / 无服务 / 写抛异常 三态）+ 来源决策表（Marketplace / 自定义 / 空）。
- 守卫：`PluginXmlExtensionPointResolutionTest` 之外新增「安装收尾必须调用来源同步」的静态断言（防重构摘掉）。
- 反向验证：把 `setPluginUpdateSourceId` 调用注释掉 → 用例恰 1 红；还原复绿。

---

## 六、验收

| # | 判据 | 取数方式 |
|---|---|---|
| A1 | 干净安装 2026.12.7-beta.1 后，插件页**无**黄字，且 `pluginUpdateSources.xml` 有本插件条目 | 真机截图 + 文件行号 |
| A2 | 自研更新（热替换 / 重启脚本两条路径）后同样无黄字，**不必重启** | 真机 + `idea.log` 出现 `Set PluginUpdateSourceId …` |
| A3 | 未加自定义仓库时来源落 Marketplace；加了之后落自定义 host | 两种现场各一次读数 |
| A4 | 服务缺失（243 平台）不崩、只记一条日志，安装照常成功 | 243 沙盒 + 单测 |
| A5 | 关于页「更新来源」行与实际条目一致 | 真机对照 |
| A6 | 全量门禁交 CI（`push-test.yml`），本地跑 `compileKotlin`/`compileTestKotlin` + 定向用例 | 本地绿 + CI 绿 |

## 七、反向验证

| 探针 | 改坏点 | 期望 |
|---|---|---|
| Rv1 | `PluginUpdateSourceSync.apply` 直接 return | `PluginUpdateSourceSyncTest` 恰 1 红 |
| Rv2 | 安装收尾去掉调用 | 「安装后必须同步来源」用例恰 1 红 |
| Rv3 | 来源决策恒 Marketplace | 自定义 host 用例恰 1 红 |

## 八、不做什么

- 不伪造 Marketplace 元数据、不代用户点「选择来源」。
- 不直接改 `options/updates.xml` 的仓库列表（要用户点确认；那是全局配置）。
- 不把来源写死成 Marketplace（内测通道语义要保留）。
- 不在 IDE 启动早期（服务未就绪）调用来源同步。
- 不改发行流程、不 push、不发版（对外动作等用户点名）。

## 九、风险与回滚

| 风险 | 处置 |
|---|---|
| 平台内部 API 改签名（263 → 264） | 全链反射 + 失败静默；`PluginUpdateSourceSync` 单点收敛，改一处即可 |
| 自定义仓库不可达时来源写错 | 写前先 HEAD 一次 `plugins.xml`（超时 3s），不可达则回落 Marketplace |
| 写来源被平台拒绝（只读模式/企业策略） | 记日志 + 关于页提示「由组织策略接管」，不影响更新 |
| 仓库 XML 格式与平台解析不符 | 用本地 HTTP server + 沙盒验证（仓内既有做法），再上线 |

## 十、索引登记

- `docs/索引/开发计划.md` 顶部新增本行。
- 实施完成后回填：改动文件表、正向读数、反向验证读数、`git log --oneline -1`。

---

## 十一、实施记录（2026-12-08 14:00–14:25，三条车道）

| 车道 | 分支 | 提交 | 内容 | 读数 |
|---|---|---|---|---|
| us-core | `t-us-core`（并入 master `f56b787a1`） | `ab81f2329` / `5330cfbce` | T1 `PluginUpdateSourceSync`（408 行，反射面 `SourceApi` + `ReflectiveSourceApi`）+ T6 兜底 + 单测 19 例 | 定向 19-0-0-0；反向 Rv1（注释 `setPluginUpdateSourceId` 调用）19-1-0-0 恰 1 红，还原 19-0-0-0 |
| us-repo | `t-us-repo`（并入 master `dee3309b9`） | `1a2149112` | B：`update/plugins.xml` + `dev-support/repo/{gen,validate}-plugins-xml.py` + README | 校验 19/19 通过、退出码 0；本地 HTTP `GET /plugins.xml` / 带 `?build&os&arch` / `GET <release zip>` 全 200；生成幂等（sha256 两次一致）；14 个改坏点全恰红 |
| us-wiring | `t-us-wiring`（并入 master `bec6315f8`） | `5ebdfb2cb` / `afeb785b4` | T2 两条安装收尾接线（`syncHook` seam）+ T3 `UpdateSourceHosts`（HEAD 预检、3s、按 host 缓存）+ T4 关于页来源行与「修复来源」+ 中英双份 5 个 key + 测试 | 定向 109-0-0-0（含 `UpdateSectionTest` 44、`UpdateSourceHostsTest` 8、`InstallSourceSyncWiringTest` 8、`SettingsPanelSearchableGuardTest` 4、`PluginSettingsPanelBindingTest` 17、`BundleParityGuardTest` 5、`SettingsRealityGuardTest` 4）；反向 Rv（摘掉成功分支 `syncUpdateSource()`）8-1-0-0 恰 1 红 → 还原 8-0-0-0 |

**合并后 master 复验**：`./gradlew compileKotlin compileTestKotlin test --tests "…PluginUpdateSourceSyncTest"` → BUILD SUCCESSFUL（2m34s）。
**三支合流后 master 定向复验**：`compileKotlin compileTestKotlin` + `UpdateSectionTest` / `UpdateSourceHostsTest` / `PluginUpdateSourceSyncTest` / `SettingsPanelSearchableGuardTest` → BUILD SUCCESSFUL（1m6s），测试结果 XML 汇总 **75 tests / 0 skipped / 0 failures / 0 errors**；`BundleParityGuardTest` 5-0-0-0 同批通过（该用例不产 XML 统计行）。
**本机 E2E**：`python dev-support/repo/validate-plugins-xml.py --no-http` → 通过 15 / 失败 0（HTTP 段按参数跳过，已在车道报告里另行取证）。
**格式修正**：`plugins.xml` 的登记 URL 是**文件本身**（`…/update/plugins.xml`），平台不补路径（§2.6）。

**仍未完成**：真机 A1/A2 读数（装完不重启即无黄字）、Gitee 侧 HTTPS 可达性、用户手动登记仓库那一步的引导文案。

---

## 附：一句话回答「为什么会这样」

IDEA 2025+ 把「每个插件从哪儿更新」做成了一条**显式记账**（`pluginUpdateSources.xml`）。平台原生安装会顺手写下这条账；我们的自研安装器只往磁盘写文件，账本上是空的，插件页就按「来源未知」处理并提示你去选。要么让平台自己补（不可控），要么我们装完自己补（A），要么干脆给一个真仓库让平台认得（B）。
