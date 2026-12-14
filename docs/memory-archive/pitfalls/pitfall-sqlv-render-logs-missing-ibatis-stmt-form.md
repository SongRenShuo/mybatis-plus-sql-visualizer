---
name: pitfall-sqlv-render-logs-missing-ibatis-stmt-form
description: 插件 MCP 的「日志还原」工具（sqlv_render_logs）认 iBatis 的 {pstm-N} 三行组却不认 {stmt-N} Statement: 单行——控制台桥的解析器是认的，属工具面与捕获面口径分叉
metadata:
  node_type: memory
  type: project
  originSessionId: sess_bc05cbeb-0d36-4326-82dc-7ebcbcb95ab8
---

# MCP 日志还原工具漏了 iBatis `{stmt-N}` 形态（20261110 实测）

**现象**：把 demo 真实输出喂给 `sqlv_render_logs`：

- `{conn-N} Preparing Statement:` + `{pstm-N} Executing Statement:/Parameters:/Types:` 四行 ⇒ `Restored 2 statement(s)`，
  参数按类型渲染正确（`WHERE STATUS = 1`、`SET USER_NAME = '111', …`，来源标 `[ibatis]`）。
- `{stmt-N} Statement: <sql>`（iBatis `StatementLogProxy` 的形态，`Connection.createStatement()` 才有）⇒ 直接回
  `No log entries recognized. Expected MyBatis 'Preparing:' / 'Parameters:' pairs …`。

**口径分叉的位置**：控制台捕获链的 `MyBatisLogParser` 已经处理 `{stmt-N}`（T-PanweiInsertCapture F5 补的），
而 MCP 工具 `SqlVisualizerRenderLogsTool` 走的是另一套还原器，只覆盖 pstm/conn 形态 ⇒ **同一个插件里两条还原链口径不一致**。
这与既有 [[pitfall-cross-channel-dedupe-key-divergence]] 同根：两套还原器不同源。

**影响面**：只影响 MCP 工具与「日志文本→SQL」这条离线通道；面板捕获本身不受影响（控制台桥解析器是认的）。
**判据**：喂一段真实 iBatis stmt 行看它是否回 "No log entries recognized"，别只看 pstm 通过就以为两条都通。

**形态取证**：iBatis 2.3.4.726 的 `com/ibatis/common/jdbc/logging/StatementLogProxy.class` 里字面量为
`{stmt-` + `} Statement:`（javap -c 实证）；同一个包的 `PreparedStatementLogProxy` 里是 `} Executing Statement:` /
`} Parameters:` / `} Types:`。包名是 `com.ibatis.common.jdbc.logging`，**不是** `engine/log`。

相关：[[reference-ibatis2-demo-live-run]]、[[pitfall-sql-log-form-recognition-gaps]]、[[project-panwei-insert-capture-20261110]]。