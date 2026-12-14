# T-HqlPassthroughPreview：HQL 经泛型 helper 透传后三处锚点全部零图标——开发计划

> 建立：2026-12-09 17:15
> 来源：用户 2026-12-09 16:46 转来的真实用户反馈（代码截图两张，原文「没有显示图标」）。
> 关系：与同日定案的 [`T-CallSitePreview`](20261209-1614-T-CallSitePreview-调用处上一层预览SQL图标-开发计划.md)
> 是**同一类问题、不同载体**（那条是 iBatis 语句 id 的「上一层」，本条是 HQL 字符串的「跨方法边界」）；
> 慢趟基础设施、`callSiteSqlPreviewEnabled` 开关、缓存口径应共用，不得各造一套。
> 复现用例：`mybatis-plus-sql-visualizer-demo` → `docs/复现用例/20261209-T-HqlParamPassthrough-HQL经泛型helper透传无图标-复现用例.md`
> （代码在 `jpa-hibernate-demo/.../service/impl/WmsBookingLookupSupport.java`，字段/类名已脱敏）。

---

## 一、报障现场

用户代码（脱敏前，`BaseLocation` 一类业务实体）：

```java
private BaseLocation getLocation(String code, String field, boolean required, int max, Long orgId) {
    checkText(code, field, required, max);
    if (isBlank(code)) { return null; }
    String hql = "from BaseLocation where updateInfo.beDelete = 0 and code = :code"
            + " and status = 'E'"
            + " and (orgId is null or orgId = :orgId or id in ("
            + " select detail.objId from TFBaseGroupDetail detail"
            + " left join TFBaseGroupEntity entity on detail.groupEntityId = entity.id"
            + " left join TFBaseGroupShare sh on entity.groupId = sh.groupId"
            + " where detail.objType = '...BaseLocation'"
            + " and sh.shareToOrgId = :orgId))"
            + " order by id";
    return getUniqueResult(field + "[" + code + "]", hql,
            new String[]{"code", "orgId"}, new Object[]{trim(code), orgId});
}

private <T> T getUniqueResult(String label, String hql, String[] names, Object[] values) {
    List<T> matches = commonDao.findByQuery(hql, names, values);   // ← 真正的 DAO 调用
    if (matches.isEmpty()) { throw new BusinessException(label + "不存在或不符合查询条件"); }
    if (matches.size() > 1) { throw new BusinessException(label + "匹配到多条记录"); }
    return matches.get(0);
}
```

两张截图分别停在 `getLocation` 方法签名行与 `getUniqueResult` 方法签名行——用户说的「没有显示图标」
指的就是这段代码**从方法名行到 DAO 调用行，一枚 SQL 预览图标都没有**。

## 二、复现（已跑出读数）

### 2.1 用例落点

| 载体 | 路径 |
|---|---|
| demo 用例（真机验收） | `jpa-hibernate-demo/src/main/java/cn/song/jpademo/service/impl/WmsBookingLookupSupport.java` |
| 正向对照（同文件） | `WmsBookingLookupSupport#getBookingInline`（HQL 文本逐字相同，但 DAO 调用与字面量同处一个方法体） |
| DAO 双数组重载（用户现场签名） | `dao/CommonDao#findByQuery(String, String[], Object[])` + `dao/impl/CommonDaoHibernateImpl` |
| 用例说明 | demo 仓 `docs/复现用例/20261209-T-HqlParamPassthrough-…-复现用例.md` |

### 2.2 探针读数（`BasePlatformTestCase`，临时探针跑完即删）

夹具＝用户形态逐行脱敏转写（`getBooking` 拼接 HQL → `oneOrThrow` 泛型 helper → `commonDao.findByQuery(hql, names, values)`）：

```
line=23 name=findByQuery   custom=false methodAnchor=false hql=false jdbc=false
line=18 name=uniqueResult  custom=false methodAnchor=false hql=false jdbc=false   // getBooking 里的调用行
line=4  name=findOne       custom=false methodAnchor=false hql=false jdbc=false   // 方法名行
locator@findByQuery = null
```

正向对照（同方法内直接 `commonDao.findByQuery(hql, …)`，HQL 文本相同）：

```
CONTROL findByQuery  custom=true  info=from WmsDock where updateInfo.beDelete = …
CONTROL findInline   methodAnchor=false
```

结论三条，逐条都是后续设计的约束：

1. **用户形态三处全 0**（方法名行 / helper 调用行 / DAO 调用行），`CustomDaoHqlLocator.locate` 直接返回 null；
2. **正向对照有 1 枚**——HQL 文本、参数形态、DAO 方法完全一样，唯一差别是「DAO 调用是否与 HQL 字面量同处一个方法体」。
   所以根因**不在 HQL 内容、不在参数形态、不在实体解析**，就在这一条方法边界；
3. **正向对照的方法名行也是 0**（`findInline methodAnchor=false`）——`StringSqlMethodGutterLineMarkerProvider` 对
   CUSTOM_DAO 家族显式让位。这条说明：任何「方法名行」补图标方案都必须带**同语句去重规则**，否则同一条 HQL 会
   在方法名行与调用行各亮一枚。

## 三、根因（三层，全部有代码位置）

### 3.1 调用行：形参取不到值 → 降级成变量名 → 内容启发必然失败

- `CustomDaoHqlGutterLineMarkerProvider:63-76`：预筛 `passesTextPrefilter` 对 `findByQuery`（含 `query`）放行，
  进 `CustomDaoHqlLocator.locate(call)`；
- `CustomDaoHqlLocator.isCustomDaoHqlCall:520`：名字启发命中（qualifier `commonDao` 后缀 `Dao`），
  接着要求 `matchesHqlContent:643`；
- `matchesHqlContent` → `PreviewReceiverResolver.isStringLikeFirstArg`（形参类型是 String → **通过**）
  → `extractArgumentText(firstArg)` → `extractHqlString:680` 的 `PsiReferenceExpression` 分支 `:698-704`：
  resolve 到 `PsiParameter`，`initializer == null`，于是 `expression.referenceName to false`——**返回的是字面量 `"hql"`**；
- `hqlContentMatches("hql")` 对四条 HQL 正则（SELECT…FROM / UPDATE…SET / DELETE…FROM / FROM Entity）全不匹配 → false
  → `locate` 返回 null → 0 图标（读数一致）。

降级本身是对的（`T-GutterDupFreeze` S1 已经删掉了「把源码文本当 HQL」的兜底，那条是误报源头），
但它暴露了架构事实：**静态求值链只在同一个方法体内成立**。

### 3.2 定义处：HQL 静态完全可求值，却没有锚点覆盖

- 唯一锚「方法名行」的 provider 是 `StringSqlMethodGutterLineMarkerProvider:56-90`，判据是
  `hasStringSqlCall:95`：方法体内存在 **JDBC 模板 / DAO `select*` 白名单**调用（`JdbcTemplateMethodDetector:90`），
  且对 `CUSTOM_DAO / HIBERNATE_TEMPLATE / JPA_SESSION` 家族显式让位（`:115-120`）；
- `getLocation` 体内没有任何 DAO/JDBC 调用（只有 `getUniqueResult` / `checkText` / `trim` / `isEmpty`），
  白名单一个都不命中 → 不认领；
- 于是「HQL 就写在这一行下面」的方法名行没有任何入口。

### 3.3 为什么现有能力接不上（能力缺口，不是漏判）

现有可求值能力全部是「**同方法体内**的表达式链」：

| 能力 | 位置 | 覆盖 |
|---|---|---|
| 字面量 / `+` 拼接 | `extractHqlString:680-697` | 同方法体 |
| 局部变量初始化式 | `:698-712` | 同方法体 |
| `StringBuilder/StringBuffer` append 序列 | `SqlStringConcatenator`（T-HqlBufConcat） | 同方法体 |
| 源码可见方法的 `return` 表达式 | `SqlStringConcatenator.concatUnwrappingToString:443`（T-HqlHelperReturn） | 向前一层（被调方法返回值） |

缺的是**反方向**：值从**调用方实参**流向**被调方法形参**（`oneOrThrow(label, hql, …)` → `hql` 形参）。
`findByQuery(buildHql(), …)` 这种「向内一层」的形态已经支持（T-HqlHelperReturn），
用户这种「向外一层、再在 helper 里调 DAO」的形态不支持——两者方向相反，不能靠同一个提取器覆盖。

## 四、修复方案

### 4.1 决策表

| 编号 | 方案 | 结论 | 理由 |
|---|---|---|---|
| **D1** | **调用行锚点**：`oneOrThrow(…)` 行，实参↔形参反查 | **做（主修）** | 用户的核心诉求是「能点到」，而 helper 调用行是**唯一同时具备 HQL 文本与调用上下文**的位置；机制与 `T-CallSitePreview` 同构，可共用慢趟基础设施与开关 |
| **D2** | **定义处锚点**：`getBooking` 方法名行（体内 HQL 局部变量被外传） | **做（配套）** | 用户第一张截图就停在方法名行；且 D1 认不出时（实参不可静态求值）这里仍能亮 |
| **D3** | 形参名/内容弱启发（形参叫 `hql`/`sql` 就认领） | **不做** | 大量 `String sql` 不是 HQL；且拿到变量名也预览不出 SQL——只有图标没有内容，比没图标更差 |
| **D4** | 递归多层透传（A→B→C→DAO） | **本轮不做**，登记边界 | 递归要按层 resolve + 环检测，收益极低；先跟一层（用户现场就是一层） |
| **D5** | 新增独立设置项 | **不新增**，复用 `callSiteSqlPreviewEnabled` | 与 T-CallSitePreview D4 同一口径：设置页已有 6 组开关，不再拆通道 |

### 4.2 D1：调用行锚点（实参↔形参反查）

新增 `HqlForwardedCallSiteGutterLineMarkerProvider`（JAVA），**只走 `collectSlowLineMarkers`**（快趟零 resolve 红线不破）：

1. 慢趟遍历文件内全部 `PsiMethodCallExpression`；
2. 文本预筛（零 resolve）：实参里至少一个「字符串形态」（`PreviewReceiverResolver.hasStringLikeArg`）；
3. `resolveMethod()`（每个候选 1 次）→ 取被调方法 body，找「DAO HQL 调用」：
   复用 `CustomDaoHqlLocator.nameHeuristicMatches(methodName, qualifierName)`（internal，已是单一事实源）
   + `PreviewReceiverResolver.classify` 家族分派，**不跑内容正则**（该调用的 HQL 是形参，正则必失败）；
4. 该调用的首参 `PsiReferenceExpression` resolve 到**被调方法的形参** → 记录形参下标；
5. 把形参下标映射回调用处实参 → 走 `CustomDaoHqlLocator` 的提取链求值（需新开 internal 出口
   `extractHqlTextForPreview(expr)`，与 `extractHqlString` 同一实现，禁止复制第二份）→ HQL 内容匹配；
6. 命中 → 在该调用的**方法名 identifier** 上挂图标；点击构造
   `CustomDaoHqlInfo(hql = <调用处求值结果>, isLiteralHql = <求值结果是否纯字面量>, entityClassName = <FROM 提取>,
   parameters = <HQL 命名参数 + `?` 占位>, method = <被调方法>, paramSource = NONE, kind = HQL)`
   → `SqlPreviewService.previewCustomDaoHqlInfo(info, anchor)`（**已存在的公开入口**，不新增转换路径）。

**开关**：`callSiteSqlPreviewEnabled`（T-CallSitePreview 引入，默认 false）。未落地前用同一字段名占位，
落地顺序由作者定；若 T-CallSitePreview 先合，本条只读该字段。

**缓存**：`(PsiMethod 弱引用, 文件 modificationStamp)` → 「body 内 DAO HQL 调用的形参下标列表」。
缓存容器挂在 provider 的 project 级 service 上，随项目关闭释放；**只缓存正结果**（负结果靠慢趟重算，防「图标粘性缺席」）。

**已知边界（写进 KDoc 与用例）**：被调方法不可解析（jar 内、动态代理）→ 不出图标；实参本身又是上层形参 → 不出图标；
多层透传不递归；`commonDao.findByQuery` 所在方法若无源码 → 不出图标。

### 4.3 D2：定义处锚点（方法名行）

新增 `HqlDefinitionSiteGutterLineMarkerProvider`（JAVA，快趟）：

1. 锚 `PsiMethod.nameIdentifier`（每方法唯一 leaf）；
2. O(1) 预筛：`body.textLength <= 200_000`（沿用 `MAX_BODY_TEXT_LENGTH` 口径）→ body 文本含 `"` → 含 `from`/`select`
   （一次 `indexOf` 扫描，零正则、零分配）；
3. 结构遍历：body 内存在 `PsiLocalVariable`，初始化式按现有提取链求值后匹配 HQL 内容，
   **且**该变量在 body 内被当作实参传给某个方法调用（一次调用列表遍历，纯结构）；
4. 命中 → 方法名行图标；点击构造 `CustomDaoHqlInfo(paramSource = NONE)` → `previewCustomDaoHqlInfo`。

**同语句去重（关键，读数 3 支撑）**：
- 若 body 内存在**已被现有 provider 认领的 DAO HQL 调用**（`CustomDaoHqlLocator.locate(call) != null`），本 provider **让位**，
  否则同一条 HQL 会在方法名行与调用行各亮一枚；
- 与 `StringSqlMethodGutterLineMarkerProvider` 的互斥：该 provider 认领的前提是白名单 JDBC 调用，本 provider 的前提是
  「HQL 局部变量外传且 body 内无已认领 DAO 调用」，两者判据不相交；仍要在单测里钉一条「同一方法两者都不重复亮」。

**默认开关**：**建议默认开启**（这是「补盲」：用户现场这行本来就该有入口，不是新形态的图标密度）。
但这是**可见行为变化**，按 L12 交作者确认——若作者要保守，跟 D1 共用 `callSiteSqlPreviewEnabled`（默认关），
计划默认按「作者确认前不合并开关、实现按默认开启 + 一行改动即可切换」准备。

## 五、性能与红线

| 项 | 要求 |
|---|---|
| 快趟（`getLineMarkerInfo`） | D2 才有快趟分支：预筛全 O(1)/一次文本扫描，命中后一次 body 子树遍历（与 `StringSqlMethod` 同量级，沿用其 `bodyScanCount` 取证缝）；D1 **不进快趟** |
| 慢趟（`collectSlowLineMarkers`） | D1 每候选 1 次 `resolveMethod()`；被调方法 body 扫描走缓存；单文件候选数不设上限（与 T-CallSitePreview D5 同口径：先读数，超标再加 Registry 兜底门） |
| 缓存 | 正结果缓存 + 文件改量失效；跨工程撞键用 `project.locationHash` 前缀（T-CallSitePreview §四.3 同口径） |
| 读数 | 收口时给三组：`bodyScanCount` 增量、慢趟单文件耗时 P2/P3、`resolveMethod` 次数（沿用 T-CallSitePreview 读数脚本） |

### 5.1 实测读数（收口券，2026-12-09）

夹具：`HqlForwardedCallSiteCostTest`（`BasePlatformTestCase` 内生成 **2168 行 / 1621 调用点**的 Java 文件，
每方法 1 个「HQL 局部变量 → `helper(h, names, values)`」+ 8 个带 String 实参的普通调用；helper 体内是
`dao.findByQuery(hql, names, values)`）。耗时只计 provider 本体，**元素收集在计时外**（真实 daemon 由平台提供 elements）。

| 项 | 首趟（PSI 冷） | 稳态第二趟（缓存热） | 判据 |
|---|---|---|---|
| 图标数 | 180 | 180 | 两趟一致 |
| 预筛放行（候选） | 1621 | 1621 | — |
| **`resolveMethod()` 次数** | **180** | **180** | 求值闸（①.5）后为候选数的 11% |
| **callee 体扫描次数** | **1** | **0** | 首趟 1 次（180 个调用点共用正缓存）/ 稳态零 |
| 墙钟 | 1235 ms | **58 ms** | 合成巨文件；折合 ~36 µs/调用点 ⇒ 常规 300 行文件（~200 调用）≈ 7 ms/趟 |

`CustomDaoHqlLocator` 的成本读数（`path1Runs`/`path3Runs`/`bodyScanCalls`）本任务**未新增调用路径**：
两个 provider 都走 `extractHqlTextForPreview`（纯提取）与 `nameHeuristicMatches`（纯文本），不进 `locate` 的路径 3。

券1 的 `bodyScanCount` 断言（新增两个用例）：预筛不过 → 计数 **0**；预筛放行的方法名 leaf → **恰好 1 次/趟**。

**结论 / 是否加闸**：稳态 58 ms 属「合成巨文件」上限量级，常规文件落在个位数 ms，**本轮不加文件级文本闸**；
若真机大文件出现输入卡顿，第一刀是「`file.text` 无 from/select 直接跳文件」，第二刀是「预筛与取文本合并成一次 resolve」
（当前每调用点 2 次 resolve：`hasStringLikeArg` 一次 + 取文本一次）。

## 六、负例边界（必须钉在用例里）

| 形态 | 期望 |
|---|---|
| 用户形态（HQL 拼接 → 泛型 helper → `commonDao.findByQuery(hql, names, values)`） | 方法名行 1 枚 + helper 调用行 1 枚（D2/D1），DAO 调用行允许 0 枚 |
| 同文件正向对照 `getBookingInline`（同方法内直接调 DAO） | **与修复前逐字节一致**：1 枚，位置不变（回归红线） |
| `entityManager.createQuery(SomeClass.class)` | 0 枚（首参不是字符串） |
| `helper(String sql)` 内 `jdbcTemplate.queryForList(sql)` | 0 枚（形参名不构成认领依据；JDBC 家族不归本通道） |
| `oneOrThrow(label, hql, …)` 且 `oneOrThrow` 体内**没有** DAO HQL 调用 | 0 枚（行为判定，非命名判定） |
| 多层透传 A→B→C→DAO | A、B 行 0 枚（D4 边界，登记不实现） |
| 同一方法内既有已认领 DAO 调用、又有外传 HQL 变量 | 方法名行 0 枚（让位，防双图标） |
| 被调方法在 jar 里（无源码） | 0 枚（不解析、不报错） |

## 七、券与车道切分

| 券 | 内容 | 主要文件 | 依赖 |
|---|---|---|---|
| **券1（D2 定义处）** | `HqlDefinitionSiteGutterLineMarkerProvider` + 快趟预筛 + 让位规则 + 单测（正/负例、双图标钉死） | `ui/gutter/HqlDefinitionSiteGutterLineMarkerProvider.kt`（新）、`plugin.xml`（注册）、`GutterGroups.kt`（归 `jpa` 组）、`LineMarkerProviderRegistrationTest`（注册门禁表 +1 行） | 无（可先合） |
| **券2（D1 调用行）** | `HqlForwardedCallSiteGutterLineMarkerProvider` + 形参下标缓存 + `CustomDaoHqlLocator` internal 提取出口 + 单测 | 上述新文件 + `psi/jpa/CustomDaoHqlLocator.kt`（加 internal 出口，不改现有判据）、`psi/PreviewReceiverResolver.kt`（如需公开 `isStringLikeArg` 已有） | 与 T-CallSitePreview 的慢趟基础设施/开关对齐 |
| **券3（收口）** | CHANGELOG `[Unreleased]` 一条（带哈希）、`docs/架构设计/预览触发面清单-说明文档.md` 补两行、`docs/LESSONS.md` 一条（「静态求值链止于方法边界」）、真机验收手册条目 | 文档 3 处 + demo 复现用例读数回填 | 券1+券2 |

建议：券1 单独一条 `lane/`（快、可先给用户看到方法名行的图标）；券2 与 T-CallSitePreview 的慢趟券同车道或紧随其后，避免两套缓存。

## 八、交付物

1. demo 仓：`WmsBookingLookupSupport.java`（复现 + 正向对照）、`CommonDao` 双数组重载 + 实现、复现用例文档；
2. 插件仓：两个 provider + 注册 + 分组 + 单测；`CustomDaoHqlLocator` internal 提取出口；
3. 文档：本计划、CHANGELOG、架构文档「预览触发面清单」、LESSONS 一条；
4. 反向验证：摘掉「同语句让位」→ 双图标用例必红（留证 `dev-support/reverse-probes/`）。

## 九、验收口径

- demo 用例三行读数按 §六 表（真机 + 探针夹具两处都要对得上）；
- 正向对照 `getBookingInline` 的图标数、图标位置、点击后 SQL 文本与修复前**逐字一致**；
- 定向测试全绿（0 skip）：新 provider 的两个测试类 + `CustomDaoHqlLocatorTest` + `CustomDaoHqlGutterLineMarkerProviderTest`
  + `StringSqlMethodGutterLineMarkerProviderTest` + `LineMarkerProviderRegistrationTest` + `IbatisGutterHotPathTest`（热路径禁用词表）；
- `compileKotlin` + `compileTestKotlin` 通过；
- 不 push / 不 merge / 不打 tag（除非作者点名；本条任务的文档与 demo 用例按作者指示可提交推送）。

### 本轮 not run（证据留档）

- 首轮定向测试三次撞 Gradle transform 缓存锁：
  `Unable to delete directory 'C:\Users\USER\.gradle\caches\9.7.0\transforms\cfd9113040487d86d63d9022472046cb'`，
  `dev-support/gradle-transform-doctor.ps1`（只读）读数：该目录 **LOCKED by PID=46996**（并行车道进程），
  无孤儿 JPS javac worker。按 AGENTS.md「撞锁记录证据、不空等」处理，待车道收口后复跑；
  复跑后第四次成功（`BUILD SUCCESSFUL`），读数即 §2.2。

## 十、不做的事（明确边界）

- 不做递归多层透传（D4）；
- 不做形参名/内容弱启发（D3）；
- 不改 `CustomDaoHqlLocator` 现有判据语义（只开一个 internal 提取出口）；
- 不为本任务新增设置项（复用 `callSiteSqlPreviewEnabled`）；
- 不动 Kotlin 侧（`CustomDaoHqlKotlinLocator` 的同类缺口另立券，本轮 Java 先行）。

## 十一、实施记录（文档面，2026-12-09）

券3 的三份文档已回填：[`../架构设计/预览触发面清单-说明文档.md`](../架构设计/预览触发面清单-说明文档.md)（入口矩阵第 19/20 行 + 已知边界段）、
[`../LESSONS.md`](../LESSONS.md) L159、[`../验收文档/20261209-1730-T-HqlPassthroughPreview-真机验收手册.md`](../验收文档/20261209-1730-T-HqlPassthroughPreview-真机验收手册.md)。

## 十二、实施记录（代码面，2026-12-09）

三条车道并行落地，合入集成分支 `lane/hpp-integration`（**未合 master**）：

| 车道 | 分支 | 提交 | 内容 |
|---|---|---|---|
| 券1（D2 定义处） | `lane/hpp-def` | `cfc0b451f` | `HqlDefinitionSiteGutterLineMarkerProvider`（快趟，O(1) 预筛 + 一次 body 遍历 + 同语句让位）+ 注册/分组/中英文案/7 例 |
| 券2（D1 调用行） | `lane/hpp-call` | `160eddbd6` | `HqlForwardedCallSiteGutterLineMarkerProvider`（只走慢趟）+ `HqlForwardedParamIndex`（正缓存）+ 让位门 + 注册/分组/中英文案/10 例 |
| 券3（文档） | `lane/hpp-docs` | `4554e5c40` | 触发面清单第 19/20 行、LESSONS L159、真机验收手册 |
| 合流修正 | `lane/hpp-integration` | `045c4e1b5` | 注册面读数 23→24（两条车道各 +1 行，数字需一次对账） |

集成探针读数（临时夹具，跑完即删）：用户形态 `findOne` 方法名行 **1 枚**、`uniqueResult` 调用行 **1 枚**、
`uniqueResult`/`findInline`/`checkText` 方法名行 **0 枚**，慢趟 markers=1；正向对照 `findInline` 的 DAO 调用行仍由
`CustomDaoHqlGutterLineMarkerProvider` 认领（`customDao=true`），未双标。

定向测试（集成分支，后台跑）：`compileKotlin + compileTestKotlin` 通过；
10 个测试类合计 **90 例 / 0 失败 / 0 skip**（含两车道新增 17 例、注册门禁 5 例、绑定与热路径守卫）。

**与本计划的两处偏离**：
1. 券2 的通道开关**落地时**临时走 Registry `sqlvis.gutter.hqlCallSitePreview`（默认开）：`callSiteSqlPreviewEnabled`
   当时还在 T-CallSitePreview 车道里没进 master，同批改 `PluginSettings` 会撞文件。
   **2026-12-10 合流 master 时已按 D5 切回设置项**（默认关）：`enabledProvider` 改读
   `PluginSettings.State.callSiteSqlPreviewEnabled`、`plugin.xml` 的临时 `<registryKey>` 下线、
   用例改走生产接线（设置项关 → 0 枚 / 开 → 1 枚）。
2. 计划 §五 要求的三组性能读数**已由收口券补齐**（`5e38d67b0`，读数见 §5.1）：`bodyScanCount` 两处断言、
   慢趟首趟/稳态墙钟、`resolveMethod` 次数（1621 候选 → 180 次，求值闸前置）。结论是**本轮不加文件级文本闸**，
   留给真机大文件读数说话；超标时的两刀顺序已写进 §5.1。
