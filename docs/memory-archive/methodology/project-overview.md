# 项目概览：MyBatis-Plus SQL Visualizer

> 2026-09-29 第二十一次精简：2026-08~09 初四代「当前状态/历史状态」栈（M24~M33 交付实录、v2026.9.2 发行明细、官网/更新通道建设过程）已清栈——交付细节走 git、CHANGELOG、`docs/发行说明/` 与 `docs/memory-archive/`；本档只留定位/技术栈基线与当前状态一句话。

## 产品定位

IDEA 插件：把 Java 源码中的 MyBatis-Plus（MP）/ MyBatis-Plus-Join（MPJ）调用**静态解析为可预览 SQL**（不依赖目标工程 classpath）。入口：右键菜单 / 快捷键 `Alt+Shift+Q` / gutter 图标；展示：弹窗（SQL 高亮 + 参数对照 + 动态条件参数面板 + 执行 SQL）。显示名一律「**SQL Visualizer**」（v2026.9.2 起禁现旧名，详见 project-doc-conventions）；tagline「服务未启，SQL 先知」。

## 技术栈与平台基线（20260929 实测订正）

- Kotlin 2.3.20 + IntelliJ Platform Gradle Plugin 2.18.1
- **构建/测试/runIde 平台＝IU 2024.3.7.1（`intellijIdeaUltimate`，since-build="243"）**；`-PgifRecord=true` 态临时切 2026.2.1（录制 GIF 用，用完还原）
- verifyGate 三目标＝243 / 253 / 262（verifySmoke 仅 243）
- 依赖：`com.intellij.java`（硬）+ `com.intellij.database`（可选，反射隔离）；基础包 `cn.song.mybatisplus.visualizer`；轻服务 `@Service(Service.Level.PROJECT)` 注解式
- 注意 243 平台 stdlib 2.0.21 遮蔽项目 Kotlin stdlib（SpillingKt 形态，见 mcp-tools 记忆）

## 版本基线

- MP **3.5.15**（真实项目）/ 最新 **3.5.17**（2026-07-08，本地 jar 用于规范取证）；MPJ **1.5.6**（真实项目）/ 最新 **1.5.9**
- 方言对外口径 **11 种**（dev plugin.xml 现值，20261003 实测；OceanBase/openGauss 已进 `DialectRegistry` 与 dev 对外文案，openGauss 已真库验证 O-63）——旧「9 种、勿推 11 种」口径过期；引用前仍以当分支 plugin.xml 为准（master 发行面随回流对齐）
- 仓库：Gitee `songrenshuo/mybatis-plus-sql-visualizer`；版本号 YYYY.M.D 一日一版（三条硬约束见 project-release-workflow）

## 当前状态（20261008 精简轮实测）

- **在售 v2026.10.7**（过审 ≤16.3h=第二基线上界，vs MyBatisX 挂审约 14 天）；**v2026.10.9 八处同步完成并已 push**（tag `2026.10.9`@`1e1acf6`==origin/master，Gitee 建版等发行收尾在途）；卡点不变=update.json 线上五路径 404 断链 O-109 P0+N-24/W1 未发射，见 project-release-workflow
- **多支多树并行形态**（20261008 精简轮 rev-list+worktree 实测 13 支 11 树）：master==origin 零债 tip `1e1acf6`；dev tip `757c897` 领先 origin/dev 114 笔未 push（三车道批收口后统一 push）；**master..dev=313**（回流债挂起，未经允许禁并 master）；k2j==origin 零债 tip `b987fe3`（锚点 8d9a718）。明细一律以 [[project-pending-plans]] 合流债节 git 实测为准，本档不重复维护
- 测试规模：**6517 用例/573 计划类**（@dev `3a57fe0` 时代权威带=T-DevAcceptFix2 终态；其后多批合并未复跑，引用先实测）；墙钟地板与 releaseGate 暖窗见 project-test-conventions / release-gate-timing-floor
- **插件描述结构定案（2026-10-08 T-PluginDescReshape，master 未提交）**：顶部英文摘要行（首 40 字符=`See the exact SQL your code will run.`，兜住 Marketplace 预览卡硬约束）→ 中文摘要行 → 链接行（中文文档 / English Docs / 需求池 / Screenshots）→ `<h3>中文</h3>` 正文（10 条五组：编码期预览/运行期捕获/生成与转换/执行与分析/面向 AI）→ `<h3>English</h3>` 同构正文 → 各自入口与要求行；**中文正文在上**（用户 2026-10-08 指令，参考 MyBatisCodeHelperPro 形态）；`<hr/>` 与 HTML 注释弃用（被平台剥离）；总长 5298 字符。平台侧坑与描述同步通道见 [[reference-marketplace-api-quirks]]，守卫见 [[project-doc-conventions]]
