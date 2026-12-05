# T-EntityNameAmbiguityQuickFix：实体名歧义时一键改用完整类名

- 立项日期：2026-12-05 17:20
- 来源：`docs/调研/20261205-1715-T-实体名歧义消歧改进-调研报告.md`（P2 + P3）
- 等级：P2（体验改进；不改变任何解析判定结果）
- 范围：歧义通知挂「改用完整类名」动作 + W3 拓宽准入收紧；不动实体解析的最终判定语义

## 一、背景与实测读数

真机现象（`DaoQueryProbe.kt`，HQL `FROM WmsInventory w`）：

```
entity-ambiguity[0] cn.song.codenaming.entity.WmsInventory module=code-naming-embedded-demo
entity-ambiguity[1] cn.song.jarlib.entity.WmsInventory     module=jpa-jar-model-lib
```

SQL 降级为 `FROM unknown_table w`，弹「实体名 WmsInventory 有多个同名候选」。

**路径澄清（纠正立项初判）**：主查路径本身是模块可见域（`EntityClassResolver.kt:62` → `:252-255`），
把两个不可见模块的类拉进候选池的是 **W3「零候选拓宽」**（`:113-146`，commit `91400a3ec`）：
宿主模块内 0 命中 → 放宽 `allScope` → 2 命中 → 歧义终态。

**为何现有消歧链全部失效**：跨 FQN 同短名的仲裁被**有意排除在链外**（`:76-79` 注释
「跨 FQN 的同短名是 Hibernate 真正的重名冲突，不能借此收窄」）。内容/库仲裁、模块依赖方向、
源码形态三步都只在「同 FQN 组内」生效；本例两候选 FQN 不同、都是内容里的 `.java`、都是映射实体。

**spike 结论（P1 方案 5 被否）**：两份候选列集完全不同 ——
`cn.song.codenaming.entity.WmsInventory` = `id`/`warehouse_id`/`location_id`/`moveTool`(@Embedded)/`qty`(@Embedded)；
`cn.song.jarlib.entity.WmsInventory` = `id`/`box_no`/`qty_pack_qty`/`qty_base_qty`。
⇒ 不可能「等价」，等价消歧对本例无效，本单不做。

## 二、要做什么

### 2.1 P2：歧义通知挂「改用完整类名」动作

歧义时除了现有文案，通知上增加一个动作按钮。用户点选某个候选后，把 HQL 字符串里的实体名
替换为完整类名（FQN），此后解析即唯一命中。

- **前置事实（已核）**：FQN 写法在「宿主零可见」形态下也能唯一解析 —— W3 拓宽对 qualified 同样生效
  （`:119-136`：`facade.findClasses(FQN, wideScope)` → `clazz.qualifiedName == entityName` →
  `isLikelyMappedEntityClass` → `size == 1` 即采用）；转换器替换实体名的正则按整串转义、带
  `(?<![\w.$])` 前视（`HqlConverter.kt:409-410`），`FROM a.b.C w` 能正确替换成表名。
- **落地形态**：仓内**没有任何 `IntentionAction` / `LocalQuickFix` 基建**（全仓 grep 仅注释提及），
  故用 `NotificationAction`，复用仓内既有 `key + runnable` 纯逻辑模式
  （`actions/SelectedTableSqlTemplateActions.kt:365-398`），便于用纯逻辑断言而不必驱动 UI。
- 改写需覆盖 Java 与 Kotlin 两种字面量载体（`DaoQueryKind` / `info.method` 已具备定位信息）。

### 2.2 P3：限制 W3 拓宽准入

拓宽到 `allScope` 得到的候选，必须与宿主模块存在**任一向**依赖关系（宿主→候选，或候选→宿主）
才允许采用；否则维持「零候选＝未解析」。

- 复用 `preferDependentModule`（`:231-249`）已有的「两模块 + 一方依赖另一方」判定与 `depsCache` 写法。
- 正例不许破坏：W3 的原始正例是「宿主在 lib、影子实体在下游 demo」（天然有反向依赖 demo→lib），
  既有两例必须保持绿：`testEntityOnlyInDownstreamModuleResolvesFromWorkspaceHost` /
  `testDownstreamWideningStaysFailClosedWhenNotUnique`。
- 本例两个 demo 模块与 `mybatis-plus-kotlin-demo` **毫无依赖关系** ⇒ 会被正确判死，
  提示从「有 3 个候选」变为「不可见」。**注意：判死仍属降级，本项收益是提示质量，不改善 SQL 文本。**

## 三、明确不做

| 不做 | 理由（来自调研报告） |
|---|---|
| 方案 2（按能否解析出表名过滤） | 判别力为 0：`JpaEntityResolver.resolve` 表名恒有值（`@Table` → 命名策略推断，`JpaEntityResolver.kt:149-152`），两候选都能出表名 |
| 方案 3（import / 同包优先） | 语义错误：HQL 是字符串，Hibernate 按持久化单元实体名解析，与 Java import 无关 |
| 方案 5（等价消歧） | spike 已证本例两候选列集不同，无收益 |
| 方案 6（记住选择）、方案 7（PU 收窄） | 成本高、本次不做 |
| 任何「猜一个胜者」的逻辑 | 插件带执行入口（`DataSourceSelector.kt:682`），猜错会**静默打错表**，比降级更糟 |
| 改探针语料为松规则让路 | 本次降级是**正确行为**，语料已单独改为 FQN（demo 仓 `5229dfb1`） |

## 四、验收判据

| # | 判据 | 期望 |
|---|---|---|
| 1 | 歧义通知出现时可选择候选并一键改写 | 改写后 HQL 含 FQN，再次预览解析出真表名（不再是 `unknown_table`） |
| 2 | 改写只动目标 HQL 字面量 | 文件其余内容零变化；Java/Kotlin 双载体都验 |
| 3 | P3：无关模块双命中 | 仍 fail closed，且**不再拓宽**（提示文案为不可见/未解析） |
| 4 | P3：W3 原始正例 | 宿主在 lib、实体在下游 demo 时仍能解析（两例保持绿） |
| 5 | 回归 | `EntityClassResolverHeavyTest` / `ShadowEntityResolveTest` / `CustomDaoHqlKotlinGutterLineMarkerProviderTest` 等全绿 |
| 6 | 反向验证 | 把 P3 的依赖判定临时改为恒 true（等于放开拓宽）→ 新用例必须红；还原复绿 |

## 五、变更记录

- 2026-12-05 17:20 立项：调研报告 P2 + P3；spike 否掉 P1（两候选列集不同）；方案 2/3 判死（判别力 0 / 语义错误）。
- 2026-12-05 17:40 实施完成（P3 + P2）：
  - **P3** `EntityClassResolver.kt` 拓宽路径新增 `isDependencyRelated`（宿主→候选 / 候选→宿主任一方向，复用 `depsCache` 写法），无关模块不采用；关系不明一律不收（收缩方向安全）。附带诊断日志 `entity-name-widening:` 打出 `wide` / `related` / `dropped`。
  - **P2** 新增 `psi/jpa/HqlEntityNameRewrite.kt`（纯改写函数，Java/Kotlin 双载体、同串多次出现全覆盖、只动目标字面量）+ 歧义通知按候选挂 `NotificationAction.createSimpleExpiring`；无法定位字面量时不挂动作。
  - **三读数**：正向 `HqlEntityNameRewriteTest`（9 例）+ `ShadowEntityResolveTest` 全绿；反向把拓宽准入改成恒放行 ⇒ `ShadowEntityResolveTest` 8 tests / **1 failed**（`testUnrelatedModulesAreNotWidenedIntoAmbiguity`）；还原复绿。
  - **回归**：`HqlEntityNameRewriteTest` + `ShadowEntityResolveTest` + `EntityClassResolverHeavyTest` + `CustomDaoHqlKotlinGutterLineMarkerProviderTest` + `LineMarkerProviderRegistrationTest` 五类同轮 BUILD SUCCESSFUL；W3 原始两正例（`testEntityOnlyInDownstreamModuleResolvesFromWorkspaceHost` / `testDownstreamWideningStaysFailClosedWhenNotUnique`）保持绿。
  - **教训**：`docs/LESSONS.md` L148（`allScope` 不认识依赖关系，宽度 scope 命中只能当线索）。
  - **待真机验收**：通知是否按候选挂出动作、点击后 HQL 是否就地改写、再预览是否出真表名（沙盒执行）。
- 2026-12-05 17:50 真机沙盒验收（IU-243，`DaoQueryProbe.kt` 临时改回简单名造歧义态，验完已还原 FQN）：

  | # | 判据 | 结果 | 读数 |
  |---|---|---|---|
  | 1 | P3 判死无关模块候选 | ✅ | `entity-name-widening: host=mybatis-plus-kotlin-demo entity=WmsInventory wide=2 related=0 dropped=[cn.song.codenaming.entity.WmsInventory, cn.song.jarlib.entity.WmsInventory]` |
  | 2 | 判死后仍弹通知并列候选 | ✅ | 紧接 `entity-ambiguity[0]` / `[1]`，界面通知「实体名 WmsInventory 有多个同名候选 … 候选：cn.song…」+ `More ⌄` |
  | 3 | 通知上挂「改用完整类名」动作并可点击改写 | ⚠️ 未验到 | 坐标自动化点 `More` 时通知消失（一次误触到 IDE 关闭按钮，已 Cancel）。代码侧 `NotificationAction.createSimpleExpiring(message("preview.entityNameAmbiguity.actionUseFqn", fqn)){...}` + `addAction` 完整，改写纯函数 `HqlEntityNameRewriteTest` 9 例覆盖；真机按钮点击待人工确认 |

  - **验收中发现并已修复的缺口**（`e4532f13f`）：P3 判死后 `candidates` 为空，P2 的动作再也不会挂出 ⇒ 用户只看到 `unknown_table` 而无解释、无自助修复。已补：拓宽准入判死（`kept` 空而 `matched` 非空）时仍走 `notifyAmbiguityOnce` 列出候选并挂动作；`ShadowEntityResolveTest#testUnrelatedModulesAreNotWidenedIntoAmbiguity` 的断言相应从「不得触发提示」改为「仍须列出 2 个候选」，采用与歧义两条断言保持不变。
  - **演示效果对照**：P3 生效前 SQL 为 `FROM unknown_table w` + 弹歧义；P3 生效后同为 `unknown_table`，但提示明确指向「与当前模块无依赖关系的模块」并给出改 FQN 的入口。demo 语料已单独改为 FQN（demo 仓 `5229dfb1`），该场景在真实工程里不会再触发。
