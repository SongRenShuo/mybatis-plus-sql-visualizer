---
name: pitfall-new-capability-hits-repo-wide-convention-guards
description: 新增能力面（inspection/动作/设置页）时，仓内既有 convention
  守卫会连坐判红——弹窗克制红线、子页基数、元守卫登记、设置页新开关登记、布尔显示开关完整触点五类，
  都是设计内行为而非缺陷
metadata:
  node_type: memory
  type: project
  originSessionId: sess_dcd2ff4a-bd81-478b-9c1e-ead80601f0e7
---

新开一类能力面（首个 `LocalInspectionTool`、新 Action、新设置子页）时，定向套件可能全绿而**全量或合并后**被仓内既有 convention 守卫判红。2026-10-31 FR-0045 一次踩全三类：

1. **弹窗克制红线**（`convention/BannedApiSourceScanTest#模态弹窗只允许白名单内既有场景`）：扫 `src/main` 里 `Messages.show*` / `JOptionPane.show*Dialog`，白名单是**现存合法场景快照**。新动作顺手写的 5 处轻提示模态框全部判红。正解是**改实现**（轻提示/结果 → 平台 Notification，新组按「一域一组」惯例；落盘失败的降级展示 → `LightVirtualFile` 在编辑器打开，既不落盘也不弹框），只有「用户必须选择或知情确认」才加白并在调用点写场景依据。
2. **设置页子页基数**（`config/PluginXmlStructureGuardTest` + `PluginSettingsFolderConfigurableTest`）：把子页数写死成字面量（如 `children.size == 8`）。两个并行分支各自 7→8，**合并后实际是 9**，两处断言同时红。并行实施时这类「基数断言」必须由主控在合并后统一改正，不能各分支自洽就算完。
3. **元守卫登记**（`convention/GuardSelfTestCoverageMetaGuardTest`）：新增文件名含 `Guard` 的测试类必须登记进 `GUARD_CLASSES`，否则元守卫红；新增源码级接线守卫时还要在登记项里写「灵敏度说明」（摘掉生产分支后由哪条用例红）。
4. **设置页新开关的两处登记**（2026-11-05 立项 T-LogMethodName 时核对，同日实施复核）：`SettingsPanelSearchableGuardTest` 断言真实面板上每个控件文案都能在搜索索引里命中，而 `buildSearchableFields()` 是手写清单——新复选框不登记就红；`UNINDEXED_SWITCH_KEYS` 是既有缺口台账，注释写明「新增开关禁入④」，把新键塞进去等于伪造已登记。同时 `PluginSettingsPersistenceTest` 用字面量断言复选框总数（当前 47），新增一个即 48，并要在上方注释链补一行来源。

**Why**：这三类守卫的判据都是「仓内既有约定的快照」，新能力天然落在快照外；它们的价值恰恰在于逼新代码显式表态（改实现 / 加白写理由 / 登记灵敏度），而不是绕过。

## ⑤ 布尔显示开关的完整触点（2026-11-05 T-LogMethodName 实施实证）

`PluginSettings.State` 加字段 → 面板复选框字段（`PluginSettingsPanel`）→ `SECTION_SQL_LOG` 面板行（`PluginSettingsPanelSections`）→ `isModified`/`apply`/`reset` 三向绑定 → `buildSearchableFields()` 登记 → 双语 `settings.log.*`（base + `_zh`）→ 复选框总数断言（47→48 + 注释链补来源）。**`SettingsIO` 不纳入**：与 `logTimestampEnabled`/`showDurationInLogList` 同族显示项一致（导出面是功能配置子集）。若该开关影响被缓存的列表片段，还要加缓存键维度（见下）。

**How to apply**：动这类能力面时把这四条列进收口自检清单。设置类改动另有一个不在守卫视野里的同族陷阱——新设置若影响列表头部片段，必须加进 `HeaderStaticCacheKey` 维度，否则开关切换后命中旧缓存，表现为「设置改了没反应」（见 [[project-log-method-name-20261105]]）。子代理只跑定向时明确告诉它「基数断言只需本分支自洽，合并由主控统一」，避免它把 8 改成 9 又引冲突。相关：[[pitfall-guard-covers-audited-targets]]、[[pitfall-guard-expectation-drift-latent-red]]、[[pitfall-platform-ui-tests-not-in-testfast]]。
