# T-DialectDocGuardTiering：文档守卫认 Oracle 分页按 Hibernate 版本分档

> 登记时间：2026-12-05 21:50（Asia/Shanghai）
> 承接：`20261202-0915-T-OracleLimitShape-Oracle分页形态按Hibernate版本决策-开发计划.md` 的遗留项 1
> 性质：测试守卫口径订正 + 文档站收口，**零生产行为变化**

## 一、背景与实测读数

### 1.1 现象

`DialectDocTableGuardTest`（「文档站方言表 vs `Dialect` 实现」一致性守卫）在文档站目录在场时
（兄弟目录 `../mybatis-plus-sql-visualizer-docs`，或 `MPV_DOCS_ROOT`）9 例里 **2 例红**：

- `文档站分页表与Dialect实现一致`（zh）
- `文档站分页表与Dialect实现一致_en`

失败信息逐字：`wrapper-preview 分页表（en）与 Dialect 实现分布不一致：wrapper-preview 分页表（en）:
方言 oracle 文档声明 ROWNUM_UNSUPPORTED，实现实际为 OFFSET_FETCH`。

该用例在文档站不在场时显式绿跳，**CI runner 上没有文档站目录**，所以 CI 一直绿——这两条红只在本机显形。

### 1.2 成因：三方不同步，不是文档写错

| 环节 | 12-02 状态 | 12-05 收口前 |
|---|---|---|
| 代码 | T-OracleLimitShape 第二步落地（`a6f51e580`）：Oracle 分页按环境分档 | 已落地 |
| 文档 | 中英 `wrapper-preview.md` 的 Oracle 行已改成「按 Hibernate 版本分档」 | **写在工作区未提交**（mtime 12-02 13:05） |
| 守卫 | 计划册遗留项 1 原文：「本轮不动该守卫（改分类会把既有断言变成红，属改判据凑绿），待文档站该行改成『按 Hibernate 版本分档』时一并订正 KDoc 口径」 | **仍是旧口径**（见 ROWNUM 即判错） |

即：代码先行、文档草稿写好没提交、守卫是**有意留的尾巴**——三步的最后一步一直没人收。

### 1.3 判据依据（实现侧）

`OracleLimitShape.usesRownumWrapper`（`sql/OracleLimitShape.kt`）：

```kotlin
val usesRownumWrapper: Boolean
    get() = hibernateMajor == HibernateMajor.H5 || oracleVersion == OracleServerVersion.AT_MOST_11G
```

已知 Hibernate 5.x **或** 已知 Oracle ≤11g → ROWNUM 包装整条语句；其余（6.x + 12c / 全未知）→ `OFFSET…FETCH`。
`Dialect.renderLimit` 在无上下文时只能看到回落形态 `OFFSET…FETCH`，ROWNUM 包装要经 `renderWrappedLimit` 才出得来。

## 二、要做什么

**守卫改成认「Oracle 按 Hibernate 版本分档」，同时保住原有灵敏度。** 目标语义三条：

- **S1**：文档把 ROWNUM 写成 Oracle 的**唯一/无条件**形态（如 2026-10-26 的历史错误
  `` `ROWNUM` / `FETCH FIRST` ``、`` `ROWNUM` ``）→ **仍然必须红**。
- **S2**：文档写成「按 Hibernate 版本分档」——同时提到 5.x→ROWNUM 与 6.x+12c→`OFFSET…FETCH` → **绿**。
- **S3**：文档只写 `OFFSET…FETCH`、不提 ROWNUM（文档站已提交版本 Oracle 行的原文）→ **红**，
  失败信息含「未分档」并给出由生产判据现算的分档口径。

### 2.1 归类器：新增「分档」族

`classifyPagination` 判定顺序改为**分档最先判**：

```kotlin
isVersionTiered(s) -> PAGINATION_VERSION_TIERED
"ROWNUM" in s -> PAGINATION_ROWNUM
"FETCH" in s -> PAGINATION_OFFSET_FETCH
…
```

`isVersionTiered` 要求 `ROWNUM` 与 `FETCH` **同时在场且带分档措辞**（`TIERING_CUES`：`5.x` / `6.x` /
`Hibernate` / 中英「分档」「视版本而定」/ `tier`）。两个条件缺一不可，各自堵一种漏判：

- 只要求「两词同在」→ 2026-10-26 的 `` `ROWNUM` / `FETCH FIRST` `` 会被放行（S1 失守）；
- 只要求「有分档措辞」→ 「5.x 用 `OFFSET…FETCH`」这种单族行会被误归分档族。

### 2.2 实现族：直接调生产判据，不在测试里复述

`actualPaginationFamilies()` 对 Oracle 走 `oracleImplementationFamily()`：把 5 个代表性档位
（已知 5.x / 已知 6.x / 已知 ≥12c / 已知 ≤11g / 全未知）逐一喂给 **`OracleLimitShape.usesRownumWrapper`**，
统计它答出哪几族——两族都有 → `VERSION_TIERED`；只答一族 → 返回那一族（如实反映「实现退化成单族」）。

**为什么不内联**：仓规要求门禁用例直接调生产实现。内联复述「5.x→ROWNUM」的话，生产判据改了守卫不跟。
按 `===` 判 `OracleDialect` 身份而非按名字，避免误伤将来任何叫 `Oracle…` 的方言。

### 2.3 失败信息

文档退回「只写 `OFFSET…FETCH`」时追加一条可检索的诊断：

```
方言 oracle 行未分档（未按 Hibernate 版本分档；实现已分档：<由 usesRownumWrapper 现算的各档口径>）
```

触发条件收成 `family == OFFSET_FETCH`——无条件 ROWNUM（S1）同样与分档实现不符，但它**不是**「没分档」，
错在把分档出的形态写成唯一形态；给那种错贴「未分档」是误导性诊断，故不追加。

### 2.4 新增自证用例（9 → 12）

| 用例 | 钉什么 |
|---|---|
| `漂移自证_Oracle分档写法归分档族且与实现一致` | S2：中英两页 Oracle 行原文归分档族，且与生产判据现算的实现族相等，零违规 |
| `漂移自证_Oracle只写OFFSET_FETCH未分档被抓` | S3：中英旧原文各被判红，信息含「未分档」且点到 ROWNUM / `OFFSET…FETCH` / Hibernate |
| `漂移自证_分档判定不给无措辞的混写放行` | 归类器两个条件各自的反面（S1 的多种变体 + 单族行不得归分档 + 其余方言不被误伤） |

既有 `漂移自证_ROWNUM写法被抓` 断言不变（S1），仅把写死的 `PAGINATION_OFFSET_FETCH` 换成生产判据现算值，
并加一条「不得被报成『未分档』」的负断言。

## 三、明确不做

- 不改 `src/main`：实现的回落行为（未探测到 → `OFFSET…FETCH`）本身是对的。
- 不改文档站内容措辞：文档草稿（12-02 已写）逐条核对与代码一致后原样提交。
- 不让 S3 放水成「可接受」：实现已分档，文档只写一种形态就是漂移——这正是守卫存在的意义。

## 四、验收判据

### 4.1 正向（文档站在场，`MPV_DOCS_ROOT` 指向已提交分档版的文档站）

```
: testFast --tests "…DialectDocTableGuardTest"
tests=12 skipped=0 failures=0 errors=0
```

`skip=0` 是关键——文档站不在场时该用例显式绿跳，`skip>0` 即假绿。

### 4.2 反向验证（每条验完还原，逐字节比对）

| 轮次 | 临时改坏点 | 期望 | 实测 |
|---|---|---|---|
| R1 | 文档站两页 Oracle 行退回旧原文（只有 `OFFSET…FETCH`） | 恰 2 红（分页表 zh/en），信息含「未分档」「实现已分档」 | **2 红** ✓ |
| R2 | 测试里把 `isVersionTiered` 恒置 false（分档判定被拆） | 恰 3 红（分页表 ×2 + 分档自证） | **3 红** ✓ |
| R3a | 生产 `usesRownumWrapper` 恒 `false`（实现退化为从不 ROWNUM） | 分页表 ×2 + 分档自证 + S3 自证的前置断言红 | **4 红** ✓ |
| R3b | 生产 `usesRownumWrapper` 恒 `true`（实现退化为永远 ROWNUM） | 同上 4 红 | **4 红** ✓ |

- R2 证明分档判定不是空壳；R3a/R3b **双向**证明守卫真的在调生产判据（内联复述的假守卫在 R3 下不会动）。
- 还原核对：`src/main` 与 `HEAD` 逐字节一致；守卫文件与改坏前备份逐字节一致；文档站两页与已提交
  `07db29d` 逐字节一致。

### 4.3 邻近回归

`testFast --tests "cn.song.mybatisplus.visualizer.sql.*"`：**52 类 707 例，fail=0 err=0 skip=7**。

## 五、配套落地

- **文档站**（`mybatis-plus-sql-visualizer-docs`，Gitee 主仓）：
  - `2f4661c` docs(wrapper-preview): Oracle 分页行改为按 Hibernate 大版本分档（中英两页）
  - `07db29d` chore(data): 部署时刷新版本与统计快照（插件版 `2026.12.5-beta.5`）
  - 已部署 Cloudflare Pages，回源验证正式域名中英两页均含分档措辞（HTTP 200）。
- **原计划册遗留项 1**：回填「已于 2026-12-05 由 T-DialectDocGuardTiering 收口」。
- **教训**：`LESSONS.md` L149。

## 六、边界与说明

- **CI 不能证明这个守卫对**：CI runner 没有文档站目录，这 12 例在 CI 上是绿跳。权威读数只有本机带
  `MPV_DOCS_ROOT` 的那一轮。
- **GitHub 镜像未同步**：文档站本地只配了 Gitee 远端；GitHub 镜像 `master` 停在 2026-11-24
  （`7e636a5fe`），本次未推镜像（待用户定夺）。
- `LESSONS.md` 末尾既有 `L145 → L146 → L148 → L147` 的乱序是上一轮锚点插入留下的，门禁
  `check-lessons-ids.py` 只查重号/跳号/引用悬空、不查顺序，现状 PASS；本次不动既有条目。

### 6.1 合入后首跑 CI 红：漏登记元守卫（2026-12-05 23:31 推送轮 `47536646631`）

合入 master 推送后，推送轮 `fast (1)` 腿红（其余 7 腿绿）：

```
已登记守卫类里存在未逐条登记的 Boolean 判定函数（形态谓词脱离覆盖率约束……）：
sql/verify/DialectDocTableGuardTest.kt:133 isVersionTiered(): Boolean
```

**成因**：本仓有元守卫 `GuardSelfTestCoverageMetaGuardTest`，守卫测试类里每个类级 `Boolean` 返回函数
都必须在它的登记表里逐条登记（判据 7）。本次新增的 `isVersionTiered(): Boolean` 没登记。
**为什么本机没抓到**：§4 的验证只点名跑了 `DialectDocTableGuardTest` 与 `sql.*`，没跑「盯守卫类的
那个测试」——改了守卫类却没跑元守卫，是验证盲区。

**修复**：`GuardSelfTestCoverageMetaGuardTest.kt` 的 `DialectDocTableGuardTest` 登记项追加
`DecisionFn("isVersionTiered", FnKind.HELPER, …, via = listOf("classifyPagination"))`——如实登记为
「被 `classifyPagination` 转发调用的谓词」（`via` 是机器可校验的指称物：元守卫会校验被引用函数存在、
函数体真的引用本函数）。`note` 里的自证语料清单同步补上新增三条。
返回 `String` 的 `oracleImplementationFamily` / `oracleTieringSummary` 不是集合/Boolean 形态，不在元守卫约束内。

**修复后读数**：`GuardSelfTestCoverageMetaGuardTest` 8/0/0、`DialectDocTableGuardTest` 12/0/0、
`CiWorkflowCoverageGuardTest` 3/0/0。教训 L151。

### 6.2 修复后全桶回归（CI `fast` 腿的完整等价物）

```
./gradlew testFast --no-daemon -PgifRecord=false      # 带 MPV_DOCS_ROOT
testFast FULL: tests=5569 fail=0 err=0 skip=8 classes=494   BUILD SUCCESSFUL in 5m 24s
```

`skip=8` 与 CI 日志里的 `8 skipped` 同口径（既有的条件绿跳用例）；本机文档站在场，文档守卫 12 例真跑，
覆盖面大于 CI。
