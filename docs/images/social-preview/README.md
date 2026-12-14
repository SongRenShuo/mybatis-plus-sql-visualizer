# GitHub 社交预览图（Social preview）

GitHub 仓库 **Settings → Social preview** 用的 1280×640 分享卡片。只在「链接被贴到别处」时出现，GitHub 站内不显示。

| 文件 | 说明 |
| --- | --- |
| `social-preview-1280x640.png` | 上传用的成品（PNG，需 < 1MB） |
| `social-preview-1280x640.html` | 源文件，改文案 / 配色 / 排版改这里 |

## 重新生成

改完 HTML 后，用本机 Chrome 无头模式截图即可，无需任何额外依赖（从仓库根目录执行）：

```powershell
$root = (git rev-parse --show-toplevel)
$html = ((Join-Path $root 'docs/images/social-preview/social-preview-1280x640.html') -replace '\\', '/')
& "C:\Program Files\Google\Chrome\Application\chrome.exe" `
    --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 `
    --window-size=1280,640 `
    --screenshot="$root\docs\images\social-preview\social-preview-1280x640.png" `
    "file:///$html"
```

注意事项：

- `--window-size` 必须正好 **1280×640**，页面里 `html,body` 也锁了同样尺寸，不要改成自适应布局。
- 生成后确认 PNG **小于 1MB**，超了 GitHub 会忽略这张图。
- 图标是**内联 SVG**（拷自 `src/main/resources/META-INF/pluginIcon.svg`）。改插件图标时，这里的 SVG 要同步替换。
- 上传后可用 [metatags.io](https://metatags.io) 粘贴仓库地址，核对 Twitter / Facebook / LinkedIn / Slack 各形态。

## 设计约定

- 品牌色：主 `#1E9FFF`、深 `#0B6BCB`、浅底 `#E4F3FF`；文字 `#0B1523` / 灰 `#5B6C85`
- 口号取自 README：「服务未启，SQL 先知」
- 标题配色只切在语义边界上：「MyBatis」黑 +「SQL Visualizer」蓝（不拆「SQL Visualizer」这个词）
- 徽标只写「IntelliJ IDEA 插件」，不写 DataGrip（与 GitHub / Gitee 仓库描述保持一致）
