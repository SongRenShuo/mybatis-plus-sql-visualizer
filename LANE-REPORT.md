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
