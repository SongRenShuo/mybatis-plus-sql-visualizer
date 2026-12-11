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

## 三之二、补验（2026-12-10 00:00–00:20，用户要求「把剩下的也验了」）

三项此前记为未验的项，全部在**同一沙盒 + 同一语料模块**上补验；临时验收件（`MultiEntity` / `MultiCaller` / `BigCaller` / `sqlmap/Multi.xml`）验完已删除，**未入库**（demo 仓 master 无这些文件）。

| # | 项 | 装置 | 实测 | 结论 |
|---|---|---|---|---|
| 7 | **多语句 callee → 选择弹窗**（D1） | `MultiEntity.qryThree` 体内 3 条语句（`multi@basemng.q1/q2/q3`），`MultiCaller` 调它 | 调用行 1 枚图标；点击弹「选择要预览的 SQL」，**3 行**，每行 `语句id` + `<select …>` 首行；选中第 2 行 → 预览 `SELECT 'Q2' AS TAG, MODEL_DESC FROM bs_OpGuideModel_bict WHERE MODEL_NAME = ?` | ✅ 选中项与语句一一对应，没有串到 q1/q3 |
| 8 | **800 调用点大文件** | `BigCaller`：单方法 800 个 `r2954Entity.qryOpGuideModelByName(in)` | 800 行**全部出图标**（逐行可见，非抽样）；`Plugin … is causing slow` / `slow operations` 计数 **0**；真机耗时见下方「8-b」 | ✅ 功能、稳定性、耗时均通过 |
| 9 | **英文界面下的设置项文案** | 把插件语言置 `en`（`mp-sql-visualizer.xml` 的 `language`） | 设置页变英文；该项显示 **`Also show preview icons at call sites (one level up)`**，与 `MpSqlVisualizerBundle.properties` 键值逐字一致；勾选状态正确 | ✅ 中英双语均对得上 |

> 说明：第 9 项用「改设置文件 + 重启」而非在 UI 里切语言下拉，原因是自动化点击设置卡片的命中率不稳（第 6 步已踩过一次），改文件是确定性的；**渲染路径与用户在 UI 里切换完全一致**（同一个 `language` 状态 → 同一个 bundle 选择）。

### 8-b 大文件的**真机耗时**（补观测点后实测）

provider 原先不打点，真机耗时无法读数。为此新增一行**按需日志**（`IbatisCallSitePreviewLineMarkerProvider`）：
候选数 ≥ 50 **或** 单趟 ≥ 10ms 时才打 `INFO [gutter-perf] call-site pass: file=… candidates=… markers=… elapsed=…ms`——日常文件不刷日志，大文件自带读数。

| 场景 | 真机读数（同一沙盒、同一文件） |
|---|---|
| 首次打开：可见区趟 | `candidates=31 markers=31 elapsed=27ms` |
| 首次打开：全文件趟 | `candidates=769 markers=769 elapsed=27ms`（合计 800 个调用点，与文件内调用数一致） |
| **编辑后重算（暖态稳态）** | `candidates=769 markers=769 elapsed=`**`7ms`** |

### 8-c 结构收口后复测（2026-12-10 09:29，拆掉跨趟 `CachedValue` 的构建）

合入 master 时 `CacheInvalidationStampGuardTest` 判红——守卫禁止缓存载体挂 `PsiModificationTracker`（L64：插件自己写 PSI ⇒ 缓存每次都被判旧）。按 §5.5 拆掉跨趟缓存、只保留趟内去重后**整套重测**：

| 场景 | 真机读数 |
|---|---|
| 首开 · 可见区趟 | `candidates=31 markers=31 elapsed=159ms`（冷 JVM，含类加载/JIT） |
| 首开 · 全文件趟 | `candidates=769 markers=769 elapsed=100ms`（冷索引/PSI） |
| 紧随其后的重算（暖态） | `candidates=769 markers=769 elapsed=`**`8ms`** |

稳态 **8ms vs 拆前 7ms**，无回归；800 枚图标全出、0 慢插件告警。单测复测：A 语料稳态 11.4–20.4ms、B 语料 11.3ms、Q5 6.4ms，每趟计数恒为 `resolve=1 / lookup=1 / scan=1`。

> 上面 8-b 的 27/27/7ms 是**拆缓存前**构建的读数，保留作历史对照。

对照单测（同一实现）：首趟 76.3ms（含索引冷启动）、稳态 10.5ms。真机稳态 7ms/769 候选 ≈ **9µs/候选**，说明「三层缓存 + 签名去重」在真实 PSI 环境里同样成立；首次打开那 27ms 主要是冷 PSI/索引，与候选数关系不大（两趟同为 27ms，而候选数差 25 倍）。

---

## 四、结论

**PASS（核心使用路径）**：默认关闭不改变现状；开启后调用行出图标、tooltip 正确、点击预览出与 `sqlMap` 语句一致的 SQL；关回去图标消失。

**验收面内已全部验完**（含真机耗时 7ms/769 候选）。**唯一不在验收面的**：MyBatis mapper 接口调用点、JPA Repository 调用点——本轮按 D3 定案**不做**，无验收面。

**证据位置**：截图在本机 `visualizer/.local/callsite-accept/`（40+ 张，`.local/*` 已 gitignore，不入库）；关键四张：`crop_off_confirmed.png`（关闭态无图标）、`crop_demo_line36.png`（开启态图标）、`crop_demo_tooltip.png`（tooltip）、`shot26.png`（SQL 预览）。