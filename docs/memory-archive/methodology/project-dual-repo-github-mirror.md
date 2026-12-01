---
name: project-dual-repo-github-mirror
description: Gitee 主仓 + GitHub 镜像双仓同步（2026-10-22 落地，20261026 补 Release 全量镜像）——三仓三支 32 tag、push-all.ps1 代理优先直连兜底、uploads.github.com 上传坑、tag/分支会漂移；含「镜像仓/Actions 反向同步不可行」与云端 CI 三阻碍的定案
metadata:
  node_type: memory
  type: project
  originSessionId: session_312502c2d7f637393f32f25483bcdada
---

2026-10-22 用户令「将插件仓库同步到 github，之后就是双仓同步，gitee 是主仓」。已全部落地。

## 仓库与令牌

| 项 | 值 |
|---|---|
| 插件主仓 | `gitee.com/songrenshuo/mybatis-plus-sql-visualizer`（发行 + 自更新清单权威源） |
| 插件镜像 | `github.com/SongRenShuo/mybatis-plus-sql-visualizer`（Public，默认分支 `master`，8 topics） |
| demo 主仓 | `gitee.com/songrenshuo/mybatis-plus-sql-visualizer-demo` |
| demo 镜像 | `github.com/SongRenShuo/mybatis-plus-sql-visualizer-demo`（默认分支 `master`，7 topics） |
| 文档站主仓 | `gitee.com/songrenshuo/mybatis-plus-sql-visualizer-docs`（Cloudflare Pages **只从主仓**触发部署） |
| 文档站镜像 | `github.com/SongRenShuo/mybatis-plus-sql-visualizer-docs`（默认分支 `master`，5 topics；凭据目录 `.cf-token`/`.secrets`/`.wrangler` 零跟踪） |
| 令牌 | `.local/github-token.json`（`github_personal_access_token`/`owner`/`repo`/`login`，`gho_` 前缀 + `repo` scope，复用 GCM 已存凭据，**未新建**） |
| 全局 git | 已删 `url.https://ghfast.top/https://github.com/.insteadOf`（用户要求用正常 github.com） |

镜像范围：master / dev / feature/kotlin-to-java 三支 + 全部 tag。`t-sql-insight` 为本地独有、Gitee 也没有，**不镜像**。~~不做 GitHub Release 回填~~ —— **已作废（20261026 用户选方案 C 全量回填，见下节）**。~~不做 GitHub Actions~~ —— **这条结论已作废**：贡献者 JayF211 经 PR 往 `dev` 加了 `.github/workflows/build-plugin.yml`（手动发行流水线，20261022 建、20261024 升级为完整发行链）。但它只在 `dev`、默认分支是 `master`，**至今零注册零运行**（workflows/runs/artifacts 全 0），要触发得先把文件落到 master，详见 [[pitfall-workflow-dispatch-needs-default-branch]] 与 [[project-release-workflow]] 的 GitHub Release 通道节。

## tag 数长期漂移，别信旧读数（20261026 实测）

「29 个 tag」是 20261022 的首推读数，**20261026 已到 32**（并行会话新增 `2026.10.23` / `2026.10.23-beta.3` / `2026.10.26`）。用旧数字核对会得出错误的「已同步」结论。

更严重的是**分支也在漂**：20261026 查 tag 时顺带发现 GitHub 的 `master` 落后 10+ 提交（含 v2026.10.26 正式版发行批）、`feature/kotlin-to-java` 落后整轮（`a37ef021` vs 本地 `d763c7bb`），只因并行会话在那之后继续干活、**只推了 Gitee**。这就是双仓最实际的失效模式——不是脚本坏了，是「记得跑 `-All -Tags`」这件事会漏。

核对口径（三端一起看，缺一不可）：
```bash
for b in master dev feature/kotlin-to-java; do
  echo "$b: $(git rev-parse --short $b) / $(git ls-remote origin $b|cut -c1-8) / <github ls-remote>"
done
echo "tags: $(git tag|wc -l) / <gitee> / <github>"   # 三处必须相等
```

## GitHub Release 全量镜像（20261026 方案 C 已闭环）

用户当初问「为什么 github 的 releases 没有同步上去」——答案：**只推了 tag，从没建过 Release**。这两件事在 Git 里是分开的（tag 是提交标记，Release 是叠在 tag 上的发布记录 + 附件 + Latest 标识），`git push --tags` 不会生成 Release。

用户随后选方案 C（32 个全回填）。终态：**GitHub Releases 32 个、32 个附件、8 个 beta 正确标 prerelease、最新正式版 `2026.10.26`**，与 Gitee 逐版本对齐。

### 脚本 `dev-support/mirror-releases-to-github.py`

```bash
python dev-support/mirror-releases-to-github.py            # 建版 + 上传 + 断言
python dev-support/mirror-releases-to-github.py --dry-run  # 只打印计划
python dev-support/mirror-releases-to-github.py --verify-only --tag 2026.10.26
python dev-support/mirror-releases-to-github.py --tag X --fresh   # 重拉 Gitee 清单
--no-download   本地缺 zip 时不自动下载（退化为只断言附件存在）
```

设计要点：**幂等**（按 tag 查远端，已存在只补附件，可反复跑）；**自举**（Gitee 清单缺失或 `--fresh` 时现场拉并缓存到 `.local/gitee-releases.json`；本地无 zip 时自动从 Gitee Release 附件下载）；**回读断言**（比对 asset 名与 size，不信自己拼的 URL——GitHub 的 `browser_download_url` 带随机 asset id）。

**只传插件 zip，不传另外两个附件**：Gitee 每版 3 个附件——插件 zip、源码 zip、源码 tar.gz；后两个是 Gitee 按 tag 自动生成的源码归档，GitHub 建 Release 时会自己生成同名归档，上传等于重复。

**不从源码重打包**：老版本要 checkout tag + 还原当时构建脚本，且依赖版本可能已变，重打产物不保证与当年发布的 zip 逐字节相同。「发布过的那个包」才是唯一正确的镜像对象——因此走「从 Gitee 下载当年附件」。

### 两个坑

1. **上传附件必须走 `uploads.github.com`，用 `api.github.com` 恒返 404**。同一 token、同一 release id，只换 host 前缀即 201。实测同一个 zip 手工 curl 到 `uploads.github.com/repos/{o}/{r}/releases/{id}/assets?name=...` 立即成功。脚本里已常量化 `UPLOAD_API`。
2. **上传前必须验 zip 是哪个版本**：脚本按「内层主 jar 名含版本号」+「jar 内 `META-INF/plugin.xml` 的 `<version>` 与 tag 逐字一致」双条件核对（32/32 通过）。注意主 jar 在 zip 的 **`lib/` 子目录**下、与 `jsqlparser-*.jar` 等同级，按「取第一个 jar」会误取依赖。

### 验证读数（三层）

上传前 32 个 zip 完整性 32/32；上传后独立 `--verify-only` 32/32；与 Gitee 交叉比对（正文长度、prerelease 标记、附件文件名）全一致。中间产物约 151MB 存在 `.local/gh-release-assets/`（已 gitignore，跑完可删，脚本会按需重下）。

### Gitee 镜像仓库帮不上这件事

用户看到 Gitee 有「镜像仓库」功能后问能否提效。查证结论：**它同步代码/分支/tag/提交，不同步 Releases**。所以回填 Release 只能走 API。

但它对上面那个「tag/分支漂移」有用——配 Gitee→GitHub 自动镜像后，漏跑 `push-all.ps1` 的漂移会自己消失。**取舍未定、暂未启用**：开了自动镜像后两边都推可能产生重复提交，合理做法是只推 Gitee 单向同步，这跟现在 `push-all.ps1` 双推策略冲突，需用户拍板选一条。

## 「镜像仓 + GitHub Actions 发布 + 反向同步回 Gitee」不可行（20261026 用户提问后的定案）

用户设想：配 Gitee 镜像仓 → 用 GitHub Actions 发布 → 再反向往 Gitee 同步。**方向对但最后一步做不到**：Gitee 镜像仓只同步代码/分支/tag/提交，**不同步 Releases**。在 GitHub 建 Release + 发 zip 之后，Gitee 侧 Release 仍为空——而 `update.json` 的 downloadUrl 正指向 Gitee Release，结果是「Marketplace 有新版本、GitHub 有 Release，但老用户的插件内检查更新拿不到包」，直接伤用户。这不是洁癖。

**改写成 Gitee Go 工作流同样不建议**，三个硬阻碍（都在本仓实测）：

1. **构建被硬编码代理绑死**：`gradle.properties` 有 `systemProp.http.proxyHost=127.0.0.1:7890`，`buildSrc/mpv-testing.gradle.kts` 与 `mpv-verification.gradle.kts` 另有 6 处（含给 Plugin Verifier 子进程注入的 jvmArgs）。云端 runner 没这个代理 ⇒ 依赖下载直接失败；要改成「有环境变量才注入」的条件化逻辑，而动构建脚本本身要跑 `verifyGate` 全量。
2. **门禁在云上跑不动**：`releaseGate` 依赖的 `e2eFakeIde` 硬要求**本机 MySQL `127.0.0.1:3306`** + demo 工程 + `~/.m2`；`testShards` 有 5 个 `Demo*` 用例硬断言兄弟目录 demo 仓存在。
3. **成本不划算**：`org.gradle.jvmargs=-Xmx4096m` 对免费 2c4g runner 偏紧；三目标 verifier 首次要下三个 IDE 发行版（每个几百 MB），缓存不持久就每次重下。

**结论已在 20261026 收窄（读完 dev 版 `build-plugin.yml` 后）**：上面三条里 ①② **已被那条流水线实测绕开**——①是在 runner 上直接删 `gradle.properties` 的 `systemProp.*.proxy*` 四行 + 把 wrapper 的腾讯镜像换回 `services.gradle.org`（只改 runner 副本）；②用 `setup-test-env.ps1 -SkipDb` + `-PtestShardExcludeClasses`/`-PagentTestExclude` 精确剔除三类真机类。③也不成立（`windows-latest` 不是免费 2c4g，且 `gradle/actions/setup-gradle` 缓存三版本 IDE）。**残留限制只有「e2e/真库环节不在流水线内，仍须本机发版前跑」**。

⇒ 所以「发布不该上云、留本机」这条旧建议**作废**：GitHub 侧发布已由该流水线完成，无需新增。真正缺的一环是**「GitHub 发完把 Release 同步回 Gitee」**（因 `update.json` 的 downloadUrl 指向 Gitee），两条实现路径：①在 `publish` job 末尾加一步调 Gitee API（一条流水线、一个触发点、零新增基础设施，只需把 Gitee 令牌配成 repo secret）；②`dev-support/gitee-release.py` 手工跑（现状）。**Gitee Go 流水线仍不建议**，但理由换了：不是跑不动，而是**两套流水线会打架**（同代码两平台各跑 240min 门禁、各建 Release、各有版本号权威源 ⇒ 必然出现一边有一边没有，这正是自更新通道最怕的）。

**Gitee Go 模板一个都别用**：截图里那一排全是 `Maven 构建`（Java·构建部署到自有主机 / Java·测试构建上传发布…），而本项目是 **Gradle + Kotlin DSL**，`mvn` 第一步就没有。用户已确认可以建**「空白流水线」**（面板最上方那项），真要写只能从空白起、整段自己写 Gradle 命令。

## 发行清单已加 RC-R2b

`T-ReleaseChecklist-发行检查清单.md` 在 RC-R2（Gitee Release）后新增：
> RC-R2b GitHub Release 镜像：`python dev-support/mirror-releases-to-github.py --tag {版本号}`（幂等）；判据 `--verify-only` 通过 + Releases 页出现同版本且附件 size 与本地 zip 一致。**注意上传走 `uploads.github.com`，不是 `api.github.com`（后者返 404）**。

以后发版不会再漏这一环。

## 官网文档站同步（2026-10-22 追加）

用户追问「文档站是不是也要调整，例如仓库图标新增 GitHub 一类的」。四处入口 + 一个图标：

- **图标资源** `public/github-icon.png`：与 `gitee-icon.png` 同规格——64×64 **实心圆**（不是圆角方块）+ 白色字形，字形占直径 **0.625**（gitee 白字形实测 40/64）。用官方 Octocat path 经 `@resvg/resvg-js` 渲染（站点 node_modules 里已有；`import` 必须写 `file:///` 绝对 URL）。
- **首页导航栏** `home/NavHeader.vue` 与**文档页导航** `NavBarGitee.vue` 并列 Gitee + GitHub；后者顺带把外链 `gitee.com/favicon.ico` 换成本地资源（原与首页不一致）。
- **首页开源区** `home/WelfareCard.vue` 两卡并排（96px / 图标 60px；原 120px 竖排会撑高右列）。
- **关于页** `about/index.md` + `en/about/index.md` 联系方式表格拆「源码仓库（主）/（镜像）」两行。
- **文案** `data/homeContent.js` 补 `nav.githubTitle` / `welfare.githubCaption` 的 zh+en。
- **不要改**：所有 `/releases` 链接（Hero 下载离线包、changelog more-link、guide 离线安装、`update-changelog.mjs`）——GitHub 不回填 Release，指过去是死链。

验证方式：`npm run build`（46 页、exit 0）+ `vitepress preview --port 4173` + 浏览器 domSnapshot/截图核对中英双语首页与 /about/。

## 双推脚本 `dev-support/push-all.ps1`

用法：`-DryRun` / `-All`（三支）/ `-Tags` / `-GiteeOnly` / `-NoProxy` / `-Branch <name>`；退出码 0=两端都成，1=至少一端失败。

策略：**代理优先 → 探不通回落直连**（用户 2026-10-22 口径「网络问题用本地代理解决」）。两条路都带 5 次重试、间隔 5 秒。

## 四个坑（都已修进脚本，详见 T-DualRepo 计划 §11.2）1. **PowerShell 把 git stderr 当致命错误**：`$ErrorActionPreference='Stop'` 下 `git push` 的 `Everything up-to-date`（走 stderr）被包成 `NativeCommandError` 终止脚本 → Gitee 段成功后脚本就退出、GitHub 段不执行，但退出码看着正常。修法＝调 git 的代码块局部降 `Continue`，只用 `$LASTEXITCODE` 判成败。
2. **网络双向间歇中断**：同一分钟直连前 4 次失败、第 5 次成功；同期 curl 打 api 又稳定 200。必须重试，不能把抖动报成失败。
3. **DryRun 泄令牌明文**：display 统一 `-replace 'x-access-token:[^@]+@', 'x-access-token:***@'`。
4. **代理「端口在听」≠「能用」**：本机 mihomo（ClashParty 1.9.6，命名管道控制口，无 HTTP 控制口）进程在跑、7890 LISTENING，但对 api.github.com / google.com / 1.1.1.1 **全部 000**（5/5）——上游节点失效。故 `Test-ProxyUsable` 实打一次 5s 超时 HEAD 探通再决定走哪条。
5. （非脚本）`.ps1` 存成无 BOM UTF-8 → PowerShell 5.1 按 GBK 解码中文、语法解析失败报 `Missing closing '}'`。本仓 `dev-support/*.ps1` 统一 **UTF-8 BOM + CRLF**。

另：GCM 在无 `-c credential.helper=` 时会弹 GUI 抢凭据并常驻不退（本轮卡死三次），GitHub 端必须带该参数。

## Issue 口径（两平台都开，都引导官网需求池）

- 主入口＝`https://sql-visualizer.jvtools.cn/about/feedback`。
- GitHub：`.github/ISSUE_TEMPLATE/{bug_report,feature_request}.yml` + `config.yml`（contact_links 三分组）；置顶 Issue #1 已 pin（REST 无 pin 端点，走 **GraphQL `pinIssue` mutation**）。
- Gitee：Issue `#IKPMBU` 已建；**置顶只能网页操作**（API PATCH 带 `pinned` 返 400）。
- demo 仓：`.github/ISSUE_TEMPLATE/config.yml` 指回插件主仓。

## 遗留

- ~~Marketplace 作者后台 Source code 字段~~ → **已闭环（20261022 用户改为 GitHub 地址）**，见本文末节。
- ~~Gitee Issue 置顶待网页操作~~ → **用户已完成（20261022）**。
- `push-all.ps1` 只处理当前仓库，demo 仓 / 文档站仓需单独推（或复制一份）。
- Marketplace 插件页 **Documentation 标签**（自定义页）的「源码」仍是旧 Gitee 单链：源文件已改双链，但该页是手工粘贴的，**需用户进后台重贴一次**，或等下一版 zip 自然进包。
- Gitee「镜像仓库」是否启用（可自动消除 tag/分支漂移）**待用户拍板**，见上文取舍。

相关：[[project-competitor-docs-open-source-exposure]]（本轮据此清理了 `XmlSynHiGate.kt` 闭源指纹、测试夹具 `com.ccnode` → `com.example.thirdparty`、MEMORY.md 两处占位/缩写残留）、[[project-release-workflow]]（发版仍走 Gitee Release，不变）。

## ⚠️ Marketplace 源码链接字段的真相（20261022 用户纠正）

我此前说「Marketplace `sourceCodeUrl` 是空的、待填」**是错的**。该字段在 `GET /api/plugins/33633` 的 **`urls` 子对象**里（顶层只有 `link` 与 `vendor`），实测值：

```
urls.sourceCodeUrl = https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer
```

**早已填 Gitee、且 2026-08-18 首版起就以这形态过审，之后 9 版一路过审。** 官方硬要求只有「公网可达、公开可访问」，文档举例只列 GitHub/GitLab（Gitee 属「实测能过但不被背书」）。

**20261022 讨论后的建议＝换成 GitHub 镜像地址**，理由三条：①受众匹配（海外用户见中文站常不点）；②可用性（Gitee 对境外不稳、GitHub 对境内不稳，二选一时 GitHub 是全球默认页）；③审核口径若收紧，这是唯一会被点名的字段。**边界：Gitee 仍主仓，发行/Release/update.json/部署触发全不动**，改的只是后台那一个展示用跳转。操作在 `plugins.jetbrains.com/author/me` → Plugin details → Source Code URL，**只能用户本人做**。

**✅ 已闭环（20261022 当日）**：用户已把后台 Source Code URL 改为 GitHub 地址，线上复核 `urls.sourceCodeUrl = https://github.com/SongRenShuo/mybatis-plus-sql-visualizer`（`vendor.url` 仍 Gitee，两字段独立）；Gitee Issue 置顶用户也已网页完成。发布文档全链订正已提交 `cf0c7deb`：`Marketplace发布流程-说明文档.md` §5 全节重写（旧「Gitee 直连」定案标废止 + 新增 §5.1 显式声明「换不是修缺陷，Gitee 9 版过审」）、§1.2/§10.1/§10.2 同步、RC-R4 写死 GitHub 地址、custom-page 两版「源码」改 GitHub·Gitee 双链（**线上 Documentation 标签需用户重新粘贴才生效，随下版 zip 进包**）、memory-archive 2026-08-18 决策补现状警示、顺手修两处既有失效引用（§5.7→§10.2、§5.4→§7）。`docs/开发计划/20260919-0449-T-ReleaseChecklist-*` 里「GitHub 条目降级」是当时正确对账，历史不改。

## 推送一律走项目令牌，不碰 GCM GUI 凭据（20261025 用户纠正）

用户原话：「你下次应该用项目下的token，而不是gui凭证」。我推 `t-sql-insight` / `t-magpie-gems` 时直接 `git push github`，走的是 `credential.helper` 指向的 **Git Credential Manager**（`~/.workbuddy-ai/binaries/PortableGit/.../git-credential-manager.exe`）——那是 GUI 凭据通路，会弹窗抢焦点、且可能常驻不退。

**正确通路＝`dev-support/push-all.ps1`**，它已把三件事固定死：令牌从 `.local/github-token.json`（`github_personal_access_token`）读、命令行 `-c credential.helper=` 置空绕开 GCM、GitHub 段自动挂代理（探不通回落直连）。Gitee 端直连、不需要令牌（`gitee-token.json` 只被 `dev-support/gitee-release.py` 用于发 Release）。

```bash
powershell -NoProfile -ExecutionPolicy Bypass -File dev-support/push-all.ps1 -Branch <分支名>
# -All 三支 / -Tags / -GiteeOnly / -DryRun / -NoProxy
```

**判定成功的读数**（20261025 实测 `-Branch t-sql-insight`，exit 0）：日志里 GitHub 行显示 `git -c credential.helper= push https://x-access-token:***@github.com/...`——出现 `x-access-token:***` 且没有 GCM 弹窗，才算走了令牌通路；若看到裸 `git push github`，就是又滑回 GUI 凭据了。

**⚠️ 20261106 复发（第二次）**：v2026.11.6-beta.1 发行轮我又用裸 `git push github master` 推了三次，用户被逼着在 GUI 上点确认。**根因不是不知道，是没在推之前查这条记忆**。同轮还犯了变体错误：调 GitHub API 时用 `git credential fill` 取令牌（同样会问 GCM），正确做法是直接读 `.local/github-token.json` 的 `github_personal_access_token`。

已固化为硬约束：仓库根 `AGENTS.md` 第 10 条（禁裸 `git push github`，正路 `push-all.ps1`，API 令牌读文件不读 credential helper，判定读数看 `x-access-token:***@` 且无弹窗）。**推 GitHub 或调 GitHub API 之前先读该条**。

手工推时若要等价效果，用 `git -c credential.helper= push https://x-access-token:<token>@github.com/SongRenShuo/....git <ref>`（令牌从 `.local/github-token.json` 读入变量，别写进命令行历史）。

## GitHub 拉取必须配代理（20261024 用户报障，已修）

**现象**：`git fetch github` 超时（`curl` 直连 GitHub `http_code=000`，15s 超时；走 `127.0.0.1:7890` 同一 URL 返回 200 / 0.56s）。仓内 `git config` 里**一条代理都没有**（global 与 local 均无 `http.proxy`），而 `dev-support/push-all.ps1` 是靠命令行 `-c http.proxy=...` 临时挂代理的——所以**推送脚本能通、日常 `git fetch/pull github` 不通**，这个剪刀差就是根因。

**修法（按域名限定，不用全局 `http.proxy`）**：

```
git config --global http.https://github.com.proxy http://127.0.0.1:7890
```

好处：只拦 GitHub，Gitee 仍直连（Gitee 直连本就正常，全局代理反而拖慢）；`https://github.com` 这个 URL-scope 的 key 对 `git fetch/pull/push/ls-remote` 全生效，也覆盖 `https://SongRenShuo@github.com/...` 这种带用户名形态。三个工作树共用同一 `.git`（`mybatis-plus-sql-visualizer-dev`、`-kotlin-to-java` 都是 `worktrees/`），故一次配置三处同时生效。

**验证读数**：`git ls-remote --heads github` 返回 dev / feature/kotlin-to-java / master 三支、exit 0；`git fetch github --prune` 拉下 `github/dev`、`github/feature/kotlin-to-java`、exit 0；`git ls-remote --heads origin`（Gitee）仍 exit 0，未被代理影响。

**排障要点**：验代理要「端口在听」+「实探可用」两步（`netstat` 见 7890 LISTENING 只说明进程在；`curl -x` 实探才算）；`GIT_TERMINAL_PROMPT=0` 可避免 GCM 弹窗卡死；用 `git -c credential.helper= ls-remote` 绕过凭据管理器做纯连通性测试。

## 社区 PR 无邮件提醒＝镜像仓没被 watch（20261026 定案）

用户报「收到 PR 没收到邮件」。用 `.local/github-token.json` 的 token 直查 API，根因是**账号根本没订阅任何仓库**，不是邮件系统故障：

- `GET /repos/SongRenShuo/mybatis-plus-sql-visualizer/subscription` → **404**（官方文档口径：404 = 未订阅该仓）
- `GET /user/subscriptions` → **0 个**（20 个自有仓，一个 watch 都没有）
- `GET /notifications?all=true` → 全量 5 条全来自别的仓，**本仓 0 条** ⇒ 通知压根没生成，所以「邮件没收到、站内也没有」是同一件事，不是投递失败
- 两笔 PR（#2 2026-10-22 / #3 2026-10-25，作者 **JayF211**，均从对方 fork 提入 `dev`、已由用户合并）body/评论里 **0 处 @SongRenShuo**、0 评论 0 review ⇒ 也不构成「participating」触发

GitHub 规则：只有**你 watch 的仓**或**你参与过的会话**才发通知；**仓库属你自己 ≠ 自动订阅新 PR**。
修法＝仓页 Watch → **All Activity**（`Participating and @mentions` 对别人提的 PR 不生效），或 `PUT /repos/{o}/{r}/subscription` body `{"subscribed":true,"ignored":false}`；另需确认 Settings → Emails 主邮箱已验证、Settings → Notifications 里 Watching 的 Email 未改成 Web only。已合并的旧 PR 不会补发邮件。

**API 侧取证边界**：该 token scope 只有 `gist, repo, workflow`，**缺 `user:email`**，`GET /user/emails` 恒 404，所以「邮箱是否已验证 / 通知邮箱设置」这两项无法用 API 判定，只能让用户看界面；`/user` 的 `email` 与 `notification_email` 均为 null 也不足以定性（公开邮箱为空是常态）。

**「Automatically watch repositories」开关已不存在（20261026 用户照做找不到后订正）**：GitHub 于 **2025-05-22** 下线了「自动 watch 仓库与 team」（官方 changelog：`github.blog/changelog/2025-05-22-sunset-of-automatic-watching-of-repositories-and-teams/`，存量订阅保留、不再新建，官方称仅约 0.05% 用户开启过）。故该选项在任何设置页都找不到，**别再让用户去 Notifications 页翻**；后果是新建/自有仓库默认一律未订阅，每个想收通知的仓都要手工 Watch 一次。

**用户 Settings → Notifications 截图已排除的项**：Watching 一行是 `Notify me: on GitHub, Email`（邮件通道开着）、`Participating` 同为 GitHub+Email、`Default notifications email = 3064597532@qq.com`、`Customize email updates = Reviews, Pushes, Comments`。所以缺的只有「订阅」一环，与邮件设置无关；剩下唯一没法用 API 看的是左侧 Emails 页主邮箱是否 verified。

**二级排查点（订阅修好后仍无邮件时先查这里）**：QQ 邮箱常把 GitHub 通知归到广告/垃圾邮件，需搜 `notifications@github.com` 找历史堆积并加白名单。

复用判据：用户报「GitHub 某事件没通知我」时，先按 `subscription`→`/user/subscriptions`→`/notifications?all=true` 三步定位是「没生成」还是「生成了但没投递」，再谈邮箱设置。
