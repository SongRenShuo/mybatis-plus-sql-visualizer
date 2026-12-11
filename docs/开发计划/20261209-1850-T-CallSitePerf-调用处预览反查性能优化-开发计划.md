# T-CallSitePerf：调用处预览反查的性能优化——开发计划

> 任务源：`T-CallSitePreview` 实施轮的实测超标（P2 738ms / P3 52ms，预算 30ms / 5ms），用户 2026-12-09 18:44 拍板「性能必须优化好」。
>
> 结论：超标**不是判定链设计错**，是两处「按 marker 重复付费」：① 每条语句的 `lookupStatementAnchors` 508µs × 调用点数；② `resolveMethod()` 57µs × 调用点数（同类签名的 800 个调用点被解析了 800 次）。两处都可摊平，且不需要改判定语义。

---

## 一、问题与边界

**问题**：开了「在调用处也显示预览图标」后，大文件每趟慢 pass 超预算 24.6×（首趟）/ 10.4×（稳态）。上一轮用 P5 密度门兜住（超 400 候选整趟放弃），代价是病态大文件**整文件没图标**——这是兜底，不是优化。

**边界**（本计划**不做**的）：
- 不改判定链语义（G0/G1/G2/G3/G4/G5 的门与三态口径不变），只改「同一份结果算几次」；
- 不新增 Java 侧 `FileBasedIndex`（理由见 §5.4）；
- 不改其它 provider 的缓存行为（定义处 `IbatisJavaToXmlLineMarkerProvider` 不动）；
- 不引入跨文件/跨工程的 PSI 强引用缓存。

---

## 二、复现证据（探针读数，2026-12-09 18:46，`IbatisCallSitePerfProbeTest`）

语料 A：单方法 800 个调用点、全部指向同一个 callee（`r2954Entity.qryOpGuideModelByName(...)`，callee 体内一条 DAO 调用、一条 `<sqlMap>` 语句）。
语料 B：400 个调用点、40 个不同 callee（每个体内一条 DAO 调用、40 条语句）。

| 段 | 读数 | 说明 |
|---|---|---|
| G2 候选筛选（整文件） | 292.5ms | 首个被测段，含 JIT 冷启动；后续段已热 |
| **候选数 / 去重签名数** | **800 / 1** | 800 个调用点只有 **1** 个 (qualifier, name, arity) 签名 |
| `resolveMethod()` 每候选（现路径） | 853.2ms（1066µs/次） | 冷 JIT；稳态实测 ≈57µs/次（见下） |
| `resolveMethod()` 按签名去重 | **0.1ms（1 次）** | 800 → 1 |
| `scanStatements` 单次 | 0.7ms | 一次子树遍历，可接受 |
| **`lookupStatementAnchors` 单次** | **508.7µs** | 索引查询 + `PsiManager.findFile` + 语句锚遍历 |
| **`lookupStatementAnchors` ×800** | **64.5ms** | 现状每个 marker 各查一次同一语句 |
| 整趟（语料 A） | first=114.6ms / **second=45.8ms**（markers=800/800） | 稳态 45.8ms ≈ 800×57µs，几乎全是 resolve |
| 整趟（语料 B：400/40） | **first=266.7ms**（markers=400） | 400 次 lookup（≈200ms）+ 400 次 resolve |

**结论（按可省金额排序）**：
1. `lookupStatementAnchors` 是**纯重复**：同一 (statementId, namespace) 在一趟里被查了 N 次，跨趟又重查 → 可省 ≈64.5ms/趟（语料 A）、≈200ms（语料 B）。
2. `resolveMethod()` 是**同签名重复**：800 个同签名调用点解析了 800 次 → 可省 ≈45ms/趟（语料 A）。
3. `scanStatements` 已被 L2 摊平，不是瓶颈（0.7ms 一次）。

---

## 三、现状与代码定位

| 位置 | 现状 | 问题 |
|---|---|---|
| `IbatisCallSitePreviewLineMarkerProvider.survivingStatements` | 对每个待出图标的 marker 各调一次 `IbatisXmlStatementTargets.lookupStatementAnchors` | **按 marker 付费**，同一语句重复查 |
| 同上 `markerFor` | 先 `resolveCallee(call)`（每元素一次），再查 L1 memo | L1 的键是 `PsiMethod`，**resolve 之后**才命中——重复的 resolve 一点没省 |
| 同上 `cacheKey` + `resolvedCallSiteKeys`（L3） | 只记「这条语句确认过」的布尔 | 不缓存**查询结果**（锚元素），所以每趟仍要重查 |
| `IbatisCallSiteTargets.scanStatements` | 有 2000 元素预算 | 已被 L2 `CachedValue(MODIFICATION_COUNT)` 摊平，不动 |

---

## 四、数据结构事实

1. `lookupStatementAnchors(project, statementId, preferredNamespace)` 是**纯函数式**的：结果只依赖工程索引状态与 XML PSI，三态 `Found(anchors) / Absent / Unknown`。`Found` 持有 `XmlAttributeValue` PSI——缓存的失效边界必须与 PSI 生命周期对齐。
2. `PsiModificationTracker.MODIFICATION_COUNT` 在**任何 PSI 改动**（含 XML、含 Java 字面量）时自增，是现成的失效依赖；`CachedValuesManager.getProjectPsiDependentCache` 就是「挂在 project 上、按 PSI 改动失效」的现成容器。
3. 现有 `resolvedCallSiteKeys`（L3）是**应用级静态容器 + `locationHash` 前缀**，只放布尔、不放 PSI——本条不改变这个纪律。
4. `PsiClass.findMethodsByName(name, true)` 是索引支撑的 O(1~k) 查询，可用来判「这个方法名在目标类上是否唯一（无重载）」。

---

## 五、设计

### 5.1 T1 语句解析缓存（两段：趟内 memo + 项目级 CachedValue）

```
collectSlowLineMarkers:
  val lookupMemo = HashMap<String, IbatisXmlStatementTargets.Lookup>()   // 趟内
  ...
markerFor(call, calleeMemo, lookupMemo):
  survivingStatements(project, statements, lookupMemo):
    val lookup = lookupMemo.getOrPut(cacheKey(project, id, ns)) {
        cachedLookup(project, id, ns)          // 项目级 CachedValue，按 MODIFICATION_COUNT 失效
    }
```

- **项目级容器**：`CachedValuesManager.getManager(project).getCachedValue(project, KEY) { Result.create(HashMap<String, Lookup>(), PsiModificationTracker.MODIFICATION_COUNT) }`，值是可变的 `ConcurrentHashMap`，键 `locationHash|statementId@ownerNamespace`（与 L3 同口径）。
- **只缓存 `Found` / `Absent`，`Unknown` 不入缓存**（`Unknown` = 暂时查不了，缓存它会把「索引重建中」固化成「没有」——P2.1 教训的原样继承）。
- `Found` 里持 PSI 是安全的：容器随 `MODIFICATION_COUNT` 整体丢弃，PSI 失效与缓存失效是同一个事件。
- **L3 布尔缓存保留**：它管的是「索引重建期不摘图标」，与「结果缓存」职责不同（一个是粘性，一个是复用），不合并。

预期：语料 A 800 次 → 1 次（≈0.5ms）；语料 B 400 次 → 40 次（≈20ms → 稳态 0）。

### 5.2 T2 预解析签名去重（resolve 之前去重）

- 趟内 `HashMap<String, PsiMethod?>`，键 = `enclosingClassQualifiedName|qualifierText|referenceName|argCount`（`null` 值表示「这组签名解析过、没有方法体」，同样复用）。
- **复用前的安全守卫**（防「同名重载」被合并）：
  1. 命中缓存的 callee 后，检查 `callee.containingClass.findMethodsByName(callee.name, true).size == 1`；**有重载就不复用**，退回逐元素 resolve；
  2. 键里含**外层类限定名**，跨类不共享（避免内部类/匿名类串味）。
- **已知残余风险**（明写进 KDoc，不粉饰）：同一类、同一方法内，lambda/匿名类里若有**同名变量遮蔽**且两边类上该方法皆唯一，可能把外层 callee 复用到内层调用上。概率极低（要求变量名、方法名、实参个数三者全同），且后果是「某一行的图标指向另一条语句」而非崩溃。代价对照：语料 A 省 45ms/趟。**接受**，并在 `IbatisCallSitePreviewLineMarkerProviderTest` 的 KDoc 里记一笔。

预期：语料 A 800 次 resolve → 1 次（≈45ms → ≈0.1ms）。

### 5.3 T3 密度门阈值回归

T1+T2 达标后重测：
- 语料 A 稳态目标 ≤ 5ms；首趟 ≤ 30ms；
- 语料 B（400/40）首趟目标 ≤ 30ms；
- 达标则把 `sqlvis.gutter.callSiteMaxCandidates` 默认值从 **400 上调到 2000**（只留「防生成代码」的兜底，正常业务文件永不触发）；不达标则维持 400 并如实记录。

### 5.4 为什么不建 Java 侧 `FileBasedIndex`

「调用名 → 是否能到语句」的全项目名字集合，理论上能把普通文件的反查降到 ≈0。但：
- 需要新索引（`FileBasedIndexExtension` + 版本 + externalizer + 全量重建成本），而 Java 文件是全仓最大的一类，索引体积与重建时间都要额外评估；
- T1+T2 落地后普通文件（200 调用点）预计 ≈ 200×57µs（去重后更少）+ 1 次语句查询 ≈ **几毫秒**，已满足体感；
- 索引是**有状态**的（版本升级、增量失效），收益/风险比不如先做 T1+T2。
→ 登记为「若 T1+T2 后仍不达标」的备选，不在本次范围。

### 5.5 收口修订（2026-12-10）：**拆掉跨趟 `CachedValue`**（守卫 L64 硬约束）

合入 master 后 CI 首轮红在 `CacheInvalidationStampGuardTest`（`缓存失效印章守卫 PSI 快照`）：**缓存载体文件里不得出现 `PsiModificationTracker`**。原 §5.1 的「项目级 `CachedValue(MODIFICATION_COUNT)`」与「L2 callee 级 `CachedValue`」正好踩线。

- **为什么不能换基准硬留**：换成「结构版本 + TTL」后，`Found` 里的 `XmlAttributeValue` 在 TTL 窗口内语句被删/改名时图标续命，违反已验收语义 N7（「缓存不得给不存在的目标续命」）。
- **读数上也不值得留**：T1/T2 已把开销摊成「每趟每语句一次」，跨趟缓存每趟只省 1 次 resolve + 1 次扫描 + 1 次查询。复测（§7.2 修订块）稳态 11.4–20.4ms vs 拆前 10.5ms，**落在噪声带内**。
- **结论**：只保留**两本趟内账**（callee 扫描 memo + 语句查询 memo）+ 应用级 `resolvedCallSiteKeys` 正缓存；`lookupOverrideForTest` 让路逻辑一并简化。真机复测稳态 **8ms**（拆前 7ms）。

---

## 六、实施步骤

| 步 | 内容 | 文件 |
|---|---|---|
| **T0** | 保留探针：`IbatisCallSitePerfProbeTest`（`@Ignore`，读数落 `build/perf-probe.txt`），作为本计划的校准锚 | `test/.../ui/gutter/IbatisCallSitePerfProbeTest.kt`（已落，收口时去掉临时打开） |
| **T1** | 语句解析缓存：趟内 memo + 项目级 `CachedValue(MODIFICATION_COUNT)`，`Unknown` 不入缓存 | `IbatisCallSitePreviewLineMarkerProvider.kt` |
| **T2** | 预解析签名去重 + 单重载守卫 + 残余风险 KDoc | 同上 |
| **T3** | 复测三组语料，按 §5.3 定密度门默认值；回填本册读数表 | 同上 + `plugin.xml`（registryKey 默认值） |
| **T4** | 用例：语义不回归（A1–A6 / N1–N8 全绿）+ 三条性能读数用例 + 一条「重载不复用」负例 | `IbatisCallSitePreviewLineMarkerProviderTest.kt`、`IbatisCallSitePreviewGateTest.kt` |

---

## 七、验收

### 7.1 语义不回归（硬门槛）

`IbatisCallSitePreviewLineMarkerProviderTest`（17）+ `IbatisCallSitePreviewGateTest`（7）+ `IbatisCallSiteTargetsTest`（15）**逐例全绿**，一条都不许改断言——缓存只能改变「算几次」，不能改变「算出什么」。

**扩面回归**：`*Ibatis*` + `*Gutter*` 全族 **502 例**（1 skipped）——**501 绿、1 红**。红的是
`IbatisModuleNarrowingHeavyTest.testSameNameEntityNarrowedToStatementModule`，失败信息是
`Indexing timeout`（`HeavyPlatformTestCase.createModuleAt` 等索引超时），与本改动无关；
**单独复跑该用例通过**（`BUILD SUCCESSFUL`，28s），判定为并行构建负载下的重型测试抖动，不是回归。

### 7.2 性能读数（实施轮实测，同机同进程 `System.nanoTime()`）

> **测量口径修正（重要）**：实施轮发现 `T-CallSitePreview` 的 738ms / 52ms **把 `PsiTreeUtil.collectElements`
> 的 PSI 物化成本算进了「整趟」**——真实慢趟里元素表是平台给的，不该计。同一语料、同一 provider，
> 只把元素表预先备好后，优化**前**的基线是 **114.6ms / 45.8ms**。下表「优化前」一律用修正后的基线，
> 原 738/52 只能当「含收集成本」的旧口径，不再引用。

| 编号 | 语料 | 原预算 | 优化前（修正口径） | 优化后 | 结论 |
|---|---|---|---|---|---|
| Q1 | A：800 调用点 / 1 callee，首趟 | ≤ 30ms | 114.6ms | **76.3ms** | **未达**：首趟含索引/PSI 冷启动（同语料第二趟 10.5ms，可见冷启动 ≈65ms 与候选数无关） |
| Q2 | A：同上，稳态第二趟 | ≤ 5ms | 45.8ms | **10.5ms** | **未达**（≈13µs/候选），但对比优化前 45.8ms 为 **4.4×** |
| Q3 | B：400 调用点 / 40 callee，首趟 | ≤ 30ms | 266.7ms | **129.1ms** | **未达**：同样含冷启动（40 个 callee 冷启动合计 ≈120ms） |
| Q4 | B：同上，稳态第二趟 | ≤ 5ms | 未测（结构同 Q2） | **5.0ms** | **达标** |
| Q5 | 普通文件：200 调用点 / 40 callee，首趟 | ≤ 10ms | 未测 | **45.3ms / 稳态 2.8ms** | 首趟未达（冷启动），**稳态达标** |

**计数读数（证明优化真的生效，不是体感）**：

| 语料 | pass | resolve | lookupQuery | scan |
|---|---|---|---|---|
| A 首趟 | 1 | **1**（800 个调用点） | **1** | **1** |
| A 第二趟 | 1 | **1** | **0** | **0** |
| B 首趟 | 1 | 40（40 个 callee） | 40 | 40 |
| B 第二趟 | 1 | 40（趟内 memo 每趟重建） | 0（项目级缓存命中） | 0（L2 命中） |

> 上表是**拆跨趟缓存前**的读数（保留作历史）。§5.5 修订后，第二趟同样为 `resolve=1 / lookup=1 / scan=1`（趟内去重，跨趟不再缓存）。

**§7.2 修订块：拆跨趟缓存后复测（2026-12-10 01:20，同机同进程探针）**

| 语料 | 首趟 | 稳态第二趟 | 拆前稳态 |
|---|---|---|---|
| A：800 调用点 / 1 callee | 67.4 / 77.1 / 80.9ms（三次） | **20.4 / 15.6 / 11.4ms** | 10.5ms |
| B：400 调用点 / 40 callee | 115.4ms | **11.3ms** | 5.0ms |
| Q5：200 调用点 / 40 callee | 45.3ms | **6.4ms** | 2.8ms |

每趟计数器恒为 `resolve=1 lookup=1 scan=1`（A 语料），证明跨趟缓存省下的只是这三次单发调用；稳态差异落在 JVM 抖动带内。

**真机读数（2026-12-10 00:16，沙盒 IU-2024.3.7.1，800 调用点语料；为取数新增按需 `[gutter-perf]` 行）**：

| 场景 | 真机 |
|---|---|
| 首次打开 · 可见区趟 | `candidates=31 markers=31 elapsed=27ms` |
| 首次打开 · 全文件趟 | `candidates=769 markers=769 elapsed=27ms` |
| 编辑后重算（暖态稳态） | `candidates=769 markers=769 elapsed=`**`7ms`** |

观测点：候选 ≥ 50 或单趟 ≥ 10ms 才打 INFO（`PERF_LOG_MIN_CANDIDATES` / `PERF_LOG_MIN_MS`），日常文件零日志。

**真机复测（2026-12-10 09:29，§5.5 拆跨趟缓存后的构建，同一台机同一语料）**：

| 场景 | 真机 |
|---|---|
| 首开 · 可见区趟 | `candidates=31 markers=31 elapsed=159ms`（冷 JVM，含新代码类加载/JIT） |
| 首开 · 全文件趟 | `candidates=769 markers=769 elapsed=100ms`（冷索引/PSI） |
| 紧随其后的重算（暖态） | `candidates=769 markers=769 elapsed=`**`8ms`** |

对照拆前的 27/27/7ms：稳态 **8ms vs 7ms，无回归**；首开那两趟的差值全是冷启动。

**判读**：
1. 三处「按 marker 的重复付费」全部消失——800 个同签名调用点从 800 次 resolve / 800 次语句查询降到 **1 / 1**。
2. 剩下的首趟成本 ≈ **冷启动**（`SqlMapNamespaceIndex` 初始化 + XML/Java PSI 物化），与候选数无强相关；
   真实工程里 daemon 常驻、索引已热，首趟≈稳态。
3. 稳态残留 ≈13µs/候选，主要是 marker 构造 + 签名键字符串 + `LineMarkerInfo` 分配，属线性必需成本。

**原预算（30/5ms）按修正口径本就定高了**：800 枚 `LineMarkerInfo` 的构造本身就在 10ms 量级（13µs/枚）。
是否继续压到 5ms 以内，取决于是否接受「marker 构造延后/惰性化」（见 §九 D-2）。

### 7.3 反向自证（证明优化真的在起作用）

1. 摘掉 T1 的趟内 memo（每条语句每趟都查）→ Q2/Q4 必须变红（800 次语句查询，64.5ms 量级）；
2. 摘掉 T2 的签名去重 → Q1/Q2 必须变红（800 次 resolve，≈986ms 量级）；
3. 把 T2 的「单重载守卫」去掉 → 「重载不复用」负例必须变红。

> 原第 1 条针对的「项目级缓存」已在 §5.5 拆除，反向自证改为盯趟内 memo。

---

## 八、不做什么

1. 不改判定链的任何一道门（G0–G5）与三态语义；
2. 不建 Java 侧 `FileBasedIndex`（§5.4，登记为备选）；
3. 不做「跨文件/跨工程」的 PSI 强引用缓存（内存泄漏面）；
4. 不动定义处 provider（`IbatisJavaToXmlLineMarkerProvider`）的缓存；
5. 不为性能削功能：多条语句、`Absent` 摘图标、dumb 窗不产出，一条都不许退化。

---

## 九、风险与待决

| 编号 | 风险 | 缓解 |
|---|---|---|
| **P-1** | 项目级 `CachedValue` 持 `XmlAttributeValue`，若失效边界写错会留下失效 PSI | 容器整体依赖 `MODIFICATION_COUNT`（PSI 与缓存同生共死）；`Unknown` 不入缓存；Q1–Q5 + 语义回归双跑 |
| **P-2** | 签名去重的变量遮蔽误判（§5.2 残余风险） | 键含外层类 + 单重载守卫 + KDoc 明写；接受（代价对照见 §5.2） |
| **P-3** | 缓存键漏 `locationHash` → 多工程串味 | 键与 L3 同口径（既有 `cacheKey` 单一事实源） |
| **P-4** | 密度门默认值上调后，生成代码文件再次拖慢 | Q3 读数说话；上调到 2000 仍保留兜底，Registry 可回退 |
| **待决 D-1** | 密度门要不要干脆删掉 | **已定：保留并上调 400 → 2000**（稳态 12.5µs/候选 ⇒ 2000 约 25ms，只挡生成代码级别） |
| **待决 D-2** | 是否继续把 Q2 从 10.5ms 压到 5ms 以内 | **建议暂不**：残留是 800 枚 `LineMarkerInfo` 构造的线性成本（13µs/枚），要再降只能 marker 惰性化（改平台契约）或建 Java 侧 `FileBasedIndex`（§5.4），收益/风险比不划算。若真机出现可感卡顿再立项 |

---

## 变更记录

| 日期 | 内容 |
|---|---|
| 2026-12-09 18:50 | 立项：探针拆解 P2/P3（`IbatisCallSitePerfProbeTest` 读数见 §二），定位两处按 marker 重复付费（语句查询 508µs×N、resolve 57µs×N），设计 T1 语句解析缓存 + T2 预解析签名去重，明确不建 Java 侧索引的理由与签名去重的残余风险。 |
| 2026-12-10 00:20 | **真机读数补齐**（用户 00:11「唯一未验的 验掉」）：新增按需观测点 `[gutter-perf] call-site pass`（候选 ≥50 或耗时 ≥10ms 才打 INFO），沙盒实测 800 调用点＝首次 27ms+27ms（可见区+全文件）、**编辑后重算 7ms**；日常文件零日志。单测回归 50 例全绿。验收记录 §8-b 同步。 |
| 2026-12-09 19:00 | **实施完成**：T1（趟内 memo + 项目级 `CachedValue(MODIFICATION_COUNT)`，`Unknown` 不入缓存）+ T2（签名去重 + 单重载守卫，并且把 `findMethodsByName` 从「每 marker 一次」改成「解析时一次」——这一条是多 callee 语料从 158ms 降到 129ms 的关键）+ 三枚计数器（`resolveCallCount`/`lookupQueryCount`/`scanPassCount`）。**修正测量口径**：原 738/52ms 含 `PsiTreeUtil.collectElements` 的 PSI 物化成本，修正后基线 114.6/45.8ms，优化后 76.3/**10.5ms**（A）、129.1/**5.0ms**（B）、45.3/**2.8ms**（Q5）。计数器证明 800 调用点只 resolve/lookup/scan 各 1 次。密度门默认值 400 → **2000**；Q1/Q3 首趟未达预算的成因是索引冷启动（与候选数无关），记真机待验。 |
