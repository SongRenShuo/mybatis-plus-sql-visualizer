package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D294：白名单放行但 converter <b>没实现</b>——{@code selectAll} 与 {@code fill(…, Class, …)}。
 *
 * <h2>为什么这是最严重一档</h2>
 *
 * <p>D278 建立白名单时的判据是「该系统家族里 converter 真有的处理实现」。但 {@code selectAll} 在两处
 * MPJ 白名单里（SILENT_MPJ_QUERY / SILENT_MPJ_LAMBDA_QUERY），注释写的理由是
 * 「selectAll 语义为『全列』，parser 落 else 正确」——<b>这个判断是错的</b>。
 *
 * <p>MPJ 官方源码实证（mybatis-plus-join-core-1.5.8-sources.jar）：
 * {@code selectAll(Class, String as)} 是「按<b>指定实体</b> + 别名前缀展开列」：双参形态根本不是无参的全列语义，
 * 而且第一个参标的是<b>哪个实体</b>，与主表无关。
 *
 * <h2>用户可感后果</h2>
 *
 * <table border="1">
 *   <tr><th>写法</th><th>MPJ 真实产出</th><th>我方现状（改前）</th></tr>
 *   <tr><td>{@code selectAll(Address.class, "a")}</td><td>{@code SELECT a.id, a.user_id, ...}（<b>关联表的列</b>）</td><td>{@code SELECT 主表全列}</td></tr>
 *   <tr><td>{@code selectAll(User.class, "u")}</td><td>{@code SELECT u.id, u.name, ...}（带 u. 前缀）</td><td>{@code SELECT 主表全列}（拿不到 u. 前缀）</td></tr>
 * </table>
 *
 * <p>SELECT 列表整段语义错，且<b>零提示</b>——D278 建的可见性机制对这类完全无效，因为名字在白名单里。
 *
 * <h2>本类的判据</h2>
 *
 * <ol>
 *   <li>{@code selectAll(Class, String)} 必须按指定实体的列 + 别名前缀展开（不是主表全列）；</li>
 *   <li>{@code selectAll(Class)} 单参形态用主表别名（MPJ 用 alias 字段，即 setAlias 的值）；</li>
 *   <li>无参 {@code selectAll()} 仍是全列（既有正确行为，回归护栏）。</li>
 * </ol>
 */
public class SelectAllCapabilityGapTest {

    private final TableInfo mainTable = new TableInfo(
            "UserEntity",
            "user_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("userName", "user_name")
            ));

    private final TableInfo addressTable = new TableInfo(
            "AddressEntity",
            "address_entity",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("userId", "user_id"),
                    new ColumnInfo("city", "city")
            ));

    private static WrapperArg.ValueArg lit(String v) {
        return new WrapperArg.ValueArg(new SqlValue.Literal(v));
    }

    /** {@code selectAll(AddressEntity.class, "a")}：首参实体引用 + 第二参别名字符串。 */
    private static WrapperCall selectAllCall(WrapperArg... args) {
        return new WrapperCall("selectAll", List.of(args));
    }

    private static WrapperChain mpjQueryChain(WrapperCall... calls) {
        return new WrapperChain(WrapperType.MPJ_QUERY, "UserEntity", List.of(calls));
    }

    private static WrapperChain mpjLambdaQueryChain(WrapperCall... calls) {
        return new WrapperChain(WrapperType.MPJ_LAMBDA_QUERY, "UserEntity", List.of(calls));
    }

    private static SelectStatement convertQuery(WrapperCall... calls) {
        return (SelectStatement) MpjQueryConverter.INSTANCE.convert(mpjQueryChain(calls), mainTable, null);
    }

    private static SelectStatement convertLambdaQuery(WrapperCall... calls) {
        return (SelectStatement) MpjLambdaQueryConverter.INSTANCE.convert(mpjLambdaQueryChain(calls), mainTable, null);
    }

    // ------------------------------------------------------------------
    // 判据 1：selectAll(Class, "as") —— 按指定实体展开，带别名前缀
    // ------------------------------------------------------------------
    @Test
    public void D294_string_selectAll带实体与别名_必须按该实体展开而不是主表全列() {
        SelectStatement statement = convertQuery(
                selectAllCall(new WrapperArg.EntityRefArg(addressTable), lit("a")));
        List<String> rendered = statement.getSelectColumns().stream()
                .map(ColumnRef::getQualifiedName).toList();
        assertEquals(
                "selectAll(AddressEntity.class, \"a\") 必须展开成关联表的 3 列（带 a. 前缀），实际=" + rendered,
                List.of("a.id", "a.user_id", "a.city"),
                rendered);
    }

    // ------------------------------------------------------------------
    // 判据 2：selectAll(Class) 单参 —— 用主表别名（MPJ alias 字段）
    // ------------------------------------------------------------------
    @Test
    public void D294_string_selectAll单参_用主表别名展开() {
        SelectStatement statement = convertQuery(
                selectAllCall(new WrapperArg.EntityRefArg(mainTable)));
        List<String> rendered = statement.getSelectColumns().stream()
                .map(ColumnRef::getQualifiedName).toList();
        assertEquals(
                "selectAll(UserEntity.class) 应展开主表列并带主表别名 t，实际=" + rendered,
                List.of("t.id", "t.user_name"),
                rendered);
    }

    // ------------------------------------------------------------------
    // 判据 3：无参 selectAll() 在 MPJ 里**不存在**（javap/sources 实证只有 1 参 / 2 参两个重载）
    //   → 遇到它只能是源码写错（或未来版本新增）。此时不该静默当全列，
    //     而应留痕让用户看到「这个调用没被还原」。
    // ------------------------------------------------------------------
    @Test
    public void D294_无参selectAll_MPJ无该重载_必须留痕而不是静默当全列() {
        SelectStatement statement = convertQuery(selectAllCall());
        assertTrue(
                "无参 selectAll() 在 MPJ 里没有该重载，无法还原实体 → 必须留痕，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("selectAll")));
    }

    // ------------------------------------------------------------------
    // 判据 4：MPJLambdaQueryWrapper 同样的 selectAll(Class, "as")
    // ------------------------------------------------------------------
    @Test
    public void D294_lambdaQuery_selectAll带实体与别名_同样按该实体展开() {
        SelectStatement statement = convertLambdaQuery(
                selectAllCall(new WrapperArg.EntityRefArg(addressTable), lit("a")));
        List<String> rendered = statement.getSelectColumns().stream()
                .map(ColumnRef::getQualifiedName).toList();
        assertEquals(
                "MPJLambdaQueryWrapper.selectAll(AddressEntity.class, \"a\") 同样必须展开成 a.* 列表，实际=" + rendered,
                List.of("a.id", "a.user_id", "a.city"),
                rendered);
    }

    // ==================================================================
    // 缺口 B：fill(SFunction, Class<X>, SFunction) —— 官方 3 参形态此前 return null
    // ==================================================================

    private static WrapperArg.ColumnArg colArg(String c) {
        return new WrapperArg.ColumnArg(new ColumnRef(c));
    }

    private static WrapperChain mpjLambdaChain(WrapperCall... calls) {
        return new WrapperChain(WrapperType.MPJ_LAMBDA, "UserEntity", List.of(calls));
    }

    @Test
    public void D294_fill带实体类字面量_必须产出FillClause而不是静默消失() {
        // fill(User::getDeptId, AddressEntity.class, AddressEntity::getUserId)
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(
                mpjLambdaChain(new WrapperCall("fill", List.of(
                        colArg("user_id"), new WrapperArg.EntityRefArg(addressTable), colArg("user_id")))),
                mainTable, null);
        List<cn.song.mybatisplus.visualizer.model.FillClause> fill = statement.getFillClauses();
        assertEquals(
                "fill(SFunction, Class<X>, SFunction) 是 MPJ 官方 3 参形态，必须产出 1 条 FillClause，实际=" + fill,
                1, fill == null ? 0 : fill.size());
        assertEquals("关联表应为 AddressEntity 的表名", "address_entity", fill.get(0).getChildTable().getTableName());
        assertEquals("IN 条件列取第 3 参", "user_id", fill.get(0).getTagField());
    }

    @Test
    public void D294_fill实体类无列时留痕而不是静默() {
        TableInfo emptyEntity = new TableInfo("EmptyEntity", "empty_entity", List.of());
        SelectStatement statement = (SelectStatement) MpjLambdaConverter.INSTANCE.convert(
                mpjLambdaChain(new WrapperCall("fill", List.of(
                        colArg("user_id"), new WrapperArg.EntityRefArg(emptyEntity), colArg("user_id")))),
                mainTable, null);
        assertTrue(
                "fill 实体无列时无法还原 → 必须留痕，实际=" + statement.getUnknownMethods(),
                statement.getUnknownMethods().stream().anyMatch(it -> it.startsWith("fill")));
    }
}
