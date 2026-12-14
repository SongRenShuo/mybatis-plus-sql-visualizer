---
name: pitfall-fake-green-test-assertions
description: 本仓已实测的四十八余种「假绿断言」形态（20261021 补 ㉙断言取自身后重算而非构造期真实产出 / ㉚扫描守卫的函数体范围漏表达式体 / ㉛手工涂色的 UI 样式零覆盖 / ㉜单测模式整段跳过生产行为 / ㉝构造期捕获缝自身被字段序抹掉 / ㉞守卫补面时传递闭包过宽反致误报；20261022 补 ㉟直调内部方法绕过入口归一化+新用例污染共享状态 / ㊲验收脚本的 jar 派生缓存命中跑旧产物 / ㊳matched=0 被当成「谓词没被调用」，附 ps1 无 BOM 与 /tmp 虚拟路径两坑；20261026 补 ㊹形态归类器的判定顺序让真实错误落进正确族 / ㊺表头用 contains 命中数据行 / ㊻守卫登记闭包只认名字；20261128 补 ㊽反向验证对象是成本/语义退化而断言全是行为断言（改坏照样全绿，必须上 internal 计数缝）/ ㊾「缺少某种收敛」不能推出「没有收敛」——收敛换了形态，定级前必须翻成可断言量 / ㊿计数缝挂在 object 级全局会被同仓其它测试污染（须 setUp reset）+ 失败轮的 XML 未刷新，`BUILD FAILED` 与「XML 全绿」并存时先怀疑 XML 陈旧）——空转/竞态/钉缺口为契约/非判别性计数/夹具授锁/非判别 contains/脚本追加落类外/字节码守卫探不到调用点摘除/状态快照滞留/沙盒与真机平台裁剪差异假绿/「只解析不定义」产物合法性无人守/陈旧测试二进制类/直调内部入口绿≠真实分派路径绿/非判别性阈值断言(>=N 对条件挂载零判别力)/反向验证探针只还原一半门禁/**分支未交叉(各用例覆盖不相交的输入组合，缺口恰在生产唯一形态)**/**夹具预处理吃掉被测形态（剥注释夹具上做否定式断言恒真）**/**用例名声称的抽象维度（方法/会话）与语料实际变化的维度（如 SQL 文本）不一致**——每种的识别法与修法，均带反向验证读数
metadata:
  node_type: memory
  type: project
  originSessionId: sess_cf206a34-afa0-49b1-9d37-2d62fa9feee75
---

2026-09-22 T-Round10 批次独立复核抓出的四类「绿灯看不出问题」的测试形态，**每一条都做了「摘掉修复/退回判据 → 必须变红」的反向验证**。

## ㉟ 反向验证「不红」本身就是一条假绿信号（20261021 T-PerfSweep26 F97 实证）

F97（holderClass 祖先链批内 memo）首版用例用**可解析成功的类名**构造祖先链（`<resultMap type="dto.Empty">` 内嵌 `<association javaType="dto.Empty">`）。问题在于 `holderClass` **在最近一层就 `return`**，祖先链根本没走满——摘掉 memo 前后 `resolveClass` 调用次数都是 1，反向验证恒绿。若按首版收工，等于把一条对目标形态完全不可见的守卫当成证据。

**修法**：改成「三层同名**且都解析不成功**」的形态（`dto.Missing`），强制祖先链走满，断言 `classResolveCount == 1`（精确值而非区间）——摘 memo 恰 1 红、恢复恰 1 绿。

**判据**：①凡「加缓存/复用」类改动，用例必须构造出**修复前会重复执行**的输入形态；②反向验证**不红不许当通过**，要当缺陷查——先问「我的夹具真的让被测路径跑到我要测的那一段了吗」；③断言用精确值（`== 1`）不用区间（`in 1..3`），区间会把「部分生效」也放过。同族：本文件 ①（空转断言）、⑦（不收集）。相关 [[project-perfsweep26-batch]]。

## ㊼ 探针经多层 shell 中转时引号被吃掉，等价于重测了一遍「裸写」（20261030 瀚高折叠探针实证）

在 `ssh_exec` 的 `sh -c "docker exec … psql -c \"SELECT … information_schema.\"TABLES\" …\""` 这种四层嵌套里，SQL 里的双引号在中转时被剥掉，实际执行的是**裸写**形式。于是「带引号大写名报错」这条结论看似成立，其实是拿裸写又测了一遍——`information_schema.TABLES` 与 `information_schema."TABLES"` 两条探针给出同一读数，**区分性归零**。

**识别法**：凡探针结论依赖引号/转义（标识符引用、`LIKE` 通配、正则），先确认落地到引擎的是不是你以为的那串字符——看报错原文里的 `LINE 1:` 回显最直接（本次回显里没有引号即露馅）。

**修法**：SQL 写成文件 → `docker cp` 进容器 → `psql -f file` 执行，绕开所有 shell 中转；或改用驱动/JDBC 直连。

同族：本文件 ㊳（`/tmp` 虚拟路径）、㊹（归类器判定顺序）。相关 [[reference-agent-attach-smoke-recipe]]。

**① 空转断言：循环体在退化输入下根本不执行。**
`InsertColumnInlayGateTest.test全部投递位点落在文档范围内` 原先只断言「每个位点都落在 `[0, textLength]`」——若规划器退化为「任何输入都零提示」（**正是该防御要兜的场景**），`offsets` 为空、`for` 不执行、用例照样绿。
**修法**：对已知良好的首条语料额外断言「投递非空」。**判据**：凡「对集合逐元素断言」的用例，都要问「集合为空时会怎样」——补一条非空断言。

**② 竞态假绿：判据退回后仍然时绿时红。**
`AgentManagerPremainTest.test半死会话语境下同pid重连放行` 是 T-PS6-06③ 的**唯一判别证据**，但把判据退回 `it.alive` 后连跑 3 次得 **fail / fail / pass**（绿色那跑的日志里同 pid 出现两次「premain 会话建立」且**没有**「丢弃重复连接」行）。
**根因**：`AgentManager.ensureMonitorStarted()` 末尾有一次**同步** `sweepOffline()` 兜底清扫，而连接处理线程次序是 `sessions.add` → `ensureMonitorStarted()`；测试只等 `sessions.size == 1`（刚过 `sessions.add`）就推进假时钟 60s，处理线程随后那次兜底清扫便拿着**已推进**的时钟把刚建的「半死会话」摘除 → 去重分支根本不发生。
**修法**：加最小测试缝 `@Volatile internal var fallbackSweepCount`（兜底清扫每执行一次 +1），测试改为**确定性等**「处理线程已越过兜底清扫」。**读数**：修复在位连跑 3 次全绿；退回判据 → **连跑 3 次全红**（此前 fail/fail/pass）。
**判据**：异步/多线程用例里「等某个状态出现」常只等到中间态——**要等的是「处理线程走完它该走的那一段」**，用可观测的计数器/序号而不是结果状态。

**③ 把缺口钉成契约：修复一落地旧断言就红。**
`ui/RollbackSqlPanelTest.kt:174-180` 的 `testExecuteAdhocSqlRegistrationCarriesNoIdentityInfoYet` 断言「生产登记点不传 identity 信息」——**明示的现状登记**，但长期留在测试里会把缺口当契约。
**判据**：动手修一个缺陷前**先 grep 有没有断言把现状钉住**（名字里常带 `…Yet` / `NotYet` / `Current` 字样），否则「修完即红」会被误判成自己的回归。另：`RollbackSnapshotStore` 是内存态、不持久化，O-52 那条「旧快照不包装」用例实为**空转**（不存在跨会话旧快照）。

**④ 非判别性计数：断言的是「有」而不是「是它」。**
守卫类「判定函数必须全部登记」的元守卫，最初按函数名约定（`*Offenders`/`*Sites`）识别，实测在计划指定先覆盖的三个大守卫类里**只识别到 1 个类**（其余叫 `scan()` / `dmlTargetsHaveNoAlias` / `internal fun checkXxx`）；「自证用例」判据两向皆错（漏掉 `guardDetectsInjectedAliasForms`、又抓进 `ui/…RollbackParseShapeTest` 这类非守卫文件）。验收写「覆盖全部 5 个判定函数」实测为 **13 个** —— 该验收会在**漏看一半函数**的情况下判「通过」。

**⑤ 夹具授锁形态：平台夹具给测试主线程授了读权限，「缺 ReadAction」的回归测试摘掉修复也绿。**
20260923 O-67 给 `McpSourceLocator.renderXmlSnippet` 补 ReadAction 时写的夹具回归（`McpRenderSnippetReadActionTest : BasePlatformTestCase`）若在测试主线程直调，很可能因夹具授锁而「无修复也绿」。**修法＝把被测调用放进 `Thread { … }.start()/join()` 的独立 worker 线程**——它与平台 MCP 协程线程同样无读权限，未包 ReadAction 必抛。**读数**：修复前 worker 线程捕获 `Read access is allowed from inside read-action only`（TestLoggerAssertionError，报文与真机一字不差）；修复后 ReadAction.compute 任意线程可取锁，1/1 绿。
**判据**：凡「验证某线程模型约束（读锁/EDT/写安全）」的夹具测试，先问「夹具会不会给测试线程豁免/授锁」——判别力不达标就挪到自建线程或断言线程名。

**⑥ 非判别性 contains 的第二实例（20260923 O-72）：包裹类缺陷对 contains 断言天然免疫。**
`HbmNamedQueryResolverTest` 断言「CDATA 文本应展开提取」＝`queryText.contains("FROM LegacyItem li")`——`<![CDATA[FROM …]]>.contains("FROM …")` 在「已展开」与「未展开（带包裹字面）」两种情况下**同为真**，缺陷（XmlText.text 不展开 CDATA，详版归档 `docs/memory-archive/pitfalls/pitfall-xmltext-cdata-literal.md`）在断言下完全不可见多年。**判据**：验证「包裹/标记已被剥掉」类行为，必须断**否定面**（`assertFalse(contains("标记"))`）或用会失败的相等断言；contains 只能证「内容在场」，证不了「包裹离场」。

**⑦ 脚本 append 的测试方法落到类外（20260924 T-SqlSuppressUx 实证）：用例存在、编译通过、但从不执行。**
用 python 脚本给测试类**追加**新用例（`s.rstrip() + "\n\n    @Test …"`）时，新方法落在了类闭合 `}` **之后**成为顶层函数——Kotlin 编译通过、JUnit 不收集，用例静默不跑。**鉴别信号**：文件 `@Test` 计数（11）> 测试报告 XML 实际执行用例数（10）。**修法**：把类闭合括号移到文件末尾。**判据**：凡脚本化增删测试代码，跑完后核对「@Test 注解数 == XML 执行数」；差额就是静默缺席的用例（绿灯不算数的那类）。

**⑧ 字节码常量池守卫探不到「调用点摘除」（20261005 T-FirstUsePremainConsent R2 实证）。**
backfill 接线守卫初版断言类常量池含 `backfillRunningProcesses`——摘掉 subscribe 里的**调用**但保留方法声明，方法定义自身把符号留在常量池，守卫恒绿（反向验证当场抓出）。**判据**：字节码守卫只适用于「符号整体消失」的接线（R1 的扩展→ensureConfirmedBeforePremain 形态成立）；**调用点级判据必须扫剥注释后的源码**（SettingsTruthTest `mainSrc`+stripComments 同款惯例，断言 `backfillRunningProcesses(project)` 调用在场）。

**⑨ 状态快照滞留致上升沿用例「应红不红」或「应绿靠错路径」（20261005 R2 实证）。**
AgentManager 的 `lastKnownEnabled` 在服务构造时快照 PluginSettings state；测试 setUp 改 state 不发事件 → 快照滞留旧值，发布「开启上升沿」时判不出边沿（两例应弹 1 次实弹 0 次=假红），而「已确认态不弹」用例则因边沿没触发而**空洞地绿**。**修法**=`armRisingEdgeBaseline`：先置关并发布一次事件同步基线，再走开上升沿。生产不受影响（真实 toggle 每步都发事件）。**判据**：凡测「边沿/差分」语义，先确认被测的状态基线已被事件（而非裸改 state）同步到测试起点。

**⑩ 验证环境与发行环境的产品裁剪差异假绿（20261005 T-McpDynamicToolset 真机 CNFE 实证）。**
动态壳注册依赖的 `org.objectweb.asm`：沙盒平台（gradle 缓存 idea-2026.2.1/2026.2.3）lib **无 asm jar**→不接管插件自带 asm→注册成功全绿；真机 262.10968 lib **有** `intellij.libraries.asm*.jar`→平台已知包 parent-first 接管+平台 asm 又对插件不可见→CNFE。「262 沙盒十工具端到端绿」自 20260926 上线起一直是假绿。**判据**：凡运行期依赖「平台可选库/平台已知包」的代码，沙盒验证前先核对**沙盒平台 lib 与真实发行平台 lib 的关键库清单一致**（`ls <平台>/lib | grep <库名>` 两头各一遍）；同大版本号≠同产品裁剪。详版见 [[mcp-tools-live-test-and-open-bugs]]。**反向方向同样存在（20261008 dev-bak 验收实证）**：全量 `testShards` 误加 `-PgifRecord=true`（262 录制态平台）→ 262 无 `com.intellij.codeInsight.hints.InlayDumpUtil` → inlay 两测试类**编译期** Unresolved——243 有 262 无的工具类同样咬人；**全量门禁固定 243 基线平台**，gifRecord 只用于 262 沙盒/GIF 录制。

**⑪ 非法字节码产物「只解析不定义」→ 合法性无人守（20261006 T-DevAcceptFix2 实证）。**
织入器单测刻意只跑 `ClassReader` 解析（怕 `defineClass` 污染类加载增量判别式），于是「产物是**非法**字节码」这一层**完全没有断言覆盖**——两轮修复后仍让宿主在 `VerifyError` 上崩掉。`ClassReader` 只解析结构、**不触发 JVM 链接期校验**，冒烟绿毫无判别力。**修法**＝产物在**隔离子 ClassLoader** 里 `defineClass + Class.forName(name, true, loader)`（initialize=true 触发校验）并**实际调用**一次；新增用例覆盖「合成未用尾槽夹具」（手写 `visitMaxs` 固定 maxLocals，写入器**不得用 COMPUTE_MAXS**，否则夹具形态被重算掉）＋真实驱动类三面＋帧槽位对齐直证（读入用 `ClassReader.EXPAND_FRAMES`，否则压缩帧 locals 为 null 会误判）。**读数**：旧产物态该套 **3/3 必红**（帧槽数 `expected:<6> but was:<4>` + VerifyError），修后 agent 子项目 112/0。
**判据**：凡「产出字节码/类文件」的组件，验证必须落到**定义+初始化**（进而是真实调用）；只 `ClassReader` 冒烟 = 假绿。与 ⑩ 同族：都属于「验证环境/验证层级与实际使用形态不符」。

**⑫ 陈旧的测试二进制类（本仓「假失败」与「假绿」双向都会踩，20261006 T-DevAcceptFix2 实测）。**
给 `PluginSettings.State` 加了带默认值的字段后，**旧编译的测试类**仍持有**默认参数合成构造器**的旧签名 → 一批用例以 `NoSuchMethodError: 'void …PluginSettings$State.<init>(…)` 集体变红（本轮 7 类 73 例，形态像大面积真回归）。**修法**＝`./gradlew compileTestKotlin --rerun-tasks` 强制重编译测试源树（本仓 20261006 那次是**二次**踩到——仓内既有经验总结里已写过「删除 build 下陈旧测试类」）。**判据**：改「带默认值的构造器/数据类字段集」后，若测试结果 XML 的 `timestamp` 早于本次编译、或失败清一色是 `NoSuchMethodError`，先怀疑测试类陈旧，别去读产品逻辑。

**⑬ 直调内部入口绿 ≠ 真实分派路径绿（20261008 T-ClickPreviewCopyRestore 实证，真机反馈「问题没解决」才暴露）。**
「浮层里 Ctrl+C 复制整条」的修复包在 `EditorActionManager.setActionHandler(ACTION_EDITOR_COPY, …)` 上，测试直调该 handler、甚至直调 `EditorEx.copyProvider.performCopy` 都绿（剪贴板确得全文）；但真机上 Ctrl+C 先经 IDE keymap 分派——`$Copy` 取不到编辑器的 COPY_PROVIDER 就整套不可用，事件落回 Swing，那条链**根本不被走到**，修复等于没上。**判据**：凡修「用户按键/菜单/快捷键触发」的行为，断言必须落在**真实分派的最外层入口**（键位表 `inputMap.get(keystroke)` → `actionMap.get(key)` → 触发；或平台 action 的真实入口），只调内部 handler/provider 一律按未验证对待；最外层仍交真机走查。机制细节见 [[pitfall-ctrl-c-copy-chain-mechanism]]。同族＝⑩⑪（验证环境/验证层级与实际使用形态不符）。

**⑭ 非判别性阈值断言（`>= N` 对「条件挂载/显隐」零判别力，20261008 T-HistoryTabAlways 实证）。**
`SqlLogPanelLayoutTest.test切换历史Tab_历史面板正常装配` 断言 `assertTrue("含历史/转换等 tab，tab 数应 ≥ 3", tabCount >= 3)`——被守的行为是「历史 tab 由 `logAutoSaveEnabled || hasHistoryFiles()` 条件挂载」，而**关态恰好 3 个 tab、开态 4 个**，`>= 3` 两态皆过，多年绿且零判别力（正是第六轮审计 V17 要求「改前先盘点 F-44 显隐断言面」的原因）。**修法**＝判据提到**等值**：`assertEquals(4, tabs.tabCount)` + `indexOfTab(bundle("log.tab.history")) >= 0`。**判据**：凡「某功能在条件成立时才出现/才挂载」的行为，断言必须能区分「在」与「不在」两态——`>=`/`>0`/`contains` 这类下限式判据对二元开关天然免疫；识别法＝列出该行为的两态实测值（本例 3 vs 4），若断言在两态下同真即命中。⑫ 讲「陈旧二进制」，本条讲「判据形状」，两者是假绿清单里最常被混为一谈的一对。

**⑮ 反向验证的探针只还原了门禁的一半 → 被验分支拿不到证据（20261008 T-HistoryTabAlways 实证，自己抓自己）。**
被拆的其实是**两条**门禁：构造期 `if (…) addHistoryTab()` + 设置变更时 `updateHistoryTabVisibility()`（后者会把已挂载的 tab 摘掉）。首轮探针只还原构造期那条，于是「设置变更后 tab 不消失」用例是在**构造期**就被拦下而红（红在「前提：tab 应在场」）——**运行期那条分支等于没被验证**，若照此收口就是「3 红」的漂亮读数掩盖一处无证据。**修法＝双层**：①改用例使红绿差异只可能来自目标分支（构造期先置「开启自动保存」让旧实现也挂 tab，再关掉并广播）→ 复测红在 `expected:<3> but was:<-1>`；②探针补回另一半门禁，让两条分支各有独立判别点。**判据**：写反向验证前先数「这个行为有几条独立判定路径」，**每条路径单独配一个探针**；红名单要能逐条映射回具体分支（本例 3 红＝构造期 ×2 + 运行期 ×1），说不出哪条红对应哪条分支，就是探针粒度不够。

**⑮-b 正向补充：红名单的「形状」本身就是判据（20261128 D273 `forceStructured` 实证，做得对的一次）**。给 `ExplainPanelChannel.decide()` 加「强制跳过开关档」参数后做反向探针（退回 `if (!enabled)`）→ **恰好 4 红，而 `_TEXT档仍直送` / `_XML档仍直送` 两例仍绿**。这比「全红」信息量大得多：它同时证明了 ① 新判据真的被断言覆盖（该红的红了），② **新判据与既有白名单判据之间没有互相兜底**（摘掉新分支不影响白名单，说明两者独立）。**判据**：反向读数不能只看「红了几条」，要看「红的集合 == 预期集合」——若摘掉 A 却让 B 类用例也红，说明 B 是靠 A 才绿的假独立；若 A 该红的没红，说明断言没覆盖到 A。同族：⑮（探针粒度）、㊽（反向对象不改变可观测结果时必须上计数缝）。

**⑯ 各用例覆盖的输入维度互不相交 → 缺口恰在生产唯一形态（「分支未交叉」，20261008 T-ErrReportSubmitNoOp 实证）。**
`ErrorReportDialogLayoutTest` 三条用例各测一半：①`单条批次条目不出分节_两条起才显示` 断言单条时 `batchList.componentCount == 0`（只测**渲染**，且把「空容器」**钉成了契约**）；②`收集语义_头部堆栈随主开关_其余按复选框` 用 **3 条**测收集（容器恒非空）；③`空条目收集返回空集` 传 `emptyList()` + 空容器（被 `all.firstOrNull() ?: return` 提前挡掉，**根本没执行到容器访问**）。于是「**单条条目 + 空容器**」这一组合零覆盖——而它正是生产唯一会走到的形态（单条事件按设计不出批次分节 ⇒ 容器 0 组件），裸索引 `getComponent(0)` 抛 `ArrayIndexOutOfBoundsException: No such child: 0` 从点击处理器外溢到 EDT，用户视角是「点提交没反应」（真机 `idea.log` 原始栈 + `Plugin to blame: SQL Visualizer version: 2026.10.9` 实锤；缺陷随 `fa1cde9` 2026-09-15 起进全部发行版）。**识别法**：把每条用例「实际喂进去的输入维度取值」列成表（本例 = 条目数 {0, 1, 3} × 容器组件数 {0, 3}，缺格子恰是 {1} × {0}）——**多个用例名字都贴着被测功能，但取值集合的交集为空**，绿灯总数掩盖空洞。**修法＝矩阵用例**：把两个维度（条目数 × 容器组件数各 0..3）全交叉断言，任一组合越界即红。**判据**：绿灯数量不是覆盖度；一个函数若有两个自由输入维度，先画出取值网格再看生产真正落哪格，**别让「每条分支都有用例」替代「每条分支组合都有用例」**。与 ①（集合为空时循环不执行）同族但不同层：① 是单条用例内部退化，⑯ 是用例之间的取值不相交。

**⑰ 守卫取材对象已被夹具剥掉 → 断言恒真（20261008 T-PluginDescReshape 实证）。**
`PluginXmlStructureGuardTest` 的公共夹具 `strippedXmls()` 会**先剥掉全部注释**（旧规则的历史原因：plugin.xml 注释里有历史注册段残段，不剥会误报）。新加「描述里不得出现 `<!--`」这条规则时若建在它之上，真实注释早已被剥走、规则**永远看不到要防的形态**＝空绿。**修法**＝另起 `rawDescription()` 直接读**未剥注释的原始 classpath 资源**取描述段（hr/注释类规则专用），四条新规则判据各取正确来源。**判据**：写「某形态不得存在」的断言前，先问**夹具/预处理是否已经把它清掉**——凡「剥注释/裁剪/归一化」的共享夹具，用它做的否定式断言都要复核取材层级；与 ⑬⑭（判据形状）、⑩⑪（环境裁剪）同族，本条属「夹具预处理吃掉被测形态」。

**⑱ 平台包装类包装自定义渲染器 → cellRenderer getter 回填静默失败（20261008 T-DevBakAcceptFix #5 实证，真机「徽章不渲染」）。**
`HistorySqlLogPanel` 运行期把同结构徽章计数回填进二级列表渲染器，取回走 `sqlList.cellRenderer`——平台在速度搜索展开态会用 `ExpandedItemListCellRendererWrapper` 包装列表渲染器，getter 拿到的是 wrapper，`as? HistoryCellRenderer` **静默失败**→计数永不同步；面板级计数正确（右键「只看同结构」可用、chip 显示 12 条），唯独徽章不渲染，测试走直持引用全绿。**修法**＝面板直持渲染器字段（`private val sqlCellRenderer = HistoryCellRenderer()`），装配与回填都走字段，绕开 getter；守卫断言「渲染器快照==面板计数 + 达阈值条目产出徽章片段」。**判据**：凡向 `JBList.cellRenderer` 装自定义渲染器并在运行期更新其状态的，回填一律直持字段引用——平台 wrapper 会让 getter 不可信，`as?` 静默失败是「能力在、数据断」的隐形断点。

**⑲ 服务层后处理在「模型级重渲染」路径丢失（20261008 T-DevBakAcceptFix #1 实证，真机「主 SQL 无 LIMIT」）。**
分页模拟的 LIMIT 由服务层 `applyPaginationShared` 追加进 PreviewResult.sql，但面板勾选/参数变更走 `XmlPreviewModel.renderSql`/`SqlGenerator` **模型级重建**——模型层 SQL 是后处理之前的形态，LIMIT 行静默丢失；`PaginationSimTest` 只断言服务层故全绿（COUNT 段在、参数行在、唯独主 SQL 缺 LIMIT）。**修法**＝服务层把后处理产物存独立字段（`paginationLimitLine`），面板重渲染时显式回带（手写 LIMIT 不重复）；守卫钉「字段落值 + 回带拼接 + 手写 LIMIT 守卫」三层。**判据**：凡「服务层对整条结果做后处理、上层又持有可局部重建的模型」的架构，模型重建路径必须逐项清点后处理并回带——单测只测服务层＝层间断链假绿。与 ⑬ 同族（验证层级≠真实路径）。

**⑳ 生成用户工程源码的模板未按用户工程最低 javac 口径写（20261009 T-DevBakAcceptFix2 #7 实证，真机「注入后编译失败」）。**
注入器生成 `SqlVisualizerNativePlugin` 的 beforeQuery 转发用裸三元 `args[N] : null`——依赖 javac 目标类型推断，用户工程 `maven.compiler.source=1.8` 时判 `Object 无法转 RowBounds/ResultHandler`（先后两处暴露），注入即编译失败；headless 单测只断言模板文本内容、从未在目标 javac 下真编译，故漏网。**修法**＝显式 `instanceof + cast` 类型化（8/17/21 全可编译）+ 守卫断言显式形态在场、禁裸三元回退。**判据**：凡「生成源码交付用户工程编译」的模板（注入器/代码生成器），兼容性按用户工程可能的最低 javac 口径写——避免依赖推断/新语法的形态，且验证必须落到真实 javac 编译一次；文本断言只证「内容在场」不证「可编译」。与 ⑪（验证层级）⑩（环境裁剪）同族。

**㉑ 测试钩子代替生产触发环节 → 「事件接线」整段零覆盖，全量绿照样带着活缺陷（20261010 用户问「主分支全量测试为什么没失败」时取证）。**
日志页搜索框的 `DocumentListener` 接线在 master 被静默丢掉（T-SearchToggleNativeLook 迁原生组件时漏接，详见 [[pitfall-master-log-search-wiring-lost]]），而 master 全量 `testShards` 6716/0/0/8 全绿。四处取证：①唯一覆盖搜索的 `SqlLogPanelFilterTest` 走 `panel.searchFieldForTest.text = "user"` + `panel.applySearchTextForTest()`——测试**自己代替了「document 变更 → 防抖 200ms → applySearchText」这一段**，只验证最后一环过滤算法（其注释自述「headless 下防抖 Timer 不可控」）；②全测试树 grep `addDocumentListener`/`onSearchTextChanged`/`searchDebounceTimer` **零命中**，即没有源码级接线守卫（对比 `PrepareSingleFlightGateTest` 明写「照 `ErrorPositionWiringGuardTest` 先例钉生产调用点」——搜索这条链**漏了**这类守卫）；③「隐藏搜索条即清过滤」也无断言（只有一条 `searchFieldVisibleForTest` 布局断言）；④孤儿私有函数只产生 Kotlin `unused` **警告**、构建未开 warnings-as-errors，故构成本身不会红（仓内死代码守卫只管枚举常量，不管私有函数）；⑤迁到原生 `SearchReplaceComponent` 后平台**不会**替面板调用 `filterBySearch(focused, searchText, …)`，`searchText` 只由 `applySearchText()` 写、只被防抖回调调用。**判据**：测试覆盖的是「算法」还是「把输入送进算法」——凡生产链上有「事件/监听器/回调」这类**触发环节**，测试若用钩子直调其目标函数（`…ForTest`），该环节就零覆盖；这类缺口只有源码级接线守卫或真实键入的端到端用例盯得住。这是 ⑬（直调内部入口绿≠真实分派路径绿）在「配置项接线」上的同族新实例——⑬ 是按键分派，本条是文档事件分派。

**㉒ 测试类在初始化期 `NoClassDefFoundError` → 全部断言根本没机会执行（20261014 v2026.10.13 重发轮实证）。**
`McpGateFilterEpBridgeProxyTest` 在**类级静态引用**了 `com.intellij.mcpserver.McpToolFilterProvider`（243 测试运行期该可选依赖类不存在），JVM 类链接期即抛 `NoClassDefFoundError`——报错点在 `@Before` 之前，**每条断言都没跑到**、报告的「失败」与用例逻辑无关。这与 ⑫（陈旧二进制）⑩（平台裁剪）同属「测试压根没跑起来/跑错环境」层，但对**可选依赖**场景是最高发形态：测试替身必须**自建同签名接口**（本仓修法＝本地 `FakeFilter` 接口 + `FakeFilterContext` 类，断言 `context.called==true` 且 `context.enabled==false`），绝不静态 import 宿主平台的可选/裁剪类。**判据**：门禁里出现 `NoClassDefFoundError`/`NoSuchMethodError` 时先看**报错时机**——栈顶在类初始化/链接而非用例断言体内，就是「没跑起来」而非「跑出来是红」；只跑对该测试类（`--tests "<FQCN>"`）即可复现，与全量无关。

**㉓ 门禁读的是「同回合内被我改过的文件」→ 绿是自证为零的绿（20261016 T-HqlHelperReturn / T-EmbeddedColPrefix 同日两遇）。**
新写的门禁 `DemoEmbeddedPrefixReproAnchorTest` 加载 demo 仓真实源码、断言「每个 `findByQueryMaxNum` 恰 1 枚图标」——
**但我在它跑的同时就把那份 demo 源码改成了修复版**，它读到的是**新盘内容**，于是「通过」：等于自己把靶心移到箭的落点。
同批「抽成方法 → 0 图标」的反向用例也随之失效。**修法（已落地）＝把判别力写进测试本身**：门禁改为
**内置正反两条断言**（正向＝三种承载形态各恰 1 枚图标；反向＝首参是**返回非 String** 的方法调用时 0 图标），
不再依赖外部文件当时的形态。**判据**：凡门禁/用例**读取工程外文件**（demo 仓源码、classpath 资源、`../` 相对路径），
跑之前先问「这文件本次会话里被我改过没有」——改过就换自建夹具或把判据内联进测试；
**同回合内改被测文件 ⇒ 该门禁本次读数作废**（与 ⑰「夹具预处理吃掉被测形态」同族：⑰ 是空间维度——夹具剥掉了形态，
本条是时间维度——形态在我手里变了两次）。相关：[[pitfall-regression-false-failure-flakes]] 的「门禁读数两条硬纪律」。

**㉔ 源码守卫用文件级 `contains` → 把接线「注释掉」照样绿（20261020 T-DialectGateExit 实证，反向验证当场抓出）。**
P1「绑定后按目标方言重渲染」的接线守卫写成 `assertTrue(t.contains("rerenderIfBoundDialectDiffers(chosen)"))`；反向探针把该调用**注释掉**（`// rerenderIfBoundDialectDiffers(chosen)`）后守卫**仍然通过**——子串命中的是注释行。同一轮 `forceChoose` 守卫反而正确变红，对比之下假绿才暴露。**修法**＝按**未注释整行**匹配：`t.lines().any { it.trim() == "<调用原文>" }`，或先剔除 `//` 开头行再判在场；修后探针复验恰 1 红。**判据**：凡源码文本守卫（接线/征用/调用点），一律「先剥注释再匹配」，且**反向探针要用「注释掉」而不是「删掉」**——删掉能抓、注释掉抓不到，是最常见的一档假绿。与 ⑧（字节码守卫看不见调用点摘除）⑰（夹具剥掉被测形态）同族：都是「守的东西和要守的形态错位」。

**㉕ headless 白盒绿 ⇒ 被当成「GUI 缺陷已修」（20261020 T-DegradedPreviewUx / UI-022 实证）。**
UI-022 的现象是在**真实弹窗**里降级态勾选动态条件、SQL 不变。按计划先写两条复现用例（稳定降级态 + `paramValues` 赋值 / `conditionCheckboxForTest(1).doClick()` + `renderSql`），**两例全绿**。可能的机制是生产态 `DocWriteContext.isWriteAllowedNow()` 在对话框模态/焦点上下文下取 false → 走 `invokeLaterWriteSafe` 延迟投递，而 headless 该函数恒返回 true（unit test 分支直接 true），延迟分支**在测试里根本不存在**。**判据**：用户报的是 GUI 现象时，headless 绿只能证「算法层在这条输入下成立」，不能证「用户那条链路成立」——必须显式写出「未复现」并把用例降级为回归护栏，另立沙盒专项；同时**文案不能因此恢复旧断言**（既不能说「不生效」，也不能宣称「已正常」），给出「未生效时点重试」的出路即可。与 ⑬（直调内部入口）㉑（测试钩子代替生产触发环节）同族，新增的一层是「**环境分支**（headless vs GUI）让被测代码走不同实现」。

**㉖ 用例把「同一现象的两种输入」当成「两个场景」（20261021 参数预设按方法隔离实证，缺陷存活到用户沙盒）。**
`SqlPreviewPanelParamSchemesTest.testDevAcceptFix2_预设按方法隔离_同名跨方法各自存值`（`:646-690`，20261006 落地）用 `t_order` / `t_customer` **两段不同 SQL** 充当「两个方法」——键天然不同，用例必绿；而生产唯一形态是「同一段 HQL 由两个方法各写一遍（拼接版 vs StringBuffer 版）」，键恰好相同 ⇒ 预设/激活态/值全共享，20261021 用户在沙盒里直接撞上。对应修复只是「激活指针按键记录」，注释却写成「按方法/SQL 隔离」——**被判的维度（方法）与用例喂的维度（SQL 文本）根本不是同一个**。**识别法**：读用例名里出现的**抽象概念**（方法 / 会话 / 用户 / 环境），再读它实际赋值的**具体变量**，两者必须能对上；名字说 A、语料造 B 的用例，测的是 B。**修法**＝核心用例改用「**同一段 SQL 文本 + 不同 scope**」作语料。与 ⑯（用例之间取值不相交）同族但更隐蔽：⑯ 是同一功能的两条分支各测一半，本条是**用例声称的维度与语料实际变化的维度不一致**，绿灯与缺陷互不相交。

**㉗ 语料只喂「合法方向」的输入，从未喂「会被 API 静默改写」的那一侧（20261021 反向生成器 OR 组实证）。**
`JavaCodeGenerator` 渲染 OR 组的子组时先发 `.or()` 再发 `.and(w2 -> …)`；MP 在「上一个分隔符是 OR、新分隔符是 AND」时会 `removeAndFlushLast()` 把 OR 换掉 ⇒ 生成的 `.or().and(w->…)` 实际产出 `a AND (b AND c)`，**OR 被静默吞掉**。既有两条用例全绿：①「嵌套组_渲染递归lambda」的 AND 子组恰好排在**索引 0**（链首 AND 被丢弃 → 结果正确）；②语料只有 `(a = 1 OR b = 2) AND c = 3` 这类「组在前」形态，**没有 `X OR (Y …)`**。**判据**：凡被测的是一次**链式/序列式 API 调用**，要问「同一个组的**位置**（首位 / 中间 / 已有 `or()` 之后）会改变语义吗」——位置的排列组合往往是缺口所在，和 ⑯ 的取值笛卡尔积是同一件事，只是维度是「在序列中的位置」而非「输入值」。**识别法**：对每个语料补一个「把该段挪到 `or()` 之后」的变异体，语义变了就说明原语料不覆盖。另：**能用真实依赖 jar 跑出产物就别只读源码推断**——本轮 `QueryWrapper.getSqlSegment()` 探针一次就同时证实了「nested==and 等价」与「or+and 吞 OR」两件事，比读 `AbstractWrapper` 源码快且不留解释空间。

**㉘ 门禁夹具里没有生成代码所推断的实体类 → 编不过被误读成「渲染逻辑错」（20261021 反向组渲染修复实证）。**
新写的 5 条组渲染用例用 `tableName = "t"`，生成器据此推断实体类名 `T`，而 `GeneratedProjectionCompiler` 的编译夹具只定义 `User` / `UiProbe` 两个类 ⇒ `cannot find symbol: class T`，5 例全红。**渲染逻辑本身是对的**，红是夹具缺类。**修法**＝语料表名对齐夹具已有类（`"user"`）。**判据**：用「编译生成代码 + 真实依赖跑产物」这类门禁时，**别拿报错条数当「修复没生效」的证据**——先看报错是不是 `cannot find symbol` / 类不存在这类**夹具侧**问题；这与 ⑫（陈旧二进制）⑲（层间断链）同属「失败不在被测逻辑里」。配套：`getSqlSelect()` 在 `selectColumns = null` 时返回 null，投影断言必须与「是否生成 select 调用」对齐，否则必假红。

**㉙ 断言落在「事后重算」而不是「构造期真实产出」→ 字段序缺陷下依然全绿（20261021 UI-042 实证，用户真机「按钮不见了」）。**
`SqlPreviewDialog` 的 `init { … init() … }` 写在 `copyAndCloseAction` 字段**之前**；`init()` 同步回调 `createActions()`，那一刻字段还是 null，平台对 null 动作**不抛错、直接不渲染**。既有用例 `testCopyAndCloseActionCopiesSqlAndDisposesDialog` 是绿的——它**构造完 dialog 之后**才调 `actionsForTest()`（内部重新调 `createActions()`），字段早已赋值。**修法**＝加构造期捕获缝（`createActions()` 末尾 `.also { capture ?: it }`，捕获缝字段**本身也必须在 init 之前**，否则它的 `= null` 初始化会在捕获之后执行、把结果抹掉），用例断言「构造期产出的动作含该按钮」。**判据**：凡被测对象在**构造期**就可能被平台读取的状态（动作数组、渲染器、监听器），断言必须取自**首次产出**；构造完成后再调一次 getter/工厂，只是证明「现在算得对」，证明不了「平台当时拿到了什么」。与 ⑬（直调内部入口）㉑（测试钩子代替生产触发环节）同族，新增的一层是「**时间点**：同一函数在构造期与构造后被调用会给出不同结果」。另：`DialogWrapper.rootPane` 在 headless 构造期为 null，拿它遍历按钮行不通。

**㉚ 守卫的「函数体范围」只按大括号算 → 表达式体函数（`= arrayOf(` 跨多行）被截成一行，整段落在扫描面外（20261021 UI-042 同轮，守卫本该防住却没防住）。**
`DialogWrapperInitOrderGuardTest` 专门防「字段声明晚于 init」，却没抓到 UI-042：`blockEnd()` 只按 `{}` 深度推进，而 `createActions` 是**表达式体**（`override fun createActions(): Array<Action> = arrayOf(…多行…)`），函数体被截成声明那一行，`copyAndCloseAction` 这条引用整段漏掉 ⇒ 守卫「零违规」绿着，用户侧按钮却不见。**修法（已落地两处）**：①表达式体按「**括号配平 + 缩进回退**」界定范围（`=` 必须位于签名右括号之后，且整行无 `{`——否则 `fun f(a: Int = 1) {` 会被误判）；②签名跨行（`) {` 落在下一行）时**先推进到含 `{` 的那行**再按深度算，否则嵌套 fun 体的「跳过」也失效（修完才发现第二处漏）。**反向验证**：把字段移回 init 之后 → 守卫**精确命中** `copyAndCloseAction（声明@97）`；恢复后 48/0/0。**判据**：写源码扫描守卫时，先枚举**目标形态的全部书写变体**（块体 / 表达式体 / 签名跨行 / 单行），逐个喂合成样本；守卫的合成用例要覆盖到**这次漏掉的那个变体**，否则「扫描器灵敏度自证」本身也是假绿。与 ⑰（夹具剥掉形态）⑧（字节码守卫看不见调用点）同族：都是「守的东西和要守的形态错位」。

**㉛ 手工涂色的 UI 样式零覆盖（20261021 UI-043 实证，「多出一圈方角蓝底」）。**
`applyPrimaryButtonStyle` 用 `isOpaque = true` + `background` 填主题蓝，而 Darcula 按钮边框是**内缩 4px 圆角**（`DarculaButtonPainter.getOffset() == 4`），底色按整个矩形铺满 → 圆角之外溢出成方角蓝边。既有测试只断言**点击行为**（复制了什么、弹窗关没关），**没有任何一条断言样式来源**。**修法（已落地）**：改用平台标记 `putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, TRUE)`（= client property `JButton.styleDefault`，`isDefaultButton()` 的判据正是它）+ `isOpaque = false`；用例断言「打了 styleDefault」且「不再手工铺底色」。**判据**：凡「主行动/强调」类按钮，样式一律交给 LAF，**不要手工设 background/isOpaque**——手工涂色在圆角/内缩边框的 LAF 下必溢出；配套断言直接查 client property 而不是像素。

**㉜ 单测模式把整段生产行为跳过 → 那段代码的「产物内容」零覆盖（20261021 UI-044 实证，「复制后通知仍挂关闭链接」）。**
`copySql()` 的通知段被 `if (!ApplicationManager.getApplication().isUnitTestMode) { … }` 整体包住（对齐 `CopyExecutableSqlAction.showToast` 的既有约定），因此单测里**根本不弹通知**。既有两条用例只断言「复制成功」+「回调可注入」，对「通知挂哪些动作」**没有任何断言点**——`notification.addAction(...)` 那行怎么改都绿。**修法（已落地）**：加测试缝 `copyNotificationActionsForTest`，`copySql` 把「将要挂上的动作文案」记进采集器（放在 `isUnitTestMode` 判断**之外**），三条用例分别断言「单纯复制带该动作 / 抑制时不带 / 弹窗层复制并关闭不带」。**坑中坑**：Kotlin **扩展属性不能有 backing field**，`internal var SqlPreviewPanel.X: MutableList<String>? = null` 直接编译错 `Extension property cannot be initialized because it has no backing field` ⇒ 改用 `WeakHashMap<面板, MutableList<String>>` + 自定义 get/set。**判据**：凡生产代码里有 `isUnitTestMode` / `isHeadless` / `isDispatchThread` 这类**环境分支**，逐条问「被跳过的分支产出什么，有没有断言点」——被跳过的往往是通知/弹窗/排序/定时这类**对用户可见**的行为，也正是最容易被悄悄改坏的地方。与 ㉕（headless 让被测代码走不同实现）同族：㉕ 是不同实现导致**测不到**，本条是直接**整段跳过**导致没有断言对象。

**㉝ 构造期捕获缝自身被字段序抹掉 → 反向验证「放回缺陷」却不红（20261021 复盘 UI-042 时自己踩到）。**
补 ㉙ 的捕获缝时把 `copyAndCloseAction` 移回 init 之后做反向验证——但**在同一编辑里也把捕获缝字段一起移过去了**；捕获缝的初始化表达式 `= null` 在那之后执行，把 `createActions()` 里 `?: it` 捕获到的值**抹成 null**，于是两条构造期用例（「含该按钮」「无 null 槽」）全都**没红**，我差点据此判定「用例没判别力」。**正确形态**：缺陷字段在 init 之后、捕获缝**留在 init 之前**，重跑后两条用例分别报 `Parameter specified as non-null is null` 与 `it is null`。**判据**：做反向验证时先核对「探针改动有没有连带改到断言所依赖的缝/夹具」——捕获缝、探针计数器这类测试支撑件本身有初始化顺序依赖，和被测字段**不能同批搬动**；反向不红的第一嫌疑是「探针没造出目标形态」，不是「用例不行」。

**㉞ 给守卫补扫描面时传递闭包开得太宽 → 把非构造期回调也算进去，误报生产代码（20261021 复盘 UI-042 时实测）。**
为覆盖「init 经同类 helper 间接调用」（`init { buildUi() }` → `buildUi() { init() }`），第一版写成「把 helper 体内调用的**所有**方法名并进构造期集合」并做循环直到不动点；结果 `HistorySqlLogPanel.buildUI()` 里挂的滚动监听回调体（`maybeAppendOnScroll → appendPendingIfNearBottom`）也被当成构造期执行，`APPEND_TRIGGER_PIXELS`（声明在文件末尾）被误判违规。**修法**＝只做**一层**且只认「helper 体内自己调了 `init()`」这一种，不展开它又调了谁。**判据**：扩大扫描面时先问「这个集合里每多一个名字，是不是都**真的在构造期执行**」——闭包传递会把「注册监听器」误当「执行回调」；宁窄勿宽，漏报有反向验证兜着，误报会让后来的人养成「守卫一红就加白名单」的坏习惯。同类精度坑：`blockEnd` 判表达式体时若用「`=` 之后是否还有 `)`」会漏掉 `= arrayOf(x)`（右括号在等号**之后**），函数体一路吞到文件尾、把下一个普通函数也算进来——正确做法是**括号深度为 0 处找 `=`**（排除 `fun f(a: Int = 1)` 的默认值），并补一条「后续非构造期函数读后声明字段**不得**报」的负样本钉住。

**㊱ 新增用例污染共享状态 → 既有守卫连坐变红（或反向掩盖），20261022 T-JRebelPremainCrash 补 §5.2 时同一轮连踩两次。**

补「降级后仍可 attach」时新用例全部**直调 `attachToPid`**，而降级判定 `detectPremainDegraded()` 接在 `doAttachAsync` 里——把判定改成「降级就 return、吞掉 attach」这个缺陷形态塞进代码后，**4 例依然全绿**（用例绕过了被改的那一行）。补一条走真实入口 `onProcessAppeared` 的用例后，同一探针立刻变红（`expected:1 but was:0`）。**判据同 ⑬/㉑：凡「在某入口插入了一段判断」的改动，反向验证必须从那个入口进。**

同轮还有两处**污染类**（新用例把既有守卫弄红）：
- `AgentManager` 是**项目级服务、实例跨测试类复用**：新用例 `setUp` 改了 `attachTaskDispatcher`（同步派发）/`attachDebounceMs`（归零）/`attachTargetInspector`（放行）但 `tearDown` 只还原 `attachSessionFactory` → 泄漏到后续用例，4 条「断言 attach 排队**发生了**」的既有用例误红。**判据**：凡改写服务上的可变缝（含 `internal var` 测试缝、时钟、去抖、派发器），`tearDown` 必须**逐个成对还原**；这类红是污染不是回归。
- 新用例用 `Class.forName("org.h2.jdbc.JdbcPreparedStatement")` 取桩类 → 提前装载进系统加载器 → 破坏 `ZeroLoadClassWriterWeaveTest` 的 `findLoadedClass`「H2 类尚未预载」红线（2 红）。**修法**＝在独立 `URLClassLoader`（只含 H2 code source）里 `Class.forName(name, false, loader)` 取同名类：类名仍逐字命中登记表（谓词只按名字判定），系统加载器 `findLoadedClass` 保持 null。**判据**：需要「名字命中某名单」的桩类时，先查有没有守卫在断言「该类未被预载」，有就在隔离 loader 里取。
- 配套命令坑：`./gradlew :agent:test test --tests "cn.song...<pkg>.*"` 会让 `--tests` 过滤同时作用于两个任务，**子项目读数变 0 类而构建仍成功**；两模块定向必须分开跑，判据永远是数 XML 用例数不是看退出码。

**㊲ 验收脚本的产物缓存命中 → 跑的是旧 jar，读出旧结论（20261022 demo 仓 `run.ps1` 实证）。**

改完断言重跑 `run.ps1`，`reproB2` 仍报 `FATAL`，看起来像修复没生效；真相是脚本里 `if (-not (Test-Path $noOpcodesJar)) { 重新生成 }` ——命中 `build/tmp` 下上一次生成的 jar 副本，**根本没按新产物重造**。清掉 `build/tmp` 重跑后读数翻转为 `exiting normally`。**判据**：凡「脚本先用旧产物派生出一个变体 jar/fixture 再跑」的验收装置，改过源产物或断言后**必须先清派生缓存**；同族是 ⑫（陈旧二进制）、㉓（门禁读到同回合被我改过的文件）——都属「验证对象不是我以为的那个」。

**㊳ `matched=0` 被当成「谓词没被调用」→ 全部绿灯其实没触发被测点（20261022 JDK21 demo 实证，我按错误前提写了三格预期）。**

首版 demo 三格全 `matched=0` 仍判 PASS，我还以为「不预热就不崩」。实测旧版在 `matched=0` 时**照样 FATAL**。查字节码才明白：`retransformLoadedDrivers` 对**每一个**已加载类都依次调用 `isWeavable / isStatementWeavable / isPrepareWeavable`，`matched` 只在**命中后**才 +1 ⇒ **`matched=0` 只说明没有类命中，不代表谓词没被执行**；只要任一次谓词执行触发 `StatementWeaver` 类初始化，旧版就崩。**修法**：核心格显式断言 `matched>=1`（证明真走到谓词），无预热格则按 agent 版本切换期望。同轮第一个坑更基础——预热类在目标 JVM 的 classpath 里不存在（驱动没给 / 给的是 5.1.x 包名不同）→ `ClassNotFoundException` → `matched=0` → **三格全绿但零信息量**。**判据**：凡「某计数为 0 就认为路径没走」的推断，先去读那个计数在代码里的**递增位置**——计数器常只统计「处理成功」的样本，而失败/未命中样本已经被处理过了；要用它证「路径被走到」，得另找入口处的计数或栈帧证据。

**㊴ 夹具形态与生产形态不等价（用「解包目录」代替 jar）→ 被测的那份定义根本没进候选，用例恒绿（20261023 T-ShadowEntityResolve W4 实证，自己写假绿、又在下一轮被自己的取证推翻）。**
「jar 放在模块内容根下」的端到端用例用**解包后的 class 目录**挂库根来模拟「jar 内宿主」，断言「解析到工程影子、不降级」→ 全绿；但真实形态里 jar 内那份 class 会**与工程源码同 FQN 并存进候选**，解包目录版里它压根没出现 ⇒ 用例测的是另一种形态。**识别法**：用例里直接断言**候选数与候选来源**（「两份同 FQN 定义都可见：一份 `.class`@jar、一份 `.java`@源码」），数量或来源不符即夹具不等价。**修法**＝用**真 jar**：先 `LocalFileSystem.getInstance().refreshAndFindFileByIoFile(jar)` 让 VFS 认识文件，再 `JarFileSystem.getInstance().refreshAndFindFileByPath(path.replace('\\','/') + "!/")` 取 jar 根挂库根。同族＝⑰（夹具剥掉形态）、⑫（陈旧二进制）、㊲（缓存命中旧产物）——都是「验证对象不是我以为的那个」。
**配套命令层判据（同轮踩到，属假读数源）**：①`./gradlew test --tests A --tests B …` 给 **7 个模式**时报 `No tests found for given includes: [...]`，而**类文件确实存在**（降到 4 个模式即正常）⇒ 多模式 `--tests` 不稳，分批跑并**数落盘 XML**；②configuration cache 命中时 `test` 任务会报 `BUILD SUCCESSFUL` 而**一个 XML 都没写**（空绿，与 [[project-test-conventions]] 记的 testShards 空绿同根）⇒ **判据＝该任务结果目录下落盘 XML 条数 > 0**，为 0 就用 `--no-configuration-cache` 重跑。

**附（同轮踩的命令层坑，不是断言形态但同属假读数源）**：①用 Python 以**无 BOM** UTF-8 写回含中文的 `.ps1`，PowerShell 5.1 会按 GBK 解析并报一串「字符串缺少终止符 / 数组索引无效」的**语法错**（不是内容错）——写回必须用 `encoding='utf-8-sig'` 保留 BOM；②Git Bash 的 `/tmp` 是虚拟路径，Windows 下的 Python 打不开（`FileNotFoundError`），须 `cygpath -w` 转真实路径；③后台长命令若自己写了 `> file 2>&1`，harness 的 `call_*.log` 会恒为 0 字节——进度只在自建文件里，会误导任何按工具输出看进度的人。

**㊵ 反向探针写成注释留在原位 → 源码形守卫照样绿（20261024 T-ExplainSwitchNative W6/W7 实证，自己踩）。**
删「`!forceChoosePopup` 抑制」与「`dropSharedConsole/clearPrepared`」做反向验证时，我把探针写成
`shouldBeChosenIfAlone(runners.first())  // REVERSE-PROBE W6` 与 `// REVERSE-PROBE W7: 不丢旧控制台`
——**关键字仍在源码里**，源码形守卫匹配到 `forceChoosePopup`/`dropSharedConsole` 字面量 ⇒ 13 例全绿
（假绿），我差点据此判「守卫没判别力」。**修法**：探针必须**真删符号**（真删后同一条守卫恰 1 红）；
删到生产编译失败也是有效反向读数（强于测试红）。与 ㉔（把接线注释掉仍绿）**方向相反但同根**：
㉔ 是「守卫抓不到注释化的缺陷」，本条是「守卫抓得到我留在注释里的探针」——**两边的共同解法都是
「按未注释整行/剥注释后匹配」，且探针要真删而不是注释**。

**㊶ 「空集合」被下游归因成另一个原因 → 用户看到的错误原因与真因无关，而所有绿灯都覆盖不到（20261024 T-ExplainSwitchNative W8-hotfix 实证）。**
把「切换数据源」入口改成反射 `getSwitchDataSourceRunners`（真实签名四参），按三参调用 →
`NoSuchMethodException` 被 `runCatching` 吞成 `emptyList()` → `runners=0` → 空枚举分支的既有归因
文案「有在册数据源 = 方言不匹配」直接套用 → 红条说「没有匹配 MySQL 的已配置数据源」，而 Database
视图里 7 个源都在。**这类形态的特征是：失败在 A 层（反射签名），呈现原因由 B 层的既有归因分支
生成，两处代码各自都「按设计工作」，谁都不报错**，因此任何单层守卫/用例都看不见。
**判据**：①凡「某层把异常/缺失吞成空集合、下一层对空集合有专属归因文案」的组合，都要问「如果
空集合其实是上游故障，这条文案会不会在撒谎」；②修法必须是**结构性回退**（`newEntry.ifEmpty { legacy() }`）
而不是补一句日志——日志能定位但不能防回归；③用户报的原因若与代码证据链不符（说方言不匹配但
方言一致），第一嫌疑是中间层吞异常，不要顺着 UI 文案查业务。

**㊷ 只拿「单次操作」的日志/读数 → 隐式状态导致的「第二次行为不同」被判成别的原因（20261024 T-ExplainSwitchNative W11 实证）。**

用户首报「点切换数据源只有一个数据源」，我按**单次**日志（`runners=1`）判成「平台 `CAN_CONNECT_TO`
可连接性过滤」（W8 的结论），并据此改了入口——结果引入 W8-hotfix 那个 `runners=0` 回归。
拿到**连续三次**操作日志（`16:34:10 runners=5 → 16:34:14 popup selected → 16:34:17 runners=1` 且此后恒 1）
才看出真因：平台把 exec 文件**关联**到选中源，枚举首跳 `getForcedDataSourceForExec` 命中即
`singletonList` 短路。**判据**：用户措辞里出现「第二次 / 有时 / 偶尔 / 之前还能」时，必须索取或
复现**连续多轮**操作日志；单次快照只能证明「此刻是这个值」，证不了「为什么会变」。
同族＝㉓（时间维度：文件在我手里变过两次）——本条是「观测时间点太少」。

**㊸ 「按文本形态猜语义」的守卫/判定自身误判 → 该丢的没丢、不该丢的先丢（20261026 T-LogListHeader 同一根因三犯，最后一犯由用户从现象反推发现）。**

头部行按优先级丢片段的实现里，片段类别是**按文本形态猜**的：`isTimeText` 判「含冒号 + 含数字」＝时间。三次翻车：
1. 时间片段真实形态是 `[2026-10-26 09:42:02] `（带方括号），而判断只认无括号形态 ⇒ 剥日期规则**永不生效**（单测手写无括号语料能过）；
2. 给「时间＝NEVER（不可丢）」后，剥日期逻辑塞在优先级循环里 ⇒ 时间根本不在 `levels` 里 ⇒ 日期还是剥不掉；
3. **`:183`（源码行号）同时「含冒号 + 含数字」⇒ 被判成时间、强行 NEVER ⇒ 窄宽度下永不丢弃**。用户看到的是「该丢行号时反而丢了捕获序号」。

**修法（结构性，不是补丁）**：把语义做成**显式字段**——`SqlTextFragment.dropPriority: Int = Int.MAX_VALUE`，**生成片段的地方本就知道片段是什么，由它自己标注；读取处只取值不猜**。形态判断只保留一条兜底（时间绝不可整段丢）。

**判据**：①凡「按文本形态/正则/关键字猜测对象类别」的判定都是脆弱的——只要存在**形态重叠**的另一类对象（本例 `:183` 与 `HH:mm:ss` 都含冒号数字），猜法必错；能由生产者显式标注就别猜。②**用户报的现象与代码推断矛盾时（「明明该丢 A 却丢了 B」），第一嫌疑是被判成别类的对象提前出局**，不是排序/循环写错——直接打印「对象 + 它被判定的类别 + 决策轨迹」最快（本轮一行 `drop=[…] prio=…` 日志一眼看穿「`:183` 从未进过丢弃列表」）。③形态兜底判断里的关键字要**排除相邻形态**（`colon > 1` 才能排除 `:183`），并补一条「相邻形态不得命中」的负样本。

**附带一条命名教训**：设计稿里把 **捕获序号 `#42`** 与 **源码行号 `:183`** 都叫「行号」，与用户沟通时直接产生了「序号不能先丢」vs「行号不能先丢」的假冲突，白改两轮。**同一份文档/注释里出现两个可混淆概念时，先统一命名再讨论。** 相关 [[project-sql-list-highlight-layout-gap]]。

**㊹ 形态归类器的判定顺序让「真实错误形态」落进正确的族 → 反向验证抓不住（20261027 文档站方言表守卫实证，自己写假绿、靠真改文档才发现）。**

`DialectDocTableGuardTest` 按「族」比对文档表与 `Dialect` 实现，归类器 `classifyPagination` 首版让 `FETCH` 先判。而 2026-10-26 查出的真错误写法是 `` `ROWNUM` / `FETCH FIRST` ``——两个词都在场，被归进 `OFFSET_FETCH` 族，**恰好与 Oracle 实现的族一致**，比对通过。合成样本里我只写了纯 `` `ROWNUM` ``，那条能红，于是自证全绿。**把文档真改成这个错误写法做反向验证时，守卫一条都不红。** 修法：`ROWNUM` 排最前单独判为 `ROWNUM_UNSUPPORTED`（实现里根本没这个形态，出现即错）。**判据**：写「按特征词归类」的判定器时，①**判定顺序本身就是判据的一部分**，每加一个特征词都要问「和已有关键词共现时归谁」；②自证语料必须用**真实错误原文**而不是自己简化的版本——简化版恰好绕过了共现问题。

**㊺ 表头用 `contains` 匹配 → 命中数据行，整个解析器对着错误目标工作（20261027 同一轮实证）。**

Markdown 表格解析器用 `line.contains("方言") && line.contains("冲突子句")` 找表头，结果在 `batch-operation.md` 里命中了**数据行** `| \`saveOrUpdate\` | UPSERT | 插入或更新（冲突子句按方言渲染） |`——解析出 1 行「upsert」，然后报「未知方言 upsert」。**报错看起来像文档错了，其实是解析器锚错了地方。** 连带第二处：按三列解析而两张受检表都是两列 ⇒ 全部报「未解析到任何表格行」（这个报错还算诚实，但原因在我）。**修法**：表头定位改为「切出单元格后要求首格精确相等 + 存在某格精确相等」。**判据**：凡「在自由文本里定位结构块（表头/段落/代码块）」的解析器，一律**先切分再精确比较**，不要用子串 `contains` 找锚——正文里必然存在包含相同关键词的数据行/示例行。

**㊻ 守卫的文件范围闭包只认名字（`Guard`/`SourceScanTest`）→ 自己新写的守卫被元守卫的「未登记」检查漏掉或被判违规**（20261027 同一轮，属**登记**类而非断言类，记在此防重复踩）。

本仓 `GuardSelfTestCoverageMetaGuardTest` 规定：磁盘上文件名含 `Guard` 或以 `SourceScanTest` 结尾的测试类**必须登记进 `GUARD_CLASSES`**，且类级返回 `List<String>` 的判定内核要逐条登记 `DecisionFn`。新守卫一律要登记 + 写 `note` 说明为何无判定内核或为何登记。**登记后的 `exempt` 不是豁免依据，机器只认 `via` 调用边**；我不需要豁免时（自证语料齐全）就只登记 `name/kind`。

**㊽ 反向验证的对象是「成本/语义」退化，而断言全是行为断言 → 改坏了照样全绿（20261128 第十二期性能复盘实证，自己抓自己）。**

性能复盘初判 `CustomDaoHqlGutterLineMarkerProvider` 在快趟做全方法体遍历（N×M），定 P2，并写了取证用例断言「每个 DAO 调用点各自出 marker 且锚点是本调用点」。反向验证时把 provider 的 `locate(grandParent)` 改成 `locate(element)`（强制走路径 3 = 扫整个方法体），**7 个既有行为用例 + 3 个新取证用例全部依然全绿**——因为路径 3 最终也返回非 null，marker 照样产出，只有**成本**从 1 次 `locateFromCall` 变成 55 次、**语义**从「返回该调用自身 HQL」退化成「返回体内第一个命中」。

**修法**：给被测函数加 `internal` 自增计数缝（`path1Runs`/`path3Runs`/`bodyScanCalls` + `resetCostCountersForTest()`，纯计数无行为影响），用例直接断言 `path3Runs == 0`。改坏后立刻红（`expected:<5> but was:<0>`），还原后复绿。

**判据**：①**反向验证前先问「我要防的退化会不会改变可观测结果」**——不改变（成本、时序、调用次数、路径选择）时，行为断言天然免疫，必须上计数缝；②「性能守卫」这个词在本仓一律指**计数断言**，不是「跑得快」的断言（后者无从判定）；③顺带一条：本例印证 ㉟（反向验证不红要当缺陷查）——我第一次见反向不红时，正确反应是该去补计数缝，而不是宣布「用例没判别力」或怀疑探针。

同族：㉟（反向不红＝假绿信号）、⑬（直调内部入口绿≠真实路径绿）。相关 [[pitfall-verification-blindspots-and-wrapup]]。

**㊾ 拿「缺少某种收敛」的形态直接推出「没有收敛」→ 定级虚高，实测才发现收敛换了形态（20261128 同一轮，与 ㊽ 是同一个缺陷的两面）。**

初判依据是「`CustomDaoHql` 没有 `CriteriaQuery` 那样的 `method.nameIdentifier !== element` 收敛」，于是断言它会扫全方法体。**实际它的收敛方式是把锚点直接定在 `PsiMethodCallExpression` 上**（`locate(grandParent)`，而 `locate:225` 路径 1 就是精确匹配该调用）——类 KDoc 早就写明这个设计（"与 HqlGutterLineMarkerProvider 锚定在宿主 PsiMethod 名不同，此处锚定在具体的调用方法名 identifier 上"）。同理两条索引断言也不准：`SqlMapConfigAliasIndex` 被说成「先正则后判类型」（实际先判类型），`SqlMapNamespaceIndex` 被说成「无前置」（实际首行 `rootTagStart` 就是前置）。

**判据**：①「A 处有 X 收敛、B 处没有 X」**不能推出**「B 没收敛」——收敛位置不同（锚点前移/后移）就等价；逐处读入口传的实参类型，别看有没有那行 `if`；②定 P 级前必须把形态问题翻成**可断言的量**（本例：路径分账计数），跑出读数再定级；③KDoc 里写的设计意图可信度**高于**对代码形态的肉眼归纳——它是作者写的，我的归纳是猜的。

同族：㊽（同一缺陷的另一面）。

**㊿ 「全项目 XX 扫描」的措辞会把索引查询误读成扫盘，量级差一个数量级（20261129 同一轮第二处 P2 被推翻）。**

初判 `HbmXmlEntityResolver` 为 P2：`FileTypeIndex.getFiles(XML)` + 逐文件 `PsiManager.findFile` 建 PSI + 缓存整包失效 ⇒「每次编辑后首次预览重扫全项目」。用真实 demo 工程（`cust-big-demo` 的 **1240 个真实 mapper XML**，每个约 16KB）三档实测：

```
xml=0 → 15ms    xml=300 → 13ms    xml=1200 → 17ms    （增量仅 2ms）
300 XML: cold=2ms, warm=0ms, cold2=3ms
```

两条机制被证伪：①`FileTypeIndex.getFiles()` 是**平台索引查询**（读预建索引），不是文件系统遍历；②`.filter { it.name.endsWith(".hbm.xml") }` 在 `mapNotNull` **之前**（`:225-226`），非 hbm 文件**根本不建 PSI**——灌进去的 1200 个全被 filter 掉，而 demo 全仓只有 **1 个** `.hbm.xml`。P2 撤销，降 P3。

**判据**：①凡看到「全项目 / 遍历 / 扫描」这类措辞，先分清是**索引查询**（`FileTypeIndex`/`FilenameIndex`/自定义 `ScalarIndexExtension`）还是**文件系统遍历**（`VfsUtil`/`iterateContent`）——前者与项目规模基本无关，后者才随规模线性涨；②读 stream 链要看清 **filter 与 mapNotNull 的先后**：filter 在前 ⇒ 只有命中项才被建对象，"逐项建 PSI"的说法就不成立；③**实测成本比想象低**：现成大工程夹具 + 测试框架内 `System.nanoTime()` + 三档规模，半小时出读数，不需要 runIde 也不需要 profiler。别再说「测试环境答不了」。

相关 [[pitfall-verification-blindspots-and-wrapup]]、[[pitfall-fake-green-test-assertions]]。

**㊿A 计数缝挂在 object 级全局、被同仓其它测试类的调用污染；且「读到的是上一轮 XML」会伪装成绿（20261128 第十二期同一轮的后续两坑）。**

㊽ 落地的三个 `internal` 计数器（`path1Runs`/`path3Runs`/`bodyScanCalls`）是 **object 级、进程内累积**，而 `CustomDaoHqlLocator.locate` 有 **4 个生产调用点**、`CustomDaoHqlLocatorTest` 里更有 **26 处** `locate` 调用。若不 reset，取证类的断言读到的是别人的计数。
- **修法**：取证类 `setUp()` 里调 `resetCostCountersForTest()`。**实测两序皆绿**：`LocatorTest(27例) 先 → 取证(3例) 后` 与 `取证 先 → LocatorTest 后`，各 30/0/0。第一次跑时**恰好就是「先被污染 26 次」的形态**，说明这条防线是真的在被使用而非形式。
- **残留脆弱性（如实记）**：该防线依赖「取证类每个用例都先 reset」，属测试卫生，不是结构性保证；共享计数器类的新用例必须照抄这个 `setUp` 形态。

**同轮第二坑：连续两条命令之间，`build/test-results` 里的 XML 可能是上一轮的。** 反向序验证时报 `BUILD FAILED`，我却用 python 读 XML 得到「3 例全绿」——读的是**上一轮**留下的文件（该轮失败时 XML 未刷新）。判据：**读测试结果前先比对该 XML 的 mtime/`timestamp` 与本轮命令的启动时刻**；`BUILD FAILED` 与「XML 全绿」并存时，先怀疑 XML 陈旧，不要先怀疑结论。

同族：㊽/㊾（同一轮三坑）、㉓（时间维度：文件在我手里变过两次）。相关 [[pitfall-verification-blindspots-and-wrapup]]。

**总判据（与既有守卫纪律同源）**：任何「加了防护/加了断言」的改动，都要做**摘掉修复 → 必红**的反向验证并贴两次读数；「仓内 0 处违规」「用例全绿」在判别力本身未验时都是空绿。相关：[[pitfall-guard-covers-audited-targets]]、[[pitfall-scan-guard-mask-and-sample-power]]、[[pitfall-verification-blindspots-and-wrapup]]、[[pitfall-rollback-identity-wrap-never-fires]]（③ 的实例）、[[project-dml-impact-prominence]]（UI-034/042/043/044 同一按钮链）、[[project-dialect-doc-table-guard]]（㊹㊺ 的完整实例）。
