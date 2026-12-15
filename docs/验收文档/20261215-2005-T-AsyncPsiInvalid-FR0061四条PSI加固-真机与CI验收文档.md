# T-AsyncPsiInvalid（FR-0061）四条 PSI 异步边界加固 · 真机 + CI 验收文档

- **验收时间**：2026-12-15 19:29–20:05（Asia/Shanghai）
- **验收基线**：master `b365b82b3`（`--no-ff` 合入 `integration/asyncpsi`，含 T1–T4 四条车道）
- **来源**：需求池 FR-0061（Bug/匿名，2026-12-15 09:07 source=ide 自动上报，`PluginException` ← `PsiInvalidElementAccessException`，指纹 `d51581884610feb6`）；立项与核实见 [开发计划](../开发计划/20261215-1728-T-AsyncPsiInvalid-需求池FR0061崩溃上报核实与PSI异步边界加固-开发计划.md)
- **验收人**：Alma（沙盒真机 GUI 逐帧 + 读日志 + 读截图）

## 一、结论先行

| 项 | 结论 | 证据级别 |
|---|---|---|
| T2 `previewAsync.onResult` PSI 门（正常路径） | **PASS** — Wrapper→SQL 预览完整正确，门未误伤 | 真机 GUI 实测 |
| T3 gutter iBatis callsite（单候选直预览） | **PASS** — gutter 图标正常、点击出 SQL 正确 | 真机 GUI 实测 |
| T3 多候选 `SqlSelectionDialog` 弹框分支 | **单测收口** — demo 无现成多候选语料，真机未触发该分支；子智能体注入 dialog 缝的 3 例覆盖 | 定向测试（非真机） |
| T4 实体选择弹窗链（弹窗→候选→点选→生成） | **PASS** — 两候选正常列出、名字解析正确、点选后生成 Java 代码正确 | 真机 GUI 实测 |
| T1 上报描述帧摘要 | **单测收口** — 纯字符串组装、不影响 IDE 运行时行为；指纹 `d51581884610feb6` 未被改变由单测钉住 | 定向测试（非真机） |
| 合流态定向回归 | **87 例 0 失败 0 错误**（28+24+20+15） | 本机 JVM 测试 |
| CI（集成分支 gate） | **全绿** run `49524121329`，16 success / 2 skipped | GitHub Actions |
| CI（master push-test） | **全绿** run `49530039114`，8/8 success | GitHub Actions |

**总判定**：四条改动对正常路径**无可见回归**；三条可在真机走的主路径全部 PASS。T3 多候选弹框分支与 T1 格式改动按证据级别如实标注为单测收口，不冒充真机。**未发现需要派子智能体修复的缺陷**。

## 二、环境前置读数（机器可判，先于 GUI）

| 前置项 | 读数 |
|---|---|
| 沙盒容器 | `build/MPSV-ASYNCPSI`（init 脚本 `.local/asyncpsi-ui243.init.gradle`，`autoReload=false`、`-PgifRobotServer=true`、IU-2024.3.7.1） |
| 并行任务登记 | `parallel_tasks.py check` → 无活跃任务，可安全用默认沙盒 |
| 静态三守卫 | `PluginXmlStructureGuardTest` + `BundleParityGuardTest` + `SettingsRealityGuardTest` → BUILD SUCCESSFUL（32s，0 失败） |
| demo 工程导入 | 首次启动因 `--args` 注入换行符 `InvalidPathException: Illegal char <\n>` 失败（已记录为踩坑）；修正后点 "Trust Project" → `updateAllMavenProjects` 6 次、索引 202867 文件、`exit dumb mode` ⇒ 工程导入成功 |
| 在役包核验 | `mybatis-plus-sql-visualizer-2026.12.15-beta.2.jar` mtime `2026-12-15 19:34:36`；javap（ms-21.0.11）确认含 T1 `allFrameSignatures`/`MAX_PLATFORM_DESCRIPTION_FRAMES`、T2 `previewAnchorsValid`/`notifySourceChanged`、T3 `showSelection`/`filterValidAnchors`/`resolveSelectedStatement` —— **验的是新代码，不是旧包** |

## 三、真机 GUI 逐帧读数

### 链 1 · T2：ConvertToSql Wrapper→SQL 预览

- **语料**：`mybatis-plus-demo/.../accept/AnnoEwAcceptService.java`（唯一文件）；锚点 `mapper.selectByAnnotationEw(qw)` 调用行。
- **操作**：Ctrl+Shift+N 打开文件 → 光标落第 30 行 `mapper.selectByAnnotationEw(qw);` → `Alt+Shift+Q`。
- **读数**：SQL 预览浮窗正常弹出，类型 `QUERY`、表 `t_order`，SQL 逐字为：
  ```sql
  SELECT id, order_no, user_id, amount, status, create_time
  FROM t_order
  WHERE order_no = ?
    AND status = 1
  ```
  动态条件面板正常（`order_no = ?` 动态、`status = 1` 固定），与语料 Javadoc 的 FR-0049/0050 预期一致。
- **门未误伤证据**：全程无 T2 的"源码已变更，SQL 预览已取消"通知；`idea.log` grep `sourceChanged|PsiInvalid|PluginException` 零命中。
- **截图**：操作过程逐帧留存（本会话截图链 `asyncpsi-c1-*`）。

### 链 2 · T3：iBatis gutter 图标点击预览

- **语料**：`ibatis-callsite-demo/.../R2954Entity.java`，第 32 行 `baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in)`。
- **操作**：打开文件 → 第 32 行左侧 gutter 可见紫色放大镜图标（tooltip "预览该 DAO 调用的 iBatis SQL"）→ 点击图标。
- **读数**：SQL 预览正常弹出，SQL 逐字为：
  ```sql
  SELECT MODEL_NAME, MODEL_DESC, MODEL_CODE
  FROM bs_opguideModel_dict
  WHERE MODEL_NAME = ?
  ```
  与 README 定义处同源产物一致。
- **门未误伤证据**：gutter 图标渲染、点击、预览全链正常；`idea.log` grep `PsiInvalid|PluginException|anchor invalid|call-site` 零命中。
- **未触发分支**：本次为单候选直预览；T3 新增的"模态框期间多候选选择 + `===` 身份回映射二次复核"分支未在真机触发——demo 无"同一调用解析出多条语句"的现成语料，该分支由子智能体在测试中注入 dialog 缝覆盖（3 例：全失效不弹框 / 部分失效只弹有效锚点且行对齐 / 模态期失效回调不预览）。
- **踩坑**：肉眼像素第一次点在行号区（行高亮但不出预览），放大 gutter 区域 5× 定位到紫色图标中心 x≈107 后点中——符合 skill "JBPopup/自绘图标不可靠、以放大取证为准"的既有结论。

### 链 3 · T4：SQL→Java 实体选择弹窗

- **入口**：SQL Visualizer 工具窗（Alt+Shift+P）→ "SQL→Java" 页签。
- **输入**（剪贴板粘贴，避免 `pyautogui.write` 吞空格）：
  ```sql
  SELECT id, order_no, status FROM t_order WHERE status = 1
  ```
- **操作**：点转换（▶）→ 弹出"选择要整理的 SQL"对话框。
- **读数**：弹窗正常列出两个候选实体，全限定名均正常显示（证明 T4 改的 `resolveQualifiedNameForTest` 名字解析未被 `isValid` 门误伤）：
  - `Order (表 t_order)` → `cn.song.mybatisplusdemo.entity.Order`（默认选中）
  - `OrderEntity (表 t_order)` → `cn.song.jpademo.entity.OrderEntity`
- 点"确定"后生成 Java 代码逐字为：
  ```java
  // SQL → MyBatis-Plus QueryWrapper 反向生成 (SQL Visualizer)
  // 实体类 Order 由表名 t_order 匹配
  new LambdaQueryWrapper<Order>()
      .select(Order::getId, Order::getOrderNo, Order::getStatus)
      .eq(Order::getStatus, 1);
  ```
  实体匹配、方法引用、条件均正确。
- **门未误伤证据**：弹窗→点选→生成全链正常；`idea.log` grep `PsiInvalid|PluginException|EntitySelectionDialog` 无异常（命中项均为无关的平台 INFO）。
- **踩坑**：`pyautogui.write` 输入带空格 SQL 会吞空格导致 `statusFROM` 连写、解析失败；改 PowerShell `Set-Clipboard` + Ctrl+V 后正常。

## 四、CI 与反向验证读数

| 轮次 | run | 结果 |
|---|---|---|
| 集成分支 gate（合 master 前） | `49524121329` | success；18 job 中 16 success（5 测试分片、testFast、agenttest、build、verify×3、verifyplugin、marketplace×3、gate）+ 2 skipped（registry/publish，gate 模式按设计跳过），0 failure |
| master push-test（合流推送后） | `49530039114` | success；8/8（5 测试分片 + fast 1/2 + nightly-nudge） |

四条车道的反向验证（子智能体实施、主控复核 diff + 读数）：
- T1：摘 `platformFrames` → `ErrorReportComposerTest` 1 红（纯平台帧用例）→ 恢复 28 绿
- T2：门恒 true → `ConvertToSqlActionTest` 1 红（"光标元素失效必须拦下"）→ 恢复 24 绿
- T3：摘两处 `isValid` 门 → 3 红 → 恢复 3 绿；合流态全类 20 绿
- T4：摘两处复核 → 2 红 → 恢复 15 绿

## 五、未验项与边界（如实登记，不折进"全绿"）

1. **FR-0061 原崩溃未复现**：上报无栈帧、无附件、无操作步骤、非本机、全站孤例。本次验的是"能产生该类崩溃的代码结构 + 正常路径不误伤"，不声称修好了那条具体上报；关单需等带栈帧的新上报或用户复现步骤。
2. **T3 多候选弹框分支未真机触发**：见链 2 "未触发分支"，以单测注入 dialog 缝收口。
3. **T1 未真机**：纯上报字符串组装，改的是错误发生后才走的上报描述链，IDE 运行时行为不受影响；指纹不变由单测钉住。
4. **沙盒为 IU-2024.3.7.1（243）**：本次 FR-0061 上报来自 2026.3.1（263）。263 的 API 兼容性由 CI 的 `verify(263)` + `marketplace(263)` 两腿全绿覆盖，但**243 沙盒真机 ≠ 263 真机**——263 上的实际 UI 行为未在本轮重演。
5. 验收过程中 demo 仓 `AnnoEwAcceptService.java` 被误插入一个空行，已 `git checkout` 还原，demo 工作树最终干净。

## 六、环境收尾

- 沙盒 IDE 已关闭、gradle daemon 已停；临时 scratch 文件、demo `.idea` 备份、过程截图已清理；demo 与插件仓工作树均干净。
- 验收证据所在沙盒容器 `build/MPSV-ASYNCPSI` 保留（gitignore，含 `idea.log` 供复核）。
