---
name: reference-dbx-rollback-snapshot-implementation
description: dbx 的回滚/快照实现事实——回滚 SQL 只在数据网格保存通道生成并寄存查询历史、无执行前自动快照、无表格形态
  diff、backup snapshot 只服务导出
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_49bc55a9-1a09-480e-ad61-37f3be32dc94
---

dbx 仓：`F:\code\Java\Github\other\dbx`（`main`，2026-11-11 拉取到 `48f3ed1d4`）。

- **行级回滚 SQL 只在数据网格保存通道生成**：`prepare_data_grid_save_for_driver_profile`（`src-tauri/src/commands/query.rs:1154`）→ `crates/dbx-sql-data/src/data_grid_sql.rs:2085 build_data_grid_rollback_statements`。规则：新增→`DELETE`（MySQL 自增/NULL 主键直接不生成）；删除→整行 `INSERT`；修改→`UPDATE ... SET 旧值 WHERE 主键 AND 该列=新值`（CAS 谓词，样例 `:5712-5716`）。无主键＝整行等值 + `keyless_guards` 要求服务端 `COUNT(*)=1`；PG 系注入隐藏列 `__DBX_ROWID`（`tableoid:ctid:xmin`），Oracle 用 ROWID。
- **回滚产物是文本、不是数据镜像**：寄存在查询历史字段 `HistoryEntry.rollback_sql`（`crates/dbx-core/src/persistence/history.rs:25`），SQLite `history` 表同名列；随历史保留策略存活（默认 1000 条、无 TTL）。回滚执行自身不再生成回滚（「回滚不可再回滚」，`apps/desktop/src/components/editor/QueryHistory.vue:443-457`）。
- **没有「执行前自动快照」的通用机制**：任意 SQL 执行与条件批量更新都不产回滚；官方文案自认「DBX 无法为这些行生成可靠的回滚 SQL」（`zh-CN.ts:3704`，`docs/content/docs/data-grid.mdx:78`）。
- **没有表格形态 diff**：schema 对比是左右双栏文本 hunk（`components/diff/SchemaDiffDdlPanel.vue`），数据比对是 added/removed/modified 清单（`DataCompareDialog.vue`），单元格值对比是并排文本弹窗。
- **`begin_database_backup_snapshot`（`crates/dbx-core/src/query/mod.rs:6548`）只服务导出/定时备份**：PG 发 `REPEATABLE READ READ ONLY`、MySQL 走 `START TRANSACTION WITH CONSISTENT SNAPSHOT`，仅 MySQL/PG/openGauss，返回只有 session+schemas，不产可回滚物。
- **自认局限（可作我们的拒绝清单）**：无主键整行谓词可能伤及页外行；PG ctid 并发后失效；Oracle 无主键含 LOB、Dameng LOB/空间列、Doris 聚合列直接拒绝；大字段预览截断值会污染回滚 SQL。

相关：[[project-rollback-snapshot-preexec-20261111]]
