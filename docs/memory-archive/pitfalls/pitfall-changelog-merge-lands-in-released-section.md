---
name: pitfall-changelog-merge-lands-in-released-section
description: CHANGELOG 条目落进「已发行段」的两种形态——①合特性分支时 [Unreleased] 条目被自动并进已发行段；②修复提交在打 tag 之后直接回填进已发行段（working-tree CHANGELOG 会说谎，判断某版真发了什么要查 tag 树 / changeNotes / preview / 内测说明）——合流及发行原料准备时都要核对段落归属，长期文档编号也会两边撞号
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_77c4d0ef-5171-4662-a185-3b0b523b7768
---

**规则**：特性分支的 `CHANGELOG` 条目写在 `[Unreleased]`，但它 `git merge master` 时如果 master 已经发过版
（`[Unreleased]` 段被发行批删掉/挪走），这个条目会被**自动合并进最新的已发行段**，并和该段原有的
`### Added` 并存变成两个 `### Added`。表现不是冲突（git 报 Auto-merging、无 CONFLICT），最容易一路过。
合流后必须做两件事：①`grep -n "^## \[" ` 看段落结构，确认新条目落在 `[Unreleased]`；②核对已发行段
零改动（发行段不可追加条目，见仓内 AGENTS.md 第 6/8 条）。修法是**新建 `## [Unreleased]` 段把条目挪上去**，
不是删条目。

同类第二处：长期文档的**编号会两边撞号**。本轮 `docs/LESSONS.md` 分支侧编 L102/L103，master 侧同期也占了
L102/L103（还多一条 L104）——合并时冲突段要「两边内容都保、分支侧改号」（本次改 L105/L106）并在条目里
加一句「对齐轮注：本支原编 L102，撞号改编」，保持编号连续、`grep -c '^### L'` 递增。

**证据（2026-11-26）**：`mapper-method-preview` 合 master 时只有 `docs/LESSONS.md` 一个真冲突；
`CHANGELOG.md` 报「Auto-merging CHANGELOG.md」无冲突，但合并结果里 T-MapperMethodSqlPreview 的条目
落在已发行的 `[2026.11.26-beta.1]` 段（该段因此出现两个 `### Added`）。手工移到新 `[Unreleased]` 后
结构复检：`## [Unreleased]` 在最前、已发行段 `grep T-MapperMethodSqlPreview` 命中 0、Unreleased 段条目 1。

**第三种形态：灾后恢复把已归档段整段插回，同时把在役条目挤成「浮空」（2026-11-27 发行前实测）**。
`9c1a1b724`（11-26 灾后恢复，原提交未推送即丢失后从会话库重建）把**早已归档进 `docs/变更记录/发行-2026-08.md`** 的
`## [2026.8.13]` 整段重新插回 `CHANGELOG.md` 顶部（M15 段在文件里出现 3 次），随后 `4594a54d5` 又在其上方新加一个
空 `[Unreleased]` —— 结果**原本 Unreleased 里的 5 条 beta 期条目被顶到「无版本标题」的位置**，读起来像 8.13 段
的尾巴，`grep '^## \['` 看着结构正常、`grep '^### '` 也能数出节，**只有逐条比对版本区间才发现条目挂错了版本**。

识别判据（三条任一即中）：
- 同一段落的条目标题（如 `M15 官方 API 全覆盖`）在全文 `count > 1`；
- `docs/变更记录/发行-YYYY-MM.md` 归档分册里已有的版本段，在 `CHANGELOG.md` 里又出现一份；
- 某个 `### Fixed` 块里混着**属于不同版本**的提交哈希（按 `git log` 归属能区分）。

修法＝**从损坏提交的父提交取回干净文件**（`git checkout <bad>^ -- CHANGELOG.md`），再把区间内新条目按原内容放回
正确段落——**不要试图手工删重复段**，因为「哪一份是原始、哪一份是恢复时抄的」只有父提交能回答。删之前必核归档
分册内容齐全（本例实证：归档 8.13 段 86 条原始条目齐全，M15/M14/M13/M14.6/M14.7 全在；被误判成「缺失」的 9 条
其实全是 beta 期新条目，本就不属 8.13 段）。修完复检：全文 450 条 `- **` 条目去重后仍 450（零重复）、本版段条数正确。

同族第二处（同轮发现）：**描述机制的文字会停在「已被推翻的中间修法」**。`T-MapperPreviewOrder` 条目原文写
「预览图标单独成 provider 并注册在跳转之前——平台慢趟按 provider 顺序收集」，而那正是 `6c1dc40a6` 推翻的修法
（用户第三次报障后改为 `Alignment.LEFT/CENTER` 分列）。改后版本的条目没人回头改这句，于是**账本记着一条已被证伪的机制**。
判据＝拿条目里的机制描述去对**当前**源码注释与守护测试；对不上就按现在的实现改写，别只改结论词。

**合流用 merge 不用 rebase（2026-11-27 定例）**：本仓 CHANGELOG 条目**内嵌提交哈希**（形如「T-PerfSweep34 券01，`3e43473`」），所以特性分支合 master 一律 `git merge --no-ff`，**不能 rebase**——rebase 会重写该支全部 commit sha，CHANGELOG 里已落的哈希立刻与真实历史对不上，且事后无处追溯。代价只是多一个 merge commit。

**Why:** 「没有冲突标记」不等于「合对了」；CHANGELOG 是发行批三处一致核对的对象，段落污染会让下一版
发行说明多出不属于本版的内容，且事后极难回溯。
**How to apply:** 合流后固定检查 `grep -n "^## \[\|^### "` 的段-节骨架 + 已发行段是否被追加；
见 [[pitfall-branch-merge-doc-adjudication]] 的合并裁决口径。