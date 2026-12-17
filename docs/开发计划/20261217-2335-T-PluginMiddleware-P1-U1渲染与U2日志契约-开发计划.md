# T-PluginMiddleware · P1：U1 渲染契约 + U2 日志契约 — 开发计划（原版仓侧）

- 立项：2026-12-17 23:35（Asia/Shanghai）
- 来源：用户 2026-12-17 23:27「继续推进」——按调研报告 §6.1 路线图从 P0 进入 P1
- 依据：移植仓 `docs/调研报告/20261217-1638-idea与openidea插件中间层转换层-调研报告.md` §5.1/§5.2/§5.6/§6.1 P1；`.local/research/20261217-middleware/C-unified-interface.md` §U1/§U2
- 集成分支：`integration/T-PluginMiddleware`（沿用，不另开；**不合 master**）

## 范围（本仓）

1. **U1 渲染契约**（车道 O3 `lane/mw-u1-contract`）：`contracts/render-result.schema.json`（统一渲染结果：`renderConfidence` 三档 + `dialectConfidence` 四档两轴不合并、`warnings[]` 固定结构带 `args[]`、`hasDollarRawSegments`/`dollarRawCount`、`pagination` 等）+ Kotlin 纯函数适配器 `RenderContract`（`PreviewResult` → 契约 JSON；`checkSql` finding kind UpperSnake→小写 rule_id 映射）+ 单测
2. **U2 日志契约**（车道 O4 `lane/mw-u2-contract`）：`contracts/log-event.schema.json` + `contracts/log-entry.schema.json` + Kotlin 适配器 `LogContract`（`LogSqlEntry` → 契约 JSON；`params: [{value,type}]`；source 枚举映射）+ 单测

## 约束

- 契约放本仓 `contracts/`（唯一真相）；`contractVersion` 按 README §3 规则（新增文件/可选字段不升版）
- 适配器为纯函数（不碰 PSI / 平台类型）；测试类不得命中 `Guard`/`SourceScanTest` 命名规则（命中须按 L172 登记）
- 只跑定向测试 + `GuardSelfTestCoverageMetaGuardTest`；不跑全量 `testFast`
- 集成分支推送双端 + `build-plugin.yml` mode=gate --ref 集成分支 绿；**不合 master**
