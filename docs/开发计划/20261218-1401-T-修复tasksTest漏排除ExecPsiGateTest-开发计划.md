# T-FixTestExcludeExecPsiGate：修复 `./gradlew test` 因 `tasks.test` 漏排除 `ExecPsiGateTest` 而 7 例失败

- 立项：2026-12-18 14:01（Asia/Shanghai）
- 来源：2026-12-18 13:13–14:05 全量测试出证（`./gradlew test --console=plain`，`legion` 子任务 `op_8f310428ba`，只读出证未改仓库）
- 状态：✅ **已实施并合入 master（方案 B 同源生成）**（2026-12-18 14:16–14:42 实施，14:46 用户令「合并 清理 推送 确保ci绿」→ 合 `655bff217`、双端已推；push-test CI run `50243005563` success）
- 基线：master `eae198bbe`（测试读数在 `9a75be000` 上取得；`git diff 9a75be000..HEAD -- buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 为空，脚本无变化）

## 一、背景与问题

2026-12-18 13:27:33–13:53:03（+0800）在 HEAD `9a75be000` 上执行 `./gradlew test --console=plain`：

- 退出码 1，耗时 25m31s；**12123 tests / 7 failed / 0 errors / 19 skipped**。
- 7 例失败**全部**在 `cn.song.mybatisplus.visualizer.execute.ExecPsiGateTest`（该类共 15 例：7 失败、8 过）。
- 报错两类：`NoClassDefFoundError: com/intellij/sql/dialects/SqlDialectMappings` 与 `AssertionFailedError`（沙盒未安装 `com.intellij.database`）。
- 确定性失败、非环境抖动：同样的类在 `testDbExecPsiGate` / `testDatabase` 通道可正常跑。

证据路径（本机）：

- 逐例 XML：`build/test-results/test/`（1180 个 XML，13:53 写盘）
- HTML 报告：`build/reports/tests/test/index.html`
- 运行日志：`F:/tmp/gradlew-test-1327.log`

后果：仓库对外约定「`./gradlew test` 是串行全量权威」（`mpv-testing.gradle.kts:1735-1740` 注释、`SHARD TOTAL` 的 parity 口径），但当前本地裸跑必红 7 例；CI 不跑裸 `test`，只跑 `testFast` / `testShard1..5` / `testExternal` / `testDatabase`，所以 CI 全绿而本地全量是红的——红绿不一致，且 `ExecPsiGateTest` 在默认桶里实际是「报错跳过」而不是「被排除」。

## 二、根因

1. `ExecPsiGateTest` 需要真实 Database 插件与 `SqlDialectMappings`（KDoc `ExecPsiGateTest.kt:32-40` 明写「为什么必须走 DB 集成通道」；`:61-66` `testDatabasePluginInstalledInSandbox` 断言插件存在），只能走 DB 集成通道（`testDb*` / `testDatabase`）。
2. `mpv-testing.gradle.kts:108-123` 对非 DB 集成的 `Test` 任务（`isDbIntegration = name == "testDatabase" || name.startsWith("testDb")`，`:109`）剥掉 `database` / `intellij.sql` jar ⇒ 默认 `test` 桶里跑该类必挂。
3. 该类在 DB 通道两处都有登记：
   - `buildSrc/src/main/kotlin/mpv-testing.gradle.kts:240`（`dbIntegrationTaskSpecs` 的 `"testDbExecPsiGate" to "...ExecPsiGateTest"`）
   - `buildSrc/src/main/kotlin/mpv-testing.gradle.kts:756`（`testShardN` 的 `dbIntegrationClasses` 清单末项，`:735` 起）
4. 但 `tasks.test` 的 `filter { excludeTestsMatching(...) }` 清单（`mpv-testing.gradle.kts:1706-1730`，`:1710` 开 filter、`:1728` 最后一条、`:1729` 关 filter）只有 8 条：
   `DbConsoleIntegrationTest` / `DataSourceSelectorIntegrationTest` / `HeavyNativeDatabaseDiagramJoinChainTest` / `ExecDocGateIntegrationTest` / `DbDriverPipelineTest` / `PreviewUnknownColumnAnnotatorTest` / `PreviewSideQueryIntegrationTest` / `PlatformSqlDialectRegistrationTest` —— **漏了 `ExecPsiGateTest`**。
5. 历史：`git log -S ExecPsiGateTest -- buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 仅 `87226496d`（2026-11-10，T-ExecPsiGate 引入），`tasks.test` 的 exclude 行从未出现过。同类漏登记已发生过一次：`PlatformSqlDialectRegistrationTest` 曾漏登 `dbIntegrationClasses`（`:748-751` 注释记载，T-XcDialects3 收口时补登）——三处登记靠人肉同步，已复发两次。
6. 仓库内**没有**守卫测试检查 `dbIntegrationTaskSpecs` / `dbIntegrationClasses` 与 `tasks.test` exclude 清单的一致性（`grep` `src/test` 无命中）。

## 三、目标

- 本地 `./gradlew test --console=plain` 全量 0 failed / 0 errors（`ExecPsiGateTest` 被排除出默认 `test` 桶，仍由 `testDbExecPsiGate` / `testDatabase` 覆盖）。
- 不改变 CI 任何腿（`testFast` / `testShard1..5` / `testExternal` / `testDatabase`）的执行集合。
- 防复发：把「DB 集成类必须同时出现在 `tasks.test` 排除清单」钉成可机检的约束（见 §四 方案 A+）。

## 四、方案

### 推荐：A+ 最小一行修复 + 轻量守卫测试

**A（修复本体，1 行）**：在 `mpv-testing.gradle.kts` 的 `tasks.test { filter { … } }` 内、`:1728` 之后（`:1729` 的 `}` 之前）追加：

```kotlin
        // T-ExecPsiGate：exec 链「可建 PSI 门」与「清映射自愈」需要 SqlDialectMappings 与 SQL 方言
        // Language（默认 test 桶已剥离 database jar），同上仅在 testDatabase 运行
        excludeTestsMatching("cn.song.mybatisplus.visualizer.execute.ExecPsiGateTest")
```

**A+（守卫，新测试类，约 1 个文件）**：新增一个只读 `buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 文本的测试（参照 `convention/BuildScriptEnvCheckPhaseGuardTest.kt` 的 `File(...).readText()` 读脚本写法），断言：
「`dbIntegrationTaskSpecs`（`:221-245` 附近）里每个映射值 FQCN 都出现在 `tasks.test` 的 `filter { … }` 块内 `excludeTestsMatching("…")` 字面量集合里」；
并配一条反向自证夹具（给一段删掉 `ExecPsiGateTest` 行的脚本副本 ⇒ 判定函数返回违规集合恰含该类）。
- 命名注意：若类名含 `Guard` 或以 `SourceScanTest` 结尾，必须**同一提交**登记进 `GuardSelfTestCoverageMetaGuardTest` 的 `GUARD_CLASSES`（`docs/LESSONS.md` L172 / L151 口径）；判定内核为返回违规集合的 Boolean/集合函数时须逐条登记。
- 不扫 `dbIntegrationClasses`（`:735`）是因为它是 `testShardN` 配置块内的局部变量、由类发现自动维护；扫 `dbIntegrationTaskSpecs`（键值表，DB 通道权威登记处）即可覆盖「新增 DB 集成类忘加排除」的漏口。

**取舍**：推荐 A+。A 单独就能让本地全量转绿，但三处登记仍靠人肉同步（已有两次漏登先例），守卫成本极低（一个纯文本断言类、无平台依赖，跑在 `testFast` 与默认桶），不动 Gradle 结构，不引入 CI 行为变化。

### 备选 B：同源生成（根治，动 Gradle 结构）

把 `dbIntegrationClasses`（`:735-757`）从 `testShardN` 配置块提升为顶层 `val`（或直接从 `dbIntegrationTaskSpecs` 的 values 派生），`tasks.test` 的 `filter` 块改为遍历该集合 `excludeTestsMatching(it)`；顺手把 `dbIntegrationTaskSpecs` 与 `dbIntegrationClasses` 合并为单一清单，消掉两处手写副本。

**取舍**：根治重复登记，但改动面从 1 行变成重构 `mpv-testing.gradle.kts` 的分片配置结构：`testShardN` 在配置期惰性注册，提升 `val` 需确认作用域/初始化顺序；`dbIntegrationTaskSpecs` 在 `:221` 附近声明、`dbIntegrationClasses` 在 `:735` 局部声明，二者声明期不一致；改完须回归 `testShardN` 划桶与 `testDatabase` 聚合任务配置。收益只是防未来漏登，**不建议本轮做**，可另立任务（若做，A+ 的守卫随之可退化为纯配置断言）。

### 不做

- 不改 `ExecPsiGateTest` 本身（用例正确，属于 DB 集成通道）。
- 不改 `mpv-testing.gradle.kts:108-123` 的 classpath 剥离逻辑、不改 `testDb*` 任务、不改 `testShardN` 分片配置。
- 不动 CI workflow（`.github/workflows/build-plugin.yml` / `push-test.yml` / `nightly-full.yml` 不跑裸 `test`，无需改）。
- 不新增/修改生产代码，不 push、不 merge、不打 tag。

## 五、涉及文件

| 文件 | 改动 |
|---|---|
| `buildSrc/src/main/kotlin/mpv-testing.gradle.kts` | `tasks.test` 的 `filter` 块内、`:1728` 之后加 1 条 `excludeTestsMatching` + 2 行注释（A） |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/convention/<新测试类>.kt`（新，A+） | 脚本一致性守卫 + 反向自证夹具 |
| `src/test/kotlin/cn/song/mybatisplus/visualizer/convention/GuardSelfTestCoverageMetaGuardTest.kt`（仅当新类命名命中守卫闭包时） | `GUARD_CLASSES` 登记（与上一条同一提交） |
| `docs/索引/开发计划.md` | 本计划登记行 |

## 六、验收标准（可量化）

1. 本机全量 `./gradlew test --console=plain`（串行、约 25 分钟，日志放 `F:/tmp/`）：**0 failed / 0 errors**；总例数 ≈ 12108（12123 − `ExecPsiGateTest` 15 例，期间新增用例以实际为准），skipped 预期 19。
2. `build/test-results/test/` 下不再产出 `cn.song.mybatisplus.visualizer.execute.ExecPsiGateTest.xml`。
3. `./gradlew testDbExecPsiGate` 仍可执行该类 15 例且全绿（DB 通道未受影响，需真机/DB 环境；若本轮不跑，在实施记录里标注为环境受限未验证）。
4. CI 四腿执行集合不变：`testFast` / `testShard1..5` 的类数不变（`dbIntegrationClasses` 未动），`testDatabase` 仍 dependsOn 9 个 `testDb*`（含 `testDbExecPsiGate`）。
5. 守卫测试（A+）：正向断言全绿；反向自证夹具删掉 `ExecPsiGateTest` 排除行 ⇒ 恰红；还原复绿。
6. 若新增守卫类：`./gradlew test --tests "*GuardSelfTestCoverageMetaGuardTest"` 绿（含新类登记）。

## 七、风险与回滚

- 风险极低：只从默认 `test` 桶移除一个已在 `testShardN`/`testDatabase` 覆盖的 DB 集成类；`testFast` 不包含该类（走 `dbIntegrationClasses` 排除），无「本该在快桶跑」的用例被误删。
- 唯一注意点：若将来有人把 `ExecPsiGateTest` 改成不依赖 Database 插件的纯逻辑测试，排除行会让它只在 `testDatabase` 跑——属预期，届时按 KDoc 判定调整登记。
- 回滚：删掉新增的那 1 行（及守卫测试/登记）即可，无数据与状态迁移。

## 八、提交与清理说明

- 分支/worktree：建议单车道 `lane/fix-test-exclude-execpsigate`（独立 worktree，避免占主工作区 gradle 锁）；或由主控按最小改动直接落 master 本地提交——**不 push、不 merge 远端**，推送与合流按用户指示执行。
- 提交拆分：`fix(test): tasks.test 排除 ExecPsiGateTest（DB 集成通道类）` +（A+）`test(convention): DB 集成类与 tasks.test 排除清单一致性守卫`；计划册与索引单独 `docs(开发计划)` 提交。
- 清理：临时日志 `F:/tmp/gradlew-test-*.log` 保留到验收回填后删除；车道 worktree/分支合流后删除。
- 实施记录回填到本册 §九（读数、命令、提交哈希、CI run 号）。

## 九、实施记录（2026-12-18 14:16–14:42，方案 B）

- **用户拍板**：2026-12-18 14:05「实施开发计划 用方案B」——选备选 B「同源生成（根治）」而非推荐 A+。
- **分支/worktree**：`lane/fix-test-exclude-execpsigate`，独立工作树 `.worktrees/lane-fix-test-exclude-execpsigate`（基 `746d2331d`；主工作区有他线程未提交改动，不占主工作区 gradle 锁）。
- **改动**（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts`）：
  1. 顶层新增 `val dbIntegrationClasses: Set<String> = dbIntegrationTaskSpecs.map { it.second }.toSet()`（`dbIntegrationTaskSpecs` 定为唯一来源）；
  2. 删除 `testIde` 块内第二份手写 `val dbIntegrationClasses = setOf(...)`（原 9 条 FQCN 副本，漏了 specs 里的 `DataSourceJdbcSmokeTest`）——分片类发现排除与覆盖断言改为吃顶层派生集；
  3. `tasks.test { filter { ... } }` 的 8 条手写 `excludeTestsMatching("…")` 改为 `dbIntegrationClasses.forEach { excludeTestsMatching(it) }`（`ExecPsiGateTest` 自动纳入排除，同时防未来漏登）；
  4. 同步更新 `dbIntegrationTaskSpecs` 上方与 filter 块注释（单一来源口径 + 历史漏登两次的教训）。
- **新增守卫**（方案 B 下退化为纯配置文本断言）：`src/test/kotlin/cn/song/mybatisplus/visualizer/convention/DbIntegrationBucketSingleSourceTest.kt`（类名不含 `Guard`、不以 `SourceScanTest` 结尾，不进 `GuardSelfTestCoverageMetaGuardTest` 的 `GUARD_CLASSES` 闭包；函数名避开判定形状 `*Offenders/*Sites/*Violations/*Hits/*Functions`）。断言 4 条接线：顶层派生声明存在、无手写 `setOf(...)` 副本、`tasks.test` filter 走 `dbIntegrationClasses.forEach`、脚本内无 `excludeTestsMatching("cn.song.…")` 字面量；另 2 例反向自证（换回手写清单 / 删除派生声明 ⇒ 判定非空点名）。
- **读数（全部在车道 worktree 实测）**：
  - 守卫定向：`./gradlew :test --tests "cn.song.mybatisplus.visualizer.convention.DbIntegrationBucketSingleSourceTest"` → **BUILD SUCCESSFUL 2m12s**，XML `tests=3 skipped=0 failures=0 errors=0`（注意必须用 `:test` 任务路径，根 `test` 会把 `--tests` 过滤器套到 `:engine-jar:test` 报 No tests found）。
  - 排除自证：`./gradlew :test --tests "cn.song.mybatisplus.visualizer.execute.ExecPsiGateTest"` → 19s 即 `No tests found for given includes`（默认 `test` 桶已不含该类）。
  - 全量：`./gradlew test --console=plain`（`F:/tmp/gradlew-test-b-20261218.log`）→ **BUILD SUCCESSFUL 23m26s**，`build/test-results/test/` **1179 XML / 12109 tests / 0 failed / 0 errors / 19 skipped**；无 `ExecPsiGateTest.xml`；新守卫 XML 在册（3 例全过）。对比立项出证（12123 例 / 1180 XML / 7 failed）：−`ExecPsiGateTest` 15 例、−`DataSourceJdbcSmokeTest` 2 例（并入 DB 通道后不再在默认桶重复跑，见下桶计数）、+新守卫 3 例 ⇒ 12109，账目闭合（12123−15−2+3=12109）。
  - DB 通道：`./gradlew testDbExecPsiGate` → **BUILD SUCCESSFUL 52s**，XML `tests=15 skipped=0 failures=0 errors=0`（该类在 DB 通道覆盖不受影响）；`./gradlew testDbJdbcSmoke` → **BUILD SUCCESSFUL 35s**，XML `tests=2 skipped=0 failures=0 errors=0`（`DataSourceJdbcSmokeTest` 仍在 DB 通道覆盖）。
  - 桶计数（配置期日志）：`testShards bucket: all=1189 shardBucket=633(planned=633) fastBucket=541(leg=541) db=10 external=6 exclude=0 tail=2（并集零遗漏）`——`db=10`（旧手写集 9 条，单一来源后并入 specs 里的 `DataSourceJdbcSmokeTest`）；`shardBucket=633`（本地 −1 = `DataSourceJdbcSmokeTest` 不再被捞进分片，回归其 KDoc「从默认 test 桶挪进 DB 集成通道」原意；CI 本来就以 `-PtestShardExcludeClasses` 排除它，CI 四腿执行集合不变）；`all`/`fastBucket` +1 为新守卫类（无 `com.intellij` 引用，自然进快桶）；`testDatabase` 仍 dependsOn 10 个 `testDb*`（含 `testDbExecPsiGate`）。
- **提交**：`4801305da` fix(test) 构建脚本；`d81681698` test(convention) 守卫；`608c172c2` docs(开发计划) 回填计划册与索引；`655bff217` `--no-ff` 合入 master（基 `746d2331d`，合前 master 已推进到 `4fcb87079`，无冲突）。已推 Gitee（origin）与 GitHub（github），三端 HEAD 均为 `655bff217`。
- **清理**：车道 worktree `.worktrees/lane-fix-test-exclude-execpsigate` 与分支 `lane/fix-test-exclude-execpsigate` 已删（本地；车道分支从未推远端）；临时日志 `F:/tmp/gradlew-b-*.log`、`F:/tmp/gradlew-test-b-20261218.log` 等已删。
- **CI**：push master 触发 push-test（自动）run **`50243005563`**（head `655bff217`）→ **success**：nightly-nudge + `test (1)`–`test (5)` + `fast (1)`、`fast (2)` 共 8 job 全绿（2026-12-18T06:48:55Z → 07:01:4xZ）。合流后本地 `testFast` 未跑完即被用户叫停（「直接推ci就行」），以 CI 全绿为准。
