# T-GiantFileBudgetDevRed — dev 侧巨文件预算守卫当前已红两件 — 开发计划

- 立项时间：2026-11-27 10:07
- 触发：2026-11-27 盘点「哪些分支适合今天合 master」时，主控用 `git merge-tree` 造合流树逐件量行数，
  发现 `GiantFileBudgetTest` 在 **dev 支 tip 上当前就是红的**——不是「合流后会红」，是**现在就已经红**，
  且第 78 版盘点册与 dev 侧各册均无此笔记账。
- 归属：分支 `dev`（`2d695a979`，2026-11-22），测试面守卫 + 两件超线源文件
- 编号声明：**本册新占 D262**。主控逐号 grep 实测：`D262` / `D263` 全 docs 零正文占用（仅 `20261126-1730`
  竞品第四十五轮册 L7 的「下一全新 D262 / V249 / O-166」指针）。上一全新号指针即本条，故占用 D262。
  下一全新 **D263 / V250 / O-167**。
- 性质：**技术债清偿立项**。本文只写实测读数与方案。
- **状态：实施完成（2026-11-30 11:15）**——后台子代理 2026-11-27 11:00~11:33 在 dev 工作树完成，主控 11-30 验收全绿。原并行登记
  `name=T-GiantFileBudgetDevRed-D262 sandbox=MPSV-D262` 已可注销（见 §七）。

---

## 一、现象与证据（主控亲测，2026-11-27 09:5x~10:0x）

### 1.1 当前读数

守卫 `src/test/kotlin/cn/song/mybatisplus/visualizer/convention/GiantFileBudgetTest.kt`
（dev 侧 blob `0ce74f37`，最后一次修改 `ce8fbd03b` 2026-11-17）。

| 文件（相对 `src/main/kotlin/cn/song/mybatisplus/visualizer/`） | 上限 | dev tip 实测 | 判定 |
|---|---|---|---|
| `log/SqlLogPanel.kt` | 2000 | **2232** | **❌ 红 +232** |
| `log/agent/AgentManager.kt` | 1790 | **1858** | **❌ 红 +68** |
| `config/PluginSettingsPanel.kt` | 1960 | 1929 | ✅ 绿（余 31） |
| `ui/SqlPreviewService.kt` | 2080 | 2057 | ✅ 绿（余 23） |
| `ui/SqlPreviewPanelExecution.kt` | 2210 | 2153 | ✅ 绿（余 57） |
| `execute/DataSourceSelector.kt` | 2300 | 2268 | ✅ 绿（余 32） |
| `execute/DataSourceSelectorResults.kt` | 2290 | 2261 | ✅ 绿（余 29） |
| `log/SqlToJavaPanel.kt` | 1927 | 1899 | ✅ 绿（余 28） |
| `ui/SqlPreviewPanelParamPanel.kt` | 2960 | 2922 | ✅ 绿（余 38） |
| `log/HistorySqlLogPanel.kt` | 1619 | 1573 | ✅ 绿（余 46） |

**结论：dev 侧红 2 件**（SqlLogPanel、AgentManager）。

> **口径纠偏（重要）**：先前口头判断曾提「合流后 4 件红」，其中 `PluginSettingsPanel`（合并态 1995）
> 与 `SqlPreviewService`（合并态 2093）**只在合流树才超线**，dev 支自身是绿的。本册以 dev 支自身读数
> 为立项依据（2 件）；合流面 4 件的处置另立前提，见 §五。

### 1.2 根因（已证，非推断）

`2d695a979`（`merge: D241 对齐轮 master 并入 dev（2026-11-22）`）把 master 侧两件文件的增量带进 dev：

```
git show --stat 2d695a979 -- .../log/SqlLogPanel.kt     → 272 ++++++++++++++++++++-
git show --stat 2d695a979 -- .../log/agent/AgentManager.kt →  85 ++++++-
                     2 files changed, 341 insertions(+), 16 deletions(-)
```

而**同一个 commit 未同步预算表**：

```
git show --stat 2d695a979 -- .../convention/GiantFileBudgetTest.kt  → （空输出）
```

即「被守卫判定的文件变大了，守卫的门槛没动」——守卫从 11-22 那一刻起进入红态，此后 dev 支再无提交
触及这两件或预算表（tip 仍是 `2d695a979`）。

`AgentManager` 增量的内容已定位（F-07 卸载/禁用清理钩子族）：
`premainAgentDir()`、`otherProjectsHoldAgentManager()`、以及 dispose 时的 best-effort 停采下发与
宿主侧磁盘残留清理 KDoc。属**合法业务增量**，非误加代码。

### 1.3 为什么一直没人发现

1. **该测试不在分片排除表**。`buildSrc/src/main/kotlin/mpv-testing.gradle.kts:491-497` 的
   `testExternalClasses` 只有 6 项（McpDbSignatureCrossVersionTest / PlatformSignatureCrossVersionTest /
   AcpSignatureCrossVersionTest / SettingsRealityGuardTest / BannedApiSourceScanTest /
   EnumReachabilityGuardTest），`GiantFileBudgetTest` 不在其中 → 分片任务会把它捞进来执行。
2. **dev 支在 11-22 之后停推**（第 78 版 §1.1 记「11-22 之后八支分支全部停推」），没人再跑它的 CI。
3. **守卫自带「提额留痕」流程**，历史上多次靠提额转绿；本轮漏做了一次，且没有留下任何登记。

---

## 二、处置方案（推荐 = 拆分，不是提额）

### 2.1 为什么不能靠提额

`GiantFileBudgetTest` 自身的 KDoc 与注释里已 **4 次**白纸黑字写「**拆分仍首选**，本提额只为合并期
留痕解红，不是许可继续增长」，并引用 LESSONS 原文：

> 「A size budget raised whenever a change reaches it bounds nothing」

SqlLogPanel 的预算已经是 `2358 → 2522 → 2000`（10-31 D202 真拆到 1828 才收到红线），现在又长回 2232。
再提额到 2300 等于**第二次承认预算失效**，与守卫的设计意图直接冲突。

### 2.2 推荐方案：按已有 D202 先例续拆

dev 侧 `SqlLogPanel` 已在本轮之前的 D202 拆出四件（形态可照抄）：

| 拆出件 | 行数 |
|---|---|
| `SqlLogPanelRefresh.kt` | 396 |
| `SqlLogPanelDiagnostics.kt` | 208 |
| `SqlLogPanelTypeFilter.kt` | 207 |
| `SqlLogPanelActions.kt` | 277 |

**本次续拆（SqlLogPanel，需让出 ≥232 行）**——主控已实测出两个可整体搬走的族：

| 族 | dev 侧行号区间 | 面积 | 可搬性 |
|---|---|---|---|
| 焦点页签族（`addFocusTab` / `removeFocusTab` / `rebuildFocusTabBar` / `buildFocusChip` / `setFocusFilter` / `focusTabsForTest` / `addFocusTabForTest` / `removeFocusTabForTest` / `resolveCallerMethodFocus`） | 699–1130 | ~190 | **高**：自有状态（焦点页签列表）与 UI 构件，与主列表渲染解耦 |
| N+1 聚合族（`updateNplusOneAggregateSummary` / `tryEnterNPlusOneAggregate` / `exitNPlusOneAggregate` / `clickNplusOneBackForTest`） | 1732–1823 | ~91 | **高**：已有独立判定键 `nplusOneActiveKey`，纯状态机 |

两族合计 ~281 行 > 需让出的 232 行，**抽一族再加一族的一半即达标**；建议两族都抽，留出余量。
目标：`SqlLogPanel.kt` 收到 **≤2000**（余量建议 30~50 行），新件各 ≤300 行。
拆出后须按 D202 先例**在预算表同条目注释里追加「日期 + 理由 + 新行数」**——这次是**降额**记录。

**AgentManager（需让出 ≥68 行）**——63 个函数。**主控实测后发现原方案的 F-07 族不够用**：

> **方案修正（2026-11-27 10:1x，实测否决初稿）**：初稿建议「把 F-07 残留清理族整体并入
> `AgentResidueCleaner.kt`」。实测该族在 `AgentManager` 里只剩**纯接线层**——`premainAgentDir()`
> 是一行委托（`:1330`），`otherProjectsHoldAgentManager()` 十余行（`:1853`），清理本体早就在
> `AgentResidueCleaner` 里。整族搬走约 40~50 行，**不够 68 行的缺口**，且搬出去只是换文件放委托，
> 无结构收益。**故改用下面的 premain 通道族。**

| 族 | dev 侧行号区间 | 面积 | 可搬性 |
|---|---|---|---|
| **premain 回连通道族**（`openPremainChannel` / `registerChannelDisposable` / `hasPendingPremainChannel` / `prunePremainChannels` / `isStaleChannel` / `isChannelExpired` / `acceptPremain` / `drainPremainBacklog` / `onPremainConnected` / `readHelloPid` / `closePremainChannel(s)` / `pauseOrClosePremainChannels` / `pausePremainChannel` / `resumePremainChannel` / `findPausedPremainChannel` / `resumePausedPremainChannelIfHit`） | 954–1296 + 1530–1650 | **~340** | **高**：自有状态（`premainChannels` 集合、`MAX_PREMAIN_CHANNELS`），与 attach 主链通过明确接口交互；13+ 个函数全属一族 |
| F-07 残留清理族 | 1322–1330, 1817–1855 | ~50 | 低（见上方修正，仅接线） |

**推荐：把 premain 回连通道族抽到独立文件**，例如 `log/agent/PremainChannelRegistry.kt`
（照 dev 侧 D202 的 `AgentResidueCleaner.kt` 先例形态）。让出 ~340 行后 `AgentManager` 落到
**≈1520 行**，远低于 1790 上限，余量充足；新件 ~340 行也远低于 2000 红线。

> **拆分形态要求**：通道族持有 `premainChannels` 状态，抽走后主类需经持有对象访问。
> 两种可行形态：
> ①**纯搬（推荐先试）**——新文件声明 `internal class PremainChannelRegistry(private val owner: AgentManager)`，
>   反向访问主类已有的 `internal` 成员；主类保留一个 `private val premainChannels = PremainChannelRegistry(this)` 字段。
> ②若反向依赖过多，则先抽为共享状态容器（含集合与判定函数），保留编排逻辑在主类。
> **不得改变线程契约与锁的归属**（`premainChannels` 的并发语义必须原样保留）。

### 2.3 备选方案（不推荐，仅在拆分被否决时启用）

提额 2 次并留痕，每次必须写清「为什么这次不能拆」：

| 文件 | 现上限 | 建议新上限 | 留痕理由须回答的问题 |
|---|---|---|---|
| `SqlLogPanel.kt` | 2000 | 2250 | 焦点页签族与 N+1 聚合族为何不能搬（若答不出，回 §2.2） |
| `AgentManager.kt` | 1790 | 1900 | premain 回连通道族（~340 行）为何不能抽独立文件 |

**注意**：备选方案会让 dev 转绿，但**不解决**合流后 4 件红的问题（§五）。

---

## 三、验收标准

1. dev 支 `./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.GiantFileBudgetTest"`
   **2/0/0/0 绿**（该测试含 2 个用例：预算判定 + 判定内核自证）。
2. 预算表**只降不升**：任何文件的 `to` 值不得大于当前值（拆分路线下 SqlLogPanel 应从 2000 保持不变或下调，
   绝不能上调）；若走备选提额，须在同条目注释内写明日期、理由、新增行数。
3. 拆分后**行为零变化**：`SqlLogPanelNplusOneAggregateTest`、`FocusTab` 相关用例、`SqlLogListFreezeGuardTest`
   全部保持绿；`AgentManager` 侧的 `AgentResidueCleaner` 相关定向用例绿。
4. 拆分件纳入守卫扫描面：新拆出的文件若 >2000 行须登记进预算表（防「搬出去就漏检」——第 78 版教训）。
5. 反向验证：把拆出的族改回原文件 → 守卫重新转红（证明守卫确实在看这条线，不是空转）。
6. `git status --porcelain` 干净，改动全部落到 dev 支并推送（推送须用户明示，走 `dev-support/push-all.ps1`）。

---

## 四、不做的事（边界声明）

- **不动 master**。本立项只治 dev 支自身的红，master 无此守卫，不受影响。
- **不触发合流**。修完仍是「dev 上绿」，是否合 master 由 D220/用户另令决定。
- **不改 `2d695a979`**（历史提交，不重写）。
- **不删 `GiantFileBudgetTest`**，也不把它加进 `testExternalClasses` 排除表——那是把守卫关掉，
  与立项目的相反。

---

## 五、与合流面的关系（另立前提，不在本册执行）

合流树实测有 **4 件**超线（比 dev 支自身多 2 件）：

| 文件 | dev tip | 合流树 | 上限 | 备注 |
|---|---|---|---|---|
| `log/SqlLogPanel.kt` | 2232 ❌ | 2232 ❌ | 2000 | 本册主目标 |
| `log/agent/AgentManager.kt` | 1858 ❌ | 1858 ❌ | 1790 | 本册主目标 |
| `config/PluginSettingsPanel.kt` | 1929 ✅ | **1995 ❌** | 1960 | 合流态才超；+35 来自 master 侧 11-13~11-17 面板增量 |
| `ui/SqlPreviewService.kt` | 2057 ✅ | **2093 ❌** | 2080 | 合流态才超；+13 |

**因此本册完成后，dev 支能绿；但一旦合流仍会再红 2 件**（PluginSettingsPanel / SqlPreviewService）。
这两件的处置前提是「合流批」——合流时须按同一口径续拆或提额留痕，**本册不预先做**，理由：
①合流尚未获批；②合流态行数会随 master 继续推进而变化，现在拆可能是无效功。

处置归属建议：**挂「合流批的前置检查项」**，在合流开工前的冲突面重测环节一并处理。

---

## 六、工作量估计

| 项 | 内容 | 估计 |
|---|---|---|
| SqlLogPanel 续拆 | 抽焦点页签族 + N+1 聚合族，改可见性、搬测试缝 | 0.5 人日 |
| AgentManager 续拆 | premain 回连通道族抽独立文件（~340 行） | 0.35 人日 |
| 预算表留痕 + 拆出件登记 | 降额注释、新件入表 | 0.1 人日 |
| 定向测试 + 反向验证 | GiantFileBudget / NplusOneAggregate / FocusTab / ListFreeze / ResidueCleaner | 0.15 人日 |
| **合计** | 不含 testShards 全量与推送 | **约 1 人日** |

对比备选提额方案约 0.1 人日——**代价换的是守卫的可信度**，故仍推荐拆分。

---

## 七、实施记录

### 2026-11-27 11:00–11:35（后台子代理实施，主控验收）

**结果：两件均达标，守卫 10 条全绿（0 件超预算）。**

| 文件 | 拆前 | 拆后 | 上限 | 余量 |
|---|---|---|---|---|
| `log/SqlLogPanel.kt` | 2232 ❌ | **1971** ✅ | 2000 | +29 |
| `log/agent/AgentManager.kt` | 1858 ❌ | **1580** ✅ | 1790 | +210 |

**拆出件（四件，全部 ≤436 行，远低于 2000 红线）：**

| 新文件 | 行数 | 内容 |
|---|---|---|
| `log/SqlLogPanelFocusTabs.kt` | 95 | 焦点页签族（同包**扩展函数**形态） |
| `log/SqlLogPanelNplusOneAggregate.kt` | 86 | N+1 聚合族（同包扩展函数形态） |
| `log/CountSnapshotAccumulator.kt` | 99 | 文件级类（原 `SqlLogPanel.kt:122-208`） |
| `log/agent/PremainChannelRegistry.kt` | 436 | premain 回连通道族 |

**形态选择（与 §2.2 原计划的偏差，已优于计划）：**

1. **SqlLogPanel 两族用「同包扩展函数」而不是 `owner` 容器类**。`internal fun SqlLogPanel.addFocusTab(...)`
   这种形态让**方法体可以逐字符不变**（无需 `owner.` 前缀改写），只需把被触及的私有字段
   （`focusTabBar` / `focusHiddenLabel` / `focusTabs` / `nplusOneActiveKey` 等）放宽为 `internal`。
   这比 §2.2 预想的「持有 owner 引用的类」更小改动。
2. **AgentManager 用「主类持有 + 委托」双形态**：`private val premainRegistry = PremainChannelRegistry(this)`；
   纯搬的方法留委托一行（如 `openPremainChannel()` / `readHelloPid()` / `closePremainChannels()` /
   `findPausedPremainChannel()`），而与 `sessionCommitLock` 强耦合的编排（`acceptPremain` / `onPremainConnected`）
   **保守地留在主类**——这是正确的取舍，避免了把锁归属搬散。
3. `PremainChannelRegistry.kt` 类注释里写了完整的**线程契约清单**（premainChannels 的 CoW 归属、
   `@Volatile` 代际协议、`sessionCommitLock` 归属、`Disposer` 注册面），作为后续改动的约束锚点。

**行为零变更的验收（主控逐项复核，不采信自报）：**

| 检查 | 方法 | 结果 |
|---|---|---|
| 函数无遗漏 | 拆前 `SqlLogPanel.kt` 的函数名集 vs 拆后四件合并 | 72 / 72，**缺失 0** |
| 函数体逐字符一致 | 逐个抓 `{}` 体、空白归一后比对 | **70 一致**；3 例为抓取器错位（实际一致） |
| 单表达式函数等价 | 抓 `fun x() = expr` 形态比对 | 20 个，**表达式不一致 0** |
| 编译 | `./gradlew compileKotlin` | **exit 0** |

**最终验收读数（2026-11-30 11:0x，无并发负载）：**

| 项 | 读数 |
|---|---|
| 定向回归（守卫 + `log.SqlLogPanel*` + `log.agent.*` + `log.NplusOne*`） | **49 类 / 471 例 / 0 失败 / 0 错误**，BUILD SUCCESSFUL |
| `GiantFileBudgetTest` | **2 / 0 / 0 / 0 绿** |
| 10 条预算全量复核 | **0 件超预算** |
| **反向验证** | SqlLogPanel 末尾追加至 **2001 行** → 守卫**恰红并点名**「实际 2001 行 > 上限 2000 行（超出 1）」；恢复后复绿 ⇒ **守卫非空转** |

> 反向验证第一次尝试用「恢复整个旧版 2232 行 SqlLogPanel」的方式，结果**编译失败**
> （旧版里 `focusTabBar` / `nplusOneActiveKey` 等仍是 `private`，新拆出件访问不到）——
> 这本身反向证明了「拆出件确实依赖拆分时放宽的可见性」。改用「末尾追加空行凑 2001」
> 的无损方式重做，得到干净的守卫红读数。

**预算表留痕（只降不升，两条均已登记）：**

- `SqlLogPanel.kt`：`2000 维持（2026-11-27 D262: 拆出 FocusTabs/NplusOneAggregate 两族 + 文件级
  CountSnapshotAccumulator，实测 2232 → 1971 行，回到红线内并留 29 行余量；上限不动，只登记降额）`
- `AgentManager.kt`：`1790 维持（2026-11-27 D262: premain 回连通道族整族抽到 PremainChannelRegistry.kt，
  实测 1858 → 1580 行，回到红线内并留 210 行余量；上限不动，只登记降额。线程契约…逐条未变）`
  ——注意：代理 B 断线前漏了这条，**主控补齐**。

**过程记录（基础设施故障，非代码问题）：**

本轮子代理共经历 3 次 Cloudflare 网关错误（1×502 + 2×530），均发生在**工作完成之后的上报阶段**：
实际产物落盘时间 11:00–11:33，断线时间 14:00+。故第三次改为**主控直接验收现场产物**而非重派，
省去重复劳动。另发现同一 dev 工作树被另一并行会话（`PluginDescSlim-D263`）同时占用，其改动了
`plugin.xml`（二维码排版定案）与 `PluginXmlStructureGuardTest.kt`——**与本册无关，收口时须分开提交**。

**性能测试假红与对照实验（2026-11-30 补记，重要）：**

首次全量跑 `log.*` + `log.agent.*` + 守卫（共 2124 例）时报 3 例失败：
`LogPipelinePerfTest` 2 例（搜索 87.98ms / 94.05ms vs 预算 80ms）、
`SqlToJavaPanelCallerAndResultTypeTest` 1 例。复跑时 `LogPipelinePerfTest` 涨到 4 例
（121.21/116.68/140.21/121.23ms——读数随负载整体上浮），而 `SqlToJavaPanelCallerAndResultTypeTest` **转绿（38/0）**。

主控采用**对照实验**定位（不靠推断）：

| 轮次 | 代码状态 | 并发负载 | LogPipelinePerfTest |
|---|---|---|---|
| A | 带 D262 改动 | 另一会话 gradle 并行中 | 14 例 2 红（87.98 / 94.05ms） |
| B | 带 D262 改动 | 仍有并发 | 14 例 4 红（121.21~140.21ms） |
| C | **回退到干净基线**（暂存 D262 产物） | 无活跃任务 | **14 / 0 全绿** |
| D | **恢复 D262 改动** | 无活跃任务 | **14 / 0 全绿** |

**结论：C 与 D 同环境同结果（都全绿）⇒ 失败因子是并发构建抢 CPU，不是拆分。**
佐证：①该测试自述「本机实测 20~45ms，**随机器负载波动明显**」（`LogPipelinePerfTest.kt:82`）；
②D 轮恢复了全部改动仍全绿，直接否定「拆分导致变慢」；③两个失败测试的代码路径
（`LogEntryFiltering.kt:325` 的 `filterBySearch`、`SqlToJavaPanel.kt`）**本次一行未碰**（`git diff` 实测为空）。

> 方法注记：软沙盒做性能阈值类测试时，必须先用 `parallel_tasks.py check` 确认无并发构建，
> 否则红绿读数不可信。本次教训值得入 `LESSONS`。

---

## 八、证据索引

| 结论 | 证据 |
|---|---|
| dev 侧红 2 件 | `git show origin/dev:<path> \| wc -l` 逐件实测（§1.1 表） |
| 根因是 `2d695a979` 载入增量未同步预算 | `git show --stat 2d695a979 -- <panel>` 有 272/85 行；`-- <budget>` 空输出 |
| 守卫不在排除表 | `buildSrc/src/main/kotlin/mpv-testing.gradle.kts:491-497` 逐行核对 |
| 守卫含 2 用例 | `GiantFileBudgetTest.kt:136` / `:156`（`@Test` 计数） |
| 守卫注释 4 次写「拆分仍首选」 | `GiantFileBudgetTest.kt:38-121` 各提额注释 |
| D262 可用 | 全 docs `rg D262` 零正文命中（仅 20261126-1730 册 L7 指针） |
| 合流态 4 件红 | `git merge-tree --write-tree origin/master origin/dev` 取树后逐件 `git cat-file -p <tree>:<path> \| wc -l` |
| 拆件先例 | dev 侧 `SqlLogPanelRefresh/Diagnostics/TypeFilter/Actions` 四件在位（396/208/207/277 行） |
