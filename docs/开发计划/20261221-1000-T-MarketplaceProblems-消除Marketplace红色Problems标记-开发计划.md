# T-MarketplaceProblems · 消除 Marketplace 红色 Problems 标记 · 开发计划

- **立项**：2026-12-21 10:00（Asia/Shanghai）
- **来源**：用户反馈「这个版本有问题 为什么我们的ci没有检测出来」+ Marketplace 厂商后台 2026.12.21 版本页截图（8 个 IDE 版本全标红色 Problems）→「红色 Problems 标记 需要处理掉」
- **状态**：✅ 已实施（lane 分支 `lane/marketplace-problems-20261221`，提交 `1fb3b2b7f`，待用户点名合流）
- **涉及文件**：`src/main/kotlin/cn/song/mybatisplus/visualizer/update/IdePluginMarketplaceRoute.kt`、`src/test/kotlin/cn/song/mybatisplus/visualizer/update/IdePluginMarketplaceRouteTest.kt`、`buildSrc/src/main/kotlin/MarketVerdictChecker.kt`

## 一、问题与取证

### 1.1 现象

Marketplace 厂商后台 2026.12.21 版本页的 Compatibility verification：8 行全部红色 **Problems**，但每行 verdict 文字都是 `Compatible. …`。
对照 2026.12.18 版本页：显示的是黄色 **Warnings**（实测色值 rgb(243,192,51)）。

### 1.2 根因（verifier.json 对比，公开可读）

从 `plugins.jetbrains.com/files/33633/{updateId}/verification/IU-263.9005.84/1.411/verifier.json` 取两版对比（updateId：12.18=1238804，12.21=1239824）：

| 字段 | 2026.12.18 | 2026.12.21 |
|---|---:|---:|
| resultType | WARNINGS | **PROBLEMS** |
| compatibilityProblems | 0 | 0 |
| deprecatedApiUsages | 194 | 195 |
| experimentalApiUsages | 106 | 106 |
| overrideOnlyApiUsages | 5 | 5 |
| internalApiUsages | **0** | **2** |

唯一新增差异：**internalApiUsages 0→2**。

两处 internal usage 都来自 `IdePluginMarketplaceRoute.showPluginPage(Project)`：

1. `com.intellij.ide.plugins.PluginManagerConfigurable.showPluginConfigurable(Project, Collection)` 调用
2. `com.intellij.ide.plugins.PluginManagerConfigurable` 类引用

243 源码 `PluginManagerConfigurable.java:84`：类级 `@ApiStatus.Internal`（整个类都是 internal）。
引入提交：`37ec787a0`（T-UpdateMarketplaceViaIde L1/L2，随 2026.12.19-beta.2 发行，随后 2026.12.21 转正）。

### 1.3 为什么 CI 没拦住

- `verifyGate`（`buildSrc/.../mpv-verification.gradle.kts`）：`failureLevel` 已把 `INTERNAL_API_USAGES` 移出失败集（T-NightlyInternalApiExempt，20261213）→ verifier-cli 退出码 0。
- `verifyMarketplace` 的 `checkMarketplaceVerdicts`（`buildSrc/src/main/kotlin/MarketVerdictChecker.kt:61`）：判定只有一句 `if (verdictText.startsWith("Compatible")) return@forEach` → verdict 文本以 `Compatible` 开头即放行；`2 usages of internal API` 只是说明句，不改前缀 → 放行。
- 结论：两道门都按「Compatible」判，对 internal API usage 没有判据。

### 1.4 Marketplace 状态映射（实测）

- 12.18（WARNINGS）→ 黄色 **Warnings**
- 12.21（PROBLEMS）→ 红色 **Problems**
- 前端枚举：OK / WARNINGS / PROBLEMS / INVALID_PLUGIN / NON_DOWNLOADABLE / CRITICAL / UNABLE_TO_VERIFY

## 二、目标（验收口径）

1. 消除 2 处 internal API usage → verifier.json `internalApiUsages` = 0。
2. Marketplace resultType 从 PROBLEMS 回到 WARNINGS（红 Problems 消失，与 2026.12.18 一致）。
3. CI 增加 internal usage 守卫：`checkMarketplaceVerdicts` 在 verdict 文本出现 internal API usage 时判失败（Marketplace 会判 PROBLEMS）。
4. 不回归：T1 → T2 → 兜底链的既有语义（打开插件页）保持等价。
5. 定向单测 + `verifyGate` 复验（internal-api-usages.txt 为空）。

## 三、方案

### 方案 A（推荐）：T2 改走公开接口 `PluginManagerConfigurableService`

- 删除 `import com.intellij.ide.plugins.PluginManagerConfigurable` 与 `showPluginPage()` 里的调用。
- T2 入口改为 `PluginManagerConfigurableService.getInstance().showPluginConfigurableAndEnable(project, UpdateSource.PLUGIN_ID)`。
  - 该接口 243/253/263 均无 `@ApiStatus` 标注（T-UpdateMarketplaceViaIde 计划册 §3.4 已核；本次 verifier.json 的 internal 清单里也没有它）。
  - 语义：打开 Settings → Plugins，选中本插件并尝试启用；本插件本来已启用，无副作用。
  - 现代码里 `showPluginPageViaService` 已是 Service 兜底，改后 T2 与兜底合一，可简化兜底链。
- 若 Service 调用抛 `LinkageError` → 记日志（不再有第二入口）。

### 方案 B：`ShowSettingsUtil.showSettingsDialog(project, "Plugins")`

- 按 configurable 显示名定位，受本地化影响（中文 IDE 下名字不同）→ 脆弱，不推荐。

## 四、影响面与实现要点

1. `IdePluginMarketplaceRoute.kt`
   - 删 `PluginManagerConfigurable` import；`showPluginPage` 改调 `PluginManagerConfigurableService`。
   - `pluginPageOpener` / `serviceOpener` 两个 seam 的语义与测试要一起改（合并或保留其一）。
   - KDoc / 注释同步（T2 描述里的 `[PluginManagerConfigurable.showPluginConfigurable]` 等）。
2. `IdePluginMarketplaceRouteTest.kt`
   - `pluginPageLinkageErrorFallsBackToServiceEntry` 等用例按新结构适配；保持路由纯函数与兜底链断言。
3. `buildSrc/src/main/kotlin/MarketVerdictChecker.kt`
   - 在 `checkMarketplaceVerdicts` 里增加 internal usage 判据：正则 `(\d+) usages? of internal API` 命中且 N>0 → `failures += …`（verdict 文本在 internal=0 时不出现该句）。
4. 文档：`docs/变更记录.md` / `CHANGELOG.md` 按规范回填（如需要）。

## 五、风险与边界

- 只清 internal 后 resultType 回到 **WARNINGS**（黄色 Warnings），不是 OK（绿色 Success）。要到 OK 需清空 deprecated 195 + experimental 106 + override-only 5 + internal 2，另立大工程，不在本计划内。
- `showPluginConfigurableAndEnable` 与 `showPluginConfigurable` 的语义差异是「尝试启用」；本插件已启用，无实际差异。
- 253 的 `PluginManagerConfigurableService` 可用性：T-UpdateMarketplaceViaIde 计划册 §3.4 矩阵 243/262/263 已核（该接口四代都有）；本次 verifier.json（263）internal 清单也无它。

## 六、待办

- [x] 实施（方案 A，提交 `1fb3b2b7f`）
- [x] 定向单测 + `verifyGate` 复验（确认 internal-api-usages.txt 为空）
- [x] 回填实施记录（见 §七）

## 七、实施记录（2026-12-21）

lane 分支 `lane/marketplace-problems-20261221`（worktree `.worktrees/lane-marketplace-problems`），只本地提交，未 push / 未合流。

- `IdePluginMarketplaceRoute.kt`：删 `PluginManagerConfigurable` import；`showPluginPage` 改调 `PluginManagerConfigurableService.getInstance().showPluginConfigurableAndEnable(project, UpdateSource.PLUGIN_ID)`；T2 与 Service 兜底合一（只留一个打开插件页实现，`LinkageError` 只记日志）；删 `serviceOpener` seam（`pluginPageOpener` 保留）；KDoc / 红线清单同步。
- `IdePluginMarketplaceRouteTest.kt`：`pluginPageLinkageErrorFallsBackToServiceEntry` → `pluginPageLinkageErrorIsSwallowedWithoutSecondEntry`（断言不外抛、不重试第二入口）；`directTriggerSuccessDoesNotOpenPluginPage` 去掉 `serviceOpener` 引用。
- `buildSrc/.../MarketVerdictChecker.kt`：`checkMarketplaceVerdicts` 新增 internal usage 判据（正则 `(\d+)\s+usages?\s+of\s+internal\s+API`，N>0 即失败），位置在 `startsWith("Compatible")` 短路之前；失败文案与处理指引同步。

读数：

| 验证 | 结果 |
|---|---|
| `:compileKotlin :compileTestKotlin` | BUILD SUCCESSFUL |
| `:test --tests IdePluginMarketplaceRouteTest` | 7 用例，0 失败 / 0 跳过 |
| `verifyGate -PverifyOnly=true -PverifyIdes=243` | verdict `Compatible. 11 usages of scheduled for removal API and 58 usages of deprecated API. 108 usages of experimental API. 5 override-only API usage violations`；报告目录**无** `internal-api-usages.txt`（internal 0） |
| 判据正例（伪造 12.21 verdict 含 `2 usages of internal API`） | 判定失败：`IU-263.9005.84: verdict 含 2 处 internal API usage` |
| 判据负例（真实 243 gate 报告） | `verifyMarketplace 通过` |

未做：`testShards` 与三目标全量 `verifyGate`（按仓库令交 CI）；`update/update.json` 未动。
