# T-FR0063CallSitePreview：MyBatis Mapper XML 调用处（上一层）预览 SQL 图标 · 验收文档

- **验收时间**：2026-12-25（Asia/Shanghai）
- **分支 / 基线**：`lane/FR-0063-mapper-call-site-preview`（实现提交 `62df1031e`）/ master `c5ea4c288`
- **来源**：用户 2026-12-25 任务书（独立第二车道，FR-0063CallSitePreview）
- **开发计划**：[20261225-2220-T-FR0063CallSitePreview-MyBatis调用处上一层预览图标-开发计划.md](../开发计划/20261225-2220-T-FR0063CallSitePreview-MyBatis调用处上一层预览图标-开发计划.md)

## 一、结论先行

| 项 | 结论 | 证据级别 |
|---|---|---|
| 基线（实施前）：Service 调 Mapper 接口方法无 MyBatis SQL 预览图标 | **成立** — 调用行唯一 marker 是既有 `SqlGutterLineMarkerProvider`（MP Wrapper 乐观锚），Mapper XML 链路 0 枚 | 探针测试实测（XML 报告 system-out） |
| 正向：开关开 → 调用行出预览图标（锚=被调方法名 identifier，`LEFT`，复用 `SQL_PREVIEW_ICON`） | **PASS** | 定向测试 |
| 点击：与 mapper.java 方法行同源（共用 `MapperMethodPreviewNavigation` → `previewStatementTags`），多 `databaseId` 变体交 `SqlSelectionDialog` 分支 | **PASS** | 定向测试（`dispatchOverrideForTest` 截获分发入参） |
| 默认关 / state 不可读 / 总闸关 / 分组关 / 非 Mapper / 无 XML / dumb / 密度门 | **PASS**（全部 0 枚） | 定向测试 |
| 共存：定义处 / iBatis 调用处 / HQL 透传调用处 provider 不双图标 | **PASS** | 定向测试 |
| 注册面与快捷键 | **PASS**（`plugin.xml` + `GutterGroups=mapperXml`，注册块无 shortcut） | 定向测试 |
| 反向验证 | **PASS（可证伪）** — 临时摘开关门 → 16 例中 1 红（`test默认关闭_调用行零图标`，`expected:<0> but was:<1>`），恢复后 16/16 绿 | 定向测试（临时摘门） |
| 本地相关回归 | **PASS（本车道 16/16；全量 `ui.gutter.*` 446 例 6 失败均为既有 `Demo*` 夹具环境红）** | 定向测试 |
| CI gate（`build-plugin.yml mode=gate`） | **PASS** — run `51802045412`（head `ef0084348`），`conclusion=success`；build / agenttest / test (1)~(5) / test (fast) / verify ×3 / verifyplugin / marketplace ×3 / gate 共 16 job 全 success（`registry`/`publish` 在 gate 模式为 skipped） | GitHub Actions |

**总判定**：**PASS**（本地定向/反向/回归与 CI gate 全绿；未验项见 §六）。

## 二、复现证据（实施前基线）

临时探针 `src/test/kotlin/.../ui/gutter/MapperCallSitePreviewBaselineProbeTest.kt`（取证后删除）：

- 夹具：`mapper/UserMapper.xml`（`namespace="com.demo.UserMapper"`，`<select id="selectById">SELECT id, name FROM t_user WHERE id = #{id}</select>`）+ `com/demo/UserMapper.java` 接口 `Object selectById(Long id);` + `com/demo/UserService.java`（`return userMapper.selectById(id);`）。
- 设置：`showGutterIcon=true`、`gutterGroupMapperXml=true`、`callSiteSqlPreviewEnabled=true`。
- 驱动：`LineMarkersPass.getMarkerProviders(JavaLanguage.INSTANCE, project)` 全部 49 个 provider；逐叶子 `getLineMarkerInfo` + 整文件 `collectSlowLineMarkers`。
- 实测读数（`build/test-results/test/TEST-...MapperCallSitePreviewBaselineProbeTest.xml` system-out）：
  ```
  [FR-0063 baseline] providers=49 allMarkers=1 onCallLine=[(SqlGutterLineMarkerProvider, SQL Visualizer：预览该 Wrapper 转换的 SQL)] anchoredAtCallName=[SqlGutterLineMarkerProvider] callLine=4
  ```
- 解读：调用行唯一 marker 是既有 `SqlGutterLineMarkerProvider`（MP Wrapper 乐观锚，`Alignment.CENTER`，与本车道无关的既有行为）；**Mapper XML 链路（`MapperMethodPreviewLineMarkerProvider` / `IbatisCallSitePreviewLineMarkerProvider` / `HqlForwardedCallSiteGutterLineMarkerProvider` / 本车道新 provider）在调用行 0 枚**。探针按「全量 0 枚」断言因此失败（`expected:<0> but was:<1>`），如实记录不粉饰。
- 环境读数：本机 worktree 首次配置期撞 `ClosedFileSystemException` → `Could not find bundled plugin 'com.intellij.database'`；清项目侧 `.intellijPlatform` + `-Dorg.gradle.parallel=false --max-workers=1 --no-configuration-cache` 后正常（首次全量编译+测试 8m39s）。

## 三、改动面

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/.../ui/gutter/MapperCallSitePreviewLineMarkerProvider.kt` | 新增 provider：只走慢趟；复用 `callSiteSqlPreviewEnabled`（默认关、state 不可读零产出）+ `showGutterIcon` + `GutterGroups.mapperXml` + dumb 整趟零产出；候选=调用名 identifier → `resolveMethod()` → 接口 → `statementTagsFor(callee)` 非空；图标复用 `SQL_PREVIEW_ICON`、`Alignment.LEFT`、新成对 i18n 键；趟内 memo + 密度门 2000；点击共用 `MapperMethodPreviewNavigation` |
| `src/main/kotlin/.../ui/gutter/MapperMethodPreviewLineMarkerProvider.kt` | 提取共享 `internal object MapperMethodPreviewNavigation`（含 `dispatchOverrideForTest`）；`SQL_PREVIEW_ICON` 改 `internal`；原 handler 委托共享对象；保留 `previewStatementTags(project, tags, sourceLocation)` / `computeReadAction<List<XmlTag>, Throwable>` 源码守卫字面量 |
| `src/main/kotlin/.../ui/gutter/GutterGroups.kt` | 映射行 +1（`MapperCallSitePreviewLineMarkerProvider` → `mapperXml`，紧邻 `MapperMethodPreviewLineMarkerProvider`） |
| `src/main/resources/META-INF/plugin.xml` | 注册行 +1（紧邻 `MapperMethodPreviewLineMarkerProvider` 之后，无快捷键） |
| `src/main/resources/messages/MpSqlVisualizerBundle.properties` / `_zh.properties` | 成对新增 `gutter.mapperCallSitePreview.tooltip` / `.accessible.name` |
| `src/test/kotlin/.../ui/gutter/MapperCallSitePreviewLineMarkerProviderTest.kt` | 新增用例矩阵（正向 / 点击 / 多变体 / memo / 门控负例 / 共存 / 注册面） |
| `src/test/kotlin/.../ui/gutter/LineMarkerProviderRegistrationTest.kt` | 表行 +1、计数 25→26（plugin.xml 24 + kotlin-optional 2） |
| `src/test/kotlin/.../ui/gutter/GutterProviderSingleLookupGuardTest.kt` | 扫描面 +1 |
| `src/test/kotlin/.../ui/gutter/IbatisGutterHotPathTest.kt` | 扫描面 +1（新 provider `getLineMarkerInfo` 表达式体） |
| `docs/开发计划/20261225-2220-…-开发计划.md`、`docs/索引/开发计划.md`、`docs/变更记录.md`、`CHANGELOG.md`、本文件 | 文档落账 |

不触碰：`PluginSettings.kt`、`PluginSettingsPanel.kt`、`PluginSettingsPanelSections.kt`、`PluginSettingsFolderConfigurable.kt`、`update/update.json`、发行物料。另一车道（`lane/FR-0063-mapper-impl-xml`）写集保持小块独立 hunk。

## 四、测试读数

### 4.1 定向用例（`MapperCallSitePreviewLineMarkerProviderTest`，16 例 0 失败 0 错误）

| 用例 | 期望 / 实测 |
|---|---|
| `test开启后_Service调用Mapper方法行出预览图标` | 1 枚；锚=调用名 identifier；icon=`SQL_PREVIEW_ICON`；`Alignment.LEFT`；tooltip/accessible 走新键 |
| `test候选判定_只认调用名identifier不认限定符` | 限定符 identifier → null；调用名 identifier → 该调用 |
| `test点击_与定义处同源调用previewStatementTags` | `dispatchOverrideForTest` 截获 tags 正文/文件名与 `statementTagsFor(mapperMethod)` 一致；来源行号 `UserService.java:<callLine>` |
| `test多databaseId变体_图标1枚_点击分发两候选` | 图标 1 枚；点击分发 2 候选（默认版 + mysql 变体） |
| `test趟内memo_同一callee只解析一次` | 2 个调用点 2 枚图标，`statementTagsProvider` 调用计数 = 1 |
| `test默认关闭_调用行零图标` | 0 枚 |
| `teststate不可读_调用行零图标` | 0 枚 |
| `test总闸关闭_调用行零图标` | 0 枚 |
| `test分组关闭_调用行零图标` | 0 枚 |
| `test非Mapper方法调用_零图标` | 0 枚 |
| `testMapper方法无对应XML_零图标` | 0 枚 |
| `testdumb窗_整趟零图标` | 0 枚 |
| `test密度门_候选超上限整趟放弃` | 0 枚 |
| `test与定义处及iBatis与HQL调用处provider共存_不双图标` | 本 provider 1 枚；定义处 / iBatis 调用处 / HQL 透传调用处对该文件均 0 枚 |
| `test注册面_pluginXml与GutterGroups已登记` | `LineMarkerRegistrationCensus.problems` 空；`groupOf == mapperXml` |
| `test注册块无私有快捷键且紧邻定义处预览` | 注册块无 `shortcut`；紧邻 `MapperMethodPreviewLineMarkerProvider` 之后 |

### 4.2 定向 + 守卫（70 例 0 失败 0 错误，`:test` BUILD SUCCESSFUL）

`MapperCallSitePreviewLineMarkerProviderTest` 16 + `LineMarkerProviderRegistrationTest` 5 + `IbatisGutterHotPathTest` 12 + `GutterProviderSingleLookupGuardTest` 4 + `MapperMethodPreviewDatabaseIdDispatchTest` 4 + `MapperPreviewProviderOrderGuardTest` 2 + `MapperPreviewDaemonOrderTest` 1 + `GutterGroupsTest` 6 + `BundleParityGuardTest` 5 + `EdtBoundedWaitGuardTest` 3 + `GuardSelfTestCoverageMetaGuardTest` 8 + `SettingsPanelSearchableGuardTest` 4 = **70 例全绿**。

### 4.3 反向验证（可证伪）

临时把 `MapperCallSitePreviewLineMarkerProvider.collectSlowLineMarkers` 的开关门
`if (gutterState == null || !gutterState.callSiteSqlPreviewEnabled) return` 改为只判 `gutterState == null`：

- 结果：`16 tests completed, 1 failed`；唯一红为 `test默认关闭_调用行零图标`
  （`AssertionFailedError: 默认关（callSiteSqlPreviewEnabled=false）调用行应 0 枚：[SQL Visualizer：预览该调用绑定的 Mapper SQL] expected:<0> but was:<1>`），其余 15 例通过。
- 恢复开关门后重跑：16 例 0 失败（读数见 §4.1）。

### 4.4 相关全量（`ui.gutter.*` + 4 个守卫类，446 例 6 失败 1 skipped）

- 本车道 16 例：0 失败。
- 6 例失败全部为 `Demo*` 夹具缺失的既有环境红：
  - `DemoEmbeddedPrefixReproAnchorTest.testDemo_embeddedPrefixRepro_everyCall_singleIcon`
  - `DemoJarModelReproAnchorTest.testDemo_jarModelRepro_everyCall_singleIcon`
  - `DemoMpChainAnchorCensusTest.testRealUserServiceImpl_行标记普查与链锚点行`
  - `DemoRecognitionTest.testDemo_MpFactoryChain_singleAnchorPerChain`
  - `DemoRecognitionTest.testDemo_Service_commonDao_calls_singleIcon`
  - `DemoRecognitionTest.testDemo_DaoImpl_hibernateTemplate_calls_recognized`
  失败信息均为 `demo 文件应存在: ..\mybatis-plus-sql-visualizer-demo\...`；本机 demo 仓实际在 `bf0a36e2`（物理族目录为 `mybatis-visualizer-group-*`）而仓库钉版 `f98a51f7`，与 `DemoLayout` 旧布局探测不匹配，属既有环境差异、与 `src/main` 改动无关。

## 五、门禁与 CI

| 门禁 | 读数 |
|---|---|
| `parallel_tasks.py check` | 已登记 `T-FR0063CallSitePreview`（sandbox `lane-FR-0063-mapper-call-site-preview`） |
| `python -I dev-support/check-lessons-ids.py` | PASS |
| `python -I dev-support/check-changelog-entry-length.py --strict` | 检查 116 条 / 超限 0 / 最长 120 字（加条目后复跑） |
| `check-lesson-changelog-taskid.py --base 2026.12.25` | 无 D 编号（待提交后复跑） |
| 本地 `:test` 定向 + 守卫 | 70 例 0 失败 0 错误，BUILD SUCCESSFUL |
| CI `build-plugin.yml mode=gate` | **PASS** — run `51802045412`（head `ef0084348`，触发命令 `gh workflow run build-plugin.yml --ref lane/FR-0063-mapper-call-site-preview -f mode=gate -f branch=lane/FR-0063-mapper-call-site-preview`），`conclusion=success`；jobs：`build` / `agenttest` / `test (1)`~`test (5)` / `test (fast)` / `verify (243, ideaIU-2024.3.7.1-win)` / `verify (253, idea-2025.3.5-win)` / `verify (263, idea-2026.3-win)` / `verifyplugin` / `marketplace (243, ideaIU-2024.3.7.1-win)` / `marketplace (253, idea-2025.3.5-win)` / `marketplace (263, idea-2026.3-win)` / `gate` 全 success；`registry` / `publish` skipped（gate 模式预期） |

## 六、未验项与遗留

- **真机 GUI 点验**：本车道为 headless 沙盒，无 GUI 会话；点击预览/`SqlSelectionDialog` 弹窗外观未在真机手工点验。单测以 `dispatchOverrideForTest` 截获 `previewStatementTags` 入参证明「与定义处同源」，真机渲染路径由共用 `MapperMethodPreviewNavigation` 与既有 `MapperMethodPreviewLineMarkerProvider` 同一份代码保证。
- **既有 `SqlGutterLineMarkerProvider` 乐观锚**：基线实测调用行已有 1 枚 MP Wrapper 乐观锚（CENTER），本车道预览图标（LEFT）与其按 Alignment 分列共存；未修改该既有 provider 行为。
- **合并**：不 merge master / 不 tag / 不发版 / 不改 `update/update.json`（任务红线）。
