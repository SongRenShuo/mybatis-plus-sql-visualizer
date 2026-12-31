# T-DevLineHarvest —— dev 线归档与特性捞回-开发计划

> 立项时间：2026-12-31 08:40（UTC+8）
> 触发：用户 2026-12-31 08:29「目前我们 dev 分支的内容比较乱，我想把他改成先归档成另一个新分支，然后从主分支拉取下内容当作 dev 分支内容」；08:34「就按照你的推荐 b) 归档后挑几条捞回 master，但是先给出那几条值得的现在捞出的开发计划文件 不要直接捞，dev 这个分支还是要有的」
> 状态：🟢 **A 段（归档 + 重置 + CI）已收官**（2026-12-31 08:43–09:03，CI 全绿）；**D8 修订已端到端验毕**（09:47–09:58，dev 自动触发 + 三处门全部生效，§12.4）；**B 段（H1~H5 捞回）待命**——D1~D11 已全部拍板，用户 09:06「今天还是先不开工」。
> 红线：B 段每券独立 lane，不 push 不 merge；`update/update.json` 一律不动。

---

## 一、背景与实测读数

### 1.1 问题定性（先说结论：不是形态乱，是**断流**）

dev 不是「内容乱」，而是**一条独立演进线从未回流 master，同时 master 已经跑出去 1247 笔**。因此「归档 + 从 master 重置」在语义上是**放弃这 5 万行的主线地位**，不是整理。

### 1.2 实测读数（2026-12-31 08:30–08:39 采集，全部可复现）

| 项 | 读数 | 命令 |
|---|---|---|
| `origin/dev` head | `d934d08af`，最后提交 **2026-11-30 15:58 +0800** | `git log -1 --date=iso origin/dev` |
| dev 落后 master | **1247 笔** | `git rev-list --left-right --count origin/master...origin/dev` → `1247  356` |
| dev 独有 | **356 笔**（295 常规 + 61 merge） | `git rev-list --no-merges/--merges --count origin/master..origin/dev` |
| `git cherry` 全量 295 条 | **全部 `+`**（master 零补丁等价） | `git cherry origin/master origin/dev \| awk '{print $1}' \| sort \| uniq -c` → `295 +` |
| 三点 diff 全体 | 758 文件 / **+50194 −5878** | `git diff --stat origin/master...origin/dev` |
| └ `src/main` | 154 文件 / +18289 −5023 | `-- src/main` |
| └ `src/test` | 133 文件 / +14887 −688 | `-- src/test` |
| └ `docs` | 75 文件 / +5381 −147 | `-- docs` |
| dev 独有新增文件 | **145 个**（`src/main` 73 / `src/test` 72），**逐个核实 master 全部不存在** | 逐文件 `git cat-file -e origin/master:<path>` → `145 DEVONLY / 0 BOTH` |
| dev 相对 master 修改的既有文件 | **79 个**（`src/main`） | `git diff --name-status ... \| grep -c "^M"` |
| dev 侧删除但 master 仍在 | 4 个（`SqlTableExtractor`、`ComplexityScorer` + 两测试） | `git diff --name-status ... \| grep "^D"` |
| 版本号 | dev `2026.11.27` / master `2026.12.30` | `git show <ref>:gradle.properties` |
| dev 工作树 | **干净**（无未提交、无 stash） | `git -C <dev-worktree> status --porcelain` |
| 双远端 | Gitee + GitHub **都有 dev**，同指 `d934d08af` | `git ls-remote --heads origin/github dev` |
| 指向 dev 的 tag | **无** | `git tag --contains origin/dev` |
| CI 覆盖 | `push-test.yml` 只 `branches: [master]` ⇒ **dev 内容从未过门禁** | `.github/workflows/push-test.yml:32-33` |
| 仓库是否 public | `gh api .private` = **false**（影响 §5 决策） | — |
| 并行登记表 | 无活跃任务 | `parallel_tasks.py check` |

### 1.3 关键判读

1. **`git cherry` 295 条全 `+` 是硬证据**：master 连一笔补丁等价都没有。所以「dev 的内容 master 已经有了」这个直觉是**错的**，不能据此直接丢弃。
2. **145 个独有文件全数核实为 master 不存在**（不是采样，是逐文件 `cat-file -e`）。抽查 8 个代表（`ParamResolveInspections`、`BannedApiInspection`、`ColumnFieldTrace`、`SqlSizeGuard`、`XmlParseBudget`、`SqlKeywordSuggest`、`EnvironmentCheckCollector`、`UpstreamVersionMonitor`）结果一致。
3. **功能簇必须先过三道筛**，否则会把「master 已有」或「只是拆文件」误判成新功能 —— 见 §三，本轮已抓到 **5 类误判**。

---

## 二、归档与重置方案（A 段，与捞回解耦）

### 2.1 用户已拍板（2026-12-31 08:29 / 08:34 / 08:41）

| 编号 | 事项 | 拍板结果 | 时间 |
|---|---|---|---|
| D1 | 归档分支命名 | **采纳推荐** `archive/dev-20261130` + tag `archive-dev-20261130` | 08:41（按推荐执行） |
| D2 | 356 笔怎么处理 | **选 b)**：归档后按特性挑捞回 master（H1~H5），**不整线合并** | 08:34 |
| D3 | 重置后 dev 定位 | **选 a)**：**保留 dev 分支**，作预演分支 | 08:34 |
| — | 本轮执行范围 | **只做归档**，暂不重置 dev、暂不捞回 | 08:41 |

> D4~D9（`BannedApi` 产品决策 / 上游版本监听 / 守卫测试取舍 / 归档保留期 / 新 dev 是否加 CI / H3 空值方向口径）**仍未拍板**，见 §七。

### 2.2 执行步骤

**A 段拆两批：A0~A1（归档，纯新增，可立即执行）与 A2~A4（重置，不可逆，须单独确认）。**

| 步 | 命令 | 可逆性 | 本轮 |
|---|---|---|---|
| A0 | `git branch archive/dev-20261130 origin/dev` | 零风险（纯新增 ref） | ✅ 执行 |
| A0' | `git tag archive-dev-20261130 d934d08af` | 零风险（不可变快照，防分支误删） | ✅ 执行 |
| A1 | 双远端推两个新 ref（`archive/dev-20261130` + tag） | 纯新增，**不动 dev** | ✅ 执行 |
| A2 | dev 工作树内 `git reset --hard origin/master` | 本地可逆（归档分支在） | ✅ 08:47 完成 |
| A3 | `rm -rf build .gradle` 清陈旧产物（`2026.11.27` → `2026.12.30`，758 文件差异，不删必出假红） | 可重建 | ✅ 08:47 完成（清 256MB） |
| A4 | `git push --force-with-lease=dev:<old> origin dev` + `github dev`（**令牌通路，不裸推**） | ⚠️ 不可逆，已由用户 08:46「继续」授权 | ✅ 08:47–08:48 完成 |

> A4 用 `--force-with-lease` 而非 `--force`：万一有他人/其他会话推过 dev，它会拒绝而不是静默覆盖。
> ⚠️ `dev-support/push-all.ps1 -All` **不能用于 A4**（它走快进推，force 会被拒绝），须手工 `-c credential.helper=` + 令牌 URL 形态。

### 2.3 归档分支的保留期限（建议）

保留至 **H1~H5 全部捞回任务验收通过**，之后可降级为 tag-only（分支删除、tag 永久保留）。理由：tag 已足够做不可变追溯，分支只为「方便继续读代码」。

### 2.4 归档后 dev 的三种状态（A 批执行完 = 状态②）

| 状态 | dev 指向 | 内容 | 何时 |
|---|---|---|---|
| ① 现在 | `d934d08af`（2026-11-30） | 356 笔独有旧线 | 归档前 |
| **② A1 完成（本轮目标）** | **仍是 `d934d08af`** | **不变**，只是多了一个 `archive/dev-20261130` 指向同一提交 | **本轮** |
| ③ A2~A4 完成 | master head（随 master 前进） | 与 master 同内容 | 待用户令 |

> ⚠️ **A1 完成后 dev 内容没有任何变化** —— 归档只是「多了一个安全网」。真正把 dev 换成 master 内容是 A2~A4，那一步不可逆。

---

## 三、捞回候选判定 —— 三道筛子与 5 类误判

### 3.1 三道筛子（判定顺序不可颠倒）

1. **筛一 · master 是否已有**：类名 `git grep -li` 命中 → 查是不是同名不同物（§3.2 误判 1~3）。
2. **筛二 · 是不是拆分产物**：dev 独有文件中「主体逻辑」是否本就在 master 的某个大文件里，dev 只是为巨文件预算守卫（D262）拆出来（§3.2 误判 4）。判据：`master 对应文件的关键词命中数` + `dev 相对 master 的 `−` 行数`（拆分必然大额删除）。
3. **筛三 · 是否有 user-visible 接线点**：`git grep -l "<ClassName>" origin/dev -- src/main` 只命中自身 → **纯内核未接线，用户完全看不到**，收益为零，不捞。

### 3.2 本轮抓到的 5 类误判（重要 —— 不立此册会重复踩）

| # | 误判形态 | 实例 | 判据 |
|---|---|---|---|
| 1 | **同名不同物** | `BannedApi`：master 15 处全在 `src/test/.../convention/BannedApiScan*`（**仓库自己的代码规范守卫**）；dev 的 `BannedApiInspection` 是**插件给用户的 Inspection**。两者毫无关系。 | 看目录：`src/test/**/convention/` = 仓库守卫，`src/main/**/inspection/` = 产品功能 |
| 2 | **子串撞名** | `TypedLiteral`：master 唯一命中是 `SqlDateLiteral.kt` 里的方法名 `ansiTypedLiteralSupported()`；dev 是 `TypedLiteralRenderer`（F-01 类型感知字面量还原）。 | 必须看匹配行，不能只看命中数 |
| 3 | **内部类 vs 独立文件** | `CountSnapshotAccumulator`：master 是 `SqlLogPanel.kt` 的 `internal class`；dev 是独立文件。 | 属误判 4 的前兆 |
| 4 | **D262 巨文件拆分产物** | **`SqlLogPanel.kt` dev 为 `+71 −1066`** —— 主体被拆成 `SqlLogPanelRefresh/NplusOneAggregate/TypeFilter/FocusTabs/Diagnostics`。`NplusOne`(18)、`TypeFilter`(23)、`FocusTabs`(25)、`CountSnapshot`(3) 在 master 的 `SqlLogPanel.kt` 里**全部命中**。同理 `execute/DataSourceSelector*` 族（master 已有 `DataSourceSelector.kt`/`Console.kt`/`Results.kt`）、`ui/SqlPreviewServiceStatementOps.kt`。 | `dev 相对 master 某文件 `−` 行数 ≈ 新增文件行数之和` ⇒ 拆分，非新功能 |
| 5 | **纯内核未接线** | `SqlKeywordSuggest`（F-06②，92 行 + 105 行测试）：`git grep -l` 只命中自身，**零接线点**；KDoc 自述「纯函数，零 IDE 依赖」。用户看不到任何东西。 | 筛三 |

> ⚠️ **另有两处「master 有相邻但不同的能力」不可混为一谈**：
> - `onboarding`：master 有 `OnboardingAnchorTip`（首用锚点提示，11 文件命中）；dev 的 `OnboardingPrewarm` + `MapperProjectPrimerActivity` 是 **预热**，语义不同，**不构成排除理由**。
> - `ExplainIndexAdvisor`：master **已有完整实现**（`util/ExplainIndexAdvisor.kt` 等 7 文件）⇒ dev 那部分是增强，**捞回=重做已有功能，排除**。

### 3.3 全量排除清单（24 个 dev 独有 `src/main` 文件，不捞）

| 簇 | 文件 | 排除理由 |
|---|---|---|
| 巨文件拆分 | `log/SqlLogPanelRefresh.kt`、`SqlLogPanelNplusOneAggregate.kt`、`SqlLogPanelTypeFilter.kt`、`SqlLogPanelFocusTabs.kt`、`SqlLogPanelDiagnostics.kt`、`log/CountSnapshotAccumulator.kt` | 筛二（误判 4） |
| 巨文件拆分 | `ui/SqlPreviewServiceStatementOps.kt` | 筛二 |
| 巨文件拆分 | `execute/DataSourceSelectorConsoleText.kt`、`ConsoleOutput.kt`、`LastUsedEvents.kt`、`Runners.kt`、`EmptyRunnersHint.kt`、`BottomCollapse.kt` | 筛二 |
| 已有功能 | `util/ObExplainPlanTextParser.kt` | master 4 文件已有 OB 计划解析 |
| 已有功能 | `mcp/ExplainTargetGuard.kt` | 随 `ExplainIndexAdvisor` 一并已有 |
| 纯内核未接线 | `sql/SqlKeywordSuggest.kt` | 筛三（零接线点） |
| 未闭环+改红线 | `inspection/*`（15 个）、`actions/ScanBannedApiUsagesAction.kt`、`config/BannedApiConfigurable.kt`（共 17 文件 / 464+212+223 行） | 计划册自述 `runIde` 真机未闭环；且 `plugin.xml` 新增 **9 条 `localInspection`**，触碰「不做校验器」红线（需产品拍板，见 §7-D4） |
| 未闭环 | `mcp/ExternalTemplateRenderer.kt`、`config/ExternalTemplate*.kt` | 计划册 §未闭环：设置页布局、外部命令联调、预览/gutter 面未接线 |
| 未闭环 | `update/UpdateBackupStore.kt` | 计划册 §not run：243 真机「升级→回滚→重启」端到端 |
| 低价值 UI | `config/GutterGroupMultiSelect.kt`、`SettingsScenarioGroups.kt`、`config/PluginSettingsPanelEnvCheck.kt` | 设置收敛，改造 `PluginSettingsPanel.kt`（master 1991 行）成本高、收益观感级 |
| 上游监控 | `update/UpstreamVersionMonitor.kt`、`VersionHighlights.kt`、`VersionHighlightsActivity.kt` | F-11 最小件；需网络面 + 设置项，价值待评估（§7-D5） |

### 3.4 dev 独有测试里的**守卫类**（6 个，与捞回解耦，建议单独判断）

`convention/GiantFileBudgetTest.kt`、`HardcodedUiTextGuardTest.kt`、`IconResourceGuardTest.kt`、`NativeSwingThemeGuardTest.kt`、`SettingsScenarioGroupCoverageGuardTest.kt`、`ExternalTemplateWiringSourceScanTest.kt`

> ⚠️ 这批是**仓库纪律守卫**，价值独立于功能。但按 LESSONS **L172**：新增文件名含 `Guard` 或以 `SourceScanTest` 结尾的测试类，**必须与测试文件同一提交**登记进 `GuardSelfTestCoverageMetaGuardTest` 的 `GUARD_CLASSES`。捞这批必须同时改元守卫，否则元守卫会红（这也正是它们「好捞但要连坐」的原因）。前 4 个与功能无关、可独立移植；`SettingsScenarioGroupCoverageGuardTest` 与 `ExternalTemplateWiringSourceScanTest` 依赖被排除的 dev 功能，**不捞**。

---

## 四、值得捞回的候选 —— A 档（建议本轮做）

判定口径：筛一/二/三全过 + 有真实接线点 + 测试齐备 + 接线点改动量 ≤ 90 行 + 无平台/真机依赖。

| # | 簇 | dev 文件 | 源码/测试行数 | 接线点（dev 相对 master 改动量） | 价值 | 优先级 |
|---|---|---|---|---|---|---|
| **H1** | **SQL Server 空间类型保真反解**（F-15，DBX #319） | `log/SpatialLiteral.kt` 174 | 175 | `log/LogSqlRestorer.kt` **+4 −0** | 日志还原里 geography/geometry 字面量不丢保真；纯解析 | **P1** |
| **H2** | **XmlParseBudget 超大 mapper 有界化**（F-06③） | `xml/XmlParseBudget.kt` 87 | 130 | `xml/XmlMapperParser.kt` **+49 −0** | 超大 mapper 解析不再卡死/爆内存，预算闸 + 降级模型 | **P1** |
| **H3** | **ColumnOrderings 列排序**（F-13，DBX #317） | `util/ColumnOrderings.kt` 116 | 171 | `ui/ExplainPlanResultView.kt` +27、`ui/RollbackSqlDialog.kt` +40、`ui/SqlPreviewPanelResultView.kt` +87 | 三面板复用单一纯比较器 | **P2** |
| **H4** | **HistorySqlRerunner 历史一键重跑**（F-12，DBX #316） | `log/HistorySqlRerunner.kt` 139 | 113 | `log/HistorySqlLogPanel.kt` **+80 −4** | 历史条目原样送回既有执行链 | **P2** |
| **H5** | **MultiDialectRenderPlan 多方言一次渲染**（NEW-21 信创体检） | `sql/MultiDialectRenderPlan.kt` 508 + `DialectFunctionCatalog.kt` | 440 | `share/format/DiagnosticReportFormatter.kt` **+72 −4** | 一次渲染出多方言差异分类（信创兼容体检） | **P3**（最大，最后做） |

**依赖核实（H5，最大的那个）**：`MultiDialectRenderPlan` 的 import 只有 `model.Condition/DeleteStatement/JoinClause/LimitClause/SelectStatement/SqlStatement/SqlValue/UpdateStatement`。
逐个核实 master：`SelectStatement.kt`（含 `SqlStatement`/`JoinClause`）、`UpdateDeleteStatement.kt`（含 `UpdateStatement`/`DeleteStatement`）、`ColumnRef.kt`（含 `LimitClause`）、`Condition.kt`、`SqlValue.kt` **全部存在**，只是分散在不同文件 ⇒ **真独立，可移**。
> ⚠️ 但**「接线点改动量」只量了 dev 侧的 delta，不等于移植工作量** —— master 侧那些接线点在这 1247 笔里也动过，`+N −M` 不能直接相加。这一条写进每张券的实施前提。

### 4.1 B 档 —— 值得但需先拍板/先补真机

| # | 簇 | 为何不做 |
|---|---|---|
| B1 | **TraceDoc 链路导出**（`log/TraceDocExport.kt`、`share/format/TraceDocFormatter.kt` 327、`ui/SqlPreviewPanelTraceDoc.kt`、`log/ExportFeedback.kt`，5 个测试文件） | 功能面完整、测试多，但接线点散在多处（`SqlPreviewPanel` 已 1909 行），且要确认与 master 的「分享/导出」是否重叠。**建议先做缺口核查再定** |
| B2 | **EnvironmentCheck 环境体检**（6 文件，`DiagnosticReportFormatter` 是接线点） | 与 H5 抢同一接线点，必须串行；且「读 idea.log 尾部 256KB」有平台路径依赖，需真机 |
| B3 | **TypedLiteralRenderer 类型感知字面量还原**（F-01） | master 已有 `ansiTypedLiteralSupported`（`SqlDateLiteral.kt`）部分能力，需先比对重叠面 |
| B4 | **OnboardingPrewarm / MapperProjectPrimerActivity**（预热） | master 已有锚点提示，预热是另一层；观感级收益，且启动期性能敏感（与 T-PerfSweep 系列有交互），需性能读数再说 |

### 4.2 明确不做

- **整线合并 master**：1247 落后 + 758 文件 + master 侧 79 文件也在动，历史上 dev→master 那轮靠 **8 个「合并收口」提交**才压平。成本极高、必然大面积假红。
- **`SqlKeywordSuggest`**：零接线点。
- **`BannedApi` 全簇**：产品红线 + 真机未闭环（若要做，须先拍 §7-D4）。

---

## 五、为什么「只归档不捞」不可接受（本册存在理由）

若执行完 §2 就收工，那 356 笔里 **H1~H5 这批已实现、已测、已接线**的能力将从主线消失，只活在 `archive/dev-20261130` 里等人「想起来再捞」。而它已经被忘了 **31 天**（2026-11-30 → 2026-12-31）。归档分支的记忆留存期远短于「以后再说」。

**注意**：仓库 public + GitHub 对公共仓库 runner 免费，所以「省 CI 成本」不是本册的动机 —— 动机是**功能面不丢**。

---

## 六、实施方案（每张券的统一骨架）

> 每张券**独立分支 + 独立工作树**，`.worktrees/lane-<cls>` + `lane/<T-xxx>` 分支，默认不 push / 不 merge。

### 6.1 通用步骤（对 H1~H5 逐张重复）

1. **建 lane**：从 **master**（不是 dev）拉 `lane/T-DevHarvest-<代号>`，工作树 `.worktrees/lane-devharvest-<代号>`。
2. **摘文件**：`git checkout archive/dev-20261130 -- <dev 文件清单>` 只取该簇文件（**不 merge**，避免把其他簇的 5 万行带进来）。
3. **对行号移植接线点**：`git diff origin/master...archive/dev-20261130 -- <接线点文件>` 取该文件的 dev 侧改动，**逐 hunk 手工判断**（master 侧该文件已变，不能整块 apply）。
4. **补 i18n**：`MpSqlVisualizerBundle.properties` / `_zh.properties` 的对应键（dev 侧 +397 −6，须只取本簇键）。
5. **补测试**：`git checkout archive/dev-20261130 -- src/test/.../<本簇测试>`
6. **门禁**（按 AGENTS.md §2 与 2026-12-11 口径）：
   - 最小守卫：`./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"`（≈34s）
   - 定向：本簇测试类全绿
   - 若**新增测试类**：追加 `GuardSelfTestCoverageMetaGuardTest` 的 `GUARD_CLASSES` 登记（L172），并加 `./gradlew testFast`
   - **全量交 CI**（push master 跑 `push-test.yml`），本地不跑 `testShards`/`verifyGate`
7. **反向验证**（AGENTS.md 要求）：临时恢复旧逻辑，确认新增用例**恰 1 红**，读数写进验收文档。
8. **收口**：回填本册 §八 实施记录 + `CHANGELOG.md` `[Unreleased]`（带提交哈希）+ `docs/索引/开发计划.md` 状态。

### 6.2 H1 `SpatialLiteral`（P1，最小，先做一单验通路）

- **改**：新增 `log/SpatialLiteral.kt`；`log/LogSqlRestorer.kt` 接线（+4 行级）。
- **失败回退**：`LogSqlRestorer` 恢复 master 原样，删新增文件。单点可退。
- **验收**：`SpatialLiteralTest` 全绿；`LogSqlRestorer` 既有用例零回归；反向：撤接线后空间类型用例恰红。

### 6.3 H2 `XmlParseBudget`（P1）

- **改**：新增 `xml/XmlParseBudget.kt`；`xml/XmlMapperParser.kt` 接线（+49 行，预算闸 + 降级模型）。
- **风险**：解析路径在**打开 mapper 文件时同步执行**，降级不当会导致预览空白。必须验「正常 mapper 行为逐位不变」。
- **验收**：`XmlParseBudgetTest` 全绿；**超大 mapper 夹具实测**（预算闸生效、降级提示可见）；正常 mapper 既有用例零回归；反向：撤预算闸后超大夹具用例恰红。

### 6.4 H3 `ColumnOrderings`（P2）

- **改**：新增 `util/ColumnOrderings.kt`；三个接线点 `ExplainPlanResultView.kt`(+27)、`RollbackSqlDialog.kt`(+40)、`SqlPreviewPanelResultView.kt`(+87)。
- **风险**：`SqlPreviewPanelResultView.kt` 改动 87 行，是三者中最大的缝。
- **验收**：`ColumnOrderingsTest` 全绿；三面板**真机各点一次**（列顺序正确、空值方向口径正确 —— dev 侧曾因「F-13 空值方向口径」修过一轮）；反向：撤比较器后排序用例恰红。

### 6.5 H4 `HistorySqlRerunner`（P2）

- **改**：新增 `log/HistorySqlRerunner.kt`；`log/HistorySqlLogPanel.kt` 接线（**+80 −4**）。
- **风险**：重跑会把历史条目**原样送回既有执行链**，须确认不绕过执行前护栏（连接选择、参数快照、方言路由）。
- **验收**：`HistorySqlRerunnerTest` 全绿；真机：重跑条目参数与来源一致、执行链护栏未绕过；反向：撤接线后重跑菜单消失。

### 6.6 H5 `MultiDialectRenderPlan` + `DialectFunctionCatalog`（P3）

- **改**：新增两文件（508 + 待测）；接线 `share/format/DiagnosticReportFormatter.kt`（+72 −4）。
- **风险**：最大（508 行）；与 B2 `EnvironmentCheck` 抢同一接线点 ⇒ **必须串行**，B2 排其后。
- **验收**：`MultiDialectRenderPlanTest` 全绿（440 行测试）；多方言渲染差异分类在报告里可见；反向：撤 `DialectFunctionCatalog` 后函数映射用例恰红。

### 6.7 推荐顺序与理由

**H1 → H2 → H4 → H3 → H5 →（可选）B1 → B2**

理由：H1 最小，先跑通「从归档分支摘文件 + 对行号移植」这条通路；H2 次小且用户可感；H4 单接线点；H3 三接线点但每日用；H5 最大留末。B2 必须在 H5 之后（同接线点）。

---

## 七、拍板结果

> ✅ **已全部拍板（2026-12-31 08:34 / 08:41 / 09:06）**：D1~D9 全部采纳推荐；用户 09:06「可以按照你的推荐，今天还是先不开工」⇒ **B 段（H1~H5）今日不启动**。
> 本册 A 段（归档+重置+CI）已收官，B 段转为**待命状态**，启动时机由用户另行点名。

| 编号 | 事项 | **拍板结果** |
|---|---|---|
| **D1** | 归档分支命名 | ✅ `archive/dev-20261130` 分支 + `archive/dev-line-20261130` tag（**已执行**） |
| **D2** | 356 笔怎么处理 | ✅ **b) 挑特性捞回 master**，不整线合并 |
| **D3** | 重置后 dev 定位 | ✅ **a) 保留 dev** 作预演分支（**已执行**） |
| **D4** | `BannedApi` 全簇（17 文件，插件给用户的 Inspection） | ✅ **暂不做**。要做须先单独拍「产品方向 + `plugin.xml` 不做校验器红线修订」——是产品决策不是技术活；且计划册自述 `runIde` 真机未闭环 |
| **D5** | `UpstreamVersionMonitor`（F-11 上游版本监听） | ✅ **暂不做**。需网络面 + 设置项，价值未评估 |
| **D6** | 6 个守卫测试怎么捞 | ✅ **只捞 4 个**（`GiantFileBudget`、`HardcodedUiText`、`IconResource`、`NativeSwingTheme`），且须同批登记 `GUARD_CLASSES`（L172）；另 2 个（`SettingsScenarioGroupCoverageGuardTest`、`ExternalTemplateWiringSourceScanTest`）依赖被排除功能、**不捞** |
| **D7** | 归档分支保留多久 | ✅ **保留到 H1~H5 全部验收**，之后删分支留 tag |
| **D8** | 新 dev 要不要加常驻 CI 触发 | ⚠️ **已推翻原推荐，改为「加」**（用户 09:36「按照你的建议来 可以」）。见 §十二 D8 修订 |
| **D9** | H3 列排序的「空值方向口径」以哪边为准 | ✅ **以 dev 为准，且必须先真机验**——dev 侧 `F-13` 曾因该口径修过一轮（`2026-11-13` `fix(合并收口4)`），说明 master 在该维度未经验证 |
| **D10** | H1~H5 这 5 张券的范围 | ✅ **按本册 §四的 A 档清单执行**（H1/H2/H3/H4/H5，顺序 H1→H2→H4→H3→H5） |
| **D11** | B 段启动时机 | ✅ **今日不开工**（用户 09:06）。本册 A 段收官即止，B 段待命 |

---

## 八、验收清单

**A 段（已全部 ✅）**

- [x] A0/A0'/A1：归档分支 + tag 双远端可见（`archive/dev-20261130` / `archive/dev-line-20261130` 均回读 `d934d08af`），归档时 `dev` 未被动
- [x] A1 完整性：`git diff archive/dev-20261130 dev` **空**（逐位相同）、`rev-list --count origin/master..archive/dev-20261130` = **356**
- [x] A2/A4：`--force-with-lease=dev:d934d08af` 生效、三端 dev == `bf8df1a71`、`origin/master...dev` = `0 0`、**无 GUI 弹窗**（令牌通路，日志脱敏 `x-access-token:***@`）
- [x] A3：清掉 256MB 陈旧产物（225M build + 31M .gradle）
- [x] A3⁺ 编译验证：❌ **OOM 未验**（非代码问题，见 A6）——**此项按 not run 登记，不得按绿计**；等价证据由 A7 的 CI 全绿提供
- [x] A5/A7：CI run `52873524476`「插件 CI（gate）· dev」**success**，14.4 分钟、`run_attempt=1`，17 job success + `publish`/`registry` 正确 skipped
- [x] 强推后安全网复核：双远端 `archive/dev-20261130` 与 tag 仍 `d934d08af`

**B 段（未启动，待命）**

- [ ] 每张券：定向测试全绿 + 反向验证恰 1 红读数在档
- [ ] 每张券：新增测试类须同批登记 `GUARD_CLASSES`（L172）
- [ ] 每张券：`CHANGELOG.md [Unreleased]` 回填（带提交哈希）
- [ ] D6 四件守卫测试：同批登记 `GUARD_CLASSES`

**全册**

- [x] `docs/索引/开发计划.md` 状态更新（🔵→🟢 A 段收官 / B 段待命）
- [ ] **not run 条款**：本地不跑 `testShards` / `verifyGate`（AGENTS.md §2 用户令），全量结论以 CI 为准；B 段每券若未跑真机，逐项写明原因

---

## 九、风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| **A4 force push 不可逆** | 若漏推归档分支，dev 历史丢失 | A1 先推归档、A4 后推；`--force-with-lease` 而非 `--force` |
| **对行号移植出错** | 编译过但行为错（最危险） | 每券必须真机/定向验证 + 反向验证；不得整块 `git apply` |
| **接线点被 master 改过** | `+N −M` 是 dev 侧 delta，非移植工作量 | 每券实施前先 `git log origin/master -- <接线点>` 查近 30 天改动 |
| **i18n 键冲突** | dev 侧 `_zh.properties` +397 −6，整块取会带进其他簇的键 | 只取本簇键，逐键核对 |
| **H5 与 B2 抢接线点** | 串行冲突 | 排期强制 H5 → B2 |
| **误判 4（拆分产物）** | 把 D262 拆分当新功能捞，白做 | 本册 §3.2 已列 24 个排除文件 |
| **新 dev 无 CI** | 预演分支上的改动无门禁 | 接受（预演用途）；真要门禁走 `build-plugin.yml` dispatch |

---

## 十、附：本轮采集到的关键命令（可复现）

```bash
# 1. 领先落后
git rev-list --left-right --count origin/master...origin/dev      # 1247  356
# 2. 补丁等价（全 + 说明 master 零吸收）
git cherry origin/master origin/dev | awk '{print $1}' | sort | uniq -c   # 295 +
# 3. dev 独有新增文件在 master 是否存在（逐文件，非采样）
git diff --name-status origin/master...origin/dev -- src/main src/test \
  | grep "^A" | awk '{print $2}' > /tmp/dev-only.txt
while read -r f; do git cat-file -e "origin/master:$f" 2>/dev/null && echo BOTH || echo DEVONLY; done < /tmp/dev-only.txt | sort | uniq -c   # 145 DEVONLY / 0 BOTH
# 4. 拆分产物判据（dev 大额删除 + master 关键词命中）
git diff --numstat origin/master...origin/dev -- src/main/kotlin/.../log/SqlLogPanel.kt   # +71 -1066
git show origin/master:src/main/kotlin/.../log/SqlLogPanel.kt | grep -c "NplusOne"        # 18
# 5. 误判 1（同名不同物）
git grep -l "BannedApi" origin/master -- src/main | sed 's|origin/master:||'              # 全是 src/test/**/convention/
# 6. 接线点
git grep -l "<ClassName>" origin/dev -- src/main
```

---

## 十一、实施记录

### A 批 · 归档（A0/A0'/A1）— ✅ 已完成（2026-12-31 08:43–08:44）

**执行范围**：只做归档，dev 内容未动（用户 08:41「目前主要先把 dev 分支归档掉」）。

| 产物 | 值 |
|---|---|
| 归档分支 | `archive/dev-20261130` → `d934d08af7b618c9c80699023b4e1e84e60d3a64` |
| 归档 tag | `archive/dev-line-20261130`（annotated，`8a9a1143ffbd0bfe6ab6cd2e96627fa1fccce468` → 解引用 `d934d08af`） |
| Gitee 回读 | 分支 ✅ / tag ✅ / dev 仍 `d934d08af` ✅ |
| GitHub 回读 | 分支 ✅ / tag ✅ / dev 仍 `d934d08af` ✅ |

**tag 命名修正**：初版用 `archive-dev-20261130`（连字符），发现仓库既有约定是 `archive/<slug>-<日期>` 带斜杠（现存 8 个：`archive/openidea-port-20261204` 等），已删除重建为 `archive/dev-line-20261130` 对齐。

**完整性校验**：
- `git rev-parse "archive/dev-line-20261130^{commit}"` = `d934d08af` ✅
- `git diff --stat archive/dev-20261130 dev` **空输出** ⇒ 逐位相同 ✅
- `git rev-list --count origin/master..archive/dev-20261130` = **356** ⇒ 独有提交数完整 ✅

**推送通路**：Gitee 直连；GitHub 走令牌（`.local/github-token.json`，UTF-8 读取 —— 默认 `json.load` 会因 GBK 编码在 position 235 抛 `UnicodeDecodeError`）+ `-c credential.helper=` 清空，**全程无 GUI 弹窗**；日志经 `sed` 脱敏为 `x-access-token:***@`。网络探测：代理 `127.0.0.1:7890` 返回 **403**、直连 **200** ⇒ 本次走直连。

**未执行（待用户令）**：无 —— A4 已于 08:47–08:48 经用户 08:46「继续」执行完毕，见下方 A2~A4。

### A2~A4 · dev 重置与强推 — ✅ 已完成（2026-12-31 08:47–08:48）

**前置核对（A4 前）**：安全网双远端在位（Gitee/GitHub 的 `archive/dev-20261130` 均 `d934d08af`、`archive/dev-line-20261130` 均 `8a9a1143`）；dev 工作树干净、无 stash；待覆盖的远端 dev 均 `d934d08af`、目标 `bf8df1a71`。

| 步 | 命令 | 结果 |
|---|---|---|
| A2 | `git reset --hard origin/master`（dev 工作树） | 2055 文件更新，HEAD `d934d08af` → **`bf8df1a71`**，与 `origin/master` 逐位相同 |
| A3 | `rm -rf build .gradle` | 清掉 **225M + 31M = 256MB** 陈旧产物（dev 原版本 `2026.11.27`，不删必出假红） |
| A4 | `push --force-with-lease=dev:d934d08af origin dev` | `+ d934d08af...bf8df1a71 dev -> dev (forced update)` |
| A4' | 同上，GitHub 令牌通路 | `+ d934d08af...bf8df1a71 dev -> dev (forced update)`，**无 GUI 弹窗** |

**用 `--force-with-lease=<ref>:<期望旧值>` 显式钉住旧值**（而非裸 `--force-with-lease`）：万一期间有他人/其他会话推过 dev，命令会拒绝执行而不是静默覆盖 `d934d08af` 之外的东西。

**三端一致性回读**：

| | 值 |
|---|---|
| 本地 `dev` | `bf8df1a71026163fb0c5c082bfccbce78c5e7b30` |
| Gitee `dev` | `bf8df1a71026163fb0c5c082bfccbce78c5e7b30` |
| GitHub `dev` | `bf8df1a71026163fb0c5c082bfccbce78c5e7b30` |
| `origin/master` | `bf8df1a71026163fb0c5c082bfccbce78c5e7b30` |
| `rev-list --left-right --count origin/master...dev` | **`0  0`** |

**安全网复核（强推后确认未被破坏）**：Gitee/GitHub 的 `archive/dev-20261130` 仍 `d934d08af`、tag 仍 `8a9a1143` ✅

**回滚路径**：`git push --force-with-lease=dev:bf8df1a71 <remote> d934d08af:dev`，或直接 `git branch -f dev archive/dev-20261130` 后强推。

### A5 · 新 dev 手动触发 CI gate — 🟡 运行中（2026-12-31 08:48 派单）

**动机**：`push-test.yml` 只 `branches: [master]`（D8 默认不加触发），但重置后的 dev 内容**等价于 master 且从未跑过门禁**，需要一次性确认「dev 在 master 快照上是绿的」这一事实本身。

**派单方式**（workflow_dispatch 只认默认分支上的 workflow 文件，故 ref 必须是 master，实际分支由 `branch` 入参控制）：

```bash
curl -X POST -H "Authorization: Bearer <token>" \
  "https://api.github.com/repos/<owner>/<repo>/actions/workflows/build-plugin.yml/dispatches" \
  -d '{"ref":"master","inputs":{"mode":"gate","branch":"dev"}}'      # → HTTP 204
```

- 选 `mode=gate`（全量测试 + 三目标门禁，**不发布**），不选 `release`/`publish`：本次目的只是验证绿灯，不发行。
- 实测运行名 **「插件 CI（gate）· dev」** ⇒ `branch` 入参生效的判据就是运行名后缀，别只看 `head_branch`。
- ⚠️ run 的 `head_branch` 显示 **`master`**、`head_sha` = `bf8df1a71` —— 这是 dispatch ref 的正常表现，**不代表检出的是 master**；判定实际分支看运行名后缀或进 job 读 checkout 步骤。

| 项 | 值 |
|---|---|
| run id | `52873524476` |
| 运行名 | 插件 CI（gate）· dev |
| 派单时刻 | 2026-12-31 08:48:51Z |
| job 矩阵 | 首屏 9 个 → 下游门禁展开后共 **19 个** job |
| 结论 | ✅ **success**（14.4 分钟墙钟，`run_attempt=1`，一次过） |

**D8 不变**：本次是一次性 dispatch，**不**给 dev 加常驻 push 触发。若日后需要常驻，再单独拍板。

### A6 · 本地 compileKotlin 验证 — ❌ OOM 崩溃（资源受限，非代码问题）

用户 08:53「跳过」⇒ 本地编译不再重跑，结论以 CI 为准。

```
# There is insufficient memory for the Java Runtime Environment to continue.
# Native memory allocation (mmap) failed to map 943718400 bytes. Error detail: G1 virtual space
```

**当时的资源账**：系统物理内存 31.9GB / 空闲仅 **6GB**；`idea64` 5589MB + `java 37880` 3026MB + 另 3 个 java 约 2000MB + `Memory Compression` 1442MB。daemon 配置 `-Xmx4096m -XX:MaxMetaspaceSize=1536m`，叠加 `org.gradle.parallel=true` 与 `kotlin.compiler.execution.strategy=in-process`（Kotlin 编译与 Gradle 共享同一 4GB 堆），空闲 6GB 装不下约 900MB 的连续 G1 保留空间。

**判据：这不是代码问题**——崩溃时 dev 与 master 差异 `0 / 0`，工作树干净，代码与 master 逐位相同；master 自身门禁是绿的。crash log `hs_err_pid11632.log` 已清理（属本轮副产物）。

> ⚠️ **别把它当回归**：本机 6C12T/32GB 在多会话并行 + IDE + 录制任务同时跑时，`-Xmx4096m` 的 daemon 会撞 OOM。要本地编译先腾内存（关 IDE / 等录制任务结束），或临时降 `-Xmx` 并关 `parallel`——**不要改仓库 `gradle.properties` 的默认值**（那是全工作树共用口径）。

### A7 · CI gate 结果（run `52873524476`，branch=dev）— ✅ 全绿

**结论**：`success`，墙钟 **14.4 分钟**（`00:48:51Z → 01:03:16Z`），`run_attempt=1`（一次过，无重试）。

**job 逐条（19 个，按名排序）**：

| job | 结论 |
|---|---|
| `agenttest` | ✅ success |
| `build` | ✅ success |
| `gate`（汇总门） | ✅ success |
| `test (1)` / `(2)` / `(3)` / `(4)` / `(5)` | ✅ 五个分片全 success |
| `test (fast-1)` / `(fast-2)` | ✅ 两个快桶全 success |
| `verify (243, ideaIU-2024.3.7.1-win)` / `(253, idea-2025.3.5-win)` / `(263, idea-2026.3-win)` | ✅ 三目标全 success |
| `marketplace (243, ideaIU-2024.3.7.1-win)` / `(253, idea-2025.3.5-win)` / `(263, idea-2026.3-win)` | ✅ 三目标在线门禁全 success |
| `verifyplugin` | ✅ success |
| `publish` | ⏭ **skipped**（预期：`mode=gate` 不发布） |
| `registry` | ⏭ **skipped**（预期：同上） |

> `publish` / `registry` 的 `skipped` 是**正确行为**，不是漏跑 —— `mode=gate` 的语义就是「只跑门禁、不发布」。核对口径：这两个恰是唯一应跳的，其余 17 个必须真跑（区别于 L199「测试数闭合 ≠ 测试跑过」那种静默丢类）。

**这次验证的价值**：重置后的 dev 与 master 逐位相同，所以本轮 CI 结论**等价于对 master `bf8df1a71` 的一次完整门禁复核**——顺带确认了当前 master 基线是绿的（含三目标 verify + 三目标 marketplace 在线门禁）。

### B 批 · 捞回（H1~H5）— 未实施

- [ ] H1 `SpatialLiteral` — 未实施
- [ ] H2 `XmlParseBudget` — 未实施
- [ ] H3 `ColumnOrderings` — 未实施
- [ ] H4 `HistorySqlRerunner` — 未实施
- [ ] H5 `MultiDialectRenderPlan` — 未实施
- [ ] D6 守卫测试 4 件 — 未实施

**本册读数采集时间**：2026-12-31 08:30–08:40（UTC+8），base = `origin/master` `bf8df1a71` / `origin/dev` `d934d08af`。
**归档执行时间**：2026-12-31 08:43–08:44（UTC+8）。

---

## 十二、D8 修订：dev 加回自动 CI（2026-12-31 09:36 用户拍板）

> 用户 09:32「你推荐让 dev 和主分支一样 自动触发 ci 吗 是不是自动触发比较好」→ 09:36「按照你的建议来 可以」。
> **本条推翻 09:06 的 D8「不加」**，理由见 §12.1。

### 12.1 为什么要改口

原推荐「不加」的理由是「预演分支只在需要时用」。那个判断**没算到 B 段**：H1~H5 一旦开工，dev 就是实际开发主战场，没有 CI 等于蒙眼改。

实测支撑（2026-12-31 09:33 采集）：

| 项 | 读数 |
|---|---|
| `push-test.yml` 原触发 | `branches: [master]`，单支 |
| 运行规模 | 4 个 job 定义（`warmup`/`nightly-nudge`/`test`/`fast`）→ 展开 **8 个**（test 5 片 + fast 2 片 + nudge） |
| 实际墙钟 | **11.1 / 11.7 / 11.8 / 11.9 分钟**（近 4 轮全 success） |
| 仓库可见性 | **`private: false`（public）** ⇒ Actions 分钟**免费** |
| `concurrency` | `cancel-in-progress: true`，连推只跑最后一次 |
| 本地验证可靠性 | ❌ **不可靠**：`compileKotlin` 已实测 OOM（空闲 6GB vs `-Xmx4096m` + Kotlin in-process 共享堆） |

三条实收益：① 拦住「本地没测就推」的漏网（昨天的 OOM 就是活例）；② 预演分支的价值就在「改完立刻知道能不能用」，没 CI 只能叫暂存区；③ `cancel-in-progress` 让它很便宜。

### 12.2 三处改动（已落地）

| # | 位置 | 改动 | 不加会怎样 |
|---|---|---|---|
| 1 | `on.push.branches` | `[master]` → **`[master, dev]`** | — |
| 2 | `jobs.nightly-nudge` | 新增 **`if: github.ref == 'refs/heads/master'`** | 每次 dev push 多起一个 10 分钟 ubuntu job 空查 API（逻辑幂等但纯浪费） |
| 3 | `test` 腿 **+** `fast` 腿的「上传本轮测试 XML（权重画像样本，P2-C1）」 | `if: ${{ !cancelled() }}` → **`if: ${{ !cancelled() && github.ref == 'refs/heads/master' }}`**（**两处都要改**，`shard-xml-*` 与 `fast-xml-*`） | dev 上捞回券的改动样本混进权重画像，分片均衡器按错的成本装箱 |

**未加 `pull_request`**：当前流程是「lane 工作树 + 本地提交，用户点头才 push」，**没有 PR 流程**，加了等于给不存在的流程付成本。

`run-name` 已含 `${{ github.ref_name }}`，运行名会自己显示「推送测试 · dev @ ...」，一眼能分辨。

### 12.3 反向探针（证明门真的起作用，不是写了就好）

「加了 `if`」≠「dev 轮真的跳过了这两处」。验证口径：

1. 推一笔到 dev 触发一轮；
2. 检查 `nightly-nudge` job 状态是否为 **`skipped`**（不是 success）；
3. 检查该轮 artifact 列表里**没有** `shard-xml-*` / `fast-xml-*`（master 轮应当有 7 个：5 shard + 2 fast）；
4. 同时确认 `test(1~5)` / `fast(1~2)` 真的跑了（不是整轮被门挡掉——**这与 L199 同族：绿了不等于跑了**）。

> ⚠️ 第 2、3 条若只看「job 绿了」会漏判：`nightly-nudge` 幂等逻辑本来就多半 exit 0，红绿都是绿。**判据必须是 `conclusion=skipped`**。

### 12.4 反向探针结果 — ✅ 三条判据全部通过（2026-12-31 09:47–09:58）

**实验设计：master 与 dev 同内容（都 `20255381a`）双轮并跑，作为对照。**

| 判据 | master 轮 `52880921423` | dev 轮 `52881256057` | 结论 |
|---|---|---|---|
| 运行名后缀 | `推送测试 · **master**` | `推送测试 · **dev**` | ✅ branches 域生效 |
| `nightly-nudge` 状态 | **运行**（不在 skipped 列表） | **`conclusion=skipped`** | ✅ job 级门生效 |
| 权重画像 XML artifact | **7 个**（`shard-xml-1..5` + `fast-xml-1..2`） | **0 个** | ✅ 两处 step 级门生效 |
| 测试腿是否仍跑 | 8 success | **7 success**（`test(1~5)` + `fast(1/2)` 全跑） | ✅ 门没把整轮挡掉 |
| 整轮结论 | success / 10.3 min | success / 11.7 min | ✅ |
| failure | **0** | **0** | ✅ |

**关键判读**：
- `nightly-nudge` 用的是 **`conclusion=skipped`** 判定，不是「绿了」——它幂等逻辑本来就多半 exit 0，红绿都会骗人（这正是 L201 记的坑）。
- dev 轮 **artifact 数为 0** 是阳性证据，不是「没上传成功」：`test(4)` 跑完后仍为 0，说明两处 `if` 都拦住了。
- dev 与 master 内容逐位相同，所以这轮 dev 的 7 个测试腿 success **同时等于又一次 master 基线复核**。
- `warmup` 在**两轮里都 skipped**，原因是 A1 实验遗留的 `MPV_WARMUP` 开关默认 off —— **与本次加的门无关，不要混为一谈**。

### 12.5 端到端验证完成，D8 结案

原 §12.4 的「未验证项（not run）」已全部验毕：dev 推送触发 ✅、`nightly-nudge=skipped` ✅、无画像 artifact ✅、测试腿照跑 ✅。**D8 无条件结案。**
