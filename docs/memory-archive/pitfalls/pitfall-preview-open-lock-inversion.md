---
name: pitfall-preview-open-lock-inversion
description: 预览打开慢 1.7-2.0s 的真因是插件自锁而非 EDT 忙——projectExecFile 在 synchronized(execFileWriteLock) 内等 EDT 写文档（最长 2s），而 EDT 正卡在同一 monitor；判据=超时日志后 12-18ms 立刻写完；修法=把跨线程等待移出临界区，console-visible 3.2-4.1s→1619ms；附五项已定位未实施的后续优化
metadata:
  node_type: memory
  type: project
  originSessionId: sess_7df4acee-c963-4e0d-9a96-cbe306b5ad33
---

# 预览打开慢：是插件自己造成的锁反转，不是 EDT 忙

2026-11-02 用户报「SQL 预览窗口第一次出现慢」。逐段拆 6 次预览（18:49/18:58/19:07/19:27/19:36/20:27），
`request→console-visible` 稳定 3.2–4.1s。

## 根因

`projectExecFile`（`DataSourceSelectorResults.kt`）整个函数体包在
`synchronized(execFileWriteLock)` 里，其中调用 `dispatchDocWriteOnEdt` —— BGT 路径是
`invokeLater` + `done.await(2000)`。

于是：后台预热线程**先**拿到锁（日志上它总在 `request→dialog` 之后 19–20ms 抢到），持锁等 EDT；
EDT 随后在 `chooseAndPrepare → createTempPsiFile → projectExecFile` 阻塞在**同一个 monitor** 上。
谁都不动，只能烧满 2000ms。

## 铁证

每次超时后 **12–18ms 立刻**出现 `exec file updated via document+save`——EDT 一拿到锁就瞬间写完，
证明它先前不是"忙"，而是"被锁挡住"。同一时间窗内没有任何插件日志（`prepare gate PROCEED` 到超时
之间 1676ms 完全空窗）。

## 修法（已实施，提交 `c1b9ed71`）

临界区只留「存在性 + 内容判等 + 首建裸写」，`dispatchDocWriteOnEdt` 移到锁外；等待失败后**重进锁
复核**（另一条链可能已写好），仍不一致按既有策略不裸写。

不变量必须保留：①首建（VFS 无条目）裸写仍在锁内，与存在性检查原子；②VFS 已有条目**绝不裸写**
（T-ExecDocSync3，防 File Cache Conflict）。

## 读数

- 修前：`request→console-visible` 3.2–4.1s，每次都伴随 `exec doc write EDT dispatch timeout after 2000ms`。
- 修后：**1619ms**，超时日志归零（2026-11-02 21:02 真机）。

## 教训

「EDT 忙」是最容易被接受的归因，但**先看超时之后多久完成**：如果立刻完成，就不是忙，是被锁挡住。
另外这把锁的 KDoc 原本写着「临界区毫秒级、无环」——注释里的时序假设会随代码演化失效，跨线程等待
是唯一必须逐处审查的东西。

## 剩余优化项（2026-11-02 分析已定位，**均未实施**）

按收益排序，逐条都带 文件:行：

1. **预热与准备链重复写同一个 exec 文件**：`prewarmExecTempFile` 一进 `projectExecFile` 就写盘，
   EDT 侧 `createTempPsiFile` 又写一次——正是锁反转的触发条件。可给预热加 cache-only 模式
   （内容不同就跳过写，只做 refresh + 方言映射 + findFile）。
2. **`previewAsync` 在 DumbMode 直接抛 `IndexNotReadyException`**（只打 WARN、`result=null`）：
   用户点了没反应。改 `DumbService.runReadActionInSmartMode` 或捕获后 `waitForSmartMode` 重试一次。
3. **`request→console-visible` 指标重复计数**：同一请求打三条（结果刷新 tick 重嵌时又打），
   且失败请求会复用上一次的 `lastPreviewRequestMs` → 出现 10151ms 这种失真读数。只在首次嵌入打点。
4. **预热预算 500ms 与实测 2.7–2.9s 不匹配** → 必然「占位 + 迟到换装」。
5. **一次打开装配两次 + 12 源 schema 扫描三遍**（`showResult` 内两次 `renderSql → createEditor`；
   `DatabaseSchemaResolver` 全部 bail 却每轮刷 12 行日志）。
6. `attachConsole` 414ms 属 DBN 平台成本，插件侧无法绕开，不建议优先投入。

## 关联

[[pitfall-preview-prepare-console-silent-skip]]（同一条预览准备链的另一处静默返回）、
[[project-embedded-native-console-scope]]（这条链的产物是内嵌控制台）。
