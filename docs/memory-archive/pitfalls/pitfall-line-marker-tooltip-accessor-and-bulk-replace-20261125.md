---
name: pitfall-line-marker-tooltip-accessor-and-bulk-replace-20261125
description: 243 的 LineMarkerInfo tooltip 访问器叫 getLineMarkerTooltip()（没有 getTooltip）；批量把 .tooltip 换成 .lineMarkerTooltip 会连坐改坏 bundle key 字符串，过滤/查找恒 miss 造成整片假红
metadata:
  node_type: memory
  type: project
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

## 规则

1. 判 `LineMarkerInfo` 的 tooltip：243 平台只有 `getLineMarkerTooltip()`（Kotlin `lineMarkerTooltip`），
   写 `.tooltip` 是 `Unresolved reference`。javap 实证
   `javap -cp <ideaIU>/lib/app-client.jar com.intellij.codeInsight.daemon.LineMarkerInfo`。
2. **批量替换属性名会连坐字符串字面量**：`replace_all(".tooltip" → ".lineMarkerTooltip")` 会把
   `MpSqlVisualizerBundle.message("gutter.X.tooltip")` 改成不存在的键 `gutter.X.lineMarkerTooltip`；
   `message()` 找不到键时返回键名本身，于是「按 tooltip 过滤 marker」恒 miss，枚数翻倍。
   替换后必须 `grep` 一遍 `键名 + 新后缀` 再跑测试。

## 证据

`T-MapperMethodSqlPreview`（`12f3232b8`）：首轮 16 红，失败文案
`expected:<[gutter.mapperMethodPreview.lineMarkerTooltip]> but was:<[SQL Visualizer：预览该方法绑定的 SQL]>`
——一眼看出键被改坏（`single()` 抛「List has more than one element」是过滤失效的二级症状）。
二次修正键名后 95/0。同批已记为 `docs/LESSONS.md` L102。

## 复用场景

同 anchor 两枚 marker（预览 + 跳转）只能靠 tooltip 区分来源时，这个判定点会反复用到；
换成图标判据不稳（`IconLoader.getIcon` 每次可能给不同实例，跨类比较只能 `===` 同一次加载的常量）。