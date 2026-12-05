# T-KotlinDaoHqlShortcut：光标入口补 Kotlin 自定义 DAO HQL 支持

- 立项日期：2026-12-05 13:30
- 来源：真机验收（IDEA 2026.3 / `2026.12.5-beta.2`）——`CustomDaoHqlPreviewFixture.kt` 里 `commonDao.findByQuery("FROM KOrder …")` 的 **gutter 图标已正常**，但光标/右键入口（Alt+Shift+Ctrl+C / Convert To SQL）仍报「未在光标处找到可预览的 SQL 源」
- 等级：P1（同一能力「图标可用、光标不可用」的用户可感半可用态；修复面小、加载边界敏感）
- 范围：只补**光标入口**；版本号与发行物料由用户统一改，本券不动

## 一、根因链

1. beta.2 修的是 gutter 入口：`kotlin-optional.xml` 语言 ID 改为小写 `kotlin` ⇒ `CustomDaoHqlKotlinGutterLineMarkerProvider` 被平台回调，点击走 `CustomDaoHqlKotlinLocator.locateFromCall`（Kotlin PSI），能产出预览。
2. 光标入口在 `ConvertToSqlAction.tryHqlFallback`（:407-428）：自定义 DAO HQL 分支只调 `CustomDaoHqlLocator.locate(element)`——**Java 定位器，入口参数是 `PsiMethodCallExpression`**。
3. Kotlin 的 `commonDao.findByQuery("FROM …")` 是 `KtCallExpression`，永远进不了 Java 路径 ⇒ `tryHqlFallback` 返回 false；回落链走完 → 文件级注解候选空 → 「未在光标处找到可预览的 SQL 源」。
4. 两条入口的 PSI 承载不同源：gutter 用 Kotlin PSI（可选描述文件门控、仅 Kotlin 插件在场时加载），光标用 Java PSI（主 `plugin.xml` 无条件加载）。**修一个入口不等于全修**——这是本次要沉淀的教训。

## 二、加载边界铁律（红线）

- `ConvertToSqlAction` 注册在主 `plugin.xml`（:606），**无条件加载**，Java-only 环境也会加载它。
- 主类及其静态依赖**绝对不能** import/引用 `CustomDaoHqlKotlinLocator` 或任何静态引用 `org.jetbrains.kotlin.psi.*` 的类——Kotlin 插件缺席时 `NoClassDefFoundError`（`docs/LESSONS.md` D3 计划与 L143 反复强调的红线）。
- 现有安全模式：`KtWrapperDetector`（`psi/KtWrapperDetector.kt`）被 ConvertToSqlAction import，但只按**源码文本**扫 Kotlin 文件，不碰 Kotlin PSI。本券照此模式新增纯文本定位器，只依赖平台 `PsiFile` 与 Java 侧 `CustomDaoHqlLocator` 的 `internal` 文本判据。

## 三、方案

1. **新增** `src/main/kotlin/cn/song/mybatisplus/visualizer/psi/KtDaoHqlTextDetector.kt`（object，纯文本、零 Kotlin PSI）：
   - 扩展名门：`PsiFile.virtualFile.extension` ∈ {`kt`, `kts`}；
   - 取光标所在行及邻近 ±1 行源码文本（覆盖光标落在调用名或 HQL 字符串两种真机姿态）；
   - 正则识别 `qualifier.method(` 调用形态，名字层**复用** `CustomDaoHqlLocator.nameHeuristicMatches`（DAO qualifier 后缀 + Query 方法关键字），内容层复用 `hqlContentMatches`（`FROM Entity` / `SELECT … FROM` 等）；
   - 首参只认字面量字符串；构造最小 `CustomDaoHqlInfo`：`hql`、`:name` → `HqlParameter`、`entityClassName` 复用 `entityNameOf`、`method=null`、`paramSource=NONE`（与 `CustomDaoHqlKotlinLocator.locateFromCall` 的产出形态逐字对齐）。
2. **接线**：`tryHqlFallback` 在既有 Java 分支之后加分支 3——`KtDaoHqlTextDetector.detectAt(element.containingFile, element.textOffset)` 命中即走 `SqlPreviewService.previewCustomDaoHqlInfo(info, element)` 并返回 true；转换/方言/降级文案与 Java、gutter 同源，不复制第二份渲染实现。
3. **门禁**：定向测试（Kotlin 正例 ×2、Java 反例、非 HQL 反例、加载边界/接线守卫）+ 既有两测试类回归；反向验证三次读数回填 §五。
4. **账本**：开发计划 + 索引登记；`docs/LESSONS.md` L144（先跑 `check-lessons-ids` 确认未占用）；经验总结同族追加；`CHANGELOG.md [Unreleased]` 补 Fix 一条（W8 ≤120 字）；`git commit`（中文 message），不 push / 不建 tag / 不发版 / 不动版本号与 8 处发行物料。

## 四、明确不做

| 不做 | 理由 |
|---|---|
| 在 `ConvertToSqlAction` 或其静态依赖里 import `CustomDaoHqlKotlinLocator` / `org.jetbrains.kotlin.psi.*` | 加载边界红线：Java-only 环境 `NoClassDefFoundError` |
| 改 gutter 入口、Kotlin PSI 定位器、`kotlin-optional.xml` | beta.2 已真机验好，本券只补光标入口 |
| Kotlin 侧插值字符串 / 局部变量 / `+` 拼接 / 分页实参解析 | 纯文本兜底最小子集；gutter 侧已有 PSI 版能力，光标侧不重复深水区 |
| 改 HQL 渲染、方言、参数口径 | `previewCustomDaoHqlInfo` 已是三入口共用出口，无需第二条实现 |
| 改版本号、8 处发行物料、`update/update.json`、建 tag、push、发版 | 用户统一处理；约束限定只动插件主仓 |
| 动 demo 仓 / `.worktrees/` | 同上 |

## 五、反向验证判据（必须实测，不能只推演）

| # | 操作 | 期望 | 实测读数 |
|---|---|---|---|
| 1 | 正向：`./gradlew test --tests '*ConvertToSqlAction*Kotlin*' --no-daemon --console=plain` | 全绿，正例认领并渲染出 SQL | `BUILD SUCCESSFUL in 2m 53s`；`ConvertToSqlActionKotlinDaoHqlTest` **6 tests / 0 failures / 0 errors**（Kotlin 正例 2 + 反例 2 + 加载边界守卫 2） |
| 2 | 反向：把 `KtDaoHqlTextDetector` 的认领判据改成恒 `false`（内容层加 `|| true`），跑同一命令 | Kotlin 正例**必须红**；反例仍绿 | `BUILD FAILED in 58s`，`8 tests completed, 2 failed`；XML **6 tests / 2 failures / 0 errors**，恰为 `testKotlin_光标在调用名上_纯文本认领并渲染预览` 与 `testKotlin_光标在HQL字符串上_同样认领` 两例红（反例 2 + 守卫 2 仍绿） |
| 3 | 还原判据后复跑 | 复绿 | `BUILD SUCCESSFUL in 55s`；**6 tests / 0 failures / 0 errors** |
| 4 | 回归：`CustomDaoHqlKotlinGutterLineMarkerProviderTest` + `LineMarkerProviderRegistrationTest`（与还原后定向测试同轮） | 全绿，beta.2 gutter 修复零回归 | 同轮 **18 tests / 0 failures / 0 errors**：定向 6 + gutter provider 7 + 注册门 5 |
| 5 | 门禁：`python -I dev-support/check-lessons-ids.py` / `check-changelog-entry-length --strict` | L144 写入且账本连续；新增条目 ≤120 字 | 立项时 L144 未占用（条目 143 / 最大 L143 / PASS）；收口时 **144 条 / 最大 L144 / 重号 0 / 跳号无 / PASS**（exit 0）；CHANGELOG **检查 21 条 / 超限 0 条 / 最长 116 字 / PASS**（exit 0），版本号未改 |

反向改动一律还原后再提交；`git status` 与 `git diff --cached` 在提交前复核，防止夹带无关改动。

## 六、验收清单

- [x] 新增纯文本定位器只 import 平台 `PsiFile` 与 Java 侧 `CustomDaoHqlLocator` 文本判据，零 `org.jetbrains.kotlin.psi.*`
- [x] `ConvertToSqlAction` 未新增 Kotlin PSI / `CustomDaoHqlKotlinLocator` 引用，加载边界守卫通过
- [x] Kotlin 正例：光标在调用名与 HQL 字符串上均认领，产出预览 SQL 且 `:status` 进参数列表
- [x] Java 反例：同形态仍走 `CustomDaoHqlLocator.locate` 原分支，Kotlin 文本定位器对 Java 文件零认领
- [x] 非 HQL 反例（普通字符串 / 非查询方法）零认领
- [x] 正向绿 / 认领恒 false 红 / 还原绿三次读数回填 §五
- [x] 两个 gutter 回归测试类全绿
- [x] `check-lessons-ids` PASS、L144 写入、经验总结追加、索引时间倒序登记
- [x] `CHANGELOG.md [Unreleased]` 新增 Fix，≤120 字，未碰 `[2026.12.5-beta.2]` 段
- [x] `git commit` 只包含上述文件；未 push / 未建 tag / 未改版本号

## 七、变更记录

- 2026-12-05 13:30 立项：根因链、加载边界红线、纯文本方案、反向判据与不做项定稿；`check-lessons-ids` PASS（条目 143 / 最大 L143），L144 未占用。
- 2026-12-05：实施完成——新增 `psi/KtDaoHqlTextDetector`（纯文本、零 Kotlin PSI），`tryHqlFallback` 加分支 3 走 `previewCustomDaoHqlInfo`；正向 6/0、反向 6/2 红、还原 6/0 + gutter 回归 12/0 三次读数回填 §五；L144 与经验总结第七节落盘；CHANGELOG `[Unreleased]` 补 Fix（116 字，最长条目，未碰 beta.2 段）；索引时间倒序登记；未 push / 未建 tag / 未改版本号。
