# T-MybatisSelectKey —— MyBatis 链把 `<selectKey>` 判成 Unknown element，整条语句预览全空

- **日期**：2026-12-11 09:50
- **编号声明**：本册新占 **D330**（`grep -rl "D330" docs src buildSrc` 实测 0 命中；D329 已被 `20261210-1815-T-DumbDegradeWording` 占用）。
- **来源**：用户 2026-12-11 09:33（UTC+8；原始 sent-at `2026-12-11T01:33:04.890Z`，UTC）原话：
  「用户反馈 xml 中 selectKey 在 include 里导致预览失败 现在需要先在 demo 中复现用户的问题再分析问题原因生成开发计划文件」，并附真机截图
  （`select id="findOneBaseInfoByMem"` 三个 `<include>`，面板红字 `预览未完整还原 — Unknown element <selectKey> in SQL statement. 可检查参数或调整条件勾选顺序【用例】重试。`，SQL 区空白，参数区「无解析参数」）。
- **基线**：`master` @ `45ac5b8da`（工作区干净）。
- **状态**：**已实施 · 已合流（本地 master，未 push）**。拍板于 2026-12-11 09:58；实施 `3e6eb1d29`（Lane A）+ `b3403087f`（Lane B），合流 `78ff24dae` / `4132ec032`；读数见 §十。
- **关联**：
  - `20261109-1130-T-Ibatis2Support-…`（iBatis 链的 `<selectKey>` 子语句展示，本次是对照物）；
  - `docs/LESSONS.md` **L163**（把「我认不出」说成「平台不支持」——本次同族：把**结构性错误**说成「参数/条件没选好」）。

---

## 零、结论速览

1. **插件缺了 MyBatis 引擎的「摘 selectKey」这一层。** 真引擎 `XMLStatementBuilder` 的顺序是
   `applyIncludes`（:73-75）→ `evalNodes("selectKey")` + `removeSelectKeyNodes`（:126-131）→ `createSqlSource`（:98）；
   插件 `XmlMapperParser` 是 `XmlIncludeExpander.expand`（:96）→ 直接 `XmlScriptBuilder().parse(element)`（:100），
   中间没有摘除步骤，于是 `XmlScriptBuilder:42` 的兜底分支把 `<selectKey>` 当未知标签抛 `XmlScriptException`。
2. **这是假阳性（P0），且影响面比报障更大。** MyBatis DTD 唯一允许 `<selectKey>` 的位置是 `<insert>` / `<update>` 的
   **直接子级**（`mybatis-3-mapper.dtd:190` / `:215`）。探针 C/D 证实：这两处**真机渲染正常**，插件却给空 SQL。
   ⇒ 任何用 `<selectKey>` 的 MyBatis 工程，插入/更新语句预览都是全空的。
3. **用户报障的那个形态（selectKey 在 `<sql>` 片段里）在真机上也跑不起来。** DTD 的 `sql` 内容模型是
   `(include|trim|where|set|foreach|choose|if|bind)`（`:255`），不含 `selectKey` ⇒ 真引擎在
   `Error creating document instance` 阶段就**整份 mapper 加载失败**（探针 A/E 拿到了带行号列号的 SAXParseException）。
4. **插件把「改代码才能修」说成「刷新一下就好」。** 面板固定后缀「可检查参数值或调整条件勾选后点『刷新』重试」
   （`MpSqlVisualizerBundle_zh.properties:1726` / `:1732`）对结构性错误是错误归因，用户会一直在参数/条件上折腾。
5. **本单建议**：先落地「按 DTD 位置矩阵摘 selectKey + 结构化诊断」这一档（方案 B，P0 与 P1 一次修完），
   `selectKey` 子语句的**面板展示**（方案 C）单列 P2——iBatis 链的 KDoc 已写明「本仓 MyBatis 链没有文本级多语句先例可抄」。

---

## 一、问题与边界

### 1.1 用户现象

| 观察 | 值 |
|---|---|
| 面板横幅 | `⚠ 预览未完整还原 — Unknown element <selectKey> in SQL statement. 可检查参数或调整条件勾选顺序【用例】重试。` |
| SQL 区 | 空（`sql = ""`，`compactSql = ""`） |
| 参数区 | 「无解析参数」（`unresolvedParams = []`） |
| 语句 | `<select id="findOneBaseInfoByMem">`，三个 `<include>`（`memAccountColumn` / `memBaseInfoColumn` / `memInfoColumn`） |

### 1.2 复现探针读数（本轮实测，非推断）

复现方式：夹具落 `tmp/repro-selectkey-include/`（gitignore，7 个 xml + `out.txt` 读数仍在位），临时探针
`src/test/kotlin/…/xml/fidelity/ReproSelectKeyIncludeProbeTest.kt` 同时驱动**生产链**
（`XmlPreviewService.preview(text, id, project = null)`）与**真 MyBatis 3.5.19**
（`RealEngineDriver`，jar = 沙盒内 `mybatis-3.5.19.jar`），读数写 `tmp/repro-selectkey-include/out.txt`。

命令：`./gradlew test --tests "cn.song.mybatisplus.visualizer.xml.fidelity.ReproSelectKeyIncludeProbeTest"`

> 该探针是本轮的临时脚手架，取证后已删除（不留在 `src/test`）；T1 按下表把它转成正式用例。夹具与读数保留在 `tmp/` 供复核。

| 夹具 | 形态 | DTD 合法性 | 插件读数 | 真引擎 3.5.19 读数 |
|---|---|---|---|---|
| **A** | `selectKey` 在 `<sql id="memAccountColumn">` 内，被 `<select>` include（＝用户报障形态） | **非法**（`sql` 不允许 selectKey） | `sqlLen=0`；`warning=Unknown element <selectKey> in SQL statement.`；`unresolvedParams=[]`；`xmlModel=null` | `BuilderException: Error creating document instance.` → `SAXParseException lineNumber: 9; columnNumber: 11; 元素类型为 "sql" 的内容必须匹配 "(include\|trim\|where\|set\|foreach\|choose\|if\|bind)"` |
| **B2** | 同 A，但删掉 DOCTYPE | 非法（MyBatis 恒 `validating=true`） | 同上（仍 `Unknown element`） | `SAXParseException line 2 col 53: 文档根元素 "mapper" 必须匹配 DOCTYPE 根 "null"` ⇒ **缺 DOCTYPE 也加载不了**，「没 DOCTYPE 所以能跑」这条退路不存在 |
| **C** | `<selectKey>` 直接挂 `<insert>` 下（标准写法） | 合法 | `sqlLen=0` + `Unknown element <selectKey>` ⇒ **假阳性** | **OK**：`insert into mem_member_account (ID, TENANT_ID) values (?, ?)`，`props=[id, tenantId]` |
| **D** | `<selectKey>` 体内再 `<include refid="nextIdSql"/>` | 合法（`selectKey` 内容模型含 include，`:205`） | `sqlLen=0` + `Unknown element <selectKey>` ⇒ **假阳性** | **OK**：同上 |
| **E** | `selectKey` 在 `<sql>` 片段内，被 `<insert>` include | **非法**（同 A，DTD 只看文档嵌套，与「谁 include 谁」无关） | `Unknown element <selectKey>` | 同 A 的 DTD 失败（line 9 col 11） |
| **G** | `selectKey` 嵌在 `<if>` 内 | **非法**（`if` 内容模型同样不含 selectKey） | `Unknown element <selectKey>` | 真机不可达（DTD 先拒）⇒ 该位置插件行为**无需改** |

**为什么用夹具而不是现成 demo 文件**：demo 仓（`../mybatis-plus-sql-visualizer-demo`）里 `selectKey` 只出现在
`cust-big-demo/cust-order/src/main/resources/sqlmap/*.xml`（iBatis 风格语料），MyBatis mapper 侧**一例都没有**；
`grep -rl "selectKey" --include=*.xml` 命中 20+ 文件全是 sqlmap。故本轮按用户截图的语句形状自建夹具复现，
demo 语料补齐作为 T5（是否进快照见 §九-4）。

### 1.3 DTD 位置矩阵（`mybatis-3-mapper.dtd`，3.5.19 jar 内）

| 父元素 | 内容模型 | 允许 selectKey |
|---|---|---|
| `insert`（:190） | `(#PCDATA \| selectKey \| include \| trim \| where \| set \| foreach \| choose \| if \| bind)*` | **是** |
| `update`（:215） | 同上 | **是** |
| `select`（:170） / `delete`（:230） | `(#PCDATA \| include \| trim \| where \| set \| foreach \| choose \| if \| bind)*` | 否 |
| `sql`（:255） / `trim`（:262） / `where`（:269） / `set`（:270） / `foreach`（:272） / `when`（:284） / `otherwise`（:288） / `if`（:290） / `selectKey`（:205） | 同上 | 否 |

⇒ **只有 `<insert>` / `<update>` 的直接子级是合法位置**，其余位置一律「整份 mapper 加载失败」，不存在「插件严格、真机宽松」的空间。

### 1.4 边界

| 项 | 结论 |
|---|---|
| 影响面 | MyBatis XML 链的全部入口：面板 / gutter tooltip / 「Convert to SQL」/ 独立预览弹窗 / MCP `sqlv_render_sql`（都汇到 `XmlPreviewService.preview`） |
| 是否影响 iBatis 2 链 | 否。iBatis 侧的 `<selectKey>` 早已单独装配（`SqlMapParser:205-233`、`IbatisXmlPreviewService:189-283`），本单不动 |
| 是否影响注解 `<script>` 链 | **不改**。真机 `XMLLanguageDriver` 不走 `XMLStatementBuilder`，`<script>` 里的 `selectKey` 真机同样报 Unknown element ⇒ 保持现状才对齐 |
| 是否影响 Wrapper / JPA / 日志链 | 否，与本链无关 |
| 现网是否已有用例覆盖 | 无。`src/test` 里 `selectKey` 断言全在 iBatis 侧（`IbatisXmlPreviewServiceTest:449-620`），MyBatis 侧 0 例 |

---

## 二、复现证据

| 证据 | 位置 / 读数 |
|---|---|
| 插件解析顺序（缺摘除） | `xml/XmlMapperParser.kt:96`（`XmlIncludeExpander.expand`）→ `:100`（`XmlScriptBuilder().parse(element)`）→ `:102`（`rawText = element.textContent`） |
| 抛错点 | `xml/XmlScriptBuilder.kt:42` `else -> throw XmlScriptException("Unknown element <${child.tagName}> in SQL statement.")`（`when (child.tagName)` 分支里无 `selectKey`）。引擎侧同形：`scripting/xmltags/XMLScriptBuilder.java:54-62` 的 `nodeHandlerMap` 同样没有 `selectKey`，`:94` 抛同一句——差别只在于引擎**先摘除**，所以永远走不到那一行 |
| 空结果 | `ui/XmlPreviewService.kt:180-181`（`catch (e: XmlScriptException) → emptyResult(e.message)`）→ `:531-539`（`sql = ""`, `unresolvedParams = emptyList()`） |
| 引擎顺序（硬证据） | `mybatis-3.5.19-sources.jar` → `org/apache/ibatis/builder/xml/XMLStatementBuilder.java:73-75`「// Include Fragments before parsing」；`:83`「// Parse selectKey after includes and remove them.」；`:86`「// Parse the SQL (pre: `<selectKey>` and `<include>` were parsed and removed)」；`:98` `createSqlSource`；`:126-131` `evalNodes("selectKey")` + `removeSelectKeyNodes` |
| 引擎只认直接子级 | `XNode.evalNodes`（`XNode.java:109-111`）是相对 XPath ⇒ 只命中语句元素的直接子级，故嵌套位置引擎同样报 Unknown element（与 DTD 拒绝的方向一致） |
| DTD 内容模型 | 3.5.19 jar 内 `org/apache/ibatis/builder/xml/mybatis-3-mapper.dtd:170/190/205/215/230/255/262/269/270/272/284/288/290` |
| 错误归因后缀 | `MpSqlVisualizerBundle_zh.properties:1726`（`panel.banner.renderFailed`）、`:1732`（`…Multi`）——对所有 render error 一律追加「可检查参数值或调整条件勾选后点『刷新』重试」 |
| selectKey 语句 id / order 语义 | `XMLStatementBuilder.java:137`（`id = parentId + SelectKeyGenerator.SELECT_KEY_SUFFIX`）、`SelectKeyGenerator.java:35`（`SELECT_KEY_SUFFIX = "!selectKey"`）、`XMLStatementBuilder.java:153`（`executeBefore = "BEFORE".equals(order 缺省 "AFTER")`，无位置推断） |
| 引擎恒校验 | 探针 B2：无 DOCTYPE 也报 `文档根元素 "mapper" 必须匹配 DOCTYPE 根 "null"`（`XMLMapperBuilder.java:71/83`：`new XPathParser(reader\|inputStream, true, variables, new XMLMapperEntityResolver())`，validation 恒 true） |

---

## 三、根因

1. **解析层**：插件把「语句元素 → SqlNode 树」的翻译**整段**交给了 `XmlScriptBuilder`，但引擎在两者之间还有一步
   `removeSelectKeyNodes`（把 `selectKey` 从 DOM 摘掉、单独注册成 `<insertId>!selectKey` 语句，`SelectKeyGenerator.SELECT_KEY_SUFFIX`）。缺这一步 ⇒ 合法的 `selectKey`
   落进 `parseDynamicTags` 的兜底分支。
2. **诊断层**：摘除缺失后，所有 `selectKey` 场景塌缩成同一句英文 `Unknown element <selectKey> in SQL statement.`，
   既不说位置（DTD 违规是**文档级**错误，真机报的是行/列），也不区分「你写错了（改代码）」与「我认不出（改参数）」。
3. **门禁层**：MyBatis 链 0 例 `selectKey` 用例，iBatis 侧 9 例全绿 ⇒ 这个缺口从没被断言过，改回/改坏都不会红。

> 与 L163 同族：那次把「我认不出这个 API」说成「平台不支持」；这次把「这份 mapper 结构非法、真机整份加载失败」说成
> 「参数或条件没选好，刷新重试」。共同点：**把结构性事实表述成用户可调的操作项**。

---

## 四、设计

### 4.1 方案 A（最小面）：只摘不报

`XmlMapperParser.parse` 在 include 展开后、`XmlScriptBuilder.parse` 前，把 `<insert>` / `<update>` 的**直接子级**
`selectKey` 从 DOM 摘掉，收集进 `XmlStatement.selectKeys: List<XmlSelectKey>`（新字段，默认 `emptyList()`，既有构造点零影响）。
预览只渲染主语句。

- 收益：修掉 P0（C/D 假阳性），改动集中在 1 个文件 + 1 个模型字段。
- 不足：用户报障的那个形态（A/E）依旧给「Unknown element」，文案仍是错误归因。

### 4.2 方案 B（**推荐**）：A + DTD 位置矩阵诊断

摘除规则按 1.3 的矩阵来，并且**非法位置从「静默塌缩成 Unknown element」升级为结构化诊断**：

| selectKey 所在父元素 | 处理 |
|---|---|
| 语句元素本身且语句是 `insert` / `update` | 摘除 → 收集进 `selectKeys`（引擎行为），不产生 warning |
| `sql` / `trim` / `where` / `set` / `foreach` / `choose` / `when` / `otherwise` / `if` / `select` / `delete` / `selectKey` | **降级渲染**：同样从树里摘掉，主 SQL 照常出；warning 换成可行动文案：<br>`<selectKey> 不能出现在 <sql> 片段内——MyBatis DTD 的 sql 内容模型只允许 (include\|trim\|where\|set\|foreach\|choose\|if\|bind)，真机会在加载 mapper 时整份失败（BuilderException: Error creating document instance）。请把它移到 <insert>/<update> 的直接子级。` |

- 收益：P0 + P1 一次修完；面板不再空白（用户至少能看到自己的 SQL），横幅说的是真话、指出位置、给出改法。
- 风险：降级渲染可能让用户误以为「没事」——靠 warning 的措辞与既有横幅（红字 + 可点开明细）兜住；
  「不静默丢块」的既有纪律由 warning 保证（同 iBatis `selectKeyRenderFailed.warning` 口径）。

### 4.3 方案 C（**P2 单列，本单不做**）：selectKey 子语句展示

把 `selectKeys` 体单独渲染，形态二选一：

- **C1 文本拼接**（对齐 iBatis `assembleMultiStatementSql:228-290`）：主语句在前、块注释 `-- [selectKey type=pre → keyProperty；在主语句之前执行]` + 分号收尾。
  **坑**：`IbatisXmlPreviewService` 的 KDoc 已写明「本仓 MyBatis 链没有文本级多语句先例可抄」，且执行链只认首条语句
  （`execute/SqlTypeClassifier.getFirstKeyword`、`ExecutionScriptScope.shouldExecWholeScript`）——顺序写错会把写操作判成只读。
- **C2 独立字段**（推荐）：`PreviewResult` 加 `selectKeyBlocks`，面板并列渲染，与 `countSql` / `fillClauses` 同款，不污染 `sql`。
- **C3 显示层追加**（P2 首选形态，比 C2 更省）：复用 `SqlPreviewPanelSqlView.appendCountSection:968` 的「主 SQL 之后并列追加一段」，
  只改**显示文本**，不碰 `result.sql`（执行/复制的事实源），因此不触发首语句判定的风险。

### 4.4 本单的「不静默」下限：一条 ℹ 说明（拍板 2）

合法 `selectKey` 被摘除后必须留痕，否则用户以为插件把这段 SQL 吞了。通道**已现成**：
`PreviewResult.informationalWarning`（UI-001）→ 面板 `SqlPreviewPanelResultView.kt:1021` 直接切 `ℹ` 前缀（`panel.banner.renderNote`），
不用新建 UI。文案形态（中英各一条）：

`ℹ 说明 — 已跳过 <insertId>!selectKey 子语句（order=BEFORE，在 INSERT 之前执行）；其 SQL 见源文件。`

P2 的展示块落地后，这条说明可由展示块取代。

### 4.5 模型形状（建议）

```kotlin
/** MyBatis `<selectKey>`（引擎里是独立 MappedStatement，id = `<语句id>!selectKey`）。 */
data class XmlSelectKey(
    val id: String,              // "<insertId>!selectKey"（SelectKeyGenerator.SELECT_KEY_SUFFIX）
    val keyProperty: String?,    // 回写目标，进块注释，不进参数面板
    val order: String?,          // BEFORE | AFTER（显式属性）
    val runBefore: Boolean,      // = order 字面量等于 "BEFORE"；缺省按 AFTER（引擎 `XMLStatementBuilder:153`，无位置推断）
    // 展示口径（拍板 3）：回显 order 原文 + 一句引擎语义；缺省时写「order 未写（按 AFTER）」——不照抄 iBatis 的位置推断
    val resultType: String?,
    val statementType: String?,
    val body: SqlNode,           // 复用 XmlScriptBuilder 对 selectKey 体解析
)
```

---

## 五、实施步骤

车道划分（拍板后定稿，两条并行 + 主会话收口）：

- **Lane A / `lane/selectkey-parse`（生产修复，子智能体 1）**：T2 + T3 + T1 的插件侧用例。
- **Lane B / `lane/selectkey-guard`（边界守卫，子智能体 2，纯测试）**：钉住「不许过度修」——`<script>` 链的 `selectKey`
  必须仍报 `Unknown element`（真机 `XMLLanguageDriver` 不走 `XMLStatementBuilder`，同形），以及 MyBatis 链既有语料零回归。
- **主会话收口**：T4 门禁 + 合流 + T6 记账；T5 demo 语料在合流后做（夹具进 demo 仓，非法形态只留 `src/test/resources`）。

- **T1 夹具与用例先行**：`src/test/resources/fixtures/` 落 A/B2/C/D/E/G 六个 XML 文本（取自 `tmp/repro-selectkey-include/`），
  新建 `MybatisSelectKeyPreviewTest` 覆盖 C/D（合法，必须绿）与 A/E（非法，必须给 DTD 诊断 + 主 SQL 非空）。
- **T2 解析期摘除**：`XmlMapperParser` 增加 `stripSelectKeys(element, kind, errors)`，在 `:96` 展开后、`:100` 解析前调用；
  `XmlStatement` 加 `selectKeys: List<XmlSelectKey>`（默认空表，既有构造点零影响）；`XmlScriptBuilder` **不改**（保持 `<script>` 链对齐）。
  实现注意：`selectKey` 的 `databaseId` 属性要与同 id 多方言变体的既有锚点口径一致（`XmlStatementAnchor` / `anchoredVariantDatabaseId`），
  别把 `databaseId="mysql"` 的 key SQL 挂到默认版语句上（引擎 `parseSelectKeyNodes:126-131` 是两趟按 databaseId 过滤）。
- **T3 诊断文案 + ℹ 说明**：新增 bundle key（中英各一条）：
  ① 非法位置诊断（父元素名 + 「整份 mapper 加载失败」+ 改法）；② 合法摘除后的 ℹ 说明（§4.4）。
  `XmlPreviewService` 侧保证 warning 透传 + `informationalWarning` 分档正确（`emptyResult` 只在**确实无法渲染**时使用）。
- **T4 门禁与反向验证**：见 §六。
- **T5 demo 语料**：合法形态进 demo 仓 `native-mybatis-demo/src/main/resources/mapper/SelectKeyMapper.xml`
  （**不注册进 `mybatis-config.xml`**——该文件是逐文件 `<mapper resource=…>` 注册，不注册就不会让 demo 应用启动失败）；
  A/E 非法形态只留 `src/test/resources`；跑 `Demo*` 普查确认既有计数断言不破，最后按 `demo-revision.txt` 口径升快照。
- **T6 记账**：`CHANGELOG [Unreleased]` 一条（用户可感）、`docs/变更记录.md` 一行、`docs/LESSONS.md` **L170**
  （规则：复刻引擎行为时，要复刻它的**前置摘除/预处理**，不是只复刻「解析 + 未知标签报错」这一半）。

---

## 六、验收用例

**正向（必须绿）**

| 编号 | 场景 | 断言 |
|---|---|---|
| E1 | C：`<insert>` + 直接 `<selectKey>` | `sql` 与真引擎逐字节一致（`insert into mem_member_account (ID, TENANT_ID) values (?, ?)`）；`unresolvedParams == [id, tenantId]`；`warning` 不含 `Unknown element` |
| E2 | D：`<selectKey>` 体内 `<include>` | 同 E1（片段展开不影响主语句） |
| E3 | `<update>` + `<selectKey>`（DTD 另一合法位） | 同 E1 |
| E4 | A/E：`selectKey` 在 `<sql>` 内 | `sql` **非空**且等于「去掉 selectKey 后的语句」；`unresolvedParams` 照常出；`warning` 含 `DTD`、父元素名（`sql`）与「整份 mapper 加载失败」，且**不再出现** `Unknown element <selectKey>`；`informationalWarning == false` |
| E5 | 真机对照 | `RealEngineDriver`：C/D/E3 → OK 且 `sql` 与 E1 一致；A/E → `BuilderException` + `SAXParseException`（登记为「真机也不可用」的事实基线） |
| E6 | C 的 ℹ 说明（拍板 2） | `informationalWarning == true`；`warning` 含 `!selectKey` 与 `order=BEFORE`；面板横幅走 `panel.banner.renderNote`（ℹ，不是 ⚠） |

> 横幅固定后缀「可检查参数值或调整条件勾选后点『刷新』重试」（`panel.banner.renderFailed`）对所有 ⚠ 一律追加，
> 按错误类型分档属 **P2**（随方案 C）。本单只保证 **warning 文案本身**不再错误归因（E4 钉住措辞）。

**反向（必须恰红）**

| 编号 | 反向手法 | 期望 |
|---|---|---|
| R1 | 摘掉 `stripSelectKeys` 调用（回到现状） | E1/E2/E3 **全红**（`Unknown element`） |
| R2 | 摘除放宽成「任意位置都摘、都不报」 | E4 **红**（warning 缺失 ⇒ 结构性错误被静默吞掉） |
| R3 | 摘除只按「父元素是语句元素」判、不看 `kind`（即 `<select>` 下也摘） | E4 的 select 变体**红**（`select` 下 selectKey 属 DTD 非法，必须报） |
| R4 | 把诊断文案里的父元素名写成常量 `sql` | 用 `<if>` 夹具的用例**红**（位置必须来自实际父元素） |
| R5 | 把 ℹ 说明的 `informationalWarning` 写成 `false` | E6 **红**（摘除必须留痕、且不得冒充 ⚠） |
| R6 | 顺手在 `XmlScriptBuilder` 里加 `selectKey -> Unit`（图省事） | Lane B 的 `<script>` 守卫用例**红**（注解链与引擎分叉） |

**回归**

- `./gradlew testFast`；定向 `./gradlew test --tests "*.xml.*" --tests "*.ui.XmlPreview*" --tests "*Standalone*"`；
- 重点复核 `XmlIncludeExpanderTest`（展开器未改，但摘除发生在同一 DOM）、`XmlPreviewServiceTest`、
  `StandaloneSqlSourceResolverTest:271`（iBatis 片段不报 Unknown element）、`IbatisXmlPreviewServiceTest`（9 例 selectKey 必须仍绿）；
- 全量 `./gradlew testShards` 由实施轮跑，读数逐项登记。

---

## 七、不做什么

- 不改 iBatis 2 链的任何 selectKey 行为（已过保真对照 4/4）。
- 不改注解 `<script>` 链（真机同样报 Unknown element，改了就与引擎分叉）。
- 不引入 MyBatis 依赖到 `implementation`（红线：生产依赖图仍只有 jsqlparser）；真引擎只作测试期对照。
- 不在本单做 `selectKey` 子语句的**面板展示**（方案 C，P2 单列）。
- 不动 `XmlScriptBuilder` 的 handler 表（加 `selectKey -> Unit` 会污染 `<script>` 链）。
- 不为了「不空白」而吞掉 DTD 违规（必须留 warning，R2 钉住）。

---

## 八、风险

| 风险 | 缓解 |
|---|---|
| 摘除改的是共享 DOM，`rawText`（MP 占位扫描域）随之少掉 selectKey 文本 | 与引擎一致（selectKey 不属主语句）；`TextScanDomainParityGuardTest` 回归覆盖 |
| 降级渲染让用户误判「能跑」 | warning 文案首句即「真机会整份加载失败」；E4 断言措辞 |
| demo 非法夹具被 `Demo*` 普查扫到引入红 | T5 先跑普查再落，必要时把非法夹具只留在 `src/test/resources` |
| 用户在 `<select>` 里写 selectKey（DTD 非法但看着像合法） | 矩阵里 `select` / `delete` 一并归入非法位，文案给「移到 insert/update」 |
| `PreviewResult` 加字段的向后兼容 | 带默认值，既有构造点零改动（同 `countSql`/`fillClauses` 先例） |

---

## 九、拍板记录（2026-12-11 09:58 用户「可以」）

| # | 决策点 | 拍板 | 理由（一句话） |
|---|---|---|---|
| 1 | A/E（DTD 非法位置）的处置 | **B：降级渲染主 SQL + 准确 warning** | 同族先例是「缺 include 留占位注释」而不是空面板；用户那条 select 只有一个片段坏，判死会连能看的 90% 一起吞掉 |
| 2 | selectKey 子语句展示 | **本单不做展示，只加一条 ℹ 说明**（复用 `PreviewResult.informationalWarning`，E6 钉住）；P2 用 **C3 显示层追加**（`appendCountSection` 同款） | ℹ 通道现成、零 UI 成本；不碰 `result.sql` 就不触发首语句判定（写操作被判只读的旧坑） |
| 3 | `order` 展示口径 | **回显 `order` 原文 + 一句引擎语义；缺省写「order 未写（按 AFTER）」** | `executeBefore` 是 `order 缺省 AFTER` 的确定映射，不是猜；但**不抄** iBatis 2 的「位置推断 pre/post」 |
| 4 | demo 夹具 | **合法形态进 `native-mybatis-demo` 且不注册进 `mybatis-config.xml`；A/E 非法形态只留 `src/test/resources`** | 该 config 是逐文件 `<mapper resource=…>` 注册，放文件不注册既保住 demo 可启动、又保住语料 |

**未决（P2 留档）**：展示块最终取 C3 还是 C2；块注释是否一并回显 `keyProperty`（当前倾向：回显）。

---

## 十、实施记录与读数（2026-12-11 11:1x，主会话独立复核）

**落地形态**（与 §五 车道的差异只有一处：Lane B 的两个子智能体实例先后被「流空闲看门狗 + Go server nil-deref panic」打断，最终由主会话在 `lane/selectkey-guard` 上收口提交）。

| 提交 | 内容 |
|---|---|
| `3e6eb1d29` | Lane A 生产修复：`xml/XmlSelectKey.kt`（新，125 行：`<sql>` 片段展开**前**预扫 + 语句体展开**后**摘除 + DTD 位置矩阵 + databaseId 两趟过滤 + 非法位诊断点名实际父元素）、`XmlMapperParser` 两处调用、`XmlStatement.selectKeys`、`XmlPreviewModel` 透传、`XmlPreviewService` ℹ 分档、中英 bundle 各 +12、`MybatisSelectKeyPreviewTest`（264 行，11 例）、9 个夹具 |
| `b3403087f` | Lane B 边界守卫：`MybatisSelectKeyBoundaryTest`（4 例：建树层未知元素 ×2、注解 `<script>` 链同源 + 两条对照、零回归逐字节） |
| `78ff24dae` / `4132ec032` | 依次 `--no-ff` 合入 master（与另一车道的 `T-PreviewParseOnce` 改动**零冲突**：它改 `parse` 签名/`scanIncludes`，本单只在语句循环里插两行） |

**门禁读数（主会话自跑，不引用子智能体数字）**

| 检查 | 读数 |
|---|---|
| `compileKotlin compileTestKotlin` | EXIT=0（BUILD SUCCESSFUL 29s） |
| `MybatisSelectKeyPreviewTest` + `MybatisSelectKeyBoundaryTest`（合流后 master） | **15 例 / 0 失败 / 0 错误 / 0 跳过**（11 + 4） |
| 子智能体自跑（Lane A，合流前） | `MybatisSelectKeyPreviewTest` 11/0/0/0；`xml.*` + `ui.XmlPreviewServiceTest` 474/0/0/0；`i18n.*` + `convention.*` 全绿 |
| 回归子集 `xml.*` + `ui.XmlPreview*` + `i18n.*` + `convention.*`（合流后 master） | `736 tests completed, 1 failed` —— 唯一红是 `convention.GuardSelfTestCoverageMetaGuardTest`，点名 `xml/XmlPreviewParseOnceGuardTest.kt` 未登记 `GUARD_CLASSES`。**该红来自另一车道 `0ddaf3600`**（`git show 0ddaf3600:…/GuardSelfTestCoverageMetaGuardTest.kt | grep -c XmlPreviewParseOnceGuardTest` = **0**，且本单两笔提交未触碰该文件/该类）⇒ 非 D330 引入，未越界代修。**已由该车道自行修复**：`b9d7c61cc`（登记进 GUARD_CLASSES），主会话复跑 `GuardSelfTestCoverageMetaGuardTest` = **8/0/0/0** 绿 |
| `testFast`（合流后 master，513 类快桶） | **5763 例 / 0 失败 / 0 错误 / 8 跳过**，`BUILD SUCCESSFUL` 7m18s |
| 反向验证（子智能体做，主会话复核记录） | 删掉 `XmlMapperParser` 两处 `stripSelectKeys` 调用 ⇒ 11/11 全红；按 md5 还原 ⇒ 11/11 全绿 |
| `check-changelog-entry-length.py` | 57 条 / 超限 0 / 最长 120 字 |

**与计划的偏离（均已确认合理）**

1. **`<sql>` 片段采用「展开前预扫」**：计划只写「展开后摘除」，实现补了片段侧先摘——展开会把片段子节点拷进语句，父元素由 `sql` 变成 `insert`，之后既丢不掉、诊断也会指错父元素。这是实现侧的正确补强，已写进 `XmlSelectKey` KDoc。
2. **非法位 warning 是 mapper 级**：`<sql>` 里的坏 selectKey 进 `model.errors`，因此同文件的其它语句也会带上这条 warning——与「真机整份 mapper 加载失败」的语义一致；若嫌吵需做语句级 error 归属，属另开单。
3. **E6 断言依赖默认 locale=zh**（断言中文「order 未写（按 AFTER）」），与仓内既有 15 处中文断言同款，未额外 `Locale.setDefault`。

**仍未做**

- T5 demo 语料（合法形态进 `native-mybatis-demo`、不注册 `mybatis-config`；非法形态留 `src/test/resources`）——本轮未动 demo 仓。
- P2：selectKey 展示块（C3 显示层追加）+ 横幅后缀按错误类型分档。
- 真机 runIde 走查（面板 ℹ/⚠ 两档的实际观感）。
- **未 push**：本地 master 已含两笔合流，等用户点头再推双端。
