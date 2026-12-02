---
name: pitfall-shared-ui-container-component-guards
description: 往 focusTabBar 这类共享容器加常驻组件会撞「组件数=前缀+N项+尾项」型守卫——本地只跑自己新写的测试类永远发现不了，CI
  分片才红（LESSONS L85）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_a383805c-722d-4353-8ff2-a7e7a0f56f84
---

# 改共享 UI 容器的组件构成，定向清单必须带上该容器的既有守卫类（LESSONS L85）

**规则**：往 `focusTabBar` / 工具栏 / 列表宿主这类**共享容器**里加常驻组件前，先 grep 该容器名找既有测试类——它们常按「组件数 = 前缀标签 + N 个 chip + 尾项」或子件顺序断言，加一个组件就恒红。本地只跑自己新写的测试类**永远发现不了**：跑一遍 `--tests "<该容器>Test"` 只要几十秒，比等 CI 分片红（6 分钟 × 2 片）便宜得多。

**证据（2026-11-19 实测）**：D235 把聚合摘要 label + 「返回全部」按钮 `focusTabBar.add(...)`，本地 14/14 绿、反向也绿；推 master 后 CI run **44447731812** 分片 1 `SqlLogPanelRequestFocusTest`（expected 10 was 12）与分片 2 `SqlLogPanelFocusTabTest`（expected 4 was 6）各 1 红。修法**不是改期望**（那是拆掉「页签栏只装页签」的语义契约），而是把摘要挪成独立一行 `nplusOneSummaryBar` 挂在页签栏之下，页签栏恢复原构成——`846c66f3f` 后 4+3+6+8 全绿。

**正例**：动共享容器前 grep 容器名找既有断言；改完先跑那几个类再跑自己的。
**反例**：看到守卫红就把期望值改大。

相关：[[project-pending-plans]]、[[pitfall-platform-test-edt-pump-instance-and-locale]]
