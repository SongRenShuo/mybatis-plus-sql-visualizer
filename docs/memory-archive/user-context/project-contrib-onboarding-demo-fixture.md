---
name: project-contrib-onboarding-demo-fixture
description: 开源贡献 onboarding（CONTRIBUTING/PR/Issue 模板）与「全量测试要靠外部 demo 仓 + 本地
  MySQL」的前置装置——test-demo 引导目录、verifyDemoFixture 预检、SQL 脚本与 dataSources 模板
metadata:
  node_type: memory
  type: project
  originSessionId: session_0ef9f513-039c-40f5-a751-348fc301d17b
---

2026-10-20 为「方便外部开发者提 PR」补的贡献说明与测试前置装置。**已提交并 push 到 master `9a276b35`（2026-10-20，`66d79968..9a276b35`，16 文件 +1207/−6）**——含 CONTRIBUTING.md/README/.gitee/dev-support/test-demo/buildSrc/03 篇全部落地。**2026-10-22 补笔 `69a3faa8`（docs(contrib)：CONTRIBUTING 补 demo 仓链接与 `git clone` 检出命令 + 03 篇点明独立仓）已 push，并 ff-only 合入 dev 后 push `1a6283c8..69a3faa8 dev -> dev`；当刻 master==dev==`69a3faa8`**。用户反馈点：CONTRIBUTING 只写 demo **目录名**不算引用了仓库（外部开发者点不开），正文必须给可点的仓库 URL + 可直接复制的 clone 命令。

## ⏳ 双仓后要跟着改的门面（2026-10-22）

用户决定加 GitHub 镜像仓（Gitee 仍主仓，见 [[project-github-mirror-sync]]）。本档涉及的落点届时都要出双仓版：`CONTRIBUTING.md` 第 38/40 行的 `git clone gitee.com/...` 与 `remote add upstream`、第 189 行「可在 Gitee 仓库提 Issue」；`.gitee/*` 模板要迁一份到 `.github/`（若 GitHub 侧关 Issues 则只迁 PR 模板，避免反馈分三处）。**建仓前先别动**——等用户给仓库名与可见性。

## 落点结构（已确认有效，别另起）

- `CONTRIBUTING.md`（仓库根）= 完整流程唯一主文档；README 只留 6~8 行「参与贡献」导航（避免双维护）。**不要再写一份 `docs/架构设计/贡献指南`**——03 篇已有构建/测试/扩展/并行约定，会漂。
- `.gitee/PULL_REQUEST_TEMPLATE.zh-CN.md` + `.gitee/ISSUE_TEMPLATE/{bug_report,feature_request}.md`。**Gitee 模板路径实证**：PR 为 `.gitee/PULL_REQUEST_TEMPLATE.zh-CN.md`（baomidou/mybatis-plus、dromara/hutool 同形；无后缀的 `PULL_REQUEST_TEMPLATE.md` 在 Gitee 上 404）；Issue 为 `.gitee/ISSUE_TEMPLATE/` 目录下的 `.md`（另有 `config.yml` 选择器、根级 `.gitee/issue_template.md` 空白模板），且必须在**默认分支**才生效。
- PR 基分支写死 **`dev`**（`master` 是发布分支、由维护者发版时合入）。

## CONTRIBUTING 里沉淀的本仓流程（用户点名要求）

分支命名 `feature|fix|docs/<短英文名>`；提交 `type(scope): 摘要`（feat/fix/docs/test/refactor/perf/chore，中英摘要均可）；大改动先开 Issue → 写 `docs/开发计划/{YYYYMMDD}-{HHMM}-{功能名}-开发计划.md` → 实施后回填记录并在 `docs/变更记录.md` 登记；测试门槛给外部贡献者=纯逻辑 `testFast`、平台改动 `test --tests`、DB 链 `testDb*`，**全量 `testShards`/`releaseGate` 由维护者收口，不压给外部贡献者**；守卫/扫描类改动必须做反向验证（摘修复→必红→贴两次读数）；用户文案必须中英双语（`BundleParityGuardTest`）；Internal API/反射入口登记 `PlatformSignatureCrossVersionTest`；新弹窗过《弹窗克制红线》；文档只写真实行为。仓库现状补充：**没有强制 CI**，PR 里的测试读数就是评审依据；提交即按 Apache-2.0（无 CLA）。

## 全量测试的真实前置（本轮核实的硬事实）

- 测试 demo 是**独立 MIT 仓** `mybatis-plus-sql-visualizer-demo`（默认兄弟目录 `../mybatis-plus-sql-visualizer-demo`，`MPSV_DEMO_ROOT` 可覆盖）。**不复制源码进插件仓**，只做版本钉+检出+校验。
- `testShards` 里 5 个 `Demo*` 用例**硬断言** demo 文件存在（`DemoRecognitionTest`/`DemoMpChainAnchorCensusTest`/`DemoEmbeddedPrefixReproAnchorTest`/`DemoJarModelReproAnchorTest` 等）⇒ 只克隆插件仓直接跑全量必成片红。
- `testDatabase`/`testDb*` 与 `e2eFakeIde` 还要本地 MySQL：主库 **`mpj_demo`**（脚本建 `user`/`user_address`/`area`/`car_device_info`/`station_info`），另有 `mp_demo` 作语料；连接 `127.0.0.1:3306`、`root/root`（密码硬编码在测试里，从 demo `application.yml` 复制）。缺 demo dataSources 时用例 `assumeTrue` 跳过、缺库时多数显式跳过，所以本地「绿」可能是空绿。
- **testDb 不自己建数据源**：读 `<demo>/.idea/dataSources.xml` 的 `jdbc-url`（名称含 `mpj_demo` 即可）与 `dataSources.local.xml` 的 `<user-name>`。而 demo 仓 `.gitignore` 忽略 `.idea/` ⇒ **干净 clone 必然缺这两个文件**，这是最容易踩的隐形前置（本轮用最小模板补上）。
- `JpaJarClassFileAnnotationTest` 需要 `jpa-jar-model-lib/target/jpa-jar-model-lib-1.0.0.jar`，缺则显式 SKIP（不红）。

## 已落地装置

- `dev-support/test-demo/`：`README.md`（入口×demo×MySQL 对照表、排障表、快照更新步骤）、`demo-revision.txt`（当前钉 `74cc257`，2026-10-16）、`db/mpj_demo.sql` + `db/mp_demo.sql`（从 demo 对应 `schema.sql` 复制，正文逐行一致，仅加了来源/许可头；脚本自带 `USE`/`DROP TABLE`，**会清同名表**）、`templates/dataSources.xml` / `dataSources.local.xml`、`setup-test-env.{ps1,sh}`。
- 设置脚本行为：缺 demo 则 clone 并 checkout 钉定提交 → 校验 7 个关键路径 → **已存在不覆盖**地安装 dataSources 模板（并检查已有 xml 是否含 `mpj_demo`，不含则 warn）→ `mysql` 客户端可用时建库并灌 SQL（缺客户端/连不上只 warn，手工命令打印出来）。开关：`-CheckOnly`/`CHECK_ONLY=1`、`-SkipDb`/`SKIP_DB=1`、`-RequireDb`/`REQUIRE_DB=1`。
- Gradle 预检 `verifyDemoFixture`（`buildSrc/.../mpv-testing.gradle.kts`）：检查 `-PmpDemoProjectDir`（默认兄弟目录，新提为顶层 val 供三处共用）与 7 个关键文件，缺失即 `GradleException` 并打印设置命令；`-PskipDemoFixtureCheck=true` 可显式跳过。**已挂到每个 `testShardN` 与每个 `testDb*`**（直接跑单片也不绕过），`testShards`/`testDatabase` 聚合任务同时依赖。

## 本轮验证读数与未验面

- `verifyDemoFixture` 正例 OK；指向不存在 demo → BUILD FAILED + 指引；`-PskipDemoFixtureCheck=true` → 跳过成功；`testShards --dry-run` 与 `testShard1`/`testDbConsole --dry-run` 均见 `:verifyDemoFixture` 排在前。
- 两套脚本：`bash -n` / PowerShell `Parser::ParseFile` 通过；`-CheckOnly` 正反向（存在/缺失）实测；模板安装与「已存在保留」在临时目录实测；真实 demo 上 `-SkipDb` 跑通。
- **本机 MySQL 已实测（2026-10-20 补充，推翻上文「没有 mysql 客户端」）**：MySQL 8.0.12 由 phpstudy 提供，`D:\RuanJian\phpstudy_pro\Extensions\MySQL8.0.12\bin\mysql.exe`，监听 `127.0.0.1:3306`，`root/root` 可连、空密码不可；**mysql.exe 不在 PATH**（这正是 `-MysqlBin`/`MYSQL_BIN` 的由来）。执行前用 `mysqldump --databases mpj_demo mp_demo` 备份到 `%TEMP%\mpsv-db-backup-*.sql`。两套脚本实跑均灌库成功：`mpj_demo` user=3 / user_address=4 / car_device_info=4，`mp_demo` user=4 / t_order=4，中文数据（张三/李四/王五）无乱码。
- **整条前置链已用真库验证**：`./gradlew testDbPreviewSideQuery` → BUILD SUCCESSFUL，XML 读数 **1/0/0/0（非 SKIP 空绿）**，证明 demo + `.idea/dataSources.xml` + MySQL + 驱动管线全通。
- 仍未验：全量 `testShards` 未跑；`e2eFakeIde` 未跑（本机无 Maven/mvn 在 PATH）。

## 踩到的坑

- `register<Test>("x") { ... }` 的 lambda receiver 是 `TaskProvider`（无 `dependsOn`），要写在内部 `task { }` 块里；本仓老注释「桩按 CC 约束须在 task{} 内」即此。
- `mpv-testing.gradle.kts` 注释明写「doLast 引用脚本对象会炸配置缓存」，所有跨任务共享值都要经 `inputs.property` 字符串传给 `doLast` 再读回（verifyDemoFixture 即按此写）。
- **PowerShell 5.1 按 ANSI 读无 BOM 的 UTF-8 `.ps1`**：中文输出会乱码 ⇒ 本目录脚本面向协作者，**输出文案改用纯英文**（bash 版保留中文提示）；这条与 [[pitfall-record-tmp-syspath-after-move]] 同源。
- Gradle 根 `.gitattributes` 已钉 `*.sh eol=lf`，新 `.sh` 无需手工转行尾。

相关：[[project-architecture-docs-sync]]（03 篇命令表已同步登记 verifyDemoFixture 与设置脚本）、[[pitfall-testshards-shards-run-serially]]、[[frame-skip-prefix-demo-verification]]（更早的 demo 语料定位档）、[[feedback-check-existing-dir-before-create]]（脚本落 `dev-support/` 而非新建目录）。
