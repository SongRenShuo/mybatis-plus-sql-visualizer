---
name: project-preview-warn-action-parity-20261130
description: T-PreviewWarnActionParity（D309~D311）已交付——预览面板两条警示通道
  （currentWarning / perfWarnings）对齐、「查看计划树」移入「更多」、MPJ 无显式别名 join 对齐 tN；
  2026-11-30 合流 master 并推双仓，含三车道合并实况与 fill 别名陷阱；
  **2026-11-30 真机验收三件全通过（t1 别名 / 复制两段 / 菜单末位 + 红线零写入），
  并结案两个假缺陷（17 列=D298 已知残差、引号警告不报=数据源 ANSI_QUOTES）**
metadata:
  node_type: memory
  type: project
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

# T-PreviewWarnActionParity（D309~D311，2026-11-30 已交付）

来源：用户接手发行后冒烟验收看第 6 步（XML 片段，PASS）与第 9 步（MPJ 联表）截图提出的
「9 这种情况缺少复制错误信息按钮」「查看计划树移动到更多更合适吧」，外加实施前实测查出的
第三个（更严重）问题。计划册：
`docs/开发计划/20261130-1342-T-PreviewWarnActionParity-…-开发计划.md`。
新占 D309/D310/D311（D312 被 `docs/验收文档/20261016-T-DevFullUI-…` 里的 PID 字段偶然命中，跳过）。

**状态**：三路全部实施并合流 master（`b6119bc15`），已推 Gitee + GitHub 双仓（三方 sha 一致）。
提交流水：D309 `00f85ee20`/`04553c136`/`9eca4fa31`、D310 `2688f5797`/`e160d202d`、
D311 `25f96f01f`/`0fdc95735`/`b067aaff2`，集成态收口 `88b7ffa6b`/`b6119bc15`。

## 2026-11-30 真机验收（runIde 243 沙盒，全屏 1936×1048 置顶）

| 项 | 结论 | 读数 |
|---|---|---|
| D311 别名 | ✅ | `LEFT JOIN user_address t1 ON t1.user_id = t.id`，SELECT 11 列无重复 |
| D309 复制 | ✅ | 点按钮后剪贴板两段：`⚠ [预览] 有 2 个链方法无法静态解析…` + `ℹ ORDER BY 无 LIMIT…` |
| D310 归位 | ✅ | 主按钮行 7 个无「查看计划树」；「更多」菜单末位有 |
| D273 红线 | ✅ | 点完计划树后 `mp-sql-visualizer.xml` 仍**无** `explainStructuredRender` 键 |
| 回归 XML 解码 | ✅ | `<sql>` 片段内 `&gt;=`/`&lt;` 正确输出 `>=`/`<` |
| 回归 显式别名 | ✅ | 5 参 `leftJoin(...,"st",...)` 的 `st` 未被序号覆盖 |
| **未做** | — | 「切方言后菜单项仍常驻」只到代码+单测层（要重启 IDE 才能可靠切方言，写配置文件会被内存态覆盖） |

D310 点击降级路径也验到了：数据源不匹配时出红字「没有与该 SQL 方言（MySQL）匹配的已配置数据源」
+ 通知「已回退原生控制台」，是设计好的 fail-open。

**验收中两个「看着像缺陷、实为环境/既有」的排除，方法可复用**：

1. **「17 列重复」不是 D311 回归**。第一次读数 SELECT 里 AddressDO 的列出现两遍（`t1.*` + 前缀错成 `t`
   的 6 列）。根因是**光标落在 `selectAllFilteredColumns`**（该方法的链有 3 个列展开调用：
   两个 `selectAll` + 一个 `selectFilter`），且那次定位串命中了 KDoc。两条判据结案：
   ① `git diff 1fc877f11..HEAD -- .../MpjLambdaConverter.kt .../WrapperConverter.kt | grep -i "selectFilter|parseSelectAll|expandSelectAll"` **零命中** ⇒ D311 完全没碰列展开；
   ② 静态链探针证明 `selectAllJoinedEntity` 的真实形态是 **11 列**，与用户原始截图一致。
   17 列属 **D298 已登记的已知残差**（`selectFilter` 在已 join 表上仍用主表别名展开列）。
2. **第 9 步的 ⚠ 引号警告这次不出现，是环境差异**：`mpj_demo` 与 `mp_demo` 两个 MySQL 数据源的 URL 都带
   `sessionVariables=sql_mode=ANSI_QUOTES`，`DialectQuoteMismatchRule` 在 `ansiQuotes==true` 时按设计
   **不报**。改用「`ORDER BY` 无 `LIMIT`」这个不依赖数据源状态的规则做 D309 靶子。

**菜单项数文案错（文档瑕疵，非功能缺陷）**：`moreActions()` 实际 **11 项**，但
`SqlPreviewTopRowLayoutTest` 的 message 与 CHANGELOG/验收文档写「十项」。根源是 D310 之前那条 message
就写着「九项」而列表实为 10 个（**漏数「切换数据源」**），D310 加一项后改成「十项」把错位继承。
`assertEquals` 本身一直是 11 对 11（所以全绿），只有文案错。教训：**数列表项时按 `listOf` 元素逐个点，
不要凭「九项+1=十项」推算**。

## 核心机制：预览面板有两条**从不交汇**的警示通道

| 通道 | 数据源 | 呈现 | 复制出口（修前） |
|---|---|---|---|
| 渲染/解析警示 | `PreviewResult.warning` → `currentWarning` | 黄色 `DegradationBanner` + 红 meta 文本 | 「复制错误信息」按钮 |
| 性能建议 | `PreviewResult.perfWarnings` → `metaPerfSegments` | 独立 `perfRow`/`perfLabel` 的 `<font>` 着色 HTML | **无** |

所以「第 9 步有 ⚠ 却没复制按钮」是**代码自洽但不是用户自洽**。只把可见性改成
`|| perfWarnings 非空` 会得到「按钮出现、点了复制 null」的半截修法。

**修法定案（D309）**：复制内容扩为「`currentWarning` + `metaPerfSegments` 全部 text」用 `"\n"` 拼；
可见性判据抽成 `hasCopyableMessage()`（= 两者任一非空）与复制内容**同源**。
perf 段直接取 `metaPerfSegments` 而非重调 `localizeWarning`——那是 perf 行的渲染源，天然同源且不经宽度预算截断。
分隔符选换行而非 perf 行可见的「；」：单条 perf 文案自身含逗号分号，用「；」会黏成一句。

**四处触点的差异处置（不要一刀切）**：
- `ResultView` 可见性 → 改用同源判据
- `SqlView.clear()` 清空态 → **保留直写 `false`**（`currentWarning` 与 `metaPerfSegments` 复位时机不同步，
  用同源判据会读到上一轮残留 perf 段；终态必两者皆空）
- `ParamPanel.showEmptyClipboardHint()` → **保留直写 `true`**（上一行已把提示文案写进 `currentWarning`，
  两种写法恒等价；且该提示与 perf 无因果）

## D310：「查看计划树」移入「更多」

- 主按钮行删除 `planTreeButton`，落成 `moreActions()` **末位第十项**（既有九项顺序零扰动）
- **行为变更**：改为**常驻不按方言过滤**——TEXT/XML 档仍不做结构化硬解析（红线），但拒绝方式从
  「不给你入口」变成「点了告诉你为什么」。理由：菜单项随方言忽隐忽现比给理由更难理解
- `updatePlanTreeButtonVisibility()` 与 `planTreeButton` 字段**一并删除、不留空壳**（空实现会成为
  下次有人按它加过滤的死代码诱饵）
- 补上 r47 册遗留的「点击不写 `explainStructuredRender`」面板层断言。**防假绿要点**：不只断言设置项仍
  false，还必须断言 `explainStructuredGeneration` **递增**——证明真进了 EXPLAIN 提交链，否则
  「什么都没发生所以配置没变」也是绿
- **附带损失**：`moreActions()` 是 `List<Pair<String, () -> Unit>>`，菜单项**无 tooltip 承载位**，
  原按钮的「本次以结构化视图…不修改你的设置」文案失效；`panel.explain.planTree.tip` 成孤儿 key，
  已从中英两份 properties 删除。要补 tooltip 得改列表项类型，会动被三处守卫钉住的列表结构

## D311：MPJ 无显式别名 join 对齐 `tN`

见 [[reference-mp-last-overwrite-and-count-sql-semantics]] §7。实现落在共享分配器
`assignMpjJoinAliases`（`WrapperConverter.kt`），**一条链只分配一次**，`MpjJoinSupport.parseJoin`、
`MpjLambdaConverter.parseJoin/parseCollection/fill`、`DeleteJoinConverter` 全部读同一份——
避免 ON 与 FROM 各算一份重现 A47。键用 `IdentityHashMap<WrapperCall, String>`（按调用对象身份，
逐字相同的两个 join 是不同的表序号）。

## 三车道合并实况（与派活预判对照）

| 预判 | 实际 |
|---|---|
| `SqlPreviewPanelResultView.kt` 两路改不同区域 → 自动合 | ✅ 自动合成 |
| `SqlPreviewTopRowLayoutTest.kt` 是**唯一硬冲突**（D309 加用例 / D310 改断言） | ❌ **零冲突，自动合成** |
| — | **真正唯一冲突**：计划册 §六 `add/add`（三路各自新增同一文件、各写自己的 `### Dxxx（分支名）` 小节） |

教训：派活时让每路在计划册 §六 用 `### Dxxx（分支名）` 三级标题各写一段，冲突就退化成
「两边段落并列」，删冲突标记即可，正文 §一~§五 自动合。

集成态权威读数（主控本地实跑）：`compileKotlin compileTestKotlin` BUILD SUCCESSFUL；
12 个测试类 **tests=220 failures=0 errors=0 skipped=0**（逐类用例数已核，防空绿）。

## 踩到的构建坑

冷集成树首跑 `compileKotlin` 报 `SSLHandshakeException: Remote host terminated the handshake`
（`ProductReleasesListingValueSource` 联网查 JetBrains 产品版本失败，**与代码无关**），
表现为 configuration cache 存不下、`BUILD FAILED`。加 `--no-configuration-cache` 即通。

## 验收文档更新的取舍（D273 那份）

D310 改了交互形态，`docs/验收文档/20261128-2330-T-ExplainPlanTreeButton-…` 三处口径失效。
做法是**不改写历史真机读数**（2026-11-29 的 8→7→7→8 按钮数、sha256 配置零写入都是当时真实结果），
改为：头部与 §1.1 加双列对照（旧形态 vs 新形态）、§3.1 走查脚本按新形态重写、§3.3 期望**反转**
并注明旧读数保留在 §五 作历史证据、新增 §七 复验口径。
「旧文档的实测读数不能因形态变更而篡改，只能标注」这条口径可复用。

关联：[[project-emit-residual-round2-20261130]]、[[pitfall-guard-expectation-drift-latent-red]]、
[[pitfall-alias-map-serves-two-consumers]]、[[reference-mp-last-overwrite-and-count-sql-semantics]]、
[[reference-worktree-cleanup-recipe]]
