// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/ui/MybatisTypeAliasResolver.kt
// （object → final class + static；internal → package-private）
package cn.song.mybatisplus.visualizer.ui;

import cn.song.mybatisplus.visualizer.log.MapperNamespaceIndex;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.xml.XmlFile;
import com.intellij.psi.xml.XmlTag;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * T-ResultMapEntityResolve 缺口补齐 ③（2026-12-01）：MyBatis <b>type alias</b> 展开（别名 → 全限定名）。
 *
 * <h2>为什么单独一层</h2>
 *
 * <p>{@code <resultMap type="User">} / {@code type="string"} 里的值<b>不是类名</b>，而是 MyBatis 别名。原实现把它当类名
 * 直接交给 {@code MybatisXmlTargets.resolveClass} 的四条路线（FQN / import 表 / 同包 / 短名索引）——
 * 短名索引只能碰巧命中「别名 == 类简单名」的情形；{@code string} 这类<b>内建别名</b>永远命中不到（{@code string}
 * 不是任何 Java 类的简单名），于是主实体为 null、列名候选整片为空。</p>
 *
 * <h2>解析优先级（与 MyBatis {@code TypeAliasRegistry} 的语义对齐，成本从低到高）</h2>
 * <ol>
 * <li><b>内建别名表</b> {@link #BUILTIN_ALIASES}：{@code Configuration} 构造期 {@code typeAliasRegistry.registerAlias(...)}
 *   注册的那批（{@code string}/{@code int}/{@code long}/{@code map}/{@code list}/{@code decimal}/…）。纯常量查表，零 PSI 成本，
 *   覆盖 {@code <resultMap type="string">}、{@code <resultType="map">} 这类最常见写法。</li>
 * <li><b>项目内 mybatis-config 的 {@code <typeAlias alias="X" type="FQN"/>}</b>：走既有自定义索引
 *   {@link MapperNamespaceIndex#getConfigFiles}（{@code #config} 标记键，索引期摊平，<b>不新写文件扫描</b>），
 *   再按 PSI 精确匹配 {@code <configuration><typeAliases><typeAlias alias=…>}，取 {@code type} 的 FQN。</li>
 * <li><b>{@code <package name="…">} + {@code @Alias}</b>：<b>本轮不做</b>（见计划册 §五：要遍历包内全部类再逐个读注解，
 *   成本高、收益低，且真实工程里 {@code <typeAlias>} 显式声明占多数）。</li>
 * </ol>
 *
 * <h2>边界</h2>
 * <ul>
 * <li>值里已含 {@code .}（本来就是全限定名）→ 直接返回 null（调用方用原值，不做任何猜测）；</li>
 * <li>dumb 态 / 索引未就绪 / 任何异常 → null（调用方回落「按原值解析」，<b>不抛</b>）；</li>
 * <li>config 文件扫描有 {@link #CONFIG_FILE_CAP} 上限（大项目 config 再多也封顶）。</li>
 * </ul>
 *
 * <p>展开结果最终仍交给 {@code MybatisXmlTargets.resolveClass}——本层只做「别名 → 类名」这一步，不建第二套类解析。</p>
 */
public final class MybatisTypeAliasResolver {

    /** config 文件扫描上限（{@code <typeAlias>} 查找用；大项目封顶，不因 config 数量失控）。 */
    private static final int CONFIG_FILE_CAP = 20;

    /**
     * MyBatis {@code org.apache.ibatis.session.Configuration} 构造期注册的内建别名（键为小写，与官方一致）。
     *
     * <p>来源：{@code Configuration} 里连续的 {@code typeAliasRegistry.registerAlias("string", String.class)} 序列
     * （标量 10 个 + 数组 8 个不收 + 集合族 6 个）。数组别名（{@code string[]} 等）本轮不收——{@code <resultMap type>}
     * 里基本不出现，且收进来会让「带 {@code [} 的值」与 {@code resolveClass} 的 {@code substringBefore('[')} 口径打架。</p>
     */
    private static final Map<String, String> BUILTIN_ALIASES = createBuiltinAliases();

    private static Map<String, String> createBuiltinAliases() {
        Map<String, String> aliases = new LinkedHashMap<>();
        // 标量
        aliases.put("string", "java.lang.String");
        aliases.put("byte", "java.lang.Byte");
        aliases.put("long", "java.lang.Long");
        aliases.put("short", "java.lang.Short");
        aliases.put("int", "java.lang.Integer");
        aliases.put("integer", "java.lang.Integer");
        aliases.put("double", "java.lang.Double");
        aliases.put("float", "java.lang.Float");
        aliases.put("boolean", "java.lang.Boolean");
        aliases.put("date", "java.util.Date");
        aliases.put("decimal", "java.math.BigDecimal");
        aliases.put("bigdecimal", "java.math.BigDecimal");
        aliases.put("biginteger", "java.math.BigInteger");
        aliases.put("object", "java.lang.Object");
        // 集合族
        aliases.put("map", "java.util.Map");
        aliases.put("hashmap", "java.util.HashMap");
        aliases.put("list", "java.util.List");
        aliases.put("arraylist", "java.util.ArrayList");
        aliases.put("collection", "java.util.Collection");
        aliases.put("iterator", "java.util.Iterator");
        // JDBC（`<resultMap type="ResultSet">` 少见，但官方注册过，一行成本）
        aliases.put("resultset", "java.sql.ResultSet");
        return Map.copyOf(aliases);
    }

    private MybatisTypeAliasResolver() {
    }

    /**
     * 别名 → 全限定名；不是别名（已含 {@code .} / 内建表与项目 config 都查不到）→ null。
     *
     * @param project 当前项目（config 索引查询用；内建别名命中时可为 null）
     * @param alias   {@code <resultMap type>} 的原始值
     */
    public static @Nullable String expand(@Nullable Project project, String alias) {
        String name = alias.trim();
        if (name.isEmpty()) return null;
        // 已含 `.`：本来就是全限定名（或 `ns.id` 形态），不猜
        if (name.contains(".")) return null;
        String builtin = builtinFqn(name);
        if (builtin != null) return builtin;
        if (project == null) return null;
        // 索引查询在 dumb 态会抛 IndexNotReadyException；补全路径不允许抛穿，按「本次没有」降级
        boolean dumb;
        try {
            dumb = DumbService.isDumb(project);
        } catch (RuntimeException e) {
            dumb = false;
        }
        if (dumb) return null;
        try {
            return cn.song.mybatisplus.visualizer.util.ReadActionCompatKt.computeReadAction(() -> aliasFromConfig(project, name));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 内建别名查表（测试缝：可直接断言内建表覆盖，不必起 config fixture）。 */
    static @Nullable String builtinFqn(String alias) {
        return BUILTIN_ALIASES.get(alias.trim().toLowerCase());
    }

    /**
     * 项目内 mybatis-config 的 {@code <typeAlias alias=X type=FQN>} → FQN。
     *
     * <p>文件集合来自 {@link MapperNamespaceIndex#getConfigFiles}（{@code #config} 键：根 {@code <configuration>} 且含
     * {@code <properties>}/{@code <mappers>} 之一）——<b>沿用既有索引，不做文件扫描</b>。索引键偶有偏差只影响
     * 「查得到查不到」：PSI 侧仍校验根标签名与 {@code alias} 精确相等，不会给出错的 FQN。</p>
     */
    private static @Nullable String aliasFromConfig(Project project, String alias) {
        List<VirtualFile> files;
        try {
            files = MapperNamespaceIndex.getConfigFiles(project);
        } catch (RuntimeException e) {
            return null;
        }
        if (files.isEmpty()) return null;
        PsiManager psiManager = PsiManager.getInstance(project);
        for (VirtualFile vf : files.subList(0, Math.min(CONFIG_FILE_CAP, files.size()))) {
            if (!vf.isValid()) continue;
            if (!(psiManager.findFile(vf) instanceof XmlFile file)) continue;
            XmlTag root = file.getRootTag();
            if (root == null) continue;
            if (!"configuration".equals(root.getName())) continue;
            for (XmlTag container : root.findSubTags("typeAliases")) {
                for (XmlTag tag : container.findSubTags("typeAlias")) {
                    String aliasAttr = tag.getAttributeValue("alias");
                    if (aliasAttr == null || !aliasAttr.trim().equals(alias)) continue;
                    String type = tag.getAttributeValue("type");
                    if (type != null && !type.trim().isEmpty()) return type.trim();
                }
            }
        }
        return null;
    }
}
