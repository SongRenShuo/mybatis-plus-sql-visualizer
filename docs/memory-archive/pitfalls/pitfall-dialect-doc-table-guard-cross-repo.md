---
name: pitfall-dialect-doc-table-guard-cross-repo
description: DialectDocTableGuardTest 读的是兄弟文档站仓而不是本仓 docs——文档站先落了新方言行（GaussDB）而 DialectRegistry 还没登记，全量门禁就会稳定红 4 例，跟自己的改动无关
metadata:
  node_type: memory
  type: project
  originSessionId: session_df89a78c478626d688d234d8f0a92706
---

# 全量门禁那 4 条红可能不是你的（方言文档表守卫跨仓）

`DialectDocTableGuardTest` 解析的输入有两处：①**兄弟文档站仓** `../mybatis-plus-sql-visualizer-docs` 的 `features/wrapper-preview.md` / `features/batch-operation.md`（zh + `en/` 各一份），取表格首列的方言名；②本仓 `sql/Dialect.kt` 的 `DialectRegistry`。两边对不上就红，报错文案直接点名：

```
wrapper-preview 分页表（zh） 与 Dialect 实现不一致：
  wrapper-preview 分页表（zh）: 出现未知方言 gaussdb（与 DialectRegistry 对不上）
```

**20261029 活态**：文档站仓已落 `fa7ce8e docs(features): 方言表补 GaussDB（第 12 个方言）`（表内 `PostgreSQL / openGauss / GaussDB`），而本仓注册表里 `gaussdb` 只作为 openGauss 的 UUID/URL 别名（`JdbcUrlDialects`、`DialectInference`、`McpDialectDetector`）出现，**没有独立方言登记**——GaussDB 方言计划仍是待拍板 ⇒ 任何人此刻跑全量都会吃到这 4 例红（分页表 + UPSERT 表 × zh/en）。读数是本次实测：五片 8368 例、0 错误、4 失败全在这一类。

**20261029 傍晚转绿**：文档站自己撤回了那一行——`59a7ee0 docs(site): 暂回退方言表 GaussDB 行，等插件实现落地再补`，此后站内 `features/*.md` 已无 GaussDB 行，该守卫回到绿。**教训是这条红的寿命由外部仓决定**：判「当前是红是绿」必须 `git -C ../mybatis-plus-sql-visualizer-docs log -- features/wrapper-preview.md` 现查，别拿上一次读数当现状（同一天里它就由红转绿了）。

**20261029 深夜：插件侧先落了**。dev 已并入 T-GaussDbDialect（`9df5d55d`，注册表 12 方言含 `GaussDbDialect`），于是**不等式反向了**——此刻若文档站仍是 11 方言那就不对；正确顺序从此固定为「**先插件侧落方言 → 再改文档站四张表**」。这也解释了为什么之后做 T-XcDialects3（12→14）时，改完文档站会让 **master 工作树**跑该守卫必红：master 不是实施基线，属已知可接受，不要为此去改 master 或改守卫。dev 的 `docs/架构设计/03` §218 已把这条坑正式落档（名字就是「跨仓对齐坑」），要写类似文档时直接引它。

**20261109 反向第二次实证（GoldenDB）**：不等式再反一次——本仓 `DialectRegistry` 已有 15 方言（master `7630fd0a` 落 GoldenDB），文档站仓仍停在 `38073ed`（2026-11-05，早于 GoldenDB 合流），两张表里 goldendb 命中 0 次 ⇒ 本机跑 `testFast` 稳定 4 红（`wrapper-preview` 分页表 + `batch-operation` UPSERT 表 × zh/en，报「缺少方言 goldendb（表必须覆盖全部 15 种）」）。**新信息＝CI 不会红**：`docsRoot()` 找不到兄弟目录时**显式绿跳**（该类 KDoc 已声明，不用 `assumeTrue` 是因为平台 runner 会把它记成失败），CI 只 clone 插件仓；所以「CI 全绿 + 本机 4 红」可以同时成立，别拿 CI 绿去否认本机读数，也别拿本机红去否认证件。

**怎么证明「与我无关」（三条一起给，缺一条都容易被自己说服）**
1. 失败类收敛：4 例同一个测试类，措辞里写着 `与 DialectRegistry 对不上`；
2. `git status` 里 `src/main/.../sql/` 零改动，diff 不含任何方言文件与文档站文件；
3. `git -C ../mybatis-plus-sql-visualizer-docs log -- features/wrapper-preview.md` 能看到那笔补表提交（文档站是独立仓、干净 HEAD）。

**Why**：这条红的形态极像「我改坏了门禁」，也极容易被当成「全量全绿」被顺手抹掉（只看失败数不看失败类）。它还会一直存在到方言落地，不登记就会每次重新查一遍。

**How to apply**：跑完全量先把失败**按类**分组再下结论；出现这类红时在报告里单列「外部文档站漂移」，并写清转绿条件（方言登记落地，或文档站撤回该行）——**不要为了让门禁变绿去改插件侧登记表或改守卫**。相关：[[runide-demo-verify-workflow]]、[[pitfall-regression-false-failure-flakes]]（同族「先证伪再归因」）、[[pitfall-user-impact-reads-real-source]]。
