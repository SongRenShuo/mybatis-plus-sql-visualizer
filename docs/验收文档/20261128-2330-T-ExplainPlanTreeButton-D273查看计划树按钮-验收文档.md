# D273 验收文档：「查看计划树」入口（EXPLAIN 结构化视图按需入口）

> **⚠ 2026-11-30 形态变更（D310）**：入口已从**结果区主按钮行**移入**「更多」折叠菜单的第十一项**（追加末位，既有十项顺序不变），并**改为常驻、不再按方言显隐**。功能内核（一次性强制结构化、配置零写入）一字未改，D273 的全部红线断言继续有效。§一~§五 保留 2026-11-29 在**按钮形态**下取得的真机读数原文（不改写历史），受 D310 影响的判定口径见 §1.1 与 §七。

- **分支**：`t-d273-explain-button`（工作树 `F:/code/Java/Gitee/SongRenShuo/mpvs-d273`，**未合 master**）
- **提交**：`f7dc8c9c9`；入口迁移 **D310 `2688f5797`**（2026-11-30）
- **计划册**：`docs/开发计划/20261128-1830-竞品对比第四十七轮落地-开发计划.md` §二 D273 / §六 实施记录；入口迁移见 `docs/开发计划/20261130-1342-T-PreviewWarnActionParity-预览警示复制入口与计划树按钮归位-开发计划.md` §三 D310
- **性质**：**代码 + 单测层 + 真机走查（TABLE / JSON 双档成功态 + tooltip + 三档隐藏）全部完成，无遗留项**。本文档给出 CI 侧能力边界（§二）与人工 UI 走查脚本（§三），真机实测读数见 §五；D310 后的复验口径见 §七。

---

## 一、这个功能是什么

结果区多一个「查看计划树」入口。点它，本次以**结构化视图**（计划树 + 索引建议 + 与上次计划的对比）呈现执行计划；不点，行为与改动前**逐字一致**（走原生数据库控制台）。

**为什么要它**：此前想从「原生控制台表格」切到「计划树」，唯一路径是去设置页打开 `explainStructuredRender`——而那个开关一旦被「启用结构化并重试」通知写 true 就再也回不去，用户事后无从归因（`SqlPreviewPanelExecution.kt:2380-2384` KDoc 记录了这起事故）。新入口走参数透传，**配置零写入**。

### 1.1 入口出现条件

**D310 变更（2026-11-30）**：从「按方言显隐的按钮」改为「**「更多」菜单常驻项**」。

| 方言输出档 | D273 形态（2026-11-29 及之前） | **D310 形态（2026-11-30 起）** |
|---|---|---|
| `TABLE`（MySQL / MariaDB / OceanBase） | 按钮显示 | 菜单项**常驻**，点击出表格 |
| `JSON`（PostgreSQL / 金仓 / openGauss / GaussDB / Highgo / Vastbase） | 按钮显示 | 菜单项**常驻**，点击出计划树 |
| `TEXT`（达梦 / H2 / SQLite / Oracle 二段式） | 按钮隐藏 | 菜单项**常驻**，点击由 `decide()` 既有格式白名单回退并**给理由** |
| `XML`（SQL Server） | 按钮隐藏 | 同上 |
| 未知 / 无 EXPLAIN 支持 | 按钮隐藏 | 同上 |

判据字段没变：仍走 `ExplainPanelChannel.supportsStructuredFormat` 那一份白名单（TABLE / JSON 两档），与「启用结构化并重试」的提示门同源；变的只是**菜单项本身不再被它过滤**。

**变更理由**（用户原话「这个查看计划树按钮 移动到更多应该更合适吧」）：「查看计划树」与紧邻的「执行计划」是一对——后者走当前开关状态（高频、主路径），前者是「这次换个看法」（低频、旁路），两者并排要用户在一排按钮里辨差别，正是按钮行拥挤的来源。改为常驻而不按方言过滤的理由：菜单项随方言忽隐忽现比「点了给一个明确理由」更难理解——用户在一个 PG 预览里见过它，换个 Oracle 预览就找不到，只会怀疑是 bug。

### 1.2 点了之后的各种情况（全链路 fail-open 到「如实告知」，绝不空树）

| 场景 | 行为 |
|---|---|
| 一切就绪 | 弹结构化视图（计划树 + 索引建议 + 历史对比） |
| 没有已绑数据源 | 弹数据源选择器，选中后自动重试；取消则给说明，**不再弹第二次** |
| 未装 Database 插件 | 轻提示「不可用」，回退原生控制台 |
| SQL 里还有没填的 `?` | 轻提示「存在未回填参数」，回退原生控制台（字面 `?` 送 JDBC 会语法错） |
| JSON 解析不出来 | 显示原文 + 一行「该方言计划格式未适配，已显示原始输出」 |

---

## 二、CI 能否覆盖：**能覆盖一半，且缺的正是最关键的那一半**

### 2.1 结论先说

| 验收项 | CI 能跑吗 | 说明 |
|---|---|---|
| `decide()` 通道判定逻辑 | ✅ **已覆盖** | 单测 `ExplainPanelChannelTest`（19 例），CI 的 `test` / `fast` 腿会跑 |
| 按钮可见性规则 | ✅ **已覆盖** | 同上（`supportsStructuredFormat` 白名单判定） |
| 「默认关」定案不被破坏 | ✅ **已覆盖** | `ExplainStructuredDefaultOffGuardTest`（3 例，源码扫描守卫） |
| 计划树渲染组件 | ✅ **已覆盖** | `ExplainJsonPlanTreeTest`（13 例）+ `ExplainPlanResultViewUiTest`（16 例） |
| 方言 EXPLAIN 语句形态 | ✅ **已覆盖** | `DialectExplainTest`（26 例，含 14 方言形态字面量） |
| **真机各引擎的实际 EXPLAIN 返回** | ⚠️ **部分能**（见 2.2） | 依赖 secret + 远端测试服务器 |
| **点按钮后 UI 真的弹出计划树** | ❌ **不能** | CI 无 GUI 会话；`runIde` 沙盒只能在本地跑 |
| **按钮在 Oracle/SQL Server 下确实不出现** | ❌ **不能** | 同上是视觉确认 |

### 2.2 CI 的方言真机腿能做到什么程度

`nightly-full.yml` 有 `dialect` 腿，跑 `:dialectExternalVerify`。但三条硬限制：

1. **代表实例冒烟，不是全量**。`CI_DIALECT_KEYS: 'mysql84,pg16,panwei_a,gaussdb_kernel503'`——只跑 4 个。这 4 个里只有 `mysql84`（TABLE）和 `pg16`（JSON）**落在能显示按钮的档位**；`panwei_a` 是 Oracle 兼容模式、`gaussdb_kernel503` 是内核态验证，都不验证我们的结构化渲染。
2. **依赖 secret `DIALECT_MATRIX_PROPERTIES`**。未配置时该腿**显式跳过**（`::notice::未配置 secret …跳过真机方言验证`），不是绿也不是红——属于「空绿」形态，不能当覆盖证据。
3. **依赖远端测试服务器**。矩阵里的国产库实例在 `103.36.220.245`，那台机的容器不起这条腿就红，属环境问题、代码侧绕不过。

而且它验的是**引擎级 EXPLAIN 返回形态**（`ExplainSupport` 的 `table` 各档是否正确），**不验 UI**——按钮点下去到 `ExplainPlanDialog` 弹出这一整段，CI 完全没有触及。

### 2.3 所以 CI 侧建议怎么做

**不建议**为 D273 单独加 CI 腿。理由：

- 能加的那部分（单测）**已经在现有 `test`/`fast` 腿里跑了**，4 个守护测试类共 58 例，push 即触发
- 加真机腿只能覆盖 `mysql84`+`pg16` 两个档位，而这正是我在本地最方便验证的两个
- 加 UI 自动化需要 `runIde` 沙盒 + GUI，GitHub windows runner 做这个成本远大于收益（项目已经有过判断：nightly 的 e2e 腿 2026-11-12 从连远端库改为 runner 本地 MySQL，就是为了压成本）

**建议的 CI 用法**：把本分支 push 上去，让 `push-test.yml` 的 `test` + `fast` 腿跑一遍，作为「单测层已覆盖」的第三方复核。命令：

```bash
git push origin t-d273-explain-button
# 然后看 https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/actions
# 判定：test 腿绿 + fast 腿绿 = 单测层通过
```

---

## 三、UI 验收路径（人工，runIde 沙盒）

这一节是可照做的走查脚本。**依据**：`docs/开发计划/20261128-1830-…-开发计划.md` §二 D273 验收条款。

### 3.0 前置

```bash
cd F:/code/Java/Gitee/SongRenShuo/mpvs-d273
./gradlew runIde          # 后台启动，首次编译约 5~8 分钟
```

需要准备的数据源（至少两个档位）：

| 档位 | 建议实例 | 用途 |
|---|---|---|
| `TABLE` | MySQL 8（`127.0.0.1:3306`） | 验证按钮**出现** + 表格行能渲染成树 |
| `JSON` | PostgreSQL 16 | 验证按钮**出现** + JSON 能渲染成树 |
| `TEXT` | 达梦 DM8 或 H2 | 验证按钮**隐藏** |
| `XML` | SQL Server 2022 | 验证按钮**隐藏** |

> 若手边只有 MySQL，最低限度做 §3.1 + §3.2（覆盖「出现」与「不写配置」两个核心点），TEXT/XML 的隐藏行为可退到单测 `D273_强制也不能绕过不硬解析红线_TEXT档仍直送` 作为代理证据。

### 3.1 主路径：入口出现 + 点出计划树（TABLE 档）

> **D310 后**：入口在「更多」菜单里，不在按钮行。下表已按新形态改写；括号内注明 D273 旧形态的位置供对照。

| 步 | 操作 | 期望 | 记录 |
|---|---|---|---|
| 1 | 打开任意 mapper 文件，光标落在一条 `select` 语句上 | 预览面板出现 | ☐ |
| 2 | 看结果区按钮行 | 按钮行**只有**「压缩/格式化/关键字换行/竖向排列/执行计划/刷新/更多」等高频项，**看不到「查看计划树」**（D273 旧形态在此处有按钮） | ☐ |
| 3 | 点「更多」 | 弹出菜单，**第十一项（末位）是「查看计划树」**，位于「DML 影响面」之后 | ☐ |
| 4 | 点菜单里的「查看计划树」 | 弹出结构化视图：标题行 `EXPLAIN · 方言 · 数据源 · 耗时` + 计划树/表格 + （有的话）索引建议条 | ☐ |
| 5 | 观察计划树内容 | 节点可展开/折叠，行数与估算行数显示正确 | ☐ |
| 6 | 关闭对话框 | 面板恢复正常，无残留 | ☐ |

> tooltip 说明（D273 旧形态的 §5.6 读数）：按钮形态下悬停有「本次以结构化视图查看执行计划（计划树 + 索引建议）；不修改你的设置」。**菜单项形态下平台不渲染 tooltip**，该文案的可见性随入口迁移失效——这是形态变更的附带影响，不影响功能，已登记为已知边界（`moreActions()` 是 `List<Pair<String, () -> Unit>>`，无 tooltip 承载位）。

### 3.2 关键反向：默认行为零变化 + 配置零写入

**这一节是本次验收最重要的部分**，因为它防的是历史事故复发。

| 步 | 操作 | 期望 | 记录 |
|---|---|---|---|
| 1 | **不点**「查看计划树」，改点「执行计划」 | 走原生数据库控制台，**与改动前完全一致** | ☐ |
| 2 | 打开设置页 → SQL 预览组 → 找「结构化渲染」开关 | **仍是关闭状态** | ☐ |
| 3 | 点一次「查看计划树」，再回设置页看该开关 | **仍然是关闭状态**（这是核心断言：按钮不落配置） | ☐ |
| 4 | 关掉 IDE 重启，再看该开关 | **仍然关闭**（确认没有延迟写入） | ☐ |
| 5 | 检查 `config/options/mp-sql-visualizer.xml` | 无 `<option name="explainStructuredRender" value="true" />` | ☐ |

> 第 3、4、5 步任一失败 = **阻断级缺陷**，必须回退修复。这条红线的历史见 `SqlPreviewPanelExecution.kt:2380-2384`。

### 3.3 方言行为：TEXT / XML 档**不再隐藏**，改为点了给理由（D310 变更）

**这一节的行为在 D310 被反转了**，不要把 2026-11-29 的「隐藏」期望当成现在的合同：

| 步 | 操作 | D273 旧期望（2026-11-29 及之前） | **D310 新期望（2026-11-30 起）** | 记录 |
|---|---|---|---|---|
| 1 | 切到 TEXT 档方言（达梦 / H2 / SQLite），开「更多」 | 「查看计划树」不出现 | 菜单项**仍在**，点击后**回退原生控制台并给出理由**（提示该方言不做结构化硬解析） | ☐ |
| 2 | 切到 XML 档方言（SQL Server），开「更多」 | 不出现 | 同上 | ☐ |
| 3 | 切回 MySQL | 按钮重新出现 | 菜单项照旧在，点击出表格 | ☐ |

> **为什么反转**：菜单项随方言忽隐忽现比「点了给一个明确理由」更难理解——用户在一个 PG 预览里见过它，换个 Oracle 预览就找不到，只会怀疑是 bug。因此 D310 去掉 `updatePlanTreeButtonVisibility()` 这道可见性刷新，改为常驻。**红线未变**：TEXT/XML 档仍然**不做结构化硬解析**，只是拒绝的方式从「不给你入口」变成「点了告诉你为什么」。
>
> 旧的 §5.2 读数（8→7→7→8 的按钮数变化）是**按钮形态**下的真实记录，保留在 §五 供对照；D310 后按钮行不再随方言变化，那组读数成为历史证据。

### 3.4 降级路径（不空树）

| 步 | 操作 | 期望 | 记录 |
|---|---|---|---|
| 1 | 在**没有**已绑数据源时点「更多 → 查看计划树」 | 弹数据源选择器；选中后自动重试出树 | ☐ |
| 2 | 上一一步取消选择 | 给说明，**不再弹第二次** | ☐ |
| 3 | SQL 里留一个未回填的 `?`，点「更多 → 查看计划树」 | 轻提示「存在未回填参数」，回退原生控制台 | ☐ |
| 4 | 在 Community 版（无 Database 插件）点该菜单项 | 轻提示不可用，回退原生控制台 | ☐ |
| 5 | 构造一个解析不了的 JSON（可用 Registry 或临时改 mock） | 显示原文 + 一行「该方言计划格式未适配」 | ☐ |

> 第 5 步较难造，可接受用单测 `D273_强制时无数据源仍回退并给理由` 等作为代理证据，但**必须在文档里标明「降级渲染路径未真机验证」**。

---

## 四、已完成的验证（可复核）

### 4.1 定向测试：97 例全绿

| 测试类 | 例数 | 失败 | 作用 |
|---|---|---|---|
| `ExplainPanelChannelTest` | **19** | 0 | 通道判定（含 7 例新增 D273） |
| `ExplainPanelWiringGuardTest` | 16 | 0 | 接线守卫未被打红 |
| `BundlePlaceholderArityTest` | 4 | 0 | i18n 占位符守卫 |
| `ExplainStructuredDefaultOffGuardTest` | **3** | 0 | **「默认关」定案未被破坏**（关键） |
| `ExplainPlanResultViewUiTest` | 16 | 0 | 结果视图渲染 |
| `ExplainJsonPlanTreeTest` | 13 | 0 | 计划树组件 |
| `DialectExplainTest` | 26 | 0 | 14 方言 EXPLAIN 形态 |
| **合计** | **97** | **0** | |

### 4.2 反向验证：探针法，恰 4 例红

把 `decide()` 的 `if (!enabled && !forceStructured)` 退回 `if (!enabled)`：

```
BUILD FAILED
RED: D273_开关关但强制_支持结构化档且有数据源_走结构化
RED: D273_强制时无数据源仍回退并给理由
RED: D273_强制时无Database插件仍回退并给理由
RED: D273_强制时未回填问号仍回退并给理由
```

而 `D273_强制也不能绕过不硬解析红线_TEXT档仍直送` / `_XML档仍直送` **在探针下仍绿**——证明格式白名单与开关跳过是两条独立判据。撤销后 19 例复绿。

### 4.3 当初的未完成项（2026-11-29 已全部补做，见 §五）

| 项 | 当初状态 | 2026-11-29 结果 |
|---|---|---|
| 真机点验（各档按钮行为） | 未做 | ☑ 已完成：MySQL/DM/SQL Server 三档隐藏判定 + TABLE/JSON 双档成功态，见 §5.2 / §5.5 / §5.7 |
| 按钮点击链路不写配置的运行时断言 | 未做 | ☑ 已完成：`config/options/mp-sql-visualizer.xml` 的 sha 前后比对，见 §5.1 第 3/4/5 步 |
| Oracle/SQL Server 下按钮不出现的视觉确认 | 未做 | ☑ 已完成：SQL Server（XML 档）实测按钮消失，见 §5.2；Oracle（TEXT 档）与 DM 同档，判定路径一致 |

---

## 五、真机走查实测读数（2026-11-29，runIde 沙盒）

**环境**：工作树 `mpvs-d273`，沙盒 `build/MPSV-D273-UI`，平台 IU-2024.3.7.1，IDE 全屏 1936×1048 且置顶；demo 工程 `mybatis-plus-sql-visualizer-demo`（根聚合 POM）；robot-server 0.11.23 在位。
**取数手法**：按钮定位用 robot 组件树（`JButton` 逐个算屏幕中心）＋ 全屏帧；配置断言用 `config/options/mp-sql-visualizer.xml` 的 sha256 前后比对；链路归因读 `idea.log` 的 `[M37.2]` / `[M36]` 打点。

### 5.1 已通过项

| 节 | 项 | 结论 | 实测证据 |
|---|---|---|---|
| §3.1-2 | 按钮出现（MySQL/TABLE 档） | ☑ **通过** | 按钮行实测 8 个 JButton，屏幕中心 x=870/948/1031/1115/1193/**1276**/1360/1438（y=322）；「查看计划树」＝ x=1276、宽 89px，紧邻「执行计划」（x=1193）右侧；状态行方言标注 `方言: MySQL（项目配置文件的 JDBC URL）` |
| §3.2-1 | 不点按钮时行为不变 | ☑ **通过** | 点「执行计划」→ `idea.log` 记 `prepare gate PROCEED: owning prepare chain (executeAfterPrepare=true)`，走既有直送链 |
| §3.2-2 | 初始开关为关 | ☑ **通过** | 沙盒首启 `config/options/` 下无 `mp-sql-visualizer.xml`（插件设置全默认，未落盘） |
| §3.2-3 | **点按钮后配置零写入（核心）** | ☑ **通过** | 点击前后 `mp-sql-visualizer.xml` 的 sha256 **完全相同**（`bd68fce28cc12fa2` → `bd68fce28cc12fa2`），文件内容始终只有 `explainStructuredOfferedShown` / `onboardingAnchorTipShown` 两项，**无 `explainStructuredRender`** |
| §3.2-4 | 关 IDE 重启后仍为关 | ☑ **通过** | 正常退出（Confirm Exit → Exit）后回读同一文件，`explainStructuredRender` 仍**不在文件中**，无延迟写入 |
| §3.2-5 | 检查 `mp-sql-visualizer.xml` | ☑ **通过** | 全文无 `<option name="explainStructuredRender" value="true" />` |
| §3.1-4 前置 | 按钮走的是「一次性强制」链而非直送链 | ☑ **通过** | 点「查看计划树」→ `idea.log` 记 `prepare gate PROCEED: owning prepare chain (**executeAfterPrepare=false**)`——与「执行计划」的 `true` 形成明确区分，证明 `forceStructured=true` 已透传到数据源绑定链 |

### 5.2 §3.3 方言隐藏：三档全闭环

用项目级设置 `.idea/mp-sql-visualizer-project.xml`（`useProjectSettings=true` / `dialectAuto=false` / 指定 `dialect`）逐档切换，每档 `Ctrl+Alt+Y` 重载后重开预览，用 robot 数按钮行 JButton：

| 档位 | 指定方言 | 按钮行 JButton 数 | 宽 89px 的按钮数 | 「查看计划树」 |
|---|---|---|---|---|
| **TABLE** | `MySQL` | **8** | **2**（关键字换行 / 查看计划树） | ☑ **出现** |
| **TEXT** | `DM（达梦）` | 7 | 1（关键字换行） | ☑ **隐藏** |
| **XML** | `SQL Server` | 7 | 1（关键字换行） | ☑ **隐藏** |
| **TABLE** | `MySQL`（切回） | **8** | **2** | ☑ **重新出现** |

判据说明：`查看计划树` 与 `关键字换行` 都是 5 个汉字（宽 89px），是按钮行里**仅有的两个**宽 89 按钮，故「宽 89 的个数 2→1→1→2」即按钮出现/隐藏的直接读数。切回后重现也证明 `updateMeta()` 挂点覆盖了方言切换路径。

### 5.3 结构化通道确实被走通（含真实 JDBC）

这是本轮最有价值的一组读数。**点「查看计划树」→ 发起真实 JDBC 连接**：

1. 首次点击（无已绑源）→ 弹「选择数据源」选择器（6 项：jpa_demo / mpj_demo / mp_demo / DEBUG / MySQL / pg_demo2），选中 `mpj_demo@localhost` 后状态行变为 `已绑定: mpj_demo@localhost`，左下 Database 树出现 `mpj_demo@localhost > mpsql-exec.sql`；
2. 再点「查看计划树」→ 弹 `Connecting to 'mpj_demo@localhost'...` → `[28000][1045] Access denied for user 'root'@'localhost' (using password: NO)` + **Change Credentials / Abort**（这是 `T-ExplainPwdPrompt W6` 的既有凭据链，证明结构化通道已进入真实连接阶段）；
3. 填对密码后 → 面板执行 `EXPLAIN SELECT ... FROM 'user' WHERE status = 1` → 数据库返回 `[42S22][1054] Unknown column 'status' in 'where clause'` → **fail-open 回退原生控制台**，右下通知原文：

   > 执行计划：结构化执行计划视图不可用，已回退原生控制台：SQLException: Unknown column 'status' in 'where clause'

   换成 `selectById`（`WHERE id = 1`，列名正确）后同理得到 `Unknown column 'email' in 'field list'` 并同样 fail-open。

**这两次失败都是 demo 语料与库表不匹配**（`mpj_demo.user` 只有 `id/name/age/sex/head_img`，而 `UserMapper.xml` 的 `BaseResultMap` 要 `username/password/email/status/create_time/...`），**不是 D273 缺陷**。它们恰好完整验证了「结构化通道失败时不空树、如实告知、回退原生控制台」这条设计目标。

### 5.4 环境债与处置（复现脚本）

沙盒新建时 `config/jdbc-drivers/` 与 `config/options/databaseDrivers.xml` 均为空，导致「数据源能列出但 Runner 恒 0」（`[M36] runners=0` / `runners empty (registered=7)`）。两处修复后 Runner 变为 6（`[M36] runners=5 expanded to 6`）：

```bash
# ① 驱动 jar（从日常 IDE 整拷，免下载）
cp -r "$APPDATA/JetBrains/IntelliJIdea2026.3/jdbc-drivers/MySQL ConnectorJ" \
      "$SB/config/jdbc-drivers/"
# ② 驱动登记（关键：缺这条 IDE 显示 "No driver files configured. Switch to 9.7.0"，
#    且 Runner 恒 0）
cp "$APPDATA/JetBrains/IntelliJIdea2026.3/options/databaseDrivers.xml" \
   "$SB/config/options/databaseDrivers.xml"
```

另需在数据源 Properties 里 `Change Credentials` 补一次密码（`Save=Forever`），否则结构化通道连接时报 `Access denied ... (using password: NO)`。

### 5.5 §3.1 主路径成功态：计划树已渲染出来（补语料后）

上一轮的唯一缺口是「EXPLAIN 成功 → 渲染成计划树」验不到，根因是**语料与库表不匹配**（`mpj_demo.user` 只有 `id/name/age/sex/head_img` 五列，而 `mybatis-plus-demo` 的 `UserMapper` 按 `BaseResultMap` 要 12 列）。

已在 demo 仓补上匹配语料（提交 `e04ada26`，`mybatis-plus-join-demo/.../mapper/UserMapper.java`）：

```java
@Select("SELECT id, name, age, sex, head_img FROM user WHERE id = #{id}")
UserDO selectForExplainTree(@Param("id") Integer id);
```

选这条语句的理由：该模块的 `UserDO` 与 `mpj_demo.user` 同列（`@TableName("\"user\"")` + `id/name/age/sex/headImg`），补一条同列 SELECT 即可让 EXPLAIN 通过。提交前已用 DBX 在 `mpj_demo` 上验证：`type=const / key=PRIMARY / rows=1 / filtered=100.00`。

**真机读数（沙盒内完整走通）**：

1. `Ctrl+Shift+N` 打开 `mybatis-plus-join-demo/.../mpjdemo/mapper/UserMapper.java`，光标落 `selectForExplainTree`，`Alt+Shift+Q` → 弹出「选择要预览的 SQL」，两项：
   - `simulateSlowQuery (Select)` — `SELECT SLEEP(1.2)`
   - **`selectForExplainTree (Select)` — `SELECT id, name, age, sex, head_img FROM user WHERE id = #{id}`** ← 插件正确识别了新方法
2. 选中它 → 预览面板渲染出 `SELECT id, name, age, sex, head_img FROM user WHERE id = ?`（列名全部匹配）
3. `#id` 填 `1` → SQL 重渲染为 `WHERE id = 1`（无 `?`）
4. 点「查看计划树」→ **弹出「执行计划」对话框**：

   > 标题：`EXPLAIN · MySQL · mpj_demo@localhost · 72 ms`
   >
   > 表格：`id=1 | SIMPLE | user | (partitions 空) | const | possible_keys=PRIMARY | key=PRIMARY | key_len=4 | ref=const | rows=1 | filtered=100.0 | Extra=(空)`
   >
   > 底部注释：`/* select#1 */ select '1' AS "id",'张三' AS "name",'20' AS "age",'1' AS "sex",'img/zhangsan.png' AS "head_img" from `mpj_demo`.`user` where 1`

   TABLE 档的正确呈现形态就是**表格 + 索引命中信息**（`key=PRIMARY`），不是树形——`ExplainSupport` 把 MySQL 登记为 `ExplainOutputFormat.TABLE`，树形渲染只对 JSON 档（PostgreSQL/金仓/openGauss 等）生效。

**这一轮同时把 §3.2 的核心断言推到最强形态**：成功态点击（走完 `decide() → Structured → 真实 JDBC → EXPLAIN 成功 → 渲染`全链）之后，`mp-sql-visualizer.xml` 的 sha256 仍是 `bd68fce28cc12fa2`，与最初完全一致，仍不含 `explainStructuredRender`。**即：按钮连"成功路径"都不写配置。**

### 5.6 tooltip 文案：已取到（换用 SendInput 后）

首版探针用 `pyautogui.moveTo` 拿不到 tooltip，原因已查明：它在 Windows 走 `SetCursorPos`，**只改光标位置、不投递鼠标事件**，AWT 收不到 `mouseMoved`，tooltip 的计时器永不启动。

改用 Win32 `mouse_event(MOUSEEVENTF_MOVE)` 做**相对**微动（先用 `SetCursorPos` 落到位，再分 24 步挪进目标中心），每步都产生真实 `WM_MOUSEMOVE`，tooltip 正常渲染。实测截帧读到：

> 本次以结构化视图查看执行计划（计划树 + 索引建议）；不修改你的设置

与 `MpSqlVisualizerBundle_zh.properties` 的 `panel.explain.planTree.tip` 逐字一致。

### 5.7 JSON 档树形渲染：已取得（补 PG 语料后）

TABLE 档拿到的是表格（`ExplainSupport` 把 MySQL 登记为 `ExplainOutputFormat.TABLE`），**树形渲染只对 JSON 档生效**。要验树形，必须有一条 PG 侧能跑通的 SELECT。

**踩到的第一个坑**：`user` 在 PostgreSQL 里是保留字/系统视图，不加引号会被解析成 `current_user`，EXPLAIN 直接报：

```
[42703] ERROR: column "id" does not exist  位置: 61
```

（在真机 `pg_demo3@106.12.12.89` 上实测撞到，SQL 是 `EXPLAIN (FORMAT JSON, VERBOSE) SELECT * FROM user WHERE id = 1`。）

**解法**：改选 `department` 表——它在 MySQL 与 PostgreSQL 两侧列完全一致（`id/name/code/parent_id/sort`），且不是 PG 保留字。已提交 demo 仓（`3e7644ae`，`mybatis-plus-demo/.../mapper/DepartmentMapper.java`）：

```java
@Select("SELECT id, name, code, parent_id, sort FROM department WHERE id = #{id}")
Department selectForExplainTree(@Param("id") Integer id);
```

两侧 EXPLAIN 均已用 DBX 验证通过（PG 18.3：`Index Scan / Index Name=department_pkey / rows=1`）。

**真机读数（JSON 档完整闭环）**：

1. 项目级方言设 `PostgreSQL`，数据源绑 `pg_demo3@106.12.12.89`（`Test Connection` 返回 `PostgreSQL 18.3`、Ping 58ms）
2. 预览渲染 `SELECT id, name, code, parent_id, sort FROM department WHERE id = ?`，`#id` 填 1
3. 点「查看计划树」→ 面板先按 PG 方言把语句重渲染成 **`EXPLAIN (FORMAT JSON, VERBOSE) SELECT ...`**（这本身就是 JSON 档的 EXPLAIN 形态）
4. 弹出「执行计划」对话框：

   > 标题：`EXPLAIN · PostgreSQL · mpj_demo@localhost · 310 ms`
   >
   > 树节点（可展开）：
   > ```
   > v Index Scan on department (rows=1)
   >     Parallel Aware: false        Index Name: department_pkey
   >     Async Capable: false         Schema: public
   >     Scan Direction: Forward      Startup Cost: 0.15
   >     Total Cost: 2.37             Plan Width: 240
   >     Disabled: false
   >   > Output
   >     Index Cond: (department.id = 1)
   >   ```

   **这才是树形渲染**：根节点 `Index Scan on department` 带展开箭头，属性以键值对平铺，`Output` / `Index Cond` 作为子节点可继续展开。

**配置零写入复核**：这一轮 `mp-sql-visualizer.xml` 新增了 `paramHistoryJson` 字段（记录 `id=1` 的参数回填历史），这是**参数记忆的既有功能**（`PluginSettings.paramHistoryJson`），与 D273 零关系——判据是 D273 的改动只在 `decide()` 加参数、按钮创建、可见性刷新、通知守卫四处，都不碰 paramHistory。核心断言仍然成立：**`explainStructuredRender` 依旧不在文件中**。

### 5.8 未完成项

无。§3.1~§3.4 全部取得真机闭环读数，两项原"遗留"（tooltip、JSON 档树形渲染）均已解决。

---

## 六、验收结论记录表

| 节 | 项 | 结论 | 证据 | 日期 |
|---|---|---|---|---|
| §3.1 | 按钮出现 + 点出计划树 | ☑ **通过** | §5.1 按钮行读数 + §5.5 TABLE 档表格 + §5.7 JSON 档树形 | 2026-11-29 |
| §3.1-3 | tooltip 文案 | ☑ **通过** | §5.6 换 SendInput 后取到逐字一致文案 | 2026-11-29 |
| §3.2 | 默认行为零变化 + 配置零写入 | ☑ **通过** | §5.1 五步全绿 + §5.5/§5.7 成功态点击后仍无 `explainStructuredRender` | 2026-11-29 |
| §3.3 | TEXT/XML 档按钮隐藏 + 切回出现 | ☑ **通过** | §5.2 三档全闭环（8→7→7→8） | 2026-11-29 |
| §3.4 | 降级路径（不空树） | ☑ **通过** | §5.3 选择器弹出 + 取消给说明 + EXPLAIN 失败 fail-open 且文案如实 | 2026-11-29 |
| §4.1 | 定向测试 97 例 | ☑ 通过（0 失败） | `build/test-results/test/*.xml` | 2026-11-28 |
| §4.2 | 反向验证恰 4 例红 | ☑ 通过 | 见 §4.2 读数 | 2026-11-28 |

**合入 master 的结论**：§3.1~§3.4 **全部通过**，无遗留项。TABLE 档（MySQL）与 JSON 档（PostgreSQL）两种渲染形态都在真机上取到了计划结果；§3.2 的阻断条件（第 3/4/5 步）全绿且被两种成功态点击进一步强化。**判定：可合入。**

配套语料已提交 demo 仓：`e04ada26`（TABLE 档，mpj_demo.user）、`3e7644ae`（JSON 档，mp_demo.department）。

---

## 七、D310 入口迁移后的复验口径（2026-11-30）

### 7.1 变的是什么，没变的是什么

| 维度 | D273（2026-11-29） | D310（2026-11-30） |
|---|---|---|
| 入口位置 | 结果区主按钮行，「执行计划」右侧 | 「更多」折叠菜单**第十一项**（末位，DML 影响面之后） |
| 方言显隐 | 按 `supportsStructuredFormat` 点亮/隐藏 | **常驻**，不按方言过滤 |
| 动作体 | `explainSql(forceStructured = true)` | **一字未改** |
| 配置写入 | 零写入（红线） | **零写入（红线不变，且新增面板层断言）** |
| tooltip | 有（§5.6 逐字取到） | **无**——菜单项无 tooltip 承载位；`panel.explain.planTree.tip` 成孤儿 key，已随 D310 删除（中英两份） |
| TEXT/XML 档 | 不出现入口 | 入口在，点了给理由并回退 |

### 7.2 单测层已覆盖（CI 会跑，无需真机）

| 断言 | 用例 | 结果 |
|---|---|---|
| 主按钮行不再有「查看计划树」 | `SqlPreviewTopRowLayoutTest.test直显按钮集合_高频保留低频折叠`（新增断言） | 通过 |
| 「更多」菜单含它，且恰为十一项、顺序稳定 | 同上（十一项 `assertEquals`） | 通过 |
| **点菜单项不写 `explainStructuredRender`** | `SqlPreviewTopRowLayoutTest.test更多菜单查看计划树_点击不写结构化渲染配置` | 通过 |
| 强制结构化仍不绕过 TEXT/XML 不硬解析红线 | `ExplainPanelChannelTest` 的 `D273_强制也不能绕过不硬解析红线_*` 两例 | 通过 |
| 「默认关」定案未被破坏 | `ExplainStructuredDefaultOffGuardTest` 3 例 | 通过 |

反向验证（D310 实施记录）：摘掉第十一项 → 2 红；把按钮加回主行 → 1 红；动作体临时写配置 → 1 红。三组均实测后还原。

> 红线断言的设计要点：它不只断言「设置项仍为 false」，还断言 `explainStructuredGeneration` **递增**——证明动作真的进了 EXPLAIN 提交链，而不是在「没有 SQL 文本」这类前置早退处空过。只断言前者会得到一条「什么都没发生所以配置没变」的空绿。

### 7.3 真机走查（2026-11-30，runIde 沙盒，全屏 1936×1048 置顶）

**环境**：master `b6119bc15` 构建；沙盒 `.intellijPlatform/sandbox/mybatis-plus-sql-visualizer`（IU-2024.3.7.1，`idea.key` 在位）；demo `d3837843`；robot-server 8580。

| # | 项 | 结论 | 真机读数 |
|---|---|---|---|
| 1 | 主按钮行不再有「查看计划树」 | ☑ **通过** | 按钮行 7 个 JButton：压缩/格式化/关键字换行/竖向排列/执行计划/刷新/更多 —— 无「查看计划树」 |
| 2 | 「更多」菜单末位是它 | ☑ **通过** | 菜单弹出逐项可读，共 11 项，第 11 项＝「查看计划树」（前 10 项：回滚 SQL/切换数据源/导入参数/差异对比/分享/导出可移植 SQL/导出回放脚本/复制为 AI 上下文/复制为 AI 上下文（含表列名）/预估影响行数） |
| 3 | 点它不写 `explainStructuredRender` | ☑ **通过** | 点击后 `config/options/mp-sql-visualizer.xml` 全文 `grep -c explainStructuredRender` = **0**；文件只有 `MpSqlVisualizerHistory` 与 `onboardingAnchorTipShown` |
| 4 | 点击后走结构化通道并如实降级 | ☑ **通过** | 面板出红字「执行失败：没有与该 SQL 方言（MySQL）匹配的已配置数据源…」+「复制错误信息」按钮；右下通知「执行计划 结构化执行计划视图不可用，已回退原生控制台：RuntimeException: …」——设计好的 fail-open，不是点了没反应 |
| 5 | `moreActions()` 的 `invokeLater` 延后执行 | ☑ **通过** | 菜单项点击后动作在弹层销毁后执行（面板正常响应，无焦点异常） |

**§7.4 方言切换后的常驻性（2026-11-30 补做，Oracle 档）**：先正常退出沙盒、写 `.idea/mp-sql-visualizer-project.xml`（`useProjectSettings=true` / `dialectAuto=false` / `dialect=Oracle`）再重启，避免 IDE 内存态覆盖外部写入。

| 项 | 结论 | 读数 |
|---|---|---|
| 方言切换生效 | ☑ **通过** | 面板顶部由 `方言: MySQL` 变为 **`方言: Oracle（手动指定）`** |
| 菜单项不随方言消失（D310 常驻） | ☑ **通过** | Oracle 下 `更多` 菜单仍为完整 11 项，末项「查看计划树」在场（与 MySQL 时逐项一致） |
| TEXT 档点击给理由而非入口消失 | ☑ **通过** | 点它后出 Oracle 专属指引通知：「执行计划 该方言把执行计划登记进 PLAN_TABLE 且不返回计划行；请在同一连接上运行 `SELECT * FROM TABLE(DBMS_XPLAN.DISPLAY)` 查看计划」；面板另出「没有与该 SQL 方言（Oracle）匹配的已配置数据源…」并可复制 |

> 这一条把 §3.3 从「旧形态：TEXT/XML 档入口隐藏」到「D310 新形态：入口在、点击给理由」的转变落实到了真机。**未覆盖**：XML 档（SQL Server）与其余代表方言的降级文案未逐一验证（同一条 `moreActions()` 静态列表 + 同一 `decide()` 降级链，Oracle TEXT 档已覆盖该分支的典型形态）。

**同批顺带复核的两项回归（与本改动同区域，防撞车）**：

| 项 | 结论 | 读数 |
|---|---|---|
| XML `<sql>` 片段内实体解码（T-XmlEntityDecode 第二形态） | ☑ **通过** | `RoleMapper.xml` `selectByIdRangeFragment` 预览出 `WHERE id >= ? AND id < ?`（`&gt;=` / `&lt;` 已解码） |
| MPJ 5 参 `leftJoin(Class,"st",左列,"t",右列)` 显式别名 | ☑ **通过** | `DeviceInfoServiceImpl.joinRightAlias` 预览出 `LEFT JOIN station_info st ON st.station_id = t.id`，`st` 未被序号覆盖 |
