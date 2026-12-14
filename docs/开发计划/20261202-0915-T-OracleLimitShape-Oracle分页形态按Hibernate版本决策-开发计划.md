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

### 7.3 第二步（契约扩展 + 形态决策，本轮已落）

#### 7.3.1 落了什么

1. **契约扩展**（§三-1/§三-2，D-1）：`sql/Dialect.kt` 新增
   `renderWrappedLimit(sql, limit, separator): String?`（**默认 null = 本方言不包装**，只有
   `OracleDialect` 覆写）+ 统一入口 `appendOrWrapLimit(sql, limit, separator)`（先问包装、再回落
   `sql + separator + renderLimit(limit)`）+ `limitTailLine(limit)`（**尾段形态的「一行分页文本」**，
   D-5 载体的取数口子）。**既有 15 个方言的 `renderLimit` 实现一行未改**；尾段分支
   不 trim、分隔符由调用点给（多行 `\n` / 压缩与模板内联 `" "`），故其余方言产物逐字节不变。
   `limitTailLine` 是为了让 §五-3 的静态守卫能写死「`renderLimit(` 只出现在 `Dialect.kt`」——
   否则 `ui/XmlPreviewService.kt` 取那一行尾段文本就得直接调 `renderLimit`，守卫只能给它开例外。
2. **Oracle 覆写**：形态按 `OracleLimitShapeContext` 的档位输出 ROWNUM 包装——单层
   `SELECT * FROM ( <sql> ) WHERE ROWNUM <= n`；`offset > 0` 双层
   `SELECT * FROM ( SELECT row_.*, ROWNUM rownum_ FROM ( <sql> ) row_ WHERE ROWNUM <= n ) WHERE rownum_ > m`
   （与 5.6.4 产物**同结构**，仅大小写/换行不同；探针读数见 §一）。
3. **8 处调用点全部改走统一入口**（grep 复核 §4.1 清单无新增）：`SelectedTableSqlTemplateActions` /
   `JpaCrudOperationConverter.existsById` / `SqlGenerator`×3（SELECT / UPDATE / DELETE 尾段）/
   `SqlPreviewService.appendCustomDaoLimit` / `SqlPreviewServiceEnhancements.applyJpaMethodEnhancements` /
   `XmlPreviewService.applyPaginationShared`。`SqlGenerator` 的三处是 StringBuilder 增量构建，
   改法是「取当前缓冲 → 入口返回整条 → 回写缓冲」（尾段分支等价于原来的 `append(nl).append(...)`）。
4. **形态决策**（§三-3，D-2/D-3）：新增 `sql/OracleLimitShape.kt`（**纯模型 + ThreadLocal 上下文，
   零平台引用**——`engine-jar` 的源集投影会把引用 `com.intellij.*` 的文件整份剔除并连带剔除
   「引用其声明」的 `sql/Dialect.kt`，故模型必须能进引擎源集）与 `sql/OracleLimitShapeProbe.kt`
   （三档探测 + 缓存 + 两个接线扩展 `withResolvedLimitShape` / `resolvedLimitShape`）。
   判据压成一行：**ROWNUM ⟺ 已知 5.x ∥ 已知 ≤11g**；其余（6.x + 12c/未知、全未知）维持 `FETCH`。
5. **D-5**：`PreviewResult.paginationLimitClause`（分页模型）新增，面板 `appendPaginationLimit` 用
   「当前方言 + 该模型」重渲染；`paginationLimitLine` 保留给尾段形态（既有断言不动），
   `PreviewResult.hasPaginationLimit` 收敛三处面板判据（载体判定 / 目标方言重渲染闸门）。
6. **`?` 序对齐**：包装形态下 `?` 出现序是「内层界（= offset+count）→ offset」，与尾段的
   「offset → count」相反——XML 链与自定义 DAO 链的参数来源清单在包装档**换序**，参数行才与 `?`
   位置对齐。

#### 7.3.2 探测档位实况（D-2「强→弱」链，别按「计划写了三档」就当三档都能用）

| 档 | 途径 | 实况 | 已登记边界 |
|---|---|---|---|
| ① | 依赖里的 `hibernate-core` 版本 | **已实现且用真实库条目验证**：逐模块读 `ModuleRootManager.orderEntries` 的 `LibraryOrderEntry.libraryName`（`Maven: org.hibernate:hibernate-core:5.6.4.Final` / Gradle 同形）。**只认库条目，不解析 `pom.xml`/`build.gradle` 正文**——IDE 解析出的库版本已是「构建文件坐标」的最终结果，读正文严格更弱（注释、`dependencyManagement`、属性占位符都会骗它）。 | 非 Maven/Gradle 命名的库、`provided` 升级/容器自带/fat jar 遮蔽读不到 → 本档未知，继续下一档；**不因此假定 6.x** |
| ② | `javax.persistence` vs `jakarta.persistence` | **已实现**：`JavaPsiFacade.findClass` 查 `jakarta.persistence.Entity` / `javax.persistence.Entity`（`allScope`）。 | 两档同时可解析（6.0/6.1 混搭、`hibernate-core-jakarta` 变体）→ 本档未知（不猜） |
| ③ | 配置里的 `hibernate.dialect` 类名 | **已实现**：`application*` / `bootstrap*` / `persistence.xml` / `hibernate.cfg.xml`，三种写法（点分键、XML 属性、YAML 嵌套块；注释行不算生效配置）。**只给 Oracle 版本维度**（`Oracle10g`→≤11g；`Oracle12c`/裸 `OracleDialect`→≥12c）。 | 不写方言（自动探测）→ 未知；profile 覆盖/多文件取值冲突 → 不猜；判不出 Hibernate 大版本（§三-4 已登记） |

**没有实现的那一档与理由**：计划 §三-4 把「依赖 jar 里的 hibernate-core 版本」写成
「External Libraries / 构建文件坐标 / jar `MANIFEST`」三选一——本轮取**库条目**这一路，
**没有**另做「构建文件正文解析」与「jar MANIFEST 扫描」：前者弱于库条目（上面已说），后者要打开
每个依赖 jar 读清单（成本高、且库条目名通常已带版本）。**没有**做「运行时版本」（容器自带 jar
遮蔽）——静态不可得，如实标未知并回落 `FETCH`。

**单测模式的闸**：`OracleLimitShapeProbe.enabled` 在单测环境为 `false`（语义用例走
`configFilesForTest` / `shapeForTest` 缝）——理由同 `ProjectDialectEvidence`：测试 classpath 是插件
测试自身（平台 jar + 测试依赖），不是用户工程，放它去读会把别的用例断言污染成任意档。

**缓存**：`ProjectRootModificationTracker` 结构版本（库/模块/文件增删才涨，打字不涨）+ TTL 30s
（改已有配置正文这类结构版本看不见的修改靠它兜底）+ 项目身份（弱引用，不持 `Project`）。

#### 7.3.3 与真机的差异（**内联字面量 vs `?`**，如实登记，不假装逐字一致）

- 真机 5.6.4 一律用绑定参数（`rownum <= ?`）；本仓预览对**字面量**实参内联成 `rownum <= 10`
  （与 `LIMIT 10` 的既有预览口径一致，用户拷走可直接执行），对**非字面量**输出 `?`。
- 双层包装的内层界在真机是 `offset + max` 的**合成绑定值**；本仓两个实参都是字面量时直接算成
  `rownum <= 20`，任一是占位符时输出 `?`，并把参数来源按 `?` 出现序换序。于是「非字面量 + 有 offset」
  这一格存在语义差：**内层 `?` 实为 offset+count 的合成值，参数行显示的是 count 的来源**。该差异
  仅影响参数行标注，不影响 SQL 形态；用例 `test链路非字面量_问号与参数行` 钉住了顺序。
- 包装形态的 `compactSql` 同样走包装（分隔符传 `" "`），故压缩视图里包装片段是内联的。

#### 7.3.4 读数（本地，`--offline`）

- **定向新增**（`psi/jpa/OracleLimitShapeTest`）：**24 例 0 失败**（矩阵 9 格 + 其余方言逐字不变 2 例 +
  §五-3 调用点一致性静态守卫 1 例 + 探测三档 5 例 + 纯函数 2 例 + 预览链 5 例，含 XML 链的 D-5 断言）。
  > 23 → 24 是 §7.3.7 补的守卫（原 23 例时 §五-3 未实施）。
- **回归合并**（一次 `test --tests` 调用，**40 个类 / 465 例 0 失败 0 错误 0 跳过**）。逐类：
  `OracleLimitShapeTest` 24 / `CustomDaoPageArgsTest` 13 / `CustomDaoHqlLocatorTest` 27 /
  `Junit3SemanticsGuardTest` 5 / `BannedApiSourceScanTest` 15 / `OrmNamingStrategyDomainGuardTest` 3 /
  `GuardSelfTestCoverageMetaGuardTest` 8 / `DialectTest` 21 / `DialectExplainTest` 26 /
  `XmlPreviewSourceContextTest` 6 / `SqlGeneratorTest` 21 / `DialectGoldenDbTest` 11 /
  `DialectXcFamilyTest` 15 / `DialectXcFamily3Test` 8 / `DialectRenderDumpTest` 1 /
  `DialectH2VerificationTest` 14 / `DialectDocTableGuardTest` 9 / `DialectDocGoldenTest` 13 /
  `DialectGateRenderDialectTest` 14 / `PaginationSimTest` 37 / `DeleteTailLimitPreviewTest` 3 /
  `SqlPreviewPanelDialectGateUxTest` 9 / `SqlPreviewServiceJpaTest` 10 / `SqlPreviewServiceJpaQueryTest` 21 /
  `SqlPreviewServiceJpaQueryDeepTest` 16 / `SqlPreviewServiceJpaCrudTest` 23 /
  `SqlPreviewServiceJpaEmbeddedNestedPathTest` 4 / `XmlPreviewServiceProjectDialectTest` 1 /
  `CrudSqlPreviewPanelRenderTest` 5 / `SampleSelectedTableActionLimitTest` 5 / `CrudSqlPreviewFlowTest` 4 /
  `DeleteTailLimitTest` 9 / `UpdateLimitGeneratorD305Test` 7 / `UpdateTailLimitWrapperD305Test` 2 /
  `UpdateLimitImpactD305Test` 3 / `MdsWriteLimitD305Test` 2 / `ExecutionDialectGateTest` 21 /
  `LogEntryPreviewDialectTest` 4 / `PsiDialectTest` 1 / `PerfRulesBatch4Test` 24。
  > **`--tests` 只认类名、不认文件名**：`WriteLimitD305Test.kt` 里声明的是
  > `UpdateLimitGeneratorD305Test` / `UpdateTailLimitWrapperD305Test` / `UpdateLimitImpactD305Test` /
  > `MdsWriteLimitD305Test` 四个类，按文件名写 `--tests "...WriteLimitD305Test"` **静默匹配零个类**
  > 且不报错（其余 include 命中就不算失败）。本轮踩到并已按类名逐条写全——D305 族正好覆盖
  > `SqlGenerator` 的 UPDATE / DELETE 尾段（本轮改过），漏掉会留下真空档。
- 全量 `testShards` / `verifyGate` 未在本地跑（交 CI）。

#### 7.3.5 三条反向验证（先红后绿，读数在册）

**① `appendOrWrapLimit` 忽略包装、恒走尾段** → **恰红 10 例**（全部是 ROWNUM 族）：
`test5x档_字面量0行10_单层ROWNUM包装`、`test5x档_字面量10行10_双层ROWNUM包装`、
`test6x档_11g_ROWNUM包装`、`test未知Hibernate但已知11g_ROWNUM包装`、`test非字面量_问号占位与参数序`、
`test链路5x_首行0_单层包装`、`test链路5x_首行10_双层包装`、`test链路6x11g_包成ROWNUM`、
`test链路非字面量_问号与参数行`、`test链路XML_5x包装且D5改为携带模型`；**其余 13 例保持绿**（`6x档_12c_维持FETCH`、`全未知_维持FETCH现行为`、
`链路6x12c_维持FETCH`、`链路形态未知_维持FETCH且警示仍在`、**其余方言尾段逐字不变 / 压缩分隔符逐字不变**
两例、探测三档与闸关闭四例、配置文本/版本映射两例）。还原后复绿 23/0（本轮 ① 读数取自
23 例的用例集——§7.3.7 的守卫当时还没写；补上守卫后的最终绿读数是 24/0，见 §7.3.4）。

**② 版本探测恒返回「未知」**（`resolve` 无条件 `UNKNOWN`）→ **恰红 8 例**：
`test链路5x_首行0_单层包装`、`test链路5x_首行10_双层包装`、`test链路6x11g_包成ROWNUM`、
`test链路非字面量_问号与参数行`、**`test链路XML_5x包装且D5改为携带模型`**（链路档 5.x/11g 全红，
含 XML 链——它同样经 `resolve` 取形态）+ `test探测档1_hibernateCore5库条目`、
`test探测档1_hibernateCore6库条目`、`test探测档3_dialect配置给Oracle版本维度`（探测三档自身）；
**`test链路6x12c_维持FETCH` 与 `test链路形态未知_维持FETCH且警示仍在` 仍绿**（正是 D-3 的判据：
未知 → 维持 `FETCH`），Dialect 层 9 例（注入形态、不经探测）全绿。还原后复绿 24/0。
> 口径订正：本行原记「恰红 7 例」并漏了 `test链路XML_5x包装且D5改为携带模型`。本轮实测该例同红
> （XML 链的形态也走 `resolve`，与其余链路同源），故按实测改 8 例并补名。原 7 例的清单本身没错，
> 只是少列了一例——不是判据变化。

**③ Oracle 覆写恒返回 null** → **与 ① 同集合**：同为上述 10 例同名红、13 例绿（逐名比对过，
不是「看起来一样」）。还原后复绿 23/0。

**④ §五-3 调用点守卫的灵敏度**（计划册 §五「反向验证设计」第三条，本轮随守卫一并补跑）：
把 `ui/XmlPreviewService.kt` 的尾段文本取数改回 `dialect.renderLimit(limitClause)` →
`test调用点一致性守卫_限定renderLimit只在Dialect内出现` **恰红 1 例**，失败消息直接点名
`XmlPreviewService.kt:262`；其余 23 例全绿（说明守卫只咬「调用点自己拼尾段」，不误伤产物断言）。
还原后复绿 24/0。**这条证明守卫不是空壳**——没有它，8 处调用点任何一处回退成手拼尾段都不会有
任何用例变红（其余 14 方言产物完全正常，功能用例全绿）。

> 口径说明：任务书写「① → Oracle 5.x 两例恰红」。实测红面比两例大，因为用例集按 §五-1 的
> **九格矩阵**写（5.x 两格 + 6.x×11g 两格 + 未知×11g 一格 + 非字面量一格 + 链路四格同源），
> ①③ 会把「所有应当包装的格」一起打红、② 会把「所有依赖探测定档的格」一起打红——这正是
> 「矩阵真的按版本分支」的证据；**FETCH 档与其余 14 方言的逐字对照在三条反向里始终绿**，
> 说明用例既有区分力又没有波及面。

#### 7.3.6 遗留项

1. **文档站分页表**仍把 Oracle 写成 `OFFSET…FETCH` 一族（`sql/verify/DialectDocTableGuardTest` 解析的
   兄弟文档站表格）。形态决策落地后「Oracle 从不写 ROWNUM」这句在**探测到 5.x/≤11g 时**已不成立，
   但该守卫的 `PAGINATION_ROWNUM` 分类与两条自证用例（`漂移自证_ROWNUM写法被抓`）钉的是「文档表
   不得把 ROWNUM 写成唯一形态」——本轮**不动**该守卫（改分类会把既有断言变成红，属改判据凑绿），
   待文档站该行改成「按 Hibernate 版本分档」时一并订正 KDoc 口径。
   > ✅ **已于 2026-12-05 收口**（`T-DialectDocGuardTiering`，见
   > `20261205-2150-T-DialectDocGuardTiering-文档守卫认Oracle分页按Hibernate版本分档-开发计划.md`）：
   > 文档站中英两页已提交部署（`2f4661c` / `07db29d`）；守卫新增「分档」族，Oracle 实现族改为直接喂
   > `OracleLimitShape.usesRownumWrapper` 求值；「无条件 ROWNUM」仍红、「只写 `OFFSET…FETCH`」判「未分档」。
   > 反向验证 R1/R2/R3a/R3b 四轮全中，教训 L149。
2. **反向生成**（SQL → Java `.last("…")`）遇到包装形态无法还原成分页实参，仍按已知边界降级（§4.3）。
3. **运行时版本**（容器自带/fat jar 遮蔽的 hibernate-core）静态不可得，一律回落 `FETCH` + 既有警示。

#### 7.3.7 收口轮（2026-12-02 11:00 应用重启中断后的续跑，读数与口径订正）

上一轮在跑反向验证时被应用重启杀掉，进程没走到还原那一步，于是盘上留着一处**注入态**：

- `sql/OracleLimitShapeProbe.kt` 的 `resolve` 首行残留 `if (true) return OracleLimitShape.UNKNOWN`。
  这就是反向 ② 的注入本身（**不是**实现缺陷、也不是断言口径错）。后果与 ② 的读数完全一致：
  `OracleLimitShapeTest` 读 **23 例 / 8 红 / 0 错 / 0 跳过**，8 条红全部是「应当包装却回落 `FETCH`」或
  「探测应得 H5/H6 却得 null」——逐条与 §7.3.5 ② 的清单对得上（含 `test链路XML_5x包装且D5改为携带模型`）。
  摘掉该行后复绿 **23/0**，随后补上守卫到 **24/0**。**教训**：反向注入必须带可检索标记并在同一命令里
  成对还原，否则进程一死就变成「盘上的红」，下一个人会误判成实现没写完。

同轮补上两件上一轮漏掉的东西：

1. **§五-3 的静态守卫此前根本没写**（上一轮 §7.3.4 却按「已落」记了读数）。本轮新增
   `test调用点一致性守卫_限定renderLimit只在Dialect内出现`：判据是「**限定**调用 `.renderLimit(` 在
   `src/main` 只出现在 `sql/Dialect.kt`」——限定调用正是「调用点手上有个 `Dialect` 实例」的机器形态；
   裸名字会误伤 `Dialect` 自身的声明/15 个 `override` 与 `reverse/JavaCodeGenerator` 的**私有**
   `renderLimit`（不同符号，§4.1 明示不在契约内），逼守卫开例外。灵敏度已反向验证（§7.3.5 ④）。
2. **`Dialect.limitTailLine(limit)`**：为了让上面那条守卫不必开例外而新增的取数口子——`ui/XmlPreviewService.kt`
   取「一行尾段文本」装进 `paginationLimitLine` 时不再直接调 `renderLimit`。语义就是「尾段形态的
   一行分页文本」，包装形态下该载体为 null、改由 `paginationLimitClause` 承载（D-5）。

**一处既有守卫的口径订正**（`execute/ExecutionDialectGateTest.kt:290`，依据写在该行注释里）：
它原本断言 `SelectedTableSqlTemplateActions.kt` 的源码文本含 `"renderLimit"`，而本轮把该文件的分页
渲染收敛到 `appendOrWrapLimit` 后该字符串消失 → 红。**这不是「改断言凑绿」**：该行要守的不变式是
「样例模板的分页必须走**捕获到的那个方言实例**的渲染器，而不是手写 SQL 或全局默认方言」，而
§三-2 / §五-3 明确禁止调用点直接调 `renderLimit`——两条守卫若都保留会互相矛盾（合规反而红）。
故判据跟到新入口 `appendOrWrapLimit`（只存在于 `Dialect` 上、尾段分支就是 `renderLimit(limit)`、
包装分支也只读该实例形态，等价），捕获关系本身仍由紧邻的 `DialectRegistry.effective(project, sourceFile)`
断言独立钉住。

### 7.4 真机 GUI 验收（2026-12-02，沙盒 `build/MPSV-INHERIT`，方言强制 Oracle）

工程 `mybatis-plus-sql-visualizer-demo`，`.idea/mp-sql-visualizer-project.xml` 置
`useProjectSettings=true` / `dialectAuto=false` / `dialect=Oracle`；面板角标读数
「**方言: Oracle（手动指定）  表: WMS_INVENTORY**」。语料同上（`WmsInventoryInheritedQueryService.findByBoxNo`）。

**真机产物**：

```sql
SELECT
    *
FROM (
    SELECT
        inv.id, inv.box_no, inv.qty_base_qty
    FROM WMS_INVENTORY inv
    WHERE inv.box_no = ?
        AND inv.qty_base_qty > 0
    ORDER BY inv.id
)
WHERE ROWNUM <= 10
```

判别点：
- **`WHERE ROWNUM <= 10` 单层包装** ← 工程依赖 `hibernate-core 5.6.4`（探测档 ① 命中 H5）⇒ 走 ROWNUM，**不是** `FETCH FIRST`；
- 内层 SELECT/WHERE/ORDER BY 与 H2 档逐字一致（继承修复与分页实参在包装形态下同样生效）；
- 真机 `LimitHandler` 是 `rownum <= ?` 绑定参数，预览内联 `<= 10`——**这个差异 §7.3.3 已登记**，此处不重复；
- 面板**信息级横幅（ℹ）**：本帧未截到横幅区域，**状态＝未确认**（不写成已确认）。

**证据**：用户 2026-12-02 12:44 截图（预览面板全文）；证据帧目录 `build/MPSV-INHERIT-shots/`。

**结论**：形态决策真机闭环通过（证据级别＝真机 GUI 实测）；横幅呈现级别＝未确认。
