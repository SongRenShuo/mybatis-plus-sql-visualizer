---
name: reference-agent-email-sending-recipe
description: 本机代用户发邮件的可用配方——QQ 邮箱 SMTP_SSL 465 + python smtplib、凭据放 .local/email-smtp.json（gitignored）、正文写 UTF-8 文件避免命令行中文；含 JetBrains Marketplace 官方联系邮箱的两处取证法
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

2026-11-23 实测一次通过（JetBrains tag 申请邮件）。

## 配置与发送

凭据在 `.local/email-smtp.json`（gitignored，字段 `smtp_host`/`smtp_port`/`smtp_ssl`/`user`/`auth_code`/`from`）。**授权码不进任何提交文件、日志或报告正文**，报告只写「已从 .local 读取」。

- `smtp.qq.com:465` + `smtplib.SMTP_SSL`（不走 HTTP 代理）
- 正文/标题写成 UTF-8 文件再由 python 读入——Bash 命令行内联中文必乱码
- 不用 PowerShell `Send-MailMessage`（5.1 对 UTF-8 有坑）
- 返回 `SMTP DATA: 250 OK: queued as.` 即已入队

## 同一个授权码也能读信（IMAP）

`.local/email-smtp.json` 里的 `auth_code` **SMTP 与 IMAP 通用**（2026-11-23 实测读 glama 的登录验证码，2026-11-26 再用于读 mcprush 通知）：

- `imap.qq.com:993` + `imaplib.IMAP4_SSL`，`login(user, auth_code)` 后 `select("INBOX")` → `search(None,"ALL")` 取最近 N 封 → `fetch(i,"(RFC822)")` 解析
- **收件箱量级参考**：2026-11-26 读到 3543 封，所以「找某一天的某封」必须按发件人/主题在最近几十~百封里过滤，不要全量遍历
- 用 `email.header.decode_header` 解中文主题；正文取 `text/plain` 分片 decode，没有 text/plain 再退 `text/html` 剥标签
- **验证码形态不一定是纯数字**：glama 发的是 6 位大写字母（如 `LIRBPX`），正则 `\b(\d{6})\b` 抓不到，要同时匹配字母数字或直接打印正文片段
- **打印正文会炸 GBK**：主题/正文里的零宽字符（`\u200c`/`\u200b`）在 Windows 控制台 GBK 编码下抛 `UnicodeEncodeError`，`print()` 直接中断。**主控台只打印元数据，正文一律 `io.open(..., newline='\n')` 写 UTF-8 文件再用 Read 工具读**，并顺手 `replace('\u200c','').replace('\u200b','')`
- 用途：注册第三方服务时自动取 OTP/登录码，省掉让用户去邮箱翻的往返；也用于读第三方平台通知（如 mcprush 的收录通知）

## 收件人取证（JetBrains Marketplace 官方邮箱）

权威出处＝**docs 的 `best-practices-for-listing.html` Tags 节原文**（"contact the JetBrains Marketplace team at …"），与**前端 bundle**（`/static/versions/<n>/index.js` 里的站点联系常量）两处交叉验证为同一字符串。

两条死路：插件页页脚的 mailto 是前端渲染，静态 curl 抓不到；插件页 HTML 里唯一邮箱是 `<meta name="adminEmail">`，那是插件作者后台邮箱，**不是**反馈邮箱。

## 产物

发送记录写 `docs/内容营销/<日期>-<主题>-发送记录.md`（时间/收件人/Subject/正文摘要/SMTP 返回，无授权码）并单独提交一笔。

相关：[[reference-marketplace-api-quirks]]、[[reference-gitee-token-scope-and-issue-creation]]
