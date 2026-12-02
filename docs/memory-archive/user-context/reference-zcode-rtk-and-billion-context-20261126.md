---
name: reference-zcode-rtk-and-billion-context-20261126
description: ZCode 两件本地工具（RTK 命令压缩钩子 / billion-context 上下文压缩）同时失效的根因与排查口径——RTK 是
  两层问题（钩子 command 要绝对路径 + 改写串里的裸 `rtk` 前缀必须靠 PATH shim 兜，改配置治不了）；billion-context
  的「no conversationId」有三层，最根本的是它硬编码拒绝 loopback 地址，与 Magpie 网关（127.0.0.1:3425）结构性互斥，已关停
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_41ff37f2-f004-46ba-bb49-50761a43485b
---

2026-11-26 实测（用户报「ZCode 里 RTK 和 billion-context 都无法正常使用」）。

## RTK（命令输出压缩，Magpie 装的）

- 本体：`C:\Users\USER\AppData\Local\Microsoft\WinGet\Packages\rtk-ai.rtk_Microsoft.Winget.Source_8wekyb3d8bbwe\rtk.exe`（v1.2.1，WinGet 装的；另有一份旧的 `~/.cherrystudio/bin/rtk.exe` 无关）。
- 配置位置：`~/.zcode/cli/config.json` → `hooks.events.PreToolUse[0]`（matcher=Bash，`command: "rtk"`，args `["hook","claude"]`）。同一钩子也被写进 `~/.claude/settings.json`（Claude Code 侧）。
- **失败形态**：日志 `hook.run.failed` 一天 **1486 次**，全部 `hookEventName=PreToolUse / matcher=Bash / source=config.PreToolUse.0.0`，即 RTK 这一条；而 SessionStart 钩子正常（`hook.session_start_context.resolved` result=written）。
- **根因**：注册表 USER PATH **里有**这个 WinGet 目录（第 29 项），但 ZCode 进程实际 PATH **没有**——Windows 进程在创建时固化 PATH，ZCode 没从更新后的环境重新继承。
- **修法（已落地）**：`command` 改写绝对路径，绕开 PATH 解析。重启 ZCode 生效。
- **判据**：`rtk hook claude` 手工执行 exit=0、`rtk --version` 正常 ⇒ 插件本体与钩子协议没问题，纯粹是 PATH 问题，别去怀疑 rtk 本身。
- **在会话里的可见形态**（2026-11-26 二次复现）：Bash 里裸敲 `git` / `grep` / `ls` 会直接 `rtk: command not found` + exit 127，看着像工具坏了或仓库坏了。绕法＝绝对路径（`"/c/Program Files/Git/cmd/git.exe" status`）或改用 PowerShell（`Get-ChildItem` / `Select-String`）。绝对路径调 `git` 时 `git check-ignore` 之外的输出都正常，可放心用。

### RTK 第二层（同日实测，改配置治不了的一半）

改钩子 `command` 为绝对路径只修好「**钩子能否被拉起**」，修不了「**钩子吐回来的命令能否被执行**」。rtk 是**改写型**钩子，输出：

```json
{"hookSpecificOutput":{"updatedInput":{"command":"rtk git add docs/LESSONS.md"}}}
```

改写串里写的是**裸 `rtk`**，这个前缀在钩子内部写死——`rtk config` 的 `[hooks]` 段只有 `exclude_commands` / `transparent_prefixes`，**没有能改前缀的开关**。于是最迷惑的形态：钩子 exit 0、配置界面显示正常，但每条被改写的命令都以 127 告终（`git add` 失败，`git status` 只是「输出怪」因为它活下来了）。

- **判据**：`rtk hook check "<cmd>"` 干跑 → 输出 `rtk <cmd>` 即本条；`rtk hook check "rtk config"` → `No rewrite`，证明只在**无前缀**时加前缀，不会叠成 `rtk rtk`。
- **解法（已落地）＝给裸名补 PATH 可达的 shim，不是改钩子配置**：
  - `rtk.cmd` 写进 WinGet 包目录（该目录**在注册表 PATH 里**）→ 任何新进程都解析得到；
  - Git Bash 另需一份同名 sh 脚本走 `exec <abs path> "$@"`（放在 `C:\Users\USER\bin`，`chmod +x`）。
  - sh 脚本与 .cmd 两份都要，缺一份就有某类进程解析不到。
- **反向验证**：移走 shim → 裸 `rtk` 立刻回到 `command not found`；放回 → `rtk 1.2.1`（两次读数，因果链坐实）。
- **`C:\Users\USER\bin` 的假象**：该目录此前**只在 Git Bash 进程 PATH 里**、注册表 `HKCU\Environment\Path` 里没有（`-contains` 为 False），是 dev shell 注入的。要让 shim 长期生效必须**显式写进注册表**（已追加，29→30 项；备份 `~/.zcode/cli/user-path-backup-20261126.txt`）。
- **判「裸名是否真在 PATH」的正确读法**：别信 `echo $PATH`；用 `powershell -NoProfile -Command "rtk --version"` 或 `cmd //c "rtk --version"`——全新进程才能反映注册表真值。
- 账本已记：`docs/LESSONS.md` **L108**（两层写在同一条里），提交 `b3024bade`（第一层）+ `e756c04`（第二层）。
- 副作用：rtk 正常后 Bash 输出会被压缩（`git commit` 显示成 `ok 1 file changed` 而非标准 `[master xxx]`），这是健康的，不是故障。

## billion-context（bili，上下文压缩）

用户侧报错：`cannot route tool "acp_status": no conversationId, no outbound witness match, and 0 conversations active on this proxy`。三层原因，越往下越硬：

1. **会话 ID 传不进来**。`dist/zcode/mcp-entry.js` 的绑定只认 `process.env.CLAUDE_CODE_SESSION_ID || BILI_CONVERSATION_ID`（后者的优先级更低，且只有前者会置 `IDENTITY_BINDING`/`ORPHAN_ADOPT`）。ZCode 不设这两个变量。**存在可用的旁路**：`initialize` 请求的 `params._meta.ui.sessionId` 会被读成 conversationId（源码 `const fromMeta=params._meta?.ui?.sessionId`）——手工按这个字段握手实测成功，说明能力有，缺的是 ZCode 客户端不传。**这一点改不了，属客户端行为。**
2. **proxy 一直空转**。`curl http://127.0.0.1:18787/__bili/plugin/status` 返回 `"phase":"pre-first-request"`、`"sessionId":null`，且它记住的 baseURL 是某个历史 provider（实测是 AMD 的地址），根本不是当前在用的。`~/.config/magpie/bili-saved.json` 同步显示 `sessions:0, requests:0, live:false`。
   - 端口注意：proxy 基准端口是 **18787**（源码 `ZONE_PORT_BASE=18787`），而 mcp-entry 的 `DEFAULT_PROXY_ORIGIN` 默认写的是 **8787** ——默认值本来是错的，靠 `readProxyInstanceFile()` 发现记录文件才连对，**不要拿 8787 不通当故障结论**。
3. **最根本：环回地址被硬编码拒绝**。`isLoopbackHttpUrl()` 把 `localhost / ::1 / 0.0.0.0 / 127.0.0.1 / 127.*` 全判为 loopback，命中即 `loopback target (...) never re-proxied (#809)`，不重写 baseUrl。而本机在用的 `magpie` provider 正是 `http://127.0.0.1:3425` → **永远不可能被 bili 压缩**。
   - 对照：`~/.zcode/v2/provider_config.json` 里 20 个真·远端 provider 已被改写成 `http://127.0.0.1:18787/bili/https://...`，只有 loopback 那几个（Relay/本地/WorkBuddy2API/magpie）没动。
   - Magpie 网关监听 `0.0.0.0:3425`，用 LAN IP `10.10.0.24:3425` 访问返回 200，理论上可骗过 loopback 判定；**但已否决**：改成 LAN 地址后 API key 校验失败（"not an enabled magpie gateway key"），且等于把网关暴露到局域网。

**结论（回答用户「能不能修」用这个）**：Magpie 网关与 billion-context 的流量压缩是**架构级互斥**——两者都在「模型前加一层代理」，而 bili 明确不代理 loopback。二选一：要么关掉 bili（省得它空转报错），要么放弃 Magpie 路由改用被 bili 改写过的远端 provider。bili 的 MCP 工具（compress/decompress/search_context/acp_status/acp_cache）需修好第 1 层才有用，而第 1 层卡在 ZCode 客户端不传 `_meta.ui.sessionId`。

### 处置结果（2026-11-26 用户定案）

- 用户**已在 ZCode 界面关掉** `bili` MCP 与 `SessionStart` 钩子（bootstrap-hook.js），保留 RTK 的 PreToolUse。bili proxy 是 `mcp-entry.js` 拉起**子进程**（实测父子链：18787 端口的 pid 父进程就是 mcp-entry），关掉 MCP 后会自动退出，不必手工清进程。
- **被 bili 改写的 provider baseUrl 已全部还原**：`~/.zcode/v2/provider_config.json` 里 20 条 `http://127.0.0.1:18787/bili/` 前缀已剥离（回读：`/bili/` 0 处、`18787` 0 处、JSON 合法、行数与原备份一致）。备份 `provider_config.json.bak-unbili-*`。
  - 注意：`provider_config.json.bili-bak` 这份 bili 自留的「备份」实测与被改写的当前配置**完全一致**（0 差异），**不可作为回滚源**——它是被自身改写结果覆盖过的。
  - 影响面远小于「20 个」的表面数字：其中 **18 个本来就是 disabled**，真正启用的只有「龙猫」「华龙算力」，且都不是当时在用的 provider。还原后 `magpie`(127.0.0.1:3425) 不受影响。
  - 前缀剥离是安全的字符串操作：形态统一为 `baseUrl` 且前缀唯一，校验「剥完必须以 http(s):// 开头」即可，无变体。
  - 遗留观察：3 个 provider 的 baseUrl 是空串（`DeepSeek`、两个 `account:bigmodel-*`）——它们是账号型 provider 本来就不走 baseUrl，不是改坏的。

## 排查口径（可复用）

- ZCode 日志：`~/.zcode/cli/log/zcode-YYYY-MM-DD.jsonl`（单日几十 MB，用 `grep` 抽事件名，别整读）。
  - `grep -c 'hook.run.failed'` 看钩子失败量；`grep -oh '"source":"config.PreToolUse[^"]*"'` 定位是哪条钩子。
  - `mcp.server.failed` 抽 `context.error` 分类（本轮真凶是 OpenIDEA 未启动，与 RTK/bili 无关，别混为一谈）。
- bili 状态：`curl http://127.0.0.1:18787/__bili/plugin/status?conversationId=zcode`、`/__bili/plugin/manifest`（`/health`、`/status` 会 403，不是故障）。
- Magpie 侧：`magpie library mcp show <name>`、`magpie data`（files=`~/.config/magpie`、cache=`~/.cache/magpie`）、注入记录 `~/.config/magpie/bili-plugins.json`（本轮只有 `claude` 一个 key ⇒ **Magpie 的 RTK/bili 开关只管 Claude Code，ZCode 的配置是另手写的，不受那个开关约束**）。

相关：[[project-pending-plans]]、[[offpeak-automation-quirks]]（同为 ZCode 侧工具坑）
