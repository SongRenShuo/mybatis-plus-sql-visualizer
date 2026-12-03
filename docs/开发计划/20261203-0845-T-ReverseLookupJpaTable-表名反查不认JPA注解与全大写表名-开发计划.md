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

## 七、未决项（2026-12-03 09:00 已决策）

- **D1（已定）：本券只修表名**；`TableInfo` 的列名 / 主键 / 版本列 / 逻辑删除整体扩到 JPA 口径另立一券 —— `T-EntityResolverJpaMetadata`（`docs/开发计划/20261203-0900-T-EntityResolverJpaMetadata-MP侧元数据扩JPA口径-开发计划.md`）。理由：`EntityResolver.resolve` 有 41 处调用点、跨 8 个消费者（`BatchOperationConverter` / `JavaCodeGenerator` / `SqlToJavaConverter` / `CrudSqlGenerator` / `SqlPreviewService(Enhancements)` / `ColumnNameCalibrator` 等），列名口径一动会改「生成的 Java 代码字面」与「CRUD SQL 字面」，必须单独取证与单独验收。
- **D2（已定）：S1 的折叠规则＝「段内无小写字母才折」** —— `T_WMS_INV` 的 `T` 段保持 `T`，`WMS` → `Wms`，`wmsInventory` 段内含小写故原样保留，避免 `Wmsinventory`。
- **D3（已定）：schema 不参与匹配。** 依据是实测的链路事实：反查拿到的表名在解析阶段就被剥成裸表名了 —— `SqlReverseParser.parseTableName`（`reverse/SqlReverseParser.kt:663`）返回 `stripQualified(consumeQualified(cursor))`，而 `stripQualified`（同文件 `:1366`）是 `text.substringAfterLast('.').trim('`')`。所以 `wms.inventory` / `` `wms`.`inventory` `` 到 `EntityClassFinder.find` 时都已经是 `inventory`。要让 schema 参与，得先把限定名一路透传（解析器 → 候选 → 匹配 → 生成），改动面远大于收益；且 `@Table(schema=…)` 在真实工程里多用于 DBA 分区/多租户，运行期 schema 常由连接决定、与注解不一致，按注解匹配反而会**漏配**。留了后路：`TableInfo.schema` 字段已存在（`model/TableInfo.kt:97`），将来若要按 schema 消歧，先做「同表名多候选」的次级判据，不动主匹配。

## 八、变更记录

- 2026-12-03 08:45 立项（来源：`JpaJarWithSourcesAttachedTest` 附带读数；探针实测已定位到 `entityClassName` 与 `EntityResolver.resolveInternal` 两处）。
- 2026-12-03 09:10 实施完成（`04c9e3645`，分支 `t-revlookup`）：S1 改在 `JavaCodeGenerator.entityClassName` 这个唯一事实源上（全仓 11 处调用点已核，无一处依赖「全大写表名→全大写类名」旧行为；若只在 `candidateClassNames` 加候选，生成侧仍会写 `WMSINVENTORY`，正好是要消掉的两套口径）；S2 复用 `EntityClassMetaChain.nearestValue` + `JpaMetadataReader.findFlex`（与 `JpaEntityResolver` 同一条链，未引入 ASM）；缓存结论＝已有「文件戳 + 继承链戳（D254）+ 配置签名」三维，父类改 `@Table` 会变继承链戳，无需新增维度。
- 2026-12-03 09:19 合流 master `03621a2e3`。
- 读数：`ReverseLookupJpaTableTest` **8/0/0/0**（含矩阵 1~7 格 + 附加格「`find` 大小写两形态结果集相同」；每格配「只有本次改动才满足」的判别性断言——注解索引与全项目推断回补这两条既有路径会兜住 `find` 非空，故「`find` 非空」本身不作判据）。
- 反向验证三条（主控在主仓串行跑，各注入后完整还原）：
  - R1 撤掉段内折小写（`JavaCodeGenerator`）→ **恰红 1 例** `test1_全大写表名`；
  - R2 撤掉 `?: jpaTableName(entityClass)` 一级 → **红 3 例**（`test3` 自身 `@Table`、`test4` 父类、`test5` jar 父类）；
  - R3 把 `jpaTableName` 从沿链改成只读本类 → **红 2 例**（`test4`/`test5`），`test3` 仍绿 —— 证明「沿链」被单独覆盖，不是靠 `@Table` 一级整体兜住。
- 合流后定向总回归（本券 + 另一券 + `psi.EntityResolver*` + `psi.jpa.JpaJar*` + `psi.jpa.JpaInheritanceMatrix*` + `reverse.*`）：**442/0/0/0**。