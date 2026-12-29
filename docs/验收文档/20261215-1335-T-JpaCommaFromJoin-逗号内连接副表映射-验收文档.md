# T-JpaCommaFromJoin —— HQL 逗号内连接副表映射 · 验收文档

- **验收日期**：2026-12-15 13:35（UTC+8）
- **范围**：HQL/JPQL 逗号式内连接 `FROM A a, B b` 的第二张表不做转换（表名不替换 / 副表别名属性借用根表列或未映射 / `SELECT b` 不展开）
- **立项册**：[20261214-1727-T-JpaCommaFromJoin-逗号内连接副表未映射-开发计划.md](../开发计划/20261214-1727-T-JpaCommaFromJoin-逗号内连接副表未映射-开发计划.md)（§四 验收标准、§六 实施记录）
- **合流**：集成分支 `integration/T-JpaCommaFromJoin` @ `09b4eca5a` → `--no-ff` 合入 **master `1219ba3f1`**（2026-12-15 10:30）；三 lane `d8b3a298b`（内核）/ `894af423e`（展开）/ `04152c47c`（护栏）。
- **CI**：run `49442566903`（head `7640d0ada`，mode=tests）8/8 腿全绿；合入 master 后 run `49461277796`（head `b69ac2465`）8 腿全 success。
- **demo 语料**：demo 仓 `lane/T-JpaCommaFromJoin-demo-case` @ `8fad12fe`（形态 20 `findByCommaInnerJoin`，尚未合 demo master）。

## 一、结论速览

| 项 | 修复前 | 修复后 |
|---|---|---|
| `FROM A a, B b` 副表表名 | 不替换（残留实体名 / 错表） | 换成副表真实表名 |
| 副表别名属性 | 借用根表列或未映射 | 按副表列映射（如 `asn.asn_code`） |
| `SELECT b` | 不展开 | 展开为副表列清单 |

## 二、逐条验收路径

### 2.0 前置

- 分支 `master`（已合 `1219ba3f1`）；demo 工程 `jpa-hibernate-demo`（形态 20 `findByCommaInnerJoin` 在 demo 分支 `lane/T-JpaCommaFromJoin-demo-case` 上，需先合入或手加语料）。

### 2.1 demo 端到端（形态 20）

- **输入形态**：`FROM wms_dock_booking booking, wms_asn asn WHERE booking.warehouse_id = ? AND asn.warehouse_id = ? AND asn.asn_code = ?`
- **期望产物**（Heavy 端到端读数）：`... from wms_dock_booking booking, wms_asn asn where booking.warehouse_id = ? and asn.warehouse_id = ? and asn.asn_code = ?`，`degradations` 为空，无 `WmsAsn` 残留。

### 2.2 转换器单测（计划 §四 A 组）

- `HqlCommaFromInnerJoinReproTest` 3 个 `@Ignore` 去掉后转绿（副表换表名 / 副表属性按副表列映射 / `SELECT b` 展开）。
- `HqlCommaFromKernelTest` 14 例；`SelectClauseExpanderCommaJoinTest`；`HqlCommaFromJoinBoundaryTest` 10 例。

### 2.3 边界

- 逗号 + 显式 JOIN 混排；`SELECT *` 不展开但两表换名；二次转换幂等（`convert(convert(x))` 稳定）；字面量内 `from WmsB` 不误替换。
- 副表实体解析失败：别名进 `knownQualifiers`，属性**降级不借根表**（不产出根表错列），`degradations` 有「副表实体元数据缺失」。
- JPQL 链（`JpqlConverter`）同用例产物与 HQL 链逐字一致。

### 2.4 反例闸

- 回退本次内核改动 → A 组用例重新变红（实施时已验）。

## 三、自动化读数

| 项 | 读数 |
|---|---|
| 纯逻辑 JPA 全量（26 个测试类） | **551 例 0 失败** |
| `DemoJpaCommaFromJoinPipelineTest` | 2/2 通过（`MSW_DEMO_REQUIRED=1`），产物见 §2.1 |
| CI `mode=tests` | run `49442566903` 8/8 绿 |
| 合入 master 后 | run `49461277796` 8 腿全 success |

## 四、未验 / 已知边界

- **真机沙盒未走**：只有测试 + CI 读数，未在 runIde 沙盒里点过预览面板。
- **demo 形态 20 未合 demo master**：CI 缺夹具时 `DemoJpaCommaFromJoinPipelineTest` 打印 SKIP 跳过（`MSW_DEMO_REQUIRED=1` 仍强制失败），待 demo 分支合 master 后守卫自动生效。

## 五、附：改动面

- 新增 `JpaFromClauseParser.kt`（FROM 子句表引用共享解析器）；`JpaAliasTableResolver` / `JpaFromEntityMapper` / `SelectClauseExpander` / `HqlConverter` / `JpqlConverter` 接入。
- 测试：`HqlCommaFromKernelTest` / `SelectClauseExpanderCommaJoinTest` / `HqlCommaFromJoinBoundaryTest` / `HqlCommaFromInnerJoinReproTest`（去 `@Ignore`）/ `DemoJpaCommaFromJoinPipelineTest`。
