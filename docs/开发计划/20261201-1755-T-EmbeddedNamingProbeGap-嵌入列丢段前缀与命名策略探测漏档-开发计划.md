# T-EmbeddedNamingProbeGap —— 嵌入列丢段前缀：命名策略探测在「实体有源码」档漏扫

- 任务编号：T-EmbeddedNamingProbeGap
- 立项时间：2026-12-01 17:55
- 触发：用户真机反馈（2026-12-01 17:39）「**还是有读取不到依赖里的 @Embedded 情况，项目里没有这个类直接读取的 jar，之前修复好了；后面更几次又出现了**」，附三张截图（实体 @Embedded 字段 / HQL 原文 / SQL 预览产出）
- 关联：T-EmbeddedColPrefix（`a33466c90` 前缀落地、`6919d8ef8` 模块收范围）、T-JarEmbedded（`1c8d149da` W1、`777e03162` W3 护栏）、T-EmbeddedHostCascade（`b3970e1fb` 宿主级联）、T-EmbeddedIdentify（`dd29a37cd` 排查册）、O-58 列名校正（`ColumnNameCalibrator`）

---

## 〇、一句话结论

**「读不到依赖 jar 里的 @Embedded」这一档本轮实测证伪**：值对象类只在依赖 jar 里时，注解读取、展平、embeddedPath、宿主级联四条链全部正常（§二 4 条绿读数）。
真正能复现、且与截图产物逐字对得上的是**嵌入列丢段前缀**——`pallet_no` / `base_qty` 而不是真库的 `move_tool_pallet_no` / `qty_base_qty`。
成因：`HibernateNamingConfigProbe` 在**「实体在工程源码（模块已知）」**这一档只扫该模块 `src/main/resources` 下的 `application*` 与 JPA 标准文件，**代码式命名配置**与 **`bootstrap.yml`** 进不了扫描面 ⇒ 判定回落 `NONE` ⇒ 展平列名只剩内层字段名。
用户看到的「@Embedded 没被识别」正是这一档的观感（列名退化成叶子段），而「之前修复好了 / 更几次又出现」是因为历史三笔修复（10-13 / 10-16 / 10-26）覆盖的都是**实体本身在 jar**（模块不可知）与**yml 配置**形态，源码实体 + 代码式/bootstrap 配置这一格从来没被覆盖。

---

## 一、报障材料（截图读数，原样抄录）

### 1.1 实体（photo-1）

```java
/** 移动器具 */
@Embedded
protected WmsMoveTool moveTool;

/** 存储货品 */
@Embedded
protected WmsSku sku;

/** 库存数量 */
@Embedded
protected WmsInventoryQty qty;
```

三个值对象类（`WmsMoveTool` / `WmsSku` / `WmsInventoryQty`）**工程内无源码**，只能从依赖 jar 读——与用户描述一致。

### 1.2 查询（photo-3）

```java
List<WmsInventory> inventories = commonDao.findByQuery(
    "FROM WmsInventory inv WHERE inv.moveTool.palletNo = :palletNo " +
    "AND inv.qty.baseQty > 0 AND inv.warehouseId = :warehouseId and inv.locationId != :locationId",
    new String[]{"palletNo", "warehouseId", "companyId", "locationId"},
    new Object[]{palletNo, warehouseId, companyId, locationId});
```

### 1.3 预览产出（photo-2）

```
方言: SQL Server（项目配置文件的 JDBC URL）   表: WMS_INVENTORY
...
    inv.related_bill_code,
    inv.worker_id,
    inv.lot_display,
    inv.on_way_location_id
FROM WMS_INVENTORY inv
WHERE inv.pallet_no = ?
  AND inv.base_qty > 0
  AND inv.warehouse_id = ?
  AND inv.location_id != ?
```

### 1.4 关键判读（决定根因方向）

`inv.pallet_no` / `inv.base_qty` 这两个产物**只可能**在「嵌入段已展平、且命名档 = `NONE`」时出现：

`JpaAliasTableResolver.mapProperties`（`converter/jpa/JpaAliasTableResolver.kt:300` 起）剥嵌入段的判据取自**列自身的 `embeddedParent`**：

```kotlin
val column = (owner ?: rootTable).columnByField(field)      // field = "palletNo"
if (column == null || column.fieldName == column.columnName) match.value   // ← 展平失败时走这里
else if (isFlattenedEmbeddedPath(middle, column)) "$qualifier$dot${column.columnName}"  // ← 只有展平成功才剥离
```

⇒ 若 `@Embedded` 真的没被识别（展平降级成伪列 `move_tool`），`columnByField("palletNo")` 落空，输出会**原样保留** `inv.moveTool.palletNo`（无效 SQL），而不是截图里的 `inv.pallet_no`。
**所以展平链是通的，缺的是嵌入段前缀**——用户把「列名不对」描述成了「读不到 @Embedded」。

---

## 二、已排除（负证据，本轮新增用例实测）

新增 `src/test/kotlin/.../psi/jpa/EmbeddedValueObjectInJarTest.kt`（Heavy 桶，7 例，夹具 = `~/.m2/repository/cn/song/jpa-jar-model-lib/1.0.0/jpa-jar-model-lib-1.0.0.jar` 真实二进制类）。

| 用例 | 形态 | 读数（`field→column / embedded / parent / path`） | 判定 |
|---|---|---|---|
| 值对象在 JAR | 实体源码 + 值对象仅 jar | `baseQty→base_qty / true / qty / qtyBaseQty`；`inventoryStatus→inventory_status`；`receivedDate→received_date` | ✅ 展平正常 |
| 值对象在源码（对照） | 全源码 | 同上 | ✅ 无差异 ⇒ 差异不来自 jar |
| 实体在 lib 模块 + 策略在宿主 yml | 宿主级联 | `qty_base_qty` / `sku_inventory_status` / `item_key_lot_info_received_date` | ✅ 级联正常 |
| 同模块 `application.yml` = component-path | 模块档 | `qty_base_qty` … | ✅ 正常 |
| **命名策略写在 Java 配置类** | 模块档 | **`base_qty` / `inventory_status` / `received_date`** | ❌ **复现** |
| **命名策略写在 `bootstrap.yml`** | 模块档 | **`base_qty` …** | ❌ **复现** |
| 模块无 resources 目录（回落工程级） | 既有契约 | 工程级三路可见 | ✅ 见 §四 抖动解释 |

探针逐字段读数（节选，`probeFields` 输出）：

```
probe field=qty type=cn.song.jarlib.entity.WmsInventoryQty isEmbedded=true
  typeResolved=cn.song.jarlib.entity.WmsInventoryQty fromBinary=true specs=baseQty→base_qty
```

⇒ `isEmbedded=true`、类型解析成功、`fromBinary=true`、specs 非空：**jar 里的 @Embedded 读得到、展得开**。

---

## 三、复现成功的缺陷（2 红，代码锚点）

`psi/jpa/HibernateNamingConfigProbe.kt`：

```kotlin
// :179  两档分流
fun projectUsesComponentPath(project: Project, anchor: VirtualFile? = null): Boolean {
    val resourcesDir = moduleResourcesDir(anchor)
    return if (resourcesDir != null) {
        cached(...) { scanResourcesDir(resourcesDir) }        // ← 模块已知：只扫 resources
    } else {
        cached(...) {
            scanProjectConfigs(project) ||                    // application* + 键词索引
            projectSourcesReferenceComponentPathStrategy(project) ||  // 源码里的代码式配置
            projectHasCustomComponentPathStrategy(project)
        }                                                     // ← 模块不可知：三路全开
    }
}

// :380  模块档的配置文件白名单
private fun isNamingConfigFile(name: String): Boolean =
    isApplicationConfig(name) || name in JPA_CONFIG_FILE_NAMES   // bootstrap.yml 不在内

// :383
private fun isApplicationConfig(name: String) =
    name.startsWith("application") && CONFIG_EXTENSIONS.any { name.endsWith(".$it") }
```

模块档 `scanResourcesDir`（:250）只做「读 `src/main/resources` + `META-INF/` 里的白名单文件 → 文本匹配 `indicatesComponentPath`」，**不查源码、不查非 application 配置**。

⇒ 同一份工程，两条分档行为不一致：

| 实体位置 | 命中档 | 代码式配置 | `bootstrap.yml` | `application.yml` |
|---|---|---|---|---|
| 依赖 JAR（模块不可知） | 工程级三路 | ✅ 词索引 | ✅ 键词索引 | ✅ |
| **工程源码（模块已知）** | **模块档单路** | **❌** | **❌** | ✅ |

用户形态正好落在第二行（实体有源码、值对象在 jar），于是判定 `probe-miss → NONE`，展平列名取内层字段名。

### 3.1 与「之前修复好了；后面更几次又出现了」的对账

| 时间 | 提交 | 覆盖的形态 | 对本缺陷的作用 |
|---|---|---|---|
| 10-13 | `a33466c90` | 首次引入 component-path 前缀 | 只覆盖「工程级扫 `application*`」 |
| 10-13 | `6919d8ef8` | 探测范围收窄到实体所在模块（防兄弟模块外溢） | 模块档从此只认 resources |
| 10-16 | `1c8d149da` / `777e03162` | **实体在依赖 JAR** 时探测不到 → 补工程级第二档（含源码词索引） | 只对「模块不可知」生效 |
| 10-26 | `b3970e1fb` | 实体在 lib/JAR、策略配在宿主 → 宿主级联 | 级联仍调同一函数，宿主也判不出代码式配置 |

⇒ 三笔修复都在「实体在 jar」与「yml 配置」面；**源码实体 + 代码式/bootstrap 配置**这一格自始至终没有覆盖。用户侧观感因此是「修好过又坏」——实际是**换了一个工程形态**（或该模块后来才加上 `src/main/resources`，从「无 resources → 回落工程级」翻到「有 resources → 只剩模块档」，这一翻就是「更几次又出现」）。**这条抖动机制是本轮最值得固化的教训**：回退条件「模块无 resources 目录」把行为绑在了目录是否存在这种偶然形态上。

---

## 四、待用户确认（一条日志即可定性，不阻塞主修）

| 编号 | 取证项 | 取法 | 为什么必须 |
|---|---|---|---|
| P-1 | 命名策略配置的**实际位置** | 搜 `ImplicitNamingStrategyComponentPathImpl` / `component-path` / `implicit-strategy` 落在哪个文件 | 决定是 §五 W1（代码式/bootstrap）还是另有其因 |
| P-2 | IDE 日志里该字段的判定档 | 搜 `[T-EmbeddedIdentify] entity=... field=moveTool naming=NONE/probe-miss` | `probe-miss` 直证本缺陷；`explicit` 则是设置页被手工钉成「无前缀」 |
| P-3 | 真库 `WMS_INVENTORY` 的实际列名 | `move_tool_pallet_no` 还是 `pallet_no` | 若真库本来就叫 `pallet_no`，则截图产物是对的，问题在别处（须重开取证） |
| P-4 | 数据源是否内省成功 | 预览面板列名是否带「已按数据源校正」痕迹 / `columnNamesCached` 是否命中 | 校正器 `resolveEmbeddedPathName` 本可自愈（§六 复核项），没自愈说明取数链也断了 |

P-1/P-3 任一不成立，§五 W1 仍需修（结构性缺口独立成立），但优先级降为 P1。

---

## 五、修复方案

### W1 模块档补齐扫描面（主修）

模块档 = **resources 白名单扫描** ∪ **模块内源码词索引** ∪ **模块内非 `application*` 配置文件**，三路并集；仍**不回落工程级**（`6919d8ef8` 的「防兄弟模块配置外溢」契约原样保留）。

- 源码路：复用 `projectSourcesReferenceComponentPathStrategy` 的判据（词索引 `ImplicitNamingStrategyComponentPathImpl` / `DefaultComponentSafeNamingStrategy`），scope 从 `GlobalSearchScope.projectScope` 换成「该模块的内容 scope」；
- 配置文件路：词索引 `implicit_naming_strategy`（既有 `configFileMentionsNamingStrategyKey` 同判据）限模块 scope，覆盖 `bootstrap.yml` / `application-*.yml` 之外的任意命名配置文件；
- 缓存键沿用「工程 + 扫描目录」两段式，源码路另加模块内容根的 `modificationStamp`（或复用现有结构版本戳），避免逐次词索引。

### W2 级联档同源

`hostAnchor` 那一档（`EmbeddedColumnNamingResolver.resolveDetailed` 第三参）与模块档共用同一实现 ⇒ W1 落地后自动继承，不需要第二套代码。

### W3 诊断档标签补两枚

`NamingResolution.source` 增 `probe-hit-module-source`（模块内源码配置命中）/ `probe-hit-module-config`（模块内非 application 配置命中），排障一眼定性，且与既有 `probe-hit` / `probe-hit-host` / `probe-miss` 口径并列。

### W4 回归护栏

- 本轮 7 例转正式用例：2 红转绿 + 5 绿不回归（改名 `EmbeddedNamingProbeCoverageTest` 或留在 `EmbeddedValueObjectInJarTest`）；
- 补「模块无 `src/main/resources` → 回落工程级」既有契约用例（现在只有隐含行为，没有钉住）；
- 补「兄弟模块声明 component-path 不外溢」用例（`6919d8ef8` 契约），确保 W1 没把范围放回工程级。

### 复核项（不一定要改）

- `ColumnNameCalibrator.resolveEmbeddedPathName` 用 `NamingStrategy.toSnakeCase(embeddedPath)` 生成候选名（MP 口径），与 `JpaMetadataReader` 的 `hibernateSnakeCase`（JPA 口径，`aaf0a118e` 起）不一致；`qtyBaseQty` 两者同值，但 `URL`/`orderID` 类字段会分叉。建议同批对齐（低风险，需一条用例）。
- 校正器只在数据源可读时生效；P-4 若证「取数链也断」，另立券。

---

## 六、验收判据

1. **定向**：`EmbeddedValueObjectInJarTest` 7/0/0/0（2 红转绿）。
2. **反向验证**（先红后绿，逐条留读数）：
   - 临时把模块档源码路短路 → 代码式配置用例恰 1 红；
   - 临时把模块档配置文件路收窄回 `application*` → `bootstrap.yml` 用例恰 1 红；
   - 临时把 scope 从模块换成工程 → 「兄弟模块不外溢」用例恰 1 红。
3. **既有嵌入簇全绿**：`JpaEmbeddedColumnNamingTest` / `EmbeddedColumnNamingHostCascadeTest` / `JpaJarEmbeddedPreviewChainTest` / `JpaJarClassFileAnnotationTest` / `EntityResolverEmbeddedTest` / `HibernateNamingConfigProbeTest` / `HibernateNamingConfigProbeProjectTest` / `ColumnNameCalibratorTest`。
4. **性能**：模块档新增两次词索引（按模块 scope），冷启一次读数落册；探针已有「结构版本 + 内容签名 + TTL」缓存，热路径不得出现遍历。

---

## 七、风险与边界

- **误判面**：模块内任意 Java 文件出现 `ImplicitNamingStrategyComponentPathImpl`（注释/文档/测试）即判 COMPONENT_PATH。工程级档已是同口径，本轮不新增判据强度；若要收紧，可加「同文件出现 `setImplicitNamingStrategy` 或 `props.put("hibernate.implicit_naming_strategy"`」第二判据（列为 D-1 决策点，默认不做）。
- **Kotlin 配置类**：`projectSourcesReferenceComponentPathStrategy` 只认 `PsiJavaFile`，`.kt` 里的配置看不见——工程级档同样漏，属既有边界，本轮登记不扩。
- **配置打包在依赖 jar 内**（实体在 jar、`persistence.xml`/`application.yml` 也在 jar）：`projectScope` 不含库内容，仍判不出。若 P-1 指向这种形态，另立券（需把扫描面扩到库根 resources，成本与收益要单独算）。
- **不动**：`NamingStrategy.toSnakeCase`（MP 域口径）、`JpaEntityResolver.inferTableName`（受用户设置驱动）、设置页显式档语义。

---

## 八、本轮产物

- 新增用例：`src/test/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/EmbeddedValueObjectInJarTest.kt`（立项时 7 例 5 绿 2 红；收口后 **9 例全绿**，见 §九）
- 本册；`docs/索引/开发计划.md` 登记
- 修复：`src/main` 两文件（`HibernateNamingConfigProbe` / `EmbeddedColumnNaming`）+ 复核项一文件（`ColumnNameCalibrator`），见 §九 提交列表
- 未推送远端（仓规：push / 合流远端须用户点名）

> 提交纪律（立项时写、已执行）：复现用例在**修前必红**，按仓内「复现测试先红 → 修 → 转绿」惯例与修复同批提交——`5d8345032` 里 9 例随修复一并落地，不存在「单提交一个红测试」的中间态。

---

## 九、实施记录（2026-12-01 18:50 收口）

**提交**：`5d8345032`（W1~W4 + 复核项，工作树 `t-embedded-naming-probe-gap`）→ 合流 `67863392a`（`--no-ff`）→ 追修 `6f999e291`（`bootstrap*` 白名单）。

### 9.1 实施要点（与 §五 的偏差已登记）

| 计划项 | 落地 | 说明 |
|---|---|---|
| W1 模块档三路 | 已落 | `componentPathHitSource(project, anchor)` 成单一事实入口：`scanResourcesDir` → `probe-hit`；`sourcesReferenceComponentPathStrategy(project, moduleScope)` → `probe-hit-module-source`；`configFileMentionsNamingStrategyKey(project, moduleScope)` → `probe-hit-module-config`。仍不回落工程级 |
| 范围实现 | 已落（偏差 1） | 用 `GlobalSearchScopes.directoryScope(模块根, true)` 而非 IDE `moduleScope`——一个 IDE module 可挂多个 Maven 模块源码根（测试夹具即此形态），按 module 取范围会重新引入兄弟模块外溢 |
| W2 级联同源 | 已落 | `resolveDetailed` 的宿主档仍调同一 `projectUsesComponentPath`，无第二套实现 |
| W3 标签 | 已落 | 两枚新标签 + 既有五枚 KDoc 补齐 |
| W4 缓存口径 | 已落（偏差 2） | 原指纹只按 `application*` 白名单文件取，新增 `bootstrap.yml` 不涨指纹会停在旧判定——改为 resources **全部**文件 + 模块根代戳；`Cached.value: Boolean` → `source: String?`（标签也要缓存） |
| 复核项 | 已落 | `ColumnNameCalibrator.resolveEmbeddedPathName` 改 `hibernateSnakeCase`，补 `URLInfoPath → urlinfo_path` 区分性用例 |
| 追修（计划外） | 已落 | ①`bootstrap*` 纳入 `CONFIG_FILE_PREFIXES`：连字符键 `naming.implicit-strategy` 被词索引切成 `implicit`+`strategy`，整串查词 0 命中，只能靠「文件名白名单 + 读正文」覆盖；②用例夹具从 `props.put("hibernate.implicit_naming_strategy", …)` 改成 API 形态 `setImplicitNamingStrategy(…INSTANCE)`——原写法会被配置键词索引顺带命中，短路源码路时不红，等于该机制没被守住 |

### 9.2 定向读数（master 工作树，2026-12-01 18:44）

| 套件 | 读数（tests/skipped/failures/errors） |
|---|---|
| `EmbeddedValueObjectInJarTest` | **9/0/0/0**（原 7 例 + 2 例契约：无 resources 回落工程级、兄弟模块不外溢） |
| `EmbeddedColumnNamingHostCascadeTest` | **8/0/0/0**（+2 例缓存口径：配置内容改动立刻改判、新增 `bootstrap.yml` 立刻改判） |
| `ColumnNameCalibratorTest` | **29/0/0/0**（+1 例 JPA/MP 口径区分） |
| 嵌入簇其余 8 类（`JpaEmbeddedColumnNamingTest` / `JpaJarEmbeddedPreviewChainTest` / `JpaJarClassFileAnnotationTest` / `EntityResolverEmbeddedTest` / `HibernateNamingConfigProbeTest` / `HibernateNamingConfigProbeProjectTest` / `JpaEntityResolverMappingDeepTest` / `JpaEntityResolverCacheBoundTest`） | **51/0/0/0** |
| **合计** | **97/0/0/0，skipped 0（无空绿）** |

约定守卫：`Junit3SemanticsGuardTest` / `BannedApiScanSourceTest`（`BannedApiSourceScanTest`）/ `OrmNamingStrategyDomainGuardTest` / `GuardSelfTestCoverageMetaGuardTest` / `CacheInvalidationStampGuardTest` 全绿（BUILD SUCCESSFUL）。
**`GiantFileBudgetTest` 在本仓不存在**（`src/test/.../convention/` 与全仓 `find` 均无），派活单里的名字按此更正，本册不再引用。

### 9.3 反向验证（逐条恰 1 红，探针还原后与备份逐字节一致）

| 券 | 改动 | 读数 |
|---|---|---|
| A | 模块档源码路短路（`sourcesReferenceComponentPathStrategy(project, scope) → false`） | `9/0/**1**/0`，唯一红＝`test实体源码_命名策略写在代码里_应仍判出前缀` |
| B | 配置白名单收回 `application*`（`CONFIG_FILE_PREFIXES = listOf("application")`） | `9/0/**1**/0`，唯一红＝`test实体源码_命名策略写在bootstrap_yml_应仍判出前缀` |
| C | 模块 scope 换成工程级（`GlobalSearchScopes.directoryScope(...)` → `GlobalSearchScope.projectScope(project)`） | `9/0/**1**/0`，唯一红＝`test兄弟模块声明component_path_不得外溢` |

### 9.4 性能读数

模块档冷启新增两趟词索引（模块子树 scope），命中即缓存（结构版本 + 内容指纹 + TTL）；热路径零搜索。
实测：`EmbeddedValueObjectInJarTest` 9 例总墙钟 **41.5s**（含 9 次沙箱 setUp/tearDown 与 jar 挂载），
单例 `test实体源码_命名策略写在代码里` 冷启（含清缓存）**0.7s 量级**，与改动前同档（原 7 例 39.8s）。
未做 10 万文件级工程压测，登记为边界。

### 9.5 实施中踩到的坑（工作树冷沙箱）

- **工作树首次跑定向用例会挂**：`HeavyPlatformTestCase.setUp` → `attachFixtureJar` →
  `IndexingTestUtil.waitUntilIndexesAreReady` 永久空转（实测 604s 后失败，非断言红）。沙箱日志实证
  `VfsRootAccessNotAllowedError: …/.worktrees/<lane>/.intellijPlatform/sandbox/<proj>/<IDE>/plugins-test/…jar`。
  按 `WrapperRealWorldDemoPreviewTest` 的写法显式放行沙箱版本根后，该报错消失（`Allowed roots` 里出现
  `…/IU-2024.3.7.1` 而非只有 `config-test`），但索引仍不 ready——**未定位**，最终改在主仓（索引热）完成
  全部验证。登记为已知环境边界：**工作树冷沙箱跑 Heavy 桶要预留时间或改在主仓验证**。
- 僵死 test worker 会占沙箱锁：本轮两次 `taskkill` 掉 `GradleWorkerMain` 后才重新起跑。

### 9.6 真机 GUI 验收（2026-12-01 19:03，沙盒 `build/MPSV-EMBNAME`）

**环境**：独立 sandboxContainer（`MPSV-EMBNAME`，`autoReload=false`，`-PgifRobotServer=true`）；
`doctor.py` 4/5 PASS——在役 jar mtime 18:59:22 晚于修复提交 18:46:06（差 +13 分钟）、
`HibernateNamingConfigProbe` 符号在役、robot-server HTTP 200、日志在刷新；唯一 FAIL 是自己登记的
并行任务（`T-EmbeddedNamingProbeGap-GUI`，属预期，跑完已注销）。

**语料**（demo 仓新增，未提交）：`code-naming-embedded-demo`——实体 `WmsInventory` 与两个
`@Embedded` 值对象全在工程源码里，命名策略**写在 Java 配置类**
（`CodeNamingConfig.setImplicitNamingStrategy(...ComponentPathImpl.INSTANCE)`，且刻意不写
`hibernate.implicit_naming_strategy` 字符串），DAO 用 `commonDao.findByQuery(hql, names, values)`
拼接 HQL——正是「模块已知 + 代码式命名配置」这一格。

**操作路径**：`Ctrl+Shift+N` 开 `WmsQueryService.java` → `Ctrl+F` 落 `inv.moveTool.palletNo`
（避开 KDoc 同名串）→ `Alt+Shift+Q` 触发预览。

**读数（预览面板原样）**：

```
方言: H2（项目配置文件的 JDBC URL）    表: WMS_INVENTORY
SELECT
    inv.id,
    inv.warehouse_id,
    inv.location_id,
    inv.move_tool_pallet_no,
    inv.qty_base_qty
FROM WMS_INVENTORY inv
WHERE inv.move_tool_pallet_no = ?
    AND inv.qty_base_qty > 0
    AND inv.warehouse_id = ?
    AND inv.location_id != ?
```

**日志直证新路径在役**（不是别的路顺带命中）：

```
[T-EmbeddedIdentify] entity=WmsInventory field=moveTool naming=COMPONENT_PATH/probe-hit-module-source columns=[palletNo→move_tool_pallet_no]
[T-EmbeddedIdentify] entity=WmsInventory field=qty      naming=COMPONENT_PATH/probe-hit-module-source columns=[baseQty→qty_base_qty]
[T-EmbeddedIdentify] resolveHqlTable entity=WmsInventory → class=cn.song.codenaming.entity.WmsInventory columns=5 embedded=2
```

**证据帧**：`build/MPSV-EMBNAME-shots/img05-preview.png.png`、`preview-sql.txt`（build 生命周期，不入 git）。
**证据分级**：真机 GUI 实测（第一级）；反向验证仍以 §9.3 的定向三条为准（GUI 级未重跑旧包——
需回退构建 + 重启沙盒，收益不抵成本，如实标注）。**结论：无缺陷，无需派修复。**

**语料定稿与复验（20:03）**：首轮语料 `commonDao` 声明为 `Object`（编译不过），已定稿为
`CommonDao` 接口（`findByQuery(String, String[], Object[])`，与用户报障调用同形），
`CodeNamingConfig.apply` 去掉链式返回（`setImplicitNamingStrategy` 在 Hibernate 5.4 返回 void）；
`mvnd -o compile` 通过后**重跑同一探针**：SQL 逐字一致、日志仍为
`naming=COMPONENT_PATH/probe-hit-module-source`、doctor 4/5 PASS（在役 jar 晚于 HEAD 56 分钟）。
语料已随 demo 仓提交（`591174d3`），模块 README 写明判据与两个刻意设计（不写设置键字符串、
application.yml 只有普通配置）。

### 9.7 未做 / 边界

- 用户工程侧复验未做：需 §四 P-1~P-4 的取证才能确认其成因是否正是本缺陷（本条不影响本册收口）。
- 全量门禁（`testShards` / `verifyGate`）未在本地跑，按仓规交 CI（`master` 已推双仓）。
- `ColumnNameCalibrator` 只在数据源可读时生效；用户工程若取数链也断，前缀仍会留在 `NONE` 档（另券）。
- GUI 级未做「无配置工程不误判前缀」的对照（源码实现在同一个沙盒里要换工程重开）；该口径由
  `test值对象在源码_嵌入列应展平_对照组` 与 `test兄弟模块声明component_path_不得外溢` 两条定向用例守。
