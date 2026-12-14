---
name: reference-jfr-vs-inrepo-logperfprobe
description: profiler/JFR 在本仓不值得接——12 期性能分析反复「建议 attach JFR」却一次没真做过；探针证实测试 JVM 是
  JDK21 且 jdk.jfr 可用，但仓内已有转正的 LogPerfProbe（measure 分布 / recordGauge /
  sampleStats 分位 / resetSamples）；EDT 常驻定时器实测 scanAll p50=0.024ms，2s 周期下占
  0.001%~0.007%
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

# JFR vs 仓内 LogPerfProbe（2026-11-29 定案：不接 JFR）

## 为什么定这条

用户问「profiler / JFR 值得做吗」。查 `docs/性能分析/` 全部 12 期发现：
**每期都写了「沙盒 attach JFR 或 VisualVM …」这条实测建议，但一期都没真做过**——
`20261029-0344` 明确记「JFR 对照读数未做」，`20261104`、`20261117` 又连续移交三次。
说明那个建议本身是「写在文档里没人执行」的类型，不要沿用。

## 三条判定依据

1. **技术上能做**：一次性探针（用完即删，未入库）实测测试 JVM 是 **JDK 21**，
   `jdk.jfr.Recording` 可直接实例化，`jdk.management.jfr:type=FlightRecorder` MBean 在位。
   ⇒ 不是「环境受限」，是「选择不做」。
2. **仓内已有更合适的设施**：`log/LogPerfProbe.kt` 是**已转正**的观测设施，提供
   `measure(name){block}`（耗时入环 + ≥100ms 打 INFO 阈值日志）、`recordGauge`（非耗时读数）、
   `sampleStats(name)`（count/meanMs/p50Ms/p90Ms/maxMs 程序化出口）、`resetSamples()`（划窗口）。
   零外部依赖、测试可直读（`internal`，同模块可见），与既有 `LogBridge.handleLine`、
   `LogPanel.refreshList` 打点同族。外接 JFR 等于并行维护第二套观测面。
3. **归因对当前结论无增量价值**：JFR 的用途是「某段占总量百分之几」，而性能处置决策取决于
   **量级**而非**占比**。两条曾被当 P2 的链实测都是毫秒级（`HbmXmlEntityResolver` +2ms、
   `CustomDaoHql` 走精确匹配 5 次），即使 JFR 说「占 daemon 0.3%」处置也不变（P3 不修）。

## 唯一值得归因的一面：EDT 持续占用（已做）

`scanAll`（2s 轮询）与 `syncDiagnostics`（2s 诊断拍）是 **EDT 上常驻的 Swing Timer**，
此前只有 `handleLine` 的逐行探针、**没有任何整拍耗时读数**。给两处加
`LogPerfProbe.measure(...)` 后（拆 `scanAllImpl` / `syncDiagnosticsImpl` 保持 `open` 语义，
已确认无子类覆盖），`EdtTickProbeReadingTest` 读分位：

```
scanAll（空描述符）   ：50 拍  mean=0.025ms  p50=0.024ms  p90=0.029ms  max=0.070ms
scanAll（含已挂控制台）：30 拍  mean=0.145ms  p50=0.051ms  p90=0.116ms  max=1.769ms
```

**每拍 0.02~0.15ms，2s 周期下占 EDT 0.001%~0.007%** ⇒ 报告 §4.5 从「P3 隐患」改为「无风险」。
`syncDiagnostics` 有探针但无读数（需真实面板 + `capturing` 态，headless 夹具成本高于收益，
如实标注「有探针、无读数」）。

## 可直接复用的判断口径

> 看到「EDT 上做反射/组件遍历」先别定性为隐患——`cachedMethod` 缓存命中后就是普通
> `Method.invoke`，量级常在 0.1ms 以下。**形态吓人 ≠ 成本吓人**，必须量。

反向验证：摘掉 `scanAll` 的 `measure` 包裹 → `sampleStats` 返回 null → 2 例全红
（`AssertionFailedError: scanAll 必须留下整拍探针样本`）；还原后复绿。

相关 [[pitfall-fake-green-test-assertions]]（㊽：成本退化只有计数/读数抓得住）、
[[feedback-run-non-gui-verification-before-doc-claims]]。
