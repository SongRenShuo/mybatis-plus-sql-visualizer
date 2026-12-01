---
name: reference-gitee-token-scope-and-issue-creation
description: Gitee 私人令牌 scope 与 API 建 issue 的实测坑——**仓库级令牌必须把新仓加进范围否则 push 403，且改范围要账号密码二次验证**；建 issue 用 API 不通走网页；project or enterprise 是 repo 参数缺失提示；删分支 API 405 走 git push --delete
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

**结论先行（20261125）**：Gitee 开放 API 的「创建 issue」用现有两枚令牌都走不通，网页填表才是可行正路。**20261129 复确认：令牌 API 再试仍 `Not Found Project`（含 JSON body + repo 全参数），API 路线放弃**；浏览器路线成功补发 yulichang/mybatis-plus-join [issues/IKYQ3J](https://gitee.com/yulichang/mybatis-plus-join/issues/IKYQ3J)——会话过期跳 `/login` 后**浏览器密码管理器已存账密，点一下输入框即自动填充，点「登录」即过**（用户 2026-11-29 指引）；表单走「错误报告」模板（Gitee 无「提问」模板，警告「不按模板提交将直接关闭」，但标题保持 `[提问]:` 前缀 + 填版本 1.5.8 + 勾三个确认框 + 正文 md-input 全量替换，实测通过未被关）；**标题框 JS native setter 会被表单框架回滚**（value 设了但渲染回预填值），必须真实键盘 Ctrl+A + `Input.insertText`；md 编辑器 textarea.md-input 直灌反而生效且界面同步。

**排查矩阵**（2026-11-25 实测；目标仓 `yulichang/mybatis-plus-join` 与自家 `songrenshuo/openget` 都试过）：

| 操作 | 结果 |
| --- | --- |
| `GET /repos/{owner}/{repo}`（带 token） | ✅ `permission.pull=True` |
| `GET /repos/.../issues`（带 token） | ✅ |
| `POST /repos/{owner}/{repo}/branches`（带 token） | ✅ 建分支成功 ⇒ 写权限确实在 |
| `POST /repos/{owner}/{repo}/issues` | ❌ `{"message":"Not Found Project"}` |
| 同上，`repo` = 仅仓库名 / 数字 id / `owner%2Frepo` | ❌ 同 |
| 同上，access_token 放 query 而非 body | ❌ 同 |
| 同上，JSON body 与 form-urlencoded 两种编码 | ❌ 同 |
| 同上，**不传 repo** | ❌ `{"message":"project or enterprise"}` |

**关键订正**：`project or enterprise` 不是「权限拒绝文案」，而是 **repo 参数缺失**时才出现的提示；只要带上 repo（无论什么形态）就变成 `Not Found Project`。两条都是 Gitee 的模糊错误，都不指向真正原因——所以不能拿其中任一条当「scope 不够」的证据。

**判断**：最可能是令牌实际没勾上 `issues` scope。令牌文件的 note 字段是用户手写的描述（openget 那枚写「user_info/projects/pull_requests/issues/hook」），不等于实际 scope。Gitee 对 scope 不足的写接口用 `Not Found Project` 掩盖 403，现象与「仓库不存在」无法区分。

**探针纪律**：验「令牌能不能写」时，用自己仓建**分支**（可删、零外部影响），不要建 issue——issue 会留痕并可能给维护者发通知。探针分支清理：`DELETE /v5/repos/{owner}/{repo}/branches/{branch}` 返回 **405**（该接口不提供删除），得走 `git -c credential.helper= push "https://<user>:<token>@gitee.com/<owner>/<repo>.git" --delete <branch>`。

**浏览器路线（正路）**：自动化 Edge 副本里的 Gitee 会话会过期（`/issues/new` 跳 `/login`），过期后只能由用户在那个窗口重新登录。2026-11-23 实测可行：用户登录后主控用 CDP 填 `#issue_title` + `textarea.md-input`（并同步隐藏的 `textarea[name="issue[description]"]`）→ 点「创建」→ 拿到 `.../issues/IKXDRH`。**issue 号是 `IKXDRH` 这类非纯数字串**，不是数字 id。

另一条易错：令牌归属 login 是 `songrenshuo`，显示名才是 `SongRenShuo`——**API 路径必须用 `songrenshuo/...`**。

## 建新仓库（2026-11-25 实测，走内置浏览器）

- Gitee「新建项目」页（`/projects/new`）表单事实：`仓库名称` 与 `路径` 两个文本框（填名称后路径自动跟随）、`仓库介绍`（≤200 字）、`开源/私有` 单选（默认开源）、`初始化仓库` 与 `设置模板` 复选框、`创建` 按钮。**不要勾「初始化仓库」**——我们随后要推自己的骨架，初始化会造出冲突的首个提交。
- 自动化坑：点「创建」后**立即读 `tab.url()` 可能仍返回 `/projects/new`**（导航未完成），此时不要判定失败；再观察一次（等 `domcontentloaded` 或重新读）即可看到 `/<owner>/<repo>`，页面标题同步变成 `<显示名>/<repo>`、正文出现「这是一个公开仓库」。
- 令牌覆盖：Gitee PAT 是账号级 scope，**没有**按仓库逐个授权的概念，新建仓库不需要改令牌；GitHub 侧 classic `ghp_` 的 `repo` scope 同样覆盖新建仓库（2026-11-25 实测 `X-OAuth-Scopes` 含 `gist, read:org, repo, workflow`）。所谓「令牌权限需要有这个新仓库」对账号级/classic 令牌不成立。

## 订正（2026-11-25 晚，建 openidea 新仓时实测）

上一段「Gitee PAT 没有按仓库授权」**已过时**：Gitee 现在有「令牌类型」之分——`个人访问令牌(账号级)` 与 **`仓库级私人令牌`**，后者在「仓库范围」里二选一：`全部仓库令牌`（对现有及未来新增仓库生效）或 **`选择仓库`（≤50 个）**。本项目 `.local/gitee-token.json` 那枚是**仓库级 + 选择仓库（6 个）**。

实测现象：新仓建好后 push 返回
`remote: The token is not authorized to access this project` + `403`——与「没权限/仓不存在」同形，别去怀疑 URL 或仓名。

修法（内置浏览器，2026-11-25 完成）：
1. 打开 `https://gitee.com/profile/personal_access_tokens/<id>/edit`；
2. 点「已选 N 个仓库」展开选择器 → 「搜索仓库…」输入新仓名 → 点该行（ant-design 的 checkbox 是 `label.ant-checkbox-wrapper`，row 是 `div.flex.cursor-pointer`，**点 row 的 div 才能切换**，直接找 `input[type=checkbox]` 找不到）；
3. 按钮文案从「已选 6 个」变「已选 7 个」即勾选成功 → 点「提 交」；
4. **会弹「帐号安全验证」要求输入当前账号密码**（`文档弹窗 dialog「帐号安全验证」`），自动化无法代填——必须用户本人输入；验证通过后保存；
5. **令牌串不变**（只有「重新生成令牌」才换串），所以 `.local/gitee-token.json` 无需更新；重试 push 即 200。

判据与纪律：
- 换新仓库前先判令牌类型：`GET /v5/user` 能过但 `git push` 403 ⇒ 十有八九是仓库级令牌没覆盖该仓，不是 scope 不全。
- 别用「重新生成」绕过（会换秘密串、要改所有引用文件）；走「编辑范围 + 密码验证」。
- 若不想每次加仓：把范围切到「全部仓库令牌」，但要接受它对未来所有仓库生效（更宽权限）。
- GitHub 侧不受影响：classic `ghp_` 的 `repo` scope 覆盖新建仓库；`gh auth status` 显示同一账号同一 scopes。

相关：[[reference-agent-email-sending-recipe]]、[[project-discoverability-d244-250-20261121]]、[[reference-mpj-upstream-repo-and-issue-channel]]、[[pitfall-node-repl-no-ws-handwritten-cdp]]
