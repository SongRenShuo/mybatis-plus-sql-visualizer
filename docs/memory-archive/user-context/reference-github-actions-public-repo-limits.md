---
name: reference-github-actions-public-repo-limits
description: GitHub Actions 在公开仓库上的真实限制口径（2026-11-08 实测）——标准 runner 免费不占
  included compute，但并发 20 job 是账户级、cache 10GB/仓库按分支隔离会互相淘汰；「2000 分钟/月」已是过时说法
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_ff47e879-9806-498a-8c26-cea7a692c6ac
---

2026-11-08 为闲时任务做 CI 成本估算时踩到的口径错误，官方文档 + API 实测结论。

## 计费：公开仓库标准 runner 免费

仓库 `SongRenShuo/mybatis-plus-sql-visualizer` 实测 `private: false` / `visibility: public`。官方原文：standard GitHub-hosted runners 在 public repositories **免费**，且 "remains free independently and does not reduce the included compute usage"——**不消耗 included compute**。

所以「免费额度 2000 分钟/月」这个说法对本仓**不适用**。顺带纠正一个过时口径：Free 计划现在给的是 **$12/月 compute**，按 Linux 2-core $0.006/min 折算才约 2000 分钟；分钟数不是额度本身。

**例外**：larger runners 对公开仓库**照样计费**。本仓 CI 全用标准 `windows-latest`（实测 `runs-on` 分布：windows-latest ×19、ubuntu-latest ×1），不涉及。

## 仍然存在的硬限制（Free 计划，2026-11-08 官方 limits 页）

| 项 | 数值 |
|---|---|
| 总并发 job | **20** |
| macOS 并发 job | 5 |
| cache 存储 | **10 GB / 仓库** |
| artifact 存储 | **500 MB / 仓库** |
| 单 job 执行时长 | 6 小时 |
| 单 workflow 时长 | 35 天（含等待） |

两条容易误判的细节：

1. **并发 20 是账户级、跨所有仓库共享**，不是按仓库分。本仓 `push-test.yml` 矩阵展开约 6 腿，三分支同时跑就是 18 job，逼近上限；此时再叠一轮 `build-plugin.yml` gate（8 job）必然排队。**排队是正常现象，不是失败。**
2. **cache 配额按仓库共享，但条目按分支隔离**。三分支各跑各的会各存一份 key，10GB 内互相 LRU 淘汰 → 表现为**冷编译变慢或偶发超时，而不是报错**。

第 2 条是真正的坑：拿「编译慢」去判「workflow 配置有问题」会改坏本来正常的文件。判 workflow 配置错只看四项——job 是否启动、matrix 是否展开、checkout 是否成功、gradle 是否报任务不存在。

## 政策边界

- 公开仓库 Actions 受使用政策约束：禁止挖矿、代理中继、与仓库无关的计算、无意义自动化负载，GitHub 保留终止权限。
- fork 来的 PR 默认需要 maintainer 批准才跑 workflow（防止陌生人白嫖 runner）。

## 对本仓的落地口径

- 推送测试约 50 runner 分钟/轮（5 片各 8.2~11.0 分钟 + testFast 腿），成本上不用设轮次上限。
- 但要控**并发**：同一时刻最多两路在跑 CI，gate 不与 push-test 并行派发。
- 缓存只读纪律（`push-test.yml` 已写明写权限留给手动门禁的 build job）：多 job 并发写同一 key 会全部保存失败。

关联：[[reference-ci-linux-migration]]（换 Linux 的提速空间，其中「混合迁移被 10GB 缓存上限互踢」正是同一条 cache 约束的另一面）、[[project-three-lane-branch-merge-20261108]]（本轮用它改写提示词）、[[pitfall-workflow-dispatch-needs-default-branch]]（workflow_dispatch 必须在默认分支注册才可触发）。
