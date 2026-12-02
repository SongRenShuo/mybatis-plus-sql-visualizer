---
name: reference-real-ide-debug-entry
description: 用户真机排障入口——真实 IDE 2024.3.7.1 的日志/设置/构建戳位置、demo 工程四个本地库、dbx MCP 本地 MySQL 连接（查元数据坐实断言）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_598c1639-3398-416c-ac31-3c129bbc5bca
---

用户日常**在真实 IDE 里跑插件**（20260917 明确「我用的是真实 idea2024.3.7.1」），不是 runIde 沙盒。报障排障按这张表取数：

| 项 | 位置 / 值 |
|---|---|
| 运行 IDE | 真实 IntelliJ IDEA **2024.3.7.1**（与本仓 build.gradle.kts 的 `intellijIdeaUltimate` 同版本）；**日常 IDE 是 IU 2026.2**（`%LOCALAPPDATA%\JetBrains\IntelliJIdea2026.2`，2026-09-23 实测），插件已装进 2024.1/2024.3/2026.2 三处 config。**报障先问清是哪个 IDE**——键位/平台行为在两个版本上不同（见 [[reference-platform-artifact-keymap-lookup]]）。**⚠️ 修正（2026-09-23 实测，本条曾把日常 IDE 的工程日志误判成「无插件运行期日志」）**：`%LOCALAPPDATA%\JetBrains\IntelliJIdea2026.2\log\idea.log` **含完整插件运行期日志**——`SqlLogManager`/`SqlLogConsoleBridge`/`AgentManager` 的 attach/startCapture/scanAll/attachFilter 逐行 INFO 都在里面（用户报「日常 IDE 关闭增强捕获后控制台零捕获」即由此段日志定案）。**20261005 补**：日常 IDE 本体在 `C:\Users\USER\AppData\Local\Programs\IntelliJ IDEA`（`product-info.json` buildNumber=**262.10968.63**）；其 `lib/` 有 `intellij.libraries.asm.jar`+`intellij.libraries.asm.tools.jar`（均含 `org/objectweb/asm/ClassWriter`）→ `org.objectweb.asm` 是平台已知包。对照：沙盒平台（gradle 缓存 `F:\gradle-home\caches\9.7.0\transforms\*\transformed\idea-2026.2.1/2026.2.3-win\lib`）**无 asm jar**——MCP 动态壳真机 CNFE/沙盒绿的产品裁剪差异根源，见 [[mcp-tools-live-test-and-open-bugs]]。D 盘另有三套：`/d/RuanJian/JetBrains/IntelliJ IDEA`（241）、`IntelliJ IDEA 2`（243）、`PyCharm`（262.10968.92，同平台线、lib 同有 asm） |
| 日志 | `%LOCALAPPDATA%\JetBrains\IntelliJIdea2024.3\log\idea.log`（沙盒才是项目 `build/.../log*`） |
| 构建戳 | 用户截图标题栏 `MPV-Build: <epoch 毫秒>` = 该构建时间。**先按它切日志窗口**，再核「老文案是否停在更新前、新文案是否只出现在更新后」 |
| 自测埋点 | 插件日志前缀：`[M36]`（预览/执行全阶段：`showSql branch=…` / `exec prewarm` / `attachConsole` / `exec file updated`）、`[T-PreviewFast] request→dialog` 与 `request→console-visible`（三段耗时，性能排查入口）、`[T-ExecDocSync2][conflict-probe]`（文件冲突复发取证） |
| 插件设置 | `%APPDATA%\JetBrains\IntelliJIdea2024.3\options\mp-sql-visualizer.xml`（`@State` 声明 `roamingType = DISABLED`，本机实际仍落在 Roaming）；组件 `MpSqlVisualizerSettings` / `MpSqlVisualizerHistory`；**文件里没有 `formatSql` 键即默认 true**（默认多行格式化），可据此排除「设置被改坏」这类怀疑 |
| demo 工程 | `F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo`；`.idea/dataSources.xml` 四个本地库：`jpa_demo@localhost`→`jdbc:mysql://localhost:3306/jpa_demo`、`mpj_demo@localhost`→`/mpj_demo`、`mp_demo@localhost`→`/mp_demo`、`kotlin_demo@localhost`→`/kotlin_demo`（uuid 与名可互查，`.idea/data_source_mapping.xml` 用 uuid 引用） |
| 元数据核对 | dbx MCP 连接 **「本地 \| MySQL」**（127.0.0.1:3306）——查 `information_schema.COLUMNS` 直接坐实「哪个库的同名表缺哪列」这类断言（比读代码快） |
| 执行产物 | exec 文件 `<demo>/.idea/sql-visualizer/exec/mpsql-exec.sql`（末次预览/执行内容，可直接读盘核对）；数据源绑定见 `.idea/data_source_mapping.xml` |
| 沙盒日志 | **先看 `runIde` 沙盒：`<repo>/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/log/idea.log`**（IntelliJ Platform Gradle Plugin 2.x 默认沙盒位；**插件的全部 INFO 日志都在这里**，含 `SqlLogManager` / `AgentManager` / `PremainRunConfigurationExtension` 逐行，是「开关到底有没有生效」类报障的第一现场）。沙盒配置在同级 `config/options/mp-sql-visualizer.xml`（可读 `enhancedCaptureConfirmed` 等真值）。另有两处旧路径：`build/MPSV-*/…/log/idea.log`（自定义 `sandboxContainer` 时）与 `build/*-runide.log`（`-PgifRecord` 态，**不是 idea.log、内容里也没有 build number 行**，只有带 `IU-2026.2` 字样的行） |
| 并行工作树日志（2026-09-23 实测） | 每个工作树**自带沙盒**：`F:/code/Java/Gitee/SongRenShuo/<worktree>/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/log/idea.log` + 同级 `config/options/mp-sql-visualizer.xml`。`%LOCALAPPDATA%\JetBrains\*\log` 只覆盖装在真机 IDE 里的那份插件；找「刚才那次运行」的插件日志，先按 mtime 在 `F:/code/Java/Gitee/SongRenShuo/*/.intellijPlatform/sandbox/*/*/log/idea*.log` 里挑最新（`ls -lt`），别默认去 `%LOCALAPPDATA%` |
| 已装插件 jar（判断某功能在不在发布版里） | `%APPDATA%\JetBrains\<IDE>\plugins\mybatis-plus-sql-visualizer\lib\mybatis-plus-sql-visualizer-<版本>.jar`——**这是「已发布版是否受影响」类问题的唯一权威**：2026-09-23 解开 `2026.9.18-beta.4.jar` 实测**无 `Premain*` 类、plugin.xml 无 `runConfigurationExtension` 注册**（`since-build="243"`），即真实 IDE 里根本不会注入 `-javaagent`。只看源码会把「未发布的功能」误判成现网缺陷 |
| 开发 IDE 日志 | `%LOCALAPPDATA%\JetBrains\IntelliJIdea2026.2\log\idea.log`（+ `idea.1..12.log` 轮转）**只含「本仓被打开/构建」的工程事件，没有插件运行期日志**——用户报障时若在此翻 `SqlLogManager` 只会白找；该 IDE 装的是发行 jar（`plugins/mybatis-plus-sql-visualizer/lib/mybatis-plus-sql-visualizer-2026.9.18-beta.4.jar`），只用于开发/构建。日志被第三方插件（Show Comment 的 `NoClassDefFoundError: KDoc`）刷到 10MB/轮转，20 分钟就能吃掉 12 个文件，切窗口前先看首行时间 |

用法：用户报「真机又出问题」→ 按构建戳切日志 → 再用上表两张（DB 元数据 + 工程配置）交叉验证，最后才读代码。相关：[[pitfall-log-first-not-code-reasoning]]、[[pitfall-dbn-perfile-datasource-mapping]]、[[pitfall-console-doc-is-file-doc]]、[[runide-demo-verify-workflow]]（沙盒侧路线）。
