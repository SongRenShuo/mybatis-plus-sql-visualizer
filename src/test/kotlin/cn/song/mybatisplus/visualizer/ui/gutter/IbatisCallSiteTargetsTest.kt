package cn.song.mybatisplus.visualizer.ui.gutter

import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiField
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiMethodCallExpression
import com.intellij.psi.PsiReferenceExpression
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue

/**
 * T-CallSitePreview 判据层（[IbatisCallSiteTargets]）用例：G2 元素门 + G4 体内扫描。
 *
 * 三条硬判据：
 * 1. **G2 只认「有限定符的普通方法调用」**：`a.b()` / `this.b()` 是候选；裸 `b()`、
 *    入口方法名（`dao.queryForObject("x")`，定义处已认领）、限定符/实参/类名/字段名标识符都不是；
 * 2. **G4 只认「入口方法名 + 首参非空 String 字面量」**：首参是变量、非字符串、空白串一律不收；
 *    按 `statementId` 去重且保文档序；`body == null`（接口方法）空；超预算返回已收集结果、不抛异常；
 * 3. **`ownerNamespace` 从体内 DAO 调用起爬**（＝被调方法所在类），不是调用方——裸 id 的排序偏好
 *    与正缓存键都靠它（`IbatisJavaToXmlLineMarkerProvider` 同款注释）。
 *
 * 语料刻意取用户现场形态（`R2954AoImp` 调 `r2954Entity.qryOpGuideModelByName(...)`，entity 体内
 * `baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in)`），且**无任何注解**、
 * 类名与方法名之间没有词面关系——判据不靠命名、不靠注解（计划 §5.1）。
 */
class IbatisCallSiteTargetsTest : BasePlatformTestCase() {

    private val twoClassJava = """
        package com.demo;

        public class R2954AoImp {
            private R2954Entity r2954Entity;
            private Object baseDao;
            public Object callQualified(Object uInQModel) {
                return r2954Entity.qryOpGuideModelByName(uInQModel);
            }
            public Object callThis(Object uInQModel) {
                return this.qryOpGuideModelByName(uInQModel);
            }
            public Object callBare(Object uInQModel) {
                return qryOpGuideModelByName(uInQModel);
            }
            public Object callDirect() {
                return baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", 1);
            }
        }

        class R2954Entity {
            private Object baseDao;
            public Object qryOpGuideModelByName(Object in) {
                return baseDao.queryForObject("cQOpGuideModelByName@basemng.qOpGuideModelByName", in);
            }
        }
    """.trimIndent()

    private val daoJava = """
        package com.demo;

        public class MultiDao {
            private Object client;
            public void single(int id) {
                client.queryForObject("ns.one", id);
            }
            public void triple(int id) {
                client.queryForObject("ns.one", id);
                client.update("ns.two", id);
                client.queryForObject("ns.one", id);
                client.insert("ns.three", id);
            }
            public void variableFirstArg(int id, Object in) {
                client.queryForObject(id, in);
            }
            public void nonStringFirstArg(int id) {
                client.queryForObject(1, "ns.x");
            }
            public void blankId(int id) {
                client.queryForObject("   ", id);
            }
            public void nestedCall(Object dao) {
                helper(dao.queryForList("ns.deep"));
            }
            public void manyStatements(int id) {
                client.queryForObject("ns.s0", id);
                client.queryForObject("ns.s1", id);
                client.queryForObject("ns.s2", id);
                client.queryForObject("ns.s3", id);
                client.queryForObject("ns.s4", id);
                client.queryForObject("ns.s5", id);
                client.queryForObject("ns.s6", id);
                client.queryForObject("ns.s7", id);
                client.queryForObject("ns.s8", id);
                client.queryForObject("ns.s9", id);
            }
            private void helper(Object o) {
            }
        }
    """.trimIndent()

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun addTwoClassFile(): PsiFile = myFixture.addFileToProject("com/demo/R2954AoImp.java", twoClassJava)

    private fun addDaoFile(): PsiFile = myFixture.addFileToProject("com/demo/MultiDao.java", daoJava)

    private fun method(file: PsiFile, name: String): PsiMethod =
        PsiTreeUtil.findChildrenOfType(file, PsiMethod::class.java).first { it.name == name }

    /** 按「方法名 + 限定符文本」定位调用（`qualifier == null` 即裸调用）。 */
    private fun call(file: PsiFile, name: String, qualifier: String?): PsiMethodCallExpression =
        PsiTreeUtil.findChildrenOfType(file, PsiMethodCallExpression::class.java).first {
            it.methodExpression.referenceName == name && it.methodExpression.qualifierExpression?.text == qualifier
        }

    /** 方法名 identifier（＝候选面的锚）。 */
    private fun nameToken(call: PsiMethodCallExpression): PsiElement =
        call.methodExpression.referenceNameElement ?: error("调用表达式没有方法名 token")

    // ------------------------------------------------------------------
    // G2 元素门
    // ------------------------------------------------------------------

    fun test有限定符调用是候选_含this() {
        val file = addTwoClassFile()
        val qualified = call(file, "qryOpGuideModelByName", "r2954Entity")
        assertSame("a.b() 应是候选", qualified, IbatisCallSiteTargets.candidateCall(nameToken(qualified)))
        val thisCall = call(file, "qryOpGuideModelByName", "this")
        assertSame("this.b() 算有限定符", thisCall, IbatisCallSiteTargets.candidateCall(nameToken(thisCall)))
    }

    fun test裸调用不是候选() {
        val file = addTwoClassFile()
        val bare = call(file, "qryOpGuideModelByName", null)
        assertNull("裸调用（含同类内直调）不得成为候选（计划 §八.3）", IbatisCallSiteTargets.candidateCall(nameToken(bare)))
    }

    fun test入口方法名不是候选_避免与定义处双图标() {
        val file = addTwoClassFile()
        // 定义处锚点：`baseDao.queryForObject("语句id", …)` 已被 IbatisJavaToXmlLineMarkerProvider 认领
        val daoCall = call(file, "queryForObject", "baseDao")
        assertNull(
            "方法名 ∈ STATEMENT_ENTRY_METHODS 的调用一律跳过（计划 §八.5）",
            IbatisCallSiteTargets.candidateCall(nameToken(daoCall)),
        )
    }

    fun test非调用元素不是候选() {
        val file = addTwoClassFile()
        // ① 类名标识符
        val className = PsiTreeUtil.findChildrenOfType(file, PsiClass::class.java)
            .first { it.name == "R2954Entity" }.nameIdentifier!!
        assertNull("类名不是候选", IbatisCallSiteTargets.candidateCall(className))
        // ② 限定符位置的标识符（`r2954Entity.qryXxx(...)` 里的 `r2954Entity`）
        val qualifierRef = call(file, "qryOpGuideModelByName", "r2954Entity")
            .methodExpression.qualifierExpression as PsiReferenceExpression
        assertNull("限定符标识符不是候选", IbatisCallSiteTargets.candidateCall(qualifierRef.referenceNameElement!!))
        // ③ 实参位置的标识符（`qryXxx(uInQModel)` 里的 `uInQModel`）
        val argIdentifier = (call(file, "qryOpGuideModelByName", "r2954Entity")
            .argumentList.expressions.first() as PsiReferenceExpression).referenceNameElement!!
        assertNull("实参标识符不是候选", IbatisCallSiteTargets.candidateCall(argIdentifier))
        // ④ 字段名标识符
        val fieldName = PsiTreeUtil.findChildrenOfType(file, PsiField::class.java)
            .first { it.name == "baseDao" }.nameIdentifier!!
        assertNull("字段名不是候选", IbatisCallSiteTargets.candidateCall(fieldName))
    }

    // ------------------------------------------------------------------
    // G4 体内扫描
    // ------------------------------------------------------------------

    fun test单条语句() {
        val file = addDaoFile()
        val refs = IbatisCallSiteTargets.scanStatements(method(file, "single"))
        assertEquals(listOf("ns.one"), refs.map { it.statementId })
        assertEquals(
            "call 必须是体内那个 DAO 调用表达式（点击/tooltip 要拿它）",
            "queryForObject",
            refs.single().call.methodExpression.referenceName,
        )
    }

    fun test多条语句_按文档序去重() {
        val file = addDaoFile()
        val refs = IbatisCallSiteTargets.scanStatements(method(file, "triple"))
        assertEquals(
            "4 处调用、3 条语句：按 statementId 去重并保首次出现的文档序",
            listOf("ns.one", "ns.two", "ns.three"),
            refs.map { it.statementId },
        )
    }

    fun test首参是变量不收() {
        val file = addDaoFile()
        assertTrue(
            "首参是变量（queryForObject(id, in)）时 id 无法静态确定，不得收",
            IbatisCallSiteTargets.scanStatements(method(file, "variableFirstArg")).isEmpty(),
        )
    }

    fun test首参非字符串字面量不收() {
        val file = addDaoFile()
        assertTrue(
            "首参是整数（queryForObject(1, …)）不得收",
            IbatisCallSiteTargets.scanStatements(method(file, "nonStringFirstArg")).isEmpty(),
        )
    }

    fun test首参空白字符串不收() {
        val file = addDaoFile()
        assertTrue(
            "首参 trim 后为空不得收",
            IbatisCallSiteTargets.scanStatements(method(file, "blankId")).isEmpty(),
        )
    }

    fun test嵌套在别的调用实参里_仍收() {
        val file = addDaoFile()
        val refs = IbatisCallSiteTargets.scanStatements(method(file, "nestedCall"))
        assertEquals(
            "外层 helper(...) 不是入口方法，但实参里的 DAO 调用必须扫到（不剪枝）",
            listOf("ns.deep"),
            refs.map { it.statementId },
        )
    }

    fun test最多收集8条() {
        val file = addDaoFile()
        val refs = IbatisCallSiteTargets.scanStatements(method(file, "manyStatements"))
        assertEquals(
            "体内 10 条语句只收前 8 条（多条走 SqlSelectionDialog，再多就选不过来）",
            listOf("ns.s0", "ns.s1", "ns.s2", "ns.s3", "ns.s4", "ns.s5", "ns.s6", "ns.s7"),
            refs.map { it.statementId },
        )
    }

    fun test接口方法无方法体_空() {
        val iface = myFixture.addFileToProject(
            "com/demo/NoBodyDao.java",
            """
            package com.demo;
            public interface NoBodyDao {
                Object qry(Object in);
            }
            """.trimIndent(),
        )
        assertTrue(
            "body == null（接口/抽象）自然淘汰，零异常",
            IbatisCallSiteTargets.scanStatements(method(iface, "qry")).isEmpty(),
        )
    }

    fun test超预算_不抛异常且返回已收集结果() {
        val builder = StringBuilder()
        builder.append("package com.demo;\n\npublic class Giant {\n    private Object client;\n\n")
        builder.append("    public void huge(int id) {\n")
        builder.append("        client.queryForObject(\"ns.head\", id);\n")
        for (i in 0 until 900) builder.append("        int v").append(i).append(" = ").append(i).append(";\n")
        builder.append("        client.queryForObject(\"ns.tail\", id);\n    }\n}\n")
        val file = myFixture.addFileToProject("com/demo/Giant.java", builder.toString())
        val huge = method(file, "huge")
        val bodyElements = PsiTreeUtil.collectElementsOfType(huge.body!!, PsiElement::class.java).size
        assertTrue(
            "夹具前提：巨型方法体元素数应远超预算（实际 $bodyElements）",
            bodyElements > IbatisCallSiteTargets.MAX_BODY_ELEMENTS,
        )
        assertEquals("预算常量是契约的一部分（P4 判据）", 2000, IbatisCallSiteTargets.MAX_BODY_ELEMENTS)
        val refs = IbatisCallSiteTargets.scanStatements(huge)
        assertEquals(
            "超预算立即返回已收集结果：预算内的 ns.head 收到、预算外的 ns.tail 收不到",
            listOf("ns.head"),
            refs.map { it.statementId },
        )
    }

    // ------------------------------------------------------------------
    // ownerNamespace 透传 + 深度 1 层
    // ------------------------------------------------------------------

    fun test_ownerNamespace取自体内DAO调用所在类_不是调用方() {
        val file = addTwoClassFile()
        val refs = IbatisCallSiteTargets.scanStatements(method(file, "qryOpGuideModelByName"))
        val ref = refs.single()
        assertEquals("cQOpGuideModelByName@basemng.qOpGuideModelByName", ref.statementId)
        assertEquals(
            "ownerNamespace 必须从体内 DAO 调用起爬（＝被调方法所在类），不是调用方",
            "com.demo.R2954Entity",
            ref.ownerNamespace,
        )
        assertNotNull(ref.ownerNamespace)
        assertTrue("不得取到调用方类", ref.ownerNamespace != "com.demo.R2954AoImp")
    }

    fun test只反查一层_调用方体内没有DAO调用() {
        val file = addTwoClassFile()
        assertTrue(
            "深度 1 层：调用方方法体里只有 qryOpGuideModelByName 的调用，没有 DAO 调用 → 空（计划 §八.2）",
            IbatisCallSiteTargets.scanStatements(method(file, "callQualified")).isEmpty(),
        )
    }
}
