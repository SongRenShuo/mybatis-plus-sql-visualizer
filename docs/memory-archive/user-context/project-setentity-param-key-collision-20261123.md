---
name: project-setentity-param-key-collision-20261123
description: setEntity 逐列共享占位符键「?」致改一个参数右侧全变、清除不即时——D255 已在 master 实施并推双仓（20261123），待真机验收
metadata:
  node_type: memory
  type: project
  originSessionId: sess_8956d049-944b-4d7d-8af5-df06c50076f1
---

2026-11-23 用户报障 → 计划 D255 → 同日在 master 实施完毕并推双仓（Gitee/GitHub tip 均 `d92b22f81`，GitHub API 回读一致）。计划册：`docs/开发计划/20261123-1230-T-SetEntityParamKeyCollision-setEntity条件参数键共享致改一全变-开发计划.md`。

**症状**：`LambdaQueryWrapper.setEntity(query)` 场景左栏改任意一个参数 → 右栏 15 个 `?` 全部变成该值；点「清除」不即时，关掉重开预览才正常；初次打开 15 个输入框显示同一个值（历史召回把 `"?"` 一个键的值写进全部框）。

**根因（两条同源）**：
- `QueryWrapperParser.parseSetEntity` 给每列生成 `SqlValue.Placeholder("?")` ⇒ 15 条条件共享 `paramValues["?"]`；`backfillParamsBySource` 按位置遍历 `?`、按 source 名取值 ⇒ 同一个输入被「正确地」复用 15 次。
- `syncParamFieldText` 用 `firstOrNull` 只写第一个同 source 字段 ⇒ 清除/历史召回/参数导入后可见态与 `paramValues` 分叉；重开时字段按已清空状态重建，于是「第二次打开才正常」。

**落地（master，已推双仓）**：
- `33661f779` M1+M2+测试：新增 `converter/ParamSourceNaming`（前缀=实参标识符/点链，表达式文本回退 `entity`；同一链多次 setEntity 加 `#2` 序号）；`parseSetEntity(call)` 逐列 `query.<column>`，`parse()` 重置 `setEntitySeq`；`syncParamFieldText` 改遍历全部同 source 字段。
- `f9aa1b375` M3 同类面：`EasyQueryConverter.updatePreview`（updatable(entity) 全列 SET + 主键 WHERE）与 `UpdateJoinConverter` 的 setUpdateEntity/setUpdateEntityAndNull 同改唯一键。
- `d92b22f81` 回填：计划 §八/§九、CHANGELOG [Unreleased]、LESSONS L98、架构文档 02 §2.4。

**读数**：新增定向 15 例（ParamSourceNaming 6 + ParserSetEntity 5 + Panel 4）全绿；同类面回归 42 例（UpdateJoin 11 / EasyQuery 13 / ParserSelect 18）全绿；反向摘 M1 → 9 tests / 6 failed，摘 M2 → 4 tests / 1 failed（仅多框同步用例），均还原后全绿。

**测试装置要点**：面板级用例走 `BasePlatformTestCase` + 手工构造 `PreviewResult`（`SqlPreviewModel.conditionViews` 由 `Condition.toggle` 直接构造——`toConditionViews()` 是 `SqlPreviewService` 成员、测试不可达）+ `SqlPreviewPanel(project)` + `Disposer.register(testRootDisposable, …)`；单测模式下 `scheduleRender` 同步执行，setText 后即可读 `lastRenderedSqlForTest()`。跑 gradle test 偶发 `NoSuchFileException: .../in-progress-results-generic.bin`，重跑即绿（共享 build/ 目录竞争，非用例问题）。

**demo 复现用例（2026-11-23）**：用户令在 demo 仓备可复现用例并提交。落点 `mybatis-plus-demo`：`UserService`/`UserServiceImpl` 新增 `listBySetEntity(User query)`（用户明确要求改掉 `listByLambdaQuery2` 这个带 2 的名字）+ `UserController` 新增 `GET /user/setEntity`；`User` 实体正好 15 列（id/password/age/email/role_id/dept_id/status/username/create_time/update_time/deleted/version），与报障截图一致。demo 仓提交 `d79b7da`（3 文件 35 行，**未 push**）；编译验证用 `mvnd -f mybatis-plus-demo/pom.xml -o -q compile`（本机 Maven 是 `D:\HuanJing\Maven\maven-mvnd-1.0.3`，无裸 `mvn` 在 PATH）。

**推送后 CI**：`d92b22f81` 的 `推送测试` run 45115283974 只有 `test (3)` 红，原因是 `ibatis-sqlmap:2.3.4.726` 在 CI 出口被 Maven Central 403（依赖解析瞬态，非本次改动）；本地同分片 937 例全绿、rerun-failed-jobs 后整 run 转 success。判据见 [[pitfall-ci-maven-403-transient-dependency]]。

**待做**：用户真机验收（计划 §七 6 步，重点「只填 id 时右栏仅 id 变」与「清除不关窗口立即全空」），可用 demo 的 `UserServiceImpl#listBySetEntity` 或 `/user/setEntity` 打开预览。通用规矩见 [[pitfall-shared-placeholder-source-key-collision]]。
