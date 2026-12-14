# T-FramePrefixDisplay：帧过滤前缀配置后，SQL 日志的「来源位置 / 类名#方法名」仍停在框架帧，而跳转能落到业务代码

- **立项日**：2026-12-14 12:00（Asia/Shanghai）
- **基线**：master `8887fdb69`
- **分支**：`lane/feedback-20261214-plans`（本册只立项，未实施）
- **来源**：站内需求池 **FR-0053**（体验优化，提交人 `javalover123`，IDE 2026.2，插件 v2026.12.11，提交时间 2026-12-14 10:12 Asia/Shanghai）
- **编号提示**：仓库内 `docs/开发计划/20261211-2250-T-MultiValueUiPolish-…md` 曾把 **FR-0053 / D333** 用作「多值输入 UI」的内部编号，与站内本条 FR-0053 **撞号**。回帖、CHANGELOG、后续册子一律以「站内 FR-0053」或 **T-FramePrefixDisplay** 指代本条，勿再用 FR-0053 当内部任务号。

## 一、用户原话与截图取证

> 配置 源码捕获帧过滤前缀 以后，SQL 日志 显示的 类名#方法名 还是显示公共包。没有显示 业务代码，跳转到Java 是正常的。
> 另外，SQL Log 配置页面，源码捕获帧过滤前缀 显示不全

两张附件已下载逐像素核对（`/api/v1/feedback/files/…`，443×131 / 875×192）：

| 图 | 尺寸 | 实际内容 | 结论 |
|---|---|---|---|
| `图片 2026-12-14 101002.png` | 443×131 | 设置页一行：`调用栈快照帧数（12~64）：24`、`已挂载 pid=25244；已开启，等待…`，下方红框圈出 **`源码捕获帧过滤前缀（一行一…`** | 「显示不全」= **标签文本被省略号截断**（不是文本框内容滚不动，也不是输入框塌陷） |
| `图片 2026-12-14 100357.png` | 875×192 | SQL 日志条目：`#1 [09:54:04] 298ms [MySQL] ×4` + **`[SqlPrintInterceptor.java:196]`** + **`[SqlPrintInterceptor$StatementHandler#invoke]`**，SQL = `SELECT 1 FROM DUAL;` | 来源段与方法段**都**落在同一个框架类；`SELECT 1 FROM DUAL` 是框架健康检查 ⇒ 命中面是「框架内部执行的 SQL」 |

**这张图把子智能体的一处推测纠正了**：它曾判断「大概率是控制台桥通道，显示的是 `MappedStatement.getId()`，帧前缀设计上改不了」。截图否掉了这个分支 —— 桥通道产出的是 `com.corp.common.mapper.XxxMapper.selectById` 形态，**绝不会**是 `SqlPrintInterceptor$StatementHandler#invoke`（带 `$` 内部类的栈帧方法键）。这是 **agent 增强捕获通道**，`mapperStatement` 就是 `StackLocator.simpleMethodKey(primary[2]#primary[3])`，与 `sourceFile` **同一帧**。

## 二、现状取证（全部带 file:line，静态追踪实测）

### 2.1 显示链：零帧选择，只读冻结字段

```
entry.mapperStatement / entry.sourceFile   ← 捕获时刻冻结
  └─ formatSourceFragment()        LogEntryRendering.kt:336-345   只读 sourceFile/sourceLine，无候选回退
  └─ formatMethodFragment()        LogEntryRendering.kt:389-393   门控 showMethodInLogList（默认关）
       └─ mapperStatementLabel()   LogEntryRendering.kt:363-385   纯字符串切片，无 PSI
       └─ 唯一出口 headerSourceFragments()  SqlEntryPresentation.kt:140
            └─ RailCellRendererBase.kt:285   日志页与历史页共用
```

`entry.sourceCandidates` 在 `src/main` 里**没有任何渲染消费点**（除跳转解析、选帧弹层、落盘编解码）——grep 实测。

### 2.2 跳转链：两级选择

```kotlin
// EntryJumpResolver.kt:42-57
val vf = SourcePathResolver.resolveVirtualFile(project, entry.sourceFile)
if (vf != null) return JumpTarget.Precise(vf, maxOf(0, entry.sourceLine - 1))
return resolveCandidates(project, entry) ?: JumpTarget.NotFound(...)   // 候选栈序取首个工程内可解析的
```

**这就是「显示公共包、跳转正常」的机制**：截图里主位置是 `SqlPrintInterceptor.java:196`（JAR 内的框架类，工程 VFS 解析不到）⇒ 跳转自动回退到候选里的业务帧；显示链没有回退，永远停在主位置。

### 2.3 帧过滤前缀：IDE 侧零消费，只在 agent 取帧那一刻生效

| 消费点 | 性质 |
|---|---|
| `PluginSettings.kt:823` | State 字段声明 |
| `PluginSettingsPanel.kt` 多处 + `PluginSettingsFolderConfigurable.kt:666` + `SourceFramePrefixesValidator.kt:46-48` | 设置页读写 / 搜索索引 / 校验 |
| **`AgentSessionSupport.kt:638-642`** | **唯一生产消费**：拼进 CONFIG 热下发 agent |

下发后 agent 侧：`SenderLoop.java:619` → `StackLocator.setExtraSkipPrefixes` → `isFrameworkFrame`（`startsWith` 命中）→ **把该帧从 pool 剔除**。取完写进 `mapperStatement` / `sourceFile` 就固化。

### 2.4 一个尚未解释的疑点（必须先验，别急着改渲染）

截图里主位置**仍是框架帧**，说明 `SqlPrintInterceptor` 那一帧没被剔除。两种可能，处置完全不同：

- **H1 下发没到**：CONFIG 未生效或 `skipPrefixes=N` 为 0（`AgentSessionSupport.kt:604-606` 会打 `CONFIG 已生效 … skipPrefixes=N`）⇒ 是运维/链路问题，不是渲染缺陷；
- **H2 前缀没匹配**：用户登记的前缀与 `SqlPrintInterceptor` 实际包名不一致（大小写、末尾点、内部类 `$` 形态都可能踩）⇒ 文案/校验问题；
- **H3 剔除只作用于候选、不作用于主帧**：需实测确认 `StackLocator` 的 primary 与 candidates 是否同一 pool。

## 二·五、沙盒实测读数（2026-12-14 12:20–12:55，已跑，非推断）

**环境**：沙盒 `build/MPSV-FR53`（IU-2024.3.7.1）+ 本仓 `runIde`，demo ＝ `mybatis-plus-sql-visualizer-demo/selfdev-framework-demo`（Spring Boot 2.6.3 / JDK 1.8 / MySQL `selfdev_demo`）。应用**从沙盒 IDE 的 Run 配置启动**（premain 注入通道，非 attach）。

**demo 缺的示例已补**（见 §二·五·0），H 组两个端点：

| # | 端点 | 形态 |
|---|---|---|
| 35 | `GET /selfdev/health/framework-probe` | 框架自己的单线程池跑 `SELECT 1 FROM DUAL`，**栈上无业务帧** |
| 36 | `GET /selfdev/health/framework-probe-sync` | 对照：同一 SQL 在请求线程上跑，栈上保留业务帧 |

实现：`com/corp/engine/SqlPrintInterceptor.java`（框架内发起 SQL，执行点是**内部类** `SqlPrintInterceptor$StatementHandler#invoke`，与现场截图的类名形态逐字对齐），装配在 `EngineConfiguration` 里，README 增 H 组表 + 冒烟脚本加 2 条（37 项）。

### 读数

| 步骤 | 设置 | 读数 | 结论 |
|---|---|---|---|
| 1 | 登记 `com.corp.engine.` + `com.corp.meta.` | IDE 日志 `CONFIG 已生效（pid=30824, ACK#1）：disabled=false, desensitize=false, **skipPrefixes=2**, bizJarPrefixes=0` | **H1 排除**：前缀确实下发了 |
| 2 | 同上，触发 36（请求线程） | `#7 [12:49:55] 11ms [MySQL] ×1 [SelfDevFrameworkController.java:380]` | 前缀生效：`com.corp.engine` 帧被剔，主位置上顶到业务调用行 |
| 3 | 同上，触发 35（框架线程） | `#9 [12:49:55] 11ms [MySQL] ×1` —— **来源段整个消失**（无 `[文件:行]`） | **新发现 F3**：前缀把框架帧剔空后，没有业务帧可上顶 ⇒ `sourceFile=null` ⇒ 列表里这条 SQL **完全没有来源**，且**没有任何提示** |
| 4 | 清空前缀（ACK#3 `skipPrefixes=0`），再触发 35 | `#10 [12:52:07] 1ms [MySQL] ×1 同结构 3 条 **[SqlPrintInterceptor.java:84]**` | **现场形态复现**：不登记前缀时，框架线程的 SQL 显示框架帧 —— 与用户截图 `[SqlPrintInterceptor.java:196]` 同形 |
| 5 | 对照组 8 | `#8 [12:50:03] 7ms [SourceCaptureStyleServiceImpl.java:73]` | 业务链路正常 |

**由此定案**：

- **H2 成立方向**：用户的现场（显示框架帧）意味着他登记的前缀**没有覆盖** `SqlPrintInterceptor` 所在包；一旦覆盖，行为不是「仍显示框架帧」，而是**来源段消失**（读数 3）。
- **F1 仍是真缺陷**，且触发条件收窄为：主位置是**工程内解析不到的**框架帧（框架在 JAR / 依赖里）⇒ 显示停在主位置、跳转按候选回退 ⇒ 「日志说框架、点击进业务」。demo 的 `com.corp.engine` 在源码树里，所以本机这一档只复现了「显示框架帧」，跳转同源、无法复现分叉；分叉机制由 `EntryJumpResolver.kt:42-57` 定死，E 组 JAR 态语料（29/30/31）已文档化同一现象。
- **F3 新增（本次实测发现，比 F1 更值得先修）**：前缀生效 + 无业务帧 ⇒ **来源段静默消失**。用户会以为「这条 SQL 没抓到来源」，实际是被前缀剔空了。建议修法：前缀剔空时回退到**剔除前的原始主位置**并加可见标记（如 `[SqlPrintInterceptor.java:84] ⚠框架帧（已按前缀过滤）`），而不是留空。

## 三、结论（三条，写集不相交）

- **F1（真缺陷，截图定案）**：显示链与跳转链**帧选择不同源** —— 同一条 entry，显示永远停在捕获期主位置，跳转可以回退到候选。用户看到的就是「日志说框架、点击进业务」。
- **F2（真缺陷，截图定案）**：「源码捕获帧过滤前缀」**标签被截断**（`源码捕获帧过滤前缀（一行一…`），用户看不到完整标签，也不知道单位是「一行一个」。子智能体另发现同一控件**没有滚动容器**（`PluginSettingsPanel.kt` 内 `JBScrollPane` 命中 0，可见区恒 5 行）——这是次要问题，需真机确认是否也构成「显示不全」。
- **F3（真缺陷，沙盒实测新发现，见 §二·五 读数 3）**：前缀生效但栈上没有业务帧时（框架自己发起的 SQL），`sourceFile` 被剔成 null ⇒ 列表里这条 SQL **完全没有来源段**，零提示。用户会读成「没抓到来源」，实际是被自己的前缀剔空了。

## 四、方案

### F0（前置，半天内可出读数）
按 §2.4 三假设取证：让用户提供 IDE 日志里 `CONFIG 已生效` 那一行（看 `skipPrefixes=N`），并核对登记的前缀文本与 `SqlPrintInterceptor` 实际包名。**若 H1 成立，F1 仍要修**（不同源是独立缺陷），但严重度下调、且要先解决下发。

### F1 主修（推荐）：把「换帧」从渲染期挪到入库期
在 `AgentEventAdapter.toEntry` 之后、`SqlLogEntryBuffer.addEntry` 之前（已有后台线程 + `ReadAction` 语境）跑一次 `EntryJumpResolver.resolveCandidates`：

- 命中 ⇒ 用候选帧覆盖 `sourceFile` / `sourceLine`，同时用 `candidateClasses[i]` 覆盖 `mapperStatement`（候选类名已随事件到达，`LogSqlModels.kt:132`，不需要额外 PSI）；
- 之后显示链与跳转链**天然同源**，渲染期零改动、零 VFS 解析。

**禁止**在 `formatSourceFragment` 里做 VFS 解析：它在渲染热路径（`RailCellRendererBase.kt:285`，每次首绘/设置变更重算），`SourcePathResolver.resolveVirtualFile` 入口有 `assertReadAccessAllowed()` 且是 O(模块数) 查找。

### F1 备选（保守档，零行为变更）
显示链在有 `sourceCandidates` 且主位置不可解析时，来源段追加一个可点击标记「跳转将落到 <候选>」，或方法段后加 `⚠`。不改显示内容，只补可解释性 —— 成本低，但「两套数据源」还在。

### F3 修法（建议排在最前，收益最大成本最低）
前缀剔空时**不要留空**：在 `StackLocator` 里保留「剔除前的原始主位置」，作为 `sourceFile/sourceLine` 的兜底，并给条目加一个可见标记（如来源段后缀 `⚠框架帧（已按前缀过滤）`）。判据：

- 前缀覆盖该包 + 栈上无业务帧 ⇒ 仍显示框架帧位置 + 标记（现状：来源段消失）；
- 前缀覆盖 + 有业务帧 ⇒ 行为与现状一致（业务帧，无标记）。

写集：`StackLocator.java`（agent 侧兜底）+ `LogEntryRendering.kt:336`（标记渲染）+ 事件协议若需新增字段则两侧同步（`AgentProtocol` 与 `AgentArgs` 的字段名一致性有既有守卫）。

### F2 修法
1. 标签不截断：`PluginSettingsPanel.kt:472-495` 的 label 固定 206px 宽（`BorderLayout.WEST`），改两行标签或缩短文案（如「帧过滤前缀（一行一个）」），并同步中英 bundle（`settings.sourceFrameSkipPrefixes`）；
2. 顺带确认输入框可达性：两框各包 `JBScrollPane`（`horizontal=NEVER`，`vertical=AS_NEEDED`）；
3. **守卫补判据**（本次真正的教训）：`FrameSkipPrefixesFieldVisibilityTest` 只断言「在组件树 + 高度不塌」，一条「内容可达 / 标签完整」都没断言。补：① label 实际渲染宽度 ≥ 文本 preferred 宽度（或断言不含省略号）；② 灌 20 行前缀后末行 `modelToView` 落在可视矩形内或存在可用纵向滚动条；③ `areas.first()` 换成按 `emptyText`/标签配对定位，别依赖遍历顺序。

## 五、待拍板

| # | 决策点 | 建议 |
|---|---|---|
| D1 | F1 走主修（入库期换帧）还是保守档（只加标记） | 主修。两套数据源迟早再出同类误报，且主修改动集中在一个入口 |
| D2 | F2 是否并入本册同车道 | 并入（同属本反馈），但**单独提交**，便于回滚 |
| D3 | 是否顺带补「桥通道的 `类名#方法名` 是 mapper id、不受前缀影响」的文案边界 | 补，一行 tip；截图已排除本条，但同类误判会再来 |
| D5 | F3 是否单独立项（它不依赖 F1 的入库期改造，可独立发版） | 建议并入本册但**单独提交**，且排在 F1 之前 |
| D4 | 严重度 | F1 **3 中**（纯展示误导，不丢数据；但用户会反复怀疑配置没生效）；F2 **3 中**（真实可用性缺陷，且会放大 F1 的误判）；F3 **3 中**（静默丢来源，用户无法自查） |

## 六、验收口径

- **E1**：构造「主位置不可解析 + 候选含业务帧」的 entry，断言列表来源段与方法段**都**是业务帧（修前红、修后绿）。
- **E2**：主位置可解析时，行为与现状**逐字节一致**（防过度回退）。
- **E3**：F2 守卫三项新判据（标签完整 / 内容可达 / 定位不依赖遍历顺序）。
- **反向探针**：① 把入库期换帧摘掉 ⇒ E1 恰红；② 把 label 宽度还原 ⇒ 标签判据恰红。
- **真机**：沙盒里用 agent 捕获 + 登记前缀跑一条框架内部 SQL（`SELECT 1 FROM DUAL` 同形态），断言列表显示业务帧、跳转落点与显示一致。

## 七、影响面（既有测试类）

`log/LogMethodNameFragmentTest`、`log/SqlEntryPresentationTest`、`log/HeaderFragmentCacheTest`、`log/HistoryCellRendererTest`、`log/EntryJumpResolverTest`、`log/agent/AgentEventAdapterTest`、`log/CrossChannelDedupeTest`、`config/FrameSkipPrefixesFieldVisibilityTest`、`config/SettingsPanelSearchableGuardTest`、`config/StorageRowLayoutTest`、`config/PluginSettingsPersistenceTest`。

> 新增文件名含 `Guard` 或以 `SourceScanTest` 结尾的测试类，必须与测试文件**同一提交**登记进 `GuardSelfTestCoverageMetaGuardTest` 的 `GUARD_CLASSES`（L172）。

## 八、不在范围

- 控制台桥通道 `mapperStatement` 的语义（那是 mapper id，不是栈帧）；
- 选帧弹层的 UI；
- 帧前缀的 agent 侧算法（`StackLocator`），除 H3 需实测确认外不改；
- 跳转链本身的候选排序策略。

## 九、实施记录（lane `lane/fr53-frame-prefix`，2026-12-14）

| 券 | 状态 | 提交 | 落点 |
|---|---|---|---|
| **F3** | **已实施** | `f16bb367f` | `StackLocator#locatePrefilteredFallback`（pool 剔空时回退「剔除前原始主位置」）+ `Frame#prefixFallback` + 协议键 `ff` + `LogSqlEntry#sourceFrameFallback` + `formatSourceFragment` 后缀 + pd 载荷 `fb` 键回环 |
| **F2** | **已实施** | `271ac3d1d` | 标签列宽 +24px 余量（下限 200px）+ 全文 tooltip；两框各包 `JBScrollPane`（保底高落在滚动容器上）；守卫补三条实测判据 |
| **F1** | **未实施**（本轮登记） | — | 见下 |

### F3 关键定案（与 §四 建议的一处偏离，须记录）

§四 建议「前缀剔空时回退原始主位置」，实施时把「原始」精确化为**未登记前缀时的 L1 口径**：在
「只被用户登记前缀剔掉」的帧里按 `isSelectableBusinessFrame` 取首个（目录来源优先于 JAR），未命中才
退池内首帧——不是简单取栈序第一帧（框架自带 JAR 内核帧时，取它会指进 JAR）。内置前缀剔掉的帧
**不回退**（JDK/库/驱动帧，显示即噪音且无法跳转）。回退**不写判定缓存**（T-SourceJumpFunnel P0-3
冻结形态）。标记位走**协议键**而不是 IDE 侧用「源文件包名 ∩ 当前前缀表」反推：反推是第二套数据源，
用户改前缀后历史条目标记会翻转、业务代码落在宽包（如 `com.alibaba.`）时会误标。

### F1 阻塞点（如实登记，未做即未做）

- **不是**「拿不到 Project」：入库点 `AgentSessionSupport.kt:579` 处 `project` 在作用域内
  （`sqlLogManagerIfCreated(project)` 同一行就在用）。§四 设想的保守档前提因此不成立。
- **真阻塞在并发与成本**：入库发生在 agent 监听线程（非 EDT），`SourcePathResolver.resolveVirtualFile`
  需 read action（含多源根容错扫描），逐事件付费；且 `EntryJumpResolver` 的候选序解析当前在跳转点击时
  才跑（低频），前移到入库点即变成每事件都跑（高频）。要做必须先定案「解析成本如何摊销」
  （按 `sourceFile` 指纹做负缓存？按候选集哈希缓存？）与「监听线程起 read action 的取消/阻塞口径」，
  这两条都是设计定案而非改几行——本轮未动，避免在验证不充分的情况下改高频路径。
- 现状风险仍在（F1 本体未修）：主位置解析不到时，**显示**停在框架帧、**跳转**按候选回退到业务帧，
  即用户报障的「日志说框架、点击进业务」。F3 只覆盖「前缀剔空」这一支，F1 的另一支（框架在 JAR、
  前缀未覆盖）仍需本券。

## 十、实施记录（2026-12-14 14:05，集成分支 `lane/feedback-20261214-integration`）

**车道**：`lane/fr53-frame-prefix`（基线 `340a83ff1`），三提交 `--no-ff` 合入，零冲突。

| 提交 | 内容 | 读数 |
|---|---|---|
| `f16bb367f` | **F3**：`StackLocator` 池空改走 `locatePrefilteredFallback`（只认**用户前缀**剔掉的帧；主位置口径＝未登记前缀时的 L1，目录优先于 JAR；排除无调试信息与 `<generated>` 帧；该路径不写判定缓存），新 `via=PREFIX_FALLBACK` + `Frame#prefixFallback`；协议 `SqlEvent#frameFallback` ↔ JSON `ff`（仅 true 时写）；IDE 来源段追加 `⚠框架帧（已按前缀过滤）`，pd 载荷 `fb` 键落盘回环 | 修前 `StackLocatorPrefixedFallbackTest` 3/7 红 → 修后 7/7 绿；摘 agent 回退 3 红、摘 IDE 标记 1 红 |
| `271ac3d1d` | **F2**：实测取数（skip 标签 need 183/分配 185，biz 185/185 ⇒ 零余量）后，标签列宽＝max(自然宽)+24 且挂全文 tooltip；两框改包 `JBScrollPane`（保底高移到滚动容器）；守卫改「标签分配宽 ≥ 文本宽+24 / 灌 20 行末行落在视口内（取 view 恰为本框的 scroll）/ 按字段身份定位」 | 修后 6/6 + `StorageRowLayoutTest` 3/3 + `SettingsPanelSearchableGuardTest` 4/4 + `PluginSettingsPanel*` 34/34；摘修复 2/6 红（余量 2px<24、max=100==可见 100） |
| `fbce8b1e8` | 计划册回填（F3/F2 读数 + F1 阻塞点） | — |

**F1 未实施（阻塞点如实登记见 §九）**：不是拿不到 `project`（`AgentSessionSupport.kt:579` 作用域内就有），而是「入库期逐事件 VFS 解析的成本摊销」与「监听线程起 read action 的取消/阻塞口径」两条需设计定案。**F1 本体风险仍在**：框架在 JAR、前缀未覆盖时，显示停框架帧、跳转按候选落业务帧——F3 只覆盖「前缀剔空」这一支。

**合流后主控复验**（我在集成分支上跑，不采信子代理读数）：IDE 侧 11 类 **110 例 0 失败 0 错误 0 跳过**（含 `SourceFrameFallbackMarkTest` 8、`FrameSkipPrefixesFieldVisibilityTest` 6、`GuardSelfTestCoverageMetaGuardTest` 8）；agent 子项目 **60 类 343 例 0 失败 1 跳过**。CHANGELOG 长度检查：98 条 0 超限。

**机械坑（新）**：`sub-projects/sql-visualizer-agent` 的 `test` 任务配了 `setFailOnNoMatchingTests(false)` —— 用包通配（`...agent.util.*`）过滤时若匹配不到会**静默 BUILD SUCCESSFUL 且零 XML**，看起来全绿。必须按**具体类名**过滤并核对 `build/test-results/test/TEST-*.xml` 是否真的生成；或用 `--rerun-tasks` 跑全量。

## 十一、F1 移交（2026-12-14 15:17）

F1 独立核实结论（探针 `.local/research/f1-20261214/`，6 例全绿）：**风险真实存在**，且**本册 F3 只修一半**——`locatePrefilteredFallback` 在剔除帧里找不到业务帧时 `primaryAt = 0`，允许回退到 JAR 帧 ⇒ (c2)「前缀覆盖 + 框架在 JAR」仍分叉，只是把静默换成了显式矛盾。

因 F3/F2 已收口，F1 及其收尾**移交新册** [T-SourceFrameAlignment](20261214-1517-T-SourceFrameAlignment-显示与跳转同源对齐-开发计划.md) 实施（含实测成本读数与四处改动面）。本册 §九 的 F1 阻塞点分析保留作历史记录，实施以新册为准。
