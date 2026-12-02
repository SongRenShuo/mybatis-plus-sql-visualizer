---
name: pitfall-baseplatform-addfiletoproject-name-collision
description: BasePlatformTestCase 里 myFixture.addFileToProject 对同路径重复调用抛「File X
  already exists in /src/<dir>」——同一用例内多档规模、以及跨用例（同项目复用）都会撞；修法=每档独立根目录 +
  全局递增序号命名，且改完测例先确认结果 XML 的 timestamp 是本轮的再看读数
metadata:
  node_type: memory
  type: project
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

# addFileToProject 同名冲突（2026-11-29 实测，白跑 5 轮）

做「大工程 XML 规模三档」实测时，夹具要在测试工程里灌 0 / 300 / 1200 个真实 XML。
第一版按 `bulk/x$i/${src.name}` 命名，结果反复炸：

```
java.lang.RuntimeException: java.io.IOException: File 0_CustAddressMapper.xml already exists in /src/bulk/scale/x0
```

## 两个独立成因（都撞了才通）

1. **同一用例内多档**：`for (count in listOf(0, 300, 1200))` 里每档各自从 i=0 开始编号 ⇒
   300 档的 `x0/0_*.xml` 与 1200 档的同一个路径重复。
2. **跨用例复用同一项目**：`BasePlatformTestCase` 的多个 test 方法（甚至同类里先后跑的用例）
   **共用同一个 project / temp dir**，第二个用例再灌同名文件同样抛 already exists。
   故「每用例一个 tag」不够——tag 只区分用例，不区分用例内部的档位。

## 修法

```kotlin
/** 全局递增序号：同一条用例内多档、以及跨用例复用同一项目时都不撞名。 */
private var plantSeq = 0

private fun plantXmlFiles(count: Int, root: String) {
    for (i in 0 until count) {
        val seq = plantSeq++            // 全局唯一
        myFixture.addFileToProject("$root/x$seq/${seq}_${src.name}", src.readText())
    }
}
// 调用：每档换独立根目录 + 同一全局序号
for (count in listOf(0, 300, 1200)) plantXmlFiles(count, "bulk/scale$count")
```

## 附带教训（比冲突本身更贵）

**连续几轮我都用 python 读了 `build/test-results/…xml` 得到「全绿」，实际是上一轮的旧文件**
（这轮失败时 XML 未刷新），于是误判「修好了」。同一形态在计数缝那轮也踩过一次。

> 判据：**改完测例跑完后，先比对该 XML 的 `timestamp`/mtime 与本轮命令的启动时刻**，
> 确认是本轮的再读结论。`BUILD FAILED` 与「XML 全绿」并存 = 几乎必然是 XML 陈旧。

相关 [[pitfall-fake-green-test-assertions]]（㊿ 第二条已记同一形态的「读到上一轮 XML」）、
[[pitfall-shared-build-dir-concurrent-session]]、[[reference-filetypeindex-vs-disk-test-files]]
（同族：`addFileToProject` 才是进索引的正路）。
