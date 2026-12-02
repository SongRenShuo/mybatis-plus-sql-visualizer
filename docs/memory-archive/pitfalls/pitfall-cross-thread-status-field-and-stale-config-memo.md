---
name: pitfall-cross-thread-status-field-and-stale-config-memo
description: 跨线程共享的「最近失败原因」字段会被并发写方清空（用户看到 unknown
  且蓝字入口消失）；把取决于用户可改配置的判定结果缓存到会话结束会把落点钉在错的一侧——两条都是 2026-11-11 beta.1 验收实测
metadata:
  node_type: memory
  type: project
  originSessionId: sess_a534afd8-5588-4158-ad1d-2a6ff7bd53ca
---

# 两条自家 bug 的形态：共享状态字段被清空 / 环境判定被永久缓存

2026-11-11 用户在**日常 IDEA 2026.3** 验收 `2026.11.12-beta.1` 时看到：预览一直停在「以简化模式打开 · 临时文件解析失败」，点「执行 SQL」只报「创建临时 SQL 文件失败：**unknown**」，两条蓝字修复入口也没出现。都是上一版引入的，与用户环境无关。

## F3：跨线程的「一次性结果」挂在共享字段上，被并发写方清空

失败阶段原因存在 `DataSourceSelector.lastTempFileFailure`（`@Volatile`）：冷路径在**池线程**写，续接链在 **EDT** 读；而预热链（预览一打开就跑）在入口 `lastTempFileFailure = null`。两者并发时 EDT 读到 null ⇒ 文案退化成 `unknown`，**依赖同一次失败记录的两颗蓝字也一起消失**（它们进 `showTempFileError` 前要 `consumeTempFileHint()`）。

修法：原因**在失败现场就地捕获**、随异步回调带回——`createTempPsiFileAsync` 的回调签名改成 `(pair, failureReason)`，`continuePrepareAfterTempFile` 增参 `failureReason` 并优先用它；预热链不再清这两个字段（它是并发写方，清空只会抹掉冷路径的诊断）。

## F4：把「取决于用户可改配置」的判定缓存到会话结束

`execDirCanHostPsi`（目录能否建 PSI）原按目录路径用 `ConcurrentHashMap` 记忆到 IDE 退出，而它的输入是**内容模型 + Registry**（`ide.hide.excluded.files`）。用户在排查过程中勾了 Registry、把 `.idea` 标 Excluded ⇒ 旧结论仍留在「能建」一侧 ⇒ 预览一直写 `.idea`、一直降级，备用目录压根没被用上。

修法：**每次现探**（一次 `findFileByIoFile` + 一次 `PsiDirectory` 查找，调用点在 prewarm / 面板装配，不在键盘热路径）。

## 两条通用判据

1. 跨线程传递的「一次性结果」（失败原因、诊断快照）**必须随调用/回调走**，不要挂在对象字段上等对方来读——尤其当链上还有一个会「顺手清空」的并发写方时。
2. 缓存任何**环境判定**前先问：它的输入会被用户在不重启 IDE 的情况下改吗？会（排除 / 忽略 / Registry / 设置页）就不要缓存，或只缓存极短时间；「内容模型很少变」是想当然。

## F6b→F8（2026-11-11 第三~五轮，同一病根又犯三次）

第 1 条判据说得对，但 F3 的修法只覆盖了「原因串」，成因枚举仍在共享字段里，于是又被打掉三次：
F5 并发失败覆盖、F6b「读一次就清」被**同一次失败的第二次渲染**清掉（一条失败投递两次：
`gate.abort(持有者)` + `consumed.complete(排队意图)`；切源那条 `prepareOwner=null` 只投一次，所以留得住
——用户两次都是靠「切换数据源那条正常、直接执行那条丢」这个对照定位的）、以及动态重载时
object 可能有两份类实例。

**收敛做法**：把成因**编码进失败文案本身**（` [hint=XXX]`，UI 渲染前用 `parseExecHintMessage` 剥掉）。
文案怎么走、元数据就怎么走——跨线程、跨渲染次数、跨类加载器都不丢，也不需要任何读方负责清理。
**判据升级**：跨线程/跨渲染传递的小块元数据，优先「随载体走」（消息、返回值、回调参数），
共享字段只配当兜底；只要还有一处「读后清空」的约定，就一定会被重复渲染或并发写方打掉。

## F9：数据传到了，但有一半消费点从来没读它（2026-11-11 第六轮）

`[hint=IGNORED_BY_VCS]` 已经出现在报文里（说明成因真的传到了 UI 层），面板却仍是裸文本、没有蓝字——
因为 `SqlPreviewPanelExecution.kt` 里 **5 个执行调用点只有 2 个**把 `onError` 接到
`showTempFileError`，主执行路径（`recoverConsole` 分支 / `executePrepared` / 全链 `SqlExecutor.execute`）
与 EXPLAIN 结构化准备链四处直连 `onError = { errorMsg -> resultPanel.showError(errorMsg) }`。
「更多 → 切换数据源」走的是已接线的那两个，所以只有它正常——用户三轮都在用这个对照给我指路。

**教训**：接线类修复（把某条逻辑挂到回调/事件上）必须**枚举该回调的全部调用点**并逐一核对，
不能只改「我复现时走的那一条」；并且要用**源码扫描守**（禁用 `onError = { … resultPanel.showError`）
把「漏接」变成编译期之后的红灯。前五轮的排查都建立在「读方存在」这个错误前提上，白绕三圈。

**How to apply**：看到用户报「同一功能两个入口，只有其中一个有 XX」，先 diff **两个入口各自的回调
接线**，不要先怀疑数据/状态；接线差异能解释的现象（有时有、有时没有、某入口恒无）与竞态极其相似。

**How to apply**：看到用户报「报错信息变成兜底值（unknown/默认文案）+ 相关按钮/入口消失」，先查这条信息是不是经过共享字段中转；看到「改了设置但插件行为不变」，先查有没有把该判定 memo 到会话级。

## F9 之后：功能通了，用户还要「找得对」（2026-11-11 收口）

功能验证通过后用户提的是文案：引导必须指到中文界面上**真实的标签页**「忽略的文件和文件夹」，并给出
「列表里不该有 .idea」这一条可核对的判据（`b0fa9b52b`）。同时两条产品定案被当场否掉：
**落点不自动改写**（`7ab0d5335` 撤回 F6 的自动换落点 + 气泡）、**不引导改 `.gitignore`**
（忽略 `.idea/` 是正常设置，忽略类入口一律指向 File Types 页签）。详见
[[feedback-ui-copy-name-real-tab-and-checkable-criterion]]。

## 状态（2026-11-11）

F3/F4（`aed5f725`）→ F5（`39304e963`）→ F6b（`7ab0d5335`，撤回落点自动改写）→ F7（`3d2428a12`）→
F8（`9d02f1fbf`，成因随文案走）→ F9（`3f137ccbf`，五处执行回调统一接线 + 源码护栏）→
文案（`b0fa9b52b`）。全部已推 master 双仓；真机验收于 F9 后通过（用户：「功能正常了」）。
**发版状态**：`2026.11.12-beta.2` 属**同版重发**（旧 tag `82b065dda` / Gitee 1297061 / GitHub 441318632），
进度见 [[project-release-20261112-beta2-rerelease]]。

**踩过的坑**：真机验收前必须做「装的是哪个包」的字节取证（L35）——第五轮结束后查安装目录才确认
用户验的是 F6b，F7 从未被装上，白耗一轮；此后每给一个包都报 sha256 + 要求用户核对安装目录 jar 时间戳。

附用户口径：**内测清单 `preview.update.json` 先推无妨**——「不会影响到正常用户」；所以这次允许它在发行版尚不存在时就指向新版本号。

相关 [[pitfall-psi-findfile-null-and-missing-exec-gate]]、[[feedback-beta-release-needs-ci-gate]]。
