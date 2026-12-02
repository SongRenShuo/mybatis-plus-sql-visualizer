# T-EntityInheritanceMatrix —— 实体继承形态矩阵 + 类级注解不沿继承链读

- 任务编号：T-EntityInheritanceMatrix
- 立项时间：2026-12-02 10:30
- 触发：用户转述外部客户报障（2026-12-02 截图）——`public class WmsInventory extends AbstractWmsInventory {}`，**两个类同在依赖 jar**，字段（含 `@Embedded`）定义在父类，观感「extends 的类没被识别、字段丢了」；客户给出的查询片段：`FROM WMS_INVENTORY inv WHERE inv.box_no = ? AND inv.base_qty > 0`
- 关联：`EntityFieldCollector`（D254 继承链字段）、`JpaEntityResolver.resolveInternal`、`JpaMetadataReader.readClassMeta`、T-Embedded*（jar 内 `@Embedded` 系列）

---

## 〇、一句话结论

**「父类在 jar」这件事本身没坏**（字段沿继承链收集、`@Embedded` 展平、component-path 前缀都实测通过）；
真缺陷是 **类级注解（`@Entity` / `@Table` / `@Id` 的归属判定）不沿继承链读**——父类写了 `@Table(name="WMS_INVENTORY")`、
子类是空壳时，插件按子类名推断出 `wms_inventory`，与真库表名对不上，用户观感即「这个实体没被识别」。

---

## 一、取证读数（hibernate 无关，纯插件侧，取证探针 `JarParentInheritanceReproTest`）

> 探针已转正并入矩阵 jar 轨 E1 三格后删除（§6.6-4）；下表是本轮实施**前**的原始读数，保留作为根因判定的依据。

夹具（demo 仓 `jpa-jar-model-lib`，同 jar）：
- `AbstractWmsInventory`（抽象、**无** `@MappedSuperclass`）：`@Column tenant_id` + `@Embedded qty`
- `WmsInventoryDerivedEntity extends AbstractWmsInventory`：`@Entity @Table(wms_inventory_derived_demo)` + 自有 `id`/`warehouse_id`
- `WmsInventoryBaseEntity`（抽象）：`@Entity @Table(name="WMS_INVENTORY")` + `@Id id` + `@Column box_no` + `@Embedded qty`
- `WmsInventory extends WmsInventoryBaseEntity`：**空壳，一行注解都没有**（客户原文形态）

| 档 | 读数 | 结论 |
|---|---|---|
| 1 父类字段（默认命名） | `collected=[tenantId, qty, id, warehouseId]`；`tenantId→tenant_id`、`baseQty→base_qty` | ✅ 正确 |
| 2 父类字段（component-path） | `baseQty→qty_base_qty` | ✅ 正确 |
| 3 **空壳子类 + 类级注解在父类** | `collected=[id, boxNo, qty]`；列 `id(PK)/box_no/base_qty` **全在**；但 `table=wms_inventory` ≠ 父类 `@Table` 的 `WMS_INVENTORY` | ❌ **缺陷**：类级注解不沿链读 |

即：**字段侧已沿继承链，类级注解侧没有**。两侧口径不一致，正是「时好时坏」的温床（L129 同型）。

---

## 二、形态矩阵（本轮要覆盖的全部组合）

维度：**类级注解位置** × **继承深度/父类种类** × **字段位置** × **命名策略** × **文件位置** × **注解命名空间**。

### 2.1 类级注解位置（A）
| # | 形态 | 期望 |
|---|---|---|
| A1 | `@Entity`+`@Table`+`@Id` 全在子类（现状常态） | 不变（回归基线） |
| A2 | 全在父类，子类空壳（**已红**） | 表名/主键取父类 |
| A3 | `@Entity` 在子类、`@Table` 在父类 | 表名取父类，实体归属仍按子类 |
| A4 | `@Entity` 在父类、`@Table` 在子类 | 表名取子类（最近声明优先），实体判定不被父类 `@Entity` 误扩 |
| A5 | 父类 `@Entity` + 子类 `@Entity`（JPA 继承：`@Inheritance`） | 各自是实体；子类表名按自身/`@Inheritance` 策略 |

### 2.2 继承深度与父类种类（B）
| # | 形态 | 期望 |
|---|---|---|
| B1 | 单级：`Child extends Base` | 父类字段/注解生效 |
| B2 | 两级：`Child extends Mid extends Base` | 三代字段顺序「最上→最下」，类级注解 nearest-wins |
| B3 | 父类 `@MappedSuperclass` | 同上（不因有注解才认） |
| B4 | 父类**完全无注解**（普通 POJO 基类） | 字段仍持久化（JPA 规范），类级注解继续向上找 |
| B5 | 父类是 `abstract class` | 与 B4 同 |

### 2.3 字段位置与覆盖（C）
| # | 形态 | 期望 |
|---|---|---|
| C1 | 父类普通 `@Column` 字段 | 进列（已绿） |
| C2 | 父类 `@Embedded`（值对象同 jar） | 展平 + 段前缀（已绿） |
| C3 | 父类 `@Id` | 主键判定成立（已绿） |
| C4 | 父类 `@EmbeddedId` / `@IdClass` | 复合主键列清单成立 |
| C5 | 子类重写父类同名字段（改 `@Column`） | 子类优先，父类同名字段不重复出列 |
| C6 | 父类 `static` / `transient` 字段 | 不出列 |
| C7 | 父类 `@Transient` 字段 | 不出列 |
| C8 | 父类 `@Embedded` 里再套 `@Embedded`（三层） | 全段前缀 |

### 2.4 命名策略（D）
| # | 形态 | 期望 |
|---|---|---|
| D1 | 工程无配置（默认隐式命名） | `base_qty`（无前缀） |
| D2 | 工程配 `component-path` | `qty_base_qty`（带前缀） |
| D3 | `@AttributeOverride` 在父类字段 / 类级在父类 | 覆写生效 |

### 2.5 文件位置（E）
| # | 形态 | 期望 |
|---|---|---|
| E1 | 实体与父类**同在 jar**（客户形态，已验） | 全通 |
| E2 | 实体在 jar、父类在**源码** | 全通 |
| E3 | 实体在**源码**、父类在 jar | 全通 |
| E4 | 实体在 jar、父类在**另一个 jar**（共享基类） | 全通（IDE 能解析即应通） |
| E5 | 父类在 jar 但**模块 classpath 缺该 jar** | 显式降级（只出本类字段 + 预览给一句「父类不可解析」提示，**不许静默丢列**） |

### 2.6 注解命名空间（F）
| # | 形态 | 期望 |
|---|---|---|
| F1 | 全 `javax.persistence`（Boot 2.x） | 通 |
| F2 | 全 `jakarta.persistence`（Boot 3.x） | 通 |
| F3 | 父子混用 `javax` / `jakarta` | 不崩、按各自注解生效，缺一侧时给提示 |

---

## 三、根因与修法

**根因**：`JpaEntityResolver.resolveInternal` 里，字段走 `EntityFieldCollector.collectColumns`（沿 `superClass` 链），
而类级注解走 `JpaMetadataReader.readClassMeta(entityClass)` / `tableAnnotationValue(entityClass)`——**只读本类**。

**修法**（最小面，不改字段侧）：
1. 新增「类级注解沿链读」的单一入口（如 `EntityClassMetaChain.nearest(clazz) { annotation }`）：
   自子类向上找**最近一处声明**，返回 `(值, 声明类)`；找不到返回 null。
2. `tableAnnotationValue` / `readClassMeta`（schema/catalog/`@Inheritance`/`@DiscriminatorColumn`/`@SecondaryTable`/类级 `@AttributeOverride`）全部改走该入口。
3. `@Id` 归属判定沿用字段侧（已沿链），但**主键列角色**要确认：父类 `@Id` 在空壳子类下仍判 PRIMARY（实测已绿，加用例钉住）。
4. E5（父类不可解析）：`superClass == null` 且类名非 `java.lang.Object` 时，**不得静默**——预览附一句提示。

---

## 四、验收判据

1. 矩阵用例（新测试类 `JpaInheritanceMatrixTest`，Light 桶 `BasePlatformTestCase` + jar 夹具 Heavy 子集）逐格覆盖 §二 A1–F3，**每格至少一条断言**，读数落盘。
2. 修前先把 §二 全格跑一遍，把红格登记在册（预期红格：A2、A3、B2 的 nearest-wins、C4、C5、D3、E5）。
3. 反向验证（三条）：
   - ① 把类级注解读取改回「只读本类」→ A2/A3/B2 恰红；
   - ② 把 `nearest` 改成「取最远（最顶层）」→ A4 恰红（子类声明被父类盖掉）；
   - ③ E5 提示摘掉 → E5 恰红。
4. 既有用例零回归：`JpaEntityResolverTest`、`JpaEntityResolverInheritanceFieldTest`、`JpaJarEmbeddedPreviewChainTest`、`EmbeddedValueObjectInJarTest`。

---

## 五、决策点

| 编号 | 决策 | 建议 |
|---|---|---|
| D-1 | 类级注解沿链读的范围：只 `@Table`/`@Entity`，还是含 `@Inheritance`/`@DiscriminatorColumn`/`@SecondaryTable`/类级 `@AttributeOverride` | **全量**（口径一致才不会再分叉） |
| D-2 | nearest-wins 还是「子类声明优先、父类只补缺」 | **nearest-wins**（同一注解父子都写时取子类，符合 Java 覆盖直觉） |
| D-3 | 父类 `@Entity` + 子类无注解时，子类是否算实体 | **算**（JPA 里子类继承实体身份；但表名/主键仍 nearest-wins） |
| D-4 | E5（父类不可解析）是否加预览提示 | **加**（静默丢列是最难排查的一类） |
| D-5 | 是否顺带覆盖 `@MappedSuperclass` 缺注解的字段持久化 | 覆盖（B4，规范如此） |

---

## 六、实施记录

**实施**：2026-12-02，分支 `t-jar-extends`（**未合流、未 push 插件仓**）。

### 6.1 提交

| 提交 | 内容 |
|---|---|
| `ba0626a3c` | 修：新增 `EntityClassMetaChain` + `JpaEntityResolver` / `JpaMetadataReader` / 预览链改走链入口 + 两条矩阵测试（源码轨 26 例、jar 轨 5 例） |
| 本册所在 docs 提交 | 账：CHANGELOG 一句（`ba0626a3c`）、本册 §六、`docs/索引/开发计划.md` 状态改「已实施」 |

### 6.2 修前红格清单（＝反向 ① 实测：类级注解改回只读本类后的红格，**13 格**）

A2、A3、A5、B1、B2、B4、B5、C4、D3、F1、F2、F3、客户原文形态（原生 SQL 表名与列回填）。

与 §四.2 预期对账：

- 预期里的 **C5 实测绿**——「子类重写父类同名字段」是**字段侧**行为，D254 起就沿链，与类级注解无关，本批不在红格内；
- 预期只点了 A2 / A3 / B2，实测红格**多出 10 格**：凡「类级注解写在父类」的格子都红（A5 的 `@Inheritance`/判别列、B1/B4/B5 的父类 `@Table`、C4 的父类 `@IdClass`、D3 的父类类级 `@AttributeOverride`、F1–F3 的父类 `@Table`、客户原文的表名）。**红格清单以本表为准，§四.2 的预判作废**。

### 6.3 定向读数（全部本地实跑，读数取自 `build/test-results/*.xml`）

| 用例 | 桶 | 读数（tests/fail/err/skipped） |
|---|---|---|
| `JpaInheritanceMatrixTest`（源码轨） | Light | **26 / 0 / 0 / 0** |
| `JpaInheritanceMatrixJarTest`（jar 轨） | Heavy | **5 / 0 / 0 / 0**（skipped 0） |
| `JpaJarEmbeddedPreviewChainTest` | Heavy | 3 / 0 / 0 / 0 |
| `EmbeddedValueObjectInJarTest` | Heavy | 9 / 0 / 0 / 0 |
| `JpaEntityResolverTest` | Light | 26 / 0 / 0 / 0 |
| `JpaEntityResolverInheritanceFieldTest` | Light | 3 / 0 / 0 / 0 |

jar 轨读数非空绿：日志含 `[MatrixJar] fixture=F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer-demo\jpa-jar-model-lib\target\jpa-jar-model-lib-1.0.0.jar`，且每例都打了 `table=/columns=` 取证行（空壳子类 `table=WMS_INVENTORY columns=[id(PK), box_no, base_qty]`、component-path 档 `baseQty→qty_base_qty`）。

**Heavy 轨在主仓跑**（工作树冷沙箱两次 `Indexing timeout`，主仓同用例 20.5s 通过）：把改动与测试临时拷进主仓 `src/test`，跑完 `git checkout` 还原 + 删未跟踪副本，主仓 `git status` 只剩既有的 `.worktrees/` 与 `record/embname_accept.py` 两条。

### 6.4 三条反向验证（红→绿）

| # | 反向动作 | 实测红格 | 判据 |
|---|---|---|---|
| ① | `EntityClassMetaChain.chain` 改回「只读本类」 | **13 红**：A2 A3 A5 B1 B2 B4 B5 C4 D3 F1 F2 F3 客户原文形态 | 与 6.2 同一条读数（该改动即「修前」形态） |
| ② | `nearestOf` 改取「最顶层」 | **3 红**：A4 A5 B2 | A4 是靶心（子类 `@Table` 被父类盖掉）；A5 / B2 是同一 nearest-wins 契约的姊妹格，一起红属预期 |
| ③ | `unresolvedParentDegradation` 返回空列表 | **恰 1 红**：E5 | 摘掉提示即 E5 红，证明该格真由提示撑着（含预览 warning 断言） |

三条反向各自还原后复绿（源码轨 26/0/0/0 复跑确认，源码内无 `REVERSE-` 残留）。

### 6.5 矩阵覆盖：真覆盖 vs 盲区

真覆盖 **31 例**：

| 维度 | 格 | 落点 |
|---|---|---|
| A 类级注解位置 | A1–A5 全 5 格 | 源码轨 |
| B 继承深度 / 父类种类 | B1–B5 全 5 格 | 源码轨 |
| C 字段位置与覆盖 | C1–C8 全 8 格 | 源码轨 |
| D 命名策略 | D1–D3 全 3 格 | 源码轨（D2 另在 jar 轨交叉一格） |
| F 注解命名空间 | F1–F3 全 3 格 | 源码轨（F3 混用在 jar 轨 E3-own 再交叉一次） |
| E1 实体与父类同 jar | 3 例 | jar 轨：派生实体 / 空壳子类（客户原文形态）/ ×D2 component-path |
| E3 实体在源码、父类在 jar | 2 例 | jar 轨：源码空壳 / 源码自带类级注解（含 javax–jakarta 混用） |
| E5 父类不可解析 | 1 例 | 源码轨：PSI 内联 `extends` 一个不存在的父类（`superClass` 天然为 null），含预览 warning 断言 |
| 客户原文形态 | 1 例 | 源码轨：原生 SQL 表名 + 列回填 |

**盲区 2 格**（未覆盖，理由）：

| 格 | 为什么不覆盖 |
|---|---|
| E2 实体在 jar、父类在**源码** | 现成制品里没有「父类只在源码」的 jar——demo 仓 `jpa-jar-model-lib` 的每个实体，父类都在同一个 jar 内。要造这种制品只能在测试里编译打包（已废：JBR 无 javac），或往 demo 仓再加一个模块（本轮不做）。**不伪造**：拆 jar 得到的读数不再代表真实制品形态。 |
| E4 实体在 jar、父类在**另一个 jar** | demo 仓只有一个 JPA 模型 jar（`jpa-jar-model-lib`），没有可供继承的第二个共享基类 jar；`shadow-entity-lib` 是另一功能域的制品，不含 JPA 父类。同上，不动态造 jar。 |

两条盲区的**风险敞口**：E2/E4 与已覆盖的 E1/E3 只差「父类所在容器」一个变量，而父类侧读取走的是同一段代码（`EntityClassMetaChain.chain` 的 `superClass` 遍历），源码 PSI 与二进制 PSI 两种形态已分别在 E3（源码实体 → jar 父类）与 E1（jar 实体 → jar 父类）实测通过，故判为低风险盲区，待有现成第二个 jar 时补格。

### 6.6 相对计划册的偏离

1. **夹具策略换轨（两条都废）**：原打算在测试里 `javac` 动态编译夹具再打 jar——实测 IDE 平台测试跑在 JBR 上，`ToolProvider.getSystemJavaCompiler()` 为 null（`IllegalStateException: 测试 JVM 应带 javac`），废；改「编译期夹具类 + 测试内挑 class 打 jar」——绕开了 javac，但仍要测试源集里常驻一份 `src/test/java/cn/song/matrix/**` 与替身注解 `src/test/java/fixture/meta/**`，本质仍是「为测试造制品」，按用户口径一并废掉并删除目录。最终只用 **demo 仓现成 jar + PSI 内联源码**，测试内零编译、零打包。
2. **E5 不再走 jar 轨**：改为源码轨 PSI 内联 `extends` 一个不存在的父类，比「造一个父类 jar 从不挂载」的孤儿 jar 更直接，也不需要任何制品。
3. **E2 / E4 转盲区登记**（见 6.5）。
4. **探针转正后删除**：取证用的 `JarParentInheritanceReproTest`（3 例：默认命名 / component-path / 空壳子类）读数已进 §一，用例并入 jar 轨 E1 三格后删除，不留重复覆盖。
5. **补一处「单一入口」落实**：原 `JpaEntityResolver.tableAnnotationValue` 自写了一遍链循环（表名的类内优先级 name→value、jakarta→relational→xbatis 与沿链先后混在同一个 for 里），与 §三.1「收敛成唯一入口」不符。本轮抽出 `EntityClassMetaChain.nearestValue` + `nearestOf`（唯一遍历实现），`tableAnnotationValue` 只留类内读取 `ownTableName`；副作用是反向 ② 从「两处各改一次」变成一处。
6. **多覆盖两处交叉**：E1×D2（jar 父类 + component-path ⇒ `qty_base_qty`，客户截图真库列名）与 E3×F3（源码 jakarta 实体 + jar javax 父类混用）顺带覆盖，未单列格号。


### 6.9 盲区与 CI 绿跳收口（2026-12-02 下午）

**E2 / E4 不再是盲区**（原 §6.5 / §6.7 的登记作废）：
- demo 仓 `4e7a9438` 新增 `jpa-jar-base-lib`（父类在**另一个 jar**）与 `jpa-jar-src-parent`（父类在**源码模块**），
  `jpa-jar-model-lib` 加两个实体 `WmsInventoryFromBase`（`WMS_INVENTORY_SHARED`）/ `WmsInventoryFromSrcBase`（`WMS_INVENTORY_SRCBASE`）
- 插件侧 `9a34f6768`（合流 `23e1df7d0`）补两格，`JpaInheritanceMatrixJarTest` **7 例 / 0 失败 / skipped 0**：
  - E4 判别性证据：`superClass.containingFile = …jpa-jar-base-lib-1.0.0.jar!/cn/song/jarlib/base/SharedWmsBase.class`（**含 `.jar!`**）
  - E2 判别性证据：`superClass.containingFile = …/matrix-demo-src-…/SourceWmsBase.java`（**不含 `.jar!`**，与 E3 相反）
  - E2 的源码根是**临时拷贝**（`HibernateNamingConfigProbe.moduleLayout` 向上找 `pom.xml` 会越界，`VfsRootAccess` 三轮实测拦下），
    字节来自 demo 仓、不编译不改写；判据（父类来自源码 PSI 而非 jar）不受影响

**CI 绿跳已解决**（原 §6.7 第二条作废）：`58fdf2416`（合流 `f00b1516e`）把夹具制品入仓
`src/test/resources/fixtures/`（`jpa-jar-model-lib` 12 050 B + `jpa-jar-base-lib` 3 792 B），
新增 `JpaJarFixture`（单一定位口径：`-D` 参数 → 测试资源 classpath → 仓内 resources → demo `target/` → `~/.m2`）
与 `JpaJarFixturePinTest`（类清单漂移守卫，两件制品各一条 + 缺类自证）。
主仓实跑：`JpaInheritanceMatrixJarTest` 7、`JpaJarFixturePinTest` 5、`EmbeddedValueObjectInJarTest` 9、
`JpaJarEmbeddedPreviewChainTest` 3 = **24 例 / 0 失败 / skipped 0**。

### 6.7 遗留

- E2 / E4 两格待有现成第二个 jar 时补；
- CI（`push-test.yml`）不 clone demo 仓 ⇒ jar 轨三格在 CI 上按仓内惯例「显式绿跳」（println 落盘、skipped 计 0），E1/E3 的覆盖结论以本地实跑为准（6.3 的读数即本地跑）；
- ~~真机 GUI 验收（客户工程挂载预览面板看表名与列）未做——本批只到解析侧与预览结果对象~~：**2026-12-02 已补做，两档均 PASS，见 §6.8**（合流后 `f78201d04` 的产物）；
- 分支未合流：`t-jar-extends` 基于 `21928d8cf`，落后 `master`（`d0019158e`）若干提交，合流时需按常规 rebase/merge。（已合流：`f78201d04`，2026-12-02）

### 6.8 真机 GUI 验收（2026-12-02，继承档 + Oracle 档，两档 PASS）

**动线**：沙盒 `build/MPSV-INHERIT`（`master` = `a0a89f17a`，插件与 demo 工程同机）→ 打开 demo 工程 `mybatis-plus-sql-visualizer-demo` → 语料 `jpa-jar-model-demo/src/main/java/cn/song/jarmodeldemo/service/WmsInventoryInheritedQueryService.java` 的 `findByBoxNo`（HQL 走 `wmsJarCommonDao.findByQueryMaxNum(hql, names, values, 0, 10)`）→ 光标落在方法上触发预览。

#### 6.8.1 继承档（方言自动推断 = MySQL）

面板头：**「方言: MySQL（项目配置文件的 JDBC URL）  表: WMS_INVENTORY」**（证据帧 `build/MPSV-INHERIT-shots/img05-preview.png.png`，12:31）。

产物原文（`build/MPSV-INHERIT-shots/preview-sql.txt`，同一帧的落盘件）：

```sql
SELECT
    inv.id,
    inv.box_no,
    inv.qty_base_qty
FROM WMS_INVENTORY inv
WHERE inv.box_no = ?
    AND inv.qty_base_qty > 0
ORDER BY inv.id
LIMIT 10
```

#### 6.8.2 Oracle 档（同一工程，`.idea/mp-sql-visualizer-project.xml` 强制 `dialect=Oracle`）

项目级设置实测落盘为 `useProjectSettings=true` / `dialectAuto=false` / `dialect=Oracle`；面板显示「方言: Oracle (手动指定)  表: WMS_INVENTORY」（用户现场记录，**无截图**——见下方「证据面」）。

产物原文（预览面板写盘件 `mybatis-plus-sql-visualizer-demo/.idea/sql-visualizer/preview/mpsql-preview-46364-1.sql`，12:45）：

```sql
SELECT
    *
FROM (
    SELECT
        inv.id, inv.box_no, inv.qty_base_qty
    FROM WMS_INVENTORY inv
    WHERE inv.box_no = ?
        AND inv.qty_base_qty > 0
    ORDER BY inv.id
)
WHERE ROWNUM <= 10
```

#### 6.8.3 判别点（三件事各钉在哪一列/哪一段）

| 判别点 | 真机产物 | 修前/降级形态 | 钉住它的用例 |
|---|---|---|---|
| **表名**（类级 `@Table` 沿继承链读） | `FROM WMS_INVENTORY inv`（父类 `@Table(name = "WMS_INVENTORY")`） | `wms_inventory`（默认命名策略把类名转小写下划线，观感＝「`extends` 没识别」） | jar 轨 E1 空壳子类（`table=WMS_INVENTORY`）、源码轨 A2/A3/B1/B4/B5/F1–F3 |
| **列**（父类 `@Embedded` 展平 + component-path 命名） | `inv.qty_base_qty`（`qty.baseQty` → `base_qty` → 段前缀 `qty_`） | 只出 `qty` 段本身、或丢段前缀成 `base_qty` | jar 轨 E1×D2（`baseQty→qty_base_qty`）、`JpaJarEmbeddedPreviewChainTest` |
| **分页实参**（`findByQueryMaxNum(…, 0, 10)` 的 `start`/`max`） | MySQL 档 `LIMIT 10`；Oracle 档外层 `WHERE ROWNUM <= 10` | 分页段整段消失（`CustomDaoHqlLocator` 只取首参 HQL） | `CustomDaoPageArgsTest`、`OracleLimitShapeTest` 链路档 |

#### 6.8.4 为什么 Oracle 档值得单独记一笔

**Oracle 档是同一份语料换方言，一次验证三件事：继承表名、父类 `@Embedded` 展平、分页实参。** 换方言只改「形态渲染」这一层（`Dialect.appendOrWrapLimit`），解析侧（表名/列）与分页实参（`0, 10`）完全同源——所以 Oracle 档的表名仍是 `WMS_INVENTORY`、列仍是 `qty_base_qty`、内层界仍是 `10`，这三项任何一项错都会立刻在包装体里露出来；反过来，若只跑继承档（MySQL 尾段），「包装形态下解析结果是否还完整」这一格永远是空的。

#### 6.8.5 证据面（如实登记缺口）

| 档 | 面板帧 | 产物原文 |
|---|---|---|
| 继承档 | ✅ `build/MPSV-INHERIT-shots/img05-preview.png.png`（含面板头与整段 SQL） | ✅ `build/MPSV-INHERIT-shots/preview-sql.txt` |
| Oracle 档 | ✅ `build/MPSV-INHERIT-shots/img06-oracle-preview.png`（用户 2026-12-02 12:44 提供的面板帧，含面板头「方言: Oracle（手动指定）」与整段 SQL） | ✅ 预览面板写盘件 `…demo/.idea/sql-visualizer/preview/mpsql-preview-46364-1.sql` |

⇒ 两档的**面板帧**与**产物原文**都已齐（继承档本地截帧 + Oracle 档用户提供帧 + 面板写盘件）；唯一仍缺的是 Oracle 档那条**信息级横幅**的可读文本——帧里未包含，状态记「未确认」，不冒充已确认。

### 6.10 矩阵补格与预览链收口（2026-12-02 下午，用户追问驱动）

用户拿客户原文追问两件事：①「有新增字段就拷贝到子类上加」这种**父子同名字段**形态有没有用例；②「子类在源码、父类在 jar」「实体在源码、`@Embedded` 值对象在 jar」这两形态**预览是否真的正常**。核完发现都只有一半：①jar 轨缺同名字段格；②两形态只有 `JpaEntityResolver().resolve` 级读数，`previewCustomDaoHql`/`previewHql` 调用次数为 0——**「解析对」不等于「预览对」**。

#### 6.10.1 补的四组格位

| 组 | 形态 | 用例 | 档 |
|---|---|---|---|
| **E6** | jar 态子类重声明父类同名字段（客户「拷贝出来加字段」） | `JpaInheritanceMatrixJarTest.testE6_jar态子类重声明父类同名字段` | 解析（`JpaEntityResolver`） |
| **P1** | 源码子类 + jar 父类 | `JpaJarEmbeddedPreviewChainTest`（`SrcChild` 自带 `@Table` / `SrcChildShell` 只有 `@Entity`） | 端到端 `previewCustomDaoHql` |
| **P2** | 源码实体 + jar `@Embedded` 值对象 | `JpaJarEmbeddedPreviewChainTest` | 端到端 `previewCustomDaoHql` |
| **H1/H2** | 同上两形态 | `JpaJarInheritancePreviewHqlTest`（3 例：`SrcChild` / `SrcChildShell` / `SrcVoEntity`） | 端到端 `previewHql`（`em.createQuery` 轨） |

#### 6.10.2 读数

| 类 | tests | skipped | failures | errors |
|---|---|---|---|---|
| `JpaInheritanceMatrixJarTest` | 8 | **0** | 0 | 0 |
| `JpaInheritanceMatrixTest` | 26 | **0** | 0 | 0 |
| `JpaJarEmbeddedPreviewChainTest` | 5 | **0** | 0 | 0 |
| `JpaJarInheritancePreviewHqlTest` | 3 | **0** | 0 | 0 |
| `JpaJarFixturePinTest` | 5 | **0** | 0 | 0 |

合流后在主仓复跑：`BUILD SUCCESSFUL`，合计 **47 例 / 0 失败 / 0 错误 / skipped 0**。

#### 6.10.3 预览 SQL（产物级证据，非解析级）

```sql
-- P1-own（源码子类自带 @Table）
SELECT c.id, c.box_no, c.base_qty, c.own_col from SRC_CHILD_T c where c.box_no = ? and c.base_qty > 0
-- P1-shell / H1-②（空壳子类，表名只能沿链读 jar 父类）
SELECT c.id, c.box_no, c.base_qty from WMS_INVENTORY c where c.box_no = ?
-- P2 / H2（@Embedded 值对象在 jar + component-path）
SELECT e.id, e.qty_base_qty from SRC_VO_T e where e.qty_base_qty > 0
-- E6（父子同名字段，子类声明胜）
columns=[id→id(PK), boxNo→box_no_v2, baseQty→base_qty, extraFlag→extra_flag]   table=WMS_INVENTORY_DUP
```

#### 6.10.4 反向验证（四条，各恰红 1 例后还原复绿）

| # | 注入 | 恰红格 | 退化形态 |
|---|---|---|---|
| ① | `EntityFieldCollector` 去重改父类优先 | E6 | `box_no` 抢占，`box_no_v2` 消失 |
| ② | `EntityClassMetaChain.chain` 只读本类 | P1-shell | 表名退化成 `src_child_shell` / `src_child` |
| ③ | 宿主 `application.yml` 删 component-path | P2 | 列退化成 `base_qty`（丢段前缀） |
| ④ | 同上（H 轨） | H2 | `e.base_qty` |

#### 6.10.5 `previewHql` 链的已知边界（本轮实测登记，不是猜测）

- **认**：字面量、`+` 拼接（含多目链）、局部变量 initializer、`private static final String` 常量、源码可见 helper（含带参 helper，静态不可求值片段以占位符入 SQL 且 `isLiteralHql=false`）、`sb.toString()`、`createQuery(hql, Xxx.class)` 第二参结果类型。
- **不认**：`createQuery(String.format(...))` 等非源码可见方法产地 → `locate=false`，`previewHql` 返回 null（gutter 无预览）。
- **最易误解**：首参是**方法形参**（`void q(EntityManager em, String hql)`）→ 仅凭类型是 `String` 放行，HQL 退化成变量名 `hql`，`tableName` 空、SQL 原样透传。
- 登记位置：`docs/架构设计/JPA-Hibernate官方API覆盖矩阵.md` §2.1 `createQuery` 行备注。

#### 6.10.6 这一轮得到的教训

**「解析层绿」不能拿去回答「预览正常吗」。** ②③④ 三条反向注入都只让解析结果退化，若只有解析级用例，用户问「预览对不对」时我们只能答「解析是对的」——那是答非所问。E3 与 `EmbeddedValueObjectInJarTest` 就是这么躺了一整轮：它们一直绿，却不构成「预览正常」的证据。
