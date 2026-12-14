---
name: pitfall-console-bridge-fallback-covers-only-dead-agent
description: 控制台桥「活性回落」（CaptureActivityFallback）只覆盖「agent 从头到尾零事件」——everReceivedAgentEvent 一置真就在本纪元内永久否决解封，再加 lastAgentEventMs 被刷新使 10s 静默判据同时为假；agent 半活（SELECT 能采、INSERT 不能）时兜底结构性失效
metadata:
  node_type: memory
  type: pitfall
  originSessionId: sess_b3ebe962-4ada-4226-8a82-7e96f8cc196b
---

# 控制台兜底为什么不生效：它只救「死掉的 agent」，不救「半活的 agent」

20261110 用户问「即使增强捕获没抓到 INSERT，为什么控制台日志兜底也没生效」，逐行核实结论如下。

## 决定性条件（两道门，任一都足以让兜底失效）

1. **`everReceivedAgentEvent` 是纪元级布尔，不是语句级覆盖**：`onAgentEvent()` 里一句
   `everReceivedAgentEvent = true`（注释原文「收到过即证明织入在工作，此后不再回落」），
   而 `evaluateConsoleLine` 第一句就是 `if (everReceivedAgentEvent) return@run false`。
   清零点只有 `resetLocked()`（闸门回落 / dispose / 测试复位）——**没有任何时间维度或语句类型维度**。
2. 即使删掉第 1 条，`silenceStart = maxOf(pausedSinceMs, lastAgentEventMs)` 也会被**同一秒刚到的 SELECT 事件**刷新，
   `now - silenceStart` 恒小于 10s 阈值 ⇒ `silentLongEnough` 为假。

无解封时 `processConsoleLine` 在 `paused` 分支只做 `sniffLogTimestamp` 就 `return emptyList()`——
**那一行被丢弃，且此前零计数零日志**（本轮已加 `suppressedSqlLines`，按语句计一次，iBatis 三行组只在 `Types:` 闭合行 +1）。

## 判据口径（设计意图 vs 实际能力）

回落机制的目标模型是「agent **从头到尾零事件**」（白名单漏驱动的双哑场景）。
「agent 部分语句能采到、部分采不到」在状态机上**没有区分位**：SELECT 到达即证明 true，INSERT 永不被证明 false。
⇒ **`everReceivedAgentEvent` 就是「部分缺口 → 整类缺失」的开关**。

## 为什么不能简单摘掉它

摘掉会直接复活 2026-11-05 `T-CaptureGateStability P2` 修掉的回归：用户两次操作间隔 >10s 就解封一次，
解封瞬间的控制台行会产出「无耗时、无源码位置」的条目（现场实测每次间隔调用都发生）。
另外它与 `T-CrossChannelDedupe` 的「同一次执行两条」互斥——让位期内放控制台条进来就是回退那条修复。
⇒ 本轮按计划 F8 **明确否决改语义**，只做可见化。

## 真要救回来的三条路（代价已评估，未实施）

1. **语句级覆盖证据**：agent 事件带语句类别/驱动维度，IDE 侧维护「本纪元已覆盖类别」，让位从全有/全无改为按类让位。
   代价＝改协议字段 + 状态表；类别粒度决定误让位与双报风险。
2. **按指纹的缺口收养**：让位期把 `sniffed` 条目按 dedupeKey 暂存 1~2s，期内无同指纹 agent 事件就以控制台来源补发。
   代价＝短驻留缓冲 + 面板延迟 1~2s + 迟到事件的融合策略；依赖「有闭合行」。
3. **只摘早退**：不建议单用（见上）。

## 已知计数边界（登记，未修）

- `epActive` 为真时桥侧短路（`:426` 一带），SQL 行由 EP 侧的同一 `processConsoleLine` 计数——
  但若该控制台没有 EP Filter 在链上而 `epActive` 被别的控制台置真，这一行**既无解析也无计数**。
- `epActive` 翻真之前，EP 与桥双 Filter 会各调一次 `processConsoleLine` ⇒ 计数可能翻倍。
- 嗅探路径不调 `flushSettled()`，**没有闭合行的语句不 materialize 成条目** ⇒ 不计数。

相关：[[pitfall-sql-log-form-recognition-gaps]]、[[project-panwei-insert-capture-20261110]]。