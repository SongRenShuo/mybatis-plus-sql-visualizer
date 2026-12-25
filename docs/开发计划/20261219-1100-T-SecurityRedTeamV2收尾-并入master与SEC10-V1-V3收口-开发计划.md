# T-SecurityRedTeamV2 收尾 — 并入 master 与 SEC-10/V-1/V-3 收口 开发计划

- 日期：2026-12-19 11:00（UTC+8）
- 任务源：用户 2026-12-19 10:59（UTC+8）「先把 master 并进它（解掉落后的 100 笔）→ 跑 gate CI → 处理/确认上面 3 项，不要往主分支合并；处理前先生成开发计划文件再派子智能体动手」
- 前序计划：`20261215-1035-T-SecurityRedTeamV2-外部红队方案核实与安全加固-开发计划.md`（SEC-01~11 已全部实现并落集成分支）
- 集成分支：`integration/T-SecurityRedTeamV2`，当前头 `cc20cedd9`（三端一致），相对 master **ahead 22 / behind 100**
- 状态：🟢 已实施 · master 已并入 + gate CI 绿（run `50441529572` success，16 job 全绿）；**已合 master `d46fa2c26`（2026-12-26）**
- 红线：**不合 master、不打 tag**；只在集成分支上并 master、推双端、跑 gate CI

---

## 一、背景与现状

- SEC-01~11 已实现（22 提交，含 merge）：环回 Agent 会话 token 握手（SEC-01）、McpSelectGuard 拒 MySQL 可执行注释（SEC-02）、HTML 报告 XSS 转义补全（SEC-03）、更新链 sha256 + 条目名安全 + manifest scheme 限制（SEC-04）、MCP 历史检索脱敏（SEC-05）、CSV/TSV 公式注入中和（SEC-06）、SafeBrowser scheme 白名单（SEC-07）、SecureXml 硬化（SEC-08）、11-06 自审线索复核台账（SEC-09）、premain agent jar CRC32（SEC-11）。
- 分支自 merge-base `f3cc411cf` 后落后 master 100 提交。两侧改动重叠 **8 个文件**，其中 **3 个 Kotlin 代码文件**预计真冲突：
  - `log/agent/AgentManager.kt`（SEC-01 token 握手 ↔ master 100 提交演进）
  - `log/agent/AgentSessionSupport.kt`（SEC-01 会话状态门 ↔ master）
  - `mcp/SqlVisualizerHistorySearchTool.kt`（SEC-05 脱敏 ↔ master）
  - 其余 5 个为文档/版本：`CHANGELOG.md`、`gradle.properties`、`docs/架构设计/01-项目架构总览.md`、`docs/开发计划/20261215-1035-...md`、`docs/索引/开发计划.md`（并集/取二者即可）。
- 3 项遗留（详见前序计划 §五）：
  - **SEC-10（P2）** 更新包 Ed25519 签名 — 需密钥对（生成/托管方式待用户定）。
  - **V-1** MySQL 8 实测 `EXPLAIN SELECT 1 /*!50000 ... */`、`EXPLAIN SELECT /*!50000 SLEEP(1) */ 1` 是否真执行（验证 SEC-02 前提与等级）。
  - **V-3** `update/update.json` 增 `sha256` 字段 — 按 AGENTS.md §7 只有用户本人能改。

---

## 二、工作分解

### W1 并 master（子智能体在集成工作树内执行）
- 工作树：`.worktrees/integration-sec-redteam-v2`，分支 `integration/T-SecurityRedTeamV2`。
- `git merge --no-ff master`，冲突一律**并集**解决：**保留本分支全部安全加固逻辑**，同时接收 master 的 100 提交演进，不得为消冲突丢弃任何 SEC-* 判定。
- 3 个 Kotlin 冲突逐文件核对：AgentManager/AgentSessionSupport 的 HELLO token 校验链 ↔ master accept/premain 改动；HistorySearchTool 脱敏输出 ↔ master。
- 合并后工作树干净、合并提交落分支（**不 push**，留给主控复核后推）。

### W2 本地门禁（合并态，子智能体执行）
- `./gradlew compileKotlin compileTestKotlin`
- `./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"`
- 分支含安全改动且可能有测试类调整 → 加跑 `./gradlew testFast`（全量快速桶）确认无回归；定向安全用例（AgentProtocolSyncTest / McpSelectGuard / SafeBrowser / SqlExport / HtmlReportFormatter 相关）全绿。

### W3 推集成分支 + gate CI（主控执行）
- push `integration/T-SecurityRedTeamV2` 到 Gitee(origin) + GitHub(github)，三端 hash 一致。
- 触发 `build-plugin.yml` workflow_dispatch mode=gate（branch=integration/T-SecurityRedTeamV2），盯到全绿。**不碰 master、不合 master**。

### I-1 SEC-10 Ed25519（待用户拍板密钥方案后实施）
- 建议：仓库内硬编码公钥；私钥不进仓，由用户在发布机/CI secret 托管；发布脚本对 zip 签名产出 `.sig`；安装前 `PluginUpdateRunner` 验签，与 SEC-04 sha256 并存。
- 待确认：密钥生成方（你生成 vs 我生成密钥对给你保管）、公钥落点、本轮做还是另立。

### I-2 V-1 MySQL 8 实测（子智能体执行）
- 起/连一个 MySQL 8，跑 `EXPLAIN SELECT 1 /*!50000 INTO OUTFILE '/tmp/mpsv_probe' */`、`EXPLAIN SELECT /*!50000 SLEEP(2) */ 1`，观察是否真执行（写文件/延迟）。
- 结论落盘：执行 → SEC-02 为真实拦截（保留）；不执行 → SEC-02 属纵深防御（仍然拒，等级说明降）。
- 环境不可得则如实标注「未验证-环境受限」。

### I-3 V-3 update.json sha256（用户本人）
- 由你决定写入方式（发布脚本自动 vs 人工）；本计划只提字段与校验需求，不代改 `update/update.json`。

---

## 三、验收判据
- W1：review 合并 diff 无遗漏 SEC-* 逻辑、工作树干净、合并提交落分支。
- W2：compile 绿 + GuardSelfTest 绿 + testFast 0 failed + 定向安全用例绿（列读数）。
- W3：gate CI run success 全 job 绿（附 run id）。
- I-2：V-1 有实测结论，或如实标注环境受限。
- 三端 hash 一致；**master 未动**。

## 四、明确不做
- 不合 master、不打 tag、不代改 `update/update.json`（V-3 由用户）。
- 不因合 master 丢任何 SEC-* 安全逻辑（冲突一律并集）。
- 不在主仓 checkout/切分支；全部在集成分支工作树内操作。

## 五、风险
- AgentManager/AgentSessionSupport 冲突若被"取一侧"极易静默丢弃 SEC-01 token 门 → 必须逐行核对，并补/保一条「未 HELLO 先 EVENT 被拒」断言仍生效。
- master 100 提交含 T-UpdateMarketplaceViaIde 等更新链改动，与 SEC-04 更新链加固语义可能交叉 → 合并后跑 UpdateZipGuard / 更新相关用例。

---

## 六、执行记录（2026-12-19）

### W1 并 master ✅
- `458d639e2`：首次 `--no-ff` 并入 master `59475199d`（190 files, +13619/−531）。冲突**并集**解决：
  - `AgentManager.kt` 7 处（SEC-01 token 握手 × T-LogLaunchIdentity launchIdentity）：保留 `newSessionToken/expectedToken/tokenMatches` + master 的 `launchIdentity`，`PremainChannel` 同时带 token 与 identity。
  - `AgentSessionSupport.kt` 2 处：`expectedToken`（fail-closed）+ `launchIdentity` 并存；`preHelloDropped` 握手前门禁（EVENT/CONFIG_ACK 在 HELLO 通过前一律丢并计数）保留。
  - `CHANGELOG.md` / `docs/索引/开发计划.md` / `gradle.properties`（version→`2026.12.19-beta.1`）并集。
- `9971b0ff1`：并入**最新** master `2f7423d8a`（含 T-UpdateDiagnosticsLayout 方案A），**无冲突**（settings 文件仅 master 改、CHANGELOG 仅本分支改，不交叠）。
- `afa3b73aa`：稳定 `AgentSessionAuthTest` 拒连用例（`assertFalse(alive)`→`awaitTrue{!alive}`，消除既有竞态、断言强度不变）。两次合并均未改 SEC-01 源码/用例（`git diff` 为空）。

### W2 本地门禁 ✅（环境受限项如实标注）
- `compileKotlin compileTestKotlin` → **BUILD SUCCESSFUL**（首次因 master 独有测试 `LaunchIdentitySessionBindingTest` 早于 SEC-01 缺 `expectedToken` 参数，补 `expectedToken="test-token"+initialHelloVerified=true` 后通过，未削弱安全断言）。
- 定向安全用例：GuardSelfTestCoverageMetaGuardTest 8 · AgentProtocolSyncTest 5 · McpSelectGuardTest 38 · SafeBrowserTest 7 · PortableSqlExportTest 12 · SqlExportServiceTest 20 · HtmlReportFormatterTest 14 = **104 例 0 失败**；二次并入后再跑含 agent 认证 **141 例 0 失败**。
- `testFast`：6129 例 / 5 失败 / 0 错误 / 8 跳过 —— 5 败**全部** `O147HistoryUpgradeTest`，根因 **C 盘 100% 满（剩 535M）** 写 129MiB 大夹具失败（该测试 KDoc 已记录此磁盘类假失败）；TEMP 指 F: 后单跑 26/0/0。**判定环境存量、非合并引入**。

### I-2 V-1（MySQL 8 可执行注释实测）✅ 有结论
- 环境：本机 MySQL `8.0.12`，`127.0.0.1:3306`（root，pymysql 直连）。
- 读数：`SELECT /*!50000 SLEEP(2) */`→**2.01s**（注释展开并执行）；`EXPLAIN SELECT /*!50000 SLEEP(2) */`→**0.001s**；`EXPLAIN SELECT 1 /*! , SLEEP(2) */`→**0.001s**；`EXPLAIN SELECT /*!50000 1,2,3 */`→不报错（证明注释在 EXPLAIN 下已展开）；`EXPLAIN SELECT 1 /*!50000 INTO OUTFILE ... */`→瞬间、无 1290 错、**不落盘**。
- **结论：EXPLAIN 会展开 `/*!...*/` 但不执行其内容**（SLEEP 不延时、OUTFILE 不写）；仅直接执行路径才真跑。⇒ SEC-02 在 EXPLAIN 包装链下是**纵深防御**、非实时执行威胁；仍保留「拒 `/*!`」为佳。

### I-1 SEC-10 / I-3 V-3 ✅ 已定（用户 2026-12-19 拍板）
- SEC-10（Ed25519 更新包签名）：**本轮不做，随下次发版另立**（SEC-04 的 sha256+条目名校验已在分支上）。
- V-3（`update/update.json` 的 sha256）：用户拍板「做校验机制、值发版时填」。**校验机制 SEC-04 已实现**（`PluginUpdateRunner.verifySha256`：Mismatch 拒装 / Missing 放行；`UpdateManifest.sha256` 可选字段；`PluginUpdateRunnerTest`/`UpdateManifestTest`；`dev-support/gitee-release.py` 发布时已算 zip sha256）；`update.json` 的**值**由用户发版时 `certutil -hashfile <zip> SHA256` 填（AGENTS §7 只有本人能改）。

### W3 gate CI ✅（run `50441529572` success）
- 推送双端 `integration/T-SecurityRedTeamV2` → `b08877b5c`（三端 hash 一致）。
- `build-plugin.yml` workflow_dispatch mode=gate（branch=integration/T-SecurityRedTeamV2）→ **run `50441529572` success**：build、test 1–5、test(fast)、agenttest、verifyplugin、verify×3(243/253/263)、marketplace×3 全绿，gate ✓（publish/registry 按 gate 模式 skip）。
