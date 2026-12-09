# T-HqlPassthroughPreview（HQL 经泛型 helper 透传）——真机验收手册

- **验收对象**：本任务的两个新 gutter provider——券1 `HqlDefinitionSiteGutterLineMarkerProvider`（HQL 定义处）、
  券2 `HqlForwardedCallSiteGutterLineMarkerProvider`（HQL 透传的调用行）。
- **规格与边界**：[`../开发计划/20261209-1715-T-HqlPassthroughPreview-HQL经helper透传零图标-开发计划.md`](../开发计划/20261209-1715-T-HqlPassthroughPreview-HQL经helper透传零图标-开发计划.md)
  （§四方案、§六负例表、§九验收口径）。
- **夹具**：demo 仓 `mybatis-plus-sql-visualizer-demo` 提交 **`e5d8c8c4`**（脱敏复现用例 + 正向对照）。
  **本册所有行号都按该提交核对**；若 demo 已前进，先用 `git -C <demo 仓> rev-parse HEAD` 记下实际提交再对行。
- **与既有手册的关系**：本册只验「HQL 跨方法边界」这两枚图标；入口矩阵口径见
  [`../架构设计/预览触发面清单-说明文档.md`](../架构设计/预览触发面清单-说明文档.md) 第 19/20 行，
  公共前置（索引、数据源、执行链）不在此重复。

---

## 一、适用范围

**本次改动只有两个 gutter provider，都是「补盲」**：不加新面板、不加新设置页控件、不改渲染管道、不动
`CustomDaoHqlLocator` 的现有判据（只复用它的 internal 提取出口 `extractHqlTextForPreview`）。

| 券 | provider | 锚点 | 用户看到什么 |
|---|---|---|---|
| 券1 | `HqlDefinitionSiteGutterLineMarkerProvider`（快趟） | `PsiMethod` 方法名 identifier | HQL **定义处**（HQL 在本方法内拼好、交给 helper 去执行）多一枚预览图标 |
| 券2 | `HqlForwardedCallSiteGutterLineMarkerProvider`（**只走慢趟** `collectSlowLineMarkers`） | 方法调用的方法名 identifier | HQL 经泛型 helper 透传时，**调用行**多一枚预览图标 |

**明确不适用（不是缺陷）**：

- DAO 调用行（`commonDao.findByQuery(hql, …)`，首参是 helper 的形参）**仍然是 0 枚**——静态不可求值，
  本任务刻意不做「形参名含 `hql`/`sql` 就认领」的弱启发（只有图标没有内容比没图标更差）；
- 多层透传 `A → B → C → DAO` 不递归；
- Kotlin 侧（`CustomDaoHqlKotlinLocator` 的同类缺口）另立券，本册不验；
- 不为本任务新增设置页开关：券2 走 Registry `sqlvis.gutter.hqlCallSitePreview`。

---

## 二、准备

### 2.1 装哪个包、怎么触发更新

1. **包来源**（二选一）：
   - 本批 CI 产物：`build-plugin.yml` 用 `workflow_dispatch`（`mode=gate`）跑出来的 zip；
   - 本地 `./gradlew buildPlugin` 的 `build/distributions/*.zip`。
2. **安装/更新**：`Settings → Plugins → ⚙ → Install Plugin from Disk…` 选 zip。
   **覆盖安装（就地换 jar、同版本重装）之后必须重启 IDE**——会话内所有插件读数都不可信（LESSONS L20）；
   未重启时看到的「还是没图标」不作数。
3. **版本核对**：`Settings → Plugins` 里本插件版本 ≥ 本批 `gradle.properties` 的 `version`
   （当前基线 `2026.12.10-beta.1`；合流后由作者抬号，抬号后按实际号核对）。
4. **走内测清单的通道**：`update/update.json` 只有用户本人能改，本册与助手一律不代改；
   关于页「检查更新」双源探测见 CHANGELOG `2026.12.10-beta.1` 段（T-ChannelBridge）。

### 2.2 三条必开前提（缺一条会看到「没图标」，别当缺陷）

1. **总闸 + 分组开关**：设置页「在代码左侧显示预览 SQL 图标」（`showGutterIcon`）与
   「JPA / HQL 族」（`gutterGroupJpaHql`）都必须勾上——两个新 provider 都归 `jpaHql` 组。
2. **券2 的 Registry 开关**：`Find Action → Registry…` 搜 `sqlvis.gutter.hqlCallSitePreview`，确认为**开启**。
   关掉时**只有调用行**（62 行）零图标、方法名行（50 行）不受影响——这是判断「哪一枚缺了」的第一分叉。
3. **索引就绪 + 源码可解析**：状态栏索引进度结束再验；`CommonDao` / `WmsDockBooking` / `WmsLocation`
   能点进去跳转即已就绪。券2 依赖「被调方法源码可见」，索引没起来时它会静默不出图标（不是缺陷，等索引）。

### 2.3 打开哪个工程、哪个文件

- 工程：demo 仓 `mybatis-plus-sql-visualizer-demo`，**只开 `jpa-hibernate-demo/pom.xml`**
  （不要打开根聚合 pom：会把其它模块一起索引，白等几分钟）。
- 文件：`jpa-hibernate-demo/src/main/java/cn/song/jpademo/service/impl/WmsBookingLookupSupport.java`。
- 行号锚点（提交 `e5d8c8c4`）：

| 行 | 内容 | 用途 |
|---|---|---|
| 50 | `public WmsDockBooking getBooking(String status, String field, boolean required, int max, Long warehouseId)` | 券1 锚点（HQL 定义处） |
| 55-61 | `String hql = "from WmsDockBooking booking where …" + …` | HQL 局部变量（跨边界的那份值） |
| 62 | `return oneOrThrow(field + "[" + status + "]", hql, …)` | 券2 锚点（调用行） |
| 78 | `public WmsDockBooking getBookingInline(String status, Long warehouseId)` | 正向对照的方法名行 |
| 86 | `List<WmsDockBooking> matches = commonDao.findByQuery(hql, …)` | 正向对照的 DAO 调用行（**旧版就有 1 枚**） |
| 105 | `private <T> T oneOrThrow(String label, String hql, String[] names, Object[] values)` | helper 声明行（应 0 枚） |
| 106 | `List<T> matches = commonDao.findByQuery(hql, names, values)` | 用户现场的 DAO 调用行（**允许 0 枚**） |

---

## 三、逐项验收表

> **观察窗口**：券2 在**慢趟** `collectSlowLineMarkers` 里产出，文件刚打开时可能晚一拍出现。
> 等 1~2 秒、或随便敲一个字符触发一次 daemon 后再数；**不要**在刚打开的一瞬间判「缺图标」。

| # | 看哪儿（行） | 期望图标数 | 判据 / 备注 |
|---|---|---|---|
| 1 | `getBooking` 方法名行（50） | **1 枚** | 券1。判据是「体内 HQL 局部变量被外传 + 体内没有已被认领的 DAO HQL 调用」，与 helper 叫什么名字无关 |
| 2 | `oneOrThrow(...)` 调用行（62） | **1 枚** | 券2。判据是「被调方法体内确有 DAO HQL 调用、且其首参就是该方法的 String 形参」，`oneOrThrow` 刻意不含 `Query`/`Hql` 关键字——命名不是判据 |
| 3 | `commonDao.findByQuery(hql, names, values)` 行（106） | **允许 0 枚** | 首参是 helper 形参，静态不可求值。**不得**为了补图标出现「只亮图标、预览不出 SQL」的入口 |
| 4 | `getBookingInline`：DAO 调用行（86） | **1 枚** | 正向对照，旧版就有（`CustomDaoHqlGutterLineMarkerProvider` 认领） |
| 5 | `getBookingInline`：方法名行（78） | **0 枚** | 同语句让位（body 内已有被 `CustomDaoHqlLocator` 认领的 DAO 调用）。**这一格是回归红线**：旧版也是 0 枚，多出一枚即双图标缺陷 |
| 6 | `oneOrThrow` 声明行（105） | **0 枚** | 体内没有「HQL 局部变量被外传」（HQL 是从形参进来的）；形参名不构成认领依据 |
| 7 | `checkText(...)` 调用行（51） | **0 枚** | 实参虽含字符串，但 `checkText` 体内没有 DAO HQL 调用 |
| 8 | 同一行不得出现两枚 | 逐行核 | 券1/券2 与 `StringSqlMethodGutterLineMarkerProvider` 的家族守卫必须互斥；任一行出现两枚即失败 |

**第 1、2 两枚点开必须是同一条 SQL**（同一份 HQL 文本 → 同一渲染结果），这是「两个锚点、一份内容」的判据。

---

## 四、点击后的面板预期

点 50 行 / 62 行任一图标（或光标停在该行按 `Alt+Shift+Q`，动作名 `Convert to SQL`）：

- **SQL 正文**形如：`select … from wms_dock_booking booking where … and booking.status = ? … and booking.id in (select loc.id from wms_location loc where loc.zone_id = ? and loc.status = 'E') order by booking.id`
  - 判据取「`from wms_dock_booking booking` + `order by booking.id` + 子查询落到 `wms_location`」这三处；
    `updateInfo` 是 `@Embedded`，其列名前缀由 Hibernate 命名策略决定（既有能力面，**不作逐字断言**）。
- **参数面板 3 行**：`status` / `warehouseId` / `zoneId`——来自调用处实参（`new String[]{"status", "warehouseId", "zoneId"}`）；
  静态求不出值的按既有占位符口径显示，不得空白无行。
- **meta 行**：实体/表为 `WmsDockBooking` → `wms_dock_booking`；无红字、无「未找到可预览的 SQL 源」轻通知。
- **86 行（正向对照）**点击结果与修复前**逐字节一致**：SQL 文本、参数表、meta 行三处都不变（回归红线）。
- IDE 日志无新增异常（`Help → Show Log in Explorer`，搜 `HqlDefinitionSite` / `HqlForwardedCallSite` / `PluginException`）。

---

## 五、负例（不得误标）

逐条现场造（可贴到任意 Spring + JPA 工程，或临时加到本文件末尾的类里；**别提交进 demo 仓**）：

| # | 形态 | 期望 |
|---|---|---|
| 1 | `entityManager.createQuery(SomeClass.class)` | **0 枚**（首参不是字符串形态） |
| 2 | `helper(String sql) { jdbcTemplate.queryForList(sql); }` 的调用行 | **0 枚**（形参名不构成认领依据；JDBC 家族不归本通道） |
| 3 | 多层透传 `a(x) → b(x) → c(x) → dao.findByQuery(x, …)` | A 行、B 行都 **0 枚**（只跟一层，不递归） |
| 4 | 被调方法在 **jar** 里（无源码，含动态代理生成的实现） | **0 枚**，且不报错、不弹通知 |
| 5 | 同一方法内**既有**已认领的 DAO 调用（如 `getBookingInline`）、**又有**外传的 HQL 局部变量 | 方法名行 **0 枚**（同语句让位，防双图标） |
| 6 | 非 HQL 字符串实参（`"select"` 之类裸关键字、命令名、statement-id） | **0 枚** |
| 7 | 接口/抽象方法（无方法体） | **0 枚**（拿不到 body 就不判定） |

**建议的反向自检**（可选，改代码才需要）：临时摘掉「同语句让位」这一条，第 5 类应立刻多出一枚图标；
摘掉后**仍然** 0 枚说明让位没接上，或该形态根本没进判定。

---

## 六、已知边界（登记不修，看到别报缺陷）

- **只跟一层透传**：`A → B → C → DAO` 不递归（递归要按层 resolve + 环检测，收益极低）。
- **被调方法不可解析就不出图标**：jar 内 helper、动态代理、无源码模块一律 0 枚——宁可不出，也不出「点了必空」的入口。
- **形参名不是判据**：形参叫 `hql`/`sql` 不认领；判据只看被调方法体内是否真有 DAO HQL 调用且首参是该形参。
- **DAO 调用行仍是 0 枚**（首参是形参）：这是本任务刻意保留的边界，见 §一。
- **Kotlin 侧未覆盖**：`.kt` 里的同类透传形态本轮不动，另立券。
- **「向内一层」是既有能力**：`commonDao.findByQuery(buildHql(), …)`（被调方法返回值可求值）本来就支持，
  属 T-HqlHelperReturn，与本任务方向相反，本册不重复验。

---

## 七、失败时收集什么

按下面清单一次收齐再报，缺项会来回多轮：

1. **IDE 日志**：`Help → Show Log in Explorer` 打开 `idea.log`，取出现场前后 200 行；
   搜 `HqlDefinitionSite` / `HqlForwardedCallSite` / `sqlvis` / `PluginException` / `Slow operations`。
2. **文件路径 + 行号**：贴出实际打开的文件绝对路径与行号；demo 若已前进，附
   `git -C <demo 仓> rev-parse HEAD` 的提交号（本册行号按 `e5d8c8c4`）。
3. **图标数截图**：整文件编辑器左侧 gutter 一张（要能数清 50 / 62 / 78 / 86 / 106 五行），
   加单个图标 hover 的 tooltip 一张。
4. **点击结果**：预览面板截图（SQL 正文 + 参数面板 + meta 行三块都要），或「未找到可预览的 SQL 源」轻通知的原文。
5. **三组开关读数**：`showGutterIcon`、`gutterGroupJpaHql`、Registry `sqlvis.gutter.hqlCallSitePreview` 各是开还是关。
6. **版本与重启**：`Settings → Plugins` 的版本号 + 装完是否重启过（L20：没重启的读数作废）。
7. **时序信息**（只缺券2 那一枚时必带）：文件打开多久后数的、是否在索引期、是否触发过 daemon、
   该文件的方法体行数量级（券1 有 `body.textLength <= 200_000` 的预筛）。

---

## 八、验收记录表（人工走查时填）

| # | 域 | 条目 | 结果（通过/不通过/未测） | 证据（截图/读数） | 备注 |
|---|---|---|---|---|---|
| 1 | 正例 | `getBooking` 方法名行 1 枚（50 行） |  |  |  |
| 2 | 正例 | `oneOrThrow(...)` 调用行 1 枚（62 行） |  |  |  |
| 3 | 正例 | 两枚点开同一条 SQL + 参数面板 3 行 |  |  |  |
| 4 | 边界 | `findByQuery(hql, …)` 行 0 枚（106 行） |  |  |  |
| 5 | 回归 | `getBookingInline` DAO 行 1 枚 / 方法名行 0 枚（86 / 78） |  |  |  |
| 6 | 回归 | 86 行点击结果与旧版逐字节一致 |  |  |  |
| 7 | 负例 | `createQuery(Class)` 0 枚 |  |  |  |
| 8 | 负例 | 形参名含 `sql` 但体内无 DAO 调用 0 枚 |  |  |  |
| 9 | 负例 | 多层透传 A/B 行 0 枚 |  |  |  |
| 10 | 负例 | jar 内 helper 0 枚且无异常 |  |  |  |
| 11 | 负例 | 同方法内「已认领 DAO + 外传 HQL」方法名行 0 枚 |  |  |  |
| 12 | 健康 | 日志无新增异常 / 无「点了必空」入口 |  |  |  |

---

## 九、与既有文档的关系

- [`../架构设计/预览触发面清单-说明文档.md`](../架构设计/预览触发面清单-说明文档.md)——gutter 入口的权威清单，
  本册两个 provider 登记在第 19/20 行（含「已知边界」段）；
- [`../开发计划/20261209-1715-T-HqlPassthroughPreview-HQL经helper透传零图标-开发计划.md`](../开发计划/20261209-1715-T-HqlPassthroughPreview-HQL经helper透传零图标-开发计划.md)——规格、方案决策表（D1~D5）、负例表；
- [`../LESSONS.md`](../LESSONS.md) L159——「静态可求值链止于方法边界」，本任务的教训条目；
- [`20261130-0900-2026.11.27发行后master新增与更新-人工验收手册.md`](20261130-0900-2026.11.27发行后master新增与更新-人工验收手册.md)——同类手册骨架参照（准备 / 总表 / 分域步骤 / 记录表 / 未覆盖清单）。
