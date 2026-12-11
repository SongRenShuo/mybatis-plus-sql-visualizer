# T-HqlCallSiteDoubleIcon —— 打开「调用处也显示预览图标（上一层）」后，第 62 行出现两枚重复图标

- **日期**：2026-12-10 17:00
- **编号声明**：本册新占 **D327**（`grep -rl "D327" docs src buildSrc` 实测 **0 命中**；D326 已被 `20261210-1315-T-SourceProbe262-…` 占用）。
- **来源**：2026-12-10 用户真机反馈（IDEA 2024.3.7.1 沙盒 + 集成分支构建）：设置页打开「在调用处也显示预览图标（上一层）」（`PluginSettings.State.callSiteSqlPreviewEnabled`）后，`WmsBookingLookupSupport.java` 第 62 行出现**两枚**一样的 SQL 预览图标。
- **基线**：`master` @ `1842da7b9`（工作树干净）。
- **状态**：**已定位·待实施**（根因有平台源码级证据，见 §二/§三）。
- **关联**：
  - `20261209-1715-T-HqlPassthroughPreview-HQL经helper透传零图标-开发计划.md`（券1/券2 两通道本体，本单是它的**回归**）；
  - `../验收文档/20261210-0950-2026.12.10之后主分支增量-UI验收文档.md` §B1（「同一行出现两枚图标 → 失败（家族守卫必须互斥）」的读数口径出处）；
  - `20261008-1302-T-GutterDupFreeze-MP链假HQL锚点重复图标与单击冻结-开发计划.md`（本仓「同行双图标」第六轮；该册已登记「逐对打补丁、无全局不变量」的结构性风险）。

---

## 零、结论速览

1. **第二枚图标是券2（`HqlForwardedCallSiteGutterLineMarkerProvider`）自己多产的，不是别的 provider。**
   平台每次高亮 pass 把文件元素按「可见区 / 脏区」拆成 `inside()` 与 `outside()` **两次**调用
   `provider.collectSlowLineMarkers(elements, result)`（`LineMarkersPass.java:104-114` → `:222`）；
   券2 的慢趟**不看 `elements` 内容，而是用局部 `scannedFiles` 去重后整文件扫一遍**
   （`HqlForwardedCallSiteGutterLineMarkerProvider.kt:118-125`）。`scannedFiles` 是**每次调用一个**
   局部 `HashSet`，于是两次调用各扫一遍全文件、各给同一个 `oneOrThrow` 调用产出一枚
   `LineMarkerInfo`，两枚都锚在**同一个方法名 leaf**（`oneOrThrow`，`:140`）上。
2. 两枚不会被平台合并：`mergeLineMarkers` 只合并 `MergeableLineMarkerInfo`，普通 `LineMarkerInfo`
   原样 `result.add(marker)`（`LineMarkersPass.java:130-141`）⇒ 同一 anchor 上的两枚都进 gutter ⇒ 两枚图标。
3. 券1（定义处，`getLineMarkerInfo` 快趟）不受影响：快趟是**逐元素**回调，每个 leaf 只会出现在
   `inside` / `outside` 之一里，所以第 50 行恰好 1 枚——这正是用户看到的「50 行 1 枚、62 行 2 枚」。
4. **修法（推荐 A）**：把券2 的慢趟改成**逐元素认领**（对齐 `IbatisCallSiteTargets.candidateCall` 的
   O(1) 元素门），删掉「整文件扫描 + `scannedFiles`」。每个 leaf 每趟只出现一次 ⇒ 每个 anchor 每趟恰 1 枚；
   成本反而下降（现状每趟把全文件扫两遍）。
5. **影响面**：改 1 个生产文件（券2）+ 1 个测试类；`plugin.xml`、设置项、分组、券1、其余 23 个
   provider 全不动。总闸/组显隐/通道开关语义不变。

---

## 一、问题与边界

### 1.1 真机读数（验收文档 §B1 表，逐行）

文件：`mybatis-plus-sql-visualizer-demo/jpa-hibernate-demo/src/main/java/cn/song/jpademo/service/impl/WmsBookingLookupSupport.java`

| 行 | 内容（实测） | 期望（§B1） | 修复前实测 |
|---|---|---|---|
| **50** | `public WmsDockBooking getBooking(String status, String field, boolean required, int max, Long warehouseId) {` | 券1：**1 枚** | **1 枚**（正确） |
| **62** | `return oneOrThrow(field + "[" + status + "]", hql,` | 券2：**1 枚** | **2 枚（缺陷）** |
| 51 | `checkText(status, field, required, max);` | 0 枚 | 0 枚 |
| 78 | `getBookingInline` 方法名行 | 0 枚（同语句让位，回归红线） | 0 枚 |
| 86 | `commonDao.findByQuery(hql, …)`（`getBookingInline` 内） | 1 枚（旧版就有） | 1 枚（`CustomDaoHql` 通道） |
| 105 | `private <T> T oneOrThrow(…)` 声明行 | 0 枚 | 0 枚 |
| 106 | `commonDao.findByQuery(hql, names, values)`（`oneOrThrow` 内） | 允许 0 枚（首参是形参） | 0 枚 |
| 全文件 | 同一行出现两枚图标 | **失败**（家族守卫必须互斥） | **失败（62 行）** |

> 第 62 行是**唯一**一条「同一行两枚」的违规；其余 6 行读数与 §B1 逐条一致。这排除了「整片区域重复」
> （例如整个 provider 被注册两次）的假设，指向「**单个 anchor 被同一 provider 产出两次**」。

### 1.2 边界（本单不碰）

- 不改变「50 行 1 枚 / 62 行 1 枚」的**目标读数**，只把 62 行从 2 降回 1。
- 不动券1 的判据与让位语义（50 行现在是对的，动了就是新风险）。
- 不动「62 行点开与 50 行点开是同一条 SQL」的预览口径（§B2）。
- 不开新的设置项/分组；`callSiteSqlPreviewEnabled` 仍是券2 的唯一通道开关（默认关）。

---

## 二、复现证据

### 2.1 平台侧：慢趟 provider 每趟被调用**两次**（决定性证据）

平台基线 = `intellijIdeaUltimate("2024.3.7.1")`（`build.gradle.kts:157`），源码取自
`~/.gradle/caches/…/ideaIU-2024.3.7.1-sources.jar`（真源码，不是文档）：

| 位置 | 代码 | 含义 |
|---|---|---|
| `LineMarkersPassFactory.java:46-47` | `priorityBounds = expandRangeToCoverWholeLines(document, visibleRange)`；`restrictRange = expandRangeToCoverWholeLines(document, dirtyTextRange)` | `priorityRange`＝**当前可见区**（整行对齐）；`restrictRange`＝**脏区**（首次打开＝整个文件） |
| `LineMarkersPass.java:104` | `Divider.divideInsideAndOutsideInOneRoot(root, restrictRange, priorityBounds, elements -> { … })` | 把文件元素切成 inside/outside |
| `LineMarkersPass.java:108` | `queryProviders(elements.inside(), root, providersList, …)` | **第 1 次** |
| `LineMarkersPass.java:114` | `queryProviders(elements.outside(), root, providersList, …)` | **第 2 次** |
| `LineMarkersPass.java:222` | `provider.collectSlowLineMarkers(elements, slowLineMarkers);` | 慢趟 provider 在上述**两次**里各被调一次 |
| `Divider.java:150-160` | 元素在 `restrictRange` 内且 `containsRange(priorityRange, start, offset)` → `inside`，否则 → `outside` | outside ＝「在脏区内、但不在可见区」的元素 |
| `LineMarkersPass.java:130-141` | `mergeLineMarkers`：只有 `MergeableLineMarkerInfo` 进 `sameLineMarkers` 合并，其余 `result.add(marker)` | 普通 `LineMarkerInfo` **不去重** |

**读数结论（可复核）**：
- 首次打开 120 行的 demo 文件、视口只显示前若干行时，`restrictRange`＝整文件、`priorityRange`＝可见区
  ⇒ `outside()` **非空**（含第 62 行的叶子）⇒ 券2 被调两次。
- 每次调用里，券2 都从头扫**整个文件**，所以两次都会给 `oneOrThrow`（第 62 行）各产 1 枚 ⇒ **2 枚**。
- 若文件短到全部可见（`outside()` 为空），券2 第二次调用在 `:108 if (elements.isEmpty()) return` 提前返回
  ⇒ 只有 1 枚。**这就是「单测/小夹具全绿、真机长文件才红」的原因，也是缺陷表现为「时有时无」的原因**
  （增量 pass 的脏区若全在可见区内，`outside` 为空，也不重复）。

### 2.2 券2 侧：代码路径（`HqlForwardedCallSiteGutterLineMarkerProvider.kt`）

| 行 | 代码 | 判据 |
|---|---|---|
| `:104` | `override fun collectSlowLineMarkers(elements, result)` | 唯一的产出面（`:102` 快趟恒 `null`） |
| `:108` | `if (elements.isEmpty()) return` | 空列表早退（`outside` 为空时靠它救场） |
| `:118` | `val scannedFiles = HashSet<PsiFile>()` | **每次调用新建**的去重集（不是 per-pass） |
| `:119-125` | `for (element in elements) { … if (!scannedFiles.add(file)) continue; for (call in PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression::class.java)) { createMarker(call, index)?.let(result::add) } }` | **忽略 `elements` 内容**，整文件扫全部 `PsiMethodCallExpression` |
| `:135` | `private fun createMarker(call, index): LineMarkerInfo<*>?` | 一个调用 → 至多一枚（本身无重复） |
| `:138` | `if (CustomDaoHqlLocator.locate(call) != null) return null` | **让位门**（只针对「别人已认领」，见 §三.2） |
| `:140` | `val anchor = call.methodExpression.referenceNameElement as? PsiIdentifier ?: return null` | 锚点＝`oneOrThrow` 这个方法名 leaf |

调用链（第 62 行这一枚）：

```
平台 pass（脏区＝整文件）
 ├─ queryProviders(elements.inside())   → 券2.collectSlowLineMarkers(inside)
 │     scannedFiles={Demo.java} → collectElementsOfType(file) → oneOrThrow 命中 → +1 marker
 └─ queryProviders(elements.outside())  → 券2.collectSlowLineMarkers(outside)   ← 第二次
       scannedFiles={Demo.java}（新集合）→ collectElementsOfType(file) → oneOrThrow 又命中 → +1 marker
 ⇒ 同一 anchor leaf（`oneOrThrow`）2 枚 LineMarkerInfo（非 Mergeable，不合并）⇒ 2 枚图标
```

### 2.3 为什么现有守卫用例全绿（实测：11/0/0 与 9/0/0）

实测（本单取证跑）：`HqlForwardedCallSiteGutterLineMarkerProviderTest` **11 tests / 0 failures / 0 skipped**；
`HqlDefinitionSiteGutterLineMarkerProviderTest` **9 / 0 / 0**。

| 缺什么 | 用例名 | 现状 |
|---|---|---|
| **缺「平台两次调用」的驱动** | `HqlForwardedCallSiteGutterLineMarkerProviderTest#test用户形态_拼接HQL经泛型helper_调用行1枚`（`:138` 断言） | 它的 `markers()` 辅助（`:108`）把整文件元素喂给 provider **一次**，断言 `markers.size == 1`。平台只调一次 ⇒ 这条断言在真机契约下**永远看不到第二次调用的产出** |
| **缺「同一 anchor leaf 上 LineMarkerInfo 总数」口径** | 同上（以及 `#test通道开关打开_1枚`、`#test形参下标缓存_只缓存正结果`） | 只数「**本 provider 一次调用**的产出」，没数「同一 anchor leaf 在一次高亮中的总数」，也没有第二个 provider 参与 |
| **缺真实多 provider 链路** | `HqlDefinitionSiteGutterLineMarkerProviderTest` 全部 9 例 | 直接 `HqlDefinitionSiteGutterLineMarkerProvider().getLineMarkerInfo(leaf)` 逐 leaf 调用；快趟无 inside/outside 分裂问题，天然测不出 |
| 唯一 `doHighlighting()` 级 gutter 用例不覆盖 | `MapperPreviewDaemonOrderTest#test真实daemon列表_方法行两枚顺序_预览在前且跨轮稳定` | 夹具是 **3 行** `interface UserMapper`（整文件可见 ⇒ `outside` 恒空），且只按 tooltip 数「本 provider 的两枚」 |
| 注册面只证明「注册过」 | `LineMarkerProviderRegistrationTest` | 只核对 `implementationClass` 在描述文件里出现、`language` 对得上；该类 KDoc 自己写明「绝大多数直接 `new Provider()`，不证明它在真机上被注册过」 |
| 真实语料门也只起单 provider | `DemoCodeNamingReproAnchorTest`（`providers = listOf(CustomDaoHqlGutterLineMarkerProvider())`） | 读 demo 仓真文件，但只驱动 1 个 provider |

**结论**：缺口不是「漏了一条断言」，而是**缺一类测试驱动形态**——
「按平台契约把同一文件元素拆两次喂给同一个慢趟 provider，再数同一 anchor leaf 上的 marker 总数」。
现有全部 gutter 用例（含 `doHighlighting()` 那一条）都不覆盖「同一个 provider 在一个 pass 里被调两次」。

### 2.4 其它候选逐一排除（都有代码位置）

| 候选 | 结论 | 判据（file:line） |
|---|---|---|
| **① 券2 对同一 `PsiMethodCallExpression` 产 2 枚** | **成立**（但机制是「两次调用各扫一遍」，不是「一次扫描产出两枚」） | `collectElementsOfType`（`:122`）每个节点只返回一次；`createMarker`（`:135`）每调用一枚；`scannedFiles`（`:118`）只挡「同一次调用内的多个元素」——**两次调用各自新建** |
| ② `IbatisCallSitePreviewLineMarkerProvider` 认领 `oneOrThrow(...)` | **不成立** | ①`IbatisCallSiteTargets.candidateCall:101` 要求**必须有限定符**（`ref.qualifierExpression == null` → null），第 62 行是**裸调用**；②`:103` 排除 `STATEMENT_ENTRY_METHODS`；③`scanStatements:172` 要求被调方法体里有「入口方法 + 首参字面量」，`oneOrThrow` 体内只有 `commonDao.findByQuery(hql, names, values)`（首参是形参）→ 空列表 |
| ②′ 「它的工程门是不是全项目判定」 | **是，确实是全项目**（结构性隐患，但不是本单的产出者） | `IbatisCallSitePreviewLineMarkerProvider.kt:142` `if (!projectHasIbatisProvider(project)) return` → `:617-621` `SqlMapNamespaceIndex.getAllSqlMapFiles(project).isNotEmpty()`。demo 仓是多模块工程且**确有 iBatis 语料**（`cust-big-demo/cust-order/src/main/resources/sqlmap/*.xml`，另有 `ibatis2-demo` / `ibatis-callsite-demo` 模块）⇒ 一旦用户打开多模块 demo 工程，G0 对**所有** Java 文件放行。只是 §② 的三道判据仍把它挡在第 62 行之外。**登记为 §八 风险 R-2 / §九 待拍板** |
| ③ `JpaGutterLineMarkerProvider` 挂到 `oneOrThrow` | 不成立 | 4 条锚点：`:67`/`:89` 都是 `method.nameIdentifier`（方法定义）；`:108` executor/QBE 名字门 + receiver 家族；`:128` Map 参数名字门（`MapParamsQueryLocator.isMapParamsMethodName`）。`oneOrThrow` 三条全不命中 |
| ③′ `HqlGutterLineMarkerProvider` | 不成立 | `:73` `element.text !in STANDARD_JPA_QUERY_METHODS`（仅 `createQuery`/`createNamedQuery`/`createNativeQuery`） |
| ③″ `CustomDaoHqlGutterLineMarkerProvider` | 不成立（且被反证） | 预筛 `passesTextPrefilter`：方法名须含 `query`/`hql`/`jpql`/`findbysql` 或 qualifier 是 DAO 后缀；`oneOrThrow` 名字不含、裸调用无 qualifier ⇒ 不进 `locate`。**反证**：若 `locate(oneOrThrow-call) != null`，券1 的让位门（`HqlDefinitionSiteGutterLineMarkerProvider.kt:158` 附近 `calls.any { locate(it) != null }`）也会让它让位，第 50 行就会是 0 枚——与实测 1 枚矛盾 |
| ③‴ `StringSqlMethodGutterLineMarkerProvider` | 不成立 | 锚 `method.nameIdentifier`（`:65`）→ 只会挂到**方法定义行**（50/105），不可能挂 62；且 `hasStringSqlCall`（`:118` 起）要求方法名 ∈ `JdbcTemplateMethodDetector.isStringSqlMethodCandidate`（`:90-92` JDBC 模板 ∪ DAO 字符串 SQL 名单），`oneOrThrow` 不在其中 |
| ③⁗ `JdbcTemplateSqlGutterLineMarkerProvider` | 不成立 | `:56` 名字门（同上白名单）+ 家族让位 + `hasStringLikeArg` |
| ④ `MapperMethodPreviewLineMarkerProvider` / `MapperJavaToXmlLineMarkerProvider` | 不成立 | 都要求宿主 `containingClass.isInterface`（`MapperMethodPreviewLineMarkerProvider.kt:74-76`；`MapperNavigationLineMarkerProviders.kt:245-247`），`WmsBookingLookupSupport` 是普通类 |
| ⑤ `CriteriaQueryGutterLineMarkerProvider` | 不成立 | 锚 `method.nameIdentifier`（`:52`） |
| ⑥ `AnnotationSql` / `Jpql` / `NamedQuery` / `HbmNamedQuery` | 不成立 | 锚 `@` token（`PsiJavaToken`）或 XML token |
| ⑦ `IbatisJavaToXmlLineMarkerProvider` | 不成立 | 要求 `call.methodExpression.referenceName in STATEMENT_ENTRY_METHODS` 且首参是字符串**字面量**（`:176-182`） |
| ⑧ `SqlGutterLineMarkerProvider`（Wrapper 族） | 不成立 | `WrapperAnchorDetector.anchorElement`：`oneOrThrow` 不在批量/CRUD/工厂/EasyQuery 任一注册表；第 62 行的 `hql`/`field` 是**实参引用**（`parent` 不是 `PsiVariable`），不构成场景 B |
| ⑨ `XmlSql` / `XmlInline` / `PagesXml` / `IbatisXmlGutter` / `IbatisXmlToJava` / `MapperXmlToJava` | 不成立 | 注册 `language="XML"`（`LineMarkerProviderRegistrationTest` 注册表逐条可核）或只锚 XML token |
| ⑩ `plugin.xml` 重复注册 | 不成立 | 券1 只在 `plugin.xml:333`、券2 只在 `:345`，各一条（`grep -n "codeInsight.lineMarkerProvider"` 25 条与注册表对账一致） |
| ⑪ 「同一个 HQL 的两个锚点之间缺共同仲裁」 | **属实，但它是另一个缺陷形态** | 券1 的让位是「body 内有无已认领 DAO 调用」，券2 的让位是「**本调用**是否已被 CustomDaoHql 认领」，两者**不是同一条判据的两端**；它们碰巧落在不同行（50/62）所以本单的重复不是它造成的。见 §三.2 / §四 候选 C |

---

## 三、根因（分层）

### 3.1 谁产出第二枚

**券2 自己**（`HqlForwardedCallSiteGutterLineMarkerProvider`），不是别的 provider。
产出面是慢趟 `collectSlowLineMarkers`（`:104`）；平台在一个 pass 内把它**调用两次**
（`LineMarkersPass.java:108` 与 `:114`，两次都落到 `:222`）；券2 每次调用都用**新的**局部
`scannedFiles`（`:118`）把**整个文件**再扫一遍（`:122`），因此同一个 `oneOrThrow` 调用被
`createMarker`（`:135`）评估两次、产出两枚 `LineMarkerInfo`，两枚锚点都是同一个
`call.methodExpression.referenceNameElement`（`:140`）。

一句话：**「按文件去重」的去重集生命周期是「一次 provider 调用」，而平台的契约是「一个 pass 内两次调用」——去重集比契约短了一级，于是重复。**

### 3.2 为什么让位门没拦住

券2 的让位门只有一条（`:138`）：
`if (CustomDaoHqlLocator.locate(call) != null) return null`
——语义是「**这个调用已经被 CustomDaoHql 通道认领**，我让位，避免同一方法名 leaf 双图标」。
它挡的是「**与别人**撞锚」，不是「**与自己**重复」：

- 第 62 行的 `oneOrThrow` 不是 DAO 调用（名字不含 `query/hql/jpql/findbysql`、裸调用无 qualifier），
  `locate` 恒 `null` ⇒ 门放行（这是**正确**的，它本来就该由券2 认领）；
- 门放行之后，同一 pass 的第二次调用**没有任何状态**能告诉券2「这一枚本 pass 已经产过了」——
  去重集是调用局部的，且没有任何 per-pass 标记（平台不向 provider 暴露 `passId`）。

所以加固「对向让位门」**不能**修本缺陷：它不是「别人抢占」，而是「自己重复」。这可能正是用户
问题清单里第 4 条的直觉方向，但根因在别处，必须按证据改（§四 候选 B 明确判为不充分）。

> 相关但独立的缺陷（**本单不修，登记**）：券1 与券2 的让位是**单向 + 不同判据**（券1 看「body 内
> 有无已认领 DAO 调用」，券2 看「本调用是否已被认领」），同一个 HQL 的两个锚点之间**没有共同仲裁**。
> 这次没暴露（两个锚点恰好在不同行），但它是 `20261008-1302-T-GutterDupFreeze` 已登记的
> 「逐对打补丁、无全局不变量」问题的延续。

### 3.3 为什么没有守卫

三层都缺：

1. **缺驱动形态**：没有任何用例按平台契约「拆两次喂同一个慢趟 provider」。现有 11 例券2 用例
   全部只调一次（`markers()` 辅助 `:108`）。
2. **缺计数口径**：所有断言数的是「**本 provider 一次调用的产出**」，没有一条数「**同一 anchor leaf
   在一次高亮里的 `LineMarkerInfo` 总数**」。这正是 §B1 表最后一行（「同一行两枚 → 失败」）要求的
   口径，但它在代码里没有对应断言。
3. **缺真机链路**：唯一 `doHighlighting()` 级用例（`MapperPreviewDaemonOrderTest`）的夹具是 3 行接口
   （`outside` 恒空），且只数两个指定 tooltip；`DemoCodeNamingReproAnchorTest` 虽读真语料，但只
   `new` 了单个 provider。**「假实现 / 单 provider 驱动」与「平台实际两次调用」不同构 ⇒ 假绿**
   （与 `20261210-1315-T-SourceProbe262` §九「fake 不与真平台同构 ⇒ 假绿」同型）。

---

## 四、设计

### 4.1 候选比较

| 编号 | 修法 | 是否修好本缺陷 | 成本/风险 | 结论 |
|---|---|---|---|---|
| **A** | **逐元素认领**：慢趟改为遍历 `elements`，对每个「方法调用名 leaf」跑 O(1) 元素门 → `createMarker`；删除 `scannedFiles` 与整文件 `collectElementsOfType` | **是**。每个 leaf 在一个 pass 里只出现在 `inside` 或 `outside` 之一 ⇒ 每个 anchor 恰 1 枚 | 改 1 个函数 + 1 个私有门函数；成本**下降**（现状每趟全文件扫 2 遍，改后按 leaf 过滤 + 只对候选 resolve）；对齐既有 `IbatisCallSiteTargets.candidateCall` 范式 | **推荐** |
| B | 让位门补「本行已被券1/别人认领」的对向判据 | **否**。第二枚是券2 自己产的，没有「别人」可让 | 低 | **不充分**（可作未来统一仲裁的一部分，但不能单独修本单） |
| C | 统一仲裁层：per-pass「claim registry」，所有 HQL 家族 provider 产出前登记 anchor，重复即丢弃 | 是 | 平台不暴露 `passId`；跨 pass 的陈旧登记会把图标「粘性吞掉」（下一次 pass 不产出 ⇒ 图标消失）。需要引入「结构版本 + TTL」并重跑全部 gutter 语义用例（N7「不给已删目标续命」同族） | **本轮不做**，登记为根治方向（§七/§九） |
| D | 把券2 的 marker 改成 `MergeableLineMarkerInfo` | 表面是 | `mergeLineMarkers` 按**行**合并（不是按 anchor），会把同一行上**别的 provider** 的图标也并进来、tooltip/导航语义被合并改写；且 `MergeableLineMarkerInfo.merge` 的 `passId` 语义与「同一语句两个入口」不一致 | **不做** |

### 4.2 推荐方案 A 的具体形态

```kotlin
override fun collectSlowLineMarkers(elements, result) {
    if (elements.isEmpty()) return
    // …四道开关/分组门保持原样（F36 单次取 state）…
    val project = elements.first().project
    val index = project.getService(HqlForwardedParamIndex::class.java)
    // 平台契约：一个 pass 内本函数会被调用两次（inside / outside，LineMarkersPass:108/:114）。
    // 每个 leaf 只出现在其中一次 ⇒ 逐元素认领天然幂等，禁止再用「整文件扫描 + 调用级去重集」。
    for (element in elements) {
        val call = candidateCall(element) ?: continue
        createMarker(call, index)?.let(result::add)
    }
}

/** O(1)、零 resolve 的元素门（形态照 IbatisCallSiteTargets.candidateCall:93-104）。 */
internal fun candidateCall(element: PsiElement): PsiMethodCallExpression? {
    val id = element as? PsiIdentifier ?: return null
    val ref = id.parent as? PsiReferenceExpression ?: return null
    if (ref.referenceNameElement !== id) return null      // 排除 qualifier / 实参里的同名标识符
    val call = ref.parent as? PsiMethodCallExpression ?: return null
    if (call.methodExpression !== ref) return null        // 必须是被调方法那个引用表达式
    return call
}
```

要点：

1. `candidateCall` 的判据必须与 `createMarker` 的锚点判据**逐字对齐**（`referenceNameElement`），
   否则会出现「候选漏 leaf ⇒ 图标变少」的新缺陷。加一条守卫用例钉住（§六 正例 3）。
2. 防御性去重：`elements` 理论上同一 leaf 不重复，但按 anchor 身份加一行 `HashSet` 去重（仅本次调用内）
   成本可忽略，且能挡住平台未来的形态变化——**不要**把它做成跨调用的静态容器（那就是候选 C 的坑）。
3. 保留 `if (elements.isEmpty()) return`、开关门、分组门、`enabledProvider` 门的**原有顺序**（热路径语义不变）。
4. 成本读数：`candidateCalls` / `resolveCalls` / `calleeBodyScans` 三个缝的语义不变（仍是「每候选一次预筛、
   真需要才 resolve」），但**每趟的候选基数从「全文件所有调用 × 2」降到「全文件调用各 1 次」**；
   `HqlForwardedCallSiteCostTest` 的读数应持平或更好，需回填（§五 步骤 4）。
5. 类 KDoc 补一段「平台两次调用契约」并引用 `LineMarkersPass:104-114` / `:222`，防止后人再把
   「按文件去重」写回来。

---

## 五、实施步骤

| # | 动作 | 文件 |
|---|---|---|
| 1 | 慢趟改逐元素认领：删 `scannedFiles`（`:118`）与整文件 `collectElementsOfType(file, …)`（`:122`），新增 `candidateCall` 元素门（`internal` 供单测），循环体改 `candidateCall(element)?.let { createMarker(it, index) }` | `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/HqlForwardedCallSiteGutterLineMarkerProvider.kt` |
| 2 | 类 KDoc 增「平台每 pass 两次调用（inside/outside）」段 + 引用平台源码行号；把「同一文件在 elements 里出现很多次…每文件只扫一趟」（`:117` 注释）改成「逐元素认领、不得整文件扫描」 | 同上 |
| 3 | 新增用例：①平台契约双趟（inside/outside 分两次喂，数同一 anchor 总数）；②单趟回归（现有 11 例保持）；③`candidateCall` 负例（qualifier leaf / 实参 leaf / 非 identifier）；④反向探针注释 | `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/HqlForwardedCallSiteGutterLineMarkerProviderTest.kt` |
| 4 | 回填成本读数（`HqlForwardedCallSiteCostTest` 的 180 枚 / resolve 180 / callee 扫 1 次等），确认无退化；若有变化按新读数写进本册 §六 | `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/HqlForwardedCallSiteCostTest.kt`（只读数，不改判据） |
| 5 | 定向跑：券1 9 例 + 券2 11+新例 + `HqlForwardedCallSiteCostTest` + `LineMarkerProviderRegistrationTest` + `IbatisGutterHotPathTest`（热路径词表）+ `compileKotlin`/`compileTestKotlin` | — |
| 6 | 真机验收：按 §B1 表逐行数（50=1 / 62=1 / 86=1 / 78=0 / 105=0 / 106=0 / 51=0），并把「滚动到文件中部再数一次」写进验收记录（复现条件依赖可见区） | `../验收文档/…-UI验收文档.md` §B1（回填读数，由作者统一登记） |
| 7 | 文档收口：LESSONS 一条（「慢趟 provider 必须逐元素认领；平台一 pass 两调」）——**由作者决定是否本轮落** | `docs/LESSONS.md` |

> **不改**：`plugin.xml`（注册不变）、`PluginSettings`、`GutterGroups`、券1、其它 23 个 provider、
> `HqlForwardedParamIndex`、`docs/索引/开发计划.md`（作者统一登记）。

---

## 六、验收用例

### 6.1 正例（必须绿）

| # | 用例 | 驱动 | 预期读数 |
|---|---|---|---|
| 1 | **平台契约双趟**：取夹具全部 leaf，按「可见区（前 N 行）/ 其余」切两份，**同一个 `result`** 里先后调 `collectSlowLineMarkers(inside)`、`collectSlowLineMarkers(outside)` | 两次调用（模拟 `LineMarkersPass:108/:114`） | `result.count { it.element === anchorLeaf(oneOrThrow) }` **== 1**；且 `result.size == 1` |
| 2 | 单趟回归（现有 `test用户形态_拼接HQL经泛型helper_调用行1枚`） | 一次调用（整文件元素） | 仍 **1** 枚（不得因改造退化） |
| 3 | `candidateCall` 完备性：夹具里**每个** `PsiMethodCallExpression` 的 `methodExpression.referenceNameElement` 都能被 `candidateCall` 认回 | 纯 O(1) 门 | 认回数 == 调用数；qualifier leaf / 实参 leaf（`hql`、`field`）/ 字面量 → `null` |
| 4 | 让位门不变（现有 `test让位_调用本身已被CustomDaoHql认领_0枚`） | 一次调用 | 0 枚 |
| 5 | 开关门不变（`test通道开关关闭_0枚` / `test通道开关打开_1枚`） | 一次调用 | 0 / 1 |
| 6 | 快趟红线（`test快路径getLineMarkerInfo恒null`） | 逐 leaf | 全 `null` |
| 7 | 成本缝：`HqlForwardedCallSiteCostTest` 三计数 | 一次调用 | `resolveCalls` ≤ 改造前（180）、`calleeBodyScans` ≤ 1、`candidateCalls` 不变或更少 |

### 6.2 反向探针（摘掉哪行判据必须恰红）

| # | 探针（在改造后的代码上临时做，跑完还原） | 必红的用例 | 预期读数 |
|---|---|---|---|
| P1 | 把慢趟改回「`scannedFiles` + 整文件 `collectElementsOfType(file)`」 | §6.1-1 平台契约双趟 | 同一 anchor **2** 枚（当前线上缺陷形态复现） |
| P2 | 把 `candidateCall` 的 `if (call.methodExpression !== ref) return null` 删掉 | §6.1-3 完备性/负例 | qualifier 或实参 leaf 被误认回（负例红） |
| P3 | 把 `createMarker` 的让位门 `if (CustomDaoHqlLocator.locate(call) != null) return null` 删掉 | §6.1-4 | 1 枚（应为 0） |
| P4 | 把 `if (elements.isEmpty()) return` 删掉 | —— | **不应红**（该行只是性能早退，不是判据；若它红了说明用例错误地依赖空列表语义） |

> P1 是本单的**核心反向探针**：它把「当前真机缺陷」变成一条确定性红用例，是修好的唯一可证伪判据。
> 留证放 `dev-support/reverse-probes/`（按仓内既有惯例）。

### 6.3 真机验收读数（必须逐行对）

| 行 | 期望 |
|---|---|
| 50 | 1 枚（券1） |
| **62** | **1 枚（券2）——本单唯一要修的读数** |
| 86 | 1 枚（正向对照，不得变） |
| 78 / 105 / 106 / 51 | 0 枚（不得变） |
| 同一行两枚 | 全文件 0 处 |

> 复现条件：文件比可见区长（或滚动到文件中部再数），因为重复依赖 `outside()` 非空。验收记录里要写明**视口状态**。

---

## 七、不做什么

1. **不**改券1（`HqlDefinitionSiteGutterLineMarkerProvider`）——50 行读数正确，动它只增风险。
2. **不**改 `plugin.xml` / 设置项 / 分组 / 默认值——本缺陷与注册无关（§2.4 ⑩ 已排除重复注册）。
3. **不**做「统一仲裁层 / claim registry」（候选 C）：平台不给 `passId`，跨 pass 陈旧登记会把图标吞掉，
   必须连同全部 gutter 语义用例一起设计，另立券。
4. **不**把券2 改成 `MergeableLineMarkerInfo`（候选 D）。
5. **不**改 `IbatisCallSitePreviewLineMarkerProvider` 的**全项目** G0 门（§八 R-2）：它不是本单产出者，
   且放开它会牵动 iBatis 真机语义（`SqlMapNamespaceIndex` 口径、iBatis2 支持），另立券。
6. **不**顺手重构 `HqlForwardedParamIndex` / 缓存键 / 成本缝语义。
7. **不**做「多层透传递归」（`20261209-1715` 的 D4 边界仍在）。
8. **不**新增设置项（沿用 `callSiteSqlPreviewEnabled`，与 `20261209-1715` D5 一致）。

---

## 八、风险

| # | 风险 | 概率/影响 | 处置 |
|---|---|---|---|
| R-1 | **逐元素门与 `createMarker` 锚点判据漂移**（门吃掉某个合法 leaf ⇒ 图标变少） | 中/中 | §6.1-3 完备性用例把「认回数 == 调用数」钉死；两处判据共用一个函数，禁止复制两份 |
| R-2 | **iBatis 调用处通道的 G0 门是全项目判定**（`:142` → `:617-621`），demo 多模块工程里有 `sqlmap/*.xml`（`cust-big-demo`）⇒ 该门对整个工程放行；一旦某天出现「带 qualifier 的透传调用」，会在 JPA 模块里被误认领 | 低（当前被 `candidateCall:101` 的「必须有限定符」+ `scanStatements:172` 的「入口方法+字面量」挡着）/ 中 | 登记（§九-2）。本单**不动**它，但把它写进「已知边界」 |
| R-3 | 成本读数变化被误判为退化 | 中/低 | 改造方向是**减少**扫描次数（全文件 ×2 → 每 leaf ×1）；读数回填到 §6.1-7，若涨了要查 `candidateCall` 是否退化成 resolve |
| R-4 | 平台契约跨版本漂移（253/262 的 `LineMarkersPass` 是否仍 inside/outside 两调） | 低/中 | 本单的修法（逐元素认领）在「一次调用」与「两次调用」下**都正确**（幂等），不依赖该契约的持久性；KDoc 只把它当「为什么必须幂等」的注释。262 侧只需回读一次 `LineMarkersPass` 确认（真机已装 2026.2） |
| R-5 | 测试里「可见区/脏区」切分是我方模拟，与真机 `Divider` 有细微差异 | 中/低 | §6.1-1 只依赖「两份不交叠的 leaf 列表」，不依赖 `Divider` 的具体边界；真机读数由 §6.3 兜底 |
| R-6 | 改造后 `outside()` 为空 / `inside()` 为空的边角 | 低 | `elements.isEmpty()` 早退保留；两份为空时本趟 0 枚（平台会重算），与现状一致 |
| R-7 | 与 `20261209-1715` §5.1 的成本基线对不上导致 CI 读数用例红 | 低/中 | 步骤 4 先跑 `HqlForwardedCallSiteCostTest` 再改断言；只回填读数，不改判据阈值语义 |

---

## 九、待拍板

1. **`candidateCall` 的可见性**：`internal`（供单测与未来复用，与 `IbatisCallSiteTargets` 同口径）还是 `private`？
   推荐 `internal`。
2. **iBatis 全项目 G0 门（R-2）**：本轮只登记，还是同单改成「按调用点文件所在模块是否有 sqlMap」？
   推荐**另立券**（牵动 iBatis 语义与索引口径，且与本单根因无关）。
3. **统一仲裁层（候选 C）**：是否登记为根治方向（延续 `20261008-1302-T-GutterDupFreeze` 的 R70 登记）？
   推荐登记、不在本轮做。
4. **LESSONS 条目是否本轮落**：内容建议「慢趟 provider 一律逐元素认领；平台一个 pass 会调用两次
   （inside/outside）；『按文件去重』的去重集不能是调用局部的」。
5. **真机验收是否要求「滚动到中部再数一次」**：重复依赖 `outside()` 非空，建议写进验收手册的复现条件。
6. **是否补一条 `doHighlighting()` 级真机链路用例**：若能在测试里控制 `HighlightingSession` 的可见区，
   可以再加一道；否则维持 §6.1-1 的确定性双趟用例（推荐后者，避免用例依赖测试视口大小）。

---

## 附：本次核实的取证清单（可复跑）

| 证据 | 命令/位置 |
|---|---|
| 平台两调契约 | 解 `ideaIU-2024.3.7.1-sources.jar` → `com/intellij/codeInsight/daemon/impl/LineMarkersPass.java:104-114`、`:222`、`:130-141`；`LineMarkersPassFactory.java:46-48`；`Divider.java:150-160` |
| 券2 慢趟整文件扫描 | `src/main/kotlin/…/ui/gutter/HqlForwardedCallSiteGutterLineMarkerProvider.kt:104-125`、`:135-140` |
| 券1 快趟锚点/让位 | `.../HqlDefinitionSiteGutterLineMarkerProvider.kt:62`、让位处 `calls.any { locate(it) != null }` |
| 注册唯一性 | `plugin.xml:333`（券1）/ `plugin.xml:345`（券2）；`LineMarkerProviderRegistrationTest` 注册表 |
| demo 现场行号 | `WmsBookingLookupSupport.java:50` / `:62`（`grep -n "getBooking\|oneOrThrow"`） |
| iBatis 全项目门 | `IbatisCallSitePreviewLineMarkerProvider.kt:142`、`:617-621`；`IbatisCallSiteTargets.kt:93-104`、`:172` |
| demo 工程 iBatis 语料 | `mybatis-plus-sql-visualizer-demo/cust-big-demo/cust-order/src/main/resources/sqlmap/*.xml` |
| 现有用例全绿 | `HqlForwardedCallSiteGutterLineMarkerProviderTest` 11/0/0、`HqlDefinitionSiteGutterLineMarkerProviderTest` 9/0/0（本单实测） |
---

## 十、沙盒验收读数（2026-12-10 19:20，IDEA 2024.3.7.1 沙盒）

装置：`./gradlew runIde -PgifRobotServer=true --args="<demo>/jpa-hibernate-demo"`，沙盒 config 预置
`MpSqlVisualizerSettings.callSiteSqlPreviewEnabled=true`（**只改沙盒 config，不改仓库代码**），
窗口 1400×992，文件 `WmsBookingLookupSupport.java`。

| 位置 | 期望 | 实测 | 判据 |
|---|---|---|---|
| 第 **50** 行（`public WmsBookingDockBooking getBooking(...)`） | 1 枚（券1） | **1 枚** | 截图 `record/tmp/out/d327-window.png`，gutter 条带放大 5x 为 `d327-gutter-zoom.png` |
| 第 **62** 行（`return oneOrThrow(label: field + "[" + status + "]", hql,`） | 1 枚（券2） | **1 枚** | 同上；**用户报障形态「两枚」未复现** |

结论：**D327 沙盒通过**。像素判据另有一份读数（`probe_d327_d328.py` 的 blob 检测在暗色主题下对
`sqlGutter.svg` 的绿色描边不敏感，最终以**放大截图人工计数**为准，属技能「证据分级」里最高一级）。

未覆盖：滚动到文件中部使 `outside()` 非空这一条件由本次视口天然满足（62 行在屏内、55~70 行区间外仍有内容），
但未单独构造「outside 为空」的对照——该对照由 `test平台契约双趟` 用例在测试面覆盖。
