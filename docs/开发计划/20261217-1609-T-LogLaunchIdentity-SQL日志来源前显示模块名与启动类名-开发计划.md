# T-LogLaunchIdentity：SQL 日志来源位置前显示「模块名#启动类名」与按启动类筛选（2026-12-17）

- 立项：2026-12-17 16:09（Asia/Shanghai，用户新需求）
- 状态：**已实施 + 真机沙盒验收通过（7 PASS / 1 部分，见 §8.3；集成分支 `integration/T-LogLaunchIdentity`，已合入 master——2026-12-18，merge `050f1e556`）**——D1–D4 按 §七 推荐执行（用户 2026-12-17 16:18 指示「并行实施开发计划的所有内容」，未改推荐口径）
- 需求原文：
  1. 在设置中新增配置项【在来源位置前显示模块名与启动类名(模块名#启动类名)】，该配置项默认关闭。
  2. 在 SQL 类型的筛选中新增对“模块名”或“启动类名”的筛选；两者二选一，请结合当前实现评估后给出更合适的方案，并说明选择理由。
  3. 基于以上需求输出完整的开发计划文件，内容应包括需求分析、方案设计、涉及模块与改动点、实现步骤以及测试与验证要点。
- 需求归类：显示层开关（新增两个展示字段 + 采集侧「启动身份」登记）+ 日志页筛选维度扩展；不改 SQL 解析/方言/预览主链。

## 一、需求分析

### 1.1 拆解

| 编号 | 需求 | 关键约束 |
|---|---|---|
| R1 | 设置项「在来源位置前显示模块名与启动类名（模块名#启动类名）」，默认关 | 形态对齐现有「在来源位置后显示类名与方法名（类名#方法名）」（`showMethodInLogList`，默认关） |
| R2 | SQL 类型筛选弹窗新增筛选维度：模块名 或 启动类名（二选一） | 需结合当前实现评估后定案并说明理由 |
| R3 | 完整开发计划文件 | 含需求分析、方案设计、改动点、实现步骤、测试与验证 |

### 1.2 现状与证据（数据面：这两个值现在没有）

| 环节 | 位置 | 事实 |
|---|---|---|
| 日志条目模型 | `log/LogSqlModels.kt:89-263` | `LogSqlEntry` 有 `sourceFile`(:115) / `sourceLine`(:119) / `mapperStatement`(:192) / `databaseName`(:216) / `dialectName`(:229) 等，**没有任何「模块名 / 启动类名 / 进程身份」字段** |
| agent 事件 | `log/agent/AgentEvent.kt:11-66` | 字段只有 sql/ts/dn/u/err/sf/sl/cands/mk/ff/rt/sd/p/th/url/c 等；**无模块名、无主类、无进程身份** |
| agent HELLO | `sub-projects/sql-visualizer-agent/.../SenderLoop.java:278`、`WsSenderLoop.java:224` | HELLO 帧只写 `{"pid":N}` |
| 会话 | `log/agent/AgentSessionSupport.kt:257` | `AgentSession` 以 `pid` 标识；事件入口 `:540` 调 `AgentEventAdapter.toEntry(event)`，**不带会话上下文** |
| 适配器 | `log/agent/AgentEventAdapter.kt:39` | `toEntry(event)` 单参纯函数 |
| premain 注入点 | `log/agent/PremainRunConfigurationExtension.kt:54` | `manager.preparePremainVmOption(probeTargetJvmMaxMajor(params))`——此处 **`configuration` 与 `params`（含 `params.mainClass`）都在手**，但没被用来记身份 |
| 进程启动回调 | `log/RunConfigurationProcessListener.kt:223-255` | `processStarted(executorId, ExecutionEnvironment env, ProcessHandler)`；`args[1]=env` 已有反射读 `getRunProfile()` 的先例（`:55-68`）；`args[2]=handler` 传给 `offerStartedProcess`（`:197`） |
| attach 链 | `log/agent/AgentManager.kt:506/524/561/767`、`log/agent/AgentAttachTarget.kt:40/133` | `onProcessAppeared → queueAttach → attachToPid → createSession(pid)`；`AgentAttachTarget.classifyMain`（`:133`）已经会解 `AppMainV2` / `CommandLineWrapper` / `-jar` / `-m` 拿到真正主类，但**只返回 Decision.APPLICATION，不返回主类名** |
| premain 通道 | `log/agent/AgentManager.kt:879/954/1057/1176` | `preparePremainVmOption → openPremainChannel`（端口前置协商）→ `acceptPremain → onPremainConnected`；`PremainChannel` 目前不携带任何启动身份 |
| 控制台桥 | `log/SqlLogConsoleBridge.kt:1346` | 条目来自控制台文本 + 注入拦截器标记（`sourceFile` 可来自标记），**天然没有进程/启动身份** |

结论：**两个展示值都不是现有数据，需要在 IDE 侧新增「启动身份」采集链**；不能指望 agent 事件，也不该为此升 agent 协议（见 §2.2 与 §2.7）。

### 1.3 现状与证据（显示面：加在哪里）

| 环节 | 位置 | 事实 |
|---|---|---|
| 头部行组装 | `log/SqlEntryPresentation.kt:150-155`（`headerSourceFragments`） | `formatSourceFragment` 之后跟 `formatMethodFragment`；新增段放这里即可 |
| 来源片段 | `log/LogEntryRendering.kt:400`（`formatSourceFragment`）、`:462`（`formatMethodFragment`） | `formatMethodFragment` 由 `showMethodInLogList` 门控，默认关；无信息返回 null 不占位 |
| 静态缓存键 | `log/SqlEntryPresentation.kt:18-35`（`HeaderStaticCacheKey`）、`:37-49` | 已含 `methodInSource` 维；**新增设置必须进这个键**，否则切开关后已渲染条目复用旧片段（T-LogMethodName 已踩过） |
| 其它渲染口 | `log/SqlEntryPresentation.kt:184`（`metadata()`） | 「最近执行」弹窗同源；历史页/日志页共用 `RailCellRendererBase.bindHeaderLine`（`:279-302`） |
| 设置项接线 | `config/PluginSettings.kt:465`、`config/PluginSettingsPanel.kt:753/1367/1546/1784`、`config/PluginSettingsPanelSections.kt:431-436` | 与 `showMethodInLogList` 同一套四处（字段 / isModified / apply / reset）+ 行 |
| 设置页搜索 | `config/PluginSettingsFolderConfigurable.kt:649` | 新设置必须在 `buildSearchableFields()` 登记（`SettingsPanelSearchableGuardTest` 会按 zh/en 双语 bundle 对账） |
| 文案 | `resources/messages/MpSqlVisualizerBundle_zh.properties:1345`、`MpSqlVisualizerBundle.properties:1382` | zh/en 双语必须同批加 |
| 复选框计数门禁 | `src/test/.../config/PluginSettingsPersistenceTest.kt:249` | 当前断言 53，新增 1 个复选框 → 54 |

### 1.4 现状与证据（筛选面）

| 环节 | 位置 | 事实 |
|---|---|---|
| 类型弹窗 | `log/SqlLogPanel.kt:1354`（`buildTypeFilterContent`） | 每次打开重建：6 个类型复选框 + `:1392`「只看慢查询」+ 底部「全选/全不选」（只管类型） |
| 筛选管线 | `log/SqlLogPanel.kt:2234-2240` | `filterByFocus(filterByType(applySlowOnlyFilter(filterBySuppress(...))))` → `filterByFocusTabs` → `filterBySearch` → `applySort` |
| 纯函数 | `log/LogEntryFiltering.kt:267`（`filterByType`）、`:280`（`filterBySlowOnly`） | 纯逻辑独立单测；「只看慢查询」对耗时未知条目**不算命中、直接滤掉** |
| 按钮文案 | `log/SqlLogPanel.kt:1288-1296` | 按钮文本有宽度预算（`DROPDOWN_TEXT_BUDGET_PX`），tooltip 恒全文 |
| 历史页 | `log/HistorySqlLogPanel.kt` | **没有** SQL 类型筛选弹窗（类型过滤只在日志页 `SqlLogPanel`） |

### 1.5 两个口径必须先定（本计划给出推荐口径）

**口径 A（模块名）**：`模块名#启动类名` 作为一个「启动身份对」，模块名取**启动类所在模块**（运行配置选定的模块，缺失时按主类 PSI 反查模块）。
- 理由：`模块名#启动类名` 与既有 `类名#方法名` 同形，是一个**单一来源的身份对**；两者同出「这次启动是谁」。
- 不取「来源文件所在模块」的理由：① 与启动类名来源不同源（代码模块 vs 启动应用），`A#B` 会被读成一个整体；② 来源文件→模块要走 PSI/模块模型，同名相对路径在多模块下有多候选（`SourcePathResolver.resolveVirtualFiles`，O-145 明确「不把模块枚举顺序冒充来源证据」），每渲染一条都要解析/缓存，歧义时只能留空；③ 渲染热路径纪律不允许逐格做模型查找。
- 该口径列为 §七 待拍板第 1 项；若用户要「来源文件所在模块」，采集链不变，只换 `launchModuleName` 的赋值来源（渲染期解析 + 缓存），工作量与风险显著上升。

**口径 B（启动类名）**：显示**简单类名**（如 `JoinDemoApplication`），条目里存**全限定名**（FQN，如 `com.example.JoinDemoApplication`），显示时 `substringAfterLast('.')`。与 `mapperStatementLabel` 取简单类名的既有口径一致；存 FQN 是为了筛选能区分同名类。

## 二、方案设计

### 2.1 数据模型

`log/LogSqlModels.kt` 的 `LogSqlEntry` 末尾新增两个默认 null 的字段（带默认值，存量构造点/测试零改动）：

```kotlin
/** 启动身份（T-LogLaunchIdentity）：启动类所在模块名（运行配置模块，缺失时按主类 PSI 反查）；未知 null。 */
val launchModuleName: String? = null,
/** 启动身份：启动类全限定名（FQN）；显示用简单名，未知 null。 */
val launchMainClass: String? = null,
```

新增纯数据类 + 纯函数（放 `log/agent/LaunchIdentity.kt`，无 PSI、无平台依赖）：

```kotlin
data class LaunchIdentity(val moduleName: String?, val mainClass: String?)
internal fun launchMainClassSimpleName(fqn: String?): String?          // 取简单名
internal fun launchIdentityLabel(moduleName: String?, mainClass: String?): String?  // 显示串
```

`launchIdentityLabel` 规则（宁可不显示，不显示错的；与 `mapperStatementLabel` 同精神）：

| 模块名 | 启动类名 | 显示 |
|---|---|---|
| 有 | 有 | `模块名#主类简名` |
| 无 | 有 | `主类简名`（如实只显示已知的一半） |
| 有 | 无 | `模块名` |
| 无 | 无 | null（不占位） |

### 2.2 启动身份采集（不改 agent、不改协议）

核心思路：**身份在 IDE 侧采集**——进程从 IDE 启动时 IDE 本来就知道「哪个运行配置、哪个模块、哪个主类」，只差把它登记到会话上。新增一个轻量登记表 `pid → LaunchIdentity`（`AgentManager` 内 `ConcurrentHashMap<Long, LaunchIdentity>`，随会话清扫/run 结束回收；premain 通道另在 `PremainChannel` 上直接挂身份，无需先知道 pid）。

三条来源，优先级从高到低：

| 来源 | 时机/位置 | 取什么 | 说明 |
|---|---|---|---|
| S1 premain 扩展 | `PremainRunConfigurationExtension.updateJavaParameters`（`:54`） | `params.mainClass` + `(configuration as? ModuleBasedConfiguration<*, *>)?.configurationModule?.module?.name` | `JavaParameters` 是平台在构建完命令行后交给扩展的，`mainClass` 就是真正要启动的主类；模块取运行配置「Use classpath of module」 |
| S2 进程启动回调 | `RunConfigurationProcessListener.processStarted`（`:223`，`args[1]=ExecutionEnvironment`） | 反射 `env.getRunProfile()` → `RunConfiguration`：`ModuleBasedConfiguration.getConfigurationModule().getModule().name` + `getMainClassName()`（ApplicationConfiguration / Spring Boot 配置族都有） | 与现有 `isModuleBasedLaunch` 同一反射面；`ExecutionEnvironment` 在 execution API 域，必须继续走反射 + `platformClassLoader`。拿到的身份作为 hint 随 `offerStartedProcess(project, handler, hint)` 交给 `AgentManager`，按 `resolvePid(handler)` 登记 |
| S3 命令行兜底 | attach 链（含**已在跑进程的补扫** `scanAndAttachRunningProcesses`，没有 processStarted 事件） | 从进程命令行解主类：扩展 `AgentAttachTarget`，把 `classifyMain` 已实现的主类识别（`AppMainV2`/`CommandLineWrapper`/`-jar` 读 manifest/`-m`）**顺手返回主类 FQN**；模块名按主类 PSI 反查（`JavaPsiFacade.findClass(fqn, GlobalSearchScope.allScope(project))` → `ModuleUtilCore.findModuleForPsiElement`），按 FQN 缓存 | PSI 反查必须在**后台线程 + `ReadAction`** 内做（`T-PCP-03` 线程协议），只在 attach 时做一次，**绝不进渲染**；主类不在工程源码（jar 启动/依赖内）→ 模块 null，只留主类 |

会话绑定：
- premain：`preparePremainVmOption(targetJvmMaxMajor, launchIdentity: LaunchIdentity? = null)`（默认 null 保兼容）→ `openPremainChannel(identity)` 把身份存进 `PremainChannel` → `onPremainConnected` 建会话时带给 `AgentSession`；暂停/恢复/重连同通道身份保留。
- attach：`AgentManager` 用 pid 在 `launchIdentityByPid` 查（S2 hint 优先，缺失走 S3）；`createSession(pid)` 时绑定。
- `AgentSession`（`:257`）新增 `launchIdentity: LaunchIdentity? = null` 构造参数；事件入口 `:540` 改为 `AgentEventAdapter.toEntry(event, launchIdentity)`。
- `AgentEventAdapter.toEntry(event, identity: LaunchIdentity? = null)`：把 `identity.moduleName / identity.mainClass` 写入 `LogSqlEntry.launchModuleName / launchMainClass`。默认 null，存量测试零改动。
- 去重合并 `mergeDuplicateEntry`（`LogSqlModels.kt:583` 起）：按「只补空不覆盖」补两行 `launchModuleName = existing.launchModuleName ?: incoming.launchModuleName`、`launchMainClass = existing.launchMainClass ?: incoming.launchMainClass`（agent 先到、控制台后到不得降级）。
- **控制台桥通道**：无身份 → 两字段 null → 不显示前缀；筛选激活时被滤掉（见 §2.6）。明确列为边界，不在此期硬凑。

### 2.3 显示段（R1）

新增 `formatLaunchIdentityFragment(entry, isSelected)`（`log/LogEntryRendering.kt`，紧跟 `formatMethodFragment`）：

```kotlin
if (!PluginSettings.getInstance().state.showLaunchIdentityInLogList) return null
val label = launchIdentityLabel(entry.launchModuleName, entry.launchMainClass) ?: return null
return "[$label] " to (if (isSelected) REGULAR_ATTRIBUTES else LIST_META_GRAY)
```

- 属性/样式与来源片段、方法名片段一致（灰、非选中态；选中态由 `bindHeaderLine` 统一覆盖）。
- 组装顺序（`SqlEntryPresentation.headerSourceFragments`）：
  ```
  [模块名#启动类名] [文件.java:行号] [类名#方法名]
  ```
  即「来源前」段在来源段之前；方法名段仍在来源之后，开关互相独立。
- `metadata()`（`:184`）同序补：`formatLaunchIdentityFragment` → `formatSourceFragment` → `formatMethodFragment`（「最近执行」弹窗跟随）。
- `HeaderStaticCacheKey`（`:18`）新增 `launchIdentityInSource: Boolean`，`headerStaticCacheKey()` 赋 `state.showLaunchIdentityInLogList`；KDoc 同步。**这是必需项**：开关切换后已渲染条目靠此维重算来源段。
- 设置切换即时生效：沿用 `SqlLogPanel` 的 `SETTINGS_CHANGE_TOPIC → refreshList()` 既有链路，无需新钩子。

### 2.4 设置项（R1）

| 项 | 取值 |
|---|---|
| State 字段 | `var showLaunchIdentityInLogList: Boolean = false`（紧跟 `showMethodInLogList` 之后，`PluginSettings.kt:465` 后） |
| 复选框字段 | `internal val logShowLaunchIdentityCheck = JBCheckBox()`（`PluginSettingsPanel.kt:753` 后） |
| 面板行 | SQL 日志页「MyBatis 日志」分组：放在 `logShowMethodCheck` 行**之前**（界面顺序 = 语义顺序：来源前 → 来源后），`addRow(p, g, "", ...)` 形态 |
| 三处接线 | `isModified`（`:1367` 邻）、`apply`（`:1546` 邻）、`reset`（`:1784` 邻） |
| 文案键 | `settings.log.showLaunchIdentity` / `settings.log.showLaunchIdentity.tip`（zh + en） |
| 搜索索引 | `PluginSettingsFolderConfigurable.kt:649` 邻新增一条 `SearchableField(...)` |
| 默认 | `false`（关闭时输出逐字节不变） |

文案草案：
- zh label：`在来源位置前显示模块名与启动类名（模块名#启动类名）`
- zh tip：`开启后在每条 SQL 的来源位置前追加一段「模块名#启动类名」，如 [mybatis-plus-join-demo#JoinDemoApplication] [UserMapper.java:41]。模块名取启动类所在模块，启动类名取启动该应用的 Java 主类（增强捕获通道由 IDE 在挂载时采集；控制台桥条目、旧日志、未挂载进程无该信息，保持原样）。默认关闭。`
- en label：`Show module#main class before the source location`
- en tip：`On adds a [module#MainClass] fragment before the source file:line of each SQL entry, e.g. [mybatis-plus-join-demo#JoinDemoApplication] [UserMapper.java:41]. The module is the one containing the main class; the main class comes from the launched Java application (collected by the IDE at attach time on the enhanced-capture channel; console-bridge entries, old logs and unattached processes are shown as before). Off by default.`

### 2.5 历史落盘与读回

为了历史页与日志页同口径（否则历史读回后前缀消失），两个字段随 `pd` 载荷落盘：

- `log/SqlLogParamCodec.kt`：新增键常量（`LAUNCH_MODULE_FIELD = "lm"`、`LAUNCH_MAIN_CLASS_FIELD = "lc"`，命名风格同 `MAPPER_FIELD = "m"`），`writeEncodedEntry`（`:172` 邻）非 null 才写键；`decode`（`:239` 邻）读进 `DecodedPayload`（`:101` 新增两字段默认 null）。
- `log/SqlLogAutoSaver.kt:504-524` 的 `pd` 行写出条件**必须同步加** `entry.launchModuleName != null || entry.launchMainClass != null`（否则只有身份、没有其它扩展字段的条目不会写 `pd` 行，读回即丢）。
- `log/SqlLogFileReader.kt:361`（新格式）与 `:388`（旧格式）构造条目时补 `launchModuleName = decodedExt?.launchModuleName`、`launchMainClass = decodedExt?.launchMainClass`。
- 兼容性：旧文件无这两个键 → null → 不显示前缀；旧版插件读新文件忽略未知键（gson 宽松，既有约定）。

### 2.6 筛选维度定案（R2）：**按启动类名筛选**（不做模块名筛选）

| 评估维度 | 按模块名 | 按启动类名 |
|---|---|---|
| 数据可得性 | 派生值：运行配置模块（Gradle `bootRun` 这类 `ExternalSystemRunConfiguration` 不是 `ModuleBasedConfiguration`，没有 configurationModule）或主类 PSI 反查；主类不在工程源码时为 null | **原始值**：premain 读 `JavaParameters.getMainClass()`；attach 从进程命令行解主类（`AgentAttachTarget.classifyMain` 已有解析能力，只差把主类返回）；不依赖 PSI |
| 筛选粒度 | 粗：同一模块多个启动类（demo 模块常见多个 Application）筛不开；跨模块共享代码时口径模糊 | 细：一个值对应一个运行中的应用；「只看某个应用的 SQL」直接命中 |
| 热路径成本 | 若按「来源文件模块」口径要在刷新管线里解析文件/模块（PSI + 缓存 + 歧义）；按「启动模块」口径则无成本但信息已被主类涵盖 | 纯字符串集合匹配，与 `filterByType` 同形，零模型查找 |
| 与显示段一致 | 显示段里模块是附属信息（且可缺失） | 启动类名是身份对的主键，显示与筛选同源 |
| 场景价值 | 单应用工程只有一个模块名，筛选无增益；多应用时仍可能撞模块 | 多应用同时挂载正是日志面板的混合来源场景；单应用时只有一个值，筛选退化为无操作（无害） |

**结论：按启动类名筛选。** 模块名筛选被启动类名严格覆盖（同模块多应用时只有主类分得开），且启动类名是两条捕获路径都能直接拿到的原始事实；模块名是派生值、在 Gradle 启动配置下还拿不到。后续若确实要模块维度，可在同一弹窗同一机制上加第二段，不返工（见 §2.7 不做项）。

**实现**：
- 纯函数 `filterByLaunchClass(entries: List<LogSqlEntry>, active: Set<String>): List<LogSqlEntry>`（`log/LogEntryFiltering.kt`）：
  - `active.isEmpty()` → 原样透传（= 不过滤，默认态零成本）；
  - 否则 `entries.filter { it.launchMainClass != null && it.launchMainClass in active }`——无启动类名的条目（控制台桥/旧 agent/旧历史）**不算命中、直接滤掉**，与 `filterBySlowOnly` 对未知耗时同口径。
- `SqlLogPanel` 状态：`private val activeLaunchFilter = mutableSetOf<String>()`（元素 = 主类 FQN；面板级瞬态，不落设置）。
- 弹窗（`buildTypeFilterContent`，`:1354`）：在「只看慢查询」之后加分隔线 + 小节标题 `按启动类筛选`（文案键 `log.filter.launchClass`）+ 动态复选框：
  - 选项来源 = 当前缓冲快照里出现的 distinct 非空 `launchMainClass` ∪ 当前已选集合（已选值即使暂时无条目也保留显示，便于取消）；按显示名排序；
  - 标签 = 简单类名；**同名不同包碰撞时**标签退化为 `模块名#简单类名`（仍冲突则用 FQN），避免把两个类混成一个选项；
  - 勾选即时 `refreshList()`，弹窗不关闭（沿用现有 JCheckBox 行为）；底部提示 `log.filter.launchClass.hint`：「不勾选 = 不过滤」；
  - 弹窗每次打开重建（与类型复选框同生命周期约定）；不参与底部「全选/全不选」按钮（该按钮只管 SQL 类型，避免语义混淆）。
- 管线插入点（`SqlLogPanel.kt:2234-2240`）：`filterByType` 之后、`filterByFocus` 之前：
  ```kotlin
  filterByFocus(
      filterByLaunchClass(
          filterByType(applySlowOnlyFilter(filterBySuppress(...)), activeFilter),
          activeLaunchFilter,
      ),
      activeFocus,
  )
  ```
- 按钮文案：`typeFilterButton.text` 不改（宽度预算有限）；`updateTypeFilterButton()`（`:1288-1296`）的 tooltip 末尾在筛选激活时追加 ` · 启动类: A, B`。
- 历史页：没有类型筛选弹窗，本期不加（见 §2.7）。

### 2.7 明确不做（边界）

- **不改 agent jar / 协议 / HELLO 帧 / 版本号**——身份全在 IDE 侧采集；老 agent 连上照样可用。
- **不改控制台桥 / 注入拦截器标记格式**——控制台条目无启动身份，不显示前缀，筛选激活时被滤掉。
- **不改 MCP 检索、`PortableSqlExport` 导出文本、`filterBySearch` 匹配维度**（不把模块名/启动类名加进搜索；后续可单独立项）。
- **不做按模块名筛选**（本轮二选一已定案为启动类名；弹窗留了可扩展的小节结构）。
- **不把「来源文件所在模块」作为模块名口径**（若用户拍板要它，另开口径修订，见 §七）。
- 不改源码跳转 / 来源解析 / `formatSourceFragment` 既有语义。
- 不动 SQL 解析、方言、预览、执行计划等主链。

## 三、涉及模块与改动点

| 文件 | 改动 | 规模估计 |
|---|---|---|
| `log/LogSqlModels.kt` | `LogSqlEntry` 新增 `launchModuleName` / `launchMainClass`（默认 null）；`mergeDuplicateEntry` 补两行「只补空」；KDoc | +20 行 |
| `log/agent/LaunchIdentity.kt`（新建） | `LaunchIdentity` 数据类 + `launchMainClassSimpleName` + `launchIdentityLabel` + 主类 FQN/模块名清洗纯函数 | 新文件 ~70 行 |
| `log/agent/PremainRunConfigurationExtension.kt` | `updateJavaParameters` 里取 `params.mainClass` + 配置模块名，构造 `LaunchIdentity` 传给 `preparePremainVmOption`（`runCatching` 内，失败 null 零劣化） | +15/-2 行 |
| `log/agent/AgentManager.kt` | `preparePremainVmOption(…, launchIdentity = null)`、`openPremainChannel(identity)`、`PremainChannel` 挂身份；`launchIdentityByPid` 登记/回收；`onProcessAppeared(handler, identityHint = null)` 透传；`createSession(pid)` 绑定身份；`onPremainConnected` 从 channel 取身份 | +60/-8 行 |
| `log/agent/AgentSessionSupport.kt` | `AgentSession` 新增 `launchIdentity` 构造参数（默认 null）；`:540` 调 `toEntry(event, launchIdentity)` | +8/-2 行 |
| `log/agent/AgentEventAdapter.kt` | `toEntry(event, identity: LaunchIdentity? = null)` 写入两字段 | +6/-1 行 |
| `log/agent/AgentAttachTarget.kt` | 从 `classifyMain` 既有逻辑抽出「解析主类 FQN」返回（不改原 Decision 语义；`inspect` 签名不动，新增 `resolveMainClass(pid, handler, readFiles)`） | +50 行 |
| `log/agent/LaunchIdentityResolver.kt`（新建） | 主类 FQN → 模块名（`ReadAction` + `JavaPsiFacade` + `ModuleUtilCore`，按 FQN 缓存）；run profile 反射读模块/主类（`ExecutionEnvironment` 在 execution API 域，反射 + `platformClassLoader`） | 新文件 ~120 行 |
| `log/RunConfigurationProcessListener.kt` | `processStarted` 里反射读 run profile 的模块名/主类名，作为 hint 传 `offerStartedProcess(project, handler, hint)` | +35/-3 行 |
| `log/LogEntryRendering.kt` | 新增 `formatLaunchIdentityFragment`（开关门控、属性对齐来源/方法名片段） | +20 行 |
| `log/SqlEntryPresentation.kt` | `HeaderStaticCacheKey` 加 `launchIdentityInSource`；`headerStaticCacheKey` 赋值；`headerSourceFragments` 前置身份段；`metadata()` 同步；KDoc | +20/-3 行 |
| `config/PluginSettings.kt` | State 新增 `showLaunchIdentityInLogList`（含 KDoc） | +12 行 |
| `config/PluginSettingsPanel.kt` | `logShowLaunchIdentityCheck` 字段 + `isModified` / `apply` / `reset` 三处 | +6 行 |
| `config/PluginSettingsPanelSections.kt` | SQL 日志页在 `logShowMethodCheck` 行之前新增一行复选框 | +6 行 |
| `config/PluginSettingsFolderConfigurable.kt` | `buildSearchableFields()` 登记一条 | +1 行 |
| `resources/messages/MpSqlVisualizerBundle_zh.properties` / `MpSqlVisualizerBundle.properties` | `settings.log.showLaunchIdentity` / `.tip` + `log.filter.launchClass` / `.hint`（双语各 4 条） | +8 行 |
| `log/LogEntryFiltering.kt` | 新增 `filterByLaunchClass` 纯函数 | +15 行 |
| `log/SqlLogPanel.kt` | `activeLaunchFilter` 状态；弹窗动态小节 + 复选框；管线插调用；tooltip 追加；测试访问器（选值/当前选项标签） | +80/-4 行 |
| `log/SqlLogParamCodec.kt` | `lm`/`lc` 键常量、`writeEncodedEntry` 写出、`decode` 读入、`DecodedPayload` 两字段 | +20 行 |
| `log/SqlLogAutoSaver.kt` | `pd` 行条件追加两字段非空判断（`:504-524`） | +2 行 |
| `log/SqlLogFileReader.kt` | 新/旧格式构造条目补两字段（`:361` / `:388`） | +4 行 |
| `docs/架构设计/02-核心流程详解.md` | 头部字段序补「开关打开时来源前 `[模块#主类]`」 | +1 处 |
| 测试（见 §五） | 新增 3 个测试类 + 改 5 个存量测试 | 见 §五 |
| `docs/索引/开发计划.md` | 顶部登记本册 | +1 行 |

## 四、实现步骤

按依赖顺序；每步可独立编译+单测。建议单车道（改动面集中在 `log/` 与 `config/`），或拆两车道：**A 采集+模型**（T1/T2/T4）与 **B 显示+筛选+设置**（T3/T5）——B 依赖 T1 的字段与纯函数，T2 可与 B 并行（先给 `LogSqlEntry` 补字段、测试用合成条目）。

| 步骤 | 内容 | 完成判据 |
|---|---|---|
| T1 | 数据模型与纯函数：`LogSqlEntry` 两字段；`LaunchIdentity.kt`（label 规则、简单名、清洗）；`mergeDuplicateEntry` 补空 | `LaunchIdentityTest` 全绿；存量构造点零改动编译通过 |
| T2 | 身份采集接线：S1 premain（`PremainRunConfigurationExtension` + `AgentManager` 通道/会话）、S2 processStarted hint、S3 命令行主类 + PSI 模块反查（`LaunchIdentityResolver`，ReadAction）；`AgentSession` → `AgentEventAdapter.toEntry(event, identity)`；pid 表回收（会话清扫/`onRunEnded`/`shutdownAll`） | 单测：三条来源各出正确 `LaunchIdentity`；无 hint/PSI 失败降级 null；会话绑定后条目两字段非空；无身份路径两字段 null |
| T3 | 显示段：`formatLaunchIdentityFragment`、`headerSourceFragments` 顺序、`metadata()`、`HeaderStaticCacheKey` 新维；设置字段 + 面板复选框 + 三处接线 + 双语 bundle + 搜索索引登记 | `LogLaunchIdentityFragmentTest`、`HeaderFragmentCacheTest` 新例、`PluginSettingsPersistenceTest`（54）全绿；`SettingsPanelSearchableGuardTest` 绿 |
| T4 | 历史落盘/读回：`SqlLogParamCodec` 键、`SqlLogAutoSaver` pd 条件、`SqlLogFileReader` 两格式 | 编解码往返测试绿；旧 payload 读回 null |
| T5 | 筛选：`filterByLaunchClass`；`SqlLogPanel` 状态 + 弹窗小节 + 管线 + tooltip | `LogEntryFiltering` 新例 + 面板筛选测试绿；默认（未勾选）与现状逐字节一致 |
| T6 | 测试补齐 + 反向验证（§五） | 定向类全绿；反向探针逐条红、还原复绿 |
| T7 | 文档回填：架构文档头部字段序、`docs/索引/开发计划.md` 状态改「已实施」（实施后） | 文档与代码一致 |
| T8 | 真机验收（§5.4）由用户执行；问题回流修 | 用户读数 |

合流前门禁按仓库口径：定向测试类（含 `GuardSelfTestCoverageMetaGuardTest`，若新增测试类名带 `Guard` 或 `SourceScanTest` 结尾才需登记——本计划新增类名刻意不带）；新增测试类需加跑 `./gradlew testFast` 或按仓库当前门禁口径执行。

## 五、测试与验证要点

### 5.1 新增用例

**`log/agent/LaunchIdentityTest`**（纯单测，无平台）：
1. `模块与主类都有 → 模块名#简单类名`
2. `只有主类 → 简单类名`；`只有模块 → 模块名`；`都没有 → null`
3. 主类 FQN 含内部类 `$` 时保留 `Outer$Inner`；空串/空白 → null
4. 模块名/主类名首尾空白清洗；畸形输入不抛异常

**`log/agent/LaunchIdentityResolverTest`**（平台单测或纯函数 + 夹具）：
5. `AppMainV2` + `-Didea.launcher.main.class=…` → 取真实主类（沿用 `AgentAttachTarget` 现有夹具形态）
6. `CommandLineWrapper` 形态（classpath 文件 + `@vm_params`/`@app_params`）→ 取真实主类
7. `-jar app.jar` → 读 manifest `Main-Class`；`-m mod/Main` → 取 `Main`
8. 非 Java / 辅助进程 / 无法解析 → 返回 null，不抛
9. 主类 PSI 反查模块：主类在工程内 → 模块名；主类不在工程内 → null（模块缺失但主类保留）
10. run profile 反射：`ModuleBasedConfiguration` 形态 → 模块名 + 主类；非模块型（`ExternalSystemRunConfiguration`）→ 模块 null、主类 null 或按可得项降级，不抛

**`log/LogLaunchIdentityFragmentTest`**（`BasePlatformTestCase`，沿用设置快照/恢复纪律）：
11. 默认关闭（开关 false）→ `headerSourceFragments` 只有来源段，文本与今天一致
12. 开启 + 两字段齐全 → 顺序 `[模块#主类] [文件.java:行号]`，身份段在来源段之前
13. 开启 + 有 `mapperStatement` → 顺序 `[模块#主类] [文件.java:行号] [类名#方法名]`（来源后方法名仍在最后）
14. 开启 + 无身份（控制台桥/旧条目）→ 不占位，只有来源段
15. 开启 + 仅主类 / 仅模块 → 分别显示 `[主类]` / `[模块]`
16. `metadata()` 同序（「最近执行」弹窗口径）
17. 开关切换后同一条目再次渲染文本必须变化（缓存键 `launchIdentityInSource` 生效）
18. 历史页渲染器（`HistoryCellRenderer`）同样跟随开关与字段

**`log/LogLaunchClassFilterTest`**（纯函数 + 面板）：
19. `active` 为空 → 原样透传（含无身份条目）
20. `active` 非空 → 只保留 `launchMainClass in active`；无身份条目被滤掉
21. 与 `filterByType` 组合：先类型后启动类，结果取交集
22. 面板弹窗：快照里有 2 个不同主类 → 弹窗出 2 个复选框；勾选一个 → `visibleEntries` 只剩该类；全部取消 → 恢复全部
23. 同名不同包碰撞 → 两个选项标签不重复（带模块名/FQN 区分）
24. 已选值在快照中暂时消失 → 选项仍保留显示且可取消

**存量测试改动**：
- `PluginSettingsPersistenceTest`：复选框总数 53→54（补注释链）；新增 `showLaunchIdentityInLogList` 出厂默认 false、往返保留用例
- `SqlLogParamCodecTest`：`lm`/`lc` 写出与读回；缺键 → null；旧 payload 兼容
- `SqlLogAutoSaver` 相关测试（若有 pd 行条件用例）：只带身份字段的条目也写 `pd` 行
- `HeaderFragmentCacheTest` / `HistoryCellRendererTest`：各补一例新开关
- `SettingsPanelSearchableGuardTest`：登记后双语命中

### 5.2 反向验证（必须做，留读数）

1. 临时删掉 `HeaderStaticCacheKey.launchIdentityInSource` 维 → 用例 17 必须红（证明这一维在生效）
2. 临时摘掉 `refreshList` 管线里的 `filterByLaunchClass(...)` 调用 → 用例 22 必须红
3. 临时去掉 `formatLaunchIdentityFragment` 的开关短路（恒产出）→ 用例 11 必须红
4. 临时摘掉 `AgentSessionSupport:540` 的身份透传（`toEntry(event)` 不带 identity）→ 采集/适配用例必须红
5. 临时从 `SqlLogAutoSaver` pd 条件删掉新字段判断 → 只带身份条目读回用例必须红
6. 临时从 `buildSearchableFields()` 删掉新条目 → `SettingsPanelSearchableGuardTest` 必须红

每条恢复后复跑回绿。

### 5.3 回归面（定向）

```
./gradlew test --tests "cn.song.mybatisplus.visualizer.log.agent.LaunchIdentityTest" \
               --tests "cn.song.mybatisplus.visualizer.log.agent.LaunchIdentityResolverTest" \
               --tests "cn.song.mybatisplus.visualizer.log.LogLaunchIdentityFragmentTest" \
               --tests "cn.song.mybatisplus.visualizer.log.LogLaunchClassFilterTest" \
               --tests "cn.song.mybatisplus.visualizer.log.HeaderFragmentCacheTest" \
               --tests "cn.song.mybatisplus.visualizer.log.HistoryCellRendererTest" \
               --tests "cn.song.mybatisplus.visualizer.log.SqlEntryPresentationTest" \
               --tests "cn.song.mybatisplus.visualizer.log.SqlLogPanelFilterTest" \
               --tests "cn.song.mybatisplus.visualizer.log.SqlLogPanelTypePopupToggleTest" \
               --tests "cn.song.mybatisplus.visualizer.log.SqlLogParamCodecTest" \
               --tests "cn.song.mybatisplus.visualizer.log.AgentEventAdapter*" \
               --tests "cn.song.mybatisplus.visualizer.config.PluginSettingsPersistenceTest" \
               --tests "cn.song.mybatisplus.visualizer.config.SettingsPanelSearchableGuardTest" \
               --tests "cn.song.mybatisplus.visualizer.config.SettingsRealityGuardTest" \
               --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"
```

### 5.4 真机复验步骤（用户执行，助手给判据）

准备：多模块 demo 工程（如 `mybatis-plus-join-demo` + 另一个启动类），增强捕获开启，至少两条不同应用的 SQL 进入日志页。

1. 默认关闭：来源位置前无新段（与现状逐字节一致）
2. 设置 → SQL Visualizer → SQL 日志 → 勾选「在来源位置前显示模块名与启动类名」→ Apply：已捕获条目**立即**变成 `[模块名#启动类名] [Xxx.java:行号]`（不立即变化 = 缓存键维度没生效）
3. 启动两个不同启动类的应用各打一条 SQL：两条前缀分别对应各自 `模块名#启动类名`
4. 打开 SQL 类型弹窗：出现「按启动类筛选」小节与两个启动类复选框；勾一个 → 只剩该应用条目；全部取消 → 恢复全部；tooltip 显示当前筛选
5. 控制台桥条目（未挂载进程/降级捕获）：无前缀；启动类筛选激活时被隐藏
6. 历史页打开同一历史文件：新条目同样带前缀（落盘/读回生效）；旧历史文件无前缀
7. 窄侧栏：前缀在最前、来源段可能被顺序截断为 `…`（已知取舍，见 §六）
8. 关掉开关 → 立即恢复

失败时要给：`idea.log` 中 `cn.song.mybatisplus.visualizer.log` 相关行（attach/会话创建处的身份登记日志），以及该条目的 `launchModuleName` / `launchMainClass`（历史 pd 载荷或预览窗可见）。

### 5.5 明确不验证 / 已知限制

- Gradle `bootRun` 等 external-system 启动：premain 不注入（既有范围闸门），身份走 S3 命令行主类；模块名在 PSI 反查失败时为 null → 只显示主类
- jar 方式启动（主类不在工程源码）：同上，模块 null
- 控制台桥 / 旧历史 / 旧 agent：无身份，不显示前缀（如实降级）
- 多模块同相对路径：不影响（模块名口径是启动模块，不解析来源文件）

## 六、风险与边界

| 风险 | 判断 | 处置 |
|---|---|---|
| 主类识别形态多（`AppMainV2` / `CommandLineWrapper` / `-jar` / `-m` / Gradle） | `AgentAttachTarget.classifyMain` 已覆盖并有权重测试，只是不返回主类 | 抽纯函数返回主类，沿用现有夹具补测；解析失败返回 null，不猜 |
| 反射读 `ExecutionEnvironment.getRunProfile()` 在平台版本间漂移 | 已有 `isModuleBasedLaunch` 同面先例，但那是布尔判定 | 全链 `runCatching` + `platformClassLoader`，fatal 透传；失败回落 S3 命令行 |
| PSI 反查模块违反线程协议 | `T-PCP-03` 硬断言（`assertReadAccessAllowed`） | 只在 attach 后台线程包 `ReadAction` 调用并缓存，渲染路径零 PSI |
| 会话身份表泄漏（pid 不复用/异常退出） | pid 表随会话清扫、`onRunEnded`、`shutdownAll` 清理；`sweepOffline` 同步清 | 与 `sessions` 同生命周期，测试断言回收 |
| premain 通道重连/暂停恢复丢身份 | 身份挂在 `PremainChannel` 上 | 恢复/重连复用同一 channel 对象，身份天然保留；补一例 |
| 头部行变宽，窄侧栏来源段被裁 | 顺序截断从左到右，新段在最前会挤掉后面的来源段 | 用户主动开启的显示项；默认关；§5.4 第 7 条明示取舍 |
| 设置切换不生效 | 缓存键漏维度（T-LogMethodName 已踩） | `HeaderStaticCacheKey` 加维 + 反向验证 1 |
| 历史文件读回丢前缀 | pd 行条件漏加 | `SqlLogAutoSaver` 条件同步 + 反向验证 5 |
| 同名主类筛选混淆 | 简单名相同 | 筛选键用 FQN；标签碰撞时退化为 `模块#简名` 或 FQN |

## 七、待用户拍板（附推荐与理由）

| # | 待拍板项 | 推荐 | 推荐理由 | 备选及影响 |
|---|---|---|---|---|
| D1 | 模块名口径：启动类所在模块 vs 来源文件所在模块 | **启动类所在模块**（运行配置选定模块，缺失时按主类 PSI 反查） | ① `模块名#启动类名` 与 `类名#方法名` 同形，是一个**单一来源的身份对**（这次启动是谁）；② 两条捕获路径都能直接拿到（premain 读运行配置模块、attach 走主类 PSI 反查一次并缓存）；③ 若取来源文件模块，需在渲染/筛选链上逐条解析文件→模块，多模块同相对路径还有多候选歧义（`SourcePathResolver.resolveVirtualFiles`，O-145 明确不拿枚举顺序冒充证据），歧义时只能留空，热路径成本高 | 「来源文件所在模块」：信息含义变成「这条 SQL 的代码在哪个模块」，与启动类不同源；采集链不变，但要另加解析+缓存+歧义处置，工作量和风险都上一个台阶 |
| D2 | 筛选维度：按启动类名 vs 按模块名 | **按启动类名**（FQN 为键、简名为标签，重名碰撞补模块名） | ① 启动类名是原始事实（premain `params.mainClass` / attach 命令行解析），模块名是派生值，Gradle `bootRun` 这类 external 配置根本没有 configurationModule、主类不在工程源码时也查不到；② 粒度到应用：同模块多启动类（demo 模块常见）模块名筛不开，启动类名可以；③ 纯字符串匹配，与 `filterByType` 同形、零 PSI，不增加刷新管线成本；④ 与显示段主键同源 | 「按模块名」：单应用工程只有一个模块名，筛选无增益；多应用时又可能撞模块；且数据可得性更差。后续真需要模块维度，可在同一弹窗按同一机制加第二段，不返工 |
| D3 | 只有一半信息时（有主类无模块 / 有模块无主类） | **如实显示已知那一半**（`[主类]` 或 `[模块]`） | 「宁可不显示，不显示错的」——已知的一半是事实，显示它不误导；模块名缺失是常见形态（jar 启动、Gradle 启动、主类不在工程源码），全不显示会让功能在那些场景直接消失 | 「两值不全就不显示」：更保守，但会吞掉主类这个最有价值的信息；若选它，只改 `launchIdentityLabel` 一个纯函数 |
| D4 | 前缀形态 | **带方括号 `[模块名#启动类名] `**，放在来源段之前 | 与既有 `[文件.java:行号]`、`[类名#方法名]` 同形，一眼能认出是元信息段；`来源前 → 来源 → 来源后方法名` 顺序自然，和现有头部行风格一致 | 「不带括号」：与同行的 `[文件.java:行号]`、`[目标库]` 混在一起分不清边界；改动只在 `formatLaunchIdentityFragment` 一个函数 |

D1–D4 互相独立，可逐项选；若全部按推荐，计划 §二/§四/§五 无需改动即可直接派活实施。

## 八、实施记录（2026-12-17）

- **集成分支**：`integration/T-LogLaunchIdentity`（工作树 `.worktrees/integration-log-launch-identity`），基于 master `69de12159`；计划提交 `ff6d0287c`，底座提交 `bcab8c1c2`（`LogSqlEntry` 两字段 + `LaunchIdentity.kt` 纯函数 + 双语文案键）。
- **三条车道并行**（各自工作树/分支，基线 `bcab8c1c2`）：
  | 车道 | 分支 | 提交 | 内容 |
  |---|---|---|---|
  | 采集+落盘 | `lane/log-launch-identity-collect` | `82d5725fb` | premain/processStarted/命令行三条身份来源 + `LaunchIdentityResolver`（PSI 反查模块，ReadAction）+ 会话绑定 + `toEntry(event, identity)` + `lm`/`lc` 落盘读回 + pd 条件 |
  | 显示+设置 | `lane/log-launch-identity-display` | `0817604e6` | `formatLaunchIdentityFragment` + `headerSourceFragments`/`metadata` 顺序 + `HeaderStaticCacheKey.launchIdentityInSource` + State/复选框/三处接线/搜索索引/架构文档 |
  | 筛选 | `lane/log-launch-identity-filter` | `66a386f99` | `filterByLaunchClass` + 类型弹窗「按启动类筛选」小节 + 刷新管线接入 + tooltip |
- **车道自报定向读数（各车道独立跑）**：
  - collect：LaunchIdentityTest 10/0/0/0、LaunchIdentityResolverTest 9/0/0/0、LaunchIdentitySessionBindingTest 2/0/0/0、AgentEventAdapterTest 22、SqlLogParamCodecTest 18、SqlLogAutoSaverTest 29、SqlLogFileReaderTest 32；存量 agent 回归 11 类全绿；探针 4/5 各「摘除红、还原绿」。
  - display：LogLaunchIdentityFragmentTest 7/0/0/0、HeaderFragmentCacheTest 6、HistoryCellRendererTest 31、PluginSettingsPersistenceTest 21、SqlEntryPresentationTest 12、SettingsPanelSearchableGuardTest 4、SettingsRealityGuardTest 4；探针 1/3/6 各「摘除红、还原绿」。
  - filter：LogLaunchClassFilterTest 10/0/0/0、SqlLogPanelFilterTest 36、SqlLogPanelTypePopupToggleTest 6、SqlLogPanelSortAndSlowQueryTest 13；探针 2「摘除红、还原绿」。
- **合流**：`f9822081b`（collect）→ `7fb724bb9`（display）→ `fbde1b343`（filter），`--no-ff` 无冲突（三条车道写集互斥，共享文件由底座提交先行锁定）。
- **集成态门禁（合流后重跑，主控）**：见 §8.1 读数回填。
- **未做**：真机验收（§5.4，待用户多模块工程 + 增强捕获实测）；本分支未合 master（用户指示「不要合并到主分支」）。

### 8.1 集成态门禁读数

（合流后由主控在集成分支重跑；本地读数为定向 + testFast，全量 testShards/verifyGate 走 `build-plugin.yml` mode=gate，见 §8.2）

- 定向（合并态，主控在 `fbde1b343` 上重跑）：**28 类 / 372 例 / 0 失败 / 0 错误 / 0 skip**，BUILD SUCCESSFUL 6m27s（含 LaunchIdentity*、AgentEventAdapter/AttachTarget/Manager 回归、SqlLogParamCodec/AutoSaver/FileReader、LogLaunchIdentityFragment/HeaderFragmentCache/HistoryCellRenderer/SqlEntryPresentation、LogLaunchClassFilter/SqlLogPanel*、PluginSettingsPersistence、SettingsPanelSearchableGuard/SettingsRealityGuard、GuardSelfTestCoverageMetaGuard/BundleParityGuard/TestClassVisibilityGuard）。
- `testFast`（合并态）：**538 类 / 6041 例 / 0 失败 / 0 错误 / 8 skip**，BUILD SUCCESSFUL 8m10s。
- CI `mode=gate`（run `50021763803`，head `5151716e7`）：**conclusion=success**，16 个执行 job 全绿（agenttest / test (1)–(5) / test (fast) / build / verifyplugin / verify×3 / marketplace×3 / gate；registry、publish 按 mode 跳过）。

### 8.2 已知边界与遗留

- 控制台桥 / 旧历史 / 旧 agent / 未挂载进程无启动身份：不显示前缀，筛选激活时被滤掉（如实降级）。
- Gradle `bootRun` / jar 启动主类不在工程源码时模块名为 null、只保留主类（按 §2.2 S3 口径）。
- 筛选 tooltip 的前缀借用文案键 `log.filter.launchClass`（「按启动类筛选」），非字面「启动类」——避免主源码硬编码中文触发 i18n 守卫；如需字面文案另加 bundle 键。

### 8.3 真机沙盒验收读数（2026-12-17 18:26–20:34，主控执行）

- **环境**：IU-2024.3.7.1 沙盒 `build/MPSV-ACCEPT-LOGLAUNCH`（`runIde -PgifRobotServer=true`，autoReload=false），在役插件 `mybatis-plus-sql-visualizer-2026.12.17-beta.1.jar`（集成分支 head `3b10b661a`；`javap -p` 核到 `formatLaunchIdentityFragment` 与 `State.showLaunchIdentityInLogList` 在役）；窗口 `SW_MAXIMIZE` 全屏（rect `-8,-8,1936,1048`）。
- **demo**：`mybatis-plus-sql-visualizer-demo`（master `f98a51f7`）+ 本地 MySQL 3306（`mp_demo`/`mpj_demo` 均在）；同时运行 `MybatisPlusDemoApplication`（8081）与 `MybatisPlusJoinDemoApplication`（8082），增强捕获 attach 2 个 pid（59308 / 14480），状态栏「已收事件 300+ 条」。
- **逐项读数**（证据帧在 `build/MPSV-ACCEPT-LOGLAUNCH-shots/`，gitignored）：
  | # | 判据 | 结果 | 证据 |
  |---|---|---|---|
  | 1 | 开关默认关：来源位置前无新段 | **PASS**：`#1 [18:56:44] 2ms [MySQL] [SchedulerDemoTask.java:40]` | `32-zoom-defaultoff.png` |
  | 2 | 勾选 + Apply/OK 后已捕获条目**立即**出现前缀 | **PASS**：`#12 [19:06:59] 0ms [MySQL] … [mybatis-plus-demo#MybatisPlusDemoApplication] [SchedulerDemoTask.java:40]`；`showLaunchIdentityInLogList=true` 落盘沙盒 `config/options/mp-sql-visualizer.xml` | `40-applied.png`、`47-zoom.png`、`50-resized.png` |
  | 3 | 两个不同启动类各自前缀 | **PASS**：`[mybatis-plus-demo#MybatisPlusDemoApplication]` 与 `[mybatis-plus-join-demo#MybatisPlusJoinDemoApplication] [DeviceInfoServiceImpl.java:52]` 并存 | `52-app2-sql.png` |
  | 4 | 类型弹窗「按启动类筛选」小节 + 两个选项 + 勾选/取消 + tooltip | **PASS**：小节与 2 个复选框；只勾 Join → 仅 Join 条目；取消 → 全部；只勾 Demo → 仅 Demo 条目；tooltip `SQL 类型: 全部 · 按启动类筛选: MybatisPlusDemoApplication` | `53/54/59/60/61` |
  | 5 | 无身份条目无前缀、筛选激活被隐藏 | **部分 PASS**：旧历史（身份 null）条目无前缀已验证（`63/64`）；**控制台桥 live 条目未单独取证**——关增强后控制台副本与已有 agent 条目同指纹，被去重并入且有身份条目保留 `lm/lc`，未产生独立无身份条目（去重开+同 SQL 的固有形态） | `63/64` |
  | 6 | 历史页新旧口径 | **PASS**：新文件 `sql-history-2026-12-17.sql` 的 pd 载荷 `lm=mybatis-plus-demo`、`lc=cn.song.mybatisplusdemo.MybatisPlusDemoApplication`（3 条）；历史页展开显示前缀；12-16 旧文件条目无前缀 | pd 解码读数 + `77-zoom-new.png`、`63/64` |
  | 7 | 窄面板顺序截断 | **PASS**：窄面板下前缀保留、来源段被截为 `[mybatis-p…`（顺序截断符合 §六 取舍） | `46-zoom-prefix.png`、`47-zoom.png` |
  | 8 | 关开关立即还原 | **PASS**：取消勾选 + OK 后条目立即回 `… 同结构 44 条 [SchedulerDemoTask.java:40]`（无前缀） | `82-zoom-off.png`、`93-final-zoom.png` |
- **观察项（非本次引入）**：设置页搜索框对中文短词「启动类」「模块名」返回 Nothing to show（沿用既有设置搜索分词表现，不影响功能，未改）。
- **清理**：沙盒正常退出（`runIde` BUILD SUCCESSFUL，1h48m），两个应用 JVM 已终止、8081/8082 端口释放；未改仓库源码，工作树干净。

### 8.4 验收后优化（2026-12-17 22:0x–22:3x，用户反馈两项）

- **用户反馈**：①筛选弹窗太宽（最后一句提示撑的）；②启动类选项要 IDE 原生类样式（蓝色图标），原样式太丑。
- **改动**（`lane/filter-popup-polish` → 集成分支 `6b70665b1`/`4181368cf`）：提示句改固定宽 HTML 标签并按中文标点显式断行（`；`、`（` 前换行，宽 220px 随字体缩放），文案原样保留；启动类选项行改为与 CRUD 色块行同构的「前置 `AllIcons.Nodes.Class` 图标标签 + 复选框」——首版直接给 `JCheckBox` 设 `icon` 被 L&F 复选框 UI 覆盖（真机实证看不到图标），改独立标签后生效；`isSelected` 显式赋值（首版换构造器丢掉勾选态，被 `LogLaunchClassFilterTest` 的「已选值应显示为勾选态」抓到）。
- **真机读数**：弹窗宽度由半屏收窄到约 260px，提示分 3 行完整显示；两个启动类选项前出现蓝色 C 类图标；点选 `MybatisPlusDemoApplication` 后列表只留该应用条目（`127-zoom.png`、`128-filtered-demo.png`）；定向 10+6 例全绿。
