---
name: project-competitive-r45-chp-threat-shift-20261126
description: 第四十五轮竞品对比（20261126）——威胁从 zMyBatis 换成 CHP；三处历史误判纠正（D222
  已销账、meanRating 是站点常量、32766 降级）；新占 D258~D261/V248
metadata:
  node_type: memory
  type: project
  originSessionId: sess_171302e9-7023-414f-bb53-9effa4c54147
---

2026-11-26 第四十五轮竞品对比结论（报告 `docs/调研报告/20261126-1730-竞品横向对比与功能建议-第四十五轮调研报告.md` + 计划 `docs/开发计划/20261126-1730-竞品对比第四十五轮落地-开发计划.md`，提交 `8aa496076`）。窗口 6.65 天（r43 基线 `cd1b94562` → `7ee635a60`，324 笔，10 个发行 tag）。

## 威胁换人

- **zMyBatis 降级**：窗口 7 笔提交中 3 笔产品码全是删码（`#558` +215/−1968）；零外部用户 issue（30 条 issue/PR 作者只有本人+dependabot）；新闸门 **#561「release(v1.0.0) human smoke」** 写死 tag/Release/Marketplace/signing 四项 NOT CREATED、H01~H03 全 PENDING、「Human smoke is the only current release-readiness blocker」；Marketplace 30447 冻结 238 天。V242 扳机②③虽已翻（#552 merged / #551 #512 closed），物质基础薄弱 → **D240 降为观察在册**。
- **CHP 成为头号对象**：9837 发 3.7.1（11-24）、14522 发 3.7.0（11-23），是本窗唯一有产品动作的竞品。3.7.0 带 `findById.sql`+Tab 生成、**Mapper XML 格式化重做**、OGNL 链式方法补全、参数类型补全；叠 3.6.8 Java Agent + 3.6.9 AI Skill 生成 + **MCP 12 工具**（`run_mybatis_sql` 有 `dryRun` 事务回滚 + `ifTests` 分支覆盖 + 覆盖度契约 `checksExecuted/checksSkipped`）。

## 三处历史误判纠正（重要，勿再复述旧结论）

1. **D222 `${}` 风险标记「未动」是误读**——独立工作台整体内嵌 `SqlPreviewPanel`，横幅与执行闸门随之整体继承（`SqlStandalonePreviewPanel.kt:43/:49/:102/:550`、`SqlPreviewPanelResultView.kt:937-945`）；裸 SQL 残余已由 D252/D257 补上。**已销账**。
2. **`meanRating=4.06327` / `meanVotes=2` 是站点全局常量**（33633/32766/15075 三个异构插件逐字相同），r44「评价资产首次破零」作废；我方 `votes:{}` **仍是零票**，`searchPlugins` 列表端对零票插件不返 `rating` 键。
3. **32766 从「贴身威胁」降为「休眠参照」**——缺口从落后 33 **反转为领先 162**（1,351 vs 1,189），6.65 天仅 +6，源仓 `kmingyan/mybatis-sql-analyzer` 6 条提交全在 2026-07、停更 4.5 个月。

> **2026-11-28（r47）再作废一条**：本文 §「可见度成功但转化未成功」里「社区已自发转述我方定位」的判断是**误记**——locdd 100094 第 6 楼作者是 SongRenShuo 本人自荐，非第三方。另 §「EXPLAIN 窗口」里「DBX 冻 48 天 = 整条链冻结」需精确化为「冻的是呈现层，采集层仍在长」；「实验开关转正」措辞失真（2026-11-11 已转正、维持默认关）。详见 [[project-competitive-r47-20261128]]。

## 可见度成功但转化未成功

改名收益落地：`mybatis sql` 117→**13**、`mybatis` 205→39、`goldendb` 首次命中 3/3、`sql preview` 26→20。但**日增 30.2 与 r43 的 29/天持平**——可见度没转化成下载，断点在搜索卡片**零评分**（CHP 4.96 / JPA Buddy 4.94 / MyBatisX 4.73 都带星级；SQLite Lens 仅 2 票即有星级）。

## EXPLAIN 窗口

DBX 窗口 217 笔推送、v0.6.72→v0.6.75 四正式版，但 `components/explain` 与 `agent_explain.rs` 路径最后提交停在 **`f62f75d585`（2026-10-09，48 天）**，EXPLAIN 停摆第 26~27 窗；32766 停更 4.5 个月；pg-explain 2 年未更新仍有 23,697 下载 4.60 分。**供给侧全行业冻结而我方弹药齐备 → D260 直接做「结构化渲染从实验开关转正」**，不等 D223 裁决。

## 本册新占

D258（CHP 三件低成本吸收：覆盖度契约 / ifTests / AI Skill 生成，全 S 级；**不含 dryRun**——`docs/mcp/MCP-Tools-Agent-Guide.md:18` 已成文承诺「没有任何工具会执行你给的 SQL 或改动项目文件」，改契约须用户拍板）、D259（Mapper XML 格式化，硬条件＝格式化前后渲染 SQL 逐字一致）、D260（EXPLAIN 转正）、D261（评分从零到一）/ **V248**。下一全新 D262/V249/O-166。

红线口径修正：`plugin.xml` 实测 `localInspection`=0 但 `externalAnnotator`=2——「不做校验器形态」的真实含义只覆盖**全项目扫描式 inspection**，面板侧外注已开，未来复议红线须按此口径。

相关：[[project-pending-plans]] ｜ [[reference-mybatis-nav-peer-plugins-matrix-20261125]] ｜ [[project-discoverability-d244-250-20261121]]
