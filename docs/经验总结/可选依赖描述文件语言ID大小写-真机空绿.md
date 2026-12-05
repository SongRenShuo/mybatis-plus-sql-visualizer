# 可选依赖描述文件语言 ID 大小写：一次真机零图标与两道门禁空绿的复盘（2026-12-05）

- 关联：`docs/开发计划/20261205-1235-T-KotlinLineMarkerLanguageId-可选描述文件language大小写致真机零图标-开发计划.md`；`docs/LESSONS.md` L143
- 版本：`2026.12.5-beta.1`（真机 IDEA 2026.3）
- 一句话结论：**可选描述文件里的 `language` 必须与宿主插件自身注册口径逐字符一致**；Kotlin 是小写 `kotlin`，写成 `Kotlin` 不是「等价写法」，而是注册不存在。

## 一、根因

`src/main/resources/META-INF/kotlin-optional.xml` 两条 `codeInsight.lineMarkerProvider` 写成 `language="Kotlin"`（大写 K）。Kotlin 插件自己的 `META-INF/plugin.xml` 注册同类扩展点一律是小写 `kotlin`，平台语言 ID 大小写敏感，因此两条注册在真机上从未匹配成功。描述文件本身被正常加载（`plugin.xml` 的 `optional="true" config-file="kotlin-optional.xml"` 生效、jar 内文件与 provider class 都在），所以症状极具迷惑性：**文件在、类在、加载了，就是没有任何 Kotlin 图标**。

## 二、证据（真机对照）

| 侧 | 观察 | 判定 |
|---|---|---|
| Java | `WmsQueryService.java:20` gutter 有紫色预览图标 | `plugin.xml` 的 `language="JAVA"` 正常 |
| Kotlin | `CustomDaoHqlPreviewFixture.kt:29/35`、逐字复刻的 `DaoQueryProbe.kt:3` 全部零图标 | 两条 `Kotlin` 注册未被平台回调 |
| 日志 | `beforePluginLoaded … version=2026.12.5-beta.1`，`kotlin-optional.xml` 在 `<depends>` | 排除「可选描述文件没加载」 |
| 产物 | 插件 jar 内 provider class 与 `kotlin-optional.xml` 均在 | 排除「漏打包」 |

## 三、两道门为什么是空绿

1. **判定逻辑裸测**：定向测试直接 `new Provider()` 调 `getLineMarkerInfo`，完全绕过平台扩展点。T-LineMarkerRegistrationGuard 立项时做过反向验证：把 `kotlin-optional.xml` 的注册整段删掉，6 个用例仍全绿。这类测试只证明「逻辑对」，不证明「真机有入口」。
2. **注册门禁自对账**：为补 ① 而加的注册门，把期望值也写成了字面量 `"Kotlin"`——`LineMarkerProviderRegistrationTest` 的表里两行、`CustomDaoHqlKotlinGutterLineMarkerProviderTest` 的特化断言都是。错误的 xml 与错误的期望值恰好一致，门禁绿灯。**不是没有门禁，是门禁拿自己的错当标准。**

## 四、修法

- `kotlin-optional.xml` 两处改为 `language="kotlin"`；provider 实现、`plugin.xml` 的 20 条 JAVA/XML 注册一律不动。
- 门禁里的期望值同步为小写 `kotlin`；合成反例 `wrongLanguage` 里的大写 `Kotlin` 保留（语义是「大写 Kotlin 出现在期望 JAVA 的位置必须判红」）。
- 新增可证伪反向判据：复用 `LineMarkerRegistrationCensus.problems`，对**真实描述文件**同时断言「按 `kotlin` 核对零违规」与「按 `Kotlin` 核对恰报 1 条且文本给出实际/期望」。内核若被改成大小写不敏感，或 xml 退回大写，都会红。
- 反向验证：临时把两处改回大写 → 两个测试类必须红；还原 → 复绿。读数见下节与开发计划 §四。

## 五、防复发

| 规则 | 落点 |
|---|---|
| 注册类期望值不靠直觉抄，抄宿主插件自身注册口径（Kotlin 小写 `kotlin`） | L143 + 表头注释 |
| 每条「期望值」至少配一条「刻意写错必须判红」的反例，且反例与期望值不能同源 | `自证_真机语言ID必须小写kotlin_大写Kotlin写法必须判红` |
| 裸测与注册门禁分工固定：裸测管逻辑，门禁用真实描述文件管「是否被平台看见」 | 两个测试类各自职责注释 |
| 改注册描述文件后必做一次反向（写回旧值看红），不能只跑正向 | 开发计划 §四验收清单 |

## 六、读数

（以下为实跑读数，详见开发计划 §四；不凭推演写结论。）

- 正向：`BUILD SUCCESSFUL in 1m 13s`，两个测试类 **12 tests / 0 failures / 0 errors**（注册门 5 + Kotlin provider 7）。
- 反向（改回大写 `Kotlin`）：`BUILD FAILED in 50s`，**12 tests / 3 failed**；主门禁报两条 `language=Kotlin，期望 kotlin`，特化断言与新反向判据各红一例。
- 还原复绿：`BUILD SUCCESSFUL in 42s`，**12 tests / 0 failures / 0 errors**。
- tag 前源码判据三条：`check-change-notes --version 2026.12.5-beta.2 --self-test` PASS（正对照绿 + 9 条反向样本各恰红）；`check-changelog-entry-length --strict` 首轮 127 字红，压短后 **116 字 / 超限 0 条 PASS**；`check-lessons-ids` PASS（143 条 / 最大 L143 / 重号 0 / 跳号无）。版本号未改。

---

## 七、同族续篇：入口覆盖不全——beta.2 只修了 gutter，光标入口仍是 Java 定位器（2026-12-05）

- 关联：`docs/开发计划/20261205-1330-T-KotlinDaoHqlShortcut-光标入口补Kotlin自定义DAO-HQL支持-开发计划.md`；`docs/LESSONS.md` L144；版本 `2026.12.5-beta.2`
- 一句话结论：**同一能力的多个入口（gutter / 光标 / MCP）必须各自对齐语言与 PSI 承载；修好一个入口不等于全修。**

### 7.1 真机读数（缺口实证）

| 入口 | beta.2 真机表现 | PSI 承载 |
|---|---|---|
| gutter 图标 | `CustomDaoHqlPreviewFixture.kt:29/35` 紫色图标已正常 | `KtCallExpression`（`CustomDaoHqlKotlinLocator`，只在 `kotlin-optional.xml` 门控下加载） |
| 光标 / 右键 | 同一行 Alt+Shift+Ctrl+C 仍报「未在光标处找到可预览的 SQL 源」 | `ConvertToSqlAction.tryHqlFallback:407-428` 只调 Java 版 `CustomDaoHqlLocator.locate(PsiMethodCallExpression)` |

两格用不同的定位器，beta.2 只动了 gutter 那格的注册语言 ID，光标这格连 Kotlin PSI 都没看过——「Kotlin 自定义 DAO HQL 已修好」的说法只对了一半。

### 7.2 修法：守加载边界的纯文本兜底

主 `plugin.xml`（:606）无条件加载 `ConvertToSqlAction`，Java-only 环境也在；直接 import `CustomDaoHqlKotlinLocator` 或 `org.jetbrains.kotlin.psi.*` 会 `NoClassDefFoundError`。照 `KtWrapperDetector` 的安全模式新增 `psi/KtDaoHqlTextDetector`：扩展名门 `kt`/`kts` → 光标所在行及邻近 ±1 行源码文本 → 复用 `CustomDaoHqlLocator` 的名字/HQL 文本判据 → 最小 `CustomDaoHqlInfo`（`method=null`、`paramSource=NONE`）→ 既有 `previewCustomDaoHqlInfo` 渲染。gutter 的 PSI 版能力保持不动，两边共用同一套判据与渲染出口。

### 7.3 防复发

| 规则 | 落点 |
|---|---|
| 报障先列「入口 × 语言」覆盖表，逐格取证，禁止按能力名结案 | L144 + 开发计划 §一 |
| 无条件加载类只能引纯文本兜底；Kotlin PSI 只在可选描述文件门控下用 | 测试守卫「主 Action 零 Kotlin PSI / 零 Kotlin 专用 locator 引用」 |
| 每条入口都要有自己的正例、反例与接线守卫，不能用另一条入口的绿代替 | `ConvertToSqlActionKotlinDaoHqlTest` 6 例 |
| 反向验证必须让本入口正例红，不能只测共享内核 | 认领判据恒 false → 恰红 2 例（见下） |

### 7.4 读数

- 正向：`BUILD SUCCESSFUL in 2m 53s`，`ConvertToSqlActionKotlinDaoHqlTest` **6 tests / 0 failures / 0 errors**。
- 反向（光标侧认领判据加 `|| true` 恒 false）：`BUILD FAILED in 58s`，**6 tests / 2 failures**，两个 Kotlin 正例恰红、反例与守卫仍绿。
- 还原复绿 + gutter 回归：`BUILD SUCCESSFUL in 55s`，同轮 **18 tests / 0 failures / 0 errors**（定向 6 + gutter provider 7 + 注册门 5）。
- 版本号未改；tag / push / 发行物料均未动。

---

## 八、同族续篇：入口内还有「hover 认领 / click 分发」两阶段——beta.3 图标能出但点击静默（2026-12-05）

- 关联：`docs/开发计划/20261205-1455-T-KotlinGutterIconClick-图标点击navigate锚点形态与hover不一致-开发计划.md`；`docs/LESSONS.md` L145；版本 `2026.12.5-beta.3`
- 一句话结论：**LineMarker 的 hover 锚点与 click 锚点可能是不同 PSI 节点形态；navigate handler 必须形态归一，不能只接 hover leaf。**

### 8.1 真机读数（缺口实证）

| 阶段 | beta.3 真机表现 | 代码现场 |
|---|---|---|
| gutter hover | `DaoQueryProbe.kt:3` 紫色图标 + tooltip「SQL Visualizer: 预览自定义 DAO HQL 的 SQL」正常 | `getLineMarkerInfo` 经 `locate(element)` 认领平台回调的 IDENTIFIER leaf |
| gutter click | 同一图标单击后整行高亮，**无预览、无通知** | `navigate` 只调 `callExpressionOf(elt)`，形态不符即静默 `return` |
| 光标入口 | Find Action「Convert to SQL」能弹预览（产物因实体歧义降级） | `KtDaoHqlTextDetector` 正常，故障只在 click 分发 |

「图标出来了」只能证明 hover 那一阶段成功；用户真正点的是第二阶段。两阶段的锚点形态没有契约保证相同，这是 beta.2/beta.3 连续两次「入口覆盖不全」的第三种形态。

### 8.2 修法：navigate 侧形态归一，判据仍单点复用

新增 `CustomDaoHqlKotlinGutterLineMarkerProvider.callExpressionForNavigation`：`KtCallExpression` 直接用 → `KtNameReferenceExpression` 取 parent call 且 `calleeExpression === ref` → IDENTIFIER leaf 走原 `callExpressionOf` → 兜底向上最多 2 个 `KtCallExpression` 祖先。每个候选都交给既有 `CustomDaoHqlKotlinLocator.locateCall` 校验（名字启发 + HQL 文本），不新写判定逻辑；零 resolve、零全文件扫描。归一失败改走既有 `SqlPreviewService.showResult(project, null)` 轻通知，复用 `action.notFound.*` bundle key，不新增 i18n。

### 8.3 防复发

| 规则 | 落点 |
|---|---|
| 每个 LineMarker provider 的 navigate 测试必须喂 hover leaf 之外的形态 | 四形态用例（leaf / ref / call / 字符串 leaf） |
| 归一不得放宽认领口径 | 非 HQL 调用 + lambda 实参全形态零认领反例 |
| 失败不许静默 `return` | 归一失败走既有空结果轻通知（测试模式自动跳过） |
| 反向验证必须让新用例红，反例仍绿 | 归一改回只接 leaf → 9/1 红；还原 9/0 |

### 8.4 读数

- 正向：`BUILD SUCCESSFUL in 52s`，`CustomDaoHqlKotlinGutterLineMarkerProviderTest` **9 tests / 0 failures / 0 errors**。
- 反向（归一临时改回只接 leaf，保留 locateCall 校验以对齐原链路语义）：`BUILD FAILED in 56s`，**9 tests / 1 failure**，恰为新增的四形态用例红，反例仍绿。
- 还原 + 三回归类同轮：`BUILD SUCCESSFUL in 57s`，**20 tests / 0 failures / 0 errors**（Kotlin gutter 9 + 注册门 5 + 光标入口 6）；收口前把兜底祖先搜索改为严格从 parent 起后复跑 `BUILD SUCCESSFUL in 54s`，仍 **20/0**。
- 版本号未改；tag / push / 8 处发行物料 / `update/update.json` 均未动。
