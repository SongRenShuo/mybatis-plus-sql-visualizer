# T-ReverseLookupJpaTable：表名反查不认 JPA `@Table`、全大写表名拆不出候选类名（UI-1203-01）

- 立项日期：2026-12-03 08:45
- 发现来源：补 sources.jar 用例（`JpaJarWithSourcesAttachedTest`，`1658fb416`/`6e1a8f08e`）时顺带读数
- 等级：P1（SQL → Java 反查在 JPA 实体上直接 0 候选，用户选不到实体）

## 一、现象（实测，非推断）

同一工程、同一夹具 jar，两个读数并排：

```
EntityClassFinder.find("WMS_INVENTORY") = []                                  ← 用户手上 Oracle 风格大写表名
EntityClassFinder.find("wms_inventory") = [cn.song.jarlib.entity.WmsInventory] ← 仅大小写不同就有
```

也就是说：**表名写成大写（Oracle / 达梦 / 人大金仓的常态），反查就瞎了**；写小写才命中。

还有一条更隐蔽的（同一探针读到的）：

```
EntityResolver().resolve(WmsInventory).tableName          = "wms_inventory"     ← MP 侧：按类名推断
JpaEntityResolver（正向预览链路）.resolve(WmsInventory)     = "WMS_INVENTORY"      ← JPA 侧：沿链读 @Table
```

**同一份实体，正反两个方向对它的表名判断不一样** —— 正向预览（JPA 链）读 `@Table` 得 `WMS_INVENTORY`，反查侧（MP 侧 `EntityResolver`）不读 `@Table`，退回按类名推断得 `wms_inventory`。

## 二、取证（可复算）

探针读数（2026-12-03 08:42，主仓 HEAD `6e1a8f08e`，夹具 `jpa-jar-model-lib-1.0.0.jar`）：

```
[PRB] dumb=false
[PRB] getClassesByName(WmsInventory,project) = []
[PRB] getClassesByName(WmsInventory,all)     = [cn.song.jarlib.entity.WmsInventory]
[PRB] resolver.tableName = wms_inventory
[PRB] EntityClassFinder.find(WMS_INVENTORY)               = []
[PRB] EntityClassFinder.find(wms_inventory)               = [cn.song.jarlib.entity.WmsInventory]
[PRB] EntityClassFinder.find(WMS_INVENTORY_DERIVED_ENTITY) = []
```

代码锚点：

| 环节 | 位置 | 事实 |
|---|---|---|
| 候选类名推导 | `reverse/JavaCodeGenerator.kt:1353` `entityClassName` | `tableName.split('_').joinToString("") { seg.replaceFirstChar { it.uppercase() } }` —— **`WMS` 段的 `replaceFirstChar` 是空操作**，全大写表名不折成驼峰 ⇒ `WMS_INVENTORY` → `WMSINVENTORY`（类索引里没有这个短名 ⇒ 整条快路径 0 命中） |
| 候选名清单 | `psi/EntityClassFinder.kt:734` `candidateClassNames` | 四个候选全由上面那个函数派生，一起废掉 |
| 表名校验 | `psi/EntityClassFinder.kt:322` | `resolver.resolve(clazz).tableName.equals(tableName, ignoreCase = true)` —— **比较本身不分大小写**，所以真正的断点就是候选名，不是比较 |
| MP 侧表名解析 | `psi/EntityResolver.kt:107` `resolveInternal` | `annotationValue(entityClass, TABLE_NAME) ?: decorateTableName(inferTableName(...))` —— **只认 `@TableName`，从不读 JPA `@Table`**，也不沿父类链 |

由此两条独立缺陷：

- **缺陷 A（大写表名）**：候选类名推导把全大写段原样保留，快路径 0 命中 ⇒ 反查彻底失败。这条**与 ORM 无关**，纯大小写。
- **缺陷 B（JPA `@Table` 缺席）**：`EntityResolver` 只认 `@TableName`。凡「JPA 实体的表名 ≠ 类名推断值」（`@Table(name="t_wms_inv")`、`@Table(name="WMS_INVENTORY")` 配 `WmsInventory` 时靠命名策略恰好撞对），校验那一侧永远对不上；表名在父类上时更直接是推断值。

## 三、影响面

- `ConvertSqlToJavaAction` → `SqlToJavaConverter.findCandidates` → `EntityClassFinder.find(project, tableName)`（`actions/ConvertSqlToJavaAction.kt:90`）：选中 SQL 右键「转 Java 查询」时，**候选为空 ⇒ 用户只能拿到字符串列名的裸 Wrapper，或者干脆生成不出该实体的代码**。
- 关联校验路径（`findCandidates` 同时用 `EntityResolver.resolve`）：JPA 实体的 `resolve().tableName` 与真实表名不一致时，即使候选名撞上了也会被判不匹配。
- 正向预览**不受影响**：JPA 预览链走 `JpaEntityResolver`（沿链读 `@Table`），已在 `JpaJarWithSourcesAttachedTest` 里钉住 `WMS_INVENTORY`。

## 四、方案

分两步做，**A 先落、B 单独一格**（A 是纯字符串规范化，风险极低；B 动的是表名事实源，要连带缓存指纹）。

### S1（缺陷 A）候选类名推导折全大写段

`JavaCodeGenerator.entityClassName`：段内**无小写字母**时先 `lowercase()` 再首字母大写。

- `WMS_INVENTORY` → `WmsInventory` ✅
- `wms_inventory` → `WmsInventory` ✅（不变）
- `wmsInventory`（camelCase 表名）→ 不变（段内含小写 ⇒ 保持原样，避免 `Wmsinventory`）
- 引号已由 `removeSurrounding("\"")` 处理，反引号/方括号需一并确认

### S2（缺陷 B）MP 侧表名解析纳入 JPA `@Table`

`EntityResolver.resolveInternal` 的表名来源改成三级优先级：

```
@TableName（MP 显式，最高）
  → @Table（JPA，沿父类链最近声明；复用 EntityClassMetaChain / TableNameAnnotations 口径）
  → inferTableName(className)（命名策略推断，兜底）
```

要点：

1. **沿链读**，不只看本类 —— 空壳子类把 `@Table` 放在父类上是本仓已验形态；
2. **父类可能在 jar**：读注解仍走 PSI（`JpaMetadataReader.findFlex` 有注解文本兜底轨），不要新增 ASM 路径；
3. **缓存指纹**：`EntityResolver` 现有「文件 + 类名 + 配置签名」三维缓存，父类文件被改（`@Table` 改名）必须失效 —— 检查 `TableConfigSignature` 是否已含父类文件戳（D254 有父类链修改戳的先例，照抄）；
4. **不做**「全库逐类扫描」兜底（性能红线，`EntityClassFinder` 头注释已写明）。

### 不在本券范围

- 不改 `JpaEntityResolver`（正向 JPA 链已正确）；
- 不改 `@TableName` 的既有优先级语义；
- 不做 schema 前缀参与匹配（见 D3）。

## 五、验收判据

用例矩阵（新类 `ReverseLookupJpaTableTest`，Heavy，挂现有夹具 jar）：

| # | 形态 | 期望 |
|---|---|---|
| 1 | 全大写表名 + 类名约定实体（MP） | `find("WMS_INVENTORY")` 命中，且与 `find("wms_inventory")` 结果集相同 |
| 2 | 混合大小写 / 带引号表名 | 命中，结果不因大小写分歧 |
| 3 | JPA `@Table` 在类自身、表名 ≠ 推断值 | `find(表名)` 命中 |
| 4 | JPA `@Table` 在**父类**（空壳子类） | 命中（沿链） |
| 5 | JPA `@Table` 在**jar 里的父类** | 命中 |
| 6 | 同实体同时有 `@TableName` 与 `@Table`（值冲突） | 取 `@TableName`（优先级固定，用例钉死） |
| 7 | `@Table(name=SOME_CONST)` 非字面量 | 允许退回推断（与 `@TableName` 现有边界一致），用例只钉「不抛异常」 |

反向验证（每条都要）：

- 撤掉 S1 的段内折小写 → 第 1 格恰红（且只有它红）；
- 撤掉 S2 的 `@Table` 读取 → 第 3/4/5 格红（计数写清）；
- 撤掉沿链读取（只读本类）→ 第 4/5 格红，第 3 格仍绿（证明「沿链」被单独覆盖）。

## 六、风险

- **误配**：候选名放宽后同表多实体（多模块同名类）已由既有「多候选返回列表」处理；大小写折叠不会新增候选类名，只修「本来就该撞上的没撞上」。
- **沿链读注解进反查热路径**：`find` 对每个候选类做一次 `resolve`，沿链读注解可能多几次 PSI 访问 —— 必须靠既有三维缓存兜住（缓存键要含父类戳），并在用例里留一条「重复调用零额外解析」的读数。
- **优先级冲突**：MP 与 JPA 注解同时存在时取 `@TableName`，这是本仓既有「显式优先」口径的延续，需在计划册与 changelog 写明，避免用户以为是 bug。

## 七、未决项（需 D 决策）

- **D1**：S2 只修「反查/校验」，还是把 `EntityResolver` 的 `TableInfo`（它同时供列名、主键、逻辑删除用）整体扩到 JPA 口径？后者影响面大得多（列名策略、`@TableField` 与 `@Column` 并存），建议**本券只修表名**，其余另立。
- **D2**：大小写折叠的边界 —— `WMS_INVENTORY` 折驼峰没问题，遇到 `T_WMS_INV` 这类缩写段（`T` → `T`）是否会与既有工程约定撞车？按 S1 的「段内无小写即折」规则，`T` 仍是 `T`，干净。
- **D3**：`@Table(schema="wms", name="inventory")` 这种带 schema 的表名要不要参与匹配（当前 `find` 只按表名）。

## 八、变更记录

- 2026-12-03 08:45 立项（来源：`JpaJarWithSourcesAttachedTest` 附带读数；探针实测已定位到 `entityClassName` 与 `EntityResolver.resolveInternal` 两处）。