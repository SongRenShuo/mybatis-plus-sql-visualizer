---
name: project-nestgate-semantic-adjudication
description: 20261030 嵌套语义裁决——NestGate 在 insight 线默认关；⚠️20261031 订正：那两笔是「master 并入分支」的反向同步，分支→master 合流未发生（第二十三轮亲测证伪「已合并」误读）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_d973f820-85cf-46fc-ac1d-060174f89e13
---

2026-10-30 将 master(5aec84d8) 并入 t-sql-insight（合并 614165b4＋修复 0044d965，门禁 8797/0/0/9）与 t-magpie-gems（合并 3412572d＋预算提额 146e3b3c，门禁 8605/0/0/9）。

**⚠️2026-10-31 订正（第二十三轮亲测）**：上述两笔是**「master 并入分支」的反向同步，不是分支并回 master**——提交主题原文「合并：master(5aec84d8) 并入 t-sql-insight/t-magpie-gems」可证；master 树内无 `UpdateBackupStore.kt`、`log/insight/` 包整包不在；`master..t-magpie-gems`＝33、`master..t-sql-insight`＝214。**分支→master 合流未发生**，收尾安排见 [[project-panorama-round23]]（其计划 S1-3/S1-4）。本记忆此前被索引行误 summarize 为「两分支并 master 完成」，勿再引用该口径。

**未闭环决策**：agent 织入通道嵌套语义两线对撞——master T-CaptureCatchAll 券07 NestGate「嵌套只报最内层」（防 Hikari/MyBatis 包装层双报，随 beta.1 发行）vs 洞察线 ExecutionScope「异对象嵌套＝两次独立执行各带身份」（No text/time dedup，10-17 质量协议）。同形态运行时不可调和。裁决＝洞察优先：NestGate 保留接线与守卫测试（NestGateTest @Before 反射显式开闸）但**默认翻转为关**，生产可 `-Dsqlvis.agent.nestGate=true` 恢复；裁决全文在 NestGate.java KDoc。**分支→dev/master 合流时必须显式重拍此默认值**（曾向用户提问未获答，按推荐项执行）。

**身份契约**（合并暴露的深红，已修）：`PreviewResult.withResolvedDialect` 无证据纯 UNAVAILABLE 返回原实例（不 copy）——预览投递失效机制按 `panel.current` 身份判新旧；带任何证据（SQL_SYNTAX 歧义由 `syntaxAmbiguous` 判混写补证据/CONFLICT 候选 UUID）照常 copy。方言披露决策挂面板变量 `currentDialectDecision`（meta 重建处兜底 resolve），生产链无任何直接读 `current.dialectDecision` 的站点。

相关：[[project-pending-plans]]、[[pitfall-merge-take-one-side-loses-half]]
