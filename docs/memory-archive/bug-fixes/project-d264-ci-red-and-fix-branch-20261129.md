---
name: project-d264-ci-red-and-fix-branch-20261129
description: D264 已并入 master（43a2899f3，2026-11-29），存量红全部清完——2026-11-29 晚 master CI 已全绿（run 46264568993，8 个 job 全 success）；「master 固定红 10 例」的说法已作废
metadata:
  node_type: memory
  type: project
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

# D264：合入 master 后的状态

## 合并事实（2026-11-29 已完成）

- 合并提交 **`43a2899f3`**（`--no-ff`，父 `0204f014b`），来源 `t-d264-integrate`（`255abfa07`），29 笔。
- `compileKotlin` + `compileTestKotlin` **BUILD SUCCESSFUL**（1m19s，只有既有 warning）。
- 双仓推送成功，走 `dev-support/push-all.ps1 -Branch master`，令牌通路无 GCM 弹窗。
- 净改动对 merge-base：`WrapperLocator.kt` +606/-83、`ArgResolver.kt` +143、`SqlPreviewService.kt` +89、`QueryWrapperParser.kt` +69、`BatchOperationConverter.kt` 新增、`SelectStatement.kt` +11、测试 +666。

## CI 读数：10 例红 → 1 例红（修复确认生效）

| run | head | 结论 |
|---|---|---|
| `46168274591` | `966ee4713`（合并前） | `test (3)` 红，**10 failed**（`WrapperToolClassReproTest` 9 + `DemoMpChainAnchorCensusTest` 1） |
| `46171528651` | `43a2899f3`（合并后） | `test (3)` 红，**1 failed**，`1108 tests completed` |

九个跨方法条件丢失用例全部转绿，这是 D264 七项修复有效的直接证据。**唯一剩下的 `DemoMpChainAnchorCensusTest` 与 D264 无关**，是夹具硬编码行号漂移，已另立 D279（见下）。

## 剩余项：D278 / D279 已立项并派代理（2026-11-29 02:30）

两份计划册在主仓 `docs/开发计划/`：

- **D278** `T-UnknownMethodsWrite`——接 D264 修 5 的未覆盖面，四条遗留缺口合成一册（**因为它们都要改 `converter/QueryWrapperParser.kt` 这一个 1058 行文件，拆开必互相覆盖**）：
  - 缺口 C：`unknownMethods` 只在 SELECT 生效，四个 UPDATE/DELETE converter 零引用 → 少条件更新仍然静默（危险度可能高于 SELECT）；修法＝上提到 `SqlStatement` 基类，**不新增共享子类**（字段差异太大，会把 `SqlGenerator` 的 `when` 分派变成继承链）
  - 缺口 B：子查询 `QueryWrapperParser(subTable,...)` 是独立实例，`unknownMethodNames` 不相通；推荐构造器传 sink，**注意 `parse()` 里的 `unknownMethodNames.clear()` 不能清 sink**
  - 缺口 D：`SILENT_METHOD_NAMES` 按方法名全局判定，`fullJoin`/`union` 在 `MpjQueryConverter.JOIN_METHODS`（只有 3 个）之外又被白名单吞掉 → 真丢条件却不报警
  - 缺口 E：按「是否识别」而非「是否解析成功」判定，`last("AND flag = 1")` 静默丢弃；**动它要碰 `EdgeCaseTest.last非法片段_安全忽略` 既有契约**，但该用例只断言 SQL 产物不断言 `unknownMethods`，加留痕不改产物就不会红
- **D279** `T-AnchorCensusDrift`——`DemoMpChainAnchorCensusTest` 行号漂移，见 [[pitfall-demo-fixture-hardcoded-line-numbers]]

工作树 `mpvs-d278`（`t-d278-unknown-sink`）/ `mpvs-d279`（`t-d279-anchor-drift`），均基于 `43a2899f3`。

判「这条 CI 红是不是自己改的」的可复用四步法见 [[reference-ci-red-attribution-four-checks]]。

## 最新读数：master CI 已全绿（2026-11-29 20:53 北京时间）

- run **`46264568993`**（head `839cb179e`，T-GetterNamer 修复提交）→ `conclusion=success`，
  8 个 job 全 success（`test` 5 分片 + `fast` 2 条 + `nightly-nudge`）。
- 也就是说 `DemoMpChainAnchorCensusTest` 那例（D279）与 D264 的 9 例都已不在 master 上红。
- **「master push-test 固定红 10 例」这一说法作废**，后续判断 CI 红绿直接看最新 run，不要引用旧结论。
