---
name: reference-mpj-upstream-repo-and-issue-channel
description: MPJ（MyBatis-Plus-Join）上游仓就是 yulichang/mybatis-plus-join（pom scm 实证）+ Gitee 镜像读数 + 两边 issue 区积压现状 + MyBatis-Plus 生态无可提 PR 位的结论 + 待拍板的 Issue 草稿
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

**上游仓身份（已实证）**：本插件支持的 join 就是 `yulichang/mybatis-plus-join`。

- `com.github.yulichang:mybatis-plus-join-core:1.5.8` 的 pom 里 `<scm><url>https://github.com/yulichang/mybatis-plus-join</url>`、`<developers><developer><name>yulichang</name>`
- 代码侧全部落在 `com.github.yulichang.*`：`MPJLambdaWrapper` / `MPJQueryWrapper` / `UpdateJoinWrapper` / `DeleteJoinWrapper` / `JoinWrappers` / `MPJWrappers` / `MPJBaseMapper` / `MPJBaseService` / `JoinMapper` / `JoinService`
- 语义对齐做到 1.5.8 javap 实证；特性引入版本逐个钉过：1.4.9 `setIfExists`、1.4.10 `updateAndNull`、1.4.11 `around`、1.5.1 `fill`、1.5.2 子查询族、1.5.8 `selectJoinMaps`

**两个渠道的读数（20261125）**：

| | 星 | fork | 最后 push |
| --- | --- | --- | --- |
| GitHub `yulichang/mybatis-plus-join` | 1521 | — | 2026-11-03 |
| Gitee 镜像 `gitee.com/yulichang/mybatis-plus-join` | 1836 | 328 | 2026-08-30 |

GitHub 是主开发地（Gitee 落后两个月），但 Gitee 国内受众更大、星更多。homepage 是 `https://mybatis-plus-join.github.io`。

**两边 issue 区都积压**，所以「两边都提」不是保险而是必要：GitHub 最近两条人工 issue（#387 springboot4、#384 一对多平展）自 2026-09 起 open 无回复，其余全是 dependabot；Gitee 侧 2026-06-24 那批 issue 全部 open。纯推广式内容进去基本无人看，**必须写成「技术语义求确认」才有人回**。

**MyBatis-Plus 生态没有可提 PR 的位置**（同轮核查）：

- `mybatis-plus-doc` 的「苞米豆生态圈」全是 baomidou 自家组件，不收第三方
- 「教程/案例/使用者名单」指向 `baomidou/awesome-mybatis-plus`，最后 push **2024-06-03**，我们的 PR #14 挂 23 天 0 评论 0 review
- `baomidou/mybatis-plus` 的 Links 只列官方内容；`mybatis/mybatis-3` README 无生态列表；GitHub 上无其他活跃的 MyBatis awesome 列表

**Issue 状态（2026-11-29 更新）**：GitHub [#393](https://github.com/yulichang/mybatis-plus-join/issues/393) 发出 4 天 0 回复——上游低维护（v1.5.7 半年未发版、主分支 26 天无提交、56 open issues），非被拒是被淹没。**Gitee 侧实际早在 2026-11-25 就发成功了（#IKXRM4）**——旧记录「Gitee 未发、卡令牌」是错的，当时走浏览器路线成功但漏了回填。2026-11-29 误补发 #IKYQ3J 造成重复，已用 issue 页「删除」按钮删掉（Issues 计数 50→49 印证），保留有索引积累的 #IKXRM4。**判据教训：补发前先在仓库 issue 列表按标题搜一遍**。令牌 API 建 issue 仍不通（`Not Found Project`，见 [[reference-gitee-token-scope-and-issue-creation]]），浏览器登录路线是唯一可行路。awesome-mybatis-plus PR #14 挂 23 天 0 回应、该仓弃维护（最后 push 2024-06），用户拍板继续挂不动。

标题定稿 `[提问]: 静态还原 MPJLambdaWrapper 链的三处疑问`（用户改选短版 + 中文，初稿长标题「…想确认有没有理解错」被弃）。动图外链 `https://sql-visualizer.jvtools.cn/demo/join-diagram.gif`（1266×912、396KB，展示 `MPJ_LAMBDA` 预览 + `1<-0..n` join 关系标注），线上 200 已验证。

Gitee 补发时直接复用这三个文件：`.local/mpj-issue-draft.md`（含长短两版）、`.local/mpj-issue-body.md`（定稿短版正文）、`.local/mpj-issue-title.txt`。三个问题都是覆盖矩阵里真实的「我们不确定」点：

1. `selectFilter`（1.4.4.1+）入参是 `Predicate<TableFieldInfo>`，静态不可求值，只能保守近似（矩阵里唯一的 🟡）
2. `allEqStr`（1.5.8 jar 有、README 无说明，矩阵里唯一的 ⬜）
3. 副表逻辑删除 1.4.8 起默认进 ON，老项目依赖「条件在 WHERE」时是否只能显式调 `logicDelToWhere`

**可复用的方法**：`docs/架构设计/MP-MPJ官方API覆盖矩阵.md` 里的 🟡 / ⬜ 行天然就是「我们做了但不完全确定」的点，拿它们去问上游作者，比泛泛的「求收录/求 star」有效得多，也不显得是广告。

发布方式（用户点头后）：GitHub `POST /repos/yulichang/mybatis-plus-join/issues`（令牌读 `.local/github-token.json`，正文写 UTF-8 文件用 `--data-binary @file`）；Gitee `POST https://gitee.com/api/v5/repos/yulichang/mybatis-plus-join/issues`（令牌须有 issue 写权限，见 [[reference-gitee-token-scope-and-issue-creation]]）。

相关：[[reference-mpj-jar-lookup]]、[[reference-mpj-linemarker-providers-20261124]]、[[reference-social-matrix-links-page]]。
