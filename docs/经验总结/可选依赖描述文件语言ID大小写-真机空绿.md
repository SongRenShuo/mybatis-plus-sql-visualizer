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
