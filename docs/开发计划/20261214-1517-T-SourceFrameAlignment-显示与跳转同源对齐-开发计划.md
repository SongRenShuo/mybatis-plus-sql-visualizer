# T-SourceFrameAlignment：显示与跳转同源对齐（F1 主修 + F3 (c2) 收尾）

- 立项日：2026-12-14 15:17（UTC+8）
- 来源：站内反馈 **FR-0053**（用户原话「登记前缀后日志里还是公共包，但点一下进了业务代码」）的 **F1** 一支；F3 已实施（`f16bb367f`）但实测只修一半。
- 关联册：`20261214-1200-T-FramePrefixDisplay-帧前缀配置后日志显示与跳转不同源-开发计划.md`（F3/F2 已实施，F1 移交本册）
- 基线：`lane/feedback-20261214-integration` @ `c34fdf929`（gate run `49228401031` 全绿）

---

## 一、为什么单独立项

F3/F2 已完工并收口，把 F1 塞回原册会让「已实施」的单重新打开、读数混在一起。但 F1 与 F3 的 (c2) 口子**必须一起修**——只修一边，「显示与跳转同源」这个判据就不成立。故：**新册两节，同一条车道、两笔提交，同一次合流**。

---

## 二、已定案事实（探针实测，非推断）

探针：`.local/research/f1-20261214/`（`F1SourceDisplayJumpForkProbeTest` 6 例全绿，走真实协议链 agent JSON → `AgentEvent.parse` → `AgentEventAdapter.toEntry`）。

### 2.1 F1 真实存在

同一条 entry，两条链的实际返回值：

| 链 | 输出 |
|---|---|
| 显示 `formatSourceFragment`（`LogEntryRendering.kt:345`） | `[SqlPrintInterceptor.java:196]` |
| 跳转 `EntryJumpResolver.resolve`（`EntryJumpResolver.kt:33-57`） | `Precise(com/corp/biz/OrderServiceImpl.java, line=41)` |

### 2.2 四形态读数

| 形态 | 主位置可解析 | 显示 | 跳转 | 分叉 |
|---|---|---|---|---|
| (a) 框架在 JAR + 前缀未覆盖 | 否 | 框架帧 | 业务帧 | **是** |
| (b) 框架源码在工程 + 前缀未覆盖 | 是 | 框架帧 | 框架帧 | 否 |
| (c1) 前缀覆盖 + F3 回退 + 源码在工程 | 是 | 框架帧 ⚠ | 框架帧 | 否 |
| (c2) 前缀覆盖 + F3 回退 + 框架在 JAR | 否 | 框架帧 ⚠ | 业务帧 | **是** |

**边界**：分叉的充要条件＝「主位置解析不到」且「候选里有工程内可解析帧」。所以 (b) 不分叉——沙盒读数 4 那一档（前缀没覆盖、源码在工程）显示框架帧、跳转**也**落框架帧；用户报的「点击进业务」只能来自 JAR 形态。

### 2.3 F3 只修一半

`StackLocator.locatePrefilteredFallback`（`StackLocator.java:392-425`）在剔除帧里找不到可选业务帧时 `primaryAt = 0`，**允许回退到 JAR 帧**。F3 把「来源段整个消失」变成了「显示 ⚠框架帧、点一下进业务」——静默变显式矛盾，更难向用户解释。

### 2.4 成本（实测）

| 测量 | 每调用 |
|---|---|
| `resolveVirtualFile` miss（后台线程 + 显式 `runReadAction`） | **27.58 µs** |
| hit（业务帧） | 37.65 µs |
| `EntryJumpResolver.resolve` 整链（2 候选） | 67.52 µs（后台） |
| 整链（8 候选全 miss，协议上限） | ≈290 µs |

事件量级：`SenderLoop` 真机压测「生产 ~1700 语句/s、到达 ~74 条/s」；发行说明日常实测 **65 条/秒**；验收压测 100 条/秒、洪峰 1000 条/秒。

⇒ 入库期全 miss 在 65 条/秒下 **18.9 ms/s（单核 1.9%）**，1000 条/秒 290 ms/s；**按 `sourceFile` 负缓存后摊销≈0**（框架文件是少数固定路径）。

---

## 三、实施前必须先测的两件事（不许凭册子假设动手）

> **实施期回填（2026-12-14，本车道实测）**：两件事都已测，读数见 §3.4 / §3.5，**结论与本节原先的假设有偏差**，定案见 §3.6。§3.1 / §3.2 保留立项时的原始推理，作为「为什么要测」的存档。

### 3.1 (c2) 的三元组

`locatePrefilteredFallback` 只从**用户前缀剔掉的帧**建 `raw`，`buildFrame(raw, …)` 又只从 `raw` 产候选 ⇒ 若业务帧不在登记前缀内，候选里**一条业务帧都没有**，(c2) 就不成立。而探针的 (c2) 里跳转确实落到了业务帧，说明该夹具的业务帧也在前缀内。

所以必须先测出：**四形态各自 `raw` 的类名序列、`candidates` 的类名序列、`primary` 落在谁身上**。特别是 (c2) 里 `isSelectableBusinessFrame` 对那条**目录来源的业务帧**返回了什么——如果返回 true，`primaryAt` 本该是业务帧而不是 JAR 帧，那说明探针读数与代码意图有偏差，要先定案再改。

### 3.2 候选里到底有没有业务帧

F1 的修法前提是「候选里有可解析业务帧」。若某形态候选全空/全 JAR，F1 换不了帧 ⇒ 必须走 §五 的处置 2，不能假装能对齐。

---

### 3.4 读数一：agent 侧三元组（`raw` / `candidates` / `primary`）

探针：`.local/research/f1-20261214/probe-agent-src/.../SrcFrameShapeProbeTest.java`（6 例全绿，XML `tests=6 skipped=0 failures=0 errors=0`）
挂载：`-I .local/research/f1-20261214/probe-agent.init.gradle`（只挂 `:sql-visualizer-agent` 的 test 源集）
跑法：`./gradlew --no-daemon --offline -I …/probe-agent.init.gradle :sql-visualizer-agent:test --tests "cn.song.mybatisplus.sqlvis.agent.util.SrcFrameShapeProbeTest"`

栈夹具统一为真机形态 `[Thread#getStackTrace, agent 自身帧, 驱动帧] + body`；`jarOriginProbe` 注入「框架/业务类各自在 JAR 还是在目录」。`raw` 列由探针按 `isUserPrefixFilteredFrame` 逐帧重算（与 `locatePrefilteredFallback` 的过滤条件逐字同源）。

| 形态 | 前缀 | 来源 | `raw`（栈序） | `primary` | `via` | `candidates` |
|---|---|---|---|---|---|---|
| (a) 框架 JAR / 业务 JAR | 无 | 框架 JAR、业务 JAR | `[]`（非回退路径） | `SqlPrintInterceptor$StatementHandler#invoke@196` | `SAFETY` | `OrderServiceImpl#queryOrder@42`, `OrderController#get@88` |
| (b) 框架目录 / 业务目录 | 无 | 全目录 | `[]` | 同上 | `L1` | 同上 |
| (c1) 框架目录 | `com.corp.engine.` | 框架目录 | `[FW$StatementHandler#invoke@196, SqlPrintInterceptor#intercept@84]` | `…$StatementHandler#invoke@196` | `PREFIX_FALLBACK` | **`[]`（空）** |
| (c2) 框架 JAR | `com.corp.engine.` | 框架 JAR | 同 (c1) | 同上 | `PREFIX_FALLBACK` | **`[]`（空）** |
| (c2-iii) 宽前缀 | `com.corp.` | 框架 JAR、业务目录 | `[FW$StatementHandler#invoke@196, OrderServiceImpl#queryOrder@42]` | **`OrderServiceImpl#queryOrder@42`** | `PREFIX_FALLBACK` | `[FW$StatementHandler#invoke@196]` |
| (c2-iv) 宽前缀 | `com.corp.` | 框架 JAR、业务 JAR | 同 (c2-iii) | `FW$StatementHandler#invoke@196` | `PREFIX_FALLBACK` | `[OrderServiceImpl#queryOrder@42]` |

### 3.5 读数二：`isSelectableBusinessFrame` 对「目录来源业务帧」的返回值

反射直读（探针内，产品代码零改动）：

| 帧 | 形态 | `isSelectableBusinessFrame` | `isUserPrefixFilteredFrame` |
|---|---|---|---|
| `SqlPrintInterceptor$StatementHandler`（目录） | (c1) | **true** | true |
| `SqlPrintInterceptor`（目录） | (c1) | **true** | true |
| `SqlPrintInterceptor$StatementHandler`（JAR） | (c2) | **false** | true |
| `OrderServiceImpl`（目录） | (c2-iii) | **true** | true |
| `OrderServiceImpl`（JAR） | (a)/(c2-iv) | **false** | (a) false / (c2-iv) true |

⇒ 册子 §3.1 的假设成立且已定案：**目录来源的业务帧返回 true**，所以它一旦落进用户前缀，`primaryAt` 就落在它身上（(c2-iii) 实测 `primary = OrderServiceImpl@42`）——**探针 (c2) 的「primary 是 JAR 帧 + 跳转落业务」这个组合，不是 `locatePrefilteredFallback` 能产出的**。

### 3.6 定案（对 §二 的两处更正）

**(1) `candidates` 的真实形状：回退路径的候选恒「同源文件被去重」后可能为空。**

`buildFrame`（`StackLocator.java:530-548`）的候选过滤里有 `c[0].equals(primary[0]) ⇒ continue`——同一 `.java` 文件的多帧（外层类 `SqlPrintInterceptor#intercept` 与内层 `SqlPrintInterceptor$StatementHandler#invoke` 共用 `SqlPrintInterceptor.java`）**只留主位置那一条**。回退路径的 `raw` 又**只收被用户前缀剔掉的帧**，所以：

- (c1)/(c2) 的 `candidates` = **`[]`（空）**——不是「有 JAR 帧」，是一条都没有；
- (c2) 的跳转因此是 `NotFound(sourceFile=…, candidates=0)`，**不是** `Precise(OrderServiceImpl)`。

⇒ **§二 2.2 表 (c2) 行的「跳转＝业务帧」是旧探针的夹具产物**（旧探针手写了 `cands` 为业务帧，而真机回退路径产不出业务候选）。更正后 (c2) 的真实形态是：**显示给了位置、跳转说找不到**（`NotFound`），仍是分叉，但分叉的两端是「位置 vs 无位置」，不是「框架 vs 业务」。

**(2) §六 处置 3 的适用范围收窄。**

「靠 §四 换帧覆盖」只在**候选里含工程内可解析业务帧**时有效，实测只有两形态满足：

- (a) 前缀未登记 + 框架源码不在工程 → 候选 `[OrderServiceImpl@42(可解析), OrderController@88(可解析)]`；
- (c2-iv) 宽前缀同时覆盖框架与业务包 + 业务类 JAR 来源（源码在 IDE 工程里）→ 候选 `[OrderServiceImpl@42(可解析)]`。

**(c2)（用户只登记框架前缀、框架在 JAR）候选为空 ⇒ 换帧无从下手**，必须走处置 2（明示不可跳转）。**推荐组合仍是 3+2**，但 2 不是「兜底」而是 (c2) 的**唯一**解。

**(3) 顺带测到一处措辞不准（本册不修，留档）**：(c2-iii) 宽前缀下主位置已是**业务帧**，显示却是 `[OrderServiceImpl.java:42] ⚠框架帧（已按前缀过滤）`——标记语义（「这帧被你自己的前缀剔掉了」）为真，但「框架帧」这个词为假。显示与跳转同源（都指 `OrderServiceImpl:42`），不属本册判据，且修它需要 agent 侧带出「该帧来源是目录还是 JAR」的协议字段（§八 明确不做），故仅记录。

### 3.7 读数三：IDE 侧两条链（把 §3.4 的帧数据原样喂真协议链）

探针：`.local/research/f1-20261214/probe-src/.../SrcFrameAlignProbeTest.kt`（6 例全绿，`tests=6 skipped=0 failures=0 errors=0`）
挂载：`-I .local/research/f1-20261214/probe.init.gradle`（只挂根项目 test 源集）
条目构造：§3.4 的 primary / candidates / `prefixFallback` 原样拼成 agent JSON → `AgentEvent.parse` → `AgentEventAdapter.toEntry`。
显示 = `SqlEntryPresentation.headerSourceFragments`，跳转 = `EntryJumpResolver.resolve`；`primaryResolvable` / 每个候选的可解析性由 `SourcePathResolver.resolveVirtualFile` 直读。

| 形态 | primary 可解析 | 候选可解析 | 显示 | 跳转 | 分叉 |
|---|---|---|---|---|---|
| (a) 框架 JAR | 否 | `OrderServiceImpl` ✓ / `OrderController` ✓ | `[SqlPrintInterceptor.java:196] ` | `Precise(OrderServiceImpl:41)` | **是（F1 本体）** |
| (b) 框架源码在工程 | 是 | 同上 | `[SqlPrintInterceptor.java:196] ` | `Precise(SqlPrintInterceptor:195)` | 否 |
| (c1) | 是 | 空 | `[…:196] ⚠框架帧（已按前缀过滤）` | `Precise(SqlPrintInterceptor:195)` | 否 |
| (c2) | **否** | **空** | `[…:196] ⚠框架帧（已按前缀过滤）` | **`NotFound(sourceFile=…, candidates=0)`** | **是（显示给位置 / 跳转无）** |
| (c2-iv) | 否 | `OrderServiceImpl` ✓ | `[…:196] ⚠框架帧（已按前缀过滤）` | `Precise(OrderServiceImpl:41)` | **是（可换帧）** |
| (c2-iii) | 是（业务帧） | `SqlPrintInterceptor` ✗ | `[OrderServiceImpl.java:42] ⚠框架帧（已按前缀过滤）` | `Precise(OrderServiceImpl:41)` | 否（仅标记措辞不准） |

⇒ (a)/(c2-iv) 是 §四 换帧的两个有效目标；(c2) 是 §六 处置 2 的**唯一**目标。

---

## 四、方案 A（推荐）：入库期换帧

### 4.1 为什么不是渲染期

渲染期解析在 EDT 上 30 行 × 38~103 µs ≈ **1.1~3.1 ms/次重算**，且失效时机恰好是用户改前缀表/切显示设置那一刻，历史条目会随**当前**前缀翻转——正是 F3 明确拒绝的「第二套数据源」（`StackLocator.java:206-210`）。入库期解析一次定死，与跳转链读同一份数据。

### 4.2 agent 零改动、协议不升版

`cands` 本来就写四列 `[file, line, className, method]`（`Jsons.java:36-46`；`StackLocator.buildFrame:530-548`），是 IDE 侧 `AgentEvent.parseCandidateRows`（`AgentEvent.kt:107-115`）**把第 4 列丢了**（实测只读 0/1/2 列）。所以换帧后 `类名#方法名` 能跟着换，不用动 agent。

### 4.3 改动面（四处）

| # | 文件 | 改动 |
|---|---|---|
| ① | `log/agent/AgentEvent.kt:122-134` | 保留第 4 列 → `candidateMethods: List<String>`（与 `candidateClasses` 同样栈序对齐、旧事件缺列时为空） |
| ② | `log/agent/AgentEventAdapter.kt:62-67` + `log/LogSqlModels.kt:132` | 透传到 `LogSqlEntry`；**展示性字段，不入 `equals`/`hashCode`/`dedupeKey`**（照 `candidateClasses` 的既有口径） |
| ③ | 新增 `log/SourceFrameAlignment.kt` | 按 `sourceFile` 的负缓存 + `runReadAction { EntryJumpResolver.resolveCandidates(project, entry) }`；命中则 `copy(sourceFile=命中文件, sourceLine=命中行, sourceFrameFallback=false, mapperStatement="类#方法")` |
| ④ | `log/agent/AgentSessionSupport.kt:579` | 一行接入（`project` 在该作用域内，同一行 `sqlLogManagerIfCreated(project)` 已在用） |

**③ 必须清 F3 标记**：换帧后若留着 `sourceFrameFallback=true`，会变成第三种误导——「标着框架帧却指向业务帧」。

#### 4.3.1 实施结果（2026-12-14，本车道落地，提交 `90e28df48`）

四处全部照册落地，另加两处册子未列但必需的改动（共 6 处，全部 IDE 侧，agent 零改动、协议不升版）：

| # | 文件:行 | 改动 |
|---|---|---|
| ① | `log/agent/AgentEvent.kt:35`、`:95`、`parseCandidateRows:117-140` | 新增 `candidateMethods`；`CandidateRow` 加 `method`（第 4 列，缺列 null）；解析恢复第 4 列 |
| ② | `log/agent/AgentEventAdapter.kt:68`、`log/LogSqlModels.kt:140` | 透传到 `LogSqlEntry.candidateMethods`（展示性字段，不入 `dedupeKey`；不落历史载荷——换帧在入库期一次定死，读回的条目已无换帧需求） |
| ③ | **新增** `log/SourceFrameAlignment.kt`（`align:65`、负缓存 `isPrimaryResolvable:94`、`candidateMethodKey:119`、`CACHE_MAX:38`） | 主位置可解析性负缓存（按 `sourceFile`，上限 512，`ProjectRootModificationTracker` 变化或切工程即整表作废）+ `runReadAction { EntryJumpResolver.resolveCandidateFrame(...) }`；命中则 `copy(sourceFile, sourceLine, sourceFrameFallback=false, mapperStatement=类名#方法名)` |
| ④ | `log/agent/AgentSessionSupport.kt:584` | 入库点一行接入 |
| ⑤ | `log/EntryJumpResolver.kt:40`、`:73` | **册外必需**：抽出 `resolveCandidateFrame`（带候选原始身份——换帧要写回协议形态的相对路径与 1-based 行号，`JumpTarget.Precise` 只有 `VirtualFile` + 0-based 行，反推要靠「相对哪个 source root」猜）；`resolveCandidates` 转发同一份顺序 |
| ⑥ | `src/test/.../convention/BannedApiScanRuleTest.kt:1190` | **册外必需**：把 `EntryJumpResolver.resolveCandidateFrame(` 登记进 `jumpFamilyCallTokens`——不登记则新调用点落在 `edtReadContract` 扫描面之外，读权限约定对该入口静默失效 |

三处与册子的偏差，均已定案：

1. **`mapperStatement` 换帧后拿不到方法名时置 null（不是保留原值）**：`candidateClasses`/`candidateMethods` 都是 `mapNotNull` 派生的，候选行缺第 3/4 列会少项、下标错位；错位时取到的是别的帧的类名。故三列对齐才取值，否则置 null（`mapperStatementLabel` 对 null 不显示方法段）。旧 agent（三列）走的就是这一支：只换位置、不显示方法名。
2. **缓存只存「主位置可解析性」，不存「换到哪一帧」**：候选列逐条来自各自那条事件的真实栈，同一 `sourceFile` 的不同事件候选不同；缓存结果帧正是 `StackLocator` P0-3「一次错=处处错」的缺陷形态。
3. **`sourceFile == null` 原样返回**：无缓存键，且该形态只出现在 F3 之前的旧 agent 事件（新 agent 已由 F3 回退带出位置）。

### 4.4 负缓存的形状

- key = `sourceFile`（同一框架文件的解析结果恒定），value = `命中文件/行/类#方法` 或「解析不到」
- 负结果也缓存（否则 JAR 形态每事件都付 27.58 µs 全 miss）
- 失效：工程模型变化（`ProjectRootModificationTracker`）时清空；容量上限与既有 `ORIGIN_MEMO` 同口径（512）
- 只缓存**解析结果**，不缓存「前缀判定」——前缀变了不影响已入库条目（这正是 F3 设计意图）

---

## 五、方案 B（被否决）：渲染期解析

见 §4.1。另外它解决不了 (c2)：渲染期同样要先决定「显示哪个帧」，那还是得回到入库期那份数据。

---

## 六、F3 (c2) 收尾（同册第二节，独立提交）

三种处置，按 §3 读数定案：

| 处置 | 做法 | 代价 |
|---|---|---|
| 1 | F3 回退**不选** JAR 帧（`isSelectableBusinessFrame` 之外再排「loader 判定为 JAR 且无源码」） | 会让 (c2) 退回「来源段消失」= 把 F3 修好的东西又弄丢 |
| 2 | 允许回退，但**明示不可跳转**：显示 `⚠框架帧（JAR，无源码）`，`EntryJumpResolver.resolve` 读到该标记就**不做候选回退** | 两链一致（都指框架帧/都不可跳）；代价是用户在 (c2) 下拿不到业务位置 |
| 3 | 靠 §四 换帧覆盖 | 只在候选含业务帧时有效 |

**推荐：3 + 2 组合** —— F1 能换就换（拿到业务位置，两链同源）；换不了就明示不可跳转（两链一致）。**不采用 1**：把已修好的「有来源」退回「没来源」是倒退。

### 6.1 最终处置（2026-12-14，提交 `a5831485f`）

**结论：3 + 2 组合，且 2 不是兜底而是 (c2) 的唯一解**（实测依据见 §3.4/§3.6：回退路径的候选恒为空——`buildFrame` 按 `x[0].equals(primary[0])` 去重，同一 `.java` 的外层/内层帧只留主位置；`raw` 又只收被用户前缀剔掉的帧，故 (c2) 一条业务候选都没有）。

| 形态 | 走哪条 | 落点 |
|---|---|---|
| (a) 前缀未登记 + 框架在 JAR | **3 换帧** | 显示与跳转同指业务帧 |
| (c2-iv) 宽前缀 + 业务类 JAR 来源（源码在工程里） | **3 换帧** | 同上 |
| (c2) 前缀只覆盖框架 + 框架在 JAR | **2 明示不可跳转** | 显示 `⚠框架帧（JAR，无源码）`；跳转 `NotFound` 且**不带候选** |
| (b)/(c1) | 零动作 | 两链本来就同源（框架帧） |
| (c2-iii) 宽前缀 + 业务目录来源 | 零动作 | 主位置已是业务帧，两链同源（仅标记措辞不准，见 §3.6(3)） |

载体与文案（本册自定，满足「旧历史条目无该字段时行为与修复前一致」）：

- 字段：`LogSqlEntry.sourceFrameJarOnly: Boolean = false`（`LogSqlModels.kt:153-171`）。置位时机 = F3 回退帧 + 主位置解析不到 + 无可解析候选（`SourceFrameAlignment.kt:87`）。与 `sourceFrameFallback` 可同时为 true（一个陈述「位置来自前缀剔空回退」，一个陈述「该位置工程内无源码」），渲染期 jar-only 优先。
- 文案：`SOURCE_FRAME_JAR_ONLY_MARK = "⚠框架帧（JAR，无源码）"`（`LogEntryRendering.kt:353`），**优先于** `SOURCE_PREFIX_FALLBACK_MARK`（`:371`）——同一句话不能既表示「点一下能到」又表示「点一下找不到」。(c1) 的前缀标记逐字不变。
- 跳转：`EntryJumpResolver.resolve` 读到该标记即 `NotFound(sourceFile, emptyList())`（`:58`），**不做候选回退**：候选全是用户自己登记前缀剔掉的帧，指过去等于把「你让我别用的帧」再摆给用户看。
- 落盘：pd 载荷键 `fj`（`SqlLogParamCodec.kt:79/133/193/277`）+ 读回恢复（`SqlLogFileReader.kt:372`）+ pd 行条件（`SqlLogAutoSaver.kt:519`）——不落盘则同一条 SQL 在日志页说不可跳转、在历史页仍说「已按前缀过滤」（F3 的 `fb` 键同款教训）。旧 payload 无此键 → false，旧文件不迁移。

**反向探针读数（摘掉本笔处置）**：摘掉 `EntryJumpResolver` 的标记判定 + 渲染期 jar-only 分支 ⇒ `test形态c2_跳转读到标记就不做候选回退` 红（`NotFound(..., candidates=[(com/corp/engine/t7/…)])`，即候选又被摆出来了）+ `test形态c2_框架在JAR_置不可跳转标记并改标显示` 红（显示退回前缀标记）。其余 14 例仍绿——证明这两条断言确实钉在本笔改动上。

### 6.2 为什么没采用处置 1

`isSelectableBusinessFrame` 之外再排「JAR 且无源码」会让 (c2) 退回「来源段整段消失」——F3 修好的东西又弄丢，且用户失去「这条 SQL 来自框架线程池」这一唯一线索。实测 (c2) 的显示/跳转在 F3 之后是「给了位置 / 点一下找不到」，两链仍不同源但**方向相反地诚实**：本册把它收成「明说跳不过去」。

---

## 七、验收判据

1. **四形态 × 显示/跳转 必须一致**：要么都指向同一文件同一行，要么显示明示「不可跳转」且跳转确实不动。
2. **F3 不回退**：(c1) 仍显示 `⚠框架帧（已按前缀过滤）`、跳转落同一框架帧。
3. **反向探针**：摘掉 `SourceFrameAlignment` 的换帧 ⇒ (a)/(c2) 必须变红；摘掉 (c2) 的不可跳转处置 ⇒ (c2) 的跳转断言必须变红。
4. **性能**：负缓存命中路径不得引入 EDT 读动作；`BannedApiSourceScanTest` 的 `edtReadContract` 必须过（新调用点文本上包在 `runReadAction` 里）。
5. **不回归**：`SourceFrameFallbackMarkTest` 8 例、`FrameSkipPrefixesFieldVisibilityTest` 6 例、`GuardSelfTestCoverageMetaGuardTest` 8 例必须绿；CHANGELOG 单条 ≤120 字。

### 7.1 验收回填（2026-12-14）

| 判据 | 结果 | 证据 |
|---|---|---|
| 1. 四形态 × 显示/跳转一致 | **成立** | (a)/(c2-iv)：换帧后两链同指业务帧（`SourceFrameAlignmentTest` 形态 a 两例）；(c2)：显示 `⚠框架帧（JAR，无源码）` + 跳转 `NotFound` 不带候选（c2 三例）；(b)/(c1)：零动作，两链同源（两例）；(c2-iii)：主位置已是业务帧，两链同源（§3.7 读数，仅标记措辞不准，见 §3.6(3)） |
| 2. F3 不回退 | **成立** | `test形态c1_F3回退但主位置可解析_保留标记与框架帧`（`assertSame` + 前缀标记逐字）；`SourceFrameFallbackMarkTest` 8 例全绿 |
| 3. 反向探针 | **两条都红** | 摘换帧 ⇒ 4 例红（形态 a 位置/显示跳转同源/旧 agent 位置/负缓存）；摘 (c2) 处置 ⇒ 2 例红（跳转候选 + 显示标记），读数见 §6.1 |
| 4. 性能与读权限 | **成立** | 负缓存命中路径零解析（`test负缓存_…` 断言 memo 命中后结论沿用）；`BannedApiSourceScanTest` 15 例全绿（`edtReadContract` 令牌表已登记新入口，`SourceFrameAlignment` 文本内含 `runReadAction`） |
| 5. 不回归 | **成立** | 定向批 12 类 112 例：`skipped=0 failures=0 errors=0`（明细见 §7.2）；CHANGELOG 两条 `python -I dev-support/check-changelog-entry-length.py` → 检查 100 条 / 超限 0 条 |

### 7.2 定向批读数（XML 逐类，`build/test-results/test/TEST-*.xml` 真实生成）

| 类 | 例数 | 失败 | 跳过 |
|---|---|---|---|
| `SourceFrameAlignmentTest`（新增） | 16 | 0 | 0 |
| `SourceFrameFallbackMarkTest` | 8 | 0 | 0 |
| `FrameSkipPrefixesFieldVisibilityTest` | 6 | 0 | 0 |
| `EntryJumpResolverTest` | 6 | 0 | 0 |
| `LogSqlEntryTest` | 4 | 0 | 0 |
| `AgentEventAdapterTest` | 19 | 0 | 0 |
| `LogMethodNameFragmentTest` | 10 | 0 | 0 |
| `SourcePathResolverTest` | 4 | 0 | 0 |
| `SqlLogPanelLiveJumpWithSourceTest` | 10 | 0 | 0 |
| `HistorySqlLogPanelJumpToSourceTest` | 6 | 0 | 0 |
| `GuardSelfTestCoverageMetaGuardTest` | 8 | 0 | 0 |
| `BannedApiSourceScanTest` | 15 | 0 | 0 |
| **合计** | **112** | **0** | **0** |

### 7.3 没跑的项（逐条原因）

1. **`testShards` / 打包门禁 / `verifyGate`**：未跑。任务边界明确「交 CI」；本车道只跑定向批（分片会占满机器数十分钟且与其它车道抢 Gradle）。
2. **`runIde` 沙盒真机走查（真实 attach + 面板点跳转）**：未跑。形态由协议 JSON + 真平台 VFS 在测试里复现（`BasePlatformTestCase` + 真磁盘源码树），真机沙盒需要另起 IDE 窗口；面板层的跳转分支由既有 `SqlLogPanelLiveJumpWithSourceTest` / `HistorySqlLogPanelJumpToSourceTest` 覆盖。
3. **agent 子项目全量测试**：未跑全量，只跑了本册探针 6 例（`SrcFrameShapeProbeTest`）与编译。原因：本册 **agent 零改动**（`git diff --stat` 证明），agent 侧全量回归对本次改动无鉴别力。
4. **性能压测（65 / 1000 条每秒）**：未跑。负缓存路径的正确性由用例锁定，量级沿用计划册 §2.4 的既有实测读数（27.58 µs miss / 命中≈0）；真正压测需要真机 agent 灌流。
5. **多模块工程（真 `createAdditionalModule`）**：未跑。`SourcePathResolver` 的模块枚举面未变（本册未改解析器），沿用 `SourcePathResolverTest` 既有三级策略读数。



---

## 八、明确不做

- 不改 agent 协议版本、不动 `dedupeKey`（`candidateMethods` 与 `candidateClasses` 同为展示性字段）
- 不改历史条目的落盘格式（旧条目无 `candidateMethods` → 空 → 不换帧，与修复前一致）
- 不做类型代换类的泛型解析（那是 T4 后续单）
- 不碰 master

---

## 九、索引

见 `docs/索引/开发计划.md` 首行。

---

## 十、文案订正（2026-12-14 16:50，用户拍板）

§三 (3) 测到的「措辞不准」按推荐改掉：**两条标记都不再断言「框架帧」**，只陈述能证成的那一半。

| 常量 | 旧 | 新 |
|---|---|---|
| `SOURCE_PREFIX_FALLBACK_MARK` | `⚠框架帧（已按前缀过滤）` | `⚠已按前缀过滤` |
| `SOURCE_FRAME_JAR_ONLY_MARK` | `⚠框架帧（JAR，无源码）` | `⚠无源码，不可跳转`（二改，见下） |

**为什么去掉「框架帧」**：回退帧不一定是框架帧。用户把前缀登记得宽一点（如 `com.corp.` 同时覆盖框架包与业务包）时，`StackLocator.locatePrefilteredFallback` 的 `isSelectableBusinessFrame` 会选中**业务帧**作主位置（实测形态 c2-iii：primary = `OrderServiceImpl`），旧文案等于把业务帧说成框架帧——用户会去改前缀表，却改不掉任何东西。类名本身就写着它是框架还是业务，不需要我们再断言一次。

**保留「已按前缀过滤」的理由**：两种形态都成立（`sourceFrameJarOnly` 只在 `sourceFrameFallback == true` 时才置位，见 `SourceFrameAlignment.kt:86-87`），且这是用户唯一可自查的线索（看到它就知该去改前缀表）。

**同步面**：`LogEntryRendering.kt` 两个常量 + KDoc；`AgentEvent.kt:41`、`AgentEventAdapter.kt:61`、`LogSqlModels.kt:147/158/164` 三处注释；`SourceFrameFallbackMarkTest` KDoc；CHANGELOG 两条（F3 与 (c2) 收尾）。本册 §三/§四/§六 表格里的旧措辞是**当时实测的显示串**，作历史读数保留不动。

### 十·补：不可跳转标记二改（同日，跑测试发现）

第一版把它写成 `⚠已按前缀过滤（JAR，无源码）`，跑用例 `形态c2_框架在JAR_置不可跳转标记并改标显示` 立刻红在 `SourceFrameAlignmentTest.kt:264`「同一句话不能既表示『点一下能到』」——因为该串**包含**了可跳转那条 `⚠已按前缀过滤`，两种状态一眼扫过去分不开。

改为 **`⚠无源码，不可跳转`**：只陈述本形态独有且可证成的事实（无源码 ⇒ 跳不过去），不再重复「已按前缀过滤」（该事实由 `sourceFrameJarOnly` 只在 `sourceFrameFallback == true` 时置位保证，无需在文案里复述）。

顺带记一条编译坑：`const val` 会被内联进调用方，改文案后若增量编译没失效，测试类里仍是旧串（表现为「渲染对了但断言不成立」）。处置同 LESSONS L180：删 `build/classes/kotlin` + `build/kotlin` + `build/tmp/compile*` + `build/test-results/test` 后重跑。
