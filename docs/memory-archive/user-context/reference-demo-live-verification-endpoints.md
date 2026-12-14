---
name: reference-demo-live-verification-endpoints
description: 对着正在跑的 mybatis-plus-demo 验内测版修复时的入口与证据通道——可用/不可用端点、agent 是客户端（55427 只能插件连）、状态栏读数不进 idea.log、以及怎么确认在役插件是哪个构建
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_bc05cbeb-0d36-4326-82dc-7ebcbcb95ab8
---

# 真机验证：跑着的 demo + 沙盒插件（20261110 实测）

**装置**：`mybatis-plus-demo` 模块（`MybatisPlusDemoApplication`）监听 **8081**，`target/classes/application.yml` 的 `active=panwei`（香港磐维）；宿主 JVM 带
`-javaagent:…\sandbox\…\system\plugins\mpsv-agent\mps-sql-agent-<hash>.jar=port=55427;logLevel=warn;stackFrames=24`，跑在 runIde 沙盒
**IU-2024.3.7.1** 里；沙盒日志 `.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/log/idea.log`。

**先确认在役的是哪份代码**：沙盒 `plugins/mybatis-plus-sql-visualizer/lib/mybatis-plus-sql-visualizer-<版本>.jar` 的**文件名 + mtime** 对比 `git log -1 --format=%ci`，
再核 `mpsv-agent/` 下同名 agent jar 的 mtime。版本串不会随未发行提交变（Unreleased 里仍叫 beta.2），只能靠时间戳判。

**agent 是客户端，不是服务端**：`SenderLoop.dialer.dial("127.0.0.1", serverPort)`，**插件才是 55427 的服务端**。所以外部连 55427 读不到心跳，也拿不到
`nestStale` / `nestMaxDepth` / `已收事件` / `门禁陈旧`——这些只在面板状态栏与心跳里，**idea.log 里没有**。要从日志判捕获健康，只能用下面几类行。

**端点可用性（user 是 PG 族保留字，整组都别用）**：

| 端点 | 行为 |
|---|---|
| `/user/*`、`/user/full/*`、`/user/ext/*`、`/wrapperAdvanced/*`、`/wrappedJdbc/*`、`/jdbc/*` | 都是 `user` 表 ⇒ 磐维上 500（`select id from user` 直接报 column does not exist）。**用户明令：别测 user 表** |
| `GET /order/list`、`/order/sum` | 正常（`t_order`） |
| `GET /order/discount?rate=1&status=N` | UPDATE `t_order`（rate=1 可做无副作用写） |
| `POST /config/factory/activeRecord`（JSON：SysConfig） | 串行做 INSERT + `updateById(id=1)` + `deleteById(1)`（**会删掉 sys_config 的 id=1 种子行**，跑完记得补回） |
| `GET /logFeed/sqlError` | 必然 500 的失败语句（验 NestGate 异常出口最省事） |
| `GET /logFeed/heartbeat?times=N`、`/logFeed/storm` | 批量灌 SELECT |

**证据通道（idea.log 可读的部分）**：`[M36] result watch started` / `result tab not appeared after 40 attempts`、`[T-CEC] console tail`、
`LogPerfProbe … LogBridge.handleLine count=`（控制台解析吞吐）、`AgentSession 日志时间未命中 #N` 与 `增强通道首条事件已到达`、
`SqlLogManager [M37.3] 首条 SQL 自动展开`（约 60s 防抖窗口，出现≠每条语句都展开）。

**20261110 的两条结论读数**：连打 3 次 `/logFeed/sqlError`（全 500）之后，`/order/list`、`/order/sum`、`/order/discount` 与一条 `INSERT INTO sys_config` 照常被捕获
⇒ beta.2 的 NestGate 异常出口修复在磐维 A 模式上成立；INSERT 能进预览（截图里的调用链 `org.panweidb.jdbc.PgPreparedStatement#execute` + 5 参填好）
⇒ beta.1「磐维只出 SELECT 不出 INSERT」成立。beta.1 的另两条（`statementType="STATEMENT"` 的 `==>  Executing:`、iBatis `{stmt-N} Statement:`）
**这个 demo 造不出来**：没有 statementType 样例、iBatis 在 `ibatis2-demo` 另一个模块。

**iBatis 面**：`ibatis2-demo` 是 main class（无端点），必须从沙盒 IDE 起才挂得上 agent；脱离 IDE 用
`java -cp "target/classes;$(cat target/cp.txt)"` 只能取控制台原文。跑法与真实日志形态见 [[reference-ibatis2-demo-live-run]]。

相关：[[reference-panwei-instance-and-image]]、[[pitfall-preview-dml-completion-evidence-wrong-source]]、[[reference-agent-minimal-repro-harness]]。
