package cn.song.mybatisplus.visualizer.psi;

import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.List;
import java.util.stream.Collectors;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * L68 第 ② 半（行为测试）：`PsiAnnotation.getQualifiedName()` 在注解类**解析不到**时不返回 null，
 * 而是把引用文本原样返回（`@TableName` → `"TableName"`，不带包）。判据必须是「**带包**的 FQN 才参与
 * 比较」，短名一律按「未解析」处理——否则「工程没接该依赖」这一档（正是这段代码要救的场景）会被判成
 * 「别家注解」，快路径与回补一起静默失效。
 *
 * 为什么是行为测试：这条规则的事实面有一半在**平台**（`getQualifiedName` 的返回值形态），只有真的造
 * 一个解析不到的注解、再读它的 `qualifiedName` 才量得出来；源码扫描只能证明「代码里写了 contains(".")」。
 *
 * 判别力（两侧都钉住）：
 *  - 把「解析不到」当成「别家注解」⇒ {@link #testUnresolvedAnnotationStillRecognisedAsMpSource()} 变红；
 *  - 摘掉 FQN 过滤（短名/同名者一律放行）⇒ {@link #testForeignSameNameAnnotationRejected()} 变红。
 */
public class AnnotationQualifiedNameShortNameTest extends BasePlatformTestCase {

    private static final String MP_FQN = "com.baomidou.mybatisplus.annotation.TableName";

    private List<PsiAnnotation> annotationsIn(String source) {
        myFixture.configureByText("Probe.java", source.stripIndent());
        return PsiTreeUtil.findChildrenOfType(myFixture.getFile(), PsiAnnotation.class)
                .stream().collect(Collectors.toList());
    }

    private PsiAnnotation annotationNamed(String name, String source) {
        return annotationsIn(source).stream()
                .filter(a -> name.equals(
                        a.getNameReferenceElement() == null ? null : a.getNameReferenceElement().getReferenceName()))
                .findFirst()
                .orElseThrow(() ->
                        new IllegalStateException("没有名为 " + name + " 的注解：" + annotationsIn(source)));
    }

    // ------------------------------------------------------------------
    // 平台事实：解析不到 ⇒ 短名（非 null）；解析得到 ⇒ 带包 FQN
    // ------------------------------------------------------------------

    public void testUnresolvedAnnotationQualifiedNameIsShortNameNotNull() {
        PsiAnnotation annotation = annotationNamed(
                "TableName",
                """
                import %s;

                @TableName("t_cust")
                public class CustEntity { }
                """.formatted(MP_FQN));

        assertEquals(
                "解析不到时 getQualifiedName() 返回引用文本本身（不是 null）：这是 L68 的坑面",
                "TableName",
                annotation.getQualifiedName());
        assertNotNull("平台不会返回 null —— 拿 `qn == null` 当「未解析」判据是错的", annotation.getQualifiedName());
        assertFalse(
                "短名不带包，`qn.contains('.')` 是「是否已解析」的可用判据",
                annotation.getQualifiedName().contains(".")); // $NON-NLS-1$
    }

    public void testResolvedAnnotationQualifiedNameHasPackage() {
        // 同文件声明的注解可解析（Light 沙盒跨文件 resolve 不可用，同文件可用——见 XmlSqlCompletionContextResolverTest 文档）
        PsiAnnotation annotation = annotationNamed(
                "MyAnn",
                """
                package com.probe;

                @interface MyAnn { String value(); }

                @MyAnn("x")
                public class ProbeEntity { }
                """);

        assertEquals("可解析时必须带包：`com.probe.MyAnn`", "com.probe.MyAnn", annotation.getQualifiedName());
    }

    // ------------------------------------------------------------------
    // 生产判据：短名按未解析处理（放行），带包且不是自家 FQN 的才拒绝
    // ------------------------------------------------------------------

    public void testUnresolvedAnnotationStillRecognisedAsMpSource() {
        PsiAnnotation annotation = annotationNamed(
                "TableName",
                """
                import %s;

                @TableName("t_cust")
                public class CustEntity { }
                """.formatted(MP_FQN));

        TableNameAnnotations.Source source = TableNameAnnotations.sourceOf(annotation);
        assertNotNull("解析不到（缺依赖）必须按写入的名字认成 MP 源，不能判成别家注解", source);
        assertEquals(MP_FQN, source.fqn());
    }

    public void testForeignSameNameAnnotationRejected() {
        PsiAnnotation annotation = annotationNamed(
                "TableName",
                """
                package com.acme;

                @interface TableName { String value(); }

                @TableName("t_fake")
                public class FakeEntity { }
                """);

        assertEquals(
                "前提校验：这个同名注解是可解析的、且带自己的包",
                "com.acme.TableName",
                annotation.getQualifiedName());
        assertNull(
                "同名但不是自家 FQN ⇒ 必须拒绝（摘掉 FQN 过滤会把它当成 MP 注解）",
                TableNameAnnotations.sourceOf(annotation));
        assertNull("拒绝后也不得产出表名", TableNameAnnotations.tableNameOf(annotation));
    }

    public void testUnresolvedJpaTableStillRecognised() {
        // 真实形态：JPA 工程里 `javax.persistence.Table` 解析不到（没接依赖）——L68 第 ① 半要求
        // 「按 ORM 分源」不能只认 MP，这条同时证明分源表在未解析场景下仍然生效
        PsiAnnotation annotation = annotationNamed(
                "Table",
                """
                import javax.persistence.Table;

                @Table(name = "t_legacy_booking")
                public class LegacyBooking { }
                """);

        assertTrue("前提校验：JPA 注解在此沙盒解析不到（短名形态）", "Table".equals(annotation.getQualifiedName()));
        TableNameAnnotations.Source source = TableNameAnnotations.sourceOf(annotation);
        assertNotNull("解析不到时必须认成 JPA 源", source);
        assertEquals("javax.persistence.Table", source.fqn());
        assertEquals("t_legacy_booking", TableNameAnnotations.tableNameOf(annotation));
    }
}
