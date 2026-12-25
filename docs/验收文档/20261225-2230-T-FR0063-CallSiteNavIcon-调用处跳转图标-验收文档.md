# T-FR0063 CallSiteNavIcon —— 调用处（上一层）跳转图标 · 验收文档

- **验收日期**：2026-12-25 22:30（UTC+8）
- **范围**：官网反馈 FR-0063——Service 类里调用 Mapper 接口方法的调用行出跳转图标，点击一步跳到对应 mapper XML 语句（落点＝语句 `id` 文本）
- **立项册**：[20261225-2200-T-FR0063-CallSiteNavIcon-调用处跳转图标-开发计划.md](../开发计划/20261225-2200-T-FR0063-CallSiteNavIcon-调用处跳转图标-开发计划.md)
- **基线 / 车道**：`lane/FR-0063-mapper-impl-xml` @ master `c5ea4c288`；代码提交 `fe69f9e03`（未合 master / 未 tag / 未发版）
- **CI**：手动 `gh workflow run build-plugin.yml --ref lane/FR-0063-mapper-impl-xml -f mode=gate -f branch=lane/FR-0063-mapper-impl-xml` → run `51801297256`（head `91825b0ce`）**conclusion=success**：18 job 中 16 success + `publish`/`registry` 2 skipped（gate 模式预期）+ **0 失败**（`gate` / `test (1..5)` / `test (fast)` / `agenttest` / `build` / `verifyplugin` / 三平台 `marketplace`+`verify` 全绿）

## 一、结论速览

| 项 | 改动前 | 改动后 |
|---|---|---|
| Service 里 `userMapper.selectById()` 调用行 | 零图标（`MapperJavaToXmlLineMarkerProvider` 只锚 Mapper 接口方法声明行） | 出 `MpvsIcons.MapperMethod` 跳转图标，点击一步打开 mapper XML、光标落在语句 `id` 文本 |
| 设置页 | 只有「在调用处也显示预览图标（上一层）」 | 紧邻新增「在调用处也显示跳转图标（上一层）」，**默认关闭** |
| 多方言（`databaseId` 多变体） | — | 调用行仍只 1 枚图标，点击落首条同名语句 `id` |
| 与调用行既有预览图标 | iBatis/HQL 调用处 provider 要求被调方法有方法体 | Mapper 接口方法恒无方法体，判据天然互斥、不叠双图标 |

## 二、复现证据（改前）

- `grep -rn "callSiteNavIconEnabled\|MapperCallSiteToXmlLineMarkerProvider" src/` 改动前零命中。
- 既有 `MapperJavaToXmlLineMarkerProvider` / `MapperMethodPreviewLineMarkerProvider` 只锚声明行；既有调用处图标仅 `IbatisCallSitePreviewLineMarkerProvider`（要求方法体）与 `HqlForwardedCallSiteGutterLineMarkerProvider`（HQL 透传），均不覆盖 Mapper 接口方法。
- 夹具：`UserService.find()` 内 `userMapper.selectById()` + `UserMapper.xml` 的 `<select id="selectById">`。新开关关闭时该调用行零图标（`test默认关闭_同夹具零图标`），开启后 1 枚（`testService调用Mapper方法_调用行产出跳转图标_点击落到XML语句id`）。

## 三、改动面

| 文件 | 改动 |
|---|---|
| `src/main/kotlin/.../config/PluginSettings.kt` | `callSiteNavIconEnabled: Boolean = false`（紧邻 `callSiteSqlPreviewEnabled`） |
| `src/main/kotlin/.../config/PluginSettingsPanel.kt` | 复选框字段 + 测试入口 + `isModified`/`apply`/`reset`/`refreshGutterLineMarkers` 接线 |
| `src/main/kotlin/.../config/PluginSettingsPanelSections.kt` | 界面节紧邻预览开关加行（文案 + tooltip） |
| `src/main/kotlin/.../config/PluginSettingsFolderConfigurable.kt` | 搜索索引登记 `settings.callSiteNavIcon` / `.tip` |
| `src/main/resources/messages/MpSqlVisualizerBundle{,_zh}.properties` | 新增 2 对 i18n 键 |
| `src/main/kotlin/.../ui/gutter/GutterGroups.kt` | `MapperCallSiteToXmlLineMarkerProvider → mapperXml` 组 |
| `src/main/kotlin/.../ui/gutter/MapperCallSiteToXmlLineMarkerProvider.kt` | 新增 provider（慢趟；五道门控；点击 `OpenFileDescriptor` 落 `id`） |
| `src/main/resources/META-INF/plugin.xml` | 注册 JAVA `codeInsight.lineMarkerProvider`，紧跟 `MapperJavaToXmlLineMarkerProvider`，无私有键位 |
| `src/test/kotlin/.../ui/gutter/MapperCallSiteToXmlLineMarkerProviderTest.kt` | 新增 22 例 |
| `src/test/kotlin/.../ui/gutter/LineMarkerProviderRegistrationTest.kt` | 注册表加行（25→26） |
| `src/test/kotlin/.../config/PluginSettingsPersistenceTest.kt` | 复选框总数 54→55 |
| 文档 | 开发计划册、`docs/索引/开发计划.md`、`docs/变更记录.md`、`docs/架构设计/预览触发面清单-说明文档.md` |

## 四、自动化读数

| 项 | 读数 |
|---|---|
| 新测试 `MapperCallSiteToXmlLineMarkerProviderTest`（正向） | **22 例 0 失败 0 错误**（2026-12-25 22:25，`BUILD SUCCESSFUL in 2m 46s`） |
| 反向验证（临时摘掉 provider 里 `callSiteNavIconEnabled` 判定） | **22 例恰红 1 例**：`test默认关闭_同夹具零图标 FAILED`（`22 tests completed, 1 failed`，`BUILD FAILED in 56s`）；随后还原判定 |
| 回归第 1 次（12 类：新测试 + 注册/守卫/面板/分组/导航） | 12 类 **125 例 0 失败 0 错误 0 跳过**（`BUILD SUCCESSFUL in 1m 23s`） |
| 回归第 2 次（`--rerun-tasks`） | 12 类 **125 例 0 失败 0 错误 0 跳过**（`BUILD SUCCESSFUL in 8m 03s`） |
| 回归第 3 次（`:test --rerun`） | 12 类 **125 例 0 失败 0 错误 0 跳过**（`BUILD SUCCESSFUL in 1m 18s`） |
| `check-lessons-ids.py` | PASS |
| `check-changelog-entry-length.py --strict` | PASS（分界后 117 条 / 超限 0 条 / 最长 120 字） |
| 手动 CI gate（`build-plugin.yml` `mode=gate`，run `51801297256`，head `91825b0ce`） | **conclusion=success**：18 job → 16 success + 2 skipped（publish/registry）+ **0 失败**（2026-12-25 22:54） |

12 类清单：`GuardSelfTestCoverageMetaGuardTest`、`SettingsPanelSearchableGuardTest`、`SettingsRealityGuardTest`、`PluginSettingsPersistenceTest`、`BundleParityGuardTest`、`LineMarkerProviderRegistrationTest`、`GutterProviderSingleLookupGuardTest`、`IbatisGutterHotPathTest`、`GutterGroupsTest`、`MapperPreviewProviderOrderGuardTest`、`MapperNavigationLineMarkerProvidersTest`、`MapperCallSiteToXmlLineMarkerProviderTest`。

## 五、已知边界 / 未验项

- **未跑 GUI 真机**：沙盒里图标左右位置、点击手感与 2026.2 实际 IDE 上的外观未人工确认（本车道只做 headless 单测 + CI gate；单测平台为 2024.3.7.1）。
- **不接管 Ctrl+Alt+B**：`<definitionsSearch>` 路线按用户 2026-12-25 22:1x 拍板废止，不在本轮实施。
- **不跨层扩散**：只锚直接调用 Mapper 接口方法的调用行（`a() → b() → mapper` 的第二层调用不出图标）。
- **默认关闭是硬要求**：出厂 `callSiteNavIconEnabled = false`；state 不可读时不产出。
- 未合 master / 未 tag / 未发版 / 未动 `update/update.json` 与发行物料。
