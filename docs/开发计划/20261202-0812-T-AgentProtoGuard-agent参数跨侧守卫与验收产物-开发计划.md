# T-AgentProtoGuard —— agent 参数跨侧守卫、机器可读验收产物、record/ 索引（B1/B2/B3 交接）

- 立项：2026-12-02 08:12（Asia/Shanghai）
- 来源：姊妹仓（WebView2 宿主上的同名插件，Rust/wasm 重写版）本轮验收过程中反查原版得出的三处缺口，经本仓逐条核实后交接。
- 状态：**待派活**（本文只出方案与判据，不含实现）
- 一句话：**B1 防静默失效（最高优先级）、B2 让验收能量化、B3 让人能导航。三件都不改产品行为，只加守卫与账本。**

---

## 〇、一句话结论

本仓已有的静态守卫（`PluginXmlStructureGuardTest`、`BundleParityGuardTest`、`SettingsRealityGuardTest`）质量高于姊妹仓，
**不缺「静态门禁」这一类能力**；真缺的是三件具体的东西：

1. **B1**：agent 参数串的**跨侧**守卫缺位——写侧与读侧各有测试各钉一侧，**两侧互不相见**；
   且 `AgentMain` 在 `port<=0` 时静默 `return`，失败现场不留日志。
2. **B2**：验收结论只有手写 md，**机器读不了**——算不出「本轮还剩几项未验」，也无法跨批次 diff。
3. **B3**：`record/` 203 个脚本没有全局分层索引，**谁可复用、谁是一次性取证、谁已过期，无从判断**。

---

## 一、B1：agent 参数跨侧守卫

### 1.1 现状（已核实，读数照抄）

| 面 | 位置 | 内容 |
| --- | --- | --- |
| 写侧 | `src/main/kotlin/…/log/agent/AgentProtocol.kt:67-68` | `"port=$port;logLevel=$logLevel;stackFrames=$stackMaxFrames"` |
| 读侧 | `sub-projects/sql-visualizer-agent/src/main/java/…/agent/AgentArgs.java:47-64` | 认 `port` / `logLevel` / `disable` / `stackFrames` |
| 写侧测试 | `PremainInjectionTest:103` | 钉住写侧字面量 |
| 读侧测试 | `AgentArgsTest` | 钉住读侧常量 |
| 既有协议测试 | `AgentProtocolSyncTest` | 只锁 CMD 常量 / 帧格式 / 心跳节奏，**不覆盖 args 键集合** |

当前**三键逐字对齐，无漂移**。`disable` 为读侧独有且**有意非对称**（IDE 走 CONFIG 帧下发，不在 args 串里）。
所以本条不是「修 bug」，是**补一道能拦住未来改名的守卫**。

### 1.2 静默失效形态（为什么要守）

任何一侧把 `stackFrames` 改成 `frames`（或 `logLevel` 改成 `level`）：

- 两侧测试**全绿**——各自钉的是自己那一侧的字面量；
- 运行期 `AgentArgs.parse` 对未知键**静默忽略**（代码注释已写明「旧 agent 的 AgentArgs.parse 容忍未知键」）；
- 结果：栈帧上限回到缺省 24，或日志级别回到 `warn`，**面板照常工作，只是行为不对**；
- 再叠加 `AgentMain.java:88-90` 的 `port<=0` 静默 `return`，端口没传进去时 agent 根本不加载、**日志一行不留**。

### 1.3 方案（W1）

**W1-a 跨侧断言（主修）**
新增测试（建议放 `AgentProtocolSyncTest` 旁，或新开 `AgentArgsParityTest`）：**同一个测试里同时读两侧**——

- 写侧：从 `AgentProtocol.kt` 的 `agentArgs()` 模板里抽 `k=` 的键集合（不要硬编码期望值，要真的解析模板串）；
- 读侧：从 `AgentArgs.java` 的 `parse` 分支里抽 `"xxx".equals(k)` 的键集合（同上，解析源码而非重复常量）；
- 断言 `写侧集合 == 读侧集合 - {disable}`，并在断言消息里指明 `disable` 是 CONFIG 帧下发的有意非对称；
- 反向验证：临时把 `stackFrames` 改名 → 该测试**必须恰 1 红** → 还原回绿。**这一条是验收项，不接受「跑过就算」**。

> 解析源码的小坑：读侧分支是 `if ("x".equals(k)) … else if ("y".equals(k))`，
> 正则要锚定 `.equals(k)`，别把 `logLevel` 的缺省值 `"warn"` 也扫进来。

**W1-b 补一行日志（次修，5 行以内）**
`AgentMain.java:88-90` 的 `port<=0` 分支：在 `return` 前打一行 `System.err`（agent 侧无 logger，用 `System.err` 即可），
内容含「port 未下发，agent 未安装」+ 原始 args 串。**不要改行为**，只让失败可见。

**W1-c（可选，先不做）**：`AgentArgs.parse` 对未知键累计并打一行「ignored keys: …」——
能直接暴露改名漂移，但会污染正常日志，等 W1-a 上线后再评估。

---

## 二、B2：机器可读的验收产物

### 2.1 现状

每轮验收的结论散落在手写 md 里（用例 / 层级 / 证据 / 状态都是自然语言）。人能读，机器不能：

- 算不出「本轮共 N 项、还剩 M 项未验」；
- 无法跨批次 diff（这轮哪项新红、哪项转绿、哪项回退）；
- 「未验不预填通过」只靠人自觉，账面上无法自证。

### 2.2 方案（W2）

**产物形态**：`record/acceptance/<批次>.json`，一个批次一个文件（批次名建议 `YYYYMMDD-HHmm`，
与验收文档同名，便于人工对照）。**JSON 数组，一项一条**：

```json
{
  "id": "A-012",
  "group": "预览面板",
  "case": "多语句 mapper 预览，第二条语句带分页",
  "level": "gui",                       // 见下表枚举
  "evidence": {
    "kind": "screenshot",               // screenshot | log | test | commit
    "ref": "build/shots/20261202-0812/A-012.png",
    "note": "面板显示 2 条语句，第二条带 LIMIT"
  },
  "status": "pass",                     // pass | fail | partial | unverified | blocked
  "fixedBy": null,                      // 失败项：修复提交 hash
  "note": ""
}
```

**`level` 枚举（四级，顺序即证据强度，不可混写）**：

| 值 | 含义 |
| --- | --- |
| `gui` | 真机 GUI 实测，有证据帧 |
| `code` | 代码/字节码可判（javap、静态读源码），无需运行 |
| `test` | 定向测试收口（GUI 被平台阻断时的降级路径） |
| `blocked` | 平台面限制，登记不验 |

**`status` 枚举**：`pass` / `fail` / `partial` / `unverified` / `blocked`。
`unverified` 是**合法状态**，必须能出现在账面上——这是整套东西的意义所在。

**汇总工具** `record/acc_report.py`（只读，`--json` 可选）输出三样：

1. 本轮台账：`共 N 项｜pass X｜fail Y｜partial Z｜unverified M｜blocked K`；
2. **未验清单**（`unverified` + `blocked` 逐条列 id + case）；
3. **与上一批 diff**：新增红（本批 fail 上批无/非 fail）、转绿、**回退**（上批 pass 本批非 pass，最高优先级提示）。

**验收判据**：拿本轮真实批次回填一次，`acc_report.py` 能跑出与人工核对的同一组数字（差 0 项）；
再故意把一条 `pass` 改 `fail`，diff 必须报「新增红」。

---

## 三、B3：`record/` 全局索引

### 3.1 现状（读数）

- `record/` 共 **203 个 `.py`**、5 个批次 md（`B4_STATUS.md` / `BASELINE.md` / `BC_RUNBOOK.md` / `CHECKLIST_b4.md` / `VERIFY_B4.md`）；
- 总体积 **116M**，其中 `perf/` 56M、`shots/` 33M、`robot-plugins/` 27M —— **100M 是数据资产，脚本本身很小**；
- 5 个 md 都是「某一批任务的状态」，**不是全局索引**。

### 3.2 方案（W3）

新增 `record/INDEX.md`，**由脚本生成**（`record/gen_index.py`，可重跑覆盖），不手写。每条一行：

```
| 脚本 | 类型 | 一句话用途 | 依赖能力层 | 被谁引用 | mtime |
```

- **类型判定**：`import bc_common / robot / anchor / clipread` → **能力层**；否则 **一次性取证**；
  mtime 早于最近一次 `record/*.md` 更新且无人引用 → 标 **疑似过期**（只标记，**不删除**）。
- **用途**：取模块 docstring 第一行，没有则标 `（缺说明）`——这张表同时就是「谁该补 docstring」的清单。
- **可选 CI 守卫**：`record/*.py` 新增/修改时要求 docstring 首行非空，否则红（先用 warning 跑两周再转硬）。

**红线**：`perf/` `shots/` `robot-plugins/` **不移动、不压缩、不清理**——那是历史证据链，动了就断。

---

## 四、验收判据（三件合并）

| # | 判据 | 通过形态 |
| --- | --- | --- |
| 1 | W1-a 跨侧守卫有效 | 改名 `stackFrames` → **恰 1 红**；还原 → 全绿 |
| 2 | W1-b 失败可见 | 构造 `port<=0` 的 premain 参数 → agent 日志出现该行（或无 logger 时 stderr 可见） |
| 3 | W2 台账自洽 | 本轮真实批次回填后，`acc_report.py` 读数与人工核对差 0 项 |
| 4 | W2 diff 有效 | 手改一条 `pass→fail` → 报告「新增红」；改回 → 消失 |
| 5 | W3 索引可复算 | 重跑 `gen_index.py` 输出稳定（同输入同输出）；`（缺说明）` 条数即为待补清单 |
| 6 | 全局 | 现有 `PluginXmlStructureGuardTest` / `BundleParityGuardTest` / `SettingsRealityGuardTest` 仍全绿（三条守卫不得被本次改动影响） |

---

## 五、风险与边界

- **不改产品行为**：B1 只加测试 + 一行日志；B2/B3 是账本与索引；都不动协议语义、不动 UI。
- **不动数据资产**：见 W3 红线。
- **`disable` 的不对称必须写死在断言消息里**，否则后来者会「顺手对齐」把它加进 args 串，反而破协议。
- **B2 的 `level` 枚举是四级不是三级**：`blocked` 与 `unverified` 必须分开——前者是平台不给验，后者是这轮没排到，混写会让「平台限制」背「没干活」的锅。
- 若本轮新增定例，按惯例回写 `docs/LESSONS.md`（带 ID，过 `check-lessons-ids.py`），并在 `docs/规范/编码与验收标准-规范.md` 需要处引用本计划册。

---

## 六、建议派活形态

三件互相独立，可并行三个工作树；**B1 先合**（最小、收益最高）：

| 车道 | 内容 | 依赖 | 估时 |
| --- | --- | --- | --- |
| 车道 1 | W1-a + W1-b | 无 | ~40 min |
| 车道 2 | W2（schema 定稿 + `acc_report.py` + 一轮真实回填） | 字段需先拍（见 §七） | ~2 h |
| 车道 3 | W3（`gen_index.py` + 首次生成 `INDEX.md`） | 无 | ~30 min |

每车道要求：带反向验证、提交用中文信息、合并后原路径复验。

---

## 七、待拍板（B2 字段）

1. `level` 四级枚举（`gui` / `code` / `test` / `blocked`）是否照此定稿？
2. `evidence.kind` 是否需要 `commit` 这一类（失败项的证据常常就是一个提交）？
3. 批次文件名是否与验收 md 同名（`YYYYMMDD-HHmm`）？
4. `record/acceptance/` 进不进版本库（JSON 文本小，建议进；截图仍留在 `build/`，只存路径）。

---

## 八、变更记录

### 2026-12-07 B1 落地（`4470d6fa5` / `fadc4d719` / `1a5c1ff4e`，分支 `lane/dev-agentprotoguard`）

- **W1-a 跨侧守卫**：新增 `sub-projects/sql-visualizer-agent/src/test/java/cn/song/mybatisplus/sqlvis/agent/AgentArgsParityTest.java`（6 例）。落点取 agent 侧而非计划册建议的 `AgentProtocolSyncTest` 旁——真实读侧解析器 `AgentArgs.parse` 的二进制只在 agent 子项目测试 classpath 上；写侧模板从真实源文件 `AgentProtocol.kt` 解析并按真实形参实例化。「认得」取**行为 ∧ 源码**的合取（计划册只写了源码文本比对，单看文本证不了运行期事实）。
- **覆盖键**：`port`（必填）/ `logLevel` / `stackFrames`；白名单仅 `disable`（读侧认得、写侧走 CONFIG 帧下发，有意非对称）。另有白名单失联、必填键缺失两条判据。
- **正向读数**：`:sql-visualizer-agent:test --tests AgentArgsParityTest` → 结果 XML `tests=6 skipped=0 failures=0 errors=0`。
- **反向读数 1（读侧改键名）**：`AgentArgs.java` 的 `"stackFrames".equals(k)` → `"frames".equals(k)` → `tests=6 failures=3`，主断言点名「stackFrames：写侧下发的键读侧不认得」与「frames：幽灵键」，键清单快照红（期望 `[port, logLevel, disable, stackFrames]`，实际 `…frames`），自证_写侧缺失必填键连带红；3 个自证用例读数不受污染（自证①③仍只指向各自注入的坏键）。两侧分别 `git checkout --` 还原后重跑 `tests=6 failures=0`。
- **反向读数 2（写侧改键名）**：`AgentProtocol.kt` 模板 `logLevel=` → `level=` → `tests=6 failures=2`，主断言点名「level：读侧不认得」+「logLevel：幽灵键」，实例化形态用例红；键清单快照与 3 个自证用例不红（读侧未动，符合预期）。
- **W1-b 失败可见**：`AgentMain.installOrThrow` 的 `port<=0` 分支在 `return` 前打一行 stderr（`NO_PORT_PREFIX` + 原因 + 原始 args）。新增 `AgentNoPortDiagBehaviorTest`（3 例，独立加载器真跑 premain）。读数：6 个相关类共 29 例全绿；摘掉 stderr 行 → 新类恰 2 红（正对照仍绿）、其余 23 例不受影响；还原复绿。
- **字节码目标结论**：改动类是 `AgentMain`（major 52），不碰引导类 `AgentShim`（major 50，有常量池扫描守卫）。补丁前后同一编译口径（javac `--release 8`）对比：major 52 / 52、`invokedynamic` 1 / 1（均为既有的 `EventBus.onTransportBound` lambda）、class 体积 5971 → 6167 字节。gradle 真实 fat jar 内 `AgentMain` major=52、`AgentShim` major=50。
- **IDE 侧回归**：`PluginXmlStructureGuardTest`(23) / `BundleParityGuardTest`(4) / `SettingsRealityGuardTest`(5) / `PremainEntryClassVersionGuardTest`(4) / `AgentProtocolSyncTest`(5) / `PremainInjectionTest`(3) 共 44 例，`skipped=0 failures=0 errors=0`。
- **验收判据对账**：判据 1 通过（读数形态为「主断言红并点名」，实际红数 3 而非计划册预估的「恰 1 红」——同一变异被主断言、键清单快照、实例化形态三个用例从不同角度看到）；判据 2 通过；判据 6 通过。
- **未跑**：全量 `testShards` / `verifyGate` / `releaseGate`（按车道纪律交 CI）；agent 子项目全量 316 例未跑，只跑了上述 6 个类。

### 2026-12-07 B2：未做（字段待用户拍板，见 §七）

### 2026-12-07 B3：未做

- 现状核实与计划册不符：§3.1 写 `record/` 203 个 `.py`，2026-12-07 实测 `find record -name '*.py' | wc -l` = **142**，`find record -type f | wc -l` = **158**。
- 不做的原因：§3.2 的「疑似过期」判据（mtime 早于最近一次 `record/*.md` 更新且无人引用）与「能力层 / 一次性取证」分类都依赖一组需要人确认的规则；基线读数与计划册已差 61 个脚本，在规则未确认前生成索引，产出的「疑似过期」标记不可信。留给用户确认规则后再做（纯新增脚本 + 索引，零产品代码，估时不变）。
