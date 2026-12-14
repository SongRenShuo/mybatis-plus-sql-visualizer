---
name: project-agent-enhanced-capture-consent
description: 增强捕获 agent 通道的捕获模型、注入同意流与织入器字节码红线——connect 包装+语句级织入双通道；P0 启动崩溃两轮修复（COMPUTE_FRAMES→COMPUTE_MAXS，再修帧补丁槽位错位）；本机端到端复现协议已跑通（demo+假接收端）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_3b6e75be-3a90-4076-bc96-2db8292213e3
---

# 增强捕获 agent 通道：捕获模型 / 同意流 / 织入器红线

## 🔴 织入器字节码红线（20261006 两轮修复后终态，改 agent 前必读）

**第一轮（`afb62e4`，dev）**：`StatementWeaver`/`ConnectWeaver` 原用 `ClassWriter(COMPUTE_FRAMES | COMPUTE_MAXS)`——COMPUTE_FRAMES 为原方法体重算帧时，ASM 默认 `getCommonSuperClass` 按 `Class.forName(type, false, ClassWriter 所在 loader=宿主 AppClassLoader)` 解析类型层级；织入回调（transform）运行于被织类自身 `defineClass1` **进行中**（ClassFileLoadHook 时点），同线程重入 `loadClass` 时 `findLoadedClass` 对进行中定义返回 null → 二次 defineClass → 宿主启动即 `LinkageError: attempted duplicate class definition`（用户实录炸点 `com.mysql.cj.jdbc.ConnectionImpl`）。修复＝①改仅 `COMPUTE_MAXS`；②新增 `ZeroLoadClassWriter` 覆写 `getCommonSuperClass` 零类加载兜底（防未来重挂）；③attach/premain 协同、SPECS、回调五件套不动。反向验证＝未修复态单个驱动类首织触发 **12 个类加载**（`-verbose:class` 三重实证 + 断言红）→ 修复态增量 **0**。

**第二轮（`9810df8`，dev）——第一轮的帧补丁本身是错的**：为让头插的 token(long) 槽在原方法各分支帧点存活，第一轮给每个 `FrameNode.local` **直接追加 LONG**，前提「token 槽恰起于原 locals 项数末尾」**不成立**——原帧 locals 项数可**小于** `maxLocals`（javac 未使用的尾部槽位在帧里不出现，语义即隐式 top）。实证 mysql-connector 8.0.28 `com.mysql.cj.jdbc.StatementImpl.execute(String,String[])`：`stack=3, locals=4, args_size=3` 而原帧 locals 仅 3 项 → 追加后帧声称 long 在 slot 3-4、头插 `LSTORE` 用 tokenSlot=4（写 slot 4-5）→ **错一槽** → 宿主**一建 Statement 即** `VerifyError: Stack map does not match the one at exception handler`（Spring 启动期 `schema.sql` 第一条语句命中）→ 应用起不来 ⇒ 无 SQL ⇒ 面板「已挂载但产出 0 条」（**用户报的「开启增强捕获没捕获到 SQL」真身**）。修复：`patchFramesWithTokenSlot(mn, tokenSlot)` 按**槽数**（long/double 占 2、其余占 1）补齐 `TOP` 到 tokenSlot 再追加 LONG，与头插写入位置逐槽对齐。

**验证层缺口（本轮补上）**：此前 `ZeroLoadClassWriterWeaveTest` 刻意「只织入不定义」（怕被织类 define 污染类加载增量判别式），于是「产物是非法字节码」这层**无人守**。新增 `StatementWeaverFramePatchVerifyTest`：产物在**隔离子 ClassLoader** 里 `defineClass + Class.forName(initialize=true)`（触发链接期校验）并实际调用——覆盖①合成「未用尾槽」夹具（`maxLocals=4` 而帧只列 2 项；手写 `visitMaxs` 固定 maxLocals，**写入器不得用 COMPUTE_MAXS**，否则夹具形态被重算掉）②真实 h2 驱动类三面（JdbcStatement/JdbcPreparedStatement/JdbcConnection）③帧槽位对齐直证（读入用 `ClassReader.EXPAND_FRAMES`，否则压缩帧的 locals 为 null 会误判）。反向验证：旧补丁态该套 **3/3 必红**（帧槽数 `expected:<6> but was:<4>` + VerifyError），修正后 **agent 子项目 112/0**。

**改 agent 织入器的固定检查项**：动 `COMPUTE_*` 标志、动 `maxLocals`/帧 locals、动头插槽位时——①两织入器写入器必须经 `ZeroLoadClassWriter`（字节码红线守卫会扫 `NEW org/objectweb/asm/ClassWriter`）；②任何新加的存活于分支的局部槽都要同步补帧；③补帧必须按**槽数**而非 info 项数；④新形态用例必须**真正 define+initialize**，只 `ClassReader` 冒烟过等于没验。

## 🔴 第三形态启动崩溃：premain 链无兜底（20261022，JRebel 共存暴露）

前两轮都是**织入产物非法字节码**导致宿主 VerifyError；这一形态不同——**产物完全合法**，只是 `StatementWeaver` 的父接口 `cn/.../asm/Opcodes` 在某第三方 agent（JRebel）接管的类加载路径下解析不到，`NCDFE` 从 `premain` 外抛，JVM 直接 `processJavaStart failed`，应用起不来。

- 触发点：`AgentMain.install()` → `retransformLoadedDrivers()` → `DriverRegistry.isStatementWeavable()` → `StatementWeaver.specOf()`（**类初始化**，不是织入）。**这两处名单谓词调用都在 try 之外**，只有 `inst.retransformClasses(c)` 在 try 内。
- 请把这条当作改 agent 的第三条固定检查项：**premain 里任何新增的类解析/名单查询都必须在 try 内，且 premain 顶层必须整体兜底**（降级时不写 `sqlvis.agent.active`，好让 attach 还能补）。
- 别去查打包：`asm/Opcodes` 在 `build/dist` → 发行 zip 插件 jar → 内嵌 `agent/mps-sql-agent.jar` 三层都是 137 条目、类在位（实测）。
- 完整归因、修复三案与可重放探针见 [[project-jrebel-premain-crash]]（`dev-support/agent-premain-crash-probe/`）。

## 🔴 第四形态：连接被换成 JDK 代理致宿主实现类强转 CCE（20261028 T-ConnCastSafety）

`ConnectWeaver` 在驱动 `connect` 出口把真实连接**替换**成 `java.lang.reflect.Proxy`，代理只实现接口 ⇒ 宿主 `(DmdbConnection) conn` 必抛 CCE，且抛在宿主栈上、`catch (Throwable)` 拦不住。**现连接替换已改为 opt-in**（`-Dsqlvis.agent.wrapConnection=true`），出厂只记 URL 原样返回；达梦 connect 面同时撤出 `DriverRegistry`（该出口在达梦上是已知 VerifyError，premain 下会让驱动类定义失败）。**第 4 条固定检查项：任何「把宿主对象换成我们造的对象」的设计都要先问宿主会不会按实现类强转**。详见 [[project-conn-cast-safety]]。

## 本机端到端复现协议（20261006 跑通，替代真机走查的省事路径）

demo 工程在本机（`mybatis-plus-sql-visualizer-demo`，启动类 `SelfDevFrameworkDemoApplication`，MySQL 本地库 + 8086 端口，含仓内预构建 fat jar：`/selfdev/query/paged`、`/selfdev/query/count` **实测触库**；**没有** `/selfdev/tool/*` 端点）。

- **帧格式权威**：`src/main/kotlin/.../log/agent/AgentProtocol.kt`（`[4B 大端 len][1B cmd][len B UTF-8 body]`；cmd 1=EVENT/2=HEARTBEAT/3=CONFIG/4=HELLO/5=CONFIG_ACK）；**agent 是 TCP 客户端**（`transport/SenderLoop.java` dial `127.0.0.1:<serverPort>`），**IDE/假接收端是服务端**。
- 起 jar：`-javaagent:<jar>=port=<接收端端口>;logLevel=warn`（`AgentArgs` 支持 `;`/`,` 分隔；无 port 则 install 直接放弃）。
- 假接收端（Python，逐帧解码打印）+ 日志留在 `dev-support/tmp-capturerepro/`（`fake_receiver.py` 等）——注意 `dev-support/` 是**未跟踪目录**，别把它误当成工作树脏改动。
- **三态对照（本轮读数）**：旧补丁产物＝应用启动期 `VerifyError` + **0 条 EVENT**；pre-`afb62e4` 对照 jar＝应用正常起 + **9 条 EVENT**；修复后新产物＝`Started … in 3.129 seconds` + **9 条 EVENT**（启动期 6 + 请求线程 3：`PaginSupport#wrapAndQuery` 含 `SELECT COUNT(*) FROM (...)` 分页形态、`DmlRepository#count`），应用控制台 `grep -E "VerifyError|LinkageError|T-AgentProxyCL|ERROR"` 零命中，事件带 `sf/sl/mk/th/url` 全字段。
- **产物新鲜度判据比 mtime 硬**：用方法签名——新 jar `patchFramesWithTokenSlot(MethodNode, int)`、旧补丁态 `(MethodNode)`。
- **沙盒残留 jar 不需手工清**：runIde 按 jar **内容 CRC32** 定名（`AgentManager` 落盘 `mpsv-agent/mps-sql-agent-<crc>.jar`），换新构建后自动落新名并注入；这条也解释了用户那次 0 事件（注入的是沙盒里残留的 1 参签名旧 jar）。三处产物需同步：`build/dist`、`build/agent-embed`、`build/resources/main`。
- **重建产物后必须 `:sql-visualizer-agent:agentFatJar`**：子项目 test 任务**不参与** fat jar 构建，跑完 `:sql-visualizer-agent:test` 不等于产物已更新（本轮实测：改了 `StatementWeaver` 后 fat jar 仍是旧的，靠方法签名比对才发现）。

## agent 通道「0 条」的第三类成因：产物是好的，SQL 被**入队前的闸门**吃掉

前两类（织入产物非法 → 宿主起不来；连接/语句域边界）见下节与 [[pitfall-agent-capture-zero-events-diagnosis]]；第三类是本轮新增，**判据清楚、别再翻代码**：

- 现象＝诊断行「**已收事件 N 条**」N>0 而列表 0 条（事件已到 IDE，卡在入队/展示侧）。
- 排查顺序：`paused`（停采）→ 关键词过滤（`isFiltered`）→ **用户自建的屏蔽规则**（`SqlSuppressRuleManager`，含 `structureMatch=true` 的**结构匹配**规则会拦掉同形状的全部 SQL）→ 去重窗口（`SqlLogEntryBuffer.addEntry` 的依赖顺序）。
- 取证落点＝插件配置文件 `.intellijPlatform/sandbox/<name>/IU-*/config/options/mp-sql-visualizer-suppress.xml`（真机侧在 `%APPDATA%\JetBrains\<IDE>\options\`）：**不看用户配置就永远判不出「设计内行为却表现成功能失效」**。本轮实测正是用户自建的两条结构匹配规则命中了其测试请求。
- 20261006 起诊断行已补「**屏蔽规则命中 N 条（见「管理屏蔽规则」）**」（`log.diag.suppressed`，取数 `SqlSuppressRuleManager.rules.sumOf { hitCount(id) }`，与重放丢弃/EP 短路同为 >0 才显示）。

## 捕获模型的结构性边界

- 驱动连接面：agent 织驱动 `connect(String,Properties)`（`SqlHookTransformer`→`ConnectWeaver`，`DriverRegistry` 登记表），**连接创建时才包装**；attach 的 retransform 不能回溯包装已存在的 Connection 对象。
- **语句级织入已落地（T-StatementWeave，dev `fc76853`）**：钩子挂驱动语句实现类 execute 族**方法体**（入口+出口双插桩，ASM Tree `StatementWeaver`），随每次执行触发、与连接/语句对象创建时间无关——attach 后存量语句对象下一次 execute 即带钩子（「attach 即生效」），connect-only 对池化存量连接的零捕获边界就此补齐。
- **登记单源**：`StatementWeaver.SPECS`（类名→形态面 Kind[]），mysql 8.x/5.x + h2 2.x 原生语句实现类 + 连接 prepare 面；`DriverRegistry` 两面谓词委托 `specOf` 判定（防两份名单漂移，守卫钉住）；织不上安全降级不炸宿主。
- **回调五件套**（签名被字节码硬编码，改动两侧同步）：`onStatementEnter`（token=nanoTime，停采 volatile + `WeaveGate` 代理门禁双闸）/`onExecuteExit`（EXEC 与 BATCH 统一签名；批串读后即复位）/`onAddBatchExit`/`onClearBatchExit`（F74 清账）/`onStatementPrepare`（PS→SQL+URL 弱键登记）。
- **双通道去重**：`WeaveGate` ThreadLocal 门（代理层执行期间织入入口短路）；归属链四级：ctx.url→getConnection 反射→驱动 getURL→最近 connect URL→IDE 推断。
- ~~结构性差异：织入通道无 setXxx 拦截，存量连接语句绑定参数一期为空~~ **已于 20261028 作废**：T-ConnCastSafety 把连接替换改成 opt-in 后，参数必须有自持通道，故新增 `Kind.PARAM`——白名单 setter **方法头**插一行 `onParamSet`（无局部/无出口/无分支，无需补帧，对达梦 chop_frame 免疫），值存 `StatementRegistry.Ctx.params`，事件组装时按同一 `ParamCapture.snapshot` 脱敏。仍成立的范围边界：attach 前已 prepare 且未再执行的 PS 不在范围。
- **`execute()` 的 boolean 装箱坑（20261028 修）**：出口按 opcode 只认 IRETURN 会把 `execute()` 的 boolean 也装箱成 Integer ⇒ `extractUpdateCount` 的「false → getUpdateCount」分支永不进 ⇒ 影响行数恒 null。装箱须按**方法描述符返回类型**（`)Z`）分派。新增织入形态时同步想一遍：这个方法的返回值被谁按什么类型判读。

## 「接管瞬间零事件」的第五类成因：跨通道去重窗口吞掉 agent 首批事件（20261009 实证，先查这条）

用户序列＝**先跑应用（桥在捕）→ 再勾开增强捕获** → attach 握手成功、`CONFIG ACK disabled=false` 应用侧确认在采、桥被正确地封停，但**此后面板零新条目**。织入链四个嫌疑（retransform 静默失败 / attach 前 prepare 的 PS 无登记盲区 / url 解析失败丢事件 / WeaveGate 误吞）经**三套独立 attach E2E**（JDK8 目标 + 真实 attach + 真 MySQL，老连接拓扑 attach 前建池预热）**全部排除**——5-6/6 事件全到达、`DIAG unresolved=0`。真根因在 **IDE 消费链**：

- 桥与 agent **喂同一个 `SqlLogEntryBuffer`**，`dedupeKey` 跨通道统一（设计如此，为折叠接管/回落重叠期的双报）；`dedupeEnabled` 默认开、窗口默认 **60000ms**，`isDuplicate`＝`entry.timestamp - latest < window` ⇒ 静默丢弃（只走 ⨉N 徽章计数、无日志）。
- 于是「桥刚捕过同一条 SQL（≈接管前几秒）→ agent 接管后 60s 内的同 key 事件**全部被当重复吞掉**」，面板看起来完全没生效——**旗舰演示路径（先跑请求再开增强）就此静默失败**。
- **修复（`67c3f91`，候选②通道纪元）**：`SqlLogEntryBuffer.resetDedupeIndexOnChannelHandoff()` 只清 `dedupeIndex`（锁内 O(1)，**不清条目、不清 ⨉N 计数**——历史留痕），在 `AgentManager.updateOnline` 的 **`SqlCaptureGate.paused` false→true 上升沿**（`getAndSet` 检出）调用。**归属裁决**：放 AgentManager 而非闸门对象内——闸门是进程级单例、缓冲是项目级，放闸门里会跨项目污染。**回落沿（true→false）不重置**（三条理由：上升沿吞的是 agent 纪元的首批证据；回落期桥是唯一产出方、折叠是去重本职；`configAckDisabled` 每次 CONFIG 下发即清回待确认，回执窗口被周期 sweep 撞出 true→false→true 抖动，回落沿重置会让去重窗在设置变更附近反复失效）。已知边界＝双项目同时增强捕获时后确认项目的上升沿检不出（闸门全局语义），登记不修。
- **配套观测增强（`3cdd6a8` agent + `6625989` IDE，纯观测零行为变化）**：`SqlHookTransformer` 四计数（weavable/woven/noChange/failed——「retransform 成功」≠「真织上」从此可判）、`AgentMain` retransform 汇总行 stderr（`matched/wove/unmodifiable/failed`）、`WovenEvents` 织入通道**首条事件** stderr 取证行、IDE 侧「增强通道首条事件已到达（pid=…）」INFO（`receivedCount` 补出口）。**下次实测的三分判断**：宿主控制台有无「织入通道首条事件已产出」（无=agent 侧）；idea.log 有无「首条事件已到达」（无=传输）；**两侧都有而面板零产出=消费链去重**（再看 ⨉N 徽章是否接管后新增）。

## 🔴 第六类成因（20261009 真机复验实证）＝织入名单**没有 PostgreSQL**——PG 应用 attach 恒零事件

用户二次验收仍报「PG 应用跑着 → 勾开增强 → 立刻再请求同端点 → 面板零条目」。**取证关键：新观测行「增强通道首条事件已到达」在整份 idea.log 里 0 次**（而同轮「通道纪元重置」有 1 次、`CONFIG ACK disabled=false` 在、握手成功）⇒ **事件从未到达 IDE**，与去重窗（第五类）无关。

- **真根因**：`StatementWeaver.SPECS` 语句面/prepare 面名单**只覆盖 MySQL 与 H2**（`com.mysql.cj.jdbc.{StatementImpl,ClientPreparedStatement,ServerPreparedStatement}`、`com.mysql.jdbc.*`、`org.h2.jdbc.{JdbcStatement,JdbcPreparedStatement,JdbcCallableStatement}`；prepare 面 `com.mysql.*.ConnectionImpl`、`org.h2.jdbc.JdbcConnection`）——**无 `org.postgresql.*`**（Oracle/SQLServer/达梦同样缺）。attach 路径下存量池连接**不能回溯 connect 包装**，语句面又无 PG 类可 retransform ⇒ 零事件。
- **为什么此前「看着能跑」**：cycz PG 应用那次是 **premain（应用带增强启动）**，连接创建时被 connect 面包装，走代理面 ⇒ 有事件；本轮验证者（子代理）用 **MySQL** 目标跑 attach E2E ⇒ 全过，因此把主因误判成去重窗。**去重窗（第五类）是真缺陷、修复照留，但对「PG + attach」不是主因。**
- **分诊口诀**：命中「首条事件已到达」**0 次** ⇒ 查 agent 侧织入（先确认**目标驱动是否在 SPECS 名单里**，别只查字节码合法性）；两侧都有而面板零产出 ⇒ 才查消费链去重。

## 调用栈快照两端采样与帧数配置（20261007 T-StackHoverUi V116-A 落地）

- **动机（用户真机实测）**：旧 16 帧顶格预算自栈顶取帧，JdbcTemplate 深封装链在 spring-jdbc 内部耗尽、够不着栈底 Controller（MyBatis mapper 场景业务帧贴执行点所以够用）。
- **形态（20261007 两轮迭代后终态）**：预算 B=`AgentState.stackMaxFrames`（默认 24，写读两侧钳 [12,64]）；**栈底锚点先跳过尾部基础设施帧**（`isInfraFrame`：java/javax/sun/com.sun/jdk/tomcat/catalina/coyote/juli/jetty/undertow 前缀——二轮用户实测：字面末 8 帧被 Thread/ThreadPoolExecutor/NioEndpoint/coyote 占满、Controller 被挤进省略段；spring 业务链帧**刻意不跳**防拆断 Controller↔Service 的 AOP 链）锚定最深业务帧后：业务深度 ≤B 全链保留（原行为）；>B 两端采样＝栈顶 B-8 帧＋中段省略标记段 `<…中间省略 N 帧…>`（**无 `#`，IDE 侧 StackDigestFrames 解析器按不可解析段天然跳过，弹层免改兼容**）＋栈底取最深业务帧起向上 8 帧。总长硬顶 max(2000, B×96)，两端形态超长**先缩栈顶**（缩掉的计入省略数），业务帧永不因长度被截；被跳过的容器尾巴不占省略计数；全 infra 极端形态兜底退字面两端。
- **配置双通道**：attach/premain 参数 `stackFrames=k`（`AgentArgs` 新键，旧 IDE 不下发走缺省）＋CONFIG 帧 `"stackFrames":k`（`SenderLoop.handleInbound` 极简定位扫数字；**缺省键=保持现值**，与名单「缺省键=清空」语义不同）。IDE 侧 `sendConfig` 恒带该键（设置页 `enhancedCaptureStackMaxFrames`，保存即热下发生效）。
- **协议兼容红线**：CONFIG body 列尾追加键对旧 agent contains 解析天然兼容；**CMD_CONFIG_ACK 严格四键形态不动**（帧数无需生效回执；`AgentProtocolSyncTest` 源码扫描守卫在役）。
- **升级边界**：帧数热下发与两端采样都要求**新版 agent 在宿主内**——已 attach 的旧 agent 须重附或重启应用；给用户的安装包必须重新 `buildPlugin`（agent fat jar 随插件烤入）。
- **契约换代测试坑**：锁旧 16 帧预算的用例（`SourceJumpFunnelTest`「上限于十六帧加省略号」）在预算放开后形态成为有意行为变化——行为契约类断言随预算参数化时要同步换代，统一门禁首轮即被它拦下。

## 🔴 同意流已整体移除（2026-10-19 T-EnhancedCaptureDefaultOn）

下列章节的同意流描述**仅存历史**：`confirmEnhancedCapture`/`requestConsentOnce`/`ensureConfirmedBeforePremain`/`maybeAskConsentAtStartup`/`requestReauthorization`/`needsReauthorization`/`isEnhancedConfirmed`/拒绝冷却/去重窗与 `EnhancedCaptureConfirmDialog` 已全部删除，`PremainInjection.decide` 降为三闸门。**现语义＝开关打开即授权**，旧 `confirmed=false`/`rejectedAtMs` 在 `loadState` 归一到 `true`/`0`，`enabled=false` 仍保持关闭。详见 [[project-enhanced-capture-default-on]]。其余章节（织入器红线、0 条成因、去重与接管沿）不受影响。

## 同意流结构（R2 后终态，已于 2026-10-19 移除，见上节）

- `confirmEnhancedCapture()` = 三态落盘**单点**（ACCEPTED→confirmed / REJECTED→24h 冷却 / DISABLE_CAPTURE→总开关 false）；`requestConsentOnce()` = 去重确认入口（四个触发点统一走它，去重窗 `DEFAULT_CONSENT_ASK_GUARD_MS=1500ms`）。
- `ensureConfirmedBeforePremain()`（R1）保留为边缘态兜底；attach 兜底挂载成功发能力边界通知 `notifyAttachFallbackOnce`（每轮一次、onRunEnded 复位）。
- `loadAgent AgentLoadException(0)` **首次挂载也会抛**（旧口径「仅 JDK8 二次挂载」已勘误），以握手成功为准。
- 首轮时序两坑（已修）：①`updateJavaParameters` 在后台线程跑（前提证伪，R1 主修空转）②EXECUTION_TOPIC 订阅竞态（开项目立刻 Run 丢首轮事件）→ 用户拍板 C+A2 修复（确认前置到开启时刻 + 订阅后补扫）。

## 验证现状

- 已实施并**随 v2026.10.6 发行推上远端**：`3b1f035`（R1）+`1240383`（R2）+`854d645`（R3）+`1631c47`（R3 遗留红：`consentAskGuardMs`/`lastConsentAskAtMs` 声明在 init 之后 → 见 [[pitfall-dialog-field-declared-after-init]]）。
- 本轮（第二轮验收批）：帧补丁二次修复 + 定义级校验回归（agent 112/0）+ 本机端到端三态对照全通 ⇒ V84/V85（真机 attach 启动不崩 + 捕获可见）已在本机以真实 MySQL/真实驱动/真实协议做实；真机 runIde 走查仍留批（附：agent 侧「已收事件数」观测面已补，见 [[pitfall-agent-capture-zero-events-diagnosis]]）。
- 测试坑：AgentManager 实例跨测试复用需 setUp 复位一次性标记与去重时间戳；`lastKnownEnabled` 构造时快照 state（测试改 state 不发事件判不出上升沿，需 `armRisingEdgeBaseline`）；测试类路径缺 ExecutionEnvironment 深层类型，fake RunConfigurationBase 走不通。详见 [[project-test-conventions]]。

## ✅ 第七类成因：同桶去重「先到即留」吞掉后到 agent 的元数据（2026-10-14，O-147 / R97 / D157 / V180，**已实施**）

用户在日常 IDEA 2026.2.1 开启增强捕获后，SQL 列表同屏出现两类条目：带 `ms`、`[PostgreSQL]`、`*.java:行号` 的可跳转行，以及显示 `—`、无库角标和无源码的不可跳转行（用户原话「疑似控制台捕获，无法跳转」）。`idea.log` 在 14:18:02 已有 `AgentSession` 入站累计 600 条、后续增至 1200（13:55→14:31 稳定流），**不是 agent 整体离线**；带 `[RefundOrderService.java:67]` 的条目同时在场，证明增强通道有效。

- **渲染判据（判「这条是不是 agent 产出的」一眼法）**：`—` 只代表 `executionTimeMs == null`；agent 协议缺 `dn` 时**仍补为 `0ms`**，故 `—` 行高置信为控制台条目；反之带毫秒耗时/库角标/`文件:行号` 的是 agent 条目。agent 适配恒写 `SqlSource.AGENT` + 转交 `sourceFile`/`sourceCandidates`/耗时/JDBC URL 库标；控制台链无源码标记时恒构造 `sourceFile = null`。
- **直接代码缺口**：两通道共用 `SqlLogEntryBuffer`；去重窗口按同 SQL 指纹「先到即留、后到即丢」，只叠 `×N`，**不合并**后到 agent 的源码候选、耗时、库角标。⇒ 控制台先到就永久留下无法跳转的低信息版本。（与第五类「接管沿吞首批事件」同根不同面：那类是去重键判定吞掉整条，这类是留下但信息残缺。）
- **实施（2026-10-14，分支 `t-agent-capture-prov` 自 master `16e30bc4`，工作树 `mpsv-o147`，三笔 `2bdcf9c8`/`f9ae6c82`/`e36256cb`，**未 push 未合**）**：
  - **W0 通道归因**：新枚举 `CaptureProvenance`（AGENT / CONSOLE_EP / CONSOLE_BRIDGE / MERGED / UNKNOWN，与 `SqlSource` 分工：后者是 ORM 日志形态，前者是进入插件的传输通道），三生产点打标——`AgentEventAdapter.toEntry`、`SqlConsoleBridgeFilterProvider.EpLineFilter`、`SqlLogConsoleBridge.emitEntries`；`SqlLogEntryBuffer` 对「缺源码入队」「同指纹跨通道融合」两条限频（10s 窗）INFO 诊断——**内容红线＝指纹前 8 位/布尔完整位/通道/gate 快照，绝不含 SQL 原文与参数**；诊断 Logger 用 `by lazy` 以免纯 JUnit 触碰平台。
  - **W1 同桶字段级融合（主修复）**：去重索引由「键→时间戳」升级「键→保留实例」（`isDuplicate`/淘汰回扫/单删重算/裁剪重建/通道纪元重置五处维护面同步，O(1) 判定不变）；命中分支改调纯函数 `mergeDuplicateEntry`——**桶身份（序号/捕获时间/rawSql/params）不动**，耗时/行数/库标/mapper/请求标签/报错/日志时间按 `existing ?: incoming`「只补空不覆盖」，源码位置**真实值优先**（MP 分页伪标记让位于 agent 真实调用点）、候选帧/类名/栈快照只增不删，跨通道标 `MERGED`、同通道纯重复**零替换**（全等即跳过，不制造假刷新）；融合仍计一次 ⨉N、不触发 `onEntryAccepted`、`addEntry` 返回 false 不变。
  - **W2 闸门回落沿补日志**：`AgentManager.updateOnline` 在 `SqlCaptureGate.paused` true→false 沿输出健康会话 PID + 各会话 ACK 确认态快照（此前回落沿**完全静默**，只有 `online` 整跳才留痕，而 ACK 清空窗口/单会话变化只动闸门不动 online）。**未改回落语义**——ACK 等待窗/心跳抖动的控制台回落是防「双通道零捕获」的既定安全侧，无证据不改（见下条取证）。
  - **W3 反馈分流与持久化**：`LogEntryJumpOps.jumpToSourceRealtime` 的 MissingSource 分支对控制台回落条目（纯函数 `isConsoleFallbackWithoutSource`：无源码/无候选且通道为 CONSOLE_*／MERGED）改**轻提示**，新双语键 `log.panel.jumpToSource.consoleFallback`（UNKNOWN 保守维持既有引导）；历史 pd 载荷新增可选 `pv` 键（枚举名非序号；缺键/未知值降级 UNKNOWN，`SqlLogFileReader` 新旧两版头两处重构点回填），旧历史文件零迁移。
- **读数**：定向 **97 例 0 失败**（buffer 59 / codec 15 / fallback 4 / adapter 13 / resolver 6）＋ 被改文件守护类 **87 例 0 失败**（IntakeGate 20 / ManagerBehavior 35 / Marker 13 / RealtimeScenario 9 / EpBridgeSinglePath 7 / FilterProvider 3）；**反向验证两轮判别力定向**——探针 1 摘融合分支 → 恰 3 红（console 先到升级／伪标记升级／agent 先到不降级），探针 2 强制空值覆盖 → 恰 1 红（不降级用例）；探针残留 `rg REVERSE_PROBE src/` = 0。首轮曾 1 红，系我测试自身预期写错（`maxEntries=2` 下新条目必然挤出队首，不是缺陷）。
- **取证未闭环的部分（V180-1/V180-2 仍待现场）**：闸门史显示 `增强捕获在线态切换: true -> false` 在 13:14:40 后**到 14:32 新进程启动前无回升记录**，而事件持续在收——但现场两个会话（pid=47740 投递事件、pid=12144 持续 ACK）的**建立记录在所有日志卷中均缺位**，故不能断言闸门为何放开。W0 的诊断行与新增回落沿日志正是为下一次现场裁决所加；**别在这一点上凭「事件在收所以闸门应封着」的推理直接改状态机**。

**Why:** 这个问题和「agent 0 条」不同：事件已到 IDE，但用户可见条目因跨通道去重丢失关键元数据——把「列表只留一条」当成用户可见结果正确，漏掉了「留下的那一条信息是否完整」。

**How to apply:** 排障先按「agent 入站计数 → 单条 provenance/回落沿日志 → 去重冲突」三段分流；不要凭 `—` 行直接判增强捕获失效，也不要用表名猜测源码位置。改这条链时记住三条红线：①融合必须字段级（agent 也会缺源码，控制台标记也可能恰好真实）②诊断行不得带 SQL 原文/参数/凭据 ③真机部分（融合行可跳转、回落沿日志读数）交用户。参见 [[pitfall-agent-capture-zero-events-diagnosis]]、[[project-pending-plans]]。

## 真机复验支持（2026-10-14，用户自测「还能不能复现」）＝沙盒已含修复，直接测不必装包

- **用户沙盒那台 IDE 已加载含本次修复的构建**：PID 50144（15:52:22 从本工作树 `.intellijPlatform/sandbox/.../IU-2024.3.7.1` 拉起，窗口标题＝demo 仓 + `jpa-embedded-prefix-demo`）里插件 jar 落盘 15:52，实测含新符号（`CaptureProvenance.class` 在场、`LogSqlModelsKt.class` 含 `mergeDuplicateEntry`）⇒ **直接在沙盒里测**，`idea.log` 落 `.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/log/idea.log`（我能直接读，比用户日常 IDE 方便判读）。**日常 IDE 装的是 v2026.10.13，不含本次修复**。
- **⚠️ 运行中的沙盒 IDE 会锁 `.intellijPlatform/sandbox/.../lib/jsqlparser-5.3.jar`**（内存映射）⇒ `./gradlew buildPlugin` 在 `:prepareSandbox` 报「无法在使用用户映射区域打开的文件上执行」。要出 zip 装日常 IDE 必须先关沙盒 IDE；不再推荐手动拼 `idea64.exe` 参数（见 [[runide-demo-verify-workflow]] 2026-10-13 作废条）。
- **推荐测试模块＝`mybatis-plus-demo`（8081）**，主类 `cn.song.mybatisplusdemo.MybatisPlusDemoApplication`，**必须从沙盒 IDE 里 Run**（premain 注入的硬前提）；`application.yml` 带 `log-impl: StdOutImpl` + `logging.level.cn.song.mybatisplusdemo.mapper: debug` ⇒ **控制台真的打印 SQL**（本次混合通道场景的硬前提），数据源 `localhost:3306/mp_demo`（本机 MySQL 3306 在跑，8081 空闲）。端点：`/pageSim/*`（分页 COUNT + 数据查询，对应截图 `[MP 分页计数]` 族）、`/user/{list,page,nested,group}`、`/logFeed/{n1?ids=,storm?qps=&seconds=,heartbeat}`（现成灌 SQL 端点，storm 实测 `queryForList` 循环）。次选 `mybatis-plus-join-demo`（8082 MPJ/JOIN）；`jpa-embedded-prefix-demo`（8087）是 JPA 形态，与本次 MyBatis 报障不同，不宜首测。
- **建议负载**（主控发 curl、用户看面板、主控读 idea.log 判读）：6 路并发循环打 `/pageSim/annotationPage`、`/user/page`、`/user/list`、`/user/nested`、`/logFeed/n1`，中间插两次 `/logFeed/storm?qps=80&seconds=8`，约 90 秒——目的是让同一条 SQL 在 60 秒去重窗内出现几十上百次（复现截图 ×N），并让「闸门回落窗」有足够机会与 agent 条目同指纹相遇。
- **判据三分**（面板 + 日志）：①面板同一条 SQL 应**只留一行**且带耗时/`[MySQL · ...]`/`[Xxx.java:行号]` 可跳转，不应再出现「同 SQL 一行有源码、另一行 `—`」；②仍有无源码行时右键应给**新的轻提示**（`log.panel.jumpToSource.consoleFallback`）而非老的「开启源码捕获」引导；③`idea.log` 三行是直接证据——`捕获归因:`（缺源码条目属哪条通道）、`重复观测跨通道融合:`（融合发生+升级了哪些字段）、`增强捕获闸门回落（桥恢复解析）:`（闸门为何放开，顺带回答 V180-2）。

## 🔴 第八类成因：接管沿「全清索引」切断同一次执行的双通道副本（W2-补，2026-10-14 真机复验实证并从真机反推）

第七类（同桶融合）修好之后，真机验收第二轮仍复现了用户报障的原始形态——**同一毫秒级时间线**（都在 `idea.log`，可逐行复读）：

| 时刻 | 事件 |
|---|---|
| 16:10:38,697 | 用户手动点「捕捉」→ `startCapture: manual=true`（capturing=true） |
| 16:10:38,842 | 控制台通道（EP）入库一条**无源码**条目：`捕获归因: 通道=CONSOLE_EP 指纹=d359b6d2 有源码=false 有耗时=false` |
| 16:10:38,848 | agent ACK 到达 → **接管沿触发旧语义「清空整个 dedupeIndex」**（P3 2026-10-09 为防「陈旧桥纪元条目吞 agent 首批」而设） |
| 16:10:39,057+ | 同一条 SQL 的 agent 事件涌入（此后 45s 内该 SQL 又执行 4000+ 次），索引已空 ⇒ **不判重、另开一行** |

⇒ 用户看到的仍是「一行带源码、一行 `—`」。**两个机制在接管沿互相抵消**：P3 的全清把「刚入库的控制台副本」和「陈旧键」一起清掉了（控制台副本入库后仅 6ms）。

- **修复**：`resetDedupeIndexOnChannelHandoff()` → **`rebuildDedupeIndexAfterHandoff(graceMs = 5_000, nowMs = System.currentTimeMillis())`**——**只清陈旧键、保留 `now − 5s` 内的新鲜键**：新鲜键留下供 `mergeDuplicateEntry` 融合升级为可跳转行，陈旧键照旧清掉（P3 原意不变）。`nowMs` 可注入——既有合成时间戳用例（用 `ts=0/5_000` 配真实时钟）靠它保持确定性。接线与接管沿日志文案同步（`AgentManager.updateOnline`）。
- **读数**：定向 157 例 0 失败（DedupeIndex 10 / Buffer 59 / Codec 15 / Fallback 4 / Adapter 13 / IntakeGate 21 / ManagerBehavior 35）+ **`testFast` 3739/0/0/6**（我先前用 `rg|awk` 求和误得「45 失败」，逐文件四字段解析后为 0）+ 反向（`HANDOFF_MERGE_GRACE_MS` 置 0 等价旧全清 → IntakeGate **恰 1 红** `test接管沿_新鲜桥纪元键按同一次执行融合`）。契约测试**拆成两条**：老的钉「陈旧键不吞首批」（P3 原意）、新的钉「新鲜键按同一次执行融合」（新语义）；缓冲层用例显式传 grace ⇒ 对默认常量不敏感，**生产默认接线由 IntakeGate 那条钉** —— 判别力分工。
- **真机未观测**：修复后四次操作都没再命中窗口（窗口成因＝CONFIG 往返被拖慢，偶发竞态，见 [[project-pending-plans]] 勘误条）⇒ 跨通道 `→MERGED` 记为「未复现」，不当「已验证」。第十九轮自动门禁虽在 `bbf695a1` 达到主插件 7534/0/0/10＋agent 164/0、三目标 Compatible，仍不能替代后修版真实接管。
- **正式验收债**：需要固定构建、真实 demo/JVM/数据库，构造控制台先到+agent 后到窗口，看到 `CONSOLE_EP+AGENT→MERGED`、列表恰一行、源码/耗时/库标保留、跳转有效、重启历史回读保持 provenance，且诊断不含 SQL/参数。当前 `docs/验收文档/` 无该验收件，见 [[project-nineteenth-round-acceptance-gaps]]。

**Why:** P3 与 W1 是同一条链上相反诉求（一个要「清掉旧的别吞新的」，一个要「留下新的好融合」），只按任一侧想就会写出互相抵消的代码。

**How to apply:** 动接管沿/去重索引时先问「这个操作会不会把**同一次执行**的另一通道副本一并切掉」；改这类边沿逻辑时把「新键保留窗」做成可注入参数，既保住既有合成时间戳用例，又能在网关用例上钉生产默认值。

## 宿主控制台的 agent 打点：哪个是噪音、哪个该留（2026-10-14：删一条无条件摘要 + 去一处 SQL 原文）

用户报障宿主控制台刷 `[T-AgentSourceLocateStale] 入口键非业务帧（一次性摘要，entry=…CarStationInfoServiceImpl$$SpringCGLIB$$0#getById primary=…StationInfoManagementService.java:622 via=L1）——行号按当前栈现算；本摘要与 logLevel 无关`。**结论＝这行与「有没有用到」无关，插件侧从来没有消费方**（插件与 agent 走 socket 协议，不读宿主控制台），是 agent 直接 `System.err.println` 到**目标应用**的 stderr。

- **它为什么变成噪音**：T-AgentSourceLocateStale T-05（2026-09-22）加它的前提是「入口键身份 ≠ 主位置身份 ⇒ 异常（入口键落在全应用共享的库帧）」，且当时 diagnóstico 只在 `logLevel=info` 可见而产线固定 `warn`，真机拿不到 entryKey。但 **T-SrcGenFrame 之后前提失效**：Spring 代理调用必然构成「入口键＝`$$SpringCGLIB$$0` 生成类帧、主位置＝真实业务帧」（生成类帧 SourceFile 恒 `<generated>`，按设计不作主位置）——这是**常态健康形态**，于是每个被代理的 Service 方法各刷一条。它与 T-02/T-01 的收敛方向恰好相反（前者让入口键更常落业务帧，后者让生成类帧必然让位）。
- **处置 = 整条路径删除**：`reportEntryKeyMismatch` 方法、`ENTRY_MISMATCH_REPORTED` 去重集合（上限 128）与 `clearLocatorCachesForTest` 里的清场调用、三处调用点（缓存命中两支 + 全量路径一支）、随之无用的 `java.util.Set` 导入（**该文件的 `System.err` 只剩 `diagnose()` 一条**）。判据依据来自现有 KDoc 自述：整个 `StackLocator` 里唯一「与 logLevel 无关」的输出就是这一条——按此判「哪些该静默」比按标签名猜可靠。
- **诊断能力零损失**：`diagnose()`（`logLevel=info`）本就输出 `entry=` + pool 帧，是唯一诊断出口；产线参数由 `AgentProtocol.agentArgs(port, logLevel="warn", stackMaxFrames)` 构造，要排障改 attach 参数即可。
- **回归**：`StackLocatorCacheStalenessTest` 用例⑤由「warn 档打一条摘要」**翻转为**「warn 档零输出（`sink.size()==0`）+ info 档有 `[T-SourceJumpFunnel]` 且 `[T-AgentSourceLocateStale]` 不得复活」；读数＝定位四套 20/20 绿（Staleness 5 / Diagnose 7 / SrcGenFrame 4 / ToolSite 4）+ IDE 侧 `LocatorSkipPrefixSyncTest`（扫源码型）6/6 绿；反向＝临时加回无条件打印 → **恰 1 红**（就是新用例，`expected:<0> but was:<194>`）。
- **同批第二笔（提交 `71c57329`）**：`WovenEvents` 首条事件取证行去 SQL 原文——`sqlHead=<前 80 字符>` 改 `sqlLen=<长度>`。该行用途只是证明「钩子在产」（与 IDE 侧「首条事件已到达」配对三分故障域），原文对判读无贡献，且**不过脱敏开关**（脱敏只作用于事件载荷），Statement 路径的 sql 可能含字面量。守卫＝`WovenEventsFirstFireDiagTest` 增 `sqlLen=15` 正断言 + 「不得含 `SELECT`/`FROM t`」负断言（反向加回 `sqlHead` 恰 1 红，断言消息里打出泄漏文本）；agent 全模块套件 29 类 / 155 用例 / 0 失败。**行本身保留**（价值在「有没有这条」而非内容）。
- **核过即结论（别重复劳动）**：`AgentMain` 的 `attach retransform` 行**已经是每 JVM 至多一行**——`install` 有两道幂等闸（`installed` 静态位 + `sqlvis.agent.active` 系统属性），两闸都在打印之前，且该属性全仓仅 AgentMain 自读自写、IDE 侧从不清除；无需另加去重。每个新 JVM（应用重启）各一行属预期。
- **其余打点留着别删**：`StatementRegistry` 登记盲区、`SqlHookCallbacks` fallback（首条 + 每百次汇总）、`SenderLoop` 协议告警——都是每 JVM 只出一条的一次性告警（多条还带 `AtomicBoolean.compareAndSet` 守卫）。
- **别被历史报告误导**：`docs/调研报告/20260927-0331-插件IDEA性能影响深度分析-调研报告.md` 里的「`ENTRY_MISMATCH_REPORTED` 有界 128」与行号是当时读数，属历史快照，不改它、也不该拿它当现状（**引用性能报告的行号/结构结论前先核对代码是否已变**）。

**Why:** 判断一条日志该不该输出，唯一可靠的依据是「有没有消费方」＋「触发条件在今天的代码里是不是仍然异常」——这条两头都已不成立，而它顶着「诊断」的名号很容易被当成有用信息保留。

**How to apply:** 用户报「控制台有这条日志，插件用到了吗」时：先在仓库搜标签找出处 → 判它打在**宿主应用**还是插件侧 → 读触发条件看前提是否已被后续任务推翻；确认无消费方再删，并同时翻转对应测试（别只删生产代码留一条钉旧行为的用例）。删完顺手 grep 同文件其余 `System.err`，区分「一次性告警（留）」与「每次执行/每方法条件（噪音）」。参见 [[project-pending-plans]]、[[pitfall-agent-capture-zero-events-diagnosis]]。
