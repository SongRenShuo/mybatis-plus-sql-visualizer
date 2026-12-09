package cn.song.mybatisplus.visualizer.psi

import cn.song.mybatisplus.visualizer.model.MapperAnnotationTemplate
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiMethodCallExpression

/**
 * Mapper 注解模版判定（T-MapperAnnotationWrapperTemplate / D323 判定层）。
 *
 * 输入一次「wrapper 作为实参的消费调用」，回答：被调用的 Mapper 方法是否用字面量 SQL 注解
 * 把 wrapper 片段拼进了 SQL；是则返回该注解的骨架 [MapperAnnotationTemplate]。
 *
 * 判定口径（对齐计划册 §3.2，勿擅自放宽）：
 *  1. `call.resolveMethod()` 成功，且方法所在类为接口（Mapper 形态）；失败一律返回 null，不猜。
 *  2. 方法上的 SQL 注解只认四种字面量注解（@Select / @Insert / @Update / @Delete）；
 *     Provider 注解与 `<script>` 之外的运行期拼串不做。
 *  3. 注解文本经常量求值取得；用 `XmlEwExpander.placeholders` 扫 `${x.customSqlSegment|sqlSelect|sqlSet}`。
 *  4. 占位变量名必须等于「wrapper 实参对应的形参」的 @Param 名（无 @Param 时取形参名）；
 *     不匹配（例如注解里用的是别的参数）→ 返回 null。
 *
 * 契约说明：本文件由集成分支预先定义签名，判定层车道实现，接线层车道直接调用——
 * 两边并行，签名不得单方面改动（要改先回报主控）。
 */
object MapperAnnotationTemplateLocator {

    /**
     * @param project     当前项目（PSI 解析用；Light 测试环境可为 null）
     * @param call        wrapper 作为实参的那次方法调用
     * @param wrapperName wrapper 变量名（同一调用多个同类型实参时用于定位；null 时取第一个 Wrapper 形参）
     * @return 命中返回模版；任何一步不成立返回 null
     */
    fun resolve(
        project: Project?,
        call: PsiMethodCallExpression,
        wrapperName: String?,
    ): MapperAnnotationTemplate? = null
}