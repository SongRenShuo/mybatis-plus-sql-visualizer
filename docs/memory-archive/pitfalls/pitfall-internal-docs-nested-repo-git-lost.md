---
name: pitfall-internal-docs-nested-repo-git-lost
description: docs/内部 是独立私有仓的嵌套副本，.git 一旦丢失会静默降级为普通目录——父仓 gitignore 掉所以 git
  status 全绿，文件缺失没有任何提示
metadata:
  node_type: memory
  type: project
  originSessionId: sess_17734e46-35c0-4437-8e44-d21ba8b709df
---

`docs/内部` 是独立私有仓 `sql-visualizer-internal-docs`（Gitee，private）的**嵌套工作副本**，被父仓 `.gitignore:113` 忽略。2026-11-28 发现它**已失去自己的 `.git`**，降级成了普通目录：远端 18 篇在位，本地只剩 2 篇未入库稿，丢了 16 篇而无人察觉。

**为什么没被发现**：父仓把整个 `docs/内部/` 忽略了，`git status` 永远干净；而这个目录本身没有 `.git`，也就没有 `git status` 能报「你少了 16 个文件」。两层都瞎。

**判据**：在 `docs/内部` 里跑 `git rev-parse --show-toplevel`——返回父仓路径就是丢了（正常应返回 `docs/内部` 自己）。或直接 `ls -d .git`。

**恢复步骤**（本次实测可行）：`git init` → `git remote add origin https://oauth2:<token>@gitee.com/...` → `git fetch origin master` → `git checkout -f -b master origin/master`。用 `-f` 前先把磁盘内容整体备份，因为磁盘文件是未跟踪态，`checkout` 会被拒（内容其实与远端一致，只是 CRLF/LF 差异）。

**防复发**：父仓 `.gitignore:112` 有「`git clean -x` 会连此目录一并删除」的注释，但那只是删内容；**`.git` 丢失是另一码事**，两种都会让文档静默蒸发。定期在 `docs/内部` 里跑一次 `git status` + `git log --oneline -1` 确认它还是活的。

另：该仓的 `.md` 都放子目录（`调研报告/`、`研发记录/`、`开发计划/`、`审计记录/`），根目录只留 `README.md`。散在根目录的稿子就是「从未入库」的信号。
