# T-MultiValueGate —— 多值输入图标按 IN 语义收窄 · 验收文档

- **验收日期**：2026-12-15 13:35（UTC+8）
- **范围**：值框「编辑多个值」图标的挂载闸门（D337 / FR-0057）
- **立项册**：[20261215-0928-T-MultiValueGate-多值入口按IN语义收窄-开发计划.md](../开发计划/20261215-0928-T-MultiValueGate-多值入口按IN语义收窄-开发计划.md)
- **基线 / 合流**：车道 `lane/multivalue-gate` @ `dc0006ca0`（提交 `620ae7287` + `51b72b243`）→ `--no-ff` 合入 **master `f6235c274`**（2026-12-15 10:20）；已推双端。
- **CI**：push-test run `49447333536`（head `1219ba3f1`，已含本提交）8 腿全 success；run `49461277796`（head `b69ac2465`）8 腿全 success。

## 一、结论速览

| 项 | 修复前 | 修复后 |
|---|---|---|
| 值框图标挂载 | 5 类值框**无条件**挂「编辑多个值」图标 | 只有具备多值消费语义的 source 才挂：IN 参数（hint / statement / XML / 形态兜底四通道）、XML foreach、iBatis iterate |
| 非 IN 框（`=` / LIKE / BETWEEN / 普通参数 / iBatis 占位符） | 图标在但点了没用（渲染按单值） | 不挂图标（不再有死入口） |
| 渲染语义（`renderParamValue`） | 只对 `hint.inList` 拆多值 | 不变（零改动） |

## 二、逐条验收路径

### 2.0 前置

- 分支：`master`（已合 `f6235c274`）。
- 打开工具窗 SQL 预览，做一条带 wrapper 动态条件的 SQL（如 `SELECT ... FROM user WHERE role_id IN (?) AND dept_id = ? AND age > ?`），勾选条件显示参数框。

### 2.1 非 IN 框不挂图标（负例）

- **期望**：`dept_id = ?`、`age > 20` 这类 `=` / LIKE / BETWEEN 条件值框与普通参数框**没有**「编辑多个值」图标。
- **判读**：用户 2026-12-15 08:53 截图现场即此形态（4 个条件框只有 `role_id IN (?)` 有图标）。

### 2.2 IN 框仍挂图标并可用（正例）

- **期望**：`role_id IN (?)` 框有图标；点开对话框写多行值 → 确定 → 值框变单行逗号串，SQL 渲染 `IN (1, 2, ...)`。

### 2.3 foreach / iterate 恒挂

- **期望**：XML `<foreach>` 值框、iBatis `<iterate>` 值框仍挂（自有展开消费链，不受 hint 影响）。

### 2.4 形态兜底通道（老 converter hint 缺失）

- **期望**：`paramHints` 为空但 SQL 含 `IN (?,?)` 且 `?` 数 = source 数时，图标仍在（`testShapeFallbackChannelGrantsIconWhenHintsMissing`）；对账不符时不挂（`testShapeFallbackChannelGuardRejectsMismatchedCardinality`）。

## 三、自动化读数

| 项 | 读数 |
|---|---|
| 定向 `SqlPreviewPanelMultiValueInputTest` | **18 例 0 失败**（负例 `testNonInValueBoxesHaveNoMultiValueExtension` / `testPlainParamWithoutHintsHasNoMultiValueExtension` / `testReadOnlyForEachFieldHasNoMultiValueExtension`；正例 `testEveryListValueBoxCarriesOneMultiValueExtension` / `testShapeFallbackChannelGrantsIconWhenHintsMissing`；hint 通道 `testHintChannelGrantsIconOnlyToInListParam`（12-15 补）） |
| 车道读数（实施时） | 6 类 64 例 0 失败 |
| 合并后全量 `testFast` | 535 类 5984 例 0 失败 0 错误（2026-12-15 12:0x） |
| 反向探针 | 见计划 §四（非 IN 框负例） |

## 四、真机读数

| 项 | 结论 | 读数 |
|---|---|---|
| 用户截图现场（wrapper 动态条件 4 框） | **PASS（用户确认）** | 2026-12-15 12:39 用户贴图（`role_id IN (?)` 有图标、`dept_id = ?` / `age > 20` 无图标）并回复「验收没什么问题」 |

## 五、已知边界 / 未验

- 非 IN 框手输逗号串仍按单值渲染（渲染语义没变，只收窄入口；本册明确不做「IN 档提示」）。
- 无独立沙盒真机脚本读数（以用户截图现场为准）。

## 六、附：改动面

- `SqlPreviewPanel.kt` / `SqlPreviewPanelParamPanel.kt`（多值源四通道判据 + 挂载闸门，+119 行）
- `SqlPreviewPanelMultiValueInputTest.kt`（负例 / 兜底正例 / 对账守卫 / 条件值框迁 IN 夹具）
