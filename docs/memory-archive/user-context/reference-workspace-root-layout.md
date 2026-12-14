---
name: reference-workspace-root-layout
description: 外层工作区根目录 F:/code/Java/Gitee/SongRenShuo 的构成与可回收面——20261102 实测约 68GB 已清 51GB（F 盘 22G→73G）；2026-11-18 F 盘再告急仅剩 208M，第二轮清 12 项 build/.tmp 回收约 30G（→30G 可用），含 gradle-home 59G 拆分与 du/占用进程口径
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_5748747e-3c6c-44b8-a5ed-37b2996aaae3
---

`F:/code/Java/Gitee/SongRenShuo` 是**工作区根目录、本身不是 git 仓库**（外层无 `.git`），多仓 + 多 worktree 并排。20261010 首次盘查（散文件/废弃副本 ≈3.9GB）→ **20261102 全量实测重登**：45 个顶层目录合计 **≈68GB**，其中 **≈58GB 是可再生的构建产物、录制帧与浏览器 profile**。F 盘当时 245G 已用 223G、仅剩 22G。

## 20261102 清理已执行（用户授权，实回收 ≈51GB）

下表是清理**前**的读数，已按用户授权的 A/B/C2–C6/D/E/F 六组执行完毕，F 盘可用 22GB→73GB。逐项实测值与保留面见 [[project-workspace-disk-cleanup-20261102]]。清理后关键目录：主仓 945M、dev 1.29G、k2j 916M、insight 583M、jvtools-home 175M。

**未清（授权外或不能动）**：`_ide261` 6.2G、G 类老仓库 ≈1.8G、`mpsv-sql-insight`（298 未提交）、docs 四树、`openget`、`mpsv-bounty-budget-docs`、`sql-visualizer-recording/record/perf`。

## 20261102 实测：可回收面（清理前快照，按收益排序）

| 类别 | 路径 | 体积 | 性质 |
|---|---|---|---|
| runIde 沙盒 | `mybatis-plus-sql-visualizer-dev/build` | **13.4G** | 9 个 `MPSV-*` 沙盒 + test-sandbox + reports |
| 同上 | `-kotlin-to-java/build` | **6.9G** | test-sandbox 2.9G + 7 个沙盒 |
| 同上 | `mpsv-sql-insight/build` | **6.2G** | 6 个验收沙盒各 ~780M |
| 同上 | `mybatis-plus-sql-visualizer/build` | **5.1G** | 含 `libs/`+`distributions/`（发行包，删则需重 build） |
| Chrome profile | `jvtools-home/.tmp-hot/accept/` | **10.4G** | **60 个 profile 目录**各 170–214M，IAB 自动化跑完未清；`.gitignore:17` 已忽略 |
| 录制帧 | `mybatis-plus-sql-visualizer/record` | **6.2G** | `perf/` 5.9G＝**34,633 张 png** 逐帧中间产物（`.gitignore:77`） |
| 跨版本 IDE | `_ide261/` | **6.2G** | idea261 解压 4.2G + **同版本 zip 1.5G（与解压副本重复）** + run 434M |
| 平台沙盒 | `.intellijPlatform/sandbox` | **2.0G** | 删后重建需重拷 `idea.key` |
| 探针/截图 | `_icon_probe` 395M / `mpsv-walk` 336M（2139 png）/ `_mcp261_probe` 68M / `_fr45_probe` 16M | ~0.8G | 一次性调研产物 |
| 历史备份 | `.git-backups/` | **489M** | 20261019 历史重写备份（pre-hprof 181M + verify-remote 51M + verify-final 55M + corrupt pack 60M） |
| Gradle 缓存 | 四仓 `.gradle/` | 716M | 增量编译缓存 |

已合并、可移除的旧 worktree（体积都很小）：`mpsv-bounty-admin/-admin-ui/-budget-admin/-budget-ui`、`sql-visualizer-admin-dev`——`merge-base --is-ancestor <b> origin/master` 全 True、ahead=0。

**不能动**：四个在役 worktree（`-dev`/`-kotlin-to-java`/`mpsv-sql-insight`（当时 298 个未提交文件）/docs 四树）、`openget`（11 个未提交）、`mpsv-bounty-budget-docs`（ahead=1 未合并）、`sql-visualizer-recording/record/perf` 1.2G（**是 git 跟踪的** 42 个文件，删了会显示改动）。

## 两条测量口径（踩过才定）

- **`du -sh` 在这个目录上不可用**：300s 超时（node_modules + build 深路径太多）。改用 PowerShell 逐目录 `Get-ChildItem -Recurse -Force -File | Measure-Object Length -Sum`，写 `.ps1` 跑并后台化。
- **worktree 的 `node_modules` 多是 junction**，不是实体副本：`mpsv-bounty-*` 四个指向 `sql-visualizer-admin/node_modules`，`docs-dev`/`budget-docs` 指向 `docs/node_modules`。真实体只有 3 份（admin 279M / docs 189M / docs-artcraft 212M）。**按目录名逐个 `du` 会把同一份算好几遍**；删 junction 零收益还连坐。
- 判 worktree 身份用 `git worktree list`；**`.git` 已被破坏的孤儿目录对它不可见**（判据见 [[pitfall-worktree-remove-longpath]]）。

## 保留理由（被文档按名引用，20261010 判据仍然有效）

- `mpsv-walk/` —— `docs/变更记录.md`、多份开发计划、验收文档按文件名引用（如 `mpsv-walk/ide-21-attach.png`、`mpsv-walk/mcp_full.py`）。
- `mpsv-walk-proj/` —— 变更记录明写「原插件仓外那份保留（复现步骤与驱动脚本仍引用）」。
- 已交付的 `mpsv-gif-rec/` 目录虽空，但 `docs/验收文档/` 仍有 2 处引用 `mpsv-gif-rec/record/gifkit.py`＝**悬空引用**，属于应登记而非静默删除的项。

**20261010 旧账（已大部分被后续轮次吸收）**：散落文件 46 个 / 8.1MB（`_clog.txt` 类加载日志、gifrec/tkdrop 日志、提交信息草稿，grep `docs/` 零引用）；四个整项目副本 ≈3.8GB（`mpsv-agent-config-locate`/`mpsv-hql-colmap`/`mpsv-prewarm-late-recover`/`mpsv-guide-enhanced`，`.git` 已随注销消失、对应分支早删）；构建/失败证据快照 ≈101MB。判副本能不能删**别只信 docs 的「零独有提交」**：把副本文件清单与 master 树 `comm -23` 做差再逐条查来历（方法同 [[pitfall-cherrypick-port-contains-blindspot]]）。

**并行会话会边扫边动**：20261102 那次扫描过程中 `mpsv-artcraft-a/b/c` 三个 worktree（各 85.6M，其 `.git` 指针指向 docs 仓）**在两次 ls 之间被外部删掉**。清理前必须重跑 `git worktree list` 对账，不能拿几分钟前的快照动手。

**Why:** 「外层散了一堆东西、哪些能删」是要反复回答的问题，且误删证据目录/在册 worktree 代价高；把「哪些零引用、哪些被文档按名钉住、哪些是可再生构建产物」一次盘清可复用，20261102 的实测把重心从「散文件/副本」换成了「build 沙盒 + Chrome profile + 录制帧」三大块。
**How to apply:** 用户再问清理时先跑 `git worktree list` 与 `git status --porcelain`（并行会话可能正在动），再用 PowerShell 逐目录量体积；`mpsv-walk`/`mpsv-walk-proj`/在册 worktree/17 个仓一律不动；要瘦身 `mpsv-walk` 应迁私有仓 `sql-visualizer-internal-docs` 而非删。条目与 `docs/开发计划/20261010-1407-T-RepoLayout-*`（O-138，计划态未实施）的「目录结构复查」互补——那份管仓内，本条管仓外。

## 2026-11-18 F 盘再度告急 → 第二档清理（用户授权「第一档：零风险 删」）

**背景**：F 盘 245G 已用 244G、仅剩 **208M**（比 20261102 那次更狠）。此轮重心不在外层散目录，而在 **Gradle home + 各工作树 build/**——距上次清理约半个月又把空间吃满。

**F 盘全局实测体积（2026-11-18）**：
- `F:/gradle-home` **59G**（最大头）：`caches` 49G（其中 `modules-2` 18G、`caches/9.7.0` **30G＝当前版本不能动**、`7.5+8.2+8.5` 旧版合计 756M、`build-cache-1` 451M、`jars-9` 570M、`transforms-3` 109M）；`mpv-verifier-home` **6.7G**（243/253/262 三套老 IDE 的 marketplace 验证沙盒）；`.tmp` **1.6G**；`wrapper` 841M；`daemon` 537M；`jdks` 7.7M。
- 其它大头：`F:/gradle-home-cf` **4.7G**（另一份 gradle-home 副本，疑废弃）、`F:/zcode-migration` **2.7G**（迁移目录，未动）、各仓 `.git` 主仓 415M。约 150G 落在 `F:/data`、`Downloads`、`BaiduNetdiskDownload`、AutoCAD/blender 素材等个人目录（超出「工作树/临时文件」范围，未纳入）。
- 11 个工作树 `build/` 合计 **≈9.5G**：master 3.3G / dev 2.8G / k2j 2.4G / insight 138M / `t-perfsweep31` 398M / `t-rollback-preexec` 120M / `T-SqlPreviewStandalone` 106M / `t-security-audit-fixes` 81M / 三个小 worktree 各 34M。

**判定口径**：当前 wrapper = `gradle-9.7.0-bin`（腾讯云镜像）⇒ `caches/9.7.0` 是当前构建前提，不能删；`7.5/8.2/8.5` 是纯历史，可删。删前先 `python C:/Users/USER/.zcode/cli/parallel_tasks.py check`——本轮活跃任务 `win-package`/`desktop-trash` 都在 **7shell 仓**（不同仓、沙盒在 7shell 目录），不在删除范围，安全。11 个工作树 `git status --porcelain` 全 0 ⇒ `build/` 全是可重建产物。

**已执行（用户点名「第一档：零风险 删」）**：PowerShell `Remove-Item -Recurse -Force -LiteralPath` 删 11 个工作树 `build/` + `gradle-home/.tmp` = **12 项成功**。唯一失败 `gradle-home/daemon`：`daemon-81916.out.log` 被活跃进程占用（有活 daemon 正在写）——**强删在用目录有风险，原样保留是正确处置**。结果 **F 盘可用 208M→30G（回收约 30G，使用率 100%→89%）**，四个主树 build/ 回读确认 GONE。第二档（旧 Gradle 版本缓存 756M 等）本轮未做。

**Why:** 距 20261102 仅半个月 F 盘又从 73G 掉到 208M，证明「build/ 沙盒会持续吃满盘」是复发形态而非一次性；且这次大头从外层散目录转到 Gradle home，[[reference-workspace-root-layout]] 原账只覆盖外层，需补这条才能复用。
**How to apply:** 用户再报「空间不足」时，除了外层散目录，**必查 `F:/gradle-home` 一级/caches 子目录**（用 `du -d 1 -h | sort -h`，注意大目录逐个子目录 `du` 会反复超时、被移后台；`du -sh` 对 59G 海量小文件很慢）。零风险档＝各工作树 `build/`（先确认 `git status` 干净）+ `gradle-home/.tmp`；被进程占用的目录（daemon 日志）跳过而非强删；`caches/9.7.0`/`wrapper` 是当前版本命脉不动。
