---
name: reference-zhihu-article-and-toutiao-editor-20261124
description: 知乎「文章/专栏」与「写回答」编辑器、以及今日头条 ProseMirror 的自动化发布全套踩坑（2026-11-24 实测，2026-11-26 补写回答侧）——知乎
  Markdown 只认逐字键入、行内粗体不转换、代码块进去出不来；**「回答不认 Markdown」是错的——真人 Ctrl+V 会弹「是否转换为 md 格式」确认框，点确认后 `**` 变加粗、`![]()` 变图片，合成 ClipboardEvent 与 CDP `commands:['paste']` 都触发不了**；**回答侧五个硬事实：发布按钮只能 JS
  click、加粗线上是 `<b>`、execCommand 前须先建编辑器内 Range、`[data-block=true]` 只在手贴后出现（execCommand 灌入是裸文本节点）、走 file input 的插图上传通但不插入；点完发布绝不要 reload（连草稿一起丢，重开「写回答」拿到空编辑器）**；头条
  code_block 须点内层 button、语言锁 javascript、Home/End 会切段须用 Selection API、includes 匹配会命中代码块内子串把正文吞进去
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

与「写回答」是两套完全不同的编辑器，别把 [[reference-content-platform-publishing-20261123]] 里的 Draft.js 回答法套过来。

## 知乎文章 / 专栏（`zhuanlan.zhihu.com/write`）

- 标题 `textarea[placeholder*="请输入标题"]`（上限 100 字）；正文同样是 Draft.js，但有一套**半成品 Markdown 输入模式**（角落显示「Markdown 语法输入中」）
- **只认逐字键入，不认 paste**：合成 `ClipboardEvent` 只进纯文本，`##`、`**`、```` ``` ```` 原样留在正文。必须 `keyboard.type("## 标题", {delay:25})` 才转 H3
- **行内 `**粗体**` 不支持**：星号被吃掉但不加粗（`strong=0`）。稿子里要去掉粗体，或用 Ctrl+B 手动加
- 有序列表 `1. ` 会转 `<ol><li>`，但第二项不能自己写 `2. `（会变成正文）
- **代码块进去出不来**：```` ``` ```` 能进 PRE，但 `Escape`/`Shift+Tab`/`Ctrl+Enter` 全无效、两次 Enter 只加空行。可靠做法＝先按普通段落输入代码，再 `Ctrl+Alt+C` 整块转 PRE；相邻两块用第二块行首 `Backspace` 合并（**会把两段文字粘连成一行**，需在原位补 Enter 拆行）
- **代码块语言**：hover 后右上角出现 `.Editable-languageSuggestionsInput input`（placeholder「选择语言」）；`fill("xml")` 后列表里 `Hxml` 排在 `XML` 前，**必须按文本精确点选**。线上验证 `<code class="language-xml">`
- **图片**：点工具栏「图片」弹的是素材面板（公共图片库/表情包/个人素材/本地图片上传/手机扫码/AI 配图），点「本地图片上传」也不触发 filechooser；直接给 `input[type=file]` 中 `accept` 含 `image/gif` 的那个（实测 index 1）设文件。素材面板会变成 `.Modal-backdrop` 挡住编辑器，必须 Escape
- 封面是另一个 input（`accept=".jpeg, .jpg, .png"`，index 2，不吃 gif）；传完线上 1440×810
- **gif 压缩别用 ffmpeg 直转**：`-vf scale=800:-1` 把 769KB 放大到 **21MB**（默认编码不做调色板优化）。用 PIL 逐帧 `convert('P', palette=ADAPTIVE, colors=128)` + `optimize=True` 降到 ~700KB
- **标题框会被误灌**：测别的快捷键（尤其 Tab）时焦点可能跑进标题框，之后所有输入都进标题。发布前必须回读标题 value
- **单次调用会被超时截断**：3400 字逐段 insertText 跑不完一次工具调用，会静默停在半途（内容缺一半、块粘连）。分批灌入，每批 ≤20 块
- 专栏：创作中心 → 内容管理 → 「专栏」tab → 「创建专栏」（只填名称+封面上传，Lv 1 也能建）；收录走专栏主页「收录内容」→ 选文章 →「收录」，刷新后计数 +1（弹窗每点一次就关，多篇要多次打开）

## 知乎「写回答」（Draft.js）与原创声明机制

- **`Home`/`End` 在 Draft.js 里同样不可靠**（与头条 ProseMirror 同病）：会停在软换行处，配 `Enter` 会把一段从中间劈成两半（实测「…省下来的就是这个。」被切成两段）。可靠做法＝Selection API：`range.selectNodeContents(el); range.collapse(false)`（段末）或 `true`（段首）＋ `sel.addRange`，等 400ms 再按 `Enter`；合并被劈开的段＝光标放后段段首 `Backspace`
- **分段灌入要一次灌完**：先灌前半段再 `Ctrl+End` 追后半段，实测会出现**顺序错乱 + 丢段**（后半段跑到开头、第 1 段消失）。宁可 `Ctrl+A`+`Delete` 清空重灌，也别分轮追加
- **知乎没有「原创声明」开关**：发布设置只有「创作声明」（包含剧透 / 虚构创作 / 医疗建议 / 理财内容 / **AI 辅助创作 作者对内容负责**）；官方口径是「默认所有发表内容都是原创」。替代做法＝文末加一句「本文为原创，首发于知乎（作者 XXX）。转载请注明作者与出处。」；**编辑已发布文章点「更新」不触发审核队列**（5 篇实测，全部直接生效）
- **发布设置里有「专栏收录」项**：勾了会**自动进专栏**，不必发布后再去专栏页「收录内容」（本次第五篇实测）
- **邀请回答入口** `zhihu.com/question/invited`（实测 1324 条邀请）：滚 8 次约加载 137 条，按关键词正则（mybatis|mapper|sql|idea|数据库…）筛对口题；同一账号一天别答超过 1–2 条（风控），错位话题直接放弃见 [[feedback-no-forced-topical-fit]]

## 今日头条（`mp.toutiao.com/profile_v4/graphic/publish`）

- 编辑器 ProseMirror，**吃合成 paste**，整篇纯文本一次灌入即可；标题 `textarea[placeholder*="请输入文章标题"]` **上限 30 字**
- 进页面先关两个遮挡：「首发激励升级为单篇内容补贴」协议层 + 发文助手「我知道了」。`.byte-modal-wrapper` 会拦掉所有点击（报 `modal-content intercepts pointer events`），兜底按文本定位直接 `remove()`
- **代码块**：工具栏 `.syl-toolbar-tool.code_block`，**必须点它内层的 `<button>`**，点外层 div 无反应。多段选中后点一次**合并成一个代码块**（选中法：点首段 → `Home` → `Shift+ArrowDown`×(n−1) → `Shift+End`）。内部是 CodeMirror（行号+高亮），**语言锁死 `language="javascript"` 且没找到切换入口**；读内容时 `innerText` 里的 `1\n2\n3` 是行号 gutter，真实内容在 `templ pre code`
- **代码组定位禁用 `includes`**：`SELECT id, order_no...` 会命中前面日志代码块里的同名子串，导致从错误位置起选 n 段、**把正文段落吞进代码块**（实测吞进 3 段）。用索引或 `startsWith` 精确前缀
- **`Home`/`End` 在 ProseMirror 里不可靠**：会停在软换行处，配合 Enter 会把段落从中间切成两半。可靠做法＝Selection API：`range.selectNodeContents(el); range.collapse(false)` + `sel.addRange(range)`，等 300–500ms 让 PM 同步后再按 Enter。合并段落＝光标放后段段首 `Backspace`
- 弄坏了就 `Ctrl+A` + `Delete` 清空重灌（正文一次 paste 只需几秒），别逐处修补
- 图片：点 `.syl-toolbar-tool.image` 只是打开配图面板，再点面板里的「上传图片」**才会动态创建** `input[type=file][accept="image/*"]`；setInputFiles 后点「确定」插入。**确认后 DOM 里会有两个 `<img>`，不是重复**：一个是 0×0 占位（父级 `.pgc-img`），一个是显示图（父级 `.img-loading-container`）
- 封面**必填**，独立面板（`article-cover-add`），要求 **≥672×462 且动图不可选**
- 发布是三段：底部「预览并发布」→ 手机预览界面 → 右下「确认发布」（`byte-btn-primary`）。发布后问「是否同步到懂车帝/住小帮」，技术内容选取消
- 线上效果（2026-11-24 实测）：6 个代码块渲染成 `<pre>`，字体 Monaco、底色 `rgb(250,250,250)`、**语法高亮完整**；但 `white-space: pre-wrap` 没真正生效，超长行出横向滚动条
- 作品声明选「引用AI」，线上文案显示为「内容由AI生成」；未勾首发，列表仍显示「首发」标签（按用户口径＝账号首发第一篇，不影响）

## 2026-11-26 追加：真人粘贴有效 + 发布设置不随草稿保存

**订正上面第 17 行那条结论的适用范围**：「只认逐字键入、不认 paste」只对**合成 `ClipboardEvent`** 成立。用户本人手动 Ctrl+V 整篇 Markdown 后，`## ` 正确转成 **5 个 H3**、四处 ```` ``` ```` 转成 **10 个 `<pre>`**、插入的 gif 变成 `figure` —— 全对。所以知乎文章这条「人工贴一遍、机器填纯文本」的分工是可行的，别因为合成 paste 失败就放弃这条路。

**自动化能做的与不能做的（2026-11-26 实测）**：

| 项 | 结果 |
|---|---|
| 标题 value 直填 | ✅ |
| 话题（`MyBatis` 自动识别/已选）、专栏收录单选 | ✅ |
| 创作声明下拉 | ✅ 但必须先 `scrollIntoView` 再取 `getBoundingClientRect`，否则 rect.y 可能远在视口外（实测 2994）点不中；真实 `Input.dispatchMouseEvent` 点击后点 `button.Select-option` 里含「AI 辅助创作」的那项 |
| 封面 | ❌ `DOM.setFileInputFiles` 到 `accept=".jpeg,.jpg,.png"` 的 input 返回成功但**预览图不刷新**（一直是默认占位 `v2-0404…`）；点「添加封面」文字也不触发 file chooser ⇒ 封面只能人工选 |

**点「发布」会卡在「发布中...」**：实测 4 分钟不回，按钮不恢复、无 toast。处置＝关掉标签重开 `/edit`：

- 草稿**正文完整保留**（1512 字 / 5 H3 / 10 `<pre>` / 1 `figure`）
- 但**封面与创作声明丢了**（回到「添加封面」占位 + 「无声明」）——知乎草稿只存正文，**发布设置不在草稿里**
- 所以顺序应该是「先把封面与声明设好，再点发布」；中途刷新页面等于把设置清空

另：知乎文章页发外链图不行，正文图只能走编辑器上传（本次用的 800×575 gif，287KB）。

## 2026-11-26 追加：「写回答」的 Markdown 转换弹框（这条结论前后改过两次，以本节为准）

**最终结论：回答编辑器认 Markdown，但只在「真人 Ctrl+V」时认。** 用户 2026-11-26 当面指出：手动粘贴 Markdown 后会弹一个「是否转换为 md 格式」的确认框，点确认后 `**加粗**` 自动变加粗、`![](URL)` 自动变图片（图片由知乎自己抓取转存）。所以给用户手贴的稿子**应该就是 Markdown 原文**（含 `**` 与 `![]()`），而不是先前写的「裸文本 + 段间空行 + 加粗清单」——那样反而要人工 Ctrl+B 十几次。

**我这边两条自动化路径都复现不出这个弹框**（2026-11-26 各试一次）：

- 合成 `new ClipboardEvent('paste', {clipboardData: dt})` → 只进纯文本，星号原样保留（`bold: 0 / imgs: 0`）
- CDP `Input.dispatchKeyEvent` 带 `commands:['paste']` + 系统剪贴板（`pwsh -Command "Set-Clipboard …"`）→ 页面卡死，`Runtime.evaluate` 超时，恢复后编辑器为空

顺带排除一个误判：编辑器底部那行「Markdown 语法输入中」是**状态标签不是开关**（`.css-1duxv5f`，y≈880）；同页还有个 `.css-me8jtl` 的 `Markdown` 元素在**屏幕外**（x≈-9786）。两者都点不出转换功能，别去点它们。

**用户对自动化结果的口径**：本次正文灌进去后排版乱了（段被拆成一堆空行），用户直接说「有点乱，给我完整内容我手动贴一遍再传图片」。教训＝自动化把内容灌坏之后，与其继续在编辑器里逐处修补（每次修都可能再拆一次块），**不如立刻切到「助手出干净纯文本 → 用户手工贴 → 用户传图」的分工**。这个分工在两侧都已被实证：文章侧人工 Ctrl+V 整篇 Markdown 能正确转 H3/pre，回答侧贴纯文本没有门槛。

配图仍从 `.local/zhihu-ans-gifs/` 里拖，800×575 才在知乎的尺寸限制内；提醒用户**贴之前先 Ctrl+A + Delete 清空**，别叠在上一轮残留的空行上。

## 2026-11-26 追加：「写回答」自动化的五个硬事实（都是判别性判据）

这条链路上我连续误判过三次检测口径，下面每条都写了「怎么验才对」。

1. **「发布回答」按钮必须用 JS `btn.click()`**。`Input.dispatchMouseEvent` 坐标点击**命中判据全绿却毫无反应**（`elementFromPoint` 返回按钮本身、`disabled=false`、`aria-disabled=null`），连点三次不发任何请求；换 `click()` 立刻进「发布中...」并打出 POST。该按钮 y≈889 贴着视口底边（视口高 914），疑似被透明层截走。
2. **加粗不是 `<strong>`**。编辑器里是 `<span style="font-weight: bold;">`，线上渲染成 `<b>`。用 `querySelectorAll('strong')` 数加粗恒为 0，会误判成「没加上」；正确判据是 `[style*=font-weight]`（编辑态）或 `b`（线上）。
3. **`execCommand` 前必须先在编辑器内建 Range 选区**。`execCommand('selectAll')` 会把选区选到整页（`sel.anchorNode` 落在页面顶部导航 `<a>` 上），之后 `insertText`/`insertParagraph` 全部**返回 false 且零报错**，表现为「脚本跑完了、编辑器还是空的」。顺序：`range.selectNodeContents(<编辑器内某块>)` → `addRange` → `ed.focus()` → 再 execCommand。这样 23 段能一次 23/23 成功。
4. **块结构的 `data-block` 属性不稳定**。同一页面两种形态都见过：用户手贴后是 `<div class="Editable-unstyled" data-block="true">`（24 块可数）；`execCommand` 灌进去的是 `.public-DraftEditor-content` 的直接子 div、`[data-block=true]` 返回 **0**，且第一段是**裸文本节点**不在任何 div 里。用 `[data-block=true]` 当唯一选择器会全军覆没——判块数用 `ed.children.length`（44 块那个是 execCommand 灌的 23 段 + 21 空行）。
5. **`Input.insertText`（CDP 原生）在这个编辑器上完全不进**；按键 `Ctrl+B`（`modifiers:2`）也加不上粗（选中文本后 `fontWeight` 停在 `400`）。想加粗只能人工。

**回答编辑器里插图：自动上传通、插入不通（2026-11-26 试遍五种路径）**：

| 路径 | 结果 |
|---|---|
| 直接给隐藏 `input[accept*=gif]` 设文件 | 网络层有 `POST api.zhihu.com/images` + `psuccesscount` 上报（**上传确实成功**），但编辑器里 `img`/`figure` 始终 0 |
| 真实鼠标点空块后再设文件 | 同上，上传成功、图不出现 |
| 走素材面板「本地图片上传」动态创建的那个 `input[accept="image/*"]` | 文件被接受但没有任何请求 |
| 先把 caret 定位到目标块再设文件 | 同上 |
| 光标置锚点段末 → `insertParagraph` 建新块 → 设文件 | 页面直接卡死（`Input.dispatchMouseEvent` / `Runtime.evaluate` 超时） |

结论：**回答正文里的图只能用户手动粘**。同理，同一 `input` 重复设同一路径不触发 change（React 认为 value 未变），要复制成新文件名再设。

**点完发布不要刷新页面**。本次点「发布回答」后**发布没有成功**（回答数未变、没有生成回答记录、按钮回退成「写回答」），我紧接着 `Page.reload` 去验证，把编辑器连同草稿一起清掉了，无法判断失败原因。可靠做法＝点完**只读页面、等 20~30 秒**，看有没有报错/toast/按钮文案变化；**唯一的成功判据仍是问题页的回答计数 +1**（本次 JPA+MyBatis 那条是 37→38 并立刻公开）。另外「点『编辑回答』能恢复草稿」**不是稳定行为**：同一会话里上半场恢复成功，下半场重开 `WriteAnswerButton` 拿到的是 1 字符的空编辑器。

**自动灌入的版本质量不如人手贴**：execCommand 灌的 2245 字 `blocks: 0`、加粗全失败，用户手贴的同内容 2218 字、24 块、11 处加粗、1 张图全对。所以灌坏之后别试图在编辑器里修，直接**清空 → 请用户重贴**。

## 2026-11-26 收尾：这条分工的端到端复验口径

最终那条（`question/434004626/answer/2109296509728585710`）是**用户手贴 + 人手加粗 + 人手贴图 + 机器 JS click 发布**跑通的，线上读数：2219 字 / 23 段 / 11 处加粗 / 1 张图 / 零残留标记，回答数 5→6。

**定案分工**：助手出 Markdown 原文 → 用户 Ctrl+V 并点「转换为 md 格式」确认（加粗与图片由知乎自己处理）→ 助手设声明 + JS click 发布。**别走「助手灌纯文本 + 用户补加粗补图」**，那是两次人工；也别试图让助手机械化加粗与插图（本节上文两条复现失败）。

**线上核验的两个读数陷阱**（都会造成假结论）：

- 正文容器是 `.RichText`（不是 `.public-DraftEditor-content`，那个只在编辑态存在）
- `rich.querySelectorAll('img')` 会**多出一个 `data:image/svg+xml`** 占位图。真实配图要按 `zhimg.com` 域名过滤，否则「1 张图」会读成「2 张」，反之删图后残留 svg 会让你以为图还在

**发布成功后问题页的形态**：顶部按钮从「写回答」变成「编辑回答」，同时问题页回答计数 +1。两个信号一致才算成；只有按钮变了而计数没变，参考上文「点完发布不要刷新」那段的假失败形态。

## 2026-11-27：专栏文章的正路是「导入文档 MD/Doc」，不是粘贴

一篇 6 节 / 5 图 / 2 表的长文，最终是用**编辑器自带的导入**一次成型的，这条路比前面所有粘贴方案都稳。

- **别试 Ctrl+V**：`Set-Clipboard` 放好 6000 字 markdown → CDP 发 Ctrl+V，结果**只落进一张图**（编辑器里出现一个 img + 「添加图片注释」占位），正文一个字没进。知乎的 paste 处理优先吃了图片分支。
- **正路**：工具栏「导入」→ 菜单里「导入文档 MD/Doc」→ 弹窗（`文档最大 30MB，支持 docx、md 格式`）→ 给那个 `input[type=file][accept*=".md"]` 设文件。导入后正文 4842 字全部到位，**5 张图由知乎抓取 Gitee 外链并转存到 `pic-private.zhihu.com`**，H3 / 表格 / 列表 / 行内代码全保留。
- **两个坑**：
  1. 「导入」菜单项的文字**带零宽字符**（`\u200b`），按纯文本精确匹配找不到；匹配前先 `replace(/[\u200b\u200c\u200d\ufeff]/g,'')`。
  2. 页面上有**两个** `input[type=file][accept*=".md"]`。前一个走「直答知识库」上传器，设文件后弹「选择文件 … 默认储存在我的直答知识库」并**永久卡在「上传中」**；要取 `querySelectorAll` 的**最后一个**。菜单没点开就设文件，也会落到那个坑里。
- **导入会丢东西**：本次丢了 §一 的 5 行 build 前缀小表（另一张 8 行表在）。同一节正文里已写出 `243→2024.3` 的完整映射，所以能接受；否则要先在 md 里把该表改写成列表/段落。
- **导入后设置项全部可自动化**：标题 `textarea[placeholder*="请输入标题"]` 直填；封面走 `input[type=file][accept*=".jpeg"]` → `DOM.setFileInputFiles` **这次成功出缩略图**（与 2026-11-26 那次失败相反，差异是这次先真实点开了「添加封面」框）；话题 `MyBatis` 由正文自动识别；创作声明先滚动再点下拉、点「包含 AI 辅助创作 作者对内容负责」；专栏收录单选框第 1 个（发布到专栏）+ 点专栏名。
- **误点「AI 配图」会弹条款 Modal 挡住整页**（标题「知乎 AI 配图功能使用条款」，右下「同意并继续」）。关法是按坐标点右上 X（≈1107,138）；`[class*=Modal] [class*=close]` 选择器找不到它。
- **编辑已发布文章 = 点「更新」，按钮随即变「发布中…」**：约 30 秒后线上生效，期间按钮消失、URL 仍在 `/p/<id>/edit`，别以为没点上而重复点。线上是否更新用**公开页 + `?t=<timestamp>`** 核，编辑页状态不代表线上。
- **改段落用键盘选，不要 shift+click**：Draft.js 里 shift+click 建立不了选区（`getSelection().toString()` 为空）。可行序列＝点进目标段 → `Home` → `Ctrl+Shift+End`（`modifiers: 10`）→ `Backspace` → 重打。
- **在 H3 块里打 `###` 不会转标题**：删到只剩一个空 H3 后再输 `### 作者说明`，`###` 会**原样留在标题文字里**（h3 计数不变）；而在普通段落里 `###` + 空格能正常转 H3。修法＝把光标放该 H3 行首 `Home` 后连按 4 次 Delete。
