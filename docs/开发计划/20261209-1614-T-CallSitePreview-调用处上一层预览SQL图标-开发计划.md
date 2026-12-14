# T-CallSitePreview：调用处（上一层）预览 SQL 图标——开发计划

> 任务源：用户 `Finder` 2026-12-09 微信反馈（两张对话长截图 + 四张代码截图，见 §一.1 原话）。
> 一句话需求：**iBatis 形态的代码里，SQL 图标现在只出现在 `baseDao.queryForObject("语句id", …)` 那一行（entity 内部第 12 行），希望直接在调用方那一行（第 4 行 `entity.qryOpGuideModelByName(...)`）就能点开预览**；且**不做默认**，走新增设置项；「在上一层也多个预览图标」。
>
> 结论：技术可行，**关键不是识别实体类**（用户已明确指出无注解、按命名不可靠），而是把判据换成行为级——「被调方法体内是否存在可解析的 iBatis 语句入口调用」。成本可控的前提是三道门 + 三层缓存 + 默认关闭（见 §五、§六）。
>
> **实施状态（2026-12-09，集成分支 `lane/callsite-preview-integration`，未合 master）**：T1 骨架注册 / T2 判据层 / T3 三态缓存 / T4 图标与点击 / T5 设置项 / T6 守卫扩面 / T7 用例矩阵（A1–A6、N1–N8）均已落。读数回填见 §7.3：P1 同机对照达标，P2/P3 实测**超标**（738ms / 52ms，如实记），P4 预算放弃 + 每方法一条 debug 日志已补（收口轮），**P5 密度门为收口轮新增**（`sqlvis.gutter.callSiteMaxCandidates`，默认 400，超限整趟放弃）；**真机验收已完成（2026-12-09 23:50，见 [验收记录](../验收文档/20261209-T-CallSitePreview-调用处预览图标-真机验收记录.md)）**：默认关无图标 / 开启后调用行出图标 / tooltip 点名语句 id / 点击预览出 `SELECT … FROM bs_OpGuideModel_bict WHERE MODEL_NAME = ?` / 关闭后消失，日志 0 SEVERE、0 慢插件告警。**仍未验**：2000 行大文件的真机耗时（单测读数代替）、MyBatis/JPA 调用点（D3 定案不做）。

---

## 一、需求与用户现场

### 1.1 原话（截图转写，按时间序）

| # | 说话人 | 内容 |
|---|---|---|
| 1 | Finder | 「大佬啊，针对这样的 ibatis 代码，能否在第 4 行直接展示 sql 图标预览 SQL 呢？现在是第 4 行跳转到 entity 的 12 行才能预览 SQL」 |
| 2 | 我（作者） | 「好奇怪 查询语句怎么写到了实体类」 |
| 3 | Finder | 「也就是在这里能直接预览到 SQL」（第二次给图，代码逻辑已修好） |
| 4 | 我 | 「可以做 但是这个是我不做成默认的，我会新增一个设置项 开启后就是你说的这种」 |
| 5 | 我 | 「在上一层也多个预览图标」 |
| 6 | Finder | 「嗯，可以，这是历史屎山」 |
| 7 | Finder | 「第一个截图是想表达我的意思，代码逻辑实际上是有问题的，第二个截图是逻辑 OK 的代码」 |
| 8 | 我 | 「R2954Entity 这个是正常的实体类不 上面有注解 里面有字段的那种」／「我在考虑要不要直接识别实体类内部的方法 自动这样」 |
| 9 | Finder | 「是这样的，无注解」+ `R2954Entity extends LocalEntity` 截图 + `LocalEntity` 字段截图 + `BusiEntity` 截图 |
| 10 | 我 | 「没有注解什么的 不好推断是不是实体类 通过命名是不靠谱的」／「我先做着 还有其他需求或问题随时提」 |
| 11 | Finder | 「怎么样我都能接受，反正最终结果就是我在最开始处能预览 SQL 就已经让我事半功倍了」 |

### 1.2 用户代码形态（截图原样）

```java
// 文件 A：R2954AoImp.java（调用方 = 目标锚点）
public class R2954AoImp implements I2954Ao {
    private R2954Entity r2954Entity;

    Map<String, Object> uOutQModel = r2954Entity.qryOpGuideModelByName(uInQModel);  // ← 想要图标在这里（第 4 行）
}

// 文件 B（或同文件下半段）：R2954Entity.java（现状锚点在这里）
public class R2954Entity extends LocalEntity {
    public Map<String, Object> qryOpGuideModelByName(Map<String, Object> in){
        return baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in);  // ← 现状图标在第 12 行
    }
}
```

```xml
<!-- SQL Mapper -->
<select id="qOpGuideModelByName" parameterClass="Map" resultClass="java.util.HashMap">
    SELECT MODEL_NAME, MODEL_DESC, MODEL_CODE FROM bs_OpGuideModel_bict
    WHERE MODEL_NAME=#MODEL_NAME#
</select>
```

继承链：`R2954Entity extends LocalEntity extends BusiEntity`（`BusiEntity` 有 110 个 inheritor）。**全链无 `@Entity` 类注解**，`LocalEntity` 只有 `loginNo/opTime/opCode/loginAccept/updateType` 五个字段与 `baseDao`/`baseCacheDao` 两个成员。

### 1.3 需求拆解（本文档的验收对象）

| 编号 | 需求 | 备注 |
|---|---|---|
| **R1** | 调用行（`entity.xxx(...)`）出预览图标，点击直接预览该语句 SQL | 用户核心诉求 |
| **R2** | 非默认行为，新增设置项；关闭时行为与现在**逐字节一致** | 作者已承诺「不做成默认」 |
| **R3** | 「上一层」也要有图标 | 与 R1 同一条链的产物，不是第二套逻辑 |
| **R4**（边界） | **不**依赖实体类注解、**不**依赖类名/方法名命名规律 | 用户明确否定命名推断 |

---

## 二、复现证据（当前行为读数）

### 2.1 现状：只有「定义处」有图标

| 位置 | 锚 | 现状 |
|---|---|---|
| `baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in)` | **首参 String 字面量**的叶子 token | ✅ 1 枚预览图标（+ 1 枚跳转箭头） |
| `r2954Entity.qryOpGuideModelByName(uInQModel)` | 无 | ❌ 0 枚 |
| XML `<select id="qOpGuideModelByName">` 行 | 起始名 token | ✅ 1 枚预览图标 |

### 2.2 代码定位：为什么调用行是 0 枚

- `IbatisJavaToXmlLineMarkerProvider.createMarkers`（`src/main/kotlin/.../ui/gutter/IbatisJavaToXmlLineMarkerProvider.kt:175-196`）的判定链是
  `PsiIdentifier` → `PsiReferenceExpression` → `PsiMethodCallExpression` → **方法名 ∈ `STATEMENT_ENTRY_METHODS`** → **首参是 String 字面量**。
  调用行的 `qryOpGuideModelByName` 不在入口方法清单里，**首参也不是语句 id**，整条链在第一道门就返回 null。
- 全仓唯一处理「调用点」的 gutter 逻辑是 JPA 侧的 `ConvertToSqlAction.tryRepositoryCallSiteFallback`（`:586`，边界声明在 `:582`），并且 KDoc 里**显式写死了这条边界**：

  > 「**边界（KDoc 文档化）**：gutter 图标不做调用点反查（声明↔调用反查需全文件扫描/索引缓存，与 gutter 快速路径性能红线冲突）——调用点预览仅通过本动作/快捷键触发」

  本次正是要**有条件地推翻**这条边界：把「调用点反查」限定在「被调方法体」这一局部 PSI 子树内（不是全文件、不是全项目），并把成本用缓存摊掉。§五.4 给出预算与读数口径。

### 2.3 语句 id 解析口径（复用面的事实核验）

用户形态 `cQOpGuideModelByName@basemng.qOpGuideModelByName` 走的是 `ns.id` 分支：

`IbatisXmlStatementTargets.lookupStatementAnchors`（`:184-215`）取**最后一个点**切分（`:196-200`）→ `namespace = cQOpGuideModelByName@basemng`、`id = qOpGuideModelByName` → `SqlMapNamespaceIndex.getSqlMapFilesByNamespace` → 再按 PSI 校验 `rootTag.namespace` 与 `id` 属性值。

`@basemng` 只是 namespace 字符串的一部分，**没有特殊处理也不需要**——按字符串精确匹配。这条链在定义处已被真机证明可用（现状图标就在），所以 R1 只要「找到那个字面量」即可，**不需要新的解析逻辑**。

---

## 三、现状与代码定位（改动面清单）

| 组件 | 位置 | 职责 | 本次 |
|---|---|---|---|
| `IbatisJavaToXmlLineMarkerProvider` | `ui/gutter/IbatisJavaToXmlLineMarkerProvider.kt` | 定义处：字面量锚 → 跳转箭头 + 预览图标 | 不动（仅抽公共工具） |
| `IbatisStatementPreview` | `ui/gutter/IbatisStatementPreview.kt` | 语句 → `PreviewResult` 的**唯一装配点**（`previewTag` / `previewResolved`） | 复用，不改 |
| `IbatisXmlStatementTargets` | `ui/nav/IbatisXmlStatementTargets.kt` | `ns.id`/裸 id → 语句锚；**三态** `Found/Absent/Unknown`；`STATEMENT_ENTRY_METHODS` 单一事实源 | 复用，不改 |
| `IbatisJavaCallSites` | `ui/gutter/IbatisXmlToJavaLineMarkerProvider.kt` 尾部 | **反方向**（XML → Java 调用点）词索引 + 三态 + 正缓存先例 | 只作**范式**参考，不复用（方向相反） |
| `IbatisXmlRecognizer` | `xml/IbatisXmlRecognizer.kt` | iBatis 工程识别（classpath / 根标签） | 复用做**项目级总门** |
| `SqlSelectionDialog` | `ui/SqlSelectionDialog.kt` | 通用多候选选择弹窗（`SqlSelectionDialog<T>`） | 复用（多条语句时） |
| `SqlPreviewService` | `ui/SqlPreviewService.kt` | `previewAsync` + `showResult`（EDT 守卫 / 后台 ReadAction） | 复用，不改 |
| `GutterGroups` | `ui/gutter/GutterGroups.kt` | provider → 组映射（`mapperXml` 等 6 组） | 加一行 |
| `PluginSettings` / `PluginSettingsPanel(Sections)` | `config/` | 设置项与 UI | 加一个布尔 + 一个勾选框 |
| `MpSqlVisualizerBundle(.properties/_zh.properties)` | `resources/messages/` | 中英文案（**两份都要加**） | 加 3 个 key ×2 |
| `plugin.xml` | `resources/META-INF/plugin.xml` | `codeInsight.lineMarkerProvider` 注册（JAVA） | 加一条注册 |
| `LineMarkerProviderRegistrationTest` | `test/.../ui/gutter/` | 注册门禁表（现 22 行） | 表加 1 行 |
| `IbatisGutterHotPathTest` | `test/.../ui/gutter/` | 源码扫描禁用词表（热路径零 resolve） | 扩面（见 §六 T6） |

---

## 四、数据结构事实

1. **语句身份**：裸 `id` 或 `namespace.id`；namespace 可含 `@`、点号，按**字符串精确比较**（`IbatisXmlStatementTargets:196-205`）。跨 namespace 同名 id 是另一条语句，不得互相认领（`IbatisJavaCallSites.matches` 的教训注释）。
2. **三态不可折叠**：`Found` / `Absent`（查询成功执行且确认没有）/ `Unknown`（dumb、索引重建、PSI 瞬时取不到）。慢趟结果**按趟整体替换**，把 Unknown 当 Absent 会造成「图标粘性缺席」；把 Absent 当 Unknown 会让图标给已删目标续命（两次真机报障的原始教训）。
3. **正缓存键**：`"${project.locationHash}|…"` 前缀（应用级静态容器、项目关闭不清理，防跨工程撞键）；**只在 Absent 时收回**。
4. **入口方法清单**：`IbatisXmlStatementTargets.STATEMENT_ENTRY_METHODS`（`javap` 实测清单的单一事实源），本次不新增、不复制。
5. **gutter 两阶段**：`getLineMarkerInfo`（可见区，逐元素、必须在键盘热路径零 resolve）与 `collectSlowLineMarkers`（全文件慢趟，可 resolve）。本次**只用慢趟**。
6. **平台约束**：`LineMarkerInfo` 锚必须是**叶子元素**，否则 `LineMarker is supposed to be registered for leaf elements`。

---

## 五、设计

### 5.1 核心思路：把「实体类识别」换成「行为判定」

用户否定的是**类型识别**（无注解、命名不可靠）。但 R1 真正需要的不是「这个类是不是实体」，而是「这个调用最终能不能落到一条可预览的语句」。于是判据改为：

> **调用点 C 可出图标 ⟺ `C.resolveMethod()` 得到的方法体里，存在一处 `入口方法("语句id", …)` 且该 id 能解析到真实 `<sqlMap>` 语句。**

这条判据**天然不需要注解、不需要命名规律、不需要实体类概念**：`R2954Entity`、`LocalEntity`、`BusiEntity` 或任何别的类名都一视同仁；反之一个名字叫 `XxxEntity` 但没有 DAO 调用的类不会误出图标（负例判据）。

副产品：同一个机制自动覆盖「薄封装方法」（`qryXxx` 里只转调另一个 `qryYyy` 的情况除外——见 §八 不递归）。

### 5.2 判定链（六段，逐段标成本）

| 段 | 判定 | 成本 | 位置 |
|---|---|---|---|
| **G0** 项目门 | 工程内存在 iBatis 能力（`IbatisXmlRecognizer`；缓存依赖 `ProjectRootModificationTracker`，类路径不变则零查询） | 每工程一次 | 慢趟方法头 |
| **G1** 设置门 | `showGutterIcon` && 组 `mapperXml` && `ibatisXmlEnabled` && **`callSiteSqlPreviewEnabled`（新，默认 false）** | O(1) | 慢趟方法头 |
| **G2** 元素门 | 叶子 `PsiIdentifier` 是 `PsiReferenceExpression.referenceNameElement`；父是 `PsiMethodCallExpression`；**有限定符**（`this.x()` 算，裸 `x()` 不算）；方法名 **∉** `STATEMENT_ENTRY_METHODS`（定义处已由既有 provider 认领，避免双图标） | O(1)，零 resolve | 每元素 |
| **G3** 解析门（慢趟） | `call.resolveMethod()` → 非空；**有方法体**（接口/抽象在此自然淘汰）；`containingFile.virtualFile?.isInLocalFileSystem == true`（排除 jar/库） | 一次 resolve（平台 stub 缓存加持） | 慢趟 |
| **G4** 体内扫描 | 在 `method.body` 内找 `入口方法(首参 String 字面量)`；元素预算 **≤ 2000 个 PSI 元素**（超出即放弃该 callee，记 debug 计数）；收集 `(statementId, ownerNamespace)`，按 id 去重 | 一次子树遍历（命中即收工，不收集全部） | 慢趟 |
| **G5** 存在性 | `IbatisXmlStatementTargets.lookupStatementAnchors(project, id, ownerNamespace)` 三态 | 一次索引查询（`SqlMapNamespaceIndex`） | 慢趟 |

**`ownerNamespace` 必须从 callee 体内的那个 DAO 调用表达式起爬**（`IbatisCallTargets.ownerNamespace(call)`，实现在 `ui/gutter/IbatisStatementPreview.kt:186`），**不是**从调用方起爬——裸 id 的排序偏好与正缓存键都依赖它，这是 `IbatisJavaToXmlLineMarkerProvider:183` 注释里已写死的坑。

### 5.3 缓存三层

| 层 | 内容 | 失效 | 作用 |
|---|---|---|---|
| **L1 趟内 memo** | `HashMap<PsiMethod, List<StmtRef>>`（慢趟局部变量） | 趟结束丢弃 | N 个调用点指向同一 callee ⇒ 只 resolve + 扫描 1 次 |
| **L2 callee 级 CachedValue** | `CachedValuesManager.getCachedValue(method)` → `Result.create(refs, PsiModificationTracker.MODIFICATION_COUNT)` | PSI 任意改动（含改语句 id 字面量） | 跨趟零重算；**负结果也缓存**（空列表=确定没有） |
| **L3 语句级正缓存** | `resolvedCallSiteKeys`（应用级 `ConcurrentHashMap.newKeySet`，键带 `locationHash`） | **只在 `Absent` 时收回** | 索引重建/dumb 窗不摘已确认图标（S2 口径） |

与既有 provider 的差异说明：`IbatisJavaToXmlLineMarkerProvider` 用「正缓存 + 三态」而没有 L2，是因为它每个元素都要查一次索引（O(1) 词条），L2 收益不大；本次的 L2 命中的是**子树遍历**（贵 10~100 倍），必须上。

### 5.4 性能预算（硬指标，实施轮填读数）

| 编号 | 场景 | 预算 | 判据 |
|---|---|---|---|
| **P1** | 非 iBatis 工程（无 `<sqlMap>`） | 增量 **0**（G0 一次缓存查询后直接返回） | 开关开/关同一文件慢趟耗时差 < 1ms |
| **P2** | iBatis 工程，2000 行 / 800 调用点的文件，**首趟** | ≤ 30ms | 对照：同文件关掉本开关 |
| **P3** | 同文件**稳态第二趟**（L2 全命中） | ≤ 5ms | 同上 |
| **P4** | 单 callee 体内 PSI 元素 > 2000 | 放弃并记 debug，不出图标 | 计数日志出现且**不刷屏**（每 callee 一次） |

测量手段：`IbatisXmlStatementTargets.logPerf` 同款 `[gutter-perf]` 日志 + 实施轮的 `HeavyPlatformTestCase` 计时（沿用 `IbatisGutterHotPathTest` 的源码扫描纪律，新增 `getLineMarkerInfo` 面必须仍然「只有 `return null`」）。

### 5.5 交互

- **图标**：复用 `IbatisXmlGutterLineMarkerProvider.SQL_PREVIEW_ICON`（与定义处、XML 语句行同一枚），`GutterIconRenderer.Alignment.CENTER`。
- **tooltip**：
  - 单条：`预览 SQL：qOpGuideModelByName（来自 qryOpGuideModelByName）`
  - 多条：`预览 SQL：共 3 条语句（来自 qryOpGuideModelByName），点击选择`
- **点击**：
  - 单条 → `SqlPreviewService.previewAsync { IbatisStatementPreview.previewResolved(project, id, ns) }` → `showResult`。
  - 多条 → `SqlSelectionDialog<XmlAttributeValue>`（行文本 = `语句id` + 语句标签首行片段），选中后再走同一条 `previewAsync`。
- **锚点行**：方法名 identifier（叶子），所以图标落在**调用行**左侧，与用户截图的期望位置一致。
- **不制造假图标**：`Absent` 一律不出（与「两枚图标同生共死」原则一致）。

### 5.6 开关、注册与文案

- `PluginSettings.State.callSiteSqlPreviewEnabled: Boolean = false`（**默认关**，R2）。
- 设置页位置：`PluginSettingsPanelSections` 中 `ibatisXmlCheck` **之后**一行（同一语义族），并进 `isModified` / `apply` / `reset` 三处。
- 文案（两份 properties 都要加）：
  - `settings.callSitePreview`（zh）「在调用处也显示预览图标（上一层）」
  - `settings.callSitePreview.tip`（zh）「开启后，调用方里的 `entity.qryXxx(...)` 这类调用行也会出 SQL 预览图标：插件解析被调方法的方法体，找到其中按语句 id 的 DAO 调用再预览。默认关闭——反查要多做一次方法解析；一个方法里含多条语句时图标含义不唯一（点击会让你选）。」
  - `gutter.callSitePreview.tooltip` / `gutter.callSitePreview.tooltip.multi` / `gutter.callSitePreview.accessible.name`
- `GutterGroups.PROVIDER_GROUP`：`"IbatisCallSitePreviewLineMarkerProvider" to "mapperXml"`（语义同源：都是 iBatis 语句）。
- `plugin.xml`：`language="JAVA"`，注册位置紧跟 `IbatisJavaToXmlLineMarkerProvider` **之后**（不改既有图标左右顺序，`MapperPreviewProviderOrderGuardTest` 不动）。
- 竞品让位门：**不走** `MyBatisCompetitorGate`（竞品无 iBatis 能力，理由同 `IbatisJavaToXmlLineMarkerProvider` 类头）。

### 5.7 为什么不用「反向词索引」实现

`IbatisJavaCallSites` 是「语句 id → 找调用点」，用词索引扫全项目字符串。本需求方向相反（调用点 → 找语句），且**调用方的方法名与语句 id 之间没有任何词面关系**（`qryOpGuideModelByName` vs `qOpGuideModelByName`，还隔着 `@basemng`）。用词索引只能靠猜名字，误报面不可控。故必须走 PSI resolve + 局部子树扫描。

### 5.8 实施契约（多车道共用的唯一签名源）

> 并行车道各自独立编译，跨车道编译错误只在合流点暴露——所以签名、类名、键名**先在这里定死**，任何车道不得自行改名。改动本节的字段即视为契约变更，必须三车道同步。

```kotlin
// 文件：src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/IbatisCallSiteTargets.kt（新建，纯逻辑层）
package cn.song.mybatisplus.visualizer.ui.gutter

internal object IbatisCallSiteTargets {

    /** callee 体内找到的一处语句引用。 */
    internal data class StmtRef(
        val statementId: String,
        val ownerNamespace: String?,
        val call: PsiMethodCallExpression,
    )

    /** G2 元素门：元素 → 候选调用表达式；不是候选返回 null（零 resolve、零遍历）。 */
    fun candidateCall(element: PsiElement): PsiMethodCallExpression?

    /** G4 体内扫描：按 `statementId` 去重；预算耗尽或非本地方法返回空列表。 */
    fun scanStatements(method: PsiMethod): List<StmtRef>

    /** 单 callee 体的 PSI 元素预算（P4 判据用，测试断言此常量）。 */
    const val MAX_BODY_ELEMENTS: Int = 2000
}
```

```kotlin
// 文件：src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/IbatisCallSitePreviewLineMarkerProvider.kt（新建）
class IbatisCallSitePreviewLineMarkerProvider : LineMarkerProvider {

    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? = null   // 只有这一行

    override fun collectSlowLineMarkers(
        elements: MutableList<out PsiElement>,
        result: MutableCollection<in LineMarkerInfo<*>>,
    )

    companion object {
        /** L3 正缓存（应用级；键见 cacheKey）。 */
        internal val resolvedCallSiteKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** 键＝`locationHash|statementId@ownerNamespace`（与既有 cacheKey 同口径）。 */
        internal fun cacheKey(project: Project, statementId: String, ownerNamespace: String?): String

        /** 测试缝：dumb 判定（生产＝`DumbService.isDumb`）。 */
        internal var isDumbProvider: (Project) -> Boolean

        /** 测试缝：G0 项目门（生产＝`IbatisXmlRecognizer` 判定，按 `ProjectRootModificationTracker` 缓存）。 */
        internal var projectHasIbatisProvider: (Project) -> Boolean

        internal fun resetForTest()
    }
}
```

| 契约项 | 定值 | 谁消费 |
|---|---|---|
| 设置字段 | `PluginSettings.State.callSiteSqlPreviewEnabled: Boolean = false` | T5 写、T1 读 |
| 设置 UI 变量 | `callSiteSqlPreviewCheck: JBCheckBox` | T5 |
| bundle 键 | `settings.callSitePreview`、`settings.callSitePreview.tip`、`gutter.callSitePreview.tooltip`、`gutter.callSitePreview.tooltip.multi`、`gutter.callSitePreview.accessible.name` | T5 写、T1/T4 读 |
| 分组登记 | `"IbatisCallSitePreviewLineMarkerProvider" to "mapperXml"` | T1 |
| 注册 FQN | `cn.song.mybatisplus.visualizer.ui.gutter.IbatisCallSitePreviewLineMarkerProvider`，`language="JAVA"`，紧跟 `IbatisJavaToXmlLineMarkerProvider` | T1 |
| 图标常量 | `IbatisXmlGutterLineMarkerProvider.SQL_PREVIEW_ICON`（复用，不新建图标） | T4 |
| 预览入口 | `IbatisStatementPreview.previewResolved(project, statementId, ownerNamespace)` | T4 |
| 多候选弹窗 | `SqlSelectionDialog<XmlAttributeValue>(project, candidates, rows) { … }` | T4 |
| 缓存依赖 | `PsiModificationTracker.MODIFICATION_COUNT` | T3 |

---

## 六、实施步骤

### T1 新 provider 骨架与注册（约 0.5 天）

- 新增 `ui/gutter/IbatisCallSitePreviewLineMarkerProvider.kt`：
  - `getLineMarkerInfo(element) = null`（**只有这一行**，守卫扫描面）。
  - `collectSlowLineMarkers`：G0/G1 门 → 逐元素 `createMarkers`。
- `plugin.xml` 注册 + `GutterGroups` 一行 + `LineMarkerProviderRegistrationTest` 表加一行（22 → 23）。
- 验收：`LineMarkerProviderRegistrationTest` 全绿；`GutterGroupsTest` 全绿；注册摘掉时用例**恰红**（反向自证）。

### T2 判定链 G2–G4（约 1 天）

- 新增 `ui/gutter/IbatisCallSiteTargets.kt`（纯逻辑，可单测）：
  - `isCandidate(call): Boolean`（G2）
  - `resolveStatements(method): List<StmtRef>`（G4，含 2000 元素预算、去重、命中即收工）
  - `StmtRef(statementId, ownerNamespace, callExpression)`
- 判据只用 `PsiMethodCallExpression` / `PsiLiteralExpression` / `STATEMENT_ENTRY_METHODS`，**不引入任何注解或命名规则**（R4）。
- 验收：单测覆盖「同文件两类 / 跨文件 / 无注解 / 继承链任意 / 库方法 / 接口方法 / 递归 / 裸调用」。

### T3 三态 + 三层缓存（约 1 天）

- `resolvedCallSiteKeys`（L3）+ `CachedValuesManager`（L2）+ 趟内 memo（L1）。
- 三态分支照 `IbatisJavaToXmlLineMarkerProvider.createMarkers` ①~④ 逐条对齐（dumb 窗：**不产出**，与定义处的「乐观产出」刻意不同——resolve 在 dumb 窗不可靠，乐观产出会指向错方法；此差异写进 KDoc）。
- 验收：`IbatisCallSiteFailBranchGuardTest`（dumb / Unknown / Absent 三态各一例 + 正缓存收回一例）。

### T4 图标、tooltip、点击（约 0.5 天）

- `buildMarkers` + `CallSitePreviewHandler`（单条）+ 多条走 `SqlSelectionDialog`。
- 验收：点击产物与定义处**逐字节同源**（同一 `previewResolved` 入口，用例断言 `PreviewResult` 的 sql 文本相等）。

### T5 设置项与文案（约 0.5 天）

- `PluginSettings` 字段 + `PluginSettingsPanel` 勾选框（`isModified`/`apply`/`reset` 三处）+ Sections 布局 + 中英双份 properties。
- 验收：默认关（新装状态 `false`）；关→开→关切换后 `DaemonCodeAnalyzer.restart` 生效（沿用既有 gutter 开关的刷新链路）；`BundleKeyParityTest`（若存在）中英键对齐。

### T6 守卫扩面（约 0.5 天）

- `IbatisGutterHotPathTest`：新增对 `IbatisCallSitePreviewLineMarkerProvider.getLineMarkerInfo` 的扫描面（禁用词表原样：`JavaPsiFacade`/`findClass`/`GlobalSearchScope`/`PsiSearchHelper`/`.resolve(`/`PsiReference`/`findUsages`/`PsiTreeUtil`）。
  - **注意**：本 provider 的**慢趟** `createMarkers` 合法使用 `.resolve(` 与 `PsiTreeUtil`，因此扫描面**只含 `getLineMarkerInfo`**，不能整文件扫——这一点必须写进测试 KDoc，否则下一个人会把慢趟也算进去导致必红。
- `GutterProviderSingleLookupGuardTest`（若按 provider 计数）：登记新 provider 的「单次查找」形态。
- 验收：反向自证——在 `getLineMarkerInfo` 里塞一次 `.resolve(` ⇒ 恰红；还原 ⇒ 绿。

### T7 用例矩阵与读数（约 1 天）

- 正向 A1–A6、反向 N1–N8、性能 P1–P4（§七）。
- 实施轮填读数表（见 §七.3 空表）。

### 6.1 工作量与车道切分（定案后）

| 车道 | 内容 | 预计 | 文件白名单（只有这些文件可碰） |
|---|---|---|---|
| **A 实现** | T1 + T3 + T4 | 2 天 | `ui/gutter/IbatisCallSitePreviewLineMarkerProvider.kt`（新建）、`resources/META-INF/plugin.xml`、`ui/gutter/GutterGroups.kt`、`test/.../ui/gutter/LineMarkerProviderRegistrationTest.kt` |
| **B 判据层** | T2 | 1 天 | `ui/gutter/IbatisCallSiteTargets.kt`（新建）、`test/.../ui/gutter/IbatisCallSiteTargetsTest.kt`（新建） |
| **C 设置/守卫/用例** | T5 + T6 + T7 | 1.5 天 | `config/PluginSettings.kt`、`config/PluginSettingsPanel.kt`、`config/PluginSettingsPanelSections.kt`、`resources/messages/MpSqlVisualizerBundle.properties`、`resources/messages/MpSqlVisualizerBundle_zh.properties`、`test/.../ui/gutter/IbatisGutterHotPathTest.kt`、`test/.../ui/gutter/IbatisCallSitePreviewLineMarkerProviderTest.kt`（新建） |
| 合计 | 7 步 | **约 4.5 天**（三车道并行 ≈ 2 天墙钟） | — |

合流顺序：**B → A → C**（C 的用例引用 A 的 provider 类与 B 的常量，最后进；B 与 A 无文件交集，谁先都可）。

---

## 七、验收用例

### 7.1 正向（图标 + 产物）

| 编号 | 语料 | 期望 |
|---|---|---|
| **A1** | 用户截图 1 形态（同文件两个 top-level 类）：`R2954AoImp` 调 `r2954Entity.qryOpGuideModelByName(uInQModel)`，entity 体里 `baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in)` | 调用行 **1 枚**；DAO 行 **1 枚**；文件共 **2 枚**（不重复、不吞并） |
| **A2** | 用户截图 2 形态（跨文件 + `@Override sOpGuideQry`） | 调用方文件 **1 枚**、entity 文件 **1 枚** |
| **A3** | 点击 A1 的调用行图标 | 预览 SQL 含 `FROM bs_OpGuideModel_bict`、`WHERE MODEL_NAME=#MODEL_NAME#`（参数渲染），与点击 DAO 行图标的产物**逐字节相等** |
| **A4** | 语句 id 为裸 id（无点号）+ 两个 namespace 都有同名 id | 按 `ownerNamespace` 偏好命中本 namespace（与定义处同口径） |
| **A5** | callee 体内 3 条不同语句 | 1 枚图标；点击弹 `SqlSelectionDialog` 3 行；选第 2 条 → 预览第 2 条 |
| **A6** | callee 在 `interface` 上（无方法体）/ 在 jar 里 | 0 枚图标、零异常（G3 自然淘汰） |

### 7.2 反向（负例，防空绿）

| 编号 | 语料 | 期望 |
|---|---|---|
| **N1** | 开关 `callSiteSqlPreviewEnabled = false`（默认） | 调用行 **0 枚**；其余图标与改动前逐枚相同 |
| **N2** | 调用普通业务方法（体内无 DAO 调用） | 0 枚 |
| **N3** | 类名/方法名刻意像实体（`FooEntity.qryXxx` 但体内无 DAO 调用） | 0 枚（钉死「不靠命名」） |
| **N4** | 无注解的普通 POJO 调 `baseDao.queryForObject` | **出**图标（钉死「不靠注解」，与 N3 成对） |
| **N5** | 非 iBatis 工程（无 `<sqlMap>`） | 全文件 0 枚，G0 早退（P1 读数支撑） |
| **N6** | 裸调用 `qryOpGuideModelByName(x)`（无限定符） | 0 枚（§八 边界） |
| **N7** | 语句 id 被改名 / 语句被删 | 下一趟图标消失（L3 收回，不续命） |
| **N8** | dumb 窗（工程刚打开） | 不产出、不崩、不写缓存；smart 后出图标 |

### 7.3 性能读数（实施轮填）

| 编号 | 场景 | 预算 | 实测 | 结论 |
|---|---|---|---|---|
| P1 | 非 iBatis 工程开关前后慢趟 | 差 < 1ms | on=62µs / off=72µs，diff=−9µs（同机同进程，预热后两趟对照） | **达标**（差值 < 1ms；G0 早退，开关不改变慢趟成本） |
| P2 | 2000 行 / 800 调用点首趟 | ≤ 30ms | **738ms**（800 调用点、冷缓存首趟，markers=800/800） | **超标**（≈24.6×；成因＝每调用点一次 `resolveMethod()`，L1 只省重复扫描不省 resolve；按 D5 下轮加「文件调用点数上限」Registry 门） |
| P3 | 同文件稳态第二趟 | ≤ 5ms | **52ms**（同文件第二趟，markers=800/800） | **超标**（≈10.4×；L2 只省子树扫描，800 次 resolve 仍在；与 P2 同解） |
| P4 | callee 体 > 2000 元素 | 放弃 + 一次 debug 日志 | 3000 元素体：`scanStatements` 返回空列表、不抛异常（`MAX_BODY_ELEMENTS=2000`） | **部分达标**：放弃 + 不抛已证；「一次 debug 日志」实现面未加（不在本车道白名单），记未验 |
| **P5** | 单文件候选调用数 > 400（密度门，2026-12-09 收口补） | 整趟放弃 + 一次 debug 日志（每「文件+候选数+阈值」一条） | 阈值＝1、夹具 2 个候选 ⇒ 0 枚；阈值＝2 ⇒ 1 枚（`>` 不是 `>=`）；阈值＝0 ⇒ 关闭门照常产出。`IbatisCallSitePreviewGateTest` 三例钉住 | **达标（门自身）**；**P2/P3 的 738ms/52ms 由此门兜住**——但代价是「病态大文件整文件无图标」，属 D5 定案时接受的取舍 |

> **⚠️ 测量口径修正（2026-12-09 19:00，见 [T-CallSitePerf](20261209-1850-T-CallSitePerf-调用处预览反查性能优化-开发计划.md) §7.2）**：
> 本表 P2/P3 的 738ms / 52ms **把 `PsiTreeUtil.collectElements` 的 PSI 物化成本算进了整趟**（真实慢趟里元素表由平台提供）。
> 同语料同 provider、元素表预先备好的基线是 **114.6ms / 45.8ms**；本表数值只能当「含收集成本」的旧口径。
> 优化后的真实读数为 76.3ms / 10.5ms，密度门默认值已由 400 上调到 2000。
>
> **P2/P3 超标的处理结论**：不改判定链（`resolveMethod()` 是唯一可靠判据），改为**密度门 + Registry 可调**
> （`sqlvis.gutter.callSiteMaxCandidates`，默认 400）。400 的取值依据＝实测每调用点 ≈0.9ms，400 × 0.9ms ≈ 360ms
> 上限仍在「可感知」区间，故真实工程里横切的 2000 行/800 调用点文件会整趟让位；普通业务文件（<400 调用点）
> 首趟 ≈ 候选数 × 0.9ms，实测口径见 P2。后续若要把上限提回 800+，正解是「offset 级 resolve 结果缓存」
> 或「反查索引」，另册立项（不在本计划内）。

### 7.4 真机验收（必须做，不能只跑单测）

1. 用用户截图形态建 demo 工程（两个类 + `sqlMap` XML，namespace 含 `@basemng`），开开关 → 调用行出图标、点击出 SQL。
2. 关开关 → 图标消失、行为回到现状。
3. 在真实大文件（≥ 2000 行）里滚动，确认无卡顿、无 IDEA 性能警告（`Plugin … is causing slow`）。
4. `idea.log` 里 `[gutter-perf]` 无异常刷屏。

---

## 八、不做什么

1. **不做实体类识别**（无注解推断、命名后缀推断、继承链白名单）——用户已明确否定，且行为判定已足够（N3/N4 成对钉住）。
2. **不做递归多层**：只反查**一层**（调用方 → 被调方法体）。`a() → b() → baseDao` 时只在 `a` 里调 `b` 的那行不出图标（`b` 内的 DAO 行仍有）。理由：多层要全文件/跨文件图上搜索，成本不可控且图标会撒满调用链。
3. **不做无限定符调用**（裸 `qryXxx(x)`，含同类内直调）：候选面暴涨、噪声大，且用户形态是跨对象调用。
4. **不改默认行为**：开关默认 `false`，关闭时零差异（N1 钉住）。
5. **不接管既有定义处锚点**：方法名 ∈ `STATEMENT_ENTRY_METHODS` 的调用一律跳过（G2），避免与 `IbatisJavaToXmlLineMarkerProvider` 双图标。
6. **不做 Kotlin 侧**（`kotlin-optional.xml` 另册）：Kotlin 的 `KtCallExpression` 形态与 resolve 链不同，本次只做 Java。
7. **不做方法引用**（`this::qryXxx`）与 lambda 传参形态：没有调用表达式，无锚点。
8. **不覆盖 MyBatis mapper 接口调用点 / JPA Repository 调用点**（P1/P2，见 §九 D3）。

---

## 九、风险与待决

### 9.1 风险

| 编号 | 风险 | 影响 | 缓解 |
|---|---|---|---|
| **R-1** | 每元素 `resolveMethod()` 在大文件里超预算 | 输入卡顿、性能警告 | 三道门收窄 + L1/L2 缓存 + P2/P3 读数硬门槛；超标则加「文件调用点数 > N 直接放弃」的兜底门（登记为 P4 之后的开关项）。**已实测证实（2026-12-09）：P2 738ms / P3 52ms，均超预算 ⇒ 兜底门进入下一轮候选（D5 预留，本轮不加）** |
| **R-2** | 误报面：调到一个「体内恰好有 DAO 调用」的公共方法（如 `saveAll()`） | 图标指向用户没预期的语句 | 默认关 + tooltip 标注来源方法名 + 多条弹选择；误报可一键关掉整项 |
| **R-3** | 与既有 provider 双图标 | 视觉噪音 | G2 的方法名互斥 + A1 的「文件共 2 枚」用例钉住 |
| **R-4** | dumb 窗不产出被误读为「功能坏了」 | 首开几秒无图标 | KDoc 写明差异（定义处乐观、调用处不乐观）并给理由；N8 用例固定语义 |
| **R-5** | `IbatisGutterHotPathTest` 扩面写错（整文件扫） | 守卫必红/失去意义 | T6 明确「只扫 `getLineMarkerInfo`」，并做反向自证。**已消解（2026-12-09 实测）：只扫 `getLineMarkerInfo` + 提取器适配表达式体 `= null`；反向自证塞 `.resolve(` → 恰红、还原 → 绿；慢趟（`collectSlowLineMarkers`/`createMarkers`）不纳入扫描面（KDoc 已写明）** |
| **R-6** | L2 缓存键漏了 XML 侧改动 | 语句删了图标不消失 | L2 依赖 `PsiModificationTracker.MODIFICATION_COUNT`（XML 也是 PSI，天然覆盖）+ L3 Absent 收回 + N7 用例。**已消解（2026-12-09 实测）：N7 Absent → 下一趟 0 枚 + L3 键收回；删 `resolvedCallSiteKeys.remove(key)` → 缓存断言恰红** |

### 9.2 决策点（**已定案 2026-12-09 16:22，全按推荐**）

| 编号 | 问题 | 定案 | 理由 | 落地约束 |
|---|---|---|---|---|
| **D1** | callee 体内多条语句时：出图标 + 点击弹选择，还是不出图标？ | **出图标 + 点击弹 `SqlSelectionDialog`** | 「有的方法有图标、有的没有」比「点开要选一下」更难理解；「点开不空」原则不破 | A5 用例固定为「1 枚图标 + 3 行候选 + 选中第 2 条预览第 2 条」；`Absent` 仍一律不出 |
| **D2** | 反查深度 | **只反查 1 层** | 多层要跨文件找调用方，成本不可控且图标沿链撒满；用户诉求是「最开始处能预览」 | 深度写死为常量 1，不暴露配置；§八.2 边界不变 |
| **D3** | 是否顺带覆盖 MyBatis mapper 调用点 / JPA Repository 调用点 | **本次只做 iBatis 字符串 id 通道** | 三条通道解析链各不相同（`MapperXmlStatementResolver` / `tryRepositoryCallSiteFallback`），验收面各翻一倍 | 判据层做成通用 seam（`IbatisCallSiteTargets` 只依赖 `PsiMethod`，不依赖 iBatis 类型），另册可复用；MyBatis/JPA 两册各约 1 天 |
| **D4** | 设置项粒度 | **一个总开关 `callSiteSqlPreviewEnabled`（默认 false）** | 设置页已有 6 个分组 + 多个单项开关，再拆三通道是噪音 | 不新增按通道子开关；`GutterGroups` 归 `mapperXml` 组（不再加组） |
| **D5**（追加） | 是否加「文件调用点数上限」兜底门 | **本次不加**，先用 P2/P3 读数说话 | 上限门会让「大文件里突然没图标」变成不可解释的行为 | 若实施轮 P2/P3 超标，再加 Registry 开关（默认保持现状），不改设置项 |

### 9.3 待取证

- 用户真实工程里 callee 体平均大小（决定 P4 的 2000 元素预算是否合适）。
- 用户实际文件规模（决定是否需要「文件调用点数上限」兜底门）——**D5 已定：本次不加，读数超标再加 Registry 开关**。
- 用户是否也用 MyBatis mapper（若是，D3 的优先级要上调）。

---

## 变更记录

| 日期 | 内容 |
|---|---|
| 2026-12-09 16:14 | 立项：用户反馈「调用处（上一层）要能预览 SQL」；完成现状定位（`IbatisJavaToXmlLineMarkerProvider` 锚在字面量、`ConvertToSqlAction` KDoc 显式排除 gutter 调用点反查）、判据设计（行为判定取代实体类识别）、成本与缓存方案、用例矩阵与性能预算。待拍板 D1–D4 后进入实施。 |
| 2026-12-09 18:20 | **三车道实施完成并合流入 `lane/callsite-preview-integration`**（B 判据层 `6dfe52cd3` → A provider `b6e6e93ad` → C1 设置 `a0364c62a` → C2 用例矩阵 `f2b172ae7`+`ed8f991ca`）。定向 71 例全绿。**实测发现 P2/P3 超标 24.6×/10.4×**，按 D5 收口：新增 **P5 密度门**（Registry `sqlvis.gutter.callSiteMaxCandidates` 默认 400，候选数超限整趟放弃，0＝关闭）3 例钉住边界；P4 补「每方法一条 debug 日志」。未合 master、未 push；真机滚动（§7.4）未验。 |
| 2026-12-09 16:24 | **D1–D5 全部定案（按推荐）**：多条语句出图标 + 弹选择 / 深度 1 层 / 本次只做 iBatis / 单总开关 / 不加调用点数上限门。补 §5.8 实施契约（类名、签名、设置字段、bundle 键、注册 FQN 定死）与 §6.1 车道切分（A 实现 / B 判据层 / C 设置守卫用例，合流序 B→A→C，约 4.5 人日）。 |
