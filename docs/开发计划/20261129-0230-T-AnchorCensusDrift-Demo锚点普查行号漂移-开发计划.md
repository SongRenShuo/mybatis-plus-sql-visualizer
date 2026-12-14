# Demo 锚点普查行号漂移（T-AnchorCensusDrift，D279）

- **日期**：2026-11-29 02:30
- **编号声明**：本册新占 **D279**（D278~D283 主控逐号实测全 docs 零命中，见 D278 册编号声明）。下一全新 **D280 / V256 / O-171**。
- **来源**：CI 长期红项。`DemoMpChainAnchorCensusTest.testRealUserServiceImpl_行标记普查与链锚点行` 在 master 上连续多轮红，历史 run `46159000531` / `46168274591` / `46171528651` 均有。
- **归属判定**：D264 计划册「与既有失败的区别」节已销号——与 D264 无关。本册独立处理。

---

## 一、现象（主控实测，非推断）

CI 读数（run `46168274591` 分片 3、`46159000531` 分片 1，两轮一致）：

```
DemoMpChainAnchorCensusTest > testRealUserServiceImpl_?????????? FAILED
链锚点行 = [36, 53, 65, 79, 94, 108, 120, 134, 147, 159, 172, 186, 200, 211, 227, 228, 241]
期望包含 = [36, 49, 104]
```

## 二、根因：测试硬编码行号，demo 文件加过注释导致漂移

`DemoMpChainAnchorCensusTest.kt:83-87`：

```kotlin
// 判据 1：wrapper 变量声明行（demo 36/49/104）必须有链锚点
assertTrue(
    "queryWrapper/updateWrapper 声明行(36/49/104)应有链锚点，实际=$chainLines",
    chainLines.containsAll(listOf(36, 49, 104)),
)
```

主控读真实 demo 文件（`mybatis-plus-sql-visualizer-demo/mybatis-plus-demo/src/main/java/cn/song/mybatisplusdemo/service/impl/UserServiceImpl.java`，259 行）：

| 行号 | 内容 | 是否 wrapper 声明 |
|---|---|---|
| 36 | `LambdaQueryWrapper<User> queryWrapper = new LambdaQueryWrapper<>();` | ✅ 是 |
| **49** | `     * 运行时仅非 null 字段生效。</p>` | ❌ **注释行** |
| **104** | `     * QueryWrapper exists / notExists 子查询` | ❌ **注释行** |

全文件真实 wrapper 声明行（`grep -n "Wrapper<.*> .*= *new "`）：

```
36, 53, 65, 79, 94, 108, 120, 134, 147, 186, 200, 211
```

**结论**：测试写死「49 / 104 是声明行」，但 demo 文件在两次记录的间隙里**加了注释/D255 setEntity 用例段**（45-52 行是 `listBySetEntity` 的 KDoc），把后续声明行整体下推。`36` 恰好没被推动所以仍对，`49` / `104` 双双落到注释上。

这不是插件缺陷——`chainLines` 里的 `53 / 65 / 79 / 94 / 108` 正是真实的声明行，插件工作正常。**是测试夹具脆性**：行号是外部文件的物理位置，任何一次 demo 编辑都会漂。

## 三、修法（按稳健性从高到低，推荐第 1 种）

### 方案 1（推荐）：断言「声明行的语义」而非「行号」

不写死行号，改为：从 PSI 里找出所有 `PsiLocalVariable`，其 initializer 是 `new XxxWrapper<>()`，取其声明行；断言这些行**全部**在 `chainLines` 里。

```kotlin
val declLines = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiLocalVariable::class.java)
    .filter { it.initializer?.text?.contains("Wrapper") == true }
    .map { doc.getLineNumber(it.textRange.startOffset) + 1 }
    .filter { line -> /* 该行确实是 wrapper 构造，非注释 */ }
assertTrue("所有 wrapper 声明行都应有链锚点，缺失=${declLines - chainLines}",
    chainLines.containsAll(declLines))
```

好处：demo 再加注释、再加用例都不会红；并且断言强度**更高**（现在是全部声明行，而非写死的 3 个）。

### 方案 2：行号提取做成常量 + 前置校验

保留行号断言，但先从 demo 文件里 grep 出真实声明行，与写死值比对，不一致就 fail 并提示「demo 已变更，请更新期望值」。

好处：显式暴露 demo 变更。坏处：每次 demo 改动仍要人工更新——**治标不治本**。

### 方案 3：删除判据 1，只保留 println 普查

最省事但丢失守卫价值。**不推荐**。

**取方案 1**。若实施中发现 PSI 遍历拿不到全部声明行（如 `var` 声明、局部 `Wrapper` 形参），改用方案 1 + 保留原行号断言作为**附加**信息（println 打印，不断言）。

## 四、必须同时处理的同类脆性

`grep -n "containsAll\|listOf(3[0-9]\|listOf(4[0-9]\|listOf(10[0-9]" src/test/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/` —— 同包内若还有别处写死 demo 行号的断言，本册一并收口。这条是**强制交付物**（同类缺陷要全仓一起修，见 docs/LESSONS.md 的同类排查纪律）。

## 五、待验证前提

| # | 前提 | 证伪方式 |
|---|---|---|
| V1 | 插件在 53/65/79/94/108 这些真实声明行上确实画了链锚点 | 跑一次用例看 `[CENSUS]` 输出（当前读数已含这些行，成立） |
| V2 | PSI 遍历能拿到全部 wrapper 声明（含 `var`） | 改完跑一次，比对 `declLines` 与 grep 结果 |
| V3 | 同包内无其他写死 demo 行号的断言 | `grep -rn "36\|49\|104"` 逐个看上下文 |

## 六、验收口径

1. 改后 `DemoMpChainAnchorCensusTest` 在**当前 demo 文件**上全绿
2. **反向验证**：把 demo 文件复制一份、在文件头插 5 行空行，改后用例**必须仍绿**（证明不依赖行号）；原用例（未改前）在这种改动下应红——两组读数都贴
3. 只跑 `--tests "*DemoMpChainAnchorCensusTest"`，不跑全量

## 七、注意

- **不要改 demo 仓的文件**。本册修的是测试的断言方式，不是把 demo 行号改回去——后者只是把下一次漂移推后。
- demo 目录由 `demoRoot = File("..", "mybatis-plus-sql-visualizer-demo/...")` 定位，**依赖同级目录存在**。CI 上该目录来自哪个快照（`dev-support/test-demo/demo-revision.txt`）需在实施记录里写明，否则「本地绿 CI 红」无法归因。

---

## 八、实施记录（2026-11-29，D279 实施者）

### 8.1 根因复核（自行验证，与计划一致）

主控读到的现状在实施机上逐字复核成立：

- 真实 demo 文件 `UserServiceImpl.java`（259 行）的真实 wrapper 声明行（按**声明类型**含 `Wrapper` + `=` 判定，含 `Wrappers.*` 工厂形态）：
  `36, 53, 65, 79, 94, 108, 120, 134, 147, 159, 186, 200, 211`（13 条；159 是 `= Wrappers.<User>lambdaQuery()`，纯 `grep "Wrapper<.*> .*= *new "` 取不到，PSI 能取到）。
- 写死值 `49` / `104` 现行内容分别是 KDoc 注释 `* 运行时仅非 null 字段生效。</p>` 与 `* QueryWrapper exists / notExists 子查询`，确认已漂。
- demo 文件未改动（验收后 `md5sum` 仍是 `f71df03812bbf1a65653670404f0f3e6`）。

### 8.2 修法（取方案 1，未降级）

`DemoMpChainAnchorCensusTest.testRealUserServiceImpl_行标记普查与链锚点行` 的判据 1 改为：

1. `PsiTreeUtil.collectElementsOfType(file, PsiLocalVariable::class.java)` 取全部局部变量；
2. `isWrapperDeclaration` 按**声明类型文本含 `Wrapper`** 判定（`var` 才回退看初始化式，避免假红）；
3. 断言 `chainLines.containsAll(declLines)`——由写死 3 行升级为**全部声明行**，断言强度更高；
4. 防「空绿」：先断言 `declVars.size >= 3`（PSI 取空时 `containsAll` 恒真会变成假绿）。
5. 原写死行号 `listOf(36,49,104)` 保留为 **println 报告**（打印三行现行内容与 `漂移=` 集合），不再参与断言。

> PSI 实际取到 13 条声明（含方案里担心的 `var`/形参边界：demo 无 `var`、无 wrapper 形参，见 8.5 V2）。**无需**降级到「方案 1 + 保留写死断言」。

### 8.3 三组读数

**(a) 改后（当前 demo 文件，`ee14d44d`）**——`./gradlew test --tests "*DemoMpChainAnchorCensusTest"`：**6/6 PASS**，`BUILD SUCCESSFUL`。普查输出：

```
[CENSUS] 链锚点行(SqlGutterLineMarkerProvider)=[36, 53, 65, 79, 94, 108, 120, 134, 147, 159, 172, 186, 200, 211, 227, 228, 241]
[CENSUS] wrapper 声明行(PSI)=[36, 53, 65, 79, 94, 108, 120, 134, 147, 159, 186, 200, 211]
[CENSUS] 原写死行号=[36, 49, 104] 现行内容=36:'LambdaQueryWrapper<User> queryWrapper = ' | 49:'* 运行时仅非 null 字段生效。</p>' | 104:'* ... exists / notExists 子查询' 漂移=[49, 104]
```

13 条声明行全部在链锚点集合内；`172/227/228/241` 是链根/调用行，不影响 `containsAll`。

**(b) 抗漂移证明：改后逻辑 + 漂移副本**——把 demo 树复制到 `build/d279-drift-proof/`（**原文件不动**），文件头插 5 行空行（`sed` 后真实声明行整体下移 5 行 → `41,58,70,84,99,113,125,139,152,164,191,205,216`），临时以 `-Dmpvs.demoRoot` 指向副本（`build.gradle.kts` 的 `test` 任务临时加 `systemProperty` 透传，验完即还原）：**6/6 PASS**，`BUILD SUCCESSFUL`。

```
[CENSUS] wrapper 声明行(PSI)=[41, 58, 70, 84, 99, 113, 125, 139, 152, 164, 191, 205, 216]
[CENSUS] 原写死行号=[36, 49, 104] ... 漂移=[36, 49, 104]
```

声明行整体位移 5 行后断言仍绿，且 `漂移=[36,49,104]`（写死值在副本里已 100% 失效）——证明新断言**不依赖物理行号**。

**(c) 抗漂移证明：改前逻辑 + 同一漂移副本**——临时写 `D279LegacyRedProofTest`（**一字不改**复用原 `chainLines.containsAll(listOf(36,49,104))` 断言，指向同一副本）：**1 FAIL**，`AssertionFailedError: ... 声明行(36/49/104)应有链锚点，实际=[41, 58, 70, ... 246]`。验完删除临时测试文件。

> 结论：同一份漂移副本，新逻辑绿、旧逻辑红。两组读数与 (a) 构成完整证据链。**(b)(c) 的临时 `systemProperty` 透传与临时测试文件均已还原/删除**（`git diff build.gradle.kts` 为空）。

### 8.4 同包同类脆性排查（强制交付物）

`grep -rn "containsAll|listOf(36|listOf(49|listOf(104" src/test/kotlin/.../ui/gutter/` → 仅命中本类 `:86`（即被修的那一处）。逐条普查同包其余「加载真实 demo 文件」的测试：

| 文件 | 是否写死 demo 行号 | 结论 |
|---|---|---|
| `DemoMpChainAnchorCensusTest.kt` | 改前 `listOf(36,49,104)` | **已修**（本册） |
| `DemoRecognitionTest.kt` | 否——按「方法名 + 图标数/链根图标分布」断言，`lineOf()` 只用于失败信息 | **天然正确**，不改 |
| `DemoEmbeddedPrefixReproAnchorTest.kt` | 否——按「调用数 3 + 每调用恰 1 图标」断言 | **天然正确**，不改 |
| `DemoJarModelReproAnchorTest.kt` | 否——按「调用数 2 + 每调用恰 1 图标」断言 | **天然正确**，不改 |
| 其余 34 个 gutter 测试 | 否——用内联 `configureByText` 夹具，不读物理 demo 文件 | **必须不改**（不涉真实文件行号） |

同包外另有 10 个测试加载 demo 仓，但均按语义/内容断言（抽查 `converter/jpa/DemoJpaSqlPipelineTest`、`psi/jpa/JpaJar*`），**未发现写死 demo 行号**。

### 8.5 待验证前提结论

| # | 前提 | 结论 |
|---|---|---|
| V1 | 插件在真实声明行上确实画了链锚点 | **成立**：13 条声明行全在 `chainLines` |
| V2 | PSI 遍历能拿到全部声明（含 `var`） | **成立**：拿到 13 条，与声明类型 grep 完全一致；demo 无 `var` 声明，`var` 回退分支保留但本文件未触发 |
| V3 | 同包内无其他写死 demo 行号的断言 | **成立**：仅本类一处（8.4） |

### 8.6 demo 快照归因（§七 要求）

`dev-support/test-demo/demo-revision.txt` = **`ee14d44d`**（`ee14d44d04267eacb6a08bec8f1670fc977bc360`，2026-11-27，「`custom-wrapper-demo` 的 Wrapper 工具类七形态语料随 D264 进快照」）。

- 本地实施机 demo 仓 HEAD **正是** `ee14d44d`（`git rev-parse HEAD` 实测相同），且 49 行在该 rev 上就是 KDoc 注释——**本地与 CI 用的是同一份 demo 内容**，故 CI 红在本地可 1:1 复现，「本地绿 CI 红」不成立（本册之前是「本地也红」，与 CI 同因）。
- CI 侧由 `dev-support/test-demo/setup-test-env.sh|ps1` 按 `demo-revision.txt` 检出该快照，测试 `demoRoot = File("..", ...)` 依赖同级目录。

### 8.7 提交

- `c797fdb44` — `test(gutter): D279 锚点普查改按 PSI 取声明行，不再写死 demo 行号`
  （分支 `t-d279-anchor-drift`，含本计划册 §八 实施记录；2 files changed, 242 insertions(+), 4 deletions(-)）

### 8.8 复跑口径

只跑 `--tests "*DemoMpChainAnchorCensusTest"`（及反向验证的临时类），未跑全量、未 `clean`、未 `--stop`。并行隔离用临时 `sandboxContainer=build/mpsv-d279`，已还原（`git diff build.gradle.kts` 空）。

