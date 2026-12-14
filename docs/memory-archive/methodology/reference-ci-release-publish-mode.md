---
name: reference-ci-release-publish-mode
description: 发版固定路径 gate → publish → gitee --from-github——publish 复用门禁产物不重建；release 环境 2026-11-09 起已自动通过且只允许 master 部署（旧的人工审批可用 API 代批）；不要下载 build-outputs 工件（28MB 走 Azure blob 极慢）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_33620d7f-a4ec-4f92-8fbe-dcd146afc43f
---

# CI 出包与发行审批（2026-11-07 实操定型）

## 固定三段

1. push master → `build-plugin.yml` **`mode=gate`**（15 job：build / test×5+fast / verifyplugin / verify×3 / marketplace×3 / gate；publish skipped）。
2. **`mode=publish` + `run_id=<gate 的 run id>`**：只下载那次成功门禁的 `plugin-<run_number>` 工件，不重建不重跑，建 GitHub Release（版本号含 `-` 时自动 `--prerelease`）。
3. `python dev-support/gitee-release.py --version X --notes <发行说明> --from-github --yes [--prerelease]`：从 GitHub Release 取同名附件同步到 Gitee（sha256 校验）。

## 两条硬经验

- **别去下载 `build-outputs` 工件**（约 28MB）：`/actions/artifacts/{id}/zip` 302 到 `productionresultssa*.blob.core.windows.net`，直连实测 240s 只到 9.8MB（≈41KB/s），两次尝试都超时。publish 模式在 GitHub 侧取件，几秒完成。
- **（2026-11-09 起已不再是现状）`environment: release` 曾配 required reviewers → publish job 停在 `waiting`**（其余 job 全 skipped）。代批 API：
  - `GET /repos/{o}/{r}/actions/runs/{run_id}/pending_deployments` → 返回元素形状是 **`[{"environment": {"id": 123, ...}}]`**（**不是** `environment_id`，按后者取会 KeyError）。
  - `POST` 同一 URL，body `{"environment_ids": [123], "state": "approved", "comment": "..."}` → 200，job 立即继续（2026-11-07 用户授权后实做，deployment 7615170737）。

## release 环境已改「自动通过 + 仅 master」（2026-11-09 用户拍板执行）

用户问「批准这事要不要改自动」，结论是**改**，并且同轮实测落地：

- **现状**：`release` 环境（id `25310285471`）`protection_rules` 只剩 `branch_policy`，**required reviewers 已清空**；`deployment_branch_policy` = custom，白名单只有 `master`(branch)；`wait_timer` 0。
- **改动方式**（API，非 UI）：`PUT /repos/{o}/{r}/environments/release` body `{"wait_timer":0,"prevent_self_review":false,"reviewers":[],"deployment_branch_policy":{"protected_branches":false,"custom_branch_policies":true}}` → 200；再 `POST .../environments/release/deployment-branch-policies` body `{"name":"master","type":"branch"}` → 200。回读判据＝`protection_rules` 里没有 `required_reviewers`、分支白名单含 master。
- **理由**：审批人与派发方是同一账号（令牌能 dispatch 就能自助 approve），审批不构成独立复核，只会在无人值守时静默等待——2026-11-09 实测 publish job 在 `waiting` 停了 12 分钟才发现。
- **语义边界（用户追问过）**：`mode=gate` 的 publish job `if` 条件（`mode=='publish' || (mode=='release' && gate success)`）不成立、永不启动 ⇒ 「只想跑全量门禁」选 gate 不可能触发发布；`release`/`publish` 只有从 master 发起才被环境放行。
- 将来若加协作者、或要求第二人过目，再把 reviewer 加回；那时它才是真审批。

## 本机没有 `gh` CLI：用 curl 打 workflow_dispatch（2026-11-09 实测）

`gh: command not found`、`C:\Program Files\GitHub CLI` 也不存在 ⇒ 触发与查询全部走 REST：

```bash
TOKEN=$(python -c "import json;print(json.load(open('.local/github-token.json',encoding='utf-8'))['github_personal_access_token'])")
# 触发：204 = 已受理（无响应体）
curl -s -o /dev/null -w "dispatch_http=%{http_code}\n" -X POST \
  -H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" --noproxy '*' \
  https://api.github.com/repos/SongRenShuo/mybatis-plus-sql-visualizer/actions/workflows/build-plugin.yml/dispatches \
  -d '{"ref":"master","inputs":{"mode":"gate"}}'
# 找 run id：display_title 形如「插件 CI（gate）· master」，head_sha 用来对发行提交
curl -s --noproxy '*' -H "Authorization: Bearer $TOKEN" \
  "https://api.github.com/repos/SongRenShuo/mybatis-plus-sql-visualizer/actions/runs?per_page=5"
```

- **必须带 `--noproxy '*'`**：本机代理探测常不通，GitHub 走直连才快；带上代理会绕路或超时（`push-all.ps1` 也是同样的直连兜底）。
- **不要用命令行传中文**（例如 `notes` 的发行说明路径）：Git Bash 会把中文写歪；省略 `notes`，CI 会按版本号在 `docs/发行说明/` 下自动匹配。
- 令牌只从 `.local/github-token.json` 读，**不要** `git credential fill`（会弹 GCM GUI）。

## 本地出包兜底

默认沙盒的 `jsqlparser-5.3.jar` 常被别的会话 runIde 占着，`:prepareSandbox` 报「请求的操作无法在使用用户映射区域打开的文件上执行」。处置（`build.gradle.kts:228` 既有约定）：临时在 `intellijPlatform {}` 里加 `sandboxContainer = layout.buildDirectory.dir("MPSV-Release-<tag>")`，跑完 `git checkout -- build.gradle.kts`，**不 kill 别人的进程**。

## 回填后两侧都要改正文

Gitee `PATCH /releases/{id}`（必须带 `tag_name`/`name`/`prerelease`，见 [[pitfall-gitee-release-body-patch]]）；GitHub `PATCH /releases/{id}` 只传 `body` 即可。镜像脚本复制的是回填前的正文，所以两侧都得补。

相关：[[project-release-20261107-beta1]]、[[project-release-workflow]]、[[project-dual-repo-github-mirror]]。
