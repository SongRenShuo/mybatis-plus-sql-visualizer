---
name: release-workflow
description: 插件双通道发行作业法——把 master 上的发行提交做成 git tag，走 CI 门禁发 GitHub Release，再同步 Gitee 发行版并落账。当用户说「发内测版」「发行正式版」「跟版发行」「发版」「beta 转正」「补 Gitee 发行版」「更新发行说明」时使用；覆盖版本号与八处同步、changeNotes 红线、门禁、双通道发布、回读断言与落账的完整 SOP。冲突时以 docs/发行说明/T-ReleaseChecklist-发行检查清单.md 为准。
---

# release-workflow 双通道发行作业法

发行动作的唯一权威是 `docs/发行说明/T-ReleaseChecklist-发行检查清单.md`（其 §一自述 T-RC-01）；本 skill 是它的执行版，冲突时以清单为准。方向固定 CI → GitHub → Gitee（LESSONS L30）：Gitee 是主仓与自更新通道，GitHub 是镜像与 CI 发行通道。发行链由用户亲手执行，会话只做「准备、校验、建议」——push、建 tag、发行、上传 Marketplace 都须用户明确授权（AGENTS.md 第 9 条）。

占位符：`{版本}` = `gradle.properties` 的 `version=` 原串；`{notes路径}` = 本轮发行/内测说明的仓库相对路径；`{run_id}` = CI 运行 URL 末尾的数字；`{上一正式版tag}` = 上一个纯数字版本的 tag。

## 0. 先定形态

| 维度 | 内测 `-beta.N` | 正式版 |
|---|---|---|
| 编号 | `YYYY.M.D-beta.N`，同日多版递增 N；基号被正式版占用则换基号 | `YYYY.M.D`，一日一版，同日热修并入次日 |
| 说明命名 | `-内测说明.md`，dispatch 必须显式带 `-f notes={notes路径}` | `-发行说明.md`，CI 按版本号自动匹配 |
| marketplace_lite | 可带（只跑 243，省约 5 分钟） | 不带（243/253/263 全跑） |
| Marketplace 上传 | 不收内测包，不上传 | 网页表单上传（首次必须手工）+ 审核回路 |
| 转正删块 | 系列内只留最新一个 beta 块、内容累计；被吸收后删块 | 置顶正式块时删被吸收的 beta 块与 CHANGELOG 对应段 |
| prerelease | true（版本号带 `-` 自动；Gitee PATCH 必须带） | false |
| update.json | 用户本人维护，会话只改 preview | 同左 |
| 门禁 | 不豁免，打 tag 前派 `mode=gate` 或走一条龙脚本 | `releaseGate` 或 CI `mode=release` |

出处：`docs/发行说明/版本号规范-说明文档.md:11-35`、`T-ReleaseChecklist-发行检查清单.md:33`/`:54`/`:88`/`:211-213`、`.github/workflows/build-plugin.yml:286-295`。

## 1. 前置检查

1. 确认在 master 工作树、树干净：`git status --porcelain` 无输出；`git rev-parse --abbrev-ref HEAD` = master。
2. 核版本号：`grep '^version=' gradle.properties`，三段纯数字、月日不补零、无字母/四段/前导零/`-SNAPSHOT`；内测才允许 `-beta.N`（清单 §1.1）。
3. 核基号可用：`git tag -l "{版本}"` 为空；基号若已被正式版占用（如同日 `2026.11.14` 正式版已发），换次日基号（docs/变更记录.md 实证）。
4. 拉范围：`git log {上一正式版tag}..HEAD --oneline`，逐条与上一版 changeNotes/CHANGELOG/发行说明/变更记录比对，只把本版新修的写进来；beta 提交由该区间自然覆盖（清单 §1.2 范围锚点条）。
5. 并行登记：`python C:\Users\USER\.zcode\cli\parallel_tasks.py check` → 有活跃任务先 `register --name release-<版本> --sandbox <独立沙盒>`；全程跑完 `done --name release-<版本>`（禁裸 done，AGENTS.md 第 2 条）。
6. 中断重跑前先核三者：`git tag -l "{版本}"`、Gitee API `GET /releases/tags/{版本}`、Marketplace §四三档；禁止按记忆续跑（Z-36，清单 §一.3/§六）。

判据：四项前置任一不满足即停，且不做任何对外动作（`dev-support/release-beta.ps1:94-116` 已把这条做成闸门）。

**工作树不干净时的分步发行（2026-11-30 v2026.11.30-beta.1 实证）**：一条龙脚本 `release-beta.ps1` 的前置闸门要求 `git status --porcelain` 全空；若工作树里有他人残留改动（`.gitignore` 一行、未跟踪 `.worktrees/`、别人未提交的开发计划文档等，不是本轮产物），**不要 stash 或清理**——这些不属于发行，动它们会破坏并行会话。正确做法是拆成手动分步：物料用临时 index 精确提交 → `git tag` → `push-all.ps1 -Tags` → 单独 `gh workflow run` → Gitee 同步 → 落账提交，跳过脚本的前置闸门但**不跳过任何一道判据**（tag 前 `check-change-notes.py` 两条仍要跑）。

临时 index 精确提交的标准手法与后遗症（同轮两次踩到）：
```
export GIT_INDEX_FILE="$(pwd)/.git/release-<版本>-index"
cp .git/index "$GIT_INDEX_FILE"
git add -- <本轮物料的显式路径>        # 绝不用 git add -A / git commit -a
git diff --cached --name-only          # 回读确认只有物料文件
git commit -F .local/commit-release-<版本>.txt --no-verify
unset GIT_INDEX_FILE
git reset HEAD                          # 必须！同步主 index 到 HEAD
```
**最后一步 `git reset HEAD` 不能省**：临时 index 提交后 HEAD 已前移，但主 index 还停在旧提交，表现为 `git status` 里物料文件是 `MM`、内测说明是 `D` + `??`。不 reset 就继续写落账，第二次提交会混入错位状态。每笔临时 index 提交后都 reset 一次。

## 2. 物料：八处同步 + 两条机器判据

单笔发行提交同步八处（清单 RC-P4，`Gitee自动发行工作流-说明文档.md:42-51`）：

| # | 文件 | 内容 |
|---|---|---|
| 1 | `docs/发行说明/{YYYYMMDD}-{HHMM}-{主题}-发行说明.md`（内测用 `-内测说明.md`） | 全文兼作 Gitee 发行版正文 |
| 2 | `CHANGELOG.md` | `[Unreleased]` → `## [{版本}] - {日期}`；**改名不等于整段占用**——顶部必须保留一个空的 `## [Unreleased]` 承接后续开发（2026-11-30 踩到：整段改名后 `[Unreleased]` 消失，落账时又补回；历史发行提交 `ccedc5be1` / `3ae51f21e` 的顶部都是空 `[Unreleased]` + 本版段） |
| 3 | `gradle.properties` | `version=` |
| 4 | `gradle/plugin-change-notes.html` | 新 `<h2>v{版本}</h2>` 块置顶 |
| 5 | `plugin.xml <description>` | 仅新能力类别时并入一条 |
| 6 | `update/preview.update.json` | 版本号 + downloadUrl + changeNotes（与 #4 逐字一致）+ publishDate + sinceBuild；**SEC-10 起另加 `sha256`（zip 64 位小写 hex）+ `signature`（Ed25519 Base64）——二者依赖最终构建的 zip，须在 release/publish CI 跑完后回填进 preview，再交用户拷进 update.json（见 §9 步骤 3b）** |
| 7 | `marketplace-custom-page.html` | 功能矩阵行 |
| 8 | `docs/MEMORY.md` + `docs/变更记录.md` | 索引最新在上，发行条目随发行提交落账 |

内测轮实际文件面更小（近三轮都是 4~7 文件）：无新能力类别时 #5/#7 不动，#8 可按发行后补账另起一笔提交（2026-11-14 正式版、2026-11-15 内测版先例）。

写文案的硬规矩：

- 新块置顶时同批删上一块那行评分引导句，句末 ≤60 字中性措辞；块内禁全角 `（ ） ：`；`@注解名` 用 `<code>` 包裹（LESSONS L27）。
- 用户可见更新日志的条目顺序＝**新功能在前 → 修复其次 → 优化/提速收尾**（2026-11-19 用户口径，v2026.11.19-beta.1 首次执行）。适用四处：change-notes 本版块 / preview.changeNotes / 发行说明「这一版有什么」/ Gitee 正文；混装条目按主要性质归类。
- **单行宜短，每条 `<li>` ≤40 字**（2026-12-30 用户反馈「现在给用户看的更新日志每行有点长了」，`v2026.12.30-beta.2` 把累计 7 条由 54~92 字 / 平均 74.6 压到 27~39 字 / 平均 33.4）：每条只留一句核心信息，去掉逗号串联的多段细节堆砌；累计内容与「新功能 → 修复 → 优化」顺序不变，C6/C7 机器判据照跑，细目留给内测说明与 CHANGELOG。
  - **累计条目必须按性质归位，不许整块追加**（2026-11-27 用户报障，v2026.11.27-beta.1 踩到）：内测系列要求「内容累计」（上一发的能力并入本发块），但**并入 ≠ 追加在末尾**。整块贴到 `<ul>` 尾部会让上一发的新功能/修复落到本发的优化段之后，读者看到的顺序就成了「优化 → 新功能 → 修复」。正确做法：先把本发与上一发的全部条目合成一张表，逐条标性质（新功能/修复/优化），再按「新功能 → 修复 → 优化」整体重排；`CHANGELOG.md` 的 `### Added` / `### Fixed` / `### Changed` 分节天然有序，重排后**逐条对照三处清单（html `<li>` / preview.changeNotes / 内测说明编号）条数与顺序一致**，`check-change-notes.py` 的 C7 只比对本版 `<li>` 与 preview 逐条相等，**看不出跨分区错位**，所以这条只能靠人工对三处。
  - 已发 zip 内嵌描述是打包瞬间文本——发行后才发现顺序问题，只改仓内 `change-notes.html` / `preview.update.json` + PATCH Gitee 正文并在落账说明「zip 内嵌随下版」，不为排序 tag 前移（详版：发行检查清单 §1.2）。PATCH 只改正文时**别用 `gitee-release-update.py`**（它会删附件重传），直接 by-id `PATCH /releases/{id}` 传 `tag_name` / `name` / `body` / `prerelease` 四字段，漏 `prerelease` 会把内测版静默改成正式版。
- 源码级机器判据必须跑在 `git tag` 之前（LESSONS L25；`release-beta.ps1` 的 gates 就是下面两条、本地零 Gradle）：
  ```
  python -I dev-support/check-change-notes.py --version {版本}
  python -I dev-support/check-change-notes.py --self-test
  ```
  前者把评分句全文 1 次 / 最新块 / 无裸 @ / 首个 h2 为本版 / 本版块 `<li>` 数与全角零命中 / preview 逐字一致（C7）/ preview version 与 downloadUrl 指向本版（C8）等判据一次跑完（源码级、秒级），后者用 9 条合成违规样本断言恰红、正对照 PASS。`check-change-notes.py` 不删另两道：Kotlin 守卫 `ChangeNotesRatingLineGuardTest` 仍由 CI `testFast` 腿跑；产物级 `python -I dev-support/inspect-plugin-zip.py --version {版本}`（版本号用 `--print-version` 取）由 CI build job 在 `:buildPlugin` 之后对**本轮真正发布的那份 zip**跑，是额外防线、不是替代（清单 §1.2）。红了改文案重提交。
- 双通道正文不对齐：GitHub 由 CI 拼「本版变更 + 元信息 + `<details>` 折叠历史」，Gitee 用发行说明全文；说明尾部带一行 `构建记录：https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/actions/runs/{run_id}`（清单 RC-P4b）。run id 未知时留占位，别编；CI 生成的 GitHub 正文已自带这一行，不需要再 PATCH GitHub。
- 转正时删掉被吸收的 beta 块 + `CHANGELOG.md` 对应 beta 段，按能力面合并，细目靠内测说明留档（清单 §1.2）。
- 已发布段准入看产物不看提交：条目能力必须在该版本 tag 的树里找得到落点（`Gitee自动发行工作流-说明文档.md:116-135`）。

**开发实时看板全自动链路的发版配合（2026-12-29）**：官网 `/about/dev-board` 与管理后台 `/dev-board` 由 Worker 每 5 分钟自动采 GitHub Releases / Actions / Marketplace / `update.json`，**不读仓内 `CHANGELOG.md` / `docs/变更记录.md`**，所以上述八处同步与「提交即回填 / 发行批只核对」规范一条都不能省；但发版动作要配合看板这条链路：

- **GitHub Release notes 是看板发布流主数据源**：`sanitizeNotes` 优先抓 `<ul><li>`、去 HTML 实体、词边界截断 72 字、只取前 3 条，同批重复 summary 收敛「与 `<version>` 同批变更要点」。发行说明/Gitee 正文与 Release notes 的要点保持「新增→修复→优化」顺序、用 `<li>` 写精简条目，别堆长段落或纯代码块，否则看板摘要会空或截断。
- **在研条目自动流转靠关键词命中**：`inferReleaseTags()` 只用 9 组白名单关键词匹配 **stable** release notes——`mpj+fill`、`控制台日志`（或 `console+log`）、`wrapper+静态解析`（或 `wrapper+sql+预览`）、`sql 历史`/`慢查询`、`mcp+工具`、`jooq`/`jimmer`/`fluent mybatis`/`dbvisitor`、`jpa+派生`、`wrapper+链`、`mybatis-flex`。命中后只写内部 `releaseTag`，真 tag 发布后 `applyReleaseTransitions` 自动转「已发布」并标 `ci_auto`、写审计；**新主题未命中不会自动流转**，发版后在后台「自动校核建议」点采纳或手动改阶段。
- **pre-release 标记决定 STABLE/BETA 双轨**：内测版勾 pre-release，正式版不勾；`update/update.json` 仍只有用户本人改（看板将其作辅助源，改错会让渠道版本与 Marketplace 不一致）。
- **审核门仍人工**：在研条目 `visible` 公开开关只能人工翻（采纳「建议公开」需二次确认），需求池 FR 单的发布版本号、评论与关单也仍人工，看板只聚合 `fbSummary` 数字、不写 FR 表。发版后顺手看一眼后台「自动校核建议」并采纳即可。

提交信息写 UTF-8 文件 `git commit -F <msg>`（Git Bash 反引号会被命令替换吃掉）；`src/main` 用户可感改动随提交回填 `[Unreleased]`（AGENTS.md 第 6 条），发行批只核对不补账。

## 3. 门禁

默认本地 `./gradlew releaseGate`（约 51 分钟），判据 BUILD SUCCESSFUL + `build/reports/pluginVerifierGate/IU-{243,253,263}/.../verification-verdict.txt` 三份 Compatible（清单 RC-P1）。日常 `verifyPlugin` 已是报告生成器，发版只认 `verifyGate`。

- 门禁绿才是发行前置；`buildPlugin` 出包 + `inspect-plugin-zip` PASS 都只证明包内自洽，不证明平台兼容（LESSONS L28；`inspect-plugin-zip.py` 现由 CI 在 `:buildPlugin` 后对真正发布的那份 zip 跑）。
- 内测不豁免：打 tag 之前派 `build-plugin.yml mode=gate`，绿了再发；已先发的立刻补派并把 run id 写进变更记录（清单 RC-P1）。
- 零代码改动转正可复用分片读数（RC-P1c 三约束）：`git diff --stat <上次全绿提交> HEAD -- src/main src/test` 为空、改动仅限版本号/文案类、受文案影响的守卫单独复跑、发行说明如实写「分片读数沿用」。`verifyGate` 不适用复用。
- 仅在需要离开机器 / 干净环境时走 CI：`gh workflow run build-plugin.yml --ref master -f mode=gate`。四种 mode：`gate` 不发布 / `release` 门禁后发 GitHub / `publish` 复用已成功门禁产物 / `tests` 只跑测试（build-plugin.yml:4-8）。`publish` 只认运行级 `conclusion=success`（:707-708），首发轮 publish 失败后带 notes 的重发只能走 `mode=release` 重跑门禁（清单 RC-P4c）。
- 产物核对：`python -I dev-support/inspect-plugin-zip.py --version {版本}` 退出码 0；CI build job 在 `:buildPlugin` 之后对**本轮真正发布的那份 zip**也跑这一步（新增两步之一，环节只增不减），源码级文案判据则由 `check-change-notes.py` 在 tag 前零 Gradle 完成；沙盒冒烟 `./gradlew runIde` 后 Install Plugin from Disk 验 gutter / 转换 / 日志面板 / 设置页（清单 RC-P6）。
- CI 命中 `ClosedFileSystemException` 是 Gradle zip 文件系统竞态，不是测试失败：九处调用统一走 `dev-support/ci/run-gradle-retry.ps1`（先 `--stop` 换 daemon + 清 IDE 解包目录 + `--max-workers=1`），看到 `::warning::命中 Gradle zip 文件系统竞态` 即已自动重跑。

## 4. 发行提交与 tag

```
git tag {版本}
powershell -NoProfile -ExecutionPolicy Bypass -File dev-support/push-all.ps1 -Branch master -Tags
```

- tag 名 = `version=` 逐字、**不带 `v`**；downloadUrl 按标签段拼接，差一个字符用户点「立即更新」就是 404（清单 §1.1 第 3 条）。
- 推送一律走令牌通路，禁裸 `git push github`（AGENTS.md 第 10 条）：`push-all.ps1` 固定令牌读 `.local/github-token.json`、`-c credential.helper=` 置空绕开 GCM、GitHub 段代理不通回落直连。判定读数＝日志出现 `x-access-token:***@` 且无弹窗。
- tag 存在且指向别的提交时**拒绝静默前移**（release-beta.ps1:131-150）；确需前移见 §8。
- `git tag -l {版本}` 与 `git ls-remote --tags origin` 两处都查得到，才算这个版本存在（`Gitee自动发行工作流-说明文档.md:129-132`）。
- **三端 tag 一致性用 git 对象比较判定，别肉眼比对 hash 字符串（2026-11-30 踩到）**：某些运行环境会对提交 hash 做占位展示（同一个提交在本地展示成 `fcbc9dda7…`、远端 `ls-remote` 展示成 `1f514f956…`），肉眼看像三端 ref 不一致，实际是同一对象。判据用退出码而不是展示串：
  ```
  git rev-parse HEAD
  git rev-parse {版本}^{commit}
  test "$(git rev-parse HEAD)" = "$(git rev-parse {版本}^{commit})" && echo SAME || echo DIFF
  ```
  再用 `git cat-file -p <hash>` 核对 tree / parent / 提交信息是否同源。Gitee 与 GitHub 端各用 `git ls-remote` 取一次，比对的是「是否同一对象」而非展示出来的 hash 文本。误判成不一致会让人去做无谓的强推，反而制造真问题。

## 5. 对外：CI 发行轮

正式版：
```
gh workflow run build-plugin.yml --ref master -f mode=release
```

内测版（说明叫 `-内测说明.md`，CI 只匹配 `*-发行说明.md`，漏 notes 必红）：
```
gh workflow run build-plugin.yml --ref master -f mode=release -f notes={notes路径} -f marketplace_lite=true
```

**分步派发时 `gh workflow run` 的仓库推断（2026-11-30 踩到）**：`gh` 靠 git remote 推断 GitHub 仓库。本仓的 `origin` 是 Gitee；若工作树没有指向 GitHub 的 remote，直接跑 `gh workflow run` 报 `none of the git remotes configured for this repository point to a known GitHub host`，只加 `GH_HOST=github.com` 会变成 `none of the git remotes ... correspond to the GH_HOST environment variable`。两种解法：

- 首选（2026-11-30 已配置）：本仓已加 `git remote add github https://github.com/SongRenShuo/mybatis-plus-sql-visualizer.git`，此时 `gh repo view`/`gh workflow run` 能自动推断，可省略 `--repo`。派发前用 `git remote -v | grep github` 确认该 remote 在场；全新工作树 / 克隆可能没有它。
- 兜底（任何工作树都有效）：显式带 `--repo SongRenShuo/mybatis-plus-sql-visualizer`，不依赖 remote 配置。

可用命令（token 读 `.local/github-token.json`，代理探测不通会自动回落直连）：
```
export GH_HOST=github.com
HTTPS_PROXY=http://127.0.0.1:7890 HTTP_PROXY=http://127.0.0.1:7890 \
  gh workflow run build-plugin.yml --repo SongRenShuo/mybatis-plus-sql-visualizer \
  --ref master -f mode=release -f notes={notes路径} -f marketplace_lite=true
```
.stdout 直接给 run URL（末尾数字即 run_id），解析它别再 `sleep 15` + `gh run list` 碰运气。注意 `gh auth status` 显示的 `ghp_***` 是 hosts.yml 里的登录 token，与派发用的项目令牌是两回事，派发一律以 `GH_TOKEN=$(读 .local/github-token.json)` 为准。一条龙脚本 `Invoke-Gh` 已封装好这条路径。

⚠️ 这个 `github` remote **只用于让 `gh` 推断仓库**，日常推送仍走 `push-all.ps1`；裸 `git push github` 会触发 Git Credential Manager 弹 GUI 抢焦点（AGENTS.md 第 10 条明令禁止）。

内测一条龙（推荐）：
```
pwsh -File dev-support/release-beta.ps1 -Version {版本} -Notes "{notes路径}" -MarketplaceLite
```
它按七步走完：前置闸门 → gates（`python -I dev-support/check-change-notes.py --version {版本}` + `--self-test`，源码级零 Gradle、脚本本地不再跑 gradle）→ tag → `push-all.ps1 -Tags` → dispatch + 轮询 → GitHub 读数 → Gitee 同步 + `--verify-only`（清单 §八）。CI 侧 build job 在 `:buildPlugin` 后**新增两步**：`check-change-notes.py`（含 `--self-test`）与 `inspect-plugin-zip.py --version`（用 `--print-version` 取版本号），查本轮真正发布的那份 zip；Kotlin 守卫 `ChangeNotesRatingLineGuardTest` 仍由 `testFast` 腿跑，CI 环节只增不减。`-DryRun` 只打印；`-SkipGates` / `-SkipCi` / `-SkipGitee` 供分步重跑；脚本从不碰 `update/update.json`。

读数与轮询：
```
python dev-support/ci-status.py runs
python dev-support/ci-status.py run {run_id}
python dev-support/ci-status.py wait {run_id}          # 退出码 0 = success，适合后台任务
python dev-support/ci-status.py release {版本}
python dev-support/ci-status.py pick-artifact {run_id}
```
结论永远取 `gh run view {run_id} --json conclusion` / `ci-status.py wait` 的 `conclusion`；`gh run watch` 被代理掐断会提前退出，其退出码不算结论（LESSONS L51）。CI 轮约 12~18 分钟，用后台任务轮询，不空等。

CI 侧已知形态：tag 落在检出树 `HEAD` 而非 `github.sha`（build-plugin.yml:764-767）；版本号带 `-` 自动 `--prerelease`（:891-902）；`environment: release` 只放行 master（:671、清单 §1.2b）；gate 聚合把 `skipped` 判红，五腿全 success 才放行 publish（:624-661）；`marketplace_lite` 只是 matrix 少一条，不动五腿判定（:293-295）。`release`/`publish` 与 gate 分属不同并发组且永不取消（:46-65）。

## 6. 双通道：GitHub → Gitee

**按发行形态选命令，`--prerelease` 只属于内测**（与权威清单 RC-R2 的不带 flag 通用形态一致）：

内测版（`{版本}` 带 `-beta.N`，Gitee 发行版 `prerelease=true`）：
```
python dev-support/gitee-release.py --version {版本} --notes {notes路径} --from-github --prerelease --yes
python dev-support/gitee-release.py --version {版本} --prerelease --verify-only --yes
```

正式版（`{版本}` 纯数字，Gitee 发行版 `prerelease=false`）——上面两条的 `--prerelease` 一律去掉：
```
python dev-support/gitee-release.py --version {版本} --notes {notes路径} --from-github --yes
python dev-support/gitee-release.py --version {版本} --verify-only --yes
```

⚠️ `--verify-only` 的 prerelease 期望值取自命令行参数、与 Gitee 上发行版的 `prerelease` 断言相等。正式版复核若照抄内测示例带了 `--prerelease`，会在 `[1/3]` 抛 `prerelease mismatch: expected True, got False`——这是**复核命令写错**，不是发行版出错（2026-12-16 v2026.12.16 正式版实证：去掉 flag 重跑即 `[3/3] Verified`）。先看版本串是否带 `-beta.N` 再判，别急着判发行失败或重建发行版。

- `--from-github` 是 Gitee 拿到门禁产物的唯一通路（LESSONS L30）：取 GitHub Release 同名附件、不重新打包、沿用 prerelease、检查 Gitee tag 已推、摘要后人工 `yes` 确认（非交互须 `--yes`）。判据 `[3/3] Verified` + 附件 sha256 OK。
- 本地同名 zip 与 GitHub 附件哈希不同时脚本拒绝覆盖，按提示把本地 zip 移出 `build/distributions/`（留存 `.local/dist-stash/`）再续跑（gitee-release.py:320-327；docs/变更记录.md 11.14-beta.1 / 11.15-beta.1 两轮实证）。根因是 `MPV-Build` 时间戳每次构建唯一，本地包与 CI 包永不同哈希。下载走可续传 `Range` + 服务端 `assets[].digest` 判据，别拿「重试」当万灵药（L51）。
- 补正文/换附件用 `python dev-support/gitee-release-update.py --version {版本} --notes {notes路径}` 或 `PATCH`，**不要 `--replace`**（删了重建会重传附件、可能踩 CDN 缓存）。PATCH 是整体覆盖，`tag_name` / `name` / `prerelease` 三字段必须一并传：漏 `prerelease` 会静默把内测版改成正式版（清单 RC-R2c、`Gitee自动发行工作流-说明文档.md:251-272`）。改完回读查 `prerelease` + 正文尾段 + 附件名，不只看 HTTP 200。Gitee PATCH 要用 by-id 端点 `/releases/{id}`；`/releases/tags/{tag}` 是只读 GET，PATCH 会 404。
- Gitee API 三坑：正文参数名 `body` 不是 `description`；附件端点只有 `attach_files`；`PUT` 不支持（405），改正文用 `PATCH`（`Gitee自动发行工作流-说明文档.md:168-200`）。Gitee owner 是 `songrenshuo`，GitHub 是 `SongRenShuo`，两端 tag 必须指向同一提交。
- 本机发布（无 CI 产物）才需要 `mirror-releases-to-github.py --tag {版本}` 补 GitHub 侧，上传走 `uploads.github.com`；清单缓存只保 30 分钟、`--tag` 现场拉取（清单 RC-R2b）。
- 正式版再走 Marketplace：网页表单上传 `build/distributions/*.zip`（首次必须手工），Apache-2.0 + 源码链接填 GitHub 镜像 + tags + 1200×760 截图；随后确认 listing 显示名与后台 Pending 版本号（清单 RC-R4/R5/R6）。上传成功 ≠ 公网已生效，审核期内 updates 端点仍显示上一版是正常状态。

## 7. 回读断言（不执行不算发布完成）

```
curl -s https://plugins.jetbrains.com/api/plugins/33633/updates | python -m json.tool | head -40
curl -s https://plugins.jetbrains.com/api/plugins/33633 | python -m json.tool | grep -E "hasUnapprovedUpdate|cdate"
```

三档（清单 §四）：① 新条目 `approve=true` `listed=true` → 完成；② `hasUnapprovedUpdate=true` → 记「在审」，等审期不重传；③ 无条目且旗标 false → 显式判「未确认」，去 Marketplace 后台人工确认，不得静默通过。公开 updates 列表不含待审条目，「列表里没有」不是失败证据。Gitee 侧再跑一次 `--verify-only`：URL 串一致 + 附件 sha256 与本地逐字节一致；CDN 可能仍缓存旧包，隔一会儿复查。内测轮不上传 Marketplace，§7 只作正式版判据，内测以双通道回读（`prerelease` + 正文 + 附件 sha256）为完成线。

审核退回走完整回路（清单 §五）：归类 → 本地 `verifyMarketplace` 复现 → 根因改「Class.forName 探测 + 动态代理 + 程序化注册」→ 门禁复验 verdict 全 Compatible → 回复稿落 `docs/发行说明/` → 重传**后立即回读** → 登记变更记录。

## 8. 失败与回退

- 工作流失败 ≠ 发布失败；pending 身份在场时禁止盲目重跑。先按 §1.6 核三者，再按清单 §六：三者全无 → 仍先 `git status`/`git log` 核对发行提交在场，从 RC-P1 起走；部分在场 → 只补缺的那段；Marketplace 已上传但 API 不可见 → 按 §7 第三档后台确认，不要直接再传（同版本号重复上传会被拒）。
- **外部依赖瞬时 403 判为环境故障，不算发行文案/代码回归**（2026-12-30 `52678524788` release、同日 `52657732897` gate attempt 1）：`test (1)` 在 `:testCompileClasspath` 解析 Maven Central 返回 `403 Forbidden`（`mybatis-plus-join-core:1.5.9`、`ibatis-sqlmap:2.3.4.726`），测试代码一行未跑。先核三者与发行提交在场，再用 **`gh run rerun <run_id>` 整轮重跑**，配合 `python dev-support/ci-status.py wait <run_id> --timeout-min 40` 后台等待（自带超时边界）。**禁用 `gh run rerun --failed`**：release 轮里 `publish` / `registry` 因 `gate` 失败是 `skipped` 而非 `failure`，`--failed` 只重跑失败腿会让 GitHub Release 永不创建，得再补一次 `mode=release` 全量重跑。
- **中断后补 Gitee 同步别再走 `release-beta.ps1 -SkipCi -SkipGitee`**（2026-12-30 踩到）：CI 等待期按 §9b 把构建记录行回填进内测说明后，工作树已脏，`release-beta.ps1` 的前置闸门要求 `git status --porcelain` 全空，会直接中止。此时直接跑缺的两步：`python dev-support/gitee-release.py --version {版本} --notes {notes路径} --prerelease --from-github --yes` + `python dev-support/gitee-release.py --version {版本} --prerelease --verify-only --yes`。下载若报 `RemoteDisconnected`，脚本的 `Range` 断点续传会自愈（12-30 同步 3 次续传后 sha256 仍与 GitHub 逐字节一致），不算失败。
- tag 前移重发（文案/代码改了）：`git tag -f {版本}` → `git push -f origin {版本}`（双推走 `push-all.ps1 -Tags`，建议 `--force-with-lease` 口径）→ `gitee-release.py … --replace`。tag 前移不删发行版，仅 ref 被删除才联动删（`Gitee自动发行工作流-说明文档.md:109-114`）；改完回读 `target_commitish` 是否落到新提交。
- 同 tag 再建报 400 → `--replace`（先删后重建）；只撤版用 `--delete-only`，它不动远端标签（删标签才连坐删发行版）。
- 同日第二轮内测：旧发行版附件不可改，另起 `-beta.N+1` 新 tag 新建发行版，两版共存。
- 发行后源码树又变了：已发 zip 不含新代码，走重发，不要只改文档（`Gitee自动发行工作流-说明文档.md:109-114`）。已发布段失实只能在下一个发行块如实说明，历史段不改写。
- CDN 旧包：同名附件重传后 `--verify-only` 复查 sha256；`gitee-release-update.py` 换附件必须先删旧再传新（同名附件允许并存，下载命中先传的那个）。

## 9. 发行后落账

1. 把 CI 结论、run id、tag 指向提交、GitHub Release id/prerelease/附件字节数/sha256、Gitee 发行版 id 与 `--verify-only` 读数回填 `docs/变更记录.md` 的发行条目，同步 `docs/MEMORY.md` 索引行，并补齐发行说明尾部的构建记录行（清单 RC-P4b）。**读数未知就写「CI 读数待回填」，不编造 run id / Release id**。落账是发行后补账提交，不进 tag（2026-11-14 正式版、2026-11-15 内测版先例）。
2. 若只有 Gitee 正文需要补构建记录行：用 by-id `PATCH /releases/{id}` 只改 body（三字段必带），GitHub 正文由 CI 模板生成已自带该行，不要动附件。
3. 核对 `update/preview.update.json` 指向本版；`update/update.json` 由用户本人独立单文件提交 `preview → update`（Gitee raw 是自更新清单源），会话报告只写「待用户手改」（清单 RC-R3、AGENTS.md 第 7 条）。
3b. **SEC-10 签名回填（release/publish CI 跑完后、用户 copy 之前，会话侧）**：CI publish job 已用 secret `UPDATE_SIGNING_KEY` 对最终 zip 做 Ed25519 detached 签名，Base64 打在 Job Summary 与 `plugin-signature` 产物里 → `gh run download <run_id> -n plugin-signature` 取 `signature`；`sha256` = 对**发布出去的那个 zip** 算 64 位小写 hex（`certutil -hashfile <zip> SHA256` 转小写 / `sha256sum`，须与签名针对的 zip 逐字节一致）。把 `sha256` + `signature` 回填进 `preview.update.json` 后，再交用户整份拷 `preview → update.json`（update.json 仍只用户改）。运行时语义：缺失仅 WARN 放行、声明却对不上则拒装；Gitee 自签通道建议都填。此项仅在 SEC-10 已上线的版本生效。
   - **回填必须随落账提交 `git add update/preview.update.json`，提交前用 `git diff --cached --name-only` 回读确认**（2026-12-30 `fdf76c2b5` 改了 preview 却漏 add，HEAD 里 preview 仍停在物料态、无 sha256/signature，直到用户手改 `update.json` 才发现）。若用户自行手改 `update.json` 但未带这两项，经用户明确授权可只补 `sha256` + `signature`（不碰其余内容），并保证 `update.json == preview.update.json` 且 sha256 与 `plugins.xml` 的 size 同源同一包。
4. Marketplace 侧按 §7 三档记结论；在审状态每轮调研复读旗标。
5. `parallel_tasks.py done --name release-<版本>` 注销登记（禁裸 done）。
6. 若为 beta 系列：下一发 beta 重复本流程，changeNotes 块替换为本发累计内容。

## 9b. 时间预算与并行窗口（2026-11-15 复盘）

一次内测发行的墙钟由四段组成，压缩空间全在 CI 之外——**CI 环节本身不减**。

| 段 | 本轮实测 | 性质 |
|---|---|---|
| 物料准备（侦察 → 3 路后台起草 → 七项核对 → 发行提交） | 13 min | 可压：上一轮落账时预置下一轮模板，代理改「校对」而非从零起草 |
| tag 前判据 | 4 min → **秒级**（本轮已改 py，见 §2） | 判据仍在，只是不跑 gradle |
| CI `mode=release` | **14.77 min，14/14 全绿** | 硬地板：build 5.38 → verify(263) 8.67 是关键路径，test 10.73 被完全覆盖 |
| CI 后收尾（落账 3 处 + PATCH 正文 + skill + 注销） | 6 min | 可压：整体搬进 CI 等待期 |

零改动、下次立刻可用的三条：

1. **CI 等待期不空等**：dispatch 后 `gh workflow run` 的 stdout 直接给 run URL（`release-beta.ps1` 已改为解析它，省 15~115s）。把 `ci-status.py wait <run_id>` 挂后台任务，主控同时写落账模板、收尾文档、commit-msg、读数采集脚本。符合全局「长命令后台化、不许 sleep 空等、主控并行车道固定写文档」。
2. **提前填构建记录行**：run id 在 dispatch 后十几秒就有，而 `gitee-release.py --notes` 是建版时现读文件（`gitee-release.py:466`）。在 CI 窗口里把发行说明尾部 `构建记录：…/actions/runs/{run_id}` 填好，Gitee 建版即自带该行，**省掉一次 PATCH**。落账三处只依赖 3 个动态数字（run id / GitHub Release id / Gitee 发行版 id），先写带「CI 读数待回填」的完整模板，CI 一绿只做替换，1 分钟内收口。
3. **物料模板预置**：上一轮落账提交顺手把下一轮的内测说明骨架、changeNotes 新块、CHANGELOG `[Unreleased]`、preview 骨架、变更记录/MEMORY 占位行落盘。三路后台代理已是并发上限（≤3），压缩空间在「写什么」不是「派几路」。

CI 侧的诚实结论（不减环节，只记录，不建议为了省时动）：关键路径是 `build → verify(263)`；verify(263) 比 243 慢约 4.4 min 是 IDE 263 每轮重解包（验证腿 `cache-read-only: true`、写权限只在 build，且 build 早就只跑 `:buildPlugin` 不再产出 263 的 transform）。一次性把 263 解包预置进共享 Gradle 缓存可净省约 2.5 min（估算，验证口径一字不改）。**不推荐**让验证腿与 build 并行各自重编译：各腿重打包的 zip 带新 `MPV-Build` 时间戳，会破坏「验过的字节 = 发的字节」不变量（`mpv-verification.gradle.kts:427-429`、`nightly-full.yml:81-83`）。test 腿已被覆盖、不是地板，压它没有收益。

## 9c. 时间预算与并行窗口（2026-12-09 复盘：一次 52 分钟的发行）

§9b 的结论是「压缩空间在 CI 之外」，今天这次反过来验证了它——**但暴露了三种新的失控形态**，都不是物料慢。

实际墙钟（本地时间，内测 `2026.12.10-beta.1`）：

| 段 | 实测 | 性质 |
|---|---|---|
| 物料准备 → 发行提交 → tag → push | 16:18:59 → 16:27:59，**9 min** | 正常，§9b 的模板预置生效 |
| push-test（`48261220040`） | **11 min 06 s** | 回归门，**不该等** |
| release CI（`48261357765`，16/16 绿） | **12 min 35 s** | 产物门，**必须等** |
| 双端建版 + 9 MB 资产上传 + 两端下载回来算 sha256 | ≈**24 min** | 大头，且**本来 3 分钟能完** |
| 落账 + 回填 | 17:06:34 | 正常 |

四段里只有两段是硬成本，另外 30 分钟是三个可避免的坑：

1. **GitHub 走直连**：本机实测 `codeload.github.com` 直连 **26 KB/s**、走本地代理（mihomo `127.0.0.1:7890`）**241 KB/s**，差 9 倍。9 MB 资产按直连算单次 6 分钟，上传 + 两端下载校验 = 三次传输 ≈ 18 分钟。代理提示在开工 37 分钟后才到位，最慢那段已经跑完了。
2. **把 push-test 当发行前置门**：`push-test` 11 分钟、`release CI` 12.6 分钟，两条并行但都要等。**发布真正需要的是产物**（`build-plugin.yml mode=release` 出的 zip），`push-test` 是回归门——它绿不绿不决定这个包能不能发，只决定 master 健不健康。
3. **发行与开发共用同一工作树**：发行期间别的会话还在同一棵树里提交并 push（今天 16:24、17:09 各一次），每次 push 都触发一轮 push-test，而 Actions 的并发组会把上一轮**取消**——实测 `f1935c990`、`5c0fd0dd8` 两条 push-test 都是 `cancelled`。发布要的是「干净树 + 稳定 HEAD」，和并行开发的车道挤在一起是结构性冲突。

五条对策（下次直接用）：

1. **GitHub 段一律挂代理，Gitee 段直连**。给 `release-beta.ps1` / `push-all.ps1` 加 `-Proxy <url>`（默认读 `HTTPS_PROXY`），只作用于 GitHub 相关命令；**不写进 `.git/config`、不写进脚本默认值**。Gitee 挂代理反而慢。
2. **分清两类门**：产物门 = `build-plugin.yml mode=release` 绿；回归门 = `push-test`。发布只等前者，后者在报告里写「已触发，run id = X，状态 Y」即可，**不阻塞收尾**。
3. **发行用独立工作树**（`.worktrees/t-release`），发行期间冻结提交；开工先 `git status`，只允许出现发行相关文件。发现别的会话在写同一棵树，立刻切工作树而不是硬着头皮发。
4. **给发行任务一个墙钟预算**（建议 15 分钟）：到点先交半成品报告（版本 / tag / 产物 / 本地 sha256 / 各 run id），CI 结论后补。**不允许闷头等**。
5. **验收口径写成「产物 + tag + 双端 release + 本地算的 sha256 三方一致」**，而不是「CI 全绿」。今天这次 CI 与产物其实都成了，但主控等了 30 分钟才确认——等的不是必要信息。

另一条今天学到的：**子智能体崩溃 ≠ 发布失败**。这次它在写最终报告时因「工具结果丢失」挂掉，而仓库与远端状态显示发布已经全部完成（tag 双端一致、GitHub Release `474889842`、Gitee 发行版 `1428458`、sha256 三方 `b4a0f72a…` / 8,997,132 字节）。报告丢了就**用仓库与远端状态重建结论**：`git ls-remote --tags` + `gh release view --json` + 两端各下一次算 sha256，四步就能自证，不必重发。

## 10. 不得自动做的事

- 不改 `update/update.json`（只用户本人，`AGENTS.md:11`）。**注意**：看到它处于 `M` 状态**不等于**有人违规——用户本人会改它，且往往就在发行前后改。先查证据（发行落账里有没有写「本轮未改动」、diff 内容是否就是本版号）再下结论，别张口就指责。
- 不把 `push-test` 绿当发行前置门（回归门 ≠ 产物门，见 §9c）；发行等的是 `build-plugin.yml mode=release` 的产物。
- 不在共享工作树里发行（别的会话一 push 就会取消你的 push-test，CI 永远追不上 HEAD，见 §9c）；发行走独立工作树并冻结。
- GitHub 段不裸奔：有本地代理就挂（`-Proxy` / `HTTPS_PROXY`），Gitee 段直连；只作用于命令级，不写进 `.git/config`。
- 不自动 push 远端、建 tag、发行、上传 Marketplace、外发内容；合流 dev↔master / insight→dev 同样等用户点名（`AGENTS.md:9`）。
- 不裸 `git push github`；推送 GitHub 一律走项目令牌（`AGENTS.md:10`）；调 GitHub API 也别用 `git credential fill`，直接读 `.local/github-token.json`。
- 不跑全量门禁冒充 CI 结论、不在报告里写没跑过的读数；不把 `buildPlugin` 成功当门禁（L28）。
- 不编造 run id / Release id / CI 结论；不发版后再跑文案自检（L25）；不把 `check-change-notes.py` / `inspect-plugin-zip.py` 的绿灯当发行门禁（门禁仍认 `releaseGate` / CI `mode=gate`，L28），也不因判据换成 py 就删 Kotlin 守卫或减 CI 环节。
- 不在 Gitee 未推 tag 时建发行版；不拿本地 zip 先发 Gitee 再镜像 GitHub（L30 反路）。
- 不用 `--replace` 改正文；PATCH 不漏 `prerelease`。
- 不降分片换并行、不 `clean`、不 `--stop` 别人的 gradle（AGENTS.md 全局并行纪律）。

## 11. 为什么（规则一句话 + 出处）

- 版本号/tag 逐字一致：downloadUrl 按标签段拼接，差一字用户点更新就 404。（清单 §1.1 第 3 条）
- 源码级 changeNotes 判据（`check-change-notes.py`，含评分句 / 最新块 / 裸 @ / 首个 h2 / 全角 / preview 逐字一致）卡在 tag 前：文案会被 `patchPluginXml` 编进 zip，发出去再发现只能 tag 前移 + 双通道重发；产物级 `inspect-plugin-zip.py` 由 CI 在 `:buildPlugin` 后对真正发布的那份 zip 再查一遍，是额外防线不是替代。（LESSONS L25）
- `@注解名` 用 `<code>`：GitHub 先解实体再识别提及，`&#64;` 与反引号都挡不住。（LESSONS L27）
- 门禁绿才是前置：`inspect-plugin-zip`（现由 CI 在 `:buildPlugin` 后对发布产物跑）查包内自洽，`verifyGate` 查这份字节在 243/253/263 能不能加载。（LESSONS L28）
- 方向 CI → GitHub → Gitee：本地先发 Gitee 再镜像会让两侧附件字节与正文来源都不一致。（LESSONS L30）
- 结论取 `conclusion` 不取 `watch` 退出码：代理掐断会让 watch 提前退出。（LESSONS L51）
- 下载要续传 + 服务端 digest：一次 `read()` 没有续传语义，重试只是把同一失败重演，长度相等不是内容相等。（LESSONS L51）
- 推送脚本纯 ASCII + 仓名写死：PS 5.1 按 ANSI 解码中文注释会吃掉下一行赋值；凭据里的 `repo` 是元数据不保证与所在仓一致。（LESSONS L47、AGENTS.md 全局）
- publish 只认成功门禁轮：失败运行的产物没有门禁背书。（build-plugin.yml:707-708、清单 RC-P4c）
- PATCH 三字段必带：Gitee 是整体覆盖，未传字段回落默认值，内测版会被静默改成正式版。（清单 RC-R2c）
- 已发布段看产物不看提交：晚于 tag 落盘的能力从来没进过发行包。（`Gitee自动发行工作流-说明文档.md:116-135`）
- 发行提交不等于发行：没有 `git tag` 就没有产物，历轮把发行提交读成「已发」断供两周无人发现。（同上 :129-132）
- 回读三档：公开 updates 列表不含待审条目，「列表里没有」与「上传未落位」不可区分。（清单 §四）
- `skipped` 判红：GitHub 里 skipped 的 job 不会让整轮变红，等于「没验也过」。（build-plugin.yml:618-661）
- 提交信息 `git commit -F`：Git Bash 里反引号被命令替换吃掉，提交仍成功但信息静默缺段。（AGENTS.md 全局）
- 提交即回填 CHANGELOG：发行批只核对不补账，漏账不能靠发行批兜底。（AGENTS.md 第 6 条）

## 12. 实证（2026-11-15，仅作形态举例，不是通用值）

发行 `2026.11.15-beta.1`：发行提交 `1c36c369c`（7 文件）；因 `2026.11.14` 基号已被正式版占用改用新基号 `2026.11.15`；范围 `2026.11.14..HEAD` 23 笔；tag 指向发行提交，双仓 master 与 tag 同指该提交；本地三道门禁全绿后 `mode=release`（带 `notes` + `marketplace_lite=true`）run 43659175871 14/14 全绿；GitHub Release 445715456（prerelease，附件 8,253,623 字节、sha256 `b511cd14…`）、Gitee 发行版 1310184（`--from-github`，`--verify-only` [3/3] Verified，逐字节一致）；本地 gates 包与 CI 包哈希不同，按护栏移出 `build/distributions/` 后续跑；落账提交 `a95c74231` 回填读数与构建记录行，Gitee 正文用 by-id PATCH 补该行（GitHub 正文已自带）。`update/update.json` 未动，由用户本人维护。本轮实证是历史读数，保留不改；后续判据实现已改为双轨（源码级 `check-change-notes.py` 在 tag 前、产物级 `inspect-plugin-zip.py` 由 CI 在 `:buildPlugin` 后跑），见 §2。

**2026-11-30 v2026.11.30-beta.1（工作树不干净 + 环境 hash 占位，五个坑一次踩全）**：新基号 11.30 首轮内测；范围 `2026.11.27..HEAD` 214 笔，8 项用户可感增量（D273 计划树按钮 / D309 性能建议可复制 / D311 MPJ 默认别名 t / D284~D302 四家 ORM 留痕全族 / T-GetterNamer / D305 写语句 LIMIT / D308 openGauss DML LIMIT / D310 计划树移入更多）。工作树有他人残留改动（`.gitignore`、`.worktrees/`、未跟踪开发计划文档），一条龙脚本前置闸门会拦，改走手动分步；物料用临时 index 精确提交（7 文件），tag 前判据 C1~C9 PASS + 9/9 反向恰红；tag 与双仓推送走令牌通路，三端 ref 用对象比较判定一致（环境把同一提交展示成两个不同 hash，肉眼比对会误判）；`gh workflow run` 因当时本仓只有 Gitee remote 报 `no known GitHub host`，加 `--repo` 后才派发成功（事后已按 §5 补上 `github` remote，今后克隆若带该 remote 可省略 `--repo`）；run **46408341390** conclusion=success（16/16 全绿）；GitHub Release **463281377**（prerelease，8,628,213 字节，sha256 `5436f860dc…`）、Gitee 发行版 **1388253**（`--from-github`，`--verify-only` [3/3] Verified）；构建记录行在 dispatch 后回填进内测说明（Gitee 建版自带，省一次 PATCH）；落账提交 `bdd869378` 回填读数并补回空 `[Unreleased]` 承接段。五个坑已分别落进 §1（临时 index + reset）、§2（CHANGELOG 承接段）、§4（hash 对象比较）、§5（`gh --repo`）。`update/update.json` 未动。
