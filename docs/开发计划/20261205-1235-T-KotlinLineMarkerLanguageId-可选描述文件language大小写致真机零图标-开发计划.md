# T-KotlinLineMarkerLanguageId：可选描述文件 language 大小写致真机 Kotlin 零图标

- 立项日期：2026-12-05 12:35
- 来源：真机验收（IDEA 2026.3 / 插件 `2026.12.5-beta.1`）——Java gutter 有紫色预览图标，Kotlin 侧全部零图标
- 等级：P0（已发行版本的用户可见功能在真机完全失效；修复面极小）

## 一、根因链

1. `src/main/resources/META-INF/kotlin-optional.xml` 两条 `codeInsight.lineMarkerProvider` 都写 `language="Kotlin"`（大写 K）。
2. Kotlin 插件自身 `META-INF/plugin.xml` 注册同类扩展点一律用 `language="kotlin"`（小写 k）；平台语言 ID **大小写敏感**。
3. `kotlin-optional.xml` 虽由 `plugin.xml` 的 `optional="true" config-file="kotlin-optional.xml"` 正常加载，两条注册因语言 ID 不匹配而**从未被平台回调**；`SqlGutterLineMarkerProvider` 与 `CustomDaoHqlKotlinGutterLineMarkerProvider` 在 `.kt` 上零入口。
4. Java 侧注册写在 `plugin.xml`、`language="JAVA"`，不受影响 ⇒ 呈现「Java 有图标、Kotlin 零图标」的真机对照。
5. 两道测试门没抓到，原因都是**字面量自对账**：
   - `LineMarkerProviderRegistrationTest` 的表里两行写 `Reg(..., KOTLIN, "Kotlin")`，与错误的 xml 恰好一致；
   - `CustomDaoHqlKotlinGutterLineMarkerProviderTest` 的特化断言也写 `expectedLanguage = "Kotlin"`。
6. 更底层的空绿：定向测试全部直接 `new Provider()`，绕过平台扩展点，注册整段删掉也全绿（T-LineMarkerRegistrationGuard 立项实证）。也就是说「注册门禁用错的期望值自对账」+「判定逻辑裸测」两层叠加，才让一个 P0 缺口穿过全量门禁发到真机。

## 二、真机对照证据

| 项 | 实测读数 |
|---|---|
| 环境 | IDEA 2026.3；日志 `beforePluginLoaded … version=2026.12.5-beta.1`；`kotlin-optional.xml` 在 `<depends>` 里 |
| 产物 | 插件 jar 内 provider class 与 `kotlin-optional.xml` 均在 ⇒ 不是漏打包、不是可选描述文件没加载 |
| Java 侧 | `WmsQueryService.java:20` gutter 有紫色预览图标 |
| Kotlin 侧 | `CustomDaoHqlPreviewFixture.kt:29/35` 与逐字复刻的 `DaoQueryProbe.kt:3` 均零图标 |
| 平台口径 | Kotlin 插件自身 `plugin.xml` 的 `codeInsight.lineMarkerProvider` 一律 `language="kotlin"`（小写） |
| 测试面 | 两道注册门用 `"Kotlin"` 自对账全绿；裸测绕过 EP 全绿 ⇒ 既有「绿」不是有效证据 |

## 三、修复方案

1. **代码**：`kotlin-optional.xml` 两处 `language="Kotlin"` → `language="kotlin"`。只改语言字面量，不动实现类、不动 `plugin.xml`、不动 provider 逻辑。
2. **门禁对齐真机口径**：
   - `LineMarkerProviderRegistrationTest` 表里两行期望值改 `"kotlin"`；表注释与违规文本示例同步；
   - `CustomDaoHqlKotlinGutterLineMarkerProviderTest` 的特化断言改 `"kotlin"` 并同步注释；
   - `wrongLanguage` 合成语料里的 `"Kotlin"` **保留**：它的语义是「大写 Kotlin 出现在期望 JAVA 的注册上必须判红」，是刻意构造的错误形态，不是期望值；
   - 前缀串号自证用例的期望值同步为 `"kotlin"`（它只判缺失，期望值应与真机口径一致）。
3. **新增可证伪反向判据**（复用 `LineMarkerRegistrationCensus.problems`）：一条用例同时断言
   ① 真实 `kotlin-optional.xml` 按小写 `kotlin` 核对零违规；
   ② 同一真实文件按大写 `Kotlin` 核对**必须报恰好 1 条**，且文本同时含实际 `kotlin` 与期望 `Kotlin`。
   这样「门禁用大写自对账」和「内核退化成大小写不敏感」两种复发都必红；再加上临时把 xml 改回大写时两个既有门禁必红，构成正反向双证据。
4. **文档/账本**：开发计划 + 索引登记；`docs/LESSONS.md` L143；`docs/经验总结/` 新篇；`CHANGELOG.md [Unreleased]` 补 Fix 一条（W8 ≤120 字）。
5. **提交**：主仓 `git commit`（中文 message），不 push / 不建 tag / 不发版 / 不改版本号 / 不动 8 处发行物料。

## 四、反向验证判据（必须实测，不能只推演）

| # | 操作 | 期望 | 实测 |
|---|---|---|---|
| 1 | 修复后跑两个定向测试类 | 全绿 | `BUILD SUCCESSFUL in 1m 13s`；XML 读数 **12 tests / 0 failures / 0 errors**（注册门 5 + Kotlin provider 7） |
| 2 | 临时把 `kotlin-optional.xml` 两处改回 `Kotlin`，跑同样两条命令 | **必须红**，且违规文本点名 FQN、实际 `Kotlin` / 期望 `kotlin`（表口径） | `BUILD FAILED in 50s`，**12 tests / 3 failed**：主门禁 1 例（文本含两条 `language=Kotlin，期望 kotlin`）、特化断言 1 例、新增反向判据 1 例（首条即 `language=Kotlin，期望 kotlin`） |
| 3 | 还原（两处均为小写 `kotlin`）后复跑 | 复绿 | `BUILD SUCCESSFUL in 42s`，**12 tests / 0 failures / 0 errors** |
| 4 | 新增的反向判据用例：真实文件按 `"Kotlin"` 核对 | 恰 1 条 violation；与①同轮执行 | ①中绿（按 `"kotlin"` 零违规 + 按 `"Kotlin"` 每 impl 恰 1 条）；②中红（真实文件变大写，按 `"kotlin"` 零违规断言先失败） |
| 5 | tag 前源码判据三条 | `check-change-notes --version 2026.12.5-beta.2 --self-test` / `check-changelog-entry-length --strict` / `check-lessons-ids` 全绿；若第一条因版本尚未改而失败，如实记录，不硬改版本号 | A：`结果: PASS（正对照绿 + 9 条反向样本各恰红）`，exit 0（版本号未改，self-test 不受影响）；B：首轮 **127 字/超限 1 条红**，把任务号压短后 **116 字/超限 0 条 PASS**，exit 0（未改版本号）；C：`条目数 143 / 最大编号 L143 / 重号 0 / 跳号无 / 结论 PASS`，exit 0 |

反向改动一律还原后再提交；`git status` 与 `git diff --cached` 在提交前复核，防止夹带无关改动。

## 五、明确不做

| 不做 | 理由 |
|---|---|
| 改版本号 / 8 处发行物料 / 建 tag / push / 发版 | 用户统一处理，本券只修缺陷与门禁 |
| 改 provider 实现、认领逻辑、预览渲染 | 真因在注册描述文件，实现本身正常 |
| 改 `plugin.xml` 的 20 条 JAVA/XML 注册 | 已被真机证实正常；`language="JAVA"` 是 Java 侧正确口径 |
| 把大小写判断改成 `equalsIgnoreCase` 之类「兼容」方案 | 真机只认小写；放宽内核等于把缺陷合法化 |
| 给 21 个 provider 全改成走平台 EP 的集成测试 | 成本高、超出本券；保留裸测测逻辑 + 表门测注册的分工 |
| 动 demo 仓 / `.worktrees/` | 约束限定只动插件主仓 |

## 六、验收清单

- [x] `kotlin-optional.xml` 两处均为 `language="kotlin"`
- [x] 表驱动注册门两行期望值 = `"kotlin"`；特化断言 = `"kotlin"`
- [x] `wrongLanguage` 反例仍明确是大写 `Kotlin` → JAVA 的错形态
- [x] 新增的「大写必须判红」反向判据用例存在且可证伪
- [x] 正向：两个测试类全绿（读数回填 §四）
- [x] 反向：改回大写两个测试类全红；还原复绿（两次读数回填 §四）
- [x] 三条 tag 前源码判据读数回填，版本号未被改动
- [x] L143 已写入、经验总结已落盘、索引时间倒序登记
- [x] CHANGELOG `[Unreleased]` 新增 Fix，≤120 字，未碰 `[2026.12.5-beta.1]`
- [x] `git commit` 只包含上述文件；未 push / 未建 tag

## 七、变更记录

- 2026-12-05 12:35 立项：根因链、真机对照、修复方案、反向判据与不做项定稿；L143 占用检查通过（账本最大 L142）。
- 2026-12-05：实施完成——xml 两处改小写、两道门期望值对齐、新增可证伪反向判据；正反向三次跑测与三条 tag 前源码判据读数回填 §四；L143 与经验总结落盘；CHANGELOG `[Unreleased]` 补 Fix（116 字）。
