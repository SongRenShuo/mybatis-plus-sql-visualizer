---
name: reference-ibatis2-vs-mybatis3-fragment-recognition
description: 粘贴片段判 iBatis 2 / MyBatis 3 的事实面——文件级识别器不能用于片段、iBatis 链可
  project=null、copyError 只复制 currentWarning
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_f25fa142-a92e-4a57-8dd2-8177c26c4dd8
---

独立预览（粘贴文本）区分 iBatis 2 与 MyBatis 3 的既有事实（2026-11-18 代码级核查）：

- **两代语句标签同名**：`<select id>` 在两代里一模一样，只靠标签名 + `id` 属性判不出来。区分证据在子标签/属性/占位语法：
  - iBatis 2：`parameterClass` / `resultClass` / `parameterMap` / `listClass` / `compareValue`；`dynamic` + 14 个 `isXxx` 条件标签 + `iterate`；`#name#` / `$name$`
  - MyBatis 3：`parameterType` / `statementType`；`if` / `foreach` / `choose` / `where` / `set` / `trim` / `bind`；`#{name}` / `${name}`
  - `resultMap` **两代都有**，不能当判据
- **`xml/ibatis/IbatisXmlRecognizer` 不能直接用于粘贴片段**：它是文件级「三选二」（根 `sqlMap` / DOCTYPE `sql-map-2.dtd` / 工程 classpath 有 `SqlMapClient`）。片段三条全取不到（根是 `select`、无 DOCTYPE、无工程），必然判否。片段级风味判定是**新增能力**；标签/DTD 常量应与它同源（`IbatisModel.kt` 的 `IbatisNodeKind` 枚举），不另抄一份。
- **iBatis 链可纯文本调用**：`ui/IbatisXmlPreviewService.preview(fileText, statementId, statementTagName, statementOrdinal, project = null, ...)`；`xml/ibatis/SqlMapParser` 要求根元素 `<sqlMap>`（片段需包根，与 MyBatis 侧包 `<mapper>` 对称）；`<include refid>` 找不到片段时降级为语句级 warning，不抛。
- **误识别长什么样**：iBatis 片段送进 MyBatis 链 → `xml/XmlScriptBuilder.kt` 抛 `Unknown element <dynamic> in SQL statement.`，被转成带 warning 的空结果。用户在面板上看到的就是这句英文。
- **错误复制口径**：`copyError()` 只复制 `currentWarning`（= `mergePreviewWarnings(result.warning, xmlErrors)`，多条用「；」连接去重）；方言状态段（「方言未验证…候选标识 session-0-x」）只在**显示层**拼（`DialectStatusRefresh` 的 `metaLineHead`），**不进** warning。所以「复制得不对」通常不是被污染，而是复制到了一条不可行动的裸引擎报错——要修的是喂进 warning 的内容（结构化四段：标题/来源/语句/原因/建议），不必动 `copyError`。

## 2026-11-18 已实施（master `fdfee15a3`）

- `ui/standalone/XmlFlavorDetector`：片段级加权判定，五类信号（根元素 / DOCTYPE / 专有标签 / 专有属性 / **string-aware 占位语法**），权重 3/3/2/2/2，**同分判 MyBatis**（iBatis 需证据才抢）。
- **占位信号必须 string-aware**：`WHERE a = '#x#'` 里的 `#x#` 不得给 iBatis 信号；XML 注释内的标签也不计。
- **双链择优的必要性与盲区**：`<select>` 两代同名，证据不足只能靠「首选链失败→跑另一条链」兜底；但**兜不住「MyBatis 解析成功却解析错」**——无动态标签只有 `#id#` 的 iBatis 片段，MyBatis 把 `#id#` 当普通文本、xmlModel 非空、零参数 ⇒ 只有风味判定能救（这条已写成用例 `无动态标签的 iBatis 片段靠占位语法判对且参数名正确`，反向退化成恒 MyBatis 时恰这一条红）。
- 检测门已扩到 `select|insert|update|delete|statement|procedure`（后两个 iBatis 专有）；`statement` 单靠回退就能被 iBatis 链接管（MyBatis 链根本不收集它）。
- 失败文案由**面板**组装（解析器只返回 `Failure` 事实：flavor/statementId/tagName/reason/otherChainFailed），保持解析器零 bundle 依赖以便快桶单测。

相关：[[project-sql-preview-standalone-20261118]]、[[memory-backup-20261118/xml-engine]]
