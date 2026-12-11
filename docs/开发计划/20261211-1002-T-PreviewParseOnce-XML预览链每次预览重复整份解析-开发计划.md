# T-PreviewParseOnce：XML 预览链每次预览重复整份解析

> 立项日 2026-12-11 · 计划号 `T-PreviewParseOnce` · lane `lane/preview-parse-once`

## §一 立项信息

- **来源消息**
  - 2026-12-11 09:36（UTC+8；原始 sent-at `2026-12-11T01:36:30Z`, UTC）：「快速帮我确认下 xml 中的预览 sql 会扫描整个 xml 吗」
  - 2026-12-11 09:39（UTC+8；原始 sent-at `2026-12-11T01:39:20Z`, UTC）：「先做读数验证，看看每点一次预览就是 ≥2 次全文件 DOM 解析有没有优化的空间」
  - 2026-12-11 10:01（UTC+8；原始 sent-at `2026-12-11T02:01:43Z`, UTC）：「生成开发计划文件并提交 探针也留 开个 lane 落下去 记得派子智能体」——**本单施工授权**。
- **基线**：读数与行号取 `master 45ac5b8da`；提交本计划时 master 已前进到 `80e2f6b4d`（`45ac5b8da..80e2f6b4d` 仅 `docs/` 两文件，`src/` 零变更 ⇒ §二 全部行号仍成立）
- **性质**：纯性能结构优化，不改任何渲染语义、不改 UI 文案。
- **前置结论（已完成，非本单工作）**：静态审计 + 探针读数确认「IDE 路径每次预览 = 2 次整份 DOM 解析」，见 §三。

## §二 现状与定位（行号以 `45ac5b8da` 为准）

预览链在 IDE 侧的调用顺序（`XmlSqlGutterLineMarkerProvider.kt:116`、`ConvertToSqlAction.kt:866` 两个入口一致）：

```
SqlPreviewService.previewAsync {
  val context = XmlPreviewService.resolveSourceContext(file, tag, caretOffset)   // PSI 只读
  val src     = XmlSqlCompletionContextResolver.resolveXml(project, tag, …)      // PSI 只读
  XmlPreviewService.preview(file.text, statementId, project, entity, …, anchor)
}
```

`XmlPreviewService.preview`（`ui/XmlPreviewService.kt:103-121`）内是**两次整份解析**：

| # | 位置 | 做什么 | 结果用处 |
|---|---|---|---|
| 第 1 次 | `ui/XmlPreviewService.kt:112` → `psi/XmlCrossNsFragmentResolver.kt:56` → `xml/XmlMapperParser.kt:135` `scanIncludes(fileText)` | `parseDocument(fileText)` 建**整份 DOM**，再 `childElements(root)` 收集 `<sql id>` 集、`collectDottedRefIds(root,…)` 全树递归收带 `.` 的 refid | 只用于跨命名空间 include 的片段表 |
| — | `psi/XmlCrossNsFragmentResolver.kt:57-58` | **先解析后判断**：`if (scan.dottedRefIds.isEmpty()) return EMPTY` | 零 include / 全本地 refid 时，这次 DOM 白建 |
| 第 2 次 | `ui/XmlPreviewService.kt:113` → `xml/XmlMapperParser.kt:79-81` `parse(fileText, crossNamespace)` | `parseDocument(fileText)` 再建**整份 DOM**；`:93-105` 对 root 下**所有** `select/insert/update/delete` 逐个 `XmlIncludeExpander.expand`（`:95`）+ `XmlScriptBuilder().parse`（`:97`）建脚本树；`rawText` 也逐条取 `textContent` | 全部建完后才由 `selectStatement`（`:247`）按 `id + databaseId` 挑**一条** |

补充事实：

- `parseDocument`（`xml/XmlMapperParser.kt:210`）→ `SecureXml.parse`（`xml/SecureXml.kt`）走 `DocumentBuilder` **全量 DOM**，非流式；`SecureXml` 只有工厂/构建器**按线程复用**（T-PS6-03②），无结果缓存。
- 两条链**都没有** `CachedValue` / `CachedValuesManager`。跨命名空间片段那层曾有单槽缓存（T-PS5-05），已在索引化后**整体退役**（理由写在 `psi/XmlCrossNsFragmentResolver.kt` 类头：TTL 成了新鲜度窗口）。
- 其它 `parse(fileText)` 调用方（`mcp/SqlVisualizerMapperCheckTool.kt:94`、`log/MyBatisNativeWiring.kt` 等）不属本单范围，但 API 改造必须对它们**零行为变化**。

## §三 复现读数（本单基线，探针 `XmlPreviewParseCostProbeTest`）

探针：`src/test/kotlin/cn/song/mybatisplus/visualizer/xml/XmlPreviewParseCostProbeTest.kt`（本单随计划一并入库，长期保留）。
口径：JDK 21.0.7、同 JVM 内纳秒计时、p50 + min、两轮独立运行取区间；样本含真实 MyBatis DOCTYPE 声明（走 `EntityResolver` 拦截路径）；`preview` 走纯文本链（`project = null`，与 MCP/standalone 同路径）。

| 样本 | 整份 DOM | `parse`（DOM+全语句） | `scanIncludes`（第 2 遍） | `preview` 端到端 | IDE 路径估算 |
|---|---|---|---|---|---|
| **真实** `TDingdanxiangqingMapper.xml` 37 KB / 829 行 / 15 语句 / 4 处 include | 0.5–0.8 ms | 1.0–1.6 ms | 0.6–1.0 ms | 1.3–2.2 ms | **≈2.6 ms** |
| 合成 45 KB / 907 行 / 50 语句 / 6 片段 | 1.8–2.9 ms | 4.1–6.7 ms | 2.0–3.1 ms | 4.7–8.1 ms | ≈10 ms |
| 合成 173 KB / 3522 行 / 200 语句 | 4.3–7.5 ms | 12.3–17.0 ms | 5.1–9.4 ms | 9.8–14.9 ms | ≈22 ms |
| 合成 518 KB / 10522 行 / 600 语句 | 7.0–15.1 ms | 17.6–30.6 ms | 9.7–14.1 ms | 20.7–27.4 ms | ≈35 ms |

**拆解读数**：

1. 整份 DOM ≈ `parse` 总耗时的 **45–60%**；全语句建树 ≈ **40–55%**（两段都得动才有效）。
2. **零 include 也白跑**：样本 B（200 语句、0 个 `<sql>`、0 个 `<include>`）`scanIncludes` 仍耗 4.7–5.1 ms，≈ 整份 DOM 的 130–150%，而结果必为 `EMPTY`；同样文本的 `indexOf("<include")` 全扫只要 **0.02–0.25 ms**（便宜 1–2 个数量级）。
3. **真实规模分布**（`F:/code/Java` 全盘扫，36 个 `*Mapper.xml`）：最大 37 KB，多数 4–12 KB ⇒ 真实场景解析段就是 **1–3 ms**；10k 行级生成式 mapper 才到 20–35 ms。
4. **不属于本单、但必须写明的口径**：该 1–3 ms 发生在 `previewAsync` 的后台线程，用户感知延迟主要在 PSI/索引段（历史真机 `[open-perf]` 记录的 400 ms 级装配耗时不含这一段）。**本单不承诺开窗变快**，只承诺「同样的结果，解析次数从 2 降到 1」。

读数归档（gitignored）：`tmp/perf/xml-preview-parse-cost-20261211-run{1,2,3-real}.txt`。

## §四 方案

### S1（T1）零 include 文本预筛 —— 先摘掉纯浪费

预筛**下沉到扫描器**（`xml/XmlMapperParser.kt:135` `scanIncludes(fileText)` 的开头），而不是放在 `resolve()`：

```kotlin
internal fun scanIncludes(fileText: String): XmlIncludeScan? {
    // 带 `.` 的 refid 只可能来自 <include>；无 include ⇒ dottedRefIds 必空 ⇒ 此前的整份 DOM 纯浪费。
    // 本判据是「必要条件筛」：允许假阳性（注释/文本里出现 <include 时照旧解析），不允许假阴性。
    // 返回 null 与既有「根不是 <mapper> / 文本非良构」同义——调用方（resolve）已把 null 当 EMPTY，
    // 两条出口的**结果完全相同**（零 include 时 dottedRefIds 本就必空）。
    if (!fileText.contains("<include")) return null
    val root = runCatching { parseDocument(fileText).documentElement }.getOrNull() ?: return null
    …
}
```

**为什么下沉而不是放在 `resolve()`**：`resolve` 的第一参是 `Project`，纯 JUnit 测试里造不出真 `Project`（无 `Application`），预筛就变成不可断言的一行；放在 `scanIncludes(fileText)` 上，守卫可以**直接**用计数缝断言「零 include 文本 ⇒ 返回 null 且 `parseDocument` 调用数 +0」，无需任何平台桩。

**完备性论证**（写进 KDoc，防后人当优化删掉）：`collectDottedRefIds` 只认 `child.tagName == "include"` 的元素节点（`xml/XmlMapperParser.kt:146-160`）；XML 标签必然以字面量 `<include` 开头（`<` 与元素名之间不允许空白），故「文本不含 `<include`」⇒「不存在 include 元素」⇒ 不存在任何 refid，含 `.` 的更不可能。假阳性只多付一次原本就会付的解析，不影响正确性。

### S2（T2）单次 DOM 复用 —— 有 include 的文件也只剩一遍

把「解析」与「从 DOM 取信息」拆开，让 `scanIncludes` 与语句建模共用**同一份 `Document`**：

```kotlin
// xml/XmlMapperParser.kt
fun parse(fileText: String, crossNamespace): XmlMapperModel =        // 旧签名保留，零行为变化
    parse(parseDocument(fileText), crossNamespace)                  // 新重载，纯函数

fun parse(document: Document, crossNamespace): XmlMapperModel { … } // 原 :82-106 主体

internal fun scanIncludes(fileText: String): XmlIncludeScan? = …原有语义…      // 保留（MCP/别处/纯文本链）
internal fun scanIncludes(document: Document): XmlIncludeScan? { … }          // 新重载，不解析
```

预览侧改成（`XmlPreviewService.kt:103-121`）：

```kotlin
val document = XmlMapperParser().parseDocument(fileText)          // 全程唯一一次 DOM
val scan = XmlMapperParser().scanIncludes(document)               // walk，不解析
val crossNamespace = XmlCrossNsFragmentResolver.resolve(scan, project)  // 新增重载，不再吃 fileText
val parsed = XmlMapperParser().parse(document, crossNamespace)     // 同一份文档建模
```

**顺序硬约束（必须写进 KDoc）**：`scanIncludes(document)` **必须先于** `parse(document, …)`。理由是 `XmlIncludeExpander.expand` **就地修改 DOM**（`xml/XmlIncludeExpander.kt` 头部注释：「展开语句元素中的全部 include（就地修改 DOM）」），展开后再扫 refid 会漏。反向验证 R3 钉这条。

**`Document` 为一次性消耗品**：`parse(document, …)` 会改写传入的 DOM。KDoc 必须写明「同一 Document 不得二次建模」，并把新重载的可见性压到 `internal`，避免外部误用。

## §五 任务清单

| # | 任务 | 落点 | 判据 |
|---|---|---|---|
| **T1** | `scanIncludes(fileText)` 头部加 `contains("<include")` 预筛 + 完备性 KDoc（两条 null 出口结果等价） | `xml/XmlMapperParser.kt:135` | 编译通过；E1 绿 |
| **T2** | `XmlMapperParser` 拆出 `scanIncludes(Document)` / `parse(Document, …)` 重载，旧签名委托新重载，行为逐字不变 | `xml/XmlMapperParser.kt:79-145` | 既有 `XmlMapperParser*` / `XmlIncludeExpander*` 测试全绿 |
| **T3** | `XmlCrossNsFragmentResolver` 新增 `resolve(scan: XmlIncludeScan, project)` 重载（纯逻辑归并 `collect` 不动），旧 `resolve(fileText, project)` 委托之 | `psi/XmlCrossNsFragmentResolver.kt` | E2 绿 |
| **T4** | 预览链改为「一次 DOM + 一次 walk + 一次建模」 | `ui/XmlPreviewService.kt:103-121` | E3 绿 |
| **T5** | 计数缝：`SecureXml` 暴露 `internal` 的 `parseInvocationCount`（`AtomicLong`，仅测试观测，零行为影响），供守卫断言「一次预览恰解析 1 次」 | `xml/SecureXml.kt` | E1/E3 可读计数 |
| **T6** | 前后读数复测：Keep 探针改造出「IDE 路径」合成测量（`scanIncludes` + `parse` 由同一 DOM 承担），把 master 读数与本单读数并列写进 §七 回填 | `XmlPreviewParseCostProbeTest` | E4 达标 |

## §六 验收项

- **E1（预筛生效）** 对「200 语句、零 `<include>`」样本调 `XmlMapperParser().scanIncludes(text)`：返回 **null**，且 `SecureXml.parseInvocationCount` 增量 **= 0**；再用「200 语句、带 include」样本调同一方法：返回非 null 且计数增量 **= 1**（证明预筛没有把真 include 一起吃掉）。
- **E2（有 include 时语义不动）** 同一批夹具（含本地 include / 跨命名空间 include / 循环 include / 缺片段四形态）走新旧两条 `resolve` 路径，`CrossNamespaceFragments` 的 **fragments 与 failures 逐字相等**。
- **E3（单次解析）** IDE 路径每次 `preview` 的 `parseInvocationCount` 增量 **= 1**（基线为 2）。
- **E4（读数）** 真实文件 37 KB 与合成 518 KB 样本：「IDE 路径」段耗时相对 master 下降 **≥30%**（预期 45–50%）。
- **E5（全绿）** `compileKotlin` + `compileTestKotlin` EXIT=0；`XmlMapperParser*`、`XmlIncludeExpander*`、`XmlCrossNsFragmentResolver*`（`psi` 包同名测试）、`XmlPreviewService` 相关定向类 **0 失败 0 错误**；`./gradlew test --tests "...xml.*"` 与 `...ui.Xml*` 两个包级筛跑无红。

**反向验证（必须实跑，读数写进册）**

- **R1** 撤掉 T1 预筛 ⇒ E1 红（计数增量变 1）。
- **R2** `XmlPreviewService` 恢复两次 `parseDocument`（T4 回退）⇒ E3 红（计数 2）。
- **R3** 把 `scanIncludes(document)` 挪到 `parse(document, …)` **之后** ⇒ E2 里「跨命名空间 include」形态恰红（证明顺序约束是硬约束而非注释）。

## §七 不做什么

- **不做 C（只对目标语句 expand+建树）**：可再省 40–55% × (N−1)/N，但 `parsed.errors` 现在是**全语句** include 错误汇总进 warnings（`XmlPreviewModel.from(statement, parsed.errors, …)`），改懒建树等于改预览警示面 —— 属独立语义变更，另立一单。
- **不做 D（按文件缓存模型）**：`CachedValuesManager` + `PsiModificationTracker.MODIFICATION_COUNT` 能做到无 TTL 新鲜度窗口，但 DOM/模型常驻内存，且 T-PS5-05 已有一次「缓存反成新鲜度窗口」的退役记录 —— 收益（重复预览同文件 ~0）在真实 1–3 ms 量级下不划算。
- **不做 E（`scanIncludes` 改 StAX 流式）**：能再快 2–3×，但本单已把第 2 次 DOM 完全去掉，再换解析器属重复投入。
- **不动** `XmlScriptBuilder` / `XmlIncludeExpander` / `XmlPreviewModel` 的任何渲染语义；**不改** UI 文案；**不改** MCP / 注解链 / Pages 链行为。
- **不做**真实文件语料入库（读取走环境变量 `PROBE_REAL_MAPPER`，仓库不带业务 mapper）。
- **不 push / 不 merge / 不打 tag**（硬红线，需用户明确同意）。

## §八 风险与回滚

| 风险 | 判断 | 处置 |
|---|---|---|
| DOM 复用后 `expand` 就地污染，后续按 id 再取语句读到已展开内容 | 高（若顺序写错） | 顺序硬约束写进 KDoc + R3 反向钉住；`parse(Document)` 压 `internal` 且文档标「一次性消耗品」 |
| 预筛误杀（把真有 include 的文件判成没有） | 极低 | 完备性论证 + E2 用「本地/跨命名空间/循环/缺片段」四形态夹具；预筛只做**必要条件**，不解析 refid 内容 |
| `parse(fileText)` 三个外部调用方（MCP check 工具 / `MyBatisNativeWiring` / `AnnotationSqlParser` 走 `parseDocument`）行为变化 | 低 | 旧签名一律委托新重载，逐字保留旧路径；E5 跑相关包级筛 |
| 计数缝（`parseInvocationCount`）污染生产代码 | 低 | `internal` + `AtomicLong` + KDoc 注明仅测试观测；不参与任何分支判断 |

回滚：本单全是**同一提交内的等价重构 + 一道必要条件筛**，回滚 = revert 该提交；无数据/配置迁移，无用户态残留。

## §九 执行方式

- 分支 `lane/preview-parse-once`，工作树 `.worktrees/lane-preview-parse-once`（从含本计划的 master 提交拉出）。
- 派 **Developer 子智能体**在 lane 内实施 T1–T6；主会话独立复核（不信自述）：自己跑 E1–E5 + R1–R3 三轮反向，读数亲自读。
- 合流前需用户点头；本单**默认只做本地提交**。