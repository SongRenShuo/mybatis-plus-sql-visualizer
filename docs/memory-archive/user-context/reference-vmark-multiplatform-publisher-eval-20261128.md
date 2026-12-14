---
name: reference-vmark-multiplatform-publisher-eval-20261128
description: 开源项目 vmark（leileigwl/vmark）对发文推广的可用性评估结论（2026-11-28）——三条否决（12 天 4 star 单人日更 / README「macOS 全链路已验证」与工程文档「只在 Linux 无头 Chromium+Xvfb 验证、没有 macOS 与 Windows 真机验证」正面冲突 / 无 bin·CLI·MCP 纯 IPC GUI + AGPL-3.0 传染 Apache-2.0）与三处可只读借鉴（防盗链 Referer 规则表、掘金 imagex 直传的接口顺序、3:4 卡片切页）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

2026-11-28 用户拿来 `https://github.com/leileigwl/vmark` 问「对发文推广有没有帮助、能不能用上提效」。本地克隆 `F:\code\Java\Github\other\vmark`（HEAD `a88037f`）。此处只留可复用的判断。

**产物落点（2026-11-28 用户令调整过一次，别再照旧路径找）**：

- 报告**最终在私有仓 `sql-visualizer-internal-docs`** → `调研报告/20261128-2247-vmark多平台发布工具评估-调研报告.md`（提交 `d25c44d`，推送 `4236781..d25c44d`），本地工作副本＝`docs/内部/调研报告/`。原先写在公开仓 `docs/调研报告/` 下，按「含竞品负面评价内部资料」移入内部仓，公开仓**不留占位**。
- 提炼进公开仓的只有技术经验：`.agents/skills/content-publishing/SKILL.md` §2 的防盗链 Referer 规则表（8 条域名映射 + 兜底 `origin + /`），提交 `fe4f3c8`。**只落 Referer 表那一条**——掘金 imagex 与 3:4 卡片两条按兵未写进 skill（前者现有 recipe 仍跑通、写了会被误读成可直接替换；后者要单独立项）。

**定性**：方向对、实现有真东西，但太早。**只能读不能依赖**。

## 三条否决理由（下次再有人推荐类似工具，按这三条套）

1. **成熟度**。GitHub API 实测 star 4 / fork 1 / watch 0，2026-11-17 建仓，12 天从 v0.4 日更到 v0.7。测试与 CI 配置挺认真（9 条 workflow、67 个测试文件、L2 Playwright + L3 Electron smoke），但「作者自己写测试」≠「第三方敢把发布链路押上去」；发的是带产品名的推广文，一次失败就是账号事故。
2. **README 与工程文档正面冲突，取工程文档**。`README.md:97` 写「macOS 版编辑器与 10 平台草稿箱已全链路实测通过」，而 `docs/TODO.md:6` 与 `docs/session-handoff.md:7` 逐字重复「只在 Linux 无头 Chromium、node 测试和 Linux 真 Electron（Xvfb）里验证过，**没有在 macOS / Windows 真机验证**」。本机是 Windows，且 README 自己把 Windows 标「实验版本」，TODO 里还有 5 处「需 Windows 真机各按一次」未打勾。
3. **形态与许可证**。`apps/desktop/package.json` 无 `bin`，全仓无 `commander`/`yargs`/MCP，投递逻辑全在 Electron IPC handler 里——**没有任何非 GUI 入口**，接不进「执行命令→拿回 URL→回填」的链路。许可为 AGPL-3.0-only + 商业双授权，本仓是 Apache-2.0，拷任何一行（哪怕 102 行签名）都会传染整个分发物。

## 三处值得只读借鉴

| 借鉴点 | 落点 | 说明 |
|---|---|---|
| 防盗链 Referer 规则表 | `packages/image-pipeline/src/uploader.ts:19-28` | 8 条 图床域名→Referer 映射（qpic→mp.weixin、zhimg→zhihu、csdnimg→blog.csdn、byteimg/juejin→juejin 等）。正好把我方「CSDN 带 juejin Referer 返 403」这类散装经验表格化，见 [[reference-platform-image-hosting-and-publish-mechanics-20261127]] §一 |
| 掘金 imagex 真上传 | `packages/adapters/src/juejin.ts:116` + `imagexSign.ts`（102 行 AWS4） | 顺序：`gen_token?aid=2608&uuid=…&client=web` → `ApplyImageUpload`(AWS4 签名) → PUT → `CommitImageUpload` → `get_img_url?uri=…&img_type=private`。常量 `aid=2608`、`ServiceId=73owjymdk6`。是 skill §3.3 那套「拦截式 fileChooser + 剪贴板兜底」的**已验证存在的退路**，但现有 recipe 已跑通，替换收益小于回归风险 |
| 3:4 卡片切页 | `packages/core/src/socialCard*`（约 2.3k 行） | 长文自动切页成 1242×1656、24 套主题、两段式「先量真实渲染高度再分页」。`packages/core` 全目录零 `electron` import（可 Node 直用），但出图在 `apps/desktop/src/main/socialCardRasterizer.ts` 硬依赖离屏 `BrowserWindow` + `capturePage` |

## 两个附带事实

- **我方 `content-publishing` skill 完全没有小红书/抖音**：平台清单只有知乎/掘金/CSDN + 博客园/腾讯云/阿里云复用。这是真空白，但要做得走 Edge CDP 截图（现成设施），而非引入 Electron——最优路径与 vmark 不重合。要做就单独立项，别跟 vmark 绑。
- **`packages/adapters` 不是纯 Node 库**：虽不 import electron，但依赖 `credentials: 'include'` 走 Electron session 分区 cookie，纯 Node 里该字段不生效（推断，未做实验证伪）。
