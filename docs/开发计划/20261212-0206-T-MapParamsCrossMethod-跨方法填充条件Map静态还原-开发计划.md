# T-MapParamsCrossMethod：跨方法填充的条件 Map 静态还原——开发计划

> 任务源：2026-12-12 02:03（UTC+8）用户问「仍有限制，能解决掉吗」，02:04「开工」；
> 本册只覆盖**第三档：跨方法填充**。前两档（`putAll` 静态合并、条件/循环 put 的可见 warning）
> 由并行 lane `lane/map-params-putall` 实施，不在本册范围。
>
> 现状：`ArgResolver.resolveMapLiteral` 已支持内联四种形态 + 同方法内「局部变量逐条 put」；
> 跨方法填充仍会退化成「无 WHERE」或只有 warning，是当前 Map 参数预览最后一个静态可还原缺口。

---

## 〇、状态

| 项 | 值 |
|---|---|
| 状态 | **已立项，暂缓实施**（2026-12-12 02:09 用户按推荐决定：先收口前两档 `putAll` + 可见 warning，出现真实 helper 形态报障再启动；若启动先只做 M1） |
| 立项日 | 2026-12-12 |
| 依赖 | 无（前两档可并行；本册不依赖 `lane/map-params-putall` 的代码） |
| 建议车道 | `lane/map-params-cross-method`，工作树 `.worktrees/lane-map-params-cross-method` |
| 风险级别 | 中高（跨过程数据流，必须保守；宁可 warning，不可猜错） |

---

## 一、问题

用户/框架里常见的「条件 Map 由 helper 组装」形态，当前无法静态还原：

```java
// A. helper 返回 Map
Map<String, Object> params = buildParams(username, status);
return repository.findAllByParams(params);

// B. helper 往传入的 Map 里填
Map<String, Object> params = new HashMap<>();
fillParams(params, username, status);
return repository.findAllByParams(params);

// C. helper 内部先逐条 put，再 return
private Map<String, Object> buildParams(String username, Integer status) {
    Map<String, Object> p = new HashMap<>();
    p.put("username_like", username);
    p.put("status_eq", status);
    return p;
}
```

现有行为：
- `resolveMapLiteral` 对变量只追初始化表达式；初始化是 `buildParams(...)` 方法调用时，`resolveMapFactoryCall` 只认 `Map.of/MapUtil.of/newHashMap` 等静态工厂，**不认任意 helper**；
- 对 `fillParams(params, ...)` 这种「把变量交给别的方法」的语句，局部 put 扫描会判 uncertain，保守放弃；
- 结果：预览无 WHERE，或只有「条件可能不完整」warning，用户看不到真实条件。

这不是运行期能解决的事——预览是静态的；只能做**受控的跨过程内联**，并明确列出不支持的形态。

---

## 二、目标与非目标

### 目标（本册范围）

只支持**同一文件、同一类、单次调用、无副作用**的简单 helper，按优先级：

- **M1：helper 返回 Map 字面量**
  - helper 体只有一条 `return <Map 字面量>`（`Map.of` / `MapUtil.builder(...).build()` / 双括号 / 局部变量逐条 put 后 return）；
  - 调用点把返回值赋给局部变量或直接作为实参。
- **M2：helper 填充传入的 Map**
  - helper 是 `void`（或返回 void 等价）且只对**形参 Map** 做顶层 `put` / `putAll`；
  - 调用点在同一代码块、helper 调用之后没有再改这个 Map；
  - 实参就是待解析的局部变量本身（不是别名/字段/数组元素）。
- **M3：参数替换**
  - helper 形参在 key/value 中出现时，用调用点实参替换；
  - 实参可静态求值（字面量/变量/已支持的 Map 表达式）才替换；不可求值 → 该条 warning + 不猜。
- **M4：嵌套与深度**
  - helper 内再调用 helper（链式）最多 3 层；
  - 用 visited 集合防递归/环；超限 → warning + 放弃。

### 非目标（明确不做）

- 跨类/跨模块/接口默认方法/父类方法；
- helper 内有 `if` / `for` / `while` / `switch` / `try` / lambda / 匿名类；
- helper 有多个 `return`、提前 return、抛异常分支；
- helper 修改字段、静态状态、外部集合，或把 Map 交给第三个方法；
- 方法重载歧义、泛型方法类型推断不确定；
- 运行期才知道的值（数据库、配置、反射、动态代理）；
- `QueryForm` 等包装对象——只认 `Map` 实参本身。

以上任一命中：**不生成确定 SQL**，给可见 warning，说明「跨方法填充未静态还原」及原因。

---

## 三、设计

### 3.1 入口

在 `ArgResolver` 新增一个受控入口（名字待定，建议 `resolveMapLiteralWithHelpers`），
由 `MapParamsQueryLocator` 在解析 Map 实参时调用；**不要**直接改 `resolveMapLiteral` 的全局语义，
避免影响 XML/Wrapper 等其他调用方。

```kotlin
fun resolveMapLiteralWithHelpers(
    expression: PsiExpression,
    resolveVariables: Boolean = true,
): ResolvedMapLiteral?
```

内部：
1. 先走现有 `resolveMapLiteral`；非 null 直接返回（保持现有行为）。
2. 若表达式是 `PsiMethodCallExpression` 且解析到同文件同类的 helper：
   - 取 helper 的 `PsiCodeBlock`，按 M1/M2 判据内联；
   - 用 `PsiSubstitutor`/实参映射替换形参引用；
   - 合并 `notes`（复用前两档的 `ResolvedMapLiteral.notes`）。
3. 若表达式是局部变量，且初始化是 helper 调用：先解析 helper，再并上变量后续顶层 put（已有逻辑）。
4. 若变量被 `fillParams(params, ...)` 这类 void helper 填充：在局部 put 扫描里识别「唯一一次 helper 调用」，把 helper 体的 put 内联进来。
5. 其他情况返回 null 或带 warning 的原结果。

### 3.2 helper 内联判据（M1）

```
helper 体 statements 恰好 = [return <expr>]
expr 可由 resolveMapLiteral 解析（允许递归 helper，深度 +1）
```
- 多个 return / 有非 return 语句 / 有分支 → 放弃 + warning。
- `return null` / `return Collections.emptyMap()`：空 Map 是确定结果，可返回空 entries。

### 3.3 填充型 helper 判据（M2）

```
helper 返回 void
helper 体 statements 全部是：
  - 对「Map 形参」的顶层 变量.put(k, v) / 变量.putAll(可解析 Map)
  - 允许局部临时变量？首版不允许（降低复杂度）
调用点：
  - 同一个 PsiCodeBlock
  - 调用语句是顶层表达式语句
  - 调用后到目标调用之间，没有对该变量的其他写/传参
```

### 3.4 形参替换

- 建 `formal -> actual PsiExpression` 映射；
- 在 helper 体里遇到 `PsiReferenceExpression` 解析到 formal：
  - 若 actual 可静态求值为 `SqlValue`，替换；
  - 若 actual 本身是 Map 且用于 `putAll`，递归解析；
  - 若 actual 是字符串拼接/方法调用等不确定形态 → warning + 放弃该条。
- key 替换后仍必须是字符串字面量或可追踪变量；否则 warning。

### 3.5 缓存与性能

- 跨方法解析结果按 `(helper method, 实参文本指纹)` 做 `CachedValue`/`PsiModificationTracker` 缓存；
- 单次预览最多解析 3 层、最多 200 个条目；超限 warning；
- 全部在 read action 内完成，不触发索引写。

### 3.6 归因

复用 `ResolvedMapLiteral.notes`，新增文案（中英 i18n 由现有面板 warning 通道统一）：

- `跨方法填充的 Map 未静态还原（helper 有分支/循环/多返回）: buildParams`
- `helper 形参不可静态替换，未还原: username`
- `跨方法嵌套超过 3 层，未还原: buildParams -> buildBase`
- `helper 调用后变量又被修改，未还原: params`

---

## 四、测试计划

### 4.1 单元测试（PSI 夹具，主战场）

新增/扩展 `ArgResolverMapBuilderTest` 或独立 `ArgResolverCrossMethodTest`：

| 编号 | 形态 | 期望 |
|---|---|---|
| CM-1 | helper `return Map.of("name_like","abc")` | entries 合并 |
| CM-2 | helper `return MapUtil.builder(...).put(...).build()` | entries 合并 |
| CM-3 | helper 局部变量逐条 put 后 return | entries 合并、顺序正确 |
| CM-4 | void helper 填充传入 Map | entries 合并 |
| CM-5 | helper 两参数，key/value 用形参 | 实参替换正确 |
| CM-6 | helper 内再调 helper（2 层） | 合并成功 |
| CM-7 | helper 有 `if` | 放弃 + warning |
| CM-8 | helper 有 `for` | 放弃 + warning |
| CM-9 | helper 多 return | 放弃 + warning |
| CM-10 | helper 重载歧义 | 放弃 + warning |
| CM-11 | helper 跨类 | 不认领（null）或 warning |
| CM-12 | 递归 helper | 深度/visited 终止 + warning |
| CM-13 | 调用后变量又被 put | 放弃 + warning |

### 4.2 E2E（demo 语料，可选但建议）

在 demo 仓 `jpa-hibernate-demo` 新增：
- `MapParamsJpaServiceImpl.findAllByParamsByHelper()`：helper 返回 Map；
- `findAllByParamsByFillHelper()`：void helper 填充。

`MapParamsDemoPipelineTest` 断言 SQL 含对应 WHERE 条件；`MSW_DEMO_REQUIRED=1` 时硬跑。

### 4.3 反向验证

- 摘掉「helper 返回字面量」分支 → CM-1/2/3 必红；
- 摘掉「void helper 填充」分支 → CM-4 必红；
- 摘掉形参替换 → CM-5 必红；
- 去掉深度/visited → CM-12 必须不挂死（超时/栈溢出即失败）；
- 全部还原 → 复绿。

### 4.4 回归

- 现有 10 类 MapParams 定向（含 `MapParamsDemoPipelineTest`、`MapParamsGenericBaseDemoPipelineTest`、`MapParamsLocatorTest`、`MapParamsConverterTest`、`MapParamsWriteConverterTest`、`ArgResolverMapBuilderTest`、`SqlPreviewServiceMapParamsTest`、`MapParamsGutterTest`、`EnumReachabilityGuardTest`）；
- `./gradlew testFast`；
- 沙盒真机：`MapParamsJpaServiceImpl` 的 helper 形态预览出 WHERE，且 inline / 局部 put 形态不回归。

---

## 五、实施分道（建议）

| 车道 | 内容 | 依赖 |
|---|---|---|
| A | `ArgResolver` 跨方法入口 + M1 helper 返回字面量 + 深度/visited + 单测 CM-1/2/3/6/12 | 无 |
| B | M2 void helper 填充 + 形参替换 + 单测 CM-4/5/13 | A 的入口 |
| C | 保守判据 + warning + CM-7~11 + demo 夹具 + E2E | A/B |
| 集成 | 主控合流、定向 + testFast + 沙盒真机 | A/B/C |

建议 A/B 并行前先由 A 落入口与 `ResolvedMapLiteral.notes` 契约，B 基于入口开发；C 最后收口。

---

## 六、风险与对策

| 风险 | 对策 |
|---|---|
| 误把运行期条件当确定条件 | 只做「单 return / 单次 void fill / 无分支循环」；其余一律 warning |
| 形参替换错位（同名/遮蔽） | 用 PSI resolve 身份，不用名字匹配；替换失败即放弃 |
| 递归/环 | visited + 深度 3 + 条目上限 200 |
| 性能 | 结果缓存 + read action；不在 EDT 做重活 |
| 影响其他调用方 | 新入口只给 `MapParamsQueryLocator` 用，不改 `resolveMapLiteral` 全局语义 |
| 与 `putAll` lane 冲突 | 两 lane 都改 `ArgResolver`，合流时由主控按「notes 字段 + putAll 先合」顺序解决；本册不依赖其代码 |

---

## 七、验收判据

1. CM-1~CM-13 全部按表通过；CM-7~CM-13 必须「有 warning、不猜 SQL」；
2. 反向验证每条按 §4.3 恰红，还原复绿；
3. 现有 10 类定向全绿，`testFast` 无新增失败；
4. 沙盒真机：helper 返回 / helper 填充两种形态均出正确 WHERE；inline 与局部 put 不回归；
5. 预览面板 warning 文案能说明「跨方法未还原」及原因，不再只显示「无 WHERE 条件」。

---

## 八、未决问题

- Q1：`Map` helper 返回 `null` 时按「空条件」还是「不可解析」？建议空条件 + 提示，不阻断 SQL。
- Q2：helper 在另一个类但同文件（内部类）是否支持？建议首版不支持，统一 warning。
- Q3：`QueryForm` 包装是否另立项？建议另立，不与本册混。
- Q4：是否允许 helper 内局部临时变量？首版不允许，避免数据流膨胀。
