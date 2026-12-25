# T-SqlInsightSalvage · t-sql-insight 老分支功能矿盘点与分批捞取 开发计划

- 日期：2026-12-19 16:20（UTC+8）
- 任务源：用户 2026-12-19 16:19「功能矿盘点报告 先写成一个的开发计划文件 现在先不实施，尽量写的细一些 方便后面再接手」
- 数据来源：2026-12-19 15:18 派出的 researcher 子智能体只读盘点（repo `F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer`，全程 `git show / grep / ls-tree / diff / merge-tree / cat-file` 只读，未改文件、未切分支）；主控 16:20 已复算关键数字（见 §二）
- 属：待定（建议另起集成分支 `integration/T-SqlInsightSalvage`；**不要**在 `t-sql-insight` 上直接改）
- 状态：🔵 已立项 · 待实施（**本轮只落计划，未改任何代码**）

---

## 一、背景与结论

今天清理老线（`t-security-audit-fixes` / `t-hiddenbug-perf-scan` / `t-branch-merge-route` / `merge-master-acceptance-doc` / `t-pev-absorb` / `t-domestic-db-dialects` 已三端删除）之后，仅剩两条留有真实功能增量的老线：`t-sql-insight`（本册）与 `t-rollback-preexec`（§七）。

**三条结论**：

1. **整支合流不划算**。`git merge-tree` 只读预演 → **104 个双改文件**（`src/main` 55 个），包括 `SqlPreviewService` / `SqlPreviewPanel*` / `DataSourceSelector` / `SqlLogPanel` / `plugin.xml` / `PluginSettings*` / `log/agent/*`。`t-sql-insight` 领先 master 590 笔的同时落后 1630 笔（merge-base `906039f29`）。硬合 = 大面积冲突 + 丢失 master 这 23 天的 1600+ 提交。
2. **走「捞功能」而不是「合分支」**。下面 Top 5 全是**新增文件 + 挂新增 EP / 设置段**的形态，不碰 master 现有巨型文件，冲突面接近零。
3. **`t-rollback-preexec` 的 `SqlScript*` 本轮不捞**（详见 §七）：功能 1.2k 行但接线面 8 个热点文件 + 无沙箱的安全裁决。

---

## 二、基线读数（可复算）

| 项 | 读数 |
|---|---|
| merge-base | `906039f295c10fbffedc73c645569671b1c2a8e9`（2026-11-16 23:52） |
| master tip | `2db49ef01`（2026-12-19） |
| `origin/t-sql-insight` tip | `a8b5cf6ff`（2026-11-18） |
| insight 领先 / 落后 master | **590 / 1630** commit |
| 新增 `src/main/**/*.kt` | 131 个，其中 master 已有 1 个（`execute/ExecFileWriteMetrics.kt`）→ **独有 130 个** |
| 独有总行数 | **19,718 行**（`git show origin/t-sql-insight:<f> \| wc -l` 逐文件求和；researcher 用 `git grep -c ""` 得 19,725，差 7 为无尾换行文件口径差） |
| `src/test` 新增 | 133 个测试文件（可随功能一起带走） |
| merge-tree 双改文件 | **104 个**（`src/main` **55** 个） |

复算命令（只读，可随时重跑）：

```bash
cd F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer
MB=$(git merge-base master origin/t-sql-insight)
git diff --diff-filter=A --name-only $MB origin/t-sql-insight -- 'src/main' | grep '\.kt$' | wc -l   # 131
# 逐个判掉 master 已有的 → 130；行数求和 → 19,718
git rev-list --count master..origin/t-sql-insight      # 590
git rev-list --count origin/t-sql-insight..master      # 1630
git merge-tree $MB master origin/t-sql-insight | grep -c "changed in both"   # 104
```

双改文件里 `src/main` 的 55 个（**捞取时的高冲突热点，务必先看这份名单**）：

`actions/SelectedTableSqlTemplateActions.kt` · `config/PluginSettings.kt` · `config/PluginSettingsFolderConfigurable.kt` · `config/PluginSettingsPanel.kt` · `config/PluginSettingsPanelSections.kt` · `config/UpdateSection.kt` · `execute/DataSourceSelector.kt` · `execute/DataSourceSelectorResults.kt` · `execute/ExplainPanelChannel.kt` · `log/agent/AgentEvent.kt` · `log/agent/AgentManager.kt` · `log/agent/AgentSessionSupport.kt` · `log/HistorySqlLogPanel.kt` · `log/InjectionModulePickerDialog.kt` · `log/LogEntryFiltering.kt` · `log/LogSqlModels.kt` · `log/LogToSqlPanel.kt` · `log/MapperXmlLocator.kt` · `log/RailCellRendererBase.kt` · `log/SqlDockedPreview.kt` · `log/SqlListFragmentRenderer.kt` · `log/SqlLogEntryBuffer.kt` · `log/SqlLogPanel.kt` · `log/SqlLogPanelActions.kt` · `mcp/McpToolErrors.kt` · `mcp/McpToolsetSupport.kt` · `mcp/SqlVisualizerCheckSqlTool.kt` · `mcp/SqlVisualizerExplainTool.kt` · `mcp/SqlVisualizerRenderSqlTool.kt` · `mcp/SqlVisualizerRollbackPlanTool.kt` · `model/PreviewResult.kt` · `psi/EntityClassResolver.kt` · `share/ui/ShareDialog.kt` · `sql/Dialect.kt` · `sql/ParameterReplacer.kt` · `sql/ProjectDialectEvidence.kt` · `ui/DialectStatusRefresh.kt` · `ui/EntitySelectionDialog.kt` · `ui/PagesXmlPreviewService.kt` · `ui/SqlPreviewDialog.kt` · `ui/SqlPreviewPanel.kt` · `ui/SqlPreviewPanelExecution.kt` · `ui/SqlPreviewPanelParamPanel.kt` · `ui/SqlPreviewPanelResultView.kt` · `ui/SqlPreviewPanelSqlView.kt` · `ui/SqlPreviewService.kt` · `ui/SqlSelectionDialog.kt` · `ui/XmlPreviewService.kt` · `update/PluginUpdateRunner.kt` · `update/StartupUpdateCheck.kt` · `xml/XmlMapperParser.kt` · `xml/XmlPreviewModel.kt` · `src/main/resources/messages/MpSqlVisualizerBundle.properties` · `src/main/resources/messages/MpSqlVisualizerBundle_zh.properties` · `src/main/resources/META-INF/plugin.xml`

---

## 三、功能模块总表（`origin/t-sql-insight` 独有 130 文件 / 19,718 行）

| 组 | 模块 | 独有文件数 / 行数 | 提供的能力 | master 是否已有 | 值不值得捞 | 理由 |
|---|---|---|---|---|---|---|
| **A** | 编辑器内 SQL 检查 + 禁用 API 检查 | **17 / 3,097** | 9 条 `LocalInspectionTool`（Dollar 注入、缺参、ResultMap 属性、方言引号、OGNL 恒真、参数属性/引用、缺 `<sql>` 片段）+ BannedApi 规则表/匹配器/项目扫描/存量扫描 Action/设置页；9 个 `<localInspection>` 注册 | **完全空白**：`LocalInspectionTool` master grep = 0；无 `inspection/` 包、无 `localInspection` EP | **最值 #1** | 「编辑器内静态体检」整个方向 master 空白；每条规则独立可开关、走平台设置树；纯逻辑内核 `SqlInspectionText`（333 行）可单测。⚠️ `BannedApiProjectScanner` 需按第 46 轮审计收窄为文件级 |
| **B** | 一键环境体检报告 | **6 / 1,345** | 5 项采集（数据源 / 方言 / Agent / 捕获 / 日志）+ 时间上界 `EnvironmentCheckBounded` + 已知问题目录 `KnownIssueCatalog`（ui-001/ui-002 真机日志特征规则）；只读、不执行 SQL、不建服务 | **完全没有**：`EnvironmentCheck`/`环境检查` master 命中 0 | **最值 #2** | 正对「静默失败」痛点；实现克制（`getServiceIfCreated`、逐项超时、有界取数），合入风险低 |
| **C** | 执行结果对比 | **10 / 892** | `SqlResultComparator`（NULL 语义独立、MATCH/DIFFERENT/INCONCLUSIVE）、`SqlResultCollector`（只读已授权 ResultSet）、`SqlComparisonRequest` 指纹绑定 + `ComparisonSafetyContext`、显式 `SEQUENTIAL_READS_NOT_ATOMIC` | **完全没有**：`baselineSql`/`candidateSql` master = 0 | **值（候补）** | 第 46 轮竞品扫描「无对手」；安全授权位最齐全；但 UI 依赖 `ComparisonExecutionPort`（与执行链强耦合，接线要调） |
| **D** | SQL 语义分析 / 优化建议 / 项目级使用分析 / Schema 差异 | **21+1 / 2,510** | `SqlSemanticAnalyzer`（822 行，严格 AST + work 预算 + 取消）＋语义模型＋`SqlOptimizationAdvisor`（只给证据不重写）＋`SqlObjectUsageAnalyzer`/`ProjectSqlUsageService`（按需触发、无持久索引）＋`SqlSchemaDiffer`（显式快照对比，fail-closed）＋UI 8 件＋`SqlSchemaSnapshotCodec` | **部分**：master 有 `SqlPerfAnalyzer`+22 条 PerfRule、`ExplainIndexAdvisor`，但都只针对**单条 SQL 文本**，无语义模型、无跨文件使用分析 | **值（偏重）** | 能力新（「这张表改影响谁」）；但 `SqlSemanticAnalyzer` 822 行巨型文件成本最高 |
| **E** | 运行时洞察（请求/事务聚合 + 基线 + 预算） | **18 / 1,719** | agent 侧从「逐条 SQL」到「请求/事务」：`RequestEvent`/`TransactionEvent`/`AgentCaptureState`/`AgentResidueCleaner`/`RequestTraceStore`/`AnalysisSessionStore`/`RequestBaseline`+`Codec`/`RequestSqlBudget`/`PreviewExecutionMatcher` + UI 8 件 | **完全没有**：`requestId\|transactionId\|traceId` master `src/main` = 0 | **存疑（价值高、耦合也高）** | 要和 master agent 事件协议对接；`log/agent/{AgentManager,AgentEvent,AgentSessionSupport}.kt` 全在 55 双改名单里；建议先只取纯逻辑层（Baseline/Codec/Budget/Matcher），UI 后置 |
| **F** | XML 场景矩阵 / 场景回归 / 离线 Trace 导入 / 场景包导出 | **11 / 931** | `XmlScenarioMatrix`（`XmlRenderTrace` 逐节点）、`XmlScenarioRegression`（逐场景断言）、`XmlParseBudget`（2MB/5000 语句前置限制）、`SqlScenarioRegressionPackage`（脱敏导出）、`OfflineTraceImport`（OTLP JSON span 有界投影）+ UI 5 件 | **完全没有**：`Scenario` master `src/main` = 0、`OTLP`/`spanId` = 0 | **值（中）** | 「参数场景回归」空缺的现成实现；规模小；面向重度/回归用户 |
| **G** | 优化留痕 Markdown 导出 | **3 / 510** | `TraceDocExport` + `TraceDocFormatter`：历史/日志条目 → 优化留痕 Markdown（SQL + 耗时 + EXPLAIN 快照；拿不到计划整份丢弃 fail-closed） | **没有同名物**：master 有 `share/format/*` 诊断/分享导出，但不是「留痕」这个出口 | **最值 #3** | **全新增文件、零冲突面**；510 行、纯逻辑格式化器 + 平台写盘壳；用户立刻能感知 |
| **H** | 版本亮点 / 上游 MyBatis 版本监听 / 升级前备份 | **4 / 706** | `VersionHighlights`+`Activity`（升级后一次性提示，三重防打扰）、`UpstreamVersionMonitor`（读 `pom.properties`/`Implementation-Version` 判版本变化）、`UpdateBackupStore`（unload 前抓旧版 zip 可恢复） | **没有**：`lastHighlightedVersion` = 0、`pom.properties` = 0 | **值（两件强、一件存疑）** | `UpstreamVersionMonitor`+`VersionHighlights` 低耦合高收益；`UpdateBackupStore` 强依赖 `PluginUpdateRunner.downloadAndInstall`（在双改名单），单独捞不划算 |
| **I** | MCP 写路径计划链 / 外部模板渲染器 / EXPLAIN 非 SQL 数据源提前拒绝 | **5 / 882** | `McpWritePathChain`（UnboundedWriteDetector+DmlImpactEstimator+RollbackSqlGenerator 串成执行前清单，不开执行通道）、`ExternalTemplateRenderer`（外部命令渲染模板 SQL，ProcessBuilder 列表 + 独立读线程 + 超时 destroyForcibly）、`ExplainTargetGuard`（Redis/Mongo 等非 SQL 数据源提前拒绝，不回显 URL） | **部分**：master 有 `McpSelectGuard` 等 MCP 工具，但无写路径「计划链」组合、无外部模板钩子、无 `NON_SQL` 守卫 | **值（取 2/3）** | `ExplainTargetGuard`（50 行）与 `McpWritePathChain`（163 行）便宜且是真报障链路；`ExternalTemplateRenderer` 是任意命令执行面 → **单独安全裁决**；3 个 MCP 文件在双改名单，接线要重做 |
| **J** | 首用引导 + 状态栏常驻入口 | **3 / 518** | `SqlPreviewStatusBarWidget`（状态栏常驻，点击直达日志面板；Community 可用已查证）、`MapperProjectPrimerActivity`（工程级首用引导）、`OnboardingPrewarm` | **部分**：master 有 `OnboardingAnchorTip`/`DialectGapTip`/`FirstCaptureGuide`，**无状态栏 widget**（`statusBarWidgetFactory` grep = 0） | **值（最便宜）** | 518 行、1 个 EP 注册；补「第一公里」缺口，冲突面≈0；与 A/B 一起做边际成本趋近零 |
| **K** | 多方言渲染计划（信创兼容体检）+ 类型感知字面量 + 关键字纠错 + util 四小件 | **8 / 1,335** | `MultiDialectRenderPlan`（一次输入逐方言渲染 + 差异清单）、`DialectFunctionCatalog`、`TypedLiteralRenderer`（按类型×方言出字面量，治 ORA-01722 类）、`SqlKeywordSuggest`（编辑距离纠错）、`ColumnFieldTrace`/`ColumnOrderings`/`ObExplainPlanTextParser`/`SqlSizeGuard` | **完全没有**：`信创`/`兼容性体检`=0、`TYPE_AWARE`=0、`STGeomFromText`=0、`ObExplainPlan`=0 | **最值 #4** | 纯函数零 IDE 依赖；`TypedLiteralRenderer`（245 行）治的是真实错误渲染；`MultiDialectRenderPlan`（508 行）是无对手的国产库迁移卖点；`SqlSizeGuard` 防超大 SQL 假死 |
| **L** | 设置健壮性 / 设置场景分组 / gutter 分组多选 | **5 / 739** | `StateFileLastGood`（options 坏读保留 `.bak`）、`SettingsLastGoodStartup`、`SettingsScenarioGroups`（54 个开关四场景打标）、`GutterGroupMultiSelect`、`ExportFeedback` | **没有**：`lastGood`=0、`场景分组`=0 | **存疑（偏治理）** | 技术质量高但收益在防数据丢失；除 `StateFileLastGood` 外与 `PluginSettings.kt` 强耦合（双改名单），成本>收益 |
| **M** | 历史条目一键重跑 / 空间二进制字面量反解 | **2 / 313** | `HistorySqlRerunner`（历史条目右键重新执行，未绑定 `?` 明确提示）、`SpatialLiteral`（WKB/EWKB hex → `geometry::STGeomFromText(..., SRID)`，SQL Server） | **没有**：历史条目 rerun master 无；`STGeomFromText`=0 | **值（小品类）** | 小而精：139 行 + 174 行，窄众零风险，可顺带 |
| **N** | 巨型文件拆分重构 | **16 / 4,228** | `DataSourceSelector*` 5 件、`ExecBindFallback`/`ExecTempFileFactory`/`ExecutionErrorCategory`、`SqlLogPanelRefresh`/`Diagnostics`/`TypeFilter`、`SqlPreviewPanelExecutionExplain`、`SqlPreviewServiceStatementOps`、`PreviewTabManager`、`ExplainPlanInsights` | **master 功能已有，只是没拆出来**：`paginationCountSql`/`collectConditionViews`/`injectOptimisticLockCondition` 在 master `ui/SqlPreviewService.kt` 同名命中 | **不捞**（例外见下） | 是 `GiantFileBudgetTest` 驱动的**方法体逐字符搬迁**；捞它 = 捞 4,228 行重构 diff，且 4 个巨型文件全在双改名单必冲突。**例外**：`ExecutionErrorCategory`+`ExecutionErrorClassifier`（109 行）是真新增（错误分类学），可单独捞 |
| *(未归类 1 件)* | `share/SqlSchemaSnapshotCodec.kt` | 126 | 流式 JSON 解码（1MB 上限），给 D 组 `SqlSchemaDiffer` 喂快照 | 无 | 随 D 组 | — |

---

## 四、Top 5 捞取候选详单（建议批次 1 先吃这几块）

> 排序 = 价值/工作量比。共性：**全是新增文件 + 挂新 EP / 新设置段**，不需要动 master 的巨型文件（§二 双改名单）。

### 1️⃣ A · 编辑器内 SQL 检查 + 禁用 API 检查（17 文件 / 3,097 行）

**文件（`inspection/` 15 件 + 2 件外围）**：
- `inspection/ParamResolveInspections.kt`(335) · `SqlInspectionText.kt`(332) · `MapperSqlElementSupport.kt`(239) · `ParamResolveRules.kt`(169) · `ResultMapDialectOgnlInspections.kt`(134) · `SqlInspectionRule.kt`(110) · `InjectionAndParamInspections.kt`(109) · `MapperSqlInspectionBase.kt`(120) · `NavigationFixes.kt`(85) · `BannedApiRuleManager.kt`(223) · `BannedApiProjectScanner.kt`(150) · `BannedApiScanReport.kt`(131) · `BannedApiMatcher.kt`(131) · `BannedApiInspection.kt`(91) · `BannedApiRule.kt`(55)
- 外围：`config/BannedApiConfigurable.kt`、`actions/ScanBannedApiUsagesAction.kt`

**注册 / 接线**：`plugin.xml` 新增 9 条 `<localInspection>`，shortName 依次 `BannedApi`、`SqlvDollarInjection`、`SqlvMissingParameter`、`SqlvResultMapProperty`、`SqlvDialectQuote`、`SqlvOgnlTautology`、`SqlvParamProperty`、`SqlvParamReference`、`SqlvMissingFragment`（displayName 走 `inspection.*.displayName` bundle 键）；`BannedApiConfigurable` 作设置页（`configurable` EP）。相关 bundle 键约 8+ 个（zh + en）。

**风险 / 前置动作**：
- ⚠️ `BannedApiProjectScanner` 是**全项目扫描**——第 46 轮审计已标红线，入 master 前**必须收窄为文件级**（或显式限时限范围）。
- 新测试类若文件名含 `Guard` / `SourceScanTest` 需按 `GuardSelfTestCoverageMetaGuardTest` 登记（见 `docs/LESSONS.md` L172）。
- 与 master 现有 `SqlLexer` 等无冲突（全新增包）。

**验收**：定向测试（`SqlInspectionText` 的独立 JUnit + inspection 单测）+ `GuardSelfTestCoverageMetaGuardTest` + gate CI 全绿；沙盒打开 demo 工程，9 条 inspection 在 Settings→Editor→Inspections 可见、可开关、能出提示。

**估工**：大（3k 行 + 9 个 EP + 设置页），建议独占 1 条 lane。

---

### 2️⃣ B · 一键环境体检 + 已知问题目录（6 文件 / 1,345 行）

**文件**：`diagnostic/EnvironmentCheckBounded.kt` · `EnvironmentCheckCollector.kt` · `EnvironmentCheckReport.kt` · `KnownIssueCatalog.kt` + 2 件 UI（在 `ui/insight/Insight*` 族或 settings 入口，接时确认）。

**能力**：数据源 / 方言 / Agent / 捕获 / 日志 5 项采集，全程只读：`getServiceIfCreated`（不拉起服务）、不执行 SQL、逐项超时（`EnvironmentCheckBounded`）；`KnownIssueCatalog` 内置 ui-001 / ui-002 真机日志特征规则。

**注册 / 接线**：设置页入口（settings 段 / 或菜单 action，接时按原分支照抄）+ 对应 bundle 键。

**风险**：低。实现有意克制，不依赖执行链。

**验收**：定向单测 + 沙盒一键体检出报告；无数据源/无 Agent 场景不抛异常（有界返回）。

**估工**：中。

---

### 3️⃣ G · 优化留痕 Markdown 导出（3 文件 / 510 行）

**文件**：`log/TraceDocExport.kt` · `share/format/TraceDocFormatter.kt` · `ui/SqlPreviewPanelTraceDoc.kt`

**能力**：从历史/日志条目导出「优化留痕」Markdown（SQL + 耗时 + EXPLAIN 快照；同一项目拿不到计划时**整份丢弃** fail-closed）。

**注册 / 接线**：历史面板/日志面板加导出入口（`ui/SqlPreviewPanelTraceDoc.kt` 挂到现有面板；可能要在 `SqlPreviewPanel.kt` 双改文件里加一行入口——最小冲突）。

**风险**：几乎为零（全新增文件）。仅入口那一行可能碰到 `SqlPreviewPanel.kt`。

**验收**：单测 `TraceDocFormatter`（有 EXPLAIN / 无 EXPLAIN 两种路径）+ 沙盒导出真实 md 文件。

**估工**：小。

---

### 4️⃣ K · 信创多方言体检 + 类型感知字面量渲染（8 文件 / 1,335 行）

**文件**：`sql/MultiDialectRenderPlan.kt`(508) · `sql/TypedLiteralRenderer.kt`(245) · `sql/DialectFunctionCatalog.kt` · `sql/SqlKeywordSuggest.kt` · `util/ColumnFieldTrace.kt` · `util/ColumnOrderings.kt` · `util/ObExplainPlanTextParser.kt` · `util/SqlSizeGuard.kt`

**能力**：一次输入逐方言渲染 + 差异清单（信创兼容体检）；`TypedLiteralRenderer` 按 Java 类型 / JDBC 类型 / ParamKind × 方言出字面量（治 ORA-01722 类）；`SqlKeywordSuggest` 编辑距离纠错；`SqlSizeGuard` 超大 SQL 护栏。

**注册 / 接线**：纯函数、零 IDE 依赖，可先进 `testFast`；UI 入口在后续批次接（按原分支 `ui/SqlPreviewPanelOptimization.kt` 等，属 D 组 UI，接时再评）。

**风险**：低（纯函数）；`TypedLiteralRenderer` 要与 master 现有 `ParamQuote`/`PreQuotedLiteral` 对齐口径（不要直接替换，先并列/仅新路径用）。

**验收**：纯单测全绿 + `testFast`；对 Oracle 数字列的回填值给出正确字面量（回归用例）。

**估工**：中。

---

### 5️⃣ J · 状态栏常驻入口 + 工程级首用引导（3 文件 / 518 行）

**文件**：`onboarding/SqlPreviewStatusBarWidget.kt` · `onboarding/MapperProjectPrimerActivity.kt` · `onboarding/OnboardingPrewarm.kt`

**注册 / 接线**：`plugin.xml` 1 个 `<statusBarWidgetFactory id="cn.song.mybatisplus.visualizer.status">`（insight 分支已有原文可抄）+ 1 个工程级 startup activity。

**风险**：低（1 个 EP；`MapperProjectPrimerActivity` 注意与 master 现有 `OnboardingAnchorTip`/`FirstCaptureGuide` 去重，别重复弹）。

**验收**：沙盒状态栏出现 widget、点击开日志面板；新工程首用引导只弹一次。

**估工**：小。

---

## 五、候补清单（批次 2 再评）

| 候补 | 规模 | 说明 |
|---|---|---|
| **C · 执行结果对比** | 10 / 892 | 无对手；需重接 `ComparisonExecutionPort`（执行链端口） |
| **H 两件** · `UpstreamVersionMonitor` + `VersionHighlights` | 296 | 低耦合高收益；只做这两件，不碰 `UpdateBackupStore` |
| **I 两件** · `ExplainTargetGuard`（50）+ `McpWritePathChain`（163） | 213 | 真报障链路修复；MCP 文件在双改名单，接线要重做 |
| **M** · `HistorySqlRerunner` + `SpatialLiteral` | 313 | 小而精，可顺带 |
| **F · XML 场景回归族** | 11 / 931 | 面向重度/回归用户 |
| **D · 语义分析族** | 21+1 / 2,510 | 偏重（822 行管理器），排后 |
| **N 例外** · `ExecutionErrorCategory` + `ExecutionErrorClassifier` | 109 | 真新增（错误分类学） |
| **L 例外** · `StateFileLastGood` | 少量 | 设置文件坏读保护 |

---

## 六、明确「不捞」清单（别再评估）

- **N 组 16 件 / 4,228 行**（巨型文件拆分重构）：master 功能等价（`paginationCountSql`/`collectConditionViews`/`injectOptimisticLockCondition` 等同名命中），捞它=从 master 巨型文件收割冲突。
- **L 组大部分**（`SettingsScenarioGroups`、`GutterGroupMultiSelect`、`SettingsLastGoodStartup`）：与 `config/PluginSettings.kt`（双改名单）强耦合；仅 `StateFileLastGood` 可单独评估。
- **E 组的 UI 半边 + `log/agent/*`**：依赖 agent 事件协议，`AgentManager`/`AgentEvent`/`AgentSessionSupport` 全在双改名单；纯逻辑层可先取。
- **H 组 `UpdateBackupStore`**：强依赖 `PluginUpdateRunner.downloadAndInstall` 接缝（双改名单）。
- **I 组 `ExternalTemplateRenderer`**：任意命令执行面 → 需独立安全裁决，不属「顺手捞」。
- **master 已有等价物**（不用再找）：`ExplainPlan*`（`history/ExplainPlanSnapshot`、`ui/ExplainPlanDialog`、`ExplainPlanDiff`、`util/ExplainIndexAdvisor`）、`RollbackSnapshot*`（`sql/rollback/RollbackSnapshotStore` + `RollbackSqlGenerator` + `ui/RollbackSqlDialog`）、达梦/金仓/瀚高/海量/金盘/GaussDB 方言、性能规则（`SqlPerfAnalyzer` + 22 条 `PerfRule`）、分享/诊断导出（`share/format/*`）、首捕引导（`log/FirstCaptureGuide`）。

---

## 七、`t-rollback-preexec` 的 `SqlScript*` 评估（本轮不捞）

**独有件**：`script/SqlScriptEngine.kt`(270) · `SqlScriptRunner.kt`(102) · `SqlScriptProjectState.kt`(115) · `SqlScriptManagerDialog.kt`(199) · `SqlScriptTemplates.kt`(107) + `src/main/java/.../script/api/*.java` 6 件（~11.4KB：`IEnv`/`SqlExecContext`/`SqlExecResult`/`SqlPreScript`/`SqlPostScript`/`SqlScriptLog`）≈ **1,254 行**。
**引入**：`0b935b205`、`db55aac74`（2026-11-14）。
**能力**：纯 Java 源码 + javac 内存编译 + MethodHandle 精确签名调用；编译产物按源码 hash 缓存；执行超时 + 线程中断（默认 5s）；classpath 只给插件自身 + JDK；三档作用域脚本链（GLOBAL → DATA_SOURCE → STATEMENT）；前置返回 false 软否决、编译失败/异常/超时前置硬阻断、后置仅记录；项目级独立持久化 `mp-sql-visualizer-script.xml`。
**master 有无**：无任何动态编译/脚本能力（`MethodHandle|ToolProvider|JavaCompiler` master = 0）。

**结论：本轮不捞（存疑/偏不值得）**，三条理由：
1. **功能面小、接线面大**：1.2k 行但要改 `config/PluginSettings.kt`、`PluginSettingsPanel*`、`ui/SqlPreviewPanelExecution.kt`、`log/LogToSqlPanel.kt`、`plugin.xml`、两个 bundle —— **8 个热点文件全在 55 双改名单**。
2. **安全面需独立裁决**：`SqlScriptEngine` KDoc 自认「沙箱仍无」，靠默认关 + 文案说明 + 全留痕兜底；属新增一类可执行入口。
3. **价值偏高阶**：建议先做静态的 A/B（编辑器检查 + 体检），再考虑动态脚本。

**如将来只捞一件**：`SqlScriptTemplates.kt`（107 行，纯逻辑零依赖，含「空脚本判定」可独立复用）。

---

## 八、捞取时必须带走的接缝（否则编译不过 / 功能不全）

1. **`plugin.xml`**（双改，要手改）：9 个 `<localInspection>`（A）、1 个 `<statusBarWidgetFactory>`（J）、`BannedApiConfigurable` 的 `configurable` EP、可选的 settings configurable（B）。
2. **message bundle**（双改文件，要手加键）：inspection displayName 8 个键 + B/J 的文案键（`MpSqlVisualizerBundle.properties` + `_zh.properties`，**两边都要加**，有 `BundleParityGuardTest` 之类守 parity）。
3. **`PluginSettings.State` 新字段**（A 的 BannedApi 规则存储、B 的体检项开关、H 的 lastHighlightedVersion 等）——`config/PluginSettings.kt` 在双改名单；master 有 `PluginSettingsPersistenceTest` 之类校验，新字段要带默认值。
4. **元守卫登记**：新增文件名含 `Guard` 或以 `SourceScanTest` 结尾的测试类 → 同提交登记进 `GuardSelfTestCoverageMetaGuardTest.GUARD_CLASSES`（`docs/LESSONS.md` L172）。
5. **冲突热点先看** §二 的 55 个 `src/main` 双改文件；每次只动最小行数（如 G 只需在 `SqlPreviewPanel.kt` 加一行入口）。
6. **不要把 `t-sql-insight` 的 `GiantFileBudgetTest` / 拆分搬迁一并带进来**（N 组）。

---

## 九、建议实施顺序（批次）

| 批次 | 内容 | 理由 |
|---|---|---|
| **批次 1** | A + B + G | 三块价值最高、都不碰执行链；G 几乎零冲突可先落 |
| **批次 2** | K + J | K 纯函数可独立进 testFast；J 一个 EP |
| **批次 3** | 候补（C / H两件 / I两件 / M / F / D / N例外 / L例外） | 按用户拍板挑 |

每批：新 lane 分支/工作树 → 定向测试 + `GuardSelfTestCoverageMetaGuardTest` → 集成到 `integration/T-SqlInsightSalvage`（或用户指定的集成分支）→ gate CI 全绿 → 回填本册 §实施记录。

**明确不做（本轮）**：不合 `t-sql-insight` 整支、不删 `t-sql-insight` / `t-rollback-preexec` 分支、不改 master、不碰 `plugin.xml` 以外双改文件之外的已有逻辑。

---

## 十、下一步（待用户拍板）

- [ ] 是否开工？何时开工？
- [ ] 选哪些模块（建议批次 1 = A+B+G）？
- [ ] 集成分支命名（建议 `integration/T-SqlInsightSalvage`）？
- [ ] `t-sql-insight` / `t-rollback-preexec` 两条老线：保持保留，还是备份后删除？（建议保留到捞完为止）

---

## 十一、证据索引（可复算）

- 独有文件判定：`git diff --diff-filter=A --name-only 906039f29 origin/t-sql-insight | grep '^src/main/.*\.kt$'` → 131；逐个 `git cat-file -e master:$f` → 剩 130（唯一命中 `execute/ExecFileWriteMetrics.kt`）。
- 行数：逐文件 `git show origin/t-sql-insight:<f> | wc -l` 求和 = 19,718。
- "master 完全没有" 断言（`git grep -l <词> master -- src/main | wc -l` 全 0）：`LocalInspectionTool`、`localInspection`、`SqlInspection`、`EnvironmentCheck`、`环境检查`、`Scenario`、`baselineSql`/`candidateSql`、`OTLP`、`spanId`、`SqlSemanticAnalyzer`、`SqlOptimizationAdvisor`、`SqlObjectUsageAnalyzer`、`ProjectSqlUsageService`、`SqlSchemaDiffer`、`TraceDocExport`、`TraceDocFormatter`、`XmlScenarioMatrix`、`KnownIssueCatalog`、`VersionHighlights`、`UpstreamVersionMonitor`、`pom.properties`、`UpdateBackupStore`、`McpWritePathChain`、`ExternalTemplateRenderer`、`ExplainTargetGuard`、`MapperProjectPrimer`、`SqlPreviewStatusBarWidget`、`statusBarWidgetFactory`、`DialectFunctionCatalog`、`MultiDialectRenderPlan`、`TypedLiteralRenderer`、`SqlKeywordSuggest`、`ColumnFieldTrace`、`ColumnOrderings`、`ObExplainPlanTextParser`、`SqlSizeGuard`、`StateFileLastGood`、`SettingsScenarioGroups`、`GutterGroupMultiSelect`、`HistorySqlRerunner`、`SpatialLiteral`、`STGeomFromText`、`信创`/`兼容性体检`。
- "master 已有等价物" 反证：`git grep -n "paginationCountSql\|collectConditionViews\|injectOptimisticLockCondition" master -- src/main` 命中 `ui/SqlPreviewService.kt:1890/1919/1938`。
- 引入 commit（`git log --diff-filter=A -1 origin/t-sql-insight -- <file>`）：`09fc08f9d` 编辑器内 SQL 检查首批五条规则（11-01）、`8e93ac176` 一键环境体检（10-31）、`da4d0d566` 优化留痕导出（10-31）、`cb3cc9de0` 保留 NULL 语义的结果比较（10-17）、`e08f60923` SQL 洞察作用域分析（10-17）、`c30573869` 请求/事务控制事件诊断模型（10-17）、`8c748e9af` XML 渲染解释 + 只读场景快照（10-17）、`b65cc42f6` 状态栏常驻入口 + 预热（11-01）、`51e4d52c7` 升级后一次性版本亮点（10-31）、`370116a1a` 外部模板钩子核心（10-31）。
- `SqlScript*` 引入：`0b935b205`（2026-11-14）、`db55aac74`（2026-11-14）。
