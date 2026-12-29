package cn.song.mybatisplus.visualizer.sql.rollback

import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回滚 SQL 生成器测试（T-RollbackSql P1-F1/F2）：普通 JUnit（零 IDE fixture），
 * 覆盖开发计划 §4.1 用例清单——单行/多行 INSERT、上限截断、谓词形态、转义、
 * 注释剥离、类型拒绝、UPDATE/DELETE 指引、多语句、主键偏好、评级与自查模板，
 * 以及 P2 快照回填（TSV 解析 / INSERT 回填 / UPDATE 反向乐观锁）。
 */
class RollbackSqlGeneratorTest {

    private fun generate(sql: String, pk: List<String>? = null) = RollbackSqlGenerator.generate(sql, pk)

    // ======================== INSERT→DELETE（P1 主路径） ========================

    @Test
    fun `单行INSERT生成全列等值谓词DELETE`() {
        val result = generate("INSERT INTO user (id, name, age) VALUES (1, 'Tom', 20)")
        assertEquals(RollbackSqlGenerator.Rating.PARTIAL, result.rating)
        assertEquals(listOf("DELETE FROM user WHERE id = 1 AND name = 'Tom' AND age = 20;"), result.statements)
        assertEquals("user", result.targetTable)
        assertNotNull("整行谓词应带 COUNT 自查模板", result.countCheckSql)
        assertTrue(result.countCheckSql!!.startsWith("SELECT COUNT(*) FROM user WHERE"))
    }

    @Test
    fun `多行INSERT生成批量DELETE`() {
        val result = generate("INSERT INTO t (a, b) VALUES (1, 'x'), (2, 'y'), (3, NULL)")
        assertEquals(3, result.statements.size)
        assertEquals("DELETE FROM t WHERE a = 1 AND b = 'x';", result.statements[0])
        assertEquals("DELETE FROM t WHERE a = 2 AND b = 'y';", result.statements[1])
        assertEquals("DELETE FROM t WHERE a = 3 AND b IS NULL;", result.statements[2])
    }

    /**
     * SQL Server 方括号引用必须能解析（2026-09-23 真机走查发现的缺陷）。
     *
     * 真机读数（runIde 沙盒 + 真 SQL Server 容器）：预览面板把 `DELETE FROM [user] WHERE id = 1` 执行成功后，
     * 点「更多 → 回滚 SQL」直接弹 `无法解析 DELETE: net.sf.jsqlparser.parser.ParseException:
     * Encountered unexpected token: "[" "[" at line 2, column 6.` —— 根因是两条解析链都调
     * `CCJSqlParserUtil.parseStatements(sql)`（不带 feature），而 `[...]` **正是本插件为 SQL Server 产出的引用形态**
     * （`Dialect.quoteIfNeeded` 走 `[...]`），于是「回滚 SQL」对 SQL Server 产物整体不可用。
     * 修法＝统一走 `SqlAstParser`（只开 `allowSquareBracketQuotation`）。
     * 判别力：把 `SqlAstParser` 的 feature 关掉 → 本用例必红（报文回到 `rollback.unable.parse`）。
     */
    @Test
    fun `方括号引用的SQLServer语句可推导回滚`() {
        // 正向：带方括号的 INSERT 必须能推导出 DELETE（文本可推导的那条路）
        val ins = generate("INSERT INTO [user] (id, username) VALUES (1, 'alice')")
        assertFalse(
            "方括号引用不得落到解析失败：${ins.warnings.map { it.messageKey }}",
            ins.warnings.any { it.messageKey == "rollback.unable.parse" },
        )
        assertEquals(1, ins.statements.size)
        assertTrue("应生成 DELETE 形态回滚：${ins.statements}", ins.statements.single().startsWith("DELETE FROM"))

        // 反向（同一根因）：带方括号的 DELETE 也不得报解析失败（它本就因缺快照而 UNABLE，但理由不能是「解析不了」）
        val del = generate("DELETE FROM [user] WHERE id = 1")
        assertFalse(
            "方括号引用的 DELETE 不得报解析失败：${del.warnings.map { it.messageKey }}",
            del.warnings.any { it.messageKey == "rollback.unable.parse" },
        )
    }

    @Test
    fun `NULL值渲染为IS NULL谓词`() {
        val result = generate("INSERT INTO t (a, b) VALUES (NULL, 'x')")
        assertEquals(listOf("DELETE FROM t WHERE a IS NULL AND b = 'x';"), result.statements)
    }

    @Test
    fun `主键偏好传入时按主键定位评级Complete`() {
        val result = generate("INSERT INTO t (id, name, age) VALUES (1, 'Tom', 20)", pk = listOf("id"))
        assertEquals(RollbackSqlGenerator.Rating.COMPLETE, result.rating)
        assertEquals(listOf("DELETE FROM t WHERE id = 1;"), result.statements)
        assertNull("主键定位无需 COUNT 自查", result.countCheckSql)
    }

    @Test
    fun `主键列不在语句列清单时回落整行谓词`() {
        // 主键声明为 missing_col 但语句没写该列（自增主键形态）→ 整行谓词 Partial
        val result = generate("INSERT INTO t (name) VALUES ('Tom')", pk = listOf("missing_col"))
        assertEquals(RollbackSqlGenerator.Rating.PARTIAL, result.rating)
        assertEquals(listOf("DELETE FROM t WHERE name = 'Tom';"), result.statements)
    }

    @Test
    fun `字符串单引号与反斜杠转义`() {
        val result = generate("INSERT INTO t (v) VALUES ('O''Brien')")
        assertEquals(listOf("DELETE FROM t WHERE v = 'O''Brien';"), result.statements)
    }

    @Test
    fun `注释剥离后仍可解析`() {
        val result = generate("-- 插入用户\nINSERT INTO t (a) VALUES (1) /* block */")
        assertEquals(listOf("DELETE FROM t WHERE a = 1;"), result.statements)
    }

    @Test
    fun `语句尾分号与多行格式容忍`() {
        val sql = """
            INSERT INTO t (a, b)
            VALUES (
                1,
                'x'
            );
        """.trimIndent()
        val result = generate(sql)
        assertEquals(listOf("DELETE FROM t WHERE a = 1 AND b = 'x';"), result.statements)
    }

    @Test
    fun `字符串字面量内分号不切断语句`() {
        val result = generate("INSERT INTO t (v) VALUES ('a;b')")
        assertEquals(listOf("DELETE FROM t WHERE v = 'a;b';"), result.statements)
    }

    @Test
    fun `占位符未回填降级Partial并告警`() {
        val result = generate("INSERT INTO t (a, b) VALUES (?, 'x')")
        assertEquals(RollbackSqlGenerator.Rating.PARTIAL, result.rating)
        assertEquals(listOf("DELETE FROM t WHERE a = ? AND b = 'x';"), result.statements)
        assertTrue(result.warnings.any { it.messageKey == "rollback.warn.placeholder" })
    }

    @Test
    fun `多行INSERT超500条上限截断并降级`() {
        val rows = (1..520).joinToString(", ") { "($it, 'v')" }
        val result = generate("INSERT INTO t (a, b) VALUES $rows")
        assertEquals(RollbackSqlGenerator.MAX_STATEMENTS, result.statements.size)
        assertTrue(result.warnings.any { it.messageKey == "rollback.warn.truncated" })
        assertEquals(RollbackSqlGenerator.Rating.PARTIAL, result.rating)
        // 截断保留首条与末条形态正确
        assertEquals("DELETE FROM t WHERE a = 1 AND b = 'v';", result.statements[0])
    }

    @Test
    fun `无列清单INSERT诚实拒绝`() {
        val result = generate("INSERT INTO t VALUES (1, 'x')")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.statements.isEmpty())
        assertTrue(result.warnings.any { it.messageKey == "rollback.unable.noColumns" })
    }

    @Test
    fun `INSERT_SELECT诚实拒绝`() {
        val result = generate("INSERT INTO t (a) SELECT a FROM src")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.warnings.any { it.messageKey == "rollback.unable.insertSelect" })
    }

    @Test
    fun `upsert形态诚实拒绝`() {
        val result = generate("INSERT INTO t (a) VALUES (1) ON DUPLICATE KEY UPDATE a = 2")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.warnings.any { it.messageKey == "rollback.unable.upsert" })
    }

    // ======================== UPDATE / DELETE（诚实拒绝 + 指引） ========================

    @Test
    fun `UPDATE不可自动回滚但给指引与快照模板`() {
        val result = generate("UPDATE user SET name = 'x', age = 3 WHERE id = 1")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.statements.isEmpty())
        assertEquals("user", result.targetTable)
        assertTrue(result.warnings.any { it.messageKey == "rollback.unable.update" })
        assertTrue(result.warnings.any { it.messageKey == "rollback.guidance.recovery" })
        assertEquals("SELECT * FROM user WHERE id = 1;", result.snapshotSelectSql)
        assertEquals(listOf("name", "age"), result.setColumns)
    }

    @Test
    fun `DELETE不可自动回滚但给快照模板`() {
        val result = generate("DELETE FROM user WHERE created < '2020-01-01'")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertEquals("SELECT * FROM user WHERE created < '2020-01-01';", result.snapshotSelectSql)
        assertEquals(emptyList<String>(), result.setColumns)
    }

    @Test
    fun `无WHERE全表UPDATE给全表快照模板`() {
        val result = generate("UPDATE t SET a = 1")
        assertEquals("SELECT * FROM t;", result.snapshotSelectSql)
        assertNull(result.whereText)
    }

    // ======================== 类型拒绝 / 多语句 ========================

    @Test
    fun `SELECT与DDL不可回滚`() {
        val select = generate("SELECT * FROM t")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, select.rating)
        val ddl = generate("CREATE TABLE t (a INT)")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, ddl.rating)
        assertTrue(ddl.warnings.any { it.messageKey == "rollback.unable.type" })
    }

    @Test
    fun `MERGE不可回滚`() {
        val result = generate("MERGE INTO t USING src ON t.a = src.a WHEN MATCHED THEN UPDATE SET t.b = src.b")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
    }

    @Test
    fun `无法解析的文本诚实拒绝`() {
        val result = generate("这不是SQL")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.warnings.any { it.messageKey == "rollback.unable.parse" })
    }

    @Test
    fun `空输入诚实拒绝`() {
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, generate("").rating)
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, generate("-- 仅注释").rating)
    }

    @Test
    fun `多语句混合任一不可推导整体拒绝`() {
        val result = generate("INSERT INTO t (a) VALUES (1); CREATE TABLE x (b INT)")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.statements.isEmpty())
    }

    @Test
    fun `多语句全部可推导时合并产出`() {
        val result = generate(
            "INSERT INTO t (id, a) VALUES (1, 'x'); INSERT INTO t (id, a) VALUES (2, 'y')",
            pk = listOf("id"),
        )
        assertEquals(RollbackSqlGenerator.Rating.COMPLETE, result.rating)
        assertEquals(2, result.statements.size)
        assertTrue(result.warnings.any { it.messageKey == "rollback.warn.multiStatement" })
    }

    // ======================== P2：TSV 解析 + 快照回填 ========================

    @Test
    fun `TSV解析_网格复制格式`() {
        val parsed = RollbackSqlGenerator.parseSnapshotTsv("id\tname\tage\n1\tTom\t20\n2\tNULL\t\n")
        assertNotNull(parsed)
        val (columns, rows) = parsed!!
        assertEquals(listOf("id", "name", "age"), columns)
        assertEquals(listOf(listOf("1", "Tom", "20"), listOf("2", null, null)), rows)
    }

    @Test
    fun `TSV解析_UI018单列无Tab与逗号数据不扩展为CSV`() {
        assertEquals(
            Pair(listOf("id"), listOf(listOf("71"))),
            RollbackSqlGenerator.parseSnapshotTsv("id\r\n71\r\n"),
        )
        assertEquals(
            Pair(listOf("id", "username"), listOf(listOf("71", "M19,FAKE_USER"))),
            RollbackSqlGenerator.parseSnapshotTsv("id\tusername\n71\tM19,FAKE_USER"),
        )
        assertNull(RollbackSqlGenerator.parseSnapshotTsv("invalid_snapshot"))
    }

    @Test
    fun `TSV解析_空文本与单行返回null`() {
        assertNull(RollbackSqlGenerator.parseSnapshotTsv(""))
        assertNull(RollbackSqlGenerator.parseSnapshotTsv("a\tb"))
        assertNull(RollbackSqlGenerator.parseSnapshotTsv("\n\n"))
    }

    @Test
    fun `DELETE原语句经快照回填生成INSERT`() {
        val result = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "user",
            columns = listOf("id", "name"),
            rows = listOf(listOf("1", "Tom"), listOf("2", "NULL")),
            mode = RollbackSqlGenerator.SnapshotMode.BACKFILL_INSERT,
        )
        assertEquals(listOf("INSERT INTO user (id, name) VALUES (1, 'Tom'), (2, NULL);"), result.statements)
        assertTrue(result.warnings.any { it.messageKey == "rollback.warn.snapshotCompleteness" })
    }

    /**
     * 方言需要包装、而自增列**未知**时必须给出显式告警（2026-09-23 真机走查发现的形态）。
     *
     * 真机读数：DAS 没给出自增列（该沙盒内省起不来）⇒ `wrapIdentity=false` ⇒ 回填 INSERT 无
     * `SET IDENTITY_INSERT` ⇒ 在真 SQL Server 上执行仍报 544，而**弹窗里只有「无法自动回滚」那类文案、
     * 没有任何一条提示这是「没取到自增列」造成的**。本用例钉住：这种组合必须带 `rollback.warn.identityUnknown`，
     * 且**已知**自增列时不得误报（正对照）。
     * 判别力：删掉生成器里的 `identityUnknown` 告警分支 → 本用例必红。
     */
    @Test
    fun `方言需要包装而自增列未知时必须显式告警`() {
        val unknown = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "[user]",
            columns = listOf("id", "username"),
            rows = listOf(listOf("1", "alice")),
            mode = RollbackSqlGenerator.SnapshotMode.BACKFILL_INSERT,
            dialect = cn.song.mybatisplus.visualizer.sql.SqlServerDialect,
            identityColumns = emptyList(),
        )
        assertTrue(
            "方言需要包装但自增列未知时必须告警（否则用户只看到 544、不知道是没内省）：" +
                unknown.warnings.map { it.messageKey },
            unknown.warnings.any { it.messageKey == "rollback.warn.identityUnknown" },
        )
        assertFalse(
            "未知即不包装的契约不变（不得凭空造包装）",
            unknown.statements.single().startsWith("SET IDENTITY_INSERT"),
        )

        // 正对照：已知自增列 → 出包装、且不得再报该告警
        val known = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "[user]",
            columns = listOf("id", "username"),
            rows = listOf(listOf("1", "alice")),
            mode = RollbackSqlGenerator.SnapshotMode.BACKFILL_INSERT,
            dialect = cn.song.mybatisplus.visualizer.sql.SqlServerDialect,
            identityColumns = listOf("id"),
        )
        assertTrue("已知自增列必须成对包装", known.statements.single().startsWith("SET IDENTITY_INSERT"))
        assertFalse(
            "已知自增列时不得误报告警",
            known.warnings.any { it.messageKey == "rollback.warn.identityUnknown" },
        )
    }

    @Test
    fun `快照回填INSERT_单引号转义与NULL`() {
        val result = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "t",
            columns = listOf("v"),
            rows = listOf(listOf("O'Brien")),
            mode = RollbackSqlGenerator.SnapshotMode.BACKFILL_INSERT,
        )
        assertEquals(listOf("INSERT INTO t (v) VALUES ('O''Brien');"), result.statements)
    }

    @Test
    fun `快照回填INSERT_多行合批与上限`() {
        val rows = (1..510).map { listOf(it.toString(), "v") }
        val result = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "t",
            columns = listOf("a", "b"),
            rows = rows,
            mode = RollbackSqlGenerator.SnapshotMode.BACKFILL_INSERT,
        )
        // 500 行合批上限 → 两条 INSERT（500 + 10）
        assertEquals(2, result.statements.size)
        assertTrue(result.statements[0].startsWith("INSERT INTO t (a, b) VALUES (1, 'v'),"))
        assertTrue(result.statements[0].endsWith("(500, 'v');"))
        assertTrue(result.statements[1].startsWith("INSERT INTO t (a, b) VALUES (501, 'v'),"))
        assertTrue(result.warnings.any { it.messageKey == "rollback.warn.snapshotRowLimit" })
    }

    @Test
    fun `UPDATE原语句经快照回填生成反向UPDATE乐观锁谓词`() {
        val result = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "user",
            columns = listOf("id", "age"),
            rows = listOf(listOf("1", "20")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_UPDATE,
            primaryKeyColumns = listOf("id"),
            changedColumns = listOf("age"),
            newValuesByColumn = mapOf("age" to "3"),
        )
        assertEquals(RollbackSqlGenerator.Rating.COMPLETE, result.rating)
        assertEquals(listOf("UPDATE user SET age = 20 WHERE id = 1 AND age = 3;"), result.statements)
    }

    @Test
    fun `UPDATE反向_无主键走整行旧值镜像降级Partial`() {
        val result = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "t",
            columns = listOf("a", "b"),
            rows = listOf(listOf("1", "old")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_UPDATE,
            changedColumns = listOf("b"),
            newValuesByColumn = mapOf("b" to "'new'"),
        )
        assertEquals(RollbackSqlGenerator.Rating.PARTIAL, result.rating)
        assertEquals(listOf("UPDATE t SET b = 'old' WHERE a = 1 AND b = 'old' AND b = 'new';"), result.statements)
    }

    @Test
    fun `UPDATE反向_SET列不在快照中拒绝`() {
        val result = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "t",
            columns = listOf("a"),
            rows = listOf(listOf("1")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_UPDATE,
            changedColumns = listOf("missing"),
            newValuesByColumn = emptyMap(),
        )
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.warnings.any { it.messageKey == "rollback.snapshot.columnMismatch" })
    }

    // ======================== 告警文案渲染（P8/P11 回归） ========================

    /** UI 层同款渲染（`RollbackSqlDialog:303-305` / `SqlPreviewPanel:860-861` 口径）。 */
    private fun render(warning: RollbackSqlGenerator.RollbackWarning): String =
        if (warning.messageArgs.isEmpty()) {
            MpSqlVisualizerBundle.message(warning.messageKey)
        } else {
            MpSqlVisualizerBundle.message(warning.messageKey, *warning.messageArgs.toTypedArray())
        }

    @Test
    fun `告警文案渲染_不留未回填占位符也不显裸键名`() {
        // 只断言 messageKey 会从两类缺陷旁边走过去：①实参给少了（弹窗显示「上限 {1}」，P8）；
        // ②键名在 bundle 里不存在（弹窗显示裸键名，P11）。此处走真实渲染路径核对——
        // 静态核对另见 convention/BundlePlaceholderArityTest（覆盖全部 30 处告警站点）。
        val rowLimit = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "t",
            columns = listOf("a"),
            rows = (1..250).map { listOf(it.toString()) },
            mode = RollbackSqlGenerator.SnapshotMode.BACKFILL_INSERT,
        )
        val rowLimitWarning = rowLimit.warnings.first { it.messageKey == "rollback.warn.snapshotRowLimit" }
        val rowLimitText = render(rowLimitWarning)
        assertTrue("应回填实际行数: $rowLimitText", rowLimitText.contains("250"))
        assertTrue(
            "应回填上限数值: $rowLimitText",
            rowLimitText.contains(RollbackSqlGenerator.SNAPSHOT_ROW_LIMIT.toString()),
        )
        assertFalse("不得残留未回填占位符: $rowLimitText", rowLimitText.contains("{"))

        val mismatch = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "t",
            columns = listOf("a"),
            rows = listOf(listOf("1")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_UPDATE,
            changedColumns = listOf("missing"),
            newValuesByColumn = emptyMap(),
        )
        val mismatchWarning = mismatch.warnings.first { it.messageKey == "rollback.snapshot.columnMismatch" }
        val mismatchText = render(mismatchWarning)
        assertFalse("不得残留未回填占位符（键缺失时会渲染成裸键名）: $mismatchText", mismatchText.contains("{"))
        assertTrue("应回填缺失列名: $mismatchText", mismatchText.contains("missing"))
    }

    @Test
    fun `INSERT原语句经快照回填生成DELETE主键Complete`() {
        val result = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "t",
            columns = listOf("id", "name"),
            rows = listOf(listOf("1", "Tom")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_INSERT,
            primaryKeyColumns = listOf("id"),
        )
        assertEquals(RollbackSqlGenerator.Rating.COMPLETE, result.rating)
        assertEquals(listOf("DELETE FROM t WHERE id = 1;"), result.statements)
        assertNull(result.countCheckSql)
    }

    @Test
    fun `空快照输入拒绝`() {
        val result = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "t",
            columns = listOf("a"),
            rows = emptyList(),
            mode = RollbackSqlGenerator.SnapshotMode.BACKFILL_INSERT,
        )
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.warnings.any { it.messageKey == "rollback.snapshot.emptyInput" })
    }

    @Test
    fun `renderCell数字启发式与NULL`() {
        assertEquals("NULL", RollbackSqlGenerator.renderCell(null))
        assertEquals("NULL", RollbackSqlGenerator.renderCell("null"))
        assertEquals("123", RollbackSqlGenerator.renderCell("123"))
        assertEquals("1.5", RollbackSqlGenerator.renderCell("1.5"))
        assertEquals("'abc'", RollbackSqlGenerator.renderCell("abc"))
        assertFalse(RollbackSqlGenerator.renderCell("12x").startsWith("12"))
    }

    @Test
    fun `日期字面量渲染为带引号日期`() {
        val result = generate("INSERT INTO t (d) VALUES ({d '2020-01-31'})")
        assertEquals(listOf("DELETE FROM t WHERE d = '2020-01-31';"), result.statements)
    }

    // ======================== 弱谓词警示（T-UnboundedWriteGuard / T-UW-03） ========================

    @Test
    fun `恒真WHERE的UPDATE回滚附弱谓词警示`() {
        val result = generate("UPDATE t SET a = 1 WHERE 1 = 1")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(
            "恒真谓词 → rollback.warn.tautology（快照 SELECT 复用原 WHERE 将覆盖全表）",
            result.warnings.any { it.messageKey == "rollback.warn.tautology" },
        )
    }

    @Test
    fun `OR恒真WHERE的DELETE回滚附弱谓词警示`() {
        val result = generate("DELETE FROM t WHERE id = 1 OR id = id")
        assertEquals(RollbackSqlGenerator.Rating.UNABLE, result.rating)
        assertTrue(result.warnings.any { it.messageKey == "rollback.warn.tautology" })
    }

    @Test
    fun `LIKE纯通配WHERE的DELETE回滚附弱谓词警示`() {
        val result = generate("DELETE FROM t WHERE name LIKE '%'")
        assertTrue(result.warnings.any { it.messageKey == "rollback.warn.likeWildcard" })
    }

    @Test
    fun `有界WHERE不附弱谓词警示`() {
        val bounded = generate("UPDATE t SET a = 1 WHERE id = 7")
        assertFalse(bounded.warnings.any { it.messageKey == "rollback.warn.tautology" || it.messageKey == "rollback.warn.likeWildcard" })
        val prefixLike = generate("DELETE FROM t WHERE name LIKE 'abc%'")
        assertFalse(prefixLike.warnings.any { it.messageKey == "rollback.warn.likeWildcard" })
    }

    // ======================== O-52：回滚侧 identity 包装 ========================

    /** 回填 INSERT 的基准产物（无包装形态，改前改后同一读数）。 */
    private fun backfill(
        columns: List<String> = listOf("id", "name"),
        rows: List<List<String?>> = listOf(listOf("1", "Tom")),
        dialect: cn.song.mybatisplus.visualizer.sql.Dialect? = null,
        identityColumns: List<String> = emptyList(),
    ) = RollbackSqlGenerator.generateFromSnapshotRows(
        table = "rt_del",
        columns = columns,
        rows = rows,
        mode = RollbackSqlGenerator.SnapshotMode.BACKFILL_INSERT,
        dialect = dialect,
        identityColumns = identityColumns,
    ).statements

    /**
     * SQL Server + 快照含 identity 列 → 回填 INSERT 成对包装（验收 2 的回滚侧）。
     *
     * 包装里的表名与 INSERT 里的表名同形（`rt_del` 非保留字，两侧都裸写）——回滚链全程按解析出的
     * 文本渲染标识符（不引用），包装沿用同一形态即不会出现「一处加引号一处裸写」。
     */
    @Test
    fun `快照回填_identity列经SQLServer包装`() {
        assertEquals(
            listOf(
                "SET IDENTITY_INSERT rt_del ON;\n" +
                    "INSERT INTO rt_del (id, name) VALUES (1, 'Tom');\n" +
                    "SET IDENTITY_INSERT rt_del OFF;",
            ),
            backfill(
                dialect = cn.song.mybatisplus.visualizer.sql.SqlServerDialect,
                identityColumns = listOf("id"),
            ),
        )
    }

    /** 列名匹配大小写不敏感（与 REVERT_INSERT 主键判定同口径）：TSV 表头形态由驱动决定。 */
    @Test
    fun `快照回填_identity列大小写不敏感匹配`() {
        val statements = backfill(
            dialect = cn.song.mybatisplus.visualizer.sql.SqlServerDialect,
            identityColumns = listOf("ID"),
        )
        assertTrue(statements.single().startsWith("SET IDENTITY_INSERT rt_del ON;"))
    }

    /**
     * 未知语义不包装（O-52 D1=A 的 fail-safe）：方言与 identity 列**双双未知**（生成器入参全默认）→
     * 不包装、不报错，产物与改前逐字节相同。
     *
     * **原名 `快照回填_旧快照无identity字段不包装`，其「旧快照」没有指称物**：`RollbackSnapshotStore`
     * 是 project 级**内存**服务、不持久化（类 KDoc 明写「会话生命周期即生命周期」），故不存在跨会话
     * 反序列化旧格式条目的形态；`SnapshotEntry` 那两个字段的默认值只服务「调用方未传参」这一**可达**
     * 形态（该 data class 的 KDoc 已自述此点）。T-Round10 独立复核㉙ 点名该用例「空转」即此——
     * 断言本身判别力尚可，但用例名与 KDoc 承诺的兼容场景在仓内无法发生，读绿灯会误以为跨会话兼容已被验。
     *
     * **本用例自带正对照（防自身空转）**：同批数据补上 SQL Server 方言与 identity 列即必须包装——
     * 生成器若退化为「永不包装」，下面第二条断言必红，故本用例的「不包装」不是恒真断言。
     */
    @Test
    fun `快照回填_方言与identity双未知时不包装`() {
        assertEquals(
            "入参全默认（方言未知 + identity 未知）→ 不包装，产物与改前逐字节相同",
            listOf("INSERT INTO rt_del (id, name) VALUES (1, 'Tom');"),
            backfill(),
        )
        assertEquals(
            "正对照：同批数据带上 SQL Server 方言与 identity 列必须包装——" +
                "否则上面那条「不包装」断言恒真（空转）",
            listOf(
                "SET IDENTITY_INSERT rt_del ON;\n" +
                    "INSERT INTO rt_del (id, name) VALUES (1, 'Tom');\n" +
                    "SET IDENTITY_INSERT rt_del OFF;",
            ),
            backfill(
                dialect = cn.song.mybatisplus.visualizer.sql.SqlServerDialect,
                identityColumns = listOf("id"),
            ),
        )
    }

    /**
     * 逐字节不变（验收 1/4 的回滚侧）：identity 未知、方言未知、非包装方言三种形态都不得包装。
     * 逐库点名非 SQL Server 方言（不按「renderInsertWrapper 是否为 null」自证）。
     */
    @Test
    fun `快照回填_非包装方言与identity未知时逐字节不变`() {
        val expected = listOf("INSERT INTO rt_del (id, name) VALUES (1, 'Tom');")
        val sqlServer = cn.song.mybatisplus.visualizer.sql.SqlServerDialect
        // ① 方言在但 identity 未知（空清单）
        assertEquals(expected, backfill(dialect = sqlServer, identityColumns = emptyList()))
        // ② identity 在但方言未知（调用方未传 dialect 的条目形态；O-59 T-IIR-01 起两个生产登记点均已传）
        assertEquals(expected, backfill(dialect = null, identityColumns = listOf("id")))
        // ③ identity 声明了但不在本次快照列清单内（该表的自增列不是被回填的列）
        assertEquals(expected, backfill(dialect = sqlServer, identityColumns = listOf("other_id")))
        // ④ 其余方言一律不包装（DM8 于 2026-09-23 真机实证需要包装，已移出本清单 → 见下方 ⑤）
        listOf(
            cn.song.mybatisplus.visualizer.sql.MySqlDialect,
            cn.song.mybatisplus.visualizer.sql.PostgreSQLDialect,
            cn.song.mybatisplus.visualizer.sql.OracleDialect,
            cn.song.mybatisplus.visualizer.sql.KingBaseDialect,
            cn.song.mybatisplus.visualizer.sql.H2Dialect,
            cn.song.mybatisplus.visualizer.sql.SqliteDialect,
            cn.song.mybatisplus.visualizer.sql.MariaDbDialect,
        ).forEach { dialect ->
            assertEquals(
                "方言 ${dialect.name} 不应包装",
                expected,
                backfill(dialect = dialect, identityColumns = listOf("id")),
            )
        }
        // ⑤ DM8 与 SQL Server 同为包装方言（真机实测：不加包装 DM 报「仅当指定列列表，且 SET IDENTITY_INSERT
        // 为ON时，才能对自增列赋值」；加包装后同一语句成功）——回滚链同样必须包装，否则回填 INSERT 在 DM 上必失败
        val dmWrapped = backfill(
            dialect = cn.song.mybatisplus.visualizer.sql.DmDialect,
            identityColumns = listOf("id"),
        )
        assertTrue(
            "DM8 回填含自增列的 INSERT 必须成对包装：$dmWrapped",
            dmWrapped.single().startsWith("SET IDENTITY_INSERT") &&
                dmWrapped.single().endsWith("SET IDENTITY_INSERT rt_del OFF;"),
        )
    }

    /**
     * 合批多条 INSERT **逐条**包装：`SET IDENTITY_INSERT` 是会话级开关且同一时刻每会话只能有一个
     * 表为 ON，只在整段首尾各包一次会让第二条 INSERT 报 544。
     */
    @Test
    fun `快照回填_多批INSERT逐条包装`() {
        val statements = backfill(
            columns = listOf("id", "b"),
            rows = (1..510).map { listOf(it.toString(), "v") },
            dialect = cn.song.mybatisplus.visualizer.sql.SqlServerDialect,
            identityColumns = listOf("id"),
        )
        assertEquals(2, statements.size)
        statements.forEach { stmt ->
            assertTrue("每条 INSERT 都应有前置开关: $stmt", stmt.startsWith("SET IDENTITY_INSERT rt_del ON;\nINSERT INTO rt_del (id, b) VALUES "))
            assertTrue("每条 INSERT 都应有后置开关: $stmt", stmt.endsWith(";\nSET IDENTITY_INSERT rt_del OFF;"))
        }
    }

    /** 只有 BACKFILL_INSERT 生成 INSERT——REVERT_INSERT/REVERT_UPDATE 传 identity 也不得改变产物。 */
    @Test
    fun `快照回填_非INSERT模式不受identity影响`() {
        val sqlServer = cn.song.mybatisplus.visualizer.sql.SqlServerDialect
        val reverted = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "rt_del",
            columns = listOf("id", "name"),
            rows = listOf(listOf("1", "Tom")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_INSERT,
            primaryKeyColumns = listOf("id"),
            dialect = sqlServer,
            identityColumns = listOf("id"),
        )
        assertEquals(listOf("DELETE FROM rt_del WHERE id = 1;"), reverted.statements)
    }

    // ======================== FR-0065：带引号标识符主键匹配 ========================

    /** 主键按列名归一化匹配（去双引号/反引号/方括号、取「表.列」列名部分、大小写不敏感），
     * 但产物保留 SQL 原始标识符形态。 */
    @Test
    fun `带引号标识符主键传裸名按主键定位评级Complete`() {
        val cases = listOf(
            Triple(
                """INSERT INTO "t" ("id","name") VALUES ('1','x')""",
                "id",
                """DELETE FROM "t" WHERE "id" = '1';""",
            ),
            Triple(
                """INSERT INTO "t" ("id","name") VALUES ('1','x')""",
                """"id"""",
                """DELETE FROM "t" WHERE "id" = '1';""",
            ),
            Triple(
                """INSERT INTO "t" ("ID","name") VALUES ('1','x')""",
                "id",
                """DELETE FROM "t" WHERE "ID" = '1';""",
            ),
            Triple(
                """INSERT INTO "t" ("id","name") VALUES ('1','x')""",
                """"t"."id"""",
                """DELETE FROM "t" WHERE "id" = '1';""",
            ),
            Triple(
                "INSERT INTO `t` (`id`, `name`) VALUES ('1','x')",
                "id",
                "DELETE FROM `t` WHERE `id` = '1';",
            ),
            Triple(
                "INSERT INTO [t] ([id], [name]) VALUES ('1','x')",
                "id",
                "DELETE FROM [t] WHERE [id] = '1';",
            ),
            Triple(
                "INSERT INTO t (id, name) VALUES ('1','x')",
                "id",
                "DELETE FROM t WHERE id = '1';",
            ),
        )
        cases.forEach { (sql, pk, expectedDelete) ->
            val result = generate(sql, listOf(pk))
            assertEquals("sql=$sql pk=$pk", RollbackSqlGenerator.Rating.COMPLETE, result.rating)
            assertEquals("sql=$sql pk=$pk", listOf(expectedDelete), result.statements)
            assertNull("主键定位无需 COUNT 自查：sql=$sql pk=$pk", result.countCheckSql)
            assertTrue("不应有告警：sql=$sql pk=$pk warnings=${result.warnings}", result.warnings.isEmpty())
        }
    }

    /** 传入主键但未在列清单中匹配上时，告警要说「未匹配」，不得误报「未提供主键列」。 */
    @Test
    fun `传入主键未匹配上时不误报未提供主键列`() {
        val result = generate("INSERT INTO t (name) VALUES ('Tom')", listOf("missing_col"))
        assertEquals(RollbackSqlGenerator.Rating.PARTIAL, result.rating)
        assertTrue(
            "应给出主键未匹配告警：${result.warnings}",
            result.warnings.any { it.messageKey == "rollback.warn.primaryKeyNotMatched" },
        )
        assertFalse(
            "不得误报未提供主键列：${result.warnings}",
            result.warnings.any { it.messageKey == "rollback.warn.fullRowPredicate" },
        )
    }

    /** 真的没传主键列时仍沿用既有「未提供主键列」告警。 */
    @Test
    fun `未传主键列时沿用fullRowPredicate告警`() {
        val result = generate("INSERT INTO t (name) VALUES ('Tom')")
        assertEquals(RollbackSqlGenerator.Rating.PARTIAL, result.rating)
        assertTrue(result.warnings.any { it.messageKey == "rollback.warn.fullRowPredicate" })
    }

    /** 快照 REVERT_INSERT / REVERT_UPDATE 路径同样归一化带引号主键。 */
    @Test
    fun `快照INSERT反向与UPDATE反向均归一化带引号主键`() {
        val revertInsert = RollbackSqlGenerator.generateFromSnapshotRows(
            table = """"t"""",
            columns = listOf(""""id"""", """"name""""),
            rows = listOf(listOf("1", "x")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_INSERT,
            primaryKeyColumns = listOf("id"),
        )
        assertEquals(RollbackSqlGenerator.Rating.COMPLETE, revertInsert.rating)
        assertEquals(listOf("""DELETE FROM "t" WHERE "id" = 1;"""), revertInsert.statements)

        val revertUpdate = RollbackSqlGenerator.generateFromSnapshotRows(
            table = """"t"""",
            columns = listOf(""""id"""", """"name""""),
            rows = listOf(listOf("1", "x")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_UPDATE,
            primaryKeyColumns = listOf("id"),
            changedColumns = listOf(""""name""""),
            newValuesByColumn = mapOf(""""name"""" to "'y'"),
        )
        assertEquals(RollbackSqlGenerator.Rating.COMPLETE, revertUpdate.rating)
        assertEquals(
            listOf("""UPDATE "t" SET "name" = 'x' WHERE "id" = 1 AND "name" = 'y';"""),
            revertUpdate.statements,
        )

        val revertBacktick = RollbackSqlGenerator.generateFromSnapshotRows(
            table = "`t`",
            columns = listOf("`id`", "`name`"),
            rows = listOf(listOf("1", "x")),
            mode = RollbackSqlGenerator.SnapshotMode.REVERT_UPDATE,
            primaryKeyColumns = listOf("ID"),
            changedColumns = listOf("`name`"),
            newValuesByColumn = mapOf("`name`" to "'y'"),
        )
        assertEquals(RollbackSqlGenerator.Rating.COMPLETE, revertBacktick.rating)
        assertEquals(
            listOf("UPDATE `t` SET `name` = 'x' WHERE `id` = 1 AND `name` = 'y';"),
            revertBacktick.statements,
        )
    }
}
