# T-PreviewPerfAdviceWiring：注解与 XML 预览链未接性能分析（UI-1202-01）

- 立项日期：2026-12-02 19:05
- 发现来源：v2026.12.2-beta.1 真机验收（D272 `param_limit_exceeded` 走查）
- 等级：P1（功能静默缺失：同一条 SQL 换预览入口，性能建议整条消失）

## 一、现象（用户视角）

同一条 SELECT，从 **Wrapper 预览**打能看到「性能建议」行；从 **注解 SQL**（`@Select`）或 **XML** 预览打，一条建议都没有——面板连「性能建议」这一行都不占位。

本轮取证语料：`ParamLimitProbeMapper.java`（一次性）

```java
@Select("select id from wms_inventory where id in (1, 2, … , 1000, 1001)")
List<Long> selectByHugeInList();
```

项目级方言设为 Oracle（手动指定）。预览 SQL 正确产出 1001 项（`IN (1, 2, …, 1001)`），**但「性能建议」行为空**——按 D272 规则（Oracle 系上限 1000，1001 > 1000）本应报 ERROR。

证据帧：`build/MPSV-ACCEPT1202-shots/img06-paramlimit-full.png.png`（面板显示「方言: Oracle（手动指定）」「XML select: annotation」与整条 1001 项 SQL，工具栏下方无性能建议行）。

## 二、取证（静态，可复算）

`perfWarnings` 全仓只有两处赋值：

| 文件:行 | 归属链 |
|---|---|
| `ui/SqlPreviewServiceEnhancements.kt:421` | `SqlPreviewService.buildPreviewResult`（**Wrapper 链**；实施时实测 `buildJpaPreviewResult` 同样未赋值——立项时的「Wrapper/JPA 共用」判断有误，JPA 缺口本轮一并接入） |
| `ui/standalone/StandaloneSqlSourceResolver.kt:283` | 日志 / 独立 SQL 回填 |

三条预览服务**零引用**（`grep -c perfWarnings` 逐文件读数）：

```
ui/AnnotationSqlPreviewService.kt   : 0
ui/IbatisXmlPreviewService.kt       : 0
ui/PagesXmlPreviewService.kt        : 0
```

渲染侧不看入口、只看字段：`SqlPreviewPanelResultView.buildPerfSegments` 在 `result.perfWarnings == null` 时直接 `return emptyList()` ⇒ 无行、不占高、无提示。所以这不是「规则没算」，是**结果对象里根本没有这个字段**。

规则侧本身健康：`PerfRulesBatch5.ParamLimitRule.evaluate` 只需 `ctx.dialect.name` 命中 `IN_LIST_LIMIT`（Oracle → 1000）且 AST/文本计数超限；`PerfRulesBatch5Test` 42 例、`SqlPerfAnalyzerTest` 15 例全绿（同源码树读数）。**问题只在接线。**

## 三、根因

性能分析被当成「Wrapper/JPA 预览的附加物」，而不是「预览结果的公共属性」。三条链各自拼 `PreviewResult`，谁也没想起补 `perfWarnings`；面板按字段渲染，于是静默缺行。

这与本仓既有的一类缺陷同形：**两侧各自编译通过、各自测试全绿，运行时某条链悄悄不通**（无异常、无日志、只是没反应）。

## 四、方案

1. **抽公共扩展**（单点事实源，禁止三条链各写一份）：

   ```kotlin
   // ui/SqlPreviewServiceEnhancements.kt
   internal fun PreviewResult.withPerfAdvice(project: Project?, anchor: PsiElement? = null): PreviewResult
   ```

   - 仅当 SQL 是 SELECT（沿用既有口径：`statement is SelectStatement`；无 statement 时按 SQL 首关键字判定，判不出则不跑）时才分析；
   - 方言取 `renderedDialect`，为空时回落 `DialectRegistry.effective(project, anchor)`（与面板显示同源，避免「面板写 Oracle、分析按 MySQL」的二义）；
   - 直接复用 `SqlPerfAnalyzer.analyze(sql, dialect)`（**已有结果缓存**，同 SQL 重复预览不重复解析）；
   - `ifEmpty { null }` 与既有实现同口径，空建议不占位。

2. **三链接入**：
   - `AnnotationSqlPreviewService.buildResult`（`applyPaginationShared(...)` 之后）
   - `IbatisXmlPreviewService.toPreviewResult`
   - `PagesXmlPreviewService:204` 的 `PreviewResult(...)`
   三处都改成 `… .withPerfAdvice(project, anchor)` 收口。
   实施时补第 4 处：`SqlPreviewService.buildJpaPreviewResult` 的返回构造同样接 `withPerfAdvice(…, statement = statement, dialectOf = { _, _, _ -> dialect })`——JPA 预览此前也无性能建议（同一缺陷的第五个入口）。

3. **既有两处改走同一扩展**（`buildPreviewResult` 的 `perfWarnings = analyzePerf(...)` 与 standalone 回填），保证四条链只保留一份判定逻辑；`analyzePerf` 若不再被调用则删除，避免两套口径。

4. **保持边界**：UPDATE / DELETE / INSERT 不跑性能分析（现状如此，本轮不改语义）；日志链（standalone）行为不变。

## 五、反向验证（缺一不可）

1. 把 `AnnotationSqlPreviewService` 的 `.withPerfAdvice(...)` 摘掉 → 定向用例「注解 SELECT 超方言硬限应报 param_limit_exceeded」**恰红 1 例**，还原复绿；
2. 把 `IbatisXmlPreviewService` 的摘掉 → XML 那条恰红 1 例，还原复绿；
3. 把 `withPerfAdvice` 里的 SELECT 判定临时去掉（对 UPDATE 也跑）→ 既有 UPDATE/DELETE 用例恰红（证明边界没被放宽），还原复绿。

## 六、验收判据

- 定向用例（三条链各 ≥1 例）：注解 SELECT + Oracle + 1001 项 → `perfWarnings` 含 `param_limit_exceeded`、severity=ERROR、`messageArgs` 含 1001/Oracle/1000；
- 同语料换 MySQL（无硬限）→ `perfWarnings` 为 null（不误报）；
- 真机：注解预览 1001 项 + Oracle 档，「性能建议」行出现且文案含实际项数与方言名（与 Wrapper 档同形）；
- 回归：`JpaJarInheritancePreviewHqlTest` / `JpaJarEmbeddedPreviewChainTest` / `JpaJarFixturePinTest` / `SqlPerfAnalyzer` 家族全绿，`skipped=0`；
- 全量交 CI。

## 七、风险

- **每预览多一次 SQL 解析**：`SqlPerfAnalyzer` 有 LRU 缓存，同 SQL 只算一次；1k 项 IN 的 AST 解析实测毫秒级，可接受。
- **方言二义**：面板显示方言与分析方言必须同源，否则会出现「面板 Oracle、不报限」——方案里已把 `renderedDialect` 优先写死。
- 不改规则阈值与严重度口径（D272 的三档语义不动）。

## 八、变更记录

- 2026-12-02 19:05 立项（真机验收 UI-1202-01）。
- 2026-12-02 19:51 实施完成（分支 `t-perf-wiring`，`f99448af5`）：`PreviewResult.withPerfAdvice` 公共扩展 + 注解 / XML / iBatis / pages 四链接入；`analyzePerf` 与私有 `boundAnsiQuotesOrNull` 收编，全仓只剩一处判定。
- 2026-12-02 19:59 补第 5 个入口（`43d89abd0`）：`buildJpaPreviewResult` 也从未赋值——**立项时「Wrapper/JPA 共用 buildPreviewResult」的取证有误**，§二 / §四 已据实更正。
- 读数：`PreviewPerfAdviceWiringTest` 7/0/0/0（注解 Oracle 1001 项 → `param_limit_exceeded` ERROR、`messageArgs=[1001, Oracle, 1000]`、方言同源断言；XML / iBatis / pages 各一格；MySQL 1001 项不含该规则但仍命中 `in_clause_overflow`；MySQL 3 项 → null；UPDATE → null）；回归 `PreviewPerfAdviceWiringTest` + `psi.jpa.*` + `sql.perf.*` + `StandalonePerfCheckTest` = **554/0/0/0**；实施方批跑 231 类 2738/1 既有 skip/0 失败。
- 反向验证三条（各恰红 1 例后还原复绿）：摘 XML 接线 → `testMapperXmlSelectOracleHugeInReportsParamLimit`；摘 iBatis 接线 → `testIbatisSelectOracleHugeInReportsParamLimit`；去掉 SELECT 判定 → `testAnnotationUpdateOracleHugeInKeepsPerfAdviceEmpty`。
- 真机复验（2024.3 沙盒，在役包＝本版代码）：注解 `@Select` + 项目级 Oracle + 1001 项 `IN`，性能建议行出现；「复制错误信息」全文含 `IN 列表有 1001 项，Oracle 的每个 IN 列表最多 1000 项 —— …（ORA-01795 一族）`。证据 `build/MPSV-ACCEPT1202-shots/`（`img06-paramlimit-full.png.png`、`warn-copy.txt`）。
- 2026-12-02 19:59 合流 master `b57a235e6`，随 `v2026.12.2-beta.2` 发行（tag `2026.12.2-beta.2`，release run 46878067166 16/16）。
- 2026-12-02 20:55 **补测收口**（`7b0ed16c9`，合流 `744be23e2`）：JPA 链专项用例 `testJpaHqlSelectOracleHugeInReportsParamLimit` 落地——内联 `@Entity` + `em.createQuery("from DemoEntity d where d.id in (1..1001)")` 走 `previewHql` → `buildJpaPreviewResult`，断言 `effectiveDialect.name=="Oracle"`、`param_limit_exceeded` ERROR、`messageArgs=[1001, Oracle, 1000]`；同方法内 MySQL 对照断言**不含**该规则但仍命中 `in_clause_overflow`（刻意不断言整体 null）。读数 8/0/0/0（主仓复跑同读数）；反向摘掉 JPA 接线 **恰红 1 例**后还原复绿。方言走全局 `PluginSettings` 层（`useProjectSettings=false` 时项目级回落全局；`jpaSourceDecision` → `DialectRegistry.decision` 的 `manualName` 取 `projectManualDialectName ?: settings.dialect`），非项目级——测试内默认即为该路径。HQL 整数字面量 IN **不会**被折叠成 `?`（`HqlConverter` 只替换 `:name` 与 `IN ?`），故 AST 路径直接判 ERROR。