---
name: reference-real-ide-2026.3-log-and-build-probe
description: 用户真机 IDEA 2026.3 的日志/在役插件取证口径——log 在 Local 不在 Roaming、jar 常量池验重载 +
  MPV-Build 判构建、预览期告警不落日志、gh 读 CI 用 .local 令牌
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_76f10071-704d-480c-be5c-0d8ff4f786f3
---

# 用户真机 IDE 2026.3：日志位置、在役构建取证、常见噪声归属

**日志**：`C:\Users\USER\AppData\Local\JetBrains\IntelliJIdea2026.3\log\idea.log`（**Local**，不是 Roaming）；上次会话在同目录 `idea.1.log`，`restarter.log` 记热更新重启。Roaming 下同版本目录只有 `config/`、`plugins/`。

**在役插件取证**（判「用户跑的是哪个构建」，比问用户可靠）：
- 安装目录 `%APPDATA%\JetBrains\IntelliJIdea2026.3\plugins\mybatis-plus-sql-visualizer`，`lib\*.jar` 的 mtime ≈ 安装时刻；`build/distributions/*.zip` 的 mtime ≈ 本地构建时刻。
- jar `META-INF/MANIFEST.MF` 的 `MPV-Build` = 构建毫秒时间戳（每次构建唯一），换成本地时间即可与提交时间对齐。
- 判「某方法改动是否在包里」：读 jar 内 class 的常量池字节找方法描述符（零依赖 python `zipfile` + `in` 判断），例如 `(Ljava/util/Collection;Lcom/intellij/openapi/project/Project;Ljava/util/List;)` 在场即说明新重载已编译进去。比 `javap` 省事，不受本机默认 JDK8 读不了高版本 class 的限制。

**预览期告警不落日志**：`静态常量 …求值为空`、`条件表达式无法求值` 这类都只进面板 `xmlErrors`（`PreviewResult.warning` 只含基线告警，`includeRenderErrors=false`），代码里没有任何把它写 Logger 的路径 ⇒ `idea.log` 只能证「构建版本 + 链路无异常 + 性能读数」，界面结论必须靠用户目测，回答时要显式说清这条边界。

**已知噪声归属**（2026-11-16 2026.3 实测）：
- `Suppressed a frequent exception logged for the 2nd time: createEditor path` / `releaseEditor path` —— 我们自己 `SqlPreviewPanelEditorLifecycle.kt:658/1181` 打的诊断 `Throwable` 被平台节流，零功能影响。
- SEVERE `(EDT) ExtensionPoint listener … took too long: 811.1ms` —— 栈全在 `DynamicInstallSupport.unloadAndInstallOnEdt → PluginInstaller.installAndLoadDynamicPlugin → DynamicPlugins.loadPlugin`，免重启热更新固有成本。
- `'cn.song.mybatisplus.visualizer.log.toolbar' toolbar manual update is ignored` —— `SqlLogPanel.buildToolbar → updateSortButtonText → refreshSortAction → updateActionsImmediately` 在 `addNotify` 之前手动刷新，平台忽略并记 WARN。推荐清（无操作、纯污染我方 0 WARN 读数），改法与验证点见 [[pitfall-toolbar-refresh-before-addnotify-warn]]。
- 其余成片 WARN（`JsonTreeFileEditorProvider dumb-aware`、`Migrate … to ProjectActivity`、ACP agent）都是别家插件。

**读 CI**：`gh` 未登录时用 `GH_TOKEN=$(python -c "import json;print(json.load(open('.local/github-token.json'))['github_personal_access_token'])") gh run list/watch <id> --exit-status --interval 20`；`gh run view <id> --json jobs --jq '.jobs[] | "\(.name): \(.conclusion)"'` 逐腿核。

**并行车道**：master 工作树可能同时被别的会话提交。`git log origin/master..HEAD` 能看出哪些提交不是自己的——别人的在途提交不要顺手推出去（推一笔就等于替它发布）；工作树里出现别人未提交的 `src/main` 改动时也不要跑 gradle，否则读数里编进它的在途代码。
