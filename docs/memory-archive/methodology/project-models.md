# 模型与 Converter 清单

## WrapperType 枚举（model/WrapperChain.kt，11 个）

LAMBDA_QUERY / LAMBDA_UPDATE / LAMBDA_DELETE / MPJ_LAMBDA / MPJ_QUERY / MPJ_LAMBDA_QUERY / QUERY / UPDATE / NESTED（and/or 嵌套内部链标记）/ UPDATE_JOIN / DELETE_JOIN

## WrapperArg（sealed，9 个）

- `ColumnArg(column: ColumnRef)` — 列引用
- `ValueArg(value: SqlValue)` — 值（Literal/Placeholder）
- `NestedArg(chain: WrapperChain)` — and/or/join 内 lambda 嵌套链
- `AliasArg(propertyName)` — selectAs 目标 VO 字段（保留驼峰别名）
- `FuncArg(columns, values)` — selectFunc/applyFunc 的 accept/values
- `EntityRefArg(tableInfo)` — join 关联实体引用（携带解析的表信息）
- `OnConditionArg(left, right)` — MPJ on(col1, col2)
- `MapArg(entries, null2IsNull)` — allEq（T-M21-04）
- `PredicateArg(include, exclude)` — select(Class, Predicate)/selectFilter（T-M21-01）

## Condition（sealed，8 个，全部可挂 ConditionToggle）

Simple / Unary / In / Between / Like / Group（含 negated）/ ColumnComparison / Raw（原样透传）

## 语句模型

- `SelectStatement`：selectColumns / tableAlias / joins / distinct / conditions / groupBy / having / orderBy / limit / rawFirst / comment / unions / **fromSubQuery**（T-M21-07）/ **rawAround**（T-M21-09）
- `JoinClause`：type / tableName / alias / onConditions / rawSql / customKeyword / **logicDeleteColumn**（T-M20-05 副表逻辑删除注入）
- `UpdateStatement`：sets / conditions / rawTail / **tableAlias** / **joins**（T-M21-08 联表更新）
- `DeleteStatement`：conditions / **deleteTargets** / **tableAlias** / **joins**（T-M21-08 多表删除）
- `TableInfo`：entityClassName / tableName / columns / logicDeleteColumn / comment / **versionColumn**（T-M22-02）

## Converter 清单（converter/，ConverterRegistry 注册）

| Converter | 类型 | 说明 |
|-----------|------|------|
| LambdaQueryConverter | LAMBDA_QUERY | 委托 QueryWrapperParser |
| LambdaUpdateConverter | LAMBDA_UPDATE | set 族（SET_METHODS: set/setSql/setIncrBy/setDecrBy/setIfExists）+ 条件 |
| LambdaDeleteConverter | LAMBDA_DELETE | 条件 → DeleteStatement |
| QueryWrapperConverter | QUERY | 字符串列 → 委托 QueryWrapperParser |
| QueryWrapperParser | （共享） | 单表主解析器：when 分派表 + 布尔重载 analyzeFlag + toggle 元数据 |
| MpjLambdaConverter | MPJ_LAMBDA | 联表主解析：join 8 形态（含 rightAlias/子表 MConsumer/ext）/selectAll/selectAs/collection/union/from/around |
| MpjQueryConverter | MPJ_QUERY | 字符串版联表（selectIgnore） |
| MpjLambdaQueryConverter | MPJ_LAMBDA_QUERY | 委托 + selectIgnore |
| UpdateJoinConverter | UPDATE_JOIN | `UPDATE t LEFT JOIN t1 SET t.x=?, t1.y=? WHERE`（set/setSql/setIncrBy/setUpdateEntity 族） |
| DeleteJoinConverter | DELETE_JOIN | `DELETE t,t1 FROM ...`（delete(Class...)/deleteAll()） |
| BatchOperationConverter | （批量/实体） | 21 个方法名 → UPDATE/INSERT/DELETE/UPSERT/SELECT 模板 |

共享辅助：`MpjJoinSupport`（WrapperConverter.kt，六种 ON 形态解析，Update/DeleteJoin 复用）；`SqlGenerator.renderConditionList/renderValue/renderLike`。

## 批量参数模型（T-M23-04/M23.2，model/BatchModel.kt）

- `BatchKind`：INSERT / UPDATE / UPSERT（决定 `renderSql` 渲染形状）
- `BatchColumn(columnName, source, quote, checked)`：勾选行数据；source = `实体变量.列名`（面板标签与参数行 key）
- `BatchModel(kind, tableName, toggleColumns, fixedColumns, versionColumn, conflictColumn)`：
  - **`renderSql(activeColumns)` 是唯一渲染源**——转换器初始 SQL 与面板勾选重建共用，杜绝两处不一致；`orderedColumns/orderedSources/orderedHints` 按 `?` 顺序派生参数行
  - `toggleColumns` 可勾选列：INSERT 全列 / UPDATE SET 列 / UPSERT 全列**含主键**（M23.2 起主键不再 fixed）
  - `fixedColumns` 固定列：UPDATE 的 WHERE 主键 + @Version（无勾选，值输入框）；UPSERT 恒空
  - `conflictColumn`：UPSERT 冲突键（ON CONFLICT 目标）；**主键未勾选 → 渲染纯 INSERT（新记录路径），无 ON CONFLICT**
  - `versionColumn`：SET 追加 `version = version + 1`（字面量固定）
  - 边界（文档化）：活跃集为空 → 空列清单形态（`INSERT INTO t () VALUES ()`），面板不保护
- 默认勾选态：INSERT 主键且 `ColumnInfo.idTypeAuto`（`@TableId(type = IdType.AUTO)`）→ false（对齐 MP 自增不进 INSERT）；其余 true
- 承载：`BatchPreview.batchModel` → `PreviewResult.batchModel`（面板 `renderSql` 批量分支优先于 previewModel）
- `ParamQuote`（sql/ParamQuote.kt，T-M23-03）：回填引号判定单一来源——数值类型（原语/简单名/全限定名归一 `substringAfterLast('.')`，Integer/Long/…/BigDecimal）→ false，其余（String/LocalDateTime/Boolean 等）→ true，类型未知 → null（面板 NUMBER_REGEX 启发式）；`SqlGenerator.quoteHint` 与批量 `columnParams` 共用

## 中央注入（SqlPreviewService）

- `injectLogicDeleteCondition` — @TableLogic（配置开关 injectLogicDelete）
- `injectOptimisticLockCondition` — @Version（恒注入，sets/conditions 已含 version 列时不重复）
- `evaluateLogicDeleteState` → LogicDeleteState(mainActive/subActive/subToWhere) — MPJ 六方法按源码顺序
