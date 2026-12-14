# T-EmbeddedShellParentUnresolved 验收文档：空壳 `@Embeddable` 父链断链护栏（类型在、父类不可解析）

- **提交**：`1c6ff8066`（master，已推 GitHub + Gitee）
- **计划册**：`docs/开发计划/20261204-0910-T-EmbeddedShellParentUnresolved-父类不可解析一格并集-开发计划.md`
- **前序**：`docs/开发计划/20261203-1030-T-EmbeddedShellParent-空壳嵌入类字段在父类时展平失效-开发计划.md`（本券是它的补轮）
- **性质**：**纯测试护栏增量，零产品代码改动**。本文档给出已完成的非 GUI 端到端读数（§二）与人工 UI 走查脚本（§三）。

---

## 一、这次交付的是什么（先把范围钉死）

**只做了一件事**：给 `EmbeddedShellParentTest` 补第 3 格 `test3_父类不可解析但类型在_4列且降级点名父类`。

它钉住的断点与既有第 2 格**不同**：

| 格 | 断在哪 | 夹具形态 | 产物 |
|---|---|---|---|
| 第 1 格 | 不断 | 空壳 `@Embeddable` + 父类在工程内 | 6 列、无 warning |
| 第 2 格 | `field.type.resolve() == null` | `WmsMoveTool` 类型**整个不落** | 4 列 + 降级可见 |
| **第 3 格（新）** | 类型在、它的 `@MappedSuperclass` 父类不落 | `WmsMoveTool` 落盘，`AbstractWmsMoveTool` 不落 | 4 列 + 降级点名父类 |

**明确不在本券范围**：

- 不改 `JpaAliasTableResolver` / `JpaEntityResolver` 任何产品代码；
- 不把断链时的 WHERE 渲染从「推断列名」改成「保留原路径」——那会推翻 UI-1203-04 的 P0-B 契约（`Resolved.NamingGuess`：条件不许消失，列名存疑进 warning）；
- 不并入 `t-shell-embed` 的另外 3 格（工程内父链 / 跨模块 / 字段直写），它们在 master 上本来就是 6 列，属重复锚点。

**用户可感的变化：无。** 这一格是防回退护栏，不是新功能。真正的可感行为（4 列 + ⚠ 横幅）在 `2026.12.3` 就已随 `3606cf26e` 交付。

---

## 二、非 GUI 端到端验证（已执行，2026-12-04 15:30–15:42）

### 2.1 定向用例

| 项 | 读数 |
|---|---|
| 命令 | `./gradlew test --tests "…psi.jpa.EmbeddedShellParentTest"` |
| 结果 | **3 / 0 / 0 / 0**（3 例、0 跳过、0 失败、0 错误），`BUILD SUCCESSFUL in 51s` |

### 2.2 相关包全回归

| 项 | 读数 |
|---|---|
| 范围 | `cn.song.mybatisplus.visualizer.psi.jpa.*` + `cn.song.mybatisplus.visualizer.converter.jpa.*` |
| 结果 | **65 类 / 960 例 / 0 跳过 / 0 失败 / 0 错误**，`BUILD SUCCESSFUL in 5m 49s` |

### 2.3 反向验证（仓库纪律：测试改动必须有「故意改坏必须红」）

| 步骤 | 动作 | 读数 |
|---|---|---|
| ① | 从 `JpaEntityResolver.degradations` 里摘掉 `flattenTrace.degradations` | **3 例 2 红**（`test2` / `test3` 恰红，`test1` 仍绿） |
| ② | `git checkout` 还原产品代码后复跑 | 回到 **3 / 0 / 0 / 0** |

### 2.4 端到端链路读数（PSI → 解析 → 渲染 → `PreviewResult`）

夹具：`WmsMoveTool` / `WmsInventoryQty` 为 `@Embeddable` 空壳（落盘），其 `@MappedSuperclass` 父类 `AbstractWmsMoveTool` / `AbstractWmsInventoryQty` **不落盘**；HQL 取报障原文。全链走 `SqlPreviewService.previewHql(call)`，与面板同一条路径。

```
COLUMNS = [id, warehouse_id, move_tool, qty]

D: 嵌入字段 WmsInventory.moveTool（类型 …WmsMoveTool）展平失败：父类 AbstractWmsMoveTool 不可解析
   （依赖 jar 不在模块 classpath 或源码缺失），父类上的字段拿不到；已降级为单列 move_tool，
   列可能不全——请检查该类型所在依赖是否在模块 classpath
D: 嵌入字段 WmsInventory.qty（类型 …WmsInventoryQty）展平失败：父类 AbstractWmsInventoryQty 不可解析
   （…同上…）；已降级为单列 qty，列可能不全——请检查…

SQL = SELECT inv.id, inv.warehouse_id, inv.move_tool, inv.qty
      FROM WMS_INVENTORY inv
      WHERE inv.box_no = ? AND inv.base_qty > 0 AND inv.warehouse_id = ?

WARNING = （上述两条降级）
          + 列名存疑: inv.moveTool.boxNo → box_no —— 嵌入列元数据缺失，已按命名档 NONE 渲染，执行前请核对真实列名
          + 列名存疑: inv.qty.baseQty → base_qty —— 同上
WARNING_HAS_NEWLINE = true
```

证据文件：`.local/probe-warning.txt`（探针跑完即删，只留这份输出）。

**结论**：三条机器可读结论全部成立 —— ① 列清单是 4 列降级单列；② 降级点名了两个**父类**；③ 条件没消失（渲染成 `inv.box_no` 并附「列名存疑」）。

### 2.5 ⚠ 观察项（UI 侧，需人工目视确认）

`PreviewResult.warning` 是**多行字符串**（本例 4 行）。面板侧 `SqlPreviewPanelResultView.updateMeta` 用
`val warningLine = "   ⚠ $it"` 拼成一行文本（`SqlPreviewPanelResultView.kt:890` 附近），而
`mergePreviewWarnings` 只按 `；` 合并多个来源、**不拆内部换行**。

⇒ 面板那一行可能把 4 条提示挤成一条长文本（或被宽度预算截断）。这是 UI-1203-03 起的既有形态，不是本券引入，但**属于 §三 走查的重点观察项**：横幅是否可读、点名父类那句是否被截掉。

### 2.6 CI 侧

| 运行 | 触发 | 结果 |
|---|---|---|
| [47242193989](https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/actions/runs/47242193989) | 手动 `mode=tests` | success（build + test(1–5) + test(fast)） |
| [47242255550](https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/actions/runs/47242255550) | push 到 master（事件延迟约 7 分钟才创建） | success（test(1–5) + fast(1/2) + nightly-nudge，8 job 全绿） |

未跑：`verify` / `verifyplugin` / `marketplace` / `registry` —— 本轮无产品代码、无构建配置改动，按 `T-ReleaseChecklist` 的「零代码改动复用」判据不需要。

---

## 三、UI 验收路径（人工，约 5 分钟）

| 入口 | 触发 | 语义 |
|---|---|---|
| 行号槽 gutter 图标 | 方法名行 / 调用行左侧的 `<>` 图标 | 预览该方法的 SQL（自定义 DAO HQL 由 `CustomDaoHqlGutterLineMarkerProvider` 认领） |
| 右键 →「Convert To SQL」（`Alt+Shift+Ctrl+C`） | 光标在 HQL 字符串或 `commonDao.findByQuery(...)` 调用内 | **光标处预览**（`tryHqlFallback`） |
| `Alt+Shift+P` | 任意位置 | 打开**工作台**（读剪贴板，不读光标）——不是光标预览入口 |

**「demo 语料的 `findByQuery` 形态由 gutter 图标认领；若图标不出现，先检查文件是否可编译。」**

⚠ **但别把「图标在」当成「语料健康」**——2026-12-05 实测（`DemoCodeNamingReproAnchorTest` 反向验证）把 `WmsShellQueryService.java` 第 20 行断成两截后，IntelliJ 的**容错解析器仍能造出 `PsiMethod`**，图标读数**依旧是 1 枚**。也就是说：语法损坏时肉眼可见的入口可能还在，坏的可能是产物与后续解析。所以锚点门禁设了**两道门**——图标数门（`getLineMarkerInfo`）+ 语法健康门（`PsiErrorElement` 计数，断行时读到 4 处）。人工排查时同样要两步：先数图标，再看编辑器有没有报红。

### 路径 A：真实报障工程（推荐，最贴近用户现场）

工程 `jiepu-wms-mini`，文件 `DefaultWmsInventoryPlusManager`，方法 `findInvByBoxNo`。

| # | 操作 | 期望 |
|---|---|---|
| A1 | 打开该方法，触发预览 | 面板正常打开，无异常弹窗 |
| A2 | 看结果区 meta 行 | 出现 **`⚠ `** 开头的提示，文案里点名 **`AbstractWmsMoveTool`** 与 **`AbstractWmsInventoryQty`**，并出现 **「列名存疑」** 字样 |
| A3 | 看生成的 SQL 列清单 | `inv.id, inv.warehouse_id, inv.move_tool, inv.qty`（4 列，两个嵌入组各降级成一列） |
| A4 | 看 WHERE | `inv.box_no = ?` 与 `inv.base_qty > 0` —— **条件没消失**（这是 UI-1203-04 的核心红线） |
| A5 | 观察 §2.5 的观察项 | 4 条提示是否可读；点名父类那句有没有被截断 |

判定：A2/A3/A4 全部符合 → **通过**。任一条不符 → 记下实际文案与截图，回来定位。

### 路径 B：无真实工程时的 demo 改造（可逆，5 步）

工程：`F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo/code-naming-embedded-demo`
目标文件目录：`src/main/java/cn/song/codenaming/entity/`
预览入口：`src/main/java/cn/song/codenaming/dao/WmsQueryService.java#findAvailableInventory`

| # | 操作 | 期望 |
|---|---|---|
| B1 | 新建 `AbstractWmsMoveTool.java`（`@MappedSuperclass`，把 `WmsMoveTool.palletNo` 移上去） | — |
| B2 | 把 `WmsMoveTool.java` 改成空壳：`public class WmsMoveTool extends AbstractWmsMoveTool {}`（保留 `@Embeddable`） | — |
| B3 | 预览 `findAvailableInventory` | **父类在工程内** → 列含 `move_tool_pallet_no`，**无** ⚠ 横幅 |
| B4 | 把 `AbstractWmsMoveTool.java` 改名成 `AbstractWmsMoveTool.java.bak`（模拟父类不可解析） | **父类断** → 列变成 `move_tool` 单列 + ⚠ 横幅点名 `AbstractWmsMoveTool` |
| B5 | 还原 B1/B2/B4 的改动（`git checkout` demo 仓） | 回到原始 6 列、无横幅 |

判定：B3 与 B4 的对照成立（6 列无横幅 ↔ 4 列有横幅且点名父类）→ **通过**。

> 备注：demo 的 `WmsInventoryQty` 同理，可只改 `WmsMoveTool` 一侧，够证明断链可见性即可。

---

## 四、机器能验 / 机器不能验的边界

| 能力 | 能否机器验证 | 依据 |
|---|---|---|
| 列清单、`degradations`、`warning` 文本 | ✅ 能 | §2.1–2.4，断言直断 `TableInfo` 与 `PreviewResult` |
| 「条件不消失」红线 | ✅ 能 | `test2`/`test3` 的 `inv.box_no \|\| moveTool.boxNo` 断言 |
| 降级丢失时必红 | ✅ 能 | §2.3 反向验证（3 例 2 红） |
| 面板横幅**实际渲染效果**（换行/截断/可读性） | ❌ 不能 | `updateMeta` 是 `SqlPreviewPanel` 的 internal 扩展，无纯函数入口；需人工走查（§2.5、A5） |
| 真实工程 jar 依赖缺失时的表现 | ❌ 不能 | 夹具是「文件不落盘」模拟，真 jar 缺失的 `superClass == null` 路径由 `JpaJarEmbeddedPreviewChainTest` / `EmbeddedValueObjectInJarTest` 覆盖，本轮未扩 |

---

## 五、遗留与建议

1. **`mergePreviewWarnings` 无单测**（`grep` 全仓 0 命中）。它负责把多来源 warning 按 `；` 合并，是面板唯一入口，建议后续补一个纯函数级用例（含「内部换行不拆」的现状断言）。
2. **多行 warning 的渲染**：若 A5 走查确认被挤成一行，可单独立券（把 4 条提示拆成 meta 行下方的多行提示区），不要在本次扩面。
3. `t-shell-embed` 的另外 3 格保留在 tag `archive/t-shell-embed-20261203`，将来若要跨模块父链的回归锚点，可从 tag 取回（但需先证明反向能红）。

---

## 六、变更记录

- 2026-12-04 15:45 出文档：定向 3/0、回归 65 类 960 例全绿、反向 2 红、端到端探针读数入账；UI 走查待用户执行。
- 2026-12-05 08:45 修正 §三 入口清单：`Alt+Shift+P` 是工作台入口（不读光标），光标处预览走右键「Convert To SQL」/ `Alt+Shift+Ctrl+C`；并补「语法损坏会导致全套入口静默」的排查提示（来源：T-DemoPreviewAnchorGuard 核实）。
