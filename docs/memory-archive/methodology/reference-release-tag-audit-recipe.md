---
name: reference-release-tag-audit-recipe
description: 用户报「某版本没打 tag / 发行版和 tag 对不上」时的对账口径与两平台取数法，附 2026.9.9 实测结论（tag 一直在，无需补）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_2a30c15b-e5f3-4875-91fd-1d66357fd2ce
---

用户报「XX 版本没打 tag，但发行版在，能不能补一下」时，先做四方对账，别直接动手补 tag（补已存在的 tag 是空操作，push 只回 up-to-date）。

对账四方：
1. 本地 `git tag`；
2. `git ls-remote --tags origin` 与 `git ls-remote --tags github`；
3. Gitee 发行版的 tag_name —— 公开 API 无需 token：`GET https://gitee.com/api/v5/repos/songrenshuo/mybatis-plus-sql-visualizer/releases?per_page=100`，返回每条 `tag_name/name/created_at`（实测 HTTP 200、40 条）；
4. GitHub 发行版 —— 匿名 API 会被共享出口 IP 限流（`API rate limit exceeded`），改用 `releases.atom`（最新 10 条）或 `releases?page=N` 的 HTML 里抓 `/releases/tag/<tag>`，再逐个探 `releases/tag/<tag>` 的 HTTP 码。

两条容易误判的信号：
- Gitee 的 `/releases/tag/<tag>` 对未登录请求**一律 302** 到 `/repository/archive/<tag>.zip`（任何 tag 都一样），这**不是**「该 tag 没有发行版」的证据；
- `releases/tag/v2026.9.9` 返回 404 只是本仓从不打 `v` 前缀 tag（`git tag | grep -c '^v'` = 0）；仓内唯一发行版链接是 `.github/workflows/build-plugin.yml` 里的 `$tag` 变量，没写死 v。

2026-11-04 实测结论（v2026.9.9）：本地/Gitee/GitHub 三处 tag 全在，同指 `a6415837`「docs: v2026.9.9 追补发行内容」；Gitee 发行版 2026-09-10 17:08 创建、GitHub 发行版页 200 且附件 zip 在位；40 个 tag 与 40 个 Gitee 发行版 tag_name 一一对上，无「有发行版无 tag」的版本。**该 tag 打的是追补提交而非最初发行提交**（发行后新落 7 提交收入同版），若用户抱怨的是「tag 不在真正发布的那个 commit 上」，那是另一件事，须先问清具体 commit。

配套：本机 Git Bash 里 `curl -o /tmp/x.json` 后 python 读不到该文件，落盘改到仓内 `build/` 临时目录再读（见 [[pitfall-gitbash-toolchain-path-quirks]]）；发行流程本身见 [[project-release-workflow]] 与 [[project-dual-repo-github-mirror]]。
