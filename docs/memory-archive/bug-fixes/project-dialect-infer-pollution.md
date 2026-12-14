---
name: project-dialect-infer-pollution
description: T-DialectInferPollution（20261024 W7~W12 全实施，ab97d69e/427484a8/e813042a/f2050329/540125bb 未 push）——执行计划取源被 last-used/模块学习陈旧证据污染致跨模块错源执行 + 排队执行意图卡死；修法=闸门重渲染自动重提交/模块学习归属冲突不猜/表归属路由/排队自有 15s 结算/缓存热度判定；后继 T-ExplainFailUx 已实施（020bfc39：WRONG_TARGET 就地引导 + 数据源下拉工具栏 + 换源自动重试）
metadata:
  node_type: memory
  type: project
  originSessionId: session_b380d49669e298cff6e310c72afca927
---

# T-DialectInferPollution：执行计划取源污染与失败呈现（20261024 W7~W12 已实施，未 push）

用户真机（日常 IDEA 2026.2，**装的是刚打包的正式版，含 T-ExplainPwdPrompt 全部修复**——我曾误判成
「beta.3 不含修复」，被用户当场纠正，随后 javap 在役 jar 证实 `lastUsedExplainDataSource`/`askPassword`/
`classifyExplainFailure` 全在）连续五轮实测，同一族缺陷逐轮变形：

| 轮 | 提交 | 用户看到的现象 | 修法 |
|---|---|---|---|
| W7 | `ab97d69e` | 点执行计划先弹方言重渲染红条、要再点一次 | 闸门 `AUTO_RERENDER_REQUIRED` 重渲染成功后**自动重提交一次**（`rerendered` 参数防循环，`allowDataSourcePrompt=false`） |
| W8 | `ab97d69e` | 弹「未绑定数据源」红字（面板明明有 last-used） | 直送链（PreviewSideQuery 旁路）取源接 last-used 回落 |
| W9 | `427484a8` | `mp_demo.wms_inventory_jar_demo doesn't exist`（jar-model demo 模块无学习条目） | 取源统一 `explainFallbackDataSource(project, moduleKey)`：模块学习优先；学习与 last-used **冲突不猜**（返 null 引导选择） |
| W10 | `e813042a` | `mp_demo.order_entity doesn't exist`（学习=last-used 一致但都陈旧） | **表归属路由** `DatabaseSchemaResolver.cachedOwnerIndexes`（只读 metaCache，零内省零连接）：候选不持有而唯一其他源持有→自动路由；多源→冲突引导；零命中→保持候选 |
| W11 | `f2050329` | 点「执行 SQL」永久「执行中…」 | `PrepareSingleFlightGate.expirePendingExecute`：排队意图**自有 15s 结算**（只 BLOCKED 排队位，门与 owner 链不动）；闸门三分支补 INFO 打点（此前零打点＝排障盲区） |
| W12 | `f2050329`+`540125bb` | 缓存热仍错源执行 | `cacheHasAnyTable` 缓存热度判定：热且无源持有→引导选择（确证不在）；全冷才保持候选（诚实降级） |

**根因收敛法（复用价值高）**：把 `DialectDecisionEngine.decide` 的七类证据源逐一对照用户环境值排除，
最后只剩 `BOUND_DATASOURCE`（面板 last-used/绑定记忆）——用户竞品 DBX 调研期间 last-used 停在
`dbx_test@114.66.55.245`（PostgreSQL），而 BOUND_DATASOURCE 是引擎里的 STRONG 证据
（T-DialectStatusLiveRefresh 方案 B 设计使然）⇒ MySQL 预览被按 PG 渲染。日志时序实证方言摆动
（11:22:58 PG / 11:23:13 MySQL / 11:23:31 PG）。

**读数**：定向 5 类 **38/0/0/0**（Guard 11 + PrepareGatePendingTimeout 3 + Classifier 8 + Fallback 6 +
PreviewSideQuery 10，XML 判例数已核）；反向逐条：W8 摘回落 1 红、W9 摘冲突分支 1 红、W10 真删
`cachedOwnerIndexes` 1 红、W11 删 `expirePendingExecute` → **生产编译失败**（调用点直接红，强于测试红）。

**P2 未做（根治）**：last-used 变化后预览文本**不自动重渲染**（要动生命周期编排，须单独立项）。

## 四条教训（本轮新增，通用）

1. **提交必须复核残留 + 提交态编译**：W11/W12 首笔 `f2050329` 漏 `git add DatabaseSchemaResolver.kt`
   （W12 的 `cacheHasAnyTable` 定义所在）⇒ 提交态编译不过，靠 `540125bb` 补。「每完成可提交的就立即提交」
   须配「提交后 `git status` 复核 + `compileKotlin` 验提交态」。
2. **源码形守卫先 grep 文件归属再写**：本轮三次守卫指错文件（Timer 在 `DataSourceSelectorResults` 而非
   `SqlPreviewPanelExecution`；`cachedOwnerIndexes` 在 `DataSourceSelector` 而非 Execution）——全是凭记忆写路径。
3. **同一族缺陷会逐轮变形**：last-used 错源 → 学习错源 → 双证据一致但陈旧 → 缓存冷/热分野。根治靠引入
   **更强的事实源**（表归属/缓存热度），而不是继续给弱证据打补丁。
4. **探针纪律再证**：`false &&` 式哑探针骗不过源码形守卫（W5/W10 两次实证），必须**真删符号**才见红。

## 后继：T-ExplainFailUx ✅ 已实施（`020bfc39` W1~W3 + `29f3e4b2` W4，未 push）+ T-ExplainSwitchNative ✅ W5~W10（`54f7d784`/`7e88ade4`）

用户验收 W12 后提两条体验诉求（原话）：「这种情况就不应该弹窗了吧 应该直接是第二个图 引导用户更换数据源」
「这个 sql 窗口的原生工具栏能不能默认就显示 这样用户知道接下来要用的数据源是哪个 减少误解」「注意当数据源
插件不可用时要降级的」。**W1~W3 已全部实施**：WRONG_TARGET 失败档（表不在当前源不弹模态、就地引导换源）+
数据源下拉工具栏（插件不可用降级纯文本）+ 换源自动重试；定向 45/0/0/0、反向三条各恰 1 红。
**W4 追加**：用户实测「为什么我需要选两次数据源」——根因是 `forceChoose=true` 的语义恰是「强制弹平台
选择器」，改 `preferredRunnerName` 按名直选；下拉=快速通道、按钮=IDEA 原生选择器（用户明确偏好）。
完整根因/实施/未验边界见 [[project-explain-fail-ux]]。

## 验收边界（诚实）

W7~W12 只有 headless 定向+反向读数；**用户逐轮真机复验每次都发现下一形态**（本轮已逐条修）。最终体验面
验收交用户。沙盒复验期间 IDE 两次「起来即退」经日志确认是**正常关闭**（`IDE SHUTDOWN` + `Watcher terminated
with exit code 0`，无崩溃痕迹，用户自己关的）；用户后明确「沙盒我自己启动」，命令
`powershell -File .local\start-explain-pwd-ui.ps1`。相关 [[project-explain-pwd-prompt]]、
[[pitfall-sandbox-jar-staleness-and-window-enum]]、[[project-pending-plans]]。
