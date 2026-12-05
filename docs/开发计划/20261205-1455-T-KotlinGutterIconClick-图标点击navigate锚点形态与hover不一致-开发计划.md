# T-KotlinGutterIconClick：Kotlin 预览图标点击 navigate 锚点形态与 hover 不一致

- 立项日期：2026-12-05 14:55
- 来源：真机验收（IDEA 2026.3 / `2026.12.5-beta.3`，demo 仓 `DaoQueryProbe.kt:3`）
- 等级：P1（图标可见但点击完全无反应，用户可感的「半可用」；修复面限 Kotlin gutter 导航链）
- 范围：只改 `CustomDaoHqlKotlinGutterLineMarkerProvider` 的 navigate 锚点归一与定向测试；不动版本号、8 处发行物料、`update/update.json`、demo 仓

## 一、真机对照读数（缺口实证）

| 入口 | 操作 | 真机读数 | 结论 |
|---|---|---|---|
| gutter hover | 悬停 `commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")` 行紫色图标 | 图标正常显示；tooltip「SQL Visualizer: 预览自定义 DAO HQL 的 SQL」正常 | beta.2 的 language ID 修复生效，`getLineMarkerInfo` 认领成功 |
| gutter click | 单击同一图标 | 整行高亮，**不弹预览、不发通知**；截图 `tmp/accept-20261205/gutter-icon-click-final.png` | `navigate` 静默分支命中 |
| 光标入口 | Find Action 执行 Convert to SQL（光标在调用行） | 弹出预览（产物因实体歧义降级，但入口成功） | `KtDaoHqlTextDetector` 正常，故障只在 gutter 点击链 |

代码现场：`getLineMarkerInfo` 用 `CustomDaoHqlKotlinLocator.locate(element)` 认领平台回调的 leaf；`navigate(e, elt)` 却只用 `CustomDaoHqlKotlinLocator.callExpressionOf(elt)` 反查，且 `callExpressionOf` 只接「`elt.parent is KtNameReferenceExpression` 且 `call.calleeExpression == ref`」这一形态，取不到即 `return`。

## 二、锚点形态假设

平台 `LineMarkerProvider` 对 hover 收集与 click 分发不保证传同一个 PSI 节点。点击时 `elt` 可能是：

1. hover 时的 IDENTIFIER leaf（`parent` 为 `KtNameReferenceExpression`）——现网唯一能走通的形态；
2. `KtNameReferenceExpression` 本身（`findByQuery` 引用节点）；
3. `KtCallExpression` 本身（`findByQuery(...)` 调用节点）；
4. 调用内的字符串字面量 / 实参等包装节点（需向上归位）。

真机 tooltip 正常而点击静默，说明至少有一次分发形态不在 ① 内；`callExpressionOf` 静默 `return` 与观测完全吻合。

## 三、方案

1. 在 provider 内新增**只读、无副作用**的 navigate 锚点归一一函数（供 handler 与测试共用）：
   - `elt is KtCallExpression` → 直接作为候选；
   - `elt is KtNameReferenceExpression` → 取 `parent as? KtCallExpression` 且 `calleeExpression === elt`；
   - leaf（原 `callExpressionOf` 形态）→ 走 `CustomDaoHqlKotlinLocator.callExpressionOf(elt)`；
   - 以上均不命中 → 从 `elt` 向上最多找 **2 个 `KtCallExpression` 祖先**，不扫文件、不做 resolve。
2. 每个候选都用既有 `CustomDaoHqlKotlinLocator.locateCall(call) != null` 验证「callee 能对应到 `findByQuery` 类方法」，复用既有名字/HQL 判据，**不新写判定逻辑**；认领后仍走既有 `locate(call)` → `previewCustomDaoHqlInfo` → `showResult` 管道。
3. 失败分支不再静默：复用 `SqlPreviewService.showResult(project, null)` 的既有轻通知（既有的 `action.notFound.*` bundle key，测试模式自动跳过），不新增 i18n。
4. 测试先行：同一 Kotlin 夹具分别传 leaf / `KtNameReferenceExpression` / `KtCallExpression` 三种形态断言归位并产出预览 info；反例（非 HQL 调用、lambda 实参）必须 0 认领。
5. 反向验证：把归一函数临时改回「只接 leaf」的原版，新用例必须红；还原复绿，读数回填 §五。

## 四、明确不做

| 不做 | 理由 |
|---|---|
| 改 `KtDaoHqlTextDetector` 或 `ConvertToSqlAction` | 光标入口真机已成功，故障面只在 gutter 点击 |
| 改 `kotlin-optional.xml` / language ID / 注册门禁 | beta.2 已真机验好，hover 出图标即证据 |
| 改实体解析、HQL 文本提取、渲染与方言口径 | 用户报的是入口无反应，非产物错误；产物歧义降级是既有口径 |
| 放宽为全文件扫描或深度 resolve | 性能红线：向上最多 2 个调用祖先，零 resolve |
| 新增 i18n key / 通知组 | 复用 `showResult(null)` 既有轻通知口径 |
| 改版本号、8 处发行物料、`update/update.json`、建 tag、push、发版 | 用户统一处理；只动插件主仓 |

## 五、反向验证判据（必须实测）

| # | 操作 | 期望 | 实测读数 |
|---|---|---|---|
| 1 | 正向：新增四种锚点形态用例 + 既有 gutter 测试类 | 全绿；leaf / ref / call / 字符串 leaf 四形态都能归一到同一 call 并产出预览 info | `BUILD SUCCESSFUL in 52s`；`CustomDaoHqlKotlinGutterLineMarkerProviderTest` **9 tests / 0 failures / 0 errors**（原 7 + 新增 2） |
| 2 | 反向：归一函数临时改回只接 leaf 的原版（保留 `locateCall` 校验以对齐原链路语义） | 新增形态用例必须红；反例仍绿 | `BUILD FAILED in 56s`，**9 tests / 1 failure**，恰为 `testKotlin_navigate锚点四形态_均归位到同一调用并可预览`（`KtNameReferenceExpression → null`），反例仍绿 |
| 3 | 还原归一函数后复跑 | 复绿 | `BUILD SUCCESSFUL in 57s`，同轮 **9 tests / 0 failures / 0 errors** |
| 4 | 回归：`CustomDaoHqlKotlinGutterLineMarkerProviderTest` + `LineMarkerProviderRegistrationTest` + `ConvertToSqlActionKotlinDaoHqlTest` | 全绿，beta.2/beta.3 两入口零回归 | 还原轮三 XML **9 / 5 / 6 = 20 tests / 0 failures / 0 errors**；收口前把兜底祖先搜索改严格从 parent 起后同轮复跑 `BUILD SUCCESSFUL in 54s`，仍 **20/0**（读数以最终轮为准） |
| 5 | 账本门禁：`python -I dev-support/check-lessons-ids.py`、`check-changelog-entry-length --strict` | L145 未占用→写入后连续；Unreleased 新条目 ≤120 字 | 立项时 **144 条 / 最大 L144 / PASS**（L145 未占用）；收口 **145 条 / 最大 L145 / 重号 0 / 跳号无 / PASS**；CHANGELOG **检查 22 条 / 超限 0 条 / 最长 116 字 / PASS**，版本号未改 |

反向改动一律还原后再提交；`git status` 与 `git diff --cached` 提交前复核，防止夹带发行物料。

## 六、验收清单

- [x] 计划登记 + `docs/索引/开发计划.md` 时间倒序登记
- [x] 测试先写：四种锚点形态 + 两类反例；反向验证三读数（9/0 → 9/1 → 9/0）
- [x] navigate 归一实现：call / ref / leaf / 最多 2 个调用祖先，复用 `locateCall`，失败走既有轻通知
- [x] 三个回归类同轮全绿（9 + 5 + 6 = 20 tests / 0 failures）
- [x] L145 写入 + 同族经验总结第八节追加 + CHANGELOG `[Unreleased]` Fix 一条（≤120 字）
- [ ] `git commit`（中文 message）；未 push / 未建 tag / 未改版本号 / 未动发行物料

## 七、变更记录

- 2026-12-05 14:55 立项：真机三读数、锚点形态假设、归一方案、性能红线与不做项定稿；立项时 `check-lessons-ids` 读数：条目 144 / 最大 L144 / PASS ⇒ L145 未占用。
- 2026-12-05：实施完成——navigate 侧新增 `callExpressionForNavigation` 四形态归一（最多 2 个调用祖先，全部复用 `locateCall`），失败走既有空结果轻通知；新增 2 例测试（四形态正向 + 两类反例）。正向 9/0、反向 9/1 红、还原 9/0，三回归类最终 20/0；L145、经验总结第八节、索引状态与 CHANGELOG `[Unreleased]` Fix 已落；版本号、8 处发行物料、`update/update.json` 未动。
