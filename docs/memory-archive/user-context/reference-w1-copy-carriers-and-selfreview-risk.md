---
name: reference-w1-copy-carriers-and-selfreview-risk
description: W1 五件文案各自落到用户眼前的位置（哪件已上线、哪件没有载体），以及「作者在 Marketplace Reviews
  区发首评引导帖」的 self-review 合规风险
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

W1（`docs/内容营销/W1三件文案与Marketplace首屏稿-20261106-A03A04.md`）五部分的落地载体与用户可见面，2026-11-23 核对。用户问「做了的话用户会在哪看到」，答案按件分化：

- **五、Marketplace 首屏钩子稿（A-04）** → `plugin.xml` 描述区 → 用户看到的位置＝**Marketplace 插件页顶部首段 + 搜索结果卡片前 40 字符**。已上线：D246 首行 `MyBatis SQL preview with real parameters.` 占的就是这一格（比 A-04 的钩子句更关键词化）。
- **二、评分引导话术（≤60 字）** → 原计划挂 NEW-19「版本亮点」通知尾部 → 用户看到＝**升级插件后 IDE 右上角气泡通知的尾部一行**。**当前没有载体**：`VersionHighlights.kt` / `VersionHighlightsActivity.kt`（`51e4d52c7` feat(update): NEW-19）只在 **dev 分支**，master 没有 → 文案做了也发不出去。两条路：等 D220 合流后在版本条目尾部一行登记，或另建 master 侧载体（多一套代码，须用户权衡）。
- **一、首评引导帖（双语）** → **用户 2026-11-23 定案：Marketplace 不发（认同 self-review 风险），只发 Gitee + GitHub，帖内必须放插件市场评分直链。** 已执行：**GitHub 侧已发**——Discussion #5（General 分类，`https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/discussions/5`，双语，开头「批评比表扬有用」，含 `33633-mybatis-sql-visualizer/reviews` 直链，并互链 Gitee 同款位置）；**Gitee 侧已发**——用户改用页面方式后，主控在自动化 Edge 里填表提交成功：`https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/issues/IKXDRH`（**issue 号是 `IKXDRH` 这类非纯数字串**；标题「用了这段时间，想听你说说真实的体验」，中文正文，含同一评分直链并互链 GitHub #5）。**API 建 issue 的两条死路都被页面填表绕过**：token 只有 projects scope → `project or enterprise`；浏览器会话过期 → 跳 /login（详见 [[reference-gitee-token-scope-and-issue-creation]]）。记录＝`docs/内容营销/20261123-首评引导帖-发布记录.md`（双平台完成版 `abec81d3e`）。注意：本帖只做**引导**，本身不产生 rating。
- **三、内测邀请清单** → **用户 2026-11-23 明确 pass，不推进**。原口径留档：定向邀请，Gitee「抢先体验」发行页 + `update.json` 内测源 + 直接发给曾报障/信创栈/agent 用户。
- **（另）README 评分入口** → README 第 9-10 行双语 → **GitHub/Gitee 仓库首页顶部链接行下方**。已上线（`bef76eac9`）。

要点：四类触点的受众阶段完全不同——首屏＝还没装的人、版本话术＝已装且刚升级的人、首评帖＝已装且活跃的人、内测邀请＝特定人群；不能把同一份文案当成能覆盖所有面。

相关：[[project-discoverability-d244-250-20261121]]（D247 评分资产在册项）、[[project-w1-n24-zero-review-campaign]]（W1/N-24 的「写」与「发」两半）。
