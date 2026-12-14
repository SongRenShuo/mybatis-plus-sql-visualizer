# T-JdbcNonSqlLiteral：JDBC 模板通道把「命令名字符串」误标为 SQL（用户报障）

> 建立：2026-12-08 11:45
> 车道：`lane/jdbc-false-positive`，工作树 `.worktrees/jdbc-fp`
> 来源：用户 2026-12-08 11:38 转来的真实用户反馈（微信截图 + 代码片段）

---

## 一、报障现场

真实用户（微信号「鱼」）反馈原文：

> 这种检测好像有问题 —— 是识别的有问题，那个方法是内部封装的，没有 sql 调用的 —— 是不是关键字匹配的问题

代码现场（Java，IDE 参数名 inlay hint 显示为 `operation:`）：

```java
JSONObject update = process(model, history, complete);
if (!removed.isEmpty()) {
    execute("deleteTasks", identity(model, ...));   // ← 行首出现 SQL 预览图标
}
execute("pushProcess", update);                     // ← 同样出现图标
```

`execute(String operation, Object payload)` 是本工程**内部封装的命令派发方法**，与 JDBC 无任何关系，
首参 `"deleteTasks"` / `"pushProcess"` 是命令名（statement-id 形态），不是 SQL。

## 二、根因（两层，均可复现）

### 2.1 gutter 热路径：只看方法名 + 有字符串实参，不看字符串内容

`ui/gutter/JdbcTemplateSqlGutterLineMarkerProvider.getLineMarkerInfo` 的判定链：

1. 方法名 ∈ `JdbcTemplateMethodDetector.JDBC_TEMPLATE_METHODS ∪ DAO_STRING_SQL_METHODS`
   （`execute` / `update` / `delete` / `insert` / `query*` / `selectList` …）；
2. `IbatisCallYieldGate.isIbatisStatementIdCall` 让位（**只对 iBatis 的 8 个入口名生效**，
   `execute` 不在其中 → 让位门根本不触发）；
3. 家族排除（CUSTOM_DAO / HIBERNATE / JPA_SESSION）后，`PreviewReceiverResolver.hasStringLikeArg` 为真即出图标。

→ `execute("deleteTasks", …)`：方法名命中 + 首参是 String 字面量 ⇒ 出图标。
   **没有任何一处检查字面量内容像不像 SQL。**

### 2.2 点击期关键字判定：`startsWith` 无词边界

`psource/JdbcTemplateSqlPreviewService.isLikelySql`：

```kotlin
if (SQL_KEYWORDS.any { lower.startsWith(it) }) return true   // "deleteTasks" → startsWith("delete") == true
```

→ 即便图标只出一次，点开也**真会渲染**一条伪 SQL `deleteTasks;`，比误标更误导。
用户猜的「关键字匹配的问题」正中此处：`deleteTasks` 被当成 `DELETE`。

### 2.3 复现结论

`JdbcTemplateNonSqlLiteralGateTest`（本车道新增，先红后绿）：
用户现场源码上 JDBC 通道 **2 枚图标**（两行 `execute`），期望 0 枚。
另：`JdbcTemplateSqlPreviewServiceTest` 补 `"deleteTasks"` 断言，修复前 `preview()` 返回非 null。

## 三、修复方案（最小面，保热路径红线）

### 3.1 把「语句 id 形态」让位门从 iBatis 入口名推广到全部字符串 SQL 方法名

新增纯函数（放 `psource/`，与 `IbatisCallYieldGate` 同层，零 PSI 遍历、零 resolve）：

```
isBareCommandNameLiteral(text) =
    去掉首尾空白后非空
    且 不含空白
    且 不含 SQL 结构字符（'(' ')' '*' '?' ';' ',' '\'' '"' 换行）
    且 不是单独一个 SQL 关键字（BEGIN / COMMIT / ROLLBACK / CALL …，大小写不敏感）
```

命中即「命令名 / statement-id 形态，绝不可能是 SQL」→ gutter 零图标。

- 为什么判据安全：真实 SQL 文本必然含空白或上述结构字符（`SELECT * FROM …`、`DELETE FROM T WHERE ID = ?`）。
  唯一例外的单关键字语句（`execute("BEGIN")`）用关键字白名单放行。
- 为什么不直接复用 `IbatisCallYieldGate.isStatementIdShape`：那个正则只认 `a.b.c` 标识符点分形态，
  放不下「单 token 且不是关键字」这一更宽的语义（如 `"refreshCache"` 虽同为单 token，但语义相同也非 SQL）。
  iBatis 让位门保持原判据不动（它的职责是「让给 iBatis 箭头」，不是「不是 SQL」）。
- 热路径成本：对**首参为字面量**的候选调用做一次短字符串扫描，遇空白/结构字符立即返回；
  非字面量实参（变量 / 拼接 / `toString()`）不受影响，仍走原乐观路径。

### 3.2 `isLikelySql` 关键字前缀加词边界

`lower.startsWith(it)` → 关键字后必须紧跟非标识符字符（或字符串结束）才算命中；
`SQL_FRAGMENTS` 的 `contains` 同样改为词边界匹配（防 `'updated'`/`'deleteFrom'` 之类子串误命中）。

### 3.3 不改的东西

- 不动 iBatis 让位门与它的 5 个入口名（`JdbcTemplateIbatisMutualExclusionTest` 必须原样绿）。
- 不动 `JDBC_TEMPLATE_METHODS` 白名单本身（`execute` 仍是合法的 JDBC 模板方法名）。
- 不做「全量 SQL 语法校验」——热路径不引语法分析器，非字面量形态（变量拼 SQL）保持乐观。

## 四、负例边界（必须钉在用例里）

| 形态 | 期望 |
|---|---|
| `execute("deleteTasks", payload)` | 0 图标（命令名） |
| `execute("pushProcess", update)` | 0 图标（命令名） |
| `execute("User.selectById", id)` | 0 图标（本就是 iBatis 让位门覆盖的形态） |
| `jdbcTemplate.execute("DELETE FROM T_USER WHERE ID = ?")` | 1 图标 |
| `jdbcTemplate.queryForList("SELECT ID FROM T_USER")` | 1 图标 |
| `jdbcTemplate.execute("BEGIN")` / `("COMMIT")` | 1 图标（单关键字白名单） |
| `sql = "SELECT ..."; jdbcTemplate.queryForList(sql)` | 1 图标（非字面量乐观） |
| `jdbcTemplate.queryForList("SELECT " + c + " FROM T")` | 1 图标（拼接乐观） |
| 点击期 `isLikelySql("deleteTasks")` | false（`preview()` 返回 null） |
| 点击期 `isLikelySql("updated rows")` | false（词边界） |

## 五、交付物

1. `psource/` 新纯函数 + 单测（正负例直调）；
2. `JdbcTemplateSqlGutterLineMarkerProvider` 接入新让位门（O(1)，保持红线注释）；
3. `JdbcTemplateSqlPreviewService.isLikelySql` 词边界化 + 单测；
4. 回归：`JdbcTemplateNonSqlLiteralGateTest`、`JdbcTemplateIbatisMutualExclusionTest`、
   `JdbcTemplateSqlPreviewServiceTest`、`JdbcTemplateMethodDetectorTest` 全绿；
5. 文档：`docs/架构设计/预览触发面清单-说明文档.md` 第 11 行补负例边界；
   `CHANGELOG.md` `[Unreleased]` 记一条（带提交哈希）；
6. 反向验证：摘掉新让位门 → `JdbcTemplateNonSqlLiteralGateTest` 必红（留证 `dev-support/reverse-probes/`）。

## 六、验收口径

- 用户现场源码片段在夹具里复现 → JDBC 通道 0 图标；
- 真实 JDBC SQL 调用（含拼接 / 变量形态）图标不回归；
- `compileKotlin` + `compileTestKotlin` + 上述定向测试类全绿（0 skip）；
- 不 push、不 merge、不打 tag。

---

## 七、二轮补丁（2026-12-08 验收回补：方法定义行入口漏修）

### 7.1 现场

用户在 demo `mybatis-plus-demo/.../repro/CommandDispatchRepro.java` 里验收：两行 `execute("命令名", …)`
的**调用行**已零图标，但 `handle` 的**方法定义行**（第 56 行方法名）仍亮 1 枚预览图标。

### 7.2 根因

漏修了第二条入口：`ui/gutter/StringSqlMethodGutterLineMarkerProvider`（T-DaoSql-04 方法定义锚点）按
「方法体内是否存在候选调用」判定，候选判据是 `isStringSqlMethodCandidate(方法名) + hasStringLikeArg(实参)`
+ iBatis/家族守卫——同样不看字符串内容，`execute("deleteTasks", …)` 因此让整个方法「被认定含 SQL」。
配套的候选收集 `JdbcTemplateSqlPreviewService.collectMethodCandidates` 同样把命令名调用当候选
（`handle` 方法定义点击 / `Alt+Shift+Q` 会列出 `[deleteTasks, pushProcess]` 两条伪 SQL）。

### 7.3 修法

两处接同一判据 `psource/CommandNameLiteralGate.isCommandNameCall(call)`（纯语法 O(1)，与调用行入口同源）：

- `StringSqlMethodGutterLineMarkerProvider.hasStringSqlCall`：命中即 `return@any false`（方法定义零图标）；
- `JdbcTemplateSqlPreviewService.collectMethodCandidates`：命中即从候选里剔除（不再弹伪 SQL 选择框）。

### 7.4 回归与反向验证

- 新增用例（`JdbcTemplateNonSqlLiteralGateTest`，5 例）：
  `test方法定义行_内部封装命令派发_零图标`（修复前实际 `[handle]`）、
  `test方法体候选收集_命令名不算候选`（修复前实际 `[deleteTasks, pushProcess]`）、
  `test方法定义行_真实SQL调用_仍然出图标`（对照）；
- 修复后定向读数：`JdbcTemplateNonSqlLiteralGateTest` 5、`StringSqlMethodGutterLineMarkerProviderTest` 10、
  `StringSqlMethodBodyPrescanTest` 2、`GutterIconDedupTest` 16、`JdbcTemplateIbatisMutualExclusionTest` 5、
  `JdbcTemplateSqlPreviewServiceTest` 13 —— 合计 51 例，0 失败 0 skip；
- 反向探针：把两处让位各自短路（`false &&` / `.filter { true }`）→ 同批 5 例中 **2 红**，红例恰为上述两条
  新增用例；还原后复跑同批全绿。

### 7.5 已知边界（与首轮一致）

含空白的非 SQL 字面量（`execute("hello world")`）在方法定义行仍会亮图标（方法体扫描是引号预筛 + 结构遍历，
不做内容判定），点击期由 `isLikelySql` 词边界拒掉；若要收紧需给方法锚点也加「内容判定」成本，
留作后续评估。
