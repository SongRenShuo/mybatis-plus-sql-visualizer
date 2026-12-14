---
name: pitfall-psi-xmltext-entities-not-decoded
description: 平台 PSI 的 XmlText.text 是源文本（&lt;/&gt;/&amp;/数字引用原样、只有 &quot;
  被预解、CDATA 带包裹字面全文）——直拼它的 SQL 预览链与 MyBatis 的 DOM 解码语义分叉，产物带 &gt;=；修法＝CDATA
  感知的单趟实体解码
metadata:
  node_type: memory
  type: project
  originSessionId: sess_d06c62f4-611f-441e-a3d1-bfcfc33b144b
---

# XmlText.text 是源文本，不是 MyBatis 运行时看到的文本（2026-11-27 实测）

**读数**（`XmlDirectTextTest` 先红 5 例）：`XmlText.text` 对 `&lt;` `&gt;` `&amp;` `&apos;` `&#62;`
`&#x3C;` **全部原样返回**；只有 `&quot;` 被平台提前解掉（同一段里 `"e"` 已是字面）。CDATA 段返回
**带 `<![CDATA[ ... ]]>` 包裹的字面全文**，不是展开内容。

**后果**：用户报「XML 中转义符解析有问题」——mapper `<sql id>` 片段预览（gutter 图标 / 转换 SQL
动作）显示 `WHERE o.update_time &gt;= #{fromTime}`，复制或执行必然语法错误；真机 MyBatis 由 XML
解析器还原实体，得到 `>=`。

**入口分类（排查同类问题的判据）**：
- **走 PSI 原文（会中招）**：`XmlDirectText.directTextOf` → 通用内嵌 SQL（`<sql id>`、自研框架
  `<datasource>`/`<statement>`、叶子标签兜底通道）、hbm `<query>`/`<sql-query>` 命名查询、
  独立工作台的「整段网页转义」粘贴。
- **走 DOM（天然正确，别去改）**：mapper `<select|insert|update|delete>`（`SecureXml.parse` →
  `textContent`/`nodeValue`）、注解 `<script>`、iBatis `SqlMapParser`、pages `PagesXmlParser`、
  MCP `sqlv_render_sql`、跨命名空间片段（`serializeChildren` 重新转义再解析）。
- **必须不解码**：编辑器补全的 `stripXmlTags`（等长偏移映射）、`firstNonBlankTextPrefix`（首词判定）。

**修法口径**（`decodeXmlTextSegment`）：单趟扫描，CDATA 区间内**只剥包裹、绝不解码**；区间外还原
五个标准实体 + `&#nn;`/`&#xNN;`（十进制/十六进制，排除 0、代理区、越界）；**只解一次**
（`&amp;gt;` → `&gt;`）。不要用顺序 `replace` 链——它对 `&amp;gt;` 恰好正确，但语义依赖替换顺序，
表达不了「只解一次」。

项目侧落地：`b8e2fcfc7`（代码）、`c083df834`（文档）；计划册
`docs/开发计划/20261127-1647-T-XmlEntityDecode-*`；教训 LESSONS **L115**。

相关：[[xml-engine]]、[[feedback-fix-same-class-defects-repo-wide]]