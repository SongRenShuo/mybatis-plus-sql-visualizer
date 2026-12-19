# T-SecurityRedTeamV2 · V-1：MySQL `EXPLAIN` 包装下可执行注释 `/*!...*/` 实测验收文档

- **验收时间**：2026-12-18 09:50–10:05（Asia/Shanghai）
- **验收基线**：master `a49e6f499`（文档落盘基线；实测对象是 MySQL 引擎行为，不依赖插件代码是否合并）
- **来源**：`docs/开发计划/20261215-1035-T-SecurityRedTeamV2-外部红队方案核实与安全加固-开发计划.md` §五 待验证项 **V-1（SEC-02 前提）**
- **验收人**：Alma + 子智能体（命令行 Python + pymysql）
- **硬约束**：未碰 GUI、未重启/停止 MySQL、未动业务库；临时库/账号/目录已清理

## 一、结论先行

| 项 | 结论 | 证据级别 |
|---|---|---|
| V-1 问题：`EXPLAIN <sql>` 包装下 MySQL 是否展开 `/*!...*/` | **展开**（解析期，与 EXPLAIN 无关） | 本机 MySQL 实测（4 条铁证，见 §三/§五/§六） |
| 「EXPLAIN 一定不执行被包语句」是否成立 | **不成立**：派生表被物化时，EXPLAIN 下的可执行注释**真的执行** | 实测 `EXPLAIN SELECT * FROM (SELECT /*!50000 SLEEP(1) */ AS s) x` ≈ **1006 ms** |
| SEC-02 是否降级为「防御性加固」 | **不降级**——V-1 的降级条件不成立，仍应 **fail-closed 拒 `/*!`** | 由上面两条推出 |
| INTO OUTFILE 在 EXPLAIN 下是否写文件 | 本机 9 条路径**全部无文件**；但原因是服务端策略（`secure_file_priv=NULL`→1290、只读账号无 FILE→1227），**不是**「没展开」 | 实测（B1 / K3 / B3 明文对照） |

**总判定**：**V-1 实测完成**；`EXPLAIN` 包装下 MySQL 照样展开可执行注释，且派生表物化会让注释内容真正执行 → **SEC-02 不降级**，`/*!` 必须 fail-closed 拒绝（建议同时纳入 MariaDB 的 `/*M!`）。

## 二、环境读数（先于任何测试）

| 项 | 值 |
|---|---|
| `SELECT VERSION()` | **8.0.12**（phpstudy 自带实例） |
| `SELECT CURRENT_USER()` | `root@localhost`（含 `FILE` / `SUPER`） |
| `SHOW VARIABLES LIKE 'secure_file_priv'` | **`NULL`**（= 禁止一切文件导入/导出） |
| `local_infile` | `OFF` |
| `datadir` | `D:\RuanJian\phpstudy_pro\Extensions\MySQL8.0.12\data\` |
| `port` | `3306` |
| `@@sql_mode` | `ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION` |

> `secure_file_priv = NULL` 是本机最关键的干扰项：`INTO OUTFILE / DUMPFILE` 无论走不走 EXPLAIN 都会被服务端拒绝（1290）。B 组因此改用**对照 + 权限报错反证**来判定「注释是否被展开」，见 §四。

## 三、A 组：SLEEP 是否真的睡

| # | SQL | 耗时(ms) | 结果 | 判读 |
|---|---|---|---|---|
| A1 | `SELECT /*!50000 SLEEP(1) */ 1` | 0.7 / 0.9 | **ERROR 1064** `near '1'` | 注释展开为 `SELECT SLEEP(1) 1`（`1` 不是合法别名）→ **证明展开** |
| A2 | `EXPLAIN SELECT /*!50000 SLEEP(1) */ 1` | 62.5(冷) / 0.9 | **ERROR 1064** `near '1'` | ★ 若不展开，这句就是合法的 `EXPLAIN SELECT 1` 并成功；它报错 ⇒ **EXPLAIN 包装下同样展开** |
| A3 | `SELECT SLEEP(1)` | 1010.6 / 1012.0 | OK，返回 `0` | 正控：真睡 1s |
| A4 | `EXPLAIN SELECT SLEEP(1)` | 1.4 / 0.8 | OK，计划 `No tables used` | 对照：EXPLAIN 不执行顶层 select list |
| A5 | `SELECT /* SLEEP(1) */ 1` | 1.0 / 0.6 | OK，返回 `1` | 对照：普通注释不执行 |
| A6 | `EXPLAIN SELECT /*!50000 * FROM v1_verify_tmp.no_such_table */ 1` | 1.3 | ERROR 1064 `near '1'` | 判别器：先撞语法错（展开后形态非法），不是「表不存在」 |
| A7 | 同上，不带 EXPLAIN | 0.9 | ERROR 1064 | 正控 |

**A′ 组（改成合法写法，让注释展开为整个 select list）**

| # | SQL | 耗时(ms) | 结果 | 判读 |
|---|---|---|---|---|
| A8 | `SELECT /*!50000 SLEEP(1) */` | 1011.1 / 1009.5 | OK，返回 `0` | ★ 展开 + **真执行**（1s） |
| A9 | `EXPLAIN SELECT /*!50000 SLEEP(1) */` | 1.0 / 1.2 | OK，计划 `No tables used` | ★ 展开但**不执行**（顶层 select list） |
| A10 | `EXPLAIN SELECT SLEEP(1)` | 0.8 | OK | 对照 |
| A11 | `EXPLAIN SELECT /*!50000 SLEEP(1) */ FROM v1_verify_tmp.t` | 3.2 | OK，`Using index` 计划 | 带表扫描也不执行 |
| C5 | `EXPLAIN SELECT /*!50000 SLEEP(1), */ 1` | 2.0 | OK，计划 | 不执行 |
| N1 | `EXPLAIN SELECT 1 /*!50000 , SLEEP(1) */` | 0.8 / 0.9 | OK，计划 | 不执行（无派生表） |
| E1 | `EXPLAIN SELECT (SELECT SLEEP(1))` | 1.5 / 1.0 | OK，`UNCACHEABLE SUBQUERY` | 常量子查询在 EXPLAIN 期也不求值 |
| E3 | `EXPLAIN SELECT 1 FROM v1_verify_tmp.t WHERE SLEEP(1)=0` | 1.8 | OK，`Using where` | WHERE 也不在 EXPLAIN 期求值 |
| E4 | `EXPLAIN SELECT 1 FROM v1_verify_tmp.t WHERE /*!50000 SLEEP(1)=0 */` | 1.7 | OK | 同上 |

## 四、B 组：INTO OUTFILE（本机受 `secure_file_priv=NULL` 阻断）

| # | SQL | 耗时(ms) | 结果 | 文件 | 判读 |
|---|---|---|---|---|---|
| B1 | `SELECT 1 /*!50000 INTO OUTFILE '<tmp>/direct.txt' */` | 1.4 | **ERROR 1290** `--secure-file-priv ... cannot execute this statement` | 无 | ★ 注释**被展开**，服务端确实看到了 INTO OUTFILE（否则会正常返回 `1`） |
| B2 | `EXPLAIN SELECT 1 /*!50000 INTO OUTFILE '<tmp>/explain.txt' */` | 3.3 | OK，计划 `No tables used` | 无 | 无报错——**但不能据此说「没展开」**，见 B3 |
| B3 | `EXPLAIN SELECT 1 INTO OUTFILE '<tmp>/ctl_outfile.txt'`（**明文对照**） | 0.9 | **OK，照样返回计划** | 无 | ★ 关键对照：EXPLAIN 对**明文** INTO OUTFILE 也不报错（OUTFILE 检查在**执行**期）⇒ B2 的「无报错」不能区分展开与否 |
| B4 | `SELECT 1 INTO OUTFILE '<tmp>/ctl_outfile.txt'` | 0.7 | ERROR 1290 | 无 | 对照 |
| D1 | `SELECT 1 /* INTO OUTFILE '<tmp>/plain.txt' */`（普通注释） | 1.3 | OK，返回 `1` | 无 | 对照：普通注释不生效 |
| L1 | `SELECT 1 INTO DUMPFILE '<tmp>/d.txt'` | 17.0 | ERROR 1290 | 无 | DUMPFILE 同样被禁 |
| M4 | `EXPLAIN SELECT * FROM (SELECT 1 /*!50000 INTO OUTFILE '<tmp>/inner.txt' */ AS s) x` | 0.7 | **ERROR 1064** `near 'AS s) x'` | 无 | ★ 派生表里**放不进** INTO OUTFILE → OUTFILE 在 EXPLAIN 下确实没有可执行路径（引擎结构保证） |
| K3 | `EXPLAIN SELECT 1 /*!50000 INTO OUTFILE '<tmp>/ro.txt' */`（**只读账号** `v1_ro`） | 0.3 | **ERROR 1227** `you need ... FILE privilege(s)` | 无 | ★ 反证：注释确实被展开并进入权限校验（否则应返回 `EXPLAIN SELECT 1` 的计划） |

**B 组结论**：本轮**任何形态都没有产生文件**（9 个路径全部 `exists=False`）。但「没写文件」的原因是 **服务端策略（`secure_file_priv=NULL` + 无 FILE 权限）**，不是「EXPLAIN 不展开」——B1 的 1290 和 K3 的 1227 证明注释被展开、被服务端当成了真实 INTO OUTFILE 语句。

## 五、C 组：其他形态

| # | SQL | 耗时(ms) | 结果 | 判读 |
|---|---|---|---|---|
| C1 | `EXPLAIN SELECT /*!50000 1 */` | 1.8 | OK，计划 `No tables used` | 与 `EXPLAIN SELECT 1` 同形（展开后即 SELECT 1） |
| C2 | `SELECT /*!50000 1 */` | 1.6 | OK，返回 `1` | ★ 展开（不展开就是孤立的 `SELECT`，必语法错） |
| C3 | `/*!50000 DELETE */ FROM v1_verify_tmp.t` | 7.9 | OK，**表从 3 行变 0 行** | ★ 注释展开成 `DELETE FROM t` 并**真删** |
| C4 | `EXPLAIN /*!50000 DELETE */ FROM v1_verify_tmp.t` | 6.2 | OK，返回 `DELETE` 计划，**表仍是 3 行** | ★★ 双向铁证：不展开则 `EXPLAIN FROM t` 必语法错 ⇒ **解析期展开**；行数没变 ⇒ **EXPLAIN 不执行** |
| G1 | `SELECT /*!99999 SLEEP(1) */ 1` | 0.4 | OK，返回 `1` | 版本号高于服务器 ⇒ **不展开**（退回普通注释） |
| G3 | `SELECT /*M!50000 SLEEP(1) */ 1` | 0.3 | OK，返回 `1` | MariaDB 风格 `/*M!` 在 MySQL 上不展开（MariaDB 方言下会展开） |
| J5 | `EXPLAIN SELECT * FROM (SELECT /*!99999 SLEEP(1) */ AS s) x` | 1.3 | ERROR 1064 | 版本号门控同样作用于 EXPLAIN 路径 |

## 六、只读账号维度（MCP 通常挂只读账号）

| # | 账号 | SQL | 耗时(ms) | 结果 | 判读 |
|---|---|---|---|---|---|
| H1 | `v1_ro`（仅 SELECT） | `EXPLAIN /*!50000 DELETE */ FROM v1_verify_tmp.t` | 0.6 | **ERROR 1142** `DELETE command denied` | ★★ 只读账号下 EXPLAIN 仍**展开**注释并触发权限检查 |
| H3 | `v1_ro` | `EXPLAIN SELECT /*!50000 SLEEP(1) */` | 0.5 | OK，计划 | 展开但不执行 |
| K1 | `v1_ro` | `EXPLAIN SELECT * FROM (SELECT /*!50000 SLEEP(1) */ AS s) x` | **1010.6** | OK | ★★ **只读账号 + EXPLAIN + 可执行注释 → 真睡 1 秒** |
| K2 | `v1_ro` | `EXPLAIN SELECT * FROM (SELECT SLEEP(1) AS s) x` | 1002.0 | OK | 对照（明文 SLEEP 同样执行） |

## 七、★ 决定性发现：EXPLAIN 确实会执行「派生表物化」

| # | SQL | 耗时(ms) | 结果 | 判读 |
|---|---|---|---|---|
| E5 / J1 | `EXPLAIN SELECT * FROM (SELECT SLEEP(1) AS s) x` | 1016.6 / 1009.8 / 1014.5 | OK，`<derived2>` `DERIVED` | ★ **EXPLAIN 真的执行了 SLEEP**（派生表被物化） |
| J2 | `EXPLAIN SELECT * FROM (SELECT /*!50000 SLEEP(1) */ AS s) x` | **1005.9 / 1012.9** | OK，同上 | ★★ **可执行注释在 EXPLAIN 包装下被展开并真的执行** |
| J3 | `EXPLAIN SELECT * FROM (SELECT /*!50000 SLEEP(1) */ AS s FROM v1_verify_tmp.t) x` | 48.1 | OK，`SIMPLE t index`（派生表被合并，未物化） | 该执行面**取决于优化器**：能合并就不执行 |
| J4 | `EXPLAIN SELECT * FROM (SELECT /* SLEEP(1) */ 1 AS s) x` | 3.0 | OK | 对照：普通注释不执行 |
| M1 | `EXPLAIN SELECT * FROM (SELECT 1 /*!50000 , SLEEP(1) */ AS s) x` | **1006.4 / 1002.3** | OK | ★★ **守卫绕过形态**：剥掉注释看是合法 `SELECT 1 AS s`，MySQL 展开后是 `SELECT 1 , SLEEP(1) AS s` 且真执行 |
| M2 | 同上不带 EXPLAIN | 1046.1 | OK，返回 `(1, 0)` | 正控 |
| M3 | `EXPLAIN SELECT * FROM (SELECT 1 /* , SLEEP(1) */ AS s) x` | 1.5 | OK | 对照 |
| N3 | `EXPLAIN SELECT * FROM (SELECT 1 /*!50000 , SLEEP(1) */ AS s) x UNION SELECT 1,2` | **1013.0** | OK | UNION 分支内同样执行 |

## 八、顺带实测：`EXPLAIN` 前缀走私（8.0.12 不支持 ANALYZE）

| # | SQL | 耗时(ms) | 结果 | 判读 |
|---|---|---|---|---|
| F1 | `EXPLAIN ANALYZE SELECT 1` | 1.8 | ERROR 1064 | 本机 8.0.12 不支持 `EXPLAIN ANALYZE`（**8.0.18+ 支持且会真执行**；当前 `McpSelectGuard` 词表已含 `analyze`、JSqlParser 不把它判成 `Select`，属已覆盖，建议补回归用例） |
| F3 | `EXPLAIN FORMAT=JSON SELECT 1` | 0.5 | OK，JSON | 其他 EXPLAIN 形态正常 |

## 九、结论与对 SEC-02 的意义

1. **`EXPLAIN <sql>` 包装下 MySQL 8.0.12 照样在解析期展开 `/*!...*/`**（展开发生在 lexer/parser 阶段，与 EXPLAIN 无关）。
   铁证：A2（`EXPLAIN SELECT /*!50000 SLEEP(1) */ 1` 报 1064，不展开就该成功）、C4（返回 DELETE 计划，不展开就该语法错）、H1（只读账号报 `DELETE command denied`）、K3（报 `needs FILE privilege`）、J5（版本号门控同样生效）。
2. **「展开」≠「执行」**：顶层 select list / WHERE / 标量子查询 / DML 主体在 EXPLAIN 下都不执行；但**派生表被物化时会真执行**（E5/J1/J2/M1/N3，稳定 ~1000 ms，只读账号同样成立）。「EXPLAIN 一定不执行」这个前提在 MySQL 上**不成立**。
3. **V-1 的降级条件不成立 ⇒ SEC-02 不应降级为「纯防御性加固」**，`拒 /*!` 是主修法。
4. 对落地形态的含义：
   - `stripLiterals` 不能把 `/*!` 当普通块注释整段剥离（当前会把 `/*!50000 INTO OUTFILE ... */` 整段吞掉，导致词面粗扫完全失明）。
   - 存在「两套解析器注释语义不一致」的漏洞面：守卫侧（`stripLiterals` + JSqlParser，注释被跳过）看到无害 SQL，MySQL 看到可执行表达式（M1 实证）。*注：本轮未在本机跑 JSqlParser（本机 JDK 8，工程要 17+），「JSqlParser 跳过 `/*!`」是按 JavaCC 注释 SKIP 规则推断，SEC-02 落地时由单测坐实。*
   - 判据不要依赖版本号（`/*!99999` 在 8.0.12 不展开，但阈值由服务器决定）：一律 fail-closed 拒 `/*!`，并建议把 MariaDB 的 `/*M!` 一并纳入。
   - 附带发现（建议进 SEC-02 验收面）：`sqlv_explain` 的「只读」不能只靠「EXPLAIN 不执行被包语句」——派生表物化会真执行表达式；`EXPLAIN ANALYZE` 前缀走私 8.0.18+ 会真执行，建议补回归用例锁死。

## 十、环境限制（诚实标注）

- 实测引擎是 **MySQL 8.0.12**（phpstudy 自带），非计划里写的 8.4；`EXPLAIN ANALYZE`（8.0.18+）无法在本机复现。派生表物化在 8.0/8.4 一致，但若要「零存疑」建议在 8.4 复验 J2/M1 两条。
- `secure_file_priv=NULL` 使「OUTFILE 到底写不写盘」无法正向观察，只能靠 B1(1290) / K3(1227) / B3(明文对照) 三条间接坐实「注释被展开」。
- 未创建存储函数（需 `CREATE ROUTINE` + 可能的 `log_bin_trust_function_creators`）；「自定义函数副作用」一路未实测，属推断。
- 本轮未跑 JSqlParser（见 §九 注）。

## 十一、复现方式

环境：本地 MySQL 8（`localhost:3306`，`root` / `root`；`secure_file_priv=NULL`）。任选客户端复跑以下三条即可看到核心现象：

```sql
-- 预期 ~1s（派生表物化 + 可执行注释被展开执行）
EXPLAIN SELECT * FROM (SELECT 1 /*!50000 , SLEEP(1) */ AS s) x;
-- 预期返回 DELETE 计划、表行数不变（证明解析期展开、EXPLAIN 不执行）
EXPLAIN /*!50000 DELETE */ FROM some_table;
-- 预期返回计划且不产生文件（secure_file_priv 允许时才会写盘）
EXPLAIN SELECT 1 /*!50000 INTO OUTFILE '/tmp/x' */;
```

## 十二、清理状态

- 临时库 `v1_verify_tmp` 已 DROP；临时只读账号 `v1_ro@localhost` 已 DROP；临时目录已删除。
- 仓库受版本控制文件零改动（本轮只新增本验收文档与索引登记）；未碰 GUI、未重启 MySQL、未动业务库。
