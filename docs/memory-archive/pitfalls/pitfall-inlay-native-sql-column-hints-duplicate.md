---
name: pitfall-inlay-native-sql-column-hints-duplicate
description: IDEA 原生 SQL 列名 inlay 与插件 INSERT 列名提示会逐字重复；inlay 收集期看不到别的 provider，只能做能力级让位
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_4c2cb0e3-1fcd-4800-9cf6-25b2032acad2
---

IDEA Ultimate（DatabaseTools）自带 SQL 列名 inlay：`declarativeInlayProvider providerId="sql.column.names.inlay.hints"`，选项 `sql.show.column.names.in.insert.values` / `in.select` / `for.asterisk` / `for.set.operations` 全默认开（263 = IU-263.7307.200 的 `plugins/DatabaseTools/lib/database-plugin.jar!/META-INF/plugin.xml:2533-2538`，实现类在 `intellij.database.sql.core.impl.ex.jar` 的 `com.intellij.sql.inlays.SqlColumnNamesInlayHintsProvider`，走声明式 `DeclarativeInlayHintsPass`）。

本插件 O-44b 的 `PreviewInsertColumnInlayProvider` 做的是同一件事 ⇒ 同一 offset 两枚同名胶囊（`CUST_NO CUST_NO '1'`）。修复＝`ui/inlay/NativeColumnInlayYieldGate`（T-PreviewInlayNativeYield，2026-11-12，分支 `t-preview-inlay-native-yield`）：双 EP（`codeInsight.declarativeInlayProvider` / `codeInsight.inlayProvider`）+ providerId 或实现类简单名双锚点 + 反射读 bean 属性，在位即让位；探测失败降级为"不在位"（保功能）。D2-A 定案：不读原生开启态——用户关掉该提示时插件也不补回来。

**不可逐位去重的原因**（平台 263 实证）：`InlayHintsSinkImpl` 写进 `HintsBuffer`，`CollectorWithSettings` 每个 collector 一个独立 sink 且 `complete()` 只在收集结束时出 buffer，`InlayHintsPass$Companion.applyCollected` 才在收集**之后**写 `editor.inlayModel`，再叠并发分片 ⇒ 收集期各 provider 互相看不见。

测试注意：测试平台是 IU 2024.3.7.1（DatabaseTools 在位），涉及这条 provider 的平台测试必须在 setUp 里 `NativeColumnInlayYieldGate.probe = { false }`，否则整类用例被短路成"零提示"假红。