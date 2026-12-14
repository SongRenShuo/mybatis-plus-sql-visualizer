---
name: reference-marketplace-screenshots-and-media
description: JetBrains Marketplace 插件截图（Media）的取证、白边诊断与换图作业法——原图取 `files/<pluginId>/screenshot_<uuid>`（1280×920 真动图），`preview_<uuid>` 只是 417×300 单帧缩略图；旧 10 张四周有 7px 浅灰边框（IDE 窗口圆角外背景，RGB 218–225，在深色页上发白），用户口径是**不要裁旧图、直接换文档站新图**；2026-11-24 已换成 19 张零边距图并验收（尺寸/帧数/体积序列逐一对齐、边距全 L0R0T0B0）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

插件管理页（`plugins.jetbrains.com/plugin/<id>/edit`）里每个截图项是 `.screenshotItem--gn8mAF4`，innerText 里带 `screenshot_<uuid>`。以作者身份登录时访问 `plugin/<id>` 会被重定向到 `/edit`。

## 取图与判读

- 原图：`https://plugins.jetbrains.com/files/<pluginId>/screenshot_<uuid>`（本次 1280×920、48–234 帧、189KB–2MB）
- 缩略图：`.../preview_<uuid>`（417×300，GIF 但**只有 1 帧**）
- **只下 preview 会误判成静态图**；判「动图还在不在」必须取 screenshot_

## 白边（本次换图的起因）

旧 10 张沿中线扫描：左右下各 7px、上 1px 是浅色（RGB 218–225），即 IDE 窗口圆角外的背景残留。在深色 Marketplace 页上看起来是一圈白边。纯白像素条是 0，所以用「是否全白」判不出来，得按亮度阈值（>150）沿中线扫。

**用户明确纠正过处置方向**：「不是让你截掉 而是直接从文档站找新图」——这类「旧图有瑕疵」的场景优先换源，而不是裁图重传。文档站 `demo/` 下的图本身就是零边距的。

## 本次落地（2026-11-24）

- 从 `sql-visualizer.jvtools.cn/demo/` 取 19 张（README 里引用全量：wrapper-preview / sql-log / sql-history / sql-log-jump-source / sql-to-java / crud-sql / xml-preview / annotation-preview / ib1_ibatis_preview / ib2_ibatis_nav / ib3_runtime_fill / jpa-preview / mcp-agent / code-completion / batch-operation / execute-sql / explain-plan / join-diagram / enhanced-capture）
- 按「前 5 张核心卖点 → 功能覆盖 → 补充演示」排序，命名 `01-…gif` … `19-…gif`，放入单独目录交用户逐个上传
- 上传包与备份都在 `.local/`（`marketplace-upload/`、`mp-current/orig-01~10.gif`），清单落 `docs/内容营销/插件市场截图清单.md`

## 验收法（用户上传后）

拉回 19 张 `screenshot_<uuid>`，比对**尺寸 / 帧数 / 体积三元组序列**与上传包是否一一对应——Marketplace 不改内容只换 uuid，这组读数能同时证明「换新了」和「顺序没错」。再扫边距确认 `L0 R0 T0 B0`（个别 T1 是内容本身深色像素，不是边框）。

插件页可能有 CDN 缓存，用户看不到变化先让他硬刷新（Ctrl+Shift+R）。