---
name: pitfall-test-determinism-production-topic-and-async-gate
description: 测试三类时序/污染红——测试不得拿生产 MessageBus Topic 做发布（会触发同 JVM
  全部生产订阅方）、异步契约的断言必须在回调内或先等单飞门清空、反向验证不红的生产改动整建制撤回（20261101 门禁四红实录）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_da4753b3-ef7f-4a1f-b5d2-a46a94883c80
---

# 测试确定性三课（2026-11-01 第二轮门禁四红实录，d70cea81）

## ① 测试不得拿生产 Topic 做发布（同分片连坐红）

`SettingsTopicBusTest` 初版用生产 `PluginSettings.SETTINGS_CHANGE_TOPIC` 验证总线语义——**发布会在测试 JVM 里真的触发 AgentManager/SqlLogManager/HistorySqlLogPanel 等全部生产订阅方**，同分片三个不相关用例（SqlCaptureGateSniffTest/DmlImpactSideQueryPanelTest/RollbackSqlDialogTest）跟着红。
**修法**：`Topic.create("...Test.local", Listener::class.java)` 声明同形态本地主题。

顺带钉住的结论：**应用级 `syncPublisher` 发布 → 项目级 `messageBus` 订阅可送达**（MessageBus 有父子链）——排查「设置改了不生效」时不必再怀疑总线（本仓曾怀疑过，实测证伪）。

## ② 异步契约的断言位置：回调内 / 先等门清空

- **PSI 类**：回调（invokeLater 投递）返回后，同一轮 dispatch 里排队的无关 EDT 事件（重解析/落盘）会在断言前把 PSI 打掉 → `PsiInvalidElementAccessException`。契约读数必须在**回调内**取；另补「回调里的 PSI 不能是死实例」断言钉兜底在投递前生效。
- **单飞门类**：预览准备链（首次开预览的冷路径）持有 `prepareInFlight` 门时，`shouldPromptForDataSource` 会「正确地」跳过绑定提示；用例动作后立刻断言＝吃时序运气。修法＝动作前 `awaitPrepareGateIdle()`（泵 `dispatchAllInvocationEvents` 等门清空，上限 10s）。这不是放松断言，是把断言对齐到生产异步契约（S2-16）。

## ③ 反向验证不红的生产改动 → 整建制撤回

为②曾在生产侧给 PrepareSingleFlightGate 加持有人形态（executePrepareInFlight）并改三处调用点；摘掉后用例**照样绿**（绿来自测试侧 await）→ 按纪律整建制撤回。「预览冷窗内绑定提示被吞」登记为候选产品问题，不随本券静默修。

## ④ 两个自伤小坑

- 脚本化删 DIAG 探针时把 `p.estimateDmlImpact()` 一并切掉（区间边界取错）→「加了修法还是红」假象；**删代码后必须回读校验关键动作行仍在**。
- `%TEMP%` 下 `unitTest_*` 残留目录会积累（本轮清掉 435 个）；且平台异常信息里出现过「basePath 属于另一个测试方法的临时目录」——**测试项目 temp 目录按名字复用/共享**，排查 PSI 失效/路径串扰时先看 basePath 指向谁。

## ⑤ 全局单例态的用例前提必须 setUp 自证（第三轮门禁唯一红，e6725876）

`SqlCaptureGateSniffTest` 只复位 `SqlCaptureGate.paused`，但封停判定是
`bridgeSuppressed() = paused && !CaptureActivityFallback.isActive()`——`active` 是**全局单例态**，
同分片先跑的回落链用例把它置成解封后，本用例只置 paused 会让条目照常产出（断言红）。
**修法**：setUp 里 `CaptureActivityFallback.resetForTest()`（tearDown 同步复位），用例前提自己置干净。
**反向验证做法**：写一个刻意不复位的探针用例（`clockOverride` 推时钟 + `sqlSeen=true` 喂行触发解封，
同款流程同款断言）→ 探针红、正式用例绿，机制闭环（探针跑完即删）。
触发条件＝**新增测试类改变分片类清单/顺序**，把潜伏的全局态依赖浮出来——每轮新增测试类后，
先扫一遍「读全局单例态」的既有用例有没有做前提隔离。

相关：[[pitfall-fake-green-test-assertions]]、[[pitfall-regression-false-failure-flakes]]、[[project-round2-gate-timing-and-handover]]。
