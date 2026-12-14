---
name: project-panorama-r46-branch-topology-20261127
description: 第四十六轮全分支全景审计的四条结构性结论——D220 二选一作废（dev 与 insight 同源分叉、insight
  是超集方向）、合流顺序硬约束 route→PEV→insight、route 双改实测为 0、tag 缺位是可发现性根因
metadata:
  node_type: memory
  type: project
  originSessionId: sess_9cdd793c-0e1a-4cd9-a5d7-8b07b8ee10b6
---

# 第四十六轮全景审计：分支拓扑与合流顺序（2026-11-27）

产物：`docs/调研报告/20261127-2045-全分支功能全景审计与持续演进-第四十六轮调研报告.md` + `docs/开发计划/20261127-2045-第四十六轮全景审计与持续演进-开发计划.md`（新占 **D265~D270 / V252**；**D264 已被并行册 `20261127-2050-T-WrapperToolCrossMethod` 占用**）。提交 `a9408a8`（初版）+ `23e3c26`（候选校验修正）。

## 一、D220「dev 还是 insight 二选一」作废

用 `git ls-tree -r <ref> -- src/main` 导出 blob 哈希做集合运算（比逐文件 diff 硬）：

- dev 的 **757** 个 `src/main` 文件 vs insight 同名文件 → **identical=658 / differs=78 / missing=21**（**86.9% 逐字节相同**）
- `comm -12 <dev 独有> <insight 独有>` = **150**；`comm -23` = **0** → **dev 相对 master 的每个独有文件 insight 都改过，dev 没有 insight 之外的独立产出**
- dev 有而 insight 无的 21 个文件 **21/21 在 master 已存在**（`git cat-file -e` 逐个断言）——都是 11-17 后进 master 的新能力（`ui/standalone/` 8 件、`log/NplusOne*` 4 件等）。根因：insight 的 merge-base 停在 **11-16 23:52**，比 dev 的 **11-17 01:19** 早一天
- `inspection/` 15 件、`diagnostic/` 5 件在 dev 与 insight **逐字节完全相同**（同一批工作被两条分支各自吸收，不是两条技术路线）

**insight 相对 master 新增 130 个文件 = 69 个 dev 也有 + 61 个 insight 独占**。三块独占能力（实测 six 件全为成品、TODO/FIXME=0、全部显式触发 + 有界预算）：
- **执行结果对比**：`execute/{ResultComparisonService,SqlResultComparison,ProjectResultComparison,RemoteSqlComparisonBridge,ComparisonTargetSession,SqlResultCollector,SqlComparisonRequest}` + `ui/SqlPreviewPanelResultComparison` + `ui/insight/Comparison*`
- **请求追踪与基线**：`log/agent/{RequestEvent,TransactionEvent,AgentCaptureState}` + `log/insight/` 8 件（`RequestBaseline`/`RequestTraceStore`/`PreviewExecutionMatcher`/`RequestSqlBudget`…）+ `share/OfflineTraceImport`
- **SQL 语义分析与优化**：`sql/insight/` 6 件（`SqlSemanticAnalyzer` 822 行 / `SqlOptimizationAdvisor` / `SqlSchemaDiffer` / `SqlObjectUsageAnalyzer` / `ProjectSqlUsageService` / `AnalysisMetadataBinding`）

→ **改为「按冲突成本与能力缺口分批吸收」，insight 优先。**

## 二、合流顺序硬约束：route → PEV → insight → dev（若需）→ rollback（单独窗口）

**route 相对当前 master 的 `src/main` 双改文件实测 = 0**（`comm -12` 空集，merge-base `27c81e860`，route 仅落后 5 笔）——78 版盘点的「冲突面 22 文件」是用 `git merge-tree` 的 `changed in both` 口径，本轮用更窄的「双改源码文件」口径。**合流预演仍须重跑 merge-tree（机械读数≠行为级冲突）。**

**insight 也没有 route 的 24 项安全修复**：三标志物零命中（`setReadOnly` / `MAX_PARSE_DEPTH` / `util/BoundedRegex.kt` 文件不存在）；route 侧 `setReadOnly` 命中 2 文件、`Ognl.kt` 里 `MAX_PARSE_DEPTH` 3 处、`BoundedRegex.kt` 存在。

**insight 机械冲突面实测**（子代理补测）：
```
git merge-tree 906039f2 origin/master origin/t-sql-insight | grep -c "^changed in both"  → 56
git merge-tree --write-tree --name-only … | grep -c "^CONFLICT"                            → 33
```
56 = `src/main` 30 + `src/test` 9 + `docs` 11 + `sub-projects` 2 + 根级 4；**33 才是真冲突**。点名核实的 19 个核心文件全部命中 both-changed（`SqlLogPanel` / `DataSourceSelectorResults` / `SqlPreviewPanel*` 五个等）。**先对齐再挑文件，不要 cherry-pick**——master 侧 11-17 后已把 `SqlLogPanel` 委托给 `SqlLogPanelRefresh`。

**route 一支 = 三支全部**：`comm -13` 三支结果全空；99 文件 × 3 支 blob 比对 identical=89 / differs=32（全是 route 超集）/ missing=0。逐支合反而重演 route 已裁决的 8 处冲突。合 route 的三个前置：① 补 `:engine-jar:compileKotlin` 的 `SqlPerfAnalyzer` 投影；② 解 LESSONS 二次撞号（route 五条已重编 L115~L119，master 本轮又新增 L115）；③ 重跑 `DialectTableIsolationConcurrentTest`（route 往 `DialectRegistry` 加了 10 个单例）。

## 三、PEV 与 D260 是并行互补，不是同一方案

PEV（`t-pev-absorb` 一支即可，另两支已被它吸收）零新增设置项、零 tab 改造、`explainStructuredRender` 仍 false、8 个 src 文件 master 一次没动。它新增 `ExplainTextPlanTree`(586) / `ExplainPlanStats`(128) / `VisualizeExplainPlanAction`(140，含 **DML+ANALYZE 拦截**)。

**D260 的前提被仓内文案推翻**：`MpSqlVisualizerBundle_zh.properties:812-813` 原文「默认关闭……**表格形态交互经验收评估不如原生控制台**」（2026-10-06 D67 用户实测结论）+ `PluginSettings.kt:632-636` 记 R45 定案「维持默认关」。**D260 是推翻两次既有定案，须以 PEV 真机截图（img6-2/img5-3/img9-16）作止损证据。**

## 四、其它已核实的事实

- **`rollback` 只差验收**：P0~P7 全落地（28 文件 +2856 行，全量 **9699 例 0 失败**，CI 三轮 15 绿），缺 runIde 真机全链 + 3 个功能缺口（原生控制台提交不采快照 / 历史不能直接执行 / 语句级脚本不持久化）。合流成本三族最高（495 笔落后、10 双改、`SqlPreviewPanelExecution.kt` +480 行）。
- **k2j 无积压**：锚点 `f06828c2d`（11-26 15:44）后 master 前进 45 笔 ≈ 1 天产量，历史 3~6 天/轮共 181 轮。⚠️ T-SyncK2JMaster181 自述事故：作业期间仓库被远端重新 clone，25 笔提交永久丢失且 reflog 零 dangling——**k2j 的 1227 笔独有数不可作工作量估算**。
- **可发现性**：`mybatis sql` 12/157、`sql visualizer` 1/64（第 8 窗）、`hql preview` 1/1、`goldendb` 3/3、`ibatis sql` 8/10、`panwei` 未命中；**`mybatis` 退化到 63/249**（39~48 位全是 1,070~11,660 下载的中小盘互挤，泛词排序以名称文本匹配为主，改名红利只在精确词面兑现）；长尾：`mcp` **210/383**、`sql generator` 112/303、`sql log` 91/158、`ai sql` 36/104、`wrapper` 26/100。
- **tag 缺位是可见度根因**：我方 9 个 tag（Code Editing/Code Quality/Code Tools/Database/Debugging/Framework/Inspection/JEE/XML）**无一个 AI/MCP 相关**，而描述正文 MCP 出现 6 次、AI 7 次。对照：32766 与 18661 都挂 `AI` tag（id=286、`privileged:false` 可自助勾选），CHP 9837 没挂（147 万下载不需要）。
- **零票第 2 窗**：`votes:{}`；对照 SQLite Lens 2 票、Hibernate Debugger 1 票、MyBatiSuite 1 票**都在列表端带星级 → 1 票就够**。
- **CHP 三天三版**（3.7.0@11-23 / 3.7.1@11-24 / **3.7.2@11-27**），三版**全在 Mapper XML 格式化、AI 侧零变化**——修正 r45「AI 三线并进」的定性。且**修了三版仍被报**：`#1130`（11-26 open）「新版的 xml 变成不换行的了？」、`#1129`「能出现这么长一排」「关键词能被格式化成一列」。CHP 软肋＝EDT 冻结（`#1128` Freeze 61s、`#1118` 105s）+ `CachedValue` 误用（`#1126`）。
- **`update.json` 又落后一拍**：正式版 `2026.11.27` 已发（10:16）但 update.json 停在 `2026.11.27-beta.1`——D211 复发，按 AGENTS.md §7 只登记不改。

## 五、车道实证的方法学要点

- **`searchPlugins` 的 `max` 上限是 24**（`max=25` 起 400 `Invalid max value`），全量位次必须 `offset` 分页步长 24。r45 记的「157/250」是 `total` 字段。
- **`comments` 端点可用**，分页参数是 **`page`** 不是 `offset`（用 offset 恒返回同一批）。**推翻 r45「API 无评论端点、只能二手转述」**——本轮全部痛点为一手原文。
- **`meanRating` 是随站点票池浮动的全局常量**（4.06327→4.06345，8 插件读数逐字相同），硬编码会漂。
- 我方言义分析/使用分析的设计口径天然避开 r45「不做全项目扫描」红线：`ProjectSqlUsageService` KDoc 明写 `No service registration, persistent index or library traversal`。

关联 [[reference-jsqlparser-dialect-capability]]｜[[reference-competitor-sql-transpiler-and-impact-graph]]｜[[feedback-internal-docs-location]]｜[[project-competitive-r45-chp-threat-shift-20261126]]｜[[project-pending-plans]]。
