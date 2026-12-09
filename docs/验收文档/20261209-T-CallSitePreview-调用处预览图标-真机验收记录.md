# T-CallSitePreview 真机验收记录（调用处「上一层」预览 SQL 图标）

- 验收日期：2026-12-09 23:10–23:50（本地时区 UTC+8）
- 验收人：Alma（按用户 2026-12-09 23:11「真机验收 你来验收」执行）
- 被验收分支：插件仓 `lane/callsite-preview-integration`（head `12a39c514`），**未合 master**
- 语料：demo 仓 `lane/callsite-accept-demo`（`ibatis-callsite-demo` 模块，commit `9f0232f`）

---

## 一、装置

| 项 | 取值 |
|---|---|
| IDE | IntelliJ IDEA IU-2024.3.7.1（`./gradlew runIde` 起的沙盒，`-Didea.plugin.in.sandbox.mode=true`） |
| 沙盒路径 | `.worktrees/csp-integration/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1` |
| 语料工程 | `mybatis-plus-sql-visualizer-demo-wt-callsite/ibatis-callsite-demo`（`R2954AoImp` → `R2954Entity.qryOpGuideModelByName` → `baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in)`；`sqlmap/OpGuideModel.xml` 同名 namespace） |
| 操作方式 | PowerShell 截屏 + Win32 鼠标/键盘注入（`SetCursorPos` + `mouse_event` + `SendKeys`），逐帧判读 |
| 插件设置 | 路径：`Settings → Tools → SQL Visualizer → 界面与操作`（英文 `UI and Actions`）→「在调用处也显示预览图标（上一层）」，默认未勾选 |

---

## 二、读数（逐步）

| # | 步骤 | 预期 | 实测 | 结论 |
|---|---|---|---|---|
| 1 | 打开 `R2954AoImp.java`，**开关保持默认（关闭）** | 第 36 行调用行**无**图标 | 无图标（`shot32` / 裁切 `crop_off_confirmed.png`） | ✅ |
| 2 | 同工程打开 `R2954Entity.java` | 定义处 `baseDao.queryForObject(...)` 行**有**图标（插件在沙盒里确实加载） | 该行出现两枚图标（跳转箭头 + 预览） | ✅ |
| 3 | 设置页勾选「在调用处也显示预览图标（上一层）」→ Apply | 调用行**出现**预览图标，无需重启 | 图标出现（`shot24` / 裁切 `crop_demo_line36.png`） | ✅ |
| 4 | hover 图标 | tooltip 点名语句 id | `SQL Visualizer：预览该调用处所达语句 cQOpGuideModelByName@basemng.qOpGuideModelByName 的 SQL`（`crop_demo_tooltip.png`），与 `MpSqlVisualizerBundle_zh.properties` 的 `gutter.callSitePreview.tooltip` 逐字一致 | ✅ |
| 5 | 点击图标 | 打开 SQL 预览，内容来自该语句 | 面板标题「SQL Visualizer - SQL 预览」，正文 `SELECT MODEL_NAME, MODEL_DESC, MODEL_CODE FROM bs_OpGuideModel_bict WHERE MODEL_NAME = ?`，参数行 `#MODEL_NAME`（`shot26`） | ✅ |
| 6 | 关闭开关后重启（设置文件 `callSiteSqlPreviewEnabled=false`） | 调用行图标消失，其余不变 | 第 36 行无图标，定义处图标仍在（`shot32`） | ✅ |

> 说明：第 6 步用「改沙盒设置文件 + 重启」而不是在设置页点掉——第一次用鼠标点设置页时点偏（**设置文件仍为 true，图标仍在**），核对 `mp-sql-visualizer.xml` 后改用确定性写法重跑。这不是功能缺陷，是自动化点击的偏差；「勾选后实时生效」由第 3 步（Apply 后不重开文件即出图标）覆盖。

---

## 三、日志（同一沙盒 `idea.log`）

| 检查 | 读数 |
|---|---|
| `SEVERE` / `ERROR` | **0** |
| `Plugin … is causing slow` / `slow operations` | **0** |
| 本功能链路 | `[gutter-perf] ibatis resolve: statementId=cQOpGuideModelByName@basemng.qOpGuideModelByName` 1 条 |
| 点击耗时 | `[T-PreviewFast] request→dialog: 521ms`（首次装配，含面板冷建；非本功能的增量） |
| 其它 | `java.lang.Throwable: createEditor path` 属既有诊断探针（INFO 级、只为打印调用栈），非异常 |

---

## 四、结论

**PASS（核心使用路径）**：默认关闭不改变现状；开启后调用行出图标、tooltip 正确、点击预览出与 `sqlMap` 语句一致的 SQL；关回去图标消失。

**本期未验（如实记，不冒充通过）**：
1. 800+ 调用点大文件的**真机**耗时（单测读数：稳态 10.5ms / 首趟 76.3ms 含索引冷启动；真机 daemon 常驻下应更接近稳态）；
2. MyBatis mapper 接口调用点、JPA Repository 调用点——本轮按 D3 定案**不做**，无验收面；
3. 多语句 callee 的 `SqlSelectionDialog` 选择（单测 A5 覆盖，真机未点）；
4. 中文/英文界面切换下设置项文案（真机 UI 为中文；英文串由 `BundleParityGuardTest` 覆盖）。

**证据位置**：截图在本机 `visualizer/.local/callsite-accept/`（32 张，`.local/*` 已 gitignore，不入库）；关键四张：`crop_off_confirmed.png`（关闭态无图标）、`crop_demo_line36.png`（开启态图标）、`crop_demo_tooltip.png`（tooltip）、`shot26.png`（SQL 预览）。