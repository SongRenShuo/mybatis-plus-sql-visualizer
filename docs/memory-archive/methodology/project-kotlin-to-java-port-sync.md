---
name: project-kotlin-to-java-port-sync
description: feature/kotlin-to-java 端口分支的增量同步机制（.port-sync 锚点、手工翻译不合并、多子代理波次、四册
  union、八段提交链、两处结构性决策勿改）与 52 条实测坑——**最新在役状态（2026-11-20）：T-SyncK2JMaster180 已收官，锚点推进 cd1b94562、双仓已推、CI push-test 七腿绿 + gate 十三腿绿；下轮判已做一律以 .port-sync synced_master + origin/feature/kotlin-to-java 实际 tip 为准（不能只看本地 plan 文件名）；同步节奏=只在发行 tag 冻结同步（跟版触发点挂 T-ReleaseChecklist）**
metadata:
  node_type: memory
  type: project
  originSessionId: sess_77c44408-0ded-4362-aa0e-978eb4baf417
---

# feature/kotlin-to-java 端口分支同步机制（2026-09-19 T-SyncK2JMaster92/309 实测）

> 🆕 **2026-11-20 状态订正（本条覆盖下文所有「在役轮」旧口径）**：
> **T-SyncK2JMaster180 已收官**——master `906039f29→cd1b94562`（131 提交），三车道并行
> （主控 + 子代理车道B 38 件 log/mcp/util/gutter + 子代理车道A2 8 件 standalone 族），
> `.port-sync synced_master=cd1b94562`，双仓已推。门禁**用户指定走 CI**：push-test
> run 44644780735 七腿绿；build-plugin gate run 44648719640 十三腿绿（verify 243/253/262
> 全 Compatible、zip 8,762,387 bytes、C1~C9 全 OK）。**下轮判「某轮是否已做」一律以
> `.port-sync synced_master` + `origin/feature/kotlin-to-java` 实际 tip 为准。**
> 本轮新增四条坑（49~52，见下方坑表）：①共享工作树 bare amend 会把**他人已提交笔挤离链**
> （不只是吞暂存）——修复后必须用「游离对象树 ↔ 暂存区」blob 哈希对证再重落；②根级散件
> delta（`gradle/`、根级 md、`.agents/`）必须单独扫，漏扫会让 gate build 腿
> `check-change-notes` C4/C5 红；③k2j 的源 tool 类是 Java ⇒ D239 壳无 `kotlin.Metadata`
> 可复制，McpToolsetShellFactoryTest 的 Metadata/suspend 断言须按等价 Java 形态改约；
> ④CI 两流水线都只跑单个 `:testShardN`，**不跑 `:sql-visualizer-agent:test`**（该腿只挂
> `testShards` 聚合）——agent 行为面必须本地补跑。
> 分叉处置与 179 轮坑详版＝归档 `docs/memory-archive/bug-fixes/project-k2j-178-divergence-and-179.md`。
> **下文历轮读数仍是历史事实，勿当作在役状态。**

k2j 是把 master 的 Kotlin 生产代码**手工翻译成 100% Java** 的端口分支（用户定案：**同步功能，不合并分支**）。**同步节奏＝「只在发行 tag 冻结同步」（2026-11-01 用户拍板，取代 20260927 的「里程碑冻结式/每版一同步」）**：跟版触发点**挂到发行流程**（T-ReleaseChecklist 增一步），**不再按 master HEAD 追**；达标判据＝**端口分支不落后于已发布版本**。理由：master 推进太快（2026-11-01 实测 k2j 落后 3284 笔历史、领先 627 笔端口，0.27 port 提交/笔，若按 HEAD 追会永远追不上）。检出在独立 worktree `F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-kotlin-to-java`；测试树是 .kt/.java 混放（.java 测试也在 `src/test/kotlin` 下，靠根 build.gradle.kts 的 `java.srcDir` 并入 Java 测试源集）。

**🆕20261031：用户派的同步任务已由本会话完成＝T-SyncK2JMaster175（锚点推进 afd3d091，八项门禁全绿收官，**已 push**：2026-11-02 核实 `origin/feature/kotlin-to-java` = `d56a6ee1` 与本地一致）**——若另有一路「闲时任务」后到，读 `.port-sync` 见 afd3d091 应判已完成勿重复。

## 同步机制

- **锚点文件 `.port-sync`**（仓库根）：`synced_master = <sha>` + `note`（本轮范围/内容/门禁读数全文）。下次同步只比对 `git diff <synced_master>..origin/master`。**每轮收官必推进**，note 重写为本轮记录。
- **不 merge**：master 的 .kt 绝不进生产树；共享文件（build.gradle.kts / plugin.xml / bundle / CHANGELOG / MEMORY / 变更记录）走**手工 union**。
- **波次作业**：生产按低层→捕获链→高层分三波、每波 3 个 general-purpose 子代理并行翻译（并发上限 3，见全局 AGENTS.md）；测试/文档各一批。子代理产出必有一次**中央编译收口**（跨批依赖在此暴露）。
- **提交链八段**（惯例）：C1 立项计划 → C2 构建链 → C3~C5 生产三波 → C6 测试移植 → C7 文档同步 → C8 收官（锚点推进 + 还原沙盒临时行 + 计划 §8 回填 + 变更记录台账行）。

## 翻译中的系统性坑（每轮必踩，按此预置）

1. **Kotlin 调用 Java 生产类的互操作族**（一轮可产生 2000+ 编译错）：具名实参禁用 → 全改位置实参；`object` 访问 → `.INSTANCE`；顶层函数/常量 → `XxxKt` 门面类；record 访问器**无 get 前缀**；`data class` 的 `copy()` 无 Java 对应（改手工重建）；泛型擦除下重载选择（`listOf(record)` 的 LUB 会推成 `Record & Interface` 交集，与 `List<Interface>` 不可赋值 → 显式标注元素类型）；Java record 实现 sealed 接口时 `listOf` 同坑。
2. **Kotlin 函数类型字段必须落 `Function0/Function1`**，不能落 `Supplier`/`LongSupplier`/`Predicate`——Kotlin 调用方按属性赋值 lambda 时对 Java SAM 接口不做转换（`Assignment type mismatch: '() -> Long' but 'LongSupplier!' was expected`）。
3. **受检异常透传**：master 的 Kotlin 侧 `McpExpectedError extends Exception` 可直接抛，Java 的 override 不能新增 `throws` → 用 `sneakyThrow`（擦除类型后抛出，运行时实例与平台按类型捕获语义不变）。
4. **私有字段名遮蔽**：Java 私有字段与 Kotlin 属性同名时，Kotlin 调用方按属性名读取会优先解析到字段 → 报「is private in ...」（实测 `FirstCaptureGuide.alreadyGuided`）→ 字段改名 `xxxState` + 保留 `getXxx()`。
5. **默认参数无对应**：Kotlin 默认参在 Java 必须落成显式重载；遗漏时测试调用点报「None of the following candidates is applicable」。
6. **守卫测试的扫描根**：master 守卫硬编码 `src/main/kotlin` + `.kt`，在 k2j 命中 0 文件、**断言恒真（静默假绿）**——必须逐类适配到 `src/main/java` + `.java`，并把 Kotlin 专有判据改写为 Java 等价形态（`init {}`→实例初始化块+构造器体、companion 常量→`static final`、`object` 单例→私有构造器工具类、`data class`→独立文件、`connection.errorStream`→`getErrorStream()`）。
7. **Kotlin elvis 左值为可空成员访问的误译**：`decodedExt?.source ?: UNKNOWN` 直译成 `decodedExt != null ? decodedExt.source() : UNKNOWN` 会漏内层 null 合并（`source()` 自身可空时落 null）。正确形态 `decodedExt != null && decodedExt.source() != null ? … : UNKNOWN`（由 `SqlLogHistoryRoundTripTest` 抓出）。
8. **类名/常量改名须全仓 grep 旧名**（T-SyncK2JMaster92 `mpsv_`→`sqlv_` + 工具类加 `SqlVisualizer` 前缀实测）：涉及 10 类改名 + `mcp-optional.xml`/`McpToolGate.TOOL_NAMES`/`@McpTool(name)`/bundle/marketplace/19 测试/`PluginXmlStructureGuardTest` 清单；平台「暴露工具」页分组名取类 simpleName（`ToolsetReflection_utilKt.asTools` 字节码实证）；非工具名语境的旧串（multipart boundary/线程名/临时目录/测试 urn）7 处**保留不改**。
9. **新枚举的常量产出点必须写限定形态**（T-SyncK2JMaster115 实测）：`EnumReachabilityGuardTest` 只按
   `EnumName.CONST` 限定形态统计产出点——Java 惯例的裸常量名（`return OBJECT;`，写在枚举自身方法里）
   无法静态归属，会被判「零产出/死常量」假违规。移植任何枚举时把 `return X;` 写成 `return EnumName.X;`。
10. **判测试红之前先确认测试真的跑了**（T-SyncK2JMaster115 两次险些误判）：共享 gradle 缓存被并行会话
   竞争时会出现 `Unable to delete directory 'transforms/<hash>'`、`Timeout waiting to lock Artifact
   transforms cache`、乃至缓存被删坏后的 `Cannot resolve 'product-info.json'`——这三种都会让 BUILD FAILED
   **而测试根本没执行**。看报告 XML 的 tests 计数与时间戳，不看 BUILD 行；遇这三种一律等待重试。
11. **`testDatabase` 的驱动种子链有静默跳过前置**（T-SyncK2JMaster115 实测）：`buildSrc/.../mpv-testing.gradle.kts`
   的 `doFirst` ① 从 **k2j 工作树的 runIde 沙盒**（回退 dev 工作树沙盒）复制 `jdbc-drivers.xml`——
   源不存在就**静默跳过**，随后 ④ `options/test-database-artifacts.xml` 无源可种 → `DbDriverPipelineTest`
   两例红（artifact 清单解析不到 `MySQL ConnectorJ@9.7.0`、种子文件未落盘）。本机该 xml 只存在于 **master
   工作树**的 runIde 沙盒（脚本不查那一处）。**清 `build/test-sandbox` 前先确认种子源在位**；缺了就
   把 master 工作树 runIde 沙盒的 `jdbc-drivers` 目录复制到 k2j 脚本期望路径，日志应出现
   `jdbc-drivers.xml pre-seeded` 与 `test-database-artifacts.xml seeded (options/)` 两行。
12. **Java 侧落地 kotlinx 序列化载体 / MCP 按名取参的硬前提**：见 [[java-kotlinx-serializer-platform-interop]]
   （Companion 三件套形态、`-parameters` 不可移除）。
13. **jsqlparser 5.3 静默 null**（T-SyncK2JMaster187 本地复现实证）：`CCJSqlParserUtil.parseStatements`
   同 JVM 内首败抛 JSQLParserException、**次败静默返回 null**——master 的 Kotlin 非空类型 intrinsic
   转抛被调用方 `catch (Exception)` fail-closed 接管，Java 直译丢这道判空即 NPE 下传。修法=解析出口
   `Objects.requireNonNull`（SqlAstParser）+ 各 seam 结果判空。
14. **`@Service` 轻服务类必须显式 `final`**：平台加载即校验（PluginException: Light service class ...
   must be final）；Kotlin class 隐式 final 所以 master 无感，翻译漏写一个 final 致 146 个测试连锁红
   （SqlSuppressRuleManager 实测，DataSourceSettings 同病）。
15. **测试桥接 suspend lambda 三面墙**（McpAuditGateTest 实证）：ToolBlock 里 `runBlocking { block() }`
   桥接下——①块内 `yield()` 的恢复派回创建方事件循环而创建方阻塞在内层 joinBlocking → **死锁挂死全量**
   （线程转储实证 Default worker 全空闲；换 Dispatchers.Default/去外层 runBlocking 均无效）；
   ②`CompletableDeferred.await()` 触发 K2 spill → `SpillingKt` NoClassDefFoundError（243 平台 stdlib
   遮蔽项目 stdlib）；③`delay()` 可跑但 DebugProbes 读挂起帧报 Debug metadata version mismatch（同根
   平台墙）→ 按 testDatabase 显式绿跳口径撞墙跳过。**定案=块内挂起点只用 delay+绿跳兜底**。
16. **守卫豁免/基线的 map 键口径=相对仓库根**（含 `src/main/java/` 前缀），写包相对路径永远 miss
   （ErrorPositionWiringGuardTest 实测）。
17. **union 三方合并的 tmp 文件名必须按册隔离**：交错复用曾把 docs/MEMORY.md 与 docs/变更记录.md 内容
   互换且带冲突标记入库（本轮 e2bfb8f 修复）。另：taskkill java 半截 transforms 目录用 PowerShell 强删 +
   `--no-configuration-cache` 跑一次触发重解包，否则报 Cannot resolve 'product-info.json'（坑 10 第三形态的处置）。
18. **三方合并的 current 一律取 git blob 不取工作树文件**（T-SyncK2JMaster70 实证两形态）：①工作树 CRLF
   vs 库内 LF 会把近乎相同的文件判成整文件伪冲突（hqlalias 从第 1 行冲突起）；②作业期间并行会话在
   同分支落提交后（如 K2J 尾款清偿 5f1487f/dab3fa8），以旧锚点 blob 为 current 的合并稿回写会**静默抹掉
   对方已提交改动**（bannedapi 基线归零 5→0 曾差点被抹回 5）——开工时与回写前各查一次 `git log` 分支
   是否前进，current 取 `git show HEAD:<file>`；对方改动在 current 侧时合并保真，或导出其 diff 补丁叠到
   已解决稿上（git apply 实测干净）。
19. **Kotlin 具名默认参构造重载在 Java 侧可能因泛型擦除同疑符编译红**（TableInfo 实证）：master
   `TableInfo(..., compositeIdColumns = x)` 想落成 `List<String>` 新重载，与既有 `List<AssociationInfo>`
   七参重载擦除后同签名→「名称冲突」。修法=放弃重载、按既有跨轨调用形态直呼 22 参规范构造器（JpaEntityResolver:187 同款）。
20. **Kotlin 测试直取件访问 Java boolean 字段用 `.isXxx` 不是 `.xxx`**：Kotlin 从 Java `isEmbedded()`
   合成的属性名是 `isEmbedded`（is 前缀不截断），裸 `.embedded` 解析到私有字段报 Cannot access
   field（EntityResolverEmbeddedTest/JpaEntityResolverMappingDeepTest 共 6 处）。
21. **tail 管道假绿（5b89150 同款，Master29 二度复现且连咬三轮）**：`./gradlew xx | tail -N` 的退出码是
   tail 的——compileJava/compileTestKotlin/test 三轮「exit 0」全是假绿，真值复验暴露 1 生产编译错+3 互操作
   错且错误代码已被提交。**gradle 真实退出码一律 `; echo EXIT=${PIPESTATUS[0]}` 取值**，判绿须 BUILD
   SUCCESSFUL 行+报告 XML 计数双证。
22. **Kotlin 属性初始化器引用主构造参数 → Java 必须构造器内装配**（attachFallbackNotifier 实证）：
   Kotlin 属性初始化器读主构造参数合法（语言保证），Java 字段初始化器先于构造器体执行，lambda 引用
   空白 final 字段直接编译红「可能尚未初始化」——字段改纯声明+lambda 移入构造器赋值之后。
23. **「直取≠免适配」**：直取测试件固定自查项必须含 Kotlin→Java 互操作形态 grep（具名实参/record 解构/
   函数式接口**变量**赋值）——字面 lambda 赋 Java 函数式接口走 setter SAM 转换合法，函数类型**变量**赋值
   不做转换须显式 `java.util.function.Xxx { … }` 构造（Master29 漏检 13 处：JpaSqlLiteralSafetyTest 具名
   实参 12 处+record 解构、AgentPremainConsentTest Supplier 1 处）；源码扫描根检查不覆盖这些。
24. **fatal 守卫三层判定、单次只报首个失配**（BannedApiSourceScanTest）：①fatalPassthroughGuardedFiles
   逐文件判定数→②同清单下一文件→③fatalCatchSiteTotalBaseline 总量——基线登记以守卫实测为准走完，
   grep 行计数对账不能预判（判定口径≠行计数，Master29 预判两次失灵）；判别力经连环红充分实证。
25. **互操作构造点扫描必须同时覆盖 `.java` 与 `.kt` 测试树两形态**（Master31 实证，坑 23 的构造点变体）：
   生产模型类加字段扩构造器时，只 grep `new X(`（.java 树）会漏掉 .kt 测试树的位置实参构造 `X(`——
   master 侧 Kotlin 默认参让历史形态天然合法，Java 侧等价物=保留旧参量重载委托新规范构造器传空默认
   （PreviewResult 23 参重载恢复笔，SqlPreviewPanelStackDigestTest 23 参 compileTestKotlin 红 5 处）。
26. **agent 子项目 include 名与 projectDir 分离**（Master31 实测）：`settings.gradle.kts` include
   `:sql-visualizer-agent` 但 projectDir=`sub-projects/sql-visualizer-agent`——「UP-TO-DATE 先清
   build」须清真实 projectDir 下的 build；清错 `sql-visualizer-agent/build` 不报错白清一次。
27. **freetype 假失败家族**（三度复现：Master70→Master31）：testDatabase 首轮 3 例
   `UnsatisfiedLinkError: no freetype`（DataSourceSelector/DbConsole/ExecDoc 三 IntegrationTest）
   =transform 争用环境性假失败，处置恒定=复跑排除，不入代码修复面。

## 结构性决策（下轮改这些文件前必读，勿当缺陷「修正」回去）

1. **Java 侧 fatal 透传必须写 `throw (Error) t`**：master 的 `if (FatalErrors.isFatal(t)) throw t` 在 try 块含受检异常时不编译（javac 精确重抛分析 JLS 11.2.2 要求方法声明该受检异常，公开签名不能加 `throws`）。白名单三类全是 `Error` 子类，收窄零风险、重抛原对象不包装；守卫判定令牌是 `FatalErrors.isFatal(`，照过。
2. **fatal 守卫在 k2j 是两段式（非逐站点判定）**：master 规则「全部 `catch (…: Throwable)` 必须判 fatal 或登记豁免」按 Kotlin 树实测 74 处；k2j 的 Java 树把每个 `runCatching` 落成 try/catch，站点数演进 **597 → 615 → 636（T-SyncK2JMaster184）→ 660（T-SyncK2JMaster187，600 个 .java 实测）**，新增站点 master 侧同为 `runCatching` 形态、均只降级不覆盖 fatal 面。落地集 6 文件判定数精确相等（DataSourceSelector 16 / AgentManager 9〔Master29 +1=notifyAttachFallbackOnce〕 / AgentSession 3 / RunConfigurationProcessListener 8〔Master29 +1=backfill 外层〕 / McpDbExecutor 1 / SqlPreviewService 2）+ 未判定站点总量基线 **674**（Master70 轮 660→666；Master29 轮 666→674 净增+8=AgentManager 3/RunConfigurationProcessListener 5/LogStartupCapture 1，均 runCatching 同源降级）。守卫内已写移植注，勿删。尾款 `fatalUnwrapUnjudgedBaseline` **已清偿归零**（T-K2JTail5 三笔 5f1487f/dab3fa8/74393c9：DataSourceSelector 补 isFatal(cause) 判定+守卫基线 5→0；20261002 分支 grep 零命中亲证）。

27b. **Kotlin 具名参/默认参在 .kt 测试树里会被打成 JUnit3「假失败」**（Master90 实测两族）：①内联 lambda 落成
   `testXxx$lambda$N` 方法 → JUnit3「Test method isn't public」——抽成非 `test` 前缀的私有工厂
   （`noopCopy`/`noopClose`/`copyInto`/`closeFlagging`）；②Kotlin 具名实参调 Java 方法直接编译红
   （`Named arguments are not allowed`）——改位置实参，`State.copy(...)` 这类也按位置重排，往往要连改 4 轮。
28. **子代理「失败」≠ 工作没做**（Master90 三路子代理同时 `auth_unavailable` 掉线）：先审计工作树
   （`git status` + `git log` + 逐件比对冻结 blob），能救的按现场续完，不要重做。**但复活/半死的代理会
   回写旧形态覆盖你的改稿**（ClickPreviewTest 被写回 master 原样）——发现冲突先 `TaskStop` 再按冻结 blob
   重写；每批收口前 `git status` 复核。
29. **`HibernateNamingConfigProbeProjectTest` 这类 light fixture 测试不能「修」**（Master90）：子代理在冻结
   范围外加的工程级用例在 TempFileSystem 下 `LocalFileSystem` 遍历不可达，恒红——按冻结版本还原，别改生产。
30. **`SqlLogPanel` 级 UI 迁移的收口清单**（Master90，JBTabs + 停靠预览 + 排序入组）：JBTabs 用
   `addTab(TabInfo)`/`select(tab,false)` 取回 TabInfo 引用（`indexOfTab` 不可用）；排序按钮退役改
   `ActionGroup` → 测试断言改动作组 `currentSortLabel()`；停靠预览必须 `Disposer.register(this, dockedPreview)`
   否则 dispose 报「Editor hasn't been released」；测试缝（`getXxxForTest`）跟着改，勿留旧 getter。
31. **Java 箭头 switch 语句穷尽枚举≠明确赋值**（Master136 实测）：`val allowed = when(...)` 直译成
   switch 语句给每分支 `allowed = x` 编译红「可能尚未初始化变量」——javac 明确赋值分析不认可
   switch 语句穷尽性；必须改 **switch 表达式 + yield**（枚举新增值缺 case 编译期暴露的意图也保住）。
32. **`JBColor.namedColor` 无三参 (String,Color,Color) 重载**：只有 (String,JBColor)/(String,Color)
   两参；master Kotlin 三参形态落 `new JBColor(0x亮, 0x暗)`（树内既有先例同款）。
33. **侦察过滤器只扫 `src/main/kotlin` 会漏 master 侧本来就有 .java 的 delta**（Master136 实测漏掉
   SqlLogToolWindowFactory.java 预热接线 8 行）：侦察生产面 delta 必须**同时**扫
   `src/main/java`（master 侧混合树）。
34. **docs 直取刷新会误冲 k2j 专属索引行**（Master136 实测冲掉 9 条）：`docs/索引/开发计划.md` 的
   历轮 T-SyncK2J 登记行与 `索引变更记录.md` 台账行是 k2j 专属，master 版没有——直取后必须
   comm 对比恢复（ours 相对 theirs 独有且含 k2j 关键字的行），插回锚点行之后。
35. **Kotlin `by lazy` → Java record 无实例字段，用 WeakHashMap 侧表缓存**（Master136 实测，
   LogSqlEntry 三指纹：STATEMENT_TYPE_CACHE 先例形态）——纯函数每次现算在排序/筛选热路径
   实测 684ms 超预算 120ms；另 B2 批 6 条生产差距（缓存命中重映射/预览链方言解析/LogToSqlPanel
   闸+回执/主链方言闸请求/选表模板方言渲染器/SqlDiffer F61 千行降级）证明**翻译面也要按
   master commit 语义逐段核对**，不能只按文件名清单认领。
36. **共享工作树禁 `git commit --amend`，即便带 pathspec**（Master177 实证）：amend 的对象是
   **整个 HEAD 提交**，pathspec 拦不住——PluginUpdateRunner 补全笔误用 `commit --amend -- <file>`
   把恰好是 HEAD 的 DynamicInstallSupport 笔改写吞并；救法＝立即 `reset --soft HEAD^` 重落两笔
   干净提交。pathspec 限定只护「新提交卷走暂存区」，不护 amend 改写。
37. **Kotlin 具名实参落 Java 位置实参会漏「带默认值的槽位」**（Master177 实证）：PreviewResult
   39 参调用点按 master 具名实参清单翻译，漏了 threadName 默认参槽 → 38 实参对 39 形参不匹配；
   长构造器调用必须逐位对齐 k2j 承载构造器的形参表，不能按 master 的具名实参「少写默认参」。
38. **Kotlin 属性初始化器引用后声明字段在 Java 字段初始化序下编译红**（Master177 实证）：
   SqlLogPanel 的 countAccumulator 字段初始化器捕获构造器赋值的 final manager（声明在后）→
   「可能尚未初始化」；修法＝挪构造器体内在 manager 赋值之后建（lambda 捕获构造参数天然终态）。
   同族：catch(Throwable) 里 `throw e` 受检声明红 → 落件内 sneakyThrow（既有形态）。
39. **本地 `testClasses` 的 UP-TO-DATE 增量态会掩盖 CI 从头编译的测试树红**（Master177 实证）：
   177 轮生产面收官后本地 classes+testClasses 绿（compileTestKotlin UP-TO-DATE＝编译回避），
   CI 从头编译 compileTestKotlin 红 20 错（两文件）打脸。**API 面改动的推送门禁必须加
   `compileTestKotlin --rerun-tasks` 验真**；「本地编译绿」在增量态下不构成推送依据。
40. **内嵌 `\n` 的多行源码锚点必然「本地绿 / CI 红」**（Master177 178 轮实证）：
   `.gitattributes` 是 `* text=auto eol=crlf` → CI 检出 CRLF，而本地工作树文件常为 LF。
   源码切片型普查测试（`sourceSlice(src, "public static void x(\n            @NotNull ...", ...)`）
   在 LF 下命中、CRLF 下必报 `missing source marker`。**判据**：本地绿而 CI 报 missing marker
   ＝先怀疑行尾，不是代码差异。修法＝起锚改单行前缀；**验证法**＝把目标源文件临时转 CRLF
   （python 读字节 replace）再跑该类，改前必红、改后必绿，跑完转回 LF。
41. **CI 只给类名+行号、隔离跑又不复现时，用「整片复现法」**（Master177 178 轮实证）：
   `./gradlew testShardN -PgifRecord=false -PtestShardExcludeClasses=<CI 同款> -PagentTestExclude=<CI 同款>`，
   XML 报告（build/test-results/testShardN/TEST-*.xml）里有完整断言原文——顺序/并发相关的红
   只有整片能复现。注意**本地跑整片会多出 CI 没有的红**：文档站守卫（DialectDocTableGuard）
   读的是独立兄弟仓 `mybatis-plus-sql-visualizer-docs`，CI 无该仓故绿；判红前先看该红是否依赖兄弟仓。
42. **端口翻译会静默反转布尔条件**（Master177 178 轮实证）：`ParamHistoryCache.clearPersistedHistory`
   把 master 的 `if (app != null && !app.isUnitTestMode) stateWrite.getOrThrow()` 译成
   `if (app == null || !isUnitTestMode()) { throw … }`——headless 下语义完全相反，19 例 NPE。
   **对策**：含 `&&`/`||` 与 `== null` 的条件逐条与 master 原文对照，不要「凭语义重写」。
43. **workflow_dispatch 的 job 定义永远取自 dispatch ref 的 workflow 文件**（Master177 178 轮 gate
   实证）：`-f branch=<分支>` 只改各 job 的 checkout，不改 matrix/任务名——端口分支自带专属门禁
   文件时 gate 必须 `ref=<分支>` 派发，「借 master 文件 + branch 参数」结构性不可行。
44. **buildSrc 选择性移植的漏项会在 CI 兼容验证腿暴露**（Master177 178 轮 gate 实证）：
   master 在 T-CiMatrix 把 `OVERRIDE_ONLY_API_USAGES` 移出 verifyPlugin 失败集，k2j 未跟 →
   gate 的 verifyplugin/verify×3/marketplace（各自前置 verifyPlugin 预热步）全死于该等级
   （唯一命中＝ChooseDataSourceTakeoverGroup.delegateChildren 调 ActionGroup.getChildren(e)）。
   豁免清单/基线文件同 blob 不代表 buildSrc 逻辑同构——**选择性移植后须 grep master 该文件的
   全部 hunk 逐条核对**，尤其 failureLevel/description 级别的语义段。
45. **对抗 CI-only 时序 flake 不如消除时序**（179 轮 `McpSourceLocatorRenderAtLineTest` 实证）：长分片下写 sqlMap 触发 dumb，索引查询抛 `IndexNotReadyException`→空锚 `SOURCE_NOT_FOUND`；接缝自清/addSqlMap 机制切换/`FileBasedIndex.ensureUpToDate`/EDT-pump 等 dumb 全无效，`waitForSmartMode()` 在 EDT 测试线程**挂死**（CI 卡 17+ 分钟）。根治＝用链路自带 `lookupOverrideForTest` 测试缝从刚建 PSI 直接提供确定性 id 锚点（按 `namespace.id` 取裸 id 匹配），tearDown 复位——测试对 dumb/索引时序完全免疫。写 CI 诊断时也**不要直调索引查询**（dumb 下抛 IndexNotReady 盖住真因；grep 索引登记表判「索引在不在」即可）。
46. **test(N) 步骤超时会吞掉该片的全部失败＋冷沙盒必触发 VfsRootAccess**（179 轮 `test(5)` 31m2x 撞 30 分钟超时实证）：①真红被超时吞——用 `dev-support/test-shard-replay.py`（按入库权重离线复算分片，打印行与 CI 逐字一致）拿到该片的类清单本地整片跑；②超时独立成因＝`plugin.xml` 的 `<standardResource>`（iBATIS DTD）令插件自身 jar 进索引根，测试沙盒 `plugins_<任务>/…jar` 不在 `VfsRootAccess` 放行集合 ⇒ 冷沙盒首建索引抛 `VfsRootAccessNotAllowedError` → 扫描中断 → dumb 不退 → EDT 索引等待自旋。修＝测试任务 `environment("NO_FS_ROOTS_ACCESS_CHECK","1")`（平台官方逃生门）。**热沙盒不触发**（持久化索引已有该根）——判「分片绿」必须冷沙盒复跑：挪走 `build/test-sandbox/<片>/system_<任务>` 强制重建索引。
47. **备份支线整树复用必须挑「当初 compileJava 绿」的时点**（179 轮实证）：备份支线各时点生产树自洽性不同（起点 `c35d84313` compileJava 绿、末态/中途点 110+ 错）；`git checkout <ref> -- <dir>` **不会删除** origin 有而该 ref 没有的文件 → 残留 12~14 个重复类，必须按 tree diff 显式 `git rm`；混用 origin 与备份的 M 文件=174 错不一致集。另：具名实参批量转换脚本曾有 bug——把 `kind == Xxx` 的 `==` 误判成具名实参 `=`，用前必 dry-run 复核。
48. **`src/test/java`（非 kotlin）也在移植扫描盲区**（179 续修实证）：`PlatformSignatureCrossVersionTest` 漏移植 T-DynUpdate263 的「卸载预检能力族」整文件——「选择性移植后 grep master 该文件全部 hunk」（坑 44）的扫描清单要同时含 `src/test/java`；姊妹面 Mcp/Acp 两个跨版本签名测试同批横审。

## 历轮实测读数

- **T-SyncK2JMaster176（2026-11-03 收官**并 push 双仓**，锚点 afd3d091→102795a0，48 提交，tip aa004fab=origin/github 一致、欠推 0）**：用户指令=同步功能不合并分支+先计划后实施+多子代理并发写集不冲突；**11-03 二轮指令收紧门禁=只跑 testShards+agent+buildPlugin，verifyGate/testExternal/testDatabase 裁掉**。生产 9 件 .kt 三子代理并发翻译——A1 execute 族 4 件（新件 ChooseDataSourceTakeover.java 438 行嵌套 Group/Light Service host；262 读锁 ReadAction.compute(Computable) 交集选型【计划定案勿改回 WIRA】；四+三处 abortPrepareGate 结算门；三态归因/锁反转重写/T-ResultReclaimGuard 回收守卫；清理 Master309 时代 projectExecFile 过时三参重载）；A2 ui 族 5 件（switchDataSourceTo/activePreviewPanel 接缝契约、saveDocument 进写命令块、showStatusWithActions 双蓝字、pageLimit==null COUNT 闸；PreviewDataSourceActionHost 落嵌套类 A2 自愈引用）；A3 构建链+直取面 11 件全直取（buildSrc 4 T-ReleasePerf11+agent+bundle+版本三件套 2026.11.2；抽查确认 lombok/kotlin-optional.xml 两处 k2j 专属行未冲掉）。docs 23 件直取+两册台账三方并集（变更记录=master 11-02 发行行+k2j 三行；索引=k2j 两行置顶+master 五行）。测试 10 件（B1 83/83/0+B2 45/45/0；嵌套限定适配；T4 删 k2j 遗留过时断言「放行态先回执 BLOCKED」）。**收口两红**：①中央编译接缝 @NotNull import ×5（javac 结构预检无 classpath 测不出符号缺失）；②testShards 门禁暴露 UpdateSectionTest 竞态容忍历轮漏网（master 5dfcc9a3 锚点前已修、k2j Java 承载件未跟，c1ce078b 补译两可写法）——**不在 delta 表内的锚点前修复也会被全量门禁抓出来**。**fatal 基线三处实测重登 940→957/514→529/940→957**（17 处新增 catch(Throwable) 中 2 处落进落地判定文件——镜像基线禁按 +17 预判，守卫实测 +15）。**门禁三项全绿**：testShards 5 片 **7996/0/0/14**（18m19s）+agent **240/0/0/1**+buildPlugin **2026.11.2.zip 8,044,378 字节 sha256=14d2db02…**。**环境坑（下轮必读）**：火绒 HipsDaemon 内核锁死 ~/.gradle transforms 的 ideaIU jbr 目录（handle.exe 全盘无句柄、rm/rename/robocopy 全拒、daemon --stop 无效）→ **绕行=GRADLE_USER_HOME=F:/gradle-home-badlock-workaround + junction 共享缓存**——**【2026-11-03 结案：火绒退出后锁目录一把删除、默认缓存家 --stop daemon 触发重解包后恢复（Cannot resolve 'product-info.json' 为登记在实体没的已知形态），GRADLE_USER_HOME 前缀不再需要，绕行目录 164MB 可清理】**；**testFast 快桶 filter 白名单不含引用 com.intellij 的测试类**（--tests 求交集报 No tests found），平台测试定向走默认 test 桶（B1/B2 实证）。事务无事故，pathspec 纪律全程零互卷。

- **T-SyncK2JMaster175（2026-10-31 收官，锚点 17be6319→afd3d091，175 提交/309 文件，tip d56a6ee1 未 push）**：用户指令=同步功能不合并分支+先计划后实施+全量测试+构建校验+多子代理并发写集不冲突。生产 60 件 .kt 三子代理并发（A1 方言推断 17：三新方言+ParserDefinitions 拆五文件〔EP 顶层 FQCN 单 public 类限制〕+PreviewDialectResolver/ProjectDialectEvidence；A2 日志采集 24：LogSqlEntry 23 参构造器/视口锚定/CaptureActivityFallback+AgentAttachReport 新件；A3 UI-MCP-设置 21：261 过滤器契约 FilterForm 内嵌/嵌套标签闭合/gutter 让位门）；agent 子项目 33 件**与锚点零差异实证整件直取**；资源 5（bundle +26 键直取、marketplace 复查为落后行非专属行改直取）；构建链（版本 2026.10.31、build.gradle.kts 双增量打进保 k2j 专属面、libs.versions 并集保 lombok、mpv-testing 实为零差异直取）；docs/record/.agents 129+两册台账三方并集（变更记录 +23/索引 +44）；测试 55 件（B1 25+B2 30，两守卫扫描根迁 src/main/java，GUARD_CLASSES 登三新守卫）。收口：编译接缝九处（PreviewSourceContext 删字段四处陈旧调用点/ApplicationManager→Application/isDispatchThread 括号/LogSqlEntry 委托链直指 23 参）+生产缺口一处（**normalizeProfileToken 可选组 group(2) null——Kotlin groupValues 空串 vs Java null 新坑**）。fatal 基线三处实测重登 912→940/489→514/豁免 16→19。门禁八项：testShards 5 片 **7919/0/0/9**（17m19s，726 类；与 master 8525 差 606 例=在册测试语料分歧不扩面）+agent **240/0/1**+testExternal **42/0/0/1**+e2e **26/0**+**dialectExternalVerify 12 PASS/1 SKIP/0 FAIL**（14m39s，SKIP=官方 openGauss 无建表权限与 master 同型）+verifyGate 三 Compatible（243=5+37+50、253=7+48+48、262=8+123+48）+buildPlugin 8,023,548 字节 sha256=b12ae538…；testDatabase docker DOWN 受限。事故两笔：sed 少写 cd 台账合并稿误写主仓（立即 checkout -- 恢复）；一轮工具调用流损坏（全未执行实测无损）。**承载偏差九处实录在计划 §8**（FilterForm/buildStackPopupTitle 内嵌、EntrySourceMatcher→LogEntryPreviewOpener、DialectInference 增量落 UrlSubprotocolDialects 等——下轮映射表沿用）。

- **T-SyncK2JMaster136（进行中，2026-10-28 开工，D 波门禁未跑未收官）**：用户指令=同步功能不合并分支+先计划后实施+全量测试+构建校验+多子代理并行。范围=锚点 `ed5005d4`→master tip `17be6319`（136 提交=收编中断的 Master47 半程 47 笔+新段 89 笔；上轮 Master47 只留 staged docs/record 直取半成品+1 件 EmbeddedColumnNamingResolver 在途翻译，遗产笔 `5625a105` 收编、在途件交 A3 核对续完）。功能族=日志头部行族（Rail 中间态撤轨+DDL 着色+920ec3be 恢复回调+PerfSweep27-01 静态片段缓存）/执行方言放行（执行+预览两入口，UNKNOWN 仍拦）/JPA 宿主级联/Mapper Java↔XML 双向跳转（新功能，2 EP）/自研 SQL 高亮器+SqlDialectMappingPrewarm（S1~S3）/增强捕获 CCE 修复族（agent 子项目 21 件直取）/PerfSweep27 四券/版本转正 2026.10.28。波次 0→A 三批 33 件翻译（A1 log 12/A2 execute 高亮 11/A3 psi gutter mcp 8+MpvsIcons 补漏）→中央编译（3 接缝修复 `64b343b6`：switch 表达式/JBColor 两参/枚举穷尽测试）→B 波两批 38 件测试（B1 21 件 11 笔、B2 17 件 8 笔）→**B1 定向抓出 5 处生产漏译**（三指纹 lazy 侧表缓存/ViewportWidth 包装/ClearAction 图标+onClear/pd 行 provenance 条件，`0ee44d6b`）→**B2 登记 6 条生产差距**（断言注释留档）→C 波补译（差距 1~5 四笔 `5671f256`~`e2495b6e`+差距 6 掉线现场续完 `3f05540c`）。主控直做：C2 构建链/C7 docs 184 件全形态直取+56 件历轮分歧对齐+6 孤儿清理/两册 union（MEMORY 取瘦身版+变更记录三方零冲突+**恢复 9 条被冲 k2j 索引行**）/bundle 整册直取（k2j 2 死键弃：degradedPsi 被 master 拆三键）/plugin.xml/agent 21 件/盲区件 SqlLogToolWindowFactory 补译（坑 33）/全量对账补漏。事故：A1 误吃并行暂存 146 文件被 reset 重建（pathspec 提交纪律）；A3 卷入 MEMORY.md 4 秒窗（被 C7 后续覆盖闭环）；C 波代理 off-peak 超时掉线（差距 6 半成品经审计续完）。fatal 基线待重登（grep 计数 918 vs 基线 888，守卫实测为准）。**剩余：B1 五件读数复跑+守卫重登→D 波 testShards 5 片+agent+testExternal（用户指示 Docker 跳过登记）+verifyGate+buildPlugin→收官锚点推进**。

- **T-SyncK2JMaster90**（2026-10-18，锚点 **3730a927→d7cdfb8f**，90 提交/164 文件/+13,436−3,750；用户指令=同步功能不合并分支+先计划后实施+全量测试+构建校验）：生产 48 .kt（42 改+6 新）全翻译——L0 日志基础模型（`PluginSettings` 新设置/`LogSqlEntry` 21 组件 + `CaptureProvenance` 归因/语义片段缓存/`TailFollowState`/高亮统一键）；L1 O-147 捕获链全链（Buffer 保留实例索引+`mergeDuplicateEntry` 同桶融合/接管沿 `rebuildDedupeIndexAfterHandoff` 5s 新鲜键保留/`pv` 键落盘/桥双通道打标/JumpOps MissingSource 轻提示/`AgentManager` 回落诊断 + agent 子项目 `WovenEvents`）；P1 依赖库实体后台扫描 + `ConvertSqlToJavaAction`；P2 模块作用域实体解析闭环（`EntityClassResolver` 消歧 fail-closed/`EntityAliasSweep`/`JpaQueryEntityLookup`）；L2 日志 UI（JBTabs 迁移/排序入动作组方案 A/停靠预览宿主/尾随真实输入事件归因/`CommunityDialog`）；主控直修 T-PrewarmWilDeadlock（`DataSourceSelector` 预热 30s 预算 + BGT 裸 refresh，坑见下）+ 调用栈折叠投影（`StackDigestItem`/`StackFramesNode`/`StackFramesProjection` + 树形弹层单击打开）+ 新守卫 `SyncRefreshWriteIntentGuardTest`（Java 语法反向验证）。测试 43 件（14 新+28 改，**7 件 Java 承载禁恢复同名 .kt**）。**fatal 基线重登**：Selector 1→2、总 777→763、未判定 428→423（两守卫类同步，坑 24）。门禁：三类编译 EXIT=0；**testShards --no-configuration-cache 7263/2/0/skip9**，2 红=`DataSourceJdbcSmokeTest` **环境限制**（`dbx_test@114.66.55.245` 数据源 2026-10-18 12:43 由他会话经 dbx 写入共享 demo 仓 `.idea/dataSources.xml`，密码在 IDE 密钥库、XML 无 password 节点 → 回退 root 认证失败；该测试文件冻结区间零改动、demo 仓不在同步范围，两次复跑同形态——**别改生产代码**）；agent test 绿；**testDatabase 未跑（docker daemon DOWN）**；verifyGate 三目标 Compatible（243=4+28+48、253=6+36+46、262=7+101+46）；buildPlugin `2026.10.16.zip` 7,393,428 字节 sha256 `c958b59d…f490`。提交链 15 笔 `c635e57a`→`6a61fcc7`→`cde80420`（锚点+台账+计划回填收官），**未 push**。作业事故：三路子代理配额掉线经现场审计续完；L2 代理复活回写冲突一次（坑 28）。
- **T-SyncK2JMaster82（2026-10-25，锚点 002d929f→ed5005d4，82 提交/101 文件/+10,952−633，闲时任务 offpeak-ab09a5e0 执行）**：用户指令=同步功能不合并分支+先计划后实施+全量测试+构建校验+多子代理并行。五功能族（explain 取源换源修复族/设置搜索/JPA 影子实体/premain 挂死/日志 BGT+模块级 last-used）波次 A 三路+波次 B 两路+主控收口；**B2 基线盘点发现并补齐 k2j 缺失的 1a1cf724 起整条 explain 旁路链**；全量门禁暴露四处历轮漏配测试（InjectionGate/UnknownParamGate/ConsoleHost/TopRowLayout）与三处生产接线漏译（currentDialect 走 effectiveDialect/showResult 补 adopt+syncPreviewDialectMapping）均补齐。fatal 基线 852→888（776 .java）+SqlPreviewPanelExecutionKt 入落地集=2+镜像 456→471/852→888。门禁 testShards **7471/2/0/skip8**（两败=dbx_test 环境限制）+agent 162/0+testExternal 40/0/1+testDatabase 受限（docker DOWN）+verifyGate 三目标 Compatible（verifier 下载 0B 外迁 home 生效）+buildPlugin 2026.10.23.zip 7,886,930 字节。提交链 24 笔 1dde5e0a→d763c7bb，未 push；台账补登上轮 Master496 漏账行。
- **下一轮基线**：锚点 `afd3d091`（2026-10-31）；开工实测 `git rev-list --count afd3d091..master` 增量。⚠️ GLM-5.3 全系不在闲时允许模型清单（OffPeakCreate 只能默认允许模型）。

- **T-SyncK2JMaster104（进行中，2026-10-14 开工）**：用户指令=同步功能不合并分支+先计划后实施+全量测试+构建校验（verifyGate/buildPlugin 中段用户指令跳过）。范围=锚点 `3dc5f87`→本地 master tip `3730a927`（104 提交/289 文件）。功能族=T-XmlGap W1~W8 XML 高亮补全族/T-DialectQuoteWarn/T-HqlBufConcat+HelperReturn/T-EmbeddedColPrefix/★A47~A49 执行面/T-PerfSweep25 在售面/发行面二次同步。生产 80 件 .kt 三波翻译（波A 31/波B 22/波C 27，共 13 笔提交）+测试 59 件（39 直取+20 适配，4 笔）+docs 74 直取+11 改名+台账三册 union（2 笔）。**修复笔**：SqlStringConcatenator javadoc 字面 `*/` 提前终止注释级联 100 错→修；PerfContext/DialectAwarePerfRule/ResultMapColumnCompletionMemo 拆独立文件（Java 一文件一公开类）；fatal 基线两守卫同步重登（ConsoleKt 7→8、ResultsKt 14→15、总基线 730→777、未落地未豁免 392→428）；shard2 尾差两批（SqlTemplateErrorNotificationTest JUnit3 误扫 lambda、SqlPreviewPanelDiagramStatementTest 断言页签存在性改判据）。门禁：compileJava/compileTestKotlin 双绿→testShards **7258/0/0/9**（651 类入场）绿→agent 子项目 test 绿→testDatabase 因 Docker Desktop Linux engine 未就绪登记受限（跳过 verifyGate/buildPlugin 按用户指令）。锚点推进/计划 §8 回填/并行表注销待收官。提交链 C1 ff6d7f37→C2 70cd5b5d→生产波 85a98ce6~d6e9e98b+faa895a6→编译收口 105d167c→测试 06043eaf~7dbf3c5c→C7 b289e70b→fatal 06d7fe5f→shard2 d66e8ac3→BannedApiScanRule ee24b035。
- **T-SyncK2JMaster104（进行中，2026-10-14 开工）**：用户指令=同步功能不合并分支+先计划后实施+全量测试+构建校验（verifyGate/buildPlugin 中段用户指令跳过）。范围=锚点 `3dc5f87`→本地 master tip `3730a927`（104 提交/289 文件）。功能族=T-XmlGap W1~W8 XML 高亮补全族/T-DialectQuoteWarn/T-HqlBufConcat+HelperReturn/T-EmbeddedColPrefix/★A47~A49 执行面/T-PerfSweep25 在售面/发行面二次同步。生产 80 件 .kt 三波翻译（波A 31/波B 22/波C 27，共 13 笔提交）+测试 59 件（39 直取+20 适配，4 笔）+docs 74 直取+11 改名+台账三册 union（2 笔）。**修复笔**：SqlStringConcatenator javadoc 字面 `*/` 提前终止注释级联 100 错→修；PerfContext/DialectAwarePerfRule/ResultMapColumnCompletionMemo 拆独立文件（Java 一文件一公开类）；fatal 基线两守卫同步重登（ConsoleKt 7→8、ResultsKt 14→15、总基线 730→777、未落地未豁免 392→428）；shard2 尾差两批（SqlTemplateErrorNotificationTest JUnit3 误扫 lambda、SqlPreviewPanelDiagramStatementTest 断言页签存在性改判据）。门禁：compileJava/compileTestKotlin 双绿→testShards **7258/0/0/9**（651 类入场）绿→agent 子项目 test 绿→testDatabase 因 Docker Desktop Linux engine 未就绪登记受限（跳过 verifyGate/buildPlugin 按用户指令）。锚点推进/计划 §8 回填/并行表注销待收官。提交链 C1 ff6d7f37→C2 70cd5b5d→生产波 85a98ce6~d6e9e98b+faa895a6→编译收口 105d167c→测试 06043eaf~7dbf3c5c→C7 b289e70b→fatal 06d7fe5f→shard2 d66e8ac3→BannedApiScanRule ee24b035。
- **T-SyncK2JMaster31**（2026-10-07，锚点 **0148a5f→8d9a718**，31 提交=origin/master 与本地零债；用户指令=同步功能不合并分支+先计划后实施+全量测试+构建校验）：**两功能族+发行面+docs 轮**——T-SqlLogPerf log 族生产 5 件（LogPerfProbe 新建〔object→final 工具类+measure 双静态重载，internal inline→普通方法〕/解析单遍化/惰性重读+滚动追加 appendPendingForTest 缝/滚动到底部+尾部跟随+重建链补完/dedupeKey O(1) 索引六面）+T-JpaParamOrder F1~F6+复合词误报修复 jpa/ui 族 6 件+跨文件最小适配 3 处（HqlQueryInfo +duplicateParamNames、LogEntryPreviewRecognizerKt/XmlPreviewService 25 参构造点）+测试 6 件（3 新建直取其中 1 件 8 处互操作适配+HelpDialogTest 6→7 直取+2 union）+资源 6 件直取+docs 25 件直取+MEMORY/变更记录合并 rc=0（k2j 专属 8+19 行存活；ledger 4 行 9 月旧差异=分支基线固有维持现状）。三波子代理并行+主控中央收口。**修复笔=PreviewResult 23 参重载恢复**（坑 25）。fatal 站点零新增 674 维持；backfillSources 与 unresolvedParams 并存实证；LogPerfProbe 调用点 4 处无溢出。门禁 **testShards 6202/0/0/9 一次绿（5 片 1197/1321/1194/1375/1075，+56=新增测试，skip 9 回基线）+testExternal 40/0/1+agent 93/0（清 sub-projects build 真跑，坑 26）+verifyGate 零漂移+buildPlugin 2026.10.7.zip 6,858,569 字节+testDatabase 复跑全绿 10/0/0/0（freetype 假失败三度复现，坑 27）**。提交链七段 dcd6d29→b987fe3，已 push 零债。
- **T-SyncK2JMaster29**（2026-10-06，锚点 **4432849→0148a5f**，30 提交=origin/master 与本地零债〔收官复核 master 前进 1 笔纯 docs 补吸收后钉新 tip，坑 18「回写前再查」实证命中〕；用户指令=同步功能不合并分支+先计划后实施+全量测试+构建校验）：**首个大生产码轮**（与上轮全 docs 相反）——生产 25 .kt（889+/171-，新建 3=JpaSqlLiteralMasking/HqlEntityNameExtractor/TinyClassFileWriter）+测试 22 件（13 直取+1 守卫适配+9 union，新建 5）+构建链删 asm 依赖+docs 21 件；七功能族=增强捕获确认族（AgentManager +255 R1~R3 叠加）/JPA 字面量安全族/HQL UPDATE 提取族/MCP ASM 修复族（shellBytes 换 TinyClassFileWriter+mcp 包零 asm 引用，ASM 守卫反向验证双读数=探针 4 测 1 败精确点名/还原 4-0）/MCP 走查收口族/UI 拖拽分栏/发行 docs 面。三波子代理并行（14/4/7 互不相交）+中央编译收口。**修复笔两笔+基线登记笔**（坑 21/22/23 全文）：attachFallbackNotifier 构造期装配+直取件互操作 13 处漏检+fatal 守卫三层连环（8→9/7→8/666→674，坑 24）。门禁 **testShards 6146/8/0/0（5 片 1359/1047/1112/1245/1383，+45 例在预期；skip 8=固定 docker 桶口径 daemon 关/活两轮稳定，-1 vs 基线 9 非确定性单例漂移如实登记）+testExternal 基线登记后全绿+agent 93/0+verifyGate 三目标零漂移（243=4+15+46、253=6+18+44、262=7+73+44）+buildPlugin 2026.10.6.zip 6,848,397 字节（无 asm jar，-105,725 与 master asm 移除同款）+testDatabase 全绿零 skip 5m11s（docker 主控补启后跑）**。收口代理只读 74 分钟两轮，run1 三起环境性事故（shard5 worker 病态索引挂起/mmap errno=1455/SenderLoopBackoff 假红）复跑排除。提交链十段 56a5654→a959898，已 push 零债。
- **T-SyncK2JMaster22**（2026-10-05，锚点 **4644eb1→4432849**，22 提交=origin/master 与本地零债；用户点名提前于 v2026.10.6 里程碑窗口）：**首个全 docs 轮**——生产码/测试/构建链零增量（name-status 全清单亲证仅 README+20 docs 文件），C2~C6 显式跳过、主控直做无子代理波；用户前提「主分支更新了多功能」实测勘正=功能增量在 dev（master..dev=210）非 master，按指令字面吸收 docs 增量不扩面。内容=调研报告 13（12 新增+十九轮 +1 勘误）+开发计划 5 新增+MEMORY.md +4 行精简台账+归档 README 2 行+README 4 行口径对齐（EXPLAIN 9 方言等，功能本体 Master187/Master70 轮已在役）。冲突解决三件：①MEMORY.md 三方合并零冲突（k2j 专属 8 行 byte-exact 存活=对 master blob 恰单向 +8 行）；②归档 README :30 行 k2j 残留 `mpsv_query_rows`（Master92 改名前旧文）裁决取 master 正名（归档正文两侧 grep 0/0 非专属内容）；③**弃目录级 checkout 改 21 delta 路径逐文件直取**——目录级 `git checkout master -- docs/` 会连带覆盖不在本轮 delta 但 k2j 侧有 16+ 条专属行的 docs/变更记录.md（新坑：直取清单只按 delta 路径走，目录级覆盖面=master 全树）。过程抓错一处：checkout 自动暂存 master 版 MEMORY 后漏重 add，staged blob 对比暴露后补 add。门禁 **testShards 6101/0/0/9（5 片+testExternal 40/0/1；skip 9 与上轮全等、+1 计数漂移与 docs-only 无因果面如实登记）+agent 20/93/0+verifyGate 三目标逐项持平（243=4+15+46、253=6+18+44、262=7+73+44）+buildPlugin 2026.10.6.zip+testDatabase 5m17s 绿**。沙盒临时行加注后因 testDatabase 驱动种子链取源 sandboxContainer（坑 11）在 testDatabase 前提前还原，未随提交入库。提交链三段 942f34e/f7eea8b/3f7134c，已 push 零债 tip 3f7134c。
- **T-K2JWalkMcp262 专项收官**（20261003~04，5 笔 `ba2730e`/`b096921`/`9c58548`/`67d8844`/`b892be6`，tip `b892be6` **已推与 origin 零债**〔20261004 二十二轮实测，「未推 8 笔」读数过期〕，用户令）：262 沙盒（IU-2026.2.1 `-PgifRecord=true`）MCP 活体补测——262 mcpServer 新形态要求 @McpTool 返回 @Serializable Properties，裸 String 被 returnTypeSchema 拒。**KW-262B 终版定案（经一次反转）＝master/在售版 262 活体正常无需修**：b096921 初判「master HEAD 同病＝在售版 262 用户 MCP 静默全失效」，67d8844 对测推翻——master 十工具注册+渲染活体全过（注册层差异=Kotlin suspend vs Java 非 suspend 方法形态），初判系过程读数；**`9c58548` McpToolTextResult 修复只属 k2j 轨**（Java 手写 KSerializer 三件套满足 Properties 硬要求，十工具签名 String→McpToolTextResult 体内零改，MCP 定向 173/0/0+262 沙盒活体 registered=10/端到端 OK），相对路径与 line 语义两小 bug 登记不修；`b892be6` 新守卫类登记收口（全量 testShards 6061/0/0）。WrapperCache JDK25 泛型解析冲突 `ba2730e` 已修（匿名子类裸 Entry 显式限定，两代编译器一致）；工作树净。
- **T-K2JWalk1 全功能沙盒走查**（20261002~03，锚点 4644eb1 冻结口径，tip `38de06c`→`2e6f30f` 走查六笔；连同 262 专项共 8 笔未 push 待用户指令）：k2j 活体运行面首次走查（runIde 三启，IU-2024.3.7.1 沙盒），33 项判据 28 过/2 不适用（O-88 折叠/O-95·O-96 绑定行/R30 三态=dev 独有未回流锚点，非移植缺陷）/2 结构性不适用（MCP 平台 Server 需 2025.2+，243 不加载，McpExpectedBridge 降级语义；V-K2 序列化活体同此转 262 专项）/1 环境受限（中文 IME 拦截合成键入致补全 autopopup 无法判定）。**抓出并修复 KW-1（SEVERE `Double release of editor`）**：跨工程切换残留预览弹窗+两面板先后持同一 editor；修复=①`SqlPreviewPanel.disposeCurrentEditorOnly` 加 `Editor.isDisposed()` 前置幂等（DisposalException 是 package-private 不可 catch——javap 亲证）②收口注册挂 `SqlPreviewDialog` 构造器自挂 project Disposer 树（**首版挂 SqlPreviewService 构造器被真机复测证伪**：gutter XML 链在 `ConvertToSqlAction.getService` 之前 return，服务整个会话可零实例化）；守卫测试三读数（绿→摘守卫红→绿）+活体两条 `[KW-1]` 日志实锤+修复后完整会话退出零 SEVERE 零 leak。**锚点判据口径修正=k2j 平行轨 master 提交不直接在场属构造使然，判据=锚点 ∈ master**（`merge-base --is-ancestor 4644eb1 origin/master`）。验收文档 `docs/验收文档/20261003-0050-T-K2JWalk1-*`；环境坑五条已收进 [[runide-demo-verify-workflow]]。
- **T-SyncK2JMaster70**（2026-10-01，锚点 **cb0ac14→4644eb1**，70 提交=本地 master tip 含 11 笔未推送）：主线=T-Embedded 嵌入识别族（SD @Embedded prefix 双轨判定/点路径覆写三级查找/MP 轨混合注解展平/派生查询伪列修复，生产 6 文件）+v2026.10.6 发行预先整理面+构建链六旋钮。生产 6 文件增量翻译（一波直译缩编：6 文件同族不满足三波×3 规模前提）；测试 12 件（直取 5+union 5+A 类 .java 增量 2）；CHANGELOG **整册直取**新先例（k2j 无专属行 grep 实证，master 已轮换旧账进发行分区）。门禁 **testShards 6100/0/0/9（5 片）+ testDatabase 复跑全绿（首轮 3 例 freetype=transform 争用家族假失败）+ agent 93/0 + buildPlugin 2026.10.6.zip + verifyGate 三目标 Compatible 与上轮逐项持平（零漂移：243=4+15+46、253=6+18+44、262=7+73+44）**。fatal 站点基线 660→666（守卫实测定案）。提交链 `e5c5929`→`efc70dc` 六段。已 push 与远端零债（20261002 精简轮 rev-list 实测，旧「未 push」口径过期）。
- **T-SyncK2JMaster187**（2026-09-27，锚点 **51a62a7→cb0ac14**，187 提交=本地 master tip 含 13 笔未推送）：主线=MCP 工具线全动态化（ASM 壳类 McpToolsetDynamicRegistrar+程序化注册+**mcpStub 桩集 3 删 6 增换血**+jar 字节码零 mcpserver 引用面）、T-MarketCompatProxy 反射桥族、T-SqlSuppress 屏蔽族五段、T-XmlInlineSql 内嵌识别族、T-ToolSiteBizFrame（bizJarPrefixes 严格四键 ACK）、T-PrefixValidate、identity 族整批直跑、方言信创族 OceanBase/openGauss、acp 行重构（ProviderImpl 删→Registrar 三件套）、发行 v2026.9.23 面。生产 19 新建翻译+58 增量+1 删（k2j 一拆多惯例实落超清单：OceanBase/OpenGauss 方言类、acp 三件套、McpGateFilterEpRegistrar）；测试 84 件（28+55+1，**4 件 log 测试 .java 增量合并**、3 件早轮 .java 与直取 .kt 同名冲突经严格子集核对后删）+agent 8 件逐字节（git hash-object 实证）；compileTestKotlin 首轮 204 错互操作尾款收口。门禁 **testShards 6087/0/0/9（4 片）+ testDatabase 10/0 + agent 93/0（=master 侧）+ buildPlugin 2026.9.23.zip + verifyGate 三目标 Compatible（243:4+15+46、253:6+18+44、262:7+73+44——for-removal/experimental 与上轮持平无漂移，deprecated +5/+5/+6 全归因 master 本轮新 API 面）**。提交链 `984e928`→`7c6792d` 十五段（含两册回写错位修复 e2bfb8f），**已 push 与其远端零债（20260928 精简轮实测，旧「未 push」口径过期）**。**首轮门禁 166 败/26 类六簇**：①`@Service` 非 final（146 败连锁，坑 14）；②jsqlparser 静默 null（坑 13）；③SettingsTruthTest 读 `.kt` 残留；④ErrorPositionWiring 豁免键口径（坑 16）；⑤SettingsReality prefix 白名单照 master b69bda8（t-testperf7）；⑥MultiHostInjector 表断言=簇①下游污染不修码。**最大发现=MCP 审计闸门桥接死锁**（坑 15，全量两度挂死）。

- **历轮一行账**（陷阱已入上文「翻译中的系统性坑」，读数详情走 git 与各轮计划/验收文档；20260929 第二十一次精简压缩）：**T-SyncK2JMaster309**（09-19，锚点 6f78eda，348 提交，MCP 全链/执行护栏/premain/方言推断/TailSweep 两波搬入+**buildSrc 约定插件引入**，5183 绿）/ **T-SyncK2JMaster92**（09-19，同锚点，123 提交，`mpsv_`→`sqlv_` 十类改名+SecureXml/PsiSnapshot 等 4 新建+BannedApiSourceScan 五族扩容，5390 绿）/ **T-SyncK2JMaster115**（09-21，锚点 be1d4e5→28129e4，117 提交，两真发现＝HistorySqlLogPanel 分块填充卡顿主源+EnumReachability 常量裸产出点假违规，5585 绿）/ **T-SyncK2JMaster176**（09-17，锚点 ed84f5b，176 提交，4286 绿）/ **T-SyncK2JMaster184**（09-23，锚点 28129e4→51a62a7，184 提交，两真发现＝write-safe 豁免标注被 Java 多行 try 隔断+fatal 基线 597→636 重登记，5869 绿）。

## 每轮必做
