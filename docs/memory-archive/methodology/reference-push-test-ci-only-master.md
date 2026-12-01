---
name: reference-push-test-ci-only-master
description: 本仓 push-test CI 只监听 master——推特性分支不产生任何 run；要验分支只能 dispatch
  build-plugin.yml（branch 输入）或合流后推 master；读失败用例用 gh run view --log-failed
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_a383805c-722d-4353-8ff2-a7e7a0f56f84
---

2026-11-19 实测（用户令「推送监听 CI」，推了 master + 两条特性分支）：

**触发面**：`.github/workflows/push-test.yml` 的 `on.push.branches: [master]`——**推特性分支零 run**（监控脚本里该分支永远显示 `(no run yet)`）。所以「分支代码经 CI 验证」这一步，靠推送分支是做不到的。

**用户的处置选择（20261119，被问到「分支怎么补 CI」时）**：直接「**现在合流推送主分支跑**」——不走分支 dispatch。也就是说分支代码的 CI 验证默认靠合流后的 master 轮，别先问要不要 dispatch。

**两条可行路径**：
1. **合流后推 master**（本项目惯例，最省）：`--no-ff` 合入零冲突分支 → 合并态先本地跑定向 → 推 master 由 push-test 跑全量（5 片 + 快桶腿，约 11 分钟）。
2. **手动 dispatch** 验证单分支：`build-plugin.yml` 有 `workflow_dispatch` 且带 `branch` 输入，选 `mode=tests` 只跑全量分片（成本约 50 runner 分钟/支）。

**读结果**：
- 轮询 run 状态：`/repos/<owner>/<repo>/actions/runs?per_page=30`，按 `head_branch` + `status/conclusion` 判。
- 列 job 与失败步骤：`/actions/runs/<id>/jobs`（本轮两红在 `test (1)`/`test (2)` 的「分片 1/2」步）。
- **拿失败用例名走 `gh run view <id> --log-failed`**（`GH_TOKEN` = `.local/github-token.json` 的 `github_personal_access_token`，并设 `HTTPS_PROXY=http://127.0.0.1:7890`）。
- ⚠️ **别用 API 直接下载 job logs**：`/actions/jobs/<id>/logs` 会 302 到 blob 存储，urllib 跟随重定向后仍带 Authorization → **401 Server failed to authenticate**。

相关：[[project-pending-plans]]（本轮 run 44447731812 的归因与修复）、[[reference-ci-gate-dispatch-and-watch]]（归档详版：dispatch mode=gate + 轮询实操）。
