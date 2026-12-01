---
name: reference-mp-null-wrapper-write-sql
description: MyBatis-Plus 3.5.17 空 Wrapper 写操作的运行期 SQL（javap 实证）——delete(null) 是
  DELETE FROM t，@TableLogic 转 UPDATE ... SET del=1 WHERE
  del=0；update(entity,null) 是全列 SET 无 WHERE；附 BaseMapper 方法面与预览注册表覆盖缺口
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_a1b62012-6329-49f6-8f63-ac96cb7d21a6
---

MyBatis-Plus `3.5.17`（本地 `mybatis-plus-core` jar，`javap` 实证）：

- `BaseMapper.delete(Wrapper<T>)` 存在且允许 `null`；注入器 `Delete` 按 `TableInfo.isWithLogicDelete()` 分两条：
  - 无逻辑删除 → `SqlMethod.DELETE`：`DELETE FROM <table>` + `sqlWhereEntityWrapper`；wrapper=null 不产生 WHERE。
  - 有逻辑删除 → `SqlMethod.LOGIC_DELETE`：`UPDATE <table> SET <logic set>` + `sqlWhereEntityWrapper`，后者无条件追加 `TableInfo.getLogicDeleteSql`，即 `WHERE deleted = 0`。
- `update(T entity, Wrapper<T>)` 同样走 `sqlWhereEntityWrapper`：`update(entity, null)` = 全列 SET、无 WHERE。
- `BaseMapper` 方法面（3.5.17）：`insert(T/Collection[,int])`、`updateById(T/Collection)`、`update(T,Wrapper)` / `update(Wrapper)`、`delete(Wrapper)` / `deleteById` / `deleteByIds` / `deleteByMap` / `deleteBatchIds`（废弃）、`selectOne(Wrapper[,boolean])`、`selectPage(P,Wrapper)` / `selectMapsPage(P,Wrapper)` / `selectList(P,Wrapper)` / `selectMaps(P,Wrapper)`、`exists(Wrapper)`、`selectWithCursor` 等。

预览注册表 `BATCH_OPERATIONS` 的覆盖缺口（20261106 审计）：未覆盖 `delete(Wrapper)` / `update(T,Wrapper)` / `update(Wrapper)` / `remove(Wrapper)`（IService）/ `selectOne` / 分页族 / `exists` / `selectWithCursor`；已覆盖 `insert` / `save` / `saveBatch` / `saveOrUpdate` / `insertOrUpdate` / `updateById` / `updateBatchById` / `deleteById*` / `deleteByMap` / `removeById*` / `removeByMap` / `selectList` / `selectMaps` / `selectObjs` / `selectCount` / `selectById(s)` / `selectByMap` / `listByIds` / `listByMap` / `getById` / `getOptById` / `selectAll` / `selectJoinMaps(Page)`。

**Why**：空 Wrapper 是 MP 合法的「全表写」调用，静态预览必须按注入器的真实分支渲染，否则会把 `DELETE FROM t` 画成 `DELETE ... WHERE id = ?` 或漏掉逻辑删除的 `del=0`。
**How to apply**：新增 MP 写操作预览/锚点时先查这张表与 `sqlWhereEntityWrapper` 分支；`deleteBatchIds` 已废弃不补。关联 [[project-runtime-concat-delete-anchor-20261106]]。
