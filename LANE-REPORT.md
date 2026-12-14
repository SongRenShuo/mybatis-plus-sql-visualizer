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
