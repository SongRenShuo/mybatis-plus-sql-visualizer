# T-OracleLimitShape —— Oracle 分页形态按 Hibernate 大版本决策

- 任务编号：T-OracleLimitShape
- 立项时间：2026-12-02 09:15
- 触发：T-CustomDaoPageArgs 落地时按「边界登记不实现」留了一条「旧版 Oracle 的 `ROWNUM` 改写」（`20261202-0830-T-CustomDaoPageArgs` §三 第一条）；顺着这条线用真实 `LimitHandler` 取证后，问题比「旧版 Oracle」更宽——**Hibernate 5.x 对 Oracle 一律 ROWNUM 包装，含 12c 方言类**
- 关联：`sql/Dialect.kt` 的 `Dialect.renderLimit`（尾段契约）、T-J10（`Pageable` → LIMIT）、T-CustomDaoPageArgs（自定义 DAO 分页实参）、`sql/ExplainSupport.kt`、`log/LogSqlRestorer.kt`
- 第一步（**本轮已落**，零渲染改动）：预览警示 + 文档口径 + 定向用例，见 §七；第二步（本册主体）为 `renderLimit` 契约扩展，**未实施**

---

## 〇、一句话结论

本仓 `OracleDialect` 渲染的 `FETCH FIRST m ROWS ONLY` / `OFFSET n ROWS FETCH NEXT m ROWS ONLY` 是
**12c+ 合法、与 5.x 真机语义等价**的形态，但**与 5.x 真机不同形**，且**11g 及以前语法非法**。
要让预览与「用户实际跑的 Hibernate」同形，靠的不是改 `renderLimit` 里的字符串，而是**改契约**——
`renderLimit` 只能表达「追加在语句尾部的一段」，而 Oracle 的 ROWNUM 分页本质是**包装整条语句**。
故本册立项：`renderLimit` 契约从「尾段」扩到「尾段 ∪ 包装」，形态按 **Hibernate 大版本 × Oracle 版本**决策。

---

## 一、实测读数（hibernate-core **5.6.4**，探针可复跑）

探针：取 `org.hibernate.dialect.pagination.LimitHandler`（各 Oracle 方言类 `getLimitHandler()` 的返回物），
对同一段 `<sql>` 调 `processSql(sql, new RowSelection(...))`，逐档记录产物。jar 取自 demo 工程
`jpa-jar-model-demo` 的 hibernate-core 5.6.4（Gradle 缓存同一份），**可随时复跑**。

| 方言类 | 参数档 | 5.6.4 产物 |
|---|---|---|
| `Oracle8iDialect` / `Oracle9iDialect` / `Oracle10gDialect` / `Oracle12cDialect` | max only（`setMaxResults(n)`） | `select * from ( <sql> ) where rownum <= ?` |
| `Oracle8iDialect` / `Oracle10gDialect` / `Oracle12cDialect` | offset + max（`setFirstResult(m)` + `setMaxResults(n)`） | `select * from ( select row_.*, rownum rownum_ from ( <sql> ) row_ … ) where rownum_ > ?` |

**读数结论**：**5.x 对 Oracle（含 12c 方言类）从不输出 `FETCH FIRST`**——一律 ROWNUM 包装。
只有 **Hibernate 6.x** 的 `OracleDialect`（12c+）才用 `OFFSET…FETCH`。

对照本仓现状（`sql/Dialect.kt:541-545`，`OracleDialect.renderLimit`）：

| 场景 | 本仓产物 | 5.6.4 真机 | 12c+ 合法性 | 11g 合法性 |
|---|---|---|---|---|
| 无 offset | `FETCH FIRST n ROWS ONLY` | ROWNUM 包装 | 合法、语义等价 | **语法非法** |
| 有 offset | `OFFSET m ROWS FETCH NEXT n ROWS ONLY` | ROWNUM 双层包装 | 合法、语义等价 | **语法非法** |

---

## 二、根因

`Dialect.renderLimit(limit: LimitClause): String` 的契约是「**可追加的尾段**」——15 个方言实现全是
返回一段拼在语句末尾的文本，8 个调用点也全是 `sql + "\n" + renderLimit(limit)`（清单见 §四）。

而 Oracle 的 ROWNUM 分页**不是尾段**：它必须把原语句整体包进内联视图
（`select * from ( <sql> ) where rownum <= ?`），offset 档还要再包一层（`row_` / `rownum_`）。
纯尾段写法在 11g **不存在**对应语法（`FETCH FIRST` 是 12c 才有的），在 5.x 则**写不出来**——
无论怎么调字符串拼接顺序，`renderLimit` 的返回值都无法把 `<sql>` 放到自己内部。

结论：**这不是渲染字符串的 bug，是契约表达力不足**。要「与 5.x 同形」或「支持 11g」，必须给
`renderLimit` 补一个「可包装」通道。

---

## 三、方案（契约扩展）

1. **新增包装通道**：`Dialect` 加
   `fun renderWrappedLimit(sql: String, limit: LimitClause): String?`（或等价：`renderLimit` 返回
   `sealed class LimitRender { Tail(text); Wrapped(sql) }`）。**默认返回 null = 不包装**，调用方回落
   现行为 `sql + "\n" + renderLimit(limit)` —— 其余 14 个方言**零改动、零产物变化**。
2. **调用点收敛成一个入口**：`Dialect.appendOrWrapLimit(sql, limit)`（先问包装、再回落尾段），
   8 处调用点全部改走它——否则「有的链包装、有的链尾段」会立刻分叉（与 T-PreviewChainNoise 同型坑）。
3. **形态决策矩阵**（顺序即优先级，先判 Oracle 版本、再判 Hibernate 版本）：

   | Hibernate | Oracle 版本 | 形态 |
   |---|---|---|
   | 5.x | 任意 | **ROWNUM 包装**（与真机同形） |
   | 6.x | ≥ 12c | `OFFSET…FETCH`（现行为） |
   | 6.x | ≤ 11g | **ROWNUM 包装**（`FETCH` 语法不存在，与 Hibernate 版本无关） |
   | 未知 | 未知 | 现行为（`FETCH`）+ 保留本轮已落的信息级警示 |

4. **版本探测途径与各自的不可靠点**（实施前必须先拍板，见 D-2）：

   | 途径 | 可靠点 | 不可靠点 |
   |---|---|---|
   | 依赖 jar 里的 hibernate-core 版本（读 `External Libraries` / 构建文件坐标 / jar `MANIFEST`） | 直接反映编译期版本，用户工程通常可读 | 运行时可能与编译期不同（`provided` 升级、容器自带、fat jar 内版本遮蔽）；坐标解析不出时静默失效（**不得**因此假定 6.x） |
   | `javax.persistence` vs `jakarta.persistence` 命名空间 | 一次判定即可分 5.x（javax）/ 6.x（jakarta） | 6.0/6.1 早期有 javax 兼容层；Spring Boot 3.0+ 才强制 jakarta——**Boot 2.7 + Hibernate 5.6** 与 **Boot 3.0 + 6.1** 可靠，中间的混搭不可靠 |
   | 配置里的 `hibernate.dialect`（`application.yml` / `persistence.xml` / `HibernateProperties`） | 值里直接带 `Oracle12cDialect` 等方言类名，能顺带判版本档 | 大量工程**不写**（自动探测）；写了也可能与实际运行不符（profile 覆盖）；只覆盖到「方言类」粒度，判不出 5.x/6.x 的形态差异 |

   三者都是**启发式**：探测失败必须回落「现行为 + 信息级提示」，不得静默猜一个形态。

5. **不改的东西**：`Dialect.renderLimit` 的现有实现与既有 14 方言产物；SQL 文本不加注释行（污染
   「复制 SQL」）；预览警示文案不再加长（已在 `oracleLimitShapeWarning`）。

---

## 四、影响面（实测清单）

### 4.1 `renderLimit` 调用点（`src/main`，实测 **8 处**）

| # | 调用点 | 所在链 |
|---|---|---|
| 1 | `actions/SelectedTableSqlTemplateActions.kt:55` | 快捷模板 Sample N Rows |
| 2 | `converter/jpa/JpaCrudOperationConverter.kt:406` | JPA `existsById` 的 `LIMIT 1` |
| 3 | `sql/SqlGenerator.kt:221` | SELECT 尾段（模型级分页） |
| 4 | `sql/SqlGenerator.kt:317` | DELETE 尾段（`supportsDeleteLimit`） |
| 5 | `sql/SqlGenerator.kt:368` | UPDATE 尾段 |
| 6 | `ui/SqlPreviewService.kt:1384` | `appendCustomDaoLimit`（T-CustomDaoPageArgs） |
| 7 | `ui/SqlPreviewServiceEnhancements.kt:216` | `applyJpaMethodEnhancements`（Pageable/Sort） |
| 8 | `ui/XmlPreviewService.kt:247` | XML 语句分页行（`paginationLimitLine`） |

另有 **15 个方言实现**（`override fun renderLimit`）+ 3 个共享辅助（`renderMySqlStyleLimit` /
`renderPgStyleLimit` / `renderLimitValue`）；反向生成侧 `reverse/JavaCodeGenerator.renderLimit` 是
**另一个私有函数**（只产 MySQL 形态的 `.last("LIMIT …")`），不在本契约内。

### 4.2 既有 `FETCH FIRST|FETCH NEXT` 命中（HEAD 实测：`src/main` **11 行** / `src/test` **41 行**）

> 口径说明：任务书写「36 处」；本分支 HEAD 实测按「含该字样的行」计是 main 11 + test 41 = 52 行，
> 其中 test 侧 **assert/contains 型 15 行**（其余是 KDoc、夹具字符串、语料）。以实测为准，不硬凑 36。

会翻（Oracle 产物一变即红，实施时必须同批改期望值或改判据）：

| 文件 | 行 | 断言 |
|---|---|---|
| `sql/DialectTest.kt` | 41 / 43-44 / 57 | `OracleDialect.renderLimit` 三档直断（`FETCH FIRST 10 ROWS ONLY` / `OFFSET 5 ROWS …` / 占位符档） |
| `sql/DialectTest.kt` | 371-376 | `SqlGenerator.generate(dialect = OracleDialect)` 整段黄金文本 |
| `actions/SampleSelectedTableActionLimitTest.kt` | 65-66 | Sample 模板 Oracle `FETCH FIRST 25 ROWS ONLY` |
| `ui/PaginationSimTest.kt` | 742 / 1012-1016 | Oracle 分页行 + 方言矩阵 |
| `sql/XmlPreviewSourceContextTest.kt` | 136-137 | `paginationLimitLine` Oracle 档 |
| `ui/SqlPreviewServiceJpaQueryTest.kt` | 294 / 329 | JPA `FETCH FIRST ? ROWS ONLY` |
| `ui/SqlPreviewServiceJpaTest.kt` | 270 | `OFFSET ? ROWS FETCH NEXT ? ROWS ONLY` |
| `ui/SqlPreviewServiceJpaCrudTest.kt` | 324 | `FETCH FIRST 1 ROWS ONLY` |
| `psi/jpa/CustomDaoPageArgsTest.kt` | Oracle 两例 | 本册第一步新加的警示用例只断 `ROWNUM`/`11g` 短语，**不随形态翻** |

不翻（输入面/工具面，与 Oracle 产物无关）：

- `reverse/SqlReverseParserTest.kt`、`reverse/ReverseRoundTripCorpus.kt`：反向解析**接受**三种分页形态，
  是输入宽容度，不是产物断言。
- `sql/verify/DialectDocTableGuardTest.kt`（9 行）：解析兄弟文档站的分页表，判的是「族」不是本仓产物——
  但 **Oracle 改 ROWNUM 后文档站该行要换族**，且该守卫 KDoc 里「Oracle 不得写 ROWNUM」的告警
  （`PAGINATION_ROWNUM` 分类）要同步订正，否则守卫会把自己改成红。

### 4.3 其他交互面

- `PreviewResult.paginationLimitLine`（面板重渲染时把 LIMIT 行带回主 SQL 尾部）：包装形态下**没有
  「一行尾段」可带**，需改成携带 `LimitClause` 由面板重渲染，或包装后直接产出整条 SQL。
- R12 分页 COUNT 包裹（`PaginationSimulator.wrapCountSql`）对包装形态的 SQL 仍成立（`SELECT COUNT(*)
  FROM (原SQL) TOTAL`），但 Oracle 的 `rownum` 别名会与外层 COUNT 冲突，需专门用例。
- 反向生成（SQL → Java `.last("…")`）遇到包装形态时无法还原成分页实参，只能降级注释——登记为已知边界。

---

## 五、验收判据

1. **形态矩阵逐格断言**：`Dialect` 层用「假 Hibernate 版本探测」注入三档（5.x / 6.x / 未知）×
   三档 Oracle 版本（11g / 12c / 未知），断言 9 格产物与 §三 矩阵逐格一致。
2. **零回归**：其余 14 方言的 `renderLimit` 产物逐字节不变（复用 `DialectTest` 四件套 +
   `DialectRenderDumpTest` 的 dump 对照）。
3. **调用点一致**：8 处调用点全部走统一入口——静态守卫（grep 型）断言 `renderLimit(` 只在
   `appendOrWrapLimit` 内部出现（防新链直接拼尾段）。
4. **探测失败回落**：探测抛异常/读不到版本时，产物 = 现行为 + 信息级警示（不得静默选 ROWNUM）。
5. **预览端到端**：Oracle + 分页的 JPA/自定义 DAO/XML 三条链各一例，断言产物形态与警示同源。

### 反向验证设计

- ① 把「包装通道」实现摘掉（`renderWrappedLimit` 恒 null）→ 矩阵用例的 ROWNUM 档**恰红**、
  FETCH 档与其余 14 方言全绿（证明用例有区分力且零波及）。
- ② 把版本探测改成「恒 6.x」→ 只有 5.x 档的 ROWNUM 断言红；「恒 5.x」→ 只有 FETCH 档红。
  两向都要跑，单向红不足以证明矩阵真的按版本分支。
- ③ 把统一入口拆回「各调用点自己拼尾段」→ 调用点守卫红（证明守卫不是空壳）。

---

## 六、决策点

| 编号 | 决策 | 建议 |
|---|---|---|
| D-1 | 包装通道**只为 Oracle 开**，还是接口通用 | 接口通用（默认 null）、**只有 Oracle 覆写**——SQL Server 的 `OFFSET…FETCH` 是真尾段，PG 系也是尾段，不需要包装 |
| D-2 | 版本探测口径：依赖 jar 版本 / javax·jakarta / `hibernate.dialect` 配置 | **三者按「强→弱」链式尝试**，任一命中即定档；全失败 → 现行为 + 警示（§三-4 表已列不可靠点） |
| D-3 | 12c+ 且探测不到 Hibernate 版本时的默认形态 | **维持 `FETCH`（现行为）**——12c+ 是当下主流，5.x 用户已有警示兜底；**不要**默认改成 ROWNUM（那会把 12c+ 用户从「与运行时同形」推成「不同形」） |
| D-4 | 是否保留 `FETCH` 作为 5.x 的可选项（设置项） | 暂不（设置项成本高、用户不该为此做选择；探测不出来就如实提示） |
| D-5 | 包装形态下 `paginationLimitLine` 的承载 | 改为携带 `LimitClause` 由面板重渲染（比「带一行尾段」更稳） |

---

## 七、实施记录

### 7.1 第一步（本轮已落，零渲染改动）

- **预览警示**：`ui/SqlPreviewServiceEnhancements.kt` 新增文件级 `oracleLimitShapeWarning(dialect, sql)`，
  判据 = 「方言是 `OracleDialect`」+「产物含**顶层**分页子句」（复用既有 `LIMIT_OFFSET_FETCH_CLAUSE`
  与 `JpaQueryEnhancer.containsTopLevelClause`，未新造判定）；在 `buildJpaPreviewResult`（JPA 一族
  8 条预览链的共用构建器）里**追加**（`；` 拼接，不覆盖）到 `warning`，并把「只有这一条提示」的
  情形标 `informationalWarning = true`（横幅走 `ℹ 说明` 而不是 `⚠ 预览未完整还原`——渲染本身完整）。
  文案：`Oracle 分页形态取决于 Hibernate 大版本：5.x（Spring Boot 2.x）一律包成 ROWNUM 子查询，
  6.x + 12c 才用 OFFSET…FETCH；Oracle 11g 及以前不支持 FETCH 语法`。
- **明确不做**：不改 `Dialect.renderLimit` 输出、不给 SQL 文本加注释行（注释会污染「复制 SQL」）。
- **文档口径**：`sql/Dialect.kt` 的 `OracleDialect` KDoc 补真机依据；
  `docs/架构设计/03-开发与测试指南.md` 新增 §4.2.2（分页形态的库版本边界，含实测表 + 三件事版本面
  不串的口径：分页语法 vs `ExplainSupport`（XE 11g 真机）vs `LogSqlRestorer`（11g ANSI 字面量实测））。
- **定向用例**（`psi/jpa/CustomDaoPageArgsTest`，不动既有 9 例口径）：Oracle+分页 → 警示含 `ROWNUM`
  与 `11g`（只断短语，防文案微调即红）；MySQL/H2+分页 → 无该警示；Oracle+无分页 → 无该警示；
  DELETE 无 WHERE（BlockAttack）+ Oracle+分页 → 原警示仍在（追加不覆盖）。
- **读数**：见 §7.2。

### 7.2 读数

- 定向 `CustomDaoPageArgsTest`：**13 例 0 失败 0 错误**（原 9 例 + 本册 4 例）。
- 反向验证：摘掉 `oracleLimitShapeWarning` 的调用与拼接 → **恰红 1 例**（`test_Oracle分页_警示含ROWNUM与11g`），
  「既有警示不被覆盖」一例**保持绿**（原警示本就还在，它的判据是「不被覆盖」而非「新提示在」）；
  还原后复绿 13/0。
- 全量 `testShards` / `verifyGate` 未在本地跑（交 CI）。

### 7.3 第二步（未实施）

§三 方案与 §五 验收判据待用户点名；D-1~D-5 需先拍板（尤其 D-2 版本探测口径与 D-3 默认形态）。
