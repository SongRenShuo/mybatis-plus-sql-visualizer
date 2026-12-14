---
name: reference-ci-gate-dispatch-and-watch
description: 在特性分支上派 CI 全量门禁并盯到结论的实操（build-plugin.yml workflow_dispatch
  mode=gate + curl 204 + runs/jobs 轮询），含两个必踩的 python 调用坑（MSYS 绝对路径读不到、JSON 走
  argv 超长）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_49bc55a9-1a09-480e-ad61-37f3be32dc94
---

**派门禁（分支不在 master 时）**：`push-test.yml` 只挂 `push: branches: [master]`，特性分支推上去不会自动跑全量。正路是 `build-plugin.yml` 的 `workflow_dispatch`（本仓已有 `gate/release/publish/tests` 四档 mode）：

```bash
TOKEN=$(python -c "import json;print(json.load(open('.local/github-token.json'))['github_personal_access_token'])")
curl -s -o /dev/null -w "%{http_code}\n" -X POST \
  -H "Authorization: token $TOKEN" -H "Accept: application/vnd.github+json" \
  "https://api.github.com/repos/SongRenShuo/mybatis-plus-sql-visualizer/actions/workflows/build-plugin.yml/dispatches" \
  -d '{"ref":"<branch>","inputs":{"mode":"gate"}}'
```
返回 **204 = 已受理**（无 body）。随后 `GET /actions/runs?branch=<branch>&per_page=1` 取 run id → `GET /actions/runs/<id>` 看 `status/conclusion` → `/actions/runs/<id>/jobs?per_page=30` 逐腿 conclusion（`publish` 在 gate 模式恒 `skipped`，符合预期）→ 失败腿日志 `GET /actions/jobs/<job_id>/logs`。

**令牌位置**：工作树里通常没有 `.local/`（被忽略），从主仓 `F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\.local\github-token.json` 拷一份到工作树；`dev-support/push-all.ps1` 缺令牌时会跳过 GitHub 段并打印模板（Gitee 段照常成功），所以「摘要只显示 Gitee」＝没令牌，不是推送失败。

**两个 python 坑（本轮都踩了）**：

1. **MSYS 绝对路径 python 打不开**：`python -c "...open('/f/code/Java/.../.local/github-token.json')"` → `FileNotFoundError`（`/f/...` 是 Git Bash 的虚拟路径，原生 python 不认）。正解：`cd` 进目录后用**相对路径**，或先 `curl -o` 到 `C:\Users\...\Temp\xx.json` 再按 Windows 路径读。
2. **大 JSON 走 argv 会炸**：`python - "$JOBS" <<'EOF'` 把整段 jobs JSON 当参数传 → `/usr/bin/bash: Argument list too long`（exit 126）。正解：`curl -o <文件>`，脚本里 `json.load(open(r'C:\...'))`。

**盯结果**：`for i in $(seq 1 90); do sleep 60; …` 的后台 watcher 模式可用，但第一版常因上面的路径坑在第一轮就退出——起 watcher 后先看一次输出确认它在真轮询，别假设它在跑。

参见 [[project-test-count-report-20261114]]、[[project-github-release-pipeline]]（发行链 gate→publish）、[[reference-dual-remote-token-push]]。
