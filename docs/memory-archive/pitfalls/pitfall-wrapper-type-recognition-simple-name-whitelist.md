---
name: pitfall-wrapper-type-recognition-simple-name-whitelist
description: Wrapper 识别只按简单类名白名单——自研/复制改名子类全链路失效；四档父链识别规则、
  两个同名公开库的分辨法，以及 join 族不能塞进批量模板
metadata:
  node_type: memory
  type: project
  originSessionId: sess_de290dc9-8fa9-4fa9-8119-0ababf9ec7f7
---

本仓的 Wrapper 识别是**类名枚举**，不是类型体系判定：

- `WrapperLocator.detectWrapperType` 用 `PsiClassType.className` 匹配 13 个官方类名（`psi/WrapperLocator.kt:1702-1727`），没有父链/继承识别。
- `isWrapperVariable` 的降级只认字面基类型 `Wrapper` / `AbstractWrapper`（`:287-297`、`:337-338`）；声明类型是自研子类时直接判否。
- `buildChain` 的 wrapperType 三顺位（变量类型 → initializer 链首 → var 推断）最终都落到同一浅层函数（`:963-971`），整条链不可定位。
- gutter 锚点同源：`WrapperAnchorDetector` 场景 A/B 也依赖它（`psi/WrapperAnchorDetector.kt:87-103`），声明行不亮图标。

**不是断点**（别往这些方向排查）：Service 封装、`CommonServiceImpl extends ServiceImpl`、`getBaseMapper()` 转发、Repository 注入。`findWrapperVariable` 的实参分支（`WrapperLocator.kt:239-262`）会扫任意方法调用的直接实参并 resolve 成 wrapper 变量，只要类型认得出，`repository.selectJoinList(..., wrapper)` 调用行就能定位。

**判定法**：同一段调用结构把 wrapper 换成官方类名，若立刻可定位/可预览，就是类型识别缺口，不必怀疑封装层。

**同名类分辨法（2026-11-23 取证，避免误判「某库版本问题」）**：
- `com.github.yulichang`（主流 MPJ）**所有版本都没有 `JoinLambdaWrapper`**；基类名随版本变：1.3.8 = `MPJAbstractLambdaWrapper`/`MPJAbstractWrapper`，1.4+ = `JoinAbstractLambdaWrapper`/`JoinAbstractWrapper`，最终都 `extends com.baomidou...Wrapper`（接口）。
- `icu.mhb`（另一套 MPJ）有 `JoinLambdaWrapper`，但**没有无参构造**（都必须传 `Class<T>`/`T`），Service 方法名是 `joinList(Wrapper, Class)` / `joinGetOne` / `joinCount`，不是 `selectJoinList(Class, BaseJoin)`。
- 两者都不符 + Maven 中央仓 0 命中 ⇒ 现场是**内部复制改名库**，别去猜某个上游版本。

**父链识别四档（D256 M1 方案，depth 8）**：①FQN 前缀族（`com.github.yulichang.` → MPJ_LAMBDA；`com.baomidou.*Abstract*Wrapper` → MP 家族确认）；②接口同名组合（`QueryJoin` + `Chain`/`SelectWrapper`/`MPJBaseJoin`）——复制改名场景主兜底，`Query`/`Chain` 单名不认（泛名）；③MP 家族细分（含 `Lambda` → LAMBDA_QUERY；含 `Join` 或链上 `leftJoin/rightJoin/innerJoin` → MPJ_LAMBDA）；④链方法启发（join 方法 → MPJ_LAMBDA）。性能：类名后缀前门（`Wrapper`/`Join`/`Chain` 结尾）才 resolve + 类级 WeakHashMap 缓存，守住 gutter 热路径。

**连带风险**：`selectJoinList` / `selectJoinOne` / `selectJoinMap` 不在批量注册表，也**不能**直接加——`buildSelectBatch` 会把首参 `Dto.class` 当实体、走 `else` 分支产出 `WHERE id IN (?, ?, ...)`（`psi/BatchOperationConverter.kt:790-821`）；join 族预览必须走 wrapper 链渲染（`MpjLambdaConverter`），批量模板只该在 wrapper 无法识别时返回 null（D256 M3 守卫）。

**锚点契约**：`selectJoinMaps` / `selectJoinMapsPage` 在批量注册表且「调用行独立承载锚点」；D256 M2 把 `selectJoinList/One/Map/Count` 也做成调用行独立锚点（与 Maps 族同口径，wrapper 实参存在不让位），但**不入批量表**。receiver 必须是 MP Service/Mapper 家族（`hasMpCrudReceiver`），普通类同名方法不亮；测试夹具必须声明 `XxxMapper extends BaseMapper` 否则判定恒 false。

**D256 实施期实测的两个陷阱（都已修，配回归用例）**：
1. **规则 4 只看 `initializer` 会静默失效**：现场是「声明 + 后续分步调用」（`w = new JoinLambdaWrapper<>(); w.eq(...)`），链在后续语句；首版 `wrapperTypeFromChainMethods` 只扫初始化表达式 → 链为空 → 判 null。修法＝同时用 `ReferencesSearch.search(variable)` 收集 `w.xxx(...)` 的 qualifier 调用方法名。性能上是文档化例外（名字前门命中且父链失败才走）。
2. **规则 4 的消费集合必须含 join 族**：`MP_CONSUMER_METHOD_NAMES` 首版只有 `selectList/list/page` 等，现场 wrapper 只被 `repository.selectJoinList(...)` 消费 → `LAMBDA_QUERY` 那半永远不成立。隐蔽点：用 `selectList` 的父链测试绿、真实封装场景四条红——**判「规则 4 生效」必须用 join 消费形态做夹具**。

**收口决定（D256）**：`BatchOperationConverter.isJoinFamilyRejected` 最终实现为「join 族一律拒绝」（`methodName in JOIN_CONSUMER_METHOD_NAMES`），不再区分首参是否 DTO、wrapper 是否可识别——任何放宽都会留下一条 `SELECT 全列 ... WHERE id IN (...)` 的产出路径。反向验证时「只摘守卫」通常只红 1 条（多数 join 名未登记），要临时把 `selectJoinList` 登记进 `BATCH_OPERATIONS` 才能造出守卫真正要防的形态。

**锚点/候选单一来源**：`WrapperLocator.isMpjJoinConsumerCall`（名字 ∈ 集合 + 实参非空 + `hasMpCrudReceiver`）同时供 `WrapperAnchorDetector` 与 `isSqlCandidate` 使用，保证「亮图标 ⟺ 能预览」；别在 AnchorDetector 里另存一份方法名常量。

**脱敏/改名的命名约束（2026-11-23 实测）**：名字前门是 `endsWith("Wrapper") || endsWith("Join") || endsWith("Chain")`，所以自研 wrapper 的**类名本身必须命中三条之一**，父链识别与规则 4 才会执行。脱敏初版把第一层命名为 `JoinLambdaQuery`（Query 结尾）→ 前门挡掉 → 规则 4 不执行 → `CustomWrapperServicePreviewTest` 四条红；改名 `CustomJoinWrapper` 后 6/0 复绿。给自研 wrapper 造夹具、或按现场类名造脱敏改名时，先核这一点。

D256 复现与计划档已归档 `docs/memory-archive/bug-fixes/project-service-join-wrapper-preview-d256-20261123.md`（该项已合 master `736b6a272` 并清分支）。
