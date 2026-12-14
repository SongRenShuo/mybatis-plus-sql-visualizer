---
name: pitfall-sandbox-jar-contents-not-version
description: 判「用户手上的插件包有没有某条修复」只能扫包内类/字节与内容，版本号与文件 mtime 都不是判据；发行 zip 的类在嵌套插件 jar 里（直接 grep zip 恒 0），且打「含修复的包」必须从 origin/master 干净树打，否则把别的会话 staged 的半成品编进去
metadata:
  node_type: memory
  type: project
  originSessionId: sess_f586a157-4652-4c9d-b73f-14df449f2952
---

用户报「还是复现」时，判他跑的是不是含修复的包，必须拿产物取证：扫插件 jar 的类表（`zipfile` 列名即可）或以行为差异为准。**版本号不能当判据**——`runIde` 每次启动按当前源码构建部署到沙盒，`plugin.xml` 里的版本号没人动就仍是旧号，「版本号没变」与「代码是旧的」是两件事；发行 zip 同理（本地打与 CI 打包版本号相同）。

**Why:** T-IbatisParamClassQuote（2026-11-11）第一轮我据沙盒日志的 `2026.11.12-beta.2` 判定「包不含本轮修复」并让用户重装；第二轮扫 jar 才看到 `IbatisParameterClassResolver.class` 已在包内（用户重启过沙盒）。版本号相同掩盖了「新代码已上线」，白耗一轮，还把用户引向去看包版本。

**How to apply:** 沙盒路径 `.intellijPlatform/sandbox/<插件名>/IU-*/plugins/<插件名>/lib/*.jar`；判据脚本 `python -c "import zipfile,glob;print([n for n in zipfile.ZipFile(glob.glob('.../*.jar')[0]).namelist() if '目标类' in n])"`。要区分新旧包也可以看行为差异，别只看版本号或 jar 时间戳。

## 发行 zip：类在嵌套插件 jar 里（2026-11-26 实测）

`buildPlugin` 产物是 `<plugin>/lib/<plugin>-<ver>.jar`。直接 `unzip -l <dist zip> | grep 类名` **恒 0**（zip 条目只有 jar 文件名，类在 jar 内部）；本轮据此误判「包里没有新类」，白查一轮。正解：

```
unzip -p <dist zip> "<plugin>/lib/<plugin>-<ver>.jar" > /tmp/pkg.jar
unzip -l /tmp/pkg.jar | grep <目标类>
```

两个同源假阴性：
- `unzip -l build/libs/mybatis-plus-sql-visualizer.jar` —— 实际文件名带版本后缀（`…-2026.11.26-beta.2.jar`），路径不存在时 `unzip -l` 报错被 `grep -c` 吞成 0。
- distribution zip / jar 的**文件 mtime 是 reproducible-archive 的固定时间戳**（本轮显示 15:55 而构建发生在 16:3x），不能拿 mtime 判「包是不是刚打的」，只能看内容。

## 打「含修复的包」必须从干净树（2026-11-26）

主工作树常有别的会话 staged 的在途改动（`git status --short` 首列 `A `/`M `），`buildPlugin` 会把工作树状态编进 zip → 包内混入半成品。做法：`git worktree add .worktrees/<name> -b tmp-<name> origin/master`（先 `git ls-remote` 确认远端 tip 已含目标提交）→ 在该树 `./gradlew -g <可用 home> buildPlugin`。本轮产物 `…/build/distributions/mybatis-plus-sql-visualizer-2026.11.26-beta.2.zip`，包内已验新类 3 个 + `plugin.xml` 注册顺序正确。

相关：[[pitfall-conservative-fallback-needs-real-data]]、[[project-mapper-method-sql-preview-20261125]]、[[reference-line-marker-provider-order-and-icon-order]]。