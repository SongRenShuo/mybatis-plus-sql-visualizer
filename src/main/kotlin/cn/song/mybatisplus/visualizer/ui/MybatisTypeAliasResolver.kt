package cn.song.mybatisplus.visualizer.ui

import cn.song.mybatisplus.visualizer.log.MapperNamespaceIndex
import cn.song.mybatisplus.visualizer.util.computeReadAction
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiManager
import com.intellij.psi.xml.XmlFile

/**
 * T-ResultMapEntityResolve 缺口补齐 ③（2026-12-01）：MyBatis **type alias** 展开（别名 → 全限定名）。
 *
 * ## 为什么单独一层
 *
 * `<resultMap type="User">` / `type="string"` 里的值**不是类名**，而是 MyBatis 别名。原实现把它当类名
 * 直接交给 `MybatisXmlTargets.resolveClass` 的四条路线（FQN / import 表 / 同包 / 短名索引）——
 * 短名索引只能碰巧命中「别名 == 类简单名」的情形；`string` 这类**内建别名**永远命中不到（`string`
 * 不是任何 Java 类的简单名），于是主实体为 null、列名候选整片为空。
 *
 * ## 解析优先级（与 MyBatis `TypeAliasRegistry` 的语义对齐，成本从低到高）
 *
 *  1. **内建别名表** [BUILTIN_ALIASES]：`Configuration` 构造期 `typeAliasRegistry.registerAlias(...)`
 *     注册的那批（`string`/`int`/`long`/`map`/`list`/`decimal`/…）。纯常量查表，零 PSI 成本，
 *     覆盖 `<resultMap type="string">`、`<resultType="map">` 这类最常见写法。
 *  2. **项目内 mybatis-config 的 `<typeAlias alias="X" type="FQN"/>`**：走既有自定义索引
 *     [MapperNamespaceIndex.getConfigFiles]（`#config` 标记键，索引期摊平，**不新写文件扫描**），
 *     再按 PSI 精确匹配 `<configuration><typeAliases><typeAlias alias=…>`，取 `type` 的 FQN。
 *  3. **`<package name="…">` + `@Alias`**：**本轮不做**（见计划册 §五：要遍历包内全部类再逐个读注解，
 *     成本高、收益低，且真实工程里 `<typeAlias>` 显式声明占多数）。
 *
 * ## 边界
 *
 *  - 值里已含 `.`（本来就是全限定名）→ 直接返回 null（调用方用原值，不做任何猜测）；
 *  - dumb 态 / 索引未就绪 / 任何异常 → null（调用方回落「按原值解析」，**不抛**）；
 *  - config 文件扫描有 [CONFIG_FILE_CAP] 上限（大项目 config 再多也封顶）。
 *
 * 展开结果最终仍交给 `MybatisXmlTargets.resolveClass`——本层只做「别名 → 类名」这一步，不建第二套类解析。
 */
object MybatisTypeAliasResolver {

    /** config 文件扫描上限（`<typeAlias>` 查找用；大项目封顶，不因 config 数量失控）。 */
    private const val CONFIG_FILE_CAP = 20

    /**
     * MyBatis `org.apache.ibatis.session.Configuration` 构造期注册的内建别名（键为小写，与官方一致）。
     *
     * 来源：`Configuration` 里连续的 `typeAliasRegistry.registerAlias("string", String.class)` 序列
     * （标量 10 个 + 数组 8 个不收 + 集合族 6 个）。数组别名（`string[]` 等）本轮不收——`<resultMap type>`
     * 里基本不出现，且收进来会让「带 `[` 的值」与 `resolveClass` 的 `substringBefore('[')` 口径打架。
     */
    private val BUILTIN_ALIASES: Map<String, String> = mapOf(
        // 标量
        "string" to "java.lang.String",
        "byte" to "java.lang.Byte",
        "long" to "java.lang.Long",
        "short" to "java.lang.Short",
        "int" to "java.lang.Integer",
        "integer" to "java.lang.Integer",
        "double" to "java.lang.Double",
        "float" to "java.lang.Float",
        "boolean" to "java.lang.Boolean",
        "date" to "java.util.Date",
        "decimal" to "java.math.BigDecimal",
        "bigdecimal" to "java.math.BigDecimal",
        "biginteger" to "java.math.BigInteger",
        "object" to "java.lang.Object",
        // 集合族
        "map" to "java.util.Map",
        "hashmap" to "java.util.HashMap",
        "list" to "java.util.List",
        "arraylist" to "java.util.ArrayList",
        "collection" to "java.util.Collection",
        "iterator" to "java.util.Iterator",
        // JDBC（`<resultMap type="ResultSet">` 少见，但官方注册过，一行成本）
        "resultset" to "java.sql.ResultSet",
    )

    /**
     * 别名 → 全限定名；不是别名（已含 `.` / 内建表与项目 config 都查不到）→ null。
     *
     * @param project 当前项目（config 索引查询用；内建别名命中时可为 null）
     * @param alias   `<resultMap type>` 的原始值
     */
    fun expand(project: Project?, alias: String): String? {
        val name = alias.trim()
        if (name.isEmpty()) return null
        // 已含 `.`：本来就是全限定名（或 `ns.id` 形态），不猜
        if (name.contains('.')) return null
        builtinFqn(name)?.let { return it }
        val proj = project ?: return null
        // 索引查询在 dumb 态会抛 IndexNotReadyException；补全路径不允许抛穿，按「本次没有」降级
        if (runCatching { DumbService.isDumb(proj) }.getOrDefault(false)) return null
        return runCatching { computeReadAction<String?, RuntimeException> { aliasFromConfig(proj, name) } }
            .getOrNull()
    }

    /** 内建别名查表（测试缝：可直接断言内建表覆盖，不必起 config fixture）。 */
    internal fun builtinFqn(alias: String): String? = BUILTIN_ALIASES[alias.trim().lowercase()]

    /**
     * 项目内 mybatis-config 的 `<typeAlias alias=X type=FQN>` → FQN。
     *
     * 文件集合来自 [MapperNamespaceIndex.getConfigFiles]（`#config` 键：根 `<configuration>` 且含
     * `<properties>`/`<mappers>` 之一）——**沿用既有索引，不做文件扫描**。索引键偶有偏差只影响
     * 「查得到查不到」：PSI 侧仍校验根标签名与 `alias` 精确相等，不会给出错的 FQN。
     */
    private fun aliasFromConfig(project: Project, alias: String): String? {
        val files = runCatching { MapperNamespaceIndex.getConfigFiles(project) }.getOrElse { return null }
        if (files.isEmpty()) return null
        val psiManager = PsiManager.getInstance(project)
        for (vf in files.take(CONFIG_FILE_CAP)) {
            if (!vf.isValid) continue
            val file = psiManager.findFile(vf) as? XmlFile ?: continue
            val root = file.rootTag ?: continue
            if (root.name != "configuration") continue
            for (container in root.findSubTags("typeAliases")) {
                for (tag in container.findSubTags("typeAlias")) {
                    if (tag.getAttributeValue("alias")?.trim() != alias) continue
                    tag.getAttributeValue("type")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
                }
            }
        }
        return null
    }
}
