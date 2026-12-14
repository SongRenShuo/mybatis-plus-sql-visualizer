---
name: reference-ide-demo-recording-sandbox-20261128
description: 2026-11-28 N+1 演示动图录制实录——sandbox-live 容器消失后从 seed 恢复的建层配方、demo 工程 SDK 必须钉 JDK8+Lombok 注解处理、@EnableScheduling 定时任务污染 N+1 演示须临时注释、IDE MCP Server 开启与 brave mode、N+1 红徽章点击几何（红片段中心 +13,-6）与 60s 滑窗衰减；尚未回填 ide-demo-gif skill
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

2026-11-28 录「疑似 N+1 徽章 → 聚合视图」演示动图（262 录制沙盒 + demo 工程方案），踩平一批环境坑。**这些都还没回填 `.agents/skills/ide-demo-gif/SKILL.md` 坑表与 record/BASELINE.md，下次录制前先搬**。

## 一、沙盒与 demo 环境从零拉起

- **sandbox-live 容器整个消失时**：`sql-visualizer-recording/sandbox-live/MPSV-GifFresh/` 不存在，`sandbox-state.py restore` 会拒——先手工建层级 `<容器>/mybatis-plus-sql-visualizer/IU-2026.2.1/config/`（注意多一层项目名目录）再 restore，idea.key/trust/代理五项从 seed 灌回。
- **demo 工程（mybatis-plus-sql-visualizer-demo）SDK 必须钉 JDK 8**（用户口径「demo 默认 jdk 是 8」，pom source/target=1.8）：新容器无 jbr-25 时 IDE 报「SDK is not specified…Download JetBrains Runtime」，`Fix automatically` 的 JdkAuto 只在找本地/找下载两步打转**不会真下载**——别等，Project Structure 手选 `~/.jdks` 里已有的 Oracle OpenJDK 1.8.0_181。另两件必做：Lombok 要点气泡里的 **Enable annotation processing**（不点是 `NoSuchFieldError: JCTree$JC…` 构建失败）；语言级别跟随 SDK 即可。
- **demo 有 `SchedulerDemoTask`（`@Scheduled(fixedRate=3000)` 轮询 selectById）会污染 N+1/同模板类演示**（列表条数被定时注水、行位漂移、点击落空）——临时注释 `MybatisPlusDemoApplication` 的 `@EnableScheduling`（录完 git checkout 还原），改动要经 **Stop and Rerun**（改码后点运行会弹「Process Is Running」对话框，选 Stop and Rerun）重启才生效。
- 喂料端点 `/logFeed/n1?ids=1,2,3`（循环 getById 造同模板 N+1）。应用启动判据 8081；**IDE 内跑才进捕获面**（诊断行「已挂载 N 个」）。

## 二、IDE MCP Server 开启（用户授权后）

设置 → Tools → MCP Server → 勾 Enable（过一次「Enable MCP Server?」授权对话框）→ Apply+OK；端点 `http://127.0.0.1:64342/sse`（`record/mcpnav.py` 探测可用）。**MCP `execute_run_configuration` 首次要过「Confirm Command Execution」对话框**，勾「Run shell commands or run configurations without confirmation (brave mode)」+ Allow 后不再弹。工具调用的 RPC 无流式返回，构建期间会客户端超时——指令已生效，别重发。工具清单里没有 stop/terminate 类，停应用还是点工具栏（▶≈x1168、■≈x1258，**三点成一排，点缝上没反应**）。

## 三、N+1 徽章点击几何（本构图 120% 缩放）

- 红徽章「疑似 N+1」是 headerLine 元信息行里的文本片段（`NplusOneBadgeClick.kt`：只认 `yInCell <= headerLine 高+4` 带内、`getFragmentTagAt` 命中 tag）——**点行体/SQL 区只会选中条目**。
- 实测可点的偏移：**红片段中心 +13,-6**（120% 缩放下判定带比文字更靠上）。琥珀「×N 同模板」与红段之间有空隙，点空隙=选中。
- 模板裁剪只裁「疑似」二字（~48×18），`find_all` 自检应命中＝红徽章行数；「同结构 N 条」计数会变，别裁进模板。
- 点击成败验证用**列表区 8×8 分块 max-diff**（>60 = 进了聚合态）；选中态的像素变化小得多，不会误判。
- **红徽章是 60 秒滑动窗判定的**——超时自己退化消失（变灰/消失≠缺陷），两拍喂料后 10 秒内完成点击即可。
- 聚合视图元素：聚焦 chip「聚焦：同结构 N 条 ×」、红「N+1 聚合」+ 摘要行（条数/首末时间/涉及线程）、「返回全部」文字链接；退出也可 Esc。
- 关底部 Services 面板（点工具窗标题行的 —）构图更干净；页签级 ✕（y≈719）关的是 tab 不是窗。

## 四、其他

- 中文语言包气泡「Enable Chinese and Restart」对合成点击免疫——开一次设置对话框再关即清（坑 54 的复用）。
- IDE 缩放用 Alt+Shift+=（外观页提示的快捷键）步进，combo 可手输精确值；改缩放会触发重索引（`This view is not available until indexes are built` 消失即可动作，robot 可轮询该文本）。
- 关沙盒 IDE 会连环弹两层确认（Confirm Exit → Process Is Running/Terminate）——非提权杀不掉提权进程，`taskkill //F //PID <沙盒 java pid 们>`（命令行含 sandbox-live）最干净。
- 产物：`record/perf/deliver/nplus1.{gif,mp4,webp}`（391K/193K/36K）已入文档站 `public/demo/`（文档站提交 `57cfbba`）。

相关：[[reference-pev-gui-acceptance-env-20261121]]、[[reference-demo-live-verification-endpoints]]、[[project-ide-mcp-recording-helper]]
