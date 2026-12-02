---
name: mp-wrapper-nested-vs-and-semantics
description: MP Wrapper 里 nested 与 and 在「前面已有条件」时完全等价，但 or() 后紧跟 and(consumer)
  会把 OR 静默吞成 AND——反向生成器 OR 组子组正是这个形态（20261021 已修）
metadata:
  node_type: memory
  type: project
  originSessionId: session_2329619ef00e777ab8a30e733ab3cd3c
---

2026-10-21 用户报障「SQL→Java 反向结果里 nested 看着不对」时，用**用户工程真实的 `mybatis-plus-core-3.5.15.jar`**（`.m2` 里同名 sources jar 同时在）写独立 Java 探针跑 `QueryWrapper.getSqlSegment()` 实测得出（不是读代码推断）：

- `nested(true, c)` ≡ `addNestedCondition`；`and(true, c)` ≡ `and(true)` + `addNestedCondition`。**链首或已有条件之后**，第一个条件前的裸 `AND` 分隔符被 `NormalSegmentList.transformList` 丢掉 ⇒ **`nested` 与 `and` 输出逐字相同**（用户那处 `.and(isBlank, w -> …)` 改 `nested` 是风格差异，不是缺陷）。
- **但 `or()` 之后紧跟 `and(consumer)` 会出事**：上一个分隔符是 OR、新的分隔符是 AND ⇒ `removeAndFlushLast()` 移除 OR、换成 AND。实测 `eq(a,1).or().and(w->w.eq(b,2).eq(c,3))` 输出 `(a = ? AND (b = ? AND c = ?))`——**OR 静默变 AND，结果集直接错**。
- 同一位置换 `nested`（`eq(a,1).or().nested(w->…)`）或合并成 `or(consumer)` 都正确：`(a = ? OR (b = ? AND c = ?))`。最小触发形态 `WHERE a = 1 OR (b = 2)` 即可，不需要三个条件。
- **`or()` 后接 `not(consumer)` 是安全的**：实测 `.or().not(w->…)` 输出 `(a OR NOT (b OR c))`，OR 保留。所以取反子组仍可预发 `.or()` 分隔符，不必合并进 consumer。

**本仓落点（20261021 已修并合入 master，提交 `661019b6`，merge `9dbe619b`）**：`reverse/JavaCodeGenerator.kt` 的 `renderGroupChildren`，子组方法选择改为三档——`negated → not` / `父组 connector == OR → or` / 其余 `nested`；OR 组内非取反子组**不再预发 `.or()`**（由 `or(wN -> …)` 直接承载连接）。同时修了「子组 `negated` 被完全忽略致 NOT 丢失」——旧实现只看 `connector` 不看 `negated`。

**反向验证三探针（各自单独撤一次）**：撤整组渲染修复 → 恰 5 红；只撤 `negated → not` 那一档 → 恰 1 红（NOT 用例）；只撤逻辑删除条件过滤 → 恰 2 红。**分档拆探针的价值**：三个修复挤在同一函数里，只撤「整个函数」会得到 5 红的合并读数，看不出哪条用例守的是哪条规则；逐个撤才能证明每条用例有独立判别力（[[pitfall-fake-green-test-assertions]] 同族）。

**往返语料的规范形陷阱**：往 `ReverseRoundTripCorpus` 加 `X OR (Y AND Z)` 时，按「用户原样的 SQL」写会全红——正向 `SqlGenerator` 的规范形是**顶层 OR 组带外层括号**、**单条件括号被解包**。所以语料必须按渲染器的规范形书写（`WHERE (a = 1 OR (b = 2 AND c = 3))`），而不是按手写直觉。加语料后 `ReverseRoundTripGateTest` 的基线分布计数（`ROUND_TRIP to 52`）也要同步升到 56——那是「先红后绿」的留痕断言，属正常维护不是绕过。

**为什么既有门禁全绿**：`JavaCodeGeneratorTest`「嵌套组_渲染递归lambda」的 AND 子组恰好排在 OR 组**索引 0**（此时 AND 在链首被丢，结果是对的）；`ReverseRoundTripCorpus` 只有 `(a = 1 OR b = 2) AND c = 3` 这种「组在前」形态，**没有 `X OR (Y …)`**。属 [[pitfall-fake-green-test-assertions]] ⑯/㉗ 族。

**How to apply**：给 MP wrapper 生成/评审链式代码时，先问「这个组前面有没有 `or()`」——有则禁止用 `and(consumer)`/裸 `.and(`，用 `nested` 或 `or(consumer)`。**能用真实 MP jar 跑 `getSqlSegment()` 就别只读源码推断**——一次探针同时证了「nested==and 等价」与「or+and 吞 OR」，不留解释空间。

相关：[[project-reverse-logic-delete-blind]]（同轮另一处）、[[mp-core-no-selectas]]。
