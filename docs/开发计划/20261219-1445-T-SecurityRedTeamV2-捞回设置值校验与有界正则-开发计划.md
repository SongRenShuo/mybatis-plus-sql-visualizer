# T-SecurityRedTeamV2 · 捞回设置值校验与有界正则（T-SAF-08 / T-SAF-25）开发计划

- 日期：2026-12-19 14:45（UTC+8）
- 任务源：用户 2026-12-19 14:39「先捞两块安全增量，再删其余」——核查老线时发现 `t-security-audit-fixes` 上有**未合入 master、也未被新 SEC 分支覆盖**的两块安全增量
- 属：`integration/T-SecurityRedTeamV2`（未合 master）
- 状态：🔵 实施中

## 一、背景

清理陈旧老线时逐类核对发现：`t-security-audit-fixes` 的两个安全件在 master 与 `integration/T-SecurityRedTeamV2` 里都**没有等价实现**，它们保护的却是 master **现有**功能：
- **T-SAF-08 `SettingsValueValidator`**：设置导入（`SettingsIO.importFromJson`）与项目级 `.idea/…-project.xml` 覆盖通道的 SQL 位形值（logicDeleteValue/tenantColumnName/tenantDefault/tablePrefix/tableSuffix/dataPermissionMockCondition/dynamicTableNameRules.pattern）**值级校验缺失**——共享设置文件/项目 XML 可把任意 SQL 文本塞进 WHERE 字面量/标识符/表名翻转语义（如 `'0 OR 1=1'`）。master grep `isValidIdentifier/validateSqlFragment/...` 全空。
- **T-SAF-25 `BoundedRegex`**：`dynamicTableNameRules` 的**用户可导入正则**在 master 里按 `it.pattern` 直接求值、**无 ReDoS 读预算**。

## 二、方案（移植两工具到当前代码 + 接线）

参考源：老分支 `origin/t-security-audit-fixes` 上的 `SettingsValueValidator.kt`、`BoundedRegex.kt` 及其接线；主控已抽到 `.local/salvage-ref/`（两份源码 + wiring.diff）。

1. 新增 `src/main/kotlin/.../config/SettingsValueValidator.kt`（复制自老分支，接口不变：`checkLogicDeleteValue/checkTenantColumnName/checkTenantColumnDefault/checkTablePrefix/checkTableSuffix/checkDataPermissionMockCondition/checkTableNameRulePattern` + `Violation`）。
2. 新增 `src/main/kotlin/.../util/BoundedRegex.kt`（复制自老分支：`find/matches` + `CountingCharSequence` 读预算）。
3. 接线 `SettingsIO.importFromJson`：解析后、`base.copy()` 前，对上述字段逐个 `SettingsValueValidator.check*`，收集 violations，非空即 `throw ImportException`（逐字段列出原因，不静默丢）。
4. 接线 `ProjectPluginSettings.effectiveLogicDeleteValue/effectiveTablePrefix/effectiveTableSuffix`：项目值校验失败时 `LOG.warn` 并回退全局值（覆盖被拒绝）。
5. 接线 `sql/interceptor/DynamicTableNameProcessor`：正则求值改走 `BoundedRegex.find(regex, tableName)`（超预算视为无匹配）。
6. 测试：新增 `SettingsValueValidatorTest`、`BoundedRegexTest`；`ProjectPluginSettingsTest` 补「项目值不合法→回退全局」；`DynamicTableNameProcessorTest` 补「病态正则超预算→不匹配不挂」。

## 三、验收

- `compileKotlin compileTestKotlin` 绿；上述定向测试 0 失败；`GuardSelfTestCoverageMetaGuardTest` 绿。
- 推双端 + `build-plugin.yml` mode=gate 全绿；**master 不动**。

## 四、收尾（验证绿之后）

- 验证通过后，按用户授权清理陈旧老线：`t-security-audit-fixes`、`t-hiddenbug-perf-scan`、`t-branch-merge-route`、`merge-master-acceptance-doc`、`t-pev-absorb`、`t-domestic-db-dialects`（本地 + Gitee + GitHub；`merge-master-acceptance-doc` 挂的 worktree 一并移除）。PEV-01~06、10 个国产方言按用户「先捞安全两件」的选择**不单独捞**，随分支归档。
- `t-sql-insight` / `t-rollback-preexec` 属「有功能矿但只挑功能」类，本轮不动。
