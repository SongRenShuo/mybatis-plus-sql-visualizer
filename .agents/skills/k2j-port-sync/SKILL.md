---
name: k2j-port-sync
description: k2j 端口分支同步作业法——把 master 的 Kotlin 生产增量手工翻译进 feature/kotlin-to-java（100% Java 端口分支，同步功能不合并分支）。当用户要求「同步 master 到 k2j/Java 端口分支」「kotlin-to-java 增量同步」「端口分支跟版」时使用；覆盖侦察冻结、计划文件、多子代理波次、中央编译收口、测试移植、守卫基线重登、CI 门禁与锚点收官的完整 SOP。
---

# k2j-port-sync 端口分支同步作业法

master 的 Kotlin 生产代码**手工翻译成 Java** 移植进 `feature/kotlin-to-java`（独立 worktree，通常在
`F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-kotlin-to-java`）。**同步功能，绝不合并分支**——
master 的 .kt 一行都不进 k2j 生产树；共享文件（构建链/bundle/plugin.xml/CHANGELOG/docs）走直取或三方合并。

## 0. 侦察（开工实测，产出写集清单）

1. **先同步 k2j 本地分支到远端**：`git -C <k2j> status` 清干净后 `git fetch origin` +
   `git merge --ff-only origin/feature/kotlin-to-java`。183 轮实测本地停在 12-02、落后 origin 327 笔，
   不先快进会拿过期基线算 delta、重做整轮。
2. 读 k2j 树 `.port-sync` 拿锚点 `synced_master`；`git rev-list --count <锚点>..master` 定增量规模。
   **只信 `synced_master` 那一行**，note 文本可能还停在上一轮（182 轮 note 仍写 181）。
3. 增量清单**按目录分别扫**：`src/main/kotlin`、`src/test`、`src/main/resources`、`sub-projects`、`buildSrc`、
   `.github`、docs/record、根级散件——**严禁只扫 kotlin 目录**：master 侧本身有 .java 生产文件
   （如 SqlLogToolWindowFactory），只看 kotlin 目录会漏掉整件（136 轮实证）。
4. `git diff <锚点>..master --name-status` 建 delta 表；docs 面注意 D（删除）/R（改名）形态必须同步处理，
   禁目录级 checkout（会连带覆盖 k2j 专属内容）。**含中文文件名时用 `-z` NUL 分隔解析**，
   否则 git 引号路径落盘会带尾 `?`、checkout 报 pathspec 不匹配（183 轮实证）。
5. 上轮中断遗产排查：`git status`（staged/unstaged 半成品）+ 逐件判向（无临时探针/RED PROBE 才收编；
   先原样入库固化，再按 master 终态刷新）。
6. 范围冻结：目标取开工时 master tip，中途前进不追留下一轮；记入计划文档。

## 1. 计划文件（先计划后实施，用户硬要求）

落 `docs/开发计划/<时间戳>-T-SyncK2JMaster<N>-主分支功能同步-开发计划.md`，必含：
范围冻结（逐件清单）、功能族归组、**写集划分表**（各批互不相交，共享文件裁决归主控）、波次表、
门禁标准、已知坑预案、**待验证前提**（把推断的形态/落点显式列出，实施者先证伪再动手）、
结构性决策保护清单（勿当缺陷「修正」回去的条目）。

## 2. 波次作业（写集互不相交）

- **波次 0（主控）**：遗产收编笔 + 计划立项笔。提交信息一律写 UTF-8 文件 `git commit -F`。
- **波次 A（生产翻译）**：按包/功能族分批，每批写集列死；一律以 `git show <冻结tip>:<path>`
  读 master 终态（禁用主仓工作树，可能被并行会话推进）；**每完成一件立即提交一笔（禁攒批）**，
  且必须 pathspec 限定（`git commit -F msg -- <文件>`）——共享工作树 index 随时有并行暂存，裸 commit
  会卷走他人文件（136 轮两起事故）。子代理禁跑 gradle，编译统一中央收口。
  默认并发 3；用户明示「没有并发限制」时可放开（183 轮 8 批生产 + 3 批测试 + 3 批编译修红并行）。
- **中央编译**：compileJava + compileTestKotlin + compileTestJava 三目标；判绿双证
  （BUILD SUCCESSFUL 行 + `echo EXIT=${PIPESTATUS[0]}`——`| tail` 管道退出码是假的）。
- **波次 B（测试移植）**：先查每件在 k2j 的承载形态（.kt/.java 混放，Java 承载件继续 .java，
  禁恢复同名 .kt）；直取件必做互操作三形态 grep（具名实参/record 解构/函数式接口变量赋值）；
  每件跑定向测试（`--tests "<FQCN>"`，禁全量），跑 gradle 前走 parallel_tasks 登记。
- **波次 C（主控）**：资源 union（bundle 双册先比对键集合——k2j 无专属键则整册直取）、plugin.xml、
  agent 子项目 diff 实证后直取、docs 直取刷新、两册（docs/MEMORY.md + docs/变更记录.md）三方合并
  （`git merge-file`，base 取锚点 blob、current 取 `git show HEAD:<file>` 禁取工作树文件、tmp 按册隔离）。
  **直取后必须全量对账**：`git diff <master-tip> --name-only` 逐件判向，抓回被直取误冲的 k2j 专属行
  （索引行/专属文档，136 轮抓回 9 条）。
  **`update/update.json` 与 `update/plugins.xml` 必须同版同址**：用户未授权改 `update.json` 时把
  `plugins.xml` 退回 k2j 同版；用户授权「对齐主分支即可」时两件一起直取 master（183 轮收口）。
- **波次 D（主控，单路）**：三编译目标 + 定向守卫 → 修红 → 推分支交 CI 全量门禁 → 收官。

### 子智能体故障与防重（183 轮实证）

- 子代理报 `Unknown error occurred` ≠ 工作丢失：先用 `git status` + `git log <起点>..HEAD` 按批次
  grep 已提交件，再 `Task(resume=<id>)` 续跑；续跑提示里明写「已提交件一律跳过，只做剩余件」，
  并向所有在跑子代理 `alma subagent send` 同一防重提醒。
- 恢复后逐件对账（master delta 文件 vs k2j 承载件 diff），别只看提交条数（子代理可能提交附带承载件或空提交）。

## 3. 翻译硬规则速查（每轮必踩的互操作形态）

- Kotlin 具名实参→位置实参；`object`→`INSTANCE` 或既有静态形态；顶层函数→`XxxKt` 门面类；
  record 访问器**无 get 前缀**；`copy()` 手工重建；`data class` 拆独立文件。
- Kotlin 函数类型字段落 `Function0/Function1/...`（禁 Supplier/Predicate——Kotlin 调用方不做 SAM 转换）。
- 默认参数→显式重载（旧参量重载委托新构造器传默认；注意泛型擦除同疑符冲突时放弃重载直呼全参构造器）。
- **Kotlin 默认参落 Java 双重载后，形态锚点型守卫（functionBody 断言）会命中 1 参委托壳必红**——
  守卫锚点须迁到含真身的全参签名（136 轮 ExplainPanelWiringGuardTest 实证）。
- **record 增字段后，所有 `with*` / `copy` 派生方法必须同步补尾字段**（183 轮 `PreviewResult.withStatementTypeInfo`
  与 `withLimitClauseAndEwSource` 漏传 `entityOrigin` 等 5 个尾字段 → 上游 P1 回推来历测试 CI 必红）。
  收口时扫一遍 `new <Record>(` 调用，逐个确认尾字段齐全。
- **平台类型界照 javap 实测**：`ThrowableComputable<T, E extends Throwable>`（2024.1 util_rt.jar），
  故 `ReadActionCompatKt.computeReadAction` 的 Java 界必须 `E extends Throwable`，写 `Exception` 会让
  `(ThrowableComputable<X, Throwable>)` 实参编译不过（183 轮）。
- **形态兜底通道别漏**：master 新增的形态探测分支（如 `SqlPreviewPanelParamPanel.multiValueSourcesOf`
  的 D337 形态兜底：hint 缺失旧文本路径按 SQL 形态探 IN 位 + `?` 数对账守卫）常落在文件中段，
  增量补丁容易只改前段而漏掉，CI 会抓到「expected 1 but was 0」。
- 纯 Java 子项目（`sub-projects/sql-visualizer-agent`）若 k2j 落后于 master 的纯 Java 修复，
  且 parity 守卫要求同形（如 `WsSenderLoop` 两处 `SenderLoop.helloBody(token)`），直接整件直取 master 终版。
- **箭头 switch 语句穷尽枚举也不满足 javac 明确赋值分析**——`val x = when(...)` 必须落 switch **表达式**+yield。
- 受检异常 override 用既有 `sneakyThrow`；`@Service` 轻服务类显式 `final`；新枚举常量产出写限定形态
  `return EnumName.X;`（守卫按限定形态统计）；elvis 内层 null 合并勿漏（`a != null && a.b != null ? … : …`）。
- Kotlin 属性初始化器引用主构造参数→挪构造器体；`by lazy` 属性→record 无实例字段时用
  WeakHashMap 侧表缓存（键=record 值相等语义，性能预算类测试会抓纯函数现算）。
- fatal 透传写 `throw (Error) t`；catch(Throwable) 新增站点 master 侧为 runCatching 降级则 Java 侧照落 try/catch 即可（基线重登）。

## 4. 守卫基线与扫描根适配

- **fatal 基线四处联动**：`BannedApiSourceScanTest.fatalCatchSiteTotalBaseline`（总量）与
  `fatalPassthroughGuardedFiles`（逐文件判定数）、`BannedApiScanRuleTest` 的镜像未判定基线 + 全量副本 +
  豁免表 `CatchExemption`——改一处必查其余，**一律以守卫实测读数登记（失败 message 里的 expected/was），
  禁行计数预判**。落地集新文件按判定点数入表。
- 守卫红可**自动迭代对齐**：跑 `./gradlew test --tests <守卫类>` → 从 `build/test-results/test/TEST-*.xml`
  解析 `期望 N，实测 M` → 同步更新两处基线 → 重跑直到绿（183 轮 4 轮收敛）。
- 守卫扫描根硬编码 `src/main/kotlin`+`.kt` 的必须适配 `src/main/java`+`.java`（否则命中 0 文件静默假绿）；
  Kotlin 专有判据改 Java 等价形态。
- 新守卫类必须登记 `GuardSelfTestCoverageMetaGuardTest` 的 GUARD_CLASSES（含判定内核 FnKind 与自证语料名）。
- 枚举守卫报「白名单条目已获产出点」→ 从 WHITELIST 删除该条（master 侧本就无）。

## 5. 门禁标准（D 波：本地三编译 + CI 全量）

1. **本地**：`./gradlew compileJava compileTestKotlin compileTestJava` 三目标（双证）；定向守卫类
   （fatal 双守卫、`GuardSelfTestCoverageMetaGuardTest`、`UpdateChannelSyncGuardTest`）与修红涉及类。
2. **全量交 CI**（用户 2026-11-29 令 + 183 轮「用ci跑」）：推 `feature/kotlin-to-java` 触发
   `push-test.yml`（7 腿：testShard 1~5 + fast 1~2，含 agenttest，约 10 分钟），**禁本地跑 `testShards`**
   （本机内存水位闸门 free commit < 6GB 会挡 `testShardStagger`，且占满 6C12T 影响 IDE）。
3. CI 红腿读日志Extract：`gh api --allow-escape-sequences repos/<owner>/<repo>/actions/jobs/<databaseId>/logs`
   在 run 未结束时也能拉到（不带 `--allow-escape-sequences` 会报 terminal escape sequences）；
   `gh run view --log-failed` 需等整轮完成。按 `FAILED` 行汇总唯一失败类，本地 `./gradlew test --tests ...`
   读 XML 拿到完整断言消息，再修红重推。
4. 跑 gradle 前 `python C:\Users\USER\.zcode\cli\parallel_tasks.py check/register/done`（**裸 done 会注销全部任务**）；
   耗时命令后台跑 + 完成通知，禁 sleep 轮询主控。

## 6. 测试移植坑（183 轮 7 腿全红 → 收口实证）

- **源码扫描类测试**：master 的 `.kt` 测试常读 `src/main/kotlin/.../*.kt` 并断言 Kotlin 语法锚点
  （`fun apply(): Boolean` / `updateCheck {` 等）→ 一律改读 k2j 的 `.java` 生产源，锚点改 Java 形态；
  窗口常量（如 12000 字符）在 Java 较长文件里可能截断，按实测放大（183 轮 12000→30000）。
- **JUnit3 Kotlin 测试（`BasePlatformTestCase`）方法内零参 lambda**：Kotlin 合成 `testXxx$lambda$N` 私有方法
  会被 `junit.framework.TestSuite` 误当用例报 `Test method isn't public` → 把 lambda 提为类字段/伴生对象字段。
- **Java 测试构造 Kotlin data-class 的 Java record**：集合字段**绝不能传 null**（Kotlin 默认参是 emptyList），
  否则编码/解码器 `List.isEmpty()` NPE（183 轮 `LogSqlEntry.candidateClasses`）；Kotlin 默认参未给全时按
  `List.of()` / `null` 逐项对齐。
- **Java 测试代理 `PsiClass`**：mock 的 `InvocationHandler` 要同时认 `"name"` 和 `"getName"`，
  否则 `getName()` 空 → 生成器回落表名推断占位类（`CarDeviceInfo` 而非 `DeviceInfoEntity`）。
- **断言对齐 master 新行为**：master 增量若改了生产语义（如 T-FromAliasResidue 剥单表别名前缀），
  k2j 独有 Java 测试的老断言要跟着改，不能为求绿去回退生产行为。
- `testExternal` 只含白名单类，用 `--tests` 定向可能静默 0 命中；本地快速复跑任意类用 `./gradlew test --tests`，
  并核对 `build/test-results/test/TEST-*.xml` 的数量。

## 7. 收官清单

1. `.port-sync` 锚点推进到本轮冻结 tip，note 重写为本轮记录（范围/修复笔/基线/CI run id 与读数全文）。
2. 计划文档 §8 实施记录回填（波次产出+提交哈希+事故+坑沉淀+CI 各轮读数）。
3. 台账双行：`docs/索引/开发计划.md` 加本轮行 + `docs/索引/索引变更记录.md` 加日期行。
4. `git status` 复核工作树净；**push 留用户指令**（历轮惯例；用户说「用ci跑」即授权推 k2j 分支触发 CI）。
5. 更新 `~/.config/alma/MEMORY.md` 锚点索引行与当日 memory 笔记。

## 8. 高频坑备忘（136/183 轮实测，历轮详单见项目记忆）

- 共享工作树多代理：**pathspec 限定提交是铁律**；开工/收口各查一次 `git log` 分支是否前进
  （以旧 blob 为 current 的合并稿会静默抹掉对方已提交改动）。
- 子代理掉线≠工作丢失：先 `git status`+`git log` 现场审计，半成品质检后续完，勿重做。
- 判测试红前先看报告 XML 的 tests 计数（缓存锁/transform 争用会让 BUILD FAILED 而测试根本没跑）；
  freetype UnsatisfiedLinkError、dbx_test 两败=环境限制复跑排除，不改码。
- gradle 输出中文错误乱码：`| iconv -f GBK -t UTF-8`；并发 gradle 加
  `-Pkotlin.compiler.execution.strategy=in-process` 防 Kotlin daemon 串行化。
- 直取 vs 增量的判据：k2j HEAD 与 master 的差异若**全部**是 master 侧新增（纯落后）→ 整件直取；
  有 k2j 专属行（互操作适配/专属守卫锚点）→ 增量合并保专属。
- delta 外的历轮遗留分歧（约 600+ 测试件是 k2j 适配语料本体）：不扩面追平，靠全量门禁实证抓真破损。
