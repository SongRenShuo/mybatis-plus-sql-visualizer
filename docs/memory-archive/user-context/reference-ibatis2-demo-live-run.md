---
name: reference-ibatis2-demo-live-run
description: ibatis2-demo 的真机跑法与它实际打出来的 iBatis 2 日志形态——脱离 IDE 用 java -cp 跑（cp.txt 在 target/ 下）、本地 MySQL mp_demo 必需、真机输出只有 conn/pstm/rset 没有 stmt，以及 20261110 那次 IDE 跑的捕获读数
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_bc05cbeb-0d36-4326-82dc-7ebcbcb95ab8
---

# ibatis2-demo 跑法与真实日志形态（20261110 实测）

**它是 main class，不是 web 应用**：入口 `cn.song.ibatis2demo.Ibatis2ExecMain`（真实执行）与 `Ibatis2Main`（离线渲染自检），
没有 HTTP 端点。**增强捕获只在 IDE 里跑才挂得上 agent**（premain 注入靠 Run 配置扩展），所以验捕获必须从沙盒 IDE 起。

**脱离 IDE 取「真日志形态」的跑法**（只要控制台原文、不要捕获）：

```bash
cd mybatis-plus-sql-visualizer-demo/ibatis2-demo
java -Dibatis2demo.rounds=1 -cp "target/classes;$(cat target/cp.txt)" cn.song.ibatis2demo.Ibatis2ExecMain > /tmp/ibatis-run.log 2>&1
```

两个容易踩的点：`cp.txt` / `cp2.txt` 在 **`target/`** 下而不是模块根（依赖清单是构建时导出的）；`-cp` 里是**分号分隔**的
Windows classpath，别拿去 cygpath（见 [[pitfall-gitbash-cygpath-classpath-list]]）。前置条件是本机 MySQL `localhost:3306/mp_demo`
（root/root），`bootstrap()` 会幂等建 `T_USER` + 3 行种子。

**真机输出形态（2.3.4.726，log4j2 把 `java.sql`/`com.ibatis` 开到 DEBUG）**：

| 形态 | 来源 | 实测条数（1 轮 17 语句） |
|---|---|---|
| `{conn-N} Connection` / `{conn-N} Preparing Statement: <sql>` | `ConnectionLogProxy` | conn- 32 条 |
| `{pstm-N} Executing Statement: <sql>` + `Parameters: [...]` + `Types: [...]` | `PreparedStatementLogProxy` | pstm- 30 条 |
| `{rset-N} ResultSet` / `Header:` / `Result:` | `ResultSetLogProxy` | — |
| `{stmt-N} Statement: <sql>` | `StatementLogProxy`（只有 `createStatement()` 才产生） | **0 条**——这套 DAO 全程走 prepare |

⇒ 想验 beta.1 补的 `{stmt-N}` 形态，**这个 demo 造不出来**（iBatis 的 `SqlMapExecutor` 对查询/更新都走 PreparedStatement）；
要造只能用裸 JDBC `createStatement()` 的宿主，或在解析器测试里喂真实形态样本。

**本地跑会有一片 EXPECT-FAIL 是环境问题不是缺陷**：本机 `mp_demo.T_USER` 的列与 `User.xml` 的 `userResult` 对不上，
`selectAll`/`selectById`/`selectByInclude` 等会报 "error occurred while applying a result map"。判 demo 自身是否健康看
`selectEscapes`、`updateUser` 这类不依赖结果映射的条目是否 OK；要干净读数先对齐表结构。

**20261110 在沙盒 IDE 里跑 Ibatis2ExecMain 的捕获读数**（idea.log，19:09:38 起）：premain 会话建立 pid=93760、`CONFIG 已生效 ACK#1`、
`SqlLogConsoleBridge attachFilter … attached to ConsoleViewImpl` 成功；**只有 3 条 `日志时间未命中`**（全是 app 自举的裸 JDBC：
`CREATE TABLE IF NOT EXISTS T_USER…`、`SELECT COUNT(*) FROM T_USER`、`INSERT INTO T_USER VALUES (1,'alice',…)`），
17 条 DAO 语句因命中日志时间而不留痕；全程**没有**「控制台解析诊断（增量）」计数变化（= 没报未识别形态、没报丢弃）；
19:10:08 进程结束、通道回收。⇒ 日志只能证「链是通的」，**条目的对错必须看面板（截图）**。

相关：[[project-ibatis2-demo-real-exec]]、[[reference-demo-live-verification-endpoints]]、[[pitfall-sqlv-render-logs-missing-ibatis-stmt-form]]。