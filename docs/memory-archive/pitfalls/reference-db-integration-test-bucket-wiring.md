---
name: reference-db-integration-test-bucket-wiring
description: 新增「需要 Database 插件」的测试类时必须在 buildSrc 双处登记（dbIntegrationTaskSpecs +
  dbIntegrationClasses），附单跑命令与两种漏登记的症状
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_a534afd8-5588-4158-ad1d-2a6ff7bd53ca
---

# 需要 Database 插件的测试类怎么进桶

默认 `test` / `testFast` 的 classpath 被 `buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 的 classpath filter **剥掉了** database / intellij.sql 相关 jar。所以任何用到 `SqlDialectMappings`、SQL 方言 `Language`、`SqlFileType` 的用例，放进默认桶只会退化成 no-op 的「空绿」（反射 `instanceOf` 恒 null）。这类类只能走 DB 集成通道，且要**同时**改两处：

1. 顶层 `dbIntegrationTaskSpecs`：`"testDbXxx" to "<FQCN>"` —— 生成单类 Test 任务；`testDatabase` 聚合与夜间 DB 腿由这份清单驱动。
2. `testIde` 块内的 `dbIntegrationClasses` set —— 分片侧**唯一**的排除口径，且参与配置期 `require(uncovered.isEmpty())` 的并集覆盖检查。

两种漏法各有症状：只登记 ① → 类仍被扫进 `testShardN`，在没有 database jar 的分片沙盒里必红（「沙盒未安装 com.intellij.database」、`availableValues` 为空）；只登记 ② → 没有任何任务会跑它，且 `testShards` 配置期直接抛「测试桶覆盖缺口」。

单跑：`./gradlew testDbXxx`（首次含平台沙盒准备，增量后约 30s~1min；新工作树首跑可能 5~6min）。

2026-11-10 实证：`ExecPsiGateTest`（8 例）按此登记，合并态 `tests=8 skipped=0 failures=0 errors=0`。相关 [[project-test-conventions]]、[[pitfall-platform-ui-tests-not-in-testfast]]、[[pitfall-psi-findfile-null-and-missing-exec-gate]]。

## 两个日常陷阱（2026-11-13 实测）

1. **用 `--tests` 把 DB 桶类拉进普通 `test` 任务必红，那不是回归**：如 `--tests "*Exec*"` 会命中
   `ExecPsiGateTest`，在没有 database jar 的桶里 `testDatabasePluginInstalledInSandbox` 先红，随后
   `SqlDialectMappings` 相关用例连锁红（一次 7 例）。判据是失败里有没有「沙盒未安装 com.intellij.database」类断言；
   正确做法是跑 `./gradlew testDbExecPsiGate`（本地可跑，2026-11-13 实测 30+ 例全绿，约 1 分钟）。
2. **改 exec 链/方言映射类代码，验收判据就取 `testDbExecPsiGate`**：本轮把 exec 文件的方言映射目标由 file
   改 parent dir，就是靠它 30+ 例全绿确认「PSI 门 / 映射自愈」没破（见 [[pitfall-mapped-exec-file-write-triggers-dumb]]）。
   注意该测试的断言用 `configuredLanguageId`（含继承链），目录级映射仍能读出目标方言。
