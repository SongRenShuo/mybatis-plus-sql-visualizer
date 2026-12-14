---
name: reference-force-push-master-after-squash
description: 把当天多笔修复压成一笔后强推双仓的口径——GitHub 端 URL 推送不更新 remote-tracking ref，
  --force-with-lease 会报 stale info，必须显式给 --force-with-lease=master:<旧 sha>
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_4043a4bb-4569-4ef9-8e28-84e10cd22b20
---

用户 2026-11-13：「太多了无效提交了，合并下提交信息」。做法与踩点：

1. **先确认远端与本地的对应**：`git ls-remote origin master` / `git ls-remote github master`
   必须都等于当前 tip（有别的会话推过就先停，别覆盖别人）。
2. **压缩**：`git reset --soft <首笔的父>` → 用一份写好的中文说明 `git commit -F <文件>`。
   本轮 11 笔（首开提速+补全）压成 1 笔 `bccc3fd8e`；**不要把别的会话的提交卷进来**——
   先 `git log --oneline -20` 认准自己的连续区间。
3. **推送**：
   - Gitee：`git push --force-with-lease origin master` 正常通过。
   - GitHub：`git -c credential.helper= push --force-with-lease https://x-access-token:<token>@…git master`
     报 `! [rejected] master -> master (stale info)`——因为**走 URL 推送不会更新 `refs/remotes/github/master`**，
     lease 拿的是更早的本地记录。
   - 解法：把期望的旧 sha 写死 ——
     `--force-with-lease=master:<远端实际旧 sha>`，用 `ls-remote` 拿到的值即可通过。
4. **推完复核**：两条 `git ls-remote … master` 都要显示新 sha；并行会话若在此期间推过东西，
   先 `git fetch` 看差异再决定，**不要用裸 `--force`**。

相关：[[reference-dual-remote-token-push]]（令牌通路，禁裸 `git push github` 以免弹 GCM）、
[[pitfall-multi-repo-push-wrong-target-and-ps1-ascii]]、[[project-startup-read-lock-freeze-20261113]]。
