# `fixtures/` —— 测试夹具二进制（进仓，勿手改）

## 这里放的是什么

| 文件 | 大小 | 角色 |
|---|---|---|
| `jpa-jar-model-lib-1.0.0.jar` | 12050 B | 「实体/嵌入类/仓库接口来自依赖 JAR」的 JAR 态语料（`cn.song.jarlib.entity` / `cn.song.jarlib.repository`） |
| `jpa-jar-base-lib-1.0.0.jar` | 3792 B | 继承矩阵 **E4 的父类侧**：`SharedWmsBase`（`@MappedSuperclass`）+ `SharedQty`（`@Embeddable`），`cn.song.jarlib.base` |

两件制品。它们给下面这些**平台型（Heavy）**用例挂库根用：

- `psi/jpa/JpaInheritanceMatrixJarTest`（E1/E3：实体与父类同在 jar、类级注解沿继承链；
  E4：实体在 `jpa-jar-model-lib`、父类在 `jpa-jar-base-lib`——**两个库根一起挂**；
  E2：实体在 `jpa-jar-model-lib`、父类在 demo 仓 `jpa-jar-src-parent/src/main/java` 源码根，
  不挂 `jpa-jar-src-parent` 的 jar）
- `psi/jpa/JpaJarEmbeddedPreviewChainTest`（实体本身在 jar → `@Embedded` 全链预览）
- `psi/jpa/EmbeddedValueObjectInJarTest`（值对象在 jar → 嵌入列展平与命名策略）
- `psi/jpa/JpaJarClassFileAnnotationTest`（二进制 PSI 的注解可见性普查）

`jpa-jar-base-lib-1.0.0.jar` 只服务 E4：E2 格要的是「父类来自源码根」，若把这份 jar 也挂上，
E2 就退化成 E4（父类变成二进制 PSI，判别性断言失效）。

## 为什么进仓（T-JarFixtureCi 起因）

这些用例原先只认三处仓外位置：`-Dmpv.w3.fixtureJar`、同级 demo 仓
`mybatis-plus-sql-visualizer-demo/jpa-jar-model-lib/target/`、本机 `~/.m2`。
CI 上三处**都不存在**——`dev-support/test-demo/setup-test-env.ps1` 只 clone demo 并校验
`jpa-jar-model-lib/pom.xml` 在场（第 125 行是「必需文件清单」的一条），**不跑 `mvn install`**，
`target/` 里没有 jar，`~/.m2` 也没有 ⇒ `locateFixtureJar()` 返回 null ⇒ 用例 `println SKIP` 后 return，
形成**显式绿跳**：CI 上这些格子永远是「没验」，不是「验过」。

把制品放进测试资源后，`JpaJarFixture.locate()` / `locateBaseLib()` 的**第二顺位**（仅次于 `-D`
覆盖）就是 classpath 资源，本地与 CI 走同一条路径、验同一个字节。

## 来源（钉死，防漂移）

| 项 | 值 |
|---|---|
| 上游仓 | `mybatis-plus-sql-visualizer-demo`（GitHub `SongRenShuo/…` / Gitee `songrenshuo/…`，两处同历史） |
| 提交 | `4e7a9438a7af3254bb768432ac5dbc330f73cdef`（`test(demo): 继承矩阵补两格夹具——父类在另一个 jar / 父类在源码模块`；本次两件制品都取自该提交，它包含上一提交 `298c9737` 的全部内容） |
| 模块 | `jpa-jar-model-lib`（坐标 `cn.song:jpa-jar-model-lib:1.0.0`）、`jpa-jar-base-lib`（坐标 `cn.song:jpa-jar-base-lib:1.0.0`），均 `packaging=jar`、`maven.compiler.target=8` |
| SHA-256 | `jpa-jar-model-lib-1.0.0.jar` = `0ac8c4dcae2044e4930d4f21677a75eb3109dd457e8793b210c36cd440d4abd4`；`jpa-jar-base-lib-1.0.0.jar` = `7e68047ba13587f211c23ee939f74012a05b13c5b58b19b0f0621b100a559aec` |

> 上一版钉的是 `298c9737`（`jpa-jar-model-lib` 9892 B）。T-EntityInheritanceMatrix 补 E2/E4 两格时，
> demo 仓 `4e7a9438` 给 `jpa-jar-model-lib` 加了 `WmsInventoryFromBase` / `WmsInventoryFromSrcBase`
> 两个实体、并新增 `jpa-jar-base-lib` 模块（E4 的第二个 jar），故夹具按新提交重打、两件一起进仓。

## 重建命令

```bash
# 1) 取该提交的两个模块源码（不碰工作区，避免带进未提交改动）
git -C <demo 仓> archive 4e7a9438a7af3254bb768432ac5dbc330f73cdef \
    jpa-jar-model-lib jpa-jar-base-lib | tar -x -C /tmp/demo-pin

# 2) 打包（只 package 不 install，别覆盖别人正在用的 ~/.m2 制品）
cd /tmp/demo-pin/jpa-jar-base-lib   && <mvnd 或 mvn> -o -q -DskipTests package
cd /tmp/demo-pin/jpa-jar-model-lib  && <mvnd 或 mvn> -o -q -DskipTests package

# 3) 覆盖仓内夹具（两件都要）
cp /tmp/demo-pin/jpa-jar-model-lib/target/jpa-jar-model-lib-1.0.0.jar \
   <插件仓>/src/test/resources/fixtures/jpa-jar-model-lib-1.0.0.jar
cp /tmp/demo-pin/jpa-jar-base-lib/target/jpa-jar-base-lib-1.0.0.jar \
   <插件仓>/src/test/resources/fixtures/jpa-jar-base-lib-1.0.0.jar
```

**jar 字节不可复现**（zip 条目时间戳随构建变化，同一份源码重打的 md5 会变），所以守卫钉的是
**类清单**而不是哈希：`psi/jpa/JpaJarFixturePinTest` 断言两件制品各自的 `.class` 条目覆盖
`JpaJarFixture.REQUIRED_CLASS_ENTRIES` / `REQUIRED_BASE_LIB_CLASS_ENTRIES` 全表，少一个就红
——demo 侧增删类而忘记重打夹具时，CI 会红在守卫上，而不是让 jar 轨用例静默验一个过期制品。

## `jpa-jar-model-lib-1.0.0.jar` 内类清单（`4e7a9438` 的实际内容）

| 类 | 角色 |
|---|---|
| `cn.song.jarlib.entity.WmsInventoryEntity` | `@Entity`，表 `wms_inventory_jar_demo`；三个 `@Embedded` + 普通列 `warehouseId` |
| `cn.song.jarlib.entity.WmsInventoryQty` | `@Embeddable`，字段 `baseQty` |
| `cn.song.jarlib.entity.WmsSku` | `@Embeddable`，字段 `inventoryStatus` |
| `cn.song.jarlib.entity.WmsItemKey` | `@Embeddable`，内含 `@Embedded LotInfo lotInfo` |
| `cn.song.jarlib.entity.WmsItemKey$LotInfo` | 静态嵌套 `@Embeddable`，字段 `receivedDate` |
| `cn.song.jarlib.entity.AbstractWmsInventory` | 抽象父类，**刻意不加** `@MappedSuperclass`；`@Column tenant_id` + `@Embedded qty` |
| `cn.song.jarlib.entity.WmsInventoryDerivedEntity` | `extends AbstractWmsInventory`，`@Entity`/`@Table` 在子类（常态对照） |
| `cn.song.jarlib.entity.WmsInventoryBaseEntity` | `@Entity` + `@Table(name = "WMS_INVENTORY")` + `@Id` + 字段全在父类 |
| `cn.song.jarlib.entity.WmsInventory` | **空壳子类**（一行注解都没有，客户原文形态） |
| `cn.song.jarlib.entity.WmsInventoryFromBase` | **E4**：`@Entity` + `@Table(name = "WMS_INVENTORY_SHARED")` + 自有 `@Id` / `@Column warehouse_id`；父类 `SharedWmsBase` 在**另一个 jar** |
| `cn.song.jarlib.entity.WmsInventoryFromSrcBase` | **E2**：`@Entity` + `@Table(name = "WMS_INVENTORY_SRCBASE")` + 自有 `@Id` / `@Column box_no`；父类 `SourceWmsBase` 在 demo 仓 `jpa-jar-src-parent` 的**源码根** |
| `cn.song.jarlib.repository.WmsInventoryJarRepository` | Spring Data JPA 仓库（宿主 `@EnableJpaRepositories` 扫描目标） |

嵌入类内部一律不写 `@Column` / `@AttributeOverride`——这是复现前提（列名只能由工程的隐式命名策略推导）。

### `jpa-jar-base-lib-1.0.0.jar` 内类清单

| 类 | 角色 |
|---|---|
| `cn.song.jarlib.base.SharedWmsBase` | `@MappedSuperclass` 抽象父类；`@Column(name = "tenant_id")` + `@Embedded SharedQty qty`（E4 的父类侧） |
| `cn.song.jarlib.base.SharedQty` | `@Embeddable`，字段 `baseQty`（无 `@Column`，列名靠隐式命名策略） |

`jpa-jar-model-lib` 的 pom 把这两个模块声明为 **`provided`** 依赖：父类库不传递进宿主，
插件侧才能分别挂「实体 jar + 基类 jar」（E4）与「实体 jar + 源码根」（E2），形态不被 workspace 代换掉。
E2 要用的源码根是 demo 仓 `jpa-jar-src-parent/src/main/java`（`SourceWmsBase` + `SourceQty`）。

## 别做的事

- **别手工改 jar 内容**（解包换类再打包）：`JpaInheritanceMatrixJarTest` 等读的就是这些字节，
  改出来的制品不再对应任何 demo 提交，读数失去意义。要改先改 demo 源、提交、再按上面命令重打。
- **别在测试里编译/打包造 jar**：IDE 平台测试跑在 JBR 上，`ToolProvider.getSystemJavaCompiler()` 为 null
  （上一批实测走不通，已整体删除，见 `JpaInheritanceMatrixJarTest` 类注释）。
- **别把 `-Dmpv.w3.fixtureJar` / `-Dmpv.w3.baseLibJar` 当常态**：那是临时实验口，CI 与日常门禁一律走仓内资源。
