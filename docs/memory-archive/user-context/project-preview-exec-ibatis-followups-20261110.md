---
name: project-preview-exec-ibatis-followups-20261110
description: 20261110 两件定性缺陷——第 1 件（预览执行 DML 完成态读错视图）已修（67a574ab，随 2026.11.11 正式版发行）；第 2 件（MCP 日志还原漏 {stmt-N}）仍开；第三件仍等用户 iBatis 面板截图
metadata:
  node_type: memory
  type: project
  originSessionId: sess_bc05cbeb-0d36-4326-82dc-7ebcbcb95ab8
---

# 20261110 待立项：预览执行完成态 + MCP 日志还原口径

**20261111 进展**：第 1 件已修——`67a574ab`（T-PreviewDmlResult）：按 DML/DDL 首关键字识别「结构上没有结果页签」的语句，提交后 8s、连接就绪即给中性提示（措辞不宣称「完成」），40 拍判定侧不再落超时归因；定向 `PreviewWriteStatementTest` 5 例（反向验证移除 INSERT 判据恰 2 红）；已随 `2026.11.11` 正式版发行（[[project-release-20261111-formal]]）。第 2 件 `{stmt-N}` MCP 还原缺口仍开。

**触发**：用户对着正在跑的 mybatis-plus-demo（磐维香港 A 模式）验 2026.11.11-beta.1/-beta.2 的修复，指出「面板的执行结果显示
好像没有，只有原生的执行结果」；随后启动 `ibatis2-demo` 测过一轮，令「问题一起立项 实施并修复」。

**已定性的两件（可写进同一份计划）**：

1. **预览执行 DML 的完成态判据读错视图** —— `DataSourceSelector.hasConsoleCompletionEvidence()` 经 `newConsoleText()` 只读
   `console.getConsoleView().getHistoryViewer().getDocument()`，而 DML 的 `1 row affected in 60 ms` 写在 **Output 视图**，
   该文档里只有 `Connected` + SQL 回显 ⇒ `completed=false`，本该走中性的 `execute.toolStatementDone`
   （「工具语句/更新语句不产生结果页签，详情见控制台 Output」）却落到 `execute.timeout.hint`，把成功说成超时。
   附带两条：40 拍（约 16s）判定晚于用户关面板（`panel removeNotify` 之后仍投递提示）；Playground/未提交会话使行不落库
   （序列 4→5 证明语句确实执行过）。详见 [[pitfall-preview-dml-completion-evidence-wrong-source]]。
2. **MCP 日志还原漏 iBatis `{stmt-N} Statement:`** —— 控制台桥的 `MyBatisLogParser` 认，MCP 的 `SqlVisualizerRenderLogsTool`
   不认（`{pstm-N}` 四行组能还原，`{stmt-N}` 单行回 "No log entries recognized"）。详见
   [[pitfall-sqlv-render-logs-missing-ibatis-stmt-form]]；同族纪律见 [[feedback-audit-sibling-surfaces-same-round]]（两条还原链要一起改）。

**待确认的第三件**：iBatis2 那次跑下来面板看到的形态（用户答「我给你截图」，未到）。日志侧只能证链通：
agent 会话 pid=93760 建立、3 条 bootstrap SQL 到达、控制台 attach 成功、无解析诊断增量；条目对错必须看图。
读数细节见 [[reference-ibatis2-demo-live-run]]。**截图到之前不要开工**，也别拿日志侧的「没异常」当面板正常。

相关：[[reference-demo-live-verification-endpoints]]、[[project-pending-plans]]。