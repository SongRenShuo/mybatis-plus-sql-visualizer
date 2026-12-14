package cn.song.mybatisplus.visualizer.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.Computable;
import com.intellij.psi.impl.java.stubs.index.JavaAnnotationIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * L65（行为测试）：平台注解索引的键是**注解简单名**、且**属性值不进索引**——
 * 按 FQN 查恒空，按值反查类没有直查通道。
 *
 * <p>为什么这条必须是行为测试而不是源码扫描：键长什么样是**平台**的事实（243
 * {@code JavaAnnotationElementType.indexStub} 先 {@code indexOf('(')} 截断再取短类名），只有真的往索引里
 * 写一条注解、再用三种键去查，才量得出来。源码扫描只能证明「源码里写的是简单名」。</p>
 *
 * <p>两条读数互补（缺一条就是空绿）：
 * 平台侧：{@code TableName} 命中、FQN 恒空、属性值 {@code t_cust} 恒空；
 * 生产侧：{@code XmlSqlCompletionContextResolver} 的「注解类解析不到」兜底分支（正是 L65 修的那条，
 * 也是它在真机上唯一会被走到的场景）能把带注解的实体取出来——摘掉修复（键改回 FQN）这条必红。</p>
 */
public class AnnotationIndexKeySemanticsTest extends BasePlatformTestCase {

    /** 与生产同源：注解全限定名与简单名（生产常量是 private，这里按契约字面量钉住）。 */
    private static final String MP_FQN = "com.baomidou.mybatisplus.annotation.TableName";
    private static final String MP_SIMPLE = "TableName";

    /**
     * 表名与类名**故意对不上**（{@code CustRecord} ↔ {@code t_cust_record} 的候选名里没有 {@code CustRecord}），
     * 且语句的 FROM 表也**故意**不是它——否则候选会从「按 FROM 表名反查」的兜底路径漏进来，
     * 本类就变成「看得见我造的形态」的假绿（S2）。
     */
    private static final String TABLE = "t_cust_record";
    private static final String ENTITY = "CustRecord";

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        XmlSqlCompletionContextResolver.clearCandidatesCacheForTest();
        XmlSqlCompletionContextResolver.tableNameEntitiesProviderForTest = null;
        XmlSqlCompletionContextResolver.resetEntityCacheForTest();
    }

    /**
     * 造一个带 `@TableName("t_cust_record")` 的实体，注解用**全限定名**书写。
     *
     * <p>全限定名书写是刻意的：夹具沙盒里 MP 的注解类解析不到（测试 classpath 上的 mp jar 不是
     * module library），所以这里走的就是「注解类解析不到 → 索引兜底」那条生产分支；而索引写入侧
     * 无论书写形态都会把键压成短类名，这正是本测试要钉的事实。</p>
     */
    private void addAnnotatedEntity() {
        myFixture.addFileToProject(
                "com/example/" + ENTITY + ".java",
                """
                        package com.example;

                        @%s("%s")
                        public class %s {
                            private Long id;
                        }
                        """.formatted(MP_FQN, TABLE, ENTITY).stripTrailing());
    }

    @SafeVarargs
    private Map<String, Integer> annotationKeys(String... keys) {
        GlobalSearchScope scope = GlobalSearchScope.allScope(getProject());
        return ApplicationManager.getApplication().runReadAction((Computable<Map<String, Integer>>) () -> {
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (String key : keys) {
                counts.put(key, JavaAnnotationIndex.getInstance().getAnnotations(key, getProject(), scope).size());
            }
            return counts;
        });
    }

    // ------------------------------------------------------------------
    // 平台侧：键＝简单名
    // ------------------------------------------------------------------

    public void testAnnotationIndexKeyedBySimpleNameNotFqn() {
        addAnnotatedEntity();
        Map<String, Integer> counts = annotationKeys(MP_SIMPLE, MP_FQN);

        assertTrue(
                "注解索引必须按**简单名**命中（243 indexStub 取 getReferenceShortName）：实际读数 " + counts,
                counts.get(MP_SIMPLE) > 0);
        assertEquals(
                "按 FQN 查必须恒空——这正是 L65 的缺陷形态：它写在「类解析不到才走」的兜底里，"
                        + "恒空与真无匹配在读数上完全一样。实际读数 " + counts,
                0,
                counts.get(MP_FQN).intValue());
    }

    public void testAnnotationIndexHasNoAttributeValueKey() {
        addAnnotatedEntity();
        Map<String, Integer> counts = annotationKeys(TABLE);

        assertEquals(
                "属性值不进索引：按表名反查「哪个类带这个注解」在平台层没有直查通道，"
                        + "只能「按注解名取候选 → 逐候选读注解值」。实际读数 " + counts,
                0,
                counts.get(TABLE).intValue());
    }

    // ------------------------------------------------------------------
    // 生产侧：兜底分支真的把实体取出来了（真实形态对照）
    // ------------------------------------------------------------------

    public void testResolverFallbackFindsAnnotatedEntityBySimpleNameKey() {
        addAnnotatedEntity();
        // FROM 用一张与实体表名无关的表：候选只可能来自「注解索引」，不可能来自「按 FROM 表名反查」
        // 那条兜底（否则本用例对 L65 毫无判别力）。
        myFixture.configureByText("UserMapper.xml", """
                <mapper namespace="com.example.UserMapper">
                  <select id="selectProbe">SELECT * FROM t_unrelated_probe</select>
                </mapper>
                """.stripTrailing());
        XmlTag statementTag = PsiTreeUtil.findChildrenOfType(myFixture.getFile(), XmlTag.class).stream()
                .filter(t -> "selectProbe".equals(t.getAttributeValue("id")))
                .findFirst().orElseThrow();

        SourceSqlContext ctx = XmlSqlCompletionContextResolver.INSTANCE.resolveXml(getProject(), statementTag);

        assertTrue(
                "注解类解析不到时必须走索引兜底并取回实体（键传 FQN ⇒ 此断言必红）："
                        + "candidates=" + ctx.getCandidates().stream().map(t -> t.getEntityClassName()).toList(),
                ctx.getCandidates().stream().anyMatch(t -> ENTITY.equals(t.getEntityClassName())));
        assertTrue(
                "取回的表名必须是注解里的字面量（属性值要靠逐候选读注解，索引里没有）："
                        + "candidates=" + ctx.getCandidates().stream().map(t -> t.getTableName()).toList(),
                ctx.getCandidates().stream().anyMatch(t -> TABLE.equals(t.getTableName())));
    }
}
