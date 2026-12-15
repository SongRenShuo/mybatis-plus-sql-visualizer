# T-AsyncPsiInvalid：需求池 FR-0061「PluginException / PsiInvalidElementAccessException」崩溃上报核实与 PSI 异步边界加固

- **立项日**：2026-12-15 17:28（Asia/Shanghai）
- **基线**：master `5fef2017b7f1fb10409a41d9521f2a3c4b73a6ac`
- **分支**：本册只立项 + 核实，**未开车道、未改代码**（等用户点头后再实施）
- **来源**：站内需求池 **FR-0061**（Bug，匿名，站内标题 `PluginException`，提交时间 2026-12-15 09:07:11 Asia/Shanghai；`source=ide`，IDE `IntelliJ IDEA 2026.3.1`，插件 `2026.12.12`，状态「待审核」，无附件、无评论）
- **定性**：**问题客观存在（崩溃上报真实、代码风险面确凿），但这条上报本身信息不足、无法直接复现到具体触发路径**。计划分两段：先补可观测性让下次上报能定位，再对客观存在的异步 PSI 边界做预防性加固。

## 一、用户/上报原文与字段取证

需求池详情接口 `GET /api/v1/feedback/posts/FR-0061` 原始返回（脱敏后全文，逐字）：

```
异常: com.intellij.diagnostic.PluginException
原因链: com.intellij.psi.PsiInvalidElementAccessException

fingerprint: d51581884610feb6
```

元数据：`type=2(Bug)`、`category=other`、`submitterName=匿名`、`source=ide`、`ideVersion=IntelliJ IDEA 2026.3.1`、`pluginVersion=2026.12.12`、`createdAt=2026-12-15 09:07:11`、`attachments=[]`、`comments=[]`。

这是 IDE「Internal Errors」对话框走 `errorHandler` EP（`plugin.xml:427` → `IdeErrorReportSubmitter`）自动上报的**进程级崩溃**，不是用户手工描述——所以没有操作步骤、没有复现语境，只有异常类名 + cause 链 + 指纹。

## 二、核实读数（已跑，非推断）

### 2.1 指纹反推：确认上报真实、且业务帧为空

`ErrorFingerprint.of` 的算法（`feedback/ErrorFingerprint.kt:51-57`）：

```
material = [异常类名] + [前 5 个非平台业务帧「类.方法」] + [前 3 个 cause 链类名]
fingerprint = SHA-256(material, 每行 \n 连接).hex 前 8 字节  (16 hex)
```

上报描述来自 `ErrorReportComposer.buildRedactedDescription`（`:150-175`）：**只有栈帧非空才输出「栈帧:」段**。FR-0061 描述里**没有「栈帧:」段** ⇒ `businessFrameLines` 返回空 ⇒ 崩溃栈里**没有任何非平台帧**（`frameParts` 已过滤 `com.intellij./java./kotlin./org.jetbrains.` 等前缀，见 `ErrorFingerprint.kt:29-33、116-121`）。

据此构造 material 反推：

```
"com.intellij.diagnostic.PluginException\ncom.intellij.psi.PsiInvalidElementAccessException"
  → SHA-256 前 16 hex = d51581884610feb6   ✅ 与上报指纹完全一致
```

对照组：仅异常类名 → `9eacddfe9dac7846`；短类名 → `3d4309821141c5b7`，均不等。

**结论 1**：上报真实、未被篡改；崩溃栈是纯平台帧（`PluginException` 包 `PsiInvalidElementAccessException`），无插件自己的方法在指纹材料里。这与"异步回调里 PSI 失效"的典型形态一致——真正访问死 PSI 的那一行在平台回调/EDT 投递链深处，被平台帧包裹。

### 2.2 本机与需求池交叉核对

- 本机 `IntelliJIdea2026.3/log/idea.log`（2.9 MB / 11982 行）`PsiInvalidElementAccessException` 命中 **0 次**，`PluginException` 仅 2 条、均属**别的插件**（`io.github.linwancen.show-comment`、`com.hxl.plugin.cool-request` 的 Migrate-to-ProjectActivity 提示）。⇒ **不是本机产生，无法从本机日志还原现场**。
- 需求池全站 `keyword=PluginException` / `keyword=PsiInvalid` 均只命中 FR-0061 一条 ⇒ **孤例**，无其它用户附带更详细堆栈的同源上报可借。
- 上报插件版本 `2026.12.12`，是已发行稳定版（非当日 beta），对应用户真实生产环境。

**结论 2**：仅凭这条上报，**无法精确定位到"用户点了哪个按钮、在哪条路径上"触发**——缺栈帧、缺操作步骤、缺附件、非本机。任何"我已复现 FR-0061"的说法都是伪命题，本册不这么声称。

### 2.3 代码侧风险面：客观存在（这也是"问题存在"的实体依据）

虽然复现不到具体路径，但能对 `PsiInvalidElementAccessException` 负责的**代码结构是确实存在的**：多个异步边界把 PSI 引用交出去，在 `invokeLater`/后台回调里再读，却没有 `isValid` 复核或 `revalidate` 兜底。子智能体全 `src/main/kotlin` 扫描（行号为主控抽查复核过的当前工作树行号）：

**A1 · 最高危：`previewAsync` 的 `onResult` EDT 回调读旧 PSI（整族缺口）**

- `ui/SqlPreviewService.kt:2668` `onResult(result)` 经 `invokeLater` 投递，**回调体不在任何读动作/有效性复核内**（`previewAsync` 的 catch 只包 compute 段 `:2616`）。
- `actions/ConvertToSqlAction.kt:209-228`：`element`/`file` 在 action 开始时捕获，compute 完成后在 `onResult` 里连续跑 9 条 fallback：`tryMapperAnnotationMethodFallback`（`:284` 读 `PsiMethod.modifierList.annotations`）、`tryIbatisCallFallback`（`:328`）、`tryIbatisMethodFallback`（`:344-365` 读 `method.body`/`call.text`/`containingFile.document`）、`tryHqlFallback`（`:400`）、`tryJpaFallback`（`:485-512` 的 `getParentOfType`/`hasQueryAnnotation`/`isAnchor`/`DerivedMethodLocator`/`CriteriaQueryLocator`）。这些 fallback **只判 `project.isDisposed`，无 `element.isValid`、无 `revalidate`**。
- 仓库自身已实证该类时序：`docs/memory-archive/pitfalls/pitfall-test-determinism-production-topic-and-async-gate.md:22` 明确记载「回调返回后，同一轮 dispatch 的无关 EDT 事件（重解析/落盘）会把 PSI 打掉 → `PsiInvalidElementAccessException`」。

**A2 · gutter 点击链：BGT 解析锚点 → EDT 弹框 → 按对象身份回映射**

- `ui/gutter/IbatisCallSitePreviewLineMarkerProvider.kt:455-484`：`executeOnPooledThread` 的 `ReadAction` 解析出 `XmlAttributeValue` 锚点（`:460`），`invokeLater`（`:477`）后把整表交给 `SqlSelectionDialog`，回调里 `:482` 用锚点**对象身份 `===`** 回映射。从解析到用户点选之间可以是任意长（模态框停留期恰是重解析高发窗口），EDT 侧只判 `project.isDisposed`，**无锚点 `isValid`**。
- `ui/gutter/MapperMethodPreviewLineMarkerProvider.kt:154-173`、`StringSqlMethodGutterLineMarkerProvider.kt:162-176/211-226`：有 `PsiSnapshot.capture/validate`，但校验的是文件/stamp/range，**不是该 PSI 实例本身**；且异常被 `catch(Throwable)` 吞，较难冒泡成无插件帧的崩溃（故排 A2 次席）。

**A3 · 弹窗/后台任务回填 UI**

- `ui/EntitySelectionDialog.kt:137-151`：`refreshCandidatesFromLibraries` 在 BGT 扫库重解析出 `PsiClass`，`invokeLater(ModalityState.any())` 回 EDT `rebuildRows()`；`:259-263` 在 `ReadAction` 里读旧 `PsiClass.name/qualifiedName`——读动作给权限但**不保证元素仍活**。
- `actions/ConvertSqlToJavaAction.kt:87-99/112-129/206-222`、`actions/GenerateCrudSqlFromEntityAction.kt:53-64`：BGT `ReadAction` 收集实体 `PsiClass`，回 EDT/再入 BGT 时均无 `isValid`。

**已有兜底（勿重复造）**：`execute/DataSourceSelectorResults.kt:1783-1803` 的 `revalidate`（后台读 `psi.isValid`，失效则同 `ReadAction` 内 `PsiManager.findFile(vf)` 重解析）——但只覆盖 `mpsql-exec.sql` 临时执行文件，**不覆盖编辑器源码 PSI / gutter 锚点 / 弹窗候选**；`execute/DataSourceSelectorConsole.kt:287-290` 的 `DataSink.lazy(PSI_FILE)` 失效重解析只服务控制台工具栏；`ui/gutter/GutterWarmScheduler.kt:140-148` 是唯一对"池线程延迟任务 + PSI"做全三件套（`project.isDisposed`/DumbService/`tag.isValid`）的位置。

### 2.4 与现有守卫的关系（避免踩 L78 / 元守卫）

- `convention/DelayedDispatchPsiReadGuardTest`（L78）：守「池线程派发体读 PSI 必须自带 `runReadAction`」，明确**不把 `invokeLater`/EDT 算进来**——本问题恰好是 EDT 回调里持死 PSI，不在 L78 面内。若本册新增 `runReadAction` 包装，不能指望 L78 覆盖到"有效性"这一层。
- `convention/GuardSelfTestCoverageMetaGuardTest`：按记忆约定，**新增文件名含 `Guard` 或以 `SourceScanTest` 结尾的测试类，必须与测试文件同一提交登记进该元守卫的 `GUARD_CLASSES`**。若本册新增此类守卫，务必同步登记。

## 三、结论与立项理由

| 问题 | 核实结果 |
|---|---|
| 问题是否存在？ | **存在**。FR-0061 是真实的 IDE 进程级崩溃上报（指纹 100% 对上），且代码中确有可致 `PsiInvalidElementAccessException` 的异步 PSI 边界（§2.3）。 |
| 是否可以复现？ | **这条上报不能直接复现**——无栈帧、无附件、无步骤、非本机、全站孤例。但同类 `PsiInvalidElementAccessException` 在本仓有历史实证（`20261104-1506` 计划册、pitfall 文档），可通过构造"回调内 PSI 被重解析打掉"的定向用例稳定复现**机制**。 |
| 是否立项？ | **是**。分两段：T1 先补可观测性（让下一次同类崩溃能带栈帧定位），T2–T4 对 §2.3 的客观风险面做预防性加固；T5 收口验收。 |

**诚实的边界**：本册不声称"修好了 FR-0061 这个具体崩溃"——因为没有现场可验。它修的是"能产生这类崩溃的代码结构"和"下次能定位到具体路径的能力"。真正闭环需要下一次上报带栈帧，或用户提供复现步骤。

## 四、任务清单（待用户点头后实施）

### T1 · 可观测性：错误上报默认附带业务帧摘要（P0）

- **目标**：让"无插件帧"这类上报至少带上平台帧摘要 + cause 链，便于判断是否平台 bug 还是我方 PSI 边界。
- **落点**：`feedback/ErrorReportComposer.buildRedactedDescription`（`:150-175`）——当前业务帧空时整段省略，改为「业务帧空 ⇒ 附一行标记 + 保留最近 N 条 platform 帧（仅类名.方法，脱敏不含 message）」；与 D1=B「默认不带 message 全文」的隐私姿态保持一致（帧名不是业务文本）。
- **注意**：改的是默认预填文本，**不动** `Prefill.message` 的勾选语义（`titleWithMessage`/`descriptionWithMessage` 逐字节兼容）；`buildRedactedDescription` 有单测，改后定向回归。
- **验收**：构造「纯平台帧 + cause」的 stackTrace → 默认描述含标记与帧摘要；勾选带 message 路径输出与改前逐字节一致（用现有 single/dual 测试夹具对比）。

### T2 · A1 加固：`previewAsync.onResult` 回调用 PSI 前统一有效性复核（P0）

- **目标**：`ConvertToSqlAction.kt:209-228` 的 9 条 fallback 链，在进入前对捕获的 `element`/`file`/`method` 做一次 `isValid` 复核；失效则安全退出（可给一条轻量通知，文案待定），不再读死 PSI。
- **落点**：优先在 `onResult` 入口加统一门（一处），而不是 9 条 fallback 各加——避免散点与漏改；若各 fallback 持有不同锚点，再逐条补。
- **红线**：**不改** compute 成功路径的展示语义（正常 SQL 预览逐字节不变）；失效退出不能变成"什么都不显示且无提示"的静默 no-op。

### T3 · A2 加固：gutter 锚点跨模态框回映射前复核 `isValid`（P1）

- **目标**：`IbatisCallSitePreviewLineMarkerProvider.kt:477-484`，`invokeLater` 内、弹框回调读锚点前，对 `resolved` 的 `XmlAttributeValue` 做有效性复核；失效的那几条从候选中剔除（全失效则静默收工，沿用现有 `:467` 空表处理）。
- **验收**：模态框期间强制重解析的定向用例 → 弹框不携带死锚点、回调不抛；正常路径读数不变。

### T4 · A3 加固：实体选择弹窗 BGT 回填 PSI 前复核（P2）

- **目标**：`EntitySelectionDialog.kt:137-151/259-263`，回填 `currentRows` 后读 `PsiClass.name/qualifiedName` 前加 `isValid`；失效项跳过。
- **范围克制**：只做有效性复核，不顺手重构 BGT 扫描或改 `ModalityState.any()` 语义。

### T5 · 验收收口

- 定向测试：新增 `AsyncPsiBoundaryGuardTest`（若做成源码扫描类则**必须**同步登记 `GuardSelfTestCoverageMetaGuardTest.GUARD_CLASSES`，与测试同一提交）；覆盖 T1 描述组装、T2/T3/T4 的"PSI 失效 → 安全退出"三态。
- 反向验证：摘掉每处新加的 `isValid` 门 → 对应用例恰红；恢复 → 绿。
- 回归：默认门禁 `GuardSelfTestCoverageMetaGuardTest`（含编译约 34s）+ 相关 UI/gutter/feedback 定向集；是否跑 `testFast` 全量按合流时新增测试类与否决定。
- 真机（可选，若拿到复现步骤）：沙盒 2026.3 走一次 ConvertToSql/gutter 点击 + 编辑期重解析，看 `idea.log` 无 `PsiInvalidElementAccessException`。

## 五、不做什么（边界）

1. **不改** `FatalErrors` / 四通道错误呈现架构（`util/FatalErrors.kt` 已定案）——本册只在既有通道内加有效性门与描述摘要。
2. **不声称复现了 FR-0061**，不据本册把 FR-0061 标"已修复/已验证"；关单需等下一次带栈帧上报或用户复现步骤。
3. **不碰** 工作树里他人未提交的 `docs/发行说明/20261215-1700-内测-beta.2-…md`（`git status` 唯一 M 文件）。
4. **不擅自提交/推送/打 tag**；本册只落本地文档 + 索引登记，实施另开车道并经用户确认后合流。
5. **不动** `previewAsync` 的 `IndexNotReadyException → runWhenSmart` 重试语义与 fatal 透传（`SqlPreviewService.kt:2660-2664`）。
6. 隐私线不退：默认上报**仍不带异常 message 全文**，只加"帧名/类名"这类非业务文本。

## 六、实施状态

**已实施 · 四车道并行 · 已合入集成分支 `integration/asyncpsi`（未合 master）**。2026-12-15 17:5x 用户点头开工。

| 任务 | 车道 | commit | 改动 | 验证读数 |
|---|---|---|---|---|
| T1 可观测性 | `lane/asyncpsi-t1-report` | `36506a65b` | `ErrorReportComposer` 业务帧空时附平台帧摘要（最近 5 条 类名.方法）+ 标记；`ErrorFingerprint` 指纹语义一字未动 | `ErrorReportComposerTest` 28/0/0/0；反向验证摘 `platformFrames` → 1 红（纯平台帧用例）→ 恢复 28 绿 |
| T2 previewAsync 门 | `lane/asyncpsi-t2-preview` | `bf1e4e21d` + `2b6f075c7` | `ConvertToSqlAction.onResult` 入口一处统一门 `previewAnchorsValid`（element/file/xmlTags/repo anchor 四组 `isValid`），失效给可见通知 `action.sourceChanged.message` 后退出；`previewAsync` 重试/fatal 语义未动 | `ConvertToSqlActionTest` 24/0/0/0；反向验证摘门 → 1 红（"光标元素失效必须拦下"）→ 恢复 24 绿 |
| T3 gutter 锚点 | `lane/asyncpsi-t3-gutter` | `d39610372` | `IbatisCallSitePreviewLineMarkerProvider.showSelection` 弹框前 `filterValidAnchors` + 选中回调 `resolveSelectedStatement` 二次复核，`===` 身份映射不变 | `IbatisCallSitePreviewLineMarkerProviderTest` 20/0/0/0（含反向验证 3 红→3 绿） |
| T4 弹窗回填 | `lane/asyncpsi-t4-entity` | `4f72adf81` | `EntitySelectionDialog` 回填前 `dropInvalidCandidates`、`resolveQualifiedNameForTest` 读名前 `isValid`；ModalityState/扫描语义未动 | `EntitySelectionDialogTest` 15/0/0/0（反向验证 2 红→15 绿） |

**合流与验证**：

- 立项提交 `75befe10d`（master，仅文档）；四车道均从该基线切出、写集互斥、`--no-ff` 合入 `integration/asyncpsi` 无冲突（合并头 `59c569d28`）。
- 合流态一次跑四测试类：**87 例 0 失败 0 错误**（28+24+20+15）。
- **T2 测试改写**：子智能体原用例用 `actionPerformed` 驱动完整 action，`getActionUpdateThread=BGT` 在 headless 沙盒与 `waitWithEventsDispatching` 互等、稳定卡死（本机 9min timeout ×2）；改为动态代理造 `isValid` 可控锚点直接测门 + 通知，不驱动那条链，同步 32s 通过。产品代码未因此退化——门逻辑原样保留，仅 `notifySourceChanged` private→internal 供同包测试。
- 推送：`integration/asyncpsi` 已推 Gitee(origin) + GitHub 双端，HEAD 一致 `59c569d28`。
- gate CI（手动 `build-plugin.yml` mode=gate branch=integration/asyncpsi）：run `49524121329` **全绿**——18 job 中 16 success（5 测试分片 + testFast + agenttest + build + verify 243/253/263 + verifyplugin + marketplace 243/253/263 + gate），2 skipped（registry/publish 发行腿，gate 模式按设计跳过），0 failure。完成 2026-12-15 19:12 Asia/Shanghai。
- 2026-12-15 19:2x 用户拍板合 master：`--no-ff` 合入 master `b365b82b3`（11 文件 +523/-11），推双端三处对齐 `b365b82b3`；push-test run `49530039114` **8/8 全绿**。
- 沙盒真机验收（2026-12-15 19:29–20:05）：四条改动的三条可真机主路径全 PASS（Wrapper→SQL / gutter→SQL / SQL→Java 实体弹窗），无缺陷、未派修复子智能体；T1 格式按证据级别单测收口。详见 [验收文档](../验收文档/20261215-2005-T-AsyncPsiInvalid-FR0061四条PSI加固-真机与CI验收文档.md)。
- 补测（21:15，用户「缺用例就在 demo 中补」）：T3 多候选弹框分支补 demo 语料 `8628aeb0` 后真机闭环——tooltip「共 2 条语句」、弹框列 2 条、两条预览 SQL 逐字正确、日志零异常；该分支由单测收口升级为真机 PASS（详见验收文档链 2b）。

**未闭环 / 诚实边界**：

- 仍未真实复现 FR-0061（上报无栈帧/步骤、非本机），不声称"修好那条具体上报"；本册修的是能产生该类崩溃的代码结构 + 下次上报的可定位性。
- 已合 master、未打 tag、未发版（beta.2 已于 17:09 发出，本批随下一版窗口发；发版清单 FR-0053~0056 关单 + BB-0004~0008 结算仍待用户指示）。
- 沙盒真机是 IU-2024.3.7.1（243），FR-0061 上报来自 2026.3.1（263）；263 侧由 CI verify/marketplace 两腿覆盖，未做 263 真机重演。
- 未改 CHANGELOG（待发版窗口统一记账）；开发计划索引状态行随本文档提交一并回填。
