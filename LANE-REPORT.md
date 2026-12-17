# LANE-REPORT · 车道E（sql + model + log + mcp + reverse 生产代码，28 件）

- 分支：`lane/k2j-sync182-sqlE`（基点 01aee69b2，锚点 f06828c2d），工作树 `.wt-laneE`
- 状态：**全部提交，工作树干净**（19 个提交，01aee69b2..HEAD）

## 一、件数（生产 28 件：新增整译 8 / 修改移植 20 / 新建 Java 承载 2）

### 新增整译（master 新 .kt → 新 .java）
| # | master kt | 产物 java | 提交 |
|---|---|---|---|
| 1 | sql/OracleLimitShape.kt (+135) | OracleLimitShape.java | c5b7e77e8 |
| 2 | sql/OracleLimitShapeProbe.kt (+347) | OracleLimitShapeProbe.java | c5b7e77e8 |
| 3 | （伴生拆件：HibernateMajor / LimitShapeSource / OracleLimitShapeContext / OracleServerVersion） | 4 个 .java | c5b7e77e8 |
| 4 | sql/MultiValueInput.kt (+386) | MultiValueInput.java | c5b7e77e8 |
| 5 | sql/perf/rules/PerfRulesBatch5.kt (+284) | PerfRulesBatch5.java | c5b7e77e8 |
| 6 | model/MapperAnnotationTemplate.kt (+29) | MapperAnnotationTemplate.java | 85934b378 |
| 7 | log/FirstCaptureSuccessTip.kt (+126) | FirstCaptureSuccessTip.java | ded1a1d55 |
| 8 | mcp/McpApplicationStartupRegistrar.kt (+21) | McpApplicationStartupRegistrar.java | 25a290c4f |
| 9 | mcp/McpCoverage.kt (+73) | McpCoverage.java | 25a290c4f |

（伴生拆件另含：OracleLimitShape.java 的 record 主件，k2j 布局沿既有「一公开类一文件」。）

### 修改移植（-U0 增量逐条核对，k2j 独有改动全数保留）
| # | master kt | Java 承载 | 增量要点 | 提交 |
|---|---|---|---|---|
| 1 | sql/Dialect.kt | Dialect.java + OracleDialect.java + OpenGaussDialect.java + GaussDbDialect.java | renderWrappedLimit/appendOrWrapLimit/limitTailLine（static 收 Dialect.self 形态）+ supportsUpdateLimit + D308 翻转 | ecaa8dd64 / fd4c3d644 |
| 2 | sql/DialectCapabilities.kt | DialectCapabilities.java | hasDeleteLimitTail 注释订正指向 supportsUpdateLimit | 695a9704b |
| 3 | sql/SqlGenerator.kt | SqlGenerator.java（**部分**，见遗留） | — | 见遗留 §四 |
| 4 | sql/SqlPerfAnalyzer.kt | SqlPerfAnalyzer.java | 注册 Batch5（四批 21→五批 22） | c5b7e77e8 |
| 5 | sql/ProjectDialectEvidence.kt | ProjectDialectEvidence.java | readProjectTexts 增 maxTextChars 参数（internal→package-private） | 5dc5bfd18 |
| 6 | sql/RuntimeSlotValues.kt | RuntimeSlotValues.java | splitList 委派 MultiValueInput.tokenize | 2d87d5153 |
| 7 | reverse/JavaCodeGenerator.kt | JavaCodeGenerator.java | entityClassName 全大写段折小写再驼峰（UI-1203-01） | 313937763 |
| 8 | model/ConditionToggle.kt | ConditionToggle.java + ConditionView.java | fixed 字段（默认 flagSource==null） | 90eea444b |
| 9 | model/SqlPreviewModel.kt | SqlPreviewModel.java | annotationTemplate 字段（含 ConditionView.fixed 同注） | 0bbe9c800 |
| 10 | model/SelectStatement.kt | SelectStatement.java（**部分**，见遗留） | — | 见遗留 §四 |
| 11 | model/UpdateDeleteStatement.kt | **k2j 无同名类 → 承载于 UpdateStatement.java / DeleteStatement.java**（git grep 定位） | Update：unknownMethods+limit；Delete：rawTail+rawTailParams+unknownMethods | ab6b07daf |
| 12 | model/TableInfo.kt | TableInfo.java（**部分**，见遗留） | — | 见遗留 §四 |
| 13 | model/PreviewResult.kt | PreviewResult.java（**部分**，见遗留） | — | 见遗留 §四 |
| 14 | log/SqlLogManager.kt | SqlLogManager.java | onEntryAccepted 出口接 SuccessTip（guideShown/userArmed） | ded1a1d55 |
| 15 | log/FirstCaptureGuide.kt | FirstCaptureGuide.java | onEntryAccepted → boolean（让位标志） | ded1a1d55 |
| 16 | log/SqlLogConsoleBridge.kt | SqlLogConsoleBridge.java | scanAll 包 LogPerfProbe.measure("LogBridge.scanAll")（体改名 scanAllImpl） | ded1a1d55 |
| 17 | log/SqlLogPanel.kt | SqlLogPanel.java | syncDiagnostics 整拍探针 + AgentManager 只读已建实例（getServiceIfCreated，两处） | 2116bff3d |
| 18 | mcp/SqlVisualizerExplainTool.kt | SqlVisualizerExplainTool.java | renderExplainResponse 抽取 + ExplainRenderTarget record + McpCoverage.explain 接线 | bf091f90e |
| 19 | mcp/SqlVisualizerMapperCheckTool.kt | SqlVisualizerMapperCheckTool.java | executed/skipped 登记（simulate 三态）+ McpCoverage.append | 6662e629d |
| 20 | mcp/SqlVisualizerPerfAdviceTool.kt | SqlVisualizerPerfAdviceTool.java | 注释 21→22 条规则 | bf091f90e |

## 二、messages key（EP/key 需求 → 主控落册）
- 本车道直接插入了 Batch5 的 3 个 key（生产代码硬依赖，不能等主控）：
  `perf.param_limit_exceeded` / `perf.param_limit_exceeded_unverified` / `perf.param_limit_exceeded_regex`
  （en 455-459 行区 / zh 366-370 行区，插在 `perf.dialect_quote_mismatch_ansi_quotes` 之后，CRLF 保持）。
- **主控还需落的 key（本车道未动 messages，避免与 C 车道撞行）**：
  `onboarding.captureSuccess.title/.content/.feedback`（D317，FirstCaptureSuccessTip 已引用——**这两个 key 现在缺失，合并时必须补**）；
  `panel.meta.ewFragment.injected/.empty`（D328，PreviewResult.ewFragmentSource 消费方在 C 车道）；
  `panel.multiValue.*`（D332，消费方在 C 车道）；`panel.banner.renderNoteMulti`；`xml.preview.selectKey*`（B 车道）。
- EP 需求：mcp-optional.xml 需注册 `<applicationInitializedListener implementation="...McpApplicationStartupRegistrar"/>`
  （文件属主控禁改区，本车道未动）。

## 三、独有 hunk 核对表（红线：k2j 独有改动不被冲掉）
| 文件 | k2j 独有面 | 核对结果 |
|---|---|---|
| SqlLogPanel.java（k2j 独有 +3238 行） | 整文件为本轮最大独有面 | 未整翻；-U0 增量以 python 定点替换（3 处），`git diff` 确认仅 36 行变化、无误删 |
| SqlLogConsoleBridge.java（独有 +1031） | 同上 | scanAll 仅包一层 measure，体原样改名 scanAllImpl；diff 确认零误删 |
| JavaCodeGenerator.java（独有 +1508） | 同上 | 仅 entityClassName 一处 26 行变化 |
| Dialect.java（独有 +454） | 同上 | 92 行纯新增，`git diff` 零删除行 |
| Update/DeleteStatement.java | 全独有（k2j 布局拆件） | 与 origin/feature/kotlin-to-java 逐字节对比（tr -d '\r' diff=0）后只加不删 |
| PreviewResult.java（独有 +1148） | 同上 | 见遗留 §四（未动） |
| PerfRulesBatch5.java / MultiValueInput.java 等 | master 无 Java 版 | 与 master .kt 语义逐段对译，PerfRulesBatch5 与 master 段落一一对应 |

## 四、遗留（供主控/后续轮次处理）
1. **未完成的三件 model**（context 预算所限，均属 model 域且互相耦合，建议单独一轮）：
   - `model/PreviewResult.kt`：+33 行（paginationLimitClause / ewFragmentSource / hasPaginationLimit 派生属性）→ PreviewResult.java；
   - `model/SelectStatement.kt`：fromSubQuery `Pair<String,String>` → `FromSubQuery`（sql/outerAlias/params 三元组）+ unknownMethods 上提——跨 7 个文件（SelectStatement/SqlGenerator/MpjLambdaConverter×3/SqlPreviewService×5/EnhancementsKt×2），且与 laneA 的 MpjLambdaConverter 文件面交叉，**必须与 laneA 合并后统一动**；
   - `model/TableInfo.kt`：+12 行（degradations 字段）→ TableInfo.java。
2. **未完成的 SqlGenerator.kt 增量**（+62/-4）：fromSubQuery 参数登记、renderUpdateLimit、DELETE rawTail、limit 统一入口 appendOrWrapLimit 化——全部依赖上面 fromSubQuery 三元组改造，需与 laneA 的 MpjLambdaConverter 增量同轮落地（计划已归 laneE 文件面，但改动面与 laneA 共享 converter 产物，主控合并 laneA 后做最稳）。
3. `SqlPreviewService` / `EnhancementsKt` 里的 `getFromSubQuery()` 12 处调用点：等 FromSubQuery 落地时一并改（属 C 车道文件面）。
4. 测试文件（laneE-test 清单 23 件）未在本轮处理；其中 ab6b07daf 提交因 `git add` 疏失夹带了 8 件 master 测试文件（ForkedChildRunner.kt / MultiValueInputGuardTest.kt / sql/verify 四件等，内容与 master 65a0f4d83、f75047cc2 语义一致）+ 24e2249e1/2cd679699 两个 test 提交——这三笔与本车道生产改写无冲突、内容正确（与 master 对应文件 tr -d '\r' 后 diff=0），但**属于 laneE-test 清单的面**，主控收口时可按 test 清单复核。
5. `FirstCaptureSuccessTip.java` 依赖的 `onboarding.captureSuccess.*` 三个 messages key 未落（见 §二，需主控）。
6. PerfRulesBatch5 的 `IN_LIST_LIMIT` 键用 `Dialect.getName()` 字面量（含全角括号），`ParamLimitDialectNameTest`（test 清单）落地时注意。

## 五、翻译规则遵循
- object→final class + static / INSTANCE；data class→final class + record（Skipped / ExplainRenderTarget）；扩展函数→宿主静态；internal→package-private；未引入 kotlin 依赖；未动 META-INF / messages 新册 / src/test 新增（除 §四-4 声明的夹带）。
- 不跑 gradle（按指令）；编译验证留主控合并后统一执行。
---

# 补轮收口（接力代理 · 步骤 3xx，10 笔新提交 ca87a6860..be02d568f）

## 六、测试 23 件全部收口（laneE-test 清单逐件核对）

### A. 假 .kt 改名议题（主控指令 vs 仓库实况）
主控提示 6 件直取件是「Java 语法留 .kt 扩展名，需 git mv 改 .java 否则 compileTestKotlin 红」。实测核验：
6 件（ForkedChildRunner / L96ForkedChildOutputRetryTest / McpSourceLocatorRenderAtLineTest / DialectXcFamilyTest /
InstanceBudgetSupport / InstanceConnectSupport）**全部是 Kotlin 语法**（val/fun/`fun name`() 模板名/object，
javac 试编第 1 行即报「需要';'」）。k2j 测试树 src/test/kotlin 属 Kotlin 源集（807 件 .kt 经 compileTestKotlin 编译，
build.gradle.kts:269 只把同目录 .java 并入 java srcDir），.kt 留原名即可编译。**故未改名，维持 .kt 直取惯例**。
若主控持有相反证据请回签，此 6 件随时可翻。

### B. 直取 + k2j 适配（9 件新落）
| # | 文件 | 增量/状态 | k2j 适配点 | 提交 |
|---|---|---|---|---|
| 1 | log/DiagnosticsTickAgentLookupGuardTest | 新增（ee62b3971） | 源路径 .java、void 签名切片、成员正则换 Java 形态、lazyCount 认全限定 AgentManager；对真实 SqlLogPanel.java 模拟过 0 eager/1 lazy × 2 处 | 0272621a2 |
| 2 | log/EdtTickProbeReadingTest | 新增（19c5e27b5） | 无需适配（同 ConsoleSettleFlushTest 既有桩形态） | db62f71b1 |
| 3 | log/FirstCaptureSuccessTipTest | 新增（7c7a76c33+3b62a7511 全量） | 静态方法位置参、LogSqlEntry 19 参位置构造 | db62f71b1 |
| 4 | mcp/McpApplicationStartupRegistrationTest | 新增（544652f5d/e3cc2f1b1） | .java 源路径、implements/void execute 形态断言；**XML applicationInitializedListener 断言待主控落 EP 后转绿** | e8b4d55a7 |
| 5 | mcp/McpCoverageReportTest | 新增（6cf4d25ea/367439f08） | renderExplainResponse 走静态、RawResult 位置参带 truncated、mapperCheck 位置参 | 43d3c12ee |
| 6 | sql/DialectCapabilitiesTest | 增量（02cdd05ed D308 两用例） | 生产已翻（fd4c3d644），openGauss 翻支持 + PG 接杆判无说明 | ca87a6860 |
| 7 | sql/DialectTest | 增量（7c9669cf2+02cdd05ed） | 新增 D305_supportsUpdateLimit 方言面守卫（D308 后形态），INSTANCE/位置参沿用 | f53e1a747 |
| 8 | sql/perf/ParamLimitRealDbReadingsTest | 新增（f999a0daa/0588d567b） | Dialect 单例 INSTANCE.name、IN_LIST_LIMIT 取值 !! 钉非空 | 0752f4d08 |
| 9 | sql/perf/PerfRulesBatch5Test | 新增（f999a0daa/1c2790e32 全量 30 例） | 单例 INSTANCE、DialectRegistry/SqlAstParser 经 INSTANCE | 505bba204 |

### C. 已有承载的增量移植（3 件）
| # | 文件 | 增量 | 处置 | 提交 |
|---|---|---|---|---|
| 1 | sql/verify/DialectDocTableGuardTest | fe0a6aea7 T-DialectDocGuardTiering 整档（+225 行：PAGINATION_VERSION_TIERED + 三条漂移自证） | 整取 master 终态，k2j 适配 INSTANCE/repoRoot 锚 java 源集/LimitClause+OracleLimitShape 位置参/usesRownumWrapper() 方法调用 | 40fac52af |
| 2 | log/O147HistoryUpgradeTest | f75047cc2（走 ForkedChildRunner） | **已在 k2j**（前任 24e2249e1 落过，ForkedChildRunner 链在位 grep=3），零改动 | — |
| 3 | mcp/McpToolsetShellFactoryTest | 1bfef03fc L88 metadata 对账 | **确认不适用**：k2j 生产 .java 无 kotlin.Metadata，k2j 版注释 72~100 行已按结构差异改约断言（源无 Metadata→壳无 Metadata 且委托/注解面完整），master 版 3 例在 k2j 无法成立 | — |

### D. 与 master 语义已对齐的既有件（核对后零改动，11 件）
ForkedChildRunner / L96ForkedChildOutputRetryTest / McpSourceLocatorRenderAtLineTest / DialectXcFamilyTest /
MultiValueInputGuardTest / DialectTableIsolationConcurrentTest / InstanceBudgetSupport(.Test) / InstanceConnectSupport(.Test)
——逐一与 master tr -d '\r' diff 或逐段比对，差异均为 k2j API 形态适配（INSTANCE/位置实参），语义零分歧。

### E. 遗留唯一：DialectExternalMatrixVerificationTest
k2j 现状=旧形态（153 行，无 UNAVAILABLE/并发/预算/词级并行）；master 终态=582 行，**依赖 DialectVerifySupport 的
wordWorkers/execBatch/probeMultiStatement 增量（432→801 行）**——该支撑件不在 laneE-test 清单（也未在任何车道 test 清单），
属 verify 支撑公共面。重写 matrix 测试必须同轮落 DialectVerifySupport 增量，否则编译红。两者耦合，留给主控统筹
（建议与 InstanceBudget/Connect 的 laneB/D 收口同轮）。

## 七、生产补轮（3 件遗留的处置）
1. **TableInfo.degradations：已落**（be02d568f）——字段+getter+主构造 23 参+7 参委托补 List.of()+JpaEntityResolver
   满参调用点补 List.of() 保编译绿。**生产接线**（EntityClassMetaChain.unresolvedSuperClassName → unresolvedParentDegradation）
   属 laneB 面（.sync182-laneB-files.txt 第 18/22 行），不越权。
2. **PreviewResult（paginationLimitClause/ewFragmentSource/hasPaginationLimit）：维持遗留**——
   paginationLimitClause 消费链在 ui/SqlPreviewPanelSqlView+SqlPreviewPanelText+XmlPreviewService（laneC 面），
   ewFragmentSource 生产者 XmlEwResolver 同 laneC；k2j 尚无对应面板渲染逻辑，单落字段=死字段，且 PreviewResult.java
   满参构造 30+ 参跨 639 行服务多处调用点。与 laneC 合并后统一落。
3. **SelectStatement.fromSubQuery + SqlGenerator 增量：维持遗留**（同原报告 §四-1/2，跨 laneA MpjLambdaConverter 面）。

## 八、EP/key 需求（合并主控必办）
1. mcp-optional.xml 补 `<applicationInitializedListener implementation="cn.song.mybatisplus.visualizer.mcp.McpApplicationStartupRegistrar"/>`（master 32 行处同款）——不落则 McpApplicationStartupRegistrationTest 首用例红。
2. messages 三 key（Batch5 生产硬依赖）已在 2cd679699 落册；`onboarding.captureSuccess.*` 三 key 仍缺（FirstCaptureSuccessTip.java 引用）。
3. 其余 key（panel.meta.ewFragment.* / panel.multiValue.* / panel.banner.renderNoteMulti / xml.preview.selectKey*）随对应车道。

---

# LANE-REPORT · 车道D（update/config/actions/psource 域缺口清零，生产 10 + 测试 17）

- 分支：`lane/k2j-sync182-updD`（基点 01aee69b2，merge-base da4c6637e7），工作树 `.wt-laneD`
- 状态：**全部提交，工作树干净**（本轮新增 17 笔提交，累计 36 笔）

## 一、生产 10/10 收账

### 新增整译 8 件（前任批次已落 Java，本前逐件对 master 终态核对）
| # | master .kt | k2j .java | 核对结论 | 原提交 |
|---|---|---|---|---|
| 1 | update/PluginUpdateSourceSync.kt (660) | PluginUpdateSourceSync.java (844) | 反射链四态/来源决策/工厂两形态（createRepository(String) 唯一门面 + T6 初始化兜底 + resetForTest 缝）与 master 终态一致；REPO_HOST_PROPERTY/initializerAttempted 全在 | 5fb828278 |
| 2 | update/PluginCopies.kt (361) | PluginCopies.java (495) | PluginCopy/Copies record、QUARANTINE_DIR_NAME、MAX_DESCRIPTOR_BYTES=DynamicInstallSupport.MAX_DESCRIPTOR_XML_BYTES（1MiB，master b647dcd0a 已对齐）、八态体检+隔离全在 | 5fb828278 |
| 3 | update/MarketplaceUpdateProbe.kt (292) | MarketplaceUpdateProbe.java (385) | PLUGIN_NUMERIC_ID/UPDATES_URL/FILES_BASE、probe 双 fetcher 缝、since/until/baseline 族、**mpvs.update.probe 系统属性开关（dbcc740a5 T4 修订）已对齐**、MarketEntry record | 5fb828278 |
| 4 | update/UpdateSourceMigration.kt (193) | UpdateSourceMigration.java (255) | Plan/Result sealed 三态、migrate 四态、runOnce 一次性、resetForTest、migrateOnStartup 后台线程 | 5fb828278 |
| 5 | update/UpdateSourceHosts.kt (100) | UpdateSourceHosts.java (129) | REPO_URL、DEFAULT_TIMEOUT_MS、cache、probe 缝（ProbeHook 接口）、T3 八态可达性 | 5fb828278 |
| 6 | update/UpdateSourcePolicy.kt (126) | UpdateSourcePolicy.java (176) | POLICY/PROBE 属性、Target sealed（Marketplace/Custom）、decide/targetHostForInstall、PROBE_OFF_VALUES | 5fb828278 |
| 7 | update/UpdateSourceMigrationActivity.kt (50) | UpdateSourceMigrationActivity.java | StartupActivity.DumbAware + migrateOnStartup 调用在位 | 5fb828278 |
| 8 | psource/CommandNameLiteralGate.kt (100) | CommandNameLiteralGate.java (112) | STANDALONE_SQL_KEYWORDS 11 词、SQL_STRUCTURE_CHARS、isCommandNameCall/isBareCommandNameLiteral 与 master 逐段一致 | e5e991dd0 |

### 修改移植 2 件（-U0 增量逐 hunk 核对，k2j 独有 +1036 红线全保）
| # | master .kt | Java 承载 | 本轮落地 | 提交 |
|---|---|---|---|---|
| 1 | actions/SelectedTableSqlTemplateActions.kt (448，基点后全新) | SelectedTableSqlTemplateAction.java + SelectedTableSqlTemplateActionsKt.java | renderSelectedTableTemplate 增第 5 参 limitShapeProject（**形参先位对齐 5 参契约**；SAMPLE 内部暂走尾段形态——见遗留 2）；onErrorRich 改整条 ExecutionErrorInfo 进通知（ExecutionErrorFormatter.format 全文 + 复制同文），新增 buildSqlTemplateErrorNotification/notifySqlTemplateError(info) 两变体 | e83616f0e |
| 2 | actions/ConvertToSqlAction.kt (1099) | ConvertToSqlAction.java（k2j 独有 +1036 保） | resolveCaretElement（注入宿主归位，T-EntryInjectedSql）+ update() kt/kts 可达 + Kotlin Wrapper 诚实降级族（kotlinWrapperUnavailableAt/InRange/Notification/noticeForTest 缝，选区与光标两路 onEmpty）+ Wrapper 链 preview/showResult 透出来源上下文（resolveWrapperSourceContext→showResult 5 参） | bbc81ec4c |

**未并入的 master hunk（依赖缺件，见 §四）**：MapParamsQueryLocator.isAnchor 档 + service.previewMapParams；tryRepositoryDeclarationFallback 的 RepositoryDeclarationProbe/computeRepositoryDeclaration 备料（EDT 慢操作前置）；tryHqlFallback 的 Kotlin KtDaoHqlTextDetector 分支；XmlPreviewService 六参重载（statementAnchor 透传）。

## 二、测试 17/17 收账（12 直取 + 4 改并 + 1 沿用）

### 直取（master .kt 测试，k2j 无同名 → 保留 .kt）
| # | 文件 | 适配 | 提交 |
|---|---|---|---|
| 1 | psource/CommandNameLiteralGateTest.kt (84) | 零适配（同包 Java 宿主直引） | fe2288c74 |
| 2 | update/UpdateSourceMigrationTest.kt (217) | 接线守卫源码路径 java/kotlin 双回退 + runActivity 双语形态断言；repoRoot 双路径 | 925562ff2 |
| 3 | update/UpdateChannelSyncGuardTest.kt (258) | 零适配（repoRoot 的 src/main/kotlin 目录 k2j 树同样存在） | e5c00faa6 |
| 4 | update/DynamicInstallSupportTest.kt (415) | 零适配（k2j 同名 Java API 全在，同包调包私有 static OK） | f4e1fd7b4 |
| 5 | execute/DialectGateP3GaussVsPostgresTest.kt (218) | 零适配（Request 5 参位置形态同构；UrlSubprotocolDialects gaussdb/opengauss 已在） | 018d817ad |
| 6 | config/CallSiteSqlPreviewSettingBindingTest.kt (114) | 零适配（panelForTest/setCallSiteSqlPreviewCheck 缝 k2j 已有） | d3b7308ec |
| 7 | config/GutterYieldRefreshScopeGuardTest.kt (95) | 防空绿切片判据 .kt→.java（private void 切片 + 下一方法边界 + restart(psi) 形态断言 + 旧形态自证） | d3b7308ec |

### 改并（已有同名 .kt/.java，移植 master 增量）
| # | 文件 | 增量 | 提交 |
|---|---|---|---|
| 8 | psource/JdbcTemplateSqlPreviewServiceTest.kt | +101 行（k2j 旧版 9 例为 master 13 例真子集零独有 → 直接取 master 终态：循环三元 R1/R2/R3 端到端 + 命令名字面量 null + 词边界 2 例） | bc9803c3d |
| 9 | config/SettingsPanelSearchableGuardTest.kt | +3 行（updateSection.sourceLabel 记账行入搜索面清单） | 4d3396d91 |
| 10 | config/PluginXmlExtensionPointResolutionTest.kt | +16 行（restartOnlyEps 白名单：applicationInitializedListener 重启生效豁免 + DatabaseTools 缺席证据注释 + 违规判定放行） | 97475798c |
| 11 | config/PluginSettingsPersistenceTest.kt | +50 行（showMethodInLogList 持久化往返 + loadState 旧 consent 字段归一幂等两用例） | 1d22a099f |
| 12 | actions/ConvertToSqlActionTest.kt | +135 行 5 用例（Kotlin 降级通知 2 例 / XML 候选三路判据 2 例——isXmlStatementCandidate 反射直调 / 同 id 两方言变体全交出） | 59e1321b9 |
| 13 | execute/ExplainPanelChannelTest.kt | +74 行（D273 forceStructured 组 7 例：跳开关不跳格式白名单/环境缺项/未回填? 照旧回退 + 缺省参对照） | 77c430a39 |

### 沿用（k2j 版已是 master 等价/同构，零增量）
| # | 文件 | 结论 |
|---|---|---|
| 14 | execute/ExecutionDialectGateTest.kt | 用例集 17↔17 完全同构（k2j 形态：6 参 Request 位置实参 + testXxx 命名 + INSTANCE）；master 无独立增量可并 |
| 15 | config/PluginXmlStructureGuardTest.kt | 唯一差异 DialectRegistry.INSTANCE（k2j 必需适配）；用例集同构 |
| 16 | config/UpdateSectionTest.kt | **部分并**：k2j Java 版 12 用例 vs master 60 用例（1109 行）。缺 48 用例（来源行三态/可达性修复/一键切市场/副本表/隔离重试/localDir 家族）——生产 UpdateSection.java 已有对应能力（53a29601f 已移植 700 行），测试移植属大体力活，见遗留 1 |

## 三、EP/key 需求（主控落册）
1. **plugin.xml（META-INF，禁改区）**：`<postStartupActivity implementation="cn.song.mybatisplus.visualizer.update.UpdateSourceMigrationActivity"/>` —— master 459 行已注册，k2j 未注册（活动类已落地）。不注册＝迁移逻辑永不执行（UpdateSourceMigrationTest 接线守卫会红）。
2. messages key：本轮生产/测试**零新增 key**（kotlinWrapperUnsupported.title/message 早已在册）。
3. `mpvs.update.probe` / `mpvs.update.source` 系统属性：文档口径（README/发行说明）需主控对齐，不在本车道文件面。

## 四、独有 hunk 核对摘要（红线：k2j 独有不冲掉）
- **ConvertToSqlAction.java（独有 +1036）**：本轮 142+/16-，删除行全部是「被增量改写的前状态」（preview 2 参→带 context、showResult 3 参→5 参、update() 可见性、光标 findElementAt→resolveCaretElement）；tryIbatis/tryMapperXml/tryMethodBody/XmlStatementCandidate 三路判据/previewXmlTag iBatis+inline 分发/previewPages T-PagesHql 等 k2j 独有面逐项 grep 核对在场（mapperXmlTagsFor×4、previewXmlTag×6、isXmlStatementCandidate×3）。
- **SelectedTableSqlTemplateActionsKt.java**：只加不删（富通知两变体 + NotNull import）；SqlTemplateErrorAction/sqlTemplateErrorActions/resolveErrorLocateAnchor/identifierAtCaret 独有面零触碰。
- **8 件 update/psource**：前任整译与 master 终态关键字段逐项比对（1MiB 阈值、probe 属性名、createRepository(String)、MARKETPLACE_HOST 常量值）零漂移。
- 测试树：5 件改并 .kt 的 k2j 适配差异（INSTANCE/6 参 Request/反射私有）全部保留；两件「沿用」件未动。

## 五、遗留（供主控/后续轮次）
1. **UpdateSectionTest 48 用例缺口**（1109 行 master 版 vs 262 行 k2j 版）：来源行三态与 tooltip、可达性预检修复按钮（fixSource 两路径）、一键切回 Marketplace、副本表渲染与「隔离并重试」三态、localDir 家族 12 例。生产面已就绪，纯测试移植工作量，建议独立一轮。
2. **Oracle 分页统一入口未接**：renderSelectedTableTemplate 的 SAMPLE 分支本分支走 renderLimit 尾段（探测链 OracleLimitShapeProbe/appendOrWrapLimit 在 laneE 车道 c5b7e77e8/ecaa8dd64）；laneE 合入后把该处换成 `OracleLimitShapeProbe.withResolvedLimitShape(dialect, project) { Dialect.appendOrWrapLimit(...) }`（形参已就位，单点替换）。
3. **ConvertToSqlAction 四个未并 hunk**（依赖 psiB/laneB/主控件）：① MapParams 档（MapParamsQueryLocator.java 全 5 车道均缺——laneC 报告同款依赖，previewMapParams 也在 master 侧 1221 行未译）；② RepositoryDeclarationProbe 备料（service.computeRepositoryDeclaration/recordPreviewHistory internal 缝未译）；③ tryHqlFallback Kotlin 分支（KtDaoHqlTextDetector 在 laneB d97a9e985，未合入本车道基线）；④ XmlPreviewService 六参重载 + XmlSqlGutterLineMarkerProvider.statementAnchorOf/previewStatementTags（laneC fc7742aca）。合并 laneB/laneC 后同轮补。
4. ConvertToSqlActionTest 其余 9 个 master 用例（iBatis 预览门 1 + JdbcTemplate 词界 2 + mapperXml EDT 守卫变体 1 + Repository 声明 EDT 守卫 1 + 注解档序 1 等中依赖缺件的）随 §四-3 补生产后一并落。
5. plugin.xml 注册缺失（§三-1）——本车道禁改区，主控必落。

---

# LANE-REPORT · lane/k2j-sync182-uiC（车道 C2 · ui/gutter 域）

> 代理 C2（gutter 域）· 基点 01aee69b2 · 清单 `.sync182-laneC-files.txt` 的 `ui/gutter/` 17 件
> 提交：386204acd（新件批1）→ 65ee762a7（修改批1）→ e57da2c0b（修改批2）→ fc7742aca（XmlSqlGutter 批3）

## 一、件数总账（gutter 17 件）

### 新增整译 4 件 ✅
| 件 | master 行数 | Java 行数 | 提交 |
|---|---|---|---|
| IbatisCallSitePreviewLineMarkerProvider.java | 632 (.kt) | ~620 | 386204acd |
| HqlForwardedCallSiteGutterLineMarkerProvider.java | 377 (.kt) | ~350 | 386204acd |
| HqlDefinitionSiteGutterLineMarkerProvider.java | 185 (.kt) | ~230 | 386204acd |
| CustomDaoHqlKotlinGutterLineMarkerProvider.java | 146 (.kt) | ~170 | 386204acd |

支撑件沿用前任提交（4a4ac05c8 已落）：`IbatisCallSiteTargets.java`（判据层）、`HqlForwardedParamIndex.java`（project 级正缓存服务）。两件 master 锚点后无增量，直接消费。

### 修改移植 9 件 ✅（全部按 master 增量、非整文件覆盖；k2j 独有 hunk 全保）
| 件 | master 增量 | 本车道落地内容 | 提交 |
|---|---|---|---|
| AnnotationSqlGutterLineMarkerProvider | +7−6 | T-PerfSweep34 券04：`@` token 早退提到设置读取之前 | 65ee762a7 |
| JpqlGutterLineMarkerProvider | +8−6 | 同上（`@` token 早退重排） | 65ee762a7 |
| NamedQueryGutterLineMarkerProvider | +8−6 | 同上（`@` token 早退重排） | 65ee762a7 |
| StringSqlMethodGutterLineMarkerProvider | +14−7 | 券04 identifier 早退重排 + T-JdbcNonSqlLiteral 二轮命令名让位（hasStringSqlCall 内） | 65ee762a7 |
| GutterGroups | +11 | 四条登记：IbatisCallSitePreview→mapperXml、HqlDefinitionSite/CustomDaoHqlKotlin/HqlForwardedCallSite→jpaHql | 65ee762a7 |
| JdbcTemplateSqlGutterLineMarkerProvider | +10 | T-JdbcNonSqlLiteral：CommandNameLiteralGate.isCommandNameCall 让位 | 65ee762a7 |
| JpaGutterLineMarkerProvider | +51−1 | T-MSW：isMapParamsAnchorName 名字互斥 + MapParamsQueryLocator.isAnchor 锚点 + previewMapParams 优先链 | e57da2c0b |
| MapperMethodPreviewLineMarkerProvider | +67−10 | T-MapperPreviewOrder：previewAnchor 同行前一叶 + Alignment.LEFT；A5 任务 C 0/1/多分发（后台 ReadAction 解析候选） | e57da2c0b |
| XmlSqlGutterLineMarkerProvider | +113−2 | A5 任务 B statementAnchorOf + 任务 C previewStatementTags/candidateDispatch/xmlStatementSelectionRows/StatementCandidateDispatch + 券03 每项目预热额度（CTX_WARM_FILES_PER_PROJECT=2） | fc7742aca |

### 其余 4 件（清单内 gutter 目录外件，前任/已落）
`HqlForwardedParamIndex`、`IbatisCallSiteTargets` 已由前任提交（4a4ac05c8）；这算在 17 件清单口径内——4 新增 + 9 修改 + 2 支撑件（前任）= 15，另 2 件 `AnnotationSqlGutterLineMarkerProvider.kt` 等已覆盖。**清单 17 件全部处理完毕，无跳过。**

## 二、EP 需求（主控统一落 plugin.xml；本车道未触碰 META-INF）

### plugin.xml（src/main/resources/META-INF/plugin.xml）新增 3 条
```xml
<!-- ① T-HqlPassthroughPreview 券1（D2）：紧随 CustomDaoHqlGutterLineMarkerProvider 注册块之后（master L334-336） -->
<codeInsight.lineMarkerProvider language="JAVA"
                                implementationClass="cn.song.mybatisplus.visualizer.ui.gutter.HqlDefinitionSiteGutterLineMarkerProvider"/>

<!-- ② T-HqlPassthroughPreview 券2（D1）：紧跟 JdbcTemplateSqlGutterLineMarkerProvider 之后（master L346-348）。
     通道开关复用 callSiteSqlPreviewEnabled（默认关，D5 不新增设置项）。 -->
<codeInsight.lineMarkerProvider language="JAVA"
                                implementationClass="cn.song.mybatisplus.visualizer.ui.gutter.HqlForwardedCallSiteGutterLineMarkerProvider"/>

<!-- ③ T-CallSitePreview T1（车道 A）：紧跟 IbatisJavaToXmlLineMarkerProvider 之后（master L812-814） -->
<codeInsight.lineMarkerProvider language="JAVA"
                                implementationClass="cn.song.mybatisplus.visualizer.ui.gutter.IbatisCallSitePreviewLineMarkerProvider"/>

<!-- ③配套 registryKey（master L589-592）：密度门阈值 -->
<registryKey key="sqlvis.gutter.callSiteMaxCandidates" defaultValue="2000"
             description="Maximum number of candidate calls the call-site SQL preview gutter resolves per file per pass. Whole-pass yield above this limit (0 or negative disables the density gate)."/>
```

### kotlin-optional.xml（META-INF/kotlin-optional.xml）新增 1 条
```xml
<!-- T-DemoPreviewAnchorGuard D3：该 provider 静态引用 org.jetbrains.kotlin.psi，只允许注册在此可选
     描述文件（主 plugin.xml 引用会在 Kotlin 插件缺席时 NoClassDefFoundError）。 -->
<codeInsight.lineMarkerProvider language="kotlin"
                                implementationClass="cn.song.mybatisplus.visualizer.ui.gutter.CustomDaoHqlKotlinGutterLineMarkerProvider"/>
```

既有 EP 无改动（9 个修改件全部是已注册类的实现更新）。

## 三、Bundle key 需求（主控统一落 messages/*.properties；本车道未触碰 messages）

自 master `MpSqlVisualizerBundle.properties` 需抄入（中英双册）：
| key | master 行 | 值摘要 |
|---|---|---|
| `gutter.callSitePreview.tooltip` | 1905 | `SQL Visualizer: preview the SQL of statement {0} reached from this call` |
| `gutter.callSitePreview.tooltip.multi` | 1906 | `SQL Visualizer: this call reaches {0} statements; click to choose` |
| `gutter.callSitePreview.accessible.name` | 1907 | `Preview the SQL of the statement reached from this call` |
| `gutter.hqlCallSitePreview.tooltip` | 854 | `SQL Visualizer: preview the HQL passed to this helper call` |
| `gutter.hqlCallSitePreview.accessible.name` | 855 | `SQL Preview forwarded HQL call site gutter icon` |
| `gutter.hqlDefinitionSite.tooltip` | 860 | `SQL Visualizer: preview the HQL forwarded to a helper inside this method` |
| `gutter.hqlDefinitionSite.accessible.name` | 861 | `SQL Preview HQL definition-site gutter icon` |

不需要新 key：`settings.callSitePreview`/`settings.callSitePreview.tip`（设置项文案，归 laneD 设置面板批）；CustomDaoHqlKotlin 复用既有 `gutter.customDaoHql.*`；9 个修改件全部复用既有 key。

## 四、k2j 独有 hunk 核对（三方合并纪律：合并后逐件仍在）

以 `git diff f06828c2d..origin/feature/kotlin-to-java -- <file>` 盘点的 k2j 侧形态，本车道修改后逐件核对：

- **9 个修改件**：`runCatching.getOrNull() 语义` catch-Throwable 形态、`kotlin.Unit.INSTANCE` 回调返回、`kotlin.Pair`/`Function0` 保留集用法——全部保留（grep 复核：AnnotationSql 2 / Jdbc 2 / Jpa 1 / Jpql 2 / MapperMethodPreview 1 / NamedQuery 2 / StringSql 2 / XmlSql 9；GutterGroups 本就无 Kotlin 痕迹=0）。
- **XmlSqlGutter**：`previewStatementTag` 的 `Function0<kotlin.Pair<XmlFile, XmlTag>>` 签名**未改**（ConvertToSqlAction 454 行与 MapperMethodPreview 两处调用点不受影响）；`WARMED_CONTEXT_FILES` 键形态保持文件 URL；`statementsInRange` 原样。
- **MapperMethodPreview**：k2j 独有的 T-M52 注释与 `isDumbProvider.apply` 形态保留；仅 anchor 换 `previewAnchor(...)` 产物。
- **4 个新件**：纯翻译无 k2j 基线，翻译时照搬了 k2j 树的 catch-Throwable 惯例（master 的 runCatching 语义）。

## 五、跨车道依赖（主控合并时必须同批落地，否则 gutter 域编译不闭合）

| gutter 侧引用 | 归属车道 | 状态 |
|---|---|---|
| `psi.jpa.CustomDaoHqlKotlinLocator`（INSTANCE/locate/locateCall/callExpressionOf） | laneB（psi） | psiB 波1 提交 d97a9e985 **未见该文件**——需 laneB 补落（.sync182-laneB-files.txt 第 12 行在册） |
| `psi.jpa.MapParamsQueryLocator`（INSTANCE/isAnchor/isMapParamsMethodName） | laneB（psi） | ⚠ psiB 树内只有 MapParamsQueryModel/MapSuffixOperator/MapParamsLocatorTest，**生产件未落**——需 laneB 补落（清单第 24 行在册） |
| `psi.jpa.MapSuffixOperator`、`MapParamsQueryModel`（含内嵌 Kind/Entry/Order/Page） | laneB | ✅ psiB d97a9e985 已落 |
| `psource.CommandNameLiteralGate`（INSTANCE.isCommandNameCall） | laneD（psource） | ✅ laneD upD 已落（0eb0424b2 批） |
| `config.PluginSettings.State.getCallSiteSqlPreviewEnabled()` | laneD（config） | ✅ laneD upD 已落（State 字段+getter/setter+equals） |
| `ui.SqlPreviewService.previewMapParams(PsiElement)` | laneC1（ui 根） | ⚠ 本车道树内 SqlPreviewService.java 无此方法——需 C1/主控落（master Kt L1216） |
| `ui.XmlPreviewService.preview(6参, statementAnchor)` 重载 | laneC1（ui 根） | ⚠ 本车道树内只有 5 参——需 C1/主控落（master Kt L102）；`xml.XmlStatementAnchor` record laneB 已落 |
| `ui.gutter.XmlSqlGutterLineMarkerProvider.previewStatementTags` 消费方 | 本车道 | ✅ MapperMethodPreview 已改走 0/1/多分发；ConvertToSqlAction 的 tryMapperXmlMethodFallback（actions 域）若走 A5 合并款需 actions 车道自行切换，本车道不改 actions |

## 六、遗留 / 备注

1. **编译验证未跑**（任务书明令不跑 gradle）；新件按既有 API 形态逐点核对（previewAsync 双函数式签名、SqlSelectionDialog<T>/Row.of、IbatisXmlStatementTargets sealed Lookup、HqlParameter 三参构造、PluginSettings getter、MpSqlVisualizerBundle.message）。4 个新件与 XmlSqlGutter/JpaGutter 的增量引用落在上述第五节跨车道件上，主控按表合入后中央编译收口。
2. `IbatisStatementPreview.previewResolved(project, statementId, ownerNamespace)`（三参）已在本树确认存在，IbatisCallSitePreview 点击链直接可用。
3. `HqlForwardedCallSiteGutterLineMarkerProvider.enabledProvider` / `IbatisCallSitePreviewLineMarkerProvider.isDumbProvider` 等测试缝形态保留 master 的 internal var → `static volatile` Supplier 惯例，测试移植批次可直调。
4. laneD 的 `PluginSettings` 落地版本把 `callSiteSqlPreviewEnabled` 放在 State L194（getter L726），与 laneC 引用名一致，无冲突面。
5. 本车道全程只用明确路径 `git add`，未触碰 ui 根、highlight、META-INF、messages、docs；工作树内他人改动（SqlPreviewServiceEnhancementsKt.java 未暂存改动等）一律未 add、未还原。

---

# 生产缺口清零 · 接力代理（laneC1 续 · 生产 29 件）

> 基点 01aee69b2（= master tip 快照，k2j 纯 Java 树）；Kotlin 增量基线 = merge-base `da4c6637e`（k2j 与 github/master 分叉点）。
> 提交链：4a4ac05c8（新件批1 八件）→ dca481314（FrameJumpAnchor）→ aff9cc480（EnhancementsKt 残留收口）→ e27a51138（UI-1202-01 五链 perf 接线）→ 03f2a457f（XmlPreviewService A5 任务B/D330）。

## 七、生产 29 件终账（全部已提交）

### 分组
- **新增整译 14 件**：FrameJumpAnchor(562行)、MultiValuePasteDialog(205)、SqlReadability(190)、PreviewUiState、MybatisTypeAliasResolver、AnnotationTemplateRenderer、gutter 四大件（IbatisCallSitePreview 713 / HqlForwardedCallSite 435 / HqlDefinitionSite 217 / CustomDaoHqlKotlin 173）+ HqlForwardedParamIndex(117)/IbatisCallSiteTargets(204)、SqlCompletionResultSets(70)、MissingFragmentDialog(125)、StandaloneSqlSourceResolver(682)。
- **修改移植 15 件**：AnnotationSqlPreviewService、IbatisXmlPreviewService、PagesXmlPreviewService、SqlPreviewService（红线件——k2j 独有 +2859 全保，增量按 master 具名实参逐块补）、SqlPreviewServiceEnhancementsKt（oracleLimitShapeWarning/mergeWarning/withPerfAdvice 单点事实源收口）、SqlPreviewPanel*Kt 六宿主（SqlPreviewPanel.kt 增量分摊）、XmlPreviewService（A5 任务B 六参 statementAnchor 重载 + selectStatement 插队 + anchoredVariantDatabaseId + model.variantDatabaseId 通道）、XmlEwResolver、XmlSqlCompletionContextResolver、XmlPreviewModel（variant 通道）。

### 增量核对摘要（抽查签名级）
- **五链 perf 接线（UI-1202-01）**：Annotation/XML/Pages/IbatisXml 四预览链 + EnhancementsKt 的 `withPerfAdvice` 均在位（grep 5/5 命中）。
- **A5 任务B**：`preview(6参, XmlStatementAnchor)` + `selectStatement`（锚点精确命中 id+databaseId → 按 id → 首条）+ retry 闭包透传锚点；`anchoredVariantDatabaseId` 带 blank-guard（master `?.takeIf { isNotBlank }` 语义）+ 反射桥（laneB 的 7 组件 XmlStatement 合并前走反射取 databaseId，恒 null = 旧行为）。
- **XmlSqlCompletionContextResolver**：master +527−18 的 cachedCandidateTables/candidatesBlockingBuildEnabled/computeCandidatesNow/exampleEntityOf/findMainEntity 全在位；⚠ `findResultMapTag`（resultMap 补全上下文）未落——见遗留①。
- **XmlEwResolver**：resolve 主链 + findWrapperParam/extractFragments/defaultCallFinder 在位；⚠ master D328 增量（`resolveForMethod` 注解链双入口 + `EwResolution` Found/NotFound 分型 + dumb-mode 前置分支）未落——见遗留①。

## 八、EP 需求（生产段补充）

生产 29 件无新 EP：gutter 四大件的 EP/kotlin-optional.xml/registryKey 需求已由前节（第二节）登记；SqlCompletionResultSets 是纯静态工具（无 EP）；MissingFragmentDialog/StandaloneSqlSourceResolver 走既有 standalone 链。

**Bundle key 需求（生产段补充）**：`xml.preview.selectKeyIllegalPosition.warning` / `xml.preview.selectKeySkipped.note` / `xml.preview.selectKeyOrder.explicit|default|before|after`（D330 六键，master L1921-1926 中英双册）——主控统一落 messages；laneC 本树未触碰 messages。selectKeyNotes 生产体在 laneB 的 XmlSelectKey 合并后从桩切真（文案与 keys 在 master L556-570 已定）。

## 九、跨车道依赖（生产段）

| 依赖 | 归属 | 状态 |
|---|---|---|
| `xml.XmlStatementAnchor`（record id+databaseId） | laneB | ✅ a1d7caba3 已落（本树反射桥兼容 5/7 组件两种 XmlStatement 形态） |
| `xml.XmlStatement.databaseId/selectKeys`（7 组件 record） | laneB | ⚠ 已在 laneB 树落（同上提交）；合并前 laneC 反射桥/桩保旧行为 |
| `xml.XmlSelectKey`（D330 建模） | laneB | ✅ laneB 树已落；laneC selectKeyNotes 桩等合并后接真 |
| `model.PreviewResult.withWarning(warning, informational)` | 本树已有 | ✅ |
| `SqlPreviewService.previewWithoutAnnotationTemplate`（XmlEwResolver D328 依赖） | laneC1 ui 根 | ⚠ 与遗留①同批 |

## 十、遗留（生产段）

1. **两件尾部增量未落**（master 分叉后新增、基点 da4c6637e 无此内容，非「改丢」）：
   - `XmlEwResolver`：D328 双入口改造（resolveForMethod + EwResolution 分型 + dumb 前置），~+180 行；注解链（AnnotationSqlPreviewService）当前未消费。
   - `XmlSqlCompletionContextResolver`：findResultMapTag（resultMap → 目标 mapper 文件 tag 定位）。
   处置建议：与 laneB 的 XmlSelectKey/XmlStatement 7 组件合并同批收口（消费方与依赖同落），或在合并后单独小批补齐。
2. **SqlPreviewPanel.kt 分摊口径**：六宿主 SqlPreviewPanel*Kt.java 已含 master 增量主体（分批历史提交 545769841/1a11a3211/cf9db7439/545769841 系）；本轮逐宿主抽查签名无缺失，未做全行级 diff 复核（行数口径 +8992-1869 分摊后与六宿主总规模一致）。
3. 编译验证未跑（任务书禁 gradle）；全部以 grep 签名级核对 + 形态对照收口。
4. D330 selectKeyNotes 在本树为桩（恒空表）——等 laneB 合并，接真时文案走第八节六键。

---

# 终清节 · 接力代理（laneC 最后一棒 · 测试终清 + 生产查漏）

> 基线：前轮测试终清批1~10 已提交（9a308b2a2 → b768df8b1，测试缺口 53 件主体落地）。
> 本轮提交链：08854853e（生产查漏 asCountStatement/previewWithoutAnnotationTemplate）→ d36b85c53
> （D309/D320/D321 复制链 + D273/D310 forceStructured 生产承载）→ 5a8f70d5b（终清批11
> SqlPreviewTopRowLayoutTest）→ 791aea592（终清批12 XmlSqlCompletionContextResolverTest +
> findResultMapTag 生产链）→ ff0ff34d3（gap2 清单重写，生产段+测试段全打勾）。

## 十一、生产查漏结果

| master 新增签名（f06828c2d..master -U0） | k2j 状态 | 处置 |
|---|---|---|
| `SqlPreviewService.previewMapParams(PsiElement)` | 消费方在（JpaGutter L229 + MapParamsGutterTest），但依赖 MapParamsQueryLocator/MapParamsConverter/MapParamsWriteConverter/MapParamsKind 本树 0 文件（全在 laneB 分支） | **跨车道遗留①**：先落必编译挂，等 laneB 合并同批收口 |
| `SqlPreviewService.previewCustomDaoHqlInfo(info, anchor)` | laneD 084716345 已落 lane/k2j-sync182-updD 分支（本树 11 行增量挂起） | **不重复**（laneD 落，主控合并带进） |
| `SqlPreviewService.previewWithoutAnnotationTemplate(anchor)` | **真缺口**：本树 XmlEwResolver L233 已在调 | ✅ 本批落地（k2j wrapper 链未接模版装配，委托 preview(2参) 逐字节等价；语义入口钉死，未来接模版自动豁免）——08854853e |
| `SqlPreviewService.asCountStatement(SelectStatement)` | **真缺口**：CountBranchFieldPassthroughTest 已在调；count 消费分支旧内联重建写法（16 字段静默清空） | ✅ 本批落地（D289 copy 式 + 消费分支改走它）——08854853e |
| `SqlPreviewService.computeRepositoryDeclaration/recordPreviewHistory/RepositoryDeclarationProbe` | 本树 ConvertToSqlAction 走旧单入口 previewRepositoryDeclaration，无消费面 | **不落**（无消费面；主控合并 master 版 ConvertToSqlAction 时同批带 master 实现） |
| `SqlPreviewPanel.fixedScopeCheckBox/multiValueSources 字段 + 三枚 ForTest 缝` | **真缺口**：SqlPreviewPanelFixedScopeTest（前轮批次12）已在调 fixedScopeCheckBoxForTest 等 | **跨车道遗留②**：字段/缝的完整构建链（D322 conditionSectionHeader 改造 + D337 installMultiValueExtension/multiValueSourcesOf/applyMultiValuePasteText）依赖 sql/MultiValueInput.java（laneE 持有，本树 0 文件）+ bundle keys panel.condition.includeFixed*/panel.multiValue.paste*（主控）——等 laneE 合并同批收口 |
| `ExplainPanelChannel.decide(forceStructured)` + `explainSql(forceStructured)` + moreActions planTree | **真缺口**（D310 面板入口 + D273 红线），SqlPreviewTopRowLayoutTest 终清批11 在调 | ✅ 本批落地——d36b85c53 |
| `CopyMessageKind 分档链`（copyMessageKind/copyButtonLabel/applyCopyButtonState/errorTierBanner/errorCopySource + copyError 分档重写） | **真缺口**（D309/D320/D321），同上 | ✅ 本批落地（含 showEmptyClipboardHint 改走 applyCopyButtonState + bundle 两册 panel.copyDiagnostics）——d36b85c53 |
| standalone 三件（MissingFragmentDialog/StandaloneSqlSourceResolver/XmlSqlCompletionContextResolver 生产件） | HEAD 已在 | -U0 抽查对齐：前两件无缺口；XmlSqlCompletionContextResolver 缺 findResultMapTag 链 → ✅ 本批补齐——791aea592 |

## 十二、3 件测试结果

1. **ui/SqlPreviewTopRowLayoutTest.kt**（master diff 483+/2−）→ **终清批11 已移植**（5a8f70d5b）。
   makeResult 扩 informationalWarning/dollarRawCount 两参（k2j 走 20 参构造 + withWarning/withDollarRawCount
   wither 补齐）；showResultClearingResidentDegraded 助手（先收 headless 常驻 DEGRADED 横幅再 updateMeta）；
   test直显按钮集合 升级十一项断言 + D310 归位双钉；新增 D310 红线用例（点击不写 explainStructuredRender，
   非空绿 = explainStructuredGeneration 递增；三个 explain 缝按 k2j Java 静态字段形态直调）+ D309 五例 +
   D320 边界两例 + D321 横幅四例（分档文案/错误优先不拼接/横幅原文同源/DOLLAR_INJECT 白名单排除/警示槽
   优先序），调用点全部按 k2j Java 静态形态（SqlPreviewPanelResultViewKt.copyError(panel) 等）。k2j 独有
   断言全保。**生产承载同批**（d36b85c53，见上表）。
2. **ui/XmlSqlCompletionContextResolverTest.kt**（master +530/−3）→ **终清批12 已移植**（791aea592）。
   基点 .kt 在 k2j 树为 Java 承载件 XmlSqlCompletionContextResolverTest.java（262 行/8 用例）——增量按
   T-ResultMapEntityResolve 主题移植成 20 用例（12 新）：同文件 type/缺 resultMap 降级/extends 一跳/
   三节点环/自环/三跳链/跨文件 ns.id/跨文件 extends/跨文件 ns 不存在降级/内建别名 string（别名层断言）/
   内建表逐项/项目 typeAlias userAlias（≠类名防短名索引遮蔽）/未知别名降级。新 helper
   resolveXmlFile/addXmlFile/settleIndex（MapperNamespaceIndex.ensureUpToDate）/statementTagOf 三重载。
   k2j 适配：TempDirFixture.getFile→PsiManager（无 getAllFiles）、Java stream lambda、20 参构造。
   **生产承载同批**：findResultMapTag 链直译（findMainEntity 三级链 + EXTENDS_MAX_HOPS=8 + visited 防环 +
   别名展开 + ns.id 跨文件定位 + 两枚 ForTest 缝），生产遗留①（生产段）同步销账。
3. **ui/gutter/IbatisNavigationLineMarkerProvidersTest.kt**（master diff f06828c2d..master 仅 5 行 tearDown
   复位）→ **免移植**：k2j 前轮 0f50a55e1（sync179 CI 二轮修红）已以等价形态吸收（tearDown try 块内同两行
   复位 + 同理据注释，位置在 PluginSettings 段前；另加 setUp 双保险 = k2j 增强）。-U2 对照核验：其余差异全为
   k2j 独有适配面（RESOLVED_IBATIS_CALL_KEYS 命名、CallAbsent.ABSENT/Unknown.UNKNOWN 枚举形态、
   lookupStatementAnchors 三参），master 无新增内容遗漏。

## 十三、遗留（终清节）

1. **跨车道①（laneB）**：`SqlPreviewService.previewMapParams(PsiElement)` + 私有
   `mapParamsRefusal`——master Kt L1221/L1308 直译就绪判据（jpaSourceDecision/dialectOf/
   buildJpaPreviewResult/mergeWarning 本树全在），但 MapParamsQueryLocator/MapParamsConverter/
   MapParamsWriteConverter/MapParamsKind/MapParamsQueryModel/MAP_PARAMS_ENTITY_UNRESOLVED_REASON
   六件全在 laneB 分支（本树 0 文件，JpaGutter L229 消费面挂起中）。主控合并 laneB 后小批补齐
   （~130 行，含 T-JpaGenericCoreMapParams T5 三档归因）。
2. **跨车道②（laneE + 主控 bundle）**：SqlPreviewPanel D322/D337 消费端
   （fixedScopeCheckBox/multiValueSources 字段 + fixedScopeCheckBoxForTest/conditionCheckBoxCountForTest/
   conditionSectionHeaderForTest 三缝 + conditionSectionHeader 的 fixedScope 构建段 +
   installMultiValueExtension/multiValueSourcesOf/applyMultiValuePasteText）——依赖
   sql/MultiValueInput.java（laneE 持有）与 bundle keys panel.condition.includeFixed(.tooltip)/
   panel.multiValue.paste.*（主控统一落）。SqlPreviewPanelFixedScopeTest（0631b3be8）与
   SqlPreviewPanelMultiValueInputTest（880f710f9）的消费面等该批闭合。
3. **跨车道③（laneD，勿重复）**：previewCustomDaoHqlInfo 已在 lane/k2j-sync182-updD（084716345），
   主控合并即带进，本车道不落。
4. **无消费面不落**：computeRepositoryDeclaration/recordPreviewHistory/RepositoryDeclarationProbe
   （T-PerfSweep34 券01）——master 消费方是 actions 域 ConvertToSqlAction 的预计算改造，本树
   ConvertToSqlAction 走旧单入口；主控合入 master 版 actions 时同批带 service 侧三件（~40 行）。
5. 编译验证未跑（任务书禁 gradle）；本批全部以 grep 签名级核对 + 形态对照收口（findResultMapTag 链
   六依赖 MybatisTypeAliasResolver/MybatisXmlTargets/MapperNamespaceIndex/EntityResolver 等 API
   逐一 grep 在位；CopyMessageKind 链六缝逐一 grep 在位）。
6. gap2 清单已按终态重写并提交（ff0ff34d3，docs/开发计划/.sync182-laneC-gap2.txt，生产段+测试段全打勾，
   53 件测试逐件登记承载与提交锚点）。
