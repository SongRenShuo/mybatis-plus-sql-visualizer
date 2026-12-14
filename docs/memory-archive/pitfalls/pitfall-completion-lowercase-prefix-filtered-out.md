---
name: pitfall-completion-lowercase-prefix-filtered-out
description: 补全的 SQL 候选是全大写词表，贡献器用忽略大小写旁路 addElement 进去，但平台 PrefixMatcher
  建 lookup 时再筛一遍——小写前缀全被丢掉，界面显示 No suggestions
metadata:
  node_type: memory
  type: project
---

mapper XML / 注入片段 / 注解 SQL 三处补全，**大写或无前缀能弹、小写前缀一律 `No suggestions`**。

2026-12-01 真机实测（沙盒 `MPSV-TruthCheck`，IU-2024.3.7.1），同一光标位、唯一变量是前缀：

| 前缀 | 结果 |
| --- | --- |
| 空（`Ctrl+Space`） | 关键字候选（`ABS / ADD / ALL / ALTER / AND …`） |
| `SE` | `SELECT / SET / CASE / ELSE / INSERT / OFFSET` |
| `se` / `na` / `n` | **`No suggestions`** |
| `#{…}` 内空前缀 | `_databaseId`（结构性变量）✅ |
| `#{…}` 内前缀 `u` | `user`✅（Java 标识符分支不走这条路） |

## 根因：加了进去，又被筛掉

1. `SourceSqlCompleter.kt:74-98` 产出的关键字/函数词表**全大写**（`SqlLexer.KEYWORDS`、`MyBatisXmlCompletionData.SQL_FUNCTIONS`）。
2. `XmlSqlCompletionContributor.addSqlCompletions` 为修「小写键入无候选」加过一条旁路：
   `prefix.prefixMatches(candidate) || candidate.startsWith(typedPrefix, ignoreCase = true)` —— 它只影响「能不能 add 进去」。
3. **`result.addElement(item)` 之后，平台仍用 `CompletionResultSet` 自带的 `PrefixMatcher`（默认 `CamelHumpMatcher`，区分大小写）在建 lookup 时再筛一遍**。大写候选 `SELECT` 对小写前缀 `se` 过不了第二道筛 → 全丢 → 空结果。

⇒ 所以第一轮旁路修完仍复现：修的是入口，没修出口。

## 排除的三类误判（实测反证）

- **不是注册面没覆盖**：`plugin.xml:384-385` 把 `XmlSqlCompletionContributor` 同时注册在 `MpSqlMapper` 语言上；空前缀能出候选即证明该注册被咨询。
- **不是注入没生效**：同一光标位面包屑出现 `<Injected MpSqlMapper file>`、空前缀能出关键字、`#{…}` 能出参数名——三者同时成立只可能是注入已在。
- **不是索引/服务为空**：日志 `warmCandidates ok=true cached=21`、`candidatesCount=21`，`exit dumb mode` 已在；同文件第二次 `resolve=0ms`（缓存命中）。
- **面包屑出现又消失不是缺陷**：注入是区间级（`SqlMapperInjector` 只注 `XmlText` 文本段与白名单属性值），光标移到标签名/属性名就在区间外，消失是正确行为。

## 修法（2026-12-01 已实施）

SQL 文本分支改用**不区分大小写的结果集**再产候选，而不是逐条旁路：

```kotlin
// ui/highlight/SqlCompletionResultSets.kt（唯一口径点，两个贡献器共用）
fun caseInsensitiveForSqlText(result: CompletionResultSet): CompletionResultSet =
    if (result.prefixMatcher.prefix.isEmpty()) result else result.caseInsensitive()
```

**用 `caseInsensitive()` 而不是手搓 `CamelHumpMatcher(prefix, false)`**：两者等价
（`BaseCompletionService.java:165-169` 就是 `withPrefixMatcher(createMatcher(prefix, false, typoTolerant))`），
但前者是平台为本场景公开的 API，且会**继承当前匹配器的 typo-tolerant 标志**；手搓三参构造会把第三位硬编
false，在「结果为空 + 前缀长度 > 2 就重试 typo-tolerant」那一轮静默退化。

旁路（`startsWith(ignoreCase)`）与入口预过滤（`allLookupStrings.any { prefixMatches }`）**都已删掉**——
前者与主筛判据不同（前者纯前缀、后者 `*se` 中缀），两套判据并存正是本缺陷的成因；后者是主筛的严格子集重写。

配套用例：锁死「小写 `se` 必出 `SELECT`」+「`se` 与 `SE` 候选集逐项一致」，反向验证摘掉放宽即恰红（9 例 4 红）。
**测试夹具也修了**：旧 `MatcherResultSet.addElement` 只塞 sink、`withPrefixMatcher` 直接 `return this`，
根本不过第二道筛——所以历史上「修过一轮、测试一直绿、真机仍不弹」。新夹具按平台语义复刻第二道筛。

## 同一文件里另一个独立缺口（别混为一谈）

用 `resultMap` 而非 `resultType` 的 `<select>`，主实体解析不到 ⇒ 正文里**一个列名候选都没有**（只剩关键字兜底）。
这是既有行为、与大小写无关，另立项（`docs/开发计划/20261201-1030-T-ResultMapEntityResolve-列名补全缺口-开发计划.md`）。

## 遗留未定的一格

同位置出现过一次「前缀 ` n` 弹出**表名**候选」（`car_gdevice_info / d254_user / …`，带表注释）。按
`SourceSqlCompleter.kt:112-116`，只有 `detectClause(...) == SqlClause.TABLE` 才产表名，故有两种互斥读法
（那一刻光标实际位置与我认为的不同 / `detectClauseFromText` 对「单字母 + 无 FROM」误判成 TABLE），
**本轮未区分**，留待下一轮用 Groovy 探针 dump `resolveXml(...).main/columns` 定案。

## 出处

2026-12-01 补全排查（截图 `record/shots/20261201/p1-*`、`p2-*`）；清单 §补全「不截断文档内容」条。
