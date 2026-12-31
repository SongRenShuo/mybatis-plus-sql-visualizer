# T-VerifierDeprecation · 验证器弃用告警清零（Marketplace 三个 Warnings）开发计划

- 立项时间：2026-12-31 08:55（用户 08:28「最新的版本有三个 Warnings 看下什么原因导致的 我们的发行 ci 里也许有相关内容 能不能修掉 分析下问题原因并立项」）
- 触发：Marketplace 版本 `2026.12.30` 的 Compatibility verification 三条 `Warnings`（2026.2.7 / 2026.2.1 / 2026.1.5.3 三个目标各报 `Compatible. 2 usages of deprecated API`），同一版本的 2026.3.2 / 2025.3.6.4 / 2025.2.6.6 / 2025.1.7.2 / 2024.3.7.1 五条为 `Success`；上一版 `2026.12.28` 八条**全 Success**
- 车道：`lane/T-VerifierDeprecation`
- 结论：**已复现、已定位到单一文件两处调用、修法明确**（本轮只立项，未改代码）

---

## 1. Marketplace 读数与本轮本地复现

### 1.1 用户截图读数（2026.12.30 版本，2026-12-30 23:xx 验证）

| 目标 IDE | Status | Verdict |
|---|---|---|
| IntelliJ IDEA 2026.3.2 | Success | No issues occurred |
| IntelliJ IDEA 2026.2.7 | **Warnings** | Compatible. **2 usages of deprecated API** |
| IntelliJ IDEA 2026.2.1 | **Warnings** | Compatible. **2 usages of deprecated API** |
| IntelliJ IDEA 2026.1.5.3 | **Warnings** | Compatible. **2 usages of deprecated API** |
| 2025.3.6.4 / 2025.2.6.6 / 2025.1.7.2 / 2024.3.7.1 | Success | Compatible |

对照 `2026.12.28`（2026-12-28 验证）：八条**全 Success**。⇒ 这是 **12.30 版本新引入**的，不是存量。

### 1.2 本地 verifier-cli 1.411 复现（与 Marketplace 逐字一致）

复用 `dev-support/run-verifier.sh` 的安装形态，用手工 `java -jar verifier-cli-1.411-all.jar check-plugin` 对 `build/distributions/mybatis-plus-sql-visualizer-2026.12.30.zip`（解包到 `dev-support/verify-target/`）跑三目标，报告落 `dev-support/verify-logs/verification-2026-12-31 at 08.32.34/`：

```
IU-243.28141.41   : Compatible
IU-262.9437.185   : Compatible. 2 usages of deprecated API
IU-263.7307.200   : Compatible. 2 usages of deprecated API
```

`deprecated-usages.txt` 原文（262 与 263 两份逐字相同）：

```
Deprecated method com.intellij.openapi.application.ReadAction.compute(com.intellij.openapi.util.ThrowableComputable action) : T is invoked in cn.song.mybatisplus.visualizer.ui.format.ReformatCodeTakeoverActivity.execute$isCandidate(Project, Editor) : boolean
Deprecated method com.intellij.openapi.application.ReadAction.compute(com.intellij.openapi.util.ThrowableComputable action) : T is invoked in cn.song.mybatisplus.visualizer.ui.format.ReformatCodeTakeoverActivity.Companion.markExistingEditors$mybatis_plus_sql_visualizer(Project) : int
```

对照验证（同一 verifier、同一 263 目标、`2026.12.28` 包）：verdict = `Compatible`、无 `deprecated-usages.txt` ⇒ **12.28 干净、12.30 引入**，与 Marketplace 排序一致。

> 计数口径差异说明：Marketplace 报的 3 条 Warnings 目标是 **2026.2.7 / 2026.2.1 / 2026.1.5.3**，本地跑的是 **IU-262.9437.185（2026.2.1）** 与 **IU-263.7307.200（2026.3 EAP 构建号）**。同一份字节码在 262 与 263 上都被判 2 处，故 2026.1.5.3 / 2026.2.7 判 Warning 是同一根因在 262 线上的不同构建号；`IU-263.7307.200` 与 Marketplace 的「2026.3.2」不是同一构建号（Marketplace 那个判 Success 说明该构建号上该 API 的弃用标记状态不同），**以「262 线报 2 处、243 报 0 处」为本次定位依据**，不依赖具体构建号。

---

## 2. 根因

### 2.1 调用点（唯一，两处）

`src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format/ReformatCodeTakeoverActivity.kt`

| 行 | 所在函数 | 代码 |
|---|---|---|
| 41 | `execute` 内的局部函数 `isCandidate(editor)` | `ReadAction.compute<PsiFile?, RuntimeException> { PsiDocumentManager.getInstance(project).getPsiFile(editor.document) }` |
| 87 | `Companion.markExistingEditors(project)` 循环体 | 同上 |

该文件由 `eb5eb2fde`（feat(FR0068): ReformatCode 条件接管，2026-12-30）**新增**，`git cat-file -e 2026.12.28:<path>` 报不存在 ⇒ 12.28 无此文件，回归点定位到这一笔。

全仓 `src/main/kotlin` 剥注释后 `ReadAction.compute` 只剩这两处代码调用（其余 33 处匹配全在 KDoc/行注释里，或属 `WriteIntentReadAction.compute` 前缀）。

### 2.2 为什么 262 起被判弃用、243 不判

三版本 `javap` 实证（`ReadAction` 类实体所在 jar 随版本漂移，但方法签名可比）：

| 版本 | 类位置 | `compute(ThrowableComputable)` | `computeBlocking(ThrowableComputable)` | `Application.runReadAction(ThrowableComputable)` |
|---|---|---|---|---|
| 243（`util-8.jar`） | 有 | ✅ 存在（**未标弃用**） | ❌ 不存在 | ✅ 存在 |
| 262（`intellij.platform.core.jar`） | 有 | ⚠️ 存在但**已标 `@Deprecated`** | ✅ 存在 | ✅ 存在（仅 `@RequiresBlockingContext`） |
| 263（同上） | 有 | ⚠️ 同 262 | ✅ 存在 | ✅ 存在 |

⇒ 平台在 262 把 `ReadAction.compute(ThrowableComputable)` 标弃用，替代品是 `computeBlocking`（**243 没有**）。这正是 243 判 Compatible、262 线判 Warning 的机理，也解释了为什么不能用「直接改用 `computeBlocking`」这种一行修法（会让 243 编译目标过不去）。

### 2.3 仓内早有既定修法，本次是**漏用**

`src/main/kotlin/cn/song/mybatisplus/visualizer/util/ReadActionCompat.kt` 的 KDoc 已把这个坑写透：

> `T-UsageViolations P3`：阻塞读动作的唯一入口（替代 `ReadAction.compute(ThrowableComputable)`）。平台在 262+ 把 `ReadAction.compute(ThrowableComputable)` 标为废弃，建议改用 `ReadAction.nonBlocking(Callable)` 或 `ReadAction.computeBlocking(ThrowableComputable)`；后者 **243 不存在**（243 的 `ReadAction` 只有 `run`/`compute`/`computeCancellable`/`nonBlocking`），故不能直接换过去。本函数转调 `Application.runReadAction(ThrowableComputable)`：**243 的 `ReadAction.compute` 实现体逐字就是它**（`ReadAction.java:65`），所以换过来在三个目标版本上都是同一段字节码语义，行为完全等价。

即 `computeReadAction { … }` 就是为这一类调用准备的正解，新文件 `ReformatCodeTakeoverActivity.kt` 没有用它。

### 2.4 为什么既有守卫没拦住

- `convention/BannedApiSourceScanTest` / `BannedApiScanRuleTest` **没有**「禁裸 `ReadAction.compute`」这条规则；`edtReadContract` 族只管「跳转族调用点文件里有没有 `ReadAction` 字样」，本文件含该字样 ⇒ 自动通过。
- `ExecTempFileEdtGuardTest.kt:107` 的正则 `(?:ReadAction\.compute|computeReadAction)` 是**把两者视为等价**的计数，不是禁用。
- 结论：**这条约定一直是靠人记得用封装来维持的**，没有机器约束。本次是它第一次破。

### 2.5 与发行 CI 的关系（回答用户「我们的发行 ci 里也许有相关内容」）

有相关内容，**但有三个洞让它必然漏过**：

1. **`verifyPlugin` 已被降级为报告生成器**：`buildSrc/src/main/kotlin/mpv-verification.gradle.kts:78` 把 `FailureLevel.DEPRECATED_API_USAGES` 从失败集移除（2026-10-24 T-CiRelease 定的，理由是「基线 243 兼容策略下 deprecated 40~123 处为长期存量」）。所以 CI 上 `verifyPlugin` 就算报 2 处也**不会红**。
2. **权威门禁 `verifyGate` 判的是「verdict 是否以 `Compatible` 开头」，不看 deprecated 数量**（2026-12-31 复核订正：此前本册写成「只看退出码」，不准确——`verifyGate` 的 `doLast` 确实逐份读 `verification-verdict.txt` 并打印，但它只做前缀判定；真正的 `GradleException` 前缀判定在 `verifyMarketplace` 里）。`Compatible. 2 usages of deprecated API` 前缀就是 `Compatible` ⇒ **完全通过**。`dev-support/verifier-ignored-problems.txt` 当前为空规则，没有豁免、也没有基线。
3. **`verifyMarketplace` 只判两类**：`compatibility-problems.txt` 的问题块基线（Class/Method/Package 起头）与 verdict 里的 `N usages of internal API`。**deprecated API usage 不在它的判据里** ⇒ `Compatible. 2 usages of deprecated API` 原样放行。

⇒ 三个门禁当前对「deprecated API 数量」都是**失明**的。这是本计划要补的结构性缺口，不是单点 bug。

### 2.6 影响面评估（为什么仍要修）

- 功能上无影响：三个目标 verdict 都是 `Compatible`，插件正常。
- 但 Marketplace 把 deprecated usage 判 `Warnings` 徽章（用户可见），且平台弃用 API 在后续版本会被移除——262 标弃用、263 仍在，**哪天 264 删掉就会从 Warning 变 `Problems` 直接拒审**。这与 2026-09-23「7 个目标 6 个判致命级」那次是同一类风险（见 `verifier-ignored-problems.txt` 头注的 T-MarketCompatFix 段）。
- 修复成本极低（两行换封装 + 一条守卫），性价比明确。

---

## 3. 实施计划

### P0（必做，本轮核心）

| 编号 | 内容 | 验收判据 |
|---|---|---|
| P0-1 | `ReformatCodeTakeoverActivity.kt` 两处 `ReadAction.compute<PsiFile?, RuntimeException> { … }` 换成 `computeReadAction { … }`（import `cn.song.mybatisplus.visualizer.util.computeReadAction`，删 `com.intellij.openapi.application.ReadAction` import 若不再使用） | `grep -rn "ReadAction\.compute" src/main/kotlin \| grep -v WriteIntent` 只剩注释；`compileKotlin` + `compileTestKotlin` 绿 |
| P0-2 | 用本地 verifier-cli 1.411 对修后包重跑 262 + 263 两目标 | 两份 `verification-verdict.txt` 均为纯 `Compatible`，且**不生成** `deprecated-usages.txt`（或文件存在但 `0` 行） |
| P0-3 | 回归：`ReformatCodeTakeoverActivityTest`（4 例）、`ReformatCodeTakeoverTest`、`FormatSourceSqlActionTest`、`FormatSourceSqlWriteBackTest` 定向全绿 | 定向面 0 failed；`markExistingEditors` 读 PSI 行为不变（同一 `Application.runReadAction` 字节码语义） |

### P1（防复发，必须有）

| 编号 | 内容 | 验收判据 |
|---|---|---|
| P1-1 | 在 `BannedApiScanRuleTest`（或 `BannedApiSourceScanTest`）新增一条守卫：`src/main` 剥注释后不得出现裸 `ReadAction.compute(`（`WriteIntentReadAction.compute(` 不算命中——用词边界负向后顾 `(?<![A-Za-z0-9_])ReadAction\.compute\(`） | 守卫在当前代码上**必须红 2 处**（先红后绿：这是「反向探针」形态，不是先跑绿再猜） |
| P1-2 | 修完后守卫转绿；再补**自证语料**（合成源码样本喂进判定函数） | 按 `GuardSelfTestCoverageMetaGuardTest` 判据 1 —— 新增判定函数必须在自证语料里被引用，否则元守卫红 |
| P1-3 | 把本条规则登记进 `GuardSelfTestCoverageMetaGuardTest` 的 `GUARD_CLASSES`（判定函数确为「返回违规点集合」形态时逐条登记） | 元守卫 PASS |

> 注：P1 的守卫口径要与 `ReadActionCompat.kt` 的 KDoc 反引号表述对齐——**注释里写 `ReadAction.compute` 是合法的**（该 KDoc 就在讲这件事），所以判据必须走 `stripComments` 后的文本（`mainSourcesSnapshot` 已剥注释，直接可用）。

### P2（门禁补洞，与 P0/P1 分开拍板）

| 编号 | 内容 | 取舍 |
|---|---|---|
| P2-1 | `verifyMarketplace` 判据补一条：verdict 里出现 `N usages? of deprecated API` 且 N>0 → 失败（与现有 `internal API` 判据同形态，改动面在 `MarketVerdictChecker.kt`） | **有争议**：262 线一旦有新弃用就红，会挡住「明知弃用但无替换」的场合（本仓 `ReadActionCompat` 那种跨版本矛盾的 API 正是此类）。若采纳，须同时给出**数量基线**机制（类似 `verifier-marketplace-baseline.txt`），否则会重演 2026-09-23 的门禁与 Marketplace 判读脱节 |
| P2-2 | `verifyGate` 把 deprecated 数量纳入判定并配基线文件 | 同上，且更重（离线口径与在线口径不同，`verifier-ignored-problems.txt` 头注已记载「同一产物离线 243 报 0 问题、在线报 5 问题」） |
| P2-3 | `verifyPlugin` 恢复 `DEPRECATED_API_USAGES` 进失败集 | 与 2026-10-24 的决策直接冲突（当时因 40~123 处存量才移出）。若存量已真清零，可恢复；但需先实测当前三目标 deprecated 计数（本轮实测 243=0、262=2、263=2 —— **存量已接近零**，这条恢复的门槛比当初低得多） |

**推荐**：P0 + P1 本轮做；P2-3 在 P0 修完后**重新实测三目标计数**再决定（若确为 0，恢复失败集是成本最低的防复发）；P2-1/P2-2 单独立项，须先解决「跨版本无替代 API」的基线设计。

---

## 4. 待用户拍板的决策点

| 编号 | 问题 | 推荐 |
|---|---|---|
| D1 | P2 门禁补洞做不做、做到哪一层 | 先只做 P2-3（恢复 `verifyPlugin` 失败集），前提是修后实测三目标 deprecated 确为 0；P2-1/P2-2 另立项 |
| D2 | 是否同时把「跨版本无替代 API」的既有 8 处 `@Suppress("DEPRECATION")`（`PluginSettings.kt:864`、`DataSourceSelector.kt:1208`、`DataSourceSelectorResults.kt:1057/1129`、`WorkspacePropertiesRepairActivity.kt:132`、`DialectGapTip.kt:106`、`IbatisCallSitePreviewLineMarkerProvider.kt:468`、`XmlPreviewService.kt:69`；**2026-12-31 逐文件点数订正为 8，原写 6**）逐条复核 | 本轮不动。实测它们**没有被 verifier 报**（本轮 262 只报新文件那 2 处）：`DialectGapTip`/`XmlPreviewService` 两处 body 调的是 `computeReadAction`、`DataSourceSelectorResults` 调的是 `WriteCommandAction.runWriteCommandAction`（三版本均未弃用）⇒ 属 suppress 冗余，但无告警、无功能风险。等 P0 修完重跑实测再决定要不要清 |
| D3 | 本地 verifier 报告要不要纳入 CI 工件留档 | 建议做（现在 `dev-support/verify-logs/` 是 gitignore 的本地目录，CI 上 `verifyPlugin` 的报告也没有 upload）。但属 CI 编排改动，并入 D1 一起拍 |

---

## 5. 复现命令（可逐条重跑）

```bash
# 1) 解包目标版本
mkdir -p dev-support/verify-target && cd dev-support/verify-target
unzip -q -o ../../build/distributions/mybatis-plus-sql-visualizer-2026.12.30.zip

# 2) 三目标验证（Windows 路径按本机 transforms 实际目录改）
VER=~/.gradle/caches/modules-2/files-2.1/org.jetbrains.intellij.plugins/verifier-cli/ci-seed/verifier-cli-1.411-all.jar
JAVA=~/.jdks/ms-17.0.19/bin/java
cd ../verify-logs
"$JAVA" -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7890 \
        -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7890 \
        -jar "$VER" check-plugin "../verify-target/mybatis-plus-sql-visualizer" \
        "<idea-2026.3-win>" "<idea-2026.2.1-win>" "<ideaIU-2024.3.7.1-win>"

# 3) 读结论
cat "verification-<时间戳>"/IU-*/plugins/*/*/verification-verdict.txt
cat "verification-<时间戳>"/IU-*/plugins/*/*/deprecated-usages.txt   # 262/263 各 2 行
```

实测墙钟：三目标 13m36s（243 = 328.7s / 262 = 598.4s / 263 = 805.4s，含 4m40s 依赖下载 2.42GB）。单目标 263 对照跑约 5~8 分钟。

---

## 6. 风险与边界

- **不改行为**：`computeReadAction` 转调 `Application.runReadAction`，而 243 的 `ReadAction.compute` 实现体逐字就是它 ⇒ 三版本字节码语义等价，无行为变更风险。
- **不改依赖/不升平台**：不碰 `plugin.xml` 的 `since-build="243"`，不用 `computeBlocking`（243 不存在）。
- **不扩扫描面**：P1 守卫只捕裸 `ReadAction.compute(`，不试图枚举所有弃用 API（那需要字节码级分析，超出源码扫描能力）。
- **P2 若采纳须配基线**，否则会重演「门禁绿、Marketplace 红」或反过来把正常迭代挡住。
