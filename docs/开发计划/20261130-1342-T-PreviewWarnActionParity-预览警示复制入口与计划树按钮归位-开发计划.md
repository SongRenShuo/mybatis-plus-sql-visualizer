# T-PreviewWarnActionParity：预览警示的复制入口对齐 + 「查看计划树」归入「更多」

- **状态**：已实施（D309/D310/D311 三条全部落地，集成态编译 BUILD SUCCESSFUL + 定向 220 例 0 失败；全量交 CI；6 方言真机点验待 runIde 走查）
- **来源**：2026-11-30 用户接手发行后冒烟验收时，看第 6 步（XML 片段）与第 9 步（MPJ 联表）截图提出的两点，外加实施前实测查出的第三点。
- **基线**：master `1fc877f11`（已推双仓）；demo 仓 `d3837843`。
- **编号声明**：本册新占 **D309 / D310 / D311**（`grep -rl "D309" docs/`…`D313` 实测全 0 命中；`D312` 已被 `docs/验收文档/20261016-T-DevFullUI-…` 里的 PID 字段偶然命中，故跳过）。下一全新指针 **D312**（可用）/ **D314** 起连续。

---

## 一、现象与逐条判定

用户给的两张截图先按「预期 / 缺陷」定性，再看第三点。

### 1.1 第 6 步（`RoleMapper.xml:47` `selectByIdRangeFragment`）——**正常，PASS**

截图读数：

```
方言: MySQL（构建文件的数据库驱动依赖）  表: role  XML select: selectByIdRangeFragment
SELECT id, name, code, description FROM role WHERE id >= ? AND id < ? ORDER BY id
动态条件: minId != null 真 / maxId != null 真
参数: #minId 数字，如 42 / #maxId 数字，如 42
```

判定依据：
- `<sql id="id_range_condition">` 里写的是 `&gt;=` / `&lt;`（XML 实体），预览输出为 `>=` / `<` —— T-XmlEntityDecode 已修的第二种形态（`<sql id>` 片段内实体），此处**真机确认生效**。
- 两个 `<if>` 都勾选、参数两位都在，`WHERE` 里两个条件都在，无多余括号或空 `WHERE 1=1`。
- 工具栏有「复制错误信息」——但**这一步其实没有警示**。见下节。

⚠ 截图里「复制错误信息」在场却没有黄色警示横幅，本身也是 §2.1 要收的口径问题（当前实现是「有 warning 才显示按钮」，第 6 步两者同时出现说明 `currentWarning` 非空但横幅文案被别的类别占了位，或横幅已被下一次刷新清掉——实施时按 §3.1 的复现步骤先确定真身，别按截图猜）。

### 1.2 第 9 步（`UserServiceImpl.java:217` `selectAllJoinedEntity`）——**SQL 正确，两个按钮层问题**

截图读数：

```
方言: MySQL（构建文件的...BDA）  表: "user"     tabs: SQL | JOIN 图
⚠ 标识符使用了 " 引用，MySQL 方言默认不接受（其标识符引号是 ` 局 sql_mode 仍可能开启），故该语句仍可能报语法错。
SELECT t.id, t.name, t.age, t.sex, t.head_img,
       addressDO.id, addressDO.user_id, addressDO.tel, addressDO.address, addressDO.area_id, addressDO.status
FROM "user" t LEFT JOIN user_address addressDO ON addressDO.user_id = t.id WHERE t.id = 1
动态条件: t.id = 1
```

**SQL 本身对得上源码意图**：`selectAll(UserDO.class)` + `selectAll(AddressDO.class)` 展开成主表全列 + 联表全列，`leftJoin` 的 ON 两侧列归属正确（这一条正是 A47 修过的 `MpjJoinOnAliasConverterTest` 钉住的行为）。

**问题 A（用户点名）**：⚠ 横幅在场，但工具栏**没有**「复制错误信息」。

**问题 B（用户点名）**：「查看计划树」占据主按钮行，应移入「更多」。

**问题 C（实施前查出来的，比 A/B 严重）**：联表别名 `addressDO` 与 MPJ 真实生成的 SQL 不一致。

---

## 二、三个问题的机制（源码实测）

### 2.1 问题 A：「复制错误信息」的可见性只认 `currentWarning`，不认性能建议

两条呈现通道是**分开的**，代码里没有任何一处把它们对齐：

| 通道 | 数据源 | 呈现 | 复制按钮 |
| --- | --- | --- | --- |
| 渲染/解析警示 | `PreviewResult.warning`（`XmlPreviewService.kt:431/446`、`SqlPreviewServiceEnhancements.kt:118/133/147/295/343`） | 黄色横幅 + meta 红字 + `currentWarning` | `errorCopyButton.isVisible = currentWarning != null`（`SqlPreviewPanelResultView.kt:930`） |
| 性能建议 | `PreviewResult.perfWarnings`（`SqlPreviewServiceEnhancements.kt:357`） | 独立 `perfRow` 整行 `<font>` 着色文本（`buildPerfSegments` → `applyPerfRow`，`SqlPreviewPanelResultView.kt:1086/1025`） | **无**。`perfLabel` 只是 `JBLabel`（`SqlPreviewPanel.kt:188`），没有鼠标监听、没有复制入口 |

第 9 步截图里那条 `perf.dialect_quote_mismatch_ansi_quotes` 是 **perfWarnings**（`PerfRulesBatch4.kt:63 DialectQuoteMismatchRule`），不是 `warning`。所以：

- 它渲染在 perf 行，**不是**黄色横幅（截图里那一行虽是 ⚠ 起头，但它是 perf 行的 `⚠` 前缀，不是 DegradationBanner）；
- `currentWarning == null` → 按现有判据按钮就该隐藏 —— **代码自洽，行为不是 bug**；
- 但**用户视角不自洽**：屏幕上明明有一条 ⚠ 要我处理，却拿不走。

这里还暴露出一处真实的不对齐：`copyError()` 只复制 `currentWarning`（`SqlPreviewPanelResultView.kt:1119`），性能建议**完全没有**任何可复制的出口。用户要复制 `"user"` 引号那条原因，只能手动选中 perf 行——而 perfLabel 是 HTML 标签渲染的，选中复制会带标签残渣。

判定：**这是缺口（D309）**，但不是「按钮该出现却没出现」的简单开关问题。修法要在「perf 建议也纳入可复制面」这一层落，而不是把按钮的可见条件改成 `currentWarning != null || perfWarnings 非空`——那样按钮复制出来的内容仍是 `currentWarning`（null），点了等于没反应。

### 2.2 问题 B：「查看计划树」在主按钮行

`toolbar()`（`SqlPreviewPanelResultView.kt:50-105`）的顺序是：

```
[预览目标切换(默认藏)] [复制错误信息(默认藏)] 压缩 格式化 关键字换行 竖向排列 执行计划 查看计划树 刷新 更多
```

「更多」现有十项（`moreActions()`，`SqlPreviewPanelResultView.kt:114-135`）：回滚 SQL / 换源 / 导入参数 / 差异对比 / 分享 / 导出可移植 SQL / 导出回放脚本 / 复制为 AI 上下文 / 复制为 AI 上下文（含表列名）/ DML 影响面。

判据链：
- 「查看计划树」= 一次性强制结构化渲染，**不改配置**（D273 KDoc 明写「不写任何设置项」），属于低频、明确的单点动作；
- 它与紧邻的「执行计划」是一对：后者走当前开关状态（高频、主路径），前者是「这次换个看法」（低频、旁路）。两者并要求用户在一排按钮里辨差别，正是按钮行拥挤的典型来源；
- r47 竞品分析的定案方向是「EXPLAIN 按需呈现」（`docs/开发计划/20261128-1830-竞品对比第四十七轮落地-开发计划.md` §一-3），移入「更多」与之同向，且把主行让给高频项；
- 已有守卫 `SqlPreviewTopRowLayoutTest.test直显按钮集合_高频保留低频折叠`（`:162`）的直显白名单里**没有** `panel.explain.planTree`，折叠清单里也没有——移过去不会撞现有断言，但**必须补一条断言**，否则下次有人顺手加回直显也没人拦。

### 2.3 问题 C（新发现，优先级最高）：无显式别名的 MPJ join，预览别名与真实执行不一致

这是顺着第 9 步截图查出来的，比 A/B 都严重——它直接违反插件「看到真正执行的 SQL」的立身之本。

**MPJ 1.5.8 源码（`~/.m2/.../mybatis-plus-join-core-1.5.8-sources.jar`）**：

```java
// ConfigProperties.java:25 / :41
public static String tableAlias = "t";
public static String subQueryAlias = "st";

// JoinAbstractWrapper.java:52 / :56
protected String alias = ConfigProperties.tableAlias;
protected String subTableAlias = ConfigProperties.tableAlias;

// JoinAbstractLambdaWrapper.java:444-473 —— join 的最终实现
if (StrUtils.isBlank(tableAlias)) {
    tableList.put(oldIndex, clazz, false, subTableAlias, newIndex);   // hasAlias = false
    instance.alias = subTableAlias;                                   // "t"
    instance.hasAlias = false;
} else { ... hasAlias = true ... }

// TableList.java:76 —— 取前缀时才补序号
return node.isHasAlias() ? node.getAlias() : (node.getAlias() + node.getIndex());
```

结论：**没有显式别名时，MPJ 生成的是 `t1`、`t2`…（`subTableAlias="t"` + `tableIndex` 从 1 起），不是类名小驼峰。**

而本仓 `MpjLambdaConverter.buildAliasToTable`（`MpjLambdaConverter.kt:789-799`）写的是：

```kotlin
// 别名：四参显式别名（第 2 参为 ValueArg）> 实体类名首字母小写
val alias = (call.args.getOrNull(1) as? WrapperArg.ValueArg)?.value.let { value ->
    (value as? SqlValue.Literal)?.unquoted?.takeIf { it.isNotEmpty() }
} ?: tableInfo.entityClassName.replaceFirstChar { it.lowercaseChar() }   // ← 这里
```

即**兜底到 `addressDO`**。第 9 步截图里的 `addressDO` 就是这个兜底产出的。

后果：第 9 步那句在真 MySQL 上会报 `Unknown column 'addressDO.user_id' in 'on clause'` —— 与 A47 修掉的缺陷（`MpjJoinOnAliasConverterTest` 头部 KDoc 原文：「该句在真库上报 [42S22][1054] Unknown column 't.area_id' in 'on clause'」）**同一个错误类**，只是这次的触发条件是「四参重载 vs 三参重载」的区别，A47 只修了 ON 两侧的**列归属**，没修**别名本身的默认值**。

为什么一直没被抓住：`MpjJoinExtConverterTest:434` 的注释明写「普通形态别名 = 类名首字母小写（addressDO）」——**测试把错误行为钉成了期望**。这类「守卫把缺陷当契约」的情况，正是 LESSONS 里 `pitfall-guard-expectation-drift-latent-red` 记的形态。

需要一并核的相邻面（实施时逐条给出「改 / 不改」结论）：
1. `MpjJoinOnAliasConverterTest`（`:100/127/150/168/182/198/223`）全部断言 `addressDO` —— 若 C 成立，这批断言要跟着翻；
2. `JoinDiagramGenerator.kt:39` 的 `sanitizeAlias(stmt.tableAlias ?: "t")` 与 `resolveJoinAlias` —— JOIN 图用的是另一套显示别名，需确认是否独立（是则不动）；
3. 子查询形态 `subInstance(clazz)` 走的是 `subQueryAlias="st"`（`ConfigProperties.java:41`），与 join 的 `t` + index 是两套，不能一并按 `t1` 处理；
4. `selectCollection` 形态的别名（`MpjJoinExtConverterTest:406` 「collection 别名 user_address」）——那条是结果映射键，与 FROM 别名不是一件事，别顺手改。

⚠ **待验证前提**：C 的结论建立在「demo 的 `leftJoin(AddressDO.class, AddressDO::getUserId, UserDO::getId)` 走三参重载 → `join(keyWord, clazz, null, null, consumer)` → `tableAlias` 为 null → `hasAlias=false`」这条链上。实施第一步必须用**真机 MPJ 日志**（或 `mybatis-plus-join-demo` 连真库打 `p6spy`/MP 的 SQL 日志）把「真实 SQL 是 `LEFT JOIN user_address t1 ON ...`」钉下来；拿不到真机读数就只按源码结论实施，并在计划册标「源码推断，未真机核对」。**禁止拿单测绿当证据。**

---

## 三、实施条目

### D309 perfWarnings 纳入可复制面（对应问题 A）

**根因**：perf 建议只有渲染，没有出口；`copyError()` 只认 `currentWarning`。

**修法（三层，缺一层都还是不通）**：
1. `copyError()` 复制内容改为「`currentWarning` + 全部 `perfWarnings` 本地化文本」，用与 perf 行一致的 `localizeWarning` 拼装，换行分隔；只在两者都空时返回 false。
2. 复制按钮可见条件改为「`currentWarning != null || metaPerfSegments 非空`」。注意 `SqlPreviewPanelSqlView.kt:731` 的 `errorCopyButton?.isVisible = false`（清空态）要一并审视。
3. `flashCopied` 已复用，无需改。

**反向验证（必做）**：
- 只留 `currentWarning` 分支 → 第 9 步形态（只有 perf）必须变红；
- 只留 perf 分支 → 第 6 步形态（只有 warning）必须变红；
- 两者皆空 → 按钮不可见。

**测试**：`SqlPreviewTopRowLayoutTest` 增两例（warning-only / perf-only 各自的可见性与复制内容），另在 `SqlPreviewPanelResultView` 的 `copyError` 上补内容断言（含两段时的换行顺序）。

**顺带**：`moreActions()` 可考虑加一项「复制性能建议」——**本册不做**，理由：按钮本身已能复制，第二入口只增加发现成本未增加能力；若实施时发现 perf 行常被宽度预算截断（`perfLineHtml` 丢尾段）导致复制内容与所见不同，再单独开项。

### D310 「查看计划树」移入「更多」（对应问题 B）

**修法**：
1. `toolbar()` 删掉 `planTreeButton` 的 `add`，改由 `moreActions()` 承载；动作体仍是 `explainSql(forceStructured = true)`。
2. **红线不变**：`decide(forceStructured = true)` 只跳过开关档、**不写任何设置项**（D273 的红线，见 `ExplainPanelChannel` 与 r47 册 §二-D273-2）。
3. 可见性：`updatePlanTreeButtonVisibility()` 现在控制按钮 `isVisible`；移入菜单后改为控制菜单项**是否出现**。`moreActions()` 目前是无参 `listOf`，需要改成能按 `result.effectiveDialect` 过滤——**注意这与「更多菜单十项顺序稳定」的既有守卫冲突**，见下。

**守卫冲突（必须同批改）**：
`SqlPreviewTopRowLayoutTest.test直显按钮集合_高频保留低频折叠`（`:162`）里有一条 `assertEquals` 钉死「更多菜单恰为十项且顺序稳定」。加第十一项必须同批改这条断言，并把 D310 的理由写进它的 message。若选择「按方言过滤」而不是常驻，则这条断言的形态要改成「基线十项 + 条件第十一项」，否则不同方言下菜单项数不同会随机红。

**推荐**：**常驻第十一项**（不按方言过滤），点击后由 `explainSql(forceStructured=true)` 内部既有的降级链给出「本方言不支持结构化」的理由（`decide()` 已有回落分支与 `D273_强制时…仍回退并给理由` 四例）。理由：菜单项忽隐忽现比「点了给理由」更难理解，且可避免上面那条断言的复杂化。这一条与 D273 原按钮的「只有支持的方言才点亮」是**行为变更**，需在计划册与验收文档里明写。

**测试**：`ExplainPanelChannelTest` 的 D273 四例（`D273_开关关但强制_支持结构化档且有数据源_走结构化` 等）继续有效；另需确认「按钮点击不写配置」的那条未做断言（r47 册 §实施记录-未做项）——移入菜单后**必须补上**，否则红线只在文档里。

### D311 无显式别名 join 的别名对齐 MPJ `tN`（对应问题 C）

**前提**：§2.3 的待验证前提先过。

**修法**：`buildAliasToTable` 的兜底从「类名首字母小写」改为「`t` + 序号」，序号取 MPJ 的 `tableIndex`（从 1 起，按 **joinCalls 出现顺序**递增）。`parseJoin` 必须用**同一份**映射，不能各算一份（否则 ON 两侧与 FROM 侧对不上，重现 A47 那个 `Unknown column`）。

**注意**：`tableList.put(..., hasAlias=false, subTableAlias, newIndex)` 的 `newIndex` 是**包含子查询在内的全局表序号**，不是「第几个 join」。含 `from(子查询)` 或嵌套 join 时序号会跳。实施时要么按「本链上所有需要别名分配的表」统一计数，要么显式声明「只支持单层 join 的正确序号，嵌套形态列为已知边界」——**不能假装全都对**。

**测试翻新清单**（§2.3 列的 4 条逐条给结论）：
- `MpjJoinOnAliasConverterTest` 七处 `addressDO` → `t1`；
- `MpjJoinExtConverterTest:434/461` 的「普通形态别名 = 类名首字母小写」断言；
- 新增：多联表（`selectAll` 两张子表）→ `t1`/`t2`；
- 新增：显式四参别名仍优先（不被序号覆盖）；
- 新增：含 `from(子查询)` 的序号边界用例（钉住已知边界，而不是留空）。

**反向验证**：把兜底改回 `replaceFirstChar` → 上述新例必须变红。

---

## 四、风险与不做的事

- **不改** `JoinDiagramGenerator` 的显示别名。JOIN 图是可视化，别名只为可读性；与 SQL 文本的别名是两件事，硬统一会让图变难读。
- **不改** `ConfigProperties.tableAlias` 的任何假设为「可配」——MPJ 允许用户全局改 `tableAlias`/`subQueryAlias`，本仓目前固定按默认值 `t`/`st` 推断。这是一个**已知边界**，写进 `docs/架构设计/` 对应子系统文档，不在本册解决。
- **不动** `explainStructuredRender` 默认值（2026-11-11 定案）。
- **不动** `update/update.json`。

## 五、验收

| # | 断言 | 方式 |
| --- | --- | --- |
| 1 | 只有 warning 时，复制按钮可见且复制内容含 warning 全文 | 单测 + 真机 |
| 2 | 只有 perf 建议时（第 9 步靶子），复制按钮可见，复制内容含方言引号那条原文 | 单测 + 真机（`UserServiceImpl.java:217`） |
| 3 | 两者皆空时按钮隐藏 | 单测 |
| 4 | 「更多」第十一项为「查看计划树」，主按钮行不再有它 | `SqlPreviewTopRowLayoutTest` |
| 5 | 点「更多」里的「查看计划树」后，`explainStructuredRender` 仍为关闭 | 单测（新增）+ 真机 |
| 6 | 第 9 步预览的 join 别名与真机 MPJ SQL 一致 | 真机对照（**C 的核心断言**） |
| 7 | 第 6 步（XML 片段实体解码）行为不变 | 定向回归 |

本地只跑定向：`--tests "*SqlPreviewTopRowLayoutTest" --tests "*MpjJoinOnAliasConverterTest" --tests "*MpjJoinExtConverterTest" --tests "*ExplainPanelChannelTest"`，加 `compileKotlin compileTestKotlin`。全量交 CI。

## 六、实施记录

（实施后回填到本工作树里的这份副本；主仓副本只读。）

### D309（t-warn-parity）

**已实施**，三层全部落地：

1. `copyError()`（`SqlPreviewPanelResultView.kt`）复制内容改为「`currentWarning` + `metaPerfSegments` 全部文本」，
   换行 `"\n"` 分隔，两者皆空才返回 false。perf 段直接取 `metaPerfSegments`——与 perf 行同源
   （`buildPerfSegments` = `"⚠/ℹ " + localizeWarning`），不再二次本地化，也不经宽度预算截断，
   所以**复制内容恒等于屏幕上那句话的原文**（唯一例外是 perf 行本身被截成省略号，计划册 §三「顺带」
   已定本册不处理该形态）。
   分隔符选换行而非 perf 行可见的「；」：单条 perf 文案自身含逗号与分号，用「；」会把多条黏成
   分不清边界的一句；换行既是帖子/issue/日志的自然段落边界，也与日志链 `withExecutionError`
   的既有 `"\n"` 拼接口径一致。顺序：警示在前，perf 按行顺序随后。
2. 可见性判据抽为 `hasCopyableMessage()`（同文件）= `currentWarning != null || metaPerfSegments.isNotEmpty()`，
   与 `copyError()` 的复制内容**同源**，避免「按钮出现但复制空」。`updateMeta` 内 `metaPerfSegments`
   的赋值（`buildPerfSegments(result)`，约 :911）先于按钮可见性赋值（约 :930），已核对顺序无误。
3. `flashCopied` 未改（复用既有）。

**四个触点的处置与理由**：

| 触点 | 位置 | 处置 | 理由 |
| --- | --- | --- | --- |
| 可见性 | `SqlPreviewPanelResultView.kt:930` | 改用 `hasCopyableMessage()` | 本轮核心缺口；与复制内容同源 |
| 复制内容 | 同文件 `copyError()` | 拼 warning + perf，`\n` 分隔 | perf 此前零出口 |
| 清空态 | `SqlPreviewPanelSqlView.kt:731` | **保留直写 `false`**，不走同源判据 | `currentWarning`（:727）与 `metaPerfSegments`（:746）复位不同步，改用同源判据会读到上一轮残留 perf 段而误判可复制；终态两者皆空，直写 false 唯一正确 |
| `showEmptyClipboardHint()` | `SqlPreviewPanelParamPanel.kt:2239` | **保留直写 `true`** | 上一行已把 `currentWarning` 置为提示文案，两种写法恒等价；本提示与 perf 无因果，perf 在场与否不该是按钮出现的理由。此时 `copyError()` 会复制「提示 + 当前 perf 段」，与屏幕一致（perf 行独立、不随提示清空），不存在「按钮出现但复制空」 |

**测试**（`SqlPreviewTopRowLayoutTest` 新增 4 例，未动 `test直显按钮集合_高频保留低频折叠` 十项断言）：
- `test只有警示时复制内容为警示全文`
- `test只有性能建议时复制错误按钮可见且复制原文`（第 9 步靶子形态，`dialect_quote_mismatch_ansi_quotes`）
- `test警示与性能建议皆空时复制按钮隐藏且不复制`
- `test警示与性能建议并存时复制内容含两段且警示在前`

`makeResult(...)` **无需扩展**——它早已带 `perfWarnings` 参数（`:33`），既有调用点（`newPanel()` 与
`test警示时复制错误按钮直显不折叠`）不受影响。剪贴板断言走 `installFakeClipboard`（T-ClipboardIso 内存剪贴板），
不碰系统剪贴板。

**定向读数**：`SqlPreviewTopRowLayoutTest` tests=13 failures=0 errors=0 skipped=0；受影响既有类
`CopyFeedbackUiTest`/`XmlPreviewPanelTest`/`SqlPreviewPanelMetaHintTooltipTest`/`SqlPreviewPanelInfoLayoutTest`
合计 tests=31 failures=0 errors=0 skipped=0。`compileKotlin compileTestKotlin` BUILD SUCCESSFUL。

**反向验证**（三档，摘除后跑同一 `--tests "*SqlPreviewTopRowLayoutTest"`）：

| 档 | 摘除动作 | `test只有性能建议时…` | `test只有警示时…` | `test…皆空时隐藏…` |
| --- | --- | --- | --- | --- |
| 1 | `copyError` 只留 `currentWarning` 分支 | 红 | 绿 | 绿 |
| 2 | `copyError` 只留 perf 分支 | 绿 | 红 | 绿 |
| 3 | 可见性判据只留 `currentWarning != null` | 红（可见性断言） | 绿 | 绿 |

原始计数行见 `### D309 反向验证读数` 小节（追加在本节末尾）。

**未做/边界**：`moreActions()` 未加「复制性能建议」第二入口（计划册 §三「顺带」已定本册不做）。

#### D309 反向验证读数

三档均为「临时改生产代码 → 跑 `--tests "*SqlPreviewTopRowLayoutTest"` → 记录计数 → 还原」。还原后
`git diff` 为空（回到提交 `00f85ee20`）。

| 档 | 摘除动作 | 原始计数行 | 变红的用例与断言 |
| --- | --- | --- | --- |
| 1 | `copyError()` 删掉 `metaPerfSegments.forEach { lines += it.text }`（只留 warning 分支） | `tests=13 failures=2 errors=0 skipped=0` | `test只有性能建议时复制错误按钮可见且复制原文` → `只有性能建议时复制应返回 true`；`test警示与性能建议并存时复制内容含两段且警示在前` → `复制内容应含第一条 perf 原文` |
| 2 | `copyError()` 删掉 `currentWarning?.let { lines += it }`（只留 perf 分支） | `tests=13 failures=2 errors=0 skipped=0` | `test只有警示时复制内容为警示全文` → `只有警示时复制应返回 true`；`test…两段且警示在前` → `复制内容应含警示全文` |
| 3 | `hasCopyableMessage()` 改为仅 `currentWarning != null` | `tests=13 failures=1 errors=0 skipped=0` | `test只有性能建议时复制错误按钮可见且复制原文` → `只有性能建议时按钮必须可见（D309 核心缺口）` |

第三档（可见性只认 warning）**只**红了 perf-only 那一例，而第 1/2 档各自红的正是对应的复制分支——三档
互为交叉对照，「只改可见性不改复制内容」与「只改复制内容不放宽可见性」两种半截修法都被抓住。
还原后复跑：`tests=13 failures=0 errors=0 skipped=0`。

### D310（t-plantree-more）

**分支 / 基线**：`t-plantree-more`，基线 `1fc877f11`。工作树 `F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer/.worktrees/t-plantree-more`。

**改动文件**

| 文件 | 改动 |
| --- | --- |
| `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelResultView.kt` | `toolbar()` 删掉 `planTreeButton` 的 `add` 与其创建块；`moreActions()` 追加末位第十一项 `panel.explain.planTree → explainSql(forceStructured = true)`，并更正过时的「四项」注释为当前十一项清单；删除 `updatePlanTreeButtonVisibility()`（在原位置留 D310 说明块）；`updateMeta` 的调用点同步改为注释说明 |
| `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanel.kt` | 删除 `planTreeButton: JButton?` 字段及其 KDoc |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewTopRowLayoutTest.kt` | 十项断言改十一项（message 追加 D310 理由）；同用例内补两条归位断言（主按钮行不含 / 菜单含）；新增红线用例 `test更多菜单查看计划树_点击不写结构化渲染配置` + `MySqlTarget` 夹具 |
| `CHANGELOG.md` | `[Unreleased] → Changed` 增一条 D310 用户可感说明（提交哈希 `2688f5797`） |

**关键决定**

1. **第十一项放在末位**（DML 影响面之后）。理由：既有十项顺序零扰动（守卫钉着那十项顺序）；语义上与同族的「DML 影响面」相邻——都是一次性只读旁路预演。已写进 `moreActions()` 末项注释。
2. **常驻、不按方言过滤**（与 D273 原「只有支持的方言才点亮」是**行为变更**）：菜单项忽隐忽现比「点了给理由」更难理解；方言不支持时由 `explainSql(forceStructured = true)` 内部 `ExplainPanelChannel.decide()` 的格式白名单回退并说明原因（`D273_强制也不能绕过不硬解析红线_TEXT/XML档仍直送`、`D273_强制时无数据源/无Database插件/未回填问号仍回退并给理由` 五例钉住）。断言复杂化也避免了。
3. **`updatePlanTreeButtonVisibility()` 删除，不留空实现**：它的唯一职责是按方言点亮那个直显按钮；入口进菜单后常驻，没有可见性要刷新。留空壳会成为死代码诱饵（下次有人按它加过滤，菜单又开始忽隐忽现）。调用点（`updateMeta` 约 :918）一并删掉，只留一行注释说明去向。
4. **红线**（D273 不变）：动作体仍 `explainSql(forceStructured = true)`，一字未改；未新增任何配置写入。

**红线断言写法**（补 r47 册「未做面板层『点击不写配置』断言」）

- 读的设置项：`PluginSettings.getInstance().state.explainStructuredRender`（默认 `false`，`PluginSettings.kt:636`；写入点只有 `PluginSettingsPanel` 显式勾选与 `enableStructuredExplainAndRetry` 的「启用并重试」动作）。
- 构造：`newPanel()`（预览 SQL 含未回填 `?`）+ `explainBoundDsForTest = { MySqlTarget() }`（URL `jdbc:mysql`，方言 MySQL）+ `explainDatabaseAvailableForTest = { true }` → `decide()` 落 `DirectFallback(UNFILLED_PARAMS)`（不执行、不弹源选择器）。
- 取动作体：`panel.moreActions().firstOrNull { it.first == planTreeText }?.second`，直调，**不弹真实弹层**（不调 `showMoreActionsPopup()`）。
- 双断言：①`panel.explainStructuredGeneration` 递增（证明真的进了 EXPLAIN 提交链，不是前置早退空过 = 防空绿）；②`settings.explainStructuredRender` 仍为 `false`。

**定向读数**

- `./gradlew compileKotlin compileTestKotlin`：BUILD SUCCESSFUL（exit 0，无 error）。
- `./gradlew test --tests "*SqlPreviewTopRowLayoutTest" --tests "*ExplainPanelChannelTest"`：
  - `TEST-…ExplainPanelChannelTest.xml`：`tests="19" skipped="0" failures="0" errors="0"`
  - `TEST-…SqlPreviewTopRowLayoutTest.xml`：`tests="10" skipped="0" failures="0" errors="0"`

**反向验证（三组探针，均实测变红后还原）**

| 探针 | 形态 | 读数 |
| --- | --- | --- |
| A | 摘掉 `moreActions()` 第十一项 | `10 tests completed, 2 failed` —— `test直显按钮集合_高频保留低频折叠`（十一项断言）与 `test更多菜单查看计划树_点击不写结构化渲染配置`（找不到动作）各红一条 |
| B | `toolbar()` 加回 `add(planTreeButton)` 等价按钮 | `10 tests completed, 1 failed` —— `test直显按钮集合_高频保留低频折叠`，失败文案「主按钮行不应再直显「查看计划树」（D310 已移入「更多」）」 |
| C | 动作体临时写 `explainStructuredRender = true` | `10 tests completed, 1 failed` —— `test更多菜单查看计划树_点击不写结构化渲染配置`，失败文案「点「查看计划树」不得把 explainStructuredRender 写成 true（D273 红线：不写任何设置项）」 |

三组还原后最终重跑全绿（19 + 10，0 失败）。

**行为变更声明**：原 D273 按钮「只有支持结构化渲染的方言才点亮」，现在「更多」菜单项**常驻**（所有方言都在场）；点击不支持结构化格式（Oracle / SQL Server 等 TEXT/XML 档）时按既有降级链回退原生控制台并给原因，不再是「按钮消失」。主按钮行少一个按钮。

**未做 / 风险**

- 未做 6 方言真机点验（MySQL/PG/Oracle/SQL Server/DM/openGauss 各点一次菜单项），与本轮同类只到代码 + 单测层；真机点验留给验收文档的 runIde 走查。
- `docs/验收文档/20261128-2330-T-ExplainPlanTreeButton-…-验收文档.md` 里仍写着「按钮 / 按钮行」形态，本次未顺手改该文档（不在本车道 write_set）。
- 全量交 CI（按仓纪律本地不跑 `testShards` / `verifyGate`）。

### D311（t-mpj-default-alias）

**第 0 步取证：档 1（脱离数据源直接渲染 MPJ SQL）**，前提成立、未被证伪。

探针（一次性，不入库）：`C:/Users/USER/AppData/Local/Temp/mpj-probe/src/Probe{,2,3,4,5}.java`，
`javac`/`java` 直接调 `MPJLambdaWrapper#getFrom()/getSqlSelect()/getDeleteSql()`，无 JDBC、无数据源。

classpath（全部取自本地 `~/.m2`）：
- mybatis-plus-join-core / -annotation / -wrapper-ext / -adapter-base / -adapter-v355 /
  -adapter-jsqlparser-v46 均 1.5.8
- mybatis-plus-extension / -core / -annotation / -jsqlparser 3.5.18（本地无 3.5.16，按 >=3.5.6 走同一 `Adapter`，不影响别名逻辑）
- mybatis 3.5.19

实测读数：
```
LEFT JOIN user_address t1 ON (t1.user_id = t.id)
SELECT t.id,t1.id,t1.user_id FROM user t LEFT JOIN user_address t1 ON (t1.user_id = t.id)
LEFT JOIN user_address t1 ... LEFT JOIN user_area t2
LEFT JOIN user_address addr ... LEFT JOIN user_area t2          ← 显式别名仍占一个序号
LEFT JOIN user_dept d ON ... LEFT JOIN user_address t1 ...      ← raw 字符串 join 不占序号
addr a ... b ... LEFT JOIN user_dept t3                          ← 显式别名逐个占号
LEFT JOIN (SELECT t.id ... FROM user_address t WHERE ...) t1     ← MConsumer：内层 t，外层 t1
(SELECT st.id,st.user_id FROM user_address st)                   ← selectSub 走 st
SELECT t.id,t.user_id FROM user_address ... WHERE t.id IN (?)    ← fill 内部裸 t，无序号
UPDATE ... LEFT JOIN user_address t1 ... LEFT JOIN user_area t2
D DELETE = t2（delete(AreaDO.class)）/ D2 DELETE = t,t1（deleteAll）
from(子查询) 不消耗序号
```

**改动**（提交 `25f96f01f`）：
- `WrapperConverter.kt`：新增 `MpjDefaultJoinAlias` / `MpjJoinAliases` / `explicitJoinAlias` /
  `assignMpjJoinAliases`——一条链**只分配一次**，`MpjJoinSupport.parseJoin` 与
  `MpjLambdaConverter.parseJoin/parseCollection/fill` 读同一份（避免 ON 与 FROM 各算一份，重现 A47）。
  显式别名优先但仍占号；非类 join（raw SQL / `join(keyWord,...)`）不占号。
- `MpjLambdaConverter.kt`：`buildAliasToTable` 改读共享分配结果；`parseJoin` 兜底不再用
  `replaceFirstChar`；子表 MConsumer 子查询内层裸 `t`、外层 join 序号；
  `parseFill` 渲染别名**显式**取裸 `t`（关键：不跟随 `aliasToTable` 的 key，否则会变成 `t1` 这个新错别名）。
- `UpdateJoinConverter.kt` / `DeleteJoinConverter.kt`：同一分配器 + `delete(Class)`/`deleteAll` 目标用 join 别名。

**全仓 `replaceFirstChar` / `addressDO` 逐处结论**：

| 位置 | 结论 | 理由 |
| --- | --- | --- |
| `MpjLambdaConverter.kt:458 buildAliasToTable` 原兜底 | **改** | 主缺陷点，改读共享分配 |
| `MpjLambdaConverter.kt:691 parseJoin` 原兜底 | **改** | 第二个主落点 |
| `WrapperConverter.kt:438 MpjJoinSupport.parseJoin` 原兜底 | **改** | UPDATE/DELETE 联表共用，同族 |
| `MpjLambdaConverter.kt:380 parseFill` EntityRefArg 分支 | **改（改为裸 t）** | 探针实测 fill 是独立 wrapper |
| `MpjLambdaConverter.kt:760` 子表 MConsumer `subAlias` | **改** | 内层裸 t、外层序号 |
| `MpjLambdaConverter.kt:1097` selectCollection 普通形态 | **改（对齐同子表 join 别名）** | 无匹配 join 时保留类名兜底 |
| `MpjLambdaConverter.kt:1096→1179` 嵌套 collection 孙表 `grandAlias` | **不改** | 三层 collection 的外键列名约定是 `grandAlias_父表_id`，属结果映射键族；无 MPJ 探针读数支持改成序号，留作已知边界 |
| `DeleteJoinConverter.kt:130 delete(Class)` 目标 | **改** | 探针 D 实测目标是 `t2`，不是类名 |
| `WrapperConverter.kt:438`（UpdateJoin/DeleteJoin 路径） | **改** | 同上 |
| `EntityResolver.kt:632 inferTableName` | **不改** | 表名推断（INFERENCE_CAMEL 策略），与 join 别名无关 |
| `jpa/CriteriaQueryConverter.kt:483` | **不改** | JPA 关联别名，非 MPJ |
| `PerfRulesBatch4Test.kt:85` 的 `addressDO` 字符串 | **不改** | 性能规则样本 SQL 文本，与别名语义无关 |
| `reverse/SqlToJavaRoundTripTest`、`SqlReverseParserTest` 的 `stationInfoEntity` | **不改** | SQL→Java 反向解析样本，手工书写的别名 |
| `JoinDiagramGenerator` 显示别名 | **不改** | 计划册 §四 明令不动 |

**已知边界**（写进代码注释与本节）：
- `ConfigProperties.tableAlias` 允许用户全局改前缀，本仓固定按默认 `t` 推断（计划册 §四 已登记）。
- 嵌套 collection（三层）孙表别名仍走类名，未按序号处理（无探针读数，避免凭空发明）。
- selectCollection 普通形态若链上没有同子表 leftJoin（MPJ 官方要求必须有），保留类名兜底。

**测试**：`MpjJoinOnAliasConverterTest` 七处、`MpjJoinExtConverterTest`、`MpjFillConverterTest`、
`UpdateJoinDeleteJoinConverterTest`、`UpdateDeleteMpjConverterTest`、`SqlPreviewServiceConfigTest`、
`ConsumerMethodsCoverageTest`、`WrapperLocatorTest`、`SqlPreviewServiceUpdateTest` 期望同步翻新。
新增 6 例：多表 t1/t2、显式别名占号、raw join 不占号、from 子查询不占号、fill 钉死 `FROM station t`、delete 目标。

**定向读数（终轮，9 个测试类）**：184 tests / 0 failures / 0 errors / 0 skipped——
MpjJoinOnAlias 7、MpjJoinExt 25、MpjFill 13、UpdateJoinDeleteJoin 13、UpdateDeleteMpj 32、
WrapperLocator 33、ConsumerMethodsCoverage 33、SqlPreviewServiceConfig 18、SqlPreviewServiceUpdate 10。
（首轮只跑 4 个类时是 58/0/0/0；扩面后补翻新了 UpdateDeleteMpj / UI 端到端的同类落点，提交 `0fdc95735`。）

**反向验证**（两次读数）：
- 把 `assignMpjJoinAliases` 的兜底改回 `replaceFirstChar` → 58 tests / **23 failed**
  （含全部 4 个新增序号用例与 A47 七处）；
- 把 `parseFill` 的裸 `t` 改回跟随 join 别名 → 13 tests / **5 failed**
  （含 `D311_fill渲染使用裸t而非join别名或类名`）；
- 两处均还原后 `git diff` 为空，重跑全绿。

**未做 / 已知边界**：
- 嵌套 collection（三层）孙表别名仍走类名（`grandAlias_父表_id` 外键约定属结果映射键族），无探针读数不改成序号。
- 用户全局改 `ConfigProperties.tableAlias` 前缀时不跟随（本仓固定 `t`，计划册 §四 已登记）。
- 未跑全量（`testShards` / `verifyGate`）——按仓库纪律交 CI。

---

### 三路集成（t-integrate，主控收口）

三条车道各自独立工作树 + 扁平分支，从同一基线 `1fc877f11` 起步，由主控合并到 `t-integrate`：

| 车道 | 分支 | 提交 |
| --- | --- | --- |
| D309 | `t-warn-parity` | `00f85ee20` 生产+测试 / `04553c136` 反向读数回填 / `9eca4fa31` CHANGELOG |
| D310 | `t-plantree-more` | `2688f5797` 生产+测试 / `e160d202d` 回填 |
| D311 | `t-mpj-default-alias` | `25f96f01f` 生产 / `0fdc95735` 同族期望翻新 / `b067aaff2` 回填 |

**冲突面（实测，与派活时的预判对照）**：

- 预期硬冲突 `SqlPreviewTopRowLayoutTest.kt`（D309 加 perf 用例 / D310 改十项断言）——**实际自动合成，零冲突**。区域分工（D309 在 helpers 之后追加、D310 在 `:162` 改断言）确实互不重叠；合并后该文件 14 例（原 10 + D309 四例），D310 的十一项断言与红线用例都在。
- 预期自动合 `SqlPreviewPanelResultView.kt`（D309 尾部 / D310 顶部与 `:787`）——**实际自动合成**，零冲突。
- **实际唯一冲突**：计划册本文件 §六 的 `add/add`（三路各自从基线新增同一文件、各写自己的 `### Dxxx（分支名）` 小节）。解法＝保留三方小节、按 D 序并列、删冲突标记；正文 §一~§五 自动合成。
- D311 的 13 个代码/测试文件（含 `WrapperConverter.kt` 共享分配器、`MpjLambdaConverter.kt`、`DeleteJoinConverter.kt`、`UpdateJoinConverter.kt`）与另两路**零文件重叠**，全部自动合成。

**集成态权威读数（主控本地实跑，非各路自报）**：

- `compileKotlin compileTestKotlin`：**BUILD SUCCESSFUL**（4m48s）。
  - 注：首跑撞 `ProductReleasesListingValueSource` 的 `SSLHandshakeException`（联网查 JetBrains 产品版本失败，与代码无关），加 `--no-configuration-cache` 绕过。
- 全量定向 12 类：**tests=220 failures=0 errors=0 skipped=0**。逐类用例数（防「过滤没命中→空绿」）：

```
ConsumerMethodsCoverageTest         33 / ExplainPanelChannelTest              19
ExplainStructuredDefaultOffGuardTest 3 / MpjFillConverterTest                 13
MpjJoinExtConverterTest             25 / MpjJoinOnAliasConverterTest           7
SqlPreviewServiceConfigTest         18 / SqlPreviewServiceUpdateTest          10
SqlPreviewTopRowLayoutTest          14 / UpdateDeleteMpjConverterTest         32
UpdateJoinDeleteJoinConverterTest   13 / WrapperLocatorTest                   33
```

**主控独立复核（不看子代理报告，直接读产物）**：

- D309：`copyError()` 拼接逻辑、`hasCopyableMessage()` 同源判据、四处按钮可见性赋值点（`ResultView:934` / `SqlView:735` 直写 false / `ParamPanel:2244` 直写 true）逐处核对；测试调用的 `PerfWarning` 构造顺序、`installFakeClipboard`/`seedText`、`makeResult(perfWarnings=)` 全部确认真实存在。
- D310：`planTreeButton` 字段与 `updatePlanTreeButtonVisibility()` 确已删除、无死代码残留（`grep` 仅命中注释）；红线用例用的 4 个测试钩子（`explainBoundDsForTest` 等）确认全部是既有设施、非杜撰。
- D311：`assignMpjJoinAliases` 的 `nextIndex++` 位于显式别名判定**之前**（故显式别名仍占号）；`IdentityHashMap` 按调用对象身份索引（逐字相同的两个 join 不会被合并）；`isClassJoin` 排除 `join` 关键字与含 SQL 结构的字符串形态；fill 的 `lookupAlias`（查表）与 `childAlias`（渲染，恒裸 `t`）已分离并有专门用例。剩余 2 处 `replaceFirstChar`（`:1117`/`:1187`）确认属报告所列「不改」项、理由成立。

**主控在实施中拦下的一处**：派活原写「所有类名兜底统一改 `t`+序号」，但 D311 第 0 步探针实测 fill 内部是裸 `t`（MPJ 的 `FillUtils.doFill` 新建独立 wrapper，无 join 序号）。若按原派活做，fill 会从 `addressDO` 改成 `t1`——另一个错别名，且因 `classToAlias` 同步改写会自洽地骗过测试（「守卫把缺陷当契约」的第二种形态）。已当场要求显式钉「fill 渲染＝`FROM … t`」用例。

**未做**：`testShards` / `verifyGate` 交 CI；6 方言真机点验留给验收文档（见下节）。

### 真机验收（2026-11-30，runIde 沙盒全屏走查）

**环境**：master `b6119bc15`；沙盒 `.intellijPlatform/sandbox/mybatis-plus-sql-visualizer`（IU-2024.3.7.1）；demo `d3837843`；robot-server 8580；IDE 全屏 1936×1048 置顶（`SW_MAXIMIZE`，非 `SW_RESTORE`）。

| 项 | 结论 | 真机读数 |
|---|---|---|
| **D311** 无显式别名 join 对齐 `tN` | ☑ **通过** | `UserServiceImpl` `selectAllJoinedEntity` 预览：`SELECT t.id…t.head_img, t1.id…t1.status FROM "user" t LEFT JOIN user_address t1 ON t1.user_id = t.id WHERE t.id = 1` —— 11 列、别名 `t1`、ON 两侧归属正确 |
| **D309** perfWarnings 纳入可复制面 | ☑ **通过** | `WrapperExtServiceImpl` `listBySqlFragment`（有 `gtSql` 红字 + `ORDER BY` 无 `LIMIT`）→ 点「复制错误信息」后剪贴板两段：`⚠ [预览] 有 2 个链方法无法静态解析…` + `ℹ ORDER BY 无 LIMIT —— 可能返回大量结果集，建议添加 LIMIT`，换行分隔、警示在前 |
| **D310** 查看计划树归入「更多」 | ☑ **通过** | 主按钮行 7 个 JButton 无它；菜单 11 项、末项为「查看计划树」；点击后走结构化通道并如实降级（fail-open）；`explainStructuredRender` 在配置文件中 `grep -c` = 0 |
| 回归：XML `<sql>` 片段实体解码 | ☑ **通过** | `RoleMapper.xml` 输出 `WHERE id >= ? AND id < ?` |
| 回归：MPJ 5 参显式别名 | ☑ **通过** | `DeviceInfoServiceImpl` 输出 `LEFT JOIN station_info st ON st.station_id = t.id` |

**验收中排除的两个假疑点**（都定位到已有登记项，非本轮回归）：

1. **「17 列重复」**：首次读到的是 `selectAllFilteredColumns`（链内含 **3** 个列展开调用：两个 `selectAll` + 一个 `selectFilter`），预览 17 列、AddressDO 的列出现两遍（`t1.*` 与 `t.*`）。`git diff 1fc877f11..b6119bc15` 证明 D311 **未碰** `parseSelectAll`/`expandSelectAll`/`selectFilter`；探针实测标准 `selectAllJoinedEntity` 形态是 **11 列**。属 **D298 已登记的已知残差**（`selectFilter` 在已 join 表上仍用主表别名）。
2. **第 9 步引号告警未出现**：当前数据源 URL 带 `sessionVariables=sql_mode=ANSI_QUOTES`，`DialectQuoteMismatchRule` 按设计在 `ansiQuotes==true` 时不报。属环境差异；D309 改用可稳定触发 perf 的靶子（`ORDER BY` 无 `LIMIT`，severity=INFO → `ℹ` 前缀）验证。

**验收中采取的取证纠正**（下次别重踩）：

- **光标必须落在链的 token 上**：`goto_text(".selectAll(AddressDO.class)")` 命中的是**方法体上方 KDoc 注释里**的同一串（KDoc 逐字引用了期望形态），读到的其实是别的方法。改用方法签名（KDoc 无此名）或方法体独有片段。
- **`Ctrl+G` / `Ctrl+F` 的 IME 陷阱**：`Go to Line:Column` 是**独立前台窗口**，`force_en_us(hwnd 主窗)` 对它无效，`typewrite` 被中文 IME 吞。必须在前台切到对话框后再调一次 `force_en_us()`（无参＝当前前台）。
- **预览浮窗的鼠标合成点击常不生效**，`robot.click_component(xpath)` 有效（「复制错误信息」是 `(//div[@class='JButton'])[1]`）。
- **浮窗 `Esc` 关不掉**，要点面板右上角 ×；× 的 x 随面板宽度变（1290 宽 ≈958，更宽 ≈1035），点错就落在浮窗上。
- **菜单项用键盘**：`ListPopup` 初始选中第一项，`Down×(n−1)+Enter` 命中第 n 项；鼠标点 JBPopup 菜单项不可靠。

**验收中修复的文档瑕疵**：`moreActions()` 实为 **11 项**，但断言 message / CHANGELOG / 验收文档曾写「十项」（根源是更早把「换源」漏数，写「九项」实为 10 个）。已按 GUI 逐项核对统一为「十一项」，并同步 `SqlPreviewPanelResultView` 三处注释；断言本身（11 元素 `listOf` 与顺序）未动。

**方言切换常驻性（2026-11-30 补做，Oracle 档）**：正常退出沙盒 → 写 `.idea/mp-sql-visualizer-project.xml`（`useProjectSettings=true`/`dialectAuto=false`/`dialect=Oracle`）→ 重启（避免 IDE 内存态覆盖外部写入）。

| 项 | 结论 | 读数 |
|---|---|---|
| 方言切换生效 | ☑ 通过 | 面板 `方言: MySQL` → **`方言: Oracle（手动指定）`** |
| 菜单项不随方言消失（D310 常驻） | ☑ 通过 | Oracle 下 `更多` 仍 11 项、末项「查看计划树」在场，逐项与 MySQL 时一致 |
| TEXT 档点击给理由 | ☑ 通过 | 点它出 Oracle 专属通知「该方言把执行计划登记进 PLAN_TABLE 且不返回计划行；请在同一连接上运行 `SELECT * FROM TABLE(DBMS_XPLAN.DISPLAY)` 查看计划」+ 面板「没有与该 SQL 方言（Oracle）匹配的已配置数据源…」 |

**未做**：XML 档（SQL Server）与其余代表方言的降级文案未逐一验证——同一条 `moreActions()` 静态列表 + 同一 `decide()` 降级链，Oracle TEXT 档已覆盖该分支典型形态。

### CI 红复盘（2026-11-30 推送后暴露并修复）

**现象**：push master 后 `push-test.yml` 的 `test (1)(3)(5)` 三个分片红、`(2)(4)` 与 fast 全绿。本地 220 例定向当时全绿。

**归属判定（关键，差点判错）**：先比对了 `b6119bc15` 与最新 head 的失败清单——**完全一致**，一度以为「既有红」。但 `b6119bc15` **已经包含 D309/D310/D311 的合并**，拿它当基线等于拿改动后比改动后。真正干净的基线是 `1fc877f11`（三件之前）：它的 test 分片**全部绿**（只有 `fast (2)` 红，那是另一处既有 flaky，本轮 run 已自愈）。⇒ **这 11 例是本轮引入**。

**根因**：D311 把无显式别名的 join 别名从「实体类名首字母小写」改成 `t1/t2…`，这是一次**全仓语义变更**，但只翻新了 `converter/` 包下的测试，**漏了 `ui/` 包里的三个重度测试类**：

| 测试类 | 失败例数 | 旧期望别名 |
|---|---|---|
| `SqlPreviewServiceLogicDeleteAndChainTest` | 7 | `orderItemEntity` |
| `SqlPreviewServicePreviewTest` | 3 | `stationSchemeMerchantInfo` / `merchantEntity` / `stationInfoEntity` |
| `SqlPreviewServiceOfficialApiTest` | 1 | `relEntity` |

**为什么本地 220 例没抓到**：那批定向按「机制相关」挑的是 `converter/*` + `SqlPreviewTopRowLayoutTest` 等，`SqlPreviewService*` 这三个类走 PSI fixture 的重度路径、跑得慢，未被纳入。**教训：别名/列归属这类全局语义变更，不能用「机制相关类」圈定定向范围，必须全仓扫「期望 SQL 里含类名小写别名」的形态**（本轮用 `grep -rnE "JOIN [a-z_]+ [a-z][A-Za-z]*( ON|\.)"` 扫，其余命中全是显式别名如 `ua`/`m`/`d`，与 D311 无关）。

**修复**：三文件期望的 join 别名改 `t1`（单 join 场景，序号从 1 起）。定向复跑 **61 例 0 失败**（18+21+22），随后推 CI 复核。

