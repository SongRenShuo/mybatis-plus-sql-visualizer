# T-PluginMiddleware · P1：U1 渲染契约 + U2 日志契约 — 开发计划（原版仓侧）

- 立项：2026-12-17 23:35（Asia/Shanghai）
- 来源：用户 2026-12-17 23:27「继续推进」——按调研报告 §6.1 路线图从 P0 进入 P1
- 依据：移植仓 `docs/调研报告/20261217-1638-idea与openidea插件中间层转换层-调研报告.md` §5.1/§5.2/§5.6/§6.1 P1；`.local/research/20261217-middleware/C-unified-interface.md` §U1/§U2
- 集成分支：`integration/T-PluginMiddleware`（沿用，不另开；**已合入 master**——2026-12-18，merge `19fd95ca1`）

## 范围（本仓）

1. **U1 渲染契约**（车道 O3 `lane/mw-u1-contract`）：`contracts/render-result.schema.json`（统一渲染结果：`renderConfidence` 三档 + `dialectConfidence` 四档两轴不合并、`warnings[]` 固定结构带 `args[]`、`hasDollarRawSegments`/`dollarRawCount`、`pagination` 等）+ Kotlin 纯函数适配器 `RenderContract`（`PreviewResult` → 契约 JSON；`checkSql` finding kind UpperSnake→小写 rule_id 映射）+ 单测
2. **U2 日志契约**（车道 O4 `lane/mw-u2-contract`）：`contracts/log-event.schema.json` + `contracts/log-entry.schema.json` + Kotlin 适配器 `LogContract`（`LogSqlEntry` → 契约 JSON；`params: [{value,type}]`；source 枚举映射）+ 单测

## 约束

- 契约放本仓 `contracts/`（唯一真相）；`contractVersion` 按 README §3 规则（新增文件/可选字段不升版）
- 适配器为纯函数（不碰 PSI / 平台类型）；测试类不得命中 `Guard`/`SourceScanTest` 命名规则（命中须按 L172 登记）
- 只跑定向测试 + `GuardSelfTestCoverageMetaGuardTest`；不跑全量 `testFast`
- 集成分支推送双端 + `build-plugin.yml` mode=gate --ref 集成分支 绿；**已合入 master**（2026-12-18，merge `19fd95ca1`）

## 实施记录（2026-12-17 23:35 – 12-18 00:4x）

- **集成分支**：`integration/T-PluginMiddleware`（P1 计划 `9e9788033`，先 merge master `c35ea29ec` 吸收 `T-SettingsSearchCjkAlias` 计划；实现合并至 **`511331846`**；**已合入 master**——2026-12-18，merge `19fd95ca1`）
- **O4 U2 契约**（`lane/mw-u2-contract` `4c5892184`）：`contracts/log-event.schema.json`（18 字段，含紧凑线键/不变量 E1/E2）+ `contracts/log-entry.schema.json`（30 字段；`family` 枚举 `mybatis|ibatis|hibernate|jdbc_template|p6spy|sharding|unknown`、`params:[{value,type}]`、`class` 枚举、不变量 I1–I3）+ `src/main/kotlin/.../contract/LogContract.kt`（`LogSqlEntry→契约 JSON`，枚举 `when` 无 `else`、confidence/class 派生）+ `LogContractTest` 14 例 0 失败；`contractVersion` 仍 1（纯追加）
- **O3 U1 契约**（`lane/mw-u1-contract` `75eb4959e`，与 O4 在 `contracts/README.md`/`contract.json` 两文件有合流冲突，保留双方行）：`contracts/render-result.schema.json`（U1 统一渲染结果，两轴 `renderConfidence` 三档 / `dialectConfidence` 四档不合并、4 条 `if/then` 不变量、`warnings[]{ruleId?,severity,messageKey,args[],line?,kind}`、`hasDollarRawSegments`/`dollarRawCount`、`pagination` 等）+ `contracts/vocabulary.json`（`ruleIds` 34 条、`findingKinds` 7 条、错误码、消息键命名空间）+ `src/main/kotlin/.../contract/RenderContract.kt`（`toContract(PreviewResult)` / `normalizeFindingKind`，平台回调不进契约）+ `RenderContractTest` 22 例 0 失败；python jsonschema draft 2020-12 对 3 条真实输出 3/3 VALID、10 条反例 INVALID（`FALLBACK+exact` 合法=两轴未合并）
- **合并态本地测试**：`./gradlew --offline :test --tests "cn.song.mybatisplus.visualizer.contract.*" --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"` → **BUILD SUCCESSFUL 1m8s**；`:engine-jar:test --tests "mpsv.engine.ContractParityTest"` → **BUILD SUCCESSFUL 5s**；未跑 `testFast`（CI 跑）
- **CI**：`build-plugin.yml` mode=gate --ref `integration/T-PluginMiddleware`，run **`50100984564` success**（headSha `930fa9a6c`；18 job：16 绿 + registry/publish 按设计跳过）
