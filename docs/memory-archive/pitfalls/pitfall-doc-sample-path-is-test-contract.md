---
name: pitfall-doc-sample-path-is-test-contract
description: docs/ 下的示例文件被测试按字面相对路径读取，搬家会同时打断生产契约与守卫测试——搬之前先 grep 路径字面量
metadata:
  node_type: memory
  type: project
  originSessionId: session_68d8a4de99e00fbb7cd6b7c238b97ffc
---

`docs/instrumentation/SqlSourceInterceptor.kt` 不是普通文档，是发给用户手工拷贝的拦截器示例（自包含、只依赖 MP + JDK）。它被**两个测试按字面相对路径读取**：`src/test/.../log/SourceInterceptorTemplatesTest.kt:90`（拼 `docs/instrumentation/SqlSourceInterceptor.kt`）、`src/test/.../log/agent/LocatorSkipPrefixSyncTest.kt:66`（`readSource("docs/instrumentation/SqlSourceInterceptor.kt")`，且该测试是双侧跳过前缀的漂移守卫）。生产侧 `log/SqlSourceMarker.kt:16` 的 KDoc 与中英双语 `MpSqlVisualizerBundle*.properties` 注释里也写着这个路径。

**Why**：文档整理时容易按「目录是否整齐」判断该搬，但这一个文件同时是用户可见产物 + 守卫测试的契约源。搬动要同步改测试、改 KDoc、改双语 bundle，收益只有「少一个单文件目录」，属跨代码面改动。

**How to apply**：迁移 `docs/` 下任何文件前，先 `grep -rn "<相对路径片段>" src src/test *.kts`；命中即视为硬约束，单独立任务做（含守卫反向验证），不要并进批量文档整理。同族判据也适用于其他被守卫测试当契约源读的示例/资源文件。

相关：[[pitfall-refactor-move-missing-line-check]]、[[project-doc-conventions]]
