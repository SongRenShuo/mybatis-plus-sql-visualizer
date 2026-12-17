// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/model/MapperAnnotationTemplate.kt 移植
// （model 域归车道E；psi 侧 MapperAnnotationTemplateLocator 是唯一生产方，先落 record 以解编译依赖，主控合并时逐字核对）
package cn.song.mybatisplus.visualizer.model;

import cn.song.mybatisplus.visualizer.xml.XmlStatementKind;

/**
 * Mapper 方法的字面量 SQL 注解模版（T-MapperAnnotationWrapperTemplate / D323 契约）。
 *
 * <p>场景：Mapper 接口方法形参是 MP Wrapper，方法上写了
 * {@code @Select("select c1, c2 from table1 t1 ${ew.customSqlSegment}")}；
 * 在 Service 里预览这个 wrapper 时，产物应当以注解 SQL 为骨架、wrapper 只负责提供 {@code ${ew.xxx}} 片段，
 * 而不是插件自己造一条 {@code select 实体全列 from 表}。</p>
 *
 * <p><b>本类只描述「骨架」，不含渲染逻辑</b>：
 * 生产方 psi 层 MapperAnnotationTemplateLocator（判定层车道）；
 * 消费方 ui 层的预览重渲染分支（接线层车道）。</p>
 *
 * @param sqlText       注解里的原始 SQL 文本（常量求值后、未做任何替换）
 * @param variable      占位变量名（{@code ${ew.customSqlSegment}} 里的 {@code ew}，取形参 @Param 名）
 * @param statementKind 注解类型决定的语句种类（@Select→SELECT / @Update→UPDATE / @Delete→DELETE / @Insert→INSERT）
 * @param methodName    被消费的 Mapper 方法名（面板 meta 行「类型依据」用）
 * @param methodLine    方法声明所在行（1-based；不可得时 0）
 */
public record MapperAnnotationTemplate(
        String sqlText,
        String variable,
        XmlStatementKind statementKind,
        String methodName,
        int methodLine
) {

    /** Kotlin 默认参数等价重载：{@code methodLine} 缺省 0。 */
    public MapperAnnotationTemplate(String sqlText, String variable, XmlStatementKind statementKind, String methodName) {
        this(sqlText, variable, statementKind, methodName, 0);
    }
}
