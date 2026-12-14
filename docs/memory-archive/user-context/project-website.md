# 官网建设项目（2026-08-22）

> 插件官网已建设为独立仓库，VitePress 框架 + coolrequest.dev 深色科技风设计

## 基本信息

- **独立仓库路径**：`F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer-docs`（与插件源码分离）
- **本地 Git**：已初始化（`master` 分支），待推送到 Gitee 远程
- **框架**：VitePress 1.6.4（Vite + Vue 3）
- **设计参考**：coolrequest.dev（深色科技风，CSS 变量 `#2e6ae0d6` 主色，源码 `HouXinLin/cool-request-web`）+ Memoryzy/WriterSide（文档站组件精华）
- **语言**：中英双语，中文默认（`/zh/` + `/en/` i18n 路由）
- **主题**：默认亮色（`appearance: 'light'`），暗色可切换
- **开源协议**：Apache-2.0（与插件一致）

## 设计系统

- CSS 变量全面覆盖 VitePress 默认变量（`--vp-c-*`），亮/暗双套
- Hero 大标题 `clamp(40px, 7vw, 72px)` 渐变填充
- CTA 按钮：蓝色实心 + 边框次按钮，hover 上浮 + 阴影
- 导航栏毛玻璃 `backdrop-filter: blur(12px)`，滚动后显示背景
- 特性卡片 hover 上浮 + 蓝色边框发光
- 徽章栏（BadgeBar）：JetBrains 链接 + Version（实时）+ Downloads（实时）+ Dialects 9 种（静态）+ License Apache-2.0（静态）
  - Tests 徽章已移除（用户要求）
  - **Dialects** 指插件支持的数据库方言（现 **11 种**：MySQL/PostgreSQL/Oracle/SQL Server/H2/SQLite/MariaDB/DM/KingBase + OceanBase/openGauss，T-DialectXcFamily），插件差异渲染分页和冲突子句
  - **✅ 已销账（20261005）**：`BadgeBar.vue` 徽章数字 dialects-9 → **dialects-11**，随 T-McpWalkFindings 站点批次构建并部署上线（线上 en 首页核验 dialects-11 在场、dialects-9 零残留）

## Logo & 图标

- 使用插件原生 logo：`src/main/resources/META-INF/pluginIcon.svg`（亮色）+ `icons/pluginIcon_dark.svg`（暗色）
- 放大到 200×200（原生仅 40×40），CSS `scale(2)` 在 Hero 区进一步放大
- Gitee 图标：自定义 `NavBarGitee` Vue 组件——**2026-10-22 起改为本地 `/gitee-icon.png`**（此前是外链 `https://gitee.com/favicon.ico`，与首页 NavHeader 的本地图标不一致，已统一）
- **GitHub 图标（2026-10-22 双仓）**：`public/github-icon.png`，与 `gitee-icon.png` **同规格**——64×64 **实心圆**（不是圆角方块）+ 白色字形，字形占直径 **0.625**（gitee 白字形实测 bbox 40/64）。用官方 Octocat path 经站点已有的 `@resvg/resvg-js` 渲染（`import` 必须写 `file:///` 绝对 URL，裸包名解析不到）。**先做圆角方块再并排比对会被一眼看出风格不搭**——判据＝两图 128px 并排像素对照。
- **双仓后的四处仓库入口**：首页导航栏 `home/NavHeader.vue`（`.nav-gitee + .nav-gitee { margin-left: -0.625rem }` 把两个图标收成一簇）、文档页导航 `NavBarGitee.vue`、首页开源区 `home/WelfareCard.vue`（两卡并排 96px / 图标 60px；原 120px 竖排会把右列撑高一倍）、关于页 `about/index.md` + `en/about/index.md` 表格拆「源码仓库（主）/（镜像）」两行；文案键 `nav.githubTitle`、`welfare.githubCaption` 的 zh+en 在 `data/homeContent.js`。
- **不要改的**：所有 `/releases` 链接（Hero「下载离线包」、changelog more-link、guide 离线安装、`update-changelog.mjs`）**继续指向 Gitee**——GitHub 侧不回填 Release，指过去是死链。

## 自定义 Vue 组件（10 个）

| 组件 | 功能 | 参考来源 |
|------|------|---------|
| `GifPlayer` | GIF 懒加载 + 点击播放/暂停 | Memoryzy |
| `ThemedImage` | 暗色/亮色自动切换图片 | Memoryzy `data-dark-src` |
| `Steps` | 步骤向导（带序号卡片） | Memoryzy `procedure-steps` |
| `CodeCompare` | 代码水平对比 Before/After | Memoryzy `code-comparer` |
| `FeatureCards` | 特性卡片矩阵 | 首页定制 |
| `CodeTabs` | 多 Tab 代码演示 | 首页定制 |
| `BadgeBar` | 实时数据徽章栏（Version/Downloads/Dialects/License） | Memoryzy Shields.io |
| `SiteNotice` | 右下角浮动通知 | Memoryzy 通知系统 |
| `NavBarGitee` | 导航栏 Gitee 图标（`nav-bar-content-after` slot 注入） | 自定义 img 标签 |
| `DynamicChangelog` | 运行时从 JetBrains API 获取并渲染更新日志 | 自定义（marked 渲染） |

## GIF 占位图

- 所有 12 个功能页（中英各 6 个）使用 `/demo/placeholder.svg` 占位
- **位置**：标题（H1）下方、正文之前（非页面底部）
- 占位图：深色底 + SQL 文字 + "演示 GIF 即将上线"
- 后续录制 GIF 后替换 `public/demo/` 下文件即可

## 更新日志（运行时实时获取）

- **组件**：`DynamicChangelog.vue`（运行时客户端拉取，无需重新构建）
- **数据源**：JetBrains Marketplace API `https://plugins.jetbrains.com/api/plugins/33633/updates`
- **跨域方案**：
  - **生产环境**：`functions/api/changelog.js`（Cloudflare Pages Function 代理，添加 CORS 头 + 1小时缓存）
  - **开发环境**：`vite.server.proxy`（Vite 配置 `/api/changelog` → JetBrains API，浏览器→同域→Vite→JetBrains）
  - **本地测试**：`scripts/local-server.mjs`（Node.js 服务器，代理 `/api/changelog`）
  - **备选**：`proxy/worker.js`（独立 Cloudflare Worker）
- **字段映射**：`version`（版本号）、`cdate`（Unix 毫秒时间戳）、`notes`（HTML changelog）
- **处理逻辑**：去重（API 返回 v 前缀/无前缀重复条目）+ HTML→Markdown 转换 + `marked` 渲染
- **依赖**：`marked`（Markdown→HTML 渲染库）
- **三态处理**：加载中（spinner 动画）→ 内容 / 错误（重试链接）
- **底部链接**：`[查看更多 →](https://plugins.jetbrains.com/plugin/33633-mybatis-plus-sql-visualizer)`
- **保留脚本**：`scripts/update-changelog.mjs`（仍可通过 `npm run changelog` 手动运行，作为备用）
- **关键坑**：JetBrains API 无 CORS 头，浏览器不能直接 fetch，必须通过代理；Vite proxy 解决开发环境，Cloudflare Pages Function 解决生产环境

## 关于页二维码卡片（2026-09-10）

- 中英关于页「联系方式」之后新增「微信交流 / WeChat」小节：作者微信 + 交流群两张二维码卡片（`public/wechat-qr.png`、`public/group-qr.png`，样式复用 friend-card 的 CSS 变量体系）
- 群码与插件仓库 `docs/images/` 同源，群码过期换新时两处都要更新。**2026-10-14 用户更新口径**：交流群二维码失效时，提示用户「可添加作者微信」（不再指向 Gitee README 取新群码）；文档站 `about/index.md` 的 master 与 dev 两棵都要同步。
- 插件包描述用的是文档站公开图片 URL（`https://sql-visualizer.jvtools.cn/wechat-qr.png` / `group-qr.png`），而关于页源码仍从 `/wechat-qr.png` / `/group-qr.png` 取站内 public 资源；更新图片后要确保两条 URL 仍返回 PNG。文档站源码提交本身不等于线上生效，仍需用户明确部署（`npm run deploy`/wrangler）。
- 本地验证注意：4173 端口常有历史会话残留的 preview 进程（sirv 启动固化文件清单，新加文件 404），换端口如 4180 重起

## 官网需求池（问题反馈统一入口，2026-09-12）

- **需求池页面**：中文 `/about/feedback`、英文 `/en/about/feedback`（完整 URL `https://sql-visualizer.jvtools.cn/about/feedback`）；中文导航/侧栏文案「需求池」，英文「Feedback Pool」
- **2026-09-12 已把两仓库所有面向用户的「问题反馈」入口从 Gitee Issues 换成官网需求池**：插件仓库（README、plugin.xml description 双语链接、marketplace-custom-page.html FAQ-12+Links 区、16 个发行说明统一结尾语、Marketplace 发布流程文档）+ 文档站仓库（about/index、roadmap、faq、compatibility 中英各版）
- **历史记录不改写**：CHANGELOG 条目、开发计划实施台账（如 20260813-1048 M18.1）仍保留 Gitee Issues 字样——记录当时事实
- 文档站 `.vitepress/dist/` 与插件 `build/`、`out/` 里的旧链接为构建产物，下次构建自动更新
- label 定例：中文文档写「官网需求池」，英文文档写「Feedback Pool」

## 首页 slogan 定案（2026-09-12）

- **⚠️ EN slogans 两侧不同源（2026-10-08 T-PluginDescReshape 实测，引用前先核）**：插件侧 `plugin.xml` 描述现在的英文首句是 **「See the exact SQL your code will run.」**（37 字符，为兜住 Marketplace「前 40 字符=预览卡」硬约束而截短，其后另起一句承载完整说明）；**文档站首页仍是长版** "See the exact SQL your code will run — before the server starts."。中文 slogan 两侧一致（「服务未启，SQL 先知」），无冲突。
- **插件 tagline 定案「服务未启，SQL 先知」（EN "See the exact SQL your code will run — before the server starts."）已同步到文档站首页**：中文首页 `.vitepress/theme/components/home/HeroSection.vue` h1 主标题由「让 SQL 调试 / 变得简单」改为「服务未启，/ SQL 先知」（两行排版保留，`hero-title-highlight` 高亮 span 落「SQL 先知」）；英文首页 `en/index.md` hero tagline 开头追加 EN slogan，原功能描述句保留
- 与插件侧同口径（plugin.xml description 中英定位句、marketplace-custom-page.html tagline）；`.vitepress/dist/` 为旧文案构建产物，**须 `npm run deploy` 后线上才生效**

## guide 页清单与跨仓文档同步（2026-09-15 补记）

- 导航/侧边栏在 `.vitepress/config.mts`（root 与 en 两段各自独立声明 nav + sidebar；`/guide/` 与 `/en/guide/` 两组要分别改）。中文栏到手序：为什么选择 SQL Visualizer / 快速开始 / 配置详解 / 快捷键速查 / 版本兼容 / 常见问题 FAQ。
- 现有 `guide/`：comparison、getting-started、configuration、shortcuts、compatibility、faq（中英各一份，`en/guide/` 同名镜像）。`features/` 九页、`about/` 五页同样是中英镜像——**新增任何页都要中英各建一份**。
- 跨仓文档同步先例：T-ErrReport 的 Phase 2「官网配套」写在插件仓开发计划 §3.7，主仓计划文档内记录 docs 仓提交号；新增页务必同步接侧边栏，否则页存在但不可达。
- T-Intranet-03 计划在 `guide/offline.md` + `en/guide/offline.md` 写内网/离线说明（见 [[t-intranet]]）。

## 部署计划

- **目标平台**：Cloudflare Pages（无需 ICP 备案，境外域名直接解析）
- **生产域名**：`https://sql-visualizer.jvtools.cn`；部署 `npm run deploy` = build + pagefind + `wrangler pages deploy .vitepress/dist --project-name sql-visualizer-docs --branch main --commit-dirty=true`（部署与 git 推送相互独立）
- **构建命令**：`npm run build` → 输出 `.vitepress/dist`
- **Pages Function**：`functions/api/changelog.js`（代理 JetBrains API，解决跨域）
- **⚠️ 代理/非交互环境部署（20261005 实证）**：`npm run deploy` 在**非交互 shell**（无 TTY、无 wrangler OAuth 登录态）会在 wrangler 段报「necessary to set a CLOUDFLARE_API_TOKEN」——即使 build+pagefind 段已成功。仓库根有 `.cf-token` 文件（`.gitignore:36` 已忽略、未入库），用它注入即可完成上传：`export CLOUDFLARE_API_TOKEN=$(cat .cf-token | tr -d '\r\n ') && npx wrangler pages deploy .vitepress/dist --project-name sql-visualizer-docs --branch main --commit-dirty=true`（build 已成功时不必重跑 build）。部署成功输出 `Deployment complete! https://<hash>.sql-visualizer-docs.pages.dev`；生产域 HTML 为 `cf-cache-status: DYNAMIC` 不回边缘缓存，改完即新。线上核验入口＝`curl -x 127.0.0.1:7890 https://sql-visualizer.jvtools.cn/...`（代理偶发掐连接，失败重试 2~4 次；Git Bash 里 `-o` 到 `/tmp` 会因路径映射取空，落工作区目录再读）。
- **徽章为 Vue 组件客户端渲染**：`docs/` 内 `npm run build` 产物里徽章数字在 theme chunk JS（`assets/chunks/theme.*.js`）与 `en/index.html`（SSG 内联），中文首页静态 HTML grep 不到属正常——核验用构建产物或线上 `/en/` 页。

## Git 提交记录

- `e9a71b0` — 初始化官网文档站（48 文件）
- `9ad2579` — 修复视觉问题（重复徽章/年份/协议/GIF位置/默认主题等）
- `bbe445f` — 更新日志实时获取 + 多项修复
- `92d4c35` — 改为运行时从 JetBrains Marketplace API 实时获取
- `9019570` — 修复跨域问题，Cloudflare Pages Function 代理
- `061f413` — 本地开发服务器 + 修复更新日志跨域
- `c3a5358` — Vite dev server 代理解决跨域 + 默认亮色主题
- 2026-09-10 批次：`5b20078` 关于页二维码卡片 → `9c8c468` 表格撑满+卡片居中 → `3f86d4f` 路线图三区重构 → `153674c` hero 首屏撑满

## 跨仓同步口径更新（2026-09-23）

- **文档站有自己的一册 `docs/变更记录.md`**（与插件仓同名机制：最新在上、单表两列），跨仓同步交付须在该册加一行，并按行内标注部署状态（惯例写「未部署，待用户确认」）。
- 20260923 MCP 口径同步（提交 `64f1cbc`，**未部署**）：features/mcp.md + en/ 四处（render_sql filePath=项目相对路径、explain dialect 可省略自动识别、使用口径补相对路径与多数据源指名 dataSource、门控节补「插件开关与 IDE 工具→MCP 服务器平台总开关相互独立」）；guide/configuration.md + en/ MCP 节同补开关独立性。要上线时 `npm run deploy`。

## ✅ 方言描述三处错误已修（20261026 查出 → 20261027 修完）

写公众号稿时对着插件 `Dialect.kt` 与 `BatchModelTest.upsertFollowsDialect` 逐行核出三处与实现不符，已由子智能体修完并独立复核（文档站 `c116f06`）：

1. **Oracle 分页**原写 `ROWNUM` / `FETCH FIRST`；实际（`OracleDialect.renderLimit`）是 `OFFSET n ROWS FETCH NEXT m ROWS ONLY`，无 offset 时 `FETCH FIRST m ROWS ONLY`，**实现里从来没有 `ROWNUM`**。
2. **Oracle / SQL Server / DM 的 upsert** 原表格写「`MERGE INTO`」；实际这三种方言 `renderUpsert` 返回 null ⇒ **降级纯 INSERT**。只有 H2 走整语句 `MERGE INTO t (cols) KEY (id) VALUES (...)`。
3. **分页表把 MySQL/MariaDB 与 SQLite/H2 混写**成同一个 `LIMIT n OFFSET m`——MySQL 族实际是 `LIMIT [offset,] count`；达梦也被错划进 PG 族。另 `features/batch-operation.md` 的 UPSERT 表只列 4 种方言、漏 7 种；`features/crud-sql.md` 的 identity 包装漏了达梦（真机 vendorCode -2723）。

防复发守卫见 [[project-dialect-doc-table-guard]]。**写对外内容前仍要回代码核方言表**——这类表是纯手写、与实现无机器约束的形态，历史上错过三次。

## 安装截图已换新（20261028）

`public/demo/install-marketplace.png` 由 1070×817 旧图（带 `Start Free Trial` 水印、alt 写死「下载量 434」）换成 1286×730 无水印新版（`fd17704`，已部署上线核验）。新图裁掉了底部「确定/取消/应用」按钮行与内嵌预览区，保留左侧设置树 + Marketplace 页签 + 搜索框 + 结果 + 右侧安装按钮。中英 `guide/getting-started.md` 的 alt 同步去掉下载量——该数字每次截图都会变，写进 alt 只会反复过期。

## 待部署（20261028）

`en/about/index.md` 的群码失效兜底已从「grab the latest one from the Gitee repository README」改为「add the author's WeChat and they will invite you in」（`9df24e3`，**只提交推送、用户明确要求暂不部署**）。线上 `/en/about/` 仍是旧文案。同一批的 `about/index.md`（中文）本就是「群码失效时可添加作者微信」，无需改。

改这条的判据：README 与本站 about 页引用的是**同一张** `/group-qr.png`，让读者「去 README 拿最新的」等于送他看同一个失效码。详见 [[feedback-marketing-copy-style]] 第 13 条。

## 开发计划文件

- 源码仓库：`docs/开发计划/20260822-1500-官网建设-开发计划.md`