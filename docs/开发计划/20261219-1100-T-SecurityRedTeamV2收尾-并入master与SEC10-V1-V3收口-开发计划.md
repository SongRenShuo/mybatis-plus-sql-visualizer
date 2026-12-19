# T-SecurityRedTeamV2 收尾 — 并入 master 与 SEC-10/V-1/V-3 收口 开发计划

- 日期：2026-12-19 11:00（UTC+8）
- 任务源：用户 2026-12-19 10:59（UTC+8）「先把 master 并进它（解掉落后的 100 笔）→ 跑 gate CI → 处理/确认上面 3 项，不要往主分支合并；处理前先生成开发计划文件再派子智能体动手」
- 前序计划：`20261215-1035-T-SecurityRedTeamV2-外部红队方案核实与安全加固-开发计划.md`（SEC-01~11 已全部实现并落集成分支）
- 集成分支：`integration/T-SecurityRedTeamV2`，当前头 `cc20cedd9`（三端一致），相对 master **ahead 22 / behind 100**
- 状态：🔵 已立项 · 执行中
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
