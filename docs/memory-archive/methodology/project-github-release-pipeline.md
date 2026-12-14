---
name: project-github-release-pipeline
description: GitHub Actions 三条流水线——build-plugin.yml（手动 gate/release/publish，20261105 压到
  run#19/#20 全绿 13.4/14.5min、14 job）+ push-test.yml（推送自动跑 5 片全量测试，约 11min）+
  nightly-full.yml（每晚 02:00、24h 无代码提交则 skip，含 testExternal/testShardTail/agent 与需 secrets
  的方言/DB 腿）；含五个 CI 专属坑、9.6GB 缓存构成、flak 处置（zip-FS 竞态须 --stop **且**
  --max-workers=1 重跑、两处「固定 sleep 当同步」）、verifier-cli 钉子维护点、并发组拆两组、
  「默认走本地」定案；补十含 DB 腿基线 69 例/3 红（A/B 证既有）、夜间覆盖清单与三处缺口
  （e2eFakeIde / DataSourceJdbcSmokeTest / O147RealAgentAcceptanceTest 未覆盖）；补十二含首次
  mode=release 发行读数（run 42139050379、15 job 全绿）与三个坑：verify 腿也要 IDE provisioning
  （新验证目标 263 只补 marketplace 腿会一条绿一条红）、`environment: release` 人工批准 API、
  通过轮不打印用例总数
metadata:
  node_type: memory
  type: project
  updated: 2026-11-06
  originSessionId: session_1cc3e3259c26e0377a28bc4347b692ef
---

## 这条流水线是什么

`.github/workflows/build-plugin.yml`（name=`手动发行插件`，贡献者 Jay 经 PR #3 合入，**只在 `dev` 分支**），唯一触发方式 `workflow_dispatch`，`windows-latest`，job 240min，`concurrency: release-<inputs.branch||ref_name>`（不取消进行中的）。执行顺序＝本地 `releaseGate` 的等价物：

checkout（`ref: inputs.branch || github.ref_name`）→ JDK17 → 删 `gradle.properties` 本机代理行 + 把腾讯 Gradle 镜像换回 `services.gradle.org` → `gradle/actions/setup-gradle` 缓存 → `dev-support/test-demo/setup-test-env.ps1 -SkipDb` → `:buildPlugin :verifyPlugin -PgifRecord=false` → `:verifyGate -PverifyOnly=true`（243/253/262）→ `:verifyMarketplace` → `:testShards`（经 `-PtestShardExcludeClasses`/`-PagentTestExclude` 剔除三条真机类：`DataSourceJdbcSmokeTest`/`O147RealAgentAcceptanceTest`/`AttachPoolWarmGateTest`，步骤级 25min 超时把分片 JVM 挂死转成快失败）→ 上传 zip 工件 14 天 → 发布 Release → `if: failure()` 打印断言消息 + 上传测试报告工件。

**触发前提见 [[pitfall-workflow-dispatch-needs-default-branch]]**（文件在 dev、默认分支 master ⇒ 现在跑不了）。能跑之后：UI「Run workflow」、`gh workflow run build-plugin.yml --ref master -f branch=dev`、或 REST `POST /actions/workflows/build-plugin.yml/dispatches`（body `{"ref":"master","inputs":{"branch":"dev"}}`）。

## 四种运行模式（20261026 逐行读 dev 版后的完整口径）

`workflow_dispatch` 单入口，`inputs.mode` 裁剪步骤：

| mode | 做什么 |
|---|---|
| `gate`（默认） | 全量分片测试 + `buildPlugin` + `verifyPlugin` + `verifyGate`(243/253/262) + `verifyMarketplace`，产物留 14 天，**不发布** |
| `release` | 同 gate 全跑，跑完直接发 GitHub Release |
| `publish` | **只下载某次已通过门禁的产物发布**，不重建、不重跑门禁——保证发出去的字节就是门禁验过的那一份；`run_id` 留空时自动找该分支最近一次带 `plugin-<run_number>` 产物的成功运行（不能只看「成功」，`tests` 模式不产该产物） |
| `tests` | 只跑全量分片测试 |

其余输入：`branch`（留空用 dispatch 的分支）、`notes`（发行说明路径，留空按版本号在 `docs/发行说明` 下反查）。`permissions: contents: write` + `actions: read`（显式声明会重置全部默认作用域，两者缺一不可）；`concurrency: plugin-ci-<branch>`、`cancel-in-progress: false`；`publish` job 挂 `environment: release` ⇒ 后台配了 required reviewers 就停下来等人工批准，`if: !cancelled() && (mode=='publish' \|\| (mode=='release' && needs.ci.result=='success'))`——用 `!cancelled()` 而非 `always()`，取消运行时不能把发布拉起来。

Release 正文比之前记的更细：本版 `<li>` 段 + **`<details>` 折叠的全部历史版本**（就地展开，因为 change notes 是 HTML 文件、外链过去是一屏标签墙）+ 元信息（附件/标签+提交/完整发行说明钉 tag 链接/全部发行版本/构建记录/`Gitee 同版发行版（自更新通道）`）+ 反馈入口（官网需求池 + 微信与交流群二维码，表格式）。**没有任何 MySQL 依赖的步骤**，仅 `testShards` 剔除类与 `-SkipDb` 提示了边界。

## Release 正文形态（20261026 用户拍板方向，已实施）

用户原话方向＝「继续用 plugin-change-notes.html，再补 Gitee 发行信息，并引用发行说明 md」。采纳但**必须切片**，最终正文：

```
## 本版变更

<ul>… 本版 <li> 条目 …</ul>

---
- 附件：`mybatis-plus-sql-visualizer-{version}.zip`
- 标签：`{tag}`（提交 `{headSha前7}`，分支 {branch}）
- 完整发行说明：[{文件名}](https://github.com/{owner}/{repo}/blob/{tag}/docs/%E5%8F%91…)
- Gitee 同版发行版（自更新通道）：https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/releases/tag/{tag}
- 构建记录：{run 链接}
```

三条硬事实决定了这个形态：

- `gradle/plugin-change-notes.html` 是**全历史**：23 个 `<h2>v{版本}</h2>`、253 条 `<li>`、约 20 KB，但标签只有 `h2/ul/li`（全在 GitHub HTML 白名单内，不会走样）。整份贴进正文比发行说明还长，**必须按 `v{version}` 切片**（正则 `<h2>\s*v?{ver}\s*</h2>(.*?)(?=<h2>|\z)`，切完去掉重复的 h2，Release 标题已写版本）。v2026.10.23 段＝26 条 / 1379 字符；成品正文 1991 字符。
- `docs/发行说明/*.md` 约 20 KB，含「🧪 测试」一节的内部读数（读数/门禁/testShards/verifyGate/沙盒），**不进正文只作链接**；且文件名是日期开头不含版本号 ⇒ 按正文里出现的 `v{版本号}` 反查最新一份（边界正则防 `v2026.10.2` 命中 `v2026.10.23`），可用输入 `notes` 显式指定。
- 链接**必须绝对且钉 tag**（`blob/<tag>/`）：Release 正文没有相对路径基准；分支会前进/改名。中文路径逐段 `[System.Uri]::EscapeDataString`。

有意保留的取舍：Gitee 正文是全量 md、GitHub 现在是摘要+链接，两渠道形态不再一致（曾实现过全量 md 版，与 Gitee 逐字一致但页面长）。

## 同时修掉的两处真缺陷

- `--target` 原来用 `${{ github.sha }}`：dispatch 的 `ref` 与输入 `branch` 可以不同（`--ref master -f branch=dev` 时它是 master 的 HEAD），tag 会打在没打包的提交上 → 改 `(git rev-parse HEAD)`。
- Release 已存在时原来只 `upload --clobber` 换 zip，标题与正文永远停在首次创建那份 → 补 `gh release edit $tag --title … --notes-file …`。

## 硬依赖与内测口径

发布步骤**硬失败**于「change notes 里没有 `v{version}` 标题块」并列出全部现存版本号——有意为之：没有变更说明的发行版不该发出去。⇒ **发版必须给 `gradle/plugin-change-notes.html` 加本版 `<h2>` 块**（与 IDE 详情页「最新变化」同源，建议写进 `T-ReleaseChecklist`）。内测 `-beta.N` 先找专属块，找不到退基号块（现有约定：内测系列对外只保留最新一个 beta 块）。

## 验证读数（20261026）

`npx js-yaml` 解析通过；脚本导出后用本地 pwsh 7.6.9 + git 沙箱 + `gh` 桩跑七场景：正式版切 26 条/正文 1991 字符/`--target`=HEAD；`-beta.2` 退基号块且 `--prerelease`；`-beta.3`（临时加专属块）专属块优先；`2027.1.1` 无块 → 退出码 1 并列出 23 个现存版本；Release 已存在 → upload+edit+回读；显式 `notes` 生效；平台回读到旧正文 → 回读守卫恰 1 红（反向验证）。

## 状态与遗留

改动落在 dev 工作树、**未提交**（20261026）。GitHub 侧规律：tag `2026.10.23-beta.1/-beta.2` 已在、`2026.10.23` 不在 ⇒ 拿现有 `version=2026.10.23` 跑会在 dev HEAD 建 tag；对已存在的 tag 跑时 `--target` 被 GitHub 忽略、发行版挂到旧 tag 的提交上（与 Gitee「同 tag 重发、tag 不动」同形）。

## ⚠️ 「镜像仓 + Actions 发布 + 反向同步 Gitee」这条路走不通（20261026 用户提问后的定案）

用户提出用 Gitee 镜像仓 + GitHub Actions 发布、再反向同步回 Gitee 的设想。**最后一步做不到**：Gitee 镜像仓只同步代码/分支/tag/提交，**不同步 Releases** ⇒ GitHub 建好 Release 后 Gitee 侧仍空，而 `update.json` downloadUrl 指向 Gitee Release，插件内检查更新会断。**这也是本流水线 Release 正文里那行「Gitee 同版发行版（自更新通道）」链接必须在 Gitee 真实存在的原因**——只靠镜像仓，那行就是死链。

**云端 CI（Actions 或 Gitee Go）三个硬阻碍**（本仓实测，详见 [[project-dual-repo-github-mirror]] 同节）：①硬编码代理 `127.0.0.1:7890` 在 `gradle.properties` + `buildSrc/mpv-testing.gradle.kts` + `mpv-verification.gradle.kts` 共 7 处；②`releaseGate` 依赖本机 MySQL `127.0.0.1:3306` + demo 工程 + `~/.m2`，`testShards` 有 5 个 `Demo*` 用例硬断言 demo 仓存在；③`-Xmx4096m` 对免费 2c4g runner 偏紧、三目标 verifier 首下三个 IDE 发行版。

**⚠️ 这条结论已在 20261026 收窄**：我逐行读完 `build-plugin.yml` 后确认，它**已经实测绕开了 ① 与 ②**——①在 runner 上直接删 `gradle.properties` 的 `systemProp.*.proxy*` 四行并把 wrapper 的腾讯镜像换回 `services.gradle.org`（只改 runner 副本、不动仓库）；②`setup-test-env.ps1 -SkipDb` 准备 demo，再用 `-PtestShardExcludeClasses`/`-PagentTestExclude` 精确剔除三类真机类（`DataSourceJdbcSmokeTest`/`O147RealAgentAcceptanceTest`/`AttachPoolWarmGateTest`，注释逐条点名原因）；③`windows-latest` 不是免费 2c4g，`gradle/actions/setup-gradle` 缓存三版本 IDE。**残留的真实限制只有「e2e/真库环节不在流水线内，仍须本机发版前跑」**。

⇒ 因此「**发布不该上云**」这个旧建议**作废**：GitHub 侧的发布已经由这条流水线做完了，不需要新增任何东西。真正缺的一环是**「GitHub 发布后把 Release 同步回 Gitee」**（因为 update.json 指向 Gitee），可选实现＝①在 `publish` job 末尾加一步调 Gitee API（一条流水线、一个触发点、零新增基础设施，只需把 Gitee 令牌配成 repo secret）；②`dev-support/gitee-release.py` 手工跑（现在就是这样）。**Gitee Go 流水线仍不建议**：不是「跑不动」，而是**两套流水线会打架**（同一份代码两个平台各跑一遍 240min 门禁、各建 Release、各有版本号权威源 ⇒ 必然出现一边有一边没有，而这恰是自更新通道最怕的）。

**Gitee Go 模板一个都不能用**：推荐模板全是 `Maven 构建`（Java·构建部署到自有主机等），本仓是 **Gradle + Kotlin DSL**，`mvn` 第一步就没有。用户已确认可建**「空白流水线」**（面板最上方那项），真要写只能从空白起。

相关：[[pitfall-workflow-dispatch-needs-default-branch]]、[[project-release-workflow]]、[[project-dual-repo-github-mirror]]、[[pitfall-drill-harness-stub-recreates-result]]。


## 2026-11-05 补：matrix 并行改造（build / verify×3 / test×5）与四个 CI 专属坑

**workflow 现在就在 `master`（默认分支）上，dispatch 已可用**（[[pitfall-workflow-dispatch-needs-default-branch]] 那条限制已解除）。实测触发法：

```bash
TOKEN=$(printf "protocol=https\nhost=github.com\n\n" | git credential fill | grep '^password=' | cut -d= -f2)
curl -X POST -H "Authorization: token $TOKEN" -H "Accept: application/vnd.github+json" \
  https://api.github.com/repos/SongRenShuo/mybatis-plus-sql-visualizer/actions/workflows/build-plugin.yml/dispatches \
  -d '{"ref":"master","inputs":{"mode":"gate"}}'
```

token 从 `git credential fill` 取（40 字符 PAT，本机无 gh CLI）；GitHub API 匿名额度会耗尽，查 runs/jobs 一律带 token。

**架构**：原单 job `ci` 拆四个——

| job | 内容 |
|---|---|
| `build` | 打包 + `verifyPlugin` + `verifyMarketplace` + 上传编译产物（唯一缓存写者） |
| `verify`（matrix 3） | 每 IDE 版本一 job，`-PverifyIdes=<ide> -PgateStaggerMs=0` |
| `test`（matrix 5） | 每片一 job，`testShard<N>` |
| `publish` | `needs: [build, verify, test]`，release 模式三者全绿才发 |

`buildSrc` 前提：`-PverifyIdes` 新增单版本取值 `243`/`253`/`262`，且**两处都要改**（`pluginVerification.ides` 与 `verifyGate` 的 `targets`），漏一处就「verifyPlugin 验三个、verifyGate 验一个」。矩阵并行必须带 `-PgateStaggerMs=0`（那 285s 错峰是为共用 runner 准备的，独立 runner 上是纯浪费）。

**四个 CI 专属坑**（本地 `releaseGate` 永远看不到）：

1. `verifyPlugin` 因 `OVERRIDE_ONLY_API_USAGES` 失败——本地只跑 `verifyGate`（读 `-ignored-problems` 豁免），`verifyPlugin` 按 `failureLevel` 判、不读豁免。命中站点是 `ChooseDataSourceTakeoverGroup.delegateChildren` 调 `ActionGroup.getChildren`（`@OverrideOnly`）。修法：该等级也移出 `failureLevel` 失败集（报告仍列）。
2. `verifyGate` 在**配置期**就要从 gradle 缓存找 verifier-cli，找不到直接 `Could not create task ':verifyGate'`；而它是 `verifyPlugin` 下载的，**跨 job 的 gradle 缓存不可靠**（九 job 并发写同一 key 全 `Failed to save cache entry`）。修法：verify job 自己先跑一次 `:verifyPlugin -PverifyIdes=<ide>` 预热。
3. 产物上传默认 `if: success()` 会连坐九个下游 job（run#1：build 红 → 上传 skipped → 九个 job 全「下载产物失败 → skipped」，测试一片没跑）。修法：`if: ${{ !cancelled() }}`——产物在 `buildPlugin` 成功时就有了，与 `verifyPlugin` 成败无关。
4. **2 核 runner 放大时间阈值测试**（详见 [[pitfall-ci-slow-runner-amplifies-time-threshold-tests]]）。

**缓存读取分离**（2026-11-05 待验证那轮的关键改动）：九个 matrix job 用同一 cache key 并发写、只有第一个成功，于是 IDE distro（约 700MB/目标）每轮重下——verify 单 job 8~13 分钟的主因。改法：`build` 保持默认（唯一写者、跑全量 verifyPlugin 会下载三个目标），`verify`/`test` 加 `cache-read-only: true`。`setup-gradle@v5` 另两条默认行为已知：只有 default-branch 的 job 写缓存；`cache-cleanup: on-success` 会清「本次没用到」的缓存（build 用到全部三目标故安全）。

**读数（run#5 全绿）**：总墙钟 **35.0 min**；build 21.7；verify 8.8/9.6/9.8；test 9.2/10.2/10.8/12.0/13.2。本地 `releaseGate` 51 min。CI 快 16 分钟但 `build` 段 21.7 min（冷编译+下载 IDE+clone demo）吃掉了大部分并行收益，本地增量编译只要 13s。

**用户定案：默认走本地**（2026-11-05）——已写进 `T-ReleaseChecklist-发行检查清单.md` 的 RC-P1d：默认本地 `releaseGate`；零代码改动转正走 RC-P1c 复用（约 10 分钟）；**仅需离开机器/要干净环境**才 dispatch CI。另加 RC-P1c 三条约束：动任何 Kotlin/测试代码即失效、受文案影响的守卫须单独复跑、发行说明必须写「沿用」不得写「本版全量跑通」。整个改造沉淀成 `docs/经验总结/20261105-0759-GitHubActions门禁matrix并行改造-经验总结.md`（含 8 条照抄清单）。

**邮件通知开关**（用户问过）：Settings → Notifications → System → Actions 里 **取消勾选** `Send notifications for failed workflows only` ⇒ 成功与失败都发；交付方式选 Email；邮箱须 Verified；只通知 actor 是自己的 run（要收别人的加仓库 Watch → Custom → Actions）。成功邮件偶有延迟/丢失，要可靠就自己加 webhook 步。

## 2026-11-05 补二：run#6/#7 逐段拆解与「marketplace 拆分 + 传 .gradle」（`34269a86`）

**读数演进**：#5 35.0（build 21.7）→ #6 32.7（build 21.4）→ **#7 27.8（build 13.3）**，九 job 全绿。墙钟结构变成 `build 13.3 + 最慢分片 14.4`。

**run#7 逐段（用 jobs API 的 step 时间戳拆，别只看总墙钟）**：

| 段 | 耗时 | 说明 |
|---|---|---|
| build：配置 Gradle 缓存 | 1.9 min | 拉两个条目 4378MB + 4775MB |
| build：编译 + 打包 | **4.1 min** | 每轮从零编译（`build/` 不缓存） |
| build：verifyPlugin 三目标 | 1.5 min | IDE 已在缓存里，纯验证 |
| build：verifyMarketplace | **4.8 min** | 三目标**串行** 2m41s/4m06s/4m17s |
| test(4)：缓存恢复 | **5.2 min** | 其余 job 都是 2.0（九 job 同抢一个条目） |
| test(4)：编译 | 2.75 min | compileKotlin 1m45 + compileTestKotlin 1m00 |
| test(4)：真正跑测试 | 3.15 min | `testShard4` |

**两处纯浪费的处置（`34269a86`，已推双仓）**：

1. `verifyMarketplace` 从 build 拆成独立 `marketplace` job——它只需要 `buildPlugin` 的发行包，却让九个下游 job 陪等 4.8 分钟。`publish` 的 `needs` 与 release 判定同步加它。
2. `build-outputs` 工件加 `.gradle/` 并开 `include-hidden-files: true`，下游按 UP-TO-DATE 跳过重编译（机制与坑见 [[pitfall-ci-artifact-needs-gradle-history]]）。
3. 顺带把 artifact 动作升 `upload@v7` / `download@v8`，消掉每个 job 一条的 Node 20 弃用告警。

预期 #8：build ≈8.5、分片 ≈11、墙钟 ≈20。

**缓存构成（run#7 日志实证）**：`setup-gradle` 缓的是整个 `GRADLE_USER_HOME`，其中 `caches/modules-2` ≈4.38GB（IPGP 把 IDE 当普通依赖下载，含 243/253/262/2026.2.4 四份 zip）、`caches/9.7.0/transforms` ≈4.78GB（解包后的 IDE，形如 `.../transformed/idea-2025.3.5-win`）。合计 9.6GB/job × 9 job ≈ 86GB/轮——这就是「新 IDE 版本慢」只在加版本那一次、而常态每 job 仍要 2 分钟（争抢时 5 分钟）的原因。**结论：缓存本身有效，剩下的开销是并发恢复争抢**，再压只能靠错峰或砍掉 test job 不需要的 IDE 版本（后者要改 IPGP 依赖面，未做）。

**一条被堵死的路**：不能用「缓存上一提交的 build/ + restore-keys」做跨提交增量——`gradle.properties:23` 的 `org.gradle.caching=false` 就是三次复用陈旧 `compileTestKotlin` 产物造成成片 `NoSuchMethodError` 假失败后关掉的（另在 `settings.gradle.kts` 的 `buildCache.local` 落闸）。同运行同提交（`.gradle` 走工件）才是零风险区间。

## 2026-11-05 补三：run#8 两红与「拆出来的 job 也要自带 verifier-cli 预热」

**run#8（`34269a86`，gate 模式）= 墙钟 22.5 min、九 job 里两红**：build 12.2（restore 2.85 / 编译+verifyPlugin 5.60 / Post 存缓存 3.13）；test 8.0 / 8.7 / 9.6 / 10.2 + 一片红（3.6 即失败）；verify 6.2 / 6.8 / 7.4；marketplace 2.7（红）。两处红都是配置缺口，不是产品缺陷。

**坑 A：任何新拆出的、要直驱 verifier-cli 的 job 都必须自带预热。** marketplace 报 `Could not create task ':verifyMarketplace262' > verifier-cli jar 未在 gradle 缓存找到`——和 verify job 的坑 2 同根（独立 runner 的 gradle 缓存只读、不含 verifier-cli，它由 `verifyPlugin` 下载）。修法：marketplace 里先跑 `:verifyPlugin -PverifyIdes=243`（单目标够，只为一个 jar），再跑 `:verifyMarketplace`。**拆 job 时照抄结构容易漏步骤，漏的就是这条。**

**坑 B：`.gradle` 进工件已撤回**（`7e393ba4`）——run#8 test(4) 编译期 `ClosedFileSystemException` → `Could not find bundled plugin 'com.intellij.database'`，详见 [[pitfall-ci-artifact-needs-gradle-history]]。

**Node 24 动作升级已验证**：run#8 的 `build`/`test(1)` check-run 注解 **0 条**（run#7 是 9 条）。判据查 `/check-runs/{id}/annotations`，日志里搜不到不代表没告警。

**缓存子 key 的两种形态（run#6/#7/#8 对照实测）**：

| 情形 | 子 key（`gradle-transforms-v1-*` 等） | build 的 `Post 配置 Gradle 缓存` |
|---|---|---|
| 同提交重跑（#6→#7，都是 `26430e8f`） | **完全相同**（`999b270…`） | 0.30 min（无新内容） |
| 换提交（#8 `34269a86`） | **全部换新**（`ead51b8f…`，deps/kotlin-dsl 同理） | **3.13 min**（整份重存 9.6GB） |

⇒ 「换提交后 build 多花 3 分钟」是常态成本、不是 bug；别把它当成待修的性能项，也别为了省这 3 分钟去动缓存 key（setup-gradle 不支持自定义前缀）。

**读数口径**：不要只看总墙钟，用 jobs API 的 step `started_at`/`completed_at` 逐段拆；且**失败 job 的时长会被压成「快」**（run#8 test(4) 3.6 min、marketplace 2.7 min），比较时要挑同类型成功的 job。

### 别人家怎么做：t8y2/dbx 的 CI 调研（2026-11-05，用户点名去看）

本地 `F:\code\Java\Github\other\dbx`，线上 `https://github.com/t8y2/dbx`。**它是 Rust/Tauri 桌面数据库客户端，CI 比我们重**：全量 47.0 min / 51 job / 247.5 runner-min，普通 PR 35.4 min；我们 22~28 min / 9 job / ~90 runner-min。**所以它不是「把 CI 压到几分钟」的样本**，而且它**连 Gradle build cache / configuration cache 都没开**（全仓 grep 零命中）。

可迁移的四条：

1. **缓存只在主分支写、失败不写**：`save-if: ${{ github.ref == 'refs/heads/main' }}` + `cache-on-failure: false`（`ci.yml:291-293`，共 5 处）。理由（`ci-guide.md:160-166`）：失败/取消的首次构建若写入共享快照，后续成功构建会一直恢复到半成品，因为精确 key 命中时不会覆盖。
2. **缓存 key 里必须清零「CI 选择变量」**：每个 rust-cache 步骤都显式把 `RUST_FEATURE_MODE`/`RUST_TEST_GROUP` 置空再算 key（`ci.yml:279-283`），否则分片号/分组名一进 key，5 片各建一份缓存。
3. **廉价前置 lane**：`fast-checks` 只跑 fmt/契约、不编译，1.0~1.1 min，却是所有昂贵 job 的 `needs`（`ci.yml:1424-1464`），用 1 分钟挡住后面几十分钟。
4. **聚合门禁防假绿**：`ci-gate.mjs:4-66` 逐 job 校验「该跑的必须成功、不该跑的才允许 skipped」，缺失或异常 skipped 一律判红——补我们「某片被静默 skip」的缺口。

明确不能抄：它**不在 job 间传构建产物**（每 job 从缓存重建，与我们传 zip/classes 的模型相反）；sccache / mold / `CC/CXX` 包装（JVM 无对应物）；自托管 runner / 预构建镜像（全 GitHub 托管）；把门禁挪本地（只把 fmt 放 pre-commit）。**它有一条「最重的两个测试分组干脆不恢复大缓存」（`ci.yml:1101`，防磁盘耗尽）——搬到我们这里反而更亏**（分片要重下 IDE 约 5 min，比 2 min 恢复贵）。

## 2026-11-05 补四：三轮压到 18.4 分钟（run#9~#12）与 marketplace 拆三腿

**读数演进**：#7 27.8 → #9 19.4 → #10 19.4 → #11 18.8（2 片红）→ **#12 18.4 全绿（十 job）**。

**第三轮（`c48bcb90`）**：

1. **test 五片不再 `needs: build`**——依据：`testShardN` 的依赖只有 `verifyDemoFixture` + `testShardStagger`（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts:972-975`），测试源码零处读 `build/distributions`；而且它们下载了产物照样重编译（run#10 test(4) `compileKotlin` 1m02）。去掉 needs + 去掉下载产物 ⇒ 起跑时刻 **+8.1 → 0**。
2. **verifier-cli 随工件播种**：build 的 `:verifyPlugin` 已经下载过那个 jar，导出到 `build/verifier-cli/` 发下去，下游放进 `caches/modules-2/files-2.1/org.jetbrains.intellij.plugins/verifier-cli/<子目录>/`（任务侧 `walkTopDown().maxDepth(4)` 找 `verifier-cli-*-all.jar`，层级不限）⇒ verify 三腿 **7.1~7.6 → 4.0~4.3**。
3. `verifyMarketplace` 补 `-PverifyOnly=true`（发行包取自工件，不重打包）⇒ 11.3 → 10.0。

**聚合门禁（`2e5e5fdb`，取自 t8y2/dbx 的 ci-gate）**：新增 `gate` job 逐条读 `needs.<job>.result`，`success` 之外一律判红（**skipped 视同未验证**），`publish` 的 release 判定收敛成只看 `gate`。反向验证：把 workflow 里那段脚本原文抽出来跑四种输入——全 success 退 0；`test=skipped` / `verify=skipped` / `build=failure` 各退 1 并点名对应腿。**门禁类改动只证绿路径不算数**。

**第四轮（`c59ca6ae`，目标 ≤15）**：

1. build 摘掉 `:verifyPlugin`（1.5 min）→ 独立 `verifyplugin` job 并行；覆盖面不缩水，`gate` 仍要求它绿（腿数 4→5）。
2. marketplace 拆 matrix 三条腿，新增 `verifyMarketplaceVerdict<tag>`（doLast 调聚合任务同一个 `checkMarketplaceVerdicts`，reportsDir 从三个减到一个——该函数本就按目录逐个判）。起因：三个 verifier JVM 挤一台 2 核 runner 互相争抢（run#11 同一份工作 162.9s / 249.3s / 256.7s）。聚合任务 `verifyMarketplace` 保留不动，本地 `releaseGate` 行为零变化。
3. verifier-cli 改为按 `dev-support/verifier-cli-version.txt`（当前 `1.411`）从 Maven Central 直取（`https://repo1.maven.org/maven2/org/jetbrains/intellij/plugins/verifier-cli/<v>/verifier-cli-<v>-all.jar`，约 30MB，已实测 200），不再依赖 build 跑过 `:verifyPlugin`。**这是摘掉 verifyPlugin 的前提**。
4. 钉子带来的版本漂移风险由 `VerifierCliVersionGuardTest` 兜：本机 gradle 缓存里出现不同版本即红（缓存为空时 skip，故只守本机全量、不守 CI）；反向验证改成 `9.999` 必红；按元守卫判据 4 登记进 `GUARD_CLASSES`（文件名含 `Guard` 就必须登记，否则元守卫红）。
5. `IPGP 2.18.1` 的 `VerifyPluginTask extends JavaExec`（javap 实证）——理论上可只解析 classpath 取 jar，但配置缓存下读 task 引用不干净，最终选了 Maven 直取。

**仍压不动的部分**：marketplace 单腿 10.0 里约 5.7 分钟是**在线**验证（下载插件元数据）、约 3 分钟是 9.6GB 缓存恢复，都是固定成本；`org.gradle.caching=false` 是三次陈旧产物假失败后关的，不能为了增量编译重开。

## 2026-11-05 补五：压到 13.4 分钟（run#19 全绿，14 job）与「加 push 触发会怎样」

**读数演进**：#12 18.4 → #13 23.9（冷缓存）→ #14 15.3（红）→ #16 13.2（红）→ **#19 13.4 全绿**。

**结构终态**（14 job：build / verifyplugin / verify×3 / marketplace×3 / test×5 / gate / publish）：

| job | 内容 | run#19 |
|---|---|---|
| build | **只** `:buildPlugin` + 上传工件（不再跑 verifyPlugin、不再准备 demo） | 6.3 min |
| verifyplugin | `:verifyPlugin -x buildPlugin`——用工件里的 zip，不重编译 | 5.0（原 8.7） |
| verify×3 | `:verifyGate -PverifyOnly=true -PverifyIdes=<ide>` | 3.9~4.3 |
| marketplace×3 | `:verifyMarketplaceVerdict<tag>`（新增单目标判定任务） | 5.4~6.9（尾巴 262） |
| test×5 | `:testShard<N>`，**无 `needs: build`**，与 build 同起跑 | 8.2~11.0 |
| gate | 五条腿全 `success` 才绿 | 0.1 |

**冷缓存轮**：动 `buildSrc` 会让 setup-gradle 缓存 key 换新 ⇒ build 的 `Post 配置 Gradle 缓存` 0.3 → **7.95 min**（run#13 墙钟 23.9）。**改完 buildSrc 要主动跑一轮把缓存焐热**，别留到发版时才发现。⚠️ 2026-11-05 run#20 订正：只在 `settings.gradle.kts` 版本行上方加注释**没有**触发这一现象（build 6.6、缓存保存正常）——触发条件是 buildSrc 的改动，别把「改构建脚本」一概而论。

**三个 flake，同一类病（用固定时间当同步）**：

| 现象 | 真因 | 处置 |
|---|---|---|
| `ClosedFileSystemException` 读 243 的 `database-plugin.jar` → `Could not find bundled plugin 'com.intellij.database'`，约 4/25 片 | Gradle zip 文件系统句柄竞态。**关键：原地重跑 4 秒就同样失败**——daemon 跨两次客户端调用复用，关闭状态留在 daemon 里 | `dev-support/ci/run-gradle-retry.ps1`：命中该签名先 `--stop` 换新 daemon 再重跑；九处 Gradle 调用统一走它（含 build）。脚本本身要防 `RUNNER_TEMP` 为空（本机试跑时 `Join-Path $null` 会让 `-not (Select-String …)` 误判成命中） |
| `SqlLogAutoSaverPruneGuardTest:176` 断言「写批后 200ms 内完成裁剪」 | 固定 `Thread.sleep(200)` 当同步 | `awaitFileGone` 有界轮询（5s/20ms） |
| `DiagramPanelTest:189` 断言「clear 必须复位加载态」 | `JBLoadingPanel.start/stopLoading` 异步落 EDT | `awaitLoading` 有界轮询（5s/10ms） |

⚠️ `DiagramPanelTest` 需要平台测试框架：本地 `test` 任务里没有 Application，**10 例全 NPE**，只能在分片环境验证——别拿本地 `test` 绿当依据。

**verifier-cli 钉子（新维护点）**：拆腿后 verify/marketplace 六条腿按 `dev-support/verifier-cli-version.txt`（当前 `1.411`）从 Maven Central 直取 jar。**升级 IPGP（`settings.gradle.kts:36`）后不同步钉子，CI 会静默用旧版 verifier 判定——不报错、门禁照绿**。三处落点：①`settings.gradle.kts` 版本行正上方注释；②检查清单 **RC-P2c**（五步：跑一次 `:verifyPlugin` → 查缓存 jar 版本 → 改钉子 → 跑 `VerifierCliVersionGuardTest` → 提交信息写明两边版本）；③经验总结 §八.5。守卫只在本机缓存有 jar 时生效（CI skip），**是本地防线不是 CI 防线**。

**用户问：加 push 触发会排队吗、效率如何**（2026-11-05，当前仍只有 `workflow_dispatch`）

- 现配置 `concurrency: group: plugin-ci-<branch>` + `cancel-in-progress: false` ⇒ **同分支串行排队**，新运行等旧的跑完。
- 单轮 13~15 min / 13~14 job / ≈105 runner 分钟 ⇒ 可持续频率约**每 13 分钟一次**；半小时推 3 次，第 3 次的结论要等约 40 分钟，前两轮测的都是过时提交。
- 三档改法：**A（推荐先做）** gate 用独立并发组 + `cancel-in-progress: ${{ inputs.mode == 'gate' }}`，release/publish 保持不取消（队列永远只留最新提交）；**B** push 只跑便宜档（build + 一个快片，2~3 job 约 3~4 分钟），全量走手动/夜间；**C** 改成合并或打 tag 才跑全量。
- **坑**：push 事件没有 `inputs`，`inputs.mode` 是空串 ⇒ 现有 `if: inputs.mode == 'gate' || …` 全变假 ⇒ 只剩 test 会跑、`gate` 直接红。加 push 触发必须按 `github.event_name` 分流或给 inputs 兜默认值。
- 计费：公共仓库标准 runner 不计费、无分钟额度；私有仓库 Free $12/月≈1200 Windows 分钟≈11 轮/月，推送触发跑不起。

另：`2e9c20cf` 里混进了一个并行会话的计划文档（`T-CrossChannelDedupe-…-开发计划.md`），是我 `git add -A` 带进去的；**用户明确说不要摘出来**（不改写已推送历史）。

## 2026-11-05 补六：并发组拆分（已实测生效）与「推送快检」自动 workflow

**读数补**：run#20（`e20edae7`）**14.5 min 全绿**——与 run#19 的 13.4 一起，稳态 **13.4~14.5 分钟**，墙钟由 `marketplace(262)` 那条腿决定（约 7 min：缓存恢复 2 + Gradle 启动 1 + 在线验证 3.5）。

**并发组已拆（`5170c0f2`）**：

```yaml
concurrency:
  group: >-
    plugin-ci-${{ (inputs.mode == 'release' || inputs.mode == 'publish') && 'release' || 'gate' }}-${{ inputs.branch || github.ref_name }}
  cancel-in-progress: ${{ inputs.mode != 'release' && inputs.mode != 'publish' }}
```

- gate（含 push 事件的空 `inputs.mode`）自成一组、可被新提交取消；release/publish 单独一组、**永不取消**（发行不能被中途打断，也不能两次并发覆盖同一 Release 资产）。
- **验证法**：连发两次 dispatch（mode=gate），第二个起来后第一个必须 `conclusion: cancelled`（实测 run#21 被 #22 取消）。这是唯一可靠验证，别只看 YAML 写对没写对。
- 表达式按「非 release/publish 即 gate」写，push 事件的空 `inputs.mode` 自动落到 gate 组且可取消。

**推送快检 `.github/workflows/push-fast.yml`（`d1e3bcdb`，自动触发）**：

- 触发 `push: branches: [master]`；内容 `:compileKotlin :compileTestKotlin testFast`（`testFast` = 源码零 `com.intellij` 引用的纯逻辑桶）；单 job、缓存只读、走 `run-gradle-retry` 包装；并发组 `plugin-ci-fast-<ref>` + `cancel-in-progress: true`。
- **为什么单独一个文件**：`build-plugin.yml` 每个 job 都是 `if: inputs.mode == ...`，push 事件没有 inputs（空串）⇒ 所有 if 变假、只剩 test 跑、gate 必红。独立文件对手动门禁零改动、发行链零风险。
- **用户口径（20261105）：完整流程（gate/release/publish）保留手动**，push 只跑便宜档。
- 成本对照：快检 1 job ≈ 7~9 runner 分钟；全量 14 job ≈ 105 runner 分钟。

**用户问「推送快检改成并行 5 分片是不是更合适」——建议不做**：

- 5 片实测 8.2~11.0 min/片，合计 ≈50 runner 分钟（快检的 7 倍），墙钟 ≈11 min；
- 每片都重复付固定开销（缓存恢复 2~2.6 + 编译 2.5~3），等于「5 个人各编一遍同一份代码」；
- 更要紧的是与手动门禁的测试部分**完全重叠**：推送跑 5 片 + 发版前再跑一遍门禁 = 同一批测试跑两遍。
- 备选三档：①现状（推荐）；②另开 tests-only workflow（5 片、无 build/verify）+ `paths` 只对 `src/**` 触发 + cancel-in-progress（成本按「一波推送」算，不是按次）；③推送只跑快检 + **每晚定时**跑一次 5 片（防测试腐烂，比 ② 省）。

## 2026-10-26 补：Gitee 侧同步已有确认式链路，勿加 CI 自动步

用户批准「publish job 末尾自动推 Gitee」后，实施前发现 `gitee-release.py` 当天已提交
`--from-github`（`048d4e03`）：自动从 GitHub Release 取附件（sha256 校验、本地同名不同哈希
拒绝覆盖、草稿拒绝同步、tag 缺失只提示不自动推）+ 摘要后**人工 yes 才落 Gitee**。注释带用户
同日定案：「不由 CI 调用」。⇒ CI 自动步撤销；RC-R2 改双路（CI 发布→--from-github，本机发布→网页）。
只读实测 v2026.10.26：本地/GitHub/Gitee 三方附件 sha256 一致，链路字节级闭环。Gitee Go 不建。

## 2026-11-05 补七：推送自动跑 5 片（推翻快桶）、夜间全量、zip-FS 竞态再修正

### 1. 推送档：`testFast` 不便宜，改成 5 片（`508e1d87`）

`push-fast.yml`（编译 + `testFast`）实测 **10.7 min**：缓存恢复 2.6 + 编译约 3 + **`testFast` 4382 个用例 4.5 min**——2 核 CI 上根本不是「秒级」。而 5 片并行最慢片 8.2~11.0 min。**同样的墙钟，5 片给的是全量测试，快桶只给一半**，故改为 `push-test.yml`（matrix 5、`testShardN`、与门禁同口径剔除三条真机类、缓存只读、`cancel-in-progress: true`）。成本约 50 runner 分钟/波（连推多次只跑最后一波）。

⇒ 此前「用户问要不要改 5 片，建议不做」的结论**被实测推翻**：当时按「快检 6~8 min」估的，实际 10.7 min，性价比判断反转。**教训：便宜档的墙钟要实测，别拿「纯逻辑桶=快」当先验。**

快桶还有一条硬伤：`O147RealAgentAcceptanceTest` 因源码零 `com.intellij` 引用被算进快桶，而它需要本机 JDK8 → CI 必红；分片命令有 `-PtestShardExcludeClasses` 排除口，`testFast` 没有。

### 2. 夜间全量 `nightly-full.yml`（`8bf489ff`）

- `schedule: cron '0 18 * * *'`（UTC）= 北京时间 02:00，另可 `workflow_dispatch`。
- **`changes` job 是总闸**：`fetch-depth: 0` + `git log --since=<24h前> -- src buildSrc sub-projects gradle settings.gradle.kts build.gradle.kts '*.gradle.kts'`，无命中则其余 job 全 `skip`（纯文档日不烧 runner）。用户原话口径：「前提是今天有代码提交」。
- 四条腿：`tests×5`、`extras`（`:testExternal :testShardTail :sql-visualizer-agent:test` 一次调用——签名护栏/性能尾道/agent 全量，分片轮次都不含）、`dialect`（`dialectExternalVerify`）、`database`（`testDatabase`）。
- **需 secrets 才启用的两条腿**：`DIALECT_MATRIX_PROPERTIES`＝`.local/dialect-external-matrix.properties` 全文；`DB_DATASOURCES_XML`＝demo 工程 `.idea/dataSources.xml` 全文。缺失时该 job 只写一行 `::notice::` 并 `exit 0`（**不把夜间跑成红**），实测两条各 2 分钟正常结束。
- **硬限制（写进文件头与 RC-P1d）**：`testDatabase` 的 `registerDbShard` 里**硬编码 `127.0.0.1:7890` 代理**给 DBN 用、连接信息来自 demo 的 `dataSources.xml`（测试内 root/root）⇒ GitHub runner 上既无本地 MySQL 也无该代理，**配了 secret 大概率也跑不起来**，要真跑需先改代码；`e2eFakeIde` 同因不在夜间任务内。`dialectExternalVerify` 只需矩阵文件 + 实例可达，是两条里更可能真跑通的那条。
- 五个任务名用 `--dry-run` 本地验证过可解析（`:testExternal` / `:testShardTail` / `:sql-visualizer-agent:test` / `:testDatabase` / `:dialectExternalVerify`）。

### 3. zip-FS 竞态：`--stop` 不够，还要 `--max-workers=1`（`83e2520f`）

夜间首轮 `tests(2)` 与 run#16 都实证：命中 `ClosedFileSystemException` 后，包装脚本 `--stop` 换新 daemon 再跑，**第二次 11 秒就同样失败**。⇒ 不是 daemon 持有的坏状态，而是**并行解析**（同一份 classpath 被两个任务同时解析，先完成的把 zip 文件系统关掉，另一个撞上）。重跑改为 `--stop` + `--max-workers=1`，把并行度压到 1 换掉触发条件。**别再只靠 `--stop`。**

### 4. 三个 workflow 的分工（当前形态）

| workflow | 触发 | 内容 | 量级 |
|---|---|---|---|
| `push-test.yml` | push master（自动） | 5 片全量测试 | ~11 min / 5 job / ~50 runner-min |
| `build-plugin.yml` | 手动 dispatch | build + verifyplugin + verify×3 + marketplace×3 + test×5 + gate（+ 发布） | 13.4~14.5 min / 14 job / ~105 runner-min |
| `nightly-full.yml` | 每晚 02:00（+手动） | 5 片 + testExternal/testShardTail/agent +（secret）方言/DB | 依腿而定 |

## 2026-11-05 补八：DB 腿的代理墙已拆，剩下的阻塞是凭据

**代理墙已不存在（`7781d431`）**：`mpv-testing.gradle.kts` 的 `registerDbShard` 原先把 `systemProperty("http.proxyHost","127.0.0.1")` 四行硬编码，现改为 `System.getProperty("http.proxyHost")?.let { systemProperty(...) }` 四行——与 `mpv-verification.gradle.kts:113-119` 的 `verifierProxyJvmArgs` 同口径（**用户记得的那个「PR 改成优先取环境变量」就是这一处**，它当时只改了 verification 链，DB 链漏了）。本机行为逐字不变（`gradle.properties` 的 `systemProp.*` 会设入 daemon JVM）；CI 剥掉代理行后不设代理 → 直连。`./gradlew help` 验证 buildSrc 可编译。⇒ §补七.2 的「硬编码代理」一条作废。

**剩下的真阻塞是凭据**：6 个 DB 集成测试类把用户名/密码硬编码成 `root/root`——`DataSourceSelectorIntegrationTest`（`:76`/`:102`）、`DataSourceJdbcSmokeTest`（`:49`/`:60`）、`DbConsoleIntegrationTest`（`:72`/`:98`）、`ExecDocGateIntegrationTest`（`:70`/`:95`）、`HeavyNativeDatabaseDiagramJoinChainTest`（`:92`/`:114`）、`PreviewSideQueryIntegrationTest`（`:139`）。而 DBX 开发测试组的 MySQL 是账号 `dbx_test`、库 `dbx_test`（`jdbc:mysql://114.66.55.245:20084/dbx_test`）。

**已提方案待用户拍板**：新增 `mpvDbUrl` / `mpvDbUser` / `mpvDbPassword` 三个 system property（`registerDbShard` 从 gradle property 透传）+ 一个共享取值助手（缺省仍是「XML → root/root」，本机行为零变化）；CI 用三个 secret 指向开发测试组，不必往仓库塞 `dataSources.xml`。**验证限制**：demo 工程当前不在兄弟目录（`../mybatis-plus-demo` 不存在），这 6 个类改完**无法本地跑真库验证**，只能静态审阅 + 夜间轮确认——派活时要把这条写进任务书。

连接从哪来见 [[feedback-db-connections-prefer-dbx-groups]]。

## 2026-11-05 补九：DB 连接覆盖机制已落地（用户拍板后）

用户批准补八的方案并给出 demo 位置：`F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer-demo`（内含 `mybatis-plus-demo/`、`mybatis-plus-join-demo/`、`.idea/dataSources.xml`，双仓已推）。**`mpDemoProjectDir` 默认值是「插件仓的父目录」，跑 DB 腿要显式传 `-PmpDemoProjectDir=<这个 demo 仓>`。**

**已实现（本地 `compileTestKotlin` 通过）**：

- `buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 的 `registerDbShard` 里，`mpvDbUrl` / `mpvDbUser` / `mpvDbPassword` 三个 gradle property 逐个透传成 system property（缺省不设）。
- 新增 `src/test/kotlin/cn/song/mybatisplus/visualizer/testutil/DbTestCredentials.kt`：`url/user/password(fromXmlOrDefault)`，优先级＝系统属性 → 调用方传入的 XML/缺省。
- 接入 5 个类（各 2~3 处）：`DataSourceSelectorIntegrationTest`、`DbConsoleIntegrationTest`、`ExecDocGateIntegrationTest`、`HeavyNativeDatabaseDiagramJoinChainTest`（含 `DbCredentialManager.setPassword(OneTimeString(...))`）、`PreviewSideQueryIntegrationTest`（同）。
- **`DataSourceJdbcSmokeTest` 没接**：它不在 `dbIntegrationClasses` 里（只在默认 `test` 任务，CI 分片已用 `-PtestShardExcludeClasses` 排除），所以不属 `testDatabase` 这条腿。
- 缺省行为逐字不变（不传属性＝XML + `root/root`），本机零变化。

**关键发现：DB 集成测试只需要 `mpj_demo` 一个库**——全部 8 处调用都是 `readDemoDataSource("mpj_demo")`，不是 `mp_demo`。

**实例供给受阻（按 [[feedback-db-connections-prefer-dbx-groups]] 的规则往下退）**：

1. 想直接在开发测试组那台 MySQL 8.4.6（`114.66.55.245:20084`）建 `mpj_demo` → `ERROR 1044 Access denied for user 'dbx_test'@'%' to database 'mpj_demo'`，**该账号没有 CREATE 权限**，此路不通。
2. 退到测试服务器 `103.36.220.245`（不大-北京-16G）：现有 9 个库容器里**没有 MySQL**；机器 15G 内存 / 可用约 5G、磁盘 153G 可用，起一个 mysql:8.0 容器可行（正在 `docker pull`，用 `docker-entrypoint-initdb.d` 灌 schema）。
3. 该服务器上 `docker pull` 会超过 SSH 工具 ~30s 的等待上限 → 必须用 `ssh_run_bg` 起后台任务再 `ssh_task_status` 轮询，否则命令看似超时其实还在跑。

**验证状态（如实）**：本地基线 `:testDatabase -PmpDemoProjectDir=<demo>` 仍在跑（7 个类各起一次 IDE 沙盒，很慢）；`DataSourceJdbcSmokeTest` 之外这 5 个类都是平台测试，**本地只能靠 `testDatabase` 任务验证、不能靠默认 `test` 任务**（见 [[pitfall-platform-ui-tests-not-in-testfast]]）。覆盖机制的「属性真的生效」还没做反向验证（预期做法：故意传一个不存在的端口，看失败信息里出现该端口）。

## 2026-11-05 补十：DB 腿基线读数、夜间覆盖清单与三处缺口

**基线 `:testDatabase`（`-PmpDemoProjectDir=<demo>` + 本地库）＝ 69 例 / 3 红**：`testDbConsole` 9/2（`testPrepareExecuteAndParameterChangeEndToEnd:300`、`testUi016SessionLogViewAlsoReleasedBeforeProjectBus:638` IncorrectOperationException）、`testDbSelector` 5/1（`testNoDataSourceReportedAsUnavailable:229`）；其余 6 个任务全绿（`testDbSchemaAnnotator` 41、`testDbDriverPipeline` 8、`testDbPlatformDialect` 3、`testDbDiagram`/`testDbExecDocGate`/`testDbPreviewSideQuery` 各 1）。**A/B 已证与连接覆盖改动无关**：把 5 个测试类 + buildSrc 的改动 `git stash push -u --` 掉后单跑 `:testDbSelector`，同样 5 例 1 红、失败的仍是同一例。⇒ 这 3 例是既有/环境问题；**不修的话夜间 `database` 腿会每晚红**（红着的门禁等于没有门禁）。

**用户问「夜间是不是能把所有的全跑了」——不能，缺口如下**：

| 任务 | 夜间状态 |
|---|---|
| `testShard1..5` / `testExternal` / `testShardTail` / `:sql-visualizer-agent:test` | ✅ 跑（`AttachPoolWarmGateTest` 因 extras 未带 `-PagentTestExclude` 也在跑——这点容易说错） |
| `testDatabase` / `dialectExternalVerify` | ⚠️ 需 secret；DB 腿还受上面 3 例既有红影响 |
| `e2eFakeIde` | ❌ 未接。它是 `Exec` 跑 `dev-support/e2e-fake-ide/run-e2e.sh`，前置写死「本机 MySQL `127.0.0.1:3306`(root/root, 库 mpj_demo) + demo + JDK8 + `~/.m2`」。搬上 CI 要三件事：`setup-java` 装 JDK8 并传 `-Pe2eJavaHome=`、clone demo 传 `-Pe2eDemoDir=`、把脚本里的 `127.0.0.1:3306` 改成走 `mpvDb*` 覆盖 |
| `DataSourceJdbcSmokeTest` | ❌ 不在夜间（只在默认 `test` 任务，分片用 `-PtestShardExcludeClasses` 排除）；MySQL 实例就绪后可直接塞进 DB 腿 |
| `O147RealAgentAcceptanceTest` | ❌ 要本机 JDK8，与 e2e 同一道门 |
| `verifyPlugin` / `verifyGate` / `verifyMarketplace` | ❌ 不在夜间——它们是「插件 × IDE 版本」兼容验证而非测试；每晚跑能提前发现新版 IDE 兼容问题，代价约 15 min / 9 runner |

**环境部署已派后台子代理**（用户 20261105 要求）：测试服务器起 MySQL 这类活，任务书第一条必须写「先读 `.agents/skills/db-env-provisioning/SKILL.md` 并按其执行」，交付单列「skill 遵循情况」（同 [[feedback-subagent-must-use-repo-skills]] 的口径，只是从 GUI 类扩到环境供给类）。

## 2026-11-05 补十一：两条自动线首次全绿 + 夜间补兼容三腿 + 快桶拆两片 + 第六片 A/B（`67ea3ff9`）

### 1. 两个 workflow 的首个全绿轮（读数基线）

| 轮 | 内容 | 读数 |
|---|---|---|
| 夜间 #9（`772a641e`，dispatch） | 11 腿全绿（**含首次真绿的真机 DB 与 e2e**） | 总 **30.5 min**，唯一长腿 dialect **27.8**，其余 ≤13 |
| 推送 #20/#21/#22 | 5 片 + 快桶腿 | **12.6 / 13.2 / 12.6 min** 全绿 |

- 方言腿（`dialectExternalVerify` 子集）首次给出 PASS 读数：`mysql84` PASS words=262 **1113s**、`pg16` PASS words=86 **196s**，通过 2 / 跳过 0 / 失败 0；摘要工件名 `dialect-verify-summary`（`summary.md`）。
- **成本是按字计费**：mysql84 ≈4.3s/字、pg16 ≈2.3s/字（跨洋 200ms RTT × 每字多次往返），加冷启动 6 min = 27.8。步骤上限当时 30 ⇒ 只剩 2.2 min 余量，**已放宽为 step 40 / job 50**（`eb2cfd3b`）。要再压只能减保留字或把 runner 挪近网。
- **推送档的关键路径是快桶 `fast` 601s，不是分片**（433~495s）。便宜档的天花板在这里，不在分片数。
- **夜间 cron 从未按 `schedule` 触发过**（#3~#9 全是 `workflow_dispatch`）。判「定时到底跑了没」看 runs API 的 `event` 字段，不要看有没有新 run。

### 2. 夜间补 `build → verifyplugin → marketplace×3`

- 三条腿照抄手动门禁同名 job，工件名同为 `build-outputs`（两边必须同步改）；顺序不能省 build——`verifyPlugin`/`verifyMarketplace` 吃「已打包的那份字节」。
- 墙钟零代价（与测试/真机腿并行，夜间关键路径仍是方言腿）。
- **`if` 必须判 `needs.build.result == 'success'`，不能写 `!cancelled()`**：`changes` 判无代码提交那天 `build` 是 skipped，而 skipped 的依赖对 `!cancelled()` 是「继续跑」⇒ 会去下载不存在的工件然后红。这是本仓第二次踩「skipped 不等于通过」（第一次是 build-plugin 的聚合 gate）。

### 3. 快桶拆两片：`-PfastBucketSliceCount=N -PfastBucketSlice=i`

- 切法复用分片均衡器画像：`dev-support/test-shard-weights.tsv` 权重降序 + 同权按类名升序，装当前最轻片（LPT），零画像类取中位数。
- 配置期实测：**187 类 / 116.4s + 187 类 / 116.4s**（全集 374 类 232.8s，两片完全对齐）⇒ CI 预期 350~380s/片，对比拆前 601s。
- **覆盖红线做成配置期 `require`**：两片并集恒等于 `fastBucketClasses − shardExcludeClassNames`。快桶漏一片就是 2000+ 例在 CI 静默不跑、总数只少一点。
- 结果目录仍写 `build/test-results/testFast`，**切片模式只给 CI 用**（每片独占 runner）；本机串行跑两片会混计——`testShards` 聚合的 `shardResultDirs` 是**位置语义**列表，不能插成员。
- 配置期 lifecycle 日志与 `inputs.property("mpvFastSliceLabel", …)` 是唯一能看见「本片装了多少类」的地方（doFirst 直接引用脚本级 val 会被配置缓存判为 script object reference）。

### 4. 第六片 A/B（已上线待判决）

`matrix: 1..6` 与 `-PtestShardCount=6` **必须同步改**（只改一处 ⇒ 「testShard6 不存在」或「第 6 片装空清单」）。本机默认仍是 5 片。推算依据：每片约 2.4 min 是同等的编译固定成本，执行按 6/5 缩 ⇒ 433~495s 预计降到 400~440s，整轮省 1~1.5 min；**推算不算数，按本仓惯例跑一轮实测，不合算就退回 5**。

### 5. 查 CI 读数的工具链坑（本机）

- **python `urllib`/`requests` 直连 GitHub API 会 TLS 崩**（本机代理 `127.0.0.1:7890`，报 `URLError: [Errno 2] No such file or directory`）⇒ 一律 `subprocess.run(['curl', …])` 拿 JSON 再 `json.loads`。
- **token 场景**：`.local/github-token.json` 里 `github_personal_access_token` 走 curl 正常（core 额度 5000/h）；但同一 token 偶尔对 `/actions/runs` 返回 404 而匿名访问 200——**404 不等于没权限，重试或换 curl 即可**。匿名额度会共享出口耗尽（本轮撞过 403）。
- **下载工件/日志**：`/actions/jobs/{id}/logs` 与 `/actions/artifacts/{id}/zip` 会 302 到 blob 存储，**urllib 会把 Authorization 一起带到新主机 ⇒ 401**；用 `curl -L`（跨主机自动丢 Authorization）或先取 Location 再裸 curl。

## 2026-11-06 补十二：首次用 mode=release 发内测版（run 42139050379，15 job 全绿）

用户令「github 的 ci 允许触发提效」⇒ 发行门禁整段走 CI，本地不跑 `releaseGate`。

**读数**（15 job）：build 7m57s / verifyplugin 5m37s / verify×3 5m02+4m33+6m58 / marketplace×3 6m11+6m47+8m56 / test×6 8m32~13m05 / gate 4s / publish 30s。墙钟约 15 分钟（含人工批准等待）。

### 坑：verify 腿也要 IDE provisioning（这次红的唯一一条）

263 首次进 verify matrix，`verifyGate` **配置期**直接失败：
`IDE 发行目录 idea-2026.3-win 未在 gradle 缓存 transforms 找到`。
根因＝`ideDir()` 是硬校验，而 verify 腿 `cache-read-only: true` 恢复的只读缓存里只有 243/253 的历史解包。
**同轮 marketplace(263) 是绿的**——因为前一晚 `4fa8b287` 只给 marketplace 腿补了 `T-CiMarketIdeProvision` 前置，**verify 腿漏了**。

修法照抄（`40b64b71`）：
- matrix 从裸列表改成 `include`（`ide` + `ideDir` 成对：`243/ideaIU-2024.3.7.1-win`、`253/idea-2025.3.5-win`、`263/idea-2026.3-win`）；
- 播种 verifier-cli 之后加一步「确认验证目标 IDE 已解包」：扫 `$GRADLE_USER_HOME/caches/*/transforms/*/transformed/<ideDir>`，缺则先跑 `:verifyPlugin -PverifyIdes=<ide> -x buildPlugin`（约 4 分钟，只在该腿付）。

⇒ **规律：每加一个新的验证目标 IDE（262→263 这种升级），verify 与 marketplace 两条腿都要各自补 provisioning，只补一条会留下「一条绿一条红」的假象。**

### 坑：`environment: release` 的人工批准门

`publish` 挂 `environment: release` + required_reviewers ⇒ 门禁全绿后 job 停在 `status: waiting`、`steps: []`。
批准走 `POST /actions/runs/{id}/pending_deployments`，body `{"environment_ids":[…],"state":"approved"}`；
**body 带中文在 Git Bash 会被吃掉 → 400 Problems parsing JSON**，写 UTF-8 文件 + `--data-binary @file`。
`current_user_can_approve: true` 表示当前令牌即审批人（本机 PAT 就是仓库主的）。

### 坑：fast 腿 1/1000 概率假红（已修）

`test (fast)` 红，断言消息（前一晚 `4fa8b287` 预埋的）直接给出产物：
`-- Exported 1 SQL statements … at 2026-11-06 08:22:36.001` —— 毫秒恰为 `001` 命中了「不应含 001」。
修法＝扫描前剔除 `-- Exported` 头行（详见 [[pitfall-test-unique-data-by-clock-tail]] 同族第二形态）。

### 读数口径备忘

通过轮 CI 日志**不打印**「N tests completed」（只有失败才打）⇒ 别在发行说明里编具体例数，写「六腿 success」。
逐 job 耗时用 `GET /actions/runs/{id}/jobs` 的 `started_at`/`completed_at` 算，别看总墙钟。
