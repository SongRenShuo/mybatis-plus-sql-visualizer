---
name: pitfall-anti-jitter-cache-needs-eviction
description: 抗抖动用的「解析成功过就记住」正缓存必须同时定义收回条件，判据只能是「查询成功执行且确认不存在」（三态 Found/Absent/Unknown），不能用「返回是否为空」
metadata:
  node_type: memory
  type: project
  originSessionId: sess_4043a4bb-4569-4ef9-8e28-84e10cd22b20
---

**规则**：为了不让界面因瞬时失败而闪没（慢趟 LineMarker 按趟整体替换、平台不会因「上次空」自动重跑），加「解析成功过就记住」的正缓存是对的；但这类缓存必须同时定义**收回条件**，且收回判据只有一个合法来源——**查询已经成功执行、且确认目标不存在**。三条推论：

1. 「返回值是否为空」不能当判据：同一个空既可能是「确定没有」也可能是「这次没算完」，混用必然在「抗抖动」与「永不过期」之间二选一。
2. 实现要把区分**显式化**成三态（`Found / Absent / Unknown`），而不是让调用方猜：`Found` 入缓存并产出；`Unknown`（dumb、`IndexNotReadyException`、候选 PSI 瞬时取不到）保留缓存命中、且**不动缓存**；`Absent`（查询成功且确无目标）`remove` 缓存并摘掉图标。
3. 取消（`ProcessCanceledException`）永远算「没算完」，不得当作「不存在」；`IndexNotReadyException` 归 `Unknown`。

**证据**：T-IbatisGutterPerf 同一功能一个下午两轮报障（2026-11-16）——第一轮「图标一开始显示过、后面无故不显示」→ 加会话级 `resolvedIbatisKeys`（只进不出）；第二轮沙盒复验用户把 `User.xml` 的 `namespace="User"` 改掉，**图标不消失**（缓存给已不存在的目标续命）。修法 `8eca5211f`：`lookupStatementAnchors` 三态 + provider 五段式（`Absent` 分支 `remove`），守卫同时钉「`Absent` 分支必须出现 `resolvedIbatisKeys.remove(`」。读数：定向 9 类 95/0/0/0；反向摘掉 `remove` 一行恰 2 红（矩阵 1 + 守卫 1）→ 恢复 0 红。仓库 `docs/LESSONS.md` L76 与计划 §9.6 有完整记录。

**同族隐患（未修，须立项）**：MyBatis 侧 `MapperXmlToJavaLineMarkerProvider` / `MapperJavaToXmlLineMarkerProvider` 的 `resolvedStatementKeys` 是同一套只进不出形态——删掉 mapper 方法或改 `<mapper namespace>` 图标同样滞留；它在 2026.11.16 已发行，改动面含两个 provider + `MybatisXmlTargets` + `MapperXmlSlowResolveFailGuardTest`（该守卫硬编码「方法体内不得出现 catch」，三态化要 catch `IndexNotReadyException`，守卫得同步改）。

**正例**：加缓存时一次写两段判据——「命中后什么时候**不**信它」与「什么时候**收回**它」，各配一条反向用例。**反例**：用一个布尔（空/非空）承载两种语义——本轮两次都栽在这上面。