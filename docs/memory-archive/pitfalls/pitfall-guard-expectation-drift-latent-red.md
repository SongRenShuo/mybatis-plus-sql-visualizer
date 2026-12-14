---
name: pitfall-guard-expectation-drift-latent-red
description: 源码形态守卫的期望计数没跟生产代码新增调用点同步 → 红灯只潜伏在
  master（没人跑全量），别的分支合并后一跑全量才暴露；判据是「master 树生产代码与守卫期望是否自相矛盾」
metadata:
  node_type: memory
  type: project
  originSessionId: session_a2b64b6e6c92c2e8a23759f30ff3309b
---

# 源码形态守卫的期望值漂移 ⇒ master 侧潜伏红灯

本仓大量守卫是「扫源码文本、断言某形态出现 N 次」（如 `PrepareSingleFlightGateTest` 断言
`embedConsole(consoleComponent, embedMode = ConsoleEmbedMode.PREVIEW)` 出现 1 次）。这类守卫的
**期望值是一份手抄的形态清单**：生产代码新增一个同形调用点，守卫就变红——但如果那个提交没跑全量
（或只跑了定向），红灯就潜伏在 master 上，直到别的分支合并后一跑全量才冒出来。

## 20261024 实例（`t-sql-insight` 回流前置合并）

- 现象：在 `70a71469` 跑全量得 **8670/1/0/15**，唯一红＝
  `PrepareSingleFlightGateTest.接线_全链执行embed调用点全部显式EXECUTE`，
  断言 `embedConsole(consoleComponent, embedMode = ConsoleEmbedMode.PREVIEW)` 出现 1 次、实测 2 次
  （`expected:<1> but was:<2>`）。
- 归因（**先证伪「是合并弄坏的」**）：`git grep -c` 三个树对照——master 生产代码 **2 处**、
  `f6a769c3` **1 处**、`70a71469` **2 处**；而 master 侧守卫期望**仍是 1**。⇒ 生产与守卫在 master 上
  已经自相矛盾，是 master `54f7d784`（T-ExplainSwitchNative W5~W7）新增 `switchDataSourceViaNativeChooser`
  时又嵌入一次 PREVIEW 控制台却漏改期望值。本分支只是把潜伏红灯带了出来。
- 处置：期望值 1→2 + 注释说明第二处来源；其余两条断言（EXECUTE 5 处、fullConsole 2 处）在 master 与
  合并树都成立，未动。修后 26/0/0/0。

## 20261104 实例三：锚点**字符串**漂移（不是计数，是 `indexOf` 直接 -1）

`ExplainAskPasswordChannelGuardTest.渲染方言缺失时不得判成未知阻断执行` 用
`code.indexOf("renderedDialectName = result?.effectiveDialect?.name")` 定位，断言其后 260 字符内含
`?: MySqlDialect.name` 回落。UI-004 把生产代码改成
`renderedDialectName = DialectGateRenderDialect.resolve(effectiveDialectName = …, …) ?: compatibilityFallbackName ?: MySqlDialect.name`
——**回落链完好、W10 定案未破**，但锚点串已不存在 ⇒ `idx = -1` ⇒ 恒红。

- **判据**：`indexOf` 型守卫红，先 grep 生产侧该形态是否还在；不在就说明是**锚点漂移**，不是语义被破坏。
- **修法**：锚点换成新形态（`renderedDialectName = DialectGateRenderDialect.resolve(`），并**把断言窗口扩到能覆盖整条回落链**（260→700 字符，因为参数列表变长把 `?: MySqlDialect.name` 推出窗口）。
- **注意两侧同病**：dev 与 master 各有该守卫副本，UI-004 只在一侧改时另一侧会潜伏红——改一处后必须 `grep` 另一仓确认。
- 与实例一/二的区别：那两处是「期望计数/粒度」漂移，这里是「定位锚点」漂移；共同点是**守卫表达的是旧实现形态**。

## 判据与做法

1. **遇到形态计数类守卫变红，第一步不是改代码，是拿 `git grep -c <needle>` 对照「master 树生产代码」
   与「master 树守卫期望」**——两者自相矛盾即为 master 潜伏红灯，与本分支无关，按生产实际形态修正期望值。
2. 修正时**只动矛盾的那一条断言**，并在注释里写清「第 N 处来自哪个函数/哪笔提交」——否则下一个人
   看到 2 会以为是随手放宽。
3. 新增同形调用点时，同一个提交里就要改守卫期望值；改不动就说明该守卫该改成「白名单式」而不是裸计数。
4. 与 [[pitfall-fake-green-test-assertions]] ㊵（反向探针留注释导致假绿）是同一族的两面：那边是
   「该红不红」，这边是「该红的没人在跑」。

## 20261028 实例二（粒度太粗型，与期望计数无关）：`setMapping` 守卫误伤另一个类

`BannedApiSourceScanTest.方言setMapping反射只允许DialectPreMapping单入口` 用**裸子串** `"setMapping"`
判（本意：`SqlDialectMappings.setMapping` 只能在 `DialectPreMapping` 里反射调用，因为平台要求 EDT）。
master `aa9bb1ac`（T-ConsoleBind）新增 `execute/ExecFileBinding.kt`，反射的是
`com.intellij.database.dataSource.DataSourcePerFileMappingsImpl#setMapping`——**同名不同类**，于是守卫红。

- 归因证据（先证伪「是我改坏的」）：`git show aa9bb1ac:<file> | grep -c '"setMapping"'` = 1；
  该守卫文件最后一次改动（`d39a8e57`）早于 `aa9bb1ac` ⇒ **master 上本就是红的**，我这轮 `master → dev`
  合并只是把它带了出来（`git merge` 后第一次跑含该类的定向/全量才看见）。
- 两条候选修法：①守卫收窄到「同一站点同时引用 `SqlDialectMappings`」（推荐，语义正确）；
  ②给该处具名豁免并注明目标类不同。归属交给引入方任务，别在自己的收口轮里顺手改别人的守卫。
- 判据补充：**合并后第一件事是把守卫类跑一遍**（`--tests "*convention*"`），把「他带来的红」与
  「我这轮的红」分开；证据口径＝`git log -1 -- <files> + git show <他提交>:<file>`，不是读提交信息。

## 20261130 实例四：把**缺陷**钉成期望（不是漂移，是契约本身错）

`MpjJoinExtConverterTest:434` 注释明写「普通形态别名 = 类名首字母小写（addressDO）」，
`MpjJoinOnAliasConverterTest` 七处断言同样钉 `addressDO`——而 MPJ 真实生成的是 `t1`
（见 [[reference-mp-last-overwrite-and-count-sql-semantics]] §7）。这类守卫不但不报红，
还**主动保护了错误行为**：改对反而要翻一批测试。

- 判据：修某处逻辑时要翻一堆期望，先问「这些期望是照真实上游行为写的，还是照本仓实现写的」。
- 与实例一~三的区别：那三处是期望值/锚点没跟上生产变化，这里是**期望本身就是缺陷**。
- 处置：翻测试 + 在 KDoc 里写清上游依据（源码文件:行），并把「禁止拿单测绿当真实 SQL 证据」
  写进实施前提。

相关：[[project-sql-insight-campaign]]、[[pitfall-fake-green-test-assertions]]、
[[pitfall-guard-invariants-must-be-contrastive]]、[[pitfall-parallel-session-batch-staging]]、
[[project-preview-warn-action-parity-20261130]]。
