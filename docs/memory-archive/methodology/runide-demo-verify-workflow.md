---
name: runide-demo-verify-workflow
description: runIde 沙盒真机验证工作流——启动/驱动方式（pyautogui 实测）、沙盒配置预置法绕过点不进的设置对话框、demo 工程与端点、截图置档、收工必须确认进程真退出
metadata:
  node_type: memory
  type: project
  originSessionId: sess_d6e343e6-ef6b-4fa4-8f8c-024727ecdadd
---

runIde 沙盒真机验证的可复用路线。

**环境定位**
- dev 分支固定占用 worktree `F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-dev`，主仓库 `git checkout dev` 会报 already used by worktree——dev 上做事直接进该目录。
- 插件 demo 项目：`F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo/`，子工程 `jpa-hibernate-demo`（含 `HibernateTemplateDemoServiceImpl.getHeadData`＝用户反馈同款「拼接变量 + new String[]/new Object[] 双数组传参」；**20261005 起新增形态 18＝带 FROM 的 HQL DELETE+嵌入段路径 `delete from WmsDockBooking booking where booking.updateInfo.createdTime < ?1` 与形态 19＝SELECT 嵌入段+普通属性混合**〔demo 仓 `a0b827b`，T-HqlUpdateEntityMap 沙盒走查语料，形态 17=`updateEmbeddedCreatedTime` 为报障原始形态〕；**20261006 起新增 O-111 复现载体=`JpaParamOrderReproController`（`/jpa/paramOrder/occupyEmptyTcLocation`）**——用户截图同款链式 setParameter 6 set/5 名写重+`createQuery(hql, Long.class)`+join+order by，配套实体 WmsLocation/WmsZone/WmsLocationAGVPositionType（ddl-auto=update 启动自动建表），Controller KDoc 内含 V83 六步验收清单（静态预览逐位比对+表名显示+写重灰字提示+复制可执行 SQL），见 [[project-pending-plans]] T-JpaParamOrder 条）、`mybatis-plus-demo`、`mybatis-plus-join-demo`（`MybatisPlusJoinDemoApplication`，端口 8082）、`selfdev-framework-demo`。`DemoRecognitionTest` 以相对路径 `../mybatis-plus-sql-visualizer-demo/jpa-hibernate-demo` 加载，真机验证也用它。
- **`F:/code/Java/Gitee/SongRenShuo/mpsv-walk-proj` 不是 jpa demo 的副本**（20261005 探查定案）：pom `probe:mpsv-walk-probe`、包名 `probe`，是 MyBatis-Plus 注解 SQL（@TableName/@Select/@Delete/@Insert）的走查语料工程，零 JPA/Hibernate 内容，**不在任何 git 仓内**——勿改名/勿并入 jpa 体系。
- Git Bash 里并行检查命令须用正斜杠：`python "C:/Users/USER/.zcode/cli/parallel_tasks.py" check`——反斜杠路径被吞成 `C:\UsersUSER…` 直接报 file not found。

**启动与驱动（2026-09-22 实测定型，最省事的一套）**
- **一条命令直接开工程**：`./gradlew runIde --args="<demo 工程绝对路径>" -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs="-Xmx3g -XX:MaxMetaspaceSize=1024m"`——不必再走 File→Open 菜单。沙盒启动约 1~2 分钟。
- **驱动用 pyautogui（本机 Python310 已装 pyautogui/pygetwindow/pyperclip/PIL）**：`pyautogui.screenshot()` 存图 → 用 Read 看图定坐标 → `click/doubleClick/hotkey` 操作；窗口查找用 `pygetwindow`。
  比 CUA 路线（见下「历史路线」）少一层 frame/权限问题，实测可直接完成「双击 Services 面板运行项 / 点面板工具栏图标 / 打开设置」等操作。
- **`window.activate()` 会抛 `PyGetWindowException: Error code … 0 - 操作成功完成`——是假错**，窗口其实已置前；用 `try/except` 包住继续即可，别据此判定失败。
- **Git Bash 的 PATH 有时被换成 Windows 格式**（`/usr/bin` 与 POSIX git 路径丢失，`git`/`curl`/`python` 全报 command not found）→ 显式前置 `export PATH="/usr/bin:/bin:/c/Program Files/Git/cmd:/d/HuanJing/Python/Python310:/d/HuanJing/Python/Python310/Scripts:$PATH"`；**发 HTTP 请求用 `python -c "urllib.request.urlopen(...)"`**，别依赖 curl。
- **⚠️ 本机 GUI 自动化下鼠标点击进不到模态设置对话框**（`Settings` 窗口对绝对坐标点击无响应，同批坐标在主窗口有效；键盘可达——Escape 能关窗）→ 凡「必须先改设置页开关」的走查步骤，改用下面的**配置预置法**。**判据**：点了 `OK` 之后 `pygetwindow` 里 `Settings` 窗口仍在＝点击没进去（不是「点了但没生效」）；换 `press('escape')` 若窗口随即消失，即证明是「鼠标进不去、键盘可达」而非窗口无响应。
- **`click()` 是静默无操作**：坐标没落在交互控件上时既不报错也不生效（曾把脱敏复选框连点两次都没勾上）→ 每次点击后**必须再看一眼截图确认状态变了**，别据「API 没报错」判成功。

**沙盒配置预置法（绕开点不进的设置对话框）**
- 沙盒配置目录 `<repo>/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/config/`，插件设置文件 `config/options/mp-sql-visualizer.xml`（`<component name="MpSqlVisualizerSettings">` 下若干 `<option name=… value=…>`）。
- **可直接编辑该文件预置开关**（IDE 未运行时改），再启动沙盒即生效——实测用它验「脱敏」通道，省掉整条对话框交互。**改前先备份或记住原值**（同一沙盒会跨轮复用）。
- **也可以整目录复制用户真机沙盒的 config**（`<repo>/.intellijPlatform/sandbox/.../IU-2024.3.7.1/config` ← 用户沙盒同名目录），这样 demo 已在最近项目、`enhancedCaptureConfirmed=true` 已授权，省掉「注入确认弹窗」等一串干扰。

**走查判据（本项目实测有效）**
- 面板位置是否对：比**面板 meta 的 `[文件:行]`** 与**控制台标记行** `SQLVIS-SOURCE|相对路径|行号`（两条独立路径，互为对照）；同一进程内多次请求若显示同一位置＝缓存冻结形态，见 [[pitfall-agent-locator-cache-stale-line]]。
- 通道是否真生效：`idea.log` 里 `CONFIG 已生效（pid=…, ACK#N）：disabled=…` 一行即证（见 [[pitfall-agent-config-channel-never-applied]]）；开关联动链是 `startCapture: 已开始捕捉` → `pushCaptureActive: 已下发 CONFIG` → ACK 行。
- 条目来自哪条通道：看库角标（`[DM（达梦）]`/`[MySQL]`＝增强通道，见 [[pitfall-agent-config-channel-never-applied]] 的通道判定）。
- 截图置档：`.ps1` 脚本跑 PowerShell `System.Drawing` CopyFromScreen 全屏存 PNG（inline `-Command` 的 `$` 转义会炸）；本轮直接 `pyautogui.screenshot().save(...)` 存到工作区外的临时目录（如 `F:/code/Java/Gitee/SongRenShuo/mpsv-walk/`）更省事。

**⚠️ 收工必须确认沙盒 IDE 进程真的退出**（2026-09-21 与 2026-09-22 两轮都踩）
- 强停 gradle 任务（TaskStop）**不会**带走 IDE 的 JBR `java.exe` 与 `fsnotifier.exe`；残留进程锁住 `~/.gradle/caches/9.7.0/transforms/<hash>`，让**下一次 `runIde` 直接 `BUILD FAILED`**（`Unable to delete directory …`，连带 `:plainFjpfJar`/`:patchPluginXml`/`:compileMcpStubKotlin` 三处 FAILED）。清理＝`Get-Process -Id <IDE pid> | Stop-Process -Force` + 杀 `fsnotifier`。同族见 [[pitfall-regression-false-failure-flakes]]。
- 正常退出路径＝`Alt+F4` → `Confirm Exit` 框（Enter）→ 若应用还在跑会再来一个确认框（Enter）；**退出后必须验两个事实**：IDE 窗口消失 **且** 应用端口（如 8082）不再 LISTENING。`Ctrl+C` 或 `pkill java` 都可能只杀一部分。

**20261013 补充（demo 仓新增第八个子模块 + 独立跑 demo 应用的验证套路）**
- **demo 仓新增 `jpa-embedded-prefix-demo`**（端口 **8087** / 同库 `jpa_demo` / 独立表 `wms_inventory_embed_demo`）＝
  `@Embedded` 嵌入列前缀复现载体，详见 [[project-embedded-col-prefix-gap]]。**两条形态约束值得记住**：
  ①复现「命名策略影响列名」必须让 Hibernate 真的按该策略建表，而**命名策略是模块级全局配置**——
  往既有 `jpa-hibernate-demo` 加 component-path 会把它那边**裸字段**嵌入语料
  （`UpdateInfo.createdTime`/`Address.street`/`Zipcode.zip`，全无 `@Column`）改成
  `update_info_created_time`/`address_street`，**推翻 T-HqlUpdateEntityMap 已交付用例的前提**（计划文档明写
  「无 @Column ⇒ 隐式命名策略 ⇒ created_time」）；给它补显式注解去钉住旧名同样会偷换前提。故**必须新开模块**。
  ②本仓父 pom 是**纯聚合 POM**（子模块各自挂 `spring-boot-starter-parent`，无父子继承），加模块＝
  `<modules>` 加一行 + 新目录，零波及其他语料。
- **端口占用**：8081~8086 已被占（mybatis-plus 8081 / mpj 8082 / jpa 8083 / kotlin 8084 / multi-orm 8085 /
  selfdev 8086）→ 新模块用 **8087**。**开模块前先核端口，别照抄**。
- **独立跑 demo 应用做真库验证（不走 IDE）**：`mvnd -o -pl <模块> package -DskipTests` →
  `java -jar <模块>/target/<模块>-1.0.0.jar > /tmp/app.log 2>&1 &` → 等端口 → `python urllib.request` 打端点
  → 收尾杀进程。**这是「真库列名/数据」类断言的取证路，比截图强**：Hibernate `ddl-auto=update` 的
  `create table …` 语句就打在启动日志里，列名对不对一眼可见；再配一个读 `information_schema.columns` 的端点
  作为**权威判据来源**（本轮 `/embed-prefix/columns` 即此，回 `["id","move_tool_pallet_no","qty_base_qty","warehouse_id"]`）。
- **⚠️ 收尾杀进程的 PID 坑（本轮实测踩到）**：`cd X && A && B > log 2>&1 &` 这种写法里**裸 `&` 作用于整条
  `&&` 链**，`$!` 拿到的是**子 shell 的 PID、不是 B 的**——`kill -9 $!` 杀不掉 java，服务继续占着端口
  （末态 `PORT_STILL_OPEN`）。**正解＝按端口查 LISTENING PID**：`netstat -ano | grep ":8087" | grep LISTENING`
  取第 5 列，`taskkill //F //PID <pid>`（Git Bash 下 flag 双斜杠），再 `netstat` 复验空。
  **纪律＝启动脚本必须显式包含「杀进程 + 验端口已释放」**，别只看应用自己的日志说停就停。
- **seed/演示数据的事务坑**：把 seed 写成启动类里的 `@Bean CommandLineRunner` + `@Transactional`
  **事务对 lambda 不生效** ⇒ `persist` 抛 `TransactionRequiredException`，应用**直接启动失败**
  （表现为端口始终起不来）。改独立 `@Component implements CommandLineRunner` 的 `@Transactional` 方法才生效。
  **排查提示**：首跑失败时**先 grep 启动日志里的建表 DDL**（`create table …`）——它可能已经成功建表，
  即「命名/映射前提已被坐实、坏的只是 seed」两件事分开，别把启动失败一律当成配置写错。
- **demo 复现用例为什么必须新开模块（用户问过「为什么不用 jpa-hibernate-demo」）**：复现「命名策略影响列名」
  必须让 Hibernate 真的按该策略建表，而**命名策略是模块级全局配置**；往既有 `jpa-hibernate-demo` 加
  component-path 会把它那边**裸字段**嵌入语料（`UpdateInfo.createdTime`/`Address.street`/`Zipcode.zip`，
  全无 `@Column`）改成 `update_info_created_time`/`address_street`，**推翻已交付用例的前缀**
  （`T-HqlUpdateEntityMap` 计划文档明写「无 @Column ⇒ 隐式命名策略 ⇒ `created_time`」）；
  给它补显式注解去「钉住」旧名同样会**偷换该用例的前提**。⇒ 新开模块（自带 `application.yml` 只作用于自己）。
- **demo 复现用例必须有插件侧门禁**：demo 仓自己的「能跑起来」证明不了「插件能预览它」。本仓先例＝
  `ui/gutter/DemoRecognitionTest`（加载真实 demo 文件数 gutter 图标）、本轮新增
  `ui/gutter/DemoEmbeddedPrefixReproAnchorTest`（加载复现模块的服务源码，断言每个调用**恰 1 枚**图标）；
  二者都以相对路径 `../mybatis-plus-sql-visualizer-demo/...` 读 demo 源文件，**改 demo 语料前先看这两条会不会红**。

**20261006 第六轮实测补充（T-JpaParamOrder V83 真机复验批：demo 出包与自检口径）**
- **给用户装新构建复测的搬运路径**：`./gradlew buildPlugin` 产出 `build/distributions/mybatis-plus-sql-visualizer-<版本>.zip`（本批 8,156,978 字节，版本号仍 `2026.10.6` 未换）→ 用户 IDE Settings → Plugins → ⚙ → Install Plugin from Disk 装 zip → 重启。**告诉用户复测时可先用旧包看「修复前现状」做对照**（旧包无 F1~F5）。
- **demo 工程的 JPA 语料用 mvnd（不是 mvn）编译**：本机无独立 maven，`mvn` 报 command not found；实际工具=`D:\HuanJing\Maven\maven-mvnd-1.0.3\bin\mvnd.cmd`（用户用 mvnd 而非 mvn）。离线编译：`mvnd.cmd -q -pl jpa-hibernate-demo -am compile -o -DskipTests`（`-o` 离线走本地 .m2，省代理/网络）；class 产物落 `jpa-hibernate-demo/target/classes/...` 即证通过。
- **参数面板「空回显」类反馈的两分诊（真机与 headless 对账的实证路线）**：先用 demo 精确场景写 headless 复刻断言（`previewHql` → `ParameterReplacer.buildExecutableSql`，同面板同源机制）——**headless 全对而真机异常时，优先怀疑「装的不是新包」或两条渲染链差异（面板 showResult 走 renderSql；「执行 SQL」对话框也是同一主面板实例），而不是渲染链本身坏**。实操锚点（20261006 实测）：headless 复刻证明 `locationStatus=3` 渲染 `status = '3'` 引号在位=**渲染链清白**；真机裸 `3` 无法在 headless 复现，交用户装新构建（含 840ffe5）复测。
- **参数框里的灰字 `[1, 2, 3]` 是占位提示不是值**：来自集合命名启发式（以 `s` 结尾判集合）；`locationStatus` 曾被误配（旧排除表只匹配裸词 `status`）——20261006 已修（排除表后缀匹配，`840ffe5`）。**区分「值」与「占位」是读参数面板截图的第一步**。
- **fixture 里实体类必须给真实 @Entity/@Table/@Column 注解**，否则列名映射不生效、断言里的 `warehouse_id` 会实得 `warehouseId`（属性名未转列名）——该现象只说明夹具没注解，**不是产品 bug**（曾因此误判一次，补注解后转绿）。

**20261007 补充（T-StackHoverUi 验收排障沉淀：沙盒里到底是哪版代码的判定法）**
- **runIde 沙盒插件 jar 的 mtime 全被确定性构建抹成 1980**——判断「沙盒里是不是新代码」不能看时间戳，用内容判：python zipfile 扫 jar 的 namelist 查本轮新增类名（如 `StackFrameHover`）在不在。
- **更快的权威判据＝插件 About 对话框的「内部构建建 (MPV-Build)」时间戳**（形如 `1791340233005 (2026-10-07 10:30:33)`）——那是 jar 烤入时刻，晚于功能提交即含新代码；用户重启沙盒后让他截 About 页即可远程判定，不必翻沙盒目录。
- **沙盒有多份，先确认用户在跑哪份**：默认 `~/.intellijPlatform/sandbox/plugins/`（可能躺着远古版本，实测存过 2026.8.21）、任务专属 `build/t-*/<任务>/IU-2024.3.7.1/plugins/`（如 t-release107）、测试沙盒 `build/test-sandbox/shardN/`。用户说「主分支沙盒」≠默认沙盒——排障第一步先定位实际 jar 再判版本。
- **「真机看不到某字段/功能」先查数据流分支覆盖再怀疑新代码**：同模型多构造分支时字段可能只在部分出口透传（实例=日志预览 `toPreviewResultInternal` 三分支只有兜底分支带 stackDigest，带参数条目走识别分支即丢——headless 用例全绿因测的是兜底分支）；用用户「A 条目看得到、B 条目看不到」的对照观察定位分支差。


- 全程 screenshot + 坐标点击；坐标须带最近一次 screenshot 返回的 `frame_id`，否则 hit-test 可能落到别的窗口被拒。CUA 对沙盒窗口截图时好时坏（`Screenshot unavailable … hidden or unrendered window`）、frame 易过期；**键盘发送前必须先用一次点击把 IDE 置前**，否则报 `frontmost_pid_mismatch`。
- 打开项目：`Alt+F` → File 菜单 → Open... → 路径框 Ctrl+A 后输入完整路径 → OK → This Window。**勿走 Ctrl+Shift+A 搜 "Open..."——回车会误开 Settings**。左上角汉堡菜单可能被 explorer 小窗遮挡，Alt+F 助记键最稳。
- 打开文件 Ctrl+Shift+N；跳行 Ctrl+G；工具窗口菜单只能键盘导航：View → Tool Windows 子菜单里 `SQL Visualizer` 是**第 13 项**（`Down×12 + Return`）。
- **一个 JBR 进程承载整个 IDE，多窗口（含模态框）是独立 CUA window**——弹窗出现时观察的 `window` 会变成弹窗，需按 `window_id` 绑定或用 Escape 关掉再继续。
- **读像素必须裁剪放大**：面板诊断行等小字号文本在原始分辨率下会看错（曾把两行误判成一行）。

**2026-09-07 核实收尾**：计划 20260903-1700（HQL 自定义 DAO 拼接变量无预览图标）全项完成——T-01 extractArgumentText 委托 extractHqlString / T-02 ParamSource.NAME_VALUE_ARRAYS / T-03 三测试均到位；CustomDaoHqlLocatorTest 19/19 + JPA 族 231/231 零失败；demo 真机 gutter 图标、HQL 完整展开、wms_dock_booking、三参数面板全对。截图 `docs/images/screenshot-06-hql-concat-customdao-preview.png`，dev 提交 3876eba。

**2026-09-21 沙盒验收沉淀（T-AgentHeartbeat 两轮实测，清单 `docs/测试沙盒验证清单.md` 已同步）**
- **冻结应用进程模拟「停摆」**：`kill -STOP <pid>` 在 Git Bash 里对**原生 Windows PID 不可用**（报 `No such process`）。改用 ntdll：`OpenProcess(0x800)` + `NtSuspendProcess` / `NtResumeProcess`（PowerShell `Add-Type` P/Invoke）。判定冻结成功＝端口仍 LISTENING 但 curl 返回 `000`。**副作用**：恢复后 HikariCP 会打 `Thread starvation or clock leap detected`——预期，不是缺陷。

**2026-09-22 沙盒走查（T-AgentConfigChannel 六步，读数存验收文档 §3）**
- 六步＝①开关关着不采集 ②点开始能捕到 ③停止真停 ④脱敏打码观感 ⑤位置 42/63 对照 ⑥增强捕获关掉后控制台回落。**①~⑥ 全通过**（④ 用上面「配置预置法」验的；⑥ 由用户自测确认）。
- **① 的判据是「请求成功而面板仍空」**：应用端口通、HTTP 200，面板却 0 条——两件事同时成立才算通过（只测「没条目」无法排除「应用根本没跑」）。
- **③ 的判据同理要双向**：请求仍 200 且控制台能看到结果行（如 `<= ROW: …`，证明 SQL 真执行了），而面板无新增。
- 本轮顺带确认：**用户自己工程里的条目位置也随调用点各自不同**（同一 service 的 `:73` 与 `:105` 各两条），即 O-55 修复在真实工程里同样成立——可当作「位置不再被钉死」的旁证。
- **交付收口**：三车道 + T-08 + T-ST-02b2 合入 master（`a2b973a`）；最终态 `testShards` 三片全绿（5644 用例）、`verifyGate` 三目标 Compatible、agent 83 例 0 失败。

**沙盒版本切换（临时用其它版本，2026-09-07 问答沉淀）**
- runIde 沙盒完全隔离个人 IDE：目录 `.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-<版本>/`（自带 config/system），从不读 `%APPDATA%\JetBrains\IntelliJIdea*`；沙盒里只有插件本体 + build.gradle.kts 声明的 bundled 依赖（java/kotlin/database/diagram）+ 全新默认设置——个人插件/设置不会出现，除非在沙盒内主动开 Settings Sync（全新安装首次启动须激活 Ultimate，登录 JetBrains 账号即可）。
- build.gradle.kts 写死 `intellijIdeaUltimate("2024.3.7.1")`，`-PplatformVersion` 当前未接线、不会生效。临时切换：改该行为目标版本 → runIde → `git checkout build.gradle.kts` 还原；长期支持按 IPGP 官方 parametrize 写法改读 `providers.gradleProperty("platformVersion")`。
- 沙盒按版本分目录，切回互不影响；新版本首次启动下载发行版约 2GB（gradle.properties 已配代理）；用完删该版本目录省空间。sinceBuild=243 且 2026.2.1 本就在 verifyPlugin 目标内，兼容性已确认。
- 耦合点：`testDatabase` doFirst 写死从 `IU-2024.3.7.1` 沙盒复制 jdbc-drivers（build.gradle.kts:522），版本切走后路径缺失静默跳过——跑测试前先切回原版本。

**2026-09-23 第二轮实测补充（首启与输入法两坑）**
- **沙盒首次启动会卡在「Trust and Open Project」模态框**：表现是日志停在索引阶段后 10 分钟无输出、IDE 窗口根本不出现。处置＝截图找到该框 → 勾「Trust all projects in 'SongRenShuo' folder」→ 点 Trust；此后沙盒配置记住信任，重启不再问。**别把「窗口没出现」当成还在编译**。
- **本机中文 IME 会吃掉 pyautogui 的 `typewrite`**（实测 `sa` 被转成「萨」写进别的字段）→ 一切文本输入改走剪贴板：`pyperclip.copy(...)` + `hotkey('ctrl','v')`。
- **窗口最大化 + 置顶**可免「点到别的窗口」：`win.maximize()` 后用 ctypes `SetWindowPos(hwnd, -1 /*HWND_TOPMOST*/, …, SWP_NOMOVE|SWP_NOSIZE|SWP_SHOWWINDOW)`；驱动脚本见 `F:/code/Java/Gitee/SongRenShuo/mpsv-walk/mpsv_walk.py`（shot/focus/pin/click/paste/hotkey 子命令，一次一个动作便于「看一眼再点」）。
- **「Data Sources and Drivers」模态框鼠标点击有效**（与 Settings 框不同）：`+` → 类型搜索框输入 `Microsoft SQL Server` → 点 Recent 里的条目 → 填 Host/Port/User/Password/Database（全部走剪贴板）。**注意 `escape` 会直接关掉整个对话框并丢数据**，填表期间别按。MSSQL 驱动可由 IDE 自行下载（实测成功 → 说明沙盒有外网，`download.jetbrains.com` 直连可达；`repo1.maven.org` 用 curl/schannel 会报吊销检查失败，但 IDE 走 JVM TLS 不受影响）。
- **面板可点路径**：Find Action（`ctrl+shift+a`）搜 `SQL Vis` 后**点第一行**（`Activate SQL Visualizer window`）比按 Enter 可靠；工具窗在右停靠，四个页签「SQL 日志 / 日志 → SQL / SQL → Java (Beta) / SQL 历史」。

**2026-09-23 第三轮实测补充（手工建数据源走通 DAS 内省 + 三个点击坐标坑）**
- **让沙盒完成 DAS 内省的唯一可行路径＝在沙盒里手工新建数据源**（seed 文件那条路从根上不成立，见 [[pitfall-das-seed-model-quarantined]]）。262 沙盒（`-PgifRecord=true`，IU-2026.2.1）实测步骤：Database 工具窗 `+` → 键盘下移选中 **`Data Source from URL`** → 粘 JDBC URL → Driver 自动切到对应方言 → **Download** 拉驱动（沙盒驱动列表为空，必须先下）→ Authentication 从 `Windows credentials` 改 **`User & Password`** → 填账号口令（走剪贴板）→ **Schemas 标签页**勾 `Default schema (dbo)` → **Test Connection**（绿勾）→ OK。IDE 随后自己写 `.idea/dataSources/<新 uuid>.xml`（1.2 MB 级），工具窗节点出现 `1 of 4` / `1 of 13` 之类的 schema 计数即为内省成功的判据。
- **三个点击坐标坑（都吃过一次亏）**：
  1. `+` 菜单里 `Data Source from URL` 与 `DDL Data Source` 相邻（差约 25px）——**用键盘下移 + Enter 选，别用鼠标点**。
  2. 工具条按钮的**垂直中心比目测高一档**：把「更多」按钮的 y 估成 251 时点在按钮下沿之外，连点四次都没反应；裁剪放大后量出真实中心 y≈233。**凡点了没反应，先裁剪放大量按钮包围盒，别怀疑功能坏了**。
  3. `Data Sources and Drivers` 的标签页一行是 General / Options / SSH-SSL / **Schemas** / Advanced——点偏一格会落到 Advanced（属性表页面，长得完全不同），据此可立刻判断点错了。
- **弹窗里的粘贴框要认清**：`回滚 SQL` 弹窗上部的大编辑器是**只读**的（悬停会提示 `This view is read-only`），要粘快照的是它下面那个空输入框；点错位置时粘贴静默失败。
- **结果网格复制默认是 CSV**（工具条的 `CSV` 下拉可换 TSV，但脚本化时不如自己按「首行列名 + Tab 分列」拼一份 TSV 再走剪贴板粘贴）。本插件 `parseSnapshotTsv` 要求首行是列名。
- **驱动脚本补了两个惯用动作**：`crop <name> <x> <y> <w> <h> [scale]`（放大看小字/量按钮）与 `paste <file>`（文件内容走剪贴板粘，绕开 IME）。

**2026-09-28 第四轮实测补充（computer-use 主驾 + gutter 真点击三坑，T-Embedded 走查沉淀）**
- **CUA 合成点击对 Swing gutter line-marker 是静默无操作**（a11y 与 event 两策略都无效，合成事件被 Swing 吞）——导航/菜单/弹窗 CUA 均可用，唯独 **gutter 图标点击必须真鼠标事件**（`mpsv_walk.py click`，pyautogui 路线）。
- **gutter 一行多图标，先 `crop` 放大量中心再点**：实体行从左到右常是「IDEA Persistence 柜子图标 / 插件 marker」——误点柜子图标会弹 `Assign Data Sources` 模态框（无数据源时）；点前不量坐标必偏（垂直中心比目测高一档的坑升级版）。
- **误加的方法断点删除＝Ctrl+Shift+F8 断点对话框选行点 − 再 Done**；往 gutter 外拖离无效；方法断点显示为红菱形（不是圆点）。
- **runIde 重启恢复会话态**：上次打开的文件、窗口最大化状态自动还原，复测免重新导航；但置顶（HWND_TOPMOST）不持久，新进程要重设。
- **CUA 的 Go to File 弹窗是独立 window**：粘贴发到主窗必落空——绑弹窗 window_id 后 `typeText` 逐键可用（ASCII 无 IME 风险），剪贴板 paste 反而进不去；输入后弹窗就是独立帧，坐标按它自己的 raster 算。
- **CUA 坐标系会缓存上一帧**：弹窗关闭后立刻点主窗会被按弹窗尺寸校验拒绝（`outside 674x275`）——先 `getScreenshot` 取新帧再点。

**20261008 补充（CUA 对 243 沙盒整窗不落地 + 复制链排障的替代验证路）**
- **现象（T-ClickPreviewCopyRestore 二轮实测）**：`agent.computerUse` 绑定沙盒 IDE（pid 绑定，AX 状态显示窗口 `focused=true`、app `active=true`）后，**点击与按键都不落地**——点菜单栏/工具窗页签无反应（只偶发看到通知重绘）、`Control+Shift+A` 不弹 Search Everywhere；a11y 树仅 7 个元素（window/titlebar/关闭/还原/最小化/系统菜单），Java Swing 内容完全不可见（「a11y 浅」的极端形态）。⇒ **本机真机按键/交互验证别指望 CUA**（20260928「CUA 主驾」只在部分交互成立，gutter 之外也可能整体不落地）；改走 `mpsv_walk.py`（pyautogui 真鼠标事件）或交用户复验。CUA 仍可用于被动观察（窗口标题/AX 状态/截图）。
- ~~**手工启动沙盒 IDE 的可用命令**（不占 gradle 构建槽位）~~ **⚠️ 已作废（2026-10-13 用户定调）**：沙盒**只许**用 `./gradlew runIde -PgifRecord=true --args=<demo 绝对路径>` 起；任何手工拼参数的 `idea64.exe …`（含此前记的 `-Didea.config.path=<沙盒>/config -Didea.system.path=… -Didea.plugins.path=…`，以及 `-Djb.vmOptionsFile=…`）**一律不用**——前者绕过 gradle（插件改动不重装）且不读沙盒 `config/idea64.exe.vmoptions`（用户保留的 agent/参数被漏掉），后者启动器根本不解析该参数、会起成日常 IDE。用户 2026-10-13 明确：「通过命令运行，而不是通过自定义命令指定一些参数运行」。判身份只认日志落点（沙盒 `build/MPSV-*/…/log/idea.log` 在刷、日常 `%LOCALAPPDATA%\JetBrains\…\log\idea.log` 不动，`ls` 带 `-t`）。**许可/插件变更触发的 `Restarter` 自重启同样别顺着走**——它丢沙盒参数、拉成日常 IDE，处置＝杀掉重跑 gradle 命令。skill `ide-demo-gif` 坑表 30/32 已同步。
- **判「沙盒里装的是哪版」仍以内容扫描为准**：python zipfile 扫 jar 里本轮新增类/符号名（如 `installCopyHandler`/`isMultiSelectIntent`）——本轮该沙盒 jar mtime 可用（09:27:10，晚于提交 6 分钟），但早前记过 mtime 被确定性构建抹成 1980 的形态，别只看时间。
- **GUI 通道不通时的收口姿态**：把 headless 能钉的（分派落点、契约、剪贴板产物）钉死，最外层交互明确登记「交用户复验」，报告里写清证据边界——**不把「我无法复现」写成「已修好」**（[[pitfall-verification-answer-must-state-evidence-limit]]）。

**demo 控制台 SQL 日志（20260928 第二十次精简并入，原 reference-demo-console-sql-logging 档）**
- easy-code-demo（`F:/code/Java/Gitee/SongRenShuo/easy-code-demo`）默认**不把 MyBatis SQL 打到控制台**：`target/classes/application.yml` 走 dev 档（pom 里 dev `activeByDefault`、Spring Boot 运行配置无 profile 覆盖），`application-dev.yml` 的 `logging.level` 整段注释→root INFO 吞掉 mapper DEBUG；`logxml/logback-spring.xml` 不在 classpath 根不生效；只有 prod 档（`log-impl: StdOutImpl`）才打印。验「控制台捕获链」前必须临时加 `logging.level.cn.song.dasycodedemo.mapper=debug` 或 `-Dspring.profiles.active=prod`，否则控制台无 `==>  Preparing:`、捕捉必然零产出——**这不是缺陷**（20260918 实测配置链＋20260921 沙盒复核「已挂载 5 个、扫描 88 行、产出 0 条」读数吻合）。
- 该工程里唯一与日志无关的有效捕获通道是**增强 agent**（JDBC 层拦截）——「增强没挂上」在这个工程上等于「一条都捕不到」。两条通道同时零产出时**要分别归因**（实例：20260921 轮控制台 0 条＝无料可捕、增强 0 条＝心跳节奏缺陷误杀会话，两回事）。
- 同族教训：**demo 工程不可随意加数据源**——`DataSourceJdbcSmokeTest` 要求工程内每个数据源都能 JDBC 直连，加一个测试 JVM 没驱动的源即转红。

**20261003 第五轮实测补充（T-K2JWalk1 k2j 分支首走查沉淀）**
- **Trust 弹框可能被其他窗口完全遮挡且 pygetwindow 枚举不到**：症状=idea.log 停在启动 20~30 秒处、桌面无 IDE 窗口但 JVM 活着。判定＝jstack 抓 EDT（线程名 `AWT-EventQueue-0 @checkTrustedState`）阻塞在 `TrustedProjectsDialog.kt`；定位＝ctypes EnumWindows 枚举**空标题**可见窗（弹框是无标题小窗），`SetWindowPos(HWND_TOPMOST)` 置前后正常点击处置。pygetwindow 只枚举有标题窗，此路不通。
- **Docker Desktop 会反复抢前台**：走查中多次把置顶的 IDE 顶掉，点击落进 Docker——开走查前先 pygetwindow 把它 minimize。
- **中文 IME 连纯 ASCII 逐键也拦截**（`press('s')` 被组进拼音候选条）：剪贴板粘贴前先 Escape 清组合态；**「补全弹窗是否出现」类判定在中文 IME 下无法做**——按证据边界登记「环境受限未验」交用户英文输入法复核，勿判缺陷。
- **demo 工程级数据源跨沙盒共享，但驱动文件与凭据是 IDE 级**：全新沙盒打开 demo 工程直接继承 `.idea/dataSources` 定义（参数面板记忆也跨沙盒存活），但首跑执行链报「No driver files configured」（runners=0+红幅「未找到可用数据源」）——处置=Data Sources 对话框 Incomplete Configuration→**Switch to Latest Driver** 下载驱动，密码在 IDE 安全存储须 **Change Credentials** 现场填（demo root/root）。
- **被 Run 的应用进程 detach 卡住会挡 IDE 退出**：Alt+F4 后「Terminating … Waiting for process detach」→ Kill process →「Process is Running」确认框 → **Terminate** 三连后 IDE 才真退；否则 IDE JVM+fsnotifier 残活、应用端口仍 LISTENING。
- **「Settings 模态框鼠标点不进」旧口径被 243 沙盒 20261003 实测推翻**：Ctrl+Alt+S 后左树/右表单鼠标全可用（R20 落地页/MCP Tools 页/复选框往返均鼠标完成）。下次先试鼠标，键盘与配置预置法降备用。
- **MCP 工具活体验证在 243 沙盒结构性不可行**：接入平台 `com.intellij.mcpserver`（2025.2+=251+），243 本就不加载（`McpExpectedBridge` 降级语义）——243 走查只验设置页两层开关与工具清单对账，活体调用留 262+ 专项。
- **窗口标题 grep 判「IDE 已退出」会误报**：以 `Get-Process java/fsnotifier` 按启动时间过滤+应用端口 Test-NetConnection 双事实为准。

**20261009 补充（dev-bak 262/243 双沙盒验收轮沉淀）**
- **全量 testShards 固定 243 平台跑**：`-PgifRecord=true`（262 录制态）缺 `com.intellij.codeInsight.hints.InlayDumpUtil` → `InsertColumnInlayGateTest`/`PreviewInsertColumnInlayProviderTest` 测试**编译期** Unresolved（243 实测 6604/0/0）；gifRecord 只用于 262 沙盒/GIF 录制，禁与全量门禁混用。
- **沙盒运行期新增 pom 模块不被自动导入**：IDE 启动后往聚合 pom 加 module → `WARN Maven project virtual file is null`，模块列表不含它（项目树灰文件夹、注入器按模块检测看不到），重启沙盒仍复发 → Find Action「**Add Maven Projects**」→ 文件名框粘模块 pom 路径 → Select Folder 手工加载（实测 native-mybatis-demo 靠此入册）。
- **同一工作树双沙盒共存**：dev-bak 有 262 GifFresh（build/）与 243 默认（.intellijPlatform/）两份——判断「用户复验跑的哪个沙盒」先按各 `log/idea.log` mtime 排序，别默认是自己起的那个（20261009 用户复验日志在 243 侧找到）。
- **沙盒退出卡确认框**（应用进程存活/对话框堆积，Alt+F4+Enter 多轮无效）：PowerShell `Get-CimInstance Win32_Process -Filter "name='java.exe'" | Where CommandLine -match '<沙盒目录特征>'` 过滤后 `Stop-Process -Force`（只杀自家沙盒路径，不误伤日常 IDE），fsnotifier 同滤同杀；runIde 后台任务随即 exit 1 属预期。
- **Settings 对话框 UI 自动化（复选框勾选/Apply 点击）在本机沙盒不可稳定复现**——升格为确定已知形态（多次坐标修正+截图核对勾选态仍不触发持久化/广播）。凡「运行时设置开关→触发链」的端到端验证，沙盒自动化不可达时登记交用户真机复验，机制层用 idea.log+守卫补证（20261009 T-PremainReattach 即此形态：机制全链日志实证、UI 一击不可达）。

**20261010 补充（T-SearchToggleNativeLook 多轮 UI 验证的教训，用户两次点名「死循环」）**
- **UI 验证禁盲调裁剪坐标死循环**：pyautogui+局部 crop 找一个小元素（如搜索框内开关钮/状态文本）时，反复「截图→估坐标→crop→偏了→再试」就是死循环（本会话两犯，用户两次叫停）。正确姿势：**一次整屏截图+内容判据**（问「这个元素应该在哪个语义位置」而不是「它在第几像素」）；位置本身就是要验证的答案时，交用户真机确认而不是继续找。
- **真机 UI 验证优先交用户**：多窗口环境（用户浏览器/日常 IDE 常在前台）下 pyautogui 点击极易落到错误窗口（本会话把「SQL-HISTORY」打进 Search Everywhere 和阿里邮箱页面）；activate 假错+SetForegroundWindow 也经常抢不过。**涉及「输入文字→看反应」的验证，直接请用户操作并回报截图**，比代理自己驱动快得多。
- **平台组件复用先 javap 反汇编定 API 面**：SearchReplaceComponent.Builder 的真实方法面（addPrimarySearchActions/addSearchFieldActions 两个 vararg 方法挂不同 group=框内主位/框外）靠盲猜连错三次被编译器拦下；javap -p -c 反汇编 jar 一次看全（含 vararg 形态、目标 group 字段名）。
- **SearchTextArea 裸组件无框体**：其 PseudoSeparatorBorder 在新 UI 下只画一条淡分隔线——IDEA Ctrl+F 的圆角框来自外层 SearchReplaceComponent 包装；要原生框体必须走 SearchReplaceComponent.Builder.buildFor(project, targetComponent, session) 全套（withShowOnlySearchPanel 去 replace 行、**addExtraSearchActions 才是框内嵌入路径**——addPrimarySearchActions 在 showOnlySearchPanel 形态下被藏弃、addSearchFieldActions 只绑快捷键不渲染〔243 sources jar 逐行实证，两轮真机返工换来〕、搜索文本组件 requireNotNull 断言 JBTextArea）。
- **原样复用平台搜索框会继承 IDE 全局 Find 历史**：平台历史钮的数据源是 `FindInProjectSettings.getRecentFindStrings()`（**与所在面板无关**，会出现别处的词与空串杂质，用户观感＝「搜索历史是假的」）。处置三件：构造传真 `project`（null 时平台 `removeNotify→addTextToRecent→getInstance(null)` 必 NPE）＋`withAddSearchResultsToGlobalSearch(false)` 止住写全局＋组件树定位平台 `ShowHistoryAction` 的钮原位换成本面板自有历史（找不到则静默降级）。
- **自绘/接管的框内钮尺寸必须用 `ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE`**：平台内嵌钮以它为基线（`new MyActionButton(…)` 即传此常量），自定尺寸（曾用 32×32）会把整行搜索框撑高——用户一眼看出「搜索框变得太高」。
- **ActionButton（平台 impl）没有 `addActionListener`**：点击由 AnAction 系统驱动，不要按 `AbstractButton` 写；`AnAction.update` 里设 `isEnabled=false` 在 ActionButton 上呈现为**恒定灰**（update 时机不可控）——空态要么不置灰、要么在 `actionPerformed` 里静默 return。


**20261012 T-XmlGap 走查补充（GUI 驱动四坑 + 共存环境复刻法）**
- **共存环境等价复刻**：要验「用户真机（Ultimate + 竞品已激活）下我方是否被让位」，**别往用户日常 IDE 装开发包**（会覆盖其在用发行版、不可逆）。正解＝`./gradlew runIde -PgifRecord=true`（262 Ultimate 沙盒 `build/MPSV-GifFresh`）+ 把用户机 `%APPDATA%/JetBrains/<IDE>/plugins/` 下的竞品目录与 `options/*.xml`（激活态）拷进沙盒 `plugins/`、`config/options/`，**拷完必须重启沙盒**（插件扫描在启动期完成）。本轮以此实证「Ultimate+CHP+zMyBatis 下我方注入未被让位」。
- **窗口置前**：沙盒 IDE 被 Chrome/WPS 覆盖时，`pygetwindow.activate()`、`SetForegroundWindow`、仓内 `record/force_front.py`（AttachThreadInput）**都可能抢不到前台**（Windows 前台锁）；**可靠做法＝先把浏览器窗口逐个 `minimize()` 再点进 IDE**。
- **中文输入法**：沙盒内 IME 默认中文，`typewrite` 会被拼音截走（表现＝乱码 + 中文候选条）→ **先按一下 Shift 切英文**再输入；且 `Ctrl+A` 清空搜索框在 IME 激活时也会失灵。
- **Go to File 需两次 Enter**（首次只选中、二次打开）；**每次点击前重新截图定位**——视图会在「截图→点击」之间自行滚动（本轮多次落点漂移的根因）。
- 视觉取证分级：**波浪线等标注必须取 tooltip 原文**（本轮曾把平台 SQL 方言弱警告误判成拼写未豁免）；**颜色差异在截图分辨率下不可靠**，要么放大到 3× 以上要么回到代码级键表断言，别用像素采样硬判（抗锯齿邻色会污染）。

**20261013 补充（演示资产续录轮的三坑与两条纪律）**
- **提权沙盒下合成输入全废 → 见 [[pitfall-sandbox-elevated-uipi-input]]**（沙盒 IDE 与父 Gradle daemon 均提权、脚本非提权 ⇒ UIPI 拦截；脚本一律经 `record/_run_elev.bat` 提权跑）。**该 bat 必须纯 ASCII**——中文 `rem` 注释会让 cmd 报「不是内部或外部命令」且静默不落日志。
- **`pyautogui.typewrite` 的中文 IME 污染**：`typewrite('schema.sql')` 被转成「上车吗。sql」。`nav.force_en_us()` 原先**无效**（`ActivateKeyboardLayout` 只改调用线程的键盘布局，对前台 IDE 不起作用）；已改为给前台窗口 `PostMessage(WM_INPUTLANGCHANGEREQUEST=0x0050, 0, hkl)`。**凡「打开文件/输入文件名」一律走剪贴板粘贴**（`tkinter` 写剪贴板 + `Ctrl+V`），不碰 IME。
- **`nav.goto_col()` 连发方向键会丢键**：31 次 `Right` 实测只生效 24 次、光标落在 col 25（应为 32）——已在每步加 20ms 间隔。凡「按列数连发方向键」的定位逻辑都要带间隔。
- **锚点落在中文词上会产出假缺陷**：本轮 GIF 锚点按单宽估算 CJK 列宽，落到 `schema.sql` 注释里的「对齐插件测试」上，动作把该词当表名执行 → `[42S02][1146]` → 结果网格恒 `0 rows`，**我据此误判成插件「首次执行不出结果」缺陷，白跑了一整轮子智能体排查**。纪律＝**判「插件缺陷」前先看产物侧证据**（IDE 控制的 Output 页 / 控制台原文），别只看「网格没数据」这一层现象；用户提示「看下 Output 页里的内容」一击命中。
- **提权跑脚本会弹一个 cmd 黑窗盖在编辑器上**（`Start-Process cmd /c ... -Verb RunAs`）——它既是后续点击落空的原因，也提示：**动作脚本内要自己先把 IDE 置前**（`ensure_foreground`），不能指望调用前的状态。
- **设置页长页面的取图姿势**：设置页内容**不能滚动**（滚轮/PageDown/拖页面滚动条全无效，只有左树滚动条可用），所以要拍「落在首屏以下的分组」得**先拉大对话框**（拖标题栏上移 + 拖右下角精确角点；实测拉到 981px 高）。本轮 A41（SQL 日志 → ORM 页签的 ShardingSphere 开关）就因此**取不到**，仍未解决。
- **横幅/气泡会混进末帧**：录制期「增强捕获已挂载」通知反复弹出并进入成片末帧，是录制态污染（该气泡本身也已按用户要求收敛为每会话一次）。

**20261013 续录第二轮补充（设置页三张取图 + 光栅图素材规格 + 一批被证伪的「缺陷」）**

- **控制台通道的硬前提＝应用必须从 IDE 里 Run**：从终端 `mvnd spring-boot:run` / `java -jar` 起的应用，其 console 不属于任何 IDE Run 配置，**插件一条都捕不到**（面板恒「暂无捕获的 SQL」）。正解＝从 IDE 里起（打开主类 `MybatisPlusJoinDemoApplication.java` → `Ctrl+Shift+F10`），Services 里出现 `MybatisPlusJoinDemoApplication:8082`、控制台出现 `==> Preparing: …` ⇒ 插件随即在日志打 `SqlLogManager - resetEntrySequence: 项目启动——捕获序号归零`，即**控制台捕获链已接上**。`mybatis-plus-join-demo` 自带 SQL 输出（`log-impl: StdOutImpl` + `logging.level.cn.song.mpjdemo.mapper: debug`），无需改配置。
- **空面板文案里的「捕捉」在面板工具栏找不到**：工具栏 ⚙/▽/🔍/? 展开后是 清空/设置/过滤/搜索/帮助/下拉/「移除重复的sql」，**没有捕捉控件**（`开始捕获` 是启动类动作，用于增强通道）。别照文案找按钮，先确认应用是不是从 IDE 起的（上一条）。
- **设置页长页面取图姿势＝先拉大对话框**（1129×981，拖标题栏上移 + 拖右下角角点）再截，裁掉标题栏（约 34px）与底部按钮行（约 48px），再缩到 **1125 宽**（B 类静态图既有规格，A44/A42 本轮即此口径）。设置页内容**不能滚动**是硬约束：所以「落在首屏以下的分组」既拍不到也点不到——本轮 A41（SQL 日志 → ORM 页签的 ShardingSphere 开关）就因此取不到。
- **光栅图素材的「可读范围」规格**（A44=`settings-landing.png` / A42=`settings-gutter-groups.png`，本轮交付）：设置页截图必须**裁掉标题栏**——否则「Settings – <工程名>」会入镜；1125 宽的裁切图里控件文字清晰可读（grep HTML 看不见这些细节，出图后要**亲眼看一遍**）。
- **A41~A44 的入口查证比猜快**：这四项在 `docs/验收文档/20261008-1623-dev-bak对比master-新增功能增量验收文档.md` 的**增量表 #17~#20** 里有定义（A41=设置→SQL 日志→ORM 页签的 ShardingSphere 开关；A42=UI and Actions 的六组来源复选框；A43=mapper XML 语法高亮注入，**总开关同 A42 那页**；A44=设置顶层页底部能力矩阵）。**我先前判「这几项要新写脚本、要 demo 应用」是错的**——查表后当场录出 A42/A43/A44 三张。
- **`Ctrl+Shift+N` 打开同名文件会命中错的模块**：demo 仓有两个 `schema.sql`（`mybatis-plus-join-demo` 与 `jpa-embedded-prefix-demo`），搜文件名会把后者打开，导致整条 take 录错对象（本轮实拍了一次）。**打开文件后必须核窗口标题里的模块名**再继续。
- **本轮的「疑似缺陷」三连都是脚本侧**（纪律：判缺陷前先看产物侧证据，见 [[pitfall-blame-environment-before-proving-path]] 同族）：
  ① 「首次执行结果网格恒 `0 rows`」＝锚点 x 落到注释里的**中文词**（CJK 双宽估算错）⇒ 动作把中文词当表名 ⇒ `[42S02][1146]`，**由 IDE 控制台 Output 页原文一击命中**；修锚点后同一动作出 4 行结果。
  ② 「执行失败静默无提示」——这条**是真缺陷**（已修，见 [[project-agent-enhanced-capture-consent]] 之外的 commit `61ef337e`：`refreshResultsComponent` 首行 `pendingOnConsole ?: return` 在无宿主路径整体早退 ⇒ 错误晚检从不启动）。
  ③ A28 补全不弹＝`goto_col` 丢键 + 页签坐标漂（脚本问题）。
- **光栅/动图挂页后的核验口径**：`npm run build` 通过 + `dist/demo/<file>` 存在 + `grep -c "<file>" dist/<中英两页>.html` 各 1（本轮 A44/A42/A43/A28/A15 五张都按此核过）。

**20261015 补充（robot-server 组件树定位真机落地 + 文档站 dev 验收预览）**

- **RemoteRobot 已在 `t-sql-list-native-tail` 的 IDEA 2026.2.1 录制沙盒真机跑通**：先把 master 并入该分支（merge `739583d9`，两处文档冲突按 union 保留），再用 `record/bootstrap-robot-server.py` 下载/校验 0.11.23；`build.gradle.kts` 仅在 `-PgifRecord=true -PgifRobotServer=true` 时通过 `localPlugin(...)` 将 robot-server、SQL Visualizer、AI Assistant **三者一起**装入沙盒。**禁用旧方案 `-Didea.plugins.path=<robot目录>`**，该属性会替换完整插件目录、让主插件消失。
- **真实协议与 mock 推断有两处差异**：多组件查询用 `POST /xpath/components`（单数 `/xpath/component` 多命中即 ERROR）；截图 `GET /screenshot` 返回 JSON 的**有符号整数 bytes 数组**，还原后才是 PNG。更关键：`RemoteComponent.x/y` 是**父组件相对坐标**（jar 反编译确认构造器调 `Component.getX/getY`），不是屏幕坐标；`record/robot.py` 改按唯一 XPath 查目标，再沿 `ancestor::div` 累加父链，才给 pyautogui 屏幕点。实测「SQL 历史」页签定位 `(1463,118)`，提权点击后真的切换；多匹配与零尺寸组件拒绝盲点。Python 协议回归 4/4。
- **主选与兜底组合已实战**：robot XPath 用于 Project 工具窗、SQL 页签、清空/滚底动作；OpenCV `record/anchor.py` 用于组件树里无可访问名的捕捉按钮（模板定位 `(1169,155)`，score≈0.9999）。二者组合比写死坐标稳定。
- **新版日志分支验证母片**：`scene_o148_tail_follow_probe.py` 用 robot 点击清空/滚底、图像锚点开捕捉、IDE Run 的 8081 demo `/logFeed/n1` 灌 MyBatis 条目，验证新版配色、宽省略、无横向滚动条、同结构徽章；`/logFeed/storm` 的 JdbcTemplate 在该捕获环境未入列，改用实测会入列的 N+1。母片**没有充分证明手动滚动暂停尾随**，且沙盒标题栏仍有 `Start Free Trial`，故没有覆盖正式素材。
- **文档站 dev 预览交付后用户改回计划阶段（20261015）**：用户授权先把文档站 master 合入 dev（merge `8c4212a`），dev 提交 `e77af1e` 添加 `sql-log-list-native-preview.gif/png` 并挂中英 SQL Log 页；预览服务一度保持 `http://127.0.0.1:5174` 供用户看，用户确认效果方向可接受后明确要求：**停服务、删除刚才的验收文档、现在不要录制，先生成新的录制开发计划**。当前 dev 工作树未提交态＝删除 `docs/20261015-文档站dev演示图更新-验收文档.md` + 新增 `docs/开发计划/20261015-0823-T-SqlLogNativeVisualDemoRefresh-SQL日志与历史新版界面演示图重录-开发计划.md`；预览服务已停。`sql-log-list-native-preview.gif/png` 保留在 dev 页面，但本身也列入下轮重录。
- **新计划录制范围**：O-146/O-148/O-149 会让旧图中「右侧文字排序按钮 + 横向滚动条 + 旧历史列表/页签」过时；正式更新 16 组（sql-log/enhanced/slow/n1/tail-follow/jump/stack/suppress/focus/list-display/click-preview/history/export/compare/diagnostics/badge）并**额外重录 dev 预览**，合计 17 组。`recent-executions`、`log-to-sql-clipboard`、`settings-log-list.png` 不直接展示这批变更，不因本任务单独重拍。
- **授权硬前置**：下次起沙盒后由用户亲自登录其 JetBrains 合法订阅账号；确认标题栏无 `Start Free Trial`、无许可弹框、Ultimate Database 可用后再正式覆盖素材。用户账号未就绪时只能做验证母片，禁止进入文档站正式素材。全部只更新文档站 dev，不部署、不回流 master；全录完后另建**新**验收文档，不恢复被删旧验收文档。

**20261013 续录第三轮补充（⚠️ 推翻上一条的口径：捕捉按钮存在、且清空/慢查询真的录得出来）**

- **「面板工具栏没有捕捉控件」是我找错了地方——它挂工具窗标题栏、平台新 UI 下「悬停才渲染」**：`SqlLogPanel.kt` 的 `captureToggleAction` 注释自述「动作挂**工具窗标题栏**」，实测要**把鼠标悬停在工具窗工具栏那一行**才现形，形态是**绿色三角 ▶**（tooltip 写「捕捉」），点一下变**红色方块 ■**＝捕获中。**没开捕获时面板只有空态文案、诊断行也不显示**——所以「控制台有 SQL、列表却空」是**正常态**，不是插件缺陷（我据此误判过一轮）。开启后空态换成实时诊断行，形如 `捕捉中 | 增强捕获：已挂载 pid=… | 已收事件 19 条` / `控制台：已挂载 1 个，已扫描 155 行，产出 0 条`——**这三行是判「哪条通道接上了」的最佳读数**。同族平台坑见 [[pitfall-verification-blindspots-and-wrapup]] 与 AGENTS.md 的 `ToolWindow.setTitleActions` 条目。
- **take 内绝不点工具窗工具栏的任何按钮**：「捕捉 / 清空 / 设置」在悬停态下**相邻且坐标会漂**——我点「清空」**三次全误中「设置」**，弹出的设置对话框毁掉整条 take（末帧全是 Settings 页）。清空/排序这类动作一律移到 prep，或干脆不做。
- **慢查询/N+1 语料已进 demo**（用户授权「缺什么就补」）：`mybatis-plus-join-demo` 新增 `PerfDemoController`＝`/mpj/perf/slow`（`UserMapper.simulateSlowQuery()`＝`SELECT SLEEP(1.2)`，稳定 1.2s、超默认阈值 1000ms）与 `/mpj/perf/n1`（循环 `selectById` 5 次造 N+1）。**应用必须从 IDE 里跑**（见上一条）；且它是提权进程的子进程，**非提权 `taskkill` 杀不掉**（要提权脚本杀）。
- **「应用已在运行」确认框会反复挡路**：提权脚本点 Run 时若 8082 还占着，弹 `Process … is Running` → 点 **Stop and Rerun**（`(973,617)`）才真正重启；先 `netstat -ano | grep :8082` 核端口、再 `curl` 核新端点易暴露「你以为重启了其实没重」。
- **两条构图纪律（S1/S3 出片换来的）**：①**让列表只留本次要展示的条目**——不这么做，慢查询条目会被累积条目顶出视野（我的 S1 必须把慢查询放**最后**灌入，靠列表自动贴底让它可见）；②**「慢 N」计数徽章是累积值**，片子里已是「慢 4」而非「慢 1」，画面对得上就行、别为了凑 1 去清空（清空又要点按钮，见上一条）。
- **同页顺带出货**：S3 的「同结构 N 条」徽章在同一份列表里天然可见（N+1 一轮就是 5 条同模板），右键条目菜单里有**「只看同结构」**——所以 S1/S3 可以在同一捕获会话里连录，不必重搭场景。

**20261018 验收轮补充（导出正解 / 条纹按钮 / 预写源首连 / gutter 右键合成输入限制）**

- **日志导出正解＝左键选中条目后右键条目正文**：右键空白头部只会出「恢复实时捕获」横幅；选中后右键弹完整菜单（复制 SQL/删除/屏蔽此 SQL/发送到 SQL→Java/日志转 SQL/跳转到 Java/聚焦调用方方法/只看同结构/导出可见 SQL）。导出走「格式四选（CSV/TSV/TXT/SQL，默认 SQL）→保存对话框」，默认目录=dev 工作树 build/，默认名 `sql-log.<ext>`（SQL 格式为 `sql-export-<yyyyMMdd-HHmmss>.sql`）。四格式内容形态：CSV=表头 time/source/duration_ms/sql；TSV=制表符；TXT=`-- === SQL #N ===` 块+注释；SQL=`Exported N SQL statements` 头+分号语句。
- **右侧条纹最后一个按钮＝SQL Visualizer 工具窗**（用户指认）；Database 资源管理器用 Find Action（Ctrl+Shift+A）搜「Database」激活最快。资源管理器列表含**全部**源（含从未连接的预写源），而控制台数据源下拉只列**曾连接过**的源——「下拉里没有」≠「源不存在」。
- **预写 PG 源首连姿势（243 Data Sources 对话框）**：driver 默认版本 42.7.13 而本地缓存 42.7.3 ⇒「Download missing driver files」且下载静默失败（沙盒无代理）。正解=Driver 链接→Go to Driver→Driver Files「+」→Custom JARs→路径框（可编辑 combo）粘 jar 全路径→Enter→OK；警告即消。减号删行前必须先点选行（±工具栏与行间距 ~50px，直接点减号删的是错误对象）。
- **合成输入下 gutter 图标右键不触发**：`getRightButtonClickAction` 接线（预览 SQL/最近执行记录菜单）对提权 pyautogui 的右键零响应（13 种落点/时序全试，左键同位置正常开预览、日志零痕迹）——左通右不通指向 UIPI 对 WM_RBUTTONDOWN 差异或平台接线对合成事件的选择性，真机人工右键待验。

- **验收工具层的正典之家＝dev 分支 `dev-support/acceptance/`**（20261018 用户授权「通用可复用脚本正常留存脚本目录正常加入版本控制」后落位，提交 `5fe2c294`）：工具层（gifkit/locate/anchor/robot/verify/bc_common/scene_template/_run_elev.bat）+ `probes/`（批 C 十一组探针）+ `BC_RUNBOOK.md` + `corpus-feed.sh` + README（UIPI 提权纪律）。主仓 `record/` 仍是**未跟踪自由工作区**（一次性 step 探针就地用，不入库）；`t-acceptance-toolkit` 分支是过渡形态（record 当前态快照），与 dev-support/acceptance 并存不冲突，`ac.py` 交付后两处同步补。

**20261029 补充（master 262 沙盒的隔离启动装备 + 「判别力前提」）**

- **隔离沙盒不必改 `build.gradle.kts`**：用 `-I <你的 init.gradle>` 注入，形态照 `.local/explain-pwd-ui.init.gradle`（该目录除 README 外全被 gitignore）——
  ```
  allprojects { afterEvaluate { p -> if (p == p.rootProject && p.extensions.findByName('intellijPlatform') != null) {
      p.extensions.getByName('intellijPlatform').sandboxContainer.set(p.layout.buildDirectory.dir('MPSV-<任务>-UI'))
      p.tasks.named('runIde').configure { it.autoReload.set(false) } } } }
  ```
  背景事实：`build.gradle.kts` 里 `sandboxContainer` **只在 `gifRecord` 分支**才设（`build/MPSV-GifFresh`），普通态走默认沙盒 ⇒ 并行会话必须自带隔离；文件里的注释也明写「临时加、用后还原、别让任务专属沙盒名入库」。
- **许可两条腿**：`-Pmpvs.licenseAgent=<jar>`（`buildSrc/mpv-runide.gradle.kts` 里读，只在文件存在时追加 `-javaagent:`）；本机 jar=`C:/Users/USER/.7t/patch/qwdn-afb.jar`，许可实体=`%APPDATA%/JetBrains/IntelliJIdea2026.2/idea.key`（缺 key 会弹 Start Free Trial，见 [[pitfall-sandbox-license-needs-ideakey]]）。
- **⚠️ 判别力前提（不满足就白验）**：demo 仓最宽实体 `User` 只有 12 个真实列 ⇒ MyBatis-Plus 生成的列清单约 93 字符，`FROM` 落在旧 **160 字摘要**之内 ⇒ **用 demo 现成接口验「关键字换行三行」，旧实现也能过＝假绿**。必须临时加一条 20 列别名的 `@Select`（形态对齐用户现场 `SELECT id AS userId, … FROM user WHERE …`）＋一个触发端点，验完在 demo 仓 `git checkout -- .` 并 `git status` 确认干净。
- **20261029 前置实测（可直接复用）**：demo 8081 在跑、MySQL 3306 在跑、`record/robot-plugins/robot-server-plugin/lib` 存在（`-PgifRobotServer=true` 可用）、构建 JDK `C:\Users\USER\.jdks\ms-21.0.11`、demo 仓 `../mybatis-plus-sql-visualizer-demo`（业务 app 在 `mybatis-plus-demo`）。
- **用户在用电脑时不许起沙盒**：见 [[feedback-ui-acceptance-needs-idle-machine]]（20261029 被叫停的处置与「被中止时该做什么」）。
- 全量门禁里出现的 `DialectDocTableGuardTest` 红与本类验收无关，别混进来归因：见 [[pitfall-dialect-doc-table-guard-cross-repo]]。

**20261112 补充（沙盒怎么停才对，用户主动问的）**

- **正解＝关沙盒 IDE 窗口（等同 `File → Exit` / `Alt+F4`，必要时 Enter 过确认框）**：走正常退出序列，刷缓存与索引，
  runIde 任务随后自己结束。这也是「换版本重启」前的标准动作。
- **Gradle 工具窗里停 `runIde` 任务 ≠ 优雅关闭**：`RunIdeTask` 是 `JavaExec`，停任务时 Gradle 调
  `Process.destroy()`，Windows 上没有优雅终止信号 ⇒ 实际仍是 `TerminateProcess`，和不提权的
  `Stop-Process -Force` 在「不给 IDE 收尾」这一点上等价，只是发起方不同。别拿它当「干净地停」。
- **硬杀的代价是坏索引**：`ProjectIndexableFilesFilterHealthCheck … NOT indexable … Errors count: N`（实测 1502，
  示例行含项目根与 `pom.xml`）＋ `Ctrl+Shift+N` 对任何文件名都查不到（项目树/类索引看着正常，最容易误判成
  「工程没加载」）。修法＝停掉沙盒后删 `<sandbox>/…/system/index` 与 `system/caches` 再起，重扫约 2 分钟。
- **`config/options/trusted-paths.xml` 未落盘是偶发现象，不是判据**：同一轮两次硬杀里一次丢了（下次启动又弹
  Trust and Open Project）、一次正常落盘（mtime 早于杀进程）。判「是不是干净退出」别只看它。
- 只能用硬杀时（IDE 卡死），杀完先删那两个目录再启动，省一轮白排查；文档侧同记 LESSONS L45。
