package cn.song.mybatisplus.visualizer.ui

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull

/**
 * LESSONS L67 的**行为**执行者：缓存命中必须有**内容判据**，禁「TTL 内一律命中」。
 *
 * 规则原文：命中条件一旦写成 `TTL 内直接命中 || 内容未变`，实际语义就是「TTL 内无视内容」，它同时吃掉
 * ①改了不生效、②同键不同内容串味。要吸收 PSI 重建造成的伪失效，正确做法是换**内容型指纹**，其标准是：
 * **PSI 重建后不变（不误 miss）、真改了必变（不误 hit）**。
 *
 * ## 本类钉什么（成对判据）
 *
 * 被测件＝[XmlSqlCompletionContextResolver] 的实体缓存（真机 `EntityResolver.resolve` 单次 9 秒，
 * 缓存键 `类名 + 内容指纹`），观测点＝它自带的测试缝 `entityResolveRuns`（真正执行 resolve 的次数）：
 *
 * | 场景 | 期望 | 哪一版实现会红 |
 * |---|---|---|
 * | 同内容连续两次 | 只解析 1 次 | 无缓存 |
 * | **改 `@TableName` 值** | 必须解析第 2 次且表名变新 | 「TTL 内一律命中」（历史 §三十二 形态） |
 * | **改与实体正文无关的文件注释** | 仍只解析 1 次 | 按 `modificationStamp` / PSI 版本判据（会误 miss） |
 *
 * 第 2、3 条是本条规则的判别力所在：既有 `XmlSqlCompletionContextResolverTest.testEntityResolveCached`
 * 只钉了「同内容两次只解析一次」——**那条在「无视内容一律命中」的实现下同样绿**（规则原文点名的假绿）。
 *
 * ## 不覆盖面
 *
 * - 不覆盖 5 分钟 TTL 的真实过期时序（本类不等待墙钟；TTL 形态的红由第 2 条覆盖：TTL 内改内容必红）；
 * - 不覆盖 `EntityResolver.resolve` 自身对同一 `PsiClass` 实例的内部缓存；
 * - 不覆盖候选（联表）段的缓存，只看主实体（`includeCandidates = false`）。
 */
class L67EntityCacheContentSignatureTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        XmlSqlCompletionContextResolver.clearCandidatesCacheForTest()
        XmlSqlCompletionContextResolver.resetEntityCacheForTest()
    }

    /**
     * 文件尾的场景标记注释：**在全部声明之外**。
     *
     * 不能放在实体类前面——Java PSI 会把声明前的注释收进该声明的 `text`，那样「改注释」就真的改了
     * 实体正文指纹，本用例会变成假红（实测 textHash 由 793987285 变 -651401278）。
     */
    private val scenarioMarker = "// 场景 A：dev 工程"

    private fun entityFileText(tableName: String, marker: String = scenarioMarker): String = """
        package com.example;

        @com.baomidou.mybatisplus.annotation.TableName("$tableName")
        public class DeviceInfoEntity {
            private Long id;
            private String name;
        }

        public interface UserMapper {
            DeviceInfoEntity selectOne(DeviceInfoEntity entity);
        }

        $marker
    """.trimIndent()

    private val xml = """
        <mapper namespace="com.example.UserMapper">
          <select id="selectOne" resultType="map">select * from device_info</select>
        </mapper>
    """.trimIndent()

    private fun addEntityFile(tableName: String): PsiFile = myFixture.addFileToProject(
        "com/example/UserMapper.java",
        entityFileText(tableName),
    )

    /** 走 Document 路径改写（VfsUtil.saveText 直写 VFS 时 PSI 与 modificationStamp 不刷新，见 L97）。 */
    private fun rewrite(file: PsiFile, newText: String) {
        val doc = PsiDocumentManager.getInstance(project).getDocument(file)
        assertNotNull("前置：测试文件应可取到 Document", doc)
        WriteCommandAction.runWriteCommandAction(project) { doc!!.setText(newText) }
        PsiDocumentManager.getInstance(project).commitDocument(doc!!)
    }

    private fun resolveMain(): SourceSqlContext {
        myFixture.configureByText("UserMapper.xml", xml)
        val statementTag = PsiTreeUtil.findChildrenOfType(myFixture.file, XmlTag::class.java)
            .first { it.getAttributeValue("id") == "selectOne" }
        return XmlSqlCompletionContextResolver.resolveXml(project, statementTag, includeCandidates = false)
    }

    // ------------------------------------------------------------------
    // 对照：同内容两次只解析一次（老形态同样绿，故不构成判据）
    // ------------------------------------------------------------------

    fun testSameContentTwiceResolvesOnce() {
        addEntityFile("t_device_info")
        assertEquals("t_device_info", resolveMain().main?.tableName)
        assertEquals("t_device_info", resolveMain().main?.tableName)
        assertEquals(
            "同一内容连续两次应命中缓存（对照项：它证明不了内容判据，规则原文点名的假绿）",
            1,
            XmlSqlCompletionContextResolver.entityResolveRuns,
        )
    }

    // ------------------------------------------------------------------
    // 判据一：真改了必须变（TTL 优先形态在这里红）
    // ------------------------------------------------------------------

    /**
     * 改 `@TableName` 的值 ⇒ 必须重算，且拿到**新表名**。
     *
     * 历史形态（§三十二「TTL 内一律命中」）下这里会拿到旧表名 ⇒ CI `test(4)` 三连红的同族形态：
     * 同一个 `qualifiedName` 在不同场景下 `@TableName` 不同，第二个场景吃到第一个的结果。
     */
    fun testChangedAnnotationValueMustReResolveAndReturnNewTable() {
        val file = addEntityFile("t_device_info")
        assertEquals("t_device_info", resolveMain().main?.tableName)
        assertEquals(1, XmlSqlCompletionContextResolver.entityResolveRuns)

        rewrite(file, entityFileText("t_device"))
        val after = resolveMain()

        assertEquals(
            "改了 @TableName 必须重算（「TTL 内一律命中」会让这里停在 1 次）",
            2,
            XmlSqlCompletionContextResolver.entityResolveRuns,
        )
        assertEquals("必须拿到新表名，不得给旧值续命", "t_device", after.main?.tableName)
    }

    // ------------------------------------------------------------------
    // 判据二：内容没变必须命中（stamp/PSI 版本形态在这里红）
    // ------------------------------------------------------------------

    /**
     * 改文件头注释（实体类正文一字未动）⇒ 仍是同一次解析。
     *
     * 这是「PSI 重建后不变即不误 miss」的等价形态：按 `modificationStamp` / `PsiModificationTracker`
     * 判据的实现会把这种「文件被写过、内容无关」当成失效，于是每次打开都重扫（真机 `resolve=9314ms` 三连）。
     */
    fun testUnrelatedFileEditKeepsCacheHit() {
        val file = addEntityFile("t_device_info")
        assertEquals("t_device_info", resolveMain().main?.tableName)
        assertEquals(1, XmlSqlCompletionContextResolver.entityResolveRuns)
        val hashBefore = classTextHash()

        rewrite(file, entityFileText("t_device_info", marker = "// 场景 B：同一实体，另一个工程视角"))
        val hashAfter = classTextHash()
        val after = resolveMain()

        assertEquals(
            "实体正文没变 ⇒ 必须命中（按 stamp/PSI 版本判据会误 miss 成 2 次）；" +
                "实测 textHash before=$hashBefore after=$hashAfter runs=${XmlSqlCompletionContextResolver.entityResolveRuns}",
            1,
            XmlSqlCompletionContextResolver.entityResolveRuns,
        )
        assertEquals("t_device_info", after.main?.tableName)
    }

    /** 诊断用：当前实体类的正文指纹（与生产缓存判据同源，用来把「内容没变」这件事显式化）。 */
    private fun classTextHash(): Int {
        val clazz = com.intellij.psi.JavaPsiFacade.getInstance(project).findClass(
            "com.example.DeviceInfoEntity",
            com.intellij.psi.search.GlobalSearchScope.projectScope(project),
        )
        return clazz?.text?.hashCode() ?: 0
    }

    // ------------------------------------------------------------------
    // 判据三：同键不同内容不得串味（两次切换都各算各的）
    // ------------------------------------------------------------------

    /** 同一 `qualifiedName` 连续切换两种注解值 ⇒ 每次都拿到当次内容（不得停在首次结果）。 */
    fun testSameQualifiedNameWithDifferentContentDoesNotBleed() {
        val file = addEntityFile("t_first")
        assertEquals("t_first", resolveMain().main?.tableName)

        rewrite(file, entityFileText("t_second"))
        assertEquals("第二场景必须拿到自己的表名", "t_second", resolveMain().main?.tableName)

        rewrite(file, entityFileText("t_first"))
        assertEquals("切回去也必须重算", "t_first", resolveMain().main?.tableName)
        assertEquals("三次内容各不同 ⇒ 3 次解析", 3, XmlSqlCompletionContextResolver.entityResolveRuns)
    }
}
