# T-CopySqlDisplayMode：SQL 日志「复制 SQL」是否应跟随「SQL 显示模式」设置

- **立项日**：2026-12-14 12:00（Asia/Shanghai）
- **基线**：master `8887fdb69`
- **分支**：`lane/feedback-20261214-plans`（本册只立项，未实施）
- **来源**：站内需求池 **FR-0054**（功能需求，提交人 `javalover123`，IDE 2026.2，插件 v2026.12.11，提交时间 2026-12-14 10:17 Asia/Shanghai）
- **原话**（标题与正文同）：`SQL Log 页面，选择多条 SQL，右键 "复制 SQL"，复制的SQL 跟随 "SQL 显示模式" 设置`

## 一、结论

**成立，但定性是「功能缺失」而不是「回归」，而且现状是当年写进设计文档的刻意决定。**

- 单条复制与多条复制**行为一致**（都输出原始 SQL），不存在「单条跟随、多条不跟随」的回归形态。
- `docs/开发计划/20260908-1135-SQL列表三种显示模式-开发计划.md:21` 明写：「**复制链路不受影响**：Ctrl+C 走 `SqlEntryList.itemToText`（纯 `restoredSql`）、tooltip 也是 `restoredSql`——显示模式只影响视觉。」`:72` 再强调「Ctrl+C 复制的仍是纯 SQL」。
- `docs/变更记录/发行-2026-09.md:387`（2026.9.10 发行说明）对外承诺过同一句话。

⇒ 本条实质是**推翻既有设计意图的需求变更**，验收口径应为「新增能力」，回帖别写成「修 bug」。

## 二、现状取证

### 2.1 复制链：唯一真源，恒原始 SQL

```kotlin
// log/LogEntryFiltering.kt:110-111
internal fun batchCopySql(entries: List<LogSqlEntry>): String =
    entries.joinToString("\n") { withTerminator(it.restoredSql) }
// withTerminator (:94-95) 只补分号：为空或已以 ; 结尾则原样
```

| 入口 | 位置 | 产物 |
|---|---|---|
| 日志 tab 右键「复制 SQL」 | `SqlLogPanelActions.kt:177/187` → `SqlLogPanel.kt:2637/2643` | `batchCopySql` |
| 历史 tab 右键「复制 SQL」 | `HistorySqlLogPanel.kt:935/1093-1100` | 同一函数 |
| Ctrl+C（列表内置） | `TextCopyList.itemToText` → `LogEntryFiltering.kt:146-151` `SqlEntryList.textFor` | `withTerminator(restoredSql)`，与右键逐字节同构 |
| 最近执行记录弹框 | `RecentExecutionsDialog.kt:86` 复用 `SqlEntryList` | 同上；但它的「复制」按钮是编辑器文本 `SqlFormatter.format(...)`（`:256-258`，自称「所见即复制」）⇒ **同一弹框内三条复制路径三种口径** |

### 2.2 显示模式：两层渲染，复制一层都没复用

- 设置项 `log.list.displayMode`（`MpSqlVisualizerBundle.properties:1143-1147`），三档 `SINGLE_LINE / KEYWORD_WRAP / FORMATTED`，**默认 KEYWORD_WRAP**（`DEFAULT_LOG_LIST_DISPLAY_MODE`）。
- 模型字段 `PluginSettings.kt:502 logListSqlDisplayMode`，读取器 `:853-855 sqlListDisplayMode()`（非法值回落 KEYWORD_WRAP）。
- 渲染两层：`SqlListFragmentRenderer.kt:21-25 prepareSqlForList(sql, mode)`（纯文本变换）+ `:56-65 displaySqlForList(entry, mode, masked)`（取源：SINGLE_LINE 取 160 字摘要，另两档取全文，KEYWORD_WRAP 另有 4096 字预算）。

### 2.3 探针读数（detached worktree @ `8887fdb69`，2 例 0 失败，跑完已删树）

样例 `select id,name from t_user where id = 10 and status = 1 order by id desc`：

```
mode=SINGLE_LINE   copy = select id,name from t_user where id = 10 and status = 1 order by id desc;
mode=KEYWORD_WRAP  copy = 与上一行逐字节相同        （prepareSqlForList 则变多行 + 关键字大写）
mode=FORMATTED     copy = 与上一行逐字节相同        （prepareSqlForList 则多行 + 逐列换行）
batchCopySql identical across 3 modes = true
长 SQL 探针：displaySqlForList(len=161，以 … 结尾) / prepareSqlForList(len=423 全文)
```

⇒ 三档切换，复制产物**逐字节不变**；`displaySqlForList` 会截断，**不能**拿来复制。

## 三、方案

### 方案 A（推荐，最小、零默认行为变更）：新增「复制 SQL（按显示模式）」菜单项

1. `LogEntryFiltering.kt` 新增重载，**旧签名不动**（既有调用与既有测试零改动）：
   ```kotlin
   internal fun batchCopySql(entries: List<LogSqlEntry>, mode: SqlListDisplayMode): String =
       entries.joinToString("\n") { prepareSqlForList(withTerminator(it.restoredSql), mode) }
   ```
2. `SqlLogPanelActions.kt:187` 与 `HistorySqlLogPanel.kt:935` 各追加一个菜单项；bundle 新增 `log.panel.copyByDisplayMode` / `log.history.copyByDisplayMode`（中英各 2 条）。
3. Ctrl+C **不改**（保持 T-ListPreviewCopy 立的「两条入口产物一致」契约）。

### 方案 B（若产品坚持「跟随设置」语义）：加设置开关，默认关

`PluginSettings.copySqlFollowDisplayMode: Boolean = false` + 设置页复选框 + 4 条 bundle 键 + `SettingsIO` 导出/导入 + 搜索索引登记 + 复选框总数台账更新（仓库有 24→25 先例）。成本明显高于 A，收益只是少一个菜单项。

## 四、风险（必须写进回帖，别让用户以为改了没副作用）

- **默认档陷阱**：`DEFAULT_LOG_LIST_DISPLAY_MODE = KEYWORD_WRAP`。若按字面「复制恒跟随设置」直接改 `batchCopySql` / `textFor`，**全体用户默认配置下的复制产物会立刻变成多行 + 关键字大写**。这是 A 案不改默认的唯一理由。
- **换行必然发生**：SQL 控制台/mysql CLI/psql/Navicat 粘多行仍可执行（`;` 由 `withTerminator` 保留，多选时逐条收尾）；但 `mysql -e "…"`、`sh -c` 内联、Web SQL 单行输入框、Excel 单元格、工单单行字段会真的坏掉。
- **文本不再等价**：FORMATTED/KEYWORD_WRAP 会关键字大写、规范化空白、注释挪行（`SqlFormatter.kt:227-234/391-398`）。探针实测 `WHERE id = 10  AND status = 1`（双空格）、`ORDER BY id DESC ;`（分号前多空格）⇒ 复制结果不再与被执行的 SQL 逐字节相同，对「贴 issue / 对日志 / 做 diff」的用户是负收益。
- **脱敏口径**：现有复制取 `restoredSql` **未脱敏**（`displayMaskEnabled` 只作用于屏幕）。改渲染时**不要**顺手带上 `DisplayMasker`，否则复制出 `***` 不可执行。

## 五、待拍板

| # | 决策点 | 建议 |
|---|---|---|
| E1 | 方案 A（显式菜单项）还是方案 B（开关默认关） | A。交付能力，不动默认语义 |
| E2 | Ctrl+C 是否也跟随显示模式 | 不改。保持两条入口一致 |
| E3 | 是否顺带统一 `RecentExecutionsDialog` 的三条复制口径 | 单独立项，别塞进本册（写集不同） |
| E4 | 严重度 | **4 低**（无功能失效、无数据损失、有低成本绕行）；若对外承诺「设置项一致性」可上调 **3 中** |

## 六、验收口径

- **E1**：三档下 `batchCopySql(entries, mode)` 产物各不相同，且 `SINGLE_LINE` 档等于 `restoredSql + ";"` 全文（**不得截断**，防误用 `displaySqlForList`）。
- **E2**：旧签名 `batchCopySql(entries)` 产物**逐字节不变**（守住 A 案的「旧入口不动」契约）。
- **E3**：多选格式化后逐条分号收尾、条数可辨。
- **E4**：Ctrl+C 与右键旧入口产物仍逐字节一致。
- **反向探针**：① 把新菜单项接回旧 `batchCopySql` ⇒ E1 恰红；② 把 `SINGLE_LINE` 档换成 `displaySqlForList` ⇒ E1 因截断恰红。

## 七、影响面

- 扩展 `src/test/kotlin/.../log/SqlLogListCopyTest.kt`（已有 `batchCopySql` 用例，最省事的落点）；新增 `SqlLogCopyDisplayModeTest`（`BasePlatformTestCase`）。
- 若走 B 案：`PluginSettingsPanelBindingTest`（复选框 apply/reset）、`SettingsPanelSearchableGuardTest`（搜索索引）、导出导入往返类。

## 八、不在范围

- 显示模式本身的渲染（`SqlListFragmentRenderer`）；
- 预览面板的「复制可执行 SQL」（`CopyExecutableSqlAction.kt`，与列表显示模式无关）；
- 脱敏链。

## 九、实施记录（2026-12-14 14:05，集成分支）

**车道**：`lane/fr54-copy-mode`，单提交 `6ac683198`，`--no-ff` 合入，零冲突。

- `LogEntryFiltering.kt:126` 新增 `batchCopySql(entries, mode)`；**旧签名 `:110` 一字未改**。
- 日志页 `SqlLogPanelActions.kt:191`、历史页 `HistorySqlLogPanel.kt:938/:1111` 各接一个「复制 SQL（按显示模式）」，动作在 `SqlLogPanel.kt:2654`。
- bundle 新增 `log.panel.copyByDisplayMode` / `log.history.copyByDisplayMode`（中英成对，`BundleParityGuardTest` 绿）。
- 未用 `displaySqlForList`（会 160 字截断）、未带 `DisplayMasker`；`SqlEntryList.textFor` 与 Ctrl+C 零改动。
- 读数（我在集成分支复跑）：`SqlLogListCopyTest` 15、`BundleParityGuardTest` 5、`HibernateLogParserDualCopyTest` 7 —— **27 例 0 失败**。反向探针（子代理侧）：接回旧入口 ⇒ 3 红；`SINGLE_LINE` 换 `displaySqlForList` ⇒ 3 红。
- **遗留（待产品拍板）**：新菜单项**不带「（N 条）」计数**（只加了 2 个键）。若要与相邻项齐平，需补计数量 bundle 键。
