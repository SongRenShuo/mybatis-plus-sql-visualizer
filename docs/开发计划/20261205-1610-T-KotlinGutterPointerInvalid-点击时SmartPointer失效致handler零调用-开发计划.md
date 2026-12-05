# T-KotlinGutterPointerInvalid：Kotlin gutter 点击时 SmartPointer 失效致 handler 零调用

> ⚠️ **状态修正（2026-12-05 16:40）：标题中的「SmartPointer 失效」已被探针否证，根因尚未定案，见 §七 二次取证。**
> 「navigate 出现次数」原判据被证明无判别力（两侧 handler 体内均无日志，Java 那 7 次是调试堆栈）。当前改走真机探针三分法定位，`claim hit` 已证实图标归属本 provider，`navigate hit` 待用户点验。

- 立项日期：2026-12-05 16:10
- 来源：真机验收（`2026.12.5-beta.4` 已发版后的 idea.log 计数；IDEA 243 平台）
- 等级：P1（图标与 tooltip 正常，点击链路整条不启动；beta.3 的形态归一修复未被真机证实生效）
- 范围：只改 `CustomDaoHqlKotlinGutterLineMarkerProvider` 的 marker 构造（SmartPointer 锚点）+ 定向测试；不动版本号、8 处发行物料、`update/update.json`、demo 仓

## 一、根因链（平台源码 + 真机日志双向取证，不再重新调查）

### 1.1 平台侧：`NavigateAction.actionPerformed` 静默 return

`com/intellij/codeInsight/daemon/NavigateAction.java`（243 平台源码）：

```java
@Override
public void actionPerformed(@NotNull AnActionEvent e) {
  if (myInfo.getNavigationHandler() != null) {
    MouseEvent mouseEvent = (MouseEvent)e.getInputEvent();
    T element = myInfo.getElement();                  // SmartPsiElementPointer.getElement()
    if (element == null || !element.isValid()) return; // ← 静默 return，不调 handler
    myInfo.getNavigationHandler().navigate(mouseEvent, element);
  }
}
```

`LineMarkerInfo.getClickAction()` 返回的就是 `myNavigateAction`（构造时已在 `LineMarkerInfo` 的 protected 构造器里 new 好）。所以**点击是否进到 handler，完全取决于 `getElement()` 那一刻 pointer 是否解析出有效 PSI**。

### 1.2 我们侧：marker 用 leaf 构造，pointer 指向易失效的 IDENTIFIER leaf

`CustomDaoHqlKotlinGutterLineMarkerProvider.getLineMarkerInfo(element)` 用平台回调的 `element`（`node.firstChildNode?.psi`，Kotlin `IDENTIFIER` leaf）直接构造 `LineMarkerInfo`。公开构造器内部走 `createElementRef(element, range)` → `SmartPointerManager.createSmartPsiElementPointer(element, file)`，指针在 PSI 重建后可能返回 null 或失效元素。

对照 Java 侧 `CustomDaoHqlGutterLineMarkerProvider` 锚 `PsiIdentifier`，真机点击正常；两侧前缀同为 `CustomDaoHql*`，但 handler 名不同，正好给日志计数做了天然分流。

### 1.3 真机日志读数（铁证）

| handler | idea.log 中 `navigate` 出现次数 | 点击表现 |
|---|---|---|
| `CustomDaoHqlKotlinNavigationHandler.navigate` | **0 次**（日常 IDEA + 多个沙盒会话，全部为 0） | 无预览、无通知 |
| `CustomDaoHqlGutterNavigationHandler.navigate` | **7 次** | 点击正常出预览 |

Kotlin 侧 hover 能出图标与 tooltip，说明 `getLineMarkerInfo` 认领与 tooltip provider 读取时 pointer 还有效；点击时 pointer 失效 → `NavigateAction` 静默 return → handler 从未被调用。beta.3 在 navigate 侧补的 `callExpressionForNavigation` 形态归一因此**根本没有执行机会**——修的是 handler 内部，故障在 handler 之前。

### 1.4 平台留给我们的口子

`LineMarkerInfo` 有 protected 七参构造器：

```java
protected LineMarkerInfo(SmartPsiElementPointer<? extends T> elementRef, TextRange range, Icon icon,
    Supplier<String> accessibleNameProvider, Function<? super T,String> tooltipProvider,
    GutterIconNavigationHandler<T> navHandler, Alignment alignment)
```

注：此构造器的 `accessibleNameProvider` 与 `tooltipProvider` 顺序与公开构造器**相反**，照公开构造器的实参顺序直接搬会编译/语义错位。

非 leaf 锚点只在 `createElementRef` 里 `LOG.warn`（unit test mode 才 `LOG.error`），且 protected 构造器**根本不走** `createElementRef` —— 不会因指向复合节点被平台拒绝。

## 二、修法

1. `getLineMarkerInfo` 的**认领入口不变**：仍只在平台回调的 leaf 上跑 `CustomDaoHqlKotlinLocator.locate(element)`，名字启发 + 内容正则的先后次序与 daemon 性能红线原样保留，零全文件扫描、零 resolve。
2. 构造 marker 时把锚点从「leaf 直接构造」换成「**自定义 SmartPsiElementPointer 指向稳定节点**」：
   - 稳定节点取 `CustomDaoHqlKotlinLocator.callExpressionOf(element)` 得到的 `KtCallExpression`（认领时已算过一次，零额外遍历）；取不到时退回 leaf，保证旧行为不退化；
   - 指针经 `SmartPointerManager.getInstance(project).createSmartPsiElementPointer(stable, containingFile)` 创建；
   - 用 `LineMarkerInfo<PsiElement>` 匿名子类调 protected 七参构造器；`T` 取 `PsiElement`（`KtCallExpression` 是其子类型）；
   - `range` 仍传 **leaf 的 `textRange`**，图标落点与 hover 高亮位置一字不差。
3. navigate handler 保持 beta.4 的 `callExpressionForNavigation` 形态归一原样，不回退；pointer 恢复出的 `KtCallExpression` 落在它的第一分支，直接认领。
4. 测试先行：新增「pointer 失效后 marker 仍可点击认领」正向用例 + 非 HQL 零认领反例；反向把构造改回 leaf 直接构造，新用例必须红；还原复绿。

## 三、明确不做

| 不做 | 理由 |
|---|---|
| 改 `NavigateAction` / `LineMarkerInfo` 平台代码 | 平台源码只读取证，插件无权改；用 protected 构造器合规接入 |
| 回退 beta.4 的 `callExpressionForNavigation` | 形态归一对其它调用形态仍有价值，且与本修法正交 |
| 放宽 `getLineMarkerInfo` 的认领到复合节点 | daemon 性能红线：平台只回调 leaf，复合节点会触发性能告警/测试红 |
| 改 `kotlin-optional.xml` / language ID / 注册门禁 | beta.1~beta.3 已真机验好，hover 出图标即证据 |
| 改实体解析、HQL 提取、预览渲染、通知组 | 故障在入口（handler 零调用），产物链无缺陷 |
| 改版本号、8 处发行物料、`update/update.json`、建 tag、push、发版 | 用户统一处理；沙盒由用户自己验收 |

## 四、反向验证判据（必须实测）

| # | 操作 | 期望 | 实测读数 |
|---|---|---|---|
| 1 | 正向：新增 pointer 失效复现用例 + 既有 Kotlin provider 全类 | 全绿；marker 锚点稳定有效、handler 非 null、模拟平台点击能认领 | 待回填 |
| 2 | 反向：marker 构造临时改回「leaf 直接构造」（公开构造器） | 新增指针用例必须红；既有认领/反例仍绿 | 待回填 |
| 3 | 还原构造后复跑 | 复绿 | 待回填 |
| 4 | 回归：`CustomDaoHqlKotlinGutterLineMarkerProviderTest` + `LineMarkerProviderRegistrationTest` + `ConvertToSqlActionKotlinDaoHqlTest` | 全绿，beta.1~beta.4 各入口零回归 | 待回填 |
| 5 | 门禁：`python -I dev-support/check-lessons-ids.py`、`check-changelog-entry-length.py --strict` | L146 未占用→写入后连续；Unreleased 新条目 ≤120 字 | 待回填 |

反向改动一律还原后再提交；`git status` 与 `git diff --cached` 提交前复核，防止夹带发行物料。

## 五、验收清单

- [ ] 计划登记 + `docs/索引/开发计划.md` 时间倒序登记
- [ ] 测试先写：pointer 失效复现 + navigate 认领 + 非 HQL 反例；反向三读数（正向绿 / 反向红 / 还原绿）
- [ ] 实现：protected 七参构造器 + 指向 `KtCallExpression` 的自定义 SmartPointer，range 用 leaf
- [ ] `getElement()` 在点击时非 null 且 `isValid`（测试读数证明）
- [ ] 三个回归类同轮全绿
- [ ] L146 写入 + 同主题经验总结追加 + CHANGELOG `[Unreleased]` Fix 一条（≤120 字）
- [ ] `git commit`（中文 message）；未 push / 未建 tag / 未改版本号 / 未动发行物料

## 六、变更记录

- 2026-12-05 16:10 立项：平台 `NavigateAction` 源码静默 return + idea.log Kotlin handler 0 次 / Java handler 7 次双向取证；方案、性能红线与不做项定稿；立项时 `check-lessons-ids` 读数：条目 145 / 最大 L145 / PASS ⇒ L146 未占用。

## 七、二次取证（2026-12-05 16:40）：原判据被推翻，根因未定，改走真机探针

### 7.1 「navigate 出现次数」这一判据本身是错的

立项时把 `grep -c CustomDaoHqlKotlinNavigationHandler.navigate` 当作「handler 是否被调用」的判据，实测后证明它**不具备判别力**：

| 事实 | 取证 |
|---|---|
| Kotlin handler 的 `navigate` 体内**没有任何日志语句** | 读 `CustomDaoHqlKotlinGutterLineMarkerProvider.kt` L73-89 全文确认 |
| Java handler 的 `navigate` 体内**也没有日志语句** | 读 `CustomDaoHqlGutterLineMarkerProvider.kt` L103-113 确认 |
| 旧日志里那 7 次 `CustomDaoHqlGutterNavigationHandler.navigate` 是**调试堆栈** | 上下文为 `java.lang.Throwable: createEditor path`（插件自发打印，非异常），紧随 `[T-PreviewFast] request→dialog: 688ms` / `[M36] createEditor: len=153`，是**成功链路** |

⇒ 「Kotlin 0 次 / Java 7 次」既不能证明 Kotlin handler 未被调用，也不能证明 Java handler 被调用。**原判据作废，「pointer 失效」的根因判定随之失去证据支撑。**

### 7.2 SmartPointer 失效假设被探针否证

`SmartPointerProbeTest`（临时）在 IU-243 测试环境实测：`IDENTIFIER` leaf 指针在「尾部 append / 调用点前插入 / 整文件 setText」三种改动后**全部仍解析出有效元素**（`LeafPsiElement/true`）。虽然测试环境不等同真机 daemon 时序，但足以说明「leaf 指针必然失效」不成立，不能据此定案。

### 7.3 代码链路前置条件全部成立（新增门禁用例，已转正）

在 `CustomDaoHqlKotlinGutterLineMarkerProviderTest` 新增两条并**全绿**：

- `testKotlin_点击前置条件_handler与clickAction与有效锚点三者齐备`：`marker.navigationHandler != null`、`createGutterRenderer().clickAction != null`、`marker.element` 非 null 且 `isValid`——即平台 `NavigateAction.actionPerformed` 的三道门在本环境全部放行。
- `testKotlin_同锚点图标归属_本provider认领且Wrapper链不认领`：同一 leaf 上 `SqlGutterLineMarkerProvider` 返回 null（其 `WrapperAnchorDetector` L86 对 Kotlin 文件直接 fail-closed），排除「图标其实是 Wrapper 链画的」。

### 7.4 注册链复核：完整

`plugin.xml:665` `<depends optional="true" config-file="kotlin-optional.xml">org.jetbrains.kotlin</depends>`；沙盒 jar 内 `META-INF/kotlin-optional.xml` 存在且两个 Kotlin provider 均注册。注册侧无缺口。

### 7.5 改走真机探针（三分法）

原判据不可用、测试环境无法复现真机分派，故在代码内埋两个**对称探针**（仅取证版，随结论一并移除）：

| 探针 | 位置 | 证明什么 |
|---|---|---|
| `claim hit` | `getLineMarkerInfo` 认领成功处（前 3 次限流） | provider 真的被 daemon 调用并认领了图标 |
| `navigate hit` | `navigate` 入口第一行 | 平台真的把点击分派给了我们的 handler |

三分判定：`navigate hit` 不出现 ⇒ 平台未分派（`getElement()` 失效或未走 `NavigateAction`）；出现但无预览 ⇒ handler 已调、故障在下游 HQL 提取；出现且有 `[T-PreviewFast]` ⇒ 原判据误导，链路本就通。

**当前读数**：`claim hit = 2`（`LeafPsiElement text=findByQuery`，证明图标归属本 provider）；`navigate hit = 0`、`[T-PreviewFast] = 0`（用户尚未点击 / 或点击未分派，待用户点验）。

### 7.6 真机点击实测（2026-12-05 16:45）：点击分派**完全正常**，故障在 handler 内部

用户在 `beta.4`+探针版沙盒点击 3 次，日志读数：

```
16:45:27,217  navigate hit: eltClass=LeafPsiElement valid=true text=findByQuery
16:45:27,939  navigate hit: eltClass=LeafPsiElement valid=true text=findByQuery
16:45:28,517  navigate hit: eltClass=LeafPsiElement valid=true text=findByQuery
```

**三次点击全部进到 `CustomDaoHqlKotlinNavigationHandler.navigate`，`elt` 有效（`valid=true`），文本正是 `findByQuery`。** 用户截图同步佐证：右下角弹出两条「未在关联处找到可预览的 SQL 源」，正是 `navigate` 内 `SqlPreviewService.showResult(project, null)` 发出的。

⇒ **结论翻转**：
1. 平台点击分派、`SmartPointer` 恢复、`getClickAction()` 全部正常，「点击不分派」不成立；
2. `navigate` 进来了但 `callExpressionForNavigation(elt)` 返回 null（或下游 `locate`/`previewCustomDaoHqlInfo` 返回 null），走 `showResult(project, null)` ⇒ 弹「未找到 SQL 源」；
3. 立项标题「SmartPointer 失效致 handler 零调用」**整条被证伪**——handler 从未零调用，是「调用了但取不到 HQL」；
4. beta.3 补的 `callExpressionForNavigation` 形态归一**确实执行了**，但在此真机形态下仍未归一出 `KtCallExpression`。

**下一步**：已装入细探针（`detail:` 打 parent 链 / `callExprOf` / `call` / `locateCall`；`preview:` 打 `info` / `result`），一次点击即可定位到具体断点。根因定案后再改代码，避免又一次基于错误假设的修复。

### 7.7 根因定案（2026-12-05 16:54）：`locate` / `locateCall` 入参语义误用

细探针真机读数（三次点击完全一致）：

```
navigate hit: eltClass=LeafPsiElement valid=true text=findByQuery
detail: parentClass=KtNameReferenceExpression parentText=findByQuery callExprOf=KtCallExpression call=true locateCall=true
preview: info=false hql=null
preview: result=false sql=null
```

**逐层排除后落在最后一行**：

| 检查项 | 读数 | 结论 |
|---|---|---|
| 平台点击分派 | `navigate hit` 有 | ✓ 正常 |
| anchor parent 链 | `parentClass=KtNameReferenceExpression` | ✓ 完好，非 stale |
| `callExpressionForNavigation` 归一 | `call=true` | ✓ 成功得到 `KtCallExpression` |
| `locateCall(call)`（EDT 上，探针直调） | `locateCall=true` | ✓ 能取到 |
| **`locate(call)`（生产代码实际调用）** | `info=false` | ✗ **断点** |

**根因**：`navigate` 内写了

```kotlin
val info = CustomDaoHqlKotlinLocator.locate(call)   // ← call 是 KtCallExpression
```

而 `locate(anchor)` 的入参语义是**锚点 leaf（方法名标识符）**：

```kotlin
fun locate(anchor: PsiElement): CustomDaoHqlInfo? {
    val call = callExpressionOf(anchor) ?: return null   // ← KtCallExpression.parent 是 KtDotQualifiedExpression
    return locateFromCall(call)
}
```

`KtCallExpression.parent` 是 `KtDotQualifiedExpression`（`commonDao.findByQuery(...)` 的外层），
不是 `KtNameReferenceExpression` ⇒ `callExpressionOf` 必然返回 null ⇒ `locate(call)` 恒为 null。

⇒ `navigate` 走进 `showResult(project, null)` ⇒ 用户看到「未在关联处找到可预览的 SQL 源」。
点击分派、归一、handler 调用**全程正常**，故障是纯粹的方法语义误用。

**为什么单测没抓到**：既有用例 `testKotlin_navigate锚点四形态_均归位到同一调用并可预览`
只断言 `callExpressionForNavigation` 的归一结果，并直接用 `locateCall(normalized)` 取 info——
测试自己写对了 API，而生产 handler 写错了，所以测试全绿、真机全红。

### 7.8 修复与验证读数

**修复**：`locate(call)` → `locateCall(call)`，并抽成 companion 函数
`internal fun previewInfoFor(call: KtCallExpression): CustomDaoHqlInfo?`，handler 与测试共用
（否则测试内联的 `locateCall` 无法守住生产实现）。

**新增守护用例**：`testKotlin_navigate取info_previewInfoFor必须能从调用表达式取到HQL`
——直接调 `previewInfoFor`，并 `assertNull(locate(call))` 钉死两者语义差异。

| # | 操作 | 读数 |
|---|---|---|
| 1 | 正向（修复后跑本类） | 12 tests，BUILD SUCCESSFUL |
| 2 | 反向（`previewInfoFor` 临时改回 `locate(call)`） | 12 tests, **1 failed** —— `testKotlin_navigate取info_previewInfoFor必须能从调用表达式取到HQL` |
| 3 | 还原后复跑 + 四类回归 | BUILD SUCCESSFUL（Kotlin/Java gutter + 注册门禁 + ConvertToSql） |

探针已全部移除（沙盒 jar 内 `T-KotlinGutterClickProbe` 计数 = 0）。
