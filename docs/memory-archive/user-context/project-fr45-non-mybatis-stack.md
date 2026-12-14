---
name: project-fr45-non-mybatis-stack
description: FR-0045（非 MyBatis 技术栈六项能力）裁决结论与四项实施状态——六项里两项早已交付（用户版本卡在两批交付之间）、四项已落
  t-fr45-integration（未合 master）；含 P-1 达梦真机读数推翻「多结果集」前提
metadata:
  node_type: memory
  type: project
  originSessionId: sess_dcd2ff4a-bd81-478b-9c1e-ead80601f0e7
---

# FR-0045 非 MyBatis 技术栈六项能力（2026-10-31）

需求方环境：Spring Boot 2.5.15 + JDK 8 + Spring JDBC + **自研 `<sqls>/<sql id>` 模板**（FreeMarker、`:命名参数`，`#{}` 与 `<mapper namespace>` 各 0 处）+ 达梦 DM8，IDEA 2026.1.3 / 插件 **v2026.10.28**。

## 裁决：六项里两项早已交付

- **第 1 项 Spring JdbcTemplate 日志还原 = M47 已交付**（`71f9cc8a` 2026-08-24，随 2026-09-02 大版本发行）。`log/JdbcTemplateLogParser.kt` 的 `SQL_ACTION_PATTERN` / `PARAM_LINE_PATTERN` 与用户贴的两行日志**逐字段吻合**；用户建议的三条设计（线程配对、缺参数留 `?`、时间窗冲刷）分别由 `LogThreadRouter` 线程分桶、`LogSqlRestorer.restore` 保留剩余 `?`、静默 1s settle 实现；四条消费链（EP / 兜底桥 / `sqlv_render_logs` / 日志转 SQL）全通、`logJdbcEnabled` 默认开。**用户没感知不是功能缺失**。
- **第 5 项调用点回溯已交付，但达梦当时是结构性盲区**：StackHoverUi（2026-10-07 交付、随 v2026.10.13）、StackBizFrame（2026-10-29）、CaptureCatchAll（2026-10-30）。DM 此前不在 `StatementWeaver.SPECS`，connect 面又因 VerifyError 被 T-ConnCastSafety 撤出 ⇒ 增强捕获对 DM 不可用；attach 兜底（`CatchAllMatcher`）才覆盖未知驱动。
- 用户「SELECT 结果比较已做、限 100 行」是误解：仓内两处「对比」都是 **SQL 文本 diff**（`showSqlDiff` / `CompareSelectedAction`），`HARD_MAX_RESULTS=100` 是 MCP 历史搜索的条数上限。

## 四项实施（分支 `t-fr45-integration`，未合 master）

| 任务 | 内容 | 关键落点 |
|---|---|---|
| T-Fr45DmGuard | 4b 非 SQL 数据源早拒 + 4a 达梦 EXPLAIN 修正 | `mcp/ExplainTargetGuard.kt`、`McpToolErrors.NOT_A_SQL_DATASOURCE`、`sql/ExplainSupport.kt` DM 条目 |
| T-TraceDocExport | 六段式留痕 Markdown + 两处出口 + TEXT 档计划落历史 | `share/format/TraceDocFormatter.kt`、`log/TraceDocExport.kt`、`ExplainPlanSnapshot` 文本 payload |
| T-TemplateHook | 外部模板渲染器 hook（默认关） | `mcp/ExternalTemplateRenderer.kt`、`McpSourceLocator` 两挂点、`config/ExternalTemplateSettings.kt` |
| T-BannedApiCheck | 插件首个 `LocalInspectionTool` + 设置页 + 存量统计 | `inspection/` 包 6 类、`plugin.xml` 的 `localInspection` EP |

## P-1 达梦真机读数（推翻了计划前提，最值得记住的一条）

实测装置：DBX 在册 DM8 `114.66.55.245:20096` + 仓内 `DmJdbcDriver18-8.1.3.140`，服务端 DM DBMS 8.1.3.12，裸 JDBC 探针（`F:\code\Java\Gitee\SongRenShuo\_fr45_probe\`，仓外）。

- **`EXPLAIN <sql>` 在 DM8 上不返回结果集**：`executeQuery` 得 0 列 0 行；`execute()` 得 `isResultSet=false, updateCount=0`，`getMoreResults()` 随即 `-1`（无第二结果集）。
- **`EXPLAIN FOR <sql>` 才返回 19 列结构化计划表**（`PLAN_ID, PLAN_NAME, CREATE_TIME, LEVEL_ID, OPERATION, TAB_NAME, IDX_NAME, SCAN_TYPE, SCAN_RANGE, ROW_NUMS, BYTES, COST, CPU_COST, IO_COST, FILTER, JOIN_COND, ADVICE_INFO, PSTART, PSTOP`），SELECT 与 `DELETE … WHERE 1=0` 均 4 行。
- ⇒ 「计划正文为空、只剩 `dialect: DM（达梦）`」的**真因是模板语句用错**，与多结果集/宽容通道无关，加 `channelNote` 救不回来。旧证据「DM 返回 `#NSET2` 计划文本」来自 **DBX 通道**，对 MCP 裸 JDBC 链不成立。
- 修法＝`ExplainSupport` DM 条目改 `EXPLAIN FOR {sql}` + 档位 `TEXT → TABLE`（TABLE 顺带解锁计划落历史与结构化面板通道；下游六处消费点逐一核查均只降级不崩）。
- **4c 函数矩阵顺带复验**：`LISTAGG`/`WM_CONCAT`/`IFNULL`/`DATE_FORMAT`/`NOW()`/`LIMIT`/`LIMIT 0,1`/`ROWNUM`/`||` 全部成立；`GROUP_CONCAT` → **-2207**、反引号 → **-2007**，与用户实测逐字一致；表不存在 → -2106。落点（证据化代码表 vs 文档站）**仍待拍板**。

**How to apply**：给国产库补 EXPLAIN 支持时，别信「某通道返回过计划文本」——不同通道（DBX / IDE remote JDBC / 裸驱动）结果集形态可以完全不同，必须按**目标通道**实测；差一个 `FOR` 关键字就等于整条链无声失效。

## 真机走查结论（2026-10-31，主控亲自 GUI）

- **4b 已闭环**：真 IDE MCP 链（262 沙盒 64350）上 `sqlv_explain` 对 `jdbc:redis://` 源返回 `[NOT_A_SQL_DATASOURCE]`，只带子协议不含凭据；对照组关系型源不被拦（放行到真实建连，失败在沙盒 `RemoteJdbcServer` 起不来＝平台环境限制）。
- **禁用 API 页**：结构/落盘/回填均正常；级别 error 后 `dao.batchAdd()` 整段变红 + 右上角红色错误徽标 1，同文件另一处调用保持正常着色。
- **外部 SQL 模板页**：端到端渲染自研 `<sqls>/<sql id>` 模板成功（`sourceType: external template (sql#findByPlanYear)`）。
- **抓出并修掉真缺陷 UI-045-01**：Windows 命令行把 `paramsJson` 的双引号吃掉（用户脚本收到 `{planYear:2026}`），修法见 [[pitfall-sandbox-gui-automation-focus-and-argv]]。
- 事故：一次自动化按键误落在录制中的日常 IDE 上，已只对该窗口发 Esc 关闭并复查复原。

## 收口与验收位现状（2026-10-31）

- 分支 `t-fr45-integration`（从 `4cd4ac35` 起 27 笔），**未合 master、未 push**；主工作树（录制中）全程零触碰。
- 门禁：定向合并态 382/0；全量 `testShards` **8595/0/0/11**（加真机用例后 +2 跳过；首轮 8592/0/0/9）；`verifyGate` **3/3 Compatible**（243/253/262）。**加测试类会让分片器按用例数重新切片、换邻居**——加类后首轮 shard4 冒出 9 红（Spring `SpringContextSchemaInjector` 的 `AlreadyDisposedException`，与本券零交集），三条证据判抖动（同代码前轮 0 失败、三组类单独 16/0、`--rerun-tasks` 整轮全绿）。**加/删测试类后必须整轮复跑，别拿单轮红判回归。**
- **4a 真机闭环**：新增 `mcp/DmExplainRealEngineTest`（外部实例模式，与 `DialectDockerVerificationTest` 同款 `-Dmpvs.dialect.*` 协议，缺省跳过）——把插件**渲染产物**交给真 DM8 执行，断言 19 列 + 含 `OPERATION`/`COST` + 正文非空，并用「裸 `EXPLAIN` 列数为 0」作根因钉子（形态若变，这条独立变红）。实跑 3/3 PASS 0 跳过；无属性 2 跳过。⇒ 4a 只剩 IDE remote JDBC 传输层（平台 `McpDbExecutor`）未验。
- **4b 只能手工验**：`NOT_A_SQL_DATASOURCE` 的决策与接线位置有纯逻辑 14 例 + 源码顺序守卫，但 IDE 链需要沙盒里挂真 redis 数据源——**测试里造不出来**（既有结论 `pitfall-das-seed-model-quarantined`：DAS 数据源模型不能手写 seed）。配方已写进主册 §8.5（沙盒装 redis JDBC 驱动 → 建 `jdbc:redis://` 源 → `mpsv-mcp-test.mjs call sqlv_explain` → 期望结构化拒绝且不含凭据；对照组换 MySQL 源应正常）。
- **文档站已同步**（兄弟仓 `mybatis-plus-sql-visualizer-docs` 提交 `289a5f1`，**未 push**）：`features/mcp` 新增「错误码」节（12 码含两个新码）+ explain/render_sql 行订正；`features/wrapper-preview` 达梦改 `EXPLAIN FOR`（19 列）并补「裸 EXPLAIN 不返回结果集」+ 达梦并入表格族 + TEXT 档现在也落盘的隐私提示；`guide/configuration` 新增「禁用 API」「外部 SQL 模板」两节。中英同步，`check-en-parity.mjs` + `vitepress build` 通过，插件侧 `DialectDocTableGuardTest` 仍绿。
- 两个拍板项已按惯例补立独立册（`20261031-0130-T-TemplateHook-…` / `-T-BannedApiCheck-…`）并登记索引。

相关：[[project-xc-dialects3-research]]、[[reference-dbx-test-databases-inventory]]、[[pitfall-new-capability-hits-repo-wide-convention-guards]]、[[project-pending-plans]]、[[pitfall-das-seed-model-quarantined]]。
