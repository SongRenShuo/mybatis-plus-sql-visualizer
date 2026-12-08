# T-JdbcNonSqlLiteral 命令名误标（调用行 + 方法定义行）— 验收文档

> 编制：2026-12-08 15:35
> 验收对象：内部封装命令派发 `execute("deleteTasks", payload)` 被 JDBC 模板通道误标为 SQL —— 调用行图标、方法定义行图标、点击期伪 SQL 三处
> 基线分支：`lane/jdbc-false-positive`（HEAD `52b81fc2a`，2026-12-08）
> 计划：[开发计划](../开发计划/20261208-1145-T-JdbcNonSqlLiteral-JDBC模板命令名字面量误标-开发计划.md)
> demo 语料：[demo 仓复现用例](../../../../mybatis-plus-sql-visualizer-demo/docs/复现用例/20261208-T-JdbcNonSqlLiteral-内部封装命令派发被误标SQL-复现用例.md)（`mybatis-plus-demo/.../repro/CommandDispatchRepro.java`）
> 证据分级：**真机 GUI 实测 > 代码/字节码可判 > 定向测试收口 > 平台面限制登记**

---

## 〇、验收结论速览

| 面 | 状态 | 读数 |
|---|---|---|
| 编译 | ✅ 已执行 | `compileKotlin` + `compileTestKotlin` 随定向测试任务 BUILD SUCCESSFUL |
| 定向测试 | ✅ 已执行 | 6 类 **51 例全绿**（0 失败 / 0 跳过） |
| 反向验证（一轮：调用行让位门） | ✅ 已执行 | `jdbc-commandname-disable-gate.patch` → 2 例 1 红（`实际 [execute, execute] expected:<0> but was:<2>`），同文件 SQL 正例仍绿 |
| 反向验证（二轮：方法定义行让位门） | ✅ 已执行 | `jdbc-commandname-disable-method-anchor.patch` → 5 例 2 红（`实际 [handle]`、`实际 [deleteTasks, pushProcess]`），真 SQL 对照仍绿；还原后复跑 51/0/0 |
| demo 语料 | ✅ 已执行 | `mvnd -o -q -f mybatis-plus-demo/pom.xml -DskipTests compile` 通过；语料与用例文档已双端推送到 demo 仓 master（`56d25549`） |
| **UI 真机** | ✅ 已执行（用户手验） | 沙盒 `MPSV-JdbcFP`（IU-2024.3.7.1 / 平台 243，插件 jar 部署 15:20:24，晚于修复提交 13:11）；`handle` 方法名行与两行命令派发 **0 图标**，三条对照各 2 枚（方法定义行 + 调用行） |
| CI 门禁 | ✅ 已执行 | master gate [run 48012370973](https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/actions/runs/48012370973) **success**（16 job：`test (1..5)` + `test (fast)` + `build` + `verifyplugin` + `verify`×3 + `marketplace`×3 + `agenttest` + `gate`；`publish`/`registry` 按 gate 模式 skipped）；push-test [run 48012341034](https://github.com/SongRenShuo/mybatis-plus-sql-visualizer/actions/runs/48012341034) **success** |

---

## 一、已执行的自动化验收

### 1.1 定向测试读数

```bash
cd .worktrees/jdbc-fp
./gradlew test \
  --tests "cn.song.mybatisplus.visualizer.ui.gutter.JdbcTemplateNonSqlLiteralGateTest" \
  --tests "cn.song.mybatisplus.visualizer.ui.gutter.StringSqlMethodGutterLineMarkerProviderTest" \
  --tests "cn.song.mybatisplus.visualizer.ui.gutter.StringSqlMethodBodyPrescanTest" \
  --tests "cn.song.mybatisplus.visualizer.ui.gutter.GutterIconDedupTest" \
  --tests "cn.song.mybatisplus.visualizer.ui.gutter.JdbcTemplateIbatisMutualExclusionTest" \
  --tests "cn.song.mybatisplus.visualizer.psource.JdbcTemplateSqlPreviewServiceTest"
```

| 测试类 | 例数 | 失败 | 跳过 |
|---|---|---|---|
| `JdbcTemplateNonSqlLiteralGateTest` | 5 | 0 | 0 |
| `StringSqlMethodGutterLineMarkerProviderTest` | 10 | 0 | 0 |
| `StringSqlMethodBodyPrescanTest` | 2 | 0 | 0 |
| `GutterIconDedupTest` | 16 | 0 | 0 |
| `JdbcTemplateIbatisMutualExclusionTest` | 5 | 0 | 0 |
| `JdbcTemplateSqlPreviewServiceTest` | 13 | 0 | 0 |
| **合计** | **51** | **0** | **0** |

首轮另跑过 `CommandNameLiteralGateTest`（4 例）与 `JdbcTemplateMethodDetectorTest`（8）+`JdbcTemplateSqlLocatorTest`（8），同批 40/0/0；
二轮把判据抽到 `psource/CommandNameLiteralGate` 后其纯函数用例并入首轮批次，二轮批次不再重复计数。

### 1.2 反向验证（两轮，均实跑）

- 一轮：`git apply dev-support/reverse-probes/jdbc-commandname-disable-gate.patch` → `JdbcTemplateNonSqlLiteralGateTest` **2 例 1 红**，红例 `test内部封装execute_命令名字符串_零图标`（`实际 [execute, execute]`）；
  `git apply -R` 还原后复跑六类 40/0/0。
- 二轮：`git apply dev-support/reverse-probes/jdbc-commandname-disable-method-anchor.patch` → 5 例 **2 红**，红例
  `test方法定义行_内部封装命令派发_零图标`（`实际 [handle]`）与 `test方法体候选收集_命令名不算候选`（`实际 [deleteTasks, pushProcess]`）；
  `git checkout` 还原后复跑六类 51/0/0。

### 1.3 demo 语料

- 新增 `mybatis-plus-demo/src/main/java/cn/song/mybatisplusdemo/repro/CommandDispatchRepro.java`（用户现场同构 + 三条对照）；
- 新增 `docs/复现用例/20261208-T-JdbcNonSqlLiteral-内部封装命令派发被误标SQL-复现用例.md`（现象/步骤/预期表/根因三层）；
- 编译：`mvnd -o -q -f mybatis-plus-demo/pom.xml -DskipTests compile` 通过（`CommandDispatchRepro.class` 正常产出）；
- 已双端推送：Gitee 与 GitHub `master` 均到 `56d25549`。

---

## 二、UI 验收（已执行，用户手验）

环境：`runIde` 沙盒 `build/MPSV-JdbcFP`（IU-2024.3.7.1），打开 `mybatis-plus-sql-visualizer-demo/mybatis-plus-demo/pom.xml`。

| # | 位置 | 预期 | 实测 |
|---|---|---|---|
| 1 | `handle` **方法名行** | 0 图标 | ✅ 0 枚（二轮修复前为 1 枚，用户 15:2x 截图复现） |
| 2 | `execute("deleteTasks", identity(model))` 行 | 0 图标 | ✅ 0 枚 |
| 3 | `execute("pushProcess", update)` 行 | 0 图标 | ✅ 0 枚 |
| 4 | `sqlPositiveControl` / `sqlQueryPositiveControl` / `concatPositiveControl` | 方法定义行 + 调用行各 1 枚 | ✅ 各 2 枚（既有形态，未回归） |
| 5 | `Alt+Shift+Q` 停在命令名字符串内 | 提示未找到可预览 SQL 源 | ✅ 用户手验通过 |

沙盒启动插曲（已处置）：首次 `runIde`（15:06）索引完成后被其它会话对共享 Gradle daemon 的 `--stop` 连带结束；
改用 `--no-daemon` 重启（15:20）后正常，索引自愈重建，验收完成后由用户正常关窗退出（`BUILD SUCCESSFUL in 12m 9s`）。

---

## 三、边界与遗留（已知且刻意接受）

1. **含空白的非 SQL 字面量**（`execute("hello world")`）：gutter 热路径判据是「无空白 + 无 SQL 结构字符」，这类过不了门会出图标，
   点击期由 `isLikelySql` 词边界拦截（提示未找到）——与既有乐观口径一致。
2. **单关键字白名单是有限集**：`execute("TRUNCATE")` / `execute("DECLARE")` 会被判命令名让位（本就不是可执行完整语句）。
3. **方法定义行入口只对字面量命令名让位**：候选收集 `collectMethodCandidates` 已同口径过滤；变量/拼接形态保持乐观。
4. `CHANGELOG` 条目受 120 可见字符上限约束，已收短（校验器 0 超限）。
5. 教训已回填 `docs/LESSONS.md` **L26（按锚点矩阵逐格核）**，Seen 计到 **2× (2026-11-10, 2026-12-08)**——本轮首轮只修调用行、方法定义行漏修，与 11-10 那轮同源、同一对 provider。

---

## 四、提交清单（车道）

| 提交 | 内容 |
|---|---|
| `68d4c6e68` | 一轮实现：`CommandNameLiteralGate` + 调用行让位 + `isLikelySql` 词边界 + 用例/文档 |
| `a08c20467` / `c8244b7ab` | CHANGELOG 记账（去自引用 / 回填哈希） |
| `319d9b35d` | 二轮实现：方法定义行入口同口径让位 + 候选收集过滤 + 3 条用例 |
| `52b81fc2a` | 二轮反向探针补丁与 README 登记 |