# T-MultiValueGate：多值输入入口按 IN 语义收窄——开发计划

- **立项日**：2026-12-15（Tuesday）
- **编号声明**：本册新占 **D337（FR-0057）**。实测：`grep -rl "D337" docs/` 零命中（D336 已被 r49 册「下一全新」指针声明占用，按纪律让路）；FR 当前最高 FR-0056（站内，已修复待发版关单）⇒ 本册取 **FR-0057**。
- **文件名时分约定**：按索引规范时分取 `git log --diff-filter=A` 首次提交时刻——首提 `620ae72` 时刻 0928，文件名已由 `0853` 对齐改名（索引引用一并订正）。
- **状态**：🟢 已拍板并实施 · 车道待合（2026-12-15 08:53 用户提出需求，09:00「动手」拍板；车道提交 `620ae72` + 本改名订正；定向读数 6 类 64 例 0 失败，未合 master、未推）

---

## 一、需求与判定

### 1.1 用户原始诉求（2026-12-15 08:53，附截图）

> 「功能优化：这个编辑多个值，是不是应该在类似 in 这种参数下才生效，正常参数应该不用出现这个标」

截图现场：SQL 预览面板（MyBatis 顶部配置文件的 JDBC URL，表 `user`），参数区 `#username`（LIKE 参数，产物 `WHERE username LIKE '1,2'`）、`#status`、`#minAge`、`#maxAge`（BETWEEN 双值）**四个框全部挂着「编辑多个值」内嵌图标**。而其中只有……一个都不该有：这条 SQL 没有任何 IN 参数。

### 1.2 判定：直觉基本正确，边界要划准

「编辑多个值」图标（`installMultiValueExtension`，FR-0053/D333 形态 A）目前是**无条件**挂在 5 类值框上的；但消费侧 `renderParamValue`（`SqlPreviewPanelParamPanel.kt:3018`）只有 `hint.inList == true` 时才把输入拆成多值独立渲染（`1,2` → `('1','2')`）。**非 IN 参数框上，这个图标是「点了也产生不了多值语义」的死入口**——填 `1,2` 只会渲染成单值 `'1,2'`（LIKE 档还会整串进 LIKE 模式，语义更错）。

**该保留图标的（渲染层真的会拆）**：

| 值框类型 | 多值语义来源 |
|---|---|
| IN 列表参数行 | `ParamHint.inList`（wrapper：`SqlGenerator.kt:540` 对 `Condition.In` 占位符标记；JPA：`SqlPreviewServiceEnhancements.kt:332` 的 `inClauseParams`；XML：`xmlBackfillHints` 签名 COLLECTION 通道 + `detectInClauseParams` 形态通道） |
| XML foreach 值框 | `xmlForEachValues` 按项展开（自有消费链，与 hint 无关） |
| iBatis iterate 值框 | `ibatisIterateValues` 按项展开（自有消费链） |

**该隐藏图标的**：hint 无 inList 的普通参数行、wrapper 动态条件值框（`=` / LIKE / BETWEEN 等）、iBatis 占位符行（`#name#` 单值绑定）。BETWEEN 的两个框各绑一个 `?`，多值拆分对它没有意义（拆了就错位）。

**判据不需要新探测**：IN 判定数据在 hint 组装层全部现成（`ParamHint.inList`，M19.6 起维护），本任务只是把「每 source 是否 inList」在**面板构建帧**暴露给行构建器做闸门。

---

## 二、现状代码证据（2026-12-15 逐点核实，基线 master `9374862a1`）

1. **图标无条件挂载，共 5 处调用 `installMultiValueExtension`**（均在 `SqlPreviewPanelParamPanel.kt`）：
   - `:1314` `conditionValueField`（wrapper 动态条件值框）；
   - `:1536` `buildXmlForEachRow`（XML foreach 值框，`!locked` 才挂）；
   - `:1744` `buildParamRow`（普通参数行，注释「多值输入的唯一入口」）；
   - `:1862` `buildIbatisIterateRow`（iBatis iterate 值框）；
   - `:1892` `buildIbatisPlaceholderRow`（iBatis 占位符行）。
2. **消费侧唯一拆分点**：`renderParamValue` `:3018` `if (hint?.inList == true)` 走 `MultiValueInput.parse` 多值渲染；否则 LIKE 档 / 单值档，`1,2` 整串当一个值。
3. **hint 与 source 的对应关系**：
   - wrapper/JPA/注解链：`PreviewResult.paramHints` 与 `unresolvedParams` **平行列表**（`PreviewResult.kt:27,49` 注释明示）；面板分支按 `unresolvedParams` 建行 ⇒ `hintBySource` 可直接 zip 得出。
   - XML 链：hint 每帧由 `xmlBackfillHints(xml, sources, inListIndices, xmlMappings)` 组装（`SqlPreviewPanelSqlView.kt:343-344`），但那是**渲染帧**；参数面板构建（`rebuildParamPanel`）在另一处，需要在构建时用同款纯函数重算（`xmlBackfillHints` / `detectInClauseParams` 均为纯函数，可直接复用）。
4. **既有测试影响**：`SqlPreviewPanelMultiValueInputTest.kt`（504 行）——`openWrapperConditionPanel` 夹具是 `code = ?` **非 IN 条件**，`testConditionValueBoxMultilineTextWritesThroughItsOwnCallback` 依赖条件框上的图标；收窄后该用例必须迁移到 IN 夹具（或改为「非 IN 条件框断言无图标」的负例 + 新增 IN 条件框正例）。其余 inList/foreach/iterate 夹具不受影响。

---

## 三、方案（D337-D1，单一闸门 + 双通道判据）

### 3.1 核心规则

> **值框挂多值图标 ⇔ 该 source 在本轮渲染中具备多值消费语义。**

三类白名单（与 §1.2 表一致）：IN 参数（hint 通道 / 形态通道）、foreach 值框、iterate 值框。**其余一律不挂**；判据未知（source 查不到 hint）时按**不挂**兜底——宁可少一个图标，不挂一个死入口（与本插件「宁缺勿错」既有口径一致）。

### 3.2 实施点

1. **面板帧内建 `multiValueSources: Set<String>`**（`SqlPreviewPanel` 新字段，随每次 `rebuildParamPanel` 重算）：
   - **wrapper/JPA/注解/iBatis-fallback 分支**：`result.paramHints.zip(result.unresolvedParams).filter { it.first.inList }.map { it.second }.toSet()`；
   - **XML 分支**：对 `ordinarySources + 条件行 valueSources` 用 `xmlBackfillHints(xml, sources, detectInClauseParams(result.sql), xmlMappings)` 现算一份（与渲染帧同源同参，保证两处判定一致；`xmlMappings` 取 `result.xmlMappings` 同名数据）；
   - **形态兜底通道**：hint 缺失时（历史 converter 未标 inList 的路径），对 `result.sql` 跑 `detectInClauseParams` 得 IN 位 `?` 序号，按 `unresolvedParams` 顺序映射回 source——与 XML 链「签名通道 + 形态通道」双层设计完全同构。
2. **`installMultiValueExtension` 加挂载闸门**：5 处调用点改为条件挂载——
   - `buildParamRow` / `conditionValueField` / `buildIbatisPlaceholderRow`：`source in multiValueSources` 才挂；wrapper 分支 BETWEEN 双 source（`valueSources` 两项）各自独立判定；
   - `buildXmlForEachRow` / `buildIbatisIterateRow`：**恒挂**（自有展开消费链，不受 hint 影响）。
3. **图标缺失时的输入兜底（不做静默降级）**：非 IN 框用户手输逗号串，渲染行为维持现状（单值渲染），不加新提示——本册只收窄入口，不改渲染语义；若后续要「IN 档提示」，另立册。
4. **历史召回兼容**：`recallFromHistory` 的 foreach/FEV 档按既有 `MultiValueInput.parse` 写回，不受影响；普通参数召回值若含逗号且框上无图标，值原样写回、渲染按单值——行为与升级前一致（渲染语义没变，变的只是入口可见性），**不做召回侧改写**。
5. **bundle 文案微调**：`panel.multiValue.paste.tooltip`（zh：`编辑多个值：打开对话框，在当前值上续写或微调（一行一个值）`）语义不变——只有具备多值语义的框才看得见它，无需改字；**不改**。

### 3.3 明确不做

- 不给非 IN 框加「此处不支持多值」的禁用态图标（灰态图标仍是视觉噪音，且「禁用但可点出对话框」语义混乱）——直接不出现。
- 不改 `MultiValueInput` 解析层（FR-0052/D332 刚收口的唯一实现，本册不碰）。
- 不改 `renderParamValue` 渲染链（零行为变化，纯入口收窄）。
- 不动 `applyMultiValuePasteText` / 粘贴 normalize 路径（`TransferHandler` 粘贴通道与图标无关，≥2 项闸门已有）。

---

## 四、测试计划

全部改在既有 `SqlPreviewPanelMultiValueInputTest.kt`（不新增测试类 ⇒ 按 2026-12-11 门禁口径，**免登记元守卫、免全量 testFast**，跑最小门禁 + 定向）。

1. **负例（新）**：非 IN 普通参数框、`=` 条件值框、LIKE 条件值框、BETWEEN 条件值框、iBatis 占位符框——`assertOneMultiValueExtension` 反向断言（0 枚扩展）。
2. **正例保持**：IN 参数框（既有 `openInListPanel` 5 用例）、foreach 框（2 用例）、iterate 框——不动，应全绿。
3. **迁移**：`testConditionValueBoxMultilineTextWritesThroughItsOwnCallback` 迁到 IN 条件夹具（新增 `openWrapperInConditionPanel`，条件 `code IN (?,?)` 或含 `in` 的 wrapper 条件），断言写回 + 权威值 + SQL 含 `IN ('a','b',...)`。
4. **形态通道兜底例（新）**：构造 `paramHints` 为空但 SQL 含 `IN (?,?)` 的 PreviewResult（模拟老 converter 未标 hint），断言图标仍在——防「只认 hint 通道」的回归。
5. **XML 签名通道例（新）**：XML `#{}` 非集合参数 + 签名 `String`，断言无图标；同 SQL 换 `List<String>` 签名，断言有图标（`xmlBackfillHints` 双通道在面板侧生效的直接读数）。

**验收口径（可量化）**：定向测试（MultiValueInputTest 全类 + MetaGuard）0 失败；真机复核用户截图现场——同一条 `user` 表 SQL，4 个非 IN 框图标消失；另开一条含 `IN` 的 SQL，对应框图标在、点击→对话框→多值渲染 `('1','2')` 链路通。

---

## 五、风险与回滚

- **风险 1（漏挂）**：某条真实 IN 路径 hint 与形态通道都没标 ⇒ 图标消失、功能回退。缓解：§四.4 兜底用例 + 真机过 wrapper/JPA/XML/iBatis 四链各一条 IN 语句；`SqlGenerator` 对 `Condition.In` 无条件标 inList（`:540`），主链不会漏。
- **风险 2（面板帧与渲染帧判定不一致）**：XML 分支参数面板构建若拿到的 `sources` 序与渲染帧 `rendered.mappings` 不同序 ⇒ 同 source 判定漂移。缓解：面板侧按 source→hint 建 Map（不是按位 zip），序无关；实施时以「同一条 XML 语句两帧 inList 判定一致」为定向断言。
- **回滚**：改动收敛在 `SqlPreviewPanelParamPanel.kt`（+可能 `SqlPreviewPanel.kt` 字段声明）+ 1 个测试文件，单提交可整体 revert。

---

## 六、执行序

1. 用户拍板本册（方案 A：直接不挂；备选 B：灰态禁用图标——已弃，理由 §3.3）。
2. 车道 `lane/multivalue-gate`：§3.2 改动 + §四测试，主控定向读数。
3. 真机四链复核 + 用户截图现场复现读数。
4. 本地提交（含索引登记行 + 本册状态回填）；push/merge 等明确指令。
