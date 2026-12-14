# T-PreviewWarnBannerSummary：多行警示在单行横幅上的摘要化 + 分行 tooltip

- 立项日期：2026-12-04 16:20
- 来源：`T-EmbeddedShellParentUnresolved` 验收时实测 `PreviewResult.warning` 为**多行字符串**（4 行），非 GUI 探针读数 `WARNING_HAS_NEWLINE = true`
- 关联：`docs/验收文档/20261204-0910-T-EmbeddedShellParentUnresolved-空壳嵌入父链断链-验收文档.md` §2.5
- 等级：P2（可读性/信息密度问题，不影响 SQL 产物正确性）

## 一、现状测绘（先说清楚「已经有什么」，避免重复造）

| 面 | 现状 | 代码位置 |
|---|---|---|
| 警示可见载体 | `DegradationBanner`，**单行 `JBLabel`**，超宽由 Swing 尾部裁切 | `DegradationBanner.kt:126 show(kind, message, tooltip)` |
| 悬停 | `label.toolTipText = tooltip`（**纯文本**，Swing 不解析 `\n`） | 同上 `:140` |
| 单击横幅 | `onDetailsRequested` → `WarningDetailDialog`（`JBTextArea` + `lineWrap = true`，可滚动/全选/复制） | `WarningDetailDialog.kt:68` |
| 复制按钮 | 「复制错误信息」复制同一份 `currentWarning` | `SqlPreviewPanelResultView.kt:944` |
| meta 行 | **已不拼警告正文**（T-PreviewInfoLayout D-2），`warningLine` 只进 tooltip | 同上 `:914-919` |
| 合并入口 | `mergePreviewWarnings(initial, current)` → `；` 连接 + 去重，**不处理内部换行** | 同上 `:726` |

**结论：交互入口（悬停 + 单击弹框 + 复制）已经齐全，缺的只有「多行文本喂给单行控件」这一层适配。** 因此本券**不新增任何交互控件**。

## 二、问题（可复现）

同一次预览的 4 条警示被 `\n` 连成一串：

```
嵌入字段 WmsInventory.moveTool（类型 …WmsMoveTool）展平失败：父类 AbstractWmsMoveTool 不可解析…
嵌入字段 WmsInventory.qty（类型 …WmsInventoryQty）展平失败：父类 AbstractWmsInventoryQty 不可解析…
列名存疑: inv.moveTool.boxNo → box_no —— 嵌入列元数据缺失…
列名存疑: inv.qty.baseQty → base_qty —— …
```

`label.text` 拿到这串后：`\n` 在 Swing 里**不换行**，4 条连成一条超长串，尾部被裁 → 用户看到的是半句「嵌入字段 … 展平失败：父类 AbstractWmsMoveTool 不可解」，**既不知道有几条，也不知道后面还有「列名存疑」**。tooltip 同理（纯文本），悬停仍是一整串。

## 三、方案（推荐路径，最小改动）

### 3.1 新增两个纯函数（可单测，不碰 UI）

放在 `SqlPreviewPanelResultView.kt` 顶层（与 `mergePreviewWarnings` 同文件同层）：

```kotlin
/** 警示文本 → 分行清单：按 \n 与全角「；」切分，trim 后过滤空项。 */
internal fun warningLines(text: String?): List<String>

/**
 * 横幅可见文本：单行控件放不下多行。
 * 1 条 → 原样返回（既有产物逐字不变）；≥2 条 → 首条 + 「（共 N 条，点击查看全部）」。
 */
internal fun warningBannerSummary(text: String?): String?

/** 悬停提示：Swing tooltip 支持 HTML，用 <br> 分行；必须转义 < & >。 */
internal fun warningTooltipHtml(text: String?): String?
```

**三条硬约束**：

1. **单条时逐字不变** —— 这是「既有产物不变」的底线，避免所有只出 1 条警示的场景（绝大多数）视觉发生变化；
2. **HTML 必须转义** —— 警示文本里会出现 SQL 片段（`<`）、泛型（`<T>`）、`&`，不转义会被 Swing 的 HTML 渲染吞掉或错乱；
3. **文案走 `MpSqlVisualizerBundle`** —— 「共 N 条，点击查看全部」不许硬编码中文（仓库有 `messages/*.properties` 多语言，新 key 至少补默认 bundle）。

### 3.2 改调用点（`updateMeta`，一处）

```kotlin
val bannerText = ... // 既有模板 panel.banner.renderFailed / renderNote
degradationBanner.show(
    DegradationBanner.Kind.RENDER_WARNING,
    warningBannerSummary(bannerText),      // 可见：首条 + 计数
    warningTooltipHtml(bannerText),        // 悬停：分行
)
```

`WarningDetailDialog` 与复制按钮**不动**（它们已经正确处理多行）。

### 3.3 明确不做

| 不做 | 理由 |
|---|---|
| 加双击 | 横幅已挂手型指针，单击即够；双击是树/表格惯例，横幅上反直觉 |
| 横幅改成多行自适应高度 | 面板高度有限，4 条会吃掉半屏 SQL 区；且 `DegradationBanner` 是单 label 设计，改造成本高 |
| 在数据层把 `PreviewResult.warning` 折成 `；` | 多行是分层信息（降级原因 / 列名存疑 / …），压平后不可再分；`mergePreviewWarnings` 的单测 `initial containing newline keeps it verbatim as of today` 已把这个现状钉住 |
| 把 `mergePreviewWarnings` 改成拆分返回 List | 会影响 `currentWarning` 的消费面（复制/弹框/tooltip 三处都读 String），收益不抵风险 |

## 四、验收判据

### 4.1 纯函数（机器可验）

| # | 输入 | 期望 |
|---|---|---|
| 1 | `null` / `""` / `"   "` | `null`（不产生空横幅） |
| 2 | 单行 `"预览未完整还原：缺少 FROM 片段"` | **逐字原样**（不追加计数） |
| 3 | 4 行 | 首条 + 「（共 4 条，点击查看全部）」 |
| 4 | 单行内含全角 `；` | **不切分**（`；` 是中文散文标点，不是条目分隔）；只有 `\n` 算条目分隔 |
| 5 | 含 `<` `&` `>` | HTML 版逐字转义为 `&lt;` `&amp;` `&gt;`；纯文本版不受影响 |
| 6 | 尾部/中间有空行 | 空行被过滤，计数不含空项 |

### 4.2 反向验证（仓库纪律）

- 把 `warningBannerSummary` 改成直接 `return text` → 用例 3/4 必须红；
- 去掉 HTML 转义 → 用例 5 必须红；
- 还原后复跑必须全绿。

### 4.3 真机（用户走查，沙盒已起）

用 `code-naming-embedded-demo` 按验收文档 B1/B2/B4 造出「父类不可解析」形态，触发预览：

| 观察点 | 期望 |
|---|---|
| 横幅可见文本 | 以第一条降级开头，结尾是「（共 4 条，点击查看全部）」，**不再被裁成半句** |
| 悬停横幅 | 4 条**分行**显示，每条完整 |
| 单击横幅 | 弹框显示全文，可滚动可复制（与现在一致） |
| 单条警示场景（如只缺 FROM 片段） | 与改动前**逐字一致**（无计数后缀） |

## 五、实施方式

- 在独立 worktree `.worktrees/t-warnbanner` + 分支 `lane/warnbanner` 上做（主仓正被 `runIde` 沙盒占用，避免 gradle 项目锁互等）；
- 不合并、不推送；完成后由主控复核读数再定合流。

## 六、风险

1. **HTML tooltip 的样式**：Swing HTML tooltip 会用自己的字体/边距，长文本可能仍然很宽 —— 需要真机确认；必要时给 `<html><body style='width: 420px'>` 限宽。
2. **`<br>` 与原文里的 `\n` 重复**：切分后逐条拼接，不要再保留原换行。
3. **多语言**：新 key 至少要补 `messages/MpSqlVisualizerBundle.properties`，其余语言缺 key 会回落默认（既有机制），不阻塞。

## 七、变更记录

- 2026-12-04 16:20 立项：现状测绘完成（交互已齐、只缺多行适配）；方案定为「摘要 + HTML tooltip」，明确四条不做。
- 2026-12-04 16:45 **判据 4 修正**（实施中实测反馈）：原写「`；` 与 `\n` 同权」，实跑后踩到
  `WarningVisibilityTest` 的既有用例——一句含全角 `；` 的散文警示被切成 2 条、横幅显示「共 2 条」，
  即「按 `；` 切等于猜，猜错会让用户看到一条并不存在的第 2 条」。故改为**只按 `\n` 切**：
  `mergePreviewWarnings` 的「；」多来源合并场景退化为「1 条不摘要」，等于改动前行为，不会更差。
- 2026-12-04 16:47 实施完成（worktree `.worktrees/t-warnbanner` / 分支 `lane/warnbanner`，
  提交 `cdccd5167`）：三函数 + 一处调用点 + 中英 bundle key + 6 例纯函数测试；顺带把
  `WarningVisibilityTest.testBannerTooltipCarriesFullWarning` 的断言按新契约更新（tooltip 改 HTML
  分行 + 可见面改摘要）。
  - 读数：`BannerSummaryTest 6` + `WarningsTest 7` + `WarningVisibilityTest 4` + `DegradationBannerTest 5`
    = **22 / 0 / 0 / 0**。
  - 反向：`warningBannerSummary → = text` 红 4/6（命中用例 3、4）；`escapeWarningHtml → = text` 红 1/6
    （命中用例 5）；还原后回 22/0。
  - 未合并、未推送；worktree 保留待真机走查。
