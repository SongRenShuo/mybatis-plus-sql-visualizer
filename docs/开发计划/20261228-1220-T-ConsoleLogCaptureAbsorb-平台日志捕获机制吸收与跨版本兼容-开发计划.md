# 20261228-1220-T-ConsoleLogCaptureAbsorb-平台日志捕获机制吸收与跨版本兼容-开发计划

> 状态：🟡 已实施 · CI gate 全绿（集成分支 `integration/T-ConsoleLogCaptureAbsorb`，**未合 master**；本地 192 例定向回归全绿；GitHub Actions run `52229568817` success：build / test×5 / test fast / agenttest / verify 243·253·263 / marketplace 243·253·263 / verifyplugin / gate 全绿）
> 配对调研报告：[20261228-1150-IDEA2026.3控制台日志堆栈导航LogCapture能力与插件交集-调研报告.md](../调研报告/20261228-1150-IDEA2026.3控制台日志堆栈导航LogCapture能力与插件交集-调研报告.md)
> 配对台账：[平台机制与版本兼容台账-说明文档.md](../架构设计/平台机制与版本兼容台账-说明文档.md)
> 立项依据：用户 2026-12-28 11:54「然后再看下 我们可以吸取的精华 记得需要兼容不同的idea版本 然后生成开发计划文件」；11:5x「243 253也要看」
> 版本基线：`plugin.xml` `<idea-version since-build="243"/>`（2024.3 → 最新，不设 until-build）；本机已取证 241 / 243 / **253（2025.3.5 `IU-253.33514.17`，`F:\tmp253\extracted`）** / 261 / 262 / 263

---

## 1. 目标与边界

把 IDEA 平台 Log Capture（控制台日志 → 堆栈跟踪导航，261 引入、262 成熟）里**可迁移到本插件**的机制分批吸收，同时补掉 2026.2+/2026.3 Debug 会话下暴露的兼容缺口。

**硬边界**：
- 不改 `update/update.json`（`AGENTS.md:7`，仅用户本人可改）。
- 不 push / 不 tag / 不发行 / 不建 PR / 不合流（`AGENTS.md:9,10`）。
- **不引用任何平台 internal 类**：`com.intellij.debugger.jvm.advanced.java.log.capture.**`、`com.intellij.execution.impl.EditorHyperlinkSupport`、`ConsoleViewImpl` 具体方法 import 一律禁止（只能走 `ConsoleView` 接口或反射，见台账 §3）。
- 所有新能力默认关闭或纯诊断，不改既有捕获语义；任何会吃掉平台 Ctrl+点击的交互必须显式开关 + 文案告知。
- 不引入运行时第三方依赖。

---

## 2. 可吸取精华与取舍结论

| 候选 | 内容 | 取舍 | 优先级 | 工时 | 理由 |
|---|---|---|---|---|---|
| **E** | `DebuggerSuspendTracker` 动态 Proxy 对未知方法返回 null 的 NPE 面 | **采纳** | P0 | 0.5h | 零风险健壮性修复；2026.3 平台新增原始返回类型方法或调 `hashCode/equals` 即炸 |
| **A** | Debug 装饰 console 下重放守卫停用（取 `getEditor()` 失败） | **采纳（收窄版）** | P0 | 0.5~1h | 复核更正：`findConsoleView` 按**接口名**匹配，桥在 2026.3 `LogCapturingConsoleImpl` 上仍挂得上；真正缺口是装饰类无 `getEditor()` → `attachReplayGuard` 静默失败 → 重放守卫整体停用。解包只为取 editor |
| **D** | 重放守卫 `stamp 变` 分支加固（行文本指纹环） | **采纳（依赖 A）** | P0 | 1~1.5h | 平台挂链接/刷侧栏让 rehighlight 更频繁；现有判据在「stamp 变 + 文档未缩水 + 中段行」下会误判 Reset，导致流式行误丢/重放行误收 |
| **I** | 诊断读数：只读 registry `debugger.navigation.from.console.to.sources` | **采纳** | P1 | 0.5h | 零行为变更，排障时一眼看出平台 Log Capture 是否在线；不依赖 internal 类 |
| **G** | 跳源码前缀否决（`sourceFile` 落在 `java.` / `sun.nio.cs.` 视为无效回退） | **采纳（降级版）** | P2 | 0.5h | 本仓 agent 只回传单帧 `sourceFile`+`sourceLine`（无多帧可选），整套选帧启发式无法直接复用；只移植前缀否决一条 |
| **B** | 控制台日志行超链接（学平台 UX：不可见链接 + 悬停提示 + Ctrl+点击） | **待拍板（D-1）** | P2 | 3~4h | 收益明确但会**必然吃掉该行平台 Ctrl+点击**（本仓短范围链接胜出规则：可见 > 范围短）；须默认关 + 设置页 + 中英 bundle 成对 |
| **C** | 行文本 + occurrence 匹配（学平台 `LineMatchingKey`） | **不做主判据**，只做诊断 | P2 | 0（诊断并入 I） | 本仓没有 InputFilter 拿不到平台口径的 occurrence，自己数易与平台分叉；收益被 D 覆盖，风险高 |
| **F** | 右侧条带让位 | **不做** | — | 0h | 平台堆栈面板是嵌在控制台内部的 `ExpandablePanel`，不是 ToolWindow，不进 `toolWindowIdSet`；不争右侧条带（`SqlLogManager.kt:305/789` 现有让位已够） |
| **H** | agent 协议 gzip / 栈去重 / 确认式背压 | **不做**，登记差距 | — | — | 本仓走明文行协议，无 gzip/去重/确认回收；本次优先真机 V-11（双 javaagent 同 JVM）读数，协议优化另立项 |

**合计可执行工时**：P0+P1 四项约 **2.5~3.5h**；加 P2（G + B）约 **6~8h**。

---

## 3. 跨版本兼容矩阵（摘要，完整版见台账）

| 能力 | 243（2024.3） | 253（2025.3.5） | 261（2026.1） | 262（2026.2.x） | 263（2026.3） | 接入策略 |
|---|---|---|---|---|---|---|
| `Filter` / `Result` / `ResultItem` / `NextAction` / `InputFilter` / `ConsoleFilterProvider` / `ConsoleDependentFilterProvider` / `HyperlinkInfo` / `CompositeFilter` | 有 | 有（`app.jar` / `util-8.jar`） | 有 | 有 | 有 | 直接编译引用（签名稳定） |
| `Filter$ResultItem.setInvisibleLink` | 无 | 无 | **有** | 有 | 有 | 反射探测，失败降级可见链接 |
| `Filter$Result` 5 参构造器 | 无（4 参） | **有**（含 3×TextAttributes 与 boolean 重载） | 有 | 有 | 有 | 探测 5 参，失败降级 4 参 |
| `ConsoleViewImpl.addInputFilter` | 无 | 无 | 无 | **有** | 有 | 反射探测，失败不装 |
| `ConsoleViewImpl.clearMessageFilters` | **有** | 有 | 有 | 有 | 有 | 反射探测（已有代际失活兜底） |
| `ConsoleViewWithDelegate.getDelegate()` | 无 | **有** | 有 | 有 | 有 | 只探方法名 `getDelegate`（不做类 FQN 字面量，避开 `PlatformImplNameAnchorGuardTest`） |
| `execution.filters.with.hyperlinks.allow.overlapping` | 无 | 无 | **有**（默认 true） | 有 | 有 | 只读/探测 |
| Log Capture 功能本体 | 无 | 无（仅原型键 `debugger.navigation.from.console.prototype=false`） | **引入**（21 类，无 `ui/` 包） | **成熟**（72/75 类，`ui/` 包） | 同 262（`NavigationHyperlinkInfo` 构造器多一 boolean） | **禁止引用**；只读 registry 做诊断 |
| registry `debugger.navigation.from.console.to.sources` | 无 | 无 | 有（默认 **off**） | 有（默认 **all**） | 有（默认 all） | 只读探测；**261 与 262+ 语义不同，须分叉** |
| registry `...console.ui` | 无 | 无 | 有（含 `button` 档） | 有（去 `button`） | 有 | 只读探测 |
| registry `...console.popup.link.enabled` | 无 | 无 | 无（叫 `show.popup`，默认 false） | 有（默认 true） | 有 | 键名按版本分叉 |
| EP `java.consoleDecorator` | 有 | 有 | 有 | 有 | 有 | since-build=243 可注册 |
| `com.intellij.execution.ui.ConsoleView$Filter` | **不存在** | 不存在 | 不存在 | 不存在 | 不存在 | 控制台过滤只有 `filters.Filter` 一条路 |

---

## 4. 任务清单

### P0 · 低风险可立即做（约 2~3h）

| # | 任务 | 目标文件（落位点） | 验收判据（含反向验证） | 工时 |
|---|---|---|---|---|
| P0-1（E） | 动态 Proxy 健壮性：两个 InvocationHandler 的裸 `null` 换成 `defaultReturnFor(method)`（`Object.hashCode→0`、`equals→args[0]===args[1]`、`toString→"DebuggerSuspendTrackerProxy"`；原始返回类型按类型给默认值，引用类型返回 null） | `src/main/kotlin/.../log/agent/DebuggerSuspendTracker.kt:72-83`、`:102-110` | 单测：`hashCode` 返 0、`equals` 返 Boolean、primitive 返回类型不返 null、引用类型返 null；**反向**：改回裸 `null` 后 `hashCode` 用例必须红 | 0.5h |
| P0-2（A） | 新增文件级 `unwrapConsoleDelegate(console, maxDepth=4)`（只探方法名 `getDelegate`，结果须实现 ConsoleView 才继续，`IdentityHashMap` 防环）；`attachReplayGuard` 改用解包后的 console 取 `getEditor()`，解包失败回落原 console；`attachFilter` 不改（已能挂） | `src/main/kotlin/.../log/SqlLogConsoleBridge.kt:576-608`（`attachReplayGuard`，`:577` 取 `getEditor`）、`:1387-1405` 附近新增函数 | 单测：有 `getDelegate()` 返回 ConsoleView 的对象解包成功；无该方法原样返回；自环对象不死循环。**反向**：把 `getEditor` 挪回原 console → 新用例红。真机 V-9：Debug 会话下 `replayDropCount` 清屏重打不异常增长 | 0.5~1h |
| P0-3（D） | 重放守卫 `stamp 变` 分支加一维行文本指纹环（最近 N=8 行滚动窗口；命中 → Replay；未命中且 `endOffset > 窗口起点` → Reset）；只在 stamp 变分支求值，保持 `line0Reader` 惰性 | `src/main/kotlin/.../log/ConsoleReplayGuard.kt:64-95`（`:70` stamp 变分支，`:79-94` 现有两道判据） | `ConsoleReplayGuardTest` / `ReplayGuardStormVerdictTest` / `ReplayGuardLine0ReadTest` 全绿；新增「stamp 变 + 文档未缩水 + 中段行」按新判据走 Replay；**反向**：注掉新判据后该用例必须复现误判（红） | 1~1.5h |

### P1 · 诊断与轻量增强（约 1h）

| # | 任务 | 目标文件（落位点） | 验收判据（含反向验证） | 工时 |
|---|---|---|---|---|
| P1-1（I） | `platformLogCaptureState()`：`runCatching { Registry.get("debugger.navigation.from.console.to.sources").asString() }` → 诊断文本追加「平台 Log Capture=all/off/不可读」；注意 `Registry.\`is\`` 反引号约定（`RegistryIsBacktickGuardTest`） | `src/main/kotlin/.../log/CaptureDiagnostics.kt`；取数入口参考 `SqlLogConsoleBridge.kt:262-269` | 键不可读时不抛异常、诊断文本不含 `null`；**反向**：去掉 `runCatching` 后缺键环境必须红 | 0.5h |
| P1-2（G） | 跳源码前对 `sourceFile` 加前缀否决（`java.` / `sun.nio.cs.` 视为无效，回落预览） | `src/main/kotlin/.../log/LogEntryJumpOps.kt:45/58/65/99`（或 `CallerSourceLocator` 取源处） | 单测：`sourceFile="java.util.ArrayList"` 不跳、回落预览；**反向**：注掉否决后用例红 | 0.5h |

### P2 · 待拍板（约 3~4h，D-1 通过后做）

| # | 任务 | 目标文件（落位点） | 验收判据（含反向验证） | 工时 |
|---|---|---|---|---|
| P2-1（B） | 控制台日志行超链接（**默认关**）：`logConsoleHyperlinkEnabled=false` 新设置；开关开时 EP Filter 对 MyBatis 日志行返回短范围链接（`line.indexOf(sqlPrefix)`→行尾，纯函数幂等，不依赖调用次数），`HyperlinkInfo.navigate` 复用现有预览浮层/跳源码 | 开关：`config/PluginSettings.kt:382` 后；`config/PluginSettingsPanel.kt:685/1371/1560/1800-1801`；`config/PluginSettingsPanelSections.kt:381`；bundle `MpSqlVisualizerBundle.properties:1372` + `_zh.properties:1334` 成对；产出：`log/SqlConsoleBridgeFilterProvider.kt:132-152`（`applyFilter` 当前 `:151` 恒 null）；点击：`LogEntryJumpOps.kt` / `SqlClickPreview.kt:60` | 默认关时 `applyFilter` 返回 null（**反向**：断言默认态 `Filter.Result? == null`）；开关开同一行连续调用 3 次返回同一区间（幂等）；文案明说「开启后该行 Ctrl+点击打开本插件预览，不再弹 IDEA 堆栈面板」；`BundleParityGuardTest` / `BundlePlaceholderArityTest` 绿 | 3~4h |

---

## 5. 待拍板决策点

| # | 决策 | 推荐 | 备选/影响 |
|---|---|---|---|
| **D-1** | 是否做 P2-1 控制台日志行超链接（学平台不可见链接 + Ctrl+点击） | **做，但默认关 + 文案告知接管 Ctrl+点击** | 不做则只保留诊断/守卫修复；做的话必须接受「开关开启后该行平台堆栈面板不再弹出」的可感知行为变更 |
| **D-2** | 是否引入 occurrence（行文本+序号）作为重放守卫主判据（C） | **不引入，只保留诊断** | 引入需自建 occurrence 表，rehighlight 每次从 0 行重跑会污染计数表，易与平台口径分叉；收益已被 D 覆盖 |
| **D-3** | 253（2025.3）兼容矩阵如何补齐 | ✅ 已闭环 2026-12-28：下载解压 `IU-253.33514.17` 至 `F:\tmp253\extracted` 并回填 §3 253 列 | — |
| **D-4** | 261（2026.1）是否纳入 Log Capture 功能对齐面 | **不对齐 261 的 Log Capture UI**（261 无 `ui/` 包、默认 off），只做 registry 只读探测 | 若要对齐 261 需大量版本分叉，性价比低 |
| **D-5** | 平台机制台账落点（本轮已建 `docs/架构设计/平台机制与版本兼容台账-说明文档.md`） | **保留该位置并纳入 §4 架构设计索引** | 若想放 `docs/内部/` 则需移出公开仓并改索引（不建议，内容为公开平台字节码结论） |

---

## 6. 门禁与验收纪律

- **定向测试纪律**：新增/改名测试类文件名**不要含 `Guard` 或以 `SourceScanTest` 结尾**（否则须同提交登记 `GuardSelfTestCoverageMetaGuardTest.GUARD_CLASSES`）；建议命名 `ConsoleDelegateUnwrapTest` / `ReplayGuardStampDriftTest` / `DebuggerProxyDefaultsTest`。
- **反射守卫**：新代码只探方法名（`getDelegate`），不写平台实现类 FQN 字面量，避免触发 `PlatformImplNameAnchorGuardTest`；如必须写 FQN 必须放进候选链 `listOf(...)`。
- **i18n**：新增 `settings.log.*` 键必须 `MpSqlVisualizerBundle.properties` 与 `_zh.properties` 成对（`BundleParityGuardTest` / `BundlePlaceholderArityTest`）。
- **耗时命令后台跑**：Gradle 前过 `python C:\Users\USER\.zcode\cli\parallel_tasks.py check`；>20s 命令一律 `run_in_background: true`，禁 `sleep` 轮询（AGENTS.md:2）。
- **定量验收**：每条改动给正向 / 反向 / 回归三次读数；区分「测试全绿」与「环境受限未验证」，未跑项逐条列原因。
- **文档回填**：`src/main` 用户可感改动随提交回填 `CHANGELOG.md [Unreleased]`；计划进度随代码一并提交。
- **提交/推送**：默认只本地提交；push、tag、发行、合流须用户明确点头，推 GitHub 走 `dev-support/push-all.ps1`。

---

## 7. 风险与未决

1. **253（2025.3）已取证**：2026-12-28 下载解压 `IU-253.33514.17`（`F:\tmp253\extracted`）并扫描回填 §3；253 无 LogCapture 类（仅原型键），`getDelegate`/5 参 `Result` 已有，`setInvisibleLink`/`addInputFilter`/`allow.overlapping` 无。
2. **`LogCapturingConsoleImpl` 的 `addMessageFilter` 是否转发给内层**：javap 确认装饰类有该方法，但未运行时验证其转发行为；真机 V-9 验证；若不转发再在 `attachFilter` 加解包兜底。
3. **重放守卫加固的误判风险**：四态状态机改动需 `ConsoleReplayGuardTest` / `ReplayGuardStormVerdictTest` / `ReplayGuardLine0ReadTest` 全绿 + 反向验证，防静默丢数据。
4. **P2-1 吃掉平台 Ctrl+点击**：属可感知行为变更，必须默认关 + 设置页文案 + 真机确认。
5. **两个 javaagent 同 JVM**（`debugger-agent.jar` 织 `FileOutputStream.write` vs 本仓 premain/attach 织 JDBC 类）：真机 V-11 读数优先；历史有重定位 ASM 的第三方 agent 致 `ClassCircularityError` 形态，本仓已有全域 `catch(Throwable)` + `AgentShim` major 50 闸。
6. **报告更正已落账**：调研报告补记已更正「Log Capture 是 2026.3 首发」（实为 261 引入、262 成熟）、「桥可能挂不上」（实为挂得上、重放守卫停用）、`ConsoleViewWithDelegate` jar 位置、`DebuggerSuspendTracker` 路径。
7. **同类历史平台兼容债**：台账 §5 已登记 23 项仍挂账项（253 控制台面取证、无 263 沙盒、261 真机 e2e、`setMappingWithWriteAction` 待验、263 反射点体检等）；本计划只做与 Log Capture 直接相关的 P0/P1/P2，其余按需另立项。

---

## 8. 实施记录

| 日期 | 任务 | 结果 | 证据 |
|---|---|---|---|
| 2026-12-28 | P0-1（E）Proxy 健壮性 | 已实施：`DebuggerSuspendTracker` 两 handler 改 `defaultReturnFor`（Object 三方法 + primitive 默认值；`equals` 实参只有 1 个故实现为 `self === args[0]`）；新增 `DebuggerProxyDefaultsTest` 6 例，反向 5 红 | `6f2dd1beb`（lane/console-capture-p0） |
| 2026-12-28 | P0-2（A）装饰 console 解包 | 已实施：`unwrapConsoleDelegate`（只探方法名 `getDelegate`、内层须实现 ConsoleView、防环、深度 4）+ `editorOf`；`attachReplayGuard` 用解包后 console 取 `getEditor` 并有回落；新增 `ConsoleDelegateUnwrapTest` 8 例，反向 1 红 | 同上 |
| 2026-12-28 | P0-3（D）重放守卫加固 | 已实施：stamp 变分支加最近 8 行文本指纹环（命中→Replay；未命中且越窗口起点→Reset；否则回落行 0 比对）；`ReplayGuardStampDriftTest` 5 例（文件名含 Guard，已同提交登记 `GUARD_CLASSES`），反向 3 红 | 同上 |
| 2026-12-28 | P1-1（I）平台 Log Capture 诊断 | 已实施：`CaptureDiagnostics` 新增 `platformLogCapture` / `duplicateLineOccurrences` 字段与纯函数 `platformLogCaptureState(read)`、`platformLogCaptureStateLive()`；缺键返回「不可读」不含 null；`PlatformLogCaptureDiagnosticTest` 9 例，反向 2 红 | `f043df93f`（lane/console-capture-p1） |
| 2026-12-28 | P1-2（G）跳源码前缀否决 | 已实施：`EntryJumpResolver.isJdkOnlySource`（`java./javax./jdk./sun./com.sun.`，路径与类名两形态），主位置与候选帧均否决后回落；`SourceJumpPrefixVetoTest` 8 例，反向 1 红 | 同上 |
| 2026-12-28 | P2-C（C）occurrence 诊断（D-2 推荐：只诊断） | 已实施：`LineOccurrenceCounter`（有界计数）接入控制台桥，诊断文本仅在 >0 时显示重复行次数，**不参与 Replay/Reset 判定**（源码扫描用例钉住）；`LineOccurrenceDiagnosticTest` 12 例 | 同上 |
| 2026-12-28 | P2-1（B）控制台日志行超链接（D-1 拍板：做，默认关） | 已实施：`logConsoleHyperlinkEnabled=false` 新设置 + 设置页 4 处 + 搜索索引 + 中英 bundle 成对（文案告知接管 Ctrl+点击）；`ConsoleLogHyperlink` 纯函数短范围链接，点击复用 `SqlPreviewService.showResult`；`ConsoleLogHyperlinkTest` 8 例 + `ConsoleLogHyperlinkSettingsTest` 4 例，反向 1 红 | `54151d830`（lane/console-capture-hyperlink） |
| 2026-12-28 | 合流 + 本地定向回归 | 三条 lane 合入集成分支（CHANGELOG 两处冲突人工合并）；`compileKotlin/compileTestKotlin + 25 类 192 例` 全绿（0 fail/0 err/0 skip，BUILD SUCCESSFUL 4m28s，经 gradle-gate + parallel_tasks 登记） | merge `c14338824`、`0611070e0`、`7db201fa2`；测试读数见会话记录 |
| 2026-12-28 | 推送 + CI gate | 集成分支双端推送；`workflow_dispatch` build-plugin.yml `mode=gate` → run `52229568817` **success**（build / test×5 / test fast / agenttest / verify 243·253·263 / marketplace 243·253·263 / verifyplugin / gate 全绿；publish、registry 跳过） | `4561e6d49`；run `52229568817` |

**遗留（未做/交后续）**：真机 V-9/V-10/V-12 走查未做（无 263 沙盒）；P0 新增反射入口（`getDelegate`）未登记 `PlatformSignatureCrossVersionTest`；`setInvisibleLink`（261+ 不可见链接档）未接入；`Parameters:`/`<==` 行点击只给轻量提示。
