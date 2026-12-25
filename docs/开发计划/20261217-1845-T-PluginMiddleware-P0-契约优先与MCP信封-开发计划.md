# T-PluginMiddleware · P0 契约优先（D1）+ MCP 信封统一（D3）— 开发计划（原版仓侧）

- 立项：2026-12-17 18:45（Asia/Shanghai）
- 依据：移植仓 `openidea-mybatis-plus-sql-visualizer` 的 `docs/调研报告/20261217-1638-idea与openidea插件中间层转换层-调研报告.md` §6.1 P0、§8.2（D1–D4 推荐）
- 用户拍板：2026-12-17 18:34「可以按照推荐」——本仓集成分支 `integration/T-PluginMiddleware`，子智能体从集成工作树再开车道，主控合流到集成分支、双端推送、CI 绿；**已合入 master**（2026-12-18，merge `19fd95ca1`）
- 范围：**原版仓侧 P0（契约家 O1 + 文档口径订正）+ D3（O2 MCP 信封）+ P0-3 原版侧对拍 runner**

## 决策落位

- **D1**：契约唯一真相放本仓 `contracts/`（README、`contract.json` contractVersion=1、`render.schema.json` 描述 `EngineApi` 现状、`mcp/tools.json` + 12 份 schema、`fixtures/parity.jsonl`）；移植仓 vendor 快照 + `contract.lock`（源 commit + sha256）。
- **D3**：MCP 工具结果统一信封 `{ok, confidence, data?, error?}`（出参 camelCase），**`data.text` 逐字保留旧文本**一版兼容；错误码小写，大写旧码进 `aliases`；补第 12 个工具 `sqlv_index_stats` 返回 `{ok:false, confidence:"unresolved", error:{code:"unsupported", ...}}`；输入参数名保持现状（不改调用方）。
- **D4**：上游 `#9517` 评论只起草不发（移植仓侧起草）。

## 车道

| 车道 | 分支 | 负责文件 | 交付 |
| --- | --- | --- | --- |
| O1 契约家 | `lane/mw-contracts` | `contracts/**` + 原版侧 parity runner 测试 | 契约目录 + 12 份 MCP schema + parity fixtures + runner（走 `EngineApi`） |
| O2 MCP 信封 | `lane/mw-mcp-envelope` | `src/main/kotlin/**/mcp/**`、messages、`src/test/kotlin/**/mcp/**` | 信封适配 + 错误 aliases + confidence + 第 12 工具 + 测试 |

## 文档口径订正（P0-4）

- `docs/架构设计/01-项目架构总览.md` 测试类数 1,137 → 1,170（2026-12-17 实测，标注统计日期）。

## 验收

- 定向测试绿 + `GuardSelfTestCoverageMetaGuardTest` 绿（新增测试类命中守卫命名规则须登记）
- 集成分支推送 GitHub + Gitee，`build-plugin.yml` mode=gate 绿；**已合入 master**（2026-12-18，merge `19fd95ca1`）

## 实施记录（2026-12-17）

- **集成分支**：`integration/T-PluginMiddleware`（计划提交 `51fd196b9`；**已合入 master**——2026-12-18，merge `19fd95ca1`）
- **车道合入**：`lane/mw-contracts` `af677fff3`（merge `a666a2207`，19 文件：`contracts/` 17 + `sub-projects/engine-jar/src/test/kotlin/sqlv/engine/ContractParityTest.kt` + `sub-projects/engine-jar/build.gradle.kts`）；`lane/mw-mcp-envelope` `408360a3e`（merge `c31a72193`，25 文件）
- **O1 契约家**：`contracts/contract.json`（contractVersion=1）、`render.schema.json`（EngineApi 7 入口现状 + 三条 if/then 不变量，24 条真实输出 0 违反）、`mcp/tools.json` + 12 份 schema、`fixtures/parity.jsonl`（12 条：logs 6 / perf 4 / check 2，expect 为实跑读数）；原版侧 runner `:engine-jar:test --tests "sqlv.engine.ContractParityTest"` → BUILD SUCCESSFUL（3 tests：对拍 / 夹具形状防空绿 / runner 灵敏度自证）；反向验证：篡改 `check-clean.statementCount` → 1 red，还原转绿；顺手修了「夹具未声为 test 输入时 UP-TO-DATE 洗绿」缺陷（`inputs.file`）
- **O2 MCP 信封**：`McpEnvelope.kt` 收口，11 工具统一 `{ok,confidence,data:{…,text}}`（`data.text` 逐字旧文本）、失败 `{ok:false,confidence:"unresolved",error:{code,messageKey,detail,aliases}}`、小写码表 11 条 + 大写码 aliases、`confidence` 规则（失败 unresolved / warning·degraded partial / 其余 exact）；新增第 12 工具 `SqlVisualizerIndexStatsTool`（恒返 `unsupported`）；O2 车道读数 47 类 / 378 例 / 0 失败 / 8 跳过（含 `PluginXmlStructureGuardTest` 23、`McpToolGateTest` 11、`GuardSelfTestCoverageMetaGuardTest` 8）
- **合并态复跑**：`:test --tests "cn.song.mybatisplus.visualizer.mcp.*" --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"` → **BUILD SUCCESSFUL 3m28s，0 failed**。注：必须用任务路径 `:test`；根 `test` 会把 `--tests` 过滤器一并套到 `:engine-jar:test` 报 `No tests found for given includes`。本地跑用私有 `GRADLE_USER_HOME=D:/ghO2`（共享 transforms 缓存被另一车道残留的 runIde 沙盒进程占用）
- **未做**：全量 `testFast`/分片（由 `build-plugin.yml` mode=gate 在 CI 跑）；输入参数名保持 camelCase 未统一；6 条 parity 分歧记在移植仓 `contracts/fixtures/parity.divergences.json`
- **CI**：`build-plugin.yml` mode=gate，ref `integration/T-PluginMiddleware`，run **`50050452514` success**（headSha `d847a6c62`；18 job：16 绿 + registry/publish 按设计跳过；build / agenttest / test(1..5) / test(fast) / verifyplugin / verify×3 / marketplace×3 / gate 全绿）
