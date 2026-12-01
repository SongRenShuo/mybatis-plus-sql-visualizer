---
name: pitfall-explain-format-tier-vs-reality
description: EXPLAIN 输出档位（TABLE/TEXT/JSON/XML）按官方文档猜会与实际返回形态不符，消费方按档位分流即落到错的解析器、建议静默永不触发——OceanBase 真机推翻官方「TRADITIONAL 表格行」实证（20261030）
metadata:
  node_type: memory
  type: project
  originSessionId: session_75f77c740f8e46a14f3685d1bdad249e
---

# EXPLAIN 档位登记值与真实输出形态不符 ⇒ 建议永不触发

`ExplainSupport` 表的 `outputFormat` 是**单一事实源**，消费方 `ExplainIndexAdvisor` 按它分流：
`TABLE → adviseMysql(headers, rows)`（找 `type`/`key`/`rows`/`Extra` 列）、`JSON → adviseJsonPlan`、
`TEXT → advisePlanText`、`XML → Unit`。

**实测形态（20261030，OceanBase CE 4.3.5.6 / `ob_compatibility_mode=MYSQL`）**：`EXPLAIN SELECT …` 返回**单列 `Query Plan`**，值是 OB 自有 ASCII 树（`|ID|OPERATOR|NAME|EST.ROWS|EST.TIME(us)|` + `Outputs & filters`，含 `partitions(p0)`/`is_index_back`），**不是**官方 V4.x《SQL 执行计划简介》所述的「缺省 TRADITIONAL 表格行」；`FORMAT=JSON` 也是 OB 紧凑 JSON（`ID/OPERATOR/EST.ROWS`），非 MySQL `query_block`。

**后果**：档位登记成 TABLE ⇒ 进 MySQL 列名分支 ⇒ 找不到列即提前返回 ⇒ **该方言索引建议永久不触发**，且没有任何报错。这与 [[project-xc-dialects3-research]] 里记录的 PG/KingBase 被当文本树解析（T-ECH-03）是**同一 bug 的同型复现**，只是换了个方言；之所以一直没被发现，是因为 OceanBase 从没有过真机。

**判据**：新增或改动方言的 EXPLAIN 档位时，**必须拿一条真实 `EXPLAIN` 看返回列数与列名**，不能照官方文档的「缺省格式」描述填。区分三档的最短判据：多列且有 `type`/`key` ⇒ TABLE；单列且值像缩进树/ASCII 框 ⇒ TEXT；单列且值是 `[{...}]` ⇒ JSON。

**修法**：档位 `TABLE → TEXT`（模板 `EXPLAIN {sql}` 不动，渲染产物逐字节不变）；同步逐方言字面量断言、按档位分组的列表（如 `ExplainPanelChannel.STRUCTURED_FORMATS` 只含 TABLE/JSON、`ui/ExplainPlanDiff` 的 TABLE 档方言清单）。反向验证＝档位改回 TABLE 必须恰红相应两例。

**Why**：档位错了不报错、不降级，只是静默少一个功能——这类假绿只有真机读形态才能破。

**How to apply**：见 [[reference-agent-attach-smoke-recipe]] 的服务器清单，OB 实例 25881 可随时复跑；`advisePlanText` 目前只认 PG 文本树 `Seq Scan on <table>`，OB 的 `TABLE FULL SCAN`/`TABLE RANGE SCAN` 专属规则**尚未实现**（本次只修档位错位，OB 文本规则留后续）。
