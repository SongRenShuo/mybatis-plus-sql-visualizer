# T-CustomDaoPageArgs —— 自定义 DAO 的分页实参没进预览 SQL

- 任务编号：T-CustomDaoPageArgs
- 立项时间：2026-12-02 08:30
- 触发：用户真机验收 `jpa-jar-model-demo` 时提出「分页没进 SQL 推荐做吗」——两条 `findByQueryMaxNum(hql, names, values, 0, 10)` 的预览产物均无行数限制
- 关联：T-HqlBufConcat（`CustomDaoHqlLocator` 认领 StringBuffer 承载）、T-J10（`JpaQueryEnhancer` Pageable/Sort/Limit 模型）、`Dialect.renderLimit`、D305/D287（`last("LIMIT n")` 不得丢）

---

## 〇、一句话结论

**推荐做**，且**不是新造能力**：仓库里 `LimitClause` + `Dialect.renderLimit` 已经给 Spring Data 的 `Pageable` / `Limit` 渲染了方言化分页，唯独「自定义 DAO 的分页形参」这条链只取了 HQL 文本、把 `start`/`max` 丢了。同一面板、同一个「复制 SQL」按钮，两条链给出不同保真度——这是口径不一致，不是边界。

**但只做「真实分页渲染」，不做「注释提示」**：注释版（`-- 分页：首行 0，最多 10 行`）成本更低，却仍然让「复制即执行」与真机差一截；既然方言渲染已经现成，注释版没有存在理由。

---

## 一、现状取证（代码锚点）

| 环节 | 现状 | 锚点 |
|---|---|---|
| 调用点 | `wmsJarCommonDao.findByQueryMaxNum(hql, names, values, 0, 10)` | demo `jpa-jar-model-demo` `WmsInventoryJarQueryService:50` / `:69` |
| 定位器 | 只取**首参 HQL 文本**（含 `StringBuffer` 聚合），分页实参不入模型 | `psi/jpa/CustomDaoHqlLocator.kt:503`（`extractArgumentText`）、`:508`（`aggregateHqlText` KDoc 明写「只借 SqlStringConcatenator 聚合文本」） |
| 转换 | HQL 文本 → `HqlConverter` → `SqlGenerator`，全程无分页入参 | 同上调用链 |
| 既有分页能力 | `LimitClause` 模型 + `Dialect.renderLimit(limit)`；Pageable 双字面量 `PageRequest.of(0,10)` 会内联成 `LimitClause(offset=0, count=10)`，非字面量走 `?` + 参数行 `pageSize/pageOffset` | `converter/jpa/JpaQueryEnhancer.kt:48-110`（`PageSortEval` / `evaluatePageSort`）、`sql/Dialect.kt:34`、`:406` |

**后果**：用户复制预览 SQL 去执行时，`setMaxResults(10)` 的语义消失——在千万级表上就是一次全表扫描。

---

## 二、修复方案（最小面，复用既有模型）

在 `CustomDaoHqlLocator` 认领调用后，补一步「分页实参 → `LimitClause`」：

1. **取被调方法**：用调用表达式 `resolveMethod()` 拿到 `PsiMethod`（定位器已有解析链，解析不到就 fail-open 维持现状）。
2. **认形参**（D-2 决策见 §四）：
   - 先按参数名命中：`firstResult` / `maxResults` / `start` / `max` / `offset` / `limit` / `pageNo` / `pageSize`；
   - 未命中再按「末两个整型参数」兜底；
   - 一个都认不出 → 不改写。
3. **取实参**：按形参位置取调用点实参表达式；字面量（`0` / `10` / `Integer` 常量）→ `SqlValue.Literal`；其余 → `SqlValue.Placeholder` 并把占位名并入参数行提示。
4. **套既有语义**（与 `JpaQueryEnhancer` 同口径，不另建规则）：
   - `start <= 0` → 只出 count（`LIMIT 10`）；
   - `start > 0` → offset + count（`LIMIT 10 OFFSET 10`）；
   - `max <= 0` → **不出分页**（见 §三 边界）；
   - 二者皆非字面量 → 两个 `?` + 参数行。
5. **渲染**：`SqlGenerator` 末段走 `dialect.renderLimit(limit)`（H2/MySQL → `LIMIT`，SQL Server → `TOP`/`OFFSET…FETCH`，Oracle 12c → `FETCH FIRST`；实现由方言类各自负责，本任务不新增方言分支）。

**不动**：`findByQuery`（无分页参）路径、`Pageable` 路径、`last("LIMIT n")` 路径（三者已各自正确）。

---

## 三、边界（登记，不实现）

- `findByQueryMaxNum` 的 `start`/`max` 是 **Hibernate `setFirstResult`/`setMaxResults`** 语义，不是 SQL 分页语句；对旧版 Oracle（11g 及以前）Hibernate 会改写成 `ROWNUM` 子查询形态，而 `Dialect.renderLimit` 给的可能是 `FETCH FIRST`。**验收时按工程实际连接的真库方言核对一次**，对不上就按该方言单独订正（属既有方言矩阵的事，不在本任务扩面）。
- `max <= 0` 按「不设」处理（demo `CommonDao` KDoc 同口径）；Hibernate 真机 `setMaxResults(0)` 会返回 0 行——差异登记为已知边界，不在这里猜。
- 形参顺序非「末两位」的自定义签名（如 `(start, max, hql, …)`）只靠参数名命中；名字也不规范则不改写。

---

## 四、决策点

| 编号 | 决策 | 建议 |
|---|---|---|
| D-1 | 形态：注释提示 vs 真实分页渲染 | **真实分页渲染**（既有能力复用；注释版仍与真机差一截） |
| D-2 | 形参识别：参数名白名单优先，未命中按「末两个整型」 | 采纳；两者都落空即不改写（fail-open） |
| D-3 | 非字面量实参：`?` + 参数行 vs 直接放弃 | **`?` + 参数行**（与 `Pageable` 的 `pageSize/pageOffset` 同口径） |
| D-4 | 是否顺带支持 `findByQuery(hql, Object... params)` 的 `RowBounds` 变体 | 暂不（无用户报障，先不扩面） |

---

## 五、验收判据

1. **定向**（新增 `CustomDaoPageArgsTest`，Light 桶，不依赖 demo 仓）：
   - 字面量 `(0, 10)` → `LIMIT 10`（MySQL/H2）、`TOP 10` 或 `OFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY`（SQL Server）、`FETCH FIRST 10 ROWS ONLY`（Oracle）三方言各一例；
   - `(10, 10)` → offset 形态；
   - 变量 `(start, max)` → 两个 `?` + 参数行含两个占位名；
   - `max <= 0` → 无分页段；
   - `findByQuery`（无分页参）→ 产物逐字不变（不回归）。
2. **反向验证**：摘掉「分页实参 → LimitClause」接线 → 上述字面量两条恰红；把形参识别改成恒 null → 再恰红两条。
3. **真机**：demo `jpa-jar-model-demo` 两条方法预览，H2 方言下应出现 `LIMIT 10`，且 SELECT/WHERE/ORDER BY 与现状逐字一致。
4. **既有不回归**：`JpaQueryEnhancer` Pageable 族、`DerivedQueryConverter` 的 `Top10` 族、`LambdaDeleteConverter`/`MpjsLambdaConverter` 的 `last("LIMIT n")` 族全绿。

---

## 六、风险

- 误伤面：若某工程的同名方法末两参是**业务语义**（不是分页），会被误加 `LIMIT`。缓解＝D-2 的参数名优先 + 只在方法可解析时生效 + 参数名命中不了就不改（宁可少加）。
- 方言形态与真机不符：见 §三 第一条，按验收第 3 条核对。
- 本任务不改 `src/main` 之外的任何行为域文档；若最终改了 `Dialect.renderLimit` 的口径，须同批更新 `docs/架构设计/` 的归属段（S9）。

---

## 七、实施记录

- **提交**：`e01687258`（feat(jpa) 代码 + 用例）；落账与索引回填见其后 `docs(changelog)` 一笔。分支 `t-custom-dao-page-args`（从 `e6f4a6af2` 起），**未合流、未 push**。
- **实施形态**（相对 §二 的落点）：分页模型挂在 `CustomDaoHqlInfo.limit` / `limitParamNames`（`CustomDaoHqlLocator.resolvePageLimit`，`limit` 默认 null → 既有调用方零变化）；渲染接在 `SqlPreviewService.previewCustomDaoHql` 的 HQL 分支，走 `Dialect.renderLimit`，未新增方言分支。SQL Server 的 `OFFSET…FETCH` 按既有 `limitRequiresOrderBy` 约定，在转换产物无顶层 ORDER BY 时补 `ORDER BY (SELECT NULL)`（与 `SqlGenerator` 同口径；计划册 §二 未点名这一步，属实现期按既有方言约定补的必需项，已在此登记）。
- **定向读数**：`CustomDaoPageArgsTest` **9/0/0/0**（skipped 0；Light 桶 `BasePlatformTestCase` + 同文件 `interface CommonDao` 让 `resolveMethod` 可解析，未用 Heavy——冷沙箱 Heavy 会卡在 `waitUntilIndexesAreReady`）。覆盖：`(0,10)` 三方言（MySQL/H2 `LIMIT 10`、SQL Server `OFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY` + 补 `ORDER BY (SELECT NULL)`、Oracle `FETCH FIRST 10 ROWS ONLY`）、`(10,10)` offset 形态（MySQL `LIMIT 10, 10` / Oracle·SS `OFFSET 10 ROWS…`，且已有 ORDER BY 时不补中性排序）、变量实参两 `?` + 参数行 `[status, start, max]`（`?` 数==参数行条目数）、`max<=0` 无分页段、`findByQuery` 逐字不回归、查询内已含 `limit` 不重复追加。
- **约定守卫**：`Junit3SemanticsGuardTest` 5/0/0/0、`BannedApiSourceScanTest` 15/0/0/0、`OrmNamingStrategyDomainGuardTest` 3/0/0/0、`GuardSelfTestCoverageMetaGuardTest` 8/0/0/0；`compileKotlin`/`compileTestKotlin` BUILD SUCCESSFUL。全量 `testShards`/`verifyGate` 未在本地跑（交 CI）。
- **反向验证（先红后绿，逐条）**：
  - ① 摘掉「分页实参 → LimitClause」接线（`limitApplied` 恒 false）→ **9 例 6 红 3 绿**：红＝`(0,10)` 三方言三例 + `(10,10)` 两例 + 变量实参一例；绿＝`max<=0`、`findByQuery` 逐字、查询内已含 limit。
  - ② 形参识别恒返回 null（`resolvePageLimit` 直接 noPaging）→ **同样 9 例 6 红 3 绿**，红绿集合与 ① 完全一致。
  - **对 §五-2 的偏离（事实读数）**：§五-2 写「① 字面量两条恰红；② 再恰红两条」。实测两条探针红的是同一组 6 例——因为「形参识别」是「渲染接线」的上游，② 的失效集合天然是 ① 的超集，二者不是互斥分档，按字面凑不出「2 + 2」。按「恰红」的实质判据（只红分页断言、**非分页断言零波及**）两条都成立；读数以此为准，不为了对齐文案而改断言口径或拆假档。两处探针均已还原，还原后 9/0/0/0 复绿。
- **边界/遗留**：① 旧版 Oracle（≤11g）Hibernate 会把 `setFirstResult/setMaxResults` 改写成 `ROWNUM` 子查询，而 `renderLimit` 给的是 `FETCH FIRST`——按 §三 第一条登记，验收时按真库方言核对一次，不在本任务扩面；② `max<=0` 按「不设」处理（§三 第二条），真机 `setMaxResults(0)` 返回 0 行属已知差异；③ 非「末两位」且参数名不规范的自定义签名不改写（fail-open）；④ **真机 demo（`jpa-jar-model-demo` 两条方法 H2 `LIMIT 10`）未做**——本工作树只跑非 GUI 定向，真机预览截图读数留待合流后的 GUI 验收批次。

