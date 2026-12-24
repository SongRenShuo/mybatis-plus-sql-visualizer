# P1 插图清单：图片 ↔ 占位 ↔ 来源 ↔ 真实性

> 配套草稿：`../20261221-1115-T-Ai2ccBadgePush-P1-部署与排错-草稿.md`
> 本轮改版：正文按大厂技术文风压缩，只引用 **12 张唯一图**；证据卡改为浅色大字号，控制台图只裁关键区域，三张流程图保留 PNG、源码从正文移到本清单。
> 脱敏口径：**域名 / URL / CNAME / 公开路径一律不打码**；账号名、zone / 站点 ID 留在裁框之外，CF-RAY 截断，IP 末段截断。**无黑色遮罩块**。

## 正文引用的 12 张图

| 图号 | 图片文件 | 对应原占位 / 用途 | 来源 | 是否真实截图 |
|---|---|---|---|---|
| 图 14 | `14-flow-overview.png` | 开头全链路、站点点灯总览 | 本地 Mermaid CLI + Edge 无头渲染（示意图，非截图）；2026-12-21 11:45 逻辑修订 | 否（示意图） |
| 图 01 | `01-cname-dns.png` | ① 三子域 CNAME | 本机只读 `nslookup` 回显整理图，11:24；**本轮重做**为浅色大字号证据卡（1800×699） | 真实命令回显整理图 |
| 图 02 | `02-deploy-script.png` | ②⑦ 部署脚本 / `--branch master` | 本机只读 `grep` 回显整理图，11:24；未执行 deploy；**本轮重做**证据卡（1800×699） | 真实命令回显整理图 |
| 图 03 | `03-edgeone-domain-list.png` | ②③⑦ 四域已生效、证书已部署、源站 pages.dev | ego 浏览器只读控制台；**本轮在登录态重新截取关键区域**（1360×474，页头账号与 zone 标识在裁框外） | 是 |
| 图 17 | `17-prod-pages.png` | ⑧ 三个生产页面 | 由 08/09/10 三张真实截图裁关键区域合成，1800×556；管理台栏顶部浏览器 UI 残留的黑色圆角条已用同栏浅色背景清除，**无黑色遮罩**，域名标题完整保留 | 是（由真实截图合成） |
| 图 04 | `04-http-matrix.png` | ④⑧ 10 条 URL 矩阵 | 本机逐条 `curl -L` 回显整理图，11:23–11:25；**本轮重做**证据卡（1800×831） | 真实命令回显整理图 |
| 图 05 | `05-response-headers.png` | ④⑨ 四域响应头、两节点判层 | 本机 `curl -sSI -D -` 回显整理图；CF-RAY 截断；**本轮重做**证据卡（1800×765） | 真实命令回显整理图 |
| 图 06 | `06-http302.png` | ④ HTTP→HTTPS 302 | 本机 `curl -sSI` 回显整理图；**本轮重做**证据卡（1800×633） | 真实命令回显整理图 |
| 图 15 | `15-flow-301.png` | ⑤ 301 判定链、追踪放大镜案例一 | 本地 Mermaid CLI 渲染，`flowchart LR`（1584×290） | 否（示意图） |
| 图 12 | `12-edgeone-301-rule.png` | ⑤ 301 规则详情 | ego 浏览器只读展开详情；**本轮重新截取关键区域**（1290×230，未改规则） | 是 |
| 图 16 | `16-flow-423.png` | ⑥⑩ 423 回环链、追踪放大镜案例二 | 本地 Mermaid CLI 渲染，`flowchart LR`（1584×229）；423 仅历史文字读数 | 否（示意图） |
| 图 07 | `07-edgeone-origin-host.png` | ③ 源站与回源 HOST 弹窗 | ego 浏览器只读打开弹窗；**本轮重新截取并放大**（1635×1230，未保存任何配置） | 是 |

## 备稿存档（未进正文，避免同一结论重复配图）

| 图片文件 | 内容 | 说明 |
|---|---|---|
| `08-prod-home.png` | 生产首页 `https://jvtools.cn/` | 真实截图，已合成进图 17，正文不再单独引用 |
| `09-prod-docs.png` | 文档站 `/features/mcp` | 真实截图，已合成进图 17 |
| `10-prod-admin.png` | 管理台未登录入口 | 真实截图，已合成进图 17；无凭据 |
| `11-www-vs-nonwww.png` | www 301 / 非 www 200 两节点并排 | **本轮重做**为浅色证据卡（1800×633）；图 05 已覆盖同一判据，故仅备稿存档 |
| `13-edgeone-force-https.png` | 站点级「强制 HTTPS」开、重定向方式 302 | **本轮重新截取关键区域**（1200×190）；图 06 已给出 302 读数，故仅备稿存档 |

## 三张流程图的 Mermaid 源码（备稿可编辑源，正文不展示）

图 14 `14-flow-overview.png`：

```mermaid
flowchart TB
    V["访客：HTTPS / HTTP 请求"]
    G{"EdgeOne 入口判定"}
    V --> G
    G -->|"① HOST = www.jvtools.cn"| R1["EdgeOne 规则引擎<br/>访问 URL 重定向 → 非 www<br/>301，保留路径与 query"]
    G -->|"② HTTP 请求"| R2["EdgeOne 站点级<br/>强制 HTTPS 302<br/>同域 / 同路径 / 同 query"]
    G -->|"③ HTTPS 非 www 请求"| O["回源配置<br/>源站地址 = *.pages.dev<br/>回源 HOST = *.pages.dev"]
    R1 -->|"301 在入口层结束<br/>客户端收到 Location"| W["www.jvtools.cn<br/>入口层 301，不回源 CF Pages"]
    R2 -->|"302 后浏览器重发<br/>HTTPS 同路径 + query"| O
    O --> CF["Cloudflare Pages<br/>production_branch = master<br/>构建产物 .vitepress/dist"]
    CF --> D1["jvtools.cn → home"]
    CF --> D3["sql-visualizer.jvtools.cn → docs"]
    CF --> D4["admin.sql-visualizer.jvtools.cn → admin"]
    classDef side fill:#fff6e8,stroke:#c8892b,stroke-dasharray: 5 3,color:#5b3d10;
    class W side;
```

图 15 `15-flow-301.png`：

```mermaid
flowchart LR
    A["www 请求<br/>.../sql-visualizer/?a=1&b=2"]
    B["EdgeOne 规则引擎<br/>IF HOST=www.jvtools.cn<br/>访问 URL 重定向 → jvtools.cn<br/>301，路径与 query 跟随"]
    C["入口层结束<br/>Server: TencentEdgeOne<br/>无 CF-RAY"]
    D["浏览器重发<br/>非 www 同路径 + query"]
    E["EdgeOne 回源<br/>源站 / HOST = pages.dev"]
    F["CF Pages 200<br/>Server: cloudflare<br/>有 CF-RAY"]
    A --> B --> C --> D --> E --> F
    B -.-> N["旁注：CF 看不到 www 请求<br/>_redirects / Bulk Redirects / Rulesets<br/>域名级跳转配了也不生效"]
    classDef side fill:#fff6e8,stroke:#c8892b,stroke-dasharray: 5 3,color:#5b3d10;
    class N side;
```

图 16 `16-flow-423.png`：

```mermaid
flowchart LR
    A["DNS 灰云<br/>自定义域只指向 EdgeOne"]
    B["EdgeOne 回源<br/>源站写死 CF IP<br/>HOST 漏抄 pages.dev"]
    C["CF Pages 判定<br/>HOST ≠ pages.dev → 423 Locked<br/>Server: cloudflare · 有 CF-RAY<br/>cdn-loop: TencentEdgeOne; loops=16"]
    D["EO → CF → EO 回环<br/>链路是通的，锁在 CF"]
    E["修复：源站地址 + 回源 HOST<br/>成对改为 *.pages.dev"]
    F["当前读数<br/>四域已生效<br/>10/10 URL 最终 200"]
    A --> B --> C --> D --> E --> F
```

## 本轮改图说明

- 证据卡 01 / 02 / 04 / 05 / 06 / 11：白 / 浅灰底、大字号、关键行浅蓝或浅黄高亮，只留 3–6 行关键输出，宽 1800；去掉旧版深色终端头。读数沿用真实回显，未编造。
- 控制台 03 / 07 / 12 / 13：在已登录的 ego 空间里只读重截并裁关键区域；含账号名与 zone / 站点 ID 的页头留在裁框外，不做黑色遮挡。域名 / URL / CNAME 保持原样。
- 图 14 的 www 分支从规则引擎直接落到旁注「入口层 301，不回源 CF Pages」，CF Pages 下只保留三条非 www 回源落点；图 15 / 16 为 `flowchart LR` 紧凑版。
- 三张流程图只含域名与判定节点，无账号 / zone / token / CF-RAY，因此无需遮罩；423 节点来自历史文字记录，不视为截图证据。

## 不可得项说明

- **423 历史响应头截图**：本机与两个仓库均无历史截图存档；按约束不补拍、不伪造，草稿只保留文字读数。
- **部署命令执行回显**：按红线未执行 `npm run deploy`，不生成假的部署成功终端；以脚本读数（图 02）+ 控制台生效状态（图 03）替代。
