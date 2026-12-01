---
name: project-notify-tune-20261111
description: T-NotifyTune（20261111 立项，仅出计划未动生产码）——券A 方言死路主动提示（标题改「SQL
  方言未能确定」不带 MyBatis）+ 券B 首次捕获引导降频（根因＝alreadyGuided 只活在本 IDE 进程）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_dedb9207-8eaa-4e2c-bb59-149d33fbf86a
---

# T-NotifyTune：方言死路提示（券 A）+ 首次捕获引导降频（券 B）（20261111 立项）

- 交付物：**只出计划，未动生产码**。计划=`docs/开发计划/20261111-1254-T-NotifyTune-方言死路提示与首次捕获引导降频-开发计划.md`（已登记 `docs/索引/开发计划.md` 表首）。券 A 原名 T-DialectGapTip，同日并入券 B 后改名并**删除旧文件**（索引行整行替换，旧名零残留）。

## 券 A：方言死路主动提示

- 来源：用户贴 MyBatisCodeHelper-Pro 气泡「Mybatis文件的sql方言未配置 …… 配置 / 当前项目不再提示」，问「吸取精华」。MCBHP 官网是 docsify SPA，WebFetch 拿不到正文。
- 照抄**形态**不抄语义：主动（打开文件时）／说后果／一键到修／「本项目不再提示」。MCBHP 方言必须显式配置，本插件默认智能推断（`dialectAuto=true`）⇒ 提示只在 `UNAVAILABLE` 且无方言名时出，不阻断功能。
- **标题用户点名改**：「SQL 方言未能确定」，**不能带 MyBatis**——插件覆盖 MyBatis / MyBatis-Plus / MPJ / iBatis 2.x / MBG / JPA-HQL（Pages）/ JdbcTemplate / 通用 XML 内联 SQL。这是用户明确的产品文案口径：不得把插件窄化成 MyBatis。
- 连带改动：`OnboardingAnchorTip.anchorHintHit`（`:157`）是 MyBatis/iBatis 口径，JdbcTemplate 与 JPA `@Query` 文件根本不会触发 ⇒ 本券另写专用判定（补 `JdbcTemplate`/`queryForList(`/`@Query`/`@NativeQuery`/`<sqlMap`），**不把 `anchorHintHit` 改成超集**（免污染首用引导误报面）。
- 现状缺口：`DialectRegistry.decision(...)`（`sql/Dialect.kt:1320`）已算得出 `MANUAL/RESOLVED/AMBIGUOUS/CONFLICT/UNAVAILABLE`，但只有两处**被动内联**呈现（`config/DialectSettingsStatusText.kt`、`ui/DialectPreviewStatusText.kt`，UNAVAILABLE 硬回退 MySQL）。
- 复用件：`OnboardingAnchorTip` 的 `ProjectActivity + FileEditorManagerListener.fileOpened` 形态；「去设置方言」复用 `PluginSettingsFolderConfigurable` 的定位高亮链（现只有 log 专用 `openSqlLogSettingsFocused(:490)`，须新增通用 `openSettingsFocused(pageId,hint)` → `ID_PREVIEW` 方言行，hint 取 bundle 键 `settings.dialect`）；复用 `preview` 通知组，不新增通知组/模态。
- 门禁：开关 `dialectTipEnabled`（默认开）+ 本项目永久抑制 `dialectTipSuppressedProjects` + **每安装一次性** `dialectTipShown` + 让位于 `OnboardingAnchorTip`。

## 券 B：首次捕获引导降频（用户 20261111：「捕获到第一条 sql 的提示有点高频了」）

- **根因（代码实证）**：`FirstCaptureGuide.alreadyGuided` 是 companion `@Volatile`（`log/FirstCaptureGuide.kt:29`），门禁 `shouldGuide = !alreadyGuided && bufferCount==1`（`:68`）——**只活在本 IDE 进程**，所以每次重启 IDE / 拉一次 runIde 沙盒就再弹一次，不是「每安装一次」。`resetForTest()` 仅测试用。
- 另两处放大：同一回调里并列 `maybeAutoShow()`（`SqlLogManager.kt:200-203` 的 `buffer.onEntryAccepted`、`:249`，`logAutoOpenOnCapture` 默认开、60s 防抖）⇒ 两条「看这里」同瞬间叠加，而气球文案还说「已收录到日志工具窗」（窗已开时是废话）；且该引导**至今无开关**（红线文档 2026-10-28 复核已点名「归属未定性」）。
- 降频四步：B1 持久化 `firstCaptureGuideShown`（对齐 `onboardingAnchorTipShown`）；B2 `maybeAutoShow` 改为返回「是否真展开」，生效则跳过气球（气球退化为未自动开窗时兜底）；B3 工具窗已可见即跳过；B4 补 `firstCaptureGuideEnabled` 开关（补红线准入第 3 问）。默认用户装好后至多看到一次。
- ⚠️ 待用户确认频率形态：若是**同一 IDE 进程内**重复弹，还有第二条路径——插件动态重载会重置 companion，需另查。

## 决策点（未拍板按推荐）

D-1 仅 `UNAVAILABLE`（推荐）｜含 AMBIGUOUS/CONFLICT；D-2 跳插件方言行 `ID_PREVIEW`（推荐）｜平台 `SQL Dialects`；D-3 本项目永久+每安装一次性（推荐）；D-4 让位首用引导（推荐）；D-5 每安装永久（推荐）｜每项目｜每会话；D-6 auto-open 生效时跳过气球（推荐）｜都保留；D-7 两开关默认开（推荐）。

## 待验证前提（P-1~P-6）

`fileOpened` 里算 decision 的成本（含 `DataSourceUrlProbe.candidateDialects` TTL 缓存；重则改预览/设置打开时触发）／headless 动作不抛／hint 随语言取同一 bundle 键／抑制用项目路径哈希 / `@State` 新五字段反序列化默认值（`MutableList` 须给可变实例防 null）／「自动展开是否真生效」取数口径（`maybeAutoShow` 现无回执，不能只靠 `isVisible`）。

验收 V-1~V-5：真机三条 + headless 决策矩阵 + 反向（摘 `UNAVAILABLE` 判定必红、摘券 B 持久化档必红）。

相关：[[project-dialect-gate-ux]]（定位到方言设置的先例）、[[pitfall-settings-tree-instantiation-in-hot-path]]、[[pitfall-single-line-table-edit-prefix-match]]（本次索引行整行替换的实操依据）、[[project-rollback-snapshot-preexec-20261111]]（同期另一「只出计划」任务）。