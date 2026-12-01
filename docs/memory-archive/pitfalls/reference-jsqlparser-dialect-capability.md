---
name: reference-jsqlparser-dialect-capability
description: JSqlParser 5.3 的 Feature 枚举只有 13 项方言相关且互斥（无法支撑「按方言重新解析」做兼容体检）+ 我方
  SqlAstParser 是唯一 AST 入口只开 1 项 feature + Dialect.kt 是渲染层 SPI 不是语法树层
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_9cdd793c-0e1a-4cd9-a5d7-8b07b8ee10b6
---

# JSqlParser 的方言能力边界与我方 AST 层现状（2026-11-27 源码实证）

评估「SQL 方言兼容体检」类功能时的**前提事实**，避免重新踩「以为 JSqlParser 能按方言解析」的坑。

## 一、Feature 枚举：152 项，方言相关仅 13 项，且互斥

取证：本地 sources jar
`/f/gradle-home/caches/modules-2/files-2.1/com.github.jsqlparser/jsqlparser/5.3/<hash>/jsqlparser-5.3-sources.jar`
→ `unzip -o ... net/sf/jsqlparser/parser/feature/Feature.java`（826 行，`public enum Feature` 从 65 行起）

- 枚举项总数 **152**，绝大多数是**功能开关**（`selectColsInOrderBy` / `usingBracket` / `signedNumbers` / `timeOut` / 各类语句类型），**不是方言维度**。
- 方言相关的只有 13 个：`allowBackslashEscapeCharacter`、`allowComplexParsing`、`allowPostgresSpecificSyntax`、`allowSquareBracketQuotation`、`allowUnparenthesizedSubSelects`、`allowUnsupportedStatements`、`kSqlWindow`、`mySqlHintStraightJoin`、`oracleHierarchicalExpression`、`oracleHint`、`oracleOldJoinSyntax`、`oraclePriorPosition`（共 12 个不同名，`allowPostgresSpecificSyntax` 在两个列表里重复计数）。

**决定性**：`allowPostgresSpecificSyntax` 的原注释是

> `/** allow parsing of RDBMS specific syntax by switching off SQL Standard Compliant Syntax */`

——**「switching off SQL Standard Compliant Syntax」**：打开 PG 特有语法就要关掉标准语法。这些开关是**互斥的全局语法风格档位**，不是可并行的方言维度；`oracle*` 四项各自独立，也没有「Oracle = 四项全开」的聚合语义。

**结论：JSqlParser 只能判「按某种语法风格能否解析」，判不了「这条 SQL 在某方言下是否合法」。用 15 组 feature 各解析一次的做法不成立。**

## 二、我方 AST 层现状

- **唯一生产级 SQL 解析依赖**＝JSqlParser 5.3（`build.gradle.kts:141`，注释「零依赖 SQL 解析器，静态分析用」；`:117/:123` 两处强调「生产仍只有 jsqlparser」）。
- **单一解析入口**＝`execute/SqlAstParser.kt`（50 行，`internal object`），KDoc 明写「SQL 文本 → AST 的**单一解析入口**」，收拢六处调用（无界写探测/回滚推导、元数据失效、DDL 目标提取、性能分析、批量等值谓词合并、MCP SELECT 闸门）。
- **只开了一项 feature**：`allowSquareBracketQuotation`（否则 SQL Server 的 `[user]` 被拒——而我方 `Dialect.quoteIfNeeded` 正是产出 `[...]`，曾导致回滚 SQL 对 SQL Server 产物整体不可用）。KDoc 明写「只开…一项，不放宽其它解析行为（**最小面**）」。
- **已知坑**：JSqlParser 5.3 在简单模式解析失败时**静默返回 null**（`CCJSqlParserUtil.java:362-418/:81-111`，空输入也返回 null），我方已把 null 转成带输入摘录的 `JSQLParserException`；失败语义＝原样抛出，由调用方决定 fail 方向。

## 三、`Dialect.kt` 是渲染层 SPI，不是语法树层

`sql/Dialect.kt`（1530 行、15 方言）的接口全是**生成型** `render*` 动词：`renderLimit(LimitClause)` / `renderUpsert` / `renderUpsertStatement` / `renderInsertWrapper` / `transactionBegin` / `renderExplainStatement`。**输入是语义，输出是 SQL 字符串，中间没有 AST。**

判定型元数据只有四组：`identifierQuotes: Set<Char>`（引号宽容度）、`reservedWords: Set<String>`、`limitRequiresOrderBy`、`supportsDeleteLimit`（另 `identifierFolding`）。

→ 与 SQLGlot 的结构性差别：SQLGlot 是「同一棵 AST 用不同 parser/generator 读写，AST 在中间」；我方是「同一语义用不同写法输出」。**所以我方没有 AST→AST 的通道，引 SQLGlot/brikk-sql 进来要么只借方言差异表，要么重写整条渲染链。**

## 四、可行切口（如需做「方言兼容体检」）

AST 驱动的构造识别 + **只用我方现成四类元数据**：`SqlAstParser` 解析 → 遍历**显式构造节点** → 查 `identifierQuotes`/`reservedWords`/`limitRequiresOrderBy`/`supportsDeleteLimit` → 三档结论（确认冲突/可能冲突/无冲突）→ **不做 SQL 生成、不建人工支持矩阵**。成本 S~M。

**节点存在性已验证**（`unzip -l` 同一 sources jar，2025-05-18 构建）：`statement/select/{Limit,Fetch,Top,Skip}.java`、`expression/OracleHierarchicalExpression.java`、`statement/ReturningClause.java`、`statement/upsert/Upsert.java` + `statement/insert/{InsertConflictAction,InsertConflictTarget,ConflictActionType}.java` **全部存在**——upsert 粒度足够区分 MySQL `ON DUPLICATE KEY` 与 PG `ON CONFLICT`。

代价：覆盖面窄（只四类），容易被质疑「这我自己也能看出来」。关联 [[reference-competitor-sql-transpiler-and-impact-graph]]。
