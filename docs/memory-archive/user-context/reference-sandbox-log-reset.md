---
name: reference-sandbox-log-reset
description: 排障前把沙盒 IDE 日志归档清零的作业法——先确认沙盒未运行，再把 log/ 与 log-test/ 的内容整体移到 build/sandbox-log-archive-<时间戳>/（build 已被 gitignore），归档而非删除
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_4043a4bb-4569-4ef9-8e28-84e10cd22b20
---

# 沙盒日志清零（2026-11-13 实操）

路径：`.intellijPlatform/sandbox/<插件名>/IU-<ver>/log`（运行日志）与同级的 `log-test`（测试腿日志）。
不是 `build/MPSV-*` 那种一次性沙盒（那个也有，但日常 runIde 用的是前者）。

步骤：

1. **先确认沙盒没在跑**：`Get-CimInstance Win32_Process -Filter "name='idea64.exe'"` 里筛命令行含
   `sandbox` 的条目；为空才能搬 —— Windows 上打开中的日志文件会拒绝移动/删除。
2. **归档而不是删除**：
   ```
   ARC=build/sandbox-log-archive-$(date +%Y%m%d-%H%M)
   mkdir -p "$ARC/log" "$ARC/log-test"
   mv .intellijPlatform/sandbox/<插件>/IU-<ver>/log/*      "$ARC/log/"
   mv .intellijPlatform/sandbox/<插件>/IU-<ver>/log-test/* "$ARC/log-test/"
   ```
   目录本身保留（IDE 会往里重新写 `idea.log`）。本轮实际 217MB：`log` 71M + `log-test` 147M。
3. **确认归档不进 git**：`git check-ignore -v build/sandbox-log-archive-…/log/idea.log` 应命中
   `.gitignore:35:build/`；`git status` 保持干净。
4. 起沙盒后 `idea.log` 是全新文件，只含本次会话。

为什么值得清：同一份 `idea.log` 会跨多次会话累积（老的 `[open-perf]`、旧的报错、上一次的
`read access` 栈都还在里面），按启动行切分既费劲又容易把历史读数当成本轮读数。一次清场比反复辨认便宜。

关联：[[reference-worktree-cleanup-recipe]]、[[project-startup-read-lock-freeze-20261113]]、
[[pitfall-sandbox-log-accumulates-and-default-path]]（归档目录里那份，讲的是「怎么找到日志/怎么切会话」）。
