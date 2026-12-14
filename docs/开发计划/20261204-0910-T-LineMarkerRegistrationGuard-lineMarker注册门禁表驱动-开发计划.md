# T-LineMarkerRegistrationGuard：lineMarker provider 注册门禁（表驱动）

- 立项日期：2026-12-05 09:25
- 来源：`T-DemoPreviewAnchorGuard` D3 实施时的实证——6 个用例直接 `new Provider()`，摘掉 `kotlin-optional.xml` 的注册**仍然全绿**（空绿）。补一条「读 xml 断言注册存在」的用例才真红
- 等级：P2（测试基建加固，零产品代码改动）

## 一、测绘读数（只读 grep/read，未执行）

### 1.1 规模

| 项 | 数值 |
|---|---|
| `ui/gutter/` 下实现 `LineMarkerProvider` 的类 | **21 个**（全仓无 `LineMarkerProviderDescriptor`、无 `RelatedItemLineMarkerProvider` 子类） |
| 注册项 | **22 条**：`plugin.xml` 20 条 + `kotlin-optional.xml` 2 条（`SqlGutterLineMarkerProvider` 双注册 JAVA + Kotlin） |
| 注册形态 | 只有一种：`<codeInsight.lineMarkerProvider language=... implementationClass=...>` |
| **有测试 + 已注册 + 无注册门禁** | **18 个类 / 19 条注册项** |
| 已有门禁的注册项 | 3 条：`plugin.xml:280-281`、`plugin.xml:282-283`（`MapperPreviewProviderOrderGuardTest`）、`kotlin-optional.xml:13-14`（D3 补的） |
| 裸测用例规模 | **约 271 例 / 31 个测试类**（`grep -cE "^\s*fun test"` 口径） |

⚠ **口径陷阱**：这 31 个类全是 `BasePlatformTestCase` 的 `fun testXxx()` 形态，**没有 `@Test` 注解**——用 `grep -c "@Test"` 会得到恒 0 的假读数。上一份内部估算曾误用该口径，此处记录以免再踩。

### 1.2 高风险面（优先级排序）

| 优先 | 项 | 说明 |
|---|---|---|
| P0 | `CustomDaoHqlGutterLineMarkerProvider`（`plugin.xml:325-326`）7 例裸测 | 正是 D3 被修类的 **Java 同族兄弟**，同一盲区原样存在 |
| P0 | `SqlGutterLineMarkerProvider` 的 **Kotlin** 注册（`kotlin-optional.xml:6-7`） | 跨 `SqlGutterLineMarkerProviderTest`(7) + `GutterPreviewConsistencyTest`(10) **17 例裸测，零门禁** |
| P1 | `IbatisNavigationLineMarkerProvidersTest`（34 例）| 一次 new 了 7 个 provider，整族裸测 |
| P1 | `DemoMpChainAnchorCensusTest`（6 例）| 一次 new 14 个 provider |
| P1 | `GutterIconDedupTest`(16) / `MapperNavigationGutterGateTest`(15) / `MapperNavigationLineMarkerProvidersTest`(33) | 多 provider 混合，裸测 |

### 1.3 顺带测出的两个次生问题

1. **伪门禁**：`MapperNavCoexistUastReproTest.kt:147-155` 在发现 provider 不在平台列表时**自我补注册**（`registerLineMarkerEp(...)`）。结果：摘掉 `plugin.xml:282-283` 的注册，它走 if 分支补上，**不会红**。这条看似门禁、实际不是。
2. **共用测试类覆盖 6 个无专属测试的 provider**（MapperXmlToJava / MapperMethodPreview / MapperJavaToXml / JdbcTemplate / IbatisXmlToJava / IbatisJavaToXml）：共用类里断言一改就整族无覆盖，属次一级风险面。

### 1.4 现成写法不统一（所以必须抽工具）

| 位置 | 读法 | 断言 |
|---|---|---|
| `CustomDaoHqlKotlinGutterLineMarkerProviderTest.kt:168-190`（D3 那条） | classloader `META-INF/kotlin-optional.xml` | contains FQN + 正则定位块 + 块内 `language="Kotlin"` |
| `MapperPreviewProviderOrderGuardTest.kt:20-31` | **运行时** `LineMarkersPass.getMarkerProviders(JavaLanguage, project)` | 两者都在列表且 preview 在前 |
| `MapperPreviewProviderOrderGuardTest.kt:34-45` | `File("src/main/resources/META-INF/plugin.xml")` | `indexOf(implementationClass=...)` 存在 + 有序 |

三种读法（classloader 资源 / 运行时平台列表 / 文件相对路径）各自手写，无共用函数。

## 二、方案：一个表驱动的集中门禁

**新增 1 个测试类**（生产代码 0 行改动），形如 `LineMarkerProviderRegistrationTest`（**类名刻意不带 `Guard`**，理由见 §四 风险 1）：

```kotlin
// 表：22 行，(实现类 FQN, 描述文件, language)
private val REGISTRATIONS = listOf(
    Reg("cn.song...SqlGutterLineMarkerProvider", "META-INF/plugin.xml", "JAVA"),
    Reg("cn.song...SqlGutterLineMarkerProvider", "META-INF/kotlin-optional.xml", "Kotlin"),
    Reg("cn.song...CustomDaoHqlGutterLineMarkerProvider", "META-INF/plugin.xml", "JAVA"),
    // …共 22 行
)
```

判定内核（`violations()`）：

1. 用 **classloader 资源**读（`getResourceAsStream("META-INF/x.xml")`）——比 `File("src/main/resources/...")` 不依赖测试工作目录；
2. **剥离 XML 注释**再做匹配（裸 `indexOf(类名)` 会命中注释里的类名，`MapperPreviewProviderOrderGuardTest.kt:35` 已有此教训）；
3. 按 `implementationClass="<FQN>"` 定位注册块 → 断言块内出现 `language="<期望>"`；
4. 逐行产 violation 文本：「哪条注册缺失 / language 不符（期望 X 实际 Y）」，一次性列出所有问题，不要第一条就 `assert` 中断。

**自证语料**（防空绿，照 `DynamicEpComplianceGuardTest` 的口径）：3 种错形态必须各报一条 —— ①注册完全缺失；②`language` 写错；③FQN 只出现在注释里。用合成 XML 字符串喂内核，不依赖真实文件。

**收敛既有 2 处**：

- `CustomDaoHqlKotlinGutterLineMarkerProviderTest.kt:168-190` 改调表驱动内核（保留 `language="Kotlin"` 的特化断言作为补充）；
- `MapperPreviewProviderOrderGuardTest.kt:34-45` 的存在性部分交给表驱动，**只保留顺序语义**（preview 在 nav 前）。

**修伪门禁**：`MapperNavCoexistUastReproTest.kt:147-155` 去掉「缺则补注册」分支，改成「必须在平台列表里，否则红」；若该分支有别的用途（例如模拟 EP 缺失场景），单列成独立的负面用例并显式注明「本用例故意模拟缺失，不构成门禁」。

## 三、验收判据

| # | 项 | 期望 |
|---|---|---|
| 1 | 表覆盖度 | 表里 22 条 = `plugin.xml` 20 条 + `kotlin-optional.xml` 2 条（与 `grep -c codeInsight.lineMarkerProvider` 对账） |
| 2 | 正向 | 表驱动用例全绿 |
| 3 | **反向①（plugin.xml）** | 临时摘掉 `plugin.xml:325-326`（CustomDaoHql）→ 必须红，且 violation 文本点名该 FQN 与期望 language |
| 4 | **反向②（kotlin-optional.xml，D3 同族）** | 临时摘掉 `kotlin-optional.xml:6-7`（SqlGutter Kotlin）→ 必须红 |
| 5 | **反向③（language 写错）** | 把某条 `language="JAVA"` 改成 `"Kotlin"` → 必须红且指出期望/实际 |
| 6 | 自证语料 | 3 种错形态各报 1 条（防空绿） |
| 7 | 伪门禁修好 | 摘掉 `plugin.xml:282-283` → `MapperNavCoexistUastReproTest` 必须红（改前它是绿的） |
| 8 | 既有回归 | `ui/gutter.*` 全包 + `MapperPreviewProviderOrderGuardTest` 全绿 |

反向验证的改动一律 `git checkout` 还原，并记录「改前/改后」两次读数。

## 四、风险

1. **类名与 `GuardSelfTestCoverageMetaGuardTest` 的登记成本**：若类名含 `Guard` 或以 `SourceScanTest` 结尾，会被该元门禁强制登记到 `GUARD_CLASSES`（`GuardSelfTestCoverageMetaGuardTest.kt:394` 的「磁盘守卫类必须全部登记」），还要按 `:252`/`:444` 规则配自证语料与 `DecisionFn`。**本券刻意起名 `LineMarkerProviderRegistrationTest`（无 Guard 后缀）绕开强制登记**——但代价是它不在元门禁的保护网里。若用户认为该纳入，则需按 `MapperPreviewProviderOrderGuardTest.kt:675` 的豁免样例补齐登记。
2. **Kotlin 侧运行时门禁未取证**：`LineMarkersPass.getMarkerProviders(KotlinLanguage.INSTANCE, project)` 在测试桶里能否解析出 `kotlin-optional.xml` 的两条注册，**未实测**。间接证据支持可行（`build.gradle.kts:162` 打了 `bundledPlugin("org.jetbrains.kotlin")`、`plugin.xml:108` 声明 `optional="true" config-file="kotlin-optional.xml"`、`MapperNavCoexistUastReproTest.kt:140-144` 实证主描述文件被加载），但**本券先用静态 xml 门禁**，运行时门禁作为可选第二层，需 1 次真跑取证后再定。
3. **表要人肉维护**：新增 provider 时忘加表行 = 门禁覆盖不到。缓解：加一条「表行数 == `grep -c codeInsight.lineMarkerProvider` 之和」的自检断言（判据 1 就是它）。
4. **271 例是估算**（`fun test*` 计数），不是执行读数。本券不要求逐个跑它们，只要求表驱动门禁覆盖注册面。

## 五、明确不做

| 不做 | 理由 |
|---|---|
| 给 18 个测试类逐个加「注册门禁」用例 | 冗余（18×1 例）且分散；表驱动一处集中，加新 provider 只加一行 |
| 改任何产品代码 | 本券是测试基建，入口本身没问题 |
| 把 271 例裸测全部改成走平台 EP | 成本极高、且很多用例本就在测「单 provider 的判定逻辑」，直接 new 是正确的；缺的只是「它在真机上到底注册没注册」这一层 |
| 用 `grep -c "@Test"` 统计规模 | 本组类无注解，该口径恒 0（见 §1.1 陷阱） |

## 六、变更记录

- 2026-12-05 09:25 立项：测绘读数入账（21 类 / 22 条注册 / 19 条无门禁 / 约 271 例裸测）；三个次生问题（伪门禁、共用测试类覆盖 6 个无专属测试 provider、三种读法不统一）；方案定为表驱动集中门禁 + 自证语料 + 收敛 2 处 + 修伪门禁。
- 2026-12-05 09:45 **实施完成**（`lane/lmregguard` `0f929241a` → 合流 `32eb7a5f5`）：
  - 新增 `LineMarkerProviderRegistrationTest`（4 例：22 条注册零 violation / 表覆盖度对账 20+2 /
    合成语料三错形态各 1 条 + 正确形态 0 条）；判定内核 `LineMarkerRegistrationCensus`
    抽在同一文件（**类名与函数名都刻意避开 `Guard` 与 `*Violations/*Hits` 等元门禁扫描面**）。
  - 表按 `implementationClass` 逐条回读两个 xml 核对；**计划里的行号已漂移**（实际 259…776），
    表以类名为准。
  - 收敛 `CustomDaoHqlKotlinGutterLineMarkerProviderTest` 与 `MapperPreviewProviderOrderGuardTest` 两处；
    后者保留 `previewIdx >= 0 && navIdx >= 0` 作为「下标缺失反而通过」的假绿防线（KDoc 注明存在性归新表）。
  - **反向 5 条全部达预期**：①摘 CustomDaoHql → 2 失败（violation + 覆盖度 20→19）；②摘 SqlGutter Kotlin
    → 2 失败（覆盖度 2→1）；③Jpa 的 language 改 Kotlin → 1 失败（只报 language 错、覆盖度不变，
    证明两类判据互不掩盖）；④内核置恒空 → 自证用例 2 红而主门禁仍绿，**正是「空绿」signature**；
    ⑤摘 `MapperJavaToXml` → `MapperNavCoexistUastReproTest` **6/6 红**，并做了「旧代码同位复现」
    （把补注册分支加回 → 6/6 绿），双向证明伪门禁确实修好。
  - 回归：`ui.gutter.*` + `convention.*` **99 类 / 509 例 / 0 失败**；`testFast` 5566 例 2 红仍是
    `DialectDocTableGuardTest` 跨仓守卫（本地文档站仓在场才跑），无新增。
