---
name: reference-competitor-sql-transpiler-and-impact-graph
description: 两家新发现的邻轴对手——SQL Transpiler(32900) 做 SQL 方言转译、Impact Graph(34916)
  做「代码变更→调用链→途经哪些 SQL」；附「无对手」断言的四个核查口径（含最容易漏的邻近轴）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_9cdd793c-0e1a-4cd9-a5d7-8b07b8ee10b6
---

# 邻轴对手：SQL Transpiler 与 Impact Graph（2026-11-27 实测）

做「我方某方向无对手」判断前先读这篇——这两家都不在显而易见的词面上，都曾被漏判。

## 一、SQL Transpiler（32900）——SQL 方言转译

| 字段 | 值 |
|---|---|
| downloads | **208** |
| cdate | 2026-11-11（上架仅 16 天） |
| **hasSource** | **None（闭源）** |
| vendor | `{type: Organization, name: sortdev, publicName: sort.dev, isVerified: false}` |
| tags | 仅 1 个 `Database` |
| pricingModel | FREE |

描述原文（`/api/plugins/32900`）：

> `Convert SQL between dialects in DataGrip and IntelliJ IDEA Ultimate. SQL Transpiler uses brikk-sql, a SQLGlot-derived Kotlin transpiler, to parse each statement, generate target-dialect SQL, and report constructs that cannot be translated safely. Supported source and target dialects are MySQL, Doris, Trino, Presto, DuckDB, PostgreSQL, ClickHouse, Hive, Spark, DataFusion, and BigQuery.`
>
> `Before Execute via Transpilation runs converted SQL, the plugin runs any available target-parser verification … Native parser checks are available for Trino, Doris, and DuckDB; PostgreSQL, MySQL, Hive, and ClickHouse use advisory ShardingSphere 5.5.2 grammar checks.`

**对我方的含义**：它做「转译 + 报告不可安全翻译」，我方若做「体检（只标冲突不转换）」是不同切口；但它覆盖的 11 种方言里**一个国产库都没有**（最接近的 Doris/ClickHouse 都不在信创目录内）——**信创是我方唯一护城河**。闭源导致 `brikk-sql` 无源码可查，吸收只能做设计借鉴。

## 二、Impact Graph（34916）——「代码 → SQL」的影响面

| 字段 | 值 |
|---|---|
| downloads | **30** |
| tags | `Code Tools` / `Framework` / `Static Analysis` / `VCS` |

描述关键句：

> `See what a Java or Kotlin change reaches before you ship it: who calls a method, what it calls, and which HTTP endpoints, SQL statements, and message topics are on that path.`
> `The Details and Paths panels show a node's callers and callees, the SQL it runs (syntax-highlighted, MyBatis includes expanded)`
> `Supported frameworks: … MyBatis annotation SQL and mapper XML, MyBatis-Plus BaseMapper / IService CRUD with SQL inferred from the entity / Feign, Redis, Kafka, RabbitMQ`

**对我方的含义**：它已经做了「**MP 实体推 SQL**」与「**mapper XML `<include>` 展开**」两项与我方核心能力重叠的事，且是项目级遍历（`Analyze Project Impact walks every HTTP endpoint`）。

**但方向相反**：对它描述做词频统计，`schema` / `column` / `database` **全部 0 次**，`table` 仅 1 次——**它没有表结构维度**。它从「代码变更」切入，不从「表变更」切入。

→ 若我方想做「改表影响哪些 SQL」，必须承认这是**邻轴对手**：同轴搜不到它，但它比只做一段的我方更完整（端到端 HTTP→SQL→MQ 链）。

## 三、「无对手」断言的四个核查口径（方法学，本轮两真两假实证）

| 口径 | 说明 | 本轮漏判实例 |
|---|---|---|
| ① 功能直译词 | 功能叫什么就搜什么 | 只做这个会漏掉下面三类的全部 |
| ② **动作词** | convert / check / compare / migrate / transpile / impact | 候选「方言兼容体检」的对手藏在 `sql dialect convert`（total 仅 **6**），第 1 位就是 SQL Transpiler |
| ③ **竞品描述区词频反查** | 对手可能压根不用你这个词 | 「MP Wrapper 预览」无人用该词，是靠 CHP 描述区 `MyBatis-Plus` 出现 **0 次**、MyBatisX 的 `Wrapper`/`MyBatis-Plus`/`Kotlin` **全 0** 才确认无对手 |
| ④ **邻近轴**（最容易漏） | 同一件事的另一个方向 | 「表→SQL」的对手是「代码→SQL」的 Impact Graph，藏在 `sql impact analysis`（total **7**） |

**判定结论**：「MyBatis-Plus Wrapper 预览」这一整个能力面（Java + Kotlin）在 Marketplace 上**确实无对手**——CHP 走 MyBatis XML/OGNL 轴（描述区 `MyBatis-Plus` 0 次），MyBatisX 走 XML↔mapper 跳转轴。我方 Java 侧成熟（11 个 Converter），短板只在 Kotlin（`KtWrapperDetector` 是行文本正则 MVP，`KtQueryWrapper` 类直接构造形态缺失）。

另：`sql migration` 词面（total=46）已被三家占位（34917 SQL Migration Risk Guard / 34107 MigrationGuard / 34848 Flyway Migration Guard，均 28~103 下载），但都是「迁移脚本跑前检查」，与「SQL 到那个库能不能跑」不同轴——**若做该功能，描述区不能只写 migration，会被掩埋**。

关联 [[reference-jsqlparser-dialect-capability]]｜[[reference-marketplace-api-quirks]]。
