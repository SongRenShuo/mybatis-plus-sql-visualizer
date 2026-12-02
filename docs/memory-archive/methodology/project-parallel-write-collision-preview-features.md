---
name: project-parallel-write-collision-preview-features
description: 2026-10 并行会话高频撞车面——回滚快照（RollbackSqlDialog/UI-033/036/041）、预览降级横幅链、导航状态行三条在途线同改文件；动手前先 git status + 分工
metadata:
  node_type: memory
  type: project
  originSessionId: session_7ca70132cbb3e95555151b4bc731ecfb
---

dev 工作树长期有多个会话并行，2026-10-20 一轮里撞了三次：

1. **回滚快照线**：并行会话在途改 `ui/RollbackSqlDialog.kt` + `RollbackSqlDialogTest.kt` + 两个 bundle（新增 `rollback.snapshot.openCsv` / `autofit` / `copyCell` / `copyRow` 一组键，约 278+125 行），对应另一个会话的 T-RollbackSnapshotCsvView（UI-041，之后落地为 dev `9d0e40fa`）。我在 dev 树回填门禁读数时 `git add -A` 把这三件卷进了自己的 docs-only 提交，随后 `reset --soft` + `git restore --staged` 摘出重提——见 [[pitfall-parallel-session-batch-staging]] 第 9/10 次同族。
2. **方言状态行**：`ui/DialectStatusRefresh.kt`（T-DialectStatusLiveRefresh / UI-040 线）同期在改。
3. **预览降级横幅链**：`ui/SqlPreviewPanelEditorLifecycle.kt` / `SqlPreviewPanel.kt` / `PrewarmAwait.kt` / `DegradationBanner.kt` 是我这条线（T-DegradedPreviewUx）的写集。

**判据与做法**：开工前 `git status --short` 列出全部 `M`，凡不是自己这一轮的写集就当红灯；提交一律 `git commit -F <信息> -- <显式路径>`（或先 `git diff --cached --name-only` 确认只剩自己）。**合并进 dev 前必须把 dev 树清干净**——我在立项阶段把计划副本与索引行写进了 dev 树（旧版本），合并前得先 `git checkout -- docs/索引/开发计划.md` 并删副本，否则 `merge` 会被「untracked working tree files would be overwritten」挡住。**计划/索引只写在任务工作树里**。

分支基线也会被推进：本任务从 dev `6d972d82` 切出，落合并时 dev 已到 `82ab60be`（后又有 `9d0e40fa`），相关文件无交叠，故用 `merge`（一次）与后续 `merge --ff-only`（P4 分支）都无冲突。引用「dev tip」前一律现场 `git log -1`。

## 20261021 主仓（master）新增两条同树争用形态

1. **对方的测试类是红的**：`T-ReverseGroupLogicDelete` 在途改 `reverse/JavaCodeGenerator.kt` + 三个测试类，我在主仓跑 `--tests <我的两个类>` 时结果 XML 里出现的是**对方的** `JavaCodeGeneratorTest [62/0/5]`——不是我的用例红了，是**我的过滤没生效/结果被覆盖**。判据＝读 XML 的**类名**，不是失败条数。
2. **build/ 目录被争用**：继承的那次 `compileTestKotlin` 报 `Cannot copy ... -> build/classes/kotlin/test/...class`（对方同时写同一输出目录），另有 `java.io.EOFException`（测试 JVM 崩）。处置＝**把改动导出成 patch、开 detached worktree 只放自己的文件**跑定向，跑完 `git worktree remove --force`（Windows 长路径必败，见 [[pitfall-worktree-remove-longpath]]）+ `git worktree prune`。
3. **`prepareTestSandbox` 报「请求的操作无法在使用用户映射区域打开的文件上执行」**＝用户日常 IDEA 进程锁着 `jsqlparser-5.3.jar`；`-I` 传 init 脚本改 `sandboxContainer` **无效**（属性在 `afterEvaluate` 前已被任务读取），有效处置＝直接删掉被锁的目标文件 `.intellijPlatform/sandbox/.../plugins-test/.../lib/jsqlparser-5.3.jar` 再跑。注意 `-I` 脚本要写 **Groovy 语法**（写成 Kotlin DSL 会 `Unexpected input: '{'`），且 `org.jetbrains.intellij.platform...` 全限定名在 init 脚本里解析不到，用 `tasks.matching { it.hasProperty("sandboxContainer") }`。
4. **`compileKotlin` 报「Conflicting overloads / Overload resolution ambiguity」而源码里根本只有一份声明**＝Kotlin 增量编译缓存陈旧（日志里有 `IC_FAILED_TO_COMPILE_INCREMENTALLY` 即确诊），`--rerun-tasks` 重编即恢复（耗时约 3 分钟，别当成真语法错误去改代码）。

关联：[[pitfall-parallel-session-batch-staging]]、[[project-dev-worktree-checkout-location]]、[[project-degraded-preview-ux]]。
