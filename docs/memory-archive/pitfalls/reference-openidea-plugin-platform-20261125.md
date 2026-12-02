---
name: reference-openidea-plugin-platform-20261125
description: OpenIDEA（Rust/Tauri + WASM 插件）平台事实——不是 IntelliJ 分支、API 1.15 已发布/1.16 开发中、无 PSI 无 SQL 执行、gutter/导航/预算、process/javaAgent 约束；**安装态读不到包内 jar**、websocket 事件要 events 能力
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_0632cd73-fcd6-4bbd-a241-6ad62dbaa244
---

OpenIDEA 是「用 Rust 重造的 IDEA 体验」，官方仓 `F:\code\Java\Github\other\openidea`（main @ a7b67347c，2026-11-25 拉取），社区插件注册表 `...\openidea-plugins`，本机安装 `D:\RuanJian\OpenIDEA\openidea.exe` 0.1.51。调研分册在仓库 `docs/调研报告/20261125-openidea-support/`。

架构（决定性）：Tauri 2 桌面壳 + TS 前端 + wasmtime 插件引擎；插件是 WASI preview2 / component model 的 WebAssembly 组件。Java 智能来自 JDT LS，Kotlin 只到 Maven 编译快照桥（`java/kotlin-bridge/README.md`）。版本要分三层：main 开发版 **1.16.0**、已发布快照 **1.15.0**、本机 0.1.51 随附 **1.15**（`git show v0.1.51:wit/plugin.wit`）；线上文档站与 `docs/zh/changelog.mdx` 滞后（仍写 1.6.0 / 0.1.40），一律以仓库 `wit/` 与 tag 为准。`engines.openidea` 从 `^1.15` 起声明。

与 IntelliJ 插件的根本差异（会直接改变移植设计）：

- 没有 PSI/AST。项目读取只有 `read-file`、`find-files(glob)`、`search-text(regex)`、`symbols(宿主内存索引的模糊符号搜索，不含未保存编辑)`（`workspace.wit`）；**类型解析与成员查询官方明写推迟到 API 2.0**；`language-servers.request` 只放行服务器自有方法，`textDocument/*` 一律 invalid。
- 符号索引其实收录 Java 字段与形参（`queries/java/outline.scm` 有 `@def.field`/`@def.constant`/`@detail`），但 `symbol-info` 只暴露 name/kind/container/location——**字段名可查（`symbols("User.")` 容器限定），类型拿不到**。
- 导航/装订区有专用通道：`document-indexer` 发布跨文件关联图（definitions/references/markers/aliases），宿主自己回答 Go to Declaration 与 gutter 图标、不再回调插件；`alias` 注释明写「mapper 继承父接口的 statement 靠它找」（`indexing.wit`）。另有 `providers.definition`/`line-markers`/`code-actions`、`language-features.gutter-actions`。
- 编辑路径预算 50 ms 软 / 500 ms 硬中断（格式化 5 s），重分析必须自建缓存。
- `database` 接口不执行 SQL：只 `upsert-source`/`set-credential`/`connect`；驱动仅 sqlite/postgres/mysql/sqlServer/clickhouse/oracle（`database.wit`）。
- `mcp` 接口只发现内置 MCP Server 的 stdio argv；工具暴露走 `contributes.mcpTools` + 导出 `mcp-provider.call`。
- `process:<program>`：程序在 PATH 解析并固定内容哈希，文件被替换（JDK 小版本升级）需用户重新批准；单插件最多 8 个常驻子进程，stdout/stderr 可流式读到 128 MiB（`io.wit`）。
- **安装态读不到包内 jar（2026-11-25 探针实测）**：安装只复制 manifest 引用文件 + wasm，未被引用的 `probe/probe.jar` 不进安装包；WIT 也没有安装目录路径，只有 `fs.plugin_dir()`。`link` 开发态可用「项目根相对路径」命中包内 jar，安装态不可达 ⇒ 随包 jar 的 sidecar 方案不可行，须改成「首次 `net:` 下载到 `fs.plugin_dir()` + sha256 校验」或要求用户指定外部 jar。
- **WebSocket**：`net.websocket-connect`（API 1.6+，每插件最多 8 条，loopback `ws://` 允许）配 `on-event:websocket-ready` + `drain`。**`websocket-ready` 的订阅还要 `events` 能力**（SDK `EventKind::capability()` 决定），只声明 `net:<host>` 会连上但收不到事件。
- `java.agent`：插件随包带 jar，IDE 在 Application / Spring Boot / JAR Application 的 VM 选项后追加 `-javaagent`；测试、Maven/Gradle 目标、应用服务器、远程 JVM 不支持。
- 能力需在 `plugin.toml [capabilities]` 声明并由用户批准；高风险项等同任意代码执行。

市场已有直系竞品（本机 `%APPDATA%\ai.l0ng.openidea\plugins\market-index.json`，263 条）：`openidea.mybatis`（官方 MyBatis Navigator 0.4.2）、`qtvbwfn.mybatis-duo`、`jiusi.mybatis-log`、`weigram.hotreload`、`ritsu.sqltoy-navigator`、`izzyjere.jpa-powertools`。宿主 PR `#3641`「SQL in MyBatis mapper XML」已合并，已有 SQL 着色/表列补全，别当差异化卖点。与 [[project-openidea-port-research-20261125]] 配套。