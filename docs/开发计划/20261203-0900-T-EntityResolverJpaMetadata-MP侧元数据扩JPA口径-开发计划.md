# T-EntityResolverJpaMetadata：MP 侧 `TableInfo` 扩到 JPA 口径（列名 / 主键 / 瞬态）

- 立项日期：2026-12-03 09:00
- 来源：`T-ReverseLookupJpaTable`（UI-1203-01）的 D1 决策 —— 该券只修**表名**，本券接「其余」
- 等级：P2（影响生成的 Java 代码与 CRUD SQL 字面，不修也不至于崩，但 JPA 实体会产出错列名）

## 一、现状（已取证，别重复猜）

`EntityResolver.resolveInternal`（`psi/EntityResolver.kt:102`）**已有相当一部分 JPA 支持**，不是纯 MP：

| 能力 | 现状 | 锚点 |
|---|---|---|
| 类级 `@AttributeOverride` | ✅ 已读 | `:118` `JpaMetadataReader.attributeOverrides(entityClass)` |
| `@Embedded` / `@Embeddable` 展平 | ✅ 已展平（含类级覆写） | `:197` `JpaMetadataReader.isEmbeddedField` + `resolveEmbeddedColumns` |
| `@EmbeddedId` → 复合主键 | ✅ 已回填 | `:139-145` |
| 类级表名 | ❌ 只读 `@TableName`（本券不修，见 UI-1203-01） | `:107` |
| **列名** | ⚠️ 只读 `@TableField`，否则命名策略推断 | `:175`、`resolveColumns` |
| **主键** | ⚠️ 只读 `@TableId` / `@EmbeddedId` | `TABLE_ID = com.baomidou…TableId:489` |
| **瞬态字段** | ⚠️ 只认 `@TableField(exist=false)` | `:177` |
| 逻辑删除 | 只认 `@TableLogic`（JPA 无对应概念，保持 null 是正确口径） | `:122` |
| 版本列 | 只认 MP `@Version` | `:128`、`:493` |

也就是说：**纯 JPA 实体（`@Column(name="BOX_NO")`、`@Id`、`@Transient`）在 MP 侧会被当成「没有 MP 注解的普通类」**，表名列名全走命名策略推断 —— 推断值恰好对时看不出问题，一旦实体用了显式列名/瞬态字段，生成的 `QueryWrapper` 列名、`CrudSqlGenerator` 的 SQL 字面就是错的。

## 二、目标与非目标

**目标**：同一实体上，**MP 侧 `EntityResolver` 与 JPA 侧 `JpaEntityResolver` 给出相同的表名 / 列名集合 / 主键集合**（表名由 UI-1203-01 补齐，本券管剩下三项）。

**非目标**：

- 不改 `JpaEntityResolver`（正向链已正确，两链对齐以它为基准）；
- 不引入 ASM / 字节码读取（仍走 PSI + `findFlex` 的注解文本兜底轨）；
- 不识别 JPA 的逻辑删除等价物（`@SQLDelete` / `@Where`）—— 见 §七 D2；
- 不动 `TableInfo` 的字段结构（只改取值来源）。

## 三、方案

### S1 列名三级优先级

`resolveColumns`：`@TableField`（MP 显式）→ `@Column(name=…)`（JPA 显式，含 `@AttributeOverride` 叠加）→ 命名策略推断。

- 空字符串 `@Column(name="")` 视为「未指定」（JPA 语义），回落推断；
- `@Column(name=…)` 与 `@TableField` 同时存在且冲突 → 取 `@TableField`（与表名同口径：MP 显式优先）；
- `@Embedded` 展平路径里的列名已走 `ColumnNameCalibrator.resolveEmbeddedPathName`（JPA 口径），本券不改，但要在用例里交叉验证「展平列名两链一致」。

### S2 主键来源

`@TableId` → `@Id` → `@EmbeddedId`（后者现状已支持，只补 `@Id` 单键这一格）。`@IdClass` 复合键：若成本可控顺带支持，否则登记为边界（见 D3）。

### S3 瞬态字段

`@TableField(exist=false)` → `@Transient`（`jakarta.persistence.Transient` / `javax.persistence.Transient`）。判据走 `findFlex`（含文本兜底轨），jar 里的实体同样生效。

### S4 缓存与沿链

- 缓存三维键（文件 + 类名 + 配置签名）**必须含父类戳**：父类加 `@Column` 后不能返回旧 `TableInfo`（D254 已有父类链修改戳先例，照抄）；
- 字段收集已走 `collectFieldsIncludingSuper`，父类在 jar 时注解读取非源码路径要单独验一格。

## 四、验收判据

新类 `EntityResolverJpaMetadataTest`（Heavy，挂现有夹具 jar）：

| # | 形态 | 期望 |
|---|---|---|
| 1 | 纯 JPA 实体 `@Column(name="BOX_NO")` | 列名取 `BOX_NO`（不是 `box_no` 推断值） |
| 2 | MP `@TableField` 与 `@Column` 冲突 | 取 `@TableField` |
| 3 | `@Column(name="")` | 回落命名策略，不产出空列名 |
| 4 | `@Id` 单主键 | `pkColumns = [id]`，与 `@TableId` 形态一致 |
| 5 | `@Transient` 字段 | 不进 `columns`（与 `@TableField(exist=false)` 同效） |
| 6 | `@Embedded` 展平列名 | 与 `JpaEntityResolver` 读数**逐字相同**（交叉断言） |
| 7 | 父类在 jar、`@Column` 在父类 | 读得到 |
| 8 | **两链一致性总闸**：同实体分别过 `EntityResolver` 与 `JpaEntityResolver` | 表名 / 列名集合 / 主键集合三者相等 |

反向验证（每条都要读到红的格数）：

- 撤 `@Column` 读取 → 第 1 格红，第 2 格仍绿（证明优先级不是靠覆盖 `@TableField` 实现的）；
- 撤 `@Transient` 判定 → 第 5 格红；
- 撤 `@Id` 支持 → 第 4 格红，第 8 格红（说明总闸真在起作用，不是空断言）。

## 五、影响面（改动前必读）

`EntityResolver.resolve` 有 **41 处调用点 / 8 个消费者**，其中会改「用户可见字面」的：

- `reverse/JavaCodeGenerator`（生成的 Java 代码里的列名常量）
- `psi/BatchOperationConverter`（批量面板的列清单）
- `generator/CrudSqlGenerator`（生成的 SQL 字面）
- `ui/SqlPreviewService(Enhancements)`（预览列集合）

**因此本券必须先跑「改动前基线」**：把现有 4 个消费者的用例读数落盘，改动后逐项对照，任何差异都要能解释成「JPA 实体修正」而不是「MP 实体回归」。

## 六、风险

- **误伤 MP 实体**：优先级实现若写成「先读 `@Column` 再读 `@TableField`」，MP+JPA 混合实体会集体变列名 —— 必须 `@TableField` 短路在前，用例 2 就是防这个。
- **性能**：每个字段多一次 `findFlex`（走 `PsiModifierListOwner` 缓存），1k 字段实体上要测一次 resolve 墙钟；若超预算，按 `ColumnNameCalibrator` 的既有做法加按类缓存的注解摘要。
- **jar 内注解**：`@Column` 在 class 文件上可读（`JpaJarClassFileAnnotationTest` 已证 `@Table`/`@Embedded` 可读），但要确认 `jakarta.*` 与 `javax.*` 两套 FQN 都在 `findFlex` 的兜底轨里。

## 七、未决项

- **D1**：优先级最终口径确认 —— MP `@TableField` > JPA `@Column` > 推断（本册默认），还是反过来？建议按「用户显式写的那个 ORM 注解优先」的对称原则取前者。
- **D2**：JPA 的逻辑删除等价物（`@SQLDelete` / `@Where(clause=…)`）要不要识别？建议**不做**：它改的是 SQL 形态而非列，属于另一条语义链。
- **D3**：`@IdClass` 复合键是否支持？建议本券只做 `@Id` 单键 + 现有 `@EmbeddedId`，`@IdClass` 登记边界。

## 八、变更记录

- 2026-12-03 09:00 立项（由 UI-1203-01 的 D1 决策拆出；现状测绘见 §一，含「已有 JPA 支持」清单，避免重复实现）。