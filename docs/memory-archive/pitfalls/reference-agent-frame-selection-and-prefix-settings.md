---
name: reference-agent-frame-selection-and-prefix-settings
description: 增强捕获的调用栈选主三层机制（L2 硬编码跳过名单 / L1 codeSource 目录 vs JAR 来源过滤 /
  安全网取首个非框架帧，选主=最深非框架帧）与两个用户前缀设置的准确语义——skip=建池阶段跳过、biz=JAR 业务帧反向名单只影响选主；附「框架在源码
  / 框架在 JAR / 业务在 fat jar」三档该不该配的结论
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_de290dc9-8fa9-4fa9-8119-0ababf9ec7f7
---

2026-11-25 读 agent `StackLocator` + IDE `CallerSourceLocator` + `SourceFramePrefixesValidator` 实证。

## 三层选主（agent 侧，随 SQL 事件携栈）
1. **L2 硬编码 `FRAME_SKIP_PREFIXES`**：java/javax/jdk/sun、平台 `com.intellij.`/`org.jetbrains.`、agent 自身、驱动族（mysql/postgresql/dm/jdbc 各家）、连接池、`org.apache.ibatis.`、`com.baomidou.`、`com.github.yulichang.`（MPJ 全家桶）、`org.springframework.`、`com.alibaba.`/`org.apache.` 等；**刻意不收 `cn.hutool.`** 这类可能被业务直接调用的工具库。
2. **L1 来源过滤（`ProtectionDomain.codeSource`）**：业务类来自**源码目录**（target/classes、build/classes）→ 业务帧；第三方依赖恒来自 **JAR** → 排除。判据与类名无关，根治「前缀黑名单打地鼠」。
3. **安全网**：L1 后无候选（fat jar 运行、业务类也在 jar 里）→ 回退首个带调试信息的非框架帧，禁止「过滤到空」丢能力。

选主 = **最深非框架帧**（离 SQL 最近的那个业务帧）。`$$EnhancerBySpringCGLIB$$` / `$$FastClassBySpringCGLIB$$` 等生成类帧 SourceFile=`<generated>`、行号恒 -1，一律让位给池中更深的真实源文件帧，仅真无主时才采用并标 `[<generated>]`。

## 两个设置（只影响 agent；IDE 侧 `CallerSourceLocator.isFrameworkFrame` 仍用同一份硬编码名单，不读用户扩展）
- **源码捕获帧过滤前缀（skip / `sourceFrameSkipPrefixes`）**：CONFIG 热下发 `skipPrefixes`，在**建栈池阶段**跳过，等价于追加进 L2。
- **JAR 业务帧包名前缀（biz / `sourceFrameBizJarPrefixes`）**：CONFIG 下发 `bizJarPrefixes`，**只影响 L1 选主**——把「来自 JAR 但属于业务代码」的前缀标成业务帧。
- 约束：同一前缀两栏都登记时 **skip 优先**（biz 静默失效），`SourceFramePrefixesValidator` 会报冲突；一键修复保留 skip、删 biz。

## 该不该配（自研 XxxService / Repository 封装层模式，2026-11-25 定论）
栈形：Controller → 业务 Service → RepositoryImpl → 自研 `FrameworkServiceImpl.selectJoinList`（转发 `getBaseMapper()`）→ MPJ（已跳过）→ MyBatis（已跳过）→ JDBC。

| 自研框架层在哪 | skip | biz |
|---|---|---|
| **源码里**（同工程模块，custom-wrapper-demo 即此档） | **建议加**框架层包前缀（如 `cn.song.customwrapperdemo.customwrapper.`）——不加也能跳，但落点是转发方法 `FrameworkServiceImpl.selectJoinList`；加了直达业务调用行 | 不需要 |
| **内部 JAR**（framework-starter 常见） | 不需要（L1 自动把 JAR 帧排除，落点天然在源码业务行） | **不要配**——误配会把选主优先指向 JAR，无源码时落不到行 |
| 业务代码打 **fat jar** 部署 | 不需要 | **加业务包前缀**，否则 L1 无候选、只能走安全网 |

## 注意
- 这条链路只影响**运行时日志条目的源码跳转**；静态预览（不跑应用也出 SQL）与它无关，别混谈。
- 复现装置要能验证选主：业务类必须落在源码目录（模块 `target/classes`），且栈上要保留「框架转发帧」才能对比加/不加 skip 的差别。

相关：[[pitfall-wrapper-type-recognition-simple-name-whitelist]]、[[pitfall-sql-log-form-recognition-gaps]]。D256 复现装置档（custom-wrapper-demo 三档对照实际就跑在它上面）已归档 `docs/memory-archive/bug-fixes/project-service-join-wrapper-preview-d256-20261123.md`。