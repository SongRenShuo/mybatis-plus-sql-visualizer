# T-SecurityRedTeamV2 — 外部红队方案核实与安全加固开发计划

- 日期：2026-12-15 10:35（UTC+8）
- 任务源：用户提供的外部 md 文档《MyBatis-Plus SQL Visualizer — 攻击方案》v1.0（2026-12-15）
- 状态：✅ 已实施 · 已合入 master（2026-12-26 merge `d46fa2c26`；gate run `51830872543` 16 job 全绿；**未建 tag、未发版**）
- 核实基线：`master` @ `1219ba3f1`（工作区有既有未跟踪文件，与本计划无关）
- 核实方式：**仅源码只读核实**（读文件 + grep），未执行任何 PoC、未连真库、未启动 IDE/沙盒。

---

## 一、结论摘要

外部文档列了 A–I 九个攻击面、三条利用链。逐条对照当前代码后：

| 判定 | 项 | 说明 |
| --- | --- | --- |
| **成立（P0）** | A 环回 Agent 协议无认证 | 读循环对 `CMD_EVENT` 无任何 HELLO/token/对端校验；本机任意进程可直连监听端口注入事件 |
| **部分成立（P0）** | C MCP 守卫 `/*!50000 */` 绕过 | 独立写语句会被 JSqlParser 结构闸 fail-closed 拦住；但可执行注释**嵌在合法 SELECT 内**（如 `SELECT 1 /*!50000 INTO OUTFILE ... */`）可同时穿过结构闸与 `stripLiterals` 粗扫 |
| **成立（P0）** | D 更新链无签名/哈希 | 只校验 id/version/顶层布局；`update.json` 无 sha256；`UpdateZipGuard` 只管大小不管条目名 |
| **部分成立（P1）** | H 导出 XSS | SQL 与参数值已转义；`tableName` / `dialect` / 参数来源名 `$src` 未转义，且导出后自动用浏览器打开 |
| **部分成立（P1）** | G 明文凭据 | `mp-sql-visualizer.xml` **不存 DB 凭据**（只存默认数据源 id/name）；但 SQL 历史+参数以 Base64 明文落在 `.idea/sql-visualizer/sql-history/`，`enhancedCaptureDesensitize` 默认 false，`sqlv_history_search` 不应用脱敏 |
| **部分成立（P1）** | I 杂项 | CSV 公式注入成立；其余多为 11-06 自审已登记的既有线索（需复核状态），或文档推断不成立 |
| **不成立 / 已加固** | B Swing HTML 渲染 SQL | 当前 `src/main` 无 `JEditorPane` / `HTMLEditorKit`；列表走 `SqlLexer` + `SimpleColoredComponent`。历史 `pitfall-swing-html-list-renderer` 是性能问题且已根治 |
| **不成立** | E `.idea` 注入 `agentArgs` | `ProjectPluginSettings` 只有预览/方言/表名等字段，无 agentArgs/agent 路径；`-javaagent` 参数运行时由插件生成 |
| **不成立（残余低）** | F XML XXE | `SecureXml` 已设 XInclude=false、FEATURE_SECURE_PROCESSING=true、外部实体 feature=false、外部 DTD 走空实体解析器，并有 DOCTYPE 内部子集膨胀预扫 |
| **不成立** | H 的 Mermaid/Graphviz/postMessage | 代码库无 Mermaid / Graphviz / postMessage 相关实现 |

一句话：外部文档的**设计层判断方向对**（本机可信假设、黑名单守卫、更新链信任），但具体文件证据有相当一部分过时或错位；真正要修的是 A、C（可执行注释）、D，其次 H/G/I。

---

## 二、逐项核实（证据与读数）

### A. 环回 Agent 协议无认证 — **成立（高）**

- `AgentSessionSupport.kt:472-520`：读循环收到任意帧直接 `handleFrame`，`CMD_EVENT` 分支（`:505`）直接解析并进入消费链；**没有**「必须先收到带合法 token 的 HELLO」的会话状态门。
- `AgentManager.kt:821 / :963`：`ServerSocket(0, N, InetAddress.getLoopbackAddress())`，绑定 loopback 但不解决本机进程问题。
- `AgentManager.kt:1262-1274`：premain 通道 `readHelloPid` 只把首帧 HELLO 当 pid 来源；非 HELLO 返回 0 后**仍继续建会话**（注释「按 pid 未知继续」）。
- `attachAndOffer`（`AgentManager.kt:817-860`）：accept 后直接建会话，无握手校验。
- 缓解现状：`AgentSessionSupport.kt` 的入队闸门 `if (!listenActiveProvider())` 会在监听关闭时丢弃事件——**仅在增强捕获开启时有效**，不构成认证。
- 文档 A2「端口抢占」描述有误：IDE 是监听方、agent 是连接方，端口由 `ServerSocket(0)` 临时分配，攻击者无需抢占，直接连上监听口即可。
- 协议常量：`AgentProtocol.kt` 确为 `[4B len][1B cmd][JSON]`，`MAX_FRAME_LEN = 1MB`，命令 1–5，无 nonce/HMAC。

### B. Swing HTML 渲染 SQL — **不成立（代码已迁移）**

- `grep JEditorPane|HTMLEditorKit|text/html src/main/kotlin` → 0 命中。
- `SqlListFragmentRenderer.kt` 用 `SqlLexer` 分词 + `SimpleColoredComponent` 片段渲染（`pitfall-swing-html-list-renderer.md` 记录的根治方案已落地）。
- `LogEntryRendering.kt` 使用 `SimpleColoredComponent`，不拼 HTML。
- `SafeBrowser.kt:29-33` **确无 scheme 白名单**，但全部调用点（`FeedbackReporting` / `ErrorReportDialog` / `UpdateSection` / `SqlLogPanel` 帮助 / `CommunityDialog`）都是固定内部 URL，SQL 文本不可达。属低优先加固项。
- 残余 HTML 汇聚：见 H 的 `HtmlReportFormatter`；其余 `JBLabel("<html>...")` 汇聚（`ExplainPlanDialog` / `RollbackSqlDialog` / `SqlPreviewPanelParamPanel`）已转义。

### C. McpSelectGuard 绕过 — **部分成立（P0）**

- 判定序（`McpSelectGuard.kt:73-128`）：空 → 超长（200k）→ **JSqlParser 解析（失败 fail-closed）** → 单语句 → `Select` 结构 → 锁读/INTO → `stripLiterals` 后关键字粗扫。
- `stripLiterals`（`:133-176`）确实把 `/* ... */` 整体剥掉，**包括 MySQL 可执行注释 `/*!50000 ... */`**。
- 文档里的独立形态 `/*!50000 DELETE */ FROM users` 会**先死在结构闸**（JSqlParser 解析失败 → SQL_BLOCKED），这条具体 PoC 不成立。
- 但可执行注释嵌在合法 SELECT 内时：
  - 结构闸把 `/*!...*/` 当注释忽略，仍判为单条 `Select`；
  - 粗扫前 `stripLiterals` 又把它剥掉；
  - 结果 `SELECT 1 /*!50000 INTO OUTFILE '/tmp/x' */`、`SELECT /*!50000 SLEEP(10) */ 1` 一类可被放行，随后被 `EXPLAIN <sql>` 包装送进 MySQL 执行。**需本地 MySQL 实测确认（§五 验证项 V-1）**。
- `EXPLAIN ANALYZE`：`grep -i analyze` 在方言 EXPLAIN 渲染链无命中，文档该条**不成立**。
- `sqlv_explain` 会执行 SELECT 中的函数（如 `SELECT evil_function()`）：属 11-06 自审已登记线索 #3（`readOnlyHint=TRUE` 只是客户端提示），本轮不重复立项，并入复核项。
- `sqlv_history_search`：`HistorySearchService` / `SqlVisualizerHistorySearchTool` 中**无任何 mask/desensitize 调用**，SQL 预览原样返回；提示注入面成立（模型侧隔离无法在插件内彻底解决，但应做输出边界与脱敏）。同 11-06 #7。

### D. 本地/共享盘更新无签名 — **成立（P0）**

- `LocalPackageScanner.kt`：只走 `PluginPackageOwnership.verify`（id 逐字匹配 + 顶层唯一目录 `mybatis-plus-sql-visualizer` + since-build），无签名、无哈希。
- `UpdateZipGuard.kt`：只做条目数 / 单条目 64MB / 总 128MB 上限与头声明谎报检测；**不校验条目名**（`../`、绝对路径、反斜杠、盘符、Windows 保留名都不在守卫里），解压交给平台 `StartupActionScriptManager.UnzipCommand`（`PlatformPluginInstaller.kt:106-108`）。
- `update/update.json` 字段：`version` / `downloadUrl` / `changeNotes` / `publishDate` / `sinceBuild`，**无 sha256/签名**。
- `UpdateSource.manifestUrl()` 允许 `-Dmpvs.update.manifest.url` 覆盖，未限制 scheme（`http://` 可用，文档成立）；`previewManifestUrl` 同理。
- 同 11-06 #5/#6 已登记；本轮补「下载包无哈希校验」与「manifest 可降级 http」两条现状确认。

### E. `-javaagent` / premain 劫持 — **文档主路径不成立**

- `.idea/mp-sql-visualizer.xml`（`ProjectPluginSettings.kt`）字段仅 `useProjectSettings` / `dialect` / `dialectAuto` / `replaceParams` / `formatSql` / 逻辑删除 / 表前缀后缀 / 表名推断 / 忽略字段 / 列校准——**无 agentArgs、无 agent 路径、无更新目录**。
- `PremainInjection.kt:87` 的 `-javaagent:<jar>=<agentArgs>` 由插件在 `updateJavaParameters` 运行时拼出；`jarPath` 来自插件资源提取（`AgentManager.kt:1296` `extractPremainAgentJar`），落 `PathManager.getPluginTempPath()/mpsv-agent/mps-sql-agent-<crc32>.jar`，非项目目录。
- 残余：同用户低权限进程可替换临时目录里的 jar（同用户权限本来就能做更多）；建议复用前校验长度 + CRC（现状只校验长度 `target.length() == bytes.size`）——低优先。

### F. XML 解析 — **已加固，残余低**

- `SecureXml.kt:170-186`：`FEATURE_SECURE_PROCESSING=true`、`disallow-doctype-decl=false`（MyBatis DTD 需要，有守卫钉住）、`external-general-entities=false`、`external-parameter-entities=false`、`isXIncludeAware=false`、`ACCESS_EXTERNAL_DTD="all"` 但自定义 `entityResolver` 恒返回空流；另有 DOCTYPE 内部子集膨胀静态预扫。
- 残余：`ACCESS_EXTERNAL_SCHEMA` 未显式置空（当前无 schema 校验路径，属硬化补全）；DTD 离线映射已有测试覆盖。低优先。

### G. 明文凭据 — **部分成立**

- `DataSourceSettings.kt:19-31`：只持久化 `defaultDataSourceId` / `defaultDataSourceName`，**不存密码**；DB 密码由 IDE 自带凭据存储管理。
- SQL 历史与参数：`SqlLogAutoSaver.kt:500-540` 把 `params` 等编码写入 `-- pd:` 行（`SqlLogParamCodec`，Base64 不是加密），默认目录 `.idea/sql-visualizer/sql-history/`；`.gitignore` 已忽略 `.idea`，提交进 git 的风险降低，但本机明文仍在。
- `PluginSettings.kt:729`：`enhancedCaptureDesensitize` 默认 `false`；`enhancedCaptureEnabled` 默认 `true`。
- `sqlv_history_search` 不应用脱敏（见 C），同 11-06 #7。
- 文档「`mp-sql-visualizer.xml` 含凭据」**不成立**；「历史/参数明文落盘」成立。

### H. 导出 XSS — **部分成立（P1）**

- `HtmlReportFormatter.kt:71-73`：`tableName`、`dialect` 直接 `"<b>$it</b>"` 未转义；`:147` 参数来源 `$src` 未转义（参数值已 `escapeHtml`）；SQL 主体经 `SqlLexer` + `escapeHtml` 已安全。
- `ShareDialog.kt:242`：导出后 `BrowserUtil.open(file.toURI().toString())` 自动打开。
- `DiagnosticReportFormatter.kt` 全量转义；`MarkdownFormatter.kt` 表格单元格走 `escapeForMdTable`。
- Mermaid / Graphviz / postMessage：全仓 0 命中，不成立。

### I. 杂项

- **CSV 公式注入 — 成立（低）**：`SqlExportService.kt:39-42` 的 `csvField` 只做 RFC 4180 引号包裹，不中和 `=`/`+`/`-`/`@` 开头字段（`TSV` 共用同一 escape）。
- **ReDoS / 输入上限 / 递归深度**：11-06 自审 #17/#18/#20/#21/#24 已登记；本轮抽查 `SqlVisualizerReverseSqlTool` / `SqlVisualizerCheckSqlTool` 未见长度上限，`HistorySearchService` 正则有 `MAX_SCAN_ENTRIES` 但无单次匹配成本预算——列复核项，不重复确认。
- **设置导入**：`SettingsIO.exportToJson` 只含 23 个预览/方言字段，不含更新目录/agent 设置；文档「导入可注入更新目录/agentArgs」不成立。`dynamicTableNameRules` 正则导入属 11-06 #25。
- **路径穿越（导出文件名）**：本轮未发现文件名来自 SQL/表名，列复核项。
- **错误报告外带**：`FeedbackApi` 固定端点，11-06 审计记为已加固。

---

## 三、工作分解（lane 与验收）

> 约束：默认只做本地改动与定向测试，**不 push / 不 merge / 不 tag**；新增文件名含 `Guard` 或以 `SourceScanTest` 结尾的测试类，须在**同一提交**登记进 `GuardSelfTestCoverageMetaGuardTest.GUARD_CLASSES`（见 `docs/LESSONS.md` L172）。合流前最小门禁跑 `GuardSelfTestCoverageMetaGuardTest`；新增/改名测试类再加 `testFast`。

### SEC-01（P0）环回 Agent 会话认证

- 改法：`AgentProtocol.agentArgs` 增加每会话随机 `token`（SecureRandom，十六进制）；`SenderLoop` 发 HELLO 时回带 token；IDE 侧在创建会话前校验 HELLO.token，**未通过 HELLO 前丢弃 EVENT/CONFIG_ACK**；`AgentManager` 的 attach/premain 两条 accept 链共用同一校验。旧 agent 兼容策略需拍板（建议：同制品分发，版本恒同对，不做旧版兼容）。
- 落点：`AgentProtocol.kt`、`AgentManager.kt`、`AgentSessionSupport.kt`、`sub-projects/sql-visualizer-agent/.../SenderLoop.java`（+ `WsSenderLoop` 若共用）。
- 验收：新增纯逻辑测试覆盖「无 token / 错 token / 未 HELLO 先 EVENT 均拒绝，正确 token 后正常收事件」；跨侧常量守卫（`AgentProtocolSyncTest`）同步；不新增真机依赖。
- 备注：`HELLO` body 现为 `{"pid":<n>}` 严格形态解析，扩键时两侧同步改并更新 `AgentProtocolSyncTest`。

### SEC-02（P0）McpSelectGuard 可执行注释封堵

- 改法：在 `checkSingleSelect` 的解析前/粗扫前识别 MySQL 可执行注释 `/*!`（含 `/*+` 优化器 hint 需区分：hint 不执行语句，可放行但需记录）；对 `/*!` 直接拒绝，或将其内容按 SQL 文本参与关键字粗扫与结构判定（建议直接拒绝，fail closed）。
- 落点：`McpSelectGuard.kt`；`stripLiterals` 不再把 `/*!` 当普通块注释静默剥离。
- 验收：新增用例覆盖 `SELECT 1 /*!50000 INTO OUTFILE '/tmp/x' */`、`SELECT 1 /*!50000 SLEEP(5) */`、`/*!50000 DELETE */ FROM t`、`SELECT /*!50000 1 */` 等；**V-1 本地 MySQL 实测**确认拒绝/放行行为与预期一致。

### SEC-03（P0）HTML 报告转义补全

- 改法：`HtmlReportFormatter` 的 `tableName`、`dialect`、参数来源 `src` 全部走 `escapeHtml`；抽一个共享 HTML 转义工具（或复用现有 `escapeHtml`）替换重复实现。
- 验收：新增测试含 `<script>` / `<img onerror>` / `"` / `'` 注入到 tableName、dialect、source，断言输出无未转义标签；SQL 主体与参数值行为不变。

### SEC-04（P0）更新链完整性

- 改法：
  1. `update.json` 增 `sha256`（构建/发布脚本生成，`update/preview.update.json` 同步）；`PluginUpdateRunner` 下载后校验 sha256 不符即拒装。
  2. `UpdateZipGuard` 增加条目名校验：拒绝绝对路径、`..` 段、反斜杠、盘符、Windows 保留名/尾随点、以及解压后越出目标目录的归一化路径。
  3. `UpdateSource.manifestUrl()` 对非 `https://` 的覆盖值默认拒绝（或仅在显式开发开关下允许 `http://localhost`），文档同步。
- 验收：单测覆盖坏 hash、zip-slip 条目、`http://` 覆盖；正常包路径不回归。
- 备注：Ed25519 签名作为 SEC-11（P2）单独排期，先落 sha256 + 名字校验。

### SEC-05（P1）历史检索脱敏与不可信内容边界

- 改法：`sqlv_history_search` 输出前按 `enhancedCaptureDesensitize`（或新增 MCP 输出脱敏设置）走 `DisplayMasker`；SQL 预览包一层显式「不可信内容」边界标记，降低提示注入影响。
- 验收：脱敏开/关两态测试；`detail=false` 紧凑清单不回归。

### SEC-06（P1）CSV/TSV 公式注入中和

- 改法：`csvField`（及 TSV 共用 escape）对以 `=` `+` `-` `@` `\t` `\r` 开头的字段加前导 `'` 或前置空格（拍板选一种，建议 `'` 并写进导出说明）。
- 验收：新增用例覆盖公式开头与正常字段不回归。

### SEC-07（P1）SafeBrowser scheme 白名单

- 改法：`SafeBrowser.browse` 只放行 `http` / `https`（如需 `mailto` 再加），其它 scheme 记日志并拒绝。
- 验收：`SafeBrowserTest` 补 `file:` / `smb:` / `ms-msdt:` 被拒；现有固定 URL 调用点不回归。

### SEC-08（P1）SecureXml 硬化补全

- 改法：显式 `ACCESS_EXTERNAL_SCHEMA = ""`；补一条 XInclude 被禁的回归用例（若已有则复用）。
- 验收：现有 XML/DTD 测试全绿。

### SEC-09（P1）11-06 自审未闭环线索复核

- 范围：`docs/安全审计/2026-11-06/NEEDS-VALIDATION.md` 中 #3/#4/#5/#6/#7/#8/#11/#12/#17/#18/#20/#21/#22/#23/#24/#25 的当前状态逐条核对（源码是否已改、有无测试），产出「已修复 / 仍存在 / 不成立」三态台账，不直接改代码。
- 验收：复核表落盘到本计划附录或验收文档。

### SEC-10（P2）更新包 Ed25519 签名

- 改法：公钥硬编码，发布流程签名 zip，安装前验签；与 SEC-04 的 sha256 并存。

### SEC-11（P2）残余与文档

- premain agent jar 复用前校验 CRC（不只是长度）。
- README/设置页提示：SQL 历史与参数以可读形式落在 `.idea/sql-visualizer/sql-history/`，可开启脱敏。
- 导出路径与文件名来源复核（若存在来自表名的路径拼接则收口）。

---

## 四、排期建议

1. 第一批（P0）：SEC-01、SEC-02、SEC-03、SEC-04 —— 四条车道写集互斥（agent 协议 / mcp guard / share format / update），可并行。
2. 第二批（P1）：SEC-05、SEC-06、SEC-07、SEC-08 并行；SEC-09 单独只读复核车道。
3. 第三批（P2）：SEC-10、SEC-11。

---

## 五、待验证项（动手前先读）

- **V-1（SEC-02 前提）**：本地 MySQL 8 实测 `EXPLAIN SELECT 1 /*!50000 INTO OUTFILE ... */` 与 `EXPLAIN SELECT /*!50000 SLEEP(1) */ 1` 是否真实执行；若 EXPLAIN 包装下 MySQL 不展开可执行注释，则 SEC-02 降级为防御性加固（仍建议拒 `/*!`）。
- **V-2（SEC-01 兼容）**：确认 `sub-projects` agent 与主插件是否严格同版本分发（决定 token 是否需要对旧 agent 兼容）。
- **V-3（SEC-04 发布）**：`update/update.json` 只有用户本人能改（AGENTS.md 第 7 条），sha256 字段的写入流程需用户确认（发布脚本或人工）。

---

## 六、明确不做 / 已排除

- 不改 `update/update.json`（按 AGENTS.md 第 7 条，只有用户本人能改；本计划只提出字段需求）。
- 不为「Swing HTML 渲染 SQL」立项（当前代码不存在该路径）。
- 不为「Mermaid / Graphviz / postMessage」「`.idea` agentArgs 注入」立项（代码不存在该路径）。
- 不自动 push / merge / tag；所有改动先落本地车道与测试。

---

## 七、参考

- 外部文档：`~/.config/alma/gallery_cache/attachment-f7c5374af9006740.md`
- 既有自审：`docs/安全审计/2026-11-06/REPORT.md`、`NEEDS-VALIDATION.md`
- 关键源码：`AgentSessionSupport.kt:472-520`、`AgentManager.kt:817-860/1262-1274`、`McpSelectGuard.kt:73-176`、`UpdateZipGuard.kt`、`PluginPackageOwnership.kt`、`HtmlReportFormatter.kt:71-73/147`、`SqlExportService.kt:39-42`、`SqlLogAutoSaver.kt:500-540`、`SecureXml.kt:170-186`

---

## 八、实施记录（车道回填）

> 以下「实施记录」分段由各车道回填，合流时按「保留双方」重排。

### SEC-03 · HTML 报告转义补全（车道 `lane/sec03-html-escape`）

- 状态：✅ 实现 + 定向测试通过 + 反向验证通过，已本地提交（**未 push、未合流、未建 tag**）
- 改法（对应 §三 SEC-03）：
  1. 新增 `src/main/kotlin/cn/song/mybatisplus/visualizer/share/format/HtmlEscape.kt`（`internal object`，`&` `<` `>` `"` `'` 五字符全转）。原来两份报告各内联一份转义、语义还不一致（`HtmlReportFormatter` 转 `'`，`DiagnosticReportFormatter` 不转），现共用这一份。
  2. `HtmlReportFormatter`：`tableName`、`dialect`、参数来源列 `src` 三处插值改走 `HtmlEscape.escape`；私有 `escapeHtml` 删除。SQL 主体（`highlightSql`）与参数值列行为逐字不变。
  3. `DiagnosticReportFormatter`：私有 `escapeHtml` 删除、14 处调用改走 `HtmlEscape.escape`——由此补上 `'` → `&#39;`（HTML 文本节点里渲染仍是 `'`，视觉不变）。
- 测试：`HtmlReportFormatterTest` 新增 7 条 SEC-03 用例（`<script>` / `<img onerror>` 注入 `tableName`、`dialect`、参数来源；引号注入；参数值与 SQL 主体不回归；正常表名方言不误伤）；`DiagnosticReportFormatterTest` 新增 1 条钉住 `'` 转义与 `HtmlReportFormatter` 同口径。
- 读数：见下「读数与反向验证」。

---

### SEC-04 · 更新链完整性（车道 `lane/sec04-update-chain`）

- 状态：✅ 实现 + 定向测试通过，已本地提交（**未 push、未合流、未建 tag**）
- 改法（对应 §三 SEC-04）：
  1. **sha256 校验**：`UpdateManifest` 增可选字段 `sha256`（空白视为未声明，`parseManifest` 透传，解析层不校验格式）；`PluginUpdateRunner.verifySha256` 返回 `DigestCheck`（`Ok` / `Mismatch` / `Unavailable` / `Missing`，实算走流式读取、比对双端小写归一）。`downloadAndInstall` 在「zip 可打开」之后、`UpdateZipGuard` 之前比对：不一致或算不出摘要一律 `Failed` 拒装且**不触 install**，清单未声明则 WARN 跳过（旧清单与市场包兼容面）。
  2. **条目名安全**：`UpdateZipGuard.entryNameViolation` 独立判定内核——绝对路径（前导 `/`）、Windows 盘符、`..` 段（zip-slip）、反斜杠、控制符（`\n`/`\r`/`\u0000`）、Windows 保留设备名（逐段、含 `CON.txt` 形态、大小写不敏感）、尾随点/空格（逐段）。非目录条目并入原有三重上限的同一遍历，目录条目另跑一遍全量名单（`..` 段目录照样能在解压面作恶）。`PluginUpdateRunner` 的守卫调用点注释同步。
  3. **覆盖值 scheme 限制**：`UpdateSource.acceptedOverrideUrlFor` 判定内核（正式与预览覆盖属性共用）——`https://` 原样放行；非 https 默认拒绝（WARN + 回落默认源）；仅显式 `-Dmpvs.update.manifest.url.allowHttp=true` 且值以 `http://localhost` / `http://127.0.0.1` 开头时放行。`previewManifestUrl` 的专用覆盖走同一判定，判拒后按「未设专用覆盖」继续走正式清单同源改名路径。
  4. **配套**：README「内网更新源」（改 https 示例 + 本地回环逃生开关 + `sha256` 字段说明）、`docs/架构设计/01-项目架构总览.md` 的 `update` 行与更新链段落、CHANGELOG「Fixed」一条；新增 `dev-support/update-zip-sha256.py`（只打印摘要供**用户本人**粘贴进清单，**不改 `update/update.json`**，遵 AGENTS.md 第 7 条）；`.run/runIdeLocalManifest.run.xml`、`dev-support/run-ide-local-manifest.sh`、`buildSrc/src/main/kotlin/mpv-runide.gradle.kts`（两处 `jvmArgumentProviders`）补转发 `mpvs.update.manifest.url.allowHttp`——否则本地 http 清单会被 SEC-04 静默拒绝、沙盒走查退化成一直读官方源。
- 测试（新增用例）：
  - `UpdateZipGuardTest` +11（共 17）：zip-slip 文件/目录条目、绝对路径、盘符、反斜杠、保留名（裸名 + 带扩展名 + 子目录段）、尾随点空格（含子目录段）、近似名不误伤、`entryNameViolation` 内核直测。
  - `PluginUpdateRunnerTest` +6（共 29）：摘要一致放行 / 不一致拒装且不触 install / 缺失跳过 / 大写清单值容错 / 坏格式拒装 / `verifySha256` 内核四态。夹具 zip 条目时间固定 `time = 0`（否则跨 2 秒边界摘要漂移假红）。
  - `UpdateSourceTest` +7（共 14）：https 放行、http 默认拒、非 https scheme 全拒、逃生开关非回环仍拒、回环放行、开关值口径（仅 `true`，大小写容错）、预览专用覆盖同口径三态。
  - `UpdateManifestTest` +2（共 8）：`sha256` 透传 / 旧清单缺字段为 null / 空白视为未声明。
  - `UpdateFlowHeavyTest` 补 `allowHttp=true` 置位与清理（该用例全程打本地回环 http server）。
- 读数：5 类 **76 例 0 失败**（`UpdateZipGuardTest` 17 / `PluginUpdateRunnerTest` 29 / `UpdateSourceTest` 14 / `UpdateManifestTest` 8 / `GuardSelfTestCoverageMetaGuardTest` 8——合流前最小门禁；本车道**未新增** Guard 结尾测试类，故无需登记 `GUARD_CLASSES`）。
  - 整包回归 `update.*`：29 类 **341 例，340 绿 / 1 红**。唯一红为 `LocalUpdateDirTest.isInside_caseInsensitiveOnWindows`——**与本车道无关的存量缺陷**：该用例 Unix 分支的 `base`/`probe` 写的是同一大小写（`/base/dir` 与 `/base/dir/child`），`Path.startsWith` 恒 true，而断言期望 `isWindows=false`，故 Linux 上必红（`LocalUpdateDir.isInside` 与 `LocalUpdateDirTest` 本车道均未改，源自 `f0c7c30d5`）；未顺手改，留待归口。
  - 过程中真红一次：`previewOwnHttpOverrideIsRejectedByDefaultAndByEscapeWithoutLoopback` 断言期望写成「换文件名」，实际同源改名口径是按 `MANIFEST_PATH`（`update/update.json`）整段替换；已把换源基址改成含该路径的形态并订正期望（`…/plugins/update/preview.update.json`）。
- 待用户处理（V-3）：`update/update.json` 与 `update/preview.update.json` 的 `sha256` 字段只有用户本人能写——`python dev-support/update-zip-sha256.py --version <ver>` 打印 64 位小写 hex，粘进清单即可；清单不写该字段时行为与历史版本一致（WARN 跳过）。

---

## 九、集成分支实施总账（2026-12-15）

### 9.1 车道与提交

| 车道 | 分支 | 提交 | 覆盖 |
| --- | --- | --- | --- |
| SEC-01 | `lane/sec01-agent-auth` | `b85842049` | 环回 Agent 每会话 token 握手（HELLO `{pid,token}`；未认证前 EVENT/HEARTBEAT/CONFIG_ACK 全丢；token 错即拒连；attach/premain 两链同校验；agent 侧 SenderLoop/WsSenderLoop 回带） |
| SEC-02 | `lane/sec02-guard-comment` | `26bfc637a` | `checkSingleSelect` 预检拒 `/*!` 可执行注释；`/*+` hint 与普通注释照常放行 |
| SEC-03 | `lane/sec03-html-escape` | `770cd9455` | `HtmlEscape` 共享转义；`HtmlReportFormatter` 的 tableName/dialect/参数来源补转义；诊断报告补 `'` |
| SEC-04 | `lane/sec04-update-chain` | `eeb3dffb9` | 清单 `sha256` 校验（不符拒装/缺失 WARN）；zip 条目名安全（zip-slip/绝对路径/盘符/保留名/尾随点）；manifest 覆盖默认仅 https（回环需 `allowHttp=true`） |
| SEC-05~08 | `lane/sec05to08-misc` | `0704cc08a`/`f74f24392`/`073aaee80`/`c69bb64c0` | 历史检索脱敏+不可信内容提示；CSV/TSV 公式注入中和；`SafeBrowser` scheme 白名单；`SecureXml` 补 `ACCESS_EXTERNAL_SCHEMA` 置空 + XInclude 禁用回归 |
| 集成 | `integration/T-SecurityRedTeamV2` | 见 `git log` | 5 条车道 `--no-ff` 合入；CHANGELOG/计划文档冲突按「保留双方」解决 |

### 9.2 本地门禁读数（集成分支）

- `./gradlew compileKotlin compileTestKotlin`：BUILD SUCCESSFUL（9m32s）。
- `GuardSelfTestCoverageMetaGuardTest`：BUILD SUCCESSFUL（13s）。
- `./gradlew testFast`：**6033 例 / 7 红 / 8 skip**。7 红全部为**环境/存量类**，与本次改动无关：
  - `O147RealAgentAcceptanceTest` 4 例：要求本机已验证 JDK17 `java+javac`（`sqlvis.jdk17home`），本机未配置；该测试在 CI 分片由 `-PtestShardExcludeClasses` 排除（`docs/memory-archive/methodology/project-github-release-pipeline.md`）。
  - `O147HistoryUpgradeTest` 2 例：`replacementFileIsNotClaimed...`（Windows 权限语义）与 `classMethod`（子 JVM 校验，测试硬检查 `bin/java.exe`，Linux 必红——`docs/memory-archive/bug-fixes/reference-ci-linux-migration.md`）。
  - `LogPerfProbeSampleTest` 1 例：`measure` 单次开销阈值 1000ns，负载下实测 3144ns（微基准抖动）。
- 本车道新增测试全部在 testFast 内通过（`AgentProtocolAuthTest` / `AgentSessionAuthTest` / `McpSelectGuardTest` 新增例 / `HtmlReportFormatterTest` / `Update*Test` / `HistorySearchToolTest` / `SafeBrowserTest` / `SecureXmlTest`）。

### 9.3 未做 / 待拍板

- **SEC-09**（11-06 自审线索逐条复核台账）✅ 已实施（`1a37be522`，车道 `lane/sec09-audit`）：`docs/安全审计/2026-12-15/自审线索复核台账.md`，25 条三态复核——已修复 5 / 仍存在 18 / 需外部确认 1（#1 凭据轮换）/ 需实机验证 1（#11）。**18 条仍存在**：#3 #4 #5 #8 #10 #12 #13 #14 #15 #16 #17 #18 #19 #20 #21 #23 #24 #25——建议另立批次逐条处理（输入长度/正则成本/ReDoS 是其中一束）。#1 的凭据字面量在 `.agents/skills/db-env-provisioning/SKILL.md:160` 仍可见，需本人轮换并清理历史。
- **SEC-10**（更新包 Ed25519 签名）未实施：需要用户生成并托管密钥对（公钥硬编码进插件、私钥进发布流程），属发布流程决策，不在本轮自动推进。
- **SEC-11**（premain jar CRC 复用校验、历史落盘明文提示）✅ 已实施（`fbf7cffbc`/`0c831374a`/`c481d5b0b`，车道 `lane/sec11-tail`）：新增 `PremainJarIntegrity`，内存缓存与磁盘复用两条路径实算 CRC32；同长度篡改文件不再被复用（4 例纯逻辑 + `AgentManagerPremainTest` 17 例全绿）。README:142 补历史明文交叉引用。导出文件名来源复核**通过、无需改动**——全为固定模板/用户显式配置（`SqlExportService.kt:100-101`、`SqlLogPanelActions.kt:121-129`、`ShareDialog.kt:193-194/215-216`）。残余：CRC32 非密码学哈希、校验后到 JVM 启动前的替换窗口仍存在（同用户进程权限更大）。
- **V-1**（MySQL 实机验证 `/*!` 在 EXPLAIN 包装下的执行行为）✅ **已跑（2026-12-18，本机 MySQL 8.0.12）**：`EXPLAIN` 下 `/*!` 照样解析期展开；顶层/WHERE/DML 主体不执行，**但派生表物化会真执行（~1000ms）** ⇒「EXPLAIN 一定不执行」不成立，SEC-02 不降级、仍 fail-closed 拒 `/*!`。详见 `docs/验收文档/20261218-1020-T-SecurityRedTeamV2-V1-MySQL可执行注释EXPLAIN实测-验收文档.md` §九（注：`20261219-1100-…收尾…` §I-2 的「不执行」总结口径偏窄，以验收文档为准）。
- **V-2**（SEC-01 兼容：agent 与主插件是否严格同版本分发）✅ **已核实（2026-12-24）**：agent fat jar 内嵌于插件自身 `resources/agent/mps-sql-agent.jar`，attach/premain 两路径均从插件 classpath 取（`AGENT_RESOURCE`），磁盘残留复用前经 SEC-11 CRC32 复校 ⇒ 严格同版本分发，**无需为旧 agent 做 token 兼容**。唯一注意：升级前已在运行的应用进程持有旧 agent，需重启该应用才进增强捕获（fail-closed，预期行为）。
- **V-3**：`update/update.json` 的 `sha256` 字段需用户本人写入（AGENTS.md 第 7 条），脚本已备。
- **集中验收记录**：`docs/验收文档/20261224-1605-T-SecurityRedTeamV2-集成分支验收记录.md`（SEC-01~11 / SEC-10 / T-SAF-08·25 / V-1·V-2·V-3 逐项判据与读数；UI 真机未做、SEC-09 18 条遗留均如实标注）。

