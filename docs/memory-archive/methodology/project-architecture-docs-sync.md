---
name: project-architecture-docs-sync
description: docs/架构设计 与包结构总览 README 的同步纪律与六轮校准方法（取证顺序、易漂计数清单、语义反转判据、依赖回边取证法、整块能力零覆盖型漂移）
metadata:
  node_type: memory
  type: project
  originSessionId: session_0ef9f513-039c-40f5-a751-348fc301d17b
---

`docs/架构设计/` 是「随代码演进维护」的活文档（不是交付快照），2026-10-20 做了一轮全量订正（6 文件 +151/−86，只改文档未动 `src/main`、未跑构建）。方法与易漂点如下。

**取证顺序（回答「文档哪句过时」前先做）**
1. `git log -1 --format='%ad' -- docs/架构设计/<篇>.md` 定各篇最后更新日，再看该日以来的提交主题列表；提交主题里出现 feat/fix 但文档未动 ⇒ 重点嫌疑。
2. 用关键词批量比对：「新功能的类名/任务号是否出现在任何一篇」——本轮 20 个候选词里 `PreviewSideQuery`/`方言闸门`/`FieldFill`/`CSV`/`参数导入`/`工具栏图标` 全部 0 命中，一次性定位缺口面。
3. **每个数字都要回代码重数**，不要只信文档里的旧读数。

**易漂计数清单（每轮同步逐项重数）**
- 顶层包数（`find src/main/kotlin/<pkg> -maxdepth 1 -type d`）与 `src/main/java` 的 Java 类数（本轮两者都变了：23 包 / 3 类）。
- gutter 的 `codeInsight.lineMarkerProvider` 条数（XML 4 与 JAVA 10 分别数，Kotlin 那条在 kotlin-optional.xml）。
- MCP 工具数（`grep -c '@McpTool'`，注意一个工具可能多个泛型/方法行，按 `name = "sqlv_` 去重更准）。
- 方言数 = `DialectRegistry.dialects` 的列表项数；测试类数/用例数取 `build/test-results/testShard*` + `testExternal` 的 `<testsuite>` 头解析，测试风格按源码是否含 `BasePlatformTestCase`/`HeavyPlatformTestCase` 三分类计数。
- 服务数（`grep -rn '@Service(Service.Level'`，APP/PROJECT 分开数）、notificationGroup 数、completion.contributor 注册处数、postStartupActivity 数（主文件 3 + 可选文件 2）。
- 守卫族清单不要在本仓文档里维护第二份：以 `GuardSelfTestCoverageMetaGuardTest` 的 `GUARD_CLASSES` 为准，文档只写「文件名闭包 N 个 + 手工扩展 M 个」。

**写完后必跑的两条自检（都是只读 python，几秒）**
- 表格列数一致：逐块取连续 `|` 行比较 `count('|')`；**已知例外**：`02` 篇 §6.2 里两条含 SQL 正则/标记行的 cell 自带 `|`，是本轮之前就有的既有偏差，别顺手改。
- 相对链接存在性：`os.path.exists(os.path.normpath(join(dirname(md), target)))`。本轮抓到一处 `[docs/开发计划/…](./开发计划/…)`——从 `docs/架构设计/` 出发应为 `../开发计划/…`。

**本轮入册的新内容（写文档时的骨架参考）**：01 篇 §5.5 新增 8 条设计决策（只读旁路/降级七型/方言闸八态/回滚快照/MpvsIcons/FieldFill 模拟/AI 上下文 v2/增强捕获默认开）；02 篇新增 **§2.8**（只读旁路 + 方言闸 + 降级横幅），后续引用该编号；03 篇命令表重写并首次写进 **跨进程并行运行器**（见 [[pitfall-testshards-shards-run-serially]]）。

**过时表述的三个高频来源**：①「X 个」类计数；②「字段已删」类——实际常是保留为兼容字段（`enhancedCaptureConfirmed`/`enhancedCaptureRejectedAtMs` 仍在，`loadState` 归一 true/0、零消费点），写「已删除」会被守卫与代码打脸；③XML 注册面——`mcpServer.mcpToolset` 与 ACP provider 已从 `mcp-optional.xml`/`acp-transport-optional.xml` 撤掉改运行期动态注册，文档若还写「在 optional xml 里加一条」会误导实施。

**2026-10-20 同轮追加（提交推送 + 贡献指南 + 测试前置）**：这轮 6 文件订正已提交并 push 到 `master`（`66d79968`，`1870b41d..66d79968`）。随后 03 篇命令表又补了两条并同步 README「参与贡献」：`./gradlew verifyDemoFixture`（demo 预检，`testShards`/`testDatabase` 自动依赖）与 `powershell -File dev-support/test-demo/setup-test-env.ps1`（demo+MySQL 一键设置）；`testShards`/`testDatabase`/`e2eFakeIde` 三行补了前置（demo / `mpj_demo` / `~/.m2`）。这批（CONTRIBUTING/.gitee/test-demo/buildSrc/03 篇）已随 `9a276b35` push。改动细节见 [[project-contrib-onboarding-demo-fixture]]。
**顺带订正的一处非架构描述**（同轮工作里发现）：`testShards` 任务 description 原写「一命令真并行」，与实测「同项目任务严格串行」矛盾，已改为「时长均衡自动分区 N 片；跨进程并行用 `dev-support/test-shards-parallel.ps1`」——见 [[pitfall-testshards-shards-run-serially]]。写文档/描述时不要把「分片」等同于「并行」。

相关：[[project-doc-conventions]]（三处同步、文档规范）、[[project-contrib-onboarding-demo-fixture]]、[[project-degraded-preview-ux]]、[[project-dialect-gate-ux]]、[[project-dialect-gate-exit]]、[[project-preview-side-query]]、[[project-toolbar-icon-semantics]]、[[project-enhanced-capture-default-on]]。

---

## 2026-10-27 第二轮全量校准（`docs/架构设计` 全部 10 篇，三笔提交）

提交：`6e941c46`（01+02+JPA 矩阵+其他ORM 矩阵）、`1e29c214`（03 + 三份小件）、`c1a75b89`（MP 矩阵复核）。只改文档，未跑 gradle。

**最大过时源不是计数，是「语义反转」**——上一轮定下的「易漂计数清单」只覆盖数字，本轮 10 处实质错误里 6 处是把**行为方向写反了**，且都发生在旧文档「当时是对的、后来被用户定案改掉」的地方：

| 文档旧说法 | 代码现状 | 依据 |
|---|---|---|
| 方言冲突 → 阻断执行、错误态两出口 | 两边都已知的 `MANUAL_CONFLICT`/`RERENDER_UNAVAILABLE` **只提示、执行继续**；只有一边方言未知（`*_UNKNOWN_BLOCK`）才拦。`showErrorWithActions` 现只服务重渲染失败回落 | [[project-dialect-gate-release-on-conflict]]（`8619a3af`+`e7a27700`） |
| EXPLAIN 走只读旁路 + 独立 `ExplainPlanDialog` | 默认在**预览窗内嵌原生控制台**；`showExplainRawResultDialog` 已退役；结构化渲染是 `explainStructuredRender`（默认关）后的实验形态 | [[project-explain-console-first]] |
| 日志列表是「双行条目（元信息行 + SQL 行）」 | `RailCellRendererBase` 系：无左侧信息轨/无进度条/无斑马纹，元信息收进 SQL 上方一行，头部**顺序截断**（`clipSqlFragments`），「按优先级丢片段」整段删除 | [[project-sql-list-highlight-layout-gap]]（`920ec3be` 回退到 2026.10.23 口径） |
| 执行计划取源在插件侧枚举/筛源 | 取源＝模块学习归属 → last-used（冲突不猜）→ 表归属路由；换源完全交平台原生 Data Sources 菜单 | [[project-explain-fail-ux]] |
| `previewSqlForReadonly` 之外的只读动作仍读 `currentEditorSql()` | 五处只读动作全部改用它（实测 `grep -c` = 5） | 同上 |
| 其他 ORM 矩阵「M44 第一批在 `feature/m44-orm-batch2`、未合并 master」 | `a3ccca6c` **已在 master 历史**（`git merge-base --is-ancestor`），四个转换器都在主线并各有后续修复 | 本轮实测 |

**判据方法（可复用）**：对每一条「行为描述」句子，先在代码里找它断言的**判据函数**（如 `allowDialectGate` 的返回值语义、`submitExplainDirectConsole` 的调用点），再看该函数现在对哪种输入返回什么——比对比类名/方法名在不在更有效。名字全在但语义掉了 180°，是这类文档最典型的过时形态。

**文档把默认值写反（本轮抓到一处真错）**：03 §2 写「头部巨类跨片拆分默认开（`-PtestSplitHeavy=false` 回退）」，而 `mpv-testing.gradle.kts:526` 是 `?: false`（T-TestPerf10 因执行侧 filter 间歇失效致片段重复执行、计数虚胖，判负 EV 转 opt-in）。**同类风险**：任何文档里的「默认开/默认关」都要回读代码里的 `?: 默认值`，别信注释——同文件 :498 的旧注释还写着「默认开」。

**本轮实测的在役计数（下次同步先复核这些，别照抄本文）**
- 测试源文件 **801** = 794 `.kt` + 7 `.java`；其中 `*Test.kt` **776** 个（18 个非 Test 的辅助类）。
- 三类测试风格互斥计数：纯 JUnit **395** / Light **360** / Heavy **21**（合计 776；2 个文件同时出现 `HeavyPlatformTestCase` 与 `BasePlatformTestCase` 字样，一处是 KDoc 提及，按实际继承归 Heavy）。
- 运行口径权威读数（2026-10-26 正式版门禁）：`testShards` **8242/0/0/10**、764 个类 XML、agent **178/0/0/0**。
- 守卫族：文件名含 `Guard` **44** 个 + `SourceScanTest` **4** 个；`GuardSelfTestCoverageMetaGuardTest.GUARD_CLASSES` 登记 **54** 条（旧文档写 48）。
- EP/组件：`completion.contributor` **7** 条、`codeInsight.lineMarkerProvider` **14** 条、`search.optionContributor` 1 条、`@Service` **14**（APP 6 + PROJECT 8）、`MpvsIcons` **27** 个入口、方言 **11** 个、MCP 工具 **11** 个。

**两处「文档写了但代码没有」的纠正**：①预览触发面清单称负例哨兵 `GutterProvidersNegativeTest` 覆盖 14 个 provider，实际 `providers` 清单只有 **9** 个（Java 侧可锚定的那些）；②02 篇原写 `[T-EmbeddedIdentify]` 日志在「三处」，实际分布在**四个源文件**（JPA 轨 `JpaEntityResolver` 与 MP 轨 `EntityResolver` 各一处展平出口 + 命名档来源 + `resolveHqlTable`）。

**小件文档的处理原则**：`M37M38新增功能-说明文档` 是**历史快照**（面向使用者的 2026-09 里程碑说明），不改写历史叙述，只在形态已演进的节补「后续演进」注记指到现状；`task-queue任务队列-说明文档` 逐项核对 `.tasks/` 协议、`queue.state`、归档实例与 `.gitignore` 后确认**无需改动**——不能改的文件要明说「已核实且正确」，否则下轮还会再查一遍。

**PSI 协议文档新增第 5 节「EDT 上的文件 I/O」**：原协议只谈「跨线程读 PSI 的元素有效性」，2026-10-23 `T-PreviewChainNoise` 证明同一条链上还有第二个独立约束——EDT 上 `VirtualFile.inputStream` / `document.setText` 也是违规，`Plugin to blame` SEVERE 实测 9→0；同族两条（阻塞 API 需进度上下文、父 disposable 上的子监听禁二次摘除）一并写入，并强调三类**只在 runIde 沙盒与真机暴露**，headless 全绿不代表没问题。

---

## 2026-11-03 第三轮全量校准（01/02/03 三篇，提交 `bf944f19`）

只改文档未动 `src/main`、未跑构建。这轮两个新结论：

**「15 处注册」类口径要用 awk/grep 数 `implementationClass` 而非数开标签行**——2026-10-22 Mapper 双向跳转两个 Provider 进了 plugin.xml（JAVA×1 + XML×1），gutter 实为 **16 类/17 处注册**（JAVA×11 + XML×5 + kotlin-optional 1），但 10-27 校准时按「gutter/×14」子包文件数复核漏掉了（子包文件数 ≠ 注册数，`GutterGroups.kt`/`MyBatisCompetitorGate.kt` 等非 Provider 文件混在里面）。@Service 同理：**15** 个（APP 7 + PROJECT 8，新增 `PreviewDataSourceActionHost` 接管宿主）。

**语义缺口首轮关键词比对（`ChooseDataSourceTakeover`/数据源下拉/takeover）即可全暴露**：11-02 批次 17 笔提交里唯一零覆盖的新能力是 T-NativeSwitchTakeover（原生 `Console.Jdbc.ChooseDataSource` = 换源+立即执行+重挂新控制台，绕过执行闸门；接管走 `ActionManager.replaceAction` + `isPopup=false` + 呈现镜像），以及方言闸放行结算门（12b49777：`allowDialectGate` 误投 BLOCKED 把 `QueuedExecuteIntent` 标成已结算 → `attachConsole` 前静默早退）与预热 SQL 源三级回落（96d854fd）。这三条已分别写进 01 §execute 包行、02 §2.5 两条新要点 + §2.8、03 桶表。

**本轮在役计数（下次同步先复核，别照抄）**：测试 809 `*Test.kt`（834 源文件）＝纯 JUnit 419 / Light 369 / Heavy 21（按声明继承处 grep，零并存）；守卫族 48 Guard + 5 SourceScanTest、GUARD_CLASSES **59 条**；桶表递归口径 log 166 / ui 216 / sql 56 / execute+database 60 / psi 53 / mcp 36 / 杂项 44 / 其余不变，总计 809；方言 14、MCP 11、v2026.11.2 门禁 **8511/0/0/10**。桶表口径注意：**递归数**（`os.walk` 顶层包）才对——直属单层数会漏子包（ui 直属 120 vs 递归 216）。自检两条依旧全绿（§6.2 与 JPA 矩阵列数偏差是既有，勿动）。

---

## 2026-11-17 第四轮同步（五篇随 2026.11.13~11.16 批次，提交 `092f54940`，已随 t-perfsweep31 推双仓）

五篇（01/02/03/预览触发面清单/PSI 协议）+106/−62。判定不改：两份 ORM 覆盖矩阵、M37M38、task-queue 说明、备份体系文档（对账无漂移）。

- **对账作业法升级**：先 `git log -1 -- <文档>` 取每篇最后同步提交定缺口，再派 3 路 Explore 代理按「机制清单 × 文档落点（行号+摘录）× 代码事实（文件:行）」三栏输出审计；主控只抽查 load-bearing 事实（注册行/常量值/计数）再落笔。**陷阱：代理报告的文档原文摘录可能少报行尾内容**（一处 Edit old_string 不匹配，实文行尾还有 `+ ui/nav（4）`）——Edit 前先 grep 实文。
- **本轮起固化三条新定例（写后续文档勿再回退旧表述）**：①跨文件定位一律走两枚自定义索引、正确性闸门留 PSI 侧精确匹配；②gutter 目标解析三态（只有 Absent 才收回摘图标）；③psiCapture 守卫只扫 executeOnPooledThread，nonBlocking/schedule 派发体是盲区、合规靠自律。
- **在役计数快照（引用前仍须重测）**：`*Test.kt` 922（纯 JUnit 493 / Light 410 含 3 个 FQCN 全写 / Heavy 22；P∩L 交集 4 + JUnit3 例外 1 才对上 922——「三档互斥加和=总数」的旧口径已废）；守卫 61+6、元守卫 GUARD_CLASSES 73 条；服务 ×17（APP 8 + PROJECT 9）；postStartupActivity 主 ×5；notificationGroup ×6；fileBasedIndex ×2；registryKey ×6；ui/gutter 18 文件/19 provider 类；agent 子项目 51 文件/282 @Test。

---

## 2026-11-26 第五轮：包结构总览 README 重写（提交 `3fc1823`，未推送）

用户点名 `src/main/kotlin/.../visualizer/README.md` 过时。原文只有 8 个包的表 + 一句「依赖方向（单向，禁止反向）」。重写后的**该 README 即包结构与依赖的仓内权威快照**，`docs/架构设计/01` §3 与它互为对照，改一处要同批改另一处。

**实测数据（2026-11-26，作为下次复核基线，引用前仍须重测）**
- 23 个顶层包 + 33 个子包 = 30 个二级（`converter/jpa`、`log/agent`、`psi/jpa`、`share/format`、`share/ui`、`sql/{dm,extract,gaussdb,goldendb,highgo,interceptor,perf,rollback,schema,vastbase}`、`ui/{annotate,completion,components,diagram,diff,gutter,highlight,icons,inject,inlay,nav,ref,search,standalone}`、`xml/ibatis`）+ 3 个三层嵌套（`sql/perf/rules`、`ui/diagram/nativefw`、`ui/diagram/nativefw/db`）。共 **614 个 `.kt`**，另有 `src/main/java` 3 个 Java 类（工具窗口工厂 / 工具窗口可见性监听 / `ui/search/MinSearchSession`）。
- **gutter provider 实为 20 个类装在 19 个文件里**（2026-11-17 记录「18 文件/19 类」已过时）：`MapperNavigationLineMarkerProviders.kt` 一个文件内含 `MapperXmlToJava` + `MapperJavaToXml` 两个类。十轮来的口径教训——**「文件数」与「provider 类数」必须分开数**，只数文件必少一个。
- 子包 README（`actions/`、`config/`、`converter/`、`model/`、`psi/`、`sql/`、`ui/`、`util/` 各一份）只有一句「职责见 [包结构总览](../README.md)」，**改总览即全覆盖，不需要挨个改子包 README**。

**这轮最有价值的发现：「单向依赖、禁止反向」这类架构意图断言会长期与实况分叉，且比计数类过时更隐蔽。** 实测出 6 组真实回边，全部写进 README 并注明「不要按完全无环去重构」：

| 回边 | 实际内容 |
|---|---|
| `sql → ui/diagram` | `JoinDiagramGenerator` 直接产出 `DiagramModel`/`EntityNode`/`ColumnEntry`，图模型定义在 ui 侧 |
| `util → ui` / `execute` / `mcp` | `PluginCacheManager`→`SqlPreviewService`、`BatchPredicateMerge`→`SqlAstParser`、`AiContextPlanSummary`→`McpExplainFormatter.RawResult` |
| `psi → log` / `history` / `converter` | `XmlCrossNsFragmentResolver`→`MapperNamespaceIndex`、`PreviewOriginScope`→`ExplainPlanKey`、`WrapperAnchorDetector`→JPA 转换器常量 |
| `model → sql` / `xml` | 模型持有 `Dialect`、`PerfWarning`、`XmlPreviewModel`、`IbatisParamModel` |
| `xml → sql` | `xml/ibatis` 取 `ParamHint` 与 `placeholderPositions` |
| `config ↔ mcp` | `McpConfigurable` 读 `McpToolGate.TOOL_NAMES`（唯一双向边） |

**取证法（几秒、可复用）**：按顶层包逐个 `grep -h '^import cn\.song\.mybatisplus\.visualizer\.' <pkg> --include=*.kt | sed` 取一级包名去自重排，一次性得到真实依赖面；再把可疑回边落到具体文件确认 import 是「取一个公开类型」还是真分层倒挂。比读文档里那句分层声明可靠得多。

**同轮发现的 `01` 篇 §3 两处漂移（尚未修，下次同步时一并处理）**：①同款 gutter 计数写「19 个」；②`sql/verify`、`sql/spec` 两个子包**磁盘上已不存在**，仍在包依赖表的 `sql` 行末尾。

**需求编号**：README 的「对应功能」列沿用 `docs/需求文档/20260812-1058-MP-SQL可视化-需求文档.md` 的 F-01~F-20 追溯编号（仍有效，20 条全在），需求之外新增的能力（log/execute/mcp/update/acp 等 13 个包）标 `—`。

---

## 2026-11-26 第六轮：01/02/03 三篇随 11-17~11-26 批次对齐（分两笔落盘：`9c1a1b724` 部分 + `5e2fe164a` 补齐）

只改三篇文档（+128/−30），未动 `src/main`、未跑 gradle。**最典型的过时形态这轮不是计数漂移，是「整块能力零覆盖」**：独立预览工作台（T-SqlPreviewStandalone）在 01/02/03 里 **0 命中**；`sub-projects/engine-jar` 全仓只有计划与调研报告提过，架构三篇完全没有。上一轮定的「语义反转」与「计数」两类盲区之外，这是第三类——**新子系统从未被登记进架构文档，关键词比对能一次暴露**（拿任务号/类名批量 grep 三篇，命中 0 的就是缺口）。

**改名类改动最容易漏**：01 §1.1 与产品定位一直写 `SQL Visualizer`，实际 `plugin.xml <name>` 自 2026-11-23（T-D244 B1）已是 `MyBatis SQL Visualizer`。提交主题写 `feat(plugin)` 不带 docs 时，没人会回头翻 §1.1。此后改名一律同批扫架构三篇。

本轮落点：01 §1.1/§1 产品定位补七项新能力 + 新增 **§3.1 引擎导出子项目**（机械裁剪源集 / 5 处投影 / `verifyNoPlatformImports` class 常量池扫描 / `EngineApi` 七入口 + `StdioMain` / 产物不进插件 zip）；02 新增 **§2.10 独立工作台链路** + §2.4 补 Mapper 方法行预览与图标序机制 + §2.8 补信息分区与裸 SQL 直替横幅 + §6 补 N+1 与自动开窗让位 + §6.5 补 WebSocket 传输旁路；03 新增 `:engine-jar:jar` 命令行、**§4.11 工作台改动点**、**§4.12 引擎子项目改动点**、§4.4 两条 gutter 定则。

**两处「未取证就断言」后自己纠正的（都是只读到一处就下结论）**

| 我第一版写的 | 实际 |
|---|---|
| 工作台页签「停手 0.8s 自动解析」 | 页签**只手动**（工具栏「解析预览」/`Alt+Shift+Q`），输入变化只更新空态提示并清掉文件溯源；0.8s 停手自动识别**只在弹窗**（`SqlPreviewDialog` 400ms×2 拍 = `PASTE_REPARSE_STABLE_TICKS`，且用轮询不用 DocumentListener，因编辑器懒建） |
| 顺序守卫是 `GutterIconOrderMechanismTest` | 该类不存在。真守卫＝`MapperPreviewProviderOrderGuardTest`（`LineMarkersPass.getMarkerProviders` 真解顺序 + plugin.xml 段序双路）+ `MapperPreviewDaemonOrderTest` |

**取证法补两条**：① 写类名前查存在性，`grep -l "class X\|object X"` 会漏 Kotlin **顶层函数**（`NplusOneBadgeClick.kt` 里只有 `fun nplusOneBadgeEntryAt`）——按文件名 grep 更稳，报 MISSING 前换 `grep -rl "X"` 复核；②「同一功能两处入口」（页签 / 弹窗）必须**两边分开读源码**，我把弹窗的机制写成了页签的，就是只读了一处。

**测试计数在同一轮内部就变了（980 → 979）**：并行任务 `T-PrevOrder-GUI` 在 12:34 新增 `GutterIconDedupTest`。**结论：文档别写死测试文件数而不给重取命令**——本轮改为「979 + 引用前用 `find src/test -name '*Test.kt' | wc -l` 重取 + 多会话并行时随时在变」的措辞。上轮 01 篇写 922 / 8242 例同理。

**第 5 轮遗留两项本轮已处理**：① 01 §3 gutter 计数（前序 `77b7b63` 已修到 20 类/19 文件，本轮再补「预览 provider 拆出并注册在跳转之前」）；② `sql/verify`、`sql/spec` 已从 `sql` 行的子包枚举里删净（`src/main` 下确实没有）。**但测试侧这两目录仍在**——第一版我把它们归因成「生产侧迁走」，错：它们引用 `model/PreviewResult` 与 `ui/SqlPreviewService`，本就没有同名 main 包。文档已改成「测试包不必与生产包同名」并点名各自测什么（方言真机矩阵 / 预览规格矩阵），避免后人按「main 没这包」判死代码。

**本轮在役计数快照（2026-11-26，引用前仍须重测）**：`*Test.kt` **979**（另 21 个非 Test 的 `.kt` 辅助 + 7 个 Java 签名检查器）；分桶 log 188 / ui 290（ui/standalone 10、ui/gutter 37）/ sql 60 / execute+database 75 / psi 62 / converter 36 / mcp 39 / config 27 / xml 41 / convention 34，**逐行合计＝总数 979**（表格自洽可作校验手段）；agent 子项目 56 类 / 307 `@Test`；`@Service` 8 APP + 9 PROJECT＝17；plugin.xml：lineMarkerProvider ×20、action ×8（新增 `OpenSqlPreview`，`Alt+Shift+P`）、registryKey ×13、fileBasedIndex ×3、postStartupActivity ×5、notificationGroup ×6、completion.contributor ×7；子项目两个（`sql-visualizer-agent` 内嵌 `/agent/mps-sql-agent.jar`、`engine-jar` **不进**插件 zip）。

---

## 2026-11-26 第七轮：并行会话「灾后恢复」只带进一部分——提交后必须逐项回验（`9c1a1b724` → 补 `5e2fe164a`）

用户说「提交，如果已经被并行会话提交就忽略」。实测发现**已被提交 ≠ 已提交完整**：并行会话的 `9c1a1b724`（主题「恢复架构文档计数对齐与 LESSONS L111…灾后恢复。原提交 77b7b6307 / 7ee635a60 / 3fc182346 未推送即丢失」）把 01/03 的**计数类**改动带进了 HEAD，但 **01 的 `### 3.1 引擎导出子项目` 整节与 02 篇的全部新增内容没进去**。

**判据（只读、几十秒，任何人说「已提交」都该跑）**：
1. `git diff --stat HEAD -- <改动路径>` 为空 ⇒ 工作树无未提交改动（但**不能**据此认定内容齐全）。
2. 对**每个新增小节/新增块**取一个唯一标记串，`git show HEAD:<file> | grep -c '<标记>'`——0 就是漏了。只验计数（979/614/20）会全绿却漏掉整节。
3. `git log --oneline -S'<标记>' -- <file>` 定位「谁带进来的」；命中为空即该块从未进过任何提交。

**这次漏掉的形态（值得记住）**：整节被漏是因为**同一次编辑里既有计数修正又有新增章节**，并行会话只挑了计数那半。所以文档改动**不要在一次提交里混「改数值」和「加整节」**——一旦被第三方选择性恢复，加的整节会静默消失，而篇内的「见 §3.1」这类交叉引用会变成悬空指针（本轮 01 篇两处 `§3.1` 引用就这么悬空了两轮）。

**悬空交叉引用的检测**：正文 grep 出所有 `§N.M` / `见 §…`，逐个核目标标题是否存在。这比读全文快，且恰好能逮住「引用了没写」的形态。

**补提交时**：`git commit -F <msg file>`（写文件，避免 Git Bash 反引号被命令替换吃掉；本轮信息里含大量 `§`/反引号/中文）。提交信息里要写清漏落原因 + 补齐清单 + 与并行提交的关系，否则下一个人看到「同名文档两笔提交」会困惑。

**Mermaid 标签内不要用反引号和 HTML 实体**：标签在 `["…"]` 里时反引号会原样渲染成反引号字符、`&lt;`/`&gt;` 会原样显示成实体（不是转义）。要表达 `<select>` 就直接写 `select`，要表达 `` `?` `` 就写「问号占位」。写完后跑一遍：块首行是否为 `flowchart|graph|sequenceDiagram`、每行双引号是否为偶数——本轮 21 块一次过。

**这次还有两处「只读一处就下结论」的自纠**（已入库，写文档时直接引用结论）：页签**不自动解析**（只有弹窗有 400ms×2 拍）；顺序守卫是 `MapperPreviewProviderOrderGuardTest` / `MapperPreviewDaemonOrderTest`，`GutterIconOrderMechanismTest` 不存在。
