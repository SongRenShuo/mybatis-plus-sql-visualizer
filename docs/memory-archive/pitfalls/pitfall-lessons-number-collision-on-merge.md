---
name: pitfall-lessons-number-collision-on-merge
description: 多会话并行各写一条 LESSONS 编号会在合并时撞号——按提交时间保留先占者，后到的顺延，别两边都留
metadata:
  node_type: memory
  type: project
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

# LESSONS.md 编号在合流时撞车

**实例（2026-11-29，D264 合入 master）**：merge 时 `docs/LESSONS.md` 冲突，两侧都占了 **L116**：

| 侧 | 提交 | 时间 | 内容 |
|---|---|---|---|
| master（性能复盘） | `c37b12d49` | 23:37 | 代码形态推断必须落到可断言的量上；行为用例抓不住成本退化 |
| `t-d264-integrate` | `3930bf699` | **11:24** | 判定条件放宽时必须同步收窄「候选角色」 |

**裁决口径：按提交时间，先占者保号，后到的顺延。** 结果 D264 保留 L116/L117，性能复盘那条改成 **L118**。改完必须核 `grep -c "^<<<<<<<"` 为 0 且编号序列连续（L115→L116→L117→L118）。

**为什么不是「两边合并成一条」**：两条内容毫无关系（一条讲性能定级方法，一条讲角色判定收窄），合并会毁掉两边的检索性。

**顺延要连带检查**：`docs/LESSONS.md` 之外的引用（计划册、调研报告里写「见 L116」的地方）若指的是后到那条，编号改了要同步。

**防复发**：并行会话开工写 LESSONS 前先 `grep "^### L1" docs/LESSONS.md | tail -3` 看当前最大号，别用自己记的号。相关：[[pitfall-changelog-merge-lands-in-released-section]]（CHANGELOG 也有同类「合流时编号/段落归属错位」问题）。
