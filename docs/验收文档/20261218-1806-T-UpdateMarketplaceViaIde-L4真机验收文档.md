# T-UpdateMarketplaceViaIde · L4 真机验收文档（正式版更新改走 IDE 插件市场）

- **验收时间**：2026-12-18 17:41–18:06（Asia/Shanghai）
- **验收基线**：master `7eaf2061d`（合流 `a6c6ffe22` + 回填 `7eaf2061d`）
- **验收环境**：`./gradlew runIde` 沙盒 `SQLV-ACCEPT-UPDMARKET`，平台 **IU-2024.3.7.1（243）**，插件构建版本 `2026.12.1`（`-Pversion=2026.12.1` 临时覆盖，目的：让 Marketplace 探测到的正式版 2026.12.18 高于当前版本）；`mpvs.update.manifest.url=http://127.0.0.1:8765/update.json`（本地清单：`2026.12.1` → Gitee 判 UpToDate → 市场探测胜出 → `ManifestSource.MARKETPLACE`）；沙盒 `config/options/mp-sql-visualizer.xml` 设 `autoCheckUpdate=true`
- **验收人**：Alma（robot-server 组件定位 + pyautogui 点击 + 全屏截图 + idea.log 对账）
- **窗口**：IDE 最大化（SW_MAXIMIZE）+ 置顶（HWND_TOPMOST）操作，减少干扰

## 一、结论先行

| 项 | 结论 | 证据级别 |
|---|---|---|
| U1 Marketplace 通知「立即安装」→ T1 直接触发 IDE 更新 | **PASS** | 真机 GUI 实测 + 平台日志 |
| U1 附带：T1 失败（已有 pending 更新）→ error 回调回退 T2 打开插件页 | **PASS** | 真机 GUI 实测 + 平台日志 |
| U3 设置页「下载并安装」（Marketplace Available）→ 同路由 | **PASS** | 真机 GUI 实测 + 平台日志 |
| U2 Gitee 内测通知「立即安装」→ 维持直装 | **单测收口**（本轮未真机复测） | 单测 `StartupUpdateCheckTest.giteeManifestStillDownloadsAndInstalls` + 直装代码未改动 |

**总判定**：新行为（Marketplace 来源改走 IDE 自带插件市场）真机验证通过；Gitee 直装路径代码未改、由单测覆盖，本轮未另做真机复测。

## 二、关键读数（idea.log，沙盒 `build/SQLV-ACCEPT-UPDMARKET/.../log/idea.log`）

1. **启动自动检查 → 市场来源 Available（17:54:15）**
   ```
   PluginUpdateRunner - check: marketplace release 2026.12.18 (updateId=1238804) beats manifest 2026.12.1 — offering marketplace package
   PluginUpdateRunner - check: gitee=14ms result=UpToDate probe=called(2616ms, release=2026.12.18) merged=Available(2026.12.18) shortCircuit=false total=2636ms
   ```
2. **通知**（Notifications 工具窗，`11-notifications.png`）：标题「SQL Visualizer: 发现可用更新」；正文「版本 2026.12.18（Marketplace 通道）」；动作行 **立即安装** / 忽略此版本 / 稍后 / 查看 Gitee 发布页（只有一个安装按钮）
3. **点「立即安装」→ 平台自己的下载器（17:57:16）**
   ```
   PluginDownloader - downloading plugin MyBatis SQL Visualizer(cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer) version 2026.12.18 from https://plugins.jetbrains.com/pluginManager?id=cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer&build=IU-243.28141.41&uuid=2026-07-02_686ffddf-52db-4af7-b259-14e6b82010ae&updatedFrom=2026.12.1
   ```
   （= IDE 自带 `pluginManager` 端点，带 uuid/build/updatedFrom；**不是**自研 `/plugin/download?plugin=…&updateId=…`）
4. **安装成功回调（17:58:02）**
   ```
   IdePluginMarketplaceRoute - marketplace update installed by IDE plugin manager
   ```
   界面出现：通知「插件已更新 / 重启 IDE 后生效。」+ 平台通知「IntelliJ IDEA and plugin updates — Restart to activate plugin updates」（`14-after-wait.png`）
5. **自研下载器未被调用**：全日志 `grep -c "downloadAndInstall: downloading"` = **0**
6. **设置页（U3，18:01:51–18:02:20）**：点「检查更新」→ `merged=Available(2026.12.18)`（状态行「发现可用更新 2026.12.18（Marketplace）」）→ 点「下载并安装」→ 再次出现 `PluginDownloader - downloading plugin … 2026.12.18 from https://plugins.jetbrains.com/pluginManager…`（平台下载器），仍 0 条自研下载日志
7. **T1 失败回退 T2（18:02:29）**：平台返回 `PluginDownloader error: Another update for plugin "MyBatis SQL Visualizer" is pending installation. Please restart and try again` → 我们的 error 回调回退打开插件页：Settings → Plugins → Installed，列表显示「MyBatis SQL Visualizer 2026.12.1 / Restart IDE」按钮（`22-after-close-dialog.png`）

## 三、过程与截图（`build/SQLV-ACCEPT-UPDMARKET-shots/`）

| 文件 | 内容 |
|---|---|
| `11-notifications.png` | Notifications 工具窗：Marketplace 通道通知 + 四个动作 |
| `12-after-click-install.png` | 点「立即安装」后底部状态栏 `Downloading plugins...` |
| `14-after-wait.png` | 安装完成：「插件已更新 / 重启 IDE 后生效」+ 平台重启提示 |
| `19-checked2.png` | 设置页 About → 更新与诊断：`发现可用更新 2026.12.18（Marketplace）` |
| `20-settings-install-clicked.png` | 设置页点「下载并安装」后平台下载进行中 |
| `22-after-close-dialog.png` | 错误回退 T2：Plugins → Installed 显示插件 + Restart IDE |

## 四、观察项 / 边界

- **探测 4s 预算偶发超时**：18:01:33 第一次点设置页「检查更新」时 `probe=called(4001ms, release=null)` → `merged=UpToDate`（超时降级为仅 Gitee，页面显示暂无可用更新）；再点一次 2199ms 成功。属既有 `TOTAL_BUDGET_MS=4000` 语义，不是本次改动引入。
- **已有 pending 更新时再点安装**：平台直接报「Another update … pending installation」→ 我们的 error 回调回退 T2 打开插件页（预期兜底，已验证）。
- **本轮只验了 243 平台**：262/263 的跨版本兼容由 2026-12-18 16:15 反编译核对矩阵（计划 §3.4）+ 单测覆盖，未另做 262/263 沙盒真机。
- **U2 未真机**：同一会话里平台已有 pending 更新，Gitee 直装（`downloadAndInstall`）无法干净复测；该路径代码未改动，由单测 `StartupUpdateCheckTest.giteeManifestStillDownloadsAndInstalls` 收口。

## 五、清理

- 沙盒 `SQLV-ACCEPT-UPDMARKET` 已关闭（close_sandbox_ide.py，强杀收尾）；本地清单 HTTP 服务（8765）已停；临时 `.local/accept-updmarket.init.gradle` 已删。
- 证据截图保留在 `build/SQLV-ACCEPT-UPDMARKET-shots/`（build 生命周期，不入 git）。
