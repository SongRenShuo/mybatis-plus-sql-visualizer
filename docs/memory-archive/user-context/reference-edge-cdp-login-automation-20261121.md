# Edge 配置副本 + CDP 端口接管用户登录态（20261121 实测配方与坑）

场景：需要用用户 Edge 里已登录的网站会话（JetBrains Marketplace/Gitee）做后台操作，ZCode 内嵌浏览器是隔离会话无登录态、Playwright MCP 插件热加载不进会话（新派子代理的工具表里也没有——该插件须重启会话生效，且其自带浏览器是无登录态的全新配置）。

## 可复用配方

1. **杀净隐形 Edge**：startup boost 会留 ~26 个 msedge.exe（无可见窗口）；**Git Bash 的 `taskkill /IM msedge.exe /F` 被 MSYS 吃成路径假失败、退出码还看不到错误**（AGENTS.md 陷阱本轮复现）——用 PowerShell `Stop-Process -Name msedge -Force`，轮询 tasklist 归零后再动文件。
2. **拷最小配置集**到独立目录（如 $LOCALAPPDATA/Temp/pw-edge-profile）：`User Data/Local State` + `Default/Network/Cookies`(+journal) + `Default/Preferences`。Cookies DB 必须 Edge 全退后拷（否则 Device or resource busy）；**app-bound 加密 cookie 在同机同 Edge 二进制下经 elevation service 正常解密**（副本带登录态成立的前提）。
3. **拉起**：`msedge.exe --user-data-dir=<副本> --remote-debugging-port=9222 --profile-directory=Default --no-first-run --no-default-browser-check --hide-crash-restore-bubble about:blank`（**调试端口只对自定义 data dir 放行**——Chromium/Edge 136+ 封默认目录）。
4. **驱动**：node_repl + playwright-core `connectOverCDP("http://127.0.0.1:9222")`。**chromium 不在模块顶层，取 `mod.default.chromium ?? mod.chromium`**（connectOverCDP of undefined 报错即此因）；playwright-core 可 npm 装临时目录（走代理 ~12s）。每次 js 调用全新内核→每次重新 import+connect；Edge 进程独立于内核存活。
5. **登录态风险**：会话型登录 cookie（JetBrains）随强杀 Edge 丢失→副本可能未登录（本轮实测：副本只有分析类 cookie）；Gitee 的 gitee-session-n 在但服务端判无效。**解法=让用户在自动化实例窗口里手动登录一次**（该窗口用户可见，登录落副本目录即持久），比反复折腾 cookie 可靠。
   - **2026-11-27 再复现**：已经登录过并做完事的副本，脚本重跑一次（重拷 cookie + 重拉实例）→ 此前做的 OAuth 登录（mcprush）失效，访问后台直接跳 `/signin`。所以**「先登录做完事」和「重跑脚本换新配置」不能交替做**；要接着用后台就别重跑脚本，要重跑就得接受重登一次。

## 两个现场判据（2026-11-26 复现）

- **进程命令行明明带 `--remote-debugging-port=9222`、但 `netstat` 无监听、`curl 127.0.0.1:9222/json/version` 无响应** ＝ 用了默认 profile 被静默拒绝。`Get-CimInstance Win32_Process` 里能看到参数，但端口永远起不来——不要以为是防火墙或端口占用。
- **Edge 运行期间 Cookies 拷不出来**：`Copy-Item`、`[System.IO.File]::Open(..., FileShare.ReadWrite)`、SQLite 只读（`file:...?mode=ro&immutable=1`）三种全抛 `being used by another process`。只能先 `Stop-Process -Name msedge -Force`，等 3 秒再拷（拷完 Local State + Default/Network/Cookies 即可带登录态，实测 CSDN 的 `UserName`/`AU` 都恢复）。

## Marketplace/Gitee 后台 DOM 坑（自动化必读）

- Edit Section 按钮被关闭态 `<form aria-disabled="true">` 祖先传染 Playwright enabled 判定⇒改 DOM 级 click 进入编辑态
- 编辑态随 CDP 断开自动收起（未提交 chips 丢失）⇒「进编辑态→逐个操作→Save」必须合并在**一个原子单内核调用**
- tags 输入框在无匹配建议时按 Enter 会提交整个表单（无 preventDefault）⇒加词只走「输入→等弹窗→按名点击建议项」，绝不按 Enter
- Gitee 保存按钮是 `input[type=submit]` 而非 button，role 定位会超时
- General Information 区**没有名称编辑字段**——插件展示名只能随版本上传改（官方口径），dashboard 只可改 tags/描述/截图等
- 页面有两个 `main` 元素（layout-content 与 plugin-page-tab-content）⇒用 `[data-test="layout-content"]` 精确定位；重站点 domSnapshot 可能 32s 超时但页面其实已加载完，先看 tabs.list 的 title/url

## dev.to 编辑器（2026-11-23 实测）

- 标题 `#article-form-title`、正文 `#article_body_markdown`（都是 textarea，`fill()` 可直接灌 9000+ 字符）、标签 `#tag-input`、按钮 `Publish` / `Save Draft`、AI 披露 `#post-ai-disclosure-btn`。
- **标签必须从建议列表点击选择**：`fill()` 与 `Enter` 都不生效（Enter 只会提交表单）。建议项结构是 `li > div.c-autocomplete--multi__tag-option`（**不是** `__body li`）；标签名与 `#` 分属不同 span，正则锚 `^#java` 匹配不上——稳妥做法是「输入 → 等 2s → 点第一个建议 → 按 `aria-label="Remove X"` 校验，名字不对就点 Remove 删除」。
- **`intellij` 不是 dev.to 已有标签**（输入后会降级成 ai/openai/deepseek 等模糊结果），`jetbrains` 才是。
- 满 4 个标签后输入框变 `aria-disabled="true"`（这时 fill 会超时，不是元素消失）。
- 草稿保存后 URL 是 `...-temp-slug-NNNNNNN?preview=<长 token>`；正式发布后 slug 变成短 hash（如 `-17d3`）。**回编辑器要走 dashboard 里的 `/edit` 链接**，直接开 `/new` 是空白编辑器、不会带出草稿。

## 掘金编辑器（2026-11-23 实测）

- 编辑器是 **bytemd + CodeMirror**（`.bytemd.bytemd-split` 分屏 + `.CodeMirror`）。标题 `input.title-input`，正文用 **`document.querySelector('.CodeMirror').CodeMirror.setValue(text)`** 一次性写入（4,571 字符秒级；逐字 `insertText` 会慢几十倍）。
- **标签上限只有 1 个**：加满后下拉提示「你还能添加 0 个标签」。标签输入框 `.byte-select__input` 被 `.byte-select__placeholder` 覆盖层挡住，**直接点 input 会 30s 超时**——要点 placeholder 元素（`.byte-select__placeholder`，按 innerText 匹配「请搜索添加标签」）转发点击，展开后点下拉里的 `li`。
- 分类是 li/div 列表（后端/前端/Android/iOS/人工智能/开发工具/代码人生/阅读），点击后高亮为选中态。
- 发布流程：`发布` → 右侧面板（分类/标签/封面/专栏/话题/摘要）→ `确定并发布` → 跳 `/published`。**新文需审核**，个人主页显示「审核中」，通过后才有 `/post/<id>` 公开链接。
- 草稿箱 `/editor/drafts` 发布后会归零；已发布文章的编辑入口是文章页的 `span.author-info-edit-btn`（点它会新开 `/editor/drafts/<draftId>` 标签页）。
- **外链 gif 不会被拦**：正文里 12 张 `https://sql-visualizer.jvtools.cn/demo/*.gif` 全部正常渲染（懒加载，需滚动到视口才 `naturalWidth > 0`）。

## 知乎编辑器（2026-11-23 实测）

### gif 尺寸硬门槛（这是「上传静默失败」的真因）

**1440×1036 / 770KB 与 1266×912 / 442KB 的 gif 会被知乎静默拒绝**——`setInputFiles` 能把文件设进隐藏 input（`files.length = 1`），但不触发上传：无 toast、无网络请求、编辑器里不出现图片块。这个表现极易被误判成「限流」或「React 事件没捕获」，实测 5 种绕法（清空重设、刷新页面、Range 定位、真实鼠标点段末字符、占位字符后插图）全部无效，**换成压小的图立刻成功**。

压到 **800px 宽 + 128 色调色板**后可传（365KB / 255KB / 581KB 三张全部成功）：

```bash
ffmpeg -y -i in.gif -vf "scale=800:-1:flags=lanczos,split[s0][s1];[s0]palettegen=max_colors=128[p];[s1][p]paletteuse=dither=bayer" -loop 0 out.gif
```

ffmpeg 在本机 WinGet 路径下：`.../Gyan.FFmpeg_*/ffmpeg-8.1.1-full_build/bin/ffmpeg`。**判据**：上传后 `evaluate` 数 `.public-DraftEditor-content img` 的 count 是否增加；不增加就是没传上去。

- **「写回答」按钮普通 click 会被 `<header role=banner>` 拦截**（元素可见但 pointer events 被抢）→ 改 DOM 级 `element.click()` 立刻生效。
- 编辑器是 **Draft.js**（`.public-DraftEditor-content`），`fill()` 无效。正确灌长文：点进编辑器 → 逐段 `keyboard.insertText(段)` → 段间 `keyboard.press("Enter")`（Enter 在 Draft.js 里才产生新段落，`insertText` 里的 `\n` 不产生）。
- **插图不要点工具栏「图片」按钮**——点了不会触发 filechooser（等 8s 也拿不到）。页面里有三个隐藏 `input[type=file]`，选 `accept*="image/gif"` 那个直接 `setInputFiles(本地 gif)` 即可，知乎会转存到 `pica/picx.zhimg.com`（gif 保留动画，URL 后缀显示 `_720w.jpg` 但内容是动图）。
- 光标定位法：`evaluate` 里按 `[data-block="true"]` 取 innerText 前缀匹配目标段落，点其 `getBoundingClientRect()` 底部中心。**但这招对多行段落不可靠**——底部中心会落在中间某行，导致后续插入的内容进到句子中间。
- **插图必须先把光标放到「新空行」再 `setInputFiles`**：正确序列是「逐段 insertText+Enter → 在目标位置**再按一次 Enter 建空行** → `setInputFiles(图)` → 图独立成块 → 再 Enter 后继续文本」。省略「先建空行」这一步，图会粘在光标所在句子里，把整句截成两半（2026-11-23 实测踩到，用户看到「一句话中插图」）。
- **Draft.js 的 atomic block（图片）删不掉**：点击图片选中后按 `Delete` / 从下段开头按 `Backspace` 都无效（试了两轮，block 数不变）。唯一可靠解法是 **`Ctrl+A` 全选 → `Delete` 清空 → 按正确顺序重建整篇**。所以插图前务必一次做对，返工成本是重灌全文。
- 按钮文案：首发是「发布回答」，编辑已发布回答后是「**提交修改**」；发布后 URL 变成 `/question/<qid>/answer/<answerId>`。
- 回答页 curl 直取恒 403（反爬），验证只认浏览器页面状态。
- 排版自检判据：`evaluate` 数 `[data-block="true"]` 的结构（期望「N 段文本 / M 图 / K 段文本」交错），并断言正文里没有「句子被截断」的痕迹（如某 block 文本以半句结尾）。

## Medium 登录故障（2026-11-23，**不是风控**）

症状：点 Google 登录 → 跳 `/m/callback/google#state=...` 后页面空白、不跳转；**cookie 里 `uid`(15 字符)、`sid`(66 字符) 都写进去了**（`.medium.com`、过期到 2027、httpOnly），但 `/m/signin` 仍显示「Welcome back」登录框；清空 medium.com 全部 cookie 重走一遍症状完全一致。

**关键订正**：最初判为「CDP 反自动化风控」，但**用户在自己的正常浏览器里重试，症状完全相同** → 风控假设不成立。真因是 **Medium 回调页自身处理失败**，页面里实测有扩展注入节点 `plasmo-csui id=codebox-medium`（CodeBox）与 `data-immersive-translate-page-theme`（沉浸式翻译），扩展破坏回调页 JS 是最可能的解释。处置：换无痕窗口/禁用扩展/改用邮箱 magic link 或 LinkedIn 登录；都不行就放弃，不要反复清 cookie 折腾。Medium 发文 API 2023 年已废弃，无 API 路径可绕。

对照：dev.to 在同一 CDP 实例里登录与发文都正常，所以「某站能不能 CDP 操作」要看具体站点，不能一概而论。
