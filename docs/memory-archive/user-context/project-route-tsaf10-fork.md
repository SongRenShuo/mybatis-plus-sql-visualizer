---
name: project-route-tsaf10-fork
description: route 的 T-SAF-10 转义分叉已于 2026-11-18 修好（cherry-pick 8a67887ae + 反向旧断言），gate 绿；route 仍未合 master
metadata:
  node_type: memory
  type: project
  originSessionId: sess_77c4d0ef-5171-4662-a185-3b0b523b7768
---

`t-branch-merge-route` 与 `t-security-audit-fixes` 在 T-SAF-10（预览 meta 行调用栈摘要转义）上的分叉——**2026-11-18 已修复并推双仓，route 仍未合 master**（用户要求先做方言验证与增强捕获验证；方言与增强捕获两面已取证完毕，gate #131 全绿，是否合流仍等用户点头）。

route 的分支包含关系（patch-id 口径）与合入 master 的 8 文件冲突图见 [[project-route-branch-inventory-20261118]]。

## 分叉三态（原始判据，仍然有用）

`src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewPanelText.kt` 的 `buildStackDigestInlineLine` 返回语句：

- **master**：`summary` 不转义——T-SAF 加固未合入，`<html>` 包装态存在注入面，但不显示 `&lt;`。
- **t-security-audit-fixes**：`summary`，转义挪到真正的 `<html>` 包装边界（`applyMetaTruncation` / `fullDisplayText` 对 `metaLineDigest` 段转义，`8a67887ae`）——注入封住 + 纯文本态正常。
- **t-branch-merge-route**（修前）：`HtmlEscape.escape(summary)` 在组装点——注入封住，但纯文本态用户看到字面 `&lt;-`；侧上 `45d5a9aa6` 把 5 例断言改成迁就实现。

## 已实施的修复（全部在 t-branch-merge-route）

| 提交 | 内容 |
|---|---|
| `336ce769c` | 立项 `docs/开发计划/20261118-1038-T-RouteTsaf10Align-…-开发计划.md` |
| `486a79cb6` | `git cherry-pick 8a67887ae`，**零冲突**（该提交对测试文件是纯新增、对两个源文件是替换） |
| `cf54f304f` | 取 security 侧测试文件（`git diff t-security-audit-fixes -- <文件>` 为空），反向掉 5 例旧断言 |
| `5c63719cc` | 计划 §5 实施记录回填 |
| `6ccae8337` | 合入 GitHub 侧同一补丁的英文信息提交 `ef39cef4c`（`patch-id` 与本地 `c8e613cab` 逐字相同 ⇒ 走合并，不强推） |

读数：定向 6 类 **113 例 0 红**；反向验证摘掉 `applyMetaTruncation`/`fullDisplayText` 两处边界转义 → 同批 19 例**恰 1 红**（新增 `testHTML包装态_恶意栈帧不进活markup且箭头转义后语义不变`），还原后转绿；CI gate `#113`/`#130` 全 job success。

## 两条复用教训

- **平台类测试不在 `testFast` 快桶**：首轮 `testFast --tests` 只匹配到 `StackDigestFramesTest`（22 例），其余 5 类必须用 `test --tests` 才覆盖。
- **反向探针要按守卫的判定粒度造**：本仓方言/厂商守卫是**前缀级**的，只把类名改成假名而保留 `com.xugu.` 前缀仍判绿；必须整族摘掉才变红。

相关 [[project-capture-coverage-25-20261118]]、[[project-pending-plans]]。
