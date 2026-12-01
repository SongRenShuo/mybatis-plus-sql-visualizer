# Wrapper 跨方法展开的两处残留（T-WrapperCrossMethodResidual，D315 / D316）

- **日期**：2026-12-01 10:45
- **编号声明**：本册新占 **D315 / D316**（`grep -rl "D315" docs src buildSrc` 与 `D316` 均 0 命中；D314 已被 `20261130-1342-T-PreviewWarnActionParity` 册占用）。下一全新 **D317**；本册不占 V 系（V252~V254 均已有引用，未逐个定性，留给下一册 grep）。
- **来源**：2026-12-01 上午的端到端非 GUI 验证（用户要求「非 GUI 测 WrapperRealWorldQueryService 全部方法」）。装置已入库：`src/test/kotlin/cn/song/mybatisplus/visualizer/psi/WrapperRealWorldDemoPreviewTest.kt`（11 例，加载 demo 真实源码树 + 真实 JDK + demo pom 依赖 jar）。
- **读数**：11 条里 **9 条对齐 `expect`**，两条不对齐且**只在 warning 里留痕**（不是静默错误）：
  - RQ9 `viaVarargsHelper`：期望 `WHERE share_scheme_id = ? AND station_id NOT IN (?, ?)`，实测只有 `share_scheme_id = ?`。
  - RQ11 `viaHelperInsideCallSiteLambda`：期望 `WHERE share_scheme_id = ? AND ( station_id = ? )`，实测 `AND` 分组**为空**。
- **状态**：**已实施**（2026-12-01，单车道 `t-wrapper-crossmethod-residual`，提交 `96afe12d2`，合流 `daec9144f`）。读数与反向验证见 §六。
- **与 D264 的关系**：RQ11 是 D264 计划 §四影响面矩阵里**已登记的旁路**（「`ArgResolver.resolveNestedLambda` … lambda 体内跨方法调用完全不经 `WrapperLocator` 的展开｜需改（修 7）」），D264 收口时未做；RQ9 是新发现——D264 只做了「wrapper 形参的链收敛」，没做「**列/值形参**的回填」。

---

## 一、D315：工具类形参列无法回填（RQ9）

### 形态

```java
// 调用点
WrapperStaticHelpers.applyNotIn(wrapper, DeviceInfoEntity::getStationId, excluded.toArray());

// 工具类
public static void applyNotIn(CustomJoinWrapper<DeviceInfoEntity> wrapper,
                              SFunction<DeviceInfoEntity, ?> column,
                              Object... values) {
    if (values != null && values.length > 0) {
        wrapper.notIn(column, Arrays.asList(values));
    }
}
```

### 实测链路

| 层 | 读数 | 判定 |
|---|---|---|
| 收集层 `expandHelperCalls` → `collectWrapperFlow` | `notIn` **已进链**（`chain=[eq, notIn]`） | 跨方法展开本身是通的 |
| 解析层 `ArgResolver.toWrapperCall` | `notIn(column, Arrays.asList(values))` 的列是 `PsiParameter` 引用，求不出列 | 条件整条丢 |
| 用户可见面 | `PreviewResult.warning = ⚠ 有 1 个链方法无法静态解析…：notIn(column, Arrays.asList(values))` | 降级可见（符合 D264 修 5 口径） |

### 根因

`WrapperLocator.kt:1060` `expandHelperCalls` 只把「方法体内对该形参的条件调用」搬进主链，**不携带调用点的实参**；`ChainCallEntry`（`WrapperLocator.kt:90-95`）只有 `call/orderOffset/subOrder/path` 四个字段，没有替换表。于是 helper 体内 `column` 这个 `SFunction` 形参在解析期恒为未知。

### 修法方向（最小面）

1. `ChainCallEntry` 增加 `argSubstitutions: Map<PsiParameter, PsiExpression>`（默认空 map，既有构造点零影响）。
2. `collectWrapperFlow` 在把 wrapper 传给下一方法时**顺带**记录其余实参 → 对应形参的映射（`depth`/`visited` 防护沿用）。
3. `ArgResolver.toWrapperCall` 解析实参前先做一步**形参替换**（列位与值位都要）：表达式解析到 `PsiParameter` 且命中替换表 → 换成实参表达式再求值。
4. 替换必须**只做一层**（实参仍是形参时不再追），避免把嵌套工具的形参链卷进来。

### 验收判据

- `WrapperRealWorldDemoPreviewTest.testRQ9_varargsColumnParameter_knownGap` 改成断言 `AND t.station_id NOT IN (?, ?)`，改名去掉 `_knownGap`。
- 反向验证：摘掉替换表（`toWrapperCall` 直接跳过替换）→ 该用例必红，贴摘除/还原两次读数。

---

## 二、D316：lambda 体内的 helper 调用不展开（RQ11）

### 形态

```java
wrapper.and(nested -> WrapperStaticHelpers.applyStationOnBase(nested, stationId));
```

### 实测链路

| 层 | 读数 |
|---|---|
| `wrapper.and(...)` | `resolveMethod=and`，进链（`chain=[eq, and]`） |
| `applyStationOnBase(nested, stationId)` | `resolveMethod=applyStationOnBase`（**解析是通的**，不是找不到方法） |
| `NestedArg` 产出 | 空分组，`applyStationOnBase` 作为「未知链方法」挂在 warning 里 |

### 根因

`ArgResolver.resolveNestedLambda`（`ArgResolver.kt:168-186`）对表达式体 lambda 只做 `collectCallChain`（把 body 当链收），代码块体走 `collectBlockBodyCalls`（只收 qualifier 落在 lambda 形参上的调用）。两条路都**不经过 `WrapperLocator.expandHelperCalls`**——lambda 体内「把形参继续传给工具方法」这一形态在收集层就断了。

### 修法方向（最小面）

在 `resolveNestedLambda` 收完体调用后，对「实参里出现 lambda 形参」的调用做一次与 `collectWrapperFlow` **同源**的展开（判据、深度、环防护复用同一套，不要另写一份）；展开结果并入 `NestedArg` 的链。注意与 D264 修 7 的既有过滤共存：块体内的 helper 调用不能被当成「未知链方法」再收一遍。

### 验收判据

- `testRQ11_helperInsideCallSiteLambda_knownGap` 改成断言 `AND (t.station_id = ?)`，改名去掉 `_knownGap`。
- 反向验证同上（摘掉 lambda 内展开 → 必红）。

---

## 三、车道与写集

单车道（两个缺陷同改 `psi/WrapperLocator.kt` + `psi/ArgResolver.kt`，并行必冲突）：

- 工作树 `.worktrees/t-wrapper-crossmethod-residual`，分支 `t-wrapper-crossmethod-residual`；
- 写集：`src/main/kotlin/cn/song/mybatisplus/visualizer/psi/WrapperLocator.kt`、`src/main/kotlin/cn/song/mybatisplus/visualizer/psi/ArgResolver.kt`、`src/test/.../psi/WrapperRealWorldDemoPreviewTest.kt`、`CHANGELOG.md`（`[Unreleased]`）、本册、`docs/索引/开发计划.md`（如有该索引行）；
- 不碰：`converter/` 渲染语义、`ui/` 面板、`KtWrapperDetector`、其他车道工作树。

## 四、验收（定向，禁全量）

```bash
./gradlew test --tests "cn.song.mybatisplus.visualizer.psi.WrapperRealWorldDemoPreviewTest" \
  --tests "cn.song.mybatisplus.visualizer.psi.WrapperToolClassReproTest" \
  --tests "cn.song.mybatisplus.visualizer.psi.WrapperLocatorTest" \
  --tests "cn.song.mybatisplus.visualizer.psi.CustomWrapperServicePreviewTest" \
  -Pkotlin.compiler.execution.strategy=in-process
```

- 加法口径：新装置 11 例全绿（其中 RQ9/RQ11 由 `_knownGap` 翻成 expect 断言）；
- 回归口径：`WrapperToolClassReproTest` 18 例、`WrapperLocatorTest`、`CustomWrapperServicePreviewTest` 保持既有绿；
- 反向验证：两条新断言各摘一次机制，读数必红；
- 全量门禁交 CI（本地不跑 `testShards` / `verifyGate`）。

## 五、风险

| # | 风险 | 处置 |
|---|---|---|
| R1 | 替换表引入后「透传层 + 形参列」叠加，可能把不该替换的实参换掉（如 helper 内局部变量同名） | 替换只认 **`PsiParameter` 身份**（不是名字），且只做一层 |
| R2 | D264 修 7 的块体过滤与新增 lambda 内展开重复收集 → 条件重复出现 | 展开结果与既有收集合去重（按 `(文件, offset)` 身份，D264 已有范式） |
| R3 | 缓存失效维度：展开跨文件后 helper 文件改动不刷新（D264 §四已列） | 本次不改缓存；若实测撞到，另立项 |

---

## 六、实施记录（2026-12-01）

### 实现要点

| 缺陷 | 落点 | 做法 |
|---|---|---|
| D315 | `psi/WrapperLocator.kt`、`psi/ArgResolver.kt` | `ChainCallEntry` 增 `argSubstitutions`（形参→调用点实参，默认空表）；`collectWrapperFlow` 递归进下一方法时按位建表，helper 套 helper 在建表阶段就地展开外层形参（解析期因此只做一层）；`ArgResolver.substituteParameter` 只认 `PsiParameter` 身份、只做一层，并对 `Arrays.asList(values)` / `List.of(values)` 这类集合字面量再下钻一层取元素位（值位占位符来源因此指向调用点实参，而不是 helper 形参名） |
| D316 | `psi/WrapperLocator.kt`、`psi/ArgResolver.kt` | 新增 `WrapperLocator.expandLambdaHelperFlows`（与 `collectWrapperFlow` 同源：同一实参判据、同一 `WRAPPER_CROSS_METHOD_MAX_DEPTH`、同一方法身份 visited 门、嵌套 lambda 子树整棵跳过）；`resolveNestedLambda` 把体调用与展开结果按逻辑位置合并、按 `(文件, 起止偏移)` 去重，并把 helper 调用本身按 PSI 身份剔除（它不再是条件——这正是修复前 `applyStationOnBase` 挂在 warning 里的原因） |

### 读数（本地定向，2026-12-01 11:20~11:25）

`./gradlew test --tests "<6 个 FQCN>" -Pkotlin.compiler.execution.strategy=in-process`：**82 例 / 0 失败 / 0 错误 / 0 skip**

| 类 | tests | fail | err | skip |
|---|---|---|---|---|
| `WrapperRealWorldDemoPreviewTest`（端到端，真实 demo 源码 + 依赖 jar） | 11 | 0 | 0 | 0 |
| `WrapperToolClassReproTest`（18 原例 + 2 新增） | 20 | 0 | 0 | 0 |
| `WrapperLocatorTest` | 33 | 0 | 0 | 0 |
| `CustomWrapperServicePreviewTest` | 6 | 0 | 0 | 0 |
| `MpjJoinConsumerAnchorTest` | 4 | 0 | 0 | 0 |
| `BatchOperationJoinGuardTest` | 8 | 0 | 0 | 0 |

端到端实测产物（`build/rw-demo-readings-testRQ9*/testRQ11*.txt`）：

- RQ9：`WHERE t.share_scheme_id = ? AND t.station_id NOT IN (?)`，`params=[schemeId, excluded.toArray()]`，`warning=null`
- RQ11：`WHERE t.share_scheme_id = ? AND (t.station_id = ?)`，`params=[schemeId, stationId]`，`warning=null`

### 与 expect 的差异（取舍，已写进用例注释）

RQ9 的 demo expect 写 `NOT IN (?, ?)`，实现产出 `NOT IN (?)`。**刻意不对齐个数**：demo 的 `excluded` 是
`Arrays.asList(0, -1)` 支撑的局部变量，`excluded.toArray()` 的元素个数静态不可知，渲染成两个 `?` 等于
谎报运行期事实。判据取语义等价——**条件出现 + 列名正确 + 括号保留 + 占位符来源指向调用点实参**。
要严格对齐 `(?, ?)` 需要另做「`List` 局部变量初始化表达式的静态展开」，不在本册最小面内。

### 反向验证（摘机制 → 必红）

把 `WrapperLocator.kt` / `ArgResolver.kt` 回退到基线 `00cee540e`（`git checkout 00cee540e -- <两文件>`），
同 4 条判据重跑：

| 用例 | 摘除后读数 |
|---|---|
| `WrapperRealWorldDemoPreviewTest.testRQ9_varargsColumnParameter` | **红**（ComparisonFailure：WHERE 里没有 `NOT IN`） |
| `WrapperRealWorldDemoPreviewTest.testRQ11_helperInsideCallSiteLambda` | **红**（ComparisonFailure：`and` 分组为空） |
| `WrapperToolClassReproTest.testToolClassColumnParameterBackfilledFromCallSite` | **红**（`NOT IN` 未出现） |
| `WrapperToolClassReproTest.testToolClassInsideLambdaExpressionBodyExpanded` | **红**（`[eq, and, applyStation]`，期望 2 个条件得 1） |

还原（`git checkout HEAD -- <两文件>`）后同一组 4 条 + 上表 6 类 82 例复跑：**全绿**。

### 夹具两处坑（本次实测补的，进用例注释）

1. **工作树里 demo 找不到** → 整套用例 SKIP 却报绿（「空绿」）。补 `../../../mybatis-plus-sql-visualizer-demo`
   候选（工作树比主仓深两层）。
2. **工作树冷沙箱下 `waitUntilIndexesAreReady` 永久空转**：平台扫描 `…/plugins-test/…jar` 抛
   `VfsRootAccessNotAllowedError`，扫描任务被判失败 → 索引永不 ready（不是失败，是卡死）。已在 setUp
   显式 `VfsRootAccess.allowRootAccess(testRootDisposable, <sandbox 版本目录>)`。主仓因沙箱索引已热、
   不触发全量扫描，此前未暴露。

### 未纳入本册

- 缓存失效维度（R3）未改；
- `substituteParameter` 的集合字面量下钻只处理**单元素**位（`singleOrNull()`），`Arrays.asList(a, b)`
  两参形态不下钻——刻意收窄，避免改动既有语义。
- 全量门禁（`testShards` / `verifyGate`）按仓库规则交 CI，本地未跑。
