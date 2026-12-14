---
name: sql-visualizer-admin-cloud
description: 管理后台/官网云侧（sql-visualizer-admin 仓，CF Worker+D1+KV+R2）运维要点——api.* 子域已退役（免费 SSL 不覆盖二级子域且零消费者）、T-PostNoMaxId 已上线部署、CF 免费额度瓶颈=KV 写 1000/天、部署与诊断命令
metadata:
  node_type: memory
  type: project
  originSessionId: sess_99e4f134-4b60-4599-99f6-6640d9f7e97a
---

官网/需求池云侧运维（同级仓库 `F:\code\Java\Gitee\SongRenShuo\sql-visualizer-admin`，Cloudflare Worker + D1 + KV + R2 + PushPlus）。完整运行手册在仓库 `docs/云端资源与免费额度-说明文档.md`（额度表/Runbook/升级决策都在里面，勿在本记忆重复维护）；本条只记手册之外或手册曾过时的点。

## 已定案事项（2026-09-14）

- **api.* 子域退役（2c0a438）**：`api.sql-visualizer.jvtools.cn` 是二级子域，免费版 Universal SSL 通配 `*.jvtools.cn` 只覆盖一级（openssl 对照实证：主域有 CN 证书、api.* 直接 TLS alert 40），且零消费者——插件/文档站/管理后台的 `/api/v1` 全部走 Pages Functions 代理，而 Pages Function 的 `UPSTREAM` **写死 workers.dev**（docs 仓 `functions/api/v1/[[path]].ts`），与 api.* 路由无关。已删 DNS CNAME + Worker 路由 + `wrangler.toml` routes 块，运行手册各处 API 入口表述已更正。
  - **坑：wrangler 从 config 移除路由后重新 deploy 并不会删除 zone 里既有的路由**——须走 API `DELETE /zones/{zone}/workers/routes/{id}`（token 需 Workers Routes 权限；早期 `.cf-token` 没有，用户手动补权后 deploy 才报出真实路由清单）。
- **T-PostNoMaxId 已上线（a853003，部署版本 755e0074）**：postNo 生成 `SELECT COUNT(*)`（每次提交全表扫）→ `SELECT MAX(id)`（PK 索引 1 行；AUTOINCREMENT 单调不复用，硬删后也不撞号——COUNT 方案反而会撞）。vitest 98/98。D1 行读 500 万/天是提交量增长后的第一瓶颈，表 1 万行时 COUNT 方案约 500 帖/天触顶。
- **CF 免费额度评估结论**：最紧=**KV 写 1,000/天**（每次带附件提交≈2 写：upload+posts 限流各一 → 约 500 帖/天上限，被 5 次/小时/IP 天然约束，多 IP 场景才需担心）；次紧=D1 行读（COUNT 已修）；Workers 4 笔/带附件提交（Pages 代理+Worker 各计一笔×2 接口）→ 2.5 万帖/天；R2 10GB≈8.5 万个 120KB 堆栈附件；PushPlus 聚合后非逐条。当前实际用量：D1 356KB、R2 5 对象 34KB——离额度极远。
- 运行手册 §五 风险 1「rate-limit.ts 的 kv.put 无兜底」**已过时**：20260913 已加 safePutCount fail-open try-catch（KV 耗尽只会放行不计数，不会 500）。
- **附件下载响应头补 charset（03ca678，部署版本 19ab8e22）**：插件上传的 .txt 堆栈附件在浏览器里中文乱码，真机下载逐字节核验**字节是合法 UTF-8**（存储无损）——根因是 R2 对象 `httpMetadata.contentType` 为上传时的 `text/plain`，不带 charset，浏览器对无 charset 的 `text/plain` 按本地编码猜（中文环境猜 GBK）。修复=`GET /feedback/files/*` 对 `text/*` 且未带 charset 的响应补 `; charset=utf-8`（**字节不动**，历史附件一并修好）；新增 `tests/attachment-charset.test.ts` 4 例（补 charset / 已有 charset 不重复追加 / 非文本原样 / 内容不变），vitest 102/102 绿。注意附件响应带 `Cache-Control: max-age=3600`，用户浏览器可能缓存旧头，须强刷验证。插件侧同时给附件写了 UTF-8 BOM 自描述（见 [[t-feedbackerr]] §第三轮）。
  - **可复用判定**：附件/文件类乱码先 `curl` 下载看字节（合法 UTF-8 三字节序列 vs GBK 两字节）＋看 `Content-Type` 有没有 charset。字节对＝展示层问题（改响应头）；字节错＝写入侧问题（改上传/落库编码）。

## 分支卫生（20260921 扫描，未动）

- 本地三条分支：`master`（HEAD，已推 origin/master）、`dev`（`0a3488d`，已完全并入 master、落后 28、**无上游**）、`workbuddy/master-80a2cf3d`（`a82ddbc`，已并入 master、落后 22、无上游）。远端 `ls-remote` 只有 master——后两条从未推送，但内容全在 master 里，属可清项。
- 两条各挂一个工作树：`dev` 在 `F:/code/Java/Gitee/SongRenShuo/sql-visualizer-admin-dev`；`workbuddy/master-80a2cf3d` 在 `C:/Users/USER/WorkBuddy/Worktrees/sql-visualizer-admin/master-80a2cf3d`——**后者属 WorkBuddy 工具的工作树，删前须确认该工具没在用**（本仓 worktree 列表里能看到它，不在 SongRenShuo 目录下，易被漏掉）。

## 部署与诊断命令（仓库根目录）

```bash
export CLOUDFLARE_API_TOKEN=$(cat .cf-token)
npx wrangler deploy                      # 部署（会列出生效路由与 cron）
npx wrangler deployments list            # 确认版本 100% 生效
npx wrangler d1 execute sql-visualizer-admin --remote --json --command "SELECT ..."   # 直查线上库
npx wrangler r2 bucket info sql-visualizer-attachments
curl -s -o /dev/null -w "%{http_code}" "https://sql-visualizer.jvtools.cn/api/v1/feedback/posts?size=1"   # 冒烟（Pages 代理主入口）
```

- 限流：`POST /api/v1/feedback/posts` **5 次/小时/IP**（计在 handler 前，超限落 `submit_flood` 告警）——探测时别把 429 当 bug。
- 本地噪音文件（`.local/*`、`admin/components.d.ts`）不参与 Worker 打包，部署前 `git diff src/` 确认即可。
- 测试：`npm test`（vitest，Node 22 fake-d1 用 node:sqlite，配置已就绪）；**部署到生产是外发动作**，须用户明示（本次「你来部署下」即授权一次）。

## 待办（承接自 t-feedbackerr 归档，2026-09-15 第九次精简）

- FR-0023 测试帖待用户后台清理（gzip 假失败诊断时写入的验证帖）。
- 插件附件上传路径仍未端到端验证过成功（`fb_attachments` 恒 0 行）——复诊用上方 D1 命令＋[[pitfall-http-error-body-swallowed]]，详细过程见归档 `docs/memory-archive/bug-fixes/t-feedbackerr.md`。

**Why:** api.* 的证书缺口与「wrangler 不删既有路由」都是账号/工具侧行为，代码里看不出来；CF 免费额度的真实瓶颈（KV 写）与手册过时点直接影响容量判断。
**How to apply:** 云侧问题先查运行手册，再对照本记忆的过时标注；动 DNS/路由/部署属外发操作，逐次向用户确认；容量类提问按「每次提交 4 Workers 请求 + 2 KV 写」折算。反馈链路插件侧见 [[t-feedbackerr]]。
