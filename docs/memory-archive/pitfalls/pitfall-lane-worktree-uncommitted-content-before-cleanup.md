---
name: pitfall-lane-worktree-uncommitted-content-before-cleanup
description: 清理子代理车道工作树前必须先看 `git status`，未提交的内容（常见是交接附录、性能定量、
  待办缺口清单）要抄进集成分支再删——工作树 remove 是硬删，抄漏了就没了；同时要核对附录里的 「某支还没合」类表格是否已过期
metadata:
  node_type: memory
  type: pitfall
  originSessionId: sess_9e377ddc-d40f-4ee5-af5d-2f85730b56a2
---

# 清车道工作树前先收编未提交内容

**规则**：`git worktree remove --force` 是硬删。清理前对每条车道树跑 `git status --short`，
非空的逐个看内容——**交接类文档最容易只停在未提交状态**（子代理按「回写工作树副本」的口径写，
主仓副本只读，于是它永远不进任何分支）。

**2026-11-28 D264 实证**：`mpvs-d264-b` 有一条 96 行未提交附录「修5 的四条残留缺口」
（子查询链未知方法全丢 / 行级解析失败无留痕 / List 形 rawWhere / 同一未建模方法重复调用只记一次），
是主控在另一路复核时发现、交接给 B 车道的。如果直接删工作树，这四条缺口就凭空消失了。

**收编时的第二个坑——附录内容可能已过期**：那份附录末尾有一张「三支必须合到一起才能过
`WrapperToolClassReproTest`」的表格，写于 B 并入集成之前。收编时实测四笔
（`f058c285a`/`d0f904420`/`9f98d7d9e`/`d2955de19`）全已在集成分支、该测试类 `BUILD SUCCESSFUL`，
表格已作废。**收编不等于照抄**：加一段「时效校核」说明哪些已过期、哪些仍有效，别让过期的
结论跟着正文一起被当成现状。

**做法**：
1. `git -C <tree> status --short` 逐个车道；
2. 非空的看 `git diff` 内容，判断是「产物/临时探针」还是「有价值的文档」；
3. 有价值的用 `git apply`（上下文漂移时直接抽取正文段落追加）搬进集成分支并单独提交；
4. 核对内容里的时效性断言（「XX 还没合」「期望 N 例」），实测后加标注；
5. 再 `git worktree remove --force`。

相关：[[reference-worktree-cleanup-recipe]]、[[reference-multi-agent-lane-ownership-protocol]]、
[[feedback-commit-other-lane-dirty-files-judge-by-diff]]
