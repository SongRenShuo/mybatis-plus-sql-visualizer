package cn.song.mybatisplus.visualizer.ui;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * LESSONS L67 的**行为**执行者：缓存命中必须有**内容判据**，禁「TTL 内一律命中」。
 *
 * <p>规则原文：命中条件一旦写成 {@code TTL 内直接命中 || 内容未变}，实际语义就是「TTL 内无视内容」，它同时吃掉
 * ①改了不生效、②同键不同内容串味。要吸收 PSI 重建造成的伪失效，正确做法是换**内容型指纹**，其标准是：
 * **PSI 重建后不变（不误 miss）、真改了必变（不误 hit）**。</p>
 *
 * <p>被测件＝{@link XmlSqlCompletionContextResolver} 的实体缓存（真机 {@code EntityResolver.resolve}
 * 单次 9 秒，缓存键 {@code 类名 + 内容指纹}），观测点＝测试缝 {@code getEntityResolveRuns()}：
 * 同内容连续两次只解析 1 次；改 {@code @TableName} 值必须解析第 2 次且表名变新（「TTL 内一律命中」形态红）；
 * 改与实体正文无关的文件注释仍只解析 1 次（按 {@code modificationStamp} 判据形态红）。</p>
 *
 * <p>不覆盖：5 分钟 TTL 的真实过期时序（TTL 形态的红由第 2 条覆盖）、{@code EntityResolver.resolve}
 * 自身的内部缓存、候选（联表）段的缓存（只看主实体，{@code includeCandidates = false}）。</p>
 */
public class L67EntityCacheContentSignatureTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        XmlSqlCompletionContextResolver.clearCandidatesCacheForTest();
        XmlSqlCompletionContextResolver.resetEntityCacheForTest();
    }

    /**
     * 文件尾的场景标记注释：**在全部声明之外**。
     *
     * <p>不能放在实体类前面——Java PSI 会把声明前的注释收进该声明的 {@code text}，那样「改注释」就真的改了
     * 实体正文指纹，本用例会变成假红（实测 textHash 由 793987285 变 -651401278）。</p>
     */
    private static final String SCENARIO_MARKER = "// 场景 A：dev 工程";

    private String entityFileText(String tableName, String marker) {
        return """
                package com.example;

                @com.baomidou.mybatisplus.annotation.TableName("%s")
                public class DeviceInfoEntity {
                    private Long id;
                    private String name;
                }

                public interface UserMapper {
                    DeviceInfoEntity selectOne(DeviceInfoEntity entity);
                }

                %s
                """.formatted(tableName, marker).stripTrailing();
    }

    private String entityFileText(String tableName) {
        return entityFileText(tableName, SCENARIO_MARKER);
    }

    private final String xml = """
            <mapper namespace="com.example.UserMapper">
              <select id="selectOne" resultType="map">select * from device_info</select>
            </mapper>
            """.stripTrailing();

    private PsiFile addEntityFile(String tableName) {
        return myFixture.addFileToProject("com/example/UserMapper.java", entityFileText(tableName));
    }

    /** 走 Document 路径改写（VfsUtil.saveText 直写 VFS 时 PSI 与 modificationStamp 不刷新，见 L97）。 */
    private void rewrite(PsiFile file, String newText) {
        com.intellij.openapi.editor.Document doc =
                PsiDocumentManager.getInstance(getProject()).getDocument(file);
        assertNotNull("前置：测试文件应可取到 Document", doc);
        com.intellij.openapi.editor.Document finalDoc = doc;
        WriteCommandAction.runWriteCommandAction(getProject(), () -> finalDoc.setText(newText));
        PsiDocumentManager.getInstance(getProject()).commitDocument(doc);
    }

    private SourceSqlContext resolveMain() {
        myFixture.configureByText("UserMapper.xml", xml);
        XmlTag statementTag = PsiTreeUtil.findChildrenOfType(myFixture.getFile(), XmlTag.class).stream()
                .filter(t -> "selectOne".equals(t.getAttributeValue("id")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("未找到 selectOne 语句标签"));
        return XmlSqlCompletionContextResolver.INSTANCE.resolveXml(getProject(), statementTag, false);
    }

    // ------------------------------------------------------------------
    // 对照：同内容两次只解析一次（老形态同样绿，故不构成判据）
    // ------------------------------------------------------------------

    public void testSameContentTwiceResolvesOnce() {
        addEntityFile("t_device_info");
        assertEquals("t_device_info", resolveMain().getMain().tableName);
        assertEquals("t_device_info", resolveMain().getMain().tableName);
        assertEquals(
                "同一内容连续两次应命中缓存（对照项：它证明不了内容判据，规则原文点名的假绿）",
                1,
                XmlSqlCompletionContextResolver.getEntityResolveRuns());
    }

    // ------------------------------------------------------------------
    // 判据一：真改了必须变（TTL 优先形态在这里红）
    // ------------------------------------------------------------------

    /**
     * 改 `@TableName` 的值 ⇒ 必须重算，且拿到**新表名**。
     *
     * <p>历史形态（§三十二「TTL 内一律命中」）下这里会拿到旧表名 ⇒ CI {@code test(4)} 三连红的同族形态：
     * 同一个 {@code qualifiedName} 在不同场景下 {@code @TableName} 不同，第二个场景吃到第一个的结果。</p>
     */
    public void testChangedAnnotationValueMustReResolveAndReturnNewTable() {
        PsiFile file = addEntityFile("t_device_info");
        assertEquals("t_device_info", resolveMain().getMain().tableName);
        assertEquals(1, XmlSqlCompletionContextResolver.getEntityResolveRuns());

        rewrite(file, entityFileText("t_device"));
        SourceSqlContext after = resolveMain();

        assertEquals(
                "改了 @TableName 必须重算（「TTL 内一律命中」会让这里停在 1 次）",
                2,
                XmlSqlCompletionContextResolver.getEntityResolveRuns());
        assertEquals("必须拿到新表名，不得给旧值续命", "t_device", after.getMain().tableName);
    }

    // ------------------------------------------------------------------
    // 判据二：内容没变必须命中（stamp/PSI 版本形态在这里红）
    // ------------------------------------------------------------------

    /**
     * 改文件头注释（实体类正文一字未动）⇒ 仍是同一次解析。
     *
     * <p>这是「PSI 重建后不变即不误 miss」的等价形态：按 {@code modificationStamp} /
     * {@code PsiModificationTracker} 判据的实现会把这种「文件被写过、内容无关」当成失效，
     * 于是每次打开都重扫（真机 {@code resolve=9314ms} 三连）。</p>
     */
    public void testUnrelatedFileEditKeepsCacheHit() {
        PsiFile file = addEntityFile("t_device_info");
        assertEquals("t_device_info", resolveMain().getMain().tableName);
        assertEquals(1, XmlSqlCompletionContextResolver.getEntityResolveRuns());
        int hashBefore = classTextHash();

        rewrite(file, entityFileText("t_device_info", "// 场景 B：同一实体，另一个工程视角"));
        int hashAfter = classTextHash();
        SourceSqlContext after = resolveMain();

        assertEquals(
                "实体正文没变 ⇒ 必须命中（按 stamp/PSI 版本判据会误 miss 成 2 次）；"
                        + "实测 textHash before=" + hashBefore + " after=" + hashAfter
                        + " runs=" + XmlSqlCompletionContextResolver.getEntityResolveRuns(),
                1,
                XmlSqlCompletionContextResolver.getEntityResolveRuns());
        assertEquals("t_device_info", after.getMain().tableName);
    }

    /** 诊断用：当前实体类的正文指纹（与生产缓存判据同源，用来把「内容没变」这件事显式化）。 */
    private int classTextHash() {
        PsiClass clazz = JavaPsiFacade.getInstance(getProject()).findClass(
                "com.example.DeviceInfoEntity",
                GlobalSearchScope.projectScope(getProject()));
        return clazz != null && clazz.getText() != null ? clazz.getText().hashCode() : 0;
    }

    // ------------------------------------------------------------------
    // 判据三：同键不同内容不得串味（两次切换都各算各的）
    // ------------------------------------------------------------------

    /** 同一 `qualifiedName` 连续切换两种注解值 ⇒ 每次都拿到当次内容（不得停在首次结果）。 */
    public void testSameQualifiedNameWithDifferentContentDoesNotBleed() {
        PsiFile file = addEntityFile("t_first");
        assertEquals("t_first", resolveMain().getMain().tableName);

        rewrite(file, entityFileText("t_second"));
        assertEquals("第二场景必须拿到自己的表名", "t_second", resolveMain().getMain().tableName);

        rewrite(file, entityFileText("t_first"));
        assertEquals("切回去也必须重算", "t_first", resolveMain().getMain().tableName);
        assertEquals("三次内容各不同 ⇒ 3 次解析", 3, XmlSqlCompletionContextResolver.getEntityResolveRuns());
    }
}
