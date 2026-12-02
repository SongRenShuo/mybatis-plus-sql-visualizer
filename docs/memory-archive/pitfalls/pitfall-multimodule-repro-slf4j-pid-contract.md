---
name: pitfall-multimodule-repro-slf4j-pid-contract
description: 多模块并行捕获的复验装置必须让 MyBatis 日志走 Slf4jImpl——StdOutImpl 没有 PID 前缀，行级让位判据失效，读数会误导
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_1e0efec0-3604-43a3-a92e-43d582632f93
---

多模块并行捕获的复验/夹具，日志通道配置是判据的输入，不是随便的日志偏好。

让位（yield）是**行级进程归属**：`suppressThisLine = linePid == null || liveSessionPids.contains(linePid)`。语义分三档：

- 行内 PID ∈ 健康 agent 会话集 → 让位（防 agent 与控制台双报）；
- 行内 PID ∉ 集合 → 判定来自没挂 agent 的模块，桥照常解析；
- 提不出 PID（或行超 400 字符不去提）→ 保持全局让位，宁丢勿重。

PID 提取只认 Spring Boot 标准日志前缀两种形态：`日期 时间 级别 PID ---` 或 `时间 级别 PID ---`（级别须全大写、PID 紧邻 ` --- `）。

因此复验装置若用 `org.apache.ibatis.logging.stdout.StdOutImpl`，MyBatis 三段直接写 System.out、没有时间与 PID 前缀，全部落「不可归属 → 让位丢弃」档；装置看似在测多模块归属，实际只测到保守丢弃面，读数会误导（「捕获不到」可能只是配置假象）。

正确形态：`mybatis-plus.configuration.log-impl: org.apache.ibatis.logging.slf4j.Slf4jImpl` 且 `logging.level.<mapper 包>: DEBUG`，让 logback/Spring Boot 标准格式补齐 PID。

配套观察点：让位期间打出的「让位丢弃 SQL 行」计数、面板「增强：已挂载 pid=…」、agent 事件数三者一起看，才能区分「agent 没上报」与「日志无 PID 被保守丢弃」。

2026-11-25 为 Gauss 双模块复验装置确立；装置本身见 [[project-gauss-multimodule-repro-fixture-20261125]]，让位语义来源见 [[project-multimodule-console-yield-20261121]]。
