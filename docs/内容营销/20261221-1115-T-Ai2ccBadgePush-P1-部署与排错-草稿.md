# 四个域、一条链：把站点部署到生产，再把 301 和回源漂移查个明白

> 本地草稿（AI 备稿，未发布）。最终提交 / 发布按钮由用户本人点。

**标题候选（三选一）**

1. 四个域、一条链：把站点部署到生产，再把 301 和回源漂移查个明白
2. 从 EdgeOne 到 Cloudflare Pages：一次正式部署与两次排错的可复用记录
3. 10 条 URL 全绿之后：站点点灯与追踪放大镜背后的部署证据

## 一次正式部署、两次排错，两枚徽章各有一份证据

这是**正式生产部署**，不是本机预览：四个生产域名经 EdgeOne 边缘回源 Cloudflare Pages，生产分支 `master`。10 条 URL 最终状态 **10/10 全 200**。

两次排错结论明确：www → 非 www 的 301 必须在 CDN 入口层做，Pages 收不到 www 请求；源站不能写死 CF IP，源站地址与回源 HOST 头必须成对改成 `*.pages.dev`。

![www 入口层结束；三个非 www 域回源 CF Pages master](img-20261221-badge-p1/14-flow-overview.png)

真正回源 CF Pages 的只有三个非 www 域；www 在入口层就结束了。

## 四个域走同一条链，www 在入口就结束

链路只有两段：访客到 EdgeOne 全球可用区（不含中国大陆）边缘，再回源 Cloudflare Pages。证书、301、强制 HTTPS 都在边缘完成，Pages 只产出页面。

四个加速域名对应三个项目：主站与 www 共用 home，文档站 docs，管理台 admin。

| 加速域名 | 源站地址 | 回源 HOST 头 |
|---|---|---|
| `jvtools.cn` | `jvtools-home.pages.dev` | `jvtools-home.pages.dev` |
| `www.jvtools.cn` | `jvtools-home.pages.dev` | `jvtools-home.pages.dev` |
| `sql-visualizer.jvtools.cn` | `sql-visualizer-docs.pages.dev` | `sql-visualizer-docs.pages.dev` |
| `admin.sql-visualizer.jvtools.cn` | `sql-visualizer-admin.pages.dev` | `sql-visualizer-admin.pages.dev` |

DNS 侧实测三个子域 CNAME 指向 `*.eo.dnse0.com`。根域未取到 CNAME 读数，本文不对根域下 DNS 断言。

![三子域 CNAME 指向 eo.dnse0.com，根域无读数（nslookup，11:24）](img-20261221-badge-p1/01-cname-dns.png)

部署脚本末尾是 `wrangler pages deploy .vitepress/dist --project-name sql-visualizer-docs --branch master`。发布的是构建产物，不是本机预览。

![部署脚本：--branch master，产物 .vitepress/dist（只读 grep，11:24）](img-20261221-badge-p1/02-deploy-script.png)

控制台四域全部「已生效」、证书「已部署」、源站均为 `*.pages.dev`。这是配置状态，不等于健康读数。

![四域已生效、证书已部署、源站 pages.dev（控制台只读，11:27）](img-20261221-badge-p1/03-edgeone-domain-list.png)

## 产物在三个生产项目上，10 条 URL 全绿

公开产物：主站首页、文档站 `/features/mcp`、管理台未登录入口（无凭据）。

![三个生产域均可打开（ego 真实截图，11:25）](img-20261221-badge-p1/17-prod-pages.png)

健康检查固定用 10 条 URL，判据是「最终 200 + 重定向次数 + 落点」。只看首页会漏掉 www 的路径与 query 问题。

![10 条 URL 10/10 全 200，www 四条只跳 1 次（curl，11:23–11:25）](img-20261221-badge-p1/04-http-matrix.png)

矩阵覆盖首页、工具页、文档页、www 各路径与 query、管理台。没有 423 或 5xx。

响应头决定跳转层级：`Server: TencentEdgeOne` 且无 CF-RAY 是边缘层；`Server: cloudflare` 且有 CF-RAY 是回源层。

![www 301 + TencentEdgeOne 无 CF-RAY；非 www 200 + cloudflare 有 CF-RAY](img-20261221-badge-p1/05-response-headers.png)

## HTTP→HTTPS 交给站点级配置，302 保住 query

`http://sql-visualizer.jvtools.cn/about/feedback?x=1` 返回 302，`Location` 是同域同路径同 query 的 HTTPS 地址，`Server: TencentEdgeOne`。

![HTTP→HTTPS 302 保留 ?x=1，Server: TencentEdgeOne](img-20261221-badge-p1/06-http302.png)

控制台「强制 HTTPS」开、重定向方式 302，四域一次覆盖。用 302 而非回源侧 301，是为了避开浏览器对域名级 301 的长缓存。

## 301 要做在边缘，Pages 看不到 www 请求

早先在 Pages 侧用 `_redirects` 配域名级跳转始终不生效。原因不在写法，而在请求根本没到 Pages。

![www → EdgeOne 301 → 重发非 www → CF Pages 200；CF 看不到 www（流程图）](img-20261221-badge-p1/15-flow-301.png)

节点 A `www.jvtools.cn/sql-visualizer/` 为 301 + TencentEdgeOne 无 CF-RAY；节点 B `jvtools.cn/` 为 200 + cloudflare 有 CF-RAY。

修复只有一条边缘规则：IF `HOST 等于 www.jvtools.cn`，THEN「访问 URL 重定向」到 `jvtools.cn`，路径与 query 跟随，状态码 301。不要选「回源 URL 重写」。

![301 规则：HOST=www.jvtools.cn，重定向到 jvtools.cn，保留路径与 query（控制台只读，11:30）](img-20261221-badge-p1/12-edgeone-301-rule.png)

修复后首页、`/json/`、`/sql-visualizer/`、`/txt/?a=1&b=2` 全跳非 www 同路径同 query，最终 200；非 www 不受影响。

规则下发有延迟；301 会被长缓存，改前确认 canonical。

## 源站地址要和回源 HOST 成对改

「源站地址」决定 EdgeOne 连到哪，「回源 HOST 头」决定请求里的 Host 是什么。改一个必须同时核对另一个。

![HOST 漏抄 → 423 回环 → 成对改 pages.dev → 10/10 200（流程图；423 仅历史文字）](img-20261221-badge-p1/16-flow-423.png)

历史故障链是 `cdn-loop: TencentEdgeOne; loops=16` + `Server: cloudflare` + CF-RAY + `423 Locked`。链路是通的，423 来自 CF Pages 的回环保护。

根因是照抄配置时只抄了 IP、漏抄 pages.dev 的 Host。DNS 改灰云后 CF 判定自定义域不再指向自己，锁住该 Host 的请求，形成 EO → CF → EO 回环。

修复是逐域把源站地址改为对应 pages.dev 域名，回源 HOST 头保持同一个 pages.dev 域名。控制台现显示「使用源站域名 + pages.dev」，历史写死 IP 时是「自定义 + pages.dev」，两者都使 Host=pages.dev。

![编辑弹窗：源站与回源 HOST 头同为 pages.dev（控制台只读，11:27，未保存）](img-20261221-badge-p1/07-edgeone-origin-host.png)

源站填域名后由 EdgeOne 自行解析，CF 换 IP 自动跟随；旧写死的 `104.21.68.*` 能通只是运气（IP 末段截断）。

## 423 是回环保护，不是超时

历史截图无存档，本文只保留文字读数，不补拍、不伪造。

正确顺序是「加域（源站与 HOST 头一次配全）→ 证书部署 → DNS 灰云 → 验证 200」；`curl exit 35` 表示证书尚未配置，不是回环。

历史复验为 3 域 200 + www 301，无 423、无 5xx；本轮复核 10/10 最终 200，入口层 301 与四域响应头均正常。

## 徽章归因表：每枚徽章的证据都能单独读

| 徽章 | 规则原文 | 证据要点（自包含） | 图 |
|---|---|---|---|
| 站点点灯 | 公开 1 次正式部署案例，含可访问发布产物、健康检查及部署过程；本机预览或测试环境不算 | 访客 → EdgeOne → CF Pages，分支 `--branch master`，产物 `.vitepress/dist`；四域 `jvtools.cn` / `www.jvtools.cn` / `sql-visualizer.jvtools.cn` / `admin.sql-visualizer.jvtools.cn`；三子域 CNAME 到 `*.eo.dnse0.com`；四域已生效、证书已部署；产物为首页 / `/features/mcp` / 管理台入口；10 条 URL 10/10 全 200；HTTP→HTTPS 302 保留 query；过程为构建 → `wrangler pages deploy --branch master` → 加域配源站与 HOST → 证书 → 灰云 → curl 回归 | 14、01、02、03、17、04、05、06 |
| 追踪放大镜 | 公开 1 次脱敏故障排查，至少串联 2 个节点日志或链路，对应一个根因和修复结果 | 301：A=`www.jvtools.cn/sql-visualizer/` 301 + TencentEdgeOne 无 CF-RAY，B=`jvtools.cn/` 200 + cloudflare 有 CF-RAY；根因 www 入口层结束、Pages 收不到；修复用 EdgeOne「访问 URL 重定向」保留路径与 query；结果 4 条 www 同路径同 query 200。423：A=`cdn-loop: TencentEdgeOne; loops=16`，B=`423 Locked` + cloudflare + CF-RAY；根因 HOST 漏抄 pages.dev 触发回环保护；修复为源站与 HOST 成对改 pages.dev；结果无 423 / 5xx、10/10 200。423 历史截图无存档，仅文字读数 | 15、05、12、16、07 |

## 六条能直接抄走的规矩

1. 回源 CF Pages 时 HOST 头一律落到 pages.dev；源站地址也填同一个 pages.dev，让 CF 换 IP 自动跟随，两者成对配置、成对变更。
2. 域名级 www / 非 www 跳转放在 CDN 入口层，用「访问 URL 重定向」保留路径与 query；别指望 Pages 的 `_redirects`、Bulk Redirects 或 Rulesets。
3. HTTP → HTTPS 用站点级「强制 HTTPS」，四域一次覆盖；302 默认不缓存，能规避旧的 301 死缓存。
4. 健康检查固定成 10 条 URL 矩阵，判据是最终 200、重定向次数与落点，不是只看首页。
5. 判层口诀：`TencentEdgeOne` 且无 CF-RAY 是边缘层；`cloudflare` 且有 CF-RAY 是回源层；`cdn-loop` + 423 先查 HOST 头。
6. 配置变更有下发延迟（历史观测约 15 秒到 8 分钟），改完立刻判失败只会越改越乱；证书未部署前不要切 DNS。

官网：https://sql-visualizer.jvtools.cn

仓库：https://github.com/SongRenShuo/mybatis-plus-sql-visualizer
