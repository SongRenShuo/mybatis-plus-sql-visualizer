---
name: reference-agent-minimal-repro-harness
description: 真机级捕获复现的最轻装置——约 120 行假 IDE 探针（收 HELLO 即下发 CONFIG，逐帧打印 EVENT）+ 一个 JDBC 载荷类，不必起 Spring demo；含帧格式、CONFIG 必要性、DBX Oracle 端点与 20261110 实测读数
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_b3ebe962-4ada-4226-8a82-7e96f8cc196b
---

# 最轻的真机级捕获复现装置（探针 + JDBC 载荷）

`dev-support/e2e-fake-ide` 那套需要 Spring Boot demo + Maven classpath，验「某一类语句能不能被捕获」太重。
20261110 用更轻的一套跑通了：**一个 ~120 行的 `Probe.java` + 一个 JDBC 载荷类**，十几秒出结论。

## 装置

- **探针**（`tmp/oracle-repro/Probe.java`，仓内 `tmp/` 已 gitignore）：ServerSocket 监听 →
  `readInt` 长度 + `readUnsignedByte` cmd + body；收到 `cmd==4`（HELLO）后**立刻下发**
  `cmd==3`（CONFIG）`{"disabled":false,"desensitize":false}`；`cmd==1` 按 `"sql"` 字段打印语句首词归类，
  `cmd==2` 心跳原样打印（顺带核心跳新键是否真的在产）。
- **载荷**：同一连接依次跑四条——`ps.executeUpdate()`（MyBatis 写路径）、`ps.execute()`（**iBatis 2.x 写路径**，
  `SqlExecutor` 对更新也调 execute）、`ps.executeQuery()`、plain `Statement.executeUpdate()`；
  末尾回读 `COUNT(*)` 证明写入真落库（排除「语句根本没执行」）。
- **启动**：`java -javaagent:<agentFatJar>=port=<探测端口>;logLevel=debug -cp "<载荷>;<驱动 jar>" 载荷 <url> <user> <pass>`，
  探针必须先于应用 bind（agent 在 premain 就回连）。

## 三个硬前提

1. **必须下发 CONFIG**：不下发时 agent 处于停采态（且 T-07 看门狗 15s 后自停），事件永远是 0——不是缺陷。
2. 帧格式是 `writeInt(body.length)` **+** `writeByte(cmd)` + body（len 不含 cmd）。
3. Git Bash 里 `-javaagent:...=port=X;logLevel=debug` 的 `;` 会被 MSYS 当分隔符/路径转换：
   整串加引号 **且** 前缀 `MSYS2_ARG_CONV_EXCL='*'`；classpath 的分号同理。

## 20261110 实测读数（Oracle 侧，未复现用户问题）

- 端点：DBX 在册 **Oracle AI Database 26ai Free 23.26.2.0.0**，`jdbc:oracle:thin:@//114.66.55.245:20095/FREEPDB1`；
  凭据不必手抄——在 `.local/dialect-external-matrix.release.properties` 的 `oracle23` 段（user/password/url 三键）。
- 结果：8 条事件全到（BEGIN/CREATE/两条 INSERT/两条 SELECT/DELETE…），**四条写入路径一条不漏**；
  应用侧 `rows in table = 3`。
- 同轮顺带验证心跳四键在生产链路上是活的：`"blind":""`、`"assembleFailures":0`、`"nestSuppressed":0`、`"unresolved":0`。
- JDK：gradle 的 daemon JVM `C:\Users\USER\.jdks\ms-17.0.19`（本机 PATH 上的 java 是 JDK8，跑 ojdbc11 会崩）。

## 三层判别载荷（20261110 追加，用于「登记了却没采到」这类形态）

在基础载荷之上加三种变体，能把原因一层层切掉：

1. **反射查登记表**（`PanweiRegistryProbe.java`）：`prepare` 完直接 `Class.forName("…StatementRegistry")`
   （**别把 agent jar 放进 `-cp`**，否则与 `-javaagent` 那份形成两个类副本、读到空表造成假阴性）
   反射调 `get(stmt)` 打印 `sql=`/`url=`。表里有 ⇒ 不是 prepare 面；表里没有 ⇒ 登记面/织入面。
2. **Hikari + iBatis 式 JDK 代理**（`OraclePooledRepro.java`）：`HikariDataSource` + `Proxy.newProxyInstance(
   {PreparedStatement, CallableStatement})` 包一层（与 iBatis `PreparedStatementLogProxy` 同形），
   模拟 agent 视角的三层嵌套 execute 帧。
3. **门禁开关**：同载荷加 `-Dsqlvis.agent.nestGate=false` —— 出现 = `NestGate` 抑制（见
   [[pitfall-nestgate-depth-leak-suppresses-thread]]）；仍缺 = 回实例/组装面。

20261110 三种变体在**香港磐维 A 模式**上正是靠这三步定因的（Oracle 负对照 + 代理层加测都未复现）。
磐维端点 `jdbc:panweidb://155.103.159.54:26201/panweidb`（凭据见 [[reference-panwei-instance-and-image]]），
驱动用仓库夹具 `database-lab/vendor/drivers/panweidb-jdbc-2.0.0.jar`。

## 第 4 种变体：观测构建（20261110 追加，用于定位「泄漏帧是哪一帧」）

用**带观测的 agent 构建**（`t-nestgate-observe` 分支的 `agentFatJar`）跑同一载荷，载荷里把「先打一条 plain
Statement → 等 8s → 再打 PS 三条」拉开时间，就能让 `nestStale` 阈值（默认 5s）判出陈旧链，并在
`logLevel=debug` 打下**一行 dump + 前 12 帧**。两档对照的判读：

- 门禁开：PS 零事件 + 心跳 `nestStale > 0`、`nestMaxDepth ≥ 2` → dump 栈里最外层已织方法就是泄漏帧；
- 门禁关：事件全出 + 三拍心跳全 0（`maxDepth` 也恒 0，属预期——观测点与门禁共用 `enabled` 短路）。

20261110 用这套把磐维 A 模式的泄漏帧定到 `org.panweidb.jdbc.PgStatement.execute`（成功/失败路径同一 dump）。

⇒ 这套装置的用途：**把「某一类语句丢不丢」从「猜」变成「一次实验」**；
判读顺序仍是「先看面板字段定通道 → 再看控制台行首定形态 → 最后查 agent 侧」
（见 [[pitfall-sql-log-form-recognition-gaps]]）。