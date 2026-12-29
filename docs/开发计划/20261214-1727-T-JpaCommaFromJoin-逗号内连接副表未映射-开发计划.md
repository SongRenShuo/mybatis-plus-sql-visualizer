# T-JpaCommaFromJoin：逗号式内连接 `FROM A a, B b` 副表未映射（表名/列名/SELECT 展开）

- 立项日期：2026-12-14 17:27
- 来源：用户反馈——HQL 用**逗号内连接**（隐式 JOIN）时，第二个表不做 HQL→SQL 转换：
  ```
  -- 输入
  SELECT * FROM WmsA a, WmsB b WHERE a.wmsId = xx AND b.WmsId = xx
  -- 现产物（首表已转、次表原样）
  SELECT * FROM Wms_A a, WmsB b WHERE a.wms_id = xx AND b.WmsId = xx
  ```
- 等级：P1（预览 SQL 复制出去在 MySQL 直接报错 / 静默错列，属「产物不可执行」类缺陷）
- 影响链：`HqlConverter` 与 `JpqlConverter` **共用**同一套别名/实体/属性映射内核，故两条链同缺陷
- 交付范围：**本次只做复现 + 根因 + 开发计划**（用户明确要求），不落生产修复代码
- 状态：**已实施**（2026-12-15，集成分支 `integration/T-JpaCommaFromJoin`，未合 master）

---

## 一、复现（真实读数）

### 1.1 demo 语料已补用例

原 demo 只有 `LEFT JOIN ... ON`（形态 1）与显式 `JOIN`，**没有逗号内连接用例**，按要求已补：

- `mybatis-plus-sql-visualizer-demo/jpa/jpa-hibernate-demo/src/main/java/cn/song/jpademo/service/HibernateTemplateDemoService.java`
  新增接口方法 `findByCommaInnerJoin(String warehouseId, String asnCode)`（形态 20，含复现说明）。
- `.../service/impl/HibernateTemplateDemoServiceImpl.java`（+ `import cn.song.jpademo.entity.WmsAsn;`）新增实现：
  ```java
  @Override
  public List<WmsDockBooking> findByCommaInnerJoin(String warehouseId, String asnCode) {
      String hql = "from WmsDockBooking booking, WmsAsn asn "
              + "where booking.warehouseId = :warehouseId "
              + "and asn.warehouseId = :warehouseId "
              + "and asn.asnCode = :asnCode";
      return commonDao.findByQuery(hql,
              "warehouseId", warehouseId, "asnCode", asnCode);
  }
  ```
  预期正确产物：`from wms_dock_booking booking, wms_asn asn where booking.warehouse_id = ? and asn.warehouse_id = ? and asn.asn_code = ?`
  现实际产物：`WmsAsn` 不换表、`asn.asnCode` 不映射（`asn.warehouseId` 因与首表同名列而「碰巧」映射对）。

### 1.2 转换器级实测（2026-12-14，`HqlConverter.convertWithEntityResolver` 直跑）

夹具：`WmsA(table=Wms_A, id, wmsId→wms_id)`；`WmsB(table=wms_b, id, wmsId→wms_id, asnCode→asn_code)`。

| # | 输入 HQL | 现产物 | 问题 |
|---|---|---|---|
| 1 | `SELECT * FROM WmsA a, WmsB b WHERE a.wmsId=:x AND b.wmsId=:x` | `SELECT * FROM Wms_A a, WmsB b WHERE a.wms_id = ? AND b.wms_id = ?` | **`WmsB` 未换表名**（应 `wms_b`）；`b.wms_id` 是**借用根表列清单**碰巧对 |
| 2 | `SELECT * FROM WmsA a, WmsB b WHERE a.wmsId=:x AND b.asnCode=:y` | `SELECT * FROM Wms_A a, WmsB b WHERE a.wms_id = ? AND b.asnCode = ?` | `b.asnCode` **未映射**（应 `b.asn_code`），降级「未映射」保留原文 |
| 3 | `SELECT a, b FROM WmsA a, WmsB b WHERE b.asnCode=:y` | `SELECT a.id, a.wms_id, b FROM Wms_A a, WmsB b WHERE b.asnCode = ?` | 根别名 `a` 展开正确，**副表别名 `b` 残留裸词**（MySQL 1054 Unknown column 'b'） |
| 4（对照） | `SELECT a FROM WmsA a JOIN WmsB b ON a.id=b.id WHERE b.asnCode=:y` | `SELECT a.id, a.wms_id FROM Wms_A a JOIN wms_b b ON a.id=b.id WHERE b.asn_code = ?` | **显式 JOIN 全对** → 缺陷仅限逗号列表 |

> 复现锚点测试：`src/test/kotlin/cn/song/mybatisplus/visualizer/converter/jpa/HqlCommaFromInnerJoinReproTest.kt`
> —— 三条「期望正确产物」用例现为 `@Ignore`（红），待本券修复转绿；「显式 JOIN 对照」今天即绿作回归护栏。

---

## 二、根因

一句话：**整条映射管道只在 `FROM <实体>` / `JOIN <实体>` 两个关键字位置找表，逗号分隔的 FROM 列表项从来不被当成「表引用」解析。** 一处漏，三处连锁。

1. **别名作用域（致命）** — `converter/jpa/JpaAliasTableResolver.kt:127-130` 的 `TABLE_REFERENCE` 只匹配 `FROM|JOIN <ident> [AS] <alias>`。`FROM WmsA a, WmsB b` 里的 `, WmsB b` 不是以 FROM/JOIN 开头 → `b` 不进 `byAlias`、`WmsB` 不进 `entityTableNames`。
   该边界在 KDoc `:117` 有明确记载：「也不支持逗号分隔的 FROM 列表（`from A a, B b`）——HQL 已废弃形态，同样走兜底」。
2. **表名替换** — `JpaFromEntityMapper.kt:42-43` 的 `ENTITY_REFERENCE` 同样是 FROM/JOIN-only，且 `HqlConverter.mapEntityToTable`（`HqlConverter.kt:392`）只替换**根实体名** → `WmsB` 无人替换；显式 JOIN 反而有 `mapSubqueryEntities` 兜底替换（故对照用例全对）。
3. **属性映射「借用根表」（隐蔽、可致错列）** — `JpaAliasPropertyMapper.mapPropertyPath`（`JpaAliasTableResolver.kt:384`）`val table = owner ?: rootTable`：限定符 `b` 不在 `byAlias` → 回落到**根表列清单**。根表恰好有同名属性时给出「看似对其实来源错」的列名（用例 1）；根表没有时报「未映射」保留原文（用例 2）。更糟：因 `b` 也不在 `knownQualifiers`，`:378` 的「已声明却解析失败必须降级」守卫不触发 → 静默借用，无警示。
4. **SELECT 展开** — `SelectClauseExpander.parseAliasColumns`（`SelectClauseExpander.kt:119`）只登记 rootPattern（首个表）+ JOIN 别名，逗号列表项不登记 → `SELECT b` 落不到展开分支，残留裸别名（用例 3）。

> 为什么 `a` 一切都对：根实体由 `HqlEntityNameExtractor.extract`（首个 FROM）取到 → 根表 `TableInfo` 齐备，root alias 天然在 scope 里。缺陷专属于「第二个及以后」的 FROM 逗号项。

---

## 三、修复方案（下一步实施，非本次交付）

### 3.1 核心：抽一个共享 FROM 子句解析器

新增 `converter/jpa/JpaFromClauseParser.kt`（无状态）：
- 定位**顶层** `FROM`，取 FROM 区段（到 `WHERE/GROUP BY/ORDER BY/HAVING/UNION/SET/LIMIT` 或顶层 `)` 止）；
- 用**括号深度感知**的顶层逗号切分（现成逻辑：`SelectClauseExpander.splitTopLevelCommas` 提为共享）；
- 每项产出 `TableRef(entityName, alias, isJoin)`：
  - 逗号项：`^实体 [AS] 别名`，以 JOIN 族关键字开头或 `(` 开头的项跳过（派生表/子查询不动）；
  - JOIN 项：沿用既有 `JOIN 实体 [AS] 别名`。
- 保持「解析不出就不猜」原则：非标识符开头的项原样跳过。

### 3.2 消费方改造

| 位置 | 改动 |
|---|---|
| `JpaAliasTableResolver.resolveAliases` | 遍历 `JpaFromClauseParser.parse(sql)` 的全部 `TableRef`（含逗号项）登记 `byAlias`/`knownQualifiers`/`entityTableNames`；`KNOWN` 收录逗号别名 → 即便副表实体解析失败也走「降级不借用」，消除错列 |
| `JpaFromEntityMapper.mapSubqueryEntities` | 用共享解析器的实体名集合替换自身 `ENTITY_REFERENCE`（或复用 `scope.entityTableNames` 遍历替换），覆盖逗号项表名替换 |
| `SelectClauseExpander.expand` | 增加副表列来源（建议签名 `expand(sql, table, secondaryTables: Map<String, TableInfo> = emptyMap())`，由 Hql/Jpql 调用方传 `scope.byAlias`）；`parseAliasColumns` 用共享解析器登记逗号别名；`renderColumns` 按别名取对应 TableInfo 列清单，未知仍降级 `alias.*` |
| `HqlConverter`/`JpqlConverter` | 第 9 步调用 `SelectClauseExpander.expand(sql, table, scope.byAlias)`；其余编排不变（scope 已在步 6.5 产出） |

### 3.3 明确不做 / 边界

- 不解析派生表 `FROM (SELECT ...) x`、`LATERAL`、`CROSS APPLY`（跳过不动）。
- 无别名的裸属性在**多表**下仍按根表映射（既有口径不变，本次只补「别名限定」路径）。
- 不改 `JpaJoinRewriter`（显式 JOIN 已正确，勿动）。

### 3.4 lane 拆分与预估

- **Lane A（内核）**：`JpaFromClauseParser` + `JpaAliasTableResolver` + `JpaFromEntityMapper`。~1.5h。产出：scope 含逗号别名；单测（见 §四 A）。
- **Lane B（展开+接线）**：`SelectClauseExpander` 副表列 + 两转换器传参。依赖 A。~1h。产出：`SELECT b` 正确展开。
- **Lane C（验证+文档）**：去掉复现测试 `@Ignore` 转绿；补 demo 语料 Heavy 端到端用例；回归；回填本计划与验收文档。依赖 A、B。~1.5h。

改动文件（预计）：
`JpaFromClauseParser.kt`(新)、`JpaAliasTableResolver.kt`、`JpaFromEntityMapper.kt`、`SelectClauseExpander.kt`、`HqlConverter.kt`、`JpqlConverter.kt` + 测试 3~4 个。

---

## 四、验收标准（可量化）

**A. 转换器单测（必须全绿）**
- [ ] `HqlCommaFromInnerJoinReproTest` 去掉 3 个 `@Ignore` 全绿：副表换表名 / 副表属性按副表列映射 / `SELECT b` 展开为列清单。
- [ ] 「显式 JOIN 对照」保持绿（不回归）。
- [ ] 新增：逗号 + 显式 JOIN 混排；`SELECT *`（不展开但两表换名）；二次转换幂等（`convert(convert(x))` 稳定）；字面量内 `from WmsB` 不被误替换。
- [ ] 副表实体解析失败时：别名进 `knownQualifiers`，属性**降级不借用根表**（断言不产出根表错列，且 `degradations` 有「副表实体元数据缺失」）。
- [ ] JPQL 链同用例（`JpqlConverter`）产物与 HQL 链逐字一致。

**B. demo 语料端到端**
- [ ] `jpa-hibernate-demo` 形态 20 `findByCommaInnerJoin`：`HqlQueryLocator.locate → JpaEntityResolver.resolve → HqlConverter.convert → SqlGenerator.generate` 全链产物含 `wms_asn asn` / `asn.asn_code`，无 `WmsAsn` 残留。
  > 注意 demo 仓已物理分层为 `jpa/jpa-hibernate-demo`（旧用例写的 `../mybatis-plus-sql-visualizer-demo/jpa-hibernate-demo` 已失效）——新用例的 `demoRoot` 要用**多级回退**（`jpa/` 前缀 + 旧路径），参照 `MapParamsGenericBaseDemoPipelineTest.demoRootCandidates()`。
- [ ] gutter 图标：该 `commonDao.findByQuery` 调用恰 1 枚（不破坏 `DemoRecognitionTest`）。

**C. 门禁**
- [ ] 最小门禁：`./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"` 通过（约 34s）。
- [ ] **仅当新增/改名测试类**时追加 `./gradlew testFast`（~326s）；如新增 `Guard*`/`*SourceScanTest` 类须在同一提交登记进元守卫 `GUARD_CLASSES`。

**D. 反例闸（防「测了但测错」）**
- [ ] 修复后**回退**本次内核改动，A 组用例必须重新变红（证明用例真的钉住了缺陷，而非恒绿）。

---

## 五、文档登记

- 本计划登记 `docs/索引/开发计划.md`。
- 修复完成后：验收写 `docs/验收文档/20261214-T-JpaCommaFromJoin-...-验收文档.md`；踩坑（「逗号 FROM 列表三扫描器同源漏解析」）入 `docs/LESSONS.md`。
- demo 侧变更（形态 20）随 demo 仓本地提交，不 push（遵守「push/merge/tag 前确认」）。

---

## 六、实施记录（2026-12-15）

- 车道提交（各自 worktree + 分支）：
  - Lane A 内核：`lane/T-JpaCommaFromJoin-kernel` @ `d8b3a298b` —— 新增 `JpaFromClauseParser`（FROM 子句表引用共享解析器），`JpaAliasTableResolver` / `JpaFromEntityMapper` 接入；`HqlCommaFromKernelTest` 14 例。
  - Lane B 展开：`lane/T-JpaCommaFromJoin-expand` @ `894af423e` —— `SelectClauseExpander.expand(..., secondaryTables)` + `parseAliasColumns` 逗号项登记，Hql/Jpql 两链传 `scope.byAlias`；`SelectClauseExpanderCommaJoinTest`。
  - Lane C 护栏：`lane/T-JpaCommaFromJoin-boundary` @ `04152c47c` —— `HqlCommaFromJoinBoundaryTest` 10 例（修复前基线全绿）。
- 集成：三条 lane `--no-ff` 合入 `integration/T-JpaCommaFromJoin`；`HqlCommaFromInnerJoinReproTest` 三条 `@Ignore` 去掉后转绿；新增 `DemoJpaCommaFromJoinPipelineTest`（demo 语料形态 20 Heavy 端到端，夹具缺失时跳过、`MSW_DEMO_REQUIRED=1` 强制）。
- 纯逻辑 JPA 测试（26 个测试类）：**551 例 0 失败**（含 repro 4、kernel 14、expand、boundary 10、既有 Hql/Jpql/Criteria/MapParams/PartTree 全量）。
- demo 仓：`lane/T-JpaCommaFromJoin-demo-case` @ `8fad12fe`（形态 20 `findByCommaInnerJoin`）。
- 门禁与平台用例（本地实测）：`GuardSelfTestCoverageMetaGuardTest` BUILD SUCCESSFUL（6m03s，含全量 compileTestKotlin）；`DemoJpaCommaFromJoinPipelineTest` 2/2 通过（`MSW_DEMO_REQUIRED=1`，产物 `... from wms_dock_booking booking, wms_asn asn where booking.warehouse_id = ? and asn.warehouse_id = ? and asn.asn_code = ?`，degradations 空）；`HqlAliasColumnMappingTest` + `JpaSubqueryAdvancedHqlTest` 平台用例通过。
- CI：集成分支已推送双端；手动门禁 `build-plugin.yml` mode=tests 首轮（run `49440422609`）`test (2)` 红——**原因**：CI 克隆 demo master，形态 20 `findByCommaInnerJoin` 只在 demo 分支 `lane/T-JpaCommaFromJoin-demo-case` 上、尚未合 master，Heavy 用例找不到宿主方法。已把该用例改为与夹具缺失同口径：demo 语料无形态 20 时打印 SKIP 跳过（`MSW_DEMO_REQUIRED=1` 仍强制失败），待 demo 分支合 master 后守卫自动生效；本地 `MSW_DEMO_REQUIRED=1` 实测 2/2 通过。修复后重推复跑 CI：run `49442566903`（`7640d0ada`）**8/8 腿全绿**（build / agenttest / test 1-5 片 / test fast；verify×3 与 marketplace 在 mode=tests 下 skipped）。
