package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.SqlValue
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperArg
import cn.song.mybatisplus.visualizer.model.WrapperCall
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import com.intellij.openapi.project.Project

/**
 * DeleteJoinWrapper 转换器（T-M21-08，MPJ 官方联表删除，1.4.5+，原 P3-01 提前）：
 * `DELETE t,t1 FROM user t LEFT JOIN address t1 ON (t1.user_id = t.id) WHERE (t.id = ?)`
 * （对照 MPJ 官方输出结构）。
 *
 * 删除目标控制（MPJ 官方 API）：
 *  - `delete(Class...)/delete(String...)` → 删除目标表别名列表：Class 实参 → 类名首字母小写别名
 *    （主表实体类 → 主别名，如 `delete(UserEntity.class)` → "t"；关联表类 → 其 join 别名）；
 *    String 实参 → 原样（如 "t1"）
 *  - `deleteAll()` → 主别名 + 全部 join 别名
 *  - 无 delete 调用 → 默认仅主别名（`DELETE t FROM ...`）
 *
 * 已知简化（KDoc 标注）：
 *  - **全逻辑删除表自动转 UPDATE SET del=1**（MPJ 官方对 @TableLogic 表的删除改写）不在本任务
 *    范围（文档化边界，见 docs 开发计划 T-M21-08）；语句仍按 DELETE 渲染；
 *  - 关联表别名与 UpdateJoinConverter 一致：[MpjJoinSupport.parseJoin] 核心 ON 形态
 *    （三参 / 四参带别名 / on(col1,col2) / lambda ON / 字符串 SQL join）。
 */
object DeleteJoinConverter : WrapperConverter {

    /** MPJ 主表别名默认值（setAlias / 构造别名未指定时）。 */
    private const val MAIN_ALIAS_DEFAULT = "t"

    override val supportedTypes: Set<WrapperType> = setOf(WrapperType.DELETE_JOIN)

    override fun convert(chain: WrapperChain, table: TableInfo, project: Project?): SqlStatement {
        // 主表别名：构造别名 > setAlias("x") 方法（官方 API）> 默认 t
        val mainAlias = chain.constructorAlias
            ?: chain.calls.firstOrNull { it.methodName == SET_ALIAS }
                ?.args?.firstOrNull()?.asValue()?.let { (it as? SqlValue.Literal)?.unquoted }
            ?: MAIN_ALIAS_DEFAULT

        // 联表子句（渲染于 FROM 之后、WHERE 之前；deleteAll 的目标列表依赖 join 别名）
        // T-FS-04：project 透传至类名兜底推断
        // D285：解析失败的 join 不能静默消失（少一张表 = 笛卡尔积，DELETE 命中的行集合完全不可预期）
        val joinFailures = mutableListOf<String>()
        val joinCalls = chain.calls.filter { it.methodName in MpjJoinSupport.JOIN_METHODS }
        // D311：全链 join 序号一次分配——deleteAll/delete(Class) 的目标别名必须与 FROM 侧同一份
        val joinAliases = assignMpjJoinAliases(joinCalls)
        val joins = joinCalls
            .mapNotNull { call ->
                if (isSkippedByConditionFlag(call)) return@mapNotNull null
                MpjJoinSupport.parseJoin(call, mainAlias, project, joinAliases) ?: run {
                    joinFailures += callSummaryLabel(call)
                    null
                }
            }

        // 删除目标表（delete/deleteAll 控制删除哪些表）
        val deleteTargets = parseDeleteTargets(chain, table, mainAlias, joins, joinAliases)

        // 条件部分：剔除 join/setAlias/delete 后复用 Query 解析（columnPrefix=主别名注入）
        val conditionCalls = chain.calls.filterNot {
            it.methodName in MpjJoinSupport.JOIN_METHODS || it.methodName == SET_ALIAS
                || it.methodName == DELETE || it.methodName == DELETE_ALL
        }
        val parsed = QueryWrapperParser(table, mainAlias)
            .parse(WrapperChain(chain.wrapperType, chain.entityClass, conditionCalls))
        val conditions = parsed.conditions

        // D297：非 limit 尾缀（`last("AND version = 1")`）透传——MP 的 DELETE 模板同样拼
        // LAST_SQL_SEGMENT（AbstractMethod.java:249）。尾缀既然渲染出来了，解析期那条
        // 「last 无法解析」的红字是假警报，滤掉（joinFailures 的归因保留）。
        val tail = rawTailFragment(chain)

        return DeleteStatement(
            table, conditions, deleteTargets, tableAlias = mainAlias, joins = joins,
            // D287 同族：`last("LIMIT n")` 的解析产物同样必须带出——与 [LambdaDeleteConverter]
            // 同一缺陷形态（解析成功却被整段丢弃，预览产出无 LIMIT 的联表 DELETE）。
            limit = parsed.limit,
            rawTail = tail?.text,
            rawTailParams = tail?.params.orEmpty(),
            // D278 缺口 C：未识别方法名随之带出（联表 DELETE 少条件同样静默产错 SQL）
            // D285：join 解析失败也进同一池（少一张表的 DELETE 命中行数完全不可预期）
            unknownMethods = if (tail != null) {
                // D299 粒度升级后标签形如 `last(AND flag = 1)`——判据统一走 [isRawTailLabel]
                parsed.unknownMethods.filterNot { isRawTailLabel(it) } + joinFailures
            } else {
                parsed.unknownMethods + joinFailures
            },
        )
    }

    /**
     * 解析删除目标表别名列表（T-M21-08）：
     *  - `delete(Class... classes)`：Class 实参 → 类名首字母小写别名；主表实体类 → 主别名
     *    （`delete(UserEntity.class)` 语义为删除主表行，其 SQL 别名是主别名 "t"，非 "userEntity"）；
     *  - `delete(String... tables)`：字符串实参 → 原样（表别名，如 "t1"）；
     *  - `deleteAll()`：主别名 + 全部 join 别名；
     *  - 无 delete 调用 → 默认主别名。
     * 多调用 / 重复目标去重（distinct 保序）。
     */
    private fun parseDeleteTargets(
        chain: WrapperChain,
        table: TableInfo,
        mainAlias: String,
        joins: List<cn.song.mybatisplus.visualizer.model.JoinClause>,
        aliases: MpjJoinAliases? = null,
    ): List<String> {
        val deleteCalls = chain.calls.filter { it.methodName == DELETE || it.methodName == DELETE_ALL }
        if (deleteCalls.isEmpty()) return listOf(mainAlias)

        val targets = mutableListOf<String>()
        for (call in deleteCalls) {
            if (call.methodName == DELETE_ALL) {
                targets += mainAlias
                targets += joins.map { it.alias }
                continue
            }
            for (arg in call.args) {
                val literal = (arg.asValue() as? SqlValue.Literal) ?: continue
                // Class 实参（`UserEntity.class`，raw 无引号）与 String 实参（`"t1"`，raw 带引号）区分：
                // psi 层字符串字面量 raw 带单引号（见 SqlValue.Literal KDoc），类字面量 raw 为裸类名
                val isClass = !literal.raw.startsWith("'") && !literal.raw.startsWith("\"")
                val name = if (isClass) literal.raw.removeSuffix(".class").trim() else literal.unquoted
                if (name.isEmpty()) continue
                targets += if (isClass) {
                    if (name == table.entityClassName || name == chain.entityClass) {
                        mainAlias
                    } else {
                        // D311：关联表类 → 它在链上的真实 join 别名（显式别名或 t+序号），
                        // 与 FROM 侧同一份；查不到才回落类名（无 join 上下文时无别名可对）
                        aliases?.classToAlias?.get(name)
                            ?: aliases?.classToAlias?.get(name.substringAfterLast('.'))
                            ?: name.replaceFirstChar { it.lowercaseChar() }
                    }
                } else {
                    name
                }
            }
        }
        return targets.distinct()
    }

    private const val SET_ALIAS = "setAlias"
    private const val DELETE = "delete"
    private const val DELETE_ALL = "deleteAll"
}
