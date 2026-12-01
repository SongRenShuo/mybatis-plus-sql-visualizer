---
name: reference-openidea-plugin-repo-naming-20261125
description: OpenIDEA 插件仓命名惯例实测——社区 90 个不同仓库里 77.5% 用 openidea- 前缀；定案「仓库带前缀、plugin.toml id 用产品名」
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_0632cd73-fcd6-4bbd-a241-6ad62dbaa244
---

2026-11-25 为「新仓叫什么」做的生态普查（数据源：`F:\code\Java\Github\other\openidea-plugins` 的 `plugins/*.toml` 里 `repository` 字段解析）。

| 口径 | 数 |
| --- | ---: |
| 插件条目（有 repository 的） | 119 |
| 不同仓库 | 90（其中 1 个 monorepo `openidea-plugins` 装了 29 个插件） |
| 单仓 89 个里：`openidea-<产品>` 前缀 | **69（77.5%）** |
| 单仓 89 个里：`<产品>-openidea` / `-oi` 后缀 | 6（6.7%） |
| 单仓 89 个里：无平台标记 | 14（15.7%） |

- 前缀样例：`openidea-arthas`、`openidea-devtoolbox`、`openidea-p3c`、`openidea-mybatis-log`、`openidea-catppuccin-theme`。官方 `plugins/README.md` 的上架示例本身也用 `alice/openidea-arthas`。
- 后缀样例：`laravel-openidea`、`xechat-openidea`、`jpa-powertools-oi`。

## 定案（2026-11-25 用户同意）

1. 仓库名用 **`openidea-mybatis-plus-sql-visualizer`**：平台标识第一眼可见；也避免两个 `mybatis-plus-sql-visualizer*` 开头的仓在补全、脚本、CI 变量里互相混。代价是它不与自己主仓排序相邻，这个可以接受。
2. **仓库名带前缀，但 `plugin.toml` 的 `id` 用产品名**（`songrenshuo.mybatis-plus-sql-visualizer`）——市场里展示的是 `name` 字段，id 与仓库名不必一致；先例：`jiusi.mybatis-log` ↔ 仓库 `openidea-mybatis-log`。
3. 纯数据插件（主题/图标）也照此办理；若将来出现第二个平台端口，按「平台在前、产品在后」延续，而不是把产品名放前面再加后缀。

**Why:** 命名决定仓库在 90+ 同类仓里的可辨识度，也决定后续脚本/CI 变量是否容易与 IntelliJ 版混淆；生态数据比个人偏好更有说服力。
**How to apply:** 新建任何 OpenIDEA 相关仓先按此表判断；若要偏离（例如沿用后缀），在立项书里写明理由。见 [[project-openidea-port-research-20261125]]。