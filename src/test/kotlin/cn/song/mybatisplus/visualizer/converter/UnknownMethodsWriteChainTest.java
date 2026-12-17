package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ColumnRef;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.UpdateStatement;
import cn.song.mybatisplus.visualizer.model.WrapperArg;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.sql.SqlGenerator;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * D278 缺口 C：{@code unknownMethods} 上提到 SqlStatement 基类后，UPDATE / DELETE 全族都要能带出
 * 未识别的链方法名——此前只有 SELECT 有该字段，写族少一条 WHERE 时完全静默。
 *
 * <p>这里锁定两件事：
 * <ol>
 *   <li>四个写族 converter（LambdaUpdate / UpdateJoin / LambdaDelete / DeleteJoin）把解析器的
 *       未识别方法名接进语句模型（model 层可见性）；</li>
 *   <li>{@code SqlPreviewService.buildWarning} 对写族也产出红字（产物级可见性，不只是字段非空）。</li>
 * </ol>
 */
public class UnknownMethodsWriteChainTest {

    private final TableInfo table = new TableInfo(
            "DeviceInfoEntity",
            "car_device_info",
            List.of(
                    new ColumnInfo("id", "id", true),
                    new ColumnInfo("status", "status")
            ));

    private static WrapperCall eqCall(String column, String value) {
        return new WrapperCall("eq", List.of(
                new WrapperArg.ColumnArg(new ColumnRef(column)),
                new WrapperArg.ValueArg(new SqlValue.Literal(value))));
    }

    /** 自研 wrapper 的语义化链方法（收集层能过、解析层不认）。 */
    private static WrapperCall customFilterCall() {
        return new WrapperCall("someCustomFilter", List.of(new WrapperArg.ValueArg(new SqlValue.Literal("x"))));
    }

    private static WrapperCall setCall(String column, String value) {
        return new WrapperCall("set", List.of(
                new WrapperArg.ColumnArg(new ColumnRef(column)),
                new WrapperArg.ValueArg(new SqlValue.Literal(value))));
    }

    // ------------------------------------------------------------------
    // model 层：四个写族 converter 都带出未识别方法名
    // ------------------------------------------------------------------

    @Test
    public void 缺口C_LambdaUpdate未识别方法带出() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_UPDATE, "DeviceInfoEntity",
                List.of(setCall("status", "1"), eqCall("id", "1"), customFilterCall()));
        SqlStatement statement = LambdaUpdateConverter.INSTANCE.convert(chain, table);
        assertTrue("应是 UpdateStatement", statement instanceof UpdateStatement);
        assertEquals(
                "未识别的 someCustomFilter 必须随 UPDATE 带出",
                List.of("someCustomFilter(x)"),
                statement.getUnknownMethods());
    }

    @Test
    public void 缺口C_UpdateJoin未识别方法带出() {
        WrapperChain chain = new WrapperChain(
                WrapperType.UPDATE_JOIN, "DeviceInfoEntity",
                List.of(setCall("status", "1"), eqCall("id", "1"), customFilterCall()));
        SqlStatement statement = UpdateJoinConverter.INSTANCE.convert(chain, table);
        assertEquals(
                "联表 UPDATE 同样要带出未识别方法",
                List.of("someCustomFilter(x)"),
                statement.getUnknownMethods());
    }

    @Test
    public void 缺口C_LambdaDelete未识别方法带出() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_DELETE, "DeviceInfoEntity",
                List.of(eqCall("id", "1"), customFilterCall()));
        SqlStatement statement = LambdaDeleteConverter.INSTANCE.convert(chain, table);
        assertTrue("应是 DeleteStatement", statement instanceof DeleteStatement);
        assertEquals(
                "未识别的 someCustomFilter 必须随 DELETE 带出",
                List.of("someCustomFilter(x)"),
                statement.getUnknownMethods());
    }

    @Test
    public void 缺口C_DeleteJoin未识别方法带出() {
        WrapperChain chain = new WrapperChain(
                WrapperType.DELETE_JOIN, "DeviceInfoEntity",
                List.of(eqCall("id", "1"), customFilterCall()));
        SqlStatement statement = DeleteJoinConverter.INSTANCE.convert(chain, table);
        assertEquals(
                "联表 DELETE 同样要带出未识别方法",
                List.of("someCustomFilter(x)"),
                statement.getUnknownMethods());
    }

    /** 全部识别时写族清单为空（避免把正常预览变成告警）。 */
    @Test
    public void 缺口C_写族全部识别时清单为空() {
        WrapperChain updateChain = new WrapperChain(
                WrapperType.LAMBDA_UPDATE, "DeviceInfoEntity",
                List.of(setCall("status", "1"), eqCall("id", "1")));
        assertEquals(List.of(), LambdaUpdateConverter.INSTANCE.convert(updateChain, table).getUnknownMethods());

        WrapperChain deleteChain = new WrapperChain(
                WrapperType.LAMBDA_DELETE, "DeviceInfoEntity", List.of(eqCall("id", "1")));
        assertEquals(List.of(), LambdaDeleteConverter.INSTANCE.convert(deleteChain, table).getUnknownMethods());
    }

    // ------------------------------------------------------------------
    // 产物级：写族语句模型确实少了条件（渲染语义未变，只是现在留了痕）
    // ------------------------------------------------------------------
    // 「面板红字」的端到端断言见 ui 包 UnknownMethodsWriteChainPreviewTest（需 PSI 环境）；
    // 这里只钉 model 层：SQL 产物不被可见性改造改变。

    @Test
    public void 缺口C_UPDATE渲染产物不变只多留痕() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_UPDATE, "DeviceInfoEntity",
                List.of(setCall("status", "1"), eqCall("id", "1"), customFilterCall()));
        SqlStatement statement = LambdaUpdateConverter.INSTANCE.convert(chain, table);
        String sql = SqlGenerator.generate(statement);
        assertTrue("条件应保留：" + sql, sql.contains("WHERE id = 1"));
        assertTrue("未识别方法不得凭空变条件：" + sql, !sql.contains("someCustomFilter"));
        assertTrue("SET 应保留：" + sql, sql.contains("SET status = 1"));
    }

    @Test
    public void 缺口C_DELETE渲染产物不变只多留痕() {
        WrapperChain chain = new WrapperChain(
                WrapperType.LAMBDA_DELETE, "DeviceInfoEntity",
                List.of(eqCall("id", "1"), customFilterCall()));
        SqlStatement statement = LambdaDeleteConverter.INSTANCE.convert(chain, table);
        String sql = SqlGenerator.generate(statement);
        assertTrue("条件应保留：" + sql, sql.contains("WHERE id = 1"));
        assertTrue("未识别方法不得凭空变条件：" + sql, !sql.contains("someCustomFilter"));
    }
}
