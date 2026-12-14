---
name: reference-marketplace-api-quirks
description: JetBrains Marketplace API 实测坑——downloads 聚合刷新>24h（凌晨抓增量恒 0）、comments 默认截断 20 须带 size=100、meanRating 是全局常量坏字段；评价=comments 端点、/reviews 死路、Reviews 页前端渲染、「评价消失」诊断；描述页三坑（前 40 字符=预览卡文案、`<hr/>` 与 HTML 注释被剥离、包内描述不等于线上）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_809d5922-6eba-428c-aa02-c8da2dd09e22
---

# Marketplace API 实测坑（2026-09-24 第十二轮调研实证）

竞品横向对比轮（`docs/调研报告/` 月更系列）抓数据时按此口径：

1. **downloads 聚合计数刷新周期 >24h**：16 家插件 24h 增量逐字节全 0，X-Cache: Miss + 随机参数重抓排除 CDN 缓存，rating 常量在动证明数据在刷新——本地凌晨（01 点档）双点抓取测不出增量。**增量读数改上午时点抓取，或用 updates 端点 per-version downloads 交叉验证**。历史上基于 downloads 差值的「日增 N」读数（如第十~十一轮的 Log Free +170/日）都是周期跳变伪象，已降级。
2. **comments 端点默认截断 20 条**：必须带 `?size=100`（头部三家 100 封顶）。
3. **`rating` 端点的 `meanRating` 是服务端全局常量坏字段**（2026-09 实测从 4.06402 微调到 4.06375，所有插件同一值）——均分一律用 votes 星级分布加权 Σ(星×票)/Σ票。**2026-11-27 第四次交叉验证：4.06327→4.06345，8 个异构插件读数逐字相同**；它随站点整体票池浮动，任何把它当快照常量硬编码的脚本都会漂。

另：`hasUnapprovedUpdate=true` 确会在「有待审版本」时置位（MyBatisX 长期 true 实证）；**过审后 updates 列表会出现新条目（approve=true、listed=true、cdate=过审日），旗标翻 false**（2026-09-27 本插件 2026.9.23 过审实证——「API 无回执」旧口径作废，公开 API 可判放行；待审期间仍只有后台人工可确认）。抓取走 `curl -x http://127.0.0.1:7890`（requests 走代理 TLS 被掐）。关联 [[project-release-workflow]]。

**端点补充口径（2026-09-28 第十六轮调研实证）**：④ `/api/plugins/{id}/versions` 端点已失效（任何 family 值均 400）——兼容区间一律用 `/api/plugins/{id}/updates?size=N&sortBy=date` 取最新条目的 since/until（无 until=无上限；条目含 approve/listed/hidden/channel/downloads）；⑤ searchPlugins 的 `max` 服务端钳到 **20**（30/50/100 报 Invalid max value），全量覆盖用 offset 翻页；⑥ comments 端点实测**忽略 offset**——**2026-11-27 更正：它不是忽略 offset，而是分页参数叫 `page`**（`?size=30&page=N`，page=1..6 逐页递进；传 `offset` 会重复返回同一批）。**同时推翻「API 无评论端点、只能二手转述」的旧判定**——端点存在且能给出一手评论原文（rating/comment/author/cdate 全在），第 46 轮的全部竞品痛点取证均来自它。⑦ 评分口径=直方图加权 Σ(星×票)/Σ票（hits 自带 rating 与直方图有 ±0.1~0.2 出入，以 /rating 直方图为准）。

**本插件身份与盯梢口径（20260927 实测）**：Marketplace 插件 ID=**33633**（xmlId `cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer`，名 SQL Visualizer；`GET /api/searchPlugins?search=...&limit=N` 可直取）；发行盯梢三件＝`/api/plugins/33633/updates?size=5` 列表最新版本（=当前在售，公开列表不含待审条目）+ `/api/plugins/33633` 的 `hasUnapprovedUpdate`/`downloads`。关联 [[project-release-workflow]]。

## 描述（description）页三坑（2026-10-08 T-PluginDescReshape 实测）

1. **前 40 字符 = 预览卡文案，且不可单独修改**（官方 best-practices「Tips and Tricks」原文：The first 40 characters of the plugin description must be in English and contain a short summary … you can't amend the text of a plugin card separately）。API 的 `preview` 字段即该文案，实测按**约 150~170 字符**截断加省略号——首句写短句、第二句承载完整说明，别让截断落在半句。
2. **平台会剥离 `<hr/>` 与 HTML 注释**——实测对比：本地 tag `2026.10.7` 的 `plugin.xml` 描述含 `<hr/>` 与一条注释，`GET /api/plugins/33633` 返回的同版本描述里 `<hr` 出现 **0 次**、注释同样消失，结果中英两段语言直接首尾粘连（用户视角「描述有点乱」的根因）。保留并在售实测可见的标签=`p`/`b`/`h3`/`ul`/`li`/`code`/`a`；`&middot;`/`&mdash;` 实体正常渲染。中英分段**改用 `<h3>` 分节标题**（线上实测保留）而不是靠分隔线。
3. **页面描述与包内描述是两份数据**：默认取包内 `plugin.xml <description>`；在插件页编辑后平台让你二选一「始终使用页面描述」/「页面描述用到下次上传为止」——**选前者会让包内描述永久失效**。本仓现状=随上传覆盖（`preserveUIEdits=false`），**只改 plugin.xml 不会立刻改线上**（20261008 实测：最新已上架 2026.10.7，v2026.10.9 尚未上传）。规程细则见 [[project-release-workflow]]。
4. 官方 DO/DON'T 里对本仓有实际约束的两条：英文优先（但硬约束只在前 40 字符，**中文正文在上不违规**，参考件 MyBatisCodeHelperPro 即「顶部英文摘要行 + 中文正文在上」）、**禁无法核验的声明**（"every release since … continuously adapted" 这类要改写成可查证句式）。图片走 Media 区（描述内嵌外链图有 302 防盗链坑，见 `pitfall-gitee-hotlink-302`）。

描述侧的防回归守卫＝`config/PluginXmlStructureGuardTest` 四条（禁 `<hr`/注释、首 40 字符 ASCII、数字与行为声明对账、双语同构且中文在前），见 [[project-doc-conventions]]。

## Reviews（评价）端点与「评价消失」诊断（2026-11-17 实测）

用户报「收到评价邮件、内置浏览器看得到，现在却看不到了」——按此口径核，勿先怀疑缓存：

1. **Reviews 页是纯前端渲染**：`curl`/WebFetch 抓 `/plugin/33633/reviews` 只得到空壳 HTML，没有任何评价数据（页面 meta 只有 `productFamily=intellij`、`pluginId=33633`、`buildVersion=38077`）。想找接口就从 meta 读 `buildVersion`，抓 `/static/versions/<buildVersion>/index.js`（约 1MB 压缩 bundle）grep URL builder——本轮就是这样定位的：评价加载走模块里的 `J0(pluginId,"comments")` → `/api/plugins/{id}/comments?size=N`。
2. **评价＝comments 端点**：`GET /api/plugins/{id}/comments?size=100` 返回评价数组，字段＝`rating`/`comment`(HTML)/`author`/`cdate`(毫秒 epoch 字符串)/`plugin`/`votes`/`resolveState`/`repliesCount`。这就是第 2 条已记的 comments 端点，Reviews tab 用的也是它，没有单独的 reviews 数据源。
3. **`/api/plugins/{id}/reviews` 是死路**：`/reviews?offset=..&limit=..` 或任何 family 值（idea / INTELLIJ / intellij / all / IDEA）都返回 400 `{"statusCode":400,"message":"Parameter 'family' is incorrect"}`（`/rating?family=INTELLIJ` 反而 200 但忽略 family），别再试 reviews。
4. **「评价消失」判据**：同时看两处——`/comments` 返回 `[]` 且 `/rating` 返回 `{"votes":{},"meanVotes":2,"meanRating":4.06541}` 就是本插件当前真值（`meanRating` 是已记录的全局坏常量，**`votes` 空才是真信号**）；对照插件 9837 同端点满数据（`votes:{"5":192,...}`）证明接口没坏 ⇒ 结论是评价确实从公开数据消失，不是我们这边缓存。内置浏览器（JCEF）显示旧页面才是缓存，解释不了接口空。
5. **核实/处置路径**：让用户用外部浏览器无痕窗开 reviews 页（排除 JCEF 缓存）→ 登录作者后台 `plugins.jetbrains.com/author/me` → My Plugins → SQL Visualizer → Reviews 看是否还在、有无 spam/hidden 标记 → 被误判垃圾则后台/支持申诉，作者自删则无法恢复。与发版/更新通道无关，不动仓库。
6. **本轮实例（留痕，避免重复调查）**：2026-11-10 收到 5★ 评价邮件，作者「穆也赛尔 买买尔江」，长篇中文推广式正文带 emoji；到 2026-11-17 公开 `/comments` 已空、`rating.votes` 空。截图里显示的 4.4/该评价均为旧缓存页。最可能＝JetBrains 反垃圾事后隐藏（平台标注 "JetBrains doesn't verify reviews"＝先发后审）或评价者自删。

5. **参考件实测（2026-10-08，用户点名「参考下这个插件的精华，需求池|中文文档，中文放在上面」→ MyBatisCodeHelperPro `/api/plugins/9837`，143.5 万下载）**：其描述形态＝**顶部一行英文摘要**（`preview` 实测亦为英文，故硬约束满足）→ 一行中文摘要 → **一行链接平铺**（`Issues | BiliBili | 中文文档`，一条 `<p>` 内四个内联 `<a>`）→ `<h3>中文:</h3>` 正文在上 → `<h3>Features:</h3>` 英文在下。**关键结论：顶部英文摘要行 + 中文正文在上可以并存且已在售过审**。不照抄的两点＝它的英文清单格式松散（裸文本行、`<p>`/`<li>` 混排）、通篇「最好的…」最高级措辞（与官方「避免无法验证的声明」相抵）。
6. 用户对描述的**硬性语义**（2026-10-08 追加指令）：**中文放上面**；链接行给中文文档与需求池入口（本仓对应 `sql-visualizer.jvtools.cn/`〔中文站〕、`/en/`〔英文站〕、`/about/feedback`〔需求池〕、Marketplace 页——20261008 四链实测全 200）。

**描述写完后怎么给用户看效果**（2026-10-08 实证做法，可复用）：生成一份 HTML 渲染预览件放 **`build/`（gitignored，不入库）**，上半屏渲染 Marketplace 预览卡文案（前 168 字符 + 首 40 字符原样贴出）、下半屏渲染描述全文——用户不改代码就能看观感，省一轮 runIde 走查。本轮产物＝`build/desc-preview.html`。

**「IDE 里 plugin.xml 的 optional depends 行内爆红」的判读（2026-10-08 用户问询）**：`<depends optional="true">com.intellij.mcpServer` / `com.intellij.ml.llm` 在 IDE 打开 plugin.xml 时被标红属**检查器环境口径**，不是缺陷也不影响构建/Verifier/发行。成因＝构建基准 IU-2024.3.7.1 的 distro 里这两个插件不存在，而 `build.gradle.kts` 刻意零声明（ml-llm 只在 `gifRecord` 模式 `plugin("com.intellij.ml.llm","262.9437.276")`，编译期类型来自 `src/mcpStub` 桩源集）——同一文件对 JCEF 写过同款原因：对目标 distro 不存在的插件做常规声明会导致依赖解析失败。**不要**为了消红往 build.gradle.kts 补 `bundledPlugin(...)`（243 distro 没有它会重演解析失败，且依赖声明与运行期是否加载 optional 文件无关）。实测支撑：`./gradlew test …PluginXmlStructureGuardTest`（22/0/0）输出里 `mcpServer`/`ml.llm`/「无法解析」命中 0；`verifyPluginProjectConfiguration` 只报一条既有无关项（`sourceCompatibility` 17 vs 平台要求 21）。用户 20261008 决定「先不动」。同族还有仓内两说：MCP 所需 IDE 版本＝`plugin.xml:94` 注释「253+/262 内置」vs `mcp-optional.xml`/CHANGELOG「2025.2+」（描述暂写「近版 IDE 内置」规避）。

## 搜索/标签/名称面（2026-11-21 可发现性调研实测，D244~D250 批次）

1. **searchPlugins 每页固定返回 10 条**（`limit` 参数不生效——16 轮记的「max 钳到 20」与本次实测并存：limit 传了也不扩，翻页按 offset+=实际返回条数做就与页大小无关）；位次=绝对序号。逐词翻页取位次的现成脚本＝dev-support/marketplace-rank/read-rank.ps1（D250）。

   **2026-11-27 更正（第 46 轮实测）**：`max` 的合法上限实测是 **24**，不是 20 也不是 100/200——`max=25` 起全部 400 `{"statusCode":400,"message":"Invalid max value: N."}`（试过 25/30/50/60/100/200 全拒，24 通过）。要拿我方位次必须 **`offset` 分页步长 24** 扫描；只取前 24 名会把「位次 >24」全部误判成未上榜。响应里的 `total` 字段才是词池总数（r45 报告的「157/250/63」即此字段）。
2. **tags 是封闭官方分类表**：后台 General Information 的 tags 控件（Ring UI Autocomplete）只能从官方分类建议里选，自定义词（mybatis/jpa 等）建议接口全空、无自建词通道；缺的分类词按官方 best-practices 可邮件申请。已挂 9 个（Code Editing/Code Quality/Code Tools/Database/Debugging/Framework/Inspection/JEE/XML）。
3. **后台 General Information 没有名称编辑字段**——插件展示名只能随版本上传改（官方口径「名称改动须随新版本上传生效」）；后台可改的是 tags/描述/截图等。名称官方软约束 1~4 词 ≤20 字符。
4. **排名公式（plugins-ranking.html 原文复核）**：文本相关性 × log10(1+5×downloads) × sqrt(rating)；五索引字段=ID/名称/描述/标签/厂商；**最近更新时间不参与默认排序**；评分贝叶斯平均 (sum+2×meanVote)/(count+2)。详册见 [[project-discoverability-d244-250-20261121]]。
5. `GET /api/plugins/{id}/reviews` 对 GET 恒 400（与第 3 条 Reviews 节的 family 报错口径一致，reviews 端点彻底死路）；`?fullInfo=true` 可公开读 `preserveUIEdits`（20261121 实测 false）与 tags 数组。

## Getting Started 后台字段（2026-11-23 实测，编辑即时生效无需发版）

插件编辑页 `plugins.jetbrains.com/plugin/<id>/edit` 的 **Getting Started 是单语言 textarea 字段**（不像描述区分中英、页面上的中/English 切换只作用于描述区；只能二选一）。用户绝大多数是国内就写中文，别默认英文。

**程序化取这段内容的字段名＝`docText`**（`GET /api/plugins/{id}?fullInfo=true` 返回，2026-11-27 实测本插件 486 字符）：它在公开页渲染成描述下方的「Getting started」区块，**不在 `description` 里**，也不受 `preserveUIEdits` 控制。判「插件页文字总量」或核对线上文案时必须把两者都算上——只读 `description` 会漏掉整块 Getting Started。

1. **存 Markdown 原文会翻车**：平台对 Getting Started 按纯文本渲染，`**粗体**`、反引号、`>` 引用全部原样显示，且 `\n` 在普通 div 里不换行 ⇒ 长句挤成一坨。编辑框提示明写 **"Use HTML tags to add formatting"**——正解是写 `<ol><li><b>…</b></li>…</ol><p>…</p><code>…</code>`，保存后公开页立即渲染成真有序列表、换行与加粗正常。
2. **编辑动作**：点该区 `Edit Section`（Playwright 可能因 aria 判 not enabled，用 `page.mouse.click(x,y)` 真实坐标点）；填 textarea 用原生 setter `Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(ta, html)` + `dispatchEvent(new Event('input',{bubbles:true}))`（React 受控组件），再点 `Save`；**保存即上线，不需要走发版**。
3. **验证必须匿名 context**：作者登录态下打开自己的公开插件页会被自动重定向到 `/edit`，看到的还是编辑态；用 `browser_tabs new isolatedContext` 开无登录窗访问公开 URL 才是真实渲染。填值记得同步把搜索词改成新名（本轮 MyBatis SQL Visualizer）。关联 [[project-release-v2026-11-23-zhengshi]]。

## 兼容性校验「一直转圈」与 Under review 判读（2026-11-25 发版后实测）

用户问「插件市场插件校验一直加载中，正常吗」——按此口径答，**不要建议重传**：

1. **Status: Under review 是正常的审核队列态**。配合 `hasUnapprovedUpdate=true`、公开 updates 列表仍停在上一版（本轮停在 2026.11.23），就是「在审」档；审核期内公开列表看不到本版、版本下载数 0 都不是失败信号。
2. **Compatibility verification 表格里多行 spinner（转圈）是平台 Plugin Verifier 的异步排队**，页面自己写「Verifications take approximately 10 to 15 minutes」，实测可拖到数小时（本轮 12:33 发起、16:10 仍多条全转圈）。只要已有一行 `Success`（No issues occurred during the IDE run with the plugin installed），且发行 CI 的 verify×3 / marketplace×3 全绿，就不用管——插件本身已有背书。
3. **不要重传、不改包**：重传只会把审核排队重置回起点。真正的失败信号是出现红色 failed verdict 或收到审核退回通知；若到次日仍全转圈且没有任何新 Success，才点页面的 Schedule Verification 重新安排一次校验。

## 判「某正式版是否已上传并上架」的直读口径（2026-11-26 实测）

别只看插件实体的顶行，用 **`/api/plugins/{id}/updates?size=3`**：每条含 `version` / `approve` / `listed` / `hidden` / `cdate`。
- `approve:true` + `listed:true` + `hidden:false` = **已过审并在售**；本轮实测 2026.11.25 就是这状态（cdate 2026-11-25 12:33 CST），据此可以把「Marketplace 待上传」从待办里划掉。
- **`cdate` 是毫秒**，但端点返回的是**字符串**（`"1795581228000"`），直接 `/1000` 会抛 `unsupported operand type(s) for /: 'str' and 'int'`——先 `int()`。
- 32 个历史版本里 `beta` 命中 0，坐实「内测包不入 Marketplace」是设计而不是漏传。

## 插件 id 必用 33633（一处历史误记）

本插件 Marketplace id 一直是 **33633**（xmlId `cn.song.mybatisplus.visualizer.mybatis-plus-sql-visualizer`）。2026-11-26 的第 77 版全景盘点正文曾写成 **28186**——那是无关插件 Firebae 的 id，`GET /api/plugins/28186` 会拿到别人的实体。仓内 `docs/memory-archive/` 与全部内容营销材料此前用的都是 33633，只有盘点正文笔误，引用前以 33633 为准。

## 兼容区间与「成交份数」的取数口径（2026-11-27 写兼容性内容时实测）

1. **区间取 `/api/plugins/{id}/updates?size=N`**：每条含 `version` / `since` / `until` / `cdate`，形如 `since:"251.0"`、`until:"263.*"`，**`until` 为空串 = 无上限**。插件页的 Compatibility 块只显示最新版，要核对多家或核对历史版只能走这个端点。
2. **`cdate` 两种单位**：updates 端点返回**秒**（如 `1795000712`），`/api/plugins/{id}` 实体返回**毫秒**（如 `1795747303...`）。先判量级再除，别一刀切 `/1000`（会抛 `str / int`）。
3. **`purchaseInfo` 里没有任何成交/购买份数**：只有 `productCode` / `buyUrl` / `purchaseTerms` / `optional` / `trialPeriod`；`downloads` 是累计下载、`pricingModel` 只标 FREE/PAID。**竞品对比里不要写「成交 N 份」——API 查不到，不可复核**（2026-11-27 据此删掉了旧稿的「EF Log2SQL 成交 3 份」，改用可复核的 24 下载）。
4. 上架日与免费/付费一次可取：`/api/plugins/{id}` 的 `cdate`（毫秒）与 `pricingModel`；本轮实测 Mybatis Terminator 34574 = FREE 32 下载、EF Log2SQL 34032 = PAID + 30 天试用 24 下载。
