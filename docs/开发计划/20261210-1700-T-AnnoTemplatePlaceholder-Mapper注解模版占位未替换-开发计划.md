# T-AnnoTemplatePlaceholder —— 注解预览链拿到骨架却永不注入片段：`${ew.customSqlSegment}` 原样留在 SQL 里

- **日期**：2026-12-10 17:00
- **编号声明**：本册新占 **D328**（`grep -rl "D328" docs src buildSrc` 实测 **0 命中**；D327 已被 `20261210-1700-T-HqlCallSiteDoubleIcon-…` 占用，D326 被 `20261210-1315-T-SourceProbe262-…` 占用）。
- **来源**：2026-12-10 用户真机读数（面板逐字 + 横幅逐字），夹具 `accept/AnnoEwAcceptMapper.java` / `accept/AnnoEwAcceptService.java`。
- **基线**：`master` @ `1842da7b9`（工作树 clean，`git status --short` 空）。
- **状态**：**待实施**——根因已定（见 §三），修法待拍板（§九 D1–D6）。
- **关联**：`20261209-2336-需求池FR-0049-FR-0050-…`（**FR-0050 / D323 本体**；本册正是它 §八 **D6「Mapper 方法行那枚图标是否同步展开 → 下一批做」** 与 §六 末条「不在本期」的落地）、`20261210-0945-FR0050补充-Param常量引用-…`（D325，`ParamAnnotationName`）、`20261210-0330-真机GUI验收-FR0049-FR0050-经验总结`（沙盒 03:05 那次「过」的读数原文）、T-M26-B（`XmlEwResolver`）。

---

## 零、结论速览

1. **真机点的是 Mapper 方法上的「注解预览」图标，不是 Service 里的 wrapper 变量。** 走的链是
   `AnnotationSqlGutterLineMarkerProvider.kt:67` → `AnnotationSqlPreviewService.preview`（`ui/AnnotationSqlPreviewService.kt:79`）→ `previewLiteral(:119)` → `buildResult(:268)`。
   **D323 的注解模版接线从来没有接到这条链上**——它接的是 `SqlPreviewService.preview` 的 wrapper 分支（`ui/SqlPreviewService.kt:601`）。
2. **一句话根因**：`AnnotationSqlPreviewService.buildResult` 在 `ui/AnnotationSqlPreviewService.kt:285` 调
   `AnnotationSqlParser().parse(sql, kind, paramTypes.keys.toList(), staticValues, paramTypes)`——**第 6 参 `extraBindings` 缺省为空表**；
   而 `${ew.customSqlSegment}` 的**唯一片段来源** `resolveEwPlaceholders → XmlEwResolver.resolve`（`ui/XmlPreviewService.kt:385`）
   全仓**只有 XML 链一个调用点**（同文件 `:135`）。⇒ 注解链上 `ew` 只是个空 `MockObject`（`xml/XmlPreviewModel.kt:345` 的 `putAll` 收到空表），
   属性取不到 ⇒ `xml/TextSqlNode.kt:52` 记「求值为空」、`:56` 把占位渲染成 `{{ew.customSqlSegment}}`。
3. **「列清单对」与「占位没替换」是同一行代码的两个面**，不是巧合：注解链把**注解文本整条当 SQL** 渲染（骨架即全部），
   所以列/别名/表名必然逐字来自注解；也正因为它**没有任何片段可注入**，占位必然落空。缺的不是渲染能力，是**片段来源**。
4. **H1（变量名反推失败）证伪为本次根因，但它的分支真实存在**：`ui/SqlPreviewServiceEnhancements.kt:565`
   用 `PsiTreeUtil.getParentOfType(anchor, PsiMethod, false)` 取「锚点所在方法」，`:573` 再
   `collectElementsOfType(method, PsiMethodCallExpression)` 扫**方法体**——锚点若落在 **Mapper 方法声明**（无 body），候选调用恒空 ⇒ 模版恒 `null`。
   本次真机是另一条链，压根没执行到这 60 行。
5. **H2（调用点解析失败）证伪为本次根因**：`XmlEwResolver` 本次**一次都没被调用**（唯一调用点在 XML 链）。
   旁证：真机横幅是**单条**（`panel.banner.renderFailed`，`bundles:1723`；多来源合并会走 `renderFailedMulti`「共 N 条」，`:1729`），
   而 `XmlEwResolver` 的每个失败分支都会 `warnings +=` 一句（`:63/69/74/81/88`）——真走了这条链，横幅至少两条。
   **但它内部 3 处静默 `return emptyMap()`（`:97`/`:99`/`:103`）是真缺陷，必须同批修**（用户明确要求 UI 不许吞失败结果）。
6. **H3（面板分支优先序）部分证实**：`xml != null`（`ui/SqlPreviewPanelSqlView.kt:310`）确实在 `model != null`（`:371`）之前，
   状态行 `XML select: annotation` 也确实由该分支的 `xmlModel` 产出（`ui/SqlPreviewPanelResultView.kt:1009` 拼 `XML ${kind}: ${statementId}`，
   `id="annotation"` 来自 `xml/AnnotationSqlParser.kt:39`）。**但这个标签对两条路径没有区分力**（D323 模版路径同样产 `id="annotation"`），
   单独用它判「注解模版有没有参与渲染」会误判；本次 `result.previewModel == null`（注解链不产 `previewModel`），`:371` 分支根本没跑。
7. **沙盒过、真机不过的差异 = 锚点不同（点的是两枚不同 provider 的图标）**，不是 `@Param` 求值、不是工程模型、不是面板分支。逐条判据见 §二.4。
   沙盒断言口径（「列清单不是实体全列」）在两条链上**都成立**，因此结构性地区分不了两条路径——这正是它绿而真机红的原因。
8. **修法推荐 A**：给注解链补上「片段来源」一步——按注解所属 `PsiMethod` 反查调用处（`ReferencesSearch`）→ 取 wrapper 实参 → 生成片段 →
   作为 `extraBindings` 传进 `AnnotationSqlParser().parse`；同时把 `XmlEwResolver` 的失败从「静默 emptyMap」改成**带原因的 Resolution**，
   让「没找到调用」「实参不可用」「wrapper 生成失败」与「wrapper 无条件（合法空片段）」在 UI 上彻底分开（§四 R1/R2/R3）。

---

## 一、问题与边界

### 1.1 真机逐行读数（用户提供，逐字）

面板 SQL：

```
1 SELECT
2   id,
3   order_no,
4   status
5 FROM t_order t1 ${ ew.customSqlSegment }
```

横幅：

```
预览未完整还原 · 模版余下表达式 " ${ew.customSqlSegment}" 实参为空；MP 占位 "${ew." 当要实参数据；可检查参数值或调整条件勾选后点「刷新」重试。
```

状态行三枚：

```
方言: MySQL (提供已学数据源)     XML: select: annotation     无解析参数
```

期望产物：

```
select id, order_no, status from t_order t1 WHERE (order_no = ? AND status = 1)
```

夹具（真调用，不是只声明）：

```java
@Select("select id, order_no, status from t_order t1 ${ew.customSqlSegment}")
List<Order> query(@Param("ew") QueryWrapper<Order> qw);
// Service
qw.eq(orderNo != null && !orderNo.isEmpty(), "order_no", orderNo);
qw.eq("status", 1);
orderMapper.query(qw);
```

> **转录口径声明（必须先读）**：上面三处「逐字」里有 4 段字符串在本仓**任何分支**都检索不到命中——
> `模版余下表达式`（`git log --all -S` 全历史 0 命中）、`实参为空`（同上，无一处是本义）、`无解析参数`（最近真实串 `panel.param.none=无未解析参数`，`bundles:77`）、
> `提供已学数据源`（`git log --all -S"提供已学数据源"` **0 命中**；真实串是 `panel.meta.dialectStatus.module=模块已学数据源`，`bundles:185`）。
> 语义上它们 1:1 唯一对应：`xml/TextSqlNode.kt:52`（`模拟参数下表达式 ${…} 求值为空（MP 占位 ${ew...} 等需真实参数值）`）、
> `SqlPreviewPanelResultView.kt:1021-1024`（`xmlErrors` 合并成横幅）、`panel.param.none`、`DialectPreviewStatusText.kt:20-22`（`"$title: $rendered ($status)"`）。
> 结论**按语义等价成立**；「逐字复现」列为未确认项（§九 U1）。

### 1.2 关键区分：列对、占位没替换

| 观察 | 谁做的 | 位置 |
|---|---|---|
| `SELECT id, order_no, status FROM t_order t1` 逐字来自注解（**不是**实体全列、**不是** wrapper 的表） | 注解链把注解文本整条当 SQL 渲染 | `ui/AnnotationSqlPreviewService.kt:134`（取值）→ `:285`（`AnnotationSqlParser().parse(...)` 无片段）→ `xml/XmlPreviewModel.kt:272-291`（`renderSql`） |
| `${ew.customSqlSegment}` 原样留存 / 塌成 `{{…}}` | **同一个函数**：没有片段可注入 ⇒ OGNL 求值 null | `ui/AnnotationSqlPreviewService.kt:285` 缺第 6 参 → `xml/TextSqlNode.kt:52` + `:56` |

**一句话**：这两件事是同一个「**只有骨架、没有片段**」状态的两个必然结果，不是一个修好另一个坏。

### 1.3 边界

- 本册**只**负责「注解预览链的 MP 占位展开」。XML 链（`XmlPreviewService.kt:135`）与 wrapper 链（D323）已有行为**逐字不动**。
- 不重新设计注解预览的渲染语义（`<script>`、`#{}`、分页、`#{}` 回填白嫖既有链）。
- 不替用户「智能修正」SQL（双 WHERE 只提示不重写 —— 沿用 D323 §六 口径）。

---

## 二、复现证据

### 2.1 锚点定锚：为什么能确定真机走的是注解链（四条独立判据）

| # | 判据 | 出处 | 排除的另一条路 |
|---|---|---|---|
| A | 状态行 `XML …: annotation` 里的 `annotation` 是**字面量语句 id**，全仓唯一产出点 | `xml/AnnotationSqlParser.kt:39` `XmlStatement(id = "annotation", …)` | XML 链的 id 来自 mapper 的 `<select id="…">`，绝不可能是 `annotation` |
| B | 状态行**没有** `Type:` / `Table:` 两段 | `ui/SqlPreviewPanelResultView.kt:992-993` 仅在 `wrapperType` / `tableName` 非空时拼 | wrapper 链必经 `buildPreviewResult`（`ui/SqlPreviewServiceEnhancements.kt:634` 起），两者**必然**非空 |
| C | 状态行写「无解析参数」 | `bundles:77` `panel.param.none=无未解析参数`；参数区按 `result.unresolvedParams` 建行 | wrapper 链必然产出 `order_no / status` 的参数行（真机夹具两条条件都是 `?`） |
| D | `SELECT id, order_no, status … t_order t1` 的列与**别名 `t1`** 只存在于注解文本里 | 注解原文 | wrapper 链的 `SqlGenerator` 输出为 `SELECT 全列 FROM t_order`（无 `t1`） |

> 四判据独立同向 ⇒ 锚点层判定成立：**真机锚点 = Mapper 方法上的注解预览入口**（`@Select` 的 `@` token，
> `ui/gutter/AnnotationSqlGutterLineMarkerProvider.kt:32-57` 的快趟 + `:59-96` 的点击处理）。
> 同一函数另有 3 条入口（`actions/ConvertToSqlAction.kt:307`/`:710`、`mcp/McpSourceLocator.kt:201`），**产物完全相同**，
> 故「用户是从右键菜单还是从图标点的」不影响结论（§九 U3）。

### 2.2 H1「变量名反推失败」——**证伪为本次根因**（分支真实存在）

**代码事实（逐行）**

- `ui/SqlPreviewServiceEnhancements.kt:528` `wrapperVariableName(anchor)`：`PsiReferenceExpression` 取 `referenceName`，
  否则 `(anchor.parent as? PsiVariable)?.name`。**真机没走到这里**（那是 `SqlPreviewService.preview` 的 wrapper 分支）。
- `:565` `PsiTreeUtil.getParentOfType(anchor, PsiMethod::class.java, false)` → 锚点在 **Mapper 方法声明**内时返回的是**这个 Mapper 方法本身**（`strict=false` 含自身）；
- `:573` `PsiTreeUtil.collectElementsOfType(method, PsiMethodCallExpression::class.java)` → 接口方法无 body ⇒ **空列表**；
- `:585` `candidates = (calls + bodyCalls)…` ⇒ 空 ⇒ `for (call in candidates)` 一次不跑 ⇒ 返回 `null`。
- 结论：**「锚点落在 Mapper 方法声明 ⇒ 模版恒 null」这个分支是真的**（沙盒 03:05 修的是另一形态：变量**声明**锚点，见 §二.4）。

**为什么对本次证伪**：本次结果的 `wrapperType/tableName` 均为 null（判据 B），`previewModel` 也为 null，
`annotationTemplate` 根本没被消费；即 `resolveAnnotationTemplate` 这 60 行**在本轮从未执行**。

**但 H1 提的那个「静默」是真的**：`ui/AnnotationTemplateRenderer.kt:110-111`
```kotlin
CUSTOM_SQL_SEGMENT -> XmlEwExpander.extractWhere(wrapperSql) ?: ""   // 「取不到」塌成「取到空串」
```
`extractWhere`（`xml/XmlEwExpander.kt:19-23`）返 null 只表示「wrapper SQL 里没有 ` WHERE `」（= 合法的「无条件」），
真正的「没找到片段来源」在更上游被 `XmlEwResolver` 的三处 `return emptyMap()` 吞掉，UI 上无法区分。**本册修它（§四 R2）。**

### 2.3 H2「调用点解析失败」——**证伪为本次根因**（静默分支是真缺陷）

**代码事实**

- `XmlEwResolver.resolve` 全仓**唯一生产调用点**：`ui/XmlPreviewService.kt:385`（由 `:375` 的 `resolveEwPlaceholders` 调，`:135` 是它的唯一调用点）。
  `ui/AnnotationSqlPreviewService.kt` **不含任何** `XmlEwResolver` / `resolveEwPlaceholders` 引用（全仓 grep 可复现）。
- ⇒ 「真机这次是没找到调用，还是找到了但 fields/extraBindings 为空」这个二选一**不成立**：整条 resolver 没跑，
  `extraBindings` 恒为空表（`xml/XmlPreviewModel.kt:114/346`）。
- 旁证（硬）：横幅**只有一条**（单条模板 `panel.banner.renderFailed`，`bundles:1723`）。`mergePreviewWarnings`
  （`ui/SqlPreviewPanelResultView.kt:1021-1024`）用「；」拼多来源，而 `warningLines` 只按 `\n` 分条（`:748-754`）
  ⇒ 若 resolver 跑过且任一步失败，横幅会多出一句（「；」合并后仍是一条，但**正文会出现第二段**，真机正文里没有）。

**静默分支清单（本册必修）**

| 行 | 现状 | 语义丢失 |
|---|---|---|
| `ui/XmlEwResolver.kt:88-89` | 只警告「未找到 Mapper 方法 X 的调用」 | 「dumb 模式跳过了检索」（`:50-58` 返回 `emptyList()`）与「真的没有调用处」**合并成同一句** |
| `:97` | `…getParentOfType(call, PsiMethodCallExpression) ?: return emptyMap()` | 调用元素形态异常 → 无声 |
| `:99` | `argumentList.expressions.getOrNull(argIndex) ?: return emptyMap()` | **实参缺失/位置错位 → 无声**（真机横幅那句「实参为空」若真存在，本应由此处发出，但没有） |
| `:103` | `service.preview(arg)?.sql ?: return emptyMap()` | wrapper 生成失败（含递归保护、解析失败）→ 无声 |
| `:92` | `calls.size > 1` 只提示、取第一处 | 与 D323 同口径，保留 |

### 2.4 沙盒 2026-12-10 03:05 过 / 真机不过——逐条判据

沙盒那次读数原文（`docs/经验总结/20261210-0330-真机GUI验收-FR0049-FR0050-经验总结.md` §四）：

> 真机锚点是**变量声明**上的标识符（`QueryWrapper<Order> qw = ...` 里的 `qw`）
> 复验：`SELECT id, order_no, status FROM t_order t1 WHERE (order_no = ? AND status = 1)`

| 维度 | 沙盒 03:05（过） | 真机本次（不过） | 判据（可复算，不是猜） |
|---|---|---|---|
| **锚点** | Service 里 `QueryWrapper<Order> qw` 的**声明标识符** | Mapper 方法上的**注解预览入口** | 两条**不同 provider**：前者 `ui/gutter/SqlGutterLineMarkerProvider`（wrapper 图标）→ `SqlPreviewService.preview`；后者 `ui/gutter/AnnotationSqlGutterLineMarkerProvider.kt:47-57` → `AnnotationSqlPreviewService.preview` |
| **面板分支** | `model != null`（`SqlPreviewPanelSqlView.kt:371`；D323 模版重渲染分支） | `xml != null`（`:310`；注解模型重渲染） | 上表 §2.1 判据 B/C/D |
| **@Param 求值** | `@Param("ew")` 字面量 | 夹具同样是字面量 `@Param("ew")` | **与本次无关（证伪）**：注解链只用 `@Param` 生成 mock 参数名（`AnnotationSqlPreviewService.paramTypes`），**从不**用它做片段展开；D325（`ParamAnnotationName` 常量求值）修的是 `MapperAnnotationTemplateLocator` 与 `XmlEwResolver` 两处，两条都不在本路径上 |
| **工程模型 / 索引状态** | 需要手工补 `.iml`+`modules.xml`（经验总结 §四 第一次归因） | 用户是真实 Maven 工程（`@Select`/`@Param`/`QueryWrapper` import 可用） | **与本次无关（证伪）**：即使完美索引，`buildResult:285` 也没有第 6 参可传——缺的是**代码接线**，不是索引。证据：本机把两个相关套件跑绿（§2.5）而真机仍红 |
| **断言口径** | 「列清单不是实体全列」 | 同一句断言在注解链上**也成立**（注解链列清单必然来自注解） | 这就是「沙盒绿、真机红」的**结构性**原因：该断言对两条链都有区分力为零的一侧 |

### 2.5 当前套件读数（本机实测，取于 2026-12-10 09:05-09:06 UTC）

```
./gradlew test --tests "*XmlEwResolverTest" --tests "*WrapperAnchorTemplateResolutionTest" --console=plain
```

| 套件 | tests | failures | errors | skipped | time |
|---|---|---|---|---|---|
| `ui.WrapperAnchorTemplateResolutionTest` | 2 | 0 | 0 | 0 | 10.549s |
| `ui.XmlEwResolverTest` | 7 | 0 | 0 | 0 | 2.210s |

⇒ **相关套件全绿，缺陷仍在**：绿的用例与红的真机之间没有一条断言相连（§2.6）。

### 2.6 现有用例为什么没抓到（缺哪条断言）

`grep -rl "customSqlSegment" src/test` 全部命中文件（10 个）逐一读过，与本缺陷相关的 5 个：

| 文件 | 覆盖到哪一步 | 缺的断言 |
|---|---|---|
| `ui/AnnotationTemplateRenderTest.kt`（5 例） | **纯渲染函数** `AnnotationTemplateRenderer.render(template, wrapperSql)`：直接把片段文本喂进去 → 断言 `WHERE (id = 1)` 注入、空片段不补 WHERE、`sqlSet` 结构性缺失记 `missingFragments` | **跳过了锚点解析与所有 PSI**：`wrapperSql` 由测试自己造，永远不会是「注解链没有片段来源」那种形态 |
| `ui/WrapperAnchorTemplateResolutionTest.kt`（2 例） | 「**变量声明**锚点 → 消费调用」这座桥（沙盒 03:05 的回归） | 只断言 `template != null` 与 `variable/statementKind`；**从不断言最终 SQL**，也**从不**覆盖「锚点是 Mapper 注解 / Mapper 方法声明」这一形态 |
| `psi/MapperAnnotationTemplateLocatorTest.kt`（6 例） | 判定层（从**调用处**出发）命中/不命中 | 只到 `MapperAnnotationTemplate`（骨架数据），**不产 SQL**；`sqlText` 断言里明确写着「不替换占位」 |
| `ui/XmlEwResolverTest.kt`（7 例） | **XML 链**的 ew 展开 + 未展开时产物形态 | 断言的是 `SELECT * FROM t_user {{ew.customSqlSegment}}`（`:131`/`:150`）——**即「未展开」本身被当成期望值钉住了**；没有一条断言「注解链展开后应该是 WHERE (...)」 |
| `ui/AnnotationPreviewServiceTest.kt`（15 例） | 注解预览：字面量拼接、`<script>`、Provider、`@Lang`、静态常量、`@Param` 名、集合别名 | **零** MP 占位用例：`grep "customSqlSegment\|ew\."` 该文件 **0 命中** |

**结论（一句话）**：缺的断言是——**「锚点 = Mapper 注解 / Mapper 方法」时，注解预览链（`AnnotationSqlPreviewService.preview`）的产物必须是含 `WHERE (…)` 的完整 SQL，且 `warning` 为空、产物不含 `{{`」**。
现状是每一层各自有绿用例，**没有任何一条用例跨过「锚点 → 注解链 → 片段注入 → 产物」这道缝**（与 `docs/LESSONS.md` L160「每层绿≠链路通」同型）。

---

## 三、根因

分层归因（每层都点名 file:line；**只有第 2 层是本次的断点**，其余三层是放大器）。

### 3.1 锚点层（决定「哪条链被启动」）

- 真机锚点 = `@Select` 的 `@` token / Mapper 方法行 → `ui/gutter/AnnotationSqlGutterLineMarkerProvider.kt:32-57`（快趟，零 resolve）→
  `:59-96`（点击，`previewAsync`）→ `AnnotationSqlPreviewService.preview`（`ui/AnnotationSqlPreviewService.kt:79`）。
- 与 D323 的 wrapper 链**完全平行**：`ui/SqlPreviewService.kt:601` 的 `resolveAnnotationTemplate(...)` 只在 wrapper 分支内。
- 缺陷点：**两条链共享同一个 `@Select` 语义，却只有一条会去解析 `ew`**。

### 3.2 求值层（真正的断点）

```kotlin
// ui/AnnotationSqlPreviewService.kt:283-285（原文）
val staticValues = XmlPreviewService.resolveStaticFields(sql, project, warnings)
val model = AnnotationSqlParser().parse(sql, kind, paramTypes.keys.toList(), staticValues, paramTypes)
//          ↑ 第 1..5 参：sqlText / kind / paramNames / staticFieldValues / paramTypes
//            第 6 参 extraBindings（xml/AnnotationSqlParser.kt:26-37，默认 emptyMap）—— **没有传**
```

对比 XML 链（能展开）：
```kotlin
// ui/XmlPreviewService.kt:134-135
val ewBindings = resolveEwPlaceholders(fileText, statement.rawText, parsed.namespace, statement.id, project, warnings)
// ui/XmlPreviewService.kt:384-387
val resolved = XmlEwResolver.resolve(namespace, statementId, placeholders, project, warnings)
return resolved.mapValues { (_, fragments) -> MockObject(fragments) }
```

于是 `xml/XmlPreviewModel.kt` 里：
- `:343-346` `mockBindings` 先按 `paramTypes` 给每个参数名塞 mock（`ew` → `ParamKind.OBJECT` → `MockObject()` 空表，`ui/XmlParamTypeResolver.kt:267` 的 `isDtoLike`），
- `:346` `bindings.putAll(extraBindings)` —— 空表，无覆盖；
- `:287` `emptyDollarPlaceholder = true`。

### 3.3 渲染层（把「null」写成占位 + 一句含糊提示）

- `xml/TextSqlNode.kt:46-58`：`ew.customSqlSegment` 走 OGNL → `xml/Ognl.kt:582-583` `MockObject[name]` 缺键 ⇒ **`null`（Ok，不是 Err）** ⇒ `:52` 记
  `模拟参数下表达式 ${ew.customSqlSegment} 求值为空（MP 占位 ${ew...} 等需真实参数值）`、`:56` 输出 `{{ew.customSqlSegment}}`（真机第 5 行的占位就是这么来的）。
- **语义塌陷**：`null`（没有来源）与「注入空串」（wrapper 无条件，合法）在这里**输出不同**（`{{…}}` vs ``），但**提示相同**（同一句「求值为空」）。
- 另一条链的同类塌陷：`ui/AnnotationTemplateRenderer.kt:110-111` `?: ""` 把「取不到片段」写成「空串」，`Rendered.missingFragments` 因此永远不含 `customSqlSegment`。

### 3.4 面板分支层（放大与呈现）

- `ui/SqlPreviewPanelSqlView.kt:310` `xml != null` 分支先于 `:371` `model != null` ⇒ 注解结果（只有 `xmlModel`，无 `previewModel`）必然走 xml 分支，
  每帧 `xml.renderSql(state)`（`:322`）拿**同一份**（空的）`extraBindings` 重渲染 ⇒ 勾选/刷新都不可能把占位变出来。
- 报错通道是**通的**（不是吞）：`:319 xmlErrors = rendered.errors` → `ui/SqlPreviewPanelResultView.kt:1021-1024` 合并 →
  `:809 warningBannerText` → `bundles:1723`。所以真机**看到了**横幅；文案把「没有片段来源」说成「求值为空、需真实参数值」，
  把用户引向「填参数值」这条死路（注解链根本没有可填的参数行 —— 状态行「无解析参数」）。
- 面板分支**不改**：它是唯一能重渲染 `#{}`/动态标签的模型载体，改口径风险远大于收益；本册只补一条 meta 来源标签（§四 D3，待拍板）。

---

## 四、设计

### 4.1 候选修法比较（片段从哪来）

| 候选 | 做法 | 优点 | 代价/风险 | 判定 |
|---|---|---|---|---|
| **A（推荐）** | 在 `AnnotationSqlPreviewService.buildResult` 内，若注解文本含 `${x.kind}` 且方法有 wrapper 形参：按**注解所属 `PsiMethod`** 反查调用处 → 取 wrapper 实参 → 生成片段 → 作为 `extraBindings` 传给 `AnnotationSqlParser().parse` | 复用既有 `XmlEwExpander` 片段语义与形参口径（`XmlEwResolver.findWrapperParam`）；XML 链一行不改；四条注解入口（gutter/action×2/MCP）**自动全部修好** | 点击期新增一次 `ReferencesSearch`；dumb 期必须降级（既有先例 `XmlEwResolver.kt:50-58`）；`preview(实参)` 有递归面（见 R2） | ✅ |
| B | 把注解图标改成「反查 wrapper 锚点后跑 wrapper 预览」 | 产物复用 D323 全链，零新增解析 | 注解方法**可以没有** wrapper 形参（`@Select("select 1")`）；一旦把用户导到 wrapper 侧，`<script>`/`#{}`/Provider 语义就丢了；两套语义搅在一起，与 D323 D6 的「同步展开」诉求（留在注解窗口里看）相悖 | ❌ |
| C | 只把横幅文案改准（「注解链不展开，请到 Service 看」）+ 文档 | 零风险 | 用户的诉求（D6）就是「在这里也要正确」；只是把错讲清楚 | ❌（可作为 A 的兜底文案） |
| D | 注解图标点击时**预填**一个「wrapper 片段」参数行让用户手填 | 无需索引 | 要用户手打 `WHERE (...)`，等于不做 | ❌ |

**推荐 A**，实施形态按下列 3 条收敛：

1. **入口**：`XmlEwResolver` 增加 `resolveForMethod(method: PsiMethod, placeholders, project, warnings)`（方向：**方法 → 调用处**，与现有 `namespace+statementId` 入口同体不同首段）；
   现有 `resolve(namespace, statementId, …)` 改为「查类 → 查方法 → 调 `resolveForMethod`」的薄封装（XML 链行为逐字不变）。
2. **片段生成**：`SqlPreviewService.preview(实参)` —— 但必须**关掉注解模版**（新增 `PreviewOptions`/布尔参数），否则 R2 递归（D323 §七 R2 已登记：
   `XmlEwResolver → preview(实参) → wrapper 链 → 命中注解模版 → 返回骨架 SQL`）。
3. **注入**：`AnnotationSqlParser().parse(..., extraBindings = mapOf(变量名 to MockObject(fragments)))` —— 与 XML 链同一形态（`XmlPreviewModel.kt:346` 优先级最高，压过 mock 参数名）。

### 4.2 null 与「空片段」语义分离（用户明确要求：UI 不许吞失败）

现状三种情形在 UI 上不可区分：

| 情形 | 现状表现 | 应交待 |
| ① **没找到来源**（无调用处 / dumb 跳过 / 实参缺失 / wrapper 生成失败） | `{{ew.customSqlSegment}}` + 「求值为空（…需真实参数值）」 | **明确说原因**（哪一步、缺什么） |
| ② **找到但 wrapper 无条件**（合法，对齐 MP `getCustomSqlSegment` 空串） | 占位换成空串（`AnnotationTemplateRenderer.kt:111`），产物无 WHERE | 可以静默（与 MP 运行时一致），但**可查**（meta/tooltip） |
| ③ **找到但片段结构性不匹配**（`sqlSet` 用在 SELECT） | `missingFragments` 有记录 ⇒ `renderAnnotationTemplateSql` **不接管**（`SqlPreviewServiceEnhancements.kt:623`） | 保留现状（正确） |

设计：

```kotlin
// ui/XmlEwResolver.kt（新增，替代「静默 emptyMap」）
internal sealed interface EwResolution {
    data class Resolved(val fragments: Map<String, Map<String, String>>) : EwResolution
    data class NotFound(val reason: String) : EwResolution        // 无调用处 / dumb 跳过 / 无 wrapper 形参 / 无 namespace
    data class ArgUnavailable(val reason: String) : EwResolution  // 实参缺失、位置错位、生成失败
    data class FoundWithoutFragment(val kinds: Set<String>) : EwResolution // ②：wrapper 无条件
}
```

- `warnings` 由**每种不可用**各自一句话（禁止 `?: emptyMap()` 静默）；
- `FoundWithoutFragment` 不进横幅（合法形态），但在 meta/tooltip 里留一句「wrapper 未产生此片段」；
- `AnnotationTemplateRenderer.fragmentOf` 的 `?: ""` **保留**（它是 ② 的正确表达），前提是 ① 已在更上游被拦下并**不再走到渲染**（或渲染时同时带 `notes`）；
- 反向约束：`Rendered.missingFragments` 的 KDoc 已写明「取到空串不计入」，本册不改该契约，只把 ① 从渲染层挪到解析层。

### 4.3 锚点反查调用处（方向与口径）

- 输入是**注解所属 `PsiMethod`**（`AnnotationSqlPreviewService.previewLiteral:135` 已经取到了 `method`，直接下传，零额外 PSI）。
- 反查用 `ReferencesSearch.search(method)`（与 `XmlEwResolver.kt:57` 同源），dumb 期**降级并如实说**「索引未就绪」。
- 形参定位沿用 `findWrapperParam` 口径（`@Param` 名命中占位优先 → 类型简单名含 Wrapper 兜底），`@Param(Constants.WRAPPER)` 走 `psi/ParamAnnotationName`（D325 已实现）。
- 多调用处：取第一处 + 提示「有 N 处调用，取第一处展开」（与 `XmlEwResolver.kt:92` 同口径）。

### 4.4 面板分支口径（不改分支，补标签）

- 注解结果继续走 `ui/SqlPreviewPanelSqlView.kt:310` 的 `xml != null` 分支（唯一能重渲染 `#{}`/动态标签的载体）。
- **加一条 meta 来源标签**（待拍板 D3）：`XML select: annotation` 对「注解直显」与「注解+注解模版」两路完全相同，本次排障就被它拖过一次。
  建议在 `ui/SqlPreviewPanelResultView.kt:1009` 之后追加一个派生标签：片段来源 = `wrapper(未展开)` / `wrapper(已注入 N 段)`。
  这是**纯展示**，不引入新状态（判据 = `result.previewModel?.annotationTemplate != null` 或 resolver 结果的记录位）。

---

## 五、实施步骤（改哪些文件）

| # | 文件 | 改动 | 必须守的边界 |
|---|---|---|---|
| S1 | `src/main/kotlin/…/ui/XmlEwResolver.kt` | 新增 `resolveForMethod(method, placeholders, project, warnings): EwResolution`；`resolve(namespace, statementId, …)` 改薄封装；**4 处静默 return（`:97/:99/:103`）+ dumb 分支（`:50-58`）改为带 cause 的 `NotFound/ArgUnavailable`** | 现有 7 例 `XmlEwResolverTest` 全绿；`XmlEwResolverTest:131/150` 对 `{{ew…}}` 的断言逐字不变（那是**无调用处**形态） |
| S2 | `…/ui/AnnotationSqlPreviewService.kt:283-285` | `buildResult` 计算 `extraBindings` 并作为**第 6 参**传入 `AnnotationSqlParser().parse`；`warnings` 吃 resolver 的 reason | `project == null`（纯文本/Light 部分夹具）时退回现状（空表），产物逐字不变 |
| S3 | `…/ui/SqlPreviewService.kt`（`preview` 签名 `:313-317`） | 增加 `internal` 的「不建注解模版」开关（`PreviewOptions(buildAnnotationTemplate = false)` 或 `internal fun previewWithoutAnnotationTemplate`），供 S1 片段生成用 | 公开行为不变；默认 `true`；`previewAsync` 透传 |
| S4 | `…/ui/SqlPreviewPanelResultView.kt:1009` | （D3 采纳后）meta 行补来源标签 | 纯展示；无新增服务/状态 |
| S5 | `src/test/kotlin/…/ui/AnnotationEwTemplatePreviewTest.kt`（**新增**，BasePlatformTestCase） | §六 的 E1–E5 + 反向探针 P1–P3 | 不得只调渲染函数；必须从 `AnnotationSqlPreviewService.preview` 进入 |
| S6 | `docs/索引/开发计划.md` | **本册不动**（由主控统一补录 D328） | 交付者禁改 |

> 不做代码改动的确认项：`xml/AnnotationSqlParser.kt`（第 6 参已存在，`:26-37`）、`xml/XmlPreviewModel.kt`（`extraBindings` 已在，`:114/346`）、
> `psi/ParamAnnotationName.kt`（D325 已实现）、`ui/gutter/AnnotationSqlGutterLineMarkerProvider.kt`（入口不变）。

---

## 六、验收用例（正例 + 反向探针，全部覆盖真机锚点形态）

夹具照真机原样（**必须是「注解在 Mapper、调用在 Service」两文件两方法**，不能用单文件内联糊过去）：

```java
// accept/AnnoEwAcceptMapper.java
@Select("select id, order_no, status from t_order t1 ${ew.customSqlSegment}")
List<Order> query(@Param("ew") QueryWrapper<Order> qw);

// accept/AnnoEwAcceptService.java
public List<Order> run(String orderNo) {
    QueryWrapper<Order> qw = new QueryWrapper<>();
    qw.eq(orderNo != null && !orderNo.isEmpty(), "order_no", orderNo);
    qw.eq("status", 1);
    return orderMapper.query(qw);
}
```

| # | 用例（锚点 = **`@Select` 的 `@` token / Mapper 方法行**，走 `AnnotationSqlPreviewService.preview`） | 预期读数（逐字） |
|---|---|---|
| **E1** 真机复刻 | 两文件夹具，`TableInfo` 取自 `Order`（`t_order`） | `sql`（压空白）= `select id, order_no, status from t_order t1 WHERE (order_no = ? AND status = 1)`；`sql` 不含 `{{` 也不含 `${`；`warning == null` |
| **E2** 无调用处（反向探针的「正例面」） | 删掉 Service 文件 | `sql` 含 `{{ew.customSqlSegment}}`；`warning` 含「未找到」**且**含「调用」；**不得**只有「求值为空」（那是本册要消灭的含糊句） |
| **E3** 内联链实参 | Service 写 `orderMapper.query(new QueryWrapper<Order>().eq("status", 1))` | 同 E1 形态：`… WHERE (status = 1)` |
| **E4** 常量 `@Param` | `@Param(LocalConstants.WRAPPER)`，`WRAPPER = "ew"` | 与 E1 逐字相同（D325 口径复用） |
| **E5** 多调用处 | 两处调用（条件不同） | 取第一处展开 + `warning` 含「有 2 处调用」 |
| **E6** 无 wrapper 形参 | `@Select("select 1")` | 不进 resolver；`sql == "select 1"`、`warning == null`（不得挂「未找到调用」） |
| **E7** dumb 降级 | 模拟 `DumbService.isDumb == true` | 不检索；`sql` 含 `{{…}}`；`warning` 含「索引未就绪」（**不得**说成「未找到调用」） |
| **P1** 反向：撤 S2 的注入 | 去掉 `extraBindings` 实参 | **E1/E3/E4 转红**（回到 `{{ew.customSqlSegment}}`），E2/E6 仍绿 |
| **P2** 反向：撤 S1 的 cause 化 | 把 `NotFound/ArgUnavailable` 改回 `return emptyMap()` | **E2/E7 转红**（只剩含糊「求值为空」，无原因句） |
| **P3** 反向（D3 采纳后）：撤 meta 标签 | 删 `SqlPreviewPanelResultView.kt:1009` 后追加的那段 | 对应展示断言转红，其余不动 |
| **P4** 守活代码：S3 开关 | 让 S1 片段生成改走**带模版**的 `preview` | E1 产物出现**双 WHERE** 或骨架泄漏 ⇒ 用例转红（守住 R2 递归面） |

**验收读数记录口径**：每组写 `tests / failures / errors / skipped` + 逐字 SQL（照 §2.5 表格格式），并**必须**回填真机逐字读数（U1 悬而未决）。

---

## 七、不做什么

- **不动 XML 链**：`ui/XmlPreviewService.kt:135` / `:375` / `:385` 的既有调用与 `XmlEwResolverTest` 7 例逐字不变。
- **不做 `@SelectProvider`**（运行期拼串，静态折叠不可靠）——沿用 D323 D4。
- **不做多调用处选择交互**（取第一处 + 提示 N 处）——沿用 D323 §六。
- **不在 gutter 快趟加任何 resolve**（注解图标的 `getLineMarkerInfo` 仍是 O(1) 语法门）。
- **不把注解链改成 wrapper 链**（候选 B 已否）：注解窗口里必须保住 `<script>` / `#{}` / Provider 语义。
- **不改**`SqlGenerator` / `QueryWrapperParser` / `isConditionVisible` 的渲染契约；不改 `AnnotationTemplateRenderer` 的 `missingFragments` 契约（取到空串不计入）。
- **不「智能修正」**用户模板（骨架已写 `where` 又拼 `${ew.customSqlSegment}` ⇒ 双 WHERE 只提示）。
- **不改** `docs/索引/开发计划.md`（本册交付不含索引回填）。

---

## 八、风险

| # | 风险 | 判据/缓解 |
|---|---|---|
| R1 | **点击期性能**：注解图标点击新增一次 `ReferencesSearch` + 一次 wrapper 预览 | 只在点击期做（`previewAsync` 的后台 ReadAction）；dumb 期不检索（`XmlEwResolver.kt:50-58` 先例）；`reports` 里记一次点击耗时（对齐 T-CallSitePreview 门槛） |
| R2 | **递归面**：`XmlEwResolver → SqlPreviewService.preview(实参) → wrapper 链 → resolveAnnotationTemplate 命中同一注解 → 返回骨架 SQL` ⇒ `extractWhere` 抽到的是「骨架 + 已注入」的文本，形态可能与纯 wrapper SQL 不同 | 必须用 S3 的「不建模版」开关；P4 反向探针守活代码。D323 §七 R2 已登记同一面 |
| R3 | `XmlEwExpander.extractWhere`（`:19-23`）是**字符串抠法**（紧凑化 + 找第一个 ` WHERE `），wrapper SQL 含子查询/CASE 里的 ` WHERE ` 可能抽错 | 沿用 D323 R1（AST 直出为主、文本兜底）；本册不扩大该风险，但**新增一条 E3 变体**（内联链带子查询）为可选 |
| R4 | `extraBindings` 优先级最高（`XmlPreviewModel.kt:346` `putAll` 在最后）⇒ 注解里若写 `${ew.otherProp}`（非三类片段），现在从「mock 值」变成 `null` | 用「只注入本模版声明的 kind」过滤（与 `AnnotationTemplateRenderer.kt:76-77` 的「只展开本模版自己的变量」同口径）；`AnnotationPreviewServiceTest` 15 例必须全绿 |
| R5 | 真机逐字读数存疑（4 段字符串本仓 0 命中） | 修完**必须**让用户回读一次真机逐字（U1）；本册结论只依赖 1:1 语义映射，不依赖那几张字符 |
| R6 | 注解窗口没有 wrapper 条件行 ⇒ 片段在点击时**定值**，勾选/刷新不会重算 wrapper 条件 | 明确为设计边界（D6）；如将来要交互，得把片段做成「重算闭包」并在 `xml` 分支里重建 —— 本册不做 |
| R7 | 与 D323 的模版路径**同时命中**（同一 `@Select`，Service 侧 wrapper 图标 + Mapper 侧注解图标都打开） | 两条链产物应一致；建议加一条一致性断言（E1 与「Service 侧 wrapper 锚点」产物逐字相同），防止两条链各自漂移 |

---

## 九、待拍板

| # | 决策点 | 推荐 | 备选/理由 |
|---|---|---|---|
| **D1** | 片段生成方式 | **A. `SqlPreviewService.preview(实参)` + 「不建注解模版」开关（S3）** | B. `WrapperLocator` + `SqlGenerator` 直出：避开递归，但等于把 wrapper 预览链（消费语义/逻辑删除/方言/分页）复制一份，两处漂移 |
| **D2** | 失败可见性分级 | **A. ① 类（无来源）进横幅且带原因；② 类（wrapper 无条件）只在 meta/tooltip** | B. 全进横幅：② 是合法形态，会把正常 SQL 也标「未完整还原」 |
| **D3** | meta 行是否区分「注解直显 / 注解+片段」 | **A. 做**（纯展示，一条派生标签） | 不做：本次排障已被 `XML …: annotation` 的歧义拖过一次；下次还会 |
| **D4** | `sqlSelect` / `sqlSet` 是否同批展开 | **A. 同批**（同一个 resolver，零额外成本） | 分批：`sqlSelect` 与实体列清单冲突面更大，可先只放 `customSqlSegment` 观察一版 |
| **D5** | 「wrapper 无条件 ⇒ 不补 WHERE」是否保持 | **A. 保持**（对齐 MP `getCustomSqlSegment` 空串语义） | 改成补 `WHERE 1=1` 会与真机产物不一致 |
| **D6** | 注解窗口的条件勾选 | **A. 本期不做交互**（片段点击期定值，写进文档与 tooltip） | 要做需引入「重算闭包 + 面板分支重建」，规模翻倍 |
| **D7** | E7（dumb 降级）的文案 | **A. 明确「索引未就绪，稍后重试」并在 smart 后自动重算** | 沿用现有「未找到调用」：与真实无调用处不可区分，用户会去查不存在的调用 |

### 未确认项（不许当结论用）

- **U1** 真机所装构建的**版本号与 jar 内字符串**：`模版余下表达式` / `实参为空` / `无解析参数` / `提供已学数据源` 四段在本仓全历史 0 命中（`git log --all -S`），
  判定为**用户转录/OCR 近形**；若要「逐字复现」，需回读真机版本号（`MPV-Build`）与 jar 内 message。
- **U2** 真机点击的是**gutter 图标**还是**右键「预览 SQL」**：四条入口（gutter / `ConvertToSqlAction:307` / `:710` / MCP `:201`）都汇到同一函数、产物相同，故不影响根因；
  取证角度建议下次让用户截图 gutter 位置。
- **U3** 真机工程当时的索引状态（是否 dumb）：不影响根因（缺的是接线，不是索引），但会影响 `ReferencesSearch` 是否可用 ⇒ 修完需实测一次冷启动首点。
- **U4** 真机面板第 5 行的**字形**（`${ … }` 还是 `{{…}}`）：本册按 `{{ew.customSqlSegment}}` 归因（`TextSqlNode.kt:56` + `AnnotationSqlParserTest:45` 同形态断言）；
  若确为 `${ … }`，说明真机所装构建的占位模式与 master 不同（同 U1），修法不变。
---

## 十、沙盒验收读数（2026-12-10 19:45，IDEA 2024.3.7.1 沙盒）

装置：`./gradlew runIde -PgifRobotServer=true --args="<demo 仓根>"`；工程元数据由 IDE 重新导入
（demo 仓 `.idea/modules.xml` 原本为空 ⇒ 无模块、`src` 非源码根、文件索引为空，搜索恒 "Nothing found"；
原 `.idea` 已备份为 `.idea.bak-accept`）。

夹具 `mybatis-plus-demo/src/main/java/cn/song/mybatisplusdemo/accept/AnnoEwAcceptMapper.java`，
两枚注解预览图标分别在第 **29** 行（`@Select` + `@Param("ew")`）与第 **32** 行（`@Select` + `@Param(Constants.WRAPPER)`）。

| 项 | 期望 | 实测（截图 `record/tmp/out/d328-panel-1.png` / `d328-panel-2.png`） |
|---|---|---|
| 面板 SQL（第 29 行图标） | `select id, order_no, status from t_order t1 WHERE (order_no = ? AND status = 1)` | **逐字一致**：`SELECT id, order_no, status FROM t_order t1` + `WHERE (order_no = ? AND status = 1)` |
| 列清单来源 | 注解三列，不是实体全列 | **是注解三列** |
| 占位残留 | 不得出现 `${` / `{{` | **无残留**；状态行「无未解析参数」 |
| 第 32 行图标（D325 等价性） | 与第 29 行产物一致 | **一致** |
| 横幅 | 不应出现「预览未完整还原」 | **未出现**（仅一条「预览含 1 处 `${}` 直接替换」的安全提示，属预期） |

结论：**D328 沙盒通过**，与 E1 的期望值逐字吻合；D325 的 `@Param(Constants.WRAPPER)` 等价性在真 IDE 同框复验通过。

> 装置踩坑（供下次复用）：demo 仓根 `.idea/modules.xml` 为空会让整个工程「有目录、无模块」——
> 表现是 `Ctrl+Shift+N` / `Find in Files` 全都搜不到任何 `.java`，而 Maven 面板里工程列表却是全的。
> 判据：日志里没有 `updateAllMavenProjects`。处置：备份 `.idea` 后让它按 pom 重新导入。
