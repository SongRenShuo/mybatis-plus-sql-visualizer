---
name: reference-sql-log-search-surfaces
description: SQL 日志列表两个搜索/过滤入口的匹配范围——关键字过滤只匹配还原 SQL 文本且语义=排除器；工具栏搜索框含时间显示片段（所见即所搜）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_86436c85-7dc4-4294-b1ee-bd34d6d893c6
---

SQL 日志列表有两个容易混淆的搜索/过滤入口（2026-11-21 代码实证，`LogEntryFiltering.kt` / `SqlLogEntryBuffer.isFiltered`），回答用户「搜 `2026-11-21 16:19:24` 没搜到」：

1. **设置页「过滤包含关键字的 SQL」**（`;` 分隔 → `SqlLogEntryBuffer.filterKeywords`，intake 处 `isFiltered(sql)`）：只匹配**还原 SQL 文本**；语义是「包含任一关键字则**丢弃**」——是**排除器**不是搜索框。搜时间戳字符串：既匹配不到行（时间戳不在 SQL 文本里），列表也纹丝不动，看起来像「没反应/没搜到」——**正常**。
2. **列表工具栏搜索框**（`LogEntryFiltering.filterBySearch`，NativeSearchTextField）：匹配**还原 SQL + 摘要 + `#行号`（精确匹配）+ 时间显示片段**（`timestampDisplayText` = `[yyyy-MM-dd HH:mm:ss]` 含方括号，与列表渲染逐字节一致——所见即所搜的单一真源）。时间字符串（全格式或短格式）都能命中，前提=那条的显示时间还是它。

另两个易误读点：① 同键去重折叠组的显示时间停在**组内第一次执行**（`mergeDuplicateEntry` 只补空不覆盖，`logTimestamp = existing ?: incoming`）；≥60s 断链开新组后，旧时刻自然不在列表里；② 时间来源=日志时间只对**控制台通道有日志时间的条目**生效——StdOutImpl 形态（`==> Preparing:` 裸行）行内无时间戳，无日志时间可取，回落捕获时刻；agent 通道恒为精确执行开始时刻。
