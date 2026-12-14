---
name: pitfall-degraded-banner-false-failure-on-prewarm
description: 预览「简化模式/完整编辑器尚未就绪」横幅的两层误报——在途产物被标成已消费；编辑器 removeNotify 重建后产物确实已消费却又报成失败（正解＝在途走 TIMEOUT 宽限、已消费自动补一轮预热）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_f25fa142-a92e-4a57-8dd2-8177c26c4dd8
---

预览面板每次首开/重建都弹「⚠ 预览以简化模式打开 — 完整编辑器尚未就绪；表/列补全暂不可用。可点【重试】」——这句是 `PRODUCT_CONSUMED` 档（`panel.banner.degradedCause.consumed`），属**硬失败档**：`showDegradedBanner` 对它立即显示，不走宽限期。2026-11-18 用户两轮报「还是有」，实为两层不同原因：

## 第一层：产物在途被标成「已消费」

`assemblePreviewEditor` 的兜底曾是 `reason ?: prewarmAwait?.degradationReasonOrNull() ?: PRODUCT_CONSUMED`。而 `degradationReasonOrNull()` 对**未完成**的 await 返回 null（只有失败/超时才给原因）⇒ 首开时预热刚发起、产物还在路上，却被判「已消费」→ 立刻弹失败横幅，随后产物到达又静默换装。

修：抽成纯函数 `fallbackDegradationReason(explicit, await)` —— 显式原因 > 预热终态 > **`!await.isDone()` ⇒ TIMEOUT** > 已消费。TIMEOUT 有宽限期（`DEGRADED_GRACE_MS` 内静默，到点才以「仍在准备中，稍后会自动切换」披露）。

## 第二层：编辑器重建后产物确实已消费

面板编辑器在 `removeNotify`（切标签 / 工具窗隐藏 / 重排）时 `releaseEditor`；重建时 `prewarmed == null` 且预热 future 已完成 ⇒ 真·`PRODUCT_CONSUMED` ⇒ 仍然弹硬失败横幅。这不是「预热慢」，是**生命周期**问题，用户切一下标签就能稳定复现。

修：不可用且 await 已结束（或从未预热）时**自动补一轮预热**（`retryPrewarm()`），语义回到「在途」；`prewarmAutoRetried` 保证只自动补一次（防预热持续失败时自动循环），`publishPrewarmProduct` 里复位，使下次重建还能补。

## 两条纪律

- **判断「这是不是失败」看状态机，不要看「产物不在手里」**：产物不在手里有三种（在途 / 已消费 / 真失败），文案与是否弹横幅必须分别处理，否则「正在准备」被说成「没准备好」。
- **测试别用「永不完成的 PrewarmAwait」驱动面板级用例**：`PrewarmAwait(timeoutMs = 600_000)` 钉住 pending 会让 `SqlPreviewPanel` 相关路径/收尾等待，实测把 gradle test 挂到 20 分钟以上（只能 TaskStop）。要测 pending 分支就测**纯函数** `fallbackDegradationReason`（`PrewarmAwait` 只依赖 JDK，可进 testFast 快桶）。
- 另有夹具语义：`SqlPreviewPanelDegradedUxTest.degradePanel()` 要的是**稳定**降级态，自动补预热会让它变瞬时 ⇒ 夹具显式置 `prewarmAutoRetried = true`，这是测试意图而非绕过实现。

相关：[[project-sql-preview-standalone-20261118]]、[[pitfall-constructor-param-stale-test-classes]]
