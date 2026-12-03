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
- 2026-12-03 10:41 用户补充完整 issue（含环境与复现代码），**新增第三层根因 R3 与一条口径修正**，见 §十。

## 十、用户补充信息（2026-12-03 10:41 issue 原文要点）

### 环境（比之前精确）
IDEA `2026.3.0.1`（IU-263.7307.353）、插件 `2026.12.2-beta.2`、Hibernate **5.2.16.Final**、JDK 1.8、SQL Server 数据源（IDE 内可见 `WMS_INVENTORY`）。
设置：**嵌入列命名 = AUTO（默认）**、按数据源校正列名 = 关、后台扫描依赖库 = 关。

### 关键修正：不是「列少了」，是**条件整段被静默丢弃**
实际输出：`select … from WMS_INVENTORY inv where inv.WAREHOUSE_ID = ?` —— `inv.moveTool.boxNo` 与 `inv.qty.baseQty` 两个条件**整段消失，且无任何降级提示**。这比「SELECT 少列」更严重：结果集从「某箱可拣库存」放大成「整仓正库存」。

### 命名策略来自**代码注入**，配置文件里查不到
`ThornNamingStrategyImpl extends ImplicitNamingStrategyJpaCompliantImpl`（在 `forest-dao-hibernate` jar），由 `BaseDataSourceConfig` 在构建 `MetadataSources` 时 `setImplicitNamingStrategy` 注入；工程内 `pom.xml` / `application*.yml` / `persistence.xml` / `hibernate.cfg.xml` / `orm.xml` **全无** `hibernate.implicit_naming_strategy` 或 `component_path` 字样。真库列是 `MOVE_TOOL_BOX_NO` / `QTY_BASE_QTY`（component-path + 大写）。

### R3（新增，优先级最高）：任何条件都不许静默消失
`JpaAliasTableResolver.mapProperties` 的落点链：`columnByField(field)` 取不到列 → `return@replace match.value`（保留原文），再由下游把「未映射路径」整段丢掉；`isFlattenedEmbeddedPath` 用**最终列名/embeddedParent** 反比路径，命名档一错就匹配不上。
`HqlConverter$Degradations` 已有若干降级标记，但**没有「embedded 属性未能落列」这一条**。

### 方案调整（本节覆盖 §五 的优先级）
- **P0-A（R3）**：新增降级标记「embedded 属性未能落列」→ 输出 `/* 未映射: inv.moveTool.boxNo */` 或面板高亮。**先做这条**，它把「假成功」变成「可见失败」，与命名是否修好无关。
- **P0-B（R2 强化）**：命名档改为「路径匹配、列名渲染」两段式 —— `属性路径 → ColumnInfo` 匹配（`moveTool.boxNo`），列名只用于渲染。这样命名档错最多「列名不对」，不会「条件消失」。
- **P1（R2）**：`AUTO` 判不出时**用数据源反证**（用户 IDE 里已有数据源）：`box_no` 不存在、`move_tool_box_no` 存在且前缀能对上属性名 ⇒ 唯一确定 ⇒ 判 COMPONENT_PATH。比「判不出按无前缀」可靠。
- **P1（探测面）**：扫 classpath 里继承 `ImplicitNamingStrategy*` 的自定义实现类，标记「疑似自定义命名策略」而不是判 NONE。
- **P2（R1）**：空壳 `@Embeddable` 递归其 `@MappedSuperclass` 链（本券原 S1，仍在做，但优先级降到 P2）。
- **口径确认**：`@Access(AccessType.FIELD)` + 用户把 `getMoveTool()/getQty()` 覆写成含懒初始化逻辑 —— 我方一直按 **PSI 读字段注解**，不走 getter，这条天然符合，无需改。

### 关于「用 Hibernate 元模型替代注解推断」的评估（结论：不做）
- 代价：需要用户工程完整 classpath + 同版本 Hibernate（5.2/6 并存）+ 同 JDK（用户 1.8，插件 17）+ 类加载隔离，`MetadataSources` 构建虽可离线但仍要解析全部映射；一旦某依赖缺失就整体失败，比现在的「逐条推断」更脆。
- 收益：命名策略能拿到真值 —— 但本单真正的杀伤点是**静默丢条件**，元模型也救不了「丢」这件事（丢在映射后处理，不在元数据）。
- 结论：**不做运行时元模型**；改做「静态推断（探测面扩展）+ 数据源反证 + 永不静默丢弃」三件套，预计 1~2 天，覆盖同一类问题。
## 十一、复现读数（2026-12-03 10:57，Light 探针，跑完已删）

夹具：`WmsMoveTool`/`WmsInventoryQty` 为 `@Embeddable` **0 字段空壳**；字段 `boxNo`/`palletNo`、`baseQty`/`packQty`（`@Column` 无 name）在 `AbstractWmsMoveTool`/`AbstractWmsInventoryQty`（`@MappedSuperclass`）；`AbstractWmsInventory`（`@MappedSuperclass` + `@Access(FIELD)`）持两个 `@Embedded`；`WmsInventory` `@Entity @Table("WMS_INVENTORY")`。HQL 用报障原文。

| 档 | 形态 | 列数 | SELECT 全列 | 空壳类读数 |
|---|---|---|---|---|
| A（对照，字段直写在嵌入类） | 父类可解析 | **6** | `id, warehouse_id, box_no, pallet_no, base_qty, pack_qty` | `superClass=AbstractWmsMoveTool`，`collectColumns=[boxNo, palletNo]` |
| E1 | 空壳 + 父类同文件树 | **4** | `id, warehouse_id, move_tool, qty` | **`superClass=null`**，`extendsList` 里名字仍在，`collectColumns=[]` |
| E2 | 空壳 + 父类在另一文件树 | **4** | 同上 | 同上 |
| E3 | 父类完全不在工程 | **4** | 同上 | 同上 |

E1/E2/E3 产物：`SELECT inv.id, inv.warehouse_id, inv.move_tool, inv.qty FROM WMS_INVENTORY inv WHERE inv.moveTool.boxNo = ? AND inv.qty.baseQty > 0 AND inv.warehouse_id = ?` —— 嵌入组整组降级成单列占位，`inv.moveTool.boxNo` 原样保留（随后被下游当未映射路径丢弃，正是 issue 的「条件消失」）。

诊断日志实测：
```
[T-EmbeddedIdentify] 嵌入展平降级单列（类型不可解析/全被跳过） entity=AbstractWmsInventory
  field=moveTool fieldType=WmsMoveTool naming=NONE/probe-miss overrides=0
```

**结论：R1 成立（`superClass == null` → 空壳类 0 字段 → 降级单列 → 下游丢条件）；R2 在本故障中不成立**（E1/E2 的命名档与对照档 A 同为 `NONE/probe-miss`，没有出现「有列但无前缀」）。命名档是独立的第二个缺陷（见 UI-1203-05）。

## 十二、修复与待验

- `9109ee394`：`resolveSuperClassRetrying`（`superClass` 为 null 且 `superTypes` 带全限定名时 `JavaPsiFacade.findClass` 重试一次；**只认带包名的名字，不猜包**）+ 降级时把「哪个父类解析不到」写进 `TableInfo.degradations`（面板可见）+ `collectColumns` 增可选 `superClassResolver`（实体列路径行为不变）。
- 边界（S1 允许）：父类**真不在 classpath**（E3）时仍 4 列，但从「静默」变成「面板明说哪个父类解析不到」。
- 待验：修后 E1/E2 是否 6 列、E3 是否「4 列 + warning 非空」、四格测试与三条反向（2026-12-03 11:20 由主控按合并方式复验）。

## 十三、收口（2026-12-03 14:20）

- **第一版被退回**（`9109ee394`/`ab56f9e9e`，已 `git revert`）：E1/E2 的「4 列」是**夹具伪影**——文件落在 `src/main/java/...` 这类非源根子目录时同包简单名引用解析不出（`field.type.resolve() == null`），注册真源根后**修前就是 6 列**；`resolveSuperClassRetrying` 是死代码（简单名被 `contains('.')` 守卫跳过，带包名时 `superClass` 本就能解析）；反向验证 ①② 都没红。
- **重做后**（分支 `t-shell2` → 合流 `aef8531dd`，`3606cf26e`）：只保留「展平降级必须可见」——`degradations` 点名宿主实体 / 字段 / 类型 / 降级成的列名 / 排查方向，并入面板 warning；**未改** `EntityFieldCollector.collectColumns` 签名（第一版加默认参数导致二进制不兼容），无按名字猜类的重试。
- 读数：`EmbeddedShellParentTest` 2/0/0/0（可解析 6 列且 `warning == null`；不可解析 4 列且降级点名），`JpaInheritanceMatrixJarTest` 8/0/0/0；撤降级 → 第 2 格恰红。
- 合流后按 UI-1203-04 语义订正一条断言（`bba935342`）：断链形态要求「条件不消失」（渲染 `inv.box_no` 或保留原路径），不再要求「不出 `box_no`」。
- 主控独立验收：`psi.jpa.*` + `converter.jpa.*` + `EmbeddedPathNoSilentDropTest` = **969/0/0/0**（66 类）。
