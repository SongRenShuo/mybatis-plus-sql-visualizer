# T-DumbDegradeWording —— 降级文案把「索引未就绪」说成「未找到调用」

- **日期**：2026-12-10 18:15
- **编号声明**：本册新占 **D329**（`grep -rl "D329" docs src buildSrc` 实测 0 命中；D327 / D328 已被今日两单占用）。
- **来源**：D328 实施后的**在册副作用**（用户 2026-12-10 18:06 要求「副作用分析下怎么处理合适」，18:10 拍板「按照你的推荐，立项」）。
- **基线**：`master` @ `1a3779f26`（D327 合并 `917366335`、D328 合并 `8ee41a0cf` 已入）。
- **状态**：**待实施**。
- **关联**：
  - `20261210-1700-T-AnnoTemplatePlaceholder-Mapper注解模版占位未替换-开发计划.md`（D328，本单是它的副作用收口）；
  - `docs/LESSONS.md` **L163**（反射探测把「我认不出」说成「平台不支持」——同一病根：把**认知局限**说成**客观缺陷**）。

---

## 零、结论速览

1. **行为没错，文案是错的，而且错得刚刚被 D328 顺手修好，但没人钉住。**
   D328 把 dumb 判据从「调用处检索函数内部」提到「所有 PSI 解析之前」，于是 XML 链在索引构建期的那句横幅从
   「**未找到 Mapper 方法 … 的调用**」变成「**索引未就绪（dumb 模式）**，暂不展开 MP 占位 …；索引就绪后重试或点「刷新」」。
2. **旧文案是假归因**：调用处明明存在，只是索引还没建好。用户看到「未找到调用」会以为插件坏了，
   看到「索引未就绪」知道等一下即可——后者才是真话。
3. **真正的风险不是行为，是没人钉住这句话**：以后谁为了「XML 链逐字不变」把判据挪回去，
   错误的归因就悄悄种回来了，而且没有任何用例会红。
4. **本单做两件事**：
   - **A（守卫）**：给 XML 链补一条 dumb 态用例，断言横幅含「索引未就绪」且**不含**「未找到」；
     反向探针把 dumb 判据挪回 `callFinder` 内部 → 该用例**恰红**。
   - **C（记账）**：`CHANGELOG` 的 `[Unreleased]` 加一条「优化」；`docs/LESSONS.md` 加一条可迁移规则。
5. **明确不做**：不改任何生产代码、不改文案措辞、不动注解链（D328 已验）、不为「零行为变化」把旧文案改回去。

---

## 一、问题与边界

### 1.1 旧行为（`02a236a79` 的 `XmlEwResolver`）

```kotlin
callFinder: (PsiMethod) -> List<PsiElement> = { method ->
    if (DumbService.isDumb(method.project)) {
        LOG.info("[m2] resolve skip reason=dumb-mode stage=ew-refs ...")
        emptyList()          // ← 静默降级：只留一行 info 日志
    } else {
        ReferencesSearch.search(method).findAll().map { it.element }
    }
}
```

降级成空列表后流程继续往下走 → 「没有调用处」→ 落到「未找到 Mapper 方法 … 的调用，无法展开 MP 占位」。

### 1.2 新行为（`1a3779f26` 的 `XmlEwResolver:120-130`）

```kotlin
// 索引未就绪与「真的没有调用处」必须分开说：前者是临时降级（稍后重试即可），
// 判据放在所有 PSI 解析之前：dumb 期 @Param 求值本身就会抛 IndexNotReadyException。
if (DumbService.isDumb(...)) {
    LOG.info("[m2] resolve skip reason=dumb-mode stage=ew-refs elapsedMs=0 method=...")
    return NotFound("索引未就绪（dumb 模式），暂不展开 MP 占位 ${...}；索引就绪后重试或点「刷新」")
}
```

### 1.3 边界

| 项 | 结论 |
|---|---|
| 影响面 | 只在索引构建期（dumb）出现，且只影响**横幅文案**；SQL 仍是无片段的占位形态（与 D328 前一致） |
| 是否产出错误 SQL | 否。E7（D328）已覆盖「dumb 期不展开、不猜」 |
| 是否可自动恢复 | 否，需用户点「刷新」或重开面板——所以文案必须明说「重试或点刷新」 |
| 是否只影响 XML 链 | 是。注解链的 dumb 分支由 D328 的 E7 直接钉住（`XmlEwResolver.resolveForMethod` 层） |

---

## 二、复现证据

| 证据 | 位置 / 读数 |
|---|---|
| 旧代码静默降级 | `git show 02a236a79:src/main/kotlin/.../ui/XmlEwResolver.kt` → `:48-58`（`emptyList()` + 一行 info） |
| 新代码前置判据 | `src/main/kotlin/.../ui/XmlEwResolver.kt:120-130`（`NotFound("索引未就绪（dumb 模式）…")`） |
| dumb 期真会抛 | D328 报告 §3：dumb 期 `annotation.qualifiedName` 先抛 `IndexNotReadyException` ⇒ 判据必须前置（`AnnotationEwTemplatePreviewTest` E7 实测发现） |
| 现有用例为什么空绿 | `XmlEwResolverTest` 7 例全部走注入的 `callFinder`，**没有一例把 project 置成 dumb**；`AnnotationEwTemplatePreviewTest` E7 打在 `resolveForMethod`（注解链入口），**不经过** XML 链的 `resolve(namespace, statementId)` |
| dumb 模拟先例 | `AnnotationEwTemplatePreviewTest.kt:420` 用 `DumbModeTestUtils.startEternalDumbModeTask(project)`；`:436` 用 `DumbModeTestUtils.*` 收尾 ⇒ 本单照抄即可，无需新造轮子 |

---

## 三、根因

1. **降级层把两种语义压成一个返回值**：`callFinder` 返回 `emptyList()` 同时表示「查过了，没有」与「没法查（索引没就绪）」。
   上层无从区分，只能按「没有」写文案。
2. **文案层没有「临时不可用」这一档**：所有失败都汇到「未找到调用」这一句，于是把**临时状态**说成了**永久缺陷**。
3. **守卫层缺一条**：D328 之前没有任何用例把 project 置成 dumb 去跑 XML 链，所以「旧文案」这个错误从未被断言过——
   也就意味着它随时可能被「顺手改回去」而无人察觉。

> 与 L163 同族：那次是把「我认不出这个 API」说成「平台不支持」；这次是把「我现在查不了」说成「根本没有」。
> 共同点是**把认知/时序上的局限表述成客观事实**。

---

## 四、设计

### 4.1 A：守卫用例（唯一生产改动＝零）

新增用例（放 `XmlEwResolverTest`，或新建 `XmlEwResolverDumbWordingTest` 由实施者按类规模定）：

| ID | 形态 | 断言 |
|---|---|---|
| **W1** | XML 链 + `startEternalDumbModeTask` | `resolve(...)` 返回 `NotFound`，`warnings` **恰 1 条**，含「索引未就绪」、含「刷新」，**不含**「未找到」 |
| **W2** | XML 链 + smart 模式 + 无调用处（既有形态） | 仍是「未找到 Mapper 方法 … 的调用」——**证明两档没被合并**（这条比 W1 更重要：只钉 W1 的话，把两句话都写成「索引未就绪」也能绿） |
| **W3** | 反向探针 P1 | 把 dumb 判据挪回 `callFinder` 内部（恢复 `emptyList()` 静默降级）⇒ **W1 必红**（横幅变回「未找到」），W2 仍绿；还原后复绿且 `git diff` 干净 |

> W2 是本单的关键：它同时钉住「dumb 档」与「真空档」的**可区分性**，防的是「把两档合并成一句话」这种更隐蔽的退化。

### 4.2 C：记账

1. `CHANGELOG.md` 的 `## [Unreleased]` 下 `### Changed`（或 `### Fixed`，按性质取「优化」语义）加一条，≤120 字，带提交哈希：
   > 索引构建期展开 MP 占位的提示从「未找到调用」改为「索引未就绪，稍后重试或点刷新」——旧文案把临时状态说成缺陷。
2. `docs/LESSONS.md` 新增 **L164**，四段式（规则 / 证据 / 正例反例 / Seen）：
   - **规则**：*降级分支必须把「临时不可用」与「真的没有」分成两档返回，两档的文案也必须可区分；把二者压成一个空返回值，等于让 UI 把临时状态说成永久缺陷。*
   - **证据**：本单（D329）+ D328 的 E7 读数。
   - **正例**：`EwResolution` 的四态（`Resolved` / `FoundWithoutFragment` / `NotFound` / `ArgUnavailable`），dumb 落 `NotFound` 但 reason 明写「索引未就绪」。
   - **反例**：`callFinder` 返回 `emptyList()` 同时表示两种语义（`02a236a79:48-58`）。
   - **Seen 1×（2026-12-10）**，与 L163 互补。

---

## 五、实施步骤

1. 建 lane：`.worktrees/lane-dumb-degrade-wording` / 分支 `lane/dumb-degrade-wording`（基于 `master`）。
2. 写 W1 / W2（先红后绿不适用——W1 在新代码上应直接绿，W2 也绿；**它们钉的是「以后别改坏」**）。
3. 跑反向探针 P1（把 dumb 判据挪回 `callFinder`）：确认 **W1 恰红、W2 仍绿**，还原后逐字节干净。
4. 落 C 的两处记账（CHANGELOG + LESSONS L164）。
5. 读数：`XmlEwResolverTest`（含新增）、`AnnotationEwTemplatePreviewTest`（回归，确认 E7 不受影响）。
6. 提交（一笔或两笔：测试 + 记账），**不 push / 不 merge**。

---

## 六、验收用例

| ID | 判据 | 类型 |
|---|---|---|
| W1 | dumb 态 XML 链：warnings 恰 1 条，含「索引未就绪」+「刷新」，不含「未找到」 | 正 |
| W2 | smart 态无调用处：仍为「未找到 Mapper 方法 … 的调用」（两档可区分） | 正（回归） |
| W3 | 反向探针：dumb 判据挪回 `callFinder` ⇒ W1 恰红、W2 仍绿；还原复绿 | 反向 |
| W4 | `AnnotationEwTemplatePreviewTest` 9/0/0/0 不回归 | 回归 |
| W5 | `git diff` 不含任何生产代码改动（本单零生产改动） | 判据 |

---

## 七、不做什么

- **不改** `XmlEwResolver` 的任何生产代码（含文案措辞）——D328 的写法是对的。
- **不改** 注解链（D328 已验）、不改 `EwResolution` 四态。
- **不为「XML 链逐字不变」把旧文案改回去**（那等于把假归因种回来）。
- 不新增设置项、不新增日志级别、不动横幅模板 `panel.banner.renderFailed`。

---

## 八、风险

| # | 风险 | 处置 |
|---|---|---|
| R1 | `startEternalDumbModeTask` 在 243 平台上的行为与 2024.3.7.1 有差异，用例可能平台相关 | 若 243 上不稳，退化为「注入 callFinder 返回空 + 断言两档文案」的纯函数级用例，并在用例 KDoc 写明退化原因 |
| R2 | W2 的「无调用处」夹具难造（ReferencesSearch 找不到调用） | 用既有 `XmlEwResolverTest` 的注入式 `callFinder` 造「返回空列表」形态即可，不依赖真索引 |
| R3 | 文案里带「刷新」字样，若将来按钮改名会失效 | 断言用「索引未就绪」这个语义锚点为主，「刷新」为辅（两者都断，但不作为唯一判据） |

---

## 九、待拍板

| # | 事项 | 推荐 |
|---|---|---|
| D1 | W1/W2 放 `XmlEwResolverTest` 还是新建 `XmlEwResolverDumbWordingTest` | 若 `XmlEwResolverTest` 已 >400 行则新建（本单倾向新建，语义独立） |
| D2 | CHANGELOG 归 `### Changed` 还是 `### Fixed` | **Changed**（行为没变，文案变了） |
| D3 | L164 是否同时把 L163 的「同族」写进正文 | **写**（两单同一天，同一病根，互引可防重复踩） |
