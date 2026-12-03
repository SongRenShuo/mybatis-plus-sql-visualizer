# T-EmbeddedPathMapping：嵌入路径「两段式匹配」与静默丢弃治理（UI-1203-04）

- 立项日期：2026-12-03 10:50
- 来源：UI-1203-03（外部 issue）的 P0-A / P0-B 拆券
- 等级：P0（语义静默放宽：条件被删，用户以为转换成功）

## 一、现象（issue 原文）

```java
String hql = "FROM WmsInventory inv WHERE inv.moveTool.boxNo = :boxNo "
           + "AND inv.qty.baseQty > 0 AND inv.warehouseId = :warehouseId";
```

实际输出：

```sql
select ... from WMS_INVENTORY inv where inv.WAREHOUSE_ID = ?
```

`inv.moveTool.boxNo` 与 `inv.qty.baseQty` **整段消失，无任何降级提示**。结果集从「某箱可拣库存」放大成「整仓正库存」。

## 二、根因（已定位，代码锚点）

| 环节 | 位置 | 事实 |
|---|---|---|
| 属性映射 | `converter/jpa/JpaAliasTableResolver.kt:302` `mapProperties` | `columnByField(field)` 取不到列 → `return@replace match.value`（保留原文），下游把未映射路径整段丢掉 |
| 嵌入路径判定 | 同文件 `:380` `isFlattenedEmbeddedPath(middle, column)` | 用**最终列名 / `column.embeddedParent`** 反比路径 —— 命名档一错（`box_no` vs `move_tool_box_no`）就匹配不上 |
| 降级标记 | `HqlConverter$Degradations` | 已有若干标记，**没有「embedded 属性未能落列」这一条** |

两件事叠加：命名档错 → 匹配不上 → 条件被当作「无关中间段」删掉 → 没有任何提示。

## 三、方案

### S1（P0-A）降级必须可见
- `Degradations` 新增标记「嵌入属性未能落列」，文案含具体路径（`inv.moveTool.boxNo`）；
- 产物 SQL 内联注释 `/* 未映射: inv.moveTool.boxNo */`（复用既有 `appendUnmappedOnHint` 风格，不造第二套）；
- 同步进 `PreviewResult.warning`；
- **任何路径都不允许静默消失**。

### S2（P0-B）两段式：路径匹配、列名渲染
- 匹配键改为**属性路径**（`embeddedParent + "." + fieldName` 以及普通 `fieldName`），`columnName` 只用于渲染；
- 命名档错时：条件**保留**、渲染出插件认为的列名，并给「列名可能与真实库不一致（命名档：NONE）」warning；
- 路径确实无对应属性：走 S1 的可见降级。

## 四、验收判据

`EmbeddedPathNoSilentDropTest`（Heavy/轻量按需）：

| # | 形态 | 期望 |
|---|---|---|
| 1 | 命名档 NONE + `@Embedded` 路径 | 条件**保留**，SQL 含 `box_no`，warning 标命名档 |
| 2 | 属性确实不存在（`inv.nope.x`） | SQL 含 `/* 未映射: inv.nope.x */` + warning |
| 3 | 普通路径（`inv.warehouseId`） | 逐字不变（回归） |
| 4 | 带别名 / 无别名两形态 | 都保留条件 |

反向验证：撤 S1 标记 → 第 2 格红；把 S2 退回按列名反比 → 第 1 格红；撤注释输出 → 第 2 格红。

## 五、风险

- 注释内联会改变产物字面 → 既有「逐字对照」类用例可能红，需按「只对未映射路径加注释」的边界逐条核（改前基线必须落盘）。
- 两段式改动会影响所有 JPA 属性映射（不只嵌入路径）→ 必须跑既有 `converter/jpa/*` 全族回归。

## 六、变更记录

- 2026-12-03 10:50 立项并派工（分支 `t-no-silent-drop`）。