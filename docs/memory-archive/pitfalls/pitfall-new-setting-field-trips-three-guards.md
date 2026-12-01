---
name: pitfall-new-setting-field-trips-three-guards
description: 往设置面板加一个字段会同时撞三道既有守卫——摆而不绑白名单 / 复选框总数硬计数 / 搜索索引登记；三处都在 CI 的分片与 fast
  桶里，本地定向按类跑不跑守不住
metadata:
  node_type: memory
  type: project
  originSessionId: sess_49bc55a9-1a09-480e-ad61-37f3be32dc94
---

在 `PluginSettingsPanel` 新增一个可编辑控件（或开关）时，至少三处既有守卫会红，且分落在不同测试桶：

1. **`SettingsRealityGuardTest`「面板每个可编辑控件在 apply()/reset() 中各出现」**：新字段若没进 `apply`/`reset` → 红；**但纯动作控件**（按钮/只读 label，无状态可存）不该硬塞进 apply，正确做法是加进 `PANEL_WHITELIST`（先例：`prefixFixButton`、`clearCacheButton`）。
2. **`PluginSettingsPersistenceTest.testLanguageWriteThroughRefreshesCheckboxTexts`**：断言**复选框总数**（本轮 51→53）与 zh/en 双语文案正反两组；加复选框必须同步计数 + 注释链 + 双语断言（注释里有完整历史 +N 记账）。
3. **`SettingsPanelSearchableGuardTest`「面板输入型文本均能在搜索索引命中或列白名单」**：面板上每一段文案都要在 `PluginSettingsFolderConfigurable.buildSearchableFields()` 里有对应 `SearchableField`，否则报「面板文本不在搜索索引且未列白名单」。

本轮实测（T-RollbackSnapshotPreExec，2026-11-14 首轮 CI gate `43562660574`）：三处各 1 红，恰好分布在 `test(fast)`、`test(1)`、`test(4)` 三条腿上——**本地只跑自己新写的测试类时三处全绿，一条都发现不了**，必须靠 CI 全量或手动跑这三个类。

修完提交 `d619e63cc`，二轮 `43564945775` 15 绿。

**Why**：这三道守卫是「设置项不许摆而不绑 / 不许搜不到 / 不许语言切换后文案不刷新」的既有护栏，是好事；代价是新增设置项的固定税，且税单分散在三个桶。

**How to apply**：加设置字段时按同一张清单一次改完——①State 字段 + ②面板控件 + ③`apply`/`reset`/`isModified`（纯动作控件改走白名单）+ ④复选框计数与双语正反断言 + ⑤`buildSearchableFields` 登记 + ⑥双语文案。本地至少跑 `SettingsRealityGuardTest`、`PluginSettingsPersistenceTest`、`SettingsPanelSearchableGuardTest` 三类再推 CI。参见 [[project-rollback-snapshot-preexec-20261111]]、[[pitfall-testfast-bucket-literal-filter-and-config-cache]]。
