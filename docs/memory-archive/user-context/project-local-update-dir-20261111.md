---
name: project-local-update-dir-20261111
description: T-LocalUpdateDir 本地安装包目录全链收官——主实现 bf258ec02、打开修复 202c5dfcb、写穿持久化
  T-LocalDirPersist 已合 master 1659c7091 并推双仓（CI 43550846713 全绿）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_322d2772-c638-4faa-8a34-39507879169e
---

T-LocalUpdateDir「关于页本地安装包目录」终态（2026-11-14）：

- **主实现已合 master 并推双仓**：分支 t-local-update-dir（f0c7c30d5 实现 + 744e4b8ea 收口）先并 master 解两处共享文档冲突（CHANGELOG/索引按两侧全留），合并态定向 274/0/0/0，master `--no-ff` 合入 `bf258ec02` 推双仓；工作树与分支已清理。
- **真机反馈①「点打开没反应」已修并推**（`202c5dfcb`）：根因＝`BrowserUtil.open(file URI)` 对目录在 Windows 静默无效（见 [[pitfall-browserutil-open-dir-silent-noop]]），改 `ShowFilePathAction.openFile(File)`；顺带撤 BrowserUtil 守卫豁免（回 5 处基线）、浏览后立即校验、去掉 isDisplayable 丢弃渲染。定向 265/0/0/0、反向恰 1 红、testFast 4898/0/0/7（在独立工作树收口——主 checkout 被并行车道占用）；CHANGELOG `5a5eba644`。
- **真机反馈②「路径不持久化」已修复并合流**（T-LocalDirPersist）：判定＝读写链完好（绑定测试已钉 apply→state），缺口在保存时机——`localUpdateDir` 全仓唯一赋值点在 `apply()`，而「选目录→检测→安装」主流程无任何保存点 ⇒ 重启即空。修法照语言下拉写穿先例：`validateLocalDirAsync` 在 BGT 决议写穿值（Ok→归一路径、Disabled→空串＝显式关闭、错误态不写），EDT `loadState(state.copy())` 换引用落盘 + 回写归一值使 isModified 归零、同值幂等；`openLocalDir` 不写配置。提交 `59a9d1baa`（实现+4 测试例含 XmlSerializer 真实序列化往返+计划 §实施记录回填），master `--no-ff` 合入 `1659c7091` 推双仓，**CI run 43550846713 全绿**（fast×2+test×5+nightly-nudge）。用户验收 A1（选目录不点确定→重启保留）待做。
- **CI 盯梢配方**：gh CLI 未登录时 `GH_TOKEN=$(python -c "…读 .local/github-token.json 的 github_personal_access_token")` + `gh run watch <runId> --exit-status --interval 60` 后台守望到完成，EXIT=0 即 success。
- 经验：推送 master 时会把当时 master 上别的车道已提交的笔数一并推上去（本轮带上 T-MbgPreviewParityAndOpenPerf 三笔）——推送前 `git log master -3` 看一眼并如实告知用户。
