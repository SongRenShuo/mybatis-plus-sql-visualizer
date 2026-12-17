package cn.song.mybatisplus.visualizer.psi.jpa

import cn.song.mybatisplus.visualizer.model.ColumnInfo
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.psi.ColumnNameCalibrator
import cn.song.mybatisplus.visualizer.util.NamingStrategy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 嵌入列命名档「数据源反证」验收（T-NamingDatasourceFallback / UI-1203-05）。
 *
 * **为什么是纯 JVM 而不是 Heavy**：反证的全部判定输入是「表名 + 嵌入路径候选 + 库列集」，库列集经
 * [ColumnNameCalibrator.columnSourceForTest] 注入（该缝本就是 `ColumnNameCalibrator` 的既有测试缝，
 * 生产恒为 null 走数据源缓存链）。PSI 只出现在「展平取路径」那一步，而「命名档 → 列名」的映射
 * 已由平台用例 `JpaEmbeddedColumnNamingTest` 钉死（COMPONENT_PATH 档断言 `qty_base_qty`）；本类钉的是
 * 「档位怎么定、定不出来时怎么办、显式设置能否被越过」，与 PSI 无关，故纯 JVM 跑（秒级、可反复反向验证）。
 *
 * 四格验收（计划 §三）：
 *  1. 库只有 `MOVE_TOOL_BOX_NO` → 判 COMPONENT_PATH、列名 `move_tool_box_no`、来源 `datasource-evidence`；
 *  2. 库中 `box_no` 与 `move_tool_box_no` 都在 → 保持 NONE + 歧义提示（**不猜**）；
 *  3. 无绑定数据源 → 保持 NONE（零回归）；
 *  4. 用户显式设置 NONE、但库只有前缀列 → **仍 NONE**（显式优先）+ 「与库列不符」提示。
 *
 * 另钉：比较忽略大小写（SQL Server / Oracle 大写列名常态）、判定按「表 + 命名档」缓存（预览热路径
 * 不重复查表）、负缓存过期后可恢复（不被永久钉死）、缓存命中路径的候选重建口径（[candidatesOf]）。
 */
class EmbeddedNamingDatasourceFallbackTest {

    private companion object {
        /** 复刻用户报障形态：`@Embedded moveTool` + 内层 `boxNo`。 */
        const val TABLE = "WMS_INVENTORY"
        const val PATH = "moveToolBoxNo"
        const val NONE_NAME = "box_no"
        const val PATH_NAME = "move_tool_box_no"
    }

    /** 取数缝被调用次数（缓存断言用）。 */
    private var lookups = 0

    private val candidates = listOf(EmbeddedNamingDatasourceFallback.PathCandidates(PATH, NONE_NAME, PATH_NAME))

    /** 探测不中档（AUTO + 工程内无命名配置）：反证的正常入口。 */
    private val probeMiss =
        EmbeddedColumnNamingResolver.NamingResolution(EmbeddedColumnNaming.NONE, "probe-miss")

    /** 用户显式设置无前缀。 */
    private val explicitNone = EmbeddedColumnNamingResolver.NamingResolution(
        EmbeddedColumnNaming.NONE,
        EmbeddedColumnNamingResolver.SOURCE_EXPLICIT,
    )

    @Before
    fun setUp() {
        lookups = 0
        ColumnNameCalibrator.columnSourceForTest = null
        // 预热投递替身：反证取数未命中会走 ColumnNameCalibrator 的预热通路，纯单测不许真起后台线程
        ColumnNameCalibrator.prefetchSinkForTest = { _, _ -> }
        ColumnNameCalibrator.resetPrefetchStateForTest()
        EmbeddedNamingDatasourceFallback.resetCacheForTest()
    }

    @After
    fun tearDown() {
        // 静态缝必须还原：同 JVM 内其他测试类会走 JpaEntityResolver → ColumnNameCalibrator
        ColumnNameCalibrator.columnSourceForTest = null
        ColumnNameCalibrator.prefetchSinkForTest = null
        ColumnNameCalibrator.resetPrefetchStateForTest()
        EmbeddedNamingDatasourceFallback.resetCacheForTest()
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 数据源给这张表的真实列（大小写按真库原样给，反证内部忽略大小写）。 */
    private fun datasourceHas(vararg columns: String) {
        val real = columns.toSet()
        ColumnNameCalibrator.columnSourceForTest = { _, _ ->
            lookups++
            real
        }
    }

    /** 无绑定数据源 / 数据源未连接 / 表不在库中：一律 null。 */
    private fun datasourceAbsent() {
        ColumnNameCalibrator.columnSourceForTest = { _, _ ->
            lookups++
            null
        }
    }

    private fun resolve(base: EmbeddedColumnNamingResolver.NamingResolution) =
        EmbeddedColumnNamingResolver.applyDatasourceEvidence(
            project = null,
            base = base,
            tableName = TABLE,
            candidates = candidates,
        )

    /** 命名档渲染出的列名（与 [JpaMetadataReader] 的 COMPONENT_PATH 口径同一函数）。 */
    private fun renderedPathColumn(): String = NamingStrategy.hibernateSnakeCase(PATH)

    // ------------------------------------------------------------------
    // 第 1 格：库只有前缀列 → 判组件路径
    // ------------------------------------------------------------------

    @Test
    fun `第1格 库只有前缀列时判组件路径并标 datasource-evidence`() {
        datasourceHas("MOVE_TOOL_BOX_NO")

        val resolution = resolve(probeMiss)

        assertEquals("判组件路径", EmbeddedColumnNaming.COMPONENT_PATH, resolution.naming)
        assertEquals("来源标签", "datasource-evidence", resolution.source)
        assertTrue("拿到列集参与判定", resolution.evidenceAvailable)
        assertEquals("改判给一条带来源标签的面板提示", 1, resolution.warnings.size)
        assertTrue(
            "面板提示必须点名来源 datasource-evidence：${resolution.warnings.single()}",
            resolution.warnings.single().contains(EmbeddedNamingDatasourceFallback.SOURCE),
        )
        assertEquals("渲染列名按既有小写口径", "move_tool_box_no", renderedPathColumn())
        assertTrue(
            "渲染出的列名必须在库里存在（忽略大小写）",
            setOf("MOVE_TOOL_BOX_NO").any { it.equals(renderedPathColumn(), ignoreCase = true) },
        )
    }

    // ------------------------------------------------------------------
    // 第 2 格：两候选列都在库中 → 不猜
    // ------------------------------------------------------------------

    @Test
    fun `第2格 两候选列都在库中时保持无前缀并给歧义提示`() {
        datasourceHas("box_no", "MOVE_TOOL_BOX_NO")

        val resolution = resolve(probeMiss)

        assertEquals("不猜：保持无前缀", EmbeddedColumnNaming.NONE, resolution.naming)
        assertEquals("来源仍是探测不中（未改判）", "probe-miss", resolution.source)
        assertFalse("不是反证改判", resolution.source == EmbeddedNamingDatasourceFallback.SOURCE)
        assertEquals("恰好一条歧义提示", 1, resolution.warnings.size)
        val warning = resolution.warnings.single()
        assertTrue("提示语点名歧义成因：$warning", warning.contains("两候选列都在库中"))
        assertTrue("提示语给出表名：$warning", warning.contains(TABLE))
        assertTrue("提示语给出两个候选列：$warning", warning.contains(NONE_NAME) && warning.contains(PATH_NAME))
    }

    // ------------------------------------------------------------------
    // 第 3 格：无绑定数据源 → 保持 NONE（零回归）
    // ------------------------------------------------------------------

    @Test
    fun `第3格 无绑定数据源时保持无前缀且无提示`() {
        datasourceAbsent()

        val resolution = resolve(probeMiss)

        assertEquals("零回归：保持无前缀", EmbeddedColumnNaming.NONE, resolution.naming)
        assertEquals("来源不变", "probe-miss", resolution.source)
        assertFalse("没拿到列集", resolution.evidenceAvailable)
        assertTrue("无数据源不该有提示（否则每个工程都刷一条）", resolution.warnings.isEmpty())
    }

    @Test
    fun `第3格 表名未知时同样保持无前缀`() {
        datasourceHas("MOVE_TOOL_BOX_NO")

        val resolution = EmbeddedColumnNamingResolver.applyDatasourceEvidence(
            project = null,
            base = probeMiss,
            tableName = "",
            candidates = candidates,
        )

        assertEquals(EmbeddedColumnNaming.NONE, resolution.naming)
        assertEquals("probe-miss", resolution.source)
        assertFalse(resolution.evidenceAvailable)
    }

    // ------------------------------------------------------------------
    // 第 4 格：显式设置优先于反证
    // ------------------------------------------------------------------

    @Test
    fun `第4格 显式设置无前缀时反证不得改判只给不符提示`() {
        datasourceHas("MOVE_TOOL_BOX_NO")

        val resolution = resolve(explicitNone)

        assertEquals("显式优先：仍按无前缀", EmbeddedColumnNaming.NONE, resolution.naming)
        assertEquals("来源仍是显式设置", EmbeddedColumnNamingResolver.SOURCE_EXPLICIT, resolution.source)
        assertEquals("恰好一条不符提示", 1, resolution.warnings.size)
        val warning = resolution.warnings.single()
        assertTrue("提示语点明与库列不符：$warning", warning.contains("与库列不符"))
        assertTrue("提示语给出库中真实列：$warning", warning.contains(PATH_NAME))
    }

    @Test
    fun `第4格 显式设置无前缀而库列与之一致时不给提示`() {
        datasourceHas("box_no")

        val resolution = resolve(explicitNone)

        assertEquals(EmbeddedColumnNaming.NONE, resolution.naming)
        assertTrue("库里有 box_no，显式设置与库一致，无需提示", resolution.warnings.isEmpty())
    }

    // ------------------------------------------------------------------
    // 判定细则：大小写 / 无证据 / 证据矛盾 / 非 NONE 档不反证
    // ------------------------------------------------------------------

    @Test
    fun `比较忽略大小写且无证据时保持无前缀`() {
        datasourceHas("Move_Tool_Box_No")
        assertEquals(
            "小写库列名同样命中前缀形态（SQL Server/Oracle 大写、PG 小写都覆盖）",
            EmbeddedColumnNaming.COMPONENT_PATH,
            resolve(probeMiss).naming,
        )

        EmbeddedNamingDatasourceFallback.resetCacheForTest()
        datasourceHas("unrelated_col")
        val none = resolve(probeMiss)
        assertEquals("两候选都不在库中 → 无证据，保持无前缀", EmbeddedColumnNaming.NONE, none.naming)
        assertTrue("无证据不是歧义，不该刷提示", none.warnings.isEmpty())
    }

    @Test
    fun `证据自相矛盾时不猜`() {
        // 第一条路径只有前缀形态（move_tool_box_no），第二条只有无前缀形态（base_qty）→ 证据矛盾
        datasourceHas("MOVE_TOOL_BOX_NO", "base_qty")
        val mixed = listOf(
            EmbeddedNamingDatasourceFallback.PathCandidates(PATH, NONE_NAME, PATH_NAME),
            EmbeddedNamingDatasourceFallback.PathCandidates("qtyBaseQty", "base_qty", "qty_base_qty"),
        )

        val resolution = EmbeddedColumnNamingResolver.applyDatasourceEvidence(null, probeMiss, TABLE, mixed)

        assertEquals("一条路径指前缀、一条指无前缀 → 不猜", EmbeddedColumnNaming.NONE, resolution.naming)
        assertEquals(1, resolution.warnings.size)
        assertTrue(
            "提示语点明证据矛盾：${resolution.warnings.single()}",
            resolution.warnings.single().contains("证据互相矛盾"),
        )
    }

    @Test
    fun `探测已命中组件路径时不再反证`() {
        datasourceHas("box_no")
        val probeHit = EmbeddedColumnNamingResolver.NamingResolution(EmbeddedColumnNaming.COMPONENT_PATH, "probe-hit")

        val resolution = resolve(probeHit)

        assertEquals(EmbeddedColumnNaming.COMPONENT_PATH, resolution.naming)
        assertEquals("probe-hit", resolution.source)
        assertEquals("探测已定档，不该触发取数", 0, lookups)
    }

    // ------------------------------------------------------------------
    // 缓存：表 + 命名档（预览热路径不得每次查库）
    // ------------------------------------------------------------------

    @Test
    fun `改判结果按表缓存_第二次调用不再取数`() {
        datasourceHas("MOVE_TOOL_BOX_NO")

        assertEquals(EmbeddedColumnNaming.COMPONENT_PATH, resolve(probeMiss).naming)
        val firstLookups = lookups
        repeat(5) { assertEquals(EmbeddedColumnNaming.COMPONENT_PATH, resolve(probeMiss).naming) }

        assertEquals("判定缓存命中，热路径零取数", firstLookups, lookups)
        assertTrue("第一次确实查了表", firstLookups >= 1)
    }

    @Test
    fun `未改判不写判定缓存_但列集缓存让重复调用零取数`() {
        datasourceHas("box_no", "MOVE_TOOL_BOX_NO")

        repeat(3) { resolve(probeMiss) }

        assertEquals("歧义不缓存判定，但列集缓存命中，仍只取数一次", 1, lookups)
        assertEquals("列集缓存 1 条、判定缓存 0 条（未定判）", 1 to 0, EmbeddedNamingDatasourceFallback.cacheSizesForTest())
    }

    @Test
    fun `负缓存过期后能恢复_不被永久钉死`() {
        datasourceAbsent()
        assertEquals(EmbeddedColumnNaming.NONE, resolve(probeMiss).naming)

        // 模拟负缓存过期（真实过期窗口见 MISS_TTL_MS：数据源晚连接后靠它恢复）
        EmbeddedNamingDatasourceFallback.resetCacheForTest()
        datasourceHas("MOVE_TOOL_BOX_NO")

        assertEquals(
            "数据源晚连接后必须能改判（负缓存不得永久钉死）",
            EmbeddedColumnNaming.COMPONENT_PATH,
            resolve(probeMiss).naming,
        )
    }

    // ------------------------------------------------------------------
    // 缓存命中路径的候选重建（JpaEntityResolver 用）
    // ------------------------------------------------------------------

    @Test
    fun `candidatesOf 只收命名档相关的嵌入列`() {
        val table = TableInfo(
            entityClassName = "WmsInventoryEntity",
            tableName = TABLE,
            columns = listOf(
                // 命名档相关：嵌入列 + 有路径 + 列名正是 NONE 口径兜底形态
                ColumnInfo(
                    fieldName = "boxNo", columnName = "box_no", embedded = true,
                    embeddedParent = "moveTool", embeddedPath = PATH,
                ),
                // 内层 @Column(name) 显式名：不经过命名策略，不参与反证
                ColumnInfo(
                    fieldName = "qtyNo", columnName = "explicit_qty", embedded = true,
                    embeddedParent = "moveTool", embeddedPath = "moveToolQtyNo",
                ),
                // 非嵌入列
                ColumnInfo(fieldName = "id", columnName = "id"),
                // 单段路径（两候选同形）：无区分度
                ColumnInfo(
                    fieldName = "remark", columnName = "remark", embedded = true,
                    embeddedParent = "flat", embeddedPath = "remark",
                ),
            ),
        )

        val candidates = EmbeddedNamingDatasourceFallback.candidatesOf(table)

        assertEquals("只留命名档相关的那一列", 1, candidates.size)
        val only = candidates.single()
        assertEquals(PATH, only.path)
        assertEquals(NONE_NAME, only.noneName)
        assertEquals(PATH_NAME, only.pathName)
    }

    @Test
    fun `source 标签取值固定为 datasource-evidence`() {
        // 标签是面板提示 / [T-EmbeddedIdentify] 日志的对外契约，改名即破坏用户核对口径
        assertEquals("datasource-evidence", EmbeddedNamingDatasourceFallback.SOURCE)
    }
}
