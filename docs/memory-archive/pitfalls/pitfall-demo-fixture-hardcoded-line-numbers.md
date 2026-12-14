---
name: pitfall-demo-fixture-hardcoded-line-numbers
description: 测试写死外部 demo 文件行号，任何一次 demo 编辑都会让断言漂到注释行上——看着像插件缺陷，实际是夹具脆性；修法＝断言语义（所有声明行）而非物理行号
metadata:
  node_type: memory
  type: project
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

# 写死 demo 文件行号的测试必然漂

**实例**：`DemoMpChainAnchorCensusTest.testRealUserServiceImpl_行标记普查与链锚点行`（2026-11-29 定位，D279 处理）。

测试断言（`DemoMpChainAnchorCensusTest.kt:83-87`）：

```kotlin
// 判据 1：wrapper 变量声明行（demo 36/49/104）必须有链锚点
assertTrue(..., chainLines.containsAll(listOf(36, 49, 104)))
```

而 demo 文件 `mybatis-plus-sql-visualizer-demo/.../service/impl/UserServiceImpl.java` 的现状：

| 行号 | 内容 |
|---|---|
| 36 | `LambdaQueryWrapper<User> queryWrapper = new LambdaQueryWrapper<>();` ← 真声明 |
| **49** | `     * 运行时仅非 null 字段生效。</p>` ← **注释** |
| **104** | `     * ... exists / notExists 子查询` ← **注释** |

真实声明行是 `36, 53, 65, 79, 94, 108, 120, 134, 147, 186, 200, 211`。demo 加过 D255 setEntity 用例段和 KDoc，把后续行整体下推，`49`/`104` 双双落到注释上。

**判据：CI 的 `chainLines` 里 53/65/79/94/108 全在 → 插件一直在正常工作，是夹具脆了。** 看到「断言失败但实际读数里目标明显都在」就怀疑是期望值写死的外部坐标漂移，不是功能缺陷。

**修法**（D279 方案 1）：改为从 PSI 收集所有 `PsiLocalVariable` 且 initializer 含 `Wrapper` 的声明行，断言 `chainLines.containsAll(declLines)`。断言强度高于原版（全部声明行 vs 写死 3 个），且 demo 再加注释也不红。

**反向验证要两组**：①改后在当前 demo 全绿；②把 demo 复制一份、文件头插 5 行空行 → 改后仍绿、改前必须红。第二组才是「不依赖物理行号」的硬证据。

**反例**：改 demo 文件把行号移回去——只是把下一次漂移推后，且会污染 demo 仓。

同类：[[pitfall-doc-sample-path-is-test-contract]]（docs 示例文件路径被测试按字面读，搬家必断）。
