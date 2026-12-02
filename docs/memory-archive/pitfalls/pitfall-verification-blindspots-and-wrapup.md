---
name: pitfall-verification-blindspots-and-wrapup
description: 验证盲区与收口陷阱——「加了防护」≠防护有效（6
  字节诱饵绕过三道闸门）；判「有无用户受影响」看产物不看文档自述（CHANGELOG/update 清单两处与产物不符，实测 404）；收口脚本禁用 &&
  串联（合并失败后门禁静默未启动、被误读成「还在跑」）；合并本身也会重排分片触发顺序依赖
metadata:
  node_type: memory
  type: project
  originSessionId: sess_bd923173-5e98-4d8b-ac6b-b59251d2d90d
---

2026-09-19 超长多路并行批次（竞品第八轮十路 + T-StabilityTail + ACP 传输 + MCP 改名）的流程级教训，均已实测。

**一、「加了防护」不等于「防护有效」——四类绿灯看不出的问题**

1. `xml/SecureXml.kt` 三道膨胀闸门（实体声明数/路径深度/展开字符数）被一个 **6 字节诱饵实体**整体绕过：`<!ENTITY decoy "]>">` 置于子集首行 → `indexOf("]>")` 不识别引号/注释 → 切出的子集让声明正则 0 命中直接早退。**实测同一载荷不加诱饵被正确拒绝、加诱饵后展开 4000 万字符**。修复时又自查出 6 条同类（含 `] >` 中间带空白、非 ASCII 实体名，以及两条**方向相反的误报**）。
2. 30 处 `catch (Throwable)` 块首新加的 fatal 透传里，**2 处被同函数外层 `runCatching` 立刻接住**（fatal 被转成一条 INFO 日志，而新增注释正声称「不得被吞成日志」）。**`runCatching` 单独包住无效**——它仍会发起那次注定失败的创建。
3. 审计行 120 字符 clip 施加在整串 `args=<摘要> error=<文本>` 上 → 长 SQL（≥113 字符）时**错误文本完全消失**，而改造前它独占那 120 字符。改法是两段分预算（把 error 段前置只是把饥饿方向翻个个儿）。
4. 接线守卫写成**整文件子串检查**（`contains("target.maxRows")`，该串在别处本就出现）→ 回退调用仍绿；改成精确串后还须做「临时回退 → 必红」对照才算数。

**二、判断「有没有用户受影响」要看产物，不看文档自述**（本条是主智能体自己犯的错）

要把 MCP 工具前缀 `mpsv_` 改成 `sqlv_` 时，用户判断「MCP 从未发布过、不需要迁移」。我先查 `CHANGELOG.md` **已发布段**（`[2026.9.18]` 有 7 行 `mpsv_`）与 `update/preview.update.json`（指向 2026.9.18 的 zip），据此**推翻用户口径**；用户坚持后查 **Gitee 公开 API + 本地 tag 树**，结论相反：**21 个发行版里没有 `2026.9.18` 正式版**（只有 beta.1~4），且 `2026.9.14`/`2026.9.18-beta.1`/`beta.4` 三个 tag 的树里 `mcp/` 文件数 **0**、`mcp-optional.xml` **不存在**（发行 tag 从**旁支**切出，MCP 只在主线）。
- **判据**：「有没有用户受影响」看**产物**（tag 树、发行物内容、二进制、实测请求），**不看文档里写了什么**。
- 同批查出**两处自述性记录与产物不符**：①`CHANGELOG` 已发布段描述了不含 MCP 的版本（条目由 dev 合并并入已发布段）；②`update/preview.update.json` 的 `downloadUrl` 指向**从未创建**的发行版——**实测 HEAD/GET 均 404**。两处已按「登记、不改」留档（落点：`docs/变更记录.md` 交付行、命名计划 §九、经验总结、验收文档 §七）。

**三、收口脚本禁用 `&&` 串联**

本轮收口写成 `merge A && merge B && … && gate`，第二个合并失败后 **`&&` 链中断 → 门禁与插件构建校验根本没启动、日志为空**，被误读成「还在跑」（用户问「跑了 12 分钟还没结果」才发现，白等半小时）。→ **多步收口用分号串联或显式检查每步退出码；失败必须响亮**，不能让「失败」伪装成「进行中」。同批另一坑：多步命令的首个失败会让后续步骤**静默跳过**，而 `grep` 窗口太窄也会让「已出的结论行」看不见（先看 `BUILD`/`EXIT` 再聚合 XML）。

**四、合并本身也会重排分片、触发顺序依赖**

两路各自单独跑 `testShards` 都绿（5372/0/0/6 与 5383/0/0/6），**合到一起后分片组成又变一次** → 8 例 `AlreadyDisposedException`（报文含泄漏修复那路加的诊断前缀 `[T-ST-02] … trigger=setUp.capture`）与平台 `MultiHostInjector` EP 注册表断言转储。两步证伪（隔离复跑绿 → 全量复跑 5383/0/0/6 绿）判定环境假失败。**触发源是「合并」而非「新增用例」**，与既有「新增测试类即重排分片」是同一规律。注意复跑后分片类数会变（165→158），故「同组成重跑」往往做不到，结论只能写成**推断**而非同组成对照实证。

**五、守卫/验证的两条硬纪律（20260920 增补：这两条已固化进工作流资产）**

20260920 把本批教训固化到两处：①项目盘点 `docs/开发计划/20260916-1730-…-全景盘点.md` 文末「批次收口清单」由七步补到十一条（新增禁 `&&` 串联 / 证据层级看产物 / 插件构建校验只跑一次 / 派活三条硬约束 + 接手掉线代理的检查动作，见 [[project-doc-conventions]]）；②用户全局 `~/.zcode/AGENTS.md`（52→64 行，克制增补）：`## 多智能体并行开发铁律` 追加三条（达标即提交含接手检查、回填写工作树副本、共享 Kotlin daemon 对策），新增 `## 验证与收口纪律` 六条（反向验证含空绿判据、禁 `&&` 串联、证据层级看产物、构建校验只跑一次、验证覆盖要均、计划加「待验证前提」）。**全局工作流脚本 `dev-flow` 的同类缺口见 [[reference-dev-flow-workflow]]**：2026-09-21/22 已补到 1372 行（新增「收口统一跑一次构建校验」阶段、实施员提示词写明「不要跑全量」），2026-09-22 用户口径升级为**测试三档分层**后又做了三处增量（见该文件与本篇第十一节）。

**十一、测试三档分层与收口时序（2026-09-22 用户口径）**

用户明确：**子智能体只跑定向测试**，不跑全量、不跑构建校验；**全部子智能体完成后单派一个只读收口代理跑一次权威全量**，主控在同一时间段写文档收尾（验收文档/变更记录/计划回填/CHANGELOG）；**构建校验只在大改动或发版前跑**。三档定义与「大改动」判据见 [[project-test-conventions]]「验证范围定例」，原始口径见全局 [[feedback-agent-test-tiering]]。

- **禁 sleep 等待**（用户点名的浪费点）：子代理拿不到 gradle 锁、或撞上并行会话的共享缓存/沙盒冲突时，睡几百秒既解决不了问题，又白占并发槽位——处置是记录证据交回收口阶段统一复跑。主控派完收口代理也不空等，并行车道固定为写文档。
- **收口读数的时效性**（与第十节第 2 条同源）：收口代理必须**只读**（write_set 为空）；主控并行写文档期间**不得碰 `src/main`**（含「回填时顺手改码」）——只要动了生产代码，那道绿立刻过期，必须复跑；复核判出的 blocker 若修复落在 `src/main` 同样触发复跑。
- **子代理报告口径**：只报定向测试的命令与计数行；出现「全量绿」即视为越界（它没跑过），按「自述未经核实」处理。


- 守卫改动必须用**真实站点**做「删掉修复行 → 必红」反向验证（本批守卫类已三次绿灯下失效，详见 [[pitfall-guard-covers-audited-targets]]）。
- 写验分离要**覆盖每一路**：本批被独立复核的每一路都抓出真问题（累计 13 处绿灯看不出），而**未复核的两路**（ACP 传输、MCP 改名）正是风险敞口——两份计划 grep「独立复核」0 命中，§八/§九 全为实施方自填，不构成写验分离。

**六、`@ApiStatus.Internal` 类型的漂移没有自动化门禁**（新发现的护栏盲区）

计划原写「版本升级由 `verifyPlugin` 暴露」——实施方实测**不成立**：verifier 对 optional 依赖走「不可用」分支、**完全不做类型解析**（`ml.llm optional: Unavailable`），而三目标平台都没有 AI Assistant → 引入的 `@ApiStatus.Internal` 类型漂移时**没有任何门禁会红**（`verifyGate` 三目标仍全 Compatible，只各记「1 usage of internal API」，且该计数实为**泄漏修复**那处调 `ProjectEx.getEarlyDisposable()`，不是 ACP 的类型）。替代措施=**桩文件头逐条登记取证方法与出处**。
**20260920 第九轮补三条护栏实现纪律**：①护栏断言目标**必须是外部制品目录**（gradle transforms / 装机插件目录），**严禁用本项目提供的桩类**——桩刻意与真类偏离（不 `sealed`）且永远「通过」，是经典假绿；②护栏口径写「**本机全部存在的制品**」而非列举版本号（**243/253 平台根本没有 AI Assistant**，`AcpTransportIsolationTest.kt:9-12` 已断言 243 沙盒 ml-llm 缺席；本机实测只有 262 家族两个 build）；③反射加载可行性须先实测（ml-llm 类 major 69 只有 262 发行版 JBR(25) 能载，且该 JBR **只有 `java.exe` 无 `javap`/`jshell`**）。既有护栏范式两条：`McpDbSignatureCrossVersionTest`（外部进程跑纯 Java checker + 自动发现发行版 + `assumeTrue` 跳过）与 `PlatformSignatureCrossVersionTest`。

**七、「Gitee 已发」跨轮次失实：把「发行提交」当成了「发行动作」（20260920 第九轮独立复核坐实）**

第七~九轮报告与盘点长期记「v2026.9.18 正式版 **Gitee 已发**，只是 Marketplace 没上传」。20260920 三路独立复核（本会话 + 并行会话第二轮全景审计报告 `20260920-0650`，两处结论吻合）实测：**本地 tag 无、远端 `git ls-remote --tags` 无（最新 `2026.9.18-beta.4`）、Gitee releases API 21 个发行版无**——正式版**三处都没发布过**。`1420673` 只是一个**发行提交**（版本号+CHANGELOG+发行说明+preview JSON 四件套），被历轮误读成「已发行」。

- **判据升级**：「已发行」必须**三处齐备**才算——`git tag`（本地+远端）、Gitee releases API 有对应发行版、Marketplace updates 端点有该版本；**只有发行提交 ≠ 已发行**。
- **衍生后果（比断供更深一层）**：`2026.9.18` 从未存在 → `[2026.9.18]` 是**幽灵版本块**（描述的是一个不存在的版本，内容全来自 master）→ 整改形态从「逐条归属、5 行搬 5 行留」**简化为「整段并入即将发行的新版本 + 轻量核对能力仍在 master」**。判断「整改动作该多精细」之前，先确认**那个版本到底存不存在**。
- 与第二节同源：**看产物，不看文档自述**——本次是「看 git/API 产物，不看报告与盘点里的自述」。同一份失实口径在多个文档里互相引用会形成「三处一致」的假象，只有回到产物才拆得开。

**八、代码注释/KDoc 里的机制归因同样是「自述」，也会失实**（20260921 快捷键排查实测）

`SqlTemplateShortcutConflictCheck` 的 KDoc 写「改绑失败＝当前 scheme 不可写等环境差异」，而读平台源码（`KeymapImpl.addShortcut` 无 `canModify` 守卫、不抛异常）与逐版本扫键位表（备选键 `Ctrl+Alt+Shift+C/T` 两个平台都被 Copy Reference / Refactor This 占用）后，真实原因完全不同。**报错文案的归因与代码注释的归因都要当「未经核实的断言」对待**——两者都会把用户引向无效的补救动作（照提示去 Keymap 手调，仍撞同一占用者）。判据仍是回到产物：读平台源码 + 扫平台制品（[[reference-platform-artifact-keymap-lookup]]），详见 [[pitfall-keymap-conflicts-never-resolve]]。

**九、判据本身没写错、但「量没接线」——同一条链上两套实现分叉**（20260921 第十轮锚点核实实测两例）

同一份功能里常并存**新旧两套实现**，新版正确、旧版朴素，而**旧版才是生产在跑的那条**——只看「有没有正确实现」会得出错误结论：

1. **占位符拼接**：日志还原链**已是串感知**（`log/LogSqlRestorer.kt` 的 `placeholderPositions` 正确跳过引号/注释内的 `?`），而**面板回填**与**复制可执行 SQL**两条链仍是**逐字符朴素替换**（会替换引号/注释内的 `?`）。→ 结论不是「缺实现」，而是「**现成实现没被复用**」——落点从「新造闸门」降级为「上提复用」，成本差一个量级。
2. **错误定位按钮**：`SqlResultPanel` 的 KDoc 写「`locate == null` 时按钮不出现」，而**唯一调用方恒传非 null lambda**，锚点解析发生在点击时、失败静默 `return` → **按钮可见但点了没反应**。**同仓日志面板早就做对了**（`SqlLogPanel` 里 `isEnabledAndVisible = resolved != null`，先解析后显隐）。→ 「KDoc 描述了正确行为」≠「实现是那样」。
3. **同族第三条**：`sqlMaxLength` 越界钳制**已实现、有单测，但四处生产投递点全都不传该参数** → 钳制分支**只在测试里生效**。

- **判据**：问「这个功能对吗」时，要沿**生产调用链**走到实际执行的那一行；**「有实现 + 有测试 + 测试绿」三件齐备仍可能是死代码**。查法＝grep 该函数/参数的**生产调用点**，确认参数真的传了、分支真的可达。
- **反向利用**：同仓存在做对的先例时，修法成本通常极低（照抄既有形态即可）——**先搜仓内有没有已经把这件事做对的兄弟实现**，再决定是「新造」还是「复用」。

**十、本轮（T-Round10，9 份计划 4 波）新增的三条流程级教训**

1. **门禁读数会被「并行会话的同名实现」稀释——合并前先查 master 有没有人做过同一件事。** 本批从同一批计划文档实现了 O-48/O-49，合并 master 时发现**并行会话已独立完成同一批计划的这两个真缺陷**（`95a4ebd`）并已合入 + 过门禁 → 按「同一能力不留两份实现」把该链 **12 个文件整体让位**、只保留本分支独有的七项。**教训：开工前 `git log master --oneline` 查有没有人已经在做同一批计划；合并时对「同源计划 → 重复实现」要有明确裁决原则**（取已合入侧 / 保留独有侧 / 手工 union 双改文件）。
2. **大改动后门禁必须复跑。** 本批在门禁绿之后又落了 `major⑭` 的生产代码改动（PSI 批量链 `autoGenerated` 接线）→ **原读数立刻失效**，重跑得 `testShards` 5838/0（+1 新用例）、`verifyGate` 三目标 Compatible。**判据：只要在门禁之后动了 `src/main`，那道绿就是过期读数**，必须在文档里把「读数覆盖到哪个提交」写清（本批后续只改文档的提交不影响读数，已显式说明）。
3. **首跑成片 `NoSuchMethodError` 是签名级陈旧产物，不是回归。** 本批合并态首跑 **790 例**红，签名统一为 `NoSuchMethodError: ProjectPluginSettings$State.<init>(…)` / `ColumnInfo.<init>(…)`——master 的并行批次改了这两个构造器而测试类未重编译；**清项目本地 `build/classes` + `build/kotlin` 后复跑即全绿**。属既有形态的新实例（[[pitfall-regression-false-failure-flakes]]），**清的是项目本地产物、不碰共享 transform 缓存**。

相关：[[pitfall-guard-covers-audited-targets]]、[[pitfall-scan-guard-mask-and-sample-power]]、[[pitfall-regression-false-failure-flakes]]、[[project-doc-conventions]]（批次收口清单与验收文档撰写纪律）、[[pitfall-parallel-session-batch-staging]]、[[project-release-workflow]]（发行状态与版本号规范）、[[pitfall-fake-green-test-assertions]]（本轮抓出的四种假绿断言形态）、[[pitfall-master-held-by-other-worktree]]（合回 master 的阻塞与正解）。经验总结全文见仓内 `docs/经验总结/20260919-2345-多路并行开发中的验证盲区与收口陷阱-经验总结.md`。

**十二、verifyGate 的 `-offline + -ignored-problems` 组合系统性遮住 Marketplace 判定的问题**（20260923 上传 Marketplace 实测坐实，两类绿灯叠加的典型）

用户上传 Marketplace 后发现 7 个目标里 6 个报 compatibility problems（只有 262 Compatible），而本仓 `verifyGate` 长期报「三目标 Compatible」。**根因是两道屏叠加，恰好把这类问题全遮住**：

1. `-offline` 让 verifier **不解析可选依赖** → 我们引用可选插件 API 的类**根本不进入校验**（243 离线跑 0 problem，在线跑同包同一 zip 出 5 problem）；
2. `-ignored-problems` 清单（`dev-support/verifier-ignored-problems.txt`，3 条规则）把 `com.intellij.mcpserver.*` / `io.modelcontextprotocol.*` / `SpillingKt` 未解析类**豁免出判定**——它们恰是 Marketplace 报的全部内容。

**复现口径（与 Marketplace 逐版对齐，实测）**：verifier-cli 直驱去掉 `-offline`、不带 `-ignored-problems`，加代理 `-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7890`（在线会下载 677MB 可选依赖）→ 243=5 problems、253=9、262=Compatible(7 internal)，与 Marketplace 页面数字**逐一相同**。问题清单落在各目标目录的 `compatibility-problems.txt`。

**问题族（都指向「按最新 API 形态写的可选依赖接线」）**：
- `com.intellij.mcpserver` 9 类 + `io.modelcontextprotocol…Implementation`：243 上 Marketplace 存在**旧形态** `com.intellij.mcpServer`(1.0.30)，optional depends 满足 → 片段加载 → 十个 toolset 引用不存在的 API（**运行期真风险**：装了旧 mcpServer 的 243 用户可能 NoClassDefFoundError）。
- `SqlVisualizerToolGateFilterProvider` → `McpToolFilterProvider`/`McpToolInvocationMode`：**262-only EP**，253/261 无 → 4 条（运行期安全，注册链是 `Class.forName` 探测式，253 上该类永不加载；**verifier 看不穿反射**故仍报）。
- `AcpIdeaMcpTransportProviderImpl` → `com.intellij.platform.acp.AcpAgentId` + `com.intellij.ml.llm.agents.acp.*`(3 类)：老版 ml-llm 无 ACP API → 243/253/261 各数条。
- `kotlin.coroutines.jvm.internal.SpillingKt`：新 Kotlin 编译的 suspend 函数 spill 产物；**243 平台无此类**（实测扫 `lib/*.jar`+`plugins/*/lib/*.jar`，253/262 的 `util-8.jar` 有）→ 243 专属。

**教训**：**豁免清单一旦覆盖「整族未解析类」，就等于把该族的真实兼容性判据整段摘除**；`-offline` 又把可选依赖面整体跳过——两者叠加时门禁绿与 Marketplace 红可以长期共存。整改方向：①发布前必须补一次「在线 + 无豁免」的 Marketplace 同口径校验（本会话核实成本约 5 分钟，缓存热后更快）；②豁免清单只应放行**逐条查明运行期永不可达**的项，禁按包前缀成族豁免。

**十三、converter/单元级测试喂手工模型，看不见「生产入口」与「模型构造」两处断链（20261005 用户问「为什么这次没被单元测试发现」归因实测）**

T-HqlUpdateEntityMap 报障（HQL UPDATE 无 FROM → 实体名提取不到 → TableInfo=null 全链透传）此前 18 个 UPDATE 单测全绿却零发现，三层原因叠加，均带普适性：

1. **测试金字塔在「生产入口」层空洞**：converter 级测试（`JpaUpdateConverterTest` 全部 `convert(hql, 手工TableInfo)`）的输入已是好的，断点在上游 locator→resolveHqlTable 链——**手工喂模型的单测结构性测不出「模型怎么来的」这类断链**；`locator→resolveHqlTable→convert` 生产链之间没有任何集成断言。
2. **locator 层测试只钉了 happy 形态**：实体名三级 fallback 只有 SELECT/FROM 用例走过，UPDATE 无 FROM 形态从功能落地起就没被任何用例走过——不是「测了没过」是「根本没测」。
3. **demo 语料自动化断言只到「识别」不到「产物」**：`DemoRecognitionTest` 断言 gutter 识别、不逐字断言预览 SQL 文本；真机走查清单也没把 UPDATE 族产物核对进去。

**纵容因素（比缺测试更深一层）**：全链路「静默优雅降级」设计（实体解析不到→fallback TableInfo→表名/属性映射静默跳过）产出**看起来像那么回事**的结果（参数替换了、结构完整），全程零诊断零警告——肉眼走查不逐字对就发现不了。测试都断言「预期输出是什么」，没有一条断言「降级不允许发生」。

**修法（已随本任务补齐，可复用）**：①共享提取器独立单测 10 条（含负例）；②locator 层报障形态钉死用例；③**报障形态端到端管道断言**（locator 提取→映射→渲染产物逐字）——第三条是本次缺的那一类，以后链上任一环再断定向即红。判定新功能该补哪层测试时问一句：**这条链上「模型/输入是怎么来的」有没有任何用例在盯？**

- 同族实例（同轮新发现）：JPA DELETE BlockAttack 警示恒误报（HqlConverter/JpqlConverter 构造 DeleteStatement 时 conditions 写死空列表，警示判定看模型不看文本）——同为「converter 测试喂手工模型」结构性盲区，converter 层用例全绿照不亮模型构造层的写死行为。
- **同族第三例（20261014 O-136，形态＝桩对象与生产对象形状不同）**：`expandGroupRunners` 的 20 条纯逻辑单测全绿，回归照样漏出——单测喂的桩组对象恒有子项，生产链上平台「All」组在数据源 introspect 完成前**子项为空**，空展开把 Runner 列表剔成 0、控制台执行链当场终结（`testDbConsole` 集成才抓到：`[M36] runners=1 expanded to 0`）。**判据扩展**：不只问「模型怎么来的」，还要问「被测函数拿到的对象，在生产里会不会以**空/半就绪**形态出现」——纯函数单测必须把边界形态（空集合/空子项/未初始化）当一等用例，否则等于用桩的形状给生产行为签字。**归因方法**：master 树跑同一集成用例作对照（通过→本轮回归坐实），比翻代码猜快得多。

**十四、后台长命令 `| tail` 吃掉退出码——通知报 exit 0 实际 BUILD FAILED（20261005 本会话再踩）**
`./gradlew testFast 2>&1 | tail -15` 用 run_in_background 启动，完成通知报 exit 0，实际 tail 的退出码、gradle 是 BUILD FAILED（testFast 有既有红）——AGENTS.md「禁拿管道末命令退出码当工具退出码」的活实例。**判据**：后台长命令一律 `> 文件 2>&1; echo "EXIT=$?"`，判定读文件尾部+EXIT 行，不信任管道尾巴与通知退出码。

**十四之补（20261008 合并分支首跑定向测试实录）——`| tail -N` 还会把失败证据一起吞掉，且「通知 exit 0」会被当成绿：** `./gradlew test --tests … 2>&1 | tail -60` 后台跑，完成通知报 **exit code 0**，读日志尾部才看到 `e: … Unresolved reference 'NOTIFICATION_GROUP_ID'` + `BUILD FAILED in 1m 35s`。两处损失叠加：①**退出码是 tail 的**（同一坑第三次复现）；②`tail` 只留尾部，失败前的编译错误行要靠尾部恰好包含才看得见——本轮侥幸在内，**若失败点在更早处就完全不可见**。**改法**：定向测试一律**不接管道**（后台跑直接读输出文件），要截断就 `> 文件 2>&1` 之后另起一次 `tail` 读文件；凡"通过"判定必须回到 `BUILD SUCCESSFUL` / `BUILD FAILED` 字样本身，不看通知的 exit 码。

**十四之三补（20261010 T-MergeMasterToDev2 合并收口实录）——「编译门连过两次」也是管道假绿，且当时**没有任何信号**提示：** 合并 master→dev 后跑了两次 `./gradlew classes testClasses … 2>&1 | tail` 都「exit 0 / 无 error」，直到后面跑定向测试触发 `compileKotlin` 才炸出 3 处真编译错误。**注意这次没有「通知报 exit 0 但日志有 FAILED」的线索**——`tail` 让输出里连 `BUILD FAILED` 都没留下，纯粹是「两次假绿」。**判据强化**：编译门/测试/任何 gradle 命令**一次都不要接管道**，统一 `> 文件 2>&1; echo "GRADLE_EXIT=$?"`，判定读 `GRADLE_EXIT` + 文件里的 `BUILD SUCCESSFUL|FAILED` 字样；只看「有没有 e: 行」「有没有 error 字样」都不算数（`tail -N` 裁掉的恰是这些）。**该坑自 20261005 起已在册三次（本条 + 十四 + 十四之补），跑 gradle 时把「不接管道」当肌肉记忆。**

**十四之七补（20261128 第十二期性能复盘，第四次以同一形态复现）**：`./gradlew test --tests '…' 2>&1 | tail -12` 后台跑，日志文件只剩 **407 字节**（全是告警尾），`BUILD FAILED` 的成因、`tests completed` 行、失败用例名**全部被 tail 裁掉**——同一批里还有一条更隐蔽的连锁：失败轮的 `build/test-results/*.xml` 未刷新，我读 XML 得出「全绿」，把 `BUILD FAILED` 与「3 例全绿」并存的矛盾读成了「大概是瞬态」。**结论只写「未能定位，不猜」**（不编成因），但要给下一个人留判据：**失败轮的 XML 不可当读数**（比对 mtime 与本轮启动时刻），且 `> /tmp/xxx.log 2>&1; echo "exit=$?"` 是唯一可靠形态——本轮我是被 `| tail` 害的第四次，另有一次是 Bash 里 echo 的**反引号被命令替换吃掉**导致 gradle 根本没启动（测试"跑完"实为零执行）。

**十四之四补（20261029 发版门禁实录，形态：`--console=plain 2>&1 | tail -120` 后台跑 releaseGate）**：完成通知报 `exit code 0`，
读日志尾部才发现 `BUILD FAILED in 21m 2s`（`:sql-visualizer-agent:test` 一例红）。**额外一层损失**：`| tail` 只留尾部，
`testShards`/`verifyGate` 的汇总行与 `releaseGate END` 锚点全被截掉，只能靠自算 XML 补读数。**又一坑（同一轮）**：构建在
agent 测试处失败 ⇒ 排在最后的 `e2eFakeIde` **根本没跑**，差一点在发行说明里写上「e2e 26/0」——**引用任何环节读数前先看该环节
产物目录的 mtime**（`dev-support/e2e-fake-ide/` 无新文件 = 没跑），未跑的环节只能写「待最终轮」，不得沿用上一轮数字。
定式不变：`> 文件 2>&1; echo "GRADLE_EXIT=$?"`，判定读文件里的 `BUILD SUCCESSFUL|FAILED`。

**十四之再补（20261008）——XML 产物才是「有没有真跑」的权威读数，命令行回显不是：** 定向测试的绿灯要按 `build/test-results/test/TEST-*.xml` 逐类统计（`tests/failures/errors/skipped` 四字段）而不是看命令回显——本轮由此确认「6 类 133/0/0/0」且**逐条核对了类名**（`PluginXmlStructureGuardTest 22` / `HistorySqlLogPanelNavigationTest 16` / `SqlLogPanelLayoutTest 13` / `WrapperLocatorTest 31` / `ConsumerMethodsCoverageTest 33` / `PaginationSimTest 18`）。同一次聚合还能顺带做**合并态判别**：读 `testcase/@name` 看两侧各自新增的用例**是否都在场**（dev-bak 的 `testO90同模板聚焦_计数聚合与聚焦过滤恢复` 与 master 的 `test自定义保存目录_历史页读取该目录`/`test保存目录变更判据_改过才重扫` 三例同批出现＝「保留双方用例」的合并裁决被证实）。**排查顺序定例：先看 XML 有没有产物 → 再数四字段 → 再抽类名**；无产物（如 `--tests` 传错包名）时"命令成功返回"毫无意义。

相关：[[pitfall-fake-green-test-assertions]]（假绿断言形态）、[[pitfall-guard-covers-audited-targets]]（守卫看不见要防的站点——守卫版同款）。

**十四之四补（20261014 T-AgentCaptureProvenance 实施与合并后补做实录）——「跑绿 ≠ 有判别力」，以及「把探针极性写反/写错」。**

1. **拿「既有测试跑绿」当免除反向验证的理由，是把绿灯当成了判别力证据。** 计划 §六 列了三条反向验证，第 3 条（撤 ACK 判据 → 桥封停用例必红）我以「本轮没改闸门语义、无靶可打，覆盖由既有 `AgentManagerIntakeGateTest` 承担（已复跑绿）」为由跳过并登记。**用户一句「撤 ACK 判据为什么没执行」当场问穿**——跑绿只说明用例通过，不说明摘掉判据它会变红；那批用例是**历轮作者**写的，其判别力本轮从未实测（[[pitfall-guard-covers-audited-targets]] 的同族）。补做成本极低（改一行判据 `gateNow = online` → 20 例**恰 1 红** `test在线但未确认_桥不封`，还原后 20/20 复绿），结论：既有用例判别力成立、探针仍有效。**判据写进纪律：计划列明的反向验证不因「本轮未改该语义」而免除，除非同时指出该用例的判别力已被近期轮次实测过；不能拿「已复跑绿」顶替。**
2. **探针写反/写错很常见，别把「没变红」读成「覆盖到位」。** 首版探针常量名取 `REVERSE_PROBE_MERGE_DISABLED = true` 却按**正向**条件使用（`if (REVERSE_PROBE_MERGE_DISABLED && stored != null)`）＝融合照旧启用 ⇒ 跑完 BUILD SUCCESSFUL，差点当成「探针无效」。改成 `if (!REVERSE_PROBE_MERGE_DISABLED && …)` 后 59 例**恰 3 红**。**同批另一次是「测试预期写错」而非代码错**：新用例断言 `maxEntries=2` 下插入第三条后快照为 `[B,C,A]`，实为 `[C,A]`（新条目必然挤出队首）——首轮唯一那 1 红属测试自身缺陷。**判据：探针/新用例第一次没红，先怀疑探针极性、断言预期、编译是否真重跑，再怀疑覆盖不足。**
3. **`| tail` 吃退出码的老坑在「跑完 4 分钟才看清」的形态上再犯一次**（本轮首跑又写成 `… | tail -60`，完成通知报 exit 0）：定式＝`> 文件 2>&1; echo "EXIT=$?"`（见本节十四系列）。
4. **合并后再补做验证，要连「越权提交」一起修。** 补做的那笔文档提交我用不带 pathspec 的 `git commit`，把并行会话已 `git add` 的他人计划文档卷进自己提交 → `reset --soft` 后改 `git commit -- <我的路径>` 重做（详见 [[pitfall-parallel-session-batch-staging]] 新增条）。**顺序=先裁决工作树状态再提交，别在「刚合完、心里急着收尾」时省掉 pathspec。**

**十四之五补（20261014 同任务）——「跑完 4 分钟才看清」之外，探针极性写错也会伪装成「覆盖不足」，另有「未跑全量」自述缺证据。** ①首版融合探针常量取名 `REVERSE_PROBE_MERGE_DISABLED = true` 却按**正向**条件使用 ⇒ 融合照旧启用、BUILD SUCCESSFUL，差点当成「探针无效」；改极性后恰 3 红。②新用例断言 `maxEntries=2` 下插第三条得 `[B,C,A]`，实为 `[C,A]`（新条目必然挤出队首）——首轮唯一 1 红属**测试预期写错**。③本轮**未跑全量 `testShards`**（改动面 log 包+两消息资源，不触 build.gradle.kts/plugin.xml EP/依赖版本），计划里显式登记为「按三档分层交下轮收口批」，**不把它写成「已验证」**——「改动面小」是跳过全量的理由，但跳过了就别在总结里用绿字眼盖过去。④**计划列明的反向验证不因「本轮未改该语义」而免除**（同 §十四之四）：撤 ACK 判据那条被免掉后由用户质询补做，改一行判据即得 20 例恰 1 红。

**十四之六补（20261014 T-AgentCaptureProvenance 真机验收轮）——「没打到靶」要按未复现记账、别写成已验证；「读数是汇总脚本的错」要按 XML 复核。**

1. **真机验收的窗口是时序竞态，不是稳定复现条件。** W2-补 修复后复验接管沿窗口：三次操作（应用重启 / 手动「停止→捕捉」×2 / 32 路重压 + 再 toggle）**全部未命中**，日志毫秒序列给出原因——`startCapture` 路径上闸门 `接管沿` 先于 `attachFilter` 挂载升起（同一毫秒内 `pushCaptureActive`→`ACK`→`接管沿`→`attachFilter`），warm 态 ACK 亚毫秒 ⇒ 窗口按构造 ≈0ms；**32 路并发也没拖慢 ACK**（demo 空库单请求 ~1ms）。窗口只在「**应用刚启动约 20s（JIT 冷）+ 并发压测 + 此刻手动 toggle**」出现（首次命中的 150ms 窗口即此组合，对照见计划 §八）。**判据：真机未观测到的路径按「未复现」如实记账，修复以单测+定向反向验证为准——不把「测试层绿」写成「真机已验」。** 该口径写进计划正文（W2-补 读数节）。
2. **「我算出来的 45 个失败」是汇总脚本错，不是测试失败。** 用 `rg -o 'tests="…"' | awk` 对 `build/test-results/testFast/*.xml` 求和得 `failures=45`，而 gradle 报 BUILD SUCCESSFUL——逐文件解析（`tests/skipped/failures/errors` 四字段成对匹配）后实为 **0 失败**：`rg -o` 在多文件下把 `failures=` 计数与错配的行拼在一起。**判据：结果汇总一律按「逐文件四字段成对解析」写脚本，别用单字段 grep 求和；出现「gradle 绿 vs 汇总红」先怀疑汇总方式。**（与本节「十四之再补：XML 产物才是权威读数」同源，那次是漏读产物、这次是读产物读错。）
3. **合并与清理的收尾读势**：`merge --ff-only` 会被**同名未跟踪文件**挡住（本仓恒有并行会话的未跟踪计划文档）⇒ 先 `git hash-object` 比对本树副本与分支 blob，一致才 `mv` 移出再合（合并会以提交内容重建）。清理侧同 [[pitfall-worktree-remove-longpath]]。
4. **窗口成因不能凭「谁先动手」想当然——回读时间线再写结论**。我先把轮 2 的 153ms 窗口解释成「控制台先拿到解析机会」，事后回读日志才发现真因是 **CONFIG 往返本身被拖慢**（`38,695 下发 → 38,848 ACK`，应用启动约 19s + 并发压测 + JIT 热化）。据此写进文档的「复现配方」次日按样重试**未命中**（ACK 亚毫秒）⇒ 只能降级为「必要条件而非充分条件、偶发竞态」。**判据：凡从现场日志反推「为什么这次命中了」，先把两侧时间戳都拉出来对齐（发起→回执、挂载→首次产出），别用「大概是它先跑」的直觉写进文档**；凭直觉写的条件会被下一次实验直接证伪，且证伪成本由用户承担。
5. **「我算出来的失败数」与 gradle 结论冲突时先怀疑自己的汇总脚本**（本轮 `rg|awk` 对 XML 求和得 45 失败、gradle BUILD SUCCESSFUL；改逐文件四字段成对解析后为 0/0）。同源见「十四之再补」。

**十五、注入生成模板的 javac8 真机编译失败——headless 单测只断言模板文本、不真机编译（20261008 dev-bak 验收 3.25 实测，双重暴露）**

`SourceInterceptorTemplates` 生成的 `SqlVisualizerNativePlugin.java`（原生 mybatis-config.xml `<plugin>` 注册物）里，`beforeQuery` 转发写成裸三元 `args.length > 2 ? args[2] : null` 传给 `RowBounds` 形参——**依赖 javac 目标类型推断**：JDK8 判 `Object 无法转 RowBounds`，注入到 `maven.compiler.source=1.8` 的原生工程时编译失败；同文件 `args[3]`（`ResultHandler` 位置）同一形态，先报 RowBounds 修完又报 ResultHandler（两处先后暴露）。headless 单测 `SourceInterceptorTemplatesTest` 只 `code.contains(...)` 断言模板文本，**结构性看不见「生成物在目标 JDK 下能否编译」**——这类「注入用户项目编译的模板」漏网面。修法=显式 `instanceof + cast`（`args.length > 2 && args[2] instanceof RowBounds ? (RowBounds) args[2] : null`），8/17/21 全可编译；守卫=断言显式 cast 形态在场 + 禁裸三元回退 + 两类 import 在场；真机验证=把修复同步到已生成文件后 javac8 编译通过。**判据**：凡「模板/生成物要进用户项目编译」的改动，headless 单测之外必须真机（或目标 JDK）编译一次——模板文本断言拦不住编译错误。

**十七、20261015 第十九轮统一门禁连续三轮抓出“守卫自述滞后/扫描环境缺面”——修守卫也要反向验**

1. **bundle 父键被子键前缀洗绿。** 设置状态重构后，旧 `settings.dialect.inferred` 与 `.none` 已零消费；`SettingsRealityGuardTest` 用 `k in sourceText` 子串判定，父键会被新键 `settings.dialect.inferred.noProject` 等“引用”，因此只抓到 `.none`，父键假绿。修法=双语删两死键，并在 `SettingsTruthTest` 对 properties 行做 `startsWith("完整键=")` 精确断言；临时放回父键 9 例恰 1 红。**通用判据：点号层级 key 禁用子串 contains 证明消费，须解析完整 key 或精确引用字面量。**
2. **源码守卫钉直接调用而生产改为正确委托。** `AgentUrlDecoupleGuardTest` 要求 `PluginSettingsPanel.refreshInferredLabel` 直接出现 `AgentUrlRegistry.lastConnectionUrl`；生产已统一委托 `DialectRegistry.decision`，轻量 URL 读取仍在决策器内，`AgentManager` 没回潮。修守卫不能只删断言：同时钉“设置页按项目调用 decision→同一 decision 交状态文案”和“decision 函数体仍直读轻量 registry”；临时摘后者 3 例恰 1 红。
3. **可选插件 EP 在测试 classpath 缺席造成假阴性。** `PluginXmlExtensionPointResolutionTest` 判 `database-optional.xml:<sql.dialect>` 不可解析，但本机 243/253/262 的 `DatabaseTools/lib/database-plugin.jar` 均实证声明 `com.intellij.sql.dialect`（plugin.xml 行 1212/1498/1813）。测试环境不加载可选插件时，应逐条列明来源并只豁免**精确 qualifiedName**；禁整命名空间放行。暂摘该精确项后 2 例恰 1 红。
4. 三轮失败都在前置/早片，后片未启动；每轮必须按 `.round-start` 排除旧 XML，不能把上轮 shard3 结果拼入本轮。修完第四轮才得五片+external+agent **7583/0/0/10** 与 675 类 parity。
5. Offline `verifyGate` 三目标 Compatible 仍有证据边界：`ml.llm` 三目标、`mcpServer` 在 243 为 Unavailable，不覆盖可选链；报告仍含 scheduled-removal/deprecated/experimental/override-only 债。Compatible ≠ Marketplace 在线校验、真机或真库。

**Why:** 守卫也是代码，最容易把旧架构的“实现形态”误当成不变的“语义契约”；统一事实源/委托重构后，旧直接调用断言会制造假红，而宽松 contains 又制造假绿。

**How to apply:** 守卫失败先核生产调用图和外部制品事实，再决定是产品断链还是守卫前提失效；调整后必须临时移除真实链/精确豁免做反向红。汇总分片只取本轮新 XML；前置失败意味着未启动的片就是“未跑”，不得补上旧产物。

**十六、262 (gifRecord) 录制态跑全量门禁的平台裁剪假失败——`testShards` 必须在项目基线 243 平台跑（20261008 实测）**

`./gradlew testShards -PgifRecord=true`（262 录制态）编译期报 `Unresolved reference 'InlayDumpUtil'`（`InsertColumnInlayGateTest`/`PreviewInsertColumnInlayProviderTest`）——`com.intellij.codeInsight.hints.InlayDumpUtil` 是 **243 才有**的平台类，262 裁剪掉了，**这是平台位错误不是回归**。**判据**：全量 `testShards`/`testFast`/构建校验一律用项目基线（不加 gifRecord）；`gifRecord=true` 只用于 262 沙盒/GIF 录制，且该形态下测试还会因 262 无部分平台类而编译失败。另记：262 编译基线更严，`toUpperCase(Locale)` 在 toolchain 24 下直接编译失败（Kotlin 弃用升级为错误），须改 `.uppercase(Locale)`。

相关：[[pitfall-fake-green-test-assertions]]（假绿断言形态）、[[pitfall-guard-covers-audited-targets]]（守卫看不见要防的站点——守卫版同款）。

**十二之补（20260923 当日两轮对照实验，两条候选修法均证伪——省下一次无效重构）**：
- **verifier 的两条运行语义（实测）**：①**不认片段级 `<idea-version>`**——给 `mcp-optional.xml`（since-build=253）与 `acp-transport-optional.xml`（=262）加门控、回读 zip 确认 XML 已在包内，243/253 读数**一字不变**；②**分析 jar 内全部类，不按「从声明扩展点的可达性」裁剪**——把 `McpGateFilterRegistrar` 到 `McpGateFilterEpBridge` 的直接调用改成 `Class.forName` + `INSTANCE` 反射（类内只剩字符串常量），253 的 `compatibility-problems.txt` **逐字节不变**（diff 0 行）。⇒ 凡「靠隐藏/门控让 verifier 看不见」的思路都不成立；**唯一结构性出路是按版本拆分产物**（平台 plugin modules：集成代码放独立模块 JAR 自带 idea-version 与 depends；或按 IDE 线出多份包）。
- **判定只看退出码是第三个失明点**：实测 verifier-cli 带 4 个 compatibility problems **仍退出 0**（无豁免清单时），故 releaseGate 的「绿」与 verdict 里的「N compatibility problems」可以并存。
- **已交付（门禁侧，分两版）**：①`verifyMarketplace` 任务＝在线 + 不加载豁免清单 + **逐份 verdict 判文本**（任一目标不以 `Compatible` 开头即 `GradleException`，并打印各目标 `compatibility-problems.txt` 路径），已挂进 `releaseGate`；豁免清单头部订正为「只作用离线 verifyGate、对 Marketplace 无效、禁成族豁免」。②**单包定案（用户反对出两个包）→ 判定改「问题块基线」**：compatibility-problems.txt 按块首行（顶格且以 `Class ` / `Method ` / `Package ` 起头）切问题块，每块必须命中 `dev-support/verifier-marketplace-baseline.txt` 同目标登记条目（「目标<TAB>块首行正则」），**未登记的新问题块即失败**；基线登记 243（5 块）+253（9 块）共 14 块、逐块带运行期安全论证（可选依赖缺席片段不加载 / Class.forName 探测 / EP 实例化隔离，最坏=MCP/ACP 不可用而非崩溃）。**实现细节实测**：判定逻辑须抽独立 .kt 顶层函数——内嵌 doLast 嵌套 lambda 触发 Kotlin DSL 编译器「Exception while generating code for」、脚本顶层函数又触发配置缓存「cannot serialize script object」（buildSrc 的 .kt 文件编译为普通类才可序列化）；目标名须按 reportsDir 相对路径首段取 + Windows 反斜杠切分（verdict 的 parentFile.parentFile.name 是插件名非 IDE 名，verifyGate 只打印不判定所以没暴露）。**正反向验证**：正向 BUILD SUCCESSFUL（3 目标 14 块全覆盖）；反向临时删一条基线规则 → 任务变红（防失明机制真实有效）。SpillingKt（243 专属）保留在基线（audit 是 suspend + spill 编译器产物，改造收益低风险高）。
- **③ T-MarketCompatProxy 动态代理化落地（20260923 深夜提交 a2ccf6a，审核邮件响应）**：用户定案「小修 + ②③ 动态代理化全做」——`McpGateFilterEpBridge` 重写为全反射 + 动态代理（`Class.forName` 探测 + `Proxy` 实现 `McpToolFilterProvider` + `registerExtension(Any)` 擦除泛型，applyFilters 反射调 `updateState(false, null, Function1 代理)`，谓词分发决策核、工具名反射读 `getDescriptor().getName()`）；新增 `AcpTransportRegistrar`（postStartupActivity 探测式注册）替代 ACP impl 的 XML EP 声明，分发体抽 `transportHandler(sseProvider)` 可注入；删除两实现类；getEarlyDisposable 反射化。**读数**：253 9→Compatible 全清、243 5→2、262 Compatible 且 internal 7→0；262 沙盒真机回归（O-68/T-AMT 注册行、SSE 会话行、tools/call、审计行全在册）；**字节码零平台类型引用已逐类 grep 验证**。**243 剩 2 块不可消除的论证**：McpToolsetSupport implements `McpToolset` 是工具注册必需（平台反射扫工具方法与注解构造工具面，**代理类无法提供方法与注解**→①族工具本体不可代理化，与②③「平台回调我方」的旁路注册本质不同）；SpillingKt 是 K2 对 suspend+_suspend-lambda 的结构性 spill，inline 化会把 `McpExpectedError` 引用扩散到十工具类（报数反增）→ 定案不改留基线。
- **代理化实施三坑（首跑真机/测试实测）**：①**`postStartupActivity` 声明必须包在 `<extensions defaultExtensionNs="com.intellij">` 容器内**——裸放 `<idea-plugin>` 根下静默不解析（零日志零报错、注册从不触发），靠「日志零 T-AMT 行」真机抓到；②Kotlin object 私有方法反射的 receiver 必须是 `INSTANCE` 字段取出的单例（传 Class 对象 → `IllegalArgumentException: object is not an instance of declaring class`）；③沙盒/共享 loader 下 `codeSource.location` 可为 null（字节级断言前判空，Class.forName 通过已证可加载）。

## 补 20261016：分车道全绿 ≠ 跨链路正确（T-EntityNameScope 三处绕过）

三条车道（解析器 / 预览入口 / 转换链）在独立工作树并行，各自**定向 + 反向全绿**；集成后由只读复核
（不改文件、不跑构建）仍查出三处绕过，**每一处都只在「链路两端结果被谁优先采用」的接缝上存在**：

1. **显式传入的类旁路门禁**：入口只做名字匹配就直用，不看可见范围与同名歧义；下游转换链**优先采用**
   这个非空 TableInfo ⇒ 无法补救。
2. **副表别名借根表列**：「歧义实体不选类」做到了，「歧义别名不借列」没做；且首轮守卫被**后续阶段**
   （裸词替换）二次绕过——**修一处守卫要数清有几个阶段会重新处理同一段文本**。
3. **预览弱提取压过转换链强提取**：两套提取算法不一致，而预览**先**产出非空结果并被优先采用
   ⇒ 弱的一方赢。修法是把强算法收口成唯一实现，而不是各自加强。

**可复用的判据**：多车道并行时，收口必须**新增一轮只读的跨链路复核**（读调用图 + 找「谁优先采用谁」的
接缝），不能拿各车道的绿灯相加当验收；反向验证也要按**接缝**而非按文件组织。

相关：[[project-entity-name-scope]]、[[pitfall-guard-covers-audited-targets]]、
[[pitfall-merge-take-one-side-loses-half]]（同类：合并/接缝处丢一半）。
