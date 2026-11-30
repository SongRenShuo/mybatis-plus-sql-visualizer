package cn.song.mybatisplus.visualizer.psi

import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.impl.java.stubs.index.JavaAnnotationIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiShortNamesCache
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * L8（行为测试）：**库/class 形态的注解必须可见**——词（短名）索引按项目 scope 走不通，
 * 必须靠库兜底 / 注解读 API；拿源码索引的 0 命中当「库内不存在」就是本条规则的缺陷形态。
 *
 * 造的是**真库形态**：`javac` 编出 `@TableName` 注解类 + 带该注解的实体类，作为一个 classes root
 * 挂到模块的依赖库上（`ModuleRootModificationUtil.addModuleLibrary`）——与「实体来自依赖 JAR、
 * 项目内容根里没有源码」在 PSI 眼里同形。项目内容根**故意留空**，所以三条读数都只可能来自库。
 *
 * 判别力（三个方向）：
 *  - 只看项目 scope（缺陷形态）⇒ 第 ① 组读数恒 0，第 ③ 组（生产兜底）变红；
 *  - 库兜底 scope 从 `allScope` 改成 `projectScope` ⇒ 第 ③ 组变红；
 *  - 注解索引键改成 FQN ⇒ 第 ② 组变红（与 L65 同源，此处只作为「库内注解可见」的读数）。
 */
class LibraryAnnotationVisibilityTest : HeavyPlatformTestCase() {

    private companion object {
        const val MP_FQN = "com.baomidou.mybatisplus.annotation.TableName"
        const val ENTITY_FQN = "com.example.TLibEntity"
        const val TABLE = "t_lib"
    }

    private var libraryDir: File? = null

    override fun tearDown() {
        try {
            libraryDir?.deleteRecursively()
        } finally {
            libraryDir = null
            super.tearDown()
        }
    }

    /**
     * 用真 javac 编出「注解类 + 带注解实体」，作为 classes root 挂成模块依赖库。
     *
     * 为什么不造 PSI 合成 scope：L8 的缺陷面恰恰在「索引对库内 class 怎么表现」，
     * 合成 scope 会把这个事实抹平（测试绿而真机不生效，正是本条的原始形态）。
     */
    private fun attachAnnotatedLibrary(): VirtualFile {
        val dir = Files.createTempDirectory("l8-lib-").toFile().also { libraryDir = it }
        val sourceRoot = File(dir, "sources").apply { mkdirs() }
        val classes = File(dir, "classes").apply { mkdirs() }
        File(sourceRoot, "com/baomidou/mybatisplus/annotation/TableName.java").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.baomidou.mybatisplus.annotation;

                import java.lang.annotation.ElementType;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;
                import java.lang.annotation.Target;

                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.TYPE)
                public @interface TableName { String value() default ""; }
                """.trimIndent(),
            )
        }
        File(sourceRoot, "com/example/TLibEntity.java").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.example;

                import com.baomidou.mybatisplus.annotation.TableName;

                @TableName("$TABLE")
                public class TLibEntity {
                    private Long id;
                    private String name;
                }
                """.trimIndent(),
            )
        }
        val javac = javacExecutable()
        val log = File(dir, "javac.log")
        val process = ProcessBuilder(
            javac.absolutePath,
            "-nowarn",
            "-d", classes.absolutePath,
            File(sourceRoot, "com/baomidou/mybatisplus/annotation/TableName.java").absolutePath,
            File(sourceRoot, "com/example/TLibEntity.java").absolutePath,
        ).redirectErrorStream(true).redirectOutput(log).start()
        assertTrue("javac 超过 30 秒未结束", process.waitFor(30, TimeUnit.SECONDS))
        assertEquals("javac 编译失败：${log.readText()}", 0, process.exitValue())

        val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(classes)!!
        vf.refresh(false, true)
        ModuleRootModificationUtil.addModuleLibrary(myModule, vf.url)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return vf
    }

    private fun javacExecutable(): File {
        val executable = if (System.getProperty("os.name").startsWith("Windows")) "javac.exe" else "javac"
        val homes = listOfNotNull(
            System.getProperty("mpv.entityResolver.javacHome"),
            System.getenv("JAVA_HOME"),
            System.getProperty("java.home"),
        )
        return homes.map { File(it, "bin/$executable") }.firstOrNull(File::isFile)
            ?: error("需要真 JDK 来编库夹具（可设 -Dmpv.entityResolver.javacHome 指向 JDK 根）")
    }

    fun testLibraryClassInvisibleToProjectScope() {
        attachAnnotatedLibrary()
        val projectScope = GlobalSearchScope.projectScope(project)

        assertNull(
            "前提校验：库内类不得出现在项目内容根（否则本用例什么都没验）",
            JavaPsiFacade.getInstance(project).findClass(ENTITY_FQN, projectScope),
        )
        assertTrue(
            "词（短名）索引按项目 scope 对库内类 0 命中——这正是缺陷形态：「0 命中」≠「库内不存在」",
            PsiShortNamesCache.getInstance(project).getClassesByName("TLibEntity", projectScope).isEmpty(),
        )
        // 对照：同一个类按库兜底 scope 一定看得见（下面两组读数都建立在这一条之上）
        val libClass = JavaPsiFacade.getInstance(project).findClass(ENTITY_FQN, GlobalSearchScope.allScope(project))
        assertNotNull("库兜底 scope 应看见库内类", libClass)
        assertEquals("必须是 class 形态（无源码），否则验的不是库形态", "class", libClass!!.containingFile.virtualFile.extension)
    }

    fun testLibraryAnnotationVisibleThroughAnnotationIndex() {
        attachAnnotatedLibrary()
        val annotations = JavaAnnotationIndex.getInstance()
            .getAnnotations("TableName", project, GlobalSearchScope.allScope(project))

        val fromLibrary = annotations.filter { it.containingFile.virtualFile.extension == "class" }
        assertTrue(
            "库内 class 上的注解必须经注解读 API 可见（键＝简单名）；实际命中 ${annotations.size} 条，" +
                "其中库形态 ${fromLibrary.size} 条",
            fromLibrary.isNotEmpty(),
        )
        assertTrue(
            "命中的库内注解应属于夹具实体：${fromLibrary.map { it.containingFile.name }}",
            fromLibrary.any { it.containingFile.name == "TLibEntity.class" },
        )
    }

    fun testEntityClassFinderFallsBackToLibrary() {
        attachAnnotatedLibrary()
        val finder = EntityClassFinder(project)

        val found = finder.find(TABLE)

        assertTrue(
            "库形态实体必须被库兜底反查回来（项目内容根里没有它）：实际 ${found.map { it.qualifiedName }}",
            found.any { it.qualifiedName == ENTITY_FQN },
        )
        assertEquals(
            "库兜底只做候选名快路径，不得触发慢路径全项目扫描（性能口径）",
            0,
            EntityClassFinder.scanCountForTest(project),
        )
    }

    fun testProjectScopeMissIsNotAbsence() {
        // 反向对照（L8 的缺陷本征）：按生产快路径的同一分解（候选名索引 + EntityResolver 校验表名）
        // 只看项目 scope，同一个表名恒 0 命中——若把这条 0 命中当结论，库内实体就被判成不存在了。
        attachAnnotatedLibrary()
        val resolver = EntityResolver()
        val projectScope = GlobalSearchScope.projectScope(project)
        val projectOnly = EntityClassFinder(project).candidateClassNames(TABLE)
            .asSequence()
            .flatMap { name -> PsiShortNamesCache.getInstance(project).getClassesByName(name, projectScope).asSequence() }
            .filter { runCatching { resolver.resolve(it).tableName.equals(TABLE, ignoreCase = true) }.getOrDefault(false) }
            .toList()

        assertTrue(
            "项目 scope 单独看恒 0 命中（这就是「0 命中」的来历）：${projectOnly.map { it.qualifiedName }}",
            projectOnly.isEmpty(),
        )
        assertTrue(
            "加上库兜底后同一个表名必须命中——两条读数并列才算证明「不是不存在，是索引看不见」",
            EntityClassFinder(project).find(TABLE).any { it.qualifiedName == ENTITY_FQN },
        )
    }
}
