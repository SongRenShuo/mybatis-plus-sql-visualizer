# T-SecurityRedTeamV2 · 集成分支验收记录（SEC-01~11 / SEC-10 / T-SAF-08·25 + V-1/V-2/V-3）

- **验收日期**：2026-12-24 16:05（Asia/Shanghai）
- **验收对象**：`integration/T-SecurityRedTeamV2` @ `110a91955`（合流前已并入 master `de259ff4b`；本地 / Gitee / GitHub 三端 head 一致）
- **相对 master（验收时点 2026-12-24 16:05）**：ahead 40 / behind 0；内容面 **90 文件 +4624 / −613**（其中新增文件 19 个）。注：验收记录落盘提交后分支 ahead 41；master 同日后又前进 2 笔纯文档提交（`5c862fd54`/`f2d9043c2`），故当前 behind 2（纯文档、零代码差异）——合 master 前需再并一次 master。
- **验收性质**：**文档化集中验收（代码 + 定向单测 + gate CI 口径）**。本分支**未做 UI 真机验收**（见 §五，如实标注，不冒充已验）。
- **主要证据**：
  - gate CI：`51528302753`（2026-12-24 合流后，16 job success + 2 skipped）、`50441529572`（12-19 收尾并 master）、`50445568466`（SEC-10）、`50458713238`（T-SAF-08/25）
  - V-1 实测验文档：`docs/验收文档/20261218-1020-T-SecurityRedTeamV2-V1-MySQL可执行注释EXPLAIN实测-验收文档.md`
- **与 master 的验收文档对比**：合流前 `git diff master...分支 -- docs/验收文档/` 为**空**，即分支没有带来任何新验收文档（既有的 V-1 实测文档 master 里同 blob）；**本文件是分支新增的第一份、也是唯一一份验收文档**。

---

## 一、结论速览

| 项 | 实现提交 | 判据（计划内定义） | 证据 / 读数 | UI 真机 | 结论 |
|---|---|---|---|---|---|
| SEC-01 | `b85842049` | 每会话随机 token 握手，未通过前事件/回执/心跳一律丢 | `AgentProtocolAuthTest`、`AgentSessionAuthTest`；gate 绿 | ❌ 未做 | ✅ 代码/单测已验 |
| SEC-02 | `26bfc637a` | 只读守卫拒收 MySQL 可执行注释 `/*!`（`/*M!` 一并） | `McpSelectGuardTest`（38 例）；V-1 实测支撑 | ❌ 未做 | ✅ 已验（V-1 佐证） |
| SEC-03 | `770cd9455` | HTML 报告元信息/参数来源三处转义 | `HtmlReportFormatterTest`（14 例） | ❌ 未做 | ✅ 代码/单测已验 |
| SEC-04 | `eeb3dffb9` | 清单 sha256 校验 + zip 条目名/路径安全 + scheme 限制 | `PluginUpdateRunnerTest`/`UpdateZipGuardTest`/`UpdateSourceTest`/`UpdateManifestTest` | ❌ 未做（更新链真机难造） | ✅ 代码/单测已验 |
| SEC-05 | `0704cc08a` | 历史检索预览可脱敏 + 标注不可信来源 | `HistorySearchToolTest` | ❌ 未做 | ✅ 代码/单测已验 |
| SEC-06 | `f74f24392` | CSV/TSV 公式注入中和（`=+-@` 前置单引号） | `SqlExportServiceTest`、`PortableSqlExportTest` | ❌ 未做 | ✅ 代码/单测已验 |
| SEC-07 | `073aaee80` | 系统浏览器 scheme 白名单（仅 http/https） | `SafeBrowserTest` | ❌ 未做 | ✅ 代码/单测已验 |
| SEC-08 | `c69bb64c0` | `ACCESS_EXTERNAL_SCHEMA` 置空 + XInclude 禁用 | `SecureXmlTest` | ❌ 未做 | ✅ 代码/单测已验 |
| SEC-09 | `1a37be522` | 11-06 自审 25 条线索逐条复核台账 | `docs/安全审计/2026-12-15/自审线索复核台账.md` | — | ⚠️ 已交付台账，**18 条仍存在**（见 §五） |
| SEC-10 | `3ca1b8214` | Ed25519 更新包签名（Missing→WARN、Mismatch/不可验→拒装） | `UpdateSignatureTest`/`UpdateManifestTest`/`PluginUpdateRunnerTest`；gate `50445568466` 绿；`dev-support/sign-update-zip.py` | ❌ 未做（计划明写以单测为准） | ✅ 代码/单测已验；**端到端验签未做**（见 §五） |
| SEC-11 | `fbf7cffbc`（+`0c831374a`/`c481d5b0b`） | premain agent jar 复用前实算 CRC32 | `PremainJarIntegrityTest`、`AgentManagerPremainTest`（17 例） | ❌ 未做 | ✅ 代码/单测已验 |
| T-SAF-08 | `fbfc7e8ca` | 设置导入/项目 XML 的 SQL 位形值校验 | `SettingsValueValidatorTest`、`ProjectPluginSettingsTest` | ❌ 未做 | ✅ 代码/单测已验 |
| T-SAF-25 | `fbfc7e8ca` + `1f16694d6` | 有界正则防 ReDoS + 动态表名正则缓存并发/容量/负缓存 | `BoundedRegexTest`、`DynamicTableNameProcessorTest` | ❌ 未做 | ✅ 代码/单测已验 |

---

## 二、V 项（计划 §五 待验证项）

### V-1（SEC-02 前提，MySQL `/*!` 在 `EXPLAIN` 包装下的行为）✅ 已完成（有独立验收文档）

- 依据：`docs/验收文档/20261218-1020-T-SecurityRedTeamV2-V1-MySQL可执行注释EXPLAIN实测-验收文档.md`（本机 MySQL 8.0.12 实测）。
- 结论（以该文档 §九 为准）：
  1. `EXPLAIN <sql>` 包装下 MySQL 8.0.12 **照样在解析期展开 `/*!...*/`**（与 EXPLAIN 无关）。
  2. **「展开」≠「执行」**：顶层 select list / WHERE / 标量子查询 / DML 主体在 EXPLAIN 下不执行；**但派生表被物化时会真执行**（E5/J1/J2/M1/N3 稳定 ~1000 ms，只读账号同样成立）。⇒「EXPLAIN 一定不执行」这个前提**在 MySQL 上不成立**。
  3. **V-1 的降级条件不成立 ⇒ SEC-02 不降级**，`拒 /*!` 是主修法（建议把 MariaDB 的 `/*M!` 一并纳入）。
- ⚠️ **口径订正**：`20261219-1100-…收尾…开发计划.md` §I-2 里把 V-1 总结成「EXPLAIN 会展开但不执行其内容（SLEEP 不延时、OUTFILE 不写）」——该结论**只覆盖 select-list 常量，漏了派生表物化会真执行**，口径偏窄；引用请以 V-1 验收文档 §九 为准。

### V-2（SEC-01 兼容：agent 与主插件是否严格同版本分发，要不要兼容旧 agent）✅ 本次已核实（2026-12-24）

- **核实方式**：只读源码（`AgentManager.kt` + `build.gradle.kts` + `sub-projects/sql-visualizer-agent` 构建链）。
- 证据链：
  1. agent fat jar **内嵌进插件自身**：`build.gradle.kts` 把 `:sql-visualizer-agent:agentFatJar` 复制到主插件 `resources/agent/mps-sql-agent.jar`；运行时 `AgentManager.AGENT_RESOURCE = "/agent/mps-sql-agent.jar"`。
  2. 两条注入路径都**从插件自身 classpath 取**该 jar：attach 走 `extractAgentJar()` → `javaClass.getResourceAsStream(AGENT_RESOURCE)`；premain 走 `extractPremainAgentJar()` → 同一资源。⇒ 不存在「独立分发/独立升级的 agent」，agent 版本恒等于已安装插件版本。
  3. 磁盘残留复用有防呆：premain 落盘目录 `…/mp-sql-visualizer-premain/mpsv-agent.jar` 按**内容 CRC32 定名**，复用前 SEC-11 `PremainJarIntegrity` 实算 CRC 复校（不符即重建）⇒ 旧版插件留下的同名 jar 不会被当缓存命中。
- **结论：agent 与主插件严格同版本分发，SEC-01 不需要为旧 agent 做 token 兼容**（fail-closed 语义成立）。
- **唯一兼容性注意（预期行为，非缺陷）**：插件升级前**已在运行**的应用进程，其 JVM 里已加载的是旧 agent；该进程重连新插件时因不发/发错 HELLO token 会被拒（fail-closed），需**重启该应用**才会载入新 agent 进增强捕获。属预期，建议在发行说明/文案层提示（本轮未写 UI 文案）。

### V-3（`update/update.json` 的 sha256 值）✅ 已定（用户 2026-12-19 拍板）

- 校验机制 SEC-04 已实现（Mismatch 拒装 / Missing 放行）；清单里的**值**由用户发版时本人填（AGENTS §7），`dev-support/update-zip-sha256.py` 已备。机制层完成。

---

## 三、CI 读数

| 轮次 | run | 上下文 | 结果 |
|---|---|---|---|
| 收尾并 master | `50441529572` | 12-19 集成分支并入 master 后 | success（16 job 全绿） |
| SEC-10 落地 | `50445568466` | Ed25519 签名提交 | success（16 job 全绿） |
| T-SAF-08/25 落地 | `50458713238` | 捞回设置校验/有界正则 | success（16 job 全绿） |
| 合流前同步重跑 | `51528302753` | 2026-12-24 merge master → `110a91955` | **success：16 job success + 2 skipped**（gate ✓；verify 243/253/263、marketplace 243/253/263、verifyplugin、test 1–5、test(fast)、agenttest、build 全绿） |

---

## 四、与 master 的差异面（供复核；均为验收时点 2026-12-24 16:05 的读数）

- 提交：40 笔（含 1 笔合流 merge `110a91955`）；本验收记录落盘提交后为 41 笔。
- 文件：90 文件 +4624/−613；新增 19 个（含 `SettingsValueValidator.kt`、`BoundedRegex.kt`、`UpdateSignature.kt`、`UpdateZipGuard.kt`、`PremainJarIntegrity.kt`、`HtmlEscape.kt`、`SafeBrowser` 改动、`sign-update-zip.py`、`update-zip-sha256.py` 及对应测试）。
- 文档：新增 5 份开发计划 + 1 份安全审计台账；**本验收记录为分支新增的唯一验收文档**（V-1 实测文档为既有、master 同 blob）。

---

## 五、未做 / 遗留（如实标注，不冒充已验收）

1. **UI 真机验收（2026-12-24 18:08–21:49 两轮，详见 §七）**：已真机闭环 SEC-01 token 握手与增强捕获、SEC-02 可执行注释拒收（262 平台 MCP）、SEC-03 HTML 报告转义、SEC-06 CSV 公式中和、T-SAF-08 设置导入校验、设置页/工具窗/预览面板冒烟；**仍无真机断言的项**：SEC-04/10 更新链校验与签名（真机难造）、SEC-05 历史检索脱敏、SEC-07 危险 scheme、SEC-08 XML 硬化、SEC-11 CRC 篡改文件、T-SAF-25 病态正则——这些按计划「真机不强制，逻辑以单测为准」收口。
2. **SEC-09 台账 18 条「仍存在」**（建议另立批次逐条处理）：#3 #4 #5 #8 #10 #12 #13 #14 #15 #16 #17 #18 #19 #20 #21 #23 #24 #25；其中 #1（凭据字面量在 `.agents/skills/db-env-provisioning/SKILL.md:160` 仍可见）需本人轮换并清理历史。
3. **SEC-10 端到端验签未做**：验签只在 `build-plugin.yml` 的 release/publish 模式跑，且 `update.json` 的 `signature` 值发版时才填；本分支尚未发版，故没有一次真实「签名 → 下载 → 验签」全链记录。
4. **V-2 的 UI/文案提示未落**：旧运行进程升级后需重启才进增强捕获，建议后续在发行说明或「未连接」提示里说明（本轮只做结论核实，未改文案）。
5. **V-1 建议补回归**：`EXPLAIN ANALYZE`（8.0.18+ 真执行）建议补 `McpSelectGuard` 回归用例锁死（V-1 文档 §九 附带的建议，本轮未做）。

---

## 六、复核方法（可复跑）

- 定向单测（示例）：
  `./gradlew :test --tests "cn.song.mybatisplus.visualizer.log.agent.AgentProtocolAuthTest" --tests "cn.song.mybatisplus.visualizer.log.agent.AgentSessionAuthTest" --tests "cn.song.mybatisplus.visualizer.mcp.McpSelectGuardTest" --tests "cn.song.mybatisplus.visualizer.update.UpdateSignatureTest" --tests "cn.song.mybatisplus.visualizer.update.PluginUpdateRunnerTest" --tests "cn.song.mybatisplus.visualizer.util.BoundedRegexTest" --tests "cn.song.mybatisplus.visualizer.config.SettingsValueValidatorTest" --tests "cn.song.mybatisplus.visualizer.log.agent.PremainJarIntegrityTest" --tests "cn.song.mybatisplus.visualizer.util.SafeBrowserTest" --tests "cn.song.mybatisplus.visualizer.xml.SecureXmlTest"`
- 全量门禁：`gh workflow run "插件门禁与发行（手动）" --ref integration/T-SecurityRedTeamV2 -f mode=gate -f branch=integration/T-SecurityRedTeamV2`，对照 §三 的 16 job 清单。
- V-1 复读：`docs/验收文档/20261218-1020-T-SecurityRedTeamV2-V1-MySQL可执行注释EXPLAIN实测-验收文档.md` §九。

---

## 七、沙盒真机走查（2026-12-24 18:08–18:50 243 平台；20:54–21:49 262/243 补测）

- **装置**：`integration/T-SecurityRedTeamV2` @ `805f41339` 构建的 243 沙盒（`../sql-visualizer-recording/sandbox-live/MPSV-SecRedTeam-UI243`），demo 工程 `mybatis-plus-sql-visualizer-demo`，`runIde -PgifRobotServer=true`；按 `ide-ui-acceptance` skill 全屏最大化（`SW_MAXIMIZE` + `HWND_TOPMOST`，主窗 `(-8,-8,1928,1040)`）。
- **Doctor**：4/5 PASS（在役 jar `mybatis-plus-sql-visualizer-2026.12.24.jar` mtime 18:16:28 晚于提交 106 分钟；`javap -p` 命中 `SettingsValueValidator` 22 行；robot-server 8580 → HTTP 200；idea.log 刷新 0–10 秒前）；第 4 项 FAIL 为**本轮自己的并行登记** `T-SecurityRedTeamV2-UI243`（预期，唯一 GUI 操作者）。
- **证据帧**：`C:/Users/USER/.config/alma/scratch/secredteam-shots/`（01-front … 51-demo-stopped；build 生命周期之外，不入 git）。

| # | 走查项 | 证据级别 | 读数 / 结论 |
|---|---|---|---|
| G1 | 预览面板冒烟（RoleMapper.xml `selectByIncludeFragment`） | 真机 GUI | Alt+Shift+Q 弹出预览，SQL 8 行 + 参数 `#keyword` + 折叠件 + 更多菜单/分享对话框全正常；`04-preview.png`、`05-more-menu.png`、`09-share-dialog.png` |
| G2 | **SEC-03 HTML 报告 XSS 转义** | 真机 GUI + 落盘文件 | 参数框填 `<script>alert(1)</script>` → 分享 → 导出 HTML 报告 → 落盘 `sec03-report.html`（2629 字节）：**裸 `<script>alert(1)</script>` 0 处、`&lt;script&gt;` 4 处、`&#39;` 12 处**（SQL 高亮 2 + 参数表 2）；`07-param-injected.png`、`30-import-done.png` 后的浏览器打开无弹窗 |
| G3 | **SEC-01 Agent token 握手 + 增强捕获** | 真机 GUI + idea.log | 从 IDE Run `MybatisPlusDemoApplication`：`openPremainChannel` 端口 55851 前置协商，`-javaagent` 带 `token=…`（脱敏日志），`premain 会话建立 pid=9928`，`CONFIG ACK#1 disabled=true` → 点绿色开启捕捉 → `ACK#2/#3 disabled=false` → `增强通道首条事件已到达并进入消费链`；SQL 日志面板出 `#1..#4 [MySQL] x54/x66 [SchedulerDemoTask.java:40]` 条目（含 `[MySQL]` 角标与来源帧）；`40-capture-on.png`、`41-sqllog-entries.png` |
| G4 | **T-SAF-08 设置导入值校验** | 真机 GUI | 导出当前设置 JSON（22 键），改 `logicDeleteValue="0; DROP TABLE t;--"`、`tenantColumnName="bad-name"` 后导入 → 关于页红字「设置导入失败：导入已拒绝：以下设置字段的值未通过 SQL 位形安全校[验]…」，非法值未落盘；`25-export-settings.png`、`30-import-done.png`、`30-msg-crop.png` |
| G5 | 设置页 / MCP Tools 渲染 | 真机 GUI | 搜索 `SQL Visualizer` 命中 7 个子页（UI and Actions / Shortcuts / SQL Preview / Table Name Mapping / SQL Log / MCP Tools / About）；MCP Tools 页 12 工具全列、`MCP 输出脱敏` 开关在位；`22-settings-search.png`、`32-mcp-tools.png` |
| G6 | 工具窗与日志行右键菜单 | 真机 GUI | SQL 日志/日志→SQL/SQL→Java/SQL 历史/SQL 预览 5 页签在位；行右键 14 项含「导出可见行集 (CSV/TSV/TXT/SQL)」及格式弹层；`37-sqllog-toolwindow.png`、`42-row-context.png`、`45-format-popup.png` |
| G7 | 运行期异常 | 日志判据 | 全程 idea.log **ERROR 0 条**；插件 WARN **3 条**：① `SqlLogConsoleBridge` 两条（243 平台 `RunContentManager` 类不可用 → 轮询兜底，紧接 `attach: 成功 RCM=RunContentManagerImpl, consolesAttached=1`）；② `AgentSession` 一条（收尾强杀 demo 进程 `pid=9928` 触发 `Connection reset`，属正常断链日志） |

### 补测（20:54–21:49，SEC-02 / SEC-06）

- **装置**：`-PgifRecord=true` 起的 **262 沙盒**（`sandbox-live/MPSV-SecRedTeam-UI262`，平台 2026.2.1，MCP 工具链需 262+）；SEC-06 在同一分支的 243 沙盒复验（同一份插件 jar，中和逻辑一致）。262 沙盒因平台 Ultimate 试用弹窗 + AI Assistant `Disposer` 内存泄漏反复触发 restart，故 MCP 用 262、GUI 落盘用稳定 243 分开取证；**已核实基线与在役 jar 一致**（`javap -p` 命中 `neutralizeFormula`；直接调用在役 jar `SqlExportService.format` 输出 `'+1+1,1,'=cmd|'/c calc'!A0`）。

| # | 补测项 | 证据级别 | 读数 / 结论 |
|---|---|---|---|
| G8 | **SEC-02 MCP 只读守卫拒 MySQL 可执行注释** | 262 平台真机 MCP + `[MCP-AUDIT]` 日志 | `dev-support/mcp-test/mpsv-mcp-test.mjs list` 命中 12 个 `sqlv_*` 工具；`sqlv_explain` 三组对照：① `SELECT /*!50000 SLEEP(2) */ 1` → `sql_blocked`（`MySQL executable comments (/*! ... */) are not allowed`）；② `SELECT 1 /*!50000 INTO OUTFILE '/tmp/x' */` → `sql_blocked` 同上；③ `SELECT /* 普通注释 */ 1` → 穿过守卫到 `datasource_unreachable`（普通注释未误伤）。idea.log 三条 `[MCP-AUDIT] tool=sqlv_explain status=sql_blocked/blocked` 对应三条请求 ✅ |
| G9 | **SEC-06 CSV 公式注入中和** | 243 沙盒真机 GUI + 落盘文件 | SQL 历史页喂入夹具（`source=+1+1`、`sql==cmd|'/c calc'!A0`）→ 行右键「导出 SQL」→ 格式选 CSV → 落盘 `sec06-formula-243.csv`（83 B）：`time,source,duration_ms,sql\n2026-12-24 21:10:00.000,'+1+1,1,'=cmd|'/c calc'!A0\n`——**`+` 与 `=` 两个公式触发字符均前置单引号**，RFC 4180 引号包裹生效；`243b-04-entry.png`、`243b-07-format.png`、`243b-11-done.png` ✅ |
| G10 | SEC-06 定向单测 | `./gradlew :test --tests ...SqlExportServiceTest` | 退出 0（含 `=` `+` `-` `@` 触发字符、引号包裹、TSV、portable 四组断言）✅ |

- **本轮结论**：真机走查 + 补测发现的功能缺陷 **0 项**（无需派子智能体修复）；仍无真机断言的 SEC 项按 §五 1 以单测 + gate CI 收口，不冒充已验。
