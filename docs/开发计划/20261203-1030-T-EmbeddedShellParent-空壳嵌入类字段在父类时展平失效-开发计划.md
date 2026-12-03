# T-EmbeddedShellParent：空壳 `@Embeddable` + 字段在其 `@MappedSuperclass` 父类时展平失效（UI-1203-03）

- 立项日期：2026-12-03 10:30
- 来源：外部用户报障（`DefaultWmsInventoryPlusManager#findInvByBoxNo`，工程 `jiepu-wms-mini`），第三方分析报告 + 我方四档对照探针
- 等级：P1（生成的 SQL 少列/列名错，用户拿去执行会直接报错或漏数据）

## 一、现象

用户在 IDEA 里对方法 `findInvByBoxNo` 触发 SQL 预览，HQL：

```java
String hql = "FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo AND inv.qty.baseQty > 0 AND inv.warehouseId = :warehouseId";
```

预览结果里 **`moveTool` / `qty` 两组嵌入列不见了**；而 WHERE 里的路径表达式 `inv.moveTool.boxNo` / `inv.qty.baseQty` 仍被翻译成 `inv.box_no` / `inv.base_qty`。插件版本 `2026.12.2-beta.2`。

## 二、现场结构（第三方分析给出，**未在我方机器复算**）

| 项 | 内容 |
|---|---|
| 实体 | `com.vtradex.wms.model.entity.inventory.WmsInventory`（模块 `wms-model`） |
| 父类 | `com.vtradex.wms.basemodel.entity.inventory.AbstractWmsInventory`（`@MappedSuperclass` + `@Access(AccessType.FIELD)`，在 `elog-wms-model` jar） |
| 嵌入字段 | `@Embedded protected WmsMoveTool moveTool;` / `@Embedded protected WmsInventoryQty qty;`（无 `@AttributeOverride`） |
| 嵌入类 | `WmsMoveTool` / `WmsInventoryQty` 都是 **`@Embeddable` 空壳（0 字段）** |
| 真正字段 | 在 `AbstractWmsMoveTool` / `AbstractWmsInventoryQty`（`@MappedSuperclass` abstract）上，`@Column` **都没写 `name`** |
| 真库列 | `MOVE_TOOL_BOX_NO` / `MOVE_TOOL_PALLET_NO` / `QTY_BASE_QTY` / `QTY_PACK_QTY` —— **component-path 前缀 + 全大写** |

## 三、我方已排除的形态（实测读数，2026-12-03 10:19）

四档对照探针（`myFixture.addFileToProject` 造多文件源码，`previewHql` 全链）：

| 档 | 形态 | 结果 |
|---|---|---|
| A | 无 `@MappedSuperclass`、父类/嵌入类/实体同文件 | 6 列齐全 |
| B | 加 `@MappedSuperclass`、同文件 | 6 列齐全 |
| C | `@MappedSuperclass`、父类+嵌入类在另一文件、实体只 import | 6 列齐全 |
| D | 同 C，且父类/嵌入类放另一包（模拟跨模块） | 6 列齐全 |

三处中间读数都正常：`EntityFieldCollector.collectColumns` 收到父类字段、`JpaEntityResolver.flattenEmbeddedColumns` 对两个嵌入字段都产出 spec、`SelectClauseExpander.expand` 的 `columns` 含 5 个 `embedded` 列。

**结论：差异不在 `@MappedSuperclass`、也不在跨文件/跨模块，收敛到「嵌入类是空壳、字段在嵌入类自己的父类上」这一条 —— 四档探针恰好都把字段直接写在嵌入类上，绕开了它。**

## 四、两条候选根因（读数决定修哪条）

### R1：展平在「空壳嵌入类」上断链（列整组消失）

`JpaMetadataReader.flattenEmbeddableClass` 用 `EntityFieldCollector.collectColumns(clazz)` 取字段，而 `collect` 沿 `superClass` 递归。若嵌入类来自 jar、其父类在**另一个 jar**且未被索引/解析（`PsiClass.superClass == null`），递归静默截断 ⇒ 空壳类产出 0 个字段 ⇒ `specs.isEmpty()` ⇒ 走「降级单列」分支。

观感分两种，取决于降级分支是否真的产列：
- 产单列 `move_tool` / `qty` → 用户看到「少了那批展开列」；
- 不产列 → 用户看到「整组消失」。

**待验**：降级分支实际产出什么（`JpaEntityResolver.kt:360-378` 的 WARN 之后）；以及 jar 里父类不可解析时 `superClass` 是否为 null。

### R2：命名档判成 NONE（列名少了前缀，WHERE 同错）

真库要 `MOVE_TOOL_BOX_NO`（component-path + 大写）。若插件判成 NONE，列名就是 `box_no` / `base_qty`；WHERE 也按 NONE 翻 ⇒ 用户截图里正是 `inv.box_no` / `inv.base_qty`。

这条的危险度更高：**生成的 SQL 看着正常，拿去执行直接「列不存在」**。

命名档判定链（`EmbeddedColumnNaming` + `HibernateNamingConfigProbe`）已有「实体所在模块 → 宿主模块」级联，但实体在 jar（`elog-wms-model`）时「实体所在模块」不可得，级联是否退化到宿主模块、宿主模块配置是否被读到 —— **未验**。

## 五、方案

按读数二选一（或两者都中）：

- **S1（R1）**：`flattenEmbeddableClass` 在 `collectColumns(clazz)` 为空且 `clazz.superClass` 解析失败时，**不得静默降级**——升为带类名/父类名的 WARN，并把降级单列的行为写进 `warning` 面板（用户可见），避免「少列无感」。若父类只是索引未就绪，重试一次。
- **S2（R2）**：命名档判定补「实体类在 jar 时按宿主模块配置」的显式分支；命中 component-path 时列名前缀取**字段路径段**（`moveTool.boxNo` → `MOVE_TOOL_BOX_NO`），并把「命名档 + 来源」写进诊断日志（已有 `[T-EmbeddedIdentify] naming=…/…` 字段，补来源取值即可）。
- **共同**：修完必须让 WHERE 与 SELECT 用同一档命名（现状 `path → column` 与 `columns` 两处取值，容易只修一处）。

## 六、验收判据

夹具（`myFixture` 多文件，jar 态用现有 `jpa-jar-model-lib` 追加两个空壳嵌入类 + 两个 `@MappedSuperclass` 父类）：

| # | 形态 | 期望 |
|---|---|---|
| 1 | 空壳 `@Embeddable` + 字段在 `@MappedSuperclass` 父类（同 jar） | SELECT 含 `box_no`/`pallet_no`/`base_qty`/… 全部展开列 |
| 2 | 同上，父类在**另一个 jar** | 同上（父类不可解析时必须显式 WARN + 用户可见 warning，不得静默） |
| 3 | 命名档 = component-path | 列名 `MOVE_TOOL_BOX_NO` / `QTY_BASE_QTY`，**WHERE 与 SELECT 同前缀** |
| 4 | 命名档 = NONE（既有工程） | 列名 `box_no` / `base_qty`，既有行为不变 |

反向验证：

- 撤掉空壳类的父链收集 → 第 1/2 格红；
- 撤掉命名档 component-path 分支 → 第 3 格红、第 4 格仍绿；
- 只修 SELECT 不修 WHERE（故意）→ 第 3 格必须红（证明「同档」是被钉住的）。

## 七、风险

- 命名档放宽可能误伤既有 NONE 工程 → 判定必须**以宿主模块显式配置为准**，找不到配置才回落，不得按「大写表名」猜。
- 空壳嵌入类的父链若真的解析不到，S1 只能把「静默」变成「可见」，列仍然出不来 —— 这种情况要在面板上给可操作提示（「`WmsMoveTool` 的父类不可解析，请检查依赖」），而不是假装成功。

## 八、未决（等用户回报，不阻塞实施）

- D1：SELECT 里到底有没有**无前缀**的 `box_no` / `base_qty`？（有 ⇒ R2 为主；完全没有 ⇒ R1 为主）
- D2：`idea.log` 里 `[T-EmbeddedIdentify]` 那几行（`columns=[…]` 还是「降级单列」WARN）
- D3：宿主模块 `application.yml` 的 hibernate naming 配置（`hibernate.implicit_naming_strategy` / `physical_naming_strategy`）

## 九、变更记录

- 2026-12-03 10:30 立项（四档对照已排除 `@MappedSuperclass` / 跨模块两个维度；差异收敛到「空壳嵌入类 + 字段在父类」，R1/R2 待读数分派）。