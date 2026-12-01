---
name: pitfall-known-issue-rules-must-be-symptom-class
description: 日志诊断规则若写成「缺陷指纹」（绑死具体函数名）就会对同类的其他落点完全失明——真机 22 条插件 SEVERE 全被判「未发现已知异常」；规则要按「症状类别」写（消息 + 插件栈帧）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_1caa1cd6-ecff-4769-98f4-48bfeeca1eb0
---

2026-11-04 环境体检「近期日志诊断」上线当天就显形不达标：报告写「尾部 256 KB 内未发现已知异常模式」，而同一份 `idea.log` 里躺着 **22 条插件相关 SEVERE**。

## 根因：规则写成了缺陷指纹

```kotlin
// 首版（错）
KnownIssueRule(id = "ui-001", allOf = listOf(
    "slow operations are prohibited on edt",
    "scanbannedapiusages",          // ← 绑死具体函数名
))
```

真机那 18 条 `Slow operations are prohibited on EDT` 的落点是**别的函数**（`continuePrepareAfterTempFile` / `prepareInConsole` / `ChooseDataSourceTakeoverGroup.update`），不含 `ScanBannedApiUsages` → 一条都不命中。

更糟的是 `PreCachedDataContext 'psi.File' is requested on EDT` 与 `Write-unsafe context` **压根没有规则**。

## 修法：按症状类别写，具体落点交给文案

```kotlin
KnownIssueRule(
    id = "edt-slow-operations",
    allOf = listOf("slow operations are prohibited on edt",
                   "cn.song.mybatisplus.visualizer"),   // 消息 + 插件栈帧
)
```
三条新类别：`edt-slow-operations` / `edt-psi-request`（`'psi.file' is requested on edt`）/ `write-unsafe`（`write-unsafe context`）。原 `ui-001`/`ui-002` 退化为它们的两个**已知特化**（命中时更有价值，两条会同时出现）。

配套：`action` 文案引导用户去 `idea.log` 搜 `Plugin to blame` 定位插件栈帧。

## 可推广的判据

**诊断规则的可维护性取决于它绑的是「现象」还是「某次事故」**。绑事故（消息+具体函数名）＝下一条同类落点必然漏；绑现象（平台消息 + 自己包名）＝覆盖整类，代价只是文案不能太具体。

测试样本必须用**真实发生且落点不同的**形态（本次刻意取执行链/action update 的原始日志），否则又是一组只证「造出来的形态看得见」的假绿。

相关：[[project-env-check-auto-diagnosis-proposal]]（诊断功能本体）、[[pitfall-guard-covers-audited-targets]]（同族：守卫看不见它要防的站点）、[[pitfall-sandbox-log-accumulates-and-default-path]]（去哪读这份日志）。
