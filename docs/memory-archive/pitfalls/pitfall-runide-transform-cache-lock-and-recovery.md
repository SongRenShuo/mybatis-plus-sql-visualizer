---
name: pitfall-runide-transform-cache-lock-and-recovery
description: runIde 报「Unable to delete directory …\transforms\<hash>」的真因是沙盒 IDE
  崩溃把 hs_err/replay 日志写进了 transform 输出目录（Gradle 判其失效要重解压），删除又被主 IDE/Kotlin
  daemon/孤儿 javac worker 占着的 jar 挡住；含三层修法、doctor
  脚本入口，以及两个平台事实（ProcessHandle.commandLine 全空要用 WMI、预编译脚本顶层 val 会炸配置缓存）
metadata:
  node_type: memory
  type: project
  originSessionId: sess_81c30b1f-5647-4652-9a8c-ac6108785ee0
---

2026-11-26 实测（用户报「沙盒启动失败，应该是有锁」）。仓库侧已落 `docs/LESSONS.md` L109，此处存可复用的操作口径。

## 根因链（锁只是表象）

1. `runIde` 沙盒 JVM 的工作目录**就是平台解压目录** `~/.gradle/caches/<ver>/transforms/<hash>/transformed/ideaIU-*`（本机 `~/.gradle` 是 `F:\gradle-home` 的 junction）。
2. 它崩溃时 HotSpot 默认往当前目录写 `hs_err_pid<pid>.log` 与 `replay_pid<pid>.log`（本轮 12:21 是 `Chunk::new` malloc 失败的提交量耗尽）。Gradle 校验 transform 输出快照发现外来文件 → 判失效 → 下次求值 `runtimeDirectory` 整目录删掉重解压。
3. 删除被占住的 jar 挡住：主 IDE 窗口 + 它的 Kotlin compile daemon + 沙盒退出后残留的 `ExternalJavacProcess` 孤儿。报错面只有「Failed to query the value of task ':runIde' property 'runtimeDirectory'」，字面看不出与崩溃有关。

## 三层修法（已在 buildSrc 落地）

- 崩溃统计改道：`buildSrc/src/main/kotlin/mpv-runide.gradle.kts` 的 T-TransformLockGuard，给 `runIde`/`runIdeHotSwap` 传 `-XX:ErrorFile=` / `-XX:ReplayDataFile=` → `build/hs-err/`。
- 沙盒退出自动收尾：`sandboxCacheHygiene` 任务挂两任务的 `finalizedBy`（正常退出/崩溃/失败都跑）。
- 一键体检/修复：`dev-support/gradle-transform-doctor.ps1`（不加参数=只读体检；`-Fix`=杀孤儿＋回收 `*.locked-*`＋把污染目录改名挪开）。

## 可复用的四条硬事实

- **判孤儿只能用「父进程是否存活」**（`Get-CimInstance Win32_Process` 取 `ParentProcessId` 再查该 PID 是否在册），按「今天之前启动」筛会漏掉当天崩溃留下的那批——它们正是下次重解压的阻塞者。classpath 分隔符正反斜杠两种都有，匹配要都覆盖。
- **`ProcessHandle.Info.commandLine()` 在本机对所有进程返回空**（连 Gradle daemon 自己是 `cmdLen=0`），Java 侧认不出进程身份；进程识别一律走 WMI。
- **预编译脚本的顶层 `val` 会让配置缓存爆炸**：它变成脚本类字段，`CommandLineArgumentProvider` 闭包随之捕获脚本实例 → `cannot serialize Gradle script object references`。参数路径要写成任务块内的局部 `val`。
- **Windows 允许改名「里面有打开文件」的目录**，所以撞锁时不必关用户 IDE：把 `<hash>` 改名 `<hash>.locked-<stamp>`，Gradle 下次在原路径重解压；回收旧停放目录要判锁，删不掉就留着（一份约 2.7GB，别让它无限堆积）。
- 查占用者用 Restart Manager（`rstrtmgr.dll` 的 `RmStartSession`/`RmRegisterResources`/`RmGetList`，PowerShell 里 `Add-Type` 内嵌 C#），比猜进程可靠。

## 2026-11-26 补：`:test` 的同一形态与绕行办法

- 同一句 `Unable to delete directory '…/transforms/<hash>'` 也会在 **`:test` 的配置阶段**出现
  （`Could not determine the dependencies of task ':test'` → `A build operation failed`），字面与
  runIde 无关。先看 `transformed/ideaIU-*/lib` 的 jar 数：只剩 `app.jar` / `app-client.jar` 就是半成品
  （并发构建被中断）。
- 占用者可能是**用户主 IDE 的 GUI launcher**（Restart Manager 点名，持有 `lib/app.jar`）——不能杀；
  此时 `rm -rf` 与 `mv` 都 Permission denied（与「Windows 允许改名含打开文件的目录」相反：目录本身被
  句柄锁住时改名也失败）。
- 绕行（无需关 IDE）：新建独立 `GRADLE_USER_HOME`（如 `F:/gradle-home-pv`），
  `caches/modules-2` 与 `wrapper` 用 junction 指向旧 home，复制 `gradle.properties` 与 `init.d`，
  然后 `./gradlew -g F:/gradle-home-pv …` —— 新 home 会在自己的 transforms 目录重新解压平台
  （约 4–7 分钟 + 4.6GB），依赖缓存走 junction 不重下。
- 半成品也可**就地补齐**：平台 zip 在 `modules-2/files-2.1/idea/ideaIU/<ver>/<sha>/ideaIU-<ver>-win.zip`，
  对 transform 目录 `unzip -n`（跳过被占的两个 jar）补其余 2268 个文件即可跑通；但 Gradle 之后仍可能
  判定输出与记录不一致而要求重建——治本还是等 IDE 释放后让它重建。
- 孤儿 `ExternalJavacProcess`（父进程已死）可安全 `Stop-Process`，它们常是 `jbr/bin/*.dll` 的持有者。

相关：[[project-pending-plans]]、[[parallel-build-resource-rules]]（起沙盒时别叠全量测试/构建校验，崩溃本身多是内存提交量耗尽）、[[project-mapper-method-sql-preview-20261125]]（本轮测试通道记录）
