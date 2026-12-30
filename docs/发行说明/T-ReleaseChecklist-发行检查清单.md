# T-ReleaseChecklist 发行检查清单

- 任务编号：T-ReleaseChecklist（第八轮报告 §9.2 N-28；全景批次 P1-7）
- 定位：发行链由用户亲手执行，本清单是其操作底稿——每一步给动作、命令、判据，做完一项勾一项，判据不满足不得勾选。
- 性质：发行流程可靠性清单，不改产品行为。发行上传本身维持人工（首次必须网页手工），清单解决的是「靠人记」变成「靠清单＋可回读验证」。
- 唯一权威：本文件是发行动作的唯一权威清单（T-RC-01）。`Marketplace发布流程-说明文档.md` §11 的 12 条复选框与 `Gitee自动发行工作流-说明文档.md` 的八处同步清单是素材来源，执行时以本文件为准。
- 素材与依据：`docs/开发计划/20260919-0449-T-ReleaseChecklist-双通道发行动作清单化与可验证化-开发计划.md`（含 §九 增补登记：2026.9.23 第二案例、审核响应回路、hasUnapprovedUpdate 第三档语义、Z-36 runbook 纪律）；第十一轮/第十二轮调研报告 §Z-36；版本号口径见 `docs/发行说明/版本号规范-说明文档.md`。

---

## 一、硬约束（动任何步骤前先读）

### 1.1 版本号三条硬约束

| # | 约束 | 判据 |
|---|------|------|
| 1 | 三段纯数字 `{年}.{月}.{日}`，月份与日号不补前导零；禁字母、禁四段（`2026.8.13.1` 不是合法 SemVer 上架会被拒）、禁前导零（`2026.08.13` 违规）、发布版本不带 `-SNAPSHOT` 等后缀 | `gradle.properties` 的 `version=` 肉眼核对三段 |
| 2 | Marketplace 不接受同一版本号重复上传，每次更新必须升版本；一日一版，同日热修并入次日（禁同日递增后缀） | 本次版本号 > 在售最新版本号（回读 updates 端点核对，见 §四） |
| 3 | 双渠道版本号必须一致（update.json version = Marketplace 版本 = Gitee Release tag）；git tag 与 Gitee 发行版标签 = `gradle.properties` 完整版本号字符串一字不差，不带 `v` 前缀——downloadUrl 按标签段拼接，标签差一个字符用户点「立即更新」就是 404 | tag 名与 `version=` 逐字符比对 |

内测通道例外：Gitee 内测允许 `-beta.N` 后缀（`YYYY.M.D-beta.N`），上架 Marketplace 的版本必须去掉后缀。

### 1.2 changeNotes 格式红线

- `gradle/plugin-change-notes.html` 新增 `<h2>v{版本}</h2>` 块置顶：只主标题、无括号、无冒号副题。
- 末尾补一行 ≤60 字 Marketplace 评分引导（中性措辞，如「好用的话，欢迎到 Marketplace 页评分留言」，无激励、无模板评语）。
- **源码级机器判据必须跑在 `git tag` 之前**（2026-11-09 教训，见 `docs/LESSONS.md` L25）：
  1. **新块置顶的同时删掉上一块那行评分引导句**——`python -I dev-support/check-change-notes.py --version {版本}` 必须绿（源码级、零 Gradle、秒级）。该脚本把评分句全文恰好 1 次 / 落在最新块 / 剥 `<code>` 后无裸 `@` / 首个 `<h2>` 为本版（C4）/ 本版块 `<li>` 数与全角 `（ ） ：` 零命中（C6）/ preview 逐字一致等判据合在一次跑完，并带 `--self-test`：9 条判据各造违规样本断言恰红、正对照 PASS。该守卫已三次抓到（2026-10-29 / 10-30 / 11-09）。
  2. **本版块内禁全角 `（ ） ：`**——已由上面 `check-change-notes.py` 的 C6 在 tag 前静态覆盖（内容与 `patchPluginXml` 注入 `plugin.xml` 的同源，`mpv-release.gradle.kts:23-26`）。
  `plugin-change-notes.html` 本版块与 `update/preview.update.json` 的 `changeNotes` 逐字一致——该判据现已由 `check-change-notes.py` 的 C7 机器覆盖，不再是纯人工；红了改文案重提交，别往下走。
- **用户可见更新日志的条目顺序＝新功能在前 → 修复其次 → 优化/提速收尾（2026-11-19 用户口径，v2026.11.19-beta.1 首次按此执行并发现此前无成文条款）**。适用四处用户可见面：`plugin-change-notes.html` 本版块、`preview.update.json` 的 `changeNotes`、发行说明的「这一版有什么」、Gitee 发行正文。混装条目（一条里既有修复又有新功能）按主要性质归类，新功能成分优先。注意时序：**已发 zip 内嵌的 `plugin.xml` 描述是打包瞬间的文本**——发行后才发现顺序不对，只改仓库内 `change-notes.html` / `preview.update.json`（自更新对话框实际展示源是 Gitee raw 的 preview，PATCH 正文即可生效）并在落账里说明「zip 内嵌文本随下版」，不为排序单独 tag 前移。
- **单行宜短，每条 `<li>` ≤40 字（2026-12-30 用户口径「现在给用户看的更新日志每行有点长了」）**：每条只留一句核心信息，不堆逗号串联的多段细节；累计内容与「新功能 → 修复 → 优化」顺序不变，细目留给内测说明与 CHANGELOG。先例：`v2026.12.30-beta.2` 把累计 7 条从 54~92 字（平均 74.6）压到 27~39 字（平均 33.4），C6/C7 判据照跑。
- **产物级判据由 CI 在 `:buildPlugin` 后对真正发布的那份 zip 再查一遍（额外防线，不是替代）**：`python -I dev-support/inspect-plugin-zip.py --version {版本}`（版本号由 `--print-version` 取），核 jar 名 / `plugin.xml <version>` / `MANIFEST Version` / change-notes 是否真的编进 zip / 本版块全角零命中。源码级过了不代表字节进了产物，两道都要绿。
- **为什么卡在建版之前**：文案会被 `patchPluginXml` 编进 zip 内的 `plugin.xml`，发出去再发现只能 tag 前移 + 双通道重发。2026-11-09 实际发生——GitHub Release `438955517` / Gitee 发行版 `1290785` 带着全角括号文案上线，改文案后 tag 从 `65e03bae` 前移到 `f9c5b0c3` 并重跑门禁重发。
- changeNotes / preview.update.json / CHANGELOG / 发行说明四处承担对外可见性；description 与市场页是纯能力陈列，不承担「最近更新」播报（2026-09-12 定案）。
- **内测转正时删掉被正式版取代的内测块（2026-11-10 用户明确要求）**：正式版块一旦置顶，`gradle/plugin-change-notes.html` 里同批被吸收的 `<h2>v{版本}-beta.N</h2>` 块**不应继续存在**——用户口径「有正式版最新的了，beta 版本的就不应该存在了」；`CHANGELOG.md` 同批删掉对应的 `## [{版本}-beta.N]` 段（先例：`0692f222` 发 v2026.11.8 正式版时同时删了 `2026.11.8-beta.1` 两处）。**逐条细目靠 `docs/发行说明/` 的内测说明留档**，正式版块/段按能力面合并并在范围行指过去，别把内测块留在对外清单里。
- **正式版的范围锚点＝上一个正式版的 tag，逐条核不重复（2026-11-10 用户指出重叠）**：`v2026.11.10` 的更新日志与 `v2026.11.8` 曾重叠两条（「日期族参数改用 ANSI 类型字面量」「2026.3 换源退化」——那两条是 11.8 的修复，却被写进了 11.10 的 changeNotes/发行说明/变更记录）。写 changeNotes、`CHANGELOG`、发行说明、`docs/变更记录.md` 四处之前，先 `git log {上一正式版tag}..HEAD --oneline` 拉清单，再对着上一版那四处的文案逐条比对；**只有本次提交范围内新修的才写进来**，同一任务族里的后续修复（如 `T-DateLiteralBackfill` 之后又修的「执行链只发 TIMESTAMP」）要写清是「后续修复」而不是重复上一版的条目。

- **双轨判据（2026-11-15 实现改用 py）**：源码级由 `python -I dev-support/check-change-notes.py` 承担，`release-beta.ps1` 的 gates 在 `git tag` 之前跑「正常检查 + `--self-test` 反向验证」两条 py 命令，零 Gradle、秒级；原来 tag 前要跑 `./gradlew test --tests ...ChangeNotesRatingLineGuardTest` + `./gradlew buildPlugin` + `inspect-plugin-zip.py`，冷配置缓存约 3m35s，现在本地 tag 前不再跑任何 gradle。产物级由 `inspect-plugin-zip.py` 承担，改由 CI build job 在 `:buildPlugin` 之后对**本轮真正发布的那份 zip**跑——此前它只在发行机本地跑、CI 从不跑，全角 / 首个 `<h2>` / 三方版本一致 / 是否编进 zip 四条在 CI 是空档，现在补上；也不再本地产第二份 zip（本地包与 CI 包因 `MPV-Build` 时间戳必然不同哈希）。Kotlin 守卫 `ChangeNotesRatingLineGuardTest` **未删**，仍由 CI `testFast` 腿跑，本脚本只是本地 tag 前的等价预检，不是从 CI 测试集里删类。CI build job 是**新增两步**（源码级判据 + 产物级自检），原有 build / verifyplugin / verify×3 / marketplace / test×6 / gate / publish 全部保留，环节只增不减。preview 逐字一致与 version / downloadUrl 指向本版这两条原先纯人工的约定，现已由 `check-change-notes.py` 的 C7 / C8 机器判据覆盖。

### 1.2b 发布环境的审批口径（2026-11-09 改）

- GitHub 仓库 Settings → Environments → `release`：**Required reviewers 已清空**（发布自动通过），**Deployment branches 只允许 `master`**。
- 语义：`mode=gate` 的 publish job 条件不成立、永不启动，所以「只想跑全量门禁」选 `gate` 不会发布；`release` / `publish` 只有从 `master` 发起才会被环境放行，别的分支派发直接被环境拒。
- 改的理由：审批人与派发方是同一账号（令牌能派发就能自助批准），审批不构成独立复核，只会在无人值守时静默等待——2026-11-09 实测发布 job 在 `waiting` 停了 12 分钟。
- 回读断言：`GET /repos/{owner}/{repo}/environments/release`——`protection_rules` 只剩 `branch_policy`，`deployment_branch_policy.custom_branch_policies=true`，`deployment-branch-policies` 白名单含 `master`。
- 若将来有协作者、或要求「发了什么必须经第二人过目」，再把 reviewer 加回来；那时它才是真审批。

### 1.3 Z-36 发行身份纪律（zMyBatis 精华吸收条）

- 发行 zip 只能由本清单这一条路产出（构建产物不直接上传）；上传落位以回读 updates 端点 + hasUnapprovedUpdate 旗标确认为准。
- 发行中断后重跑前，先核对「版本号 / git tag / Gitee 发行版」三者的已落位状态，禁止按记忆续跑（核对命令见 §五）。2026.9.23 当天「盘点 34 版记『不建 tag 不调 API』→ 实际下午全做了」的状态漂移就是对口场景。

---

## 二、准备段（门禁与元数据）

- [ ] RC-P1 权威门禁三关：`./gradlew releaseGate`（buildPlugin → verifyGate 三目标 243/253/263 → testShards 全量）。判据：BUILD SUCCESSFUL，且 `build/reports/pluginVerifierGate/IU-{243,253,263}/.../verification-verdict.txt` 三份均标 Compatible。注意：日常巡检脚本 `verify-full.ps1` 跑的 `verifyPlugin` 已降级为报告生成器，发版只认 `verifyGate`。
  - **内测版不豁免（2026-11-11 用户明确要求）**：`-beta.N` 同样必须过 CI 门禁——正路是**打 tag 之前**派 `build-plugin.yml mode=gate`（L28 口径），绿了再发；若已先发了，**事后立刻补派一次** `mode=gate` 并把 run id 写进 `docs/变更记录.md` 的发行条目。定向测试 + 反向验证照做，但**不能替代**门禁：内测包同样会被用户当成「已修好」的凭据装进真实 IDE，而门禁（243/253/263 兼容 + 五片全量 + fast）是唯一覆盖跨版本兼容与全仓回归的读数。反例：`2026.11.12-beta.1` 只跑了定向就发了，发行说明里只能如实标「未跑 releaseGate」。
- [ ] RC-P1b 真机方言验证（外部实例，2026-10-31 定例）：`./gradlew dialectExternalVerify`。判据：BUILD SUCCESSFUL，且 `build/reports/dialectExternalVerify/summary.md` 里**每个非 optional 实例均为 PASS**、保留字词表规模 ≥ 50；标了 `optional` 的 SKIP 项必须在发行说明里写明原因与实例口径（含版本号），**不得**把 SKIP 写成「已验证」。Docker 版 `DialectDockerVerificationTest` 默认关、不承担发版判据；DBX 只做临时探测，读数不作为门禁证据。
- [ ] RC-P2 版本号核对：`gradle.properties` 满足 §1.1 三条硬约束；CHANGELOG `[Unreleased]` 已改名为 `[{版本}] - {日期}`。
- [ ] RC-P2b **CHANGELOG 转正对账**（2026-12-13 增，L178）：内测段与 `[Unreleased]` 并进正式版段之后、`git tag` 之前跑下面三条，前两条必须退出 0。
  1. `python -I dev-support/check-lesson-changelog-taskid.py --base <上一个正式版 tag>`：区间内提交信息里的 D 编号都得在 CHANGELOG 落账（L121）。
  2. `python -I dev-support/check-lesson-changelog-mergedrop.py`：内测段与 `[Unreleased]` 里出现过的条目、段首对账说明，转正重写后不能丢。内测期被后续方案取代、不该进正式版的，在**本版段首**的对账说明里点名即算在场。
  3. `python -I dev-support/check-lesson-changelog-unwritten.py`：区间里改了 `src/main` 却从没进过 CHANGELOG 的提交清单，**逐条过目**。它只出清单、退出码恒 0（未引用不等于漏账）；用户可感的补进本版段。
  - 为什么是三条：`2026.12.3` 转正时按能力面重写整段，六轮内测段里有编号的 87 条，发行当时有 38 条整份找不到；L121 只认提交信息里的 D 编号，T- 任务名和提交号它看不见；另有两处用户可见的改动连内测段都没进过，靠第三条才找出来。
  - 补账说明和「不单独成条」的登记写在**正式版段**的段首。放 `[Unreleased]` 或内测段，下次转正重写会一并压掉。
  - 文档站和 README 的同步轮都是按 CHANGELOG 逐条对源码，这里漏一条，那边也想不起来去核。改过的条目仍受 W8 约束，收尾跑 `python -I dev-support/check-changelog-entry-length.py --strict`。
  - 审历史段用 `--all --base <起始正式版 tag>`（2026-12-13 存量已清到 0 丢）。
- [ ] RC-P2c **升级 IPGP 后必须同步 verifier-cli 钉子**（2026-11-05 定例，T-CiMarketSplit）：
  - 背景：CI 的 `verify` / `marketplace` 六条腿不再靠跑 `:verifyPlugin` 顺带获得 verifier-cli，而是按 `dev-support/verifier-cli-version.txt` 里的版本从 Maven Central 直取后播种进 gradle 缓存（拆腿提速的前提）。版本号本身由 IPGP 内部决定，我们只能钉。
  - **风险形态**：IPGP 升级（改 `settings.gradle.kts:36` 的 `org.jetbrains.intellij.platform.settings` 版本）后若不同步改钉子，CI 会**继续用旧版 verifier 跑判定且不报错**——门禁绿不代表按新版口径验过。
  - 操作（改 IPGP 版本后立刻做，别等发版）：
    1. `./gradlew :verifyPlugin -PgifRecord=false` 跑一次（让新版 verifier-cli 落进 gradle 缓存）；
    2. 查缓存里的实际版本：`ls ~/.gradle/caches/modules-2/files-2.1/org.jetbrains.intellij.plugins/verifier-cli/*/*/verifier-cli-*-all.jar`（Windows 上 gradle home 可能是 junction，按 `GRADLE_USER_HOME` 解析）；
    3. 把版本号写进 `dev-support/verifier-cli-version.txt`（文件只有版本号一行）；
    4. `./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.VerifierCliVersionGuardTest"` 必须绿；
    5. 提交时在信息里写明「IPGP x.y.z → verifier-cli a.b.c」。
  - 判据：`VerifierCliVersionGuardTest` 绿（本机缓存里存在与钉子不同版本的 jar 时它会红并点名两边版本）。注意该守卫只在本机跑过 `:verifyPlugin`（缓存有 jar）时生效，CI 上因缓存不同会 skip——**它不是 CI 防线，是本地防线**。
- [ ] RC-P3 changeNotes：`gradle/plugin-change-notes.html` 新 `<h2>v{版本}</h2>` 块置顶，满足 §1.2 红线；**同批删掉上一块的评分引导句**，并在 `git tag` 之前跑 `python -I dev-support/check-change-notes.py --version {版本}` 与 `--self-test`（源码级，含评分句全文 1 次 / 最新块 / 裸 @ / 首个 h2 / 全角 / preview 逐字一致）——两条绿了才允许继续；产物级 `inspect-plugin-zip.py` 由 CI 在 `:buildPlugin` 后对本轮发布的那份 zip 跑（见 §1.2 双轨判据）。
- [ ] RC-P4 发行 8 处同步（详见 `Gitee自动发行工作流-说明文档.md` 八处同步清单）：

| # | 文件 | 内容 |
|---|------|------|
| 1 | `docs/发行说明/{YYYYMMDD}-{HHMM}-{主题}-发行说明.md` | 新建完整发行说明，全文兼作 Gitee 发行版正文 |
| 2 | `CHANGELOG.md` | `[Unreleased]` → `[{版本}] - {日期}` |
| 3 | `gradle.properties` | `version=`（内测追加 `-beta.N`） |
| 4 | `gradle/plugin-change-notes.html` | 新 `<h2>v{版本}</h2>` 块置顶 |
| 5 | `plugin.xml` `<description>` | 仅出现新能力类别时并入一条，无新类别不动 |
| 6 | `update/preview.update.json` | 新版本号 + downloadUrl + changeNotes（与 #4 同文案）+ publishDate + sinceBuild；**SEC-10 起追加 `sha256`（zip 64 位小写 hex）+ `signature`（Ed25519 Base64，CI 用 secret `UPDATE_SIGNING_KEY` 签），二者依赖最终 zip，须在 release CI 跑完后回填（见 RC-R2b）** |
| 7 | `marketplace-custom-page.html` | 功能矩阵行 + 「为什么选它」按能力类别判定 |
| 8 | `docs/MEMORY.md` + `docs/变更记录.md` | 发行说明索引最新在上，总册按日期倒序补齐 |

  **RC-P4b 双通道正文分工（2026-11-06 定例，不是漂移）**：GitHub 与 Gitee 的发行版正文**本来就不一样，不要对齐**。
  - GitHub 正文由 CI 自动生成：`## 本版变更`（取 changeNotes 的本版块）+ 元信息（附件名 / 标签与提交号 / 完整发行说明链接 / 全部发行版本 / Gitee 同版链接 / 构建记录）+ 反馈与二维码 + `<details>` 折叠的全部历史变更。
  - Gitee 正文用**发行说明全文**（`--notes` 传入）：新增 / 修复 / 改进 / 测试 / 已知边界 / 兼容性 / 安装 / 文档 / 反馈。
  - 为什么分工：Gitee 是 `update.json` 指向的自更新通道与国内用户主入口，内测用户要看的是「怎么装、兼容哪些 IDE、这版有哪些已知边界」；GitHub 是技术读者与归档，要的是速览、提交号、构建记录、可折叠历史。GitHub 正文里已挂「完整发行说明」链接，两边是「摘要 + 入口」与「全文」的关系，信息不割裂。
  - 代价对照（决定过、不再重议）：Gitee 改速览会丢安装与已知边界；GitHub 改全文要动 CI 模板且丢折叠历史与构建记录，收益与风险不成比例。
  - **发行说明尾部须带一行构建记录链接**（`构建记录：https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/actions/runs/{run_id}`）——Gitee 正文是唯一没有构建记录的通道，靠这一行让 Gitee 读者也能核验「这版跑了哪一轮门禁」。

- [ ] RC-P4c **内测轮必须显式传 `notes`（2026-11-13 实测踩坑）**：CI 拼发行正文时只在 `docs/发行说明/*-发行说明.md` 里按版本号匹配（正式版命名），而内测说明按惯例叫 `-内测说明.md` ⇒ **内测轮 dispatch 必须带 `-f notes=docs/发行说明/{YYYYMMDD}-{HHMM}-{主题}-内测说明.md`**，否则 `publish` 报「在 docs/发行说明 下找不到正文含 v{版本} 的发行说明」。另：`mode=publish` 只接受**运行级结论 success** 的门禁轮（工作流里硬判 `if ($run.conclusion -ne 'success') throw`），所以首发轮 publish 失败后，带 notes 的重发只能走 `mode=release` 把门禁重跑一遍，不能拿 `publish` + `run_id` 复用那轮失败运行。
- [ ] RC-P5 产物核对（**必须在建发行版之前跑**，2026-11-09 教训）：`unzip -l build/distributions/mybatis-plus-sql-visualizer-{版本}.zip`——应含 `lib/*.jar`、`META-INF/plugin.xml`、图标、messages 语言包；不应含测试类或无关依赖。等价一键判据 `python -I dev-support/inspect-plugin-zip.py --version {版本}`（内层 jar 名 / `plugin.xml <version>` / `MANIFEST Version` / change-notes 首块与全角标点四项全 OK，退出码 0）现也由 CI build job 在 `:buildPlugin` 之后对**本轮真正发布的那份 zip**跑；源码级文案判据改由 `check-change-notes.py` 在 tag 前零 Gradle 完成（见 §1.2 双轨判据）。
- [ ] RC-P6 沙盒冒烟：`./gradlew runIde`，zip 经 Settings → Plugins → ⚙ → Install Plugin from Disk 安装后验证 gutter 图标 / 右键转换 / 日志面板 / 设置页。
- [ ] RC-P1c **分片读数复用判据**（2026-11-04 定例，实测省约 45 分钟）：若本次提交相对「上次 `testShards` 全量通过的那个提交」在 `src/main` 与 `src/test` 上**零差异**——`git diff --stat <上次提交> HEAD -- src/main src/test` 输出为空——可只重跑 `verifyGate`，分片读数沿用上次同代码状态的结论。三条约束缺一不可：①改动仅限版本号 / changeNotes / CHANGELOG / 发行说明 / bundle 文案（动任何 Kotlin 或测试代码即失效）；②受文案影响的守卫必须单独复跑并贴读数（`BundlePlaceholderArityTest`、`HardcodedUiTextGuardTest`）；③发行说明的「测试」段必须如实写明「分片读数沿用 `<上次提交>` 的同代码状态结论，本次未重跑全量」，**不得**写成「本版全量门禁跑通」。`verifyGate` 不适用本复用——版本号进 `plugin.xml`，jar 变了必须在转正产物上重验兼容性。
- [ ] RC-P1d **门禁执行路径**（2026-11-05 定例默认走本地；**2026-11-29 用户改定：全量门禁交 CI，不占本地**，与 `AGENTS.md` 第 2 条、`docs/开发流程-派活与验收清单.md` §三同口径）：
  - **默认＝CI**。`testShards`（5 分片）与 `verifyGate` **不在本地跑**：推 master 由 `push-test.yml` 自动跑全量测试；发版前的 `buildPlugin` → `verifyGate` → verify×3 → marketplace×3 走 `build-plugin.yml`（发版按 L28 打 tag 前先派 `mode=gate`；特性分支要全量结论也是手动 dispatch、`mode=gate`）。本地只保留 `compileKotlin` / `compileTestKotlin`、定向 `--tests`、`testFast`。
  - **零代码改动转正**＝走 RC-P1c 复用。
  - **为什么不在本地跑 `releaseGate`**：本机 6C12T/32GB，全量单轮 10~27 分钟、Commit 峰值冲 66~74GB，期间并行会话的定向测试被挤死、用户自己的 IDE 也被拖慢。CI 的分片是真并行，一轮 11~13 分钟，同一 head 的失败集合与本地逐条一致（依据见派活清单 §三）。
  - **CI 门禁的耗时参考**（2026-11-05 读数演进）：run#5 九 job 全绿 35.0 分钟 → run#7 27.8 → run#9/#10 19.4 → run#12 18.4 → **run#19/#20 十四 job 全绿 13.4 / 14.5 分钟**（build 6.3~6.6 + verifyplugin 5.0~5.1 + verify×3 并行 3.9~4.3 + marketplace×3 并行 5.4~7.7 + test×5 并行 8.2~10.7，test 与 build 同起跑；墙钟由 marketplace(263) 这条腿决定）。⚠️动 `buildSrc` 的提交会让缓存 key 换新，该轮 build 的缓存保存要整份重存（实测 +7 分钟，run#13）。
  - **推送自动跑全量测试**（2026-11-05 起）：push 到 master 自动触发 `push-test.yml`——5 片并行 + 2 条纯逻辑快桶腿（`testFast` 按入库权重画像 LPT 切两片，2026-11-05 晚实测 601s → 471s），不带 build/兼容验证，约 11~13 分钟出结论；并发组按分支且 `cancel-in-progress: true`（连推多次只跑最后一轮）。**分工**：推送管测试，发版前的 `mode=gate` 管 build + verify×3 + marketplace×3 + verifyplugin；测试部分与推送那轮同口径，可用 RC-P1c 的「零代码改动复用」判据省掉。
  - **夜间全量**（2026-11-05 起）：`nightly-full.yml` 每晚 02:00（北京时间）跑分片轮次不覆盖的那批——5 片全量 + 2 条快桶腿 + `testExternal`（签名护栏）+ `:sql-visualizer-agent:test` + `testDatabase`（8 个 testDb*，含连通性冒烟 `testDbJdbcSmoke`）+ `dialectExternalVerify` + `e2eFakeIde`（真机端到端）+ **`build` → `verifyPlugin` → `verifyMarketplaceVerdict243/253/263`**（2026-11-05 晚起补齐；这三面原先只有手动门禁才有读数）。
    - ⚠️`verifyMarketplace<tag>` 要求对应的 IDE **已在 gradle transforms 里解包**（`ideDir()` 是硬校验）；243/253 靠历史遗留的缓存能过，**263 是后加目标、从没被解包过**，首跑 70 秒就红。已在两条 workflow 的 marketplace 腿前各加一步「确认验证目标 IDE 已解包（缺则先跑该目标的 `:verifyPlugin -PverifyIdes=<tag> -x buildPlugin`）」。夜间**不跑** `testShardTail`——那两例是计时断言，CI 上 2 核 + 抖动必假红，仍由本地 `releaseGate` 覆盖。**只在前 24 小时有代码提交时跑**（`changes` job 用 `git log --since` 扫 src/buildSrc/sub-projects/gradle 脚本），纯文档日不烧 runner。
    - **为什么还要「兜底派发」**：GitHub 的 `schedule` 是 best-effort——2026-11-05 的 `0 18 * * *`（北京 02:00）到 20:14Z 仍未触发（晚 2 小时 14 分），期间 githubstatus 全绿、`default_branch=master`、workflow `state=active`，且历史上 9 轮夜间全是 `workflow_dispatch`。所以 `push-test.yml` 加了一条 `nightly-nudge`：**当天还没有夜间轮就派发一次**（幂等，先查当天有没有轮；查询异常只告警不算红）。判据与夜间的 `changes` 闸门同源——有 push 的那天正是夜间该跑的那天。
    - 需在仓库 Secrets 配三个才会启用 DB / e2e 两条腿（缺失时该 job 只写一行「未配置」并正常结束，不会把夜间跑成红）：`MPV_DB_URL` / `MPV_DB_USER` / `MPV_DB_PASSWORD`——指向测试服务器上的 MySQL（2026-11-05 部署：`103.36.220.245:25900`，库 `mpj_demo`；URL 必须带 `sessionVariables=sql_mode=ANSI_QUOTES`，与 demo 数据源同口径）。`dialectExternalVerify` 另需 `DIALECT_MATRIX_PROPERTIES`（`.local/dialect-external-matrix.properties` 全文）。
    - 连接覆盖机制：`-PmpvDbUrl/-PmpvDbUser/-PmpvDbPassword`（DB 集成）与 `-Pe2eDbUrl/-Pe2eDbUser/-Pe2eDbPassword`（e2e，映射成 Spring 的 `SPRING_DATASOURCE_*`）。不传时回落到「demo 的 dataSources.xml + root/root」，本机行为不变。
    - 已知坑：`mysql:8.0` 官方 tag 是 Oracle Linux 9 基底，在无 x86-64-v2 的虚机上会 `Fatal glibc error`，须用 `mysql:8.0-debian`；容器内 `LANG` 为空会让 mysql 客户端按 latin1 灌数据导致中文双编码，init 脚本首行须 `SET NAMES utf8mb4`。
    - **`dialectExternalVerify` 在 CI 上只跑代表实例子集**（2026-11-06 起 ＝ `mysql84` + `pg16` + `panwei_a` +
      `gaussdb_kernel503`，可用 `CI_DIALECT_KEYS` 覆盖，**顺序＝挑选顺序、预算吃紧从尾部砍**）：
      全量 12 实例在 2 核 runner 上跑 91 分钟仍未完（2026-11-05 run#6 实证），根因是跨洋 RTT × 每实例
      上千次建表/查询；本地同一套矩阵 5~10 分钟。**全量矩阵以本地 `releaseGate` 为准**，CI 只留冒烟信号。
      - 2026-11-06 扩子集的原因：磐维 PanWeiDB 是 2026.11.6 的主打方言（A 模式 Oracle 兼容 / B 模式 MySQL
        兼容，用户真实形态是 `jdbc:panweidb:`）；原先进程只跑 `mysql84`+`pg16`，CI 冒烟对磐维与 GaussDB
        内核 503 零覆盖，所以本版把这两族拉进冒烟子集。
      - 预算：步骤 `timeout-minutes` 按 **max(每实例预算) + 8min 冷启动与收尾** 算（每实例预算＝矩阵条目
        `timeoutSeconds` → `-Dmpvs.external.instanceTimeout` → 默认 300s）。**2026-11-06 起口径由 Σ 改成 max**：
        `dialectExternalVerify` 改为同 JVM 内按实例并发（默认 `min(实例数, 4)`，可用
        `-Dmpvs.external.maxConcurrency` 或矩阵全局 `maxConcurrency` 覆盖），墙钟不再等于「各实例相加」。
        最坏情况是**最贵那个实例挂满自己的预算**（看门狗判它 TIMEOUT、其余实例照常收口），故
        步骤必须 ≥ max(预算)，否则「实例级超时按设计判红」会退化成 CI 掐断进程（没有 summary 工件、
        也分不清超时与崩溃）。
        - **2026-11-07（T-DialectSweepSpeed2）按新读数重算**：单实例内再加**词级并行**（默认
          `min(4, 词数)`，可用 `-Dmpvs.external.wordWorkers` 或矩阵全局 `wordWorkers` 覆盖，1 = 关闭），
          并把夹具种子 INSERT 并入批处理 ⇒ 逐词往返统一压到 3。CI 投影（按往返数折算，
          897/477/204/92s 为 run 42315646150 实测）：mysql84 `897×3/7÷4 ≈ 96s`、gaussdb `477÷4 ≈ 120s`、
          panwei_a `204÷4 ≈ 51s`、pg16 `92÷4 ≈ 23s` ⇒ 墙钟 ≈ max ≈ **2min**，全腿 ≈ 冷启动 6min +
          实例启动 1min + 2min ≈ **9min**（目标 10~12min）。
          预算按**悲观口径**（假设词并行在 CI 一点不省）取：mysql84 `385s→900s`、gaussdb `477s→900s`、
          panwei_a `204s→600s`、pg16 `92s→300s` ⇒ max = 900s = 15min → 步骤 = 15 + 8 = 23 → **25min**，
          job = 步骤 + 收尾/工件上传 → **35min**（旧值 60min / 70min）。
          ⚠️ **前提是 secret 里的实例预算已按上表下调为 ≤900s**；若仍是旧值（1800/600/1200/**3000**），
          max 仍是 50min，25min 的步骤会在实例真挂住时被 CI 掐断——**先同步 secret 再依赖该值**，
          未同步前临时改回 70/60。
          ⚠️ MySQL 族 URL 必须带 `allowMultiQueries=true`（否则 `batch=off`、逐词 7 个往返，
          mysql84 退回 ~900s 量级；探测结论会写进 summary 明细行的 `batch=on/off(<引擎原话>)`）。
        - 本机实测（2026-11-07，四实例子集，实例并发 4）：mysql84 **87.2s → 20.3s**（批处理 1.4× ×
          词并行 3.2×）、pg16 7.1s → 3.7s、panwei_a 23.6s → 23.3s、gaussdb 75.9s → 78.8s。
          PG 族在本机无收益是**测试机 2 核饱和**（gaussdb/panwei 容器同机），不是并行失效；
          CI 的收益机制是跨洋 RTT（200ms × 3 往返 × 4 路并行），与本机服务端饱和无关。
        ⚠️只有「并发度 ≥ 实例数」时才是 max；压小并发度后算式回到 `ceil(实例数 / 并发度) × max(预算)`。
        **`panwei_b` 已从子集剔除**：262 个保留字、CI 投影 ≈30min，是最贵的一条，且与 mysql84 同属 MySQL
        协议/词表族；磐维的价值在 Oracle 兼容面，已由 `panwei_a` 覆盖。再吃紧的砍序：`gaussdb_kernel503` → `panwei_a`。
        **改子集、改矩阵里的实例预算、改并发度或改词级并行度都要按同一算式重算**，算式落在 workflow 的
        `dialect` job 头部注释。
      - 触发与复验：nightly 是 `schedule` + `workflow_dispatch` 双触发，可手工
        `gh workflow run nightly-full.yml`（换分支加 `--ref <branch>`）；判据＝该 run 的 `dialect` job 里
        「方言矩阵已落盘（子集 …）」行 + 工件 `dialect-verify-summary`（`summary.md` 的「通过/跳过/超时/失败」行）。
        **未跑通前不得写「CI 已覆盖」**。
      - ⚠️ 两个前置都藏在 secret／本机文件里（助手看不到，只能靠一次真实 dispatch 实证）：
        ① secret `DIALECT_MATRIX_PROPERTIES` 必须是**含 `panwei_a`/`panwei_b`/`gaussdb_kernel503` 条目**的
           版本。本机 `.local/dialect-external-matrix.properties` 已含这三条（磐维 A 还带 `skipWords=rowid`
           + `skipReason`，摘录步按 key 原文带过来，所以 CI 不会因 rowid 假红）；但 2026-11-05 run#9 日志里
           「原矩阵 **13** 个实例」＝当时 secret 的 key 数，而本机文件今天已是 **15** 个 key —— 多出的两条正是
           磐维，**secret 大概仍是 11-05 那版**。若没同步，落盘步会对缺 key **硬抛**（整条腿红，不是静默少跑）。
        ② 矩阵必须给**每个**实例显式写 `timeoutSeconds`：券 A 的默认 300s **小于** mysql84 改前实测 897s，
           不写就会把本来会通过的实例判成 TIMEOUT。当前取值（本机文件）：mysql84 1800 / pg16 600 /
           panwei_a 1200 / gaussdb_kernel503 3000 / panwei_b 2400（本地用）/ 其余 600。
           **2026-11-07 起 CI 子集建议下调为** mysql84 900 / pg16 300 / panwei_a 600 / gaussdb_kernel503 900
           （理由与算式见上一条；本地全量矩阵可维持旧值，本地不受 CI 步骤时限约束）。
        ③ MySQL 族 URL 必须带 `allowMultiQueries=true`（T-DialectSweepSpeed2）：漏写只损失性能不判红，
           summary 明细行会写 `batch=off(引擎拒绝多语句：...)`，据此核对是否生效。
      - ✅ 口径缺口已补（2026-11-06）：本机矩阵的 `instances` 行原先**没有** `panwei_a`/`panwei_b`（条目在
        文件里、但不在 `instances` 列表），等于本地 `releaseGate` 不跑磐维。现已把两个 key 加进 `instances`，
        本地与 CI 双向覆盖；同一批还按券 A 的实测把每个实例的 `timeoutSeconds` 补齐。
    - `e2eFakeIde` 在 CI 的额外前置：JDK8（`setup-java` 装完记录路径再恢复 JDK17）、Maven 联网（`-Pe2eMavenOffline=0`，首次冷仓库）、demo 克隆（Gitee 失败回落 GitHub 镜像）。
  - 并发纪律（2026-11-05 改）：`build-plugin.yml` 的 gate 与 release/publish **分组不同**——gate 组可被新提交取消，release/publish 组永不取消（发行不能被打断、也不允许两次发行并发覆盖同一 Release 资产）。
  - CI 通道的四个已知前置（都已在 workflow 内解决，勿再踩）：
    ① **任何需要 verifier-cli 的独立 job 都要自己拿到 jar**——`verifyGate` / `verifyMarketplace` 是 verifier-cli 直驱任务，配置期就要从 gradle 缓存里找 jar。现由各腿按 `dev-support/verifier-cli-version.txt`（当前 `1.411`）从 Maven Central 直取后播种；IPGP 升级 verifier 时必须同步改钉子，`VerifierCliVersionGuardTest` 会在本机全量测试里红。
    ② `上传编译产物` 必须 `if: !cancelled()`（否则上游失败会连坐下游 job）。
    ③ 依赖 `CaptureActivityFallback` 10s 阈值的测试必须 `@Before` 注入 `enabledOverride=false`（2 核 runner 会跑过阈值导致稳定假红，本地 6 核看不到）。
    ④ 聚合门禁 `gate` 把 `skipped` 判红——被 skip 的 job 不会让整轮运行变红，等于「没验也过」；`publish` 的 release 判定只看 `gate`。
    ⑤ **双仓镜像资源在 CI 上优先用 GitHub 源**（2026-11-09 实证）：demo 仓双仓同源同提交，`setup-test-env.ps1` 现按环境选主备——`GITHUB_ACTIONS=true` 时主源 GitHub、回落 Gitee；本地反之。起因是 push-test run `42598802895` 的 `test (3)` 红在 `Could not resolve host: gitee.com`（一个用例都没跑，同轮其余 7 腿正常），跨洋解析抖动会把整条分片腿打红。
  - **换验证目标 IDE 版本当天的坑**（2026-11-05 2026.2.4→2026.3 实测）：IPGP 读的是**项目内缓存的**
    product-releases 清单（`.intellijPlatform/productReleases/<hash>.json`，已 gitignore）。若该缓存是在新版
    发布前抓的，跑 `:verifyPlugin` 会报 `Couldn't resolve IntellijIdea download URL for version: '2026.3'`，
    而官方下载链接其实已存在（`download.jetbrains.com/idea/idea-2026.3.win.zip`）。
    处置：`rm -rf .intellijPlatform/productReleases` 后重跑，IPGP 会重新拉取清单。
    CI 不受影响（每次都是干净 workspace，无缓存）。
  - **不要**为了跳过重编译把项目级 `.gradle` 塞进工件：收益约 2 分钟，而它把构建状态交给跨 job 的文件搬运，多一层不可控（run#8 试过、已撤回）。
  - 已知 flake 与处置（都属「用固定时间当同步」）：
    ① 分片/兼容腿偶发 `ClosedFileSystemException`（被报成 `Could not find bundled plugin with ID: 'com.intellij.database'`），约 4/25 片。**原地重跑无效**（Gradle daemon 复用，关闭状态留在 daemon 里），九处 Gradle 调用统一走 `dev-support/ci/run-gradle-retry.ps1`（先 `--stop` 再重跑）。看到 `::warning::命中 Gradle zip 文件系统竞态` 说明命中过该竞态、已自动重跑，不是测试失败。
    ② 异步生效点的断言一律用有界等待（`SqlLogAutoSaverPruneGuardTest` 的裁剪、`DiagramPanelTest` 的加载态），不要写 `Thread.sleep(N)` + 立即断言。

## 三、双通道发布段

> **工具（2026-11-11 沉淀）**：CI 运行与发行版状态查询统一走 `python dev-support/ci-status.py`——
> `runs` 看最近的 `build-plugin.yml` 运行、`run <id>` 看各 job、`wait <id>` 轮询到结束（退出码 0＝success，
> 适合后台任务）、`release <tag>` 看 GitHub Release 的 id/prerelease/附件字节数、`pick-artifact <id>` 看门禁产物。
> 此前每轮都在临时目录现写脚本查这些，收口后不必再写。

- [ ] RC-R1 git tag：发行提交之后 `git tag {版本号}` → `git push origin {版本号}`。判据：tag 名与 `version=` 一字不差（§1.1 第 3 条）。
- [ ] RC-R2 Gitee Release，两条路按发布来源二选一：
  - **CI 发布**（Actions `build-plugin.yml` mode=release/publish 已产出 GitHub Release）：
    `python dev-support/gitee-release.py --version {版本号} --notes docs/发行说明/{...}-发行说明.md --from-github`
    ——脚本自动从 GitHub Release 取同名附件（sha256 校验、本地同名不同哈希会拒绝覆盖）、
    摘要后**人工输入 yes 确认**才落 Gitee（用户 2026-10-26 定案：不由 CI 调用、必须经人确认）。
    判据：脚本末尾 `[3/3] Verified` + 附件 sha256 OK。
  - **本机发布**（本机 buildPlugin 出的 zip）：网页创建发行版，标签同名，附同名 zip，正文用发行说明全文。
    判据：Release 页可见附件且文件名含正确版本号。两条路完成后都可
    `python dev-support/gitee-release.py --version {版本号} --verify-only` 复查。
  - **RC-R2c 发行后补正文**（2026-11-06 定例）：正文要补内容（测试读数、构建记录行、错别字）时用
    `PATCH /releases/{id}` 原地改，**不要 `--replace`**（删了重建会重传附件、可能踩 CDN 缓存）。
    PATCH 是整体覆盖语义，`tag_name` / `name` / `prerelease` 三个字段必须一并传——
    漏 `prerelease` 会静默把内测版改成正式版（2026-11-06 实证）。改完回读必须查
    `prerelease` + 正文尾段 + 附件名，不能只看 HTTP 200。操作细节见
    `Gitee自动发行工作流-说明文档.md` §三.6。
- [ ] RC-R2b GitHub Release 镜像（仅**本机发布**场景需要；CI 发布已在 Actions 里完成）：
  `python dev-support/mirror-releases-to-github.py --tag {版本号}`（幂等，可反复跑；已存在则只补附件）。
  判据：`--verify-only` 通过、GitHub Releases 页出现同版本且附件 size 与本地 zip 一致。
  **注意上传走 `uploads.github.com`，不是 `api.github.com`（用后者返 404）**。
  **清单缓存（T-CiMirrorTagMatch，2026-11-11）**：脚本默认读 `.local/gitee-releases.json`；该缓存**只保 30 分钟**
  （一轮跑的时长），过期自动重拉；`--tag` 显式指定的场合**一律现场拉取**。此前缓存永不过期，
  导致「刚建完发行版就镜像」被旧清单过滤成 `没有匹配的 tag`（看着像 tag 命名问题），批量模式还会
  **静默漏镜像**缓存之后发布的版本。排障时先看脚本开头是否打印「拉取 Gitee releases…」。
- [ ] RC-R2b **SEC-10 签名/摘要回填 preview（会话侧，release/publish CI 跑完后、RC-R3 之前）**：CI publish job 用 secret `UPDATE_SIGNING_KEY` 对最终 zip 做 Ed25519 detached 签名，Base64 打在 Job Summary + `plugin-signature` 产物；`gh run download <run_id> -n plugin-signature` 取 `signature`；`sha256` = 对**发布出去的那个 zip** 算 64 位小写 hex（`certutil -hashfile <zip> SHA256` 转小写 / `sha256sum`，须与签名针对的 zip 逐字节一致）。把 `sha256` + `signature` 回填进 `preview.update.json`（供 RC-R3 用户整份拷进 update.json）。**回填后必须随落账提交 `git add update/preview.update.json`，提交前用 `git diff --cached --name-only` 回读确认**（2026-12-30 `fdf76c2b5` 改了 preview 却漏 add，HEAD 里 preview 停在物料态无签名）。若用户自行手改 `update.json` 但未带这两项，经用户明确授权可只补这两字段（不碰其余内容），并核 `update.json == preview.update.json`。运行时语义：缺失仅 WARN 放行、声明却对不上则拒装；Gitee 自签通道建议都填。仅 SEC-10 已上线版本适用；`update.json` 仍归用户，会话不碰。
- [ ] RC-R3 update.json 收尾（**仅用户本人操作，AI 会话一律不得代改**）：发行后由用户独立单文件提交 `preview.update.json → update.json`（Gitee raw 为自更新清单源）。判据：`update/update.json` 的 version 与 downloadUrl 指向本版 tag 路径，浏览器打开 downloadUrl 能下载。会话侧的发行职责止于 RC-R2 + RC-R7 回读通过，报告里只写「update.json 待用户手改」。
- [ ] RC-R3b 内测清单推进（RC-R3 之后做；`update/plugins.xml` 与 `update/update.json` 必须指向同一个内测版）：把本版 zip 单独放进一个空目录，`python -I dev-support/repo/gen-plugins-xml.py --dist-dir <该目录>`，再跑 `python -I dev-support/repo/validate-plugins-xml.py`，清单与 `update.json` 同批提交。判据：校验器退出码 0。**别用生成器的默认参数**——正式版发出去之后包目录里语义序最新的是正式版包，默认运行会把正式版写进内测清单（校验器同样判红）。这一步会话侧可以代跑（生成器只从包里读事实，不手填），`update.json` 仍归用户本人。反例：2026-12-13 回看，清单停在 `2026.12.10-beta.1` 而 `update.json` 已是 `2026.12.12-beta.1`，其后唯一的一个内测版没有重生成，线上 raw 清单也一直是旧条目；当时校验器对「版本不同」只报 `[INFO]`，现已改成判红。用法与读数见 `dev-support/repo/README.md` §1.1 / §1.2。**用户手改 `update.json` 后先核 `version` 与本地/线上包一致（sha256 与 `plugins.xml` 的 `size` 同源同一包）再跑生成器**；`UpdateChannelSyncGuardTest` 会在 CI 判两份清单同版，只推其一会红。
- [ ] RC-R4 Marketplace 上传：`build/distributions/*.zip` 经网页表单上传（首次必须网页手工；后续可 `./gradlew publishPlugin -PintellijPlatformPublishingToken=…`）。表单：Apache-2.0 + 源码链接 **`https://github.com/SongRenShuo/mybatis-plus-sql-visualizer`**（2026-10-22 起改填 GitHub 镜像；Gitee 仍为主仓）+ tags + 截图（1200×760）。
- [ ] RC-R5 后台 listing 确认：上传后在 Marketplace 后台确认 listing 显示名已同步为 SQL Visualizer，页面 slug URL 不变。
- [ ] RC-R6 后台审核状态确认：作者后台（https://plugins.jetbrains.com/author/me）→ My Plugins → 版本列表，核对 Pending 版本号与内容；预期内等放行，误传则后台撤回（撤回不可逆，处置前截图留档）。判据：Pending 清零或结论留档。**上传成功 ≠ 公网已生效**：审核期内 `GET /api/plugins/33633/updates` 与插件页仍显示上一版（2026-11-10 实测：正式版已上传，端点仍是 2026.11.8），这是正常状态，别据此判「上传失败」；正式版的公网生效只认该端点出现新版本号。
- [ ] RC-R7 回读断言：执行 §四，判据不满足不得勾选本清单任何「发布完成」项。

## 四、回读断言（T-RC-03，发布未完成的直接防线）

上传（含审核响应后的重传）之后立即执行；不执行回读不算发布完成。

```bash
# 1. 在售条目回读：最新条目应为本次版本
curl -s https://plugins.jetbrains.com/api/plugins/33633/updates | python -m json.tool | head -40

# 2. 旗标回读：插件主对象含 hasUnapprovedUpdate（存在未过审记录时 true）
curl -s https://plugins.jetbrains.com/api/plugins/33633 | python -m json.tool | grep -E "hasUnapprovedUpdate|cdate"
```

判定分三档（hasUnapprovedUpdate 三档语义，§九.3 增补实证）：

| 读数形态 | 语义 | 动作 |
|---|------|------|
| updates 新条目在场，`approve=true`、`listed=true` | 已过审上架 | 发布完成，可勾选 RC-R7 |
| 插件主对象 `hasUnapprovedUpdate=true`（公开列表不含待审条目，是正常形态） | 待审压着，已落位审核队列未放行 | 回读结论记「在审」，等审期不重传；每轮调研复读旗标 |
| 无新条目且旗标 `false` | API 不可见——「队列延迟」与「上传未落位」两解不可区分 | **不得静默通过**。显式判为「未确认」，去 Marketplace 后台人工确认是唯一闭环手段；后台也无记录则按 §五 runbook 排查后重传 |

断言口径：最新条目 `version` = `gradle.properties` 的 `version`；cdate 与上传时点吻合。注意方法论：公开 updates 列表不含待审条目（2026.9.23 案例反证入册），所以「列表里没有」本身不构成失败证据，必须结合旗标分档。

## 五、审核响应回路（T-RC-01 增补，2026.9.23 首次实走模板）

审核退回不是终点，按此步骤链走完整回路：

1. 收拒信 → 读被拒理由归类（internal API usage / compatibility problems / 其他），本地用上传原包复现 Plugin Verifier 读数（`verifyMarketplace` 口径），逐条对上。
2. 根因修复：被点名平台类型一律改「Class.forName 探测 + 动态代理 + 程序化注册」路线，字节码零平台静态引用；守卫测试断言零引用属性防回归（2026.9.23 案例：internal 7 条→代理化清零；compatibility 3 块→全动态化，2025.3/2026.2 转 Compatible）。
3. `verifyMarketplace`（在线、无豁免清单）门禁复验：全目标 verdict 均 Compatible、compatibility-problems.txt 零块，才允许重传。
4. 回复审核邮件：话术骨架见 `docs/发行说明/20260923-marketplace-审核回复稿.md`（逐条列修复项 + 本地验证读数 + 残余项如实说明）。
5. 重传 → **重传后立即执行 §四回读**（第二案例的教训：零痕迹正是重传后没回读才两天后被外部调研发现）。
6. 回复稿落库 `docs/发行说明/`，登记 `docs/变更记录.md`。

## 六、恢复 runbook（Z-36，发行中断/失败时）

工作流失败不等于发布失败；pending 身份在场时禁止盲目重跑。重跑前先核对三者已落位状态：

```bash
# 1. git tag 是否已存在
git tag -l "{本次版本号}"

# 2. Gitee 发行版是否已建（用 Gitee API 回读，token 走 URL query）
curl -s "https://gitee.com/api/v5/repos/SongRenShuo/mybatis-plus-sql-visualizer/releases/tags/{本次版本号}" | python -m json.tool | grep -E '"tag_name"|"name"'

# 3. Marketplace 侧按 §四 三档判定
# 4. release 轮还需核 GitHub Actions run 结论与各 job（publish/registry 可能是 skipped 而非 failure）
export GH_TOKEN=$(python -c "import json;print(json.load(open('.local/github-token.json',encoding='utf-8'))['github_personal_access_token'])")
HTTPS_PROXY=http://127.0.0.1:7890 gh run view {run_id} --json conclusion,jobs --jq '{conclusion,failed:[.jobs[]|select(.conclusion=="failure")|.name],skipped:[.jobs[]|select(.conclusion=="skipped")|.name]}'
```

- 三者全无 → 按记忆续跑前仍先 `git status` / `git log` 核对发行提交是否在场，再从 RC-P1 起走。
- 部分在场 → 只补缺的那一段；Gitee 旧发行版附件不可改，版本号落位过的场景建新 tag 新发行版（同日内测走 `-beta.N`）。
- Marketplace 侧已上传但 API 不可见 → 按 §四 第三档走后台人工确认，不要直接再传（同版本号重复上传会被拒）。
- **外部瞬时 403 / 网络故障（2026-12-30 `52678524788`、`52657732897` attempt 1）**：`test (1)` 在 `:testCompileClasspath` 解析 Maven Central 返回 403，测试代码一行未跑，判为环境故障而非文案/代码回归；核三者与发行提交在场后用 **`gh run rerun {run_id}` 整轮重跑**（配合 `python dev-support/ci-status.py wait {run_id} --timeout-min 40` 后台等待）。**禁 `--failed`**：`publish`/`registry` 因 `gate` 失败是 `skipped`，`--failed` 只重跑失败腿，GitHub Release 不会创建。
- **中断后只缺 Gitee 同步（2026-12-30）**：CI 等待期按 §9b 回填构建记录行后工作树已脏，`release-beta.ps1 -SkipCi -SkipGitee` 会被前置闸门（`git status --porcelain` 全空）拦下；直接跑 `python dev-support/gitee-release.py --version {版本} --notes {notes路径} --prerelease --from-github --yes` 与 `--verify-only --yes`。下载报 `RemoteDisconnected` 由 `Range` 断点续传自愈，不算失败。

## 七、事故登记（T-RC-05 复盘，两个案例都在册）

| 案例 | 形态 | 发现方式 | 根因归类 | 防复发 |
|------|------|---------|---------|--------|
| 2026.9.18 断供（第一案例） | **没传**：Gitee 已发、Marketplace 无条目、`hasUnapprovedUpdate=false`（连待审痕迹都没有） | updates 端点回读 | 执行漏步，非能力缺失 | T-RC-03 回读断言 |
| 2026.9.23 零痕迹 + B5 重传（第二案例） | **传了但 API 不可见**：tag+Gitee 上线+上传 → 审核两次退回（第一轮 internal API 7 条，第二轮 compatibility problems）→ 代理化改造 + 回复稿 v2 重传后，updates 仍 8 条止 2026.9.14、旗标 false（20260924 01:15 主控 curl 复核）→ 实为已落位审核队列（09-24 上午旗标 false→true + cdate 翻转），09-27 过审上架（updates 第 9 条 approve=true、listed=true） | 竞品调研兜住（外部发现，两天后才闭环）；后台人工确认是唯一闭环手段 | 回读时机与语义，不是执行漏步：重传后没回读；「无条目 + 旗标 false」被留成静默；且过审后本地文档仍写「B5 待重传」——已上架版与仓库叙述不一致，状态漂移再次现形 | 回读必须在每次上传（含重传）后立即执行；三档判定显式处置（§四）；Z-36 纪律「发布状态以产物为准，禁止按记忆续跑」 |

---

## 八、执行节奏参考

正常发行：§二 → §三 → §四（第一档收口）→ N-24 破零三件套。审核退回：§五回路后回 §四。任何中断：§六先行。发行窗口、跟版与破零动作的调度口径见全景批次开发计划（P0-2 窗口）。

**内测版一条命令（2026-11-12 起，`dev-support/release-beta.ps1`）**：`pwsh -File dev-support/release-beta.ps1 -Version 2026.11.x-beta.N -Notes "docs/发行说明/<本版内测说明>.md"`。它按顺序执行：前置闸门（干净树 / 分支 / `gradle.properties` 版本位 / 必须带 `-beta.N` / 说明文件存在，任一不满足即中止且不做任何对外动作）→ gates（`python -I dev-support/check-change-notes.py --version {版本}` + `--self-test`，源码级、零 Gradle，脚本本地不再跑 gradle）→ tag（已存在且指向别的提交就失败，**不静默前移**）→ `push-all.ps1 -Branch master -Tags` → dispatch `mode=release` 并按 `gh run view --json conclusion` 等结论（不取 `gh run watch` 的退出码，代理掐断会让它提前退出）→ `gitee-release.py --from-github --prerelease --yes` 与 `--verify-only` → 打印 done / CI run / tag / GitHub id / Gitee URL。`-DryRun` 只打印命令；`-SkipGates` / `-SkipCi` / `-SkipGitee` 供分步重跑；`-MarketplaceLite` 让 CI 的 marketplace 腿只跑 243（内测轮省约 5 分钟墙钟——那条腿挂在 `needs: build` 后面是整轮的地板，逐目标 API 兼容仍由 verify×3 全覆盖；正式版不要带）。CI 侧 build job 在 `:buildPlugin` 后**新增两步**覆盖源码级 + 产物级：`check-change-notes.py`（含 `--self-test`）与 `inspect-plugin-zip.py --version`（用 `--print-version` 取版本号），查本轮真正发布的那份 zip；Kotlin 守卫 `ChangeNotesRatingLineGuardTest` 仍由 `testFast` 腿跑，CI 环节只增不减。`update/update.json` 不在脚本内（归用户本人）；内测清单 `update/plugins.xml` 同样不在脚本内，按 RC-R3b 在 `update.json` 推进之后重生成并校验。
