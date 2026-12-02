---
name: project-robot-server-in-ui243-sandbox
description: UI243 验收沙盒装 robot-server 的正解——机制 A（gifRobotServer 解耦 gifRecord），机制
  B（config/plugins）被 idea.plugins.path 钉死否决
metadata:
  node_type: memory
  type: project
  originSessionId: sess_13bd728a-c47f-4204-a267-f528b9f57f9d
---

2026-10-18 实测：给 `MPSV-MasterMerge-UI243` 沙盒装 robot-server 0.11.23 的**唯一可行路线=build.gradle.kts 的 localPlugin（机制 A）**。

**否决项（勿再试）**：拷进沙盒 `config/plugins/` **不在加载路径**——`idea.log` JVM 参数实证 runIde 显式钉死 `-Didea.plugins.path=<沙盒>/plugins`（prepareSandbox 每次重建该目录，手工拷贝还会被清）。idea.log 零 robot 痕迹、8580 拒连即为判据。`-Didea.plugins.path=` 覆盖会让主插件消失（旧坑）。

**正解**（提交 `f1ed75d9`）：
1. `build.gradle.kts:171` 的 gate 从 `if (gifRecord && gifRobotServer)` 改为 `if (gifRobotServer)`（gifRecord 会切 262 平台+GifFresh 沙盒，UI243 不能用）；
2. `record/robot-plugins/robot-server-plugin` 拷进 **dev 工作树**同路径（`.gitignore` 已忽略）；
3. `.local/start-ui243.ps1` 的 runIde 命令加 `-PgifRobotServer=true`；
4. 重启后判据：`python record/robot.py probe` 返回根节点数（实测 324）与 IdeFrameImpl 1920×1080；端口 **8580**（默认，只绑 127.0.0.1，与 demo 8081/8082 不冲突）。

**探针侧注意**：`_robot_ok_cache` 进程内缓存——已经报过「不可用」的旧进程要重开；IDE 刚起 ~2 分钟内索引忙时 4s 探活可能超时，误报「robot 未启」。robot 对 **JBPopup 弹出菜单项不可达**（U19 的「更多」菜单项反复失败即此）——菜单项用几何坐标点，别等文本命中。
