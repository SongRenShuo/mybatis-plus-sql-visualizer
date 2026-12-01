# 扩展新能力的改动点映射

> 新增 API 支持时按此表定位（行号随版本漂移，以文件为准）。

| 扩展目标 | 要改的文件与位置 |
|----------|------------------|
| 新 wrapper 类型 | ① `model/WrapperChain.kt` WrapperType 枚举 → ② `psi/WrapperLocator.kt` `detectWrapperType` 类名映射 → ③ 工厂来源则 `factoryWrapperType`（**qualifier 感知**，勿只按方法名——`Wrappers.query()` → QUERY 而 `JoinWrappers.query()` → MPJ_QUERY）→ ④ 新建 converter 实现 `converter/WrapperConverter.kt` 接口 → ⑤ `ConverterRegistry.converters` 注册 → ⑥ 查询类加入 `SqlPreviewService.isQueryLike`；UPDATE_JOIN/DELETE_JOIN 需在 preview 早退分支加类型守卫 |
| 其他 ORM 方言（M44 模式） | `WrapperType` 加值（先例 XBATIS/EQ_PROXY/MDS/QD）→ 同构链走 SPI（XbatisConverter 进 ConverterRegistry）；DSL 差异大写直解析 object（EasyQueryConverter/MdsConverter/QuerydslConverter）在 `SqlPreviewService` 常规流程**前置派发**（entry+receiver 启发认领+负例守卫）；锚点挂 `WrapperAnchorDetector`（入口方法集）或 `WrapperLocator`（工厂族 qualifier 前缀白名单） |
| 新 wrapper 方法（条件/结构） | `converter/QueryWrapperParser.kt` 的 `when` 分派表 + `CONDITION_METHODS`（布尔重载 toggle）；MPJ 特有在 `MpjLambdaConverter`（JOIN_METHODS/SELECT_COLLECTION 等常量）；更新侧在 `LambdaUpdateConverter.SET_METHODS` |
| 新工厂/链起点方法 | `wrapperFactoryMethodNames` + `wrapperFactoryClassNames` + `factoryWrapperType`（歧义方法入 `ambiguousServiceChainMethods` + `isServiceChainStart` 守卫） |
| 新链式终结点 | `chainTerminalMethodNames` |
| 新消费方法（删除/计数/exists/实体更新） | `deleteConsumerMethodNames` / `countConsumerMethodNames` / `EXISTS_CONSUMER` / `UPDATE_CONSUMER_METHODS` |
| 新批量操作 | `BatchOperationConverter.BATCH_OPERATIONS` + Operation 枚举 + build* 模板（Map 条件走独立 builder `buildMapConditionBatch`；主键等值/IN 分支按方法名集合） |
| 新逻辑删除控制方法 | `SqlPreviewService.evaluateLogicDeleteState` + companion 方法名集合 |
| 新方言 | 实现 `sql/Dialect.kt` 接口（renderLimit + quoteIdentifier）+ `DialectRegistry.dialects`（**设置下拉自动同步**，无需改面板） |
| 新实体注解 | `psi/EntityResolver.kt`（短名兜底 findAnnotation）+ `model/TableInfo.kt` 字段 + `SqlPreviewService` 中央注入点（仿 logicDeleteColumn / versionColumn 模式） |
| 新实体解析来源 | `BatchOperationConverter.resolveEntityTable` 四级：集合泛型 → 实体参数（含类字面量显式分支）→ service qualifier 泛型 → qualifier 实体（ActiveRecord） |

## 常用模式

- 实体注解检测：`hasAnnotation(field, TABLE_LOGIC)` 常量全限定名 + `findAnnotationByShortName` 兜底。
- 跨表 SET 列归属：静态不可判时统一主别名近似（UpdateJoinConverter KDoc 标注）。
- 运行时语义 API（setTableName/pageByMain/checkSqlInjection）：no-op 过滤 + KDoc 文档化边界。
