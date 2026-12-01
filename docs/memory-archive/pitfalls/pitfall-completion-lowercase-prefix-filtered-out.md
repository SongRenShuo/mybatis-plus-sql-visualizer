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

## 修法方向（未实施）

SQL 文本分支改用**不区分大小写的结果集**再产候选，而不是逐条旁路：

```kotlin
val typed = result.prefixMatcher.prefix
val ci = if (typed.isEmpty()) result
         else result.withPrefixMatcher(CamelHumpMatcher(typed, /* caseSensitive = */ false))
ci.addElement(item)
```

一处覆盖关键字/函数/表名/列名；Java 标识符分支（参数名、实体字段）保持平台原语义不动。
配套用例：锁死「小写 `se` 必出 `SELECT`」，反向验证去掉 `withPrefixMatcher` 应恰红。

## 遗留未定的一格

同位置出现过一次「前缀 ` n` 弹出**表名**候选」（`car_gdevice_info / d254_user / …`，带表注释）。按
`SourceSqlCompleter.kt:112-116`，只有 `detectClause(...) == SqlClause.TABLE` 才产表名，故有两种互斥读法
（那一刻光标实际位置与我认为的不同 / `detectClauseFromText` 对「单字母 + 无 FROM」误判成 TABLE），
**本轮未区分**，留待下一轮用 Groovy 探针 dump `resolveXml(...).main/columns` 定案。

## 出处

2026-12-01 补全排查（截图 `record/shots/20261201/p1-*`、`p2-*`）；清单 §补全「不截断文档内容」条。
