---
name: reference-cn-db-driver-families
description: 瀚高/海量/金仓/磐维四族 JDBC 驱动的坐标、URL
  子协议、重定位分叉事实与保留字/平台方言面——增强捕获白名单与方言推断表的唯一判据来源（20261029/20261106 字节码级实测）
metadata:
  node_type: memory
  type: reference
  originSessionId: session_75f77c740f8e46a14f3685d1bdad249e
---

# 国产库驱动族事实（瀚高 / 海量 / 金仓）

20261029 用 `unzip -p …  META-INF/services/java.sql.Driver` + `javap -c` 实测六份 Maven Central 制品。**共同结论：三族的默认驱动都是 pgjdbc 整体改名分叉，`org/postgresql` 条目数均为 0**——所以 [[pitfall-agent-capture-zero-events-diagnosis]] 那类「PG 名单覆盖一切 PG 系」的推定不成立，增强捕获语句面必须逐族登记。

| 坐标 | Driver 类 | URL 子协议 | 备注 |
|---|---|---|---|
| `com.highgo:HgdbJdbc:6.2.5` | `com.highgo.jdbc.Driver` | **仅 `jdbc:highgo:`** | 语句类 `com.highgo.jdbc.jdbc.PgStatement/PgPreparedStatement/PgConnection`；默认端口 5866 |
| `com.highgo:hgdb-pgjdbc:42.5.0` | `org.postgresql.Driver` | `jdbc:postgresql:` | 原版 pgjdbc 直用（518 个 org/postgresql 类） |
| `cn.com.vastdata:vastbase-jdbc:2.16.1v` | `cn.com.vastbase.Driver`（父类 Object） | **仅 `jdbc:vastbase:` 与 `jdbc:dws:iam:`**（`jdbc:postgresql:` 被拒，错误串逐字） | pgjdbc 42.7.4 改名；`cn.com.vastbase.jdbc.PgStatement` 等；默认端口 5432 |
| `cn.com.vastdata:vastbase-jdbc:2.16p` | `org.postgresql.Driver` | `jdbc:postgresql:` | 原版 pgjdbc，jar 内 0 个 vastbase 类 |
| `cn.com.kingbase:kingbase8`（8.6.0 / 9.0.1 / `-mysql` / `-sqlserver`） | `com.kingbase8.Driver` | **仅 `jdbc:kingbase8:`**（四份 jar 常量池一致） | 语句类 `KbStatement/KbPreparedStatement/KbCallableStatement`、连接 `KbConnection`；`org/postgresql` 条目 0 |
| `cn.com.kingbase:postgresql-for-kingbase:9.0.0.jre7` | `org.postgresql.Driver` | `jdbc:postgresql:` | 原版 pgjdbc（646 类）——**用它构建的金仓项目会被推断成 PostgreSQL** |

## 其它可落码事实

- **平台方言面**：IDEA 262.10968.63（`plugins/DatabaseTools/lib/modules/intellij.database.dialects.*.jar` 逐包列举）只有 base/bigquery/cassandra/clickhouse/cockroach/couchbase/db2/derby/dynamo/exasol/generic/greenplum/h2/hive/hsql/maria/mongo/mssql/mysql/oracle/postgres/redis/redshift/snowflake/spark/sql92/sqlite/sybase/vertica —— **无 highgo / vastbase / kingbase / dm / opengauss**。`IdeaSqlContextBridge.pluginDialectName` 要求平台 language id 与插件方言名逐字相等（仅 `TSQL`→`SQL Server` 特例）。
- **MyBatis-Plus 侧**：`DbType` 在 `mybatis-plus-annotation`（**不在 core**，按 core 的 sources jar 找会扑空）。`KINGBASE_ES` / `HIGH_GO` / `VASTBASE` / `OPENGAUSS` 均 `postgresqlSameType()=true` ⇒ `DialectFactory` 全部产出 `PostgreDialect`（`" LIMIT ? OFFSET ?"`）；只有 `GAUSS_DB` 走独立 `GaussDBDialect`（`" LIMIT ?,?"`）。三族在 MP 侧**没有**专有分页类。
- **瀚高保留字（20261029 复核订正：不是严格超集，双向有差集）**：V4.5 附录 2 = 150 词（附录 3 关键字 754 词，表格区域精确计数无噪音）。与 `PG_RESERVED` 比：**瀚高独有 65 词**（`between`/`bigint`/`bit`/`boolean`/`char`/`coalesce`/`extract`/`cross`/`join`/`like`/`ilike`/`values`/`xmltable` 等类型名与函数名，即 PG 的 `reserved (can be function or type name)` 那一档加更多）、**PG 独有 1 词 `procedure`** ⇒ 正确做法是**取并集 151 词**，只取任一单表都会漏包。注意 PG 侧词数随分支变：master `PG_RESERVED`=84，dev（并入 T-GaussDbDialect 补了 `is`/`procedure`）后 =86。**V9 在线文档无保留字附录页**（appendix*/referenceFour16+ 全 404）→ 只能引 V4.5 附录并把口径写清。
- **海量保留字**：四模式四份表——PG 840 行/保留 163、Oracle 940/172、MSSQL 802/174、**MySQL 仅 105 行/22（差分表，不能当全量用）**；官方《开发规范》自己建议查 `pg_get_keywords()`。
- **金仓保留字**：官方 V9 标「保留」117 词与插件 `KINGBASE_RESERVED` 逐词相等；但引擎 `pg_get_keywords()` 把 `enckey` 标 `R` 且列引用报错 → 官方文档表与引擎行为不一致，按「宁可多包」补。

## 增强捕获覆盖面（20261030 审计，14 方言）

三张表逐行核对（`DriverRegistry` connect 面 / `WeaveSpecs` 语句面+prepare 面 / `StatementWeaverVendorCoverageTest.VENDOR_NOT_COVERED`）：

- **全链路（connect+语句+prepare）＝12 族**：MySQL、PostgreSQL、Oracle、SQL Server、H2、DM、openGauss、GaussDB（含华为两族）、金仓、瀚高、海量、**磐维（20261106 补，字节层 15/0/0/0）**。后三族 20261030 补登（`87a0f6c0`），字节层「真实 jar 织入 + JVM 链接期校验」全过——预担心的金仓 `KbStatement.execute` chop 帧**未触发** VerifyError。
- **只有角标、零 SQL＝2 族**：**MariaDB、SQLite** ——connect 面在册但语句面未登记，且在 `VENDOR_NOT_COVERED` 里显式认领「未纳入测试矩阵」。修法是纯本地活（`mariadb-java-client` / `sqlite-jdbc` 已在主项目 testImplementation 里）。
- **三面全空＝1 族**：**OceanBase** ——agent 侧全仓 grep `oceanbase` 零命中，连 connect 面都没登记 ⇒ attach 后完全静默。
- 另有非方言的 HSQL/GBase 同为角标档。**共同边界**：11 族全链路也**没有一条真实 attach 端到端读数**（事件回流 IDE 面板需要 IDE 监听通道），对外任何一族都不得写「增强捕获已验证」。

- **未登记厂商只能走接口兜底（20261106 补）**：`CaptureBudget.DEFAULT_SCAN_LIMIT = 5000`、attach 路径只跑一轮 `runPass`（只有 premain 才有启动后补挂轮）、失败不重试。2~4 万类的遗留应用里 `getAllLoadedClasses()` 前 5000 个同时扫到连接类与语句类的概率很低；且无参 `executeQuery()` 属 `EXEC_CTX`，SQL 文本靠 prepare 面登记——只命中语句类也出不了事件。新厂商的正路是显式登记三面，不要指望兜底。

## 磐维（PanweiDB，20261106 已取证并登记）

本机 `panweidb-jdbc-1.0.0.jar`（844,003 B / class 52 / sha256 `b17065f5…1156`）实测：**整包重命名**——jar 内 `org/panweidb/` 374 条、`org/postgresql/` 0 条，`META-INF/services/java.sql.Driver` = `org.panweidb.Driver`。

| 代 | 驱动包 / 驱动类 | URL 前缀 | 备注 |
|---|---|---|---|
| V1 | `panweidb-jdbc-1.0.0.jar`：`org.panweidb.Driver` | `jdbc:panweidb:` 或 `jdbc:dws:iam:`（`Driver.class` 常量池逐字） | 语句类 `org.panweidb.jdbc.PgStatement/PgPreparedStatement/PgCallableStatement`（Callable 自有 `executeUpdate()`/`executeWithFlags(int)`）、连接 `PgConnection`（`getURL()` public）；用户现场是这代，三面已登记并过字节层 |
| V2 2.0.0（用户实拿的 `panweidb-jdbc-2.0.0.jar`） | 890,254 B / 2023-12-28 构建 / class 52 / sha256 `ed4e0dca…5fb5d`：**仍是 `org.panweidb.Driver`** | `jdbc:panweidb:` / `jdbc:dws:iam:` | 与 V1 同构：`org/panweidb/` 399 条、`org/postgresql/` 0、`cn/com/panweidb/` 0；`PgStatement/PgPreparedStatement/PgCallableStatement/PgConnection` 同名同形态 ⇒ **现有三面登记直接覆盖，无需新登记**（字节层用例自动遍历 `panweidb-jdbc-*.jar`，V1/V2 同轮 15/0/0/0） |
| V2 p 版（官方默认，指南口径） | `postgresql.jar` / `panweidb_jdbc_$version<v\|p>_$buildtime.jar` 的 p 版：`org.postgresql.Driver` | `jdbc:postgresql:` | **现有 pgjdbc 三面登记直接覆盖，无需新登记** |
| V2 v 版 | `panweidb-jdbc-<$version>v.jar`：`cn.com.panweidb.Driver` | `jdbc:panweidb:` | 另一套包形（`cn.com.panweidb.*`），**无 jar 未登记**；真机出现时靠券 D 的「未登记类名」点名 |

- **两个同名不同义的参数（20261106 订正，别再混）**：建库参数 `DBCOMPATIBILITY` = Oracle(A，**默认**) / MySQL(B) / TD(C) / SQL Server / PostgreSQL，决定 SQL 语法；JDBC 连接参数 `db_compatibility`（V2 指南 §4.4.5，默认 `postgresql`）只控制 ResultSetMetaData 返回列名大小写，**不表示 SQL 兼容模式**。V1 驱动没有后者（jar 内只有协议层 `compatibilityMode` 字段）。
- 方言映射：`panwei` / `panweidb` **恒映射 Oracle**（A 是出厂默认），PG/MySQL 模式的库由用户手动改选。先前那版「按 `db_compatibility` 参数感知」已撤（会把「Oracle 模式 + 为小写列名设 postgresql」误判成 openGauss），不变式用例 `panweiClientDbCompatibilityMustNotChangeDialect` 钉住。详见 [[pitfall-panwei-db-compatibility-two-params]]。
- 获取渠道：官方文档 open.10086.cn 公开；**墨天轮两个 2.0.0 doc 页需登录**（`/doc/<id>` 匿名返回「404 - 墨天轮」页、`/api/doc/download/<id>` 返回 401「请登录后操作」），公网无其它镜像。

## 真机可用性

- DBX 在册：金仓 `KingbaseES V8`（`114.66.55.245:20097/dbx_test`，`V009R001C010`，`database_mode=pg`）；DSBX 里另有 `不大 |` 三条新连接（OceanBase 用 `mysql` 类型，见 [[reference-test-server-port-and-dbx-policy]]）。
- **自建实例（20261030，测试服务器 103.36.220.245）**：瀚高 25866、海量 A 25432、海量 B 25433、OceanBase CE 25881、SQL Server 21433。瀚高/海量/OB 都是**社区第三方镜像**（非厂商官方发布物）⇒ 读数只能标「社区镜像引擎级」；SQL Server 是微软官方镜像。
- **插件渲染套件已在三族真机跑通**（`DialectDockerVerificationTest` 外部实例模式，逐保留字渲染 SELECT/INSERT/UPDATE/UPSERT）：瀚高 153 词、海量 201 词、金仓 118 词全 PASS。国产库仍无厂商官方 Docker 镜像，官网渠道需注册。

**How to apply**：给这三族写增强捕获白名单、URL 推断表或保留字表时以本表为准；不要从「基于 PostgreSQL」推形态——openGauss 的 upsert 反族、Vastbase 同收两种 upsert 都是反例。相关：[[project-xc-dialects3-research]]、[[pitfall-java-linkage-visible-at-link-time]]（改名分叉的类加载含义）、[[reference-dbx-mcp-oracle-verification]]。
