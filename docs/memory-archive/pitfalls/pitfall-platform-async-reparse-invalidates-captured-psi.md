---
name: pitfall-platform-async-reparse-invalidates-captured-psi
description: 方言映射 setMapping 返回≠重解析落地——预热/装配捕获的 PSI 会被 LanguageSubstitutors 异步重解析作废，表现为「首开必降级、重试就好」；判据与三层修法
metadata:
  node_type: memory
  type: project
  originSessionId: session_7ca70132cbb3e95555151b4bc731ecfb
---

**平台机制**：`SqlDialectMappings.setMapping(file, language)`（本仓经 `execute/DialectPreMapping.ensureMapped` 反射调用，EDT 内执行）返回**只代表写入了映射**；平台随后由 `LanguageSubstitutors` 对受影响文件做**异步**「语言替换重解析」（日志 `Reparsing <file> because of language substitution MySQL->PostgreSQL`）。这个重解析会**作废旧语言的 PSI 实例**。

**踩坑形态（2026-10-20 IU-243 沙盒实证，dev 侧 T-DegradedPreviewUx）**：预热线程在 `setMapping` 返回后立刻 `PsiManager.findFile` 拿到旧语言 PSI 并发布；重解析落地（几十 ms 后）该实例失效，装配时 `PsiDocumentManager.getDocument(psi)` 抛错、被 `runCatching` 吞掉 → 走降级链。用户视角＝**首开必降级、点「重试」就恢复**（重试时映射已是目标方言，触发不了第二次切换）。日志判据：

```
prewarm done in 116ms (file=…)          ← 预热其实成功
Reparsing … because of language substitution MySQL->PostgreSQL
in-memory PSI preview document created  ← 紧接着落降级
```

**不要把这类「先成功日志再降级日志」误读成超时或用户操作问题**；也不要把降级时的功能性表现（参数联动、条件勾选）当成缺陷——本例中联动全程正常。

**三层修法**（合并后定向 5 类 26/0/0/0，反向摘掉装配端重取恰 1 红）：
1. 映射函数返回**目标 language id**（映射失败返 null，别让调用方白等）；
2. 取 PSI 前**有界轮询本文件**的 PSI 语言是否已等于目标（本例 400ms，10ms 间隔；不要等全局 dumb mode——那是整项目的、代价大得多），落地后再取实例；预热里若有第二次映射，同样等落地并重取；
3. 装配端**不复用产物里捕获的 PSI**，按 vFile 重新 `findFile` 作为最后兜底；并把被吞掉的装配异常补一行不含 SQL 的 WARN（此前二级降级路径完全不落日志，真机形态下原因不可见）。

**回归用例怎么写**：headless 里没法真的触发语言切换，用「PSI 与 vFile 失配」等价构造——传一个 `PsiFileFactory.createFileFromText("stale-preview.sql", sqlType, "STALE")` 的 PSI 配真实 vFile：旧实现拿它取文档失败→降级，新实现按 vFile 重取→正常挂项目内临时文件。这条用例反向验证很干净（摘掉重取即红）。

**复验陷阱**：映射一旦已持久为目标方言，重开会「稳态跳过」而切不出原条件——要复现须换一个没打开过预览的工程，或删掉 `<project>/.idea/sql-visualizer/preview` 目录并删 `workspace.xml` 里指向该路径的 `SqlDialectMappings` 条目。

关联：[[project-degraded-preview-ux]]（本仓该链路的完整交付）、[[pitfall-blame-environment-before-proving-path]]（先证明路径被走到）、[[reference-real-ide-debug-entry]]（日志位置）。
