---
name: reference-mcp-directory-registry-and-serverjson
description: MCP Registry 条目身份与 server.json 硬约束，以及 Glama / mcp.so / PulseMCP / Smithery / mcprush 五个目录的当前口径——改名重发后 name 才可搜到 mybatis；description ≤100 字符、repository.source 必须 github；mcprush 认领与工具清单补贴法、badge 只有 compact 是小号、版本号跟随 Registry 而非 GitHub Release、studio 的 CUT A RELEASE 对仓库型无效；2026-11-27 起发行流水线用独立 registry job（github-oidc 免 secret、15s、与 publish 并行）自动同步并已在真 CI 跑通，清单在 dev-support/mcp-registry/server.json
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

官方 MCP Registry 里的在役条目（2026-11-24 改名重发后）：

| 字段 | 值 |
| --- | --- |
| name | `io.github.SongRenShuo/mybatis-plus-sql-visualizer` |
| title | `MyBatis SQL Visualizer` |
| description | `MyBatis SQL preview, runtime capture, EXPLAIN — 11 tools on IntelliJ IDEA's MCP Server.`（87 字符） |
| repository | `https://github.com/SongRenShuo/mybatis-plus-sql-visualizer`，`source: github` |
| version | `2026.11.27`（2026-11-27 由流水线自动发布；此前长期停在 `2026.11.24-beta.1`，见下文「Registry 同步债」） |
| websiteUrl | `https://sql-visualizer.jvtools.cn/features/mcp` |

旧条目 `io.github.SongRenShuo/sql-visualizer` 已置 `deprecated`（消息指向新名）。

**为什么要重发**：首版 name 用的是旧名 `sql-visualizer`，title / repository 全空、description 不含 `mybatis`。后果是搜 `mybatis` 与 `mybatis-plus` 都返回 0 结果——条目在库里但发现不了，等于没发。改名 + 补 title/description/repository 后，两个关键词各返回 1 条（即本条）。

**server.json 两条硬约束**（都在 validate 阶段报错，不是发出去才发现）：

1. `description` **≤ 100 字符**，超出报 `422 ... expected length <= 100`
2. `repository.source` 必须写 **`github`**；写模板默认的 `git` 报 `invalid-repository-url`，加 `.git` 后缀同样不过。不填 `repository` 能过校验，但会丢掉仓库链接

**CLI 与登录**：官方正路是 GitHub Releases 的 `mcp-publisher` 预编译二进制（npm 上的 `@modelcontextprotocol/publisher` 404，`mcp-publisher` 同名包是第三方的浏览器自动化工具，别用）。`login github` 走 device flow，本机必须设 `HTTPS_PROXY=http://127.0.0.1:7890`，否则 `github.com/login/device/code` 报 TLS handshake timeout；token 有有效期，过期后 publish 直接 401 `token is expired`，需重登；设备码有时效，拿到后要立刻用，在账号选择页停留过久返回 `not_found`。

**弃用旧条目的写法**：`echo "y" | mcp-publisher status --status deprecated --message "Renamed: use <新 name>" --all-versions <旧 name>`

**四个目录的当前口径**（同轮复核）：

- **Glama**：已收录，B 级（`maintenance rated B`），badge `https://glama.ai/mcp/servers/SongRenShuo/mybatis-plus-sql-visualizer/badges/score.svg`。`punkpeye/awesome-mcp-servers` PR #20459 的 badge 回链已加进 README，`mergeable_state=clean`，只等维护者合并
- **mcp.so**：只剩付费通道，一次性 $39 即时上列（带 verified badge / featured / dofollow），免费审核入口已下线
- **PulseMCP**：2026-09-03 起暂停所有提交与变更，官方建议先发官方 Registry、恢复后自动抓取——所以 Registry 是唯一需要主动维护的入口
- **Smithery**：MCP Proxy 于 2026-10-31 关闭、并入 Arcade，原提交通道消失
- **mcprush.com**（2026-11-26 收录 / 2026-11-27 认领完成）：**不请自来型**——它从 GitHub 仓库自动抓取并建页，然后发邮件通知作者认领，不需要我们主动提交。收录页 `https://mcprush.com/songrenshuo/mybatis-sql-visualizer-mcp`，抓到的数据：Grade A / Trust 93/100 / 149 downloads / v2026.11.24-beta.1 / Apache-2.0 / Local·stdio / 无认证。**已有发布者后台**（CLM-3049，免费认领），工具清单靠粘贴 `tools/list` 从 0 补到 11（详见下节）。Grade A 与 93 分是机器打分，不代表任何认可

## mcprush 认领（2026-11-26 已走完）

两段式，**第一步不建账号也能过**：

1. **STEP 1 验证所有权**，三种方式任选：`Sign in with GitHub` / `Upload file to repository` / `Repository about section`。选**第二个**——不需要登录 mcprush、不建第三方账号。做法是在默认分支放 `.well-known/mcprush.com-claim.txt`，内容一行 `mcprush.com-<32位hex>`（页面当场给出，本次 `mcprush.com-ea436c1a941a15050ba63a65`，每个收录页一个）。点「Check the repository」后页面回显「the token was found at `raw.githubusercontent.com/<owner>/<repo>/<commit-sha>/.well-known/...`」即通过。**注意它认的是 commit sha 路径，不是分支路径**——所以必须真推到远端，本地提交不够。对方口径：只读该文件，收到决定后可删除——**认领 Approved 后已删除该文件并双仓推送**（回读 raw 404 确认下架），这一步同样要走 `push-all.ps1 -Branch master`
2. **STEP 2 建发布者账号**，这时候绕不开：`Continue with GitHub` / `Continue with Google` / 邮箱密码三选一。**邮箱密码有 ≥10 字符的硬限制**（9 位会被拒，页面在表单下追加提示「Ten characters at least. Length beats punctuation.」，且 `input.checkValidity()` 返回 true、`minLength=-1`——前端不校验，只有提交后才出现这句话，所以别信 checkValidity）。2026-11-26 本轮因用户给的密码 9 位被拒，改走 GitHub OAuth（用户手动登录 + 授权）
3. **GitHub OAuth 范围**：`read:user user:email`（client_id `Ov23liSTH3GlUaxmMRZH`，回调 `mcprush.com/api/auth/sso/github/callback`）——**不含 `repo`**，读不到仓库代码，只拿用户名与邮箱
4. **认领结果已到手**（2026-11-26 晚）：引用号 **CLM-3049**，页面回显「Your claim is approved / This listing is yours now」。发布者名沿用 GitHub 用户名 `songrenshuo`。后台 `mcprush.com/studio` 有 20 个可管理区（Connection / Pricing / Sell / Releases / Tool Surface / Security / Badge / Title&Address / Listing copy / Sign-in…）
5. **STEP 3 选认领类型**：`Free Claim` $0 vs `Verified Claim` $4.99 一次性。**选了 Free**——付费只多徽章与曝光位，插件本身免费开源，花钱买曝光和定位有冲突。免费档已包含全部发布者控制权
6. **README badge 加上后后台能识别**：README BADGE 区从「not in your README yet」变成「**in your README · GitHub · N clicks in 30 days**」（本次加上当天就有 2 clicks），说明回链带 `?ref=badge` 的点击被统计到了。验证方式是 curl badge SVG 得 200 + curl 回链确认 302 到收录页

### 工具清单从 0 补到 11（这条最有复用价值）

- 后台明确提示「MyBatis SQL Visualizer shows 0 tools — read them again」，点 **TOOL SURFACE → Read the tools again** 会调 `POST /api/studio/listings/<slug>/tools/read-ag…`，结果仍是 0
- **原因**：它只认仓库里的**声明式 manifest**（server.json 之类），我们的 11 个工具是 Kotlin `@McpTool` 注解读出来的，源码里没有静态声明 → 回「we read the repository … and found no tool declarations」
- **兜底通道**：同一区域有「Paste tools/list output」textarea + 「Use this list」，粘贴标准 `{"tools":[...]}` 对象，调 `POST …/tools/declare`，立刻生效。**这条通道的优先级高于仓库扫描**：页面说「the listing then shows those tools as you declared them, and reading the source again does not overwrite them」
- 实际做法：按 Kotlin 签名手写 11 个工具的 `inputSchema`（参数名/类型/required 从 `suspend fun sqlv_*` 签名逐条取），共 34 个参数，落盘 `.local/mcprush-tools-list.json` 再灌进 textarea
- 结果：后台 `0 tools → 11 tools`，公开页同步「11 tools」「TOOLS DECLARED 11」「Tools 11」
- **Kotlin 注解式 MCP 服务在这类目录上会普遍遇到这个问题**，凡是只扫 manifest 的目录（不是真连上去 `tools/list` 的），都得走粘贴通道

### badge 尺寸（2026-11-27 用户反馈后修正）

**只有 `compact.svg` 是小号的，其余全部回退成 380×200**：

| 变体 | 尺寸 | 内容 |
| --- | --- | --- |
| `card.svg`（后台默认给这个） | **380×200** | security + no sign-in + 11 tools + works with 14 clients + 版本号 + mcprush 标 |
| `compact.svg` | **111×20** | 只有 security 等级 + no sign-in |
| `small` / `tiny` / `micro` / `mini` / `flat` / `slim` / `text` / `badge` / `button` / `label` | 380×200 | 名字看着更小，实际全是 card 的别名（逐个 curl 实测，尺寸逐字节相同） |

URL 形态 `https://mcprush.com/badge/<slug>/<variant>.svg`。**README 里必须用 `compact`**——380×200 放在 Glama badge（约 90×20）旁边差一个数量级，用户看到第一反应是「卡片太大了」；换成 compact 后用户口径是「代价是信息量少一点没关系，我要最小，只要不影响 GEO/SEO 就可以」。用户偏好：**这种列表徽标优先最小，别为了多显示两行数据用大卡**。

**shields.io 那条替代路径是坏的，别用**：后台给的 `https://img.shields.io/endpoint?url=…%2Fshields.json` 实际返回 254×20 的**错误图**，title 是 `custom badge: invalid properties: logoColor`——mcprush 的 shields.json 里带了 shields 不接受的 `logoColor` 字段。要换尺寸只能在他们自己的变体里挑。

**版本号跟随 MCP Registry，不跟 GitHub Release**：公开页原文「It installs from its repository rather than from a versioned package, so the command cannot be pinned to a release」，Releases 页原文「one that installs from a repository or an address **follows the version of its MCP Registry record** the same way, unless a release of yours holds that version back or the label was set by us by hand」。所以页面停在 `v2026.11.24-beta.1` 的真因是 **Registry 记录一直是 2026.11.24-beta.1**（`GET registry.modelcontextprotocol.io/v0/servers?search=…` 实测），不是 mcprush 缓存旧——11-25、11-26 两次 GitHub 发版都没同步到 Registry。**改这条只能重发 Registry**。

**Registry 同步债（2026-11-27 已偿并自动化）**：从 11-24 之后连续四次发行（11-25 正式版 / 11-25-beta.1 / 11-26-beta.1 / 11-26-beta.2）都没发 Registry，导致所有「跟随 Registry」的目录长期显示旧版。教训：**这类「同步到外部目录」的动作不能靠人记**，必须进流水线——虽然当时手动补发了 11.26-beta.2，但根因是流程缺一步。

### 发行流水线自动同步 Registry（2026-11-27 落地，`a70cf6075`）

`build-plugin.yml` 新增独立 job **`registry`**：

| 项 | 做法 | 理由 |
| --- | --- | --- |
| 触发条件 | `needs: [gate]` + 与 publish 相同的 `if` | **只共享 gate 一个前置，与 publish 并行跑**——用户明确要求「记得并行 不要拖慢 ci 时长」；串在 publish 末尾会白加一到两分钟（publish 本身要传 8MB 附件 + 回读正文，已是最慢一段） |
| 认证 | `login github-oidc` | GitHub Actions 专用，只需 job 级 `id-token: write`，**不存任何 secret**（`login github` 的 device flow 只能人工） |
| 权限范围 | job 级 `permissions: {contents: read, id-token: write}` | 不放全局，避免 build/verify/test 那些 job 也多拿一个可签发 OIDC 令牌的能力 |
| 版本号 | CI 从 `gradle.properties` 读，用 `ConvertFrom-Json` 改清单再发布 | 清单里的 version 只是上次残留值，不靠人记得改（连漏四版就是这么来的） |
| 失败处理 | `continue-on-error: true` | 此时 GitHub Release 与插件包已发出，漏同步只是「目录显示旧版」，不该让整条发行红掉 |
| 回读 | `Invoke-RestMethod …/v0/servers?search=…` 必须命中本版 | 否则抛错（但被 continue-on-error 兜住） |
| runner | `ubuntu-latest` + `shell: pwsh` | 取 `mcp-publisher_linux_amd64.tar.gz`，需 `chmod +x` |

**清单位置：`dev-support/mcp-registry/server.json`**（受版本控制）。**用户明确否掉仓库根目录**——「放仓库根目录不合适吧」，root 下的 server.json 会被误读成项目产物。`dev-support/` 是仓内既有约定，脚本与 CI 辅助物料都放那。

**本地手动备份路径**：同样的清单还留在 `.local/tools/mcp-publisher/tpl/server.json`（gitignored，模板性质），CI 不读它，只读 `dev-support/mcp-registry/server.json`。改约束（如 description 长度、repository.source）时两处都要看。

**真 CI 已跑通（2026-11-27 首次 release 实测，run `45927546245`）**——此前留的两个待验证点全部转正：

| 验证项 | 实测读数 |
| --- | --- |
| OIDC 在 `environment: release` 下 | `Logging in with github-oidc...` → `✓ Successfully logged in`（用时 0.4s，说明 job 级 `id-token: write` 正常签发，环境保护规则不拦 OIDC） |
| runner 下载 publisher 二进制 | `mcp-publisher 1.8.16` 正常起来，未被墙（ubuntu-latest 直连 GitHub Releases） |
| 版本号自动改写 | 日志 `Registry 清单版本改写为 2026.11.27` |
| 发布与回读 | `Publishing …@2026.11.27` → `✓ Successfully published` → `Registry 已收录 2026.11.27`（回读 3.5s） |

**并行确实没拖慢（用户核心要求，有读数背书）**：`registry` 02:32:53→**02:33:08（15s）**、`publish` 02:32:56→**02:33:25（29s）**——两者同时启动，registry 比 publish 早 17 秒结束。若串在 publish 末尾会白加这 15 秒。

**「清单 version 只是占位」的设计已被真实验证**：本次跑出来的版本是 `2026.11.27`（正式版号）而不是 `2026.11.27-beta.1`——因为另一个并行会话在跑 CI 前把 `gradle.properties` 改成了正式版号，CI 如实读取。**谁都不需要手动改清单**，以后发内测还是正式版都一样。

Registry 侧回读：3 个 version 并存，`2026.11.27` 的 `isLatest=True`、`updated=2026-11-27T02:33:03`，与 job 日志的 `Successfully published` 精确对上（差 1 秒内）。

**Registry 同一 name 可以有多个 version 并存**：列表按 updatedAt 升序返回、旧版在前，**判最新要看 `_meta['io.modelcontextprotocol.registry/official'].isLatest`**，不能取列表第一条。补发后实测新版 `isLatest=True`、`updated=2026-11-27T01:20:43Z`。

**studio 里的「CUT A RELEASE」对仓库安装型收录页无效（2026-11-27 实测）**：Releases 页有「Add new release」→ 表单两项 `#cutVer`（版本号，不带 `v` 前缀）+ `#cutNote`（一句话变更说明，页面要求「用使用者而不是写作者的口吻」），填好后 `Publish` 按钮 `hitIsBtn=true`、`disabled=false`，但**真实鼠标点击与 JS click 都零 POST**，表单随后被关掉；Releases 页同时显示「No server of yours has a release yet. The first one is recorded when a listing goes live」。结论：**这条路对我们不生效，别再去试**（此前记的「要改版本号就进 RELEASES 区」是错的）。

### 重装 mcp-publisher（2026-11-27 实测）

- `.local/tools/mcp-publisher/` 只剩 `tpl/server.json`，**二进制已不在**；重新下载走 GitHub Releases：`api.github.com/repos/modelcontextprotocol/registry/releases/latest`（本次 tag `v1.8.16`），资产名 `mcp-publisher_windows_amd64.tar.gz`，**必须带 `Authorization: Bearer <token>` 且走 `--proxy 127.0.0.1:7890`**，否则 000 / TLS 失败
- 解压后是 `mcp-publisher.exe`（21MB）。**登录态在 `~/.config/mcp-publisher/token.json`**（不是 `~/.mcp-publisher/`），判断是否已登录看这个文件的 mtime
- token 过期时 publish 报 `401 … token has invalid claims: token is expired`；重登 `HTTPS_PROXY=… ./mcp-publisher.exe login github` 会打出 `https://github.com/login/device` + 8 位设备码（形如 `XXXX-XXXX`）
- **发布前必查 `server.json` 的 `version` 与 `repository.source` 两处**：模板 `.local/tools/mcp-publisher/tpl/server.json` 里 `source` 曾写成 `"git"`（必错值，见上文约束 2）、`version` 停在 `2026.11.24-beta.1`——直接拿模板发布必然失败或发出旧版

#### device flow 的输入框与切码坑（2026-11-27 连错三次的复盘）

- **`/login/device` 的输入框是 9 个 `input[id^=user-code-]`：4 + 1 + 4，中间那个 `maxLength=-1` 是分隔符占位，其余 8 个都是 `maxLength=1` 的单字符框**。整段 set 值会被 React 受控组件打乱（实测填 `F1873F73` 落成 `AE969673`），必须逐框单字符输入；真实鼠标点框坐标也要按每框实际 `getBoundingClientRect()` 取，别按整排中心算
- 先进 `/login/device/select_account`（title `Verify Session`，显示「Signed in as <账号>」），要点一次 **Continue** 才到输入页——浏览器有登录态时这一步是自动过的
- **`login github` 进程被 `timeout` 掐掉后设备码立即失效，但不报错也不提示**；重跑会生成新码。本轮我用 `timeout 25` 跑登录又把旧码反复给用户，害他输三次都 `not_found`。**正确做法**：后台起进程（`( … login github > /tmp/loginN.txt 2>&1 &)`），`sleep 7` 后从**这个文件**读码，并用 `Get-Process mcp-publisher` 确认进程数为 1 再报给用户
- 多个残留进程并存时会各自持有不同的码，读错文件就会给人一个无效码——**先 `Stop-Process -Name mcp-publisher -Force` 清干净再起**

**mcprush 公开页对 Registry 更新有延迟**：Registry 已 `isLatest=True` 之后，`mcprush.com/songrenshuo/…` 仍显示旧版。该站自述 CDN 缓存最长 1 小时（原文针对 badge 图，版本标签疑似同周期），不是没生效，**别据此以为发布失败**。

**登录态随调试实例重启一起丢**：重跑 `.local/edge-debug-restart.ps1` 后访问 `mcprush.com/studio` 会跳到 `/signin?next=%2Fstudio`，因为副本 cookie 是重启那一刻从主 profile 拷的，不含 OAuth 会话。要动后台就得让用户重新走一次 GitHub OAuth。

**可复用的通用结论**：这类第三方目录的「验证所有权」环节通常有一个不建账号的出口（放文件 / 改 about / DNS TXT），值得优先找；真正卡住的是后面的「建账号」——那一步才需要用户拍板用什么身份。**另一个反复出现的形态是「扫不到工具」**，兜底几乎都是让你贴 `tools/list` 原文，所以平时把这份 JSON 存一份 `.local/` 里能省一轮。**第三个通用点是 badge 别用默认变体**——这类站点的默认 badge 往往是给详情页或官网设计的，往 README 里塞之前先枚举 variant 试尺寸。

**取证口径**：本机匿名调 GitHub API 会被出口 IP 限流（`API rate limit exceeded for 85.237.206.10`），查仓状态一律带 `.local/github-token.json` 里的令牌。

调研与提交台账见仓内 `docs/调研报告/20261121-2050-MCP目录收录可行性-调研报告.md` §6 与 `docs/内容营销/20261121-MCP目录提交记录.md`。相关：[[project-discoverability-d244-250-20261121]]、[[reference-marketplace-api-quirks]]。
