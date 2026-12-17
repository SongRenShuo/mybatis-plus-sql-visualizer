# LANE-REPORT-LANE2（k2j-sync182 车道B · psi+xml 测试代码，46 件）

- 分支：`lane/k2j-sync182-psiB`（基点 01aee69b2）
- 工作树：`.worktrees/lane-sync182/.wt-laneB`（只动 src/test/**，未触碰任何 src/main 改动）
- 提交序列（全部 `git add <明确路径>`，无 add -A）：73c0ff86f → 01ef3b514 → 3aceed02c → c057f027e → bb71f18bb → 999194bc3 → defac5d5e → 67a0c6280 → 3bc7b7062 → a47a5ed8e → 730e67f8f

## 件数

- **已落地测试代码 15 件**（14 新译 .java + 1 修改 .kt 增量同步）：
  - psi：ExpressionEvaluatorGetterTest、AnnotationQualifiedNameShortNameTest、InLiteralPreviewProbeTest、L117ConditionVariantSuffixParityPsiTest、LibraryAnnotationVisibilityTest、MpjStrFamilyPsiTest（6 新）
  - psi/jpa：MapParamsLocatorTest、MapSuffixOperatorTest、CustomDaoPageArgsTest、MapParamsGenericEntityLocatorTest（4 新）
  - xml：MybatisSelectKeyBoundaryTest、MybatisSelectKeyPreviewTest、TrimSeparatorCriterionTest、XmlDirectTextTest（4 新）
  - xml 修改件：OgnlEvaluatorTest.kt（master 增量 T-GetterNamer 13 行逐字移植，diff 校验内容与 master 一致）
- **fixtures 12 件**（git checkout master --）：fixtures/README.md、jpa-jar-model-lib-1.0.0.jar、jpa-jar-base-lib-1.0.0.jar（二进制）、selectkey/ 9 个 xml
- 合计 27 件提交（15 代码 + 12 fixtures），26 个文件路径 + jar 二进制。

## 跳过/未完成（31 件）与原因

1. **纯跳过 6 件**（两侧自锚点 f06828c2d 后零改动，k2j 已有同名文件，无需动）：BatchOperationJoinGuardTest、ColumnNameCalibratorTest、EntityClassFinderIntegrationTest、EntityResolverInheritanceCacheHeavyTest、ShadowEntityResolveTest、WrapperLocatorTest（k2j 侧 .java 有 1023 行独有增量，master 侧 81 行增量——建议主控单独三方合并）。
2. **主侧生产类未就位而暂缓 25 件**（k2j 树 HEAD 无对应 Java 主类，写测试必编译红）：
   - HqlEntityNameRewriteTest ← 需 HqlEntityNameRewrite.java + EntityClassResolver.java 的 EntityNameFqnAction/entityNameFqnActions（master 新增，laneB 主侧未移植）
   - OracleLimitShapeTest ← 需 OracleLimitShape/OracleLimitShapeProbe/OracleServerVersion/HibernateMajor（清单归 laneE 主侧）
   - JpaJarFixture + JpaJarFixturePinTest + JpaInheritanceMatrix(Jar)Test + JpaJarInheritancePreviewHqlTest + JpaJarWithSourcesAttachedTest + EmbeddedValueObjectInJarTest + JpaJarClassFileAnnotationTest + JpaJarEmbeddedPreviewChainTest + EmbeddedShellParentTest + EmbeddedNamingDatasourceFallbackTest + EmbeddedColumnNamingHostCascadeTest + EntityAliasSweepTest + EntityResolverJpaMetadataTest + HbmXmlEntityResolverLargeProjectCostTest + ReverseLookupJpaTableTest（需 JpaJarFixture.java 辅助类 + EntityClassMetaChain 等主侧件；fixtures jar 已就位）
   - WrapperRealWorldDemoPreviewTest、WrapperToolClassReproTest、ArgResolverMapBuilderTest（需 ArgResolver.resolveMapLiteral/ResolvedMapLiteral——master +952 行增量的三方合并属 laneB 主侧，与其他代理在动的 src/main 冲突面大，测试侧不抢）
   - XmlPreviewParseCostProbeTest、XmlPreviewParseOnceGuardTest、XmlCrossNsFragmentResolverTest（依赖 XmlPreviewService 增量 API；XmlCrossNsFragmentResolverTest 为 MOD 件需三方合并）

## 移植口径（后续代理沿用）

- 新 Java 测试放 `src/test/kotlin/...`（build.gradle.kts 已把该目录并入 Java 测试源集，.java 与 .kt 混放是 k2j 既有形态）。
- 风格：JUnit4 + BasePlatformTestCase/HeavyPlatformTestCase + org.junit.Assert + Java 17 text block + `.formatted()`；`myFixture.configureByText`；kotlin.Pair 保留集惯例不动。
- API 已核对（k2j 主侧 Java 形态）：SqlValue.Placeholder(source)、XmlDirectText.directTextOf、MapSuffixOperator.parse/ParsedMapSuffixKey record、MapParamsEntry/MapParamsPage/MapParamsOrder record、XmlSelectKey record(id/keyProperty/order/runBefore/resultType/statementType/body)、XmlPreviewState record(enabledIds,forEachCounts,forEachNulls,bindOverrides)、EntityClassFinder.scanCountForTest 静态转发、HeavyPlatformTestCase.myModule(protected)。
- selectkey 域 API 注意：XmlPreviewService 为实例类（`new XmlPreviewService().preview(...)`）；AnnotationSqlParser.parse 返回 XmlPreviewModel（renderSql().sql()）；MybatisSelectKeyPreviewTest 的 **E5 真机对照用例未移植**——RealEngineDriver.kt 是 k2j 侧已有 Kotlin 测试基建（internal），E5 逻辑在 Java 侧引用 internal 类不可行，建议随 fidelity 包一起处理。
- 禁改面全程未触碰：src/main（含其他代理未提交的 9 个文件一律不 add 不还原）、META-INF、messages、docs、CI、update/。
- 未跑 gradle（按指令）。

## 遗留交接

1. WrapperLocatorTest.java 三方合并（master +81 / k2j 独有 +1023）风险最大，建议主控亲自处理。
2. ArgResolver.java 主侧移植完成后，ArgResolverMapBuilderTest/WrapperToolClassReproTest/WrapperRealWorldDemoPreviewTest 三件可按本报告口径快速补译（demo 夹具写法参照已落的 MpjStrFamilyPsiTest.parse() 链路）。
3. JpaJar 轨 10+ 件依赖 JpaJarFixture.java——master 版 JpaJarFixture.kt 264 行（internal object + walkUp 四级回退），翻译后 fixtures/ 两 jar 已就位可直接用。
4. OgnlEvaluatorTest.kt 的 k2j 侧独有改动已核对：master 增量全部落在锚点后，逐字移植无冲突（CRLF 由 .gitattributes 处理，提交后内容与 master 逐字一致）。
