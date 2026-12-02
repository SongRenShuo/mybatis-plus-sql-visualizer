---
name: pitfall-runners0-hint-points-to-dead-end
description: runners=0 时底部提示的主链接「打开数据源属性」通不到方言设置，真正管用的是次要链接「切换数据源」；
  面板「数据源（本模块上次使用）」只是备忘，执行时 ds=null 会让方言路由失效
metadata:
  node_type: memory
  type: project
---

预览面板执行 SQL 撞上 `[M36] runners=0` 时，底部提示是「下一步：为 N 个看起来是 MySQL 的数据源启用 MySQL 方言」，后面跟两个链接：**打开数据源属性**（主）、**切换数据源**（次）。

2026-12-01 在沙盒 `MPSV-TruthCheck`（IU-2024.3.7.1）实测：**主链接是个死胡同，次链接才是解药**。

## 现象

点「打开数据源属性」→ Data Sources and Drivers 对话框起来，选中目标源后：

| 页签 | 有没有 Dialect 控件 |
| --- | --- |
| General | 没有（只有 Connection type / Driver / Host / Port / User / Password / Database / URL / Test Connection） |
| Options | 没有（滚到底仍只有 Session Templates 一类） |
| 其余（SSH/SSL、Schemas、Advanced、Kubernetes） | 与方言无关 |

驱动本身是 `MySQL`（`MySQL supports since 5.2`），Test Connection 回 `MySQL 8.0.12` 通过——所以「源没配好」这个直觉也不成立。

## 真正的两步

1. **面板里的源只是备忘，不是选择**。头部写着「数据源（本模块上次使用）：`<源>`」，但执行时日志是
   `[M36] dialect pre-mapped to MySQL for mpsql-exec.sql (O-136 ds-dialect routing, ds=null)` —— `ds=null`
   说明目标源没解析出来，方言路由于是空转，平台按 exec 文件自身的方言（MySQL）筛 runner，结果 `runners=0`。
2. **必须在「切换数据源」里显式点一次源**。点完头部会从「数据源（本模块上次使用）」变成
   **「方言: MySQL（已绑定数据源）」+「已绑定：<源>@localhost」**，底部那条方言提示同时消失；此时再执行，
   `runners` 正常、控制台回 `completed in 5 ms`、面板落中性灰字。

## 结论文档化口径

- 判「runners=0 是环境还是缺陷」时，先看日志里 `ds=` 是不是 `null`：`ds=null` 是**面板没绑定**，不是方言没配。
- 文档/提示文案若要改，主次应对调：**「切换数据源」当主链接**（一步到位），「打开数据源属性」降为说明
  （243 里根本没有方言控件）。
- 这条与 `reference-dialect-mismatch-execution-gate` 不冲突：那条讲「只影响执行、不影响预览/复制」，
  本条讲「提示指向的修复路径是错的」。

## 出处

2026-12-01 真机复核（清单 §控制台与键位），截图 `record/shots/20261201/t3-*`、`cur-0*.png`；
日志锚点 `[M36] dialect pre-mapped … ds=null` 与 `[M36] runners=0 / runners empty (registered=6)`。
