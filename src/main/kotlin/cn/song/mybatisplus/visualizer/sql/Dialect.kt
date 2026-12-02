package cn.song.mybatisplus.visualizer.sql

import cn.song.mybatisplus.visualizer.model.LimitClause
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.util.SqlStatementSplitter

/**
 * 数据库方言 SPI（T-M5-03/F-14）。
 *
 * 方言差异点（M5 实现范围）：
 *  - 分页子句：[renderLimit]（MySQL 用 LIMIT，PostgreSQL 用 LIMIT+OFFSET，Oracle 用 FETCH）
 *  - 标识符引用：[quoteIdentifier]（MySQL 反引号，PG/Oracle 双引号；默认不引用，按需启用）
 *  - 关键字判定：[reservedWords]（T-M23.4 按方言保留字集合，[quoteIfKeyword] 只判本方言）
 *  - upsert 冲突子句：[renderUpsert]（T-M43 方言差异点第 4 项；null → 无「INSERT+后缀」原生
 *    upsert，渲染降级纯 INSERT）与 [renderUpsertStatement]（P-立项-05：整语句形态，如 H2 MERGE..KEY）
 *  - identity 包装：[renderInsertWrapper]（O-52；null → 本方言无需包装，默认）
 *
 * 新增方言：实现本接口并注册进 [DialectRegistry]（六件套：分页形态、引用符号、保留字集合、
 * 折叠方向族 [identifierFolding]、upsert 形态、测试）。
 * 验证基线（P-立项-05）：各方言输出形态经 H2 兼容模式 / SQLite 真实引擎 / 官方文档验证，
 * 详见 docs/开发计划/20260828-2000-P-立项-05-方言输出真实验证-报告.md。
 */
interface Dialect {

    /** 方言名称（与 Settings 下拉项一致）。 */
    val name: String

    /**
     * 渲染完整分页子句（含关键字，如 `LIMIT 10` / `LIMIT 10 OFFSET 5`）。
     *
     * **契约是「可追加的尾段」**：返回值拼在语句末尾（`sql + separator + renderLimit(limit)`）。
     * 表达不了「把整条语句包起来」的形态（Oracle 5.x 的 ROWNUM 子查询就是这种）——那类形态走
     * [renderWrappedLimit]，调用方**一律**经 [appendOrWrapLimit] 取产物，不自己拼尾段
     * （T-OracleLimitShape 第二步，计划册 §三-2：手拼会让「有的链包装、有的链尾段」立刻分叉）。
     *
     * @param limit 分页模型
     * @return 追加到 SQL 末尾的分页子句
     */
    fun renderLimit(limit: LimitClause): String

    /**
     * **包装形态**分页通道（T-OracleLimitShape 第二步 §三-1 / D-1）：把整条 [sql] 包进分页子查询。
     *
     * 默认 `null` = 本方言**不包装**（尾段形态够用），调用方回落 [renderLimit] 的现行为——其余 14 个
     * 方言因此**零改动、零产物变化**（D-1：接口通用、只有 [OracleDialect] 覆写；SQL Server 的
     * `OFFSET…FETCH` 与 PG 系 `LIMIT` 都是真尾段，不需要包装）。
     *
     * 覆写方（当前只有 Oracle）按「Hibernate 大版本 × 服务端版本」决定返回包装还是 null：
     * 形态决策见 [OracleLimitShape]，版本探测见 [OracleLimitShapeProbe]，生效上下文见
     * [OracleLimitShapeContext]。
     *
     * @param sql       已渲染好的语句（不含分页；可多行）
     * @param limit     分页模型
     * @param separator 包装各片段的分隔符（`\n` = 多行预览；`" "` = 压缩预览，与尾段同一口径）
     * @return 包装后的整条 SQL；null = 本方言/本次形态不包装
     */
    fun renderWrappedLimit(sql: String, limit: LimitClause, separator: String = "\n"): String? = null

    /**
     * 分页渲染**统一入口**（T-OracleLimitShape 第二步 §三-2）：先问包装通道 [renderWrappedLimit]，
     * 再回落尾段现行为 `sql + separator + renderLimit(limit)`。
     *
     * 8 处调用点（计划册 §4.1）全部走本方法——**不要**在调用点自己拼 `renderLimit`，否则
     * Oracle 会出现「一条链包装、另一条链尾段」的分叉（与 T-PreviewChainNoise 同型坑）。
     *
     * 尾段分支**逐字节等于**旧写法（不 trim、不改分隔符）：`separator` 由调用点给（多行 `\n`、
     * 压缩/模板内联 `" "`），故其余方言产物不变。
     */
    fun appendOrWrapLimit(sql: String, limit: LimitClause, separator: String = "\n"): String =
        renderWrappedLimit(sql, limit, separator) ?: (sql + separator + renderLimit(limit))

    /**
     * **尾段形态的「一行分页文本」**（D-5 载体）：`PreviewResult.paginationLimitLine` 这类
     * 「面板重渲染时把分页带回主 SQL 尾部」的载体要的正是这一段。
     *
     * 为什么单独开一个名字而不是让调用点直接调 [renderLimit]：包装形态（Oracle 5.x / 已知 ≤11g）
     * **没有「一行尾段」**，载体只能为 null、改由 `paginationLimitClause` 承载；于是「取一行尾段文本」
     * 成了一个**只在尾段形态成立**的概念，值得有个自述其边界的入口。同时它让计划册 §五-3 的静态守卫
     * 可以写死「`renderLimit(` 只出现在本文件里」——没有这个入口，`ui/XmlPreviewService.kt` 就得直接
     * 调 `renderLimit`，守卫只能给它开例外（而例外正是这类守卫烂掉的起点）。
     *
     * @param limit 分页模型
     * @return 尾段文本（如 `LIMIT 10` / `FETCH FIRST 10 ROWS ONLY`），不含前导分隔符
     */
    fun limitTailLine(limit: LimitClause): String = renderLimit(limit)

    /**
     * 标识符引用（表名/列名包裹）。
     * 默认原样返回（不引用）；需要时子类覆写（如 MySQL 反引号）。
     */
    fun quoteIdentifier(identifier: String): String = identifier

    /**
     * 本方言**可接受的标识符引号字符**集合（T-DialectQuoteWarn，`dialect_quote_mismatch` 判定用）。
     *
     * 存**开引号字符**：反引号 `` ` `` / 双引号 `"` / 方括号 `[`（方括号的闭引号 `]` 不单列）。
     * 空集 = **不做引号方言判定**（基类兜底：无方言上下文时宁可不报也不误报）。
     *
     * 各方言按**实际宽容度**给集合，不按「品牌印象」一刀切：
     *  - MySQL / MariaDB / OceanBase：仅反引号（双引号默认是字符串字面量，`ANSI_QUOTES` 下才成标识符）；
     *  - PostgreSQL / Oracle / DM / KingBase / openGauss：仅双引号；
     *  - SQL Server：方括号 + 双引号（`QUOTED_IDENTIFIER` **默认 ON**，双引号合法，判错即误报）；
     *  - SQLite / H2：双引号 + 反引号 + 方括号（两者都收多种引号）。
     *
     * **不要**用 `quoteIdentifier("x").first()` 反推——基类 `quoteIdentifier` 原样返回，
     * 反推会得到字母 `x`（而非引号）。本属性是引号方言判定的唯一事实源。
     */
    val identifierQuotes: Set<Char> get() = emptySet()

    /**
     * 本方言保留字集合（T-M23.4，小写；[quoteIfKeyword] 判定用）——
     * 按方言判定：MySQL 只判 MySQL 保留字（如 `number` 是 Oracle 保留字但 MySQL 合法：MySQL 不包）。
     */
    val reservedWords: Set<String>

    /**
     * 标识符**按需引用**（T-M23.4）：命中**本方言**保留字（大小写不敏感）→ [quoteIdentifier]
     * 包裹（符号按方言：MySQL 反引号 / PG 双引号 / SQLServer 方括号）；否则原样返回。
     *
     * 语义：引用幂等安全（被引用的词在本方言是保留字，包裹后合法）——宁可多包、不漏包；
     * 仅渲染层调用，模型层列名保持原始值（参数对照/补全/勾选匹配不受影响）。
     */
    fun quoteIfKeyword(identifier: String): String =
        if (identifier.lowercase() in reservedWords) quoteIdentifier(identifier) else identifier

    /**
     * 标识符**按名字大小写来源**引用（O-42 / T-OracleQuoteCaseSource；O-51 / T-IdentifierFoldingFamily
     * 把「单方言特判」升级为按 [identifierFolding] 折叠方向族分流）。
     *
     * 与 [quoteIfKeyword] 的差别：本方法额外知道该名字**从哪来**——同一串字符在两种来源下的
     * 「正确引用形态」可以相反。默认实现按 [identifierFolding] 分流：NONE 族逐字节等价于
     * [quoteIfKeyword]（故 MySQL / MariaDB / SQLite / SQL Server / DM 产物不变），
     * UPPER / LOWER 两族只在目录来源下加判定。
     *
     * 分流口径（条件**显式含** [IdentifierCaseSource.CATALOG]）：
     *  - CATALOG + [IdentifierFolding.UPPER]：名字是**字典里的真实名字**（自省元数据返回，未归一）。
     *    Oracle 裸标识符折叠为大写，故「含小写字母」的名字**必须加引号**才能命中；全大写才可裸写；
     *  - CATALOG + [IdentifierFolding.LOWER]：裸标识符折叠为小写，故「含大写字母」的名字**必须加引号**
     *    （以引号创建的大写名裸写后被折叠为小写 → 查不到，方向与 UPPER 族相反）；
     *  - CATALOG + [IdentifierFolding.NONE]：不折叠（或大小写不敏感匹配）→ 按名判定无意义，落 [quoteIfKeyword]；
     *  - [IdentifierCaseSource.ENTITY]：名字是**小写派生名**（`@TableName`/`@TableField` 注解值，
     *    或 camelCase → snake_case 的 [cn.song.mybatisplus.visualizer.util.NamingStrategy.toSnakeCase] 产物）
     *    ——这些正是「不带引号创建」的名字，折叠后恰好命中，**加引号反而必然失败**。
     *    故实体来源**不论族**都走既有 [quoteIfKeyword] 逐字不变（这是 C 方案「无条件收紧」被否决的依据；
     *    族判定只允许写在 CATALOG 分支里——写进默认路径会连带污染 ENTITY）。
     *
     * 未接线点（[IdentifierCaseSource.ENTITY] 默认）维持旧行为——新增重载 + 逐点接线，不改既有函数语义。
     */
    fun quoteIfNeeded(identifier: String, caseSource: IdentifierCaseSource): String =
        if (caseSource == IdentifierCaseSource.CATALOG) quoteCatalogName(identifier) else quoteIfKeyword(identifier)

    /**
     * 标识符**折叠方向族**（O-51 / T-IdentifierFoldingFamily）：本方言把裸标识符折叠到哪个方向。
     *
     * [quoteIfNeeded] 的目录来源分支按本属性分流——同一串字典名在不同族下的正确引用形态相反
     * （判据落点见 [quoteIfNeeded] 的 KDoc）：
     *  - [IdentifierFolding.UPPER]（Oracle 真库实测：`FROM dual` 命中 `DUAL`、`FROM "dual"` → ORA-00942）；
     *  - [IdentifierFolding.LOWER]（PG / KingBase 真机实测：`FROM INFORMATION_SCHEMA.TABLES` 折为小写命中、
     *    `FROM information_schema."TABLES"` → relation does not exist）；
     *  - [IdentifierFolding.NONE]（不折叠或大小写不敏感匹配 → 按名判定无意义）。
     *
     * 默认 [IdentifierFolding.NONE]（保持既有行为）。维度是**折叠方向**而非数据库品牌——DM8 实测大小写
     * 不敏感（`sys.sysobjects` / `sys."sysobjects"` / `sys."SYSOBJECTS"` 三形态均 1029 行）→ NONE，
     * 与 DBX 把 `{dameng, db2}` 归 `UPPER_FOLDING` 的口径分歧按我方实测处理（计划 §八 待验证前提 1）。
     *
     * H2 2.3.232 引擎实测裸写折为大写（与 Oracle 同族）→ **UPPER**（[H2Dialect] 覆写）；
     * SQLite / SQL Server 未实测（SQL Server 大小写取决于 collation），维持 NONE。
     */
    val identifierFolding: IdentifierFolding get() = IdentifierFolding.NONE

    /**
     * UPSERT 冲突子句（T-M43：设置里出现 = 承诺可用）。
     *
     * 返回 null → 本方言无「INSERT + 后缀」形态的原生 upsert 语法（Oracle/SQL Server/DM 的
     * 原生形态是复杂 MERGE；P-立项-05 修正：H2 的 `ON CONFLICT` 在其任何模式下都不可用），
     * 渲染方降级为纯 INSERT（保证 SQL 在本方言可执行）；非 null → 追加到 INSERT 语句末尾的冲突子句。
     *
     * 若本方言的原生 upsert 是**整语句形态**（如 H2 的 MERGE..KEY），则实现
     * [renderUpsertStatement] 并保持本方法返回 null。
     *
     * @param conflictKey    冲突键列名（原始值，实现内按需引用；MySQL 形态无冲突键列表，仍须传入用于勾选判定）
     * @param updateColumns  冲突后更新列名（原始值，不含冲突键；实现内按需引用）
     * @param caseSource     列名的大小写来源（O-51）：目录来源时按 [identifierFolding] 族引用，与 INSERT 基座
     *                       （[cn.song.mybatisplus.visualizer.model.BatchModel.renderSql]）同一判定——否则会产出
     *                       「基座加引号、后缀裸写」的半包形态（PG 族含大写目录名下后者被折叠为小写 → 列不存在）
     */
    fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource = IdentifierCaseSource.ENTITY,
    ): String? = null

    /**
     * UPSERT **整语句**形态（P-立项-05）：方言原生 upsert 非「INSERT + 后缀」结构时使用——
     * 如 H2 的 `MERGE INTO t (cols) KEY (conflict) VALUES (...)`（H2 2.3.232 引擎实证：
     * `ON CONFLICT` 后缀在任何 H2 模式均语法错误，`DO UPDATE` 仅存在于真 PostgreSQL）。
     *
     * 返回非 null → 渲染方（BatchModel UPSERT 形态）直接使用该整语句，不再渲染 INSERT 基座；
     * 默认返回 null → 走 [renderUpsert] 后缀形态（或其 null 降级纯 INSERT）。
     *
     * @param tableName   表名（原始值，实现内按需引用）
     * @param columns     全部列名（原始值，含冲突键，与 VALUES 的 `?` 顺序一致；实现内按需引用）
     * @param conflictKey 冲突键列名（原始值；必在 [columns] 内）
     * @param caseSource  列名的大小写来源（O-51）：语义同 [renderUpsert] 的同名参数
     */
    fun renderUpsertStatement(
        tableName: String,
        columns: List<String>,
        conflictKey: String,
        caseSource: IdentifierCaseSource = IdentifierCaseSource.ENTITY,
    ): String? = null

    /**
     * INSERT 的 **identity 包装**（O-52 / T-IdentityInsertWrap）：显式把值写进自增列所需的
     * 前置/后置语句（SQL Server 为 `SET IDENTITY_INSERT <t> ON/OFF`）。
     *
     * 返回 null → **本方言无需包装**（默认）——调用方按原样渲染 INSERT，
     * 故不含自增列的 INSERT 与全部非包装方言的产物**逐字节不变**。
     * 非 null → 调用方以返回值整体替换 INSERT 文本（返回值内已含 [sql] 原文）。
     *
     * **判定不在这里**：「本次 INSERT 的列清单是否含自增列」由调用方判定（自增标记只有生成侧
     * 持有：CRUD 侧 [cn.song.mybatisplus.visualizer.generator.CrudColumn.autoGenerated]、回滚侧
     * 快照登记的 identity 列），本方法只回答「本方言的包装形态长什么样」。
     *
     * 表名走 [quoteIfNeeded]（**与 INSERT 基座同一函数、同一 [caseSource]**）——包装与 INSERT
     * 里的引用形态因此一致（SQL Server 上两者是不同的语法位，引用形态不一致会指向不同对象）。
     *
     * @param tableName  表名（原始值，实现内按 [quoteIfNeeded] 引用）
     * @param sql        已渲染的 INSERT 文本（不含结尾分号）
     * @param caseSource 表名的大小写来源（O-42/O-51）：语义同 [renderUpsert] 的同名参数
     */
    fun renderInsertWrapper(
        tableName: String,
        sql: String,
        caseSource: IdentifierCaseSource = IdentifierCaseSource.ENTITY,
    ): String? = null

    /**
     * EXPLAIN 执行计划语句（M37.2 / P-立项-06 N-1）：把查询包装为本方言的 EXPLAIN 形态。
     *
     * **单一事实源已迁移到 [ExplainSupport] 表**（T-ExplainChainHardening T-ECH-02 / O-48）：
     * 本方法默认实现读表，各方言**不再逐处覆写**——此前「没覆写」同时承担「不支持」与「忘了写」
     * 两种含义，且新增方言时无从判定该不该有 EXPLAIN。支持面、输出格式与真机实证出处见
     * [ExplainSupport.entries]；渲染产物逐字节不变（模板占位符替换即旧覆写的字符串拼接，
     * `DialectExplainTest` 逐方言断言表与实现一致）。
     *
     * 返回 null → 本方言不支持（调用方按钮降级提示）。
     *
     * 被包语句的合法性由 [ExplainGate] 判定（T-ECH-01，两链同调；本方法自身不做首关键字判定——
     * 直接调用者如 MCP 链在调用点接门）。
     *
     * @param sql 不含结尾分号的查询语句
     * @return 可直接提交执行的 EXPLAIN 语句，null = 不支持
     */
    fun renderExplainStatement(sql: String): String? = ExplainSupport.render(name, sql)

    /**
     * T-ExplainDbl：幂等 EXPLAIN 包装——文本已以 EXPLAIN 关键字开头（词边界、忽略大小写）时
     * 原样返回（去首尾空白与结尾分号后），否则委托 [renderExplainStatement]。
     *
     * 根因场景：首次点击「执行计划」后包装好的 EXPLAIN 语句经执行链写入控制台文档，
     * 再点一次在已包装文本上二次加前缀 → `EXPLAIN FORMAT=JSON EXPLAIN FORMAT=JSON SELECT ...`
     * → MySQL 1064 语法错误。
     *
     * 被包语句的首关键字边界判定（T-ECH-01）**不在此处**：本方法返回 null 的语义是「方言不支持」，
     * 与「语句不可 EXPLAIN」需要不同的用户提示，故由调用方（`SqlPreviewPanel.explainSql` /
     * `SqlVisualizerExplainTool`）先经 [ExplainGate.isExplainableSource] 判定后再调用本方法。
     * **T-ECH-01 订正（独立复核旁路）**：已包装文本（幂等分支）此前**无条件**原样返回，于是
     * `EXPLAIN SELECT 1; DROP TABLE t` 这类「已包装 + 追加语句」的文本绕过调用方的门被整段交回
     * 执行链（IDE 链只有 confirmDollarRawSegments/confirmUnknownParams 两闸，没有 executeSql 的
     * DML 确认闸）——第二条 DDL 会真实执行，正是 D1=A 要堵的形态；且首条包装成功后控制台文档恰是
     * EXPLAIN 文本，用户追加一句即可命中。故已包装文本只在**单条语句**时原样返回（T-ExplainDbl
     * 防双前缀的既有价值保留），多条一律拒（fail closed）。
     * 注：不复用 [ExplainGate.isExplainableSource] 判已包装文本——它认的是被包语句首词，而
     * PG/KingBase/H2/SQLite 的已包装文本首词是包装选项（`(FORMAT JSON, VERBOSE)` 等），直接判会
     * 把合法已包装文本误拒，打掉幂等短路本身。
     */
    fun renderExplainStatementIdempotent(sql: String): String? {
        val trimmed = sql.trim().trimEnd(';').trim()
        if (ExplainGate.startsWithExplainKeyword(trimmed)) {
            if (SqlStatementSplitter.splitStripped(trimmed).size > 1) return null
            return trimmed
        }
        return renderExplainStatement(trimmed)
    }

    /**
     * DELETE 语句是否支持 `LIMIT n` 尾段（O-8 缺陷 C）：MySQL 语法族支持
     * （`DELETE FROM t WHERE ... LIMIT n`），PostgreSQL/Oracle/SQL Server 等不支持——
     * DELETE 的 `last("LIMIT n")` 尾段仅在本方言为 true 时渲染，否则静默省略
     * （与分页子句的方言渲染策略一致）。
     */
    val supportsDeleteLimit: Boolean get() = false

    /**
     * UPDATE 语句是否支持 `LIMIT n` 尾段（D305）：默认跟随 [supportsDeleteLimit]。
     *
     * **真机证据（2026-11-30；语法层判据＝对不存在的表执行，看报错是「表不存在」还是「语法错误」；
     * 语义层判据＝临时表 3 行 → `UPDATE ... LIMIT 1` → 断言只改 1 行）**：
     *
     * | 方言 | 实例 | 语法 | 语义 |
     * |---|---|---|---|
     * | MySQL | 8.4.6（DBX 20084） | 接受 | —（官方语义确定） |
     * | MariaDB | 10.11.11（测试服务器 xc3-mariadb） | 接受（对照 `FOO` → 1064） | — |
     * | DM（达梦） | DM8（DBX 20096） | 接受 | — |
     * | OceanBase | CE 4.3.5 MySQL 模式（DBX 25881） | 接受 | — |
     * | openGauss | 5.0.0（20105）、GaussDB Kernel 503.1.0（25882）、PanWeiDB A/B（26100/26101） | 接受 | **改 1 行（已验证）** |
     * | Vastbase | G100 V3.0 A（25432）/ B（25433） | 接受 | **改 1 行（已验证）** |
     * | HighGo | 6.0.1（25866） | **拒绝**（`syntax error at or near "LIMIT"`） | 不适用 |
     * | KingBase | V8（DBX 20097） | **拒绝**（同上） | 不适用 |
     * | GoldenDB | — | 未验证 | 未验证（无可用实例，环境不具备） |
     *
     * HighGo / KingBase 的拒绝同时说明「PG 派生 ⇒ 一律拒绝」不能反推整个 openGauss 族，必须逐款实测。
     * 族级推定已随本轮探针收敛：openGauss / GaussDB 两类的 [supportsDeleteLimit] 与
     * [supportsUpdateLimit] 都在同一批临时表探针里验过（读数见 [OpenGaussDialect.supportsDeleteLimit]）。
     *
     * 不做成新的 [Capability] 枚举成员——那会牵动两套 i18n 键、能力矩阵与文档表守卫，而这里的
     * 判定面与 DELETE 高度同族，独立成员收益不足以覆盖成本。
     *
     * 边界（渲染方守门，见 [cn.song.mybatisplus.visualizer.sql.SqlGenerator]）：
     *  - MySQL 单表 UPDATE 只接受 `LIMIT row_count`，**不接受** `LIMIT offset, count`；
     *  - 多表/联表 `UPDATE ... JOIN ... LIMIT` 在 MySQL 非法。
     */
    val supportsUpdateLimit: Boolean get() = supportsDeleteLimit

    /**
     * 分页子句是否**强制要求语句带 `ORDER BY`**（默认 false）。
     *
     * T-SqlServerLimitOrder（2026-10-30 真机实证）：SQL Server 的 `OFFSET … ROWS FETCH NEXT …` 语法
     * **必须**跟在 `ORDER BY` 之后，否则引擎直接报 `Incorrect syntax near '0'`。而渲染链
     * [cn.song.mybatisplus.visualizer.sql.SqlGenerator] 只在 `orderBy` 非空时才输出 ORDER BY，
     * 于是「无排序 + 分页」的预览产物在 SQL Server 上是**非法 T-SQL**。
     *
     * 旧测试没抓到，是因为 `DialectH2VerificationTest` 用 H2 的 `MODE=MSSQLServer` 跑——H2 的
     * 兼容模式**不强制**这条规则（假绿，与 T-OBExplainFormat 同型）。
     *
     * 为 true 时，渲染方在 `limit != null && orderBy 为空` 时补一个语义中性的
     * `ORDER BY (SELECT NULL)`（T-SQL 社区标准写法，表示「不指定顺序」），保证产物可执行。
     */
    val limitRequiresOrderBy: Boolean get() = false

    /**
     * R36（V46 证伪①）：**显式事务开始语句**（回放脚本的事务包裹用；不含结尾分号）。
     *
     * 语义：非 null = 本方言有「显式开启事务」的语句，回放脚本可用 `<本值>;`（前）+
     * `COMMIT;`（后）包裹；null = **本方言无显式事务开始语句**——事务随首条 DML 隐式开启，
     * 中途回退须由客户端持有同一连接/会话执行 ROLLBACK（脚本层无从表达）。此时回放脚本
     * **诚实省略**包裹，UI 禁用该选项并说明原因（不产出 `.sql` 里必然语法错误的伪包裹）。
     *
     * 边界与证据（三档，逐档标级别；核对先例照 O-9 闸门边界）：
     *  - **本机真引擎实测**（`H2 2.3.232` 六模式 REGULAR/MySQL/MariaDB/PostgreSQL/Oracle/
     *    MSSQLServer + `SQLite 3.50.3`）：两引擎均取 `BEGIN`，且**语义成立**——`BEGIN` + INSERT +
     *    `ROLLBACK` → 行不存在；同形 `COMMIT` → 行存在；对照「不开显式事务时 ROLLBACK 对自动
     *    提交行无效」。两引擎的 `START TRANSACTION` 均为语法错误（H2 报 expected
     *    SAVEPOINT/SCRIPT/SHUTDOWN），故不取。
     *  - **官方文法（族/兼容面推定）**：MySQL/MariaDB 与 OceanBase（D1=A 只接 MySQL 模式）取
     *    `START TRANSACTION`；PostgreSQL 族取 `BEGIN`（官方 `BEGIN [WORK|TRANSACTION]`），
     *    KingBase / openGauss 随族取 `BEGIN`；SQL Server 取 `BEGIN TRANSACTION`（`BEGIN TRAN` 缩写）。
     *  - **判无（保守禁用）**：Oracle——`BEGIN` 在 Oracle 是 PL/SQL 块起始，SQL Reference 无
     *    `BEGIN [TRANSACTION]` 语句形态；DM（达梦）默认 Oracle 兼容模式同形。两款均无本机引擎
     *    （DBX MCP 拒事务语句、Docker 未启）→ 依据「宁可少包，不可产出语法错误脚本」判无，
     *    真机核对后增量。
     */
    val transactionBegin: String? get() = null
}

/**
 * 标识符名字的**大小写来源**（O-42 / T-OracleQuoteCaseSource）：[Dialect.quoteIfNeeded] 的分流依据。
 *
 * 引用判定需要它，是因为同一串字符在两种来源下的正确形态可能相反——Oracle 把裸标识符折叠为
 * 大写，于是「字典里含小写字母的真实名字」必须加引号才命中，而「以裸写创建的小写派生名」
 * 恰恰不能加引号。
 *
 * 判据落点（实测定位，非计划初稿所写）：目录来源的**唯一**入口是
 * [cn.song.mybatisplus.visualizer.database.DbTableSpecAdapter.toSpec]（`das.name` / `col.name`
 * 直取自省元数据）；实体来源经 [cn.song.mybatisplus.visualizer.psi.EntityResolver] 产出
 * `ColumnInfo`（`:103`/`:109`/`:151`/`:502` 走 `NamingStrategy.toSnakeCase`），再由
 * `GenerateCrudSqlFromEntityAction.entitySpec` 的 `toCrudSpec()`（`:129`）适配进
 * [cn.song.mybatisplus.visualizer.generator.CrudTableSpec]——该路径**逐字不变**。
 */
enum class IdentifierCaseSource {
    /** 目录来源：自省元数据（DbTable/DasTable）返回的**字典真实名字**，未做大小写归一。 */
    CATALOG,

    /** 实体来源：注解值或 camelCase → snake_case 的**小写派生名**（也是默认值，保持既有行为）。 */
    ENTITY,
}

/**
 * 标识符**折叠方向族**（O-51 / T-IdentifierFoldingFamily）：[Dialect.quoteIfNeeded] 的目录来源分流依据。
 *
 * 与 [IdentifierCaseSource] 正交——后者说「名字从哪来」，本枚举说「本方言把裸标识符折到哪个方向」；
 * 二者相乘才决定引用形态：同一串字典名在 UPPER 族要「含小写即包」，在 LOWER 族要「含大写即包」，
 * 在 NONE 族则不判。
 *
 * 归属依据（真机/引擎实测，2026-09-22）：
 *  - [UPPER] Oracle（DBX MCP 只读通道）：`SELECT COUNT(*) FROM dual` → 1（裸写折为大写命中）、
 *    `FROM "dual"` → `ORA-00942`；H2 2.3.232（引擎级对照实验，见
 *    `DialectH2VerificationTest.标识符折叠方向_H2引擎实测对照`）：引号创建的 `"fold_lower"` 裸写
 *    访问失败（引擎折为 `FOLD_LOWER`）、引号创建的 `"FOLD_UPPER"` 裸写命中 → 折为大写；
 *  - [LOWER] PostgreSQL / KingBase：`SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES` → 366 / 492 行
 *    （裸写折为小写命中小写字典名）、`FROM information_schema."TABLES"` → `relation ... does not exist`
 *    （引号保留原样 → 大写名不存在）；
 *  - [NONE] MySQL / MariaDB / SQLite / SQL Server / DM：DM8 实测三形态同命中（大小写不敏感）。
 */
enum class IdentifierFolding {
    /** 裸标识符折叠为**大写**（Oracle / H2）：字典名含小写字母时必须加引号。 */
    UPPER,

    /** 裸标识符折叠为**小写**（PostgreSQL / KingBase）：字典名含大写字母时必须加引号。 */
    LOWER,

    /** 不折叠（或大小写不敏感匹配）：目录名按名判定无意义，逐字走 [Dialect.quoteIfKeyword]。 */
    NONE,
}

/**
 * 目录来源名字的按族引用（O-51）：[Dialect.identifierFolding] 决定「哪种大小写形态必须加引号」。
 *
 * 不满足折叠命中条件时落回 [Dialect.quoteIfKeyword]——**保留字命中即包的既有行为不变**
 * （Oracle 的 `NUMBER` / `LEVEL`、PG 的 `table` 等仍包）。
 */
private fun Dialect.quoteCatalogName(identifier: String): String = when (identifierFolding) {
    IdentifierFolding.UPPER ->
        if (identifier.any { it.isLowerCase() }) quoteIdentifier(identifier) else quoteIfKeyword(identifier)

    IdentifierFolding.LOWER ->
        if (identifier.any { it.isUpperCase() }) quoteIdentifier(identifier) else quoteIfKeyword(identifier)

    IdentifierFolding.NONE -> quoteIfKeyword(identifier)
}

/**
 * T-ExplainDbl：判断语句是否已以 EXPLAIN 关键字开头——实现已迁至 [ExplainGate.startsWithExplainKeyword]
 * （T-ECH-01 把两处词法边界判定收口一处），此处不再保留第二份实现。
 */

/**
 * 共享渲染辅助：MySQL 形态 `LIMIT [offset,] count`（无 offset 时 `LIMIT count`）。
 * 供 MySQL / MariaDB / DM 复用。
 */
private fun renderMySqlStyleLimit(limit: LimitClause): String {
    val offsetPart = if (limit.offset != null) "${renderLimitValue(limit.offset)}, " else ""
    return "LIMIT $offsetPart${renderLimitValue(limit.count)}"
}

/**
 * 共享渲染辅助：PostgreSQL 形态 `LIMIT {count} OFFSET {offset}`（无 offset 时仅 `LIMIT {count}`）。
 * 供 PostgreSQL / H2 / SQLite / KingBase 复用。
 */
private fun renderPgStyleLimit(limit: LimitClause): String {
    val offsetPart = if (limit.offset != null) " OFFSET ${renderLimitValue(limit.offset)}" else ""
    return "LIMIT ${renderLimitValue(limit.count)}$offsetPart"
}

/**
 * 共享渲染辅助：Oracle 形态 `OFFSET n ROWS FETCH NEXT m ROWS ONLY`（无 offset 时 `FETCH FIRST`）。
 * 供 Oracle / PolarDB（Oracle 兼容版）/ 神通 Oscar / 崖山 YashanDB 复用（T-DomesticDialects
 * 自 OracleDialect 内联体抽取，产物逐字节不变）。
 */
private fun renderOracleStyleLimit(limit: LimitClause): String = if (limit.offset != null) {
    "OFFSET ${renderLimitValue(limit.offset)} ROWS FETCH NEXT ${renderLimitValue(limit.count)} ROWS ONLY"
} else {
    "FETCH FIRST ${renderLimitValue(limit.count)} ROWS ONLY"
}

/** T-M29-03：分页子句数值渲染——字面量原样、运行时值 `?`（service.page 的 pageNum/pageSize 变量）。 */
private fun renderLimitValue(value: SqlValue): String = when (value) {
    is SqlValue.Literal -> value.raw
    is SqlValue.Placeholder -> "?"
}

/**
 * 共享渲染辅助：MySQL 形态 `ON DUPLICATE KEY UPDATE col = VALUES(col), ...`。
 * 供 MySQL / MariaDB 复用（VALUES() 对 5.7~8.0+/MariaDB 全版本可用）。
 *
 * O-51：列名引用走 [Dialect.quoteIfNeeded]（而非裸 [Dialect.quoteIfKeyword]），与 INSERT 基座同一判定；
 * MySQL / MariaDB 为 NONE 族，实体/目录来源产物逐字节不变。
 *
 * T-DialectXcFamily（O-63）扩员：OceanBase（MySQL 模式）与 openGauss 也以本形态为原生 upsert——
 * 前者为 MySQL 兼容面（官方《与 MySQL 兼容性对比》+《唯一键冲突》）；后者**真机实证**仅本形态可用
 * （openGauss 5.0.0：`ON DUPLICATE KEY UPDATE` 解析通过、PG 的 `ON CONFLICT` 语法错误，2026-09-23
 * DBX 只读通道）——「PG 族=ON CONFLICT」的族推定在 openGauss 不成立（详见 [OpenGaussDialect]）。
 */
private fun Dialect.renderMySqlStyleUpsert(
    updateColumns: List<String>,
    caseSource: IdentifierCaseSource,
): String = "ON DUPLICATE KEY UPDATE " +
    updateColumns.joinToString(", ") { "${quoteIfNeeded(it, caseSource)} = VALUES(${quoteIfNeeded(it, caseSource)})" }

/**
 * 共享 upsert 辅助：PostgreSQL 形态 `ON CONFLICT (pk) DO UPDATE SET col = EXCLUDED.col, ...`。
 * 供 PostgreSQL / H2 / SQLite / KingBase 复用。
 *
 * O-51：列名引用走 [Dialect.quoteIfNeeded]——PG 族（LOWER）目录来源含大写时必须加引号，否则会产出
 * 「基座加引号、后缀裸写」的半包形态：`INSERT INTO "Issue_New" ("Id") ... ON CONFLICT (Id) DO UPDATE
 * SET Id = EXCLUDED.Id` 里的裸写 `Id` 被折叠为小写 → 列不存在。SQLite 为 NONE 族，产物逐字节不变。
 */
private fun Dialect.renderPgStyleUpsert(
    conflictKey: String,
    updateColumns: List<String>,
    caseSource: IdentifierCaseSource,
): String =
    "ON CONFLICT (${quoteIfNeeded(conflictKey, caseSource)}) DO UPDATE SET " +
        updateColumns.joinToString(", ") {
            "${quoteIfNeeded(it, caseSource)} = EXCLUDED.${quoteIfNeeded(it, caseSource)}"
        }

/**
 * MySQL 方言：`LIMIT [offset,] count`。
 *
 * 验证来源（P-立项-05）：分页/引用/UPSERT 经 H2 MySQL 兼容模式实测（`DialectH2VerificationTest`，
 * `LIMIT 5, 10` / 反引号 / `ON DUPLICATE KEY UPDATE ... VALUES()` 全通过）；
 * 保留字 [MYSQL_RESERVED] 为 MySQL 8.0 官方保留字（R）全量。
 */
object MySqlDialect : Dialect {
    override val name: String = "MySQL"

    /** R36：MySQL 官方 `START TRANSACTION`（`BEGIN` 亦可，取无歧义的长形态；见 [transactionBegin]）。 */
    override val transactionBegin: String = "START TRANSACTION"

    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    override val supportsDeleteLimit: Boolean = true

    override fun quoteIdentifier(identifier: String): String = "`$identifier`"

    override val identifierQuotes: Set<Char> = setOf('`')

    override val reservedWords: Set<String> = MYSQL_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * PostgreSQL 方言：`LIMIT count OFFSET offset`。
 *
 * 验证来源（P-立项-05）：分页/引用经 H2 PostgreSQL 兼容模式实测（`DialectH2VerificationTest`）；
 * 保留字 [PG_RESERVED] 为 PG 官方附录全量（含 reserved (can be function or type name) 类别，
 * 原集合漏 binary/isnull/notnull 等 7 词已补）；UPSERT `ON CONFLICT (k) DO UPDATE SET col =
 * EXCLUDED.col` 为 PG 9.5+ 官方文法（真 PG 验证在 Docker 测试，本机 H2 不支持 DO UPDATE 无法模拟）。
 */
object PostgreSQLDialect : Dialect {
    override val name: String = "PostgreSQL"

    /** R36：PG 官方 `BEGIN [WORK|TRANSACTION]`（见 [transactionBegin]）。 */
    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    /**
     * O-51：PG 裸标识符**折叠为小写**，故目录来源（字典真实名字）按「含大写字母即加引号」判定
     * ——以引号创建的大写名裸写后被折叠为小写 → 查不到。
     *
     * 真机依据（DBX MCP 只读实测，2026-09-22）：`SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES`
     * → 366 行（裸写折为小写，命中小写字典名）；`FROM information_schema."tables"` → 366 行；
     * `FROM information_schema."TABLES"` → `relation "information_schema.TABLES" does not exist`。
     */
    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    override val reservedWords: Set<String> = PG_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderPgStyleUpsert(conflictKey, updateColumns, caseSource)
}

/**
 * Oracle 方言（12c+）：`OFFSET n ROWS FETCH NEXT m ROWS ONLY`（无 offset 时 `FETCH FIRST m ROWS ONLY`）。
 *
 * 验证来源（P-立项-05）：分页/引用经 H2 Oracle 兼容模式实测（`DialectH2VerificationTest`）；
 * 保留字 [ORACLE_RESERVED] 为 Oracle 官方保留字全量；UPSERT 无原生简洁形态
 * （官方仅 MERGE INTO）→ null 降级纯 INSERT。
 *
 * **分页形态的版本边界（T-OracleLimitShape，真机依据）**：Hibernate **5.x 对 Oracle 一律用 ROWNUM 包装**
 * ——包括 `Oracle12cDialect`（hibernate-core 5.6.4 的 `LimitHandler` 实跑：max only →
 * `select * from ( <sql> ) where rownum <= ?`；offset + max → `select * from ( select row_.*,
 * rownum rownum_ from ( <sql> ) row_ … ) where rownum_ > ?`），**从不输出 `FETCH FIRST`**；
 * 只有 **6.x** 的 `OracleDialect`（12c+）才用 `OFFSET…FETCH`。故本类渲染形态对应 **12c+ 语法**，
 * 与 5.x 真机**语义等价但不同形**，且 **11g 及以前不支持**。
 *
 * **第二步（T-OracleLimitShape 契约扩展）已落**：[renderWrappedLimit] 按 [OracleLimitShapeContext] 里
 * 的形态档输出 ROWNUM 包装（5.x 或已知 ≤11g 时），未探测到形态则返回 null → [appendOrWrapLimit] 回落
 * 本类的 `FETCH` 尾段（D-3：探测不到不猜 ROWNUM），预览侧 `oracleLimitShapeWarning` 的信息级提示照旧。
 */
object OracleDialect : Dialect {
    override val name: String = "Oracle"

    /**
     * R36 判无（**显式声明**，非遗漏）：`BEGIN` 在 Oracle 是 PL/SQL 块起始而非事务语句，
     * SQL Reference 无 `BEGIN [TRANSACTION]` 形态——脚本里写 `BEGIN;` 必语法错误，
     * 故回放脚本不包裹、UI 禁用该选项（[transactionBegin] 三档证据见接口 KDoc）。
     */
    override val transactionBegin: String? = null

    override fun renderLimit(limit: LimitClause): String = renderOracleStyleLimit(limit)

    /**
     * T-OracleLimitShape 第二步：ROWNUM 包装通道（形态由 [OracleLimitShapeContext] 决定）。
     *
     * 形态取自 hibernate-core **5.6.4** `LimitHandler` 的实测产物（计划册 §一；探针
     * `tmp/oracle-limit-probe/` 可复跑）——**与真机同形**是这一步的唯一目的：
     *
     * | 档 | 5.6.4 产物（下方为本类输出，仅大小写/换行不同） |
     * |---|---|
     * | max only | `select * from ( <sql> ) where rownum <= ?` |
     * | offset + max | `select * from ( select row_.*, rownum rownum_ from ( <sql> ) row_ where rownum <= ? ) where rownum_ > ?` |
     *
     * **字面量内联、非字面量 `?`**（与 `Pageable`/`page` 的占位口径一致，见 [renderLimitValue]）：
     * 双层包装的内层界是 Hibernate 的 `offset + max`（`bindLimitParameters` 先绑合成值、再绑 offset）——
     * 两个实参都是字面量时直接算成 `rownum <= 20`，任一是占位符时输出 `?`（参数行按 `?` 出现序对齐，
     * 「内层 `?` 实为 offset+count」这一差异已在计划册 §七 登记，**不假装与真机逐字一致**）。
     *
     * `offset` 缺省或字面量 ≤ 0 → 单层（Hibernate 的 `RowSelection#getFirstRow() > 0` 判据）；
     * 占位符 offset 判不出正负 → 双层（否则 `?` 个数与上游登记的参数对不上）。
     */
    override fun renderWrappedLimit(sql: String, limit: LimitClause, separator: String): String? {
        if (!OracleLimitShapeContext.current().usesRownumWrapper) return null
        val offsetValue = limit.offset
        val offsetLiteral = (offsetValue as? SqlValue.Literal)?.raw?.trim()?.toLongOrNull()
        if (offsetValue == null || (offsetLiteral != null && offsetLiteral <= 0)) {
            return "SELECT * FROM ($separator$sql$separator) WHERE ROWNUM <= ${renderLimitValue(limit.count)}"
        }
        val inclusiveBound = when {
            offsetLiteral == null -> "?" // 占位符 offset：内层界是 offset+count，静态不可算
            else -> (limit.count as? SqlValue.Literal)?.raw?.trim()?.toLongOrNull()
                ?.let { (offsetLiteral + it).toString() } ?: "?"
        }
        return "SELECT * FROM (${separator}SELECT row_.*, ROWNUM rownum_ FROM ($separator$sql$separator) row_" +
            " WHERE ROWNUM <= $inclusiveBound$separator) WHERE rownum_ > ${renderLimitValue(offsetValue)}"
    }

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    /**
     * O-42 的「含小写字母即加引号」规则自 O-51 起由基类按族实现（[Dialect.quoteIfNeeded]），
     * 本类**不再覆写**该方法——只声明族归属，判据落在 `IdentifierFolding.UPPER` 分支。
     *
     * 真库依据（Oracle Free 23 / FREEPDB1，DBX MCP 实测）：
     *  - `SELECT COUNT(*) FROM dbx_test.issue_new` → `ORA-00942: table or view "DBX_TEST"."ISSUE_NEW"
     *    does not exist`（裸写折叠成大写，命不中以引号创建的小写表）；
     *  - `SELECT COUNT(*) FROM dbx_test."issue_new"` → 成功（100 行）；
     *  - `SELECT COUNT(*) FROM dual` → 1，`FROM "dual"` → `ORA-00942`（裸写折叠为 DUAL）。
     */
    override val identifierFolding: IdentifierFolding = IdentifierFolding.UPPER

    override val reservedWords: Set<String> = ORACLE_RESERVED
}

/**
 * SQL Server 方言（2012+）：`OFFSET {offset|0} ROWS FETCH NEXT {count} ROWS ONLY`。
 *
 * 依据：T-M22-03，同 MyBatis-Plus SqlServerDialect 的 2012+ OFFSET/FETCH 语法，
 * 无 offset 时按 0 渲染。标识符引用方括号 `[x]`。
 * 验证来源（P-立项-05）：分页/引用经 H2 MSSQLServer 兼容模式实测（`DialectH2VerificationTest`）。
 */
object SqlServerDialect : Dialect {
    override val name: String = "SQL Server"

    /** R36：T-SQL 官方 `BEGIN TRANSACTION`（缩写 `BEGIN TRAN`；见 [transactionBegin]）。 */
    override val transactionBegin: String = "BEGIN TRANSACTION"

    override fun renderLimit(limit: LimitClause): String =
        "OFFSET ${renderLimitValue(limit.offset ?: SqlValue.Literal("0"))} ROWS FETCH NEXT ${renderLimitValue(limit.count)} ROWS ONLY"

    /**
     * T-SqlServerLimitOrder：`OFFSET … FETCH` 必须跟在 `ORDER BY` 之后（真机实证，2026-10-30）。
     * 引擎原文：无 ORDER BY 的 `SELECT … OFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY`
     * → `Incorrect syntax near '0'.`；补 `ORDER BY (SELECT NULL)` 后正常返回。
     */
    override val limitRequiresOrderBy: Boolean = true

    override fun quoteIdentifier(identifier: String): String = "[$identifier]"

    /** T-DialectQuoteWarn：`QUOTED_IDENTIFIER` 默认 ON → 方括号与双引号都合法（判双引号错即误报）。 */
    override val identifierQuotes: Set<Char> = setOf('[', '"')

    override val reservedWords: Set<String> = SQLSERVER_RESERVED

    /**
     * O-52 / T-IdentityInsertWrap：SQL Server 拒绝向 identity 列显式写值（错误 544
     * `Cannot insert explicit value for identity column in table ... when IDENTITY_INSERT is set to OFF`），
     * 必须先 `SET IDENTITY_INSERT <表> ON`，语句结束后 OFF。
     *
     * 该开关是**会话级**且同一时刻每会话只能有一个表为 ON，故包装必须**逐条 INSERT 成对**出现
     * （多条 INSERT 合批时不能只在整段首尾各包一次）。
     *
     * 表名与 INSERT 基座共用 [quoteIfNeeded]（同一 [caseSource]）——`SET IDENTITY_INSERT` 的目标位
     * 与 `INSERT INTO` 的目标位是两处独立语法位，引用形态不一致会指向不同对象。
     * **未真机验证**：本环境无 SQL Server 实例（DBX MCP 在册连接无 sqlserver 类型），形态取自
     * DBX `d715b16b` 同款实现与 T-SQL 文法；真机端到端登记为环境受限未验证。
     */
    override fun renderInsertWrapper(
        tableName: String,
        sql: String,
        caseSource: IdentifierCaseSource,
    ): String = identityInsertWrapper(tableName, sql, caseSource)
}

/**
 * identity 包装的**共用形态**（SQL Server 与 DM8 逐字符相同）：`SET IDENTITY_INSERT <表> ON;` +
 * INSERT + `SET IDENTITY_INSERT <表> OFF;`。
 *
 * 抽成一处而非两处复写：两库语法位与关键字逐字相同（DM8 的报错文案本身就点名 `SET IDENTITY_INSERT`），
 * 复写会让「改一处忘一处」的形态差异无人发现。
 *
 * **真机证据（2026-09-23，DM8）**：DM8 对「显式给自增列赋值」的拒绝与 SQL Server 同形——
 * `dm.jdbc.driver.DMException: 仅当指定列列表，且SET IDENTITY_INSERT为ON时，才能对自增列赋值`
 * （vendorCode -2723）；加本包装后同一语句实测**成功**（`SET … ON` → INSERT 影响 1 行 → `SET … OFF`），
 * 且「不指定自增列」的 INSERT 无需包装即可成功（对照）。SQL Server 侧仍无真机实例（形态取自 DBX 同款
 * 实现与 T-SQL 文法），故本函数的**共用形态在 DM8 上已真机验证、SQL Server 上仍未验**。
 */
private fun Dialect.identityInsertWrapper(
    tableName: String,
    sql: String,
    caseSource: IdentifierCaseSource,
): String {
    val ref = quoteIfNeeded(tableName, caseSource)
    return "SET IDENTITY_INSERT $ref ON;\n$sql\nSET IDENTITY_INSERT $ref OFF;"
}

/**
 * H2 方言：`LIMIT {count} OFFSET {offset}`（无 offset 时仅 `LIMIT {count}`）。
 *
 * 标识符引用双引号 `"x"`。
 *
 * 验证来源（P-立项-05，移除原「≈PG 关键字」假设性标注）：
 *  - 分页/引用：H2 2.3.232 引擎实测（`DialectH2VerificationTest` regular 模式 TC-01~08 全通过）；
 *  - 保留字：H2 官方关键字表全量（[H2_RESERVED]），引擎实测核对（原 PG 集合缺
 *    key/value/values/day/year/interval/row/if/minus/qualify/rownum/top 等 20+ 词，裸用即语法错误）；
 *  - upsert：H2 原生形态为整语句 `MERGE INTO t (cols) KEY (conflict) VALUES (...)`
 *    （[renderUpsertStatement]）——`ON CONFLICT` 在 H2 任何模式均语法错误（引擎实证），
 *    原 `ON CONFLICT (k) DO UPDATE SET ...` 后缀输出已删除。
 */
object H2Dialect : Dialect {
    override val name: String = "H2"

    /** R36：H2 2.3.232 六模式（含 MySQL/PG/Oracle/MSSQLServer 兼容模式）引擎实测取 `BEGIN`。 */
    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    /** T-DialectQuoteWarn：H2 收双引号 / 反引号 / 方括号三种标识符引号（引擎宽容）。 */
    override val identifierQuotes: Set<Char> = setOf('"', '`', '[')

    /**
     * O-51：H2 裸标识符**折叠为大写**（与 Oracle 同族）→ UPPER 族，目录来源的字典名
     * 「含小写字母即加引号」。
     *
     * 引擎级对照实验依据（H2 2.3.232 REGULAR，`DialectH2VerificationTest.标识符折叠方向_H2引擎实测对照`
     * 逐次复现）：引号创建的 `"fold_lower"` **裸写**访问失败（引擎折为 `FOLD_LOWER` 去找，
     * `Table "FOLD_LOWER" not found`）、引号创建的 `"FOLD_UPPER"` 裸写命中 → 折为大写。
     * 此前归 NONE（按「其余方言」继承默认）与实测相反，本轮按实测订正——NONE 下带引号创建的小写
     * 字典名会被裸写 → 折叠为大写 → 对象不存在。
     */
    override val identifierFolding: IdentifierFolding = IdentifierFolding.UPPER

    override val reservedWords: Set<String> = H2_RESERVED

    override fun renderUpsertStatement(
        tableName: String,
        columns: List<String>,
        conflictKey: String,
        caseSource: IdentifierCaseSource,
    ): String? {
        val cols = columns.joinToString(", ") { quoteIfNeeded(it, caseSource) }
        return "MERGE INTO ${quoteIfNeeded(tableName, caseSource)} ($cols) KEY (${quoteIfNeeded(conflictKey, caseSource)}) " +
            "VALUES (${columns.joinToString(", ") { "?" }})"
    }
}

/**
 * SQLite 方言：同 H2 的 `LIMIT {count} OFFSET {offset}`。
 *
 * 依据：T-M22-03，SQLite 原生支持 `LIMIT count OFFSET offset`。标识符引用双引号 `"x"`。
 */
object SqliteDialect : Dialect {
    override val name: String = "SQLite"

    /** R36：SQLite 3.50.3 引擎实测取 `BEGIN`（`START TRANSACTION` 语法错误）。 */
    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    /** T-DialectQuoteWarn：SQLite 收双引号 / 反引号 / 方括号三种标识符引号（官方文法宽容）。 */
    override val identifierQuotes: Set<Char> = setOf('"', '`', '[')

    override val reservedWords: Set<String> = SQLITE_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderPgStyleUpsert(conflictKey, updateColumns, caseSource)
}

/**
 * MariaDB 方言：同 MySQL 的 `LIMIT [offset,] count`。
 *
 * 标识符引用反引号。关键字判定：[MARIA_RESERVED]（P-立项-05 移除原「= MySQL 集合」假设——
 * MariaDB 官方保留字含 except/intersect/binary/offset/returning 等 MySQL 8.0 非保留词，
 * 裸用作列名在 MariaDB 语法错误）。
 *
 * 验证来源：分页/引用/UPSERT 形态经 H2 MariaDB 兼容模式实测（`DialectH2VerificationTest`）；
 * 保留字集合为 MariaDB 官方保留字全量（mariadb.com/kb/en/reserved-words/ 逐词核对）。
 */
object MariaDbDialect : Dialect {
    override val name: String = "MariaDB"

    /** R36：MariaDB 同 MySQL 官方 `START TRANSACTION`（见 [transactionBegin]）。 */
    override val transactionBegin: String = "START TRANSACTION"

    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    override val supportsDeleteLimit: Boolean = true

    override fun quoteIdentifier(identifier: String): String = "`$identifier`"

    override val identifierQuotes: Set<Char> = setOf('`')

    override val reservedWords: Set<String> = MARIA_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * DM（达梦）方言：同 MySQL 的 `LIMIT [offset,] count`。
 *
 * 标识符引用双引号 `"x"`。关键字判定：[DM_RESERVED]（P-立项-05 移除原「≈Oracle 集合」假设——
 * 达梦官方附录 1 保留字与 Oracle 双向差异大：DM 额外保留 top/section/domain/identity/if/int/
 * index/array 等（Oracle 集合漏包）；Oracle 保留的 number/size/level/raw 等 DM 仅关键字
 * （错包后双引号大小写敏感易失配））。
 * upsert：无原生简洁形态（DM 官方仅支持 MERGE INTO 复杂形态，ON CONFLICT/ON DUPLICATE KEY
 * UPDATE 均不支持——官方文档证实）→ 默认 null 降级纯 INSERT。
 *
 * 验证来源：达梦官方文档（eco.dameng.com《DM8 SQL 语言使用手册》分页文法 + 附录 1 保留字 +
 * FAQ），真实环境验证待后续（`DialectDockerVerificationTest` 无 DM 容器，需用户侧执行）。
 */
object DmDialect : Dialect {
    override val name: String = "DM（达梦）"

    /**
     * R36 判无（**显式声明**，保守）：DM 默认 Oracle 兼容模式，`BEGIN` 为块起始；
     * 本机无 DM 引擎（DBX MCP 拒事务语句、Docker 未启）不可实测 → 依据「宁可少包，
     * 不可产出语法错误脚本」判无，真机核对后增量（见 [transactionBegin]）。
     */
    override val transactionBegin: String? = null

    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    override val supportsDeleteLimit: Boolean = true

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    /**
     * **DM8 需要 identity 包装（2026-09-23 真机实测新增，原默认「不包装」是缺陷）**。
     *
     * 该默认值此前是**无证据的保守选择**（O-52 计划 §五-3 明写「DBX 有 DM 实现，但我方无 DM identity
     * 真机证据 → 默认不给 DM 造包装，不照抄；若 §五-3 证伪为需要，另立增量」）。本轮按该条真机复核，
     * 结论是**证伪为需要**：DM8 对显式给自增列赋值的拒绝与 SQL Server 同形——
     * `dm.jdbc.driver.DMException: 仅当指定列列表，且SET IDENTITY_INSERT为ON时，才能对自增列赋值`
     * （vendorCode -2723，库 `DBX_TEST` 表 `T_AUTOINC_7658`，自增列 `ID`）。
     * 故 DM 与 SQL Server 一样走 [identityInsertWrapper]（两库语法逐字相同，实测通过）。
     *
     * **真机读数**：同一 INSERT 不加包装 → 报上述异常；加 `SET IDENTITY_INSERT … ON/OFF` 成对包装 →
     * `SET ON` 无影响行、INSERT **影响 1 行**、`SET OFF` 无影响行（探针行随后按 ID 删除并复验为 0 行，
     * 未留残留）；对照：**不指定**自增列的 INSERT 无需包装即成功（即包装只在自增列被勾回时需要）。
     */
    override fun renderInsertWrapper(
        tableName: String,
        sql: String,
        caseSource: IdentifierCaseSource,
    ): String = identityInsertWrapper(tableName, sql, caseSource)

    override val reservedWords: Set<String> = DM_RESERVED
}

/**
 * KingBase（人大金仓）方言：同 PostgreSQL 的 `LIMIT {count} OFFSET {offset}`。
 *
 * 标识符引用双引号 `"x"`。关键字判定：[KINGBASE_RESERVED]（P-立项-05 移除原「≈PG 集合」
 * 假设——金仓 V9 官方保留字含 PG 没有的 auto_increment/binary/collation/ilike/minus/nvl/
 * online/rowid/rownum/synonym/top 等，裸用作列名在金仓语法错误）。
 * upsert：同 PG 的 `ON CONFLICT` 形态——金仓官方 INSERT 文法含 on_conflict_clause，
 * 官方示例即 `ON CONFLICT (did) DO UPDATE SET dname = EXCLUDED.dname`。
 *
 * 验证来源：金仓官方文档（help.kingbase.com.cn V8/V9《SQL 语句:INSERT》+《SQL保留字和关键字》
 * 章节 22），真实环境验证待后续。
 */
object KingBaseDialect : Dialect {
    override val name: String = "KingBase（人大金仓）"

    /** R36：金仓 PG 族兼容，取 PG 形态 `BEGIN`（文档级/族推定，见 [transactionBegin]）。 */
    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    /**
     * O-51：金仓与 PG 同折叠方向（裸标识符折叠为小写）→ LOWER 族。
     *
     * 真机依据（KingbaseES V8，DBX MCP 只读实测，2026-09-22）：`SELECT COUNT(*) FROM
     * INFORMATION_SCHEMA.TABLES` → 492 行（裸写折为小写命中）；`FROM information_schema."TABLES"`
     * → `kb: relation "information_schema.TABLES" does not exist`。此前为「按 PG 兼容推断」，
     * 本轮实测证实（计划 §八 待验证前提 2 已可升级为已证实）。
     */
    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    override val reservedWords: Set<String> = KINGBASE_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderPgStyleUpsert(conflictKey, updateColumns, caseSource)
}

/**
 * OceanBase（MySQL 模式）方言（T-DialectXcFamily / O-63）：同 MySQL 的 `LIMIT [offset,] count`。
 *
 * 标识符引用反引号 `` `x` ``。upsert 同 MySQL 的 `ON DUPLICATE KEY UPDATE ... VALUES()` 形态。
 * D1=A 定案：**只接 MySQL 模式**（主流装机面），Oracle 模式不做。
 *
 * **验证来源（社区镜像引擎级实证，2026-10-30）**：OceanBase CE 4.3.5.6
 * （`ob_compatibility_mode=MYSQL`，`oceanbase/oceanbase-ce:4.3.5-lts`，部署于测试服务器 25881）逐项实测：
 *  - 分页：`LIMIT 2,2` → 跳过 2 取 2、`LIMIT 2 OFFSET 1` → 同结果（**5 行源区分性探针**，非单行源假绿）；
 *  - 引号：反引号可用（`` SELECT 1 AS `x` `` 列名 x）；
 *  - upsert：`ON DUPLICATE KEY UPDATE` 生效（`ROW_COUNT()` 1/2/0）；`ON CONFLICT DO UPDATE` →
 *    ERROR 1064（PG 语法被拒，与本方言 MySQL 兼容面一致）；
 *  - DELETE LIMIT：`DELETE … LIMIT 1` 真删 1 行 → [supportsDeleteLimit] true 成立；
 *  - 事务：`START TRANSACTION` / `BEGIN` 均可，事务内 ROLLBACK/COMMIT 语义正确；
 *  - 自增：`AUTO_INCREMENT` 显式写 100 被接受、下一行续排 101；
 *  - **EXPLAIN 档位（本轮订正）**：`EXPLAIN <sql>` 返回**单列 `Query Plan` 的 ASCII 树**
 *    （算子 `TABLE RANGE/FULL SCAN`、含 `partitions(p0)`/`is_index_back`），**不是**官方文档所述的
 *    TRADITIONAL 表格行；`EXPLAIN FORMAT=JSON` 是 OB 专用紧凑 JSON（`ID/OPERATOR/EST.ROWS`），
 *    非 MySQL `query_block` → [ExplainSupport] 表登记 **TEXT** 档（原误登 TABLE，会让索引建议
 *    按 MySQL 列名分支解析而永不触发，T-OBExplainFormat）。
 *  - JDBC URL（文档级）：OceanBase Connector/J 官方《Database URL》`jdbc:oceanbase://host:port/db`。
 *
 * 保留字：沿用 [MYSQL_RESERVED]（MySQL 8.0 全量）为基线——OB MySQL 模式的兼容性声明覆盖语法面，
 * OB 特有保留字差异未逐词核对（真机核对后增量，参照 P-立项-05 的 DM/KingBase 黄金清单先例）。
 * 折叠方向：[IdentifierFolding.NONE]（真机实证：`lower_case_table_names=1`，表名统一按小写存储、
 * 比较不敏感——`CREATE TABLE TProbe3` 落库 `tprobe3`、`T_DUP` 与 `t_dup` 冲突报 ERROR 1050）。
 * **与 Linux MySQL 默认（`lower_case_table_names=0`）不同**，故目录来源按名判定无意义的分支
 * （NONE 族）在此仍成立。
 */
object OceanBaseDialect : Dialect {
    override val name: String = "OceanBase"

    /** R36：OceanBase 只接 MySQL 模式（D1=A），取 MySQL 形态 `START TRANSACTION`（文档级，见 [transactionBegin]）。 */
    override val transactionBegin: String = "START TRANSACTION"

    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    override val supportsDeleteLimit: Boolean = true

    override fun quoteIdentifier(identifier: String): String = "`$identifier`"

    override val identifierQuotes: Set<Char> = setOf('`')

    override val reservedWords: Set<String> = MYSQL_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * openGauss 方言（T-DialectXcFamily / O-63）：PG 族形态——`LIMIT {count} OFFSET {offset}`、
 * 双引号引用、[IdentifierFolding.LOWER] 折叠。
 *
 * **T-GaussDbDialect 券 04 修订**：原 D2=A 定案「GaussDB 与 openGauss 共用一个 object、两前缀都归
 * 本方言」已撤销——`jdbc:gaussdb://` 改归独立的 [GaussDbDialect]。撤销理由不是形态分叉（两边六项
 * 形态相同，见 [GaussDbDialect] 的 KDoc），而是**身份与保留字**：GaussDB 官方保留字表比 openGauss
 * 多 11 词，且用户应在设置页/角标/MCP 里看到 GaussDB 而不是 openGauss。本 object 此后**只服务
 * `jdbc:opengauss://` 与显式选择 openGauss 的场景**。
 *
 * **验证来源（openGauss 引擎级，DBX MCP 只读通道，openGauss 5.0.0 社区版 / sql_compatibility='A'，
 * 2026-09-23 首测 + 2026-10-29 复核）**：
 *  - 折叠 LOWER：`SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES` → 455 行（裸大写折小写命中）、
 *    `FROM information_schema."TABLES"` → `relation "information_schema.TABLES" does not exist on gaussdb`；
 *  - 反引号不可用：``SELECT 1 AS `x` `` → `syntax error`（双引号族实锤）；
 *  - **LIMIT 形态（T-GaussDbDialect 券 03 订正）**：`LIMIT a, b` 是**原生 MySQL 语义**
 *    （offset, count），**不存在静默错解**。多行源实测：
 *    `SELECT * FROM generate_series(1,5) LIMIT 1, 2` → 返回 `2, 3`（2 行）；
 *    真实 455 行源 `SELECT table_name FROM information_schema.tables LIMIT 1, 2` → 第 2、3 行。
 *    原结论「按 PG 语义解析被静默错解」的探针是 `SELECT 1 LIMIT 1, 2` → 0 行——**单行源上
 *    「MySQL 语义」与「PG 语义（OFFSET 1 LIMIT 2）」给出同一读数**，两种假设不可区分，属假绿。
 *    本方言仍渲染 PG 形态（`LIMIT {count} OFFSET {offset}`），理由改为「该形态在两种解释下同义、
 *    无歧义」，而非「防御错解」；`OFFSET n ROWS FETCH NEXT m ROWS ONLY` 亦可用但不必。
 *  - EXPLAIN：`EXPLAIN (FORMAT JSON) SELECT 1` → 单列 `QUERY PLAN` JSON 文本（JSON 档实锤）；
 *    `EXPLAIN SELECT 1` → 文本计划树。
 *
 * **upsert 特例（真机对照对实锤）**：openGauss 的原生 upsert 是 **MySQL 形态**
 * `ON DUPLICATE KEY UPDATE col = VALUES(col)`（EXPLAIN 规划期通过），而 PG 的
 * `ON CONFLICT (k) DO UPDATE` 直接语法错误——「PG 族=ON CONFLICT」的族推定在本方言被打脸
 * （KingBase 同为 PG 系但 upsert 相反），照抄 KingBase 先例会产出语法错误 SQL。
 * 官方文档同向（openGauss《INSERT》on_duplicate_key 文法，`VALUES(column_name)` 引用在册）。
 *
 * 保留字：**[OPENGAUSS_RESERVED]**（T-GaussDbDialect 券 01 订正）。此前沿用 `PG_RESERVED`
 * 是缺陷——真机 `pg_get_keywords()` 实测 openGauss 比 PG 多 17 个保留字
 * （`rownum` / `minus` / `modify` / `nocycle` / `performance` / `shrink` / `verify` / `sysdate` /
 * `excluded` / `buckets` / `authid` / `less` / `maxvalue` / `groupparent` / `reject` /
 * `procedure` / `is`）。其中 `rownum` 实测报 `ROWNUM cannot be used as an alias`——
 * 列名为 `rownum` 的表在旧集合下不会被引用，产物直接语法报错。
 */
object OpenGaussDialect : Dialect {
    override val name: String = "openGauss"

    /** R36：openGauss 取 PG 形态 `BEGIN`（族推定；本方言 upsert 曾反族，真机核对后增量，见 [transactionBegin]）。 */
    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    /**
     * 折叠方向 LOWER：openGauss 5.0.0 真机实测（2026-09-23，DBX 只读通道），与 PG/KingBase 同族
     * ——目录来源「含大写字母即加引号」。
     */
    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    /**
     * DELETE 的 `LIMIT n` 尾段（T-GaussDbDialect 券 02 / D308 后账）：**语义已真机验证，判支持**。
     *
     * 2026-10-29 只走到语法层（`EXPLAIN ... LIMIT 1` 报 permission denied，说明已过语法阶段），
     * 语义层当时卡在「在册实例非超管、`public` 无用户表，DML 全被权限拦下」。2026-11-30 用
     * **临时表**绕开该卡点（建临时表只要 TEMP 权限，不需要 `public` 的 CREATE），语义读数如下：
     *
     * | 实例 | `DELETE ... LIMIT 1` | `UPDATE ... LIMIT 1` |
     * |---|---|---|
     * | openGauss 5.0.0（DBX 20105） | 3 行表删 1 行（余 2） | 3 行表改 1 行（`count=1`） |
     * | GaussDB Kernel 503.1.0（测试服务器 25882） | 同上 | 同上 |
     * | PanWeiDB V3.0 B 模式（26100） | 同上 | 同上 |
     * | PanWeiDB V3.0 A 模式（26101） | 同上 | 同上 |
     * | PEV-openGauss 26000 | — | 改 1 行 |
     *
     * 对照组（同批）：HighGo 6.0.1 与 KingBase V8 对 `UPDATE ... LIMIT` 都报
     * `syntax error at or near "LIMIT"`——所以「PG 派生 ⇒ 一律拒绝」不能反推整个 openGauss 族。
     */
    override val supportsDeleteLimit: Boolean = true

    /** D308：同上表，openGauss 族（openGauss / GaussDB / PanWeiDB）`UPDATE ... LIMIT` 语义已验证。 */
    override val supportsUpdateLimit: Boolean = true

    override val reservedWords: Set<String> = OPENGAUSS_RESERVED

    /**
     * MySQL 形态 upsert（真机对照对实锤，见类 KDoc）——复用 [renderMySqlStyleUpsert]，
     * 列名引用符号随本方言的双引号（`VALUES()` 引用形态 openGauss 官方 INSERT 文法在册）。
     */
    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * GaussDB（华为云商用版）方言（T-GaussDbDialect 券 04）：第 12 个方言，独立于 [OpenGaussDialect]。
 *
 * ## 为什么独立成 object
 *
 * 原 D2=A 把 GaussDB 并进 openGauss，依据是「同内核」。2026-10-29 复核判定：**形态不必分叉，
 * 身份必须分叉**。
 *  - **形态同形**：分页 / 引号 / 折叠 / upsert / EXPLAIN / 事务 / DELETE-LIMIT 七项在两边一致，
 *    本类用与 [OpenGaussDialect] **同一批**私有渲染助手实现，产物逐字节相同
 *    （`DialectXcFamilyTest` 有一条逐项对拍用例钉住，防两侧漂移）；
 *  - **保留字真的不同**：GaussDB 官方《关键字》页 934 词 / 保留 130，openGauss 862 / 122；
 *    GaussDB 独有保留字 11 词（见 [GAUSSDB_RESERVED]）——这是唯一有实质后果的分叉点，因为
 *    漏引用即语法错误；
 *  - **身份要分**：设置下拉 / 日志角标 / MCP 方言名都应显示 GaussDB；MyBatis-Plus 自 3.5.13 起
 *    也把 `GAUSS_DB`（`LIMIT ?,?`）与 `OPENGAUSS`（`LIMIT ? OFFSET ?`）拆成两个 `DbType`，
 *    插件反着合并会让按 MP 文档配置的用户对不上号。
 *
 * ## 逐项依据
 *
 *  - 分页 `LIMIT {count} OFFSET {offset}`：GaussDB 官方《SELECT》文法 `LIMIT { [offset,] count | ALL }`
 *    两种写法都收，取无歧义的 PG 形态（逗号形态语义虽为 MySQL 的 offset,count，但与 PG 写法
 *    反向，读者易误读——见 [OpenGaussDialect] 的 LIMIT 订正）；
 *  - 引号双引号 + 折叠 LOWER：GaussDB 不带引号的标识符折小写；B 兼容模式额外收反引号，本类
 *    不依赖它（插件只用双引号）；
 *  - upsert `ON DUPLICATE KEY UPDATE col = VALUES(col)`：GaussDB 全模式支持；PG 的
 *    `ON CONFLICT` 官方明写「仅支持 PG 兼容性」，**默认 A（Oracle）兼容模式不可用**，故不取；
 *  - EXPLAIN `(FORMAT JSON)`：与 openGauss 真机同形（单列 `QUERY PLAN`，`[{"Plan":…}]`）；
 *  - 事务 `BEGIN`；`DELETE`/`UPDATE` 的 `LIMIT` 尾段**判支持**（D308 后账：GaussDB Kernel 503.1.0
 *    临时表语义探针，删 1 行 / 改 1 行；读数见 [OpenGaussDialect.supportsDeleteLimit]）；
 *  - identity 包装：不需要（GaussDB 无 `SET IDENTITY_INSERT` 形态）。
 *
 * ## 证据级别
 *
 * **官方文档级**（华为云 GaussDB 集中式 V2.0-10.x SQL 参考：SELECT / INSERT / EXPLAIN /
 * CREATE DATABASE / 关键字）。GaussDB 商用版**无公开容器镜像**、无真机；各项形态与
 * openGauss 5.0.0 真机读数同源（`server_version` 基线 9.2.4）。真机读数到位后升档。
 *
 * ## 兼容模式边界
 *
 * `sql_compatibility` 是**库级**属性（A/Oracle 默认、B/MySQL、C/Teradata、PG、M），建库后不可改。
 * 本类按**默认 A 模式**的可用面渲染；B 模式专属能力（反引号、`IFNULL`、`DATE_FORMAT`、
 * `LAST_INSERT_ID`）**不用**——真机实测这些在 A 模式直接报函数不存在。模式感知不在本轮范围。
 */
object GaussDbDialect : Dialect {
    override val name: String = "GaussDB"

    /** R36：GaussDB 官方《BEGIN》在册，取与 openGauss 相同的 `BEGIN`。 */
    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    /** 裸标识符折小写（PG 系），与 openGauss/KingBase/PG 同族。 */
    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    /**
     * 见 [OpenGaussDialect.supportsDeleteLimit] 的语义读数表：GaussDB Kernel 503.1.0 上
     * `DELETE ... LIMIT 1` 真删 1 行、`UPDATE ... LIMIT 1` 真改 1 行（临时表探针，2026-11-30）。
     * 商用 GaussDB V2.0-10.x 未直连，按同内核推定——若拿到商用实例读数不一致，在本类覆写并写明证据。
     */
    override val supportsDeleteLimit: Boolean = true

    /** 同上（D308）：`UPDATE ... LIMIT` 语义已在 GaussDB Kernel 503.1.0 验证。 */
    override val supportsUpdateLimit: Boolean = true

    override val reservedWords: Set<String> = GAUSSDB_RESERVED

    /** MySQL 形态 upsert；`ON CONFLICT` 仅 PG 兼容模式可用，默认 A 模式不可，故不取。 */
    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * 瀚高（HighGo DB）方言（T-XcDialects3 券 01）：第 13 个方言。PG 族形态
 * （`LIMIT {count} OFFSET {offset}` / 双引号 / [IdentifierFolding.LOWER] / PG 形态 upsert），
 * 独立 object 的理由同 [GaussDbDialect]——形态可复用、身份与保留字必须分叉
 * （[HIGHGO_RESERVED] 与 `PG_RESERVED` 双向差集 65+1 词）。
 *
 * ## 证据级别
 *
 * **社区镜像引擎级实证**（HighGo V6.0.1 / PostgreSQL 12.3 内核，镜像 `xuxuclassmate/highgo:6.0.1`，
 * **非厂商官方发布物**，2026-10-30 探针）。厂商官方容器不存在（Docker Hub 无官方组织账号），
 * 社区镜像与官方 tar 同源但未经厂商渠道分发，故不写「厂商引擎级」。
 *
 * ## 逐项依据（除保留字外均有引擎实测背书）
 *
 *  - 事务 `BEGIN`：实测 `BEGIN` → `SELECT` → `COMMIT` 逐条通过；
 *  - 分页 PG 形态：实测 `LIMIT 1, 2` 报 `LIMIT #,# syntax is not supported`——逗号形态不可用，
 *    只渲染 `LIMIT {count} OFFSET {offset}`；
 *  - 折叠 LOWER：实测裸大写 `INFORMATION_SCHEMA.TABLES` 折小写命中、
 *    `information_schema."TABLES"` 报 relation 不存在（引号保留大小写 → 大写名不存在）；
 *  - upsert PG 形态 `ON CONFLICT (k) DO UPDATE SET c = EXCLUDED.c`：实测 `EXPLAIN INSERT …
 *    ON CONFLICT` 计划含 `Conflict Resolution: UPDATE` + arbiter index（冲突插入语义生效）；
 *    对照 `ON DUPLICATE KEY UPDATE` 实测语法错误；
 *  - DELETE 的 `LIMIT` 尾段：实测 `DELETE … LIMIT` 报 `syntax error at or near "LIMIT"`
 *    （与官方 DELETE 文法无 LIMIT 尾段互证）；
 *  - identity：`GENERATED BY DEFAULT` 接受显式值、`GENERATED ALWAYS` 需语句内
 *    `OVERRIDING SYSTEM VALUE`（不是前置语句包装）→ [renderInsertWrapper] 保持默认 null。
 *
 * ## 兼容模式边界
 *
 * V9 实例默认 Oracle 兼容模式（`initdb --dbmode` 默认 `oracle`，IvorySQL 血统）；Oracle 模式的
 * `identifier_case_switch = INTERCHANGE` 对**带引号**标识符大小写互换——逐形态推演结论是
 * LOWER 族引用规则不会因此更差（唯一不可命中形态是「以引号创建的全大写名」，见调研报告 §5.5），
 * 不做模式分叉（模式感知登记为观察项，D2 定案本轮不做）。
 */
object HighGoDialect : Dialect {
    override val name: String = "HighGo"

    /**
     * R36：`BEGIN`（社区镜像引擎级实证：BEGIN/SELECT/COMMIT 通过；官方 `START TRANSACTION`
     * 原文「与 BEGIN 功能相同」同向）。
     */
    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    /** 裸标识符折小写（社区镜像引擎级实证，与 PG/KingBase/openGauss/GaussDB 同族）。 */
    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    /**
     * 实测 `DELETE … LIMIT` 报 `syntax error at or near "LIMIT"`（引擎级，非遗漏）；
     * 官方 DELETE 文法完整大纲同样无 `LIMIT` 尾段，两档互证。
     */
    override val supportsDeleteLimit: Boolean = false

    override val reservedWords: Set<String> = HIGHGO_RESERVED

    /**
     * PG 形态 upsert（社区镜像引擎级实证：EXPLAIN 计划含 `Conflict Resolution: UPDATE` +
     * arbiter index；`ON DUPLICATE KEY UPDATE` 同实例实测语法错误——与 openGauss 相反，照抄
     * 同为 PG 系的 openGauss 会产出语法错误 SQL）。
     */
    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderPgStyleUpsert(conflictKey, updateColumns, caseSource)
}

/**
 * 海量（Vastbase G100）方言（T-XcDialects3 券 02）：第 14 个方言。openGauss 商业发行版
 * （官方《产品定位》明写基于开源 openGauss 内核），但**独立于 [OpenGaussDialect]/
 * [GaussDbDialect]**——保留字（[VASTBASE_RESERVED] 四模式并集）与身份分叉，upsert 形态与
 * openGauss/GaussDB 同（MySQL 形态）、分页折叠同 PG 族。
 *
 * ## 证据级别
 *
 * **官方文档级**（docs.vastdata.com.cn Vastbase G100 V3.0.9《SQL 参考》：SELECT/INSERT/DELETE/
 * EXPLAIN/关键字四表/开发规范）。真机部署在途（DBX 在册无 vastbase 实例），本轮按文档落地，
 * 真机读数到位后逐项升档。
 *
 * ## 逐项依据
 *
 *  - 事务 `BEGIN`：官方 `START TRANSACTION` / `BEGIN` 都在册；官方注意事项——**vsql 中 `BEGIN`
 *    不能与 SQL 写在同一行**（插件产物是逐条独立语句，不受影响）；
 *  - 分页**只渲染 PG 形态**：官方通用文法另有 `LIMIT [offset,] count` 逗号形态且文档写 MySQL
 *    语义（首参=跳过行数）——与同内核 openGauss 5.0.0 真机读数同向（逗号形态确为 MySQL 语义，
 *    与 PG 的 `LIMIT count OFFSET offset` 写法反向、读者易误读，见 [OpenGaussDialect] 的
 *    LIMIT 订正），故只产无歧义的 `LIMIT {count} OFFSET {offset}`；
 *  - 引号双引号 + 折叠 LOWER：官方《开发规范》「对象名不区分大小写，双引号可区分」推定（未真机）；
 *    **反引号仅 B 模式可用**（默认 A 模式不可），本类不依赖；
 *  - upsert **MySQL 形态** `ON DUPLICATE KEY UPDATE c = VALUES(c)`（D3 定案）：官方通用文法
 *    两种形态都收，但默认 A（Oracle）模式无真机证据——取同内核 openGauss 真机已证可用的形态
 *    （openGauss 5.0.0 实测 `ON CONFLICT` 语法错误）；**真机证 PG 形态可用再切**；
 *  - DELETE 的 `LIMIT` 尾段：官方通用 DELETE 文法含 `[ORDER BY][LIMIT]` 但 B 模式 DELETE
 *    专章重写且不含——文档自相矛盾，保守判无（非遗漏），与 openGauss/GaussDB 同口径；
 *  - EXPLAIN：官方 `FORMAT {TEXT|XML|JSON|YAML}` 默认 TEXT；**B 模式下 `EXPLAIN` 兼作 `DESC`**
 *    （[ExplainSupport] 已由 ExplainGate 首关键字白名单保证只对完整 SELECT 生成，此处仅登记）；
 *  - identity：B 模式 `AUTO_INCREMENT` 允许显式写值、PG 模式 `GENERATED ALWAYS` 需语句内
 *    `OVERRIDING SYSTEM VALUE`（非前置包装）→ [renderInsertWrapper] 保持默认 null。
 *
 * ## 兼容模式边界
 *
 * 兼容模式是**实例级**、初始化后不可改（`vb_initdb --dbcompatibility` 取 A/B/PG/MSSQL，默认
 * **A（Oracle）**），URL 里无模式信息可判。本类按默认 A 模式的可用面渲染；B 模式专属能力
 * （反引号、`lower_case_table_names`）不用。模式感知不在本轮范围（D2 定案）。
 */
object VastbaseDialect : Dialect {
    override val name: String = "Vastbase"

    /** R36：官方 `BEGIN`/`START TRANSACTION` 均在册且**社区镜像引擎级实证可用**（A 模式 2026-10-30；vsql 中 BEGIN 不可与 SQL 同行——插件产物逐条独立，不受影响）。 */
    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    /**
     * 裸标识符折小写（**默认兼容模式口径**）。**社区镜像引擎级实证**（Vastbase G100 V3.0 Build 9 /
     * openGauss 6.0.0，镜像 apecloud/vastbase:v3.0.9.2-ape1，2026-10-30 探针）：
     * A（Oracle，**实例默认**）模式——裸大写 `INFORMATION_SCHEMA.TABLES` 703 行命中、
     * `information_schema."tables"` 703 行、`information_schema."TABLES"` 报
     * `relation "information_schema.TABLES" does not exist`。
     *
     * **B（MySQL）模式不折叠**（同批实测）：`lower_case_table_names = 0`、表名保留创建时大小写
     * 并大小写敏感——`T_Mix` 落库仍是 `T_Mix`，查 `t_mix` / `T_MIX` 均报不存在；
     * `INFORMATION_SCHEMA.TABLES` 报错、`information_schema.tables` 628 行。
     *
     * **为什么仍声明 LOWER 族而不按模式分叉**：本方言不做模式感知（D2 定案），而 LOWER 族的目录来源
     * 规则（`Dialect.quoteIfNeeded` 的 CATALOG 分支：字典名**含大写字母即加引号**）在 B 模式下
     * **恰好也给对**——`T_Mix` → `"T_Mix"`（引号保留大小写，命中）、`t_mix` → 裸写（不折叠，命中）。
     * 即族声明是「默认模式的真实折叠方向」，规则本身对两模式都安全。真机模式感知立项时再拆分。
     */
    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    /**
     * **社区镜像引擎级实证为 true**（A 模式，2026-10-30）：官方通用 DELETE 文法含
     * `[ORDER BY][LIMIT]` 而 B 模式专章不含——文档自相矛盾，实测落在通用文法一侧：
     * `DELETE FROM t WHERE ... LIMIT 1` 真删 1 行（`DELETE 1`），带 `ORDER BY ... LIMIT`
     * 同样生效。P-7 的「拿到可写实例后翻 true」条件已满足。
     * **B 模式同向**（25433 实例实测）：单表 `DELETE ... LIMIT 1` 同样真删 1 行；B 模式另支持
     * 多表形态 `DELETE FROM t1 USING t1, t2 WHERE ...`（两模式都接受 LIMIT，B 专章的「不含 LIMIT」
     * 属官方文档欠记载，非引擎限制）。
     */
    override val supportsDeleteLimit: Boolean = true

    override val reservedWords: Set<String> = VASTBASE_RESERVED

    /**
     * PG 形态 upsert（D3 切换条款已触发）：官方通用文法两种都在册，出厂曾按「A 模式无
     * 真机证据」取 MySQL 形态兜底；**社区镜像引擎级实证（A 模式，2026-10-30）两种形态
     * 均可用**——`ON CONFLICT (id) DO UPDATE SET note = EXCLUDED.note` 规划与真跑覆盖
     * 均生效、`DO NOTHING` 可用，`ON DUPLICATE KEY UPDATE`（含 `VALUES(col)`）同样生效
     * ——按 D3 预留条款切到 PG 形态（与本方言 PG 族渲染及 LOWER 折叠一致）。
     */
    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderPgStyleUpsert(conflictKey, updateColumns, caseSource)
}

/**
 * GoldenDB（中兴 ZXCLOUD GoldenDB 分布式数据库）方言（T-GoldenDbDialect 券 A）：第 15 个方言。
 *
 * ## 证据级别
 *
 * **官方文档级**（《GoldenDB 产品手册_开发支持 V6.1.03.10》，2025-03 构建，379 页；页码即 PDF
 * 物理页号）。无真机（P-1：无公开容器镜像、测试服务器无实例）——全部形态按 PDF 逐字页码取证，
 * **未经真机引擎验证**；真机到位后逐项升档（照 GaussDB/HighGo/Vastbase 的文档级先例）。
 *
 * ## 逐项依据（全部带 PDF 页码）
 *
 *  - 分页 [renderMySqlStyleLimit]（`LIMIT [offset,] row_count`，offset 从 0 起算）：p73 分页
 *    专章，示例 `LIMIT 5` / `LIMIT 0,5` / `LIMIT 5,10` 逐字；
 *  - 事务 `START TRANSACTION`：p83 事务控制语句专章（1.7.3），与 MySQL 同形；
 *  - 引用反引号 `` `x` ``：p320 `SHOW CREATE PROCEDURE` 回显 `` `root`@`zte-179` `` 形态；
 *  - upsert [renderMySqlStyleUpsert]（`ON DUPLICATE KEY UPDATE col = VALUES(col)`）：p66
 *    多行 VALUES + 冲突更新示例逐字；`REPLACE INTO`（p282）与 `MERGE INTO`（p282，Oracle 风格）
 *    是整语句形态，本插件取 INSERT+后缀形态；
 *  - DELETE 的 `LIMIT` 尾段 **true**：1.10.8.2 DELETE 文法（p274）逐字含 `[ORDER BY ...]` 与
 *    `[LIMIT row_count]`，p276 另给可执行示例
 *    `DELETE FROM somelog WHERE user = 'jcole' ORDER BY timestamp_column LIMIT 1;`——文档级双证
 *    （比 GaussDB/openGauss 的「语法接受、语义未验证」更强），故不像 PG 族先取 false；
 *  - 保留字 [GOLDENDB_RESERVED]：p351-p355 三张分模式保留字表并集 384 词（见该 KDoc）。
 *
 * ## 两条口径边界（防后人读 PDF 走偏）
 *
 * 1. **`oracleMode` 是驱动连接参数、语义未取证（P-2），不参与方言推断**。驱动默认 true
 *    （`ConnectionPropertiesImpl` 构造器字节码 `iconst_1` 实测），但 PDF 全文检索
 *    `oracle_mode`/`compatible_mode`/`兼容模式` 零命中——它**不是**服务端 SQL 兼容模式开关，
 *    依磐维教训（`DialectInference.kt` 的 `db_compatibility` 误判先例）不按参数名猜语义，
 *    恒按 MySQL 形态渲染；真机对照实验（`oracleMode=true/false` 双连接跑
 *    `SELECT SYSDATE FROM DUAL`）到位前不分叉。
 * 2. **1.9.6「双库运行兼容」建议（p159-p166）不是方言语法要求，按 MySQL 形态渲染是正确选择**。
 *    该章建议「避免使用 LIMIT，使用 ROWNUM」「避免 IFNULL 用 nvl」等——前提是「同一份 SQL 想
 *    同时跑 Oracle」；本插件渲染的 SQL 是**给 GoldenDB 单库执行**的，没有该需求。GoldenDB 默认
 *    SQL 方言是 MySQL 形态（p37「完全兼容 MySQL 客户端」+ p66/p73/p320 三面一致），Oracle 兼容面
 *    （ROWNUM/DUAL/SEQUENCE/MERGE INTO，p224-227、p285、p335-367）是增量能力而非默认模式。
 */
object GoldenDbDialect : Dialect {
    override val name: String = "GoldenDB"

    /** p83 事务控制语句专章（1.7.3），MySQL 同形（见 [transactionBegin]）。 */
    override val transactionBegin: String = "START TRANSACTION"

    /** p73：`LIMIT [offset,] row_count`，offset 从 0 起算（MySQL 形态）。 */
    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    /**
     * p274 DELETE 文法逐字含 `[ORDER BY ...] [LIMIT row_count]` + p276 可执行示例
     * `DELETE FROM somelog WHERE user = 'jcole' ORDER BY timestamp_column LIMIT 1;`
     * （文档级，真机复核「真删 1 行」后完全销案，P-5）。
     */
    override val supportsDeleteLimit: Boolean = true

    /** p320：`SHOW CREATE PROCEDURE` 回显反引号标识符。 */
    override fun quoteIdentifier(identifier: String): String = "`$identifier`"

    override val identifierQuotes: Set<Char> = setOf('`')

    /** p351-355 三表并集 384 词（见 [GOLDENDB_RESERVED] KDoc 的噪声清理记录）。 */
    override val reservedWords: Set<String> = GOLDENDB_RESERVED

    /** p66：`ON DUPLICATE KEY UPDATE col_name=expr`（含 `c=VALUES(a)+VALUES(b)` 示例逐字）。 */
    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * TiDB 方言（T-DomesticDialects 券 A）：第 16 个方言。PingCAP，MySQL 8.0 协议完全兼容。
 *
 * ## 证据级别
 *
 * **族级真引擎腿（2026-11-11）：渲染套件 + [MYSQL_RESERVED] 269 词扫描全绿（MySQL 8.4.6 真机；
 * TiDB 本体无可用容器通道——这是 MySQL 协议**族级**读数，非 TiDB 引擎验证）。**
 *
 * Apache-2.0）；**无专用 JDBC 驱动**（直接用 MySQL Connector/J，URL 恒 `jdbc:mysql://`）。
 * 无真机——全部形态按「MySQL 兼容」族推定，真机到位后逐项升档（照 GoldenDB 文档级先例）。
 *
 * ## 逐项依据
 *
 *  - 分页/引用/事务/upsert/DELETE LIMIT 全按 MySQL 形态（官方兼容声明 + `EXPLAIN [ANALYZE]`
 *    /`EXPLAIN FORMAT` 均为 MySQL 8 风格佐证）；
 *  - **URL 不劫持**：TiDB 无自有子协议，`jdbc:mysql://` 恒映射 MySQL（GoldenDB KDoc 同款先例
 *    ——URL 不携带产品身份就不据此推断）。方言靠设置页手动选择 + MCP 别名识别；
 *  - EXPLAIN：`EXPLAIN {sql}`（TABLE，官方文档级）；`EXPLAIN ANALYZE` 是**真执行**，插件
 *    不使用（估算形态已满足执行计划展示，避免写操作风险）；
 *  - 保留字 [TIDB_RESERVED]：MySQL 8.0 族底（自有新增词待官方《关键词》页取证后并集扩表）。
 */
object TiDbDialect : Dialect {
    override val name: String = "TiDB"

    override val transactionBegin: String = "START TRANSACTION"

    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    override val supportsDeleteLimit: Boolean = true

    override fun quoteIdentifier(identifier: String): String = "`$identifier`"

    override val identifierQuotes: Set<Char> = setOf('`')

    override val reservedWords: Set<String> = TIDB_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * PolarDB-X 方言（T-DomesticDialects 券 B）：第 17 个方言。阿里云（原 DRDS），MySQL 协议兼容。
 *
 * ## 证据级别
 *
 * **族级真引擎腿（2026-11-11）：渲染套件 + 269 词扫描全绿（MySQL 8.4.6 真机；PolarDB-X 本体无
 * 轻量容器通道——MySQL 协议族级读数，非 PolarDB-X 引擎验证）。**
 *
 * 专用驱动 `polardbx-connector-java`（Connector/J 扩展）URL `jdbc:polardbx:`。无真机。
 *
 * 逐项同 [TiDbDialect]（MySQL 形态全家桶）；保留字 [POLARDBX_RESERVED] MySQL 族底。
 */
object PolarDbXDialect : Dialect {
    override val name: String = "PolarDB-X"

    override val transactionBegin: String = "START TRANSACTION"

    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    override val supportsDeleteLimit: Boolean = true

    override fun quoteIdentifier(identifier: String): String = "`$identifier`"

    override val identifierQuotes: Set<Char> = setOf('`')

    override val reservedWords: Set<String> = POLARDBX_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * PolarDB（Oracle 兼容版）方言（T-DomesticDialects 券 C）：第 18 个方言。阿里云，
 * 面向 Oracle 迁移场景（MP `DbType.POLARDB` → OracleDialect 同族映射佐证）。
 *
 * ## 证据级别
 *
 * **族推定**：官方 JDBC 文档（help.aliyun.com《JDBC O 2.0》）实锤 URL `jdbc:polardb://` 与
 * `jdbc:polardb2://`（2.0 版驱动基于 pgJDBC 改造，Apache-2.0，Central 可得）；**SQL 兼容语法
 * 按 Oracle 族渲染**（MP 同族映射 + 官方「高度兼容 Oracle」声明）。
 * **族级真引擎腿（2026-11-11）：渲染套件 + [ORACLE_RESERVED] 扫描全绿（Oracle Free 23 真机——
 * OFFSET/FETCH 分页与双引号族形态引擎级通过；PolarDB 本体无容器通道，族级读数）。**
 *
 * ## 边界
 *
 *  - 事务 `BEGIN` 判 null（Oracle 同形保守——`BEGIN` 是 PL/SQL 块起始，DM 同款先例）；
 *  - upsert 无原生简洁形态（MERGE INTO 族）→ 默认降级纯 INSERT；
 *  - 折叠族 UPPER（Oracle 族底，族推定；「含小写字母即加引号」目录规则在真实 LOWER 折叠
 *    引擎上也安全——多引号幂等）；
 *  - 驱动类名 `com.aliyun.polardb.*` 登记增强捕获（官方驱动包名，文档级）。
 */
object PolarDbDialect : Dialect {
    override val name: String = "PolarDB"

    override val transactionBegin: String? = null

    override fun renderLimit(limit: LimitClause): String = renderOracleStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    override val identifierFolding: IdentifierFolding = IdentifierFolding.UPPER

    override val reservedWords: Set<String> = POLARDB_RESERVED
}

/**
 * GBase 8a 方言（T-DomesticDialects 券 D）：第 19 个方言。南大通用，MySQL 血统分析型集群
 * （兼容 MySQL 5.7 语法，MP `DbType.GBASE` 同族映射佐证）。
 *
 * ## 证据级别
 *
 * **真机引擎级（2026-11-11 端到端验证，GBase 8a 8.6.2.43-R7-free @114.66.55.245:20116）**：
 * 插件渲染套件 + [MYSQL_RESERVED] 全量 269 词保留字扫描**全绿**（驱动用 MariaDB Connector/J
 * 3.3.3——GBase 官方驱动无公开 Maven 坐标，MySQL Connector/J 8.x 握手被拒
 * （CLIENT_PLUGIN_AUTH）、5.1.34 起查 `@@transaction_read_only` 亦失败，MariaDB 驱动对 5.1 血统
 * 握手最宽容）。逐项真机读数：
 *  - 分页：`LIMIT 1` / `LIMIT 1,1` / `LIMIT 1 OFFSET 1` 全可用（MySQL 语义）→ [renderMySqlStyleLimit]；
 *  - EXPLAIN：`EXPLAIN SELECT` 返回 **MySQL 式表格行**（select_type/table/type/possible_keys/
 *    key/rows/Extra）→ [ExplainSupport] 已按真机读数登记 TABLE 档；`EXPLAIN ANALYZE` /
 *    `FORMAT JSON` / `EXPLAIN INSERT` 语法错误（「仅支持 SELECT」与官方文档一致）；
 *  - DELETE…LIMIT：**语法错误**（`This version of GBase doesn't yet support 'ORDER BY, LIMIT and
 *    IGNORE in DELETE syntax'`，精确复验 count 前后不变）→ 保守判 false 正确；
 *  - 引号：反引号/双引号都可用（MySQL 血统）→ 反引号主口径。
 *
 * ## 边界
 *
 *  - EXPLAIN 仅 SELECT 由 [ExplainGate] 首关键字白名单保证（该门本就只对完整 SELECT 生成
 *    EXPLAIN——GBase 8a 的「仅 SELECT」约束与门现状自然对齐，无需方言侧特判）；
 *  - **`gbase` 子协议歧义**：8a 与 8s 共用 `jdbc:gbase:`（8s 是 Informix 血统、驱动同前缀），
 *    推断按 8a 处理并在 KDoc 注明；8s 用户在设置页手动切方言（无证据不做端口嗅探）；
 *  - 事务 `BEGIN` 取 MySQL 形态 `START TRANSACTION`（5.7 兼容声明推定）；
 *  - 保留字 [GBASE8A_RESERVED] MySQL 族底（真机 269 词扫描无冲突）。
 */
object GBase8aDialect : Dialect {
    override val name: String = "GBase 8a"

    override val transactionBegin: String = "START TRANSACTION"

    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    /** 保守判 false：分析型集群无 DELETE LIMIT 文法证据（宁可少包，不产出语法错误 SQL）。 */
    override val supportsDeleteLimit: Boolean = false

    override fun quoteIdentifier(identifier: String): String = "`$identifier`"

    override val identifierQuotes: Set<Char> = setOf('`')

    override val reservedWords: Set<String> = GBASE8A_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * GBase 8c 方言（T-DomesticDialects 券 D）：第 20 个方言。南大通用，openGauss 同源内核
 * （MP `DbType.GBASE_8C` 同族映射佐证）。
 *
 * ## 证据级别
 *
 * **族推定**：官方产品文档明写 8c 基于 openGauss/GaussDB 内核；**upsert 形态照 openGauss
 * 真机实证取 MySQL 形态**（openGauss 5.0.0 实测 `ON DUPLICATE KEY UPDATE` 可用、PG 的
 * `ON CONFLICT` 语法错误——「PG 内核=ON CONFLICT」的族推定在 openGauss 家族不成立，
 * [OpenGaussDialect]/[VastbaseDialect] 同款教训）。URL `jdbc:gbase8c:`（驱动前缀推定，
 * 驱动不上 Central、用户自备）。无真机。
 *
 * 分页/引号/折叠按 PG 族；保留字 [GBASE8C_RESERVED] PG 族底（官方关键字表待取证后与
 * [OPENGAUSS_RESERVED] 取并集——照瀚高「双向差集」先例）。
 */
object GBase8cDialect : Dialect {
    override val name: String = "GBase 8c"

    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    override val reservedWords: Set<String> = GBASE8C_RESERVED

    /** openGauss 同源：MySQL 形态 `ON DUPLICATE KEY UPDATE`（真机实证形态，见 KDoc）。 */
    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderMySqlStyleUpsert(updateColumns, caseSource)
}

/**
 * 神通 Oscar 方言（T-DomesticDialects 券 E）：第 21 个方言。神舟通用，Oracle 血统
 * （MP `DbType.OSCAR` → OracleDialect 同族映射佐证）。
 *
 * ## 证据级别
 *
 * **族推定**：驱动类 `com.oscar.Driver`（oscarJDBC.jar，**不在 Maven Central**，用户从安装
 * 目录手动加载）、URL `jdbc:oscar://`（默认 2003，DBeaver 社区实践 + 官网）。无真机——
 * SQL 形态全按 Oracle 族渲染（MP 同族映射）。
 * **族级真引擎腿（2026-11-11）：渲染套件 + 扫描全绿（Oracle Free 23 真机，族级读数非 Oscar 引擎验证）。**
 *
 * 逐项同 [PolarDbDialect]（事务 null / Oracle 分页 / 双引号 / UPPER 族 / 无 upsert）；
 * 保留字 [OSCAR_RESERVED] Oracle 族底。
 */
object OscarDialect : Dialect {
    override val name: String = "Oscar（神通）"

    override val transactionBegin: String? = null

    override fun renderLimit(limit: LimitClause): String = renderOracleStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    override val identifierFolding: IdentifierFolding = IdentifierFolding.UPPER

    override val reservedWords: Set<String> = OSCAR_RESERVED
}

/**
 * 优炫 UXDB 方言（T-DomesticDialects 券 E）：第 22 个方言。优炫软件，基于 PostgreSQL
 * （官方文档 + MP `DbType.UXDB` → PostgreDialect 同族映射双证）。
 *
 * ## 证据级别
 *
 * **官方文档级（连接面）+ 族推定（SQL 形态）**：uxdb.net.cn 官方《JDBC》章实锤 Type 4 纯
 * Java 驱动、URL `jdbc:uxdb://`（默认 5432）；驱动**不在 Maven Central**，用户手动加载或
 * 直接用 pgJDBC。
 * **族级真引擎腿（2026-11-11）：渲染套件 + [PG_RESERVED] 扫描全绿（PostgreSQL 16.14 真机——
 * PG 族形态含 `ON CONFLICT` 引擎级通过；UXDB 本体无容器通道，族级读数）。**
 * 保留字 [UXDB_RESERVED] PG 族底。
 */
object UxDbDialect : Dialect {
    override val name: String = "UXDB（优炫）"

    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    override val reservedWords: Set<String> = UXDB_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderPgStyleUpsert(conflictKey, updateColumns, caseSource)
}

/**
 * AntDB 方言（T-DomesticDialects 券 F）：第 23 个方言。亚信科技，PG/Oracle 双引擎（会话级切换）。
 *
 * ## 证据级别
 *
 * **官方文档级（连接面）+ 族推定（SQL 形态）**：AntDB 用户手册（adbsql.github.io）实锤
 * PG 引擎可用标准 pgJDBC、专有驱动 URL `jdbc:antdb://`。
 * **族级真引擎腿（2026-11-11）：渲染套件 + 扫描全绿（PostgreSQL 16.14 真机，族级读数非 AntDB 引擎验证）。**
 *
 * ## 边界
 *
 * 渲染按 **PG 模式**（双引擎里 PG 是社区文档主推形态；Oracle 模式用户在设置页手动切
 * `Oracle` 方言——模式信息不在 URL 里可判，照磐维/瀚高「不做模式感知」先例）。保留字
 * [ANTDB_RESERVED] PG 族底。
 */
object AntDbDialect : Dialect {
    override val name: String = "AntDB"

    override val transactionBegin: String = "BEGIN"

    override fun renderLimit(limit: LimitClause): String = renderPgStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    override val identifierFolding: IdentifierFolding = IdentifierFolding.LOWER

    override val reservedWords: Set<String> = ANTDB_RESERVED

    override fun renderUpsert(
        conflictKey: String,
        updateColumns: List<String>,
        caseSource: IdentifierCaseSource,
    ): String = renderPgStyleUpsert(conflictKey, updateColumns, caseSource)
}

/**
 * 虚谷 XuGu 方言（T-DomesticDialects 券 G）：第 24 个方言。虚谷伟业，混合自有语法。
 *
 * ## 证据级别
 *
 * **真机引擎级（2026-11-11 端到端验证，XuguDB 12.10.13 @114.66.55.245:20111）+ 官方文档级（连接面）**：
 * 插件渲染套件（建表/分页/保留字列引用/IN/聚合/UPDATE/INSERT/DELETE）+ [MYSQL_RESERVED] 全量
 * 269 词保留字扫描（逐词建列/插入/查询/删表）**全绿**；驱动用 Maven Central `com.xugudb:xugu-jdbc`
 * 12.3.9（**驱动类 `com.xugu.cloudjdbc.Driver`**，jar 字节码实测全库无 `com.xuguedata` 条目——官方
 * 文档写的 `com.xuguedata.jdbc.XuguDriver` 是厂商自有分发形态，Central 上不存在；采集面两种包名
 * 前缀都已登记）。逐项真机读数：
 *  - 分页：`LIMIT 1` / `LIMIT 1,1` / `LIMIT 1 OFFSET 1` 三形态全可用（MySQL 语义，offset 0 起算）
 *    → [renderMySqlStyleLimit]；`OFFSET n ROWS FETCH NEXT` 语法错误（E19132）；
 *  - EXPLAIN：`EXPLAIN SELECT` 返回 `PLAN_PATH` 单列文本树（`1 SeqScan[(1 1) cost=0,...]`）→ TEXT 档
 *    正确；`EXPLAIN ANALYZE` / `FORMAT JSON` 语法错误；
 *  - DELETE…LIMIT：**语法错误**（E19132，精确复验 count 前后不变）——首次探针的 updateCount=-1 是
 *    驱动误报，保守判 false 正确（L1「别信 runCatching 表面异常」同族教训）；
 *  - 引号：双引号 `"order"` / `"table"` 建列与查询可用；反引号形式亦可执行（驱动/引擎宽容），
 *    主口径保持双引号；
 *  - upsert / 事务：无证据维持保守判无（null/false）。
 * 保留字 [XUGU_RESERVED] MySQL 族底经真机 269 词扫描无冲突（「宁可多包」口径实证安全）。
 */
object XuGuDialect : Dialect {
    override val name: String = "XuGu（虚谷）"

    override val transactionBegin: String? = null

    override fun renderLimit(limit: LimitClause): String = renderMySqlStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    override val reservedWords: Set<String> = XUGU_RESERVED
}

/**
 * 崖山 YashanDB 方言（T-DomesticDialects 券 F）：第 25 个方言。深圳计算科学研究院，
 * Oracle 兼容（MP `DbType.YASDB` 同族映射佐证）。
 *
 * ## 证据级别
 *
 * **族推定**：官方驱动 yashandb-jdbc（官网下载，不上 Central）、URL `jdbc:yasdb://`；
 * SQL 形态按 Oracle 族渲染（MP 同族映射）。
 * **族级真引擎腿（2026-11-11）：渲染套件 + 扫描全绿（Oracle Free 23 真机，族级读数非 YashanDB 引擎验证）。**
 *
 * 逐项同 [OscarDialect]（事务 null / Oracle 分页 / 双引号 / UPPER 族 / 无 upsert）；
 * 保留字 [YASDB_RESERVED] Oracle 族底。
 */
object YashanDbDialect : Dialect {
    override val name: String = "YashanDB（崖山）"

    override val transactionBegin: String? = null

    override fun renderLimit(limit: LimitClause): String = renderOracleStyleLimit(limit)

    override fun quoteIdentifier(identifier: String): String = "\"$identifier\""

    override val identifierQuotes: Set<Char> = setOf('"')

    override val identifierFolding: IdentifierFolding = IdentifierFolding.UPPER

    override val reservedWords: Set<String> = YASDB_RESERVED
}

/**
 * 方言注册表：按名称获取方言，未知名称回退 MySQL。
 */
object DialectRegistry {

    /** 全部支持方言（顺序即 Settings 下拉顺序）。 */
    val dialects: List<Dialect> = listOf(
        MySqlDialect,
        PostgreSQLDialect,
        OracleDialect,
        SqlServerDialect,
        H2Dialect,
        SqliteDialect,
        MariaDbDialect,
        DmDialect,
        KingBaseDialect,
        OceanBaseDialect,
        OpenGaussDialect,
        GaussDbDialect,
        HighGoDialect,
        VastbaseDialect,
        GoldenDbDialect,
        // T-DomesticDialects（2026-11-09）：国产/信创第三批（15 → 25）。证据档位与逐项依据
        // 见各方言 KDoc 与 docs/调研报告/20261109-2345-国产信创数据库方言扩展-调研报告.md。
        TiDbDialect,
        PolarDbXDialect,
        PolarDbDialect,
        GBase8aDialect,
        GBase8cDialect,
        OscarDialect,
        UxDbDialect,
        AntDbDialect,
        XuGuDialect,
        YashanDbDialect,
    )

    /**
     * 按名称取方言。
     *
     * @param name 方言名称（对应 [Dialect.name]）
     * @return 匹配方言；未知名称返回 [MySqlDialect]
     */
    fun byName(name: String?): Dialect =
        dialects.firstOrNull { it.name == name } ?: MySqlDialect

    /**
     * T-DialectAutoInfer：**渲染方言统一读取**（全部渲染消费点收口此函数）。
     *
     * T-TS-FixC：auto/manual 的**模式判定与手动值解析的唯一事实源在本函数内部**，按
     * 「项目级 > 全局」逐层解析（项目级语义由
     * [cn.song.mybatisplus.visualizer.config.ProjectPluginSettings] 的 effective* 方法承载）：
     *
     *  1. 模式：项目级 [cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.effectiveDialectAuto]
     *     （启用项目设置且 dialectAuto 非 null 时取项目值）> 全局
     *     [cn.song.mybatisplus.visualizer.config.PluginSettings.State.dialectAuto]（默认 true）。
     *     为什么项目级是权威：项目级「智能推断」是用户对该项目的**显式声明**，全局值只是**默认值**
     *     （与 ProjectPluginSettings.State 的「空/未覆盖=跟随全局」语义同构）。此前本函数直读全局
     *     auto，于是「项目 true + 全局 false」组合下项目声明被静默忽略——调用方已按项目级判为 auto
     *     进入本函数，却被全局 false 拉回手动分支返回全局手动值（T-TS-FixC 验证者实测口径缺陷）。
     *  2. auto=true → 项目数据源候选的方言共识；异方言/未知候选不取首个。
     *     仅能证明是单模块且无候选时才参考最近 agent URL；无结论兼容回退 [MySqlDialect]。
     *     原始 SQL PSI/模块作用域尚未接线，[decision] 才能区分真实结论与兼容回退。
     *  3. auto=false → 手动值：项目级
     *     [cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.effectiveDialect]
     *     （启用且非空）> 全局 [cn.song.mybatisplus.visualizer.config.PluginSettings.State.dialect]。
     *
     * 边界（O-93 修订）：[project]=null 时推断链不可用——agent 会话与数据源候选均要求项目上下文。
     * 已接线的 PSI 入口显式传所属项目；尚未传项目的路径仍兼容回退 [MySqlDialect]，
     * **不取全局手动残值**：
     * 旧实现此处返回 `byName(manualName)`，等于让 auto 模式被手动残值劫持，任何曾设过手动方言又切回
     * 智能推断的环境（生产用户切回 auto、测试前序类泄漏残值）都会把残值泄漏给 psi 渲染链
     * （O-93 实证：PaginationSimTest 泄漏 "Oracle" 致 SqlPreviewServiceBatchTest 5 例方言/引用
     * ComparisonFailure 随装箱顺序间歇爆发）。auto=false 的手动语义不变（仍取手动值）。
     *
     * @param project 数据源探测与项目级设置读取用项目（null=无项目上下文，见上「边界」）
     */
    fun decision(
        project: com.intellij.openapi.project.Project? = null,
        sourceFile: com.intellij.openapi.vfs.VirtualFile? = null,
        sqlPsiFile: com.intellij.psi.PsiFile? = null,
        moduleKey: String? = null,
        boundDataSourceDialect: String? = null,
        sqlText: String? = null,
        capturedDialect: String? = null,
    ): DialectDecisionEngine.Decision {
        val settings = runCatching {
            cn.song.mybatisplus.visualizer.config.PluginSettings.getInstance().state
        }.getOrNull()
        val manualName = projectManualDialectName(project) ?: settings?.dialect
        val auto = projectDialectAuto(project) ?: settings?.dialectAuto ?: true
        if (!auto) return DialectDecisionEngine.decide(DialectDecisionEngine.Input(manualDialect = manualName))
        if (project == null) {
            return withLowConfidenceEvidence(
                null,
                DialectDecisionEngine.decide(
                    DialectDecisionEngine.Input(capturedDialect = capturedDialect),
                ),
                sqlText,
            )
        }
        val candidates = DataSourceUrlProbe.candidateDialects(project)
        val singleModule = runCatching {
            com.intellij.openapi.module.ModuleManager.getInstance(project).modules.size == 1
        }.getOrDefault(false)
        val agentDialect = UrlSubprotocolDialects.dialectName(
            cn.song.mybatisplus.visualizer.log.agent.AgentUrlRegistry.lastConnectionUrl(project),
        )
        val learnedModule = moduleKey?.let {
            runCatching { ModuleDataSourceBindingStore.getInstance(project).learnedCandidate(project, it) }.getOrNull()
        }
        val dialectFile = sqlPsiFile?.virtualFile ?: sourceFile
        // T-DialectInferSmart：配置/依赖证据按**来源文件所属模块**收窄——多模块各自连不同库时，
        // A 模块的预览不能被 B 模块的 application.yml 搅成「无共识」。
        val sourceModule = resolveSourceModule(project, dialectFile)
        if (sqlPsiFile != null && dialectFile != null) {
            val snapshot = IdeaSqlContextBridge.resolve(project, sqlPsiFile, dialectFile)
            if (snapshot.availability != IdeaSqlContextBridge.Availability.DATABASE_TOOLS_UNAVAILABLE) {
                return withLowConfidenceEvidence(
                    project,
                    IdeaSqlDialectDecision.decide(
                        capturedDialect = capturedDialect,
                        snapshot = snapshot,
                        learnedModule = learnedModule,
                        fallbackProjectCandidates = candidates,
                        lastAgentDialect = agentDialect,
                        singleModuleProven = singleModule,
                        boundDataSourceDialect = boundDataSourceDialect,
                    ),
                    sqlText,
                    sourceModule,
                )
            }
        }
        return withLowConfidenceEvidence(
            project,
            DialectDecisionEngine.decide(DialectDecisionEngine.Input(
                capturedDialect = capturedDialect,
                ideaDialect = sourceFile?.let { IdeaSourceDialectProbe.dialectName(project, it) },
                ideaDialectSource = DialectDecisionEngine.Source.IDEA_EFFECTIVE_DIALECT,
                learnedModule = learnedModule,
                projectCandidates = candidates, lastAgentDialect = agentDialect, singleModuleProven = singleModule,
                boundDataSourceDialect = boundDataSourceDialect,
            )),
            sqlText,
            sourceModule,
        )
    }

    /** 来源文件所属模块（拿不到/无文件 → null；模块解析是读动作，统一包 ReadAction）。 */
    private fun resolveSourceModule(
        project: com.intellij.openapi.project.Project,
        file: com.intellij.openapi.vfs.VirtualFile?,
    ): com.intellij.openapi.module.Module? {
        file ?: return null
        return runCatching {
            com.intellij.openapi.application.ReadAction.compute<com.intellij.openapi.module.Module?, Throwable> {
                com.intellij.openapi.module.ModuleUtilCore.findModuleForFile(file, project)
            }
        }.getOrNull()
    }

    /**
     * T-DialectInferFix（增补券）：数据源 / PSI / 范围证据都给不出结论时，补三层**低置信**证据。
     *
     * 触发场景是用户最常见的两类环境：①一个 IDE 数据源都没配（只写了 `application.yml`）；
     * ②配了数据源但从没连过、插件也拿不到方言。此前这两类一律兜底 MySQL，等于「智能推断从未生效」。
     *
     * 顺序与置信度（全部 [DialectDecisionEngine.Confidence.FALLBACK]，UI 必须披露来源）：
     *  项目配置文件里的 JDBC URL（`Source.PROJECT_CONFIG`）→ 构建文件里的驱动坐标
     *  （`Source.PROJECT_DEPENDENCY`）→ 本次 SQL 文本的方言独占特征（`Source.SQL_SYNTAX`）。
     *
     * 两条边界：`CONFLICT`（数据源与运行期事实真的打架）保持阻断，低置信证据不得覆盖；
     * EDT 上只读缓存，绝不触发文件扫描（平台慢操作断言）。
     */
    private fun withLowConfidenceEvidence(
        project: com.intellij.openapi.project.Project?,
        decision: DialectDecisionEngine.Decision,
        sqlText: String?,
        module: com.intellij.openapi.module.Module? = null,
    ): DialectDecisionEngine.Decision {
        if (decision.dialectName != null) return decision
        if (decision.status == DialectDecisionEngine.Status.CONFLICT) return decision
        val evidence = project?.let { projectEvidence(it, module) }
        if (evidence != null) {
            return decision.copy(
                status = DialectDecisionEngine.Status.RESOLVED,
                dialectName = evidence.dialectName,
                confidence = DialectDecisionEngine.Confidence.FALLBACK,
                source = evidence.source,
                evidence = decision.evidence + evidence.source,
            )
        }
        val syntax = ProjectDialectEvidence.syntaxHint(sqlText)
        if (syntax != null) {
            return decision.copy(
                status = DialectDecisionEngine.Status.RESOLVED,
                dialectName = syntax,
                confidence = DialectDecisionEngine.Confidence.FALLBACK,
                source = DialectDecisionEngine.Source.SQL_SYNTAX,
                evidence = decision.evidence + DialectDecisionEngine.Source.SQL_SYNTAX,
            )
        }
        // 最后一层：用户在 IDEA 里配置的 SQL 方言（项目级 → 全局默认）。它比 MySQL 硬编码更贴近
        // 用户意图，也是「没有任何数据源」时唯一稳定事实。
        val inherited = platformInheritedDialect(project) ?: return decision
        return decision.copy(
            status = DialectDecisionEngine.Status.RESOLVED,
            dialectName = inherited,
            confidence = DialectDecisionEngine.Confidence.FALLBACK,
            source = DialectDecisionEngine.Source.IDEA_DIALECT,
            evidence = decision.evidence + DialectDecisionEngine.Source.IDEA_DIALECT,
        )
    }

    /**
     * 平台为项目/全局配置的 SQL 方言 → 插件注册方言名（未配置/GenericSQL/未收录方言 → null）。
     *
     * 只读平台内存映射（`getConfiguredMapping` / `getConfiguredDefaultSqlDialect`），无 EDT 限制；
     * [cn.song.mybatisplus.visualizer.execute.DialectPreMapping] 内已 runCatching 兜底。
     */
    private fun platformInheritedDialect(project: com.intellij.openapi.project.Project?): String? = runCatching {
        project ?: return null
        val id = cn.song.mybatisplus.visualizer.execute.DialectPreMapping.inheritedLanguageId(project)
            ?: return null
        IdeaSqlContextBridge.pluginDialectName(id)
    }.getOrNull()

    /**
     * EDT 只吃缓存；后台线程才真正扫描项目文件（慢操作隔离，T-ExecSlowOps 同款纪律）。
     *
     * T-DialectInferSmart：先问**来源模块**（模块内无结论再由 `forProject` 回落到项目级），
     * 模块级结论单独缓存，避免 A 模块的库被 B 模块的配置覆盖。
     */
    private fun projectEvidence(
        project: com.intellij.openapi.project.Project,
        module: com.intellij.openapi.module.Module? = null,
    ): ProjectDialectEvidence.Evidence? = runCatching {
        if (com.intellij.openapi.application.ApplicationManager.getApplication().isDispatchThread) {
            ProjectDialectEvidence.cachedOrNull(project, module)
                ?: (if (module != null) ProjectDialectEvidence.cachedOrNull(project) else null)
        } else {
            (if (module != null) ProjectDialectEvidence.forProject(project, module) else null)
                ?: ProjectDialectEvidence.forProject(project)
        }
    }.getOrNull()


    fun decision(context: cn.song.mybatisplus.visualizer.context.PreviewSourceContext): DialectDecisionEngine.Decision =
        decision(context.project, context.hostVirtualFile, context.sqlPsiFile, context.canonicalModuleKey)

    fun effective(context: cn.song.mybatisplus.visualizer.context.PreviewSourceContext): Dialect =
        decision(context).dialectName?.let { byName(it) } ?: MySqlDialect

    fun effective(
        project: com.intellij.openapi.project.Project? = null,
        sourceFile: com.intellij.openapi.vfs.VirtualFile? = null,
        sqlPsiFile: com.intellij.psi.PsiFile? = null,
        moduleKey: String? = null,
    ): Dialect = decision(project, sourceFile, sqlPsiFile, moduleKey).dialectName?.let { byName(it) } ?: MySqlDialect

    /**
     * T-TS-FixC：项目级有效方言模式（null=无项目上下文/项目级服务不可用，调用方按全局判定）。
     *
     * 复用 [cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.effectiveDialectAuto] 而非直读
     * `state.dialectAuto`：项目级方法内部已内置「总开关关闭 / dialectAuto=null → 跟随全局」回退语义，
     * 直读会把这层回退丢掉（T-TS-06 已在 SqlPreviewService 侧踩过同款）。
     */
    private fun projectDialectAuto(project: com.intellij.openapi.project.Project?): Boolean? =
        project?.let { p ->
            runCatching {
                cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.getInstance(p).effectiveDialectAuto()
            }.getOrNull()
        }

    /**
     * T-TS-FixC：项目级有效手动方言名（null=无项目上下文/项目级服务不可用，调用方按全局判定）。
     *
     * 同样复用 [cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.effectiveDialect]
     * （启用且非空才取项目值，否则已回退全局）。
     */
    private fun projectManualDialectName(project: com.intellij.openapi.project.Project?): String? =
        project?.let { p ->
            runCatching {
                cn.song.mybatisplus.visualizer.config.ProjectPluginSettings.getInstance(p).effectiveDialect()
            }.getOrNull()
        }
}
