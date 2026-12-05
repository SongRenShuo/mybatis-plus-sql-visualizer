package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlInfo
import cn.song.mybatisplus.visualizer.psi.jpa.CustomDaoHqlLocator
import cn.song.mybatisplus.visualizer.psi.jpa.HqlParameter
import cn.song.mybatisplus.visualizer.psi.jpa.ParamSource
import com.intellij.psi.PsiFile

/**
 * Kotlin 自定义 DAO HQL 的**纯文本**认领器（T-KotlinDaoHqlShortcut，光标入口）。
 *
 * ## 为什么是纯文本
 *
 * [cn.song.mybatisplus.visualizer.actions.ConvertToSqlAction] 注册在主 `plugin.xml`，Java-only 环境
 * 无条件加载；Kotlin PSI 门控实现（`CustomDaoHqlKotlinLocator`）只在 `kotlin-optional.xml` 下加载。
 * 主 Action 若直接引用 Kotlin PSI，Kotlin 插件缺席即 `NoClassDefFoundError`。本对象照
 * [KtWrapperDetector] 的安全模式：**只看文件扩展名 + 源码文本**，零 Kotlin PSI、零 Kotlin 插件依赖。
 *
 * ## 与 gutter 版的分工
 *
 * gutter 侧 `CustomDaoHqlKotlinLocator` 用 Kotlin PSI 解析局部变量 / `+` 拼接；光标侧只取最小子集
 * （调用名邻近行的字面量字符串首参）。两边共用 `CustomDaoHqlLocator` 的名字启发与 HQL 内容启发，
 * 认领口径同源；产物 [CustomDaoHqlInfo] 形态也对齐（`method=null` / `paramSource=NONE`）。
 * 渲染仍统一走 `SqlPreviewService.previewCustomDaoHqlInfo`，不复制第二份转换实现。
 */
object KtDaoHqlTextDetector {

    /** `qualifier.method(` 调用形态（qualifier 与 method 都是简单标识符，允许中间空白）。 */
    private val CALL_PATTERN = Regex("""\b([A-Za-z_]\w*)\s*\.\s*([A-Za-z_]\w*)\s*\(""")

    /** 首参字面量字符串：`"..."`，转义字符按源码原样保留（不对齐运行期转义，见 gutter 版同口径）。 */
    private val STRING_ARG_PATTERN = Regex("""^\s*"((?:[^"\\]|\\.)*)"\s*""")

    /**
     * 从光标处认领 Kotlin 自定义 DAO HQL。
     *
     * @param file   光标所在 PSI 文件（只按扩展名判语言，不读 Kotlin PSI）
     * @param offset 编辑器偏移（来自光标 leaf 的 `textOffset`）
     * @return 认领产物；未认领返回 null
     */
    fun detectAt(file: PsiFile, offset: Int): CustomDaoHqlInfo? {
        val extension = file.virtualFile?.extension
        if (extension != "kt" && extension != "kts") return null
        val text = file.text ?: return null
        if (offset !in 0..text.length) return null

        val lines = text.lineSequence().toList()
        if (lines.isEmpty()) return null
        val caretLine = text.substring(0, offset).count { it == '\n' }
        // 光标在调用名或 HQL 字符串上命中当前行；跨行拼接的相邻行也纳入，但不扫整个文件。
        val from = maxOf(0, caretLine - 1)
        val to = minOf(lines.lastIndex, caretLine + 1)
        for (lineIndex in from..to) {
            val line = lines[lineIndex]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("//")) continue
            for (call in CALL_PATTERN.findAll(line)) {
                val qualifier = call.groupValues[1]
                val method = call.groupValues[2]
                // 名字层先判（DAO 后缀 / Query 关键字），复用 Java 侧单一事实源。
                if (!CustomDaoHqlLocator.nameHeuristicMatches(method, qualifier)) continue
                val arg = STRING_ARG_PATTERN.find(line.substring(call.range.last + 1)) ?: continue
                val hql = arg.groupValues[1].takeIf { it.isNotBlank() } ?: continue
                // 内容层后判（FROM Entity / SELECT … FROM / UPDATE … SET / DELETE … FROM）。
                if (!CustomDaoHqlLocator.hqlContentMatches(hql)) continue
                return CustomDaoHqlInfo(
                    hql = hql,
                    isLiteralHql = true,
                    entityClassName = CustomDaoHqlLocator.entityNameOf(hql),
                    parameters = CustomDaoHqlLocator.namedParamNamesOf(hql)
                        .map { HqlParameter(paramName = it, valueExpr = "", isPositional = false) },
                    method = null,
                    paramSource = ParamSource.NONE,
                )
            }
        }
        return null
    }
}
