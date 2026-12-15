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
