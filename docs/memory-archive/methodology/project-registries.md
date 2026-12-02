# 关键注册表（internal 单一来源，gutter 锚点自动复用）

> 全部位于 `psi/WrapperLocator.kt`（除 batchOperationMethodNames）。**扩展集合即生效**——WrapperAnchorDetector 快速路径复用这些集合，无需另改锚点代码。

| 注册表 | 位置 | 内容 |
|--------|------|------|
| `wrapperFactoryMethodNames` | ~L822 | lambdaQuery / lambdaUpdate / lambdaDelete / query / update / queryChain / lambdaQueryChain / lambdaUpdateChain / lambdaDeleteChain / updateChain / deleteChain / **lambda / delete / lambdaJoin / queryJoin**（后 4 个 MPJ 工厂） |
| `wrapperFactoryClassNames` | ~L840 | Wrappers / ChainWrappers / JoinWrappers / MPJWrappers / **Db** |
| `serviceChainMethodNames` | ~L848 | lambdaQuery / lambdaUpdate / query / update（query/update 与消费方法歧义，需 `isServiceChainStart` 守卫：无实参 + 有后续链调用） |
| `ambiguousServiceChainMethods` | ~L455 | query / update |
| `chainTerminalMethodNames` | ~L856 | one / oneOpt / list / count / exists / page / getOne / getMap / listMaps / listObjs / map / first / mapOne / mapFirst / mapList / mapPage / update / **updateAndNull** / remove |
| `deleteConsumerMethodNames` | ~L873 | remove / delete / deleteJoin |
| `countConsumerMethodNames` | ~L874 | count / selectJoinCount / **selectCount** |
| `EXISTS_CONSUMER` | ~L819 | exists |
| `UPDATE_CONSUMER_METHODS` | ~L714 | update / updateJoin / updateJoinAndNull / **saveOrUpdate**（实体字段展开 SET） |
| `detectWrapperType` | ~L908 | 11 类：LAMBDA_QUERY / LAMBDA_UPDATE / LAMBDA_DELETE / MPJ_LAMBDA / MPJ_QUERY / MPJ_LAMBDA_QUERY / QUERY / UPDATE / UPDATE_JOIN / DELETE_JOIN + 链式声明降级（LambdaQueryChainWrapper→LAMBDA_QUERY 等）；基类型降级仅限 Wrapper/AbstractWrapper |
| `wrapperBaseTypeNames` | ~L156 | Wrapper / AbstractWrapper |
| `batchOperationMethodNames` | BatchOperationConverter ~L57 | 21 个：updateBatchById/updateById/saveBatch/insertBatchSomeColumn/save/insert/insertOrUpdate/saveOrUpdate(Batch)/removeById(s)/removeBatchByIds/deleteById(s)/deleteByMap/removeByMap/getById/getOptById/listByIds/selectByIds/selectByMap/listByMap/selectAll |

## ⚠️ 注册表撞名坑（T-M23.11）

`batchOperationMethodNames` 收录的 `selectAll`（ActiveRecord 形态）与 **MPJ 链方法 `.selectAll(Class)` 同名**——`WrapperAnchorDetector` 场景 D（批量锚点：方法名命中 + **实参非空**）会把 wrapper 链上的 selectAll 误判为批量调用 → **双 gutter 图标**（链锚点行 + selectAll 行）。修复范式：**场景 D 加 wrapper 链守卫** `initializerHeadIsWrapper(call)`（复用场景 A/B 的 O(1) 链首回溯：链首是 wrapper 构造/Wrappers 工厂 → 属于链、不标批量锚点；无 resolve 符合性能红线）；批量形态（service/Db/entity qualifier）链首非 wrapper，不受影响；**分步形态**（`w.selectAll(...)` qualifier 是变量引用）语法级不可区分 = 已知边界（修需 resolve，与性能红线冲突）。撞名排查先例：⚠️ M23.1 命名撞车（见 project-m23-inflight）——注册表/编号扩展集合前须核对与既有语义的同名冲突。

## 逻辑删除控制方法（SqlPreviewService，六方法按源码顺序求值）

- 主表开关：`disableLogicDel` / `enableLogicDel`
- 副表开关：`disableSubLogicDel` / `enableSubLogicDel`
- 副表位置：`logicDelToOn`（ON，默认）/ `logicDelToWhere`（WHERE 末尾）
- 注意：logicDelToOn/ToWhere **只影响副表**，不影响主表注入（M20 语义修正，勿改回全局开关）
