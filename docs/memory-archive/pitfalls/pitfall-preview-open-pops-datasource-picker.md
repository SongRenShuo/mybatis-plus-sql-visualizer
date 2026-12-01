---
name: pitfall-preview-open-pops-datasource-picker
description: 打开预览就弹「选择数据源」的机制与修法——chooseAndPrepare 的 else 分支不区分 executeAfterPrepare；已修：预览准备改走 PreviewPreparePick 纯函数（学习绑定静默选源 → 仍歧义则不弹不建链并结算单飞门）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_1caa1cd6-ecff-4769-98f4-48bfeeca1eb0
---

2026-11-04 用户报「为什么现在点开预览窗口就弹出选数据源的列表了」（截图：7 个源、右上「未绑定数据源」、方言 PostgreSQL「模块已学数据源」）。

## 机制

```
打开预览 → prepareDefaultConsole()            ← 预热控制台（M36.5）
  → SqlExecutor.prepareConsole()
  → DataSourceSelector.prepareConsole(executeAfterPrepare = false)
  → chooseAndPrepare() 分派：
       ① last-used 记忆命中 → 静默复用
       ② preferredRunnerName 显式指定 → 直选
       ③ runners 为空 → 归因 / 重映射 / S2-12 学习绑定回落
       ④ 仅 1 个源且 shouldBeChosenIfAlone → 直选
       ⑤ 其余 → 弹「选择数据源」   ← 多源 + 该模块无 last-used 记忆直落这条
```

两处设计缺口：① `else ->` 弹窗分支**不判断 `executeAfterPrepare`**（预览准备 vs 用户点执行），与代码自己写的 `T-DsCover` 意图「预览默认准备静默，避免每次双击预览抢占侧边栏」矛盾；② 同处 `last-used memory ambiguous … drop memory` 会 `forgetLastRunner(模块)`，记忆被**永久清掉**后每次预览都弹（恶性循环）。

**不是 dev 回归**：master 同一条链、同一弹窗分支都在（`master:DataSourceSelectorResults.kt:521`）。

## 已修（`0a2cd8b3`，合 dev `6f982d55`）

新增纯函数 `execute/PreviewPreparePick.kt`（零平台依赖）：
- 显式执行 / `forceChoose` / `forceChoosePopup` → `Popup`；
- 预览准备 → 先 `ExecBindFallback.pickTarget(project, registered, moduleKey)` 求唯一目标，在本次 runners 里按名唯一命中 → `Silent(name)`（`runRunner(silent=true)`）；
- 仍歧义 → `SilentNoop`：**不弹、不建链、不投 `onError`**，但**必须结算单飞门**（`prepareOwner != null → finishPrepare`），否则下一次执行被排队到 60s 超时。

## 真机实证（2026-11-04 12:40 沙盒，`12c38` 包）

```
[M36] runners=1 expanded to 7 (O-136 group runners flattened)
[UI-003] preview prepare: no unique target among 7 runners —      ← 修复生效，不弹
[M36] executeSql: len=250, prepared=false                        ← 用户点了执行
[M36] show popup with 7 runners                                   ← 正确：显式执行该弹
[M36] popup onChosen: mp_demo@localhost
```

**判据**：看到 `[UI-003] preview prepare: …` 之后**没有** `show popup` 就是对的；`show popup` 只允许出现在 `executeSql` 之后。

相关：[[pitfall-preview-prepare-console-silent-skip]]（同一 `prepareDefaultConsole` 的另两条静默返回）、[[project-module-scoped-last-used-and-log-bgt]]（last-used 三层结构）、[[dev-vs-master-262-acceptance-20261104]]。
