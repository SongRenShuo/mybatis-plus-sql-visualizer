# T-FR0063 · 调用处（上一层）跳转图标 · 开发计划

- **立项**：2026-12-25 22:00（Asia/Shanghai）
- **来源**：官网反馈 FR-0063（提交人 javalover123，2026-12-25 15:31，IDE 2026.2，插件 v2026.12.21）。官方 15:59 回帖问入口与期望；提交人 21:42 澄清：「是 Service 类里面，调用 xml 对应的 Mapper接口方法，选择 Implementation(s) 时，一步跳到 xml实现」。
- **状态**：✅ 已实施 · 已合入 master（2026-12-26 merge `8d7e55fc5`，gate run `51830878318` 全绿；车道 `lane/FR-0063-mapper-impl-xml`；未 tag / 未发版）
- **拍板**：用户 2026-12-25 22:1x 方向变更——不做 `<definitionsSearch>` / Ctrl+Alt+B 路线，改为「参考设置中的『在调用处也显示预览图标（上一层）』，新增一个默认关闭的设置『在调用处也显示跳转图标（上一层）』」。

## 一、背景与需求

用户在 Service 类里对 Mapper 接口方法的调用点（`userMapper.selectById()`）触发 Ctrl+Alt+B
（Navigate → Implementation(s)）时，由于 MyBatis Mapper 由 JDK 动态代理实现、无 Java 实现类，
IDE 找不到实现或停在 Java 接口。需求：在该调用行给出**跳转图标**，点击一步跳到对应 mapper XML
语句（落点 = 语句 `id` 文本，与 Ctrl+B 同口径）。

先前评估过的 `<definitionsSearch>` 扩展点方案（主控 javap 已在 2024.3.7.1 / 2026.2.1 / 2026.3
三个平台确认存在）按用户拍板作废，不在本轮实施。

## 二、复现证据（改前）

- `grep -rn "callSiteNavIconEnabled\|MapperCallSiteToXmlLineMarkerProvider" src/` 改动前零命中——
  插件此前没有任何「调用处 → Mapper XML 语句」图标入口；Service 调用行上无跳转图标。
- 既有 `MapperJavaToXmlLineMarkerProvider` 只锚 **Mapper 接口方法声明名**（`PsiMethod.nameIdentifier`），
  不覆盖调用方；`MapperMethodPreviewLineMarkerProvider` 也只锚声明行。
- 既有调用处图标只有 `IbatisCallSitePreviewLineMarkerProvider`（iBatis 预览，要求被调方法有方法体）
  与 `HqlForwardedCallSiteGutterLineMarkerProvider`（HQL 透传），均不覆盖 Mapper 接口方法。
- 复现形态（夹具）：`UserService.find()` 内 `userMapper.selectById()` 调用行 + `UserMapper.xml`
  的 `<select id="selectById">`；改动前该调用行零图标（新增用例 `test默认关闭_同夹具零图标` 与
  `testService调用Mapper方法_调用行产出跳转图标_点击落到XML语句id` 成对钉住开关语义）。

## 三、方案

### 3.1 新设置（默认关闭）

- `PluginSettings.State.callSiteNavIconEnabled: Boolean = false`，紧邻 `callSiteSqlPreviewEnabled`。
- 设置页界面节新增复选框，文案 `settings.callSiteNavIcon = 在调用处也显示跳转图标（上一层）`
  （中英 bundle 成对补齐，紧邻 `settings.callSitePreview`），tooltip `settings.callSiteNavIcon.tip`。
- 设置面板五处接线照抄 `callSiteSqlPreviewCheck`：`isModified` 比对、`apply` 旧值捕获 + 写回 +
  变化时 `refreshGutterLineMarkers()`、`reset` 回填；`PluginSettingsPanelSections` 紧邻预览开关加行；
  `PluginSettingsFolderConfigurable.buildSearchableFields()` 同步登记搜索索引。

### 3.2 新 gutter provider：`MapperCallSiteToXmlLineMarkerProvider`

放 `src/main/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/`，`<codeInsight.lineMarkerProvider
language="JAVA">` 注册在 `MapperJavaToXmlLineMarkerProvider` 之后，不声明私有键位。

- **锚点**：调用表达式方法名的叶子 identifier（`PsiMethodCallExpression.methodExpression.referenceNameElement`）。
- **判定**：`resolveMethod()` → 被调方法 `containingClass.isInterface` →
  `MapperNavigationTargets.statementTagsFor(method)` 非空（复用单一事实源，含 `databaseId` 变体、
  dumb 态返回空、非接口返回空）→ 产出图标。
- **图标**：`MpvsIcons.MapperMethod` / tooltip `gutter.mapperMethod.tooltip` / accessible name
  `gutter.mapperMethod.accessible.name`（与 `MapperJavaToXmlLineMarkerProvider.buildMethodMarker` 同款）。
- **点击**：重做解析 → 取首条语句标签的 `MapperNavigationTargets.statementAnchor`（`id` 文本 token）→
  按文档行/列 `OpenFileDescriptor(...).navigate(true)`，光标落在 `id` 文本上。
- **门控**（顺序）：`callSiteNavIconEnabled` 显式读到 `true`（state 不可读不产出）→ `showGutterIcon`
  总闸 → `GutterGroups.enabledFor(javaClass, state)`（登记 `mapperXml` 组，不新增组）→
  `DumbService.isDumb(project)` 整趟零产出 → 竞品让位门（`mapperNavYieldToCodeHelper` +
  `MyBatisCompetitorGate`，与 `MapperJavaToXmlLineMarkerProvider` 同口径）。
- **只用慢趟**：`getLineMarkerInfo` 恒 `null`（单行），全部工作在 `collectSlowLineMarkers`。
- **锚点互斥**：同锚点的 iBatis/HQL 调用处 provider 都要求被调方法有方法体，Mapper 接口方法恒无方法体，
  判据天然互斥，不会同一调用行叠双图标（测试钉住）。

## 四、改动面

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/.../config/PluginSettings.kt` | 新增 `callSiteNavIconEnabled = false` |
| `src/main/kotlin/.../config/PluginSettingsPanel.kt` | 复选框字段 + 测试入口 + isModified/apply/reset 五处接线 |
| `src/main/kotlin/.../config/PluginSettingsPanelSections.kt` | 界面节新增开关行 |
| `src/main/kotlin/.../config/PluginSettingsFolderConfigurable.kt` | 搜索索引登记 |
| `src/main/resources/messages/MpSqlVisualizerBundle{,_zh}.properties` | 新增 2 对 i18n 键 |
| `src/main/kotlin/.../ui/gutter/GutterGroups.kt` | provider 归 `mapperXml` 组 |
| `src/main/kotlin/.../ui/gutter/MapperCallSiteToXmlLineMarkerProvider.kt` | 新增 provider |
| `src/main/resources/META-INF/plugin.xml` | 注册 JAVA lineMarkerProvider（紧跟 Mapper 跳转 provider） |
| `src/test/kotlin/.../ui/gutter/MapperCallSiteToXmlLineMarkerProviderTest.kt` | 新增测试类 |
| `src/test/kotlin/.../ui/gutter/LineMarkerProviderRegistrationTest.kt` | 注册表加行，读数 25→26 |
| `src/test/kotlin/.../config/PluginSettingsPersistenceTest.kt` | 复选框总数 54→55 |

## 五、验收标准

1. Service 调用 Mapper 接口方法行产出 1 枚跳转图标（`MpvsIcons.MapperMethod`），点击后打开对应
   mapper XML 且光标落在语句 `id` 文本；`databaseId` 多变体时调用行仍 1 枚、点击落首条语句。
2. 新开关默认 `false`；关闭时同夹具 0 图标；`showGutterIcon` 关 / `mapperXml` 组关 / dumb 态 /
   竞品让位开启均 0 图标。
3. 普通类方法调用、Mapper 方法无对应 XML、项目无 mapper XML、XML 只有 `<sql>` 片段均 0 图标；
   与 iBatis 调用处预览图标互斥。
4. 设置面板勾选/取消：`isModified` / `apply` 写回 / `reset` 回填正确；`apply` 变化触发
   `refreshGutterLineMarkers()`；文案含「上一层」。
5. `plugin.xml` 注册在场且注册段无 `keyboard-shortcut` / `mouse-shortcut`。
6. 既有守卫全绿：`GuardSelfTestCoverageMetaGuardTest`、`SettingsPanelSearchableGuardTest`、
   `LineMarkerProviderRegistrationTest`、`GutterProviderSingleLookupGuardTest`、`IbatisGutterHotPathTest`、
   `BundleParityGuardTest`、`PluginSettingsPersistenceTest` 等。

## 六、边界与未验项

- 不做 Ctrl+Alt+B（`definitionsSearch`）接管——按用户拍板废止。
- 不做跨层（`a() → b() → mapper`）扩散：只锚直接调用 Mapper 接口方法的调用行。
- GUI 真机（沙盒里看图标左右位置与点击手感）未跑；本车只做 headless 单测 + CI gate。
- 无 Java 实现类 / 有 Java 实现类两种场景的调用行图标行为相同（只看被调方法是否 Mapper 接口方法）。
