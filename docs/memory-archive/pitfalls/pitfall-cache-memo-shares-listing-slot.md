---
name: pitfall-cache-memo-shares-listing-slot
description: 结果级 memo 必须挂在「清单缓存槽」自身而非旁路槽——否则 memo 命中跳过清单新鲜度（TTL/isValid）检查，把既有过期重扫契约打破；附 ConcurrentHashMap 负缓存须用哨兵、测试须走 provider 真实实现的那条入口
metadata:
  node_type: memory
  type: project
  originSessionId: session_93770b14-7ec0-7ec0-4d2f-9147-e70319b1c716
---

T-PerfSweep28 券01 实测三坑（MapperXmlLocator + StringSqlMethodGutter）：

**1. memo 挂独立槽 = 悄悄跳过清单新鲜度检查（最严重）**
首版把语句定位结果 memo 放进独立 `StatementMemoSlot`，用 `it.fileListSlot === fileListSlot` 判同代。问题：memo 命中时根本不调用 `mapperXmlVirtualFiles(project)`，而 TTL/isValid 判定**只在那函数里做**——于是 TTL 过期后 memo 仍命中、永不重扫，既有 `testT_P5_05_TTL过期后重扫` 立刻红（expected 2 but was 1）。

正解：**memo 直接作为 FileListSlot 的成员**，`locateUnderRead` 先 `currentFileListSlot(project)`（内部做 TTL + isValid 全检，过期即换代新建槽），再查 `slot.memo`。换代即整体失效，与清单严格同生共死。

判据：任何「缓存之上再加一层缓存」时，问一句「上层命中时，下层的新鲜度检查还会不会被执行」——不会，就是语义变了。

**2. ConcurrentHashMap 不接受 null 值 → 负缓存抛 NPE**
`memo[key] = null` 抛 NPE（`putVal`），把 5 个既有用例一起带红，且栈在 `locateUnderRead` 看起来像生产 bug。负结果（"这条语句不存在"）必须用 `MISS = Any()` 哨兵承载，读取时 `as? Location` 还原。

**3. 测试驱动入口要与 provider 实际实现的那条路径一致**
`StringSqlMethodGutterLineMarkerProvider` 只实现 `getLineMarkerInfo`（快速路径），**没有** `collectSlowLineMarkers` 重载——用后者驱动是空跑，bodyScanCount 恒 0，反向验证会拿到「假绿」。多入口的 LineMarkerProvider 先用 `grep collectSlowLineMarkers` 确认它走哪条。

**附带一条夹具坑**：Java→XML 定位靠 `containingClass.qualifiedName` 拼 statementId，测试里 interface 放 `com.demo` 而 XML namespace 写 `com.demo.mapper` 必然落空（标记 0）；「非接口零触达」断言还要用不含接口方法的独立夹具，否则同文件接口方法的定位会把计数抬高。

**Why**: 三条都是「测试红/绿读数被误读成被测行为」的形态——第 1 条会静默破坏既有 TTL 契约（既有用例替你抓住了），第 2 条让生产代码在负结果路径上崩，第 3 条让反向验证失去判别力。

**How to apply**: 加结果级 memo 时先确认下层新鲜度检查的调用点，memo 挂同一代槽；负缓存一律哨兵；给 LineMarkerProvider 写测试前先确认入口。相关：[[pitfall-fake-green-test-assertions]]、[[project-perf-review-round5-20261029]]。
