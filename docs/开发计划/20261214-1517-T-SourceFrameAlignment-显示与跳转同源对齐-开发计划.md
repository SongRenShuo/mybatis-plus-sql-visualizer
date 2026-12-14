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

### 3.1 (c2) 的三元组

`locatePrefilteredFallback` 只从**用户前缀剔掉的帧**建 `raw`，`buildFrame(raw, …)` 又只从 `raw` 产候选 ⇒ 若业务帧不在登记前缀内，候选里**一条业务帧都没有**，(c2) 就不成立。而探针的 (c2) 里跳转确实落到了业务帧，说明该夹具的业务帧也在前缀内。

所以必须先测出：**四形态各自 `raw` 的类名序列、`candidates` 的类名序列、`primary` 落在谁身上**。特别是 (c2) 里 `isSelectableBusinessFrame` 对那条**目录来源的业务帧**返回了什么——如果返回 true，`primaryAt` 本该是业务帧而不是 JAR 帧，那说明探针读数与代码意图有偏差，要先定案再改。

### 3.2 候选里到底有没有业务帧

F1 的修法前提是「候选里有可解析业务帧」。若某形态候选全空/全 JAR，F1 换不了帧 ⇒ 必须走 §五 的处置 2，不能假装能对齐。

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

---

## 七、验收判据

1. **四形态 × 显示/跳转 必须一致**：要么都指向同一文件同一行，要么显示明示「不可跳转」且跳转确实不动。
2. **F3 不回退**：(c1) 仍显示 `⚠框架帧（已按前缀过滤）`、跳转落同一框架帧。
3. **反向探针**：摘掉 `SourceFrameAlignment` 的换帧 ⇒ (a)/(c2) 必须变红；摘掉 (c2) 的不可跳转处置 ⇒ (c2) 的跳转断言必须变红。
4. **性能**：负缓存命中路径不得引入 EDT 读动作；`BannedApiSourceScanTest` 的 `edtReadContract` 必须过（新调用点文本上包在 `runReadAction` 里）。
5. **不回归**：`SourceFrameFallbackMarkTest` 8 例、`FrameSkipPrefixesFieldVisibilityTest` 6 例、`GuardSelfTestCoverageMetaGuardTest` 8 例必须绿；CHANGELOG 单条 ≤120 字。

---

## 八、明确不做

- 不改 agent 协议版本、不动 `dedupeKey`（`candidateMethods` 与 `candidateClasses` 同为展示性字段）
- 不改历史条目的落盘格式（旧条目无 `candidateMethods` → 空 → 不换帧，与修复前一致）
- 不做类型代换类的泛型解析（那是 T4 后续单）
- 不碰 master

---

## 九、索引

见 `docs/索引/开发计划.md` 首行。
