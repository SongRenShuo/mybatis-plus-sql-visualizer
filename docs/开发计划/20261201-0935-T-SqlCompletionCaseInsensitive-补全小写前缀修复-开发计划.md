# T-SqlCompletionCaseInsensitive：SQL 补全小写前缀被平台第二道筛滤空

- **状态**：已实施（3 处生产改动 + 2 个测试类成对用例 + 反向验证读数），未 commit / push / tag；真机复验另开，本册不下「真机已修好」结论。
- **来源**：`docs/memory-archive/pitfalls/pitfall-completion-lowercase-prefix-filtered-out.md`（2026-12-01 真机实证）；
  `docs/规范/测试沙盒验证清单.md` §补全「不截断文档内容」条的 ② 子项。
- **基线**：master（开工前 `git status --porcelain src/main` 为空；`grep -rn "PROBE" src/ | wc -l` = **34**，收尾仍 34）。
- **本批写盘面**：`src/main/kotlin/cn/song/mybatisplus/visualizer/ui/highlight/SqlCompletionResultSets.kt`（新建）、
  `…/ui/highlight/XmlSqlCompletionContributor.kt`、`…/ui/highlight/AnnotationSqlCompletionContributor.kt`、
  `src/test/kotlin/…/ui/highlight/XmlSqlCompletionCaseInsensitiveTest.kt`、
  `src/test/kotlin/…/ui/highlight/AnnotationSqlCompletionContributorTest.kt`、本册。
  **未触碰**：`docs/LESSONS.md`、`docs/规范/测试沙盒验证清单.md`、`CHANGELOG.md`、`update/update.json`、
  `convention/**`、`dev-support/**`、pitfall 文档、`docs/索引/**`。

---

## 一、背景：真机读数矩阵（2026-12-01，沙盒 `MPSV-TruthCheck`，IU-2024.3.7.1）

同一光标位、唯一变量是前缀：

| 前缀 | 界面结果 |
| --- | --- |
| 空（`Ctrl+Space`） | 关键字候选 `ABS / ADD / ALL / ALTER / AND …` ✅ |
| `SE` | `SELECT / SET / CASE / ELSE / INSERT / OFFSET` ✅ |
| `se` / `na` / `n` | **`No suggestions`** ❌ |
| `#{…}` 内空前缀 | `_databaseId`（结构性变量）✅ |
| `#{…}` 内前缀 `u` | `user` ✅（Java 标识符分支，不走这条路） |

同一现象在 mapper XML、注入片段、注解 SQL 三处补全上成立。

## 二、根因：候选「加了进去」，又被平台再筛一遍

1. 候选词表**全大写**：`SqlLexer.KEYWORDS`、`MyBatisXmlCompletionData.SQL_FUNCTIONS`。
2. 历史修法在 `addSqlCompletions` 里加过一条旁路：
   `prefix.prefixMatches(candidate) || candidate.startsWith(typedPrefix, ignoreCase = true)`——
   它只决定「能不能 `addElement`」。
3. **`addElement` 之后平台还会用结果集自带的 `PrefixMatcher` 再筛一遍**，默认 `CamelHumpMatcher`
   区分大小写 ⇒ 大写候选对 `se` 过不了第二道筛 ⇒ 全丢 ⇒ `No suggestions`。

**平台源码实证（IU-2024.3.7.1 = 243.28141.41）**，取自本地发行物
`~/.gradle/caches/9.7.0/transforms/cfd9113040487d86d63d9022472046cb/transformed/ideaIU-2024.3.7.1-win/lib/app-client.jar`：

- `com.intellij.codeInsight.completion.CompletionResultSet.addElement` 在 243 **是 abstract**
  （`javap`：`public abstract void addElement(LookupElement)`）——基类不做过滤。
- 过滤在实现类 `BaseCompletionService.BaseCompletionResultSet.addElement`：
  `CompletionResult.wrap(element, getPrefixMatcher(), sorter)`；
  `CompletionResult.wrap` = `if (matcher.prefixMatches(lookupElement)) new CompletionResult(...) else null`。
- 所以**唯一权威的过滤点就是结果集自带的 `PrefixMatcher`**。要放宽大小写，只能换匹配器——修入口无效。

## 三、平台 API 真实签名（`javap` 实查，非照抄伪代码）

```
$ javap -classpath …/ideaIU-2024.3.7.1-win/lib/app-client.jar com.intellij.codeInsight.completion.CompletionResultSet
public abstract class …CompletionResultSet implements com.intellij.util.Consumer<…LookupElement> {
  public abstract void addElement(com.intellij.codeInsight.lookup.LookupElement);
  public abstract com.intellij.codeInsight.completion.CompletionResultSet withPrefixMatcher(com.intellij.codeInsight.completion.PrefixMatcher);
  public abstract com.intellij.codeInsight.completion.CompletionResultSet withPrefixMatcher(java.lang.String);
  public abstract com.intellij.codeInsight.completion.CompletionResultSet withRelevanceSorter(com.intellij.codeInsight.completion.CompletionSorter);
  public abstract com.intellij.codeInsight.completion.CompletionResultSet caseInsensitive();
  public com.intellij.codeInsight.completion.PrefixMatcher getPrefixMatcher();
}

$ javap … com.intellij.codeInsight.completion.impl.CamelHumpMatcher
public com.intellij.codeInsight.completion.impl.CamelHumpMatcher(java.lang.String);
public com.intellij.codeInsight.completion.impl.CamelHumpMatcher(java.lang.String, boolean);
public com.intellij.codeInsight.completion.impl.CamelHumpMatcher(java.lang.String, boolean, boolean);
public boolean isCaseSensitive();

$ javap … com.intellij.codeInsight.completion.PrefixMatcher
public boolean prefixMatches(com.intellij.codeInsight.lookup.LookupElement);   // 任一 lookup string 命中即 true
public abstract boolean prefixMatches(java.lang.String);
public final java.lang.String getPrefix();
public abstract com.intellij.codeInsight.completion.PrefixMatcher cloneWithPrefix(java.lang.String);
```

**结论**：任务给的伪代码签名成立（`withPrefixMatcher(PrefixMatcher)` + `CamelHumpMatcher(String, boolean)`
都在），**但最终采用的是 `caseInsensitive()`**——见 §四 的取舍。

## 四、修法

### 4.1 新建设置点：`SqlCompletionResultSets`（唯一口径）

```kotlin
internal object SqlCompletionResultSets {
    fun caseInsensitiveForSqlText(result: CompletionResultSet): CompletionResultSet =
        if (result.prefixMatcher.prefix.isEmpty()) result else result.caseInsensitive()
}
```

为什么抽一个对象而不是两处各写一行：这正是本次缺陷的成因形态——**同一口径分叉成「旁路」和「主筛」两份**。
一处定义，两个贡献器共用，下次改口径不会只改一半。

**为什么用 `caseInsensitive()` 而不是手搓 `CamelHumpMatcher(prefix, false)`**：

| 维度 | `caseInsensitive()`（采用） | `withPrefixMatcher(CamelHumpMatcher(p, false))` |
| --- | --- | --- |
| 平台定位 | `CompletionResultSet` 的公开 API，KDoc 原文即本场景：*"A result set with the same prefix, but the lookup strings will be matched case-insensitively…"* | 通用 API + `impl` 包的实现类 |
| typo-tolerant | 继承当前匹配器标志（`BaseCompletionResultSet.java:165-169` 的实现就是 `withPrefixMatcher(createMatcher(prefix, false, typoTolerant))`） | 三参构造第三位硬编 `false`，**丢失** typo-tolerant |
| 匹配器家族 | 交给平台工厂 `createMatcher` 建，不写死实现类 | 业务代码 import `…completion.impl` |
| 行为 | 两者**等价**（前者内部就是后者） | 同上 |

即：`caseInsensitive()` 是 `withPrefixMatcher` 的**更精确形态**，签名核过、行为等价、少两个风险点。

空前缀原样返回：空模式本就匹配一切（`CamelHumpMatcher.applyMiddleMatching` 对空串不加 `*` 包裹），
省一次结果集分配，也避免依赖「空模式匹配一切」这条隐含前提。

### 4.2 `XmlSqlCompletionContributor.addSqlCompletions`（主修，SQL 文本分支）

改前：

```kotlin
val prefix = result.prefixMatcher
…
val typedPrefix = prefix.prefix
fun sqlMatches(candidate: String): Boolean =
    prefix.prefixMatches(candidate) ||
        (typedPrefix.isNotEmpty() && candidate.startsWith(typedPrefix, ignoreCase = true))
SourceSqlCompleter.sqlCompletions(…).forEach { item ->
    if (item.allLookupStrings.any { sqlMatches(it) }) result.addElement(item)
}
```

改后：

```kotlin
// 大小写口径：候选词表全大写 + 平台匹配器区分大小写 → 整条 SQL 文本分支切不区分大小写结果集
val sqlResult = SqlCompletionResultSets.caseInsensitiveForSqlText(result)
SourceSqlCompleter.sqlCompletions(…).forEach { item -> sqlResult.addElement(item) }
```

一处覆盖关键字 / 函数 / 表名 / 列名 / 别名列 / select 投影属性 / 反引号列名。
类 KDoc 的「所有补全项 addElement 前经 `prefixMatches` 过滤」同步改为「除 SQL 文本分支外」。

### 4.3 `AnnotationSqlCompletionContributor`（同源同病）

该类的 `else -> {}` SQL 文本分支与 XML 侧同构，改前是
`if (item.allLookupStrings.any { prefix.prefixMatches(it) }) result.addElement(item)`（**纯区分大小写**）。
改后同样走 `SqlCompletionResultSets.caseInsensitiveForSqlText(result)`。

### 4.4 保留旁路还是删掉：**删干净**

判据不是「删了还绿吗」，而是「删了之后过滤权还剩几处」：

- 旁路（`startsWith(ignoreCase)`）与平台主筛**判据不同**（前者是纯前缀，后者是 `MinusculeMatcher` +
  `applyMiddleMatching` 的 `*` 前导，即中缀/驼峰匹配）。两套判据并存时，**能 add 进去的集合与能显示出来的
  集合不相等**——本次缺陷正是这个不相等造成的。留着它只是多一份永远不影响最终结果的死逻辑。
- 入口预过滤（`item.allLookupStrings.any { … }`）也一并删掉：平台的
  `PrefixMatcher.prefixMatches(LookupElement)` 本就是「任一 lookup string 命中即放行」（javap + 源码双证），
  预过滤是它的严格子集重写，重复且会与主筛再次分叉。
- 删掉后的实际效果：`se` 的候选集与 `SE` **完全一致**（用例 `test04` 钉死）。这不是「放宽」，而是
  「小写终于和大写走同一个匹配器」。

### 4.5 Java 标识符分支：一行未动

`#{}` 参数名、OGNL 变量与实体字段、XML 标签名/属性名、类名/枚举值仍各自 `prefix.prefixMatches(...)`
（区分大小写）。Java 标识符本来就区分大小写，放宽只会引入错误候选。`#{u` → `user` 保持可用（用例 `test07`）。

## 五、验收判据

| # | 判据 | 用例 | 读数 |
| --- | --- | --- | --- |
| 1 | 小写 `se` 必须拿到 `SELECT`（真机那一格是 `No suggestions`） | `XmlSqlCompletionCaseInsensitiveTest.test01_小写前缀se_出SELECT` | 修复后绿 |
| 2 | 小写 `wh` → `WHERE`、`sub` → `SUBSTR`（函数表同覆盖） | `test02` / `test03` | 绿 |
| 3 | 同一光标位，`se` 与 `SE` 候选集**逐项一致** | `test04` | 绿 |
| 4 | 回归：大写 `SE`、空前缀、`#{u` → `user` 三支不变 | `test05` / `test06` / `test07` | 绿 |
| 5 | 反向守卫：无关前缀 `zz` 不出候选（放宽 ≠ 取消过滤） | `test08` | 绿 |
| 6 | 注解 SQL 同口径（小写 `wh`/`se`、大写回归、`zz` 空） | `AnnotationSqlCompletionContributorTest` 三条新增 | 绿 |

### 5.1 成对读数（`build/test-results/test/TEST-*.xml`）

夹具前提：`XmlSqlCompletionCaseInsensitiveTest.MatcherResultSet` 按平台语义复刻第二道筛
（`addElement` 用**当前**匹配器过一遍 = `CompletionResult.wrap` 的 null 判定；
`withPrefixMatcher`/`caseInsensitive` 返回带新匹配器的新结果集）。**旧夹具的 `addElement` 只塞 sink、
`withPrefixMatcher`/`caseInsensitive` 直接 `return this`，所以历史旁路在真机被滤空、本类却一直是绿的（假绿）**——
本轮先修夹具，用例才有意义。

**S2 反向验证**：把 `addSqlCompletions` 还原成改前那段（旁路 + 入口预过滤）：

```
9 tests completed, 4 failed
tests="9" skipped="0" failures="4" errors="0"
失败用例：test01_小写前缀se_出SELECT / test02_小写前缀wh_出WHERE /
          test03_小写前缀sub_出SUBSTR / test04_同一光标位_大小写前缀候选集一致
test01 断言原文：小写前缀 `se` 应出 `SELECT`（SQL 关键字大小写不敏感），实际=[]
```

`实际=[]` 就是真机 `No suggestions` 的单测等价形态。5 条回归/守卫用例（`test00/05/06/07/08`）在改回后仍绿——
说明红的是**大小写口径**，不是别的。

**还原后**：

```
XmlSqlCompletionCaseInsensitiveTest        tests="9"  failures="0" errors="0"
AnnotationSqlCompletionContributorTest     tests="17" failures="0" errors="0"
XmlSqlCompletionContributorTest            tests="16" failures="0" errors="0"
```

**回归片**（`ui.highlight.*` + `ui.inject.*` + `ui.completion.*`）：
`suites=63 tests=597 failures=0 errors=0`，`BUILD SUCCESSFUL`。

## 六、风险

### 6.1 「换了 `PrefixMatcher` 会不会影响别的候选源」

按影响面分三层，逐层说明：

| 层 | 是否受影响 | 依据 |
| --- | --- | --- |
| **同分支其它候选**（表名/列名/别名列/投影属性/反引号列名） | **受影响，且是有意的** | 它们与关键字/函数同属 SQL 文本分支。表名/列名在 MySQL 等库上本就大小写不敏感（大小写敏感取决于 `lower_case_table_names` 与 OS），放宽方向与 SQL 语义一致；`test04` 钉住「小写=大写」 |
| **别的分支**（`#{}` 参数名、OGNL、XML 标签/属性、类名/枚举值、`resultMap` 列） | **不受影响** | 它们各自持有 `result.prefixMatcher` 并自行 `prefixMatches` 过滤，**没有**拿到 `sqlResult`；`result` 本身未被修改（`withPrefixMatcher` 是 `@Contract(pure=true)`，返回新对象） |
| **别的贡献器 / 平台自身**（Java 补全、XML 补全、`ResultMapColumnCompletionContributor` 等） | **不受影响** | 结果集是每个贡献器各自拿到的实例；本批只在**本分支内部**换成派生实例，不写回、不外传。`SqlCompletionResultSets` 是 `internal`，仅本模块可见 |

### 6.2 中缀匹配会把候选面放大（与 `SE` 同款，非新增）

`CamelHumpMatcher` 建匹配器时走 `applyMiddleMatching`：`ide.completion.middle.matching` 开启（默认）时
前缀被包成 `*se`。所以 `se` 不仅命中 `SELECT`，也命中 `CASE`/`ELSE`/`INSERT`/`OFFSET`（含子串 se），
甚至列名 `user_id`（含 `se`）。**这正是真机 `SE` 那一格的读数**——不是本次修法引入的新行为，而是
「小写终于与大写同权」的必然结果。

**决策（2026-12-01）：不做收窄。** 三条依据：

1. **这是平台默认行为，不是本插件引入的**：中缀匹配由 IDE 注册表 `ide.completion.middle.matching`
   控制（默认开），平台自身的 SQL/Java 补全同样如此。单独收窄会让同一个 IDE 里出现两套手感——用户
   学会了「中缀能搜」，到本插件失效，比多几条噪声更困惑。
2. **排序已经把前缀命中排在前面**：真机 `S` 那一格是 `SELECT / SET / SUBSTR / SUM` 在前，
   `ABS / AS / IS / REFERENCES / VALUES / ASC / CASE / CAST`（仅含 `s`）在后。平台按匹配质量排序，
   中缀命中落在折叠线以下，不挡主路径。
3. **两种收窄实现都不划算**：写自定义 `PrefixMatcher` 子类要依赖 `MinusculeMatcher` 的内部行为
   （`*se` 包裹、`MatchingMode`），243→253 升级时最先碎的就是这类；按候选源拆两套结果集（关键字严格
   前缀、标识符中缀）＝把本册刚删掉的「口径分叉」重新建回去。

**触发线**（满足任一条才重开）：真机出现具体抱怨——`se` 出一堆 `CASE`/`ELSE` 找不到 `SELECT`；或某个
方言的关键词表大到排序救不回来。

**触发后的最小改法**：不换匹配器，只降噪——用 `PrioritizedLookupElement.withPriority` 把**严格前缀
命中**的候选抬到顶、中缀命中压到后面。局部改动、不碰平台选型、升级不碎。

**明确不做**：不为这个去关 `ide.completion.middle.matching`。那是用户级全局开关，一关整个 IDE 的补全
行为都变，代价远大于收益。

### 6.3 空结果集下的 typo-tolerant 重试

平台在 `lookupSet.isEmpty() && prefix.length > 2` 时会用 typo-tolerant 匹配器重跑一轮。
`caseInsensitive()` 继承当前匹配器的 typo-tolerant 标志（§4.1 表），故该重试路径下仍保持不区分大小写；
若改成手搓 `CamelHumpMatcher(p, false)` 则会在这一轮静默退回 typo-tolerant=false。这是选
`caseInsensitive()` 的实际收益之一。

### 6.4 未覆盖项（本册明确不做）

- **真机复验未做**：本轮不起沙盒、不动 GUI，`se`/`na`/`n` 三格是否真的弹出候选，需另开真机走查确认。
- **pitfall 遗留的「前缀 ` n` 弹出表名候选」一格未定案**：与大小写无关（`SourceSqlCompleter.kt:112-116`
  只有 `detectClause == TABLE` 才产表名），留待探针 dump `resolveXml(...)` 定案。
- **注解 `<script>` 的 `test`/`collection` 属性值（OGNL 分支）仍区分大小写**：属 Java/OGNL 标识符面，
  与 SQL 文本无关，按「别破坏别的匹配语义」不动。
- **iBatis 文件**：只放宽 SQL 文本分支（本就如此），其余分支的语义边界见该类 `addSqlCompletions` KDoc。

## 七、实施记录

1. 读 pitfall + 清单条目，复现链条落到平台源码（`CompletionResultSet` → `BaseCompletionResultSet.addElement`
   → `CompletionResult.wrap`），确认「修入口无效、只能换匹配器」。
2. `javap` 在本地 243 发行物（`ideaIU-2024.3.7.1-win/lib/app-client.jar`）上核三处签名，确认伪代码成立并
   改选更精确的 `caseInsensitive()`。
3. 生产改动 3 处（§4.1–4.3），Java 标识符分支一行未动。
4. 先修测试夹具（复刻平台第二道筛），再补用例——否则新用例会靠假绿通过。
5. S2 反向验证：还原改前代码 → 4 条小写用例恰红（`实际=[]`）→ 还原修复 → 全绿。
6. 回归片 `ui.highlight.* + ui.inject.* + ui.completion.*`：63 套 / 597 用例 / 0 失败。
7. 收尾核对：`git status --porcelain src/main` 仅含本批 3 个文件；`grep -rn "PROBE" src/ | wc -l` = 34（与开工前一致）。
