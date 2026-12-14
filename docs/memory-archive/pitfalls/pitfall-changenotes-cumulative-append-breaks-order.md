---
name: pitfall-changenotes-cumulative-append-breaks-order
description: 内测 changeNotes「内容累计」把上一发整块贴到 ul 尾部，会让上一发的新功能/修复排到本发优化之后；check-change-notes.py 的 C7 只校验 html 与 preview 逐条相等、两边一起错位照样绿——必须人工对三处清单的条数与顺序，并按 CHANGELOG 的 Added/Fixed/Changed 落位
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_3ae51f21-20261127
---

**规则**：内测系列要求 changeNotes「内容累计」（上一发的能力并入本发块），但**并入 ≠ 追加到 `<ul>` 末尾**。
把上一发整块内容贴在尾部，读者看到的顺序就变成「本发优化 → 上一发新功能 → 上一发修复」——优化段被夹在中间、
新功能与修复排到了优化之后。正确做法：先**合表**（本发 + 上一发全部条目）→ 逐条标性质（新功能/修复/优化）→
按「新功能 → 修复 → 优化」整体重排。

**判据盲区（关键）**：`check-change-notes.py` 的 **C7 只校验「html 本版 `<li>` 与 preview.changeNotes 逐条相等」**。
两边一起错位时它**照样绿**——跨分区错位它完全看不见。所以这条只能靠人工：
①三处清单（`gradle/plugin-change-notes.html` 的 `<li>` / `update/preview.update.json` 的 `changeNotes` /
内测说明的编号列表）**条数与顺序同时一致**；②再对照 `CHANGELOG.md` 的 `### Added` / `### Fixed` / `### Changed`
分节逐条落位——CHANGELOG 是按性质分节的，天然有序，是唯一可比对的真值。

**已发 zip 内嵌的是打包瞬间文本**：发行后才发现顺序问题，只改仓内 `plugin-change-notes.html` +
`preview.update.json`，**不前移 tag、不重打 zip**（zip 内那部分随下版生效），Gitee 正文另用 PATCH 同步。
**PATCH 只改正文时别用 `gitee-release-update.py`**——它会删旧附件再重传；改用 by-id
`PATCH /releases/{id}` 并传 `tag_name` / `name` / `body` / `prerelease` **四字段**，漏 `prerelease`
会把内测版静默改成正式版。

**证据（2026-11-27，v2026.11.27-beta.1）**：用户直接报「变更日志没按新功能、修复、优化的顺序排列，现在有点乱」。
实查 html：beta.2 的 6 条累计内容整块贴在尾部，其中「自研 Wrapper 子类预览」（新功能）、「双应用丢 SQL」
「设置落点」（修复）都排在「让位开关重算范围」（优化）之后。修正 `f0ddc448f`（仓内 html + preview），
Gitee 正文 by-id PATCH 同步。同一教训已双落地：`.agents/skills/release-workflow/SKILL.md` §2 新增子条
「累计条目必须按性质归位，不许整块追加」（三个工作树同步）、`docs/LESSONS.md` **L112**，记账提交 `c0f08b341`。

**Why:** 排序规则本身早就在 skill §2 写着（2026-11-19 用户口径），踩的不是「不知道规则」而是
「累计内容怎么并」这个空档——所以补的是**实施方式**，不是再重申一遍规则。
**How to apply:** 每次内测发版写 changeNotes 时，先把上一发块里的条目抄进本发块、立刻做一次性质分拣与重排，
再跑 C7 之外的**人工三处比对**；报告里写「三处条数与顺序一致」而不是「C7 PASS」。

关联 [[pitfall-changelog-merge-lands-in-released-section]]（CHANGELOG 段落归属的另一族坑）、
[[project-release-workflow]]。
