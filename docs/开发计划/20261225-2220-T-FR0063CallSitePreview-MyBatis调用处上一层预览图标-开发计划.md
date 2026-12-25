# T-FR0063CallSitePreview：MyBatis Mapper XML 调用处（上一层）预览 SQL 图标

- 立项：2026-12-25 22:20（Asia/Shanghai）
- 来源：用户 2026-12-25 任务书（独立第二车道，FR-0063CallSitePreview）
- 状态：🟢 已实施（`62df1031e`）· CI 绿（run `51802045412`，`conclusion=success`）（车道 `lane/FR-0063-mapper-call-site-preview`，worktree `.worktrees/lane-FR-0063-mapper-call-site-preview`）
- 基线：master `c5ea4c288`
- 并行车道：`lane/FR-0063-mapper-impl-xml`（`lane-FR-0063-mapper-impl-xml`，新增默认关设置「在调用处也显示跳转图标（上一层）」+ 调用处跳转图标 provider）。写集边界：本车道**不改** `PluginSettings.kt` / `PluginSettingsPanel.kt` / `PluginSettingsPanelSections.kt` / `PluginSettingsFolderConfigurable.kt`。

## 一、背景与证据

设置项 `callSiteSqlPreviewEnabled`（设置页「在调用处也显示预览图标（上一层）」，默认 `false`）目前只作用于：

| 通道 | 文件 | 作用域 |
|---|---|---|
| iBatis 2.x `<sqlMap>` 调用处预览 | `ui/gutter/IbatisCallSitePreviewLineMarkerProvider.kt` | 调用方 → 被调方法体 → iBatis 语句 |
| HQL 透传调用处预览 | `ui/gutter/HqlForwardedCallSiteGutterLineMarkerProvider.kt` | 调用方 → 泛型 helper 透传的 HQL |

MyBatis Mapper XML 的预览图标 `MapperMethodPreviewLineMarkerProvider` 只锚在 **mapper.java 方法声明行**，不受 `callSiteSqlPreviewEnabled` 控制；Service 等调用方里 `mapper.selectById(...)` 的调用行没有任何 SQL 预览图标。

### 基线探针（只读，实施前实测）

临时探针 `src/test/kotlin/.../ui/gutter/MapperCallSitePreviewBaselineProbeTest.kt`（取证后并入正式用例矩阵删除）：

- 夹具：`mapper/UserMapper.xml`（`namespace="com.demo.UserMapper"`，`<select id="selectById">`）+ `com/demo/UserMapper.java` 接口 + `com/demo/UserService.java`（`userMapper.selectById(id)`）。
- 设置：`showGutterIcon=true`、`gutterGroupMapperXml=true`、`callSiteSqlPreviewEnabled=true`。
- 驱动：枚举 `LineMarkersPass.getMarkerProviders(JavaLanguage.INSTANCE, project)`，逐叶子调 `getLineMarkerInfo` + 整文件调 `collectSlowLineMarkers`。
- 读数（2026-12-25 22:37，基线 `c5ea4c288`，`MapperCallSitePreviewBaselineProbeTest.xml` system-out）：
  `providers=49 allMarkers=1 onCallLine=[(SqlGutterLineMarkerProvider, SQL Visualizer：预览该 Wrapper 转换的 SQL)] anchoredAtCallName=[SqlGutterLineMarkerProvider] callLine=4`
- 解读：探针断言「调用行 0 marker」实测 1 枚失败——唯一一枚是既有 `SqlGutterLineMarkerProvider`（MP Wrapper 乐观锚，`Alignment.CENTER`，与本车道无关的既有行为）；**Mapper XML 链路（`MapperMethodPreviewLineMarkerProvider` / `IbatisCallSitePreviewLineMarkerProvider` / `HqlForwardedCallSiteGutterLineMarkerProvider` / 本车道新 provider）在调用行 0 枚**，即「Service 调用 Mapper 接口方法当前无 MyBatis SQL 预览图标」成立。实施后本车道图标（`Alignment.LEFT`）与既有 Wrapper 图标（`CENTER`）按 Alignment 分列共存。
- 环境：本机 worktree 首次解析 `intellijPlatformTestClasspath` 撞 `ClosedFileSystemException` → `Could not find bundled plugin 'com.intellij.database'`；清项目侧 `.intellijPlatform` + `-Dorg.gradle.parallel=false --max-workers=1 --no-configuration-cache` 后编译/测试正常（耗时 8m39s，含首次全量编译）。

## 二、现状代码定位

| 位置 | 现状 |
|---|---|
| `ui/gutter/MapperMethodPreviewLineMarkerProvider.kt` | 方法声明行预览图标：`SQL_PREVIEW_ICON`（`/icons/sqlGutter.svg`）、`Alignment.LEFT`、tooltip `gutter.mapperMethodPreview.tooltip`；点击 handler `MapperMethodPreviewNavigationHandler` 在后台 ReadAction 调 `MapperNavigationTargets.statementTagsFor(method)`，EDT 调 `XmlSqlGutterLineMarkerProvider.previewStatementTags(project, tags, sourceLocation)`（0→false→`previewStatementTag { null }` 提示未找到；1→直出；多→`SqlSelectionDialog`） |
| `ui/nav/MapperNavigationTargets.kt:43` | `statementTagsFor(method)`：要求 `containingClass.isInterface` + `qualifiedName` 作 namespace + `!DumbService.isDumb(project)`，再 `MybatisXmlTargets.resolveStatementTags(project, namespace, method.name)`（返回全部同 id `databaseId` 变体） |
| `ui/gutter/GutterGroups.kt` | `PROVIDER_GROUP` 映射；`MapperMethodPreviewLineMarkerProvider` 归 `mapperXml`；`IbatisCallSitePreviewLineMarkerProvider` 亦归 `mapperXml`（先例） |
| `ui/gutter/XmlSqlGutterLineMarkerProvider.kt:149` | `previewStatementTags(project, tags, sourceLocation)` 共用渲染入口（0/1/多分发） |
| `META-INF/plugin.xml:284` | `MapperMethodPreviewLineMarkerProvider` 注册在 `MapperJavaToXmlLineMarkerProvider` 之前（预览恒左）；尾部 iBatis 段另有 `IbatisCallSitePreviewLineMarkerProvider` |
| `messages/MpSqlVisualizerBundle*.properties:132-133` | `gutter.mapperMethodPreview.tooltip` / `.accessible.name` 中英成对 |

## 三、方案

新增 `ui/gutter/MapperCallSitePreviewLineMarkerProvider.kt`（JAVA lineMarkerProvider，只走慢趟）：

1. **快速路径**：`override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? = null`（单行表达式体，`IbatisGutterHotPathTest` 扫描面同步扩到本文件）。
2. **慢趟门控**（顺序）：
   - `elements.isEmpty()` 早退；
   - `stateProvider()` 取 `PluginSettings.State?`：**null 或 `!callSiteSqlPreviewEnabled` 即整趟零产出**（默认关是硬要求，state 不可读不擅自亮）；
   - `!showGutterIcon` 早退；
   - `!GutterGroups.enabledFor(javaClass, state)` 早退（`mapperXml` 组）；
   - `isDumbProvider(project)` 整趟零产出（dumb 窗 `resolveMethod()` 不可靠，不乐观产出，语义同 `IbatisCallSitePreviewLineMarkerProvider`）；
   - 逐元素 `candidateCall`：`PsiIdentifier` → 父 `PsiReferenceExpression` 且 `referenceNameElement === element` → 父 `PsiMethodCallExpression` 且 `methodExpression === ref`；
   - 候选数超密度门 `maxCandidatesProvider()`（默认 2000，沿用 `IbatisCallSitePreviewLineMarkerProvider.DEFAULT_MAX_CANDIDATES` 口径）整趟放弃；
   - 趟内 `HashMap<PsiMethod, List<XmlTag>>` memo：同一 callee 每趟只调一次 `statementTagsFor`。
3. **判定**：`call.resolveMethod()`（`ProcessCanceledException` 上抛；fatal 透传；其余按 null 降级）→ `callee.containingClass?.isInterface == true` → `MapperNavigationTargets.statementTagsFor(callee)` 非空。
4. **图标**：复用 `MapperMethodPreviewLineMarkerProvider.SQL_PREVIEW_ICON`（`internal companion object` 暴露）；`Alignment.LEFT`（预览恒左，与另一车道调用处跳转图标 `CENTER` 几何分列，不依赖 provider 注册顺序）；tooltip/accessible 用新增成对 i18n 键 `gutter.mapperCallSitePreview.tooltip` / `.accessible.name`（中英 key 集一致，过 `BundleParityGuardTest`）。
5. **点击**：把 `MapperMethodPreviewLineMarkerProvider` 内私有 `MapperMethodPreviewNavigationHandler` 的通用链路提取为同文件 `internal object MapperMethodPreviewNavigation`（`navigate(project, snapshotTarget, sourceLocation, resolveTags)`），原 provider 与新 provider 共用。EDT 只取锚点快照 + 来源行号；后台 ReadAction 内 `PsiSnapshot.validate()` 后调 `resolveTags`；EDT 调 `XmlSqlGutterLineMarkerProvider.previewStatementTags(project, tags, sourceLocation)`，返回 false 走 `previewStatementTag { null }`「未找到」提示。保留源码守卫所需字面量 `previewStatementTags(project, tags, sourceLocation)` 与 `computeReadAction<List<XmlTag>, Throwable>` 在 `MapperMethodPreviewLineMarkerProvider.kt`。dumb 期点击 `DumbService.getInstance(project).runWhenSmart { … }` 重试。测试缝 `dispatchOverrideForTest` 供单测截获分发参数（不弹真模态框）。
6. **锚点互斥/共存**：
   - `MapperMethodPreviewLineMarkerProvider` 锚声明行，本 provider 锚调用行，不相交；
   - `IbatisCallSitePreviewLineMarkerProvider` 要求被调方法有方法体（`method.body != null`），Mapper 接口方法无方法体 → 自然不重叠；
   - `HqlForwardedCallSiteGutterLineMarkerProvider` 要求被调方法体里有 HQL DAO 调用 → 无方法体自然不重叠；
   - 与另一车道调用处跳转图标（`CENTER`）同行共存：预览 `LEFT` 恒在跳转左侧。
7. **注册与分组**：`plugin.xml` 在 `MapperMethodPreviewLineMarkerProvider` 注册块之后紧邻新增 `<codeInsight.lineMarkerProvider language="JAVA" …/>`（不改既有段顺序、不加任何 `<keyboard-shortcut>` / `<mouse-shortcut>`）；`GutterGroups.PROVIDER_GROUP` 紧邻 `MapperMethodPreviewLineMarkerProvider` 行加 `"MapperCallSitePreviewLineMarkerProvider" to "mapperXml"`。

## 四、改动面（写集）

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/.../ui/gutter/MapperCallSitePreviewLineMarkerProvider.kt` | 新增 provider |
| `src/main/kotlin/.../ui/gutter/MapperMethodPreviewLineMarkerProvider.kt` | 暴露 `SQL_PREVIEW_ICON`；提取共享 `MapperMethodPreviewNavigation`（含 `dispatchOverrideForTest`） |
| `src/main/kotlin/.../ui/gutter/GutterGroups.kt` | 映射行 +1 |
| `src/main/resources/META-INF/plugin.xml` | 注册行 +1（紧邻 `MapperMethodPreviewLineMarkerProvider`） |
| `src/main/resources/messages/MpSqlVisualizerBundle.properties` / `_zh.properties` | 成对 i18n 键 2 组 |
| `src/test/kotlin/.../ui/gutter/MapperCallSitePreviewLineMarkerProviderTest.kt` | 新增用例矩阵 |
| `src/test/kotlin/.../ui/gutter/LineMarkerProviderRegistrationTest.kt` | 表行 +1、计数 25→26 |
| `src/test/kotlin/.../ui/gutter/GutterProviderSingleLookupGuardTest.kt` | 扫描面 +1（新 provider 入清单） |
| `src/test/kotlin/.../ui/gutter/IbatisGutterHotPathTest.kt` | 扫描面 +1（新 provider `getLineMarkerInfo`） |
| `docs/开发计划/…本文件`、`docs/索引/开发计划.md`、`docs/变更记录.md`、`CHANGELOG.md`、`docs/验收文档/…` | 文档落账 |

不触碰：`PluginSettings.kt`、`PluginSettingsPanel.kt`、`PluginSettingsPanelSections.kt`、`PluginSettingsFolderConfigurable.kt`、`update/update.json`、发行物料。

## 五、测试矩阵

| # | 用例 | 期望 |
|---|---|---|
| P1 | Service 调用 Mapper 接口方法 + `callSiteSqlPreviewEnabled=true` | 调用行 1 枚预览图标，锚=调用名 identifier，icon=`SQL_PREVIEW_ICON`，alignment=LEFT，tooltip/accessible 走新键 |
| P2 | 点击 P1 图标 | `MapperMethodPreviewNavigation.dispatchOverrideForTest` 收到 `previewStatementTags` 同源的 tags（与 `MapperNavigationTargets.statementTagsFor(mapperMethod)` 逐项同一对象）与来源行号 |
| P3 | 同 id 多 `databaseId` 变体 | 图标仍 1 枚；点击分发的 tags 数=2（交给 `previewStatementTags` 走 `SqlSelectionDialog` 分支） |
| P4 | 多个调用点调同一 Mapper 方法 | 每调用行各 1 枚；趟内 memo 使 `statementTagsFor` 只解析一次（用计数测试缝/同 tags 引用） |
| N1 | 默认关（`callSiteSqlPreviewEnabled=false`） | 0 枚 |
| N2 | state 不可读（`stateProvider = { null }`） | 0 枚 |
| N3 | `showGutterIcon=false` | 0 枚 |
| N4 | `gutterGroupMapperXml=false` | 0 枚 |
| N5 | 非 Mapper 方法调用（普通类方法 / 接口非 mapper 方法） | 0 枚 |
| N6 | Mapper 方法无对应 XML 语句 | 0 枚 |
| N7 | dumb 窗（`isDumbProvider = { true }`） | 整趟 0 枚 |
| N8 | 锚点共存：同行同时跑 iBatis 调用处预览 / HQL 透传预览 provider | 本 provider 仅对 Mapper 接口调用产出；iBatis/HQL provider 对该调用行 0 枚 |
| G1 | 注册面：`plugin.xml` 注册块 + `GutterGroups.groupOf(...) == "mapperXml"` | 通过 |
| G2 | 快捷键：plugin.xml 新注册块附近无 `<keyboard-shortcut>` / `<mouse-shortcut>` | 通过 |
| R1 | 反向：临时关闭 provider 开关门/摘掉 provider 检查 → 新用例红 | 记录读数 |
| R2 | 回归：`LineMarkerProviderRegistrationTest` / `GutterGroupsTest` / `MapperMethodPreviewDatabaseIdDispatchTest` / `MapperPreviewProviderOrderGuardTest` / `IbatisGutterHotPathTest` / `GutterProviderSingleLookupGuardTest` / `EdtBoundedWaitGuardTest` / `BundleParityGuardTest` | 全绿 |

## 六、门禁

- `python C:/Users/USER/.zcode/cli/parallel_tasks.py check`（已登记 `T-FR0063CallSitePreview`）
- `dev-support/gradle-gate.ps1` 包裹所有 Gradle 命令；`JAVA_HOME=C:/Users/USER/.jdks/ms-17.0.19`
- 定向 `./gradlew test --tests …`（不本地跑 `testShards`/`verifyGate`）
- `python -I dev-support/check-lessons-ids.py`、`check-changelog-entry-length.py --strict`、`check-lesson-changelog-taskid.py --base 2026.12.25`（若涉 D 编号）
- `GuardSelfTestCoverageMetaGuardTest`、`SettingsPanelSearchableGuardTest`
- 全量门禁走 CI：`build-plugin.yml workflow_dispatch mode=gate`（分支 `lane/FR-0063-mapper-call-site-preview`）

## 七、风险与未验项

- **Gradle 配置期 `ClosedFileSystemException`**：本机 worktree 首次解析 `intellijPlatformTestClasspath` 撞 `Could not find bundled plugin 'com.intellij.database'`；处置为清项目侧 `.intellijPlatform` 缓存 + `-Dorg.gradle.parallel=false --max-workers=1 --no-configuration-cache`（见 `docs/memory-archive/pitfalls/pitfall-gradle-zipfs-race-retry-state-reset.md`）。
- **真机点击渲染**：单测以 `dispatchOverrideForTest` 截获 `previewStatementTags` 入参（headless 不 show 模态框）；真机预览窗口/`SqlSelectionDialog` 弹窗外观与 `MapperMethodPreviewLineMarkerProvider` 逐字节同源由共用 `MapperMethodPreviewNavigation` 保证，未在真机 IDEA 手工点验（本车道无 GUI 会话），列入未验项。
- **另一车道合并冲突**：`plugin.xml` / `GutterGroups.kt` / `docs/索引/开发计划.md` / `docs/变更记录.md` / `CHANGELOG.md` 双方均改，hunk 紧邻现有同类行、小块独立；合并时若冲突按双方新增行同时保留处理。

## 八、交付

- 分支：`lane/FR-0063-mapper-call-site-preview`
- 提交：见文末实施记录（本地提交，不 merge master / 不 tag / 不发版）
- CI：`gh workflow run build-plugin.yml --ref lane/FR-0063-mapper-call-site-preview -f mode=gate -f branch=lane/FR-0063-mapper-call-site-preview`
- 验收文档：`docs/验收文档/20261225-…-T-FR0063CallSitePreview-…-验收文档.md`

## 九、实施记录

- **基线探针**（2026-12-25 22:37，`c5ea4c288`）：`providers=49 allMarkers=1 onCallLine=[(SqlGutterLineMarkerProvider, SQL Visualizer：预览该 Wrapper 转换的 SQL)] anchoredAtCallName=[SqlGutterLineMarkerProvider] callLine=4`。探针按全量 0 枚断言失败（唯一 marker 是既有 Wrapper 乐观锚，CENTER）；Mapper XML 链路 0 枚。探针文件取证后删除，并入正式用例矩阵。
- **实现**：新增 `MapperCallSitePreviewLineMarkerProvider`（只走慢趟，`getLineMarkerInfo = null`；复用 `callSiteSqlPreviewEnabled` + `showGutterIcon` + `mapperXml` 组 + dumb 整趟零产出；图标 `SQL_PREVIEW_ICON` + `Alignment.LEFT`；点击共用 `MapperMethodPreviewNavigation` → `previewStatementTags`）；`MapperMethodPreviewLineMarkerProvider.kt` 提取共享 `MapperMethodPreviewNavigation` 并暴露 `SQL_PREVIEW_ICON`；`plugin.xml` 紧邻定义处预览注册、无快捷键；`GutterGroups` 归 `mapperXml`；中英成对 i18n 键。
- **定向测试**（`MapperCallSitePreviewLineMarkerProviderTest` 16 例 + 相关守卫 11 类共 70 例）：全绿（0 failures / 0 errors）。
- **反向验证**：临时把 `if (gutterState == null || !gutterState.callSiteSqlPreviewEnabled) return` 改为只判 null → `test默认关闭_调用行零图标` 恰红（`expected:<0> but was:<1>`，16 例 1 失败 15 通过）；恢复后全绿。
- **相关全量**（`ui.gutter.*` + 4 个守卫类）：446 例 6 失败 1 skipped——6 例全部为 `Demo*` 夹具缺失（`..\mybatis-plus-sql-visualizer-demo\...` 旧布局路径不存在，本机 demo 仓在 `bf0a36e2` 与钉版 `f98a51f7` 不一致），与本车道改动无关的既有环境红；本车道 16 例 0 失败。
- **CI**：**PASS** — `build-plugin.yml mode=gate` run `51802045412`（head `ef0084348`，2026-12-25 23:00 Asia/Shanghai 完成），`conclusion=success`；build / agenttest / test (1)~(5) / test (fast) / verify ×3 / verifyplugin / marketplace ×3 / gate 共 16 job 全 success（`registry` / `publish` 在 gate 模式 skipped）。
