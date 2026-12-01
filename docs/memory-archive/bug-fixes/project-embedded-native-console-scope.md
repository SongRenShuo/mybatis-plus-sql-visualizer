---
name: project-embedded-native-console-scope
description: 预览面板内嵌原生控制台到底承载什么——结果网格/输出页/原生工具栏/Tx/Playground/原生编辑器全挂在它上面，结构化执行计划走独立通道；放弃内嵌＝把"预览+执行+看结果"拆成两个窗口；原生数据源下拉已接管并端到端验证通过（只换源不执行）；20261103 执行后面板空白的真根因＝预览编辑器装配把 consoleHost 挤出 editorHolder（「补错挂载点」判断已推翻，已真机验证通过）；第二轮三处已修（数据源名**已真机确认恢复**）；第三轮＝清场后结果栏仍占下半屏（divider 被 160px minimumSize 钳住）+ clearConsoleHistory 写断言，已修换 jar 待复验；含日常 IDE 换 jar 固定动作
metadata:
  node_type: memory
  type: project
  originSessionId: sess_7df4acee-c963-4e0d-9a96-cbe306b5ad33
---

# 预览面板内嵌原生控制台的承载面（2026-11-02 用户追问后核实）

用户问「那就丢掉了『预览面板里直接看到原生控制台 + 结果表』，详细说下丢的是什么，是执行计划的表吗」——**不是执行计划，是执行 SQL 的结果表**。

## 内嵌的是什么

插件用 `JdbcConsoleProvider.attachConsole(project, session, vf)` 从 runner 建出的 session 上挂一个 `JdbcConsole`，绑到临时文件 `.idea/sql-visualizer/exec/mpsql-exec.sql`，再把这个组件拼进预览面板的 splitPane：顶部块＝`buildHeaderComponent(editor, console)` 生成的 `Console.Jdbc.Left/Right` 原生工具栏 + 编辑器；底部＝`RunnerLayoutUi` 结果区。

## 挂在它上面（放弃内嵌就会丢）

| 会丢 | 说明 |
|---|---|
| 查询结果网格 | 每个结果集一个页签（如 `mpj_demo.user`），列筛选/排序/行数/CSV 导出/翻页 |
| 输出页签 | 控制台文本输出；插件提取执行错误（`extractConsoleError`）也读这里 |
| 原生工具栏 | ▶ 执行、历史、参数、设置 \| Tx Auto、会话、数据源下拉 |
| 事务控制 | Tx Auto/Manual、commit/rollback |
| Playground | DBN 临时查询区 |
| 原生 SQL 编辑器 | 预览右侧承载的就是控制台编辑器（原生高亮/补全/参数面板） |

刻意保下来的证据：`prepareDefaultConsole` 注释写明「试过回退『预览即 DBN 控制台』，但用户明确要求**预览阶段也显示 DBN 工具栏**，故恢复 prepareConsole 调用」。

## 不挂在它上面（不会丢）

- **结构化执行计划**：`执行计划` 按钮优先走 `ExplainPanelChannel.executeStructured` → `McpDbExecutor.executeQuery`（JDBC 直连、池线程），渲染在插件自己的计划面板里。只有结构化通道失败时 fail-closed 回退「直送控制台」，那一条才依赖内嵌控制台。
- 预览渲染、参数面板、差异对比、复制 SQL、回滚 SQL、AI 上下文、DML 影响面预演（只读旁路查询）。

## 原生数据源下拉：反编译实证与接管（20261102）

**它到底做什么**（262 `DatabaseTools/lib/modules/intellij.database.impl.jar` 常量池实证）：

- `Console.Jdbc.Right` 组 = `Console.Jdbc.ChooseSchema` + `Console.Jdbc.ChooseDataSource`；后者 = `com.intellij.database.run.actions.ChooseDataSourceAction`（`ActionGroup`）。
- `getRunners(session)`：**已有会话**时走 `DatabaseRunners.getSwitchDataSourceRunners(psiFile, text, session, consumer)`，无会话才走 `getAttachDataSourceRunners`（所以它在下拉里能列出全源）。
- 点选 → `RunQueryInConsoleIntentionAction$Manager.chooseAndRunRunners(...)` → `runner.run()`；`FileActionContext` 再做 `DataSourcePerFileMappings.setMappingAsync(vf, ds)` + `JdbcConsoleProvider.reattachConsole(project, session, vf)`。
- 即：**换源 + 立即执行 + 重挂一个新控制台**。新控制台不在预览面板里，面板嵌的还是旧对象、`prepared/shared` 缓存也指着旧的 → 用户看到「点了没反应」；而且它绕过 DML 确认 / `${}` 确认 / 方言闸 / 留痕。

**接管实现**（用户定案「只换源不执行」，提交 `eb66f362`）：

- `ActionManager.replaceAction("Console.Jdbc.ChooseDataSource", ChooseDataSourceTakeoverGroup)`——平台自建 header 正是按 id 从 ActionManager 取这两个组（`JdbcConsole.buildHeaderComponent`），替换在控制台创建前生效即可被工具栏取到。
- 接管组只在事件文件是本插件 exec 文件（`takeoverAppliesTo` 复用 `DataSourceSelector.isExecVfPath`）时把子项换成「每个数据源一项」，点选走 `switchDataSourceTo(name)` → `prepareConsole(preferredRunnerName=name, forceChoose=true)`（清 pin + 全源枚举 + 只重建控制台，不提交）；其它文件逐字委托原生组。
- `PreviewDataSourceActionHost`（应用级 `@Service`）持有接管并在 dispose 时换回原动作（照 `EditorCommentShortcuts` 的「在位的仍是本接管件才换回」判定），登记进 `BarrierRegistry`。
- 接管子项只有 `Project`，靠新增的 `SqlPreviewService.activePreviewPanel(project)` 回到当前预览面板。
- 取舍：接管后原生整组被替换，原生的「分离数据源」「所有 >」子菜单不再出现；枚举不到数据源时**回落原生组**（宁可退回旧行为也不给空弹窗）。

### 接管验证状态（20261102 收尾：端到端已通过）

**沙盒（`MPSV-Takeover-262`，IU 262.9437.185）只验到前置**：`installed:` / `update: text='MySQL'` /
`getChildren: project=true, file=.../exec/mpsql-exec.sql` 三条都在，但控制台挂不起来
（`runners=0` + 平台 `No data sources loaded` + exec 文件 `GenericSQL->MySQL` 替换发生在枚举之后
且 dumb 任务 cancelled），没有工具栏，下拉无从点验 → 改由用户在日常 IDE 自验。

**日常 IDE 端到端已通过（2026-11-02 20:27）**：`getChildren: sources=13` →
`actionPerformed -> own popup (sources=13)` → `popup picked: mpj_demo@localhost`，用户确认
「数据源切换成功了」。列表平铺、名字完整（`_` 不再被当助记符）、位置锚在按钮下方。

**仍开着的一项**：

**✅ 已解决（2026-11-03）**：正解是覆写 `AnAction.displayTextInToolbar()` 返回 true——
平台在 `createTemplatePresentation()` 里据此写 `SHOW_TEXT_IN_TOOLBAR`，`ActionToolbarImpl` 再据此
选 `ActionButtonWithText`（原生 `ChooseDataSourceAction` 该方法返回 true，javap 实证）。
`isPopup=false` 与 `performGroup` 都不是这条链的开关，详见 [[pitfall-intellij-actiongroup-takeover]] 坑 5。

### 结果区被平台接走：根因与两条修法（2026-11-03）

现象：点「执行 SQL」后预览面板毫无变化（结果只在 IDEA 的 Database 工具窗里）。

根因链（日志 + 代理逐段实证）：

- DBN 新建结果页签时把**同一个**结果组件重新挂回 `ServiceViewComponentWrapper`（工具窗侧宿主）；
  AWT 重挂父时从旧容器摘除，`JSplitPane.remove(Component)` 会把 `rightComponent` 置 null →
  日志签名 `[A49] result host at submit: parent=...ServiceViewComponentWrapper, mySplitBottom=null`。
- 既有兜底只有 `refreshResultsComponent` 的 600ms×8 拍轮询，且**首次检测到控制台错误就 stop**，
  失败语句场景下最后一拍之后被抽走的部分无人修复。
- 真正的"毫无变化"来自 `embedConsole` 的早退：它只比较 `consoleComponent === embeddedConsole`，
  实例没变（父容器变了）就直接 return → 面板永远不再挂回。日志签名
  `[A49] submit diag: ... viewShowing=false`。

两条修法（均已提交）：

- `ef6163d5`：`embedConsole` 早退条件加 `consoleComponent.parent === consoleHost`——仍在我们的
  host 里才早退，否则走重挂路径（`detachConsole` → 清 host → 重新 add）。
- `3914ab52`：给持久 split 装**底部回收守卫**（ContainerListener，底部被摘即下一拍重挂），
  带 300ms 节流 / 60 次上限 / `isShowing` 判据；`force=true` 供 headless 直测。
  日志锚点 `[M36] result reclaim guard: bottom re-mounted (n=...)`。
  ⚠️ 该守卫在 2026-11-03 08:24 那次**没触发**（DBN 可能用 `setBottomComponent(null)` 直接置空，
  不产生容器移除事件）——若复现仍空白，判据要换成盯结果组件自身的 parent 变化。
- `2807f0cf`（第二层，2026-11-03）：**复用已备控制台**这条路径上，`embedConsole` 的早退条件
  `stillMounted` 为 true（整块还在 host 里），但 **split 的下半区**早已被掏空 → 早退后永不恢复。
  修法＝早退前再查 `consoleComponent is JSplitPane && bottomComponent == null`，用
  `preparedResultComponent` 补挂（先从 `ServiceViewComponentWrapper` 摘出），日志
  `result bottom re-mounted on embed (was stolen)`。

**关键区分（08:47 那次日志的教训）**：整块被抢 → 走 `stillMounted` 那条；下半区被掏 → 走
`bottomComponent == null` 那条。两者日志签名不同：前者 `viewShowing=false` 且无 `attachConsole`，
后者 `viewShowing=true` 但 `mySplitBottom=null`。看到「面板空白」先分这两类，别重复修同一层。

**真库集成读数（`./gradlew testDatabase`，2026-11-03）**：9 例，新增的「结果组件归属」断言
（持久 split 下半区非空且 `=== preparedResultComponent`，提交 `d2346ff5`）**通过**——说明
「全新准备」这条路径本身健康，缺陷只在「复用已备控制台」。同轮 1 例既有 UI016 生命周期用例失败
（`BridgeDataBus` 在已 dispose 的 `JdbcConsole` 上注册），与本改动无调用关系。

### 无 GUI 复现与验证（2026-11-03 用户要求「别再用 GUI 测」）

三条路，按成本排序：

1. **纯 Swing 无头用例（首选）**：仓库已有测试缝 `embedConsoleForTest(component)` /
   `consoleHostForTest()` / `embeddedConsoleForTest()`（`SqlPreviewPanel.kt:1021-1024`）。
   `ConsoleStealRemountTest`（`src/test/kotlin/…/ui/`）干三件事：嵌入 → 外部容器 `add()` 把
   **同一实例**抢走 → 再次嵌入必须挂回 `consoleHost`；外加一条「未被打扰时同实例嵌入不重挂」。
   命令 `./gradlew test --tests "…ui.ConsoleStealRemountTest"`，秒级、不连库、不开 IDE。
   反向验证：把 `stillMounted` 判据摘掉，第一条**恰 1 红**，恢复复绿（提交 `9284ff29`）。
2. **平台集成测试 + 真库**：`DbConsoleIntegrationTest` 那套（`./gradlew testDatabase`），跑真
   `JdbcConsole`（prepare → attach → execute → 结果组件换入），覆盖结果组件归属/swap。
3. **IDE 内一键触发**：加隐藏动作或 `-Dmpsv.acceptance=…` 开关，启动后自动跑全流程写报告；
   只用来验「平台抢走控制台的真实时机」（需要真 IDE 的组件树）。

纪律：纯 UI 结构类缺陷（挂载 / 回收 / 早退）**先写第 1 类用例复现**，GUI 只做最终确认；
每条修复都配反向验证（摘掉修复必须变红）。

### 为什么既有用例没复现真机缺陷（2026-11-03 用户追问）

三条用例各自覆盖的**都不是**真实触发路径，所以全绿也说明不了问题：

| 用例 | 覆盖的层 | 漏在哪 |
|---|---|---|
| `ConsoleStealRemountTest` | 「整块控制台被抢走」 | 真机是**下半区（结果组件）被抢**、split 本体还在 |
| `DbConsoleIntegrationTest` 归属断言 | 「全新准备 + 执行」 | 真机走的是**复用已备控制台**（无 attachConsole、无新 split） |
| 真机 | 复用路径 + 平台 ServiceView 重挂 | headless 没有 Database 工具窗的 `ServiceViewComponentWrapper`，平台**不会**做那次重挂 |

**根因**：用例是按「修复者脑中的缺陷模型」写的，不是按现场日志序列写的；且 headless 环境天然缺
少触发该行为的宿主容器。补上的用例：`ConsoleStealRemountTest.test下半区被抢走后同实例嵌入必须补挂`
（提交 `6863399a`）——split 留在面板、把结果组件 `add` 到另一个容器（`JSplitPane` 会把
`rightComponent` 置 null），再同实例 `embedConsole`，断言下半区被补挂。
该用例现已**实跑**（用户以管理员清掉孤儿 `jcef_helper` 后 243 缓存解锁）：
`ConsoleStealRemountTest` **3/3 绿**；反向验证＝把 `ensureResultBottomMounted` 调用摘掉 →
**恰「下半区被抢走」那一条红**，恢复复绿。构建解锁与绕过法见
[[pitfall-gradle-cache-transform-locked-build]]。

三条已落地的修法（提交 `8db3a584` / `f55126e5` / `96d854fd`）：

1. **文件解析三级回落**：`VIRTUAL_FILE → PSI_FILE.virtualFile → EDITOR 文档对应文件`（`ChooseDataSourceAction` 自己就同时读这三个键，工具栏事件未必带 VIRTUAL_FILE）。
2. **文案兜底**：`update` 委托原生后仍为空则回填 `templateText`（原生文案键是 `choose.data.source.action.placeholder/.empty.placeholder/.switch.text`）。
3. **数据源枚举改用原生同源** `DbImplUtil.getAllDataSourcesForExec(psiFile)`（`ChooseDataSourceAction$FileActionContext` 字节码里就是这么调的），失败才回落 `DataSourceSettings.getAllDataSources`。
   ⚠️ 早期结论「`DataSourceStorage.getDataSources()` 在 262 不存在 → 该函数恒返回空」**未获证实**：沙盒日志同时出现 `runners empty (execute=true, registered=12)`，说明它确实枚举到 12 个源。这条不要当定论引用。

三条一次性锚点保留：`installed:` / `getChildren:`（含 `sources=N`）/ `update:`，外加点选后的 `[M36][SwitchDs] native toolbar pick:`。

**判读口径**：弹窗仍是「分离数据源/所有」→ `sources=0` 走了委托；弹窗是平铺清单但点了没反应 → 看有没有 `native toolbar pick`（有=进了插件链，无=点击没落到子项）。

**教训**：替换平台 `ActionGroup` 时 `getChildren` 与 `update` 两条要**独立验证**——只验「弹窗出来了吗」会同时漏掉「子项是不是我的」和「呈现有没有退化」。

### 2026-11-03 09:42 空白的真根因（「补错了挂载点」已被推翻）

**先确认代码已加载**：IDE 09:41 启动、jar mtime 09:39 → `e0a8a99b` 在役。

当时的判断是「两处补挂分支零日志 ⇒ `consoleComponent` 不是 JSplitPane ⇒ 补错了挂载点」——**前提是错的**：
日志 `embed component=…buildConsoleSplitPane$1[…VERTICAL_SPLIT]` 明示它就是 SplitPane。零日志的真因是
`swapResultIntoPersistentConsole` 在 `embedConsole` 之前**已经把下半区补回去了**（日志
`persistent console bottom swapped … prevParent=ServiceViewComponentWrapper`），
于是 `ensureResultBottomMounted` 的 `bottomComponent == null` 条件不成立、静默返回——不是没跑对，是无事可做。

真正的空白来自**整块控制台被挤出显示链**：`editorHolder` 是「预览编辑器 / 原生控制台」共用且唯一的显示槽；
冷启预热超预算时 `assemblePreviewEditor`（降级装配 + 迟到换装）两拍都晚于 `embedConsole`，
各自 `removeAll()` 后挂自己的编辑器 → `consoleHost` 整块被顶掉；而 `consoleAttachedToMe()` 只查
`consoleHost.isAncestorOf(console)`、`embedConsole` 同实例早退只查 `console.parent === consoleHost`，
两个判据继续为真，永不回挂；`sp.isShowing=false` 还让 `installResultReclaimGuard` 永远静默返回。

修复与读数见 [[pitfall-editorholder-single-slot-console-eviction]]（新用例 4 红→4 绿、回归 137 绿）。

**真机复验通过（2026-11-03 10:08）**：日志出现 `editor assembly kept native console mounted`，
控制台与原生工具栏恢复显示。同一轮复验暴露出第二层缺陷（见下节）。

**交接文件**：`docs/开发计划/20261103-0944-T-PreviewConsoleOwnership-执行后预览面板下半区空白-交接计划.md`
（提交 `32b1344d`；§零 已回填二次复核结论，§二/§四 的旧判断保留为过程记录）。

**流程教训（可复用）**：连续多轮「修了但真机无变化」时先核对三件事——①jar 是否真被加载
（IDE 启动时间 vs jar mtime）；②新加的分支**有没有打日志**；③**该分支零日志，是不是因为前置步骤
已经把它要做的事做完了**（本轮就栽在第三点：补挂被更早的 swap 抢了活，于是「零日志」被误读成
「条件不成立」，一路去查错误的挂载点）。

### 第二轮真机反馈（2026-11-03 10:08，控制台显示恢复后暴露的三处）

用户原话：「还没执行 sql 就已经出现了结果栏 并且没有进行隔离，我在 A sql 点击预览后点击 B sql 结果栏还是一样的，
还有目前工具栏最右边还是数据源图标没有名称」。

| 现象 | 根因 | 修法 |
|---|---|---|
| 未执行先出现结果栏 | DBN 对同一个 exec 文件复用**同一个** `ContentManagerImpl$MyNonOpaquePanel`（两次预览 `resultComponent` 同 id=839493854、首取即带 `889x248` 已布局尺寸），新建 `JdbcConsole` 时旧 `Result 1` 页签原样留着 → `resultAreaHasContent` 为 true → PREVIEW 折叠判据失效 | `prepareAfterEditorResolved` 预览路径补 `clearResultContents` + `clearConsoleHistory`（`executeNow` 时不清，否则回显断链）；复用路径本来就有，**新建控制台路径一直缺** |
| 换预览结果不隔离 | 同上（旧结果页签没清） | 同上 |
| 数据源只剩图标、名字只在 tooltip | 接管组没覆写 `displayTextInToolbar()` | 覆写返回 true（见上文「已解决」） |

读数：新增 `PreviewResultIsolationTest` 3 例（清场只摘结果页签保留 Output / 预览链清场接线 /
接管组声明文案开关）；定向回归 **667 例 0 失败 0 错误**（execute 包全量 + 面板/控制台/守卫）。
细节见 [[pitfall-dbn-reuses-content-panel-across-consoles]]。

**状态（2026-11-03 10:30 已换 jar 复验）**：数据源「图标 + 名称」**用户确认恢复正常**（原话「好消息 目前工具栏最右边的数据源正常了 这是一个重大突破」）；清场与结果栏折叠仍在复验中。

### 第三轮：结果栏折叠不到底 + 历史清场写失败（2026-11-03 10:3x）

用户原话：「目前默认情况下 结果栏不应该显示出来 这样会占用 sql 预览的空间，只有执行 sql 了才显示」。

| 现象 | 根因 | 修法 |
|---|---|---|
| 清场后结果栏仍占下半屏（divider≈0.67、底部 ~165px） | 结果区 160px `minimumSize` 兜底钳住了 `setDividerLocation(1.0)` | 新增 `applyConsoleBottomCollapse(sp, collapse)`：折叠时清 minimumSize + divider=1.0 + 打 `BOTTOM_COLLAPSED_MARK`，展开恢复 160px；`realignDividerOnce` 非 force 时对折叠态让路。详见 [[pitfall-jsplitpane-divider-clamped-by-minimum]] |
| 每次预览 WARN `clear console history FAILED: DocumentImpl.setText` | 262 文档写断言：裸反射 setText 不在写命令里 | `clearConsoleHistory(project, …)` + `WriteCommandAction`，失败日志打 `cause.message` |

读数：定向回归 **668 例 0 失败 0 错误**（execute 包全量 + 面板/控制台/约定守卫）；jar 10:39 构建并覆盖。

### 日常 IDE 换 jar 的固定动作（Windows）

运行中的 jar 被 JVM 锁住，**必须先关 IDE**：

1. `Get-Process idea64` 确认已退出；
2. 备份旧包到 `build/plugin-backup/<名>.jar.<轮次标签>`（每轮一份，便于逐轮回退）；
3. 覆盖 `%APPDATA%\JetBrains\IntelliJIdea<ver>\plugins\mybatis-plus-sql-visualizer\lib\mybatis-plus-sql-visualizer-<ver>.jar`；
4. 校验：Python 算源/目标 sha256 相等（`sha256sum` 对含反斜杠的路径会加前导 `\`，别当成不一致）＋
   用 `zipfile` 读 class 里的新字符串（如 `applyConsoleBottomCollapse`）确认在包内；
5. 用户重启后按日志锚点判读，不靠截图猜。

## 诊断陷阱：数据源**显示名 ≠ 方言**

demo 工程里 uuid `8d6c2a1b` 的数据源**名叫「MySQL」，实际是 PostgreSQL**（`jdbc:postgresql://114.66.55.245:20033/dbx_test`）。看到 `[42P01] relation "x" does not exist` 或面板写「已绑定: MySQL」时，不要按名字判方言/判跑错库——一律看 `dataSources.xml` 的 `jdbc-url` 或平台 dialect。本轮据此差点误判成「插件跑错库」。

## 关联

[[project-dialect-gate-ux]]（换源入口与两段蓝字的形态定案）、[[project-explain-console-first]]（执行计划默认回内嵌控制台的由来）、[[pitfall-runners-zero-means-unbound-not-unconnected]]（attach 控制台优先的执行链优先级）。
