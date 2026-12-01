---
name: reference-worktree-cleanup-recipe
description: 本仓工作树/分支/空壳目录的清理作业口径——删前逐个核 merged+干净、worktree remove 需
  --force、远端真值看 ls-remote、删远端须用户点头；删不掉时按四层成因排查（含 Windows 长路径
  `Filename too long` 用 robocopy 空目录镜像法、删完必 prune）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_0f21a23d-9183-41ed-8ded-ad7572837917
---

# 工作树 / 分支清理作业口径（2026-11-13 实测一遍通）

用户说「清理」时按这个顺序做，**每步先取读数再动手**：

> **判「某支是否已被吸收」不能用 `merge-base --is-ancestor`**（2026-11-18 实测）：route 靠 cherry-pick/补丁等价吸收 security/hiddenbug/domestic，三支 tip 全都不是 route 的祖先、is-ancestor 一律 NOT_IN，但 `git cherry <route> <branch>` 显示 patch 独有分别只有 0/1/1（那两笔是同一处「15→25」守卫声明，内容已在 route）。判据＝`git rev-list --count A..B` 看总量 + `git cherry A B | grep -c '^+'` 看真增量。
> **删除门槛是「内容在 master」，不是「内容在某个分支」**：内容已在 route 但 route 未合 master 时三支仍保留（2026-11-18 用户只授权删本地 `backup/k2j-178-local-stale-20261117` 这一支）。纯本地 backup 支删前核三样：无远端副本（`ls-remote --heads <remote> 'backup/*'`）、无工作树占用、reflog 可回捞——把 tip sha 写进报告即可。

1. **候选面**：`git branch --merged master`（已并入的才可删）、`git worktree list`（哪些树挂着哪个分支）。
2. **删前双判据**：对每个候选分支 `git merge-base --is-ancestor <branch> master`；对每个工作树
   `git -C <tree> status -s` 必须 **0 项**，且 `git -C <tree> rev-parse HEAD` 已在 master 里。任一不满足就跳过并在报告里点名。
3. **删工作树用 `--force`**：`git worktree remove --force <path>`（不带 force 会被 `build/`、`.intellijPlatform/` 等
   产物挡住）；删完 `git worktree prune`。
4. **删分支用 `git branch -d`**（已并分支；`-D` 会绕过 merged 检查，别用）。
5. **`.worktrees/` 里的残留空壳**：先 `find <d> -type f | wc -l` 与 `-type l` 双查 == 0、且无 `.git`，
   才 `rm -rf`（这类是历次会话 deregister 后没删干净的壳，常只余空的 `buildSrc/`，`du` 显示 0MB 但 `rmdir` 报非空）。
6. **别误删别人的东西**：工作树里若出现某个**别的仓的嵌套工作树**（本仓 `.worktrees/mybatis-plus-sql-visualizer-demo`
   带自己的 `.git`），那是 demo 仓的树，留着；仍在用的车道树（`mpsv-sql-insight` / `-dev` / `-kotlin-to-java`）不动。
7. **远端真值只看 `git ls-remote <remote> refs/heads/<b>`**：本地 remote-tracking（`github/master`）可能几天没 fetch，
   会和真值差几十笔，本轮就出现过「本地读到 c551688ca、ls-remote 实测 aaaec5544」这种假分叉。
8. **删远端分支是另一档**：`git push <remote> :<branch>` 属对外动作，**必须用户点头**；本地删分支不影响远端。

本轮实测收益：三个满工作树 + 两个车道树（各 ~440MB 含 build/sandbox）删掉后 `.worktrees` 从 **885MB → 5MB**，
约回收 1.8GB；同时删掉 8 个已并分支（3 个本会话 + 5 个车道），分支表只剩 `master` / `dev` /
`feature/kotlin-to-java` / `t-domestic-db-dialects` / `t-security-audit-fixes` / `t-sql-insight`。

## 临时验证树删不掉时的四层成因与处置顺序（2026-11-26 实测）

为验证某个已提交改动临时建 `.worktrees/<名>`（HEAD 检出、不碰主树），验完要删时可能连环失败。按层次排：

| 层 | 症状 | 处置 |
|---|---|---|
| ①git 自己 | `git worktree remove --force` 报 `Invalid argument`（longpath，见 [[pitfall-worktree-remove-longpath]]） | 改用 PowerShell `Remove-Item -LiteralPath` |
| ②文件被 gradle 锁 | `executionHistory.bin` 等报 IOException「being used by another process」 | `./gradlew --stop`（实测算一次停掉 1 个 daemon） |
| ③Kotlin 编译守护进程 | 停 daemon 后仍被占 | 按命令行特征 `--add-exports=jdk.compiler/com.sun.tools.javac.*` 认出 **KotlinCompileDaemon**，`taskkill /PID <pid> /F`（杀前确认登记表与命令行，别误杀用户的 IDE/demo） |
| ④**自己的后台命令 cwd 在里面** | 前三层都过了、目录仍「being used by another process」 | **先 TaskStop 所有 `cd <worktree> && …` 起的后台守望/轮询任务**——shell 的 cwd 就是目录句柄，`until … sleep 20` 的循环会一直挂着 |

④ 是这轮真正卡住的层，且极易漏——因为我自己的 `cd <worktree> && until … do sleep 20; done` 守望命令把目录锁死了，反复删不掉还以为是 daemon。**判据**：`git worktree list` 已不含该树（git 侧已注销）但 `Test-Path` 仍 true，且没有任何 gradle/kotlin 进程 → 基本就是自己的后台 shell。

彻底删干净的最后一步：PowerShell 递归逐文件 `Delete()` 并统计失败数（`锁定文件数: 0` 即全部可删），再删空目录。顺带一条：**起守望/轮询类后台命令时别 `cd` 进要删的目录**，用绝对路径参数或 `git -C <path>`。

**Windows 长路径的另一副面孔（2026-11-27 实测）**：同一层失败可能报 `Filename too long` 而不是 `Invalid argument`——本轮 `git worktree remove .worktrees/t-perfsweep34 --force` 即报此错（`build/` 下 Kotlin 缓存的深层路径超限）。最稳处置是 **robocopy 空目录镜像法**，不要只靠 `Remove-Item -LiteralPath`：

```powershell
$empty = '<某空目录>'
New-Item -ItemType Directory -Force -Path $empty | Out-Null
robocopy $empty '<要删的树>' /MIR /NFL /NDL /NJH /NJS /NC /NS | Out-Null
Remove-Item -Recurse -Force '<要删的树>' -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force $empty
```

robocopy 自带长路径处理，能清掉 `Remove-Item` 清不动的深层文件；镜像后目录已近似空，`Remove-Item` 只负责摘空壳。删完**必跑 `git worktree prune`**，否则 `git worktree list` 仍挂着那条记录。

**长路径的轻量解法（2026-11-27 再测）**：`git worktree remove --force` 报 `Filename too long`
后，先 `git worktree prune`——登记一清，再 remove 会报 `'.worktrees/<名>' is not a working tree`
（属正常），此时目录只剩文件系统残留，用 `\\?\` 前缀一次删掉即可，不必上 robocopy：

```powershell
$p = '\\?\F:\code\...\.worktrees\rp-xxx'
if (Test-Path -LiteralPath $p) { Remove-Item -LiteralPath $p -Recurse -Force }
```

另一半失败原因通常是**在途 gradle/Kotlin daemon 还在写该树的 `build/`**（见表②③），先停进程再删；
删完必 `git worktree prune` 回读。

另一条易误判：`git branch -d` 在「worktree 元数据还在、目录已删」的中间态**也能成功**——本轮 worktree 删除报错、紧跟着的 `branch -d` 却绿了。别因为删除报错就以为分支没删，用 `git branch --list <name>` 回读确认。

相关：[[pitfall-shared-worktree-cross-lane-test-pollution]]、[[pitfall-worktree-remove-longpath]]、
[[feedback-commit-other-lane-dirty-files-judge-by-diff]]、[[project-merge-preview-trio-20261113]]