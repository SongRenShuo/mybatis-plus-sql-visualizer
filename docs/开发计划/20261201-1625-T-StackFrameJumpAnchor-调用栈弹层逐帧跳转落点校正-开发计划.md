# T-StackFrameJumpAnchor —— 调用栈弹层「逐帧跳转」落点校正

- 任务编号：T-StackFrameJumpAnchor
- 立项时间：2026-12-01 16:25
- 触发：用户真机反馈（2026-12-01 16:25，IDEA 2026.3 + 日常工程 `cnsong.mybatisplusdemo`）：「目前这个堆栈点击跳转的位置不正确」，附 SQL 预览面板「调用栈 · scheduling-1」弹层截图
- 关联：T-StackHoverUi（弹层本体）、T-StackFramesFold（业务帧折叠 / 摘要单击打开）、T-StackBizFrame（业务帧锚点与线程名）、T-HdAbsorb D217（代理帧反解）

---

## 一、复现材料（截图读数）

弹层里可点的帧与它们的行号段（原样抄录）：

| 帧 | 行号段 | 类别 |
|---|---|---|
| `内部调用 · 16 帧` | — | 折叠段（`invoke org.mybatis.spring.SqlSessionTemplate$SqlSessionInterceptor…:425` 等） |
| `采集时省略 · 15 帧（不可展开）` | — | 省略段 |
| `selectOne` `org.mybatis.spring.SqlSessionTemplate` | `:160` | **库类帧** |
| `内部调用 · 3 帧` | — | 折叠段（内含 `selectById cn.song.mybatisplusdemo.mapper.UserMapper`） |
| `pollUser` `cn.song.mybatisplusdemo.task.SchedulerDemoTask` | `:40` | 项目帧 |

关键读数：**`selectById cn.song.mybatisplusdemo.mapper.UserMapper` 这一帧没有 `:行号`**。这是 MyBatis mapper 调用的常态帧（JDK 动态代理）。

**2026-12-01 16:42 用户补正（决定主因）**：跳转不正确的是 **`invoke`（`SqlSessionTemplate$SqlSessionInterceptor`，`:425`）** 与 **`selectOne`（`SqlSessionTemplate`，`:160`）** 这两帧——**两帧都是库类帧**（spring-mybatis 依赖，IDE 里没有源码，只有 jar 内 `.class`）。

⇒ 本次报障主因 = **根因 B（库类帧喂行号给反编译视图）**，已由用户实测确证；根因 A（代理帧无行号 → 文件第一行）仍然成立，是同一出口上的另一处潜在错位，本册一并修。

## 二、现状机制（代码实证）

1. **agent 侧拼帧**（`sub-projects/sql-visualizer-agent/.../util/StackDigest.java:306-330`）：
   `ProxyFrameDecoder.decodeForDisplay(className) + '#' + method`，`if (line >= 0) text += ":" + line`。
   → 代理帧反解只换类名，行号仍是 `f.getLineNumber()`；代理帧行号为负 ⇒ 摘要里**没有行号段**。
2. **反解器**（`ProxyFrameDecoder.java:103` `decodeForDisplay`）：JDK 代理取首个非框架接口 FQCN，CGLIB 剥 `$$…CGLIB$$` 后缀；**注释明写「仅改展示面，不触碰定位语义」**——即反解后的类名与原始行号从此不再同源。
3. **IDE 侧解析**（`ui/StackDigestFrames.kt:196-210` `parseFrame`）：无 `:数字` ⇒ `StackFrameEntry.line = 0`（KDoc：「0 = 未知」）。
4. **点击跳转**（`ui/StackFrameHover.kt:344-360` `navigateTo`）：

```kotlin
val psiClass = JavaPsiFacade.getInstance(proj).findClass(frame.fqcn, GlobalSearchScope.allScope(proj)) ?: return
val vf = psiClass.containingFile?.virtualFile
cancelPopup()
when {
    vf != null && frame.line > 0 -> OpenFileDescriptor(proj, vf, frame.line - 1, 0).navigate(true)
    vf != null                   -> OpenFileDescriptor(proj, vf).navigate(true)   // ← offset 0 = 文件第一行
    else                         -> psiClass.navigate(true)
}
```

这一段是本任务的全部落点逻辑，它**只看类名 + 行号**：不看方法名、不校验行号是否落在该方法体内、不区分「源码 PSI」与「jar 里的 `.class`」、解析失败静默 `return`。

## 三、根因（按证据强度排序）

### 根因 A（截图直证）——反解后的代理帧天生没有行号，点击落到文件第一行

实测读数（本机 JDK 8，探针见 §九）：JDK 动态代理帧与 CGLIB 增强帧的行号**恒为 -1**：

```
$Proxy0#selectById                 file=null        line=-1     ← JDK 代理
…$$EnhancerByCGLIB$$8d77bb14#pollUser  file=<generated> line=-1  ← CGLIB 增强
```

于是 `UserMapper#selectById` 走 `navigateTo` 的第二个分支 `OpenFileDescriptor(proj, vf)`，落点 = offset 0 = **文件第一行**（package 行）。用户看到的就是「点了一下，跳到文件头」。

雪上加霜：MyBatis-Plus 的 `selectById` 多数不在 `UserMapper` 里声明（继承自 `BaseMapper`），所以「按方法名落位」也必须做**继承方法回落**，否则即便改成按方法名找，也仍然找不到。

### 根因 B（用户实测确证，本次报障主因）—— 库类帧把字节码行号喂给了反编译视图

用户 2026-12-01 16:42 点的两帧都是这一类：

| 帧 | 行号 | 实际发生的事 |
|---|---|---|
| `invoke` `org.mybatis.spring.SqlSessionTemplate$SqlSessionInterceptor` | `:425` | `findClass` 命中 Maven 依赖里的 `.class`；`OpenFileDescriptor(proj, vf, 424, 0)` 把 424 当成**反编译文本文档**的行号——`SqlSessionTemplate` 的反编译产物远不到 425 行 ⇒ **夹到末行** |
| `selectOne` `org.mybatis.spring.SqlSessionTemplate` | `:160` | 同上；160 落在反编译文本中一段与 `selectOne` 无关的代码上 |

反编译产物与 `LineNumberTable` **没有任何映射关系**，所以只要目标是 jar 里的 `.class`，行号喂进去就是「跳了，但位置毫无意义」。这也是为什么用户会描述成「位置不正确」而不是「没反应」。

正确做法：库类帧**不喂行号**，改为按方法落位（`PsiMethod.navigate(true)`——在反编译视图里把光标放到该方法上）；只有在**附了 sources jar**（解析到源码 PSI）时，行号才可信。

### 根因 C —— 行号零校验（越界 / 陈旧字节码 / 落在方法外）

- 无 `lineCount` 上限校验：行号超过文件行数时被夹到末行（**根因 B 的 `invoke:425` 正是这个形态**）；
- 应用侧字节码比 IDE 源码旧（devtools 热重启、外部 `mvn` 构建产物、`target/classes` 未重编）→ 行号落在**方法外**，跳过去就是隔壁几行；
- 与「方法体行区间」零交叉校验——行号只要 > 0 就无条件采用。

### 根因 D（次级）——类解析无源码优先、无 `$` 回落、索引未就绪时静默

- `GlobalSearchScope.allScope` 在「源码 + 已安装 jar」并存或多模块重名时可能命中 `.class` 或另一份同名源码；
- `fqcn` 里的 `$` 段（lambda `Foo$run$1`、匿名类 `Foo$1`、Kotlin `Foo$pollUser$1`）没有 `.` 形态回落 → `findClass` 返回 null → **点了没反应**（与「跳错位置」是两种症状，取证时必须分开记）；
- 同仓已登记同类坑：`ui/gutter/MapperNavigationLineMarkerProviders.kt:29`「索引未就绪/重建中时 `findClass(allScope)` 瞬时返回 null」。

### 为什么「日常项目必现、沙盒不易现」

日常工程的 mapper 调用 100% 走 JDK 代理 ⇒ 业务侧那一帧天然无行号（根因 A）；沙盒里若直接 `sqlSession.selectOne` 或走 Web 请求线程，栈里能拿到带行号的 Controller/Service 帧，看起来就「正常」。加上日常工程多模块 + Maven 依赖并存，根因 B/D 的命中率也更高。

## 四、方案

### S0 取证（已完成，2026-12-01 16:42）

用户真机复跑点名了两帧：`invoke`（`SqlSessionTemplate$SqlSessionInterceptor:425`）与 `selectOne`（`SqlSessionTemplate:160`），**均为库类帧** ⇒ 命中根因 B，且 425 那条同时印证根因 C 的「越界夹到末行」。debug 读数仍按下面一行落地（后续复验与同类报障取证复用）：

```
[stack-jump] frame=<fqcn>#<method>:<line> -> target=<path> line0=<n> reason=<PRECISE|METHOD_START|CLASS_START|UNRESOLVED>
```

### S1 落点决策抽成纯函数（新增 `ui/FrameJumpAnchor.kt`）

**口径（本册核心）**：**方法优先于行号**。行号只有在「解析到源码 + 行号落在该方法体行区间内」时才采用；否则一律落到方法声明（`PsiMethod.navigate(true)`——对 jar 内 `.class` 同样有效，会在反编译视图里选中该方法）。

```kotlin
internal enum class JumpReason { PRECISE, METHOD_START, CLASS_START, UNRESOLVED }
internal sealed class FrameAnchor {
    data class AtLine(val line0: Int, val reason: JumpReason) : FrameAnchor()
    data class AtMethod(val reason: JumpReason) : FrameAnchor()   // psiMethod.navigate(true)
    data class AtClass(val reason: JumpReason) : FrameAnchor()    // psiClass.navigate(true)
    data class Unresolved(val reason: JumpReason) : FrameAnchor()
}

/** 纯函数：不碰 PSI，全部输入是已测好的标量。 */
internal fun decideFrameAnchor(
    hasSource: Boolean,        // 解析到的是源码 PSI（PsiJavaFile/PsiKtFile 且在本地文件系统）
    line: Int,                 // 1-based；<=0 表示摘要里没有行号段
    lineCount: Int,            // 目标文件总行数
    methodRange: IntRange?,    // 方法体 1-based 行区间；null = 没找到该方法
    classLine: Int,            // 类声明行（1-based）
): FrameAnchor
```

判据表（自上而下，命中即停）：

| # | 输入 | 落点 | reason |
|---|---|---|---|
| 1 | 类解析不到（含 `$` 回落与 `.` 形态重试后） | `Unresolved` | UNRESOLVED |
| 2 | 方法找到 且 `hasSource` 且 `line in 1..lineCount` 且 `line in methodRange` | `AtLine(line - 1)` | PRECISE |
| 3 | 方法找到，但**不满足** #2（库类 / 无行号 / 越界 / 落在方法外） | `AtMethod` → `psiMethod.navigate(true)` | METHOD_START |
| 4 | 方法没找到 | `AtClass` → `psiClass.navigate(true)`（类声明处） | CLASS_START |

要点：
- **库类帧永不喂行号**（#3）——这一条直接消灭 `invoke:425` / `selectOne:160` 的错位。
- `invoke:425` 这类越界行号走 #3，不再被 `OpenFileDescriptor` 夹到末行。
- `selectById`（无行号）也走 #3 → 落到 `UserMapper` 的方法声明；若该方法继承自 `BaseMapper`（`UserMapper` 里没有声明），#3 的方法解析靠 `checkBases=true` 找到父接口方法，落点即父接口源码（库类则打开其反编译视图）。

方法名归一化（顺序尝试）：`<init>`/`<clinit>` → 构造器/类体；`lambda$foo$0`、`foo$lambda$1`、`foo$1` → 剥 `$` 尾段取主方法名；最后 `findMethodsByName(name, /*checkBases=*/true)`。

范围与重复类：`projectScope`（源码）优先，`allScope` 兜底；命中多份时优先「`containingFile` 是源码文件且 `virtualFile.isInLocalFileSystem`」。

### S2 接线与诚实反馈（改 `StackFrameHover.navigateTo`）

- `navigateTo` 只做：解析 PSI（类 → 方法）→ 用纯函数算 `FrameAnchor` → 执行 → 打 debug 读数；逻辑下沉后本文件从 386 行降到约 300 行（顺带缓解巨文件预算）。
- `Unresolved` 不再静默：轻通知（新键 `panel.stackPopup.jumpNotFound`，中英各一条），弹层**保持不关**（沿用「不制造已跳转假象」的既有口径）。
- 库类帧落到反编译视图后，可选轻提示（「库类，已定位到方法」）；默认只在 tooltip 说明，不弹通知——避免每次点库类帧都弹一次。

### S3 测试

- `FrameJumpAnchorTest`：判据表四行逐行断言 + 边界（`line=0` / 越界 / 落在方法外 / 库类 / 方法缺失），≥8 例。
- `StackFrameHoverClickTest` 扩：给 `StackFrameHover` 注入 `navigateOpener` 测试缝，断言「无行号帧与库类帧**都不得**产出带行号的跳转」。
- `StackDigestFramesTest` 补一条端到端纯函数链：`$Proxy` 反解后无行号的摘要段 → `METHOD_START`；`:425` 越界段 → `METHOD_START`。

### S4 文档与账

- `StackFrameHover` KDoc 现有「行号换算 `line - 1`，与日志面板跳转链一致」需补一句「**无行号帧不喂行号**，落方法声明」。
- `src/main` 用户可感 ⇒ 提交即回填 `CHANGELOG.md` `[Unreleased]`（一句一条带哈希）。
- 若 S0 读数显示 CGLIB 帧**带**行号（本次实测为 -1，但非契约保证），追加 agent 侧规则「重写类名即丢行号」，两侧同改。

## 五、待验证前提（实施前先证伪）

- P-1：`OpenFileDescriptor(project, virtualFile)` 的落点确实是 offset 0（文件第一行）——平台语义，可用 headless 用例断言 `descriptor.offset == 0` 钉住。
- P-2：「是否源码」不能用 `virtualFile` 是否在 jar 里判——依赖附了 sources 时 `findClass` 可能直接返回源码 PSI。判据改用「`containingFile` 是 `PsiJavaFile`/`PsiKtFile` 且 `virtualFile.isInLocalFileSystem`」。
- P-3：方法体行区间可由 `PsiMethod.body.textRange` + `Document.getLineNumber` 换算；Kotlin 侧 `findMethodsByName` 返回 light method，`body` 同样可用（需真机/夹具确认）。
- P-4：`$` 形态（`Foo$run$1` / `Foo$1` / Kotlin `Foo$pollUser$1`）在 2026.3 上 `findClass` 的实际命中率——待 S0 读数。
- P-5：~~用户报障那一帧到底命中 A/B/C~~ —— **已确认：B（库类帧），2026-12-01 16:42**。
- P-6（本册关键前提）：~~**`PsiMethod.navigate(true)` 对 jar 内 `.class` 的 PSI 是否能把光标落到反编译视图里的该方法**~~ —— **已由用户真机确认成立（2026-12-01 16:47）**：库类 `BaseMapper` 的反编译视图里，落点是 `T selectById(Serializable id);` 这一行的**方法名处**（行号 250），即「光标停在方法旁边」。故 S1 判据 #3 可按原样落地，无需降级；`METHOD_START` 的可接受落点定义为「方法声明所在行，列不要求」。
- P-7：`findMethodsByName(name, true)` 在 `SqlSessionTemplate$SqlSessionInterceptor` 这类**库类内部类**上是否返回方法（stub PSI 应可用，需一次实测）。

## 六、验收判据

1. 定向：`FrameJumpAnchorTest` 全绿；`StackFrameHoverClickTest` 全绿；`StackDigestFramesTest` 既有全绿。
2. 反向（摘机制必红）：
   - 把「无行号 → METHOD_START」改回「喂 0 行」→ 至少 1 红；
   - 把「库类不喂行号」改回「喂行号」→ 至少 1 红（用 `SqlSessionTemplate:160` 那组数据）。
3. **真机（用户，IDEA 2026.3 + `cnsong.mybatisplusdemo`）——本次报障帧为主判据**：
   - 点 **`invoke`**（`SqlSessionTemplate$SqlSessionInterceptor:425`）→ 打开反编译视图并定位到该方法；**不得**再出现「跳到最后一行」；
   - 点 **`selectOne`**（`SqlSessionTemplate:160`）→ 打开反编译视图并定位到该方法；**不得**落在与 `selectOne` 无关的代码上；
   - 点 `selectById`（`UserMapper`，代理帧无行号）→ 落在方法声明（`UserMapper` 未声明时落到父接口 `BaseMapper` 的声明/反编译视图），**不再落文件第一行**；
   - 点 `pollUser`（`SchedulerDemoTask:40`）→ 仍落在第 40 行（回归不变）。
   - 落点判据统一为「**方法声明所在行，列不要求**」——用户 2026-12-01 16:47 真机截图已确认这是库类的正常形态（`BaseMapper#selectById` 落在方法名处，行 250）。
   - **对照基准＝原生 Ctrl+B**：同一帧在源码里 Ctrl+B 到声明，落点应与我们弹层点击一致（库类＝反编译视图的方法名行；有源码＝方法声明行）。走查时逐帧对拍，比主观描述「对不对」可靠。
   - 若 P-6 后续在别的平台版本上被证伪（只能类级导航）：以上前三条降级为「打开反编译视图 + 落到类声明 + tooltip 说明」，仍**不得**出现错位行。
4. 无声失败清零：解析不到的帧点下去必须有轻通知，且与「跳到了别处」可区分。

## 七、不做 / 边界

- **不改 digest 契约**（agent 侧不加标记位）：IDE 侧规则已足够；仅当 S0 读数显示 CGLIB 帧带行号时才追加「重写类名即丢行号」。
- **不做「自动顺延到调用者帧」**：用户点哪帧就是哪帧，替用户改目标会制造新的「跳错」观感。
- **不改日志面板的「位置」跳转链**（`LogEntryJumpOps` / `EntryJumpResolver`）：那是另一条已验收的通路；本册只把 navigator 抽成可复用形态，供后续按需接入。
- 代理帧的展示名保持干净（不拼「（代理）」装饰），信息只进 tooltip。

## 八、实施记录（2026-12-01）

### 8.1 改动文件

| 文件 | 改动 |
|---|---|
| `ui/FrameJumpAnchor.kt`（新增 356 行） | 落点决策纯函数 `decideFrameAnchor` + 四档 `FrameAnchor`/`JumpReason`；PSI 侧 `resolveFrameTarget`（类 → 方法 → 行区间）、`frameMethodCandidates`（方法名归一化）、`openFrameJump`（执行）、`logFrameJump`（`[stack-jump]` 读数）、`notifyJumpNotFound`（轻通知） |
| `ui/StackFrameHover.kt`（386 → **380** 行） | `navigateTo` 收敛成 3 行调用（`planFrameJump` → `cancelPopup` → `openFrameJump`）；新增构造缝 `navigateOpener` 与字段缝 `frameTargetResolver`；KDoc 补「无行号帧不喂行号、库类帧不喂字节码行号」 |
| `messages/MpSqlVisualizerBundle.properties` / `_zh.properties` | 各加一键 `panel.stackPopup.jumpNotFound`（英/中文案对齐同文件既有条目） |
| `ui/FrameJumpAnchorTest.kt`（新增） | 判据表四行逐行断言 + 边界（`line=0`/越界/落在方法外/库类/方法缺失）+ 方法名归一化 + 组包，13 例 |
| `ui/StackFrameHoverClickTest.kt` | 扩 6 例：库类帧 `selectOne:160`、库类内部类越界帧 `invoke:425`、无行号代理帧、项目帧回归、解析不到（有/无工程） |
| `ui/StackDigestFramesTest.kt` | 扩 2 例端到端纯函数链：`$Proxy` 反解后无行号段 → `METHOD_START`；`:425` 越界段 → `METHOD_START` |

### 8.2 判据表的实现编码（两处「无值」必须区分，否则判据会串档）

- **`classLine <= 0` ＝ 类解析不到**：纯函数不接收 `PsiClass`，判据 #1 用该哨兵表达；库类解析到但取不到文档时传 `CLASS_LINE_RESOLVED`（`AtClass` 不消费该值，走 `psiClass.navigate`）。
- **`methodRange` 的三态**：`null` ＝ 方法没找到（判据 #4）；空区间 `UNKNOWN_METHOD_RANGE` ＝ 方法找到但取不到文档（库类 stub，判据 #3）；正常区间 ＝ 源码方法。若把库类的「找到」也写成 `null`，`invoke:425` / `selectOne:160` 会掉到 `AtClass`，落点从方法名退回类声明。
- **方法行区间**：有方法体取 `body.textRange`，抽象/接口方法退到声明自身 `textRange`（`BaseMapper#selectById` 无 body）；两者都换 1-based 行号后按「含两端」比较。
- **源码判定**：`containingFile is PsiJavaFile/KtFile` **且** `virtualFile.isInLocalFileSystem`——jar 内 `.class` 的 `containingFile` 也是 `PsiJavaFile`，只判类型会把库类误当源码（P-2）。

### 8.3 定向测试读数

```
./gradlew test --tests "cn.song.mybatisplus.visualizer.ui.FrameJumpAnchorTest" \
               --tests "cn.song.mybatisplus.visualizer.ui.StackFrameHoverClickTest" \
               --tests "cn.song.mybatisplus.visualizer.ui.StackDigestFramesTest" \
               --tests "cn.song.mybatisplus.visualizer.i18n.BundleParityGuardTest"
```

**4 类 49 例 0 失败 0 skip**：`FrameJumpAnchorTest` 13、`StackFrameHoverClickTest` 7、`StackDigestFramesTest` 24、`BundleParityGuardTest` 5（新增键中英成对，对等守卫绿）。`compileKotlin` + `compileTestKotlin` BUILD SUCCESSFUL。

### 8.4 反向验证（摘机制必红）

| 反向补丁 | 读数 |
|---|---|
| 判据 #2 的 `precise` 改回「`line >= 1` 即采用」（库类也喂行号，摘掉 `hasSource`/越界/方法区间三重校验） | **7 红**（3 类 44 例）：`FrameJumpAnchorTest` 4（库类帧、行号越界、落在方法外、组包）、`StackDigestFramesTest` 1（`:425` 越界段）、`StackFrameHoverClickTest` 2（`selectOne:160`、`invoke:425`） |
| 方法找到且 `hasSource && line <= 0` 时改回 `AtLine(0)`（无行号帧喂 0 行＝旧 `OpenFileDescriptor(offset 0)`） | **4 红**（3 类 44 例）：`FrameJumpAnchorTest` 2（判据 #3 无行号、组包）、`StackDigestFramesTest` 1（`$Proxy` 无行号段）、`StackFrameHoverClickTest` 1（无行号代理帧不落文件第一行） |

两处补丁均已还原，还原后同一命令复绿（49/0/0）。

### 8.5 提交与真机

- **提交**：`711b82911`（代码 + 测试 + 文案 + 本册）；`9dc50ff43` 回填 CHANGELOG `[Unreleased]` 与索引状态。已推 Gitee + GitHub（`master`）。
- **CI**：run `46618776369`（commit `9dc50ff43`）**8 个 job 全 success**（`fast` ×2 + `test` 1~5 + `nightly-nudge`，attempt 1）。
- **debug 读数口径**（后续同类报障取证复用）：`[stack-jump] frame=<fqcn>#<method>:<line> -> target=<path|class> line0=<n> reason=<...>`（Help → Diagnostic Tools → Debug Log，或 `idea.log` 搜 `[stack-jump]`）。

### 8.6 沙盒验收（2026-12-01 18:00~18:10，主控执行）

环境：`./gradlew runIde -PgifRobotServer=true --args="<demo>/mybatis-plus-demo"`（沙盒 2024.3.7.1 + robot-server 8580），工程 `mybatis-plus-sql-visualizer-demo/mybatis-plus-demo`，起 `MybatisPlusDemoApplication`（`@Scheduled(fixedRate=3000)` 每 3 秒打一条 `SELECT … FROM user WHERE id = 1 AND deleted = 0`，线程 `scheduling-1`）——**与用户报障现场同源**。

弹层里的四帧（原样）：`invoke`(`SqlSessionTemplate$SqlSessionInterceptor:425`) / `selectOne`(`SqlSessionTemplate:160`) / `selectById`(`…mapper.UserMapper`，无行号) / `pollUser`(`SchedulerDemoTask:40`)。

| # | 点击的帧 | 落点读数 | 判定 |
|---|---|---|---|
| 1 | `invoke` `:425` | `SqlSessionTemplate.java`（`mybatis-spring-2.1.2.jar`，反编译视图）→ 面包屑 `… > SqlSessionInterceptor > invoke`，光标 **421:19**（方法名处） | ✅ 不再夹到末行 |
| 2 | `selectOne` `:160` | 同上 → `… > SqlSessionTemplate > selectOne`，光标 **151:16** | ✅ 不再落无关代码 |
| 3 | `selectById`（无行号） | `BaseMapper.java`（`mybatis-plus-core-3.5.7.jar`，反编译视图）→ `… > BaseMapper > selectById`，光标 **250:7**（javadoc「根据 ID 查询」下方） | ✅ 不再落文件第一行，且继承方法回落生效 |
| 4 | `pollUser` `:40` | `SchedulerDemoTask.java`（源码）→ `… > SchedulerDemoTask > pollUser`，光标 **40:1** | ✅ 精确行保住（回归不变） |

结论：§六 判据 3 四条全中，**无缺陷需返工**。附带两条环境读数（非产品缺陷，供后续沙盒复用）：

- `--args` 必须给**存在的**工程路径；给不存在的路径时 IDE 会退化成 **LightEdit**（无工程模型、`findClass` 必然全空），表现为「点了没反应」——取证时先看窗口底栏是否写着 `LightEdit mode`。
- 沙盒默认 Project SDK 是 `jbr-25`，demo 的旧版 Lombok 在 JDK 25 上直接 `ExceptionInInitializerError`（`TypeTag :: UNKNOWN`）；切到已注册的 `1.8` + Language level `8` 后正常编译。

### 8.7 未完成项

- **P-4 / P-7 已由本次沙盒验收覆盖**：库类内部类 `SqlSessionTemplate$SqlSessionInterceptor` 的 `findMethodsByName(name, true)` 命中（读数 1）；`$` 形态类名回落未在本次样本中出现（`$Proxy87` 未被反解），仍属未观测项——失败即回落，不会产生错位行。
- 用户侧 IDEA 2026.3 的最终目视确认（本次沙盒是 2024.3.7.1；跳转链路用的都是稳定平台 API）。

## 九、探针与读数（可复现）

JDK 代理帧行号（`java -version` = 1.8.0_181）：

```java
interface UserMapper { String selectById(int id); }
UserMapper proxy = (UserMapper) Proxy.newProxyInstance(
        Probe.class.getClassLoader(), new Class[]{UserMapper.class},
        (p, m, a) -> { for (StackTraceElement e : new Throwable().getStackTrace()) print(e); return m.invoke(target, a); });
proxy.selectById(1);
```

```
Probe#lambda$main$0     file=Probe.java  line=16
$Proxy0#selectById      file=null        line=-1     ← 反解成 UserMapper#selectById 后，行号无处可来
Probe#main              file=Probe.java  line=22
```

CGLIB 增强帧（spring-core 5.3.31 内置 cglib，`Enhancer` + `MethodInterceptor`）：

```
CgProbe$SchedulerDemoTask#pollUser                     file=CgProbe.java  line=7
…$$EnhancerByCGLIB$$8d77bb14#CGLIB$pollUser$0          file=<generated>   line=-1
…$$FastClassByCGLIB$$964497aa#invoke                   file=<generated>   line=-1
…$$EnhancerByCGLIB$$8d77bb14#pollUser                  file=<generated>   line=-1
```

结论：**代理/增强帧的行号恒为 -1**，任何「反解类名 + 沿用原行号」的组合都不可能指向正确位置。
