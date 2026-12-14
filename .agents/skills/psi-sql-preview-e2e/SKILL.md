---
name: psi-sql-preview-e2e
description: 在 MyBatis-Plus SQL 可视化插件仓库里，用非 GUI 的端到端测试验证 Wrapper 方法能正确预览 SQL 与参数（加载真实源码树 + 真实 JDK + demo pom 依赖 jar，走 WrapperLocator → SqlPreviewService.preview 逐条断言，读数落盘、夹具缺件显式失败、已知缺陷做成进度条用例）；同时覆盖在独立工作树里跑这套装置的特有坑（夹具相对路径多级回退、冷沙箱 VfsRootAccess 授权避免索引永久空转、全 SKIP 报绿的「空绿」识别、僵死 test worker 占 jar 锁、修复后回退源文件做反向验证）。当用户要求「非 GUI 端到端验证某 Service 的 wrapper 方法预览 SQL 是否正确」「补 SQL 预览回归用例」「预览值不对怎么定位」「派子智能体在工作树里修并合回」时使用。
allowed-tools:
  - Bash
  - Read
  - Write
  - Edit
  - Glob
  - Grep
---

# PSI 层 SQL 预览端到端验证

在插件仓库内，用**非 GUI** 的 PSI 层集成测试验证「某个 Service 里所有 wrapper 方法都能被定位、能产出正确 SQL 与参数」。

核心链路固定为：

```
真实源码树 → WrapperLocator.locate(file, methodName) → SqlPreviewService.preview(chain) → 断言 WHERE 子句 + 参数名
```

不要走 IDE 手动预览，不要 mock PSI。测试必须吃**真实文件**、**真实 JDK**、**demo pom 声明的依赖 jar**。

## 何时用

- 用户要求「非 GUI 方式端到端验证 XxxService 里所有方法都能正常预览 SQL 且值正确」
- 给已有预览能力补回归用例
- 预览出的 SQL 少了条件 / 参数不对，需要定位是收集层丢链还是解析层丢条件
- 缺陷定位完，要立项、派子智能体在独立工作树修复并合回

## 步骤

### 1. 摸清目标类与测试基建

先读目标 Service，列出所有 public 方法及其 wrapper 形态（实例 helper / 内联链 / 重载 / 泛型 / 可变参 / 嵌套分组 / lambda 内 helper 调用）。

再定位现有测试基建，别自己造轮子：

```bash
# 找已有 PSI 层测试基类与样例
grep -rn "HeavyPlatformTestCase" --include=*.kt src/test
grep -rn "WrapperLocator" --include=*.kt src/test | head
grep -rn "SqlPreviewService" --include=*.kt src/test | head
# 找夹具预检与 demo 仓库路径约定
grep -rn "verifyDemoFixture\|mpv-testing" --include=*.gradle.kts .
```

确认三件事：测试基类（`HeavyPlatformTestCase` 及其子类）、`WrapperLocator` 的入口签名、`SqlPreviewService.preview` 的返回结构（能拿到 where 子句与参数）。

### 2. 先把夹具装起来

新建测试类，放在 PSI 层同包下（`src/test/kotlin/<pkg>/psi/`）。`setUp()` 里做三件事：

1. 加载 demo 仓库的**真实源码树**（含各层自研 wrapper、工具类、实体），作为 `PsiFile` 源
2. 挂**真实 JDK**（否则 `java.util.*` 解析不到）
3. 挂 demo pom 声明的依赖 jar（mybatis-plus、mybatis-plus-join 等），按 pom 实际版本

```kotlin
class XxxPreviewTest : HeavyPlatformTestCase() {
    private lateinit var preview: SqlPreviewService

    override fun setUp() {
        super.setUp()
        attachRealJdk(project)                 // 必须，见「坑」第 2 条
        attachDemoJars(project, DEMO_POM)      // 按 pom 解析出的 jar 列表挂载
        preview = SqlPreviewService(project)
    }
}
```

**demo 仓库路径必须多级回退**：主仓里 demo 在 `../mybatis-plus-sql-visualizer-demo`，而在 `.worktrees/<lane>/` 下要上溯到 `../../../`。硬编码单一路径会让整套用例在工作树里全部找不到夹具（进而变成空绿，见步骤 7）：

```kotlin
private val demoRoot: File? = listOf("../", "../../", "../../../")
    .map { File(it, "mybatis-plus-sql-visualizer-demo") }
    .firstOrNull { it.isDirectory }
```

### 3. 先写探针，再收窄成断言

第一版只打印不校验：把 N 个方法的 preview 结果全部 dump 出来，确认链路能跑通、能拿到 where 子句。跑通后再逐个改成正式断言。

**断言对象**：`whereClause` 片段 + 参数名。**不要断言完整 SQL 字符串**（列顺序、换行、表名格式化都会让断言变脆）。

```kotlin
fun testViaInstanceHelper() {
    val chain = WrapperLocator.locate(file("XxxServiceImpl.kt"), "viaInstanceHelper")
        ?: fail("WrapperLocator 未能定位 viaInstanceHelper")
    val result = preview.preview(chain)
    assertContains(result.whereClause, "share_scheme_id = ?")
    assertContains(result.whereClause, "station_id <> 0")
}
```

每个用例覆盖一个形态：实例 helper、helper 自查询、返回值被重赋值、内联链实参、helper 内联实参、泛型 helper、两参/三参重载、可变参、嵌套分组、call-site lambda 内 helper 调用。

### 4. 跑测试

单类跑，强制 in-process 编译策略（避免 daemon 分片、结果串味）：

```bash
./gradlew test --tests "<pkg>.psi.XxxPreviewTest" \
  -Pkotlin.compiler.execution.strategy=in-process
```

### 5. 读数落盘

在测试里把逐条结果写到 `build/` 下的读数文件（如 `build/<name>-readings-<timestamp>.txt`），格式一行一条：`方法名 | 实际 WHERE | 判定`。这样 CI 失败时不用重跑就能看差异。

汇总读输出末尾的 `Tests: N, Failures: N, Skipped: N`。

### 6. 分类结果并定位根因

把结果分成三类，**不要含糊**：

| 类别 | 处理 |
|---|---|
| 完全对齐 `expect` | 正式断言，保持绿色 |
| 缺条件 / 分组为空 | 进度条用例（见步骤 8），并给根因 |
| 夹具缺失 | 显式失败并给指引（见步骤 7），绝不静默跳过 |

定位根因时按链路二分：**收集层**（wrapper 链有没有进链）vs **解析层**（条件有没有被转换出来）。看 warning 输出——解析层丢弃条件时会点名具体方法（如 `notIn(...)`）。

常见根因模式：

- **形参→实参未替换**：`applyXxx` 的列是形参 `SFunction column`，展开后 `wrapper.notIn(column, …)` 没做实参替换 → 列求不出 → 解析器丢条件。属**缺能力**，不是丢链。
- **lambda 体不跨方法展开**：表达式体 lambda 只做 `collectCallChain`，不调 `expandHelperCalls`，helper 调用被当成未知链方法挂着 → `and` 进链但分组为空。
- **方法解析失败**（`resolveMethod()` 返回 null）：跨方法展开整段不发生，看起来像「丢链」，实为环境问题 → 先排查「坑」1、2。

修复落点通常在 `psi/` 层（`ArgResolver`、`QueryWrapperParser`、`WrapperLocator` 等），**不碰 converter**。

### 7. 夹具缺件：显式失败，不伪装通过

仓库惯例：缺件要**显式记录并早失败**。把目标 demo 文件加进夹具预检（`mpv-testing.gradle.kts` 里的 `verifyDemoFixture`），缺文件时立刻给出指引，而不是等分片跑到一半才红。

测试内部同理：定位不到源码文件、jar 缺失、JDK 未挂载 → `fail("...; 检查 verifyDemoFixture / demo 仓库是否已 clone")`。

**空绿识别（必做）**：就绪门如果用 `Assume` / 提前 `return` 跳过，跑出来会是 `Tests: 11, Failures: 0, Skipped: 11` + `BUILD SUCCESSFUL`——看着绿，其实一条没验。每轮读数必须同时核对：

- `Skipped` 必须为 **0**（本地车道）
- 读数文件里逐条都有实际 WHERE，不是全空

CI 分片没有 `~/.m2`，这套端到端用例本来就会 SKIP——所以 CI 覆盖要靠另加的**内联 Light 夹具**（自造假类型、不依赖 demo 与 jar，放在 `WrapperToolClassReproTest` 之类的地方）。别指望端到端用例在 CI 上守门。

### 8. 已知缺陷做成进度条用例

对确认是「能力缺失」的用例，**不要注释掉、不要宽松断言**。写成断言当前（错误）行为的用例，并加显式标记：

```kotlin
// PROGRESS-BAR: 期望应为 "station_id NOT IN (?)"；
// 修复形参→实参替换后此断言会先红，届时改成正确期望。
fun testViaVarargsHelper() {
    ...
    assertFalse(result.whereClause.contains("NOT IN"))
}
```

这样修好那天测试先红，强制把期望值改成正确值。

**别为了好看而谎报运行期事实**：`excluded.toArray()` 的元素个数静态不可知，渲染成 `NOT IN (?, ?)` 就是编造。此类判据取**语义等价**——条件出现 + 列名正确 + 括号保留 + 占位符来源指向调用点实参。要真给两个占位符，得另做「`List` 局部变量初始化表达式静态展开」，那是另一个活儿。

### 9. 输出结论

给用户一张逐条结果表（方法 / 实际 WHERE / 判定），外加：

- 怎么测的（测试类位置 + 跑的命令 + 读数）
- 未对齐项的根因（点名到函数/文件行）
- 顺带踩到的坑（写进测试注释）
- 下一步修复建议（按层归属）

## 在独立工作树里跑 / 派子智能体修

用户要求「派子智能体、单独工作树完成再合并」时：

```bash
git worktree add .worktrees/<lane> -b <lane> <base-commit>
# 派活：写集限死在 psi/ 层少数源文件 + 测试，禁止跨层改 converter
```

**子智能体报的绿不可信，必须自己复跑。** 典型事故：子智能体报「11 例全绿」，实际是工作树里 `../demo` 不存在、整套用例全 SKIP 的**空绿**。收口前必须自己在工作树里跑一遍并核对 `Skipped: 0`。

合回流程：

```bash
git -C .worktrees/<lane> log --oneline <base>..HEAD   # 核对提交
git merge --no-ff <lane>                              # 合回主干
git worktree remove .worktrees/<lane>
git branch -d <lane>
# 注销并行登记（若有）
```

收口时同时补：计划册实施记录、索引状态、CHANGELOG。

### 修复落点参考（收集层两处）

- **形参→实参替换**：`ChainCallEntry` 加 `argSubstitutions: Map<PsiParameter, PsiExpression> = emptyMap()`（默认空，既有构造点零影响）；`paramSubstitutions(method, call, inherited)` 按位绑实参、只认 `PsiParameter` 身份、变长参数位兜到最后一个形参、helper 套 helper 时用 `inherited` 就地展开；`ArgResolver.substituteParameter` 在分派前整表替换一次，集合字面量（`Arrays.asList` / `List.of`）再下钻一层取元素位（否则值位占位符会写上 helper 的形参名，比不显示更误导）。
- **lambda 体内 helper 展开**：新增 `WrapperLocator.expandLambdaHelperFlows(lambda)`，与 `collectWrapperFlow` **同源**——同一个「实参里有裸引用解析到本 lambda 形参」判据、同一个 `WRAPPER_CROSS_METHOD_MAX_DEPTH`、同一个方法身份 visited 门；嵌套 lambda 子树整棵跳过。`resolveNestedLambda` 合并结果后按位置排序、按 `(文件, 起止偏移)` 去重，并**按 PSI 身份剔除 helper 调用本身**（它是调用不是条件）。

### 反向验证（修完必做）

证明「测试真的在守这个缺陷」，而不是顺带绿：

```bash
git stash push -- <改动的两个源文件>
./gradlew test --tests "<pkg>.psi.XxxPreviewTest" -Pkotlin.compiler.execution.strategy=in-process  # 期望红
git stash pop
./gradlew test --tests "<pkg>.psi.XxxPreviewTest" ...                                              # 复绿
```

写清楚哪几条判据变红（端到端 + 内联夹具各自一条更佳）。

## 坑（务必写进测试注释）

1. **Lombok**：`@Data` 的 getter 是编译期产物，测试环境没有注解处理器 → `Entity::getStationId` 解析失败 → 外层调用 `resolveMethod()` 返回 null → 跨方法展开整段不发生。表现为莫名其妙的假红。解决：挂带注解处理的产物，或避免依赖 Lombok getter 的引用路径。
2. **SDK 默认不挂**：`HeavyPlatformTestCase` 不会给模块挂 SDK，`java.util.List` 都解析不到，`excluded.toArray()` 这类调用的类型退化成 null，同样打断方法解析。必须在 `setUp()` 里显式挂真实 JDK。
3. **断言别锁死完整 SQL**：只断 where 片段和参数名。
4. **别用 mock PSI 走捷径**：mock 掉的正是出问题的那一层，测了等于没测。
5. **工作树里夹具路径要回退**：demo 在 `.worktrees/<lane>/` 下要上溯到 `../../../`，硬编码 `../` 会全 SKIP。
6. **冷沙箱索引永久空转**：工作树首次跑时 `waitUntilIndexesAreReady` 可能卡死（不是失败，是挂几十分钟）。根因是平台扫描 `plugins-test/…jar` 抛 `VfsRootAccessNotAllowedError`，扫描任务被判失败、索引永不 ready。解决：显式放行沙箱根——

   ```kotlin
   VfsRootAccess.allowRootAccess(disposable, sandboxRoot.absolutePath)
   ```

   主仓因为索引是热的，此前从没暴露这个问题。
7. **僵死 test worker 占 jar 锁**：残留的 test worker 进程会占住主仓沙箱的 jar 锁，导致 `prepareTestSandbox` 失败。先查进程年龄，`kill -9` 掉再跑。
8. **全 SKIP 报绿**：见步骤 7。每轮都核对 `Skipped: 0`。
9. **全量门禁不在本地跑**：仓库规则是 `testShards` / `verifyGate` 交 CI，本地只跑定向用例；如实说明「全量门禁未在本地跑」。

## 完成标准

- 目标类中每个方法都有对应用例，全部跑过（绿或进度条红）
- 读数文件落在 `build/` 下，可追溯，且 `Skipped: 0`
- 夹具缺失路径会早失败并给指引，CI 另备不依赖 demo 的内联夹具
- 未对齐项有根因说明和进度条用例兜底
- 修复项做过反向验证（回退源文件必红、还原必绿）
- 测试注释里记录了 Lombok / SDK / 路径回退 / VfsRootAccess 四个坑

## 分层用例的盲区（2026-12-10 真机验收补，见 LESSONS L160）

判定层 / 渲染层 / 接线层各自写用例时，**每层只证明「这层的输入→输出」对**，证明不了上游会把正确输入递过来。
FR-0050 就是这么翻车的：判定层 6 例、渲染层 5 例全绿，真机上注解模版从不生效——因为
`resolveAnnotationTemplate` 只按「实参 == 锚点 / 实参是锚点祖先」匹配消费调用，而真机锚点是**变量声明**上的标识符，
调用实参是 `PsiReferenceExpression`，两者既非祖先也非相等，候选列表恒空。

写这套 E2E 时固定补一条**从真实锚点起步**的用例：

```kotlin
// 锚点取「变量声明里的标识符」，不是直接把手搓的 call 传给下游函数
val anchor = PsiTreeUtil.findChildrenOfType(file, PsiIdentifier::class.java)
    .first { it.text == "qw" && it.parent is PsiVariable }
val service = project.getService(SqlPreviewService::class.java)
val template = service.resolveAnnotationTemplate(anchor, wrapperVariableName(anchor))
assertNotNull(template)   // 摘掉跨层判据这条必红
```

判据：**如果某条用例是「直接构造 X 调 Y」，它就覆盖不了「X 从哪来」**——链路上每个接缝（锚点→调用、调用→判定、判定→渲染、渲染→面板）都要有一条真实形态用例，其中至少一条从锚点起步。
