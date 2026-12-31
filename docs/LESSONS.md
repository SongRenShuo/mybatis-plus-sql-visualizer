# LESSONS（教训账本）

<!-- reviewed-through: f7e25e5f (2026-10-27 23:32 +0800) -->

> 本文件是**持续演进、带淘汰压力的规则账本**（机制取自 magpie 项目的 LESSONS.md，2026-10-23 T-MagpieGems 引入）。
> 每条教训固定四段：**粗体祈使句规则 → 证据（提交号/文档路径/真机日志，hash 级）→ 正例与反例 → `Seen N× (日期…)`**。
> 同日多次发现只算一天；**Seen 满 3 个不同日期的规则整体搬进 [`规范/编码与验收标准-规范.md`](规范/编码与验收标准-规范.md)**，本文件在升级区保留指针，后续复发继续记回。
> 复盘触发点：不搞自动夜间复盘——每次**收口、门禁复跑、真机故障**之后，由当值会话顺手补记一条（有新教训才记，没有不硬凑）。
> 分工（P-4 定稿）：本文件只收**可执行规则**；事件叙事与完整排查过程写 `docs/经验总结/`，条目用链接引用不复制内容。**改代码前先读本文件。**
> **`执行者:` 字段（2026-11-30 批次4 P1-3 引入，correct 机制）**：`执行者:` 是执行者索引，不是第二套制度；S 条目 Seen≥3 门槛不变。取值＝真实机器执行者（守卫测试类 / `dev-support/` 脚本 / `CI test(1)-(5)`）；无机器执行者的一律写 `仅记性（待补）`，由 `dev-support/check-lessons-executors.py` 按 Seen 计数降序派活。；判据依赖人的判断、机器判不出来的写 `人评审（季度，见开发计划附录B #lNN）`，由季度评审表逐条给问句。

## 2026-10-24 复盘日志

**数据**：53 commit（t-magpie-gems 7 笔 / master 46 笔，去重并集 53；另 sql-insight 工作树与 dev 分支各若干，未计入水位线面）/ 门禁：master 线 testFast 至少 3 处 body 登记读数 + 发行笔走发行流程；t-magpie-gems 线 4 处（定向+反向+testFast）/ 返工：explain 换源域当日 fix 12 笔（用户全天十余轮真机反馈驱动的同族逐轮变形，详见 625c6a89 经验总结）/ 点名批评：

- `540125bb` 补救笔 body 无验证记录（单行 subject）——补救笔也应写清「补了什么、为什么漏」。
- `f2050329` 提交态编译不过（漏 add `cacheHasAnyTable` 定义），`540125bb` 补救——**L11 同日再犯**（t-magpie-gems 线 36e70767 之后 master 线再现，同日 Seen 不累计），两线同日各犯一次说明「提交前过编译」尚未成为肌肉记忆。
- `06fe3953` 揭 `4bccd331`（当日 01:04）加守卫 `ExplainAskPasswordChannelGuardTest` 漏登合并轮清单致潜伏红灯——**L3 达 Seen 3×（10-09 / 10-23 / 10-24），本日起升级进《编码与验收标准》**（内容已并入 S3，账本活跃区改指针）。


## 2026-10-25 复盘日志

**数据**：27 commit（t-magpie-gems 0 笔新增 / master 27 笔；上轮口径订正——e35a0d7c 实在 HEAD 线上，ca3b2388..HEAD 的 17 笔中 10 笔为分叉期历史独有提交、非本轮新增，上轮已审的 7 笔 HEAD 侧提交不重审）/ 门禁：发行两轮重发均回填门禁读数与产物哈希（`00153b0b`/`7c2b6a41`），抽查 5 笔 body 皆详实 / 返工 2 处 / 点名批评：无。

**a 返工**：①演示动图录制面——上轮全量审查定性的 9 张错/次片（严重 5+轻微 4）本轮全部重录收口（`5330ba6a` 4 张 / `da0bd530` jpa-preview / `082bbc11` jpa-criteria / `6b7e3697` 批 2 三张 + 接入 MCP 精确开文件 / `c26538a5` n05 / `179cdc86` a15），2 张仍阻塞（`f340cd42`/`288f05cd` 已标注阻塞原因）；根因（IME 未切英文/构图偏移/开错同名文件）均已有档，本轮是执行重录非新教训。②发行面同 tag 重发 2 轮（`5f04fa63` 补首发行后 26 笔中 11 笔用户可见修复；`cff1e4f9` 再补方言放行与 runner 重映射）——tag 前移+附件替换+创建时间保持，读数与哈希均回填，流程留痕完整。

**b 验证过薄**：抽查 `5330ba6a`/`8619a3af`/`179cdc86`/`5f04fa63`/`739bfd8a` 五笔，body 均含根因链/用户定案/实测读数（`739bfd8a` 基准 6.60x、`179cdc86` 五轮实测）——本轮零点名。

**c 不该合的**：无未编译提交形态（无补救笔）；发行重发走完整门禁。

**d 复发**：`6b7e3697` 接入 MCP 精确开文件＝「开错同名文件」既有根因的闭环落地（非复发）；`ed5005d4` 沉淀录制沙盒许可失效新真因（缺 `idea.key` 非 agent 未加载）——文档闭环。既有条目零复发。

**待核实**：无。


## 2026-10-26 复盘日志

**数据**：46 commit（t-magpie-gems 2 笔新增：`713416bb` 并入 master 72 笔的人工合并落地 + `f9341c3f` 修合并连带 6 红；master 27 笔；另 17 笔为 T-MagpieGems 历史提交经合并后的口径暴露、已审不重审）/ 门禁：合并轮全量 testShards 8267 例 6 红→三组对照定性→当夜修复（`f9341c3f`）；发行 v2026.10.26 读数与哈希回填（`15e0e6c0`/`2ad4b80d`）/ 返工 1 处 / 点名批评：无。

**a 返工**：T-LogListHeader 布局当日五连改——`bed58b64` 落「左侧 88px 信息轨」→ `f40f8cfd` 用户真机三点反馈后**整案撤除**（信息轨/进度条/斑马纹全拆）→ `c27eeefe`（时间格式跟随设置）→ `79e232be`+`4ba423d3`（丢序两轮迭代）。方案级返工 1 处，根因＝落码时用户未看过形态（与 T-ExplainSwitchNative W11 撤自研下拉同族）——**立新教训 L12**。

**b 验证过薄**：抽查 `f9341c3f`（三组对照定性：master 18/0/0 全绿、分支与合并后同 6 红＝非合并引入的分支既有缺陷）/`f40f8cfd`/`b3970e1f`/`ceac4186`/`bed58b64` 五笔，body 皆详实——零点名。

**c 不该合的**：无未编译提交形态；`713416bb` merge 带入 6 红在分支存续约 2.5 小时后当夜修复（分支非发行线，可接受，不点名但计入 L13 证据）。

**d 复发→新教训**：`f9341c3f` 揭「平台 UI 测试不在 testFast 快桶」形态**两日内第二案**（2026-10-25 全量首跑 6 红在档）——**立新教训 L13（Seen 2×）**。`0c1e8043` 补同类守卫＝Embedded 教训闭环非复发。

**待核实**：无。


## 2026-10-27 复盘日志

**数据**：21 commit（t-magpie-gems 0 笔新增 / master 21 笔；HEAD 线 19 笔为 T-MagpieGems 历史经合并后的口径暴露、已审不重审）/ 门禁：T-DialectGatePass 补齐预览入口放行用例并完成反向验证（`4d9fed44`）、批4 六张成品双达标入库（`f7e25e5f`）/ 返工 2 处 / 点名批评：无。

**a 返工**：①`920ec3be` 头部信息恢复 2026.10.23 顺序与完整类名（用户两点实测反馈；f40f8cfd「多轮预览定案」的形态仍被回调）＋顺带修自动滚动无法恢复——**L12 复发（发现日 10-27，Seen 1×→2×）**：预览确认的形态与用户真机长期使用的习惯形态仍有落差，「预览点头」不能替代「按原版 git show 核对」。②`26278fc6` 方言下拉切具体方言时推断状态行不刷新＝10-26 设置改造面连带缺陷修复（改造面返工计数 1）。

**b 验证过薄**：抽查 `920ec3be`（按 git show 原版逐项核对）/`75cff7c4`（语义对齐 8619a3af 定案+EDT 下一拍细节）/`f7e25e5f`（6 张成品+8 件工具）/`b8f91621`（量化复盘：三小时 10 张 vs 四十七分钟 0 张的根因分型）——零点名。

**c 不该合的**：无未编译提交形态。

**d 复发**：L12 如上。`b8f91621` 两小时零产出→当日复盘→三项手段升级→批4 即出 6 张，属自我纠错闭环非复发。既有条目另零复发。

**待核实**：无。

## 已升级到《编码与验收标准》的规则（seen ≥ 3，正文见 规范/编码与验收标准-规范.md）

- [S1 线程归位两段式](规范/编码与验收标准-规范.md#s1)——EDT 读探测＋后台收口；ReadAction 内禁开 WIRA；BGT 改文档唯一路线=派 EDT。
- [S2 反向验证必须成对且有对照](规范/编码与验收标准-规范.md#s2)——守卫/扫描类改动摘掉修复分支必须变红；空绿不是精度证据。
- [S3 定向测试以判据数收读数](规范/编码与验收标准-规范.md#s3)——`--tests` 不匹配会静默跳过，退出码假绿；用例数对不上 XML 类数就是没跑。
- [S4 收口多步禁用 `&&` 串联](规范/编码与验收标准-规范.md#s4)——失败会伪装成「进行中」。
- [S5 工作树所有权与并发写隔离](规范/编码与验收标准-规范.md#s5)——接手掉线代理先审计工作树；并发车道禁同改 `src/main`；提交后 `git show --stat HEAD` 只许有自己的文件。
- [S6 证据看产物，不看文档自述](规范/编码与验收标准-规范.md#s6)——影响面/用户受影响面以 tag 树、发行物、二进制、实测请求为准。
- [S7 修 bug 必 grep 同型兄弟](规范/编码与验收标准-规范.md#s7)——一处缺陷的根因很少只长一个实例。
- [S11 置顶 change-notes 新块同批删旧块评分引导句](规范/编码与验收标准-规范.md)——评分句全文只留 1 次、本版块禁全角标点，两条机器判据跑在 `git tag` 之前（2026-11-09 L25 升级）。

## 活跃规则

### L1 排障先 grep `Caused by:`，别信 `runCatching` 的表面异常

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l1）
**证据**：`0f06bcc4`（反射调 package-private 类未设 isAccessible，异常被 runCatching 吞成 null 调用链假象）；`eca7aecc`（`estimateDmlImpact` 取消弹窗后 loading 永挂，终态归位缺失被吞）。
**正例**：两层异常栈逐层找根因；**反例**：把 `InvocationTargetException: null` 当异常本身去修。
**Seen 2× (2026-10-19, 2026-10-19)**——同日两案不同车道，计数从 2026-10-19 起算。

### L2 反向探针的夹具必须与守卫值拉开，两值撞车=0 红假绿

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l2）
**证据**：`fe1ea3db`（T-EnhancedCaptureDefaultOn 同族补测，探针两值撞车 0 红）；守卫类四层绿灯却对真泄漏类完全不可见的教训（2026-10-09 前后守卫规则复盘）。
**正例**：造探针前先确认「守卫看见的值」与「夹具的值」不同；**反例**：脱敏框默认值恰好等于开关默认值。
**Seen 2× (2026-10-19, 2026-10-09)**

### L3 改 State/守卫类必须跑 `testFast`（已升级 → S3）

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l3）
Seen 3× (2026-10-09, 2026-10-23, 2026-10-24)。正文与后续复发检查见 [`规范/编码与验收标准-规范.md`](规范/编码与验收标准-规范.md) **S3**（当日新增证据：`4bccd331` 加守卫漏登合并轮清单、`06fe3953` 合并轮补登时才暴露潜伏红灯）。

### L4 提交信息与跨调用写文件的两条本机红线

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l4）
**证据**：`git commit -m` 内联反引号被命令替换吃掉（信息静默缺段，提交仍成功）；`python -c` 双引号串同根更隐蔽；Bash 内 python/heredoc 写文件沙盒拦截不落盘（同进程回读成功、跨调用丢失）。
**正例**：提交信息写 UTF-8 文件 `-F`；跨调用改文件一律 Edit/Write 工具，Bash 内 python 只做只读分析；编辑后回读校验关键内容在场。
**Seen 2× (2026-10-19, 2026-10-23)**

### L5 同回合内改被测文件 ⇒ 已跑的门禁读数作废，必须复跑

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l5）
**证据**：T-HqlBufferConcatGap（2026-10-13，首版反向用例因同时改 demo 而假绿，同日二遇）；T-MergeMasterToDev 系列合并后重跑定例。
**正例**：读数落地后冻结被测面；确要再改，重跑该面定向并更新读数；**反例**：「顺手改一下，读数应该还绿」。
**Seen 2× (2026-10-13, 2026-10-13)**——同日两例，次日复盘归并。

### L6 Git Bash 调带 `/X` 参数的 Windows 工具会被 MSYS 转成路径

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l6）
**证据**：robocopy `/E` → `E:/` 报无效参数（多工作树并行构建实测，20260923-1055 经验总结）；后续 .ps1 化配方复用多轮。
**正例**：一律写 `.ps1` 用 PowerShell 执行；robocopy 退出码 0~7 均为成功，禁拿管道末命令退出码当工具退出码。
**Seen 2× (2026-09-23, 2026-09-24)**

### L7 JVM 类链接期就要全可见：删 `implements` 躲不掉，兜底必须 `catch(Throwable)`

**执行者**：`OptionalDependencyThrowableGuardTest`（P-T convention 守卫，落地 2026-11-30）
**证据**：T-JRebelPremainCrash（`ee86967` 链，2026-10-22）：缺 `asm/Opcodes` 的 NCDFE 三层产物都在仍 FATAL，引用含 StackMapTable 帧不调方法也炸；常量池死条目让 grep 误判重定位。
**正例**：逐类 try + 谓词失败计数 + 静态块留痕；**反例**：以「另一个 ClassCircularityError 形态」换个类名继续抛。
**Seen 1× (2026-10-22)**

### L8 词索引看不见库与 class 文件里的注解（243 无 `IN_ANNOTATIONS`）

**执行者**：`LibraryAnnotationVisibilityTest`（行为测试，库兜底 scope），落地 2026-12-01
**证据**：T-JarEmbedded（2026-10-16，`e0675b41`/`974d125e` 链）：库内实体 `@TableName` 走词索引零命中，条目 20,226→0。
**正例**：库/class 形态改走 `notScope` 库兜底或注解读 API；**反例**：拿源码词索引的 0 命中当「库内不存在」。
**Seen 1× (2026-10-16)**

### L9 片段拼接的位置回填：每个 `?` 都必须有来源槽

**执行者**：`SqlFragmentConcatTest`（行为测试：占位符个数＝来源个数、setSql 分段在场、位置回填不变式），落地 2026-12-01
**证据**：setSql 两缺陷（UI-038 SET 丢失 / UI-039 参数错位，2026-10-20 `f69f75fe` 链）；「`?` 数==来源数」拦不住整段丢弃，「片段必须出现」拦不住位置错位——两条互补。
**正例**：片段文本与参数按序双轨喂 sink，计数+在场+位置三条断言缺一不可。
**Seen 1× (2026-10-20)**

### L10 平台 UI 契约以反编译/源码 jar 为准，静态字段默认值≠实际使用值

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l10）
**证据**：UI-043/045 自绘组件对齐（描边 2px、圆角 `scale(7f)` 硬编码在绘制方法体）；`Disposer.isDisposed` 已废弃不能当守卫（`ebfaf73f`，2026-10-23）；`ContentManagerListener` 243 平台完全不可用。
**正例**：跟到绘制/调用方法体取值；**反例**：拿字段声明处的默认值或接口注释当契约。
**Seen 2× (2026-10-19, 2026-10-23)**

### L11 多车道同一工作树时，每笔提交至少过编译——未编译提交堵死下游车道验证

**执行者**：CI test(1)-(5)
**证据**：T-MagpieGems（2026-10-24）：W3 车道 `36e70767` 提交未经编译（import 包名错/缺 import/elvis 推导错三连），下游 W2 车道无法验证被迫代修（`060ffaeb`）；同日 W3 新增测试还有 1 例红到 W2 首次跑通才暴露。
**正例**：提交前跑一次 `./gradlew compileKotlin compileTestKotlin`（增量秒级）；或改码与提交隔轮；**反例**：「我的改动是纯新增文件，编译肯定没问题」。
**Seen 1× (2026-10-24)**

### L12 UI 争议方案先给用户看形态，绿灯读数不构成方向依据

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l12）
**证据**：master `3117f6db` 链（T-ExplainSwitchNative W11 自研换源下拉，定向全绿后五轮真机实测被否、revert，2026-10-24——当时未立条，作同族前例注明）；`bed58b64`→`f40f8cfd`（LogListHeader 左侧信息轨当日落码当日被用户三点反馈整案撤除，2026-10-26）。
**正例**：HTML 对照稿/形态预览先行，用户点头再落码（参照 20261026 微信长文的 HTML mockup 路径）；**反例**：定向全绿→落码→等真机反馈→整案撤除。
**Seen 2× (2026-10-26, 2026-10-27)**——第二案 `920ec3be`：预览定案的 LogListHeader 形态次日仍被用户回调恢复 2026.10.23 旧序，预览点头≠按原版核对。

### L13 改设置页/面板布局后 testFast 绿不算绿——平台 UI 测试只在全量 `testShards` 跑到

**执行者**：GuardSelfTestCoverageMetaGuardTest、CI test(1)-(5)
**证据**：2026-10-25 全量首跑 6 红（`BasePlatformTestCase` 派生的设置页布局类，档在项目记忆 pitfall-platform-ui-tests-not-in-testfast）；`f9341c3f`（2026-10-26，T-MagpieGems W2 脱敏分级改造的 6 红在分支潜伏两天，合并轮全量才暴露，master 侧全绿对照定性非合并引入）；**2026-11-07 T-SqlListCatchup 合 master `a0cc268e` 后 CI 三轮红 8 例**——券 A 给 `notifyUi` 加了 150ms 刷新窗（通知转 Alarm 延迟补刷），`SqlLogTailFollowTest`×5 / `SqlLogPanelFilterTest`×1 / `SqlListV179HeadlessTest`×1 断言的「动作后列表已同步刷新」全部失效（headless 泵不到未到点的 Alarm），另 `ReplayGuardStormVerdictTest` 未登记进元守卫。本战役六轮定向 + 244 例集成收口全绿，**一个都没抓到**，全靠 CI 全量。
**正例**：动设置页 section 控件/面板布局/增删 JComboBox 等控件的提交，报告里写明「平台 UI 测试面，全量未跑＝not run 待收口」；**反例**：testFast 快桶绿就宣称设置页改动收口。
**追加口径（2026-11-07）**：**引入「延迟/异步化」机制的改动与改布局同价**——任何把同步刷新改成延迟补刷（时间窗、节流、Alarm、invokeLater 链）的提交，都会让既有 UI 测试里的「动作后立即断言」失效；此类改动的定向面必须显式列出受影响的面板测试类（`SqlLogTailFollow*`/`SqlLogPanel*`/`SqlListV179*` 等）并逐个跑到，或直接以 CI 全量轮为准再收口。修复口径＝测试侧注入同步调度器（`manager.catchUpScheduler = { _, action -> action() }`，机制本身由专项用例覆盖），不要为了让测试变绿去放宽生产窗口。
**追加口径（2026-11-14）**：**新增守卫/扫描类测试文件，定向清单必须含 `GuardSelfTestCoverageMetaGuardTest` 本身**——文件名含 `Guard`/`SourceScanTest` 就落在元守卫的文件名闭包扫描面（放 `convention/` 外的 `ui/gutter/` 也一样），漏登 `GUARD_CLASSES` 只在跑元守卫或 CI 全量时红。T-GutterFirstOpenDelay F1（`d3eb65079`）新增 `ui/gutter/MapperXmlSlowResolveFailGuardTest` 未登记，本地定向（含合并态四套件复跑）全绿，CI fast(1) `磁盘上存在未登记的守卫类` 才抓到（run 43606177980）；补登 `be43c4bf6` 同款先例已二现。
**Seen 4× (2026-10-25, 2026-10-26, 2026-11-07, 2026-11-14)**

### L14 判「搜不到」之前必须先跑对照查询，证明搜索接口本身是好的

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l14）
**证据**：`docs/调研报告/20261106-1435-磐维PanWeiDB容器镜像搜索与真机部署-调研报告.md` §1（Docker Hub `query=panweidb` 回 `count=0`，同接口 `query=opengauss` 回 `count=111` ⇒ 0 是真 0；反之 ghcr.io 连公开对照组 `homebrew/core/hello` 都取不到 200 ⇒ 该源本轮不可信，只能写「未取到」而不能写「没有」）；同族前例见 L7/L8 的「0 命中等结论必须配正对照」。
**正例**：每个「0」旁边并排给出同接口的已知非零查询读数；源本身不可用时把结论降级为「未取到」并写明原因。
**反例**：「搜了一遍没有」——不区分「接口坏了/被限流」与「确实不存在」，把工具故障写成事实结论。
**Seen 1× (2026-11-06)**

### L15 个人/社区重打包的厂商镜像只能作内部验证，对外结论必须标来源与「非官方」定语

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l15）
**证据**：`f111b4de`（skill 增补「个人命名空间重打包镜像的识别与定级」）、`da16ff75`（经验总结 §三：`registry.cn-shenzhen.aliyuncs.com/shine_fei/panweidb:3.4.0` 个人命名空间，index digest `sha256:18ecce71…`，包内确为厂商产物 `PanWeiDB_V3.0-S3.4.0_B01`，但分发链无人背书）。
**正例**：先按「产品专属指纹」定性（磐维：`gs_install`/`gs_om`/`pwadmin`/`pwaudit`/`pwsso` 在场 ⇒ 真厂商产物被重打包；只有 openGauss 通用件 ⇒ 改名冒牌，禁用）；引用时逐处带仓库全名 + digest + 构建时间 + 「第三方重打包，非厂商官方分发」。
**反例**：搜到同名镜像就当官方镜像写进结论/文档（与「不拿 openGauss 冒充」同根，只是更隐蔽——内容是真的，背书是假的）。
**Seen 1× (2026-11-06)**

### L16 注释里点名的守卫必须真的存在；平台能力结论必须带「在哪一版成立」的取证

**执行者**：DynamicEpComplianceGuardTest
**证据**：`DynamicInstallSupport` 类注释写「本插件注册的 EP 全部落在平台 `dynamic="true"` 点位上，由 `DynamicEpComplianceGuardTest` 守卫」——`grep -rn "class DynamicEpComplianceGuardTest" src/` **零命中**，这条「已合规」从未被机器验过。事实相反：243（IU-2024.3.7.1）的 `com.intellij.sql.dialect` 两处声明都**没有** `dynamic`，253/262/263 都有（`dev-support/probe-platform-ep-dynamism.py` 按 HTTP Range 抽发行包实测，2026-11-06）。于是 243 上更新必然回退「重启生效」（平台日志 `is not unload-safe because of extension to non-dynamic EP …`），用户报障时先被怀疑成渠道问题。时间线：`<sql.dialect>` 注册自 2026-10-14（`6199a2a7`）起，仓库里 2026-09-11 那次「免重启热替换实测通过」发生在注册之前——能力是后来退化的，文档没跟上。
**正例**：能力结论写成矩阵并带可复跑取证——「253/262/263 可热卸载；243 不可（平台 EP 非动态）」＋ 取证脚本路径；守卫写成能反向验证的静态扫描（登记表 ↔ 描述文件双向一致、取证必填、注册只许落在可选依赖描述文件）。
**反例**：在注释里断言「已由某某守卫保证」「全部落在 dynamic 点位」，既没落测试也没写适用版本；三周后按这条老结论排查，代价是一轮误判。
**Seen 1× (2026-11-06)**

### L17 测试环境容器 cap 必须按实测峰值给（1.5~2×），且必须同步压 DB 内部参数并留 swap

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l17）
**证据**：`103.36.220.245`（16GB）上 12 个数据库容器 cap 合计 **41 GiB**、**0 swap**、`available` 只剩 775MB（2026-11-06 23:5x 实测）；同一批容器的 DB 内部参数照大机器配——磐维 `max_connections=3000`（`postgresql.conf` 第 955 行覆盖第 82 行的 200）、`bulk_write_ring_size=2GB`、`cstore_buffers=512MB`，Oracle `sga_max_size=1.5G`，SQL Server `max server memory` 无上限，openGauss 族 `shared_buffers=1GB`。只压 cap 时容器会被自己的 DB 撑到 OOM-kill；只留 swap 则把泄漏掩盖成「慢」。本轮「swap 4GB + 内部参数 + cap 19.25GiB」三步做完：`available` 775MB → 3265MB，最高占用率 79.0%（OceanBase），`panwei_a` 109 词 / `gaussdb_kernel503` 197 词方言矩阵不退化（2026-11-07 00:5x）。
**正例**：`cap ≈ 实测常驻 1.5~2×` 且**必须高于 cgroup `memory.stat` 的 `anon`**（`docker stats` 含 page cache，会骗人）；先压 DB 内部参数再改 cap；主机 0 swap 时先加 4GB `/swapfile` + `vm.swappiness=10`；改完跑一次方言单实例子集确认词数与基线一致；反向验证要把 cap 压到**明显低于实际常驻**（本轮 64M 对 highgo 不够、16M 才 `OOMKilled=true/ExitCode=137`）。
**反例**：照「机器有多少内存」或「镜像 README 推荐值」给 cap，不看实测、不压内部参数；改完只贴「已设置 limit」而不验证容器真的被约束（也不验证数据库还能连通、方言矩阵还绿）。另有两个具体坑：磐维容器是 `--privileged`，它内部 `/etc/sysctl.conf` 的 `vm.swappiness=0` 会在容器重启时被 systemd-sysctl 写进宿主内核，把宿主设置冲掉；SQL Server 改小 `max server memory` 后内存不归还，必须重启容器才生效。
**Seen 1× (2026-11-07)**

### L18 时序类判据断言「调度值」，不要断言墙钟间隔比值

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l18）
**证据**：`SenderLoopBackoffTest` 原本用「相邻两次 accept 的墙钟间隔」断言退避在增长（`gap2 * 2 >= gap1 * 3`，即要求 gap2 ≥ 1.5×gap1）。nightly run 42230813933 在 2 核 runner 上红：`gap1=235ms`（设计 150ms）、`gap2=306ms`（设计 300ms）→ 612 < 705。反推开销：**第一段多出 85ms、第二段只多 6ms**——第一轮连接付类加载/JIT/首次握手的一次性成本，被算进了「退避」；同一提交重跑即绿（run 42258160804）。
**正例**：给被测对象加**睡眠注入缝**（`BackoffSleeper`，生产 `Thread::sleep`、测试注入记录器），断言「被请求睡多久」的序列：`[150, 300]`；再补一条封顶用例（上限放到 5 次断开）断言 `[150, 300, 600, 600]`——与机器快慢完全无关，且比原来的比值断言更强（翻倍与封顶都被钉住）。反向探针：把 `backoffMs = min(backoffMs*2, max)` 改成常量 → 恰 2 红，报错直接给出期望/实际序列。
**反例**：拿 `System.currentTimeMillis()` 差值当判据、把一次性预热成本算进第一段；或为了「稳」把比例阈值一降再降（降到 1.1 时「完全不增长」也能过，判据失效）。
**Seen 1× (2026-11-07)**

### L19 夹具钉定值必须指向「CI 克隆的那个远端」可达的提交

**执行者**：`dev-support/check-lesson-demo-pin.py`（P-S 只读判据，落地 2026-11-30）
**证据**：`c2358cb6` 把 `dev-support/test-demo/demo-revision.txt` 从 `74cc257` 改成 `fcb1faf`，而 `fcb1faf` 只是 `.worktrees/mybatis-plus-sql-visualizer-demo` 那个 demo 克隆里的本地合并提交——Gitee 与 GitHub 两侧 demo 仓都没有它。push-test run 42351712089 的 7 条测试腿（`fast (1)`/`fast (2)`/`test (1)`~`test (5)`）全部红在「准备测试 demo」步，日志 `error: pathspec 'fcb1faf' did not match any file(s) known to git` → `[test-demo] ERROR: git checkout fcb1faf failed`，一条断言都没跑到；同轮 `build` 与 `verify 243/253` 是绿的，说明红与代码无关。此后 gate run 42352333430 复现同一红。
**正例**：钉定值只在「已 push 到 CI 克隆的那个远端」时才成立。改钉定值前先跑两条只读判据——`git -C <demo> ls-remote origin master` 取远端 head、`git merge-base --is-ancestor <新钉> <远端head>` 判可达；两条都过再提交。本次处置：把该提交合入 demo master（`be5b727`）后双推（Gitee `99f0cb3..be5b727` / GitHub `7ded665..be5b727`），`fcb1faf` 成为 master 祖先，钉定值一字不改即全绿（gate run 42353060693 15 job 全 success）。注意那份克隆比远端还旧（连 `99f0cb3` 都没有），直接 `git push master` 是非快进，必须先 fetch + merge。
**反例**：在某个工作树的兄弟目录里做完夹具改动就提交钉定值，不确认那份克隆的远端有没有这条提交；或凭「本地能跑」判断 CI 也能跑——本地能跑恰恰因为对象就躺在本机那个克隆里，与远端无关。
**Seen 1× (2026-11-07)**

### L20 覆盖安装（就地换 jar）后，会话内所有插件读数都不可信——必须重启再验收

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l20）
**证据**：2026-11-07 16:15 在日常 IDEA 2026.3（`IU-263.7307.200`）里用「Install Plugin from Disk」把 `2026.11.7` 换成 `2026.11.8-beta.1`，日志时序可逐毫秒对上：`16:15:11,913` 平台 SEVERE 落到本插件、`16:15:12,112` `SqlLogManager dispose`（旧实例卸载）、`16:15:12,391` 起 `Light service cn.song.mybatisplus.visualizer.config.PluginSettings not loaded because classloader is being unloaded` 开始刷、`16:15:15,95` 新 jar 写入 `plugins/mybatis-plus-sql-visualizer/lib/`、`16:15:16,11` 新版本加载。此后该会话一直刷到 16:31 仍未停（`idea.log` 单文件 16634 条，当天所有滚动日志合计 10 万+）。关键判据是**起点早于文件替换 3 秒**：平台是先卸载旧插件、再落新包、再加载，所以刷屏的起点正是旧 classloader 被 dispose 的时刻。旧版本的界面对象（预览页签、控制台 header 里被 `replaceAction` 接管过的工具按钮）仍挂在 UI 上，每次重绘成批回问那颗已死的 classloader——实测批次多为 11 的整数倍（11/22/33/55/77/88/110/242/286），卸载瞬间另有整段爆发（49/60/158 等），说明调用点是「一次重绘里若干次设置读取」，但**具体调用方未取证**（它在旧 classloader 里，新版本代码中不存在这条路径）。同一进程此前的日志段（`idea.11.log`/`idea.12.log`，替换动作之前）该串计数为 0。

**正例**：覆盖安装后**立刻重启 IDE**，再做任何验收；验收报告里注明「本轮是重启后的干净会话」。要判断某条 WARN 是不是插件缺陷，先看它在**未发生替换的会话**里是否复现——不复现就是卸载残留，别去 `src/main` 找调用点（调用方是已卸载的旧类加载器，新版本代码里根本不存在这条路径）。同理，就地换包的那个会话里做功能验收，结论一律标「会话态可疑」，只用来取证现象，不用来判定修复是否达标。

**反例**：把刷屏当插件缺陷去排查（会一路查到「谁在轮询 `PluginSettings`」，但那 11 次/批的调用方在旧 classloader 里，新版本怎么改都消不掉）；或者在刚换完包的会话里直接宣布「换源失效已复现/已修复」——本轮正是这个会话里同时看到 263 的 `setMapping` 真缺陷和这堆残留噪音，两者混在一份日志里极易互相误判为因果。
**Seen 1× (2026-11-07)**

### L21 改 data class 构造签名后，跨工作树的定向读数必须核对重编——增量编译残留旧字节码会伪装成回归

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l21）
**证据**：券 F2b（`2521991a`）给 `AgentEvent` data class 加 `aggregatedCount` 字段。F 券自己工作树首跑 24 红全是 `NoSuchMethodError: AgentEvent.<init>`（删 `build/classes/*/test` 重编归零）；同日集成分支收口（merge `fc15e8da` 后）`CrossChannelDedupeTest` 17/18 红同一报错——该工作树从未跑过 F 的代码，陈旧 class 来自更早的编译产物；删 `build/classes` 重编后 217 例全绿。两次都在不同工作树复现，**生产代码零缺陷**。
**正例**：改 data class / 构造函数签名后，凡「别的检出过红」或「跨工作树合并」的定向跑，先 `rm -rf build/classes` 再跑；或在报告里声明「已核对本次编译任务实际执行（gradle 输出 compileKotlin/compileTestKotlin 非 UP-TO-DATE）」。
**反例**：看到 NoSuchMethodError 就去查「谁改了调用点」——调用点没错，是磁盘上的旧 class；或把这种红当真回归去回滚修复提交。
**2026-11-09 补充（最高频触发源）**：`config/PluginSettings.State` 是最常被加字段的 data class，**任何给它加字段的提交都会让全仓引用旧构造器 / `copy$default` 的测试类失效**。当日两例：①第一波三路合并（`3080cad3`）后集成分支 **202 红**，全是合成构造器 `NoSuchMethodError`，其中 `HibernateLogParserTest` 56/56 全红（该合并无人碰过 Hibernate）——清产物后 186 类 2041 例全绿；②L4 给 `State` 加 `ibatisXmlEnabled` 后 `GutterGroupsTest` / `MapperNavigationGutterGateTest` 6 红（`State.<init>` / `copy$default`）。
**判据**：某类**整类全红**且报错是 `<init>` 或 `copy$default` 的 `NoSuchMethodError` → 一律先 `rm -rf build/classes`，不要去查调用点。
**2026-11-25 补充**：给 `PluginSettings.State` 加 `logAutoOpenYield`（`12b84ae03`）后 `PluginSettingsPanelUiTest` 4 例全红（`State.copy$default` 的 `NoSuchMethodError`）；本拍 `compileTestKotlin` 是执行态（非 UP-TO-DATE）仍未重编这些类，删 `build/classes/kotlin/test` 后 41 例全绿。加 State 字段后整桶定向按「先清测试产物」跑。
**Seen 5× (2026-11-07 ×2, 2026-11-09 ×2, 2026-11-25 ×1)**

### L22 后台长命令禁用 `2>&1 | tail -N` 收尾——失败正文会被管道截断吞掉，退出码还会被换掉

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l22）
**证据**：`./gradlew buildPlugin 2>&1 | tail -15` 后台跑，失败后日志文件只有 gradle 警告尾 + `BUILD FAILED in 9s`，`What went wrong` 段整段丢失；重跑不带 tail 全量落盘才看到真因（`prepareSandbox` 对沙盒内 jsqlparser jar 的 mmap 锁，`请求的操作无法在使用用户映射区域打开的文件上执行`）。tail 先于异常处理执行，等于把排障证据裁掉只留结论行。

**第二形态（2026-11-12）退出码也被换掉**：`./gradlew test … 2>&1 | tail -60` 拉起的后台任务，收尾报 `exit_code 0`，而日志正文写着 `359 tests completed, 2 failed` / `BUILD FAILED`——管道把整条命令的退出码换成了 `tail` 的。于是「后台任务完成」与「构建成功」在工具层读数上完全一样，只有翻正文才看得出红。附带一半是进度不可见：`tail` 要等上游 EOF 才开始输出，中途去读输出文件恒为空（本轮两次误以为任务没起来）。

**正例**：后台长命令重定向全量到文件（`> /tmp/build.log 2>&1`）+ 紧跟一句 `echo "GRADLE_EXIT=$?"` 把真退出码打进日志；判读用 grep 提取；必须 tail 时对失败路径重跑一次不截断的采集。`reverse_probe.py` 据此固定为全量捕获 + 失败时打错误行子集。
**反例**：`| tail -N` 当作「日志瘦身」常态化——tail 的 N 行里恰好没有失败原因时，二次重跑 whole job 的成本远大于第一次就落全量；或者拿后台任务的 exit_code 当构建结论。
**Seen 2× (2026-11-07, 2026-11-12)**

### L23 runIde 沙盒开着时 gradle 构建失败 ≠ 构建坏——先探针验证沙盒里的部署再决定重建

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l23）
**证据**：集成分支 `buildPlugin` 两次 `BUILD FAILED in 4~9s`，`What went wrong`＝`prepareSandbox` 拷贝 `jsqlparser-5.3.jar` 到沙盒插件目录报 mmap 锁（用户正开着从该工作树启动的 runIde）。但沙盒内 `mybatis-plus-sql-visualizer-2026.11.7.jar` 部署时间（13:32）晚于全部合流，python zipfile 扫 class 找 `MIN_FLUSH_INTERVAL_MS`/`CountSnapshotAccumulator`/`catchUpBehind`/`hasStalePendingNotify` 四标记全命中——**沙盒已是目标构建，构建失败无需处置**。同日 L22 的 tail 截断让第一次还误判为「构建坏了要修」。
**正例**：runIde 沙盒存活期间要出新包：①先用类内字符串探针（zipfile 扫新增符号）验证沙盒 jar 是否已含目标改动；②含→直接用，不含→请用户关 IDE 后再 build（覆盖 mmap 文件必然失败）。runIde 每次启动自动部署当前源码构建，「部署失败」与「部署过期」要分开判。
**反例**：反复重跑 buildPlugin 撞同一把锁；或为绕锁去改 gradle 配置/清沙盒——沙盒是用户的活会话，动了直接打断验收。
**Seen 1× (2026-11-07)**

### L24 方言套件外指共享实例时固定表名互删——跑前先错峰确认，根治＝运行唯一前缀（**已根治，2026-11-27 补回归守卫**）

**执行者**：DialectTableIsolationConcurrentTest
**规则**：多个方言套件轮次（本地 Docker 外指腿 / `dialectExternalVerify` / CI 夜间方言腿 / DBX 临时探测）并发打**同一共享实例**会互删表——套件用固定表名 `dev_info` / `mpv_batch_probe` / `kw_probe_<词下标>`，`createWithRetry` 开跑先 `DROP TABLE`、finale 再 `DROP`，两轮并发即互相删对方的表。
**证据**：`DialectVerifySupport.kt:265/317/345/437/521-528/601/606/654/674`（固定表名与 DROP 逻辑，20261107 调研册 §五-3 代码级取证）；T-DockerGateOffload（2026-11-07，`a7c924e2`）把 Docker 五腿也并入外指通道后，共享实例的并发源面扩大（本地 `-PmpvDockerTests=true` 腿新增）。既有缓解仅「建表失败清残留重试一次」，对持续并发无效。
**正例**：跑外指腿前确认该实例当前无其他套件轮次（本地其他车道/夜间 CI 时刻表错峰）；**反例**：两轮套件同时打同一实例，A 轮种子表被 B 轮开头 DROP，读数红且难归因。
**Seen 1× (2026-11-07)**——本轮只登记不重构；根治方案（运行唯一 schema/表前缀）在计划册实施记录挂账，待复发或外指面再扩大时立项。
**根治已落地（2026-11-27 核销）**：`DialectVerifySupport.runSuffix()` 现产出 `pid_base36_启动时刻_base36_轮次`，`suffixed()` 给每个基础表名加该后缀（长度 ≤30 字符，兼容 Oracle 12c 前标识符上限），并发两轮各用各自的表。回归守卫 `DialectTableIsolationConcurrentTest`（同一 H2 内存实例 `CyclicBarrier(2)` 并发两轮 × 10 轮，worker 1 刻意晚 5ms 复现真实交错）——把 `runSuffix()` 改回空串则必红，这是它唯一的存在理由。原临时探针 `TmpL24CollisionProbeTest` 已按此转正（探针 KDoc 原写「验证后删除」，转正时改写为回归守卫说明）。

### L25 置顶 change-notes 新块时两件事同批做完并跑机器判据，且必须跑在打 tag 之前

**执行者**：dev-support/check-change-notes.py、ChangeNotesRatingLineGuardTest
**规则**：每次在 `gradle/plugin-change-notes.html` 加 `<h2>v{版本}</h2>` 块，同批做两件事并各跑一条机器判据——①**删掉上一块的「好用的话，欢迎到 Marketplace 页评分留言」**（`ChangeNotesRatingLineGuardTest` 断言全文只出现 1 次）；②**本版块内不得出现全角 `（ ） ：`**（现由 `dev-support/check-change-notes.py` 在 tag 前源码级判定，产物级再由 CI 在 `:buildPlugin` 后跑 `inspect-plugin-zip.py` 复核）。两条都要在 `git tag` 之前绿：文案会被 `patchPluginXml` 编进 zip 内的 `plugin.xml`，`plugin-change-notes.html` 与 `update/preview.update.json` 两处文案还必须逐字一致。
**证据**：2026-11-09 发行 v2026.11.9-beta.1 两处同时踩——①本地先跑守卫，`ChangeNotesRatingLineGuardTest` 1 红（评分引导句出现 2 次，`v2026.11.8` 历史块那行没删），改后 29/0/0/0；②自检放在**发布之后**才跑，`inspect-plugin-zip.py` 报 FAIL（第 3 条「新增中兴 GoldenDB 方言（第 15 种）…」的全角括号），此时 GitHub Release `438955517` 与 Gitee 发行版 `1290785` 已是带病产物，只能 tag 前移（`65e03bae` → `f9c5b0c3`）+ 重发一轮。
**正例**：把这两条判据串进「提交发行提交之前」的清单（`T-ReleaseChecklist-发行检查清单.md` RC-P3/RC-P5），`check-change-notes.py` 跑在 `git tag` 之前（秒级、零 Gradle），产物级 `inspect-plugin-zip.py` 由 CI 在 `:buildPlugin` 后对发布 zip 复核，红了改文案重提交。**反例**：先 tag、先发、再自检——代价是一整轮门禁 + 双通道重发 + tag 前移。
**Seen 4× (2026-10-29, 2026-10-30, 2026-11-09 ×2)**——评分引导句累计三次被守卫抓到（前两次见 `ChangeNotesRatingLineGuardTest` 类内背景 KDoc：用户 2026-10-29 与 10-30 两度点名），本次起把「新块置顶同时删旧块那行」写成发行动作而非靠记性；全角标点 2×（2026-11-09 两例）：beta.1 是第 1 条目含全角括号；**v2026.11.10-beta.1 是第 2 例、形态不同**——全角**冒号**在条目中部（「预览参数可填值：动态条件…」），括号检查过了冒号没查。且本次即便**发版前跑了守卫测试（绿）也没用**：`ChangeNotesRatingLineGuardTest` 只管评分句，全角当时只在 `inspect-plugin-zip.py` 里、需要先有 zip，所以漏了。判据实现现已换成双轨：静态判据（评分句 / 最新块 / 裸 @ / 首个 h2 / 全角 / preview 逐字一致）由 `dev-support/check-change-notes.py` 在 tag 前秒级完成、零 Gradle 并带 `--self-test` 反向验证；产物级由 CI 在 `:buildPlugin` 之后对真正发布的那份 zip 跑 `inspect-plugin-zip.py`。两条文案判据仍须在 tag 前绿，本地 gates 虽不再跑 gradle，发行门禁（`releaseGate` / CI build）照常 `buildPlugin`，产物级复核挂在它后面——不是不需要 `buildPlugin`，更不是放行先发后检。本次 tag 两次前移（52f84f95→7d640980 夹具修正→44ab2393 文案）+ 双通道重发两轮。该半边继续留活跃区累计。评分句半边已按账本约定升级为 S11（`规范/编码与验收标准-规范.md`）。

### L26 用户报「多一个图标 / 点不跳」时按锚点矩阵逐格核，别只修截图指到的那一格

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l26）
**规则**：同一个能力在插件里通常有**多套锚点与多条入口**，要列矩阵逐格核——
①预览图标至少两格：**调用行锚**（`JdbcTemplateSqlGutterLineMarkerProvider` 等，锚方法名 identifier）与**方法定义锚**（`StringSqlMethodGutterLineMarkerProvider`，锚方法签名、扫方法体）；XML 侧还有语句行锚。
②跳转至少三格：gutter 图标点击、`GotoDeclarationHandler`（Ctrl+Click/Ctrl+B）、`PsiReference`；且**方向是两格**（Java→XML 与 XML→Java 各一个 handler，互不共享）。
修完一处要把矩阵其余格逐个写成「现在谁认领 / 修后谁认领」，并在**每个格子**补真实入口用例。
**证据**：2026-11-10 内测轮连续两次踩同一形态——`beta.3` 只让位了调用行，`UserDaoImpl` 的方法定义行（`StringSqlMethodGutterLineMarkerProvider` 扫方法体字符串 SQL 调用，iBatis 语句 id 命中白名单、接收者归类 UNKNOWN）照旧亮一枚点开没有 SQL 的图标；券 B 只接了 gutter 箭头点击与 Java→XML 的 GTD，XML→Java 的 GTD 从未实现（`psi.referenceContributor` 只造 `refid`/`resultMap`/`parameterMap` 的引用），于是用户第二次报「还是有」「反之不行」。两处修复见 `63853e5d`。
**正例**：修前先列矩阵，修复按格落地；用例优先走**平台真实入口**（`GotoDeclarationAction.findAllTargetElements` + `GotoDeclarationOrUsageHandler2.testGTDUOutcome`，且必须在真 pooled thread 上跑——`Navigatable.navigationRequest` 有 BGT 断言，`ReadAction.nonBlocking().executeSynchronously()` 在 EDT 会内联），因为直调 handler 绿 ≠ 真实分派绿。**反例**：只跑被指出那个 provider 的单测就收工，下一轮真机再报一次同类。
**2026-12-08 复发（T-JdbcNonSqlLiteral）**：用户报内部封装命令派发 `execute("deleteTasks", payload)` 被误标成 SQL。一轮只修了调用行让位（`68d4c6e68`，`CommandNameLiteralGate` 接进 `JdbcTemplateSqlGutterLineMarkerProvider`），用户真机验收时 `handle` **方法名行**仍亮 1 枚——`StringSqlMethodGutterLineMarkerProvider.hasStringSqlCall` 与候选收集 `JdbcTemplateSqlPreviewService.collectMethodCandidates` 都没接同一判据；点方法定义还会列出 `[deleteTasks, pushProcess]` 两条伪候选。二轮 `319d9b35d` 补这两处，新增 3 条用例（修复前读数 `实际 [handle]` / `实际 [deleteTasks, pushProcess]`），51 例 0 失败 0 skip。锚点矩阵这次只核了「调用行」一格。

**Seen 2× (2026-11-10, 2026-12-08)**——两次都是「改完一个锚点就交卷」，且两次都出在同一对 provider（调用行 vs 方法定义行）上。

### L27 发行版正文里的 `@注解名` 必须用 `<code>` 包裹，`&#64;` 与反引号都挡不住

**执行者**：dev-support/check-change-notes.py
**规则**：`gradle/plugin-change-notes.html` 是发行版正文的源（CI 切块 → `gh release create --notes-file`），里面任何 `@` 紧跟字母的文本（Java 注解名 `@Query` / `@Embedded`，也包括「库名@host:port」这类角标文案）都会被 GitHub 解析成**用户提及**，发行版页面的 Contributors 于是列出与项目无关的账号。写法只有 `<code>@X</code>` 有效：`&#64;`（先解实体再识别提及）与反引号（裸 HTML 块内不跑 markdown 行内解析）**实测均无效**。判据＝`ChangeNotesRatingLineGuardTest#test注解名不得写成裸加号`（剥 `<code>…</code>` 后全文不得有裸 `@`+字母）；发布后还要拉页面数 `user-mention` 锚点复核，不能只改源码就收工。
**证据**：`28b93e64`。`POST /markdown` 四形态同一样本对照：`&#64;Embedded` → 输出仍 `<a class="user-mention">`；反引号 → 原样保留反引号；零宽空格 → 有效但引入不可见字符；`<code>` → 无 user-mention。对账读数：2026.10.26 只显示 Embedded、2026.11.7 只显示 host（正文是「库名@host:port」）、2026.11.8 起显示 query and Embedded，三版与正文 `@` 词一一对应；三个账号（query＝Roger Que、Embedded、host）在仓内 5847 个提交里一个都查不到。已发布发行版 30 个正文按 PATCH 改写（改内容，不删重建），页面复核 Contributors 区块消失、`user-mention` 归零。
**正例**：先单版本探针——改 1 个发行版 → 拉页面 HTML 数 `user-mention` 确认机制，再批量。**反例**：第一版按「HTML 实体应该能挡住」直接选 `&#64;`，改完 2026.11.10 页面毫无变化，还先怀疑成页面缓存；真因是解实体之后才做提及识别，若当时直接批量就是 30 个白改。
**Seen 1× (2026-11-10)**——用户报障「Contributors 每次多两个我不认识的」，同轮内先踩 `&#64;` 再说清。

### L28 发行前置是「门禁绿」，不是「`buildPlugin` 成功」——`inspect-plugin-zip` 只证明包内自洽，不证明平台兼容

**执行者**：dev-support/inspect-plugin-zip.py
**规则**：`./gradlew buildPlugin` 出得了 zip、`inspect-plugin-zip.py` 全项 PASS，**都不构成发行判据**。打 tag 之前必须先有一条**门禁读数**：本地 `./gradlew releaseGate`（清单 RC-P1d 的默认路径，约 51 分钟）或 CI `build-plugin.yml` `mode=gate`（约 15 分钟，全面并行）。前者覆盖 `verifyPlugin` 三目标 + `verifyMarketplace` ×3 + 分片全量 + `e2eFakeIde`；后者同样跑 build / verifyplugin / verify×3 / marketplace×3 / test×5。缺这条就发版＝用「能打包」冒充「可发行」，用户装不装得上、平台兼不兼容全是未知。差别在**判据的对象**：`inspect-plugin-zip`（现由 CI 在 `:buildPlugin` 之后对真正发布的那份 zip 跑）查的是包内三方版本一致与文案，`verifyPlugin` 查的是**这一份字节**在 243/253/263 三个目标 IDE 上能不能加载。
**证据**：2026-11-10 发行 `2026.11.11-beta.1` 时，本地只跑了 `buildPlugin` + `inspect-plugin-zip` + `ChangeNotesRatingLineGuardTest` + `BundlePlaceholderArityTest` 就打了 tag、建了 Gitee/GitHub 发行版（Gitee 1293976 / GitHub 440141088）；用户当场追问「你发行应该通过 CI 吧」。事后补派 `mode=gate`（run `42788614860` @ `9d32d936`，与 tag `308f5f96` 在 `src/` 零差异）。同一轮的前一版 `2026.11.10` 正式版是按规矩走的：release run `42758016138` 17/17、`verifyplugin` 验的就是待下发 zip。
**正例**：按 RC-P1d 走——本地 `releaseGate` 为默认路径，需要干净环境才走 CI；要省时间用 RC-P1c 的「零代码改动复用」判据（相对上次全绿提交在 `src/main`/`src/test` 零差异可沿用分片读数），**但 `verifyGate` 不适用复用**：版本号进 `plugin.xml`，jar 变了必须在新产物上重验。**反例**：把「构建成功 + zip 内省 + 文案守卫绿」当发行门禁（本轮即此形态），三条都绿也换不来一句「能装在 243/253/263 上」。
**Seen 1× (2026-11-10)**——用户点名「应该通过 CI」，同轮补派门禁。
### L29 织入型 enter/exit 配对不能只挂「方法体里显式出现的返回点」——被调方异常逃逸时没有出口点

**执行者**：`StatementWeaverExceptionExitTest`（子项目既有行为测试，真织入 + 真 JVM 加载），落地 2026-12-01
**规则**：给方法体插 enter/exit 钩子做配对计数（嵌套门、计时、事务边界都属这类）时，只在 `IRETURN/LRETURN/ARETURN/ATHROW` 前插 exit 是不够的：**异常从被调方法抛出、而本方法体没有 try/catch/finally 时，字节层只有一条正常返回指令、一个 `athrow` 都没有**，出口钩子无处可插 → enter 计入、exit 永不执行，深度/计数永久偏 1。判据必须是「异常穿过本方法时也走出口」——把方法体包一层 catch-all handler（`TryCatchBlockNode` → 调同一出口 → `athrow`），并用「夹具方法自身无 try/catch、委托调用抛异常，抛完后同线程下一帧仍产出」的用例钉住；反向验证摘掉 handler 必须变红。
**证据**：T-NestGateObserve 离线定案（计划 §11.8.5，2026-11-10）：`StatementWeaver.weaveMethod` 的 `isTimedExit` 只认显式返回点；磐维 A 模式 `org.panweidb.jdbc.PgStatement.execute(String)Z` 原始字节只有 `invokevirtual executeWithFlags` + `ireturn`（无 handler、无 athrow），失败 DROP 的 `SQLException` 逃逸时出口不存在 → 该线程 depth 永久 +1，后续整类语句被当成外层抑制，而 `nestSuppressed` 为 0（被抑制的是最外层自己）。织入产物逐方法计数：enter=1、exit=显式返回数（`execute` 1/1、`executeQuery(String)` 1/2），排除「双重入口」；真机对照：两次失败 DROP 泄漏（`nestStale=2/nestMaxDepth=3`），两次成功 SELECT 不泄漏（`nestStale=0/nestMaxDepth=1`）。
**正例**：先做「织后字节 enter/exit/返回点逐方法计数」再下结论，并用成功/失败两条载荷做对照；**反例**：拿「exit 数 == 显式返回指令数」当健康判据收工——它天然看不见隐式异常出口（本轮首版就是这么把「成功路径也泄漏」写错的）。
**Seen 1× (2026-11-10)**

### L30 发行方向固定为 CI → GitHub → Gitee；`--from-github` 是 Gitee 拿到门禁产物的唯一通路

**执行者**：dev-support/mirror-releases-to-github.py、dev-support/gitee-release.py
**规则**：发版的顺序是「CI 构建+门禁+发 GitHub（正文由 CI 模板生成，含提交号、构建记录、折叠历史）→ `gitee-release.py --from-github` 让 Gitee 取**同一份门禁产物**」。**禁止**「本地 `buildPlugin` → `gitee-release.py` 先发 Gitee → `mirror-releases-to-github.py` 镜像到 GitHub」——这条反路上有两个必然后果：①GitHub 的附件是**本地构建字节**，与门禁 job 产出并在平台上验过的那一份不是同一个文件；②GitHub 正文由镜像脚本拼装，**缺 CI 模板里的 `actions/runs` 链接、本版变更段与折叠历史**。判据：`GET /releases/tags/<tag>` 的 `assets[].size` 应等于门禁工件大小，`body` 里应含 `actions/runs/`。

**证据**：2026-11-10 同一天两轮都走反了——`beta.1` 与 `beta.2` 都是本地构建后先发 Gitee（1293976 / 1294211）再镜像 GitHub（440141088 / 440204503）。用户当场纠正「应该是 GitHub 单到 Gitee 吧」。实测同一 tag 的两份包大小不同：本地 7,882,789 B vs 门禁产物 7,882,832 B（`MPV-Build` 时间戳导致必然不同哈希）。纠正路径：`mode=publish` 挂门禁 run（`run_id`）→ `gh release upload --clobber` 覆盖 GitHub 附件 + 按 CI 模板重生成正文（回读 `body_len=17584`、含 `actions/runs/` 与「本版变更」）→ Gitee `--from-github --replace`。中途还撞上 `--from-github` 的守卫：本地同名 zip 与 GitHub 内容不同会**硬失败**并要求先移走本地包（这与 [[pitfall-mpv-build-timestamp-vs-ci-zip-hash]] 同源）。

**正例**：`mode=release` 一条命令做完「构建+门禁+发 GitHub」，再 `--from-github` 收 Gitee；离线自测/内测包另存，不混进 `build/distributions`。**反例**：先本地打包去发 Gitee，再用镜像脚本补 GitHub——两侧字节与正文的来源都不一致，且事后要再跑一轮 publish 才能纠正。

**Seen 1× (2026-11-10)**——用户一句「应该是 GitHub 单到 Gitee 吧」点出方向错，同日两版都受影响。

### L31 探「平台有没有某能力」不许锚实现类名——类名/包名/module 属内部结构，会随版本搬走

**执行者**：`PlatformImplNameAnchorGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：反射探测平台能力时，锚点必须是平台**对外契约**：EP 名（`com.intellij.mcpServer.mcpToolset`）、设置页 id（`applicationConfigurable` 的 `id` 属性）、插件 id。实现类 FQN 只能出现在**候选链**里并保留旧形态，不能写成唯一判据；`Class.forName` 落空时的提示文案也不得断言「版本不够」——「页面搬走了」和「没装插件」是两回事，用户看到版本断言只会来报「我被拦了」。判据：同一页面上的两个探测（能力横幅 vs 动作按钮）必须指向同一层契约，否则会出现「横幅说平台在，按钮说平台不达标」的自相矛盾帧。
**证据**：T-McpSettingsJump（`3106e4c6`，2026-11-11 用户真机 2026.3 / `263.7307.200`）：平台 263 把 MCP Server 设置页从 `com.intellij.mcpserver.settings` 搬进新 content module `intellij.mcpserver.frontend`（`required-if-available="intellij.platform.frontend"`）并换包名；旧 FQN 在整安装（lib + plugins，含 `lib/modules/`）**零命中**，而页面 id `com.intellij.mcpserver.settings` 与插件 id `com.intellij.mcpServer` 一字未变。同帧横幅探 `com.intellij.mcpserver.McpToolset`（仍在公开模块 `intellij.mcpserver`）为真，按钮探旧类名为 null ⇒ 页面自相矛盾，提示把根因指成「需要 IDEA 2025.2+」。仓内同款问题还有第二份（`PluginSettingsPanel` 零调用方副本），两处同批修掉。
**正例**：先 `unzip -l` 扫清「旧类名还在不在、页面 id 变没变、EP 变没变」三件事再动手；修法＝候选链（新形态在前、旧形态在后）→ 平台按 id 打开并选中 → 都失败才提示，且用源码守卫钉住「设置页类名只允许出现在候选链文件」。**反例**：拿某个版本 jar 常量池里抄到的 FQN 当长期契约（本仓 20260915 就是「262 mcpserver.jar 常量池实证」写下这个类名的——当时全对，半年后搬走）。
**Seen 1× (2026-11-11)**

### L32 反向验证前先提交——`git checkout -- <file>` 回退的是整个文件，未提交改动一并消失

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l32）
**规则**：做「摘掉修复分支 → 期望变红 → 还原」时，被摘的文件必须先处于已提交状态。否则 `git checkout -- <file>` 还原的是**该文件到 HEAD 的全部内容**，同文件里其它未提交改动（常量区、data class 字段、相邻逻辑）一起被抹掉。两条路：先提交（哪怕只提交一版中间态）再摘；或还原时只用 Edit 把那一行改回，不用 checkout。
**证据**：T-CopyPlaceholderMarker（2026-11-11，`2e553316` 前的自查轮）：把 `assembleProduct` 的 `if (placeholderCount > 0)` 临时改成恒假跑反向，跑完 `git checkout -- CopyExecutableSqlAction.kt`——该文件的占位常量、`Product.simulationPlaceholderCount` 字段、markers 互斥逻辑全在未提交状态，一次抹掉，四处改动重做一遍。
**正例**：摘之前先 `git status` 确认目标文件干净；**反例**：把 checkout 当「撤销我刚才改动的那一行」用。
**Seen 1× (2026-11-11)**

### L33 增量构建下别手删 `build/classes`——要清就 `clean`，否则 Kotlin 侧 UP-TO-DATE、Java 侧找不到符号

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l33）
**规则**：为躲「旧字节码冒充回归」（L21）而清产物时，用 `./gradlew clean`（或 `--rerun-tasks`），**不要 `rm -rf build/classes`**。手删 circles 后 Gradle 的 `compileKotlin` 仍判 UP-TO-DATE 被跳过，而 `build/classes` 已不存在 ⇒ 依赖 Kotlin 类的 Java 源（如 `SqlLogToolWindowFactory` 引用 `SqlLogPanel` / `PluginSettings`）整片报「找不到符号」，看起来像真编不过。
**证据**：T-IbatisParamClassQuote 合并态验证（2026-11-11，master `e06fb3f50`）：`rm -rf build/classes build/tmp/compileKotlin build/tmp/compileTestKotlin` 后跑测试，`:compileJava FAILED — 16 个错误`，全是 `找不到符号 类 SqlLogPanel/PluginSettings`；改用 `./gradlew clean test ...` 后 49 suite / 550 例全绿。
**正例**：清产物用 `clean`，或在同一命令行带 `--rerun-tasks`；**反例**：只删 `build/classes` 就以为等价于 clean。
**Seen 1× (2026-11-11)**

### L34 短名解析在多模块项目里必须按「就近」收窄——单一命中才用等于常态弃权

**执行者**：`IbatisModuleNarrowingHeavyTest`（行为测试，多模块同名就近收窄），落地 2026-12-01
**规则**：用短名索引（`PsiShortNamesCache.getClassesByName`）把 XML/配置里的类名（如 iBatis `parameterClass`、`<typeAlias>`）解析成 `PsiClass` 时，**不能只接受「全项目唯一命中」**——多模块工程里同名实体是常态（demo 项目三个 `User`），一律弃权等于该能力在真实项目里从不生效。收窄顺序：FQN 直查 → 短名唯一 → **按语句/file 所属模块过滤**（候选与使用点同模块者优先）→ 仍不唯一才弃权。
**证据**：T-IbatisParamClassQuote（2026-11-11，`cb4ec1ed3` 首版）：demo 里 `sqlmap/User.xml` 的 `parameterClass="User"` 解析到 3 个候选（`cn.song.ibatis2demo.model.User` / `probe.User` / `cn.song.mybatisplusdemo.entity.User`）⇒ `singleOrNull()` 返回 null ⇒ 引号修复在真机完全不生效，用户从 Java 调用行与 XML 语句行两处复现同一现象；而单模块的 Heavy 测试全绿，读不出这个问题。
**正例**：候选解析一律带上下文（模块 / 源根 / 包）收窄；**反例**：拿「唯一命中」当保守策略——测试环境往往只有一个同名类，掩盖真实项目的重名面。
**Seen 1× (2026-11-11)**

### L35 判「用户手上那个包有没有这条修复」看 jar 内的类/字节，别信版本号

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l35）
**规则**：用户报「还是复现」时，判「他跑的是不是含修复的包」必须拿产物取证——扫沙盒插件 jar 的类表/字节（`zipfile` 列名即可）或以行为差异为准。**插件版本号不是判据**：`runIde` 每次启动按当前源码构建部署，`plugin.xml` 版本号没人动就仍是旧号，「版本号没变」与「代码是旧的」是两件事。
**证据**：T-IbatisParamClassQuote（2026-11-11）：第一轮我据此弹「沙盒是 `2026.11.12-beta.2`，不含本轮修复」并让用户重装；第二轮扫 jar 才看到 `IbatisParameterClassResolver.class` **已在包内**（用户重启过沙盒，runIde 已部署新源码）——版本号相同掩盖了「新代码已上线」，白耗一轮，且把用户引向「去看包版本」。
**正例**：`python -c "import zipfile;print([n for n in zipfile.ZipFile(j).namelist() if 'X' in n])"`；**反例**：拿版本号/构建时间当唯一判据、据此下「你没装上新包」的结论。
**同日内第二例（T-ExecPsiGate，2026-11-11 晚）**：连续给了四个同版本号（`2026.11.12-beta.2`）的包，只在嘴上说"重建了"，没给可自查的凭据——用户实际装的停在 `7ab0d5335`（F6b），后续 F7 那次修复从未被验过，白耗一轮。补的规矩：**每次给包必须同时给 `sha256` + 一句"装完确认 `plugins/<id>/lib/<jar>` 的修改时间"**，并在判定"他的包是旧的"之前先扫安装目录的字节。
**Seen 1× (2026-11-11)**

### L36 「多候选就弃权」这类保守降级，必须先在真实项目形态上量出歧义度，否则是「测试全绿、真机从不生效」

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l36）
**规则**：写「歧义时宁缺勿错」的降级分支（短名解析、模糊匹配、多结果取一）之前，先用一条命令量真实数据的歧义度（同名类数、候选分布、模块数）。歧义在真实项目里是常态时，「弃权」等于该能力从不生效——正确做法是**引入收窄维度**（模块 / 源根 / 包 / namespace）把候选降到唯一，而不是把弃权当稳妥。同一道理也适用于「取第一个」「按字典序取最小」这类兜底：先看真实分布再定。
**证据**：T-IbatisParamClassQuote（同日两版对照）：`cb4ec1ed3` 写 `singleOrNull()`（弃权），单模块 Heavy 测试全绿；真机 demo 有 3 个 `User` ⇒ 恒弃权 ⇒ 用户从 Java 调用行与 XML 语句行两处复现，多花两轮。收窄维度＝语句所属模块（`ModuleUtilCore.findModuleForPsiElement`），`5a2e0419d` 落地后真机验收通过。歧义度本就是一条命令的量：`find . -name User.java | wc -l`。
**正例**：先量歧义度再定策略，策略里带收窄维度；**反例**：把「唯一命中才用」当默认保守值——它在测试环境（单一同名类）永远绿。
**Seen 1× (2026-11-11)**

### L37 为「防粘词」补分隔时，判据必须取「不补就拼成一个词」，不能取「两侧都无空白」

**执行者**：`TrimSeparatorCriterionTest`（行为测试，补分隔判据），落地 2026-12-01
**规则**：在拼接缓冲里补分隔符（空格）防粘连，判据要落在缺陷本征上——只有**左侧收尾是操作数**（标识符字符、右括号、右方括号、引号、`?`）**且右侧起笔是标识符字符**时才补；「相邻两段都无空白」是表象判据，它把 `(`、`,`、`)` 与 `?` 之间也一起撑开。同理，任何「为了不粘」而加的分隔/兜底，先问一句：**不加真的会错吗**——不会错的地方加分隔，就是把一个契约（渲染形态逐字比对）改成另一个契约。
**证据**：T-MbgExamplePreview R2（2026-11-11）：R2 首版按「两侧都无空白即补空格」修 `andand`/`1or`，`<where>` 里的 `IN (?,?)` 被撑成 `IN ( ? , ? )`，`SqlPreviewPanelForeachValuesTest` 两例在 CI 连红三轮（run `42959261562` 分片 4、`42963361087` 分片 4、`42966848222` 分片 3）；收到「会拼成词」后定向 80/0/0、宽面 103 suite / 1124 例 0 失败，而 `andand`/`1or`/`)or(` 三种粘连判据同时保持（`6212f24e0`）。
**正例**：判据写成「不补会拼成一个 token」；**反例**：把「相邻且都无空白」当补分隔的条件，靠 CI 去发现它撑开了哪些既有契约。
**Seen 1× (2026-11-11)**

### L38 解释「平台为什么拒绝」时，判据必须与被拒对象同一层级

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l38）
**规则**：复述平台闸门条件前，先读它的字节码确认**它在问谁、问的是哪一层**（文件 / 父目录 / 内容根），我们的观测面跟着同层级取。用文件级谓词去解释「父目录不可用」永远解释不通，只会落到「未知」——而交互层是按成因挂入口的，「未知」等于没有入口。推论：**「判不出成因」不等于「没有可给的下一步」**，兜底档也必须给一个可点的动作。
**证据**：T-ExecPsiGate F5（2026-11-11）：263 的 `AbstractFileViewProvider.shouldCreatePsi()` 第一层判 `isFileIgnored(file.getNameSequence())`、第二层判 `findDirectory(vFile.getParent())`；真机（`IU-263.7307.200`，`IntelliJIdea2026.3/log/idea.log` 行 27664–27749）上文件级 `isExcluded=false / isUnderIgnored=false / regHideExcluded=false` 全绿而 `findFile` 恒 null，归因落 UNKNOWN，面板只剩一行红字（用户原话「执行sql错误，没有引导用户调整配置信息」），白耗一轮验收。改法两件：目录探针并进分类器（`dirCanHostPsi`）+ 写文件前用同一个平台调用先探一次；`UNKNOWN` 档同时补上兜底入口。
**正例**：先反编译确认闸门的**接收方层级**，探针直接复用平台那一条调用（`PsiManager.findDirectory`）；**反例**：把手边现成的文件级谓词当通用解释，靠真机日志一轮轮试。
**Seen 1× (2026-11-11)**

### L39 修「某条信息没显示」之前，先枚举**这个回调的全部消费点**是否都接上了

**执行者**：`CallbackConsumptionWiringGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：给"失败原因 / 提示 / 入口"接线时，不许只改「我复现时走的那一条调用链」。先去数同一个回调（此例 `onError`）在文件里有几个调用点，逐个核对；再接一条**源码护栏**（禁用 `onError = { … resultPanel.showError`）把"漏接"变成红灯。判定顺序也要改：看到"同一功能两个入口，只有其中一个正常"，先 diff 两个入口的**接线**，不要先怀疑数据或竞态——接线差异能造出与竞态完全一样的现象（有时有、某入口恒无）。

**证据**：T-ExecPsiGate F9（2026-11-11）：`ui/SqlPreviewPanelExecution.kt` 里五个执行调用点只有两处把 `onError` 接到 `showTempFileError`，主执行路径（`recoverConsole` 分支 / `executePrepared` / 全链 `SqlExecutor.execute`）与 EXPLAIN 结构化准备链四处直连 `resultPanel.showError`。于是"临时文件失败 → 按原因给蓝字入口"这条功能在**直接点执行**上从未生效过，只有「更多 → 切换数据源」那条能看到——用户连着三轮用这个对照给我指路（"点击更多-切换数据源 才正常"），而我前五轮都在追"成因在哪一步丢"，前提就错。修完 `ExecPsiFailureHintTest` 19/0/0，反向把主路径改回裸 `showError` ⇒ 护栏用例恰 1 红。

**正例**：接一条逻辑前先 `grep` 该回调的全部调用点并逐一改；改完加源码扫描护栏；**反例**：只改复现路径，然后靠"现象时有时无"去猜并发。

**Seen 1× (2026-11-11)**

### L40 一次性元数据别走共享可变状态，让它**随载体走**（消息/返回值/回调参数）

**执行者**：`ExecFailureCauseCarrierGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：跨线程、跨渲染次数传递的小块元数据（失败成因、诊断快照、提示级别）优先编码进**载体本身**——错误文案里带标记、返回值里带字段、回调参数里带对象。只要还留一处"谁清谁写"的约定，就一定会被重复渲染、并发写方或类重载打掉。共享字段只配当兜底层。配套口径：读方**不清空**（由下一次写入覆盖），清理责任不放在读方。

**证据**：T-ExecPsiGate F3→F8（2026-11-11 五轮，同一病根犯了四次）：① F3 预热链入口清空 `lastTempFileFailure` → 文案退化 `unknown`；② F5 并发失败覆盖 → 归因错；③ F7「读一次就清」被**同一次失败的第二次渲染**清掉（一条失败投递两次：`gate.abort(持有者)` + `consumed.complete(排队意图)`，切源那条 `prepareOwner=null` 只投一次所以正常）；④ F8 才改成把成因编码进文案 ` [hint=XXX]`（`withExecHint` / `parseExecHintMessage`），至此跨线程/跨渲染/跨类加载器全部免疫。复现用例：把成因编码退回旧行为 + 共享字段置空 ⇒ 恰 2 红。

**正例**：`fail()` 产出带标记的 reason，UI 侧解析并剥离标记（展示干净、日志保留）；**反例**：把成因存 object 字段、靠读方 `consume` 清空，然后为每次"丢了"再打一个补丁。

**Seen 1× (2026-11-11)**

### L41 收窄「怎么认一个对象」的契约前，先枚举仓里既有实现与夹具暴露的是哪一种形态

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l41）
**规则**：把「取不到 X 就丢弃/降级」写成新契约之前，先 `grep` 全仓有多少实现与测试桩只提供**另一种**同名取法（`getDisplayName` vs `getName`、`getUrl` vs `getJdbcUrl` 这类平台同义方法）。只认一个方法名会把合法条目静默判成"无名"，症状**不是报错**而是「集合被滤空 → 索引落空 → 回调既不 onChosen 也不 canceled → 调用方永远收不到结果」，最后表现为一堆**看似无关**的用例红。取名/取键这类兼容面一律走**方法名候选链**，全都取不到才算缺席。

**证据**：T-DsListAddSource 回归（2026-11-12）：`c728c8058` 给 Runner 弹层加「`optionalRunnerName` 为空即不渲染」，而该函数只反射 `getDisplayName`；`LogToSqlPanelExecuteTest.CallbackRunner` 只实现 `getName()`（数据源对象形态也一样）⇒ 唯一一条被滤掉、弹层变空，`testPlatformPopupSelectionDisposeIsNotUserCancellation` 在推送测试连红四轮（run `43127711688` / `43129449046` / `43134264631` / `43136753539`，断言 `expected [CallbackRunner@…] but was []`）。修法＝候选链 `getDisplayName` → `getName`，都空才判无名（`d289ac1a6`）；定向 49/0/0，反向把候选收窄回单方法 ⇒ 恰 2 红（CI 那条 + 新增回归用例 `testB侧_只暴露getName的runner必须保留_不得判无名丢弃`）。

**正例**：候选链 + 「两条都取不到才缺席」+ 补一条钉死「只暴露另一种取法」的用例；**反例**：拿单一反射方法名当"这个对象有没有名字"的唯一判据，靠 CI 去发现被滤掉了什么。

**Seen 1× (2026-11-12)**

### L42 一条测试腿「绿」却不产出逐例口径，就是空绿——先补可见性，再谈覆盖率

**执行者**：dev-support/test-shard-aggregate.py
**规则**：凡带「环境不满足就 println + return」这类显式绿跳的腿，必须在同一 job 内产出一行逐例汇总（files / tests / skipped / failures）。没有这行数字，`BUILD SUCCESSFUL` 什么都不证明。判定顺序也固定：**腿红先读环境**（实例起没起来、连没连上），**腿绿先读逐例口径**（跑了几例、跳了几例）；两者都不读就写结论，等于替下一次踩坑铺路。闸门先只钉「检测本身失效」——`files=0` 或 `tests=0` 即失败；跳过率留观察，别在没摸清底数时动门禁口径。

**证据**：T-NightlyLocalMysql（2026-11-12）：`database` 腿自 2026-11-05 起连的是远端 `103.36.220.245:25900`，那台机 MySQL 不可达时 `DataSourceJdbcSmokeTest` 等用例按「显式绿跳」直接 return，于是夜间连红 6 轮里这条腿一直是 success，日志里只有步骤名和 `BUILD SUCCESSFUL in 9m 24s`，没有一个逐例数字。补一步解析 `build/test-results/**/TEST-*.xml` 后首轮读数 `files=10 tests=86 skipped=0 failures=0 errors=0`（run `43146861779`），同轮 `e2e` 从 `PASS=13 FAIL=13` 变 `PASS=26 FAIL=0`。

**正例**：`if: always()` 汇总 XML 打印逐例读数，只对「一例没跑」设闸；**反例**：拿堆栈里唯一的 `BUILD SUCCESSFUL` 当覆盖证据。

**Seen 1× (2026-11-12)**

### L43 CI 需要外部实例时，先问「它能不能由 runner 自给」，再把环境腿与代码眼分开定责

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l43）
**规则**：把测试腿绑到共享服务器前，先查三件事：runner 能不能自起该服务（GitHub 的 service container **只在 Linux runner 支持**，windows/macOS 一律不可用）、镜像里有没有 server（有客户端 ≠ 有 server）、自起要几步。能自给就自给——共享实例会把「别人的机器挂了」变成「我们的门禁红了」，而且连带断言会把根因埋掉：一个库连不上能生出十几条业务断言失败，读报的人只看到最后一条。确实不能自给的腿（需要多种真引擎的 dialect 这类），必须在记录里显式写「环境腿、只能服务器侧修」，别让下一个人从代码里找原因。

**证据**：T-NightlyLocalMysql（2026-11-12）：`e2e` 腿连 secret `MPV_DB_URL`（`103.36.220.245:25900`），那台机 MySQL 不可达时 demo 应用照常起在 8082，但首条查库 `HikariPool-1` 初始化失败（`CommunicationsException` → `ConnectException: Connection timed out`）→ 探针「等应用就绪超时 120000ms」→ `断言 PASS=13 FAIL=13`，11-10 与 11-12 两轮同形。改成 runner 本地 zip 8.0.45 + `mysqld --install` 注册 Windows 服务后 `PASS=26 FAIL=0`（探针 16.6s，run `43143657370`），同轮 `database` 腿转真跑。同轮 `dialect` 仍红在 `panwei_a:26101 / gaussdb_kernel503:25882 Connection refused`——那是环境腿，代码侧绕不过去。

**正例**：`services:` 不可用时用「zip + `--initialize-insecure` + 注册 Windows 服务」自给，起库与灌库两步都硬失败；**反例**：让 CI 腿依赖一台没有 SLA 的测试机，再靠加断言去「提高覆盖」。

**Seen 1× (2026-11-12)**

### L44 `Query.findFirst()` 当短路用会在 `ReferencesSearch` 链上恒空——用 `forEach` 提前终止

**执行者**：`QueryFindFirstShortCircuitGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：想在「全项目引用检索」这条链上只要第一个命中，别用 `ReferencesSearch.search(...).findFirst()`：真机大工程上它能稳定返回 null（同一方法 `Find Usages` 有 253 处引用、索引健康检查也是干净的）。正确写法是 `forEach { hit = it; false }`——语义等价、同样提前终止、不把结果收成 List。更要紧的是**判据顺序**：这类「检索拿不到 → 静默返回 null → 上游退回占位骨架」的链路，必须留一条能自证的读数（本次加了 `[m2] trace … methods=1 noCallSite -> criteria=0`），否则「已修好」与「从未生效」在日志里长得一模一样。

**证据**：T-PreviewOpenPerfM2 端到端验收（2026-11-12，cust-big-demo 大工程）：面板产物停在 `WHERE ( {{ criterion.condition }} ? )`、`[open-perf] … m2=101`，埋点给出 `methods=1 noCallSite`；同刻在 IDE 里对同一方法 `Alt+F7` 得 253 处。同一 `findFirst` 写法此前只在 Heavy 测试里跑过，而那条路本来就 `refs=0`（引用索引未建），**从未被真机证过**——M5 的「findFirst 提前终止」属未验即用。

**正例**：`forEach` 取首个命中 + 空结果时打 `totalRefs` 诊断；**反例**：把「测试里也能编译」当成「检索语义成立」。

**Seen 1× (2026-11-12)**

### L45 硬杀沙盒 IDE 会留坏索引：`NOT indexable` + Go-to-File 全空，删 `system/index` 重来

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l45）
**规则**：沙盒（runIde）别 `Stop-Process -Force`。硬杀后重启常见两症：`ProjectIndexableFilesFilterHealthCheck - Following files are NOT indexable but they were found in filter. Errors count: N`，以及 `Ctrl+Shift+N` 对任何文件名都返回空（工程树看起来正常、类索引还能用，最容易被误判成「工程没加载」）。处置：关掉沙盒后删 `<sandbox>/…/system/index` 与 `system/caches` 再起，重扫约 2 分钟即恢复。**正确关法是关 IDE 窗口（等同 File → Exit）**：它会走正常退出序列，刷缓存与索引；Gradle 工具窗里停 `runIde` 任务与 `Stop-Process` 在这一点上等价（都是直接终结进程）。附带现象（偶发）：`config/options/trusted-paths.xml` 有时来不及落盘，下次启动还会弹「Trust and Open Project」——本轮两次硬杀里发生一次、另一次正常落盘（mtime 早于杀进程），所以它不是稳定判据。

**证据**：2026-11-12 端到端验收，为换版本两次硬杀沙盒 IDE；首轮 Go-to-File 正常，第二轮起对 `CustAddressMapper`/`pom.xml` 一律空结果，日志 `Errors count: 1502`（示例行含项目根目录与 `pom.xml`）；删索引重启后同查询立刻命中两条。

**正例**：换版本前走 IDE 正常退出，必须硬杀时预留「删索引重扫」的时间；**反例**：把 Go-to-File 空结果当成内容根/模块配置问题去改 `.iml`。

**Seen 1× (2026-11-12)**

### L46 合成输入先看输入法：`typewrite` 会被中文 IME 吃成候选词

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l46）
**规则**：GUI 探针往 IDE 输入框写字一律走**剪贴板粘贴**（`gifkit.paste`：`SetClipboardData` + `Ctrl+V`），别用 `pyautogui.write/typewrite`——中文输入法处于中文态时 ASCII 会被合成候选词（实测输 `pom.xml` 得 `破灭. x|m`，结果列表全是「消灭了/小毛驴/写满了」），于是「查不到文件」这类假阴性会一路误导到内容根、索引、Maven 导入上去。同一次会话里前几轮成功、后几轮失败，正是 IME 被快捷键（如 Shift 切换）翻过去的表现。

**证据**：2026-11-12 端到端验收，同一查询先成功后失败，截图查询框是 `破灭, CustAddressMapper`；改粘贴后一次命中。

**正例**：粘贴后截图核对输入框文本再 Enter；**反例**：拿「查不到」直接推断索引坏了（本轮真索引坏另有一条 L45，两者叠加过一次）。

**Seen 1× (2026-11-12)**

### L47 多仓推送别拿凭据文件里的 `owner/repo` 拼 URL；推送脚本一律纯 ASCII

**执行者**：`dev-support/check-lesson-push-ascii.py`（P-S 只读判据，存量基线只许收缩），落地 2026-12-01
**规则**：同一个 owner 下多个仓库时，推送 URL 里的**仓库名必须显式写死**，不能读 `.local/*.json` 的 `repo` 字段——那份文件常常是从别的仓整体拷过来的，字段还写着原仓名，拼出来的 URL 会把 A 仓的提交往 B 仓推。push 前先把目标 URL 打出来（token 打码）再执行。另外推送脚本**只写 ASCII**：PowerShell 5.1 对无 BOM 的 `.ps1` 按 ANSI 解码，中文注释会把下一行吃掉——变量赋值被吞后 URL 变成 `https://host/owner/.git/`（实测 403 `token is not authorized to access this project`，且报错文案完全不指向「变量为空」）。

**证据**：2026-11-12 推 demo 仓，第一版脚本用 `$ge.repo` 拼 URL → 实际目标 `gitee.com/songrenshuo/mybatis-plus-sql-visualizer.git`，被远端 `! [rejected] (fetch first)` 拦下才没把 demo 提交推进插件仓；改成写死 `mybatis-plus-sql-visualizer-demo` 后同一脚本又因中文注释吃掉 `$repoName` 赋值而推成 `gitee.com/songrenshuo/.git/`（403）；注释译成英文后 `30932a0..7689f60` 双仓正常推上。

**正例**：仓名常量 + 回显目标 URL + 纯 ASCII 注释 + `-c credential.helper=` 与 `GIT_TERMINAL_PROMPT=0`；**反例**：读凭据文件里的 `repo` 当目标仓（它只是元数据，没人保证与所在仓一致）。

**Seen 1× (2026-11-12)**

### L48 标签被截成 `Xxx.yy...` 先别改省略号逻辑：那是 Swing 自己截的，内边距没算进列宽

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l48）
**规则**：`JLabel` 的文本放不下时，**Swing 自己**会把尾部换成 `...`（保留头部），这条路绕开我们自己的省略实现——所以看到「头部保留 + 尾省略号」就要怀疑「组件宽 − 内边距」不够，而不是去调中段省略的保留比例。纪律有两半：① `preferredSize.width` 被钉成「文本宽度」的行，边框必须**先落地再量**（`getInsets` 晚于度量就等于按「没有内边距」算可用宽度）；② 列宽预算要按「每行文本 + **该行**内边距」取最大，不是「最大文本宽 + 最大内边距」。判定截断态时用可绘宽度（列宽 − 左右内边距），这样即使因视口上限被压窄，也是走我们那套「保留尾部」的中段省略，而不是被 Swing 摘掉尾巴。

**证据**：2026-11-12 真机（`deleteByExample` 面板）：三行集合标签里 `criteria.criteria` / `criterion.value` 显示成 `criteria.crit...` / `criterion.va...`，而同一套「列宽随视口自适应 + 全名 tooltip」的修复（`2096fa2f5`）已在包内。两步取证：8× 放大截图确认是保留头部；JDK8 headless 探针 `SwingUtilities.layoutCompoundLabel(avail=70, "criteria.criteria")` → `"criteria.crit..."` 逐字复现。算账也对得上（同字号探针读数）：文本 77px 被 `LABEL_COLUMN_MIN_PX=80` 抬到 80，行内边框再吃掉 8px，绘制区 72px < 77px。

**正例**：边框由 `columnLabel(text, width, border)` 在度量前落下 + 预算吃进 `border.getBorderInsets(null).left`；**反例**：只把列宽上限从「硬编码 260」改成「视口 × 比例」——那一步改了上限、没碰内边距，真机上该截的还是截。

**Seen 1× (2026-11-12)**

### L49 横幅/告警挂在「重渲染」路径之外＝停在上一轮的判定

**执行者**：`PreviewBannerRerenderGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：交互式预览里同一份产物有两条更新路径——「开窗」与「勾选后重渲染」。任何由产物派生的**呈现态**（告警横幅、风险提示、降级说明、行尾标注）都必须在**两条路径**上都重算；只在开窗时算一次，用户改完勾选看到的就永远是开窗那一刻的结论。落地口径：把「本轮产物派生的态」集中成构造函数（本轮＝`updateMeta`），重渲染分支结尾统一调它；**新增派生态时同时问一句「重渲染分支会不会重算」**。

**证据**：2026-11-12 真机：`deleteByExample` 取消勾选 `_parameter != null` 后产物已从 `delete from CUST_ADDRESS WHERE ( {{…}} ? )` 变成 `delete from CUST_ADDRESS`，面板上「预览未完整还原」照挂（`xmlErrors` 确实按帧刷新，但消费它的 `updateMeta` 只有 iBatis 分支调）；反过来，产物变成无 WHERE 的全表 DELETE 时也**没有任何风险提示**——两个症状同因。

**正例**：重渲染分支结尾 `updateMeta(result)`，风险判据取**未回填**的本轮产物；**反例**：把横幅状态当成 `showResult` 的一次性产物（或拿回填后的文本判关键词——参数值里的 `where` 会污染判定）。

**Seen 1× (2026-11-12)**

### L50 摘除式反向探针要自证生效：改完 grep 目标语句，剩余引用必须是 0

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l50）
**规则**：临时摘掉一行修复做反向验证时，`old_string` 只覆盖**那一行本身**，别拿紧邻的插入行当锚点；改完立刻 `grep -c '<目标语句>' src/main` 确认它真的不再被执行（从 1 变 0）。这类探针最阴的失败是「探针没落地」——修复仍在跑，用例当然还是绿的，而这份绿与「这个修复其实是多余的」在读数上一模一样。同理，多路探针同跑时，某一半边绿要先看探针足迹，不要直接读成「该修复不必要」。

**证据**：2026-11-12 T-PreviewBannerLiveRefresh：摘 `updateMeta(result)` 时 Edit 的 `old_string` 取的是紧邻的 `writeRiskWarning = fullTableWriteRisk(base)` 行，于是新加的 `// updateMeta(result)` 注释与**原来的**调用并存，探针等于没打；三处探针同跑时 A/C 各自变红、D 那半边绿，差一步就写成「这条修复不必要、可以删」。换成整行锚点并 grep 确认剩余 0 次后，`XmlPreviewBannerRefreshTest` 恰 1 红，断言正是「产物已无占位 ⇒ 陈旧渲染警示必须随本轮清除」。

**正例**：探针后先 `grep -c` 自证 + 只跑测那条行为的用例；**反例**：拿摘要行/相邻行当锚点摘调用，探针绿了不留足迹就下结论。

**Seen 1× (2026-11-12)**

### L51 retry 救不了「一次性读完」的下载：先确认有没有续传语义，判据用服务端给的 digest

**执行者**：dev-support/release-beta.ps1
**规则**：把「重试」当万灵药之前，先看被重试的动作有没有**续传/幂等**语义。一次 `urlopen(...).read()` 拉 8MB 附件没有续传——链路每轮在同一处被掐时，重试只是把同一个失败从头再演一遍，每轮还白付前面已经下过的字节。正解：`Range` 从本地已落字节续拉 + 块级 flush 落盘；判据用**服务端声明的 digest**（GitHub Release API 的 `assets[].digest` 就是 `sha256:…`）而不是「长度相等」；连续 N 轮零进展即判链路不可用，并**把替代通道写进报错**（同一次 Actions 运行的 `plugin-<n>` 产物是同一份字节，走另一条 host）。同理，`gh run watch` 的退出码不能当发行结论——代理掐断会让它提前退出，判据永远取 `gh run view` 的 `conclusion`。

**证据**：2026-11-12 发 beta.4，`gitee-release.py --from-github` 的下载步三轮分别停在 0.83MB / 1.78MB / 1.97MB（`http.client.IncompleteRead(831805 bytes read, 7267971 more expected)`），每轮都从 0 重来；换可续传 `curl -C -` 后同一份文件累积到 7.37MB 再补齐，随后走**同一个脚本的本地 zip 分支**建版，`--verify-only` [3/3] sha256 与 GitHub 声明逐字节一致。同轮 `gh run watch` 被代理掐成 `failed to get run … EOF`，而 `gh run view` 显示 16/16 全绿仍在推进——差点把网络抖动读成流水线失败。脚本已按此改造（`_download_asset_resumable`：`.partial` 续传 + `assets[].digest` 校验 + 零进展 3 轮放弃并打印替代命令），落地探针＝把 8,099,776 字节的包截断到 4MB 再让它续传，sha256 与 GitHub 声明一致。

**正例**：续传 + digest 判据 + 报错里带替代通道；**反例**：把「重试 4 轮全失败」当成网络暂时抖动继续干等。

**Seen 1× (2026-11-12)**

### L52 整机重建时，运维脚本只放服务器＝没备份；口令只放服务器＝备份永久失效

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l52）
**规则**：凡是要靠「服务器重装后照单重建」的东西，事实源必须在仓库里，服务器上的副本只是部署产物。两条具体要求：① 备份/部署脚本落 `dev-support/svbackup/`（仓库资产）+ `install-svbackup.sh` 幂等部署，改脚本先改仓库再重新部署，并用 `sha256sum` 核对仓库=服务器；② restic 仓库口令必须**离线双份**（服务器 `/etc/svbackup/pass` 之外，至少密码管理器或另一台设备各一份），AK/SK 丢了还能新建一对，仓库口令丢了没有任何恢复路径——对象还在，但 `--insecure-no-password snapshots` 只回 `wrong password or no key found`。用户放弃旧口令后另起新仓库时，**不要对同一 bucket 直接 `restic init`**（会重写 `config`/`key` 让旧数据彻底不可恢复），改用同一 bucket 的 `/v2` 路径前缀做独立仓库，旧对象原封不动。

**证据**：2026-11-12 重装后 `/usr/local/bin/svbackup-*.sh`、`/etc/svbackup/`、`/var/backups/svbackup/`、systemd 单元、restic 二进制全部蒸发，旧脚本无法逐字复刻只能按架构文档重写；本地全工作区与三台存活机（香港/百度云/华为云）都无 `pass` 副本，旧快照数据读不出。按用户授权用 `s3:.../songsrv-backup/v2` 新建仓库（repo `29b6eef669`），`init` + smoke 备份 + 完整 `svbackup.service` 主流程均 rc=0。详见 `docs/经验总结/20261112-2140-测试服务器整机重建与备份体系入仓-经验总结.md` §三/§四与 `.agents/skills/srv-backup-restore/SKILL.md`「四条铁律」。

**正例**：脚本入仓 + 部署副本 sha256 对齐 + 口令离线双份 + 新仓库用路径前缀隔离；**反例**：把 `credentials` 里的 AK/SK 当「凭据备份」——它不含仓库口令，AK/SK 有效也解不了密。

**Seen 1× (2026-11-12)**

### L53 多路重建先查 containerd content store，别把「docker images 空」当层没落盘

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l53）
**规则**：Docker 29 默认 containerd image store（`driver-type: io.containerd.snapshotter.v1`），层落在 `/var/lib/containerd/io.containerd.content.v1.content/blobs/sha256/<64hex>`（文件名即 digest），**与 `data-root` 分离**。整机重建第一步就该枚举它并按 manifest 的 digest 精确匹配、硬链接补进工作目录 → `docker load`，能省掉几小时逐层下载。但「pull 失败也保留层」不是普遍成立：highgo 大层响应超时后 5 层全在（68→76 blob），gaussdb 公共域末段额外 blob 超时却触发 dockerd 回滚把 5 层清掉（82→76 blob）。判别口径是失败后**立刻** `du -sh` content store 并按 digest 查在不在，在就复用、不在就重试，而不是只看 `docker images`。

**证据**：2026-11-12 重建，B 组用 content store 硬链接把 vastbase 13 层逐层 sha256 校验通过、零 curl 下载即 `docker load` 成功（1.31GB）；主控独立枚举实证 68 blob/2.4G（含 926MB/429MB/374MB/259MB/181MB 大层），highgo 5 个大层全 HIT、gaussdb 5 层一度全 MISS。`docker pull` 在本机三源单路都卡在「层落盘→image 提交」，正是靠逐层 curl + `docker load` 或改走轩辕专属域才落地。详见 `docs/经验总结/20261112-2140-…` §四与 `.agents/skills/db-env-provisioning/SKILL.md` §1 第 5/6 条。

**正例**：先 `find …/blobs/sha256 -printf '%f %s\n'` 再决定下不下载；**反例**：拿 `data-root` 只有 236K 就断言「什么都没下过」，或把「pull 失败层一定还在」写进口径。

**Seen 1× (2026-11-12)**

### L54 生成 pull 命令前先读服务方 Agent 文档；占位符必须逐字照抄

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l54）
**规则**：用户给出 `https://xuanyuan.cloud/agents.md` 这类服务方规范且要求「先阅读并遵守」时，**未读文档前不要生成 pull 命令或排错方案**；默认方案以文档为准（该文 §0.2 把 `registry-mirrors` 列为「禁止作为 Agent 默认」、§2.2 MUST 优先显式域名 pull、§3 MUST NOT 失败即换官方源）。另外本次环境会把消息里的 `{{PHONE_*}}` / `{{SECRET_*}}` 等占位符在显示层替换成随机串，**只能原样使用用户给的那个 id，不能凭记忆改写**——第一次 login 把 `18624714650` 写成另一个 `18210421986`，直接回「用户名或密码验证失败」；原样照抄后 `Login Succeeded`。

**证据**：2026-11-12 按文档 §1.2 查登录态、§1.3 一次性 login、§2.2 用 `docker.xuanyuan.run/...`（及用户补的专属域 `{PREFIX}.xuanyuan.run`，前缀真值不入库）为默认方案，SQL Server 按 §2.1 走 `-mcr` 专属域；失败按 §3.3 重试轩辕路径而非换官方源。highgo/gaussdb/opengauss/Oracle/OceanBase/mssql 六个大镜像都在 2~5 分钟落地（MB/s 级），比逐层 curl 的几十 KB/s 快两个数量级。详见 `docs/经验总结/20261112-2140-…` §七与 `.agents/skills/db-env-provisioning/SKILL.md` §1 第 8 条。

**正例**：读文档 → 查登录态 → 显式域名 pull → 分类错误重试；**反例**：凭印象继续用 `registry-mirrors`/免费域，或把占位符 id 改写后反复试错。

**Seen 1× (2026-11-12)**

### L55 systemd 服务不继承 `docker run -e`：安装期参数必须注入镜像层可 source 的文件

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l55）
**规则**：以 systemd 为 ENTRYPOINT 的镜像（磐维 PanWeiDB `init-db.service` 跑 `/root/run.sh`），**`docker run -e KEY=VAL` 的容器环境变量不会传进该服务进程**——PID1 `/proc/1/environ` 有，run.sh 进程 `/proc/44/environ` 没有，`systemctl show -p Environment` 为空。于是 ansible 收到 `-e dbcompatibility=` 空值，`gs_initdb --dbcompatibility=` 空值→引擎**默认落 A 档**，标称 B/MySQL 档的实例静默装成 A。修法无时序竞态：`docker create`（不 start）→ `docker cp` 往 `/root/.bashrc` 注入 `export dbcompatibility=B|A` → `docker start`（run.sh 第 2 行 `source` 它）。装完**必须验** `show sql_compatibility` / `pg_database.datcompatibility` 真的落对档，不能只看 `select 1` 通。

**证据**：2026-11-12 C 组首装 26100 装成 A 档，用 `systemctl show -p Environment` 空、`/proc/1/environ` 与 `/proc/44/environ` 对比、`gs_local` 日志第 511 行 `--dbcompatibility=` 三层证据钉死；注入后两实例实证 `gs_initdb --dbcompatibility=B|A`、`PW_COMPATIBILITY` 文件、四库 compat 全对档，A 档 `select dummy from dual`→X。同类「配置传不进服务」的变体：OceanBase `MODE=mini` 只自动建 `root@test`、不自动建 `xc3` 业务用户（首次 `xc3@test` 报 `ERROR 1045`，需 `root@test` 下 `CREATE USER 'xc3'` 且用户名不带 `@test`）。

**正例**：注入可 source 文件 + 装完验兼容档；**反例**：只改 `docker run -e` 并相信日志里的「安装成功」。

**Seen 1× (2026-11-12)**

### L56 三组并行重建：冲突由主控统一处置，判据落在磁盘字节与实连，不落在显示串

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l56）
**规则**：多子代理并行部署时，主控把「恢复作业基准」写成服务器上的共享文件，凭据只在 `/etc/svbackup/db.env`（600），基准里只写变量名；遇到组间抢带宽/抢共享层/孤儿进程，由主控读 `ps`/`du` 证据后统一清孤儿、定错峰顺序，**不叫子代理自己 kill**。判据要落在「写进磁盘的字节」与「实连 SELECT 1 通不通」：本次环境的占位符替换把库名、容器名、变量名都显示成随机串，三组一度以为不一致，最后靠 A 组逐字节 hex（`78 63 33 5f 74 65 73 74` = `xc3_test`）钉死所有脚本写进磁盘的是同一个真值。另：别在任务运行中改脚本——在途进程会读到写到一半的中间态，日志炸 `line 127: syntax error near unexpected token ')'`（内嵌 Python 泄漏到 shell），而事后 `bash -n` 磁盘版本是过的。

**证据**：2026-11-12 三组（A 轻量 5 / B PG 族与 OceanBase 4 / C 磐维与 Oracle 3）后台并行，主控统一处置 4 路 `docker pull` 并发挂死、孤儿 curl（PPID=1 仍在下 29MB 白占带宽）、`--max-time 900` 掐断 76MB 冷门层、脚本运行中改写等冲突；最终 12/12 容器 Up、12/12 端口可达、`verify-restore.sh` PASS=18 FAIL=0。子代理只跑定向验证、不跑全量/构建校验，如实登记 not run。详见 `docs/经验总结/20261112-2140-…` §五与 `.agents/skills/db-env-provisioning/SKILL.md` §1 第 1/4 条。

**正例**：共享基准 + 主控统一处置 + hex/实连判据 + 改脚本前确认无在途读者；**反例**：拿终端显示的替换串当真实值改脚本，或让子代理各自 kill 抢通道。

**Seen 1× (2026-11-12)**

### L57 整机重建的收尾必须包含内存治理轮；cap 有「运行时 + 重建脚本」两处事实源

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l57）
**规则**：按清单重建出来的容器只是「按台账旧 cap 起的欠压状态」——重建只压了部署脚本自带的那些参数，其余实例的内部参数全是镜像默认值。所以 §9 重建顺序的收尾固定一步是**内存治理轮**：① `docker update` 把 11+ 个 cap 全部收到 §2.5 目标值（在线、无重启）；② 逐实例核对内部参数（Oracle SGA/PGA、MSSQL `max server memory`、openGauss 族 `shared_buffers`/`max_connections`、MySQL/MariaDB buffer pool），欠压的按 §2.5 改法压掉。另外 **cap 有两处事实源**：运行时 cap 与幂等重建脚本里写死的 `--memory=`——只改前者，下次整机重放全部回退旧值；治理必须两处都改（`sed` 同步 start.sh/init.sh/a-deploy，参数化脚本在头注释记传参值），并同步台账 TSV 的内存列。

**证据**：2026-11-13 第二轮治理，采集实测四处欠压（Oracle SGA 1536M 默认、MSSQL `max server memory` 2147483647 无限、openGauss/Vastbase A/B `shared_buffers` 各 1024MB），cap 收缩 11 个（总 cap 40.7G→19.3G）+ 四处参数压缩后 `available` 3144→**4149MB**（+1005MB），13/13 数据面实连通；highgo 压 16m 反向验证 `OOMKilled=true Exit=137 Restarts=3`、恢复 512m 复活。重建脚本里抓到五处旧 cap（oceanbase start.sh `--memory=8g`、gaussdb init.sh 4g、vastbase A/B start.sh 4g/2g、a-deploy.sh 3g/2g）已全部同步。详见 `docs/经验总结/20261113-0057-测试服务器容器内存第二轮压缩-经验总结.md` 与 skill §2.5/§9。

**正例**：治理清单逐实例核（cap + 内部参数）+ 两处事实源同步 + 反向验证两次读数；**反例**：只 `docker update` 运行时 cap 就宣布「压完了」，重建脚本里旧 cap 原封不动。

**Seen 1× (2026-11-13)**

### L58 判容器重启循环用 `docker inspect` 确定性字段，别拿 `docker ps` 相对时间加时区心算

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l58）
**规则**：`docker ps` 的 `Up 2 hours` 是相对当前时刻的模糊展示；跨 UTC/北京两个日期工作（会话发生在夜里、服务器日志打 UTC）时，拿「记忆里的创建时刻」跟它对比极易把时区差当成重启循环。判据永远是 `docker inspect -f '{{.RestartCount}} {{.State.OOMKilled}} {{.State.StartedAt}}'`——这三个字段直接回答「重启过几次、有没有 OOM、到底何时启动」。

**证据**：2026-11-13 内存治理中途看到部分容器 `Up 2 hours`/`Up About an hour` 而「记忆里是昨天起的」，差点判成隐藏重启循环；inspect 证实 `restarts=0 / OOMKilled=false`、StartedAt 与创建一致——实际是把 UTC 和北京日期搞混（部署发生在当天 UTC 下午，容器确实只跑了 1~2 小时）。

**正例**：`for c in $(docker ps -q); do docker inspect -f '{{.Name}} {{.RestartCount}} {{.State.OOMKilled}} {{.State.StartedAt}}' $c; done` 一次看清；**反例**：盯着 `docker ps` 的 Up 时长加心算时区下结论。

**Seen 1× (2026-11-13)**

### L59 备份采集器的每个引擎分支都要真机跑一遍采集并真恢复一次——纸上配方在 dump 工具旗标语义上必错

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l59）
**规则**：多引擎备份采集脚本不能只按「同类语法拼命令」写完就算完——各引擎 dump 工具的旗标语义并不统一，**每个分支必须在真机跑一遍采集、并把产物真恢复一次**（skill §3.2 铁律「恢复才是验收标准」同样适用于验证采集器）。本轮五个分支全错或部分错：①MySQL 族拿 `mysqldump` 当枚举客户端（无 `-e` 选项）；②`gs_dump/gsql` 不认 PGPASSWORD 需显式 `-W'口令'`，而 `pg_dump` 的 `-W` 是无参 flag——连写口令会把字符逐个当短选项（`invalid option -- 'X'`），两类工具不能共用同一模板；③TiDB/OceanBase 容器内无客户端（借另一容器走网关 + `--column-statistics=0`）；④MariaDB 的 mysqldump 没有 `--skip-column-statistics`；⑤壳层面的三个：`timeout` 是外部命令调不动 shell 函数、「变量存命令再 eval」的双重引号重组会把 `sh -c` 参数切错位、函数版 dump 别丢 stdout 重定向。

**证据**：2026-11-13 恢复演练前置采集，五轮迭代（17:08→17:32）从 FAIL=6 到 FAIL=0、12 个 dump 覆盖 8 引擎；随后 9 引擎 restore 演练全通（MariaDB sandbox 首行、OB charset 45、Vastbase/openGauss 业务用户无建库权等 restore 侧坑实录见 `docs/经验总结/20261113-0105-七牛备份恢复演练全引擎打通-经验总结.md` 与 skill §3.2.1）。

**正例**：改一版 → 真机采一轮 → `restic ls` 盘点 → 灰度到全部引擎；**反例**：采集器写完只跑一次 systemd rc=0 就当全绿（rc=0 只代表脚本没崩，单库 FAIL 会被告警淹没）。

**Seen 1× (2026-11-13)**

### L60 外部连不上先按四层排，`refused` 与「握手期断连」不是一回事

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l60）
**规则**：真机实例「外部连不上」不许直接归到网络。按四层从外往里排，错在哪层、报错就长什么样：①宿主机端口 `ss -tlnp`（无进程＝容器没起）②DNAT 目标 `nft list chain ip nat DOCKER` 与容器实际 IP 对照（指向已消失的 IP ⇒ **超时**）③容器内监听地址（只听 `127.0.0.1` ⇒ **refused**）④`pg_hba.conf` 放行来源（只放行容器网段 ⇒ 外部连接在**握手期被踢**，pgjdbc `The connection attempt failed.`、原生客户端 `os error 10054`，**不是 refused**）。判据口诀：refused 在 ①③、超时在 ②、握手期断连在 ④。配套两条纪律：改 hba 用 `gs_ctl reload` 不用 restart（restart 会打断在跑的真机矩阵，红了自己也分不清谁弄的）；「端口 OPEN」不算活的证据——`docker-proxy` 会先自己完成 TCP 握手，必须做到客户端能查（`SELECT 1`）。

**证据**：夜间 `dialect` 腿连红四轮（11-09 起，run `43125167048` / `43143657370` / `43154447017` / `43335074786` 系）读数恒为「通过 2 / 失败 2」，失败两实例同在 `103.36.220.245`（panwei_a:26101、gaussdb:25882），通过两实例同在 `114.66.55.245`。前两层都正常，第三层 gaussdb 只听 loopback（改 `listen_addresses='*'`），第四层三套 hba 全只放行容器网段——修完第三层后报错从 `Connection refused` 变成 `The connection attempt failed.`，我一度按网络排查；用 DBX 从本机直连复现 `10054` 才定性，补 `host all all 0.0.0.0/0 sha256` 后 gaussdb 539ms、panwei A 984ms 连通，随后 run `43337831586` 出 **`通过 4 / 跳过 0 / 超时 0 / 失败 0`**（mysql84 262 词 / pg16 86 词 / panwei_a 109 词 / gaussdb_kernel503 197 词），夜间 17/17 全绿。方法全文见 `docs/经验总结/20261113-0845-夜间dialect腿连红根因与真机实例对外可达四层排查法-经验总结.md` 与 skill §4.5。

**正例**：每层各取一条读数写进结论，改完用「外部视角」复验（DBX/公网客户端，而不是容器内 localhost）；**反例**：看到 `connection attempt failed` 就归因「跨洋网络抖动」，或拿容器内 `SELECT 1` 通当作外部可用。

**Seen 1× (2026-11-13)**

### L61 判「平台能否加载这份状态」不能拿 `Json.parseToJsonElement` 的成败当判据——它对裸值宽松

**执行者**：`JsonLoadabilityVerdictGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：要判「这块 JSON 平台能不能反序列化成功」，必须按**平台那个 serializable 的类型要求**去校验，而不是「能否解析成 `JsonElement`」。`Json.parseToJsonElement` 对**未加引号的值是宽松的**（`{"k": 8d6c2a1b}` 会解析成一个非字符串 `JsonPrimitive` 而不抛错），而平台 `BasePropertyService.MyState` 是 `Map<String,String>` 的**流式严格解码**，遇到裸值直接 `JsonDecodingException: Unexpected JSON token ... Expected quotation mark '"'`。两者判据不一致的后果不是「多修」而是**「永远不修」**：真机损坏形态被判成健康，自愈逻辑全程空转。通用化：任何「探测某份文本是否可用」的判据，都要对齐**真正消费它的那一方的解析器与类型**；能拿到对方同一入口就用同一入口，拿不到就按它的类型约束自己写形态校验。

**证据**：T-WorkspaceHeal 定向测试首轮 12 例红 3 例（`test缺尾引号`、`test两端都缺`、`test别人插件键坏`），诊断读数 `DIAG jsonAccepted=true err= | bothOutcome=Healthy`——宽松解析器确实放过了裸值。改成「`keyToString` 每个值必须是 JSON 字符串 + `keyToStringList` 必须是字符串数组」后 15 例全绿，并留回归用例 `test裸值必须判不可加载即使宽松解析器放过它` 把两者差异钉死。提交 `d87853744`。

**正例**：先写一条「证明宽松解析器会放过这个形态」的用例，再写「我的判据必须拒绝它」的用例，两条并排放；**反例**：用 `runCatching { Json.parseToJsonElement(x) }.isSuccess` 当「是否合法」的唯一判据（本项目真机损坏形态下它恒为 true）。

**Seen 1× (2026-11-13)**

### L62 compose 只认领带自己 label 的容器：在役机器上 `up` 必撞名；已有卷要 `external: true`

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l62）
**规则**：把在役容器写成 compose 配方时，三件事必须在文件里显式表达，否则「配方看着对、一跑就废」：
① **`network_mode: bridge`**——不写的话 compose 会另建 `<project>_default` 网络、容器落到新网段，
凡是有「按已知网关 IP 直连」的旁路（本项目备份采集借另一容器走 `172.17.0.1`）或把容器 IP 写进配置的
（磐维 `listen_addresses`）都会静默失效；② **已在役的命名卷加 `external: true`**——只写 `name:` 会报
`volume "x" already exists but was not created by Docker Compose` 并试图创建同名卷，`external` 才是"别管它直接用"；
③ **compose 靠 `com.docker.compose.*` label 认领容器**，在役容器没有这些 label 而 `container_name` 唯一 ⇒
在役机器 `up` 必撞 `Conflict. The container name ... is already in use`。所以这类配方的定位只能是
「全新机器一键起」，在役机器只当应然状态参照。另：配方里写 canonical 镜像名时，经 mirror 拉下来的 tag 名
带前缀（`docker.xuanyuan.run/x`），不 `docker tag` 回 canonical，compose 会去官方拉并撞匿名限流。

**证据**：2026-11-13 落 `dev-support/db-env/docker-compose.yml`（13 服务，逐字段从 `docker inspect` 抄录）。
`docker compose config --quiet` RC=0、13 服务/13 端口/3 heavy/3 external 全对；`--dry-run up -d` 依次暴露三件事：
先因 `pingcap/tidb:v6.5.6` 无本地 tag 去 Docker Hub 拉 → `toomanyrequests: unauthenticated pull rate limit`；
补 tag 后报三条卷 `already exists but was not created by Docker Compose`；再加 `--profile` 看全 13 服务时
确认它把在役容器全判成 `Creating`（即不认领），且会另建 `db-env_default` 网络。修 `external` + `network_mode`
后复验：卷警告 0、网络不再创建、13 服务全解析。详见 skill §10 与 `dev-support/db-env/README.md`。

**正例**：`config --quiet` 过语法门禁 → `--dry-run up` 看计划与警告 → 逐个消警告并确认不建多余资源；
**反例**：只 `config --quiet` 说"配方 OK"（它不校验卷归属、网络模式、image tag 是否本地存在）。

**Seen 1× (2026-11-13)**

### L63 后台阻塞读锁与 EDT 写意图升级是死锁对：两侧栈各自都「像在正常干活」

**执行者**：`L63WriteIntentDeadlockPairTest`（等价夹具，读者/写升级互斥 + 有界等待），落地 2026-12-01
**规则**：看到「IDE 打开即卡死 / 窗口白屏 / 冻结报告每 5 秒一份」时，先按**锁对**查，不要先当性能问题查。判据是两份栈合起来读：
- 后台侧出现 `ReadAction.compute → computeBlocking → ReferencesSearch / PsiSearchHelper`（阻塞读动作，**不可被写动作取消**，索引期还会同步等 smart mode）；
- EDT 侧出现 `runIntendedWriteActionOnCurrentThread → WriteAction.run → runWriteActionBlocking → prepareWriteFromWriteIntentBlocking → upgradeWritePermit`（写意图读锁在有读者时无法升级）。
两者互为对方的等待来源，索引推进又要写权限 ⇒ 闭环。三条纪律：①索引检索不得在阻塞读动作里跑，用 `ReadAction.nonBlocking{}.inSmartMode(project).expireWith().coalesceBy()`；②EDT 不得在写意图上下文里就地升级写锁，写体走投递 + 有界等待；③「BGT 等 EDT、EDT 永不反向阻塞」是对偶，反方向也要写成纪律（本次事故就是反方向没写）。另外：改了投递形态不等于解冻——平台对 nonModal 投递拍同样套 `runWithWritingAllowed`，只有把「对立面的长读者」拆掉才真正解除。

**证据**：2026-11-13 用户 Linux 冻结（`threadDumps-freeze-20261113-082447`，8 份 dump 每 5 秒一份、持续 >40 s；工程 >1000 表 / 上万实体）。栈 1 绿底帧 `MbgExampleCallResolver.prefetch → resolve → ReadAction.compute(:95) → computeBlocking(ReadAction.java:88) → findCallSite → ReferencesSearch`；栈 2 `AWT-EventQueue-0` `TransactionGuardImpl.runWithWritingAllowed → dispatchDocWriteOnEdt(:2588) → DocWriteContext.runWriteSafe(:72) → docWriteOnce(DataSourceSelector.kt:2085) → WriteAction.run → prepareWriteFromWriteIntentBlocking → upgradeWritePermit`。版本相关性：`2026.11.11` 的 gutter provider 无 prefetch（`git show` 实证为空），`2026.11.12` 新增；同一 M2 检索预览链有 dumb 门、预取链没有（`XmlPreviewService.kt:121` vs `MbgExampleCallResolver.prefetch`）。修后定向 133/0/0/0（17 类，含 4 个 plugin.xml 守卫）；反向验证：摘 dumb 门 6 例 1 红、改回就地写 4 例 1 红。详见 `docs/开发计划/20261113-0839-T-StartupReadLockFreeze-…-开发计划.md` §二/§三/§十三。

**正例**：两份栈按「谁在等谁」对齐成一条环，再用版本 tag 对照找驱动点；**反例**：只看 EDT 栈判「插件在 EDT 干了重活」，或只看后台栈判「检索太慢」，各自都能解释现象却修不到点（改投递形态的实验即证伪：冻结点不变）。

**Seen 1× (2026-11-13)**

### L64 反查/索引类缓存别挂 `PsiModificationTracker`——插件自己的 PSI 写入会把它顶掉，「每次打开都重扫」

**执行者**：`CacheInvalidationStampGuardTest`（P-T convention 守卫，落地 2026-11-30；5 处既有违规 2026-11-30 已修、基线表清空）
**规则**：给「全工程扫描 → 结果缓存」选失效基准时，先问一句**这条链路自己会不会改 PSI**。预览/执行/补全链会写执行文件、建临时 PsiFile、在对话框里改文档——这些都递增 `PsiModificationTracker.modificationCount`，于是「版本相等」的判据在**每次用户操作之后**都失配，缓存退化成「每次重扫」。正确基准＝**项目结构版本**（`ProjectRootModificationTracker`：文件增删/依赖/模块根变化才涨，改已有文件正文不涨）+ 一个 TTL 兜住「改了注解/常量这类正文修改」。仓内已有同款实证（`LibrarySweepCache` KDoc：改一个文件 4→16，故不用 PSI 版本），本次是第二次踩——**新写缓存照 `LibrarySweepCache` / `ReverseLookupCache` 抄基准，别默认挂 PSI 版本**。

**证据**：2026-11-13 真机（`cust-big-demo`，16804 类）同一份日志里热冷交替：`18:52:59 resolve=2ms`（缓存热）→ 我们自己写 exec 文件 → `19:00:08 resolve=3994ms`、`19:00:44 resolve=3737ms`；`request→dialog` 4190/3931ms，而同时段另两次是 94/319ms。修法（`c96759946`）：一次扫描建「表名 → 类」全表索引（不再「查一个表名扫一遍」）+ 结构版本 & TTL(5min) 失效 + 索引建立中后来者不等待。定向 `EntityClassFinderHeavyTest` 18/0/0/0 + `EntityClassFinderIntegrationTest` 21/0/0/0；反向（换回 PSI 版本基准）两条守卫各恰 1 红。

**正例**：先把「谁在改 PSI」列清再选基准，并用真机同 session 冷热交替读数验证（同一份日志里 2ms 与 3994ms 并存＝缓存被判失效，而非扫描变慢）；**反例**：拿「缓存命中」日志行当命中证据——`entity cache hit` 与 `resolve=3994ms` 可以同时出现（两段是不同缓存），只看那一行会判成「缓存没问题」。

**Seen 1× (2026-11-13)**

### L65 平台注解索引的键是**注解简单名**、且**属性值不进索引**——按 FQN 查恒空，按值反查类没有直查通道

**执行者**：`AnnotationIndexKeySemanticsTest`（行为测试，注解索引键＝简单名），落地 2026-12-01
**规则**：用 `JavaAnnotationIndex.getAnnotations(?)` 取「带某注解的元素」时，键必须传**简单名**（`TableName`），传全限定名一条都查不到；索引里也没有属性名/属性值（243 `JavaAnnotationElementType.indexStub` 的键＝`getReferenceShortName(text)`，字节码先 `indexOf('(')` 截断再取短类名）。所以「注解属性值 → 类」的一步 O(log n) 直查在平台层不存在，只能「按注解名取候选（索引）→ 逐候选读注解值过滤（PSI）」；要不要换，先把候选量（带注解的类数）与全项目类数比一比。传 FQN ⇒ 该分支**恒空**，而它通常写在「类解析不到才走」的兜底里，正好是最需要它的场景，错得最隐蔽。

**证据**：2026-11-13 用户令「调研能不能复用 idea 自己构建的索引」；后台代理反编译 `plugins/java/lib/java-impl.jar` 取证，本人复核 `JavaAnnotationElementType.indexStub` 字节码（`indexOf(40)`＝`(`，随后取短类名）与 `JavaAnnotationIndex extends StringStubIndexExtension<PsiAnnotation>`。本轮顺带修掉仓内真缺陷：`XmlSqlCompletionContextResolver.findTableNameEntities` 兜底分支把 FQN 传给了该索引（恒空），改传简单名 + 按注解原文筛同名（不 resolve），守卫 `XmlSqlCompletionContextResolverIndexKeyTest` 钉住「只传简单名」。全 IDE 132 个索引注册里 4 个与注解相关，无一按属性值建键。

**正例**：先看**写入侧**的建键逻辑（`indexStub`）再写查询侧，并在守卫里钉住「键长什么样」；**反例**：照 API 名与参数名猜语义（`getAnnotations(String, …)` 看着像收 FQN），或拿「查询失败返回空」当正常降级——恒空与真无匹配在读数上完全一样。

**Seen 1× (2026-11-13)**

### L66 组件释放只挂 `removeNotify` 不保险——IDE 直接退出时它不必然到达，平台按「内存泄漏」记账

**执行者**：`L66PreviewPanelHostDisposePathTest`（行为测试，宿主销毁路径释放），落地 2026-12-01
**规则**：编辑器、监听器、`Disposer.newDisposable()`（无父件＝挂在 ROOT）这类资源的释放，**不能只挂在 `removeNotify → release` 一条路径上**。宿主 dispose（面板/DialogWrapper 关闭、IDE 退出）是另一条独立路径，两条都要能收口，且收口动作必须幂等（先到者做完、后到者零动作）。判据：日志里出现 `#c.i.o.u.ObjectTree - Memory leak detected: '<名字>' … but wasn't disposed` + `Plugin to blame: <你的插件>`，名字就是你的 disposable 名或平台给你的对象造的子件（编辑器会连带报 `CaretModelImpl` / `EditorView`）。**新写「面板里造编辑器/挂监听」的代码时，就地把释放挂到面板的 `dispose()` 上**；`Disposer.newDisposable(name)` 一律补 `Disposer.register(宿主, it)` 或显式 dispose。

**证据**：2026-11-13 沙盒退出，4 条 SEVERE（`SqlPreviewPanel.autoPopup`、`Disposer$CheckedDisposableImpl`、`com.intellij.openapi.editor.impl.CaretModelImpl`、`…view.EditorView`，同一秒四连）。根因：预览编辑器与 autopopup listener 只由 `disposeCurrentEditorOnly()` 释放，而它挂在 `removeNotify` 上；IDE 退出走的是 DialogWrapper dispose 链。修法 `a02ad51cf`：`SqlPreviewPanel.dispose()` 兜底调 `disposeCurrentEditorOnly()` + 显式 dispose `autoPopupDisposable`。守卫 `testDisposeReleasesPreviewEditorAndAutoPopupListener`（装配编辑器 → dispose → 断言 editor 与 autoPopupDisposable 皆空）；反向删掉兜底两行 → 恰 1 红。同族审计：全仓 `Disposer.newDisposable(` 仅两处，另一处（`ExecDocAutosaveHost`）已 `Disposer.register(this, parent)`。

**正例**：把「谁负责释放」当成两条路径（组件移除 / 宿主销毁）分别写清并各留一条断言；**反例**：拿「手工关窗口后没报泄漏」当验证——`removeNotify` 那条路本来就走得到，漏的正是退出这条。

**Seen 1× (2026-11-13)**

### L67 「TTL 内一律命中」是伪缓存：内容判据被时间判据盖住 ⇒ 改了不生效、且跨场景串味

**执行者**：`L67EntityCacheContentSignatureTest`（行为测试，缓存命中需内容判据），落地 2026-12-01
**规则**：缓存的命中条件里一旦出现 `TTL 内直接命中 **||** 内容未变`，实际语义就是「TTL 内无视内容」——它同时吃掉两件事：①**改了不生效**（用户改了注解/字段/配置，窗口内仍按旧值）；②**同键不同内容串味**（同一个 `qualifiedName`/路径在不同场景下内容不同时，后一个拿到前一个的结果；单测里同一类名换 `@TableName` 即复现）。要「吸收 PSI 重建造成的伪失效」，正确做法是换一个**内容型指纹**（如 `clazz.text.hashCode()`、文件文本哈希、内容长度 + 关键字段文本），而不是把内容判据短路成时间判据。选指纹的标准：PSI 重建后不变（不误 miss）、真改了必变（不误 hit）；代价必须远低于被缓存的那次计算（本例文本哈希微秒级 vs 一次 `EntityResolver.resolve` 毫秒~秒级）。

**证据**：CI `test(4)` 三连红（`XmlSqlCompletionContributorTest` 的 `test04AliasPrefixedColumnCompletion` / `test11CommaMultiAliasBothBindMainEntity` / `test13OnClauseRightSideAliasColumn`）：列表里只剩关键字，别名列整片消失。根因＝`XmlSqlCompletionContextResolver` 的实体缓存写成 `TTL 内直接命中 || stamp 未变`，三个用例用 `@TableName("t")`、默认夹具用 `t_device_info` ⇒ 第二个场景拿到第一个的解析结果 ⇒ 主表名不对 ⇒ `FROM t u` 的别名绑不上候选 ⇒ 无别名列。修法 `6cf7366f2`：判据改 `clazz.text.hashCode()`。反向验证：把命中条件改回「无视内容一律命中」→ 上述三例恰 3 红，还原复绿。这是同一处的第三次订正（stamp → TTL 优先 → 内容指纹），前两次的错误在源码 KDoc 里留痕防退。

**正例**：写完缓存先自问「改了内容会命中吗」，并在同类名/同键换内容的形态上造一个用例；**反例**：拿「同一实体连续两次调用只解析一次」当缓存正确性证据——那条用例在无视内容的缓存下同样绿（本次三红来自**换内容**的场景）。

**Seen 1× (2026-11-13)**

### L68 按注解认 ORM 时要「按 ORM 分源」，且 `PsiAnnotation.qualifiedName` 解析不出时返回**短名**（不是 null）

**执行者**：`AnnotationQualifiedNameShortNameTest`（行为测试，未解析返回短名），落地 2026-12-01
**规则**：①反查/索引的候选源一旦从「扫所有类」换成「按注解索引取候选」，**必须显式列清覆盖哪些 ORM 的注解**（MP `@TableName`、JPA `javax/jakarta @Table(name)`…），并保留一条「注解都没命中 → 全项目推断」的回补链——MBG/iBatis/Kotlin/自定义映射根本没有表名注解，只靠注解索引会把它们整片漏掉，而这种漏**在测试夹具里常常看不见**（索引对 fixture 不给结果，反倒走了推断那半边）。②判「这个注解是不是我要的那个」时，`PsiAnnotation.getQualifiedName()` **在注解类解析不到时不会返回 null，而是把引用文本原样返回**（`@TableName` → `"TableName"`，不带包）；直接拿它和 FQN 比较，会把所有「工程没接该依赖」的场景判成「别家注解」——而「解析不到」正是这段代码要救的场景。判据应取「**带包**的 FQN 才参与比较」，短名一律按未解析处理。

**证据**：2026-11-13 用户提醒「记得兼容不同 orm」。上一轮把反查候选源收窄到 `@TableName` 后，JPA（`@Table(name=…)`）工程会整片漏掉。实施「按 ORM 分源 + 未命中回补」时，自测一下子 **11 个用例同时归零**（Heavy/Integration 两类的反查用例全返回空）；探针打印出 `ref=TableName qn=TableName`（而不是 FQN 或 null）才定位到判定写错。修法 `TableNameAnnotations`（分源表 + `resolvedFqnOrNull` 按是否带包过滤）；随后 `TableNameAnnotationsTest` 7 例 + Heavy 2 例（JPA 命中、回补至多一次）全绿；反向摘掉 JPA 源 → 5 例红。

**正例**：「按注解取候选」这类收窄，配一条「都没命中时退回全量」的回补链，并在注释里写清覆盖清单；**反例**：拿「本工程（MP）用例全绿」证明跨 ORM 没问题——夹具里注解索引本来就可能不工作，绿是推断那半边给的，与注解源对不对无关。

**Seen 1× (2026-11-13)**

### L69 镜像动作模板呈现只能走平台 `copyFrom`，直写 `setEnabled`/`setVisible` 是断言面

**执行者**：`ActionTemplatePresentationGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：在 `AnAction.update()` 里把事件呈现回写进 `templatePresentation`（接管组让工具栏按钮显示数据源名那类需求）时，**不能**直接调 `templatePresentation.setEnabled/setVisible`——243 平台（`app-client.jar` 字节码实证）这两个 setter 开头就 `assertNotTemplatePresentation`：查 `myFlags & 4096`（TEMPLATE 位）后 `warnInProduction` 带全栈，每次 update 两条 WARN，263 有升级为 error 的风险。合规通道是平台自家的 `Presentation.copyFrom(Presentation)`——私有实现直接 `BitUtil.set(myFlags, …)` 写 enabled/visible 位、不经断言，且补发属性变化事件（手写镜像反而没发）；文本/描述/图标/客户端属性一并镜像，`setPerformGroup` 不在复制面、仍单独设。`setText`/`setIcon`/`setPerformGroup` 不带断言，构造期直写无碍。

**证据**：2026-11-14 用户验收沙盒日志（IU-2024.3.7.1，01:49 控制台挂载）每轮 update 两条 `WARN - Presentation - Template presentations must not be used directly`，全 log 累计 40 条，栈落在 `ChooseDataSourceTakeoverGroup.update` 的 265/266 行。修法 `be43c4bf6` 收敛为 `copyFrom`；守卫 `TakeoverUpdateThreadGuardTest` 禁令牌 +2，反向改回旧写法守卫恰红两处、复改回绿（2/2 + 4/4）。

**正例**：需要镜像呈现时优先找平台自家的批量复制 API（`copyFrom`），它自己就是平台维护的合规路径，还带事件通知；**反例**：逐 setter 手抄呈现字段——新增字段漏抄是 bug，抄到带断言的 setter 是告警。

**Seen 1× (2026-11-14)**

### L70 CI 真机腿「Connection refused」先核实例侧再决定重触发，别先动服务器

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l70）
**规则**：夜间全量/分片的真机方言腿红在 `Connection to <host>:<port> refused` 时，**先按六步判据链取证**再处置：①失败形态——「部分词拒连、部分词成功」≠ 实例宕机（宕机应全拒），「全判错/超时」才是实例问题；②同宿主旁证——同宿主其他矩阵实例同轮全绿 ⇒ runner→宿主可达，拒连仅单口；③容器 `RestartCount`/`OOMKilled`/`StartedAt` 是否覆盖故障窗口；④宿主 `ss`/journal/dmesg 无 conntrack 满；⑤数据库水位（`pg_stat_activity` vs `max_connections`，词级并行 4 worker 顶不满 200）；⑥次日/本机探针已通 ⇒ 瞬态。判定为瞬态后走 `POST /actions/runs/<id>/rerun-failed-jobs` **直接重触发**（预期 201，方言腿单独重跑约 8 分钟），不要先重启容器、不要改数据库参数；确实不健康才按 db-env-provisioning §4.5 四层排查后处置。

**证据**：2026-11-14 夜间 run `43526253002` dialect 腿红——`panwei_a 保留字扫描 27/108 词 refused`（其余 3 实例全过）。子代理服务器体检：容器自 11-12 起未重启（RestartCount=0、无 crash 日志）、conntrack 117/262144、水位 9/200、本机探针已通 ⇒ 中间链路对单口高并发突发的瞬时 RST。`rerun-failed-jobs` 重触发，attempt=2 **success，通过 4/0/0/0**（panwei_a 109 词全过），全程 9 分钟，零代码改动。拓扑修正：103.36.220.245 = 北京-16G（非香港机），panwei_a = 容器 `panweidb-ora`（26101→17700）。

**正例**：先取证后重触发——实例没动、CI 9 分钟转绿；**反例**：一红就上服务器重启容器/调 `max_connections`（本轮水位 9/200，动了也白动），或者反过来「服务器故障红属正常」直接无视——两种都是不取证。

**Seen 1× (2026-11-14)**

### L71 CI 首次引入 Python 脚本先重配 stdout 为 UTF-8，别把编码红误诊成缺解释器

**执行者**：dev-support/check-lesson-py-stdout.py
**规则**：往 `.github/workflows/` 里加 `python xxx.py` 步骤时，脚本入口必须显式 `sys.stdout.reconfigure(encoding='utf-8', errors='replace')`（stderr 同），因为 Windows runner 的 Python stdout 默认 **cp1252**，任何中文 `print` 都会抛 `UnicodeEncodeError: 'charmap' codec can't encode characters`；本机 Git Bash 控制台常见 GBK，同样受益。读文件本来就要显式 `encoding='utf-8'`（`mpv-release.gradle.kts:18-20` 的 GBK 教训同源）。判断失败原因要看日志里的解释器路径与栈：`C:\hostedtoolcache\windows\Python\3.12.10` 已存在就说明**不缺 Python**，别去加 `actions/setup-python`（加了也不解决编码，还多一个 job 步）。改完用 `PYTHONIOENCODING=cp1252 python -I <脚本>` 与 pwsh 双模拟复跑，再派一轮真 CI 取证。

**证据**：2026-11-15 `mode=gate` run `43667161444` 的 build job 红在新增的「changeNotes 源码级判据」步——`check-change-notes.py` 打印 `[OK ] C1 评分引导句…` 时 cp1252 编码失败，连 `--self-test` 与后续产物自检一起被跳过；同轮 runner 自带 Python 3.12.10。修法＝两个脚本（`check-change-notes.py` / `inspect-plugin-zip.py`，后者也有中文 `[OK]/结果:` 行）入口各加重配（`83375e4b1`）；`PYTHONIOENCODING=cp1252` 与 pwsh 模拟全 PASS，复验 `mode=gate` run **`43668500925` conclusion=success（13 成功 / publish 按 gate 设计 skipped）**，日志里两步分别打印 `结果: PASS` 与 `反向读数: 9/9 条判据变红`、产物自检步正常执行。诊断中一度误判「缺 python 解释器」而加了 setup-python 步，读日志后撤销——**先取证再动手**的又一例。

**正例**：读栈定位到 `encodings/cp1252.py` → 只改输出编码、不动判据逻辑；**反例**：见红就加 setup-python 或把脚本输出改成全 ASCII（判据标签可读性下降，且掩盖真实原因）。

**Seen 1× (2026-11-15)**

### L72 CI 提速先量「全局地板」再动刀：单腿变快≠整轮变快，放大共享缓存会连坐所有腿

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l72）
**规则**：动 CI 编排前，先用 `gh run view <id> --json jobs` 拉逐 job / 逐 step 的 `startedAt`/`completedAt`，找出**整轮关键路径**与**真地板**；只优化关键路径上的腿才可能省墙钟。任何改动都用同 workflow、只差一个变量的 `mode=gate` 轮做 A/B（不发布），并对比「整轮 conclusion 时刻」而非单腿耗时。两条已证伪的路线不要再试：①把最长测试腿切片并行——固定成本（缓存恢复/编译/demo）占大头，切片只省测试执行那一小段；②把 IDE 解包预置进共享 `gradle-transforms` 缓存——条目变大会让**所有** `cache-read-only` 腿的恢复一起变慢，省下的单腿 provisioning 被分摊开销吃光还倒赔。共享缓存逼近 10GB 上限时还会触发淘汰抖动。③连续多轮预热/淘汰会让共享缓存进入不健康态：此时「确认 IDE 已解包」步的 `$found` 遍历与 `verifyGate` 的 `ideDir()` 口径不一致，可能误判已解包而跳过 provisioning，随后 `verifyGate` 硬校验报「IDE 发行目录未在 transforms 找到」成片红——A/B 前先确认缓存状态干净，别在脏缓存上继续测。

**证据**：2026-11-15 两轮真 CI A/B，基线 run `43668500925` 13.1 min（逐 step：`test(fast)` 11.27 是真地板；`verify(263)` 6.78 里 provisioning 占 3.82、验证本体仅 1.07；build 6.20 中缓存恢复 2.23）。① `test(fast)` 拆 `fast1/fast2`（`-PfastBucketSliceCount=2`）：run `43671286693` success，单腿降到 9.40/10.50，但 `test(1)` 11.52 接棒成新地板，整轮 12.9 min ≈ 无收益（`37dc0e617` → 已 revert）。② 一次性 263 缓存预热（独立 workflow 用可写 setup-gradle 跑 `:verifyPlugin -PverifyIdes=263 -x buildPlugin`）：run `43672377221` success，新 `gradle-transforms` 条目 6216.8MB（原 4662MB）；复验 run `43673292675` success 且 **verify(263) provisioning 3.82→0.02 min 确实命中**，但「配置 Gradle 缓存」1.52→3.07、`test(fast)` 11.27→**14.90**，整轮约 15.3 min，净负收益约 2.2 min（`07781a5d6`/`0ca427250` 已撤销，缓存由 build job 常规保存自动回落到 8.25→2.04GB）。两条改动均已 revert，`build-plugin.yml` 与基线逐字一致。第三次尝试「把 verify(263) 的 provisioning `:verifyPlugin` 与 `:verifyGate` 合进同一次 gradle 调用」在 run `43675893389` 上 failure：`verify(253)` / `verify(263)` 的 `:verifyGate` 报「IDE 发行目录未在 transforms 找到」——根因是反复预热/淘汰把共享缓存搞乱后，「确认 IDE 已解包」步的 `$found` 遍历与 `verifyGate` 的 `ideDir()` 口径不一致，误判已解包而跳过 provisioning；与合并改动本身无关（该轮 `$found=true`，走的是原分支）。已 revert，主 workflow 再次与基线逐字一致。

**正例**：先量逐 step 耗时定位真地板，再用 `mode=gate` 同变量 A/B，负收益立即 revert；**反例**：只看「某条腿慢 3.82 min」就动手，或把「单腿变快」当成「整轮变快」写进结论。CI 编排历经 run#5 35.0 → run#19 13.4 min 的多轮优化，当前已接近地板，改动前先假设收益为 0 并用 A/B 证伪。

**Seen 1× (2026-11-15)**

### L73 「文本扫描 + PSI 预解析」的旁路必须随内容来源扩域，否则只在片段里失效

**执行者**：`TextScanDomainParityGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：新增一类**文本来源**（跨文件 include 片段、注入片段、模板展开）时，所有「扫原文 + 查 PSI/索引」的预解析旁路都要在同一批扩域；判据是**渲染域 == 扫描域**，不是「编译过、渲染跑通」。这类漏项的现场读数是**差分形态**：同一条语句里本地写法生效、来自片段的一模一样的写法不生效——见到这种差分先查「这条内容由哪段文本承载、那段文本进没进扫描」，不要先怀疑常量类型/模块可见性/PSI 解析能力。

**证据**：T-BindStaticRefCrossNs（2026-11-16，用户 `cyzc-platform` / IDEA 2026.3）：`T-IC-02` 加跨命名空间 include 后，`XmlPreviewService.preview` 的静态常量扫描仍只传 `fileText`；片段内 `<bind value="@com.cyzc...DicConstants@DIC_VALUE_STATION_CATEGORY_BIKE"/>` 因此漏出注入表 → `Ognl` 按 `类@字段` 键取到 null 且不报错 → `VarDeclSqlNode` 出「求值为空」红条；同语句本地 `@…DIC_VALUE_BIKE_ORDER_END` 正常回填 `3`，正是差分。修法（`ad1deacb0`）＝多文本入口（当前文件 + `crossNamespace.fragments.values`），顺带把 `findFieldByName(…, checkBases = true)` 对齐运行时反射 `Class.getField`（含继承）。读数：改前 3 红；改后定向 74/0/0/0；反向验证摘掉片段文本恰 2 红、退回 `checkBases=false` 恰 1 红。同轮横向核过 ew 占位（`rawText` 取的是展开后的 `element.textContent`，已覆盖）与参数类型（按方法签名，不涉文本）。

**正例**：先按「渲染域」列内容来源清单，再逐个核对扫描域；**反例**：只修报障的那一处，或把「渲染能跑通」当成「预解析覆盖完整」。

**Seen 1× (2026-11-16)**

### L74 机制替换要覆盖「同形态的平行实现」，只修被点名的那条链等于没修

**执行者**：`MechanismReplacementParallelSweepGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：做**机制替换类**改动（全项目扫描→自定义索引、同步→异步、吞异常→上抛）时，落笔前先把
「同形态的弟弟们」列全：同一入口语义、同一老实现样式（同样的 `FileTypeIndex` 全扫、同样的单槽 TTL、
同样的 `runCatching{}.getOrDefault(emptyList())`）的平行类/函数。验收判据不是「报障文件好了」，
而是「这份同类形态清单里不存在第二个老实现」，清单要写进计划文件（本项目在计划 §四 P4 横向审计表）。
理由：机制替换通常只被一处故障触发，而报障往往下一次落在**没被点到**的那条平行链上，时间差几天，
容易被当成新 bug 重新归因、从头再查一遍。

**证据**：T-GutterFirstOpenDelay F1'''（`7dc6c1c73`，2026-11-15）把 MyBatis 侧的 `MapperXmlLocator`
换成自定义索引 `MapperNamespaceIndex`，而未动 iBatis 侧**同形态**的 `IbatisXmlStatementTargets`
（仍是 `FileTypeIndex` 全项目 XML + 逐个 PSI 解析筛 sqlMap 文件 + 5s TTL 单槽 + `runCatching` 吞取消）。
次日（2026-11-16）用户在 `UserDaoImpl.java` 报「预览/跳转图标加载很慢，且出现过一次后无故不显示」：
日志实测 demo 根工程 **2493 个 XML / 16.58 MB** 逐个解析才筛出 303 个 `<sqlMap>`，同进程三工程
互相踢单槽；`09:03:19` / `09:06:02` 两次预览 `[M36] showSql len=0`（= `statementNotFound`）与
`09:04:22`/`09:05:05`/`09:07:38` 的 `len=86/86/85` 好/坏交替，正是「取消被吞成空清单 + 慢趟结果固化」的指纹。
修法（`b5ccf14c7` 索引 + `bcad37b84` 瘦身/兜底）＝同形态迁移，横向审计表另列 `MybatisXmlTargets`
（同病，挂 reference 热路径）、`XmlCrossNsFragmentResolver`、`HbmXmlEntityResolver` 三面待办。

**正例**：替换前 grep「老机制的指纹」（本次是 `FileTypeIndex.getFiles(XmlFileType` + `fileListTtlMs` +
`getOrDefault(emptyList())`）得到全集，再逐个判定进不进热路径；**反例**：只改报障类，或改完只跑
报障文件的用例（本次若止步于此，iBatis 侧要再等下一次用户报障）。

**Seen 1× (2026-11-16)**

### L75 构建/沙盒「静默结束」先读 hs_err 与 commit，别先怀疑代码或增量缓存

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l75）
**规则**：Gradle 构建或 runIde 出现「跑到某个 task 就结束、既无 `e:` 编译错误也无 `BUILD FAILED`
段」这种**静默死亡**时，按进程级死因排查，顺序固定：① 在**工程根与启动目录**找当天的
`hs_err_pid*.log`（JVM 崩溃必然落盘）；② 看首屏关键字——`There is insufficient memory` /
`Native memory allocation (malloc) failed … Chunk::new` / `mmap failed … G1 virtual space` 一律是
**提交量（commit）耗尽**，与源码无关；③ 采 commit 而不是 CPU（本机定例：`Get-Counter
'\Memory\Committed Bytes'` 对比 `TotalVirtualMemorySize`）；④ 列本机 java 进程的**启动日期**，
杀「今天之前启动且命令行含 `-Djps.java.compiling.tool=Javac`」的孤儿编译 worker（历史 runIde
沙盒强关后的残留，单个 `-Xmx700m` 但会涨），杀前逐个打印 PID+启动时间；
⑤ 先 `./gradlew --stop` 回收空闲 daemon；⑥ 复测 commit，再用 `./gradlew compileKotlin` 反证
「源码本来就能编译」。

**证据**：2026-11-16 用户启动沙盒失败，控制台停在 `> Task :compileKotlin` 后报「已失败 53 秒」，
无任何编译错误行。根目录两份 `hs_err` 定死因：`hs_err_pid8456.log`（10:18）＝
`Native memory allocation (mmap) failed to map 1023410176 bytes. Error detail: G1 virtual space`；
`hs_err_pid17376.log`（10:23，正是该次 runIde 的 daemon）＝`malloc failed to allocate 1144816 bytes.
Error detail: Chunk::new`（JIT arena）。清理前实测 **Commit 67.1GB / 上限 76.4GB（88%）**、空闲物理
内存 8.5GB；本机共 11 个孤儿 JPS 编译进程（启动于 11-10 / 11-13 / 11-14 / 11-15，路径指
`transforms/…/ideaIU-2024.3.7.1-win`）。`./gradlew --stop` + 按启动日期筛杀孤儿后：
**Commit 45.3GB / 74.9GB、空闲 10.8GB**（空出 21.8GB）；随即 `./gradlew compileKotlin`
**BUILD SUCCESSFUL**（2m21s，配置缓存正常存储），证明与本次代码改动无关。同族但不同的两笔已有账：
L22/L23 记的是 prepareSandbox 的 **mmap 文件锁**（沙盒在跑），本条记的是**内存提交量**。

**正例**：先 `hs_err` → commit → 进程清单，三步定性再动手；**反例**：把「停在 compileKotlin」当成
Kotlin 增量编译坏了去 clean/重建，或在 88% commit 的状态下继续叠 verifyPlugin（一次 3 个 IDE
verifier JVM）＋全量测试（多个 1GB 堆测试 JVM）＋runIde（2GB 级），必然再崩。用户要起沙盒前，
本机不应同时跑全量/构建校验。

**Seen 1× (2026-11-16)**

### L76 抗抖动缓存的**收回条件**必须落在「查询成功且确认不存在」，不能靠「返回空」判

**执行者**：`L76PositiveCacheEvictionTest`（行为测试，收回条件必须显式），落地 2026-12-01
**规则**：为了不让界面因瞬时失败而闪没，加「解析成功过就记住」的正缓存是正解；但这类缓存必须同时
定义收回条件，且收回判据只有一个合法来源——**查询已经成功执行、且确认目标不存在**。三条推论：
① 「返回值是否为空」不能当判据：它既可能是「确定没有」也可能是「这次没算完」，两者混用必然在
「抗抖动」与「永不过期」之间二选一；
② 内部实现要把这个区分**显式化**（三态 `Found / Absent / Unknown`），而不是靠调用方猜；
③ 取消（`ProcessCanceledException`）永远算「没算完」，不得当作「不存在」。

**证据**：T-IbatisGutterPerf 同一功能一个下午内两轮用户报障（2026-11-16）：第一轮报「图标一开始显示过
后面无故不显示」→ 加会话级正缓存 `resolvedIbatisKeys`（只进不出）；第二轮（沙盒复验）用户把
`User.xml` 的 `namespace="User"` 改掉，**图标不消失**——缓存给已不存在的目标续命。修法
`8eca5211f`＝`lookupStatementAnchors` 三态（`Found` 入缓存 / `Unknown` 保留不摘 / `Absent` `remove`
并摘图标），`IndexNotReadyException` 归 `Unknown`、PCE 仍上抛；守卫同时钉「`Absent` 分支必须
`remove(`」。读数：定向 9 类 95/0/0/0；反向摘掉 `remove` 一行恰 2 红（矩阵 1 + 守卫 1）→ 恢复 0 红。
同形态技术在 MyBatis 侧 `resolvedStatementKeys` 同样存在（已在 2026.11.16 发行），本轮按用户令
「接着修」同批收口（`c0bc9b043`，T-MapperGutterEvict）：`MybatisXmlTargets.lookupInterfaceMethod` /
`MapperXmlLocator.locateOrUnknown` 各出三态，两个 provider 改五段式（dumb 门前移 / Found 入缓存 /
Unknown 保留 / Absent `remove` 并摘图标），`catch IndexNotReadyException` 收敛在 resolver 内、provider
方法体零 catch；守卫新增「`Absent` 分支必须 `remove(`」强制项，反向摘掉 remove 一行恰 2 红。定向 93/0/0/0。

**正例**：加缓存时同时写两段判据——「命中后什么时候**不**信它」与「什么时候**收回**它」，并各配一条
反向用例；**反例**：用「空/非空」一个布尔承载两种语义（本轮两次都栽在这上面）。

**Seen 2× (2026-11-16)**

### L77 共用工作树里别家车道的在途文档别用 `git stash push` 挪开——pop 冲突窗口里对方会把冲突标记提交进去

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l77）
**规则**：多车道共用一个工作树时，给「别家正在改的共享文档」腾位，禁用 `git stash push -- <文件>`。stash 只把内容挪进你的 stash、文件在工作树里回到 HEAD 版本，而对方下一次 `git add`/commit 会把你 pop 出来的冲突块（`<<<<<<<` / `=======` / `>>>>>>>`）当成正常内容提交——冲突标记直接进主干。正路三条：等对方提交完再动同一文件；只用 `git apply --cached` 暂存自己那一段；或把自己的改动做成排在对方之后的独立小提交。附加坑：`git checkout --ours/--theirs` 在 stash pop 冲突上**并不解决问题**（当时 `git ls-files -u` 无条目，命令静默无效），别把它当兜底。

**证据**：2026-11-16 本仓 master，用 `git stash push -- CHANGELOG.md` 给别家的 iBatis 落账行腾位，pop 时形成冲突块；同一分钟对方提交 `39203c4b5` 把带 `<<<<<<< Updated upstream` / `=======` / `>>>>>>> Stashed changes` 的 CHANGELOG 一并提交（`git log -S'<<<<<<< Updated upstream' -- CHANGELOG.md` 定位）。修复 `ba2b7ea41`：`git checkout 887882a42 -- CHANGELOG.md` 取回干净版，手工补回对方那格的哈希 `8eca5211f`，再全仓扫 `\n<<<<<<< ` 确认 0 命中。

**正例**：对方提交完再动同一文件；**反例**：stash 挪开别家在途文档、或冲突后只 `checkout` 一侧就宣布解决。

**Seen 1× (2026-11-16)**

### L78 调度器/延迟派发体读 PSI 必须自带读动作，且**测试缝同步执行**会让这类缺陷永远不被单测发现

**执行者**：`DelayedDispatchPsiReadGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：任何交给 `AppScheduledExecutorService` / 池线程的**延迟派发体**，只要摸 PSI（`isValid`、
`containingFile`、`getAttributeValue`、`text`…），就必须在体内自带 `runReadAction`——**不能依赖调用方
上下文**：同一段逻辑从「EDT/读动作里的立即踢」搬到「池线程上的到点踢」时，读权限会静默丢失。
更要命的是这类缺陷**进不了单测**：把延迟派发改成同步执行的测试缝（`syncDispatchForTest` /
unit-test 模式）会让延迟体跑在**已持读动作的测试线程**里，断言永远不触发——所以验收只能靠
**源码扫描守卫**（钉「延迟体里有 runReadAction，且复检与干活都在它之后」），并按惯例配老形态自证。

**证据**：2026-11-16 沙盒 `idea.log` 12:35:42 一次连出 3 条
`SEVERE - #c.i.u.c.ThreadingAssertions - Read access is allowed from inside read-action only`，
三帧同源 `GutterWarmScheduler.scheduleWarmIfDue$lambda$0`：`:126` 的 `tag.isValid`（到点复检）、
`:130` 经 `kickFileWarmers` 进 `warmCompletionContextOnce` 与 `PreviewAssemblyWarm.warmOnce` 的
`tag.containingFile`。F2（`7ad1d1a5d`，2026-11-14）把三条预热链从「首渲染直踢」改为「延迟派发」时丢了
读动作；该缺陷带病过了 11-14 的验收与 11-16 的发行，直到用户沙盒跑够长才现形。修法（`e4b3fdd27`）＝
「到点复检 + 踢出」整体包一次 `runReadAction`（三链内部重活各自开 `NonBlocking`）；守卫＝
`GutterWarmSchedulerTest.延迟派发体必须包读动作`（含老形态自证）。**同族第二例**：同一份日志 11-13
另有 41 条同类报错，来自 `XmlSqlCompletionContextResolver.warmCandidates`（面板线在工作线程上调用，
已于 §二十四 补 `nonBlocking + inSmartMode`）——同一个「异步链没读动作」在两个链路上各栽一次。

**正例**：延迟体整体包一次读动作，重活交给链内的 `nonBlocking`；守卫扫「复检/干活是否都在读动作之后」。
**反例**：靠「调用方通常在 EDT」的隐含前提；只给点击/验收路径补；或以为「单测全绿＝这条链没问题」
（本缺陷单测 7 例全绿）。

**Seen 1× (2026-11-16)**

### L79 「容错的尾缀匹配」在多命名空间语料里必然误命中——身份判定要锚定声明的命名空间

**执行者**：`IdentityNamespaceAnchorGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：凡按「名字」找目标（语句 id、资源名、配置键），**先确定这个名字的身份域**（命名空间/
模块/包），判定只在该域内做精确比较；**不要**为「兼容多种写法」放宽成「任意前缀 + 同名尾段」
（`value.endsWith(".$name")`）——在只有一个命名空间的样例工程里它看似无害，在多命名空间语料里
它把「同名的另一条语句」认成同一条。放宽匹配必须能说出**引擎侧的等价语义**（如 iBatis 的
`namespace + "." + id`），说不出就不该放宽。

**证据**：T-IbatisXmlArrowNamespace（2026-11-16 用户沙盒第三轮报障）：`sqlmap/User.xml:62` 的
`<select id="selectById">` 点箭头跳到 `cust-big-demo` 的
`com/demo/cust/order/dao/impl/OdLogistics60233DaoImpl.java:37`。`IbatisJavaCallSites.matches` 自券 B
（`d04033aad`）起有第三条子句 `value.endsWith(".$statementId") && value.length > statementId.length + 1`；
词索引按词（`selectById`）取候选，而 demo 的 `cust-order` 里遍地 `Od*.selectById`，`limit=1` 直接
返回第一个命中 ⇒ 跨命名空间误跳。修法（`2eecbdcba`）＝只认「裸 `id`」与「`本文件 namespace.` + `id`」
两种精确形态；同一函数的三处消费方（箭头点击、Ctrl+Click、箭头存在性门槛）一并修正。
读数：定向 14 类 160/0/0/0；反向把尾缀子句加回恰 1 红。**同族提醒**：这一刀同时暴露
「样例语料只有一个命名空间 → 宽松匹配永远测不出问题」，故新用例特意造了**两个命名空间 + 同名 id**
的夹具（只靠 demo 语料仍会漏）。

**正例**：判定入口先问「这个名字属于哪个域」，域内精确比较；跨域同名视为不同目标。
**反例**：为了「兼容历史上见过的几种写法」加尾缀/正则通配，且没有引擎语义背书。

**Seen 1× (2026-11-16)**

### L80 反向验证的夹具要先算清「修复点之前还有几道闸门」

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l80）
**规则**：给某个判据做反向验证（撤掉修复看是否变红）时，夹具的**每一个参数**都要过一遍它沿途的
其它闸门——缺陷所在那道门之前若还有更早的短路（家族排除、名字启发、类型推断、开关），夹具参数
恰好命中那个短路，撤掉修复也不会红，读数看着「红得不够」或干脆全绿。判定办法：加临时探针打印
被测链的实际产出，先证明夹具真的走到了目标那一层，再谈反向。

**证据**：T-IbatisAtShapeGate（2026-11-17，`164e6a884`）：给 iBatis 语句 id 形状门（正则不含 `@`）
做反向验证，gutter 级用例第一次**没红**——夹具接收者叫 `baseDao`，命中
`PreviewReceiverResolver.DAO_NAME_SUFFIXES` 里的 `BaseDao`，JDBC 通道在形状门**之前**就按家族排除
让位（探针实测 `jdbcMarkers=[]`，即使撤掉 `@` 放行也不产图标）。把接收者改成 `client` 后同一轮反向
3 红（形状门单测 / gutter 级 `实际 [queryForObject]` / action 级认领为 null），恢复后 36 用例全绿。
同族旧账见 [[pitfall-reverse-probe-fixture-layer-mismatch]]（夹具放错缓冲层）——本条是它的「放错闸门」
变体：不是数据形态不对，而是**夹具先被另一道合法闸门截走**。

**正例**：反向前先加探针读被测链的实际产出，确认夹具抵达目标层；夹具命名/类型避开沿途启发式。
**反例**：看到「撤掉修复也没红」就去加固断言，而不去查夹具是不是被更早的门拦掉。

**Seen 1× (2026-11-17)**

### L81 `Registry.is` 的 `is` 是 Kotlin 关键字——读 Registry 必须反引号

**执行者**：`RegistryIsBacktickGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：Kotlin 里调平台 `Registry.is(key, default)` 一律写 `` Registry.`is`(...) ``。漏反引号的报错
不像样地指向调用行，而是 `Cannot infer type for type parameter 'R'` / `Syntax error: Call has no
callee` 三条叠在同一表达式上，看着像类型推断问题。

**证据**：T-Nplus1Aggregate（2026-11-19，`cc8b2d960`）：子代理写的 `NplusOneAggregate.kt` 漏反引号，
`compileKotlin` 直接失败（37s 白跑）。同仓既有 Registry 读取全带反引号（`NplusOneSuspect.kt`、
`StandaloneSqlSourceResolver`）——照抄邻居即可避免。

**正例**：新增 Registry 读取时从相邻同类文件复制写法；编译失败先怀疑 `is`/`in`/`object` 这类软关键字调用。
**反例**：把 `Cannot infer type for type parameter 'R'` 当类型标注问题去补泛型。

**Seen 1× (2026-11-19)**

### L82 JList 渲染类测试的三个陷阱：wrapper 包裹 / model 实例 / 引用相等

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l82）
**规则**：给「按渲染几何命中」的交互写平台测试时，三条任一不满足就会得到看似「逻辑错」其实是
「夹具错」的红：
1. **`list.cellRenderer` 不是你的渲染器**——平台用 `ExpandedItemListCellRendererWrapper` 包裹真实
   renderer，`as RailCellRendererBase` 抛 CCE。生产路径直接用面板字段（`entryCellRenderer`），测试
   必须走面板暴露的缝。
2. **渲染要用 model 里的实例，不是喂进去的原始对象**——buffer 入队会分发 `#N` 序号，原始对象的
   header 少一段内容，宽度差几个像素，算出的徽章 x 就偏移。
3. **条目匹配不能用引用相等**——刷新拍重建模型后是新实例，`===` 恒找不到，要用业务键
   （restoredSql + timestamp）比。

**证据**：T-Nplus1Aggregate（2026-11-19，`cc8b2d960`）：5 条面板用例连红三轮——第一轮 CCE（wrapper），
第二轮「被点条目应在列表中」（`===`），第三轮「点击徽章应进入过滤态」（用原始 entry 渲染，2px 偏移
让 `getFragmentTagAt` 落在片段外）。三处修完后 6/6 绿。

**正例**：几何类测试先打印「实际渲染出的片段 tag 分布 + 命中点 x」，证明夹具与生产同源。
**反例**：看到点击不命中就去改生产判定逻辑。

**Seen 1× (2026-11-19)**

### L83 平台列表/面板测试断言前必须泵 EDT——重建链是分批 `invokeLater` 追加的

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l83）
**规则**：`SqlLogPanel` 一类面板的刷新拍会把条目分批 `invokeLater { appendRebuildChunk() }` 追加
（防长冻结的既有设计）。测试里调一次同步刷新方法**不等于**模型已填充：`list.model.size` 仍可能是
0 或部分值。断言前要 `UIUtil.dispatchAllInvocationEvents()` 轮询到期望状态（带超时，超时消息里打出
实际 size）；过滤态进出（页签增删 → 重建）同样要走一遍。

**证据**：T-Nplus1Aggregate（2026-11-19，`cc8b2d960`）：5 条面板用例全红在「用可见条数做断言」，
加 `pumpEdtUntil { model.size >= N }` 后通过。同仓 `SqlStandalonePreviewPanelDialogTest.awaitDialog`
早就在用同款轮询，是对的既有先例。

**正例**：任何「面板 → 模型 → 断言」链路，断言前泵 EDT 并轮询目标状态。
**反例**：刷新方法返回后立刻断言条数；或为了过测试把断言放宽成 `>= 0`。

**Seen 1× (2026-11-19)**

### L84 测试断言 UI 文案要用 bundle 同源构造期望，别硬编码某一种语言

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l84）
**规则**：断言「摘要行含某某文案」时，期望值必须由 `MpSqlVisualizerBundle.message(key, args…)` 现算，
或退到语言无关的结构判据（参数个数、结尾省略号、「参数前那段」前缀）。测试 JVM 的 locale 未必与
开发机 IDE 一致，硬编码英文在中文环境必红、反之亦然——这类红与被测逻辑无关。

**证据**：T-Nplus1Aggregate（2026-11-19，`cc8b2d960`）：`NplusOneAggregateSummaryTest` 两条用例把
`"thread http-nio"` / `"spread across 4 threads"` 写死，运行环境取到中文 bundle 后全红；改成 bundle
同源期望 + 跨线程段「参数前导前缀」判据后 8/8 绿。

**正例**：文案类断言一律 bundle 同源；需要「不出现某段」的负例复用同一份前缀常量。
**反例**：看到中文失败就把断言区改成中文——下个英文环境再红一次。

**Seen 1× (2026-11-19)**

### L85 改共享 UI 容器的组件构成，定向清单必须带上该容器的既有守卫类

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l85）
**规则**：往 `focusTabBar`/工具栏/列表宿主这类**共享容器**里加常驻组件前，先 grep 该容器名的既有
测试类——它们常以「组件数 = 前缀 + N 项 + 尾项」或子件顺序做断言，加一个组件就恒红。本地只跑
自己新写的测试类永远发现不了：跑一遍 `--tests "<该容器>Test"` 只要几十秒，比等 CI 分片红一遍
（6 分钟 ×2 片）便宜得多。

**证据**：T-Nplus1Aggregate（2026-11-19）：D235 把摘要 label + 返回按钮 `focusTabBar.add(...)`，
本地 14/14 绿、反向也绿；推 master 后 CI run **44447731812** 分片 1（`SqlLogPanelRequestFocusTest`
expected 10 was 12）与分片 2（`SqlLogPanelFocusTabTest` expected 4 was 6）各 1 红。修法不是改期望，
而是把摘要挪到独立一行（`nplusOneSummaryBar`），页签栏恢复原构成——`846c66f3f` 后 4+3+6+8 全绿。

**正例**：动共享容器前 grep 容器名找既有断言；改完先跑那几个类再跑自己的。
**反例**：看到守卫红就把期望值改大——那等于把「页签栏只装页签」的语义契约拆掉。

**Seen 1× (2026-11-19)**

### L86 `testFast --tests` 对平台型测试类会静默不跑——定向读数必须用 `test`

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l86）
**规则**：`testFast` 的划桶规则是「测试源码零 `com.intellij` 引用」才进快桶
（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts:411`），而 `--tests` 过滤与该桶规则取**交集**——
拿 `./gradlew testFast --tests "<平台型 FQCN>"` 跑定向，类被桶规则先排除，Gradle 不报错、不改退出码，
只静默剩下几条纯逻辑用例。凡 `extends BasePlatformTestCase` 或 import `com.intellij.testFramework`
的用例，定向一律用 `./gradlew test --tests "<FQCN>"`。

**证据**：T-UserFreezeTriage（2026-11-19）：首次定向 `testFast --tests` 同时点名三个类，日志只有
「3 tests completed」——那 3 例全是守卫类，`EdtDispatchTest`（4 例）与 `DynamicUnloadWriteSafeTest`
（6 例）一条没跑，`build/test-results/testFast/` 下也只有守卫的 XML。换 `./gradlew test --tests` 后
同一批拿到 4/0 + 6/0 + 3/0。

**正例**：跑定向前先看该类有没有 `com.intellij` 引用；跑完数 `TEST-*.xml` 的 `tests=` 对不对得上预期例数。
**反例**：看到 `BUILD SUCCESSFUL` + 少量用例就收工——静默跳过不改变退出码。

**Seen 1× (2026-11-19)**

### L87 新写「catch(Throwable) + 守卫类」会同时踩三条元守卫——定向清单必须带 convention 全包

**执行者**：GuardSelfTestCoverageMetaGuardTest
**规则**：往 `src/main` 新增这些形态时，改完先跑一次
`./gradlew testFast --tests "cn.song.mybatisplus.visualizer.convention.*"`（秒级）再跑自建类：

1. 任何 `catch (…: Throwable)` → 块内要么 `FatalErrors.isFatal(t)` 原样上抛，要么在
   `BannedApiScanRuleTest.throwableCatchExemptions` 登记理由；
2. 新增 `*Offenders`/`*Sites` 形状的守卫类 → 同时登记 `GuardSelfTestCoverageMetaGuardTest.GUARD_CLASSES`
   （`decisionFns` + 自证语料说明），否则「未登记守卫类」与「未逐条登记的判定函数」两例同红；
3. 往 `update` 包塞 `ModalityState.any()` → `// write-safe: <理由>` 必须紧贴那行上方
   （豁免只认**调用行向上连续的注释块**，标注写在函数头上、`any()` 在实参行里等于没写）。

**证据**：T-UserFreezeTriage（2026-11-19）本地定向 13/0/0/0 全绿，推 master 后 CI run **44480349798**
两片 `fast` 各红 2 例，正是上面三条（`BannedApiScanRuleTest` 2 例 + `GuardSelfTestCoverageMetaGuardTest`
2 例），`test` 五片全绿——功能没坏，全是形态口径。修法 `7a8f8f26b` 后 run **44483331061** 8/8 绿。

**正例**：新类落地前先把 convention 全包跑一遍（43 类、秒级）；把「新增文件类型」和「会触发哪条元守卫」
当成清单项写进实施步骤。
**反例**：只跑自己新写的三个测试类就推 master——本地全绿与 CI 全红可以同时成立。

**Seen 1× (2026-11-19)**

### L88 运行期手写字节码给平台反射用：复制 metadata 就要把它的**全部成员**补齐，注解元素严格按声明类型编码

**执行者**：`McpToolsetShellFactoryTest` + `TinyClassFileWriterD239Test`（行为测试，metadata 全成员占位与注解元素类型），落地 2026-12-01
**规则**：凡是给平台反射扫描（kotlin-reflect / 注解读取）手写 class 文件，三件事必须同时成立：

1. **复制 `kotlin.Metadata` 时，metadata 描述到的每一个成员都要在类里按签名存在**。业务类的
   metadata 会带上它的私有/内部辅助函数；壳类只声明工具方法时，kotlin-reflect 展开函数表抛
   `KotlinReflectionInternalError: Could not compute caller for function: private final suspend fun …`
   → 该 toolset 一个工具都出不来。做法：给其余方法生成同签名占位（方法体
   `throw UnsupportedOperationException` 即可，平台不会调用它们），并跳过与基类同签名的
   （否则 `IncompatibleClassChangeError: overrides final method`）。
2. **枚举 `element_value` 的 `type_name` 必须与注解元素声明类型逐字相等**。
   `javaClass.enclosingClass ?: superclass` 对无类体常量会退化成 `java.lang.Enum`，JDK
   `AnnotationParser.parseEnumValue` 直接抛 `AnnotationTypeMismatchException … (Found data of type
   java.lang.Enum.TRUE)`。用 `if (javaClass.isEnum) javaClass else superclass`。
3. **Kotlin 的 `IntArray` 等不是 `Array<*>`**。`when (v) { is Array<*> -> … }` 匹配不到原始数组，
   掉进 `else → toString()` 写出 `"[I@2b40ff9c"`，读回时同样抛类型不匹配（`Metadata.mv()` 必踩）。

**证据**：D239 四层缺陷叠加（2026-11-19 真机 17:30→18:17 逐层读数），修复 `756011136`；
单测 `TinyClassFileWriterD239Test` 5/0（枚举+原始数组读回探针）、`McpToolsetShellFactoryTest` 11/0
（「工具方法保留 suspend 语义」「壳类覆盖业务类全部方法签名」两条守卫）。
**正例**：真机诊断先打印「平台自己的 asTools 对每个壳类展开出哪个工具」，一轮就能定位到具体类与具体异常。
**反例**：只看 `declaredMethods.size` 与 `getAnnotation(Metadata) != null` 就判「反射可见」——
两者都真时 kotlin-reflect 仍可能在展开函数表时炸。

**Seen 1× (2026-11-19)**

### L89 平台「重算」类 API 往往复用旧结果：`requestUpdate` 之外还要摘 provider 缓存

**执行者**：`PlatformRecomputeCacheEvictionGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：调平台的重算入口前先确认它是否带 `previous` 参数复用缓存。
`McpToolsListProvider.requestUpdate(reason)` 走 `computeAllMcpTools(previous)`，**只在 previous 里
缺失时才真正计算**，所以注册初期那份「只含前 1 个工具」的结果会被永久沿用——连发三次重算请求
读数仍只有 1 个。正路：先调平台私有 `invalidateReflectionProviders()`（走合成访问器
`access$invalidateReflectionProviders`）摘掉反射 provider 的缓存条目，再 `requestUpdate`。
另注：各版本清单形态不同（253 无 `McpToolsListProvider`、262 有类但无缓存/无 `requestUpdate`、
263 带缓存），调用前按「方法在不在」分流——缺失属版本差异不是故障，记 INFO 别记 WARN。

**证据**：D239（2026-11-19 18:20 真机）：11 个壳类各自 `asTools` 都出 1 个工具、自检全绿，
但 `tools/list` 恒为 1 个；补 `invalidateReflectionProviders` 后连续三轮冷启稳定 165/11。
**正例**：判「重算有没有生效」看聚合清单读数，不看自己发出的请求条数。
**反例**：以为「多发几次重算总能收敛」，靠延迟重算兜底——实测 3 次（0s/3s/12s）全部无效。

**Seen 1× (2026-11-19)**

### L90 弹窗类测试打开后立即断言「异步填充的面板状态」会偶发空——断言前先轮询等条件成立

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l90）
**规则**：`awaitDialog()` 拿到弹窗 ≠ 弹窗内异步链路（警告横幅、摘要行、异步识别回填）已经跑完。
`SqlStandalonePreviewPanelDialogTest.test在弹框中打开_未识别文本也弹窗` 在 `assertNotNull(dialog)` 之后
**立即** `assertTrue(warning.isNotBlank())`，CI windows runner 上偶发 warning 尚未填充 → 假红
（961 例只红这 1 例，同 src 在另一轮 run 44562342176 全绿）。判据：断言的是「最终会成立的状态」时，
用带超时的轮询/await 断言，不用瞬时断言；判「打开动作本身」才允许 assertNotNull 后直读。
**证据**：CI run 44567164326 首轮 `testShard4` 961 tests 1 failed（`AssertionFailedError` 于
`SqlStandalonePreviewPanelDialogTest.kt:116`，warning 为空串）；`git diff 9dd35bb66 4596fa90b -- src/`
为空（同代码在 run 44562342176 同分片全绿）→ 瞬态定性成立；`gh run rerun --failed` 后同 run 全绿。
2026-11-20 本地复现同一形态（T-LoadFilePlacement 的 22 例定向首跑只红这一条，同 src 重跑全绿）；
已按本规则把该用例改成轮询、`iBatis 片段不报 Unknown element` 改成装配期内持续观察（`0611f6ab2`）。
**正例**：失败先做同 src 跨 run 对照（前一轮全绿 ⇒ 瞬态），再 rerun-failed-jobs，不改代码不前移 tag。
**反例**：看到红就怀疑新改动引入回归，去动生产代码或重排队列——本轮 src 与上一轮完全相同。
**2026-11-25 第三形态（已改成轮询后仍偶发）**：CI run `45562438538` 的 `test(4)` 第三次尝试
`SqlStandalonePreviewPanelDialogTest` `warning.isNotBlank()`（`kt:133`，`awaitWarning` 之后）仍红，
同片第四次（干净工作树）通过 ⇒ 轮询窗口在该 runner 负载下不够，或该警告依赖的链路偶尔不产出。
下次改这条用例时先量化 `awaitWarning` 的实际等待上限，改为「等非空 / 超时把面板状态写进断言消息」。

**Seen 3× (2026-11-20 ×2, 2026-11-25 ×1)**

### L91 多个反向探针同批打会互相掩盖——每个探针单独打、单独记读数

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l91）
**规则**：一次改多处缺陷路径再跑一遍，读数只能证明「至少有一处被看见」。探针之间常常是**串联门控**
（上游探针把下游探针的判据短路），合并打时下游那条恒绿，看起来像"这条本来就没问题"。
判据：**预期红条数与实红条数逐条对号**，数目不符先查哪条被别的探针掩盖，再单独复打。
**证据**：T-PreviewActionRow（2026-11-20，`81ebb4720`）四条探针一起打只得 4 红（预期 5）：
「工作台不传 `sourceText`」没红——因为同时把面板的 handler 门控去掉后，提示行可见性不再由 handler 决定，
「有原文才显示」这一类断言全部恒绿。单独打（先恢复门控探针）后该条精确 1 红。
**正例**：探针按「最下游/最弱判据」排序，一次只留一个；每轮读数记「预期红 → 实红」。
**反例**：拿到 4 红就宣布四条都验过了，其中一条从头到尾没被证明可见。

**Seen 1× (2026-11-20)**

### L92 解冲突「整份取 theirs」会把对方已死的入口一起带回来——合流后必须编译 + grep 已删入口

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l92）
**规则**：`git checkout --theirs -- <file>` 是**整文件**语义，不是「只取对方那批有效改动」。当 master 上已删除某个入口、
而分支仍保留它时，取 theirs 会把这个死入口原样搬回来，连带它引用的已删除函数 / bundle 键一起复活——
编译期或运行期才炸。判据：冲突解完**立刻编译**，再 `grep` 一遍「本分支已删除的函数名 / bundle 键」是否为 0。
**证据**：T-Perf33MergeAlign（2026-11-20，`c55f48be6`）合 `t-perfsweep33` 时，为保住守卫所钉的 `resolveOffEdt` 形态而
`--theirs` 取 `SqlPreviewDialog.kt`，结果把分支仍保留的 `loadFileIntoPreview` 与其底部「从文件加载」按钮一并带回，
而该函数在 master 已随 T-LoadFilePlacement 删除、且引用已删除的 `dialog.preview.loadFile` 键 ⇒ 首次复跑直接
`e: Unresolved reference 'loadFileIntoPreview'`（`SqlPreviewDialog.kt:332`）。处置＝再删一次该动作与函数并 amend 进 merge 提交。
**正例**：解冲突时按「守卫/契约要求的最小差异」逐段挑，而不是整文件取边；取边后必编译、必 grep 已删符号。
**反例**：合并冲突解完直接 `git add` + 提交，把不可编译的中间态留在历史里（bisect 会踩到）。

**Seen 1× (2026-11-20)**

### L93 premain 的入口类本身也得被目标 JVM 加载得了——类版本失配在 attach 只失败一次，在 premain 是杀死宿主

**执行者**：`PremainEntryClassVersionGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：`-javaagent` 的 `Premain-Class` 若加载失败（最常见是类文件 major 高于目标 JVM 上限：JDK 6/7 只有
50/51），JVM 会判为 agent 处理失败并**直接终止启动**（`FATAL ERROR in native method: processing of -javaagent failed`，
主类一行都不跑）；同一个 jar 走 `loadAgent` 只抛 `AgentInitializationException`，目标进程照常运行。所以只要产品
会在别人的 JVM 里注入，就必须有两道防线：① 注入前判定目标 JVM 认不认我们的字节码（拿不到就放行，别把能力关掉）；
② 入口类做成**低版本引导类**（编译目标压到最老要支持的 major，只用对应年代的 API），由它在运行期判阈、再反射加载
真正的 agent，并整段 `catch (Throwable)`。判据：`java.class.version` 就是该 JVM 的类版本上限（JDK 6 上是 `50.0`）。
类内部的 `catch(Throwable)`（L7 那类兜底）管不到「类根本不加载」，别拿它当免责。
**证据**：T-OldJvmPremainGuard（2026-11-20，计划 `docs/开发计划/20261120-1530-T-OldJvmPremainGuard-*`）：真机 Zulu
JDK 1.6.0_119 上跑真实 `mps-sql-agent.jar`——`-javaagent` 报 `Unsupported major.minor version 52.0` + `FATAL ERROR`
+ 退出码 1、主类未执行；同 jar `loadAgent` 只失败一次、宿主跑到 `finished normally`。引导类原型（major 50，JDK 6
javac 原生编）在 1.6 上 `skipped` 且应用正常起、在 1.8 上正常委托（`sqlvis.agent.active=port=1`）。
**正例**：入口类按「最老要支持的 JDK」定 major，并用守卫测试钉住（读 jar 内字节断言 major + 常量池无 indy/Java7+ 类型）；
**反例**：入口直接指生产类，靠「产品只支持 JDK 8+」的假设兜——一次真实用户的老项目就把宿主打死，且报错在用户的应用
控制台里，看起来像插件崩了。

**Seen 1× (2026-11-20)**

### L94 构建脚本的「环境硬校验」严禁写在任务配置期——必须降到执行期，否则一次缓存变动连坐 IDE 全量同步

**执行者**：`BuildScriptEnvCheckPhaseGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：register 块内的 `error(...)` / `throw` 在 IDE Gradle 同步时必然被执行——同步会遍历全部任务触发惰性
创建（task model warm-up 与 IdeaModelBuilder 两条路径）。任一任务配置期抛异常＝**整树同步失败**，IDE 里所有
Gradle 驱动能力（runIde 沙盒、构建、测试、任务清单）全不可用。判据：配置期求值且不依赖命令行任务名的
硬校验（缓存 jar / 发行目录 / 环境探测）就是违规形态。环境类校验一律写 doFirst（执行期）；配置期只扫描、
可空时用哨兵值占位（classpath 接受不存在的路径，doFirst 先炸就永远走不到）。
**证据**：2026-11-21 用户报「无法启动沙盒」，IDE 弹「Unable to warm-up Gradle task model」——根因是本机
gradle 缓存丢 verifier-cli jar，`buildSrc/src/main/kotlin/mpv-verification.gradle.kts` 三处 classpath 扫描
`?: error(...)` 在配置期抛 IllegalStateException（verifyGate 206 行 / registerMarketTarget 359 行 /
verifyMarketplaceRefresh 483 行）。`33bc6bcb1` 降级修复后 `--no-configuration-cache` 实测：jar 缺失
`gradlew help` BUILD SUCCESSFUL（修复前同路径即报障读数）；verifyGate 红在执行期 requireVerifierCliJar
带播种指引；jar 在位时放行到既有 IDE 目录闸门。
**正例**：配置期扫描可空 + 哨兵占位，doFirst 开头 requireVerifierCliJar（放水位闸门前，秒级红）；执行期
lambda 要调的辅助函数落独立 .kt（VerifierHomeGuard.kt，CC 可序列化，脚本顶层函数会「cannot serialize」）；
顺带配播种脚本 dev-support/seed-verifier-cli.ps1（照 CI 同名步骤）。
**反例**：`classpath(扫缓存 ?: error("先跑一次 verifyPlugin 重建缓存"))`——错误信息还引导用户去跑一个
同样会被配置期炸掉的操作，且崩溃只出现在 IDE 弹窗的堆栈里，本地命令行复现都要靠运气（CC 复用时不重跑
配置期，反向验证必须 `--no-configuration-cache` 才算数）。

**Seen 1× (2026-11-21)**

### L95 Gradle console 的测试失败行不打断言消息——判失败源必须读 XML 的 `<failure>` 节点，别从「无消息」反推

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l95）
**规则**：`java.lang.AssertionError at X.kt:-1` 对**带消息**与**不带消息**的 AssertionError 显示完全相同——
console 形态不含消息信息。拿「无消息」当证据去锁断言源（如「无消息⇒必是无参 assertTrue」）会走错分支；
同理测试内 `println` 的诊断段**会**出现在 gradle 日志里（lifecycle 级可见），可作为排除项证据。判失败源
读 `build/test-results/<task>/TEST-*.xml` 的 `<failure>` 与 `<system-out>`（含完整消息与子进程诊断全文），
CI 上没工件时用本地定向跑（注意 `--tests` 在 testFast 上不按类过滤，实际整桶跑）。
**证据**：run 407（2026-11-20，44723363747）O147HistoryUpgradeTest classMethod 红，console 只给
`AssertionError at kt:-1`；按「无消息」先锁了 assertTrue 分支，后改用「exit 0 ⇔ 必打 OK」语义互斥收敛；
本地反向跑读 XML 才拿到完整消息与 PREIMAGE 诊断（`33bc6bcb1` 之后的修复提交，见 L96 条）。
**正例**：失败源三分支并列排查（消息断言/语义互斥/诊断段存在性），最终读 XML 定锤。
**反例**：只看 console 一行就开写修复，改错位置再整轮 8 分钟重跑。

**Seen 1× (2026-11-21)**

### L96 测试基建「子进程输出走文件重定向」在 CI 有写丢/读缺瞬态面——失败断言必须带自曝现场 + 一次有界重试

**执行者**：`L96ForkedChildOutputRetryTest`（机制断言 + 真跑 redirectOutput，一次有界重试），落地 2026-12-01
**规则**：子 JVM 输出重定向到文件再读回的测试链路（ProcessBuilder.redirectOutput + readText），在 CI
runner 上存在「进程 exit 0 但读回内容缺行」的文件系统瞬态（写丢失/读不完整），形态为非确定性一红多绿。
对策三件套：① 断言失败时打印完整现场（输出全文/文件 stat/磁盘 freeSpace/完整命令行）；② 重试一次同
断言 fork——真缺陷（指纹不符等确定性失败）两轮同败照常暴露，仅多付一次 fork，瞬态被吸收；③ 最终失败
的 AssertionError 带 first/second 两轮现场。注意「重试吸收」只对**断言级**失败成立——超时（check 抛
ISE）与 fork 启动失败不重试，直接红。
**证据**：O147HistoryUpgradeTest @AfterClass 在 CI 的第三类环境特异失败（20261024 字符集 / 20261025
时区 / 本次 run 407 文件瞬态，同 sha 三跑 1 红 2 绿）；修复提交（2026-11-21）：反向坏指纹两轮 exit=1
照抛带两轮现场，正向整桶 6m24s 全绿。
**正例**：`problems` 列表归并 exit 与内容断言 → 非空即打印现场 → attempt 0 失败 retry、attempt 1 失败
抛带双轮现场的 AssertionError。
**反例**：裸 `assertTrue(childOutput.contains("OK"))` 无消息无重试——CI 瞬态红时只剩一行盲区堆栈。

**Seen 1× (2026-11-21)**

### L97 Heavy 沙盒的跨文件继承夹具要凑齐四件事：同 root、package 目录、source root 注册、Document 重写

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l97）
**规则**：在 `HeavyPlatformTestCase` 里造「父类与子类分处两个文件」的夹具时，四件事缺一即假红：
① `createTestProjectStructure()` 每次调用都会新建结构——所有文件必须复用**同一个** root（测试内缓存）；
② 文件落盘目录必须与 `package` 声明一致（`src/com/example/X.java`）——索引版 `findClass` 能命中，
但 `extends` 引用解析会因包目录不匹配而恒 null；③ `src` 必须显式注册为模块 source root
（`ModuleRootModificationUtil.updateModel` + `entry.addSourceFolder(src, false)`），否则同样 `superClass == null`；
④ 重写已存在文件必须走 Document 路径（`document.setText` + `PsiDocumentManager.commitDocument`），
`VfsUtil.saveText` 直写 VFS 时 PSI 与 modificationStamp 不刷新，依赖戳的缓存失效判据读不到变化。
判据顺序：先断言 `child.superClass?.name` 与「索引版 findClass 的 fields.size」，再断言业务行为。
**证据**：D254（`8b2b15e13`）父类链缓存失效用例四轮试错：初版 2 红 `expected [id, name] but was [name]`；
补 package 目录仍红；注册 source root 后首断言过、改父类断言红（`deleted` 为 null）；改 Document 重写后
2/0/0 绿；反向（摘 `inheritanceStamp` 判据）恰 2 红。
**正例**：先写一条诊断方法断言 superClass + fields，绿了再写业务断言，最后删掉诊断。
**反例**：直接写业务断言调试——`[name]` 这种读数会被误判成「收集器丢了父类字段」的实现缺陷。

**Seen 1× (2026-11-23)**

### L98 批量展开的条件必须逐条携带唯一参数键——「同 key 共享值」只适用于同一表达式复用

**执行者**：`L98EntitySetParamKeyUniquenessTest`（行为测试，展开条数＝唯一键数），落地 2026-12-01
**规则**：把实体/列清单展开成多条 `col = ?` 时（`setEntity`、`setUpdateEntity`、`updatable(entity)` 全列 SET），
每条占位符的 `source` 必须是「实体实参前缀.列名」这类逐条唯一的名字。共用匿名 `"?"` 会让预览参数面板
按 source 建多个输入框却读写同一个 `paramValues` 键：改一个框全列跟着变；清除/召回只写回首框
（可见值与状态分叉，用户表现为「点清除没清干净、重开预览才正常」）。判据：
`generateWithParams` 的 `unresolvedParams.distinct().size == 条件数`；命名走 `ParamSourceNaming` 单点。
**证据**：D255（`33661f779` / `f9aa1b375`）真机截图 15 列全被改成 2；反向摘 M1 → 9 tests / 6 failed，
摘 M2 → 4 tests / 1 failed（只有多框同步用例变红，因 M1 修后每行只剩自己的框）；还原后 15/0 绿。
**正例**：展开时就定唯一键，SQL 文本（`?`）逐字节不变；**反例**：先共用 `"?"`、指望面板按框去重。

**Seen 1× (2026-11-23)**

### L99 平台 Kotlin 类的只读属性优先用属性语法取值——getter 方法语法在 243 基线可能 Unresolved

**执行者**：`PlatformPropertySyntaxGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：调 JetBrains 平台里已由 Kotlin 声明为 `abstract val` 的只读属性（如 `ToolWindowManager.toolWindowIdSet: Set<String>`），Kotlin 侧直接写属性语法；`getToolWindowIds()` / `getToolWindowIdSet()` 这类 getter 方法语法在本仓 2024.3.7.1 编译基线上会报 `Unresolved reference`——但 javap 与 sources jar 都证明 getter 是 `public abstract`，**不要据此判断「平台没有这个 API」**。判定顺序：先试属性语法 → javap 确认 getter 在 → 仍失败再考虑反射桥。

**证据**：T-AutoShowYield（`12b84ae03`）写「同侧栏是否被其它工具窗占用」时，`manager.getToolWindowIds()`、`manager.getToolWindowIdSet()` 两轮各耗一整次 `:compileKotlin` 均 Unresolved；改 `manager.toolWindowIdSet` 一次通过。javap（2024.3.7.1 `app-client.jar`）两个 getter 均在，sources jar `ToolWindowManager.kt:121` 为 `abstract val toolWindowIdSet: Set<String>`。

**正例**：声明处是 `abstract val x` 就写 `obj.x`；**反例**：拿 javap 的 `getX()` 反推 Kotlin 一定可调，然后去翻依赖版本/裁剪问题。

**Seen 1× (2026-11-25)**

### L100 设置页增删复选框必须同步总数普查断言——`PluginSettingsPersistenceTest` 是最远一道闸

**执行者**：PluginSettingsPersistenceTest
**规则**：在 `PluginSettingsPanel` / `buildSections` 里新增或删除 `JBCheckBox` 时，同批把
`PluginSettingsPersistenceTest` 的「复选框总数」断言 ±1，并在注释里登记开关名与来源（沿用
「+1 后为 N」写法）；定向至少覆盖该类。该断言是**全页组件普查**，只在该类的语言写穿用例里跑，
本地漏跑就等于把红留到远端分片。

**证据**：T-AutoShowYield（`12b84ae03`）新增 `logAutoOpenYieldCheck` 未同步计数，push 后 CI
run `45560193140` 的 `test (1)` 红：`testLanguageWriteThroughRefreshesCheckboxTexts`
→ `复选框总数应为 51 expected:<51> but was:<52>`（927 例 / 1 红）；本地定向只跑了自动展开与
设置搜索/面板类，未含该普查类。同步为 52 后本地 20/0。

**正例**：加/删复选框同批改计数并在注释里写明开关与节位；**反例**：只跑「改到的那几个类」就宣布绿，
不去看全仓还有哪些普查型断言（同族：设置搜索索引守卫、面板控件计数）。

**Seen 1× (2026-11-25)**

### L101 重试包装的失败判据必须只看「本次尝试」的输出——跨尝试累积日志会把真红判成竞态

**执行者**：`dev-support/check-lesson-retry-log.py`（P-S 只读判据，落地 2026-11-30）
**规则**：多级重试脚本里，每级判定只能读本次尝试的日志（独立文件或先截断）。禁止对 append 累积的
同一文件做签名匹配：一旦第一级命中环境竞态，后续任何失败（含真实测试红）都会命中旧签名，被判成
「竞态未恢复」升级到全量重跑——既白烧时间，还可能把真红掩盖成绿。分流口径：竞态→环境恢复重试；
测试红→只重跑失败类（同 job，编译已 UP-TO-DATE）；其它失败→立即红。

**证据**：`dev-support/ci/run-gradle-retry.ps1` 旧版用 `Tee-Object -Append` 共用 `gradle-run.log`。
CI run 45562438538 的 test(4)：第 1/2 次真竞态（1m02 / 49s），第 3 次全量跑完 1117 例 / 1 红
（`SqlStandalonePreviewPanelDialogTest` flaky），却被判「第三级未恢复」→ `git clean -xdf` 全量重跑
5m44 才绿，job 16m21s（正常片 9m05s）。新版每次尝试独立 `gradle-run-N.log`，`-SelfTest` 7 项断言
钉住分类（含「测试红不得判为竞态」），本机 fake-wrapper 四场景（编译错 1 次即退 / 竞态两次升干净树 /
竞态后成功 / 测试红只重跑失败类）全部符合预期。

**Seen 1× (2026-11-25)**

### L102 发行 CI 红先按「单条 flake」验证，再归因到最近提交

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l102）
**规则**：拿到红先做三件事——① 看失败 job/step 与最近提交的**影响面**是否相交（有没有碰该模块/该测试）；② 读断言原文判断是否时序类（`expected N but was N±1`、超时、并发计数）；③ 用 rerun 复跑验证。三步都不支持「是这次改动」时才去改代码；flaky 断言复跑即绿就记台账、另开去抖任务，**不要在发行 publish 正在跑时改测试**。

**证据**：`插件 CI（release）· master @ fbb91e565`（run 45578089046）attempt 1 红在 `agenttest` 的 `SenderLoopDrainRateTest > 风暴排水期CONFIG到达_即被处理且看门狗不误触发`：`expected:<512> but was:<513>`（off-by-one，典型并发时序）；同 run 的 build / test 5 片 / verify 3 平台 / verifyplugin / marketplace **全绿**。attempt 2 同一提交全绿、publish 成功。该提交只加了 `sub-projects/engine-jar` 与 `settings.gradle.kts` 一行，与 agent 传输层无交集。

**反例**：见到红就去改最近提交的模块，或把 gate 连带红当成本模块问题（gate 只是依赖 agenttest）。

**Seen 1× (2026-11-25)**

### L103 新增 Gradle 子模块必须登记进 CI 任务图，否则模块永不构建

**执行者**：CiWorkflowCoverageGuardTest
**规则**：`settings.gradle.kts` 新增 `include` 后，必须同步检查 CI 工作流的任务清单（build / test 分片 / verify / gate）是否覆盖该模块；只写 `build.gradle.kts` 而不接 CI，模块会「本地能构建、CI 从不构建」，腐化无人发现。

**证据**：`engine-jar`（提交 `b3a8aeb9a`）在 run 45578089046 的 13 份 job 日志里**一次都没出现**（`grep -l engine-jar ex/*.txt` 零命中），而 `build` job 报 `BUILD SUCCESSFUL`——说明它不在任何任务图内。后续需在 T5-1/T7 接线：至少 `:engine-jar:jar :engine-jar:check` 进 build 腿，并把产物与 sha256 归档。

**Seen 1× (2026-11-25)**

### L104 跨类复用的项目服务，测试必须在 setUp 清业务状态（tearDown 的清理只保护后续类）

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l104）
**规则**：light 项目在分片内跨测试类复用，`projectService` 拿到的是同一实例。`tearDown` 里 `clear()` 只让**下一个类**干净，保护不了本类的**第一个**用例；凡是断言「初始为 0/空」的用例，`setUp` 里必须显式清业务状态（在 capture 之后、改配置之前），否则前一个类留下的条目会漏进来，表现为罕见的 `expected:<0> but was:<1>`。

**证据**：CI run `45584370342` 分片 4 在纯 docs 提交 `1620748ea` 上红在 `SqlConsoleBridgeFilterProviderTest > test非捕捉态_零处理_不置位`（`assertEquals(0, manager.entries.snapshot().size)` 读到 1）。该类 `setUp` 只 `SqlLogManagerProjectState.capture` + 改 `dedupeEnabled`，未清 `entries`；`tearDown` 的 `manager.entries.clear()` 只覆盖后续类。修复＝`setUp` 在 capture 后补 `manager.entries.clear()`；本地定向 3 用例全绿（XML `tests="3"`）。

**反例**：把「测试隔离」理解成「tearDown 清理」，忽略同片共用实例的**首例**暴露面。

**Seen 1× (2026-11-25)**

### L105 批量替换 API 属性名会连坐字符串常量里的同名后缀——改完先 grep 键名再跑测试

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l105）
**规则**：用「全量替换 `.foo` → `.bar`」修 API 属性名时，替换面会覆盖 `"a.b.foo"` 这类**字符串字面量**。
凡是替换目标后缀同时出现在 bundle key / 配置键 / 消息 ID 里，替换后必须 `grep` 一遍「键名 + 新后缀」，
确认没有把数据键改成不存在的名字。否则表现为「过滤/查找恒 miss」的一整片假红，看着像业务逻辑坏了。

**证据**：`T-MapperMethodSqlPreview`（`12f3232b8`）把测试里的 `LineMarkerInfo.tooltip` 换成
`lineMarkerTooltip`（243 的访问器实叫 `getLineMarkerTooltip()`），连坐把
`MpSqlVisualizerBundle.message("gutter.mapperMethodPreview.tooltip")` 改成 `.lineMarkerTooltip`——
键不存在返回键名本身，预览 marker 过滤恒 false，6 个方法各算两枚 → **16 红**；二次修正键名后 95/0。
（对齐轮注：本支原编 L102，与 master 侧 L102 撞号，2026-11-26 合流时改编 L105）

**Seen 1× (2026-11-25)**

### L106 平台 transform 只剩 app.jar 且被 IDE daemon 持有时，用平台 zip `unzip -n` 就地补齐，别硬删

**执行者**：dev-support/gradle-transform-doctor.ps1
**规则**：`:test` 报「IDE by path … 找不到 com.intellij core plugin」时先看
`~/.gradle/caches/*/transforms/<hash>/transformed/ideaIU-*/lib` 的 jar 数——若只剩 `app.jar` /
`app-client.jar`，是 transform 半成品（并发构建被中断）。此时 `rm -rf` 与 `mv` 都可能被「用户映射
打开的文件」拒绝（Restart Manager 点名常见为**用户 IDE 的 Kotlin daemon**，不能杀）。正路是用
`modules-2/files-2.1/idea/ideaIU/<ver>/<sha>/ideaIU-<ver>-win.zip` 对 transform 目录执行
`unzip -n`（不覆盖已存在的两个被占 jar），补齐其余 2200+ 文件即可，无需重下平台包。

**证据**：`T-MapperMethodSqlPreview` 实施轮（2026-11-25）：`9.7.0/transforms/cfd9113040487d86d63…`
只有 2 个 jar，PID 27684（IDE 2026.3 的 kotlin daemon）持有；删/改名均 Permission denied；
`unzip -n` 补齐 2268 files 后 `:test` 正常跑出 95/0。
（对齐轮注：本支原编 L103，与 master 侧 L103 撞号，2026-11-26 合流时改编 L106）

**Seen 1× (2026-11-25)**

### L107 共享静态状态 + 未 join 的生产线程 = 跨用例 off-by-one；收尾必须 join 之后再清理

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l107）
**规则**：测试用例里凡是起了**自己生产数据**的线程（持续 offer / 持续写队列），收尾顺序必须是
「置停止标志 → **join 并断言线程已死** → 清理共享静态状态 → 停被测对象」。只置标志不 join 时，
线程可能已通过标志判断、正停在写动作之前，它最后一轮写入会落在 `@After` 与下一个用例 `setUp`
的清理之后，在 JVM 级共享状态里留下 ±1 条存量——下一个用例把它算进自己的账，表现成与代码无关的
`expected:<N> but was:<N+1>`。同时把「起点干净」写成断言（清理后 / 预填后各断言一次条数），
让未来的 polluter 自报家门，而不是伪装成业务缺陷。

**证据**：`SenderLoopDrainRateTest > 风暴排水期CONFIG到达…` 两次 CI 偶发红
（`expected:<512> but was:<513>`，run 45578089046 attempt 1 与 run 45730701535 的 `extras` job，
两次提交都与 agent 传输层无交集，复跑即绿）。机制三证：①`EventBus.QUEUE` 是测试 JVM 内的
`static final` 队列；②JUnit4 `MethodSorters.DEFAULT`（方法名 hashCode 升序）实测把
「持续风暴从未收到CONFIG…」（-340849885）排在「风暴排水期CONFIG到达…」（751907909）**前一位**；
③前者 finally 只有 `producing.set(false)`，无 `producer.join()`、无 `clearQueued()`。修复 `6925c7a8b`：
finally 改 `join(2000)` → `assertFalse(isAlive)` → `clearQueued()`；`prefillEvents` 填前后各断言队列条数。
读数：定向 4/0；反向探针在失败用例体首行种 1 条残留 → **恰 1 红**且消息点名「上一个用例残留 1 条」
（`expected:<0> but was:<1>`）→ 撤探针复绿；transport 全包 12 类 59/0；`cleanTest` 连跑 3 轮全绿。

**正例**：`join` → 断言线程已死 → 清理共享单例 → 再停被测对象；共享队列/单例进断言。
**反例**：`producing.set(false)` 就当清理完成；把这类偶发红当 flake 反复 rerun 不改判据；
或改断言去容忍 N±1（真丢事件就再没人发现）。

**Seen 1× (2026-11-26)**

### L108 钩子/MCP 里调外部命令一律写绝对路径，别指望 PATH 继承

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l108）
**规则**：任何 `hooks` / MCP `command` 字段里指向**本机安装的第三方工具**（WinGet、npm 全局、
scoop 等包管理器装的），一律写可执行文件的绝对路径，不写裸命令名。包管理器安装只写注册表
`HKCU\Environment\Path`，而**运行中的进程 PATH 是创建时快照**——装完之后才起来的、或者由
旧环境父进程拉起的宿主，都拿不到新条目；`which` 查不到、钩子却静默从 `enabled: true` 变成
每次 `failed`，功能已经不工作而配置界面仍显示开启。排查判据：配置里 `command` 是裸名时，
先比对「注册表 USER PATH 有它」与「当前进程 PATH 没有它」，两者不一致即本条病灶；
确认工具本体可用（直接跑绝对路径 `--version`）后再断言是路径问题而非工具损坏。

**证据**：ZCode 侧 `rtk` 压缩钩子（2026-11-26，工具环境问题，未落提交）。
`~/.zcode/cli/config.json` 的 `hooks.events.PreToolUse[0].hooks[0].command` 原为裸 `"rtk"`；
当日 `~/.zcode/cli/log/zcode-2026-11-26.jsonl` 累计 **1486 条 `hook.run.failed`**，过滤后
形态单一：`hookEventName=PreToolUse` / `matcher=Bash` / `source=config.PreToolUse.0.0`，
无一条 SessionStart（同在 hooks 段、但用的是 `node` + 绝对脚本路径，故不受影响）。三证：
①`which rtk` → 空，`/usr/bin/bash: rtk: command not found`；②注册表
`[Environment]::GetEnvironmentVariable('Path','User')` **含** `…\WinGet\Packages\rtk-ai.rtk_…`
（第 29 条）；③该目录下 `rtk.exe` 直接执行 `--version` → `rtk 1.2.1`、
`echo '{}' | rtk hook claude` → **exit 0**，本体与钩子协议均正常。修复＝`command` 改绝对路径
后配置界面即显示 WinGet 全路径；备份 `config.json.bak-rtk-1319`。

**正例**：`"command": "C:\\…\\Packages\\rtk-ai.rtk_…\\rtk.exe"`；或进程内自解析路径后再 spawn。
**反例**：写 `"command": "rtk"` 后靠「重启一下就继承到了」自我安慰——父进程环境没刷新时重启
继承的仍是旧快照；也不要把 `hook.run.failed` 的密集刷屏当成「钩子参数填错」去改 `args`。

**第二层（同日实测，配置改不到的一半）**：把钩子 `command` 改成绝对路径只修好了「钩子能否被
拉起」，**修不了「钩子吐回来的命令能否被执行」**。rtk 这类**改写型**钩子的输出形态是
`{"hookSpecificOutput":{"updatedInput":{"command":"rtk git add …"}}}`——它在改写串里写的仍是
**裸 `rtk`**，这个前缀是钩子内部写死的，配置文件里没有对应开关（`rtk config` 的 `[hooks]` 段
只有 `exclude_commands` / `transparent_prefixes`）。于是出现本章最迷惑的形态：**钩子本身
exit 0、配置界面显示正常，但每条被改写的命令都以 `command not found` / 127 告终**，表现为
`git add` 失败而 `git status` 看起来「只是输出怪」。判据：`rtk hook check "<cmd>"` 干跑，
输出 `rtk <cmd>` 即本条；`rtk hook check "rtk config"` 输出 `No rewrite`，证明它只在**无前缀**
时才加前缀（不会叠成 `rtk rtk`）。**解法是给裸名补一个 PATH 可达的 shim**，不是改钩子配置：
`rtk.cmd` 写进 WinGet 包目录（该目录在注册表 PATH 里），Git Bash 另需一份同名 sh 脚本。
反向验证：移走 shim → 裸 `rtk` 立刻回到 `command not found`；放回 → `rtk 1.2.1`（两次读数）。
另注：`C:\Users\USER\bin` 之前**只在 Git Bash 进程 PATH 里**、注册表里没有（`-contains` 为
False），是 dev shell 注入的假象——要长期生效必须显式写进 `HKCU\Environment` 的 Path。

**Seen 1× (2026-11-26)**（第二层同日实测补记）


### L109 沙盒 IDE 的崩溃日志会写进 gradle transform 缓存，把整个平台包判失效

**执行者**：dev-support/gradle-transform-doctor.ps1
**规则**：`runIde` 的沙盒 JVM 工作目录**就是平台解压目录**
（`~/.gradle/caches/<ver>/transforms/<hash>/transformed/ideaIU-*`），HotSpot 崩溃时默认把
`hs_err_pid<pid>.log` 与 `replay_pid<pid>.log` 写进当前目录——等于往 Gradle 的 artifact
transform 输出里塞外来文件。Gradle 校验 transform 输出快照后判其失效，下次求值
`runtimeDirectory` 就把整个目录删掉重解压；此时若主 IDE 的 Kotlin daemon、或沙盒残留的 JPS
`ExternalJavacProcess` 正占着 `lib/*.jar`，就报 `Unable to delete directory`，而报错点只写
「Failed to query the value of task ':runIde' property 'runtimeDirectory'」，从字面看不出与崩溃
有关（这条与 L106 的区别：L106 是只剩 app.jar 的半成品，本条是**目录里多了崩溃产物**）。
三层对策必须同时成立：

1. 所有跑沙盒 IDE 的任务传 `-XX:ErrorFile=` / `-XX:ReplayDataFile=` 指到工程 `build/hs-err/`
   （本仓 `buildSrc/src/main/kotlin/mpv-runide.gradle.kts` 的 T-TransformLockGuard，runIde 与
   runIdeHotSwap 同口径），崩溃产物永不落进任何缓存目录。参数路径只能写成**各任务块内的局部
   val**：预编译脚本的顶层 val 会变成脚本类字段，argument provider 闭包随之捕获脚本实例，配置
   缓存直接拒绝（`cannot serialize Gradle script object references`，本轮踩过一次）；
2. 沙盒退出即执行 `T-SandboxCacheHygiene`（两任务的 `finalizedBy`，正常退出/崩溃/任务失败三条
   出口都跑），它直接调 `dev-support/gradle-transform-doctor.ps1 -Fix`：杀「**父进程已死**」的
   JPS `ExternalJavacProcess` 孤儿，并回收此前挪开的 `*.locked-*` 目录。判据只能用父进程存活，
   不能用启动日期——当天崩溃的沙盒留下的孤儿按日期筛会漏掉，而它们正是下一次重解压的阻塞者；
   写这类判定也必须走 WMI：本机 `ProcessHandle.Info.commandLine()` 对**所有**进程都返回空
   （连 Gradle daemon 自己都是 `cmdLen=0`），Java 侧认不出谁是 javac worker（首版实现
   `killed=0` 实证），只能 `Get-CimInstance Win32_Process` 取 CommandLine；
3. 已经锁死时手工跑同一个脚本（不加 `-Fix` 是只读体检）：列占用者（Restart Manager）→ 杀孤儿 →
   把污染目录改名 `<hash>.locked-<stamp>`。Windows 允许改名「里面有打开文件」的目录，所以不必
   关 IDE；Gradle 下次构建自动在原路径重解压。

**证据**：2026-11-26 同日两段日志拼出完整链条。①`F:\gradle-home\daemon\9.7.0\daemon-42976.out.log`
12:21:35：`java.lang.OutOfMemoryError` + `Native memory allocation (malloc) failed to allocate
1606416 bytes. Error detail: Chunk::new`，出事的 JVM 是
`transforms/cfd911…/transformed/ideaIU-2024.3.7.1-win/jbr/bin/java.exe`（runIde 沙盒），紧随
`An error report file ... hs_err_pid88668.log` 与 `Compiler replay data is saved as ...
replay_pid88668.log`——两个产物路径都落在 transform 输出目录内。②13:52 用户起沙盒失败：
`Unable to delete directory '…\transforms\cfd911…'`；Restart Manager 逐个点名占用者＝PID 8224
（主 IDE 窗口）、82660（IDE 的 Kotlin compile daemon）、以及两个 11-25 起就一直活着的
`ExternalJavacProcess` 孤儿（30864/94092，classpath 指该目录）。③把目录改名
`.locked-20261126` 后 `runIde` 直接正常：新解压出 2261 文件 / 102 个 lib jar（完整），旧目录剩
1541 文件 / 10 jar + 6.8MB `replay_pid88668.log`（多次失败的删除尝试已删掉一部分）。
④沙盒关闭后复查：又留下 4 个孤儿 worker（14:09:52 起，父进程 25044 已死）仍在锁新目录——
所以判据写「父进程已死」而非「今天之前启动」。

**正例**：起沙盒前先跑 `gradle-transform-doctor.ps1`（只读）看有无 `CONTAMINATED` / `INCOMPLETE`，
命中就 `-Fix`；修完再起沙盒。
**反例**：把 `Failed to query ... runtimeDirectory` 当成 IPGP 版本问题去升降级插件；或反复重试
runIde——每次重试都再删一遍，把目录删得更残，原本 `unzip -n` 就能补齐的形态最后只能重解压。

**Seen 1× (2026-11-26)**

### L110 预览回调（EDT）只许渲染：索引/PSI 解析一律在 `previewAsync` 的 compute 块预解析

**执行者**：`PreviewCallbackRenderOnlyGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：`SqlPreviewService.previewAsync(project, compute) { onResult }` 的 `onResult` 在 EDT 上执行，只能分发与渲染；凡走 `FileBasedIndex`（含自定义索引，如 `MapperNamespaceIndex`）/ `ProjectFileIndex` / VFS 下沉的解析，一律挪进 `compute` 块预解析、用 holder 传给回调——「顺手查一下」也不行。

**证据**：2026-11-26 真机 runIde 两条 `SEVERE - #c.i.u.SlowOperations`（`Plugin to blame: MyBatis SQL Visualizer version: 2026.11.26-beta.2`、`Last Action: cn.song.mybatisplus.visualizer.ConvertToSql`），栈 `ConvertToSqlAction.tryMapperXmlMethodFallback` → `MapperNavigationTargets.statementTagsFor` → `MapperNamespaceIndex.getMapperXmlFiles` → `FileBasedIndex.getContainingFiles`，入口是 `previewAsync$lambda$0$2`（`invokeLater`）。修复提交 `c5685aee8`（T-PreviewFallbackEdtSlowOps），结构守卫 `ConvertToSqlActionTest.testMapperXml兜底锚点解析不在EDT回调链`。

**正例**：解析放进 compute 块，连 compute 抛错的异常分支也备料（否则「预览计算失败」时兜底档静默失效）；守卫钉「解析只出现在辅助函数里、回调消费预解析结果」。**反例**：看见 `previewAsync` 就以为整条链都在 BGT——它的回调设计上就在 EDT；单测与门禁都看不出来，只有真机 log 才暴露。

**Seen 1× (2026-11-26)**

### L111 数平台注册项必须解析 XML，`grep -c` 数的是行数且会漏「一文件多类」

**执行者**：`dev-support/check-lesson-ep-count.py`（P-S 只读判据，落地 2026-11-30）
**规则**：统计 `plugin.xml` 的 EP 注册条数时，一律用 XML 解析（Python `ElementTree` 或等价手段）按元素计数；**禁用 `grep -c "<tag"`**（一个注册体跨行就少算，注释与容器开标签会多算），也不要用 `implementation="` 的出现次数代替（属性名与元素名不一致，如 `lineMarkerProvider` 元素用的是 `implementationClass`）。反向同理：数源码里的 provider/converter 类数要看**类声明**（`^class X : ...Provider`），不能用文件数——允许一文件多类。现成命令（本仓根目录跑）：

```bash
python -I -c "
import re, xml.etree.ElementTree as ET
from collections import Counter
raw=open('src/main/resources/META-INF/plugin.xml',encoding='utf-8').read()
root=ET.fromstring(re.sub(r'<!DOCTYPE[^>]*>','',raw,flags=re.S))
print(Counter(e.tag.split('}')[-1] for e in root.iter()))
"
# 注意 EP 标签带命名空间前缀：真正要读的键是 codeInsight.lineMarkerProvider（=20），
# 不是 lineMarkerProvider。fileBasedIndex=3、registryKey=13 同表可查。
```

**证据**：2026-11-26 对齐 `docs/架构设计/01-项目架构总览.md` 时查出三处过期计数，全部同源：①gutter provider 文档写「19 个类」，`ElementTree` 实数 `codeInsight.lineMarkerProvider` = 20（JAVA 13 + XML 7），而入错门的读数是 `grep -c "codeInsight.lineMarkerProvider" plugin.xml` = **22**——多出的 2 条是**注释行**（`plugin.xml:304` 守卫说明、`:749` 区域约定），注释里提到标签名同样命中；另一个看似合理的替代 `grep -c 'implementation="'` = 24 更离谱，因为该元素实际用的属性名是 `implementationClass`，`implementation="` 命中的是别的 EP。差异的真实来源是 T-MapperMethodSqlPreview 新增的 `MapperMethodPreviewLineMarkerProvider` 没人回填；②`fileBasedIndex` 写 ×2 实为 3（多 `xml/ibatis/SqlMapConfigAliasIndex`）；③`registryKey` 写 ×6 实为 13。另发现 `ui/gutter` 是 **20 类分装 19 文件**——`MapperNavigationLineMarkerProviders.kt` 一个文件里装 XML↔Java 一对，所以按文件数推算永远比类数少 1，这正是 19 这个错值一路传下去的原因。修复提交 `77b7b6307`（含 `03-开发与测试指南.md` §4.4 与 openidea 调研报告 08 两处下游引用）。

**Seen 1× (2026-11-26)**

### L112 内测「内容累计」是并入不是追加——累计条目必须按性质重排进同一张分区表

**执行者**：`dev-support/check-lesson-changenotes-order.py`（P-S 只读判据，落地 2026-11-30）
**规则**：内测系列的 changeNotes 要「内容累计」（上一发的能力并入本发块），但**并入 ≠ 贴到 `<ul>` 末尾**。
把上一发的整块内容追加到尾部，读者看到的顺序会变成「本发优化 → 上一发新功能 → 上一发修复」，
即优化段被夹在中间、新功能与修复排到了优化之后。正确做法是先合表（本发 + 上一发全部条目），
逐条标性质，再整体按「新功能 → 修复 → 优化」重排。

**判据**：`check-change-notes.py` 的 C7 只校验「html 本版 `<li>` 与 preview.changeNotes 逐条相等」——
两边一起错位时它照样绿，**看不出跨分区错位**。这条只能靠人工对三处清单（html `<li>` / preview
changeNotes / 发行说明编号）的**条数与顺序同时一致**，再对照 `CHANGELOG.md` 的
`### Added` / `### Fixed` / `### Changed` 分节逐条落位。

**证据**：v2026.11.27-beta.1（2026-11-27）用户直接报「变更日志没按新功能、修复、优化的顺序排列，现在有点乱」。
实查 `gradle/plugin-change-notes.html`：beta.2 的 6 条累计内容整块贴在 `<ul>` 尾部，其中「自研 Wrapper
子类预览」（新功能）和「双应用丢 SQL」「设置落点」（修复）都排在「让位开关重算范围」（优化）之后。
修正提交 `f0ddc448f`（只改仓内 html + preview，不前移 tag、不重打 zip，Gitee 正文用 by-id PATCH 补）。
已把可执行做法写进 `.agents/skills/release-workflow/SKILL.md` §2「累计条目必须按性质归位」，
三个工作树同步。

**Seen 1× (2026-11-27)**

### L113 轮询类断言偶发空，先查「轮询对象对不对」，别先加长超时

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l113）
**规则**：断言「等某状态成立」的轮询偶发失败时，**先确认每次轮询读的是不是本次该读的那个对象**。
轮询对象拿错了（拿到上一例残留、已清空、已 dispose 的旧实例），状态永远是空——加长超时只是
把同一个错误轮询得更久，绝不会变绿。

**判据**：在断言消息里打出**对象身份 + 该对象的可变状态**（例：`panel=true inputLen=63 warning=''`）。
三样齐了就能一眼分开三种情形：①对象对、状态慢（该加超时）；②对象对、状态永远不来（真 bug）；
③**对象不对**（测试隔离缺口）。只有①才该动超时。

**证据**：`SqlStandalonePreviewPanelDialogTest` 的 `warning.isNotBlank()`（`kt:133`）在
2026-11-27 两次不同 CI 轮次各红一次（推送测试 run `45927472872`、发行轮 `45922059780` attempt 1），
历次都按「L90 加长超时」处理。本轮先按同一反射把 5s 提到 20s——**加了诊断消息后本地实测仍红**，
打出 `panel=true inputLen=63 warning=''`：面板在、输入真的进了编辑器、20 秒轮询仍空，超时假设当场
证伪。真因是 `SqlPreviewService.activePreviewDialogs` 从不删项——`tearDown` 的 `closeDialog()`
只 dispose + clear 面板，槽位仍留着那条已清空的旧弹窗；下一例的 `awaitDialog` 若在异步解析建出
新弹窗之前轮询，就命中这个残留，之后一直轮询它。
**两个错误修法（都留档）**：①只加超时 5s→20s，无效；②改生产代码在 `dispose()` 里摘登记项，
**导致 6 例红 5 例**——headless 下弹窗 `show()` 返回后可能立刻 dispose，摘掉登记会让 `awaitDialog`
永远查不到（这恰是该用例注释里 2026-11-18 已记过的坑）。正确修法在测试侧：`setUp` 记下
`baselineDialog`，`awaitDialog` 只认「非 baseline」的新对象。连跑 3 次全绿。

**正例**：看到「等不到」先问「我在等谁」，把对象身份与状态打进断言消息，用读数区分三种情形。
**反例**：凭「CI 机器慢」把超时一路加长；或在没定位到「轮询对象错了」之前就改生产代码的
生命周期/清理逻辑。

**Seen 1× (2026-11-27)**

### L114 描述区表格的 `align`/`valign` 会被平台白名单剥掉——垂直对齐只能靠内容等高

**执行者**：`dev-support/check-lesson-desc-align.py`（P-S 只读判据，落地 2026-11-30）
**证据**：2026-11-27 报障「两张二维码没对齐，上次修复一版没生效」。截图像素实测：左码
`x=[576,753]` w=178、y 起点 440；右码 w=179、y 起点 447 —— **宽度本就相等，偏差是右码整体下移 7px**。
根因是 `<td valign="top">` 被 jsoup `Safelist.relaxed` 剥掉（td 只留 `abbr/axis/colspan/rowspan/width`，
align 与 valign 都不在），默认 `vertical-align: middle` 下，两列说明文字行数不同（3 行 vs 2 行）
让内容各自垂直居中，图片起点自然错开。上一版（20261103）补的是 `td width`——那是**水平轴**的修法，
垂直轴从头到尾没被触及，所以「修了没生效」是修错轴，不是修复失效。
附带实测：`td width` 在 IDE 插件页的 Swing 渲染器里**跨 JDK 行为分裂**——JBR 25 正常、JDK 8 会把
右码整体挤出可视区，因此这个属性也不该再作为对齐手段。

**正例**：改成「单元格只放图片 + 说明文字移到表格外的独立段落」，两列内容同高，水平与垂直都自然对齐，
不依赖任何会被白名单剥掉的属性。改完用 IDE 自带 JBR 25 的 `JEditorPane + HTMLEditorKit` 渲染量尺寸收口。
**反例**：继续在 `<td>` 上叠 `align`/`valign`/`style` 试图对齐；或把「上次修过没效果」当成偶发、
照原样再试一遍同一修法。

**Seen 1× (2026-11-27)**

### L115 PSI `XmlText.text` 是源文本（实体原样），与 MyBatis 的 DOM 解码语义分叉

**执行者**：`XmlTextDecodeSinkGuardTest`（P-T convention 守卫，落地 2026-11-30）
**证据**：2026-11-27 用户报「XML 中转义符解析有问题」——`<sql id>` 片段预览的 SQL 里显示
`WHERE o.update_time &gt;= #{fromTime}`，真机执行必然语法错误。实测（`XmlDirectTextTest` 先红 5 例）：
`XmlText.text` 对 `&lt;`/`&gt;`/`&amp;`/`&apos;`/`&#62;`/`&#x3C;` 全部原样保留，只有 `&quot;` 被平台
提前解掉；`<![CDATA[ … ]]>` 也是带包裹的字面全文。mapper 语句链走 DOM（`SecureXml.parse`）本来就
正确，所以只有「直拼 PSI 文本」的链（`<sql id>` 等通用内嵌 SQL、hbm 命名查询、独立工作台）漏解码
（`b8e2fcfc7`）。

**正例**：从 PSI 取 XML 文本用于生成 SQL/表达式时按 XML 规则还原——五个标准实体 + 数字字符引用，
单趟扫描只解一次（`&amp;gt;` 仍是 `&gt;`），CDATA 段保持字面量。排查同类问题时以「产物里还有没有
`&gt;`」当判据，逐个入口区分「走 DOM」与「走 PSI 原文」。
**反例**：把 `&lt;`/`&gt;` 原样喂给复制/执行；或用顺序 `replace` 链解码——对 `&amp;gt;` 恰好正确，
但语义依赖替换顺序，表达不了「只解一次」。

**Seen 1× (2026-11-27)**

### L116 判定条件放宽时必须同步收窄「候选角色」，否则结构特征会把链上每个方法都认成起点

**执行者**：`WrapperFactoryRoleNarrowingGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：给「找 X」的函数放宽候选范围时，先写出**这个函数在做什么角色判定**，再问「新放进来的东西有没有
可能是别的角色」。`findWrapperFactoryCall` 找的是**链的起点**，而「返回 Wrapper」这个结构特征对链上
**每个**方法都成立（`eq` 返回 `LambdaQueryChainWrapper`）——只看结构特征，起点和中间节点就无法区分。

**证据**：2026-11-28 D264 集成期，`findWrapperFactoryCall` 被放宽成
`isWrapperFactoryCall(it) || isWrapperReturningToolCall(it)`，后者当时只有「不是工厂方法 + 返回类型是
Wrapper」两条。`ChainWrappers.lambdaQueryChain(m).eq(...).one()` 在 master 上绿了几百天，
集成后 `WHERE id = 1001` **整条消失**（`f058c285a` 引入；本日修复）。锚点位决定读数这点最迷惑人：
锚点落链首得到 `[eq]`，落 `eq`/`one` 得到 `[]`——**读数差异由锚点位置而非代码语义决定**，看到这个特征
就该怀疑角色判定错位，而不是去查条件解析。

**正例**：修法三条并列——名字白名单（条件/联表/结构/终结点集合）、qualifier 静态类型是 Wrapper 即判
链延续（自研链方法靠这条，名字挡不住）、剩下的才按返回类型判。
**反例**：给「找起点」加候选而不排除「链中间/末端」；或指望名字启发区分——自研链方法名千变万化。

**Seen 1× (2026-11-28)**

### L117 同一语义的「名字族规则」必须在收集侧与解析侧同源，不能一侧用后缀规则一侧枚举全名

**执行者**：`L117ConditionVariantSuffixParityPsiTest`（行为测试，收集侧与解析侧同源后缀），落地 2026-12-01
**规则**：解析侧对方法名做**规则化归一化**（`endsWith("IfExists")` → 剥后缀）时，收集侧的准入判定
必须用**同一条规则**，不能改成枚举基底名。两侧一旦一侧规则、一侧枚举，就永久存在「解析器认识、
收集器不认识」的方法名，表现为条件被静默剔除。

**证据**：2026-11-28 D264 集成，`QueryWrapperParser:141-143` 用
`endsWith("IfExists")/endsWith("IfNotEmpty")` 归一化变体名，而收集侧
`WrapperLocator.isPseudoConditionCall` 只枚举基底名（`eq`/`like`…）→ `eqIfExists(...)` /
`likeRightIfExists(...)` 被当伪条件剔掉，WHERE 里两条 `AND` 消失
（`SqlPreviewServiceOfficialApiTest.testOfficialApiApplyFuncAndIfExists`）。
同批次 `selectSub` 是另一形态：`MpjLambdaConverter` 明确处理它（结构方法），收集侧结构集合漏登。

**正例**：收集侧抽 `stripConditionVariantSuffix`，后缀集合与解析侧一致，并加
`variantSuffixDrift` 判定（`PsiConditionWhitelistCoverageGuardTest`）双向对账，配三态自证。
**反例**：在收集侧把变体名一个个枚举出来——每加一个变体就要两处改，必然再漏。

**Seen 1× (2026-11-28)**

### L118 代码形态推断必须落到可断言的量上才能定级；行为用例抓不住成本退化

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l118）
**证据**：第十二期性能复盘（`docs/调研报告/20261128-2250-插件IDEA性能影响深度分析-调研报告.md`）开工时
据代码形态判"两处快趟 P2"，**两处跑实测后全部推翻**：

- `CustomDaoHqlGutterLineMarkerProvider` 判 N×M 是**错的**。判据是"它没有 `nameIdentifier` 收敛"，
  但它的收敛方式是**把锚点定在调用表达式上**（`:64` `locate(grandParent)`，`grandParent` 是
  `PsiMethodCallExpression`），命中 `CustomDaoHqlLocator.locate:225` 的路径 1（精确匹配），
  不扫方法体。实测：`path1Runs=5 / path3Runs=0 / bodyScanCalls=0`；强制走路径 3 的对照是
  `path3Runs=1 / bodyScanCalls=55`（= 体内调用总数）。
- `HbmXmlEntityResolver` 判 P2（全项目扫描 + 逐文件建 PSI）也是**错的**。用真实 demo 工程
  （`cust-big-demo`，1240 个真实 mapper XML）三档实测：`0→15ms / 300→13ms / 1200→17ms`，
  **1200 个 XML 只比 0 个多 2ms**。两条机制被证伪：①`FileTypeIndex.getFiles(XML)` 是**索引查询
  不是扫盘**；②`.filter { endsWith(".hbm.xml") }` 在 `mapNotNull` **之前**，非 hbm 文件**根本不建
  PSI**（灌进去的 1200 个全被 filter 掉）。证据留档 `build/hbm-perf-proof.txt`。
- 同期两条索引断言也不准确：`SqlMapConfigAliasIndex` 其实是"先判类型再 findAll"，
  `SqlMapNamespaceIndex` 首行 `rootTagStart` 就是前置。

**反向验证还暴露第二层**：第一版 `CustomDaoHql` 取证用例只断言"marker 锚点是本调用点"这类**行为**，
把 provider 改坏（传 identifier 强制走路径 3）后**7 个行为用例全绿**——因为路径 3 最终也返回非 null，
marker 照样产出。最终靠给 `locate` 加 `internal` 计数缝才抓住：改坏后 `expected:<5> but was:<0>` 红。

**正例**：定级前先把"疑问"翻成**可断言量**（计数分账、三档规模墙钟），跑出读数再定 P 级。
实测成本比想象低——大工程读数用的是现成 demo + 测试框架内的 `System.nanoTime()`，
不需要 runIde、不需要 profiler，半小时内出结果。
**反例**：①看到"缺少某种收敛"就推"没有收敛"——收敛方式可能换了形态（锚点位置不同）；
②看到"全项目 XX 扫描"就推"扫盘成本"——平台索引查询与文件系统遍历差一个数量级；
③拿行为用例当性能守卫（对成本退化天然假绿）；④把「测试环境答不了」当结论——先想想有没有现成夹具；
⑤把 KDoc 里声称的守卫名当既有事实（本批 `SqlCompletionContributor` 声称的 `IS_PREVIEW_EDITOR`
守卫**全仓不存在**）。

**Seen 1× (2026-11-28)**

### L119 断言外部文件的物理行号 = 把「该文件下一次编辑」变成自己的红；CI 长期红要先怀疑夹具

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l119）
**规则**：测试引用仓外/同级仓的真实文件（demo 仓、示例工程、快照语料）时，**只能按语义定位，不能按行号**。
写死行号的断言在文件加一行注释后就失效，而失效形态是「CI 长期红、插件本身正常」——最容易被误判成产品缺陷。

**证据**：`DemoMpChainAnchorCensusTest` 写死「wrapper 声明行 36/49/104 必须有链锚点」，
`master` 上连续多轮 CI 红（`46159000531` / `46168274591` / `46171528651`）。
实测 demo 文件 `UserServiceImpl.java`：36 行确实是 `LambdaQueryWrapper<User> queryWrapper = new ...`，
但 **49 / 104 已是 KDoc 注释行**（`* 运行时仅非 null 字段生效。</p>`、`* ... exists / notExists 子查询`）——
demo 加过 D255 setEntity 用例段，把后续声明行整体下推了 9~11 行。
CI 报出的 `chainLines` 里 `53/65/79/94/108` 全在，**插件一直工作正常**。
诊断陷阱：这个红看上去像「锚点漏画了」，实际是测试在拿过期的行号当契约。

修法：从 PSI 取 `PsiLocalVariable`、按**声明类型含 `Wrapper`** 判定（`var` 才回退看初始化式），
再断言 `chainLines.containsAll(declLines)`。附带两个收益：断言强度从 3 行升到全部 13 行；
**必须同时补 `declVars.size >= 3` 防空绿**——PSI 取空时 `containsAll` 恒真。

**正例**：断言外部文件内容时先问「这个断言的判据是语义还是位置」。语义（方法名、调用数、图标分布）
不会漂；位置（行号、列号、偏移）必然漂。原写死行号可降级为 `println` 报告，用来显式暴露「demo 已漂多少」。
**反例**：①写死行号做断言；②CI 长期红就直接查插件源码——先确认「测试期望值还成不成立」；
③把 `grep "new"` 数出来的行当全集（`Wrappers.<User>lambdaQuery()` 这类工厂形态 `grep new` 取不到，PSI 能取到，
本案真实声明 13 条而非 grep 的 12 条）。

**Seen 1× (2026-11-29)**

### L120 多分支并行：语义修正在合并时被「搬运式重构」静默覆盖，而测试全绿

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l120）
**规则**：两条分支同时改同一段逻辑、其中一条把它**搬进新函数**时，Git 的自动合并会保留搬运结果、
丢掉另一条分支在原位置的语义修正——**而且两边的测试都会绿**（各自分支验过自己那份，合并后没人重跑）。
判据是「同一语义在两个分支上各有一次改动」，不是「有没有冲突标记」。处置：合并后**必读**被搬走的
那段逻辑，并跑合并态全量。

**证据**（T-EmitLossSweep，D289 × D293，2026-11-29）：
- D293 修 `LambdaUpdateConverter` / `UpdateJoinConverter` 的 `firstOrNull` → `lastOrNull`
  （MP 的 `last()` 是 `setStringValue` 覆盖语义，多次调用只有最后一次生效；取第一条会渲染
  **用户实际不执行的那条条件**——不是「少渲染」而是「渲染错内容」）。
- D289 同期把这两处逐字相同的判据抽成 `WrapperConverter.rawTailFragment`，函数体里仍是 `firstOrNull`。
- 两边各自绿（D293 的 `LastCallOverwriteSemanticsTest` 4 例、D289 的 11 例）。
- 合并时 Git 无冲突标记（改的是不同位置），自动合并结果 = `rawTailFragment` + `firstOrNull`
  → **D293 的语义修正被静默覆盖，缺陷复活，且全部测试仍然绿**。
- 主控手工把 `rawTailFragment` 的 `firstOrNull` 改成 `lastOrNull` 才救回。

**同轮第二例**（同类判据）：D291 把 `SelectStatement.fromSubQuery` 从 `Pair<String,String>` 扩成
`FromSubQuery` 三元组（带 `params`），D289 的测试仍按 `Pair` 构造 → 合并后 `compileTestKotlin` 失败。
这条是**编译期**暴露的，比上面那条好抓。

**正例**：合并后先 `compileTestKotlin`（抓类型契约），再跑合并态全包，再读一遍「被搬走的逻辑」。
**反例**：①看到「无冲突标记」就认为合并安全；②各分支绿 = 合并态绿；③只看冲突文件，
不看「A 搬走了 B 改过的那段」。本条与 L118（代码形态推断必须落在可断言量上）互补：
L118 讲「守卫要能断言」，本条讲「合并态要能重验」。

**Seen 1× (2026-11-29)**

### L121 CHANGELOG「提交即回填」在多路并行时漏账：合流批只记了被合并者带回的那几条

**执行者**：`dev-support/check-lesson-changelog-taskid.py`（P-S 只读判据，落地 2026-11-30）
**规则**：多路并行分支各自回填 CHANGELOG 时，**合并不会自动汇总**——`[Unreleased]` 段是同一块文本，
几路各写各的条目，Git 三方合并只能保住一条线上有的那些；某路只在**自己的分支**里写过 CHANGELOG
而该分支的提交没带它、或合并时以某一路为基线整体覆盖，那一整条就静默消失。
判据是「本轮到底改了几件用户可感的事」对账「`[Unreleased]` 里实际有几条」，不是「提交里有没有 CHANGELOG 改动」。

**证据**（T-EmitLossSweep，D289~D294，2026-11-29）：
- 六路全部是用户可感修复（`count()` 预览形状反向、实体更新 `last()` 兜底条件从未渲染、
  五处结构方法静默消失、条件族实参不可还原静默丢条件、`first` 片段丢失 + 多次 `last()` 渲染错内容、
  `selectAll(Class, alias)` 渲染成主表全列）。
- 合流后 `[Unreleased]/Fixed` 只有 **D289、D291 两条**（另 D284/D285/D286/D278/D264 是更早的存量条目）。
  **D290、D292、D293、D294 四条完全没落账**；D289、D290 两条还缺提交哈希。
- 全部测试绿、CI 绿、发行脚本也不会报——因为没有任何机械判据要求「提交里的修复编号 ⊆ CHANGELOG 条目」。

**正例**：收口最后一步固定做一次编号对账——`git log <base>..<tip>` 里出现的任务编号（`D\d{3}`）
逐个 grep `CHANGELOG.md`，缺的补、缺哈希的补；做在推送前而不是发行前（发行批只核对不补账）。
**反例**：①「每路都回填了 CHANGELOG」= 合流后 CHANGELOG 齐全；②CI 绿 = 账齐；
③把补账留到发行批（发行批已明确只核对不补账，会一路漏到用户看不到更新说明）。

**Seen 1× (2026-11-29)**

### L122 同一段纯逻辑在仓内复制成多份时，只改「主入口」等于没修

**执行者**：NamingStrategyTest
**规则**：动手修一个纯函数/小规则前，先 `grep` 它的**特征表达式**（不是函数名——复制粘贴版常改过名，
内联版根本没有名字）确认仓内有几份。多份并存时不要逐个改，抽成一处共享实现再让各入口调用；
排查表逐条给「已修 / 天然正确 / 必须不改 + 理由」三档结论，写进计划册。
复制粘贴的几份会各自演化，修一处漏 N 处是最常见的「修了还在」形态。

**证据**（T-GetterNamer，2026-11-29）：计划只点名 `ArgResolver.getterToProperty` 一处。
按 `startsWith("get")` 与 `replaceFirstChar { it.lowercaseChar() }` 两个特征 grep 后，
同一「getter 名 → 属性名」规则实际有 **5 处**：`ArgResolver`（主入口）、`WrapperLocator`（逐字复制，
连 KDoc 都抄了）、`ExpressionEvaluator`（内联）、`Ognl.firstPropName`、`Ognl.property` 求值分支（内联 ×2）。
只改主入口的话，`WrapperLocator` 的文本兜底路径仍产出 `uRL` 作为 `ColumnInfo.fieldName`，
与 resolve 成功路径（`URL`）不一致；OGNL 侧 `_parameter.getURL()` 仍取不到 `URL` 键。
另需区分「同形不同义」：`DeleteJoinConverter` / `MpjLambdaConverter` 等 10 余处也是
`replaceFirstChar`，但那是**类名 → 变量别名**，与属性名反解无关，必须不改。

**正例**：两路 grep 交叉枚举，逐条判语义域后落到计划册排查表；共享函数放 `util/NamingStrategy`
（既有命名策略对象，psi / xml 两个包都能 import）。
**反例**：①按计划只改点名的那个函数；②看到 10 余处 `replaceFirstChar` 就一把改（会把别名命名一起改坏）；
③只给主入口补测试（另 4 处无覆盖，下次仍会分叉）。

**Seen 1× (2026-11-29)**

### L123 跨 ORM 域借用命名策略：同一函数名背后是两个上游口径

**执行者**：`OrmNamingStrategyDomainGuardTest`（P-T convention 守卫，落地 2026-11-30）
**规则**：`NamingStrategy.toSnakeCase` 这类「看起来通用」的函数，在 MP 域对齐的是 MyBatis-Plus
`StringUtils.camelToUnderline`（每个非首位大写前插 `_`：`URL → u_r_l`），JPA 域该对齐的是 Hibernate
`CamelCaseToUnderscoresNamingStrategy`（只在「小写+大写+小写」夹心处插：`URL → url`）。同一实体字段在两个域
得到不同列名，借用错口径就是伪列。新域接入时先取证该 ORM 的上游实现，不要按「都是驼峰转下划线」直接复用。

**证据**（T-GetterNamer 第二轮，2026-11-29，`aaf0a118e`）：JPA 域 12 处列名/表名兜底全部调 `toSnakeCase`
（MP 口径），`URL` 字段无 `@Column` 时预览 `u_r_l`，而 Spring Boot 2.6.3 + Hibernate 5.6.4 的真实列名是 `url`
（hibernate-core 5.6.4/6.4.10/6.6.45/7.2.4 四版 + Boot 的 SpringPhysicalNamingStrategy 实跑同值）。
更隐蔽的是错误属性名让 `columnByField` 精确匹配落空后走的是本地兜底、绕开 `ColumnInfo`，数据源校正层
（`ColumnNameCalibrator`）没有介入点，所以是硬错而不是「猜错可救」。修法＝新增 `hibernateSnakeCase`
独立函数，两域各用各的。

**正例**：先跑 4 个 Hibernate 版本的实跑读数钉住 `URL / URLPath / urlPath / orderID / user2Name` 五个输入，
再逐个落点替换；`toSnakeCase` 原样不动（MP 域行为与 `station_i_d` 断言全部保留）。
**反例**：①把 `toSnakeCase` 直接改成 Hibernate 规则（改坏 MP 域 5 处行为与既有断言）；
②只改实体列名兜底、不改各 converter 的查不中兜底（同一实体两条路径给不同列名，比全错更隐蔽）。

**Seen 1× (2026-11-29)**

### L124 对侧 merge 还没提交时用 `git checkout --ours`，取到的是「合并前的那一版」——冲突保底并不保你刚合进来的改动

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l124）
**规则**：`git checkout --ours/--theirs <file>` 的语义是「从索引的 stage 2/3 取整文件」，而 stage 2 就是
**当前 HEAD 那一侧**。如果你正在解一个 merge 冲突、**还没 `git commit`** 就去做下一次 merge，
下一次 merge 的 `--ours` 拿到的是「上一个 merge 根本没发生」的版本——你刚合进来、刚解好的那一整批改动
会连同冲突一起被静默丢掉，而且**编译照样通过**（丢的是接线调用，不是签名）。

判据与做法：整文件覆盖前先 `git status` 看有没有 `MERGE_HEAD`/未提交的 merge；有就先 `git commit`。
要用某一侧的具体内容，`git show :2:<path>` / `git show :3:<path>` 分别取 ours/theirs 再 diff，
或者覆盖前 `cp` 一份备份。合并态收口必须比「编译通过」更硬：跑该改动**直接覆盖的测试类**。

**证据**（T-EmitLossResidual，2026-11-30）：D295 的 merge 冲突解完、尚未提交，我接着 merge D299 并对
`EasyQueryConverter` / `MdsConverter` / `QuerydslConverter` 三个文件用了 `git checkout --ours`。
`ours` 取到的是不含 D295 的版本——`withChainPlumbing`、`shouldRefuseConditionless`、`mergedChainWarning`、
`recordUnknown`、`FAMILY_LABEL` 全部消失。`compileKotlin` + `compileTestKotlin` 全绿，定向跑出
`OtherOrmWarningPlumbingTest` **6 条全红** 才暴露（离开模型字段、只比文案的用例一条都没抓到）。
从 `t-d295-plumbing` 取回实现重新接线才修好。

**正例**：每个 merge 解完冲突立刻 `git commit` 再动下一个；整文件覆盖前先打印
`git show :2:<path> | head` 确认那是你以为的版本。
**反例**：①「编译过了就说明合并没问题」；②把 `--ours` 当「保留我的版本」（它保的是 **HEAD**，不是工作区）；
③合并态只跑新增用例（接线丢失只会让已有用例红）。

**Seen 1× (2026-11-30)**

### L125 新增「拒绝产出/拦截」类闸门，必须同时枚举「应当放行的合法形态」，否则正常输入被挡掉而测试全绿

**执行者**：`L125ZeroConditionGateLegalFormsTest`（行为测试，拒绝闸门＋合法形态逐条放行），落地 2026-12-01
**规则**：闸门判据落地时，用例要成对——「该拒绝的形态必须拒绝」**和**「合法形态必须放行」。
拒绝类缺陷的表现是「预览一片空白 + 一句解释」，用户不会报 bug，测试也不会红（没有任何断言指向它），
所以只能靠在设计时把语义上的正常输入逐条列出来反证。判据越宽（「零条件 + 有留痕」这种只数数量的），
误伤面越大。另外：**侦察结论有时效性**——判据若在被合并进来的另一路分支里刚被改宽，先前判为
「不成立」的形态会随合并翻转，证伪要对着「合并后」的代码做，而不是对着侦察时的基线。

**证据**（T-EmitLossResidual 合并态，2026-11-30）：D295 的零条件闸门（`conditions.isEmpty() &&
unknownMethods.isNotEmpty()` → 拒绝产出）在 EasyQuery 侧的段级留痕判据过粗——「`where` 段存在但零产出
就记段名」把两种**合法零条件查询**打成「条件全丢」：`where(o -> {})`（空语句块，本来就是无过滤全表）与
`where(false, ...)`（布尔前缀静态 false，本段本就不生效）。计划册 §〇 恰好登记过 `where(o -> {})` 一条
并判「不成立」，因为侦察看的是夹具/基线形态，而 D295 分支的判据比侦察时更宽。
修法：零产出 **且** 解析期间零留痕 **且** lambda 体非空 **且** 布尔前缀不是静态 false，才补段级留痕；
两条 PSI 用例（`testEmptyWhereLambdaMustNotBeRefused` / `testUnrecognizedWhereBodyMustBeRefused`）钉两侧。

**正例**：闸门落地时列一张「合法输入表」（空 lambda / 静态 false 前缀 / 空链 / 只有结构段），逐条写放行用例。
**反例**：①只测「该拒绝的」——闸门过度收紧时零红；②照抄侦察期结论当永久事实。

**Seen 1× (2026-11-30)**

## 升级记录

| 日期 | 条目 | 去向 |
|---|---|---|
| 2026-10-23 | S1~S7（建账时把本仓已多日复发的既有纪律直接按机制升级入册） | `规范/编码与验收标准-规范.md` |
| 2026-10-24 | L3 改 State/守卫类必须跑 testFast 整桶（Seen 3×；当日证据 4bccd331 漏登→06fe3953 补登揭潜伏红灯） | 并入 `规范/编码与验收标准-规范.md` S3（建账时正文已在），账本活跃区改指针 |
| 2026-11-09 | L25 changeNotes 新块机器判据（评分句只留最新块 3×、本版块禁全角标点 1×） | 评分句半边升级 `规范/编码与验收标准-规范.md` **S11**；全角标点半边留活跃区继续累计 |

### L126 守卫的口径要以生产代码的实际契约为准，不能按「更严格更好」想象

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l126）
**证据**：T-TestGateGems（2026-10-24）W3 动作矩阵第一版断言「空上下文下 `isVisible == false`」，实测 3 个选中类动作本来就设计成**常驻可见、按上下文灰置**（`SelectedTableSqlTemplateAction.update` 只设 `isEnabled`）⇒ 假红；自证用例又因「共用同一 `AnActionEvent` + 复位写反」二次假红。改断 `isEnabled == false` 后转绿，摘掉 `isEnabled` 赋值反向恰红。
**正例**：先读被守卫代码的 `update()`/绘制方法体确认契约，再定断言；自证用例每条用独立夹具（事件/对象），别复用可变状态。
**反例**：「不可见比不可用更严格，所以断言可见性更保险」——严格不等于正确，契约不对就是假红。
**Seen 1× (2026-10-24)**

### L127 PowerShell 脚本必须存 UTF-8 BOM，否则 PS 5.1 按 ANSI 解码中文注释

**执行者**：dev-support/check-lesson-ps1-bom.py
**证据**：T-TestGateGems（2026-10-24）`gate-readout.ps1` 无 BOM 落盘，PS 5.1 解析报「Missing closing '}'」且行号指向 `switch` 行（真实原因是中文注释的字节被 ANSI 解码后引号错配）；仓内既有 `push-all.ps1`/`ci-verify.ps1` 均带 BOM。
**正例**：新建 `.ps1` 一律带 BOM；另注意 Git Bash 直调 `powershell -File` 会吞退出码，核验退出码须 `-Command "& '...ps1' ...; exit $LASTEXITCODE"`。
**Seen 1× (2026-10-24)**

### L128 多车道并行必须各用独立工作树；同树并行时共享文件只能有一个所有者

**执行者**：人评审（季度，见 docs/开发计划/20261130-2136-LESSONS执行者补齐-开发计划.md 附录B #l128）
**证据**：2026-11-30 夜，两条守卫车道同时改 `convention/LessonsSourceScanSupport.kt`，各自追加同名能力函数，后写者吞掉先写者；共享文件尾部被截断（正则字面量未闭合），`compileTestKotlin` 连红约 40 分钟，16 个新守卫全部无法验证，最后只能由主控重写该文件。
**正例**：派活单按 `AGENTS.md` 与 `docs/开发流程-派活与验收清单.md` §一 第 1 条给每条车道开独立工作树（`.worktrees/<名> -b t-<名>`），合并时才碰同一个树；确实必须同树并行时，把共享文件（扫描夹具 / 基类 / 元守卫登记表 / 计划册 / CHANGELOG）单独列成「单所有权」一项，非所有者只读，要改先落一句「我要动 X 文件」。**反例**：多条车道挤在同一个工作树里、只靠「文件不同」互相避让——2026-11-30 夜两次实证：① 两条守卫车道同改扫描夹具，编译红 40 分钟；② 同批另两条车道一个改 CHANGELOG、一个改 src/main，收口时差点把两笔不同目的的改动混进同一提交。

### L129 判据收窄/分档时，同一份输入在每一档必须给同一答案；行为不得由「环境恰好长什么样」决定

**执行者**：`EmbeddedValueObjectInJarTest`（行为测试：模块档三路 + 工程级回落 + 兄弟模块不外溢各一例），落地 2026-12-01
**证据**：同一族「嵌入列丢段前缀」四次复发，每笔都修好一处、另一处仍错：`a33466c90`（2026-10-13）首次落地 component-path 前缀，只覆盖工程级 `application*` 扫描；`6919d8ef8`（同日）为防兄弟模块外溢把范围收窄到实体所在模块的 `src/main/resources`，从此「模块已知」档只剩一条路；`1c8d149da` / `777e03162`（10-16）补「实体来自依赖 JAR」的工程级第二档（含源码词索引），但只对模块不可知生效；`b3970e1fb`（10-26）加宿主级联，仍走同一单路实现。四笔修的都是「实体在 jar / 配置在 yml」，**「实体有源码 + 配置写在代码里或 `bootstrap.yml`」这一格从没覆盖**。2026-12-01 用户第三次报同一现象（原话「依赖里的 @Embedded 读不到，之前修好了又出现」），实测（`5d8345032` / `6f999e291`）证明展平链一直正常、丢的是段前缀，根因正是模块档只扫 `application*`。更阴的是回退条件：模块**有没有** `src/main/resources` 目录会让行为在「模块档」与「工程级档」之间翻转——用户侧观感就是「时好时坏」。
**正例**：`HibernateNamingConfigProbe.componentPathHitSource` 把两档各自的命中路径收成一张显式清单（三路 × 两档，命中即返回来源档标签），用例按档逐条钉住——模块档三条路各一例 + 工程级回落一例 + 兄弟模块不外溢一例；反向验证三条各「恰 1 红」证明每条路都被单独守住（`EmbeddedValueObjectInJarTest` 9/0/0/0，嵌入簇 97/0/0/0）。**反例**：把「收窄」当纯性能优化来做——只改扫描范围、不回头核对「原来那档能看见的信号，新档还看得见吗」，于是同一份配置在不同工程布局下判出不同答案，而每一笔修复的定向用例都绿。
**Seen 4×（2026-10-13 / 2026-10-16 / 2026-10-26 / 2026-12-01）**——已按账本约定升级为 [S12](规范/编码与验收标准-规范.md#s12)，活跃区保留本条继续累计。

### L130 词索引/文件名白名单类判据，必须同时枚举「键的写法变体」与「文件名变体」

**执行者**：`EmbeddedValueObjectInJarTest`（`bootstrap.yml` 白名单用例）+ `EmbeddedColumnNamingHostCascadeTest`（缓存指纹立刻改判），落地 2026-12-01
**证据**：2026-12-01 `6f999e291`：模块档补了「配置键词索引」这条路之后，`bootstrap.yml` 里的 `spring.jpa.properties.hibernate.naming.implicit-strategy` 仍判不出——词索引按标识符切词，`implicit-strategy` 被切成 `implicit` + `strategy`，拿整串走 `processElementsWithWord` 永远 0 命中；而 `bootstrap.yml` 又不在 `application*` 文件名白名单里，两条路同时漏。定向用例实测恰 1 红才暴露（`EmbeddedValueObjectInJarTest.test实体源码_命名策略写在bootstrap_yml_应仍判出前缀`）。
**正例**：新增词索引前先问两句——「用户会怎么写这个键（下划线 / 连字符 / 点分）」「载体文件会叫什么名（`application*` / `bootstrap*` / 自定义）」；会切词的键要么换判据（读正文匹配值），要么把文件名白名单补齐。本次落地为 `CONFIG_FILE_PREFIXES = application + bootstrap`，并补一条钉住「新增 `bootstrap.yml` 不清缓存也立刻改判」的缓存指纹用例。**反例**：只按自己 fixture 里写的那一种形态验证——fixture 用下划线键、用户用连字符键，测试全绿而线上永远 miss。
**Seen 1×（2026-12-01）**

### L131 反向验证「短路某一路仍全绿」先怀疑夹具被旁路，别读成「这条机制冗余」

**执行者**：仅记性（待补）
**证据**：2026-12-01 本轮第一次做反向验证 A（短路模块档的源码词索引）时 9 例全绿；查夹具才发现配置类写的是 `props.put("hibernate.implicit_naming_strategy", …)`——**这个字符串本身就被同档的「配置键词索引」命中**，短路源码路后仍由另一条路满足，绿得毫无信息量。把夹具改成 API 形态（`configuration.setImplicitNamingStrategy(…INSTANCE)`，不含该字符串）后，短路源码路恰 1 红。
**正例**：反向验证前先问「我要短路的那条路，是不是这个夹具的唯一满足路径」；同族多路并集（多路扫描 / 多候选回落 / 多档降级）尤其要先查旁路。**反例**：把「短路后仍绿」当成「该修复多余、可以删」，删掉一条真实需要的路。
**Seen 2×（2026-12-01, 2026-12-07）**——与 [S2](规范/编码与验收标准-规范.md#s2) 互补：S2 管「摘了要红」，本条管「红的是不是你摘的那条」。**第二案 `7c7a76c33`**（D317 首次捕获轻提示）：反向摘掉「只弹一次」的置位行后 2 红，但验收条款②**点名**的「二次不弹」用例是绿的——它只断言纯函数 `shouldTip(alreadyShown = true)`，把「已弹过」这个结论当入参喂回去，根本不走置位路径；测试辅助函数还与被测函数同名（`shouldTip()` 包 `FirstCaptureSuccessTip.shouldTip`），「测到了」的错觉更难识破。同一判别动作换了个问法：**「我要摘的这条路，这个用例走不走得到」**——把结论当前提的用例，走不到。补端到端例（连捕两条、第二条不再领取，`3b62a7511`）后同刀 3 红。

### L132 验收沙盒的平台版本必须与报障平台同代；跨版本的线程/读动作断言测不出来

**执行者**：`FrameJumpNavigateGuardTest`（源码守卫：PSI 导航必须走 `navigatePsiUnderWriteIntent`，内部 `WriteIntentReadAction.run`），落地 2026-12-02
**证据**：2026-12-01 上一轮修复（`711b82911`）在 `-PgifRobotServer=true` 沙盒（**平台 2024.3.7.1**）里四帧全中、`idea.log` 干净，收口据此写了「沙盒已验证」；2026-12-02 用户日常 **IDEA 2026.3**（`IU-263.7307.200`）复验，同一批帧帧帧抛 `RuntimeExceptionWithAttachments: Read access is allowed from inside read-action only`——`idea.log` 里该断言 **78 次**、`Plugin to blame: MyBatis SQL Visualizer` **19 次**、栈直指 `FrameJumpAnchorKt.openFrameJump(FrameJumpAnchor.kt:314)` **22 次**，点击一律无反应。根因是 2026.x 的 `PsiElement.navigate` 内部多了一次 source-mirror 懒解析（`ClsMethodImpl.getSourceMirrorMethod` → erasure → `findClass`）需要读访问，而 `ThreadingAssertions` 的硬断言只在 2026.x 生效——旧平台**结构性地**测不出这条，绿读数与「能不能跳」零相关。
**正例**：验收前先把「沙盒平台版本 vs 报障平台版本」摆到台面上；不同代就必须在计划册与结论里写明「沙盒未能复现，终判来自用户真机」，不得用旧平台的绿充当验证；能换就换到同代（`-PgifRecord=true` → 2026.2.1），并先在 `idea.log` 里**确认断言能复现**，再谈修复有效。**反例**：把「沙盒四帧全中」当成「跨平台也成立」——线程/读动作/write-safe 这类**平台强加的时序契约**恰恰只在换代时收紧，旧平台的绿是零信息量的绿。
**Seen 1×（2026-12-02）**

### L133 跨平台引用平台 API 只能取「各代都在的交集重载」；改名后的旧名编译期绿、新平台运行期 NoSuchMethodError

**执行者**：`FrameJumpNavigateGuardTest` 规则五（出口必须出现 `WriteIntentReadAction.run(Runnable`，禁 `WriteIntentReadAction.run<`，附自证用例），落地 2026-12-02
**证据**：2026-12-02 修「逐帧跳转点击无反应」时，`navigatePsiUnderWriteIntent` 写成 `WriteIntentReadAction.run<RuntimeException> { … }`——本地编译基准 2024.3.7.1 有 `run(ThrowableRunnable)`，编译全绿、定向 46 例全绿、沙盒（2024.3）四帧全中；但用户 2026.3 平台 javap 实证该重载自 2026.2 已改名 `runThrowable`，编译产物 `invokestatic …run:(Lcom/intellij/util/ThrowableRunnable;)V` 在 2026.3 运行期必 `NoSuchMethodError`，被 `catch (Throwable)` 兜成「只打开文件不落方法」的静默降级。旁证：修复前 `./gradlew runIde -PgifRecord=true`（平台 2026.2.1）连 `:compileKotlin` 都失败。同仓 `execute/DataSourceSelector.kt` 的重载选型注记早有此条（262 改 `computeThrowable` / `runThrowable`），本轮未照办。
**正例**：引用平台 API 前先问「这个重载在**报障平台**上叫什么」——低版本编译基准只能证明「旧平台有」，不能证明「新平台还有」。拿不准就 `javap` 报障版本 distro 的 jar（`lib/intellij.platform.core.jar` 之类）核对方法表，只引用各代交集；对只差名字的重载改用 `Runnable`/`Computable` 这类稳定形态。守卫侧钉「源码里必须出现交集形态」，因为这类错**本地一切绿、只有真机/新平台编译才炸**。
**Seen 1×（2026-12-02）**——与 L132 同族：L132 管「沙盒平台不同代测不出断言」，本条管「编译基准不同代看不出重载改名」。

### L134 「把解析挪到后台」管不住平台 API 内部的那一跳：`navigate()` 自己会查索引，EDT 上必被判慢操作

**执行者**：`FrameJumpNavigateGuardTest` 规则六（`resolveFrameTargetUnderRead` 必须调 `warmNavigationElement`），落地 2026-12-02
**证据**：2026-12-02 10:51 用户沙盒复验「跳转正常但 IDE 报错」。日志 `Slow operations are prohibited on EDT` + `Plugin to blame: MyBatis SQL Visualizer`，栈顶 `FileBasedIndexImpl.ensureUpToDate ← StubTreeLoaderImpl.readFromVFile ← PsiJavaFileBaseImpl.getClasses ← ClsClassImpl.getSourceMirrorClass ← ClsMethodImpl.getNavigationElement ← EditSourceUtil.canNavigate ← PsiElementBase.navigate ← navigatePsiUnderWriteIntent`。上一轮已把**我们自己的** `findClass` 挪进后台读动作，但 `navigate()` 内部还会取一次 `getNavigationElement()`——对 jar 内 `.class` 要加载源码文件 stub、访问索引，这一步不受我们的后台化影响。
**正例**：凡是「后台解析 + 回 EDT 执行」的改造，要问一句「回 EDT 调的那个平台 API 自己会不会再解析/查索引」。会的话就在后台把它需要的结果**预热**（本例 `navigationElement`，走 `PsiDependentCache`：后台取一次即缓存，EDT 命中缓存不碰索引），并把预热点写进静态守卫——否则现象是「功能对了，但 IDE 一直报错、锅记在我们插件头上」。
**Seen 1×（2026-12-02）**——与 L132/L133 同族：L132 管沙盒平台不同代、L133 管重载改名，本条管「平台 API 内部还有一跳我们看不见的解析」。

### L135 进程被杀会把「反向注入」留在盘上：盘上的红不是缺陷，是未还原的验证态

**执行者**：人工评审（收工前 `grep -rn "REVERSE-\|if (true) return" src/main` 必须零命中；反向注入一律带 `// REVERSE-N` 标记并在同一条命令里成对还原）
**证据**：2026-12-02 11:00 应用重启杀掉子代理，`OracleLimitShapeProbe.resolve` 里残留 `if (true) return OracleLimitShape.UNKNOWN // REVERSE-2`——反向验证 ② 的注入本身。复跑时表现为 **8 条红**（FETCH 档回落、探测档 `expected:<H5> but was:<null>`），差点被当成新缺陷去改实现；逐条比对失败消息特征后才认出是同一注入的特征签名。摘掉该行即 23/0。
**正例**：看到「一组红同时出现在互不相关的断言上、且都是『该生效的没生效』形态」时，先 grep 注入标记，再怀疑产品。
**反例**：把「红」直接当缺陷、按失败消息去改实现——那会把验证探针当成 bug 修，越修越远。
**Seen 1×（2026-12-02）**

### L136 `gradle --tests` 只认类名，不认文件名：按 `.kt` 文件名写会静默匹配零个类

**执行者**：`MechanismReplacementParallelSweepGuardTest` 同族纪律 + 人工评审（写 `--tests` 前先 `grep -h "^class " <file>` 核真实类名）
**证据**：2026-12-02 收口轮，`WriteLimitD305Test.kt` 里实际声明的是 `UpdateLimitGeneratorD305Test` / `UpdateTailLimitWrapperD305Test` / `UpdateLimitImpactD305Test` / `MdsWriteLimitD305Test` 四个类。按文件名写 `--tests "…WriteLimitD305Test"` 时**不报错**（其它 include 命中就不算失败），该族四条用例根本没跑——而 D305 族正好覆盖本轮改过的 UPDATE/DELETE 尾段，差点漏成真空档。
**正例**：`--tests` 一律按 `class` 声明名写；多类同文件时逐条列全，或跑完核对 `build/test-results/test/*.xml` 的类数是否等于预期。
**Seen 1×（2026-12-02）**

### L137 冷工作树跑 Heavy 平台用例：要么卡索引、要么卡 `prepareTestSandbox` 拷 jar

**执行者**：人工评审（Heavy 桶一律在主仓跑；工作树只跑 Light 桶）
**证据**：2026-12-02 同一天踩到两种形态——① `.worktrees/` 里 `waitUntilIndexesAreReady` 空转 14 分钟无进展（两次）；② `prepareTestSandbox` 拷 `database-lab/vendor/drivers/panweidb-jdbc-2.0.0.jar` 失败，随后测试 JVM 异常退出（`EXIT=127`）。同一批用例在主仓 1m58s 跑完（26 例 / skipped 0）。
**正例**：Heavy 验证＝把改动放进主仓跑、跑完立刻还原，并留 `git status` 干净的证据。**2026-12-03 修订**：放进主仓的方式改为 `git merge` 分支（不是 `cp` 文件），理由见 L138。
**Seen 1×（2026-12-02）**

### L138 验证分支改动要「合并」，不要「拷文件进主仓」：拷贝会静默覆盖主仓其它改动，也验不出合并冲突

**执行者**：人工评审（任何跨分支验证：`git merge --no-ff <branch>` 到临时分支或在主仓直接合，跑完用 `git reset --hard` 回到起点；禁止 `cp` 生产文件进主仓）
**证据**：2026-12-03 11:00 用户指出——子代理验证 UI-1203-03 修复时把工作树三个源文件 `cp` 进主仓跑测试。这种做法的两个盲区：① 主仓若同时有别的分支改动落在同名文件上，`cp` 会**整文件覆盖**，别人的改动静默消失（`git status` 也看不出差异来源）；② 拷贝绕过了合并，**冲突、上下文不兼容、编译不通过**这类只有真合并才暴露的问题全被跳过——测出来的绿不能代表「这个分支合进 master 是好的」。
**正例**：验证 = `git merge --no-ff <branch>`（或在临时分支上合），跑测试，然后 `git reset --hard <起点>` 还原；既有 L137「Heavy 在主仓跑」仍然成立，但**进主仓的方式是合并，不是复制**。
**反例**：`cp .worktrees/x/src/.../*.kt src/.../` → 跑绿 → `git checkout --` 还原。绿是绿的，但它证明的是「这些文件拼起来能编译」，不是「这个分支能合」。
**Seen 1×（2026-12-03）**——与 L137 互补：L137 管「在哪跑」，本条管「怎么把改动放进那个地方」。

### L139 回退合流后不清 `build/classes`：增量编译残留让整族用例 `NoSuchMethodError`，看起来像代码坏了

**执行者**：人工评审（`git revert -m 1 <merge>` 之后，若被回退的提交动过**公开签名/默认参数**，先 `rm -rf build/classes/kotlin/{main,test}` 再跑测）
**证据**：2026-12-03 12:00 回退 `t-shell-embed`（它给 `EntityFieldCollector.collectColumns` 加了带默认值的第二参数）后跑 `JpaInheritanceMatrixJarTest`：**8 例 7 红**，全是 `NoSuchMethodError: collectColumns$default(...)`。代码已经回到单参数版本，但 `build/classes` 里残留着按双参数编译的调用方，Gradle 增量编译没有把它们全部重编。清掉 `build/classes/kotlin/{main,test}` 重跑即 **8/0/0/0**。
**正例**：回退涉及签名变化的合流后，把「清 classes → 重编 → 复跑」当作回退流程的一部分，并把读数写进回执；否则会把编译残留误判成回退不干净，甚至去改本来正确的代码。
**反例**：看到 `NoSuchMethodError` 就去翻生产代码找「谁调了旧签名」——那是编译产物的问题，源码里根本没有那个调用点。
**Seen 1×（2026-12-03）**——与 L138 同族：都属「跨分支操作留下的状态」类坑。

### L140 冷沙盒里 Heavy 测试先超时再「假红」：索引扫描读 `plugins-test` 里的 jar 被 VfsRootAccess 拦下，`setUp()` 里放行来不及

**执行者**：人工评审（在工作树冷沙箱里跑 Heavy 用例时，第一条症状固定是 `AssertionError: Indexing timeout`）
**证据**：2026-12-03 13:30 `EmbeddedShellParentTest` 在工作树冷沙箱每条都红，单例耗时 606s。`idea.log` 实证真因：初始扫描去读 `<sandbox>/plugins-test/<plugin>/lib/*.jar` 抛 `VfsRootAccessNotAllowedError` → 扫描任务判失败 → 索引永不 ready。把放行写进 `setUp()` 无效（建工程时扫描已排上队列），改成 **测试类 companion `init`（类加载即执行）调用 `VfsRootAccess.allowRootAccess`**，路径用 `PathManager.getPluginsPath()` 并上溯 `.intellijPlatform/sandbox` 兜底，之后扫描 `Task finished` 正常收尾，test1 从 607s/红降到 14s/绿。
**正例**：Heavy 用例第一次跑就 `Indexing timeout` 时，先看 `idea.log` 有没有 `VfsRootAccessNotAllowedError`，再决定是夹具问题还是代码问题；放行必须早于工程创建（`init`/`BeforeClass` 都太晚）。
**反例**：把 `Indexing timeout` 当成「索引慢」去加超时或 `Thread.sleep` —— 扫描任务已经判失败，等多久都不会 ready。
**Seen 1×（2026-12-03）**——与 L129（模块有无 `src/main/resources` 导致行为翻转）同属「环境态决定读数」。

### L141 换共享夹具后的跑测面要按「谁 import 了夹具」圈，不能按文件名前缀圈

**执行者**：人工评审（改动 `src/test/resources/fixtures/**` 后确认回归面时）
**证据**：2026-12-03 把 `jpa-jar-model-lib-1.0.0.jar` 从 13,598 B 换成 15,256 B（`WmsInventoryQty` 的父类多了 `packQty`，类型 `Long`→`Double`）后，只跑了 `JpaJar*` + `JpaInheritanceMatrixJarTest` + `PinTest`，本地 38/0 全绿——但 master 推上去 CI `test (5)` 红：`EntityResolverJpaMetadataTest.test7_父类在jar上的Column读得到`，期望 `[id, base_qty, box_no_v2, extra_flag]`，实际 `[id, pack_qty, base_qty, box_no_v2, extra_flag]`。该测试**也 import 同一个夹具**（`JpaJarFixture`），但类名不带 `JpaJar` 前缀，被漏掉。另一同类风险件：`ReverseLookupJpaTableTest`（同样 import `JpaJarFixture`）。
**正例**：改夹具后先 `git grep -l "JpaJarFixture" -- src/test`（或 grep 夹具文件名），把**所有使用者**列出来当回归面，而不是按 `JpaJar*` 通配。
**反例**：把「子代理说跑了 jar 全族」当成覆盖证明——它跑的是我圈定的那批，圈子本身缺了东西。
**Seen 1×（2026-12-03）**——与 L139/L140 同族：都属「验证面圈错」。

### L142 判「引擎活着没」不能按进程名猜：磐维的二进制叫 `panweidb`，不叫 `gaussdb`

**执行者**：人工评审（远程排障、准备 `gs_ctl start` 之前）
**证据**：2026-12-03 处理夜间方言腿 `Connection refused` 时，在 `panweidb-ora` 容器里跑 `pgrep -c gaussdb` 得 0，据此判定「引擎已死」，删了 `postmaster.pid` 准备重启——结果引擎其实活得好好的（进程名是 `/database/panweidb/app/bin/panweidb`，PID 190，已跑 16 天），删掉 pid 文件后 `gs_ctl status` 反而变成 `no server running`，管理命令全部失效，只能 `kill -TERM` 做一次干净重启把 pid 补回来（重启后 `select 1` 正常、外部端口 26101 通）。
**正例**：判引擎存活用**三选一都可证伪**的方式——① `gs_ctl status -D <datadir>`（读 pid 文件，最权威）；② 容器内到引擎端口的 TCP 连接（`/dev/tcp/127.0.0.1/<port>`）；③ 按**引擎二进制名** `pgrep -x panweidb`（磐维）/`pgrep -x gaussdb`（GaussDB）/`pgrep -x vastbase`（海量），**逐产品名不同**。
**反例**：拿 `pgrep gaussdb` 在磐维容器里查存活；名字对不上就得出「引擎死了」，进而删 pid 文件、跑 `gs_ctl start`——把好好的实例弄成管理面失效。
**Seen 1×（2026-12-03）**——与 L140/L141 同族：都是「判据选错，读数骗人」。

### L143 可选依赖描述文件的语言 ID 必须与宿主插件自身注册口径逐字符一致：Kotlin 是小写 `kotlin`，不能凭直觉大写

**执行者**：人工评审（新增/修改 `META-INF/*optional*.xml` 或任何 `codeInsight.lineMarkerProvider` 等按 `language` 分发的注册时，逐字符对照宿主插件自己的 `plugin.xml`；Kotlin 侧期望值一律写小写 `kotlin`）
**证据**：2026-12-05 真机 IDEA 2026.3 / `2026.12.5-beta.1`：`kotlin-optional.xml` 两条注册写 `language="Kotlin"`（大写 K），Kotlin 插件自身注册一律小写 `kotlin`，平台语言 ID 大小写敏感 ⇒ 描述文件已加载、jar 内 class 齐全、Java 侧 `WmsQueryService.java:20` 紫色预览图标正常，但 `CustomDaoHqlPreviewFixture.kt:29/35` 与逐字复刻的 `DaoQueryProbe.kt:3` **零图标**。两道门禁同时空绿：①定向测试直接 `new Provider()` 绕过平台 EP（T-LineMarkerRegistrationGuard 实证：整段删注册仍全绿）；②注册门 `LineMarkerProviderRegistrationTest` 的表与 `CustomDaoHqlKotlinGutterLineMarkerProviderTest` 的特化断言都把期望值也写成 `"Kotlin"`，与错误 xml 自对账。修复后正向两测试类 **12 tests / 0 failures**；把 xml 改回大写即 **12 tests / 3 failed**（主门禁、特化断言、新反向判据各红）；还原后 **12/0** 复绿（读数见 `docs/开发计划/20261205-1235-T-KotlinLineMarkerLanguageId-可选描述文件language大小写致真机零图标-开发计划.md` §四）。
**正例**：注册门期望值抄宿主插件口径的小写 `kotlin`；再配一条「同一真实文件按大写 `Kotlin` 核对必须恰报 1 条」的可证伪反例（`LineMarkerRegistrationCensus.problems`），让「门禁用错字面量自对账」和「内核退化成大小写不敏感」两种复发都必红。
**反例**：`language="Kotlin"`（大写 K）＋门禁也写 `expected="Kotlin"` → 真机零图标而 CI 全绿；或把内核改成 `equalsIgnoreCase` 来「兼容」两种写法——真机只认小写，放宽判据等于把缺陷合法化。
**Seen 1×（2026-12-05）**——与 T-LineMarkerRegistrationGuard 的「裸测空绿」同族：那次缺的是注册门禁，这次是门禁本身期望值选错；两层叠加才让 P0 穿过全量门禁。

### L144 同一能力的多个入口（gutter / 光标）必须各自对齐语言与 PSI 承载，修一个不等于全修

**执行者**：人工评审（任何「某语言没有预览」的报障，先按「入口 × 语言」逐格列表取证，再动手；只凭「该能力已修过」结案属误判）
**证据**：2026-12-05 真机 IDEA 2026.3 / `2026.12.5-beta.2`：`CustomDaoHqlPreviewFixture.kt` 的 `commonDao.findByQuery("FROM KOrder …")` **gutter 图标已正常**（beta.2 把 `kotlin-optional.xml` 的 `language` 改成小写 `kotlin` 后 `CustomDaoHqlKotlinGutterLineMarkerProvider` 才被回调），但同一行按 Alt+Shift+Ctrl+C / 右键 Convert To SQL 仍报「未在光标处找到可预览的 SQL 源」。根因：光标入口 `ConvertToSqlAction.tryHqlFallback:407-428` 的自定义 DAO HQL 分支只调 **Java** 版 `CustomDaoHqlLocator.locate(PsiMethodCallExpression)`，Kotlin 的 `KtCallExpression` 永远进不去；gutter 侧却走 Kotlin PSI 版 `CustomDaoHqlKotlinLocator`。两条入口的语言/PSI 承载从未对齐，修 gutter 那一格不会自动照亮光标这一格。修复后定向 **6 tests / 0 failures**；把光标侧认领判据改成恒 false → **6 tests / 2 failures**（两个 Kotlin 正例恰红、反例与守卫仍绿）；还原复绿，beta.2 两个 gutter 测试类 **12/0** 零回归。
**正例**：报障进来先列「入口（gutter / 光标 / MCP / 右键）× 语言（Java / Kotlin）」覆盖表逐格取证；光标侧补纯文本兜底 `KtDaoHqlTextDetector`（只按扩展名 + 源码文本，零 Kotlin PSI），在主 Action 无条件加载的红线下守好加载边界，并为每条入口各配正例、反例与接线守卫。
**反例**：拿「beta.2 已修 Kotlin 自定义 DAO HQL」当全量结案证据——真机图标亮了就声称光标也好了；或为省事在主 `plugin.xml` 加载的类里直接 import `CustomDaoHqlKotlinLocator` / `org.jetbrains.kotlin.psi.*`，Kotlin 插件缺席时 `NoClassDefFoundError`。
**Seen 1×（2026-12-05）**——与 L143 同族：L143 是「注册门禁用错字面量自对账」，本条是「同一能力只修了一个入口」；两者都属「证据面偏窄 ⇒ 真机半可用而 CI 全绿」。

### L145 LineMarker 的 hover 锚点与 click 锚点可能是不同 PSI 节点形态：navigate handler 必须形态归一，不能只接 leaf

**执行者**：人工评审（任何 `LineMarkerProvider` 的 `GutterIconNavigationHandler.navigate`，先核对 hover 收集锚点与 click 分发锚点是否同一形态；只测「直接 new provider + 手动传 hover leaf」不算覆盖点击）
**证据**：2026-12-05 真机 IDEA 2026.3 / `2026.12.5-beta.3`：`DaoQueryProbe.kt:3` 的 `commonDao.findByQuery("FROM WmsInventory w WHERE w.boxNo = :boxNo")` 紫色图标与 tooltip 正常（hover 认领成功），单击却整行高亮、**无预览无通知**；同句 Find Action「Convert to SQL」能弹预览（`KtDaoHqlTextDetector` 正常）。代码侧 `getLineMarkerInfo` 用 IDENTIFIER leaf 认领，而 `navigate` 只调 `CustomDaoHqlKotlinLocator.callExpressionOf(elt)`（要求 `elt.parent is KtNameReferenceExpression` 且 `call.calleeExpression === ref`），形态不符就静默 `return`。修复后定向 **9 tests / 0 failures**（leaf / `KtNameReferenceExpression` / `KtCallExpression` / 字符串 leaf 四形态归一，非 HQL 与 lambda 反例零认领）；把归一临时改回只接 leaf 的原版 → **9 tests / 1 failure**（恰为新增的四形态用例红，反例仍绿）；还原复绿；三个回归类同轮 **20 tests / 0 failures**。读数见 `docs/开发计划/20261205-1455-T-KotlinGutterIconClick-图标点击navigate锚点形态与hover不一致-开发计划.md` §五。
**正例**：navigate 侧做**形态归一**——`KtCallExpression` 直接用、方法名引用取 parent call、IDENTIFIER leaf 走原 `callExpressionOf`、都不命中则向上最多找 2 个调用祖先（零 resolve、零全文件扫），每个候选都用既有 `locateCall` 校验；归一失败走既有空结果轻通知，不静默 `return`。测试必须同时喂 hover leaf 与 click 可能的其它形态，并配反例防空绿。
**反例**：只把 hover leaf 的形态写死在 `navigate` 里（「hover 能出图标，点击自然拿到同一节点」的想当然），或为兼容任意形态放宽成全文件找 call——前者真机静默无反应，后者触发性能红线并可能认领到别的调用。
**Seen 1×（2026-12-05）**——与 L144 同族：L144 是「同一能力只修了一个入口」，本条是「同一入口只覆盖了一个回调阶段」；证据面都停在「图标出来了」，漏了用户真正点的那一步。

### L146 判「handler 有没有被调用」不能用日志里的 handler 类名/方法名计数：体内没 LOG 时恒 0，调试 `java.lang.Throwable` 堆栈里的 `at ...Class.method$lambda$N(...)` 行又会被 grep 误计成调用

**执行者**：人工评审（任何「点击/快捷键是否进到 handler」的判定，先打**对称探针**再读日志；`grep -c 'SomeHandler.navigate' idea.log` 得到的 0 一律不作「未被调用」的证据）
**证据**：2026-12-05 真机 IDEA 2026.3 / `2026.12.5-beta.4` 排查 T-KotlinGutterLocateMisuse 时，`grep -c 'CustomDaoHqlKotlinNavigationHandler.navigate' idea.log` 读到 **0 次**、同轮 Java 侧 `CustomDaoHqlGutterNavigationHandler.navigate` 读到 **7 次**，据此断言「Kotlin 侧点击不分派 / SmartPointer 失效」，并据此立项 `docs/开发计划/20261205-1610-T-KotlinGutterPointerInvalid-...-开发计划.md`。两条读数全是假读数：①`CustomDaoHqlKotlinNavigationHandler` 与 `CustomDaoHqlGutterNavigationHandler` 两个 handler 主体都**没有任何 LOG 语句**，类名在日志里出现的期望次数本来就是 0；②那 7 次是真机里插件自发打印的调试堆栈 `java.lang.Throwable: createEditor path`，格式为 `at ...CustomDaoHqlGutterNavigationHandler.navigate$lambda$1(...)`，紧跟在 `[T-PreviewFast] request→dialog: 688ms` / `[M36] createEditor: len=153` 之后——是**成功链路**的副产品，被 `grep` 当成了「调用次数」。结论被整体推翻后改写对称探针重测（`SmartPointerProbeTest` 另证 leaf 指针在三种文档改动后仍有效），才定位到真因是 `locate`/`locateCall` 入参语义混用（见 L147）。整条误判链含 5 环，全过程见 `docs/经验总结/20261205-1710-Kotlin-gutter点击弹未找到SQL源-经验总结.md`。
**正例**：用**对称探针**判「有没有进到 handler」——在认领处（`getLineMarkerInfo` 命中分支）打一条 INFO `claim hit: …`，在 handler 入口（`navigate` 第一行）打一条 INFO `navigate hit: eltClass=… valid=… text=…`，点击一次后对照**两条**读数：只有 `claim hit` 无 `navigate hit` 才是「handler 没被调用」；两条都有就在 handler 体内继续打 `detail:` 与结果读数（本次即 `detail: parentClass=KtNameReferenceExpression … locateCall=true` + `preview: info=false`）。探针用完按取证版移除，不留常驻日志。
**反例**：`grep -c '<handler 类名>.navigate' idea.log` 读到 0 就宣布「未被调用 / 指针失效」，再顺着这个结论去改 marker 构造——本次照此连做两轮方案、连派两个子智能体（均 Generation stopped），白耗约 30 分钟；同期另一条同族误判是把调试堆栈里的 `at ...navigate$lambda$1` 当成 `navigate` 真被调用。
**Seen 1×（2026-12-05）**——与 L140/L141/L142 同族：都是「判据选错，读数骗人」；本条特殊在**读数为 0 也有信息量假象**（没日志的代码 grep 恒 0）。

### L147 `CustomDaoHqlKotlinLocator.locate(anchor)` 与 `locateCall(call)` 入参语义不同，勿混用：`locate` 面向方法名 leaf，传 `KtCallExpression` 恒返回 null

**执行者**：人工评审（任何调用 `CustomDaoHqlKotlinLocator` 的新入口，先看手上是**锚点 leaf** 还是**调用表达式**；`locate` 只接 leaf，`locateCall` 只接 `KtCallExpression`）
**证据**：2026-12-05 真机 IDEA 2026.3 / `2026.12.5-beta.4`，T-KotlinGutterLocateMisuse：`CustomDaoHqlKotlinGutterLineMarkerProvider.kt:75` 的 `navigate` 里写的是 `CustomDaoHqlKotlinLocator.locate(call)`，而 `call` 是归一后的 `KtCallExpression`。`locate`（`CustomDaoHqlKotlinLocator.kt:72`）的第一句就是 `callExpressionOf(anchor)`，后者（同文件 `:91`）要求 `anchor.parent is KtNameReferenceExpression` 且 `ref.parent as? KtCallExpression`、`call.calleeExpression === ref`；`dao.findByQuery(...)` 的树形是 `KtDotQualifiedExpression(receiver=KtNameReferenceExpression(dao), selector=KtCallExpression(callee=findByQuery))`，故 `KtCallExpression.parent` 是 `KtDotQualifiedExpression`，归一必然落空 ⇒ `locate` 返回 null ⇒ `navigate` 走 `showResult(project, null)` ⇒ 用户看到「未在关联处找到可预览的 SQL 源」。真机探针读数：`navigate hit: eltClass=LeafPsiElement valid=true text=findByQuery` / `detail: parentClass=KtNameReferenceExpression parentText=findByQuery callExprOf=KtCallExpression call=true locateCall=true` / `preview: info=false`——即**分派、形态归一、leaf 指针全部正常，只有最后取信息那一步用错入口**。修复＝改走 `locateCall(call)` 并抽成 companion `internal fun previewInfoFor(call: KtCallExpression)` 供 handler 与测试共用（`CustomDaoHqlKotlinGutterLineMarkerProvider.kt:110`）。三读数：正向 `CustomDaoHqlKotlinGutterLineMarkerProviderTest` **12 tests / 0 failures**；反向把 `previewInfoFor` 改回 `locate(call)` 恰 **1 red**（`testKotlin_navigate取info_previewInfoFor必须能从调用表达式取到HQL`，其余 11 条仍绿——证明该用例真接生产实现、没被同义重写旁路）；还原后 **12/0** 复绿，四类回归同轮全绿。
**正例**：手上有 `KtCallExpression` 就用 `locateCall`（零归一、直接 `locateFromCall`）；手上是 gutter 回调的 leaf 才用 `locate`。反向验证要点：把**生产实现**改错、让门禁直接调用生产实现（`internal fun previewInfoFor`）必须恰红一条——若测试在自己的文件里内联一份 `locateCall`，handler 改错也照样绿。
**反例**：`locate(call)`——名字像「定位这个 call」，实际入参语义是「方法名 leaf」，`KtCallExpression.parent` 不是 `KtNameReferenceExpression`，恒 null；且失败形态是**静默 null → 轻通知**，不打异常、不留红，看起来像「认领没命中」，很容易被误诊成点击链路没启动（本次第一诊断就是如此，见 L146）。
**Seen 1×（2026-12-05）**——与 L145 同族：L145 是「形态没归一」，本条是「归一之后又把结果喂给了只吃 leaf 的入口」；两处都在 navigate 这一段，说明该段每个函数都要按入参语义逐个对齐。

### L148 `GlobalSearchScope.allScope` 不认识模块依赖关系，零候选拓宽会把毫无依赖关系的模块里的同名类端上来当候选

**执行者**：人工评审（任何用宽度 scope 兜底查类的路径——`allScope` / `ProjectFileIndex` 全量遍历——采用结果前必须再判一次「与宿主有无 classpath 关系」）
**证据**：2026-12-05 真机 `2026.12.5-beta.4`，T-EntityNameAmbiguityQuickFix：`EntityClassResolver` 的 W3「零候选拓宽」（`:113-146`）在宿主模块 `mybatis-plus-kotlin-demo` 内 0 命中后放宽到 `allScope`，把 `code-naming-embedded-demo` 与 `jpa-jar-model-lib` 两个模块的同名 `WmsInventory` 一起端上来 ⇒ 判歧义 ⇒ SQL 降级 `FROM unknown_table w`。而宿主模块的 `pom.xml` **不依赖这两个模块**，二者与运行期 classpath 毫无关系——它们不是「看不见的正确答案」，是同名巧合。真机诊断行：`entity-ambiguity[0] ... module=code-naming-embedded-demo` / `[1] ... module=jpa-jar-model-lib`。修复＝拓宽准入加 `isDependencyRelated`（宿主→候选 或 候选→宿主任一方向，复用 `preferDependentModule` 的 `depsCache` 写法）；无关者不采用，关系不明（宿主模块不可知 / 候选模块不可知）一律不收（收缩方向安全）。三读数：正向 `ShadowEntityResolveTest` 8 tests / 0 failures；反向把准入改成恒放行 ⇒ **1 red**（`testUnrelatedModulesAreNotWidenedIntoAmbiguity`）；还原复绿 + 五类回归全绿。
**正例**：宽度 scope 的命中只能当**线索**，采用前按「宿主模块 ↔ 候选模块是否互为依赖」再筛一遍；W3 的原始正例天然满足——「宿主在 lib、影子实体在下游 demo」必存在 demo→lib 的反向依赖。
**反例**：只看 `allScope` 命中数就判歧义。`allScope` 只是「项目里所有类」，不含任何 classpath 语义；把它当可见性用，会把「这个类根本没被依赖」包装成「有两个候选，你选一个」——诱导用户猜，而插件带执行入口，猜错即静默打错表。
**Seen 1×（2026-12-05）**——与 L147 同一单的不同层：L147 是「拿到 call 后用错入口」，本条是「拿到候选后没验关系」；共同点是**上游给的集合不能直接当结论用**。


### L149 有意留的守卫尾巴必须登记成「CI 能抓到的待办」：只在特定环境才真跑的守卫（文档站在场 / 真库在场）在 CI 上是绿跳，遗留项只在本机显形、长期无人收

**执行者**：人工评审（任何「改守卫会红所以先不动」的决议，当轮必须回答三件事：这个守卫在 CI 上**真跑还是绿跳**？尾巴登记在哪里、由谁在什么触发条件下收？收的时候订正成什么判据？答不出触发条件就不要留尾巴——要么同轮订正，要么把守卫改成对旧新两种口径都成立）
**证据**：2026-12-05 本机跑 `DialectDocTableGuardTest`（文档站方言表 vs `Dialect` 实现一致性守卫）9 例 **2 红**：`方言 oracle 文档声明 ROWNUM_UNSUPPORTED，实现实际为 OFFSET_FETCH`。成因是三方不同步——代码 `a6f51e580`（T-OracleLimitShape 第二步，12-02）已让 Oracle 分页按环境分档（已知 Hibernate 5.x 或已知 Oracle ≤11g → ROWNUM 包装）；文档站中英 `wrapper-preview.md` 的 Oracle 行 12-02 13:05 就改成了「按 Hibernate 版本分档」但**只在工作区、没提交**；守卫则是原计划册 §7.3.6 遗留项 1 白纸黑字留的尾巴：「本轮**不动**该守卫（改分类会把既有断言变成红，属改判据凑绿），待文档站该行改成『按 Hibernate 版本分档』时一并订正 KDoc 口径」。三步的最后一步一直没人收：`docsRoot()` 在兄弟目录不在场时显式绿跳，**CI runner 上没有文档站**，所以三天里 CI 全绿、没人知道这条守卫已经与实现脱节；文档草稿也因为是未提交改动，只在那一台机器的工作区里存在。
**正例**：收口时**调判据不调灵敏度**（T-DialectDocGuardTiering）——归类器新增「分档」族（`ROWNUM` 与 `FETCH` 同在**且**带分档措辞），Oracle 的实现族改为把 5 个代表性档位直接喂**生产判据** `OracleLimitShape.usesRownumWrapper` 求值（不在测试里内联复述「5.x→ROWNUM」）；旧灵敏度一条不丢：无条件 ROWNUM 仍红（S1）、只写 `OFFSET…FETCH` 判「未分档」且给出由生产判据现算的口径（S3）。反向验证四轮全中：文档退旧版 ⇒ 2 红、拆分档判定 ⇒ 3 红、生产判据恒 false / 恒 true ⇒ 各 4 红（**双向**证明守卫真在调生产实现——内联复述的假守卫在 R3 下不会动）。
**反例**：①「改守卫会红所以先不动」却只把尾巴写进计划册的一段话里——计划册不是 CI，没人会在「文档站那一行改了」的时刻被提醒；② 修复时把 `PAGINATION_ROWNUM` 一删了之、让文档写什么都算对——那是拿灵敏度换绿；③ 让 `docsRoot()` 找不到就 `assumeTrue` 静默跳过而不 `println` 跳过原因——连「今天到底跑没跑」都读不出来。
**Seen 1×（2026-12-05）**——与 L144 同族（都是「覆盖面有一个洞」）：L144 是同一能力漏了一个入口，本条是同一守卫漏了一个环境。可迁移的判别动作：`grep -rn "MPV_DOCS_ROOT\|兄弟目录\|不在场.*跳过\|环境不满足.*跳过" src/test` 把「条件绿跳」的守卫列出来，逐个确认它们的触发条件在 CI 上成立，不成立的必须有登记在案的补偿手段（nightly 腿 / 本机发版前门禁 / `releaseGate`）。

### L150 「CI 传了某任务的排除参数」≠「该任务在跑」：判断 CI 是否覆盖某任务，看调用的任务名在依赖图里能否到达它，不看参数传没传、诊断步骤扫没扫它的结果目录

**执行者**：人工评审（任何「CI 覆盖了 X 吗」的判断，三步取证，缺一不可：① 在 workflow 里找到**实际调用的 gradle 任务名**（叶子名，不是聚合名）；② 在构建脚本里顺着 `dependsOn` 从该叶子往下走，确认能否到达 X；③ 找到 X **真跑过**的证据——逐例读数（tests > 0）或结果 XML 的 mtime。参数、注释、诊断步骤的扫描路径一概不算证据）
**证据**：2026-12-05 T-CiAgentTestWiring。`build.gradle.kts:318` 把 `:sql-visualizer-agent:test` 只挂在**聚合任务** `testShards` 上；而 `push-test.yml` 的 test job 调的是**分片叶子** `:testShard${{ matrix.shard }}`（依赖只有 `verifyDemoFixture` + `testShardStagger`），任务图到不了 agent 测试。但同一条命令里传了 `-PagentTestExclude=…AttachPoolWarmGateTest`、`失败诊断输出` 步骤也扫 `sub-projects/sql-visualizer-agent/build/test-results`——三样东西摆在一起，任何人读 workflow 都会得出「agent 测试在跑、只是剔了一格」的结论。实际是：排除参数在 `sub-projects/sql-visualizer-agent/build.gradle.kts:249` 被消费，但**只在 agent 的 `test` 任务进图时才会配置那段**，任务不在图里参数就落空；诊断步骤扫一个不存在的目录，被 `-ErrorAction SilentlyContinue` 吞掉，不报错。后果：T-PortWindow（`2a5963346`）新增的 `WsSenderLoopPortWindowTest` 5 例合入后推送轮全绿，零执行。**取证时还发现立项判断本身也踩了同一个坑的反面**：立项说「三条工作流都没跑」，现场核对后只有 push-test 真断——nightly 的 `extras` 在跑（只是没传排除参数），build-plugin 的 `agenttest` job 早已接好（T-SyncK2JMaster180，还有 `CiWorkflowCoverageGuardTest` 钉着）；「没跑」的印象来自只看了 push-test 一条。
**正例**：读数即证据——修法是给三条工作流各加一步「agent 腿逐例读数 + 防空跑断言」：从结果 XML 数出 `files/tests/skipped/failures/errors` 打进日志，并硬断言 `tests > 0` **且** 哨兵类 `WsSenderLoopPortWindowTest` 的结果文件存在，否则 `throw`。本机同口径实测 `files=56 tests=316 skipped=0 failures=0 errors=0`（327 减去剔除的 11 例）；反向四场景（空目录 / gradle 步骤没执行 / 有 XML 缺哨兵 / `tests=0`）全部 exit 1。判断「某任务在 CI 上跑没跑」时，直接去日志里搜这一行读数，没有这行就当没跑。附带的两个实现教训：① 断言要用 `throw`——裸 `Write-Error` 在 `shell: pwsh` 下**退出码是 0**（实测），步骤照样绿；② 读数步骤用 `!cancelled()` 不用 `always()`，后者在 job 被取消时会在被腰斩的工作区上报出误导性的「一例没跑」。
**反例**：①「命令里带了 `-PxxxExclude`，说明 xxx 在跑」——参数是声明，不是执行；②「诊断步骤扫了它的结果目录，说明有人在等它的结果」——扫描路径不报错只说明 `-ErrorAction SilentlyContinue` 生效；③「CI 绿了，所以新加的用例通过了」——任务不在图里时，加多少用例都是绿；④ 只读一条 workflow 就下「全仓都没跑」的结论——与 ①②③ 是同一个毛病：拿间接信号当直接证据，只是方向相反。
**Seen 1×（2026-12-05）**——与 L149 同族（都是「覆盖面有一个洞，且洞是静默的」）：L149 是守卫在 CI 环境上绿跳，本条是任务根本没进任务图；两条的补偿手段是同一个——把「真跑了」做成 CI 日志里的硬读数。可迁移的判别动作：`grep -rn "dependsOn" build.gradle.kts buildSrc/src/main/kotlin | grep <任务名>` 看它挂在聚合还是叶子上，再对照 workflow 里 `run:` 实际写的任务名。

### L151 改了守卫测试类，验证不能只点名跑被改的那个类：必须连「盯守卫类的元守卫」和该腿的全桶一起跑，否则新增的判定函数漏登记只能等 CI 来报

**执行者**：人工评审（任何给 `src/test` 下 `*GuardTest` / `*MetaGuardTest` 类新增、改名或改动「类级返回 `List<String>` / `List<XxxSite>` / `Boolean`」函数的改动，本地验证清单固定三项：① 被改类本身；② `GuardSelfTestCoverageMetaGuardTest`（守卫覆盖率登记表，判据 7 连类级 `Boolean` 返回函数都算判定面）；③ 该 CI 腿的全桶——推送轮 `fast` 腿跑的就是整个 `testFast`，不是你点名的那几个类）
**证据**：2026-12-05 T-DialectDocGuardTiering：给 `DialectDocTableGuardTest` 新增 `private fun isVersionTiered(uppercased: String): Boolean`（分档写法谓词），本机验证做了正向 12/0/0 + 反向 R1/R2/R3a/R3b 四轮 + `sql.*` 707 例，全部通过；合入 master 推送后推送轮 `47536646631` 的 `fast (1)` 腿红，其余 7 腿绿——失败信息逐字：`已登记守卫类里存在未逐条登记的 Boolean 判定函数（形态谓词脱离覆盖率约束……）：sql/verify/DialectDocTableGuardTest.kt:133 isVersionTiered(): Boolean`。即元守卫 `GuardSelfTestCoverageMetaGuardTest` 早就钉着「守卫类里的判定函数必须逐条登记」，而整个验证过程里没有一步跑过它——`--tests` 只写被改类，等于让被改的类自己给自己作证。
**正例**：改动触及守卫类 → 本地至少跑 `./gradlew testFast --tests "<被改类>" --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"`，推送前再跑一遍不带 `--tests` 的 `testFast` 全桶（约 5 分钟，比等一轮 11 分钟的 CI 才发现红要便宜）。登记时按**真实形态**选 `FnKind`：被已登记函数转发调用的谓词登记为 `HELPER` 并给 `via = listOf("<调用它的已登记函数>")`（`via` 是机器可校验的指称物——元守卫会校验被引用函数存在且函数体真的引用本函数，不是给人看的备注）；只有真返回违规集合的才登记 `VIOLATIONS`。
**反例**：① `--tests` 只写被改的守卫类，绿了就推——守卫类自己绿不代表它合规，合规由另一个类裁定；② 为了让元守卫过而把新谓词登记成 `VIOLATIONS` 或塞一个空 `exempt`——那是拿登记表的语义换绿，下一次有人按登记表找判定内核时会被误导；③ 发现 CI 红就直接 `gh run rerun --failed` 当 flaky 处理——元守卫的红是确定性的，重跑多少次都红。
**Seen 1×（2026-12-05）**——与 L150 同族（都是「证据面选错」）：L150 是拿「参数传了」当「任务跑了」，本条是拿「被改类绿了」当「改动合规」；共同点是**判定者与被判定者不能是同一个东西**。

### L152 测试里的 object 级静态缝（`xxxOverrideForTest`）必须成对复位，索引就绪等待必须贴在「所有夹具落盘之后」的解析点：分片成员顺序不确定，泄漏一次就串到同 JVM 的下一个用例

**执行者**：人工评审（新增/改动任一带 `internal var xxxOverrideForTest` 之类 object 级静态缝的测试类，或断言 `FileTypeIndex` / `DumbService` 结果的用例时逐条对照）＋ `IbatisNavigationLineMarkerProvidersTest` / `MapperNavigationLineMarkerProvidersTest` 的 `tearDown` 复位、`McpSourceLocatorRenderAtLineTest.render()` 的 `IndexingTestUtil.waitUntilIndexesAreReady`
**规则**：① object 级静态查询钩子（`IbatisXmlStatementTargets.lookupOverrideForTest` 等）在用例里被赋值后，`tearDown` 必须**显式置 null**——只 reset 缓存 / perf log 不算复位，钩子仍在，同 JVM 里后续任何用例都会走到它返回的固定值；② 依赖索引就绪的断言，`waitUntilIndexesAreReady` 要放在**所有夹具文件写完（磁盘 write + refresh VFS）之后**、真正解析调用之前；放在早先的夹具 helper（如 `addSqlMap`）里会被随后的 `writeMapper` 触发的新一轮异步索引绕过，等待等于白等。
**证据**：2026-12-06 刷新分片权重画像后，`McpSourceLocatorRenderAtLineTest` 被装进分片 1，CI 连红（`47611215188` 首跑+重跑、`47615158909`），均卡在同一断言 `[SOURCE_NOT_FOUND] iBatis statement "User.selectById" was not found in any <sqlMap>`；而用**完全相同的分片 1 成员**在本地跑 `BUILD SUCCESSFUL`（本机多核、顺序不同，竞态不显形）。命中两条隔离缺陷：`IbatisNavigationLineMarkerProvidersTest` 在用例内把 `IbatisXmlStatementTargets.lookupOverrideForTest` 设成 `Unknown`/`Absent`，`tearDown` 只 resetPerfLog / 清缓存、**未复位钩子**，同 JVM 后续用例恒读到「不存在」；`McpSourceLocatorRenderAtLineTest` 的 `waitUntilIndexesAreReady` 最初放在 `addSqlMap()`（早于 `writeMapper` 写 `.java` 触发的第二轮异步索引）无效，挪到 `render()` 前才生效。修复 `b7b4b9041`，CI `47617786273` 全绿。
**正例**：静态缝「设了就在 `tearDown` 置 null」（`L76PositiveCacheEvictionTest` 的 setUp/tearDown 双向清零就是正确样板）；索引等待贴着解析点、在所有写入之后；竞态类红用「同分片成员本地复跑 + CI 复跑」双向取证，不用本地绿推断 CI 绿。
**反例**：① `tearDown` 只 `resetXxxCacheForTest()` / `resetPerfLogForTest()`，以为「清了缓存就干净」，漏掉 override 钩子本身；② 把就绪等待塞进夹具创建 helper——helper 之后还有 `writeMapper` 会再触发索引，等待被绕过；③ 用「本地全量绿」宣布修复（竞态只在 2 核慢 runner 显形，本地快跑天然不触发）。
**Seen 1×（2026-12-06）**——与 L76（三态 `Found/Absent/Unknown` 不许塌缩）同源：本条是**测试侧**的同族事故，生产侧 `Unknown` 已区分，但测试把 `Unknown`（暂时查不了）当成了 `Absent`（确定没有）。

### L153 「重跑失败类」这类安全网，判据不是「我传了 `--tests`」：Gradle 的 `--tests` 与任务自身的 `filter{includeTestsMatching}` 是**交集**，而分片/划桶计划会吃掉上一轮的结果当权重——两者叠加就是「列了 119 个 pattern 却零匹配」

**执行者**：人工评审（任何「重跑 / 定向重跑」的安全网，上线前必须回答三件事：① 被重跑的那个任务**自身**有没有 `filter { includeTestsMatching(...) }`？有则 `--tests` 是交集不是并集，失败类只要不在任务自身的 include 里就恒报 `No tests found`；② 那个任务的**配置期输入**里有没有「上一轮产物」（时长权重、历史账本、缓存样本）？有则重跑前必须先回到与首轮同态，否则计划本身就是另一份；③ 重跑会不会清掉首轮的证据（结果 XML、报告）？会则先备份到一个不参与①②的位置）
**证据**：2026-12-06 T-GradleRetryScopedRerun。`dev-support/ci/run-gradle-retry.ps1` 在 2026-11-25（`fbe0ce7aa`）加了「测试红只重跑失败类一次」的安全网（第 198–213 行），上线后**两次真实测试红都没跑成**——run #153 的 `test (1)`、run #179 的 `test (3)` 都报 `No tests found`、6–7 秒退出，把登记在册的 `AlreadyDisposedException` flake 直接升级成发行失败、要人工重跑整轮。根因三层叠加：① 第 206 行的重跑复用首轮完整的 `$argList`（`:testShardN` + 全部 `-P`），再追加 `--tests`；而分片任务的 `filter { shardAssignment[idx].forEach { includeTestsMatching(it) } }`（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts`）与命令行 `--tests` 在 Gradle 里是**两套 pattern 取 AND**（报错里列出的 119 个 = 分片计划 116 + 命令行 3，看着像一个池子其实是交集）；② 分片计划在重跑的**配置期被整体重算**——`durationWeights` 默认从 `build/test-results/{test,testShard1..N}` 读上一轮 XML 的 `@time` 当权重，首轮刚落地的 XML 就成了本地样本，LPT 装箱整体漂移（本地确定性复现：116 类里只有 **32 个**与原 shard3 重叠），失败类于是多半被分到别的片；③ 交集为空后 `No tests found` 在**执行期**抛出，而 Gradle 已先清掉该任务的 stale output ⇒ 首轮结果 XML 归零，诊断步骤与 artifact 双双只剩空壳。**「冷态成功 / 热态失败」正是这条链的指纹**：冷态（无 `build/test-results`）时权重只剩入库画像 `dev-support/test-shard-weights.tsv`，装箱与首轮逐位一致 ⇒ 失败类仍在原片 ⇒ 交集非空 ⇒ `BUILD SUCCESSFUL in 32s`；热态同一条命令 `BUILD FAILED in 16s`、`No tests found`、XML 归零。同一机制本仓早有实证但没被连起来：`docs/memory-archive/methodology/project-test-conventions.md:119`（O-71，2026-09-23）「`testFast` 与 `--tests` 组合恒报 `No tests found`（划桶 include 与命令行 filter 合并后为空）」。
**正例**：修法三件一起做——① 重跑前清 `build/test-results`，把重跑拉回**冷态**（冷态装箱与首轮逐位一致，这正是本地 32s/16s 差异的来源）；② 清之前先提失败类、再**备份**首轮 XML 到 `$env:RUNNER_TEMP` 这类**不在项目目录下、不进权重扫描范围**的位置；③ 重跑写回任务自己的输出目录，与备份物理隔离，诊断步骤与 artifact 改成「先读备份（首轮原始失败）、再读当前（重跑）」两段并列。顺序是硬约束：**先提失败类 → 再备份 → 再清盘 → 再重跑**。附带定例：这类安全网的 `-SelfTest` 必须把「热态 + 失败类重跑」钉成用例（备份后清盘仍能从备份扫出失败类），否则热态这条分支永远只在 CI 上被走到。
**反例**：①「命令里传了 `--tests`，它就只跑那几个类」——Gradle 侧是交集，任务自身 filter 不含它时一个都跑不了；②「重跑失败 ⇒ 测试真的红了」——`No tests found` 是过滤器没匹配上，不是断言失败，把这个退出码当红读会得出完全错误的归因（真红与零匹配都是非 0）；③「重跑顺手把结果目录刷新一遍也无所谓」——它清掉的正是首轮唯一的证据，诊断步骤和 artifact 同时变空壳，于是「重跑没跑成」这件事连痕迹都不留；④ 只在冷态做本地验证就宣布修好——冷态能过恰恰是缺陷不显形的那个状态。
**Seen 1×（2026-12-06）**——与 L101 同族（都是「重试包装的判据选错了观测面」）：L101 是拿跨尝试累积的日志当「本次尝试的日志」，本条是拿「命令行传了 filter」当「filter 生效了」。可迁移的判别动作：任何给 gradle 任务加 `--tests` 的脚本，先 `grep -n "includeTestsMatching\|filter {" <该任务的注册处>` 确认交集面，再 `grep -n "build/test-results\|weightRoot" <构造脚本>` 确认配置期是否吃上一轮产物。

### L154 「省一次实例化 / 省一趟重算」类性能券，先沿**真实触发时序**核对那条昂贵路径会不会被走到；复刻生产逻辑的探针，先拿生产的已知样本对答案再读数

**执行者**：人工评审（任何以「避免实例化 / 避免重算 / 缩短扫描」为收益的性能券，立项与实施两道关都问这两句）＋ 计划册「待验证前提」段（实施者先证伪再动手）
**规则**：① 收益断言若是「每拍 / 每趟都会触发一次昂贵动作」，先把该动作的**全部触发点**与**时序**列出来——上游已在同一入口无条件付过，下游改成懒取就是零收益，哪怕只看被改的那个函数时「确实少了一次实例化」；② 探针 / 独立复刻的读数，先喂一份**生产既有用例已断言过结果的样本**对答案，答得上再读性能数——复刻体自己坏掉时，读数会指向「生产有缺陷」。
**证据**：T-PerfSweep35（2026-12-07）两条。① 券04（`ee62b3971`）：计划断言「诊断拍每拍 `AgentManager.getInstance`，首拍即实例化项目级服务，增强捕获从未用过也照付」；实施时核对调用链——`SqlLogManager.startCapture()` / `stopCapture()` 两态都**先于**诊断拍无条件取同一服务，而诊断拍只在捕捉期间跑 ⇒ 首拍时服务必然已建，`getServiceIfCreated` 恒返回同一实例，改动零性能收益（保留为防御性对齐，计划册 §六 如实降级）。同一份计划册此前已有两次前提被实测推翻（券00 的 N×M、券01 的全项目扫描），本期 05a「头部截断零语义风险」又被探针证伪（根标签排在 16KB 之后即丢 namespace 键）。② 券05 取证探针首版经 shell heredoc 落盘，正则转义被折坏，读出「现行全文实现返回 null」——与生产既有用例 `MapperXmlLocatorTest.testF1三撇_头扫内核_属性序与引号形态` 的断言相反；拿该样本对答案才发现是探针坏、不是生产坏。
**正例**：先 `grep` 全部触发点并排出时序再定收益；探针先过「已知样本对答案」这一关；前提倒了就在计划册登记「不实施 / 零收益」。**反例**：只读被改的那个函数就断言「每拍都在实例化」；拿没对过答案的复刻探针读数去推翻生产用例；为了把券做完而给零收益改动报性能收益。
**Seen 1×（2026-12-07）**——与 L64 同族（都先问「这条链路实际怎么走」）：L64 问「这条链路自己会不会改 PSI」，本条问「这条昂贵路径到底会不会被走到」。
### L155 两侧各自「钉自己字面量」的测试加起来不等于跨侧守卫：协议键集合这类跨侧契约，守卫必须用一侧的真实产物喂另一侧的真实解析器，并且「认得」是行为与源码的合取

**执行者**：写协议类守卫的人（任一侧新增/改名/删除键时）；评审者（看到「两侧各有测试」时追问一句：哪个测试同时读到了两侧的真实产物？答不出就是各钉一侧）。

**规则**：写侧（IDE 插件拼参数串）与读侧（agent 解析参数串）各有一个测试各钉自己那一侧的字面量，**不构成守卫**——任一侧改名，两侧测试全绿，而运行期读侧对未知键静默忽略。跨侧守卫只有一个成立形态：守卫里**同时**取到两侧的真实产物（写侧解析真实模板源文本并实例化、读侧调真实解析器二进制），逐键断言「值真的被读进去了」（探针值取非缺省，读不进去才露馅）；「读侧认得一个键」必须是**行为 ∧ 源码**的合取——只看行为，读侧源码改了而二进制还是旧的时候看不出来；只看源码，是文本比对不是运行期事实。自证用例必须喂同一判据函数坏样本并断言**点名了哪个键**。

**证据**：2026-12-07 T-AgentProtoGuard B1。`AgentProtocol.agentArgs`（写侧）与 `AgentArgs.parse`（读侧）三键 `port`/`logLevel`/`stackFrames` 此前只有 `PremainInjectionTest:103`（写侧字面量）与 `AgentArgsTest`（读侧常量，`stackFrames` 键零断言）各钉一侧。新增 `AgentArgsParityTest`（`4470d6fa5`）后反向验证：读侧 `stackFrames`→`frames`，`tests=6 failures=3`，主断言点名「stackFrames 不认得」+「frames 幽灵键」；写侧 `logLevel`→`level`，`tests=6 failures=2`，点名「level 不认得」+「logLevel 幽灵键」；两侧分别 `git checkout --` 还原后重跑 `tests=6 failures=0`。

**正例**：自证用例用**固定参考样本**而不是实时读真实源码（`fadc4d719`）——首轮反向验证读数 4 红，两个自证用例的「恰 N 处」被真实源码的漂移连带污染，自证①本应只报注入的 `frames`，却同时报了真实漂移的 `stackFrames`，排障时分不清哪条是真实漂移、哪条是自证注入。解耦后同一变异读数 3 红，自证只指向自己注入的坏键。

**反例**：①「两侧都编译通过、都有测试」当作协议没漂移；②守卫在测试里复述一份期望键清单再去比对——那是第三份字面量，不是读任一侧的真实产物；③锚点找不到时 `assumeTrue` 跳过或返回空集合——守卫失去目标站点却照样绿（L149 同族），本例锚点丢失一律硬失败；④预期读数想当然——「写侧删 port 恰 1 处」实际是 2 处（必填键缺失 + 幽灵键，同一个键同时触发两条判据），跑出来才知道。

**Seen 1×（2026-12-07）**——与 L149 同族（覆盖面有一个洞）：L149 是同一守卫漏了一个环境，本条是两侧守卫各漏了对侧。可迁移的判别动作：`grep -rnE '"[a-zA-Z]+"\.equals\(' sub-projects/*/src/main` 列出解析器的键分支，再找写侧的拼装点，确认至少有一个测试同时触达两者。

### L156 持久化组件的「内存态」与「落盘」是两个观测面：验「写进去了」必须走正常退出再读文件，强杀收尾只能证明内存

**执行者**：人工评审（任何 `PersistentStateComponent` / `options/*.xml` 相关改动的真机验收）＋ 验收表里把「内存态」「落盘」拆成两行取数（样板：`docs/开发计划/20261209-1320-T-ChannelBridge-内测渠道接收市场更新-开发计划.md` §13.5 的 A1）

**规则**：平台的设置类组件是内存对象 + 退出时刷盘。判据写「文件里是 X」时，取数路径必须是**正常退出**（关窗口 / Alt+F4，让平台走 saveSettings）；用 `Stop-Process -Force`、任务管理器结束进程这类方式收尾，读到的永远是**上一次**落盘值，它证明不了本次写入。反过来，「内存态已写入」也有价值（日志里的 `Applied(…)` / `set: …`），但要单独记一行，不能和落盘混成一条判据。

**证据**：2026-12-09 T-ChannelBridge 验证更新来源迁移。14:23 与 14:32 两轮日志都读到 `PluginUpdateSourceSync - plugin update source set: https://plugins.jetbrains.com/pluginManager` 与 `Applied(host=…)`，但两轮都以强杀收尾，`options/pluginUpdateSources.xml` 里条目仍是 Gitee——当时据此怀疑「迁移只在内存生效、根本没写进去」，还手工改了 XML 让环境看起来对。改用 Alt+F4 正常退出后，文件在 `15:20:22` 被重写，条目变成 `host="https://plugins.jetbrains.com/pluginManager"`，A1 的落盘一半才真正闭合。

**正例**：验收表把「内存态」与「落盘」拆成两行分别取数；强杀只用来快速看日志，不用来断言持久化；手工改过的值单独标注，绝不当作迁移证据。

**反例**：① 拿强杀后的文件内容断言「没写进去」，回头去改代码修一个不存在的 bug；② 手工改 XML 让环境「看起来对」，然后把这份手工值当成迁移生效的证据；③ 反过来，只验内存态就宣布持久化没问题。

**Seen 1×（2026-12-09）**——与 L64 同族（都先问「这条链路实际怎么走」）：L64 问「链路会不会改 PSI」，本条问「这条写入到底什么时候落到磁盘」。

### L157 沙盒隔离：`-Didea.config.path` 只隔离 config —— `bin/idea.properties` 里写死的 system/plugins 路径会让插件仍从真实目录加载

**执行者**：人工评审（任何「起一个干净沙盒 IDE 验插件」的方案）＋ 用 `IDEA_PROPERTIES` 同时覆盖四路径的启动方式

**规则**：IDEA 的四个路径（config / system / plugins / log）各自有属性键，`bin/idea.properties` 里如果已经写死了其中某几个，命令行 `-D` 未必能覆盖它（该文件在启动早期被读，写法与版本有关）。判「隔离成功」的判据不是「插件没加载」，而是**四个路径都指向临时目录且目录真的被创建/写入**——插件没加载可能只是版本不兼容，那是另一种事故。

**证据**：2026-12-09 T-ChannelBridge 想用 `-Didea.config.path` 起一个隔离沙盒验迁移，实测该安装的 `bin/idea.properties` 把 `idea.system.path` / `idea.plugins.path` 写成了全局路径，插件仍从 `%APPDATA%\JetBrains\IntelliJIdea2026.3\plugins` 加载——沙盒里跑的其实是真机插件，读数与真机同源。

**正例**：准备一份临时 `idea.properties`，用 `IDEA_PROPERTIES` 指过去，同时覆盖 `idea.config.path` / `idea.system.path` / `idea.plugins.path` / `idea.log.path`；启动后先看日志里这四个路径，确认全部落在临时目录，再谈验证结论。

**反例**：① 只给 `-Didea.config.path` 就当沙盒，结果测的是真机环境；② 看到「插件没加载」就以为隔离成功——那多半是版本不兼容；③ 隔离失败后仍把沙盒读数写进验收表。

**Seen 1×（2026-12-09）**——与 L149 同族（覆盖面有一个洞）：L149 是守卫漏了一个环境，本条是「隔离」漏了三个路径。

### L158 改 data class / 构造参数后，Kotlin 增量编译可能不重编依赖它的测试类——表现是一批 `NoSuchMethodError`，不是回归

**执行者**：`./gradlew test` 取读数前（本次改动动过 `PluginSettings.State` 这类构造参数时）先 `rm -rf build/classes/kotlin/test build/tmp/compileTestKotlin`；评审时看到「整批同一异常 + 行号集中在类顶部」按本条处理

**规则**：Kotlin 增量编译的依赖跟踪在「主源码改了构造签名、测试源码没动」时可能漏重编测试类，旧 class 里还是旧签名的 `invoke`/`copy` 调用，运行期抛 `NoSuchMethodError`。判据：**一批用例同时红、异常类型全是 `NoSuchMethodError`/`NoClassDefFoundError`、栈顶行号指向测试类顶部或构造调用**——这形态是陈旧类，不是断言失败。处置是清测试类重编再读，不要先动代码。

**证据**：2026-12-09 T-ChannelBridge T4 修订，删掉 `PluginSettings.State.marketplaceProbeEnabled` 后跑 `PluginSettingsPersistenceTest` 等 20 条全红，全是 `java.lang.NoSuchMethodError at PluginSettingsPersistenceTest.kt:18`；`rm -rf build/classes/kotlin/test build/tmp/compileTestKotlin` 后同一命令 314 tests / 0 failures / 0 errors。

**正例**：先看失败形态再动手——整批同一异常 + 行号集中，先清一次编译产物；清完仍红才是真回归。

**反例**：① 把 `NoSuchMethodError` 当「改坏了」去回滚正确的改动；② 逐条给 20 个用例改断言去迁就陈旧类；③ 把这次读数写进验收表（会得出「改动导致 20 条红」的错误结论）。

**Seen 1×（2026-12-09）**——与 L152 同族（都是「测试环境的假象被当成被测对象的缺陷」）：L152 是静态缝泄漏，本条是编译产物陈旧。

### L159 桌面自动化点不开 IDE 的 gutter 图标时，先查「有没有残留模态框」——合成按键会被它整段吞掉

**执行者**：任何用 pyautogui / ai-hands / SendKeys 驱动 IDE 做真机验收的人

**规则**：IDE 主框架对合成输入的响应有一条隐性前提——**没有开着的模态对话框**。一旦某个 `SunAwtDialog`（`Ctrl+G` 的 Go to Line、Trust Project、重命名预览等）还开着，后续所有 `key`/`type` 都会进那个对话框，主框架既不报错也不响应，表现为「点击有效、快捷键全失效」。排查顺序固定为：① 枚举该进程的全部顶层窗口（`EnumWindows` + `GetClassName` 找 `SunAwt*`），有对话框就先 `Esc` 掉；② 用 `WindowFromPoint(x,y)` 确认落点窗口就是目标（本机实测有全屏 `msedgewebview2` 窗口压在最上层吃点击）；③ 坐标别按「截图缩放比」算，用 `screenshot --region` 裁一块已知区域反推，或先用 1:1 截图对齐。

**证据**：2026-12-10 T-FR0049/FR0050 真机验收，`Ctrl+G` 弹出「Go to Line:Column」后没关，接下来 6 次快捷键（`Ctrl+Shift+N`、`Alt+Shift+Q`、`Ctrl+E`）全部无响应，白耗 ~20 分钟；`Esc` 关掉后第一次点 gutter 图标就打开了预览面板。

**正例**：动键盘前先 `EnumWindows` 扫一遍 `SunAwt*`；点击前先 `WindowFromPoint` 校验；坐标用 `--region` 二分校准。

**反例**：① 认为「窗口是前台就一定能收键」；② 反复重试快捷键而不查窗口栈；③ 按截图缩放比直接乘算屏幕坐标（实测偏 1–2 行）。

**Seen 1×（2026-12-10）**——与 L157 同族（都是「环境不是你以为的那个环境」）。

### L160 每一层单测全绿 ≠ 链路通：跨层的「桥」必须单独钉一条用例

**执行者**：多车道并行（各自写自己那层用例）后的中央收口人

**规则**：把一条链路拆给多个车道时，每层的用例只能证明「这层的输入→输出」对，**证明不了上游真的会把正确输入递过来**。收口时必须为每个「跨层接缝」补一条用例：造一个真实形态的上游输入（不是直接调下游函数），断言下游被调用且产出正确。判据：如果某条用例是「直接构造 X 调 Y」，那它就覆盖不了「X 从哪来」。

**证据**：2026-12-10 T-FR0049/FR0050。判定层 6 例、渲染层 5 例、接线层 5 例全绿，真机上注解模版**从不生效**——因为 `resolveAnnotationTemplate` 只按「实参 == 锚点 / 实参是锚点祖先」匹配消费调用，而真机锚点是**变量声明**上的标识符，调用实参是 `PsiReferenceExpression`，两者既非祖先也非相等 ⇒ 候选列表恒空。补 `WrapperAnchorTemplateResolutionTest`（声明锚点 → 命中）后，摘掉判据即转红。

**正例**：链路上的每个接缝（锚点→调用、调用→判定、判定→渲染、渲染→面板）各有一条「真实形态」用例；至少一条从锚点起步。

**反例**：① 满足于「每层都绿」；② 用「直接调下游」的用例冒充端到端；③ 真机红时先怪环境（本例确实先怪了 Maven 模型，补完仍红才回头看代码）。

**Seen 1×（2026-12-10）**——与 [`经验总结/20260919-2345-多路并行开发中的验证盲区与收口陷阱.md`](经验总结/20260919-2345-多路并行开发中的验证盲区与收口陷阱.md) 同族（并行车道的验证盲区）。

### L161 沙盒 `--args <目录>` 直接开目录时没有工程模型：解析全废，`--args` 打开 pom 目录也不会自动导入 Maven

**执行者**：用 `./gradlew runIde --args=<路径>` 做真机验收的人

**规则**：`runIde --args` 传目录只会「按目录打开」，不会走 Maven/Gradle 导入；没有 `.idea/modules.xml` 与 `.iml` 时，`src/main/java` 不是源码根，**同模块的类都解析不了**（`call.resolveMethod()` 返回 null，插件相关功能静默降级）。两种补法：① 打开**根 pom** 所在目录并让 IDE 导入 Maven（慢，多模块要等几分钟）；② 验收装置的临时做法——手写 `.idea/modules.xml` + `<module>.iml`（`sourceFolder` + `orderEntry type="module-library"` 把 `target/acceptance-cp.txt` 里的 jar 全列上），一次即可让解析恢复正常，**验完把 `.iml`/`modules.xml` 删掉**（它们会污染用户自己的工程模型）。判「解析是否正常」看编辑器里 import 是否还标红，别只看功能表现。

**证据**：2026-12-10 真机验收 FR-0050，`--args` 打开 `mybatis-plus-demo` 后 `AnnoEwAcceptMapper` 不可解析；写 `.iml` + 86 个 jar 后恢复正常（该次仍红是代码 bug，见 L160）。

**正例**：验收前先确认「源码根 + 依赖 jar 都在模型里」；用 `target/acceptance-cp.txt` 这类现成 classpath 落盘生成 iml。

**反例**：① 把「功能没生效」直接归因为环境；② 往用户仓库里留下 `.iml`/`modules.xml`；③ 在无模型工程里跑需要类型解析的验收。

**Seen 1×（2026-12-10）**——与 L157 同族（沙盒隔离/环境认知）。

### L162 字符串 SQL/HQL 的静态可求值判定只沿同一方法体内的表达式链；值一旦跨方法边界（实参↔形参透传），必须显式建通道

**执行者**：仅记性（待补）
**规则**：**「字符串 SQL/HQL 的静态可求值判定只沿同一方法体内的表达式链；值一旦跨方法边界（实参↔形参透传），必须显式建通道，否则调用行与定义处会同时零图标。」** 判据不是「HQL 内容对不对、参数形态对不对、实体能不能解析」——这三样在跨边界前后**完全一样**，变的是求值链能不能走通。所以报障进来先问一句：这条 SQL 的**字面量与执行点是不是同一个方法体**？不是就属于本族，别去查 HQL 正则、别去查实体解析、也别用「形参叫 `hql`/`sql` 就认领」这种弱启发补图标（只有图标没有内容比没图标更差）。

**证据**（T-HqlPassthroughPreview，2026-12-09）：
- 报障形态：HQL 在业务方法内多行 `+` 拼接 → 交给泛型 helper → helper 内 `commonDao.findByQuery(hql, names, values)`。三处锚点（方法名行 / helper 调用行 / DAO 调用行）**全 0 枚**，用户原话「没有显示图标」。
- demo 仓 `mybatis-plus-sql-visualizer-demo` 提交 `e5d8c8c4` 落了脱敏复现用例 + 正向对照：`jpa/jpa-hibernate-demo/src/main/java/cn/song/jpademo/service/impl/WmsBookingLookupSupport.java` 的 `getBooking`（跨边界）与 `getBookingInline`（同方法体内直接调 DAO，HQL 文本逐字相同）。
- 探针读数（`BasePlatformTestCase`，用户形态夹具）：`line=23 name=findByQuery custom=false methodAnchor=false hql=false jdbc=false`、`line=18 name=uniqueResult custom=false methodAnchor=false hql=false jdbc=false`、`line=4 name=findOne custom=false methodAnchor=false hql=false jdbc=false`，且 `locator@findByQuery = null`；**同方法内直接调 DAO 的正向对照 `CONTROL findByQuery custom=true`**（`info=from WmsDock where updateInfo.beDelete = …`）。唯一差别就是方法边界 ⇒ 根因不在内容/参数/实体。
- 正向对照的**方法名行同样是 0**（`CONTROL findInline methodAnchor=false`）：`StringSqlMethodGutterLineMarkerProvider` 对 CUSTOM_DAO 家族显式让位。这条读数决定了任何「方法名行」补图标方案都必须带**同语句让位**规则，否则同一条 HQL 会双亮。
- 计划册：[`开发计划/20261209-1715-T-HqlPassthroughPreview-HQL经helper透传零图标-开发计划.md`](开发计划/20261209-1715-T-HqlPassthroughPreview-HQL经helper透传零图标-开发计划.md)（§二读数、§三根因三层、§六负例表）。

**正例**：跨边界通道**复用同一个提取出口**——`CustomDaoHqlLocator.extractHqlTextForPreview`（`psi/jpa/CustomDaoHqlLocator.kt:753`，与认领判定 `extractHqlString` 同一实现）同时被两个新 provider（定义处 / 调用行）调用：调用方只负责「拿到哪个表达式」（局部变量初始化式 / 调用处实参），求值永远走这一处。
**反例**：在 provider 里另写一份「字面量 + `+` 拼接」的提取逻辑——本仓已有两套提取逻辑分叉的先例（T-EmbeddedColPrefix，`extractArgumentText` 的 KDoc 记着这笔），分叉后两处对 `StringBuilder` 承载、方法返回值、常量字段的处理必然不同步，同一条 HQL 在两个入口给出不同结果。

**Seen 1× (2026-12-09)**——与 L122（同一段纯逻辑复制多份＝没修）互补：L122 讲「别复制」，本条讲「哪些地方**必须**有显式通道」；可迁移的判别动作：任何「字符串 SQL 认领/预览」类判据改动，先问「这条 SQL 的求值链跨不跨方法边界」，跨就必须同时给定义处与调用行两个锚点，并让两者共用同一提取出口。

### L163 反射调用平台 API：「能力存在」与「某个版本恰好有的工厂方法名」必须分开判，否则会把「我认不出」说成「平台不支持」

**执行者**：仅记性（待补）——机器可做的形态：反射探测类都要有一份「只有新形态 / 只有旧形态 / 两者皆无 / 能力开关为假」的四形态替身用例；缺哪一形态，对应探针必须红。

**规则**：**「反射探测平台能力时，判『有没有这个能力』只能看服务类/读写方法在不在；『怎么造对象』是第二个独立维度，任何单个版本才有的工厂方法名都不许当能力的必要条件。」** 判据顺序固定：服务类在不在 → `isFunctionalitySupported()` 是否为真 → 读写方法齐不齐 → 工厂形态（旧 `create*` / 新门面）→ 都没有才判「平台无此能力」。附则两条：① 失败必须能说出「卡在第几步」，别用 `runCatching{}.getOrNull()` 把原因吞成 null；② 面向用户的文案里出现「当前 IDE 版本不支持 X」之前，先去平台 jar 里把 X 的方法表打出来——这句话把锅甩给平台，一旦甩错，bug 会静默潜伏一整个大版本。

**证据**（T-SourceProbe262，2026-12-10）：
- 真 jar 七版对照（JetBrains maven `com.jetbrains.intellij.platform:ide-impl`，逐版解析 class 方法表 + 全 jar 扫类名）：243 / 251 / 252 / 253 / 261 **整条 `PluginUpdateSource` 能力都不存在**（0 命中）；**2026.2 全线**（262.8665.258 / 262.9437.185 / 262.10315.125 / 262.10968.63 / 262.11879.100 / 262.13037.15）有服务但 `createMarketplacePluginUpdateSourceId` / `createCustomRepositoryPluginUpdateSourceId` **全部 0 命中**，只有门面 `PluginUpdateSourceServiceImplKt.createRepository(String)`；2026.3（263.7307.200）两种都有。
- 用户真机截图（IDEA 2026.2.4 + 插件 2026.12.10）：关于页「更新来源：未登记 · **当前 IDE 版本不支持登记**」；真机日志同形：`plugin update source service unavailable — skip update source bookkeeping`（info 级、无 detail），连带安装收尾写来源 / 存量迁移 / 「修复来源」/「改用市场更新」四条全静默失效。
- 修复后真机日志（2026.2.4 `262.11879.100`，2026-12-10 14:44:58）：`plugin update source set: https://plugins.jetbrains.com/pluginManager (previous=https://gitee.com/songrenshuo/…/update/plugins.xml)` + `update source migration: legacy self-installer source — … (Applied(…))` ⇒ 新形态在真机端到端走通。
- 文档：调研报告 [`调研报告/20261210-1330-IntelliJ平台插件更新来源能力-版本矩阵-调研报告.md`](调研报告/20261210-1330-IntelliJ平台插件更新来源能力-版本矩阵-调研报告.md)；立项册 [`开发计划/20261210-1315-T-SourceProbe262-…-开发计划.md`](开发计划/20261210-1315-T-SourceProbe262-平台更新来源API在2026.2补丁线缺失致来源记账全链失效-开发计划.md)（§九实施记录）。

**正例**：`ReflectiveSourceApi.Probe` 密封态把「能力」与「形态」拆成两步；先问 `isFunctionalitySupported()`，再按形态挑工厂；新形态**按形参类型**挑重载（`parameterTypes[0].isAssignableFrom(String::class.java)`），不靠「名字 + 参数个数」。
**反例**：① 原 `create()` 把两个 `create*` 当硬门，缺一个就 `return null` ⇒ 判「平台无能力」；② 守卫替身只按**一种**形态手写（我们的 `FakeModernSourceFacade` 起初只有 `createRepository(String)` 一个重载，而真门面有 `(String)` 与 `(PluginUiModel)` 两个 arity=1 重载，`Class.getMethods()` 顺序无保证）⇒ 用例恒绿、真机有概率绑错重载抛 `argument type mismatch`。**替身必须与真类同构，重载形态也算同构的一部分。**

**Seen 1×（2026-12-10）**——可迁移的判别动作：任何「反射探测 + 降级文案」的组合改动，先问两句——「这个判据是能力还是形态？」「我拿的那份 jar 里，这类名到底有几个重载？」。同族参考 L122（纯逻辑复制多份＝没修）、L159（工具没报错但结果不是你以为的）；同一病根在**时序**维度上的镜像见 L164（把「我现在查不了」说成「根本没有」）。

### L164 降级分支必须把「临时不可用」与「真的没有」分成两档返回，两档文案也必须可区分

**执行者**：仅记性（待补）——机器可做的形态：每个降级返回点都配**一对**用例（临时不可用态断言 A 档文案、真没有态断言 B 档文案，两档互相断言对方的关键词不出现），再加一次反向探针把判据挪回旧位置，确认 A 档那条恰红、B 档仍绿。

**规则**：**降级分支必须把「临时不可用」与「真的没有」分成两档返回，两档的文案也必须可区分；把二者压成一个空返回值，等于让 UI 把临时状态说成永久缺陷。**

**证据**（D329，2026-12-10）：
- 病根 `02a236a79:48-58`：`callFinder` 在 dumb 期 `return emptyList()`——同一个空列表既表示「查过了，没有」也表示「没法查（索引还没建好）」。上层无从区分，只能按「没有」写文案，于是横幅把「索引未就绪」说成「未找到 Mapper 方法 … 的调用」，把用户引去查一个根本不存在的调用处。
- D328 把 dumb 判据提到所有 PSI 解析之前（`XmlEwResolver:120-130`），横幅改说「索引未就绪（dumb 模式），暂不展开 MP 占位 …；索引就绪后重试或点「刷新」」；`EwResolution` 四态（`Resolved` / `FoundWithoutFragment` / `NotFound` / `ArgUnavailable`）让「找到但为空」与「没找到来源」在**类型上**分开。E7 读数：dumb ⇒ `NotFound`，reason 含「索引未就绪」、不含「未找到」。
- D329 补守卫：W1（dumb 态，横幅恰 1 条）+ W2（smart 态真无调用处，仍说「未找到 Mapper 方法 … 的调用」）成对钉住两档；反向探针两形态均 **W1 恰红、W2 仍绿**——P1 把判据挪回 `callFinder` 内部（恢复 `emptyList()`）⇒ W1 红在 `findWrapperParam` 的 `IndexNotReadyException`；P2 只把文案改回「未找到」⇒ W1 红在「必须说索引未就绪」断言。
- 同单实测（如实登记）：XML 链 `resolve` 首段 `JavaPsiFacade.findClass`（`XmlEwResolver.kt:85`）在 dumb 期抛 `IndexNotReadyException`，故「XML 链的 dumb 文案」在 243 上**走不到**，W1 因此打在 `resolveForMethod`。⇒ **「临时不可用」这一档在 UI 上能不能被看见，本身取决于判据放在哪一层**：判据晚一层，用户看到的不是错文案，而是异常 + `runWhenSmart` 重试。

**正例**：`EwResolution` 四态做成密封接口；dumb 落 `NotFound` 但 reason 明写「索引未就绪」，`FoundWithoutFragment`（wrapper 无条件＝合法空）不进横幅、只在面板 meta 留一句可查的交代。
**反例**：① `callFinder` 返回 `emptyList()` 同时表示两种语义；② **两档都写成同一句话**——只钉一档的用例抓不到（这正是 W2 存在的理由：只钉 W1 的话，把「真的没有」也写成「索引未就绪」照样绿）。

**Seen 1×（2026-12-10）**——与 **L163** 同族（同一病根：把**认知/时序上的局限**说成**客观事实**；那次是「我认不出这个 API」说成「平台不支持」，这次是「我现在查不了」说成「根本没有」）。判别动作：写降级文案前先问一句「这个失败是**此刻**没有，还是**永远**没有？」——答不出，说明返回值已经丢了一维。

### L165 沙盒验收前先证「工程模型真的导入了」：`.idea/modules.xml` 非空 **且** 日志有 `updateAllMavenProjects`；缺一条时搜索恒空，而 Maven 面板可能仍列出全部工程

**执行者**：仅记性（待补）——机器可做的形态：沙盒起完后先跑一条前置检查（`test -s <demo>/.idea/modules.xml && grep -c updateAllMavenProjects <沙盒日志>`），不满足直接判「装置未就位」并中止验收，不进 GUI。

**规则**：**「起沙盒 → 开文件 → 点图标」这条链有一个隐含前提：工程模型已经导入。前提不成立时，`Ctrl+Shift+N` 与 `Find in Files` 会恒返回空，但 Maven 工具窗照样把工程列得整整齐齐**——这个假象足以让人把装置问题误判成插件缺陷（「插件没装」「功能没生效」）。判据只有两条，都可在动 GUI 之前机器判定：① demo 仓 `.idea/modules.xml` **非空**；② 沙盒日志出现 `updateAllMavenProjects`。缺任一条，先修装置再验收。

**证据**（2026-12-10 D327/D328 沙盒验收）：
- 现场：demo 仓根 `.idea/modules.xml` **是空文件** ⇒ 工程「有目录、无模块」，`src/main/java` 不是源码根、文件索引为空。
- 读数：`grep -c updateAllMavenProjects` 沙盒日志 = **0**；`Ctrl+Shift+N` 搜 `AnnoEwAcceptMapper` 只命中 `accept` **目录**，`Find in Files` 搜 `customSqlSegment` 恒 "Nothing found"；同时 Maven 面板里 4 个工程（含 `mybatis-plus-sql-visualizer-demo`）**全部列出**。
- 反证：备份 `.idea` 让它按 pom 重导后，日志出现 **2 条** `updateAllMavenProjects`，同一搜索立刻命中 `AnnoEwAcceptMapper.java` 全路径，随后两枚注解图标的预览面板都正常产出。
- 另附同轮两条装置坑（都属「输入打空」族）：`SetForegroundWindow` 静默失败 ⇒ `ImageGrab` 抓到的是前台浏览器、合成键打进浏览器（必须断言 `GetForegroundWindow()==hwnd`，兜底 `minimize+restore`）；Project 树速搜弹窗有 idle 超时，输入后**等 2 秒再回车**会关掉弹窗、回车落到树的当前节点上（本轮因此误选中别的模块）。

**正例**：起沙盒 → 查 `.idea/modules.xml` 与 `updateAllMavenProjects` → 通过后再搜文件；需要非默认设置就直接写沙盒 `config/options/<plugin>.xml` 并重启（一次到位，不赌 GUI 勾选）。
**反例**：① 搜不到文件就断言「插件没生效」（本轮差一步就这么判）；② 为绕过导入失败手写 `modules.xml` + `.iml` 脚手架——能跑，但验完必须删，且下次换个模块又得重造；③ 依赖 `SetForegroundWindow` 的返回值（它不返回失败信号）。

**Seen 1×（2026-12-10）**——与 L159–L161（真机验收的期望模型/模态框/webview 三坑）同族：**先疑装置，再疑插件**；本条补的是「装置里最容易被 Maven 面板假象掩盖的那一层」。

### L166 `PsiConstantEvaluationHelper.computeConstantExpression` 对**限定引用**（`Constants.WRAPPER`）返回 null —— 常量求值要先 resolve 到 `PsiField`

**执行者**：任何在注解/表达式里求 `@Param(Constants.X)`、`@TableName(Const.TABLE)` 这类常量引用的代码

**规则**：平台求值器对字面量、拼接、同文件常量变量都能算，但**限定引用**（`类名.字段`）会直接返回 null，
即便 `reference.resolve()` 能正常拿到 `PsiField`、其 initializer 就是 `"ew"`。正确姿势是两步：

```kotlin
val field = (expr as? PsiReferenceExpression)?.resolve() as? PsiField
val value = field?.initializer?.let { helper.computeConstantExpression(it) }
    ?: helper.computeConstantExpression(expr)   // 兜底：字面量/拼接
```

判据：**求值返回 null 时先打点看 `resolve()` 拿没拿到 `PsiField`**——拿到了就不是「引用不可解析」，是「求值器不认限定形态」。

**证据**：2026-12-10 D325（`@Param(Constants.WRAPPER)`）。两条链改走常量求值后仍红，S0 打点显示
`valueClass=PsiReferenceExpressionImpl`、`resolve=PsiFieldImpl`、`computed=null`；改为对 initializer 求值后两条用例立刻绿。

**正例**：先 resolve 到声明再求值；把「求值失败」与「解析失败」分别打点，别混成一个 null。

**反例**：① 看到 null 就认定「常量类不在 classpath」；② 退回按 `text` 做字符串匹配猜变量名（`Constants.WRAPPER` 的常量值不一定等于字段名）。

**Seen 1×（2026-12-10）**——与 L159 同族（都是「工具没报错，但结果不是你以为的那个」）。

### L167 平台的一次「扫描」不等于一次回调：同一元素可能被分两趟叫到，去重判据必须落在**元素级幂等**，不能靠「每趟新建的已扫描集合」

**执行者**：仅记性（待补）——机器可做的形态：给慢趟写一条「同元素喂两遍」的用例（构造一次 pass 拆成 inside/outside 两批元素，各调一次），断言产出条数 = 元素数而非调用次数；再反向把判据挪回「每趟新建 set」，确认该用例恰红。

**规则**：**任何挂在平台 pass 回调上的产出，幂等性要由「这个元素我认领过没有」保证，而不是「这个文件我这趟扫过没有」。** 平台把一次逻辑扫描拆成多次回调是它的自由（本轮实测是同一 pass 对同一文件分 inside/outside 两次），凡是「每次调用新建状态」的去重都在这个裂缝上失效。

**证据**（D327，2026-12-10）：
- 病根：平台 `LineMarkersPass:104-114` → `:222` 在**一个高亮 pass 内两次**调 `collectSlowLineMarkers`；券2 的慢趟用「每次调用新建」的 `scannedFiles` 判「这个文件扫过没有」⇒ 同一 anchor 被认领两次，调用行出**两枚**图标。普通 `LineMarkerInfo` 不参与 `mergeLineMarkers`（`:130-141`），平台不会替你合并。
- 修法（`e8dffe66c`）：慢趟改**逐元素认领**，删掉整文件扫描与 `scannedFiles`——幂等性从「文件级」下沉到「元素级」，成本反而下降（不再整文件扫）。
- 读数：探针 P1「双趟用例」在修复前恰红 2/4 枚，修复后 `17/0/0/0`；沙盒 243 真机第 50 行 1 枚 / 第 62 行 1 枚。

**正例**：`Element` 作 key 的 `HashSet` 认领（或对元素自身做标记），重复喂同一元素天然幂等。
**反例**：① 「每趟新建」的 `scannedFiles` 当去重集；② 指望平台的 `mergeLineMarkers` 兜底——它只处理特定类型的 marker。

**Seen 1×（2026-12-10）**——与 **L153**（「重跑失败类」的安全网判据不是「跑了」而是「真的重跑」）同族：都在说「你以为发生了一次的事，实际发生了两次/没发生」。

### L168 给链路上的可选参数配默认值 = 给「漏传」留一条静默降级通道；守卫要断言「跨链产物一致」，不是「不抛异常」

**执行者**：仅记性（待补）——机器可做的形态：同一个输入分别走两条链（注解链 / XML 链）断言**产物逐字相同**；再反向把某条链的实参删掉，确认该断言恰红。只断言「不抛异常 / 有非空结果」的守卫抓不到本类缺陷。

**规则**：**带默认值的可选参数一旦被跨模块复用，漏传就是静默降级**——调用点少传一个实参既不报错也不告警，只是悄悄走默认分支，产出一个「看起来像结果」的残缺结果。因此新链路上线时，判据必须是「两条链对同一输入给出同一产物」，而不是「新链路能跑通」。

**证据**（D328，2026-12-10）：
- 病根：`AnnotationSqlPreviewService.kt:285` 调 `AnnotationSqlParser.parse` 只传 5 个实参，第 6 参 `extraBindings: Map<String, Any?> = emptyMap()` 走默认空；而 `${ew.*}` 片段的唯一来源 `resolveEwPlaceholders → XmlEwResolver.resolve` 全仓只在 XML 链（`XmlPreviewService.kt:135`）调用 ⇒ 注解链上 `ew` 是空 mock，`TextSqlNode.kt:52/56` 原样输出 `{{ew.customSqlSegment}}`。
- 为什么「通过」过：首轮沙盒点的是 Service 里 `qw` 变量声明（走 wrapper 链，`model != null` 分支），不是 Mapper 注解图标（走注解链，`xml != null` 分支）——**锚点不同 ⇒ 两条链被当成一条**。
- 修法（`437e8be98`）：调用处反查 wrapper 实参作第 6 参传入；`XmlEwResolver` 三处静默返回改成带 cause 的 `EwResolution`；`previewWithoutAnnotationTemplate` 防二次注入。读数：两枚注解图标（`@Param("ew")` 与 `@Param(Constants.WRAPPER)`）产物逐字一致、无 `{{` / `${` 残留。

**正例**：可选参数默认值只在**同一条链内部**使用；跨链复用时把「这条链必须提供什么」写成必填或类型化返回值（`EwResolution` 四态）。
**反例**：① 默认 `emptyMap()` 当「没有也正常」；② 验收锚点随手挑一处就宣布链路通（与 **L160**「每一层单测全绿 ≠ 链路通」同族，本条补的是「锚点挑错 = 链选错」）。

**Seen 1×（2026-12-10）**——判别动作：给函数加可选参数时先问「谁会漏传？漏传后它会安静地做什么？」；答不出，就别给默认值。

### L169 `git worktree add` 失败 ≠ 什么都没发生：残留路径会让它**先建分支再报错**，而随后 `cd` 进那个空目录执行 git，会落到**外层主仓**

**执行者**：`dev-support/check-lesson-worktree-isolation.py`（`python -I … <dir> [--expect <path>]`；三条判据：`rev-parse --show-toplevel` 必须成功、toplevel 必须逐字等于目标目录、`.git` 必须存在且 gitdir 指针目标存活）。试合并 / 试编译脚本开头先跑它，失败即退出，别 `cd` 进去再试。自证 `--self-test` 四例：系统临时目录 → FAIL、仓内嵌套空目录（本事故原形）→ FAIL、仓根 → PASS、gitdir 指向已删工作树 → FAIL。

**规则**：`git` 会向上级目录找 `.git`，**一个空目录不是沙盒**。「在临时工作树里做的事」必须先证明隔离成立：① `git worktree add` 的退出码要检查（`| tail -1` 这类写法会把退出码吞成管道的）；② 进目录后 `git rev-parse --show-toplevel` 必须逐字等于预期临时路径，不等就停。否则 `git merge` / `git checkout` / `git reset` 会静默作用在**主仓**的索引与工作区上——而你在「临时目录」里看输出，看不出它跑在哪棵树。

**证据**（2026-12-11，本轮自有事故，非推演）：
- 前一次试合并留下的空壳 `.worktrees/_mergecheck`（只有空 `buildSrc/`、无 `.git`）。`git worktree add .worktrees/_mergecheck -b _mergecheck master` 报 `fatal: '.worktrees/_mergecheck' already exists`，但**分支已先被建出来**（留下孤立分支 `_mergecheck` @ 旧 master）。
- 命令链是 `git worktree add … | tail -1 && cd .worktrees/_mergecheck && git merge --no-commit --no-ff lane/jpa-…`：第一个命令的退出码被管道吞掉，`cd` 因目录存在而成功，于是 `git merge` 从空目录向上发现主仓 `.git`，**在主仓里**开了一次合并——`MERGE_HEAD=d72f5151329f…`、27 个文件进索引、`CHANGELOG.md` 冲突（`UU`）。
- 发现与处置：`git merge --abort` 回滚到 `1d84db8e4`，复核 `MERGE_HEAD` 已清除、`git status --porcelain` 为空；另删孤立分支 `_mergecheck`。「主仓干净」是 abort **之后**的读数，abort **之前**它也干净过——这正是本条要防的错觉。
- 正确做法（随后重做时采用）：`git worktree add .worktrees/_mc2 -b _mc2 master` → `test -f .worktrees/_mc2/.git` → `git rev-parse --show-toplevel` 逐字确认 → 才 `git merge`；结论与回滚前那次一致（唯一冲突仍是 `CHANGELOG.md`，合并后 `compileKotlin + compileTestKotlin` EXIT=0）。

**正例**：`set -e`；`git worktree add` 单独成句判退出码；用 `git -C "$WT" <cmd>` 把目标路径显式钉住；进目录先 `rev-parse --show-toplevel` 断言。
**反例**：① 多个可能失败的命令（`worktree add` / `cd` / `merge`）串在一条 `&&` 链里，且第一个的输出接了管道；② 把「目录存在」当成「工作树可用」；③ 清理工作树只删目录不看 `git worktree list` 与 `git branch`，留下空壳和孤立分支喂养下一次事故。

**Seen 1×（2026-12-11）**——与 **L153**（「重跑失败类」的判据不是「跑了」而是「真的重跑」）同族：都在说「以为动作发生在 A 处，实际发生在 B 处」。

### L170 复刻引擎的解析链要连**前置摘除/预处理**一起复刻——只抄「解析 + 未知标签报错」等于给合法写法造一个假阳性

**执行者**：`xml/MybatisSelectKeyPreviewTest`（E1–E6 + 真 MyBatis 3.5.19 对照，11 例；反向：删掉 `XmlMapperParser` 两处 `stripSelectKeys` 调用后 11/11 全红）+ `xml/MybatisSelectKeyBoundaryTest`（反向守卫 4 例：谁把 `selectKey` 加进建树层 `XmlScriptBuilder`、或把摘除下探进 `<if>` 就红）。

**规则**：复刻 X 的某条解析链时，X 的**语句级预处理**是这条链的一部分，不能只抄首尾。MyBatis 3.5.19 `XMLStatementBuilder.parseStatementNode` 的真实顺序是 `applyIncludes`(`:73-75`) → `processSelectKeyNodes`/`removeSelectKeyNodes`(`:126-131`) → `createSqlSource`(`:98`)；只抄首尾两段，`<selectKey>` 就落到 `XMLScriptBuilder` 的未知标签兜底分支——而它在 DTD 合法位（`<insert>` / `<update>` 直接子级，`mybatis-3-mapper.dtd:190/215`）本来是真机能跑的。**合法性判据要用目标版本自带的 DTD 内容模型做位置矩阵**（`sql`/`select`/`delete`/`if`/`trim`… 都不含 selectKey，`:170/230/255/262/290`），不能用「我在别的项目里见过这种写法」或「我认不出 ⇒ 平台不支持」。

**证据**（2026-12-11，线程 `mxibail1a46qepdttcp`，D330）：
- 用户报障面板：`⚠ 预览未完整还原 — Unknown element <selectKey> in SQL statement.`，SQL 区空白、参数区「无解析参数」。
- 真引擎对照（`RealEngineDriver`，3.5.19）：`<selectKey>` 直接挂 `<insert>`、以及 `<selectKey>` 体内 `<include>` —— **真机正常**（`insert into … values (?, ?)`，`props=[id, tenantId]`）；`<selectKey>` 落在 `<sql>` 片段里 —— 真机在 `Error creating document instance` 阶段**整份 mapper 加载失败**（`SAXParseException line 9 col 11`，「元素类型为 sql 的内容必须匹配 …」）。
- 于是同一句 `Unknown element` 同时盖住了「我真机跑得起来、插件判死」（假阳性 P0：任何用 selectKey 的工程，插入/更新预览全空）与「真机整份加载不了、插件只说一句英文」（错误归因）。
- 修复 `3e6eb1d29`（摘除只发生在解析层 `XmlMapperParser`，`XmlScriptBuilder` 零改动）；读数 11/0/0/0 + 回归 474/0/0/0。

**正例**：先读目标版本 sources jar 里那条链的函数体与注释（`// Include Fragments before parsing` / `// Parse selectKey after includes and remove them.`），再对照它自带 DTD 的内容模型列出「允许/不允许」矩阵，最后按矩阵写「合法位摘除 + 非法位诊断」。
**反例**：① 把「未知标签 → 抛 Unknown element」当完整对齐（只对齐了报错形态，没对齐**谁该被摘掉**）；② 用别的链路（iBatis 2 的「按位置推断 pre/post」）的语义去套 MyBatis 3（它只有 `order` 缺省 AFTER）；③ 修一处就在建树层加白名单——会把共用该层的注解 `<script>` 链一起放行，与真机 `XMLLanguageDriver`（不走 `XMLStatementBuilder`）分叉。

**Seen 1×（2026-12-11）**——与 **L163**（「能力存在」≠「某个版本恰好有的工厂方法名」）同族：都是把**一半的对齐**当成对齐，然后拿假象去解释现象。

### L171 共享工作区里裸 `git commit` 会把**别人已暂存**的改动一起带走——提交要带路径（`git commit -- <paths>`）

**执行者**：仅记性（待补）——机器可做的形态：提交后立刻断言 `git show --name-only HEAD` ⊆ 本次声明的文件清单（`dev-support/check-commit-scope.py <期望路径…>`，不符即 FAIL）。

**规则**：多会话共用同一工作区（本例：多个 Alma 线程共用 `F:/code/Java/…/mybatis-plus-sql-visualizer`）时，**索引是共享资源**。「我只 `git add` 了自己那份」不等于「提交里只有我的文件」——别的会话可能已经 `git add` 了它在途的改动，裸 `git commit` 会把它们一起带走。提交必须把路径写在命令上：`git commit -m … -- <path1> <path2>`；提交后立刻 `git show --stat --oneline HEAD` 核对文件清单，不符就 `git reset --soft HEAD~1` + `git restore --staged <他人路径>` 重提。

**证据**（2026-12-11 11:0x，线程 `mxibail1a46qepdttcp`）：
- 另一个线程正在做 `T-PreviewParseOnce`，已把 `docs/开发计划/20261211-1002-T-PreviewParseOnce-…md` 与 `src/test/…/XmlPreviewParseCostProbeTest.kt` 暂存。
- 我 `git add <我的 D330 计划 md>` 后裸 `git commit -m "docs(plan): D330 细化 E4 口径 …"` ⇒ 提交里混进 3 文件 / +450（我只有 4 行改动）。
- 发现：`git show --stat --oneline HEAD` 列出他人两文件。处置：`git reset --soft HEAD~1` → `git restore --staged` 那两个路径 → `git commit -m … -- <我的 md>` 重提 `ff89585`，复核 `1 file changed, 4 insertions(+), 1 deletion(-)`。
- 附带读数：同一轮里还出现过一次 `git status` 显示他人 `M docs/索引/开发计划.md`——说明该文件当时也在被别人改，**任何 `git add -A` 都会把索引表写坏**。

**正例**：`git commit -- <paths>` 显式限定；提交后核对 `git show --stat`；跨会话协作时先 `git status --porcelain` 看有没有别人的 `M `/`A ` 在暂存区。
**反例**：① `git add <mine> && git commit -m …`（索引共享，别人的暂存跟着走）；② `git add -A` / `git add .` / `git commit -a`；③ 把「我 add 的是自己的文件」当成「提交里只有自己的文件」。

**Seen 1×（2026-12-11）**——与 **L169**（空目录不是沙盒）同族：都在说「你以为边界在 A，实际共享面比你想的大」。
### L172 文件名里的 `Guard` 是**约束**不是修饰——新增守卫类必须同提交登记 `GUARD_CLASSES`；合流前最小门禁只付「单类」的钱

**执行者**：`convention/GuardSelfTestCoverageMetaGuardTest`（`磁盘守卫类必须全部登记_防新守卫类整体脱离扫描面` / `命名兜底面命中的判定形状函数必须全部登记` / `已登记守卫类里的Boolean判定函数必须逐条登记` 三条判据）+ 本次修复 `b9d7c61cc`。

**规则**：本仓把「文件名含 `Guard`（或以 `SourceScanTest` 结尾）」当作**必须登记**的信号——这个命名一落下，该类就自动进入元守卫的扫描面，未登记即红。所以：
1. 新增 `*GuardTest` 时，`GUARD_CLASSES` 的登记必须与测试文件**同一个提交**；登记不是"补个名字"——类里有 Boolean 返回的形态谓词、或返回违规点/站点集合的判定内核，必须逐条进 `decisionFns`（判据 7）；纯断言类（判定内联在 `@Test`）才允许 `decisionFns = emptyList()` + `note` 写依据与灵敏度读数。
2. 合流前的最小门禁**默认只跑这个元守卫单类**，不跑全量 `testFast`。实测成本：本地 `./gradlew testFast` **5m25s（326s）**；CI 单分片 `fast (1)` **7m26s** / `fast (2)` **6m36s**；而单跑元守卫类**含编译约 34s**（纯测试十几秒）。每次 push 本来就会触发完整 CI，本地付 5.5 分钟换不来新信息。
3. 升级条件：本次改动**新增/改名了测试类**时（尤其命中 `Guard` / `SourceScanTest` 命名），才把 `testFast` 加上；纯生产代码改动跑定向测试 + 编译即可。

**证据**（2026-12-11，线程 `mxibexb06lravss6voq`）：
- 合流 `0ddaf3600`（T-PreviewParseOnce）时我只跑了定向测试（守卫 13 例 + psi 解析器 18 例）与 `compileKotlin/compileTestKotlin`，漏了元守卫。
- CI run `48704008507`（master@0ddaf3600）：`fast (1)` 红，`GuardSelfTestCoverageMetaGuardTest.kt:400` —— `磁盘上存在未登记的守卫类（整体脱离自证覆盖率扫描面）：[xml/XmlPreviewParseOnceGuardTest.kt]`；同轮 `test (1)~(5)` 全绿，说明**只有 fast 桶这一层在拦这类问题**。
- 修复 `b9d7c61cc`（只加登记项 + 依据，15 行）：本地复跑元守卫 **8/0/0**；CI run `48706055232` 全绿（`fast (1)(2)` + `test (1)~(5)`）。
- 命名边界读数：同日新增的 `xml/XmlPreviewParseCostProbeTest`（名字里没有 `Guard`、也不以 `SourceScanTest` 结尾）**没有被点名**——触发面只认这两个命名形状。

**正例**：加守卫类与 `GuardEntry` 同一个提交；提交前跑 `./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"`（~34s）；`GuardEntry` 的 note 里写清「判定面是什么 / 为什么留空 / 反向验证哪一顿会红」。
**反例**：① 只跑定向测试 + 编译就合流（本条的成因）；② 把 `testFast` 当每次合流的必备门禁（5.5 分钟 × 每次，且与 CI 重复）；③ 登记时无脑 `emptyList()`，却没先确认类里真的有 Boolean 形态谓词（判据 7 会再红一次）；④ 看到 CI 红的是 `fast` 而不是 `test`，就以为与自己的改动无关。

**Seen 1×（2026-12-11）**——与 **L171**（共享工作区的暂存面比你以为的大）同族：都是「你以为边界在 A，实际约束面比你想的宽」；也与 **L153**（判据是「真的跑了」而不是「跑了」）同族。

### L173 Ubuntu 首启 `runIde` 是「下载链 + 平台 + 凭证 + 收尾脚本」四关串联，任一关没前置就会白等半小时——镜像置顶、key 预置、Windows 收尾跳过要一次性做完

**执行者**：2026-12-11 Ubuntu（局域网开发机）首次启动 243 常规沙盒；`settings.gradle.kts` / `gradle.properties` 镜像配置 + 沙盒 `config/idea.key` + `-x sandboxCacheHygiene`。

**规则**：在 Ubuntu 上首次 `./gradlew runIde` 前，四条前置缺一不可，否则表现为「卡很久 / 启动即退 / 构建假失败」三种误导性症状：
1. **JDK**：系统默认 `java` 是 8，Gradle 9.7 直接报 `requires JVM 17`；必须显式 `export JAVA_HOME=~/.jdks/temurin-17`（常规态 toolchain 17）。
2. **下载链**：默认仓库顺序里 JetBrains 平台坐标要先经阿里云/腾讯云轮询，本机实测腾讯云对 JetBrains 坐标 5s（华为 0.126s）；走 7890 代理下载 IDEA Ultimate 平台包（1.5GB tar.gz）要用 36 分钟，且最后卡在 `kotlin-compiler-embeddable-2.3.20.jar` 的 TLS 握手（`Remote host terminated the handshake`）失败。**华为仓 `repo.huaweicloud.com/repository/maven` 同时镜像 Central 依赖和 JetBrains 平台包**（128MB 抽样直连 15.2MB/s，对比代理链路单包 0.97MB/s ≈ 15×），置顶它并把国内域名加 `nonProxyHosts` 直连，重试后同一 jar 秒下、从「36 分钟失败」降到「30 秒到 runIde」。
3. **凭证**：沙盒用独立 config 目录，读不到日常 IDEA 的 license——日志 `License required; details: N/A` 后 10 秒走 `IDE SHUTDOWN`（exit 7）。须把 `~/.config/JetBrains/IntelliJIdea<ver>/idea.key` 复制进沙盒 `config/`（本仓标准做法，见 `docs/memory-archive/pitfalls/pitfall-sandbox-license-needs-ideakey.md`；key 实体让主许可 Active，javaagent 只绕过签名校验）。`build/` 被 clean 沙盒重建后 key 会丢，须重放此步。Code With Me 等 bundled 付费插件另需授权，弹 `Manage Licenses` 对话框但**不影响主 IDE 与本项目插件**，可在 `config/disabled_plugins.txt` 写 `com.jetbrains.codeWithMe` 关掉弹窗。
4. **收尾脚本**：`mpv-runide.gradle.kts` 的 `sandboxCacheHygiene` 写死 `powershell.exe`（WMI 查进程），Linux 上必然 `IOException: 没有那个文件或目录`，虽是 `finalizedBy` 仍把构建标记失败——用 `-x sandboxCacheHygiene` 跳过，不影响 IDE 本体。

**证据**（2026-12-11，本地实测读数）：
- 平台包下载：`~/.gradle/.tmp/gradle_download*` 从 0 涨到 1.5GB 落地 `ideaIU-2024.3.7.1.tar.gz`，两轮 36 分钟；换镜像后重跑全 `UP-TO-DATE`、30 秒进 `runIde`。
- 吞吐三档：华为镜像直连 15.2MB/s（经代理 19.3MB/s）、官方 CDN 直连 3.65MB/s（经代理 0.152MB/s 且超时）、原 gradle 两包合计 1.94MB/s。
- 凭证判定：截图 `Manage Licenses` 显示 `IntelliJ IDEA Active until January 5, 2027`（主许可 OK）+ `Code With Me Activate to enable`（bundled 付费插件未授权，无关本项目）；本轮 IDE 会话零 `IDE SHUTDOWN`。
- 环境差异：本机 master 曾落后 gitee 48 笔 / github 47 笔，本地 LESSONS 只到 L163、远端到 L172——同步要走 `git stash → merge --ff-only → stash pop`，避免基于旧 HEAD 提交造成编号撞车。

**正例**：一次性备好「JDK17 + 华为仓置顶 + nonProxyHosts + idea.key 预置 + `-x sandboxCacheHygiene`」再启动；用 `xdotool` 找 `Manage Licenses` 窗口截图判许可，而不是只看 IDE 没退出。
**反例**：① 不设 JAVA_HOME 直接 `./gradlew runIde`（JVM 8 当场失败）；② 只配镜像不预置 idea.key（等半小时后启动即退，误判成镜像没生效）；③ 看到 `sandboxCacheHygiene` 的 `powershell.exe` 失败就以为沙盒起不来（IDE 本体其实是好的）；④ 把 Code With Me 的 `Manage Licenses` 弹窗当成主许可失效，去折腾 javaagent（本仓 agent 是录制态专用，243 常规态不需要）。

**Seen 1×（2026-12-11）**——与 **L172**（约束面比你想的宽）同族：都是「启动链路上有多个隐藏前置，漏一个就前功尽弃」；也与 **L163**（能力存在 ≠ 形态可用）同族——许可 split 成「主 IDEA key」与「bundled 付费插件」两笔，别混为一谈。

**Seen 2×（2026-12-12，Linux 变体）**：同一条「key 预置」在 Ubuntu 上再次卡住，但这次不是「没拷」，而是**拷错形态**——把 Windows 263 全局 5300 字节 `<certificate-key>` 盖到 243 沙盒，隐藏 `Manage Licenses` 占死 EDT；正解是 Windows 243 沙盒的 32872 字节 `JetProfile`，262 live 又是 18284 字节。判窗要 `xwininfo -root -tree`，`xdotool --onlyvisible` 会漏掉未映射弹窗。详见 `docs/经验总结/20261025-0830-录制沙盒许可失效新真因idea.key缺失-经验总结.md` §十。

### L174 反向验证的「还原」不能对**未提交**文件用 `git checkout --`——它回的是 HEAD，不是「改坏之前」

> 编号说明：本条最初写成 L173，合 master 时发现 L173 已被「Ubuntu 首启 runIde 四关」占用，故改为 L174（提交 `465f8a1eb` 的提交信息仍写 L173，历史不改写）。

**执行者**：主会话人工复核（2026-12-11，FR-0052 走查修复轮）。

**规则**：反向验证的标准动作是「改坏 → 看恰红 → 还原 → 看复绿」。第三拍的还原方式必须与**改动是否已落盘**挂钩：

1. **已提交**的改动：`git checkout -- <file>` 安全（HEAD 里就是好版本）。
2. **未提交**的改动：`git checkout -- <file>` 会把**整份未提交实现**一起清掉——它恢复的是 HEAD，不是「你改坏之前的工作区状态」。这时只能用 ①先提交再改坏；②`git diff > /tmp/x.patch` 存补丁后改坏，还原用 `git apply`；③`git stash push -- <file>`。
3. **救不回来**：未提交的编辑不进对象库，`git fsck --lost-found` / `git reflog` 都找不到。唯一出路是让作者（或带上下文的子智能体 resume）按记忆重放，并**这次先提交**。

**证据**（2026-12-11 20:0x，集成分支 `lane/fr0051-fr0052-integration`）：
- 子智能体把 FR-0052 的「粘贴多值…」实现（`SqlPreviewPanelParamPanel.kt` 里 5 处接线 + 删除死代码 + 宽度预算注释）做完但**未提交**，工作区是 `M` 状态。
- 我为了做反向验证，把 `applyMultiValuePasteText` 的 `normalize(...)` 改成裸文本，跑出 8/10 恰红；随后执行 `git checkout -- src/main/kotlin/.../SqlPreviewPanelParamPanel.kt` 想还原那一行——**整份实现当场消失**，`git status` 里该文件直接不再出现在 modified 列表。
- 恢复代价：resume 子智能体按上下文重放（它自己也要重跑定向 + `testFast` 5m6s），最终以 `39311f216` + `b98897603` 两笔补回；期间还多踩了一个「`const val` 键被内联进旧测试字节码」的假红。
- 对照读数：重放后定向 48/48 绿、`testFast` 5788 例 0 失败 8 跳过；反向重做（改坏 normalize）8/14 红、（少挂一枚按钮）1/14 红，均还原复绿。

**正例**：改坏之前先 `git commit`（哪怕是个 WIP 提交，事后 `git reset --soft` 合并）；或 `git diff > $TEMP/probe.patch` 并在还原时 `git apply` 后 `cmp` 校验逐字节一致。
**反例**：① 对着 `M` 状态的文件敲 `git checkout --`（本条成因）；② 以为「只改了一行，checkout 就还原那一行」——checkout 是**整文件**粒度；③ 事后想用 `git fsck` 捞回来（未提交编辑不在对象库，捞不到）。

**Seen 1×（2026-12-11）**——与 **L169**（空目录不是沙盒）、**L171**（暂存面比你以为的大）同族：都是「你以为作用域是 A，实际是 B」。

### L175 远端名不要凭印象敲——git 报的「权限/仓库存在」十有八九是名字错，别急着换凭据形态

**执行者**：2026-12-11 22:2x 主会话，FR-0051/FR-0052 合 master 后清理三条 lane 分支。

**规则**：
1. **敲远端名前先 `git remote -v`**。本仓只有 `origin`（Gitee）和 `github` 两个远端；`git push gitee --delete x` 的报错**尾部**是 `Please make sure you have the correct access rights and the repository exists.`，而**第一行**才是 `fatal: 'gitee' does not appear to be a git repository`。
2. **读到「权限 / 仓库不存在」先怀疑名字与 URL，不要先换凭据形态**。换形态会把一个错误繁殖成三个：`https://user:token@` → `remote: The token username invalid` + 403；Gitee OpenAPI 删分支 → `405 Not Allowed`（v5 根本没这个端点）；把 token 当用户名 `https://$TOKEN@gitee.com/...` → 挂在交互式凭据输入上等 180s 超时。
3. **可能等交互输入的命令一律带 `GIT_TERMINAL_PROMPT=0` + `timeout N`**，否则失败表现为「卡住」而不是「报错」。
4. **两端能力不同**：GitHub 有 `DELETE /repos/{o}/{r}/git/refs/heads/{b}`，Gitee v5 **没有**删分支 API，只能 `git push origin --delete <branch>`。

**证据**（2026-12-11 22:2x，三条 lane 分支清理，累计约 5 分钟）：
- `git push gitee --delete lane/...` → `'gitee' does not appear to be a git repository`（我读了最后一行，判成认证失败）
- `https://SongRenShuo:<token>@gitee.com/...` → `remote: [session-b24b8f9e] The token username invalid` + `403`
- `curl -X DELETE /api/v5/repos/.../branches/lane%2F...` → `{"message":"405 Not Allowed"}`
- `https://<token>@gitee.com/...` → 无 `GIT_TERMINAL_PROMPT=0`，180s 超时
- 最终 `git push origin --delete lane/fr0051-fr0052-integration` → **4.8s 成功**

**正例**：动手前 `git remote -v` 一眼；报错先读**第一行**（git 的 fatal 链是「原因在前、建议在后」）；所有网络侧命令默认 `GIT_TERMINAL_PROMPT=0`。
**反例**：① 只看报错最后一行就定性；② 定性成认证问题后连续换三种凭据形态（每一种都产生一个**新**错误，把排查面越摊越大）；③ 拿 GitHub 的 API 形状去套 Gitee。

**Seen 1×（2026-12-11）**——与 **L174**（还原的对象搞错）同族：都是「动作打在了错的目标上」，只是这次目标错在远端名，代价是 5 分钟与三条误判。

### L176 合并之后拿 `git diff <合并>^1 <合并> -- <路径>` 把自己刚改过的非代码资产对一遍——`git log -- 路径` 看不到合并里的回退，编译和测试也不会红

**执行者**：仅记性（待补）

**规则**：
1. **合并提交落下之后，对自己在合并前改过的非代码资产（`dev-support/` 脚本、systemd 单元、清单、文档）逐个跑 `git diff <合并>^1 <合并> -- <路径>`**。输出应当为空；出现「自己这边的行被改回去」，就是合并把改动冲回了旧版，当场修。
2. **判断「某笔改动还在不在」不要用 `git log -- <路径>`**。默认的历史简化只跟着最终结果走：一次把改动冲回去的合并，连同被冲掉的那笔提交本身，都不会出现在清单里。要看得加 `--full-history`，或者直接比 blob：`git ls-tree <合并>^1 <合并>^2 <合并> -- <路径>`。
3. **编译通过、定向全绿，不能当作非代码资产没被冲回的证据**。shell 脚本和配置不参与编译，也没有测试跟着红。入库的运维脚本要有能在本机跑的自测（本例事后补了 `dev-support/svbackup/test-svbackup.sh`），否则回退了多久都没人知道。

**证据**（2026-12-13 文档对账时发现）：
- 采集器五处修复的提交 `a8e8e6d09`（11-13 08:32 落定，260 行，blob `f6517ef93`）；同日 11:35 的合并 `d25e2a653`（并入 t-merge-preview-trio）：第一父是修复版，第二父是 11-12 的旧版（blob `7aa51b7a`，234 行），合并结果取了旧版。`git diff d25e2a653^1 d25e2a653 -- dev-support/svbackup/svbackup-collect.sh` 是 18 增 44 删。
- `git log -- dev-support/svbackup/svbackup-collect.sh` 只列出 11-12 的 `88ea0d2ca`；加 `--full-history` 才出现 `d25e2a653` 和 `a8e8e6d09`。
- 此后到 12-13，仓库里的采集器一直没有这五处修复（拿 `mysqldump` 当枚举客户端、`gs_dump` 不认 `PGPASSWORD` 等），照它重新部署会把 11-13 演练前修掉的 bug 带回去。找回时从当时的会话记录重放 11 次编辑，sha256 `fcf221dd…`，与 `a8e8e6d09` 的 blob 逐字节一致。找回与后续修复提交在 `434b25843`，经过见 `docs/架构设计/测试服务器备份与恢复体系-说明文档.md` §九。

**正例**：合并后对第一父 diff 一眼，空的才往下走；运维脚本配本地自测，改完先跑。
**反例**：① 以为「脚本入了库」就万无一失；② 用 `git log -- 路径` 判断改动还在；③ 合并后只跑编译和测试就宣布没有回退。

**Seen 1×（2026-12-13）**——与 **L92**（解冲突「整份取 theirs」会把对方已死的入口一起带回来）同族：都是合并把旧东西带回来，区别在这次的对象不参与编译，L92 的「合流后必须编译 + grep 已删入口」抓不到它。

### L177 `BasePlatformTestCase` 子类的用例写成 `testXxx`、不加 `@Test`——`@Test` 配反引号名一个都发现不了，点名跑时是一条「No tests found」的失败，容易被当成修复前读数

**执行者**：仅记性（待补）

**规则**：
1. **平台测试类（`BasePlatformTestCase` 及任何 `TestCase` 子类）的用例写成 `fun testXxx()`，不加 `@Test`**。JUnit 先按 JUnit 3 认 `TestCase` 子类，只收 `test` 前缀的方法；`@Test` 加反引号名的写法只用于不继承 `TestCase` 的普通 JUnit 4 类。
2. **新写的测试第一次跑，先确认它真的执行了**：`build/test-results/test/TEST-<类名>.xml` 里要有自己的用例名。控制台出现 `<类名> > junit.framework.TestSuite$1.warning FAILED`、正文是 `No tests found in <类名>`，是用例没被发现，不是红读数。
3. **修复前的读数要能说出「红的是哪条用例、报的什么」**，说不出的红不算数。

**证据**（2026-12-13，`WrapperPureSwitchChainPsiTest` 首跑）：
- 首跑 `13 tests completed, 2 failed`：一条是纯逻辑用例（真红），另一条是 `WrapperPureSwitchChainPsiTest > junit.framework.TestSuite$1.warning FAILED`；结果文件里 `<testcase name="warning">`，堆栈走 `JUnit38ClassRunner`。
- 改成 `testPureSwitchesNoWarningSqlUnchanged` / `testUnknownMethodWithConditionStillReported` 后 `14 tests completed, 2 failed`，红的是 PSI 用例本身（`checkSqlInjection() 是纯开关，不该被报成无法静态解析`）和纯逻辑用例，对照用例通过；修复后相关 120 例 0 失败（`bb4a70266`）。
- 同仓 510 个 `BasePlatformTestCase` 子类里 491 个是纯 `testXxx` 写法，首版新类是唯一一个只写 `@Test` 的。

**正例**：照仓内惯例写 `fun testXxx()`；跑完先看结果文件里有没有自己的用例名。
**反例**：① 给 `BasePlatformTestCase` 子类写 `@Test` 加反引号用例名；② 把 `No tests found` 的失败当修复前读数写进提交说明。

**Seen 1×（2026-12-13）**——与 **L153**（`--tests` 与任务自身过滤是交集，零匹配同样表现为 `No tests found`）同族：都要求「点名了」不等于「跑了」。

### L178 内测段转正按能力面重写整段时，独立条目和段首补账说明会被一并压掉；L121 只认 D 编号，看不见这一类

**执行者**：dev-support/check-lesson-changelog-mergedrop.py（发行清单 RC-P2b 第 2 条；配套 check-lesson-changelog-unwritten.py 列出改了 `src/main` 却没进过日志的提交，人工过目）

**规则**：
1. **内测段并进正式版段之后、打 tag 之前，跑一遍合并丢损审计**：`python -I dev-support/check-lesson-changelog-mergedrop.py`。退出 1 就是有条目被压掉，补回原条目，或在本版段首的对账说明里登记编号。
2. **补账说明和「不单独成条」的登记写在正式版段的段首**。放 `[Unreleased]` 或内测段，下次转正重写会一并压掉。
3. **对账不能只看 D 编号**。L121 查的是提交信息里的 `D\d{3}`；T- 任务名、提交号、「曾经成条、后来被并掉」的条目都不在它的面内。另跑一遍未入册清单，把改了 `src/main` 却没进过日志的提交逐条过目。
4. **引用内测段里的提交号之前先 `git tag --contains`**。内测段原引的提交可能不在任何 tag 里，是合入时被改写过的。

**证据**（2026-12-13 对账）：
- `2026.12.3` 转正时按能力面重写整段。对着发行 tag 复算：六轮内测段里有编号的 87 条条目，38 条整份 CHANGELOG 都找不到。D284~D302 被压成一句，11-30 那轮补账说明（`d4e5aafdd`）整段消失。
- L121 当时读数 `--base 2026.11.12` 是落账 47 / 缺账 63，逐号考古后 `4091f6512` 收口到 110 / 0。那只是 D 编号；`77ad5c896` 按本判据重审，又补齐 `2026.11.25` 与 `2026.12.3` 两段里 4 处对不上号的，存量 12 个正式版段清到 0 丢。
- 未入册清单：317 笔触及 `src/main` 的提交里按哈希或任务名对上 258 笔，其余 59 笔逐条过目，两条是用户可见、从没进过日志的改动：`2026.11.14` 的设置页「执行控制台」三档下拉（`bcf1529da`）、`2026.12.9` 的复制按钮文案（`935ff099f`）。前者的连带后果是文档站配置页的「界面与操作」表也缺这一行：同步轮按 CHANGELOG 逐条对照，日志里没有的想不起来去核。
- 转正演练（临时 worktree，把 `[Unreleased]` 原地改名为正式版段、抹掉两条的编号）：丢 2、退出 1；恢复后在场 15、退出 0。演练还抓出判据的一处过宽：只抹编号、标题不改的条目原本会被「同题」放过，已收紧（`742e1139c`）。

**正例**：每次转正后跑 RC-P2b 的三条对账，前两条退出 0 才打 tag；被取代的内测方案在段首说明里点名。
**反例**：① 以为 L121 缺账 0 就是对账完成；② 补账说明写回 `[Unreleased]`；③ 按能力面重写整段时顺手把任务名、提交号抹掉。

**Seen 1×（2026-12-13）**——与 **L121**（CHANGELOG 提交即回填在多路并行时漏账）同族：都是做了的事没进更新说明，区别在这次的条目写过，是转正重写时丢的。

### L179 夜间全量从绿变红先分「代码回归 / 工具漂移 / 环境」——`INTERNAL_API_USAGES` 会随新代码新增 internal 用法触发，插件侧先消 usage、平台确无公开替代时按 `OVERRIDE_ONLY` 先例放行并留证

**执行者**：仅记性（待补）

**规则**：
1. **夜间全量 `verifyplugin` / `marketplace` 变红，先拉失败 job 日志 grep `Verification failed with [` 定失败等级**，再对「上次绿的 commit → 本次 commit」的 `src/main` 增量看有没有新增该类用法；不要先重跑当 flaky。verifier 版本与 IDE 构建号两次一致，就是代码变了。
2. **`INTERNAL_API_USAGES` 与 `OVERRIDE_ONLY_API_USAGES` 是两个失败等级**：override-only 已豁免；internal 默认仍判红，新代码每新增一处 `@ApiStatus.Internal` 用法（如实现 internal 接口）就会把它从 0 顶起来，判红 `:verifyPlugin`，并连带 marketplace 253/263 的 provisioning 步。
3. **平台没给插件留公开的应用级启动点位**：`ApplicationInitializedListener`、`AppLifecycleListener.appStarted()` 都标 `@ApiStatus.Internal`，官方要求 `ProjectActivity` + 自己跟踪 once-per-application。确需 app 级启动（如 LightEdit 无 project 补注册）且无公开替代时，按 `OVERRIDE_ONLY` 先例把该等级移出 `failureLevel`，写清平台源码依据，权威门禁仍是 `verifyGate` + `verifyMarketplace`。
4. **改 `buildSrc` 后先用 `./gradlew help` 确认 buildSrc 编译**；完整 `:verifyPlugin` 要下 243/253/263 三套 IDE，离线环境会卡在 `idea:idea:<ver>` 依赖——这是环境限制，别当改动失败，如实登记「未跑」。

**证据**（2026-12-13，夜间全量两轮红）：
- run `49081380919`（master `d506c242b`）：`verifyplugin` / `marketplace 253` / `marketplace 263` 三条红，日志 `Verification failed with [INTERNAL_API_USAGES] problems`；verifier 1.411，IU-243/253/263 三档都报 `5 usages of internal API`。
- 12-12 绿（`c0dd722c`，12-12 02:32）：同 verifier 1.411、同 IDE 构建号，internal=0（只有 5 override-only）。
- 命中类 `McpApplicationStartupRegistrar`（`544652f5d`/`739ba4da4`，12-11 23:0x）实现 `com.intellij.ide.ApplicationInitializedListener`，5 处 internal 用法；该类不在 `c0dd722c`，12-11 深夜进 master，12-13 首跑带上。
- 平台源码：`ideaIC-243.28141.41-sources.jar` 里 `com/intellij/ide/AppLifecycleListener.java` 的 `appStarted()` 标 `@ApiStatus.Internal` 且注释要求用 `ProjectActivity`。
- 修法：`buildSrc/src/main/kotlin/mpv-verification.gradle.kts` 的 `failureLevel` 加 `INTERNAL_API_USAGES`；`./gradlew help` 编译 buildSrc EXIT=0。详见 `docs/经验总结/20261213-1655-夜间全量INTERNAL_API_USAGES回归与MCP应用级入口-经验总结.md`。

**正例**：绿→红先分型（拉日志定失败等级 + 对增量代码），工具/构建号一致就锁定代码回归；无公开替代时按既有先例放行并留证据。
**反例**：① 见红就重跑、当 flaky 压下去；② 把 override-only 已豁免误当成 internal 也豁免；③ 以为换 `AppLifecycleListener` 就绕开了 internal（`appStarted` 同样 internal）；④ 把离线缺 IDE 包当改动失败。

**Seen 1×（2026-12-13）**——与 `docs/经验总结/20261113-0845-夜间dialect腿连红根因与真机实例对外可达四层排查法-经验总结.md` 同族：夜间腿连红要先分「代码回归 / 环境 / 工具漂移」再动手，区别在 dialect 那次是环境、这次是代码引入 internal 用法。

### L180 多条车道各自编译过、合流后大批 `NoSuchMethodError` 是 Kotlin 增量编译残留，不是回归——`--rerun-tasks` 清不掉，必须删 `build/classes/kotlin` + `build/kotlin` + `build/tmp/compile*` 全量重编，并清 `build/test-results` 再读 XML

**背景**（2026-12-14，三条反向链 UI 一致性车道 `390b9b769` / `afd20b3de` / `f68df11f3` 合流）：`JavaCodeGenerator.generate(...)` 新增了 `EntityUsage` 参数（带默认值 ⇒ 生成新的 `generate$default` 桥）。三条车道在各自 worktree 里编译、测试全绿；`--no-ff` 合入集成分支后首次跑定向回归，**24 类 481 例里 144 例红**，报错统一为：

```
java.lang.NoSuchMethodError: 'java.lang.String ...JavaCodeGenerator.generate$default(..., int, java.lang.Object)'
```

**误判路径（我踩的）**：先怀疑「三车道语义冲突」，接着怀疑「合并丢了改动」，再试 `--rerun-tasks` 重跑——**仍然 144 红**（`--rerun-tasks` 只重跑任务，不清 Kotlin 增量缓存）。

**正解**：删编译产物再跑，一次转绿：

```bash
rm -rf build/classes/kotlin build/kotlin build/tmp/compileTestKotlin build/tmp/compileKotlin
./gradlew test --offline --tests "..." --console=plain
```

**第二个坑（同一次）**：清缓存后我读到「7 类 174 例、1 例 `NoClassDefFoundError: ...Test$用例名$Case`」，看着像真 bug——实际是 `build/test-results/test` 里**上一轮的旧 XML** 没清，读到了过期结果。过滤跑 `--tests` 时 Gradle 未必清空结果目录，必须 `rm -rf build/test-results/<task>` 再读。

**证据**：
- 合流后首跑：`classes=24 tests=481 fail=144`，全部 `NoSuchMethodError ... generate$default`；
- `--rerun-tasks` 重跑：同样 `fail=144`；
- 删 `build/classes/kotlin` + `build/kotlin` + `build/tmp/compile*` 后：`classes=24 tests=481 fail=0`；
- 中途误读旧 XML 的读数：`classes=7 tests=174 fail=1`（`NoClassDefFoundError ...$Case`），清 `build/test-results/test` 后消失；
- 收口 `testFast`：`524 类 5868 例 0 失败 8 skip`。

**正例**：多车道合流后大批同构 `NoSuchMethodError` / `NoClassDefFoundError`（且错误描述符带 `$default`、`$Case` 这类编译器生成名）⇒ 先当**编译产物残留**处理，删产物全量重编，再判是否真回归。
**反例**：① 见 144 红就去翻三条车道的 diff 找「语义冲突」；② 以为 `--rerun-tasks` 能清增量缓存；③ 清完缓存直接读 `build/test-results` 下残留 XML 当结论；④ 把 `NoClassDefFoundError` 当成测试代码写错。

**Seen 1×（2026-12-14）**

### L181 长任务编排口径：后台跑 + 完成通知唤醒，主控不 `sleep` 轮询；后台脚本必须自带三重硬边界（curl `--max-time`、循环上限、工具层 `timeout`）

**背景**（2026-12-14，用户当场纠正两次）：派完三个子智能体后我用 `sleep 290` 一轮轮轮询，中间一度已经看到 `completed` 又空睡一轮；用户两次点明——「尽量少 sleep，sleep 长了拖慢整个任务」「不是改前台阻塞，而是后台跑 + 自动回调/通知，不要阻塞主控」。

**口径（默认按此执行）**：
1. 长任务（编译、测试、CI、批量核实）**一律后台**：`run_in_background: true`，然后**结束本轮**，等完成通知唤醒，不原地等。
2. **不在会话里 `sleep` 轮询**。`sleep` 只允许出现在**后台脚本内部**（后台定时器不占主控），主控的 `sleep` 是纯浪费。
3. 后台脚本自带**三重硬边界**，缺一就可能挂成僵尸：
   - 网络：`curl -s --max-time 20 --connect-timeout 8`（curl **默认无超时**，半开连接会一直挂着——这才是真正的僵尸来源）；
   - 循环：`for i in $(seq 1 N)` 明确上限，到点 `echo "TIMEOUT ..."` 退出；
   - 工具层：Bash 的 `timeout` 参数（**上限 600000ms**，超了直接报参数错误）。
4. `run_in_background` **不给 `timeout` 就没有默认超时**——唯一边界来自脚本本身，别指望工具兜底。
5. 通知能力不对称：后台 **shell** 结束会推「background task finished」提醒；**子智能体（Task）目前不会**（Alma 0.4.2678 实测），只能 `alma subagent list` / `TaskOutput` 兜底，或干脆把 agent 的产物落盘再让 shell 去等。

**证据（2026-12-14 实测）**：
- 第一版 watcher：无 `--max-time`、60 轮 × 30s；8.5 分钟时按循环上限打印 `TIMEOUT waiting CI (8.5min cap)` 正常退出 —— 循环上限有效；
- 第二版：`--max-time 20 --connect-timeout 8` + 17 轮 × 30s + 工具层 `timeout: 1200000` ⇒ **被工具拒绝**（`timeout` 最大 600000），改成 600000 后正常；
- 前台阻塞版（`./gradlew testFast` 7m24s）：结果对，但**整轮 7 分钟主控不可用**，正是用户不想要的形态。

**正例**：起后台 shell 后立刻结束本轮，靠完成通知续上；脚本内 `curl --max-time` + 循环上限 + 工具 `timeout` 三层兜底。
**反例**：① 主控 `sleep 290` 轮询；② 已经看到 `completed` 还继续睡；③ 后台脚本里裸 `curl`（无超时）；④ 以为 `run_in_background` 会自动超时；⑤ 指望 Task 子智能体完成时自己弹通知。

**Seen 1×（2026-12-14）**

### L182 两条各自全绿的车道，断言可能互斥：合流后必须跑全量（定向包绿不等于合流绿）；断言别写 `contains("t.")` 这种会被注释命中的宽串

**现象**（2026-12-14）：`lane/select-star-projection` 合入 master 后 `testFast` 530 类 5927 例里 **2 例红**，都在 `SqlTokenizerQuotedColumnTest`：
- `生成投影_双引号列名不应变成 AS 别名`：`expected:<[t.]"signal",id> but was:<[]"signal",id>`
- `生成排序_双引号列名应按列排序`：`code.contains("t.\"signal\"")` 不再成立

**根因**：两条修复来自**不同车道、从未在同一分支共存**过——
- BB-0007（`2fe9fc6b8`，`SqlTokenizer` 车道）写用例时，生成侧**保留**主表别名，所以断言里带 `t.` 前缀；
- `T-FromAliasResidue`（`dd210400f`，反向生成车道）后来把主表别名**统一剥除**（MP 无法表达表别名，产物注释就写「已剥除 t.」）。

两条各自跑绿、各自 CI 绿，合到一起断言就是过期契约。**这不是回归，是断言没跟着新契约走**：双引号列名本身仍然正确（`"signal"` 没变成 `AS` 别名），只有别名前缀没了。

**处置**：把断言改成新契约（`"signal"`/`orderByDesc("\"signal\"")`），并补 `assertFalse` 钉「不带别名前缀」，把两条契约同时钉住。

**第二个坑（我当场又踩了一次）**：新加的 `assertFalse(code.contains("t."))` 直接红了——因为生成代码的**头注释**里就有「已剥除 t.」。宽串断言会命中注释/文案。改成 `code.contains("\"t.")`（Java 字符串字面量开头）才对。

**口径**：
1. **跨车道合流必须跑全量 `testFast`**，不能拿「各自车道的定向包都绿」当合流结论；两套独立绿灯的断言集在语义上有交集冲突的可能。
2. 断言要钉「可辨识的形态」（字面量开头、完整方法调用片段），不要钉会被注释/说明文案命中的宽串。
3. 冲突若是**契约演进**造成的，改断言而不是回退产品行为；同时把旧契约的残留检查（不带别名）显式补上，避免下一次只改一半。

**Seen 1×（2026-12-14）**

### L183 同一能力的两个入口要分别验收：修好 Action 不等于修好工具窗（`SqlToJavaPanel` 的 QUERY 早退分支曾漏改）；跑 GUI 验收前先把「缺的语料」补进 demo

**现象**（2026-12-14 沙盒验收）：`T-QueryModeEntityType` 只改了**右键 Action** 入口（`ConvertSqlToJavaAction:81-95`：QUERY 档也查主表实体），**工具窗口面板**仍留早退分支 `SqlToJavaPanel.kt:1115`（注释自称「未完成项」）⇒ 同一 SQL 在两个入口产物不同：面板给 `QueryWrapper<CarDeviceInfo>`（表名推断占位类），Action 给真实实体。计划册写「已实施」、测试也全绿，因为测试只覆盖生成层与 Action 路径。

**口径**：
1. **验收清单要按「入口」列，不按「能力」列**：同一能力有几个入口（工具窗 / 右键 Action / 快捷键 / 设置页）就要几行，各自有判据。只验一个入口就宣布通过，等于把另一个入口的缺陷留到线上。
2. 代码里出现「未完成项」「暂时落在 X 入口」这类注释，本身就是待办信号——grep 这类词比读计划册更早暴露缺口。

**配套两条机械坑**：
- **`Settings` 搜索索引不到插件的自定义 Configurable**（输 "SQL Visualizer"/"MyBatis" 都 "Nothing to show"），GUI 改设置这条路基本堵死。可靠做法：正常退出 IDE 后直接改沙盒 `config/options/<plugin>.xml`（本仓 `mp-sql-visualizer.xml`，`<component name="MpSqlVisualizerSettings">` 下加 `<option name="sourceFrameSkipPrefixes" value="..."/>`）再重启。
- **合成点击的坐标必须按真实像素算**：`pyautogui.screenshot` 出的是 1920×1080，但把图丢给多模态看会被缩放成 1600×900——按看到的位置估坐标会整体偏 1.2 倍，点出来的却是别的页签/别的控件（本轮白点了三次页签）。

**另**：验收需要的形态在 demo 里没有时，直接补语料比「记录为平台受限」划算——本轮给 demo 加了独立构建的 `selfdev-jar-framework-lib`（刻意不列进根聚合 `modules`，只以依赖 JAR 上 classpath），才第一次在真机上把 F1（显示=跳转同源）与 F3(c2)（`⚠无源码，不可跳转`）同时测出来。

**Seen 1×（2026-12-14）**

### L184 把 resolve 判定换成「文本浅判定」做快趟门，必须补类型兜底；真机验收要用探针补语料找假阳性

**口径**：
1. **快趟门「形似判定」不能只看名字**：PerfSweep36 券03 把 `JpaGutterLineMarkerProvider` 的 Map 参数门从 `MapParamsQueryLocator.isAnchor`（会 resolve 实参类型）换成 `ArgResolver.looksLikeMapArgument`（文本浅判定）后，`PsiReferenceExpression` 分支只看变量名含 `param`/`map` ⇒ `countByParams(String paramStr)` 这类同名实参被放行，gutter 出图标、点击只弹「SQL 未在光标处找到可预览的 SQL 源」（死图标）。旧代码 resolve 出 String 会拒，所以是新回归。**修法**：名字词根门之后加一道零 resolve 的声明类型文本门（沿祖先链取 `typeElement.text`，简单名须 ∈ 类型白名单或以 `Map` 结尾；取不到声明保守拒——宁可漏判去点击链补判，不出死图标）。
2. **单元测试只覆盖了「门放行 → 点击链必出预览」的正向枚举，抓不到假阳性**：要专门补「名字命中白名单但类型不是 Map → 不出图标」的负向用例（gutter 级断言最好），否则这类回归只有真机探针能发现。
3. **真机验收要敢在 demo 里补探针**：在 `MapParamsJpaController` 临时加 `private long countByParams(String paramStr)` + 调用点，一眼看出死图标；验完 `git checkout --` 还原。补探针比只跑既有语料更能抓到边界回归。

**另两条机械读数**：
- `looksLikeMapArgument` 原实现大小写敏感（`contains("param")`），`pageParam`（大写 P）反而不命中、`paramStr` 命中——误放行只限全小写词根名；修复时顺手把词根门改 `ignoreCase = true`（`queryMap` 这类驼峰也能进类型门），属于既有漏判的顺手修。
- 工作树里起沙盒要先 `cp -r record/robot-plugins`（gitignored）并把 `.local/accept1214.init.gradle`、启动脚本按工作树路径改写，否则 `runIde` 报「缺少 robot-server，请运行 python record/bootstrap-robot-server.py」。

**Seen 1×（2026-12-14）**

### L185 自更新「先卸后装」必须做装载前预检；插件注册落在非动态 EP 上会让新版装不上

**口径**：
1. **「能不能动态卸载旧版」和「能不能动态装载新版」是两套平台判据**：`DynamicInstallSupport` 原先只过卸载预检（`allowLoadUnloadWithoutRestart` / `validateCanUnloadWithoutRestart`），而新版描述里的非动态 EP 只有装载判据看得见。于是「先卸后装」在 2026-12-15 真机上演成：旧版卸载成功 → 新版被平台以 `is not unload-safe because of extension to non-dynamic EP com.intellij.applicationInitializedListener` 拒绝 → 回退的启动脚本只写 `action.script` ⇒ **运行中的 IDE 里插件直接消失，只能重启**（用户报「更新后插件被卸载掉」）。
   修法：卸载前用 `DynamicPlugins.validateCanLoadWithoutRestart(descriptor)` / `checkCanLoadWithoutRestart(descriptor)`（262/263 有、243 无 ⇒ 跳过）预检；描述符取不到或平台拒绝就**不碰旧版**，直接走「重启生效」。
2. **一切「先破坏后重建」都要先问「重建会不会失败」**：批量替换、就地迁移、目录覆盖同理。失败路径必须能回到未破坏状态，否则最坏结果不是「没更新」而是「东西没了」。
3. **守卫豁免名单不是免死金牌**：`PluginXmlExtensionPointResolutionTest` 的 `restartOnlyEps` 里挂着 `applicationInitializedListener` 时，守卫天天绿、事故照样发生。豁免必须写明「为什么没有 dynamic 替代点位」，且能清就清——同一能力改挂 `applicationService preload="true"`（243/253/262/263 全 dynamic）后语义等价（preload 服务构造期把 `sync()` 排到 EDT 之后）。
4. **选点位顺手看注解**：`ApplicationInitializedListener` 还标着 `@ApiStatus.Internal`（2026-12-13 nightly `INTERNAL_API_USAGES` 因此红 5 处），换点位时一并清掉，别留第二个坑。

**另**：内测清单与 `update.json` 必须同版同址（`UpdateChannelSyncGuardTest`）——用户手工 revert 其中一个时，另一个要同步回退，否则每次推送都红。

**Seen 1×（2026-12-15）**

### L186 热装卸时的 `EpBasedConfigurableGroup … notification took too long` 是平台设置树重建，不是我们的慢监听器

**口径**：
1. **先看栈再动手**：`ExtensionPointImpl.notifyListeners$withEdtTimeQuotaCheck` + `unregisterExtensions/registerExtensions` + `DynamicPluginsSupportImpl.unloadGroups/loadGroups` ⇒ 慢的是**平台**在插件装卸时重建设置树，`Plugin to blame: <我们>` 只是「本次装卸的是谁」的标注。
2. **机制**（263 反编译）：`EpBasedConfigurableGroup.createListener()` 挂 `applicationConfigurable` / `projectConfigurable` 的 change listener，通知体把全 IDE 的 `ConfigurableEP` 重新收集一遍（几百个，含其它插件），单次 0.4–0.6s；**只在设置对话框打开时**才有人监听——从设置页点安装必然复现。
3. **别拿「合并 Configurable」当解法**：通知是**按 EP** 触发的，我们 9 条 Configurable 声明只落在 2 个 EP 上（观察值 2–3 次/阶段），合并到 2 个注册收益≈0。要 SEVERE 归零只能改触发面（把「立即安装」从设置页挪到通知/状态栏，对话框不开就不重建），属产品改动。
4. **首次成功热更新才会看见它**：装载失败的更新根本走不到 `registerExtensions`，所以「以前没这条日志」不等于它是新回归——先确认这次是不是第一次装成功。

**Seen 1×（2026-12-15）**

### L187 沙盒真机验收的「环境前置」必须当阻断闸逐条跑，不能凭经验边踩边补

**执行者**：`dev-support/check-sandbox-preflight.py`（只读 + `--self-test` 三判据改坏各红一次；2026-12-15 落地）

**现象**（2026-12-15 补测 FR-0061/T3 多候选弹框）：我读完 `ide-ui-acceptance` skill 凭经验直接起沙盒，结果它写清楚的前置一个个踩了一遍——① 首启 .idea 无工程模型，Ctrl+Shift+N 搜 `R2954AoImp` 得 "Nothing to show"（skill L165 陷阱），没把「起完先查工程模型」当阻断闸，直接进 GUI 试，白起一轮沙盒；② `callSiteSqlPreviewEnabled` 默认关，skill 明写「非默认设置直接写 `config/options/<plugin>.xml` + 重启，别赌 GUI 勾选」，我却在设置搜索框（搜字段文案"调用处"搜不到）、SDK 下拉、折叠树里磨了十几分钟；③ 没做 IDE 置顶 `SetWindowPos(HWND_TOPMOST)`，Trust 弹窗被 magpie 盖住、nohup 黑控制台挡 IDE，又花几轮 `AttachThreadInput` 才掰回前台。每个坑 Skill 里都有，是态度问题不是不知道。

**口径**：
1. **Skill 的「环境就位」是 checklist，不是背景读物**：起完 runIde 进 GUI 前，先逐条打勾——并行任务登记、沙盒 `autoReload=false`、在役包 javap 核符号、Project SDK 已配、工程模型已导入、非默认设置已落盘、IDE 置顶+提权探针。任一不过先修环境，别进 GUI 试「说不定能用」。
2. **工程模型判据别只认 `modules.xml`**：2026-12-15 实测新版 IDEA 对 Maven 多模块工程**不写 modules.xml**，模块清单在 `compiler.xml` / `workspace.xml`（`<module name=.../>`），GUI 搜索照样可用。判据扫 `.idea/{modules,compiler,workspace}.xml` 任一含 `<module name=` + idea.log 有 `updateAllMavenProjects`；只看 modules.xml 会假红（本脚本第一版就踩了这个，self-test 后修正）。
3. **非默认设置写文件，不赌 GUI**：插件自定义 Configurable 的设置搜索索引不到（搜字段名/文案都 "Nothing to show"），GUI 勾选还要跟折叠树/IME 斗。正常退出 IDE 后写 `config/options/mp-sql-visualizer.xml`（`<component name="MpSqlVisualizerSettings">` 下 `<option name="callSiteSqlPreviewEnabled" value="true"/>`）再重启，一次到位。
4. **Trust 弹窗被盖住的正解**：ctypes `SetForegroundWindow` 默认 int 参数会把 64 位 HWND 截断、静默失败；要设 `restype=c_void_p` + `argtypes` 并用 `AttachThreadInput(GetCurrentThreadId(), 前台线程, True)` 再 `BringWindowToTop`。nohup 起的 gradle 黑控制台会挡 IDE，先点 × 关掉。

**Seen 1×（2026-12-15）**

### L188 知乎回答自动化：gif 能不能传先看尺寸、插图没成别接着贴、查「答过没有」要走个人主页（折叠回答不在问题列表里）

**口径**：
1. **知乎 gif 上传失败是静默的，尺寸是门**：1440×1036 / 788KB 的 `wrapper-preview.gif` 在写回答、编辑回答两条路都传不上去（60s 不出现「已上传」、不出现 figure，无 toast）；1280×920 的 `xml-preview` / `wrapper-params`、1266×913 的 `mcp-agent` 秒过。选图先看宽高，别只看体积。
2. **写回答流程里 `setInputFiles` 到 `input[type=file][accept*="image/gif"]` 是能用的**（2026-12-17 4 篇成功插图），手册 11-26「编辑器插图做不到」的旧结论只对当时那次有效；**但编辑已发布回答时同一条路不生效**——要走工具栏「图片」→ 弹窗「本地图片上传」的 `input[accept="image/*"]` → 等弹窗出现「已上传 1 张图片」→ 点「插入图片」。
3. **图没插上就别继续贴后半段**：上传失败时编辑器里没有 FIGURE 块，此时「点最后一个 block 再 insertText(后半段)」会把后半段点进同一段的中间，发布后正文只剩 179 字且顺序错乱（2026-12-17 实测）。判据：blocks 里出现 FIGURE 且 `img.src` 以 `http` 开头再贴后半段；发布前打印 blocks 的 tag/长度自检；打乱后只能「编辑回答」→ 全选清空 → 重贴 → 「提交修改」。
4. **查「这题答过没有」要看个人主页回答列表，别看问题回答列表**：被知乎折叠（`is_collapsed=true`）的回答不在问题的 answers 列表里，问题页只剩「查看我的回答」、没有「写回答」按钮（同题也不能答第二次）。`/api/v4/members/<url_token>/answers?limit=20&offset=0&include=data[*].question.id,question.title,is_collapsed` 能直接看出答过没、折叠没。

**另两条机械读数**：
- 邀请回答列表接口：`/api/v4/me/invitations/questions?limit=20&offset=N&include=data[*].inviters[*].is_following,is_followed;data[*][question].created,answer_count,visit_count,detail,excerpt&filter_by=`（1446 条翻 72 页拿 1423 条，`page.fetch` 可行）。
- 回答复核用 `/api/v4/answers/<id>?include=content,author.name,voteup_count`（`hasImg` 判 `<img|<figure`、`hasName` 查正文），比读页面文本可靠。

**Seen 1×（2026-12-17）**

### L189 动构建脚本（buildSrc/*.gradle.kts）的合流门禁必须加跑 BuildScriptEnvCheckPhaseGuardTest（L94 守卫）

**Seen 1（2026-12-17）**：T-DemoLayoutSync lane 在 `mpv-testing.gradle.kts` 顶层把 demo 布局表解析写成 `associate { ... require(cols.size == 2) { ... } }`，旁边就是 `File(...).readLines()` 探测——正是 L94 点名的「配置期环境硬校验」形态。合流前跑的最小门禁只有 `GuardSelfTestCoverageMetaGuardTest`（12-11 拍板的 34s 口径），`BuildScriptEnvCheckPhaseGuardTest` 不在面内，本地全绿、CI fast(2) 才红（run 49985960649，AssertionError at :122「违规 1 处」）。

**规则**：改动落在 `buildSrc/` 或任何 `*.gradle.kts` 时，合流前门禁在元守卫之外**加跑** `./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.BuildScriptEnvCheckPhaseGuardTest"`（约 +40s，比 CI 红一轮重推便宜得多）。修法照 L94 药方：配置期只宽容解析（坏行收集成列表过 `inputs.property`），格式硬校验（require/error/throw）挪进 `doLast` 执行期点名；本例修复见 `b4a7452`（CI 复跑 run 49989644131 全绿）。

### L190 用 `drainRequestsInTest()` 模拟到点的用例，延迟别设 1ms——Linux 上会在排空前就被池化线程跑到点

**Seen 1（2026-12-29）**：FR-0067 合并验收在 Ubuntu 本机复跑同九套件时，`log.LogToSqlPanelTest.testFR0066默认调度器_真Alarm到点后自动转换` 必红（全量轮、单类重跑、单例重跑各一次，断言 `真 Alarm 到点后应自动还原出 SQL：` 结果区为空），Windows 侧与 CI（Windows runner）29/0 绿。根因＝该例 `autoConvertDelayMs = 1`：1ms 到期动作先由 `POOLED_THREAD` 跑到点，`autoConvert()` 见非 EDT 走 `invokeLater` 排队（EDT 正被用例占着断言，跑不到）；`Alarm.drainRequestsInTest()` 只排空仍在 `requests` 表里的在途请求，此刻表已空。**规则**：凡靠 `Alarm.drainRequestsInTest()` 模拟「到期」的用例，防抖窗设成远超用例时长的值（本例 1 → `60_000`，语义不变：到期动作仍由 drain 同步排空），不要用 1ms 赌调度线程没抢跑；修法与三行注释见 `src/test/kotlin/cn/song/mybatisplus/visualizer/log/LogToSqlPanelTest.kt`（2026-12-29）。

### L191 Linux 沙盒真机验收：别在 IDE 运行中杀 fcitx5（AWT XIM 卡死），键盘文本走剪贴板

**Seen 1（2026-12-29）**：Ubuntu/X11 上跑 262 沙盒做 FR-0067 真机走查时，`xdotool type` 被 fcitx5 吞空格/换中文词；为绕开 IME 杀掉 fcitx5 后，IDE 立刻冻住——`jstack` 实证 `AWT-XAWT` 线程 RUNNABLE 停在 `XlibWrapper.XFilterEvent`（native），EDT 等 `awtLock`，`idea.log` 停写，threadDump 目录名 `XInputMethod.setXICFocusNative-20sec`。**规则**：① Linux 沙盒直启 IDE 时用 `env -u XMODIFIERS -u GTK_IM_MODULE -u QT_IM_MODULE` 让 AWT 不连 XIM，且运行中不杀/不重启 fcitx5；② 文本输入别用 `xdotool type`（会乱序/吞空格），装 `xclip` 后 `printf '…' | xclip -selection clipboard -i` + `Ctrl+V`；③ 262 沙盒 `prepareSandbox` 会清空 `config/disabled_plugins.txt` 并弹 `Your Ultimate trial has ended`，写回 `com.intellij.ml.llm/com.intellij.modules.ultimate/com.jetbrains.codeWithMe` 后复用 runIde 生成的 IDE 命令行直启（见 `.agents/skills/ide-ui-acceptance/SKILL.md` 2026-12-29 条）。

### L192 FR-0068 三个机械坑：wrap 根标签必须带闭合 >、DOM Short 常量不能用 is、WriteCommandAction 四参重载要显式 Runnable

**口径**：
1. **给语句体包 XML 根标签时根标签必须自带闭合 `>`**：`"<__mpsv_fmt__" + text` 少写 `>`，解析器把首段文本并进标签名，所有动态用例静默全部回落（无异常、只有产物不对）。写 `"<__mpsv_fmt__>$text</__mpsv_fmt__>"`，单测必须含「标签旁文本段应重排」的正向断言才能暴露回落。
2. **DOM nodeType 是 Short 常量，`when (child) { is Element -> ...; Node.TEXT_NODE -> ... }` 编不过**（`Node.TEXT_NODE` 是 Short，`is` 只能比类型）。按 `child.nodeType == Node.TEXT_NODE`（及 `CDATA_SECTION_NODE`）逐值比较。
3. **`WriteCommandAction.runWriteCommandAction` 带命令名必须用四参重载 `(project, name, null, Runnable)`**：Kotlin lambda 直传会解析到三参重载、编译报一串「Cannot infer type parameter V」。显式 `Runnable { ... }`。测试反射调 private 实例方法别用 `getDeclaredField("INSTANCE")`（object 的字段形态不符），直接 new 一个实例。

**Seen 1×（2026-12-29，FR-0068 lane）**

### L193 折叠指纹做「格式化等价闸门」必须同时归一标签边界旁空白与关键字大小写，否则合法重排被误拦

**口径**：
1. 格式化产物在动态标签旁会多出段尾空格/换行（`... #{x} </if>` ↔ `... #{x}</if>`），折叠指纹若只折叠空白 run 不归一「`\s+<` / `>\s+`」，文本段合法重排会被判语义变化、闸门放弃写回（输出=原文，表象是「格式化不生效」）。
2. 关键字大小写同理：内核会把 `select` → `SELECT`，折叠指纹必须大写化归一（token 级字面量保真由内核单测兜住，指纹只看语义 token 序列）。
3. 排障手法：闸门拦截时输出=输入，且各指纹单独比较都相等（探针拿的是最终输出而非内部 result）——给 safetyCheck 每步加临时打点（System.err → test XML 的 system-err）跑一次探针测试再摘掉，10 分钟定位 vs 猜半天。占位符词法照 MyBatis GenericTokenParser：首个未转义 `}` 闭合、`\` 转义跳过、未闭合不视作占位符。

**Seen 1×（2026-12-29，FR-0068 lane）**

### L194 把「已有规则」接进 CI 时，判据的收敛比覆盖更重要——不收敛的机械面会连坐出一片假红

**执行者**：`dev-support/check-lesson-touched.py`（本守卫自身 `--self-test`，落地 2026-12-30）、CI `test-fast(1)` 的「LESSONS × 守卫」step

**证据**：T-LessonTouched（2026-12-30）把 `docs/LESSONS.md` 的 `执行者:` 字段接到推送轮（改动了某守卫**逐字点名**的文件却没动该守卫即报红）。首版判据"改动文件落在该守卫声明的扫描路径下"直接接上，逐笔回放最近 80 笔提交得出 **4 条 A 档红**，逐条核实**全部为假红**，每一类都逼出一条收敛规则：

1. **扫 `src/test` 的守卫不参与**：`GuardSelfTestCoverageMetaGuardTest` 声明扫 `src/test/kotlin`，于是任何改动测试文件的提交都被判"踩了它的面"。实测 `579192a5f`（只改 `FormatSourceSqlAction.kt` 与其测试）被一次连坐 **4 条 L 规则**（L13/L87/L151/L172）。语义上元守卫关心的是"新增守卫有没有登记"，不是"每改一个测试都得动它"。
2. **超宽面（`src/main`、`src/main/kotlin`、仓库根）不参与**：这类面覆盖全仓，任何改动都命中，判据等于恒真。
3. **合成夹具路径剔除**：守卫为自证写的假路径（`Synthetic.kt`/`SyntheticDefaultValued.kt`/`Fake.kt`/含 `$` 插值的 `log/$name`）不是真实源码位置，留着会让判据指向天上有地上无的文件。
4. **目录面不进硬红档，只收逐字点名的具体文件**：`OptionalDependencyThrowableGuardTest` 守 `src/main/resources/META-INF`（整个目录），而 L7 讲的是"类链接期必须 `catch(Throwable)`"。于是 `de08b6e49`（FR-0068 lane 合入，往 `plugin.xml` 注册 action）被判"改了 L7 的守卫面却没动守卫"——**语义完全无关**。收敛后参与硬红档的守卫从 33 降到 25。
5. **merge commit 整个跳过**：`6b94ec596`（`merge(master): 同步 master 到 FR-0067 车道`）用 `git diff base..merge` 带进整条 lane 的改动、加 `--first-parent` 仍带进 **23 个文件**（含别人改的源码）、退到 `head^1..head` 同样无效（它算的就是合进来的内容）。merge 里的改动不是本笔产生的，追着它报红只会制造假红。

收敛后同区间读数：最近 80 笔 = merge 跳过 9 / A 档红 **1** / B 档提醒 15 / 静默 55；唯一那条 `26febb437` 逐条核实为**真红**（改了 `LogToSqlPanel.kt`——在 `CallbackConsumptionWiringGuardTest` 逐字点名清单内——却没动该守卫，正对 L39「改回调接线必须枚举全部消费点并接源码护栏」）。

**正例**：接一条"历史规则 → 新改动"的机械闸门前，先**用真实历史提交回放验证**，把每条红逐条人工判定真假；判据宁窄不宽——**漏报是欠账，假红是噪音**，而噪音会让整条闸门被无视。收敛条件必须写成代码里的不变量（`surface_of` / `hard_surface`）并各自配自证用例。**反例**：按"覆盖面越大越好"一口接上，然后靠"先别管误报、慢慢调"上线——实测首版 4 条红全假，若就这样推上去，第一次真实提交就会被误判、第二次就有人开始 `--no-verify`。

**接入成本实测（不拖慢 CI 是硬约束）**：塞进已有 `fast` job 的 slice 1，**不新开 job**（新 job 白付检出+JDK+缓存 1~2 分钟）；脚本 CI 实际 **1.0s**；`fetch-depth: 0` 使该腿检出从 13.0s → 14.0s（**+1s**）；合计每轮 **+2s**，且落在非关键路径腿（fast 490s vs 最慢分片 652s）。`if: matrix.slice == '1'` 保证另一条 slice 为 skipped、不跑两遍。**配套坑**：本 job shell 是 pwsh，原生命令的非零退出码不会沿管道传播，step 里必须显式 `$code = $LASTEXITCODE; exit $code`，否则闸门永远绿。

**Seen 1× (2026-12-30)**

### L195 「源码形态断言」必须剥注释后再扫——`src.contains(...)` 会被 KDoc 里写的反例打红

**执行者**：`ui/gutter/PositiveCacheCapGuardTest2.kt`（本规则自身的形态判据）、`mcp/McpApplicationStartupRegistrationTest.kt`（`codeLines` 过滤）

**证据**：T-PerfSweep37 券02（2026-12-30）把 MCP 注册从 `application.invokeLater` 改到 `AppExecutorUtil.getAppExecutorService().execute`。改动后按惯例在 KDoc 里写明「**为什么不是 invokeLater**」——注释中自然出现了那个被否决的 API 名。然后守卫测试 `assertFalse(src.contains("invokeLater"))` **直接红**，报「不得再用 invokeLater」，而生产代码里早已没有它。同一次提交里 `assertFalse(src.contains("registerExtension"))` 也因同样的原因连红（KDoc 提到「不要再自己调 registerExtension」）。

两次踩坑的共同形态：**守卫要断言的是「代码里没有 X」，实际断言的是「文件里没有 X」**，而注释正是最该出现 X 的地方（写反例、写历史、写为什么否决）。

**正例**：源码形态判据一律先剥注释再扫——按行过滤 `trimStart()` 后 `startsWith("//")` / `startsWith("*")` / `startsWith("/*")` 的行，再在剩余代码行上做 `contains`。本仓 `dev-support/check-lesson-*.py` 与 `GuardSelfTestCoverageMetaGuardTest` 的语料判据早就是「剥注释后匹配」口径，源码形态守卫却漏了这条。**反例**：用 `src.contains(...)` 直扫全文；或者在 KDoc 里为了「解释清楚为什么不用它」把被否决的写法写上——后者是最自然的注释习惯，也因此是最容易打红自己的写法。

**配套读数**：本轮三次反向验证（删 `perfLoggedKeys.clear()` / 退回 `invokeLater` / 撤 `isMapperFile` 收窄）**各恰 1 红**，说明剥注释后判据灵敏度没有被削弱。

**Seen 1× (2026-12-30)**

### L196 跑 Gradle 的三条硬约束：`--tests` 要限定 `:test`、别中途硬杀、同 JVM 连跑多个平台测试类会假崩

**执行者**：`dev-support/check-lesson-gradle-via-retry.py`（既有，本规则扩充其适用面）

**证据**：T-PerfSweep37（2026-12-30）一个任务内连踩三次，每次都不是代码缺陷：

1. **`./gradlew test --tests "X"` 会打到子项目**：报 `:engine-jar:test FAILED — No tests found for given includes: [X]`。根项目与 `engine-jar`/`sql-visualizer-agent` 是不同 test 任务，`--tests` 过滤器沿任务名传播到所有同名任务。修法：写 `./gradlew :test --tests "X"` 显式限定根项目。
2. **`KillShell` 硬杀跑着的 Gradle 会留坏增量缓存**：杀掉第二个并发编译后，`compileTestKotlin` 报 `Internal compiler error: Exception during IR lowering`，根因 `FileNotFoundException` 指向 `C:\Users\...\.config\alma\scratch\kotlin-backups.../599.backup` —— 即增量编译的类文件备份已被写坏。修法：`rm -rf build/kotlin/compileTestKotlin build/classes/kotlin/test` 后重跑（本轮耗时约 6 分钟）。**两个 Gradle 不要并发跑**（会争 `build/` 与 kotlin-backups 目录）。
3. **同 JVM 连跑多个 `BasePlatformTestCase` 子类会 `Gradle Test Executor FAILED`**：本轮四类测试合跑崩过一次、元守卫与另一类合跑崩过一次；`build/test-results/test/` **缺对应 xml 且无 `<failure>` 元素**。判据：先看有没有 xml / 有没有 assertion failure —— 两者都无而 executor 报 FAILED，按 JVM 资源问题排查（分两批跑或单独跑），**不要当代码缺陷去改测试**。本轮单独跑与分两批跑均全绿。

**正例**：看到 `BUILD FAILED` 先分三类归因——① 有 `<failure>` 是断言红（看代码）；② 有 xml 无 failure 是配置/过滤问题；③ **无 xml 是 JVM 层**（资源、缓存、进程争用）。**反例**：把 ③ 当 ① 去改被测代码或测试断言，越改越远（本轮两次差点走这条）。

**Seen 1× (2026-12-30)**


### L197 新建测试类若文件名不以 `Test.kt`/`Test.java` 结尾，CI 上永远不会跑——而且绿得毫无破绽

**执行者**：`convention/TestClassNamingDiscoveryGuardTest.kt`

**证据**：T-PerfSweep37（2026-12-30）新增 `PositiveCacheCapGuardTest2.kt`。`buildSrc/.../mpv-testing.gradle.kts:389-390` 的类发现只认两种后缀：

```kotlin
file("src/test/kotlin").walkTopDown()
    .filter { it.isFile && (it.name.endsWith("Test.kt") || it.name.endsWith("Test.java")) }
```

而 `fastBucketClasses`（:419）与 `discoveredTestClasses`（:837）**都**从这份清单派生 ⇒ 不合规命名的测试类**同时掉出快桶与 5 个分片**。本地 `./gradlew :test --tests X` 正常全绿（Gradle 自己的过滤器不看文件名），CI 上一次都不执行，且**不报任何错**。

取证方法（这次是靠 artifact 反算才发现的）：CI run `52782054209` 八个 job 全 success，下载三处 artifact —— 分片 `shard-xml-1..5` **647** 个 XML + 快桶 `fast-xml-1..2` **546** 个 = **1193**，恰好等于 `dev-support/test-shard-weights.tsv` 的 **1193** 类（覆盖数闭合）。但 `find . -name "*PositiveCacheCapGuardTest2*"` 为空，而同包的旧类 `PositiveCacheCapGuardTest` 在 `s1/` 有 XML —— 对照成立，结论是「在被发现这一步就丢了」，不是分配失衡。改名 `PositiveCacheCapFamilyGuardTest` 后才会被捞到。

**为什么最危险**：这条缺口的所有常规信号都是绿的 —— 各分片 `BUILD SUCCESSFUL`、`fast (1)` 的「LESSONS × 守卫」step success、8/8 job success。**没有任何地方会为此亮红。**

**正例**：新增测试类后，除本地 `--tests` 跑通外，还要确认它**进了 CI 的类集**。最省事的自证＝查 CI artifact 的 XML 文件名集合（`gh run download -n shard-xml-N` / `fast-xml-N`）里有没有它；本仓已有 `TestClassNamingDiscoveryGuardTest` 把判据前移成构建期红。**反例**：只信本地 `--tests` 绿 —— 那验证的是「这个类自己没问题」，不是「CI 会跑它」。

**顺带盘点**：全仓除本轮这个类外，没有第二个「含 `@Test` 但命名不合规」的文件，属首次踩到、已由新守卫永久关掉。

**Seen 1× (2026-12-30)**

### L198 跨 job 复用 Gradle 编译产物：只传 `build/` 目录不生效，`up-to-date` 靠的是项目级 `.gradle/` 执行历史

**执行者**：人工评审（判据是 CI 日志读数，无机械守卫；见下方「为什么不做成守卫」）

**证据**：T-TestWallClock P0-A1（2026-12-30）。动机很实在——CI run `52760931041` 逐行实测每条测试腿约 **200s 固定成本**（daemon 9s + buildSrc 26s + 配置期 `Calculating task graph as no cached configuration` ≈96s + compileKotlin 92s + compileTestKotlin 35s），7 条腿合计 ≈1400s 重复编译劳动。

做法：新增 `warmup` job 先编一次，上传 `warmup-outputs`（`build/classes` + `build/kotlin` + `build/resources` + `build/generated` + `build/tmp/compile*` + `buildSrc/build` + 各子项目产物），test 各腿 `download-artifact` 后跑测试。**刻意不传项目级 `.gradle/`**（2026-11-05 run#8 `ClosedFileSystemException` 的可疑面）。

A/B 实测（run `52784776326`，`warmup=on`，`mode=tests`）：

| 段 | 耗时 |
|---|---|
| warmup job 自身 | **409s** |
| test(3) 拿到产物后 | `31 actionable tasks: 31 executed` —— **零跳过** |
| `:buildSrc:compileKotlin` | 105s（照旧） |
| `:compileKotlin` | 163s（照旧） |
| `:compileTestKotlin` | 274s（照旧） |
| test(3) 合计 | **590s** vs 同腿基线 **377s** → **净慢 213s（+57%）** |

产物确实下载到位（日志可见 `name: warmup-outputs` 下载步骤成功），但编译任务全部真跑。

**根因**：Gradle 的 `up-to-date` 判定读的是**项目级 `.gradle/` 里的执行历史数据库**（`executionHistory.bin` / `fileHashes.bin` / `buildOutputCleanup`），不是「输出目录在不在」。输出文件齐备但执行历史缺失 ⇒ Gradle 无法确认「上次该任务成功执行过」⇒ 一律重跑。

**为什么不能补传 `.gradle/`（两条硬阻断，缺一不可）**：① 它正是 run#8 `ClosedFileSystemException` 的可疑面（test(4) 编译期读 243 的 `database-plugin.jar` 时 zip FS 已被关闭 → `Could not find bundled plugin com.intellij.database`，一片红）；② `settings.gradle.kts:29` 已**刻意关闭 build cache**，注释写明三次实证复用陈旧 `compileTestKotlin` 产物造成成片 `NoSuchMethodError` 假失败、只能 `rm -rf build` 重跑整轮——走执行历史复用等于绕回那条被关死的路。

**正例**：动 CI 复用前先问「Gradle 凭什么判定这个任务可以跳过？」答案必须是 `.gradle/` 执行历史，而不是「产物在不在」。想验证只需看 `actionable tasks: N executed` 里 executed 是不是 N —— 零跳过就是零收益，别只看产物下载成功。**反例**：把「下载了产物」当成「跳过了编译」（run#10 的 `build-outputs` 早就下发了，test(4) 仍从头编 `compileKotlin 1m02 + jar 30s + compileTestKotlin 28s`，当时也是这个误判）。

**2026-12-31 补记：另两条路也实测封死（三条合起来才叫「架构已探明」）**

| 路线 | 机制 | 实测结果 |
|---|---|---|
| 传产物（本条） | 让 up-to-date 判定跳过 | ❌ 零跳过，净慢 213s |
| 跨 job `-x` | 显式摘掉编译任务（`-x compileKotlin ...`） | ⚠️ **机制有效**（`31→26 executed`，test(4) 473s→315s，省 158s/腿），但 warmup 另占一 job 要 312~378s，整轮 **857s > 基线 687s** |
| 单 job 全量 | 编译与 7 腿同一条 gradle 调用 | ❌ `maxParallelLimit=2`（4 vCPU 水位只给 2 lane），5 片串成两波，**1768s，慢 2.6 倍** |

三条各有一个不同的死因，别把它们当成同一件事：①跨 job 共享产物——Gradle 不认（要 `.gradle/`
执行历史）；②跨 job「先编再分发」——编译是每个 job 的入场费，单独占一 job 就是纯增成本；
③单 job 多片——CI runner 核数不够，并行度从 5 掉到 2。

**第四条路（把 `.gradle/` 执行历史放进 `actions/cache`）——评估后否决，别当成「还没试」**：
① 命中率与安全性冲突且无安全区——key 绑源码 hash 则日常全 miss；绑 job 类型提高命中就等于
让 Gradle 用上一轮执行历史判 UP-TO-DATE，正是 `settings.gradle.kts:29` 关 build cache 要根除的
`NoSuchMethodError` 假红，**命中率越高越危险**；② 唯一受益场景是「同一提交重跑」，日常推送省不到；
③ 仓库是 public，GitHub runner 时间**免费**，省时间不换钱。
顺带查实：`setup-gradle` 缓存的是 `GRADLE_USER_HOME/caches`，**不碰项目级 `.gradle/`**（那是仓库目录），
所以「已缓存过」不构成反证——这条路确实没走过，只是判定不该走。
真正剩数量的只有自托管 runner（持久 workspace 把入场费从每次付变成一次付清，687s→~300s），
代价是维护机器 + 安全隔离 + 稳定性，属基础设施决策而非优化任务。

**顺带查实**：configuration-cache 按「启用任务集合」分条存储，warmup 跑 `:compileKotlin`、
测试腿跑 `:testShardN`，任务集不同则缓存**永远不命中**（实测传了 1.2MB 工件，日志仍是
`no cached configuration is available`）。所以「只传配置缓存」这条也不成立。

**推论（比本条更重要）**：每腿 ~200s 固定成本**不是编排没优化，而是 CI 多 runner 架构的固有成本**——每条腿必须建立自己的 Gradle 执行历史。消除它只能换「单 runner 多片并发」（本机受测试链限流，CI 侧未验）或「自托管持久 workspace / 托管 runner 的持久缓存」（基础设施改动），都不在编排层。

**为什么不做成守卫**：判定需要真实 CI 的 `actionable tasks` 读数，本地无法复现 runner 条件；做成静态守卫只能检测「workflow 里有没有 warmup 腿」，那精度为零。故留证 + 两条 workflow 加 ⛔ 标注，靠人评审。

**Seen 1× (2026-12-30)**

### L199 测试数闭合、job 全绿都不等于「这个测试跑过」——唯一硬证据是 artifact 里的 `TEST-<FQCN>.xml`

**执行者**：`convention/TestClassNamingDiscoveryGuardTest.kt`、`dev-support/ci/refresh-weights-from-ci.ps1`（artifact 采样链路）

**证据**：T-PerfSweep37（2026-12-30）新增 `PositiveCacheCapGuardTest2.kt`（6 例），本地 `--tests` 全绿，推送后 CI run `52782054209` **八个 job 全 success**。按「不能只看绿」去下 artifact 核对：`shard-xml-1..5` **647** 个 XML + `fast-xml-1..2` **546** 个 = **1193**，恰好等于 `dev-support/test-shard-weights.tsv` 的 **1193** 类 —— **覆盖数完全闭合**。但 `find . -name "*PositiveCacheCapGuardTest2*"` 为空，而同包的旧类 `PositiveCacheCapGuardTest.xml` 在 `s1/` 里 —— 对照成立。

根因不在分配而在**发现**：`buildSrc/src/main/kotlin/mpv-testing.gradle.kts:389-390` 的类发现只认 `Test.kt` / `Test.java` 两种后缀，`fastBucketClasses`(:419) 与 `discoveredTestClasses`(:837) 都从它派生 ⇒ `Test2.kt` 结尾的类**同时掉出快桶与 5 个分片**，本地能跑、CI 一次不跑、**不报任何错**。改名 `PositiveCacheCapFamilyGuardTest` 后修复；修复轮 artifact 读数 546→548（+2）、两个新类都在 `f1/`、`6 例 0 失败` + `1 例 0 失败`。

**为什么这些信号全绿却骗人**：各分片 `BUILD SUCCESSFUL`、`fast (1)` 的守卫 step success、8/8 job success、覆盖数 1193=1193 —— 丢类发生在「发现」这一步，而所有已知信号都在「发现」之后才产生。

**正例**：新增/改名测试类后按三步验——①本地 `--tests` 绿；②`gh run download -n shard-xml-N` / `-n fast-xml-N`（**两个 artifact 名不同，别下错**）；③`find` 命中后 `grep -o 'tests="[0-9]*"…failures="[0-9]*"'` 确认 `tests>0`。**反例**：拿 job 绿、`actionable tasks` 数、或「647+546=1193 与权重表类数相等」当覆盖证明 —— 这三个数都在丢类之后仍然自洽。与 L141（改夹具后按 import 圈回归面）同族：都属「验证面圈错」，但 L141 圈的是**人圈的范围**，本条圈的是**工具自己漏掉的类**。

**Seen 1× (2026-12-30)**

### L200 判断一条分支「乱」还是「断流」看 `git cherry` 全 `+`，不看提交数或目录观感

**执行者**：`人评审（季度）` —— 判据是 git 拓扑读数，无稳定守卫面（`git cherry` 结果随分支内容变化，做成守卫只能钉住「某个历史时刻」）

**证据**：T-DevLineHarvest（2026-12-31）。用户报「dev 分支内容比较乱」，直觉指向整理。实测四个数：`origin/dev` 停在 `d934d08af`（2026-11-30），落后 master **1247 笔**、独有 **356 笔**；三点 diff **758 文件 +50194/−5878**；145 个独有新增文件**逐个 `git cat-file -e` 核实 master 全不存在**（145 DEVONLY / 0 BOTH）。决定性的是 `git cherry origin/master origin/dev` —— **295 条非 merge 提交全是 `+`，0 个 `-`**，即 master 连一笔等价补丁都没吸收过。

因此「归档 + 从 master 重置」在语义上是**放弃这 5 万行的主线地位**，不是整理。若按「乱」去理解并直接 reset，那 356 笔里已实现、已测、已接线的能力会从主线消失，只活在归档分支里——而这条线已经被忘了 **31 天**（11-30 → 12-31），归档分支的记忆留存期远短于「以后再说」。

**反例**：拿「提交数不多」「目录看着杂」「落后很多所以没价值」当判断依据。三者都不指向「内容是否已被吸收」。

**配套纪律**（同轮沉淀，都在经验总结 §三、§四）：
- 归档用 **分支 + annotated tag** 双保险，先推远端再动原分支；强推用 `--force-with-lease=<ref>:<确认过的旧值>` 而非裸 `--force`。
- tag 命名先 `git tag -l "<前缀>/*"` 对齐既有形态（本轮初版 `archive-dev-YYYYMMDD` 连字符，与仓库 8 个 `archive/<slug>-<日期>` 带斜杠形态不一致，已重建）。
- 捞回候选判定的 5 类误判：同名不同物（`src/test/**/convention/` 是仓库守卫，`src/main/**/inspection/` 才是产品功能）、子串撞名（方法名 vs 类名）、内部类 vs 独立文件、**巨文件拆分产物**（`dev 大额删除 ≈ 新增文件行数之和`）、纯内核未接线（`git grep -l` 只命中自身）。

**Seen 1× (2026-12-31)**

### L201 给 CI 加触发分支域时，必须枚举所有「master 专属动作」并逐个加门 —— 同一立场可能有多个物理落点

**执行者**：`convention/CiWorkflowCoverageGuardTest.kt`（钉住关键测试腿接线与口径）；分支域本身的正确性只能人工评审（判据需真实 push 后的 `conclusion=skipped` 读数，本地不可复现）

**证据**：T-DevLineHarvest D8（2026-12-31）。`push-test.yml` 原 `branches: [master]`，改为 `[master, dev]` 后，**workflow 里所有步骤都会在新分支上跑**。排查出两类 master 专属动作：

1. **有副作用的兜底派发** `nightly-nudge`：查「本轮 cron 周期内有无夜间轮」，没有就 `gh workflow run nightly-full.yml` 派发一次。**逻辑上幂等**（有就跳过），但每次 dev push 都会多起一个 10 分钟 ubuntu job 空查 Actions API —— 纯浪费。加 job 级 `if: github.ref == 'refs/heads/master'`。
2. **喂给全局状态的样本**：权重画像 XML 回传。⚠️ **这里有两处物理落点** —— `test` 腿的 `shard-xml-*` 与 `fast` 腿的 `fast-xml-*`。初版只想到一处，实际 grep 才发现两处都要加 `if: !cancelled() && github.ref == 'refs/heads/master'`。漏改的那处会**静默污染**：dev 上捞回券的改动样本混进 `dev-support/test-shard-weights.tsv`，分片均衡器按错的成本装箱，没有任何报警信号。

**门写了 ≠ 门生效**（与 L199 同族：拿「我做了那个动作」当「目的达成了」）。判据必须是：

| 目标 | ❌ 错判 | ✅ 正判 |
|---|---|---|
| 兜底 job 被跳过 | 「job 绿了」——它幂等逻辑本来就多半 exit 0 | **`conclusion == 'skipped'`** |
| 画像样本未上传 | 「没看到报错」 | **artifact 列表无 `shard-xml-*` / `fast-xml-*`**（master 轮应有 7 个） |
| 测试腿仍在跑 | 「整轮 success」 | **各腿 XML 有 `tests>0`**，不是整轮被门挡掉 |

**排查手法**（比通读 workflow 可靠）：用 `yaml.safe_load` 遍历 `jobs.*.steps` 列出所有带 `if` 的步骤看哪些已分型，再 `grep -nE "gh workflow run\|upload-artifact\|publish\|deploy\|release"` 找副作用点。

**配套**：只加 `push`，**不加 `pull_request`** —— 判据是「有没有 PR 流程」，当前仓库是「lane 工作树 + 本地提交，用户点头才 push」，加了等于给不存在的流程付成本。成本面先算再决定：`gh api repos/<o>/<r> --jq .private`（public ⇒ Actions 免费）+ 近几轮 `created_at`→`updated_at` 墙钟（本轮 11.1~11.9 分钟）+ 是否已有 `cancel-in-progress`（连推只算最后一次）。

**Seen 1× (2026-12-31)**

### L202 编辑 YAML 里**相邻**步骤的命令行，改完必须把该步骤 `run` 值解析出来逐字核对 —— 眼睛看着「这行没动」不作数

**执行者**：`convention/CiWorkflowCoverageGuardTest.kt`（判据：`-GradleArgs` 声明行及其后续续行窗口内不得出现「反斜杠+双引号」字面量）

**证据**：T-VerifierDeprecation（2026-12-31）。给 `build-plugin.yml` 的 `verifyplugin` job **新增**「兼容验证报告留档」步骤时，把同一 job **上一行**（本该一字不动）的命令从

```yaml
          ":verifyPlugin -x buildPlugin -PgifRecord=false --console=plain"
```

改成了

```yaml
          \":verifyPlugin -x buildPlugin -PgifRecord=false --console=plain\"
```

多出的反斜杠成了 **YAML 字面文本**，`run-gradle-retry.ps1` 收到的参数末尾带 `\`：

```
Argument value 'plain\' given for --console option is invalid
```

Gradle 打 usage 帮助并退出 → `verifyplugin` 整条腿红。gate run `52886296205` 的读数极具误导性：**verify×4 全绿、marketplace×4 全绿、test×7 全绿、build 绿，只有 verifyplugin 红** —— 当时我正把 262 补进验证矩阵，很容易误判成「262 引起的」。

**判据**：不猜，直接对比两轮日志里 `run-gradle-retry:` 打出的实际命令 —— 历史成功轮是干净的 `./gradlew.bat :verifyPlugin … --console=plain`，坏轮是 `./gradlew.bat \:verifyPlugin … --console=plain\`。**报错文本给的 `'plain\'` 就是答案**，比反编译 Gradle 插件快得多。

**为什么本地永远复现不出来**：本地直接敲 `./gradlew verifyPlugin …` 不经过这层 YAML→pwsh→ps1 的字符串传递。**这类手误只有真跑 CI 才暴露**，所以必须机器钉住。

**守卫判据必须含续行窗口**（我第一版就漏了）：坏的是 `run: >-` 折行后的**下一行**，只检查 `-GradleArgs` 同一行会漏报。正解 = 声明行 + 其后 2 行。

**修法与验证**：还原成裸双引号 → `yaml.safe_load` 打印 `repr(run)` 逐字确认干净 → 守卫先红后绿（注入坏行 `3 tests / 1 failed`，还原后 `3 tests` 全绿）。

**Seen 1× (2026-12-31)**

### L203 给「目标清单」加一项，只改清单不等于进了门禁 —— **聚合任务的 `dependsOn` 是第二处，必须同批改**

**证据**：T-VerifierDeprecation262（2026-12-31，`e0c2b1116`）。为把 262 补进兼容验证面，改了 `buildSrc/src/main/kotlin/mpv-verification.gradle.kts` 的 `mpMarketTargets`（加 `"idea-2026.2.1-win" to "262"`）、`pluginVerification.ides`、`verifyGate` targets、CI 两个矩阵。四份都改了，看起来齐了。

实际漏了一处：`verifyMarketplace` 这个**聚合任务**的 `dependsOn("verifyMarketplace243", "verifyMarketplace253", "verifyMarketplace263")` 仍是三项。`mpMarketTargets.forEach` 只负责**注册** `verifyMarketplace262`，注册 ≠ 进聚合。后果是 `releaseGate`（dependsOn `verifyMarketplace`）和本地 `./gradlew verifyMarketplace` 全都不跑 262 —— 而 Marketplace 判 Warnings/Problems 的目标恰好全在 262 线，等于把这次修复的目的绕过去了。

**判据**：不数「任务存不存在」，数 `--dry-run` 的实际执行集。`./gradlew verifyMarketplace --dry-run` 修前只有 243/253/263 三条腿，补 `verifyMarketplace262` 后是四条。这条读数比读代码快，也比读代码可信。

**为什么没被 CI 兜住**：`push-test.yml` 只跑测试腿（fast×2 + test×5 + warmup），根本没有 verify/marketplace 腿；262 那轮是显式 dispatch `build-plugin.yml` 的 gate 模式验的，而 gate 走 `verifyGate`（已改对）不打 `verifyMarketplace`（漏改的）。两条腿验的东西不同，一条绿不能证明另一条。

**通用形态**（同族第 4 例，与 L198/L202 同源）：「加一项进去」这类改动，落点通常不止清单本身 —— 清单、聚合、文档计数、CI 矩阵是四个独立的地方，改完必须各验一次。凡出现 `forEach { register(...) }` + 手写 `dependsOn` 并列的写法，就是这类坑的标准温床。

**见 1 次 (2026-12-31)**
