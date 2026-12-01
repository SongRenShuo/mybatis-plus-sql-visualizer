# T-L96ForkedChildRunner：L96 子进程链路抽取（内联实现 → 测试侧共享工具）

- **状态**：已实施（抽取 + 两个测试改打真实链路 + 两组成对反向读数），未 commit / push / tag。
- **来源**：`docs/LESSONS.md` **L96**「子进程输出走文件 + 失败自曝现场 + 一次有界重试」——上轮只把规则钉在**自复刻的参考实现**上，没钉真在用的那份代码。
- **基线**：master（本仓 `git status --porcelain src/main` 全程为空；`.worktrees/` 为开工前既有未跟踪目录，本批未触碰）。
- **本批写盘面（白名单）**：`src/test/kotlin/cn/song/mybatisplus/visualizer/log/ForkedChildRunner.kt`（新建）、
  `src/test/kotlin/cn/song/mybatisplus/visualizer/log/O147HistoryUpgradeTest.kt`、`src/test/kotlin/cn/song/mybatisplus/visualizer/log/L96ForkedChildOutputRetryTest.kt`、本册。
  **未触碰**：`src/main/**`、`docs/LESSONS.md`（主控回填）、`docs/索引/**`（主控登记）、`CHANGELOG.md`、`update/update.json`。

---

## 一、背景（核实过的事实，不是转述）

L96 的真实链路此前**只存在于测试侧的一段 private 内联代码**里：
`O147HistoryUpgradeTest.verifyLargeStringsInOneChildJvm`（`@AfterClass`）中 `for (attempt in 0..1)` 那一坨——
`ProcessBuilder(args).redirectErrorStream(true).redirectOutput(output).start()` + 300s 有界等待 +
`problems` 归并（`exit!=0` / 缺 `O147_STRING_OK`）+ 首轮失败打印完整现场（exit、输出全文、log size/mtime、
`build/盘 free=…MB`、完整命令行）+ 诊断目录 `build/o147-diag` 拷贝 + 两轮均败抛带 `first/second` 的 `AssertionError`。

上一轮落地的 `L96ForkedChildOutputRetryTest` 因为那段是 **private 内联、无公共入口**，只能在测试类内部
**复刻一份等价参考实现**（`forkWithSelfEvidence`）来钉机制语义。后果是：**被钉的不是真在用的代码**——
规则改口径时（比如重试次数、现场字段）参考实现和真实实现可以各走各的，测试仍然全绿。

核实结论（两条，决定了本批的边界）：

1. **`src/main` 没有等价实现**——`src/main` 里的 `ProcessHandle` 那套是 attach 链路，不是 fork 子进程。
   所以**不往 main 抽**：这条规则约束的是测试基建的代码形态，抽进生产源码等于把 CI 专用诊断设施塞进插件运行时。
2. **抽取是纯搬运**：`O147` 那段的所有可观察行为（fork 参数、等待上限、判据、文案、重试次数、诊断拷贝）
   都能逐字映射到共享工具的参数/分支上，**没有一条必须改**（对照表见 §三）。

## 二、结论

新建测试侧共享工具 `log/ForkedChildRunner.kt`（与两个消费方同包，零 import 摩擦；未放 `testutil/` 是因为
`testutil/` 现存内容全是「平台服务/项目状态/剪贴板」这类 IntelliJ 侧夹具，而本工具是纯 JVM 进程基建，
放在消费方同包更能表达「它服务的是 fork 子 JVM 的验证用例」）。`O147HistoryUpgradeTest` 与
`L96ForkedChildOutputRetryTest` 现在调**同一份实现**，L96 的行为断言覆盖的是真实链路。

工具的三个可注入面（正是让「真实链路可被行为测试钉住」的前提）：

| 注入面 | 默认值 | 用途 |
| --- | --- | --- |
| `ForkSpec.launcher: ForkLauncher` | `FileForkLauncher`（真 fork：重定向 + 有界等待 + 读回） | 测试注入确定性形态（首轮缺行 / 抛超时）而不改真实实现 |
| `ForkSpec.log: (String) -> Unit` | `{ println(it) }`（stdout） | 测试收集现场文本，**不动全局 `System.out`** |
| `ForkSpec.onFirstFailure: (() -> Unit)?` | `null` | 诊断目录拷贝（O147 的 `build/o147-diag`） |

## 三、语义对照表（抽取前 → 抽取后，逐条）

| # | 语义 | 抽取前（O147 内联） | 抽取后（`ForkedChildRunner`） | 是否原样 |
| --- | --- | --- | --- | --- |
| 1 | fork 方式 | `ProcessBuilder(args).redirectErrorStream(true).redirectOutput(output).start()` | 同（`FileForkLauncher.launch`） | **原样** |
| 2 | 有界等待 | `check(process.waitFor(300, SECONDS))` | `FileForkLauncher(timeoutSeconds = 300)`，`check(...)` 同形 | **原样**（O147 传 300） |
| 3 | 超时消息 | `"String child timeout: $output"` | `timeoutMessage = { "String child timeout: $it" }` | **原样**（逐字） |
| 4 | 超时/启动失败是否重试 | 不重试（`check` 抛 ISE、`start` 抛 IOException 直接穿出） | 不重试（launcher 抛异常，`run` 不捕获） | **原样** |
| 5 | 进程清理 | `finally { if (process.isAlive) process.destroyForcibly() }` | 同（`FileForkLauncher.launch` 的 `finally`） | **原样** |
| 6 | exit 判据 | `exitValue() != 0` → `"exit=${...}（期望 0）"` | 同 | **原样**（含全角括号） |
| 7 | 标记判据 | 缺 `O147_STRING_OK` → `"输出缺 O147_STRING_OK 标记"` | `successMarkers = listOf("O147_STRING_OK")` → `"输出缺 <marker> 标记"` | **原样**（单一标记时逐字相同） |
| 8 | problems 归并顺序 | exit 先、标记后，`joinToString("; ")` | 同 | **原样** |
| 9 | 现场字段 | `attempt n/2：<problems>；log size=…B mtime=… build/盘 free=…MB\n<输出全文>` | 同（`diskLabel = "build/"` 默认值 + `freeSpaceRoot` 取 `root.freeSpace`） | **原样**（逐字） |
| 10 | 首轮失败横幅 | `=== O147 string-child FAILED（<problems>）attempt 1，重试一次 ===` | `=== <label> FAILED（…）attempt 1，重试一次 ===`，O147 传 `label = "O147 string-child"` | **原样**（逐字） |
| 11 | 命令行打印 | `=== command ===` + 读 `build/o147-string-child-command.txt` | `=== command ===` + `commandText()`，O147 传同一个文件读取 | **原样**（仍读落盘文件，不是 `args` 回拼） |
| 12 | 诊断目录拷贝 | `build/o147-diag` + `o147-diag copy failed: $it` | `onFirstFailure` 钩子，O147 把原 `runCatching{…}.onFailure{…}` 整段搬进钩子 | **原样**（连失败文案） |
| 13 | 诊断收尾行 | `=== end O147 string-child diag ===` | `=== end <label> diag ===` | **原样**（逐字） |
| 14 | 重试次数 | `for (attempt in 0..1)`＝最多 2 轮 | `MAX_ATTEMPTS = 2`，`for (attempt in 0 until MAX_ATTEMPTS)` | **原样** |
| 15 | 两轮均败异常形态 | `AssertionError("O147 子 JVM 验证两轮均失败（…）:\nfirst: …\n\nsecond: …")` | `AssertionError("<failureHeadline>:\nfirst: …\n\nsecond: …")`，O147 传原文案 | **原样**（逐字） |
| 16 | 命令文件落盘时机 | 循环前 `writeText(args.joinToString("\n"))` | 不变（仍在 O147 里，属调用方职责） | **原样** |
| 17 | 成功路径返回值 | `return`（无返回值） | `ForkRunResult(attempts, exitCode, output, firstFailure)` | **不得不改**（唯一一处）：共享工具要给 L96 断言「用掉几次尝试」的读数，O147 侧丢弃返回值，行为无差 |
| 18 | 现场打印出口 | 硬编码 `println` | `spec.log`（默认 `println`） | **不得不改**（唯一一处）：让 L96 能在不劫持 `System.out` 的前提下断言「现场确实打印了」；默认值使 O147 输出不变 |
| 19 | 钩子异常兜底 | 无（靠钩子内部 `runCatching`） | 外层再包一层 `runCatching` + 通用提示 | **新增**（防御）：钩子抛异常时不吞掉最终 `AssertionError`；O147 钩子自带 `runCatching`，实际走不到 |

**「必须保留的语义」清单**（对应上表 1~16）全部原样；仅 17/18 两处为实现「可被行为测试钉住」而不得不改，
且都在调用方无感的默认值上；19 是纯防御新增。**O147 的失败消息逐字未变**（有 CI 日志按它排障）。

## 四、步骤（实际执行）

1. 读透内联实现 + `L96ForkedChildOutputRetryTest` 原 6 个用例，列出必须保留的语义（上表 1~16）。
2. 抽 `ForkedChildRunner`：`ForkOutcome` / `ForkLauncher` / `FileForkLauncher` / `ForkSpec` / `ForkRunResult` / `run()`。
3. 改 `O147HistoryUpgradeTest`：内联块整体替换为一次 `ForkedChildRunner.run(ForkSpec(...))`，同参数、同等待、同诊断拷贝。
4. 改 `L96ForkedChildOutputRetryTest`：删掉私有复刻（`ForkOutcome`/`AttemptEvidence`/`forkWithSelfEvidence`/`statOf`/`freeSpaceOf`），
   改为 7 个用例打真实实现：首轮缺行→重试吸收、首轮即绿不额外 fork、两轮同败带双轮现场、exit≠0 走重试、
   超时不重试（注入 ISE）、启动失败不重试（真跑不存在的可执行文件 → IOException）、真实重定向链路（默认 `FileForkLauncher`）。
5. 反向验证（S2）：两组成对读数见 §六。
6. 跑定向测试：`--tests L96ForkedChildOutputRetryTest` + `--tests O147HistoryUpgradeTest`。

## 五、验收

| 判据 | 要求 | 结果 |
| --- | --- | --- |
| 两个测试用同一份实现 | `O147HistoryUpgradeTest` 与 `L96ForkedChildOutputRetryTest` 都调 `ForkedChildRunner.run`，L96 内无自复刻 | §6.1（两类同时绿） |
| O147 失败消息逐字等价 | 上表 3/6/7/9/10/13/15 全部逐字保留 | §三 + §6.2 机器核对 |
| `src/main` 零改动 | `git status --porcelain src/main` 为空 | §6.4 |
| 无遗留探针 | `grep -rn "PROBE" src/ \| wc -l` 与开工前一致 | §6.4 |
| 反向可红 | 摘重试 / 摘现场 → 对应用例红 | §6.3 |

## 六、实施记录（读数）

### 6.1 定向测试（最终态，green）

命令：`./gradlew test --console=plain --tests "…log.L96ForkedChildOutputRetryTest" --tests "…log.O147HistoryUpgradeTest"` → `BUILD SUCCESSFUL in 1m 54s`

| 测试类 | tests | skipped | failures | errors | 耗时 |
| --- | --- | --- | --- | --- | --- |
| `L96ForkedChildOutputRetryTest` | 7 | 0 | 0 | 0 | 0.232s |
| `O147HistoryUpgradeTest` | 26 | 0 | 0 | 0 | 70.171s（整类跑，含一次 129MiB 夹具构造 + 一次子 JVM） |

O147 **不是 not run**：整类 26 例全跑（`--tests` 指名整类，登记数断言 `O147_EXPECTED_VERIFICATIONS=5` 通过），
子 JVM 真跑了一次并经 `ForkedChildRunner` 成功返回，`build/o147-string-child.log` 实测内容：

```
O147_STRING_FILE=oversized ok=true count=1
O147_STRING_FILE=exact-crlf ok=true count=1
O147_STRING_FILE=over-crlf ok=true count=1
O147_STRING_FILE=exact-lf ok=true count=1
O147_STRING_FILE=over-lf ok=true count=1
O147_STRING_OK files=5 reader=file:…/build/classes/kotlin/main/
```

即「抽取后的共享工具真能跑通 O147 的 fork 链路」，不是只过编译。

### 6.2 文案逐字等价的机器核对（不是眼过）

用 `git show HEAD:` 取抽取前的原文，与 `ForkedChildRunner` 的模板做**渲染值**比对（抹平变量拼写与拼接写法，
只比最终字符串）：

| 文案 | 比对方式 | 结果 |
| --- | --- | --- |
| 现场行 `attempt n/2：…；log size=…B mtime=… build/盘 free=…MB\n<输出>` | 两边模板归一化后渲染比对 | **EQUAL** |
| 两轮均败异常 `…:\nfirst: …\n\nsecond: …` | 归一化后渲染比对 | **EQUAL** |
| 首轮失败横幅 `=== O147 string-child FAILED（…）attempt 1，重试一次 ===` | 代入 `label` 后渲染比对 | **EQUAL** |
| 诊断收尾 `=== end O147 string-child diag ===` | 代入 `label` 后渲染比对 | **EQUAL** |
| `=== command ===` / `exit=…（期望 0）` / `输出缺 O147_STRING_OK 标记` / `String child timeout: …` / `o147-diag copy failed: …` | 源码片段核对 + O147 侧参数值核对 | **全部命中** |

### 6.3 反向验证（S2，两组成对读数）

**① 摘掉重试**（`MAX_ATTEMPTS = 2` → `1`，其余不动）

- 反向读数：`7 tests completed, 3 failed` / `BUILD FAILED in 29s`
  - 红：`首轮读回缺行_一次有界重试吸收后转绿`、`两轮同败_抛带双轮现场的断言错误`、`exit非零两轮同败_带现场抛错`
  - 绿：`首轮即绿_不额外fork`、`超时不重试_原样抛出且只fork一次`、`启动失败不重试_原样抛出`、`真实子进程输出重定向到文件后可读回`（这 4 条本就不依赖重试，符合预期）
- 恢复读数：`7 tests completed, 0 failed` / `BUILD SUCCESSFUL`

**② 摘掉现场打印/字段**（删掉首轮失败分支的 5 条 `spec.log(...)`，并把现场串缩成只剩 `attempt n/2：<problems>`）

- 反向读数：`7 tests completed, 3 failed` / `BUILD FAILED in 31s`
  - 红：同 ① 的三条（现场字段/打印/日志面全丢）
  - 绿：其余 4 条（不吃现场）
- 恢复读数：`7 tests completed, 0 failed` + `O147HistoryUpgradeTest 26/26`，见 §6.1

两轮反向都**恰红在依赖该语义的用例上**，且不误伤边界用例——「能真红、不空绿」。

### 6.4 纪律读数

- `git status --porcelain src/main` → **空**（全程零改动；`src/main` 未参与本批）。
- `grep -rn "PROBE" src/ | wc -l` → **34**，与开工前一致（未留探针）。
- 未 commit / push / tag；未跑 `testShards` / `verifyGate` / `clean` / `--stop` / 全量。
  本轮 gradle 调用共 7 次：`compileTestKotlin` 1 次 + 定向 `--tests` 6 次
  （L96 单类 4 次：首跑发现断言映射错 1 红 → 修好后绿 → 反向 ① 3 红 → 反向 ② 3 红；
  O147 单类 1 次；两类合并复跑 1 次）。


## 七、风险与边界

| 风险 | 影响 | 处置 |
| --- | --- | --- |
| 抽取时手抖改了文案（全角标点、`盘`、`/2`） | CI 排障按旧措辞 grep 会失效 | 语义对照表逐条核对 + 反向验证（摘现场字段必红） |
| `ForkSpec` 字段偏多（13 个） | 后续调用方易漏填 | 必需项无默认值（label/args/output/successMarkers/failureHeadline/commandText），可选项都有默认；KDoc 逐字段说明 |
| 注入 `launcher` 后测试可能「只测替身」 | 真实 fork 链路失去覆盖 | 保留一条**不注入**的真实子进程用例（默认 `FileForkLauncher`），钉「输出走文件」这一段 |
| CI 文件系统瞬态本身 | 单机不可复现 | 本批不承诺复现瞬态，只钉「遇到该形态时机制怎么反应」；瞬态面仍由 O147 在 CI 上实测 |
| 工具放在 `log/` 包而非 `testutil/` | 语义上略偏（纯 JVM 基建） | 与两个消费方同包、零 import；若后续出现第三个消费方，再迁 `testutil/` 并同步本册 |
