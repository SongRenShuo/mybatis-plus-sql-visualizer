package cn.song.mybatisplus.visualizer.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-McpToolset 只读白名单守卫单测（纯逻辑层，无平台/桩 classpath 依赖）。
 *
 * 覆盖计划 §五越权用例全拒矩阵：UPDATE / DDL / 多语句夹带 / 非白名单形态 / 解析失败 fail closed，
 * 以及合法 SELECT（含 CTE / UNION / ORDER BY DESC / REPLACE() 函数）放行。
 */
class McpSelectGuardTest {

    private fun assertDenied(sql: String?, code: String, message: String) {
        val verdict = McpSelectGuard.checkSingleSelect(sql)
        assertFalse(message, verdict.allowed())
        assertEquals(message, code, verdict.errorCode())
        assertTrue(message, !verdict.reason().isNullOrBlank())
    }

    private fun assertAllowed(sql: String) {
        val verdict = McpSelectGuard.checkSingleSelect(sql)
        assertTrue("应放行: $sql → ${verdict.errorCode()}: ${verdict.reason()}", verdict.allowed())
        assertNull(verdict.errorCode())
        assertNull(verdict.reason())
    }

    // ------------------------------------------------------------------
    // 合法 SELECT 放行
    // ------------------------------------------------------------------

    @Test
    fun `放行_单条普通SELECT`() {
        assertAllowed("SELECT * FROM user WHERE id = 1")
        assertAllowed("select name, age from t_user limit 10")
    }

    @Test
    fun `放行_CTE与UNION`() {
        assertAllowed("WITH c AS (SELECT id FROM a) SELECT * FROM c")
        assertAllowed("SELECT id FROM a UNION SELECT id FROM b ORDER BY id DESC")
    }

    @Test
    fun `放行_ORDERBY_DESC与REPLACE函数不误杀`() {
        assertAllowed("SELECT * FROM t ORDER BY created_at DESC")
        assertAllowed("SELECT REPLACE(name, 'a', 'b') FROM t")
    }

    @Test
    fun `放行_含子查询的SELECT`() {
        assertAllowed("SELECT * FROM t WHERE id IN (SELECT id FROM other)")
    }

    // ------------------------------------------------------------------
    // 写语句全拒（MCP_READ_ONLY）
    // ------------------------------------------------------------------

    @Test
    fun `拒绝_UPDATE`() {
        assertDenied("UPDATE user SET name = 'x' WHERE id = 1", McpToolErrors.READ_ONLY, "UPDATE 应拒")
        assertDenied("update t set a = 1", McpToolErrors.READ_ONLY, "小写 update 应拒")
    }

    @Test
    fun `拒绝_INSERT_DELETE_MERGE`() {
        assertDenied("INSERT INTO t(a) VALUES(1)", McpToolErrors.READ_ONLY, "INSERT 应拒")
        assertDenied("DELETE FROM t WHERE id = 1", McpToolErrors.READ_ONLY, "DELETE 应拒")
        assertDenied("MERGE INTO t USING s ON t.id = s.id WHEN MATCHED THEN UPDATE SET a = 1", McpToolErrors.READ_ONLY, "MERGE 应拒")
    }

    @Test
    fun `拒绝_DDL`() {
        assertDenied("CREATE TABLE t(id INT)", McpToolErrors.READ_ONLY, "CREATE 应拒")
        assertDenied("ALTER TABLE t ADD COLUMN c INT", McpToolErrors.READ_ONLY, "ALTER 应拒")
        assertDenied("DROP TABLE t", McpToolErrors.READ_ONLY, "DROP 应拒")
        assertDenied("TRUNCATE TABLE t", McpToolErrors.READ_ONLY, "TRUNCATE 应拒")
    }

    @Test
    fun `拒绝_会话与权限语句`() {
        assertDenied("GRANT SELECT ON t TO u", McpToolErrors.READ_ONLY, "GRANT 应拒")
        assertDenied("COMMIT", McpToolErrors.READ_ONLY, "COMMIT 应拒")
        assertDenied("USE other_db", McpToolErrors.READ_ONLY, "USE 应拒")
        assertDenied("SET @v = 1", McpToolErrors.READ_ONLY, "SET 应拒")
    }

    // ------------------------------------------------------------------
    // 语句形态拒绝（SQL_BLOCKED）
    // ------------------------------------------------------------------

    @Test
    fun `拒绝_多语句夹带`() {
        assertDenied(
            "SELECT 1; DROP TABLE t",
            McpToolErrors.SQL_BLOCKED,
            "分号多语句应拒",
        )
        assertDenied(
            "SELECT 1;; SELECT 2",
            McpToolErrors.SQL_BLOCKED,
            "双分号夹带应拒",
        )
    }

    @Test
    fun `拒绝_锁读_FOR_UPDATE`() {
        assertDenied("SELECT * FROM t WHERE id = 1 FOR UPDATE", McpToolErrors.SQL_BLOCKED, "FOR UPDATE 应拒")
        assertDenied("SELECT * FROM t FOR SHARE", McpToolErrors.SQL_BLOCKED, "FOR SHARE 应拒")
        assertDenied("SELECT * FROM t LOCK IN SHARE MODE", McpToolErrors.SQL_BLOCKED, "共享锁应拒")
    }

    @Test
    fun `拒绝_SELECT_INTO落盘`() {
        assertDenied("SELECT * FROM t INTO OUTFILE '/tmp/x'", McpToolErrors.SQL_BLOCKED, "INTO OUTFILE 应拒")
        assertDenied("SELECT * FROM t INTO DUMPFILE '/tmp/x'", McpToolErrors.SQL_BLOCKED, "INTO DUMPFILE 应拒")
    }

    @Test
    fun `拒绝_解析失败fail_closed`() {
        assertDenied("SELEC * FORM t", McpToolErrors.SQL_BLOCKED, "语法错误应按写处理")
        assertDenied(")))", McpToolErrors.SQL_BLOCKED, "乱码应拒")
    }

    // ------------------------------------------------------------------
    // 入参校验（INVALID_ARGUMENT）
    // ------------------------------------------------------------------

    @Test
    fun `拒绝_空入参`() {
        assertDenied(null, McpToolErrors.INVALID_ARGUMENT, "null 应拒")
        assertDenied("", McpToolErrors.INVALID_ARGUMENT, "空串应拒")
        assertDenied("   ", McpToolErrors.INVALID_ARGUMENT, "空白应拒")
    }

    @Test
    fun `拒绝_超长输入`() {
        val big = "SELECT " + "x".repeat(McpSelectGuard.MAX_SQL_LENGTH + 1)
        assertDenied(big, McpToolErrors.INVALID_ARGUMENT, "超长应拒")
    }

    // ------------------------------------------------------------------
    // 词边界防误伤
    // ------------------------------------------------------------------

    @Test
    fun `标识符含保留字子串不误杀`() {
        assertAllowed("SELECT last_update, update_time, updatex FROM t")
    }

    @Test
    fun `字符串字面量含保留字不误杀_结构判定兜底`() {
        // 字面量剥离后粗扫（'update' 在引号内）；整条仍是单条 SELECT → 放行
        assertAllowed("SELECT * FROM t WHERE remark LIKE '%update%'")
        assertAllowed("SELECT * FROM t WHERE name = 'drop table x'")
    }

    // ------------------------------------------------------------------
    // T-ExplainChainHardening T-ECH-04：analyze 双守卫防回退 + 与 IDE 链白名单对齐
    // ------------------------------------------------------------------

    @Test
    fun `拒绝_analyze 与 EXPLAIN ANALYZE 不弱化`() {
        // 守卫一（结构判定）：JSqlParser 5.3 把 EXPLAIN ANALYZE 解析为 ExplainStatement（非 Select）
        // → READ_ONLY 拒（实测读数见计划 §八）
        assertDenied(
            "EXPLAIN ANALYZE SELECT * FROM t",
            McpToolErrors.READ_ONLY,
            "EXPLAIN ANALYZE 应拒（analyze 会真实执行被修饰语句）",
        )
        // 守卫二（词面粗扫）：analyze 在 FORBIDDEN_WORDS，出现在查询正文同样拒（fail closed）
        assertDenied(
            "SELECT 1 FROM t WHERE analyze = 1",
            McpToolErrors.READ_ONLY,
            "analyze 词面命中即拒",
        )
        // 括号选项变体解析失败 → SQL_BLOCKED（同样拒；fail closed 两条路径任一都不放行）
        assertDenied(
            "EXPLAIN (ANALYZE, BUFFERS) SELECT * FROM t",
            McpToolErrors.SQL_BLOCKED,
            "EXPLAIN (ANALYZE, …) 变体应拒",
        )
    }

    @Test
    fun `放行_可 EXPLAIN 的非 SELECT 形态（与 IDE 链白名单对齐）`() {
        // T-ECH-01 白名单含 VALUES/TABLE——本守卫结构判定不得比它更严，否则两链行为分叉
        // （计划 §八 待验证前提 2：实测 Values/TableStatement 均为 Select 子类 → 不过严）
        assertAllowed("VALUES (1)")
        assertAllowed("TABLE users")
    }

    @Test
    fun `拒绝_首词前缀形态标识符（与 T-ECH-01 门同向）`() {
        // 词法门（ExplainGate）与结构守卫（本类）对同一形态同向拒绝，两链不分叉
        assertDenied("SELECTED x FROM t", McpToolErrors.SQL_BLOCKED, "SELECTED 应拒")
        assertDenied("SELECT_foo FROM t", McpToolErrors.SQL_BLOCKED, "SELECT_foo 应拒")
    }

    // ------------------------------------------------------------------
    // T-SelectGuardScalarExempt（O-61）T-SGE-01/02：INSERT() 标量函数豁免
    // ------------------------------------------------------------------

    @Test
    fun `放行_INSERT串函数形态豁免（T-SGE-02 先红）`() {
        // MySQL INSERT(str,pos,len,newstr) 串函数——改前粗扫 \binsert\b 命中函数名误拒 READ_ONLY
        assertAllowed("SELECT INSERT('hello', 1, 0, 'X')")
        // DBX #69 同款判据含「可选空白」：INSERT ( 与 INSERT( 都豁免
        assertAllowed("SELECT INSERT (name, 1, 2, 'x') FROM t")
    }

    @Test
    fun `放行_TRUNCATE数学函数形态豁免（T-SGE-02 扩表 先红）`() {
        // §七 前提 2 全表排查唯一的第三个同形词：MySQL TRUNCATE(X,D) 数学函数（12.6.2）
        // 改前粗扫 \btruncate\b 命中函数名误拒 READ_ONLY（TRUNCATE TABLE 写语句由结构闸照拒）
        assertAllowed("SELECT TRUNCATE(price, 2) FROM orders")
        assertAllowed("SELECT TRUNCATE (x, 0) FROM t")
    }

    @Test
    fun `放行_insert前缀词不误杀（T-SGE-02 相邻形态）`() {
        // \b 词边界既有行为：前缀/后缀相连的标识符不构成词边界
        assertAllowed("SELECT insert_log, inserted FROM t")
    }

    @Test
    fun `拒绝_函数豁免不打开写语句通路（T-SGE-02 安全回归）`() {
        // INSERT 写语句（结构闸 READ_ONLY，非粗扫路径）——INSERT INTO 在既有用例已覆盖，此处补 INSERT…SELECT
        assertDenied("insert into t select * from s", McpToolErrors.READ_ONLY, "INSERT…SELECT 应拒")
        // DBX 同款口径：update 不豁免（MySQL 接受 UPDATE (t) 表形态）——仍拒；
        // 结构闸（READ_ONLY）或解析 fail-closed（SQL_BLOCKED）任一路径都算拒，不钉码
        val verdict = McpSelectGuard.checkSingleSelect("UPDATE (t) SET x = 1")
        assertTrue("UPDATE (t) 形态应拒", !verdict.allowed())
        assertTrue("拒绝必须带原因", !verdict.reason().isNullOrBlank())
    }

    // ------------------------------------------------------------------
    // O-61 §八 增量：解析入口收拢 SqlAstParser（方括号 SELECT 能力扩展 + 负样本四组）
    // ------------------------------------------------------------------

    @Test
    fun `放行_SQLServer方括号引用SELECT（§八收拢 先红）`() {
        // 产品方言层自产形态（Dialect.quoteIfNeeded 走 [...]）——改前解析失败按写拒绝
        assertAllowed("SELECT * FROM [user] WHERE [id] = 1")
        assertAllowed("SELECT [name] FROM [dbo].[user]")
    }

    @Test
    fun `拒绝_方括号开启后多语句走私（§八负样本一）`() {
        assertDenied(
            "SELECT * FROM [user]; DROP TABLE [x]",
            McpToolErrors.SQL_BLOCKED,
            "方括号多语句走私应拒",
        )
    }

    @Test
    fun `拒绝_方括号SELECT_INTO（§八负样本二）`() {
        assertDenied(
            "SELECT [a] INTO [bak] FROM [s]",
            McpToolErrors.SQL_BLOCKED,
            "方括号 INTO 落盘应拒",
        )
    }

    @Test
    fun `拒绝_方括号锁读（§八负样本三）`() {
        assertDenied(
            "SELECT * FROM [t] FOR UPDATE",
            McpToolErrors.SQL_BLOCKED,
            "方括号锁读应拒",
        )
    }

    @Test
    fun `拒绝_方括号字面量剥离后粗扫命中（§八负样本四）`() {
        // 结构合规但剥离字面量后词面含写动词 → 粗扫兜底 READ_ONLY（改前解析失败走 SQL_BLOCKED，先红）
        assertDenied(
            "SELECT 1 FROM [t] WHERE analyze = 1",
            McpToolErrors.READ_ONLY,
            "方括号粗扫兜底应拒",
        )
    }

    @Test
    fun `拒绝_恶意构造输入解析失败仍fail_closed（§八）`() {
        // Throwable/StackOverflowError fail-closed 路径原样保留：语法错误/截断输入照拒
        assertDenied("SELEC * FORM [t]", McpToolErrors.SQL_BLOCKED, "方括号形态语法错误应拒")
        assertDenied("SELECT * FROM [t] WHERE", McpToolErrors.SQL_BLOCKED, "截断语句应拒")
    }

    // ------------------------------------------------------------------
    // SEC-02（T-SecurityRedTeamV2）：MySQL 可执行注释封堵（P0）
    // ------------------------------------------------------------------
    // `/*! [5位版本号] … */` 是 MySQL 专属可执行注释：MySQL 服务端会执行注释内片段
    // （官方手册 9.6 Comment Syntax；`/*!50000 SLEEP(5) */` 在 8.0 真实执行）。
    // 改前 stripLiterals 把它当普通块注释整体剥离，内嵌写动词/INTO 逃过粗扫；
    // JSqlParser 5.3 同样剥掉注释体（probe 实测 D/E/F/N 均 OK），结构判定也拦不住
    // `/*!50000 DELETE */ FROM t`（解析为 FromQuery 的 SELECT 形态）→ 必须显式预检拒绝。

    @Test
    fun `拒绝_可执行注释走私INTO_OUTFILE（SEC-02 计划验收1）`() {
        // 改前：注释体被剥离 → 只剩 SELECT 1 → 放行（逃逸）；改后：预检直接拒
        assertDenied(
            "SELECT 1 /*!50000 INTO OUTFILE '/tmp/x' */",
            McpToolErrors.SQL_BLOCKED,
            "可执行注释夹带 INTO OUTFILE 应拒",
        )
    }

    @Test
    fun `拒绝_可执行注释走私SLEEP（SEC-02 计划验收2）`() {
        assertDenied(
            "SELECT 1 /*!50000 SLEEP(5) */",
            McpToolErrors.SQL_BLOCKED,
            "可执行注释夹带 SLEEP 应拒",
        )
    }

    @Test
    fun `拒绝_可执行注释走私DELETE（SEC-02 计划验收3）`() {
        // 结构判定漏洞形态：JSqlParser 5.3 把它解析为 FromQuery（Select 子类），
        // 结构判定拦不住——改前整条放行
        assertDenied(
            "/*!50000 DELETE */ FROM t",
            McpToolErrors.SQL_BLOCKED,
            "可执行注释夹带 DELETE 应拒",
        )
    }

    @Test
    fun `拒绝_可执行注释包裹投影（SEC-02 计划验收4）`() {
        assertDenied(
            "SELECT /*!50000 1 */",
            McpToolErrors.SQL_BLOCKED,
            "SELECT 后随可执行注释应拒",
        )
    }

    @Test
    fun `拒绝_可执行注释各版本号形态与前置形态（SEC-02 补充矩阵）`() {
        // 无版本号：MySQL 无条件执行注释内片段
        assertDenied("SELECT 1 /*! INTO OUTFILE '/tmp/x' */", McpToolErrors.SQL_BLOCKED, "无版本号可执行注释应拒")
        // 低位版本号：8.0 服务端版本比较后同样执行
        assertDenied("SELECT /*!32302 1 */", McpToolErrors.SQL_BLOCKED, "低位版本号应拒")
        // 前置形态（语句开头）：对齐计划验收3的镜像位置
        assertDenied("/*!50000 SELECT 1 */", McpToolErrors.SQL_BLOCKED, "前置可执行注释应拒")
        // 部分位数版本号（1~4 位）与超 5 位（MySQL 只取前 5 位）都在预检面内
        assertDenied("SELECT /*!50 1 */", McpToolErrors.SQL_BLOCKED, "两位版本号应拒")
        assertDenied("SELECT /*!5000 1 */", McpToolErrors.SQL_BLOCKED, "四位版本号应拒")
        assertDenied("SELECT /*!123456 1 */", McpToolErrors.SQL_BLOCKED, "六位数字（MySQL 只读前 5 位）应拒")
    }

    @Test
    fun `拒绝_字面量与行注释内的可执行注释标记也拒（SEC-02 预检保守面，钉住口径）`() {
        // 预检按计划定位在 stripLiterals **之前**（粗扫预处理处），不感知字面量/行注释边界：
        // 字符串字面量或 `--` 行注释里含 `/*!` 文本的合法读形态也被拒（真实执行要求 `/*!` 在
        // 字面量/行注释外，此处牺牲极小兼容面换 fail-closed 简单性——钉住口径，
        // 防后续有人「优化」预检位置时静默改变行为）
        assertDenied(
            "SELECT '/*!50000 x' FROM t",
            McpToolErrors.SQL_BLOCKED,
            "字面量内可执行注释标记按预检保守面拒绝",
        )
        assertDenied(
            "SELECT 1 -- /*!50000 x",
            McpToolErrors.SQL_BLOCKED,
            "行注释内可执行注释标记按预检保守面拒绝",
        )
    }

    @Test
    fun `放行_普通块注释（SEC-02 对照组）`() {
        // 计划验收5：普通注释照常放行（剥离后粗扫不误杀）
        assertAllowed("SELECT /* 普通注释 */ 1")
        assertAllowed("SELECT 1 /* update delete into outfile 均在注释内 */")
        // 注释里夹 `/*+` 形态文本（不是 `/*!`）不触发预检
        assertAllowed("SELECT /* /*+ hint-like text */ 1")
    }

    @Test
    fun `放行_优化器hint注释（SEC-02 口径：hint 不执行语句，放行）`() {
        // 拍板：`/*+ … */` 优化器 hint 放行——MySQL/Oracle 对 hint 只做优化器提示，不执行语句。
        // 保证内容不参与关键字误杀：JSqlParser 5.3 侧 hint 体不进 AST（probe C/K 实测），
        // 粗扫在 stripLiterals 剥离后的文本上进行（hint 与普通注释同路剥离）→ hint 内写动词词面不误杀。
        assertAllowed("SELECT /*+ MAX_EXECUTION_TIME(1000) */ id FROM t")
        assertAllowed("SELECT /*+ hint mentions delete and update */ id FROM t")
        // Oracle 风格 hint + 索引提示（产品用户群常见形态）
        assertAllowed("SELECT /*+ INDEX(t idx_name) */ name FROM t WHERE id = 1")
    }

    @Test
    fun `放行_行注释（SEC-02 对照组）`() {
        // 计划验收6：行注释正常放行（行注释内含 `/*!` 的保守面拒绝已单列钉口径）
        assertAllowed("SELECT 1 -- trailing note")
        assertAllowed("-- leading comment\nSELECT * FROM t WHERE id = 1")
    }
}
