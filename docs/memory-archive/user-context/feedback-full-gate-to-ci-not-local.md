---
name: feedback-full-gate-to-ci-not-local
description: 用户 2026-11-29 定：全量门禁（testShards/verifyGate）交 CI 跑，不在本地跑，减少本地机器压力
metadata:
  node_type: memory
  type: feedback
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

用户 2026-11-29 明令：**「记得全量门禁交给ci较少本地压力」**——全量门禁（`testShards` 5 分片 + `verifyGate`）不再在本地跑，推上去让 GitHub Actions 跑，本地只保留定向测试。

**Why**：本机 6C12T/32GB，全量门禁单轮就要 10~27 分钟、Commit 峰值冲到 66~74GB（顶格即 OOM，见 [[parallel-build-resource-rules]] R1/R15/R16），期间并行会话的定向测试会被挤死、用户自己的 IDE 也会被拖慢。CI 上 5 分片真并行跑（~11~13 分钟）+ 2 个 fast 腿，结论与本机等价，且完全不占本机资源。此前定例（[[project-test-conventions]] 的「测试三档分层」第 2 档）是本地单派只读收口代理跑全量，本条覆盖它。

**How to apply**：
- 收口阶段：本地只跑「合并冲突解处的定向测试 + testFast」，然后推 master 让 `push-test.yml`（挂 `push: branches: [master]`）自动跑全量；**不要把 testShards 塞进本地收口清单**
- 特性分支（不在 master）要全量结论，走 `build-plugin.yml` 的 `workflow_dispatch` `mode=gate`（见 [[reference-ci-gate-dispatch-and-watch]]）；`mode=tests` 只跑测试腿
- 读 CI 结论时按 job 拆：`test (1)~(5)` 是 5 分片、`fast (1)/(2)` 是快速腿；分片按权重动态装箱，**同一批用例在不同 run 里会漂到不同分片编号**，比对历史 run 要按用例名而非分片号
- 本地仍要跑的那部分：定向 `--tests`、`testFast`、`compileKotlin compileTestKotlin`（编译错误不该等 CI 才发现）
- 报告里区分「本地已验」与「CI 已验」，不许拿本地定向的绿冒充全量结论

相关：[[parallel-build-resource-rules]]（为什么本地全量是负担）、[[project-test-conventions]]（三档分层，本条覆盖第 2 档的落地位置）、[[reference-ci-gate-dispatch-and-watch]]（怎么派 CI 门禁与读结论）
