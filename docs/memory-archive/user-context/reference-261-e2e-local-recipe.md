---
name: reference-261-e2e-local-recipe
description: 本机做 261/263（2026.1.x/2026.3）真机 MCP 端到端的方法与三个假结论陷阱（插件装哪、selector 隔离、怎么判「插件真的生效」）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_c2c2736b-1885-49ae-88c7-df7f389dfdec
---

2026-11-18/19 实测可复用的 261/263 真机方案（T-McpGlobalBreakHardening）：

- 261：`curl -x http://127.0.0.1:7890 -L -o ideaIU-2026.1.3.zip https://cache-redirector.jetbrains.com/www.jetbrains.com/intellij-repository/releases/com/jetbrains/intellij/idea/ideaIU/2026.1.3/ideaIU-2026.1.3.zip`（1.64GB，`build.txt` 应为 `IU-261.25134.95`）。该 zip **不含 JBR**，要 `IDEA_JDK` 指向 243 的 JBR 21（gradle transform 缓存 `ideaIU-2024.3.7.1-win/jbr`）。
- 263：gradle 缓存里现成 `idea-2026.3-win`（IU-263.7307.200，自带 JBR 25，`plugins/mcpserver-plugin/lib/intellij.mcpserver.jar`）；`bin/idea.bat` + 自带 jbr 直接可跑，无需外挂 JDK。
- 许可：`idea.key` 放自定义 config 目录 + `-javaagent:C:/Users/USER/.7t/patch/qwdn-afb.jar`；263 的 key 可取 `%APPDATA%\JetBrains\IntelliJIdea2026.3\idea.key`。
- 配置隔离用 `IDEA_PROPERTIES=<file>`（写 `idea.config.path` / `idea.log.path`）。**`idea.system.path` / `idea.plugins.path` 属性不被采纳**（261/263 实测）。
- **263 的 selector 陷阱（会出假读数）**：`idea.bat` 命令行里硬编码 `-Didea.paths.selector=IntelliJIdea2026.3`，排在 vmoptions 的 -D **之后** ⇒ 后者被压掉，plugins 落到用户真实 2026.3 目录、加载的是用户日常安装的**同版本号**插件。隔离法＝`sed 's/-Didea.paths.selector=IntelliJIdea2026.3 /-Didea.paths.selector=IntelliJIdea2026.3E2E /' idea.bat > idea263e2e.bat`，插件装 `%APPDATA%\JetBrains\IntelliJIdea2026.3E2E\plugins`。
- 预置 `cfg/options/mcpServer.xml`（`McpServerSettings.enableMcpServer=true`）、`trusted-paths.xml`、`mp-sql-visualizer.xml`（验总开关写 `mcpToolsEnabled=false`）；Registry 逃生键写 `cfg/options/ide.general.xml` 的 `<component name="Registry"><entry key=... value="false"/>`（文件已存在就直接加 entry）。

**三个假结论陷阱**：
1. `/stream` 返回 200 **不能**证明插件生效——平台自身就 200。判据必须是 `tools/list` 里 11 个 `sqlv_*` 全在（261：65 工具；263 修复后 102 工具）+ idea.log 的 `O-68: mcpToolFilterProvider 注册完成（form=…, build=…）`。
2. **`Loaded custom plugins:` 必须只有 SQL Visualizer 一条**——混入 Air/JRebel 等用户插件＝污染（加载的是用户真实安装），263 首跑即踩。
3. 263 上 `McpToolset` 新增 isUserConfigurable/displayName/displayDescription 三钩子，动态壳基类不补齐时 11 个 sqlv 只剩清单第一个（92 工具仅 1 个 sqlv、idea.log 无异常）——**已修 `c75203c7b`**；下次平台再给 toolset 接口加钩子，症状同形（已由 `McpToolsetShellFactoryTest` 守卫钉基类钩子面）。

请求体：`POST http://127.0.0.1:64342/stream`，头 `Content-Type: application/json` + `Accept: application/json, text/event-stream`，body 为 `initialize`；响应头取 `mcp-session-id` 才能继续 `tools/list`。Git Bash 坑：`taskkill`/`cmd` 须 `MSYS2_ARG_CONV_EXCL='*'` + `cmd /c`（`//c` 会吞成 `'ode' is not recognized`）。

**运行期热切 GUI 走查附加坑（20261119）**：
1. `IDEA_VM_OPTIONS` 环境变量通道**失效**——bat 的 FINDSTR 把带正斜杠的路径吃成 `C:vmoptions261.txt`，javaagent 加不进去 ⇒ 许可弹窗循环。正解＝把 `-javaagent:...qwdn-afb.jar` 直接写进发行版自带 `bin/win/idea64.exe.vmoptions`（改的就是发行树，key 仍在 cfg）。
2. **长解压别放 C 盘**——1.6GB zip 解出 3.9GB 直接把 C 盘挤到 11MB 剩余；解压目标选 F 盘。解压未完成就启动会报 `Could not find installation home path`（product-info.json 最后才解出）。
3. Swing 设置对话框对 UIA 树几乎不可见（只暴露 titlebar），**普通坐标点击常落空**（effect_evidence unchanged）；改 `agent.computerUse.computer.left_click({target:{type:"coordinate",...}, strategy:"event"})` 才落得进。设置页导航＝ctrl+alt+s → 搜索框输入页名 → event 点击左树目标行；页面会停留在最后访问页（重开直达）。
4. 热切验证判据＝Apply 后**无重启**看三样：idea.log 热注册/热注销两条（`11 toolsets registered` / `gate filter unregistered`）、`tools/list` 计数变化、`/stream` 仍 200。⚠️ 工具清单变化本身不算热同步证据——平台 `isEnabled()` 过滤会照样隐藏工具，必须看注册/注销日志行。