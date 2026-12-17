// T-SyncK2JMaster182 自 master src/test/kotlin/cn/song/mybatisplus/visualizer/psi/InLiteralPreviewProbeTest.kt 移植
package cn.song.mybatisplus.visualizer.psi;

import cn.song.mybatisplus.visualizer.converter.QueryWrapperParser;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;
import cn.song.mybatisplus.visualizer.ui.SqlPreviewService;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.List;
import java.util.Set;
import static org.junit.Assert.assertNotNull;

/**
 * **读数探针**（不是守卫）：`in(col, 集合字面量)` 在「有没有泛型 × 经 mapper 还是经 service」四种形态下的
 * 端到端产物——`WrapperLocator` 定位结果、`QueryWrapperParser` 条件模型、`SqlPreviewService` 的
 * `sql` / `warning` / `unresolvedParams`。
 *
 * 为什么要它：FR-0051（D331）的两条缺陷**都不体现在单一层**——「值位集合字面量不展开」要看到
 * `conditions` 里的 `Placeholder` 才认得出来，「raw wrapper 无实体」要看到 `preview()==null` 且
 * `warning==null` 才认得出来。守卫只能断言「某条具体行为」，断言不了「这四种形态各自现在长什么样」，
 * 而后者是判断根因、以及后续优化（实体回推）有没有真的生效的依据。
 *
 * 用法：`./gradlew test --tests "…psi.InLiteralPreviewProbeTest" -i 2>&1 | grep '#####'`。
 * 每条读数以 `#####[夹具名]` 开头，便于跨版本 diff 前后对照。
 *
 * 断言口径：**刻意不加断言**。这是探针，红绿没有意义；行为约束在
 * `converter/InCollectionLiteralExpandGuardTest`（D331 T1）与 `ui/SqlPreviewService*`（T3）里。
 * 与 `xml/XmlPreviewParseCostProbeTest`（T-PreviewParseOnce 的读数探针）同一惯例。
 *
 * 已知基线（2026-12-11，master `b795a54ff` + D331 实施前）：
 *  - RAW / RAW+MAPPER / RAW+SERVICE：`table=null`，`preview=false`（`SqlPreviewService:384` 静默 return null）
 *  - GENERIC / GENERIC+MAPPER / GENERIC+SERVICE：`… WHERE Code IN (?)`，`params=["Arrays.asList(\"a\", \"b\")"]`
 *  - 两种泛型形态的 `conditions` 里 `In.values` 都是**单个 Placeholder**，条件行值框因此为空
 */
public class InLiteralPreviewProbeTest extends BasePlatformTestCase {

    /** 夹具 ①：raw wrapper + mapper 消费（无 BaseMapper 父链）。 */
    public void testRawMapper() {
        fixture(true, false, false);
        dump("RAW");
    }

    /** 夹具 ②：泛型 wrapper + mapper 消费（对照组）。 */
    public void testGenericMapper() {
        fixture(false, false, false);
        dump("GENERIC");
    }

    /** 夹具 ③：raw wrapper + mapper 消费 + `BaseMapper<T>` 父链（真实项目形态）。 */
    public void testRawMapperWithBase() {
        fixture(true, false, true);
        dump("RAW+MAPPER");
    }

    /** 夹具 ④：泛型 wrapper + `BaseMapper<T>` 父链（对照组）。 */
    public void testGenericMapperWithBase() {
        fixture(false, false, true);
        dump("GENERIC+MAPPER");
    }

    /** 夹具 ⑤：raw wrapper + `IService<T>` 服务链消费。 */
    public void testRawService() {
        fixture(true, true, false);
        dump("RAW+SERVICE");
    }

    /** 夹具 ⑥：泛型 wrapper + `IService<T>` 服务链消费（对照组）。 */
    public void testGenericService() {
        fixture(false, true, false);
        dump("GENERIC+SERVICE");
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private void fixture(boolean raw, boolean service, boolean baseMapper) {
        String decl = raw
                ? "QueryWrapper qw = new QueryWrapper();"
                : "QueryWrapper<User> qw = new QueryWrapper<>();";
        String consume = service ? "userService.list(qw);" : "mapper.selectList(qw);";
        // 服务链形态用自声明的最小 Wrapper/IService 桩，让 qualifier 泛型可解析（真实 MP 的 IService 同构）
        String serviceStubs = service
                ? """
                  interface Wrapper<T> {}
                  class QueryWrapper<T> implements Wrapper<T> {
                      public QueryWrapper<T> in(String column, java.util.Collection<?> values) { return this; }
                  }
                  interface IService<T> { java.util.List<T> list(Wrapper<T> wrapper); }
                  class UserService implements IService<User> {}
                  """
                : "";
        String mapperStubs = service
                ? ""
                : baseMapper
                        ? """
                          interface BaseMapper<T> { java.util.List<T> selectList(QueryWrapper<T> qw); }
                          interface UserMapper extends BaseMapper<User> {}
                          """
                        : """
                          interface UserMapper { java.util.List<User> selectList(QueryWrapper qw); }
                          """;
        // 服务链形态自带 QueryWrapper 桩，不能再 import 真实类（会与桩重名）
        String imports = service ? "" :
                "import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;";
        myFixture.configureByText("Demo.java", """
                %s
                import java.util.Arrays;

                public class Demo {
                    private UserMapper mapper;
                    private UserService userService;
                    public void query() {
                        %s
                        qw.in("Code", Arrays.asList("a", "b"));
                        %s
                    }
                    %s
                    %s
                    static class User { private String code; }
                }
                """.formatted(imports, decl, consume, mapperStubs, serviceStubs));
    }

    // ------------------------------------------------------------------
    // 读数
    // ------------------------------------------------------------------

    private void dump(String tag) {
        PsiElement anchor = consumerAnchor();
        LocatedWrapper located = WrapperLocator.locateWithTable(anchor);
        System.out.println("#####[" + tag + "] located=" + (located != null));
        if (located == null) {
            return;
        }
        TableInfo table = located.getTable();
        System.out.println("#####[" + tag + "] table="
                + (table == null ? "null" : table.getTableName()) + " entity="
                + (table == null ? "null" : table.getEntityClassName())
                + " resolutionFailed=" + located.entityResolutionFailed());
        System.out.println("#####[" + tag + "] calls="
                + located.getChain().getCalls().stream()
                        .map(c -> c.getMethodName()).toList());
        located.getChain().getCalls()
                .forEach(c -> System.out.println("#####[" + tag + "] call=" + c.getMethodName()
                        + " args=" + c.getArgs()));

        if (table != null) {
            SelectStatement parsed = new QueryWrapperParser(table).parse(located.getChain());
            System.out.println("#####[" + tag + "] conditions=" + parsed.getConditions());
            System.out.println("#####[" + tag + "] parserSql="
                    + oneLine(SqlGenerator.generate(parsed)));
        } else {
            System.out.println("#####[" + tag + "] NO TABLE");
        }

        cn.song.mybatisplus.visualizer.model.PreviewResult result =
                new SqlPreviewService(getProject()).preview(anchor);
        System.out.println("#####[" + tag + "] preview=" + (result != null));
        if (result == null) {
            return;
        }
        System.out.println("#####[" + tag + "] sql=" + oneLine(result.getSql()));
        System.out.println("#####[" + tag + "] warning=" + result.getWarning());
        System.out.println("#####[" + tag + "] params=" + result.getUnresolvedParams());
        System.out.println("#####[" + tag + "] paramTable=" + result.getParamTable());
    }

    /** 多行 SQL 压成一行，保证一条读数只占一行（grep 友好、跨版本 diff 友好）。 */
    private String oneLine(String sql) {
        return sql.replace("\n", " ⏎ ");
    }

    private PsiElement consumerAnchor() {
        PsiMethodCallExpression call =
                PsiTreeUtil.collectElementsOfType(myFixture.getFile(), PsiMethodCallExpression.class)
                        .stream()
                        .filter(c -> {
                            String name = c.getMethodExpression().getReferenceName();
                            return "selectList".equals(name) || "list".equals(name);
                        })
                        .findFirst()
                        .orElse(null);
        assertNotNull("测试文件缺少 selectList / list 消费调用", call);
        return call;
    }
}
