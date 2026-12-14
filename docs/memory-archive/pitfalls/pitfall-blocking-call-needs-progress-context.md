---
name: pitfall-blocking-call-needs-progress-context
description: 平台阻塞 API（DatabaseConnectionManager.Builder.createBlocking）在裸池线程上要求
  Job/ProgressIndicator， 缺失即打 SEVERE「There is no ProgressIndicator or Job in
  this thread」；修法＝ProgressManager.runProcess( Computable,
  EmptyProgressIndicator()) 且已有指示器不得替换；「真机池线程有上下文」已被真机日志推翻
metadata:
  node_type: memory
  type: project
  originSessionId: session_b380d49669e298cff6e310c72afca927
---

# 平台阻塞式 DB 调用要求线程有进度上下文（20261023 真机日志暴露）

**症状**：日志出现
`IllegalStateException: There is no ProgressIndicator or Job in this thread, the current job is not cancellable.`
栈形：`McpDbExecutor.executeQueryInternal`（`createBlocking`）← `executeQuery` ← 某池线程入口，运行在
`ApplicationImpl$4.run`（`executeOnPooledThread`）。

**机制（243 sources 实证）**：
`DatabaseConnectionManager$Builder.createBlocking` 内部走 `runBlockingCancellable`，而
`com/intellij/openapi/progress/coroutines.kt:138-143` 在
`if (!allowOrphan && ctx[Job] == null && !Cancellation.isInNonCancelableSection())` 时直接
`LOG.error(IllegalStateException(...))`；`context.kt:74-88` 只有当线程存在**全局进度指示器**时才会补 Job。
`executeOnPooledThread` 起的是裸池线程，两者都没有 ⇒ 必命中。（注意是 `LOG.error`，不抛：功能仍跑，但每次一条 SEVERE，且该调用实际不可取消。）

**修法**（仓内既有先例，`ui/PreviewSideQuery.kt:96-108`）：

```kotlin
val pm = ProgressManager.getInstance()
if (pm.progressIndicator != null) block()
else pm.runProcess(Computable { block() }, EmptyProgressIndicator())
```

**两条硬约束**：
1. **必须条件包装**：`runProcess` 会替换当前指示器，无条件包会掩掉外层 Job/指示器的取消语义（MCP 工具跑在协程里带 Job）。
2. **不能只补单个调用点**：本仓 `McpDbExecutor.kt:255` 是全仓唯一 `createBlocking` 点，四个调用方里有三个曾各自出问题（`PreviewSideQuery` 已修、`ExplainPanelChannel.executeStructured` 漏网、MCP 工具链走协程）。
   收口应下沉到 `McpDbExecutor` 内（`internal` 可见性便于不碰真库直测）。

**已被推翻的判断**：`PreviewSideQuery` 原注释写「真机 IDE 的池线程恰好有上下文，测试/纯后台调用没有」——
20261023 用户真机日志里同款异常出现在真机（非 headless），说明这类包装**不是** headless 专用。

**实施终态（20261023 已落，`9809a5b7` 未 push）**：兜底已按上面第 2 条硬约束下沉——`McpDbExecutor.kt`
新增**顶层函数** `withDbBlockingContext`（非 object 成员，与 `drainWarnings` 同款理由：测试加载门面不必触发
object 的 Logger 初始化），包住 `createBlocking` 反射调用；`ExplainPanelChannel` 本身不再需要包装，
`PreviewSideQuery` 的包装保留为无害冗余。护栏 `McpDbExecutorProgressContextTest`（2 例：裸池线程块内
`progressIndicator != null`；已有指示器原样透传不被 Empty 顶掉），反向摘兜底恰 1 红。

**备选（记录，不荐默认用）**：`Cancellation.computeInNonCancelableSection { createBlocking() }`（`Cancellation.java:108-119`）
能合法跳过该断言，但会把整段标成不可取消、内部嵌套的 `checkCanceled` 一并失效，语义面更宽。

关联：[[pitfall-disposer-session-not-in-tree]]（同一次真机日志暴露的同批缺陷）、
[[project-preview-side-query]]（首个修法落点）。
