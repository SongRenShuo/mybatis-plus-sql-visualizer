---
name: project-dev-worktree-checkout-location
description: dev 分支被独立工作树 mybatis-plus-sql-visualizer-dev 检出——用户在 dev
  上的任务一律在那棵树里做，主仓 commit 不会污染 dev
metadata:
  node_type: memory
  type: project
  originSessionId: session_7ca70132cbb3e95555151b4bc731ecfb
---

`dev` 分支**不在主仓工作树里检出**——主仓 `F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer` 停在 `master`，dev 由独立工作树 `F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-dev` 检出（2026-10-20 实测 `git worktree list`）。

其余在册工作树：`mpsv-sql-insight`（`t-sql-insight`）、`mpsv-sql-insight-gate`（detached）、`mybatis-plus-sql-visualizer-kotlin-to-java`（`feature/kotlin-to-java`）。

**含义**：用户说「切换到 dev 分支做 X」时，主仓 `git checkout dev` 会失败（分支已被占用）；正确做法是直接在那棵树里干活，产出（计划文档、代码、提交）都落在那棵树的 HEAD 上，主仓保持干净。那棵树里常并存其他并行会话的在途改动（本轮实测见 `DataSourceSelector.kt`、`RollbackSqlDialog.kt`、两个 bundle 等），**只追加自己的文件、不碰别人的**，提交按 [[pitfall-parallel-session-batch-staging]] 用显式路径。

**每个工作树还各自有一份未跟踪的 `.idea/vcs.xml`**：主仓映射 `""` + `$PROJECT_DIR$/docs/内部`（内部文档私有仓 `sql-visualizer-internal-docs` 的嵌套克隆，父仓 `.gitignore:110` 忽略），但这份克隆只存在于主仓——dev 等其余工作树里没有，IDEA 就退而把项目内的另一个 worktree 登记成第二个 Git 根，表现为「Git 远程」里两条重复的插件仓。修法与判据见 [[pitfall-worktree-vcs-root-internal-docs]]。

关联：[[pitfall-master-held-by-other-worktree]]（同类形态：分支被他会话工作树占用时的处置方向相反——那里要在占用树内 ff-only）。
