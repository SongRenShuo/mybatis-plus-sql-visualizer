# T-RawWrapperEntity：裸 `QueryWrapper`（声明无泛型）导致实体解析不到、预览无 SQL

- **立项日**：2026-12-14 12:00（Asia/Shanghai）
- **基线**：master `8887fdb69`
- **分支**：`lane/feedback-20261214-plans`（本册只立项，未实施）
- **来源**：站内需求池 **FR-0055**（Bug，提交人 `javalover123`，IDE 2026.2，插件 v2026.12.11，提交时间 2026-12-14 10:25 Asia/Shanghai）
- **现状状态**：站内已被 admin 以 reason `Merged to FR-0051` 合并（2026-12-14 11:10）。本册论证：**合并方向对，但按「已修复」关单过宽**（见 §四）。

## 一、用户原话

> 部分情况，点击 QueryWrapper 左侧 SQL预览图标，提示 "未在光标处找到可预览的 SQL 源"
> 不知道是不是因为 方法参数带泛型，实际创建的 QueryWrapper 没泛型。

```java
QueryWrapper queryWrapper = new QueryWrapper();
queryWrapper.le("pr.date", date);
mapper.search(queryWrapper);

List<Map> search(@Param(Constants.WRAPPER) QueryWrapper<XxEntity> wrapper);
```

提示文案 = bundle key `action.notFound.message`（`MpSqlVisualizerBundle_zh.properties:37`）。

## 二、结论

**部分成立**：对用户所报的 v2026.12.11 成立；对当前 master `8887fdb69` **症状已被修掉**（不再报「未找到 SQL 源」），只剩能力缺口。

- **他猜对了方向**：方法形参上的 `QueryWrapper<XxEntity>` **从来没被读过**。
- 断点不在类型判定（裸类型照样出图标），在**实体解析**。

## 三、取证（探针实跑，LightPlatform 夹具，真实 PSI 链路）

### 3.1 解析链

```
gutter 图标  SqlGutterLineMarkerProvider.kt:104（detectWrapperTypeDeep != null）
 └─ :158 previewSource() → SqlPreviewService.preview (:314 → :336 previewInternal)
      └─ :405-408 WrapperLocator.locateWithTable
           └─ WrapperLocator.kt:139 findWrapperVariable → :1297 buildChain
                ├─ :1307 wrapperType            （只看类名，不看泛型实参）
                ├─ :1316 entityInfoFromType(variable.type)   ← 泛型实参在这里被读
                └─ :1326-1329 table = resolveTableInfo(...)
      └─ :410-440 table == null 分支（D331 后：返回带 warning 的空结果）
           └─ 修复前（de27706f2^）此处是 return null ⇒ :2524-2532 弹 action.notFound.message
```

```kotlin
// psi/WrapperLocator.kt:2589  裸类型 parameters 为空 ⇒ 返回 null to null
private fun entityInfoFromType(type: PsiType?): Pair<PsiClass?, String?> {
    val classType = type as? PsiClassType ?: return null to null
    val param = classType.parameters.firstOrNull() as? PsiClassType
    return param?.resolve() to param?.className
}

// psi/WrapperLocator.kt:1316-1321  裸 QueryWrapper 时 detectWrapperType != null ⇒ 整段兜底被跳过
var (entityClass, typeArgName) = entityInfoFromType(variable.type)
if (entityClass == null && typeArgName == null && detectWrapperType(variable.type) == null) {
    val (initEntity, initTypeArg) = entityInfoFromInitializerChain(variable.initializer)
    ...
}
```

`resolveEntityClass` 只出现在工厂路径（`:466/:693/:694`）；`consumptionOf/consumerCallOf`（`:1530/:1584`）只取方法名与实参位置，**不读形参类型**。

### 3.2 探针读数（五形态，`WrapperAnchorDetector → WrapperLocator.locateWithTable → SqlPreviewService.preview`）

| 夹具 | 图标 | located | table | preview |
|---|---|---|---|---|
| A 用户原形：裸变量 + `@Param(Constants.WRAPPER) QueryWrapper<XxEntity> wrapper` | ✅ | ✅ | null | 非 null，`sql=''`，warning=「⚠ Wrapper 链未携带实体类型：无法推断表名…（给 Wrapper 补上实体泛型）」 |
| B 裸变量 + 裸形参 | ✅ | ✅ | null | 同 A |
| C `QueryWrapper<XxEntity> qw = new QueryWrapper<>()` | ✅ | ✅ | `xx_entity` | `SELECT code, date FROM xx_entity WHERE pr.date <= ?` |
| E `QueryWrapper qw = new QueryWrapper<XxEntity>()`（声明裸、构造带泛型） | ✅ | ✅ | **null** | 同 A（`:1317` 那道门挡住兜底） |
| D mapper 形参 `wrapper` 锚点 | ❌ 无图标 | — | — | 设计如此（T-MapperPreviewDedup） |

另：既有守卫 `InCollectionLiteralExpandGuardTest` **17 tests / 0 failures / 0 errors** 全绿。

⇒ **「未在光标处找到可预览的 SQL 源」在 master 上已不复现**（`de27706f2` = D331 把静默 `return null` 换成可见 warning）。用户看到的是旧版行为。

## 四、与 FR-0051 的关系

- **同一根因**：都落在 `WrapperLocator.kt:1316` 这同一个泛型解析点。FR-0051 计划册 §4.2 的「次因 R2：raw wrapper 的实体缺失被静默吞掉」就是本条；`de27706f2` 一次提交同时修了主因（in 集合字面量）与次因（静默 null）。
- **但触发面不同**：FR-0051 是「预览出来了、该条件为空」；本条是「入口直接找不到 SQL 源」（只有次因，发生在修复前构建）。
- **合并过宽**：按「已修复」关单会掩盖一个**仍然成立**的诉求 —— 用户希望点图标能看到 SQL，而实体回推（D331-D3 / T4）**没有实现**。

**建议**：合并保留（同一根因），但回帖写清三件事：① 文案误导已修，现在给可见警示；② 仍不出 SQL 的原因与临时解（补实体泛型，warning 里已给写法）；③ **实体回推另立单跟踪 T4**，别让本条原始诉求随 FR-0051 一起消失。

## 五、方案

### P0（一行，零风险）：放宽 `:1317` 那道门
声明类型无泛型实参（`(variable.type as? PsiClassType)?.parameters.isNullOrEmpty() == true`）时也走 `entityInfoFromInitializerChain`。修好 E 形态（`QueryWrapper qw = new QueryWrapper<User>()`），解析成功即出真 SQL，**不涉及降级**。

### P1（本条根修 = D331-D3 / T4 实体回推）
`buildChain` 里 `table == null` 时，取消费调用（`consumerCallOf`）实参位置的**形参类型** `QueryWrapper<X>` → `entityInfoFromType(形参类型)`。这正是用户那行 `@Param(Constants.WRAPPER) QueryWrapper<XxEntity> wrapper` 的价值所在。

### 红线
- P1 推断成功时必须在结果里标明「实体取自方法形参」（可解释性，别让用户以为是自己写的泛型）；
- 仍推不出时**保留** `SqlPreviewService.kt:427-439` 的 warning，**不要**退回 `return null`（L164 同族教训：临时/推断不到 ≠ 真的没有）。

## 六、待拍板

| # | 决策点 | 建议 |
|---|---|---|
| G1 | P0 单独提交还是与 P1 同车道 | 同车道、**两次提交**（P0 可先发版，P1 要改契约） |
| G2 | 是否把 FR-0055 从 FR-0051 拆回独立单跟踪 T4 | 拆。合并保留但另立 T4 跟踪实体回推 |
| G3 | 严重度 | 原文案 **4 低**（已被 `de27706f2` 修掉）；剩余能力缺口 **3 中**（命中面窄，但挡住整条预览路径） |

## 七、验收口径

- **E1**（P0）：夹具 E `QueryWrapper qw = new QueryWrapper<XxEntity>()` ⇒ `table` 非 null、产出真 SQL（修前红）。
- **E2**（P1）：夹具 A（用户原形）⇒ 产出真 SQL，且结果标注「实体取自方法形参」；warning 清空。
- **E3**（红线）：完全推不出实体时，仍返回带 warning 的空结果，**不**返回 null（`InCollectionLiteralExpandGuardTest:342` 的非 wrapper 契约不动）。
- **反向探针**：① 摘掉 P0 的门放宽 ⇒ E1 恰红；② 摘掉形参回推 ⇒ E2 恰红；③ 把 warning 分支改回 `return null` ⇒ E3 恰红。

## 八、影响面（需同步改契约）

- `converter/InCollectionLiteralExpandGuardTest`（`:286/:298` 现断言 `sql=""`+warning，P1 后会变「有表」，必须按新契约改写；`:342` 不动）
- `psi/WrapperLocatorTest`、`psi/InLiteralPreviewProbeTest`、`psi/WrapperAnchorDetectorTest`
- `psi/WrapperRealWorldDemoPreviewTest`、`psi/CustomWrapperServicePreviewTest`、`psi/WrapperCacheTest`（`table` 从 null 变非 null 会影响缓存签名与产物）

## 九、不在范围

- `@Param(Constants.WRAPPER)` 的常量求值（D325 / `ee17e1084` 已修；探针确认与本条断点无关，本条点的是**变量声明侧**，该链不读 `@Param`）；
- mapper 形参上出图标（T-MapperPreviewDedup 有意为之）；
- `v2026.12.11` 旧构建回放。

## 十、实施记录（2026-12-14 14:05，集成分支）

**车道**：`lane/fr55-raw-wrapper`，两提交 `--no-ff` 合入，零冲突。

| 提交 | 内容 |
|---|---|
| `b89220baa` | **P0**：`WrapperLocator.kt:1316-1332` 门放宽——`declaredWithoutTypeArg`（`parameters.isNullOrEmpty()`）时也走 `entityInfoFromInitializerChain`，修好夹具 E |
| `59b9fad7a` | **P1**：实体取不到时从消费调用实参位置的**形参类型**回推（`consumedParamEntity` / `ParamEntityHit` / `:1395-1409` 收集、`:1485-1509` 收口），实体冲突不猜；`WrapperEntityOrigin` 一路透到面板 meta 行（`panel.meta.entityFromParam(NoLine)` 中英） |

**五形态终态**：A 出真 SQL + `origin=(search, QueryWrapper<XxEntity>, XxEntity, line 11)`；B 仍空 + 可见 warning；C/D 不变；E 出真 SQL。

**一处与计划册预测不符（据实登记）**：§八 预判 `InCollectionLiteralExpandGuardTest:286/:298` 需改契约，**实测不需要**——`:286` 夹具的形参本身是裸 `QueryWrapper`（行 B，无可回推泛型）；`:298` 用自带 `interface Wrapper<T>` + 未代换的 `PsiTypeParameter`，两道门都按设计拒绝，仍 `sql=""` + warning。故一行未改，`:342` 契约不动。P1 的新契约载体是 `RawWrapperEntityBackfillTest` 的 A 与「冲突不猜」两例。

**读数**（我在集成分支复跑）：`RawWrapperEntityBackfillTest` 6、`WrapperLocatorTest` 33 全绿。子代理侧另一轮 9 类全绿 + 三条反向探针（还原旧门+短路 ⇒ 2 红；warning 分支改回 null ⇒ 4 红）。

**遗留（不在本条）**：泛型基类/接口上的 `Wrapper<T>` 仍推不出（不做类型代换，门②按设计拒绝）；mapper `List<X>` 返回类型与 `BaseMapper<T>` 父链未做（T4 后续单）。
