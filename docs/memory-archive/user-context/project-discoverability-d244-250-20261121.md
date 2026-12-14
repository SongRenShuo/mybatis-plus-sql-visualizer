# 可发现性与知名度提升 D244~D250（20261121 一天内全线执行完毕）

> **20261123 首个收益读数（改名+描述批随 v2026.11.23 上线后，D250 脚本 run 2026-11-23T08:12:56Z）**：`mybatis sql` 117→**13**、`mybatis` 205→**64**、`sql formatter` not-found→**18**（首入结果）、`database sql` 204→**150**、`sql preview` 26→**19**、`mybatis log` 75→**59**、`mybatis plus` 54→**40**；品牌词 `sql visualizer` **守 1**（改名未稀释）；`sql log` 86→89、`jpa sql` 34→35（噪声内）；slow query 9 / hibernate sql 16 持平；downloads 1204→1240。**结论：官方公式「名称字段权重最高」的假设成立，收益量级超预期**（名称是唯一大跳的杠杆，描述批补的是 formatter 首入结果与国产库词面）。文档站侧同期实测全生效（对比页 zh/en 200、sitemap/llms.txt 收录、title 带词、JSON-LD 收窄、评分条与 Star 引导在线、docs master ahead=0）。

计划册＝docs/开发计划/20261121-1748-可发现性与知名度提升-开发计划.md（占 D244~D250、D251、D252 / V244，**§〇「进度快照」是下次继续的第一入口**：已完成/待用户/下步建议三段滚动更新；实施记录逐笔带哈希）；外部调研＝docs/调研报告/20261121-1800-插件可发现性外部调研-调研报告.md（11 词位次全表/15 竞品/官方机制出处）；主控对外部断言做过出处复核。**下一全新编号 D253**。

## 官方排名机制（plugins-ranking.html 原文 grep 复核过）

文本相关性 × log10(1+5×downloads) × sqrt(rating)；五索引字段＝插件 ID/名称/描述/标签/厂商，权重未公开；**最近更新时间不参与默认排序**；tags 是封闭官方分类表（后详）；Staff Picks＝唯一官方推荐位，YouTrack MP 工单申报、4/7/11 月评估、downloads 是 primary factor（建议下载数千再报）。名称官方软约束 1~4 词 ≤20 字符、改动随版本上传生效。

## 基线（20261121 实测）

下载 1204（≈36/天）、评分无（搜索 API rating=None）；位次：sql visualizer 1/61、hql preview 1/1、mybatis sql 117/154、mybatis 205/247、mybatis log 75/82、mybatis plus 54/63、sql log 86/156、sql preview 26/92、sql formatter **未入结果**、slow query 9/15、jpa sql 34/51、hibernate sql 16/25。

## 各线终态

- **D244 展示名 B1＝`MyBatis SQL Visualizer`**（用户两轮拍板：先「只改市场显示名、IDE 内不动」，后放行 plugin.xml；界面内品牌文案——错误报告/二维码/导出头/设置页标题——不动）：包内 `<name>` 提交 `acd4c8bdb`（PluginDistributionSelfCheckTest 断言随名更新+旧独名防回归）+ 守卫测试绿 1m24s；**后台 General Information 无名称编辑字段（证伪主控「后台可改」推断）→ 展示名随下次上传自动对齐包内名**。JPA 不进名称：mybatis 系四词池 546 全在 50 名外 vs jpa sql 已 34 位；JPA 心智被 JPA Buddy 占死。
- **D245 tags：Marketplace tag 数据源是封闭官方分类表**（用户词表 8 个仅 debugging 命中；mybatis/mybatis-plus/sql log/sql preview/jpa/hibernate/slow query 建议接口全空、控件无自建词通道、无匹配时按 Enter 会提交整表单；旁证 MyBatisX 仅挂 JEE）→ **mybatis 系关键词匹配只能靠名称+描述承载**。已加入至 9 个（+Debugging/Code Quality/XML/Inspection/JEE，API 回验两次一致）。剩 4 框架词走邮件申请：**已于 2026-11-23 16:26 用用户 QQ 邮箱 SMTP 发出**——收件人 marketplace@jetbrains.com 经「官方文档 best-practices Tags 节原文」与「站点 bundle 常量」两处交叉核实为同一地址（插件页页脚是前端渲染、静态抓无 mailto，唯一 `<meta name=adminEmail>` 是作者后台邮箱须排除）；SMTP_SSL 465 一次通过、只发一封、无抄送；发送记录提交 `8dfb6944b`，凭据在 `.local/email-smtp.json`（已 gitignore，未进任何提交）。获批前不重复发送。
- **D246 描述关键词批已实施** `de2f03f7a`（守卫测试绿 21s，CHANGELOG 已回填）：首行 B 案 "MyBatis SQL preview with real parameters."（恰 40 字符、双短语命中）+ 第二句补 iBatis；zh/en 清单补 iBatis 2.x sqlMap；方言「列举+等」补国产库词——**对账修正：Dialect.kt `override val name` 实测 15 档、无独立磐维档（磐维代码在捕获侧 AgentAttachStats.kt），PanWeiDB→openGauss，D214-panwei 词面未落待事实依据**；en 补 slow query detection / EXPLAIN execution plan 精确短语。照抄蓝本＝docs/内容营销/D246描述区关键词批-定稿-20261121.md。随下一发行批上传生效。
- **D248**：Gitee homepage 已落库（API 回验）✅；**Bing/百度站长平台 2026-11-14 已全部做完、无需重做**（GSC HTML 文件验证通过 + sitemap 62 页被发现；Bing 站点本就在册 + sitemap 提交成功；百度文件验证成功 + API 推送 10 条核心 URL；详见 project-old-name-seo-cleanup-20261114）——仅剩两尾巴：百度站点属性填 ICP 备案号提额后补交 sitemap（用户操作）、GSC 两周复盘（约 2026-11-28，助手可拉数据）。
- **D250 监控脚本** dev-support/marketplace-rank/read-rank.ps1（`ddd6ada42`，全 ASCII 双解析器安全；curl.exe 走 127.0.0.1:7890；12 词逐页取位次，**searchPlugins 每页实为 10 条、limit 参数不生效**；详情 API 无 lastUpdateDate 用 cdate 兜底）+ CSV .local/marketplace-rank/rank-history.csv。首跑 12 词与调研报告全表同档（唯一漂移 database sql −1）。
- **D249**：①awesome-mybatis-plus **用户已自提 PR#14**「新增 IDE 插件分类：收录 SQL Visualizer 等四款 IDEA 插件」（open 待合并，GitHub API 实测）；②中文平台发布包 `4217c176b`（284 行：掘金 3200 字双标题 12 张已复核 gif／知乎 question 585217905 答疑稿——问题标题经检索确认「MyBatis 的实用插件有哪些？」、直抓 403×3 如实登记、作者身份透明披露不贬竞品／CSDN 适配清单）——**待用户点名渠道发布**；③Staff Picks 按口径待触发；④MCP 探测报告 e5203011b（docs/调研报告/20261121-2050-MCP目录收录可行性-调研报告.md）：**可行档=punkpeye/awesome-mcp-servers（98k star、有 IntelliJ 插件先例条目）＋mcp.so（免费表单、Repository URL 口径）＋官方 MCP Registry（server.json websiteUrl 显式支持嵌入式形态＝PulseMCP/glama 上游母本，发一处联动多站）**；不可行=smithery（2026-10-31 关停开放通道转精选制）、PulseMCP（2026-09-03 起暂停收录）；glama 存疑偏低可零成本试探。材料定稿 `6d6fc02c7`（docs/内容营销/20261121-D249④MCP目录收录材料-草稿.md：awesome 条目行 ☕🏠＋server.json＋母本文案＋授权矩阵——awesome PR 助手可代办、Registry 用户 mcp-publisher GitHub OAuth、mcp.so/glama 两可）**提交待逐项授权**。
- **文档站批**（docs 仓=mybatis-plus-sql-visualizer-docs，双工作树 -docs=master/-docs-dev=dev；用户令「dev 合并主分支→生成计划→实施，不合流不部署」；三红线全守）：master→dev fast-forward；**dev 脏数据甄别=2026-11-10 旧同步残留（照原样提交等于数据回退，备份 tmp/pre-merge-backup-20261121/ 后还原）**；五笔 8e31986→8abbc82：v11.21 数据回填（下载 1204 与线上一致）、JSON-LD SoftwareApplication name=MyBatis SQL Visualizer＋alternateName 收窄为 ["SQL Visualizer"]（旧名两周即弃属实体噪音）、zh 首页 title/og:title＝「SQL Visualizer — IntelliJ IDEA 的 MyBatis / JPA SQL 预览与调试插件」（titleTemplate:false 无重复后缀）、GitHub star 合规引导（不用徽章 star=0）、反馈页评分条（W1 双语 V47 口径）、about 页生态澄清；npm run build exit 0。**llms.txt 与中英 FAQ 页已在线**（sitemap 实测）——GEO 地基已有一半；GEO 缺口=对比/适用场景页（新候选 D251 提出未拍板）；GEO 度量=人工抽查各家 AI 推荐提及与否入 V244 复测。

## 待用户动作（20261123 收尾刷新）

已消项：发版上传、D251/D252 实施、tag 申请邮件（`8dfb6944b`）、docs-dev 双推、首评帖双平台（GitHub Discussion #5 + Gitee Issue IKXDRH）、内测邀请清单（pass）、MCP Registry active、glama 收录且评 B 级、awesome PR #20459 检查全过待合并、mcp.so 关闭、**dev.to / 知乎三答 / 掘金 / CSDN 全部已发布**、CSDN 博客设置已调（简介曾填成网址、描述留空，均已修正；默认编辑器切 MarkDown）。
仍待：①**SEO 查询扩展已由用户手动装上并自测可用**（在自动化 Edge 里，扩展 ID `ccdmkkmbcajckolhhpkpkdocbneibnma`）——但它的触发方式是点浏览器工具栏图标，**CDP 点不到那一层**，需用户点一下、助手再读 `report.html`；②PR 跟进（awesome-mcp-servers #20459 待维护者、awesome-mybatis-plus #14 待 baomidou）；③百度 ICP 备案提额 + GSC 两周复盘（约 11-28）；④Staff Picks 等下载过数千（现 1240）；⑤Reddit 待用户亲自（验证墙 + 可能禁 AI 内容）；⑥Medium 已放弃；⑦**CSDN GEO 额度还剩 2 次**（每日 3 次），可用于检测 CSDN 新文或文档站页面。

## 外链生态从零到四（2026-11-23 一天内完成）

**这是本批次最有价值的产出——此前全网第三方内容为零，现在有 4 个真实外链**：

| 平台 | 状态 | 链接/读数 |
|---|---|---|
| dev.to | ✅ 已发 | https://dev.to/songrenshuo/stop-restarting-your-app-to-find-out-what-a-mybatis-plus-wrapper-generates-17d3（英文，8,897 字符，AI Disclosure=Some AI） |
| 知乎 | ✅ 三答 | 585217905（1.5 万浏览，2 图）/ 586736329（**16.6 万**，1 图）/ 391670848（**158.9 万**，2 图） |
| 掘金 | ✅ 已发 | https://juejin.cn/post/7711198817501216804（4,571 字符、分类后端、标签 Java、12 张 gif 全部正常加载、审核已通过） |
| CSDN 第一篇 | ✅ 已发 | ID 171253977：改完 Wrapper 先重启服务再翻日志（6,683 字符 HTML、12 图、标签 Java/MyBatis/IntelliJ IDEA/SQL/后端、封面 16:9 已设） |
| CSDN 第二篇 | ✅ 已发 | ID 171254346：不想为了看一条 SQL 去换 JDBC 驱动：p6spy 的几种替代方案（3,077 字符、2 张外链 gif 正常渲染、标签含 **p6spy**、封面复用） |
| MCP Registry | ✅ active | `io.github.SongRenShuo/sql-visualizer@2026.11.21` |
| glama | ✅ 收录 | https://glama.ai/mcp/servers/SongRenShuo/mybatis-plus-sql-visualizer（B 级） |
| Medium | ❌ 放弃 | 回调页处理失败（非风控，正常浏览器同样症状） |

### 知乎三答的内容差异化（避免被判推广）

- **585217905《MyBatis 的实用插件有哪些？》**：四类场景盘点（导航生成/日志还原/写前预览/MCP），本插件作为第三类选项，首句身份披露
- **586736329《自动生成 SQL 工具推荐》**：拆「生成」的三种含义（代码生成器 / 日志还原 / 代码预览），按需选型
- **391670848《IDEA 中帮助最大的插件》**：纯个人场景叙述（改 Wrapper 不知 SQL → 重启翻日志 → gutter 预览 + 运行期捕获），不列功能清单

三篇正文长度 800~1,000 字符，都带作者身份披露、竞品中性归类、边界如实。**同一问题不重复贴同文**，是知乎反 spam 的基本要求。

### 掘金发布的关键读数

- 编辑器是 **bytemd + CodeMirror**，`document.querySelector('.CodeMirror').CodeMirror.setValue(text)` 一次写入 4,571 字符（比逐字 insertText 快几十倍）
- **标签上限 1 个**（实测「你还能添加 0 个标签」），只能选 Java
- 分类「后端」为高亮选中态
- 新文需审核（个人主页显示「审核中」，通过后才有 `/post/<id>` 链接）；审核通过后 12 张 gif **外链全部正常渲染**（未被掘金拦截，懒加载需滚动触发）
- 作者注漏掉：原稿要求文末补「本文作者是插件作者」，提取正文时把该提示行排除在外，实际未落——**下次提取正文要检查这类「发布时补一句」的注记**

### 英文/中文平台发布实况（2026-11-23）

- **知乎已发布**：https://www.zhihu.com/question/585217905/answer/2108271653193106016 —— 问题《MyBatis 的实用插件有哪些？》（5 关注/15,157 浏览，发布前 3 个回答→发布后 4 个）；正文 955 字符 8 段，品牌名同步为「MyBatis SQL Visualizer（原名 SQL Visualizer）」；**配图 2 张**（`jpa-preview.gif` + `n1-badge.gif`，最终都在「三、」段之后、独立成块），托管到 `pica/picx.zhimg.com`（720×518 / 720×519）。curl 直取回答 URL 仍 403（知乎反爬，以浏览器页面为准）。记录 `eeeb5b18f` + `33d515217` + `2f1c99569`（排版返工）。
- **知乎配图返工（2026-11-23）**：首版图被插进第三段**句子中间**（`把 MyBatis-` 【图1】【图2】 `了按 Alt+Shift+J...`），把整句截断——用户当场指出。返工手段与坑位见 [[reference-edge-cdp-login-automation-20261121]] 知乎节：多行段落用「点底部中心」定位会落中间行；插图前必须先 Enter 建空行；atomic block 删不掉只能 Ctrl+A 重建。最终结构 10 block（5 段文本 / 2 图 / 3 段文本），`hasTruncation:false`、正文 1,046 字符。
- **知乎编辑器操作要点**：`写回答` 按钮普通 click 被 header 拦截 → 必须 DOM 级 `element.click()`；编辑器是 Draft.js（`.public-DraftEditor-content`），逐段 `keyboard.insertText` + `Enter`；**插图不走工具栏「图片」按钮**（点了不触发 filechooser）——直接给隐藏的 `input[type=file][accept*="image/gif"]` 用 `setInputFiles`；已发布回答改图走「编辑回答」→ 插图 → 「提交修改」。
- **Medium 已放弃（结论修正）**：自动化浏览器里点 Google 登录 → `/m/callback/google#state=...` 空白不跳转、`uid`/`sid` cookie 写了但服务端不认；**用户随后在自己的正常浏览器里重试，症状完全相同**——所以先前「反自动化风控」的判定不成立，真因是 **Medium 回调页本身处理失败**（怀疑与浏览器扩展注入有关：页面里实测存在 `plasmo-csui id=codebox-medium`（CodeBox）与 `data-immersive-translate-page-theme`（沉浸式翻译））。**处置：放弃 Medium**，稿件留在 `fc69e0dcc`，用户日后方便再试。Medium 发文 API 2023 年已废弃，无 API 路径。

### dev.to 已发布（2026-11-23）

- **dev.to 线上**：https://dev.to/songrenshuo/stop-restarting-your-app-to-find-out-what-a-mybatis-plus-wrapper-generates-17d3 ——标题 74 字符、正文 8,897 字符（去 AI 味优化后，原稿 9,334）、标签 `mybatis`/`java`/`sql`/`jetbrains`（4 个满额）、**AI Disclosure 设为「Some AI (AI-assisted)」**（三档 Hand Written / AI-assisted / Fully Autonomous）、HTTP 200 验证通过。
- **去 AI 味改法**（事实一条未动，只改表达）：打散重复三次的 `What it needs / gives / does not give` 三段式（改两处为叙述句）、`The formatting is not the hard part. The hard part is...` 排比→`is the easy part. What makes this hard is...`、`not X so much as Y` 修辞→`They answer different questions rather than competing`、`That last point matters more than it sounds.`→`That distinction is easy to miss.`、删 `stated plainly:`。
- **Medium 登录故障（见上节结论修正）**：`uid`/`sid` cookie 写了但服务端不认，正常浏览器同样症状——不是风控，是回调页处理失败（疑似扩展注入干扰）。已放弃。

### MCP 四通道终态（2026-11-23）
- **官方 Registry 发布成功**：`io.github.SongRenShuo/sql-visualizer@2026.11.21`，API 回读 `status=active`、`publishedAt=2026-11-23T08:50:53Z`——**websiteUrl-only 形态（无 packages/remotes）被官方接受**，调研报告 §5.5 未验证项销账；description 硬限 ≤100 字符（原 245 被 422 拒，压到 94 通过）。附带收益：PulseMCP 恢复后自动抓取。
- **glama 已收录**：https://glama.ai/mcp/servers/SongRenShuo/mybatis-plus-sql-visualizer（分类 Databases/Developer Tools/Code Analysis，badge HTTP 200）。注册实录：Name 须 full name（`SongRenShuo` 被拒→`Song Renshuo` 通过）、ALTCHA 人机验证自动化过不去须人工点、**OTP 经 QQ 邮箱 IMAP 读取**（`.local/email-smtp.json` 的授权码 SMTP/IMAP 通用）。
- **awesome-mcp-servers PR #20459**：按 bot 要求在条目行加 Glama score badge（格式对齐相邻条目：仓库链接后、图标前），推 fork 分支 `110f06f`，并回评说明「IDE 内嵌形态无独立进程可容器化」+ 引用 hechtcarmel 先例。**补 badge 后 bot 自动重跑两条检查全过**（`glama-check` → `glama-badge-check`，后者原文「Thank you for adding the Glama badge!」）。**glama 实测给本插件 B 级评分**——badge SVG title 为 `MyBatis SQL Visualizer – MCP server rated B on Glama`、`maintenance rated B`；**先前「健康检查按可从源码运行设计、插件形态大概率过不了」的预测被证伪：评分落在维护性维度，IDE 内嵌形态可过**。PR 现 `mergeable=true` / `mergeable_state=clean` / `changed_files=1` / head `110f06fa`，只等维护者合并（记录 `3000ea0e9`）。
- **mcp.so**：免费通道当日消失只剩 $39，用户不付费，关闭。

## GEO 现状与 D252（2026-11-23 立项）

- **AI 抽查基线 0/5**（报告 docs/调研报告/20261123-AI推荐抽查基线-调研报告.md，`125919d6c`）：秘塔/豆包/ChatGPT 有效问答无一提及本插件；**反向信号＝秘塔 Q2 与 ChatGPT Q1 主动推荐近名竞品 Mybatis SQL Viewer（18713，15,104 下载）**，存在 Viewer/Visualizer 混淆风险；Kimi/Perplexity/通义未取得（登录墙/注册墙/拒答）。
- **GEO 实测缺口**：FAQ 页 31 个问答对**零 FAQPage 标记**；llms.txt 全名仅出现 1 次、MCP 表述仅 2 处；第三方内容为零。文档站已有 WebSite/SoftwareApplication JSON-LD、sitemap、llms.txt/llms-full.txt（构建期 vitepress-plugin-llms 自动生成）。
- **D252 五件**：①FAQPage JSON-LD（最高性价比，改 config.mts 一处）②HowTo JSON-LD ③llms.txt 首行补全名+MCP 小节 ④对比页加「适合谁」判定表 ⑤英文第三方内容（dev.to/Reddit r/java/Medium）。
- **分工（用户 2026-11-23 令「1 3 4 5 派多个子智能体，2 放最后」）**：①③④合并给一路子代理——三项都落 docs 仓且 `.vitepress/config.mts` 是共同落点，拆多路会撞车；⑤英文稿独立一路（要先抓 r/java 版规确认 self-promotion 条款）；②发布包三稿（`4217c176b` 已备）按用户令排最后。

### D252 ①②③④ 已上线（2026-11-23 部署验证）

- **实现要点**：JSON-LD 走 md 文件 frontmatter `head:` 通道（站点唯一既有先例是 `guide/view-final-sql.md`，不引入 config 的 transformHead 第二套写法）；**llms.txt 是构建期 vitepress-plugin-llms 自动生成**——标题行取首页 frontmatter title、开头 `>` 摘要取 `config.description`（首页无 hero）、目录取各页 title+description，所以实体强化要改这三处源头而非手改生成物；`sitemap.xml` 同为构建期自动生成。
- **三笔提交**（docs 仓 dev）：`d93745d` FAQPage(31 问答×2 语言)+HowTo(7 步×2)、`ab6c5d3` llms.txt 实体强化（9 文件）、`de3b913` 对比页判定表（8 行，位置在三族盘点之前）。
- **推送+部署**：GitHub（令牌 URL 直推）+ Gitee（系统凭据、**不能加 `-c credential.helper=`**）均到 `de3b913`；**CF 令牌不在 `.local` 而在文档站主检出 `mybatis-plus-sql-visualizer-docs/.cf-token`（54 字节）**，export 后 `npm run deploy` exit 0（上传 167 文件、Pagefind 64 页）。
- **线上四项验证全命中**：`/guide/faq` FAQPage=1、`/guide/getting-started` HowTo=9（1 HowTo+1 HowToTool+7 HowToStep）、`/llms.txt` 全名出现 **8**（改前 1）、`/guide/compare-sql-tools` 判定表可见。
- **已知代价**：FAQ 的 JSON-LD 写在 frontmatter 里每页约 160 行，FAQ 增删问题要同步改 frontmatter 容易漏；llms.txt 全名恰 8 次卡阈值下限，后续精简正文需留意。
- **D252-⑤ 英文包**：`fc69e0dcc`（dev.to 1501 词 / Reddit 442 词 / Medium 差异清单）。**r/java 官方规则页全 403**（含 old.reddit、rules.json、r.jina.ai），只能从 **Wayback 2024-10-06 快照**取到 8 条规则；关键一条 **No Tutorials**（教程应去 r/learnjava）→ Reddit 稿改写为「问题+现状+提问」讨论帖形态；另两条未核实风险已标注：需先 modmail 征得版主同意、可能禁 AI 生成内容（若属实须用户按自己口吻重写）。
- 机制认知：RAG 型引擎（秘塔/Perplexity/Copilot 搜索）吃**可检索网页**，见效周级；纯语料型（ChatGPT 参数化知识）吃**训练语料**，见效月级。MCP Registry/glama/awesome 清单是 AI 圈高权重源，已占两处。

## CSDN GEO 工具首读（2026-11-23，额度 1/3）

CSDN 创作者中心自带 **GEO 工具**（`mp.csdn.net/geo`，免费每日 3 次）+ **SEO 数据**（`mp.csdn.net/seo`，是浏览器插件形态、网页端只有下载入口，未装）。GEO 工具可对任意已发布文章跑四平台（豆包/千问/百度AI/DeepSeek）检测，流程＝填标题+URL → 选平台 → 约 60~90 秒出报告。

**检测掘金那篇的结果（GEO 评分 73「需改进」）**：

| 指标 | 读数 |
|---|---|
| 百度收录 | **未收录**（明确短板） |
| 全网引用 | 10 |
| 独立域名来源 | 57 |
| 问题覆盖 | 10/10 |
| 同类型文章引用源排名 | **我方第 3**（前两名都是 CSDN 的 MyBatis SQL 日志文） |
| 豆包单平台 | 37 来源 / 10 问题 / **0 个引用** |

**最有价值的一条：高频来源域名 blog.csdn.net 被引用 131 次，juejin.cn 只有 27 次（4.8 倍差）**——这直接证明 CSDN 才是中文 AI 检索的主力来源，发 CSDN 的边际价值最高。同时暴露落差：我方内容「被检索到」但未「被回答引用」（豆包 0 引用），需要更多同主题内容 + 更高域名权重才能转化。

**CSDN 封面与 SEO 扩展（2026-11-23 追加）**：
- 封面已设——公众号那套 2.35:1 用 ffmpeg **pad**（不裁内容）成 1800×1012，底色取原图左上角像素 `rgb(245,247,250)`；上传后文章重新进审核
- **SEO 查询工具装不上**：它是浏览器插件，Edge 158 已禁命令行加载未打包扩展（`--load-extension` 与 `--disable-features=DisableLoadExtensionCommandLineSwitch` 都试过，扩展数仍为 0），只能让用户手动装（`edge://extensions/` → 开发人员模式 → 加载解压缩的扩展 → `.local/seo-ext/ext`）；扩展权限很宽（cookies/tabs/全站 host），已向用户披露
- CSDN 专栏创建入口未找到（管理页无新建按钮、编辑页点「新建分类专栏」无弹窗），未阻塞主线

**GEO 改进方案（基于 73 分首读，已入册）**：扣分主项＝百度未收录（可解，CSDN 是百度收录最快的技术站）+ 引用 10 次（需内容量堆）；**核心结论＝继续多发 CSDN**（域名引用 131 vs 掘金 27，4.8 倍）；建议再写 2~3 篇，主题全部取自文档站现成素材且都是 AI 高频提问——「不用 p6spy 看完整 SQL」（`guide/without-p6spy`）、「MyBatis 日志 ? 还原真实参数」（`guide/mybatis-log-params`）、「Wrapper 调试：改完条件立刻看 SQL」（`guide/view-final-sql`）；每篇换主题换标题换开头避免判重。**复测节奏**：CSDN 审核通过后用剩余 2 次额度检测 CSDN 版本，与掘金版 73 分对比验证「CSDN 优先」策略。

**CSDN 多篇的差异化配方（2026-11-23 第二篇实践，可复用）**：判重不只看正文重合度，还要换「痛点归属」——第一篇是开发流程痛点（改完 Wrapper 不知道 SQL）、第二篇换成运维/审计痛点（p6spy 要换 JDBC 驱动、多数据源与依赖审计改不动）；结构也随之变（第一篇三类工具生态盘点、第二篇单一问题的多路径对比）；关键词各占一头（Wrapper/预览 vs **p6spy**/JDBC 驱动）；开头一个是代码片段、一个是评审会被否的真实场景。**「p6spy」这类明确搜索意图词做标题，比泛化描述更容易被检索命中**。

各平台发布的技术要点（编辑器类型/注入法/gif 800px 硬限）见 [[reference-content-platform-publishing-20261123]]。

W1 五件文案各自落到用户眼前的位置、以及「首评帖发 Marketplace Reviews 有 self-review 风险」的判定，见 [[reference-w1-copy-carriers-and-selfreview-risk]]。

## 文档站 meta 全量收敛 + CSDN 第三篇待发（2026-11-23 收尾）

- **CSDN SEO 扩展诊断（用户手点图标后读报告）**：首页 description 165 字符被判超长（建议 150-160）；「图片缺少 ALT」实测**基本是误判**——14 张 img 里只有导航 logo 是 `alt=""`（VitePress 默认装饰性写法配 `aria-hidden`，a11y 上正确）；`keywords` 0 字符忽略（Google 已废弃）。其余全绿：Title 58 字符、H1×1/H2×9/H3×23、Canonical、OG/Twitter Card、内链 25 / 外链 4 / Dofollow 29。
- **description 全量收敛 10 处**：中文首页 165→159、`config.mts` siteDescription 252→159（og + llms.txt 共用）、en 首页 318→149、7 个英文功能页 168~244→151~159（ibatis-preview / xml-preview / compare-sql-tools / view-final-sql / mcp / sql-to-java / dialect-support）。全站 204 页扫描仅这 9 处超 160 且**全在 en 侧**；135 个无 description 的是 `docs/` 内部文档（`srcExclude` 排除，不影响线上）。
- **两次部署失败的真因是 YAML 不是缓存**：英文新值含 `IntelliJ IDEA: xxx` 的英文冒号+空格 → YAML 当键值分隔符 → 构建抛 `mapping values are not allowed here`；`npm run deploy` 用 `&&` 串联且只 tail 日志尾部 → **表现为 exit 0 而内容没更新**。修法：值单引号包裹 + 先 `yaml.safe_load` 验。我先误判成 VitePress 增量缓存、清 `.vitepress/cache` 重建仍旧值才找到真因——详见 [[pitfall-vitepress-frontmatter-yaml-and-logo]]。
- **logo alt 修复（三段式，前两段都是错判）**：①`logo: { light, alt }` 无效；②补 `dark` 后**仍然无效**——VitePress 1.6.4 的 logo 对象形式压根不渲染 alt（三项给全也一样）；③最终用 **`transformHtml` 构建期替换 HTML** 才生效，线上 14 张图 alt 为空数 **14→0**。中间还踩了自写正则的 bug（`'$1SQL Visualizer'` 产出 `alt=""SQL Visualizer` 缺闭合引号）。细节见 [[pitfall-vitepress-frontmatter-yaml-and-logo]]。
- **docs 仓已推双通道 `d969078`**（GitHub 令牌 URL 直推 + Gitee 系统凭据，共三笔：description 收敛 `368ab45`、logo 对象形式 `02b8655`、transformHtml `d969078`）。
- **CSDN 第三篇未发**：《MyBatis 日志里的问号怎么变成真实参数》（约 1,800 字、2 gif、HTML 3,569 字符），稿在 `.local/csdn-art3.md`；因**每日 2 篇额度用尽**点发布只弹上限框，且超额时内容不自动存草稿——次日按手册 §2.4 重填即可。
- **《多平台发布手册》已建**：`docs/内容营销/多平台发布手册.md`（`019886ee9` + 两条补充 `f1ee08852`/`7d64f85da`）——六平台入口/编辑器/标签规则/风格/坑位、配图规范、自动化速查、发布前 9 项清单、文档站配套规则。**下次发帖先读它。**

### 微信长文已按现状更新 + 公众号 HTML 已生成（2026-11-23，`80eb78ee1`）

原稿是 `docs/内容营销/20261026-微信推荐长文-服务未启SQL先知.md`（251 行，正文 140 行 + 附录发布清单）。结构风格未动，只更新事实：

| 项 | 原 → 现 |
|---|---|
| 品牌名 | SQL Visualizer → **MyBatis SQL Visualizer**（6 处，首次出现补「原名 SQL Visualizer」） |
| 版本数 | 17 → **24** |
| 时长 | 两个多月 → **三个多月** |
| 方言数（附录核对表） | 11 → **15** |
| 二维码 | `.png` → **`.jpg`**（站点 jpg 与 png 字节一致，png 实为 JPEG 内容） |
| 新增功能 | 补了独立 SQL 预览工作台（粘贴即格式化/填值/体检）、iBatis 2.x sqlMap 完整预览 |

- **公众号已发表（2026-11-23 22:06，用户令「你来完成发表」）**：`https://mp.weixin.qq.com/s/qlWxXJrMr1nD_NWyrCHfBg` —— 标题「服务未启，SQL 先知：一个把 Wrapper 变成 SQL 的 IDEA 插件」、原创声明（文字原创·快捷转载）、阅读原文指向官网、2599 字 14 图、群发通知已开。**合集 `SQL Visualizer`（album_id=4795766439984857090）已建并收录该文**（1 篇，连续阅读开，公开链接 `https://mp.weixin.qq.com/mp/appmsgalbum?action=getalbum&album_id=4795766439984857090`）。过程中修复的真问题＝整篇粘贴带图导致「自动保存失败」（13/14 图未转存），改逐张上传后正常；发表末步触发微信扫码验证（人工闸，用户已扫）。**用户明令两篇 Java 排错文（@AssertTrue、Swagger 空指针）先不要并进合集**。
- 公众号后续可做：①合集 1 篇时文章底部不显示「合集 · 连续阅读」卡片，需第 2 篇才露出（等下一篇技术文）；②微信自动生成的「贴图草稿」可发一轮触达非粉丝，未动待用户决定。

## 协作教训（本轮新增证据）

3 路后台子代理即触发 1302 并发限流（此前口径 4 路）——D246 实施代理被打断在「代码已改完未提交」，主控验尸接手（git status+grep 四处标记验改动→复核对账→补跑测试→提交）收口；SendMessage 恢复已完成代理做返工成功（文档站 alternateName/title 返工、tags 补选复用坑位经验两例）。主控失误登记：口述「已发修正口径」但漏调 SendMessage——** claimed-not-sent 也要入账**。

## 2026-11-24 续批：CSDN 第三篇补发 + 三条新渠道

> **本节取代前文两处过期结论**：①「CSDN 第三篇未发」（§文档站 meta 收敛）作废，2026-11-24 08:09 已发；②「CSDN GEO 额度还剩 2 次」已用掉——当日测两篇，3 次/天配额只剩 1。

- **CSDN 第三篇已发**：ID `171284251`《MyBatis 日志里的问号怎么变成真实参数》，08:07 提交 → 08:09 过审（管理页显示「高质量」、无审核中标记），标签 MyBatis / SQL / IntelliJ IDEA / 日志，摘要 136 字，封面 16:9（`i-blog.csdnimg.cn/direct/029fd17d….png`）。同日两次 GEO 复测（第三篇 + 最早那篇）**都是 0 分**，与掘金 73 分形成对照 → 见 [[reference-content-platform-publishing-20261123]]「域名权重≠单篇收录」，CSDN 改成隔 3–7 天再测。
- **小红书首发已过审**：笔记 ID `6b04e46b000000002c00de9f`，首日 **9 次曝光**；标题「改完 Wrapper 不用重启就能看 SQL」（20 字满额）、3 图（演示 gif 抽帧 + 插件市场截图）、合集「IDEA 效率插件」、已声明原创。公开链接必须带 `xsec_token`（裸 `/explore/<id>` 返回「页面不见了」），用户手机端可正常打开。
- **51CTO 首发待审核**：ID `15118232` → `blog.51cto.com/u_17818757/15118232`，发布弹窗提示「1 小时内人工审核」。差异化角度＝**静态解析要解决的四个技术问题**（链式调用序列还原 / Lambda 方法引用映射列名 / 条件首参布尔求值 / 跨方法 Wrapper 传递）+ 运行期 JDBC 抓取 + 边界，与已发六篇不重复；分类「后端开发 › Java」。**缺 gif 待补**。用户的 51CTO VIP 是**学堂课程会员**，与博客流量无关。**外部无登录访问撞 EdgeOne 人机验证**（「请勾选下方复选框」），有反爬，别指望它像掘金那样快被 AI 索引。
- **51CTO 补 gif：能改但插不进去（2026-11-24 收口）**：待审核期间**可以编辑**（文章管理 → 「编辑」→ `/blogger/publish/<id>`，正文 3243 字符完好）；但**脚本插不进图**——喂 `input.upload_input` 上传到腾讯云 COS 成功却不插入正文、markdown 图片语法变纯文本还切断段落、工具栏按钮无 title/文字/可识别 class。**连按 Ctrl+Z 会把编辑器清空**，撤销过头应立即 `reload()` 而非继续撤销（服务端数据不受影响，实测刷新恢复）。结论：补图只能人工点工具栏。细节见 [[reference-content-platform-publishing-20261123]]。
- **Hashnode 卡在建博客**：账号 `@songrenshuo` 已建、onboarding 两步走完（名称 / 标语 140 字 / GitHub / About 376 字），但 publication 未创建 → 无法发帖；建博客入口未找到（`/new-blog`、`/editor`、`/onboard/blog`、`/settings/aeo` 全不可用），待用户指认。AEO 工具包细节见 [[reference-content-platform-publishing-20261123]]。
- **Agensi skill 已上线**（审核仅 12 分钟）：[[reference-agensi-skills-marketplace-20261124]]
- **下批已全部结项（2026-11-24）**：掘金第二篇 `https://juejin.cn/post/7711288991382781994`（1713 字，踩坑向，封面已设，**gif 只能人工上传**）、dev.to 第二篇 `https://dev.to/songrenshuo/why-your-mybatis-logs-show-question-marks-and-how-to-turn-them-into-runnable-sql-4b0e`（英文同主题，2 张 gif 已自动转存 media2 CDN）、博客园首篇 `https://www.cnblogs.com/songrenshuo/p/23763306`（经验叙事向，外链 gif 直链可用、已勾 AI 声明、投首页候选区、合集「MyBatis 与 SQL 调试」`collectionId=45638` 已关联）。**51CTO 补图仍待人工**（脚本三条路全废，见 [[reference-content-platform-publishing-20261123]]）。

## 内容台账与跨平台差异化矩阵（2026-11-24 建）

**`docs/内容营销/已发布内容清单.md` 是已发内容的唯一台账**——平台 / 篇数 / 每篇标题+链接+发布时间+摘要+关键设置（原创·封面·标签·合集）/ 当期数据 / GEO 读数记录 + 维护约定。下次问「发过什么、链接在哪、数据如何」先读它，别翻记忆或会话记录。

**同一主题拆多角度的配方（避免跨平台判重）**：本轮「SQL 可见性」一个主题写了五种形态，各平台各取其一——

| 角度 | 落点 |
|---|---|
| 技术实现（静态解析四问题 + JDBC 抓取 + 边界） | 51CTO |
| 踩坑清单（六个真实还原陷阱） | 掘金 / CSDN 第三篇偏教程 |
| 教程（成因 + 三方案选型） | CSDN |
| 经验叙事（三年排查史四阶段演进） | 博客园 |
| 英文第一人称叙事 | dev.to |

**判重不只看正文重合度，还要换痛点归属与结构**：开发流程痛点 vs 运维审计痛点是两套开头；生态盘点 vs 单问题多路径是两套结构；关键词各占一头（Wrapper/预览 vs p6spy/JDBC 驱动）。
- **协作纪律确认**：用户要求「派子智能体做掉 51CTO 活动与专栏」，但**子代理接不了浏览器操作**——纪律是「同一时刻只允许一个 GUI 操作者」，并发会互相打断，这类任务只能主控串行做。

## 2026-11-26：评价资产破零 + 下载翻倍（本轮 API 实测）

- **评分破零**：`GET https://plugins.jetbrains.com/api/plugins/33633/rating` → `{"votes":{},"meanVotes":2,"meanRating":4.06326}`。**「0 评 0 票」延续二十余轮的判定到此终结**（主控独立复核两次同一读数）。
- **下载 687 → 1,326**（第 77 版盘点为 687，6 天约 +639，≈106/天，含 11-23 改名与多平台营销推峰）。
- **Marketplace 顶行 2026.11.25**（32 个版本中 beta 命中 0，内测包不收录为设计）；最新正式版 Gitee id `1365576` / GitHub `/releases/latest` 同为 2026.11.25。
- **插件 id 纠错**：第 77 版盘点正文写的 `28186` 是无关插件 Firebae；**正确 id 一直是 33633**（仓内 `docs/memory-archive/` 与全部内容营销材料此前均用对，仅盘点正文笔误）。
- **新漂移**：GitHub 镜像 master 停在 `7d4550e58`，落后 Gitee 5 笔（含 `da9926779` 清单追平 beta.2 那笔），故 GitHub raw 的 update.json 仍指 beta.1；**插件清单源硬编码 Gitee raw（`update/UpdateSource.kt:31`），用户升级链路无影响**。
- **CI 无 Marketplace 上传步骤**（grep 零命中）——正式版上传仍是用户手工动作，Marketplace 腿只是 243/253/263 兼容性门禁。

## 2026-11-26 收尾：F 批只剩两件（F1/F3/F6 均已闭环）

用户问「这些可能做过了」，逐项回查后**三项从待办划掉**，只剩 F4/F5：

| 项 | 终态 | 依据 |
|---|---|---|
| **F1 掘金第二篇配图** | ✅ **已完成**（用户人工补） | 线上 `juejin.cn/post/7711288991382781994` 的 `.article-content` 实核 **3 图**（正文两张 alt=「Wrapper 链静态预览…」「enhanced-capture.gif」+ 第三张同哈希图作封面，转存 `p9-xtjj-sign.byteimg.com`）。台账 `docs/内容营销/已发布内容清单.md` 概览与明细均已改。**补图脚本确实补不了**（编辑入口一律复用最近草稿 id `7712047094928801830`、无按 post id 的 URL）——这条坑留给下次同平台发帖，但本次是人工做掉的 |
| **F2 51CTO** | 🟡 配图早已补完，只剩过审复核 | 清单 §2.7 L201「过审后补了 2 张 gif + 单图封面」、L209「作者手动补了 2 张 gif」。前一轮记「图未补」是错的；唯一未知＝补图/改封面后「重新进入待审核」之后没有终点记录，登录看一眼即可 |
| **F3 Marketplace 上传** | ✅ **已上架** | `/api/plugins/33633/updates` 顶行 2026.11.25 且 `approve:true`+`listed:true`+`hidden:false` |
| **F6 两个 awesome PR** | ✅ **无需任何动作** | PR #20459 描述末尾早有整段「Update: Glama backlink added」（徽章 markdown + 提交 `b47fa5630` IN master）；维护者 11-24 OWNER 提示要求的两件事都已满足。**前一轮「PR 描述里没写」是子代理只读描述前半段的误判**（该通用教训已迁 `~/.zcode/cli/memories/global/from-mpvs-20261127/pitfall-subagent-reads-first-half-of-long-doc.md`） |
| **F4 Staff Picks / F5 ICP+GSC** | ❌ 仍待 | F4 下载 1,326 未达官方建议的数千；F5 ICP 需用户在百度后台填号，GSC 复盘 11-28 才到期 |

**教训**：「这条还要用户做」的清单要按**用户最近一次动作**回查，别照抄前一轮的判断——本轮 5 项里 3 项其实已经做完，全靠用户一句反问才纠回来。

