# 20261228-1524-T-CallSiteNavYieldExempt-调用处跳转图标被竞品让位门吞掉-开发计划

- **立项**：2026-12-28 15:20（UTC+8）用户报障——「在调用处也显示跳转图标（上一层）这个好像没效果，日常 IDEA 2026.3 开启设置后查看 `com.cyzc.platform.modules.service.impl.sys.GiftFundServiceImpl#statistics` 方法没有跳转图标」；15:24 要求「分析问题原因生成开发计划文件」。
- **状态**：🟢 已实施 · 已合 master（merge `3f299e270`，2026-12-28）
- **基线**：`master` @ `b6ae699b5`；用户机装的是 `v2026.12.28-beta.1`（含 FR-0063）；IDE = 2026.3（263）
- **结论一句话**：**不是 2026.3 兼容问题，也不是解析失败**——调用处跳转图标（`MapperCallSiteToXmlLineMarkerProvider`）抄了 Mapper 接口方法侧的「竞品共存让位门」，用户 IDE 里装着 MyBatisCodeHelperPro 且让位开关默认勾选 → 整趟早退零产出；同一行的**预览**图标不接让位门所以照常显示（截图第 34 行那枚绿 `<>` + 放大镜就是它）。

## 1. 问题现象与复现

- 用户设置页（工具 → SQL Visualizer → 界面与操作）两个开关均已勾选：
  - 「在调用处也显示预览图标（上一层）」→ `callSiteSqlPreviewEnabled = true`
  - 「在调用处也显示跳转图标（上一层）」→ `callSiteNavIconEnabled = true`
  - 「与同类 MyBatis 导航插件共存时让出 XML 与 Mapper 跳转图标」→ `mapperNavYieldToCodeHelper = true`（默认开）
- 设置页左侧插件设置树里**有 `MyBatisCodeHelperPro` 一项** → 该插件已安装且启用（其设置页由它自己注册）。
- 被查代码（`F:/code/Java/Gitee/other/cyxny/cyzc-platform-dev`，分支 `feature-20261112-1.33.1`）：
  - `GiftFundServiceImpl extends MPJBaseServiceImpl<GiftFundMapper, GiftFundEntity>`，方法体只有一行 `return baseMapper.statistics(params);`（第 34 行）。
  - `GiftFundMapper extends MPJBaseMapper<GiftFundEntity>`，声明 `Map<String, Object> statistics(@Param("p") Map<String, Object> params);`。
  - `cyzc-modules/src/main/resources/mapper/sys/GiftFundMapper.xml` 根 `<mapper namespace="com.cyzc.platform.modules.mapper.sys.GiftFundMapper">`，内含 `<select id="statistics" resultType="java.util.HashMap">`。
- 截图读数（第 34 行 gutter）：**有**预览图标（`sqlGutter.svg`：绿 `<>` + 淡紫放大镜），**没有**跳转图标（`mapperMethod.svg` 红头）；第 26 行绿圆是 Spring bean 图标、第 33 行是平台「重写方法」图标，均非本插件。

## 2. 根因分析（证据链）

### 2.1 门控逐条排除（`MapperCallSiteToXmlLineMarkerProvider.collectSlowLineMarkers`）

| # | 门 | 判定 | 依据 |
|---|---|---|---|
| 1 | `state.callSiteNavIconEnabled` | 过 | 截图已勾选；`PluginSettingsPanel.apply` 写回 + `isModified` + `reset` 三处均已接线（`PluginSettingsPanel.kt:1428/1634/1766`） |
| 2 | `state.showGutterIcon` | 过 | 同文件的预览图标能出 → 总闸开 |
| 3 | `GutterGroups.enabledFor(javaClass, state)` → `mapperXml` 组 | 过 | 预览 provider 同属 `mapperXml` 组（`GutterGroups.PROVIDER_GROUP`），它出了图标 |
| 4 | `DumbService.isDumb(project)` | 过 | 同上，预览 provider 同一判定、同一慢趟出了图标 → 非 dumb、索引就绪 |
| 5 | `MyBatisCompetitorGate.shouldYield(mapperNavYieldToCodeHelper, isPeerPluginActive())` | **不过（=让位）** | 开关 true（默认勾选，截图可见）；`isPeerPluginActive()` 探到 `com.ccnode.codegenerator` 前缀的 MyBatisCodeHelperPro 启用（设置树里出现它的专属设置页即证）→ `shouldYield(true, true) == true` → 整趟 `return` |

**五道门里第 5 道是预览/跳转两个 provider 唯一的差异门**：`MapperCallSitePreviewLineMarkerProvider`（预览）不读让位开关、不走 `MyBatisCompetitorGate`（类 KDoc 无让位章节），所以同一行预览照出、跳转不出——与截图完全吻合。

### 2.2 被排除的假设

| 假设 | 为什么排除 |
|---|---|
| `baseMapper` 是 `ServiceImpl<M,T>` 的泛型继承字段，`resolveMethod()` 解析不到 `GiftFundMapper.statistics` | 预览 provider 走**同一条** `call.resolveMethod()` + `owner.isInterface` + `MapperNavigationTargets.statementTagsFor(callee)` 链（`MapperCallSitePreviewLineMarkerProvider.markerFor` 与跳转版 `createMarker` 逐句同构）；预览图标出现 ⇒ 解析到 `GiftFundMapper` 接口方法且 `statementTagsFor` 命中 `<select id="statistics">` |
| XML 索引（`MapperNamespaceIndex`）查不到 `mapper/sys/GiftFundMapper.xml` | 同上，预览出现即索引命中 |
| 2026.3（263）`codeInsight.lineMarkerProvider` EP / 慢趟不生效 | 预览 provider 同为 `language="JAVA"` 的慢趟 `LineMarkerProvider`，它在 263 上出了图标 |
| 设置没落盘 / 漏挂 `isModified`/`apply`/`reset` | 三处接线均在库（FR-0063 验收文档 §三）；截图是重开设置页后的回填值 |
| 密度门（2000 候选） | 该门只在预览 provider 里，且 `GiftFundServiceImpl` 远不到 2000 个调用名 |

### 2.3 设计层根因

- 让位门的语义（`MyBatisCompetitorGate` KDoc、设置页 tip 文案）是「**竞品在同一位置也画跳转箭头**时本插件让位」；设置页 tip 明写范围是「**Mapper XML 语句行与 Mapper 接口方法行**」，不含调用处。
- 竞品反编译调研（`docs/调研报告/20261115-0202-MPJ跳转实现反编译调研-调研报告.md` §line 25-26）：MyBatisCodeHelperPro 的 line marker 只有两枚——XML `view.J`（`MybatisXmlLineMarkerProvider`）与 Java/Kotlin 接口 `view.A`（`MybatisJavaLineMarkerProvider`，UAST），**在 Service 调用行不画任何图标**。
- 所以调用处跳转 provider 复制 `MapperJavaToXmlLineMarkerProvider` 的让位门属于**超范围套用**，结果就是「让位空洞」：竞品不画 → 本插件也让位 → 这一格永远没图标。同一结论仓内已有先例：iBatis 三件 provider 的 KDoc 明写「竞品没有 iBatis 能力，不读 `mapperNavYieldToCodeHelper`、不走 `MyBatisCompetitorGate`——共用让位门只会把竞品根本不画的图标白白藏掉（典型用户 IDE 里就装着 CodeHelperPro，等于功能白做）」。
- 文档与实现也不一致：`docs/架构设计/02-核心流程详解.md` §2.4（line 190）描述 FR-0063 两个调用处 provider 时**未提让位门**；只有 provider KDoc 第 5 条写着「竞品让位门与 `MapperJavaToXmlLineMarkerProvider` 同口径」。
- 测试把错误行为钉成了预期：`MapperCallSiteToXmlLineMarkerProviderTest.test竞品让位开启_零图标` 断言「竞品在位 + 让位开 → 0 枚」。

## 3. 修复方案与取舍

### 方案 A（推荐）：调用处跳转图标退出竞品让位门

- `MapperCallSiteToXmlLineMarkerProvider.collectSlowLineMarkers`：删掉第 5 道门（`shouldYield` 早退），类 KDoc「门控（四道全开 + 竞品让位）」改为「四道门 + 竞品不让位（同 iBatis 族）」，写明依据（竞品只在 XML 语句行 / Mapper 接口方法行画箭头，调用行无图标冲突）。
- `plugin.xml` 该 provider 的注册注释同步一句「不走竞品让位门」。
- 测试（`MapperCallSiteToXmlLineMarkerProviderTest`）：
  - `test竞品让位开启_零图标` → 改为 `test竞品在位且让位开启_调用处仍产出`（`probe = { true }` + `mapperNavYieldToCodeHelper = true` 断言 1 枚）；
  - 保留 `test让位开关关闭_竞品在位仍产出`；
  - 反向探针：把 `shouldYield` 早退临时加回，应恰红这 1 例。
- 文档：`docs/架构设计/02-核心流程详解.md` §2.4 末尾补一句「调用处跳转图标不参与共存让位（竞品在调用行无图标，让位即空洞）」。
- 设置页文案不动：`settings.mapperNavYield.tip` 已经限定「Mapper XML 语句行与 Mapper 接口方法行」，改完实现正好与文案一致。

### 方案 B（不推荐）：保留让位门，改文案说「调用处也让位」

用户装了 CodeHelperPro 时该开关打开也永远看不到图标，等于功能不存在。

### 方案 C（不推荐）：按位置探测竞品是否真的画了图标

违反仓内既有纪律：gutter 面的让位判据取「对方插件在位且启用」，不做「对方是否真画了」的运行期推断（`MyBatisCompetitorGate` KDoc「与 XmlSynHiGate 的关系」）。

## 4. 即时缓解（用户可先自证根因）

在用户日常 IDEA 2026.3：设置 → 工具 → SQL Visualizer → 界面与操作 → **取消勾选「与同类 MyBatis 导航插件共存时让出 XML 与 Mapper 跳转图标」** → 确定/应用 → 回到 `GiftFundServiceImpl` 第 34 行。

- 预期：跳转图标（红头 `mapperMethod.svg`）出现在预览图标右侧（`Alignment.CENTER` 排在 `LEFT` 右边）。
- 若仍不出现 → 本假设被推翻，转 §7 的备选排查项。
- 代价：取消后 Mapper XML 语句行 / Mapper 接口方法行会同时保留本插件与 CodeHelperPro 两套箭头（这就是让位门原本要解决的重叠）。

## 5. 任务清单（预计 0.5~1h 编码 + 文档）

| 任务 | 内容 | 产出 |
|---|---|---|
| T1 | 删掉调用处跳转 provider 的 `shouldYield` 早退；KDoc / `plugin.xml` 注释改口径 | `MapperCallSiteToXmlLineMarkerProvider.kt`、`plugin.xml` |
| T2 | 改 1 例测试 + 加反向探针；跑 `MapperCallSiteToXmlLineMarkerProviderTest` + `MapperNavCoexistGateTest` + `GutterGroupsTest` 定向 | 测试读数 |
| T3 | 架构文档 §2.4 补一句不让位；本册状态回填；`docs/索引/开发计划.md` 状态回填 | 文档 |
| T4 | 真机验收（用户日常 IDEA 2026.3，CodeHelperPro 保持启用、让位开关保持勾选）：第 34 行出现跳转图标，点击落到 `GiftFundMapper.xml` 的 `<select id="statistics">` 的 `id` 文本 | 验收读数 |

## 6. 验收标准（可量化）

- A1：`MyBatisCompetitorGate.probe = { true }` + `mapperNavYieldToCodeHelper = true` 下，`MapperCallSiteToXmlLineMarkerProviderTest` 对 `userMapper.selectById()` 夹具产出恰 1 枚跳转图标；反向探针（加回早退）恰红 1 例。
- A2：XML 语句行 / Mapper 接口方法行的让位行为**不变**（`MapperNavigationLineMarkerProvidersTest` / `MapperNavCoexistGateTest` 零回归）。
- A3：真机（2026.3 + MyBatisCodeHelperPro 启用 + 让位开关勾选）`GiftFundServiceImpl#statistics` 第 34 行同时出现预览图标与跳转图标；点击跳转图标落点 = XML 语句 `id` 文本。
- A4：设置页 tip 文案与实际行为一致（「让出」只作用于 XML 语句行与 Mapper 接口方法行）。

## 7. 风险与未决

- **风险 R1**：若竞品未来版本在 Service 调用行也加了图标，本修复会让两枚箭头同格重叠；届时按同一模式加「按位置」白名单（目前三家登记竞品均无调用行 provider）。
- **备选排查项（仅当 §4 自证失败时启用）**：① `baseMapper.xxx()` 泛型继承字段的 `resolveMethod()` 实测（headless 夹具 `ServiceImpl<M,T>` + 子类 + 调用行）；② 2026.3 `MyBatisCompetitorGate.detectActive()` 反射链实测读数（`getPlugins()` 返回类型 / `isEnabled` 是否存在）；③ 2026.3 慢趟 provider 注册是否被平台裁剪。
- **未决**：是否顺便把调用处跳转图标也纳入「Mapper 接口方法行 + 调用行」的让位白名单开关（本轮不做，保持默认行为最小改动）。

## 8. 实施记录

- 2026-12-28 15:24 立项，只落计划，未改代码、未提交、未推送。
- 2026-12-28 15:40 **方案 A 实施完成**（车道工作树 `.worktrees/lane-callsite-nav-yield`，分支 `lane/callsite-nav-yield-exempt`，基线 `master` @ `d65707b0a`；未 push、未合 master、未打 tag、未动 `update/update.json`）：
  - T1 `1a5e43006`：`MapperCallSiteToXmlLineMarkerProvider` 删掉第 5 道门（`MyBatisCompetitorGate.shouldYield` 早退 + 局部变量 `yieldNavigation`），类 KDoc「门控」改「四道门 + 竞品不让位（同 iBatis 族）」并写明依据（竞品 line marker 只有 XML 语句行与 Mapper 接口方法行两枚，调用行无图标 → 让位即空洞）；其余四道门（`callSiteNavIconEnabled` 显式 true / `showGutterIcon` / `mapperXml` 组 / dumb）与方法头单次取 state 形态未动；`plugin.xml` 该 provider 注册注释同步一句「不走竞品共存让位门」。
  - T2 测试：`test竞品让位开启_零图标` → `test竞品在位且让位开启_调用处仍产出`（`MyBatisCompetitorGate.probe = { true }` + `mapperNavYieldToCodeHelper = true` 断言恰 1 枚）；保留 `test让位开关关闭_竞品在位仍产出`。
  - **定向读数**（`./gradlew :test --tests …`，6 类）：`MapperCallSiteToXmlLineMarkerProviderTest` 22 / `MapperNavCoexistGateTest` 7 / `GutterGroupsTest` 6 / `GutterProviderSingleLookupGuardTest` 4 / `LineMarkerProviderRegistrationTest` 5 / `GuardSelfTestCoverageMetaGuardTest` 8 = **52 例，failed=0 errors=0 skipped=0**（BUILD SUCCESSFUL，2m11s）。
  - **反向验证**：临时把 `shouldYield` 早退加回 → `MapperCallSiteToXmlLineMarkerProviderTest` **22 例 1 失败**，红的恰是 `test竞品在位且让位开启_调用处仍产出`（BUILD FAILED，34s）；还原后复跑该类 **22 例 0 失败**（BUILD SUCCESSFUL，33s）。
  - T3 文档：`docs/架构设计/02-核心流程详解.md` §2.4 调用处段落补「调用处跳转图标不参与共存让位（竞品在调用行无图标，让位即空洞）」；本册状态改「🟢 已实施（未合 master）」；`docs/索引/开发计划.md` 该行状态同步；`CHANGELOG.md` `[Unreleased]` 补一条（`1a5e43006`，`check-changelog-entry-length.py --strict` 超限 0 条）。
  - A2 无回归依据：`MapperNavCoexistGateTest` 7 例全绿、`MapperNavigationLineMarkerProvidersTest` 本轮未跑（XML 语句行 / Mapper 接口方法行让位门代码零改动）。
  - **未做（留待收口/用户）**：A3 真机 2026.3 复验（需用户日常 IDE + MyBatisCodeHelperPro 保持启用 + 让位开关勾选）；A4 设置页 tip 文案本就限定「Mapper XML 语句行与 Mapper 接口方法行」，无需改；合流 master 与 push 未执行（等用户点名）。
- 2026-12-28 15:42 **合流 master**：`--no-ff` merge `3f299e270`（lane 两笔 `1a5e43006` + `84f965f0f`）；lane 工作树 `.worktrees/lane-callsite-nav-yield` 与分支 `lane/callsite-nav-yield-exempt` 已清理；随后推送双端并盯 push-test CI。A3 真机 2026.3 复验仍留用户（CodeHelperPro 启用 + 让位开关勾选下第 34 行应出跳转图标）。
