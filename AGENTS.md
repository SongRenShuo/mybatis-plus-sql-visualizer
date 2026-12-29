# AGENTS.md（仓库级代理与贡献者指令）

本仓由多会话并行开发（多工作树 + 子代理车道）。开始任何改动前，按顺序读：

1. **改代码前先读 [`docs/LESSONS.md`](docs/LESSONS.md)**——教训账本，每条都是带证据的复发规则；Seen 满 3 天的已固化进 [`docs/规范/编码与验收标准-规范.md`](docs/规范/编码与验收标准-规范.md)，审查与收口逐条对照。
2. **跑任何 Gradle 命令前先过并行登记表**——`python C:\Users\USER\.zcode\cli\parallel_tasks.py check` → 有活跃任务先 register/done（禁裸 done）；构建并发上限 2 路，禁降片。
   **耗时命令一律后台启动**（全局 AGENTS.md §执行纪律 E1，2026-11-23 用户复述「新会话经常不遵守」）：`./gradlew` 测试/构建、`mvnd` 编译、`runIde`、依赖安装这类超过约 20 秒的命令必须用 Bash 工具的 `run_in_background: true` 启动，完成靠 task-notification 继续；禁止 `sleep` 等待、禁止 `sleep` 轮询日志、禁止前台跑完再睡。撞锁/撞缓存记录证据交回收口阶段复跑，不许空等。
   **全量门禁交 CI，不占本地**（2026-11-29 用户令）：`testShards`（5 分片）与 `verifyGate` **不在本地跑**——推 master 让 `push-test.yml` 自动跑；本地只保留 `compileKotlin`/`compileTestKotlin`、定向 `--tests`、`testFast`。本机 6C12T/32GB，全量单轮 10~27 分钟、Commit 峰值冲 66~74GB，期间并行会话的定向测试被挤死、用户的 IDE 也被拖慢；本机分片受测试链限流（同时只有 2~3 片在跑，见 `buildSrc` 的 `mpv-testing.gradle.kts` T-ReleasePerf9），CI 上 5 片不受限地并行（11~13 分钟），同一 head 的失败集合逐条一致，结论等价而更省。特性分支（不在 master）要全量结论走 `build-plugin.yml` 的 `workflow_dispatch`（`mode=gate`）。细则与读 CI 结论的三个要点（按 job 拆 / 分片号会漂要按用例名比对 / 区分本轮引入与既有红）见 [`docs/开发流程-派活与验收清单.md`](docs/开发流程-派活与验收清单.md) §三。
3. 定向测试纪律、验收清单（含 not run 条款）、派活模板、**长任务后台执行口径（后台跑 + 完成通知，主控禁 sleep 轮询，后台脚本必须带 curl `--max-time` / 循环上限 / 工具 `timeout` 三重边界）**：[`docs/开发流程-派活与验收清单.md`](docs/开发流程-派活与验收清单.md)（口径见 §四之一）。
4. 行为域文档（子系统职责与 source of truth）：[`docs/架构设计/`](docs/架构设计/) 下 `子系统-*.md`；改契约必须同批更新归属文档。
5. 文档写现状，提案写进 `docs/开发计划/`；新缺陷/教训在收口后补记 `docs/LESSONS.md`（规则一句话 + hash 证据 + Seen 计数，不写流水账）。
6. **「提交即回填」**：`src/main` 用户可感改动随提交回填 `CHANGELOG.md` 的 `[Unreleased]` 段（一句一条，带提交哈希）；发行批只做核对不做补账——发行时漏账不可再靠发行批兜底。
7. **`update/update.json` 只有用户本人能改**，助手与子代理一律不动此文件。
8. `docs/变更记录.md` 的发行条目随发行提交落账，不攒批。
9. **对外动作须用户明确授权**：push 任何远端、建 tag、发行、上传 Marketplace、外发内容（公众号/群/评论/issue）均不得自动执行；合流（dev↔master、insight→dev）同样等用户点名。**限缩**：清单不扩不缩；清单外可逆动作（改文档/规范/脚本/测试）自决留证、可纠偏，不问「要不要我做 X」；UI 形态按 L12；push/tag/发行/Marketplace/外发/合流不可逆。
10. **推送 GitHub 一律走项目令牌，禁裸 `git push github`**（用户 2026-10-25 纠正、2026-11-06 复发一次）：裸推会走 `credential.helper` 指向的 Git Credential Manager，**弹 GUI 抢焦点**、可能常驻不退，且用户会被迫手点。
    - 正路：`powershell -NoProfile -ExecutionPolicy Bypass -File dev-support/push-all.ps1 -Branch <分支>`（`-All` 三支 / `-Tags` / `-GiteeOnly` / `-DryRun`）。脚本已固定三件事：令牌读 `.local/github-token.json` 的 `github_personal_access_token`、命令行 `-c credential.helper=` 置空绕开 GCM、GitHub 段代理探测不通则回落直连。
    - 手工等价写法：`git -c credential.helper= push "https://x-access-token:<token>@github.com/SongRenShuo/mybatis-plus-sql-visualizer.git" <ref>`（令牌从 `.local/github-token.json` 读入变量，别写进命令行历史）。
    - **调 GitHub API 也别用 `git credential fill` 取令牌**（同样会问 GCM）——直接读 `.local/github-token.json`。
    - 判定读数：日志里出现 `x-access-token:***@` 且全程无弹窗才算走了令牌通路；看到裸 `git push github` 就是又滑回 GUI 凭据了。
11. **上下文预算是资源**：>300 行的文件先 grep 定位再精确读，不整篇读；一轮要读多个文件先派子代理；**子代理只回结论、路径与读数，原文不许搬回主线程**——主线程的上下文留给决策，不留给搬运。
    - 复核者看：本轮有没有整篇读完 300+ 行文件、有没有把源码原文贴回主线程。
