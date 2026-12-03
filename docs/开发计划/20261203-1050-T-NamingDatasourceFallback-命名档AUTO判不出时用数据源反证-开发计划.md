# T-NamingDatasourceFallback：命名档 AUTO 判不出时用数据源反证（UI-1203-05）

- 立项日期：2026-12-03 10:50
- 来源：UI-1203-03 的 P1（用户 issue 的修复建议 B4）
- 等级：P1（列名错 → 生成的 SQL 执行报「列不存在」；比「条件消失」好，但仍是错误产物）

## 一、现象与现状

外部工程：Hibernate 5.2.16，命名策略由框架代码注入（`ThornNamingStrategyImpl extends ImplicitNamingStrategyJpaCompliantImpl`，在 `forest-dao-hibernate` jar，`setImplicitNamingStrategy` 编程式调用）。工程内 `pom.xml` / `application*.yml` / `persistence.xml` / `hibernate.cfg.xml` / `orm.xml` **全无**命名配置字样。

- 设置项「嵌入列命名」= `AUTO`（默认）
- 探测链：`EmbeddedColumnNamingResolver`（显式 > 工程配置探测 > **默认 NONE**）→ 探测不中 → 判 `NONE`
- 结果：`moveTool.boxNo` → `box_no`、`qty.baseQty` → `base_qty`；真库是 `MOVE_TOOL_BOX_NO` / `QTY_BASE_QTY`
- 「按数据源校正列名」**关着**（即使开着，`ColumnNameCalibrator` 的规则是「只在唯一确定时改写」，`box_no` 与 `move_tool_box_no` 差异过大也不触发）

代码锚点：`psi/jpa/EmbeddedColumnNaming.kt`（枚举 + 解析优先级）、`psi/jpa/HibernateNamingConfigProbe.kt`（文件白名单探测）、`psi/ColumnNameCalibrator.kt:87/:206`（按数据源校正）。

## 二、方案：加一档「数据源反证」

判定顺序变为：**显式设置 > 工程配置探测 > 数据源反证 > 默认 NONE**。

反证逻辑（仅当判到 NONE 且 source 不是 `explicit` 时执行）：

1. 取宿主表真实列集（走既有数据源通路，`DbTableSpecAdapter` / `ColumnNameCalibrator` 已有该能力；无绑定数据源则跳过）；
2. 对每个嵌入路径 `parent.field`，算两个候选：`field`（NONE 口径）与 `parent_field`（COMPONENT_PATH 口径）；
3. 判定：
   - `field` **不存在** 且 `parent_field` **存在** → 判 `COMPONENT_PATH`，`source = datasource-evidence`；
   - 两者都存在 → **不猜**，保持 NONE，并给「命名档无法确定（两候选列都在库中）」的 warning；
   - 两者都不存在 → 保持 NONE（交给「未映射」降级链，见 UI-1203-04）；
4. 比较**忽略大小写**（SQL Server / Oracle 大写列名是常态）；按「表 + 命名档」缓存，避免每次预览都查库。

## 三、验收判据

| # | 形态 | 期望 |
|---|---|---|
| 1 | 库中只有 `MOVE_TOOL_BOX_NO`，命名档 AUTO 探测不中 | 判 `COMPONENT_PATH`，列名 `move_tool_box_no`，`source=datasource-evidence` |
| 2 | 库中 `box_no` 与 `move_tool_box_no` 都存在 | 保持 NONE + 歧义 warning（**不猜**） |
| 3 | 无绑定数据源 | 保持 NONE（既有行为，零回归） |
| 4 | 用户显式设置 NONE，但库只有前缀列 | **仍按 NONE**（显式优先于反证），但给「与库列不符」warning |

反向验证：撤掉反证分支 → 第 1 格红；让第 2 格也判 COMPONENT_PATH → 第 2 格红；让反证覆盖显式设置 → 第 4 格红。

## 四、风险

- **多数据源 / 多 schema**：必须用「当前绑定数据源 + 该表所在 schema」，取不到就不反证（宁可 NONE 也不猜）。
- **大小写与引号**：比较忽略大小写；渲染仍按命名档产出小写（与既有渲染一致）。
- **性能**：查库是 IO，必须缓存（表 → 列集），且只在命名档未定时触发一次。
- 与 UI-1203-04 的关系：反证解决「列名对」，两段式解决「条件不丢」；两者独立，可分别上线。

## 五、未决

- D1：`source` 标签要新增一枚 `datasource-evidence`，`[T-EmbeddedIdentify]` 日志与面板提示都要带上，便于用户核对。
- D2：反证是否也用于 `@Column(name=…)` 缺失时的普通列（非嵌入）？本券只做嵌入路径，普通列另有 `ColumnNameCalibrator` 既有校正链。

## 六、变更记录

- 2026-12-03 10:50 立项并派工（分支 `t-naming-ds-fallback`）。
## 七、收口（2026-12-03 14:20）

- 分支 `t-naming-ds` → 合流 `f95a4fba1`（`c46304504`）。14 例纯 JVM 全绿；反向三条各恰红（撤反证 8 红 / 两候选都判前缀 2 红 / 反证压过显式 1 红）。
- 第四档 `datasource-evidence`：只在「判到 NONE 且非 explicit」时启用；两候选列都在库中**不猜**并给歧义提示；无数据源零回归。
- 缓存：表 → 列集（正命中 60s、负命中 2s，负缓存必须过期）；表 + 命名档 → 已定判结果。
- 主控独立验收：`psi.jpa.*` + `converter.jpa.*` = **957/0/0/0**（合流即刻读数）。
