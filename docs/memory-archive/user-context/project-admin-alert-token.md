---
name: project-admin-alert-token
description: T-BackupAlertToken（20261031）——管理后台新增「无权限机器账号 + API 令牌 + 备份告警入口」三件套，代码与测试已全绿、前端已构建，待用户授权 wrangler deploy
metadata:
  node_type: memory
  type: project
  originSessionId: sess_f96affc8-605a-44a1-b17b-c0401b5221f4
---

# T-BackupAlertToken 账号令牌与备份告警（20261031）

用户拍板「接法 A」：备份告警**复用管理后台既有通知能力**，不引第三方服务；并要求在现有账号体系上扩展——建一个**没有权限的账号**、支持给账号签发/管理令牌，便于追踪运维。

仓库：同级 `F:\code\Java\Gitee\SongRenShuo\sql-visualizer-admin`（Cloudflare Worker + D1/KV/R2，前端在 `admin/` Vue3+vite，测试 vitest）。

## 设计要点

- **权限新增 `PERMISSION_NONE=0`**：机器账号只作令牌载体，登录后读不到任何业务数据。`requireView` 挂在 `authRouter` **之后**——`/me` 与改密仍可用，否则前端登录后连「无权限」都显示不出来。
- **令牌只存 SHA-256 + 前 12 位前缀**（`bkt_` + 32 字节 base64url），明文只在创建响应出现一次；吊销写 `revoked_at` 不删行；带 scope、IP 白名单（支持 `/24`）、过期、`last_used_at/ip`。
- **令牌物理上不能越权**：只挂 `/api/v1/notify/*` 独立模块（不走 admin 的 JWT 中间件），语义收窄为「备份告警」一种，不做通用群发。
- **投递复用** `services/admin-notify.ts` 的 `deliverAdminNotify`（pushplus + webhook 双渠道、台账、失败计 `push_fail`），不另起一套。
- 限流：每令牌 30 次/小时（KV 计数）。

## 落点

- 后端：`migrations/0027_api_tokens.sql`、`core/permissions.ts`（+`canView`）、`middleware/permission.ts`（+`requireView`）、`services/api-token.ts`、`modules/admin/tokens.ts`、`modules/notify/index.ts`、`accounts.ts` 放开 permission=0、`src/index.ts` 挂载。
- 前端：`views/AccountTokens.vue`（账号选择/列表/新建/一次性明文弹窗/吊销）、`router` 增 `/accounts/tokens`、菜单「账号令牌」（仅超管）、`Accounts.vue` 增「无权限（仅令牌）」档位与行内入口。

## 读数与状态

- 新增 27 用例全绿（令牌生命周期 14 / 告警入口 5 / 无权限账号 8）；全量 `npm test` **85 文件 926 用例全绿**；`admin/ npm run build` 通过（15.3s）。
- **未部署**：`wrangler d1 migrations apply` + `wrangler deploy` 属外发动作，等用户一句话。部署后还需建机器账号 → 签令牌 → 写服务器 `/etc/svbackup/notify-token` → 真实告警联调。

## 交付物

`sql-visualizer-admin/docs/开发计划/20261031-2200-T-BackupAlertToken-备份告警令牌与账号令牌管理-开发计划.md`（§八 实施记录已回填）

**Why**：服务器被撞 16.6 万次/7 天，把「有编辑权限的后台账号密码」放上去等于丢半把钥匙；只写令牌 + 无权限账号能把「主机失守」的损失限制在「能往后台推一条告警」。

**How to apply**：续做时先确认部署授权；令牌明文**永不落库/落日志**；`/api/v1/notify/*` 不接受任何 admin 权限语义。上游方案见 [[project-server-backup]]。
