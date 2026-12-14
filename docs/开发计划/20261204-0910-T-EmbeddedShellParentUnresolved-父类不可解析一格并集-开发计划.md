# T-EmbeddedShellParentUnresolved：父类不可解析（类型在）这一档补护栏并集（UI-1203-03 补轮）

- 立项日期：2026-12-04 09:10
- 来源：清理分支时对 `t-shell-embed`（`ab56f9e9e`）的复核——用户要求「验证下」，遂把 master 现有 2 例与该分支 4 例拼成一个临时类实跑（2026-12-04 09:00，定向 `--tests`）
- 关联：本券是 [T-EmbeddedShellParent（20261203-1030）](20261203-1030-T-EmbeddedShellParent-空壳嵌入类字段在父类时展平失效-开发计划.md) 的**补轮**，不新开根因、不改产品实现
- 等级：P2（纯测试护栏增量；产品行为经实测已经正确）

## 一、复核读数（6 例，5 绿 1 红）

临时类 `EmbeddedShellParentSixCellGuardTest`（跑完已删，未入库）把 master 的 2 例 + 分支的 4 例放在一起：

| # | 用例 | 来源 | 结果 |
|---|---|---|---|
| 1 | 嵌入类型可解析 → 6 列且不误报 | master | 绿 |
| 2 | 嵌入类型不可解析 → 降级单列但可见 | master | 绿 |
| 3 | 空壳嵌入类 + 父类在工程内 → 6 列齐全 | 分支 格1 | 绿 |
| 4 | 空壳嵌入类 + 父类在另一模块 → 6 列齐全 | 分支 格2 | 绿 |
| 5 | 父类不可解析 → 4 列 + 降级点名父类 | 分支 格3 | **红（1 条断言）** |
| 6 | 字段直写在嵌入类上 → 6 列且不误报 | 分支 格4 | 绿 |

唯一红的是分支格 3 末尾那条 `assertFalse(result.sql.contains("box_no"))`，失败现场：

```
SELECT inv.id, inv.warehouse_id, inv.move_tool, inv.qty
FROM WMS_INVENTORY inv
WHERE inv.box_no = ? AND inv.base_qty > 0 AND inv.warehouse_id = ?
```

关键读数拆开看：

1. **列清单是 4 列**（`id, warehouse_id, move_tool, qty`）—— 降级单列形态没变；
2. **`degradations` 点名了两个父类**（`AbstractWmsMoveTool` / `AbstractWmsInventoryQty`）—— 断言全绿；
3. **`warning` 点名父类** —— 断言绿；
4. 只有 WHERE 里 `inv.moveTool.boxNo` 被渲染成 `inv.box_no`，撞上那条 `assertFalse`。

第 4 点**不是缺陷**：`JpaAliasTableResolver.resolveColumn` 的 `Resolved.NamingGuess` 分支（UI-1203-04 P0-B）本就是「属性路径为真、内层列展不出 → 按命名档渲染插件认为的列名 + 记『列名存疑』降级」。UI-1203-04 合流后口径是「条件不得消失」，master 第 2 格也是这么钉的（`inv.box_no` 或原路径，二者取其一）。

## 二、与上一次退回结论的对照（重要）

同目录计划 §十三 记着：第一版（`9109ee394`/`ab56f9e9e`）被退回，理由是「E1/E2 的 4 列是夹具伪影（非源根子目录）+ 反向验证 ①② 都没红」。

本次复跑的分工要分清：

- **格 3 的 4 列不是伪影**。它走的是 `includeParents = false`，父类文件**真的不落盘**（不是落在非源根目录里），夹具用 `PsiTestUtil.addSourceRoot` 注册了真源根。这与 §十一 的 E3 档（父类完全不在工程）同构，4 列是产品既有的降级行为。
- **但它的价值也有限**：产品侧早就是对的（4 列 + 点名父类 + warning），这一格只是把「类型在、父类断」这个**新断点**钉住，防止将来父链重试逻辑回退时静默丢降级。它不产出新能力。
- 另外 3 格（工程内父链 / 跨模块父链 / 字段直写）在 master 上本来就是 6 列，**属于既有行为的重复锚点**，没有新增覆盖 —— 这是第一版被判「没有反向红」的同一个问题，故**不并入**。

## 三、方案（只做一格）

在 `src/test/kotlin/.../psi/jpa/EmbeddedShellParentTest.kt` 增第 3 格，复用现有 `stage(includeMoveToolType, includeMoveToolParent, includeQtyParent)` 三开关，取 `(true, false, false)`：

- 不新增夹具装置、不新增常量、不碰 `stage` 签名；
- 断言四组：① 列清单 = `DEGRADED_COLUMNS`（4 列）；② `degradations` 点名 `AbstractWmsMoveTool` 与 `AbstractWmsInventoryQty`；③ `warning` 非空且点名父类；④ 条件不消失（`inv.box_no` 或原路径 `moveTool.boxNo` 二选一）—— 这一条取代分支版的 `assertFalse(box_no)`。

**明确不做**：

- 不改 `JpaAliasTableResolver` / `JpaEntityResolver` 任何产品代码。把 `NamingGuess` 改成「保留原路径」会推翻 UI-1203-04 的 P0-B 契约，且既有产物会变；
- 不并入另外 3 格（重复锚点）；
- 不复活已删分支 `t-shell-embed`（tag `archive/t-shell-embed-20261203` 留档）。

## 四、验收判据

| # | 形态 | 期望 |
|---|---|---|
| A | 类型在、父类不落（`(true, false, false)`） | 4 列降级单列；`degradations` 点名两个父类；`warning` 非空且点名父类；条件不消失 |
| B | 既有第 1/2 格 | 逐字不变（6 列不误报 / 类型不在时降级可见） |

反向验证（仓库纪律：测试类改动必须有一段「故意改坏必须红」）：

- 摘掉 `JpaEntityResolver` 里 `unresolvedParentDegradation(entityClass)` 这一项 → 本格第 ② 组断言必须红（第 2 格同时也红，属预期）；
- 还原后复跑，必须回到全绿。

## 五、风险

- 低。纯测试增量，无产品行为变更；唯一取舍是把「渲染成 `inv.box_no`」认可为合法形态（与 UI-1203-04 一致），代价是这条 SQL 拿去真库执行会报列不存在 —— 该风险已由面板 `warning`（列名存疑）承接，属既有设计，不在本券扩面。

## 六、变更记录

- 2026-12-04 09:10 立项：6 例复核读数入账；判定「3 格为重复锚点 + 1 格为真断点且断言过期」，只并最后一格。
- 2026-12-04 09:08 实施完成：`EmbeddedShellParentTest` 增 `test3_父类不可解析但类型在_4列且降级点名父类`
  （+51 行，零产品代码改动，`stage` 签名未动）。
  - 正向：`EmbeddedShellParentTest` **3/0/0/0**（`BUILD SUCCESSFUL in 51s`）。
  - 反向：把 `JpaEntityResolver` 的 `degradations` 里摘掉 `flattenTrace.degradations` 一项 →
    **3 例 2 红**（test2/test3 恰红，test1 仍绿），还原后复跑回 3/0/0/0。
