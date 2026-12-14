---
name: reference-social-matrix-links-page
description: 文档站 /links 账号矩阵页（2026-11-24 实施）的设计取舍、品牌色实测值与图标来源——13 个入口必须分组+文字标签（头部产品只放 3–5 个、无先例），排除 IconCloud/marquee；51CTO 品牌色是 #E31136 红（站点 UI 蓝是主题色）、博客园 #2E7ACC 蓝不是绿；GitHub/dev.to/JetBrains 三个纯黑在深色主题下会消失故图标默认 currentColor、品牌色只用于 hover；51CTO 与腾讯云的 favicon 裸 curl 被反爬（986B 混淆 JS），须带浏览器 UA + Accept: image/*；光标光晕必须 position:fixed + 视口坐标 + 大半径（620×68% 只有 422px 可见）才不被容器截断；卡片「不丝滑」的三处硬伤＝radial-gradient 不参与 transition（须挪 ::before 只过渡 opacity）、box-shadow none→两层会突变（须透明占位）、回弹曲线会「跳」
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

把 13 个内容/代码平台入口做成独立页 `/links`（用户 2026-11-24 定案：独立页面、要炫酷），不改 about 页内区块。代码在 `mybatis-plus-sql-visualizer-docs-dev`（dev 分支）：

- `links/index.md` + `en/links/index.md`（`layout: page` + `sidebar: false`，用 `<script setup>` 从 `@theme/components/links/SocialMatrix.vue` 导入）
- `.vitepress/theme/data/social-links.ts`（13 条数据，9 条带 SVG paths、4 条带 `iconSrc`）
- `public/icons/social/` 4 个 PNG
- about 页中英各一个 CTA 卡片指过来；顺带修了 Marketplace 旧 slug（`33633-sql-visualizer` → `33633-mybatis-sql-visualizer`）

## 调研结论（决定了形态，别再从头试）

头部产品 footer 普遍只放 **3–5 个**入口，且多为**纯文字链接**（Vercel 5 条、Supabase 4 个 22×22 图标 + sr-only 标签、Resend 5 个彩色 32×32）。**13 个没有先例，只能自建**，而数量到这个级数**必须分组 + 带文字标签**——51CTO / 博客园 / 腾讯云这类中文平台纯图标认不出来。

排除的形态及原因：

| 方案 | 排除原因 |
|---|---|
| VitePress 原生 `socialLinks` | 源码固定 36px 命中区 + 20px 图标、无文字标签，13 个横排溢出 |
| IconCloud（canvas 3D 球） | 球体背面图标反向、不可扫读；还需为 Vue 重写拖拽/旋转 |
| logo marquee 滚动带 | 一次只露 4–5 个，要等它转过来；链接位置不可预期 |
| `backdrop-filter` + 持续动画 | 拖 TBT，且无法暂停（违反 WCAG 2.2.2） |

选定：**三组卡片网格**（技术社区 8 / 内容平台 2 / 代码与分发 3），固定 4 列（≤900 三列、≤620 两列），单色图标 + 平台名，hover 时图标转品牌色并上浮。

## 品牌色（实测，其中两条反直觉）

| 平台 | 色值 | 备注 |
|---|---|---|
| 知乎 | `#0084FF` | |
| 掘金 | `#007FFF` | |
| CSDN | `#FC5531` | |
| dev.to | `#0A0A0A` | 纯黑 |
| 51CTO | **`#E31136`** | ⚠️ 站点 UI 上的蓝 `#3E71F6` 是**主题色不是品牌色**，品牌色取 favicon 实测红 |
| 博客园 | **`#2E7ACC`** | ⚠️ **不是绿色**，官方 logo 是蓝色 |
| 腾讯云 | `#006EFF` | favicon 向 `#00A3FF` 渐变 |
| 阿里云 | `#FF6A00` | |
| 今日头条 | `#FF373C` | |
| 小红书 | `#FF2442` | |
| GitHub | `#181717` | 纯黑 |
| Gitee | `#C71D23` | |
| JetBrains | `#000000` | 纯黑 |

**硬约束**：GitHub / dev.to / JetBrains 三个纯黑在深色主题下会消失 → 图标**默认走 `currentColor`**，品牌色只在 hover 时出现（`fill: var(--brand)`）。

## 图标来源

simple-icons（`https://cdn.simpleicons.org/<slug>`，全部是 `viewBox="0 0 24 24"`）覆盖 9 个：`zhihu` `juejin` `csdn` `devdotto` `alibabacloud` `xiaohongshu` `github` `gitee` `jetbrains`。**缺 4 个**：`51cto` / `cnblogs` / `tencentcloud` / `toutiao`（试过 `tencent` `qcloud` `bytedance` 等变体）。

- 今日头条 → `icon-park/jinritoutiao`（`viewBox="0 0 48 48"`，注意 viewBox 不同）
- 其余 3 个 + 小红书 → 官方 favicon 彩色位图

**取官方 favicon 的坑**：

- **51CTO 与腾讯云裸 `curl` 会被反爬**：返回 **986B 的混淆 JS**（不是图片）。**必须带浏览器 UA + `Accept: image/*`** 才拿得到真图——本次这样才拿到 51CTO PNG 48×48、腾讯云 ICO 32×32
- 各家 `apple-touch-icon.png` 全是 ~986B 的 404 页面，不是图标
- 第三方服务 `favicon.im` / `api.faviconkit.com` 返回**灰底「f」占位 SVG**（257B），不可用
- 博客园官网有 `images/logo.svg`，但是 **150×55 横向含文字**的完整 logo，塞不进方形图标位 → 改取 favicon（蓝色圆环，图形版清晰）
- 小红书 favicon 与 simple-icons 版本**都是文字型 logo**（红底「小红书」三字），22px 下偏糊；暂时用官方位图，若观感不够可换纯图形印章

## 光标光晕（aura）：必须 fixed + 视口坐标 + 够大的半径

用户 2026-11-24 两次报「鼠标放上去的背景效果被这个 890×640 的格子拦住」。三层原因叠在一起：

1. `.sm__aura` 原本是 `position: absolute; inset: 0`——尺寸严格等于容器，光晕**画到容器边缘就没了**，不是被 `overflow` 裁，是元素本身就那么大。→ 改 `position: fixed; inset: 0`（实测铺满 1912×914）
2. 坐标要跟着换：`onMove` 里从 `e.clientX - rect.left` 改成 **`e.clientX`**（视口坐标），否则 fixed 层里的光会偏到容器左上角
3. **半径不够也等于没效果**：`radial-gradient(620px …, transparent 68%)` 实际可见半径只有 **422px**（620×0.68），容器外 560px 处早已全透明。改 `1000px` + `transparent 78%`（可见 780px）后容器外 100px 处色差才从 0 变 10

配套：内容层（`.sm__head` / `.sm__group`）加 `position: relative; z-index: 1` 压在光晕之上；光晕 `pointer-events: none` 不拦点击。加 fixed 前先查祖先有没有 `transform` / `filter` / `will-change` / `contain`（有则 fixed 会退化成相对该祖先定位）——本次查过全无。

已知边界：**页脚区域永远看不到光晕**，`VPFooter` 自带背景色盖在上面，属正常。

## 卡片 hover 过渡：三处必须改对才「丝滑」

用户口径「不够丝滑」的真实原因不是时长，是三处硬伤：

1. **`background-image` 里的 `radial-gradient` 完全不能参与 transition** → 那层品牌色顶光是 hover 瞬间「啪」一下画上去的，只有 `transform`/`border-color` 在动，看起来一半在滑一半在跳。修法：渐变挪到 `::before` 独立层，只过渡 `opacity`（`0 → 1`）
2. **`box-shadow` 从 `none` 过渡到「两层阴影」会突变**（层数不匹配无法插值）。修法：默认态就写两层全透明的占位 `0 8px 22px -12px transparent, 0 0 0 1px transparent`
3. **回弹曲线是「跳」不是「滑」**：`cubic-bezier(0.34, 1.56, 0.64, 1)` 的 1.56 让图标先放大过头再弹回，换成无过冲的 `cubic-bezier(0.22, 1, 0.36, 1)`；缩放 `1.1 → 1.08`；时值统一 0.34s

发光浓度（红色平台尤其重要）：品牌色直接混 45%（边框）/ 55%（外阴影）在头条 `#FF373C`、51CTO `#E31136` 上刺眼。**降到 26% / 30%**，顶光 `15% → 8%`、内描边 `14% → 7%`，观感从「发光体」变成「衬色」。再淡可回 32–35%/38%，这是折中点。

## 待办 / 可继续的方向

- 主导航还没加 `/links` 入口（目前只有 about 页卡片）
- 静止态只有入场动画（曾有的顶部呼吸光斑因合成层伪影被移除，见 [[pitfall-vitepress-css-change-verification-traps]]）
- 若要更强的「炫酷」：分组标题流光、卡片 hover 渐变描边、背景换纯 `radial-gradient`（**不带 `filter`**，才不会有边界伪影）——每项都要单独评估 TBT

提交链（`docs-dev` dev 分支）：`9b8ff2f` 首版 → `96889a8` 去光斑 + hover 强化 → `a319468` 光晕改 fixed → `42f901b` 过渡丝滑化 + 发光降饱和。计划档在插件仓 `docs/开发计划/20261124-1440-T-AboutSocialMatrix-文档站关于页账号矩阵-开发计划.md`（§五 已含调研结论与伪影踩坑）。插件仓另有 `3d8144cf2`（插件市场截图清单）、`9c18da11e`（计划补调研结论）。