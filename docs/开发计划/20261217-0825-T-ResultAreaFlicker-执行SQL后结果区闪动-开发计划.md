# T-ResultAreaFlicker：SQL 预览窗口点「执行 SQL」后下方结果区反复闪动

- **立项日**：2026-12-17 08:25（Asia/Shanghai）
- **基线**：master `c90f35c68`
- **来源**：用户反馈（外部用户，2026-12-17 08:06 Asia/Shanghai 转来 4.67s 录屏 `b95ffc05….mp4`，1280×944 @30fps，140 帧；报障项目为 Oracle 库，控制台提示符 `TMTCUST`、数据源「需求C」，SQL 返回 500 行 / 791ms）
- **定性**：**问题成立**。录屏逐帧核实：点「执行 SQL」后原生控制台与 `Result 1` 页签出现（第 37 帧），随后约 2.4s 内**下半区（页签条 + 结果网格）整块消失 ↔ 出现反复 5 次以上**，消失时长 200–567ms（多数 ≈300ms），之后自行稳定。代码侧定位到「结果区回收守卫 / 换入 / embedConsole 三条路径与 DBN reparent 拉锯 + 重挂不复位分隔」的机制链；**缺反馈方 `idea.log`，触发源（DBN reparent 次数）为推断，方案含补观测项**。
- **实施状态**：**仅计划，未改任何生产代码**

## 一、现象核实（录屏逐帧，已跑）

用 ffmpeg 30fps 抽 140 帧 + Python(PIL/numpy) 逐帧差分：

| 帧段 | 画面 | 读数 |
|---|---|---|
| 1–36（0–1.2s） | 预览态：插件自建编辑器（无控制台工具栏、无结果区），底部状态「执行中...」 | 右侧 `top=47.8 bot=50.7` 稳定 |
| 37（1.23s） | 原生控制台出现：头部「当前显示执行结果；返回预览可继续编辑原 SQL」+ 工具栏（▶ ⏸ … `Tx: Auto`、`TMTCUST`、`需求C`）+ `Result 1` 页签；38 起网格有行；40 起状态条 `1-500 of 501+` | — |
| 44（1.47s） | 选中 `Output` 页签：`[2026-12-17 06:14:29:979] 500 rows retrieved starting from 1 in 791 ms`、`[2026-12-17 06:15:42:831] TMTCUST> alter session set current_schema = T…`、`[2026-12-17 06:15:42:840] completed in 9 ms`；页签为 `Output | Result 2 | Result 1` | 06:15:42 有**新会话初始化语句**（DBN 新建/重连控制台会话） |
| 45–50 | 下半区消失（只剩控制台顶部块，编辑区撑满到底） | 6 帧≈200ms |
| 51–55 | 下半区出现（`Result 1` 网格） | 5 帧≈167ms |
| 56–62 | 消失 | 7 帧≈233ms |
| 63–72 | 出现（`Output | Result 1 | Result 1`，网格 4 行可见） | 10 帧≈333ms |
| 73–81 | 消失 | 9 帧≈300ms |
| 82 | 出现（1 帧） | 33ms |
| 83–99 | 消失 | 17 帧≈567ms |
| 100–101 | 出现（2 帧） | 67ms |
| 102–110 | 消失 | 9 帧≈300ms |
| 111–117 | 出现 → **117 起稳定**（`Output | Result 1 | Result 1`，`1-500 of 501+`，4 行可见） | 此后 118–140 零差分 |

分区差分（每对「消失↔出现」切换帧，阈值 25）：`left(x<505)=0`、`top(y<200)≈0`、`mid(y 200–600)≈1300`、`bot(y>600)≈25000–34000`。
⇒ 只有**右侧下半区整块消失/出现**（编辑器随高度重排），左侧参数区、顶栏、底栏按钮都不动；页签条一并消失 ⇒ 不是网格重绘/数据刷新，是**下半区整块被拿掉**。
消失时长多数 ≈300ms，与回收守卫节流常量 `RESULT_RECLAIM_MIN_INTERVAL_MS = 300L` 吻合（见 §二.2）。

> 对照：本机 2026-12-17 08:06:32–08:06:44 用 demo 工程（MySQL）复现同一点击执行，`idea.log` 只有一次 `result reclaim guard: bottom re-mounted (id=2018097528, n=1, collapsed=false)`，`embed-execute collapse=false h=479 divider=285→285`，`results refreshed (tick=1, forced=true, instanceChanged=true, namesChanged=false, reclaimed=false, gen=1)`，tick 2–8 无换入、`watch finished (ticks=8)` —— **未闪动**。说明该现象依赖 DBN reparent 次数（本例仅 1 次 steal）；反馈方日志缺失，详见 §四。

## 二、代码核实读数（均已跑，非推断）

### 2.1 下半区 = 持久整控台 SplitPane 的 bottomComponent（DBN 结果区组件）

- `execute/DataSourceSelectorResults.kt:2544 buildConsoleSplitPane(topBlock, resultComponent)` 组垂直 `JSplitPane`，`bottomComponent` 就是 DBN `RunnerLayoutUi` 的结果区组件（`ui.getComponent()`）。
- 代码注释明写 DBN 行为（`DataSourceSelectorResults.kt:2768-2790`）：**DBN 在新建结果页签时会把同一个结果组件重新挂回 `ServiceViewComponentWrapper`**；AWT 重挂父时从旧容器摘除，而 `JSplitPane.remove(Component)` 会把 `rightComponent`（= `bottomComponent`）置 **null** → 下半区整块消失、只剩 topBlock（编辑器撑满）。
- 这正对应录屏「消失帧」画面：工具栏 + `TMTCUST>` 提示符 + 编辑区都在，唯独页签条与网格没了。

### 2.2 三条抢回路径 + 300ms 节流 → 与 DBN 拉锯

1. **事件驱动回收守卫**：`DataSourceSelectorResults.kt:2775 installResultReclaimGuard` 在 split 上挂 `ContainerListener`，`componentRemoved` 且 `bottomComponent == null` → `invokeLater { reclaimResultBottom(...) }`。
   - `:2795 reclaimResultBottom`：节流 `RESULT_RECLAIM_MIN_INTERVAL_MS = 300L`（`:2772`）、上限 `RESULT_RECLAIM_MAX = 60L`（`:2773`）；节流窗口内的移除**直接 return 丢弃**（无延迟复查，这点与整控台 rehost 的 800ms 去抖+单发重试不同，见 `SqlPreviewPanelExecution.kt:3024 attachRehostListener` / `SqlPreviewPanel.kt:1718 REHOST_MIN_INTERVAL_MS=800L`、`:1722 REHOST_RETRY_DELAY_MS=800L`）。
   - 回收时只 `sp.bottomComponent = candidate` + 非折叠态设 `minimumSize(…,160)`；**不重置 divider**（仅折叠态才 `setDividerLocation(1.0)`）。
   - ⇒ DBN 拿走 → 最多 300ms 后守卫挂回 → 若 DBN 再拿 → 再等 ≥300ms → 循环。录屏消失/出现节奏（≈300ms）与之一致。
2. **embedConsole 同实例早退前补挂**：`ui/SqlPreviewPanelExecution.kt:2762 embedConsole`，同实例分支（`:2800` 起）发现 `bottomComponent == null` 时调 `:2739 ensureResultBottomMounted` → 同样只 `sp.bottomComponent = result` + revalidate/repaint，**不重置 divider**、**无节流**（DBN 一拿走，下一次 embedConsole 就立即挂回）。
3. **600ms×8 拍换入**：`DataSourceSelectorResults.kt:1509 refreshResultsComponent` 的 `Timer(600)`，每拍 `resultSwapNeeded`（`:1442`）第四判据 `hostBottom !== live || live.parent !== host` 命中即 `swapResultIntoPersistentConsole`（`:2697`：`sp.remove(current)` + 从外部宿主 `remove(liveResult)` + `sp.bottomComponent = liveResult`）→ `cb.invoke(full)` → `embedConsole(EXECUTE)` → `invokeLater { applyConsoleBottomCollapse(sp,false,"embed-execute") }`（`:2905`，展开 0.6）。
   - `attachResultsHook`（`:989`）的 `contentAdded` 回调里**同步**调 `swapResultIntoPersistentConsole`（在 DBN 的 `ContentManagerListener` 事件内重入摘/挂组件），之后才 `invokeLater` 回调面板。

### 2.3 折叠/展开与分隔条缺口

- `DataSourceSelectorResults.kt:2905 applyConsoleBottomCollapse(sp, collapse, tag)`：同时改 `bottom.minimumSize`（0 / 160）、`resizeWeight`（1.0 / 0.6）、`BOTTOM_COLLAPSED_MARK`、折叠态常驻 resize 监听、`setDividerLocation(1.0 / 0.6)`。调用点：`embedConsole` 的 PREVIEW 折叠 / EXECUTE 展开、`prepareInConsole` 的 `prepare-preview`（`DataSourceSelectorConsole.kt:467`）、`reuseSharedConsole` 的 `reuse-preview`（`DataSourceSelectorResults.kt:961`）、`embed-invokeLater` / `embed-firstResize`（`SqlPreviewPanelExecution.kt:2898/2922`）。
- `:2945 realignDividerOnce(force=false)` 只在 `topH < 35% || topH > 68%` 时拉回 0.6。
- bottom 为 null 期间 JSplitPane 会把分隔位置推到末端；`reclaimResultBottom` / `ensureResultBottomMounted` 重挂后不主动复位 divider —— 若这一拍没有 `embed-execute` 或 `componentResized` 兜底，重挂后仍呈「折叠外观」（底部 0 高），要等下一拍才展开。这是「消失↔出现」之外的**第二重闪烁来源**（同一机制族的半拍）。

### 2.4 折叠判定（背景，非本单缺陷）

- `execute/PrepareSingleFlightGate.kt:280-290 ConsoleEmbedMode.shouldCollapseDivider(resultAreaHasContent)`：EXECUTE 恒 false；PREVIEW 仅结果区无内容才折叠。
- `currentResultAreaHasContent()`（`DataSourceSelector.kt:1325-1334`）读 `resultContents(ui)`（排除 Output）。DBN 重建结果内容期间若短暂为空，PREVIEW 路径会判折叠——与 `applyConsoleBottomCollapse(sp,true)` 叠加时同样表现为下半区消失。

## 三、根因结论（分层）

| 层 | 结论 | 证据级别 |
|---|---|---|
| 直接原因 | 点执行 SQL 后处于 DBN「新建/刷新结果页签」窗口（录屏：`Result 1`→`Result 2` 页签、`alter session set current_schema` 会话初始化、500 行结果落地）。DBN 把结果区组件 reparent 回 `ServiceViewComponentWrapper`，我方 SplitPane 的 `bottomComponent` 被 `JSplitPane.remove` 置 null → **下半区整块消失、编辑器撑满** | 机制有代码注释+日志实证（`[A49]`/T-ResultReclaimGuard）；反馈方 DBN reparent 次数为推断 |
| 放大因素① | 三条抢回路径（ContainerListener 回收 300ms 节流 / embedConsole `ensureResultBottomMounted` 无节流 / `refreshResultsComponent` 600ms 拍 + `contentAdded` 同步换入）各自与 DBN 拉锯，没有统一协调与静默期；DBN 在窗口内多次 reparent 时表现为「消失→挂回→再被拿走」循环 | 代码可读，录屏节奏（≈300ms）吻合 |
| 放大因素② | 回收/补挂路径只设 `bottomComponent`，**不重置 divider**（仅折叠态才设 1.0）；重挂后可能先呈 0 高折叠态，等 `embed-execute` 的 `invokeLater` 或 `realignDividerOnce` 才展开 → 叠加闪烁 | 代码可读 |
| 结束条件 | 约 2.6s 后 DBN 停止 reparent（结果落地完成），守卫最后一次挂回后稳定；`refreshResultsComponent` 8 拍窗口结束 | 录屏 117 帧起零差分；本机日志 `watch finished (ticks=8)` |
| 未定性 | ① `Result 1 | Result 1` 重名页签（同一 `RunnerLayoutUi` 上两个同名结果内容或旧控制台残留）——仅记录，不声称与本单同因；② 反馈方 DBN 实际 reparent 次数与具体触发语句（会话初始化 vs 页签新增） | 无反馈方日志 |

## 四、证据缺口与补观测（方案内）

- 本机 08:06 MySQL demo 复现只 1 次 steal（`n=1`），无法复现循环；反馈方录屏来自外部机器，`idea.log` 未随反馈提供。
- 现状日志把关键信息埋在 `INFO` 里且**没有 detach 事件日志**：`installResultReclaimGuard` 的 `componentRemoved` 分支不打日志，只有 `reclaimResultBottom` 成功时才打 `result reclaim guard: bottom re-mounted (n=…)`（节流丢弃无日志——与 rehost 曾经的「零日志黑洞」同型）。
- 计划 T5 补 `[M36][ResultFlicker]` 结构化日志（detach / steal-detected / wait-quiet / reclaim / divider-reset / swap），下次同类反馈一眼可定次数与触发源；并让用户在下次复现时附带 `idea.log` 过滤 `M36`。

## 五、方案设计

### T1 稳定底槽 `resultHost`（治「整块消失」）

把 SplitPane 的底部从「直接挂 DBN 结果组件」改为「挂一个常驻容器 `resultHost`（`JPanel(BorderLayout)`），DBN 结果组件挂在 `resultHost` 内」：

- DBN reparent 拿走结果组件时，只是从 `resultHost` 被摘走，**SplitPane 的 `bottomComponent` 永远非空** → 分隔位置/高度不跳，编辑器不抽动；`resultHost` 保持当前高度（空态用面板底色即可，不显示错误态）。
- 所有「是否在位 / 换入 / 回收」判据由 `sp.bottomComponent === live` 改为 `resultHost.isAncestorOf(live)`（`resultSwapNeeded` 的第四判据、`swapResultIntoPersistentConsole` 的 `current === liveResult` 分支、`reclaimResultBottom`、`ensureResultBottomMounted`、`ConsoleHostTest` 等断言）。
- `applyConsoleBottomCollapse` 对 `bottom.minimumSize` 的设置改作用在 `resultHost` 上（`resultHost` 恒在 split 底部，折叠/展开语义不变）。
- 预览态（PREVIEW）折叠判定不变（`resultHost` 高度由 collapse 控制）。

### T2 静默期去抖 + 单飞协调器 `ResultReclaimCoordinator`（治「拉锯循环」）

新增 `execute/ResultReclaimCoordinator.kt`（单例 object，纯决策 + 单发 Swing Timer）：

```kotlin
internal const val RESULT_RECLAIM_QUIET_MS = 800L   // 对齐 REHOST_MIN_INTERVAL_MS
internal sealed interface ReclaimDecision {
    object Noop : ReclaimDecision                      // 已在位 / 已 dispose / 达上限
    data class Wait(val delayMs: Long) : ReclaimDecision // 静默窗口内：只记时间，调度单发复查
    object ReclaimNow : ReclaimDecision                // 距最近一次失联 ≥ quietMs
}
internal fun decideReclaim(nowMs: Long, lastDetachAtMs: Long, quietMs: Long,
                           mounted: Boolean, attempts: Int, maxAttempts: Int): ReclaimDecision
```

- `noteDetach(nowMs)`：记录最近一次 detach（`componentRemoved` 或 `hostBottom` 判据命中），**不立即抢**；若距上次复查已过静默窗口才调度单发 Timer；窗口内的多次 detach 只刷新时间（合并为一次回收）。
- `installResultReclaimGuard`、`ensureResultBottomMounted`、`refreshResultsComponent` 的换入全部收口到协调器（单飞）；`RESULT_RECLAIM_MIN_INTERVAL_MS=300` 退役为 `RESULT_RECLAIM_QUIET_MS=800`。
- 上限 `RESULT_RECLAIM_MAX=60` 保留；`isShowing`/dispose 判据保留。

### T3 重挂/换入后统一复位分隔（治「重挂后折叠外观」）

新增 `restoreResultDivider(sp, embedMode)`：回收/换入/ensure 成功后一律调用——EXECUTE → `applyConsoleBottomCollapse(sp, false, "reclaim-execute")`（0.6）；PREVIEW 且结果区无内容 → `applyConsoleBottomCollapse(sp, true, "reclaim-preview")`（1.0）；PREVIEW 且有内容 → 0.6。不再依赖 `componentResized` 首触或 `embedConsole` 的 `invokeLater` 补拍。

### T4 `contentAdded` 不同步换入（治重入）

`attachResultsHook` 的 `contentAdded` 回调里不再同步调 `swapResultIntoPersistentConsole`，改为 `invokeLater { coordinator.requestSwap(...) }`，由协调器单飞换入（与 T2 同入口）。

### T5 观测与守卫

- 日志标签 `[M36][ResultFlicker]`（全走现有 `Logger`）：
  - `detach reason=componentRemoved|hostBottom-null at=…`
  - `quiet-wait delay=…ms detaches=…`（节流丢弃不再静默）
  - `reclaim n=… divider=…→… host=resultHost`
  - `swap tick=… instanceChanged=… namesChanged=… reclaimed=…`
- 测试：
  - `ResultReclaimCoordinatorTest`：quiet 内 5 次 detach → 只 `ReclaimNow` 1 次；quiet 到期 → 1 次；已在位 `Noop`；达上限 `Noop`；`Wait(delayMs)` 数值正确。
  - `ResultHostTest`：`buildConsoleSplitPane` 的 `bottomComponent` 恒为 `resultHost`；把结果组件从 `resultHost` 摘走（模拟 DBN reparent）后 split 结构/divider 不变；换入后 `resultHost.isAncestorOf(live)` 为真。
  - `restoreResultDivider` 两模式（EXECUTE→0.6 / PREVIEW 无内容→1.0）。
  - 反向探针：quiet 改回 300ms 立即回收 ⇒ 协调器用例红；bottom 改回直接挂结果组件 ⇒ `ResultHostTest` 红；去掉 `restoreResultDivider` 调用 ⇒ divider 用例红。

## 六、验收标准（可量化）

1. **单测**：新增 `ResultReclaimCoordinatorTest`、`ResultHostTest`、`restoreResultDivider` 用例全绿；反向探针逐条红后还原复绿。
2. **回归**（合流前最小门禁 + 相关类）：`./gradlew test --tests "*ResultSwapNeededTest" --tests "*ConsoleHostTest" --tests "*ConsoleStealRemountTest" --tests "*RefreshDbStealTest" --tests "*ExecuteSqlErrorHandlingTest" --tests "*PreviewEditorAssemblyKeepsConsoleTest" --tests "*ResultReclaimCoordinatorTest" --tests "*ResultHostTest"` 全绿；`GuardSelfTestCoverageMetaGuardTest` 必过（若新增文件名含 `Guard` 或以 `SourceScanTest` 结尾须同提交登记）。
3. **真机**（Oracle 或任意库，同 SQL 连续点「执行 SQL」3 次，30fps 录屏 + `idea.log`）：
   - 下半区不再出现「整块消失→出现」循环（帧差分：`bot` 区域在结果出现后不再出现 ≥20k 像素的来回跳变）；
   - 同一次执行 `[M36][ResultFlicker] detach` 次数 N 如实记录、`reclaim` 次数 ≤1；
   - 稳态 `dividerLocation` = 0.6（EXECUTE）；结果页签与网格可见；
   - 预览态（未执行）仍折叠（divider=1.0），不回归「预览露出空结果区」。
4. **不回归**：`ConsoleEmbedMode.PREVIEW` 折叠、`contentAdded` 换入、`startResultTabRetry` 选页签、`refreshResultsComponent` 8 拍窗口行为与改前一致（相关既有用例读数回填）。

## 七、风险与边界

- **DBN 版本差异**：`ServiceViewComponentWrapper` reparent 行为在 2024.3/2026.2/2026.3 可能不同；T1 只改我方容器结构，不依赖 DBN 内部类名。
- **断言/测试面**：`ConsoleHostTest`、`ConsoleStealRemountTest`、`ResultSwapNeededTest`、`RefreshDbStealTest` 等直接断言 `bottomComponent === live`，需随 T1 更新（改为 `resultHost` 不变量）。
- **折叠态**：`applyConsoleBottomCollapse` 改为作用于 `resultHost` 后，`BOTTOM_COLLAPSED_MARK` 与 `reclaimResultBottom` 的折叠分支要同步（否则折叠态被回收弹开——历史 M36.5.44/T-PreviewBottomCollapse 坑）。
- **共享控制台跨面板**：`pendingOnConsole` 换面板接管时协调器状态需随 `dropSharedConsole`/`releaseForPanel` 复位。
- **Community 回退**（无 DBN）：不经过本链，不受影响。

## 八、未做 / 待确认

- 未改任何生产代码、未 commit/push。
- 缺反馈方 `idea.log`：建议向反馈用户索取 `idea.log` 中 `M36` 行（或下次复现后附上），以确认 detach 次数与触发语句（`alter session set current_schema` 会话初始化 vs 结果页签新增）。
- `Result 1 | Result 1` 重名页签未定性，本单不处理；如需追查另立。
- 是否需要同时覆盖「预览态点击执行前的控制台准备（LAZY/EAGER）」路径，实施前用真机再核一遍。

## 九、涉及文件（只读核实，未改）

- `src/main/kotlin/.../ui/SqlPreviewPanelExecution.kt`：`embedConsole`（:2762）、`ensureResultBottomMounted`（:2739）、`attachRehostListener`（:3024）、`mountEditorHolderContent`（:2974）
- `src/main/kotlin/.../execute/DataSourceSelectorResults.kt`：`startResultTabRetry`（:24）、`attachResultsHook`（:989）、`resultSwapNeeded`（:1442）、`refreshResultsComponent`（:1509）、`buildConsoleSplitPane`（:2544）、`swapResultIntoPersistentConsole`（:2697）、`installResultReclaimGuard`（:2775）、`reclaimResultBottom`（:2795）、`applyConsoleBottomCollapse`（:2905）、`realignDividerOnce`（:2945）
- `src/main/kotlin/.../execute/DataSourceSelectorConsole.kt`：`prepareInConsole` 的 `prepare-preview` 折叠（:467）
- `src/main/kotlin/.../execute/DataSourceSelector.kt`：`realignSplitDivider`（:1230）、`resultAreaHasContent`/`currentResultAreaHasContent`（:1320-1334）
- `src/main/kotlin/.../execute/PrepareSingleFlightGate.kt`：`ConsoleEmbedMode.shouldCollapseDivider`（:280-290）
- `src/main/kotlin/.../ui/SqlPreviewPanel.kt`：`REHOST_MIN_INTERVAL_MS`/`REHOST_RETRY_DELAY_MS`（:1718/:1722）
