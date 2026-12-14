# T-JpaGenericCoreMapParams：用户 PR #2 通用 JPA Core CRUD 的 Map 查询未完整复现——开发计划

> 任务源：用户 2026-12-09 反馈「没有完整复现我的场景」，并给出 Gitee PR：
> https://gitee.com/SongRenShuo/mybatis-plus-sql-visualizer-demo/pulls/2
> PR head：`edc7ea2d feat:add jpa map test`；已按用户指示合入 demo master（`cc935760`）并双远端推送。
>
> 结论：T-MSW 的 Map 后缀算子主链本身可用，但用户真实场景是**泛型基类 + 子类调用**，
> 当前实体解析在 `T` 上断链：gutter 图标照常出现，点开/转换却拿不到实体 → 无 SQL。
> 另有一批「用户框架实际支持的算子/方法名」未覆盖，属于同一场景的完整性问题。

---

## 〇、实施分道与状态（2026-12-09 起）

状态口径：**未开工 / 实施中 / 待验收 / 已合流**。本表只在主控合流并验收通过后才允许写「已合流」，
任何车道**不得提前自评「已交付」**；实施中的车道以本表 + 各自分支提交为准。

| 车道 | 分支 | 工作树 | 内容 | 状态 |
|---|---|---|---|---|
| A | `lane/jpa-generic-map-a-entity` | `.worktrees/jpa-gm-a` | T1 泛型实体解析（接收者类 → 声明方法类的类型替换）+ 单测 | 已合流 `fe875dc1c` |
| B | `lane/jpa-generic-map-b-ops` | `.worktrees/jpa-gm-b` | T2 方法名清单 + T3 算子别名表（含转换 warning）+ 单测 | 已合流 `7c38f1cb9` |
| C | `lane/jpa-generic-map-c-nested-ux` | `.worktrees/jpa-gm-c` | T4 嵌套路径 `-`/`MM` + T5 实体解析失败可见归因 | 已合流 `ac5f15e` |
| D | `lane/jpa-generic-map-d-docs` | `.worktrees/jpa-gm-d` | T6 永久 E2E + 反向探针 + 文档/契约回填 | 已合流 `48fc8a4f6` |
| 集成 | `lane/jpa-generic-map-integration` | `.worktrees/jpa-gm-integration` | 合流口，A→B→C→D 顺序 `--no-ff`，主控执行 | 已合流 `87f1d43fd`（未推远端、未合 master） |

### 〇.1 合流与验收读数（2026-12-09）

- 合流顺序 A→B→C→D，均 `--no-ff`；合流修正 `87f1d43fd`：C 的负例断言
  `!sql.contains("FROM t")` 会把正确表 `t_user` 误判成假表 `t`，改为词边界
  `FROM\s+`?t`?\b`。
- 定向 13 类：**181 tests / 0 failures / 0 errors / 0 skipped**。
- `testFast`：**505 类 / 5692 tests / 0 failures / 0 errors / 8 skipped**。
- 真实 PR #2 E2E 实跑读数：
  `entityClassName=TestUserEntity table=user where=[username_like->username/LIKE]`
  `sql=SELECT id, create_time, username FROM `user` WHERE username LIKE '%wang%'`；
  调用行 JPA gutter **1 枚**。
- 反向探针：A 摘泛型替换 → 8 例 6 红；B 摘 `likeR` → 1 红、摘 `findOneByParams` → 1 红；
  C 三组（`-` 解析 / 类型变量守卫 / 失败归因）各自恰红；均还原复绿。

- 依赖不变（§六）：A 是 B/C 的前置，D 跟随 A/B/C 收口。
- 车道 D 本轮只做文档：接口契约 `20261207-1235-T-MSW-接口契约与并行分道.md` §3.2（实体解析 3a、
  方法名、算子别名表、嵌套路径边界、失败归因）+ `CHANGELOG.md` `[Unreleased]`；
  E2E / 反向探针等 A/B/C 代码落地后再补。

---

## 一、用户场景（PR #2 原样，8 文件 / 459 行）

```
jpa-hibernate-demo/
  core/CoreCurdService.java     ← 泛型基类：findAllByParams(Map) / findOneByParams(Map)
  core/CoreRepository.java      ← CoreRepository<T> extends JpaRepository + JpaSpecificationExecutor
  core/EntityTemplate.java      ← @MappedSuperclass：id / createTime
  core/QueryForm.java           ← params: Map<String,Object>
  entity/TestUserEntity.java    ← @Entity @Table("user")，字段 username
  repository/TestUserRepository.java
  service/impl/TestUserService.java  ← extends CoreCurdService<TestUserEntity, TestUserRepository>
```

调用点（`TestUserService.java:25-27`）：

```java
List<TestUserEntity> testUserEntities = findAllByParams(MapUtil.builder(new HashMap<String, Object>())
        .put("username_like", "wang")
        .build());
```

`findAllByParams(Map)` 的实现在泛型基类 `CoreCurdService<T extends EntityTemplate, R extends CoreRepository<T>>`，
内部再构造 `Specification<T>`（`initSpecification` → `initParams` → `initPredicate`）。

用户框架的 key 口径（`CoreCurdService.java`）：
- 属性名：`substringBefore(key, "_")`（:127）；嵌套属性用 `-` 切分（:166），`MM` 前缀走 `root.joinSet`。
- 算子链（:183-275）：`eq` / `isNull` / `isNotNull` / `like` / `likeR` / `likeL` / `gt` / `lt` / `ge` / `le`
  / `gtFormatDate` / `ltFormatDate` / `geFormatDate` / `leFormatDate` / `gtFormatDateTime` / `ltFormatDateTime`
  / `geFormatDateTime` / `leFormatDateTime` / `sgt` / `slt` / `sge` / `sle` / `dgt` / `dlt` / `dge` / `dle`
  / `in` / `notIn` / `inInteger` / `ne`；`is*` 与其余方法名最后走 `invokeMethod(builder, operator, …)` 兜底（:268/:275）。

---

## 二、非 GUI 复现读数（2026-12-09 15:46，本地 HeavyPlatformTestCase）

临时探针：读 demo master 真实 PR 文件 → 落盘 → `MapParamsQueryLocator.locate` → `JpaEntityResolver` → `MapParamsConverter` → `SqlGenerator`。

| 检查 | 读数 | 结论 |
|---|---|---|
| 调用点识别 | `findAllByParams(MapUtil.builder(...).put("username_like","wang").build())` | ✅ 已认领 |
| Map 条目解析 | `username_like → username / LIKE` | ✅ 正确 |
| 实体解析 | `entityClass=null`、`entityClassName=null` | ❌ **断链** |
| 模型自述 | `unresolved=false`、`reason=null` | ❌ 静默失败，没有归因 |
| gutter 图标 | 调用行 **1 枚** | ✅ 图标在（所以用户看得到入口） |
| 点开/转换 | `MapParamsConverter` 前置 `assertNotNull(entityClass)` 失败 | ❌ 无 SQL |

JUnit 读数：`3 tests completed, 2 failed`（实体解析、SQL 生成两条红；图标数一条绿）。
失败断言原文：`通用基类 T 应解析为子类实参 TestUserEntity expected:<TestUserEntity> but was:<null>`。

---

## 三、问题清单与根因

### P0-1 泛型基类的 `T` 未绑定到子类实参（阻断主场景）

- 位置：`psi/jpa/MapParamsQueryLocator.kt:502-525`（`resolveEntity` / `firstTypeArgument`）。
- 现状：
  1. 调用是无限定名 `findAllByParams(...)` → `qualifierExpression` 为 null，receiver 分支直接跳过；
  2. `call.resolveMethod()` 解析到基类 `CoreCurdService.findAllByParams(Map)`，返回类型是 `List<T>`；
  3. `List<T>` 的第一个泛型实参是 `PsiTypeParameter`，`as? PsiClassType` 为 null → 实体 null。
- 根因：解析器只看「receiver 的第一泛型实参 / 方法返回类型的第一泛型实参」，
  **没有做「接收者类 → 声明方法类」的泛型替换**。`TestUserService` 的超类是
  `CoreCurdService<TestUserEntity, TestUserRepository>`，`T` 本可替换为 `TestUserEntity`。
- 影响：用户所有「通用基类 + 子类 Service 调用」的 Map 查询都拿不到实体；图标在、点开无 SQL。

### P1-1 `findOneByParams` 不在方法名清单

- 位置：`psi/jpa/MapParamsQueryLocator.kt:48-55`（`SELECT_METHODS`）。
- 用户基类公开 `findOneByParams(Map)` / `findOneByParams(Map, List)`（`CoreCurdService.java:67-82`），
  当前清单只有 `findAllByParams` / `findByParams` / `findListByParams` / `listByParams` / `queryByParams` / `selectByParams`。
- 影响：单条查询入口完全不出图标。

### P1-2 用户算子别名未覆盖

- 位置：`psi/jpa/MapSuffixOperator.kt:30-50`（`MapSuffixOp.aliases`）。
- 已覆盖：`eq/ne/gt/ge/lt/le/like/notLike/in/notIn/isNull/isNotNull/between/notBetween/orderBy/asc/desc/groupBy`，
  like 族只认 `likeLeft` / `likeRight`。
- 用户框架实际使用：`likeR` / `likeL`（不是 `likeRight` / `likeLeft`）、`gtFormatDate` / `ltFormatDate` /
  `geFormatDate` / `leFormatDate` / `gtFormatDateTime` / `ltFormatDateTime` / `geFormatDateTime` / `leFormatDateTime`、
  `sgt` / `slt` / `sge` / `sle`、`dgt` / `dlt` / `dge` / `dle`、`inInteger`；以及 `invokeMethod` 兜底的
  任意 CriteriaBuilder 方法名（`greaterThan` / `greaterThanOrEqualTo` / `lessThan` / `lessThanOrEqualTo` /
  `equal` / `notEqual` / `notLike` 等）。
- 影响：这些 key 当前走「未知后缀」→ 条件被跳过/告警，生成的 SQL 与用户框架语义不一致。

### P2-1 嵌套属性 `-` / `MM` 未还原

- 位置：`converter/jpa/MapParamsConditionBuilder.kt:218-221`（`resolveColumn` 只按 `.` 取最后一段）。
- 用户基类：`String[] names = split(name, "-")`（`CoreCurdService.java:166`），
  `names[1].startsWith("MM")` 时 `root.joinSet(...)`，否则 `path.get(names[1])`。
- 影响：`user-name_eq` 这类 key 当前无法解析到 `user.name`；`MM` 多对多 joinSet 更无从还原。

### P2-2 实体解析失败时静默返回 null

- 位置：`ui/SqlPreviewService.kt:1156-1171`（`previewMapParams`）。
- 现状：`table == null` 且 `model.unresolved == false` → 直接 `return null`，回落到其它转换链；
  用户看到图标、点开却没有 SQL，也没有任何原因提示。
- 影响：与「不猜」原则不冲突，但缺少**可见归因**；这正是用户「没有完整复现」的体感来源之一。

### P2-3 覆盖缺口

- 现有 `MapParamsDemoPipelineTest` 用的是具体类 `MapParamsJpaServiceImpl`（实体直接在 receiver/返回类型上），
  没有覆盖「泛型基类 + 子类调用」；CI 也不会因为这类断链变红。

---

## 四、修复方案

### T1（P0）泛型实体解析：接收者 → 声明类的类型替换

在 `MapParamsQueryLocator` 增加 `resolveEntityViaSubstitution(call)`，顺序：

1. 确定接收者类：
   - 有 qualifier 且是 `PsiClassType` → `resolve()`；
   - 无 qualifier（隐式 `this`）→ `call.containingClass`。
2. `call.resolveMethod()?.containingClass` 得到声明类（如 `CoreCurdService`）。
3. 从接收者类出发，沿 `PsiClass.supers` 递归找声明类，累计 `PsiSubstitutor`
   （或 `TypeConversionUtil.getSuperClassSubstitutor(declaringClass, receiverClass, PsiSubstitutor.EMPTY)`）。
4. 用该 substitutor 替换 `method.returnType`：`List<T>` → `List<TestUserEntity>`；
   再取第一个泛型实参 → `TestUserEntity`。
5. 替换失败再回落到现有「receiver 第一泛型实参 / 返回类型第一泛型实参」逻辑（保持既有具体类场景不变）。

要求：纯 PSI resolve，无索引扫描；递归深度上限（继承链通常 ≤5）；不新增全局缓存（沿用现有 per-file 缓存口径）。

### T2（P1）方法名清单补齐

`SELECT_METHODS` 增加 `findOneByParams`、`getByParams`、`findEntityByParams`（只加确定语义的名字，不做前缀猜测）。
同步更新 `MapParamsQueryLocator` KDoc 与契约 §3.2 规则 1。

### T3（P1）算子别名补齐 + 语义标注

在 `MapSuffixOp` 别名表增加：

| 用户后缀 | 映射 | 备注 |
|---|---|---|
| `likeR` | `LIKE_RIGHT`（`v%`） | 与用户 `val + "%"` 一致 |
| `likeL` | `LIKE_LEFT`（`%v`） | 与用户 `"%" + val` 一致 |
| `gtFormatDate` / `gtFormatDateTime` | `GT` | 值按字面量保留，附 warning「日期格式转换未复现」 |
| `ltFormatDate` / `ltFormatDateTime` | `LT` | 同上 |
| `geFormatDate` / `geFormatDateTime` | `GE` | 同上 |
| `leFormatDate` / `leFormatDateTime` | `LE` | 同上 |
| `sgt` / `slt` / `sge` / `sle` | `GT` / `LT` / `GE` / `LE` | 同上 |
| `dgt` / `dlt` / `dge` / `dle` | `GT` / `LT` / `GE` / `LE` | 同上（用户实现会补 `00:00:00` / `23:59:59`） |
| `inInteger` | `IN` | 值按逗号拆分；附 warning「整数转换未复现」 |
| `greaterThan` / `greaterThanOrEqualTo` / `lessThan` / `lessThanOrEqualTo` / `equal` / `notEqual` / `notLike` | 对应算子 | `invokeMethod` 兜底的常见 CriteriaBuilder 方法名 |

未知后缀仍保持「不猜」：`op=null + unsupportedSuffix` + warning。

### T4（P2）嵌套路径 `-` / `MM`

`MapParamsConditionBuilder.resolveColumn` 先按现有 `.` 规则解析；失败时把 `-` 视为关联路径分隔符
（`user-name` → `user.name`），仅做**列名/字段名解析**，不展开 join。
`MM` 前缀（用户 `root.joinSet`）首版给明确 warning「多对多 joinSet 暂不支持静态还原」，不猜 SQL。

### T5（P2）失败可见归因

`previewMapParams` 在 `table == null` 时：
- `model.unresolved == true` → 保持现有 refusal；
- `model.unresolved == false` 且 `entityClass == null` → 返回 refusal，reason 为
  「实体类型无法解析：泛型 T 未绑定到具体实体（请在子类调用点或显式声明实体类型）」。
不再静默 `return null`。

### T6（P1）测试与反向探针

1. 新增**永久** Heavy E2E：直接读 demo master 的 PR #2 八文件（`TestUserService` 调用点），
   断言 1 枚图标、`entityClass=TestUserEntity`、SQL 含 `username LIKE`。
2. 单元测试：`MapSuffixOperator.parse` 覆盖 `likeR/likeL/gtFormatDate/inInteger/sgt/dgt` 正负例；
   `MapParamsQueryLocator` 覆盖「无 qualifier 的泛型基类调用」。
3. 反向探针：摘掉 T1 替换逻辑 → 新 E2E 恰红；还原复绿。摘掉 `likeR` 别名 → 别名用例恰红。
4. 回归：现有 112 例 + 定向 7 类 + CI 全绿。

---

## 五、验收口径

| 项 | 判据 |
|---|---|
| 用户原场景 | `TestUserService.findAllByParam()` 调用行 **1 枚图标**；点开/转换 SQL 含 `username LIKE` 且参数值为 `wang` |
| 实体解析 | `entityClass == TestUserEntity`、`tableName == user` |
| `findOneByParams` | `findOneByParams(Map)` 被定位器认领，kind=SELECT |
| 算子别名 | `likeR`→`LIKE_RIGHT`、`likeL`→`LIKE_LEFT`、`gtFormatDate`→`GT`、`inInteger`→`IN`、`sgt`→`GT`、`dgt`→`GT`；未知后缀仍拒绝 |
| 嵌套路径 | `user-name_eq` 能解析到 `user.name`（或明确 warning，二选一在实现前拍板） |
| 失败归因 | 实体解析不出时点图标有可见原因，不再静默 |
| 反向 | T1/别名摘除后对应用例恰红；还原复绿 |
| 回归 | 112 例 + 7 定向类 + CI push-test 全绿 |

---

## 六、分道与工作量

| 车道 | 内容 | 预估 |
|---|---|---|
| A | T1 泛型实体解析 + 单测 | 0.5d |
| B | T2 方法名 + T3 别名表 + 单测 | 0.5d |
| C | T4 嵌套路径 + T5 失败归因 | 0.5d |
| D | T6 永久 E2E + 反向探针 + 文档/契约回填 | 0.5d |

依赖：A 是 B/C 的前置（否则用户场景仍无 SQL）；D 跟随 A/B/C 收口。

---

## 七、风险与边界

- `getSuperClassSubstitutor` 对接口/多层泛型的行为需在 2024.3 / 2025.x 两个平台验证；
  解析失败必须回落旧路径，不能把现有具体类场景改红。
- gutter 热路径新增一次继承链 resolve：限制深度、失败静默回落；必要时只在「旧路径取不到实体」时触发。
- 日期算子只做「运算符映射 + 字面量保留」，**不复现**用户的 `DateUtil.parse` 格式转换；warning 必须可见。
- `inInteger` 同理：不复现 `Integer.valueOf`，只按逗号拆分。
- `-` 嵌套路径首版只解析列名，不做 join 展开；`MM` 明确不支持，避免生成错误 SQL。
- 用户 key 解析用「第一个 `_`」，我们沿用「最后一个 `_`」；对 `case_id_eq` 这类属性名含下划线的 key 两者语义不同，
  本计划不改变现有口径，只在文档中标注差异。

---

## 八、暂不做

- 不实现 `invokeMethod` 的任意方法名动态反射（只覆盖常见 CriteriaBuilder 方法名清单）。
- 不实现 `MM` joinSet 的 SQL 还原。
- 不为 Kotlin 调用点做专门适配（沿用现有 Java PSI 路径）。
- 不改变 `updateByParams` 的 SET/WHERE 分工与 `null` 跳过策略。

---

## 变更记录

| 日期 | 变更 |
|---|---|
| 2026-12-09 | 立项：PR #2 复现读数（3 tests / 2 failed，entityClass=null、图标 1 枚）；根因定位到泛型基类未做类型替换，附算子/方法名/嵌套路径/静默失败四项差距 |
| 2026-12-09 | 分道实施：A/B/C/D 四车道开工（分支与工作树见 §〇，状态均为「实施中」）；车道 D 回填接口契约 §3.2——实体解析补「接收者类 → 声明方法类」泛型替换（含隐式 `this` 同口径）、方法名补 `findOneByParams`/`getByParams`/`findEntityByParams`、算子别名表补 `likeR`/`likeL`/`*FormatDate*`/`sgt·slt·sge·sle`/`dgt·dlt·dge·dle`/`inInteger`/CriteriaBuilder 方法名（日期与整数转换只映射运算符、不复现转换、必带 warning）、嵌套路径 `-` 与 `MM` 边界（`MM` 不猜 SQL）、实体解析失败可见归因；`CHANGELOG.md` `[Unreleased]` 加一条用户可感修复。E2E 与反向探针待 A/B/C 代码落地 |
| 2026-12-09 | 四车道合流完成（`fe875dc1c` / `7c38f1cb9` / `ac5f15e` / `48fc8a4f6`），集成分支 HEAD `87f1d43fd`；合流修正 C 的 `FROM t` 断言词边界；定向 181/0/0/0、testFast 5692/0/0/8；真实 PR #2 E2E 出 `TestUserEntity` / `user` / `username LIKE '%wang%'`；未推远端、未合 master |
| 2026-12-09 | CI 假红修复 `407012520`：泛型基类 E2E 在 demo 夹具缺失时按 `MapParamsDemoPipelineTest` 口径跳过（`MSW_DEMO_REQUIRED=1` 才硬失败）；CI run 48280329618 全绿（16 success + registry/publish skipped） |
| 2026-12-09 | demo 钉版 `e2bbd7e8` → `cc935760`：PR #2 的 7 个夹具进入 CI 的 `../visualizer-demo`，test(5) 的 GenericBase E2E 由 skip 变为真跑。本地 `DemoJpaSqlPipelineTest` 冷沙盒 `Indexing timeout` 属既有 VFS 环境阻断（该测试未挂 `allowRootAccess`），不在本车道范围，以 CI 分片读数为准 |
