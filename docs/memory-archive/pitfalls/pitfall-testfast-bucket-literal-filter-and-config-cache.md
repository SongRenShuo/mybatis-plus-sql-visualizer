---
name: pitfall-testfast-bucket-literal-filter-and-config-cache
description: testFast 划桶按测试源码字面含「com.intellij」过滤——注释里提到该词也会被踢出快桶（空绿）；新增测试类后
  configuration cache 复用会让 --tests 报 No tests found
metadata:
  node_type: memory
  type: project
  originSessionId: sess_49bc55a9-1a09-480e-ad61-37f3be32dc94
---

两个 testFast 快桶的陷阱（20261114 T-RollbackSnapshotPreExec P6 实测）：

1. **划桶按源码字面过滤**：`mpv-testing.gradle.kts` 的 `fastBucketClasses` 用 `!text.contains("com.intellij")` 判定纯逻辑类——**注释/KDoc 里出现该字面量同样命中**，类会被静默踢出快桶。症状：`--tests` 过滤不报错（同批有别的桶内类兜底）、测试根本没跑=**空绿**；若该类是唯一过滤目标则报 `No tests found`。修法：注释改措辞（如「零平台包引用」）。写新纯逻辑测试时自查一遍。
2. **configuration cache 复用 × 新增测试类**：类清单在配置期扫描（`testFileEntries.walkTopDown()`），configuration cache 复用跳过重扫，新类进不了桶 → `--tests` 报 `No tests found for given includes`（清单还是旧的 422 类）。加 `--no-configuration-cache` 也不总是立即重建（首次 --no-cc 跑会重建），最稳的是确认清单里真有你的类再跑；判据=失败消息里 includeTestsMatching 列表包含目标类。

**Why**：空绿比红更危险——探针「跑过且绿」的假象会写进计划读数（本次 V9 探针首轮就是空绿，靠 No tests found 才暴露）。

**How to apply**：给纯逻辑测试类定稿前，`grep "com.intellij" <文件>` 必须零命中；跑 `testFast --tests <类>` 后核对 build/test-results/testFast/TEST-<类>.xml 存在才算真跑过。参见 [[pitfall-xml-preview-mock-param-blindspots]] 同族的「空绿不能当证据」纪律。
