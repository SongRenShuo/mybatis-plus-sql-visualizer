---
name: project-dialect-verification-external-instances
description: 真机方言验证走测试服务器外部实例做门禁、DBX 只做临时探测（2026-10-31 用户拍板），Docker 用例维持默认关
metadata:
  node_type: memory
  type: project
  originSessionId: sess_c5359ecd-b1eb-474e-a3b2-07a6ab51d99d
---

真机方言验证的通道选型（2026-10-31 用户拍板「测试服务器外部实例做门禁，DBX 只做临时探测 可以」），已落地为 T-DialectExternalGate：

- **门禁任务**：`./gradlew dialectExternalVerify`（`buildSrc/.../mpv-testing.gradle.kts`，类 `sql/verify/DialectExternalMatrixVerificationTest`）。读实例矩阵 `.local/dialect-external-matrix.properties`（模板 `dev-support/dialect-external/matrix.example.properties`，`-PdialectExternalMatrix=` 可覆盖），摘要落 `build/reports/dialectExternalVerify/summary.md`。三条判红底线：方言名逐字命中 `DialectRegistry`、保留字词表 ≥ 50、整轮至少一个 PASS；`optional=true` 只用于厂商锁定/权限受限实例，SKIP 必须在发行说明写明原因。
- **发版位置**：发行检查清单 RC-P1b（独立步骤，刻意不挂进 releaseGate——它依赖外部实例在线，离线会把权威链拖红）。
- **DBX**：只做临时探测（无断言载体、读数不可归档成测试计数、每连接独立密文）。
- **Docker**：`DialectDockerVerificationTest` 维持默认关（`-PmpvDockerTests=true` 才触达 daemon），不承担发版判据。
- **首轮实测（2026-10-31）**：12 条矩阵 11 PASS / 1 SKIP（官方 openGauss 5.0.0 无 public schema CREATE 权限）/ 0 FAIL；单词表规模 86~281 词，OceanBase 最慢（191s），整轮约 12 分钟。

**Why**：门禁需要可重复、可对账的读数；DBX 是会话内手工路径。

**How to apply**：发版前跑一次并把 summary 结论写进发行说明；「14 方言全部真机验证」仍不可写（GaussDB 读数取自 Kernel 503 老版本、openGauss 官方实例权限不足）。相关：[[reference-dbx-ssh-test-server]]、[[project-test-conventions]]
