---
name: reference-agent-attach-smoke-recipe
description: 增强捕获 agent 的真实 JVM attach 冒烟配方与读数口径（服务器 JDK17 + 纯 JDBC 宿主 + -javaagent），含「premain 形态 matched=0 是正常的」这一易误判点，以及三族强转红线实测结果
metadata:
  node_type: memory
  type: reference
  originSessionId: session_75f77c740f8e46a14f3685d1bdad249e
---

# 增强捕获 attach 冒烟：配方与读数口径

测试侧「真实 jar 字节织入 + 隔离 loader JVM 校验」只证形态合法；真机 attach 要另做，做法：

1. 上 agent fat jar（`sub-projects/sql-visualizer-agent/build/dist/mps-sql-agent.jar`，**实际文件名是 `mps-sql-agent.jar`，不是 `mp-sql-agent.jar`**；清单含 `Premain-Class` 与 `Can-Retransform-Classes: true`）+ 目标驱动 jar 到服务器 `/opt/xc3-attach-smoke/`
   - **驱动 jar 别走 SFTP**（`dbx_ssh_sftp_upload` 只允许 OS 临时目录/插件数据目录，仓内路径被拒）：让服务器自己从阿里云 maven 镜像 `curl -sL` 拉，实测三族一次成功
2. 装 JDK（apt 的 `openjdk-17-jdk-headless` 足够；实测拿到 `17.0.20.1`）
3. 写**纯 JDBC 宿主**（`Class.forName` → `DriverManager.getConnection` → `Statement.execute` → 带参 `PreparedStatement` → `addBatch/executeBatch`），以 `-javaagent:…/mps-sql-agent.jar` 启动，stdout 重定向
4. 对照轮：不带 `-javaagent` 跑同一宿主，SQL 结果须逐条一致（无副作用）

## ⚠️ 核心易误判点：premain 形态的 `matched=0` 是正常的

`attach retransform: matched=0 wove=0` 在 **premain 形态**下**必然为 0**——premain 在 `Host.main` 之前执行，此时目标驱动类还没被加载，没有可 retransform 的对象。**真正的 premain 计数看 transformer 的累计值** `weavable=/woven=/failed=/noChange=`。

若想让 `matched` 有非零值，必须走 **runtime attach**（进程起来后再 attach），不是 premain。

（同族误判在 [[pitfall-fake-green-test-assertions]] ㊳ 记过另一形态：把 `matched=0` 当成「谓词没被调用」。此处是时序原因，判据相同——先看是哪个阶段打出的计数。）

## 实测读数（20261030，六族驱动两批）

**第一批三族信创**：隔离单 jar 逐族：金仓 / 海量 / 瀚高 各 `weavable=4 woven=4 failed=0 noChange=0`（每家＝Driver + Statement + PreparedStatement + Connection 四类）；三 jar 同一 classpath ⇒ `12/12`。runtime attach 三族一起 `matched=12 wove=12 unmodifiable=0 failed=0`；单族作目标 attach `6/6`（本族 3 类 + 三家 Driver 同 classpath）。

**第二批三族（T-CaptureCoverage：MariaDB / SQLite / OceanBase）**：premain MariaDB `4/4`、SQLite `4/4`、**OceanBase `5/5`**（多出的 1 个是 `JDBC4ServerPreparedStatement`，仅 agent 存在时才被加载）；三族同进程 `weavable=13 woven=13 noChange=0 failed=0`；三族同进程 attach **`matched=12 wove=12 failed=0`**，逐族隔离各 `matched=4`；`Lister` 枚举确认精确 12 类且全部 `modifiable=true`。

两批宿主退出码 premain/对照/隔离运行均 0，SQL 与批处理行数一致，无 CCE / VerifyError / LinkageError。

## 重要事实：白名单只登「父类」即可覆盖子类

MariaDB/SQLite/OceanBase 运行期实例常是 `jdbc4.*` 等子类，但**只覆写 JDBC4 专有方法**，宿主实际调用的 `createStatement()/prepareStatement(String)/set*/addBatch/executeBatch/executeQuery` 全部继承自**被织入的父类**（SQLite `jdbc4.* ← jdbc3.*`；OceanBase `ClientSidePreparedStatement ← JDBC4PreparedStatement` 且无覆写）⇒ 织入父类即生效，与既有「父类覆盖即不单列」惯例一致，现在有真实 JVM 证据。

## 强转红线（T-ConnCastSafety 的真实 JVM 复验）

`com.kingbase8.jdbc.KbConnection`、`cn.com.vastbase.jdbc.PgConnection`、`com.highgo.jdbc.jdbc.PgConnection` 三类，在**不带 agent / premain / attach 后**三形态下**都能强转成功**且强转后仍能执行 SQL，`impl=` 打印的运行时类型与目标完全一致 ⇒ **连接对象未被换成代理或包装类**，红线未击穿。

## 边界（别把它当端到端）

本轮只证「真实 JVM 织入 + 织入后宿主无异常 + 强转红线不触发」。**事件回流到 IDE 面板不在范围**（服务器无显示环境、无 IDE 侧监听通道）——对外口径仍是「attach 端到端未闭环」，不得改写成「增强捕获已验证」。未覆盖：连接池包装下的强转、`CallableStatement`、`executeUpdate` 分支、并发下 `StatementRegistry` 上下文隔离、JDK 21。

**How to apply**：服务器与端口见 [[reference-test-server-port-and-dbx-policy]]；`/opt/xc3-attach-smoke/` 保留 83 个文件供复验。
