package cn.song.mybatisplus.visualizer.mcp

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlAttribute
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets
import java.io.File

/**
 * T-McpWalkFindings S1：sqlv_render_sql「文件+行号」定位语义回归。
 *
 * 真机 20261005 实测（demo UserMapper.xml）：line=语句标签行（gutter/编辑器标注的行号）报
 * SOURCE_NOT_FOUND、line=语句体首行才命中——旧实现取 `getLineStartOffset(line-1)` 行首偏移，
 * 标签行行首是**缩进空白 leaf**（XML PSI 里挂父级 content），findElementAt 沿 parentOf 爬到的
 * 是 mapper 根而非语句 tag。修法=定位锚取**行内首个非空白字符** + 纯空白行顺延（最多 2 行），
 * 全落空退回行首旧行为（少新增失败模式）。
 *
 * fixture 写磁盘 basePath 再刷新 VFS（`addFileToProject` 落 VFS 虚根 `/src/`，不在 basePath
 * 磁盘目录下，[McpFilePathResolver] 按 basePath 拼路径找不到——探针实测 20261005）。
 */
class McpSourceLocatorRenderAtLineTest : BasePlatformTestCase() {

    /** 行号语义同构 demo UserMapper.xml（缩进标签行 + 语句体独立行）。 */
    private val mapper = """<mapper namespace="cn.song.mybatisplusdemo.mapper.UserMapper">
    <select id="selectUserListByXml" resultType="map">
        select id, username, age from user
        <where>
            <if test="status != null">
                and status = #{status}
            </if>
        </where>
        order by id desc
    </select>
</mapper>
"""

    override fun setUp() {
        super.setUp()
        // iBatis 定位链共用 JVM 级静态测试缝：同分片前序用例若无复位会漏到这里，
        // 令 iBatis 调用行拿到空锚（SOURCE_NOT_FOUND）。本类自清，保证顺序无关。
        cn.song.mybatisplus.visualizer.ui.nav.IbatisXmlStatementTargets.lookupOverrideForTest = null
        cn.song.mybatisplus.visualizer.ui.gutter.IbatisJavaCallSites.lookupOverrideForTest = null
        cn.song.mybatisplus.visualizer.log.MapperXmlLocator.lookupOverrideForTest = null
        cn.song.mybatisplus.visualizer.ui.gutter.MapperXmlToJavaLineMarkerProvider.isDumbProvider = { false }
        writeMapper("mapper/UserMapper.xml", mapper)
    }

    private fun writeMapper(relPath: String, content: String) {
        val file = File(project.basePath, relPath)
        file.parentFile.mkdirs()
        file.writeText(content)
        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)
    }

    private fun renderAtLine(line: Int?): McpSourceLocator.Outcome =
        McpSourceLocator.renderAtLine(project, "mapper/UserMapper.xml", line)

    fun test标签行命中_修复主场景() {
        val outcome = renderAtLine(2)
        assertNull("标签行（gutter 行号）应命中: ${outcome.error}", outcome.error)
        assertEquals("mapper XML (selectUserListByXml)", outcome.sourceType)
        assertTrue("渲染产物应含语句 SQL: ${outcome.sql}", outcome.sql.orEmpty().contains("from user"))
    }

    fun test语句体首行命中_旧行为回归() {
        val outcome = renderAtLine(3)
        assertNull("语句体行应命中: ${outcome.error}", outcome.error)
        assertEquals("mapper XML (selectUserListByXml)", outcome.sourceType)
    }

    fun test语句内部行命中() {
        val outcome = renderAtLine(6)
        assertNull("if 内容行应命中: ${outcome.error}", outcome.error)
        assertEquals("mapper XML (selectUserListByXml)", outcome.sourceType)
    }

    fun test纯空白行顺延下一行命中() {
        writeMapper(
            "mapper/WithBlankLine.xml",
            """<mapper namespace="n2">
    <select id="afterBlank" resultType="map">

        select 1 from t_blank
    </select>
</mapper>
""",
        )
        val outcome = McpSourceLocator.renderAtLine(project, "mapper/WithBlankLine.xml", 3)
        assertNull("空白行应顺延到语句体行命中: ${outcome.error}", outcome.error)
        assertEquals("mapper XML (afterBlank)", outcome.sourceType)
    }

    fun test落空行报错文案带操作提示() {
        val outcome = renderAtLine(11)
        val error = outcome.error.orEmpty()
        assertTrue("落空应为 SOURCE_NOT_FOUND: $error", error.startsWith("[SOURCE_NOT_FOUND]"))
        assertTrue(
            "文案应带操作提示: $error",
            error.contains("Pass the line of a statement tag or any line inside it"),
        )
    }

    fun test行号超界_既有行为回归() {
        val outcome = renderAtLine(99)
        val error = outcome.error.orEmpty()
        assertTrue("超界应报 beyond the end: $error", error.contains("beyond the end"))
    }

    // ------------------------------------------------------------------
    // T-IbatisCallPreview：iBatis 两条定位面（sqlMap 语句 / DAO 调用行）
    // ------------------------------------------------------------------

    private val sqlMap = """
        <sqlMap namespace="User">
            <select id="selectById">SELECT ID FROM T_USER WHERE ID = #id#</select>
        </sqlMap>
    """.trimIndent()

    private val ibatisDao = """
        package cn.demo;
        public class UserDaoImpl {
            private Object client;
            public Object selectById(int id) {
                return client.queryForObject("User.selectById", id);
            }
        }
    """.trimIndent()

    private fun render(relPath: String, line: Int?): McpSourceLocator.Outcome {
        // master 增量（20261206）：索引就绪点必须落在**所有夹具文件全部落盘之后**。iBatis Java 用例里
        // `writeMapper` 把 .java 写磁盘 + refresh VFS 会触发新一轮异步索引，2 核 CI 上慢到 render 时
        // 项目仍在 dumb。k2j 的锚点测试缝已令本测试对 dumb/索引时序免疫（见 addSqlMap 注），但
        // MapperXmlLocator 走真实 FileTypeIndex 的路径不受该缝覆盖——就绪时为空操作，补一次无害。
        com.intellij.testFramework.IndexingTestUtil.waitUntilIndexesAreReady(project)
        return McpSourceLocator.renderAtLine(project, relPath, line)
    }

    /**
     * sqlMap 用 `addFileToProject` 进项目索引（namespace → 文件解析走 `FileTypeIndex`）；
     * 磁盘 `writeMapper` 造的文件不保证进 **FileTypeIndex**（既有 mapper 用例只走「路径 → PSI」，
     * 不查索引，所以没暴露）。Java DAO 仍写磁盘（`McpFilePathResolver` 按 basePath 解析绝对路径）。
     */
    private fun addSqlMap(): com.intellij.psi.PsiFile {
        val psi = myFixture.addFileToProject("sqlmap/User.xml", sqlMap)
        // 本测试测的是 MCP 行号语义 + iBatis 调用行识别，不是 FileBasedIndex 的异步可见性
        // （后者有 SqlMapNamespaceIndexTest 专测）。长分片 CI 里写文件触发的 dumb 会让索引查询抛
        // IndexNotReady→空锚 SOURCE_NOT_FOUND，属环境时序依赖。用该链自带的测试缝直接从刚建的
        // PSI 提供锚点，令本测试对 dumb/索引时序免疫；tearDown 复位，不污染同 JVM 后续用例。
        IbatisXmlStatementTargets.lookupOverrideForTest = IbatisXmlStatementTargets.TestLookup { _, statementId, _ ->
            // 调用点传的是 `namespace.id`（如 User.selectById），XML 里的 id 属性是裸 id
            val bareId = statementId.substringAfterLast('.')
            val attr = PsiTreeUtil.findChildrenOfType(psi, XmlAttribute::class.java)
                .firstOrNull { it.name == "id" && it.value == bareId }
            if (attr?.valueElement != null) {
                IbatisXmlStatementTargets.Found(listOf(attr.valueElement!!))
            } else {
                IbatisXmlStatementTargets.Absent.ABSENT
            }
        }
        return psi
    }

    override fun tearDown() {
        try {
            IbatisXmlStatementTargets.lookupOverrideForTest = null
        } finally {
            super.tearDown()
        }
    }

    fun testiBatis_sqlMap语句行走iBatis渲染() {
        // 本用例只走「路径 → PSI → 标签直渲」，不查 FileTypeIndex，写磁盘即可
        writeMapper("sqlmap/User.xml", sqlMap)
        val outcome = render("sqlmap/User.xml", 2)
        assertNull("iBatis sqlMap 语句行应命中: ${outcome.error}", outcome.error)
        assertTrue(
            "sourceType 应以 iBatis sqlMap 起头: ${outcome.sourceType}",
            outcome.sourceType.orEmpty().startsWith("iBatis sqlMap"),
        )
        assertTrue("应渲染出 iBatis SQL: ${outcome.sql}", outcome.sql.orEmpty().contains("FROM T_USER"))
        assertTrue("参数名应来自 #id#: ${outcome.paramTable}", outcome.paramTable.orEmpty().contains("id"))
    }

    fun testiBatis_Java调用行与方法定义行() {
        addSqlMap()
        writeMapper("cn/demo/UserDaoImpl.java", ibatisDao)

        // 调用行（`return client.queryForObject("User.selectById", id);`）
        val callOutcome = render("cn/demo/UserDaoImpl.java", 5)
        assertNull("iBatis 调用行应命中: ${callOutcome.error}", callOutcome.error)
        assertEquals("iBatis (User.selectById)", callOutcome.sourceType)
        assertTrue("应渲染出 iBatis SQL: ${callOutcome.sql}", callOutcome.sql.orEmpty().contains("FROM T_USER"))

        // 方法定义行（方法体内恰一条 iBatis 调用 → 方法级回落）
        val methodOutcome = render("cn/demo/UserDaoImpl.java", 4)
        assertNull("iBatis 方法定义行应命中: ${methodOutcome.error}", methodOutcome.error)
        assertEquals("iBatis (User.selectById)", methodOutcome.sourceType)
    }
}
