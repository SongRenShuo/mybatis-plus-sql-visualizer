# FR-0063 补漏：Service 里调用 Mapper 方法的那一行 Convert To SQL 取不到锚点 — 验收文档

- 车道：`lane/FR-0063-convert-to-sql-anchor`（基线 `ae1ba5978`，master @ 2026-12-31）
- 触发：用户 2026-12-31 16:55 在 FR-0063 评论区报障（javalover123）
- 结论：**已修复，真机复验通过（含 2026-12-31 18:55 补验：快捷键路径 + 多 databaseId 选择器）**

## 一、用户报障原文

> 可以用，但是 Service 类里面，右键调用 Mapper 方法的代码，选择 Convert To SQL，提示「未在光标处找到可预览的 SQL 源」，左侧图标正常

## 二、根因

两个入口用了**两套锚点判定**：

| 入口 | 判定 | 结果 |
|---|---|---|
| gutter 预览图标（`MapperCallSitePreviewLineMarkerProvider`） | 调用名叶子 → `PsiMethodCallExpression` → `resolveMethod()` → `containingClass.isInterface` → `statementTagsFor(callee)` | 正常出图标 |
| Convert To SQL（`ConvertToSqlAction.mapperXmlTagsFor`） | `MapperNavigationTargets.nearestMapperMethod(element)`：**只在光标上爬祖先，取 `containingClass.isInterface` 的方法** | Service 实现类里上爬撞到的是**实现类自己的方法**（非接口）→ 返回 null → 「未在光标处找到可预览的 SQL 源」 |

`nearestMapperMethod` 的设计面是「光标停在 mapper 接口方法**声明**上」，对 Service 里的**调用行**天然不适用；动作侧此前只有声明档，没有调用档。

## 三、改动面

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/.../ui/nav/MapperNavigationTargets.kt` | 新增 `nearestMapperCall(element)`（两跳：调用表达式上爬 / 语句子树取 offset 最早的 Mapper 接口调用，与 iBatis 族同形）、`mapCallCallee(call)`（`resolveMethod()` + 接口判定，`ProcessCanceledException` 上抛）、`nearestMapperMethodOrCall(element)`（声明档优先、调用档次之） |
| `src/main/kotlin/.../actions/ConvertToSqlAction.kt` | `mapperXmlTagsFor` 的锚点从 `nearestMapperMethod` 换成 `nearestMapperMethodOrCall`；KDoc 补两档锚点说明 |
| `src/test/kotlin/.../actions/ConvertToSqlActionTest.kt` | 新增 2 例：`testService里调用Mapper方法_快捷键回落命中XML语句`（三落点：调用名 / 实参 / `return` 关键字）、`test普通接口调用_无XML语句不产候选`（反向对照） |
| `CHANGELOG.md` | `[Unreleased] / Fixed` 一条 |

**判据同源**：`mapCallCallee` 的 `resolveMethod()` + `isInterface` 与两个调用处 gutter 图标（预览 / 跳转）逐字一致；最终产不产候选仍由 `statementTagsFor` 非空决定（无同名 XML 语句的普通接口调用不误抢）。

**EDT 纪律**：新锚点解析（`resolveMethod()` + `FileBasedIndex`）都在 `mapperXmlTagsFor` 内，即 `previewAsync` 的 compute 块（BGT + ReadAction），回调只消费 `mapperXmlTags.get()`。未新增 `catch (…: Throwable)` 站点、未新增池化块 PSI 读站点，`BannedApiScanRuleTest` 登记数不变。

## 四、定向测试读数

| 套件 | 用例数 | 结果 |
|---|---|---|
| `actions.ConvertToSqlActionTest` | 26 | 0 失败 0 错误 |
| `actions.ConvertToSqlActionKotlinDaoHqlTest` | 6 | 0 / 0 |
| `actions.ConvertToSqlInjectedAnnotationTest` | 2 | 0 / 0 |
| `ui.gutter.MapperCallSitePreviewLineMarkerProviderTest` | 16 | 0 / 0 |
| `ui.gutter.MapperCallSiteToXmlLineMarkerProviderTest` | 22 | 0 / 0 |
| `ui.gutter.MapperMethodPreviewDatabaseIdDispatchTest` | 4 | 0 / 0 |
| `ui.gutter.MapperNavigationLineMarkerProvidersTest` | 33 | 0 / 0 |
| `convention.PreviewCallbackRenderOnlyGuardTest` | 3 | 0 / 0 |
| `convention.BannedApiScanRuleTest` | 14 | 0 / 0 |
| `convention.GuardSelfTestCoverageMetaGuardTest` | 8 | 0 / 0 |
| `convention.XmlPreviewSourceContextTest` | 见 CI | — |
| **合计** | **134（本地已跑部分）** | **0 失败 0 错误** |

## 五、反向验证

把 `mapperXmlTagsFor` 的 `nearestMapperMethodOrCall(element)` 临时改回 `nearestMapperMethod(element)`（`grep -c` 自证目标语句剩 0 次）：

- 定向跑 `ConvertToSqlActionTest`：**26 例 1 失败**，唯一红是 `testService里调用Mapper方法_快捷键回落命中XML语句`，`AssertionFailedError: 应命中间名 XML 语句 expected:<1> but was:<0>`。
- 恢复后复跑：**26 例全绿**，`grep -c` 自证回到 1 次。

反向探针精确命中新增用例、其余 25 例不受影响。

## 六、真机复验（runIde 沙盒 UI-243）

- 沙盒容器：`sql-visualizer-recording/sandbox-live/MPSV-FR0063Anchor-UI243`（独立容器，`build/` 之外）
- Doctor 五步：4/5 PASS（第 4 步「活跃 1 条」＝本轮自己的登记，非他人占位）；在役 jar `mybatis-plus-sql-visualizer-2026.12.30.jar` mtime 晚于基线 +282 分钟；`javap -p` 确认 `MapperNavigationTargets` 含 `nearestMapperMethodOrCall`、`nearestMapperCall` 两个新符号 ⇒ **在验的是本修复包**
- 设置：`config/options/mp-sql-visualizer.xml` 预置 `callSiteSqlPreviewEnabled=true`、`callSiteNavIconEnabled=true`
- 工程：demo `mybatis-plus-demo`，工程模型已导入（`Ctrl+Shift+N` 可搜到 `UserServiceImpl`，模块标注 `mybatis-plus-demo`）

**操作路径**（用户报障原样）：`UserServiceImpl.java` 第 257 行 `return this.baseMapper.selectUserListByXml(username, status, age);` → 光标置于调用处 → 右键 → **Convert To SQL**

**读数**：弹出「SQL Visualizer - SQL 预览」面板，源码 `SELECT id, username, password, age, email, role_id, dept_id, status, create_time, update_time, deleted, version FROM user WHERE username LIKE concat('%', ?, '%') AND status = ? AND age >= ? ORDER BY id DESC`，动态条件三条（`username != null and username != ''` / `status != null` / `age != null`）全部列出、参数表 `#username` / `#status` / `#age` 三个占位齐全。

**对照**：同一次会话内，光标落在第 256 行（方法**声明**处）时右键报「未在光标处找到可预览的 SQL 源」—— 与修复前行为一致，说明声明档未被新调用档破坏（该声明处本身不是 mapper 接口方法，属预期）。

**证据帧**：`build/result-convert3.png`（预览面板全文）、`build/preview-evidence.png`（放大裁剪）、`build/menu3-bottom.png`（右键菜单项位置）。

## 七、补验（2026-12-31 18:40–19:05，同一沙盒 MPSV-FR0063Anchor-UI243）

> 主控要求把上一轮登记为「未验」的两项补成真机读数。下面每项都是真机截图读数（`.local/acceptance/`），不是单测替代。

### 7.1 快捷键路径（Alt+Shift+Q）在调用行上的真机读数 — 通过

- **键位核对**：`plugin.xml:699` 注册的是 `alt shift Q`（不是 Ctrl+Alt+Q，用户口述有偏差），本轮按实际注册键位操作。
- **操作**：`UserServiceImpl.java` 第 257 行调用行，光标点在调用名上（状态栏 `257:54`），按 `Alt+Shift+Q`。
- **读数**：弹出「SQL Visualizer - SQL 预览」面板（不是「未在光标处找到可预览的 SQL 源」通知）。SQL：`SELECT id, username, password, age, email, role_id, dept_id, status, create_time, update_time, deleted, version FROM user WHERE username LIKE concat('%', ?, '%') AND status = ? AND age >= ? ORDER BY id DESC`；动态条件 3 条（username / status / age）全列；参数表 `#username` / `#status` / `#age` 三占位齐全。
- **说明**：该方法绑定的是 mapper XML 语句（非 `@Select` 注解），所以预览出的是 **XML 语句 SQL**（带动态 `<if>` 条件与参数占位），不是注解骨架；这是本方法应有的形态。
- **证据帧**：`.local/acceptance/25-single-shortcut-preview.png`（单变体 XML 下的干净读数）、`.local/acceptance/10-shortcut-result.png`（多变异夹具在位时的同类读数）。

### 7.2 多 `databaseId` 变体选择器在调用行上的真机读数 — 通过

- **夹具**：在 demo `UserMapper.xml` 临时加同 id 的第二条语句 `<select id="selectUserListByXml" databaseId="mysql" ...>… limit 100</select>`（只留 username 一个 `<if>`，与默认版可肉眼区分；验完已 `git checkout` 还原，demo 仓 `git status` 干净）。
- **操作**：光标停在 `UserServiceImpl.java:257` 调用行 → `Alt+Shift+Q`。
- **读数（选择器）**：弹出「选择要预览的 SQL」对话框，两条候选：
  - `select（XML 第 25 行）` — 默认版（三条动态条件、无 limit）
  - `select [mysql]（XML 第 45 行）` — mysql 变体
- **读数（选中 mysql）**：确定后预览 `… WHERE username LIKE concat('%', ?, '%') ORDER BY id DESC LIMIT 100`，动态条件仅 1 条（username）、参数表仅 `#username`，与 mysql 变体逐项吻合。
- **读数（选中默认）**：再触发一次 → 选第一条 → 确定 → 预览回到三条动态条件 + `ORDER BY id DESC`（无 limit），与默认变体吻合。
- **证据帧**：`.local/acceptance/17-shortcut-after-xml-open.png`（选择器）、`18-mysql-selected.png`（选中 mysql 行）、`19-mysql-preview.png`（mysql 变体 SQL）、`20-dialog-again.png`（再次弹选择器）、`21-default-preview.png`（默认变体 SQL）。
- **环境观察（如实登记，非插件缺陷）**：夹具写入后首次按快捷键只直出了默认版、没弹选择器；同时 `Ctrl+Shift+F` 搜 `databaseId` 返回 Nothing found（`.local/acceptance/12-find-databaseId.png`），说明是 IDE 的索引/VFS 缓存还是旧内容（夹具是在 IDE 上一轮关闭期间写入的）。打开 `UserMapper.xml` 后（`.local/acceptance/15-xml-line44.png` 能看到第 45 行的 mysql 变体）再触发，选择器正常弹出。属 IDE 文件缓存刷新时机问题，不是插件逻辑问题。

### 7.3 仍未验项（本轮后）

1. **`Project JDK is not defined`**：沙盒 demo 工程未配 JDK（既有环境限制），不影响 PSI 解析与预览；与功能无关。
2. 全量门禁按 AGENTS §2 交 CI：`build-plugin.yml mode=gate` run `52953123398`（head `f39e69550`，补验文档提交）**conclusion=success**，17 job 中 build / agenttest / test (1)~(5) / test (fast-1)(fast-2) / verify ×4 / verifyplugin / marketplace ×4 / gate 全 success，registry / publish 在 gate 模式 skipped（预期）；修复代码提交 `66daa1613` 的 gate run 为 `52946672763`（success）。

## 八、收尾

- demo 仓 `UserServiceImpl.java` 已还原（真机期 Ctrl+G 多按回车引入的 2 行空行），`git status` 干净
- 沙盒已正常退出（Alt+F4 → Confirm Exit → Exit），残留窗口扫描 0
- 补验后 demo `UserMapper.xml` 已还原（`git checkout`，`git status` 空）；沙盒已正常退出；`parallel_tasks.py` 登记已注销
