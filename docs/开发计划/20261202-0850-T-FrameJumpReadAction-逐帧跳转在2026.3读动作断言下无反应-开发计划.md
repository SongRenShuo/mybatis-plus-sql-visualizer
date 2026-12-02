# T-FrameJumpReadAction —— 逐帧跳转在 2026.3 读动作断言下「点了没反应」

- 任务编号：T-FrameJumpReadAction
- 立项时间：2026-12-02 08:50
- 触发：用户 2026-12-02 08:48 报「上次修复的很多堆栈信息点击跳转都没有反应了」，日常 IDEA 2026.3 复现，附「调用栈 · scheduling-1」弹层截图（`invoke` / `selectOne` / `selectById` / `pollUser` 四帧可见）
- 关联：T-StackFrameJumpAnchor（上一轮修复，`711b82911`）、T-StackHoverUi（弹层本体）
- 报障版本：`MyBatis SQL Visualizer 2026.12.1-beta.2`（**已含上轮修复**），IDE `IntelliJ IDEA 2026.3 Build #IU-263.7307.200`，`JDK 25.0.4.1`

---

## 一、取证（用户 idea.log 原文，非推断）

日志：`%LOCALAPPDATA%\JetBrains\IntelliJIdea2026.3\log\idea.log`

| 读数 | 值 |
|---|---|
| `Read access is allowed from inside read-action only` 出现次数 | **78** |
| `Plugin to blame: MyBatis SQL Visualizer version: 2026.12.1-beta.2` | **19** |
| 栈里指向我们代码的行 | `FrameJumpAnchorKt.openFrameJump(FrameJumpAnchor.kt:314)` × **22** |

异常头：

```
com.intellij.openapi.diagnostic.RuntimeExceptionWithAttachments: Read access is allowed from
inside read-action only (see Application.runReadAction()); If you access or modify model on EDT
consider wrapping your code in WriteIntentReadAction
  at com.intellij.util.concurrency.ThreadingAssertions.createThreadAccessException(ThreadingAssertions.java:328)
  ...
  at com.intellij.ide.util.EditSourceUtil.canNavigate(EditSourceUtil.java:91)
  at com.intellij.ide.util.EditSourceUtil.getDescriptor(EditSourceUtil.java:41)
  at com.intellij.psi.impl.PsiElementBase.doNavigate(PsiElementBase.java:207)
  at com.intellij.psi.impl.PsiElementBase.navigate(PsiElementBase.java:201)
  at cn.song.mybatisplus.visualizer.ui.FrameJumpAnchorKt.openFrameJump(FrameJumpAnchor.kt:314)
  at cn.song.mybatisplus.visualizer.ui.StackFrameHover.navigateTo(StackFrameHover.kt:350)
  at cn.song.mybatisplus.visualizer.ui.StackFrameHover$buildContent$tree$1$2.mouseClicked(StackFrameHover.kt:259)
```

其中一条完整链暴露了断言触发点（编译类的方法导航要解析 source mirror）：

```
EditSourceUtil.canNavigate → ClsMethodImpl.getNavigationElement(ClsMethodImpl.java:293)
  → ClsMethodImpl.getSourceMirrorMethod(ClsMethodImpl.java:267) → calcSourceMirrorMethod
  → MethodSignatureUtil.areParametersErasureEqual → TypeConversionUtil.erasure
  → PsiClassReferenceType.resolve → ClsJavaCodeReferenceElementImpl.resolveElement
  → JavaPsiFacadeImpl.findClass   ← 需要读访问
```

### 一·补 2026.2.1 录制沙盒复验（2026-12-02 09:05~09:09，用户手工复现）

沙盒：`-PgifRecord=true`（平台 **2026.2.1**，容器 `sql-visualizer-recording/sandbox-live/MPSV-GifFresh`）。用户在同一弹层点帧后，日志读数：

| 读数 | 值 |
|---|---|
| `Read access is allowed from inside read-action only` | **11** |
| `Plugin to blame: MyBatis SQL Visualizer` | **63** |
| `Slow operations are prohibited on EDT` | **201** |

栈里出现的位置**比 2026.3 更多**，分两类：

1. `openFrameJump(FrameJumpAnchor.kt:314)` —— 与 2026.3 同因（`navigate` 的懒解析）。
   2026.2.1 的具体路径是 `ClsMethodImpl.getNavigationElement → ClsFileImpl.getClasses → getStub → getStubTree → assertReadAccessAllowed`。
2. **`planFrameJump(286) → resolveFrameTarget(166) → resolveFrameTargetUnderRead(169/170) → findPsiClass(215/218) → findPsiMethod(235)`** —— 这一路是**另一类问题**：`findClass` 在 EDT 上访问索引，触发 `SlowOperations.assertSlowOperationsAreAllowed ← FileBasedIndexImpl.ensureUpToDate ← StubIndexEx.getContainingIds ← JavaFullClassNameIndex.getClasses`。即**包在 `ReadAction.compute` 里也不够**：读动作只解决「读访问」，解决不了「EDT 上访问索引」这条独立禁令。

⇒ 修法必须**同时**做两件事：**解析挪出 EDT**（后台读动作）+ **导航在 EDT 上用 `WriteIntentReadAction`**。只包 `navigate` 只能修掉症状 1，症状 2 仍在（用户会继续看到 SEVERE 日志、大工程上还会卡 UI）。

### 一·补二 反编译用户 2026.3 平台取证（2026-12-02 10:22，用户要求佐证「本地证不了」的那一环）

平台：`C:\Users\USER\AppData\Local\Programs\IntelliJ IDEA`，`build.txt` = **IU-263.7307.200**（与报障日志同版）。三处实证：

**① 断言文案就是平台自己的**（`intellij.platform.core.jar` → `ThreadingAssertions.class` 常量池）：

```
Read access is allowed from inside read-action only (see Application.runReadAction())
If you access or modify model on EDT consider wrapping your code in WriteIntentReadAction
```

**② `navigate` 确实会去解析 navigation element**（`EditSourceUtil.canNavigate` 字节码）：

```
16: invokeinterface  // InterfaceMethod com/intellij/psi/PsiElement.getNavigationElement:()Lcom/intellij/psi/PsiElement;
```

即「点一下 → canNavigate → 取导航元素」这一步就会碰到编译类的 source mirror 解析——与用户栈里 `ClsMethodImpl.getNavigationElement → getSourceMirrorMethod` 对得上。

**③ 决定性发现：`WriteIntentReadAction` 的重载在 2026.3 改名，我们上一版的写法运行期必炸**

| 平台 | `WriteIntentReadAction` 公开方法（javap） |
|---|---|
| 2024.3.7.1（编译基准） | `run(Runnable)`、**`run(ThrowableRunnable)`**、`compute`、`computeThrowable` |
| 2026.3（报障平台） | `run(Runnable)`、**`runThrowable(ThrowableRunnable)`**、`compute`、`computeThrowable` |

而上一版代码写的是 `WriteIntentReadAction.run<RuntimeException> { … }`，编译产物实证：

```
javap -c FrameJumpAnchorKt.class
11: invokestatic  // Method com/intellij/openapi/application/WriteIntentReadAction.run:(Lcom/intellij/util/ThrowableRunnable;)V
```

**2026.3 里这个方法不存在** ⇒ 点帧时 `NoSuchMethodError` → 被 `catch (Throwable)` 兜住 → `warn` + 退回 `OpenFileDescriptor` **只打开文件、不落方法**。观感是「跳了但没定位到方法」的静默降级——比「点了没反应」更难发现。

**同一条早已在册**：`execute/DataSourceSelector.kt` 的重载选型注记写明「`compute(ThrowableComputable)` 仅 243 有——262 把它改名 `computeThrowable`（`run(ThrowableRunnable)` 同步改名 `runThrowable`）……编译期引用在 262 运行时直接 `NoSuchMethodError`（2026-11-02 用户真机二次实测）」。本轮首版没照这条办，把它当成了「243~262 交集」。

**旁证订正（2026-12-02 11:30）**：先前记的「`runIde -PgifRecord=true` 修复前编译失败＝旧重载在新平台不存在」**不成立，已撤回**。那两次失败的真实原因是环境：① 11:22 的 `:compileKotlin` 报 `mcp/SqlVisualizerCheckSqlTool.kt` 的 `Unresolved reference 'mcpserver'`；② 11:27:57 报 `JpaInheritanceMatrixJarTest.kt:324 Unclosed comment`——同一时刻工作树里有**另一会话在并发改文件**（`TableInfo.kt` / `JpaEntityResolver.kt` / `JpaMetadataReader.kt` / `SqlPreviewService*.kt` 11:19 修改，`JpaInheritanceMatrixJarTest.kt` 11:27:38 仍在写），两路构建撞在一起。且 2026.2.1 平台实际**带** `plugins/mcpserver`（`idea-2026.2.1-win/build.txt` = `IU-262.9437.185`），模块本身不缺。

真正成立的证据只有两条，够用：① 2026.3 `WriteIntentReadAction` 的方法表里没有 `run(ThrowableRunnable)`（javap）；② 我们的编译产物引用的是 `run:(Lcom/intellij/util/ThrowableRunnable;)V`（javap -c）。两者一对照即 `NoSuchMethodError`。

**修法**：改用两平台都有的 `run(Runnable)`：

```kotlin
WriteIntentReadAction.run(Runnable { element.navigate(true) })
```

并加**守卫规则五**（`FrameJumpNavigateGuardTest`）：出口函数体必须出现 `WriteIntentReadAction.run(Runnable`，不得出现 `WriteIntentReadAction.run<`（带类型实参）。反向：改回 `run<RuntimeException>` → **10 例 1 红**，还原复绿。

## 二、根因

**一句话**：`openFrameJump` 把 `PsiElement.navigate(true)` 直接放在 EDT 上裸调；2026.x 的 `navigate` 内部会做一次**懒解析**（编译类的 `getSourceMirrorMethod` 查找），这一步需要读访问，平台在 2026.x 用 `ThreadingAssertions` 硬断言拦下并抛 `RuntimeExceptionWithAttachments`；异常落在 Swing 鼠标回调里被吞掉 ⇒ **点了什么都不发生**。

上一轮（`711b82911`）只把**类/方法解析**（`resolveFrameTarget`）包在 `ReadAction.compute` 里，**没有覆盖 `navigate()` 自身的那次解析**——这是漏点：

```kotlin
is FrameAnchor.AtMethod -> (target.psiMethod ?: target.psiClass)?.navigate(true)   // ← :314，无读动作
is FrameAnchor.AtClass  -> target.psiClass?.navigate(true)                          // ← 同病
```

### 为什么只坏「很多」而不是「全部」

| 分支 | 是否做 PSI 解析 | 2026.3 表现 |
|---|---|---|
| `AtLine`（源码 + 行号落在方法区间）→ `OpenFileDescriptor(...).navigate(true)` | 否 | **仍可用**（`pollUser:40` 这类正常） |
| `AtMethod`（库类帧 / 无行号帧 / 越界帧）→ `psiMethod.navigate` | **是** | 抛断言 ⇒ 无反应 |
| `AtClass`（方法没找到）→ `psiClass.navigate` | **是** | 同上 |

用户看到的就是：`pollUser` 能跳，`invoke` / `selectOne` / `selectById` 这类全哑——与截图四帧的分档完全吻合。

### 为什么上一轮沙盒验收没抓到（本轮最重要的教训）

沙盒是 `-PgifRobotServer=true` 的**默认开发态 = 平台 2024.3.7.1**，该平台**没有**这条线程断言，所以四帧全中、日志干净。**验收环境（2024.3.7.1）≠ 报障环境（2026.3）**——跨平台的线程/读动作断言在新平台才生效，旧沙盒结构性地测不出来。这条必须进 `docs/LESSONS.md`（见 §六 S5）。

## 三、方案

### S1 两段式：解析下后台 + 导航在 EDT 用写意图读动作（主修）

**（2026-12-02 09:09 修订：原方案只包 `navigate`，2026.2.1 沙盒复验证明不够——`findClass` 在 EDT 上访问索引另有一罪，见 §一·补。）**

**第一段：解析挪出 EDT。** `planFrameJump` 改为后台执行：

```kotlin
ReadAction.nonBlocking<FrameJumpPlan?> { buildFrameJumpPlan(frame, resolveFrameTarget(project, frame)) }
    .expireWhen { Disposer.isDisposed(hover) }          // 弹层/面板已销毁则丢弃
    .finishOnUiThread(ModalityState.any()) { plan -> plan?.let { openFrameJump(project, it) } }
    .submit(AppExecutorUtil.getAppExecutorService())
```

- 点击后**立即** `cancelPopup()`（现在是导航前才关），避免异步回来时弹层还挂着。
- 解析结果里带 `virtualFile` / `psiMethod` / `psiClass`；`PsiElement` 在后台读动作里取到后带到 EDT 使用是平台允许的（元素有效性用 `isValid` 兜一层）。

**第二段：导航统一出口 + 写意图读动作。** `AtMethod` / `AtClass` 以及 `AtLine` 的 `psiClass` 兜底全部改走：

```kotlin
/** 唯一导航出口（2026.x：navigate 内部会解析 source mirror，必须在写意图读动作内）。 */
private fun navigatePsiUnderWriteIntent(element: PsiElement?) {
    if (element == null || !element.isValid) return
    WriteIntentReadAction.run<RuntimeException> { element.navigate(true) }
}
```

选 `WriteIntentReadAction` 而不是 `ReadAction` 的依据有两条，都是硬证据：
1. 平台报错原文直接点名 —— `consider wrapping your code in WriteIntentReadAction`；
2. 本仓既有先例同口径 —— `execute/DataSourceSelector.kt` / `DataSourceSelectorConsole.kt` 在 EDT 上 attach 控制台（同为「导航/挂载编辑器」性质）就用 `WriteIntentReadAction.compute`，注释写明「既非 plain ReadAction」。
   API 存在性已核（2024.3.7.1 的 `util-8.jar`）：`WriteIntentReadAction.run(ThrowableRunnable)` / `run(Runnable)` / `compute(Computable)` 四个入口齐全，编译期可用。

### S2 「绝不静默」兜底（防复发成哑巴）

`navigate` 是异步打开编辑器，失败没有返回值可判；因此把整个 `openFrameJump` 包一层：

```kotlin
try { ...原逻辑... }
catch (t: Throwable) {
    LOG.warn("[stack-jump] navigate failed, fallback to open file: ${plan.target.label}", t)
    val vf = plan.target.virtualFile
    if (vf != null) runCatching { OpenFileDescriptor(proj, vf).navigate(true) }
}
```

原则：**任何导航异常至少要打开文件**，并在 debug 读数里留 `reason=NAV_FALLBACK`。上一轮的「不制造已跳转假象」针对的是「解析不到」，不适用于「解析到了但导航炸了」——后者必须留痕。

### S3 静态守卫（把这次漏点钉住）

新增 `src/test/kotlin/.../ui/FrameJumpNavigateGuardTest.kt`（源码扫描，同 `PluginXmlStructureGuardTest` / `BundleParityGuardTest` 风格）：

- `ui/FrameJumpAnchor.kt` 里 `.navigate(` 的出现**只允许在 `navigatePsiUnderWriteIntent` 函数体内**（用函数切片断言，出现次数与位置双查）；
- 该函数体必须含 `WriteIntentReadAction`；
- 反向：把函数体里的 `WriteIntentReadAction.run` 摘成裸调用 → 守卫必红。

### S4 验证环境必须换到 2026.x

本轮**不能再用 2024.3.7.1 沙盒做终判**。两条路，建议都走：

1. `./gradlew runIde -PgifRecord=true -PgifRobotServer=true --args=<demo>`（平台 **2026.2.1**，沙盒 `MPSV-GifFresh`）——先在 `idea.log` 里**确认该断言能复现**（关键：不复现就只能靠用户 2026.3 终判，此时不得声称「沙盒已验证」）；
2. 用户 2026.3 真机复验（唯一权威判据）。

### S5 账

- `CHANGELOG.md` `[Unreleased]` 一条（用户可感修复，带哈希）；
- 计划册 §八 实施记录 + 索引状态；
- **`docs/LESSONS.md` 新增 L132**（标题拟：「验收沙盒的平台版本必须与报障平台同代；跨版本的线程断言测不出来」），证据引本轮日志读数与「2024.3.7.1 四帧全中 / 2026.3 帧帧抛断言」的对照。

## 四、待验证前提（实施前先证伪）

- **P-1**：`WriteIntentReadAction.run { element.navigate(true) }` 在 2026.x 上能解掉断言且真正打开编辑器（导航内部 attach 编辑器属写意图路径）。若仍抛，改为「先 `WriteIntentReadAction.compute { element.navigationElement }` 取导航元素，再在 EDT 上对导航元素 `navigate`」（二次解析命中 `PsiDependentCache`，不会再走断言路径）。
- **P-2**：`AtLine` 的 `OpenFileDescriptor(...).navigate(true)` 不需要读动作（现状可用，本轮不动它；若 P-1 的包裹方式证明无害，可一并收进同一出口求一致）。
- **P-3**：2026.2.1 沙盒是否已具备该断言——决定本轮能否沙盒闭环，见 S4。
- **P-4**：兜底 `OpenFileDescriptor(proj, vf)` 对 jar 内 `.class` 的落点（打开反编译视图首页），作为「最低限度有反应」可接受。
- **P-5**：后台解析拿到的 `PsiElement` 带回 EDT 后仍可用（`isValid` 兜底；索引重建窗口内可能失效 → 失效即走兜底打开文件）。
- **P-6**：异步化后「解析不到要发轻通知」这条不能丢——通知在 `finishOnUiThread` 里发（`notifyJumpNotFound` 已是 EDT 安全）。
- **P-7**：点击即关弹层后，用户感知是「点了 → 文件开了」；解析慢时（大工程首次索引）会有几百毫秒空窗，可接受（比点了没反应强）。
- **P-8（2026-12-02 反编译证实，已修）**：`WriteIntentReadAction` 的 `run(ThrowableRunnable)` / `compute(ThrowableComputable)` 自 2026.2 起分别改名 `runThrowable` / `computeThrowable`。本地编译基准 2024.3.7.1 只认旧名 ⇒ **编译期绿、2026.3 运行期 `NoSuchMethodError`**。跨平台只能引用两版都在的交集：`run(Runnable)` / `compute(Computable)`。判据由守卫规则五钉住。

## 五、验收判据

1. **2026.3 真机（唯一权威）**：四帧全部有反应且落点与上轮一致 —— `invoke:425`→`SqlSessionInterceptor.invoke`、`selectOne:160`→`selectOne`、`selectById`→`BaseMapper.selectById`、`pollUser:40`→源码第 40 行。
2. **日志清零（三类都要清）**：操作同一批帧后，`idea.log` 里
   - 不再有 `Read access is allowed from inside read-action only`；
   - 不再有 `Plugin to blame: MyBatis SQL Visualizer`；
   - `Slow operations are prohibited on EDT` 里**不再出现 `FrameJumpAnchorKt` 帧**（2026.2.1 基线：201 次，其中含 `findPsiClass:215`）。
3. **静态守卫**：`FrameJumpNavigateGuardTest` 绿；反向（摘掉写意图读动作）必红。
4. **不回归**：定向 4 类 49 例仍 0 失败；`StackFrameHoverClickTest` 的「不得产出带行号跳转」断言仍绿。
5. **诚实口径**：若 P-3 证伪（2026.2.1 不复现该断言），计划册与结论里必须写「沙盒未能复现，终判来自用户 2026.3 真机」，不得以 2024.3.7.1 的绿读数充当验证。

## 六、不做 / 边界

- 不改 digest 契约（agent 侧零改动）。
- 不动日志面板的「位置」跳转链（`LogEntryJumpOps` / `EntryJumpResolver`）——它走 `OpenFileDescriptor`，不受本缺陷影响。
- 不把「解析不到」的轻通知改成兜底打开（那是另一语义：类都没解析到，没有文件可开）。
- 不为绕过平台断言而引入 `invokeLater` 包装（把异常推迟到另一事件，反而更难取证）。

## 七、实施记录

实施时间 2026-12-02，commit `349a14f61`（`fix(ui): 调用栈逐帧跳转改走写意图读动作，修 2026.3 点击无反应（T-FrameJumpReadAction）`）。

### 改动文件

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/FrameJumpAnchor.kt` | 新增唯一出口 `navigatePsiUnderWriteIntent`（内部 `WriteIntentReadAction.run<RuntimeException>`）；`openFrameJump` 拆出执行本体 `executeFrameJump` 并整体包 `catch (Throwable)`（fatal 透传 + warn 留痕 + `reason=NAV_FALLBACK` 读数 + 退回 `OpenFileDescriptor` 打开文件）；`logFrameJump` 与兜底读数共用 `jumpReadout` |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/FrameJumpNavigateGuardTest.kt` | 新增静态守卫（规则一：`.navigate(` 只允许在出口函数体内或 `OpenFileDescriptor(...)` 接收者上；规则二：出口必须含 `WriteIntentReadAction` 且仍在调 `navigate`；规则三：`executeFrameJump` 里 ≥3 处 PSI 导航走出口）+ 三条自证用例 |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/convention/GuardSelfTestCoverageMetaGuardTest.kt` | 元守卫登记表新增本守卫条目（关闭文件名闭包） |
| `CHANGELOG.md` / `docs/索引/开发计划.md` / `docs/LESSONS.md` | `[Unreleased] → Fixed` 一条；索引状态改「已实施」；新增 L132 |

### 与计划的两处偏离（实施期实证，非重新设计）

1. **出口参数类型由 `PsiElement?` 改为 `Navigatable?`**：2024.3.7.1 `app.jar` javap 实证
   `PsiElement extends UserDataHolder, Iconable`——**不继承** `Navigatable`，写成 `PsiElement`
   编译期即 `FrameJumpAnchor.kt:360:59 Unresolved reference 'navigate'`（本轮首次 `compileKotlin`
   实测红）。`PsiClass` / `PsiMethod` 各自实现 `Navigatable`，故参数取 `Navigatable?`；
   `AtMethod` 分支因此把 `psiMethod ?: psiClass` 拆成两支——elvis 的公共父类型会落回 `PsiElement`。
2. **`catch (Throwable)` 补 fatal 透传**：`BannedApiScanRuleTest` 的 `catch_Throwable块必须判fatal`
   规则要求捕获块含 `FatalErrors.isFatal(`，故块首行 `if (FatalErrors.isFatal(t)) throw t`。

### 测试读数（2026-12-02 09:27 主控在沙盒关闭后补跑，`--console=plain`）

- `compileKotlin` / `compileTestKotlin`：首次红（上述 `Unresolved reference 'navigate'`，读数取自
  `~/.gradle/daemon/9.7.0/daemon-62064.out.log:149`）；改正后编译通过。
  收口时 `compileTestKotlin` 另红过一次 `Failed to clean up output files for task ':compileTestKotlin'`
  ——**是实施会话与主控两路构建抢同一输出目录**（当时 `runIde` 尚未退出），单跑即绿，非代码缺陷。
- 定向用例 **5 类 46 例 0 失败 0 skip**：`FrameJumpNavigateGuardTest` 6、`FrameJumpAnchorTest` 13、
  `StackFrameHoverClickTest` 7、`GuardSelfTestCoverageMetaGuardTest` 8、`BannedApiScanRuleTest` 12。

### 反向验证读数（2026-12-02 09:29 主控补跑）

- **机制级（随守卫常驻）**：`自证_出口缺写意图读动作必被抓` 用「出口函数体只有
  `element.navigate(true)`」的合成源码直接断言 `WriteIntentReadAction` 不在体内——摘掉包壳即红。
- **端到端（已补跑）**：把 `navigatePsiUnderWriteIntent` 体内
  `WriteIntentReadAction.run<RuntimeException> { element.navigate(true) }` 摘成裸 `element.navigate(true)`
  → `FrameJumpNavigateGuardTest` **6 例 1 红**（`BUILD FAILED`）；还原后 `13/6/7` 全绿（`BUILD SUCCESSFUL`）。

### 环境口径（S4）

本地构建平台仍是 **2024.3.7.1**（`build.gradle.kts` 的 `intellijIdeaUltimate(2024.3.7.1)`），该平台
**没有**这条读动作断言——**本轮所有本地绿读数都不构成「2026.3 上能跳」的证明**。终判只能用用户
2026.3 真机（判据见 §五）。这条已入账为 LESSONS L132。

### 8.6 反编译佐证与重载修正（2026-12-02 10:22~10:37）

用户在「本地证不了」之后指出可以反编译 2026.3 佐证，取证结果见 §一·补二：**确实证出一处致命错**——
上一版 `WriteIntentReadAction.run<RuntimeException> { … }` 绑定的是 `run(ThrowableRunnable)`，
该重载自 2026.2 改名 `runThrowable`，在 2026.3 运行期是 `NoSuchMethodError`（被 `catch (Throwable)`
兜成「只打开文件、不落方法」的静默降级）。

修正内容：

| 改动 | 说明 |
|---|---|
| `navigatePsiUnderWriteIntent` 改 `WriteIntentReadAction.run(Runnable { … })` | `run(Runnable)` 是 2024.3.7.1 / 2026.2.1 / 2026.3 交集；字节码实证 `invokestatic …run:(Ljava/lang/Runnable;)V` |
| KDoc 订正 | 原文「重载选 `run(ThrowableRunnable)`（243~262 交集）」是错的，按 `DataSourceSelector` 的在册注记改正 |
| `FrameJumpNavigateGuardTest` 新增**规则五** | 出口必须出现 `WriteIntentReadAction.run(Runnable`，不得出现 `WriteIntentReadAction.run<`；附自证用例 |
| 旁证 | 修复前 `./gradlew runIde -PgifRecord=true`（平台 2026.2.1）**编译直接失败**；修复后同一命令可构建并起沙盒 |

读数：`FrameJumpNavigateGuardTest` 由 8 例增至 **10 例**（含规则五 + 自证），定向 `10/13/7` 全绿；
反向——把出口改回 `run<RuntimeException>` → **10 例 1 红**（规则五），还原后复绿。

### 8.7 沙盒复验暴露的第三处：EDT 上访问索引（2026-12-02 10:51 用户实测）

用户复验「跳转正常」，但 IDE 弹了一条报错。沙盒日志（`MPSV-GifFresh` / 2026.2.1）定位：

```
2026-12-02 10:51:28,494 SEVERE - #c.i.u.SlowOperations - Slow operations are prohibited on EDT
2026-12-02 10:51:28,495 SEVERE - #c.i.u.SlowOperations - Plugin to blame: MyBatis SQL Visualizer version: 2026.12.1-beta.2
  at com.intellij.util.indexing.FileBasedIndexImpl.ensureUpToDate(FileBasedIndexImpl.java:899)
  ... StubTreeLoaderImpl.readFromVFile ← PsiJavaFileBaseImpl.getClasses
  ← ClsClassImpl.getSourceMirrorClass ← ClsMethodImpl.calcSourceMirrorMethod
  ← ClsMethodImpl.getNavigationElement ← EditSourceUtil.canNavigate ← PsiElementBase.navigate
  at cn.song...FrameJumpAnchorKt.navigatePsiUnderWriteIntent(FrameJumpAnchor.kt:445)
```

**根因**：`navigate()` 内部取 `getNavigationElement()` 时，对 jar 内 `.class` 要查 source mirror →
加载**源码文件** stub → 访问索引。这一步在 EDT 上必然被判「慢操作」，且平台把锅记在我们插件头上。
把解析挪到后台（S1 第一段）只解决了「我们自己直接调 `findClass`」那一半，**管不到 `navigate` 内部这一跳**。

**修法**：在后台读动作里**预热导航元素**（`FrameJumpTarget.navigationElement = warmNavigationElement(...)`）。
`getNavigationElement` 走 `PsiDependentCache`，后台取一次即写入缓存，EDT 侧 `navigate()` 再取命中缓存，
不再碰索引。执行侧 `AtMethod` / `AtClass` / `AtLine` 的 PSI 兜底三处统一优先用预热元素。

**守卫**：`FrameJumpNavigateGuardTest` 新增**规则六**——`resolveFrameTargetUnderRead` 必须出现
`warmNavigationElement`。反向：把预热改成 `navigationElement = null` → **11 例 1 红**，还原复绿。

**读数**：守卫 10→**11 例**，定向 `11/13/7` 全绿。另记一条排障口径：改 `FrameJumpTarget` 构造器后
测试报 `NoSuchMethodError: …<init>`，按 LESSONS 既有判据先 `rm -rf build/classes/kotlin/test` 再跑
（本轮实测 9 红即此因，清产物后归零）。

## 八、附：取证复现步骤

```bash
LOG=%LOCALAPPDATA%/JetBrains/IntelliJIdea2026.3/log/idea.log
grep -c "Read access is allowed from inside read-action only" "$LOG"          # 78
grep -c "Plugin to blame: MyBatis SQL Visualizer" "$LOG"                      # 19
grep -oE "FrameJumpAnchorKt\.[a-zA-Z]+\(FrameJumpAnchor.kt:[0-9]+\)" "$LOG" | sort | uniq -c   # 22 × openFrameJump:314
```

### 七·补 S1 第一段实施记录（2026-12-02 10:1x，commit `d38777be0`）

上一轮只做了 S1 的**第二段**（导航收进 `navigatePsiUnderWriteIntent`）。本轮补第一段：**解析挪出 EDT**。

#### 改动文件

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/FrameJumpAnchor.kt` | `planFrameJump` 改为**异步入口**：`ReadAction.nonBlocking { planFrameJumpUnderRead(...) }.inSmartMode(proj).expireWith(proj).expireWhen { Disposer.isDisposed(owner) }.finishOnUiThread(ModalityState.any()) { deliverFrameJump(...) }.submit(AppExecutorUtil.getAppExecutorService())`；拆出 `planFrameJumpUnderRead`（后台解析本体，**块体**）、`decideFrameJump`（决策 + 读数，不通知不导航）、`deliverFrameJump`（EDT 侧：解析不到发 `notifyJumpNotFound`，解析到调 `openFrameJump`）。`resolver` 测试缝给出替身时**同步**跑（替身不碰索引，单测不该起后台任务）。上一轮的 `navigatePsiUnderWriteIntent` 出口**原样保留** |
| `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/StackFrameHover.kt` | `navigateTo` 改为**点击即关弹层**（`cancelPopup()` 提到派发之前）再 `planFrameJump(project, frame, frameTargetResolver, navigateOpener, this)`；KDoc 说明「点击即关」的时序理由与 `owner = this` 的丢弃语义；类头 KDoc 里「解析不到弹层保持不关」改为「发轻通知」 |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/ui/FrameJumpNavigateGuardTest.kt` | 新增**规则四**（`planFrameJump` 不得直调 `resolveFrameTarget(`；必须含 `ReadAction.nonBlocking` + `finishOnUiThread`；后台 lambda 必须委派 `planFrameJumpUnderRead`，且该函数体里真有 `resolveFrameTarget(`）+ 自证用例 `自证_解析留在EDT必被抓_后台读动作形态放行`（EDT 直调必抓 / 后台形态放行两态） |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/convention/GuardSelfTestCoverageMetaGuardTest.kt` | 登记表更新（本守卫条目补规则四说明；新增 `ui/SqlPreviewDialogSizeGuardTest.kt` 条目） |

#### 关键实现选择（与计划的偏离与依据）

1. **`inSmartMode(proj)` 计划里没写，本轮加上**：索引未就绪时 `JavaPsiFacade.findClass` 会抛 `IndexNotReadyException`，异常从后台 lambda 冒出去 ⇒ `finishOnUiThread` 不执行 ⇒ 又回到「点了没反应」。`inSmartMode` 让动作等到索引就绪再跑（仓内三处 `ReadAction.nonBlocking` 先例同口径），期间弹层已关、可被 `expireWhen`/`expireWith` 丢弃。
2. **`planFrameJumpUnderRead` 写成块体**：规则四按花括号取函数体，表达式体会让守卫取不到（首次实跑即红一次，读数见下）。这条已在函数 KDoc 里写明，避免下次被「顺手简化」。
3. **`owner: Disposable?` 用 `this`（`StackFrameHover`）**：弹层关闭不等于面板销毁——`StackFrameHover` 是面板级对象，`expireWhen` 只在面板真的 dispose 时丢弃，不会误杀正常跳转。

#### 测试读数（2026-12-02 10:09，`--console=plain`，定向）

- `compileKotlin` / `compileTestKotlin`：绿。
- 首跑 `FrameJumpNavigateGuardTest` **8 例 1 红**：`规则四_…` 报「`planFrameJumpUnderRead` 里没有 `resolveFrameTarget(`」——根因是当时它是**表达式体**函数，守卫按 `{` 取体取到了下一个函数。改块体后转绿（该红是本轮守卫自己抓到自己的第一例，保留在案）。
- 终跑 **5 类 38 例 0 失败 0 skip**：`FrameJumpNavigateGuardTest` 8、`FrameJumpAnchorTest` 13、`StackFrameHoverClickTest` 7、`SqlPreviewDialogSizeGuardTest` 2、`GuardSelfTestCoverageMetaGuardTest` 8。

#### 反向验证读数

- **端到端**：把 `planFrameJump` 的后台派发改回 EDT 直调（`deliverFrameJump(proj, decideFrameJump(frame, resolveFrameTarget(proj, frame)), opener)`）→ `FrameJumpNavigateGuardTest` **8 例 1 红**，红在 `规则四_解析必须在后台读动作里_planFrameJump不得直调解析函数`，报错原文点名 `resolveFrameTarget(` → `findClass` → `StubIndex` → `Slow operations are prohibited on EDT`；还原后转绿。
- **机制级（随守卫常驻）**：`自证_解析留在EDT必被抓_后台读动作形态放行` 用合成源码直接断言「EDT 直调形态必被抓 + 后台形态放行」。

#### 判据对照（§五 第 2 条第三项）

「`Slow operations are prohibited on EDT` 里不再出现 `FrameJumpAnchorKt` 帧」**本地无法自证**：本地构建平台仍是 2024.3.7.1（该平台不做 EDT 慢操作门控到本条链路上），沙盒复验需 `runIde`（本轮按用户令**不跑**）。本轮能给的是**结构保证**：EDT 上再无 `findClass` 调用点（规则四钉住）+ 静态守卫反向必红。终判仍归用户 2026.3 真机（判据见 §五 第 1 条）。
