# `fixtures/` —— 测试夹具二进制（进仓，勿手改）

## 这里放的是什么

| 文件 | 大小 | 角色 |
|---|---|---|
| `jpa-jar-model-lib-1.0.0.jar` | 15256 B | 「实体/嵌入类/仓库接口来自依赖 JAR」的 JAR 态语料（`cn.song.jarlib.entity` / `cn.song.jarlib.repository`） |
| `jpa-jar-base-lib-1.0.0.jar` | 3792 B | 继承矩阵 **E4 的父类侧**：`SharedWmsBase`（`@MappedSuperclass`）+ `SharedQty`（`@Embeddable`），`cn.song.jarlib.base` |

两件制品。它们给下面这些**平台型（Heavy）**用例挂库根用：

- `psi/jpa/JpaInheritanceMatrixJarTest`（E1/E3：实体与父类同在 jar、类级注解沿继承链；
  E4：实体在 `jpa-jar-model-lib`、父类在 `jpa-jar-base-lib`——**两个库根一起挂**；
  E2：实体在 `jpa/jpa-jar-model-lib`、父类在 demo 仓 `jpa/jpa-jar-src-parent/src/main/java` 源码根，
  不挂 `jpa/jpa-jar-src-parent` 的 jar；
  E6：子类重声明父类同名字段——父子同在 `jpa-jar-model-lib` 内）
- `psi/jpa/JpaJarEmbeddedPreviewChainTest`（实体本身在 jar → `@Embedded` 全链预览）
- `psi/jpa/EmbeddedValueObjectInJarTest`（值对象在 jar → 嵌入列展平与命名策略）
- `psi/jpa/JpaJarClassFileAnnotationTest`（二进制 PSI 的注解可见性普查）

`jpa-jar-base-lib-1.0.0.jar` 只服务 E4：E2 格要的是「父类来自源码根」，若把这份 jar 也挂上，
E2 就退化成 E4（父类变成二进制 PSI，判别性断言失效）。

## 为什么进仓（T-JarFixtureCi 起因）

这些用例原先只认三处仓外位置：`-Dmpv.w3.fixtureJar`、同级 demo 仓
`mybatis-plus-sql-visualizer-demo/jpa/jpa-jar-model-lib/target/`、本机 `~/.m2`。
CI 上三处**都不存在**——`dev-support/test-demo/setup-test-env.ps1` 只 clone demo 并校验
`jpa/jpa-jar-model-lib/pom.xml` 在场（第 125 行是「必需文件清单」的一条），**不跑 `mvn install`**，
`target/` 里没有 jar，`~/.m2` 也没有 ⇒ `locateFixtureJar()` 返回 null ⇒ 用例 `println SKIP` 后 return，
形成**显式绿跳**：CI 上这些格子永远是「没验」，不是「验过」。

把制品放进测试资源后，`JpaJarFixture.locate()` / `locateBaseLib()` 的**第二顺位**（仅次于 `-D`
覆盖）就是 classpath 资源，本地与 CI 走同一条路径、验同一个字节。

## 来源（钉死，防漂移）

| 项 | 值 |
|---|---|
| 上游仓 | `mybatis-plus-sql-visualizer-demo`（GitHub `SongRenShuo/…` / Gitee `songrenshuo/…`，两处同历史） |
| 提交 | `f6d72bbc`（`test(fixture): UI-1203-03/05 复现夹具——空壳嵌入类 + 命名策略只在代码里注入`；本次**只重打 `jpa-jar-model-lib`**，它包含上一提交 `ab48ec5e` / `dc757b0c` / `e256c251` / `4e7a9438` / `298c9737` 的全部内容；`jpa-jar-base-lib` 该提交未改，字节沿用上一版） |
| 模块 | `jpa-jar-model-lib`（坐标 `cn.song:jpa-jar-model-lib:1.0.0`）、`jpa-jar-base-lib`（坐标 `cn.song:jpa-jar-base-lib:1.0.0`），均 `packaging=jar`、`maven.compiler.target=8` |
| SHA-256 | `jpa-jar-model-lib-1.0.0.jar` = `b7eeea0d65cbf64b75cce0151bf6048d929187767a6e1e408335071b513ea649`（仅供参考，守卫钉的是类清单）；`jpa-jar-base-lib-1.0.0.jar` = `7e68047ba13587f211c23ee939f74012a05b13c5b58b19b0f0621b100a559aec` |

> 上一版钉的是 `ab48ec5e`（`jpa-jar-model-lib` 13598 B）。**UI-1203-03** 报障（「两个 `@Embeddable`
> 值对象字段都在 `@MappedSuperclass` 父类上、具体类是空壳；命名策略只在 Java 代码里注入」）补复现
> 夹具时，demo 仓 `f6d72bbc` 把 `WmsMoveTool` / `WmsInventoryQty` 改成空壳，并新增两个组件父类
> `AbstractWmsMoveTool` / `AbstractWmsInventoryQty`，故按该提交重打这份制品（13598 → 15256 B，
> 16 个 `.class`）；`jpa-jar-base-lib` 未改、字节不变。

## 重建命令

```bash
# 1) 取该提交的两个模块源码（不碰工作区，避免带进未提交改动）
# 下列为分层后路径；钉版 f6d72bbc 是旧布局时把 jpa/ 段去掉。
git -C <demo 仓> archive f6d72bbc \
    jpa/jpa-jar-model-lib jpa/jpa-jar-base-lib | tar -x -C /tmp/demo-pin

# 2) 打包（只 package 不 install，别覆盖别人正在用的 ~/.m2 制品）
cd /tmp/demo-pin/jpa/jpa-jar-base-lib   && <mvnd 或 mvn> -o -q -DskipTests package
cd /tmp/demo-pin/jpa/jpa-jar-model-lib  && <mvnd 或 mvn> -o -q -DskipTests package

# 3) 覆盖仓内夹具（两件都要）
cp /tmp/demo-pin/jpa/jpa-jar-model-lib/target/jpa-jar-model-lib-1.0.0.jar \
   <插件仓>/src/test/resources/fixtures/jpa-jar-model-lib-1.0.0.jar
cp /tmp/demo-pin/jpa/jpa-jar-base-lib/target/jpa-jar-base-lib-1.0.0.jar \
   <插件仓>/src/test/resources/fixtures/jpa-jar-base-lib-1.0.0.jar
```

**jar 字节不可复现**（zip 条目时间戳随构建变化，同一份源码重打的 md5 会变），所以守卫钉的是
**类清单**而不是哈希：`psi/jpa/JpaJarFixturePinTest` 断言两件制品各自的 `.class` 条目覆盖
`JpaJarFixture.REQUIRED_CLASS_ENTRIES` / `REQUIRED_BASE_LIB_CLASS_ENTRIES` 全表，少一个就红
——demo 侧增删类而忘记重打夹具时，CI 会红在守卫上，而不是让 jar 轨用例静默验一个过期制品。

## `jpa-jar-model-lib-1.0.0.jar` 内类清单（`f6d72bbc` 的实际内容，16 个 `.class`）

| 类 | 角色 |
|---|---|
| `cn.song.jarlib.entity.WmsInventoryEntity` | `@Entity`，表 `wms_inventory_jar_demo`；三个 `@Embedded` + 普通列 `warehouseId` |
| `cn.song.jarlib.entity.WmsInventoryQty` | `@Embeddable` **空壳**（自身 0 字段），`extends AbstractWmsInventoryQty`；UI-1203-03 报障形态 |
| `cn.song.jarlib.entity.AbstractWmsInventoryQty` | `@MappedSuperclass` 组件父类：`packQty` / `baseQty`（`@Column` **无 name**，类型 `Double` 照原文）；qty 展平的两列由此而来 |
| `cn.song.jarlib.entity.WmsMoveTool` | `@Embeddable` **空壳**（自身 0 字段，只覆写 `setBoxNo`），`extends AbstractWmsMoveTool`；`AbstractWmsInventory` 的第二个 `@Embedded` 值对象 |
| `cn.song.jarlib.entity.AbstractWmsMoveTool` | `@MappedSuperclass` 组件父类：`palletNo` / `boxNo`（`@Column` **无 name**）；moveTool 展平成 `pallet_no` + `box_no` |
| `cn.song.jarlib.entity.WmsSku` | `@Embeddable`，字段 `inventoryStatus` |
| `cn.song.jarlib.entity.WmsItemKey` | `@Embeddable`，内含 `@Embedded LotInfo lotInfo` |
| `cn.song.jarlib.entity.WmsItemKey$LotInfo` | 静态嵌套 `@Embeddable`，字段 `receivedDate` |
| `cn.song.jarlib.entity.AbstractWmsInventory` | 抽象父类，**刻意不加** `@MappedSuperclass`（非注解父类的字段同样持久化）、`@Access(AccessType.FIELD)`；`@Column tenant_id` + **两个** `@Embedded`（`moveTool` + `qty`，两个值对象都是空壳） |
| `cn.song.jarlib.entity.WmsInventoryDerivedEntity` | `extends AbstractWmsInventory`，`@Entity`/`@Table` 在子类（常态对照） |
| `cn.song.jarlib.entity.WmsInventoryBaseEntity` | `@Entity` + `@Table(name = "WMS_INVENTORY")` + `@Id` + 字段全在父类 |
| `cn.song.jarlib.entity.WmsInventory` | **空壳子类**（一行注解都没有，客户原文形态） |
| `cn.song.jarlib.entity.WmsInventoryFromBase` | **E4**：`@Entity` + `@Table(name = "WMS_INVENTORY_SHARED")` + 自有 `@Id` / `@Column warehouse_id`；父类 `SharedWmsBase` 在**另一个 jar** |
| `cn.song.jarlib.entity.WmsInventoryFromSrcBase` | **E2**：`@Entity` + `@Table(name = "WMS_INVENTORY_SRCBASE")` + 自有 `@Id` / `@Column box_no`；父类 `SourceWmsBase` 在 demo 仓 `jpa-jar-src-parent` 的**源码根** |
| `cn.song.jarlib.entity.WmsInventoryDupEntity` | **E6**：`@Entity` + `@Table(name = "WMS_INVENTORY_DUP")`，`extends WmsInventoryBaseEntity`；**重声明**父类同名字段 `boxNo`（列名 `box_no_v2`）+ 新字段 `extraFlag`（`extra_flag`）。期望列（5 列）：`id`(PK) / `pack_qty` / `base_qty` / `box_no_v2` / `extra_flag`，**不含** `box_no` |
| `cn.song.jarlib.repository.WmsInventoryJarRepository` | Spring Data JPA 仓库（宿主 `@EnableJpaRepositories` 扫描目标） |

嵌入类内部原则上不写 `@Column` / `@AttributeOverride`——这是「列名只能由工程的隐式命名策略推导」
那批格子的复现前提。

**唯一的「显式注解」例外在 E6**（`boxNo` → `box_no_v2`）与各实体的普通列（`warehouse_id`、
`tenant_id`、`box_no`、`src_tenant_id` 等）；两个组件父类 `AbstractWmsMoveTool` /
`AbstractWmsInventoryQty` 的 `@Column` **一律不写 name**——这正是「列名只能由隐式命名策略推导」
这一形态的复现前提（默认档出 `base_qty` / `pack_qty`，component-path 档出 `qty_base_qty` /
`qty_pack_qty`）。

### 本格同步说明（UI-1203-03，`f6d72bbc`）

- **形态**：两个 `@Embeddable` 值对象（`WmsMoveTool` / `WmsInventoryQty`）都改成**空壳**——自身
  **0 字段**，字段全在 `@MappedSuperclass` 组件父类（`AbstractWmsMoveTool`：`palletNo` / `boxNo`；
  `AbstractWmsInventoryQty`：`packQty` / `baseQty`）上，`@Column` 一律无 `name`。报障原文正是
  「IS_AUTO_GENERATED / 字段在父类 → 嵌入列整段消失」的形态；插件若只读具体类自身字段，
  `moveTool` / `qty` 展平会是**零列**（不是列名错）。
- **命名策略只在代码里注入**：demo 宿主 `jpa/jpa-jar-model-demo` 的 `application.yml` 里
  `implicit_naming_strategy` 零命中，改为 `ComponentPathNamingConfig`（`HibernatePropertiesCustomizer`
  + `AvailableSettings.IMPLICIT_NAMING_STRATEGY`）编程式注入 `ComponentPathNamingStrategy`
  （`extends ImplicitNamingStrategyJpaCompliantImpl`）。插件侧的对应判据是
  `EmbeddedValueObjectInJarTest.test实体源码_命名策略写在代码里_应仍判出前缀`（模块档第 2 路词索引）。
- **列数变化**：qty 从 1 列变 2 列（`base_qty` + `pack_qty`），moveTool 仍 2 列但由
  `box_no` + `pallet_no` 承担（`tool_no` 随报障原文下线）。故 E1 / E3-own 从 6 列变 **7 列**
  （`id` / `warehouse_id` / `tenant_id` / `box_no` / `pallet_no` / `pack_qty` / `base_qty`），
  E6 从 4 列变 **5 列**；E2 / E4 / P2 等只经 `WmsInventoryBaseEntity` 或 `SharedQty` 的格子列数不变。
- **守卫同步**：`JpaJarFixture.REQUIRED_CLASS_ENTRIES` 已加
  `cn/song/jarlib/entity/AbstractWmsMoveTool.class` 与
  `cn/song/jarlib/entity/AbstractWmsInventoryQty.class`——少了它们，`JpaJarFixturePinTest` 直接红。
- **连带改的期望值**：`JpaInheritanceMatrixJarTest`（E1 三格、E3 两格、E6）、
  `JpaJarClassFileAnnotationTest`（`testJarEmbeddedFlattenReadings` /
  `testJarEntityResolveReadings` 两档列清单）、`JpaJarWithSourcesAttachedTest`
  （`testBaseline_只挂classJar` 基线列清单）。

### 上一格（UI-1203-02，`ab48ec5e`；列数口径已被上面的 UI-1203-03 取代）

- **形态**：`AbstractWmsInventory`（抽象、无 `@MappedSuperclass`、在 jar 里）上**两个** `@Embedded`
  ——`moveTool`（`WmsMoveTool`）+ `qty`（`WmsInventoryQty`），子实体 `WmsInventoryDerivedEntity`
  一个字段都不加。报障原文正是这个形态：WHERE 里的 `inv.moveTool.boxNo` / `inv.qty.baseQty`
  路径能翻译，但 SELECT 全列里看不到展开列。
- **语料 HQL**：demo 仓 `jpa/jpa-jar-model-demo` 的
  `cn.song.jarmodeldemo.service.WmsInventoryDerivedQueryService#findByBoxAndQty`
  （`FROM WmsInventoryDerivedEntity inv WHERE inv.moveTool.boxNo = :boxNo AND inv.qty.baseQty > 0
  AND inv.warehouseId = :warehouseId`）。
- **守卫同步**：`JpaJarFixture.REQUIRED_CLASS_ENTRIES` 已加
  `cn/song/jarlib/entity/WmsMoveTool.class`——少了它，`JpaJarFixturePinTest` 直接红。
- **连带改的期望值**：`JpaInheritanceMatrixJarTest` 的 E1（`testE1_实体与父类同在jar`）与
  E3-own（`testE3_源码实体自带类级注解_父类在jar`）两格原先钉「列数恰为 4」，父类多一个嵌入字段
  后为 6（`tenant_id` / `box_no` / `tool_no` / `base_qty` 来自父类，`id` / `warehouse_id` 来自子类），
  两格的列数与列清单断言随之更新。

### `jpa-jar-base-lib-1.0.0.jar` 内类清单

| 类 | 角色 |
|---|---|
| `cn.song.jarlib.base.SharedWmsBase` | `@MappedSuperclass` 抽象父类；`@Column(name = "tenant_id")` + `@Embedded SharedQty qty`（E4 的父类侧） |
| `cn.song.jarlib.base.SharedQty` | `@Embeddable`，字段 `baseQty`（无 `@Column`，列名靠隐式命名策略） |

`jpa-jar-model-lib` 的 pom 把这两个模块声明为 **`provided`** 依赖：父类库不传递进宿主，
插件侧才能分别挂「实体 jar + 基类 jar」（E4）与「实体 jar + 源码根」（E2），形态不被 workspace 代换掉。
E2 要用的源码根是 demo 仓 `jpa/jpa-jar-src-parent/src/main/java`（`SourceWmsBase` + `SourceQty`）。

## 别做的事

- **别手工改 jar 内容**（解包换类再打包）：`JpaInheritanceMatrixJarTest` 等读的就是这些字节，
  改出来的制品不再对应任何 demo 提交，读数失去意义。要改先改 demo 源、提交、再按上面命令重打。
- **别在测试里编译/打包造 jar**：IDE 平台测试跑在 JBR 上，`ToolProvider.getSystemJavaCompiler()` 为 null
  （上一批实测走不通，已整体删除，见 `JpaInheritanceMatrixJarTest` 类注释）。
- **别把 `-Dmpv.w3.fixtureJar` / `-Dmpv.w3.baseLibJar` 当常态**：那是临时实验口，CI 与日常门禁一律走仓内资源。
