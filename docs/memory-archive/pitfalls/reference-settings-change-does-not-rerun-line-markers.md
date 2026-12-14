---
name: reference-settings-change-does-not-rerun-line-markers
description: 平台不会因为插件设置变更自动重跑 line markers——让位/图标类开关切完要重开文件才生效；修法＝apply 时检测字段变化并对所有打开项目调 DaemonCodeAnalyzer.restart()
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

2026-11-25 用户真机反馈：「设置页调整让位后，idea 当前打开的 mapper 和 xml 并不会实时刷新，还得再打开一次才有效果」。

事实：`LineMarkerProvider` 的产物由 daemon 慢趟计算并缓存，**插件设置写回不会触发重算**（无 listener 的 provider 尤其如此）。所以任何「开关改变 gutter 图标产出」的配置项，apply 后都只会等下一次文件改动/重开。

修法（本仓 `PluginSettingsPanel.apply()` 已落地）：

```kotlin
val before = s.mapperNavYieldToCodeHelper
s.mapperNavYieldToCodeHelper = mapperNavYieldCheck.isSelected
if (before != s.mapperNavYieldToCodeHelper) refreshGutterLineMarkers()
// refreshGutterLineMarkers: invokeLater { openProjects.filter{!isDisposed}.forEach {
//   DaemonCodeAnalyzer.getInstance(it).restart() } }, ModalityState.any()
```

要点：

- 243 上 `DaemonCodeAnalyzer.restart()` 无参重载可用（`restart(PsiFile)` 也行）；包在 `runCatching` 里，单项目失败不阻断其它项目。
- 只在「影响图标产出的字段」变化时触发，避免无关设置改动全量重算。
- 这类刷新没有单测覆盖（依赖平台 daemon），只能真机验证——写计划时如实标注。

关联 [[project-mapper-nav-namespace-and-class-jump-20261125]]。
