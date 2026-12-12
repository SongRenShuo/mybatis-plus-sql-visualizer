# T-MapParamsWriteWarnings：写预览未透出非阻断降级说明——开发计划

> 任务源：2026-12-12 08:04（UTC+8）用户「单独立项」。
> 来源：`lane/map-params-putall` 子智能体在报告「仍存在的限制」第 1 条中点名：
> `MapParamsWriteConverter` 不吃非阻断 warning，UPDATE/DELETE 预览看不到
> 条件块/循环 put、`putAll` 源不可解析等降级说明；读路径正常。
>
> 这是一个**既有结构性缺口**，不是 `putAll` 修复引入的回归；本次单独立项，不混进
> `lane/map-params-putall` 的合流提交。

---

## 〇、状态

| 项 | 值 |
|---|---|
| 状态 | **已实施并合流**（`072565d8f`，2026-12-12；1 行生产修复 + 3 条测试 + 反向验证） |
| 立项日 | 2026-12-12 |
| 影响面 | `MapParamsWriteConverter`（UPDATE / DELETE 预览） |
| 风险级别 | 低（只补 warning 透出，不改 SQL 生成/条件语义） |

---

## 一、问题

同一份 `MapParamsQueryModel`，读路径和写路径对「非阻断降级说明」的处理不一致：

### 读路径（正确）

`src/main/kotlin/cn/song/mybatisplus/visualizer/converter/jpa/MapParamsConverter.kt:49-55`

```kotlin
if (model.unresolved) {
    return Conversion(null, listOf(model.unresolvedReason ?: "Map 实参的键/值不可静态解析"))
}

val warnings = mutableListOf<String>()
model.unresolvedReason?.let { warnings += it }   // ← 非阻断说明也进 warnings
```

### 写路径（缺失）

`src/main/kotlin/cn/song/mybatisplus/visualizer/converter/jpa/MapParamsWriteConverter.kt:72-98`

```kotlin
if (model.unresolved) {
    return MapParamsConverter.Conversion(
        statement = null,
        warnings = listOf(model.unresolvedReason ?: "Map 参数不可静态解析"),
    )
}

val where = MapParamsConditionBuilder.build(model.whereEntries, table, dialect)
val warnings = where.warnings.toMutableList()
// ← 缺 model.unresolvedReason 的非阻断透出
```

后果：
- `MapParamsQueryLocator` 已经把 `ArgResolver.ResolvedMapLiteral.notes` 并进
  `model.unresolvedReason`（前两档 `putAll` lane 已接好）；
- 读预览（SELECT/COUNT/PAGE）能看到「条件块/循环内 put 未静态还原，条件可能不完整」；
- UPDATE / DELETE 预览看不到，用户会以为条件完整，**实际可能少条件**——这是写路径比读路径更危险的场景（UPDATE/DELETE 缺 WHERE 影响更大）。

---

## 二、修复方案

### 生产改动（1 行 + KDoc）

在 `MapParamsWriteConverter.convert` 的 `warnings` 初始化后补：

```kotlin
val warnings = where.warnings.toMutableList()
model.unresolvedReason?.let { warnings += it }
```

并在类 KDoc 的「降级口径」补一句：非阻断 `unresolvedReason` 与读转换器同口径并入 warnings。

### 测试

在 `src/test/kotlin/cn/song/mybatisplus/visualizer/converter/jpa/MapParamsWriteConverterTest.kt` 增加：

| 编号 | 场景 | 断言 |
|---|---|---|
| WW-1 | DELETE + `unresolved=false` + `unresolvedReason="条件块/循环内 put 未静态还原，条件可能不完整"` | `conversion.warnings` 含该文案，且 `statement` 非 null |
| WW-2 | UPDATE + 同上 | 同上，SET/WHERE 仍正确 |
| WW-3 | `unresolved=true` + reason | 行为不变（仍阻断、statement=null、warnings=reason），防回归 |
| WW-4 | 空 `unresolvedReason` | warnings 不出现空串/重复 |

### 反向验证

- 摘掉新增的 `model.unresolvedReason?.let { warnings += it }` → WW-1/WW-2 必红；
- 还原 → 复绿。

### 回归

- `MapParamsWriteConverterTest`
- `MapParamsConverterTest`
- `MapParamsLocatorTest`
- `MapParamsDemoPipelineTest`
- `MapParamsGenericBaseDemoPipelineTest`
- `MapParamsGenericEntityLocatorTest`
- `SqlPreviewServiceMapParamsTest`
- `MapParamsGutterTest`
- `EnumReachabilityGuardTest`
- `./gradlew testFast`

### 真机（可选但建议）

沙盒打开 `MapParamsJpaServiceImpl.updateByParams`，在条件块/循环 put 的形态下确认 UPDATE 预览红字能看到「条件可能不完整」；DELETE 同验。

---

## 三、不做

- 不改 `MapParamsConditionBuilder` 的 warning 生成逻辑；
- 不改 `MapParamsQueryLocator` 的 notes → `unresolvedReason` 合并逻辑（前两档已定）；
- 不改 UI 渲染通道（`Conversion.warnings` 已有面板红字通道）；
- 不处理跨方法填充（第三档 `T-MapParamsCrossMethod` 独立册）。

---

## 四、验收判据

1. WW-1~WW-4 全绿；WW-1/WW-2 在摘掉修复时必红；
2. 写路径与读路径对同一 `model.unresolvedReason` 的透出口径一致；
3. 定向 9 类全绿，`testFast` 无新增失败；
4. UPDATE/DELETE 预览能显示非阻断 warning，且 `statement` 仍正常生成（不因 warning 阻断 SQL）。

---

## 五、实施记录（2026-12-12）

- 生产改动：`MapParamsWriteConverter.convert` 补
  `model.unresolvedReason?.takeIf { it.isNotBlank() }?.let { warnings += it }`；类 KDoc 补非阻断口径。
- 测试：`MapParamsWriteConverterTest` 新增 WW-1 DELETE / WW-2 UPDATE / WW-3 空白 reason；
  修复前 **16 例 / 2 失败**（DELETE/UPDATE 两条），修复后 **16/0/0**。
- 反向验证：摘掉透出行 → **2 红**；还原 → 复绿。
- 定向 9 类：**130 例 / 0 失败 / 0 跳过**（含写转换器 16、读转换器 30、定位器 25 等）。
- `testFast`（合流态）：**5800 例 / 8 跳过 / 0 失败 / 0 错误**。
- 合流：`2dbdb23eb`（lane）→ `75d92ac50`（merge）→ `072565d8f`（EP 豁免 + 发行说明）。
- CI：首轮 `48961730844` 红在既有 MCP `applicationInitializedListener` 非 dynamic（远端
  `6027e4cd0` 的 run `48960604775` 同红，非本改动引入）；按守卫提示做 restart-only 豁免后，
  最终 run `48963178128` **8/8 success**。

## 六、备注

- 修复点只有一行，但属于「读/写转换器口径分叉」这一类问题；建议后续在
  `Conversion` 工厂或公共基类里收敛「非阻断 reason 自动并入 warnings」，
  避免下一个转换器再漏。可作为本册的后续小项（不计入本次验收）。
