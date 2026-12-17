// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/psi/jpa/EntityClassMetaChain.kt 移植
package cn.song.mybatisplus.visualizer.psi.jpa;

import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 实体<b>类级注解</b>的继承链读取入口（T-EntityInheritanceMatrix）。
 *
 * <h2>为什么需要</h2>
 *
 * 字段侧早已沿 {@code superClass} 链收集（{@link cn.song.mybatisplus.visualizer.psi.EntityFieldCollector}，
 * D254），而类级注解侧只读本类——两侧口径不一致，于是「父类写了 {@code @Table(name="WMS_INVENTORY")}、
 * 子类是空壳」这种最常见的分层写法会被解析成「按子类名推断表名」，与真库表名对不上，
 * 用户观感即「这个实体没被识别 / 字段丢了」（2026-12-02 外部报障）。
 *
 * <p>本对象把「类级注解沿链读」收敛成<b>唯一入口</b>：自子类向上找<b>最近一处声明</b>（nearest-wins，
 * 对齐 Java 覆盖直觉与 {@link JpaMetadataReader#findFlex} 的三轨查找），避免每个元数据项各写一遍
 * 遍历逻辑而再次分叉。</p>
 *
 * <h2>口径</h2>
 *
 * <ul>
 *   <li><b>链</b>：本类 → 直接父类 → …，止于 {@code java.lang.Object}；接口不纳入（Java {@code extends} 语义）；
 *       异常 PSI 的循环继承由 seen 集防御。</li>
 *   <li><b>nearest-wins</b>：同一注解父子都声明时取<b>子类</b>（最近的声明），父类声明只在该项于子类侧
 *       完全缺失时生效。</li>
 *   <li><b>父类不可解析</b>（链断在 {@code superClass == null}）：链在此终止，调用方需显式降级提示——
 *       {@code JpaEntityResolver} 据此生产 {@code TableInfo.degradations}（E5：不许静默丢列）。</li>
 *   <li>字段侧一行不改：本对象只服务类级元数据。</li>
 * </ul>
 *
 * <p>master object EntityClassMetaChain 的静态承载。</p>
 */
public final class EntityClassMetaChain {

    /** {@code java.lang.Object} 全限定名（链的终点，其上的注解与本插件语义无关）。 */
    private static final String OBJECT_FQN = "java.lang.Object";

    private EntityClassMetaChain() {
    }

    /**
     * 一处注解声明及其<b>声明类</b>（master data class Declared）。
     *
     * @param <T>            声明值类型
     * @param value          注解 PSI / 读出的值（属性读取用）
     * @param declaringClass 声明该注解的类（诊断/排障时回答「这条元数据是从哪一级读到的」）
     */
    public record Declared<T>(T value, PsiClass declaringClass) {
    }

    /**
     * 继承链（本类在前、祖先在后）。
     *
     * <p>与 {@link cn.song.mybatisplus.visualizer.psi.EntityFieldCollector} 的链方向刻意相反：字段侧要
     * 「父先子后」的输出顺序，类级注解侧要「最近声明优先」的查找顺序，两者各自直接可用。</p>
     */
    public static List<PsiClass> chain(PsiClass clazz) {
        List<PsiClass> result = new ArrayList<>(4);
        java.util.Set<PsiClass> seen = new HashSet<>();
        PsiClass current = clazz;
        while (current != null) {
            if (!seen.add(current)) break;
            result.add(current);
            PsiClass superClass;
            try {
                superClass = current.getSuperClass();
            } catch (Exception e) {
                break;
            }
            if (superClass == null) break;
            String superQualifiedName;
            try {
                superQualifiedName = superClass.getQualifiedName();
            } catch (Exception e) {
                break;
            }
            if (OBJECT_FQN.equals(superQualifiedName)) break;
            current = superClass;
        }
        return result;
    }

    /**
     * 沿链找<b>最近</b>一处声明了 {@code annotationFqn} 的类。
     *
     * @param annotationFqn 注解全限定名（jakarta 系会自动回落 javax 与短名轨，见
     *                      {@link JpaMetadataReader#findFlex}——与单类读取时同一查找口径，不引入第二套规则）
     * @return 注解 + 声明类；整条链都没有返回 null
     */
    public static Declared<PsiAnnotation> nearest(PsiClass clazz, String annotationFqn) {
        return nearestOf(clazz, type -> JpaMetadataReader.findFlex(type, annotationFqn));
    }

    /**
     * 沿链找最近一处<b>能读出非空结果</b>的类（{@code read} 是「单类内怎么读」的策略，由调用方定义）。
     *
     * <p>用于「一条元数据有多个候选注解/属性、优先级写在单类读取里」的项（表名即典型：同一类内
     * {@code name} → {@code value}、jakarta → relational → xbatis 五轨依次兜底）。把「类内优先级」与
     * 「沿链先后」两件事分开写：前者留在调用方的 {@code read} 里，后者只在本对象出现一次——
     * 两处各写一遍遍历正是 L129 那类「口径分叉」的温床。</p>
     */
    public static Declared<String> nearestValue(PsiClass clazz, Function<PsiClass, String> read) {
        return nearestOf(clazz, read);
    }

    /** 沿链查找的<b>唯一</b>实现（nearest 系列共用；顺序即「最近声明优先」）。 */
    private static <T> Declared<T> nearestOf(PsiClass clazz, Function<PsiClass, T> read) {
        for (PsiClass type : chain(clazz)) {
            T value;
            try {
                value = read.apply(type);
            } catch (Exception e) {
                continue;
            }
            if (value == null) continue;
            return new Declared<>(value, type);
        }
        return null;
    }

    /**
     * 沿链找最近一处 {@code annotationFqn} 声明并读其字符串属性（{@code attributes} 按序兜底，
     * 如 {@code @Where} 的 {@code clause} → {@code value}）。
     */
    public static Declared<String> nearestAttribute(PsiClass clazz, String annotationFqn, String... attributes) {
        Declared<PsiAnnotation> declared = nearest(clazz, annotationFqn);
        if (declared == null) return null;
        String text;
        try {
            text = JpaMetadataReader.attrString(declared.value(), attributes);
        } catch (Exception e) {
            return null;
        }
        if (text == null) return null;
        return new Declared<>(text, declared.declaringClass());
    }

    /** 沿链找最近一处 {@code annotationFqn} 声明并读其枚举属性末段（{@code GenerationType.IDENTITY} → {@code IDENTITY}）。 */
    public static Declared<String> nearestEnumText(PsiClass clazz, String annotationFqn, String attribute) {
        Declared<PsiAnnotation> declared = nearest(clazz, annotationFqn);
        if (declared == null) return null;
        String text;
        try {
            text = JpaMetadataReader.attrEnumText(declared.value(), attribute);
        } catch (Exception e) {
            return null;
        }
        if (text == null) return null;
        return new Declared<>(text, declared.declaringClass());
    }

    /**
     * 类级 {@code @AttributeOverride} 的<b>链合并</b>（最远祖先 → 最近子类，同名键子类覆盖父类）。
     *
     * <p>与 scalar 元数据的「nearest-wins」等价但形态不同：嵌入列覆写是 <b>map</b>，父类的若干条覆写
     * 与子类的若干条覆写通常针对不同嵌入路径，全丢父类那份会凭空丢覆写；故按「远→近」叠加，
     * 同名键（同一路径被父子各写一次）取子类。</p>
     */
    public static Map<String, String> classAttributeOverrides(PsiClass clazz) {
        try {
            Map<String, String> merged = new LinkedHashMap<>();
            List<PsiClass> chain = chain(clazz);
            for (int i = chain.size() - 1; i >= 0; i--) {
                merged.putAll(JpaMetadataReader.attributeOverrides(chain.get(i)));
            }
            return merged;
        } catch (Exception e) {
            return Map.of();
        }
    }

    /**
     * 沿链找<b>最近一处声明了该注解的类</b>，并返回该处声明的全部注解实例（repeatable 的
     * 「直接标注 + 容器注解」两形态由调用方自行展开）。
     *
     * <p>用于 {@code @SecondaryTable(s)} / {@code @PrimaryKeyJoinColumn(s)} 这类「同一处要么都写、要么都不写」的
     * 类级结构：父类写了一组、子类写了一组时取子类那组，不把两组合并成一张不存在的表结构。</p>
     */
    public static Declared<List<PsiAnnotation>> nearestDeclarations(PsiClass clazz, List<String> annotationFqns) {
        for (PsiClass type : chain(clazz)) {
            List<PsiAnnotation> annotations = new ArrayList<>();
            for (String fqn : annotationFqns) {
                PsiAnnotation found;
                try {
                    found = JpaMetadataReader.findFlex(type, fqn);
                } catch (Exception e) {
                    found = null;
                }
                if (found != null) annotations.add(found);
            }
            if (!annotations.isEmpty()) return new Declared<>(annotations, type);
        }
        return null;
    }

    /**
     * {@code @DiscriminatorValue} 的<b>判别值读取</b>（比通用 nearest 收紧一档）。
     *
     * <p>判别值是「每个实体类自己的值」（JPA 规范：未声明时取实体名），因此：</p>
     * <ul>
     *   <li>本类声明了 → 用本类的；</li>
     *   <li>本类<b>自己就是实体</b>（带 {@code @Entity}）却没声明 → 返回 null（让调用方按实体名兜底），
     *       <b>不</b>去继承父类的值（那会把父实体的判别值错安到子实体头上）；</li>
     *   <li>本类不是实体（空壳子类/普通子类，D-3：算作父实体的一部分）→ 沿链继承。</li>
     * </ul>
     */
    public static Declared<String> discriminatorValue(PsiClass clazz) {
        PsiAnnotation own;
        try {
            own = JpaMetadataReader.findFlex(clazz, JpaMetadataReader.FQN_DISCRIMINATOR_VALUE);
        } catch (Exception e) {
            own = null;
        }
        if (own != null) {
            String text;
            try {
                text = JpaMetadataReader.attrString(own, "value");
            } catch (Exception e) {
                text = null;
            }
            if (text != null) return new Declared<>(text, clazz);
            return null;
        }
        boolean isEntity;
        try {
            isEntity = JpaMetadataReader.findFlex(clazz, "jakarta.persistence.Entity") != null;
        } catch (Exception e) {
            isEntity = false;
        }
        if (isEntity) return null;
        List<PsiClass> chain = chain(clazz);
        for (int i = 1; i < chain.size(); i++) {
            PsiClass type = chain.get(i);
            PsiAnnotation annotation;
            try {
                annotation = JpaMetadataReader.findFlex(type, JpaMetadataReader.FQN_DISCRIMINATOR_VALUE);
            } catch (Exception e) {
                continue;
            }
            if (annotation == null) continue;
            String text;
            try {
                text = JpaMetadataReader.attrString(annotation, "value");
            } catch (Exception e) {
                continue;
            }
            if (text == null) continue;
            return new Declared<>(text, type);
        }
        return null;
    }

    /**
     * 父类<b>不可解析</b>时给出类名（E5 降级提示的来源）；可解析 / 无显式父类时返回 null。
     *
     * <p>两形态各一条取证路径（源码 PSI 与二进制 PSI 的结构不同，缺一条就会在另一形态上静默）：</p>
     * <ul>
     *   <li><b>源码</b>：显式 {@code extends} 子句的引用元素（{@code extendsList} 只有源码类才有）；</li>
     *   <li><b>二进制</b>（jar 里的类）：类文件 {@code superName} 落在 {@code superTypes} 里，父类缺 jar 时
     *       {@code superClass} 为 null 但 {@code superTypes} 仍带名字。</li>
     * </ul>
     */
    public static String unresolvedSuperClassName(PsiClass clazz) {
        try {
            boolean isInterface;
            try {
                isInterface = clazz.isInterface();
            } catch (Exception e) {
                isInterface = false;
            }
            if (isInterface) return null;
            try {
                if (clazz.getSuperClass() != null) return null;
            } catch (Exception e) {
                return null;
            }
            List<String> candidates = new ArrayList<>();
            try {
                if (clazz.getExtendsList() != null) {
                    for (var ref : clazz.getExtendsList().getReferenceElements()) {
                        candidates.add(ref.getCanonicalText());
                    }
                }
            } catch (Exception ignored) {
            }
            try {
                for (var superType : clazz.getSuperTypes()) {
                    candidates.add(superType.getCanonicalText());
                }
            } catch (Exception ignored) {
            }
            for (String candidate : candidates) {
                String name = candidate;
                int generic = name.indexOf('<');
                if (generic >= 0) name = name.substring(0, generic);
                name = name.trim();
                if (!name.isEmpty() && !OBJECT_FQN.equals(name) && !"Object".equals(name)) {
                    return name;
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
