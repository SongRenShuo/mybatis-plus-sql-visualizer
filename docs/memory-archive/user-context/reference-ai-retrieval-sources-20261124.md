---
name: reference-ai-retrieval-sources-20261124
description: 直接看 AI 实时检索抓了谁（区别于 CSDN GEO 工具的评分）——2026-11-24 DeepSeek「MyBatis
  调试插件推荐」实测 15 个真实来源：知乎 4 条居首、CSDN 零命中、我方掘金文章被当主信息源、我方知乎回答在引用列表；官网与 GitHub 检索权重为
  0；含「新会话+追问列链接+读 DOM <a>」的观察口径；20261129 补竞品来源集中度（plugins.jetbrains.com + github.com 占 29%）与 locdd 订正（第 12 号来源是我方回帖）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

CSDN 的 GEO 工具给的是**单篇评分与域名累计引用数**；这份记的是**AI 某一次真实检索到底抓了哪些站**。两者会给相反结论，做发布优先级时要看后者。

## 2026-11-24 首次实测：DeepSeek「MyBatis 调试插件推荐」

用户开「智能搜索」问「推荐下 MyBatis 与 SQL 调试的 IDEA 插件」，随后追问「把你搜到的网页链接都给我列出来」，AI 答「搜索到 22 个网页」。

**AI 的推荐位次（括号内为引用数）**：MyBatisX(12) > MyBatisCodeHelper-Pro(10) > MyBatis Log Free(8) > **MyBatis SQL Visualizer(5)** > PawSQL(4) > DebugTools(1)。我方排在「按场景补充」段首位，AI 原话「想在写代码时就预览 SQL（不启动服务）」——描述与我们文章里的词完全一致。

**15 个真实来源（从页面 DOM 的 `<a>` 取，不是抄 AI 正文的列表）**

| 域名 | 条数 | 内容 |
|---|---|---|
| zhuanlan.zhihu.com | 3 | 三篇 MyBatis 相关专栏文 |
| www.zhihu.com | 1 | 问题「MyBatis 的实用插件有哪些？」的**我方回答** |
| baomidou.com | 2 | MyBatis-Plus 官方文档（中/英 MyBatis-X） |
| docs.pawsql.com / debug-tools.cc | 2 | 竞品官方文档 |
| plugins.jetbrains.com | 1 | Marketplace 搜索页 |
| cloud.tencent.cn | 1 | MyBatisCodeHelper-Pro 介绍文 |
| developer.aliyun.com | 1 | mybatis-sql-viewer 介绍文（竞品） |
| juejin.cn | 1 | **我方文章**《改完 Wrapper 先重启服务再翻日志？》 |
| www.cnblogs.com | 1 | 他人 MyBatis 文章 |
| m.toutiao.com | 1 | 头条聚合文 |
| github.com | 1 | MyBatisCodeHelper-Pro quickstart |
| **blog.csdn.net** | **0** | — |

## 三条结论（与 GEO 工具读数冲突时以这里为准）

1. **域名权重 ≠ 单篇会被收录。** GEO 工具显示 `blog.csdn.net` 被引用 131 次（全场最高），但这次实时检索 CSDN **一条都没有**；反观掘金（27 次）那 1 条就是我方新文。CSDN 站内老文有引用池，新文抓取慢。
2. **知乎是本次最大来源池（4/15），也是我们覆盖最薄的一块**——当时只有 3 条回答、0 篇文章。这条直接触发了当天补发知乎专栏文章。
3. **官方站与 GitHub 检索权重为 0。** AI 自己说「我这次搜到的直接官方链接不多」——官网 `sql-visualizer.jvtools.cn` 与 GitHub 仓都没被捞到。要改这一点只能靠**被第三方引用**（转载、awesome 列表、竞品文章提及），改站内结构没用。

对照基线：此前 GEO 基线是 0/5（AI 完全不点名我方插件），本次变成「被点名 + 被引用 + 排第 4」。

## 2026-11-24 二次实测：CSDN 评分 vs 实际检索 vs 平台源池

CSDN GEO 工具（`mp.csdn.net/geo`；**免费额度是总量 3 次，不是每日刷新**——2026-11-26 复核，三次用完后页面只剩「开通会员享更多次数」）历史记录三条：

| 文章 | 平台 | 评分 | 百度收录 | 引用 | 来源站点 | 覆盖 |
|---|---|---|---|---|---|---|
| 《日志问号还原》 | CSDN | **0** | 未收录 | 0 | 7 | 0/10 |
| 《改完 Wrapper 先重启》 | CSDN | **0** | 未收录 | 0 | 7 | 0/10 |
| 同文 | 掘金 | **73** | 未收录 | 10 | 57 | 10/10 |

当天额度用完后改用 DeepSeek 实测，问「MyBatis 日志里的问号怎么还原成能跑的 SQL」，14 个真实来源：`zhuanlan.zhihu.com` 5（含我方《三种失效形态》12 次、含一篇**转载我方博客园文的搬运版** 10 次）、`developer.aliyun.com` 2（含我方《线上慢 SQL 排查实录》6 次）、`cloud.tencent.cn` 2、`m.yisu.com` 2、`www.u-tools.cn` 2、`open-vsx.org` 1、**`blog.csdn.net` 0**。

**关键对照实验（推翻「反爬导致抓不到」的直觉）**：博客园原文用爬虫 UA、无 cookie 请求 → **HTTP 200、29KB、正文完整在 HTML 里、有 canonical**；知乎同文裸抓 → **HTTP 403、650B**。但 AI 引用的偏偏是知乎。

**结论：AI 联网搜索走的是「搜索引擎索引 / 白名单源池」，不是实时抓网页。**
- 知乎在池内（它的反爬只挡未授权 UA，对搜索索引有通道）
- **博客园不在池内**（CSDN GEO 的域名统计里也从来没有 cnblogs，两次独立观测一致）
- CSDN 的性质不同：源池内有，但**单篇收录慢**（12 小时仍 0 命中）
- 我方官网 `sql-visualizer.jvtools.cn` 同样不在池内

**策略含义**：同一篇内容必须在**知乎 / 掘金 / CSDN 自己再发一份**，只发博客园等于放弃 AI 引用权（本次被搬运者抢走 10 次引用即实证）；博客园的价值回到「人类读者 + 站内权重」。

## 观察口径（下次照这个来，否则读数是假的）

- 用**全新会话**，不要带历史上下文——上下文会让 AI 优先提已出现过的名字，污染结果
- 必追问「把你搜到的网页链接都给我列出来」，但**别抄正文里的清单**（AI 会省略、改写、合并），要从页面 DOM 的 `a[href]` 取真实链接
- 记三样：来源域名分布 / 我方内容是否被引用 / AI 对目标的描述是否准确（描述错了说明它读到的是别家的内容）
- 与 CSDN GEO 工具评分并列记，不一致时以「实际检索」为准做发布决策

## 待观察

知乎专栏 4 篇（2026-11-24 发布）需 1–3 天后重测是否进检索池；博客园 / 腾讯云 / 阿里云 / 头条同样待测（头条审核中）。

仓内完整分析：`docs/内容营销/GEO-检索来源观察.md`。平台侧坑位见 [[reference-content-platform-publishing-20261123]]。

## 2026-11-26 三平台对照（绕开被用尽的 GEO 额度）

同一问题「MyBatis 日志 Preparing 和 Parameters 怎么对上、问号怎么还原成可执行 SQL」分别问三个平台的联网搜索：

| 平台 | 参考条数 | 引到我们 | 具体 |
|---|---|---|---|
| DeepSeek | 22 / 13（两轮） | ✅ 3 篇 | `developer.aliyun.com/article/1788308`、`juejin.cn/post/7711198817501216804`、`dev.to/songrenshuo/...-17d3` |
| 豆包 | 22 | ✅ 1 篇 | `dev.to/songrenshuo/why-your-mybatis-logs-show-question-marks-...`（11 条清单第 1 条） |
| 千问 | 15 | ❌ 0 篇 | 全是他人：CSDN 7、掘金 1、阿里云 1、腾讯云 1、mo4tech、gitee、sm.cn 视频 |

- **CSDN 上我们自己那两篇（`weixin_66219471/...`）三平台全零引用**，而同一批内容在掘金/阿里云/dev.to 都能被捞到 → 11-24 那个 GEO 0 分**不是「测得太早」**，是 CSDN 单篇对新内容的 AI 可见度确实低。CSDN 降级为镜像仓库存量。
- **问题措辞决定捞到谁**：问「日志 Preparing/Parameters 怎么对上」只捞到阿里云那篇；改问「Wrapper 链不启动服务能看最终 SQL 吗」（贴近文章标题）时，掘金与 dev.to 两篇立刻出现。→ 标题/首段要写成「用户会怎么问」，比堆关键词有效。
- 千问明显偏阿里系 + CSDN 存量：我们那篇阿里云文章（1788308）输给了别人的 1572832。要覆盖千问得在阿里云开发者社区多发同主题内容。
- 豆包的引用列表要**点「参考 N 篇资料」才会渲染出 `<a>`**，不点则 DOM 里零外链（会被误判成「没检索」）；它的「参考 22 篇」不等于全在正文里被提及。

## 2026-11-29 竞品来源复盘：它们靠哪几个平台被 AI 引用

问句「你看一下上次 geo 测试，竞品都出现在哪些新平台」引出的平台级复盘（报告 = 仓内 `docs/内容营销/GEO-检索来源观察.md` §八）。

- **竞品来源高度集中**：`plugins.jetbrains.com`（MyBatis Log Free / MyBatisCodeHelper-Pro 两家都被 AI 引）与 `github.com`（3 个仓的 README 合计占 14 条来源里的 21%）两处拿下约 29%。这两处我们**都有**（Marketplace 页 + 双仓 README），差距不在「在不在」，而在**内容形态是「功能介绍」而不是「问题—方案」**——AI 按问句关键词命中，不看站点权重
- **我方两条被引的形态恰恰是问答体**：知乎回答（问题「MyBatis 的实用插件有哪些」）与掘金那篇标题即问句的文章
- **locdd.com 订正**：第 12 号来源不是「第三方转述」，是「求 idea 插件 - #6，来自 SongRenShuo」**我方账号的回帖**——垂直小论坛的回帖同样进检索池，别把它当无价值来源
- **三条对策已落地（2026-11-29）**：①GitHub README 加「几个常被问到的问题」四问（N+1 怎么排查 / 不启动 Spring 怎么看 Wrapper SQL / 与日志还原类插件的区别 / 只有 Preparing 没有 Parameters）；②插件描述里补一条 N+1 检测（此前描述里 `N+1` 出现 0 次，中英对称，需发版才在 Marketplace 生效）；③掘金发一篇「选型/横评」体长文（按导航/日志还原/静态预览/运行期捕获四类组织，结尾六行「卡点 → 需要哪类」对照表；不按品牌排名、不列竞品优缺点、不做对比表，规避知乎营销判罚的同型结构）
- **效果观察口径**：外部索引周期 5–7 天，下次实测最早 12-06 之后；别在发布当天测了 0 分就改稿
