---
name: reference-zhihu-question-discovery-and-selection
description: 从某个知乎用户的关注列表里批量找「可答且对口」问题的取数入口与筛选口径（2026-11-26 实测）——动态 tab 只渲染 3
  条、/questions 与 /answers 空壳，只有 /following/questions 一次出全量 20 条且每条带「N 个回答 · N
  个关注」热度；单题采数用 `.local/cdp/qstats.js` 按行切分（**别用正则，零宽字符会让「37 个回答」读成「3
  答」**）；**高浏览 ≠ 低竞争**，热度必须实测且要连回答数与高赞形态一起看
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

拿到一个「和插件用户重合度高」的知乎账号后，怎么从中批量捞可回答的选题。

## 三个入口的实测差异（2026-11-26，账号 dong-ge-15-66-56）

| 入口 | 结果 |
|---|---|
| `/people/<token>`（动态 tab） | 只渲染 3 条，滚 4 次不增；且这 3 条里两条是已答过的 |
| `/people/<token>/questions`（他的提问） | `bodyLen=77`，列表完全不渲染 |
| `/people/<token>/answers`（他的回答） | `bodyLen=536`，只有侧栏统计（回答 13 / 提问 6 / 想法 24），列表同样空 |
| **`/people/<token>/following/questions`** | ✅ 一次渲染 20 条，每条带「N 个回答 · N 个关注」 |

前三个都栽在 SPA 懒加载（等 9 秒 + 滚动也不出），别在这几页找候选。**只有 `/following/questions` 是可靠入口**。

## 取数与热度对齐

- 标题与链接：`a[href*="/question/"]` 取 `innerText` + `href`，按 href 去重（同一题会因「问题卡片 + 回答卡片」出现两次）
- 热度：同一页 `document.body.innerText` 里按「标题 | 日期 | N 个回答 N 个关注」顺序排列，与 `<a>` 列表天然对齐，一次 evaluate 就能同时拿到标题和热度，不需要额外请求
- 实测可读到的热度样例：`如何评价MyBatis-Plus` 149 回答 / 406 关注、`Spring data JPA 和 mybatis 谁更流行` 130 / 472、`ORM是否必要` 86 / 629、`MyBatis-MP 链式API…` 0 回答 / 1 关注

## 筛选口径（2026-11-26 给用户出候选时用的）

1. **先剔除已答过的**（同一账号重复答题没意义，本次剔掉 Hibernate vs MyBatis、mp/flex/mp 三选一）
2. 热度线：`≥400 关注` 算热题，`<10 关注` 基本是僵尸题
3. 贴近度看「能否自然引出 SQL 可见性」——ORM 选型 / 框架评价类最好切（我们能同时讲 MP、MPJ、JPA/Hibernate、iBatis 两边）
4. **冷但独占的题要单独标注代价**：`0 回答 / 1 关注` 的题最对口，但发上去等于写给自己看

给用户的呈现格式：`# / 问题 / 热度 / 贴近度 / 切入角度` 五列表 + 推荐哪几号 + 理由。与 [[feedback-pick-candidates-before-drafting]] 配套。

## 2026-11-26 追加：单题取数用 `qstats.js`，别用正则

工具：`.local/cdp/qstats.js`，`node .local/cdp/qstats.js <questionId> [更多id...]`，输出 `followers / views / answers / items / hasEditor`。

**踩过的坑**：`document.body.innerText` 里混了零宽字符（`\u200b` 等），`/被浏览\s*([\d,]+)/` 和 `/([\d,]+)\s*个回答/` 在这条链路上**直接返回 null 或错位**——我把 `53706909` 的「**37 个回答**」读成了「3 答」，据此判定「低竞争」，选完题才发现是 37 个回答的高竞争老题。

正确取法：`innerText.split('\n')` → 找 `'关注者'` 这个**整行**、取下一行；回答数取 `lines.find(s => s.endsWith('个回答'))`。别解析 DOM 类名（知乎改版频繁）。

## 2026-11-26 追加：高浏览 ≠ 低竞争，热度必须实测

原选题池按「列表页快照」排序，把两条 xbatis 独占题标成「高优先级（独占价值最高）」，实测浏览量分别是 **3** 和 **375**——独占是真的、没人看也是真的。全池真正最高的是 `spring-data-jpa 和 mybatis 整合`：**182 关注 / 282,815 浏览**，是第二名的 28 倍。

但它**不是低竞争**：37 个回答，高赞全是 2017-2019 的选型争论（QueryDSL 补 JPA / freemarker 补动态 SQL /「mybatis 没必要存在」）。这种题要答就得找现有回答都没写的角度——本次切的是「两者并存之后的运维成本」（一级缓存互不可见 / flush 时机不一致 / 排查路径分裂）。

两条通用结论：①**优先老问题**，知乎流量几乎全来自搜索与站内推荐，新题的「无竞争」是假优势；②**高浏览必须配「回答数 + 高赞内容形态」一起看**，单看浏览会误判成蓝海。

相关：[[reference-ai-retrieval-sources-20261124]]（发完之后怎么验有没有被 AI 引用）、[[feedback-no-forced-topical-fit]]（相邻≠对口时直接放弃）、[[reference-zhihu-article-and-toutiao-editor-20261124]]（发布侧的全部自动化坑）。