package cn.song.mybatisplus.visualizer.converter

import cn.song.mybatisplus.visualizer.model.DeleteStatement
import cn.song.mybatisplus.visualizer.model.SqlStatement
import cn.song.mybatisplus.visualizer.model.TableInfo
import cn.song.mybatisplus.visualizer.model.WrapperChain
import cn.song.mybatisplus.visualizer.model.WrapperType
import com.intellij.openapi.project.Project

/**
 * LambdaDeleteWrapper 转换器（F-10，MP 3.5+）：`DELETE FROM 表 WHERE ...`。
 *
 * 全部调用均为条件（eq 等），复用 [QueryWrapperParser] 解析。
 *
 * 无 WHERE 条件时 conditions 为空，UI 层需红色警示"删除全表数据"风险。
 */
object LambdaDeleteConverter : WrapperConverter {

    override val supportedTypes: Set<WrapperType> = setOf(WrapperType.LAMBDA_DELETE)

    override fun convert(chain: WrapperChain, table: TableInfo, project: Project?): SqlStatement {
        val parsed = QueryWrapperParser(table).parse(chain)
        // D278 缺口 C：未识别方法名随之带出（DELETE 少条件 = 可能删掉不该删的行）
        // D287：`last("LIMIT n")` 的解析产物同样必须带出——`parse()` 把合法 LIMIT 落在
        // [cn.song.mybatisplus.visualizer.model.SelectStatement.limit]，此前本转换器只取 conditions，
        // 解析成功的 LIMIT 被整段丢弃，预览产出无 LIMIT 的 DELETE（比「解析失败静默」更危险：
        // 用户以为自己写了上限，实际预览/执行都是全表范围）。
        // 渲染与否仍由 SqlGenerator 按 [cn.song.mybatisplus.visualizer.sql.Dialect.supportsDeleteLimit] 决定。
        // D297：`last("AND version = 1")` 这类非 limit 尾缀——MP 的 DELETE 模板同样拼 LAST_SQL_SEGMENT
        // （`AbstractMethod.java:249`），此前只留痕不渲染（预览显示删得更多）。尾缀既然渲染出来了，
        // 解析期那条「last 无法解析」的红字就是修好之前的假警报，一并滤掉（与 SqlPreviewService 的
        // 实体更新分支同口径）。
        val tail = rawTailFragment(chain)
        return DeleteStatement(
            table,
            parsed.conditions,
            limit = parsed.limit,
            rawTail = tail?.text,
            rawTailParams = tail?.params.orEmpty(),
            unknownMethods = if (tail != null) {
                // D299 粒度升级后标签形如 `last(AND flag = 1)`——判据统一走 [isRawTailLabel]
                parsed.unknownMethods.filterNot { isRawTailLabel(it) }
            } else {
                parsed.unknownMethods
            },
        )
    }
}
