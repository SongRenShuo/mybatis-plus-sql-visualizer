package cn.song.mybatisplus.visualizer.model;

import java.util.List;

/**
 * SQL 语句模型（SQL 生成器的输入）。
 *
 * M1 实现 SELECT（LambdaQueryWrapper）；M4 扩展 UPDATE（LambdaUpdateWrapper）与
 * DELETE（LambdaDeleteWrapper），并支持 MPJ 联表（SelectStatement 带 JoinClause）。
 */
public abstract sealed class SqlStatement
        permits SelectStatement, UpdateStatement, DeleteStatement {

    /** 目标表信息。 */
    public abstract TableInfo getTable();

    /** WHERE 条件列表（顶层以 AND 连接）。 */
    public abstract List<Condition> getConditions();

    /**
     * 解析期<b>未识别</b>的链方法名（按出现顺序、已去重）。
     *
     * <p>D278 缺口 C：此前只有 SELECT 族有这个字段，UPDATE / DELETE 链上未识别的方法完全静默——
     * 少一条 WHERE 的 UPDATE 命中行数往往比查询更多，危险性不低于 SELECT。上提到基类后
     * {@code SqlPreviewService.buildWarning} 可对全族直取，三个子类各自声明同名字段
     * （默认空表，既有构造点零改动）。</p>
     *
     * <p>只承载解析循环里<b>已经收集到的</b>名字，不引入任何额外遍历。</p>
     */
    public abstract List<String> getUnknownMethods();
}
