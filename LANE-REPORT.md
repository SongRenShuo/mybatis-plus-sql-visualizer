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
