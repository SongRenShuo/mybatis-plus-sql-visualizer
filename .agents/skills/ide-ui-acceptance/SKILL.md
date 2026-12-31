---
name: ide-ui-acceptance
description: "IntelliJ/JetBrains IDE 插件功能 UI 验收：runIde 沙盒 + robot-server/图像锚点/像素带定位 + 证据分级 + 批次化验收 + 缺陷登记与批末统一修复 + 定向测试收口替代 GUI。当用户要求对 IDE 插件做功能验收、沙盒走查、合流后全功能验收、UI 走查时使用。Windows + pyautogui 桌面自动化；**同一时刻只允许一个 GUI 操作者**（主控或用户明确指派的子代理均可，禁止两路并发操作桌面）。不适用于纯后端测试（直接跑测试即可）、网页验收（用 browser-use）或演示 GIF 录制（用 ide-demo-gif）。"
when_to_use: "用户说「验收」「走查」「沙盒里验一遍」「合流后把新功能都验掉」「UI 验收」「继续验收直到修完」且对象是 IDE 插件功能时。动 GUI 之前先按「零成本静态门禁」与「设置项三层验收」跑既定守卫（本仓已有 PluginXmlStructureGuardTest / BundleParityGuardTest / SettingsRealityGuardTest，别重写）；想用 CDP 读 DOM 的路子对本仓（Swing）无效，见「否决」章。"
---

# IDE 插件功能 UI 验收

> **位置与工作目录**：本 skill 已下沉到插件仓 `<repo>/.agents/skills/ide-ui-acceptance/`（2026-10-31，全局那份已删）。**cwd＝插件仓根**，文中 `record/`、`.local/` 均相对它。与录制 skill（`ide-demo-gif`）共用 `record/` 下的 `anchor.py`/`robot.py`/`mcpnav.py`/`_run_elev.bat`。

2026-10-16~18 dev 合流后全功能沙盒验收战役（44 组、30 缺陷、十批+四专项批、十轮全量门禁）沉淀的完整方法。核心思想：**验收是证据工程，不是点一点**——每项按「真实操作→判别点→证据帧→状态」入账，未执行不预填通过，GUI 被平台阻断的行为语义降级为定向测试收口并如实标注。

## 四条铁律

1. **证据分级，不冒充通过**：真机 GUI 实测 > 代码/字节码可判 > 定向测试收口 > 平台面限制登记。每一级都要在账面写明是哪一级；「静态面」「单测支撑」「真机闭环」是三种不同结论，禁止混写。反向验证（摘掉修复→必红）缺一不可，且反向探针必须完整还原——只还原一半的探针会假绿。
2. **同一时刻只有一个 GUI 操作者**（2026-10-31 修订：原文是「主控亲自操作 GUI，子代理只写代码不碰桌面」）——主控或用户明确指派的子代理都能操作 GUI，但**绝不允许两路并发操作桌面**（合成输入会互相打死）。派子代理做验收时，须先确认上一个 GUI 任务（录制/另一个验收）的沙盒进程已完全退出。用户授权「发现问题→批末统一修」：验收期只登记缺陷（UI-0xx 表），修复交独立工作树子代理，批末合流→重启沙盒→复验原路径。
3. **等待后台通知期间主控继续验收其他项**（用户 2026-10-18 明令）：长命令（构建/测试/重启）一律后台，不空等；GUI 受阻的项立即转测试收口或登记，不死磕。
4. **收口读数时效性**：主控并行写文档期间不碰 `src/main`；一旦改了生产代码，已拿到的绿全部过期必须复跑。每完成一件可提交的就立即提交（掉线不丢账）。

## 读数纪律（铁律 1 的两条落地补充，2026-12-01 补）

铁律 1 说「证据分级」，本节说**数字怎么写才算证据**。账面里每一句结论都要能被人拿命令复算，不能只留判断。

1. **数字写成「分子/分母 + 谓词」**，可直接复核的形态：`1566/1566 键中英全等`、`119/119 State 字段有 config 包外消费方`、`8/8 action 的 class= 落到真实类`、`12/12 持久化抽查通过`。禁止「已充分验证」「基本覆盖」这类无分母形容词——它们无法被复算，也无法在下一轮被推翻。
2. **「没验到」必须单独成一行，不因别处全绿而消失**。例：本轮 `77 个 bundle 键在 src/main 零引用`（存量死文案，属清理欠账不是本轮事故）与 `mcp desc 11 键只能按名枚举、静态不可判` 两条都留在账面上；把它们折进「其余全绿」等于把未验洗成验过（与 Doctor 章的「skip 会把没验洗成验过」同一条纪律）。
3. **数字必须带产生它的命令**（或脚本路径 + 版本）。同一轮里口径一变（扫不扫 `.java`、剥不剥注释、算不算模板键），结论就从「一致」翻成「已漂移」——所以口径本身写进账面，别只写读数。本章下面三条漂移检查都按这个形态给读数。

## 动手前先跑零成本静态门禁（编译过、测试绿 ≠ 运行期接通）

GUI 走一遍很贵，而本仓最大的一类缺陷是**静默漂移**：两侧各自编译通过、各自测试全绿、运行时某条链悄悄不通（无异常、无日志、只是没反应）。2026-12 起的规矩是——**先跑静态门禁再动 GUI**，门禁红则连沙盒都不用起。三条高危漂移在本仓**当前都已有一致性守卫**（不用重造，直接跑）：

| # | 漂移面 | 本仓真实落点 | 当前读数（2026-12-01 核） | 既有守卫 |
|---|---|---|---|---|
| 1 | `plugin.xml` 声明 id ↔ 代码引用 id ↔ `class=` 落点 | `src/main/resources/META-INF/plugin.xml:602-721` | `8 个 <action> + 2 个 <group>`；8/8 `class=` 落到真实类；代码侧 6 处字面量引用全部已声明；4 个 id（`OpenSqlPreview`/`GenerateCrudSqlFromEntity`/`Feedback`/`SqlTemplateGroup`）代码零字面量引用——**属菜单型入口，不是漂移** | `src/test/kotlin/.../config/PluginXmlStructureGuardTest.kt`（592 行 / 22 例） |
| 2 | `messages/*.properties` 键 ↔ 代码 `message("…")` 引用 | `src/main/resources/messages/MpSqlVisualizerBundle{,_zh}.properties` | `1566/1566` 键中英集合全等；字面量引用 `message` 1443 处 + `messageForIde` 2 处，缺键 0；模板拼键 3 处（`feedback.category.$slug`/`feedback.type.$type`/`panel.meta.dialectStatus.confidence.${…}`）静态不可判、由按名枚举的用例兜住 | `src/test/kotlin/.../i18n/BundleParityGuardTest.kt`；`.../config/SettingsRealityGuardTest.kt` 断言四（反方向：键必须有引用） |
| 3 | agent 协议字段名两侧一致性 | 写侧 `AgentProtocol.kt:67-68`；读侧 `sub-projects/sql-visualizer-agent/src/main/java/cn/song/mybatisplus/sqlvis/agent/AgentArgs.java:48-64` | 三键逐字对齐：`port`/`logLevel`/`stackFrames`；读侧另有 `disable`（IDE 侧不走 args 下发，改走 CONFIG 帧，属有意非对称）；`port` 由运行时 `server.localPort` 分配（`AgentManager.kt:822`） | 无跨侧守卫：`AgentProtocolSyncTest` 只锁 CMD 常量/帧格式/心跳节奏，**args 键名两侧各自 pin 自己的字面量**（`PremainInjectionTest:103` 写侧、`AgentArgsTest` 读侧） |

**为什么必须钉住这三条——各自的静默失效形态（都可从源码判死）**：

- 口径 1 漏一个 id：`ActionManager.getAction("…")` 返回 null，本仓唯一硬编码取用处 `OnboardingAnchorTip.kt:123` 是 `?.let { … }`，于是「点按钮没反应」且**没有任何异常与日志**。
- 口径 2 漏一个键：`MpSqlVisualizerBundle.message()` 缺键**兜底返回 key 本身**（`MpSqlVisualizerBundle.kt` message 的 runCatching/getOrDefault(key)）——UI 上直接显示 `settings.xxx.yyy` 原文，不崩、不报错；`messageOrNull()` 缺键返回 null 交给调用方回落，同样无声。所以**「缺 key 会炸」是错的，正确形态是「缺 key 会静默把键名漏到界面上」**。
- 口径 3 改一侧字段名：读侧 `AgentArgs.parse` 认不到 `port=` → `port` 留 0 → `AgentMain.java:88-90` 直接 `return`（**不打日志**）→ 应用侧永不连接、IDE 侧只看到 10s accept 超时。这就是「两端测试全绿、增强捕获整条链路不通」的典型形态。

**门禁脚本必须自带反向注入自证**：改一处 → 必须红 → 还原 → 回绿。只跑一次绿不算生效——上一轮「一跑就绿」的门禁被证过是空绿（判据写歪时它对坏形态同样绿）。本仓已有先例可抄：`PluginXmlStructureGuardTest` 的 `自证_合成XML带键位必报_自闭合动作不得误判` 就是喂合成坏 XML 强制报错的自证用例。**新写任何扫描型守卫都照这个形态补一条自证**，别只补正向。

**排队时的口径坑（本轮实证，报错即误诊）**：

- **按文件名找类会假 MISS**：`ExplainSelectedTableAction`/`CountSelectedTableAction`/`SampleSelectedTableAction` 三个类都在 `actions/SelectedTableSqlTemplateActions.kt` 里（`:406`/`:417`/`:427`），按「类名→同名 .kt」解析会报 3 个假缺失。按**内容**找 `class <SimpleName>`。
- **只扫 `.kt` 会假报假设置**：`src/main` 有 3 个 Java 生产文件，Kotlin `var xxx` 的 Java 消费方只能写 `getXxx()`。`logStopOnToolWindowClose` 的读者是 `src/main/java/.../log/ToolWindowVisibilityListener.java:35`（`settings.getState().getLogStopOnToolWindowClose()`）；只扫 Kotlin 会把它判成假开关——本仓历史真因这个误判整条功能下线过一次（`docs/memory-archive/bug-fixes/t-portlossbatch1-delivery.md`：dev 真有读者、master 无读者，结论不能跨分支照抄）。扫描面 = `src/main/kotlin + src/main/java`，并同时匹配 `xxx` 与 `getXxx`/`isXxx`。
- **子串判定会给后门**：`tablePrefix` ⊂ `removeTablePrefix`、`logAutoSavePathField` ⊂ `xxxLogAutoSavePathField`；必须词边界（`(?<![\w$])name(?![\w$])`），`SettingsRealityGuardTest` 的两个断言都吃过这个亏后收紧的。

## 大设置面板：渲染 ≠ 接线 ≠ 生效（三层各得什么结论）

本仓设置面板是**手写 Swing UI**（`config/PluginSettingsPanel.kt` + `PluginSettingsPanelSections.kt`，控件字段 `internal val …Check = JBCheckBox()` 形态，26 个 `JBCheckBox` + 8 个 `ComboBox` 等），**没有 `settings/*.json` 之类的键表文件**；「键表」就是 `PluginSettings.State` 的 `data class`（`PluginSettings.kt`，119 个 `var` 字段）+ 面板控件字段本身。持久化走 `PersistentStateComponent`（`@State`/XML），不是自建 JSON。所以「三层」在前两层的机器判据是 grep 图，第三层只能真机。

1. **层① 渲染**：控件在面板上出现。**只能得出「摆了」**。本仓 41 个控件字段里还有一部分是纯展示/纯动作（`SettingsRealityGuardTest` 的 `PANEL_WHITELIST` 显式登记了这些豁免），所以「渲染齐全」**绝不能当「设置能用」**——摆设件的定义就是渲染得出、读写链上不存在。
2. **层② 接线**（静态图，可机器证）：建「键 → 访问器 → 生产调用方」图。grep 三段：
   - `State` 字段清单：`PluginSettings.kt` 里 `data class State(` 到 `\n    )` 之间 `^\s+var (\w+):`；
   - 直接消费：`src/main/kotlin + src/main/java`，剥注释后按词边界匹配 `\.field\b` **以及** `getField(`/`isField(`；
   - 访问器间接消费：字段只在 `config/` 包内被读时，找转出的访问器（如 `logListSqlDisplayMode` → `PluginSettings.sqlListDisplayMode()` `PluginSettings.kt:830`，生产调用点 `HistorySqlLogPanel.kt:320`/`RailCellRendererBase.kt:172`/`SqlLogPanel.kt:2047`）。
   
   本轮读数：**119 个字段，116 个有 config 包外直接读者，1 个经访问器转出（3 个生产调用点），2 个零读者但 `@Deprecated` + KDoc 明写「保留仅为 XML/JSON 兼容」+ `loadState` 归一（`enhancedCaptureConfirmed`/`enhancedCaptureRejectedAtMs`，`PluginSettings.kt:699/708`）**。⇒ **119/119 都能追到消费方或兼容声明，当前无假设置**。注意「零读者」不等于「假设置」：兼容残留有 `@Deprecated` 与归一代码为证，判据要落到代码而不是计数。
   
   这一层**已有全套机器门禁**（别重写）：`SettingsRealityGuardTest` 四断言——①字段有 config 外消费（含 Java getter、`alias` 别名表、`compatOnly` 兼容白名单）②面板每个可编辑控件在 `apply()`/`reset()` 各出现（含别名表与白名单）③`ProjectPluginSettings.effectiveXxx` 与总开关 `isEnabled` 有带接收者限定的调用 ④bundle 的 `settings.*`/`configurable.*` 键必须被 `src/main` 引用或列白（反幽灵键）。跑它就知道「有没有假设置」，不用人大面积读；**但要按上面的「口径坑」在自己写临时 grep 时对齐它的口径**（剥注释、词边界、含 `.java`），否则你的临时结论会和守卫打架——本轮就打过。
3. **层③ 生效**（只能真机）：改值 → 切到别的设置页/关对话框 → 回来仍是新值 → 还原。这一层证的是**持久化与回填**（`apply`/`reset` 链真实跑通、`@State` 落盘）。层②绿只说明「代码里有读取者」，层③才说明「跑起来真的读到新值」，两者都过才算「设置能用」。抽查取**跨分区 + 含一个下拉 + 含一个数字/文本框**，读数按「12/12 项改值→切页→回读一致→还原」入账。

## 否决：CDP / UIA 路线对本仓无效（别再花时间试）

- **`--remote-debugging-port` + DevTools 协议读 DOM 这条路在原版仓不存在**：本仓是 **Swing**（`JBCheckBox`/`ComboBox`/`JPanel` 手搭），不是 WebView2/Tauri，没有 DOM、没有 `aria-label`、没有 `Runtime.evaluate`。任何「起个 9222 端口读控件树」的尝试只会拿到空——省下来。
- **UIA（Windows UI Automation）对 Java 控件同样不可靠**：Swing 跨 Java Access Bridge 才暴露，组件名/角色常为通用值，插件自绘面板（覆盖 `paintComponent` 的渲染器）在 UIA 树里基本不可见。别把它当 CDP 的替代品。
- **正解＝本仓已有的三条**：①`-PgifRobotServer=true` 拉起 **robot-server**（`localPlatformArtifacts` 已含 `com.jetbrains.test.robot-server-plugin`），走 `/xpath/components` 拿组件树（本仓 robot 已知盲区见「定位法优先级」：JBPopup 弹层不可达）；②`record/doctor.py` 先判沙盒在役包（五步读数）；③既有探针 `record/anchor.py`/`record/robot.py`/`record/mcpnav.py`/`record/probe_menu_pix.py`。判据链仍是「robot 组件树 > anchor 图像模板 > 像素带 > window_rect 几何」，禁手工目测坐标。

## 环境就位

1. **并行登记**：跑任何 gradle 前先 `python C:\Users\USER\.zcode\cli\parallel_tasks.py check`；有活跃任务→`register --name <任务名> --sandbox <独立沙盒目录>`；跑完 `done --name <任务名>`（**禁裸 `done`**，会注销全部）。构建并发上限 2 路、全量 testShards 单路收口。
2. **沙盒启动**：dev 树标准命令＝`.local/start-ui243.ps1`（内部：merge 冲突预检→登记→`gradlew -I .local/<沙盒>.init.gradle runIde --args=<demo 绝对路径> -PgifRobotServer=true --no-configuration-cache`）。要点：
   - **init 脚本设独立 sandboxContainer**（如 `MPSV-MasterMerge-UI243`）+ `autoReload.set(false)`——防止后台修复构建改变在验版本；**要验本地包安装/自更新的项，容器必须落在 `build/` 之外 —— 落点用同级专属沙盒仓 `../sql-visualizer-recording/sandbox-live/<沙盒名>`（T-SandboxReuse P0-1 约定，别放 `F:/tmp`）**——路径含 `build`/`classes`/`out`/`target`/`.gradle` 会命中 `devGuardOrFailure` 拒更新（见「2026-12-21」条）；**20261114 实测补注**：`autoReload=true` 只是给 IDE 传 `idea.auto.reload.plugins=true`（Gradle 插件 jar 反编译实证），运行中 IDE 把沙盒 `plugins/` 下已加载 jar 内存映射锁死，`prepareSandbox`/手工复制都覆盖不了（「用户映射区域打开的文件」/`Errno 22`）⇒ Windows 上开发态热重载本就不可行；**改一版的正路＝正常关 IDE 后外部重跑 runIde**（暖容器下 ~1.5 分钟，详见 `docs/调研报告/20261114-1500-沙盒热更新实测与正常模式迭代方案-调研报告.md`）。插件自更新链（installFromLocal）在 262 开发沙盒同样因 `unload=false` 回退重启脚本、正常关 IDE 不执行脚本——**免重启仅限标准安装形态**（20261114 夜 263 用户日常 IDE 实证 `unloaded=true`→`hot-reloaded` 全链 26s；开发沙盒/目录安装态一律别赌免重启，走重跑）；
   - **`-PgifRobotServer=true` 装 robot-server（机制 A，与 gifRecord 解耦）**；拷 `config/plugins` 的机制 B 已否决（runIde 钉死 `-Didea.plugins.path`）；**262 腿替代候选**＝官方 Starter+Driver 框架（robot-server 已被官方停更），20261114 在归档仓 `sql-visualizer-recording/driver-pilot/` 试点打通（262 全链 28s 语义闭环、八条配方见其 README），真实验收项 A/B 计时后再定主链切换；**手工拼 `idea64.exe -Didea.*` 专用实例路线已实测否决**（plugins.path 被启动器静默重置回 AppData，同坑 331）；
   - **`-PgifRecord=true` 会切 262 沙盒**——验 243 基线不要带它；
   - 起完只认日志落点判身份：`build/<沙盒名>/…/log/idea.log` mtime 在刷新（`ls -t`）。
   - **Linux 侧授权前置（2026-12-12 补）**：`runIde` 前按平台核对 `idea.key` 形态——243 沙盒用 32872 字节 `JetProfile`、262 录制沙盒用 18284 字节 `JetProfile`、日常 IntelliJ 用 5300 字节 `<certificate-key>`；跨机器/跨版本别互拷。IDE 起来后别只靠 `xdotool --onlyvisible`（会漏未映射弹窗），要跑 `xwininfo -root -tree | grep -E 'Manage Licenses|Manage Subscriptions|Welcome to IntelliJ IDEA'` 判隐藏授权模态；先清模态再进 GUI 验收，别把「D335 未验」误记成功能缺口。详见 `docs/经验总结/20261025-0830-录制沙盒许可失效新真因idea.key缺失-经验总结.md` §十与 LESSONS L173 `Seen 2×`。
3. **提权与输入**：沙盒 IDE 是提权进程，非提权 SendInput 被 UIPI 拦（光标能动、点击/按键全无效）。**整条探针提权跑**：`record/_run_elev.bat`（内容必须纯 ASCII）+ `Start-Process -Verb RunAs -WindowStyle Hidden`。提权进程杀得掉别的提权进程；非提权杀不掉。
4. **验收前置检查**：IDE 全屏+置顶（`SetWindowPos(HWND_TOPMOST)` 后读回 ex=0x8 才算落实）；demo 工程干净、端口无监听；**沙盒在役包核验**（重大）：javap 沙盒 `plugins/<plugin>/lib/*.jar` 确认被验修复符号在役（JDK8 javap 读不了 21 字节码，用 `~/.jdks/ms-21`），jar mtime 必须晚于修复提交且早于 IDE 启动——**「javap 过 build 产物」不作数**，installPlugin 时点与探针时点错位 2 小时即全盘误诊（实锤过）。
5. **IDE 状态归一**：等索引完成（右上 Analyzing 消失，轮询区域亮度，最多 90s）再触发动作；关闭 Distraction Free Mode（`Ctrl+Shift+A → Exit Distraction Free Mode`）；工具窗被收起时用 Find Action 搜工具窗名重开；重启后会话页签自动恢复可直接用。
6. **工程模型真的导入了吗（2026-12-10 新增前置，详见 LESSONS L165）**：起完沙盒先做两条**机器判定**，不过就别进 GUI——
   ① demo 仓 `.idea/modules.xml` **非空**；② 沙盒日志 `grep -c updateAllMavenProjects` **> 0**。
   缺任一条时 `Ctrl+Shift+N` / `Find in Files` 恒返回空，**但 Maven 工具窗照样把全部工程列得整整齐齐**（假象），
   足以把装置问题误判成「插件没装 / 功能没生效」。修法：备份 `.idea` 让它按 pom 重导（比手写 `modules.xml` + `.iml` 脚手架省事，也不用事后清脚手架）。
   **需要非默认设置时**（如 `callSiteSqlPreviewEnabled` 默认关），直接写沙盒 `config/options/<plugin>.xml`
   （`<component name="MpSqlVisualizerSettings">`）+ 重启，一次到位，不赌 GUI 勾选。

**2026-11-30 补的五条实测坑（冒烟走查踩到，逐条都有读数）**

- **全屏用 `ShowWindow(SW_MAXIMIZE)`，别用 `SW_RESTORE`**：`SW_RESTORE` 会把先前最大化的窗口**还原成普通态**（实测主窗从 `(-8,-8,1928,1040)` 变回 `(260,20,1660,1012)`），而 `bc_common.open_file` 的像素护栏按主窗几何算弹窗条带，窗口一变小护栏就判「弹窗没弹出」直接抛错。调 `bring_front` 一类函数时先看它用哪个常量。
- **`Ctrl+G` 在这版 IDE 是模态对话框，Enter 未必提交**：输入行号后要再发一次 Enter（或点 OK）；提交成功的判据是**状态栏 `行:列`** 变化 + 面包屑出现目标方法名（截图确认），不是「回车了就算」。
- **顺序：先点编辑器取焦，再 `Ctrl+G`**。反过来（跳完行再点编辑器）会把光标从目标行挪走，`Alt+Shift+Q` 于是弹「未在光标处找到可预览的 SQL 源」，而**预览面板还停在上一次的旧结果上**——极易被误读成「这次预览产出了旧 SQL」（本轮就这么误判过一轮）。
- **读预览 SQL 别用 `bc_common.clipboard_get_text()`**：它把 `GlobalLock` 指针直接交给 `ctypes.wstring_at` 且不限长，实测抛 `OSError: access violation`。改用 `record/clipread.read_clip(maxlen=...)`（按 `GlobalSize` 截断）。另外点击读文本前先确认**点的是预览面板正文**：点偏到主编辑器时 `Ctrl+A/C` 拿到的是源码原文——本轮第 6 步就这样把 XML 原文当成了「预览输出」。
- **同名文件会开错模块**：`Ctrl+Shift+N` 只打文件名，遇到仓内多份同名文件会打开**首个**（不一定是目标模块）。demo 仓 `UserMapper.xml` 就有三份（`orm/mybatis-plus-demo` / `legacy/jdk16-demo` / `legacy/native-mybatis-demo`；旧布局去掉族段），实测开到了 `jdk16-demo` 那份。**要么给唯一文件名（如 `RoleMapper.xml`），要么搜索串带模块段路径**，并在打开后用窗口标题/面包屑核对模块名。

**预览面板可能停靠在底部而不是浮窗**：`bc_common.preview_rect()` 只认浮窗，本轮面板停靠在编辑器下 60% 全宽区域，
调它只会得到 `None`（于是被判「预览没出来」）。先用全屏帧确认面板形态；停靠态下按「主窗下半部」几何读取，
或直接用 robot 找第二个 `EditorComponentImpl`（主编辑器是第一个、尺寸更大）。

**2026-11-30 D309/D310/D311 真机走查又踩到的五条（都有读数，尤其第 1 条害人最深）**

- **`nav.goto_text` 会命中 KDoc/注释里的同串，把光标落到错的方法上**：本轮用 `.selectAll(AddressDO.class)` 定位 `selectAllJoinedEntity`，但该方法**上方的 KDoc 逐字引用了期望 SQL 形态**，`Ctrl+F` 命中的是注释那处，结果读到的其实是隔壁 `selectAllFilteredColumns` 的预览（17 列）——差点被误判成 D311 引入的严重回归。**改用方法签名（KDoc 里没有方法名）或该方法体独有的片段**；定位后**必须核对状态栏行号/面包屑是目标方法**再触发预览。
- **`Ctrl+G`（Go to Line:Column）是独立前台窗口，IME 切换要发两次**：`force_en_us(hwnd主窗)` 对它无效，`typewrite("227")` 被中文 IME 吞成预填值不动。正解＝打开对话框后再调一次 `force_en_us()`（**无参 = 当前前台窗口**），`Ctrl+A` 清空再输入。
- **预览浮窗的鼠标合成点击对工具栏按钮常不生效，robot 才可靠**：点「复制错误信息」「更多」时 `pyautogui.click(x,y)` 反复无反应（首次点击似被聚焦吞），`robot.click_component("(//div[@class='JButton'])[N]")` 一次成功。robot 算出的屏幕中心比肉眼截图坐标低约 31px（含窗口装饰偏移），**以 robot 为准**。
- **预览浮窗 `Esc` 关不掉**：必须点面板右上角 ×；**× 的 x 随面板宽度变化**（窄面板 ≈958，宽面板 ≈1035），点错就把点击落在浮窗上、后续全废。面板开合后先截图重量 × 位置。
- **`parallel_tasks.py register` 会注销「同名**或同 sandbox**」的既有条目**：子代理按 `--sandbox default:mybatis-plus-sql-visualizer` 登记时，把主控正在跑的沙盒登记一并删了。派子代理跑测试要它用**独立 sandbox 名**，别复用主控正在跑的。

**2026-12-02 补三条（验收窗口口径 + Trust 模态坐标 + DEV_TREE）**

- **验收用「最大化」，不要 F11 无边框全屏**：无边框全屏把工具栏与状态栏一并隐藏，`Ctrl+Shift+A`、状态栏 `行:列` 这两个判据当场失效；最大化后主窗 rect 固定（1920×1080 屏实测 `(-8,-8,1928,1040)`，含装饰偏移），像素护栏、弹窗条带与截图坐标都按它算，不漂。录制才用窗口态（留住上下文、压 GIF 体积）。注意 `SW_RESTORE` 会把最大化**还原成普通态**，要最大化用 `SW_MAXIMIZE`。
- **首开会话的「Trust and Open Project」是居中模态，不是角标式**：2024.3.7.1 实测模态约 540×220 居中，`Trust Project` 在模态底行左侧第一颗，屏幕坐标按比例 `(0.481W, 0.648H)`（1920×1080 → 924×583）。老探针按「`SunAwtDialog` 宽 <1000 + 46% 宽 + 底边 −32」算会落空。**顺序也别反**：模态在场时主窗不可枚举/尺寸不足，`bc.ide()` 会抛「没找到主窗口（>1200x700）」——先点 Trust，再等主窗。
- **`bc.ide()` 依赖 `bc.DEV_TREE`**：一次性探针里没写 `bc.DEV_TREE = REPO_ROOT` 时，它会去 `dev/build/*` 找 `.lock`，在本仓（非 dev 树）直接抛「未找到批 C 沙盒 IDE」。照既有探针开头三行抄：设 `BC_SANDBOX`、`SHOT_DIR`、`bc.DEV_TREE`。

**数清单类断言的文案要逐项数**：`moreActions()` 的项数注释曾从「九项」（实为 10，漏了「换源」）顺延成「十项」（实为 11）。`assertEquals(listOf(...), actual)` 的元素对得上就不会红，**只有 message 错**——所以这类「项数」文案必须照实际逐个数，别信上一版注释。

**切项目级方言验证时**：写 `.idea/mp-sql-visualizer-project.xml`（`useProjectSettings=true`/`dialectAuto=false`/`dialect=Oracle`）**必须先正常退出 IDE 再写、再重启**——IDE 退出时会把内存态写回同一文件，运行中外部写入会被覆盖。

## Doctor：先判这个沙盒值不值得验

任何「看起来不对」之前**先跑 Doctor**，再动探针。它只读、不改状态，五步回答一个问题：这个沙盒此刻是不是在验我以为的那个包。

```bash
python -I record/doctor.py --help
python -I record/doctor.py --sandbox-dir build/MPSV-Dev --commit <本轮修复提交> --symbol SqlLogPanel#captureToggleAction
```

**什么时候跑**：① 开一轮验收之前；② 任一断言结果「不该如此」时（先证伪环境，再怀疑产品）；③ 重启沙盒后、换包后。**drift 型失败（在验旧包 / 符号不在役 / 日志停在两小时前）一律先修环境再动探针**——这类失败会把自己伪装成产品缺陷；「环境就位」第 4 条那两句（「javap 过 build 产物」不作数、installPlugin 时点与探针时点错位 2 小时即全盘误诊）讲的就是同一个坑，此处不复制，只把它机器化。

**五项检查与读数口径**（每步出 `PASS`/`FAIL` ＋ 一个可复述的数字）：

| 步 | 检查 | PASS 口径 | FAIL 时先做什么 |
|---|---|---|---|
| 1 | 在役 jar 的 mtime vs 修复提交时间（`git log -1 --format=%ct`） | jar mtime ≥ 提交时间，读数给「差 +N 分钟」 | 正常关 IDE 后外部重跑 `runIde`（Windows 开发沙盒不能热重载），再跑一次 |
| 2 | `javap -p` 找目标符号（`--symbol Class` 或 `Class#member`） | 符号在役，读数给类名 ＋ `javap -p` 输出行数 ＋ javap 路径 | 先核符号拼写；拼写对 ⇒ 沙盒是旧包，同上重跑 |
| 3 | robot-server 探活（HTTP GET，2 秒超时，默认 8580） | 有 HTTP 应答（`404` 也算活），读数给状态码 ＋ 毫秒 | `runIde` 补 `-PgifRobotServer=true`；端口不是 8580 用 `--port` |
| 4 | 并行登记查询（只读调 `parallel_tasks.py check`） | 活跃 0 条 | 有活跃任务 ⇒ 换独立沙盒或错峰；**验收期同一时刻只允许一个 GUI 操作者**，先确认对方收工 |
| 5 | 沙盒 `idea.log` mtime 是否在刷新（默认阈值 300 秒） | 距今 < 300 秒，读数给「N 秒前」 | 日志停写＝IDE 已退出或卡死，先看进程，别读日志下结论 |

依赖缺失（没有 JDK 21 的 javap、缺 `parallel_tasks.py`、找不到沙盒 jar）一律 FAIL 并给修复提示，**不许当 skip 放过**——skip 会把「没验」洗成「验过」。

**一条交付纪律**：本 skill 的章节新增或改写后，**必须实机跑通至少一项**（对应命令出过真实读数），没跑过就是草稿，不许当定例引用。

## 定位法优先级（禁手工换算坐标）

**robot-server 组件树 > anchor 图像模板 > 像素带 > window_rect 几何**，任何路线都不落手工目测坐标：

- **robot.py**（8580）：`/xpath/components` XPath 必须唯一；返回 x/y **相对父组件**，沿祖先链累加到屏幕。**对 JBPopup 弹层（ListPopup/右键菜单/More 菜单）不可达**——弹层直接换下一条路线。Find Action（Ctrl+Shift+A）**不索引插件自定义 Action**，插件动作走快捷键/菜单。
  - **⚠ XPath 引擎是子集**（2026-12-31 录制侧实测，验收同样适用）：`@class='…'` **精确等号返回 0**（必须 `contains(@class,'…')`）；不认 `[last()]`、不认属性谓词（`@width<1000`）；序号索引 `[1]/[2]` 能用但**组件树一变就漂**（实测从 2 个变 3 个）。
  - **正解＝语义嵌套 XPath**：`//div[contains(@class,'<面板固定类名>')]//div[contains(@class,'<目标类>')]`；类名从 `find_components("(<xpath>)/ancestor::div")` 祖先链里挑**面板最外层业务类**（本次 `SqlStandalonePreviewPanel` 稳定，`SqlPreview` 清空后整类消失）。
  - **点击用 `robot.click_component(xpath)`**，别拿 `comp['x']` 自己算（那是相对坐标，会点到窗口标题栏）；它要求 XPath 唯一命中，多个会抛 `RobotServerError`（不瞎点）。
  - **robot 查不到 ≠ 不存在**：工具窗页签多了会被折叠进 `⌄` 溢出下拉（实测 `SQL Visualizer` 的 `SQL 预览` 页签被折叠，`//div[@accessiblename='SQL 预览']` 命中 0）——先看是不是折叠了；解法是拉宽工具窗或走动作快捷键直接切页。
  - **拖分隔条拉宽工具窗**：先扫一行像素找分隔条（颜色带与两侧差一档，本次窗口内 x=865..871），差 11px 就抓空；拖完立刻用 `find_components` 验尺寸；受编辑器最小宽度钳制（拖 368px 只换来 113px）。
  - **`magpie`（`WailsWebviewWindow`）在 `(-8,-8)` 全屏 1936×1048 会盖住 IDE**——「坐标为负即无需处理」是错判据（要看尺寸）；抓图前 `EnumWindows` 看 z 序最前的可见大窗，不是 IDE 就 `SW_MINIMIZE`。
- **anchor.py**：`cv2.matchTemplate` 图像模板，免疫漂移与 CJK 双宽；纯色模板会退化（低方差拒绝）；先在 IDE 悬停使控件渲染再取模板。
- **像素带菜单定位**（弹层唯一可靠定位，`record/probe_menu_pix.py`）：打开菜单截帧 A → `Down×1` 截帧 B → `ImageChops.difference(A,B).getbbox()`＝首项高亮带 → 首项 y＝菜单区 origin_y+bbox.top、项高＝bbox 高（24px，padding 带为 48px 取半）→ 第 n 项 y＝首项 y+(n−1)×项高+项高/2。**键盘路线并行可用：ListPopup 初始选中＝第一项，`Down×(n−1)+Enter` 命中第 n 项**（右键菜单的键盘导航不可靠，别用）。
- **ai-hands 兜底路线**（robot-server 起不来时）：`screenshot --region x,y,w,h` 裁一块已知区域反推屏幕坐标，**不要**拿 `screenshot --handle` 的输出乘缩放比——窗口最大化时截图会被缩放（实测 1920→1600），未最大化时又常是 1:1，两种口径混用必偏。gutter 图标只有 ~14px，点偏 3px 就变成选中整行，先裁图看清图标中心再点。
- **几何**：`window_rect(pid=/title=)`（对话框不是主窗口，必须 EnumWindows）；弹窗按钮行 y＝底边−39；preview 类浮窗 rect 要做**视口过滤**（最小 600×400 + 上限≤1600×950，防把 IDE 内部 content frame 当浮窗）；注意 rect 语义是 `(l,t,r,b)` 四元组不是 (x,y,w,h)。

**双判据护栏**：开文件/弹窗类断言用「像素 diff<阈值 **OR** robot 文本命中」双判据——深色半透明弹窗下纯像素 diff 会假阴性。同目标连点两次（首击被「点击聚焦」吞掉）。

## 触发链路速查（本项目预览类功能）

- **编辑器入口**：光标落点用 `goto_text(唯一 token)`（跨文件行号表不可靠——同名文件会开错模块，open_file 查询带模块可分辨段）；快捷键 `Alt+Shift+Q`；Find Action 对插件动作无效。
- **gutter 入口**：gutter 图标位置用 `gifkit.find_gutter_icons` 像素检测动态取；**右键 gutter 图标在合成输入下不弹菜单**（平台 getRightButtonClickAction 接线对合成输入不响应，左键正常）——左键开预览做对照。
- **列表/历史**：日志列表右键菜单＝**先左键选中条目、再右键条目正文**（右键空白头部只出横幅）；工具窗页签/按钮坐标随面板宽度漂，每次截图现量。
- **「生成 CRUD SQL」类编辑器右键动作**：菜单项在册可用截图留证，但弹层内交互不可靠——**行为语义改由生成器单测收口**。
- **执行类**：数据源绑定缺失时可能弹「选择数据源」选择器——「面板无变化」类断言必须是「面板变化 OR 预期弹层在场」二者取一（实测过把选择器弹出误判成无变化）。

## 截图与证据纪律

- **全屏帧是默认**（`ImageGrab.grab()` 无参）：toast 在屏幕右下、独立窗口可能置后——`bbox=rect` 只拍面板内部会把它们裁掉，制造「无通知/无输出」假象（实锤过一整轮误诊）。
- **「点了没反应」三连排查**（按序）：①`EnumWindows` 按标题枚举——目标窗口可能已创建但 **z 序压在主窗后**（截屏不可见、枚举可见）；取证＝最小化主窗→全屏截图→恢复（`SetForegroundWindow` 受前台锁常静默失败）；②全屏帧找 toast/气球；③javap 在役 jar 核包。
- **阳性对照**：怀疑链路失效时，先点一个必有可见反应的相邻项（如「分享」弹对话框）——阳性＝链路无恙问题在目标项；阴性＝链路失效。一轮实验替代数小时推演。
- 帧命名带组号与动作序（`img<组>-<序>-<动作>.png`），统一落 `build/<沙盒>-shots/`（build 生命周期、不入 git）；**文件名避开 `\u`+十六进制样片段**（`imgu19k`/`u04`/`u20` 会命中 Python `truncated \uXXXX escape` 语法崩，用 `img*`/`img_u12isol*` 无转义前缀）。
- 语义级断言（通知文案/SQL 文本）拿不到组件树时降级为「截图+区域指纹」，并在账面写明降级，绝不冒充已核对文本。

## 与 `ide-demo-gif` 的双向闭环（验收↔录制）

两个 skill 共用 `record/` 一整套工具层（`preflight.py`/`doctor.py`/`gui_guard.py`/`gate_frame_scan.py`/`bc_frame_scan.py`/`robot.py`），所以经验可以互相搬。

**录制侧能直接用的验收资产**（录制 skill 已收录，这里记来源）：
- **证据四级**（真机 GUI > 字节码 > 定向测试 > 平台限制声明）→ 录制里用来判「画面到底变了没」，别拿「我点了」当证据。
- **双判据**（像素 diff **OR** robot 文本命中）→ 深色半透明弹窗像素会假阴性，整帧 diff 不动时补一次 robot 文本查询。
- **读数三要素**（分子/分母 + 谓词 + 命令）→ 交付录制结果时写「红字簇 0/5 帧，`python gate_frame_scan.py perf/x.mp4`」。

**验收 → 录制的固定反哺动作**：验收发现「这个功能没拍到 / 拍错位置 / 拍到了旧布局」，除了登记缺陷，**同时**在对应 `record/scene_*.py` 里加一行 `g.require(...)` 断言。**坑不写进脚本等于没修**——下一轮录制会自动挡住同一个错误。

**录制 → 验收的可用产物**：
- `gate_frame_scan.py` 抽的 5 帧（`perf/_gate_frames/<片名>/`）可直接作验收证据的**旁证**（首/25%/50%/75%/末各一帧，画面状态有据可查）。
- `assemble.py` 的 `loop seam diff` 读数（首尾帧差异）可当「操作前后状态是否真的一致」的量化指标。

**共同边界**：两个 skill 都要求「同一时刻只有一个 GUI 操作者」，都禁止两路并发操作桌面。

## GUI 阻塞的替代收口（本轮最大提效）

平台交互债（JBPopup 弹层、面板内 EditorTextField、设置页滚轮 no-op/搜索无索引）阻断的行为语义，按序降级：

1. **定向测试收口**：优先找**既有测试类**覆盖同一语义（生成器/管理器/过滤器/持久化 roundtrip），独立沙盒登记后 `--tests <FQCN> --no-configuration-cache` 跑定向，读数入账时写明「测试收口，GUI 面板交互仍待」。本轮九类 142 例收掉了 U05/U12/U13/U19/U20/U23/U29/U35/U36 的行为面。
2. **代码/字节码可判面**：调用点落点、EP 声明、PersistentState `@Storage` 声明、javap 在役包核验——写明「静态面」。
3. **平台面限制登记**：确实在本环境无法闭环的（如「Terminate 确认弹窗阻断正常退出→强杀不 flush PersistentState→重启保留无法验证」），登记限制 + 用 roundtrip 单测兜底，不判产品失败、也不冒充通过。
4. **真机人工兜底**：合成输入无法定性的事项（窗口 z 序、右键 gutter 菜单），登记「待真机人工一次点击」并给出精确操作步骤。

**写测试收口时的坑**：断言要用判别性读数（`assertSame` 逼出真差异）；「…Yet」命名缺口钉成契约、非判别性计数、直调内部入口绿≠真实分派路径绿——每条新断言自问「摘掉修复它红不红」。

## 语料与夹具

- **万条/大文本语料**：合成文件显式标 synthetic（编号、哨兵词如 `UI_MATCH` 恰 N 条、五种耗时循环），落盘前用**在役 JAR 的同类**（如 `SqlLogFileReader`/`HistorySearchService`）读回核数；**首版探针的期望值要对照源码常量**（如 `HARD_MAX_RESULTS=100`——期望 1000 被钳到 100 是探针错不是产品错）。
- **「插件生成的坏 SQL」夹具**：预览入口不可点达时，在 demo 仓临时加 `@Select("SELECT 错列 FROM …")` + 触发端点，验完 `git checkout` 撤销并确认干净。
- **PG/非默认方言**：手写 `.idea/dataSources.xml` **注册表条目**可行（模型文件被 DAS 隔离）；驱动树整拷沙盒 `config/jdbc-drivers/<Driver>/` 免下载；口令经 dbx MCP 先验再走 IDE Change Credentials（Until restart）；**首连前的源不进控制台选择器**，先经 Data Sources 对话框触碰一次。
- demo 应用**必须从 IDE 里 Run**（外部启动捕获链挂不上）；控制台通道条目无方言/耗时/源码（那是增强 agent 通道才有）——「列表没这些列」先查通道再疑缺陷。
- **Database 控制台执行的 SQL 不进捕捉面**（2026-10-31 实测）：诊断行恒「已挂载 0 个」。要 SQL 条目必须让应用自己执行（定时任务/接口）。
- **沙盒构建静默死亡先查外部工程配置**（2026-10-31）：`build.log` 停在 `Pre-loaded process ready` + 运行配置报 `Process not started` ⇒ 查 `<sandbox>/system/projects/<proj>.<hash>/external_build_system/modules/<module>.xml` 的 `LANGUAGE_LEVEL`（改 demo `.idea/compiler.xml` 无效）。

## 批次组织（大验收不乱）

- **先出 44 组矩阵**：每行＝ID｜功能与必验子场景｜主要操作与判别点｜状态/证据/缺陷。状态只有 通过/部分/未验/阻断 四种；「部分」必须列出已验与未验子项。
- **按共享前置分组**：无需重启的一批（当前沙盒）；要重启的打包（**一次重启验 N 组持久性**——重启前截屏留底，重启后逐项断言保留）；脚本型一批（探针子代理预备+BC_RUNBOOK，主控串行执行）；视觉一批。
- **每批节奏**：冻结生产 SHA（写进文档）→ 合流定向（`--no-configuration-cache`，逐类核对 XML，不把独立读数相加冒充合流绿）→ 后台 runIde 新包 → GUI 验收 → 缺陷登记 → 独立树修复（定向绿+反向恰 N 红）→ 批末合流 → 重启复验原路径。
- **全量门禁**：全部批次完成后单独收口（`testShards --continue --no-configuration-cache` + `verifyGate` 三目标，独立沙盒+登记隔离）。分片竞态处置＝**牺牲品漂移+隔离单类绿+改动面与冲突写链零交集＝概率竞态**：不动 src、红分片纯重跑（≤3 次）后按分片合并完整读数并如实注明重跑；三次仍不绿才升级竞态专项（届时全量作废重跑）。
- **应用退出等待**：runIde 退出常卡「Waiting for process detach」——90 秒有界等待→仍活着则 JDK 线程现场取证→原生 Kill 结束应用→残留确认弹 Disconnect；每次都核对 PID/父进程/命令行归属，只动自己的进程。

## 验收侧坑速查（先疑探针，再疑插件）

本轮批 C 一次同批失败 4 组，逐支排查后**全部是探针缺陷而非插件缺陷**——「先疑探针」是硬纪律：

- **期望模型错误**：①OGNL 空串/零值「该出条件没出」——未勾选动态条件时填值本就不触发（勾选才把 `<if>` 加入 WHERE），插件行为正确；②「期望 3 个历史文件」——自动保存实为**按日聚合单文件**；③「列表空」——捕捉开关没开（空态文案/诊断行可判）。判「缺陷」前先核对实现的期望模型。
- **rect 语义**：预览 rect 是 `(l,t,r,b)` 四元组——当 (x,y,w,h) 用会点进参数区（实测）。
- **断言设计**：「填参后 SQL 应变」错——占位形态下填参不改 SQL，联动语义是勾选复选框；「面板无变化」可能是选择器弹出了——断言写「面板变化 OR 预期弹层在场」。
- **错误文案会撒谎**：`click_button` 失败文案把「anchor 缺模板」误写成「robot 未启」——探针的失败文案必须精确到真实原因，误导性文案留档会让下一轮排障白烧。
- **robot 按类名查控件先核真实类名**：转换输入框实际是 `EditorComponentImpl`（`EditorTextField/JBTextField` 均不存在）——用 robot 逐个类名探一遍再写死。
- **Paste 落点自证**：粘贴类操作必须带「面板已变化」自证（像素指纹/文本 diff），工具回执不算落地证据；Esc 误关面板后样本可能粘进编辑器内存——磁盘是否污染以 `git status` 为准，内存污染杀 IDE 即弃。
- **GUI 改设置三条路全堵的兜底**：滚轮 no-op＋搜索对自定义 Configurable 无索引（"Nothing to show"）＋对话框拉到上限仍装不下时，改读沙盒 `config/options/<plugin>.xml` 记录状态并如实标注「XML 兜底记录，非 GUI 操作」。

### 2026-12-10 FR-0049/FR-0050 真机验收新增三条（详见 LESSONS L159–L161）

- **残留模态框会吞掉全部合成输入**：`Ctrl+G`（Go to Line）、Trust Project、重命名预览等都是 `SunAwtDialog`；只要有一个还开着，主框架对后续每个 `key`/`type` **毫无反应**，表现是「点击有效、快捷键全失效」。动键盘前先 `EnumWindows` 扫 `SunAwt*`，有对话框先 `Esc`。本轮为此白耗 ~20 分钟。
- **全屏 webview 窗口压在 z 序最上层会吃点击**：点击前用 `WindowFromPoint(x,y)` 校验落点进程就是目标 IDE（本机 `msedgewebview2` 常在最上层）。表现是「窗口是前台，但点击没反应/点到了别处」。
- **`--args <目录>` 打开工程时没有工程模型**（不会自动导入 Maven）：`src/main/java` 不是源码根、依赖 jar 不在模型里 ⇒ **同模块的类都解析不了**，功能静默降级到兜底分支。判据是编辑器里 `import` 标红。临时装置：手写 `.idea/modules.xml` + `<module>.iml`（`sourceFolder` + `module-library` 把 `target/acceptance-cp.txt` 的 jar 全列上），**验完删掉**，别留脚手架。
- **每层单测绿 ≠ 链路通**：本轮判定层 6 例 + 渲染层 5 例 + 接线层 5 例全绿，真机上注解模版从不生效——锚点是「变量声明」时与调用实参的 `PsiReferenceExpression` 既非祖先也非相等，候选调用列表恒空。真机红时先分「环境 or 代码」：**补完环境仍复现才是代码问题**；补环境前就下结论会把真 bug 带进发版。

### 2026-12-10 D327/D328 验收新增五条（装置侧，详见 LESSONS L165）

- **`SetForegroundWindow` 会静默失败 ⇒ 合成键打空**：IDE 在后台、别的窗口在前台时，`ImageGrab(bbox=IDE rect)` 抓到的其实是**前台窗口**的画面，键盘也打进前台窗口（本轮第一次探针把 `Ctrl+Shift+N` 打进了浏览器）。**每次键盘/点击前断言 `GetForegroundWindow()==hwnd`**，兜底 `ShowWindow(SW_MINIMIZE)` + `SW_RESTORE` 强抢；拿不到就抛异常中止，绝不盲打。它**不返回失败信号**，别信返回值。
- **`Ctrl+Shift+N` 搜不到时的替代路径**：Project 树速搜——点树 → 直接输入文件名 → **立刻回车**。速搜弹窗有 idle 超时，等 2 秒再回车弹窗已关，回车就落到树的当前选中节点上（本轮因此误选中了别的模块）。
- **`Ctrl+Shift+A` 弹窗未关时，后续 `typewrite` 会打进它的搜索框**：本轮把 `ReloadAllMavenProjects` 和文件名拼成了一句。动键盘前 `Esc` 两三次 + 截图确认无弹窗（同「残留模态框吞输入」那条，但这里是**Find Action 自己的输入框**在吃字符）。
- **默认关的设置项：写沙盒 `config/options/<plugin>.xml` + 重启，比 GUI 勾选稳**（见「环境就位」第 6 条）。GUI 勾选要同时处理搜索索引、滚动定位、控件形态三重不确定性。
- **像素判据只作辅助，判据先落截图**：暗色主题下 `sqlGutter.svg` 的绿描边与背景对比度不足，本轮 blob 计数恒 0（`x<220` 扫全高也只捞到状态栏的绿块）；最终结论靠**放大 5x 的 gutter 截图人工计数**。像素法用来交叉验证，不用来当唯一判据。

### 2026-12-14 沙盒全功能验收（§8 三波改动）新增十条（详见 LESSONS L183）

- **长驻 IDE 不能挂工具层 timeout**：后台起 `runIde` 时**不要给工具 `timeout`**——到点会把 IDE 整个进程树杀掉，日志戛然而止、窗口消失，看起来像崩溃（本轮把 10 分钟上限给了启动 shell，直接把在验 IDE 杀了）。沙盒是长驻进程，边界交给脚本里 `timeout` 包住**单个子步骤**。
- **前台判定按 pid，不按 hwnd**：模态对话框（选择实体 / Trust / Confirm Exit）是**独立顶层窗口但同 pid**。`ensure_front()` 用 `GetWindowThreadProcessId(GetForegroundWindow()) == ide_pid` 判「前台是 IDE」，否则一有对话框就误报「抢不到前台」并放弃输入；**已有模态在前台时不要再 raise 主窗**（会把对话框顶到后面）。
- **截图坐标按真实像素算**：`pyautogui.screenshot` 出的是 1920×1080，多模态看图会被缩成 1600×900 —— 照看图的坐标点会整体偏 ≈1.2 倍（本轮连点三次错页签、点到断点槽）。要么按真实像素换算，要么先 `crop` 放大再读字。
- **工具窗自绘列表 robot 读不到文本**：`//div[contains(@text,'JarSqlInterceptor')]` 恒 0 命中（自定义渲染单元格）。判据改「裁切 + 放大截图读字」，必要时把面板拉宽。
- **Settings 搜不到插件的自定义 Configurable**（输 "SQL Visualizer"/"MyBatis" 都是 `Nothing to show`）：GUI 改设置基本堵死。**正常退出 IDE 后**改沙盒 `config/options/<plugin>.xml` —— 本仓是 `<component name="MpSqlVisualizerSettings"><option name="sourceFrameSkipPrefixes" value="com.corp.jarengine." /></component>` —— 再重跑 `runIde`。
- **沙盒占着 JBR 锁时照样能跑定向测试**：`./gradlew` 因 transform 目录 `Device or resource busy` 直接失败且**零 XML**（看着像没跑）。用隔离 home 复用已下载依赖：`export GRADLE_USER_HOME=C:/Users/USER/glane GRADLE_RO_DEP_CACHE=C:/Users/USER/.gradle/caches`，再按**具体类名** `--tests`。
- **关沙盒是三段式**：`Alt+F4` → 「Confirm Exit」→ 「Process … Is Running：Terminate / Disconnect / Cancel」→ 若卡在「Waiting for process detach」点「Kill process」；出现确认框死循环就选 Disconnect，再补一次 `Alt+F4` 即可干净退出。**遗留应用进程按端口捞 PID**（`netstat -ano | grep :8086` → `taskkill //F //PID`），否则下次起服务端口被占。
- **缺语料直接补 demo，别记成「平台受限」**：本轮给 demo 加了**独立构建、刻意不列进根聚合 `<modules>`** 的模块 `selfdev-jar-framework-lib`（只以依赖 JAR 上 classpath ⇒ IDE 里没有源码），才第一次在真机把 F1（显示=跳转同源）与 F3(c2)（`⚠无源码，不可跳转`）同时测出来。步骤：`mvnd -f <模块>/pom.xml install -DskipTests` → 依赖方 pom 加依赖 → IDE `Reload All Maven Projects` → 端点触发。
- **同能力的多个入口要分别验收**：Action 修好 ≠ 工具窗修好。本轮 `T-QueryModeEntityType` 只修了右键 Action，工具窗口面板 `SqlToJavaPanel` 仍留早退分支（代码注释自称「未完成项」），计划册写着「已实施」、测试也全绿都没抓到 —— 验收清单要**按入口列**，代码里「未完成项 / 暂时落在 X 入口」这类注释就是待办信号。
- **极窄按钮（多值输入「…」扩展图标）合成点击点不中时不要死磕**：按「GUI 阻塞的替代收口」走定向测试 + 明确披露「面板交互未走到」，并把它单独记成待真机人工一次点击，别把没验洗成验过。

配两条装置小抄：Find Action 搜到目标后要**连按两次 Enter** 才执行（第一次常被补全列表吃掉）；输入框里残留上一次的字符会污染后续 paste —— 先 `Ctrl+A` 再 `Delete`，用截图确认清空。

### 2026-12-21 真机验收（本地包自更新 + 执行 SQL 链路）新增十五条

本轮验收 T-UsageViolations（Usage 违规清零）的两项此前「GUI 未触达」的条目，补到的坑全部可复用：

**装置侧**

- **沙盒容器必须落在 `build/` 之外，落点＝同级专属沙盒仓 `../sql-visualizer-recording/sandbox-live/<沙盒名>`**（T-SandboxReuse P0-1 约定；本轮曾临时挪到 `F:/tmp/MPSV-ACCEPT1221b`，那是权宜不是约定，别再照抄）：`PlatformPluginInstaller.devGuardOrFailure()` 用 `DEV_PATH_MARKERS = setOf("build","classes","out","target",".gradle")` 匹配 `jarPath`/`pluginDir`，命中就返回 `updates are not supported for a development-mode installation (path: …)`；`idea.log` 会打 `dev guard: jarPath=… | pluginDir=…`。症状＝About 页点「下载并安装」后状态行变「检查更新失败：…」（label 很宽，字被截断）。修法＝init 脚本把 `sandboxContainer` 指到 `../sql-visualizer-recording/sandbox-live/<沙盒名>`（与 `build.gradle.kts` 里 gifRecord 那条 `file("../sql-visualizer-recording/sandbox-live/MPSV-GifFresh")` 同款写法），首次启动自动生成 `<容器>/<project>/IU-2024.3.7.1`；把许可与信任态拷进新沙盒 `config/`（`config/idea.key` + `config/options/trusted-paths.xml`，源可用 `sandbox-live/MPSV-GifFresh/.../config/` 或归档仓 `seed/idea.key` + `seed/options/trusted-paths.xml`）再起。`sandbox-live/` 下容器不随插件仓 `build/` clean 消失、常驻本机（归档仓忽略其 plugins/system 等大件），收尾别删。
- **填路径进 `JBTextField` 用正斜杠**：`ac.paste_text` 走 PowerShell `Set-Clipboard`，字符串里的 `\t`、`\a` 仍会被解释成控制字符 → 路径变成 `F:<TAB>mp<BEL>ccept…` → 界面报「路径不合法: Illegal char <> at index 2」。填 `F:/...` 正斜杠路径，别填 `F:\...` 反斜杠路径。
- **robot 组件树没有 text 字段**：`POST /xpath/components` 的 `elementList` 只有 `{id,className,x,y,width,height}` —— 文案只能靠 `contains(@text,'…')` 探测（`find_one` 还要求唯一可见），**按文本找到按钮再 `click_component`**，别按固定坐标点（点错会触发别的动作，如把「下载并安装」点到「检查更新」→ 网络失败 → 状态卡 Failed）。**模态对话框在场时发 robot 查询会 20s `TimeoutError`**，模态期间只用 pyautogui 坐标 + 截图。
- **LightWeight 弹窗不在 robot 组件树**（runner 选择弹窗、原生数据源下拉菜单）：只能按截图坐标点。`pyautogui.screenshot` 出的 1600×900 是缩略读数，坐标 **×1.2** 才是 1920×1080 实屏（与上文「截图坐标按真实像素算」同源）。
- **别靠像素裁图放大猜 JLabel 文案**：本轮把控制台头部数据源下拉误读成「已换源」。文案判据用 robot `//div[contains(@text,'…')]` 探测或读 `idea.log`。另 `gui_guard.crop(..., scale=1.4)` 会 `TypeError: 'float' object cannot be interpreted as an integer` —— `scale` 传 int。
- **关 IDE 收尾**：`Alt+F4` → 「Confirm Exit」窗口 → `ensure_front()` 后 Enter；退出后 `python C:\Users\USER\.zcode\cli\parallel_tasks.py check` 要回「无活跃并行任务」。`sandbox-live/<沙盒名>` 容器常驻（不随 `build/` clean 消失，这正是迁出 build/ 的目的），收尾别删。

**本地包自更新链路（第 6 项）**

- 测试用本地包夹具：取已构建的发行 zip，改内层 jar 的 `plugin.xml` 版本号重打包（顶层目录 `mybatis-plus-sql-visualizer/`、lib 下内嵌版本 jar），用 `UpdateZipGuard.check` 核一遍（非目录条目数要对得上）。
- 走查顺序：About 页本地包目录填 `<本地包目录>`（夹具可放临时目录）→ robot 点「检测本地包」→ 状态「已找到 1 个安装包，最新 `<ver>`」→ robot 点「下载并安装」→ 「更新完成，重启 IDE 后生效（本地目录）」+ 出现「重启 IDE」按钮 → 点它 → `IdeRestartPrompt.restartWithConfirmation()` 弹 `Messages.showYesNoDialog`（bundle `update.restartConfirm.title` / `update.restartConfirm.content`）→ 按 Esc 取消（不真重启）。
- 开发沙盒里 `installFromLocal` 的动态卸载会被平台拒（`not unload-safe because of extension to non-dynamic EP com.intellij.sql.dialect`）→ 回退 `installRestartScript`（`UnzipCommand` 解到 `<sandbox>/plugins`）→ `InstalledRestartRequired`。**所以「更新完成」后必须点「重启 IDE」按钮才会进确认框**，不点不算走到该分支。

**执行 SQL 链路（第 7 项）**

- **方言识别前置**：源没做过 Test Connection 时平台 `DbSqlUtilCore.findSqlDialect` 返回 null → runner 列表为 0，界面提示 `execute.datasource.dialectMismatch.*`（文案自带解法：先用 Test Connection 确认能连上，平台才会把该源识别为 {0} 方言）。先到 Data Sources and Drivers 属性页对该源 Test Connection（成功读数为 `Succeeded MySQL 8.0.12`）再回预览面板执行。
- **凭据框**：User 字段空时**先点 User 填（root）再点 Password 填** —— 直接点密码位粘贴会粘进 User 字段变成 `rootroot` → `Access denied`。
- **预览面板「执行 SQL」换源两条坑**：① `prepared=true`（控制台已挂）时点「执行 SQL」走 `executeOnConsole` 静默复用旧 session（日志 `ds=<旧源>@localhost`），**不弹** runner 选择框 —— 要换源得先关面板（取消）再 `Alt+Shift+Q` 重开（`prepared=false` 才弹 3 runner 选择）；② 控制台头部原生数据源下拉只影响原生控制台，插件执行链仍按旧 runner —— 换源只认插件自己的「选择数据源」弹窗。
- **含 `?` 占位符的 SQL 走 Parameters 对话框填值执行会拿不到结果**（结果 tab 40 拍不出现，`execute.timeout.hint`）；改在预览面板 `#keyword` 填值让 SQL 内联字面量后正常出结果。结果判据：`DataSourceSelectorResults.kt` 的 `pickResultTab`（40 拍 / 16s）；成功日志含 `results refreshed (tick=1, forced=true, instanceChanged=true)`；`<sandbox>/system/database-log/database.0.log` 有对应 `session <id>` / `statement <id> results received`。

**Marketplace 回读是独立读数，别拿 CI 的 verifyMarketplace 顶替**

- CI 的 `verifyMarketplace` 三目标 `verdict OK` 只代表**本轮构建**；线上 `verifier.json` 是**已发布那一刻**的构建结果。修复只在集成分支时，线上仍 `resultType: WARNINGS`（读数示例：`Compatible. 15 usages of scheduled for removal API and 180 usages of deprecated API. 106 usages of experimental API. 5 override-only API usage violations`）属预期，要转 `OK` 必须发新版本后再回读新 updateId。
- 回读法：`https://plugins.jetbrains.com/files/<pluginId>/<updateId>/verification/IU-<build>/1.411/verifier.json` 需 `curl -sL`（301）；`/api/plugins/<id>/updates/<updateId>/verification` 是 404，`/api/plugins/<id>/updates` 的 update 对象没有 verification 字段。文件 ~12MB，**别整份 `json.load`**（截断会 `JSONDecodeError: Unterminated string`），只取 head 的 `resultType` / `verificationVerdict`。

### 2026-12-24 T-SecurityRedTeamV2 真机验收（243/262 双沙盒）新增十条

本轮补 SEC-01/02/03/06 + T-SAF-08 真机断言，跨 243 与 262 两个平台沙盒，踩到的装置坑全部可复用：

**沙盒身份与窗口定位（最高优先）**

- **独立容器下必须按沙盒 `config/.lock` 的 PID 精确匹配窗口，绝不按标题匹配**：`smoke_maximize.py` 与 `bc_common.sandbox_pid` 只适用于 `DEV_TREE/build/<沙盒名>/...` 默认容器；容器迁到 `sandbox-live/<沙盒名>` 后它们会失准或误命中日常 IDEA。本轮 262 沙盒的 Ultimate 试用弹窗点 "Continue for free" / "Restart to Continue for Free" 触发 restarter，重启出**日常 IDEA 2026.2**（`-Didea.paths.selector=IntelliJIdea2026.2`，装 `2026.12.11-beta.2` 旧插件），窗口标题同为 `mybatis-plus-sql-visualizer`，导致误把旧插件导出的「未中和 CSV」当成产品缺陷。**动作前必读 `.lock` → `EnumWindows` 按 pid 过滤 → 解除其他 mybatis 窗口的 TOPMOST → 只把目标 pid 置顶最大化**，并在截图/读数里附 pid。
- **262 沙盒的平台试用/Disposer 雷区**：`-PgifRecord=true` 起的 262 沙盒会弹 "Your Ultimate trial has ended"；点继续免费会触发重启到日常 IDEA，且 AI Assistant 的 `Disposer` 内存泄漏会让 `runIde` exit 7。正确用法＝**262 只用来取 MCP 数据，取完即收**，不要和试用弹窗纠缠；GUI 落盘/普通走查用稳定 243 沙盒，同一分支 jar 的中和逻辑一致，账面写明「分平台取证」即可，不冒充同一进程。
- `disabled_plugins.txt` 在 262 沙盒里原有 `com.intellij.modules.ultimate`（许可绕过），拷贝 GifFresh 配置时别用空文件把它覆盖掉，否则必弹试用框。

**262 MCP 真机口径（MCP 工具链需 262+，243 无 mcpserver 新形态）**

- 预置沙盒 `config/options/mcpServer.xml`（`McpServerSettings.enableMcpServer=true` + `mcpServerPort=64342`；日常 IDE 用 64343，别混）与 `mp-sql-visualizer.xml`（`mcpToolsEnabled=true`，默认也是 true）。`idea.key` 用 18284 字节 JetProfile（GifFresh 同款）。
- 客户端用仓内 `dev-support/mcp-test/mpsv-mcp-test.mjs`（`list` / `call`，BASE 默认 64342）；`list` 应命中 12 个 `sqlv_*`。**每个工具都带 `projectPath`**（平台注入的必填消歧参数，省略会报 "Unable to determine the target project"）；`sqlv_explain` 四个参数 `selectSql/dataSource/dialect/maxRows` 全必填，缺一个报 "This callable does not support a default call"。
- 判据要对账 `idea.log` 的 `[MCP-AUDIT]`（tool/status/elapsedMs/error），并做**反向对照**：SEC-02 用两组 `/*!` 注入（应 `sql_blocked`）+ 一组普通注释（应穿过守卫到 `datasource_unreachable`，证明不是「一律拒」假绿）。

**夹具与落盘取证**

- **SEC-06 CSV 公式中和真机夹具**：在 `<当前项目>/.idea/sql-visualizer/sql-history/sql-history-YYYY-MM-DD.sql` 写一条 `-- source: +1+1 | time: 1 | 2026-12-24 21:10:00.000 --\n=cmd|'/c calc'!A0`（`.idea/` 已被 gitignore，验完删）；SQL 历史页双击该文件展开 → 行右键「导出 SQL」→ 格式选 CSV → 落盘期望 `time,source,duration_ms,sql\n...,'+1+1,1,'=cmd|'/c calc'!A0\n`，字符级核对 `+`/`=` 前置单引号。243 历史右键菜单含禁用项占位，用键盘 `Down×N` 会偏移，按菜单像素坐标直接点「导出 SQL」。
- **文件保存对话框两条**：① 提权 `_run_elev.bat` 会弹 `cmd.exe` 抢焦点，脚本开头须 `ShowWindow(h, SW_MINIMIZE)` 所有 cmd 窗口 + `AttachThreadInput`/`SetForegroundWindow(dialog)`；② 243 经典保存对话框接受绝对路径，而 262/HTML 报告用的 IntelliJ FileChooser 在 File name 框填绝对路径会变红框判无效——应先导航到目标目录再填纯文件名；确定按钮坐标用对话框 `rect` 比例算，别肉眼估。
- **反向对照 + 落盘计数**：SEC-03 用参数注入 `<script>alert(1)</script>` 导出 HTML 报告，断言「裸 `<script>alert(1)</script>` 0 处、`&lt;script&gt;` 4 处」（SQL 高亮 2 + 参数表 2）；T-SAF-08 导出 22 键设置 JSON → 改 `logicDeleteValue` / `tenantColumnName` 为非法值 → 导入 → 红字拒绝且非法值未落盘。

**收尾**

- 独立沙盒按 `.lock` pid 确认进程退出、`parallel_tasks.py done --name <具体名>`（禁裸 `done`）、清理临时夹具与 `.local/` 临时 init 脚本（不入库）；若曾解除日常 IDEA 的 TOPMOST，说明已恢复，不动其配置。

### 2026-12-26 两条集成分支合入 master 后 262 真机叠加冒烟新增七条

本轮在 `master @ ac28985cf`（T-SecurityRedTeamV2 + FR-0063 合流后）用 262 独立沙盒做 4 项真机闭环冒烟（FR-0063 默认关/跳转/预览、SEC-02 MCP `/*!` 拦截、T-SAF-08 设置导入拒绝、MCP 12 工具与脱敏默认关），缺陷 0。新增/复发的可复用口径：

- **【复发·Seen 2×】长驻 `runIde` 绝不能挂工具层 `timeout`**：本轮又把 Bash 后台 shell 设成 `timeout_ms=600000`，到点直接杀掉整个进程树（PID 37096 在 11:59:10 `idea.log` 戛然而止，窗口消失，看起来像崩溃；与 2026-12-14 那条是同一个坑）。**正解＝从 Bash 用 `powershell -NoProfile -Command "Start-Process -FilePath 'powershell.exe' -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-File','<启动脚本>' -WindowStyle Hidden"` 起独立进程**，脱离 Bash shell 生命周期；硬边界放在脚本内部子步骤上，收尾由探针正常 `Alt+F4` 退出 IDE 结束进程。
- **Settings 对话框不在 robot 组件树，且 `settings_open()` 的 `//div[contains(@accessiblename,'Settings')]` 会假阳性**：本轮它把 Windows「设置」窗口（SystemSettings.exe，PID 不同）当成 IDE Settings 已打开，后续 `click_xy` + `typewrite` 全打进编辑器（造成内存污染，靠 `Ctrl+Z` 撤销 + demo 仓 `git status` 干净才收场）。**判据改为按沙盒 PID 枚举顶层窗口标题含 `Settings`**；Settings 对话框控件用截图 ×1.2 换算物理坐标点，不要指望 robot 树；误输入后先 `Ctrl+Z` 并以 `git status` 确认磁盘未污染。
- **gutter 坐标不可跨 IDE 实例沿用**：`crop_gutter` 的硬编码框 `(490,760,690,855)` 是 243 沙盒的布局；262 沙盒重启后项目面板变窄，同一行的图标左移 ≈135px（本轮按旧坐标点 `(558,814)`/`(542,815)` 两连空点）。**判据＝从当轮全屏帧局部裁切放大**（如 `(370,760,480,850)` 4× 出 `21-zoom.png`）读图标中心，再按缩放逆换算物理坐标；只在同实例同布局下复用。
- **About 页「导入」弹的是原生文件选择框，不是文本域**：直接往里 `pyautogui.write(JSON)` 只会进「文件名」框。正确做法＝把非法 JSON 落夹具文件（如 `{"version":1,"tenantColumnName":"bad-name"}`），在「文件名」框填绝对路径 + `Enter`；判据是红字「设置导入失败：导入已拒绝…非标识符形状…」且不污染现有设置。
- **262 同盒可兼做 GUI 与 MCP，但 MCP 四参仍须全传**：`sqlv_explain` 的 `selectSql/dataSource/dialect/maxRows` 任一缺省即报 `This callable does not support a default call`（不含参名提示），空串 `""` 算显式传参；判据对账 `[MCP-AUDIT]` 两行（`sql_blocked` vs `datasource_not_found`），与 12-24 口径一致。
- **demo 工程 `Project JDK is not defined` 会阻断 SEC-01 premain 真机触发**：本轮无法从 IDE Run `MybatisPlusDemoApplication`，`-javaagent` token 握手未触发。遇到此提示时**登记为「环境受限未验证」+ 合并前既有真机证据 + gate 收口**，不判产品失败也不冒充通过；要补验需先给沙盒 demo 配好 JDK 再跑主类。
- **合并后叠加冒烟的入账口径**：两分支各自的完整真机验收已在分支完成、合并阶段零生产代码改动时，不必重复全量走查；用「4 项真机闭环 + 未验项单列 + 证据分级 + CI 读数」出一份集中冒烟验收文档，登记 `docs/索引/主题-索引.md` §2 与 §9（同步更新 §9 篇数），并在账面写明「本轮不重复项」及其既有证据。

## 缺陷登记与修复流程

1. **登记**：UI-0xx 行＝发现批次/用例｜复现（实际 vs 预期，带 frame）｜修复分支/提交｜定向验证（含反向红数）｜沙盒复验。登记≠修复，先登记继续验收。
2. **修复**：独立工作树+分支（扁平名）；「每完成一件可提交的就立即提交」；修复必带**定向测试 + 反向验证**（临时摘修复→恰好红 N 例→恢复绿）；禁跑全量、禁 clean、禁 `--stop`。
3. **接手掉线代理**：先 `git status` + 搜临时探针/RED PROBE 注释，确认没停在「先红」中间态（生产代码被改直写=摘掉安全闸门，照原样提交等于事故）。
4. **回填写工作树副本**：派活写明「计划文档回写你工作树里的副本，主仓副本只读」。
5. 合并后**原路径复验**：用当初登记缺陷的同一操作路径在新包重放，通过才闭环；复验只覆盖原路径，不外推整组。

## 收尾清单

```
□ 44 组审计表终版（通过/部分/未验/阻断如实）
□ 临时探针清单登记（留 record/ 按先例，注明可删）
□ 证据帧归档说明（build/*-shots/ 生命周期）
□ dev 树 git status 干净 + 领先笔数盘点（不 push、不发布、dev 不回流 master）
□ 沙盒现场态记录（方言/激活状态/口令时效/工具窗布局），下批重启前恢复项列明
□ 后台任务/登记表注销核对（done --name 逐个）
□ 沙盒身份复核（按 `config/.lock` 的 pid，不按标题；已确认无日常 IDEA 误操作）
□ 新坑/新定例回写 skill 与记忆
□ 并行共享工作区只按自己路径提交（`git add <paths> && git commit -m "..." -- <paths>`），不带走他人未提交改动
```

### 2026-12-29 FR-0067 真机走查（Ubuntu/X11 + 262 沙盒）新增五条

- **Linux 侧起沙盒走 `-PgifRecord=true` 的 262 沙盒**（`sandbox-live/MPSV-GifFresh`，许可 `idea.key` 为 18284 字节 JetProfile，缺失时从 `sql-visualizer-recording/seed-live/idea.key` 恢复）。243 沙盒在本机只有 5284 字节 certificate-key，会弹 `Manage Licenses`；262 沙盒 `prepareSandbox` 会把 `config/disabled_plugins.txt` **清空**，之后弹 `Your Ultimate trial has ended`——写回 `com.intellij.ml.llm` / `com.intellij.modules.ultimate` / `com.jetbrains.codeWithMe` 三行，再**复用 runIde 已生成好的 IDE 命令行直启**（`tr '\0' '\n' < /proc/<ide-pid>/cmdline` 存盘 → `mapfile -t ARGS < file; nohup "${ARGS[@]}" &`），不要重跑 gradle（会再清一次）。
- **运行中的沙盒 IDE 千万别杀 fcitx5**：AWT 的 XIM 客户端会卡死在 `XlibWrapper.XFilterEvent`（jstack 实证：`AWT-XAWT` 线程 RUNNABLE 在 native、EDT 等 `awtLock`、整个 IDE 冻结且 `idea.log` 停写，threadDump 目录名带 `XInputMethod.setXICFocusNative-20sec`）。直启时加 `env -u XMODIFIERS -u GTK_IM_MODULE -u QT_IM_MODULE` 让 AWT 不连 XIM，`xdotool` 的键盘输入才稳。
- **Linux 下文本输入一律走剪贴板**：`xdotool type` 在 fcitx5 在场时会被吞空格/换中文词（实测 `SELECT * FROM t_user` 变 `SELECT* FROM他—user`），Find Action 框里还会乱序。装 `xclip`（`sudo -n apt-get install -y xclip`）后 `printf '…' | xclip -selection clipboard -i` + `xdotool key --clearmodifiers ctrl+v`；先 `xdotool mousemove … click 1` 点进编辑区再贴。
- **右侧工具窗图标用像素定位**：`scrot -o -a 1850,60,70,760` 裁右侧条带 → 按蓝像素（`b>150 && b-r>60 && b-g>30`）聚簇取中心（本轮 `sqlLog.svg` 在实屏 `(1899, 213)`）；页签点击坐标按 `scrot` 全屏帧 ×1.2 换算（1920×1080 实屏、1600 宽预览）。
- **切回瞬间观感用连拍帧取证**：`for i in 1..8; do scrot -o -a <结果区 rect> …; done`，按暗像素占比判「空帧 → 过渡帧 → 稳定帧」，可判「是否闪现准备中占位/降级横幅」（FR-0067 实测第 3 帧已是渲染好的 SQL，无横幅）。
