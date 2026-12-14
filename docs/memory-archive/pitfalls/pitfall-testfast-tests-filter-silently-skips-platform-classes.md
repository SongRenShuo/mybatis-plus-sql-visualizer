---
name: pitfall-testfast-tests-filter-silently-skips-platform-classes
description: testFast --tests 对平台型测试类静默不跑（桶规则与 --tests 取交集、退出码仍 0）——定向一律
  ./gradlew test --tests，跑完数 TEST-*.xml 的 tests=
metadata:
  node_type: memory
  type: project
  originSessionId: sess_06adaf7c-f880-4246-bacf-d7ccd625f041
---

`testFast` 的划桶规则是「测试源码零 `com.intellij` 引用」才进快桶（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts:411`，`fastBucketClasses`），而 `--tests` 过滤与该桶规则取**交集**。于是 `./gradlew testFast --tests "<平台型 FQCN>"` 会被桶规则先排除，Gradle 不报错、不改退出码、照样 `BUILD SUCCESSFUL`，只静默剩下几条纯逻辑用例。

凡 `extends BasePlatformTestCase` 或 import `com.intellij.testFramework` 的用例，定向一律用 `./gradlew test --tests "<FQCN>"`。

证据（T-UserFreezeTriage，2026-11-19）：一条命令同时点名 `EdtDispatchTest`（4 例，平台型）、`DynamicUnloadWriteSafeTest`（6 例，平台型）、`EdtBoundedWaitGuardTest`（3 例，纯逻辑），日志只写「3 tests completed」，`build/test-results/testFast/` 下也只有守卫那一个 XML。改 `./gradlew test --tests` 后同批拿到 4/0 + 6/0 + 3/0。仓内已记 LESSONS **L86**。

**Why:** 静默跳过不改变退出码，`BUILD SUCCESSFUL` + 少量用例看起来完全正常——2026-11-19 差点把「3 例全绿」当成定向收口读数。

**How to apply:** 跑定向前先确认该类有没有 `com.intellij` 引用（有就换 `test` 任务）；跑完用 `TEST-*.xml` 的 `tests=` 与预期例数对账，别只看到绿就走。相关：[[pitfall-platform-test-edt-pump-instance-and-locale]]、[[reference-push-test-ci-only-master]]。
