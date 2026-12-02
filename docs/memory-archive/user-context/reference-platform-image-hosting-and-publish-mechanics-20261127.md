---
name: reference-platform-image-hosting-and-publish-mechanics-20261127
description: 三平台（知乎/掘金/CSDN）图文发布的图床与机动作实测（2026-11-27，2026-11-28 补）——Gitee raw 是唯一图床通路；转存差异＝CSDN/知乎自动转存、掘金不转存；掘金图片优先「fileChooser 拦截式上传」（真实点击+backendNodeId 喂文件），剪贴板粘贴是兜底；知乎发布按钮即点即发（四项设置必须先配）、声明下拉真身是 button[role=combobox] 且选项 3.5s 才渲染；掘金发布面板 input 已无 placeholder 改坐标定位、已发布文章编辑入口 CDP 全断（摘要 100 字硬截只能人工修）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

2026-11-27 把一篇 2100 字 / 5 图稿子发到知乎专栏、掘金、CSDN 时，图片链路与各编辑器机动作的实测结论。正文注入法见 [[reference-zhihu-article-and-toutiao-editor-20261124]] 与 [[reference-content-platform-publishing-20261123]]，本文只补这两份没覆盖的。

## 一、图片公网化：只有 Gitee raw 可用

本地图必须先有公网 URL，平台才会去抓。三条候选实测：

| 方案 | 结果 |
|---|---|
| jsDelivr `cdn.jsdelivr.net/gh/<user>/<repo>@master/<path>` | **不可用**。本仓超限，返回 403 + `Package size exceeded the configured limit of 50 MB`。目录里**早前被缓存过的 URL 仍是 200**，会造成「有的能取有的不能」的假象，别据此判断可用 |
| Gitee raw `gitee.com/<owner>/<repo>/raw/master/<path>` | **可用**。中文路径**必须 URL 编码**（未编码返回 400）；owner 大小写不敏感（`SongRenShuo` 与全小写都 200）。国内平台抓取最快 |
| raw.githubusercontent.com | 单个 200，但国内平台服务端抓取不稳，不推荐 |

**别的平台的图床不能借用**：CSDN 的 `i-blog.csdnimg.cn` **有防盗链**——无 Referer 200、带 `Referer: https://juejin.cn/` 直接 403。

## 二、平台是否自动转存（决定要不要人工补一轮）

| 平台 | 喂法 | 结果 |
|---|---|---|
| CSDN | 把 `![](gitee…)` 灌进 CKEditor | **自动抓取并转存**到 `i-blog.csdnimg.cn/img_convert/<hash>.png`，正文 src 直接变成新地址 |
| 知乎 | 导入 md 时带外链 | **自动抓取并转存**到 `pic-private.zhihu.com/v2-…` |
| 掘金 | 同上 | **不转存**，markdown 里保留原外链 |

## 三、掘金：图片只能靠「剪贴板粘贴」上传

想把掘金那 5 张图转存到它自己的 CDN，前三条路全死，最后一个土办法成功：

| 路径 | 结果 |
|---|---|
| 工具栏图片按钮（x≈246, y≈80） | 点不开。`Page.setInterceptFileChooserDialog` 收不到 `fileChooserOpened`；且**点击会阻塞渲染线程**（`Input.dispatchMouseEvent` 超时），必须「发了不管 + 轮询事件」 |
| 页面上两个 `input[type=file]` | 设文件后无任何请求、无插入 |
| `Set-Clipboard -Path <图片>` + 光标落正文末 + CDP Ctrl+V | **成功**：掘金上传并插入 `![name](https://p0-xtjj-private.juejin.cn/…awebp?policy=…&x-orig-sign=…)` |

转存的操作序列：每张图「设剪贴板 → 光标到文末 → Ctrl+V → 等新的 `p\d-xtjj` URL 出现 → 记下 → `setValue(base)` 还原正文」，循环 5 次（**别在正文里留副本**，重复图会污染「新 URL 出现」的判据），最后按原顺序把旧 gitee URL 一一替换，点「更新 → 确定并更新」。

线上渲染出来是 `p3-xtjj-sign.byteimg.com`（带签名，掘金正常形态）。**更新后立刻查公开页会看到旧图**——页面缓存，加 `?t=<timestamp>` 破除才看到新地址。

掘金其余机动作：正文 `document.querySelector('.CodeMirror').CodeMirror.setValue(md)`；标签是 `byte-select` 组件，`input[type=text]` 选不中，要**确认 `document.activeElement` 落在 `.byte-select__input`** 再输入 `MyBatis`、再点 `.byte-select__dropdown` 里的同名选项（焦点没落对时 Ctrl+A 会把 CodeMirror 全文选中）；封面 `input.file-input`；提交按钮要用**可见实例**（模板按钮 rect 恒 0）；发布与更新成功都跳 `/published`。

## 四、CSDN：CKEditor + 受控标签

- 正文在 iframe 里（`.cke_wysiwyg_frame`），最稳的是 `CKEDITOR.instances.editor.setData(html)`——md 要先转 HTML（h2/h3、table、pre>code、img 各按语义标签）。查询正文元素必须进 iframe 的 `contentDocument`，在顶层 `document` 里查 `img` 恒为 0。
- 标题 `#txtTitle`、摘要 `#txtSammary`：原生 setter + 派发 `input`/`change`。
- **标签是受控组件，只能真实鼠标点**：入口「添加文章标签」在视口外（本次 y≈5683），必须 `scrollIntoView` 后重取 rect 再 `Input.dispatchMouseEvent`；点开后 `input[placeholder*="Enter键入可添加自定义标签"]` 才有尺寸（514×36）。JS 合成 `KeyboardEvent('keydown',{key:'Enter'})` 加了等于没加，`Input.insertText` + CDP Enter 才提交。**字段是否满足看表单项的 class 是否含 `is-success`**，比读 chip 文本可靠。
- CSDN 会按正文自动推荐并预选 4 个标签（sql / 数据库 / Java / MyBatis 之类），补自定义标签常被上限挡住，先看已有再决定要不要加。
- 发布成功跳 `/mp_blog/creation/success/<id>`；**发布成功页那句「正在审核中」不等于未公开**，实测当时已可访问（用户口径：CSDN 的是公开不是审核中）。

## 五、判成功的读数（别用页内文案猜）

| 平台 | 成功信号 |
|---|---|
| CSDN | 跳 `/mp_blog/creation/success/<id>` + 博客列表出现新标题 |
| 掘金 | 跳 `/published` + 「《标题》 发布成功」 |
| 知乎 | 按钮变「发布中…」→ 约 30s 后创作中心出现「发布于刚刚 N 阅读」；**公开页要带 `?t=` 才不读到缓存** |

各平台「列表/公开页」都可能滞后或缓存，判定一律看跳转后的一次回读，不要看编辑页自身的状态文案。

## 六、2026-11-28 补测（N+1 批次三连发，多条推翻/升级上文）

**掘金：封面/图片上传的正路升级为「fileChooser 拦截式」**（§三的剪贴板粘贴降级为兜底）：
1. `Page.setInterceptFileChooserDialog({enabled:true})`；
2. **真实鼠标点击**「上传封面」框（`Input.dispatchMouseEvent` 三连）；
3. 轮询 `Page.fileChooserOpened` 事件（lib.js 收在 `cdp.evs` 数组，~1.2s 一档最多 8 档），拿 `backendNodeId`；
4. `DOM.setFileInputFiles({files, backendNodeId})` 直接喂 → 上传立即触发；
5. `setInterceptFileChooserDialog({enabled:false})` 收尾。
**直接对 `input.file-input` 喂 `DOM.setFileInputFiles` 不生效**（value 改了 uploader 不触发，表现为「封面还是上传框」）。正文插图先试同一招；工具栏图片按钮直接点仍会阻塞渲染线程，别碰。

**掘金发布面板（2026-11-28 版）**：所有 input **已无 placeholder**（「请搜索添加标签」类提示词全没了），按 placeholder 定位全落空——改按 y 坐标：标签 y≈271 / 收录专栏 y≈530 / 创作话题 y≈594 / 摘要 textarea y≈657（面板因封面图重排后会漂移，每次现取）。正文区选择器改用 `.markdown-body`（`.article-content` 已失效）。

**知乎：发布顺序红线（最高优先级）**——编辑器页「发布」按钮**即点即发**：导入 md 后直接点发布，文章以默认设置上线（无声明/无话题/无封面/不进专栏），补救可行但多花一倍交互（声明与话题在编辑页补、封面在编辑页发布设置区补、专栏去专栏页「收录内容」弹窗点收录，最后「更新」提交）。正确顺序＝导入 md → 标题 → 发布设置区四项全配 → 发布 → 专栏页补收录。

**知乎机动作三则**：
- 导入文档的 file input 判据改为「**在「导入文档」对话框子树内**（`closest('div')` 沿祖先找 `30MB` 文案）」——页面级「取最后一个」会命中直答知识库上传器；
- 创作声明下拉的真身是 **`button[role="combobox"]`**：点它外层的 div/span「无声明」文本完全无效；点开后选项「包含 AI 辅助创作 作者对内容负责」**约 3.5s 才渲染**（2.5s 内探测恒 null，勿据此判定菜单没开）；话题搜索框 `input[placeholder*="搜索话题"]` 有两个（一个隐藏），取可见实例；输入值留在框里 ≠ 选中，选中后变成 chip；
- 编辑页 CDP 长交互后会卡死（连 `Page.enable` 都超时）——**另开新 tab 走 `/p/<id>/edit`** 即可，内容已随草稿保存；「更新」提交后按钮「发布中…」约 30s 落地，跳回文章页。

**掘金已发布文章的编辑入口 CDP 全断**：`/editor/post/<id>` 跳首页、`/creator/content/article` 与 `/creator/*` 管理页 404、`/published` 已改版为全站推荐流（不再是个人列表）。后果：文章页 `meta[name=description]`（分享摘要）是发布面板 **100 字硬截**，自动截断尾句必断（首篇实锤「…翻控制台日志：」）——修摘要只能人工：网页头像下拉 → 我的主页 → 文章卡片「···」→ 编辑 → 发布面板改摘要 → 确定。掘金设置页在 `/user/settings/profile`（主页「设置」按钮进入）。