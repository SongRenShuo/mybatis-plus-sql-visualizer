# T-ConsoleLogCaptureAbsorb · 集成分支验收记录（P0-P2 吸收平台 Log Capture 机制 + 跨版本兼容）

- **验收日期**：2026-12-28 14:40（Asia/Shanghai）
- **验收对象**：`integration/T-ConsoleLogCaptureAbsorb` @ `6b52ef354`（**未合 master**；代码 head `4561e6d49`，其后两笔为计划册回填与 CI 读数回填，纯文档）
- **相对 master（验收时点）**：ahead 10 / behind 0；内容面 **27 文件 +1999 / −30**（新增 10：生产 2 + 测试 8；修改 17）
- **验收性质**：**文档化集中验收（代码 + 定向单测 + gate CI 口径）**。本分支**未做 UI 真机验收**（见 §五，如实标注，不冒充已验）。
- **主要证据**：
  - 开发计划：`docs/开发计划/20261228-1220-T-ConsoleLogCaptureAbsorb-平台日志捕获机制吸收与跨版本兼容-开发计划.md`
  - 配对调研：`docs/调研报告/20261228-1150-IDEA2026.3控制台日志堆栈导航LogCapture能力与插件交集-调研报告.md`
  - 平台机制台账：`docs/架构设计/平台机制与版本兼容台账-说明文档.md`
  - gate CI：`52229568817`（2026-12-28，17 job success + 2 skipped）
  - 本地定向回归：25 类 192 例全绿（0 fail / 0 err / 0 skip）

---

## 一、结论速览

| 项 | 实现提交 | 判据（计划 §4 定义） | 证据 / 读数 | UI 真机 | 结论 |
|---|---|---|---|---|---|
| P0-1（E）Proxy 健壮性 | `6f2dd1beb` | 两个 InvocationHandler 的 Object 方法与 primitive 返回类型不再返回 null | `DebuggerProxyDefaultsTest` 6 例；反向 5 红 | ❌ 未做 | ✅ 代码/单测已验 |
| P0-2（A）装饰 console 解包 | `6f2dd1beb` | `unwrapConsoleDelegate` 只探方法名 `getDelegate`、防环、深度 4；`attachReplayGuard` 用解包后 console 取 `getEditor` 并有回落 | `ConsoleDelegateUnwrapTest` 8 例；反向 1 红 | ❌ 未做（V-9 待真机） | ✅ 代码/单测已验 |
| P0-3（D）重放守卫加固 | `6f2dd1beb` | stamp 变分支加最近 8 行文本指纹环（命中→Replay；未命中且越窗口起点→Reset；否则回落行 0 比对） | `ReplayGuardStampDriftTest` 5 例（已登记 `GUARD_CLASSES`）+ 既有 `ConsoleReplayGuardTest` 11 / `ReplayGuardLine0ReadTest` 7 / `ReplayGuardStormVerdictTest` 2 全绿；反向 3 红 | ❌ 未做 | ✅ 代码/单测已验 |
| P1-1（I）平台 Log Capture 诊断 | `f043df93f` | 只读 registry `debugger.navigation.from.console.to.sources`，缺键不抛异常、诊断文本不含 null | `PlatformLogCaptureDiagnosticTest` 9 例；反向 2 红 | ❌ 未做（243 基座只能验「不可读」分支） | ✅ 代码/单测已验 |
| P1-2（G）跳源码前缀否决 | `f043df93f` | `sourceFile` 落在 `java./javax./jdk./sun./com.sun.` 视为无效来源，主位置与候选帧均否决后回落 | `SourceJumpPrefixVetoTest` 8 例；反向 1 红 | ❌ 未做 | ✅ 代码/单测已验 |
| P2-C（C）occurrence 诊断（D-2 推荐：只诊断） | `f043df93f` | 有界重复行计数只进诊断文本，**不参与 Replay/Reset 判定** | `LineOccurrenceDiagnosticTest` 12 例（含源码扫描钉住不引用） | ❌ 未做 | ✅ 代码/单测已验 |
| P2-1（B）控制台日志行超链接（D-1 拍板：默认关） | `54151d830` | 默认关时 `applyFilter` 返回 null；开启后 MyBatis 日志行返回短范围链接且幂等；设置页 4 处 + 中英 bundle 成对 | `ConsoleLogHyperlinkTest` 8 例 + `ConsoleLogHyperlinkSettingsTest` 4 例；反向 1 红；`BundleParityGuardTest` / `BundlePlaceholderArityTest` 绿 | ❌ 未做（V-9/V-10 待真机） | ✅ 代码/单测已验 |

**决策落地**：D-1（做 B，默认关 + 文案告知接管 Ctrl+点击）与 D-2（C 不做主判据、只做诊断）按用户 2026-12-28 12:29「p2 的 c 按照你的推荐来」执行；D-3（253 取证）已于 12:24 闭环（`IU-253.33514.17` 解压至 `F:\tmp253\extracted`）；D-4/D-5 按推荐保留。

---

## 二、反向验证读数

| 项 | 反向改动 | 结果 |
|---|---|---|
| P0-1 | 两 handler 末尾改回裸 `null` | `DebuggerProxyDefaultsTest` **5 红**（hashCode/equals/primitive/挂起账本 NPE/toString） |
| P0-2 | `editorOf(target)` 挪回 `editorOf(console)` | `ConsoleDelegateUnwrapTest` **1 红**（取到装饰件诱饵 stamp） |
| P0-3 | 注掉指纹环判据整段 | `ReplayGuardStampDriftTest` **3 红**（中段行 expected Replay was Reset 等） |
| P1-1 | 摘 `runCatching` | 缺键环境 `MissingResourceException` 红 + 注入抛异常用例红（**2 红**） |
| P1-2 | 注掉 `!isJdkOnlySource(...)` | JDK 来源被解析成 `Precise(.../java/util/ArrayList.java)` 红（**1 红**） |
| P2-1 | 默认值 `false` 改 `true` | `ConsoleLogHyperlinkTest` **1 红**（出厂默认必须为关） |

还原后各 lane 复跑全绿，无残留。

---

## 三、本地与 CI 读数

### 3.1 本地定向回归（集成工作树，合流后）

- 命令：`gradlew.bat :compileKotlin :compileTestKotlin :test --tests ...`（25 个测试类，经 `dev-support/gradle-gate.ps1` + `parallel_tasks.py` 登记）
- 结果：**BUILD SUCCESSFUL 4m28s；25 suites / 192 tests / 0 failures / 0 errors / 0 skipped**
- 覆盖：8 个新增测试类 + 既有重放守卫/控制台桥/跳转/设置/i18n/元守卫/反射守卫/禁用 API 扫描等 17 个回归类

### 3.2 gate CI（GitHub Actions，`build-plugin.yml` `mode=gate`）

| 轮次 | run | 上下文 | 结果 |
|---|---|---|---|
| 集成分支 gate | `52229568817` | `integration/T-ConsoleLogCaptureAbsorb` @ `4561e6d49` | **success：17 job success + 2 skipped** |

- 绿项：`build`、`test (1..5)`、`test (fast)`、`agenttest`、`verify (243, 253, 263)`、`marketplace (243, 253, 263)`、`verifyplugin`、`gate`
- 跳过：`registry`、`publish`（gate 模式设计内）
- 其后 `6b52ef354` 与本验收文档提交均只改 `docs/`，不含 `src/`；代码 head 的 CI 结论仍为 `4561e6d49`

---

## 四、与 master 的差异面（验收时点读数）

- 提交 10 笔：`6f2dd1beb`（P0）、`64a8499d5`（P0 CHANGELOG）、`f043df93f`（P1+P2-C）、`3f8c99ff8`（P1 CHANGELOG）、`54151d830`（P2-1）、3 笔 merge（`c14338824`、`0611070e0`、`7db201fa2`）、`4561e6d49`（计划实施记录）、`6b52ef354`（CI 读数）
- 文件 27 个 +1999 / −30：
  - 生产新增 2：`log/ConsoleLogHyperlink.kt`、`log/LineOccurrenceCounter.kt`
  - 生产修改 13：`log/SqlLogConsoleBridge.kt`、`log/ConsoleReplayGuard.kt`、`log/EntryJumpResolver.kt`、`log/CaptureDiagnostics.kt`、`log/SqlConsoleBridgeFilterProvider.kt`、`log/SqlLogPanel.kt`、`log/agent/DebuggerSuspendTracker.kt`、`config/PluginSettings.kt`、`config/PluginSettingsPanel.kt`、`config/PluginSettingsPanelSections.kt`、`config/PluginSettingsFolderConfigurable.kt`、`messages/MpSqlVisualizerBundle.properties`、`messages/MpSqlVisualizerBundle_zh.properties`
  - 测试新增 8 + 修改 2：`DebuggerProxyDefaultsTest`、`ConsoleDelegateUnwrapTest`、`ReplayGuardStampDriftTest`、`PlatformLogCaptureDiagnosticTest`、`SourceJumpPrefixVetoTest`、`LineOccurrenceDiagnosticTest`、`ConsoleLogHyperlinkTest`、`ConsoleLogHyperlinkSettingsTest`；`GuardSelfTestCoverageMetaGuardTest`（登记 `ReplayGuardStampDriftTest`）、`PluginSettingsPersistenceTest`（复选框 55→56）
  - 文档：`CHANGELOG.md [Unreleased]` 5 条；开发计划 §8 实施记录；本验收文档
- 跨版本兼容：仅用 243→263 稳定的 `Filter.Result(int,int,HyperlinkInfo)` 与 `HyperlinkInfo.navigate`；未引用任何平台 internal 类/FQN 字面量；未使用 `setInvisibleLink`（261+）

---

## 五、未做 / 遗留（如实标注，不冒充已验收）

1. **UI 真机未验**（V-9/V-10/V-12）：Debug 会话下装饰 console 挂 filter 转发、`replayDropCount` 清屏重打不异常增长、超链接 Ctrl+点击命中本插件预览 vs 平台堆栈面板优先级、平台 Log Capture 侧栏与插件右侧工具窗互不争位 —— 无 263 沙盒，待真机走查。
2. **`getDelegate` 反射入口未登记 `PlatformSignatureCrossVersionTest`**：只探方法名且失败回落，风险低；建议后续补一条跨版本签名核验。
3. **`setInvisibleLink`（261+ 不可见链接档）未接入**：当前只产出可见短范围链接（默认关）。
4. **`Parameters:` / `<==` 行点击只给轻量提示**：不猜上一条语句，避免并发错配。
5. **P2-C 计数为近似读数**：有界表跨会话单调累计，rehighlight 重放会推高计数——已用源码扫描用例钉住不参与 Replay/Reset 判定。
6. **指纹环窗口 N=8 边界**：窗口外老行重放仍走行 0 判据（与改前一致）；更早的中段行 stamp 变重放仍可能判 Reset。
7. **`equals` 语义与计划文字小偏差**：计划写 `args[0] === args[1]`，实际 `equals(Object)` 实参数组只有 1 个元素，实现为 `self === args[0]`（KDoc 已写明）。
8. **重放守卫/`ConsoleReplayGuard` 全量 `testShards` 交 CI**：本地只跑定向 + 25 类回归；全量结论以 gate `52229568817` 为准。
9. **master 未合入**：按用户 2026-12-28 12:29「不要合并到主分支」保留集成分支；master 仍 `617bfe688`（领先 origin 1 未推）。

---

## 六、复核方法（可复跑）

- 定向单测（示例）：
  `./gradlew :test --tests "cn.song.mybatisplus.visualizer.log.DebuggerProxyDefaultsTest" --tests "cn.song.mybatisplus.visualizer.log.ConsoleDelegateUnwrapTest" --tests "cn.song.mybatisplus.visualizer.log.ReplayGuardStampDriftTest" --tests "cn.song.mybatisplus.visualizer.log.PlatformLogCaptureDiagnosticTest" --tests "cn.song.mybatisplus.visualizer.log.SourceJumpPrefixVetoTest" --tests "cn.song.mybatisplus.visualizer.log.LineOccurrenceDiagnosticTest" --tests "cn.song.mybatisplus.visualizer.log.ConsoleLogHyperlinkTest" --tests "cn.song.mybatisplus.visualizer.config.ConsoleLogHyperlinkSettingsTest"`
- 全量门禁：GitHub Actions `build-plugin.yml` `workflow_dispatch`（`mode=gate`、`branch=integration/T-ConsoleLogCaptureAbsorb`），对照 §三 job 清单；或 `python dev-support/ci-status.py run 52229568817`
- 差异复核：`git diff --stat master...integration/T-ConsoleLogCaptureAbsorb`；`git log --oneline master..integration/T-ConsoleLogCaptureAbsorb`
- 平台机制依据：`docs/架构设计/平台机制与版本兼容台账-说明文档.md` §2.1（243/253/261/262/263 逐版本取证）

---

## 七、关联文档

- 调研报告：`docs/调研报告/20261228-1150-IDEA2026.3控制台日志堆栈导航LogCapture能力与插件交集-调研报告.md`
- 开发计划：`docs/开发计划/20261228-1220-T-ConsoleLogCaptureAbsorb-平台日志捕获机制吸收与跨版本兼容-开发计划.md`
- 平台台账：`docs/架构设计/平台机制与版本兼容台账-说明文档.md`
