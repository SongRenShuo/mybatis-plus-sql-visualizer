---
name: reference-ci-test-count-line
description: CI/本地测试腿现在会打印 MPV-TEST-COUNT 汇总行（成功腿也有例数）——2026-11-14 起，读门禁例数 grep 这个前缀
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_49bc55a9-1a09-480e-ad61-37f3be32dc94
---

**2026-11-14 起**，`tasks.withType<Test>()` 统一块（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts`）在任务收尾打印一行：

```
MPV-TEST-COUNT task=testFast tests=15 skipped=0 failures=0 errors=0 suites=2
```

**为什么有这行**：Gradle 只在**有失败**时输出「N tests completed, M failed」；成功腿日志里没有任何例数，「静默跳过大半用例」与「真全绿」在日志上完全同形（T-RollbackSnapshotPreExec 二轮 CI gate 15 腿全绿却读不出例数）。仓内历史读数（8092/0/0/9、7996/0/0/14）都是带例数形态。

**读法**：`grep "MPV-TEST-COUNT" <job log>`；一条腿一行，`tests` 是总例数、`suites` 是类数。失败腿**没有**这行（doLast 不执行），此时用 Gradle 自带的「N tests completed, M failed」。

实现要点（改这块时别踩）：
- 时间戳戳落在 `temporaryDir`，**不能写 `reports/`**——那是 `@OutputDirectory`，写进去污染 up-to-date 快照，本地测试会变成每次都重跑；
- 只统计 `mtime ≥ 戳` 的 XML，防跨轮残留混计（同 T-TestPerf10 S2 的 `.round-start` 口径）；
- **JUnit XML 首行是 `<?xml ...?>` 声明，`<testsuite>` 属性在第二行**——只读 `firstOrNull()` 会恒得 `tests=0 suites=0`（首验即此形态），必须读前 5 行拼接后再匹配属性。

相关：[[project-github-release-pipeline]] ｜ [[feedback-ci-gate-instead-of-local-full-gate]]
