---
name: project-mapper-method-sql-preview-20261125
description: T-MapperMethodSqlPreview 已实施并合入 master（3960546a0）——快捷键 3d6bb9b57、两处报障 0263bf788、图标左右序 031fb9089（已推，拆 provider）、兜底链 EDT 索引 c5685aee8；用户复报「首次在右」经判定为旧包（修复未发行），已从干净树打含修复 zip 待他复验；GUI 目视仍未做
metadata:
  node_type: memory
  type: project
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

2026-11-25 立项（用户：「现在需要在 mapper.java 的方法处也有 sql 预览图标」），当日实施完；2026-11-26 合入 master。
用户拍板：**两枚图标接受**、多语句（`databaseId` 变体）一期取首条。
计划 `docs/开发计划/20261125-1505-T-MapperMethodSqlPreview-Mapper接口方法行SQL预览图标-开发计划.md`。

## 提交链与合流

- master `577f16648`：计划立项（用户明确要求「提交开发计划文件」）。
- 分支 `mapper-method-preview`（工作树 `.worktrees/t-mapper-method-preview`）：
  - `12f3232b8` 实施（11 files，+263/−55）
  - `087ffdd22` 计划 §九 实施记录回填 + CHANGELOG 补哈希
  - `b74f52861` LESSONS（原编 L102/L103）
- **2026-11-26 合流**（用户先令「先把 master 合并到分支，先不动主分支」，随后令「可以合并到主分支并清理 推送」）：
  - `107aa952b` master 并入分支（对齐轮）；唯一冲突 `docs/LESSONS.md` —— 分支侧 L102/L103 与 master 侧
    L102/L103 **撞号**，两边内容都保、分支两条改编 **L105/L106**（总 108 条，编号连续、零残留标记）
  - 合流时 `CHANGELOG` 自动合并把本支条目塞进了已发行的 `[2026.11.26-beta.1]` 段并产生两个 `### Added`
    → 移到新建 `[Unreleased]`；见 [[pitfall-changelog-merge-lands-in-released-section]]
  - `3960546a0` `Merge branch 'mapper-method-preview' into master`（13 files，+324/−57，零冲突）
  - 双仓已推（local = origin = github = `3960546a0`）；本地分支 / 工作树 / Gitee / GitHub 四处全清
  - CI `45734744823`（master @ `3960546a0`）8 job 全绿

## 落地与计划的差异

- 方案照旧＝合进 `MapperJavaToXmlLineMarkerProvider`，不新建 provider、不改 `plugin.xml`、不加设置项（随 `showGutterIcon` 总闸 + `mapperXml` 组）。
- `createMarker` **保留方法名与 `MapperXmlLocator.locateOrUnknown` / 五段式形态**（`MapperXmlSlowResolveFailGuardTest` 是源码扫描守卫），只把返回类型改成 `List<LineMarkerInfo<*>>?`，让位状态作为参数传入而非实例字段——守卫零改动、实施后复跑绿。
- 两枚顺序由 `buildList { add(预览); if (!yield) add(跳转) }` 固定：**预览在左**，单测断言 `all[0].lineMarkerTooltip == 新键`（P-2 的读数）。
- 让位门改 `yieldNavigation`：类名分支让位时直接 `return null`（类跳转属跳转），方法分支只跳过箭头。
- `XmlSqlGutterLineMarkerProvider` 抽出 `internal fun previewStatementTag(project, sourceLocation, resolve)`（`resolve` 在 `previewAsync` 的 ReadAction 内执行），XML 侧 handler 改调它，`[open-perf]` 日志与 `sourceContext` 回调逐字保留。
- 点击期 `PsiSnapshot.capture/validate`；dumb 期先 `DumbService.runWhenSmart` 延后一次再进（否则 `statementTagsFor` dumb 返回空 → 误报「未找到」）。

## 验证读数

- 实施轮定向 6 类 **95/0**：LineMarkerProviders 31、IbatisNavigation 34、GutterGate 15、Coexist 6、BundleParity 5、SlowResolveFailGuard 4。
- 实施轮反向：轮 1（摘掉预览 `add`）**86 tests / 11 红**；轮 2（让位门改回整段 `return`）**55 tests / 3 红**；还原后 95/0、`git diff` 空。
- **合流轮（2026-11-26）**：gutter 四类 **86/0/0/0**（34+6+15+31，XML 实读）；守卫三类
  `BundleParityGuardTest` 5 / `PluginXmlStructureGuardTest` 23 / `GuardSelfTestCoverageMetaGuardTest` 8
  共 **36/0**（新增 bundle 键中英四行与代码引用键逐字对齐）。
- 测试里判预览 marker 只能靠 tooltip（锚点与跳转同 element）：`it.lineMarkerTooltip == MpSqlVisualizerBundle.message("gutter.mapperMethodPreview.tooltip")`。见 [[pitfall-line-marker-tooltip-accessor-and-bulk-replace-20261125]]。

## 后续两轮（2026-11-26，都在 master 上直接改）

### 轮 1：预览快捷键补漏 `3d6bb9b57`

用户报「预览快捷键没支持」：`Alt+Shift+Q`（`ConvertToSqlAction`）停在接口方法上落到「未找到可转换的 Wrapper」。
修法＝fallback 链**首位**新增 `tryMapperXmlMethodFallback`：`MapperNavigationTargets.nearestMapperMethod` →
`statementTagsFor`（同名 XML，含 `databaseId`）→ `previewStatementTag`；单条直预览、多方言弹
`SqlSelectionDialog`，无 XML 才回落原链。测试 `ConvertToSqlActionTest` +2（数据面 + 链序守卫）。
文档：触发面清单 #18、02 流程、CHANGELOG 补哈希 `8be07a2e8`。

### 轮 2：两处用户报障修复 `0263bf788`（+哈希回填 `1cf7d1771`）

- **预览图标重复＝Wrapper 锚点**：`WrapperAnchorDetector` 场景 B 把接口/抽象方法参数当链起点
  （`@Param("ew") Wrapper<Order> ew`），参数名上多一枚同款 `/icons/sqlGutter.svg`。修法＝`PsiParameter`
  宿主方法 `body == null` 时不出锚点（实现类/default 方法参数照旧）。详见
  [[pitfall-wrapper-anchor-on-bodyless-method-parameter]]。
- **注解快捷键弹全文件列表**：直预览分支只认「光标落在 `PsiAnnotation` 内」，方法声明行（注解在上一行）
  一路回落到文件级 `showAnnotationCandidates`。修法＝新增 `tryMapperAnnotationMethodFallback`（XML 档之后、
  iBatis 之前）+ 抽 `previewSqlAnnotation` + `internal fun sqlAnnotationForMethod` 供测试直调；光标在类体
  空白仍走列表兜底。
- 读数：定向 5 类 **109/0**；反向轮 1（摘无 body 排除）39/2 红、轮 2（摘注解链调用）19/1 红，还原复绿。

### 轮 3：图标左右序（`031fb9089` 首版 → `6c1dc40a6` 定案；双仓已推）

用户报「预览图标首次渲染在右、过一会到左，希望保持左边、对齐 xml」。**三次报障才定案**：

- 首版 `031fb9089`：拆成独立 `MapperMethodPreviewLineMarkerProvider` 并注册在跳转 provider 之前 +
  锚点 offset 小一档。只让收集顺序偏向自己，真机多轮 daemon 复用下**仍会翻转**。
- 定案 `6c1dc40a6`（11-26）：改用平台**分列机制**——预览固定 `Alignment.LEFT`、跳转保持 `CENTER`，
  `EditorGutterComponentImpl.processIconsRowForY` 按 alignment 分列排布（先排完所有 LEFT，再把 CENTER
  整体放其右侧），左右序与收集顺序、daemon 增量复用、provider 注册顺序**全部无关**。新增
  `MapperPreviewDaemonOrderTest.kt` 钉住该行为。
- 本轮（2026-11-27 beta.1）CHANGELOG 里那条机制描述还停在首版口径，发行前已按 alignment 改写。
- 机制与「两版被证伪修法」的反面教材见 [[reference-line-marker-provider-order-and-icon-order]]。

### 兜底链 EDT 慢操作 `c5685aee8`（已修已推，2026-11-26）

轮 1 加的 `tryMapperXmlMethodFallback` 在 **EDT** 上走 `statementTagsFor` 查索引 → 真机两条
`SEVERE SlowOperations`（`Plugin to blame: MyBatis SQL Visualizer`、`Last Action: …ConvertToSql`）。
修法＝新增 `internal fun mapperXmlTagsFor(element)`，在 `previewAsync` 的 **compute 块**预解析
（仅 `result == null` 时；compute 抛错分支也备料后 rethrow），回调只消费 `mapperXmlTags.get()`，
函数体不再查索引。计划 `docs/开发计划/20261126-1514-T-PreviewFallbackEdtSlowOps-…`。
读数：`ConvertToSqlActionTest` 21/0；反向（回调内解析）恰 1 红、还原复绿。CHANGELOG + LESSONS **L110**。
双仓已推（`f06828c2d`）；**剩真机复验**：同一操作复跑 runIde，log 不再出现该 SEVERE、预览行为不变。
机制教训见 LESSONS L110（previewAsync 的 onResult 设计上就在 EDT）。

### 轮 4：用户复报「还是首次在右」→ 判定为旧包并补打含修复的包（2026-11-26 晚）

- 用户换 `RoleMapper` 截图复报同一现象。判定：修复 `031fb9089` 提交于 11-26 15:5x，**之后没有发行/重新
  打包**；用户手上是当日 `2026.11.26-beta.2` 发行物（含方法行预览，但**不含拆 provider**）→ 现象必然依旧。
  **master 有提交 ≠ 用户能验**（见 [[pitfall-sandbox-jar-contents-not-version]]）。
- 从 `origin/master` 干净树打包（主树有另一会话 staged 的在途改动，`buildPlugin` 会编进 zip）：
  `git worktree add .worktrees/t-preview-order-pkg -b tmp-preview-order-pkg origin/master` →
  `./gradlew -g F:/gradle-home-pv buildPlugin`（3m43s）。
- 产物 `…/.worktrees/t-preview-order-pkg/build/distributions/mybatis-plus-sql-visualizer-2026.11.26-beta.2.zip`；
  包内验证：解嵌套 jar 后新类 `MapperMethodPreviewLineMarkerProvider` 3 个、`plugin.xml` 预览(736) 在跳转(737) 前 ✓。
- 待用户装该 zip 复验（同版本覆盖安装）。若新包仍复现，下一步取两枚 tooltip 区分（我方预览 vs 竞品 marker，
  截图类声明行的圆形青图标即竞品），再考虑不依赖 provider 顺序的加固。
- 工作树 `t-preview-order-pkg` 与分支 `tmp-preview-order-pkg` **保留**（用户可能还要包）。

## 未做

- 沙盒 GUI 目视（一行两枚的真实渲染与左右序、点预览面板内容、让位开只留预览）：平台缓存被用户 IDE 占用未启动 runIde，属待验收。
- 多语句选择器、MP 内置 CRUD（无 XML）预览：计划 §二 非目标。
- 类声明行若仍见两枚图标，第二枚来自同类导航插件（我方该行只出 1 枚类跳转），hover 可区分。

## 测试通道（默认 home 不可用时的临时解）

默认 `GRADLE_USER_HOME` 的平台 transform 半成品且被用户 IDE 持有，`:test` 会在配置阶段报
`Unable to delete directory`。本轮用独立 home 跑通：`./gradlew -g F:/gradle-home-pv test …`
（junction 共享 `caches/modules-2` 与 `wrapper`，约 +4.6GB）。彻底修法见
[[pitfall-runide-transform-cache-lock-and-recovery]]。

关联 [[project-mapper-nav-namespace-and-class-jump-20261125]]、[[reference-mybatis-nav-peer-plugins-matrix-20261125]]、[[reference-settings-change-does-not-rerun-line-markers]]、[[pitfall-cross-surface-test-assertion-coupling]]。