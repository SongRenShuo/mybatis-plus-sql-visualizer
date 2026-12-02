---
name: reference-dialect-mismatch-execution-gate
description: 「预览方言与已配置数据源不匹配」的实际影响与切源出路（用户追问「会影响使用吗、能切源吗」的标准答法）——只拦执行、红条仅在 runners=0 时出现、不匹配的源仍可选；⚠️20261102 起冲突放行分支有 P0 副作用：准备链死 + 换源入口被隐藏
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_da4753b3-ef7f-4a1f-b5d2-a46a94883c80
---

# 「方言与数据源不匹配」拦截的实际边界

**问「遇到这条红条是不是用不了了、能切源吗」时按此答。**

## 影响面：只拦「执行」这一环

预览（静态渲染）、复制 SQL、EXPLAIN 渲染都**不碰数据库**，不受影响。只有「执行 / 执行计划」被前置拦住。

## 红条触发条件（常被误读成「方言不匹配就拦」）

文案键 `execute.datasource.dialectMismatch`（`MpSqlVisualizerBundle_zh.properties:511`）：
> 没有与该 SQL 方言（{0}）匹配的已配置数据源，预览执行无法进行。当前项目已配置：{1}。请打开 Database 工具窗口，在目标数据源属性的 Dialects 设置中把 SQL 方言与语句对齐；或在对应方言的数据源控制台中执行本条 SQL。

**只在 `runners=0`（平台完全枚举不到任何 Runner）时出现**。判据代码在 `execute/DataSourceSelectorResults.kt:365-380` 的注释里写得很直白。

## 红条也可能是假的（2026-11-02 补）

`runners=0` 有三种成因：未绑定（本节上方机制）、源未连接/未内省、以及 **2026.2 上平台调用被 `Read access is allowed from inside read-action only` 硬抛**（插件反射调 `DatabaseRunners` 时 EDT 无隐式读锁，异常被吞成空列表）。第三种下方言与配置全对，红条纯属误导。**求证顺序：先 grep idea.log 的 `reflection FAILED` 与 `Caused by`，再谈绑定**。详见 [[pitfall-262-edt-readlock-database-runners]]。

## ⚠️ 2026-11-02 修正：方言冲突现在会把执行链整条打死（P0，未修）

上面「只拦执行」的口径对 `runners=0` 那条红条仍成立；但 **`8619a3af` 之后新增的「冲突放行」分支有严重副作用**：
`allowDialectGate` 在放行（返回 true）之前先 `onSubmission(BLOCKED)`，而该回调就是执行意图的 `complete()` →
准备链判定自己「已结束」→ 静默早退，既不挂控制台也不释放单飞门 → 60s 内执行/换源全部排队，15s 报
「数据库控制台准备超时，未提交 SQL。请重新选择数据源后重试」。

对用户的标准答法因此要加一句：**这不是「只拦执行」，是冲突时执行彻底失败且换源无路可走**；
临时办法＝把渲染方言改成与数据源一致（判 MATCH 即恢复）。详见 [[project-dialectgatepass-dead-chain]]。

## 方言不匹配 ≠ 不可选

`O-136 T-PreviewExecDsDialect` 之后，`ExecDialectRouting.expandGroupRunners` 会把平台返回的 "All" 组 Runner（`getSubRunners` 携带全部数据源）**展开**，于是**方言不匹配的数据源在弹窗内直接可见可选**——这是刻意设计（让用户强选、按实际方言试）。

## 切源走走平台原生（W12 定案）

插件自建换源控件已退役；换源走 Database 工具窗口的 `Data Sources` 菜单 / 预览工具栏的原生入口。

## 「切换数据源点了就报错」是已修的旧问题

`W8-hotfix`（2026-10-24）：首版按**三参**反射调 `getSwitchDataSourceRunners`，真实签名是**四参** `(PsiFile, String, DatabaseSession, Consumer)`（多一个当前会话）→ `NoSuchMethodException` 被 `runCatching` 吞成空列表 → `runners=0` → 就是那条红条。现按真实签名调用，且 `currentSession == null`（预览尚未建会话，切换入口的常态）时**直接走 attach 版**——这正是切换入口一直正常工作的形态。

## 排查这类报障的第一步：先确认沙盒/环境有没有对应方言的数据源

20261101 复验实例：新沙盒 `build/MPSV-Ui001Recheck/.../config/options/` 下**只有 `updates.xml`、没有 `dataSources.xml`** ⇒ 平台枚举不到 MySQL Runner 属**预期行为**，不是产品缺陷。对照：上一轮沙盒里 `mp_demo`（11 表）/ `mpj_demo`（7 表）都是 MySQL，那轮红条是另一码事（VFS 不刷新导致夹具注入失败）。

## 待改的体验点（尚未实施）

红条的主路径让用户去改**数据源的 Dialects 标注**（等于改标注、不是换源），对普通用户反直觉；改错更糟——把 PG 源标成 MySQL 后，会拿 PG 引擎跑 MySQL 语法，报错比现状更难懂。**建议主次调换**：先引导「切换到对应方言的数据源」，把「改 Dialects 标注」降为备选并加风险提示。

相关：[[project-dialect-gate-release-on-conflict]]（方言冲突不阻断执行的定案）、[[project-dialect-gate-exit]]（阻断态两个出口的来源）、[[project-dialect-gate-ux]]（红条加出口链接）。
