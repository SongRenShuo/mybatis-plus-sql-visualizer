package cn.song.mybatisplus.visualizer.heavy

import cn.song.mybatisplus.visualizer.ui.IbatisXmlPreviewService
import cn.song.mybatisplus.visualizer.ui.gutter.IbatisStatementPreview
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import cn.song.mybatisplus.visualizer.testutil.SandboxHeavyPlatformTestCase
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import java.io.File
import java.nio.file.Files

/**
 * L34（行为测试）：短名解析在多模块工程里必须按「就近」收窄——单一命中才用等于常态弃权。
 *
 * 造的是**真实形态**：两个模块各有一个同名 `User`（demo 项目三个 `User` 的复刻），iBatis 语句
 * 落在其中一个模块，`parameterClass="User"` 必须收窄到**同模块**的那个；纯逻辑用例
 * （`IbatisParamCandidatePickTest`）只能证明「规则看得见我造的候选」，证明不了生产真的把
 * 「语句所属模块」传下去了——本用例走 `IbatisStatementPreview.previewTag(tag)`，把
 * `ModuleUtilCore.findModuleForPsiElement(tag)` 那一段接线一起钉住。
 *
 * 判别力：
 *  - 摘掉模块收窄（退回 `singleOrNull()`）⇒ [testSameNameEntityNarrowedToStatementModule] 变红
 *    （这正是首版 `cb4ec1ed3` 的真机形态：多候选 ⇒ 弃权 ⇒ 引号修复从不生效）；
 *  - 模块传 null（接线断掉）⇒ 同一条变红（对照组 [testWithoutModuleContextAbstains] 给出红的原因）。
 */
class IbatisModuleNarrowingHeavyTest : SandboxHeavyPlatformTestCase() {

    private val roots = mutableMapOf<Module, VirtualFile>()
    private val temporaryDirs = mutableListOf<File>()

    override fun tearDown() {
        try {
            roots.clear()
            super.tearDown()
        } finally {
            temporaryDirs.forEach { it.deleteRecursively() }
            temporaryDirs.clear()
        }
    }

    private fun tempDir(): File = Files.createTempDirectory("l34-module-").toFile().also(temporaryDirs::add)

    /** 模块的 Java 源根：默认模块沿用 [createTestProjectStructure] 的 `src`，其余模块用临时目录。 */
    private fun sourceRootOf(module: Module): VirtualFile = roots.getOrPut(module) {
        if (module == myModule) {
            val root = createTestProjectStructure()
            root.findChild("src") ?: root.createChildDirectory(this, "src")
        } else {
            val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(tempDir())!!
            PsiTestUtil.addSourceRoot(module, vf)
            vf
        }
    }

    /** 在指定模块的源根下落一个文件，返回 PsiFile。 */
    private fun addSource(module: Module, relativePath: String, content: String): PsiFile =
        WriteCommandAction.runWriteCommandAction(project, Computable {
            val dir = VfsUtil.createDirectoryIfMissing(sourceRootOf(module), relativePath.substringBeforeLast('/'))!!
            val vf = dir.findChild(relativePath.substringAfterLast('/'))
                ?: dir.createChildData(this, relativePath.substringAfterLast('/'))
            VfsUtil.saveText(vf, content.trimIndent())
            PsiManager.getInstance(project).findFile(vf)!!
        })

    private val sqlMap =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE sqlMap PUBLIC "-//iBATIS.com//DTD SQL Map 2.0//EN" "http://ibatis.apache.org/dtd/sql-map-2.dtd">
        <sqlMap namespace="User">
          <select id="byName" parameterClass="User">SELECT ID FROM T_USER WHERE USER_NAME = #username#</select>
        </sqlMap>
        """

    private fun statementTagOf(file: PsiFile): XmlTag =
        PsiTreeUtil.findChildrenOfType(file, XmlTag::class.java).first { it.getAttributeValue("id") == "byName" }

    /**
     * 两个模块各一个同名 `User`（字段都是 `String username`，所以「贴错」在断言上看得见：
     * 收窄成功 ⇒ 产引号提示；弃权 ⇒ 无提示）。
     */
    private fun twoSameNameUsers(): Pair<PsiFile, Module> {
        val other = createModule("l34-other")
        addSource(myModule, "p/User.java", "package p; public class User { private String username; }")
        addSource(other, "q/User.java", "package q; public class User { private String username; }")
        val xmlFile = addSource(myModule, "sqlmap/User.xml", sqlMap)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return xmlFile to other
    }

    fun testSameNameEntityNarrowedToStatementModule() {
        val (xmlFile, _) = twoSameNameUsers()
        val tag = statementTagOf(xmlFile)

        assertEquals(
            "前提校验：语句所在模块必须可判定（生产正是把它的名字传下去）",
            myModule.name,
            com.intellij.openapi.module.ModuleUtilCore.findModuleForPsiElement(tag)?.name,
        )

        val result = ApplicationManager.getApplication()
            .runReadAction(Computable { IbatisStatementPreview.previewTag(tag) })

        assertEquals(
            "同名实体应按「语句所属模块」收窄到 p.User（弃权则无提示）：${result.paramHints}",
            true,
            result.paramHints.single().quote,
        )
    }

    fun testWithoutModuleContextAbstains() {
        // 对照组：同一条语句、同一批候选，但**不带模块上下文**（= 首版 `singleOrNull()` 的世界）
        // ⇒ 多候选必须弃权。这一条同时证明上一条不是「随便贴一个」蒙对的。
        val (xmlFile, _) = twoSameNameUsers()
        val result = IbatisXmlPreviewService.preview(
            fileText = xmlFile.text,
            statementId = "byName",
            project = project,
            parameterClass = "User",
            moduleName = null,
        )
        assertTrue(
            "无模块上下文时多候选必须弃权（贴错类型比不贴更糟）：${result.paramHints}",
            result.paramHints.all { it.quote == null },
        )
    }
}
