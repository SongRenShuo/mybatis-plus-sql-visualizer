# T-SettingsSearchCjkAlias：设置搜索对中文短词不命中（别名索引）

- 立项：2026-12-17 21:15（Asia/Shanghai）
- 来源：T-LogLaunchIdentity 真机沙盒验收（2026-12-17 18:26–20:34）观察项——设置对话框搜索框输入「启动类」「模块名」均返回 **Nothing to show**；用户 21:12 指示「观察项立项派子智能体实施」
- 状态：**已实施·已合入 master（lane 已合入集成分支 `integration/T-LogLaunchIdentity` `2bc9c4198`；2026-12-18 随 T-LogLaunchIdentity 合入 master，merge `050f1e556`）**——`SettingsSearchAliasTest` + `SettingsPanelSearchableGuardTest` 全绿，反向探针已做
- 基线：master `2149f1529`（本地；T-LogLaunchIdentity 集成分支未合入，与本任务无代码交集）

## 一、现象与证据

- 沙盒 IU-2024.3.7.1，设置对话框（Ctrl+Alt+S）搜索框输入「启动类」→ 结果区 `Nothing to show`（证据帧 `18-settings-search2.png`）；输入「模块名」同样空（`19-search-module.png`）。
- 同一页面上该设置项文案为「在来源位置前显示模块名与启动类名（模块名#启动类名）」，**字符串里确实含这两个词**。
- 结论：插件页内搜索（`PluginSettingsFolderConfigurable.rebuildList`）用的是 `String.contains`，能命中；不命中的是 **IDE 全局设置搜索**（标题栏搜索框）那条链路。

## 二、根因分析

1. 索引侧：`PluginSettingsSearchableOptionContributor.processOptions` 逐条调用
   `SearchableOptionProcessor.addOptions(text=label, path=null, hit=tooltip, configurableId, pageDisplayName, applyStemming=false)`（`PluginSettingsSearchableOptionContributor.kt:42-52`）。
2. 平台侧：`addOptions` 把 `text` 交给 `SearchableOptionsRegistrarImpl` 建索引，**按分隔符切词**；中文没有空格/标点分隔，
   整句「在来源位置前显示模块名与启动类名（模块名#启动类名）」会被当成一个词条（或极少数长词条），
   查询「启动类」这个短词与索引词条不等价 → 不命中。
3. 页内搜索侧：`rebuildList`（`PluginSettingsFolderConfigurable.kt:110-144`）对 `searchLabel`/`searchTooltip` 做
   `lowercase().contains(q)`，所以同一句在插件页内能搜到——**两套搜索的匹配语义不一致**，这是本次缺口的本质。
4. 影响面：不止本开关。任何中文长文案设置项（本仓绝大多数）在 IDE 全局设置搜索里都只能靠整句命中，
   短词（「脱敏」「租户」「慢查询阈值」等）是否命中取决于该词恰好是否被切成独立词条。本轮只修**新增开关的短词入口**，
   并把机制做成通用能力，不逐个补登记（避免一次改 60 条引发面过宽）。

## 三、方案（定案）

**给搜索条目加「别名（alias）」通道，主 label 不动。**

- `SearchableField` 增字段 `aliases: List<String> = emptyList()`（`PluginSettingsFolderConfigurable.kt:406`）。
- 别名文案放 bundle（避免 Kotlin 硬编码中文撞 i18n 守卫）：
  - `settings.log.showLaunchIdentity.alias=模块名|启动类名|启动类|来源位置|模块名#启动类名`
  - 英文 bundle 对应 `module|main class|launch class|source position|module#main class`
  - 解析用 `b.message("...alias").split('|')`，逐项 `trim()` 去空去重。
- 索引侧（`PluginSettingsSearchableOptionContributor`）：每条 entry 先注册主 label（现状不动），
  再对每个 alias 追加一次 `addOptions(alias, null, hit=label, configurableId, pageDisplayName, false)`——
  alias 自身成为独立词条，查询「启动类」= 词条精确命中；`hit` 用主 label 让用户看清命中的是哪一项。
- 页内搜索侧（`rebuildList`）：`label.contains(q) || tooltip.contains(q) || aliases.any { it.lowercase().contains(q) }`，
  让两套搜索对 alias 的语义一致。
- `ideSearchEntries()` 增 `aliases` 字段透传；`registeredTargetsForTest()` 不变。

**不做**：不改平台 `applyStemming`；不改搜索 UI；不为其它存量设置项批量补别名（另立任务）；不动 `buildSearchableOptions`。

## 四、涉及文件

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/cn/song/mybatisplus/visualizer/config/PluginSettingsFolderConfigurable.kt` | `SearchableField.aliases`、`buildSearchableFields` 里本开关登记 alias、`rebuildList` 匹配、`ideSearchEntries` 透传、测试缝 |
| `src/main/kotlin/cn/song/mybatisplus/visualizer/config/PluginSettingsSearchableOptionContributor.kt` | alias 逐条 `addOptions` |
| `src/main/resources/messages/MpSqlVisualizerBundle_zh.properties` / `_en.properties` | `settings.log.showLaunchIdentity.alias` 两组 |
| `src/test/kotlin/.../config/SettingsSearchAliasTest.kt`（新） | 纯函数/清单级断言 |
| `src/test/kotlin/.../config/SettingsPanelSearchableGuardTest.kt`（既有） | 若断言 label 集合则按需收敛；不得放宽既有断言 |

## 五、实现步骤

1. `SearchableField` 加 `aliases` + bundle 两组键 + 解析助手（去空、去重、保留顺序）。
2. 索引侧 alias 注册；`hit` 用主 label。
3. 页内搜索支持 alias。
4. 测试：
   - `SettingsSearchAliasTest`：①本开关条目 alias 非空且含「启动类」「模块名」；②`rebuildList` 匹配器抽成可测函数后，查询「启动类」命中该条目、查询「不存在的词」不命中；③所有条目 alias 无空白/无重复（跳过多条目同名 alias）。
   - 既有 `SettingsPanelSearchableGuardTest` 全绿（新开关仍登记、控件与 label 配对不破）。
5. 反向探针：临时移除 alias 注册 → 用例 ② 必须红；还原后绿。

## 六、测试与验证要点

- 定向：`./gradlew test --tests "*SettingsSearchAliasTest" --tests "*SettingsPanelSearchableGuardTest"`（含编译）。
- 全量交 CI（不在本机跑 `testShards`/`verifyGate`）。
- 真机（主控验收）：沙盒打开设置 → 搜索「启动类」→ 出现「在来源位置前显示模块名与启动类名（模块名#启动类名）」条目，点击可跳到 SQL 日志页并高亮该行；搜索「模块名」同样命中；搜索无意义词仍为空。
- 纪律：不改主 label 文案、不动 `showLaunchIdentityInLogList` 语义、不 push/不合 master（合流与推送由主控按用户指令执行）。

## 七、边界与风险

- 别名是"检索词"不是"界面文案"，因此不进 UI、不参与控件配对；只影响搜索命中面。
- 平台索引在设置对话框首次打开时构建（`SearchableOptionsRegistrarImpl.doInitialize` 单例），新增 alias 需**重启 IDE** 才生效——真机验收按「冷启动后搜索」取证。
- 若平台对中文 token 还做了长度/过滤（如丢弃 1-2 字），「模块名」「启动类」均为 3 字，风险低；若真机仍不命中，回退方案是给该行设置 `hit` 里再拼短词（不推荐，先按 alias 做）。
