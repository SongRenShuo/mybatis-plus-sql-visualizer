package cn.song.mybatisplus.visualizer.converter;

import cn.song.mybatisplus.visualizer.model.Condition;
import cn.song.mybatisplus.visualizer.model.DeleteStatement;
import cn.song.mybatisplus.visualizer.model.SelectStatement;
import cn.song.mybatisplus.visualizer.model.SqlFragment;
import cn.song.mybatisplus.visualizer.model.SqlStatement;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import com.intellij.openapi.project.Project;

import java.util.List;
import java.util.Set;

/**
 * LambdaDeleteWrapper 转换器（F-10，MP 3.5+）：`DELETE FROM 表 WHERE ...`。
 * 全部调用均为条件（eq 等），复用 [QueryWrapperParser] 解析。
 */
public final class LambdaDeleteConverter implements WrapperConverter {
    /** 单例（Kotlin object 转换）。 */
    public static final LambdaDeleteConverter INSTANCE = new LambdaDeleteConverter();

    private LambdaDeleteConverter() {
    }

    @Override
    public Set<WrapperType> getSupportedTypes() {
        return Set.of(WrapperType.LAMBDA_DELETE);
    }

    @Override
    public SqlStatement convert(WrapperChain chain, TableInfo table, Project project) {
        SelectStatement parsed = new QueryWrapperParser(table).parse(chain);
        // D278 缺口 C：未识别方法名随之带出（DELETE 少条件 = 可能删掉不该删的行）
        // D287：last("LIMIT n") 的解析产物同样必须带出——parse() 把合法 LIMIT 落在
        // SelectStatement.limit，此前本转换器只取 conditions，解析成功的 LIMIT 被整段丢弃，
        // 预览产出无 LIMIT 的 DELETE（比「解析失败静默」更危险：用户以为自己写了上限，
        // 实际预览/执行都是全表范围）。渲染与否仍由 SqlGenerator 按 Dialect.supportsDeleteLimit 决定。
        // D297：last("AND version = 1") 这类非 limit 尾缀——MP 的 DELETE 模板同样拼 LAST_SQL_SEGMENT
        // （AbstractMethod.java:249），此前只留痕不渲染（预览显示删得更多）。尾缀既然渲染出来了，
        // 解析期那条「last 无法解析」的红字就是修好之前的假警报，一并滤掉。
        SqlFragment tail = WrapperConverterKt.rawTailFragment(chain);
        List<String> unknownMethods = new java.util.ArrayList<>();
        for (String name : parsed.getUnknownMethods()) {
            // D299 粒度升级后标签形如 last(AND flag = 1)——判据统一走 isRawTailLabel
            if (tail == null || !WrapperConverterKt.isRawTailLabel(name)) unknownMethods.add(name);
        }
        // joins 是 Kotlin data class 的非空默认参数（= emptyList()）；Java 侧必须显式传空集合，不能传 null
        return new DeleteStatement(table, parsed.getConditions(), List.of(), null, List.of(),
                parsed.getLimit(),
                tail != null ? tail.getText() : null,
                tail != null ? tail.getParams() : List.of(),
                unknownMethods);
    }
}
