---
name: pitfall-source-scan-guard-needs-literal
description: 源码扫描守卫按「数组里的字符串字面量」提取契约，把字面量提成常量会让守卫提取不到而变红（LocatorSkipPrefixSyncTest 实测 2 红）；改这类表前先看守卫的提取法
metadata:
  node_type: memory
  type: project
  originSessionId: session_1448dcd9ca7b9c897bf03aa23144cbd0
---

# 被守卫扫描的常量表里，字面量就是契约的一部分

2026-10-29 T-StackBizFrame 实施时，把 agent `StackLocator.FRAME_SKIP_PREFIXES` 里的自身包项
`"cn.song.mybatisplus.sqlvis."` 提成常量 `SELF_PACKAGE_PREFIX`（意图：与 `isBusinessFrame` 共用一份，
避免两处字面量漂移）。全量门禁立刻红 2 例：

```
LocatorSkipPrefixSyncTest > R1补齐锚点_驱动族连接池AOP与数据层插件族两侧都在 FAILED
  R1 后 IDE 侧应只比 agent 侧多自身包一项 expected:<1> but was:<2>
```

## 机制

该守卫用 `java.indexOf("FRAME_SKIP_PREFIXES = {")` 定位数组、再对数组体做 `STRING_LITERAL.findAll(...)`
提取前缀集合（另有 `isFrameworkFrame` 方法体里的 `contains("…")` 走另一条提取）。**换成常量后数组体里
不再有那个字面量**，agent 侧集合少一项 ⇒ 与 IDE 侧差集从 1 变 2。

注意它的失败方向是**变红**（不是空绿），所以不会静默丢覆盖；但它把「不许重构这个字面量」写进了契约。

## 做法

1. 改「被源码扫描守卫盯着的常量表/白名单」前，先 grep 守卫里的 `indexOf("<ARRAY_NAME> = {")`、
   `STRING_LITERAL`、`functionBody(` 这类提取法，确认提取面吃的是什么形态。
2. 要共用同值时，**在数组里保留字面量**、在别处用字面量或另写常量，并在两处注释里互相指名
   （本轮最终写法：`isBusinessFrame` 用字面量 + 注释「与数组里本 agent 项同值，那里刻意保持字面量，
   换成常量会让守卫提取不到」）。
3. 不要为了让守卫通过去改守卫的提取逻辑——那等于把「跨侧同集」的锚点搬走；除非确实要把契约改成
   「按常量解析」，那需要另造判别样本。

相关：[[project-stack-digest-biz-frame]]、[[pitfall-guard-expectation-drift-latent-red]]
（同族：守卫与生产代码形态强耦合，改形态就会红）、[[pitfall-guard-covers-audited-targets]]。
