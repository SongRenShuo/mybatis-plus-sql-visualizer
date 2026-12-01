---
name: project-emit-residual-round2-20261130
description: 2026-11-30 残留缺口两批批次全部收口（D295~D307 已进 master 并推双仓）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

两批「残留缺口」任务在 2026-11-30 全部收口并进 master：**D295~D302（闸门/留痕/尾缀/Str 族/selectFilter）
+ D303（`selectAll` 真实 PSI）+ D304（`select(Class,Predicate)` 真实 PSI）+ D305（写语句 limit）+
D306（Querydsl BooleanBuilder 初值 + select 投影）+ D307（覆盖矩阵口径）**，集成分支
`t-emit-residual-integrate` 已合 master 并推双仓（Gitee + GitHub）。

**合并态的三条硬结论**（都进了 `docs/LESSONS.md`，这里只留索引）：

1. **L124**：解冲突用 `git checkout --ours` 前必须确认当前 merge 已 `git commit`——`ours` 取的是 HEAD 那侧，
   在 D295 的 merge 还没提交时对三个 converter 用 `--ours`，把 D295 的整套接线冲掉且**编译照样通过**。
2. **L125**：拒绝类闸门必须同时枚举「应放行的合法形态」。D295 的零条件闸门最终收窄为
   **只对 SELECT 生效 + 只认条件族留痕**（结构族判定表 `UnknownMethodsWarning.STRUCTURAL_TRACE_METHODS`，
   按「方法名 + `(`」精确匹配），Wrapper 路径的 REFUSE_CONDITIONLESS 用同一判据。
3. 真实 PSI 与手工夹具的差别是这批缺陷的主因 → [[pitfall-manual-wrapperarg-fixture-bypasses-argresolver]]。

**两条被实测推翻的计划前提**（后续立计划时别再当事实）：
- MPJ `selectAll(Class, String)` 的字符串是**表别名**不是列名前缀（错源就是拼成 `t.aid`）。
- Querydsl `select(...)` 全失败时**不会**回退全列——投影路径同时是实体表名的唯一来源，全失败则
  `convert` 返回 null（认不出实体），连预览都没有。
- EasyQuery `updatable(...).limit(n)` **不存在**（3.2.16 `sql-core` 源码包里 `Updatable` 族无 limit）。

**D308 已落地**（`02cdd05ed`）：openGauss 族的 `DELETE`/`UPDATE ... LIMIT` 从「语义未验证、保守判无」
翻成支持——**关键手法是临时表**：`CREATE TEMPORARY TABLE` 只要 TEMP 权限、不需要 `public` 的 CREATE，
3 行表跑 `LIMIT 1` 数剩余/命中行就能拿到语义读数（openGauss 5.0.0 / GaussDB Kernel 503.1.0 /
PanWeiDB A、B / Vastbase A、B 全部「改 1 行 / 删 1 行」）。**「可写实例」的判据是 TEMP 权限，不是建表权**，
这条推翻了 2026-10-29 那轮「非超管 ⇒ 语义不可验证」的结论。
HighGo 6.0.1 与 KingBase V8 同形探针报 `syntax error at or near "LIMIT"`（保持判无），
证明「PG 派生 ⇒ 一律拒绝」不能反推整个 openGauss 族。
Vastbase 那两台是**引擎真的坏了**（A 模式端口可连但 SQL 30s 无响应、连本地 socket 也挂；
B 模式容器 Up 但引擎进程根本不存在），`docker restart` 只是临时处置、根因未查，
2026-11-30 已按用户要求「派子智能体去修」——入口与故障形态记在
[[reference-vastbase-container-access-and-failure-signatures]]。GoldenDB 仍无实例。