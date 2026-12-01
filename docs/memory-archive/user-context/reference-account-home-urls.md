---
name: reference-account-home-urls
description: 13 个内容/代码平台的作者账号主页地址（2026-11-24 逐个打开验证）——两个极易记错的 ID：知乎主页是 people/shi-jiu-yu-ta-77-53（不是昵称 SongRenShuo，按昵称拼会 404/500）、今日头条用数字 ID c/user/861619969071632（页面给的是 token 超长链，文档里别用）；其余掘金 user/116975001416044、CSDN weixin_66219471、腾讯云 developer/user/10751767、阿里云 profile/xxji5q4pz2xyi、小红书 24 位 hex、Gitee/gitee.com/SongRenShuo（显示名 songrenshuo）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

对外一律用这些地址（文档站 /links、about 页、名片都共用同一份）。2026-11-24 逐个打开验证过，页面标题均显示昵称 SongRenShuo。

| 平台 | 主页 | 坑 |
|---|---|---|
| 知乎 | `https://www.zhihu.com/people/shi-jiu-yu-ta-77-53` | **URL 是拼音 slug，与昵称无关**；按昵称拼 `people/SongRenShuo` 会 404（`/columns` 子路径实测 500） |
| 掘金 | `https://juejin.cn/user/116975001416044` | 有 `/posts`、`/followers` 等子路径，对外用不带后缀的 |
| CSDN | `https://blog.csdn.net/weixin_66219471` | `weixin_` 前缀是注册默认名，非自选 |
| dev.to | `https://dev.to/songrenshuo` | |
| 51CTO | `https://blog.51cto.com/u_17818757` | `u_` + 数字 |
| 博客园 | `https://www.cnblogs.com/songrenshuo` | |
| 腾讯云 | `https://cloud.tencent.com/developer/user/10751767` | 数字 UID |
| 阿里云 | `https://developer.aliyun.com/profile/xxji5q4pz2xyi` | 随机串，非数字 |
| 今日头条 | `https://www.toutiao.com/c/user/861619969071632/` | **别用 `c/user/token/<超长串>`**（文章页作者链接给的就是那个） |
| 小红书 | `https://www.xiaohongshu.com/user/profile/5fe8a14b0000000001008764` | 24 位 hex |
| GitHub | `https://github.com/SongRenShuo` | 镜像仓 |
| Gitee | `https://gitee.com/SongRenShuo` | 显示名 songrenshuo；主仓 |
| JetBrains Marketplace | `https://plugins.jetbrains.com/vendor/SongRenShuo` | 厂商页；插件 33633 |

**微信公众号没有公开主页**（只有文章链接 + 二维码），任何「账号矩阵」里都不该硬塞它。

取主页地址的可靠办法：打开自己任一篇文章页，从 DOM 里筛 `a[href]` 匹配平台主页正则（`/people/`、`/user/`、`/profile/`），再逐个打开核对昵称——别照着昵称猜。仓库内登记在 `docs/内容营销/已发布内容清单.md` §四。