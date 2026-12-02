package cn.song.mybatisplus.visualizer.psi.jpa

import com.intellij.psi.PsiAnnotation
import com.intellij.psi.PsiClass

/**
 * 实体**类级注解**的继承链读取入口（T-EntityInheritanceMatrix）。
 *
 * ## 为什么需要
 *
 * 字段侧早已沿 `superClass` 链收集（[cn.song.mybatisplus.visualizer.psi.EntityFieldCollector]，
 * D254），而类级注解侧只读本类——两侧口径不一致，于是「父类写了 `@Table(name="WMS_INVENTORY")`、
 * 子类是空壳」这种最常见的分层写法会被解析成「按子类名推断表名」，与真库表名对不上，
 * 用户观感即「这个实体没被识别 / 字段丢了」（2026-12-02 外部报障）。
 *
 * 本对象把「类级注解沿链读」收敛成**唯一入口**：自子类向上找**最近一处声明**（nearest-wins，
 * 对齐 Java 覆盖直觉与 [JpaMetadataReader.findFlex] 的三轨查找），避免每个元数据项各写一遍
 * 遍历逻辑而再次分叉。
 *
 * ## 口径
 *
 *  - **链**：本类 → 直接父类 → …，止于 `java.lang.Object`；接口不纳入（Java `extends` 语义）；
 *    异常 PSI 的循环继承由 seen 集防御。
 *  - **nearest-wins**：同一注解父子都声明时取**子类**（最近的声明），父类声明只在该项于子类侧
 *    完全缺失时生效。
 *  - **父类不可解析**（链断在 `superClass == null`）：链在此终止，调用方需显式降级提示——
 *    `JpaEntityResolver` 据此生产 `TableInfo.degradations`（E5：不许静默丢列）。
 *  - 字段侧一行不改：本对象只服务类级元数据。
 */
object EntityClassMetaChain {

    /** `java.lang.Object` 全限定名（链的终点，其上的注解与本插件语义无关）。 */
    private const val OBJECT_FQN = "java.lang.Object"

    /**
     * 一处注解声明及其**声明类**。
     *
     * @param value          注解 PSI（属性读取用）
     * @param declaringClass 声明该注解的类（诊断/排障时回答「这条元数据是从哪一级读到的」）
     */
    data class Declared<out T>(val value: T, val declaringClass: PsiClass)

    /**
     * 继承链（本类在前、祖先在后）。
     *
     * 与 [cn.song.mybatisplus.visualizer.psi.EntityFieldCollector] 的链方向刻意相反：字段侧要
     * 「父先子后」的输出顺序，类级注解侧要「最近声明优先」的查找顺序，两者各自直接可用。
     */
    fun chain(clazz: PsiClass): List<PsiClass> {
        val result = ArrayList<PsiClass>(4)
        val seen = HashSet<PsiClass>()
        var current: PsiClass? = clazz
        while (current != null) {
            if (!seen.add(current)) break
            result += current
            val superClass = runCatching { current.superClass }.getOrNull() ?: break
            if (runCatching { superClass.qualifiedName }.getOrNull() == OBJECT_FQN) break
            current = superClass
        }
        return result
    }

    /**
     * 沿链找**最近**一处声明了 [annotationFqn] 的类。
     *
     * @param annotationFqn 注解全限定名（jakarta 系会自动回落 javax 与短名轨，见
     *   [JpaMetadataReader.findFlex]——与单类读取时同一查找口径，不引入第二套规则）
     * @return 注解 + 声明类；整条链都没有返回 null
     */
    fun nearest(clazz: PsiClass, annotationFqn: String): Declared<PsiAnnotation>? =
        nearestOf(clazz) { JpaMetadataReader.findFlex(it, annotationFqn) }

    /**
     * 沿链找最近一处**能读出非空结果**的类（[read] 是「单类内怎么读」的策略，由调用方定义）。
     *
     * 用于「一条元数据有多个候选注解/属性、优先级写在单类读取里」的项（表名即典型：同一类内
     * `name` → `value`、jakarta → relational → xbatis 五轨依次兜底）。把「类内优先级」与
     * 「沿链先后」两件事分开写：前者留在调用方的 [read] 里，后者只在本对象出现一次——
     * 两处各写一遍遍历正是 L129 那类「口径分叉」的温床。
     */
    fun nearestValue(clazz: PsiClass, read: (PsiClass) -> String?): Declared<String>? =
        nearestOf(clazz) { read(it) }

    /** 沿链查找的**唯一**实现（nearest 系列共用；顺序即「最近声明优先」）。 */
    private fun <T> nearestOf(clazz: PsiClass, read: (PsiClass) -> T?): Declared<T>? {
        for (type in chain(clazz)) {
            val value = runCatching { read(type) }.getOrNull() ?: continue
            return Declared(value, type)
        }
        return null
    }

    /**
     * 沿链找最近一处 [annotationFqn] 声明并读其字符串属性（[attributes] 按序兜底，
     * 如 `@Where` 的 `clause` → `value`）。
     */
    fun nearestAttribute(clazz: PsiClass, annotationFqn: String, vararg attributes: String): Declared<String>? {
        val declared = nearest(clazz, annotationFqn) ?: return null
        val text = runCatching { JpaMetadataReader.attrString(declared.value, *attributes) }.getOrNull() ?: return null
        return Declared(text, declared.declaringClass)
    }

    /** 沿链找最近一处 [annotationFqn] 声明并读其枚举属性末段（`GenerationType.IDENTITY` → `IDENTITY`）。 */
    fun nearestEnumText(clazz: PsiClass, annotationFqn: String, attribute: String): Declared<String>? {
        val declared = nearest(clazz, annotationFqn) ?: return null
        val text = runCatching { JpaMetadataReader.attrEnumText(declared.value, attribute) }.getOrNull() ?: return null
        return Declared(text, declared.declaringClass)
    }

    /**
     * 类级 `@AttributeOverride` 的**链合并**（最远祖先 → 最近子类，同名键子类覆盖父类）。
     *
     * 与 scalar 元数据的「nearest-wins」等价但形态不同：嵌入列覆写是 **map**，父类的若干条覆写
     * 与子类的若干条覆写通常针对不同嵌入路径，全丢父类那份会凭空丢覆写；故按「远→近」叠加，
     * 同名键（同一路径被父子各写一次）取子类。
     */
    fun classAttributeOverrides(clazz: PsiClass): Map<String, String> = runCatching {
        val merged = linkedMapOf<String, String>()
        for (type in chain(clazz).asReversed()) {
            merged.putAll(JpaMetadataReader.attributeOverrides(type))
        }
        merged
    }.getOrDefault(emptyMap())

    /**
     * 沿链找**最近一处声明了该注解的类**，并返回该处声明的全部注解实例（repeatable 的
     * 「直接标注 + 容器注解」两形态由调用方自行展开）。
     *
     * 用于 `@SecondaryTable(s)` / `@PrimaryKeyJoinColumn(s)` 这类「同一处要么都写、要么都不写」的
     * 类级结构：父类写了一组、子类写了一组时取子类那组，不把两组合并成一张不存在的表结构。
     */
    fun nearestDeclarations(clazz: PsiClass, annotationFqns: List<String>): Declared<List<PsiAnnotation>>? {
        for (type in chain(clazz)) {
            val annotations = annotationFqns.mapNotNull { fqn ->
                runCatching { JpaMetadataReader.findFlex(type, fqn) }.getOrNull()
            }
            if (annotations.isNotEmpty()) return Declared(annotations, type)
        }
        return null
    }

    /**
     * `@DiscriminatorValue` 的**判别值读取**（比通用 nearest 收紧一档）。
     *
     * 判别值是「每个实体类自己的值」（JPA 规范：未声明时取实体名），因此：
     *  - 本类声明了 → 用本类的；
     *  - 本类**自己就是实体**（带 `@Entity`）却没声明 → 返回 null（让调用方按实体名兜底），
     *    **不**去继承父类的值（那会把父实体的判别值错安到子实体头上）；
     *  - 本类不是实体（空壳子类/普通子类，D-3：算作父实体的一部分）→ 沿链继承。
     */
    fun discriminatorValue(clazz: PsiClass): Declared<String>? {
        val own = runCatching { JpaMetadataReader.findFlex(clazz, JpaMetadataReader.FQN_DISCRIMINATOR_VALUE) }
            .getOrNull()
        if (own != null) {
            val text = runCatching { JpaMetadataReader.attrString(own, "value") }.getOrNull()
            return text?.let { Declared(it, clazz) }
        }
        val isEntity = runCatching { JpaMetadataReader.findFlex(clazz, JpaMetadataReader.FQN_ENTITY) }.getOrNull() != null
        if (isEntity) return null
        val chain = chain(clazz).drop(1)
        for (type in chain) {
            val annotation = runCatching {
                JpaMetadataReader.findFlex(type, JpaMetadataReader.FQN_DISCRIMINATOR_VALUE)
            }.getOrNull() ?: continue
            val text = runCatching { JpaMetadataReader.attrString(annotation, "value") }.getOrNull() ?: continue
            return Declared(text, type)
        }
        return null
    }

    /**
     * 父类**不可解析**时给出类名（E5 降级提示的来源）；可解析 / 无显式父类时返回 null。
     *
     * 两形态各一条取证路径（源码 PSI 与二进制 PSI 的结构不同，缺一条就会在另一形态上静默）：
     *  - **源码**：显式 `extends` 子句的引用元素（`extendsList` 只有源码类才有）；
     *  - **二进制**（jar 里的类）：类文件 `superName` 落在 `superTypes` 里，父类缺 jar 时
     *    `superClass` 为 null 但 `superTypes` 仍带名字。
     */
    fun unresolvedSuperClassName(clazz: PsiClass): String? = runCatching {
        if (runCatching { clazz.isInterface }.getOrDefault(false)) return null
        if (runCatching { clazz.superClass }.getOrNull() != null) return null
        val candidates = buildList {
            runCatching { clazz.extendsList?.referenceElements?.forEach { add(it.canonicalText) } }
            runCatching { clazz.superTypes.forEach { add(it.canonicalText) } }
        }
        candidates.asSequence()
            .map { it.substringBefore('<').trim() }
            .firstOrNull { it.isNotEmpty() && it != OBJECT_FQN && it != "Object" }
    }.getOrNull()
}
