---
name: reference-dbx-mcp-oracle-verification
description: dbx MCP 在册 Oracle/达梦/金仓等 5 个 Oracle 连接与实测可用性；Oracle 大小写折叠语义的双向实测证据（裸写折叠、引号精确匹配、小写对象名裸写直接 ORA-00942）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_e49ee1da-c6ad-444d-acce-c019e46cd9ee
---

**用户明确指示：需要真机/真库验证时，先通过 dbx 的 MCP 看有没有可用环境**（20260920 原话：「真 Oracle 环境 通过 dbx 的 mcp 看下是否有可用的」）。dbx MCP 的在册连接远多于本项目记忆此前记的「本地 | MySQL」一个——国产库与商业库都是现成的。

## Oracle 连接在册清单（20260920 `dbx_list_connections` 实测）

| 连接名 | connection_id | 地址 | 库 | 实测 |
|---|---|---|---|---|
| **Oracle Free 23** | `311778f3-3f03-4e13-b561-74ca36873af1` | 114.66.55.245:20095 | `FREEPDB1` | ✅ **可用**（下面四组查询即在此连接） |
| Oracle 19c | `13174cc5-6e9d-42a3-acb7-1efc0933d3a2` | 114.66.55.245:20104 | `ORCLCDB` | ❌ 服务名不通 `ORA-12514`；SID 回退 `ORA-12505` |
| Oracle XE 11g | `7a283e84-e931-4147-9447-723b1f798985` | 114.66.55.245:20101 | `XE` | 未试 |
| Oracle XE 18c | `055a17f8-1ae6-425f-9c9b-80ab4a1e311b` | 114.66.55.245:20102 | `XEPDB1` | 未试 |
| Oracle XE 21c | `2045d348-8122-46d9-8299-98e4e4a2978c` | 114.66.55.245:20103 | `XEPDB1` | 未试 |

同族还有 **达梦 DM8**（:20096）、**KingbaseES V8**（:20097，库 `dbx_test`）、虚谷 XuguDB（:20111）、GBase 8a/8s（:20116/:20117）——方言真机验证不必另找环境。**19c 的 `ORCLCDB` 是 CDB 根**，连不通很可能是该容器未注册到监听器，换 XE 系的 `XEPDB1` 更稳。

**测试库纪律**：`114.66.55.245` 上这批是 **DBX 开发测试共享环境**（`DBX_TEST` 等），验证时**只用既有对象做只读验证，禁止建/删对象**。

## Oracle 大小写折叠语义（20260920 在 Free 23 上双向实测）

| # | 查询 | 结果 | 证明 |
|---|---|---|---|
| 1 | `SELECT dummy FROM dual` | 成功 | 裸写小写折叠为 `DUAL` 后命中字典对象 |
| 2 | `SELECT dummy FROM "dual"` | **ORA-00942** `table or view "DBX_TEST"."dual" does not exist` | 引号**保留原样、大小写敏感** |
| 3 | `SELECT COUNT(*) FROM dbx_test.issue_new` | **ORA-00942** `"DBX_TEST"."ISSUE_NEW" does not exist` | 裸写折叠后**找不到以引号创建的小写表** |
| 4 | `SELECT COUNT(*) FROM dbx_test."issue_new"` | 成功，100 行 | 引号引用命中小写表 |
| 5 | `SELECT 1 AS Abc, 2 AS "Abc" FROM dual` | 列标签 `ABC` / `Abc` | 列别名侧同构印证 |

**结论与陷阱**：
- **Oracle 裸标识符折叠为大写、引号内精确匹配**——所以「字典里含小写字母的名字（即以引号创建的对象）被裸写引用」不是静默改语义，而是**直接 `ORA-00942` 报错**（功能失效）。
- **但反过来，实体来源的小写派生名（`NamingStrategy.toSnakeCase` 产物）裸写折叠成大写恰恰是正确行为**——那类名字本就是「不带引号创建」的。→ **不能无条件把 Oracle 的「非全大写即加引号」照搬进生成器**，必须按「名字来源」分流（目录来源 vs 实体来源），否则引入正确性回归。这条是本项目 O-42 / T-OracleQuoteCaseSource 的 C 方案弃用依据。
- `DialectH2VerificationTest` 的 `MODE=Oracle` 是 H2 兼容模式，**折叠语义与真 Oracle 不等价**，不能拿它冒充验证。
- `dbx_execute_batch` 的 `continue_on_error=true` 很适合这种「一条通一条错」的对照实验：每条独立返回状态与错误码，不会被首条失败打断。

## 折叠方向三族（20260921 三库真机实测，**推翻「达梦与 Oracle 同族」的想当然**）

| 族 | 方言 | 裸写折叠 | 目录名含…时**必须**加引号 | 实测证据 |
|---|---|---|---|---|
| **UPPER** | Oracle | → 大写 | **含小写** | 见上表四组读数 |
| **LOWER** | PostgreSQL（KingBase 待测） | → 小写 | **含大写** | `FROM INFORMATION_SCHEMA.TABLES` 命中 `information_schema.tables`（261 行）；`FROM information_schema."tables"` 命中；**`FROM information_schema."TABLES"` → `relation "information_schema.TABLES" does not exist`** |
| **NONE（不敏感）** | **达梦 DM8** | 不折叠、大小写不敏感匹配 | 都不需要 | `SELECT COUNT(*) FROM sys.sysobjects` / `FROM sys."sysobjects"` / `FROM sys."SYSOBJECTS"` **三形态均返回 1029 行**（字典里系统表是大写） |

- **PG 是 Oracle 的镜像**：两者都以「引号 = 精确匹配」为共同前提，但**裸写的折叠方向相反**。所以「含小写即加引号」是 **Oracle 专属规则**，套到 PG 族方向正好反了——PG 族要的是「含**大写**即加引号」。→ 正确抽象维度是**折叠方向族**（UPPER/LOWER/NONE），不是「数据库品牌」，也不是「是否覆写了某函数」。
- **「某方言没覆写判定函数」不等于「有缺陷」**——达梦实测大小写不敏感，现状（走默认委托、不做大小写判定）本就是对的。**判「缺没缺」之前先测那个库的语义**，别从「别的库有、它没有」推。
- **口径分歧登记**：DBX 把 `{dameng, db2}` 归入其 `UPPER_FOLDING` 组，与我方 DM8 实测不符——**可能因 DM8 的 `CASE_SENSITIVE` 初始化参数而异**（不同实例行为不同）。遇到分歧时**以自己实测的实例为准**并登记，不照抄竞品归类。
- **`EXPLAIN (FORMAT JSON, VERBOSE)` 在 PG 上返回单列 JSON 文本**（列名 `QUERY PLAN`，值形如 `[{"Plan":{"Node Type":"Result","Parallel Aware":false,…}}]`）——不是人类可读的文本树。**任何按 `Seq Scan on (\w+)` 之类文本树正则解析 PG 计划输出的代码都永不命中**（本项目 `ExplainIndexAdvisor` 即此缺陷，20260921 实测坐实）。

相关：[[reference-real-ide-debug-entry]]（该文件里记的 dbx 连接只有本地 MySQL，本文件补全）、[[project-pending-plans]]（T-OracleQuoteCaseSource 立项与定案；T-IdentifierFoldingFamily 折叠方向族）。

**DBX 连接库可直接读（2026-09-23 用户提示后实测）**：需要**任意**在册连接的口令/主机/端口时，不必逐个问用户——
DBX 桌面版把连接存在 SQLite 里：`%APPDATA%/com.dbx.app/dbx.db`（+ `-wal`）。
表结构：`connections(id, config_json)`（`config_json` 内含 `name`/`db_type`/`host`/`port`/`username`/`database`/`save_password` 等）
与 `connection_secrets(connection_id, key, secret)`（`key='password'`）。
**只读姿势**：先把 `dbx.db` 与 `dbx.db-wal` 复制到临时目录再用 `sqlite3` 打开（避免与运行中的 DBX 抢锁）。
本机实测：56 条连接，其中 **46 条测试环境连接**（host `114.66.55.245`，账号多为 `dbx_test`，统一口令）——
含 PostgreSQL 16.14/14.23/17.4、GaussDB/openGauss 5.0.0、KingbaseES V8、达梦 DM8、Oracle Free 23/11g/18c/21c/19c、
MySQL 5.7.44/8.4.6、MariaDB 10.11、Xugu、GBase 8a/8s、Doris、StarRocks、ClickHouse、CockroachDB、Trino 等；
**测试环境里没有 SQL Server**（需要 SQL Server 时用本地 Docker 起 `mcr.microsoft.com/mssql/server:2022-latest`）。
用途：把这些凭据配进 runIde 沙盒的**独立一次性工程**（不要配进 demo 工程——「demo 工程不可加数据源」教训：
`DataSourceJdbcSmokeTest` 要求 demo 工程内每个数据源都能 JDBC 直连，加一个测试 JVM 没驱动的数据源即转红；
该教训与 demo 控制台 SQL 日志口径已并入 [[runide-demo-verify-workflow]]）。
