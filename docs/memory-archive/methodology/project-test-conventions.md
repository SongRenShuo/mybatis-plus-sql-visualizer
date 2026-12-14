# 测试约定

## 测试源集布局（2026-09-05 重要修正）

- 测试混放于 `src/test/kotlin/`（.kt 与 93 个 .java 并存）；该目录**默认不属于 Java 测试源集**——build.gradle.kts 已显式 `sourceSets { test { java.srcDir("src/test/kotlin") } }`（e337575）。此前 87f07bc 把 92 个 .kt 测试转成 .java 后 compileTestJava 恒 NO-SOURCE，这批测试从未真正运行（详见 [[project-kotlin-to-java-port-sync]]）。新增 Java 测试放同目录即可，勿移去 src/test/java 造成分裂。
- 运行器规则：`BasePlatformTestCase` 子类方法名必须 **`test` 前缀**（JUnit3 命名，否则静默不跑仅报 "No tests found" warning）；不继承 TestCase 的纯 JUnit4 类任意 @Test 方法名可跑（中文反引号名随 .kt 保留）。
- 全量基线（**引用计数先 git 实测**）：**现行权威=dev `3a57fe0`（T-DevAcceptFix2 终态 20261006）testShards 6517/0/0/9+agent 112/0+573 计划类 parity+verifyGate 三目标 Compatible 各 0 problem；20261007 `506d1f1`（D60 前置步 master 36 笔并入）后未复跑，引用先实测**；旧带=dev `7401adc`（O-93~O-96 落账后）**6395 用例/566 计划类**（T13 轮 20261003 五轮恒等 6395/0/0/9+agent 94/0+testExternal 40/0；分支 t-testperf13 台账在案）；更旧基线（6370/572@dev df4576a、6341/559@68bfc1b、6164、6093 等）随测试源演化持续失效。磁盘口径长期=分片类数 + 5 类钉在 testDatabase 通道 + 一文件多测试类差额。**dev tip 既有红已清**（旧 68bfc1b 红 ×3＝SqlPreviewTopRowLayoutTest/XmlPreviewPanelTest/EnumReachabilityGuardTest，随批次 9 收口修复）；**SqlPreviewServiceBatchTest 顺序依赖泄漏 O-93 已并入 dev `03f36d9`**（污染源=PaginationSimTest 方言矩阵泄漏全局 `state.dialect` 残值+`DialectRegistry.effective` null-project auto 分支吃手动残值，修=auto 回退 MySQL+守卫探针 DialectStaleManualLeakGuardTest 3 例）——**并入后全量门禁读数已落档**（T13 轮 20261003 五轮恒等 6395/0/0/9，基点 7401adc 已含 O-93 修复，「勿写零失败」旧口径解除，判据可写零失败但引用时仍注明基点与轮次）；**20261005 T15 起 auto-handicap 缺省开**（O-97 根因治理后翻回，失衡窗口自动补偿 −9.7%、非失衡窗口零行为；显式 `-PtestShardAutoHandicap=false` 可退回旧口径；**三支链已并 dev `6370415`**〔20261005 D57 用户拍板真 merge 零冲突，t13/t14/t15 本地/远端分支与三实施工作树已全清〕）；**20261006 新权威基线=dev `1ce4472`（T-MergeMasterToDev 合并 master 33 笔后）testShards 6480/0/9**（较 6395 增 85 例=master 新增测试；testFast 3571/0/6、agent 94/0/0、verifyGate 243/253/262 全 Compatible；docker 离线 skip 口径不变，testFast 的 6 skip 全=DialectDockerVerificationTest）。**20261006 中继带=dev `1ce4472`（T-MergeMasterToDev 合并 master 33 笔后）testShards 6480/0/9**（较 6395 增 85 例=master 新增测试；testFast 3571/0/6、agent 94/0/0；已被上列 3a57fe0 权威带取代）。**agent 子项目测试结果真实路径=`sub-projects/sql-visualizer-agent/build/test-results/test/`**——聚合脚本写根级 `sql-visualizer-agent/` 会聚出 0/0/0 假读数（20261006 实踩）；且 `:sql-visualizer-agent:test` 无源码变更连跑仍会 UP-TO-DATE 静默跳过（T8 陷阱再现），权威读数前 `:sql-visualizer-agent:clean` 后复跑。

## Kotlin→Java 测试断言坑（转换/移植高发）

- `Map.of(k, null)` / `List.of(null)` 抛 NPE → `Collections.singletonMap` / `Arrays.asList` / `singletonList`
- Kotlin `"""...""".stripIndent()` ≙ Java 文本块 + `.stripTrailing()`（stripIndent 会多留尾换行）
- `import org.junit.Assert.assertEquals` 必须 `import static`（Kotlin import 机械搬运漏 static）
- assertEquals(long 字面量, Long 返回值) 二义 → 期望值包 `Long.valueOf(...)`/`Integer.valueOf(...)`
- 调用 File/Files IO 的测试方法需 `throws Exception`
- 缓存失效类断言用 `assertNotSame`（assertNotEquals 走 equals，内容相同的两串必败）

## 测试类分工（src/test/kotlin/cn/song/mybatisplus/visualizer/）

| 测试类 | 层级 | 说明 |
|--------|------|------|
| WrapperLocatorTest | PSI 定位 | 定位/实体解析/全链路（anchor() 文件内定位） |
| WrapperAnchorDetectorTest | gutter 锚点 | 场景 A(new)/B(变量)/C(工厂链)/D(批量) 锚点判定 |
| SqlPreviewServiceTest（基础类） | 端到端 | `newService().preview(anchor())` 完整链路断言（49 方法，T-M53 从 6302 行拆出） |
| SqlPreviewServiceUpdateTest | 端到端 | String/Update/Exists/Sets（9 方法） |
| SqlPreviewServiceLogicDeleteTest | 端到端 | 逻辑删除（16 方法） |
| SqlPreviewServiceBatchTest | 端到端 | 批量操作/CRUD/Insert/Map（23 方法） |
| SqlPreviewServiceOfficialApiTest | 端到端 | 官方 API/辅助方法/链式/注释（39 方法） |
| SqlPreviewServiceConfigTest | 端到端 | 方言/配置/实体解析/JOIN/乐观锁（18 方法） |
| SqlPreviewServiceTenantTest | 端到端 | 多租户（12 方法） |
| ConsumerMethodsCoverageTest | 端到端 | 消费方法全集 A1~A13/B1~B13/C1~C4/D1 段 |
| DbActiveRecordCoverageTest | 端到端 | Db kit / SimpleQuery / ActiveRecord（T-M22-04） |
| QueryWrapperParserTest / UpdateDeleteMpjConverterTest | converter 层 | **手工构造模型**（WrapperChain/WrapperCall/WrapperArg）不依赖 PSI |
| MpjJoinExtConverterTest / UpdateJoinDeleteJoinConverterTest | converter 层 | MPJ 联表扩展 / 新 wrapper 类型（模型构造） |
| DialectTest / ParameterReplacerTest / SqlGeneratorTest | 纯逻辑 | 方言/参数/渲染 |
| EntityResolverCommentTest / EntityResolverTableConfigTest | 注解解析 | @TableName/@TableLogic/@Version/注释四级优先级 |

## fixture 风格

- **夹具形态是隐式假设，须显式对照真机**（收编自 pitfall-test-fixture-shape-mismatch，2026-09-17 第十一次精简）：单测绿真机废三例=结构化字段 vs 文本解析只覆盖一条、测试替身可访问性优于真机类、协议只有单端格式断言。
- `BasePlatformTestCase` + `myFixture.configureByText("Demo.java", ...)`；
- 实体为**静态内部类**；MP 注解写**全限定名**（`@com.baomidou.mybatisplus.annotation.TableLogic`）；无注解按命名策略兜底；
- service/mapper 存根：`static class OrderService { public void list(Object w) {} }`（返回类型可为 `LambdaUpdateChainWrapper<Entity>` 供实体推断）；
- 断言：多行 SQL `trimIndent()` 全等 + `compactSql` 单行 + `tableName`/`wrapperType`/`unresolvedParams`/`paramTable` 元信息；
- 测试 KDoc 注明任务编号（T-Mxx-xx）与模式编号（P/Q/U/X/A/B/C/D 段）。

## 易混字段速查

- PreviewResult：`paramTable`（String?）；BatchPreview：`paramGroups`
- SqlValue.Literal：`raw`（含引号）vs `unquoted`（去引号）——null 字面量 raw="NULL"，字符串 "NULL" raw="'NULL'"
- ConditionToggle：`valueSource`（单值）vs `valueSources`（多值，M19.5 between/in 扩展）
- `SqlPreviewService.preview` 返回 PreviewResult；`BatchOperationConverter.convert` 返回 BatchPreview

## 构建命令（2026-09-14 T-TestPerf 更新；2026-09-17 T-TestGuard2 增 testFast）

- 全量：`./gradlew test`（串行权威对照）；**日常全量=`./gradlew testShards` 一命令真并行**（时长均衡自动分区+跑完打印计数聚合报告含「预期 vs 实测」对照与 parity 校验；build cache 已在 settings.gradle.kts 关闭——gradle.properties 的 `caching=false` 会被用户级 `caching=true` 按优先级覆盖空转；配置缓存命中后 help 仅 1s）。Windows 有 daemon 锁时先 `./gradlew --stop`。**T-TestPerf 系列定例（2026-09-24~29 七次压缩 T4→T9，20260929 第二十一次精简收拢）**：
  - **现行＝默认 5 片**（T7 翻案 4→5，T8/T9 连续维持；**定例：execSum 结构性变化 ≥10% 后片数复测必做**，采样脚本 `dev-support/commit-sampler.ps1`）。片数「定案」有保质期：固定开销占片墙钟比例跌破两成就把片数往上重测（拐点随片执行量级右移：84s 量级时 4 片最优、210s 量级时 5 片）。**6 片判据=Commit 峰值余量 8GB**（T7/T8/T9 三次否决 6 片：69.67GB 上限时余量仅 5.0GB 破线，且 execSum +17~39%）。权重=同类 mtime 最新 K=2 份中位数（`-PtestShardWeightSamples`）。
  - **墙钟地板 ≈2m30s @6093 例（6C12T/32GB）＝最终定案，构建侧+测试语义侧双到头**（T9 收口）：①四 JVM 线程面二代旋钮**全销案、缺省全不动**（`-PtestGcThreads`/`-PtestCiCount`/`-PtestTieredStop` 保留备用，`-PtestNoExplicitGc` **禁用勿再试**——DisableExplicitGC 使 System.gc() 空操作，ConflictProbeProjectRetentionTest 弱键回收断言确定性变红＝**运行时 flag 也能改测试语义**，启用前须审计 GC 依赖）；②**头部类 15~27s 是 per-JVM 一次性平台初始化的归因伪象**——同例跨轮铁证（探针 20.1s→3.6s、GenerateCrudSql 首例 19.8s→2.7s）：时间几乎全在各类第一个用例、每 JVM 恰付一次，均衡器已自动摊成每片一个＝最优；类内 fixture 共享在平台应用级缓存面前收割≈0——**测试源码侧已无收割空间**（剩选项全不可行：更少 JVM 更差/平台初始化平台侧能力/缩验证面越线）。
  - **在役机制（T7/T8 落地，勿拆）**：testExternal 桶 6 类（AcpSignature/SettingsRealityGuard/BannedApiSourceScan/EnumReachability 迁入——源文本 com.intellij 命中≠运行期依赖）；**S3 巨类方法级跨片拆分 T10 起默认关、转 opt-in**（`-PtestSplitHeavy=true` 显式开启；round2/7 双重执行 37 例盘证执行侧 exclude 间歇失效、round3/5/6 同机制干净、配置期接线自洽仍失火根因未定位；裁定=T8 自报收益仅临界 −1~3s<5% vs 失火 +21.9s+计数污染，负 EV；候选排除名单与接线自证桩保留）；**S6 门禁静默缩水修复**＝testExternal/agent:test 两处 `upToDateWhen false`（无源码变更连跑被 UP-TO-DATE 跳过、聚合照读旧 XML＝「本轮已验」是假——**教训：旁路任务须同步主链 up-to-date 语义；聚合读文件不读任务，耗时读数完全相同=陈旧嫌疑**）；固定开销实测 9.5~12s/片（17s 旧口径作废）+Gradle 前后置 5.4s。
  - **T10 新增在役件（20260930，dev `347ca46`）**：①**权重画像入库**＝`dev-support/test-shard-weights.tsv`（548 类逐类秒数）+`dev-support/weight-refresh.ps1`（从 clean 轮生成，污染闸 execSum>900s 拒写、-Force 可越）+均衡器三级回填（本地 K=2 中位数→画像→全集中位数）——新工作树/新落地重类首轮即时长均衡，免「冷跑+两轮 warm」收敛仪式；画像只补缺、本地数据永远优先，陈旧画像退化面=回到插值现状；**冷态 A/B 实证临界 exec −18%/窗口 −18.6%/预期偏差 +67%→+11.6%**（60s 硬线未达如实入账）。②**聚合 mtime 闸**＝分片/testExternal doFirst 落 `.round-start` 戳、聚合只计本轮 XML——类跨片后旧分片目录残留 XML 混计出假读数（实测 6222 vs 真实 6185）的形态被机制化根除（手工分析仍须 mtime 过滤）。③**双告警**＝临界失衡>12% / 临界实测超预期>10% 两条 WARN（实录六轮零误报）；**告警点名权重失准轮后，下一轮即自愈**，自治路径=跑 refresh 脚本。④**AppCDS 勿再试**：分片 JVM 启动即告警 PathClassLoader（java.system.class.loader）禁用非系统类归档，平台 bootstrap 大头不可触达，T7 尾注以平台约束证据关闭。⑤片数复测义务豁免论证：execSum+16% 触发 ≥10% 复测线，但 6 片否决依据是 Commit 内存峰（不随单片时长缩短下降），前提未变即豁免。
  - **T10 warm 稳态口径**：机制不改变稳态地板——warm 墙钟带 2m38s~3m12s（dev 历史 2m29s~3m07s 同带，±7% 噪声×窗口漂移）；warm 态轮间分布漂移下权重追尾可致单分片 +18~22% 偏重（告警可见、逐类偏差实为噪声级 ±1~2.5s、次轮自愈），勿据此误判机制回归。
  - **历代一行账**：T4 3→4 片 / T5 调度层触底实证零净收益（`-PtestProcCap` 销案）/ T6（整支随 T7 并入）/ T7 5 片翻案+外部桶扩容（副产品=master 存量红修复）/ T8 墙钟持平但 S6/S3 两机制落地（诚实口径未达 ≥5% 按销账分支交付）/ T9 地板定案 / T10 画像入库+闸与告警+S3 默认关+AppCDS 销案（价值在冷树与漂移防护，稳态地板不变）/ **T11（20261001，t-testperf11 已 push）画像闭环首演练**（告警首次真实触发→weight-refresh 刷 559 类入库，纠偏旧画像 17.5s init 伪象条目；闭环三分法=告警管看见/本地 K=2 管本树自愈/画像管别家树第一轮）+组合旋钮证据行（testGcThreads2×TieredStop 同窗交错 execSum −5.7% 但墙钟打平，不转正维持销案）+批次 9 审计零改动+**testShard2 结构性临界开放观察**（连续 6 轮恒临界 +14~22%、类清单全换+清沙盒依旧+五片 START 差 3ms——排除权重/容器，指向启动序 OS 调度；定案入口=对调 shard1/2 类清单跑一轮；根除预估墙钟 −15~20s）+**Commit 水位预检定例**（夜间基线 63GB/74.7GB 时冷跑必崩：编译税+5 JVM 出生顶破上限；轮前三预检=登记表+docker info+Commit 余量，<12GB 禁冷跑重活；执行器出生冻结处置=杀客户端断连让 daemon 取消，先核父子链）。**AgentSession 双回调源竞速 flake 在册留立项**（收敛须改断言=红线；20261003 T13 轮 SenderLoopBackoffTest 负载下首现 1 例计数器态、定向 12s 复绿，同家族第 2 形态）。**T13（20261003，t-testperf13 已 push）**：6395 例@7401adc 权威带首份台账（OFF 带 165~173s 居 T12 带上沿）+画像 559→566 刷新+sleep 审计销案（固定等待 2.95s≈0.46%，T9 定性首获数字背书，工具 `dev-support/sleep-audit.py`）+bootstrap 拆账销案（warm≈12.3s/片、插件段仅 1~2s、冷树另付 18~23s 一次性索引）+**shard2 恒临界翻案观察**（四连临界×四份不同清单≈0.8% 随机场概率，T12「跟类清单走」在 t13 窗被「跟槽位走」覆盖）→ **handicap 旋钮转「有触发条件的在役杠杆」：同一槽位连续 ≥3 轮失衡 WARN 且超权片不随清单更替漂移时，按 1/(1+超权比) 取因子启用**（本案 0.82：A/B 交错 173/165 vs 156/159s、零告警打平带，均值 −7%；缺省仍关，D34 不翻案）+**O-97 立案**（R0 冷轮 OfficialApiTest 18/39 单行形态 ComparisonFailure、同序 warm 未复现、方言/formatSql 写入者全排除、根因未定位，SqlPreviewService 7 类族第 2 种泄漏形态；证据 t13 树 build/fail-evidence）。**T14（20261004，t-testperf14 已 push，停分支待用户处置与 t13 同批）=存量杠杆兑现轮**：①**auto-handicap 机制化在役**（T13 触发条件的执行件：聚合落盘 shard-imbalance-history.jsonl+配置期按时间序尾 3 轮判定「全可比 WARN+同槽+清单 hash≥2 更替」→因子=1/(1+超权中位) 现算+过补退避 cooldown+auto/manual 插队断链防振荡；A/B 达标 off 中位 183s vs auto 169s **−7.7%**，自动序列 R2b→R3/4/5→R6 重触发全程正确）但 **D45 定案缺省关**（`-PtestShardAutoHandicap=true` 显式开；依据=auto 轮 3 轮中 2 轮踩 SqlPreviewService 族顺序竞态〔R2 炸 20 例、R6 炸 1 例，off 5 轮全零〕——自动改分区=把确定性门禁变概率性门禁；O-97 修复后可翻默认开；手工 `-PtestShardHandicap` 路径不变）；②**D44 转正落地=testDatabase 五类五任务并行**（testDbConsole/Selector/Diagram/ExecDocGate/DriverPipeline 各独占 JVM+沙盒，warm 2m44s vs 串行段 ~356s〔296s execSum 两重类占 92%+5×JVM 冷启〕−54%，计数 10/0/0 恒等零 skip；命令名与语义不变）；③**O-97 升级为分区/时序敏感竞态**（R2 补偿分区踩响+同条件 R2b 零失败对照=非确定性；触发面=任何分区大搬家〔补偿/片数/画像刷新/新增类〕；修复线索=R2 shard4 117 类快照+SqlPreviewService 同族多类同片）；④失败轮不落盘 jsonl（聚合 skip 天然实现）=异常轮不参与触发判定的正确语义；⑤过补判定教训=反馈信号选「补偿后仍超阈」而非「形态偏离预期」（临界换槽是补偿到位的正常形态）。**T15（20261005，三支链已由 D57 用户拍板一批并入 dev `6370415` 并 push、分支/工作树/远端全清）=O-97 根因治理+auto-handicap 缺省翻转轮**：①**O-97 根因钉死=测试间全局设置态泄漏**（确凿污染源 SqlPreviewPanelBindStateTest setUp 设 `formatSql=false` 而 tearDown 零恢复；T13「渲染链不读 formatSql」排除结论被 `SqlPreviewService.kt:1704` 一处 grep 证伪；双类组合 `test --tests 污染源 --tests 受害者` 同 JVM 字典序 41 秒复现 18/39 单行形态=T13 R0/T14 R2 逐字同款，修复后同命令 39/0 绿）；②治理两层=`testutil/PluginSettingsTestSupport.resetToFactoryDefaults()`（`loadState(State())` 走汇入点）+27 个写/读全局设置态测试类 setUp 进态出厂复位+BindState 堵源（bd5356e，28 文件 136 行新增 0 删行）——**恢复「进入时值」与恢复「出厂默认」是两种语义，finally{=old} 在进态已脏时穿透**；③**auto-handicap 缺省翻 true**（52a234b，兑现 T14 D45 留案；`-PtestShardAutoHandicap=false` 显式关退路保留）；触发轮四轮零 O-97（对照 T14 同条件 3 轮 2 炸 20 例），R2(off)/R6(auto 触发) 两轮全绿 6395/0/0/9+parity；**A/B off 中位 185.8s vs auto 中位 167.8s = −9.7%**；4 例 5 站失败全在册 flake 家族定向复绿 4/4（log 包同 JVM 组合跑排除族内顺序依赖）；R1 教训=buildSrc 变更后首个全量轮自带一次性税（10m55s）不进计时样本；D56=build cache 弃（初始化起双重显式关）；testDatabase 五任务 10/0/0/0 warm 3m10s 继承验证。
  - **计时实验教训（多轮沉淀，照抄）**：①机器窗口漂移 ±5~8% 与典型调参效应同量级——效应 <10% 的调参必须**同窗交错 A/B**+复跑确认，单窗成对对照会出假阳性；②多会话并发构建下 execSum 膨胀 2.2 倍（进程生成型 6.7×）——拿历史 test-results XML 做画像/权重前先按 execSum 量级鉴别该轮是否 clean（clean ≈600s，翻倍即污染）；③新工作树实验按「冷跑+两轮 warm」起手（首轮权重被冷跑读数污染）；④**失败证据生命周期只有一轮——testShards 红后必须先收证（拷失败 XML）再跑下一轮**；⑤失败轮计时照收+flake 定向复绿登记（flake 无轮内重试不改执行轨迹）；⑥跨树可借主树权重 XML 预热首轮即均衡省两轮校准（借前核同基线）；⑦临时采集工具 `testShard*` 通配会把片数切换后的残留目录计入 execSum，按本轮片数干净口径重算（正式脚本 1..N 有界扫描无此坑）；⑧尖刺用例判别＝等待谓词与被测路径真实信号不一致（特征＝单例耗时≈轮询上限整数且类内 p50 极低；改等真实状态信号，断言零改动）。
- **testFast 秒级反馈通道（T-TestGuard2/T-TestPerf3，2026-09-17）**：`./gradlew testFast`=源码零 `com.intellij` 引用的纯逻辑测试类（161 类/2236 例，执行 13.7s，日常增量编译场景 ≈1 分钟）——改 parser/converter/tokenizer/守卫测试先跑它再全量；warm 无改动 up-to-date 秒跳。**划桶规则与排除名单在 mpv-testing.gradle.kts**：隐性平台依赖类（测试源码干净但被测生产类内部走平台 UI/静态状态，失败形态=NoClassDefFoundError UIUtil / Application NPE / Must be precomputed）显式留平台桶，新类踩同坑加名单；classpath=main/test output 前置+默认 test 成品续后+剔除插件自身 jar（两坑：插件 jar 的 MPV-Build manifest 打破 PluginBuildInfo「classes 目录加载」前提；只剔不前置则生产类断供成片 NoClassDefFoundError）。**「纯逻辑分桶给全量提速」已正式销账勿再立项**（纯逻辑 2531 例共 12.5s 仅占 5.3%，68 例隐性依赖债务随之销账）；~~testShards 4 片实测 3m02s 比 3 片 2m03s 慢（超物理核竞争），默认 3 片勿调大~~——片数演进史：3→4（T-TestPerf4，边界=片执行 84s 量级）→**5（T-TestPerf7 起，20260927 至今）**，现行口径见上条
- **build cache 关闭真正生效点在 settings.gradle.kts（T-TestPerf2）**：gradle.properties 的 `org.gradle.caching=false` 会被用户级 `~/.gradle/gradle.properties` 的 `caching=true` 按属性优先级（GRADLE_USER_HOME>项目根）覆盖而空转（「5 from cache」实证）；关闭=`buildCache { local { isEnabled = false } }`。jvmargs 同被用户级覆盖，daemon 实际 MaxMetaspace 256m
- **分片类发现按文件内容提取顶层 class 声明**（非文件名）——Kotlin 文件名≠类名合法（CrudPreviewFlowAndTypesTest.kt 内是 DbTypeQuoteHintTest，曾漏 3 例致分片并集≠串行）；配置期源码含 CopyPasteManager/systemClipboard 的测试类自动固定第 1 片（Windows 剪贴板全机互斥，并发分片互抢=假失败清单「剪贴板 flake」放大版）
- **代理挂掉时的绕过**（M39 worktree 实证）：本机 127.0.0.1:7890 无监听但直连 Maven Central/JetBrains 仓库正常——gradle 命令加 `-Dhttp.nonProxyHosts=*` 压过 gradle.properties 的 systemProp 代理；worktree 独立目录全量回归按协调表建议再加 `--no-daemon`
- 定向：`./gradlew test --tests "cn.song...TestClass"`
- **build cache 已关（T-TestPerf-01，真正生效见上 T-TestPerf2 条）**：三次实证复用陈旧 compileTestKotlin 产物造成成片 NoSuchMethodError 假失败（最近 2026-09-13 全量 503 例），关缓存根除整轮重跑；增量编译不受影响。假失败排查惯例（javap 反汇编查 LocalVariableTable 等）仍有效
- 平台型测试**不可 maxParallelForks 并行**（多 fork 共享默认 test 沙盒 → PersistentFS 互踩，2026-09-14 testForks=4 实证成片 PersistentFSConnector 异常）；纯逻辑分桶 task 也不可行——2246 个纯逻辑分类用例中 68 个隐性依赖同 worker JVM 平台测试先建立的 Application/LaF 状态，forks=1 对照同败（T-TestPerf-03 结论沉淀 build.gradle.kts）
- 统计：`grep -o 'tests="[0-9]*"' build/test-results/test/*.xml | awk -F'"' '{s+=$2} END {print s}'`
- 打包：`./gradlew buildPlugin`
- **testShards 启动报「verifier-cli jar 未在 gradle 缓存找到」**（Could not create task ':verifyGate'）：跑一次 `./gradlew verifyPlugin` 重建——verifier-cli 在其**依赖解析阶段**即下载入缓存，即使 verifyPlugin 本体因 prepareSandbox 文件锁（沙盒 jar 被并行会话内存映射）FAILED 也已拉到位，随后 testShards 直接可跑；prepareSandbox 锁不必清（与测试无关）。另：**管道末命令掩盖 gradle 退出码**（`./gradlew x | tail` 报 exit 0 实为 BUILD FAILED）——长命令一律 `> log 2>&1; echo exit=$?` 口径。
- **verifyPlugin 三态**：`verifySmoke`（独立 task，仅 243）/ `verifyFull`（独立 task，三版本）——**`verifyMinimal` 不是独立 task 名**（build.gradle.kts:336 只封装了这两个，跑 `verifyMinimal` 报 Task not found），minimal（243+262）须走 `./gradlew verifyPlugin "-PverifyIdes=minimal"`（20260907 实证）
- 测试计数聚合（比 grep 稳）：`python -c` 遍历 `build/test-results/test/*.xml` 解析 tests/failures/errors/skipped 四属性求和
- **DbConsoleIntegrationTest 只在 `testDatabase` 任务运行**（默认 test classpath 排除 database jar，该测试类加载即 NoClassDefFoundError——buildSrc mpv-testing 已在 tasks.test filter 排除，M36.6.1）
- **DB 集成五类只在 `testDatabase` 命令跑（T14 起内部=五任务并行）**（DbConsoleIntegrationTest/DataSourceSelectorIntegrationTest/HeavyNativeDatabaseDiagramJoinChainTest/ExecDocGateIntegrationTest/DbDriverPipelineTest；20261004 T-TestPerf14 S2 拆 testDbConsole/Selector/Diagram/ExecDocGate/DriverPipeline 五个 testIde 任务，各独占 JVM+沙盒 build/test-sandbox/database/<任务名>，`./gradlew testDatabase` 命令名与语义不变=纯聚合容器 dependsOn 五者并行，warm 2m44s vs 旧串行段 ~356s；任务清单驱动=`mpv-testing` 顶层 `dbIntegrationTaskSpecs`，分片排除清单仍是 testIde 块内 `dbIntegrationClasses`——两清单类集须一致；**`withType<Test>` 的 database-jar classpath 豁免按 `name.startsWith("testDb")` 前缀特判**，改名/拆任务必须全仓 grep 任务名引用）；testDatabase=模拟 Ultimate 沙盒（Database 插件真加载、jdbc-drivers 预置），需要 demo MySQL 运行中。**跳过语义已改（2026-09-17）**：平台 runner 把 `AssumptionViolatedException` 记成 failure 会红掉整个 testDatabase 任务，五类的 introspect 前置一律改**显式绿跳**（`if (err != null) { println SKIP; return }`）。**驱动管线本机不通（在册基建债）**：种子五件齐 + `getDriver(mysql.8)` 可解析，但 `driver.classpathElements=0`，根因=DBN 内部类 `DatabaseDriverManagerUtil` 不在 243 测试 classpath（CNFE 被 runCatching 吞→`getTestArtifactLists()` 空）；`setClasspathElements` 是死路（getter 只回 resolved driver 的 elements）。候选修复=注册 `ConsoleRunContextParametersTuner` EP 向远程进程启动参数追加驱动 jar；另注意 `LocalDataSourceManager` 是应用级、兄弟用例数据源跨用例可见（「无数据源」类用例须前置清空）。**T14 实测更正**：真库在跑时五类 introspect 全通零 skip（10/0/0），「驱动管线不通」的表现面限于 DbDriverPipelineTest 的 classpathElements 读数（该类 2 例仍绿）。
- **门禁口径（T-ExecDocGate 定例，2026-09-17）：触达 Database 链（DataSourceSelector 控制台链等）的改动 = `test` + `testDatabase` 双跑**——默认 test 里 Database 链根本不存在，只跑 test 等于没测；T-ExecDocSync2 曾只跑 test 漏检（第四轮冲突的教训）。配套启示：数据库集成测试的 E2E 要断言「不变量/前提条件」（如文档 unsaved 态），不能只断功能终点（结果 Tab 出现）
- 并行沙盒隔离的 `sandboxContainer.set(layout.buildDirectory.dir("<登记沙盒名>"))` 必须加在**顶层 `intellijPlatform { }` 扩展**（repositories 之后、与 `instrumentCode = false` 同块）；误放进 dependencies 的 `intellijPlatform { }` 块会报 build.gradle.kts 编译错 `Unresolved reference 'sandboxContainer'`（T-MergeM37 实证，正确形态见 dd09ad1 还原提交）

## 约定守卫测试族（T-TestGuard，2026-09-14；第二轮 2026-09-17）

- 三族守卫把「编译过、单测绿、真机才炸」的坑固化为结构性断言（出处坑档在各文件 KDoc）：
  - `i18n/BundleParityGuardTest`：中英 key 全等、占位符规范（禁 `__X__`；含 `{n}` 模板值禁混非数字占位符）、源码/plugin.xml 字面量 key 存在性；
  - `config/PluginXmlStructureGuardTest`：META-INF 全 xml 剥注释负向断言（listener topic / action 缺 class / 外链 img / projectConfigurable / contributor 缺 language / notificationGroup displayName / toolWindow title）；**20261008 T-PluginDescReshape 增描述四条**（禁 `<hr` 与 HTML 注释〔须取**未剥注释**原始资源，用 strippedXmls 会恒真空转〕/首 40 字符须 ASCII 英文摘要/数字与行为声明对账〔方言数↔`DialectRegistry.dialects.size`、工具数↔`McpToolGate.TOOL_NAMES.size`、描述键位↔`ConvertToSql` 默认键、版本标签↔`since-build`〕/双语同构且中文在前〔`<li>` 条数相等〕）；
  - `convention/BannedApiSourceScanTest`：剥注释扫 src/main（ActionToolbar 刷新 API、IPGP 裁剪类 JBIconButton 族+IconUtil、BrowserUtil.browse 须文件含 isUnitTestMode、createFileFromText 须文件含 ReadAction）；浏览器调用一律走 `util/SafeBrowser` 收口。
  - **第二轮新增（T-TestGuard2，2026-09-17）**：模态弹窗白名单（Messages/JOptionPane 命中文件 ⊆ 三文件快照，弹窗克制红线）、buildSrc `asText` 禁令（GBK 坑）、网络出口收口锚点（FeedbackApi 须含 errorStream+contentEncoding+GZIPInputStream；UpdateApi 禁手写原始流）、剪贴板收口（CopyPasteManager 直用 ⊆ 三文件 + getSystemClipboard 零容忍）、speedsearch 高亮锚点（两渲染器各 ≥2 处 applySpeedSearchHighlighting，在 SqlLogListFreezeGuardTest）。
- 新增守卫规则流程：先确认当下全绿不误伤，再落测试并在 KDoc 注明出处。bundle 守卫曾当场抓出 en/zh 各一条丢 `#` 的注释行被解析成幽灵键——properties 注释行井号必须自查。
- **守卫锚点必须选代码实体，不能选注释字面量**（T-TestGuard2 实测）：「Content-Encoding」只出现在 FeedbackApi 的 KDoc 里，剥注释扫描后断言必红；实际代码锚是 `contentEncoding`+`GZIPInputStream`。
- **ObjectKind `enumConstants` 守卫是登记债**：修复在 t-dbschemacompletion 分支（未回合 master），master 现状 DatabaseSchemaResolver.kt:187 仍是恒 null 形态，此刻落守卫必红——**合流后补守卫禁 enumConstants 反射**。

## 测试编写补充坑（T-TestGuard 实施新增）

- **BasePlatformTestCase 子类方法必须 `test` 前缀**（JUnit3；反引号中文名即使标了 @Test 也会被平台 runner 无视，报 "No tests found" warning——2026-09-14 连踩三个新文件）；纯 JUnit4 类（不继承 TestCase）反引号名随意。
- Kotlin **块注释可嵌套**：KDoc 里写 `META-INF/*.xml` 这类含 `/*` 的文本会把注释撑破（报 Unclosed comment 指向文件尾）。
- `PsiClassOwner.classes` 只含顶层类，取静态内部类要 `allInnerClasses`。
- Gradle Test 任务 **`filter{}` 与 legacy `include/exclude` 混用时 filter 优先级覆盖后者**（159 条 exclude 全被忽略的实证）；平台 jar + 平台测试框架由 IPGP 直配到默认 test 任务 classpath，**不在 `sourceSets.test.runtimeClasspath`**——自建 Test 任务须复用 `tasks.named<Test>("test").get().classpath`。
- JBList 的 `cellRenderer` 是 `ExpandedItemListCellRendererWrapper` 委托包装，断言真实渲染器须 `ExpandedItemListCellRendererWrapper.unwrap(...)`（公开静态方法）；等价替代=对话框自持渲染器字段、测试钉字段（20261007 T-RecentExecDialog 实证：`getCellRenderer()` getter 断言 `is` 误报不复用，壳下即真渲染器）。
- **`doDispose()` 不是 DialogWrapper 平台 API，是仓内对话框自有惯例**——`SqlPreviewDialog`/`RollbackSqlDialog` 各自定义 public `doDispose(){ dispose() }`（DialogWrapper.dispose 平台侧 protected，测试 tearDown 程序化关闭用）；照抄既有对话框测试夹具（如 RollbackSqlDialogTest）时先核方法出处，跨包照抄会 `Unresolved reference`（20261007 实锤七处）。
- 「纯逻辑」测试可能隐性依赖同 worker JVM 里平台测试先建立的 Application/LaF 单例——单独抽到无平台 JVM 会红（68 例实证），抽桶前先 forks=1 对照排除并行争用。
- Kotlin 里 `window.peer`（DialogWrapper→Component 的私有字段）编译不过（`Cannot access 'field peer'`）；判「peer 未建/headless」用 `window == null || !window.isDisplayable`（T-FeedbackErr 提交状态机踩）。
- **测试要调生产网络/外部 IO 的组件，实例化前必须先接 seam**（T-PerfSweep2-05 实证）：PendingReportSchedulerTest 首版忘 `FeedbackApi.sender = fake`，tick 走默认 `HttpRequestsSender` **真触网**——权威 XML 里出现 14 个 "RuntimeException: …" 测试帖标题（被测试的 fake 自带的 gate 门控在真 sender 上不存在，正是「真发生」的实证）；用 seam 的测试类建议在 `@Before` 接线、`@After` 还原（`FeedbackApiTest` 同款惯例）。
- **`BasePlatformTestCase` 的 `project.basePath` 为 null**（项目在临时目录），凡校验「路径前缀是否属于本项目」的 internal（如 `isCacheUsable`）在 fixture 里恒判 false；（T-PerfSweep2-04 踩）
- **`com.intellij.openapi.vfs.VirtualFile` 是抽象类，不能 `java.lang.reflect.Proxy` 代理**（`Project`/`PsiFile` 是接口可代理）——桩组合：真实 vf（`myFixture.addFileToProject`）+ 接口代理 project（basePath 从 `vf.path.substringBefore("/.idea/")` 反推）。
- **JUnit XML 解析须按 `<testcase` 文本块切分**：通过用例可自闭合为 `<testcase ... />`，若按 `</testcase>` 配对切块会把失败归因串到下一个用例（本会话曾据此误判 3 个 CachedTempFileTest 用例）。
- 合并/实施期按 hunk 拆提交：`git apply --cached` 只暂存含任务标记（如注释里的 T-x 编号）的 hunk，需要自写 python 解析 diff；**临时补丁文件写到仓库内再删，不要用 /tmp**——Bash 工具与 Windows python.exe 的 /tmp 视图不一致（FileNotFoundError 实录）。
- **`writeVfTextViaDocument` 在测试里裸调会硬抛**「Write access is allowed inside write-action only」——生产调用点恒在 `WriteAction.compute` / `WriteCommandAction` 内，测试必须照抄同款包装（T-PreviewConsoleFmt 第二跑实测）。
- **`FileDocumentManagerListener.TOPIC` 是 `TO_DIRECT_CHILDREN`（app→project 单向）**：在**项目级** `messageBus.syncPublisher` 发布会硬抛 `IllegalArgumentException`，测试须用**应用级总线**发布；生产侧只订阅项目级（app 广播可达子总线）。
- **给「测试桩直调点」加新行为前先看该测试的桩形态**：`markCachedTempPsiFile` 被 `CachedTempPsiFileTest` 以接口代理桩项目直调（`messageBus` 返回 null）→ 新挂载逻辑若直连 `project.messageBus.connect` 会把该既有测试打成 NPE；增强件挂载段一律 `runCatching` 降级（失败只失去增强，不阻断主链）。
- **`Project.messageBus.syncPublisher(PluginSettings.SETTINGS_CHANGE_TOPIC).settingsChanged()` 可在平台测试里驱动设置变更链路**（20261008 T-HistoryTabAlways 实证）：等价「设置页 apply 后的广播」，配合 `UIUtil.dispatchAllInvocationEvents()` 把监听器里的 `invokeLater` 跑到，即可确定性断言「设置变更后 X 的响应」。适用面＝凡订阅该 topic 的面板/服务，无需真开设置页；比直接调面内的变更处理方法更贴近真实路径（后者绕过了 topic 这段接线）。同族既有惯例见 `SqlLogConsoleBridgeRealEnvTest`/`SqlLogManagerAutoShowTest`。
- **改「条件挂载/显隐」类行为前先量两态实测值**：本仓 `SqlLogPanel` 的 tab 数是 3（关态）/4（开态），旧断言 `tabCount >= 3` 两态皆过＝零判别力（详见 [[pitfall-fake-green-test-assertions]] ⑭）。写断言前把两态值各打一遍，再选定值还是下限判据。
- **262 平台 `EditorFactory` 已无 `releaseDocument`**（javap 实测，仅存 `releaseEditor`；孤儿 document 由平台自管）——测试里不要把工厂 document 显式释放。
- **Kotlin 非 inline 高阶函数内禁 `return`**：把写入逻辑塞进 `ExecDocAutosaveGate.suppressDuring { … return }` 会编译报「'return' is prohibited here」，须改 if/else 结构（T-PreviewFast P4 首版）。
- **新增 `internal` 测试缝的惯例**：面板/选择器用 `xxxForTest()` 访问器（`paramScrollForTest` / `markNativeDocForTest` / `renderSqlForTest` / `consoleAttachedToMeForTest`），结构守卫类用例（断言不透明/背景/可见性/渲染回填）都走这个口子。
- **绿跳守卫的诚实口径（2026-09-17 定）**：`testDatabase` 四类在本机因驱动管线不通**全部绿跳**，写进去的断言（如 `HeavyNativeDatabaseDiagramJoinChainTest` 对 `settings.isFitContentAfterLayout` / `view.fitContentOnResize` 的断言）**本机不会执行**——交付叙述与计划文档必须区分「断言已写入」与「已验证」，绿色任务数不等于断言通过；这类守卫的有效验证只能靠用户真机复验。
- **盘点测试缺口不能只看 grep 引用计数**（T-TestGuard2 教训）：「某类在 src/test 仅 1 处引用」很可能就是它的专属测试（LogThreadRouterTest/LogTimestampParserTest 等皆如此）——逐文件核实文件名是否即测试本体再定「零覆盖」，否则虚报缺口浪费补测工作量。
- **⚠️ 假绿新形态：「守卫存在但从未运行」——Kotlin 类既无 `@Test` 也不继承 JUnit3 `TestCase` 时，任何 runner 都不发现它**（T-CaptureTruth 2026-09-18 实证：`config/SettingsTruthTest.kt` 三个用例全属此类，全仓 `build/test-results/**` 零出现为铁证，而 T-SettingsTruth 交付记录写的是「守卫（testFast 全绿）」= 假绿）。判别法：该文件 `fun test*` 有而无 `@Test`、且 class 声明不 `: ...TestCase`（含 `BasePlatformTestCase`/`LightPlatformTestCase`/`HeavyPlatformTestCase`/`UsefulTestCase`）即命中；写守卫测试必须二选一（JUnit3 用 `test` 前缀+继承，纯逻辑用 `@Test`）。**更隐蔽的是它会把缺陷钉成「期望行为」**：那条从未发声的断言正是「statusSummary 无会话应返回 null」，与 T-CaptureTruth 修的缺陷完全同向——所以「有没有守卫」与「守卫跑没跑」必须分开核实，`build/test-results` 里查不到 XML 就别信「守卫全绿」。**普通测试类同样会踩**（O-71 2026-09-23：重写测试文件时整类漏 `@Test`，表现为 `test --tests` 报 "No tests found"、包通配静默跳过、testFast 全桶也不产 XML——排查判据：`grep` 产物 class 二进制里有无 `org/junit/Test` 字符串，javap 只显方法不显注解靠不住）。
- **Kotlin 属性初始化顺序陷阱（源码级，运行期测不到）**：`DialogWrapper` 子类把 `private val` 动作声明在 `init {}` 块**之后**，而平台在构造期（`init()` 内）回调 `createActions()` → 该字段仍为 null（非空类型不拦，编译静默通过），平台容忍 null **静默不渲染该按钮**（243 平台字节码直证 `DialogWrapper.init()` 调用 `createActions()`；日志无异常为证）。**运行期无法覆盖**：平台不保存 createActions 返回数组（无 `Action[]` 字段，构造后反射读到的永远是已初始化值）→ 只能源码级守卫（`convention/DialogWrapperInitOrderGuardTest` 全仓扫 `DialogWrapper` 子类的 createActions 后声明引用）。同类排查：凡 override 的方法被平台在构造期回调，其引用的属性必须声明在 `init {}` 之前。
- **`testFast` 划桶按测试源码全文匹配 `com.intellij`**：KDoc/注释里出现平台 FQCN 也会被划出快桶（`--tests` 指定该守卫类时报 "No tests found for given includes"）。想让新守卫进秒级通道，注释里写平台类名用斜杠记法（`com/intellij/...`）。**且 `testFast` 与 `--tests` 组合恒报 "No tests found"**（划桶 include 与命令行 filter 合并后为空，O-71 2026-09-23 实证）——定向一律走 `./gradlew test --tests`，`testFast` 只裸跑全桶。
- **「状态不可达」类缺陷的守卫形态：断言枚举每个常量在 src/main 存在写入点**（2026-09-18 已按此落地，交付名 **T-ConsentTruth** / master 77643c4，勿按旧名 T-CaptureConsentFix 判「未实施」）：三态枚举 `EnhancedCaptureConsent` 的 `ACCEPTED` 全仓零赋值点，却因**初值恰好是另一合法值**（`outcome = REJECTED`）而静默——点「同意」被记成「拒绝」，编译过、既有测试全绿。既有测试为何没抓到：`AgentConsentFlowTest` 用**注入假 consentProvider** 驱动三态（绕开真对话框），`DialogWrapperInitOrderGuardTest` 只查属性声明位置——**两者都不碰「对话框自身能否产出每个枚举值」**。凡新增/改造枚举结果类型，除测消费方分支外，必须补一条「每个常量可达」断言（源码级扫 `XxxEnum.CONST =` 赋值点，或运行期直调各按钮动作读结果）；另注意**对话框内置按钮的动作是否被覆写**（`doOKAction` 缺覆写=点 OK 不写结果，同项目 ShareDialog/ErrorReportDialog 都覆写了，属标准做法）。
- **补「可达性」类断言时，守卫要数据驱动，别逐值硬编码**（T-ConsentTruth 落地形态）：状态可达性守卫写成**遍历枚举 `values()`**、除「字段初值那一态」外要求每个常量都能在源码里找到写入点——将来**新增枚举值而忘了接线会自动红**；若为每个状态各写一条断言，新增状态时反而要记得补断言，守卫本身就漏。同族可推广：凡「某类必须有产出点」的约束（Topic 有发布/订阅、命令码有分派、动作有 actionPerformed），都优先写「遍历全集」而非「点名列表」。配套：运行期那半边（直调按钮动作断言产出值）也不能省——源码守卫管「有没有写入点」，运行期管「写入点真的会被执行到」，本次两者各抓一次（先红后绿时两条同时红）。
- **统计 testShards 结果必须按 mtime 过滤**：`build/test-results/` 下并存 `test/`、`testFast/`、`testShardN/`，主树历史分片 XML 会与本轮混在一起（实测误读 5571 vs 真实 4431）——用 `os.path.getmtime` 只取最近一轮再聚合（脚本见本文件「测试计数聚合」条同款 python 遍历 + mtime 过滤）。
- **JUnit3 把零参 lambda 的合成方法误判为测试方法**（2026-09-19 T-SyncK2JMaster309 实证）：测试方法体内联**零参** lambda 会生成 `private static void <测试方法名>$lambda$0()`，JUnit3 按「test 开头 + 零参」判为测试方法 → 报 `Test method isn't public` 幻影失败，用例计数也少 1（5184→5183）。**带参 lambda 不触发**（参数数非零）。修法=抽工厂函数（`private fun noopStateChange(): Runnable = Runnable { }`），合成名即挂在工厂名下（全局另有同坑记录 `feedback-junit3-kotlin-lambda-testname`）。
- **master 侧与 k2j 侧的测试源码可能形态不同但语义相同**：`build.gradle.kts` 的 mpv-testing 扫描根是 `src/test/kotlin`，两侧一致（k2j 的 .java 测试也在该目录下，靠 `java.srcDir` 并入 Java 源集），故类发现逻辑无需按树适配；但**守卫测试的扫描根必须适配**（master 硬编码 `src/main/kotlin`+`.kt`，在 Java 树里命中 0 文件、断言恒真=静默假绿）。详见 [[project-kotlin-to-java-port-sync]]。

## Heavy fixture（跨文件 PSI 解析）六坑（20261005 DemoJpaSqlPipelineTest 实测）

需要跨文件解析（findClass/实体 resolve/@Embedded 展平）的测试，`BasePlatformTestCase`（Light）**不可用**——configureByText 装多文件后 findClass/跨文件 resolve 全落空（M27 同源实证），须照 `EntityClassFinderHeavyTest` 先例改 **`HeavyPlatformTestCase`**（磁盘项目+真实索引）。Heavy 下六个坑一次记牢：

1. `createChildDirectory` 等写操作须包 write-action（setUp 裸调硬抛 Write access 异常）；
2. **source root 是临时根本身而非其 `src` 子目录**——文件必须落在 root 下按包层级 `cn/song/jpademo/...` 放；多套一层 `src/` 会让包声明与推导包名不一致、同包类型 resolve 落空，`@Embedded` 展平静默退化成单列兜底（探针实证 `typeText=UpdateInfo; resolved=null`）；
3. `findClass` **短名轨在该环境可能不命中**（`PsiShortNamesCache.allClassNames` 明明含该类）——须 FQN 轨 / `getClassesByName` 兜底，删兜底链立刻成片红；
4. Kotlin `val x: PsiClass? = a ?: error(...)` 显式可空标注与 `resolve()` 非空契约冲突编译错——声明类型去掉 `?`；
5. 平台 import 的测试类**不进 testFast 快桶**（划桶按全文 `com.intellij` 匹配），跑平台桶 `test` 任务；
6. RED-PROBE 探针写 `val x = null` 无法推导成员访问（编译错）——显式标类型 `val x: Foo? = null`。

**逆向推论**：demo 语料端到端守卫（`DemoJpaSqlPipelineTest`，真 demo 文件走 locate→实体解析→convert→渲染全链）必须落 Heavy 而非 Light；converter 级直传手工 TableInfo 的测试看不见生产入口断链（T-HqlUpdateEntityMap 报障漏检的根因），入口链守卫一律用这个形态。

## 平台接线类测试的三坑（20261005 AgentPremainConsentTest 实测）

1. **测试类路径缺平台 execution 深层类型**（`com.intellij.execution.ExecutionEnvironment`/`RunProfileState` 解析失败，尽管 `RunConfigurationBase` 可解析）——fake `RunConfigurationBase` 子类要实现 `getState(Executor, ExecutionEnvironment)` 走不通。**替代=字节码常量池守卫**：`Xxx::class.java.getResourceAsStream("Xxx.class")!!.readBytes()` 后按 ISO_8859_1 转串断言含目标方法名引用——能钉「扩展类必须调用某接线方法」（摘掉接线必红），证据边界=证明接线在场不证明执行时序。**⚠️ 适用面收窄（R2 反向验证实证）**：字节码守卫只对「符号整体消失」成立；**摘调用点留方法声明时符号仍在常量池、守卫恒绿**——调用点级判据改扫剥注释源码（SettingsTruthTest mainSrc 同款）。
2. **项目级服务实例跨测试方法复用**（AgentManager 实测，同文件早有 clockMs 复用防御口径）——实例上的「一次性」状态标记（如 `attachFallbackNoticedThisRun`）与去重时间戳（`lastConsentAskAtMs`）会跨用例残留致假红/吞请求：实现侧开 `internal`，测试 setUp 显式复位。
3. **Kotlin 测试函数名（test 前缀中文名）不能含空格**——`fun testxxx VM选项()` 报 "Function without a body must be abstract" 一串连环语法错，非「函数名不能有空格」的直观报错。
4. **构造时快照的状态基线会废掉「边沿/差分」类用例**（AgentManager `lastKnownEnabled` 实测）——测试 setUp 裸改 state 不发事件，服务内快照仍持旧值，发布「开启上升沿」判不出边沿（应弹 0 次=假红，「不弹」类用例则空洞地绿）。修法=先置基线态并**发布一次事件**同步（`armRisingEdgeBaseline` 惯例），再走被测边沿；生产不受影响（真实 toggle 每步发事件）。

## 外部环境依赖型测试的口径（2026-09-23 docker 实测）

- **docker 依赖只有一类**：`sql/verify/DialectDockerVerificationTest`（6 例，`assumeDockerAvailable()` 探测 Docker daemon）。引擎**完全没起**＝快速 skip（产物实证 0.275s 6 例全跳过）；**半活**（管道在、守护进程不响应）＝守卫**无限挂死**（`DockerClientFactory.client()` 的 `versionCmd().exec()` 无超时，`catch (Throwable)` 永不触发），`test`/`testShards`/`testFast` 三任务又都没配超时（全仓只有 `e2eFakeIde` 设了 20 分钟）→ 整片无限期挂着且不产失败。判别＝给 `docker info` 计时（超时即会挂），别用 PowerShell 的 `Test-Path '\\.\pipe\…'`（对设备路径恒 False）。详版归档 `docs/memory-archive/pitfalls/pitfall-docker-guard-hangs-indefinitely.md`。**20260923 定例（用户指示）：Docker 测试默认关闭**——`mpv-testing` convention 对全部 Test 任务注入 `mpvs.docker.tests.enabled`（读 `-PmpvDockerTests`，缺省 false），`assumeDockerAvailable()` 前置开关判定，关时直接 Assume 跳过不触达 daemon（半活挂死与真容器 pull/run 不可控两种形态都根治）；要跑容器方言验证须显式 `-PmpvDockerTests=true`。发行提交 `e166ee1`。
- **其余「看似要 docker」的用例其实都不依赖**：`DialectH2VerificationTest`（13 例，H2 内存库，含 `MySQL@H2` 等兼容模式）、`RollbackRoundTripTest`（6 例）、`DockerComposeLabConsistencyTest`（9 例，纯 YAML 文本一致性守卫，不需要 docker，但用 `File("database-lab", …)` 读文件 → **要求测试工作目录是项目根**）、`RealEngineFidelityTest`（7 例，走测试 classpath 上 `libs.mp.core` 传递带入的真 MyBatis jar，是**故意的硬失败**设计：驱动不可用即构造期红，与 docker 无关，勿把它改成软跳）。以上四类 2026-09-22 实测全绿。
- **半活态清理实操（20260924 用户授权实测）**：残留形态=Docker Desktop 全家进程在（GUI/backend×2/build/agent， StartTime 同刻）而 `docker info` 挂满超时；用户「关掉过」无效——窗口 ✕ 只是收托盘，引擎卡死后托盘 Quit 也走不完。清理=`taskkill /F /PID` 逐个杀 backend/com.docker.build，**GUI（Docker Desktop）/docker-agent/挂死 CLI 随后端死亡级联退出**（无需逐个杀）；`Stop-Process -Force` 对该批进程实测无效（逐条输出还被吞），**用 taskkill 别用 Stop-Process**。**关干净判据=`docker info` 秒退报错**（实测 937ms exit 1；半活=挂满超时 exit 124）——关干净后 docker 依赖测试走秒级 skip，门禁停靠流程可免。杀完顺带 `wsl -l --running` 解码确认无 docker-desktop 发行版残留（UTF-16 输出在 Git Bash 是乱码，走 PowerShell 转码）。

## 验证范围定例（收编自 feedback-verify-scope，2026-09-16；2026-09-22 定为三档分层）

用户明确（2026-09-14，T-FeedbackDlg 实施中）：`verifyFull` 与 `buildPlugin` 只有发版前或大功能交付时才需要跑，日常小缺陷修复不跑这两步。

**2026-09-22 用户口径：测试三档分层（取代 2026-09-19 那版「子代理定向 + 全量」）**

| 档 | 命令 | 谁跑 | 何时 |
|---|---|---|---|
| 定向 | `./gradlew test --tests "<FQCN>"`；纯逻辑改动用 `testFast`；触达 Database 链加该链定向类；agent 子项目改动加 `:sql-visualizer-agent:test` | 每个实施子代理自己 | 改完即跑，随报告交出 |
| 统一全量门禁 | `testShards` 打底；`testDatabase` 与 agent 子项目**按触达面加跑** | 全部子代理完成后**单派一个只读收口代理**（write_set 为空、按登记表用独立沙盒） | 与主控写文档收尾**并行**，不空等 |
| 构建校验 | `verifyGate`/`verifyPlugin`/`verifySmoke`/`buildPlugin` | 派活方统一跑一次 | **仅大改动或发版前** |

- 派活提示词写死：子代理只跑定向，**不跑全量、不跑构建校验、不 `clean`、不 `--stop`**；报告里出现「全量绿」即越界（它没跑过）。**禁 sleep 等待**——拿不到锁或撞上并行会话的缓存/沙盒冲突，就记录证据交回收口阶段统一复跑，别睡着白占并发槽位。
- 收口代理报告要带取证（假绿族高发，值得照抄）：①**计数行**；②**时间戳比对排除增量陈旧类**（最新测试源 mtime < 对应 `.class` mtime 才可信）；③**确认分片任务非 UP-TO-DATE 空跑**（各 shard 有 START/END 与耗时）。环境性假失败按三步证伪，等不到就如实登记。
- **时效性**：主控并行写文档期间不得碰 `src/main`（含「回填时顺手改码」）；复核判出的 blocker 若修复落在 `src/main`，那道绿立刻过期，必须复跑。
- 「大改动」判据：动 `build.gradle.kts`/依赖版本、`plugin.xml` 的 EP 或 since-build、引入新平台 API 面或反射入口、新增 MCP 工具声明。
- 若某步产物已在树内被覆盖（如定向跑覆盖了全量 XML），改用 gradle daemon 日志的 `BUILD SUCCESSFUL in …` 作替代证据，并如实标注「用例计数不可核」。

- **历轮实证背书（2026-09-20 九轮批次，一行账）**：七路实施+复核全并行期间，唯一一次统一收口跑出 testShards 5486/0/0/6+testDatabase 10/0+agent 58/0+verifyGate 三目标 Compatible+buildPlugin 出包——**「只跑一次」确实够用，未因省这次而丢覆盖**（读数详情走当轮验收文档）。

- **20261009 用户指令：减少测试跑的次数，特别是全量门禁**——同一批次的收口形态收紧为：**全量门禁（testShards+verifyGate）只在「多分支合并态」跑一次**，覆盖该批全部功能分支与直提修复；此后同批的小改动合回（各分支已带定向+反向验证）不再跑第二轮全量，收口=testFast 一次 + 各自新增测试类定向 + 合并冲突解处的测试类定向。适用判据照三档分层原样：不触 build.gradle.kts/plugin.xml EP/新平台 API 面的小改动走精简收口；触达面出现或 testFast 抓出合并态真红时才升级全量。注意两个实操坑：①两分支各自 +1 的计数守卫合并后真值是 +2（见 [[pitfall-merge-doc-union-resolution]] ⑨），合并态定向必含该测试类；②数据类加字段的多分支合并后首轮定向红是陈旧测试二进制（第 0 条，`compileTestKotlin --rerun-tasks` 清零），别误判成合并语义错。

- **Why**：verifyFull 三目标兼容验证 + 构建产物耗时；纯 UI 小修无平台 API 面变化、无反射入口新增，签名护栏/编译期检查已覆盖跨版本风险，每次都跑白拖交付。子代理跑全量同理：并行期读数不可信（共享工作树里别人的在途改动会让全量成片假失败，见 [[pitfall-regression-false-failure-flakes]]），且每路一次全量把墙钟成倍拉长。
- **How to apply**：日常交付门禁 = 全部子代理完成后由收口代理跑一次全量（`testShards` + 触达面）绿即可；`verifyPlugin/verifyFull` 与 `buildPlugin` 留给发版流程（见 [[project-release-workflow]]）或引入新平台 API 面的大功能。写开发计划验收清单时不要默认把「verifyPlugin 三目标 Compatible」塞进小修任务。

## SQL→Java 反向转换往返门禁（20261006 T-SqlToJavaPromote 新建）

反向链路（SQL→Java）的覆盖与正确性测试基建，三件套全在 `src/test/kotlin/cn/song/mybatisplus/visualizer/reverse/`：

- **`ReverseRoundTripCorpus`**：语料库 70 条，覆盖四语句型×条件算子全家桶×JOIN 矩阵×三方言分页×缺口台账 G1~G12×方言宽容清单；每条带 `RoundTripExpectation` 档位（ROUND_TRIP/PARSE_OK/RAW_DEGRADE/PARSE_ERROR）——**M 里程碑修复时把对应条目升档（先红后绿的自然呈现）**，基线分布断言在 `ReverseRoundTripGateTest.基线分布_四档计数`（当前终态=52 ROUND_TRIP/7 PARSE_OK/6 RAW_DEGRADE/5 PARSE_ERROR）。
- **`ReverseBridge`**：反向结果→正向模型桥接（`SqlReverseResult.toSqlStatement()` 字段搬运，SELECT/UPDATE/DELETE 交 `SqlGenerator` 二次渲染比对；INSERT 无正向模型走 `renderInsertSql` 测试渲染器）+ `normalizeForCompare` 词法安全规范化（折叠空白/字母大写/剥反引号·双引号标识符**且内容大写归一**/剥离注释；字符串字面量内容原样保留防 `'A B'` 与 `'A'` 误判）。
- **`ReverseRoundTripGateTest`**：四档断言 + 基线计数 + **M4 生成层覆盖断言**（凡能解析的语料走 JavaCodeGenerator 字符串列名 QUERY 形态必须产出非空代码不抛异常——验证「尽可能转换所有 SQL」的生成层完整性；多表删除 deleteTargets 非空需实体类上下文属设计内限制显式豁免）。

**关键约定**：
- ROUND_TRIP 语料的 SQL 以 SqlGenerator 规范输出形态书写（关键字大写/括号语义/ON 无括号），门禁断言「反解→桥接→再渲染」规范化后与输入语义等价；存在已登记非对称的形态（方言分页、SELECT * 无列信息渲染）用 PARSE_OK + `assertResult` 结构化断言钉住。
- INSERT 无正向模型（SqlGenerator 只支持 SELECT/UPDATE/DELETE）→ 门禁走反解字段断言 + renderInsertSql 比对。
- **MP API 签名以本地依赖 jar javap 为唯一权威**：MP core 3.5.17 有 `groupBy`/`having`（QueryWrapper 泛型 R=String、LambdaQueryWrapper R=SFunction）但**无 `union`/`selectDistinct`**——故 DISTINCT 用 `.select("DISTINCT ...")` 字符串单串、UNION Java 生成层降级原文注释（G8），都不可生成不存在的 API。
- 聚合/函数列（`COUNT(*) AS cnt` 等）含 `(`，不可 lambda 引用 → 一律回落 `.select("expr AS alias")` 字符串（renderSelectCall 判 `isAggregate = sel.expr.contains('(')`）。
- 语料档位计数随 M 里程碑升档同步更新，是「报错 19→5」这类收敛证据的断言载体。

## ⚠️ 分片「真并行」是误解：5 个 testShardN 实测严格串行（20261020 实测）

`./gradlew testShards` 的 5 个分片任务都注册在 **root project**，而 `org.gradle.parallel=true` 只并行**不同项目**的任务 ⇒ START/END 首尾相接（shard1 0–168.5s … shard5 673.8–826.2s），墙钟＝测试时间总和。测试段 826s + 构建段 ~85s = 15m11s。**并行路线与已证伪的两条快路详见 [[pitfall-testshards-shards-run-serially]]**：分片内 `maxParallelForks` 必红（362 例）；双 Gradle 进程并发需先预热 buildSrc、隔离并发不安全类（`-PtestShardExcludeClasses`）、过 Commit 余量闸门（运行器 `dev-support/test-shards-parallel.ps1`）。引用「testShards 一命令真并行」时注意这句在脚本注释里，但**行为不成立**。

## 全量跑实时进度：要用 dev-support 包装脚本，`./gradlew` 本身不打印进度（20261020 实测）

**报障形态**：用户「加了进度条怎么没看到」——我跑全量用的是裸 `./gradlew testShards --no-configuration-cache`，终端上只有任务开始/结束两行，十几分钟无中间读数。**进度条不是 Gradle 自带的**，是 `dev-support/testShardsProgress.ps1` 这个包装脚本打印的；不经过它就没有任何进度输出。脚本本身已提交（`82ab60be`「…并修门禁进度脚本」）。

**⚠️ 只跑裸 gradle 命令时怎么看到「卡没卡」（20261020 用户追问后的答复口径）**：加 `--console=rich --no-configuration-cache --continue`——rich 会渲染 Gradle 自带的实时进度区（已用时 + 当前执行的 task 名，5 个 `testShardN` 任务会逐个出现）。**平时看不到是因为 Gradle 在输出被重定向（管道 / IDE 运行窗 / 后台任务）时自动退化成 `plain`**，包装脚本也显式传了 `--console=plain` ⇒ 必须用户在可交互终端里跑才有效。`--no-configuration-cache` 不可省（见文末空绿形态）；`--continue` 让某片失败后其余片仍跑完，否则进度会提前停在失败点。

**Gradle 核心命令给不了「测试数/失败数」**：`Test` 任务只在结束时才有汇总，一个分片 1600 例跑 2~3 分钟期间它不掌握内部进度。真要做只能给构建加测试监听器（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 里 `tasks.withType<Test> { addTestListener(...) }`）——**已核实 Gradle 9.7 该 API 仍在**：`org.gradle.api.tasks.testing.TestListener` 在 `gradle-testing-base-9.7.0.jar`，`Test` 继承的 `AbstractTestTask` 上有 `addTestListener`/`addTestOutputListener`/`getTestLogging`（`javap` 实测；注意 `Test` 类本身 grep 不到这些方法名，要查父类）。代价＝5 片并行输出交错、8000 例每 100 例一行也有 80 行、监听器与配置缓存兼容性需实跑确认 ⇒ **没进公共构建**，用户已有包装脚本，维持现状。

正确用法（在目标工作树根目录）：
```
powershell -NoProfile -ExecutionPolicy Bypass -File dev-support\testShardsProgress.ps1 -IntervalSeconds 5
```
- 每 `IntervalSeconds` 往**当前终端**刷一行：`[HH:mm] 已跑 mm:ss | 分片 N/5 完成 | 测试 N | 失败 N | 正在: shardX shardY | 日志尾: …`。
- 同时写 `build/test-shards-progress.log`（每次运行覆盖），可 `Get-Content build\test-shards-progress.log -Wait -Tail 20` 另开窗口跟随。
- 默认传 `--console=plain --continue --no-configuration-cache`；`-ExtraArgs "--tests","…"` 追加 gradle 参数，`-NoConfigCache:$false` 复用配置缓存。
- 结束打印各片 tests/failures/errors/skipped/classes 与失败用例清单，退出码继承 gradle。

**两处读数机制要知道**：①分片完成度按 `build/test-results/testShard<N>/TEST-*.xml` 的 **mtime ≥ 启动时刻**过滤（不过滤会开场即显示 5/5＝上一轮残留）；XML 是**跑完才落盘**，所以前几分钟恒 0/5、「正在」列表才是动静。②读 XML 用 `DocumentElement.GetAttribute`（属性式），`$x.testsuite.tests` 在个别文件上会静默算成 0。
**对我的口径**：包装脚本的实时刷屏只在用户自己的终端可见；我代跑全量时仍可调用它，但只能事后读 `build/test-shards-progress.log` 或原始日志汇报——用户问「怎么没看到」时先答「用的是裸 gradlew，没经过包装脚本」，别去怀疑脚本坏了。

**用户最终采纳的方案（20261020「按照你的建议就好」）＝构建脚本不动，不加测试监听器**。日常看进度用包装脚本；临时用裸 gradle 命令时加 `--console=rich --no-configuration-cache --continue`，够判断卡没卡；需要精确计数就看包装脚本或它写的 `build/test-shards-progress.log`。**别再提议往 `mpv-testing.gradle.kts` 加 `addTestListener`**，除非用户明确要。`gradle.properties` 里确认过**没有** `org.gradle.console` 钉死项（只有 `org.gradle.configuration-cache=true`、`caching=false`、`parallel=true`），所以 rich 不会被项目配置覆盖。

## ⚠️ 全量门禁的空绿形态：configuration cache × 分片清单（20261012 T-XmlGap 收口实测）

**现象**：新增测试类之后跑 `testShards`，**各片计数逐字不变**（本轮两轮均为 shard1 1520 / shard2 1272 / shard3 1392 / shard4 1364 / shard5 1399 = 6947），新增的用例根本没跑 —— 全量绿**不覆盖新增测试**。

**根因**：`testShards` 的分片清单在**配置期**由 `buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 的源码扫描算出（`discoveredTestClasses` ← `testFileEntries`），而本仓 `org.gradle.configuration-cache=true` ⇒ 清单被配置缓存钉死，新类不入场。`dev-support/test-shard-weights.tsv` 只影响**均衡权重**、不决定清单，所以「刷新权重表」治不了这个缺口（本轮实测：14 个新增测试类在权重表里命中 0）。

**判据与处置**：见到「新增测试类后各片计数不变」或「全量总例数与新增用例数对不上账」即命中本形态；**收口全量带 `--no-configuration-cache` 重跑**（清单重算）才是有效证据。同理适用于任何「配置期扫描源码产出任务输入」的守卫/门禁任务。

## 20261023 补：`--tests` 多模式坑与 DB 桶清单扩容（T-ShadowEntityResolve W6 / T-PreviewSchemaSessionLeak 实测）

- **一次传多个 `--tests` 模式会报 `No tests found for given includes: [...]`**：本轮同一批 7 个类全报无匹配（各类**单独**传都能跑），改 4 个一次通过、随后又复现——组合数不是决定因素，**别把退出码当判据**。收口口径＝分批跑 + **数落盘 XML 条数**；`BUILD SUCCESSFUL` 且 0 个 XML 是空绿（配置缓存，见上一节），`BUILD FAILED + No tests found` 则是过滤器没匹配上——两者都**不能**读成「跑过了且绿」。
## 20261027 补：磁盘与运行两个权威计数口径（本轮实测）

- **磁盘口径**：`src/test` 下共 **801** 个源文件 = 794 `.kt` + 7 `.java`；其中 `*Test.kt` **776** 个（另 18 个 `.kt` 是非 Test 的辅助类：`SignatureDistroDiscovery`/`AllSectionsConfigurable`/`BannedApiScanSupport`/`DbIntegrationProjectSupport`/`DbIntegrationSeedSupport`/`GeneratedProjectionCompiler`/`ReverseBridge`/`ReverseRoundTripCorpus`/`DialectVerifySupport`/`AlreadyDisposedDiagnostics` 等）。
- **风格三分（互斥，合计 776）**：纯 JUnit **395** / `BasePlatformTestCase` Light **360** / `HeavyPlatformTestCase` Heavy **21**。统计陷阱：有 2 个文件同时出现 `HeavyPlatformTestCase` 与 `BasePlatformTestCase` 字样（KDoc 里提基类名），按「同时含两者即算 Heavy」去重才能凑平 776；直接相加三档会多 2。
- **运行口径权威读数（2026-10-26 正式版门禁）**：`testShards` **8242/0/0/10**（764 个类 XML 齐全，26m57s）+ agent **178/0/0/0**。引用「全量多少例」优先用这条，别再用 8028/8018/8080 等更旧带。
- **守卫族计数**：文件名含 `Guard` 的测试文件 **44** 个 + 以 `SourceScanTest` 结尾 **4** 个；`convention/GuardSelfTestCoverageMetaGuardTest` 的 `GUARD_CLASSES` 实际 **54** 条 `GuardEntry`（数法：`awk '/val GUARD_CLASSES = listOf/,/^\s*\)\s*$/' | grep -c 'GuardEntry('`）。
- **`testSplitHeavy` 默认值是 `false`**（`mpv-testing.gradle.kts:526` 的 `?: false`，T-TestPerf10 转 opt-in）；同文件 :498 的老注释仍写「默认开」，:519 的注释才是现行口径——**读默认值只认 `?:` 后面的字面量，别读注释**。

- **`test --tests <某类>` 报「No tests found」时，先查它是否根本不在默认 `test` 任务里**：`PreviewUnknownColumnAnnotatorTest` 就属 **`testDbSchemaAnnotator`**（清单在 `buildSrc/src/main/kotlin/mpv-testing.gradle.kts:126` 附近的 `dbIntegrationTaskSpecs`）。DB 桶已扩到**七个**：`testDbConsole` / `testDbSelector` / `testDbDiagram` / `testDbExecDocGate` / `testDbDriverPipeline` / **`testDbSchemaAnnotator`**（`PreviewUnknownColumnAnnotatorTest`）/ **`testDbPreviewSideQuery`**（`PreviewSideQueryIntegrationTest`）。**改共享组件（`annotate` 包、`DataSourceSelector`/Schema 校验链等）想跑既有回归时，按桶跑**：`./gradlew testDbSchemaAnnotator`（默认 `test` 里这些类不存在，`--tests` 指定只会得到 "No tests found"）。
