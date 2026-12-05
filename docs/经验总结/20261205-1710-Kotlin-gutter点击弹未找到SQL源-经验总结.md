# Kotlin gutter 点击弹「未找到 SQL 源」：一条真因与五环误判链复盘

> 2026-12-05。T-KotlinGutterLocateMisuse（计划册沿用了立项时的名字
> `docs/开发计划/20261205-1610-T-KotlinGutterPointerInvalid-点击时SmartPointer失效致handler零调用-开发计划.md`，
> 其标题里的「SmartPointer 失效」已在该册开头就地状态修正为**已否证**）。
>
> 症状是「图标和 tooltip 都正常，点一下就弹『未在关联处找到可预览的 SQL 源』」。
> 真因只有一行：`navigate` 里把 `KtCallExpression` 喂给了只吃「方法名 leaf」的 `locate()`。
> 但真因前面有**五环误判**，把人往「平台没分派点击 / SmartPointer 失效」的深水区带了两轮。
> 这里记错误判据、记取证方法、记判据本身，避免下次再从现象猜。

## 一、用户侧症状（三条）

1. `DaoQueryProbe.kt` 里 `commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")`
   行左侧紫色预览图标**正常显示**，tooltip 也正常；
2. 单击图标**不弹预览**，而是弹轻通知「未在关联处找到可预览的 SQL 源」；
3. 同一文件的 Find Action「Convert to SQL」（`KtDaoHqlTextDetector` 纯文本兜底）能正常出预览——
   说明渲染管道本身没坏，坏在「从点击锚点取到 HQL 信息」这一段。

第 3 条是关键分流：**能出通知**说明 `navigate` 进去了、`showResult(project, null)` 被执行了；
「整条点击链没启动」和「启动但取不到信息」在这个症状上是**两种完全不同的病**，而当时的判据把两者搞混了。

## 二、错误判据与五环误判链

立项判据只有一条 grep：

```
grep -c 'CustomDaoHqlKotlinNavigationHandler.navigate' idea.log   → 0
grep -c 'CustomDaoHqlGutterNavigationHandler.navigate'  idea.log   → 7
```

Kotlin 侧 0 次、Java 侧 7 次，且 Java 侧点击正常 ⇒ 断言「Kotlin 点击不分派，handler 从未被调用」
⇒ 再往下推一步就成了「marker 用 IDENTIFIER leaf 直接构造，点击时 SmartPointer 已失效，
平台 `NavigateAction.actionPerformed` 在 `getElement()` 为 null / `!isValid()` 时静默 return」。

这条链有五环，每一环单独都不成立：

1. **误判一（判据本身零信息量）**：Kotlin 与 Java 两个 handler 的**函数体内都没有任何 LOG 语句**。
   类名在日志里出现的期望次数本来就是 0，读到 0 不代表任何事。
2. **误判二（把调试堆栈当调用计数）**：Java 侧那 7 次不是「调用日志」，而是插件自发打印的调试堆栈
   `java.lang.Throwable: createEditor path` 里的帧行
   `at ...CustomDaoHqlGutterNavigationHandler.navigate$lambda$1(...)`。这些帧紧跟在
   `[T-PreviewFast] request→dialog: 688ms` / `[M36] createEditor: len=153` 之后——是**成功链路**的副产品。
   `grep 'Class.method'` 既会漏掉「真调用但没打日志」，又会把「抛异常栈里的帧」计成调用次数：
   **同一个 grep 在两侧分别给出假阴性与假阳性**，却看起来像一次干净的对照实验。
3. **误判三（顺着假结论改代码）**：按「指针失效」做了一整套方案——保留 leaf 认领、换 protected 七参构造器、
   自建 SmartPointer 指向 `KtCallExpression`。方案本身自洽，但它要解决的问题不存在。
4. **误判四（探针证伪后仍按旧结论叙述）**：`SmartPointerProbeTest` 实测证明 leaf 指针在**三种文档改动**
   （插入/删除/整行替换）之后仍 `isValid()` 且能解析回原 PSI，`NavigateAction` 的分派前提完全满足。
5. **误判五（成本）**：在这条假结论上连派两个子智能体去实施，两个都因 `Generation stopped` 失败，
   前后白耗约 30 分钟——**误判的代价不仅是时间，还有把「验证」外包给一个共享同一错误前提的执行者**。

真正让案子翻过来的是一个**对称探针**（见下一节），它一句话就把三种可能分开了：
`navigate` 进去了、锚点有效、归一成功——只是最后一步取信息返回了 null。

## 三、正确的取证方法：对称探针三分法

判「点击链路卡在哪一环」，不要用一个计数去猜，要在**每一环的入口**各打一条探针，点击一次后对照读。

| 环 | 探针位置 | 探针文本 | 命中说明 |
|---|---|---|---|
| ① 认领 | `getLineMarkerInfo` 命中分支 | `claim hit: <文本> line=<行>` | 图标归属本 provider |
| ② 分派 | `navigate` 第一行 | `navigate hit: eltClass=<类> valid=<bool> text=<文本>` | 平台点进来了，锚点还有效 |
| ③ 取信息 | handler 内归一后 | `detail: parentClass=… callExprOf=… call=… locateCall=…` + `preview: info=… hql=…` | 归一结果与最终取信息结果 |

三分法的判定表：

- 只有 ① 没有 ② ⇒ 平台真的没调 handler（这才该去查 `NavigateAction` / SmartPointer / 注册）；
- ① ② 都有、③ 里 `callExprOf=KtCallExpression` 且 `locateCall=true`、`info=false` ⇒ **归一对，取信息错**，
  即本条的 `locate`/`locateCall` 混用；
- ① ② 都有、③ 里归一就为 null ⇒ 形态归一不足（L145 那类）。

本次真机读数（取证版，用完已移除）：

```
claim  hit: 图标归属本 provider（认领处探针，读数记于计划册 §七）
navigate hit: eltClass=LeafPsiElement valid=true text=findByQuery
detail: parentClass=KtNameReferenceExpression parentText=findByQuery \
        callExprOf=KtCallExpression call=true locateCall=true
preview: info=false hql=null
```

`detail` 这一行同时否证了三件事：锚点 leaf 有效（不是 SmartPointer 失效）、形态归一出 `KtCallExpression`
（不是 L145 那类形态问题）、`locateCall` 本身能出结果（不是判据坏了）。剩下的只有
「handler 实际调用的是哪个函数」。三个探针字段的命名刻意与代码里的函数一一对应
（`callExpressionOf` / `locateCall`），读数能直接读成代码路径。

**探针治理**：探针只属于取证版，用完即删（本次已随修复移除）；不要把 INFO 探针留在
gutter 逐 leaf 回调路径上——那是性能红线（`getLineMarkerInfo` 每次击键都会回调）。

## 四、根因：`locate(anchor)` 与 `locateCall(call)` 入参语义不同

Kotlin PSI 里 `commonDao.findByQuery("FROM …")` 的树形：

```
KtDotQualifiedExpression
├─ receiverExpression: KtNameReferenceExpression        ← qualifier `commonDao`（它的 leaf 天然落空）
│   └─ IDENTIFIER leaf "commonDao"
└─ selectorExpression: KtCallExpression
    ├─ calleeExpression: KtNameReferenceExpression      ← 方法名 `findByQuery`
    │   └─ IDENTIFIER leaf "findByQuery"                ← ★ gutter 认领锚点 / hover 回调拿到的 leaf
    └─ valueArguments: …"FROM WmsInventory w WHERE …"…
```

两个入口的入参语义：

- `CustomDaoHqlKotlinLocator.locate(anchor: PsiElement)`（`CustomDaoHqlKotlinLocator.kt:72`）：
  `anchor` 是**方法名 leaf**。第一句 `callExpressionOf(anchor)`（同文件 `:91`）要求
  `anchor.parent is KtNameReferenceExpression`，再要求 `ref.parent as? KtCallExpression`、
  且 `call.calleeExpression === ref`。
- `CustomDaoHqlKotlinLocator.locateCall(call: KtCallExpression)`（同文件 `:78`）：
  直接 `locateFromCall(call)`，**不做任何 leaf 归一**。

`navigate` 拿到的（归一后）是 `KtCallExpression`，它的 `parent` 是 `KtDotQualifiedExpression`
——第一句 `anchor.parent as? KtNameReferenceExpression` 立即 null ⇒ `locate()` 恒返回 null
⇒ `previewInfoFor` 返回 null ⇒ `showResult(project, null)` ⇒ 「未在关联处找到可预览的 SQL 源」。

这条缺陷的**形态特征是「静默」**：不打异常、不报错、不出红，只是一条轻通知。
它和「点击链路没启动」在用户视角完全同形——这正是五环误判能长出来的土壤。

## 五、修复

1. `navigate` 改为 `CustomDaoHqlKotlinLocator.locateCall(call)`；
2. 把这一步抽成 companion 成员
   `internal fun previewInfoFor(call: KtCallExpression): CustomDaoHqlInfo?`
   （`CustomDaoHqlKotlinGutterLineMarkerProvider.kt:110`），handler 的 `previewAsync` 体内调它；
3. 抽出的理由是**门禁有效性**：解析用例直接调用生产实现，handler 改回错版时用例必红。
   若测试在自己的文件里内联一份 `locateCall`，handler 改错照样全绿——反向验证就成了摆设。
   函数上一并写下缺陷注释（为什么必须是 `locateCall`、误用 `locate` 会怎样），防止下一个人「顺手统一入口」改回去。

## 六、三读数（验证口径）

| 读数 | 命令/形态 | 结果 |
|---|---|---|
| 正向 | `CustomDaoHqlKotlinGutterLineMarkerProviderTest` 全类 | **12 tests / 0 failures** |
| 反向 | 把 `previewInfoFor` 改回 `locate(call)` | **恰 1 red**：`testKotlin_navigate取info_previewInfoFor必须能从调用表达式取到HQL`（其余 11 条仍绿） |
| 还原 | 改回 `locateCall` | **12 / 0 复绿**；四类回归同轮全绿 |

反向读数的意义：**恰 1 红**而不是「一片红」也不是「全绿」——一片红说明夹具坏了看不出方向，
全绿说明用例没接生产实现。只有恰红那条新用例，才证明判据钉在了正确的那一行上。

## 七、给后续的检查清单（可直接抄）

**报障进来（「点了没反应 / 弹未找到」）**

1. 先分清是「没反应（连通知都没有）」还是「有通知但没预览」——两者病根不同，别共用同一套排查。
2. 判 handler 有没有被调用：用**对称探针**（认领处 1 条 + handler 入口 1 条），
   **不要** `grep -c '<handler 类名>'`：体里没 LOG 时恒 0，而调试堆栈的 `at ...method$lambda$N` 行会被误计。
3. 用 `java.lang.Throwable` 打调试堆栈时，记住它会往日志里写 `at ...` 帧行——事后按类名 grep 会被它污染。

**看 locator 入口时**

4. 每个入口先问一句「我手上是**锚点 leaf** 还是**调用表达式**」：
   leaf → `locate(anchor)`；`KtCallExpression` → `locateCall(call)`。两个都接的入口不存在。
5. 传错入口的失败形态是**静默 null**，不会抛异常；看到「handler 进去了但结果永远是空」，
   先怀疑入参语义而不是数据。

**写门禁时**

6. 反向验证要改**生产实现**，且用例要**直接调用生产实现**（`internal` 可见性给测试用）。
   测试内联同义逻辑＝假绿。
7. 反向读数追求「恰 1 红」：多于 1 条红先查夹具，0 条红说明判据没钉住。

**调度时**

8. 一条结论如果建立在「某个计数为 0」上，先问「这个计数为 0 的期望值本来就该是 0 吗」。
   本次若早问一句，五环误判一秒都不会发生。
9. 结论未定案前不要连派多个执行者——`Generation stopped` 这种失败不携带信息，
   会让「换个人再试一次」变成纯时间成本。

## 附：相关档

- 计划册（已就地状态修正）：`docs/开发计划/20261205-1610-T-KotlinGutterPointerInvalid-点击时SmartPointer失效致handler零调用-开发计划.md`
- 教训账本：[L146](../LESSONS.md)（handler 调用判据）、[L147](../LESSONS.md)（`locate`/`locateCall` 入参语义）
- 同族前案：L144（同一能力多个入口）、L145（navigate 锚点形态归一）
- CHANGELOG：`[Unreleased] / Fixed`（T-KotlinGutterLocateMisuse）
